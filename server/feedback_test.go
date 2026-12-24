package main

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func newFeedbackTestServer(t *testing.T, repo, token string) (*Server, string) {
	t.Helper()
	dir := t.TempDir()
	cfg := &Config{
		DataDir:       dir,
		ServerName:    "测试 NAS",
		Port:          18080,
		FeedbackRepo:  repo,
		FeedbackToken: token,
	}
	s := &Server{
		cfg:       cfg,
		auth:      newAuthStore(dir, 30),
		startedAt: time.Now(),
	}
	gh := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"number":7,"html_url":"https://github.com/example/repo/issues/7"}`))
	}))
	t.Cleanup(gh.Close)
	s.feedbackAPIBase = gh.URL
	return s, gh.URL
}

func feedbackRequestFor(t *testing.T, s *Server, username, role, body string) *http.Request {
	t.Helper()
	if _, err := s.auth.CreateUser(username, "pw-123456", role); err != nil && !strings.Contains(err.Error(), "已存在") {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := s.auth.Login(username, "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	req := httptest.NewRequest(http.MethodPost, "/api/feedback", strings.NewReader(body))
	req.RemoteAddr = "192.168.1.20:12345"
	req.Header.Set("X-Token", sess.Token)
	return req
}

func TestNormalizeFeedbackRepo(t *testing.T) {
	ok := map[string]string{
		"owner/repo":     "owner/repo",
		"  owner/repo  ": "owner/repo",
		"https://github.com/LinTianzun/LinNasPro":     "LinTianzun/LinNasPro",
		"https://github.com/LinTianzun/LinNasPro.git": "LinTianzun/LinNasPro",
		"git@github.com:LinTianzun/LinNasPro.git":     "LinTianzun/LinNasPro",
		"github.com/LinTianzun/LinNasPro/":            "LinTianzun/LinNasPro",
	}
	for in, want := range ok {
		got, valid := normalizeFeedbackRepo(in)
		if !valid || got != want {
			t.Errorf("normalizeFeedbackRepo(%q) = (%q,%v), want (%q,true)", in, got, valid, want)
		}
	}
	for _, bad := range []string{"", "owner", "owner/repo/extra", "owner/repo?x=1", "https://evil.com/owner/repo", "owner/re po", "owner/repo#x"} {
		if got, valid := normalizeFeedbackRepo(bad); valid {
			t.Errorf("normalizeFeedbackRepo(%q) = (%q,true), want invalid", bad, got)
		}
	}
}

func TestFeedbackStatusUnconfiguredAndValidation(t *testing.T) {
	t.Setenv(feedbackRepoEnv, "")
	t.Setenv(feedbackTokenEnv, "")
	s, _ := newFeedbackTestServer(t, "", "")

	// 未配置:status 明确告知未配置,提交返回 503。
	rec := httptest.NewRecorder()
	s.handleFeedbackStatus(rec, httptest.NewRequest(http.MethodGet, "/api/feedback/status", nil))
	if rec.Code != 200 || !strings.Contains(rec.Body.String(), `"configured":false`) {
		t.Fatalf("unconfigured status = %d %s", rec.Code, rec.Body.String())
	}
	req := feedbackRequestFor(t, s, "alice", "user", `{"category":"bug","title":"页面打不开","content":"点击电影卡片后一直转圈，希望修复","platform":"web","clientVersion":"2.5.129"}`)
	rec = httptest.NewRecorder()
	s.withToken(http.HandlerFunc(s.handleFeedbackSubmit)).ServeHTTP(rec, req)
	if rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("unconfigured submit = %d %s, want 503", rec.Code, rec.Body.String())
	}

	// 配置后:校验先于 GitHub 调用。
	s.cfg.FeedbackRepo = "owner/repo"
	s.cfg.FeedbackToken = "secret-token"
	cases := []string{
		`{"category":"bad","title":"标题够长","content":"这里有足够长的描述内容","platform":"web"}`,
		`{"category":"bug","title":"a","content":"这里有足够长的描述内容","platform":"web"}`,
		`{"category":"bug","title":"标题够长","content":"太短","platform":"web"}`,
		`{"category":"bug","title":"标题够长","content":"这里有足够长的描述内容","platform":"ios"}`,
	}
	for _, body := range cases {
		req := feedbackRequestFor(t, s, "bob", "user", body)
		rec := httptest.NewRecorder()
		s.withToken(http.HandlerFunc(s.handleFeedbackSubmit)).ServeHTTP(rec, req)
		if rec.Code != http.StatusBadRequest {
			t.Errorf("validation body=%s => %d %s, want 400", body, rec.Code, rec.Body.String())
		}
	}
}

func TestFeedbackSubmitCreatesGitHubIssue(t *testing.T) {
	t.Setenv(feedbackRepoEnv, "")
	t.Setenv(feedbackTokenEnv, "")
	var gotPath, gotAuth, gotCT string
	var gotTitle, gotBody string
	gh := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.Method + " " + r.URL.Path
		gotAuth = r.Header.Get("Authorization")
		gotCT = r.Header.Get("Content-Type")
		raw, _ := io.ReadAll(r.Body)
		var payload struct {
			Title string `json:"title"`
			Body  string `json:"body"`
		}
		_ = json.Unmarshal(raw, &payload)
		gotTitle, gotBody = payload.Title, payload.Body
		w.WriteHeader(http.StatusCreated)
		_, _ = w.Write([]byte(`{"number":42,"html_url":"https://github.com/owner/repo/issues/42"}`))
	}))
	defer gh.Close()

	s, _ := newFeedbackTestServer(t, "owner/repo", "ghp_secret_token")
	s.feedbackAPIBase = gh.URL
	s.feedbackNow = func() time.Time { return time.Date(2026, 12, 24, 10, 30, 0, 0, time.UTC) }
	body := `{"category":"bug","title":"播放器\n控制条遮挡画面","content":"在 1440 宽度下控制条会盖住字幕，请帮忙看看。","contact":"alice@example.com","platform":"web","clientVersion":"2.5.129","diagnostics":"Chrome 130 / Windows 11"}`
	req := feedbackRequestFor(t, s, "alice", "user", body)
	rec := httptest.NewRecorder()
	s.withToken(http.HandlerFunc(s.handleFeedbackSubmit)).ServeHTTP(rec, req)
	if rec.Code != http.StatusCreated {
		t.Fatalf("submit = %d %s, want 201", rec.Code, rec.Body.String())
	}
	if gotPath != "POST /repos/owner/repo/issues" {
		t.Fatalf("GitHub request = %q", gotPath)
	}
	if gotAuth != "Bearer ghp_secret_token" {
		t.Fatalf("GitHub Authorization header mismatch")
	}
	if !strings.HasPrefix(gotCT, "application/json") {
		t.Fatalf("content-type = %q", gotCT)
	}
	if gotTitle != "[用户反馈][Bug] 播放器 控制条遮挡画面" {
		t.Fatalf("issue title = %q", gotTitle)
	}
	for _, want := range []string{
		"**分类**：缺陷反馈",
		"**提交者**：alice（user）",
		"**来源**：Web 管理端 2.5.129",
		"**服务端版本**：" + Version,
		"**联系方式**：alice@example.com",
		"**提交时间**：2026-12-24 10:30:00 UTC",
		"在 1440 宽度下控制条会盖住字幕",
		"### 诊断信息",
		"Chrome 130 / Windows 11",
	} {
		if !strings.Contains(gotBody, want) {
			t.Errorf("issue body missing %q\n%s", want, gotBody)
		}
	}
	if strings.Contains(gotBody, "ghp_secret_token") {
		t.Fatal("issue body must not contain GitHub token")
	}
	var resp map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &resp)
	if resp["number"] != float64(42) || resp["url"] != "https://github.com/owner/repo/issues/42" || resp["repo"] != "owner/repo" {
		t.Fatalf("response = %v", resp)
	}
}

func TestFeedbackEnvOverridesConfigAndViewerCanSubmit(t *testing.T) {
	t.Setenv(feedbackRepoEnv, "env-owner/env-repo")
	t.Setenv(feedbackTokenEnv, "env-token")
	var seenAuth, seenPath string
	gh := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		seenAuth, seenPath = r.Header.Get("Authorization"), r.URL.Path
		w.WriteHeader(http.StatusCreated)
		_, _ = w.Write([]byte(`{"number":9,"html_url":"https://github.com/env-owner/env-repo/issues/9"}`))
	}))
	defer gh.Close()
	s, _ := newFeedbackTestServer(t, "cfg-owner/cfg-repo", "cfg-token")
	s.feedbackAPIBase = gh.URL

	rec := httptest.NewRecorder()
	s.handleFeedbackStatus(rec, httptest.NewRequest(http.MethodGet, "/api/feedback/status", nil))
	var st map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &st)
	if st["repo"] != "env-owner/env-repo" || st["configured"] != true || st["tokenSource"] != "env" || st["issuesUrl"] != "https://github.com/env-owner/env-repo/issues" {
		t.Fatalf("status with env = %v", st)
	}

	req := feedbackRequestFor(t, s, "vicky", "viewer", `{"category":"feature","title":"希望支持导出笔记","content":"书单已经能导出了，希望阅读笔记也能导出 Markdown。","platform":"android","clientVersion":"2.4.151"}`)
	rec = httptest.NewRecorder()
	s.withToken(http.HandlerFunc(s.handleFeedbackSubmit)).ServeHTTP(rec, req)
	if rec.Code != http.StatusCreated {
		t.Fatalf("viewer submit = %d %s, want 201", rec.Code, rec.Body.String())
	}
	if seenAuth != "Bearer env-token" || seenPath != "/repos/env-owner/env-repo/issues" {
		t.Fatalf("env not used for GitHub call: auth=%q path=%q", seenAuth, seenPath)
	}
}

func TestFeedbackRateLimit(t *testing.T) {
	t.Setenv(feedbackRepoEnv, "")
	t.Setenv(feedbackTokenEnv, "")
	var calls int32
	gh := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		n := atomic.AddInt32(&calls, 1)
		w.WriteHeader(http.StatusCreated)
		_, _ = w.Write([]byte(`{"number":` + string(rune('0'+n)) + `,"html_url":"https://github.com/owner/repo/issues/1"}`))
	}))
	defer gh.Close()
	s, _ := newFeedbackTestServer(t, "owner/repo", "tok")
	s.feedbackAPIBase = gh.URL
	now := time.Date(2026, 12, 24, 10, 0, 0, 0, time.UTC)
	s.feedbackNow = func() time.Time { return now }
	body := `{"category":"other","title":"一条普通反馈","content":"这是一段足够长的反馈内容，用于测试限流行为。","platform":"android","clientVersion":"2.4.151"}`

	submit := func() *httptest.ResponseRecorder {
		req := feedbackRequestFor(t, s, "alice", "user", body)
		rec := httptest.NewRecorder()
		s.withToken(http.HandlerFunc(s.handleFeedbackSubmit)).ServeHTTP(rec, req)
		return rec
	}
	if rec := submit(); rec.Code != http.StatusCreated {
		t.Fatalf("first submit = %d %s", rec.Code, rec.Body.String())
	}
	rec := submit()
	if rec.Code != http.StatusTooManyRequests || rec.Header().Get("Retry-After") == "" {
		t.Fatalf("second immediate submit = %d retry=%q, want 429", rec.Code, rec.Header().Get("Retry-After"))
	}
	now = now.Add(feedbackMinInterval + time.Second)
	if rec := submit(); rec.Code != http.StatusCreated {
		t.Fatalf("submit after interval = %d %s, want 201", rec.Code, rec.Body.String())
	}
}

func TestFeedbackGitHubErrorsMappedWithoutTokenLeak(t *testing.T) {
	t.Setenv(feedbackRepoEnv, "")
	t.Setenv(feedbackTokenEnv, "")
	cases := []struct {
		name       string
		upstream   int
		headers    map[string]string
		wantStatus int
		wantSubstr string
	}{
		{"unauthorized", 401, nil, 502, "认证失败"},
		{"forbidden", 403, nil, 502, "认证失败"},
		{"notfound", 404, nil, 502, "仓库不存在"},
		{"rate-limit", 403, map[string]string{"X-RateLimit-Remaining": "0"}, 502, "过于频繁"},
		{"too-many", 429, nil, 429, "过于频繁"},
		{"server-error", 500, nil, 502, "暂时无法处理"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			gh := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				for k, v := range tc.headers {
					w.Header().Set(k, v)
				}
				w.WriteHeader(tc.upstream)
				_, _ = w.Write([]byte(`{"message":"internal secret repo detail xyz"}`))
			}))
			defer gh.Close()
			s, _ := newFeedbackTestServer(t, "owner/private-repo", "super-secret-token")
			s.feedbackAPIBase = gh.URL
			req := feedbackRequestFor(t, s, "alice", "user", `{"category":"bug","title":"一个缺陷标题","content":"这是一段足够长的缺陷描述内容。","platform":"android","clientVersion":"2.4.151"}`)
			rec := httptest.NewRecorder()
			s.withToken(http.HandlerFunc(s.handleFeedbackSubmit)).ServeHTTP(rec, req)
			if rec.Code != tc.wantStatus {
				t.Fatalf("status = %d %s, want %d", rec.Code, rec.Body.String(), tc.wantStatus)
			}
			raw := rec.Body.String()
			if !strings.Contains(raw, tc.wantSubstr) {
				t.Fatalf("body = %s, want substring %q", raw, tc.wantSubstr)
			}
			for _, secret := range []string{"super-secret-token", "internal secret repo detail"} {
				if strings.Contains(raw, secret) {
					t.Fatalf("response leaked %q: %s", secret, raw)
				}
			}
		})
	}
}

func TestSettingsFeedbackConfigUpdateAndNoTokenLeak(t *testing.T) {
	t.Setenv(feedbackRepoEnv, "")
	t.Setenv(feedbackTokenEnv, "")
	dir := t.TempDir()
	cfg := &Config{DataDir: dir, ServerName: "原名称", Port: 18080}
	s := &Server{cfg: cfg, auth: newAuthStore(dir, 30)}
	post := func(body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodPost, "/api/settings", bytes.NewReader([]byte(body)))
		rec := httptest.NewRecorder()
		s.handleSettingsUpdate(rec, req)
		return rec
	}
	rec := post(`{"feedbackRepo":"https://github.com/LinTianzun/LinNasPro.git","feedbackToken":"ghp_very_secret"}`)
	if rec.Code != 200 {
		t.Fatalf("save feedback config = %d %s", rec.Code, rec.Body.String())
	}
	if s.cfg.FeedbackRepo != "LinTianzun/LinNasPro" || s.cfg.FeedbackToken != "ghp_very_secret" {
		t.Fatalf("cfg not saved: repo=%q tokenSet=%v", s.cfg.FeedbackRepo, s.cfg.FeedbackToken != "")
	}
	if strings.Contains(rec.Body.String(), "ghp_very_secret") {
		t.Fatal("settings update response leaked token")
	}
	infoRec := httptest.NewRecorder()
	s.handleSettingsInfo(infoRec, httptest.NewRequest(http.MethodGet, "/api/settings", nil))
	infoRaw := infoRec.Body.String()
	if strings.Contains(infoRaw, "ghp_very_secret") {
		t.Fatal("settings info leaked token")
	}
	var info map[string]any
	_ = json.Unmarshal(infoRec.Body.Bytes(), &info)
	if info["feedbackRepo"] != "LinTianzun/LinNasPro" || info["feedbackTokenSet"] != true || info["feedbackConfigured"] != true || info["feedbackTokenSource"] != "config" {
		t.Fatalf("settings info feedback fields = repo:%v set:%v configured:%v source:%v", info["feedbackRepo"], info["feedbackTokenSet"], info["feedbackConfigured"], info["feedbackTokenSource"])
	}

	// 非法的仓库不能把同一请求里更早的字段改掉。
	rec = post(`{"serverName":"不应生效","feedbackRepo":"not a repo"}`)
	if rec.Code != 400 {
		t.Fatalf("invalid repo = %d %s, want 400", rec.Code, rec.Body.String())
	}
	if s.cfg.ServerName != "原名称" {
		t.Fatalf("invalid request partially mutated serverName = %q", s.cfg.ServerName)
	}
	// Token 留空表示保持不变;clearFeedbackToken 才清除。
	rec = post(`{"feedbackRepo":"LinTianzun/LinNasPro","feedbackToken":""}`)
	if rec.Code != 200 || s.cfg.FeedbackToken != "ghp_very_secret" {
		t.Fatalf("blank token should keep existing: code=%d tokenSet=%v", rec.Code, s.cfg.FeedbackToken != "")
	}
	// 仓库一旦生效即固定:改成别的仓库或清空都应被拒绝,且配置保持不变。
	rec = post(`{"feedbackRepo":"other/repo","serverName":"不应生效"}`)
	if rec.Code != http.StatusConflict || !strings.Contains(rec.Body.String(), "已固定") {
		t.Fatalf("changing fixed repo = %d %s, want 409", rec.Code, rec.Body.String())
	}
	if s.cfg.FeedbackRepo != "LinTianzun/LinNasPro" || s.cfg.ServerName != "原名称" {
		t.Fatalf("fixed repo request mutated config: repo=%q serverName=%q", s.cfg.FeedbackRepo, s.cfg.ServerName)
	}
	rec = post(`{"feedbackRepo":""}`)
	if rec.Code != http.StatusConflict || s.cfg.FeedbackRepo != "LinTianzun/LinNasPro" {
		t.Fatalf("clearing fixed repo = %d repo=%q, want 409", rec.Code, s.cfg.FeedbackRepo)
	}
	// Token 一旦生效同样固定:页面不能清除或替换。
	rec = post(`{"clearFeedbackToken":true}`)
	if rec.Code != http.StatusConflict || s.cfg.FeedbackToken != "ghp_very_secret" {
		t.Fatalf("clearing fixed token = %d tokenSet=%v, want 409 and unchanged", rec.Code, s.cfg.FeedbackToken != "")
	}
	rec = post(`{"feedbackToken":"ghp_another"}`)
	if rec.Code != http.StatusConflict || s.cfg.FeedbackToken != "ghp_very_secret" {
		t.Fatalf("replacing fixed token = %d tokenSet=%v, want 409 and unchanged", rec.Code, s.cfg.FeedbackToken != "")
	}
}

func TestFeedbackBuiltinConfigAndLock(t *testing.T) {
	t.Setenv(feedbackRepoEnv, "")
	t.Setenv(feedbackTokenEnv, "")
	oldRepo, oldHex := feedbackBuiltinRepo, feedbackBuiltinSecretHex
	defer func() {
		feedbackBuiltinRepo, feedbackBuiltinSecretHex = oldRepo, oldHex
	}()
	const builtinToken = "github_pat_builtin_secret_token"
	feedbackBuiltinRepo = "builtin-owner/builtin-repo"
	raw := []byte(builtinToken)
	for i := range raw {
		raw[i] ^= feedbackBuiltinMask[i%len(feedbackBuiltinMask)]
	}
	feedbackBuiltinSecretHex = hex.EncodeToString(raw)

	s, _ := newFeedbackTestServer(t, "", "")
	repo, token, source := s.feedbackEndpointConfig()
	if repo != "builtin-owner/builtin-repo" || token != builtinToken || source != "builtin" {
		t.Fatalf("builtin config = repo:%q tokenMatch:%v source:%q", repo, token == builtinToken, source)
	}

	// 状态接口:已就绪、来源 builtin,且绝不回显 Token。
	rec := httptest.NewRecorder()
	s.handleFeedbackStatus(rec, httptest.NewRequest(http.MethodGet, "/api/feedback/status", nil))
	if rec.Code != 200 || strings.Contains(rec.Body.String(), builtinToken) {
		t.Fatalf("feedback status = %d leaked:%v", rec.Code, strings.Contains(rec.Body.String(), builtinToken))
	}
	var st map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &st)
	if st["configured"] != true || st["repo"] != "builtin-owner/builtin-repo" || st["tokenSource"] != "builtin" {
		t.Fatalf("feedback status payload = %v", st)
	}

	// 设置接口:内置仓库与 Token 都不允许通过页面改写或清除。
	post := func(body string) *httptest.ResponseRecorder {
		r := httptest.NewRequest(http.MethodPost, "/api/settings", strings.NewReader(body))
		rr := httptest.NewRecorder()
		s.handleSettingsUpdate(rr, r)
		return rr
	}
	for _, body := range []string{
		`{"feedbackRepo":"other/repo"}`,
		`{"feedbackRepo":""}`,
		`{"feedbackToken":"other_token"}`,
		`{"clearFeedbackToken":true}`,
	} {
		rr := post(body)
		if rr.Code != http.StatusConflict {
			t.Fatalf("modifying builtin feedback via %s = %d %s, want 409", body, rr.Code, rr.Body.String())
		}
	}
	if s.cfg.FeedbackRepo != "" || s.cfg.FeedbackToken != "" {
		t.Fatalf("builtin guard mutated config: repo=%q tokenSet=%v", s.cfg.FeedbackRepo, s.cfg.FeedbackToken != "")
	}

	// 环境变量仍然优先于内置配置。
	t.Setenv(feedbackTokenEnv, "env-overrides-builtin")
	_, token, source = s.feedbackEndpointConfig()
	if token != "env-overrides-builtin" || source != "env" {
		t.Fatalf("env override builtin = tokenMatch:%v source=%q", token == "env-overrides-builtin", source)
	}
}
