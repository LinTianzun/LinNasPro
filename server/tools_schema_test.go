package main

import (
	"encoding/json"
	"strings"
	"testing"
)

// ============================================================
//  E03：类型化 schema（四种激活模式）+ 统一校验
// ============================================================

// ptr 取址助手（内联字面量不能直接 &）。
func ptr[T any](v T) *T { return &v }

// TestBuildActivationSchemasFourModes 四种模式各自有字段契约，且 key 不重复。
func TestBuildActivationSchemasFourModes(t *testing.T) {
	schemas := buildActivationSchemas()
	if len(schemas) != 4 {
		t.Fatalf("应有 4 种激活模式，实际 %d", len(schemas))
	}
	want := map[ActivationMode][]string{
		ModeGuide:         {"guide", "hotkeys", "popout", "note"},
		ModeDeeplink:      {"urlTemplate", "note"},
		ModeTranscode:     {"presetId", "note"},
		ModeServerCommand: {"binaryKey", "argv", "timeoutMs"},
	}
	seen := map[ActivationMode]bool{}
	for _, s := range schemas {
		keys, ok := want[s.Mode]
		if !ok {
			t.Fatalf("未知模式 %q", s.Mode)
		}
		seen[s.Mode] = true
		var got []string
		fieldKeys := map[string]bool{}
		for _, f := range s.Fields {
			if fieldKeys[f.Key] {
				t.Fatalf("%s 模式字段重复: %s", s.Mode, f.Key)
			}
			fieldKeys[f.Key] = true
			got = append(got, f.Key)
			if f.Label == "" || f.Kind == "" {
				t.Fatalf("%s.%s 缺 label/kind", s.Mode, f.Key)
			}
			switch f.Kind {
			case "text", "textarea", "int", "bool", "string-array", "enum", "preset-list":
			default:
				t.Fatalf("%s.%s 的 kind 非法: %q", s.Mode, f.Key, f.Kind)
			}
		}
		if strings.Join(got, ",") != strings.Join(keys, ",") {
			t.Fatalf("%s 字段顺序不符：got %v want %v", s.Mode, got, keys)
		}
	}
	for mode := range want {
		if !seen[mode] {
			t.Fatalf("缺模式 %q 的 schema", mode)
		}
	}

	// B 类占位符契约：整串 {streamUrl}。
	for _, s := range schemas {
		if s.Mode != ModeDeeplink {
			continue
		}
		for _, f := range s.Fields {
			if f.Key == "urlTemplate" && f.Pattern != `^\{streamUrl\}$` {
				t.Fatalf("urlTemplate 的 pattern 应为整串占位符，实际 %q", f.Pattern)
			}
		}
	}
	// server-command 的超时上限来自常量。
	for _, s := range schemas {
		if s.Mode != ModeServerCommand {
			continue
		}
		for _, f := range s.Fields {
			if f.Key == "timeoutMs" && (f.Max == nil || *f.Max != toolExecTimeoutMaxMs) {
				t.Fatalf("timeoutMs 上限应为 %d，实际 %v", toolExecTimeoutMaxMs, f.Max)
			}
		}
	}
}

// TestBuildToolsSchemaResponse 组装响应：schema + 能力目录 + 风险级别 + 占位符白名单。
func TestBuildToolsSchemaResponse(t *testing.T) {
	resp := buildToolsSchemaResponse()
	if len(resp.Schemas) != 4 {
		t.Fatalf("schemas 应为 4 项，实际 %d", len(resp.Schemas))
	}
	if len(resp.Capabilities) != len(validCapabilities) {
		t.Fatalf("能力目录应有 %d 项，实际 %d", len(validCapabilities), len(resp.Capabilities))
	}
	blocking := 0
	for _, c := range resp.Capabilities {
		if !validCapabilities[c.Value] {
			t.Fatalf("能力目录含非法标签 %q", c.Value)
		}
		if c.Blocking {
			blocking++
			if !blockingCapabilities[c.Value] {
				t.Fatalf("%q 标为 blocking 但不在拦截集合里", c.Value)
			}
		}
		if c.Label == "" {
			t.Fatalf("%q 缺中文标签", c.Value)
		}
	}
	if blocking != len(blockingCapabilities) {
		t.Fatalf("blocking 目录项 %d，拦截集合 %d", blocking, len(blockingCapabilities))
	}
	if len(resp.RiskLevels) != 3 {
		t.Fatalf("风险级别应有 3 档，实际 %v", resp.RiskLevels)
	}
	if got := resp.Placeholders[string(ModeDeeplink)]; len(got) != 1 || got[0] != "{streamUrl}" {
		t.Fatalf("B 类占位符白名单应只有 {streamUrl}，实际 %v", got)
	}
	if got := resp.Placeholders[string(ModeServerCommand)]; len(got) != 4 {
		t.Fatalf("exec 占位符白名单应有 4 项，实际 %v", got)
	}
	// JSON 键名与前端契约一致。
	raw, err := json.Marshal(resp)
	if err != nil {
		t.Fatal(err)
	}
	for _, key := range []string{`"schemas"`, `"capabilities"`, `"riskLevels"`, `"placeholders"`, `"maxLen"`, `"blocking"`} {
		if !strings.Contains(string(raw), key) {
			t.Fatalf("schema 响应缺键 %s：%s", key, string(raw))
		}
	}
	// 可选的 min/max 为 nil 时不下发（omitempty）。
	if strings.Contains(string(raw), `"min":null`) {
		t.Fatal("nil 的 min 不应序列化成 null")
	}
}

// TestValidateEntryBySchemaGuide A 类 guide 校验：空、超长、危险字符、note 必填。
func TestValidateEntryBySchemaGuide(t *testing.T) {
	ok := ToolEntry{Type: ToolTypeA, Activation: ToolActivation{
		Mode: ModeGuide, Guide: []string{"点击独立窗口", "切换工具后按热键"}, Note: "仅本机屏幕",
	}}
	if err := validateEntryBySchema(&ok); err != nil {
		t.Fatalf("合法 guide 应通过: %v", err)
	}

	cases := []struct {
		name string
		mut  func(*ToolActivation)
		want string
	}{
		{"空 steps", func(a *ToolActivation) { a.Guide = nil }, "不能为空"},
		{"过多步骤", func(a *ToolActivation) { a.Guide = make([]string, toolMaxGuideItems+1) }, "最多"},
		{"单步过长", func(a *ToolActivation) { a.Guide = []string{strings.Repeat("长", toolMaxGuideItemLen+1)} }, "过长"},
		{"危险字符", func(a *ToolActivation) { a.Guide = []string{"a|b"} }, "危险字符"},
		{"热键过多", func(a *ToolActivation) { a.Hotkeys = make([]string, toolMaxHotkeyItems+1) }, "最多"},
		{"热键过长", func(a *ToolActivation) { a.Hotkeys = []string{strings.Repeat("k", 33)} }, "过长"},
		{"note 缺失", func(a *ToolActivation) { a.Note = "  " }, "note 必填"},
		{"note 过长", func(a *ToolActivation) { a.Note = strings.Repeat("n", toolMaxNoteLen+1) }, "note 过长"},
	}
	for _, c := range cases {
		e := ok
		e.Activation.Guide = append([]string(nil), ok.Activation.Guide...)
		e.Activation.Hotkeys = nil
		c.mut(&e.Activation)
		err := validateEntryBySchema(&e)
		if err == nil {
			t.Fatalf("%s 应校验失败", c.name)
		}
		if !strings.Contains(err.Error(), c.want) {
			t.Fatalf("%s 错误文案应含 %q，实际 %v", c.name, c.want, err)
		}
	}
}

// TestValidateEntryBySchemaDeeplink 占位符白名单、exec 危险字符、长度上限。
func TestValidateEntryBySchemaDeeplink(t *testing.T) {
	mk := func(tpl string) ToolEntry {
		return ToolEntry{Type: ToolTypeB, Activation: ToolActivation{Mode: ModeDeeplink, URLTemplate: tpl, Note: "短时效"}}
	}
	if err := validateEntryBySchema(ptr(mk("{streamUrl}"))); err != nil {
		t.Fatalf("整串 {streamUrl} 应通过: %v", err)
	}
	cases := []struct {
		tpl  string
		code string
		want string
	}{
		{"", "", "必填"},
		{"{streamUrl}{vpath}", "tool_invalid_placeholder", "{streamUrl}"},
		{"vlc://{streamUrl}", "tool_invalid_placeholder", "{streamUrl}"},
		{"{streamUrl} --fullscreen", "", "危险字符"},
		{"{streamUrl}..", "", "不得含 .."},
		{strings.Repeat("a", toolMaxURLTemplate+1), "", "过长"},
	}
	for _, c := range cases {
		err := validateEntryBySchema(ptr(mk(c.tpl)))
		if err == nil {
			t.Fatalf("urlTemplate %q 应被拒", c.tpl)
		}
		if c.code != "" {
			te, ok := err.(typedToolError)
			if !ok || te.code != c.code {
				t.Fatalf("urlTemplate %q 应返回 %s，实际 %#v", c.tpl, c.code, err)
			}
		}
		if c.want != "" && !strings.Contains(err.Error(), c.want) {
			t.Fatalf("urlTemplate %q 错误文案应含 %q，实际 %v", c.tpl, c.want, err)
		}
	}
	// 占位符白名单是「整串」而不是「含子串」：前缀不属于 B 类。
	if err := validateDeeplinkURLTemplate("mpv://{streamUrl}"); err == nil {
		t.Fatal("非白名单前缀应被拒")
	}
}

// TestValidateEntryBySchemaTranscode C 类档位：必填 + 危险字符。
func TestValidateEntryBySchemaTranscode(t *testing.T) {
	mk := func(preset string) ToolEntry {
		return ToolEntry{Type: ToolTypeC, Activation: ToolActivation{Mode: ModeTranscode},
			Command: ToolCommand{PresetID: preset}}
	}
	if err := validateEntryBySchema(ptr(mk(mobileLiteProfileID))); err != nil {
		t.Fatalf("合法档位应通过: %v", err)
	}
	for _, bad := range []string{"", "../etc/passwd", "mobile;rm", "a|b", "x$y"} {
		if err := validateEntryBySchema(ptr(mk(bad))); err == nil {
			t.Fatalf("档位 %q 应被拒", bad)
		}
	}
	// 未知类型。
	if err := validateEntryBySchema(&ToolEntry{Type: "Z"}); err == nil {
		t.Fatal("未知类型应被拒")
	}
}

// TestValidateTranscodePresetBounds 档位数值上限 + container 白名单。
func TestValidateTranscodePresetBounds(t *testing.T) {
	good := TranscodePreset{ID: "p", MaxWidth: 1280, MaxHeight: 720, VideoBps: 1_500_000, AudioBps: 160_000, Container: "frag-mp4"}
	if err := validateTranscodePresetBounds(good); err != nil {
		t.Fatalf("合法档位应通过: %v", err)
	}
	cases := []struct {
		name string
		mut  func(*TranscodePreset)
		want string
	}{
		{"空 id", func(p *TranscodePreset) { p.ID = "" }, "id"},
		{"宽超界", func(p *TranscodePreset) { p.MaxWidth = toolMaxTranscodeW + 1 }, "maxWidth"},
		{"宽非正", func(p *TranscodePreset) { p.MaxWidth = 0 }, "maxWidth"},
		{"高超界", func(p *TranscodePreset) { p.MaxHeight = toolMaxTranscodeH + 1 }, "maxHeight"},
		{"码率过高", func(p *TranscodePreset) { p.VideoBps = toolMaxVideoBps + 1 }, "videoBps"},
		{"码率过低", func(p *TranscodePreset) { p.VideoBps = toolMinVideoBps - 1 }, "videoBps"},
		{"音码过高", func(p *TranscodePreset) { p.AudioBps = toolMaxAudioBps + 1 }, "audioBps"},
		{"音码过低", func(p *TranscodePreset) { p.AudioBps = toolMinAudioBps - 1 }, "audioBps"},
		{"容器非法", func(p *TranscodePreset) { p.Container = "mkv" }, "frag-mp4"},
		{"容器为空", func(p *TranscodePreset) { p.Container = "" }, "frag-mp4"},
	}
	for _, c := range cases {
		p := good
		c.mut(&p)
		err := validateTranscodePresetBounds(p)
		if err == nil {
			t.Fatalf("%s 应校验失败", c.name)
		}
		if !strings.Contains(err.Error(), c.want) {
			t.Fatalf("%s 错误文案应含 %q，实际 %v", c.name, c.want, err)
		}
	}
	// 现有的 mobile-lite / mobile-data 档位都在上限内（复用不越界）。
	r := newQualityTestServer(t)
	for _, prof := range []string{mobileLiteProfileID, mobileDataProfileID} {
		qp, err := r.profiles.Resolve(prof)
		if err != nil {
			t.Fatalf("画质档位 %s 应存在: %v", prof, err)
		}
		e := TranscodePreset{
			ID: qp.ID, Label: qp.Label,
			MaxWidth: qp.Clarity.MaxWidth, MaxHeight: qp.Clarity.MaxHeight,
			VideoBps: qp.Clarity.VideoBps, AudioBps: qp.Clarity.AudioBps,
			Container: qp.Clarity.Container,
		}
		if e.Container == "" {
			e.Container = "frag-mp4"
		}
		if err := validateTranscodePresetBounds(e); err != nil {
			t.Fatalf("现有档位 %s 应满足工具域上限: %v", prof, err)
		}
	}
}

// TestValidateExecArgv exec 参数净化（本版本不执行，但契约必须挡住危险形态）。
func TestValidateExecArgv(t *testing.T) {
	if err := validateExecArgv([]string{"-i", "{src}", "-o", "{out}"}); err != nil {
		t.Fatalf("合法 argv 应通过: %v", err)
	}
	bad := [][]string{
		{"-i", "{src}; rm -rf /"},
		{"-i", "{src}", "--", "-o"},
		{"../{src}"},
		{"/etc/passwd"},
		{"C:\\Windows\\system32\\cmd.exe"},
		{"-i", "{unknown}"},
		{"-i", "$(whoami)"},
		{strings.Repeat("a", 600)},
	}
	for _, argv := range bad {
		if err := validateExecArgv(argv); err == nil {
			t.Fatalf("argv %v 应被拒", argv)
		}
	}
	// 总长上限。
	many := make([]string, 20)
	for i := range many {
		many[i] = strings.Repeat("x", 400)
	}
	if err := validateExecArgv(many); err == nil {
		t.Fatal("argv 总长超限应被拒")
	}
}

// TestCollectPlaceholders 占位符收集（exec 校验依赖）。
func TestCollectPlaceholders(t *testing.T) {
	got := collectPlaceholders("{vpath}/x/{name}")
	if len(got) != 2 || got[0] != "{vpath}" || got[1] != "{name}" {
		t.Fatalf("占位符收集不对: %v", got)
	}
	if got := collectPlaceholders("no-braces"); len(got) != 0 {
		t.Fatalf("无占位符应返回空: %v", got)
	}
	if got := collectPlaceholders("{unclosed"); len(got) != 0 {
		t.Fatalf("未闭合花括号应返回空: %v", got)
	}
}
