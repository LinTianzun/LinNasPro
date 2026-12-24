package main

// 保险箱「损坏文件扫描」:逐个打开容器/明文做结构 + 全量解密校验。
// - 加密容器:校验文件头、长度布局(捕获截断/追加),再流式解密全部数据,
//   GCM 认证失败、读取中断、明文长度不符都会记为损坏;
// - 旧明文文件:验证仍可完整读出(捕获磁盘读错误)。
// 扫描在后台执行,一次只允许一个,结果缓存供前端轮询——与重复文件扫描同款形态。

import (
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

type vaultDamagedFile struct {
	Path   string `json:"path"`
	Name   string `json:"name"`
	Reason string `json:"reason"`
	Size   int64  `json:"size"`
}

type vaultIntegrityState struct {
	mu         sync.Mutex
	running    bool
	done       bool
	scanned    int
	total      int
	current    string
	files      int
	damaged    []vaultDamagedFile
	startedAt  int64
	finishedAt int64
	err        string
}

var vaultIntegrity vaultIntegrityState

// invalidateVaultIntegrityScan 保险箱内容变化后清掉旧的损坏扫描结果,避免回显已删除文件。
func invalidateVaultIntegrityScan() {
	vaultIntegrity.mu.Lock()
	defer vaultIntegrity.mu.Unlock()
	if vaultIntegrity.running {
		return
	}
	vaultIntegrity.done = false
	vaultIntegrity.files = 0
	vaultIntegrity.damaged = nil
	vaultIntegrity.err = ""
}

// handleVaultIntegrityStatus GET /api/vault/integrity — 损坏文件扫描进度与结果。
func (s *Server) handleVaultIntegrityStatus(w http.ResponseWriter, r *http.Request) {
	if !vaultAuthed(r) {
		writeErr(w, 401, "保险箱未解锁")
		return
	}
	vaultIntegrity.mu.Lock()
	defer vaultIntegrity.mu.Unlock()
	damaged := vaultIntegrity.damaged
	if damaged == nil {
		damaged = []vaultDamagedFile{}
	}
	writeJSON(w, 200, map[string]any{
		"running":    vaultIntegrity.running,
		"done":       vaultIntegrity.done,
		"scanned":    vaultIntegrity.scanned,
		"total":      vaultIntegrity.total,
		"current":    vaultIntegrity.current,
		"files":      vaultIntegrity.files,
		"damaged":    damaged,
		"startedAt":  vaultIntegrity.startedAt,
		"finishedAt": vaultIntegrity.finishedAt,
		"error":      vaultIntegrity.err,
	})
}

// handleVaultIntegrityScan POST /api/vault/integrity/scan — 启动一次后台扫描。
func (s *Server) handleVaultIntegrityScan(w http.ResponseWriter, r *http.Request) {
	mk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(mk)
	vaultIntegrity.mu.Lock()
	if vaultIntegrity.running {
		vaultIntegrity.mu.Unlock()
		writeErr(w, 409, "扫描已在进行中")
		return
	}
	vaultIntegrity.running = true
	vaultIntegrity.done = false
	vaultIntegrity.scanned = 0
	vaultIntegrity.total = 0
	vaultIntegrity.current = ""
	vaultIntegrity.files = 0
	vaultIntegrity.damaged = nil
	vaultIntegrity.err = ""
	vaultIntegrity.startedAt = time.Now().Unix()
	vaultIntegrity.finishedAt = 0
	vaultIntegrity.mu.Unlock()

	vmk := append([]byte(nil), mk...)
	roots := s.vaultDirsAll()
	go func() {
		defer zeroKeyBytes(vmk)
		var damaged []vaultDamagedFile
		files := 0
		base := 0
		var err error
		for _, root := range roots {
			if fi, serr := os.Stat(root); serr != nil || !fi.IsDir() {
				continue
			}
			var d []vaultDamagedFile
			var n int
			d, n, err = collectVaultIntegrity(vmk, root, func(scanned, total int, cur string) {
				vaultIntegrity.mu.Lock()
				vaultIntegrity.scanned = base + scanned
				vaultIntegrity.total = base + total
				vaultIntegrity.current = cur
				vaultIntegrity.mu.Unlock()
			})
			if err != nil {
				break
			}
			damaged = append(damaged, d...)
			files += n
			base += n
		}
		vaultIntegrity.mu.Lock()
		vaultIntegrity.running = false
		vaultIntegrity.done = err == nil
		vaultIntegrity.files = files
		vaultIntegrity.damaged = damaged
		if err != nil {
			vaultIntegrity.err = err.Error()
		}
		vaultIntegrity.current = ""
		vaultIntegrity.finishedAt = time.Now().Unix()
		vaultIntegrity.mu.Unlock()
	}()
	writeJSON(w, 200, map[string]any{"started": true})
}

type vaultIntegrityItem struct {
	abs  string
	rel  string
	name string
	size int64
}

// collectVaultIntegrity 扫描单个保险箱根目录,返回损坏文件列表与扫描文件数。
func collectVaultIntegrity(mk []byte, root string, progress func(scanned, total int, cur string)) ([]vaultDamagedFile, int, error) {
	var items []vaultIntegrityItem
	err := filepath.WalkDir(root, func(p string, d fs.DirEntry, werr error) error {
		if werr != nil || d.IsDir() {
			return nil
		}
		low := strings.ToLower(d.Name())
		if strings.HasSuffix(low, ".part") || strings.HasSuffix(low, ".tmp") {
			return nil
		}
		info, ierr := d.Info()
		if ierr != nil {
			return nil
		}
		rel, rerr := filepath.Rel(root, p)
		if rerr != nil {
			return nil
		}
		items = append(items, vaultIntegrityItem{
			abs:  p,
			rel:  filepath.ToSlash(rel),
			name: vaultDisplayName(d.Name()),
			size: info.Size(),
		})
		return nil
	})
	if err != nil {
		return nil, 0, err
	}
	total := len(items)
	damaged := make([]vaultDamagedFile, 0)
	results := make([][]vaultDamagedFile, total)
	vaultParallelFor(total, func(i int) {
		it := items[i]
		if d := checkVaultIntegrityItem(mk, it); d != nil {
			results[i] = []vaultDamagedFile{*d}
		}
	})
	for i, it := range items {
		progress(i, total, it.name)
		for _, d := range results[i] {
			damaged = append(damaged, d)
		}
	}
	progress(total, total, "")
	return damaged, total, nil
}

// checkVaultIntegrityItem 返回 nil 表示文件通过校验。
func checkVaultIntegrityItem(mk []byte, it vaultIntegrityItem) *vaultDamagedFile {
	damaged := func(reason string) *vaultDamagedFile {
		return &vaultDamagedFile{Path: it.rel, Name: it.name, Reason: reason, Size: it.size}
	}
	if isEncryptedContainer(it.abs) {
		disp, h, derr := vaultContainerDisplay(mk, it.abs)
		if derr != nil {
			return damaged("容器头损坏或无法读取: " + derr.Error())
		}
		if disp != "" {
			it.name = disp
		}
		it.rel = joinVaultRelDisplay(it.rel, it.name)
		if verr := validateVaultContainerLayout(it.abs, mk); verr != nil {
			return damaged(verr.Error())
		}
		ef, oerr := openEncryptedFile(it.abs, mk)
		if oerr != nil {
			return damaged("打开容器失败: " + oerr.Error())
		}
		n, cerr := io.Copy(io.Discard, ef)
		_ = ef.Close()
		if cerr != nil && !errors.Is(cerr, io.EOF) {
			return damaged("解密校验失败: " + cerr.Error())
		}
		if n != h.PlainSize {
			return damaged(fmt.Sprintf("明文长度不符: 实际 %d 字节, 期望 %d 字节", n, h.PlainSize))
		}
		return nil
	}
	f, oerr := os.Open(it.abs)
	if oerr != nil {
		return damaged("无法打开: " + oerr.Error())
	}
	defer func() { _ = f.Close() }()
	if _, rerr := io.Copy(io.Discard, f); rerr != nil {
		return damaged("读取失败: " + rerr.Error())
	}
	return nil
}

// joinVaultRelDisplay 把磁盘 token 路径替换成显示名(目录保持明文)。
func joinVaultRelDisplay(rel, display string) string {
	rel = filepath.ToSlash(rel)
	if i := strings.LastIndex(rel, "/"); i >= 0 {
		return rel[:i+1] + display
	}
	return display
}