package main

import (
	"net/http"
	"sort"
	"os"
	"strconv"
	"strings"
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
func (s *Server) filterHits(hits []IndexHit, mode string) []IndexHit {
	mode = normalizeSearchMode(mode)
	out := make([]IndexHit, 0, len(hits))
	for _, h := range hits {
		_, abs, err := s.cfg.Resolve(h.Path)
		if err != nil {
			continue
		}
		if s.inVault(abs) {
			continue
		}
		st, serr := os.Stat(abs)
		if serr != nil {
			continue
		}
		if mode == SearchModeDir && !st.IsDir() {
			continue
		}
		if mode == SearchModeFile && st.IsDir() {
			continue
		}
		out = append(out, h)
	}
	return out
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
	// 未指定排序时保留索引默认顺序(目录优先 / 媒体类型分组)。
	if sortBy := r.URL.Query().Get("sort"); sortBy != "" {
		sortSearchHits(hits, sortBy, r.URL.Query().Get("order"))
	}
	if len(hits) > limit {
		hits = hits[:limit]
	}
	writeJSON(w, 200, hits)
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
// GET /api/media?type=video&lib=&sort=name|mtime|size&offset=0&limit=100
func (s *Server) handleMedia(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	kind := r.URL.Query().Get("type")
	if kind == "" {
		kind = "video"
	}
	lib := r.URL.Query().Get("lib")
	sortBy := r.URL.Query().Get("sort")
	offset, _ := strconv.Atoi(r.URL.Query().Get("offset"))
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	hidden := mediaHiddenPrefixes(s.cfg)
	hits, err := s.index.Media(kind, lib, sortBy, offset, limit, hidden)
	if err != nil {
		writeErr(w, 500, "查询失败: "+err.Error())
		return
	}
	writeJSON(w, 200, s.filterHits(hits, SearchModeFile))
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
