package main

import (
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
)

// ============================================================
//  跨存储库(A 库保险箱 → B 库保险箱)移动 / 复制回归测试
//
//  跨物理盘时 os.Rename 会返回 EXDEV。测试把包级 vaultRenameFn 换成
//  永远返回 &os.LinkError{Err: syscall.EXDEV},即使两个临时库在同一块盘上,
//  也强制实现走「复制 + 校验 + 删源」分支。
// ============================================================

// forceCrossDeviceRename 让本测试内的移动必然触发 EXDEV → 复制分支,返回调用计数。
func forceCrossDeviceRename(t *testing.T) *int {
	t.Helper()
	calls := 0
	old := vaultRenameFn
	vaultRenameFn = func(oldpath, newpath string) error {
		calls++
		return &os.LinkError{Op: "rename", Old: oldpath, New: newpath, Err: syscall.EXDEV}
	}
	t.Cleanup(func() { vaultRenameFn = old })
	return &calls
}

// newCrossRootVaultServer 构造一个独立主根 + 多个存储库(可写/只读各自指定)。
// 主根单独于库之外,确保每个库都能用 lib:<id> 精确寻址。
func newCrossRootVaultServer(t *testing.T, libs []Library) *Server {
	t.Helper()
	resetVaultSessions(t)
	root := t.TempDir()
	vaultDir := filepath.Join(root, "primary-vault")
	if err := os.MkdirAll(vaultDir, 0o755); err != nil {
		t.Fatalf("mkdir primary vault: %v", err)
	}
	for i := range libs {
		if err := os.MkdirAll(libs[i].Path, 0o755); err != nil {
			t.Fatalf("mkdir lib %s: %v", libs[i].ID, err)
		}
	}
	return &Server{cfg: &Config{
		DataDir:   root,
		VaultDir:  vaultDir,
		Libraries: libs,
	}}
}

func twoWritableLibs(t *testing.T) (libA, libB string) {
	t.Helper()
	root := t.TempDir()
	return filepath.Join(root, "libA"), filepath.Join(root, "libB")
}

// TestVaultMoveCrossRootEncryptedFile 加密文件从 A 库保险箱移到 B 库保险箱:
// 移动后 A 无、B 可读回原文、显示名不变,且确实走了复制分支。
func TestVaultMoveCrossRootEncryptedFile(t *testing.T) {
	libA, libB := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{
		{ID: "a", Name: "A", Path: libA, Enabled: true},
		{ID: "b", Name: "B", Path: libB, Enabled: true},
	})
	mustSetupVault(t, s, "cross-pass")
	tok := mustUnlockVault(t, s, "cross-pass")

	plain := []byte("hello cross-root vault move")
	uploadVaultFile(t, s, tok, "lib:a", "secret.txt", plain)

	calls := forceCrossDeviceRename(t)

	rec := callVaultHandler(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"lib:a/secret.txt"}, "dest": "lib:b"})
	if rec.Code != http.StatusOK {
		t.Fatalf("move status = %d; body: %s", rec.Code, rec.Body.String())
	}
	if *calls == 0 {
		t.Fatalf("expected the EXDEV copy fallback to be exercised, rename never called")
	}

	// 源库已无该文件
	if srcRec := fetchVaultRaw(t, s, tok, "lib:a/secret.txt"); srcRec.Code != http.StatusNotFound {
		t.Fatalf("source still readable after move, status = %d", srcRec.Code)
	}
	// 目标库可读回原文
	if got := mustFetchVault(t, s, tok, "lib:b/secret.txt"); string(got) != string(plain) {
		t.Fatalf("moved content = %q, want %q", got, plain)
	}
	// 显示名不变
	if _, ok := vaultListNames(t, s, tok, "lib:b")["secret.txt"]; !ok {
		t.Fatalf("display name not preserved in lib b; entries = %v", vaultListNames(t, s, tok, "lib:b"))
	}
}

// TestVaultMoveCrossRootDirectory 目录(含子文件)跨库移动:目标库目录/子文件可读,A 库已删。
func TestVaultMoveCrossRootDirectory(t *testing.T) {
	libA, libB := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{
		{ID: "a", Name: "A", Path: libA, Enabled: true},
		{ID: "b", Name: "B", Path: libB, Enabled: true},
	})
	mustSetupVault(t, s, "dir-pass")
	tok := mustUnlockVault(t, s, "dir-pass")

	uploadVaultFile(t, s, tok, "lib:a/movies", "inner.txt", []byte("inner-data"))
	uploadVaultFile(t, s, tok, "lib:a/movies/deep", "deep.txt", []byte("deep-data"))

	forceCrossDeviceRename(t)

	rec := callVaultHandler(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"lib:a/movies"}, "dest": "lib:b"})
	if rec.Code != http.StatusOK {
		t.Fatalf("dir move status = %d; body: %s", rec.Code, rec.Body.String())
	}

	// A 库已无该目录
	if _, ok := vaultListNames(t, s, tok, "lib:a")["movies"]; ok {
		t.Fatalf("source dir still present in lib a")
	}
	// B 库目录结构 / 内容完整
	if got := mustFetchVault(t, s, tok, "lib:b/movies/inner.txt"); string(got) != "inner-data" {
		t.Fatalf("moved inner content = %q", got)
	}
	if got := mustFetchVault(t, s, tok, "lib:b/movies/deep/deep.txt"); string(got) != "deep-data" {
		t.Fatalf("moved deep content = %q", got)
	}
}

// TestVaultCopyCrossRootKeepsSource 跨库复制:目标库有副本,源库保留。
func TestVaultCopyCrossRootKeepsSource(t *testing.T) {
	libA, libB := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{
		{ID: "a", Name: "A", Path: libA, Enabled: true},
		{ID: "b", Name: "B", Path: libB, Enabled: true},
	})
	mustSetupVault(t, s, "copy-pass")
	tok := mustUnlockVault(t, s, "copy-pass")

	plain := []byte("copy-me")
	uploadVaultFile(t, s, tok, "lib:a", "orig.txt", plain)

	// 强制 EXDEV 也不影响复制(复制本就独立于 rename),仍应两边都在。
	forceCrossDeviceRename(t)

	rec := callVaultHandler(t, s.handleVaultCopy, http.MethodPost, "/api/vault/copy?vt="+tok,
		map[string]any{"paths": []string{"lib:a/orig.txt"}, "dest": "lib:b"})
	if rec.Code != http.StatusOK {
		t.Fatalf("copy status = %d; body: %s", rec.Code, rec.Body.String())
	}
	if got := mustFetchVault(t, s, tok, "lib:a/orig.txt"); string(got) != string(plain) {
		t.Fatalf("source content changed = %q", got)
	}
	if got := mustFetchVault(t, s, tok, "lib:b/orig.txt"); string(got) != string(plain) {
		t.Fatalf("copied content = %q", got)
	}
}

// TestVaultMoveToReadOnlyRootForbidden 目标是只读存储库 → 403,且源文件不动。
func TestVaultMoveToReadOnlyRootForbidden(t *testing.T) {
	root := t.TempDir()
	libA := filepath.Join(root, "libA")
	libB := filepath.Join(root, "libB")
	s := newCrossRootVaultServer(t, []Library{
		{ID: "a", Name: "A", Path: libA, Enabled: true},
		{ID: "b", Name: "B", Path: libB, Enabled: true, ReadOnly: true},
	})
	// 只读库只有在已有 .linNasVault 目录时才被纳入保险箱根,建出来以便命中只读判断。
	if err := os.MkdirAll(filepath.Join(libB, ".linNasVault"), 0o755); err != nil {
		t.Fatal(err)
	}
	mustSetupVault(t, s, "ro-pass")
	tok := mustUnlockVault(t, s, "ro-pass")

	uploadVaultFile(t, s, tok, "lib:a", "keep.txt", []byte("keep"))

	rec := callVaultHandler(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"lib:a/keep.txt"}, "dest": "lib:b"})
	if rec.Code != http.StatusForbidden {
		t.Fatalf("move to readonly lib status = %d, want 403; body: %s", rec.Code, rec.Body.String())
	}
	if got := mustFetchVault(t, s, tok, "lib:a/keep.txt"); string(got) != "keep" {
		t.Fatalf("source changed by forbidden move = %q", got)
	}
}

// TestVaultMoveToMissingLibBadRequest 目标 lib:<不存在> → 400「目标存储库不可用」。
func TestVaultMoveToMissingLibBadRequest(t *testing.T) {
	libA, libB := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{
		{ID: "a", Name: "A", Path: libA, Enabled: true},
		{ID: "b", Name: "B", Path: libB, Enabled: true},
	})
	mustSetupVault(t, s, "missing-pass")
	tok := mustUnlockVault(t, s, "missing-pass")

	uploadVaultFile(t, s, tok, "lib:a", "x.txt", []byte("x"))

	rec := callVaultHandler(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"lib:a/x.txt"}, "dest": "lib:nope"})
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("move to missing lib status = %d, want 400; body: %s", rec.Code, rec.Body.String())
	}
	if msg := vaultError(t, rec); !strings.Contains(msg, "目标存储库不可用") {
		t.Fatalf("error message = %q, want 目标存储库不可用", msg)
	}
}
