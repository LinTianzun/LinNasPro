package main

import (
	"bytes"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// safeVaultExportName 必须清洗路径分隔符和 Windows 非法结尾,阻止旧容器显示名把文件写到目标目录外。
func TestSafeVaultExportName(t *testing.T) {
	cases := map[string]string{
		"normal.txt":   "normal.txt",
		"../evil.txt":  ".._evil.txt",
		"a/b\\c.txt":   "a_b_c.txt",
		"trailing... ": "trailing",
		"":             "未命名",
		".":            "未命名",
		"..":           "未命名",
		"  . .":        "未命名",
	}
	for in, want := range cases {
		if got := safeVaultExportName(in); got != want {
			t.Fatalf("safeVaultExportName(%q) = %q, want %q", in, got, want)
		}
	}
}

// 截断容器导出时必须先写临时文件,失败后不覆盖已存在的同名目标文件,也不留临时残片。
func TestDecryptFileToProgressKeepsExistingTargetOnFailure(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "atomic-export")
	tok := mustUnlockVault(t, s, "atomic-export")

	plain := make([]byte, lvaultBlockSize*2+77)
	fillPattern(plain)
	uploadVaultFile(t, s, tok, "", "broken-atomic.bin", plain)
	mk := vaultTestKey(t, tok)
	src, enc := vaultTestDiskPath(t, s, mk, "broken-atomic.bin")
	if !enc {
		t.Fatalf("uploaded file is not encrypted")
	}
	info, err := os.Stat(src)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.Truncate(src, info.Size()-13); err != nil {
		t.Fatal(err)
	}
	destDir := t.TempDir()
	dst := filepath.Join(destDir, "broken-atomic.bin")
	old := []byte("EXISTING-DATA-MUST-STAY")
	if err := os.WriteFile(dst, old, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := decryptFileToProgress(mk, src, dst, nil); err == nil {
		t.Fatalf("decrypt truncated container should fail")
	}
	got, err := os.ReadFile(dst)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(got, old) {
		t.Fatalf("existing target overwritten on failed export: got %q", got)
	}
	ents, err := os.ReadDir(destDir)
	if err != nil {
		t.Fatal(err)
	}
	for _, e := range ents {
		if strings.HasPrefix(e.Name(), copyTempPrefix) {
			t.Fatalf("temp residue left after failed export: %s", e.Name())
		}
	}
	if _, err := os.Stat(src); err != nil {
		t.Fatalf("source container should remain after failed export: %v", err)
	}
}

// 目录导出遇到同名目标目录时必须输出到唯一名,不覆盖已有目录,也不残留隐藏临时目录。
func TestExportDirectoryDoesNotOverwriteExisting(t *testing.T) {
	s := &Server{cfg: &Config{}}
	root := t.TempDir()
	src := filepath.Join(root, "vault", "album")
	if err := os.MkdirAll(src, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(src, "new.txt"), []byte("new"), 0o644); err != nil {
		t.Fatal(err)
	}
	destRoot := filepath.Join(root, "out")
	existing := filepath.Join(destRoot, "album")
	if err := os.MkdirAll(existing, 0o755); err != nil {
		t.Fatal(err)
	}
	keep := filepath.Join(existing, "keep.txt")
	if err := os.WriteFile(keep, []byte("keep"), 0o644); err != nil {
		t.Fatal(err)
	}

	got, err := s.vaultExportOneProgress(nil, src, destRoot, nil)
	if err != nil {
		t.Fatalf("vaultExportOneProgress: %v", err)
	}
	if got == existing {
		t.Fatalf("export overwrote existing directory %s", existing)
	}
	if data, err := os.ReadFile(keep); err != nil || string(data) != "keep" {
		t.Fatalf("existing file in destination changed: %q err=%v", data, err)
	}
	if data, err := os.ReadFile(filepath.Join(got, "new.txt")); err != nil || string(data) != "new" {
		t.Fatalf("exported file missing: %q err=%v", data, err)
	}
	ents, err := os.ReadDir(destRoot)
	if err != nil {
		t.Fatal(err)
	}
	for _, e := range ents {
		if strings.HasPrefix(e.Name(), copyTempPrefix) {
			t.Fatalf("temp dir residue after export: %s", e.Name())
		}
	}
}

// 导入目录遇到同名但内容不同的已有目录时必须另起唯一目录,不能合并/覆盖已有文件。
func TestImportDirectoryWithDifferentExistingUsesUniqueName(t *testing.T) {
	s := &Server{cfg: &Config{}}
	root := t.TempDir()
	src := filepath.Join(root, "src", "docs")
	if err := os.MkdirAll(src, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(src, "a.txt"), []byte("A"), 0o644); err != nil {
		t.Fatal(err)
	}
	dest := filepath.Join(root, "vault")
	existing := filepath.Join(dest, "docs")
	if err := os.MkdirAll(existing, 0o755); err != nil {
		t.Fatal(err)
	}
	keep := filepath.Join(existing, "mine.txt")
	if err := os.WriteFile(keep, []byte("MINE"), 0o644); err != nil {
		t.Fatal(err)
	}

	got, err := s.vaultMovePlainIntoVault(src, dest, nil, nil)
	if err != nil {
		t.Fatalf("vaultMovePlainIntoVault: %v", err)
	}
	if got == existing {
		t.Fatalf("import merged into existing user folder %s", existing)
	}
	if data, err := os.ReadFile(keep); err != nil || string(data) != "MINE" {
		t.Fatalf("existing user file changed: %q err=%v", data, err)
	}
	if data, err := os.ReadFile(filepath.Join(got, "a.txt")); err != nil || string(data) != "A" {
		t.Fatalf("imported folder missing file: %q err=%v", data, err)
	}
}
