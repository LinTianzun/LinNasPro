package main

import (
	"encoding/json"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// ============================================================
//  门 2 / T06：服务端滤镜烧录（白名单校验 → 用户档位 → 流）
// ============================================================

func TestQualityFilterBurnWhitelistAndPersistence(t *testing.T) {
	s := newQualityTestServer(t)

	// 非管理员可一键烧录白名单滤镜。
	body := `{"vpath":"/lib0/movie.mkv","filters":[{"kind":"saturate","value":1.3},{"kind":"sharpen","value":0.3}],"client":"pc"}`
	code, out, raw := qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/filters/apply", body), (*Server).handleQualityFilterBurn)
	if code != http.StatusOK {
		t.Fatalf("filter burn: %d %s", code, raw)
	}
	if out["ok"] != true || out["burnEnabled"] != true {
		t.Fatalf("burn 应返回 ok/burnEnabled: %s", raw)
	}
	pid, _ := out["profileId"].(string)
	if !strings.HasPrefix(pid, "filter-") {
		t.Fatalf("profileId 应为 filter- 前缀, got %q", pid)
	}
	streamURL, _ := out["url"].(string)
	if !strings.Contains(streamURL, "profile="+pid) || !strings.Contains(streamURL, "vpath=") {
		t.Fatalf("url 应带 vpath/profile: %q", streamURL)
	}
	stored, err := s.profilesOf().Resolve(pid)
	if err != nil {
		t.Fatalf("烧录档位应已落库: %v", err)
	}
	if stored.Origin != "user" || len(stored.Filters) != 2 || stored.Clarity.Mode != ClarityTranscode {
		t.Fatalf("烧录档位字段不对: %+v", stored)
	}
	// 相同滤镜（顺序不同）幂等复用同一个档位。
	body2 := `{"vpath":"/lib0/other.mp4","filters":[{"kind":"sharpen","value":0.3},{"kind":"saturate","value":1.3}],"client":"android"}`
	code, out2, raw2 := qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/filters/apply", body2), (*Server).handleQualityFilterBurn)
	if code != http.StatusOK {
		t.Fatalf("second filter burn: %d %s", code, raw2)
	}
	if out2["profileId"] != pid {
		t.Fatalf("相同滤镜应复用档位: %v vs %q", out2["profileId"], pid)
	}
	// 未知滤镜被拒绝。
	code, _, _ = qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/filters/apply", `{"vpath":"/lib0/a.mp4","filters":[{"kind":"unknown","value":1}]}`), (*Server).handleQualityFilterBurn)
	if code != http.StatusBadRequest {
		t.Fatalf("未知滤镜应 400, got %d", code)
	}
	// 越界值被拒绝。
	code, _, _ = qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/filters/apply", `{"vpath":"/lib0/a.mp4","filters":[{"kind":"saturate","value":99}]}`), (*Server).handleQualityFilterBurn)
	if code != http.StatusBadRequest {
		t.Fatalf("越界滤镜应 400, got %d", code)
	}
	// 空滤镜 / 缺 vpath 被拒绝。
	for _, bad := range []string{
		`{"vpath":"/lib0/a.mp4","filters":[]}`,
		`{"filters":[{"kind":"saturate","value":1.2}]}`,
		`not json`,
	} {
		code, _, _ = qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/filters/apply", bad), (*Server).handleQualityFilterBurn)
		if code != http.StatusBadRequest {
			t.Fatalf("非法请求 %q 应 400, got %d", bad, code)
		}
	}
	// 重启后仍在。
	reloaded := newProfileRegistry(s.cfg.DataDir)
	if _, err := reloaded.Resolve(pid); err != nil {
		t.Fatalf("重启后烧录档位应仍在: %v", err)
	}
}

func TestQualityFilterBurnSpaceAttachmentURL(t *testing.T) {
	s := newQualityTestServer(t)
	attURL := "http://nas.local/api/space/attachment?id=att1&exp=1700000000&sig=abc123"
	body, _ := json.Marshal(map[string]any{
		"vpath":   attURL,
		"filters": []map[string]any{{"kind": "saturate", "value": 1.2}},
		"client":  "android",
	})
	code, out, raw := qualityCall(s, qualityReq("android", http.MethodPost, "/api/quality/filters/apply", string(body)), (*Server).handleQualityFilterBurn)
	if code != http.StatusOK {
		t.Fatalf("space attachment filter burn: %d %s", code, raw)
	}
	pid, _ := out["profileId"].(string)
	streamURL, _ := out["url"].(string)
	if strings.Contains(streamURL, "vpath=") || !strings.Contains(streamURL, "/api/space/attachment?") {
		t.Fatalf("空间附件应返回原附件直链而非 /api/stream?vpath=: %q", streamURL)
	}
	u, err := url.Parse(streamURL)
	if err != nil {
		t.Fatalf("parse stream url: %v", err)
	}
	q := u.Query()
	if q.Get("id") != "att1" || q.Get("exp") != "1700000000" || q.Get("sig") != "abc123" {
		t.Fatalf("附件签名参数应保留: %q", streamURL)
	}
	if q.Get("profile") != pid || q.Get("client") != "android" {
		t.Fatalf("附件 URL 应带 profile/client: %q", streamURL)
	}
	// 手动切档同样应返回附件直链。
	actBody, _ := json.Marshal(map[string]any{"profileId": pid, "vpath": attURL, "client": "android"})
	code, actOut, actRaw := qualityCall(s, qualityReq("android", http.MethodPost, "/api/quality/activate", string(actBody)), (*Server).handleQualityActivate)
	if code != http.StatusOK {
		t.Fatalf("space attachment activate: %d %s", code, actRaw)
	}
	actURL, _ := actOut["url"].(string)
	if strings.Contains(actURL, "/api/stream?") || !strings.Contains(actURL, "profile="+pid) {
		t.Fatalf("activate 应返回附件直链+profile: %q", actURL)
	}
}

func TestEnhanceSeedsAndLegacyProfilesMigration(t *testing.T) {
	// 模拟 v1 的旧 profiles.json：只有 5 个老种子。
	dir := t.TempDir()
	old := qualityProfileDoc{
		Version:  1,
		Settings: defaultQualitySettings(),
		Profiles: []QualityProfile{
			{ID: "original", Label: "原画", Enabled: true, UserUsable: true, Clients: []ClientScope{ScopeAnyPC, ScopeAndroid}, Clarity: ClaritySpec{Mode: ClarityDirect}, SuperRes: SuperResSpec{Mode: SRModeOff}},
			{ID: "720p", Label: "720p", Enabled: true, UserUsable: true, Clients: []ClientScope{ScopeAnyPC, ScopeAndroid}, Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, MaxHeight: 720, VideoBps: 1500000, AudioBps: 160000, Container: "frag-mp4"}, SuperRes: SuperResSpec{Mode: SRModeOff}},
			{ID: "480p", Label: "480p", Enabled: true, UserUsable: true, Clients: []ClientScope{ScopeAnyPC, ScopeAndroid}, Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 854, MaxHeight: 480, VideoBps: 800000, AudioBps: 128000, Container: "frag-mp4"}, SuperRes: SuperResSpec{Mode: SRModeOff}},
			{ID: "mobile-lite", Label: "省流", Enabled: true, UserUsable: true, Clients: []ClientScope{ScopeAnyPC, ScopeAndroid}, Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1280, MaxHeight: 720, VideoBps: 1500000, AudioBps: 128000, Container: "frag-mp4"}, SuperRes: SuperResSpec{Mode: SRModeOff}},
			{ID: "mobile-data", Label: "省流", Enabled: true, UserUsable: true, Clients: []ClientScope{ScopeAnyPC, ScopeAndroid}, Clarity: ClaritySpec{Mode: ClarityTranscode, MaxWidth: 854, MaxHeight: 480, VideoBps: 800000, AudioBps: 128000, Container: "frag-mp4"}, SuperRes: SuperResSpec{Mode: SRModeOff}},
		},
	}
	raw, _ := json.Marshal(old)
	if err := os.WriteFile(filepath.Join(dir, qualityProfilesFileName), raw, 0o600); err != nil {
		t.Fatal(err)
	}
	reg := newProfileRegistry(dir)
	list, _ := reg.List()
	if len(list) != 19 {
		t.Fatalf("旧 profiles.json 应补齐到 19 个种子, got %d", len(list))
	}
	// 补齐后版本号写回当前种子版本，之后管理员删掉的种子不再被补回来。
	if err := reg.Delete("preset-soft"); err != nil {
		t.Fatalf("delete preset-soft: %v", err)
	}
	reg2 := newProfileRegistry(dir)
	if _, err := reg2.Resolve("preset-soft"); err == nil {
		t.Fatal("管理员删除的种子在重启后不应被自动补回")
	}
	// 增强档带滤镜/轻锐化 → burnEnabled=true；original 仍为 false。
	for _, p := range list {
		pub, _ := reg2.PublicFor("user", "pc")
		for _, pp := range pub {
			if pp.ID == p.ID {
				switch p.ID {
				case "original", "720p", "480p", "mobile-lite", "mobile-data":
					if pp.BurnEnabled {
						t.Fatalf("%s 不应标记 burnEnabled", p.ID)
					}
				case "enhance-1080p", "preset-vivid":
					if !pp.BurnEnabled {
						t.Fatalf("%s 应标记 burnEnabled", p.ID)
					}
				}
			}
		}
	}
}

func TestBurnCacheKeyIncludesFiltersAndActivateFlag(t *testing.T) {
	reg := newProfileRegistry(t.TempDir())
	vivid, err := reg.Resolve("preset-vivid")
	if err != nil {
		t.Fatal(err)
	}
	orig, _ := reg.Resolve("original")
	k1 := buildCacheKeyV4(`C:\media\a.mp4`, 100, 200, "", orig)
	k2 := buildCacheKeyV4(`C:\media\a.mp4`, 100, 200, "", vivid)
	if k1 == k2 {
		t.Fatal("带滤镜档位的缓存 key 应与原画不同")
	}
	if !strings.Contains(profileSig(vivid), "") || profileSig(vivid) == profileSig(orig) {
		t.Fatal("profileSig 应区分滤镜档位")
	}
	vf := qualityVideoFilter(vivid)
	for _, want := range []string{"eq=saturation=1.3000", "unsharp=5:5:0.30", "eq=contrast=1.0800"} {
		if !strings.Contains(vf, want) {
			t.Fatalf("preset-vivid 的 -vf 缺少 %q: %s", want, vf)
		}
	}
	// activate 响应应反映 burnEnabled=true。
	s := newQualityTestServer(t)
	code, out, raw := qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/activate", `{"profileId":"enhance-1080p","vpath":"/lib0/movie.mkv","client":"pc"}`), (*Server).handleQualityActivate)
	if code != http.StatusOK {
		t.Fatalf("activate enhance: %d %s", code, raw)
	}
	if out["burnEnabled"] != true {
		t.Fatalf("enhance 档位 activate 应返回 burnEnabled=true: %s", raw)
	}
	if u, _ := out["url"].(string); !strings.Contains(u, "profile=enhance-1080p") {
		t.Fatalf("activate url 应带 profile: %q", u)
	}
	code, out, raw = qualityCall(s, qualityReq("user", http.MethodPost, "/api/quality/activate", `{"profileId":"original","vpath":"/lib0/movie.mkv","client":"pc"}`), (*Server).handleQualityActivate)
	if code != http.StatusOK || out["burnEnabled"] != false {
		t.Fatalf("original activate 应 burnEnabled=false: %d %s", code, raw)
	}
}
