package main

import (
	"bytes"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// thumbJPEG 是测试用的假缩略图字节:只关心原样下发,不做真实解码。
var thumbJPEG = []byte{0xFF, 0xD8, 0xFF, 0xDB, 0x00, 0x01, 0x02, 0x03, 0xFF, 0xD9}

// seedThumbCache 按 serveThumbAbs 的命名规则在磁盘缓存里预置一张缩略图,
// 返回缓存文件路径。这样测试命中缓存分支,不依赖 ffmpeg / 真实图片。
func seedThumbCache(t *testing.T, s *Server, src string, width int, data []byte) string {
	t.Helper()
	info, err := os.Stat(src)
	if err != nil {
		t.Fatalf("stat 源文件: %v", err)
	}
	out := filepath.Join(s.thumbCacheDir(src), fmt.Sprintf("%d_%d.jpg", width, info.ModTime().UnixNano()))
	if err := os.MkdirAll(filepath.Dir(out), 0o755); err != nil {
		t.Fatalf("创建缩略图目录: %v", err)
	}
	if err := os.WriteFile(out, data, 0o644); err != nil {
		t.Fatalf("写入缩略图缓存: %v", err)
	}
	return out
}

// TestThumbETagStableAndSourceDriven 校验 ETag 派生逻辑:
// 同一输入必须稳定(否则永远命中不了 304);源文件 size / mtime、缩略图宽度、
// 文件路径任一变化都必须改变取值,保证条件请求能感知内容变化。
func TestThumbETagStableAndSourceDriven(t *testing.T) {
	const (
		src  = `C:\lib\a.jpg`
		size = int64(1024)
		mod  = int64(1700000000000000000)
		w    = 320
	)
	base := thumbETag(src, size, mod, w)
	if again := thumbETag(src, size, mod, w); again != base {
		t.Fatalf("同一输入 ETag 不稳定: %q != %q", again, base)
	}
	if !strings.HasPrefix(base, `"`) || !strings.HasSuffix(base, `"`) {
		t.Fatalf("ETag 必须是带双引号的强校验值: %q", base)
	}
	if len(base) < 10 {
		t.Fatalf("ETag 取值异常: %q", base)
	}
	changed := map[string]string{
		"文件大小变化":  thumbETag(src, size+1, mod, w),
		"mtime 变化": thumbETag(src, size, mod+1, w),
		"缩略图宽度变化": thumbETag(src, size, mod, 160),
		"文件路径变化":  thumbETag(`C:\lib\b.jpg`, size, mod, w),
	}
	for name, got := range changed {
		if got == base {
			t.Errorf("%s 后 ETag 未变化: %q", name, got)
		}
	}
}

// TestServeThumbFileCacheHeaders 直接校验缓存头与条件请求语义:
// 首次 200 带 ETag / Cache-Control / Last-Modified;If-None-Match 命中 304 且无正文;
// 伪造(过期)ETag 回 200 + 完整内容;If-Modified-Since 命中同样 304。
func TestServeThumbFileCacheHeaders(t *testing.T) {
	modTime := time.Unix(1700000000, 0).UTC()
	etag := thumbETag(`C:\lib\a.jpg`, int64(len(thumbJPEG)), modTime.UnixNano(), 320)
	newReq := func() *http.Request {
		return httptest.NewRequest(http.MethodGet, "/api/thumb?w=320&vpath=%2Flib1%2Fa.jpg", nil)
	}
	serve := func(req *http.Request) *httptest.ResponseRecorder {
		rec := httptest.NewRecorder()
		serveThumbFile(rec, req, "320_1.jpg", etag, modTime, bytes.NewReader(thumbJPEG))
		return rec
	}

	// 1) 首次响应:三个缓存头齐全,正文完整。
	rec := serve(newReq())
	if rec.Code != http.StatusOK {
		t.Fatalf("首次响应状态码 = %d, want 200", rec.Code)
	}
	if got := rec.Header().Get("ETag"); got != etag {
		t.Errorf("ETag = %q, want %q", got, etag)
	}
	if got := rec.Header().Get("Cache-Control"); got != thumbCacheControl {
		t.Errorf("Cache-Control = %q, want %q", got, thumbCacheControl)
	}
	if got, want := rec.Header().Get("Last-Modified"), modTime.Format(http.TimeFormat); got != want {
		t.Errorf("Last-Modified = %q, want %q", got, want)
	}
	if got := rec.Header().Get("Vary"); got != "X-Token" {
		t.Errorf("Vary = %q, want X-Token", got)
	}
	if got := rec.Header().Get("Content-Type"); got != "image/jpeg" {
		t.Errorf("Content-Type = %q, want image/jpeg", got)
	}
	if !bytes.Equal(rec.Body.Bytes(), thumbJPEG) {
		t.Errorf("首次响应正文 = %x, want %x", rec.Body.Bytes(), thumbJPEG)
	}

	// 2) If-None-Match 命中:304,且不带正文。
	req := newReq()
	req.Header.Set("If-None-Match", etag)
	rec = serve(req)
	if rec.Code != http.StatusNotModified {
		t.Fatalf("If-None-Match 命中状态码 = %d, want 304", rec.Code)
	}
	if rec.Body.Len() != 0 {
		t.Errorf("304 响应不应带正文,实际 %d 字节", rec.Body.Len())
	}
	if got := rec.Header().Get("ETag"); got != etag {
		t.Errorf("304 仍应回传 ETag, got %q", got)
	}

	// 3) 伪造 / 过期 ETag:回 200 与完整内容。
	req = newReq()
	req.Header.Set("If-None-Match", `"stale-etag"`)
	rec = serve(req)
	if rec.Code != http.StatusOK {
		t.Fatalf("过期 ETag 状态码 = %d, want 200", rec.Code)
	}
	if !bytes.Equal(rec.Body.Bytes(), thumbJPEG) {
		t.Errorf("过期 ETag 应返回完整正文,实际 %d 字节", rec.Body.Len())
	}

	// 4) If-Modified-Since 命中:304(Last-Modified 协商生效)。
	req = newReq()
	req.Header.Set("If-Modified-Since", modTime.Format(http.TimeFormat))
	rec = serve(req)
	if rec.Code != http.StatusNotModified {
		t.Fatalf("If-Modified-Since 命中状态码 = %d, want 304", rec.Code)
	}
	if rec.Body.Len() != 0 {
		t.Errorf("IMS 304 不应带正文,实际 %d 字节", rec.Body.Len())
	}
}

// TestHandleThumbCacheHeaders 走真实的 /api/thumb handler(预置磁盘缓存,
// 不依赖 ffmpeg):校验缓存头、304 协商,以及源文件被替换后旧 ETag 失效。
func TestHandleThumbCacheHeaders(t *testing.T) {
	libDir, dataDir := t.TempDir(), t.TempDir()
	src := filepath.Join(libDir, "a.jpg")
	if err := os.WriteFile(src, []byte("fake-source-bytes"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{DataDir: dataDir, Libraries: []Library{{ID: "lib1", Path: libDir, Enabled: true}}}}
	seedThumbCache(t, s, src, 320, thumbJPEG)

	reqURL := "/api/thumb?w=320&vpath=" + url.QueryEscape("/lib1/a.jpg")
	get := func(ifNoneMatch string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodGet, reqURL, nil)
		if ifNoneMatch != "" {
			req.Header.Set("If-None-Match", ifNoneMatch)
		}
		rec := httptest.NewRecorder()
		s.handleThumb(rec, req)
		return rec
	}

	rec := get("")
	if rec.Code != http.StatusOK {
		t.Fatalf("首次响应状态码 = %d, want 200 (body=%s)", rec.Code, rec.Body.String())
	}
	etag := rec.Header().Get("ETag")
	if etag == "" {
		t.Fatal("首次响应缺少 ETag")
	}
	if got := rec.Header().Get("Cache-Control"); got != thumbCacheControl {
		t.Errorf("Cache-Control = %q, want %q", got, thumbCacheControl)
	}
	if rec.Header().Get("Last-Modified") == "" {
		t.Error("首次响应缺少 Last-Modified")
	}
	if !bytes.Equal(rec.Body.Bytes(), thumbJPEG) {
		t.Errorf("首次响应正文不符: %d 字节", rec.Body.Len())
	}

	// 条件请求命中:304 且无正文。
	rec = get(etag)
	if rec.Code != http.StatusNotModified {
		t.Fatalf("条件请求状态码 = %d, want 304", rec.Code)
	}
	if rec.Body.Len() != 0 {
		t.Errorf("304 响应不应带正文,实际 %d 字节", rec.Body.Len())
	}

	// 源文件被替换(size+mtime 变化)→ 旧 ETag 必须失效:200 + 新缩略图。
	newThumb := []byte{0xFF, 0xD8, 0x11, 0x22, 0x33, 0x44, 0xFF, 0xD9}
	if err := os.WriteFile(src, []byte("fake-source-bytes-changed"), 0o644); err != nil {
		t.Fatal(err)
	}
	fresh := time.Unix(1800000000, 0)
	if err := os.Chtimes(src, fresh, fresh); err != nil {
		t.Fatal(err)
	}
	seedThumbCache(t, s, src, 320, newThumb)

	rec = get(etag)
	if rec.Code != http.StatusOK {
		t.Fatalf("源文件变化后状态码 = %d, want 200", rec.Code)
	}
	if newETag := rec.Header().Get("ETag"); newETag == etag {
		t.Errorf("源文件变化后 ETag 未失效: %q", newETag)
	}
	if !bytes.Equal(rec.Body.Bytes(), newThumb) {
		t.Errorf("源文件变化后正文为旧缩略图")
	}
}

// TestThumbAuthSemanticsUnchanged 校验补齐缓存头后鉴权语义不变:
// 无 token / 错 token → 401、正确 token → 200;保险箱内文件仍按既有规则 403。
func TestThumbAuthSemanticsUnchanged(t *testing.T) {
	libDir := t.TempDir()
	cfg := &Config{
		DataDir:   t.TempDir(),
		Token:     "thumb-cache-test-token",
		Libraries: []Library{{ID: "lib1", Path: libDir, Enabled: true}},
	}
	s := NewServer(cfg)

	src := filepath.Join(libDir, "a.jpg")
	if err := os.WriteFile(src, []byte("fake-source-bytes"), 0o644); err != nil {
		t.Fatal(err)
	}
	seedThumbCache(t, s, src, 320, thumbJPEG)

	// 保险箱目录下的文件不得经普通缩略图接口访问(既有 403 语义)。
	vaultFile := filepath.Join(s.vaultDir(), "secret.jpg")
	if err := os.MkdirAll(filepath.Dir(vaultFile), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(vaultFile, []byte("secret"), 0o644); err != nil {
		t.Fatal(err)
	}

	base := "/api/thumb?w=320&vpath=" + url.QueryEscape("/lib1/a.jpg")
	get := func(path string) *httptest.ResponseRecorder {
		rec := httptest.NewRecorder()
		s.mux.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, path, nil))
		return rec
	}

	if rec := get(base); rec.Code != http.StatusUnauthorized {
		t.Errorf("无 token 状态码 = %d, want 401", rec.Code)
	}
	if rec := get(base + "&token=wrong"); rec.Code != http.StatusUnauthorized {
		t.Errorf("错误 token 状态码 = %d, want 401", rec.Code)
	}
	rec := get(base + "&token=" + url.QueryEscape(cfg.Token))
	if rec.Code != http.StatusOK {
		t.Fatalf("正确 token 状态码 = %d, want 200 (body=%s)", rec.Code, rec.Body.String())
	}
	if rec.Header().Get("ETag") == "" {
		t.Error("鉴权通过的响应缺少 ETag")
	}

	vaultURL := "/api/thumb?w=320&vpath=" + url.QueryEscape("/lib1/.linNasVault/secret.jpg") + "&token=" + url.QueryEscape(cfg.Token)
	if rec := get(vaultURL); rec.Code != http.StatusForbidden {
		t.Errorf("保险箱路径状态码 = %d, want 403", rec.Code)
	}
}

// TestWriteVaultThumbCacheHeaders 保险箱缩略图同样补齐 ETag / Last-Modified 与 304,
// 但缓存时长保持 300 秒(锁定 / 换密钥后应尽快失效)。
func TestWriteVaultThumbCacheHeaders(t *testing.T) {
	modTime := time.Unix(1700000000, 0).UTC()
	etag := thumbETag(`C:\vault\a.jpg`, 0, modTime.UnixNano(), 320)
	newReq := func() *http.Request {
		return httptest.NewRequest(http.MethodGet, "/api/vault/thumb?w=320&path=a.jpg", nil)
	}

	rec := httptest.NewRecorder()
	writeVaultThumb(rec, newReq(), thumbJPEG, etag, modTime)
	if rec.Code != http.StatusOK {
		t.Fatalf("状态码 = %d, want 200", rec.Code)
	}
	if got := rec.Header().Get("ETag"); got != etag {
		t.Errorf("ETag = %q, want %q", got, etag)
	}
	if got := rec.Header().Get("Cache-Control"); got != "private, max-age=300" {
		t.Errorf("Cache-Control = %q, want private, max-age=300", got)
	}
	if got, want := rec.Header().Get("Last-Modified"), modTime.Format(http.TimeFormat); got != want {
		t.Errorf("Last-Modified = %q, want %q", got, want)
	}
	if !bytes.Equal(rec.Body.Bytes(), thumbJPEG) {
		t.Errorf("正文 = %x, want %x", rec.Body.Bytes(), thumbJPEG)
	}

	req := newReq()
	req.Header.Set("If-None-Match", etag)
	rec = httptest.NewRecorder()
	writeVaultThumb(rec, req, thumbJPEG, etag, modTime)
	if rec.Code != http.StatusNotModified {
		t.Fatalf("条件请求状态码 = %d, want 304", rec.Code)
	}
	if rec.Body.Len() != 0 {
		t.Errorf("304 响应不应带正文,实际 %d 字节", rec.Body.Len())
	}
}
