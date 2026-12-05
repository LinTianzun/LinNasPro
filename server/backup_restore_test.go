package main

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// 备份恢复是「把外部文件解到本机磁盘」的高危路径:必须能挡住越界路径、
// 截断/损坏归档、错误口令与内容被篡改的归档,并且失败时不留半成品目录。

// writeValidArchive 用正式写入器生成一个合法归档(entries 即内容)。
func writeValidArchive(t *testing.T, path, password string, entries []backupEntry) {
	t.Helper()
	f, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	if err := writeBackupStream(f, password, entries); err != nil {
		t.Fatalf("writeBackupStream: %v", err)
	}
}

// writeRawArchive 直接拼「备份头 + tar.gz」,用于构造恶意/畸形归档。
// files 为 nil 时不写 manifest.json。
func writeRawArchive(t *testing.T, path string, files map[string][]byte) {
	t.Helper()
	var buf bytes.Buffer
	if err := writeBackupHeader(&buf, false, make([]byte, 16), make([]byte, 8)); err != nil {
		t.Fatalf("writeBackupHeader: %v", err)
	}
	gz := gzip.NewWriter(&buf)
	tw := tar.NewWriter(gz)
	for name, data := range files {
		if err := tw.WriteHeader(&tar.Header{
			Name: name, Mode: 0o600, Size: int64(len(data)), Typeflag: tar.TypeReg,
		}); err != nil {
			t.Fatalf("tar header %q: %v", name, err)
		}
		if _, err := tw.Write(data); err != nil {
			t.Fatalf("tar write %q: %v", name, err)
		}
	}
	if err := tw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := gz.Close(); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, buf.Bytes(), 0o600); err != nil {
		t.Fatal(err)
	}
}

func manifestBytes(t *testing.T, files ...backupManifestFile) []byte {
	t.Helper()
	raw, err := json.Marshal(backupManifest{
		Format: backupFormat, CreatedAt: 1, Version: "test", Files: files,
	})
	if err != nil {
		t.Fatal(err)
	}
	return raw
}

// 归档里出现 ".." 必须被拒绝,且不能真的在目标目录之外落下文件。
func TestRestoreRejectsPathTraversal(t *testing.T) {
	dir := t.TempDir()
	archive := filepath.Join(dir, "evil.lnbak")
	writeRawArchive(t, archive, map[string][]byte{
		"../escaped.txt": []byte("pwned"),
	})

	dest := filepath.Join(dir, "restore")
	_, err := restoreBackupArchive(archive, dest, "")
	if err == nil {
		t.Fatal("含 .. 的归档应被拒绝")
	}
	if !strings.Contains(err.Error(), "非法路径") && !strings.Contains(err.Error(), "越界路径") {
		t.Fatalf("错误信息未指明路径问题: %v", err)
	}
	if _, statErr := os.Stat(filepath.Join(dir, "escaped.txt")); statErr == nil {
		t.Fatal("文件被写到了目标目录之外")
	}
	if _, statErr := os.Stat(dest); statErr == nil {
		t.Fatal("失败时不应留下最终目录")
	}
}

// 截断的归档(下载/拷贝中断)必须明确报错,而不是恢复出半套数据。
func TestRestoreRejectsTruncatedArchive(t *testing.T) {
	dir := t.TempDir()
	archive := filepath.Join(dir, "full.lnbak")
	writeValidArchive(t, archive, "", []backupEntry{{Name: "a.txt", Data: bytes.Repeat([]byte("x"), 4096)}})

	raw, err := os.ReadFile(archive)
	if err != nil {
		t.Fatal(err)
	}
	truncated := filepath.Join(dir, "truncated.lnbak")
	if err := os.WriteFile(truncated, raw[:len(raw)/2], 0o600); err != nil {
		t.Fatal(err)
	}

	dest := filepath.Join(dir, "restore")
	if _, err := restoreBackupArchive(truncated, dest, ""); err == nil {
		t.Fatal("截断归档应报错")
	}
	if _, statErr := os.Stat(dest); statErr == nil {
		t.Fatal("失败时不应留下最终目录")
	}
	if _, statErr := os.Stat(dest + ".partial"); statErr == nil {
		t.Fatal("失败时应清掉 .partial 临时目录")
	}
}

// 加密归档用错口令必须失败,不能解出垃圾数据。
func TestRestoreRejectsWrongPassword(t *testing.T) {
	dir := t.TempDir()
	archive := filepath.Join(dir, "enc.lnbak")
	writeValidArchive(t, archive, "correct-horse", []backupEntry{{Name: "a.txt", Data: []byte("secret")}})

	dest := filepath.Join(dir, "restore")
	_, err := restoreBackupArchive(archive, dest, "wrong-password")
	if err == nil {
		t.Fatal("错误口令应恢复失败")
	}
	if _, statErr := os.Stat(dest); statErr == nil {
		t.Fatal("失败时不应留下最终目录")
	}

	// 正确口令应成功,确认失败原因确实是口令而不是别的。
	okDest := filepath.Join(dir, "restore-ok")
	if _, err := restoreBackupArchive(archive, okDest, "correct-horse"); err != nil {
		t.Fatalf("正确口令应恢复成功: %v", err)
	}
	if b, err := os.ReadFile(filepath.Join(okDest, "a.txt")); err != nil || string(b) != "secret" {
		t.Fatalf("恢复内容不符: %q err=%v", b, err)
	}
}

// manifest 里声明的大小/哈希与归档内容不一致时必须拒绝(归档被篡改)。
func TestRestoreDetectsTamperedContent(t *testing.T) {
	dir := t.TempDir()
	archive := filepath.Join(dir, "tampered.lnbak")
	writeRawArchive(t, archive, map[string][]byte{
		"a.txt": []byte("actual"),
		"manifest.json": manifestBytes(t, backupManifestFile{
			Path: "a.txt", Size: 999, SHA256: "deadbeef",
		}),
	})

	dest := filepath.Join(dir, "restore")
	_, err := restoreBackupArchive(archive, dest, "")
	if err == nil || !strings.Contains(err.Error(), "校验失败") {
		t.Fatalf("应报文件校验失败, 得到 %v", err)
	}
}

// manifest 声明了文件但归档里没有,必须报「归档缺少文件」。
func TestRestoreDetectsMissingFile(t *testing.T) {
	dir := t.TempDir()
	archive := filepath.Join(dir, "missing.lnbak")
	writeRawArchive(t, archive, map[string][]byte{
		"manifest.json": manifestBytes(t, backupManifestFile{Path: "gone.txt", Size: 1, SHA256: "x"}),
	})

	dest := filepath.Join(dir, "restore")
	_, err := restoreBackupArchive(archive, dest, "")
	if err == nil || !strings.Contains(err.Error(), "缺少文件") {
		t.Fatalf("应报缺少文件, 得到 %v", err)
	}
}

// 没有 manifest.json 的归档不能恢复。
func TestRestoreRequiresManifest(t *testing.T) {
	dir := t.TempDir()
	archive := filepath.Join(dir, "nomanifest.lnbak")
	writeRawArchive(t, archive, map[string][]byte{"a.txt": []byte("x")})

	dest := filepath.Join(dir, "restore")
	_, err := restoreBackupArchive(archive, dest, "")
	if err == nil || !strings.Contains(err.Error(), "manifest.json") {
		t.Fatalf("应报缺少 manifest, 得到 %v", err)
	}
}

// 目标目录已存在时拒绝,避免覆盖用户已有数据。
func TestRestoreRejectsExistingDest(t *testing.T) {
	dir := t.TempDir()
	archive := filepath.Join(dir, "ok.lnbak")
	writeValidArchive(t, archive, "", []backupEntry{{Name: "a.txt", Data: []byte("x")}})

	dest := filepath.Join(dir, "occupied")
	if err := os.MkdirAll(dest, 0o755); err != nil {
		t.Fatal(err)
	}
	_, err := restoreBackupArchive(archive, dest, "")
	if err == nil || !strings.Contains(err.Error(), "已存在") {
		t.Fatalf("目标已存在应拒绝, 得到 %v", err)
	}
}

// 不是本产品归档的普通文件必须被识别出来,不能当成空归档处理。
func TestRestoreRejectsForeignFile(t *testing.T) {
	dir := t.TempDir()
	archive := filepath.Join(dir, "random.bin")
	if err := os.WriteFile(archive, bytes.Repeat([]byte("z"), 4096), 0o600); err != nil {
		t.Fatal(err)
	}
	dest := filepath.Join(dir, "restore")
	_, err := restoreBackupArchive(archive, dest, "")
	if err == nil || !strings.Contains(err.Error(), "不是有效的") {
		t.Fatalf("应识别为非本产品归档, 得到 %v", err)
	}
}
