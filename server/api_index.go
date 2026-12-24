package main

import (
	"errors"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
)

// indexUpdate 挂接一次增量索引更新(后台执行,索引不可用时为 no-op)。
// 文件被移动/改名/删除/上传/恢复/保险箱导入导出/WebDAV 写操作后调用。
func (s *Server) indexUpdate(changes ...IndexChange) {
	if s.index == nil || len(changes) == 0 {
		return
	}
	s.index.UpdatePaths(s.cfg, changes...)
}

// filterHits 只保留当前确实存在于存储库所选路径内、且不属于保险箱的条目,
// 防止索引里残留的旧路径(例如库路径改小前扫到的整盘文件)混进结果。
// mode 决定保留文件、文件夹还是两者:file 只保留文件,dir 只保留目录,all 两者都保留。
//
// 实现分三阶段,尽量把 500 条命中的系统调用开销压下来:
//  1. 顺序:词法解析 + 库根/父目录校验(均带缓存,大面积命中共享同一父目录);
//  2. 批量:对候选条目并发限流地做一次 os.Lstat,取代逐条串行 stat;
//  3. 顺序:对符号链接/junction 退回 Config.Resolve,再做 mode 过滤,保持原顺序。
func (s *Server) filterHits(hits []IndexHit, mode string) []IndexHit {
	mode = normalizeSearchMode(mode)
	out := make([]IndexHit, 0, len(hits))
	if len(hits) == 0 {
		return out
	}
	// 每次请求只建一个校验器:库根与父目录的真实路径在本请求内复用,
	// 避免每条命中都重复付 finalPath 的代价(见 hitVerifier 注释)。
	v := newHitVerifier(s)
	type candidate struct {
		hit      IndexHit
		abs      string
		noFollow bool
	}
	cands := make([]candidate, 0, len(hits))
	for _, h := range hits {
		lib, abs, err := v.resolveLexical(h.Path)
		if err != nil {
			continue
		}
		if withinRoot(v.vault, abs) {
			continue
		}
		noFollow, ok := v.prepare(abs, lib)
		if !ok {
			continue
		}
		cands = append(cands, candidate{hit: h, abs: abs, noFollow: noFollow})
	}
	if len(cands) == 0 {
		return out
	}
	paths := make([]string, len(cands))
	for i := range cands {
		paths[i] = filepath.Clean(cands[i].abs)
	}
	infos, errs := batchLstat(paths)
	for i, c := range cands {
		if errs[i] != nil {
			continue
		}
		st := infos[i]
		if st == nil {
			continue
		}
		if !c.noFollow && st.Mode()&os.ModeSymlink != 0 {
			// 条目本身是符号链接 / junction:真实位置取决于目标,退回完整校验。
			if _, _, rerr := s.cfg.Resolve(c.hit.Path); rerr != nil {
				continue
			}
			st2, e := os.Stat(paths[i])
			if e != nil {
				continue
			}
			st = st2
		}
		if mode == SearchModeDir && !st.IsDir() {
			continue
		}
		if mode == SearchModeFile && st.IsDir() {
			continue
		}
		out = append(out, c.hit)
	}
	return out
}

// hitStatWorkers 是批量 Lstat 的并发上限,避免宽查询一次性开过多句柄。
const hitStatWorkers = 32

// batchLstat 并发限流地对一组路径做 os.Lstat,结果按输入顺序返回。
// 小批量(≤4)直接串行,避免 goroutine 开销。
func batchLstat(paths []string) ([]os.FileInfo, []error) {
	n := len(paths)
	infos := make([]os.FileInfo, n)
	errs := make([]error, n)
	if n <= 4 {
		for i, p := range paths {
			infos[i], errs[i] = os.Lstat(p)
		}
		return infos, errs
	}
	sem := make(chan struct{}, hitStatWorkers)
	var wg sync.WaitGroup
	for i := 0; i < n; i++ {
		sem <- struct{}{}
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			defer func() { <-sem }()
			infos[i], errs[i] = os.Lstat(paths[i])
		}(i)
	}
	wg.Wait()
	return infos, errs
}

// hitVerifier 在一次请求内缓存「库根真实路径」与「父目录真实路径」,替代逐条命中的
// Config.Resolve。后者每次都走 verifyRealPath→finalPath,而 Windows 上 finalPath 是
// 一次 os.Open + 两次 GetFinalPathNameByHandleW(实测约 90–100µs),搜索按 500 条取数
// 时单这一项就要 100ms 以上。
//
// 语义与 Config.Resolve 等价:条目不是符号链接时,它的真实路径等于「父目录真实路径
// + 文件名」,所以校验父目录即可推出条目位置;条目本身是符号链接 / junction 时,
// 退回完整的 Resolve 检查,防御强度不变。
type hitVerifier struct {
	cfg   *Config
	vault string // 保险箱目录,本请求内不变
	roots map[string]rootCheck
	dirs  map[string]dirCheck
}

// rootCheck 记录库根的真实路径解析结果。
type rootCheck struct {
	realPath string
	ok       bool // 根可解析且确认存在
	missing  bool // 根不存在:与 verifyRealPath 一致,放行后由 Lstat 决定
}

// dirCheck 记录目录的真实路径是否落在库根内。
type dirCheck struct {
	ok bool
}

func newHitVerifier(s *Server) *hitVerifier {
	return &hitVerifier{
		cfg:   s.cfg,
		vault: s.vaultDir(),
		roots: make(map[string]rootCheck, len(s.cfg.Libraries)),
		dirs:  make(map[string]dirCheck),
	}
}

// resolveLexical 复刻 Config.Resolve 的前半段(词法边界校验),不做真实路径解析。
func (v *hitVerifier) resolveLexical(vpath string) (*Library, string, error) {
	if vpath == "" {
		vpath = "/"
	}
	vpath = strings.ReplaceAll(vpath, "\\", "/")
	vpath = path.Clean("/" + strings.TrimPrefix(vpath, "/"))

	parts := strings.Split(strings.TrimPrefix(vpath, "/"), "/")
	libID := parts[0]
	if libID == "" {
		return nil, "", errNoLibrary
	}
	lib := v.cfg.LibraryByID(libID)
	if lib == nil || !lib.Enabled {
		return nil, "", errNoLibrary
	}
	rel := ""
	if len(parts) > 1 {
		rel = strings.Join(parts[1:], "/")
	}
	abs := filepath.Clean(lib.Path)
	if rel != "" {
		abs = filepath.Join(lib.Path, filepath.FromSlash(rel))
	}
	if !withinRoot(lib.Path, abs) {
		return nil, "", errBadPath
	}
	return lib, abs, nil
}

// root 返回库根的真实路径(按库缓存,每请求每库只解析一次)。
func (v *hitVerifier) root(lib *Library) rootCheck {
	if rc, ok := v.roots[lib.ID]; ok {
		return rc
	}
	var rc rootCheck
	real, err := finalPath(filepath.Clean(lib.Path))
	switch {
	case err == nil:
		rc = rootCheck{realPath: real, ok: true}
	case errors.Is(err, os.ErrNotExist):
		// 与 verifyRealPath 一致:库根离线时放行,由后续 Lstat 判定条目是否存在。
		rc = rootCheck{missing: true}
	}
	v.roots[lib.ID] = rc
	return rc
}

// dir 判断目录的真实路径是否在库根内(按目录缓存)。
func (v *hitVerifier) dir(rc rootCheck, dir string) bool {
	if d, ok := v.dirs[dir]; ok {
		return d.ok
	}
	ok := false
	if real, err := finalPath(dir); err == nil && withinRoot(rc.realPath, real) {
		ok = true
	}
	v.dirs[dir] = dirCheck{ok: ok}
	return ok
}

// prepare 做 Lstat 之前的静态校验。返回 noFollow 表示该条目无需跟随符号链接
// (库根离线、或命中库根自身),ok=false 表示该条目不应出现在结果里。
func (v *hitVerifier) prepare(abs string, lib *Library) (noFollow bool, ok bool) {
	rc := v.root(lib)
	if rc.missing {
		// 与 verifyRealPath 一致:库根离线时放行,由后续 Lstat 判定条目是否存在。
		return true, true
	}
	if !rc.ok {
		return false, false
	}
	clean := filepath.Clean(abs)
	if clean == filepath.Clean(lib.Path) {
		// 存储库根自身:父目录在库外,直接以根的真实路径判定。
		return true, true
	}
	if !v.dir(rc, filepath.Dir(clean)) {
		return false, false
	}
	return false, true
}

// handleSearch 按名称搜索文件 / 文件夹(全库或指定库)。
// GET /api/search?q=xxx&lib=lib1&limit=100&type=file|dir|all
// type 缺省为 file,保持旧客户端只搜文件的行为。
func (s *Server) handleSearch(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	q := r.URL.Query().Get("q")
	lib := r.URL.Query().Get("lib")
	mode := normalizeSearchMode(r.URL.Query().Get("type"))
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	// 先取较大集合再排序截断,保证按时间 / 大小排序时不会只排前 100 条。
	hits, err := s.index.Search(q, lib, 500, mode)
	if err != nil {
		writeErr(w, 500, "搜索失败: "+err.Error())
		return
	}
	hits = s.filterHits(hits, mode)
	// 完全隐藏(库 MediaHide)的文件不出现在任何搜索结果里。
	// 注意:放在 handleSearch 而不是 filterHits,因为合集媒体解析也复用 filterHits
	// 且要求绕过 MediaHide(collections_test.go 有断言)。
	if hidden := s.hiddenPrefixes(); len(hidden) > 0 && len(hits) > 0 {
		kept := hits[:0]
		for _, h := range hits {
			if !vpathMediaHidden(hidden, h.Path) {
				kept = append(kept, h)
			}
		}
		hits = kept
	}
	// 未指定排序时保留索引默认顺序(目录优先 / 媒体类型分组)。
	if sortBy := r.URL.Query().Get("sort"); sortBy != "" {
		sortSearchHits(hits, sortBy, r.URL.Query().Get("order"))
	}
	if len(hits) > limit {
		hits = hits[:limit]
	}
	writeJSONGzip(w, r, 200, hits)
}

// sortSearchHits 按名称 / 时间 / 大小排序搜索结果;order 为空时名称升序、时间降序。
func sortSearchHits(hits []IndexHit, sortBy, order string) {
	desc := order == "desc"
	if order == "" {
		desc = sortBy == "mtime"
	}
	less := func(i, j int) bool { return hits[i].Name < hits[j].Name }
	switch sortBy {
	case "mtime":
		less = func(i, j int) bool { return hits[i].ModTime < hits[j].ModTime }
	case "size":
		less = func(i, j int) bool { return hits[i].Size < hits[j].Size }
	}
	sort.SliceStable(hits, func(i, j int) bool {
		if desc {
			return less(j, i)
		}
		return less(i, j)
	})
}

// handleMedia 媒体库列表(视频/图片/音频)。
// GET /api/media?type=video&lib=&sort=taken|mtime|name|size&order=asc|desc
//
//	&from=&to=(unix 秒,按 taken_time 筛选)&minSizeMB=&prefix=(虚拟路径前缀,相册下钻)
//	&offset=0&limit=100
func (s *Server) handleMedia(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	q := r.URL.Query()
	kind := q.Get("type")
	if kind == "" {
		kind = "video"
	}
	offset, _ := strconv.Atoi(q.Get("offset"))
	limit, _ := strconv.Atoi(q.Get("limit"))
	from, _ := strconv.ParseInt(q.Get("from"), 10, 64)
	to, _ := strconv.ParseInt(q.Get("to"), 10, 64)
	minSizeMB, _ := strconv.Atoi(q.Get("minSizeMB"))
	hits, err := s.index.QueryMedia(MediaQuery{
		Kind:    kind,
		LibID:   q.Get("lib"),
		SortBy:  q.Get("sort"),
		Order:   q.Get("order"),
		Prefix:  q.Get("prefix"),
		From:    from,
		To:      to,
		MinSize: int64(minSizeMB) * 1024 * 1024,
		Ext:     strings.ToLower(strings.TrimPrefix(q.Get("ext"), ".")),
		Offset:  offset,
		Limit:   limit,
		Hidden:  mediaHiddenPrefixes(s.cfg),
	})
	if err != nil {
		writeErr(w, 500, "查询失败: "+err.Error())
		return
	}
	writeJSONGzip(w, r, 200, s.filterHits(hits, SearchModeFile))
}

// handleMediaStats GET /api/media/stats?type=image&lib=&prefix=
// 返回年份 / 月份分布与自动相册(库根下一级目录),供时间轴筛选与相册分类使用。
func (s *Server) handleMediaStats(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	q := r.URL.Query()
	kind := q.Get("type")
	if kind == "" {
		kind = "image"
	}
	st, err := s.index.MediaStats(kind, q.Get("lib"), q.Get("prefix"), mediaHiddenPrefixes(s.cfg))
	if err != nil {
		writeErr(w, 500, "统计失败: "+err.Error())
		return
	}
	// 库根目录的自动相册用存储库名称展示,比 "/lib1" 更友好。
	names := map[string]string{}
	for _, lib := range s.cfg.Libraries {
		names["/"+lib.ID] = lib.Name
	}
	for i := range st.Albums {
		if n := names[st.Albums[i].Path]; n != "" {
			st.Albums[i].Name = n
		}
	}
	writeJSON(w, 200, st)
}

// handleReindex 触发后台重建索引。
func (s *Server) handleReindex(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	s.index.ScanAll(s.cfg)
	writeJSON(w, 200, map[string]bool{"started": true})
}

// handleIndexStatus 返回扫描状态与各类型计数。
func (s *Server) handleIndexStatus(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	st := s.index.Status()
	st["stats"] = s.index.Stats()
	writeJSON(w, 200, st)
}

// handleIndexRefresh POST /api/index/refresh {lib} — 立即触发一次对账(可指定单库)。
func (s *Server) handleIndexRefresh(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	var req struct {
		Lib string `json:"lib"`
	}
	_ = readJSON(r, &req) // body 可空
	if libID := strings.TrimSpace(req.Lib); libID != "" {
		s.index.RescanLib(s.cfg, libID)
	} else {
		s.index.ReconcileAll(s.cfg)
	}
	writeJSON(w, 200, map[string]bool{"started": true})
}
