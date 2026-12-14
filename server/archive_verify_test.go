package main

import (
	"archive/zip"
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// TestZipPackagingWritesSha256AndVerifies 验证打包任务完成后:
//   - meta.sha256 与实际 zip 文件的 sha256 一致;
//   - meta 记录条目数与字节数;
//   - 默认开启的打包后校验能对产出 zip 通过。
func TestZipPackagingWritesSha256AndVerifies(t *testing.T) {
	s := newDownloadTestServer(t)
	alice := dlAlice()

	rec := postJSON(t, s, s.handleDownloadZip, "/api/downloads/zip", map[string]any{
		"vpaths": []string{"/lib1/a.txt", "/lib1/b.txt"},
		"name":   "pack",
	}, alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("打包启动失败: %s", rec.Body.String())
	}
	var resp struct {
		TaskID string `json:"taskId"`
	}
	if json.Unmarshal(rec.Body.Bytes(), &resp) != nil || resp.TaskID == "" {
		t.Fatalf("应返回 taskId: %s", rec.Body.String())
	}

	tk := waitTaskState(t, s, "id:alice", resp.TaskID, TaskDone)
	if tk.Meta == nil {
		t.Fatal("完成任务应有 meta")
	}
	var meta map[string]any
	if err := json.Unmarshal(tk.Meta, &meta); err != nil {
		t.Fatalf("meta 解析失败: %v", err)
	}

	zipAbs := s.downloads.zipPath(resp.TaskID)
	data, err := os.ReadFile(zipAbs)
	if err != nil {
		t.Fatalf("读取 zip 失败: %v", err)
	}
	sum := sha256.Sum256(data)
	wantHex := hex.EncodeToString(sum[:])

	if got, _ := meta["sha256"].(string); got != wantHex {
		t.Fatalf("meta.sha256 = %q, 期望 %q", got, wantHex)
	}
	if got, _ := meta["entries"].(float64); int(got) != 2 {
		t.Errorf("meta.entries = %v, 期望 2", meta["entries"])
	}
	wantBytes := int64(len("hello") + len("world!!"))
	if got, _ := meta["bytes"].(float64); int64(got) != wantBytes {
		t.Errorf("meta.bytes = %v, 期望 %d", meta["bytes"], wantBytes)
	}
	if got, _ := meta["size"].(float64); int64(got) != int64(len(data)) {
		t.Errorf("meta.size = %v, 期望 %d", meta["size"], len(data))
	}

	// fileSHA256 应与实际文件字节一致。
	if h, n, herr := fileSHA256(zipAbs); herr != nil || h != wantHex || n != int64(len(data)) {
		t.Errorf("fileSHA256 = %q,%d,%v;期望 %q,%d", h, n, herr, wantHex, len(data))
	}
	// 产出的 zip 应能通过完整性校验。
	if vres, verr := verifyZipArchive(zipAbs, 2); verr != nil || vres.Entries != 2 {
		t.Errorf("verifyZipArchive(产出) = %+v, %v", vres, verr)
	}
}

// TestVerifyZipArchiveDetectsCorruption 验证 verifyZipArchive 能读取全部条目校验 CRC,
// 并在 zip 内容被篡改 / 条目数不符时失败。
func TestVerifyZipArchiveDetectsCorruption(t *testing.T) {
	dir := t.TempDir()
	good := filepath.Join(dir, "good.zip")
	body := "AAAACRC_MARKERBBBB"

	// 用 Store 方式写入,正文原样落盘,便于精准篡改一处字节。
	f, err := os.Create(good)
	if err != nil {
		t.Fatal(err)
	}
	zw := zip.NewWriter(f)
	hdr := &zip.FileHeader{Name: "a.txt", Method: zip.Store}
	w, err := zw.CreateHeader(hdr)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := io.WriteString(w, body); err != nil {
		t.Fatal(err)
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}

	// 正常 zip 应通过,并统计条目数 / 字节。
	res, err := verifyZipArchive(good, 1)
	if err != nil {
		t.Fatalf("正常 zip 应通过校验: %v", err)
	}
	if res.Entries != 1 || res.Bytes != int64(len(body)) {
		t.Fatalf("校验统计 = %+v, 期望 entries=1 bytes=%d", res, len(body))
	}

	// 条目数不符应报错。
	if _, err := verifyZipArchive(good, 2); err == nil {
		t.Fatal("条目数不符应当报错")
	}

	// 篡改正文一个字节,CRC 校验应失败。
	data, err := os.ReadFile(good)
	if err != nil {
		t.Fatal(err)
	}
	marker := []byte("CRC_MARKER")
	idx := bytes.Index(data, marker)
	if idx < 0 {
		t.Fatal("未在 zip 中找到正文标记,无法构造损坏样本")
	}
	data[idx] ^= 0xFF
	bad := filepath.Join(dir, "bad.zip")
	if err := os.WriteFile(bad, data, 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := verifyZipArchive(bad, 1); err == nil {
		t.Fatal("损坏 zip 应校验失败")
	}
}

// TestZipExtractRetrySucceedsAfterFailure 验证失败任务可重试并成功:复用原始参数、
// 清理残留 .part、结果正确、重试次数 +1。
func TestZipExtractRetrySucceedsAfterFailure(t *testing.T) {
	s, libDir := newZipTestServer(t)
	outDir := filepath.Join(libDir, "out")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		t.Fatal(err)
	}
	srcAbs := filepath.Join(libDir, "arc.zip")
	writeSeedZip(t, srcAbs, []zipSeed{{name: "a.txt", body: "retry-ok"}})

	// 预置残留 .part,模拟上次失败留下的临时产物。
	if err := os.WriteFile(filepath.Join(outDir, "leftover.part"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}

	job := &zipExtractJob{
		ID: "zjretry1", State: "error", Err: "模拟失败",
		Dest: outDir, DestVPath: "/lib1/out",
		SrcAbs: srcAbs, Kind: archiveZip, Mode: "rename",
		OwnerKey: "guest",
	}
	s.zipJobsMgr().add(job)

	rec := startZipExtract(t, s, map[string]any{"retryOf": "zjretry1"})
	if rec.Code != http.StatusOK {
		t.Fatalf("重试启动失败 %d: %s", rec.Code, rec.Body.String())
	}
	st := waitZipJob(t, s, "zjretry1")
	if st.State != "done" {
		t.Fatalf("重试后状态 = %s, error=%s", st.State, st.Error)
	}
	if st.Retries != 1 {
		t.Fatalf("重试次数 = %d, 期望 1", st.Retries)
	}
	if st.Error != "" {
		t.Errorf("成功后不应残留错误信息: %q", st.Error)
	}
	if got, err := os.ReadFile(filepath.Join(outDir, "a.txt")); err != nil || string(got) != "retry-ok" {
		t.Errorf("重试解压结果 = %q, %v", got, err)
	}
	if _, err := os.Stat(filepath.Join(outDir, "leftover.part")); !os.IsNotExist(err) {
		t.Error("重试前应清理残留 .part")
	}
}

// TestZipExtractRetryCleansCreatedDir 验证重试前会清理任务创建的临时子目录。
func TestZipExtractRetryCleansCreatedDir(t *testing.T) {
	s, libDir := newZipTestServer(t)
	srcAbs := filepath.Join(libDir, "arc.zip")
	writeSeedZip(t, srcAbs, []zipSeed{{name: "a.txt", body: "fresh"}})

	destDir := filepath.Join(libDir, "created")
	if err := os.MkdirAll(destDir, 0o755); err != nil {
		t.Fatal(err)
	}
	// 模拟上次失败已写入的部分产物。
	if err := os.WriteFile(filepath.Join(destDir, "junk.txt"), []byte("junk"), 0o644); err != nil {
		t.Fatal(err)
	}

	job := &zipExtractJob{
		ID: "zjclean1", State: "error", Err: "boom",
		Dest: destDir, DestVPath: "/lib1/created",
		SrcAbs: srcAbs, Kind: archiveZip, Mode: "rename", CreatedDir: true,
		OwnerKey: "guest",
	}
	s.zipJobsMgr().add(job)

	rec := startZipExtract(t, s, map[string]any{"retryOf": "zjclean1"})
	if rec.Code != http.StatusOK {
		t.Fatalf("重试启动失败 %d: %s", rec.Code, rec.Body.String())
	}
	if st := waitZipJob(t, s, "zjclean1"); st.State != "done" {
		t.Fatalf("重试后状态 = %s, error=%s", st.State, st.Error)
	}
	if _, err := os.Stat(filepath.Join(destDir, "junk.txt")); !os.IsNotExist(err) {
		t.Error("重试前应清理任务创建的临时目录残留")
	}
	if got, err := os.ReadFile(filepath.Join(destDir, "a.txt")); err != nil || string(got) != "fresh" {
		t.Errorf("重试解压结果 = %q, %v", got, err)
	}
}

// TestZipExtractRetryExceedsLimit 验证超过最大重试次数时返回明确错误。
func TestZipExtractRetryExceedsLimit(t *testing.T) {
	s, libDir := newZipTestServer(t)
	outDir := filepath.Join(libDir, "out")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		t.Fatal(err)
	}
	job := &zipExtractJob{
		ID: "zjmax", State: "error", Err: "failed",
		Retries: zipExtractMaxRetries,
		Dest:    outDir, DestVPath: "/lib1/out",
		SrcAbs: filepath.Join(libDir, "arc.zip"), Kind: archiveZip, Mode: "rename",
		OwnerKey: "guest",
	}
	s.zipJobsMgr().add(job)

	rec := startZipExtract(t, s, map[string]any{"retryOf": "zjmax"})
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("超限重试应 400,实际 %d: %s", rec.Code, rec.Body.String())
	}
	if !strings.Contains(rec.Body.String(), "上限") {
		t.Errorf("错误信息应说明重试上限,实际: %s", rec.Body.String())
	}
	if st := job.snapshot(); st.State != "error" || st.Retries != zipExtractMaxRetries {
		t.Errorf("超限后任务应保持失败且重试次数不变: state=%s retries=%d", st.State, st.Retries)
	}
}

// TestZipExtractRetryRejectsNonFailed 验证只有失败任务才能重试(进行中返回 409)。
func TestZipExtractRetryRejectsNonFailed(t *testing.T) {
	s, libDir := newZipTestServer(t)
	outDir := filepath.Join(libDir, "out")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		t.Fatal(err)
	}
	job := &zipExtractJob{
		ID: "zjrun", State: "running",
		Dest: outDir, DestVPath: "/lib1/out",
		SrcAbs: filepath.Join(libDir, "arc.zip"), Kind: archiveZip, Mode: "rename",
		OwnerKey: "guest",
	}
	s.zipJobsMgr().add(job)

	rec := startZipExtract(t, s, map[string]any{"retryOf": "zjrun"})
	if rec.Code != http.StatusConflict {
		t.Fatalf("非失败任务重试应 409,实际 %d: %s", rec.Code, rec.Body.String())
	}
}
