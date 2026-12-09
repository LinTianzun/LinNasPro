package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// T-05:媒体直链鉴权从 ?token= 改为 HttpOnly Cookie(linnas_media)。
// 这组测试锁住三条边界:GET/HEAD 认 Cookie、写方法不认 Cookie(防 CSRF)、
// 老客户端仍可用 ?token= 与 X-Token(兼容与迁移)。

// newMediaCookieServer 构造一个已登录 admin 的最小 Server。
func newMediaCookieServer(t *testing.T) (*Server, *Session) {
	t.Helper()
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, auth: newAuthStore(dir, 30), audit: newAuditLog(dir)}
	if _, err := s.auth.CreateUser("admin", "pw-123456", "admin"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	sess, err := s.auth.Login("admin", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	return s, sess
}

func mediaHandler(s *Server) http.Handler {
	return s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
}

// GET 带媒体 Cookie 必须放行——这是 <video src>/<img src> 的唯一凭据。
func TestMediaCookieAllowsGet(t *testing.T) {
	s, sess := newMediaCookieServer(t)
	h := mediaHandler(s)
	for _, method := range []string{http.MethodGet, http.MethodHead} {
		req := httptest.NewRequest(method, "/api/raw?vpath=%2Flib1%2Fa.mp4", nil)
		req.AddCookie(&http.Cookie{Name: mediaCookieName, Value: sess.Token})
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != http.StatusOK {
			t.Fatalf("%s 带媒体 Cookie 应放行, got %d", method, rec.Code)
		}
	}
}

// 写方法只认 X-Token:Cookie 会被浏览器自动带上,若也认就等于开了 CSRF 口子。
func TestMediaCookieIgnoredOnWriteMethods(t *testing.T) {
	s, sess := newMediaCookieServer(t)
	h := mediaHandler(s)
	for _, method := range []string{http.MethodPost, http.MethodPut, http.MethodDelete} {
		req := httptest.NewRequest(method, "/api/delete", nil)
		req.AddCookie(&http.Cookie{Name: mediaCookieName, Value: sess.Token})
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != http.StatusUnauthorized {
			t.Fatalf("%s 仅带媒体 Cookie 应拒绝, got %d", method, rec.Code)
		}
	}
}

// 升级迁移:老浏览器只有 localStorage 里的 X-Token,首次请求应被顺手补发媒体 Cookie。
func TestMediaCookieRefilledFromHeader(t *testing.T) {
	s, sess := newMediaCookieServer(t)
	h := mediaHandler(s)
	req := httptest.NewRequest(http.MethodGet, "/api/raw?vpath=%2Flib1%2Fa.mp4", nil)
	req.Header.Set("X-Token", sess.Token)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("X-Token 请求应放行, got %d", rec.Code)
	}
	c := findCookie(rec.Result().Cookies(), mediaCookieName)
	if c == nil || c.Value != sess.Token {
		t.Fatalf("响应应补发 %s=%s, got %+v", mediaCookieName, sess.Token, rec.Result().Cookies())
	}
	if !c.HttpOnly {
		t.Fatalf("媒体 Cookie 必须是 HttpOnly")
	}
	if c.SameSite != http.SameSiteStrictMode {
		t.Fatalf("媒体 Cookie 应为 SameSite=Strict, got %v", c.SameSite)
	}
	if c.Path != "/api/" {
		t.Fatalf("媒体 Cookie Path 应为 /api/, got %q", c.Path)
	}
}

// 已有 Cookie 时不要每次响应都重发,避免响应头噪音。
func TestMediaCookieNotRepeatedWhenPresent(t *testing.T) {
	s, sess := newMediaCookieServer(t)
	h := mediaHandler(s)
	req := httptest.NewRequest(http.MethodGet, "/api/raw?vpath=%2Flib1%2Fa.mp4", nil)
	req.AddCookie(&http.Cookie{Name: mediaCookieName, Value: sess.Token})
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if c := findCookie(rec.Result().Cookies(), mediaCookieName); c != nil {
		t.Fatalf("已带 Cookie 时不应重发, got %+v", c)
	}
}

// 兼容:外部播放器 / 旧书签仍用 ?token=,不能一刀切掉。
func TestQueryTokenStillAccepted(t *testing.T) {
	s, sess := newMediaCookieServer(t)
	h := mediaHandler(s)
	req := httptest.NewRequest(http.MethodGet, "/api/raw?vpath=%2Flib1%2Fa.mp4&token="+sess.Token, nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("?token= 兼容应放行, got %d", rec.Code)
	}
}

// S7:?token= 只对 GET/HEAD 生效。写操作若也认它,URL 就能被跨站页面触发,
// 等于绕开「媒体 Cookie 只给安全方法」的 CSRF 边界。
func TestQueryTokenRejectedOnWriteMethods(t *testing.T) {
	s, sess := newMediaCookieServer(t)
	h := mediaHandler(s)
	for _, method := range []string{http.MethodPost, http.MethodPut, http.MethodDelete} {
		req := httptest.NewRequest(method, "/api/delete?token="+sess.Token, nil)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != http.StatusUnauthorized {
			t.Fatalf("%s 仅带 ?token= 应 401, got %d", method, rec.Code)
		}
	}
	// 已登录 Web 用户的写操作照旧带 X-Token,不能误伤。
	req := httptest.NewRequest(http.MethodPost, "/api/delete", nil)
	req.Header.Set("X-Token", sess.Token)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("POST X-Token 应放行, got %d", rec.Code)
	}
}

// 无效 Cookie 必须 401,且不能因为「有 Cookie」就跳过校验。
func TestMediaCookieRejectsBadToken(t *testing.T) {
	s, _ := newMediaCookieServer(t)
	h := mediaHandler(s)
	req := httptest.NewRequest(http.MethodGet, "/api/raw?vpath=%2Flib1%2Fa.mp4", nil)
	req.AddCookie(&http.Cookie{Name: mediaCookieName, Value: "forged-token"})
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("伪造 Cookie 应 401, got %d", rec.Code)
	}
}

// 登录下发、退出清除:否则退出后直链仍可被同一浏览器访问。
func TestLoginSetsAndLogoutClearsMediaCookie(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, auth: newAuthStore(dir, 30), audit: newAuditLog(dir)}
	if _, err := s.auth.CreateUser("admin", "pw-123456", "admin"); err != nil {
		t.Fatalf("CreateUser: %v", err)
	}

	loginReq := httptest.NewRequest(http.MethodPost, "/api/auth/login",
		strings.NewReader(`{"username":"admin","password":"pw-123456"}`))
	loginRec := httptest.NewRecorder()
	s.handleAuthLogin(loginRec, loginReq)
	if loginRec.Code != http.StatusOK {
		t.Fatalf("登录失败: %d %s", loginRec.Code, loginRec.Body.String())
	}
	c := findCookie(loginRec.Result().Cookies(), mediaCookieName)
	if c == nil || c.Value == "" {
		t.Fatalf("登录应下发 %s, got %+v", mediaCookieName, loginRec.Result().Cookies())
	}

	logoutReq := httptest.NewRequest(http.MethodPost, "/api/auth/logout", nil)
	logoutReq.Header.Set("X-Token", c.Value)
	logoutRec := httptest.NewRecorder()
	s.handleAuthLogout(logoutRec, logoutReq)
	cleared := findCookie(logoutRec.Result().Cookies(), mediaCookieName)
	if cleared == nil {
		t.Fatalf("退出应清除 %s, got %+v", mediaCookieName, logoutRec.Result().Cookies())
	}
	if cleared.Value != "" || cleared.MaxAge >= 0 {
		t.Fatalf("清除 Cookie 应置空且 MaxAge<0, got %+v", cleared)
	}
	if s.auth.Get(c.Value) != nil {
		t.Fatal("退出后会话应已失效")
	}
}

func findCookie(cs []*http.Cookie, name string) *http.Cookie {
	for _, c := range cs {
		if c.Name == name {
			return c
		}
	}
	return nil
}
