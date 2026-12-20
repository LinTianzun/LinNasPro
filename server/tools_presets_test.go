package main

import (
	"encoding/json"
	"strings"
	"testing"
)

// ============================================================
//  E02：内嵌预设库 tool-presets.json（加载 + 校验 + 禁项）
// ============================================================

// TestLoadEmbeddedPresetsRoundTrip 内嵌预设加载往返：六条预设、中文文案、版本号。
func TestLoadEmbeddedPresetsRoundTrip(t *testing.T) {
	pf, err := loadEmbeddedPresets()
	if err != nil {
		t.Fatalf("内嵌预设库加载失败: %v", err)
	}
	if pf.PresetVersion != 1 {
		t.Fatalf("presetVersion 应为 1，实际 %d", pf.PresetVersion)
	}
	if pf.MinAppVersion == "" {
		t.Fatal("minAppVersion 不应为空")
	}
	if len(pf.Presets) != 6 {
		t.Fatalf("预设库应有 6 条，实际 %d", len(pf.Presets))
	}

	byID := map[string]ToolPreset{}
	for _, p := range pf.Presets {
		byID[p.ID] = p
	}
	want := []string{"preset-duckling-ls", "preset-mobile-smooth", "preset-mpv", "preset-potplayer", "preset-vlc", "preset-magpie"}
	for _, id := range want {
		if _, ok := byID[id]; !ok {
			t.Fatalf("缺预设 %s（实际 %v）", id, presetIDs(pf))
		}
	}

	// 小黄鸭：A·guide·popout·Alt+Z·种子启用。
	duck := byID["preset-duckling-ls"]
	if duck.Type != ToolTypeA || duck.ActivationTemplate.Mode != ModeGuide || !duck.ActivationTemplate.Popout {
		t.Fatalf("小黄鸭应 A·guide·popout：%+v", duck.ActivationTemplate)
	}
	if len(duck.ActivationTemplate.Hotkeys) == 0 || duck.ActivationTemplate.Hotkeys[0] != "Alt+Z" {
		t.Fatalf("小黄鸭热键首项应为 Alt+Z：%v", duck.ActivationTemplate.Hotkeys)
	}
	if !duck.BuiltinEnabled {
		t.Fatal("小黄鸭 builtinEnabled 应为 true")
	}
	if !strings.Contains(duck.Name, "小黄鸭") || !strings.Contains(duck.Name, "Lossless Scaling") {
		t.Fatalf("小黄鸭名称不对: %q", duck.Name)
	}

	// 手机流畅播放：C·transcode + 现有档位 id + 种子启用。
	smooth := byID["preset-mobile-smooth"]
	if smooth.Type != ToolTypeC || smooth.ActivationTemplate.Mode != ModeTranscode {
		t.Fatalf("手机流畅播放应 C·transcode：%+v", smooth.ActivationTemplate)
	}
	if smooth.TranscodePresetID != mobileLiteProfileID {
		t.Fatalf("手机流畅播放应复用 %s 档位，实际 %q", mobileLiteProfileID, smooth.TranscodePresetID)
	}
	if !smooth.BuiltinEnabled {
		t.Fatal("手机流畅播放 builtinEnabled 应为 true")
	}

	// 三个播放器：B·deeplink，只有 mpv 预置写入（停用）。
	for _, id := range []string{"preset-mpv", "preset-potplayer", "preset-vlc"} {
		p := byID[id]
		if p.Type != ToolTypeB || p.ActivationTemplate.Mode != ModeDeeplink {
			t.Fatalf("%s 应 B·deeplink：%+v", id, p.ActivationTemplate)
		}
		if p.ActivationTemplate.URLTemplate != "{streamUrl}" {
			t.Fatalf("%s urlTemplate 应只有 {streamUrl}：%q", id, p.ActivationTemplate.URLTemplate)
		}
	}
	if byID["preset-mpv"].BuiltinEnabled {
		t.Fatal("mpv 预设 builtinEnabled 应为 false（写入但停用）")
	}
	if byID["preset-potplayer"].BuiltinEnabled || byID["preset-vlc"].BuiltinEnabled {
		t.Fatal("PotPlayer/VLC 不应在首次启动自动写入")
	}

	// Magpie：A·guide，不自动写入。
	mag := byID["preset-magpie"]
	if mag.Type != ToolTypeA || mag.ActivationTemplate.Mode != ModeGuide || mag.BuiltinEnabled {
		t.Fatalf("Magpie 应 A·guide 且不自动启用：%+v", mag)
	}

	// 中文文案是 UTF-8 且非空。
	for _, p := range pf.Presets {
		if p.Name == "" || p.DefaultNote == "" {
			t.Fatalf("%s 缺 name/defaultNote", p.ID)
		}
		if p.RiskLevel != RiskLow && p.RiskLevel != RiskMedium && p.RiskLevel != RiskHigh {
			t.Fatalf("%s 的 riskLevel 非法: %q", p.ID, p.RiskLevel)
		}
		if !strings.Contains(p.Name, "·") && p.Name == asciiOnly(p.Name) {
			t.Fatalf("%s 名称疑似非中文: %q", p.ID, p.Name)
		}
	}
}

func asciiOnly(s string) string {
	var b strings.Builder
	for _, r := range s {
		if r < 128 {
			b.WriteRune(r)
		}
	}
	return b.String()
}

func presetIDs(pf PresetFile) []string {
	var out []string
	for _, p := range pf.Presets {
		out = append(out, p.ID)
	}
	return out
}

// TestPresetFileRejectsExec 预设库禁 exec 后端 / server-command 模式。
func TestPresetFileRejectsExec(t *testing.T) {
	base, err := loadEmbeddedPresets()
	if err != nil {
		t.Fatal(err)
	}
	mut := func(fn func(*PresetFile)) PresetFile {
		pf := base
		pf.Presets = append([]ToolPreset(nil), base.Presets...)
		fn(&pf)
		return pf
	}
	cases := []struct {
		name string
		pf   PresetFile
		want string
	}{
		{"server-command 模式", mut(func(pf *PresetFile) {
			pf.Presets[0].ActivationTemplate.Mode = ModeServerCommand
		}), "server-command"},
		{"类型非法", mut(func(pf *PresetFile) {
			pf.Presets[0].Type = "D"
		}), "类型非法"},
		{"id 重复", mut(func(pf *PresetFile) {
			pf.Presets[1].ID = pf.Presets[0].ID
		}), "重复"},
		{"空预设", PresetFile{Presets: nil}, "为空"},
	}
	for _, c := range cases {
		err := validatePresetFile(&c.pf)
		if err == nil {
			t.Fatalf("%s 应校验失败", c.name)
		}
		if !strings.Contains(err.Error(), c.want) {
			t.Fatalf("%s 错误文案应含 %q，实际 %v", c.name, c.want, err)
		}
	}

	// 预设结构本身没有 exec 字段：JSON 里带 binaryKey/argv/backend 不会被解析成可执行后端。
	var probe ToolPreset
	raw := `{"id":"x","type":"B","activationTemplate":{"mode":"deeplink","urlTemplate":"{streamUrl}"},
	  "command":{"backend":"exec","binaryKey":"cmd.exe","argv":["/c"]}}`
	if err := json.Unmarshal([]byte(raw), &probe); err != nil {
		t.Fatalf("未知字段应被忽略而非报错: %v", err)
	}
	if probe.ActivationTemplate.Mode != ModeDeeplink {
		t.Fatalf("预设不应被命令字段改写模式: %+v", probe.ActivationTemplate)
	}
}

// TestPresetFileRejectsBlockingCapabilities 预设库禁拦截标签（四种都拒）。
func TestPresetFileRejectsBlockingCapabilities(t *testing.T) {
	base, err := loadEmbeddedPresets()
	if err != nil {
		t.Fatal(err)
	}
	for _, cap := range []Capability{CapOfflineFileProcess, CapNewRuntimeDep, CapNeedsElevation, CapWritesRegistry} {
		pf := base
		pf.Presets = append([]ToolPreset(nil), base.Presets...)
		// 挑 B 类（network-stream 必含），追加拦截标签。
		for i := range pf.Presets {
			if pf.Presets[i].Type == ToolTypeB {
				pf.Presets[i].Capabilities = append(append([]Capability(nil), pf.Presets[i].Capabilities...), cap)
				break
			}
		}
		err := validatePresetFile(&pf)
		if err == nil {
			t.Fatalf("拦截标签 %s 应让预设库校验失败", cap)
		}
		if !strings.Contains(err.Error(), "拦截") {
			t.Fatalf("拦截标签 %s 错误文案不对: %v", cap, err)
		}
	}
	// 未知标签也拒。
	pf := base
	pf.Presets = append([]ToolPreset(nil), base.Presets...)
	pf.Presets[0].Capabilities = []Capability{CapScreenCapture, "teleport"}
	if err := validatePresetFile(&pf); err == nil {
		t.Fatal("未知能力标签应让预设库校验失败")
	}
}

// TestPresetFilePlaceholderWhitelist B 类 urlTemplate 只允许 {streamUrl}。
func TestPresetFilePlaceholderWhitelist(t *testing.T) {
	base, err := loadEmbeddedPresets()
	if err != nil {
		t.Fatal(err)
	}
	bad := []string{
		"vlc://{streamUrl}",
		"{streamUrl}{vpath}",
		"{streamUrl} --no-video",
		"potplayer://{stream}",
		"{streamUrl}; rm -rf /",
		"../{streamUrl}",
		"",
	}
	for _, tpl := range bad {
		pf := base
		pf.Presets = append([]ToolPreset(nil), base.Presets...)
		pf.Presets[2].ActivationTemplate.URLTemplate = tpl
		if err := validatePresetFile(&pf); err == nil {
			t.Fatalf("urlTemplate %q 应被拒", tpl)
		}
	}
	// 恰好 {streamUrl} 通过（内嵌库本身已经覆盖，这里做显式回归）。
	if err := validateDeeplinkURLTemplate("{streamUrl}"); err != nil {
		t.Fatalf("整串 {streamUrl} 应合法: %v", err)
	}
}

// TestPresetCRequiresTranscodeModeAndKnownProfile C 类必须 transcode、禁自带档位、只引用现有档位。
func TestPresetCRequiresTranscodeModeAndKnownProfile(t *testing.T) {
	base, err := loadEmbeddedPresets()
	if err != nil {
		t.Fatal(err)
	}
	clone := func(fn func(pf *PresetFile, c *ToolPreset)) PresetFile {
		pf := base
		pf.Presets = append([]ToolPreset(nil), base.Presets...)
		for i := range pf.Presets {
			if pf.Presets[i].Type == ToolTypeC {
				fn(&pf, &pf.Presets[i])
				break
			}
		}
		return pf
	}
	cases := []struct {
		name string
		pf   PresetFile
		want string
	}{
		{"非 transcode 模式", clone(func(_ *PresetFile, c *ToolPreset) { c.ActivationTemplate.Mode = ModeGuide }), "必须 transcode"},
		{"自带档位", clone(func(_ *PresetFile, c *ToolPreset) {
			c.TranscodePresets = []TranscodePreset{{ID: "x", MaxWidth: 1280, MaxHeight: 720, VideoBps: 1_000_000, AudioBps: 128_000, Container: "frag-mp4"}}
		}), "禁止"},
		{"缺档位", clone(func(_ *PresetFile, c *ToolPreset) { c.TranscodePresetID = "" }), "缺 transcodePresetId"},
		{"未知档位", clone(func(_ *PresetFile, c *ToolPreset) { c.TranscodePresetID = "turbo-8k" }), "不在允许的现有画质档位"},
	}
	for _, c := range cases {
		err := validatePresetFile(&c.pf)
		if err == nil {
			t.Fatalf("%s 应校验失败", c.name)
		}
		if !strings.Contains(err.Error(), c.want) {
			t.Fatalf("%s 错误文案应含 %q，实际 %v", c.name, c.want, err)
		}
	}
	// 换成 mobile-data 也应合法（两个现有档位都允许）。
	ok := clone(func(_ *PresetFile, c *ToolPreset) { c.TranscodePresetID = mobileDataProfileID })
	if err := validatePresetFile(&ok); err != nil {
		t.Fatalf("mobile-data 档位应合法: %v", err)
	}
}

// TestPresetFileRejectsTypeModeMismatch A/B 类的模式必须与类型一致。
func TestPresetFileRejectsTypeModeMismatch(t *testing.T) {
	base, err := loadEmbeddedPresets()
	if err != nil {
		t.Fatal(err)
	}
	pf := base
	pf.Presets = append([]ToolPreset(nil), base.Presets...)
	pf.Presets[0].ActivationTemplate.Mode = ModeDeeplink // A 类改成 deeplink
	if err := validatePresetFile(&pf); err == nil || !strings.Contains(err.Error(), "必须 guide") {
		t.Fatalf("A 类非 guide 应被拒: %v", err)
	}
}
