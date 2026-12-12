package main

import (
	"encoding/json"
	"io/fs"
	"log"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// ============================================================
//  旧版保险箱密钥接管
//
//  旧版 LinNAS 的保险箱口令配置 (vault.json) 存在它自己的数据目录里,
//  而 .lvault 容器放在共享的保险箱目录。换到 LinNasPro 后,如果数据目录
//  变了,新实例会生成一份全新的 vault.json —— 同一个口令也会派生出不同
//  的 KEK,于是老容器一个都解不开(列表里只剩 token 文件名 / 播放失败)。
//
//  这里的逻辑:当当前密钥解不开保险箱里的容器时,在有限范围内找旧版
//  vault.json,用用户刚输入的口令逐个试;哪个能解开容器就接管它。
//  只在解锁/创建时按需执行,平时不扫盘。
// ============================================================

// vaultKeyCandidateNames 是旧版/新版可能使用的数据目录名。
var vaultKeyCandidateNames = []string{legacyDataDirName, "linnas-data", "linnaspro-data"}

// vaultKeyScanDrives 控制是否扫描磁盘浅层找旧数据目录(测试里关掉,避免扫真实磁盘)。
var vaultKeyScanDrives = true

// firstVaultContainer 返回 dir 里第一个 .lvault 容器路径(找不到返回 "")。
func firstVaultContainer(dir string) string {
	var found string
	seen := 0
	_ = filepath.WalkDir(dir, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		seen++
		if seen > 20000 || found != "" {
			return fs.SkipAll
		}
		if !d.IsDir() && strings.HasSuffix(strings.ToLower(d.Name()), vaultExt) {
			found = p
			return fs.SkipAll
		}
		return nil
	})
	return found
}

// vaultKeyOpensVault 报告 mk 能否解开 dir 里任意一个容器。
// 目录里没有容器(只有旧明文文件)时无法验证,返回 true(不必接管)。
func vaultKeyOpensVault(mk []byte, dir string) bool {
	if len(mk) != 32 {
		return false
	}
	container := firstVaultContainer(dir)
	if container == "" {
		return true
	}
	h, err := vaultContainerHeader(container)
	if err != nil {
		return true // 容器损坏与密钥无关,别误判成密钥不匹配
	}
	cek, err := unwrapCEK(mk, h.WrappedCEK, h.CekNonce)
	if err != nil {
		return false
	}
	zeroKeyBytes(cek)
	return true
}

// legacyVaultKeyCandidates 收集可能来自旧版安装的 vault.json 路径。
// 范围:自己/各存储库及其父目录的常见数据目录 + 各磁盘浅层扫描(有超时)。
func (s *Server) legacyVaultKeyCandidates() []string {
	dirs := []string{s.cfg.DataDir, s.vaultDir(), filepath.Dir(s.vaultDir())}
	for _, l := range s.cfg.Libraries {
		if strings.TrimSpace(l.Path) == "" {
			continue
		}
		p := filepath.Clean(l.Path)
		dirs = append(dirs, p, filepath.Dir(p))
	}

	var out []string
	seen := map[string]bool{}
	add := func(p string) {
		if strings.TrimSpace(p) == "" {
			return
		}
		p = filepath.Clean(p)
		key := strings.ToLower(p)
		if seen[key] {
			return
		}
		seen[key] = true
		out = append(out, p)
	}
	for _, d := range dirs {
		add(filepath.Join(d, "vault.json"))
		for _, name := range vaultKeyCandidateNames {
			add(filepath.Join(d, name, "vault.json"))
		}
	}

	// 各磁盘浅层扫描:老程序的数据目录常与 exe 同级(如 E:\linNas\server\linnas-data)。
	deadline := time.Now().Add(3 * time.Second)
	if vaultKeyScanDrives {
		for _, drive := range vaultCandidateDrives(dirs) {
			for _, p := range scanDriveForVaultKey(drive, deadline) {
				add(p)
			}
			if len(out) >= 200 {
				break
			}
		}
	}
	return out
}

// vaultCandidateDrives 返回需要扫描的磁盘根(去重)。
func vaultCandidateDrives(dirs []string) []string {
	var out []string
	seen := map[string]bool{}
	for _, d := range dirs {
		vol := strings.TrimSpace(filepath.VolumeName(d))
		if vol == "" {
			continue
		}
		key := strings.ToLower(vol)
		if seen[key] {
			continue
		}
		seen[key] = true
		out = append(out, vol+string(filepath.Separator))
	}
	return out
}

// scanDriveForVaultKey 在磁盘根往下扫不超过 3 层,找名为数据目录且含 vault.json 的目录。
func scanDriveForVaultKey(root string, deadline time.Time) []string {
	var out []string
	depthOf := func(p string) int {
		rel, err := filepath.Rel(root, p)
		if err != nil || rel == "." {
			return 0
		}
		return len(strings.Split(filepath.ToSlash(rel), "/"))
	}
	_ = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if time.Now().After(deadline) || len(out) >= 40 {
			return fs.SkipAll
		}
		if !d.IsDir() {
			return nil
		}
		name := strings.ToLower(d.Name())
		if strings.HasPrefix(name, ".") || strings.HasPrefix(name, "$") {
			return fs.SkipDir
		}
		depth := depthOf(p)
		if depth >= 3 {
			if isVaultDataDirName(name) {
				if _, serr := os.Stat(filepath.Join(p, "vault.json")); serr == nil {
					out = append(out, filepath.Join(p, "vault.json"))
				}
			}
			return fs.SkipDir
		}
		if depth >= 1 && isVaultDataDirName(name) {
			if _, serr := os.Stat(filepath.Join(p, "vault.json")); serr == nil {
				out = append(out, filepath.Join(p, "vault.json"))
			}
		}
		return nil
	})
	return out
}

func isVaultDataDirName(name string) bool {
	for _, n := range vaultKeyCandidateNames {
		if name == n {
			return true
		}
	}
	return false
}

// findVaultKeyForVault 在候选配置里找一份「能用 password 解开且能解开 dir 里容器」的配置。
func findVaultKeyForVault(dir, password string, candidates []string) (*vaultConfig, string) {
	for _, p := range candidates {
		raw, err := os.ReadFile(p)
		if err != nil {
			continue
		}
		var vc vaultConfig
		if err := json.Unmarshal(raw, &vc); err != nil || vc.Salt == "" {
			continue
		}
		vmk, next, uerr := vc.unlockVaultKey(password)
		if uerr != nil {
			continue
		}
		ok := vaultKeyOpensVault(vmk, dir)
		zeroKeyBytes(vmk)
		if !ok {
			continue
		}
		if next != nil {
			return next, p
		}
		cp := vc
		return &cp, p
	}
	return nil, ""
}

// adoptLegacyVaultKey 尝试接管旧版密钥配置;成功后写回 DataDir/vault.json
// (原配置备份为 vault.json.bak),返回接管到的配置。
func (s *Server) adoptLegacyVaultKey(password string) (*vaultConfig, bool) {
	if !s.vaultAnyContainer() {
		return nil, false // 没有加密容器,无从验证,也不需要接管
	}
	var cfg *vaultConfig
	from := ""
	for _, dir := range s.vaultDirsAll() {
		if firstVaultContainer(dir) == "" {
			continue
		}
		if c, f := findVaultKeyForVault(dir, password, s.legacyVaultKeyCandidates()); c != nil {
			cfg, from = c, f
			break
		}
	}
	if cfg == nil {
		return nil, false
	}
	if raw, err := os.ReadFile(s.vaultCfgPath()); err == nil {
		_ = os.WriteFile(s.vaultCfgPath()+".bak", raw, 0o600)
	}
	if err := s.writeVaultCfg(cfg); err != nil {
		log.Printf("保险箱:接管旧密钥配置失败: %v", err)
		return nil, false
	}
	log.Printf("保险箱:已接管旧版密钥配置 %s,旧数据可用原口令解锁", from)
	return cfg, true
}
