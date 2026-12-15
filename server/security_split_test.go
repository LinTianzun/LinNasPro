package main

import (
	"os"
	"strings"
	"testing"
)

// TestSecuritySplitGuard 防止拆分出去的四个领域文件被回抄回 security.go
// (与 android 端 PlayerSheets/VaultScreen 等 SplitGuard 同款棘轮):
// security.go 只留 HTTP 处理器,鉴权存储 / 会话 / 审计 / 分享各守其文件。
func TestSecuritySplitGuard(t *testing.T) {
	mustContain := func(file, sym string) {
		t.Helper()
		raw, err := os.ReadFile(file)
		if err != nil {
			t.Fatalf("读 %s 失败: %v", file, err)
		}
		if !strings.Contains(string(raw), sym) {
			t.Errorf("%s 缺少关键符号 %q —— 逻辑可能被回抄或另起一份实现", file, sym)
		}
	}

	mustContain("security.go", "func (s *Server) handleAuthLogin")
	mustContain("auth_store.go", "func (a *authStore) CreateUser")
	mustContain("auth_store.go", "func (a *authStore) Login")
	mustContain("session.go", "func (a *authStore) NewSession")
	mustContain("session.go", "func sessionKey")
	mustContain("audit.go", "type auditLog struct")
	mustContain("audit.go", "func (l *auditLog) Recent")
	mustContain("shares.go", "type shareStore struct")
	mustContain("shares.go", "func (st *shareStore) Resolve")

	// security.go 只留处理器:不得再把领域实现堆回来。
	raw, err := os.ReadFile("security.go")
	if err != nil {
		t.Fatalf("读 security.go 失败: %v", err)
	}
	for _, sym := range []string{"type authStore struct", "type auditLog struct", "type shareStore struct"} {
		if strings.Contains(string(raw), sym) {
			t.Errorf("security.go 不应再包含 %q —— 领域实现应留在各自文件", sym)
		}
	}
	if lines := strings.Count(string(raw), "\n") + 1; lines > 1200 {
		t.Errorf("security.go %d 行,超过 1200 上限 —— 请继续按领域外移", lines)
	}
}
