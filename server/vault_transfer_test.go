package main

import (
	"os"
	"path/filepath"
	"testing"
)

// TestVaultImportDirResumeNoDuplicate 复刻用户报告的「导入文件夹后系统重启,
// 保险箱出现 a(1)」:跨盘复制到一半被杀,目标目录已存在半成品;重启后续跑必须
// 续写同一个目录,而不是 vaultUniqueDirName 再建「a (1)」。
// 同盘下 rename 目录到非空目录会失败,正好复现「rename 失败走复制」分支。
func TestVaultImportDirResumeNoDuplicate(t *testing.T) {
	root := t.TempDir()
	destDir := filepath.Join(root, "vault")
	src := filepath.Join(root, "src", "a")
	dst := filepath.Join(destDir, "a")

	// 源目录:3 个文件。
	if err := os.MkdirAll(src, 0o755); err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"f1.bin", "f2.bin", "f3.bin"} {
		if err := os.WriteFile(filepath.Join(src, name), []byte(name), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.MkdirAll(dst, 0o755); err != nil {
		t.Fatal(err)
	}
	// 半成品:上次中断时只拷完了 f1。
	if err := os.WriteFile(filepath.Join(dst, "f1.bin"), []byte("f1"), 0o644); err != nil {
		t.Fatal(err)
	}

	s := &Server{cfg: &Config{}}
	got, err := s.vaultMovePlainIntoVault(src, destDir, nil, nil)
	if err != nil {
		t.Fatalf("vaultMovePlainIntoVault: %v", err)
	}
	if got != dst {
		t.Fatalf("resume should write into existing dir %s, got %s", dst, got)
	}
	// 源应已被搬走(复制成功后删除)。
	if _, serr := os.Stat(src); serr == nil {
		t.Fatal("src dir should be removed after move")
	}
	// 三个文件都应到位,且不得出现「a (1)」。
	for _, name := range []string{"f1.bin", "f2.bin", "f3.bin"} {
		if _, serr := os.Stat(filepath.Join(dst, name)); serr != nil {
			t.Fatalf("resume copy missing %s: %v", name, serr)
		}
	}
	if _, serr := os.Stat(filepath.Join(destDir, "a (1)")); serr == nil {
		t.Fatal("resume must not create duplicate dir a (1)")
	}
}
