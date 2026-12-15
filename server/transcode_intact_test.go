package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"testing"
)

// buildIntactProbeMkv 造一个 4 秒的视频夹具,供完好性判定用例使用。
func buildIntactProbeMkv(t *testing.T, ff, dir string) string {
	t.Helper()
	video := filepath.Join(dir, "probe.mkv")
	if out, err := exec.Command(ff, "-v", "error", "-y",
		"-f", "lavfi", "-i", "color=size=160x120:duration=4:rate=10",
		"-f", "lavfi", "-i", "sine=frequency=440:duration=4",
		"-map", "0:v:0", "-map", "1:a:0",
		"-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
		"-c:a", "aac", video).CombinedOutput(); err != nil {
		t.Fatalf("生成测试 mkv: %v: %s", err, out)
	}
	return video
}

// TestTranscodeOutputIntact 覆盖回归:libaom-av1 在「输入 seek + 带字幕」场景下
// 会以非零码退出但产物完好 —— 这类产物必须判为 intact 照常入缓存;而 ffprobe
// 报错(真截断/坏包)的产物必须判为不 intact,不能污染转码缓存。
func TestTranscodeOutputIntact(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过完好性判定用例")
	}
	if findFFprobe() == "" {
		t.Skip("未安装 ffprobe,跳过完好性判定用例")
	}
	dir := t.TempDir()
	src := buildIntactProbeMkv(t, ff, dir)

	// 完整产物:无 seek,expectSec=0 只查结构。
	full := filepath.Join(dir, "full.mp4")
	if out, err := exec.Command(ff, "-v", "error", "-nostdin", "-y",
		"-i", src, "-map", "0:V:0", "-map", "0:a:0",
		"-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
		"-c:a", "aac",
		"-movflags", "frag_keyframe+empty_moov+default_base_moof",
		"-f", "mp4", full).CombinedOutput(); err != nil {
		t.Fatalf("生成完整产物: %v: %s", err, out)
	}
	if !transcodeOutputIntact(full, 0) {
		t.Fatal("完整产物被判为不完整(应照常入缓存)")
	}
	// 完整产物 + 期望时长 4s(源为 4s、起点 0)应通过。
	if !transcodeOutputIntact(full, 4) {
		t.Fatal("完整产物在 expectSec=4 下被判为不完整")
	}

	// 时长不足的产物:expectSec=4 而产物只有 2s,必须挡掉
	// (对应「转码只推进了一半就被打断」的真实场景)。
	half := filepath.Join(dir, "half.mp4")
	if out, err := exec.Command(ff, "-v", "error", "-nostdin", "-y",
		"-i", src, "-map", "0:V:0", "-map", "0:a:0", "-t", "2",
		"-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
		"-c:a", "aac",
		"-movflags", "frag_keyframe+empty_moov+default_base_moof",
		"-f", "mp4", half).CombinedOutput(); err != nil {
		t.Fatalf("生成半程产物: %v: %s", err, out)
	}
	if transcodeOutputIntact(half, 4) {
		t.Fatal("时长不足的产物被判为完整(会污染转码缓存)")
	}
	if !transcodeOutputIntact(half, 0) {
		t.Fatal("时长不足但结构完好的产物,expectSec=0 时应只查结构")
	}

	// 空壳产物:没有视频轨(v3 前旧缓存的形态)必须挡掉。
	shell := filepath.Join(dir, "shell.mp4")
	if out, err := exec.Command(ff, "-v", "error", "-nostdin", "-y",
		"-f", "lavfi", "-i", "sine=frequency=440:duration=2",
		"-c:a", "aac",
		"-movflags", "frag_keyframe+empty_moov+default_base_moof",
		"-f", "mp4", shell).CombinedOutput(); err != nil {
		t.Fatalf("生成无视频壳: %v: %s", err, out)
	}
	if transcodeOutputIntact(shell, 0) {
		t.Fatal("无视频轨的空壳产物被判为完整")
	}

	// seam 用例:ffprobe 对损坏产物报错(真实 AV1 截断场景实测行为)→ 不 intact。
	origProbe := probeFFprobe
	probeFFprobe = func() string { return "" }
	defer func() { probeFFprobe = origProbe }()
	// ffprobe 缺失:降级为放行(别把缓存全挡掉)。
	if !transcodeOutputIntact(full, 4) {
		t.Fatal("ffprobe 缺失时应降级放行")
	}
	probeFFprobe = func() string { return filepath.Join(dir, "nonexistent-ffprobe.exe") }
	if transcodeOutputIntact(full, 0) {
		t.Fatal("ffprobe 启动失败(视为产物损坏)时应判不完整")
	}
}

// TestTranscodeSourceDuration 覆盖:能读到真实源时长;非法/损坏输入返回 0。
func TestTranscodeSourceDuration(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过源时长探测用例")
	}
	dir := t.TempDir()
	src := buildIntactProbeMkv(t, ff, dir)
	if dur := transcodeSourceDuration(src); dur < 3.5 || dur > 4.5 {
		t.Fatalf("源时长探测异常: %v(期望约 4s)", dur)
	}
	bad := filepath.Join(dir, "bad.mkv")
	if err := os.WriteFile(bad, []byte("not a video"), 0o644); err != nil {
		t.Fatalf("写坏文件: %v", err)
	}
	if dur := transcodeSourceDuration(bad); dur != 0 {
		t.Fatalf("坏文件应返回 0,得到 %v", dur)
	}
}
