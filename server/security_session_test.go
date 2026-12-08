package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

// TestSessionPersistsAcrossRestart 验证会话落盘:服务重启后带上原来的 token 仍然有效(无需重新登录)。
func TestSessionPersistsAcrossRestart(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("admin", "pw-123456", "admin"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("admin", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	tok := sess.Token
	if tok == "" {
		t.Fatal("token 为空")
	}
	if _, err := os.Stat(filepath.Join(dir, "sessions.json")); err != nil {
		t.Fatalf("sessions.json 未落盘: %v", err)
	}

	// 模拟服务重启:同一数据目录新建 authStore
	b := newAuthStore(dir, 30)
	got := b.Get(tok)
	if got == nil {
		t.Fatal("重启后会话应仍然有效")
	}
	if got.Username != "admin" || got.Role != "admin" {
		t.Fatalf("恢复的会话信息不对: %+v", got)
	}

	// 退出登录后重启不应再恢复
	b.Logout(tok)
	c := newAuthStore(dir, 30)
	if c.Get(tok) != nil {
		t.Fatal("退出登录后会话不应被恢复")
	}
}

// TestSessionNotRestoredForDeletedUser 验证用户被删除后其会话不会被恢复。
func TestSessionNotRestoredForDeletedUser(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	u, err := a.CreateUser("bob", "pw-123456", "user")
	if err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("bob", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	tok := sess.Token
	if err := a.DeleteUser(u.ID); err != nil {
		t.Fatalf("DeleteUser: %v", err)
	}
	b := newAuthStore(dir, 30)
	if b.Get(tok) != nil {
		t.Fatal("已删除用户的会话不应被恢复")
	}
}

// TestSessionFileStoresHashOnly 验证 sessions.json 不再落盘原始 token,
// 只保存 sha256 摘要;旧格式(明文 token)会在启动时自动迁移。
func TestSessionFileStoresHashOnly(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("dave", "pw-123456", "user"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("dave", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	raw, err := os.ReadFile(filepath.Join(dir, "sessions.json"))
	if err != nil {
		t.Fatalf("读取 sessions.json: %v", err)
	}
	if strings.Contains(string(raw), sess.Token) {
		t.Fatal("sessions.json 不应包含原始 token")
	}
	if !strings.Contains(string(raw), sessionKey(sess.Token)) {
		t.Fatal("sessions.json 应包含 token 的 sha256 摘要")
	}

	// 旧格式迁移:手写一份带明文 token 的文件,重启后应可登录且被改写为哈希
	uraw, err := os.ReadFile(filepath.Join(dir, "users.json"))
	if err != nil {
		t.Fatalf("读取 users.json: %v", err)
	}
	var udoc struct {
		Users []User `json:"users"`
	}
	if err := json.Unmarshal(uraw, &udoc); err != nil || len(udoc.Users) == 0 {
		t.Fatalf("解析 users.json: %v", err)
	}
	legacy := `{"sessions":[{"token":"legacy-token-abc","userId":"` + udoc.Users[0].ID + `","username":"dave","role":"user","ip":"127.0.0.1","created":1,"lastSeen":` + strconv.FormatInt(time.Now().Unix(), 10) + `}]}`
	if err := os.WriteFile(filepath.Join(dir, "sessions.json"), []byte(legacy), 0o600); err != nil {
		t.Fatalf("写入旧格式: %v", err)
	}
	b := newAuthStore(dir, 30)
	if b.Get("legacy-token-abc") == nil {
		t.Fatal("旧格式会话应迁移后仍然有效")
	}
	raw, _ = os.ReadFile(filepath.Join(dir, "sessions.json"))
	if strings.Contains(string(raw), "legacy-token-abc") {
		t.Fatal("旧格式明文 token 应被迁移为哈希")
	}
}

// TestSessionIdleExpiryStillApplies 验证持久化不会绕过闲置超时:超时后会话失效。
func TestSessionIdleExpiryStillApplies(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("carol", "pw-123456", "user"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("carol", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	a.mu.Lock()
	a.sessions[sessionKey(sess.Token)].LastSeen = time.Now().Add(-31 * time.Minute).Unix()
	a.mu.Unlock()
	if a.Get(sess.Token) != nil {
		t.Fatal("超过闲置时长的会话应失效")
	}
}

// TestSessionAbsoluteLifetime 验证会话超过绝对存活上限后失效——即使一直活跃。
// 这是「被盗 token 只要持续请求就永不过期」的兜底:idle 只看 LastSeen,maxAge 看 Created。
func TestSessionAbsoluteLifetime(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	a.SetMaxAge(1)
	if _, err := a.CreateUser("dave", "pw-123456", "user"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("dave", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	if a.Get(sess.Token) == nil {
		t.Fatal("刚登录的会话应有效")
	}
	// 只把 Created 拨到 2 天前,LastSeen 保持刚才——排除闲置超时,只测绝对上限。
	a.mu.Lock()
	a.sessions[sessionKey(sess.Token)].Created = time.Now().Add(-48 * time.Hour).Unix()
	a.mu.Unlock()
	if a.Get(sess.Token) != nil {
		t.Fatal("超过绝对存活上限的会话应失效(即使一直活跃)")
	}
}

// TestSessionMaxAgeZeroMeansUnlimited 验证 sessionMaxDays=0 表示不限制。
func TestSessionMaxAgeZeroMeansUnlimited(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	a.SetMaxAge(0)
	if got := a.MaxAgeDays(); got != 0 {
		t.Fatalf("MaxAgeDays = %d, want 0", got)
	}
	if _, err := a.CreateUser("erin", "pw-123456", "user"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("erin", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	a.mu.Lock()
	a.sessions[sessionKey(sess.Token)].Created = time.Now().Add(-3650 * 24 * time.Hour).Unix()
	a.mu.Unlock()
	if a.Get(sess.Token) == nil {
		t.Fatal("maxAge=0 时不应按绝对存活上限失效")
	}
}

// TestLegacySessionWithoutCreatedNotExpired 验证旧版落盘(没有 created 字段)的会话不被追溯判死。
func TestLegacySessionWithoutCreatedNotExpired(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	a.SetMaxAge(1)
	if _, err := a.CreateUser("frank", "pw-123456", "user"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("frank", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	a.mu.Lock()
	a.sessions[sessionKey(sess.Token)].Created = 0
	a.mu.Unlock()
	if a.Get(sess.Token) == nil {
		t.Fatal("Created=0 的旧会话不应被 maxAge 判死")
	}
}
