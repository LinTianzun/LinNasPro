package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

// 目录改名/移动后 token 重算失败留下的残档:文件本身没坏,只是磁盘名沿用了旧路径 token。
// 列表能靠 header 显示名列出,但按 token 直查会 404「文件不存在」。这里锁死两层修复:
// 1) vaultLookup 未命中 token 时按容器头显示名兜底查找,并顺手改回标准 token 名;
// 2) vaultRekeyTree 对单文件改名失败不再提前中断整棵树。
func TestVaultLookupHealsStaleTokenAfterRename(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "stale-token-pass")
	tok := mustUnlockVault(t, s, "stale-token-pass")
	mk := vaultTestKey(t, tok)

	if rec := callVaultHandler(t, s.handleVaultMkdir, http.MethodPost, "/api/vault/mkdir?vt="+tok, map[string]string{"path": "media"}); rec.Code != http.StatusOK {
		t.Fatalf("mkdir status=%d body=%s", rec.Code, rec.Body.String())
	}
	payload := []byte("stale-token-content")
	uploadVaultFile(t, s, tok, "media", "clip.mp4", payload)
	abs, enc := vaultTestDiskPath(t, s, mk, "media/clip.mp4")
	if !enc {
		t.Fatalf("expected encrypted container")
	}
	// 模拟「目录被改名但文件 token 没来得及重算」:保留完整容器内容,只把磁盘名换成旧路径的 token。
	stale := filepath.Join(filepath.Dir(abs), "0123456789abcdef0123456789abcdef.lvault")
	if err := os.Rename(abs, stale); err != nil {
		t.Fatalf("simulate stale token: %v", err)
	}

	// 列表仍应正常展示显示名(说明文件/容器头未损坏)。
	ents := vaultListEntries(t, s, tok, "media")
	if len(ents) != 1 || ents[0].Name != "clip.mp4" {
		t.Fatalf("list after stale token = %+v, want clip.mp4", ents)
	}

	// 读取应通过兜底查找成功,并自愈回标准 token 名。
	rec := httptest.NewRecorder()
	s.handleVaultRaw(rec, httptest.NewRequest(http.MethodGet, "/api/vault/raw?path=media/clip.mp4&vt="+tok, nil))
	if rec.Code != http.StatusOK || rec.Body.String() != string(payload) {
		t.Fatalf("raw after stale token status=%d body=%q", rec.Code, rec.Body.String())
	}
	if _, err := os.Lstat(abs); err != nil {
		t.Fatalf("lookup should rename container back to canonical token %s: %v", filepath.Base(abs), err)
	}
	if _, err := os.Lstat(stale); !os.IsNotExist(err) {
		t.Fatalf("stale token file should be gone after self-heal, err=%v", err)
	}
}

// 整目录搬迁后 vaultRekeyTree 应把所有容器重算到新目录 token 名下。
func TestVaultRekeyTreeAfterFolderMove(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "rekey-tree-pass")
	tok := mustUnlockVault(t, s, "rekey-tree-pass")
	mk := vaultTestKey(t, tok)

	if rec := callVaultHandler(t, s.handleVaultMkdir, http.MethodPost, "/api/vault/mkdir?vt="+tok, map[string]string{"path": "old"}); rec.Code != http.StatusOK {
		t.Fatalf("mkdir status=%d", rec.Code)
	}
	uploadVaultFile(t, s, tok, "old", "a.mp4", []byte("aaa"))
	uploadVaultFile(t, s, tok, "old", "b.mp4", []byte("bbb"))

	oldAbs := filepath.Join(s.vaultDir(), "old")
	newAbs := filepath.Join(s.vaultDir(), "new")
	if err := os.Rename(oldAbs, newAbs); err != nil {
		t.Fatalf("rename folder: %v", err)
	}
	if err := s.vaultRekeyTree(mk, newAbs); err != nil {
		t.Fatalf("vaultRekeyTree: %v", err)
	}
	for _, name := range []string{"a.mp4", "b.mp4"} {
		abs, enc := vaultTestDiskPath(t, s, mk, "new/"+name)
		if !enc {
			t.Fatalf("%s should resolve as encrypted container at new path", name)
		}
		if _, err := os.Stat(abs); err != nil {
			t.Fatalf("%s disk path missing after rekey: %v", name, err)
		}
	}
}