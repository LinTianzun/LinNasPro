package main

import (
	"os"
	"path/filepath"
	"testing"
)

// TestShareAbsRejectsVault P1-3：目录分享的 ?p= 不能读进保险箱目录（.linNasVault 默认在首个可写库根下）。
func TestShareAbsRejectsVault(t *testing.T) {
	s, _, root := newShareTestServer(t)
	vault := filepath.Join(root, ".linNasVault")
	if err := os.MkdirAll(vault, 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(vault, "secret.lvault"), []byte("cipher"), 0o600); err != nil {
		t.Fatal(err)
	}
	sh := &Share{ID: "sv", VPath: "/lib1", Name: "root share", IsDir: true}
	if _, err := s.shareAbs(sh, ".linNasVault/secret.lvault"); err == nil {
		t.Fatal("目录分享的 ?p= 不应能读到保险箱目录")
	}
}

// TestShareAbsRejectsJunctionEscape P1-3：分享根内的 junction / 符号链接不能靠 ?p= 跳出分享根。
func TestShareAbsRejectsJunctionEscape(t *testing.T) {
	s, _, root := newShareTestServer(t)
	outside := t.TempDir()
	if err := os.WriteFile(filepath.Join(outside, "secret.txt"), []byte("secret"), 0o600); err != nil {
		t.Fatal(err)
	}
	linkDir(t, outside, filepath.Join(root, "escape"))
	sh := &Share{ID: "sj", VPath: "/lib1", Name: "root share", IsDir: true}
	if _, err := s.shareAbs(sh, "escape/secret.txt"); err == nil {
		t.Fatal("指向库外的链接应被 shareAbs 拒绝")
	}
}

// TestShareAbsRejectsExcludedThroughLink P1-3：真实路径落在 Exclude 子路径里也要被拒（词法路径看不出来）。
func TestShareAbsRejectsExcludedThroughLink(t *testing.T) {
	s, cfg, root := newShareTestServer(t)
	if err := os.MkdirAll(filepath.Join(root, "hidden"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "hidden", "secret.txt"), []byte("secret"), 0o600); err != nil {
		t.Fatal(err)
	}
	cfg.Libraries[0].Exclude = []string{"hidden"}
	linkDir(t, filepath.Join(root, "hidden"), filepath.Join(root, "alias"))
	sh := &Share{ID: "se", VPath: "/lib1", Name: "root share", IsDir: true}
	if _, err := s.shareAbs(sh, "alias/secret.txt"); err == nil {
		t.Fatal("经链接指向被 Exclude 的目录应被 shareAbs 拒绝")
	}
}

// TestShareAbsRejectsVaultThroughLink P1-3：链接指向保险箱目录也要被拒。
func TestShareAbsRejectsVaultThroughLink(t *testing.T) {
	s, _, root := newShareTestServer(t)
	vault := filepath.Join(root, ".linNasVault")
	if err := os.MkdirAll(vault, 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(vault, "secret.lvault"), []byte("cipher"), 0o600); err != nil {
		t.Fatal(err)
	}
	linkDir(t, vault, filepath.Join(root, "alias-vault"))
	sh := &Share{ID: "svl", VPath: "/lib1", Name: "root share", IsDir: true}
	if _, err := s.shareAbs(sh, "alias-vault/secret.lvault"); err == nil {
		t.Fatal("经链接指向保险箱目录应被 shareAbs 拒绝")
	}
}

// TestShareAbsRejectsVaultFileShare 非目录分享的 VPath 若落在保险箱里也要被拒（inVault 双分支）。
func TestShareAbsRejectsVaultFileShare(t *testing.T) {
	s, _, root := newShareTestServer(t)
	vault := filepath.Join(root, ".linNasVault")
	if err := os.MkdirAll(vault, 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(vault, "secret.lvault"), []byte("cipher"), 0o600); err != nil {
		t.Fatal(err)
	}
	sh := &Share{ID: "svf", VPath: "/lib1/.linNasVault/secret.lvault", Name: "f", IsDir: false}
	if _, err := s.shareAbs(sh, ""); err == nil {
		t.Fatal("指向保险箱的文件分享应被 shareAbs 拒绝")
	}
}

// TestShareAbsAllowsNormal 正常目录 / 文件仍可解析（防过度拦截回归）。
func TestShareAbsAllowsNormal(t *testing.T) {
	s, _, root := newShareTestServer(t)
	if err := os.MkdirAll(filepath.Join(root, "docs"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "docs", "a.txt"), []byte("a"), 0o600); err != nil {
		t.Fatal(err)
	}
	sh := &Share{ID: "sn", VPath: "/lib1", Name: "root share", IsDir: true}
	got, err := s.shareAbs(sh, "docs/a.txt")
	if err != nil {
		t.Fatalf("正常子路径应放行: %v", err)
	}
	if got != filepath.Join(root, "docs", "a.txt") {
		t.Fatalf("shareAbs = %q", got)
	}
	fsh := &Share{ID: "snf", VPath: "/lib1/docs/a.txt", Name: "a.txt"}
	if got, err := s.shareAbs(fsh, ""); err != nil || got != filepath.Join(root, "docs", "a.txt") {
		t.Fatalf("普通文件分享应放行: got=%q err=%v", got, err)
	}
}
