package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// buildCoverArtMkv 造一个「带封面图 + 真视频 + 音频 + 软字幕」的 mkv 夹具。
//
// 用 -attach 把 jpeg 挂成 Matroska attachment,ffprobe 会把它报成
// codec_type=video 且 disposition.attached_pic=1(与真实 mkv 的封面一致)。
// 这是本用例的关键:旧实现会把封面当成主视频(或因 -map 0:s? 而丢掉全部
// 视频/音频),产出「没有画面」的 mp4。
func buildCoverArtMkv(t *testing.T, ff, dir string) string {
	t.Helper()
	cover := filepath.Join(dir, "cover.jpg")
	if out, err := exec.Command(ff, "-v", "error", "-y",
		"-f", "lavfi", "-i", "color=size=320x180:duration=1",
		"-frames:v", "1", "-c:v", "mjpeg", cover).CombinedOutput(); err != nil {
		t.Fatalf("生成封面图: %v: %s", err, out)
	}
	sub := filepath.Join(dir, "v.srt")
	if err := os.WriteFile(sub, []byte("1\n00:00:01,000 --> 00:00:02,000\n你好世界\n\n"), 0o600); err != nil {
		t.Fatalf("写测试字幕: %v", err)
	}
	video := filepath.Join(dir, "v.mkv")
	// 先做「视频+音频+字幕」的 mkv,再把封面 attach 进去。
	base := filepath.Join(dir, "base.mkv")
	if out, err := exec.Command(ff, "-v", "error", "-y",
		"-f", "lavfi", "-i", "color=size=160x120:duration=2:rate=10",
		"-f", "lavfi", "-i", "sine=frequency=440:duration=2",
		"-i", sub,
		"-map", "0:v:0", "-map", "1:a:0", "-map", "2:s:0",
		"-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
		"-c:a", "aac", "-c:s", "srt",
		base).CombinedOutput(); err != nil {
		t.Fatalf("生成测试 mkv: %v: %s", err, out)
	}
	if out, err := exec.Command(ff, "-v", "error", "-y",
		"-i", base, "-attach", cover,
		"-metadata:s:t", "mimetype=image/jpeg",
		"-c", "copy", video).CombinedOutput(); err != nil {
		t.Fatalf("附加封面: %v: %s", err, out)
	}
	return video
}

// probeStreamTypes 列出产物的流类型(顺序即流表顺序)。
func probeStreamTypes(t *testing.T, fp, path string) []string {
	t.Helper()
	out, err := exec.Command(fp, "-v", "error",
		"-show_entries", "stream=codec_type",
		"-of", "csv=p=0", path).CombinedOutput()
	if err != nil {
		t.Fatalf("探测产物流: %v: %s", err, out)
	}
	var types []string
	for _, line := range strings.Split(strings.TrimSpace(string(out)), "\n") {
		line = strings.TrimSpace(line)
		if line != "" {
			types = append(types, line)
		}
	}
	return types
}

// TestStreamVideoMapsRealVideoTrack 覆盖回归:转码产物必须带「真视频轨」。
//
// 老实现用 -map 0:s? 映射字幕,ffmpeg 一旦见到显式 -map 就关闭自动流选择,
// 于是视频/音频轨全都没被映射 —— 产出的 mp4 只有字幕没有画面(4KB 左右的空壳),
// 客户端表现为完全播不了,但 ffmpeg 退出码是 0,于是空壳还会被写进转码缓存。
func TestStreamVideoMapsRealVideoTrack(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过转码映射用例")
	}
	fp := findFFprobe()
	if fp == "" {
		t.Skip("未安装 ffprobe,跳过转码映射用例")
	}
	dir := t.TempDir()
	videoPath := buildCoverArtMkv(t, ff, dir)

	// 夹具自检:封面必须在流表里且 attached_pic=1,否则用例没测到点子上。
	out, err := exec.Command(fp, "-v", "error",
		"-show_entries", "stream=index,codec_type:stream_disposition=attached_pic",
		"-of", "json", videoPath).CombinedOutput()
	if err != nil {
		t.Fatalf("探测夹具: %v: %s", err, out)
	}
	if !strings.Contains(string(out), "attached_pic") {
		t.Skip("ffprobe 版本不输出 attached_pic,跳过夹具自检")
	}
	if !strings.Contains(string(out), "\"attached_pic\": 1") {
		t.Fatalf("夹具未带封面(attached_pic=1): %s", strings.TrimSpace(string(out)))
	}

	info, err := os.Stat(videoPath)
	if err != nil {
		t.Fatalf("stat 视频: %v", err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir()}}

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/stream?vpath=/lib1/v.mkv", nil)
	s.streamVideo(rec, req, videoPath, info, "")
	if rec.Code != http.StatusOK {
		t.Fatalf("转码返回 %d: %s", rec.Code, rec.Body.String())
	}
	mp4Path := filepath.Join(dir, "out.mp4")
	if err := os.WriteFile(mp4Path, rec.Body.Bytes(), 0o644); err != nil {
		t.Fatalf("落盘转码结果: %v", err)
	}
	types := probeStreamTypes(t, fp, mp4Path)
	hasVideo, hasAudio := false, false
	for _, ty := range types {
		switch ty {
		case "video":
			hasVideo = true
		case "audio":
			hasAudio = true
		}
	}
	if !hasVideo {
		t.Fatalf("转码产物没有视频轨,流类型=%v(客户端会完全播不了)", types)
	}
	if !hasAudio {
		t.Fatalf("转码产物没有音频轨,流类型=%v", types)
	}
	// 视频轨必须是 8-bit 4:2:0,否则大量 Android/浏览器解不了。
	pfOut, err := exec.Command(fp, "-v", "error", "-select_streams", "v:0",
		"-show_entries", "stream=pix_fmt", "-of", "csv=p=0", mp4Path).CombinedOutput()
	if err != nil {
		t.Fatalf("探测产物像素格式: %v: %s", err, pfOut)
	}
	if got := strings.TrimSpace(string(pfOut)); got != "yuv420p" {
		t.Fatalf("产物像素格式 = %q, want yuv420p(8-bit 4:2:0 才通用)", got)
	}
}

// TestStreamVideoCacheSkipsVideoLessOutput 覆盖回归:「没有画面」的产物不得进缓存。
//
// 缓存一旦落进空壳 mp4,之后每次秒开都直接吃这份坏缓存,用户只能清缓存才恢复。
func TestStreamVideoCacheSkipsVideoLessOutput(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg")
	}
	fp := findFFprobe()
	if fp == "" {
		t.Skip("未安装 ffprobe")
	}
	dir := t.TempDir()
	// 纯字幕 mp4:没有视频轨,模拟「转码只产出字幕」的空壳。
	shell := filepath.Join(dir, "shell.mp4")
	if out, err := exec.Command(ff, "-v", "error", "-y",
		"-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono",
		"-t", "1", "-c:a", "aac", shell).CombinedOutput(); err != nil {
		t.Fatalf("生成无视频夹具: %v: %s", err, out)
	}
	if transcodeOutputHasVideo(shell) {
		t.Fatalf("无视频产物被误判为有视频轨: %s", shell)
	}
	// 真视频产物必须被判定为「有视频」。
	ok := filepath.Join(dir, "ok.mp4")
	if out, err := exec.Command(ff, "-v", "error", "-y",
		"-f", "lavfi", "-i", "color=size=32x32:duration=1:rate=5",
		"-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
		ok).CombinedOutput(); err != nil {
		t.Fatalf("生成有视频夹具: %v: %s", err, out)
	}
	if !transcodeOutputHasVideo(ok) {
		t.Fatalf("有视频产物被误判为无视频轨: %s", ok)
	}
}

// TestProbeSourceStreamsSkipsCover 覆盖探测逻辑:封面不算视频轨。
func TestProbeSourceStreamsSkipsCover(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg")
	}
	fp := findFFprobe()
	if fp == "" {
		t.Skip("未安装 ffprobe")
	}
	dir := t.TempDir()
	videoPath := buildCoverArtMkv(t, ff, dir)

	p := probeSourceStreams(videoPath)
	if !p.Probed {
		t.Fatal("ffprobe 探测失败")
	}
	if !p.HasVideo {
		t.Fatal("夹具应有真实视频轨")
	}
	if !p.HasAudio {
		t.Fatal("夹具应有音频轨")
	}
	if len(p.SubCodecs) != 1 {
		t.Fatalf("字幕轨数 = %d(%v), want 1", len(p.SubCodecs), p.SubCodecs)
	}
	// 像素格式必须取自真视频轨(yuv420p),而不是封面的 yuvj444p。
	if p.PixFmt != "yuv420p" {
		t.Fatalf("真实视频轨像素格式 = %q, want yuv420p(取到了封面?)", p.PixFmt)
	}
}

// TestTextSubtitleCodec 覆盖字幕编码筛选:位图字幕不能转 mov_text。
func TestTextSubtitleCodec(t *testing.T) {
	textual := []string{"subrip", "srt", "ass", "ssa", "webvtt", "mov_text", "text", "ttml"}
	for _, c := range textual {
		if !textSubtitleCodec(c) {
			t.Errorf("%q 应可转 mov_text", c)
		}
	}
	bitmap := []string{"hdmv_pgs_subtitle", "pgssub", "dvd_subtitle", "dvb_subtitle", "xsub", ""}
	for _, c := range bitmap {
		if textSubtitleCodec(c) {
			t.Errorf("%q 是位图字幕,不能转 mov_text", c)
		}
	}
}

// TestTranscodeMapArgsUsesCoverSafeSelector 覆盖 -map 参数:视频用大写 V 排除封面。
func TestTranscodeMapArgsUsesCoverSafeSelector(t *testing.T) {
	p := sourceProbe{
		Probed:    true,
		HasVideo:  true,
		HasAudio:  true,
		PixFmt:    "yuv420p",
		SubCodecs: []string{"ass", "hdmv_pgs_subtitle", "subrip"},
	}
	args := transcodeMapArgs(p)
	got := strings.Join(args, " ")
	for _, want := range []string{"-map 0:V:0?", "-map 0:a?", "-map 0:s:0", "-map 0:s:2", "-c:s mov_text"} {
		if !strings.Contains(got, want) {
			t.Errorf("参数缺少 %q,实际=%q", want, got)
		}
	}
	// 位图字幕(第 1 轨)必须被排除。
	if strings.Contains(got, "0:s:1") {
		t.Errorf("位图字幕轨不应被映射,实际=%q", got)
	}
	// 绝不能再出现裸的 0:s?(那会关掉自动流选择,丢掉视频/音频)。
	if strings.Contains(got, "-map 0:s?") {
		t.Errorf("不应使用 -map 0:s?,实际=%q", got)
	}
}
