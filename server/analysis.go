package main

import (
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"io"
	"log"
	"net/http"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  存储空间分析:汇总 / 大文件 Top N / 重复文件候选
//  重复文件扫描为后台异步,一次只允许一个;结果缓存供轮询。
//  删除复用现有 POST /api/delete(移入回收站),必须人工确认。
// ============================================================

// dupFile 是重复文件组里的一个文件(路径为虚拟路径)。
type dupFile struct {
	LibID   string `json:"libId"`
	Path    string `json:"path"`
	Name    string `json:"name"`
	Size    int64  `json:"size"`
	ModTime int64  `json:"modTime"`
	Kind    string `json:"kind"`
}

// dupGroup 是一组「同大小且抽样哈希相同」的重复文件。
type dupGroup struct {
	Size  int64     `json:"size"`
	Hash  string    `json:"hash"`
	Files []dupFile `json:"files"`
}

// dupCandidate 是扫描阶段的内部结构:虚拟路径 + 绝对路径(用于抽样哈希)。
type dupCandidate struct {
	LibID   string
	VPath   string
	Name    string
	Size    int64
	ModTime int64
	Kind    string
	Abs     string
}

// dupScanState 保存重复扫描的进度与结果(受 mu 保护,后台写、HTTP 读)。
type dupScanState struct {
	mu              sync.Mutex
	scanning        bool
	done            int
	total           int
	scannedAt       int64
	minSize         int64
	kind            string // 为空表示全部类型;图片 / 视频可单独扫描
	groups          []dupGroup
	candidateGroups int
	candidateFiles  int
	wastedBytes     int64
}

// maxDupCandidateFiles 是参与哈希计算的文件数量上限,避免爆量。
const maxDupCandidateFiles = 20000

// dupSampleChunk 是抽样哈希每段读取的字节数。
const dupSampleChunk = 4096

func newDupScanState() *dupScanState {
	return &dupScanState{groups: []dupGroup{}}
}

// removePaths 从上次重复扫描结果里剔除已删除的路径(含其子路径),
// 并重算可释放空间。这样批量清理后再次读取状态就能立即看到变化,
// 不需要等下一次完整扫描。
func (st *dupScanState) removePaths(paths []string) {
	if len(paths) == 0 {
		return
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	if len(st.groups) == 0 {
		return
	}
	groups := make([]dupGroup, 0, len(st.groups))
	var files int
	var wasted int64
	for _, g := range st.groups {
		kept := make([]dupFile, 0, len(g.Files))
		for _, f := range g.Files {
			if pathRemoved(f.Path, paths) {
				continue
			}
			kept = append(kept, f)
		}
		if len(kept) < 2 {
			continue
		}
		g.Files = kept
		groups = append(groups, g)
		files += len(kept)
		wasted += g.Size * int64(len(kept)-1)
	}
	st.groups = groups
	st.candidateGroups = len(groups)
	st.candidateFiles = files
	st.wastedBytes = wasted
}

// pathRemoved 判断 vpath 是否等于某个被删除路径,或位于被删除目录之下。
func pathRemoved(vpath string, removed []string) bool {
	for _, p := range removed {
		if p == "" {
			continue
		}
		if vpath == p {
			return true
		}
		if strings.HasPrefix(vpath, strings.TrimSuffix(p, "/")+"/") {
			return true
		}
	}
	return false
}

// handleStorageSummary GET /api/storage/summary — 每库文件数与占用字节。
func (s *Server) handleStorageSummary(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	type libStat struct {
		ID    string `json:"id"`
		Name  string `json:"name"`
		Path  string `json:"path"`
		Files int64  `json:"files"`
		Bytes int64  `json:"bytes"`
	}

	// 先按库聚合索引行(is_dir=0)。
	type agg struct{ files, bytes int64 }
	byLib := map[string]agg{}
	sumWhere, sumArgs := s.appendHiddenClause("is_dir = 0", nil)
	rows, err := s.index.db.Query(
		`SELECT lib_id, COUNT(*), COALESCE(SUM(size), 0) FROM files WHERE `+sumWhere+` GROUP BY lib_id`, sumArgs...)
	if err != nil {
		writeErr(w, 500, "统计失败: "+err.Error())
		return
	}
	for rows.Next() {
		var id string
		var a agg
		if err := rows.Scan(&id, &a.files, &a.bytes); err != nil {
			_ = rows.Close()
			writeErr(w, 500, "统计失败: "+err.Error())
			return
		}
		byLib[id] = a
	}
	if err := rows.Err(); err != nil {
		_ = rows.Close()
		writeErr(w, 500, "统计失败: "+err.Error())
		return
	}
	_ = rows.Close()

	libs := make([]libStat, 0, len(s.cfg.Libraries))
	var totalFiles, totalBytes int64
	for _, lib := range s.cfg.Libraries {
		a := byLib[lib.ID]
		libs = append(libs, libStat{ID: lib.ID, Name: lib.Name, Path: lib.Path, Files: a.files, Bytes: a.bytes})
		totalFiles += a.files
		totalBytes += a.bytes
	}
	writeJSON(w, 200, map[string]any{
		"libs":       libs,
		"totalFiles": totalFiles,
		"totalBytes": totalBytes,
	})
}

// handleStorageLarge GET /api/storage/large
// 参数:lib / kind / minSizeMB / olderThanDays / sort=size|time|name / order=desc|asc / limit / offset。
// 返回当前页 items,以及筛选后的 total(总数)与 totalSize(合计字节),便于前端展示占比。
func (s *Server) handleStorageLarge(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	q := r.URL.Query()
	libID := q.Get("lib")
	kind := strings.TrimSpace(q.Get("kind"))

	limit, _ := strconv.Atoi(q.Get("limit"))
	if limit <= 0 {
		limit = 100
	}
	if limit > 500 {
		limit = 500
	}
	offset, _ := strconv.Atoi(q.Get("offset"))
	if offset < 0 {
		offset = 0
	}
	minSizeMB, _ := strconv.Atoi(q.Get("minSizeMB"))
	if minSizeMB < 0 {
		minSizeMB = 0
	}
	minSize := int64(minSizeMB) * 1024 * 1024

	where := "is_dir = 0"
	args := []any{}
	if libID != "" {
		where += " AND lib_id = ?"
		args = append(args, libID)
	}
	if kind != "" {
		where += " AND kind = ?"
		args = append(args, kind)
	}
	if minSize > 0 {
		where += " AND size >= ?"
		args = append(args, minSize)
	}
	// 长期未访问:索引没有访问时间,用修改时间近似(至少 olderThanDays 天未变动)。
	if olderThanDays, _ := strconv.Atoi(q.Get("olderThanDays")); olderThanDays > 0 {
		cutoff := time.Now().AddDate(0, 0, -olderThanDays).Unix()
		where += " AND mod_time > 0 AND mod_time < ?"
		args = append(args, cutoff)
	}

	// 完全隐藏的文件不计入存储分析。
	where, args = s.appendHiddenClause(where, args)

	order := "size DESC"
	switch q.Get("sort") {
	case "time":
		order = "mod_time DESC"
	case "name":
		order = "name COLLATE NOCASE ASC"
	}
	if strings.EqualFold(q.Get("order"), "asc") {
		switch {
		case strings.HasPrefix(order, "size"):
			order = "size ASC"
		case strings.HasPrefix(order, "mod_time"):
			order = "mod_time ASC"
		default:
			order = "name COLLATE NOCASE DESC"
		}
	}

	// 聚合:筛选后的总数与合计占用(不受分页影响)。
	var total int
	var totalSize int64
	if err := s.index.db.QueryRow(
		`SELECT COUNT(*), COALESCE(SUM(size), 0) FROM files WHERE `+where, args...,
	).Scan(&total, &totalSize); err != nil {
		writeErr(w, 500, "查询失败: "+err.Error())
		return
	}

	pageArgs := append(append([]any{}, args...), limit, offset)
	rows, err := s.index.db.Query(
		`SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE `+where+
			` ORDER BY `+order+` LIMIT ? OFFSET ?`, pageArgs...)
	if err != nil {
		writeErr(w, 500, "查询失败: "+err.Error())
		return
	}
	defer rows.Close()
	items, err := scanHits(rows)
	if err != nil {
		writeErr(w, 500, "查询失败: "+err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{
		"items":     items,
		"count":     len(items),
		"total":     total,
		"totalSize": totalSize,
		"limit":     limit,
		"offset":    offset,
	})
}

// handleStorageDupScan POST /api/storage/duplicates/scan {lib,minSizeMB} — 启动后台扫描。
func (s *Server) handleStorageDupScan(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	var req struct {
		Lib       string   `json:"lib"`
		MinSizeMB int      `json:"minSizeMB"`
		Exclude   []string `json:"exclude"`
		Kind      string   `json:"kind"`
	}
	// body 可空;解析错误时用默认值。
	_ = readJSON(r, &req)
	req.Kind = strings.TrimSpace(req.Kind)
	if req.Kind != "image" && req.Kind != "video" && req.Kind != "audio" {
		req.Kind = ""
	}
	if req.Kind != "" {
		// 与媒体库口径一致:被「不在媒体库展示」的目录不参与重复照片 / 视频识别。
		req.Exclude = append(req.Exclude, mediaHiddenPrefixes(s.cfg)...)
	}
	if req.MinSizeMB < 0 {
		req.MinSizeMB = 0
	}
	if req.MinSizeMB > 1024*1024 {
		req.MinSizeMB = 1024 * 1024
	}
	// 照片 / 视频单独扫描时允许 0 字节起,避免小图或截图被默认 1MB 门槛漏掉。
	if req.MinSizeMB == 0 && req.Kind == "" {
		req.MinSizeMB = 1
	}
	minSize := int64(req.MinSizeMB) * 1024 * 1024

	s.dup.mu.Lock()
	if s.dup.scanning {
		s.dup.mu.Unlock()
		writeJSON(w, 200, map[string]bool{"started": false, "busy": true})
		return
	}
	s.dup.scanning = true
	s.dup.done = 0
	s.dup.total = 0
	s.dup.minSize = minSize
	s.dup.kind = req.Kind
	s.dup.groups = []dupGroup{}
	s.dup.candidateGroups = 0
	s.dup.candidateFiles = 0
	s.dup.wastedBytes = 0
	s.dup.mu.Unlock()

	go s.runDupScan(req.Lib, minSize, req.Exclude, req.Kind)
	writeJSON(w, 200, map[string]bool{"started": true})
}

// handleStorageDupStatus GET /api/storage/duplicates — 进度与结果。
func (s *Server) handleStorageDupStatus(w http.ResponseWriter, r *http.Request) {
	s.dup.mu.Lock()
	groups := s.dup.groups
	if groups == nil {
		groups = []dupGroup{}
	}
	resp := map[string]any{
		"scanning":        s.dup.scanning,
		"progress":        map[string]int{"done": s.dup.done, "total": s.dup.total},
		"scannedAt":       s.dup.scannedAt,
		"minSize":         s.dup.minSize,
		"kind":            s.dup.kind,
		"groups":          groups,
		"candidateGroups": s.dup.candidateGroups,
		"candidateFiles":  s.dup.candidateFiles,
		"wastedBytes":     s.dup.wastedBytes,
	}
	s.dup.mu.Unlock()
	writeJSON(w, 200, resp)
}

// dupCandidateQuery 构造「同大小至少 2 个」的候选查询。
// 末尾的 LIMIT 占位符由调用方绑定(见 maxDupCandidateFiles),用来给候选读取量
// 设一个硬上限——没有 LIMIT 时 SQLite 会把全部候选行物化后再排序。
func dupCandidateQuery(base, inner string) string {
	return `SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE ` + base +
		` AND size IN (` + inner + ` GROUP BY size HAVING COUNT(*) >= 2) ORDER BY size DESC LIMIT ?`
}

// runDupScan 执行一次后台重复扫描:按大小分组 → 抽样哈希 → 合并最终组。
// exclude 是虚拟路径前缀列表,命中这些目录(含子目录)的文件不参与扫描。
// kind 非空时只扫描该类型(例如 image 用于「重复照片」)。
func (s *Server) runDupScan(libID string, minSize int64, exclude []string, kind string) {
	defer func() {
		s.dup.mu.Lock()
		s.dup.scanning = false
		s.dup.scannedAt = time.Now().Unix()
		s.dup.mu.Unlock()
	}()

	// 1) 只取「同大小至少 2 个」的候选(用子查询在 SQLite 里先筛)。
	base := "is_dir = 0 AND size >= ?"
	args := []any{minSize}
	inner := "SELECT size FROM files WHERE is_dir = 0 AND size >= ?"
	iargs := []any{minSize}
	if kind != "" {
		base += " AND kind = ?"
		args = append(args, kind)
		inner += " AND kind = ?"
		iargs = append(iargs, kind)
	}
	if libID != "" {
		base += " AND lib_id = ?"
		args = append(args, libID)
		inner += " AND lib_id = ?"
		iargs = append(iargs, libID)
	}
	// 排除目录:按虚拟路径前缀过滤(如 /lib1/tmp 排除其全部子文件)。
	for _, ex := range exclude {
		ex = strings.TrimSuffix(strings.ReplaceAll(strings.TrimSpace(ex), "\\", "/"), "/")
		if ex == "" {
			continue
		}
		base += " AND path NOT LIKE ? ESCAPE '\\'"
		args = append(args, likeEscape(ex)+"/%")
		inner += " AND path NOT LIKE ? ESCAPE '\\'"
		iargs = append(iargs, likeEscape(ex)+"/%")
	}
	if hc, hargs := s.hiddenFilesClause(); hc != "" {
		base += " AND " + hc
		args = append(args, hargs...)
		inner += " AND " + hc
		iargs = append(iargs, hargs...)
	}
	// LIMIT 与候选上限对齐:原来没有 LIMIT,SQLite 会把所有「同大小 ≥2」的行
	// 全物化出来再排序,几万个重复文件时是一大笔白读的 IO + 内存;
	// 而下游本来就只收集 maxDupCandidateFiles 条,多读的行最终都被丢弃。
	query := dupCandidateQuery(base, inner)
	args = append(args, iargs...)
	args = append(args, maxDupCandidateFiles)

	rows, err := s.index.db.Query(query, args...)
	if err != nil {
		log.Printf("重复文件扫描查询失败: %v", err)
		return
	}
	var candidates []dupCandidate
	for rows.Next() {
		var f dupCandidate
		if err := rows.Scan(&f.LibID, &f.VPath, &f.Name, &f.Size, &f.ModTime, &f.Kind); err != nil {
			continue
		}
		if len(candidates) >= maxDupCandidateFiles {
			continue // 兜底:SQL 已 LIMIT,这里只是防御性上限
		}
		_, abs, rerr := s.cfg.Resolve(f.VPath)
		if rerr != nil {
			continue
		}
		f.Abs = abs
		candidates = append(candidates, f)
	}
	if err := rows.Err(); err != nil {
		_ = rows.Close()
		log.Printf("重复文件扫描读取失败: %v", err)
		return
	}
	_ = rows.Close()

	// 2)+3) 对候选文件抽样哈希并合并最终组,过程中更新进度。
	groups := groupDuplicates(candidates, func(done, total int) {
		s.dup.mu.Lock()
		s.dup.done = done
		s.dup.total = total
		s.dup.mu.Unlock()
	})

	// 4) 汇总并写回结果。
	var candidateFiles int
	var wastedBytes int64
	for _, g := range groups {
		candidateFiles += len(g.Files)
		wastedBytes += g.Size * int64(len(g.Files)-1)
	}
	s.dup.mu.Lock()
	s.dup.groups = groups
	s.dup.candidateGroups = len(groups)
	s.dup.candidateFiles = candidateFiles
	s.dup.wastedBytes = wastedBytes
	s.dup.mu.Unlock()
	log.Printf("重复文件扫描完成: %d 组 / %d 个文件 / 可节省 %d 字节", len(groups), candidateFiles, wastedBytes)
}

// sampleHashOfFile 计算文件的抽样哈希:size + 至多 3 段(f头/中间/尾)各 4096 字节。
// 文件小于 3 段时退化为读取全部(此时 size 已足够小,整体读入)。
func sampleHashOfFile(p string, size int64) (string, error) {
	f, err := os.Open(p)
	if err != nil {
		return "", err
	}
	defer f.Close()

	h := sha256.New()
	var sz [8]byte
	binary.LittleEndian.PutUint64(sz[:], uint64(size))
	_, _ = h.Write(sz[:])

	const chunk = dupSampleChunk
	if size <= int64(chunk)*3 {
		buf := make([]byte, size)
		if size > 0 {
			n, rerr := io.ReadFull(f, buf)
			if rerr != nil && rerr != io.ErrUnexpectedEOF && rerr != io.EOF {
				return "", rerr
			}
			_, _ = h.Write(buf[:n])
		}
	} else {
		offsets := []int64{0, size/2 - chunk/2, size - chunk}
		buf := make([]byte, chunk)
		for _, off := range offsets {
			n, rerr := f.ReadAt(buf, off)
			if rerr != nil && rerr != io.EOF {
				return "", rerr
			}
			_, _ = h.Write(buf[:n])
		}
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

// groupDuplicates 按 size 分组 → 对 size 组内文件抽样哈希 → 合并成最终重复组。
// onProgress(可选)在每个文件哈希后回调 done/total。
func groupDuplicates(files []dupCandidate, onProgress func(done, total int)) []dupGroup {
	bySize := map[int64][]dupCandidate{}
	var sizes []int64
	for _, f := range files {
		if _, ok := bySize[f.Size]; !ok {
			sizes = append(sizes, f.Size)
		}
		bySize[f.Size] = append(bySize[f.Size], f)
	}

	var candidateGroups [][]dupCandidate
	for _, sz := range sizes {
		if g := bySize[sz]; len(g) >= 2 {
			candidateGroups = append(candidateGroups, g)
		}
	}

	total := 0
	for _, g := range candidateGroups {
		total += len(g)
	}
	done := 0
	if onProgress != nil {
		onProgress(0, total)
	}

	groups := []dupGroup{}
	for _, g := range candidateGroups {
		byHash := map[string][]dupFile{}
		var hashes []string
		for _, f := range g {
			// GO-P-11:抽样哈希是后台重 IO,必须和索引扫描/正文抽取一样进全局限流,
			// 否则重复扫描进行中浏览与播放会被磁盘读竞争拖慢。
			var h string
			var herr error
			withBGIO(func() { h, herr = sampleHashOfFile(f.Abs, f.Size) })
			done++
			if onProgress != nil {
				onProgress(done, total)
			}
			if herr != nil {
				continue // 读失败的文件跳过
			}
			if _, ok := byHash[h]; !ok {
				hashes = append(hashes, h)
			}
			byHash[h] = append(byHash[h], dupFile{
				LibID: f.LibID, Path: f.VPath, Name: f.Name,
				Size: f.Size, ModTime: f.ModTime, Kind: f.Kind,
			})
		}
		for _, h := range hashes {
			fg := byHash[h]
			if len(fg) < 2 {
				continue
			}
			sort.Slice(fg, func(i, j int) bool {
				return strings.ToLower(fg[i].Path) < strings.ToLower(fg[j].Path)
			})
			groups = append(groups, dupGroup{Size: fg[0].Size, Hash: h, Files: fg})
		}
	}
	// 组按可节省空间从大到小排序,便于前端展示。
	sort.SliceStable(groups, func(i, j int) bool {
		wi := groups[i].Size * int64(len(groups[i].Files)-1)
		wj := groups[j].Size * int64(len(groups[j].Files)-1)
		if wi != wj {
			return wi > wj
		}
		return groups[i].Size > groups[j].Size
	})
	return groups
}
