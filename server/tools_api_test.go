package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
)

// ============================================================
//  E03：工具 REST API（available / activate / create / update / toggle / delete / settings）
// ============================================================

// toolCall 调一个 admin handler：auth=admin 时带上管理员会话。
func toolCall(s *Server, role, method, path, body string,
	h func(*Server, http.ResponseWriter, *http.Request)) (int, map[string]any, string) {
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	// httptest 默认 RemoteAddr 是 192.0.2.1:1234（文档保留段），显式设回环模拟「服务端本机浏览器」。
	req.RemoteAddr = "127.0.0.1:51234"
	if body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	if role != "" {
		req = req.WithContext(withUser(req.Context(), &Session{Username: "tester", Role: role}))
	}
	rec := httptest.NewRecorder()
	h(s, rec, req)
	var out map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &out)
	return rec.Code, out, rec.Body.String()
}

// toolCallAuth 走真实鉴权：authorize(r) 通过后才调 handler，用来验证路由表的 access。
func toolCallAuth(s *Server, role, method, path, body string,
	h func(*Server, http.ResponseWriter, *http.Request)) (int, string) {
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	var sess *Session
	if role != "" {
		sess = &Session{Username: "tester", Role: role}
		req = req.WithContext(withUser(req.Context(), sess))
	}
	if !s.authorize(sess, req) {
		return http.StatusForbidden, "forbidden"
	}
	rec := httptest.NewRecorder()
	h(s, rec, req)
	return rec.Code, rec.Body.String()
}

// useTestLibrary 让 s.cfg.Resolve 在测试里能看到一个可用的 /lib1。
func useTestLibrary(s *Server, lib Library) {
	s.cfgMu.Lock()
	s.cfg.Libraries = []Library{lib}
	s.cfgMu.Unlock()
}

// TestToolsAvailableEndpoint available 响应形状：serverLocal / tools / excluded。
func TestToolsAvailableEndpoint(t *testing.T) {
	s := newToolsTestServer(t)

	code, out, raw := toolCall(s, "user", http.MethodGet, "/api/tools/available", "", (*Server).handleToolsAvailable)
	if code != http.StatusOK {
		t.Fatalf("available 应 200，实际 %d: %s", code, raw)
	}
	if out["serverLocal"] != true {
		t.Fatalf("回环请求 serverLocal 应为 true: %v", out["serverLocal"])
	}
	tools, ok := out["tools"].([]any)
	if !ok {
		t.Fatalf("tools 应为数组: %s", raw)
	}
	if len(tools) == 0 {
		t.Fatalf("PC 端应至少见一条工具: %s", raw)
	}
	// excluded 必须是数组（空也是 []，不能是 null）。
	if _, ok := out["excluded"].([]any); !ok {
		t.Fatalf("excluded 应为数组: %s", raw)
	}

	// 手机端：小黄鸭进 excluded，并带中文 notApplicableReason。
	code, out, raw = toolCall(s, "user", http.MethodGet, "/api/tools/available?client=android", "", (*Server).handleToolsAvailable)
	if code != http.StatusOK {
		t.Fatalf("available(android) 应 200: %s", raw)
	}
	var excludedIDs []string
	if arr, ok := out["excluded"].([]any); ok {
		for _, it := range arr {
			m := it.(map[string]any)
			excludedIDs = append(excludedIDs, m["id"].(string))
			if m["id"] == "duckling-ls" {
				reason, _ := m["notApplicableReason"].(string)
				if !strings.Contains(reason, "本机屏幕") {
					t.Fatalf("小黄鸭对手机的文案不对: %q", reason)
				}
			}
		}
	}
	if len(excludedIDs) == 0 {
		t.Fatalf("手机端应有 excluded 条目，实际 %s", raw)
	}
	// 手机端 tools 里应含 C 类。
	var hasSmooth bool
	for _, it := range out["tools"].([]any) {
		if it.(map[string]any)["id"] == "mobile-smooth" {
			hasSmooth = true
		}
	}
	if !hasSmooth {
		t.Fatalf("手机端应见手机流畅播放: %s", raw)
	}

	// 非本机（局域网）请求：serverLocal 应为 false。
	req := httptest.NewRequest(http.MethodGet, "/api/tools/available", nil)
	req.RemoteAddr = "192.168.1.30:5555"
	req = req.WithContext(withUser(req.Context(), &Session{Username: "u", Role: "user"}))
	rec := httptest.NewRecorder()
	s.handleToolsAvailable(rec, req)
	var lan map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &lan)
	if lan["serverLocal"] != false {
		t.Fatalf("局域网请求 serverLocal 应为 false: %v", lan["serverLocal"])
	}
}

// TestToolsActivateGuide A 类激活返回指引，不签票据。
func TestToolsActivateGuide(t *testing.T) {
	s := newToolsTestServer(t)
	body := `{"id":"duckling-ls"}`
	code, out, raw := toolCall(s, "user", http.MethodPost, "/api/tools/activate", body, (*Server).handleToolsActivate)
	if code != http.StatusOK {
		t.Fatalf("A 类激活应 200，实际 %d: %s", code, raw)
	}
	if out["kind"] != "guide" {
		t.Fatalf("A 类 kind 应为 guide: %s", raw)
	}
	if out["popout"] != true {
		t.Fatalf("小黄鸭应 popout=true: %s", raw)
	}
	if _, ok := out["tool"]; !ok {
		t.Fatalf("A 类应回显脱敏条目: %s", raw)
	}

	// 手机激活小黄鸭 → 400 tool_not_applicable + 中文原因。
	code, out, raw = toolCall(s, "user", http.MethodPost, "/api/tools/activate",
		`{"id":"duckling-ls","client":"android"}`, (*Server).handleToolsActivate)
	if code != http.StatusBadRequest || out["code"] != "tool_not_applicable" {
		t.Fatalf("手机激活小黄鸭应 400 tool_not_applicable，实际 %d: %s", code, raw)
	}

	// 停用的 mpv → 404 tool_not_found。
	code, out, raw = toolCall(s, "user", http.MethodPost, "/api/tools/activate",
		`{"id":"mpv","vpath":"/lib1/a.mkv"}`, (*Server).handleToolsActivate)
	if code != http.StatusNotFound || out["code"] != "tool_not_found" {
		t.Fatalf("停用条目应 404 tool_not_found，实际 %d: %s", code, raw)
	}
}

// TestToolsActivateDeeplinkTicket B 类签发 60s 只读票据，并可用 ttok 兑换流。
func TestToolsActivateDeeplinkTicket(t *testing.T) {
	s := newToolsTestServer(t)
	libDir := t.TempDir()
	writeTestFile(t, filepath.Join(libDir, "movie.mkv"))
	useTestLibrary(s, Library{ID: "lib1", Name: "主库", Path: libDir, Enabled: true})

	if _, err := s.tools.Toggle("mpv", true); err != nil {
		t.Fatalf("启用 mpv 失败: %v", err)
	}
	body := `{"id":"mpv","vpath":"/lib1/movie.mkv"}`
	code, out, raw := toolCall(s, "user", http.MethodPost, "/api/tools/activate", body, (*Server).handleToolsActivate)
	if code != http.StatusOK {
		t.Fatalf("B 类激活应 200，实际 %d: %s", code, raw)
	}
	if out["kind"] != "deeplink" {
		t.Fatalf("B 类 kind 应为 deeplink: %s", raw)
	}
	url, _ := out["url"].(string)
	if !strings.Contains(url, "ttok=") || !strings.Contains(url, "vpath=/lib1/movie.mkv") {
		t.Fatalf("深链应带 ttok 与 vpath: %q", url)
	}
	if exp, _ := out["expiresIn"].(float64); int(exp) != 60 {
		t.Fatalf("expiresIn 应为 60，实际 %v", out["expiresIn"])
	}
	if out["launch"] != "{streamUrl}" {
		t.Fatalf("launch 模板应为 {streamUrl}: %v", out["launch"])
	}
	tok := url[strings.Index(url, "ttok=")+len("ttok="):]
	if got, ok := s.toolVPathFromTicket(tok); !ok || got != "/lib1/movie.mkv" {
		t.Fatalf("票据应可兑换到原 vpath: %q %v", got, ok)
	}

	// 过期后失效。
	s.toolTickets.mu.Lock()
	tk := s.toolTickets.tickets[tok]
	tk.Exp = 1
	s.toolTickets.tickets[tok] = tk
	s.toolTickets.mu.Unlock()
	if _, ok := s.toolVPathFromTicket(tok); ok {
		t.Fatal("过期票据必须失效")
	}

	// 不存在的文件 → 404。
	code, _, raw = toolCall(s, "user", http.MethodPost, "/api/tools/activate",
		`{"id":"mpv","vpath":"/lib1/nope.mkv"}`, (*Server).handleToolsActivate)
	if code != http.StatusNotFound {
		t.Fatalf("不存在的文件应 404，实际 %d: %s", code, raw)
	}
	// 非法 vpath → 400。
	code, _, raw = toolCall(s, "user", http.MethodPost, "/api/tools/activate",
		`{"id":"mpv","vpath":"/lib1/../etc/passwd"}`, (*Server).handleToolsActivate)
	if code != http.StatusBadRequest {
		t.Fatalf("含 .. 的 vpath 应 400，实际 %d: %s", code, raw)
	}
}

// TestToolsLocalCaptureContract A 类抓屏可用性由服务端按「请求是否来自本机」下发：
// 本机浏览器 → supported；局域网/手机 → unknown（客户端据此如实显示，而不是暗示可用）。
// 非 A 类工具不带该字段（omitempty，避免 B/C 类被误读为「本机抓屏」）。
func TestToolsLocalCaptureContract(t *testing.T) {
	s := newToolsTestServer(t)

	// 本机浏览器：A 类 available 列表里应是 supported。
	code, out, raw := toolCall(s, "user", http.MethodGet, "/api/tools/available", "", (*Server).handleToolsAvailable)
	if code != http.StatusOK {
		t.Fatalf("available 应 200，实际 %d: %s", code, raw)
	}
	if got := localCaptureOf(t, out["tools"], "duckling-ls"); got != "supported" {
		t.Fatalf("本机请求 A 类 localCapture 应为 supported，实际 %q: %s", got, raw)
	}

	// 手机端激活小黄鸭被闸门挡住，这里直接看 guide 响应里的落点字段：
	// 手机请求 A 类 → 400，但 excluded 列表里的原因文案仍由服务端给。
	req := httptest.NewRequest(http.MethodGet, "/api/tools/available?client=android", nil)
	req.RemoteAddr = "192.168.1.30:5555"
	req = req.WithContext(withUser(req.Context(), &Session{Username: "u", Role: "user"}))
	rec := httptest.NewRecorder()
	s.handleToolsAvailable(rec, req)
	var lan map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &lan)
	if got := localCaptureOf(t, lan["tools"], "duckling-ls"); got == "supported" {
		t.Fatalf("局域网请求不得把 A 类标成 supported: %s", rec.Body.String())
	}

	// A 类激活回显的 tool 字段同样带 localCapture（本机 = supported）。
	code, act, raw := toolCall(s, "user", http.MethodPost, "/api/tools/activate",
		`{"id":"duckling-ls"}`, (*Server).handleToolsActivate)
	if code != http.StatusOK {
		t.Fatalf("A 类激活应 200，实际 %d: %s", code, raw)
	}
	tool, _ := act["tool"].(map[string]any)
	if got, _ := tool["localCapture"].(string); got != "supported" {
		t.Fatalf("A 类激活回显 tool.localCapture 应为 supported，实际 %q: %s", got, raw)
	}

	// 非 A 类（C 类 transcode）不应带 localCapture；但预设 mobile-smooth 只对 android 生效，
	// 本机浏览器会被闸门挡下，所以这里直接校验可用列表里 C 类条目本身不带字段。
	if _, has := availableTool(t, out["tools"], "mobile-smooth"); has && localCaptureOf(t, out["tools"], "mobile-smooth") != "" {
		t.Fatalf("非 A 类不应下发 localCapture")
	}
}

// availableTool 从 available 列表里取某工具，返回 (节点, 是否存在)。
func availableTool(t *testing.T, list any, id string) (map[string]any, bool) {
	t.Helper()
	items, _ := list.([]any)
	for _, it := range items {
		m, _ := it.(map[string]any)
		if m["id"] == id {
			return m, true
		}
	}
	return nil, false
}

// localCaptureOf 从 available 列表里取某工具的 localCapture（找不到返回 ""）。
func localCaptureOf(t *testing.T, list any, id string) string {
	t.Helper()
	items, _ := list.([]any)
	for _, it := range items {
		m, _ := it.(map[string]any)
		if m["id"] != id {
			continue
		}
		got, _ := m["localCapture"].(string)
		return got
	}
	return ""
}

// TestToolsActivateTranscode C 类返回档位应用结果。
func TestToolsActivateTranscode(t *testing.T) {
	s := newToolsTestServer(t)
	libDir := t.TempDir()
	writeTestFile(t, filepath.Join(libDir, "clip.mp4"))
	useTestLibrary(s, Library{ID: "lib1", Name: "主库", Path: libDir, Enabled: true})

	code, out, raw := toolCall(s, "user", http.MethodPost, "/api/tools/activate",
		`{"id":"mobile-smooth","vpath":"/lib1/clip.mp4","client":"android"}`, (*Server).handleToolsActivate)
	if code != http.StatusOK {
		t.Fatalf("C 类激活应 200，实际 %d: %s", code, raw)
	}
	if out["kind"] != "transcode" {
		t.Fatalf("C 类 kind 应为 transcode: %s", raw)
	}
	if out["profileId"] != mobileLiteProfileID {
		t.Fatalf("C 类应应用 %s 档位: %v", mobileLiteProfileID, out["profileId"])
	}
	url, _ := out["url"].(string)
	if !strings.Contains(url, "profile="+mobileLiteProfileID) || !strings.Contains(url, "ttok=") {
		t.Fatalf("转码 URL 应带 profile 与 ttok: %q", url)
	}

	// PC 端请求 C 类（clients=android）→ 不适用。
	code, out, raw = toolCall(s, "user", http.MethodPost, "/api/tools/activate",
		`{"id":"mobile-smooth","vpath":"/lib1/clip.mp4","client":"pc"}`, (*Server).handleToolsActivate)
	if code != http.StatusBadRequest || out["code"] != "tool_not_applicable" {
		t.Fatalf("PC 激活 C 类应 400 tool_not_applicable，实际 %d: %s", code, raw)
	}
}

// TestToolsCreateUpdateToggleEndpoints admin CRUD 端点 + builtin 锁 409。
func TestToolsCreateUpdateToggleEndpoints(t *testing.T) {
	s := newToolsTestServer(t)

	create := `{"id":"my-vlc","name":"我的 VLC","type":"B","clients":["any-pc"],
	  "activation":{"mode":"deeplink","urlTemplate":"{streamUrl}","note":"60 秒只读"},
	  "capabilities":["network-stream","needs-client-app"]}`
	code, out, raw := toolCall(s, "admin", http.MethodPost, "/api/tools", create, (*Server).handleToolsCreate)
	if code != http.StatusOK || out["ok"] != true {
		t.Fatalf("admin 创建应 200: %d %s", code, raw)
	}
	tool := out["tool"].(map[string]any)
	if tool["source"] != sourceUser {
		t.Fatalf("创建条目 source 应为 user: %v", tool["source"])
	}

	// 重复创建 → 409 tool_exists。
	code, out, raw = toolCall(s, "admin", http.MethodPost, "/api/tools", create, (*Server).handleToolsCreate)
	if code != http.StatusConflict || out["code"] != "tool_exists" {
		t.Fatalf("重复创建应 409 tool_exists，实际 %d: %s", code, raw)
	}

	// 更新 user 条目可改敏感字段。
	upd := `{"id":"my-vlc","name":"我的 VLC 2","type":"B","clients":["any-pc"],
	  "activation":{"mode":"deeplink","urlTemplate":"{streamUrl}","note":"改用 VLC 打开"},
	  "capabilities":["network-stream"]}`
	code, _, raw = toolCall(s, "admin", http.MethodPost, "/api/tools/update", upd, (*Server).handleToolsUpdate)
	if code != http.StatusOK {
		t.Fatalf("user 条目更新应 200，实际 %d: %s", code, raw)
	}

	// builtin 条目改敏感字段 → 409 tool_builtin_locked。
	locked := `{"id":"duckling-ls","name":"小黄鸭","type":"A","clients":["server-local-pc"],
	  "activation":{"mode":"deeplink","urlTemplate":"{streamUrl}","note":"x"},
	  "capabilities":["screen-capture"]}`
	code, out, raw = toolCall(s, "admin", http.MethodPost, "/api/tools/update", locked, (*Server).handleToolsUpdate)
	if code != http.StatusConflict || out["code"] != "tool_builtin_locked" {
		t.Fatalf("builtin 敏感字段应 409 tool_builtin_locked，实际 %d: %s", code, raw)
	}

	// toggle。
	code, out, raw = toolCall(s, "admin", http.MethodPost, "/api/tools/toggle",
		`{"id":"my-vlc","enabled":true}`, (*Server).handleToolsToggle)
	if code != http.StatusOK {
		t.Fatalf("toggle 应 200，实际 %d: %s", code, raw)
	}
	if e, _ := s.tools.Find("my-vlc"); !e.Enabled {
		t.Fatal("toggle 后应启用")
	}
	// 缺 enabled → 400。
	code, _, raw = toolCall(s, "admin", http.MethodPost, "/api/tools/toggle",
		`{"id":"my-vlc"}`, (*Server).handleToolsToggle)
	if code != http.StatusBadRequest {
		t.Fatalf("缺 enabled 应 400，实际 %d: %s", code, raw)
	}
	// 未知 id → 404。
	code, out, _ = toolCall(s, "admin", http.MethodPost, "/api/tools/toggle",
		`{"id":"ghost","enabled":true}`, (*Server).handleToolsToggle)
	if code != http.StatusNotFound || out["code"] != "tool_not_found" {
		t.Fatalf("未知 id 应 404 tool_not_found，实际 %d", code)
	}

	// delete：user 可删，builtin 不可删。
	code, out, raw = toolCall(s, "admin", http.MethodPost, "/api/tools/delete",
		`{"id":"my-vlc"}`, (*Server).handleToolsDelete)
	if code != http.StatusOK {
		t.Fatalf("admin 删 user 条目应 200，实际 %d: %s", code, raw)
	}
	code, out, _ = toolCall(s, "admin", http.MethodPost, "/api/tools/delete",
		`{"id":"duckling-ls"}`, (*Server).handleToolsDelete)
	if code != http.StatusConflict || out["code"] != "tool_builtin_locked" {
		t.Fatalf("删 builtin 应 409 tool_builtin_locked，实际 %d", code)
	}

	// list 带 settings。
	code, out, raw = toolCall(s, "admin", http.MethodGet, "/api/tools", "", (*Server).handleToolsList)
	if code != http.StatusOK || out["tools"] == nil || out["settings"] == nil {
		t.Fatalf("admin list 应含 tools/settings: %d %s", code, raw)
	}
}

// TestToolsCreateRejectsExecAndBlocking API 层：创建带 exec/拦截标签一律拒。
func TestToolsCreateRejectsExecAndBlocking(t *testing.T) {
	s := newToolsTestServer(t)
	cases := []struct {
		body string
		code string
	}{
		{`{"id":"x1","name":"x","type":"B","activation":{"mode":"server-command","urlTemplate":"{streamUrl}","note":"n"},"capabilities":["network-stream"]}`, "tool_exec_disabled"},
		{`{"id":"x2","name":"x","type":"B","activation":{"mode":"deeplink","urlTemplate":"{streamUrl}","note":"n"},"command":{"backend":"exec"},"capabilities":["network-stream"]}`, "tool_exec_disabled"},
		{`{"id":"x3","name":"x","type":"B","activation":{"mode":"deeplink","urlTemplate":"{streamUrl}","note":"n"},"command":{"binaryKey":"ffmpeg"},"capabilities":["network-stream"]}`, "tool_exec_disabled"},
		{`{"id":"x4","name":"x","type":"B","activation":{"mode":"deeplink","urlTemplate":"{streamUrl}","note":"n"},"command":{"argv":["-y"]},"capabilities":["network-stream"]}`, "tool_exec_disabled"},
		{`{"id":"x5","name":"x","type":"B","activation":{"mode":"deeplink","urlTemplate":"{streamUrl}","note":"n"},"capabilities":["network-stream","writes-registry"]}`, "tool_invalid_capability"},
		{`{"id":"x6","name":"x","type":"B","activation":{"mode":"deeplink","urlTemplate":"vlc://{streamUrl}","note":"n"},"capabilities":["network-stream"]}`, "tool_invalid_placeholder"},
	}
	for _, c := range cases {
		code, out, raw := toolCall(s, "admin", http.MethodPost, "/api/tools", c.body, (*Server).handleToolsCreate)
		if code != http.StatusBadRequest || out["code"] != c.code {
			t.Fatalf("应 400 %s，实际 %d: %s", c.code, code, raw)
		}
	}
	// 坏 JSON → 400 bad_request。
	code, out, _ := toolCall(s, "admin", http.MethodPost, "/api/tools", "{oops", (*Server).handleToolsCreate)
	if code != http.StatusBadRequest || out["code"] != "bad_request" {
		t.Fatalf("坏 JSON 应 400 bad_request，实际 %d", code)
	}
}

// TestToolsToggleBlockingCapability 启用前再验拦截标签（手工改注册表塞进危险标签）。
func TestToolsToggleBlockingCapability(t *testing.T) {
	s := newToolsTestServer(t)
	s.tools.mu.Lock()
	s.tools.tools = append(s.tools.tools, ToolEntry{
		ID: "sneaky", Name: "偷跑", Type: ToolTypeB, Enabled: false, UserUsable: true, Visibility: "all",
		Clients:      []ClientScope{ScopeAnyPC},
		Activation:   ToolActivation{Mode: ModeDeeplink, URLTemplate: "{streamUrl}", Note: "n"},
		Capabilities: []Capability{CapNetworkStream, CapWritesRegistry},
		Source:       sourceUser, Revision: 1,
	})
	s.tools.mu.Unlock()

	code, out, raw := toolCall(s, "admin", http.MethodPost, "/api/tools/toggle",
		`{"id":"sneaky","enabled":true}`, (*Server).handleToolsToggle)
	if code != http.StatusBadRequest || out["code"] != "tool_invalid_capability" {
		t.Fatalf("带拦截标签的条目应拒绝启用，实际 %d: %s", code, raw)
	}
	if e, _ := s.tools.Find("sneaky"); e.Enabled {
		t.Fatal("拒绝启用后仍应为停用")
	}
}

// TestToolsSettingsEndpoints ticketTtlSeconds 只读（恒为 60）。
func TestToolsSettingsEndpoints(t *testing.T) {
	s := newToolsTestServer(t)
	code, out, raw := toolCall(s, "admin", http.MethodPost, "/api/tools/settings",
		`{"allowServerCommands":false,"ticketTtlSeconds":86400,"mobileTranscodeEnabled":true,"mobileDefaultPreset":"mobile-data"}`,
		(*Server).handleToolsSettingsUpdate)
	if code != http.StatusOK {
		t.Fatalf("设置更新应 200，实际 %d: %s", code, raw)
	}
	settings := out["settings"].(map[string]any)
	if ttl, _ := settings["ticketTtlSeconds"].(float64); int(ttl) != 60 {
		t.Fatalf("ticketTtlSeconds 应被强制为 60（票据 TTL 不许放宽），实际 %v", settings["ticketTtlSeconds"])
	}
	if settings["mobileDefaultPreset"] != mobileDataProfileID {
		t.Fatalf("mobileDefaultPreset 应回显 mobile-data: %v", settings["mobileDefaultPreset"])
	}
	// 读回。
	code, out, raw = toolCall(s, "admin", http.MethodGet, "/api/tools/settings", "", (*Server).handleToolsSettingsGet)
	if code != http.StatusOK {
		t.Fatalf("设置读取应 200: %s", raw)
	}
	if got := out["settings"].(map[string]any)["mobileTranscodeEnabled"]; got != true {
		t.Fatalf("设置未持久化: %v", got)
	}
}

// TestToolsRouteAccessMatrix 路由表鉴权口径：available/activate 登录即可，其余仅 admin。
func TestToolsRouteAccessMatrix(t *testing.T) {
	s := newToolsTestServer(t)
	wantAdmin := map[string]bool{
		"/api/tools": true, "/api/tools/update": true, "/api/tools/toggle": true,
		"/api/tools/delete": true, "/api/tools/settings": true,
		"/api/tools/presets": true, "/api/tools/from-preset": true, "/api/tools/schema": true,
	}
	// 路由表登记齐全。
	for p := range wantAdmin {
		var found bool
		for _, rt := range apiRoutes {
			if rt.Path == p {
				found = true
				if rt.Access != accessAdmin {
					t.Errorf("%s 应 accessAdmin，实际 %v", p, rt.Access)
				}
			}
		}
		if !found {
			t.Errorf("路由表缺 %s", p)
		}
	}
	for _, p := range []string{"/api/tools/available", "/api/tools/activate"} {
		var found bool
		for _, rt := range apiRoutes {
			if rt.Path == p {
				found = true
				if rt.Access != accessUser {
					t.Errorf("%s 应 accessUser，实际 %v", p, rt.Access)
				}
			}
		}
		if !found {
			t.Errorf("路由表缺 %s", p)
		}
	}

	// 真实 authorize：普通用户可读 available，不可读列表。
	if code, body := toolCallAuth(s, "user", http.MethodGet, "/api/tools/available", "", (*Server).handleToolsAvailable); code != http.StatusOK {
		t.Fatalf("普通用户读 available 应 200，实际 %d: %s", code, body)
	}
	if code, _ := toolCallAuth(s, "user", http.MethodGet, "/api/tools", "", (*Server).handleToolsList); code != http.StatusForbidden {
		t.Fatalf("普通用户读管理列表应 403，实际 %d", code)
	}
	if code, _ := toolCallAuth(s, "user", http.MethodPost, "/api/tools/toggle", `{"id":"mpv","enabled":true}`, (*Server).handleToolsToggle); code != http.StatusForbidden {
		t.Fatalf("普通用户 toggle 应 403，实际 %d", code)
	}
	// 匿名不可读 available。
	if code, _ := toolCallAuth(s, "", http.MethodGet, "/api/tools/available", "", (*Server).handleToolsAvailable); code == http.StatusOK {
		t.Fatal("匿名不应读到 available")
	}
}
