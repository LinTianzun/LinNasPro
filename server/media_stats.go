package main

import (
	"sort"
	"strconv"
	"strings"
)

// ============================================================
//  媒体库统计:时间轴年份 / 月份分布 + 自动相册(顶层目录聚合)
//  只统计已索引媒体;taken_time 为 0 的历史行由迁移与回填保证不会长期存在。
// ============================================================

// MediaYearCount 是某个年份的媒体数量。
type MediaYearCount struct {
	Year  string `json:"year"`
	Count int64  `json:"count"`
}

// MediaMonthCount 是某年某月的媒体数量。
type MediaMonthCount struct {
	Year  string `json:"year"`
	Month int    `json:"month"`
	Count int64  `json:"count"`
}

// MediaAlbum 是自动相册:媒体库根目录下的一级文件夹。
type MediaAlbum struct {
	LibID  string `json:"libId"`
	Path   string `json:"path"`
	Name   string `json:"name"`
	Count  int64  `json:"count"`
	Cover  string `json:"cover,omitempty"`
	Latest int64  `json:"latest,omitempty"`
}

// MediaStats 是媒体库的筛选与相册概览。
type MediaStats struct {
	Total  int64             `json:"total"`
	Years  []MediaYearCount  `json:"years"`
	Months []MediaMonthCount `json:"months"`
	Albums []MediaAlbum      `json:"albums"`
}

// mediaStatsWhere 构造统计用的 WHERE 子句(与 QueryMedia 的过滤语义一致)。
func mediaStatsWhere(kind, libID, prefix string, hidden []string) (string, []any) {
	where := "kind = ? AND is_dir = 0 AND taken_time > 0"
	args := []any{kind}
	if libID != "" {
		where += " AND lib_id = ?"
		args = append(args, libID)
	}
	if prefix != "" {
		p := strings.TrimSuffix(strings.ReplaceAll(prefix, "\\", "/"), "/")
		where += ` AND (path = ? COLLATE NOCASE OR path LIKE ? ESCAPE '\')`
		args = append(args, p, likeEscape(p)+"/%")
	}
	for _, hp := range hidden {
		hp = strings.TrimSuffix(strings.ReplaceAll(hp, "\\", "/"), "/")
		if hp == "" {
			continue
		}
		where += ` AND path <> ? COLLATE NOCASE AND path NOT LIKE ? ESCAPE '\'`
		args = append(args, hp, likeEscape(hp)+"/%")
	}
	return where, args
}

// MediaStats 统计媒体库的年份 / 月份分布与自动相册。
func (ix *Index) MediaStats(kind, libID, prefix string, hidden []string) (MediaStats, error) {
	st := MediaStats{Years: []MediaYearCount{}, Months: []MediaMonthCount{}, Albums: []MediaAlbum{}}
	where, args := mediaStatsWhere(kind, libID, prefix, hidden)
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM files WHERE `+where, args...).Scan(&st.Total); err != nil {
		return st, err
	}

	// 年份与月份合并成一次扫描:年份计数由月份结果按年累加得出。
	// 原来年 / 月各跑一条 GROUP BY,等于把同一批行扫两遍、strftime 也算两遍;
	// 而每个月份行必然带年份,年计数完全可以从月结果推出来。
	rows, err := ix.db.Query(`SELECT
			strftime('%Y', taken_time, 'unixepoch', 'localtime') AS y,
			strftime('%m', taken_time, 'unixepoch', 'localtime') AS m,
			COUNT(*)
		FROM files WHERE `+where+` GROUP BY y, m ORDER BY y DESC, m DESC`, args...)
	if err != nil {
		return st, err
	}
	var yearIdx = map[string]int{}
	for rows.Next() {
		var y, m *string
		var n int64
		if err := rows.Scan(&y, &m, &n); err != nil {
			_ = rows.Close()
			return st, err
		}
		if y == nil || m == nil || *y == "" || *m == "" {
			continue
		}
		mi, _ := strconv.Atoi(*m)
		st.Months = append(st.Months, MediaMonthCount{Year: *y, Month: mi, Count: n})
		// 月份按年降序排列,同一年连续出现,累加到同一个年份项即可。
		if i, ok := yearIdx[*y]; ok {
			st.Years[i].Count += n
		} else {
			yearIdx[*y] = len(st.Years)
			st.Years = append(st.Years, MediaYearCount{Year: *y, Count: n})
		}
	}
	if err := rows.Err(); err != nil {
		_ = rows.Close()
		return st, err
	}
	_ = rows.Close()

	// 先按直接父目录聚合,再在 Go 侧归并到「库根下的一级目录」。
	// SQLite 的 MAX(taken_time) 搭配裸列 path,会取到时间最大的那一行作为封面。
	rows, err = ix.db.Query(`SELECT lib_id, parent, COUNT(*), COALESCE(MAX(taken_time), 0), path
		FROM files WHERE `+where+` GROUP BY lib_id, parent`, args...)
	if err != nil {
		return st, err
	}
	type albumAgg struct {
		count, latest int64
		cover         string
	}
	byPath := map[string]*albumAgg{}
	for rows.Next() {
		var lib, parent, cover string
		var count, latest int64
		if err := rows.Scan(&lib, &parent, &count, &latest, &cover); err != nil {
			_ = rows.Close()
			return st, err
		}
		key := albumKeyOf(lib, parent)
		a := byPath[key]
		if a == nil {
			a = &albumAgg{}
			byPath[key] = a
		}
		a.count += count
		if latest > a.latest {
			a.latest = latest
			a.cover = cover
		}
	}
	if err := rows.Err(); err != nil {
		_ = rows.Close()
		return st, err
	}
	_ = rows.Close()

	for key, a := range byPath {
		lib := strings.SplitN(strings.TrimPrefix(key, "/"), "/", 2)[0]
		name := key[strings.LastIndex(key, "/")+1:]
		st.Albums = append(st.Albums, MediaAlbum{
			LibID: lib, Path: key, Name: name, Count: a.count, Cover: a.cover, Latest: a.latest,
		})
	}
	sort.SliceStable(st.Albums, func(i, j int) bool {
		if st.Albums[i].Count != st.Albums[j].Count {
			return st.Albums[i].Count > st.Albums[j].Count
		}
		return st.Albums[i].Path < st.Albums[j].Path
	})
	if len(st.Albums) > 200 {
		st.Albums = st.Albums[:200]
	}
	return st, nil
}

// albumKeyOf 把直接父目录归并到存储库根下的第一层目录。
// 例如 /lib1/2026/05/04 → /lib1/2026;/lib1 本身表示「根目录」。
func albumKeyOf(libID, parent string) string {
	parent = strings.TrimSuffix(strings.ReplaceAll(parent, "\\", "/"), "/")
	root := "/" + libID
	if parent == "" || parent == root {
		return root
	}
	if !strings.HasPrefix(parent, root+"/") {
		return parent
	}
	rest := strings.TrimPrefix(parent, root+"/")
	if i := strings.Index(rest, "/"); i > 0 {
		rest = rest[:i]
	}
	return root + "/" + rest
}
