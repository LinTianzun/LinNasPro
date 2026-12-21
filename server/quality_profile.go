package main

import (
	"encoding/json"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

// ============================================================
//  视频画质增强（门 2 / VIDEO_QUALITY_ARCHITECTURE.md）
//  统一档位模型 QualityProfile + 独立 profiles.json 注册表。
//  命名避开 profile.go（用户资料）。
// ============================================================

type ClarityMode string

const (
	ClarityDirect    ClarityMode = "direct"    // 原画：handleRaw 直出，零 ffmpeg
	ClarityTranscode ClarityMode = "transcode" // 720p/480p/mobile-*：走 transcode.go
)

type FilterKind string

const (
	FilterBrightness FilterKind = "brightness"
	FilterContrast   FilterKind = "contrast"
	FilterSaturate   FilterKind = "saturate"
	FilterGrayscale  FilterKind = "grayscale"
	FilterSepia      FilterKind = "sepia"
	FilterHue        FilterKind = "hue"
	FilterBlur       FilterKind = "blur"
	FilterVignette   FilterKind = "vignette"
	FilterSharpen    FilterKind = "sharpen"
)

type SuperResMode string

const (
	SRModeOff     SuperResMode = "off"
	SRModeSharpen SuperResMode = "sharpen"
	SRModeAI      SuperResMode = "ai" // Q8：不做 AI 超分，仅保留占位；启用时不可用
)

// ClientScope 复用外置工具框架的客户端作用域枚举（前端 client 用 pc/android）。
type ClientScope string

const (
	ScopeServerLocalPC ClientScope = "server-local-pc"
	ScopeAnyPC         ClientScope = "any-pc"
	ScopeAndroid       ClientScope = "android"
	ScopeAll           ClientScope = "all"
)

type ClaritySpec struct {
	Mode      ClarityMode `json:"mode"`
	MaxWidth  int         `json:"maxWidth,omitempty"`
	MaxHeight int         `json:"maxHeight,omitempty"`
	VideoBps  int         `json:"videoBps,omitempty"`
	AudioBps  int         `json:"audioBps,omitempty"`
	Container string      `json:"container"`
}

type FilterSpec struct {
	Kind  FilterKind `json:"kind"`
	Value float64    `json:"value"`
}

type SuperResSpec struct {
	Mode    SuperResMode `json:"mode"`
	ModelID string       `json:"modelId,omitempty"`
	Scale   int          `json:"scale,omitempty"`
}

// QualityProfile 是完整档位（仅 admin 可见全字段）。
type QualityProfile struct {
	ID         string        `json:"id"`
	Label      string        `json:"label"`
	Enabled    bool          `json:"enabled"`
	UserUsable bool          `json:"userUsable"`
	Clients    []ClientScope `json:"clients"`
	Clarity    ClaritySpec   `json:"clarity"`
	Filters    []FilterSpec  `json:"filters,omitempty"`
	SuperRes   SuperResSpec  `json:"superRes"`
	Note       string        `json:"note"`
	Origin     string        `json:"origin,omitempty"`
	Revision   int           `json:"revision"`
	UpdatedAt  int64         `json:"updatedAt"`
}

// PublicProfile 是脱敏后的客户端视图。
type PublicProfile struct {
	ID          string       `json:"id"`
	// Kind 区隔「清晰度档位」与「纯滤镜档位」:纯滤镜档位保留源分辨率、只烧录滤镜,
	// 只应出现在滤镜面板,不能列进清晰度菜单。客户端按此字段过滤(旧服务端无该字段时
	// 可按 filters 非空且无分辨率上限兜底)。
	Kind        string       `json:"kind,omitempty"`
	// Preset 标记该纯滤镜档是「内置/管理端的滤镜预设」(如 preset-vivid、管理员自建滤镜档),
	// 供客户端在滤镜面板里列出可选预设;用户烧录生成的 filter-xxxx 档位不带此标记。
	Preset      bool         `json:"preset,omitempty"`
	Label       string       `json:"label"`
	Clarity     ClaritySpec  `json:"clarity"`
	Filters     []FilterSpec `json:"filters,omitempty"`
	SuperRes    SuperResSpec `json:"superRes"`
	BurnEnabled bool         `json:"burnEnabled"`
	Note        string       `json:"note"`
	Available   bool         `json:"available"`
	Reason      string       `json:"reason,omitempty"`
}

// QualitySettings 是画质增强的全局开关（存在 profiles.json 内）。
type QualitySettings struct {
	DefaultProfile  string `json:"defaultProfile"`
	AllowSuperRes   bool   `json:"allowSuperRes"`
	SuperResCacheMB int    `json:"superResCacheMB"`
}

const (
	qualityProfilesFileName = "profiles.json"
	qualityProfileVersion   = 3

	qualityMaxWidth      = 3840
	qualityMinVideoBps   = 200000
	qualityMaxVideoBps   = 20000000
	qualityMinAudioBps   = 32000
	qualityMaxAudioBps   = 320000
	qualityMaxProfiles   = 64
	qualityMaxFilters    = 16
	qualityMaxLabelRunes = 80
	qualityMaxNoteRunes  = 500
	qualityDefaultSRMB   = 512
)

var qualityProfileIDRe = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{0,63}$`)

// profileError 携带稳定的错误码，handler 原样透出给客户端。
type profileError struct {
	Code string
	Msg  string
}

func (e *profileError) Error() string { return e.Msg }

var (
	errProfileNotFound      = &profileError{Code: "profile_not_found", Msg: "未找到该画质档位"}
	errProfileDisabled      = &profileError{Code: "profile_disabled", Msg: "该画质档位已停用"}
	errProfileNotApplicable = &profileError{Code: "profile_not_applicable", Msg: "该画质档位不适用于当前客户端或账号"}
	errProfileInvalidField  = &profileError{Code: "profile_invalid_field", Msg: "画质档位参数非法"}
	errSuperResDisabled     = &profileError{Code: "superres_disabled", Msg: "AI 超分未启用"}
	errSuperResUnavailable  = &profileError{Code: "superres_unavailable", Msg: "该档位依赖的超分能力当前不可用"}
)

func invalidField(format string, args ...any) error {
	return &profileError{Code: "profile_invalid_field", Msg: fmt.Sprintf(format, args...)}
}

type qualityProfileDoc struct {
	Version  int              `json:"version"`
	Settings QualitySettings  `json:"settings"`
	Profiles []QualityProfile `json:"profiles"`
}

// ProfileRegistry 是档位的唯一权威表（COW + RWMutex）。
type ProfileRegistry struct {
	mu       sync.RWMutex
	path     string
	settings QualitySettings
	profiles []QualityProfile
}

func qualitySeedProfiles() []QualityProfile {
	return []QualityProfile{
		{
			ID: "original", Label: "原画", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityDirect},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "原画：不转码，保持源文件画质", Origin: "seed", Revision: 1,
		},
		{
			ID: "720p", Label: "720P 流畅", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, MaxHeight: 720, VideoBps: 1500000, AudioBps: 160000, Container: "frag-mp4"},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "720p：降低码率，省流、解码更流畅；画质略降", Origin: "seed", Revision: 1,
		},
		{
			ID: "480p", Label: "480P 省流", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 854, MaxHeight: 480, VideoBps: 800000, AudioBps: 128000, Container: "frag-mp4"},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "480p：弱网省流，画质进一步降低", Origin: "seed", Revision: 1,
		},
		{
			ID: "mobile-lite", Label: "流畅", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, MaxHeight: 720, VideoBps: 1500000, AudioBps: 160000, Container: "frag-mp4"},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "更流畅、非插帧", Origin: "seed", Revision: 1,
		},
		{
			ID: "mobile-data", Label: "省流", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 854, MaxHeight: 480, VideoBps: 800000, AudioBps: 128000, Container: "frag-mp4"},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "更省流、非插帧", Origin: "seed", Revision: 1,
		},
		// ---- 增强档位（传统插值放大 + 锐化 + 色彩增强，非 AI 超分）----
		{
			ID: "enhance-1080p", Label: "1080P 增强", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1920, MaxHeight: 1080, VideoBps: 4000000, AudioBps: 192000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterSharpen, Value: 0.5}, {Kind: FilterContrast, Value: 1.06}, {Kind: FilterSaturate, Value: 1.12}},
			SuperRes: SuperResSpec{Mode: SRModeSharpen},
			Note:     "1080P 增强：传统插值放大 + 锐化 + 色彩增强（非 AI 超分）；首次转码稍慢，之后复用缓存",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "enhance-2k", Label: "2K 增强", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 2560, MaxHeight: 1440, VideoBps: 6000000, AudioBps: 192000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterSharpen, Value: 0.5}, {Kind: FilterContrast, Value: 1.06}, {Kind: FilterSaturate, Value: 1.12}},
			SuperRes: SuperResSpec{Mode: SRModeSharpen},
			Note:     "2K 增强：传统插值放大 + 锐化 + 色彩增强（非 AI 超分）；首次转码稍慢，之后复用缓存",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "enhance-4k", Label: "4K 增强", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 3840, MaxHeight: 2160, VideoBps: 12000000, AudioBps: 192000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterSharpen, Value: 0.5}, {Kind: FilterContrast, Value: 1.06}, {Kind: FilterSaturate, Value: 1.12}},
			SuperRes: SuperResSpec{Mode: SRModeSharpen},
			Note:     "4K 增强：传统插值放大 + 锐化 + 色彩增强（非 AI 超分）；对设备与网络要求高，首次转码稍慢",
			Origin:   "seed", Revision: 1,
		},
		// ---- 通用滤镜预设（保留源分辨率转码烧录，全端生效）----
		{
			ID: "preset-vivid", Label: "鲜艳", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterSaturate, Value: 1.3}, {Kind: FilterContrast, Value: 1.08}, {Kind: FilterSharpen, Value: 0.3}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "鲜艳滤镜：提高饱和度与对比度；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-warm", Label: "暖阳", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterBrightness, Value: 1.08}, {Kind: FilterSaturate, Value: 1.12}, {Kind: FilterSepia, Value: 0.15}, {Kind: FilterSharpen, Value: 0.2}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "暖阳滤镜：略提亮、轻微暖色；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-film", Label: "胶片", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterContrast, Value: 1.12}, {Kind: FilterSaturate, Value: 0.85}, {Kind: FilterSepia, Value: 0.25}, {Kind: FilterSharpen, Value: 0.2}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "胶片滤镜：低饱和复古色调；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-mono", Label: "黑白", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterGrayscale, Value: 1.0}, {Kind: FilterContrast, Value: 1.15}, {Kind: FilterSharpen, Value: 0.3}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "黑白滤镜：高反差黑白；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-soft", Label: "柔光", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterBrightness, Value: 1.04}, {Kind: FilterContrast, Value: 0.96}, {Kind: FilterSaturate, Value: 1.05}, {Kind: FilterBlur, Value: 0.6}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "柔光滤镜：轻微柔焦、柔和观感；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-sharp", Label: "清晰锐利", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterSharpen, Value: 0.8}, {Kind: FilterContrast, Value: 1.08}, {Kind: FilterSaturate, Value: 1.05}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "清晰锐利滤镜：提高锐化与对比；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		// ---- 高级滤镜预设（T09：色相 + 暗角组合）----
		{
			ID: "preset-cool", Label: "冷调", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterHue, Value: -10}, {Kind: FilterBrightness, Value: 1.03}, {Kind: FilterContrast, Value: 1.06}, {Kind: FilterSaturate, Value: 1.1}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "冷调滤镜：色相偏冷、清爽通透；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-sunset", Label: "落日", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterBrightness, Value: 1.04}, {Kind: FilterContrast, Value: 1.1}, {Kind: FilterSaturate, Value: 1.22}, {Kind: FilterHue, Value: -8}, {Kind: FilterSepia, Value: 0.12}, {Kind: FilterVignette, Value: 0.25}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "落日滤镜：暖橙色调 + 轻微暗角；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-dream", Label: "梦幻", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterBrightness, Value: 1.06}, {Kind: FilterSaturate, Value: 1.15}, {Kind: FilterBlur, Value: 0.5}, {Kind: FilterHue, Value: 6}, {Kind: FilterVignette, Value: 0.15}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "梦幻滤镜：柔焦微光 + 淡雅暗角；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-noir", Label: "暗夜", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterBrightness, Value: 0.95}, {Kind: FilterContrast, Value: 1.2}, {Kind: FilterSaturate, Value: 0.9}, {Kind: FilterSharpen, Value: 0.3}, {Kind: FilterVignette, Value: 0.5}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "暗夜滤镜：低明度高对比 + 明显暗角；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
		{
			ID: "preset-vintage", Label: "复古", Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterSepia, Value: 0.35}, {Kind: FilterSaturate, Value: 0.85}, {Kind: FilterContrast, Value: 1.05}, {Kind: FilterHue, Value: -5}, {Kind: FilterVignette, Value: 0.3}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
			Note:     "复古滤镜：怀旧色调 + 暗角；保留源分辨率转码烧录，全端生效",
			Origin:   "seed", Revision: 1,
		},
	}
}

func defaultQualitySettings() QualitySettings {
	return QualitySettings{DefaultProfile: "original", AllowSuperRes: false, SuperResCacheMB: qualityDefaultSRMB}
}

func newProfileRegistry(dataDir string) *ProfileRegistry {
	r := &ProfileRegistry{
		path:     "",
		settings: defaultQualitySettings(),
	}
	if strings.TrimSpace(dataDir) != "" {
		r.path = filepath.Join(dataDir, qualityProfilesFileName)
	}
	if r.path == "" {
		seeds := qualitySeedProfiles()
		for i := range seeds {
			_ = normalizeProfile(&seeds[i], false)
			seeds[i].UpdatedAt = time.Now().Unix()
		}
		r.profiles = seeds
		r.ensureOriginalAndDefault()
		return r
	}
	if raw, err := os.ReadFile(r.path); err == nil {
		var doc qualityProfileDoc
		corrupt := false
		if json.Unmarshal(raw, &doc) != nil {
			log.Printf("profiles.json 解析失败，改用默认种子: %s", r.path)
			doc = qualityProfileDoc{}
			corrupt = true
		}
		r.settings = normalizeQualitySettings(doc.Settings)
		r.profiles = normalizeLoadedProfiles(doc.Profiles)
		r.ensureOriginalAndDefault()
		// 旧版 profiles.json 升级：补齐后续新增的种子档位（只补缺失 ID，不覆盖已有档位），
		// 并把版本号写回，避免管理员删除过的种子在下次启动又被补回来。
		needSave := corrupt
		if doc.Version < qualityProfileVersion {
			if r.mergeMissingSeedsLocked() {
				needSave = true
			}
			needSave = true
		}
		if needSave {
			if err := r.saveLocked(); err != nil {
				log.Printf("重写损坏的 profiles.json 失败: %v", err)
			}
		}
		return r
	}
	// 无 profiles.json：种子 + 可选 tools.json（T05a mobile-smooth.presets）迁移。
	seeds := qualitySeedProfiles()
	seeds = importLegacyToolPresets(dataDir, seeds)
	for i := range seeds {
		_ = normalizeProfile(&seeds[i], false)
		seeds[i].UpdatedAt = time.Now().Unix()
	}
	r.profiles = seeds
	r.settings = defaultQualitySettings()
	r.ensureOriginalAndDefault()
	if err := r.saveLocked(); err != nil {
		log.Printf("写入默认 profiles.json 失败: %v", err)
	}
	return r
}

// normalizeQualitySettings 归一化全局设置（load 路径，宽松）。
func normalizeQualitySettings(st QualitySettings) QualitySettings {
	if st.DefaultProfile == "" {
		st.DefaultProfile = "original"
	}
	if st.SuperResCacheMB <= 0 {
		st.SuperResCacheMB = qualityDefaultSRMB
	}
	return st
}

func normalizeLoadedProfiles(in []QualityProfile) []QualityProfile {
	out := make([]QualityProfile, 0, len(in))
	seen := map[string]bool{}
	for i := range in {
		p := in[i]
		if err := normalizeProfile(&p, false); err != nil {
			continue
		}
		if seen[p.ID] {
			continue
		}
		seen[p.ID] = true
		if p.UpdatedAt == 0 {
			p.UpdatedAt = time.Now().Unix()
		}
		if p.Revision <= 0 {
			p.Revision = 1
		}
		out = append(out, p)
		if len(out) >= qualityMaxProfiles {
			break
		}
	}
	return out
}

func (r *ProfileRegistry) ensureOriginalAndDefault() {
	if !profileExists(r.profiles, "original") {
		orig := qualitySeedProfiles()[0]
		orig.UpdatedAt = time.Now().Unix()
		r.profiles = append([]QualityProfile{orig}, r.profiles...)
	}
	for i := range r.profiles {
		if r.profiles[i].ID == "original" {
			r.profiles[i].Enabled = true
			r.profiles[i].UserUsable = true
			r.profiles[i].Clarity = ClaritySpec{Mode: ClarityDirect}
			r.profiles[i].Filters = nil
			r.profiles[i].SuperRes = SuperResSpec{Mode: SRModeOff}
		}
	}
	if !profileExists(r.profiles, r.settings.DefaultProfile) {
		r.settings.DefaultProfile = "original"
	}
}

// mergeMissingSeedsLocked 在锁外调用（构造期/载入期）补齐缺失的种子档位。
func (r *ProfileRegistry) mergeMissingSeedsLocked() bool {
	added := false
	for _, sp := range qualitySeedProfiles() {
		if profileExists(r.profiles, sp.ID) {
			continue
		}
		if len(r.profiles) >= qualityMaxProfiles {
			break
		}
		if err := normalizeProfile(&sp, false); err != nil {
			continue
		}
		sp.UpdatedAt = time.Now().Unix()
		sp.Origin = "seed"
		sp.Revision = 1
		r.profiles = append(r.profiles, sp)
		added = true
	}
	return added
}

func profileExists(list []QualityProfile, id string) bool {
	for i := range list {
		if list[i].ID == id {
			return true
		}
	}
	return false
}

// importLegacyToolPresets 防御式读取旧 tools.json 的 mobile-smooth.presets，
// 把同名档位（mobile-lite/mobile-data）的转码参数迁入种子。文件不存在/格式不符时静默忽略。
func importLegacyToolPresets(dataDir string, seeds []QualityProfile) []QualityProfile {
	raw, err := os.ReadFile(filepath.Join(dataDir, "tools.json"))
	if err != nil {
		return seeds
	}
	var generic any
	if json.Unmarshal(raw, &generic) != nil {
		return seeds
	}
	var presets []map[string]any
	collectLegacyPresets(generic, &presets)
	for _, pr := range presets {
		id, _ := pr["id"].(string)
		id = strings.TrimSpace(id)
		if id == "" || id == "original" {
			continue
		}
		idx := -1
		for i := range seeds {
			if seeds[i].ID == id {
				idx = i
				break
			}
		}
		if idx < 0 {
			continue
		}
		cl := &seeds[idx].Clarity
		cl.Mode = ClarityTranscode
		if v, ok := jsonInt(pr["maxWidth"]); ok && v > 0 {
			cl.MaxWidth = v
		}
		if v, ok := jsonInt(pr["maxHeight"]); ok && v > 0 {
			cl.MaxHeight = v
		}
		if v, ok := jsonInt(pr["videoBps"]); ok && v > 0 {
			cl.VideoBps = v
		}
		if v, ok := jsonInt(pr["audioBps"]); ok && v > 0 {
			cl.AudioBps = v
		}
		if c, ok := pr["container"].(string); ok && strings.TrimSpace(c) != "" {
			cl.Container = strings.TrimSpace(c)
		}
		if cl.Container == "" {
			cl.Container = "frag-mp4"
		}
		if n, ok := pr["note"].(string); ok && strings.TrimSpace(n) != "" {
			seeds[idx].Note = strings.TrimSpace(n)
		}
		if l, ok := pr["label"].(string); ok && strings.TrimSpace(l) != "" {
			seeds[idx].Label = strings.TrimSpace(l)
		}
		seeds[idx].Origin = "tool-import"
	}
	return seeds
}

func collectLegacyPresets(v any, out *[]map[string]any) {
	switch t := v.(type) {
	case map[string]any:
		if pr, ok := t["presets"]; ok {
			if arr, ok := pr.([]any); ok {
				for _, e := range arr {
					if m, ok := e.(map[string]any); ok {
						*out = append(*out, m)
					}
				}
			}
		}
		for k, val := range t {
			if k == "presets" {
				continue
			}
			collectLegacyPresets(val, out)
		}
	case []any:
		for _, e := range t {
			collectLegacyPresets(e, out)
		}
	}
}

func jsonInt(v any) (int, bool) {
	switch n := v.(type) {
	case float64:
		return int(n), true
	case int:
		return n, true
	case json.Number:
		i, err := n.Int64()
		return int(i), err == nil
	}
	return 0, false
}

// saveLocked 原子写 profiles.json（调用方持写锁）。
func (r *ProfileRegistry) saveLocked() error {
	if r.path == "" {
		return nil
	}
	doc := qualityProfileDoc{Version: qualityProfileVersion, Settings: r.settings, Profiles: r.profiles}
	raw, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(r.path), 0o755); err != nil {
		return err
	}
	tmp := r.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	if err := os.Rename(tmp, r.path); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

// normalizeProfile 校验并归一化档位。strict=true 时越界直接报错（admin 保存），
// strict=false 时容错归一（load/seed）。
func normalizeProfile(p *QualityProfile, strict bool) error {
	p.ID = strings.TrimSpace(p.ID)
	p.Label = strings.TrimSpace(p.Label)
	p.Note = strings.TrimSpace(p.Note)
	if p.ID == "" {
		return invalidField("档位 id 不能为空")
	}
	if !qualityProfileIDRe.MatchString(p.ID) {
		return invalidField("档位 id 须为小写 kebab-case（字母/数字/短横线）")
	}
	if p.Label == "" {
		p.Label = p.ID
		if strict {
			return invalidField("档位名称不能为空")
		}
	}
	if utf8.RuneCountInString(p.Label) > qualityMaxLabelRunes {
		if strict {
			return invalidField("档位名称过长（≤%d 字）", qualityMaxLabelRunes)
		}
		p.Label = string([]rune(p.Label)[:qualityMaxLabelRunes])
	}
	if utf8.RuneCountInString(p.Note) > qualityMaxNoteRunes {
		if strict {
			return invalidField("档位说明过长（≤%d 字）", qualityMaxNoteRunes)
		}
		p.Note = string([]rune(p.Note)[:qualityMaxNoteRunes])
	}
	// clients
	if len(p.Clients) == 0 {
		p.Clients = []ClientScope{ScopeAnyPC, ScopeAndroid}
	}
	clientSeen := map[ClientScope]bool{}
	clients := make([]ClientScope, 0, len(p.Clients))
	for _, c := range p.Clients {
		c = ClientScope(strings.TrimSpace(string(c)))
		switch c {
		case ScopeServerLocalPC, ScopeAnyPC, ScopeAndroid, ScopeAll:
		default:
			if strict {
				return invalidField("未知客户端范围: %s", string(c))
			}
			continue
		}
		if !clientSeen[c] {
			clientSeen[c] = true
			clients = append(clients, c)
		}
	}
	if len(clients) == 0 {
		clients = []ClientScope{ScopeAnyPC, ScopeAndroid}
	}
	p.Clients = clients

	// clarity
	if p.Clarity.Mode == "" {
		if p.Clarity.MaxWidth > 0 || p.Clarity.MaxHeight > 0 || p.Clarity.VideoBps > 0 {
			p.Clarity.Mode = ClarityTranscode
		} else {
			p.Clarity.Mode = ClarityDirect
		}
	}
	switch p.Clarity.Mode {
	case ClarityDirect:
		if p.ID != "original" {
			// 非 original 的 direct 档位是允许的（如「直出」），不强制转码。
		}
	case ClarityTranscode:
		c := &p.Clarity
		if c.MaxWidth < 0 || c.MaxHeight < 0 || c.MaxWidth > qualityMaxWidth || c.MaxHeight > qualityMaxWidth {
			if strict {
				return invalidField("分辨率上限须在 0–%d 之间", qualityMaxWidth)
			}
			c.MaxWidth = clampInt(c.MaxWidth, 0, qualityMaxWidth)
			c.MaxHeight = clampInt(c.MaxHeight, 0, qualityMaxWidth)
		}
		if c.VideoBps != 0 && (c.VideoBps < qualityMinVideoBps || c.VideoBps > qualityMaxVideoBps) {
			if strict {
				return invalidField("视频码率须在 %d–%d bps 之间", qualityMinVideoBps, qualityMaxVideoBps)
			}
			c.VideoBps = clampInt(c.VideoBps, qualityMinVideoBps, qualityMaxVideoBps)
		}
		if c.AudioBps != 0 && (c.AudioBps < qualityMinAudioBps || c.AudioBps > qualityMaxAudioBps) {
			if strict {
				return invalidField("音频码率须在 %d–%d bps 之间", qualityMinAudioBps, qualityMaxAudioBps)
			}
			c.AudioBps = clampInt(c.AudioBps, qualityMinAudioBps, qualityMaxAudioBps)
		}
		if c.Container == "" {
			c.Container = "frag-mp4"
		}
		if c.Container != "frag-mp4" {
			if strict {
				return invalidField("容器仅支持 frag-mp4")
			}
			c.Container = "frag-mp4"
		}
	default:
		if strict {
			return invalidField("未知清晰度模式: %s", string(p.Clarity.Mode))
		}
		p.Clarity = ClaritySpec{Mode: ClarityTranscode, Container: "frag-mp4"}
	}

	// filters
	if len(p.Filters) > qualityMaxFilters {
		if strict {
			return invalidField("滤镜数量过多（≤%d）", qualityMaxFilters)
		}
		p.Filters = p.Filters[:qualityMaxFilters]
	}
	var filters []FilterSpec
	for _, f := range p.Filters {
		kind := FilterKind(strings.TrimSpace(string(f.Kind)))
		lo, hi, ok := filterRange(kind)
		if !ok {
			if strict {
				return invalidField("未知滤镜: %s", string(f.Kind))
			}
			continue
		}
		v := f.Value
		if v < lo || v > hi {
			if strict {
				return invalidField("滤镜 %s 超出范围 [%.2f, %.2f]", kind, lo, hi)
			}
			v = clampFloat(v, lo, hi)
		}
		filters = append(filters, FilterSpec{Kind: kind, Value: v})
	}
	p.Filters = filters

	// superRes
	sr := &p.SuperRes
	switch sr.Mode {
	case "", SRModeOff:
		sr.Mode = SRModeOff
		sr.ModelID = ""
		sr.Scale = 0
	case SRModeSharpen:
		sr.ModelID = ""
		sr.Scale = 0
	case SRModeAI:
		sr.ModelID = strings.TrimSpace(sr.ModelID)
		if sr.ModelID == "" || !qualityProfileIDRe.MatchString(sr.ModelID) {
			if strict {
				return invalidField("超分模型 id 非法")
			}
			sr.Mode = SRModeOff
			sr.ModelID = ""
			sr.Scale = 0
		}
		if sr.Scale != 2 && sr.Scale != 3 && sr.Scale != 4 {
			if strict {
				return invalidField("超分倍数须为 2/3/4")
			}
			sr.Scale = 2
		}
	default:
		if strict {
			return invalidField("未知超分模式: %s", string(sr.Mode))
		}
		*sr = SuperResSpec{Mode: SRModeOff}
	}

	// original 不可弱化
	if p.ID == "original" {
		p.Enabled = true
		p.UserUsable = true
		p.Clarity = ClaritySpec{Mode: ClarityDirect}
		p.Filters = nil
		p.SuperRes = SuperResSpec{Mode: SRModeOff}
	}
	if p.Origin == "" {
		p.Origin = "admin"
	}
	return nil
}

func clampInt(v, lo, hi int) int {
	if v < lo {
		return lo
	}
	if v > hi {
		return hi
	}
	return v
}

func clampFloat(v, lo, hi float64) float64 {
	if v < lo {
		return lo
	}
	if v > hi {
		return hi
	}
	return v
}

func cloneProfile(p QualityProfile) QualityProfile {
	out := p
	out.Clients = append([]ClientScope(nil), p.Clients...)
	out.Filters = append([]FilterSpec(nil), p.Filters...)
	return out
}

func (r *ProfileRegistry) List() ([]QualityProfile, QualitySettings) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	out := make([]QualityProfile, len(r.profiles))
	for i := range r.profiles {
		out[i] = cloneProfile(r.profiles[i])
	}
	return out, r.settings
}

func (r *ProfileRegistry) Settings() QualitySettings {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.settings
}

// Resolve 按 id 查找已启用的档位。
func (r *ProfileRegistry) Resolve(id string) (*QualityProfile, error) {
	id = strings.TrimSpace(id)
	if id == "" {
		return nil, errProfileNotFound
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	for i := range r.profiles {
		if r.profiles[i].ID == id {
			if !r.profiles[i].Enabled {
				return nil, errProfileDisabled
			}
			p := cloneProfile(r.profiles[i])
			return &p, nil
		}
	}
	return nil, errProfileNotFound
}

// Create 新增档位（管理员）；p.ID 为空时自动生成。
func (r *ProfileRegistry) Create(p QualityProfile) (QualityProfile, error) {
	return r.CreateWithOrigin(p, "admin")
}

// CreateWithOrigin 新增档位并保留调用方给定的 Origin（如用户滤镜烧录写入 "user"）。
func (r *ProfileRegistry) CreateWithOrigin(p QualityProfile, origin string) (QualityProfile, error) {
	p.ID = strings.TrimSpace(p.ID)
	p.Origin = origin
	r.mu.Lock()
	defer r.mu.Unlock()
	if p.ID == "" || p.ID == "auto" {
		for {
			p.ID = "custom-" + randHex(4)
			if !profileExists(r.profiles, p.ID) {
				break
			}
		}
	}
	if profileExists(r.profiles, p.ID) {
		return QualityProfile{}, invalidField("档位 id 已存在: %s", p.ID)
	}
	if err := normalizeProfile(&p, true); err != nil {
		return QualityProfile{}, err
	}
	p.Revision = 1
	p.UpdatedAt = time.Now().Unix()
	// 用户滤镜每次调参都会落一个新档;档位满时淘汰最久未用的用户滤镜档,
	// 避免滑块调几次就撞 64 个上限、整条滤镜烧录链路不可用。
	evict := -1
	if origin == "user" && len(r.profiles) >= qualityMaxProfiles {
		for i := range r.profiles {
			c := &r.profiles[i]
			if c.Origin != "user" || profileKind(c) != "filter" {
				continue
			}
			if evict < 0 || c.UpdatedAt < r.profiles[evict].UpdatedAt {
				evict = i
			}
		}
	}
	if len(r.profiles)-(boolInt(evict >= 0)) >= qualityMaxProfiles {
		return QualityProfile{}, invalidField("档位数量已达上限 %d", qualityMaxProfiles)
	}
	next := make([]QualityProfile, 0, len(r.profiles)-(boolInt(evict >= 0))+1)
	for i := range r.profiles {
		if i != evict {
			next = append(next, r.profiles[i])
		}
	}
	next = append(next, p)
	old := r.profiles
	r.profiles = next
	if err := r.saveLocked(); err != nil {
		r.profiles = old
		return QualityProfile{}, err
	}
	return cloneProfile(p), nil
}

func boolInt(b bool) int {
	if b {
		return 1
	}
	return 0
}

// Update 编辑档位（id 不可改），revision++ 使旧缓存失效。
func (r *ProfileRegistry) Update(p QualityProfile) (QualityProfile, error) {
	p.ID = strings.TrimSpace(p.ID)
	if p.ID == "" {
		return QualityProfile{}, invalidField("缺少档位 id")
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	idx := -1
	for i := range r.profiles {
		if r.profiles[i].ID == p.ID {
			idx = i
			break
		}
	}
	if idx < 0 {
		return QualityProfile{}, errProfileNotFound
	}
	old := cloneProfile(r.profiles[idx])
	if p.Origin == "" {
		p.Origin = old.Origin
	}
	if err := normalizeProfile(&p, true); err != nil {
		return QualityProfile{}, err
	}
	// id 不可改；original 约束由 normalizeProfile 强制。
	p.Revision = old.Revision + 1
	p.UpdatedAt = time.Now().Unix()
	next := append([]QualityProfile(nil), r.profiles...)
	next[idx] = p
	prev := r.profiles
	r.profiles = next
	if err := r.saveLocked(); err != nil {
		r.profiles = prev
		return QualityProfile{}, err
	}
	return cloneProfile(p), nil
}

func (r *ProfileRegistry) Delete(id string) error {
	id = strings.TrimSpace(id)
	if id == "original" {
		return invalidField("原画档位不可删除")
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	idx := -1
	for i := range r.profiles {
		if r.profiles[i].ID == id {
			idx = i
			break
		}
	}
	if idx < 0 {
		return errProfileNotFound
	}
	next := append([]QualityProfile(nil), r.profiles[:idx]...)
	next = append(next, r.profiles[idx+1:]...)
	prev := r.profiles
	r.profiles = next
	prevSettings := r.settings
	if r.settings.DefaultProfile == id {
		r.settings.DefaultProfile = "original"
	}
	if err := r.saveLocked(); err != nil {
		r.profiles = prev
		r.settings = prevSettings
		return err
	}
	return nil
}

func (r *ProfileRegistry) Toggle(id string, enabled bool) (QualityProfile, error) {
	id = strings.TrimSpace(id)
	if id == "original" && !enabled {
		return QualityProfile{}, invalidField("原画档位不可停用")
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	idx := -1
	for i := range r.profiles {
		if r.profiles[i].ID == id {
			idx = i
			break
		}
	}
	if idx < 0 {
		return QualityProfile{}, errProfileNotFound
	}
	next := append([]QualityProfile(nil), r.profiles...)
	next[idx].Enabled = enabled
	if id == "original" {
		next[idx].Enabled = true
	}
	next[idx].Revision++
	next[idx].UpdatedAt = time.Now().Unix()
	prev := r.profiles
	prevSettings := r.settings
	r.profiles = next
	// 停用当前默认档位时默认档回落 original,否则之后的任何设置保存都会被「默认档位已停用」拒绝。
	if !next[idx].Enabled && r.settings.DefaultProfile == id {
		r.settings.DefaultProfile = "original"
	}
	if err := r.saveLocked(); err != nil {
		r.profiles = prev
		r.settings = prevSettings
		return QualityProfile{}, err
	}
	return cloneProfile(next[idx]), nil
}

// UpdateSettings 校验并保存全局设置。
func (r *ProfileRegistry) UpdateSettings(st QualitySettings) (QualitySettings, error) {
	st.DefaultProfile = strings.TrimSpace(st.DefaultProfile)
	if st.DefaultProfile == "" {
		return QualitySettings{}, invalidField("默认档位不能为空")
	}
	if st.SuperResCacheMB < 0 || st.SuperResCacheMB > 65536 {
		return QualitySettings{}, invalidField("超分缓存上限须在 0–65536 MB 之间")
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if !profileExists(r.profiles, st.DefaultProfile) {
		return QualitySettings{}, invalidField("默认档位不存在: %s", st.DefaultProfile)
	}
	for i := range r.profiles {
		if r.profiles[i].ID == st.DefaultProfile && !r.profiles[i].Enabled {
			return QualitySettings{}, invalidField("默认档位已停用: %s", st.DefaultProfile)
		}
	}
	prev := r.settings
	r.settings = st
	if err := r.saveLocked(); err != nil {
		r.settings = prev
		return QualitySettings{}, err
	}
	return st, nil
}

func clientMatches(c ClientScope, client string) bool {
	switch client {
	case "android":
		return c == ScopeAndroid || c == ScopeAll
	default: // pc
		return c == ScopeAnyPC || c == ScopeServerLocalPC || c == ScopeAll
	}
}

// publicAvailability 判断档位对当前端是否可用（超分依赖探测占位）。
func publicAvailability(p QualityProfile) (bool, string) {
	if p.SuperRes.Mode == SRModeAI {
		return false, "AI 超分未启用"
	}
	return true, ""
}

// profileBurnsFilters 表示该档位是否会把滤镜/传统锐化真正烧录进转码输出。
func profileBurnsFilters(p *QualityProfile) bool {
	if p == nil {
		return false
	}
	if len(p.Filters) > 0 {
		return true
	}
	return p.SuperRes.Mode == SRModeSharpen
}

// profileKind 判定档位归类:保留源分辨率(无 maxWidth/maxHeight)的转码档若带滤镜,
// 就是纯滤镜预设/用户滤镜档(如 preset-vivid、filter-xxxx),否则为清晰度档。
func profileKind(p *QualityProfile) string {
	if p == nil {
		return ""
	}
	if p.Clarity.Mode == ClarityTranscode && p.Clarity.MaxWidth == 0 && p.Clarity.MaxHeight == 0 && len(p.Filters) > 0 {
		return "filter"
	}
	return "clarity"
}

// PublicFor 返回当前角色 + 客户端可见的脱敏档位列表。
func (r *ProfileRegistry) PublicFor(role, client string) ([]PublicProfile, string) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	out := make([]PublicProfile, 0, len(r.profiles))
	for i := range r.profiles {
		p := r.profiles[i]
		if !p.Enabled {
			continue
		}
		if p.ID != "original" {
			if role != "admin" && !p.UserUsable {
				continue
			}
			matched := false
			for _, c := range p.Clients {
				if clientMatches(c, client) {
					matched = true
					break
				}
			}
			if !matched {
				continue
			}
		}
		avail, reason := publicAvailability(p)
		kind := profileKind(&p)
		out = append(out, PublicProfile{
			ID:          p.ID,
			Kind:        kind,
			Preset:      kind == "filter" && p.Origin != "user",
			Label:       p.Label,
			Clarity:     p.Clarity,
			Filters:     append([]FilterSpec(nil), p.Filters...),
			SuperRes:    p.SuperRes,
			BurnEnabled: profileBurnsFilters(&p),
			Note:        p.Note,
			Available:   avail,
			Reason:      reason,
		})
	}
	def := r.settings.DefaultProfile
	found := false
	for _, pub := range out {
		if pub.ID == def && pub.Kind == "clarity" {
			found = true
			break
		}
	}
	if !found {
		def = "original"
	}
	return out, def
}

// normalizeClient 归一化请求里的 client 参数。
func normalizeClient(raw string) (string, bool) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "", "pc", "web", "browser":
		return "pc", true
	case "android", "app", "mobile":
		return "android", true
	}
	return "", false
}

// ---- 画质使用日志（quality-usage.log）----

type qualityUsageEntry struct {
	Time    int64  `json:"time"`
	User    string `json:"user"`
	IP      string `json:"ip"`
	Profile string `json:"profile"`
	Client  string `json:"client"`
	Kind    string `json:"kind"`
	Result  string `json:"result"`
}

func (s *Server) appendQualityUsage(e qualityUsageEntry) {
	if s == nil || s.cfg == nil || s.cfg.DataDir == "" {
		return
	}
	path := filepath.Join(s.cfg.DataDir, "quality-usage.log")
	raw, err := json.Marshal(e)
	if err != nil {
		return
	}
	qualityUsageMu.Lock()
	defer qualityUsageMu.Unlock()
	// 简单轮转：超过 10MB 就把旧日志挪成 .1，只保留一份备份（与 linnas.log 同类策略）。
	if info, err := os.Stat(path); err == nil && info.Size() > 10<<20 {
		_ = os.Remove(path + ".1")
		_ = os.Rename(path, path+".1")
	}
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o600)
	if err != nil {
		return
	}
	defer f.Close()
	_, _ = f.Write(append(raw, '\n'))
}

var qualityUsageMu sync.Mutex
