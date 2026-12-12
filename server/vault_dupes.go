package main

// 保险箱重复文件扫描。
//
// 存储空间分析里的重复扫描按存储库读明文，看不到保险箱(容器加密)里的内容；
// 保险箱只能在解锁态下逐个容器解密后算哈希。因此这里单独实现：
// 遍历保险箱 → 按明文大小预分组 → 只对大小相同的文件流式解密算 SHA-256 →
// 大小 + 哈希都相同才算一组重复。扫描在后台跑，一次只允许一个，结果缓存供轮询。

import (
	"crypto/sha256"
	"encoding/hex"
	"io"
	"io/fs"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

type vaultDupFile struct {
	Path string `json:"path"`
	Name string `json:"name"`
	Size int64  `json:"size"`
}

type vaultDupGroup struct {
	Size  int64          `json:"size"`
	Hash  string         `json:"hash"`
	Files []vaultDupFile `json:"files"`
	Waste int64          `json:"waste"` // 这组里除保留一份外的多余字节数
}

type vaultDupState struct {
	mu         sync.Mutex
	running    bool
	done       bool
	scanned    int
	total      int
	current    string
	files      int
	groups     []vaultDupGroup
	startedAt  int64
	finishedAt int64
	err        string
}

var vaultDupes vaultDupState

// handleVaultDupStatus GET /api/vault/dupes — 进度与结果(只读,可反复轮询)。
func (s *Server) handleVaultDupStatus(w http.ResponseWriter, r *http.Request) {
	if !vaultAuthed(r) {
		writeErr(w, 401, "保险箱未解锁")
		return
	}
	vaultDupes.mu.Lock()
	defer vaultDupes.mu.Unlock()
	groups := vaultDupes.groups
	if groups == nil {
		groups = []vaultDupGroup{}
	}
	writeJSON(w, 200, map[string]any{
		"running":    vaultDupes.running,
		"done":       vaultDupes.done,
		"scanned":    vaultDupes.scanned,
		"total":      vaultDupes.total,
		"current":    vaultDupes.current,
		"files":      vaultDupes.files,
		"groups":     groups,
		"startedAt":  vaultDupes.startedAt,
		"finishedAt": vaultDupes.finishedAt,
		"error":      vaultDupes.err,
	})
}

// handleVaultDupScan POST /api/vault/dupes/scan — 启动一次后台扫描。
func (s *Server) handleVaultDupScan(w http.ResponseWriter, r *http.Request) {
	mk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(mk)
	vaultDupes.mu.Lock()
	if vaultDupes.running {
		vaultDupes.mu.Unlock()
		writeErr(w, 409, "扫描已在进行中")
		return
	}
	vaultDupes.mu.Unlock()

	// 后台协程必须拿一份独立的密钥副本(请求返回后原切片会被清零)。
	vmk := append([]byte(nil), mk...)
	roots := s.vaultDirsAll()

	vaultDupes.mu.Lock()
	vaultDupes.running = true
	vaultDupes.done = false
	vaultDupes.scanned = 0
	vaultDupes.total = 0
	vaultDupes.current = ""
	vaultDupes.files = 0
	vaultDupes.groups = nil
	vaultDupes.err = ""
	vaultDupes.startedAt = time.Now().Unix()
	vaultDupes.finishedAt = 0
	vaultDupes.mu.Unlock()

	go func() {
		defer zeroKeyBytes(vmk)
		// 多根:逐个根扫描,进度按已完成根的量做偏移累加。
		var groups []vaultDupGroup
		files := 0
		base, grand := 0, 0
		var err error
		for _, root := range roots {
			if fi, serr := os.Stat(root); serr != nil || !fi.IsDir() {
				continue
			}
			var g []vaultDupGroup
			var n int
			g, n, err = collectVaultDuplicates(vmk, root, func(scanned, total int, cur string) {
				vaultDupes.mu.Lock()
				vaultDupes.scanned = base + scanned
				vaultDupes.total = base + total
				vaultDupes.current = cur
				vaultDupes.mu.Unlock()
			})
			if err != nil {
				break
			}
			groups = append(groups, g...)
			files += n
			base += n
			grand += n
		}
		vaultDupes.mu.Lock()
		vaultDupes.running = false
		vaultDupes.done = err == nil
		vaultDupes.files = files
		vaultDupes.groups = groups
		if err != nil {
			vaultDupes.err = err.Error()
		}
		vaultDupes.current = ""
		vaultDupes.finishedAt = time.Now().Unix()
		vaultDupes.mu.Unlock()
	}()

	writeJSON(w, 200, map[string]any{"started": true})
}

// collectVaultDuplicates 真正的扫描逻辑(与 HTTP 解耦,便于单测)。
// 返回重复组(按可回收字节降序)与扫描到的文件数。
func collectVaultDuplicates(mk []byte, root string, progress func(scanned, total int, cur string)) ([]vaultDupGroup, int, error) {
	type item struct {
		abs  string
		rel  string
		name string
		size int64
	}
	var items []item
	err := filepath.WalkDir(root, func(p string, d fs.DirEntry, werr error) error {
		if werr != nil {
			return nil // 单个条目读不了不影响整体
		}
		if d.IsDir() {
			return nil
		}
		low := strings.ToLower(d.Name())
		if strings.HasSuffix(low, ".part") || strings.HasSuffix(low, ".tmp") {
			return nil
		}
		rel, rerr := filepath.Rel(root, p)
		if rerr != nil {
			return nil
		}
		rel = filepath.ToSlash(rel)
		if isVaultCoversPath(rel) {
			return nil // 封面专用目录属于系统目录,不参与清理
		}
		info, ierr := d.Info()
		if ierr != nil || info.Size() == 0 {
			return nil
		}
		// 磁盘文件名是 token(.lvault),返回给前端要用显示名 + 所在目录拼出
		// 用户在保险箱里看到的相对路径(目录名在磁盘上就是明文,不需要解码)。
		it := item{abs: p, rel: rel, name: d.Name(), size: info.Size()}
		if isEncryptedContainer(p) {
			disp, h, derr := vaultContainerDisplay(mk, p)
			if derr != nil {
				return nil
			}
			if disp != "" {
				it.name = disp
			}
			it.size = h.PlainSize
			if it.size <= 0 {
				return nil
			}
		}
		if dirRel := filepath.ToSlash(filepath.Dir(rel)); dirRel != "." {
			it.rel = dirRel + "/" + it.name
		} else {
			it.rel = it.name
		}
		items = append(items, it)
		return nil
	})
	if err != nil {
		return nil, 0, err
	}

	// 先按大小分组,只有同大小的文件才值得解密算哈希。
	bySize := map[int64][]item{}
	for _, it := range items {
		bySize[it.size] = append(bySize[it.size], it)
	}
	var candidates []item
	for _, list := range bySize {
		if len(list) > 1 {
			candidates = append(candidates, list...)
		}
	}

	total := len(candidates)
	groupsByKey := map[string][]vaultDupFile{}
	sizes := map[string]int64{}
	for i, it := range candidates {
		progress(i, total, it.name)
		h, herr := vaultPlainSHA256(mk, it.abs)
		if herr != nil {
			continue
		}
		key := h
		groupsByKey[key] = append(groupsByKey[key], vaultDupFile{Path: it.rel, Name: it.name, Size: it.size})
		sizes[key] = it.size
	}

	out := make([]vaultDupGroup, 0, len(groupsByKey))
	for key, files := range groupsByKey {
		if len(files) < 2 {
			continue
		}
		sort.Slice(files, func(i, j int) bool { return strings.ToLower(files[i].Path) < strings.ToLower(files[j].Path) })
		size := sizes[key]
		out = append(out, vaultDupGroup{
			Size:  size,
			Hash:  key,
			Files: files,
			Waste: size * int64(len(files)-1),
		})
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Waste != out[j].Waste {
			return out[i].Waste > out[j].Waste
		}
		return len(out[i].Files) > len(out[j].Files)
	})
	progress(total, total, "")
	return out, len(items), nil
}

// vaultPlainSHA256 流式解密一个保险箱文件并返回其明文的 SHA-256(十六进制)。
// 旧明文文件直接读盘。
func vaultPlainSHA256(mk []byte, abs string) (string, error) {
	var r io.Reader
	var closers []io.Closer
	if isEncryptedContainer(abs) {
		ef, err := openEncryptedFile(abs, mk)
		if err != nil {
			return "", err
		}
		r = ef
		closers = append(closers, ef)
	} else {
		f, err := os.Open(abs)
		if err != nil {
			return "", err
		}
		r = f
		closers = append(closers, f)
	}
	for _, c := range closers {
		defer c.Close()
	}
	h := sha256.New()
	if _, err := io.Copy(h, r); err != nil {
		return "", err
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}
