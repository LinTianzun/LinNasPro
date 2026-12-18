package main

import (
	"crypto/sha1"
	"encoding/hex"
	"fmt"
	"strings"
	"testing"
)

// ============================================================
//  门 2 / T03：转码参数与 v4 缓存 key 测试
// ============================================================

func TestFilterRange(t *testing.T) {
	cases := map[FilterKind]struct{ lo, hi float64 }{
		FilterBrightness: {0.0, 2.0},
		FilterContrast:   {0.0, 2.0},
		FilterSaturate:   {0.0, 2.0},
		FilterGrayscale:  {0.0, 1.0},
		FilterSepia:      {0.0, 1.0},
		FilterBlur:       {0.0, 20.0},
		FilterSharpen:    {0.0, 2.0},
	}
	for kind, want := range cases {
		lo, hi, ok := filterRange(kind)
		if !ok || lo != want.lo || hi != want.hi {
			t.Errorf("filterRange(%s) = %v,%v,%v want %v,%v", kind, lo, hi, ok, want.lo, want.hi)
		}
	}
	if _, _, ok := filterRange("nope"); ok {
		t.Fatal("未知滤镜不应合法")
	}
}

func TestProfileSigChangesAndCanonicalization(t *testing.T) {
	base := &QualityProfile{
		ID: "p1", Label: "A",
		Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, MaxHeight: 720, VideoBps: 1000000, AudioBps: 128000, Container: "frag-mp4"},
		Filters:  []FilterSpec{{Kind: FilterBrightness, Value: 0.8}, {Kind: FilterContrast, Value: 1.2}},
		SuperRes: SuperResSpec{Mode: SRModeOff},
	}
	// 展示字段变化不影响参数签名（不浪费缓存）。
	renamed := *base
	renamed.Label = "B"
	renamed.Note = "changed"
	renamed.UpdatedAt = 123
	if profileSig(base) != profileSig(&renamed) {
		t.Fatal("label/note/updatedAt 不应影响参数签名")
	}
	// 滤镜顺序不影响签名（规范化排序）。
	reordered := *base
	reordered.Filters = []FilterSpec{{Kind: FilterContrast, Value: 1.2}, {Kind: FilterBrightness, Value: 0.8}}
	if profileSig(base) != profileSig(&reordered) {
		t.Fatal("滤镜顺序不应影响参数签名")
	}
	// 任一影响输出的参数变化必须改签名。
	deviants := []*QualityProfile{
		func() *QualityProfile { p := *base; p.Clarity.VideoBps = 1000001; return &p }(),
		func() *QualityProfile { p := *base; p.Clarity.MaxWidth = 1279; return &p }(),
		func() *QualityProfile { p := *base; p.Clarity.AudioBps = 96000; return &p }(),
		func() *QualityProfile {
			p := *base
			p.Filters = []FilterSpec{{Kind: FilterBrightness, Value: 0.81}}
			return &p
		}(),
		func() *QualityProfile {
			p := *base
			p.SuperRes = SuperResSpec{Mode: SRModeAI, ModelID: "m", Scale: 2}
			return &p
		}(),
		func() *QualityProfile { p := *base; p.SuperRes = SuperResSpec{Mode: SRModeSharpen}; return &p }(),
	}
	seen := map[string]bool{profileSig(base): true}
	for i, d := range deviants {
		sig := profileSig(d)
		if seen[sig] {
			t.Errorf("变体 #%d 参数变化后签名应不同", i)
		}
		seen[sig] = true
	}
	if profileSig(nil) != "original" {
		t.Fatal("nil 档位签名应为 original")
	}
}

func TestBuildCacheKeyV4(t *testing.T) {
	p720 := &QualityProfile{ID: "720p", Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, MaxHeight: 720, VideoBps: 1500000, AudioBps: 160000, Container: "frag-mp4"}}
	p480 := &QualityProfile{ID: "480p", Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 854, MaxHeight: 480, VideoBps: 800000, AudioBps: 128000, Container: "frag-mp4"}}
	abs := `C:\Media\Movie.mkv`
	base := buildCacheKeyV4(abs, 1700000000, 123456, "", p720)
	if len(base) != 40 {
		t.Fatalf("sha1 hex 应 40 位, got %d", len(base))
	}
	// 同输入确定。
	if buildCacheKeyV4(abs, 1700000000, 123456, "", p720) != base {
		t.Fatal("相同输入应生成相同 key")
	}
	// 大小写路径归一。
	if buildCacheKeyV4(strings.ToUpper(abs), 1700000000, 123456, "", p720) != base {
		t.Fatal("路径大小写应归一")
	}
	// 改档位 → 不同 key。
	if buildCacheKeyV4(abs, 1700000000, 123456, "", p480) == base {
		t.Fatal("不同档位应生成不同 key")
	}
	// 改 t → 不同 key；t=0 与空相同。
	if buildCacheKeyV4(abs, 1700000000, 123456, "30", p720) == base {
		t.Fatal("不同 t 应生成不同 key")
	}
	if buildCacheKeyV4(abs, 1700000000, 123456, "0", p720) != base {
		t.Fatal("t=0 应与空 t 同 key")
	}
	// nil 档位（旧行为）与 720p 档位不同。
	if buildCacheKeyV4(abs, 1700000000, 123456, "", nil) == base {
		t.Fatal("nil 档位不应与 720p 同 key")
	}
	// nil / original 档位沿用旧 v3 key，保证老缓存继续命中。
	legacyRaw := fmt.Sprintf("%s|%d|%d|v3", strings.ToLower(abs), 1700000000, 123456)
	legacySum := sha1.Sum([]byte(legacyRaw))
	legacy := hex.EncodeToString(legacySum[:])
	if got := buildCacheKeyV4(abs, 1700000000, 123456, "", nil); got != legacy {
		t.Fatalf("nil 档位应沿用 v3 key: got %s want %s", got, legacy)
	}
	orig := &QualityProfile{ID: "original", Clarity: ClaritySpec{Mode: ClarityDirect}}
	if got := buildCacheKeyV4(abs, 1700000000, 123456, "", orig); got != legacy {
		t.Fatalf("original 档位应沿用 v3 key: got %s want %s", got, legacy)
	}
}

func TestQualityVideoFilterAndArgs(t *testing.T) {
	p720 := &QualityProfile{ID: "720p", Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, MaxHeight: 720, VideoBps: 1500000, AudioBps: 160000, Container: "frag-mp4"}}
	vf := qualityVideoFilter(p720)
	if !strings.Contains(vf, "scale=w=1280:h=720") || !strings.Contains(vf, "force_original_aspect_ratio=decrease") || !strings.Contains(vf, "force_divisible_by=2") {
		t.Fatalf("720p 滤镜应含缩放: %q", vf)
	}
	args, audio := qualityTranscodeArgs(p720)
	joined := strings.Join(args, " ")
	if !strings.Contains(joined, "-vf "+vf) {
		t.Fatalf("args 应包含 -vf: %v", args)
	}
	if !strings.Contains(joined, "-b:v 1500000") || !strings.Contains(joined, "-maxrate 1500000") || !strings.Contains(joined, "-bufsize 3000000") {
		t.Fatalf("args 应包含码率参数: %v", args)
	}
	if audio != "160k" {
		t.Fatalf("音频应为 160k, got %s", audio)
	}
	// 480p 音频 128k。
	p480 := &QualityProfile{ID: "480p", Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 854, MaxHeight: 480, VideoBps: 800000, AudioBps: 128000, Container: "frag-mp4"}}
	if _, audio := qualityTranscodeArgs(p480); audio != "128k" {
		t.Fatalf("480p 音频应为 128k, got %s", audio)
	}
	// 仅宽 / 仅高的缩放。
	pw := &QualityProfile{Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280}}
	if vf := qualityVideoFilter(pw); !strings.Contains(vf, "scale=w=1280:h=-2") {
		t.Fatalf("仅宽缩放不对: %q", vf)
	}
	ph := &QualityProfile{Clarity: ClaritySpec{Mode: ClarityTranscode, MaxHeight: 720}}
	if vf := qualityVideoFilter(ph); !strings.Contains(vf, "scale=w=-2:h=720") {
		t.Fatalf("仅高缩放不对: %q", vf)
	}
	// 直出档位：无滤镜、无码率参数、音频 160k。
	orig := &QualityProfile{ID: "original", Clarity: ClaritySpec{Mode: ClarityDirect}}
	if vf := qualityVideoFilter(orig); vf != "" {
		t.Fatalf("original 不应有滤镜: %q", vf)
	}
	if args, audio := qualityTranscodeArgs(orig); len(args) != 0 || audio != "160k" {
		t.Fatalf("original 参数应为空 + 160k: %v %s", args, audio)
	}
	// nil 档位。
	if args, audio := qualityTranscodeArgs(nil); len(args) != 0 || audio != "160k" {
		t.Fatalf("nil 档位参数应为空 + 160k: %v %s", args, audio)
	}
	// 基础滤镜映射。
	pf := &QualityProfile{Clarity: ClaritySpec{Mode: ClarityDirect}, Filters: []FilterSpec{
		{Kind: FilterBrightness, Value: 1.2},
		{Kind: FilterContrast, Value: 1.1},
		{Kind: FilterSaturate, Value: 1.3},
		{Kind: FilterGrayscale, Value: 1.0},
		{Kind: FilterSepia, Value: 0.5},
		{Kind: FilterBlur, Value: 3},
		{Kind: FilterSharpen, Value: 1.0},
	}}
	vf = qualityVideoFilter(pf)
	for _, want := range []string{
		"eq=brightness=0.1000", "eq=contrast=1.1000", "eq=saturation=1.3000",
		"eq=saturation=0.0000", "colorchannelmixer=", "gblur=sigma=1.50", "unsharp=5:5:1.00",
	} {
		if !strings.Contains(vf, want) {
			t.Errorf("滤镜串应含 %q: %q", want, vf)
		}
	}
	// 超分轻锐化（未显式给 sharpen 时追加 unsharp）。
	ps := &QualityProfile{Clarity: ClaritySpec{Mode: ClarityDirect}, SuperRes: SuperResSpec{Mode: SRModeSharpen}}
	if vf := qualityVideoFilter(ps); !strings.Contains(vf, "unsharp=5:5:0.8") {
		t.Fatalf("SRModeSharpen 应追加轻锐化: %q", vf)
	}
	// AI 超分占位不在参数里产生滤镜。
	pa := &QualityProfile{Clarity: ClaritySpec{Mode: ClarityDirect}, SuperRes: SuperResSpec{Mode: SRModeAI, ModelID: "m", Scale: 2}}
	if vf := qualityVideoFilter(pa); vf != "" {
		t.Fatalf("AI 占位不应产生滤镜: %q", vf)
	}
}

func TestProfileNeedsQualityPipeline(t *testing.T) {
	if profileNeedsQualityPipeline(nil) {
		t.Fatal("nil 不需要画质流水线")
	}
	if profileNeedsQualityPipeline(&QualityProfile{ID: "original", Clarity: ClaritySpec{Mode: ClarityDirect}}) {
		t.Fatal("original 不需要画质流水线")
	}
	if !profileNeedsQualityPipeline(&QualityProfile{ID: "720p", Clarity: ClaritySpec{Mode: ClarityTranscode}}) {
		t.Fatal("transcode 档位需要画质流水线")
	}
	if !profileNeedsQualityPipeline(&QualityProfile{ID: "f", Clarity: ClaritySpec{Mode: ClarityDirect}, Filters: []FilterSpec{{Kind: FilterSepia, Value: 0.5}}}) {
		t.Fatal("带滤镜的直出档位需要画质流水线")
	}
	if !profileNeedsQualityPipeline(&QualityProfile{ID: "s", Clarity: ClaritySpec{Mode: ClarityDirect}, SuperRes: SuperResSpec{Mode: SRModeSharpen}}) {
		t.Fatal("轻锐化档位需要画质流水线")
	}
}
