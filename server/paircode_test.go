package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// T-04:配对码。这组测试锁住四件事:
//  1. 公开接口 / 局域网广播 / 公开配对页**不含任何凭据**;
//  2. 配对码短时效、单次使用、有上限;
//  3. 带码的二维码只在已登录时才能签发;
//  4. 码被当凭据用时升级成正式会话(老 App 兼容),或用 claim 换全新会话(新 App)。

func newPairTestServer(t *testing.T, globalToken string) *Server {
	t.Helper()
	dir := t.TempDir()
	return NewServer(&Config{DataDir: dir, Port: 18080, Token: globalToken})
}

// ---------- 配对码池本身 ----------

func TestPairCodeSingleUse(t *testing.T) {
	p := newPairCodeStore()
	now := time.Now()
	code := p.Mint("u1", "alice", "user", now)
	if code == "" {
		t.Fatal("Mint 应返回非空配对码")
	}
	if e, ok := p.Take(code, now); !ok {
		t.Fatal("首次使用应通过")
	} else if e.username != "alice" || e.role != "user" || e.userID != "u1" {
		t.Fatalf("配对码应绑定签发者身份,got %+v", e)
	}
	if _, ok := p.Take(code, now); ok {
		t.Fatal("同一个码第二次使用必须失败(单次使用)")
	}
	if p.Len() != 0 {
		t.Fatalf("用掉后池应为空,got %d", p.Len())
	}
}

func TestPairCodeExpires(t *testing.T) {
	p := newPairCodeStore()
	now := time.Now()
	code := p.Mint("u1", "alice", "admin", now)
	if _, ok := p.Take(code, now.Add(pairCodeTTL+time.Second)); ok {
		t.Fatal("超过 TTL 的配对码必须失效")
	}
	if p.Len() != 0 {
		t.Fatalf("过期码在 Take 时应被清掉,got %d", p.Len())
	}
}

func TestPairCodePoolIsBounded(t *testing.T) {
	p := newPairCodeStore()
	now := time.Now()
	for i := 0; i < pairCodeMaxLive*3; i++ {
		p.Mint("u1", "alice", "admin", now)
	}
	if n := p.Len(); n > pairCodeMaxLive {
		t.Fatalf("配对码池应被限制在 %d 以内,got %d", pairCodeMaxLive, n)
	}
}

func TestPairCodeEmptyNeverMatches(t *testing.T) {
	p := newPairCodeStore()
	if _, ok := p.Take("", time.Now()); ok {
		t.Fatal("空码不应通过")
	}
}

// ---------- payload 里不能有凭据 ----------

func TestPairInfoForCarriesNoCredential(t *testing.T) {
	const global = "global-admin-token-please-hide"
	s := newPairTestServer(t, global)

	info := s.PairInfoFor("")
	if info.Token != "" || info.Code != "" {
		t.Fatalf("公开 payload 不得携带凭据,got token=%q code=%q", info.Token, info.Code)
	}
	if strings.Contains(info.URI, "token=") || strings.Contains(info.URI, "code=") {
		t.Fatalf("公开 URI 不得携带凭据: %s", info.URI)
	}
	if strings.Contains(info.URI, global) {
		t.Fatal("公开 URI 泄漏了全局访问令牌")
	}
	if info.ExpiresIn != 0 {
		t.Fatalf("无凭据 payload 的 expiresIn 应为 0,got %d", info.ExpiresIn)
	}
}

func TestPairInfoForConnectCarriesShortLivedCode(t *testing.T) {
	const global = "global-admin-token-please-hide"
	s := newPairTestServer(t, global)

	info := s.PairInfoForConnect("", "u1", "alice", "user")
	if info.Code == "" || info.Token != info.Code {
		t.Fatalf("connect payload 应带同一枚配对码,got code=%q token=%q", info.Code, info.Token)
	}
	if info.Code == global {
		t.Fatal("配对码不得等于全局访问令牌")
	}
	if info.ExpiresIn != int(pairCodeTTL/time.Second) {
		t.Fatalf("expiresIn 应为 %d,got %d", int(pairCodeTTL/time.Second), info.ExpiresIn)
	}
	for _, want := range []string{"code=" + info.Code, "token=" + info.Code} {
		if !strings.Contains(info.URI, want) {
			t.Fatalf("URI 应含 %s,got %s", want, info.URI)
		}
	}
	if strings.Contains(info.URI, global) {
		t.Fatal("二维码里不得出现全局访问令牌")
	}
}

// ---------- 公开端点实测 ----------

func TestPublicPairEndpointsExposeNoToken(t *testing.T) {
	const global = "global-admin-token-please-hide"
	s := newPairTestServer(t, global)
	h := s.Handler()

	// GET /api/pair(公开 JSON)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/pair", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /api/pair = %d, want 200", rec.Code)
	}
	if strings.Contains(rec.Body.String(), global) {
		t.Fatal("/api/pair 响应里出现了全局访问令牌")
	}
	var info PairInfo
	if err := json.Unmarshal(rec.Body.Bytes(), &info); err != nil {
		t.Fatalf("解析 /api/pair 失败: %v", err)
	}
	if info.Token != "" || info.Code != "" {
		t.Fatalf("/api/pair 不应带凭据,got token=%q code=%q", info.Token, info.Code)
	}

	// GET /pair(公开配对页)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/pair", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /pair = %d, want 200", rec.Code)
	}
	body := rec.Body.String()
	if strings.Contains(body, global) {
		t.Fatal("公开配对页里出现了全局访问令牌")
	}
	if strings.Contains(body, "访问令牌") {
		t.Fatal("公开配对页不应再展示访问令牌")
	}
}

// 「扫码直连」二维码必须已登录才能签发,否则等于把凭据公开给同网段。
func TestPairQRConnectRequiresAuth(t *testing.T) {
	const global = "global-admin-token-please-hide"
	s := newPairTestServer(t, global)
	h := s.Handler()

	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/pair/qr/connect", nil))
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("未登录请求 /api/pair/qr/connect = %d, want 401", rec.Code)
	}

	rec = httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/pair/qr/connect", nil)
	req.Header.Set("X-Token", global)
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("已登录请求 /api/pair/qr/connect = %d, want 200", rec.Code)
	}
	if ct := rec.Header().Get("Content-Type"); ct != "image/png" {
		t.Fatalf("应为 PNG,got %q", ct)
	}
	if cc := rec.Header().Get("Cache-Control"); cc != "no-store" {
		t.Fatalf("含配对码的二维码必须 no-store,got %q", cc)
	}
}

// 公开的 /api/pair/qr 只渲染地址,不含凭据。
func TestPairQRPublicHasNoCredential(t *testing.T) {
	s := newPairTestServer(t, "global-admin-token-please-hide")
	rec := httptest.NewRecorder()
	s.handlePairQR(rec, httptest.NewRequest(http.MethodGet, "/api/pair/qr?size=128", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /api/pair/qr = %d, want 200", rec.Code)
	}
	if s.pairCodeStoreOf().Len() != 0 {
		t.Fatal("公开的二维码渲染不应签发任何配对码")
	}
}

// ---------- 换会话 ----------

func TestPairClaimExchangesCodeForSession(t *testing.T) {
	s := newPairTestServer(t, "global-admin-token-please-hide")
	// N-10 起配对码签发者必须是**真实存在且未停用**的账号(见 resolveSessionIdentity),
	// 所以这里建真用户并用它的真实 ID 签码,而不是编一个 "u1"。
	alice, err := s.auth.CreateUser("alice", "alice-pw", "user")
	if err != nil {
		t.Fatalf("创建 alice 失败: %v", err)
	}
	code := s.pairCodeStoreOf().Mint(alice.ID, "alice", "user", time.Now())

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodPost, "/api/pair/claim",
		strings.NewReader(`{"code":"`+code+`"}`))
	s.handlePairClaim(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("claim = %d %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		Token              string `json:"token"`
		Username           string `json:"username"`
		Role               string `json:"role"`
		MustChangePassword bool   `json:"mustChangePassword"`
		MultiUser          bool   `json:"multiUser"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("解析 claim 响应失败: %v", err)
	}
	if resp.Token == "" || resp.Token == code {
		t.Fatalf("claim 应返回**全新** token(与配对码不同),got %q(code=%q)", resp.Token, code)
	}
	if resp.Username != "alice" || resp.Role != "user" {
		t.Fatalf("会话身份应来自配对码签发者,got %+v", resp)
	}
	// 手机端要一次写全套会话:这两个字段缺失会让多用户配对后仍弹登录页。
	// 这里已经建了 alice(多用户模式),所以 multiUser 必须为 true;
	// alice 用的是自定义密码(非默认),mustChangePassword 应为 false。
	if !resp.MultiUser || resp.MustChangePassword {
		t.Fatalf("建了 alice 后应为多用户且无需改默认密码,got %+v", resp)
	}
	if s.auth.Get(resp.Token) == nil {
		t.Fatal("claim 返回的 token 应能查到会话")
	}

	// 同一枚码不能再用
	rec = httptest.NewRecorder()
	s.handlePairClaim(rec, httptest.NewRequest(http.MethodPost, "/api/pair/claim",
		strings.NewReader(`{"code":"`+code+`"}`)))
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("重复 claim = %d, want 401", rec.Code)
	}
}

func TestPairClaimRejectsUnknownCode(t *testing.T) {
	s := newPairTestServer(t, "t")
	rec := httptest.NewRecorder()
	s.handlePairClaim(rec, httptest.NewRequest(http.MethodPost, "/api/pair/claim",
		strings.NewReader(`{"code":"not-a-real-code"}`)))
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("未知配对码 = %d, want 401", rec.Code)
	}
}

// 配对码的签发者账号在码被消费前被删掉/停用时,必须拒绝签发会话:
// 否则会给手机发一把当场就失效的钥匙(表现为「配对成功,马上又掉登录」)。
func TestPairClaimRejectsDeadIssuer(t *testing.T) {
	s := newPairTestServer(t, "global-admin-token-please-hide")
	// 留一个 admin,否则删掉唯一管理员会被 DeleteUser 拒绝。
	if _, err := s.auth.CreateUser("root", "root-pw", "admin"); err != nil {
		t.Fatalf("创建 root 失败: %v", err)
	}
	alice, err := s.auth.CreateUser("alice", "alice-pw", "user")
	if err != nil {
		t.Fatalf("创建 alice 失败: %v", err)
	}
	code := s.pairCodeStoreOf().Mint(alice.ID, "alice", "user", time.Now())

	// 账号被删 → 401
	if err := s.auth.DeleteUser(alice.ID); err != nil {
		t.Fatalf("删除 alice 失败: %v", err)
	}
	rec := httptest.NewRecorder()
	s.handlePairClaim(rec, httptest.NewRequest(http.MethodPost, "/api/pair/claim",
		strings.NewReader(`{"code":"`+code+`"}`)))
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("签发者已删除的配对码 = %d, want 401", rec.Code)
	}

	// 账号被停用 → 同样 401
	bob, err := s.auth.CreateUser("bob", "bob-pw", "user")
	if err != nil {
		t.Fatalf("创建 bob 失败: %v", err)
	}
	code2 := s.pairCodeStoreOf().Mint(bob.ID, "bob", "user", time.Now())
	s.auth.SetDisabled(bob.ID, true)
	rec = httptest.NewRecorder()
	s.handlePairClaim(rec, httptest.NewRequest(http.MethodPost, "/api/pair/claim",
		strings.NewReader(`{"code":"`+code2+`"}`)))
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("签发者已停用的配对码 = %d, want 401", rec.Code)
	}
}

// claim 必须能从真实 mux 访问到(公开):上面的用例直接调 handler,
// 覆盖不到「路由注册在更具体路径上、绕过 withToken」这件事。
func TestPairClaimReachableThroughMux(t *testing.T) {
	const global = "global-admin-token-please-hide"
	s := newPairTestServer(t, global)
	h := s.Handler()
	code := s.pairCodeStoreOf().Mint("", "admin", "admin", time.Now())

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodPost, "/api/pair/claim",
		strings.NewReader(`{"code":"`+code+`"}`))
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("POST /api/pair/claim 应公开可访问,got %d %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		Token string `json:"token"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil || resp.Token == "" {
		t.Fatalf("claim 应返回 token,got %q err=%v", rec.Body.String(), err)
	}

	// 换出来的 token 能直接过 withToken
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/libs", nil)
	req.Header.Set("X-Token", resp.Token)
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("claim 换来的 token 应可鉴权,got %d", rec.Code)
	}
}

// 公开的 /api/pair/qr 走真实 mux 也必须可用(配对页的 <img> 依赖它)。
func TestPairQRReachableThroughMux(t *testing.T) {
	s := newPairTestServer(t, "global-admin-token-please-hide")
	h := s.Handler()
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/pair/qr?size=128", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /api/pair/qr 应公开可访问,got %d", rec.Code)
	}
	if s.pairCodeStoreOf().Len() != 0 {
		t.Fatal("公开二维码不得签发配对码")
	}
}

// 老版本 App 会把二维码里的值原样当 token 用:服务端首次见到时升级成正式会话,
// 之后按普通会话规则管理(可吊销、受闲置/寿命约束)。
func TestPairCodeAdoptedAsSessionOnFirstUse(t *testing.T) {
	s := newPairTestServer(t, "global-admin-token-please-hide")
	h := s.Handler()
	code := s.pairCodeStoreOf().Mint("", "admin", "admin", time.Now())

	var lastSessionToken string
	call := func() int {
		rec := httptest.NewRecorder()
		req := httptest.NewRequest(http.MethodGet, "/api/libs", nil)
		req.Header.Set("X-Token", code)
		h.ServeHTTP(rec, req)
		if v := rec.Header().Get("X-Session-Token"); v != "" {
			lastSessionToken = v
		}
		return rec.Code
	}
	if got := call(); got != http.StatusOK {
		t.Fatalf("配对码首次当凭据用应放行,got %d", got)
	}
	if s.auth.Get(code) == nil {
		t.Fatal("配对码应被升级成正式会话")
	}
	if lastSessionToken == "" || lastSessionToken == code {
		t.Fatalf("首次使用配对码必须经 X-Session-Token 下发全新随机 token,got %q", lastSessionToken)
	}
	if s.auth.Get(lastSessionToken) == nil {
		t.Fatal("下发的随机会话 token 应有效")
	}
	if s.auth.sessions[sessionKey(code)] != nil {
		t.Fatal("配对码原文不得再作为会话主键")
	}
	if s.pairCodeStoreOf().Len() != 0 {
		t.Fatal("升级后配对码应已从池中移除")
	}
	if got := call(); got != http.StatusOK {
		t.Fatalf("升级后继续使用同一字符串应仍然有效(会话),got %d", got)
	}
	if got := recWithToken(h, lastSessionToken); got != http.StatusOK {
		t.Fatalf("新会话 token 应可直接使用,got %d", got)
	}

	// 可吊销:这是与「全局令牌」最大的区别。
	s.auth.Logout(code)
	if got := call(); got != http.StatusUnauthorized {
		t.Fatalf("吊销后应 401,got %d", got)
	}
	if got := recWithToken(h, lastSessionToken); got != http.StatusUnauthorized {
		t.Fatalf("吊销后新会话 token 也应 401,got %d", got)
	}
}

// recWithToken 用给定 token 调一次 /api/libs,返回状态码。
func recWithToken(h http.Handler, tok string) int {
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/libs", nil)
	req.Header.Set("X-Token", tok)
	h.ServeHTTP(rec, req)
	return rec.Code
}
