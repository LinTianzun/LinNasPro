package main

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"testing"
)

// frameFakeJPEG 是测试用的假 JPEG 字节:只关心原样下发,不做真实解码。
var frameFakeJPEG = []byte{0xFF, 0xD8, 0xFF, 0xDB, 0x00, 0x01, 0x02, 0x03, 0xFF, 0xD9}

// newFrameTestServer 构造一个只含 lib1 的最小 Server,不启动真实服务。
func newFrameTestServer(t *testing.T) (*Server, string) {
	t.Helper()
	libDir := t.TempDir()
	s := &Server{cfg: &Config{
		DataDir:   t.TempDir(),
		Libraries: []Library{{ID: "lib1", Path: libDir, Enabled: true}},
	}}
	return s, libDir
}

// seedFrameCache 按 serveVideoFrame 的命名规则预置一帧缓存,
// 使测试命中「成功长缓存」分支而不依赖真实 ffmpeg。
func seedFrameCache(t *testing.T, s *Server, src string, seek float64, width int, data []byte) {
	t.Helper()
	info, err := os.Stat(src)
	if err != nil {
		t.Fatalf("stat 源文件: %v", err)
	}
	out := filepath.Join(s.thumbCacheDir(src), frameCacheName(seek, width, info.ModTime().UnixNano()))
	if err := os.MkdirAll(filepath.Dir(out), 0o755); err != nil {
		t.Fatalf("创建缓存目录: %v", err)
	}
	if err := os.WriteFile(out, data, 0o644); err != nil {
		t.Fatalf("写入预览缓存: %v", err)
	}
}

// frameGet 直接打 handleVideoFrame(不经 mux),便于隔离参数/路径校验。
func frameGet(s *Server, q string) *httptest.ResponseRecorder {
	rec := httptest.NewRecorder()
	s.handleVideoFrame(rec, httptest.NewRequest(http.MethodGet, "/api/video/frame"+q, nil))
	return rec
}

// 参数边界:t 缺省 / 负数 / 越界 / 非法;w 缺省 / 越界 / 非法。
func TestParseFrameParams(t *testing.T) {
	cases := []struct {
		raw  string
		want float64
		ok   bool
	}{
		{"", 0, true},
		{"12.5", 12.5, true},
		{"-3", 0, true},                 // 负数夹到 0
		{"999999", frameMaxSeek, true},  // 越界夹到 24h
		{"abc", 0, false},               // 非数字 → 400
		{"NaN", 0, false},               // NaN → 400
		{"+Inf", 0, false},              // Inf → 400
	}
	for _, c := range cases {
		got, ok := parseFrameSeek(c.raw)
		if ok != c.ok || got != c.want {
			t.Errorf("parseFrameSeek(%q) = (%v,%v), want (%v,%v)", c.raw, got, ok, c.want, c.ok)
		}
	}
	widths := map[string]int{
		"": frameDefaultWidth, "abc": frameDefaultWidth,
		"1": frameMinWidth, "99999": frameMaxWidth, "200": 200,
	}
	for raw, want := range widths {
		if got := parseFrameWidth(raw); got != want {
			t.Errorf("parseFrameWidth(%q) = %d, want %d", raw, got, want)
		}
	}
}

// 缓存键必须含时间点与宽度:不同 t 不互相覆盖,同一 t 稳定可复现。
func TestFrameCacheNameIncludesSeekAndWidth(t *testing.T) {
	base := frameCacheName(10.5, 200, 12345)
	if again := frameCacheName(10.5, 200, 12345); again != base {
		t.Fatalf("同一输入缓存名不稳定: %q != %q", again, base)
	}
	for name, other := range map[string]string{
		"不同时间点": frameCacheName(10.6, 200, 12345),
		"毫秒级差异": frameCacheName(10.5009, 200, 12345),
		"不同宽度":  frameCacheName(10.5, 240, 12345),
		"源文件更新": frameCacheName(10.5, 200, 12346),
	} {
		if other == base {
			t.Errorf("%s 后缓存名未变化: %q", name, other)
		}
	}
	// ETag 同样按 t 区分,避免浏览器把 t=10 的画面复用到 t=20。
	if a, b := frameETag(`C:\lib\a.mp4`, 100, 12345, 200, 10), frameETag(`C:\lib\a.mp4`, 100, 12345, 200, 20); a == b {
		t.Errorf("不同时间点的 ETag 不应相同: %q", a)
	}
}

// 路径校验 / 参数边界 / 文件类型:全部在拉起 ffmpeg 之前返回对应错误码。
func TestHandleVideoFrameValidation(t *testing.T) {
	s, libDir := newFrameTestServer(t)
	if err := os.WriteFile(filepath.Join(libDir, "a.txt"), []byte("text"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(filepath.Join(libDir, "adir"), 0o755); err != nil {
		t.Fatal(err)
	}

	q := func(vp, extra string) string {
		return "?vpath=" + url.QueryEscape(vp) + extra
	}
	cases := []struct {
		name string
		q    string
		want int
	}{
		{"非法 t 参数", q("/lib1/a.txt", "&t=abc"), 400},
		{"路径穿越", q("/lib1/../outside.mp4", ""), 400},
		{"未知库", q("/nope/a.mp4", ""), 400},
		{"不存在的文件", q("/lib1/missing.mp4", ""), 404},
		{"目录", q("/lib1/adir", ""), 404},
		{"非视频类型", q("/lib1/a.txt", ""), 415},
	}
	for _, c := range cases {
		if rec := frameGet(s, c.q); rec.Code != c.want {
			t.Errorf("%s: code = %d, want %d (body=%s)", c.name, rec.Code, c.want, rec.Body.String())
		}
	}
}

// 无 ffmpeg:仅在缓存缺失时需要;返回 503 让前端静默降级为「仅时间文字」。
func TestHandleVideoFrameNoFFmpeg(t *testing.T) {
	s, libDir := newFrameTestServer(t)
	if err := os.WriteFile(filepath.Join(libDir, "a.mp4"), []byte("fake-video"), 0o644); err != nil {
		t.Fatal(err)
	}
	orig := frameFFmpeg
	frameFFmpeg = func() string { return "" }
	t.Cleanup(func() { frameFFmpeg = orig })

	rec := frameGet(s, "?vpath=%2Flib1%2Fa.mp4&t=12.5&w=200")
	if rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("无 ffmpeg 状态码 = %d, want 503 (body=%s)", rec.Code, rec.Body.String())
	}
}

// 成功缓存:命中磁盘缓存后不再拉起 ffmpeg;ETag / Cache-Control / 304 与 thumb 一致。
func TestHandleVideoFrameCachedServed(t *testing.T) {
	s, libDir := newFrameTestServer(t)
	src := filepath.Join(libDir, "a.mp4")
	if err := os.WriteFile(src, []byte("fake-video"), 0o644); err != nil {
		t.Fatal(err)
	}
	seedFrameCache(t, s, src, 12.5, 200, frameFakeJPEG)

	// 若缓存命中却调用 ffmpeg,这个替身会令测试失败。
	orig := frameFFmpeg
	frameFFmpeg = func() string { t.Fatal("命中缓存不应拉起 ffmpeg"); return "" }
	t.Cleanup(func() { frameFFmpeg = orig })

	q := "?vpath=%2Flib1%2Fa.mp4&t=12.5&w=200"
	rec := frameGet(s, q)
	if rec.Code != http.StatusOK {
		t.Fatalf("缓存命中状态码 = %d, want 200 (body=%s)", rec.Code, rec.Body.String())
	}
	if got := rec.Header().Get("Cache-Control"); got != thumbCacheControl {
		t.Errorf("Cache-Control = %q, want %q", got, thumbCacheControl)
	}
	etag := rec.Header().Get("ETag")
	if etag == "" || etag != frameETag(src, int64(len("fake-video")), mustModNano(t, src), 200, 12.5) {
		t.Errorf("ETag = %q, 与源文件身份不符", etag)
	}
	if rec.Header().Get("Vary") != "X-Token" {
		t.Errorf("Vary = %q, want X-Token", rec.Header().Get("Vary"))
	}
	if rec.Body.String() != string(frameFakeJPEG) {
		t.Errorf("缓存命中正文不符")
	}

	// If-None-Match 命中:304 且无正文。
	req := httptest.NewRequest(http.MethodGet, "/api/video/frame"+q, nil)
	req.Header.Set("If-None-Match", etag)
	rec2 := httptest.NewRecorder()
	s.handleVideoFrame(rec2, req)
	if rec2.Code != http.StatusNotModified || rec2.Body.Len() != 0 {
		t.Errorf("条件请求状态码/正文 = %d/%d, want 304/0", rec2.Code, rec2.Body.Len())
	}
}

// 缓存键含 t:只为 t=10 预置缓存,t=20 仍应走「无 ffmpeg → 503」,
// 证明悬停拖动到不同时间点不会拿到旧画面。
func TestHandleVideoFrameCacheKeyPerSeek(t *testing.T) {
	s, libDir := newFrameTestServer(t)
	src := filepath.Join(libDir, "a.mp4")
	if err := os.WriteFile(src, []byte("fake-video"), 0o644); err != nil {
		t.Fatal(err)
	}
	seedFrameCache(t, s, src, 10, 200, frameFakeJPEG)

	orig := frameFFmpeg
	frameFFmpeg = func() string { return "" }
	t.Cleanup(func() { frameFFmpeg = orig })

	if rec := frameGet(s, "?vpath=%2Flib1%2Fa.mp4&t=10&w=200"); rec.Code != http.StatusOK {
		t.Fatalf("t=10 应命中缓存: code=%d", rec.Code)
	}
	if rec := frameGet(s, "?vpath=%2Flib1%2Fa.mp4&t=20&w=200"); rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("t=20 不应命中 t=10 的缓存: code=%d", rec.Code)
	}
}

func mustModNano(t *testing.T, p string) int64 {
	t.Helper()
	info, err := os.Stat(p)
	if err != nil {
		t.Fatal(err)
	}
	return info.ModTime().UnixNano()
}
