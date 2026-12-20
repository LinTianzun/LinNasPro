package main

// 回归（2.0.15 → 2.0.16）：handleStream 的普通虚拟路径分支曾用 `:=` 重新声明 abs，
// 遮蔽了外层变量，导致 streamVideo 收到的源路径恒为空串：ffmpeg 立刻以
// `Error opening input file .` 退出，HTTP 却已经回了 200，客户端全部报「播放失败」。
// 这里锁死两件事：
//   1. streamSource 对普通路径必须返回真实绝对路径；
//   2. handleStream 交给 ffmpeg 的 -i 参数必须是真实源路径而不是空串。

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

func newStreamSourceTestServer(t *testing.T) (*Server, string) {
	t.Helper()
	root := t.TempDir()
	libDir := filepath.Join(root, "library")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatal(err)
	}
	s := &Server{
		cfg: &Config{
			DataDir: root,
			Libraries: []Library{{
				ID:      "lib1",
				Name:    "test",
				Path:    libDir,
				Enabled: true,
			}},
		},
		playGauge: &activityGauge{},
	}
	return s, libDir
}

func TestStreamSourcePlainPathReturnsRealAbs(t *testing.T) {
	s, libDir := newStreamSourceTestServer(t)
	clip := filepath.Join(libDir, "clip.avi")
	if err := os.WriteFile(clip, []byte("fake-avi"), 0o644); err != nil {
		t.Fatal(err)
	}
	req := httptest.NewRequest(http.MethodGet, "/api/stream?vpath="+url.QueryEscape("/lib1/clip.avi"), nil)
	abs, info, status, msg := s.streamSource(req, "/lib1/clip.avi")
	if status != 0 {
		t.Fatalf("streamSource status=%d msg=%q", status, msg)
	}
	if abs != clip {
		t.Fatalf("streamSource abs=%q, want %q（普通路径 abs 被遮蔽会变成空串）", abs, clip)
	}
	if info == nil || info.Size() != int64(len("fake-avi")) {
		t.Fatalf("streamSource info=%v, want size %d", info, len("fake-avi"))
	}
}

func TestStreamSourceMissingFileAndTempGuards(t *testing.T) {
	s, _ := newStreamSourceTestServer(t)
	req := httptest.NewRequest(http.MethodGet, "/api/stream?vpath=/lib1/nope.avi", nil)
	if _, _, status, _ := s.streamSource(req, "/lib1/nope.avi"); status != http.StatusNotFound {
		t.Fatalf("missing file status=%d, want 404", status)
	}
	if _, _, status, _ := s.streamSource(req, "/api/temp?sid=bogus"); status != http.StatusNotFound {
		t.Fatalf("bogus temp status=%d, want 404", status)
	}
}

// writeFakeStreamFFmpeg 写一个把参数落盘后必定失败的 ffmpeg 替身（跨平台）。
func writeFakeStreamFFmpeg(t *testing.T, dir string) string {
	t.Helper()
	logPath := filepath.Join(dir, "args.log")
	if runtime.GOOS == "windows" {
		ff := filepath.Join(dir, "fake-ffmpeg.cmd")
		body := "@echo off\r\n" +
			">> \"" + logPath + "\" echo %*\r\n" +
			"exit /b 7\r\n"
		if err := os.WriteFile(ff, []byte(body), 0o644); err != nil {
			t.Fatal(err)
		}
		return ff
	}
	ff := filepath.Join(dir, "fake-ffmpeg.sh")
	body := "#!/bin/sh\n" +
		"printf '%s\\n' \"$*\" >> '" + logPath + "'\n" +
		"exit 7\n"
	if err := os.WriteFile(ff, []byte(body), 0o755); err != nil {
		t.Fatal(err)
	}
	return ff
}

func TestHandleStreamPassesRealAbsToFFmpeg(t *testing.T) {
	s, libDir := newStreamSourceTestServer(t)
	clip := filepath.Join(libDir, "clip.avi")
	if err := os.WriteFile(clip, []byte("fake-avi"), 0o644); err != nil {
		t.Fatal(err)
	}
	ffDir := t.TempDir()
	orig := streamFFmpeg
	streamFFmpeg = func() string { return writeFakeStreamFFmpeg(t, ffDir) }
	t.Cleanup(func() { streamFFmpeg = orig })

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/stream?vpath="+url.QueryEscape("/lib1/clip.avi"), nil)
	s.handleStream(rec, req)

	if rec.Code == http.StatusServiceUnavailable {
		t.Fatalf("streamVideo 未找到假 ffmpeg(503): %s", rec.Body.String())
	}
	b, err := os.ReadFile(filepath.Join(ffDir, "args.log"))
	if err != nil {
		t.Fatalf("假 ffmpeg 未被调用: %v", err)
	}
	args := string(b)
	if !strings.Contains(args, "clip.avi") {
		t.Fatalf("ffmpeg 参数里没有真实源路径（abs 可能被遮蔽成空串）: %q", args)
	}
	// 锁死「-i 后面不是空串 / 不是单独的空引号」。
	if strings.Contains(args, `-i ""`) || strings.Contains(args, `-i  -`) || !strings.Contains(args, "-i ") {
		t.Fatalf("ffmpeg -i 参数异常: %q", args)
	}
}

// encoderProbeArgs 必须带 -pix_fmt yuv420p：AMF 等硬件编码器直接吃 rgb24 测试源
// 会在 Init() 失败，导致探测恒失败、永远回退 libx264 软件编码。
func TestEncoderProbeArgsIncludeYUV420P(t *testing.T) {
	args := encoderProbeArgs([]string{"-c:v", "h264_amf", "-quality", "speed"})
	joined := strings.Join(args, " ")
	if !strings.Contains(joined, "-pix_fmt yuv420p") {
		t.Fatalf("编码器探测参数缺少 -pix_fmt yuv420p: %q", joined)
	}
	if !strings.HasSuffix(joined, "-f null -") {
		t.Fatalf("编码器探测输出应丢弃到 null: %q", joined)
	}
	if !strings.Contains(joined, "-c:v h264_amf") {
		t.Fatalf("编码器探测参数里缺少候选编码器参数: %q", joined)
	}
	// AMF 会拒绝 128x72 / 1fps 的测试源(Init error 5),探测分辨率必须达到硬件下限。
	if !strings.Contains(joined, "testsrc=size=1280x720:rate=25") {
		t.Fatalf("编码器探测测试源应为 720p/25fps: %q", joined)
	}
}