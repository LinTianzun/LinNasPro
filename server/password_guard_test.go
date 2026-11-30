package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

// 默认管理员(admin/admin)在改密前只能访问必要接口。
func TestDefaultAdminMustChangePasswordGuard(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, auth: newAuthStore(dir, 30)}
	if _, err := s.auth.EnsureDefaultAdmin(); err != nil {
		t.Fatalf("EnsureDefaultAdmin: %v", err)
	}
	sess, err := s.auth.Login("admin", "admin", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}

	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(http.StatusOK) }))
	call := func(method, path string) (int, map[string]any) {
		req := httptest.NewRequest(method, path, nil)
		req.Header.Set("X-Token", sess.Token)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		var body map[string]any
		_ = json.Unmarshal(rec.Body.Bytes(), &body)
		return rec.Code, body
	}

	if code, body := call(http.MethodGet, "/api/libs"); code != http.StatusForbidden || body["code"] != "password_change_required" {
		t.Fatalf("默认 admin GET /api/libs = %d %v, want 403 password_change_required", code, body)
	}
	for _, c := range []struct{ method, path string }{
		{http.MethodGet, "/api/auth/me"},
		{http.MethodPost, "/api/auth/logout"},
		{http.MethodPost, "/api/users/password"},
	} {
		if code, body := call(c.method, c.path); code != http.StatusOK {
			t.Fatalf("%s %s = %d %v, want 200", c.method, c.path, code, body)
		}
	}

	// 改密后标记清除,恢复全部权限。
	if err := s.auth.SetPassword(sess.UserID, "new-pass-123"); err != nil {
		t.Fatalf("SetPassword: %v", err)
	}
	if code, body := call(http.MethodGet, "/api/libs"); code != http.StatusOK {
		t.Fatalf("改密后 GET /api/libs = %d %v, want 200", code, body)
	}
}

// 普通账号没有 MustChangePassword 标记,不受影响。
func TestNormalUserNotBlockedByPasswordGuard(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, auth: newAuthStore(dir, 30)}
	if _, err := s.auth.CreateUser("alice", "pw-123456", "user"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := s.auth.Login("alice", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(http.StatusOK) }))
	req := httptest.NewRequest(http.MethodGet, "/api/libs", nil)
	req.Header.Set("X-Token", sess.Token)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("普通账号 GET /api/libs = %d, want 200", rec.Code)
	}
}

// 全局访问口令模式没有用户账号,不会被强制改密拦截。
func TestGlobalTokenNotBlockedByPasswordGuard(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir, Token: "global-secret"}, auth: newAuthStore(dir, 30)}
	if _, err := s.auth.EnsureDefaultAdmin(); err != nil {
		t.Fatalf("EnsureDefaultAdmin: %v", err)
	}
	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(http.StatusOK) }))
	req := httptest.NewRequest(http.MethodGet, "/api/libs", nil)
	req.Header.Set("X-Token", "global-secret")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("全局口令 GET /api/libs = %d, want 200", rec.Code)
	}
}
