package main

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"testing"
)

// TestResolveVaultDirPrefersRealData 盘符根只有几个测试小容器时,应选数据量大的库内保险箱。
func TestResolveVaultDirPrefersRealData(t *testing.T) {
	root := t.TempDir()
	lib := filepath.Join(root, "NAS")
	realVault := filepath.Join(lib, ".linNasVault")
	tinyVault := filepath.Join(root, ".linNasVault")
	for _, d := range []string{realVault, tinyVault} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	// 盘符根:3 个小容器(旧测试残留)
	for i := 0; i < 3; i++ {
		name := filepath.Join(tinyVault, "t"+string(rune('a'+i))+vaultExt)
		if err := os.WriteFile(name, make([]byte, 1024), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	// 库内:1 个大容器 + 明文旧文件
	if err := os.WriteFile(filepath.Join(realVault, "big"+vaultExt), make([]byte, 12<<20), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(realVault, "legacy.txt"), []byte("hello"), 0o600); err != nil {
		t.Fatal(err)
	}
	cfg := &Config{
		DataDir:  filepath.Join(root, "data"),
		VaultDir: tinyVault,
		Libraries: []Library{{
			ID: "lib1", Name: "NAS", Path: lib, Enabled: true,
		}},
	}
	if err := os.MkdirAll(cfg.DataDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if got := resolveVaultDir(cfg); filepath.Clean(got) != filepath.Clean(realVault) {
		t.Fatalf("resolveVaultDir = %q, want %q", got, realVault)
	}
	if filepath.Clean(cfg.VaultDir) != filepath.Clean(realVault) {
		t.Fatalf("cfg.VaultDir = %q, want %q", cfg.VaultDir, realVault)
	}
}

// TestAdoptLegacyVaultKey 新实例自带的口令配置与旧容器不匹配时,应自动接管旧数据目录里的 vault.json。
func TestAdoptLegacyVaultKey(t *testing.T) {
	prev := vaultKeyScanDrives
	vaultKeyScanDrives = false
	t.Cleanup(func() { vaultKeyScanDrives = prev })

	s := newVaultTestServer(t)
	mustSetupVault(t, s, "old-pass")
	tok := mustUnlockVault(t, s, "old-pass")
	uploadVaultFile(t, s, tok, "", "keep.txt", []byte("legacy-data"))

	raw, err := os.ReadFile(s.vaultCfgPath())
	if err != nil {
		t.Fatalf("read vault.json: %v", err)
	}
	// 模拟旧版安装的数据目录(与本实例 DataDir 不同,但含同一把旧密钥)
	legacyDir := filepath.Join(s.cfg.DataDir, "linnas-data")
	if err := os.MkdirAll(legacyDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(legacyDir, "vault.json"), raw, 0o600); err != nil {
		t.Fatal(err)
	}
	// 换上一把同口令但不同的新密钥:能通过口令校验,却解不开已有容器
	newCfg, err := newVaultConfig("old-pass")
	if err != nil {
		t.Fatal(err)
	}
	if err := s.writeVaultCfg(newCfg); err != nil {
		t.Fatal(err)
	}

	rec := callVaultHandler(t, s.handleVaultUnlock, http.MethodPost, "/api/vault/unlock",
		map[string]string{"password": "old-pass"})
	if rec.Code != http.StatusOK {
		t.Fatalf("unlock status = %d, want 200; body: %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		Token string `json:"token"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode unlock response: %v", err)
	}
	if resp.Token == "" {
		t.Fatal("empty vault token")
	}
	if _, ok := vaultListNames(t, s, resp.Token, "")["keep.txt"]; !ok {
		t.Fatal("旧容器在接管旧密钥后仍不可见")
	}
	if _, err := os.Stat(s.vaultCfgPath() + ".bak"); err != nil {
		t.Fatalf("expected vault.json.bak backup: %v", err)
	}
}
