package main

// ============================================================
//  存储清理建议:GET /api/storage/suggestions?lib=
//
//  只读聚合接口,不执行任何删除。把三类「可清理候选」汇总成统一条目:
//    ① 重复文件——复用最近一次重复扫描缓存(dupScanState.groups),
//       按「可回收体积 = 组内大小之和 - 最大一份」降序取前 10 组;
//    ② 大文件——与 /api/storage/large 同源查询(size >= 500MB,按体积降序取前 10);
//    ③ 长期未改动——size >= 100MB 且 mod_time 早于 730 天前,按体积降序取前 10。
//
//  lib 参数支持单个、逗号分隔或重复参数(lib=lib1,lib2 / lib=lib1&lib=lib2),
//  与 /api/storage/large 一样按库过滤。
//
//  totalReclaimBytes 只累计 duplicate 组的浪费字节 + stale 条目字节;
//  大文件不计入(大文件本身不是「浪费」)。大文件与 stale 可能命中同一 path,
//  由于大文件从不累加,同一 path 只会经 stale 计一次,天然满足「取 stale 优先」。
// ============================================================

import (
	"fmt"
	"net/http"
	"os"
	"sort"
	"strings"
	"time"
)

const (
	// suggestLargeMinBytes 是大文件建议的门槛(与 /api/storage/large 默认语义一致)。
	suggestLargeMinBytes = int64(500) << 20 // 500 MB
	// suggestStaleMinBytes 是长期未改动建议的最小体积。
	suggestStaleMinBytes = int64(100) << 20 // 100 MB
	// suggestStaleDays 是「长期未改动」的天数阈值。
	suggestStaleDays = 730
	// suggestTopN 是每类建议返回的最大条数。
	suggestTopN = 10
	// duparcMaxArchiveBytes 是参与重复归档识别的单个归档大小上限(500MB)。
	duparcMaxArchiveBytes = int64(500) << 20
	// duparcMaxArchives 是一次建议最多计算的归档数量。
	duparcMaxArchives = 500
)

// suggestItem 是 GET /api/storage/suggestions 返回的单个清理建议。
type suggestItem struct {
	ID     string   `json:"id"`
	Kind   string   `json:"kind"` // duplicate | large | stale
	Title  string   `json:"title"`
	Detail string   `json:"detail"`
	Bytes  int64    `json:"bytes"`
	Count  int      `json:"count"`
	Paths  []string `json:"paths"`
}

// handleStorageSuggestions GET /api/storage/suggestions?lib=
// 返回只读的清理建议列表。空索引/从未扫描过重复返回空列表(200),
// 不返回 503 —— 该接口是「给建议」而非「执行操作」,没有候选也应正常。
func (s *Server) handleStorageSuggestions(w http.ResponseWriter, r *http.Request) {
	libs := parseSuggestLibs(r.URL.Query()["lib"])

	items := []suggestItem{}
	items = append(items, s.dupSuggestions(libs)...)
	items = append(items, s.duparcSuggestions(libs)...)
	items = append(items, s.largeSuggestions(libs)...)
	items = append(items, s.staleSuggestions(libs)...)

	// 只累计重复组的浪费字节与 stale 字节;大文件不计入。
	var totalReclaim int64
	for _, it := range items {
		switch it.Kind {
		case "duplicate", "duparc", "stale":
			totalReclaim += it.Bytes
		}
	}

	writeJSON(w, 200, map[string]any{
		"items":             items,
		"totalReclaimBytes": totalReclaim,
		"generatedAt":       time.Now().Unix(),
	})
}

// parseSuggestLibs 解析 lib 参数:支持单个、逗号分隔与重复参数,去空去重。
func parseSuggestLibs(vals []string) []string {
	out := []string{}
	seen := map[string]bool{}
	for _, v := range vals {
		for _, part := range strings.Split(v, ",") {
			part = strings.TrimSpace(part)
			if part == "" || seen[part] {
				continue
			}
			seen[part] = true
			out = append(out, part)
		}
	}
	return out
}

// suggestLibClause 把 lib_id IN (...) 条件并入 where 与参数;libs 为空则原样返回。
func suggestLibClause(where string, args []any, libs []string) (string, []any) {
	if len(libs) == 0 {
		return where, args
	}
	ph := make([]string, len(libs))
	for i, l := range libs {
		ph[i] = "?"
		args = append(args, l)
	}
	return where + " AND lib_id IN (" + strings.Join(ph, ",") + ")", args
}

// querySuggestFiles 按统一口径查询文件行(忽略完全隐藏),体积降序取前 limit 条。
func (s *Server) querySuggestFiles(where string, args []any, limit int) ([]IndexHit, error) {
	where, args = s.appendHiddenClause(where, args)
	q := `SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE ` + where +
		` ORDER BY size DESC, path ASC LIMIT ?`
	rows, err := s.index.db.Query(q, append(args, limit)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanHits(rows)
}

// dupSuggestions 从最近一次重复扫描缓存生成重复文件建议(按浪费体积降序取前 10 组)。
func (s *Server) dupSuggestions(libs []string) []suggestItem {
	if s.dup == nil {
		return nil
	}
	libSet := make(map[string]bool, len(libs))
	for _, l := range libs {
		libSet[l] = true
	}

	s.dup.mu.Lock()
	groups := make([]dupGroup, len(s.dup.groups))
	copy(groups, s.dup.groups)
	s.dup.mu.Unlock()

	type cand struct {
		bytes int64
		count int
		name  string
		paths []string
	}
	cands := []cand{}
	for _, g := range groups {
		kept := make([]dupFile, 0, len(g.Files))
		for _, f := range g.Files {
			if len(libSet) > 0 && !libSet[f.LibID] {
				continue
			}
			kept = append(kept, f)
		}
		if len(kept) < 2 {
			continue
		}
		// 稳定排序:路径小写升序,和 groupDuplicates 的输出风格一致。
		sort.SliceStable(kept, func(i, j int) bool {
			return strings.ToLower(kept[i].Path) < strings.ToLower(kept[j].Path)
		})
		var sum, max int64
		paths := make([]string, 0, len(kept))
		for _, f := range kept {
			sum += f.Size
			if f.Size > max {
				max = f.Size
			}
			paths = append(paths, f.Path)
		}
		name := kept[0].Name
		if name == "" {
			name = BaseVirtual(kept[0].Path)
		}
		cands = append(cands, cand{
			bytes: sum - max, // 去重后浪费的字节 = 组内总和 - 保留一份
			count: len(kept),
			name:  name,
			paths: paths,
		})
	}

	sort.SliceStable(cands, func(i, j int) bool {
		if cands[i].bytes != cands[j].bytes {
			return cands[i].bytes > cands[j].bytes
		}
		return cands[i].count > cands[j].count
	})
	if len(cands) > suggestTopN {
		cands = cands[:suggestTopN]
	}

	items := make([]suggestItem, 0, len(cands))
	for i, c := range cands {
		items = append(items, suggestItem{
			ID:     fmt.Sprintf("dup-%d", i+1),
			Kind:   "duplicate",
			Title:  "重复文件：" + c.name,
			Detail: fmt.Sprintf("%d 个文件内容相同，可留 1 份", c.count),
			Bytes:  c.bytes,
			Count:  c.count,
			Paths:  c.paths,
		})
	}
	return items
}

// largeSuggestions 查询 >= 500MB 的大文件,按体积降序取前 10。
func (s *Server) largeSuggestions(libs []string) []suggestItem {
	if s.index == nil {
		return nil
	}
	where := "is_dir = 0 AND size >= ?"
	args := []any{suggestLargeMinBytes}
	where, args = suggestLibClause(where, args, libs)
	hits, err := s.querySuggestFiles(where, args, suggestTopN)
	if err != nil {
		return nil
	}
	return hitsToSuggestItems(hits, "large")
}

// staleSuggestions 查询 size >= 100MB 且 mod_time 早于 730 天前的文件,按体积降序取前 10。
func (s *Server) staleSuggestions(libs []string) []suggestItem {
	if s.index == nil {
		return nil
	}
	cutoff := time.Now().AddDate(0, 0, -suggestStaleDays).Unix()
	where := "is_dir = 0 AND size >= ? AND mod_time > 0 AND mod_time < ?"
	args := []any{suggestStaleMinBytes, cutoff}
	where, args = suggestLibClause(where, args, libs)
	hits, err := s.querySuggestFiles(where, args, suggestTopN)
	if err != nil {
		return nil
	}
	return hitsToSuggestItems(hits, "stale")
}

// ---------------------------------------------------------------------------
//  ④ 重复归档:按归档指纹分组,>=2 份才算候选。
//  只读:仅给出提示,不删除任何文件;大文件 / 数量受上限保护,避免扫爆。
// ---------------------------------------------------------------------------

// duparcSuggestions 按归档指纹把内容相同的归档分组,>=2 份才算候选。
// Bytes 累计「多出来的份数」的体积(sum - 最大一份),与重复文件口径一致。
func (s *Server) duparcSuggestions(libs []string) []suggestItem {
	if s.index == nil || s.cfg == nil {
		return nil
	}
	hits, err := s.queryArchivesForDup(libs, duparcMaxArchives)
	if err != nil || len(hits) == 0 {
		return nil
	}
	type arcFile struct {
		path string
		size int64
	}
	groups := map[string][]arcFile{}
	for _, h := range hits {
		kind := archiveKindOf(h.Name)
		if kind == archiveNone {
			kind = archiveKindOf(h.Path)
		}
		if kind == archiveNone {
			continue
		}
		_, abs, rerr := s.cfg.Resolve(h.Path)
		if rerr != nil {
			continue
		}
		st, serr := os.Stat(abs)
		if serr != nil || st.IsDir() || st.Size() > duparcMaxArchiveBytes {
			continue
		}
		fp, count, ferr := archiveFingerprint(abs, kind)
		if ferr != nil || count == 0 {
			continue
		}
		groups[fp] = append(groups[fp], arcFile{path: h.Path, size: st.Size()})
	}

	type cand struct {
		bytes int64
		count int
		name  string
		paths []string
	}
	cands := []cand{}
	for _, files := range groups {
		if len(files) < 2 {
			continue
		}
		sort.SliceStable(files, func(i, j int) bool {
			return strings.ToLower(files[i].path) < strings.ToLower(files[j].path)
		})
		var sum, max int64
		paths := make([]string, 0, len(files))
		for _, f := range files {
			sum += f.size
			if f.size > max {
				max = f.size
			}
			paths = append(paths, f.path)
		}
		cands = append(cands, cand{
			bytes: sum - max,
			count: len(files),
			name:  BaseVirtual(files[0].path),
			paths: paths,
		})
	}
	sort.SliceStable(cands, func(i, j int) bool {
		if cands[i].bytes != cands[j].bytes {
			return cands[i].bytes > cands[j].bytes
		}
		if cands[i].count != cands[j].count {
			return cands[i].count > cands[j].count
		}
		return cands[i].name < cands[j].name
	})
	if len(cands) > suggestTopN {
		cands = cands[:suggestTopN]
	}

	items := make([]suggestItem, 0, len(cands))
	for i, c := range cands {
		items = append(items, suggestItem{
			ID:     fmt.Sprintf("duparc-%d", i+1),
			Kind:   "duparc",
			Title:  "重复归档：" + c.name,
			Detail: fmt.Sprintf("%d 个归档内容相同，可留 1 份，可回收 %s", c.count, suggestSizeText(c.bytes)),
			Bytes:  c.bytes,
			Count:  c.count,
			Paths:  c.paths,
		})
	}
	return items
}

// queryArchivesForDup 查询候选归档文件行(按扩展名过滤,排除完全隐藏),按路径升序取前 limit 条。
func (s *Server) queryArchivesForDup(libs []string, limit int) ([]IndexHit, error) {
	where := "is_dir = 0 AND size > 0 AND size <= ? AND " +
		"(lower(name) LIKE '%.zip' OR lower(name) LIKE '%.tar' OR lower(name) LIKE '%.tgz' OR lower(name) LIKE '%.gz')"
	args := []any{duparcMaxArchiveBytes}
	where, args = suggestLibClause(where, args, libs)
	where, args = s.appendHiddenClause(where, args)
	q := `SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE ` + where +
		` ORDER BY path ASC LIMIT ?`
	rows, err := s.index.db.Query(q, append(args, limit)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanHits(rows)
}

// hitsToSuggestItems 把大文件/长期未改动查询结果转成建议条目(单文件,count=1)。
func hitsToSuggestItems(hits []IndexHit, kind string) []suggestItem {
	items := make([]suggestItem, 0, len(hits))
	for i, h := range hits {
		name := h.Name
		if name == "" {
			name = BaseVirtual(h.Path)
		}
		var title, detail, idPrefix string
		switch kind {
		case "stale":
			idPrefix = "stale"
			title = "长期未改动：" + name
			detail = fmt.Sprintf("超过 %d 天未改动，占用 %s", suggestStaleDays, suggestSizeText(h.Size))
		default: // large
			idPrefix = "large"
			title = "大文件：" + name
			detail = "单个大文件，占用 " + suggestSizeText(h.Size)
		}
		items = append(items, suggestItem{
			ID:     fmt.Sprintf("%s-%d", idPrefix, i+1),
			Kind:   kind,
			Title:  title,
			Detail: detail,
			Bytes:  h.Size,
			Count:  1,
			Paths:  []string{h.Path},
		})
	}
	return items
}

// suggestSizeText 把字节数格式化成便于阅读的文本(如 "1.5 GB")。
func suggestSizeText(n int64) string {
	const unit = 1024
	if n < unit {
		return fmt.Sprintf("%d B", n)
	}
	units := "KMGTPE"
	div, exp := int64(unit), 0
	for x := n / unit; x >= unit && exp < len(units)-1; x /= unit {
		div *= unit
		exp++
	}
	return fmt.Sprintf("%.1f %cB", float64(n)/float64(div), units[exp])
}
