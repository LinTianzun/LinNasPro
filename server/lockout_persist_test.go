package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestLockoutPersistsAcrossRestart(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 30)

	// 连续失败直到触发锁定(不存在的用户也会累计失败次数)。
	for i := 0; i < bruteMaxFails; i++ {
		if _, err := a.Login("alice", "wrongpw", "10.0.0.9"); err == nil {
			t.Fatal("login with wrong password unexpectedly succeeded")
		}
	}
	if rem := a.LockRemaining("alice", "10.0.0.9"); rem <= 0 {
		t.Fatalf("LockRemaining = %d, want > 0 before restart", rem)
	}
	lockFile := filepath.Join(dir, "lockouts.json")
	if _, err := os.Stat(lockFile); err != nil {
		t.Fatalf("lockouts.json not written: %v", err)
	}

	// 重建 authStore(模拟进程重启),锁定状态应恢复。
	b := newAuthStore(dir, 30)
	if rem := b.LockRemaining("alice", "10.0.0.9"); rem <= 0 {
		t.Fatalf("LockRemaining = %d after restart, want > 0", rem)
	}
	if _, err := b.Login("alice", "anypw", "10.0.0.9"); err == nil {
		t.Fatal("locked key accepted a login after restart")
	}
}

func TestLoadLockoutsIgnoresExpiredZeroFails(t *testing.T) {
	dir := t.TempDir()
	// fails=0 且锁定已过期:应被忽略。
	raw := `{"lockouts":[{"key":"bob\u00001.2.3.4","fails":0,"lockUntil":1,"last":1}]}`
	if err := os.WriteFile(filepath.Join(dir, "lockouts.json"), []byte(raw), 0o600); err != nil {
		t.Fatal(err)
	}
	a := newAuthStore(dir, 30)
	if rem := a.LockRemaining("bob", "1.2.3.4"); rem != 0 {
		t.Fatalf("LockRemaining = %d, want 0 for ignored record", rem)
	}
	a.mu.Lock()
	n := len(a.fails)
	a.mu.Unlock()
	if n != 0 {
		t.Fatalf("loaded %d lockout records, want 0", n)
	}
}
