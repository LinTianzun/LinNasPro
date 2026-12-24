package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
)

// TestVaultBlockOffsetMatchesActualLayout 校验 O(1) 块偏移计算与容器实际布局一致。
func TestVaultBlockOffsetMatchesActualLayout(t *testing.T) {
	const dataStart = int64(lvaultHeaderReserve)
	full := int64(lvaultNonceSize + lvaultBlockSize + lvaultTagSize)
	if got := blockOffset(dataStart, 0, lvaultBlockSize); got != dataStart {
		t.Fatalf("blockOffset(0) = %d, want %d", got, dataStart)
	}
	for i := uint64(1); i < 64; i++ {
		want := dataStart + int64(i)*full
		if got := blockOffset(dataStart, i, lvaultBlockSize); got != want {
			t.Fatalf("blockOffset(%d) = %d, want %d", i, got, want)
		}
	}
}

// TestEncryptedFileReadAtEOFContract 读到的字节少于请求长度时必须返回 io.EOF。
func TestEncryptedFileReadAtEOFContract(t *testing.T) {
	plain := make([]byte, lvaultBlockSize*2+123)
	fillPattern(plain)
	dst := t.TempDir() + "/eof.lvault"
	mk := testMasterKey(t)
	if _, err := writeEncryptedStream(dst, bytes.NewReader(plain), mk); err != nil {
		t.Fatalf("writeEncryptedStream: %v", err)
	}
	ef, err := openEncryptedFile(dst, mk)
	if err != nil {
		t.Fatalf("openEncryptedFile: %v", err)
	}
	defer func() { _ = ef.Close() }()
	// 跨块读取:请求 3 个块,但文件只剩最后 123 字节。
	buf := make([]byte, lvaultBlockSize*3)
	n, err := ef.ReadAt(buf, lvaultBlockSize*2)
	if n != 123 || err != io.EOF {
		t.Fatalf("ReadAt tail = (%d, %v), want (123, io.EOF)", n, err)
	}
	if !bytes.Equal(buf[:n], plain[lvaultBlockSize*2:]) {
		t.Fatalf("tail content mismatch")
	}
}

// TestVaultConcurrentUploadSameNameKeepsIntegrity 并发上传同名文件时,
// 每个请求必须拿到不同显示名,且每份容器内容都完整、互不覆盖。
func TestVaultConcurrentUploadSameNameKeepsIntegrity(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "concurrent-pass")
	tok := mustUnlockVault(t, s, "concurrent-pass")

	const workers = 8
	type result struct {
		data []byte
		name string
		err  string
	}
	results := make([]result, workers)
	start := make(chan struct{})
	var wg sync.WaitGroup
	for i := 0; i < workers; i++ {
		data := make([]byte, lvaultBlockSize*2+137+i*31)
		fillPattern(data)
		// 每个请求内容唯一,便于发现覆盖/串写。
		copy(data, []byte(fmt.Sprintf("worker-%02d|", i)))
		results[i].data = data
		wg.Add(1)
		go func(idx int, payload []byte) {
			defer wg.Done()
			<-start
			q := url.Values{}
			q.Set("name", "same.bin")
			q.Set("path", "")
			q.Set("vt", tok)
			rec := httptest.NewRecorder()
			req := httptest.NewRequest(http.MethodPost, "/api/vault/upload?"+q.Encode(), bytes.NewReader(payload))
			s.handleVaultUpload(rec, req)
			if rec.Code != http.StatusOK {
				results[idx].err = fmt.Sprintf("status %d: %s", rec.Code, rec.Body.String())
				return
			}
			var out struct {
				Name string `json:"name"`
				Size int64  `json:"size"`
			}
			if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil || out.Name == "" {
				results[idx].err = fmt.Sprintf("bad response %q: %v", rec.Body.String(), err)
				return
			}
			if out.Size != int64(len(payload)) {
				results[idx].err = fmt.Sprintf("size = %d, want %d", out.Size, len(payload))
				return
			}
			results[idx].name = out.Name
		}(i, data)
	}
	close(start)
	wg.Wait()

	seen := map[string]int{}
	for i, r := range results {
		if r.err != "" {
			t.Fatalf("worker %d failed: %s", i, r.err)
		}
		if prev, dup := seen[r.name]; dup {
			t.Fatalf("workers %d and %d got the same display name %q", prev, i, r.name)
		}
		seen[r.name] = i
	}
	ents := vaultListEntries(t, s, tok, "")
	if len(ents) != workers {
		t.Fatalf("vault entries = %d, want %d", len(ents), workers)
	}
	for i, r := range results {
		q := url.Values{}
		q.Set("path", r.name)
		q.Set("vt", tok)
		rec := httptest.NewRecorder()
		s.handleVaultRaw(rec, httptest.NewRequest(http.MethodGet, "/api/vault/raw?"+q.Encode(), nil))
		if rec.Code != http.StatusOK {
			t.Fatalf("worker %d raw %q status = %d body=%s", i, r.name, rec.Code, rec.Body.String())
		}
		if !bytes.Equal(rec.Body.Bytes(), r.data) {
			t.Fatalf("worker %d content of %q corrupted: got %d bytes, want %d", i, r.name, rec.Body.Len(), len(r.data))
		}
	}
	disk, err := os.ReadDir(s.vaultDir())
	if err != nil {
		t.Fatal(err)
	}
	containers := 0
	for _, e := range disk {
		if !e.IsDir() && strings.HasSuffix(e.Name(), vaultExt) {
			containers++
		}
	}
	if containers != workers {
		t.Fatalf("disk containers = %d, want %d", containers, workers)
	}
}

// TestVaultExportTruncatedContainerKeepsSourceAndCleansDest 截断/损坏的容器导出必须失败,
// 不删除源容器,也不在目标目录留下半截明文。
func TestVaultExportTruncatedContainerKeepsSourceAndCleansDest(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "truncated-export")
	tok := mustUnlockVault(t, s, "truncated-export")

	plain := make([]byte, lvaultBlockSize*3+55)
	fillPattern(plain)
	uploadVaultFile(t, s, tok, "", "broken.mp4", plain)
	mk := vaultTestKey(t, tok)
	abs, isEnc := vaultTestDiskPath(t, s, mk, "broken.mp4")
	if !isEnc {
		t.Fatalf("uploaded file is not an encrypted container")
	}
	// 去掉最后一个块的部分字节,模拟拷贝中断 / 磁盘损坏。
	info, err := os.Stat(abs)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.Truncate(abs, info.Size()-17); err != nil {
		t.Fatal(err)
	}

	rec := callVaultHandler(t, s.handleVaultExport, http.MethodPost, "/api/vault/export?vt="+tok,
		map[string]any{"paths": []string{"broken.mp4"}, "dest": "/lib1"})
	if rec.Code != http.StatusOK {
		t.Fatalf("export status = %d, want 200 envelope; body: %s", rec.Code, rec.Body.String())
	}
	var out struct {
		OK     bool     `json:"ok"`
		Count  int      `json:"count"`
		Errors []string `json:"errors"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode export result: %v; body: %s", err, rec.Body.String())
	}
	if out.OK || out.Count != 0 || len(out.Errors) == 0 {
		t.Fatalf("truncated export result = %+v, want ok=false count=0 with errors", out)
	}
	if _, err := os.Stat(filepath.Join(s.cfg.Libraries[0].Path, "broken.mp4")); !os.IsNotExist(err) {
		t.Fatalf("partial plaintext should not remain in library, stat err = %v", err)
	}
	if _, err := os.Stat(abs); err != nil {
		t.Fatalf("source container must be kept after failed export: %v", err)
	}
	if ents := vaultListEntries(t, s, tok, ""); len(ents) != 1 || ents[0].Name != "broken.mp4" {
		t.Fatalf("vault listing after failed export = %+v, want broken.mp4 kept", ents)
	}
}

// TestVaultZipRejectsTruncatedContainer 截断的容器在打包下载前被预检拦下,
// 不再返回 HTTP 200 + 半截 zip。
func TestVaultZipRejectsTruncatedContainer(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "zip-truncated")
	tok := mustUnlockVault(t, s, "zip-truncated")
	plain := make([]byte, lvaultBlockSize*2+321)
	fillPattern(plain)
	uploadVaultFile(t, s, tok, "", "zipbad.mp4", plain)
	mk := vaultTestKey(t, tok)
	abs, isEnc := vaultTestDiskPath(t, s, mk, "zipbad.mp4")
	if !isEnc {
		t.Fatalf("uploaded file is not an encrypted container")
	}
	info, err := os.Stat(abs)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.Truncate(abs, info.Size()-9); err != nil {
		t.Fatal(err)
	}
	q := url.Values{}
	q.Set("paths", "zipbad.mp4")
	q.Set("vt", tok)
	rec := httptest.NewRecorder()
	s.handleVaultZip(rec, httptest.NewRequest(http.MethodGet, "/api/vault/zip?"+q.Encode(), nil))
	if rec.Code == http.StatusOK {
		t.Fatalf("truncated zip download returned 200, want error")
	}
	if bytes.HasPrefix(rec.Body.Bytes(), []byte("PK")) {
		t.Fatalf("truncated zip download still emitted zip bytes")
	}
}

// TestVaultTempLockPurgesPlaintext 锁定保险箱后,该登录态之前导出的转码临时明文必须立即失效。
func TestVaultTempLockPurgesPlaintext(t *testing.T) {
	s := newVaultTestServer(t)
	dir := testTranscodeTempDir(t)
	mustSetupVault(t, s, "lock-temp-pass")
	tok := mustUnlockVault(t, s, "lock-temp-pass")
	uploadVaultFile(t, s, tok, "", "clip.mkv", bytes.Repeat([]byte("LOCK-VAULT-"), 512))

	req := httptest.NewRequest(http.MethodPost, "/api/vault/temp?path=clip.mkv&vt="+tok, nil)
	req.Header.Set("X-Token", "lock-session")
	rec := httptest.NewRecorder()
	s.handleVaultTemp(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("temp export status = %d body=%s", rec.Code, rec.Body.String())
	}
	var out struct {
		URL string `json:"url"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &out)
	sid := strings.TrimPrefix(out.URL, "/api/temp?sid=")
	if sid == "" {
		t.Fatalf("missing sid in %q", rec.Body.String())
	}
	serve := func() int {
		r := httptest.NewRequest(http.MethodGet, "/api/temp?sid="+sid, nil)
		r.Header.Set("X-Token", "lock-session")
		rr := httptest.NewRecorder()
		s.handleTempMedia(rr, r)
		return rr.Code
	}
	if code := serve(); code != http.StatusOK {
		t.Fatalf("temp media before lock = %d, want 200", code)
	}

	lockReq := httptest.NewRequest(http.MethodPost, "/api/vault/lock?vt="+tok, nil)
	lockReq.Header.Set("X-Token", "lock-session")
	lockRec := httptest.NewRecorder()
	s.handleVaultLock(lockRec, lockReq)
	if lockRec.Code != http.StatusOK {
		t.Fatalf("lock status = %d body=%s", lockRec.Code, lockRec.Body.String())
	}
	if code := serve(); code != http.StatusNotFound {
		t.Fatalf("temp media after lock = %d, want 404", code)
	}
	if left, _ := os.ReadDir(dir); len(left) != 0 {
		t.Fatalf("temp dir should be empty after lock, got %d entries", len(left))
	}
}

// TestVaultTempReuseKeyedByContent 同名文件被删除后重新上传新内容,
// 不能再复用之前导出的旧明文地址。
func TestVaultTempReuseKeyedByContent(t *testing.T) {
	s := newVaultTestServer(t)
	testTranscodeTempDir(t)
	mustSetupVault(t, s, "reuse-key-pass")
	tok := mustUnlockVault(t, s, "reuse-key-pass")
	oldPayload := bytes.Repeat([]byte("OLD-CONTENT-"), 300)
	newPayload := bytes.Repeat([]byte("NEW-CONTENT-DIFFERENT-LENGTH-"), 420)
	uploadVaultFile(t, s, tok, "", "movie.mkv", oldPayload)

	export := func() (int, string, int64) {
		req := httptest.NewRequest(http.MethodPost, "/api/vault/temp?path=movie.mkv&vt="+tok, nil)
		req.Header.Set("X-Token", "reuse-session")
		rec := httptest.NewRecorder()
		s.handleVaultTemp(rec, req)
		var out struct {
			URL   string `json:"url"`
			Bytes int64  `json:"bytes"`
		}
		_ = json.Unmarshal(rec.Body.Bytes(), &out)
		return rec.Code, out.URL, out.Bytes
	}
	code, url1, bytes1 := export()
	if code != http.StatusOK || bytes1 != int64(len(oldPayload)) {
		t.Fatalf("first export = (%d, %q, %d), want 200 old size", code, url1, bytes1)
	}

	mk := vaultTestKey(t, tok)
	abs, _ := vaultTestDiskPath(t, s, mk, "movie.mkv")
	if err := os.Remove(abs); err != nil {
		t.Fatalf("remove old container: %v", err)
	}
	uploadVaultFile(t, s, tok, "", "movie.mkv", newPayload)

	code, url2, bytes2 := export()
	if code != http.StatusOK || bytes2 != int64(len(newPayload)) {
		t.Fatalf("second export = (%d, %q, %d), want 200 new size %d", code, url2, bytes2, len(newPayload))
	}
	if url2 == url1 {
		t.Fatalf("re-uploaded file reused stale temp url %q", url2)
	}
	sid := strings.TrimPrefix(url2, "/api/temp?sid=")
	r := httptest.NewRequest(http.MethodGet, "/api/temp?sid="+sid, nil)
	r.Header.Set("X-Token", "reuse-session")
	rr := httptest.NewRecorder()
	s.handleTempMedia(rr, r)
	if rr.Code != http.StatusOK || !bytes.Equal(rr.Body.Bytes(), newPayload) {
		t.Fatalf("new temp content status=%d len=%d, want new payload", rr.Code, rr.Body.Len())
	}
}