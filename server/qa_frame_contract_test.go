package main

// QA 独立验证:覆盖工程师自测未触达的 seek 接口契约分支。
// 只新增测试,不改任何业务实现。

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// qaWriteFakeFFmpeg 写出一个「记录调用与参数后必定失败」的 ffmpeg 替身。
// Windows 下 Go os/exec 可直接执行 .cmd(已实测),故用批处理代替真实二进制。
func qaWriteFakeFFmpeg(t *testing.T, dir string) string {
	t.Helper()
	ff := filepath.Join(dir, "fake-ffmpeg.cmd")
	body := "@echo off\r\n" +
		">> \"%~dp0calls.log\" echo call\r\n" +
		">> \"%~dp0args.log\" echo %*\r\n" +
		"exit /b 7\r\n"
	if err := os.WriteFile(ff, []byte(body), 0o644); err != nil {
		t.Fatal(err)
	}
	return ff
}

func qaUseFakeFFmpeg(t *testing.T, ff string) {
	t.Helper()
	orig := frameFFmpeg
	frameFFmpeg = func() string { return ff }
	t.Cleanup(func() { frameFFmpeg = orig })
}

func qaCountLines(t *testing.T, p string) int {
	t.Helper()
	b, err := os.ReadFile(p)
	if os.IsNotExist(err) {
		return 0
	}
	if err != nil {
		t.Fatal(err)
	}
	s := strings.TrimSpace(string(b))
	if s == "" {
		return 0
	}
	return len(strings.Split(s, "\n"))
}

// 1) 保险箱内的视频必须被 403 拒绝,不能借 /api/video/frame 绕过虚拟路径边界。
func TestQAFrameVaultGuard(t *testing.T) {
	lib := t.TempDir()
	vault := filepath.Join(lib, ".linNasVault")
	if err := os.MkdirAll(vault, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(vault, "secret.mp4"), []byte("v"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(), VaultDir: vault,
		Libraries: []Library{{ID: "lib1", Path: lib, Enabled: true}}}}

	rec := httptest.NewRecorder()
	s.handleVideoFrame(rec, httptest.NewRequest(http.MethodGet,
		"/api/video/frame?vpath=%2Flib1%2F.linNasVault%2Fsecret.mp4", nil))
	if rec.Code != http.StatusForbidden {
		t.Fatalf("保险箱内视频 code=%d, want 403 (body=%s)", rec.Code, rec.Body.String())
	}
}

// 2) 解码失败走 generateThumbOnce 5 分钟短缓存:同一 t 第二次不再拉 ffmpeg;
//    不同 t 是不同 key,各自仍会尝试一次(拖动不同时间点不会共用失败结果)。
func TestQAFrameFailureShortCachePerSeek(t *testing.T) {
	dir := t.TempDir()
	ff := qaWriteFakeFFmpeg(t, dir)
	qaUseFakeFFmpeg(t, ff)

	lib := t.TempDir()
	src := filepath.Join(lib, "a.mp4")
	if err := os.WriteFile(src, []byte("fake-video"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(),
		Libraries: []Library{{ID: "lib1", Path: lib, Enabled: true}}}}

	for i := 0; i < 2; i++ {
		rec := httptest.NewRecorder()
		s.handleVideoFrame(rec, httptest.NewRequest(http.MethodGet,
			"/api/video/frame?vpath=%2Flib1%2Fa.mp4&t=15.25&w=200", nil))
		if rec.Code != http.StatusNotFound {
			t.Fatalf("第 %d 次解码失败 code=%d, want 404 (body=%s)", i+1, rec.Code, rec.Body.String())
		}
	}
	if n := qaCountLines(t, filepath.Join(dir, "calls.log")); n != 1 {
		t.Fatalf("同一 t 失败后 ffmpeg 调用次数=%d, want 1(5 分钟失败缓存未生效)", n)
	}

	rec := httptest.NewRecorder()
	s.handleVideoFrame(rec, httptest.NewRequest(http.MethodGet,
		"/api/video/frame?vpath=%2Flib1%2Fa.mp4&t=16.25&w=200", nil))
	if rec.Code != http.StatusNotFound {
		t.Fatalf("不同 t 解码失败 code=%d, want 404", rec.Code)
	}
	if n := qaCountLines(t, filepath.Join(dir, "calls.log")); n != 2 {
		t.Fatalf("不同 t 应各自尝试一次,ffmpeg 调用次数=%d, want 2", n)
	}
}

// 3) 参数夹取在 handler 层真的生效:预置「夹取后」的缓存,用越界参数请求应命中。
func TestQAFrameParamClampViaHandler(t *testing.T) {
	lib := t.TempDir()
	src := filepath.Join(lib, "a.mp4")
	if err := os.WriteFile(src, []byte("fake-video"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(),
		Libraries: []Library{{ID: "lib1", Path: lib, Enabled: true}}}}

	// 无 ffmpeg:若夹取后未命中预置缓存就会 503。
	orig := frameFFmpeg
	frameFFmpeg = func() string { return "" }
	t.Cleanup(func() { frameFFmpeg = orig })

	for _, c := range []struct {
		name       string
		seedT      float64
		seedW      int
		queryT, queryW string
	}{
		{"t 负数夹 0 / w 过小夹 64", 0, 64, "-5", "1"},
		{"t 超 24h 封顶 / w 过大夹 640", frameMaxSeek, 640, "999999", "99999"},
	} {
		t.Run(c.name, func(t *testing.T) {
			seedFrameCache(t, s, src, c.seedT, c.seedW, frameFakeJPEG)
			q := "?vpath=%2Flib1%2Fa.mp4&t=" + c.queryT + "&w=" + c.queryW
			rec := httptest.NewRecorder()
			s.handleVideoFrame(rec, httptest.NewRequest(http.MethodGet, "/api/video/frame"+q, nil))
			if rec.Code != http.StatusOK {
				t.Fatalf("越界参数夹取后应命中预置缓存, code=%d (body=%s)", rec.Code, rec.Body.String())
			}
		})
	}
}

// 4) ffmpeg 必须做前置 fast seek:-ss 出现在 -i 之前,且时间与缓存键同源(毫秒折算)。
func TestQAFrameFastSeekArgOrder(t *testing.T) {
	dir := t.TempDir()
	ff := qaWriteFakeFFmpeg(t, dir)
	qaUseFakeFFmpeg(t, ff)

	lib := t.TempDir()
	src := filepath.Join(lib, "a.mp4")
	if err := os.WriteFile(src, []byte("fake-video"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(),
		Libraries: []Library{{ID: "lib1", Path: lib, Enabled: true}}}}

	rec := httptest.NewRecorder()
	s.handleVideoFrame(rec, httptest.NewRequest(http.MethodGet,
		"/api/video/frame?vpath=%2Flib1%2Fa.mp4&t=12.5&w=200", nil))
	if rec.Code != http.StatusNotFound {
		t.Fatalf("假 ffmpeg 失败应返回 404, got %d", rec.Code)
	}
	b, err := os.ReadFile(filepath.Join(dir, "args.log"))
	if err != nil {
		t.Fatal(err)
	}
	args := string(b)
	iSS, iI := strings.Index(args, "-ss"), strings.Index(args, "-i ")
	if iSS < 0 || iI < 0 || iSS > iI {
		t.Fatalf("fast seek 参数顺序错误(应 -ss 在 -i 前): %q", args)
	}
	if !strings.Contains(args, "12.500") {
		t.Fatalf("seek 时间未与缓存键同源于毫秒折算: %q", args)
	}
	if !strings.Contains(args, "scale=200:-2") {
		t.Fatalf("宽度未传入 ffmpeg scale 滤镜: %q", args)
	}
}
