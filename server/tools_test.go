package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// ============================================================
//  E01：ToolRegistry / tools.json / 种子生成 / 票据
// ============================================================

// newToolsTestServer 与 quality 测试同款搭法：临时 DataDir 上的完整 Server。
func newToolsTestServer(t *testing.T) *Server {
	t.Helper()
	dir := t.TempDir()
	s := NewServer(&Config{DataDir: dir})
	t.Cleanup(func() {
		s.uploads.closeAll()
		if s.space != nil {
			_ = s.space.Close()
		}
	})
	return s
}

// findTool 在注册表里取条目（测试助手，不存在即失败）。
func mustFindTool(t *testing.T, s *Server, id string) ToolEntry {
	t.Helper()
	e, ok := s.tools.Find(id)
	if !ok {
		t.Fatalf("条目 %s 不存在", id)
	}
	return e
}

// seedIDs 返回种子生成的条目 id 集合。
func seedIDs(s *Server) []string {
	var out []string
	for _, e := range s.tools.snapshot() {
		out = append(out, e.ID)
	}
	return out
}

// TestLoadToolsSeedsOnFirstBoot 首次启动：小黄鸭 + 流畅档启用、mpv 停用写入且落盘。
func TestLoadToolsSeedsOnFirstBoot(t *testing.T) {
	dir := t.TempDir()
	r := LoadTools(dir)

	ducks, ok := r.Find("duckling-ls")
	if !ok {
		t.Fatalf("首次启动应生成 duckling-ls 种子，实际 %v", seedIDsFrom(r))
	}
	if !ducks.Enabled {
		t.Fatalf("小黄鸭预设 builtinEnabled=true，种子应启用：%+v", ducks)
	}
	if ducks.Source != sourceBuiltin || ducks.PresetID != "preset-duckling-ls" || ducks.PresetVersion != 1 {
		t.Fatalf("种子来源字段不对：%+v", ducks)
	}
	if ducks.Type != ToolTypeA || ducks.Activation.Mode != ModeGuide || !ducks.Activation.Popout {
		t.Fatalf("小黄鸭应为 A·guide·popout：%+v", ducks.Activation)
	}
	if len(ducks.Activation.Hotkeys) == 0 || ducks.Activation.Hotkeys[0] != "Alt+Z" {
		t.Fatalf("小黄鸭热键应为 Alt+Z：%v", ducks.Activation.Hotkeys)
	}

	smooth, ok := r.Find("mobile-smooth")
	if !ok || !smooth.Enabled {
		t.Fatalf("手机流畅播放应启用：%+v", smooth)
	}
	if smooth.Type != ToolTypeC || smooth.Command.Backend != BackendTranscodePreset ||
		smooth.Command.PresetID != mobileLiteProfileID {
		t.Fatalf("手机流畅播放应为 C·transcode·mobile-lite：%+v", smooth.Command)
	}

	mpv, ok := r.Find("mpv")
	if !ok {
		t.Fatal("mpv 条目应被写入（停用）")
	}
	if mpv.Enabled {
		t.Fatal("mpv 预设 builtinEnabled=false，种子应停用")
	}
	// PotPlayer / VLC / Magpie 不在种子里（等 admin 从预设库一键添加）。
	for _, id := range []string{"potplayer", "vlc", "magpie"} {
		if _, ok := r.Find(id); ok {
			t.Fatalf("%s 不应出现在首次启动种子里", id)
		}
	}

	// 落盘 + 往返。
	raw, err := os.ReadFile(filepath.Join(dir, toolsFileName))
	if err != nil {
		t.Fatalf("tools.json 未写入: %v", err)
	}
	var doc toolsDoc
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatalf("tools.json 非法 JSON: %v", err)
	}
	if doc.Version != toolsDocVersion {
		t.Fatalf("tools.json version=%d，期望 %d", doc.Version, toolsDocVersion)
	}
	if len(doc.Tools) != 3 {
		t.Fatalf("首次启动应写入 3 条，实际 %d", len(doc.Tools))
	}

	// 二次加载：内容稳定、不重复追加。
	r2 := LoadTools(dir)
	if len(r2.snapshot()) != 3 {
		t.Fatalf("重新加载后条目数应仍为 3，实际 %d: %v", len(r2.snapshot()), seedIDsFrom(r2))
	}
	if e, _ := r2.Find("duckling-ls"); e.Revision != ducks.Revision {
		t.Fatalf("重新加载不应改动 revision：%d -> %d", ducks.Revision, e.Revision)
	}
}

func seedIDsFrom(r *ToolRegistry) []string {
	var out []string
	for _, e := range r.snapshot() {
		out = append(out, e.ID)
	}
	return out
}

// TestLoadToolsBackwardCompat 旧 tools.json（缺 source / revision）按 user 归一。
func TestLoadToolsBackwardCompat(t *testing.T) {
	dir := t.TempDir()
	legacy := `{"version":1,"settings":{},"tools":[
	  {"id":"my-tool","name":"手工条目","type":"B","clients":["any-pc"],"enabled":true,
	   "activation":{"mode":"deeplink","urlTemplate":"{streamUrl}","note":"短时效"},
	   "capabilities":["network-stream"]}]}`
	if err := os.WriteFile(filepath.Join(dir, toolsFileName), []byte(legacy), 0o600); err != nil {
		t.Fatal(err)
	}
	r := LoadTools(dir)
	e, ok := r.Find("my-tool")
	if !ok {
		t.Fatal("旧文件条目应被载入")
	}
	if e.Source != sourceUser {
		t.Fatalf("缺 source 应默认 user，实际 %q", e.Source)
	}
	if e.Revision < 1 {
		t.Fatalf("revision 应被补到 ≥1，实际 %d", e.Revision)
	}
	// 缺失的种子会被补齐（自愈）。
	if _, ok := r.Find("duckling-ls"); !ok {
		t.Fatal("缺失种子应自愈补回")
	}
}

// TestLoadToolsRejectsInvalidJSONAndKeepsSeeds 坏文件不致命：回落种子。
func TestLoadToolsBrokenJSONFallsBackToSeeds(t *testing.T) {
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, toolsFileName), []byte("{not json"), 0o600); err != nil {
		t.Fatal(err)
	}
	r := LoadTools(dir)
	if _, ok := r.Find("duckling-ls"); !ok {
		t.Fatal("损坏的 tools.json 应回落预设种子")
	}
}

// TestToolRegistryCreateUpdateToggle 创建 / 更新 / 启停的 revision 与错误码。
func TestToolRegistryCreateUpdateToggle(t *testing.T) {
	r := LoadTools(t.TempDir())

	entry := ToolEntry{
		ID:      "my-player",
		Name:    "我的播放器",
		Type:    ToolTypeB,
		Icon:    "play",
		Enabled: false,
		Activation: ToolActivation{
			Mode:        ModeDeeplink,
			URLTemplate: "{streamUrl}",
			Note:        "链接 60 秒有效",
		},
		Capabilities: []Capability{CapNetworkStream, CapReadOnly},
	}
	created, err := r.Create(entry)
	if err != nil {
		t.Fatalf("创建失败: %v", err)
	}
	if created.Source != sourceUser {
		t.Fatalf("手工创建 source 应为 user，实际 %q", created.Source)
	}
	if got := created.Clients; len(got) != 2 || got[0] != ScopeAnyPC {
		t.Fatalf("B 类缺省 clients 应为 any-pc+android，实际 %v", got)
	}

	// 重名 → 409 tool_exists。
	_, err = r.Create(entry)
	if te, ok := err.(typedToolError); !ok || te.status != http.StatusConflict || te.code != "tool_exists" {
		t.Fatalf("重名应 409 tool_exists，实际 %#v", err)
	}

	// 更新 → revision++。
	created.Name = "我的播放器 v2"
	upd, err := r.Update(created)
	if err != nil {
		t.Fatalf("更新失败: %v", err)
	}
	if upd.Revision != created.Revision+1 {
		t.Fatalf("实质更新应 revision++：%d -> %d", created.Revision, upd.Revision)
	}

	// 启停 → revision++ 且 enabled 生效。
	toggled, err := r.Toggle("my-player", true)
	if err != nil {
		t.Fatalf("启用失败: %v", err)
	}
	if !toggled.Enabled || toggled.Revision != upd.Revision+1 {
		t.Fatalf("启用应 enabled=true 且 revision++：%+v", toggled)
	}
	// 状态未变 → 不涨 revision。
	same, err := r.Toggle("my-player", true)
	if err != nil {
		t.Fatal(err)
	}
	if same.Revision != toggled.Revision {
		t.Fatalf("无变化不应 revision++：%d -> %d", toggled.Revision, same.Revision)
	}

	// 删除 user 条目。
	if err := r.Delete("my-player"); err != nil {
		t.Fatalf("删除失败: %v", err)
	}
	if _, ok := r.Find("my-player"); ok {
		t.Fatal("删除后条目应不存在")
	}
	// 内置条目不可删。
	if err := r.Delete("duckling-ls"); err == nil {
		t.Fatal("内置条目应不可删除")
	}
}

// TestToolRegistryBuiltinLock builtin 敏感字段锁定 → 409 tool_builtin_locked。
func TestToolRegistryBuiltinLock(t *testing.T) {
	r := LoadTools(t.TempDir())
	base, _ := r.Find("mpv")

	cases := []struct {
		name  string
		mut   func(*ToolEntry)
		field string
	}{
		{"type", func(e *ToolEntry) { e.Type = ToolTypeA }, "type"},
		{"mode", func(e *ToolEntry) { e.Activation.Mode = ModeGuide }, "activation.mode"},
		{"urlTemplate", func(e *ToolEntry) { e.Activation.URLTemplate = "vlc://{streamUrl}" }, "activation.urlTemplate"},
		{"backend", func(e *ToolEntry) { e.Command.Backend = BackendExec }, "command.backend"},
		{"binaryKey", func(e *ToolEntry) { e.Command.BinaryKey = "ffmpeg" }, "command.binaryKey"},
		{"argv", func(e *ToolEntry) { e.Command.Argv = []string{"-i"} }, "command.argv"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			e := base
			c.mut(&e)
			_, err := r.Update(e)
			te, ok := err.(typedToolError)
			if !ok || te.status != http.StatusConflict || te.code != "tool_builtin_locked" {
				t.Fatalf("%s 应 409 tool_builtin_locked，实际 %#v", c.name, err)
			}
			if !strings.Contains(err.Error(), c.field) {
				t.Fatalf("错误文案应指出字段 %s：%v", c.field, err)
			}
		})
	}

	// 非敏感字段（名称 / 顺序 / 说明）可改。
	base.Name = "用 mpv 打开（已改名）"
	base.Order = 99
	if _, err := r.Update(base); err != nil {
		t.Fatalf("非敏感字段应可改: %v", err)
	}
}

// TestToolRegistryRejectsExecAndBlocking C 类/手工条目禁 exec、禁拦截标签。
func TestToolRegistryRejectsExecAndBlocking(t *testing.T) {
	r := LoadTools(t.TempDir())
	mk := func(mut func(*ToolEntry)) ToolEntry {
		e := ToolEntry{
			ID: "probe", Name: "探针", Type: ToolTypeB,
			Activation:   ToolActivation{Mode: ModeDeeplink, URLTemplate: "{streamUrl}", Note: "短时效"},
			Capabilities: []Capability{CapNetworkStream},
		}
		mut(&e)
		return e
	}
	cases := []struct {
		name   string
		entry  ToolEntry
		status int
		code   string
	}{
		{"backend=exec", mk(func(e *ToolEntry) { e.Command.Backend = BackendExec }), 400, "tool_exec_disabled"},
		{"binaryKey", mk(func(e *ToolEntry) { e.Command.BinaryKey = "ffmpeg" }), 400, "tool_exec_disabled"},
		{"argv", mk(func(e *ToolEntry) { e.Command.Argv = []string{"-y"} }), 400, "tool_exec_disabled"},
		{"server-command", mk(func(e *ToolEntry) { e.Activation.Mode = ModeServerCommand }), 400, "tool_exec_disabled"},
		{"拦截标签", mk(func(e *ToolEntry) { e.Capabilities = []Capability{CapNeedsElevation, CapNetworkStream} }), 400, "tool_invalid_capability"},
		{"未知标签", mk(func(e *ToolEntry) { e.Capabilities = []Capability{"made-up", CapNetworkStream} }), 400, "tool_invalid_capability"},
		{"标签错配", mk(func(e *ToolEntry) { e.Capabilities = []Capability{CapReadOnly} }), 400, "tool_invalid_capability"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			_, err := r.Create(c.entry)
			te, ok := err.(typedToolError)
			if !ok || te.status != c.status || te.code != c.code {
				t.Fatalf("%s 应 %d %s，实际 %#v", c.name, c.status, c.code, err)
			}
		})
	}
}

// TestToolRegistryCRequiresPresetID C 类必须指定现有档位 id。
func TestToolRegistryCRequiresPresetID(t *testing.T) {
	r := LoadTools(t.TempDir())
	_, err := r.Create(ToolEntry{
		ID: "c-noop", Name: "无档位", Type: ToolTypeC,
		Activation:   ToolActivation{Mode: ModeTranscode},
		Capabilities: []Capability{CapReadOnly},
	})
	if te, ok := err.(typedToolError); !ok || te.code != "tool_invalid_field" {
		t.Fatalf("C 类缺 presetId 应 tool_invalid_field，实际 %#v", err)
	}
	got, err := r.Create(ToolEntry{
		ID: "c-ok", Name: "省流", Type: ToolTypeC,
		Activation:   ToolActivation{Mode: ModeTranscode},
		Command:      ToolCommand{PresetID: mobileDataProfileID},
		Capabilities: []Capability{CapReadOnly},
	})
	if err != nil {
		t.Fatalf("C 类带档位应可创建: %v", err)
	}
	if got.Command.Backend != "" && got.Command.Backend != BackendTranscodePreset {
		t.Fatalf("C 类后端应归一为 transcode-preset，实际 %q", got.Command.Backend)
	}
}

// TestToolTicketTTLAndRevision 票据 60s 过期、revision 失效、vpath 绑定。
func TestToolTicketTTLAndRevision(t *testing.T) {
	s := newToolsTestServer(t)
	mpv := mustFindTool(t, s, "mpv")
	// 票据只能兑换启用中的条目：先启用 mpv（revision++）。
	if _, err := s.tools.Toggle(mpv.ID, true); err != nil {
		t.Fatalf("启用 mpv 失败: %v", err)
	}
	mpv = mustFindTool(t, s, "mpv")

	tk := s.toolTickets.issue(mpv.ID, "/lib1/a.mkv", mpv.Revision)
	if got, ok := s.toolVPathFromTicket(tk.Token); !ok || got != "/lib1/a.mkv" {
		t.Fatalf("新票据应可兑换：%q %v", got, ok)
	}
	if tk.Exp-time.Now().Unix() > 60 || tk.Exp-time.Now().Unix() < 55 {
		t.Fatalf("票据有效期应为 60s，exp 距now %ds", tk.Exp-time.Now().Unix())
	}

	// 过期 → 失效。
	s.toolTickets.mu.Lock()
	stale := s.toolTickets.tickets[tk.Token]
	stale.Exp = time.Now().Add(-time.Second).Unix()
	s.toolTickets.tickets[tk.Token] = stale
	s.toolTickets.mu.Unlock()
	if _, ok := s.toolVPathFromTicket(tk.Token); ok {
		t.Fatal("过期票据必须失效")
	}

	// revision 变化 → 旧票据失效。
	tk2 := s.toolTickets.issue(mpv.ID, "/lib1/b.mkv", mpv.Revision)
	if _, ok := s.toolVPathFromTicket(tk2.Token); !ok {
		t.Fatal("新票据应有效")
	}
	if _, err := s.tools.Toggle(mpv.ID, false); err != nil {
		t.Fatalf("停用 mpv 失败: %v", err)
	}
	if _, ok := s.toolVPathFromTicket(tk2.Token); ok {
		t.Fatal("条目 revision 变化后旧票据必须失效")
	}

	// 未知票据。
	if _, ok := s.toolVPathFromTicket("nope"); ok {
		t.Fatal("未知票据必须失效")
	}
}

// TestIsServerLocalRequest 本机判定口径：回环 = 本机，局域网 ≠ 本机。
func TestIsServerLocalRequest(t *testing.T) {
	cases := []struct {
		addr string
		want bool
	}{
		{"127.0.0.1:5000", true},
		{"[::1]:5000", true},
		{"192.168.1.20:5000", false},
		{"10.0.0.5:443", false},
	}
	for _, c := range cases {
		r := httptest.NewRequest(http.MethodGet, "/api/tools/available", nil)
		r.RemoteAddr = c.addr
		if got := isServerLocalRequest(r); got != c.want {
			t.Errorf("%s 本机判定=%v，期望 %v", c.addr, got, c.want)
		}
	}
}

// TestToolsSettingsRoundTrip 设置读写落盘。
func TestToolsSettingsRoundTrip(t *testing.T) {
	dir := t.TempDir()
	r := LoadTools(dir)
	got, err := r.SetSettings(ToolsSettings{
		AllowServerCommands:    false,
		TicketTtlSeconds:       60,
		MobileTranscodeEnabled: true,
		MobileDefaultPreset:    mobileLiteProfileID,
	})
	if err != nil {
		t.Fatalf("保存设置失败: %v", err)
	}
	if !got.MobileTranscodeEnabled || got.MobileDefaultPreset != mobileLiteProfileID {
		t.Fatalf("设置回显不对: %+v", got)
	}
	r2 := LoadTools(dir)
	if s2 := r2.GetSettings(); s2.MobileDefaultPreset != mobileLiteProfileID {
		t.Fatalf("设置未落盘: %+v", s2)
	}
}
