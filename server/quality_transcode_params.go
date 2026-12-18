package main

import (
	"crypto/sha1"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"math"
	"sort"
	"strconv"
	"strings"
)

// ============================================================
//  画质档位 → 转码参数 + 确定性缓存 key（v4）
// ============================================================

// filterRange 返回各白名单滤镜的合法区间。
func filterRange(kind FilterKind) (lo, hi float64, ok bool) {
	switch kind {
	case FilterBrightness:
		return 0.0, 2.0, true
	case FilterContrast:
		return 0.0, 2.0, true
	case FilterSaturate:
		return 0.0, 2.0, true
	case FilterGrayscale:
		return 0.0, 1.0, true
	case FilterSepia:
		return 0.0, 1.0, true
	case FilterHue:
		return -180.0, 180.0, true
	case FilterBlur:
		return 0.0, 20.0, true
	case FilterVignette:
		return 0.0, 1.0, true
	case FilterSharpen:
		return 0.0, 2.0, true
	}
	return 0, 0, false
}

// qualityCoreParam 是影响转码输出的核心参数（签名用）。
type qualityCoreParam struct {
	MappingVersion string       `json:"mp"`
	Clarity        ClaritySpec  `json:"clarity"`
	Filters        []FilterSpec `json:"filters"`
	SuperRes       SuperResSpec `json:"superRes"`
}

// qualityMappingVersion 是 CSS 预览 ↔ ffmpeg 滤镜映射表的版本号。
// 映射公式变化时递增：即使档位字段没变，缓存 key 也会变（避免旧参数的转码缓存被复用）。
const qualityMappingVersion = "m2"

// profileSig 档位参数签名（不含 label/note/时间等展示字段）：
// 任何影响输出的参数变化都会改变缓存 key。
func profileSig(p *QualityProfile) string {
	if p == nil {
		return "original"
	}
	filters := append([]FilterSpec(nil), p.Filters...)
	sort.Slice(filters, func(i, j int) bool {
		if filters[i].Kind != filters[j].Kind {
			return filters[i].Kind < filters[j].Kind
		}
		return filters[i].Value < filters[j].Value
	})
	core := qualityCoreParam{
		MappingVersion: qualityMappingVersion,
		Clarity:        p.Clarity,
		Filters:        filters,
		SuperRes:       p.SuperRes,
	}
	raw, _ := json.Marshal(core)
	sum := sha256.Sum256(raw)
	return hex.EncodeToString(sum[:4])
}

func filterSig(filters []FilterSpec) string {
	if len(filters) == 0 {
		return "none"
	}
	cp := append([]FilterSpec(nil), filters...)
	sort.Slice(cp, func(i, j int) bool {
		if cp[i].Kind != cp[j].Kind {
			return cp[i].Kind < cp[j].Kind
		}
		return cp[i].Value < cp[j].Value
	})
	raw, _ := json.Marshal(cp)
	sum := sha256.Sum256(raw)
	return hex.EncodeToString(sum[:4])
}

func srSig(sr SuperResSpec) string {
	switch sr.Mode {
	case SRModeSharpen:
		return "sharpen"
	case SRModeAI:
		return "ai:" + sr.ModelID + ":" + strconv.Itoa(sr.Scale)
	}
	return "off"
}

// buildCacheKeyV4 构造确定性缓存 key。
// 未套画质参数（nil / original，等价旧行为）时沿用旧 v3 key，老缓存继续命中；
// 套了档位参数才升 v4 并把档位签名并入 key，不同档位/滤镜/超分维度互不串。
func buildCacheKeyV4(abs string, modNano, size int64, t string, p *QualityProfile) string {
	if !profileNeedsQualityPipeline(p) {
		keyRaw := fmt.Sprintf("%s|%d|%d|v3", strings.ToLower(abs), modNano, size)
		if t != "" && t != "0" {
			keyRaw += "|t=" + t
		}
		sum := sha1.Sum([]byte(keyRaw))
		return hex.EncodeToString(sum[:])
	}
	keyRaw := fmt.Sprintf("%s|%d|%d|v4", strings.ToLower(abs), modNano, size)
	if t != "" && t != "0" {
		keyRaw += "|t=" + t
	}
	keyRaw += "|p=" + profileSig(p)
	sum := sha1.Sum([]byte(keyRaw))
	return hex.EncodeToString(sum[:])
}

// qualityVideoFilter 依据档位生成 -vf 滤镜串（P0：服务端只做基础滤镜，不烧录）。
func qualityVideoFilter(p *QualityProfile) string {
	if p == nil {
		return ""
	}
	var parts []string
	filters := map[FilterKind]float64{}
	for _, f := range p.Filters {
		filters[f.Kind] = f.Value
	}
	// 固定顺序，保证参数稳定。
	if v, ok := filters[FilterBrightness]; ok && v != 1.0 {
		// 与 Web 预览映射表一致：CSS brightness(v) ≈ ffmpeg eq brightness=(v-1)*0.5。
		parts = append(parts, fmt.Sprintf("eq=brightness=%.4f", (v-1)*0.5))
	}
	if v, ok := filters[FilterContrast]; ok && v != 1.0 {
		parts = append(parts, fmt.Sprintf("eq=contrast=%.4f", v))
	}
	if v, ok := filters[FilterSaturate]; ok && v != 1.0 {
		parts = append(parts, fmt.Sprintf("eq=saturation=%.4f", v))
	}
	if v, ok := filters[FilterGrayscale]; ok && v > 0 {
		s := 1 - v
		if s < 0 {
			s = 0
		}
		parts = append(parts, fmt.Sprintf("eq=saturation=%.4f", s))
	}
	if v, ok := filters[FilterSepia]; ok && v > 0 {
		a := v
		parts = append(parts, fmt.Sprintf("colorchannelmixer=rr=%.4f:rg=%.4f:rb=%.4f:gr=%.4f:gg=%.4f:gb=%.4f:br=%.4f:bg=%.4f:bb=%.4f",
			1-a+a*0.393, a*0.769, a*0.189,
			a*0.349, 1-a+a*0.686, a*0.168,
			a*0.272, a*0.534, 1-a+a*0.131))
	}
	if v, ok := filters[FilterHue]; ok && v != 0 {
		// 与 Web 预览映射表一致：CSS hue-rotate(vdeg) ≈ ffmpeg hue=h=v。
		parts = append(parts, fmt.Sprintf("hue=h=%.2f", v))
	}
	if v, ok := filters[FilterBlur]; ok && v > 0 {
		// 与 Web 预览映射表一致：blur(Npx) ≈ gblur sigma=N*0.5。
		parts = append(parts, fmt.Sprintf("gblur=sigma=%.2f", v*0.5))
	}
	if v, ok := filters[FilterVignette]; ok && v > 0 {
		// 暗角：CSS 预览用径向渐变遮罩近似；ffmpeg vignette angle ∈ [0, π/2]。
		parts = append(parts, fmt.Sprintf("vignette=angle=%.4f", v*math.Pi/2))
	}
	if v, ok := filters[FilterSharpen]; ok && v > 0 {
		parts = append(parts, fmt.Sprintf("unsharp=5:5:%.2f", v))
	}
	// 清晰度：仅 transcode 模式做缩放。
	if p.Clarity.Mode == ClarityTranscode {
		w, h := p.Clarity.MaxWidth, p.Clarity.MaxHeight
		switch {
		case w > 0 && h > 0:
			// force_divisible_by=2：yuv420p 编码要求偶数宽高，否则奇数尺寸会直接编码失败。
			parts = append(parts, fmt.Sprintf("scale=w=%d:h=%d:force_original_aspect_ratio=decrease:force_divisible_by=2:flags=lanczos", w, h))
		case w > 0:
			parts = append(parts, fmt.Sprintf("scale=w=%d:h=-2:flags=lanczos", w))
		case h > 0:
			parts = append(parts, fmt.Sprintf("scale=w=-2:h=%d:flags=lanczos", h))
		}
	}
	// 超分：P0 仅「轻锐化」可用；AI 超分占位不可用（Q8）。
	if p.SuperRes.Mode == SRModeSharpen {
		if _, ok := filters[FilterSharpen]; !ok {
			parts = append(parts, "unsharp=5:5:0.8")
		}
	}
	return strings.Join(parts, ",")
}

// qualityTranscodeArgs 返回 ffmpeg 输入之后追加的视频参数与音频码率。
func qualityTranscodeArgs(p *QualityProfile) (videoArgs []string, audioBps string) {
	audioBps = "160k"
	if p == nil {
		return nil, audioBps
	}
	if vf := qualityVideoFilter(p); vf != "" {
		videoArgs = append(videoArgs, "-vf", vf)
	}
	if bps := p.Clarity.VideoBps; bps > 0 {
		videoArgs = append(videoArgs, "-b:v", strconv.Itoa(bps), "-maxrate", strconv.Itoa(bps), "-bufsize", strconv.Itoa(bps*2))
	}
	if p.Clarity.AudioBps > 0 {
		kbps := p.Clarity.AudioBps / 1000
		if kbps < 1 {
			kbps = 1
		}
		audioBps = strconv.Itoa(kbps) + "k"
	}
	return videoArgs, audioBps
}
