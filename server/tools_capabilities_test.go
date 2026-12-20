package main

import (
	"encoding/json"
	"strings"
	"testing"
)

// ============================================================
//  E02：能力标签 / 拦截 / 标签×类型矩阵 / notApplicableReason
// ============================================================

// TestBlockingCapabilityCatalog 拦截标签集合与目录一致。
func TestBlockingCapabilityCatalog(t *testing.T) {
	want := []Capability{CapOfflineFileProcess, CapNewRuntimeDep, CapNeedsElevation, CapWritesRegistry}
	if len(blockingCapabilities) != len(want) {
		t.Fatalf("拦截标签应有 %d 个，实际 %d", len(want), len(blockingCapabilities))
	}
	for _, c := range want {
		if !blockingCapabilities[c] {
			t.Errorf("%s 应为拦截标签", c)
		}
		if !validCapabilities[c] {
			t.Errorf("%s 应在闭合枚举内", c)
		}
	}
	// 描述性标签不得被误标为拦截。
	for _, c := range []Capability{CapScreenCapture, CapNetworkStream, CapReadOnly, CapNeedsClientApp, CapNeedsAdmin, CapPaidLicense} {
		if blockingCapabilities[c] {
			t.Errorf("%s 不应是拦截标签", c)
		}
	}
}

// TestValidateCapabilities 未知标签 / 拦截标签一律拒绝（tool_invalid_capability）。
func TestValidateCapabilities(t *testing.T) {
	if err := ValidateCapabilities([]Capability{CapNetworkStream, CapReadOnly}); err != nil {
		t.Fatalf("合法标签不应报错: %v", err)
	}
	for _, c := range []Capability{CapOfflineFileProcess, CapNewRuntimeDep, CapNeedsElevation, CapWritesRegistry} {
		err := ValidateCapabilities([]Capability{c})
		te, ok := err.(typedToolError)
		if !ok || te.code != "tool_invalid_capability" {
			t.Fatalf("%s 应被拒为 tool_invalid_capability，实际 %#v", c, err)
		}
		if !strings.Contains(te.msg, string(c)) {
			t.Errorf("错误文案应点名标签 %s：%s", c, te.msg)
		}
	}
	if err := ValidateCapabilities([]Capability{"teleport"}); err == nil {
		t.Fatal("未知标签应被拒")
	}
}

// TestTagsConsistentWithType 标签 × 类型矩阵（§4.4）。
func TestTagsConsistentWithType(t *testing.T) {
	cases := []struct {
		typ  ToolType
		caps []Capability
		want bool
	}{
		{ToolTypeA, []Capability{CapScreenCapture, CapReadOnly}, true},
		{ToolTypeA, []Capability{CapReadOnly}, false},                        // A 必含 screen-capture
		{ToolTypeA, []Capability{CapScreenCapture, CapNetworkStream}, false}, // A 不得带 B 机理
		{ToolTypeB, []Capability{CapNetworkStream, CapReadOnly}, true},
		{ToolTypeB, []Capability{CapReadOnly}, false}, // B 必含 network-stream
		{ToolTypeB, []Capability{CapNetworkStream, CapScreenCapture}, false},
		{ToolTypeC, []Capability{CapReadOnly}, true},
		{ToolTypeC, []Capability{CapScreenCapture}, false}, // C·transcode 不得带 A 机理
		{ToolTypeC, []Capability{CapNetworkStream}, false},
		{ToolTypeC, []Capability{CapReadOnly, CapNeedsElevation}, false}, // 拦截标签
	}
	for i, c := range cases {
		got := tagsConsistentWithType(&ToolEntry{Type: c.typ, Capabilities: c.caps})
		if got != c.want {
			t.Errorf("case %d: type=%s caps=%v got=%v want=%v", i, c.typ, c.caps, got, c.want)
		}
	}
}

// TestReasonForDucklingOnAndroid 小黄鸭对手机端：给出「仅服务端本机屏幕」文案。
func TestReasonForDucklingOnAndroid(t *testing.T) {
	e := ToolEntry{
		Type:         ToolTypeA,
		Clients:      []ClientScope{ScopeServerLocalPC},
		Capabilities: []Capability{CapScreenCapture, CapReadOnly},
	}
	got := ReasonFor(&e, ClientAndroidTool, false)
	if !strings.Contains(got, "服务端本机屏幕") || !strings.Contains(got, "手机") {
		t.Fatalf("小黄鸭对 Android 的文案不对: %q", got)
	}
	// 非本机 PC 请求：同样不适用，给出本机限定文案。
	if got := ReasonFor(&e, ClientAnyPCTool, false); !strings.Contains(got, "服务端本机") {
		t.Fatalf("非本机请求文案不对: %q", got)
	}
	// 本机 PC：适用（ReasonFor 只对适用端返回提示性文案或空串，永不返回 excluded 的类型文案）。
	e.Capabilities = []Capability{CapScreenCapture, CapReadOnly}
	if got := ReasonFor(&e, ClientAnyPCTool, true); got != "" {
		t.Fatalf("本机 PC 适用时 ReasonFor 应为空串（无提示标签），实际 %q", got)
	}
}

// TestReasonForPlayerForPCOnly B 类仅 PC → 手机端解释。
func TestReasonForPlayerForPCOnly(t *testing.T) {
	e := ToolEntry{
		Type:         ToolTypeB,
		Clients:      []ClientScope{ScopeAnyPC},
		Capabilities: []Capability{CapNetworkStream, CapNeedsClientApp},
	}
	got := ReasonFor(&e, ClientAndroidTool, false)
	if !strings.Contains(got, "PC") {
		t.Fatalf("PC-only 播放器对手机应给出 PC 限定文案: %q", got)
	}
	// 跨端播放器对 Android 适用。
	both := ToolEntry{Type: ToolTypeB, Clients: []ClientScope{ScopeAnyPC, ScopeAndroid}, Capabilities: []Capability{CapNetworkStream}}
	if !clientApplies(&both, ClientAndroidTool, false) {
		t.Fatal("clients 含 android 应在手机端适用")
	}
}

// TestReasonForPaidLicense 付费授权提示。
func TestReasonForPaidLicense(t *testing.T) {
	// 适用端（PC）：paid-license 是「适用但需提示」，原因文案为付费授权提示。
	pc := ToolEntry{
		Type:         ToolTypeC,
		Clients:      []ClientScope{ScopeAnyPC},
		Capabilities: []Capability{CapReadOnly, CapPaidLicense},
	}
	if got := ReasonFor(&pc, ClientAnyPCTool, false); !strings.Contains(got, "付费") {
		t.Fatalf("paid-license 应给出付费提示: %q", got)
	}
	// 不适用端（clients 不覆盖的 Android）且没有更具体的类型文案 → 通用文案。
	if got := ReasonFor(&pc, ClientAndroidTool, false); !strings.Contains(got, "不适用") {
		t.Fatalf("C 类对 Android 应给通用不适用文案: %q", got)
	}
	// A 类 + paid-license 对手机：先给类型机理文案（主因优先）。
	a := ToolEntry{Type: ToolTypeA, Clients: []ClientScope{ScopeServerLocalPC},
		Capabilities: []Capability{CapScreenCapture, CapPaidLicense}}
	if got := ReasonFor(&a, ClientAndroidTool, false); !strings.Contains(got, "本机屏幕") {
		t.Fatalf("主因应优先于 paid-license 提示: %q", got)
	}
}

// TestAvailableFiltersAndExcluded available 的闸门与 excluded 文案。
func TestAvailableFiltersAndExcluded(t *testing.T) {
	s := newToolsTestServer(t)

	// PC 本机：小黄鸭 + 流畅档都出现，mpv 停用不出现。
	tools, excluded := s.tools.Available(ClientAnyPCTool, true, false)
	ids := map[string]PublicTool{}
	for _, p := range tools {
		ids[p.ID] = p
	}
	if _, ok := ids["duckling-ls"]; !ok {
		t.Fatalf("本机 PC 应见小黄鸭，实际 %v", keys(ids))
	}
	if _, ok := ids["mobile-smooth"]; ok {
		t.Fatal("C 类 clients=android，PC 端不应出现")
	}
	if _, ok := ids["mpv"]; ok {
		t.Fatal("停用条目不应出现")
	}
	// 手机端：小黄鸭进 excluded 并带文案；流畅档出现。
	tools, excluded = s.tools.Available(ClientAndroidTool, false, false)
	var duck *PublicTool
	for i := range excluded {
		if excluded[i].ID == "duckling-ls" {
			duck = &excluded[i]
		}
	}
	if duck == nil {
		t.Fatalf("手机端小黄鸭应进 excluded，实际 excluded=%v", excluded)
	}
	if !strings.Contains(duck.NotApplicableReason, "本机屏幕") {
		t.Fatalf("excluded 文案不对: %q", duck.NotApplicableReason)
	}
	var smooth *PublicTool
	for i := range tools {
		if tools[i].ID == "mobile-smooth" {
			smooth = &tools[i]
		}
	}
	if smooth == nil {
		t.Fatal("手机端应见手机流畅播放")
	}
	// C 类脱敏：不下发原始终端细节，档位来自 ProfileRegistry。
	if smooth.Activation.URLTemplate != "" {
		t.Fatalf("C 类不应下发 urlTemplate: %q", smooth.Activation.URLTemplate)
	}
	if len(smooth.Transcode) != 1 || smooth.Transcode[0].ID != mobileLiteProfileID {
		t.Fatalf("C 类应带档位视图: %+v", smooth.Transcode)
	}
	if smooth.Transcode[0].MaxWidth != 1280 || smooth.Transcode[0].Container != "frag-mp4" {
		t.Fatalf("档位应复用 ProfileRegistry 数值: %+v", smooth.Transcode[0])
	}
}

func keys(m map[string]PublicTool) []string {
	var out []string
	for k := range m {
		out = append(out, k)
	}
	return out
}

// TestAvailableHidesBlockingAndAdminOnly 拦截标签与 admin-only 条目不进普通用户列表。
func TestAvailableHidesBlockingAndAdminOnly(t *testing.T) {
	r := LoadTools(t.TempDir())
	// 手工写入一条带 admin 可见性的条目 + 一条（绕过校验）带拦截标签的条目。
	r.mu.Lock()
	r.tools = append(r.tools,
		ToolEntry{ID: "admin-only", Name: "内部工具", Type: ToolTypeB, Enabled: true, UserUsable: true,
			Visibility: "admin", Clients: []ClientScope{ScopeAnyPC},
			Activation:   ToolActivation{Mode: ModeDeeplink, URLTemplate: "{streamUrl}"},
			Capabilities: []Capability{CapNetworkStream}, Revision: 1},
		ToolEntry{ID: "elevated", Name: "提权工具", Type: ToolTypeB, Enabled: true, UserUsable: true,
			Visibility: "all", Clients: []ClientScope{ScopeAnyPC},
			Activation:   ToolActivation{Mode: ModeDeeplink, URLTemplate: "{streamUrl}"},
			Capabilities: []Capability{CapNetworkStream, CapNeedsElevation}, Revision: 1},
	)
	r.mu.Unlock()

	for _, isAdmin := range []bool{false, true} {
		tools, excluded := r.Available(ClientAnyPCTool, true, isAdmin)
		for _, p := range tools {
			if p.ID == "elevated" {
				t.Fatalf("isAdmin=%v：拦截标签条目不得出现", isAdmin)
			}
			if p.ID == "admin-only" && !isAdmin {
				t.Fatal("普通用户不应见 admin-only 条目")
			}
		}
		for _, p := range excluded {
			if p.ID == "elevated" {
				t.Fatalf("isAdmin=%v：拦截标签条目也不得进 excluded", isAdmin)
			}
		}
		if isAdmin {
			var found bool
			for _, p := range tools {
				found = found || p.ID == "admin-only"
			}
			if !found {
				t.Fatal("admin 应见 admin-only 条目")
			}
		}
	}
}

// TestNormalizeToolClient 客户端参数归一。
func TestNormalizeToolClient(t *testing.T) {
	cases := map[string]ToolClient{
		"android": ClientAndroidTool, "Phone": ClientAndroidTool, "MOBILE": ClientAndroidTool,
		"pc": ClientAnyPCTool, "any-pc": ClientAnyPCTool, "": ClientAnyPCTool, "weird": ClientAnyPCTool,
	}
	for in, want := range cases {
		if got := normalizeToolClient(in); got != want {
			t.Errorf("normalizeToolClient(%q)=%q want %q", in, got, want)
		}
	}
}

// TestCapabilityJSONContract 能力标签在 JSON 里是小写连字符串（前端枚举同口径）。
func TestCapabilityJSONContract(t *testing.T) {
	raw, err := json.Marshal(CapabilityInfo{Value: CapNeedsElevation, Label: "需系统提权", Blocking: true})
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(raw), `"value":"needs-elevation"`) {
		t.Fatalf("能力标签 JSON 口径不对: %s", raw)
	}
}
