package main

import (
	"io/fs"
	"log"
	"os"
	"path/filepath"
	"strings"
	"sync"
)

// ============================================================
//  保险箱目录自动识别 / 旧版接管
//
//  旧版 LinNAS 与早期 LinNasPro 可能把保险箱放在盘符根或库根
//  (H:\.linNasVault),而当前配置里写的是库内 (H:\NAS\.linNasVault)。
//  启动时探测若干候选位置,自动切到真正有数据的目录,避免
//  「升级后保险箱是空的 / 数据对不上」。
//
//  判定标准是「数据量」而不是「容器个数」:盘符根那种只有几个测试小文件
//  的目录会输给真正装着几个 GB 的库内保险箱。
// ============================================================

// legacyVaultMinBytes 是「接管另一个目录」所需的最小数据量门槛,
// 避免几个空壳/测试容器把用户正常配置的小保险箱顶掉。
const legacyVaultMinBytes = 8 << 20 // 8 MB

// resolveVaultDir 返回启动时解析出的保险箱实际目录;必要时把接管结果写回配置。
func resolveVaultDir(cfg *Config) string {
	if cfg == nil {
		return ""
	}
	configured := strings.TrimSpace(cfg.VaultDir)
	if configured != "" {
		configured = filepath.Clean(configured)
	}

	// 默认位置(忽略显式配置后的计算结果)
	plainCfg := *cfg
	plainCfg.VaultDir = ""
	fallback := vaultDirForConfig(&plainCfg)

	type candidate struct {
		dir        string
		files      int
		containers int
		bytes      int64
	}
	// 先把候选目录去重收集起来,再并发探测。
	// 候选数是 2 + 2×存储库数 + 2,每个探测最多走 2 万条目;串行时启动耗时
	// 随「库数 × 2 万」线性增长,而这几条路径互相独立、没有共享状态。
	seen := map[string]bool{}
	var dirs []string
	add := func(dir string) {
		if strings.TrimSpace(dir) == "" {
			return
		}
		dir = filepath.Clean(dir)
		key := strings.ToLower(dir)
		if seen[key] {
			return
		}
		seen[key] = true
		dirs = append(dirs, dir)
	}
	add(configured)
	add(fallback)
	for _, l := range cfg.Libraries {
		if !l.Enabled || strings.TrimSpace(l.Path) == "" {
			continue
		}
		p := filepath.Clean(l.Path)
		add(filepath.Join(p, ".linNasVault"))
		if parent := filepath.Dir(p); parent != p {
			add(filepath.Join(parent, ".linNasVault"))
		}
	}
	add(filepath.Join(cfg.DataDir, "vault"))
	add(filepath.Join(filepath.Dir(cfg.DataDir), legacyDataDirName, "vault"))

	probes := probeVaultDirs(dirs)
	var cands []candidate
	for i, dir := range dirs {
		if probes[i].files == 0 {
			continue
		}
		cands = append(cands, candidate{
			dir: dir, files: probes[i].files,
			containers: probes[i].containers, bytes: probes[i].bytes,
		})
	}

	if len(cands) == 0 {
		if configured != "" {
			return configured
		}
		return fallback
	}
	best := cands[0]
	for _, c := range cands[1:] {
		if vaultCandidateBetter(c.bytes, c.containers, c.files, best.bytes, best.containers, best.files) {
			best = c
		}
	}
	if configured == "" {
		log.Printf("保险箱目录自动识别: %s (文件 %d 个,加密容器 %d 个,%.1f MB)", best.dir, best.files, best.containers, float64(best.bytes)/(1<<20))
		cfg.VaultDir = best.dir
		return best.dir
	}
	if strings.EqualFold(best.dir, configured) {
		return configured
	}
	// 配置指向的目录是空的:直接接管探测到的真实数据。
	cfgFiles, _, cfgBytes := probeVaultDir(configured)
	if cfgFiles == 0 || (best.bytes >= legacyVaultMinBytes && cfgBytes*4 < best.bytes) {
		log.Printf("保险箱目录自动接管旧数据: %s (%.1f MB / %d 个文件) → %s (%.1f MB / %d 个文件,加密容器 %d 个)",
			configured, float64(cfgBytes)/(1<<20), cfgFiles,
			best.dir, float64(best.bytes)/(1<<20), best.files, best.containers)
		cfg.VaultDir = best.dir
		_ = cfg.SaveConfig()
		return best.dir
	}
	return configured
}

// vaultCandidateBetter 按「数据量 > 容器数 > 文件数」比较两个候选目录。
func vaultCandidateBetter(bytes int64, containers, files int, bestBytes int64, bestContainers, bestFiles int) bool {
	if bytes != bestBytes {
		return bytes > bestBytes
	}
	if containers != bestContainers {
		return containers > bestContainers
	}
	return files > bestFiles
}

// vaultProbe 是一次目录探测的结果。
type vaultProbe struct {
	files      int
	containers int
	bytes      int64
}

// probeVaultDirs 并发探测多个候选目录,返回顺序与入参一致。
// 并发度取 4:候选目录多在机械盘/网络盘上,再高只会互相抢磁头。
func probeVaultDirs(dirs []string) []vaultProbe {
	out := make([]vaultProbe, len(dirs))
	if len(dirs) == 0 {
		return out
	}
	sem := make(chan struct{}, 4)
	var wg sync.WaitGroup
	for i := range dirs {
		wg.Add(1)
		sem <- struct{}{}
		go func(i int) {
			defer wg.Done()
			defer func() { <-sem }()
			files, containers, bytes := probeVaultDir(dirs[i])
			out[i] = vaultProbe{files: files, containers: containers, bytes: bytes}
		}(i)
	}
	wg.Wait()
	return out
}

// probeVaultDir 统计目录里的文件数、.lvault 容器数与总字节数,用于判断数据量。
func probeVaultDir(dir string) (files, containers int, bytes int64) {
	info, err := os.Stat(dir)
	if err != nil || !info.IsDir() {
		return 0, 0, 0
	}
	const maxEntries = 20000
	_ = filepath.WalkDir(dir, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if p == dir || d.IsDir() {
			return nil
		}
		name := strings.ToLower(d.Name())
		if strings.HasSuffix(name, ".part") || strings.HasSuffix(name, ".tmp") {
			return nil
		}
		files++
		if strings.HasSuffix(name, vaultExt) {
			containers++
		}
		if fi, ierr := d.Info(); ierr == nil {
			bytes += fi.Size()
		}
		if files >= maxEntries {
			return fs.SkipAll
		}
		return nil
	})
	return files, containers, bytes
}
