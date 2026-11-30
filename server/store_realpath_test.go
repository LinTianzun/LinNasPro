package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"testing"
)

func testCfgForRoot(root string) *Config {
	return &Config{Libraries: []Library{{ID: "lib1", Name: "lib", Path: root, Enabled: true}}}
}

// linkDir 在测试里创建目录链接:Windows 优先用 junction(mklink /J,无需开发者模式),
// 失败再尝试 os.Symlink;两者都不可用时跳过用例。
func linkDir(t *testing.T, target, link string) {
	t.Helper()
	if out, err := exec.Command("cmd", "/c", "mklink", "/J", link, target).CombinedOutput(); err == nil {
		return
	} else if err := os.Symlink(target, link); err != nil {
		t.Skipf("无法创建符号链接/junction,跳过: junction=%v symlink=%v (%s)", err, out, out)
	}
}

// TestResolveAllowsMissingTail 确认尚未创建的路径仍可解析(上传/新建目录依赖)。
func TestResolveAllowsMissingTail(t *testing.T) {
	root := t.TempDir()
	lib, abs, err := testCfgForRoot(root).Resolve("/lib1/new/dir/file.txt")
	if err != nil || lib == nil {
		t.Fatalf("尚不存在的路径应可解析: %v", err)
	}
	want := filepath.Join(root, "new", "dir", "file.txt")
	if abs != want {
		t.Fatalf("abs = %q, want %q", abs, want)
	}
}

// TestResolveRejectsLinkEscape 确认库内指向库外的链接不能借道访问外部路径。
func TestResolveRejectsLinkEscape(t *testing.T) {
	root := t.TempDir()
	outside := t.TempDir()
	if err := os.WriteFile(filepath.Join(outside, "secret.txt"), []byte("secret"), 0o600); err != nil {
		t.Fatal(err)
	}
	linkDir(t, outside, filepath.Join(root, "escape"))

	if _, abs, err := testCfgForRoot(root).Resolve("/lib1/escape/secret.txt"); err == nil {
		t.Fatalf("指向库外的链接应被拒绝,却解析到 %q", abs)
	}
}

// TestResolveAllowsInternalLink 确认库内互相指向的链接仍可访问(返回词法路径)。
func TestResolveAllowsInternalLink(t *testing.T) {
	root := t.TempDir()
	real := filepath.Join(root, "real")
	if err := os.MkdirAll(real, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(real, "a.txt"), []byte("a"), 0o600); err != nil {
		t.Fatal(err)
	}
	linkDir(t, real, filepath.Join(root, "alias"))

	_, abs, err := testCfgForRoot(root).Resolve("/lib1/alias/a.txt")
	if err != nil {
		t.Fatalf("库内链接应放行: %v", err)
	}
	want := filepath.Join(root, "alias", "a.txt")
	if abs != want {
		t.Fatalf("abs = %q, want 词法路径 %q", abs, want)
	}
}
