package main

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

// TestRenameVaultDirRetrySuccess 正常重命名一次成功。
func TestRenameVaultDirRetrySuccess(t *testing.T) {
	root := t.TempDir()
	src := filepath.Join(root, "a")
	dst := filepath.Join(root, "b")
	if err := os.MkdirAll(src, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := renameVaultDirWithRetry(src, dst, 3, 10*time.Millisecond); err != nil {
		t.Fatalf("rename: %v", err)
	}
	if _, serr := os.Lstat(dst); serr != nil {
		t.Fatalf("dst missing: %v", serr)
	}
}

// TestRenameVaultDirRetryPermanentError 目标不存在这类永久错误应立即返回,
// 不做无意义重试(用极短等待验证不会拖 3 次)。
func TestRenameVaultDirRetryPermanentError(t *testing.T) {
	root := t.TempDir()
	src := filepath.Join(root, "a")
	if err := os.MkdirAll(src, 0o755); err != nil {
		t.Fatal(err)
	}
	badDst := filepath.Join(string(filepath.Separator), "definitely-missing-volume", "x")
	start := time.Now()
	err := renameVaultDirWithRetry(src, badDst, 6, 50*time.Millisecond)
	if err == nil {
		t.Fatal("expected error")
	}
	if elapsed := time.Since(start); elapsed > 100*time.Millisecond {
		t.Fatalf("permanent error should return immediately, took %v", elapsed)
	}
}
