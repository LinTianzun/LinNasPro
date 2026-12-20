package main

// 类型化 schema（E03）：四种激活模式的字段契约 + 统一校验函数。
// 设计稿 docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md §5。

import (
	"fmt"
	"net/http"
	"regexp"
	"strings"
	"unicode/utf8"
)

// FieldSchema 单字段契约（服务端权威，Web 端据此自动渲染表单）。
type FieldSchema struct {
	Key      string   `json:"key"`
	Label    string   `json:"label"`
	Kind     string   `json:"kind"` // text|textarea|int|bool|string-array|enum|preset-list
	Required bool     `json:"required"`
	Min      *int     `json:"min,omitempty"`
	Max      *int     `json:"max,omitempty"`
	MaxLen   *int     `json:"maxLen,omitempty"`
	Pattern  string   `json:"pattern,omitempty"`
	Options  []string `json:"options,omitempty"`
	Help     string   `json:"help,omitempty"`
}

// ActivationSchema 单模式契约。
type ActivationSchema struct {
	Mode   ActivationMode `json:"mode"`
	Fields []FieldSchema  `json:"fields"`
}

// CapabilityInfo 能力标签目录项。
type CapabilityInfo struct {
	Value    Capability `json:"value"`
	Label    string     `json:"label"`
	Blocking bool       `json:"blocking"`
	Hint     string     `json:"hint,omitempty"`
}

// ToolsSchemaResponse GET /api/tools/schema 响应。
type ToolsSchemaResponse struct {
	Schemas      []ActivationSchema  `json:"schemas"`
	Capabilities []CapabilityInfo    `json:"capabilities"`
	RiskLevels   []string            `json:"riskLevels"`
	Placeholders map[string][]string `json:"placeholders"`
	// ServerCommandEnabled 本版本恒 false：exec 后端只保留字段契约，
	// 任何 binaryKey/argv/backend=exec 在加载校验阶段就被拒（§4.3/§7）。
	ServerCommandEnabled bool `json:"serverCommandEnabled"`
}

func intPtr(v int) *int { return &v }

// 校验上限（§5.1）。
const (
	toolMaxGuideItems    = 16
	toolMaxGuideItemLen  = 512
	toolMaxHotkeyItems   = 8
	toolMaxNoteLen       = 256
	toolMaxURLTemplate   = 512
	toolMaxTranscodeW    = 3840
	toolMaxTranscodeH    = 3840
	toolMinVideoBps      = 100_000
	toolMaxVideoBps      = 20_000_000
	toolMinAudioBps      = 16_000
	toolMaxAudioBps      = 512_000
	toolExecTimeoutMaxMs = 60_000
)

// buildActivationSchemas 四种模式的表单契约（§5.1 固定 schema）。
func buildActivationSchemas() []ActivationSchema {
	return []ActivationSchema{
		{
			Mode: ModeGuide,
			Fields: []FieldSchema{
				{Key: "guide", Label: "操作步骤", Kind: "textarea", Required: true, MaxLen: intPtr(toolMaxGuideItemLen),
					Help: "纯文案，不含路径/exe；每项 ≤512 字节、最多 16 项"},
				{Key: "hotkeys", Label: "热键", Kind: "string-array", MaxLen: intPtr(32), Help: "如 Alt+Z"},
				{Key: "popout", Label: "一键独立窗口", Kind: "bool"},
				{Key: "note", Label: "诚实文案", Kind: "text", Required: true, MaxLen: intPtr(toolMaxNoteLen)},
			},
		},
		{
			Mode: ModeDeeplink,
			Fields: []FieldSchema{
				{Key: "urlTemplate", Label: "深链模板", Kind: "text", Required: true, MaxLen: intPtr(toolMaxURLTemplate),
					Pattern: `^\{streamUrl\}$`, Help: "整串占位符 {streamUrl}；禁止其他插值与危险字符"},
				{Key: "note", Label: "凭据提示", Kind: "text", Required: true, MaxLen: intPtr(toolMaxNoteLen)},
			},
		},
		{
			Mode: ModeTranscode,
			Fields: []FieldSchema{
				{Key: "presetId", Label: "转码档位", Kind: "enum", Required: true, Help: "引用现有画质档位 id（ProfileRegistry）"},
				{Key: "note", Label: "说明文案", Kind: "text", MaxLen: intPtr(toolMaxNoteLen)},
			},
		},
		{
			Mode: ModeServerCommand,
			Fields: []FieldSchema{
				{Key: "binaryKey", Label: "命令白名单键", Kind: "enum", Required: true, Help: "仅服务端 allowlist 下拉；绝不接收路径"},
				{Key: "argv", Label: "参数", Kind: "string-array", Help: "字面量或白名单占位符 {vpath}/{src}/{name}/{out}；禁 shell 元字符"},
				{Key: "timeoutMs", Label: "超时", Kind: "int", Min: intPtr(1000), Max: intPtr(toolExecTimeoutMaxMs)},
			},
		},
	}
}

// capabilityCatalog 能力标签目录（schema 响应用）。
func capabilityCatalog() []CapabilityInfo {
	return []CapabilityInfo{
		{Value: CapScreenCapture, Label: "抓屏后处理", Hint: "A 类机理"},
		{Value: CapNetworkStream, Label: "网络流播放", Hint: "B 类机理"},
		{Value: CapReadOnly, Label: "只读"},
		{Value: CapNeedsClientApp, Label: "需客户端播放器", Hint: "温和提示，不拦"},
		{Value: CapNeedsAdmin, Label: "仅管理员", Hint: "C·exec 双闸门语义"},
		{Value: CapPaidLicense, Label: "需付费授权", Hint: "提示"},
		{Value: CapOfflineFileProcess, Label: "离线文件处理", Blocking: true, Hint: "拦截：违反 A 语义/需新依赖"},
		{Value: CapNewRuntimeDep, Label: "需新运行时依赖", Blocking: true, Hint: "拦截：破坏单 exe"},
		{Value: CapNeedsElevation, Label: "需系统提权", Blocking: true, Hint: "拦截：UAC 提权后门"},
		{Value: CapWritesRegistry, Label: "写系统注册表", Blocking: true, Hint: "拦截：可能与 LinNAS 冲突"},
	}
}

// buildToolsSchemaResponse 组装 schema 响应。
func buildToolsSchemaResponse() ToolsSchemaResponse {
	return ToolsSchemaResponse{
		Schemas:      buildActivationSchemas(),
		Capabilities: capabilityCatalog(),
		RiskLevels:   []string{string(RiskLow), string(RiskMedium), string(RiskHigh)},
		Placeholders: map[string][]string{
			string(ModeDeeplink):      {"{streamUrl}"},
			string(ModeServerCommand): {"{vpath}", "{src}", "{name}", "{out}"},
		},
		ServerCommandEnabled: serverCommandEnabled,
	}
}

// validateGuideActivation A 类模板校验：纯文案、长度上限、note 必填。
func validateGuideActivation(a *ToolActivation) error {
	if len(a.Guide) == 0 {
		return invalidToolField("A 类工具 guide 步骤不能为空")
	}
	if len(a.Guide) > toolMaxGuideItems {
		return invalidToolField("guide 步骤最多 %d 项", toolMaxGuideItems)
	}
	for i, g := range a.Guide {
		if utf8.RuneCountInString(g) > toolMaxGuideItemLen {
			return invalidToolField("guide[%d] 过长（≤%d 字）", i, toolMaxGuideItemLen)
		}
		if strings.ContainsAny(g, "|&<>$`\\") {
			return invalidToolField("guide[%d] 含危险字符", i)
		}
	}
	if len(a.Hotkeys) > toolMaxHotkeyItems {
		return invalidToolField("hotkeys 最多 %d 项", toolMaxHotkeyItems)
	}
	for i, h := range a.Hotkeys {
		if utf8.RuneCountInString(h) > 32 {
			return invalidToolField("hotkeys[%d] 过长（≤32 字）", i)
		}
	}
	if strings.TrimSpace(a.Note) == "" {
		return invalidToolField("A 类工具 note 必填（诚实文案）")
	}
	if utf8.RuneCountInString(a.Note) > toolMaxNoteLen {
		return invalidToolField("note 过长（≤%d 字）", toolMaxNoteLen)
	}
	return nil
}

// deeplinkPlaceholderRe B 类 urlTemplate：整串 {streamUrl} 占位符白名单。
var deeplinkPlaceholderRe = regexp.MustCompile(`^\{streamUrl\}$`)

// collectPlaceholders 从模板中收集 {xxx} 占位符（exec 校验用）。
func collectPlaceholders(s string) []string {
	var out []string
	for {
		start := strings.Index(s, "{")
		if start < 0 {
			break
		}
		end := strings.Index(s[start:], "}")
		if end < 0 {
			break
		}
		out = append(out, s[start:start+end+1])
		s = s[start+end+1:]
	}
	return out
}

// validateDeeplinkURLTemplate B 类模板校验：仅允许整串 {streamUrl}；
// 禁其他插值、危险字符、换行、..、绝对路径。
func validateDeeplinkURLTemplate(tpl string) error {
	tpl = strings.TrimSpace(tpl)
	if tpl == "" {
		return invalidToolField("B 类工具 urlTemplate 必填")
	}
	if utf8.RuneCountInString(tpl) > toolMaxURLTemplate {
		return invalidToolField("urlTemplate 过长（≤%d 字）", toolMaxURLTemplate)
	}
	if strings.Contains(tpl, "..") {
		return invalidToolField("urlTemplate 不得含 ..")
	}
	if strings.ContainsAny(tpl, ";|&<>$`\\ \n\r") && !deeplinkPlaceholderRe.MatchString(tpl) {
		return invalidToolField("urlTemplate 含危险字符")
	}
	if !deeplinkPlaceholderRe.MatchString(tpl) {
		return errToolCode(http.StatusBadRequest, "tool_invalid_placeholder",
			"urlTemplate 仅允许整串 {streamUrl} 占位符（当前: %q）", tpl)
	}
	return nil
}

// validateTranscodePresetBounds C 类档位数值上限（参照 quality_profile.go 的
// qualityMaxWidth / qualityMinVideoBps 等口径）：maxWidth/maxHeight ≤3840 且 >0；
// videoBps ∈ [100k, 20M]；audioBps ∈ [16k, 512k]；container 白名单 frag-mp4。
func validateTranscodePresetBounds(p TranscodePreset) error {
	if p.ID == "" {
		return invalidToolField("档位 id 不能为空")
	}
	if p.MaxWidth <= 0 || p.MaxWidth > toolMaxTranscodeW {
		return invalidToolField("档位 %s maxWidth 超界（1..%d）", p.ID, toolMaxTranscodeW)
	}
	if p.MaxHeight <= 0 || p.MaxHeight > toolMaxTranscodeH {
		return invalidToolField("档位 %s maxHeight 超界（1..%d）", p.ID, toolMaxTranscodeH)
	}
	if p.VideoBps < toolMinVideoBps || p.VideoBps > toolMaxVideoBps {
		return invalidToolField("档位 %s videoBps 超界（%d..%d）", p.ID, toolMinVideoBps, toolMaxVideoBps)
	}
	if p.AudioBps < toolMinAudioBps || p.AudioBps > toolMaxAudioBps {
		return invalidToolField("档位 %s audioBps 超界（%d..%d）", p.ID, toolMinAudioBps, toolMaxAudioBps)
	}
	if p.Container != "frag-mp4" {
		return invalidToolField("档位 %s container 仅支持 frag-mp4", p.ID)
	}
	return nil
}

// validateEntryBySchema 统一入口：按条目类型路由到对应校验（创建/更新共用）。
func validateEntryBySchema(t *ToolEntry) error {
	switch t.Type {
	case ToolTypeA:
		return validateGuideActivation(&t.Activation)
	case ToolTypeB:
		return validateDeeplinkURLTemplate(t.Activation.URLTemplate)
	case ToolTypeC:
		if t.Command.PresetID == "" {
			return invalidToolField("C 类工具必须指定转码档位 presetId")
		}
		if strings.ContainsAny(t.Command.PresetID, ";|&<>$`\\") || strings.Contains(t.Command.PresetID, "..") {
			return invalidToolField("presetId 含危险字符")
		}
		return nil
	}
	return invalidToolField("未知工具类型 %q", string(t.Type))
}

// fmtExecRejects exec 参数净化（§5.1 server-command 行）：本版本 exec 永不执行，
// 但校验函数保留，供 schema 单测与未来双闸门启用时复用。
var execShellMetaRe = regexp.MustCompile("[;|&<>$`\n\r()'\"\\\\]")

// validateExecArgv 校验 exec 参数：白名单占位符、禁 shell 元字符、禁 ..、
// 禁绝对/UNC 路径、单条 ≤512B、总 ≤4096B。
func validateExecArgv(argv []string) error {
	var total int
	for i, a := range argv {
		if len(a) > 512 {
			return fmt.Errorf("argv[%d] 过长（≤512 字节）", i)
		}
		total += len(a)
		if total > 4096 {
			return fmt.Errorf("argv 总长超限（≤4096 字节）")
		}
		if execShellMetaRe.MatchString(a) {
			return fmt.Errorf("argv[%d] 含 shell 元字符", i)
		}
		if strings.Contains(a, "..") {
			return fmt.Errorf("argv[%d] 不得含 ..", i)
		}
		if strings.Contains(a, "--") {
			return fmt.Errorf("argv[%d] 不得含 --（防止注入为用户值分隔）", i)
		}
		if strings.HasPrefix(a, "/") || strings.HasPrefix(a, "\\\\") || regexp.MustCompile(`^[A-Za-z]:[\\/]`).MatchString(a) {
			return fmt.Errorf("argv[%d] 不得为绝对/UNC 路径", i)
		}
		for _, ph := range collectPlaceholders(a) {
			switch ph {
			case "{vpath}", "{src}", "{name}", "{out}":
			default:
				return fmt.Errorf("argv[%d] 未知占位符 %s", i, ph)
			}
		}
	}
	return nil
}
