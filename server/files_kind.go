package main

// 跨库按类型列文件:GET /api/files/by-kind?kind=&lib=&limit=&offset=
//
// 用途:Web「我的文件 → 按类型」视图。检索的是索引表的文件条目,不是磁盘遍历,
// 因此能一秒内跨所有存储库聚合;同时**必须与媒体库口径一致地排除「媒体库不可见」
// (MediaHide)前缀** —— 被标记为不可见的目录/文件不能因为换了入口就露出来。
import (
	"net/http"
	"strconv"
	"strings"
)

// filesKindHit 是返回给前端的单条记录(path 即虚拟路径 vpath)。
type filesKindHit struct {
	LibID   string `json:"libId"`
	LibName string `json:"libName"`
	VPath   string `json:"vpath"`
	Name    string `json:"name"`
	Size    int64  `json:"size"`
	ModTime int64  `json:"modTime"`
	Kind    string `json:"kind"`
	Dir     string `json:"dir"`
}

// docExts / archiveExts 与前端 lib/format.ts 的 fileKind 保持一致;
// 索引里的 kind 只有 video/image/audio/other 四类,文档与压缩包都落在 other 里,
// 因此这两类要按扩展名再筛一层。
var docExts = []string{
	"pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
	"txt", "md", "csv", "json", "xml", "log", "epub", "rtf", "odt", "ods", "odp",
}

var archiveExts = []string{
	"zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "cab",
}

// filesKindWhere 把类型归一到 SQL 条件。
// 返回空条件表示类型非法。args 为占位符参数。
func filesKindWhere(kind string) (string, []any) {
	switch kind {
	case "video", "image", "audio":
		return `kind = ?`, []any{kind}
	case "doc":
		return `kind = 'other' AND (` + likeAnyExt("name", docExts) + `)`, nil
	case "archive":
		return `kind = 'other' AND (` + likeAnyExt("name", archiveExts) + `)`, nil
	case "other":
		return `kind = 'other' AND NOT (` + likeAnyExt("name", docExts) + `) AND NOT (` + likeAnyExt("name", archiveExts) + `)`, nil
	}
	return "", nil
}

// likeAnyExt 生成 "lower(name) LIKE '%.pdf' OR ..." 片段。
func likeAnyExt(col string, exts []string) string {
	parts := make([]string, 0, len(exts))
	for _, e := range exts {
		parts = append(parts, "lower("+col+") LIKE '%."+e+"'")
	}
	return strings.Join(parts, " OR ")
}

// filesKindHiddenClause 把 MediaHide 前缀转成 SQL 排除条件(与媒体库口径一致)。
func filesKindHiddenClause(prefixes []string) (string, []any) {
	if len(prefixes) == 0 {
		return "", nil
	}
	parts := make([]string, 0, len(prefixes))
	args := make([]any, 0, len(prefixes)*2)
	for _, p := range prefixes {
		p = strings.TrimSuffix(strings.ReplaceAll(p, "\\", "/"), "/")
		if p == "" {
			continue
		}
		parts = append(parts, `(path = ? COLLATE NOCASE OR path LIKE ? ESCAPE '\')`)
		args = append(args, p, escapeLike(p)+"/%")
	}
	if len(parts) == 0 {
		return "", nil
	}
	return "NOT (" + strings.Join(parts, " OR ") + ")", args
}

// escapeLike 转义 LIKE 通配符,避免目录名里的 % _ 变成通配。
func escapeLike(s string) string {
	r := strings.NewReplacer(`\`, `\\`, `%`, `\%`, `_`, `\_`)
	return r.Replace(s)
}

// handleFilesByKind GET /api/files/by-kind — 跨库按类型列文件。
func (s *Server) handleFilesByKind(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	q := r.URL.Query()
	kind := strings.ToLower(strings.TrimSpace(q.Get("kind")))
	where, args := filesKindWhere(kind)
	if where == "" {
		writeErr(w, 400, "kind 只能是 video/image/audio/doc/archive/other")
		return
	}

	limit := 120
	if v, err := strconv.Atoi(q.Get("limit")); err == nil && v > 0 && v <= 500 {
		limit = v
	}
	offset := 0
	if v, err := strconv.Atoi(q.Get("offset")); err == nil && v > 0 {
		offset = v
	}

	conds := []string{"is_dir = 0", where}
	if lib := strings.TrimSpace(q.Get("lib")); lib != "" {
		conds = append(conds, "lib_id = ?")
		args = append(args, lib)
	}
	if hidden, hargs := filesKindHiddenClause(mediaHiddenPrefixes(s.cfg)); hidden != "" {
		conds = append(conds, hidden)
		args = append(args, hargs...)
	}
	base := strings.Join(conds, " AND ")

	// 先取当前页,再决定要不要精确计数。
	// 原来不管结果多少都先跑一条 COUNT(*),那是完整一遍扫描;而绝大多数类型
	// (文档 / 压缩包)一页就装得下,此时 total 直接由「偏移 + 本页条数」得出,
	// 一条全扫就省掉了。只有本页装满了才说明可能还有下一页,才需要精确计数。
	pageArgs := append(append([]any{}, args...), limit, offset)
	rows, err := s.index.db.Query(
		`SELECT lib_id, path, name, size, mod_time, kind FROM files WHERE `+base+
			` ORDER BY mod_time DESC LIMIT ? OFFSET ?`, pageArgs...)
	if err != nil {
		writeErr(w, 500, "查询失败: "+err.Error())
		return
	}
	defer rows.Close()

	names := map[string]string{}
	for i := range s.cfg.Libraries {
		names[s.cfg.Libraries[i].ID] = s.cfg.Libraries[i].Name
	}

	items := []filesKindHit{}
	for rows.Next() {
		var h filesKindHit
		if err := rows.Scan(&h.LibID, &h.VPath, &h.Name, &h.Size, &h.ModTime, &h.Kind); err != nil {
			writeErr(w, 500, "读取失败: "+err.Error())
			return
		}
		h.LibName = names[h.LibID]
		h.VPath = strings.ReplaceAll(h.VPath, "\\", "/")
		if i := strings.LastIndex(h.VPath, "/"); i > 0 {
			h.Dir = h.VPath[:i]
		} else {
			h.Dir = "/"
		}
		items = append(items, h)
	}
	if err := rows.Err(); err != nil {
		writeErr(w, 500, "读取失败: "+err.Error())
		return
	}

	total := offset + len(items)
	if len(items) >= limit {
		if err := s.index.db.QueryRow(`SELECT COUNT(*) FROM files WHERE `+base, args...).Scan(&total); err != nil {
			writeErr(w, 500, "查询失败: "+err.Error())
			return
		}
	}

	writeJSON(w, 200, map[string]any{
		"items":  items,
		"total":  total,
		"limit":  limit,
		"offset": offset,
		"kind":   kind,
	})
}
