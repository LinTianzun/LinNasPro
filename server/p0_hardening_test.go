package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// P0 安全收口回归测试。四条硬约束各自锁一段行为:
//
//	N-10 账号查不到就放行 → 归属无法确认的会话必须判死
//	N-07 配对码直接当会话 → 升级型会话有 24 小时硬寿命
//	N-08 全局 admin 口令无寿命 → 全局口令有 90 天硬上限
//	N-09 上传磁盘水位失败即放行 → 探测失败必须拒绝,不能当成空间充足

// ---------------------------------------------------------------------------
// N-10:账号查不到就放行
// ---------------------------------------------------------------------------

// TestUnknownUserSessionRejected:会话里带了一个不存在的用户 ID,
// 说明这条会话的归属已经无法确认(账号被删后遗留、或别处伪造),
// 必须一律判死,而不是「查不到就当没事」。
func TestUnknownUserSessionRejected(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	u, err := a.CreateUser("bob", "pw-bob-123", "user")
	if err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("bob", "pw-bob-123", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	if a.Get(sess.Token) == nil {
		t.Fatal("登录后会话应有效")
	}

	// 把用户从用户表里摘掉(模拟账号被删),会话本身还在内存里。
	a.mu.Lock()
	kept := a.users[:0]
	for _, x := range a.users {
		if x.ID != u.ID {
			kept = append(kept, x)
		}
	}
	a.users = kept
	a.mu.Unlock()

	if got := a.Get(sess.Token); got != nil {
		t.Fatal("用户已不存在时,authStore.Get 必须返回 nil")
	}
	// userDisabled 是 authorize 的纵深防线:查不到用户必须按「不可用」处理。
	if !a.userDisabled(u.ID) {
		t.Fatal("userDisabled 对查不到的用户必须返回 true(fail-closed)")
	}
	// 空 id(全局口令 / 开放模式)仍然放行,不能被 fail-closed 误伤。
	if a.userDisabled("") {
		t.Fatal("userDisabled(\"\") 必须返回 false")
	}
}

// TestDeletedUserSessionRejectedOverHTTP:端到端确认 401 而不是 200。
func TestDeletedUserSessionRejectedOverHTTP(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	u, err := a.CreateUser("bob", "pw-bob-123", "user")
	if err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	// 另留一个用户:只剩最后一个账号时系统会退回「单用户开放模式」
	// (MultiUser() 为 false,直接放行一切),那样测的就不是会话失效而是开放模式。
	if _, err := a.CreateUser("carol", "pw-carol-123", "user"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := a.Login("bob", "pw-bob-123", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	s := &Server{cfg: &Config{DataDir: dir}, auth: a, audit: newAuditLog(dir)}
	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	call := func() int {
		req := httptest.NewRequest(http.MethodGet, "/api/ls", nil)
		req.Header.Set("X-Token", sess.Token)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		return rec.Code
	}
	if got := call(); got != http.StatusOK {
		t.Fatalf("删用户前应放行, got %d", got)
	}
	a.mu.Lock()
	kept := a.users[:0]
	for _, x := range a.users {
		if x.ID != u.ID {
			kept = append(kept, x)
		}
	}
	a.users = kept
	a.mu.Unlock()
	if got := call(); got != http.StatusUnauthorized {
		t.Fatalf("用户已删除后旧会话应 401, got %d", got)
	}
}

// ---------------------------------------------------------------------------
// N-07:配对码直接当会话
// ---------------------------------------------------------------------------

// TestAdoptedSessionHasHardTTL:升级型会话(Adopted)自带 24 小时硬寿命,
// 且这条寿命与用户设置的「会话最长存活天数」无关——把 maxAge 调成 0
// (不限制)也不能让一枚曾出现在二维码里的码变成长期钥匙。
func TestAdoptedSessionHasHardTTL(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	a.SetMaxAge(0) // 用户显式设置「会话永不按天过期」
	u, err := a.CreateUser("bob", "pw-bob-123", "user")
	if err != nil {
		t.Fatalf("CreateUser: %v", err)
	}

	sess := a.AdoptSession("pair-code-abc", u.ID, "bob", "user", "127.0.0.1")
	if sess == nil {
		t.Fatal("AdoptSession 不应返回 nil")
	}
	if !sess.Adopted {
		t.Fatal("AdoptSession 产出的会话必须标记 Adopted")
	}
	// 2.0 门 1.1:会话令牌必须是全新随机串,配对码不得再当会话主键。
	if sess.Token == "" || sess.Token == "pair-code-abc" {
		t.Fatal("AdoptSession 必须签发全新随机会话 token")
	}
	if sess.TokenHash != sessionKey(sess.Token) {
		t.Fatal("会话主键必须是随机 token 的 sha256")
	}
	if a.sessions[sessionKey("pair-code-abc")] != nil {
		t.Fatal("配对码原文不得作为会话主键登记")
	}
	// 幂等:同一个码再调一次,拿回的是同一个会话。
	if again := a.AdoptSession("pair-code-abc", u.ID, "bob", "user", "127.0.0.1"); again == nil || again.TokenHash != sess.TokenHash {
		t.Fatal("AdoptSession 必须幂等")
	}
	// 新会话 token 有效。
	if a.Get(sess.Token) == nil {
		t.Fatal("新会话 token 应有效")
	}
	// 24 小时内原配对码作为兼容别名也有效。
	if a.Get("pair-code-abc") == nil {
		t.Fatal("24 小时内的升级型会话应有效")
	}
	// 超过 24 小时后必须判死,即便 maxAge = 0。
	a.mu.Lock()
	s := a.sessions[sess.TokenHash]
	if s == nil {
		a.mu.Unlock()
		t.Fatal("会话丢失")
	}
	s.Created = time.Now().Add(-adoptedSessionTTL - time.Minute).Unix()
	al := a.adoptedAliases[sessionKey("pair-code-abc")]
	if al == nil {
		a.mu.Unlock()
		t.Fatal("兼容别名丢失")
	}
	al.Expires = time.Now().Add(-time.Second).Unix()
	a.mu.Unlock()
	if a.Get("pair-code-abc") != nil {
		t.Fatalf("超过 %v 的升级型会话必须失效", adoptedSessionTTL)
	}
	if a.Get(sess.Token) != nil {
		t.Fatalf("超过 %v 的升级型会话 token 也必须失效", adoptedSessionTTL)
	}
}

// TestNormalSessionNotAffectedByAdoptedTTL:普通登录会话不该被 24 小时硬限误伤。
func TestNormalSessionNotAffectedByAdoptedTTL(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("bob", "pw-bob-123", "user"); err != nil {
		t.Fatal(err)
	}
	sess, err := a.Login("bob", "pw-bob-123", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	a.mu.Lock()
	s := a.sessions[sessionKey(sess.Token)]
	if s == nil {
		a.mu.Unlock()
		t.Fatal("会话丢失")
	}
	s.Created = time.Now().Add(-adoptedSessionTTL - time.Minute).Unix()
	a.mu.Unlock()
	if a.Get(sess.Token) == nil {
		t.Fatal("普通登录会话不应被 adoptedSessionTTL 判死")
	}
}

// ---------------------------------------------------------------------------
// N-08:全局 admin 口令无寿命
// ---------------------------------------------------------------------------

// TestGlobalTokenExpiresAfterMaxAge:全局口令超过 90 天后必须被拒。
func TestGlobalTokenExpiresAfterMaxAge(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("bob", "pw-bob-123", "user"); err != nil {
		t.Fatal(err)
	}
	s := &Server{
		cfg:   &Config{DataDir: dir, Token: "global-token", TokenSetAt: time.Now().Add(-globalTokenMaxAge - time.Hour).Unix()},
		auth:  a,
		audit: newAuditLog(dir),
	}
	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	req := httptest.NewRequest(http.MethodGet, "/api/ls", nil)
	req.Header.Set("X-Token", "global-token")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("超期全局口令应 401, got %d", rec.Code)
	}
}

// TestGlobalTokenWithinMaxAgeStillWorks:没过期的全局口令照常放行。
func TestGlobalTokenWithinMaxAgeStillWorks(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("bob", "pw-bob-123", "user"); err != nil {
		t.Fatal(err)
	}
	s := &Server{
		cfg:   &Config{DataDir: dir, Token: "global-token", TokenSetAt: time.Now().Add(-24 * time.Hour).Unix()},
		auth:  a,
		audit: newAuditLog(dir),
	}
	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	req := httptest.NewRequest(http.MethodGet, "/api/ls", nil)
	req.Header.Set("X-Token", "global-token")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("未超期全局口令应放行, got %d", rec.Code)
	}
}

// TestLegacyConfigWithoutTokenSetAtNotKilled:老配置没有 tokenSetAt 键,
// 升级后不能立刻把所有人踢下线。
func TestLegacyConfigWithoutTokenSetAtNotKilled(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("bob", "pw-bob-123", "user"); err != nil {
		t.Fatal(err)
	}
	s := &Server{
		cfg:   &Config{DataDir: dir, Token: "global-token"}, // TokenSetAt == 0
		auth:  a,
		audit: newAuditLog(dir),
	}
	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	req := httptest.NewRequest(http.MethodGet, "/api/ls", nil)
	req.Header.Set("X-Token", "global-token")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("签发时刻未知的老配置不应判死, got %d", rec.Code)
	}
}

// TestSettingsUpdateStampsTokenSetAt:改口令必须记录签发时刻;清空口令则清掉。
func TestSettingsUpdateStampsTokenSetAt(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("bob", "pw-bob-123", "user"); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{DataDir: dir}, auth: a, audit: newAuditLog(dir)}

	post := func(token string) {
		t.Helper()
		body, _ := json.Marshal(map[string]any{"token": token})
		req := httptest.NewRequest(http.MethodPost, "/api/settings", bytes.NewReader(body))
		rec := httptest.NewRecorder()
		s.handleSettingsUpdate(rec, req)
		if rec.Code != http.StatusOK {
			t.Fatalf("更新设置应 200, got %d: %s", rec.Code, rec.Body.String())
		}
	}

	post("brand-new-token")
	if s.cfg.TokenSetAt <= 0 {
		t.Fatal("设置口令后必须记录 tokenSetAt")
	}
	stamped := s.cfg.TokenSetAt

	post("")
	if s.cfg.Token != "" {
		t.Fatal("清空口令应生效")
	}
	if s.cfg.TokenSetAt != 0 {
		t.Fatal("清空口令后必须清掉 tokenSetAt")
	}

	post("another-token")
	if s.cfg.TokenSetAt < stamped {
		t.Fatalf("重新设口令应刷新 tokenSetAt(%d < %d)", s.cfg.TokenSetAt, stamped)
	}
}

// TestLegacyConfigMigrationStampsTokenSetAt:老配置文件升级时补签发时刻,
// 让 90 天的钟从升级这一刻开始走。
func TestLegacyConfigMigrationStampsTokenSetAt(t *testing.T) {
	dir := t.TempDir()
	legacy := []byte(`{"Token":"legacy-token","Port":52780}`)
	if err := os.WriteFile(filepath.Join(dir, configFileName), legacy, 0o600); err != nil {
		t.Fatal(err)
	}
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatalf("LoadConfig: %v", err)
	}
	if cfg.Token != "legacy-token" {
		t.Fatalf("老配置的 Token 应保留, got %q", cfg.Token)
	}
	if cfg.TokenSetAt <= 0 {
		t.Fatal("老配置升级后必须补上 tokenSetAt")
	}
	// 补写后落盘,下次启动不再重复迁移。
	raw, err := os.ReadFile(filepath.Join(dir, configFileName))
	if err != nil {
		t.Fatal(err)
	}
	var keys map[string]json.RawMessage
	if err := json.Unmarshal(raw, &keys); err != nil {
		t.Fatal(err)
	}
	if _, ok := keys["tokenSetAt"]; !ok {
		t.Fatal("迁移后必须把 tokenSetAt 落盘")
	}
}

// TestGlobalTokenNoPasswordNotStamped:没设口令的老配置不应凭空补签发时刻。
func TestGlobalTokenNoPasswordNotStamped(t *testing.T) {
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, configFileName), []byte(`{"Port":52780}`), 0o600); err != nil {
		t.Fatal(err)
	}
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatalf("LoadConfig: %v", err)
	}
	if cfg.TokenSetAt != 0 {
		t.Fatalf("未设口令时 tokenSetAt 应为 0, got %d", cfg.TokenSetAt)
	}
}

// ---------------------------------------------------------------------------
// N-09:上传磁盘水位失败即放行
// ---------------------------------------------------------------------------

// TestUploadInitRejectsWhenDiskUsageUnavailable:拿不到剩余空间时必须拒绝,
// 不能当成「空间充足」放行——否则盘写满后连索引、日志都写不进去。
func TestUploadInitRejectsWhenDiskUsageUnavailable(t *testing.T) {
	s := newUploadTestServer(t)
	// 让余量探测失败(路径在别的机器上 / 卷离线 / 权限不足)。
	orig := diskUsageFn
	diskUsageFn = func(dir string) (uint64, uint64, error) {
		return 0, 0, errors.New("模拟:无法读取磁盘余量")
	}
	t.Cleanup(func() { diskUsageFn = orig })

	body, _ := json.Marshal(map[string]any{
		"vpath": "/lib1",
		"name":  "big.bin",
		"size":  1024,
	})
	req := httptest.NewRequest(http.MethodPost, "/api/upload/init", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	s.handleUploadInit(rec, req)
	if rec.Code == http.StatusOK {
		t.Fatalf("探测不到剩余空间时不得放行, got 200: %s", rec.Body.String())
	}
	if rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("探测失败应返回 503, got %d: %s", rec.Code, rec.Body.String())
	}
}

// TestUploadInitAcceptsNormalUpload:正常路径不受影响。
func TestUploadInitAcceptsNormalUpload(t *testing.T) {
	s := newUploadTestServer(t)
	_, code, err := startTestUpload(s, "small.bin", 1024)
	if err != nil {
		t.Fatalf("正常上传不应被水位检查拦住: %v (code %d)", err, code)
	}
}

// TestUploadInitRejectsInsufficientSpace:余量不足时必须拒绝。
func TestUploadInitRejectsInsufficientSpace(t *testing.T) {
	s := newUploadTestServer(t)
	orig := diskUsageFn
	diskUsageFn = func(dir string) (uint64, uint64, error) {
		return 1 << 20, 1 << 30, nil // 只剩 1 MB
	}
	t.Cleanup(func() { diskUsageFn = orig })

	body, _ := json.Marshal(map[string]any{
		"vpath": "/lib1",
		"name":  "big.bin",
		"size":  10 << 20, // 10 MB
	})
	req := httptest.NewRequest(http.MethodPost, "/api/upload/init", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	s.handleUploadInit(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("余量不足应 400, got %d: %s", rec.Code, rec.Body.String())
	}
}
