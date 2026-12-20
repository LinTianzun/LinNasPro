package main

// 内置只读预设库（E01）：tool-presets.json 随 exe 内嵌，只含元数据模板。
// 设计稿 docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md §3。

import (
	_ "embed"
	"encoding/json"
	"fmt"
	"net/http"
)

// RiskLevel 驱动 UI 警示色。
type RiskLevel string

const (
	RiskLow    RiskLevel = "low"
	RiskMedium RiskLevel = "medium"
	RiskHigh   RiskLevel = "high"
)

// ToolPreset 一条只读预设模板（元数据，不含 exe、不含 exec 后端）。
type ToolPreset struct {
	ID                 string            `json:"id"`
	PresetVersion      int               `json:"presetVersion"`
	Name               string            `json:"name"`
	Type               ToolType          `json:"type"`
	Clients            []ClientScope     `json:"clients"`
	Icon               string            `json:"icon,omitempty"`
	Description        string            `json:"description,omitempty"`
	Order              int               `json:"order,omitempty"`
	ActivationTemplate ToolActivation    `json:"activationTemplate"`
	TranscodePresets   []TranscodePreset `json:"transcodePresets,omitempty"`
	TranscodePresetID  string            `json:"transcodePresetId,omitempty"` // C 类固定档位（引用现有 ProfileRegistry id）
	DefaultNote        string            `json:"defaultNote"`
	RiskLevel          RiskLevel         `json:"riskLevel"`
	Prerequisites      []string          `json:"prerequisites,omitempty"`
	Capabilities       []Capability      `json:"capabilities"`
	BuiltinEnabled     bool              `json:"builtinEnabled"` // 首次启动自动写入 tools.json 并启用
}

// PresetFile tool-presets.json 根结构。
type PresetFile struct {
	PresetVersion int          `json:"presetVersion"`
	MinAppVersion string       `json:"minAppVersion"`
	Presets       []ToolPreset `json:"presets"`
}

//go:embed assets/tool-presets.json
var presetBytes []byte

// loadEmbeddedPresets 读取并校验内嵌预设库；失败返回错误（启动方 panic）。
func loadEmbeddedPresets() (PresetFile, error) {
	var pf PresetFile
	if err := json.Unmarshal(presetBytes, &pf); err != nil {
		return PresetFile{}, fmt.Errorf("tool-presets.json 解析失败: %w", err)
	}
	if err := validatePresetFile(&pf); err != nil {
		return PresetFile{}, fmt.Errorf("tool-presets.json 校验失败: %w", err)
	}
	return pf, nil
}

// validatePresetFile 加载即校验（加载失败 panic 带明确错误）：
// id 唯一、type∈{A,B,C}、C 必须纯 transcode 且禁 exec 后端、禁拦截标签、
// B 类 urlTemplate 占位符白名单、C 类档位数值上限。
func validatePresetFile(pf *PresetFile) error {
	if len(pf.Presets) == 0 {
		return fmt.Errorf("预设库为空")
	}
	seen := map[string]bool{}
	for i := range pf.Presets {
		p := &pf.Presets[i]
		if p.ID == "" {
			return fmt.Errorf("presets[%d].id 为空", i)
		}
		if seen[p.ID] {
			return fmt.Errorf("预设 id 重复: %s", p.ID)
		}
		seen[p.ID] = true
		if p.Type != ToolTypeA && p.Type != ToolTypeB && p.Type != ToolTypeC {
			return fmt.Errorf("预设 %s 类型非法: %q（只允许 A/B/C）", p.ID, string(p.Type))
		}
		// 预设禁 exec：任何 server-command 模式 → 拒绝（预设是元数据模板，无 Command 字段）。
		if p.ActivationTemplate.Mode == ModeServerCommand {
			return fmt.Errorf("预设 %s 含 server-command 模式，禁止进入预设库", p.ID)
		}
		// 拦截标签：预设库本身不得含危险工具。
		if hasAnyBlockingCapability(p.Capabilities) {
			return fmt.Errorf("预设 %s 含拦截性能力标签，禁止进入预设库", p.ID)
		}
		// 未知标签。
		if err := ValidateCapabilities(p.Capabilities); err != nil {
			return fmt.Errorf("预设 %s: %w", p.ID, err)
		}
		switch p.Type {
		case ToolTypeA:
			if p.ActivationTemplate.Mode != ModeGuide {
				return fmt.Errorf("预设 %s 为 A 类但 activationTemplate.mode=%q（必须 guide）", p.ID, string(p.ActivationTemplate.Mode))
			}
			if err := validateGuideActivation(&p.ActivationTemplate); err != nil {
				return fmt.Errorf("预设 %s: %w", p.ID, err)
			}
		case ToolTypeB:
			if p.ActivationTemplate.Mode != ModeDeeplink {
				return fmt.Errorf("预设 %s 为 B 类但 activationTemplate.mode=%q（必须 deeplink）", p.ID, string(p.ActivationTemplate.Mode))
			}
			if err := validateDeeplinkURLTemplate(p.ActivationTemplate.URLTemplate); err != nil {
				return fmt.Errorf("预设 %s: %w", p.ID, err)
			}
		case ToolTypeC:
			// C 类预设只允许 transcode；档位复用现有 ProfileRegistry id。
			if p.ActivationTemplate.Mode != ModeTranscode {
				return fmt.Errorf("预设 %s 为 C 类但 activationTemplate.mode=%q（必须 transcode）", p.ID, string(p.ActivationTemplate.Mode))
			}
			if len(p.TranscodePresets) > 0 {
				return fmt.Errorf("预设 %s 自带 transcodePresets，禁止（C 类档位只能引用现有 ProfileRegistry id）", p.ID)
			}
			if p.TranscodePresetID == "" {
				return fmt.Errorf("预设 %s 缺 transcodePresetId", p.ID)
			}
			if p.TranscodePresetID != mobileLiteProfileID && p.TranscodePresetID != mobileDataProfileID {
				return fmt.Errorf("预设 %s 的 transcodePresetId=%q 不在允许的现有画质档位（%s / %s）内",
					p.ID, p.TranscodePresetID, mobileLiteProfileID, mobileDataProfileID)
			}
		}
		// 标签 × 类型一致性。
		probe := ToolEntry{Type: p.Type, Capabilities: p.Capabilities, Activation: p.ActivationTemplate}
		if !tagsConsistentWithType(&probe) {
			return fmt.Errorf("预设 %s 能力标签与类型不一致", p.ID)
		}
	}
	return nil
}

// mobileLiteProfileID / mobileDataProfileID 是 C 类预设唯一允许引用的现有画质档位 id
// （quality_profile.go 的种子档位；设计稿 §3.3：复用 mobile-lite / mobile-data）。
const (
	mobileLiteProfileID = "mobile-lite"
	mobileDataProfileID = "mobile-data"
)

// unwrapToolMsg 从 typedToolError 提取可读文案（校验错误统一 panic 消息格式）。
func unwrapToolMsg(err error) string {
	if te, ok := err.(typedToolError); ok {
		return te.msg
	}
	return err.Error()
}

// toolPresetNotFoundCode / alreadyAdded 错误码（§8）。
const (
	errCodePresetNotFound   = "presetlib_not_found"
	errCodePresetAlreadyAdd = "presetlib_already_added"
	errCodePresetInvalid    = "presetlib_invalid"
)

// toolPresetListItem 预设库列表项：预设本体 + 是否已写入条目表。
type toolPresetListItem struct {
	ToolPreset
	Added bool `json:"added"`
}

// handleToolsPresets GET /api/tools/presets（admin）：内置预设库全量 + 已添加标记。
func (s *Server) handleToolsPresets(w http.ResponseWriter, r *http.Request) {
	pf, err := loadEmbeddedPresets()
	if err != nil {
		writeErrCode(w, http.StatusInternalServerError, errCodePresetInvalid, err.Error())
		return
	}
	existing := s.tools.snapshot()
	items := make([]toolPresetListItem, 0, len(pf.Presets))
	for _, p := range pf.Presets {
		item := toolPresetListItem{ToolPreset: p}
		for _, e := range existing {
			if e.PresetID == p.ID || e.ID == toolEntryIDFromPreset(p.ID) {
				item.Added = true
				break
			}
		}
		items = append(items, item)
	}
	out := struct {
		PresetVersion int                  `json:"presetVersion"`
		MinAppVersion string               `json:"minAppVersion"`
		Presets       []toolPresetListItem `json:"presets"`
	}{pf.PresetVersion, pf.MinAppVersion, items}
	writeJSON(w, http.StatusOK, out)
}
