package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"testing"
)

// TestSettingsInfoRedactsPathsForNonAdmin 验证 GET /api/settings 对 user / viewer
// 不返回服务器绝对路径,同时保持字段存在、其余系统信息可读;admin 仍拿到真实值。
func TestSettingsInfoRedactsPathsForNonAdmin(t *testing.T) {
	dir := t.TempDir()
	cfg := &Config{
		DataDir:      dir,
		ServerName:   "NAS",
		Port:         18080,
		BackupTarget: filepath.Join(dir, "backups"),
	}
	s := &Server{cfg: cfg, auth: newAuthStore(dir, 30)}
	for _, u := range []struct{ name, role string }{
		{"alice", "user"}, {"vicky", "viewer"}, {"root", "admin"},
	} {
		if _, err := s.auth.CreateUser(u.name, "pw-123456", u.role); err != nil {
			t.Fatalf("CreateUser(%s): %v", u.name, err)
		}
	}
	login := func(name string) string {
		sess, err := s.auth.Login(name, "pw-123456", "127.0.0.1")
		if err != nil {
			t.Fatalf("Login(%s): %v", name, err)
		}
		return sess.Token
	}
	h := s.withToken(http.HandlerFunc(s.handleSettingsInfo))
	get := func(token string) map[string]any {
		req := httptest.NewRequest(http.MethodGet, "/api/settings", nil)
		req.Header.Set("X-Token", token)
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != http.StatusOK {
			t.Fatalf("status = %d, want 200 (body %s)", rec.Code, rec.Body.String())
		}
		var out map[string]any
		if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
			t.Fatalf("decode: %v", err)
		}
		return out
	}

	for _, name := range []string{"alice", "vicky"} {
		out := get(login(name))
		for _, k := range []string{"dataDir", "vaultDir", "backupTarget"} {
			v, ok := out[k]
			if !ok {
				t.Fatalf("%s 响应缺少字段 %s", name, k)
			}
			if v != "" {
				t.Fatalf("%s 的 %s = %q, want 空字符串", name, k, v)
			}
		}
		// 非路径信息仍然可读,避免把设置页整页打空。
		if out["version"] != Version {
			t.Fatalf("%s 的 version = %v, want %q", name, out["version"], Version)
		}
		if out["serverName"] != cfg.ServerName {
			t.Fatalf("%s 的 serverName = %v, want %q", name, out["serverName"], cfg.ServerName)
		}
		roots, _ := out["vaultRoots"].([]any)
		if len(roots) == 0 {
			t.Fatalf("%s 的 vaultRoots 不应为空", name)
		}
		for _, r := range roots {
			row, _ := r.(map[string]any)
			if row["dir"] != "" {
				t.Fatalf("%s 的 vaultRoots dir = %q, want 空字符串", name, row["dir"])
			}
		}
	}

	admin := get(login("root"))
	if admin["dataDir"] != cfg.DataDir {
		t.Fatalf("admin dataDir = %v, want %q", admin["dataDir"], cfg.DataDir)
	}
	if admin["backupTarget"] != cfg.BackupTarget {
		t.Fatalf("admin backupTarget = %v, want %q", admin["backupTarget"], cfg.BackupTarget)
	}
	if admin["vaultDir"] == "" {
		t.Fatalf("admin vaultDir 不应为空")
	}
	if roots, _ := admin["vaultRoots"].([]any); len(roots) == 0 {
		t.Fatalf("admin vaultRoots 不应为空")
	} else if row, _ := roots[0].(map[string]any); row["dir"] == "" {
		t.Fatalf("admin 的 vaultRoots[0].dir 不应为空")
	}
}
