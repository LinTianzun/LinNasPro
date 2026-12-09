package main

// 「我的文件」左栏徽标计数的一次性聚合:GET /api/counts
//
// 背景:开页时前端曾为 9 个数字分别发请求(5 次 /api/files/by-kind + 收藏 + 合集
// + 分享 + 概览),而每个写操作后还要再来一轮。索引查询本身很快,但 5 次扫描同一张
// 表的 COUNT 浪费了 I/O 与连接;这里用一条带条件聚合的 SQL 一次算完 6 类文件数,
// 再补上用户维度的收藏/合集/分享/回收站数量,前端只发一个请求。
//
// 口径必须与 /api/files/by-kind 一致:排除「媒体库不可见」(MediaHide)前缀,
// 否则左栏数字会大于点进去能看到的条目。
import (
	"net/http"
	"strings"
)

// countsResponse 是 /api/counts 的响应体。
// kinds 的键与前端左栏「按类型」一致:video/image/audio/doc/archive/other。
type countsResponse struct {
	Kinds       map[string]int `json:"kinds"`
	Favorites   int            `json:"favorites"`
	Collections int            `json:"collections"`
	Shares      int            `json:"shares"`
	Trash       int            `json:"trash"`
	Files       int            `json:"files"`
	// TrashRetentionDays 是回收站保留策略(天),0 = 不自动清理。
	// 回收站页面要用它算「剩余 N 天」——以前前端写死 30,管理员改了设置后
	// 倒计时与实际清理时机对不上(填 0 时还会显示一个永远不会到的倒计时)。
	TrashRetentionDays int `json:"trashRetentionDays"`
	// TrashMaxMB 是回收站容量上限(MB),0 = 不限制;前端用它显示「占用/上限」。
	TrashMaxMB int `json:"trashMaxMB"`
}

// countKindsSQL 用一条 SQL 同时算出各类文件数。
// SQLite 里 SUM(布尔表达式) 就是计数;doc/archive/other 要按扩展名再分一次,
// 与 filesKindWhere 保持同一套规则(docExts / archiveExts / likeAnyExt)。
func countKindsSQL(hidden string) string {
	doc := "(" + likeAnyExt("name", docExts) + ")"
	archive := "(" + likeAnyExt("name", archiveExts) + ")"
	other := `(kind = 'other' AND NOT ` + doc + ` AND NOT ` + archive + `)`
	conds := "is_dir = 0"
	if hidden != "" {
		conds += " AND " + hidden
	}
	return `SELECT
		COALESCE(SUM(kind = 'video'), 0),
		COALESCE(SUM(kind = 'image'), 0),
		COALESCE(SUM(kind = 'audio'), 0),
		COALESCE(SUM(kind = 'other' AND ` + doc + `), 0),
		COALESCE(SUM(kind = 'other' AND ` + archive + `), 0),
		COALESCE(SUM(` + other + `), 0),
		COUNT(*)
	FROM files WHERE ` + conds
}

// countVisibleShares 统计当前账号能看到的分享数:admin 看全部,其他人只看自己创建的。
// 与 handleSharesList + handleSharesDelete 的可见性规则一致。
func (s *Server) countVisibleShares(r *http.Request) int {
	if s.shares == nil {
		return 0
	}
	all := s.shares.List()
	u := userFrom(r)
	if u != nil && u.Role == "admin" {
		return len(all)
	}
	name := ""
	if u != nil {
		name = u.Username
	}
	n := 0
	for _, sh := range all {
		if created, ok := sh["createdBy"].(string); ok && created == name && name != "" {
			n++
		}
	}
	return n
}

// handleCounts GET /api/counts — 左栏徽标计数聚合。
func (s *Server) handleCounts(w http.ResponseWriter, r *http.Request) {
	resp := countsResponse{Kinds: map[string]int{}}
	for _, k := range []string{"video", "image", "audio", "doc", "archive", "other"} {
		resp.Kinds[k] = 0
	}

	if s.index != nil {
		hidden, hargs := filesKindHiddenClause(mediaHiddenPrefixes(s.cfg))
		var video, image, audio, doc, archive, other, files int
		row := s.index.db.QueryRow(countKindsSQL(hidden), hargs...)
		if err := row.Scan(&video, &image, &audio, &doc, &archive, &other, &files); err != nil {
			writeErr(w, 500, "查询失败: "+err.Error())
			return
		}
		resp.Kinds["video"] = video
		resp.Kinds["image"] = image
		resp.Kinds["audio"] = audio
		resp.Kinds["doc"] = doc
		resp.Kinds["archive"] = archive
		resp.Kinds["other"] = other
		resp.Files = files
	}

	if s.favorites != nil {
		resp.Favorites = len(s.favorites.list(favoriteUserKey(r)))
	}
	if s.collections != nil {
		resp.Collections = len(s.collections.list(collectionUserKey(r)))
	}
	resp.Shares = s.countVisibleShares(r)
	// trashUsage 只读目录项、不逐条解析 .meta,与 listTrash 同一口径(跳过 .meta、
	// 要求文件名含 "__"、目录与文件都计数),但省掉每个条目一次 ReadFile+Unmarshal。
	// /api/counts 是仪表盘轮询路径,回收站条目多时这里原本是纯浪费。
	resp.Trash, _ = s.trashUsage()
	// 回收站计数按 lib 列表遍历,lib 配置为空时也安全(返回 0)。
	// 保留策略随同一个响应下发,前端不必为「剩余几天」再打一次 /api/settings
	// (那个接口是管理员设置页用的,普通用户拿不到)。
	resp.TrashRetentionDays = s.cfg.TrashRetentionDays
	resp.TrashMaxMB = s.cfg.TrashMaxMB

	writeJSON(w, 200, resp)
}

// countsLibFiles 统计每个存储库的文件数,供将来按库下钻时复用(目前未接入)。
// 保留为小工具函数,避免前端为了「每个库几个文件」再各发一次请求。
func (s *Server) countsLibFiles() map[string]int {
	out := map[string]int{}
	if s.index == nil {
		return out
	}
	hidden, hargs := filesKindHiddenClause(mediaHiddenPrefixes(s.cfg))
	q := `SELECT lib_id, COUNT(*) FROM files WHERE is_dir = 0`
	if hidden != "" {
		q += " AND " + hidden
	}
	q += " GROUP BY lib_id"
	rows, err := s.index.db.Query(q, hargs...)
	if err != nil {
		return out
	}
	defer rows.Close()
	for rows.Next() {
		var id string
		var n int
		if err := rows.Scan(&id, &n); err == nil {
			out[strings.TrimSpace(id)] = n
		}
	}
	return out
}
