package main

import (
	"io/fs"
	"net/http"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// 保险箱「存储库总览」用的每根用量统计。
//
// 语义：usedBytes 是该保险箱根里所有文件的实际占用（含加密头，按磁盘文件大小算），
// totalBytes/freeBytes 是该根所在磁盘卷的容量。前端用 used/total 展示「保险箱已占用 X / 共 Y」，
// 和「我的文件」存储库卡片保持同一口径（都是字节，由前端统一格式化）。

type vaultRootUsage struct {
	UsedBytes  int64 `json:"usedBytes"`
	TotalBytes int64 `json:"totalBytes"`
	FreeBytes  int64 `json:"freeBytes"`
	Files      int64 `json:"files"`
}

type vaultUsageCacheEntry struct {
	at    time.Time
	stat  vaultRootUsage
	found bool
}

var (
	vaultUsageMu    sync.Mutex
	vaultUsageCache = map[string]vaultUsageCacheEntry{}
)

const vaultUsageTTL = 20 * time.Second

// vaultDirUsage 递归统计目录下普通文件的大小与数量，跳过符号链接/junction（避免重复计数与跨盘死循环）。
func vaultDirUsage(dir string) (used int64, files int64) {
	root, err := os.Stat(dir)
	if err != nil || !root.IsDir() {
		return 0, 0
	}
	_ = filepath.WalkDir(dir, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil // 无权限/被删的文件跳过，不影响整体统计
		}
		if d.Type()&os.ModeSymlink != 0 {
			if d.IsDir() {
				return filepath.SkipDir
			}
			return nil
		}
		if d.IsDir() {
			return nil
		}
		info, ierr := d.Info()
		if ierr != nil || !info.Mode().IsRegular() {
			return nil
		}
		used += info.Size()
		files++
		return nil
	})
	return used, files
}

func vaultUsageOf(dir string) vaultRootUsage {
	vaultUsageMu.Lock()
	if e, ok := vaultUsageCache[dir]; ok && time.Since(e.at) < vaultUsageTTL {
		vaultUsageMu.Unlock()
		return e.stat
	}
	vaultUsageMu.Unlock()

	u := vaultRootUsage{}
	if _, err := os.Stat(dir); err == nil {
		u.UsedBytes, u.Files = vaultDirUsage(dir)
	}
	if free, total, err := diskUsage(dir); err == nil {
		u.FreeBytes = int64(free)
		u.TotalBytes = int64(total)
	}

	vaultUsageMu.Lock()
	vaultUsageCache[dir] = vaultUsageCacheEntry{at: time.Now(), stat: u, found: true}
	vaultUsageMu.Unlock()
	return u
}

// libOfPath 找到包含 dir 的存储库（用于主根落在某个库路径时取该库的卷容量）。
func (s *Server) libOfPath(dir string) (Library, bool) {
	clean := filepath.Clean(dir)
	var best Library
	bestLen := -1
	for _, l := range s.libraries() {
		lp := filepath.Clean(l.Path)
		if lp == "" {
			continue
		}
		if clean == lp || len(clean) > len(lp)+1 && clean[:len(lp)+1] == lp+string(filepath.Separator) {
			if len(lp) > bestLen {
				best, bestLen = l, len(lp)
			}
		}
	}
	return best, bestLen >= 0
}

// handleVaultRoots GET /api/vault/roots
// 返回参与保险箱的所有存储库根及其用量，供保险箱最外层做「存储库总览」。
// 需要保险箱已解锁：未解锁时不应透露各库占用情况。
func (s *Server) handleVaultRoots(w http.ResponseWriter, r *http.Request) {
	if !vaultAuthed(r) {
		writeErr(w, 401, "保险箱未解锁")
		return
	}
	roots := s.vaultRoots()
	out := make([]map[string]any, 0, len(roots))
	for _, root := range roots {
		u := vaultUsageOf(root.Dir)
		available := false
		if fi, err := os.Stat(root.Dir); err == nil && fi.IsDir() {
			available = true
		}
		// 主根总是可写；库根取决于该库是否只读/被禁用（与写入路径的校验口径一致）。
		writable := root.ID == ""
		for _, l := range s.libraries() {
			if l.ID == root.ID {
				writable = l.Enabled && !l.ReadOnly
				break
			}
		}
		item := map[string]any{
			"id":         root.ID,
			"libId":      root.ID,
			"name":       root.Name,
			"libName":    root.Name,
			"dir":        root.Dir,
			"usedBytes":  u.UsedBytes,
			"totalBytes": u.TotalBytes,
			"freeBytes":  u.FreeBytes,
			"files":      u.Files,
			"available":  available,
			"writable":   writable,
		}
		if root.ID == "" {
			// 主根：如果它物理上就在某个存储库里（旧版默认落点），带上库信息便于前端展示卷容量归属。
			if lib, ok := s.libOfPath(root.Dir); ok {
				item["libId"] = lib.ID
				item["libName"] = lib.Name
			} else {
				item["name"] = "默认保险箱"
				item["libName"] = "默认保险箱"
			}
		}
		out = append(out, item)
	}
	writeJSON(w, 200, map[string]any{"roots": out})
}
