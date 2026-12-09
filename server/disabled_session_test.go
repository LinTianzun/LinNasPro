package main

import (
	"net/http"
	"net/http/httptest"
	"testing"
)

// S8:禁用用户必须让旧会话立即失效,重新启用后可恢复(禁用 ≠ 注销);
// 全局口令 / 单用户开放模式没有对应用户,不受影响。

func newDisabledSessionServer(t *testing.T) (*Server, *authStore, *User, *Session) {
	t.Helper()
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
	s := &Server{cfg: &Config{DataDir: dir}, auth: a, audit: newAuditLog(dir)}
	return s, a, u, sess
}

func setUserDisabled(t *testing.T, a *authStore, id string, disabled bool) {
	t.Helper()
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		t.Fatalf("user %s not found", id)
	}
	u.Disabled = disabled
	if err := a.saveLocked(); err != nil {
		t.Fatalf("saveLocked: %v", err)
	}
}

func TestDisabledUserSessionInvalidImmediately(t *testing.T) {
	s, a, u, sess := newDisabledSessionServer(t)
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
		t.Fatalf("禁用前会话应有效, got %d", got)
	}

	setUserDisabled(t, a, u.ID, true)
	if a.Get(sess.Token) != nil {
		t.Fatal("禁用后 authStore.Get 必须返回 nil")
	}
	if got := call(); got != http.StatusUnauthorized {
		t.Fatalf("禁用后旧 token 应 401, got %d", got)
	}

	// 防御纵深:authorize 自身也拒绝已禁用账号,哪怕会话是从别处直接传进来的。
	if s.authorize(&Session{UserID: u.ID, Role: "admin"}, httptest.NewRequest(http.MethodGet, "/api/ls", nil)) {
		t.Fatal("authorize 必须拒绝已禁用用户")
	}

	setUserDisabled(t, a, u.ID, false)
	if got := call(); got != http.StatusOK {
		t.Fatalf("重新启用后原会话应恢复, got %d", got)
	}
}

func TestGlobalTokenUnaffectedByUserDisable(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)
	if _, err := a.CreateUser("bob", "pw-123456", "user"); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{DataDir: dir, Token: "global-token"}, auth: a, audit: newAuditLog(dir)}
	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	req := httptest.NewRequest(http.MethodGet, "/api/ls", nil)
	req.Header.Set("X-Token", "global-token")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("单用户全局口令不应受用户禁用状态影响, got %d", rec.Code)
	}
	if s.authorize(&Session{Role: "admin"}, req) != true {
		t.Fatal("空 UserID 的全局口令会话不应被禁用检查拦住")
	}
}
