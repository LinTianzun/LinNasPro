package main

// 保险箱「B 档」安全加固的单元测试:
//   1. 解锁票据绑定签发它的登录会话 —— 换一个登录会话拿同一票据必须被拒;
//   2. 票据有效期按 20 分钟滑动续期(闲置自动上锁);
//   3. 解锁 / 上锁 / 失败事件写进 DataDir/vault-audit.log,且不含文件路径。
// ============================================================

import (
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestVaultTicketBoundToLoginSession(t *testing.T) {
	clearVaultSessions()
	tok := "ticket-owner-test"
	setVaultSessionFor(tok, time.Now().Add(time.Minute).Unix(), testMasterKey(t), "ownerA")

	if _, ok := vaultKeyForTokenOwner(tok, "ownerA"); !ok {
		t.Fatal("同一登录会话应能用票据")
	}
	if _, ok := vaultKeyForTokenOwner(tok, "ownerB"); ok {
		t.Fatal("换一个登录会话不应能用同一保险箱票据")
	}
	if _, ok := vaultKeyForTokenOwner(tok, ""); ok {
		t.Fatal("没有登录会话时不应能用已绑定票据")
	}

	// 未绑定(仅测试/无会话上下文)的票据保持可用,兼容后台任务与旧测试。
	clearVaultSessions()
	setVaultSession(tok, time.Now().Add(time.Minute).Unix(), testMasterKey(t))
	if _, ok := vaultKeyForToken(tok); !ok {
		t.Fatal("未绑定票据应可用")
	}
}

func TestVaultSessionTTLIsShortIdleWindow(t *testing.T) {
	if vaultSessionTTL != 20*time.Minute {
		t.Fatalf("B 档票据有效期应为 20 分钟,当前 %v", vaultSessionTTL)
	}
	clearVaultSessions()
	tok := "ticket-ttl-test"
	setVaultSession(tok, time.Now().Add(-time.Second).Unix(), testMasterKey(t))
	if _, ok := vaultKeyForToken(tok); ok {
		t.Fatal("过期票据不应可用")
	}
}

func TestVaultAuditLogRecordsEvents(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}}
	req := httptest.NewRequest("POST", "/api/vault/unlock", nil)

	s.vaultAudit(req, "unlock", "ok", "")
	s.vaultAudit(req, "unlock", "fail", "密码不正确")
	s.vaultAudit(req, "lock", "ok", "")

	raw, err := os.ReadFile(filepath.Join(dir, "vault-audit.log"))
	if err != nil {
		t.Fatalf("读取 vault-audit.log 失败: %v", err)
	}
	lines := strings.Split(strings.TrimSpace(string(raw)), "\n")
	if len(lines) != 3 {
		t.Fatalf("应有 3 条审计记录,实际 %d 条: %s", len(lines), raw)
	}
	var first map[string]any
	if err := json.Unmarshal([]byte(lines[0]), &first); err != nil {
		t.Fatalf("审计记录不是合法 JSON: %v", err)
	}
	if first["action"] != "unlock" || first["result"] != "ok" {
		t.Fatalf("首条审计记录异常: %v", first)
	}
	if _, has := first["path"]; has {
		t.Fatal("审计记录不应包含文件路径")
	}
	if !strings.Contains(string(raw), "fail") {
		t.Fatal("应记录失败事件")
	}
}
