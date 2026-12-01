package main

import (
	"bytes"
	"compress/gzip"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"testing/fstest"
)

var (
	testUIIndex = []byte("<!doctype html><html><body><div id=\"app\"></div></body></html>")
	testUIJS    = []byte("console.log('hello ui');\n" + strings.Repeat("// padding line\n", 64))
	testUISVG   = []byte(`<svg xmlns="http://www.w3.org/2000/svg"><rect width="8" height="8"/></svg>`)
)

func newTestUIHandler() http.Handler {
	return newUIHandler(fstest.MapFS{
		"index.html":           {Data: testUIIndex},
		"assets/app-abc123.js": {Data: testUIJS},
		"favicon.svg":          {Data: testUISVG},
	}, true)
}

// /ui/ 应返回 index.html:显式 Content-Type、nosniff、协商缓存与 ETag。
func TestUIHandlerServesIndexWithNoCache(t *testing.T) {
	h := newTestUIHandler()
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/ui/", nil))

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200", rec.Code)
	}
	if ct := rec.Header().Get("Content-Type"); ct != "text/html; charset=utf-8" {
		t.Errorf("Content-Type = %q, want text/html; charset=utf-8", ct)
	}
	if got := rec.Header().Get("X-Content-Type-Options"); got != "nosniff" {
		t.Errorf("X-Content-Type-Options = %q, want nosniff", got)
	}
	if cc := rec.Header().Get("Cache-Control"); cc != "no-cache" {
		t.Errorf("index.html Cache-Control = %q, want no-cache", cc)
	}
	if rec.Header().Get("ETag") == "" {
		t.Errorf("缺少 ETag")
	}
	// 内嵌 Web UI 的 HTML 必须带 CSP,限制脚本只能加载同源构建产物。
	if csp := rec.Header().Get("Content-Security-Policy"); !strings.Contains(csp, "script-src 'self'") {
		t.Errorf("Content-Security-Policy = %q, want 含 script-src 'self'", csp)
	}
	if !bytes.Equal(rec.Body.Bytes(), testUIIndex) {
		t.Errorf("index.html 内容不一致")
	}
}

// 带哈希的 assets 应长缓存,并按 ETag 返回 304(无响应体、仍带 ETag)。
func TestUIHandlerAssetImmutableAndNotModified(t *testing.T) {
	h := newTestUIHandler()
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/ui/assets/app-abc123.js", nil))

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200", rec.Code)
	}
	if cc := rec.Header().Get("Cache-Control"); cc != "public, max-age=31536000, immutable" {
		t.Errorf("asset Cache-Control = %q", cc)
	}
	if ct := rec.Header().Get("Content-Type"); ct != "text/javascript; charset=utf-8" {
		t.Errorf("Content-Type = %q, want text/javascript; charset=utf-8", ct)
	}
	etag := rec.Header().Get("ETag")
	if etag == "" {
		t.Fatal("缺少 ETag")
	}

	req := httptest.NewRequest(http.MethodGet, "/ui/assets/app-abc123.js", nil)
	req.Header.Set("If-None-Match", etag)
	rec2 := httptest.NewRecorder()
	h.ServeHTTP(rec2, req)
	if rec2.Code != http.StatusNotModified {
		t.Fatalf("status = %d, want 304", rec2.Code)
	}
	if rec2.Body.Len() != 0 {
		t.Errorf("304 响应体应为空,实际 %d 字节", rec2.Body.Len())
	}
	if got := rec2.Header().Get("ETag"); got != etag {
		t.Errorf("304 ETag = %q, want %q", got, etag)
	}
}

// 可压缩类型在 Accept-Encoding: gzip 时应 gzip 输出,解压后与原文一致。
func TestUIHandlerGzip(t *testing.T) {
	h := newTestUIHandler()
	req := httptest.NewRequest(http.MethodGet, "/ui/assets/app-abc123.js", nil)
	req.Header.Set("Accept-Encoding", "br, gzip")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200", rec.Code)
	}
	if ce := rec.Header().Get("Content-Encoding"); ce != "gzip" {
		t.Fatalf("Content-Encoding = %q, want gzip", ce)
	}
	if vary := rec.Header().Get("Vary"); !strings.Contains(vary, "Accept-Encoding") {
		t.Errorf("Vary = %q, want 含 Accept-Encoding", vary)
	}
	if etag := rec.Header().Get("ETag"); !strings.HasSuffix(etag, "-gzip\"") {
		t.Errorf("gzip ETag = %q, want 以 -gzip 结尾", etag)
	}

	zr, err := gzip.NewReader(bytes.NewReader(rec.Body.Bytes()))
	if err != nil {
		t.Fatalf("gzip 解压失败: %v", err)
	}
	defer zr.Close()
	got, err := io.ReadAll(zr)
	if err != nil {
		t.Fatalf("读取 gzip 响应失败: %v", err)
	}
	if !bytes.Equal(got, testUIJS) {
		t.Errorf("解压后内容与原文不一致: got %d 字节, want %d 字节", len(got), len(testUIJS))
	}
}

// 未声明 gzip 时不得压缩,也不应设置 Content-Encoding。
func TestUIHandlerIdentityWithoutGzip(t *testing.T) {
	h := newTestUIHandler()
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/ui/assets/app-abc123.js", nil))
	if ce := rec.Header().Get("Content-Encoding"); ce != "" {
		t.Errorf("Content-Encoding = %q, want empty", ce)
	}
	if !bytes.Equal(rec.Body.Bytes(), testUIJS) {
		t.Errorf("未压缩内容与原文不一致")
	}
}

// 无扩展名的导航路径应回退到 index.html;缺失的 assets 仍 404。
func TestUIHandlerSPAFallback(t *testing.T) {
	h := newTestUIHandler()
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/ui/some/route", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("导航路径 status = %d, want 200", rec.Code)
	}
	if !bytes.Equal(rec.Body.Bytes(), testUIIndex) {
		t.Errorf("导航路径未回退到 index.html")
	}

	rec2 := httptest.NewRecorder()
	h.ServeHTTP(rec2, httptest.NewRequest(http.MethodGet, "/ui/assets/gone-deadbeef.js", nil))
	if rec2.Code != http.StatusNotFound {
		t.Errorf("缺失资源 status = %d, want 404", rec2.Code)
	}
}
