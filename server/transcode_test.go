package main

import "testing"

// 编码器探测只返回可实际产出数据的参数;无 ffmpeg 的环境跳过。
func TestPickVideoEncoderReturnsUsableArgs(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg")
	}
	enc := pickVideoEncoder(ff)
	if enc.name == "" {
		t.Fatal("编码器名为空")
	}
	if len(enc.args) < 2 || enc.args[0] != "-c:v" {
		t.Fatalf("编码参数不完整: %v", enc.args)
	}
	// libx264 是最终回退,无需再验证;硬件编码器必须实际能跑通。
	if enc.name != "libx264" && !encoderWorks(ff, enc.args) {
		t.Fatalf("选中的硬件编码器不可用: %s", enc.name)
	}
	t.Logf("转码编码器: %s", enc.name)
}

func TestHardwareFriendlyPixelFormat(t *testing.T) {
	allowed := []string{"yuv420p", "YUVJ420P", "nv12", "nv21", " yuv420p "}
	for _, pf := range allowed {
		if !hardwareFriendlyPixelFormat(pf) {
			t.Errorf("%q 应允许硬件编码", pf)
		}
	}
	rejected := []string{"yuv420p10le", "yuv422p", "yuv444p", "p010le", "p016le", ""}
	for _, pf := range rejected {
		if hardwareFriendlyPixelFormat(pf) {
			t.Errorf("%q 应回退软件编码", pf)
		}
	}
}
