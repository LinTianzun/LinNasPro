package main

import (
	"archive/zip"
	"bytes"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

// TestIsSystemHiddenEntry 系统条目 / 保险箱目录不应出现在浏览与索引里。
func TestIsSystemHiddenEntry(t *testing.T) {
	dirs := []string{"$RECYCLE.BIN", "System Volume Information", "found.000", "Recovery", ".linNasVault", ".linNasVault-old"}
	for _, name := range dirs {
		if !isSystemHiddenEntry(name, true) {
			t.Errorf("dir %q should be hidden", name)
		}
		if isSystemHiddenEntry(name, false) {
			t.Errorf("%q as file should not be hidden by dir rules", name)
		}
	}
	files := []string{"pagefile.sys", "hiberfil.sys", "swapfile.sys", "desktop.ini", "Thumbs.db", "bootmgr"}
	for _, name := range files {
		if !isSystemHiddenEntry(name, false) {
			t.Errorf("file %q should be hidden", name)
		}
	}
	for _, name := range []string{"anime", "movies", "photo.jpg", ".gitignore"} {
		if isSystemHiddenEntry(name, true) || isSystemHiddenEntry(name, false) {
			t.Errorf("normal entry %q should not be hidden", name)
		}
	}
}

// TestResolveVaultDirTakesOverLegacy 配置指向空目录时,应自动接管盘符根 / 库根里的旧保险箱。
func TestResolveVaultDirTakesOverLegacy(t *testing.T) {
	root := t.TempDir()
	lib := filepath.Join(root, "NAS")
	dataDir := filepath.Join(root, "data")
	legacy := filepath.Join(root, ".linNasVault")
	if err := os.MkdirAll(lib, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(dataDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(legacy, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(legacy, "abc.lvault"), []byte("x"), 0o600); err != nil {
		t.Fatal(err)
	}
	empty := filepath.Join(lib, ".linNasVault")
	if err := os.MkdirAll(empty, 0o755); err != nil {
		t.Fatal(err)
	}
	cfg := &Config{
		DataDir:  dataDir,
		VaultDir: empty,
		Libraries: []Library{{
			ID: "lib1", Name: "NAS", Path: lib, Enabled: true,
		}},
	}
	got := resolveVaultDir(cfg)
	if filepath.Clean(got) != filepath.Clean(legacy) {
		t.Fatalf("resolveVaultDir = %q, want legacy %q", got, legacy)
	}
	if filepath.Clean(cfg.VaultDir) != filepath.Clean(legacy) {
		t.Fatalf("cfg.VaultDir = %q, want legacy %q", cfg.VaultDir, legacy)
	}
}

func vaultListNames(t *testing.T, s *Server, tok, dir string) map[string]vaultEntry {
	t.Helper()
	out := map[string]vaultEntry{}
	for _, e := range vaultListEntries(t, s, tok, dir) {
		out[e.Name] = e
	}
	return out
}

func mustFetchVault(t *testing.T, s *Server, tok, rel string) []byte {
	t.Helper()
	rec := fetchVaultRaw(t, s, tok, rel)
	if rec.Code != http.StatusOK {
		t.Fatalf("raw %q status = %d, want 200; body: %s", rel, rec.Code, rec.Body.String())
	}
	return rec.Body.Bytes()
}

// TestVaultOps 覆盖保险箱内的重命名 / 移动 / 复制 / 详情 / 打包下载。
func TestVaultOps(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "ops-pass")
	tok := mustUnlockVault(t, s, "ops-pass")

	uploadVaultFile(t, s, tok, "", "a.txt", []byte("hello-a"))
	uploadVaultFile(t, s, tok, "", "b.txt", []byte("hello-b"))
	uploadVaultFile(t, s, tok, "dir1", "inner.txt", []byte("inner"))
	for _, d := range []string{"sub", "dir1"} {
		rec := callVaultHandler(t, s.handleVaultMkdir, http.MethodPost, "/api/vault/mkdir?vt="+tok, map[string]string{"path": d})
		if rec.Code != http.StatusOK && rec.Code != http.StatusConflict {
			t.Fatalf("mkdir %q status = %d; body: %s", d, rec.Code, rec.Body.String())
		}
	}

	// 1) 重命名文件
	rec := callVaultHandler(t, s.handleVaultRename, http.MethodPost, "/api/vault/rename?vt="+tok,
		map[string]string{"path": "a.txt", "newName": "renamed.txt"})
	if rec.Code != http.StatusOK {
		t.Fatalf("rename status = %d; body: %s", rec.Code, rec.Body.String())
	}
	if got := mustFetchVault(t, s, tok, "renamed.txt"); string(got) != "hello-a" {
		t.Fatalf("renamed content = %q", got)
	}

	// 2) 移动文件到子目录
	rec = callVaultHandler(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"renamed.txt"}, "dest": "sub"})
	if rec.Code != http.StatusOK {
		t.Fatalf("move status = %d; body: %s", rec.Code, rec.Body.String())
	}
	if got := mustFetchVault(t, s, tok, "sub/renamed.txt"); string(got) != "hello-a" {
		t.Fatalf("moved content = %q", got)
	}
	if _, ok := vaultListNames(t, s, tok, "")["renamed.txt"]; ok {
		t.Fatalf("moved file still listed at root")
	}

	// 3) 重命名文件夹后,内部文件仍可定位(目录名参与 token)
	rec = callVaultHandler(t, s.handleVaultRename, http.MethodPost, "/api/vault/rename?vt="+tok,
		map[string]string{"path": "dir1", "newName": "dir2"})
	if rec.Code != http.StatusOK {
		t.Fatalf("rename dir status = %d; body: %s", rec.Code, rec.Body.String())
	}
	if got := mustFetchVault(t, s, tok, "dir2/inner.txt"); string(got) != "inner" {
		t.Fatalf("content after dir rename = %q", got)
	}

	// 4) 复制文件夹到 sub
	rec = callVaultHandler(t, s.handleVaultCopy, http.MethodPost, "/api/vault/copy?vt="+tok,
		map[string]any{"paths": []string{"dir2"}, "dest": "sub"})
	if rec.Code != http.StatusOK {
		t.Fatalf("copy status = %d; body: %s", rec.Code, rec.Body.String())
	}
	if got := mustFetchVault(t, s, tok, "sub/dir2/inner.txt"); string(got) != "inner" {
		t.Fatalf("copied content = %q", got)
	}

	// 5) 详情
	rec = callVaultHandler(t, s.handleVaultInfo, http.MethodPost, "/api/vault/info?vt="+tok,
		map[string]string{"path": "b.txt"})
	if rec.Code != http.StatusOK {
		t.Fatalf("info status = %d; body: %s", rec.Code, rec.Body.String())
	}

	// 6) 打包下载两个条目
	req := httptest.NewRequest(http.MethodGet, "/api/vault/zip?vt="+tok+"&paths=sub/renamed.txt,b.txt", nil)
	zrec := httptest.NewRecorder()
	s.handleVaultZip(zrec, req)
	if zrec.Code != http.StatusOK {
		t.Fatalf("zip status = %d; body: %s", zrec.Code, zrec.Body.String())
	}
	zr, err := zip.NewReader(bytes.NewReader(zrec.Body.Bytes()), int64(zrec.Body.Len()))
	if err != nil {
		t.Fatalf("open zip: %v", err)
	}
	found := map[string]string{}
	for _, f := range zr.File {
		rc, oerr := f.Open()
		if oerr != nil {
			t.Fatalf("open zip entry %q: %v", f.Name, oerr)
		}
		data, _ := io.ReadAll(rc)
		_ = rc.Close()
		found[f.Name] = string(data)
	}
	if found["renamed.txt"] != "hello-a" || found["b.txt"] != "hello-b" {
		t.Fatalf("zip entries = %#v", found)
	}
}
