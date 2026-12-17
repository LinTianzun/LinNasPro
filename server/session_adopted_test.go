package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

// 2.0 门 1.1:配对码不再当会话主键。AdoptSession 签发全新随机会话 token,
// 配对码只登记 24h 兼容别名;别名只以 sha256 落盘,重启后仍可用。
func TestAdoptedAliasIssuesRandomTokenAndPersistsHashed(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	a.SetMaxAge(0)
	u, err := a.CreateUser("bob", "pw-bob-123", "user")
	if err != nil {
		t.Fatal(err)
	}
	const code = "pair-code-legacy-001"
	sess := a.AdoptSession(code, u.ID, "bob", "user", "10.0.0.9")
	if sess == nil || sess.Token == "" || sess.Token == code {
		t.Fatalf("必须签发全新随机 token,got %+v", sess)
	}
	if sess.TokenHash != sessionKey(sess.Token) {
		t.Fatal("会话主键必须是随机 token 的 sha256")
	}
	if a.sessions[sessionKey(code)] != nil {
		t.Fatal("配对码原文不得登记为会话主键")
	}
	al := a.adoptedAliases[sessionKey(code)]
	if al == nil || al.SessionHash != sess.TokenHash {
		t.Fatal("必须登记配对码 hash → 会话 hash 的兼容别名")
	}
	if d := time.Until(time.Unix(al.Expires, 0)); d <= 0 || d > adoptedSessionTTL+time.Minute {
		t.Fatalf("别名寿命必须为 24h,got %v", d)
	}

	// 落盘内容不得出现配对码或 token 原文,只能有它们的 hash。
	raw, err := os.ReadFile(a.sessPath)
	if err != nil {
		t.Fatal(err)
	}
	for _, secret := range []string{code, sess.Token} {
		if strings.Contains(string(raw), secret) {
			t.Fatalf("sessions.json 不得包含凭据原文")
		}
	}
	var doc sessionsDoc
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatal(err)
	}
	if len(doc.AdoptedAliases) != 1 || doc.AdoptedAliases[0].CodeHash != sessionKey(code) {
		t.Fatalf("sessions.json 应含一条 hashed 别名,got %+v", doc.AdoptedAliases)
	}

	// 重启:新 token 与旧配对码(别名)都仍然有效。
	b := newAuthStore(dir, 30)
	b.SetMaxAge(0)
	if b.Get(code) == nil {
		t.Fatal("重启后兼容别名应继续有效")
	}
	if b.Get(sess.Token) == nil {
		t.Fatal("重启后随机 token 应有效")
	}
	// 重启后会话对象的 Token 原文不落盘:Get 返回的 Token 为空,不再对外泄露。
	if got := b.Get(sess.Token); got != nil && got.Token != "" {
		t.Fatal("重启后不应恢复 token 原文")
	}
}

// 兼容别名 24h 到期后必须硬性失效;HTTP 层返回带 code 的 401 供老客户端提示升级,
// 而正式会话(若未过期)不受影响。
func TestAdoptedAliasExpiresHourHardAndSignalsUpgrade(t *testing.T) {
	s := newPairTestServer(t, "global-admin-token-please-hide")
	h := s.Handler()
	code := s.pairCodeStoreOf().Mint("", "admin", "admin", time.Now())

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/libs", nil)
	req.Header.Set("X-Token", code)
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("首次使用配对码应放行,got %d", rec.Code)
	}
	newTok := rec.Header().Get("X-Session-Token")
	if newTok == "" || newTok == code {
		t.Fatalf("首次使用必须下发全新随机 token,got %q", newTok)
	}
	if rec.Header().Get("X-Session-Upgrade") == "" {
		t.Fatal("升级响应应带升级提示头")
	}

	// 把别名拨到过期,但保持会话本身有效。
	s.auth.mu.Lock()
	al := s.auth.adoptedAliases[sessionKey(code)]
	if al == nil {
		s.auth.mu.Unlock()
		t.Fatal("别名丢失")
	}
	al.Expires = time.Now().Add(-time.Second).Unix()
	s.auth.mu.Unlock()

	rec2 := httptest.NewRecorder()
	req2 := httptest.NewRequest(http.MethodGet, "/api/libs", nil)
	req2.Header.Set("X-Token", code)
	h.ServeHTTP(rec2, req2)
	if rec2.Code != http.StatusUnauthorized {
		t.Fatalf("过期别名应 401,got %d", rec2.Code)
	}
	var body map[string]any
	if err := json.Unmarshal(rec2.Body.Bytes(), &body); err != nil {
		t.Fatal(err)
	}
	if body["code"] != "pair_code_session_expired" {
		t.Fatalf("应返回升级提示 code,got %v", body["code"])
	}
	if s.auth.IsExpiredAdoptedAlias(code) != true {
		t.Fatal("过期别名应被记录用于提示")
	}
	if s.auth.adoptedAliases[sessionKey(code)] != nil {
		t.Fatal("过期别名应被删除")
	}
	// 正式会话 token 仍然有效(别名过期不等于会话过期)。
	if got := recWithToken(h, newTok); got != http.StatusOK {
		t.Fatalf("别名过期不应影响正式会话,got %d", got)
	}
	// 正式会话自身超过 24h 后也失效(Adopted 硬寿命)。
	s.auth.mu.Lock()
	if sess := s.auth.sessions[sessionKey(newTok)]; sess != nil {
		sess.Created = time.Now().Add(-adoptedSessionTTL - time.Minute).Unix()
	}
	s.auth.mu.Unlock()
	if got := recWithToken(h, newTok); got != http.StatusUnauthorized {
		t.Fatalf("Adopted 会话超 24h 应失效,got %d", got)
	}
}

// 吊销/停用/删号都必须同时清理指向会话的兼容别名,别名不能成为绕过吊销的后门。
func TestAdoptedAliasRevocationCoverage(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	u, err := a.CreateUser("bob", "pw-bob-123", "user")
	if err != nil {
		t.Fatal(err)
	}
	adopt := func(code string) *Session {
		return a.AdoptSession(code, u.ID, "bob", "user", "10.0.0.9")
	}

	// Logout 用配对码:textOnly 的别名会话应被整体吊销,新 token 同步失效。
	s1 := adopt("code-logout-by-code")
	a.Logout("code-logout-by-code")
	if a.Get("code-logout-by-code") != nil || a.Get(s1.Token) != nil {
		t.Fatal("用配对码 Logout 必须同时吊销会话与新 token")
	}
	if a.adoptedAliases[sessionKey("code-logout-by-code")] != nil {
		t.Fatal("Logout 后别名必须清除")
	}

	// Logout 用新 token:配对码别名同步失效。
	s2 := adopt("code-logout-by-token")
	a.Logout(s2.Token)
	if a.Get("code-logout-by-token") != nil {
		t.Fatal("用新 token Logout 后配对码别名必须失效")
	}

	// Revoke(按会话 ID 前缀)也要清别名。
	s3 := adopt("code-revoke-by-id")
	s3chk := s3.ID
	if _, err := a.CreateUser("admin2", "pw-admin-123", "admin"); err != nil {
		t.Fatal(err)
	}
	caller, err := a.Login("admin2", "pw-admin-123", "127.0.0.1")
	if err != nil {
		t.Fatal(err)
	}
	if n, err := a.Revoke(s3chk, caller); err != nil || n != 1 {
		t.Fatalf("Revoke 应吊销 1 条,got n=%d err=%v", n, err)
	}
	if a.Get("code-revoke-by-id") != nil {
		t.Fatal("Revoke 后别名必须失效")
	}

	// RevokeByIP 清别名。
	s4 := adopt("code-revoke-by-ip")
	if n := a.RevokeByIP("10.0.0.9", ""); n < 1 {
		t.Fatalf("RevokeByIP 应吊销会话,got %d", n)
	}
	if a.Get("code-revoke-by-ip") != nil || a.Get(s4.Token) != nil {
		t.Fatal("RevokeByIP 后别名与会话都必须失效")
	}

	// SetDisabled 清该用户全部会话与别名。
	s5 := adopt("code-disable")
	if err := a.SetDisabled(u.ID, true); err != nil {
		t.Fatal(err)
	}
	if a.Get("code-disable") != nil || a.Get(s5.Token) != nil {
		t.Fatal("SetDisabled 后别名与会话都必须失效")
	}
	if len(a.adoptedAliases) != 0 {
		t.Fatalf("停用后别名集合应为空,got %d", len(a.adoptedAliases))
	}

	// DeleteUser 清该用户全部会话与别名。
	if err := a.SetDisabled(u.ID, false); err != nil {
		t.Fatal(err)
	}
	s6 := adopt("code-delete")
	if err := a.DeleteUser(u.ID); err != nil {
		t.Fatal(err)
	}
	if a.Get("code-delete") != nil || a.Get(s6.Token) != nil {
		t.Fatal("DeleteUser 后别名与会话都必须失效")
	}
	if len(a.adoptedAliases) != 0 {
		t.Fatalf("删号后别名集合应为空,got %d", len(a.adoptedAliases))
	}
}

// 旧版落盘格式:Adopted 会话以配对码的 hash 作为主键(没有随机 token 可用)。
// 载入时必须就地迁移成新随机会话主键 + 兼容别名,老客户端在剩余 TTL 内继续可用,
// 且新文件不再保留「码 hash 当会话主键」的旧结构。
func TestLegacyAdoptedSessionMigratedOnLoad(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	a.SetMaxAge(0)
	u, err := a.CreateUser("bob", "pw-bob-123", "user")
	if err != nil {
		t.Fatal(err)
	}
	const code = "legacy-pair-code-xyz"
	created := time.Now().Add(-time.Hour).Unix()
	legacy := sessionsDoc{Sessions: []Session{{
		TokenHash: sessionKey(code), ID: sessionKey(code)[:6],
		UserID: u.ID, Username: "bob", Role: "user",
		IP: "10.0.0.9", Created: created, LastSeen: created, Adopted: true,
	}}}
	raw, _ := json.MarshalIndent(legacy, "", "  ")
	if err := os.WriteFile(a.sessPath, raw, 0o600); err != nil {
		t.Fatal(err)
	}

	b := newAuthStore(dir, 30)
	b.SetMaxAge(0)
	if b.sessions[sessionKey(code)] != nil {
		t.Fatal("旧格式的码 hash 不得继续作为会话主键")
	}
	if len(b.sessions) != 1 {
		t.Fatalf("应迁移出 1 条会话,got %d", len(b.sessions))
	}
	al := b.adoptedAliases[sessionKey(code)]
	if al == nil {
		t.Fatal("迁移必须登记兼容别名")
	}
	if al.SessionHash == sessionKey(code) {
		t.Fatal("迁移后的会话主键必须是新的随机 hash")
	}
	// 别名剩余寿命 = 原 Created + 24h。
	if al.Expires != created+int64(adoptedSessionTTL/time.Second) {
		t.Fatalf("别名寿命应从原 Created 起算,got %d want %d", al.Expires, created+int64(adoptedSessionTTL/time.Second))
	}
	if b.Get(code) == nil {
		t.Fatal("迁移后旧配对码在剩余 TTL 内应继续可用")
	}
	// 文件已重写为新结构。
	raw2, _ := os.ReadFile(b.sessPath)
	if strings.Contains(string(raw2), code) {
		t.Fatal("重写后的 sessions.json 不得含配对码原文")
	}
	var doc sessionsDoc
	if err := json.Unmarshal(raw2, &doc); err != nil {
		t.Fatal(err)
	}
	if len(doc.AdoptedAliases) != 1 || len(doc.Sessions) != 1 || doc.Sessions[0].TokenHash == sessionKey(code) {
		t.Fatalf("旧格式应被重写为原生别名结构,got %+v", doc)
	}
	if !doc.Sessions[0].Adopted {
		t.Fatal("迁移后的会话仍应保留 Adopted 标记(24h 硬寿命)")
	}
}

// 旧格式的 Adopted 会话若本身已超 24h,载入时应直接丢弃(不得白送新寿命)。
func TestLegacyAdoptedSessionExpiredIsDroppedOnLoad(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	u, err := a.CreateUser("bob", "pw-bob-123", "user")
	if err != nil {
		t.Fatal(err)
	}
	const code = "legacy-expired-code"
	old := time.Now().Add(-adoptedSessionTTL - 2*time.Minute).Unix()
	legacy := sessionsDoc{Sessions: []Session{{
		TokenHash: sessionKey(code), ID: sessionKey(code)[:6],
		UserID: u.ID, Username: "bob", Role: "user",
		IP: "10.0.0.9", Created: old, LastSeen: old, Adopted: true,
	}}}
	raw, _ := json.Marshal(legacy)
	if err := os.WriteFile(a.sessPath, raw, 0o600); err != nil {
		t.Fatal(err)
	}
	b := newAuthStore(dir, 30)
	if b.Get(code) != nil {
		t.Fatal("超 24h 的旧 Adopted 会话载入后必须失效")
	}
	if len(b.sessions) != 0 || len(b.adoptedAliases) != 0 {
		t.Fatalf("超期旧会话应被丢弃,got sessions=%d aliases=%d", len(b.sessions), len(b.adoptedAliases))
	}
}

// 兼容别名请求应下发 X-Session-Upgrade 头;新 token 只在首次签发时可下发,
// 重启后原始 token 不落盘所以头部只带升级提示而不带 token。
func TestAdoptedAliasResponseHeaders(t *testing.T) {
	s := newPairTestServer(t, "global-admin-token-please-hide")
	h := s.Handler()
	u, err := s.auth.CreateUser("bob", "pw-bob-123", "user")
	if err != nil {
		t.Fatal(err)
	}
	const code = "header-check-code"
	sess := s.auth.AdoptSession(code, u.ID, "bob", "user", "10.0.0.9")
	if sess == nil {
		t.Fatal("AdoptSession failed")
	}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/libs", nil)
	req.Header.Set("X-Token", code)
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("别名应放行,got %d", rec.Code)
	}
	if rec.Header().Get("X-Session-Token") != sess.Token {
		t.Fatalf("首次经别名访问应可拿到新 token 头")
	}
	if rec.Header().Get("X-Session-Upgrade") == "" {
		t.Fatal("应带升级提示头")
	}

	// 模拟重启:token 原文丢失。
	s.auth.mu.Lock()
	sess.Token = ""
	s.auth.mu.Unlock()
	rec2 := httptest.NewRecorder()
	req2 := httptest.NewRequest(http.MethodGet, "/api/libs", nil)
	req2.Header.Set("X-Token", code)
	h.ServeHTTP(rec2, req2)
	if rec2.Code != http.StatusOK {
		t.Fatalf("重启后别名仍应放行,got %d", rec2.Code)
	}
	if rec2.Header().Get("X-Session-Token") != "" {
		t.Fatal("token 原文未知时不得伪造 X-Session-Token")
	}
	if rec2.Header().Get("X-Session-Upgrade") == "" {
		t.Fatal("重启后经别名访问仍应带升级提示")
	}
}

var _ = http.StatusOK
