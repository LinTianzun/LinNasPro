package main

import (
	"net/http"
	"net/http/httptest"
	"testing"
)

// TestAuthorizeRoleMatrix 覆盖 admin / user / viewer 三个角色对代表性接口的授权矩阵。
// 目的：把 security.go 里分散的 if 分支固化成可回归的表格，避免新增路由时漏加守卫。
func TestAuthorizeRoleMatrix(t *testing.T) {
	s := &Server{}
	cases := []struct {
		name   string
		role   string
		method string
		path   string
		want   bool
	}{
		// ---- admin：全部放行 ----
		{"admin read files", "admin", http.MethodGet, "/api/ls", true},
		{"admin delete user", "admin", http.MethodDelete, "/api/users", true},
		{"admin run organize", "admin", http.MethodPost, "/api/organize/run", true},
		{"admin maintenance", "admin", http.MethodPost, "/api/maintenance/cleanup", true},

		// ---- user：可读写文件，但不能改系统/用户 ----
		{"user read files", "user", http.MethodGet, "/api/ls", true},
		{"user delete file", "user", http.MethodPost, "/api/delete", true},
		{"user upload init", "user", http.MethodPost, "/api/upload/init", true},
		{"user change own password", "user", http.MethodPost, "/api/users/password", true},
		{"user read settings", "user", http.MethodGet, "/api/settings", true},
		{"user write settings", "user", http.MethodPost, "/api/settings", false},
		{"user list users", "user", http.MethodGet, "/api/users", false},
		{"user create user", "user", http.MethodPost, "/api/users", false},
		{"user read audit", "user", http.MethodGet, "/api/audit", false},
		{"user read libs", "user", http.MethodGet, "/api/libs", true},
		{"user add lib", "user", http.MethodPost, "/api/libs", false},
		{"user update lib", "user", http.MethodPost, "/api/libs/update", false},
		{"user fs mkdir", "user", http.MethodPost, "/api/fs/mkdir", false},
		{"user fs dirs", "user", http.MethodGet, "/api/fs/dirs", false},
		{"viewer fs dirs", "viewer", http.MethodGet, "/api/fs/dirs", false},
		{"admin fs dirs", "admin", http.MethodGet, "/api/fs/dirs", true},
		{"user clear devices", "user", http.MethodPost, "/api/devices/clear", false},
		{"user read remote", "user", http.MethodGet, "/api/remote", true},
		{"user tailscale serve", "user", http.MethodPost, "/api/remote/serve", false},
		{"user read autostart", "user", http.MethodGet, "/api/autostart", true},
		{"user set autostart", "user", http.MethodPost, "/api/autostart", false},
		{"user cleanup", "user", http.MethodPost, "/api/maintenance/cleanup", false},
		{"user read wol", "user", http.MethodGet, "/api/wol", true},
		{"user send wol", "user", http.MethodPost, "/api/wol/send", false},
		{"user read organize rules", "user", http.MethodGet, "/api/organize/rules", false},
		{"user preview organize", "user", http.MethodPost, "/api/organize/preview", false},
		{"user ack alerts", "user", http.MethodPost, "/api/alerts/ack", true},
		{"user get playback", "user", http.MethodGet, "/api/playback", true},
		{"user put playback", "user", http.MethodPost, "/api/playback", true},
		// 系统级维护接口仅管理员:重建索引 / 对账 / 操作服务器本机设置页
		{"user reindex", "user", http.MethodPost, "/api/reindex", false},
		{"user index refresh", "user", http.MethodPost, "/api/index/refresh", false},
		{"user open system settings", "user", http.MethodPost, "/api/system/open", false},
		{"viewer reindex", "viewer", http.MethodPost, "/api/reindex", false},
		{"admin reindex", "admin", http.MethodPost, "/api/reindex", true},
		{"admin index refresh", "admin", http.MethodPost, "/api/index/refresh", true},
		{"admin open system settings", "admin", http.MethodPost, "/api/system/open", true},

		// ---- viewer：只读，例外仅 auth / vault unlock|lock / 自己的进度与告警 ----
		{"viewer read files", "viewer", http.MethodGet, "/api/ls", true},
		{"viewer read media", "viewer", http.MethodGet, "/api/media", true},
		{"viewer delete file", "viewer", http.MethodPost, "/api/delete", false},
		{"viewer delete share", "viewer", http.MethodDelete, "/api/shares", false},
		// PUT / PATCH 同样是写操作,viewer 一律拒绝;user 的写权限不受影响。
		{"user put upload", "user", http.MethodPut, "/api/upload/init", true},
		{"user patch upload", "user", http.MethodPatch, "/api/upload/init", true},
		{"viewer put upload", "viewer", http.MethodPut, "/api/upload/init", false},
		{"viewer patch upload", "viewer", http.MethodPatch, "/api/upload/init", false},
		{"viewer login", "viewer", http.MethodPost, "/api/auth/login", true},
		{"viewer logout", "viewer", http.MethodPost, "/api/auth/logout", true},
		{"viewer vault unlock", "viewer", http.MethodPost, "/api/vault/unlock", true},
		{"viewer vault lock", "viewer", http.MethodPost, "/api/vault/lock", true},
		{"viewer vault setup", "viewer", http.MethodPost, "/api/vault/setup", false},
		{"user vault setup", "user", http.MethodPost, "/api/vault/setup", false},
		{"user vault password", "user", http.MethodPost, "/api/vault/password", false},
		{"user vault migrate", "user", http.MethodPost, "/api/vault/migrate", false},
		{"user vault import", "user", http.MethodPost, "/api/vault/import", true},
		{"admin vault setup", "admin", http.MethodPost, "/api/vault/setup", true},
		{"viewer ack alerts", "viewer", http.MethodPost, "/api/alerts/ack", true},
		{"viewer mark space read", "viewer", http.MethodPost, "/api/space/read", true},
		{"viewer read space status", "viewer", http.MethodGet, "/api/space/status", true},
		{"viewer cleanup space", "viewer", http.MethodPost, "/api/space/cleanup", false},
		{"viewer put playback", "viewer", http.MethodPost, "/api/playback", true},
		{"viewer own password", "viewer", http.MethodPost, "/api/users/password", true},
		{"viewer list users", "viewer", http.MethodGet, "/api/users", false},

		// ---- 未知 / 新增路由默认拒绝（fail-closed）----
		{"user unknown read", "user", http.MethodGet, "/api/brand/new", false},
		{"user unknown write", "user", http.MethodPost, "/api/brand/new", false},
		{"viewer unknown read", "viewer", http.MethodGet, "/api/brand/new", false},
		{"user media hide", "user", http.MethodPost, "/api/libs/media-hide", false},
		{"user storage summary", "user", http.MethodGet, "/api/storage/summary", true},
		{"user patrol start", "user", http.MethodPost, "/api/storage/patrol/start", true},
		{"user vault upload", "user", http.MethodPost, "/api/vault/upload", true},
		{"user auth logout", "user", http.MethodPost, "/api/auth/logout", true},
		{"viewer settings read", "viewer", http.MethodGet, "/api/settings", true},
		{"viewer vault upload", "viewer", http.MethodPost, "/api/vault/upload", false},
		{"viewer share create", "viewer", http.MethodPost, "/api/shares", false},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			req := httptest.NewRequest(tc.method, tc.path, nil)
			got := s.authorize(&Session{Role: tc.role, Username: "tester"}, req)
			if got != tc.want {
				t.Fatalf("authorize(%s %s) role=%s = %v, want %v", tc.method, tc.path, tc.role, got, tc.want)
			}
		})
	}
}

// TestFsDirsHTTPRequiresAdmin 从 HTTP 中间件层验证 /api/fs/dirs 的访问边界:
// 未登录 401、普通用户 / 只读角色 403、管理员放行。
func TestFsDirsHTTPRequiresAdmin(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, auth: newAuthStore(dir, 30)}
	for _, u := range []struct{ name, role string }{
		{"alice", "user"}, {"vicky", "viewer"}, {"root", "admin"},
	} {
		if _, err := s.auth.CreateUser(u.name, "pw-123456", u.role); err != nil {
			t.Fatalf("CreateUser(%s): %v", u.name, err)
		}
	}
	token := func(name string) string {
		sess, err := s.auth.Login(name, "pw-123456", "127.0.0.1")
		if err != nil {
			t.Fatalf("Login(%s): %v", name, err)
		}
		return sess.Token
	}

	h := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	cases := []struct {
		name  string
		token string
		want  int
	}{
		{"anonymous", "", http.StatusUnauthorized},
		{"user", token("alice"), http.StatusForbidden},
		{"viewer", token("vicky"), http.StatusForbidden},
		{"admin", token("root"), http.StatusOK},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodGet, "/api/fs/dirs", nil)
			if tc.token != "" {
				req.Header.Set("X-Token", tc.token)
			}
			rec := httptest.NewRecorder()
			h.ServeHTTP(rec, req)
			if rec.Code != tc.want {
				t.Fatalf("status = %d, want %d (body %s)", rec.Code, tc.want, rec.Body.String())
			}
		})
	}
}
