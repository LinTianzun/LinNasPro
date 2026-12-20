package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"unicode"
)

// ============================================================
//  门 2 / T02：画质档位注册表 + API 测试
// ============================================================

func newQualityTestServer(t *testing.T) *Server {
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

func qualityReq(role, method, path, body string) *http.Request {
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	if body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	sess := &Session{Username: "tester", Role: role}
	if role == "" {
		sess.Role = "user"
	}
	return req.WithContext(withUser(req.Context(), sess))
}

func qualityCall(s *Server, req *http.Request, h func(*Server, http.ResponseWriter, *http.Request)) (int, map[string]any, string) {
	rec := httptest.NewRecorder()
	h(s, rec, req)
	var out map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &out)
	return rec.Code, out, rec.Body.String()
}

func TestProfileRegistrySeedAndPersistence(t *testing.T) {
	dir := t.TempDir()
	reg := newProfileRegistry(dir)
	list, st := reg.List()
	if len(list) != 19 {
		t.Fatalf("种子档位应为 19 个（含增强档、滤镜预设与高级滤镜预设）, got %d", len(list))
	}
	ids := map[string]bool{}
	for _, p := range list {
		ids[p.ID] = true
	}
	for _, want := range []string{
		"original", "720p", "480p", "mobile-lite", "mobile-data",
		"enhance-1080p", "enhance-2k", "enhance-4k",
		"preset-vivid", "preset-warm", "preset-film", "preset-mono", "preset-soft", "preset-sharp",
		"preset-cool", "preset-sunset", "preset-dream", "preset-noir", "preset-vintage",
	} {
		if !ids[want] {
			t.Fatalf("缺少种子档位 %s", want)
		}
	}
	if st.DefaultProfile != "original" {
		t.Fatalf("默认档位应为 original, got %q", st.DefaultProfile)
	}
	orig, err := reg.Resolve("original")
	if err != nil {
		t.Fatalf("Resolve original: %v", err)
	}
	if orig.Clarity.Mode != ClarityDirect || !orig.Enabled || !orig.UserUsable || orig.SuperRes.Mode != SRModeOff {
		t.Fatalf("original 档位约束不满足: %+v", orig)
	}
	// 首次启动应落盘 profiles.json。
	if _, err := os.Stat(filepath.Join(dir, "profiles.json")); err != nil {
		t.Fatalf("profiles.json 未生成: %v", err)
	}
	// 新增 + 更新 + 开关 + 删除 + 重新加载持久化。
	created, err := reg.Create(QualityProfile{
		Label: "夜间", Clients: []ClientScope{ScopeAnyPC},
		Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, MaxHeight: 720, VideoBps: 1200000, AudioBps: 128000, Container: "frag-mp4"},
		Filters: []FilterSpec{{Kind: FilterBrightness, Value: 0.8}, {Kind: FilterSepia, Value: 0.3}},
	})
	if err != nil {
		t.Fatalf("Create: %v", err)
	}
	if !strings.HasPrefix(created.ID, "custom-") {
		t.Fatalf("自动 id 应带 custom- 前缀, got %q", created.ID)
	}
	updated, err := reg.Update(QualityProfile{
		ID: created.ID, Label: "夜间2", Clients: []ClientScope{ScopeAnyPC},
		Clarity: created.Clarity, Filters: created.Filters, UserUsable: true,
	})
	if err != nil {
		t.Fatalf("Update: %v", err)
	}
	if updated.Revision != created.Revision+1 {
		t.Fatalf("revision 应自增, got %d -> %d", created.Revision, updated.Revision)
	}
	if _, err := reg.Toggle(created.ID, false); err != nil {
		t.Fatalf("Toggle: %v", err)
	}
	reloaded := newProfileRegistry(dir)
	p, err := reloaded.Resolve(created.ID)
	if err == nil {
		t.Fatalf("停用档位 Resolve 应报错, got %+v", p)
	}
	if _, err := reloaded.Toggle(created.ID, true); err != nil {
		t.Fatalf("Toggle on: %v", err)
	}
	if err := reloaded.Delete(created.ID); err != nil {
		t.Fatalf("Delete: %v", err)
	}
	reloaded2 := newProfileRegistry(dir)
	if _, err := reloaded2.Resolve(created.ID); err == nil {
		t.Fatal("删除后不应还能 Resolve")
	}
}

func TestProfileRegistryConstraints(t *testing.T) {
	reg := newProfileRegistry(t.TempDir())
	if err := reg.Delete("original"); err == nil {
		t.Fatal("original 不应可删除")
	}
	if _, err := reg.Toggle("original", false); err == nil {
		t.Fatal("original 不应可停用")
	}
	// original 即使提交了转码参数也会被强制归一为直出。
	upd, err := reg.Update(QualityProfile{
		ID: "original", Label: "原画", Enabled: true, UserUsable: true,
		Clients: []ClientScope{ScopeAnyPC, ScopeAndroid},
		Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, VideoBps: 1000000},
		Filters: []FilterSpec{{Kind: FilterBrightness, Value: 1.5}},
	})
	if err != nil {
		t.Fatalf("Update original: %v", err)
	}
	if upd.Clarity.Mode != ClarityDirect || len(upd.Filters) != 0 {
		t.Fatalf("original 应被强制为直出无滤镜, got %+v", upd)
	}
	// 非法字段。
	bad := []QualityProfile{
		{ID: "Bad ID", Label: "x", Clients: []ClientScope{ScopeAnyPC}},
		{ID: "ok-1", Label: "x", Clients: []ClientScope{"nope"}},
		{ID: "ok-2", Label: "x", Clients: []ClientScope{ScopeAnyPC}, Clarity: ClaritySpec{Mode: ClarityTranscode, VideoBps: 100}},
		{ID: "ok-3", Label: "x", Clients: []ClientScope{ScopeAnyPC}, Filters: []FilterSpec{{Kind: "unknown", Value: 1}}},
		{ID: "ok-4", Label: "x", Clients: []ClientScope{ScopeAnyPC}, Filters: []FilterSpec{{Kind: FilterBlur, Value: 999}}},
		{ID: "ok-5", Label: "x", Clients: []ClientScope{ScopeAnyPC}, SuperRes: SuperResSpec{Mode: SRModeAI, ModelID: "Bad ID", Scale: 2}},
		{ID: "ok-6", Label: "x", Clients: []ClientScope{ScopeAnyPC}, SuperRes: SuperResSpec{Mode: SRModeAI, ModelID: "m1", Scale: 9}},
	}
	for i, p := range bad {
		if _, err := reg.Create(p); err == nil {
			t.Errorf("非法档位 #%d 应被拒绝: %+v", i, p)
		}
	}
	// 数量上限。
	for i := 0; i < qualityMaxProfiles; i++ {
		if _, err := reg.Create(QualityProfile{
			Label: "p", Clients: []ClientScope{ScopeAnyPC},
			Clarity: ClaritySpec{Mode: ClarityDirect},
		}); err != nil {
			break
		}
	}
	if _, err := reg.Create(QualityProfile{Label: "over", Clients: []ClientScope{ScopeAnyPC}}); err == nil {
		t.Fatal("超过上限应被拒绝")
	}
}

func TestQualityProfilesAPIRoles(t *testing.T) {
	s := newQualityTestServer(t)

	// admin 拿全量字段。
	code, out, raw := qualityCall(s, qualityReq("admin", http.MethodGet, "/api/quality/profiles", ""), (*Server).handleQualityProfiles)
	if code != http.StatusOK {
		t.Fatalf("admin GET profiles: %d %s", code, raw)
	}
	profs, _ := out["profiles"].([]any)
	if len(profs) != 19 {
		t.Fatalf("admin 应看到 19 个档位, got %d", len(profs))
	}
	first, _ := profs[0].(map[string]any)
	if first["enabled"] == nil || first["userUsable"] == nil {
		t.Fatalf("admin 视图应含 enabled/userUsable 全字段: %v", first)
	}
	// 非 admin 拿脱敏视图：没有 enabled/userUsable/origin 等管理字段。
	code, out, raw = qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/profiles", ""), (*Server).handleQualityProfiles)
	if code != http.StatusOK {
		t.Fatalf("user GET profiles: %d %s", code, raw)
	}
	profs, _ = out["profiles"].([]any)
	if len(profs) != 19 {
		t.Fatalf("user 应看到 19 个档位, got %d", len(profs))
	}
	first, _ = profs[0].(map[string]any)
	if _, has := first["enabled"]; has {
		t.Fatalf("非 admin 视图不应泄露 enabled 字段: %v", first)
	}
	if first["available"] != true {
		t.Fatalf("public 视图应含 available=true: %v", first)
	}
	if first["burnEnabled"] != false {
		t.Fatalf("P0 应恒 burnEnabled=false: %v", first)
	}

	// 新增档位（admin）→ 非 admin 可见（UserUsable=true）。
	body := `{"profile":{"id":"night","label":"夜间","enabled":true,"userUsable":true,"clients":["any-pc","android"],"clarity":{"mode":"transcode","maxWidth":1280,"maxHeight":720,"videoBps":1200000,"audioBps":128000,"container":"frag-mp4"},"filters":[{"kind":"brightness","value":0.8}],"superRes":{"mode":"off"}}}`
	code, out, raw = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles", body), (*Server).handleQualityProfileCreate)
	if code != http.StatusOK {
		t.Fatalf("admin create profile: %d %s", code, raw)
	}
	if out["ok"] != true {
		t.Fatalf("create 应返回 ok: %s", raw)
	}
	// 重复 id 被拒。
	code, _, raw = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles", body), (*Server).handleQualityProfileCreate)
	if code != http.StatusBadRequest {
		t.Fatalf("重复 id 应 400, got %d %s", code, raw)
	}
	// 停用后非 admin 列表不出现，admin 仍可见。
	code, _, raw = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles/toggle", `{"id":"night","enabled":false}`), (*Server).handleQualityProfileToggle)
	if code != http.StatusOK {
		t.Fatalf("toggle: %d %s", code, raw)
	}
	_, out, _ = qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/profiles", ""), (*Server).handleQualityProfiles)
	profs, _ = out["profiles"].([]any)
	for _, p := range profs {
		if m, ok := p.(map[string]any); ok && m["id"] == "night" {
			t.Fatal("停用档位不应出现在 user 列表")
		}
	}
	// original 删除被拒。
	code, _, raw = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles/delete", `{"id":"original"}`), (*Server).handleQualityProfileDelete)
	if code != http.StatusBadRequest {
		t.Fatalf("删除 original 应 400, got %d %s", code, raw)
	}
}

func TestQualityAvailableAndActivate(t *testing.T) {
	s := newQualityTestServer(t)
	// 私有档位（UserUsable=false，仅 android）。
	body := `{"profile":{"id":"admin-4k","label":"4K","enabled":true,"userUsable":false,"clients":["android"],"clarity":{"mode":"transcode","maxWidth":3840,"maxHeight":2160,"videoBps":8000000,"audioBps":192000,"container":"frag-mp4"},"superRes":{"mode":"off"}}}`
	if code, _, raw := qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles", body), (*Server).handleQualityProfileCreate); code != http.StatusOK {
		t.Fatalf("create admin-4k: %d %s", code, raw)
	}
	// user + pc：不可见。
	_, out, _ := qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/available?client=pc", ""), (*Server).handleQualityAvailable)
	for _, p := range out["profiles"].([]any) {
		if m, ok := p.(map[string]any); ok && m["id"] == "admin-4k" {
			t.Fatal("user/pc 不应看到私有 android 档位")
		}
	}
	// admin + android：可见。
	_, out, _ = qualityCall(s, qualityReq("admin", http.MethodGet, "/api/quality/available?client=android", ""), (*Server).handleQualityAvailable)
	found := false
	for _, p := range out["profiles"].([]any) {
		if m, ok := p.(map[string]any); ok && m["id"] == "admin-4k" {
			found = true
		}
	}
	if !found {
		t.Fatal("admin/android 应看到 admin-4k")
	}
	// 非法 client。
	if code, _, raw := qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/available?client=ios", ""), (*Server).handleQualityAvailable); code != http.StatusBadRequest {
		t.Fatalf("非法 client 应 400, got %d %s", code, raw)
	}
	// user 激活私有档位 → 403 profile_not_applicable。
	code, out, raw := qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/activate", `{"profile":"admin-4k","client":"android"}`), (*Server).handleQualityActivate)
	if code != http.StatusForbidden || out["code"] != "profile_not_applicable" {
		t.Fatalf("user 激活私有档位应 403 profile_not_applicable, got %d %s", code, raw)
	}
	// 未知档位 → 404 profile_not_found。
	code, out, raw = qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/activate", `{"profile":"ghost"}`), (*Server).handleQualityActivate)
	if code != http.StatusNotFound || out["code"] != "profile_not_found" {
		t.Fatalf("未知档位应 404 profile_not_found, got %d %s", code, raw)
	}
	// user 激活 720p → 200，并写 usage log。
	code, out, raw = qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/activate", `{"vpath":"/lib1/电影 1.mp4","profileId":"720p","client":"pc"}`), (*Server).handleQualityActivate)
	if code != http.StatusOK {
		t.Fatalf("user 激活 720p 应 200, got %d %s", code, raw)
	}
	if out["kind"] != "stream" || out["url"] != "/api/stream?vpath=%2Flib1%2F%E7%94%B5%E5%BD%B1+1.mp4&profile=720p&client=pc" {
		t.Fatalf("activate 应返回 stream url: %s", raw)
	}
	if out["note"] == nil {
		t.Fatalf("activate 应返回 note: %s", raw)
	}
	usage, err := os.ReadFile(filepath.Join(s.cfg.DataDir, "quality-usage.log"))
	if err != nil || !strings.Contains(string(usage), `"profile":"720p"`) || !strings.Contains(string(usage), `"result":"ok"`) {
		t.Fatalf("应写入 quality-usage.log, err=%v content=%s", err, string(usage))
	}
	// AI 超分档位：创建允许但 activate 返回 409 superres_unavailable。
	aiBody := `{"profile":{"id":"sr-ai","label":"AI 超分","enabled":true,"userUsable":true,"clients":["any-pc"],"clarity":{"mode":"transcode","maxWidth":1920,"maxHeight":1080,"videoBps":3000000,"audioBps":192000,"container":"frag-mp4"},"superRes":{"mode":"ai","modelId":"realesrgan","scale":2}}}`
	if code, _, raw := qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles", aiBody), (*Server).handleQualityProfileCreate); code != http.StatusOK {
		t.Fatalf("create sr-ai: %d %s", code, raw)
	}
	code, out, raw = qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/activate", `{"profile":"sr-ai"}`), (*Server).handleQualityActivate)
	if code != http.StatusConflict || out["code"] != "superres_unavailable" {
		t.Fatalf("AI 档位激活应 409 superres_unavailable, got %d %s", code, raw)
	}
	// AI 档位在 available 列表里 available=false 且带 reason。
	_, out, _ = qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/available?client=pc", ""), (*Server).handleQualityAvailable)
	for _, p := range out["profiles"].([]any) {
		if m, ok := p.(map[string]any); ok && m["id"] == "sr-ai" {
			if m["available"] != false || m["reason"] == nil {
				t.Fatalf("AI 档位应 available=false 且带 reason: %v", m)
			}
		}
	}
}

func TestQualitySettingsAndSuperResEndpoints(t *testing.T) {
	s := newQualityTestServer(t)
	// admin 读全量设置。
	code, out, raw := qualityCall(s, qualityReq("admin", http.MethodGet, "/api/quality/settings", ""), (*Server).handleQualitySettingsGet)
	if code != http.StatusOK || out["defaultProfile"] != "original" {
		t.Fatalf("admin GET settings: %d %s", code, raw)
	}
	if _, has := out["superResCacheMB"]; !has {
		t.Fatalf("admin 应看到 superResCacheMB: %s", raw)
	}
	// user 只看到脱敏字段。
	_, out, _ = qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/settings", ""), (*Server).handleQualitySettingsGet)
	if _, has := out["superResCacheMB"]; has {
		t.Fatalf("user 不应看到 superResCacheMB: %v", out)
	}
	// allowSuperRes=true → 409 superres_disabled。
	code, out, raw = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/settings", `{"defaultProfile":"original","allowSuperRes":true,"superResCacheMB":512}`), (*Server).handleQualitySettingsUpdate)
	if code != http.StatusConflict || out["code"] != "superres_disabled" {
		t.Fatalf("打开超分应 409 superres_disabled, got %d %s", code, raw)
	}
	// 默认档位不存在 → 400。
	code, _, raw = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/settings", `{"defaultProfile":"ghost","allowSuperRes":false,"superResCacheMB":512}`), (*Server).handleQualitySettingsUpdate)
	if code != http.StatusBadRequest {
		t.Fatalf("默认档位不存在应 400, got %d %s", code, raw)
	}
	// 改默认档位为 720p。
	code, _, raw = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/settings", `{"defaultProfile":"720p","allowSuperRes":false,"superResCacheMB":256}`), (*Server).handleQualitySettingsUpdate)
	if code != http.StatusOK {
		t.Fatalf("设置默认 720p: %d %s", code, raw)
	}
	_, out, _ = qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/available?client=pc", ""), (*Server).handleQualityAvailable)
	if out["defaultProfile"] != "720p" {
		t.Fatalf("available 应返回 defaultProfile=720p, got %v", out["defaultProfile"])
	}
	// 默认档位停用后回落 original。
	_, _, _ = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles/toggle", `{"id":"720p","enabled":false}`), (*Server).handleQualityProfileToggle)
	_, out, _ = qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/available?client=pc", ""), (*Server).handleQualityAvailable)
	if out["defaultProfile"] != "original" {
		t.Fatalf("默认档位停用后应回落 original, got %v", out["defaultProfile"])
	}
	// superres status / generate。
	code, out, raw = qualityCall(s, qualityReq("user", http.MethodGet, "/api/quality/superres/status", ""), (*Server).handleSuperResStatus)
	if code != http.StatusOK || out["available"] != false {
		t.Fatalf("superres status: %d %s", code, raw)
	}
	code, out, raw = qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/superres/generate", `{}`), (*Server).handleSuperResGenerate)
	if code != http.StatusConflict || out["code"] != "superres_disabled" {
		t.Fatalf("superres generate 应 409, got %d %s", code, raw)
	}
}

func TestResolveStreamProfile(t *testing.T) {
	s := newQualityTestServer(t)
	req := func(role, query string) *http.Request {
		r := httptest.NewRequest(http.MethodGet, "/api/stream?vpath=/lib1/a.mp4"+query, nil)
		return r.WithContext(withUser(r.Context(), &Session{Username: "u", Role: role}))
	}
	// 默认档位 original。
	p, err := s.resolveStreamProfile(req("user", ""))
	if err != nil || p == nil || p.ID != "original" {
		t.Fatalf("默认应 original, got %+v err=%v", p, err)
	}
	// 显式 profile。
	p, err = s.resolveStreamProfile(req("user", "&profile=720p"))
	if err != nil || p == nil || p.ID != "720p" {
		t.Fatalf("显式 720p 解析失败: %+v err=%v", p, err)
	}
	// 未知 profile → profile_not_found。
	if _, err := s.resolveStreamProfile(req("user", "&profile=ghost")); err == nil {
		t.Fatal("未知 profile 应报错")
	}
	// 停用档位 → profile_disabled。
	_, _, _ = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles/toggle", `{"id":"480p","enabled":false}`), (*Server).handleQualityProfileToggle)
	if _, err := s.resolveStreamProfile(req("user", "&profile=480p")); err == nil {
		t.Fatal("停用档位应报错")
	} else if pe, ok := err.(*profileError); !ok || pe.Code != "profile_disabled" {
		t.Fatalf("停用档位应返回 profile_disabled, got %v", err)
	}
	// 旧参数映射：preset=lite → mobile-lite。
	p, err = s.resolveStreamProfile(req("user", "&tool=mobile-smooth&preset=lite"))
	if err != nil || p == nil || p.ID != "mobile-lite" {
		t.Fatalf("legacy preset=lite 应映射 mobile-lite, got %+v err=%v", p, err)
	}
	// 默认档位被停用 → 回落 original。
	_, _, _ = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/settings", `{"defaultProfile":"720p","allowSuperRes":false,"superResCacheMB":512}`), (*Server).handleQualitySettingsUpdate)
	_, _, _ = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles/toggle", `{"id":"720p","enabled":false}`), (*Server).handleQualityProfileToggle)
	p, err = s.resolveStreamProfile(req("user", ""))
	if err != nil || p == nil || p.ID != "original" {
		t.Fatalf("默认档位停用后应回落 original, got %+v err=%v", p, err)
	}
	// 非 admin 请求 userUsable=false 档位 → not applicable。
	_, _, _ = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles", `{"profile":{"id":"priv","label":"私有","enabled":true,"userUsable":false,"clients":["any-pc"],"clarity":{"mode":"transcode","maxWidth":1280,"maxHeight":720,"videoBps":1000000,"audioBps":128000,"container":"frag-mp4"},"superRes":{"mode":"off"}}}`), (*Server).handleQualityProfileCreate)
	if _, err := s.resolveStreamProfile(req("user", "&profile=priv")); err == nil {
		t.Fatal("user 请求私有档位应报错")
	} else if pe, ok := err.(*profileError); !ok || pe.Code != "profile_not_applicable" {
		t.Fatalf("应返回 profile_not_applicable, got %v", err)
	}
	if p, err := s.resolveStreamProfile(req("admin", "&profile=priv")); err != nil || p.ID != "priv" {
		t.Fatalf("admin 应可用私有档位: %+v err=%v", p, err)
	}
	// client=android 仅 android 档位。
	_, _, _ = qualityCall(s, qualityReq("admin", http.MethodPost, "/api/quality/profiles", `{"profile":{"id":"and-only","label":"安卓","enabled":true,"userUsable":true,"clients":["android"],"clarity":{"mode":"transcode","maxWidth":1280,"maxHeight":720,"videoBps":1000000,"audioBps":128000,"container":"frag-mp4"},"superRes":{"mode":"off"}}}`), (*Server).handleQualityProfileCreate)
	if _, err := s.resolveStreamProfile(req("user", "&profile=and-only&client=pc")); err == nil {
		t.Fatal("pc 请求 android 档位应报错")
	}
	if p, err := s.resolveStreamProfile(req("user", "&profile=and-only&client=android")); err != nil || p.ID != "and-only" {
		t.Fatalf("android 应可用 android 档位: %+v err=%v", p, err)
	}
}

// 全链路：非 admin 调管理接口被 authorize 403；user 可读 available；viewer 可读 available 但不可 activate。
func TestQualityAuthorizationEndToEnd(t *testing.T) {
	s := newQualityTestServer(t)
	admin, err := s.auth.CreateUser("root", "root-pw-123", "admin")
	if err != nil {
		t.Fatalf("CreateUser admin: %v", err)
	}
	user, err := s.auth.CreateUser("alice", "alice-pw-123", "user")
	if err != nil {
		t.Fatalf("CreateUser user: %v", err)
	}
	viewer, err := s.auth.CreateUser("vic", "vic-pw-123", "viewer")
	if err != nil {
		t.Fatalf("CreateUser viewer: %v", err)
	}
	_ = admin
	adminTok := s.auth.NewSession(admin.ID, admin.Username, admin.Role, "127.0.0.1")
	userTok := s.auth.NewSession(user.ID, user.Username, user.Role, "127.0.0.1")
	viewerTok := s.auth.NewSession(viewer.ID, viewer.Username, viewer.Role, "127.0.0.1")
	h := s.Handler()
	do := func(tok, method, path, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(method, path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Token", tok)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		return rec
	}
	if rec := do(adminTok.Token, http.MethodGet, "/api/quality/profiles", ""); rec.Code != http.StatusOK {
		t.Fatalf("admin GET profiles: %d %s", rec.Code, rec.Body.String())
	}
	if rec := do(userTok.Token, http.MethodPost, "/api/quality/profiles", `{"id":"x","label":"x"}`); rec.Code != http.StatusForbidden {
		t.Fatalf("user 管理档位应 403, got %d %s", rec.Code, rec.Body.String())
	}
	if rec := do(userTok.Token, http.MethodPost, "/api/quality/settings", `{"defaultProfile":"original","allowSuperRes":false,"superResCacheMB":512}`); rec.Code != http.StatusForbidden {
		t.Fatalf("user 写设置应 403, got %d %s", rec.Code, rec.Body.String())
	}
	if rec := do(userTok.Token, http.MethodGet, "/api/quality/available?client=pc", ""); rec.Code != http.StatusOK {
		t.Fatalf("user GET available: %d %s", rec.Code, rec.Body.String())
	}
	if rec := do(userTok.Token, http.MethodPost, "/api/quality/activate", `{"profile":"720p"}`); rec.Code != http.StatusOK {
		t.Fatalf("user activate 720p: %d %s", rec.Code, rec.Body.String())
	}
	if rec := do(viewerTok.Token, http.MethodGet, "/api/quality/available?client=pc", ""); rec.Code != http.StatusOK {
		t.Fatalf("viewer GET available: %d %s", rec.Code, rec.Body.String())
	}
	if rec := do(viewerTok.Token, http.MethodPost, "/api/quality/activate", `{"profile":"720p"}`); rec.Code != http.StatusForbidden {
		t.Fatalf("viewer activate 应 403, got %d %s", rec.Code, rec.Body.String())
	}
	if rec := do("", http.MethodGet, "/api/quality/available?client=pc", ""); rec.Code != http.StatusUnauthorized {
		t.Fatalf("未登录 GET available 应 401, got %d", rec.Code)
	}
}

// T09：高级滤镜预设种子（色相 / 暗角）参数与白名单校验。
func TestAdvancedFilterSeedProfiles(t *testing.T) {
	reg := newProfileRegistry(t.TempDir())
	cases := map[string]map[FilterKind]float64{
		"preset-cool":    {FilterHue: -10, FilterBrightness: 1.03, FilterContrast: 1.06, FilterSaturate: 1.1},
		"preset-sunset":  {FilterBrightness: 1.04, FilterContrast: 1.1, FilterSaturate: 1.22, FilterHue: -8, FilterSepia: 0.12, FilterVignette: 0.25},
		"preset-dream":   {FilterBrightness: 1.06, FilterSaturate: 1.15, FilterBlur: 0.5, FilterHue: 6, FilterVignette: 0.15},
		"preset-noir":    {FilterBrightness: 0.95, FilterContrast: 1.2, FilterSaturate: 0.9, FilterSharpen: 0.3, FilterVignette: 0.5},
		"preset-vintage": {FilterSepia: 0.35, FilterSaturate: 0.85, FilterContrast: 1.05, FilterHue: -5, FilterVignette: 0.3},
	}
	for id, want := range cases {
		p, err := reg.Resolve(id)
		if err != nil {
			t.Fatalf("Resolve(%s): %v", id, err)
		}
		if len(p.Filters) != len(want) {
			t.Fatalf("%s 滤镜数量 = %d want %d", id, len(p.Filters), len(want))
		}
		got := map[FilterKind]float64{}
		for _, f := range p.Filters {
			got[f.Kind] = f.Value
		}
		for kind, v := range want {
			if got[kind] != v {
				t.Errorf("%s filter %s = %v want %v", id, kind, got[kind], v)
			}
			lo, hi, ok := filterRange(kind)
			if !ok || v < lo || v > hi {
				t.Errorf("%s filter %s=%v 超出白名单区间 [%v,%v]", id, kind, v, lo, hi)
			}
		}
		if p.Clarity.Mode != ClarityTranscode || !profileNeedsQualityPipeline(p) {
			t.Errorf("%s 应走转码滤镜烧录管线", id)
		}
	}
}

// 画质档位中文展示文案的服务端唯一来源：种子档位与 /api/quality/available 下发的
// PublicProfile 都必须带非空的中文 label / note（Web 只渲染，不再本地拼译名）。
func TestQualitySeedProfilesHaveChineseDisplayText(t *testing.T) {
	reg := newProfileRegistry(t.TempDir())
	list, _ := reg.List()
	if len(list) == 0 {
		t.Fatal("种子档位为空")
	}
	hasHan := func(s string) bool {
		for _, r := range s {
			if unicode.Is(unicode.Han, r) {
				return true
			}
		}
		return false
	}
	for _, p := range list {
		if strings.TrimSpace(p.Label) == "" {
			t.Errorf("档位 %s 缺少 label", p.ID)
		} else if !hasHan(p.Label) {
			t.Errorf("档位 %s 的 label 不是中文文案: %q", p.ID, p.Label)
		}
		if strings.TrimSpace(p.Note) == "" {
			t.Errorf("档位 %s 缺少 note", p.ID)
		} else if !hasHan(p.Note) {
			t.Errorf("档位 %s 的 note 不是中文文案: %q", p.ID, p.Note)
		}
	}

	// 下发视图：pc / android、user / admin 四种组合都不得出现空 label/note 或缺 key。
	for _, client := range []string{"pc", "android"} {
		for _, role := range []string{"user", "admin"} {
			pub, def := reg.PublicFor(role, client)
			if def == "" {
				t.Fatalf("%s/%s 未返回 defaultProfile", role, client)
			}
			hasDefault := false
			for _, p := range pub {
				if p.ID == def {
					hasDefault = true
				}
				if strings.TrimSpace(p.Label) == "" || !hasHan(p.Label) {
					t.Errorf("%s/%s 档位 %s 下发 label 缺失/非中文: %q", role, client, p.ID, p.Label)
				}
				if strings.TrimSpace(p.Note) == "" || !hasHan(p.Note) {
					t.Errorf("%s/%s 档位 %s 下发 note 缺失/非中文: %q", role, client, p.ID, p.Note)
				}
			}
			if !hasDefault {
				t.Errorf("%s/%s defaultProfile=%q 不在下发列表内", role, client, def)
			}
		}
	}
}

// T08：深链 profile 查询参数归一化（trim/小写/auto、default 走默认解析）。
func TestNormalizeProfileQueryParam(t *testing.T) {
	cases := map[string]string{
		"":               "",
		"   ":            "",
		"auto":           "",
		" DEFAULT ":      "",
		"720p":           "720p",
		"  Preset-Noir ": "preset-noir",
		"MOBILE-LITE":    "mobile-lite",
	}
	for in, want := range cases {
		if got := normalizeProfileQueryParam(in); got != want {
			t.Errorf("normalizeProfileQueryParam(%q) = %q want %q", in, got, want)
		}
	}
}
