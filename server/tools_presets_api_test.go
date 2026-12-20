package main

import (
	"net/http"
	"testing"
)

// ============================================================
//  E02/E03：预设库 API（presets / from-preset / schema）
// ============================================================

// TestToolPresetsListEndpoint GET /api/tools/presets：内置库全量 + 标出已加条目。
func TestToolPresetsListEndpoint(t *testing.T) {
	s := newToolsTestServer(t)
	code, out, raw := toolCall(s, "admin", http.MethodGet, "/api/tools/presets", "", (*Server).handleToolsPresets)
	if code != http.StatusOK {
		t.Fatalf("presets 应 200，实际 %d: %s", code, raw)
	}
	arr, ok := out["presets"].([]any)
	if !ok || len(arr) != 6 {
		t.Fatalf("presets 应返回 6 条，实际 %s", raw)
	}
	if out["presetVersion"] == nil || out["minAppVersion"] == nil {
		t.Fatalf("应带 presetVersion/minAppVersion: %s", raw)
	}
	// 种子已写入的条目要标 added（小黄鸭 / 手机流畅 / mpv）。
	added := map[string]bool{}
	for _, it := range arr {
		m := it.(map[string]any)
		if v, _ := m["added"].(bool); v {
			added[m["id"].(string)] = true
		}
	}
	for _, id := range []string{"preset-duckling-ls", "preset-mobile-smooth", "preset-mpv"} {
		if !added[id] {
			t.Fatalf("%s 应标记为已添加，实际 %v", id, added)
		}
	}
	if added["preset-vlc"] || added["preset-magpie"] {
		t.Fatalf("未写入的预设不应标记 added: %v", added)
	}
}

// TestToolsFromPresetFlow from-preset：首次生成 → 重复 409 → 未知 404。
func TestToolsFromPresetFlow(t *testing.T) {
	s := newToolsTestServer(t)

	code, out, raw := toolCall(s, "admin", http.MethodPost, "/api/tools/from-preset",
		`{"presetId":"preset-vlc"}`, (*Server).handleToolsFromPreset)
	if code != http.StatusOK || out["ok"] != true {
		t.Fatalf("from-preset 应 200: %d %s", code, raw)
	}
	tool := out["tool"].(map[string]any)
	if tool["id"] != "vlc" || tool["source"] != sourceBuiltin {
		t.Fatalf("生成的条目 id/source 不对: %v", tool)
	}
	if tool["presetId"] != "preset-vlc" || tool["presetVersion"] == nil {
		t.Fatalf("应记录 presetId/presetVersion: %v", tool)
	}
	if tool["enabled"] != nil {
		t.Fatalf("用户视图（admin 视图）不下发 enabled 开关，启用状态只经 toggle 接口变更: %v", tool["enabled"])
	}
	// B 类只暴露 {streamUrl}。
	if tool["activation"].(map[string]any)["urlTemplate"] != "{streamUrl}" {
		t.Fatalf("urlTemplate 应只有 {streamUrl}: %v", tool["activation"])
	}

	// 重复 → 409 presetlib_already_added。
	code, out, raw = toolCall(s, "admin", http.MethodPost, "/api/tools/from-preset",
		`{"presetId":"preset-vlc"}`, (*Server).handleToolsFromPreset)
	if code != http.StatusConflict || out["code"] != errCodePresetAlreadyAdd {
		t.Fatalf("重复添加应 409 %s，实际 %d: %s", errCodePresetAlreadyAdd, code, raw)
	}

	// 不存在 → 404 presetlib_not_found。
	code, out, raw = toolCall(s, "admin", http.MethodPost, "/api/tools/from-preset",
		`{"presetId":"preset-ghost"}`, (*Server).handleToolsFromPreset)
	if code != http.StatusNotFound || out["code"] != errCodePresetNotFound {
		t.Fatalf("未知预设应 404 %s，实际 %d: %s", errCodePresetNotFound, code, raw)
	}

	// 空 presetId → 400。
	code, out, _ = toolCall(s, "admin", http.MethodPost, "/api/tools/from-preset",
		`{"presetId":"  "}`, (*Server).handleToolsFromPreset)
	if code != http.StatusBadRequest || out["code"] != errCodePresetInvalid {
		t.Fatalf("空 presetId 应 400 presetlib_invalid，实际 %d", code)
	}

	// 坏 JSON → 400 bad_request。
	code, out, _ = toolCall(s, "admin", http.MethodPost, "/api/tools/from-preset",
		`{`, (*Server).handleToolsFromPreset)
	if code != http.StatusBadRequest || out["code"] != "bad_request" {
		t.Fatalf("坏 JSON 应 400 bad_request，实际 %d", code)
	}

	// 落盘：重启后仍在。
	r2 := LoadTools(s.cfg.DataDir)
	if _, ok := r2.Find("vlc"); !ok {
		t.Fatal("from-preset 生成的条目应落盘")
	}
}

// TestToolsFromPresetAudited from-preset 写审计（tool.fromPreset）。
func TestToolsFromPresetAudited(t *testing.T) {
	s := newToolsTestServer(t)
	toolCall(s, "admin", http.MethodPost, "/api/tools/from-preset",
		`{"presetId":"preset-magpie"}`, (*Server).handleToolsFromPreset)
	// 审计：直接读内存审计环（落盘是异步的，测试里不赌文件刷盘时机）。
	var hit bool
	for _, e := range s.audit.Recent(50) {
		if e.Action == "tool.fromPreset" && e.Target == "preset-magpie" {
			hit = true
		}
	}
	if !hit {
		t.Fatalf("应写入 tool.fromPreset 审计，实际 %+v", s.audit.Recent(10))
	}
}

// TestToolsSchemaEndpoint GET /api/tools/schema 四种模式齐全。
func TestToolsSchemaEndpoint(t *testing.T) {
	s := newToolsTestServer(t)
	code, out, raw := toolCall(s, "admin", http.MethodGet, "/api/tools/schema", "", (*Server).handleToolsSchema)
	if code != http.StatusOK {
		t.Fatalf("schema 应 200，实际 %d: %s", code, raw)
	}
	schemas, ok := out["schemas"].([]any)
	if !ok || len(schemas) != 4 {
		t.Fatalf("schema 应有 4 种模式: %s", raw)
	}
	modes := map[string]bool{}
	for _, it := range schemas {
		m := it.(map[string]any)
		modes[m["mode"].(string)] = true
	}
	for _, mode := range []string{"guide", "deeplink", "transcode", "server-command"} {
		if !modes[mode] {
			t.Fatalf("schema 缺模式 %s", mode)
		}
	}
	// exec 模式在契约里可见（字段保留），但当前版本执行侧关闭。
	if exec, _ := out["serverCommandEnabled"].(bool); exec {
		t.Fatal("本版本 serverCommandEnabled 应为 false")
	}
	// 能力目录与风险级别。
	if _, ok := out["capabilities"].([]any); !ok {
		t.Fatalf("schema 应带 capabilities: %s", raw)
	}
	if _, ok := out["riskLevels"].([]any); !ok {
		t.Fatalf("schema 应带 riskLevels: %s", raw)
	}
}

// TestToolsPresetsRoutesAdminOnly 预设三条路由仅 admin。
func TestToolsPresetsRoutesAdminOnly(t *testing.T) {
	s := newToolsTestServer(t)
	cases := []struct {
		method, path, body string
		h                  func(*Server, http.ResponseWriter, *http.Request)
	}{
		{http.MethodGet, "/api/tools/presets", "", (*Server).handleToolsPresets},
		{http.MethodPost, "/api/tools/from-preset", `{"presetId":"preset-vlc"}`, (*Server).handleToolsFromPreset},
		{http.MethodGet, "/api/tools/schema", "", (*Server).handleToolsSchema},
	}
	for _, c := range cases {
		if code, _ := toolCallAuth(s, "user", c.method, c.path, c.body, c.h); code != http.StatusForbidden {
			t.Errorf("%s %s 普通用户应 403，实际 %d", c.method, c.path, code)
		}
		if code, _ := toolCallAuth(s, "admin", c.method, c.path, c.body, c.h); code != http.StatusOK {
			t.Errorf("%s %s 管理员应 200，实际 %d", c.method, c.path, code)
		}
	}
}

// TestToolsFromPresetPreservesPresetGuard from-preset 出来的条目同样受 builtin 锁保护。
func TestToolsFromPresetPreservesPresetGuard(t *testing.T) {
	s := newToolsTestServer(t)
	code, _, raw := toolCall(s, "admin", http.MethodPost, "/api/tools/from-preset",
		`{"presetId":"preset-potplayer"}`, (*Server).handleToolsFromPreset)
	if code != http.StatusOK {
		t.Fatalf("from-preset 应 200: %d %s", code, raw)
	}
	e, ok := s.tools.Find("potplayer")
	if !ok {
		t.Fatal("应生成 potplayer 条目")
	}
	if e.Source != sourceBuiltin || !tagsConsistentWithType(&e) {
		t.Fatalf("预设生成条目应为 builtin 且标签自洽: %+v", e)
	}
	// 改敏感字段 → 409。
	upd := `{"id":"potplayer","name":"PotPlayer","type":"A","clients":["any-pc"],
	  "activation":{"mode":"guide","guide":["x"],"note":"y"},"capabilities":["screen-capture"]}`
	code, out, raw := toolCall(s, "admin", http.MethodPost, "/api/tools/update", upd, (*Server).handleToolsUpdate)
	if code != http.StatusConflict || out["code"] != "tool_builtin_locked" {
		t.Fatalf("预设生成条目改敏感字段应 409 tool_builtin_locked，实际 %d: %s", code, raw)
	}
}
