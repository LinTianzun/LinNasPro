package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// testTranscodeTempDir 给 transcodeTemps 挂一个临时目录并复位登记表。
func testTranscodeTempDir(t *testing.T) string {
	t.Helper()
	dir := filepath.Join(t.TempDir(), "transcode-temp")
	transcodeTemps.mu.Lock()
	transcodeTemps.entries = map[string]*transcodeTempEntry{}
	transcodeTemps.mu.Unlock()
	vaultTempStartLimiter = newRateLimiter()
	transcodeTemps.setDir(dir)
	t.Cleanup(func() {
		transcodeTemps.purgeAll()
		transcodeTemps.mu.Lock()
		transcodeTemps.dir = ""
		transcodeTemps.mu.Unlock()
		vaultTempStartLimiter = newRateLimiter()
	})
	return dir
}

// TestVaultTempExportDecryptsToPlainFile 验证保险箱视频转码桥:
// 已解锁 → 导出后的临时地址能完整读出明文、支持 Range、且只有发起者能取,
// 释放后文件被删除。
func TestVaultTempExportDecryptsToPlainFile(t *testing.T) {
	s := newVaultTestServer(t)
	dir := testTranscodeTempDir(t)
	mustSetupVault(t, s, "goodpass")
	tok, _ := unlockVault(t, s, "goodpass")

	payload := bytes.Repeat([]byte("LINNAS-VAULT-VIDEO-"), 4096) // 80 KiB,跨多个 64KB 块
	uploadVaultFile(t, s, tok, "", "clip.mkv", payload)

	req := httptest.NewRequest(http.MethodPost, "/api/vault/temp?path=clip.mkv&vt="+tok, nil)
	req.Header.Set("X-Token", "web-session")
	rec := httptest.NewRecorder()
	s.handleVaultTemp(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("export status = %d, want 200; body: %s", rec.Code, rec.Body.String())
	}
	var out struct {
		URL   string `json:"url"`
		Bytes int64  `json:"bytes"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode export response: %v", err)
	}
	if out.Bytes != int64(len(payload)) {
		t.Fatalf("exported bytes = %d, want %d", out.Bytes, len(payload))
	}
	if !strings.HasPrefix(out.URL, "/api/temp?sid=") {
		t.Fatalf("export url = %q, want /api/temp?sid=<token>", out.URL)
	}
	sid := strings.TrimPrefix(out.URL, "/api/temp?sid=")

	// 落地的临时文件必须就是明文副本(转码器读的就是它)。
	ents, err := os.ReadDir(dir)
	if err != nil || len(ents) != 1 {
		t.Fatalf("temp dir entries = %v (err %v), want exactly one", ents, err)
	}
	got, err := os.ReadFile(filepath.Join(dir, ents[0].Name()))
	if err != nil {
		t.Fatalf("read temp file: %v", err)
	}
	if !bytes.Equal(got, payload) {
		t.Fatalf("temp file content mismatch: got %d bytes, want %d", len(got), len(payload))
	}

	// 同归属读全量
	serve := func(owner, rangeHdr string) *httptest.ResponseRecorder {
		r := httptest.NewRequest(http.MethodGet, "/api/temp?sid="+sid, nil)
		r.Header.Set("X-Token", owner)
		if rangeHdr != "" {
			r.Header.Set("Range", rangeHdr)
		}
		rr := httptest.NewRecorder()
		s.handleTempMedia(rr, r)
		return rr
	}
	full := serve("web-session", "")
	if full.Code != http.StatusOK || !bytes.Equal(full.Body.Bytes(), payload) {
		t.Fatalf("temp media status = %d len = %d, want 200 / %d", full.Code, full.Body.Len(), len(payload))
	}
	rng := serve("web-session", "bytes=10-19")
	if rng.Code != http.StatusPartialContent || rng.Body.String() != string(payload[10:20]) {
		t.Fatalf("range status = %d body = %q, want 206 %q", rng.Code, rng.Body.String(), string(payload[10:20]))
	}
	// 别的登录令牌不能用这条地址(临时地址绑定发起者)
	if other := serve("another-session", ""); other.Code != http.StatusNotFound {
		t.Fatalf("foreign owner status = %d, want 404", other.Code)
	}

	// 释放后地址立即失效、文件被删除
	transcodeTemps.release(sid)
	if gone := serve("web-session", ""); gone.Code != http.StatusNotFound {
		t.Fatalf("released status = %d, want 404", gone.Code)
	}
	if left, _ := os.ReadDir(dir); len(left) != 0 {
		t.Fatalf("temp dir should be empty after release, got %d entries", len(left))
	}
}

// TestVaultTempExportRejects 验证未解锁、目录项、未启用导读区三种拒绝路径。
func TestVaultTempExportRejects(t *testing.T) {
	s := newVaultTestServer(t)
	testTranscodeTempDir(t)
	mustSetupVault(t, s, "goodpass")
	tok, _ := unlockVault(t, s, "goodpass")
	uploadVaultFile(t, s, tok, "", "clip.mp4", []byte("x"))
	if rec := callVaultHandler(t, s.handleVaultMkdir, http.MethodPost, "/api/vault/mkdir?vt="+tok,
		map[string]string{"path": "d1"}); rec.Code != http.StatusOK {
		t.Fatalf("mkdir status = %d; body: %s", rec.Code, rec.Body.String())
	}

	cases := []struct {
		name   string
		target string
		want   int
	}{
		{"未解锁 401", "/api/vault/temp?path=clip.mp4&vt=deadbeef", http.StatusUnauthorized},
		{"目录 400", "/api/vault/temp?path=d1&vt=" + tok, http.StatusBadRequest},
		{"不存在 404", "/api/vault/temp?path=nope.mp4&vt=" + tok, http.StatusNotFound},
	}
	for _, tc := range cases {
		rec := httptest.NewRecorder()
		s.handleVaultTemp(rec, httptest.NewRequest(http.MethodPost, tc.target, nil))
		if rec.Code != tc.want {
			t.Errorf("%s: status = %d, want %d; body: %s", tc.name, rec.Code, tc.want, rec.Body.String())
		}
	}

	// 导读区未启用(DataDir 缺失)时明确回 501,而不是写出明文。
	transcodeTemps.mu.Lock()
	transcodeTemps.dir = ""
	transcodeTemps.mu.Unlock()
	rec := httptest.NewRecorder()
	s.handleVaultTemp(rec, httptest.NewRequest(http.MethodPost, "/api/vault/temp?path=clip.mp4&vt="+tok, nil))
	if rec.Code != http.StatusNotImplemented {
		t.Fatalf("disabled store status = %d, want 501; body: %s", rec.Code, rec.Body.String())
	}

	// 未登记的会话号一律 404
	rec = httptest.NewRecorder()
	s.handleTempMedia(rec, httptest.NewRequest(http.MethodGet, "/api/temp?sid=bogus", nil))
	if rec.Code != http.StatusNotFound {
		t.Fatalf("unknown sid status = %d, want 404", rec.Code)
	}
}
