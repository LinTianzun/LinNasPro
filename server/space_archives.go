package main

// ============================================================
//  对话空间归档合集(服务端同步)
//  - 归档是一份消息快照 + 标题/时间/归属会话,按账号隔离存 space.db;
//  - Web 与 Android 共用同一份数据,换设备/换端都能看到;
//  - items 保持与客户端 SpaceMessage / SpaceArchiveItem 同构,原样存取;
//  - 客户端仍可离线读本地缓存,联网后以服务端为准(JSON 导入导出继续可用)。
// ============================================================

import (
	"database/sql"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"time"
)

const (
	spaceArchiveMaxItems     = 5000
	spaceArchiveMaxItemsJSON = 4 << 20
	spaceArchiveMaxDataBytes = 8 << 20
	spaceArchiveMaxCount     = 2000
)

// spaceArchive 是对外 JSON 结构(与 Web SpaceArchive + conv 对齐)。
type spaceArchive struct {
	ID         string            `json:"id"`
	Conv       string            `json:"conv"`
	Title      string            `json:"title"`
	TargetName string            `json:"targetName"`
	Type       string            `json:"type"`
	Created    int64             `json:"created"`
	Updated    int64             `json:"updated,omitempty"`
	Items      []json.RawMessage `json:"items"`
}

func spaceArchiveClip(s string, max int) string {
	r := []rune(strings.TrimSpace(s))
	if len(r) > max {
		return string(r[:max])
	}
	return string(r)
}

// normalizeSpaceArchive 规范化字段并校验边界;返回 false 表示该条不合法。
func normalizeSpaceArchive(a *spaceArchive, owner string, now int64) bool {
	a.ID = strings.TrimSpace(a.ID)
	if a.ID == "" || len(a.ID) > 80 || strings.ContainsAny(a.ID, "\x00\r\n") {
		return false
	}
	a.Conv = spaceNormConvID(strings.TrimSpace(a.Conv), owner)
	a.Title = spaceArchiveClip(a.Title, 120)
	if a.Title == "" {
		a.Title = fmt.Sprintf("归档合集 %d 条", len(a.Items))
	}
	a.TargetName = spaceArchiveClip(a.TargetName, 120)
	if a.Type != "forward" {
		a.Type = "archive"
	}
	if a.Created <= 0 {
		a.Created = now
	}
	if a.Items == nil {
		a.Items = []json.RawMessage{}
	}
	if len(a.Items) > spaceArchiveMaxItems {
		return false
	}
	a.Updated = now
	return true
}

func encodeSpaceArchiveItems(items []json.RawMessage) (string, error) {
	if items == nil {
		items = []json.RawMessage{}
	}
	b, err := json.Marshal(items)
	if err != nil {
		return "", err
	}
	if len(b) > spaceArchiveMaxItemsJSON {
		return "", errSpaceArchiveTooLarge
	}
	// 每个条目必须是 JSON 对象,防止把任意标量/数组灌进快照。
	for _, it := range items {
		t := strings.TrimSpace(string(it))
		if len(t) == 0 || t[0] != '{' {
			return "", errSpaceArchiveBadItem
		}
	}
	return string(b), nil
}

var (
	errSpaceArchiveTooLarge = &spaceArchiveError{"归档内容过大"}
	errSpaceArchiveBadItem  = &spaceArchiveError{"归档条目格式错误"}
)

type spaceArchiveError struct{ msg string }

func (e *spaceArchiveError) Error() string { return e.msg }


func spaceArchiveList(sp *spaceStore, owner, conv string, hasConv bool) ([]spaceArchive, error) {
	q := `SELECT id, conv_id, title, target_name, kind, created, updated, items FROM space_archives WHERE owner = ?`
	args := []any{owner}
	if hasConv {
		q += ` AND conv_id = ?`
		args = append(args, conv)
	}
	q += ` ORDER BY created DESC, id ASC`
	rows, err := sp.db.Query(q, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]spaceArchive, 0)
	for rows.Next() {
		var (
			a     spaceArchive
			items string
		)
		if err := rows.Scan(&a.ID, &a.Conv, &a.Title, &a.TargetName, &a.Type, &a.Created, &a.Updated, &items); err != nil {
			return nil, err
		}
		if err := json.Unmarshal([]byte(items), &a.Items); err != nil {
			a.Items = []json.RawMessage{}
		}
		if a.Items == nil {
			a.Items = []json.RawMessage{}
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

// handleSpaceArchivesGet GET /api/space/archives?conv=
// 返回当前账号的全部归档(可按会话过滤);conv 为空串表示「我的设备」会话。
func (s *Server) handleSpaceArchivesGet(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	q := r.URL.Query()
	hasConv := q.Has("conv")
	conv := spaceNormConvID(strings.TrimSpace(q.Get("conv")), owner)
	list, err := spaceArchiveList(sp, owner, conv, hasConv)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取归档失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"archives": list})
}

// handleSpaceArchivesSave POST /api/space/archives
// 请求体:{"archives":[SpaceArchive...]};按 id 幂等 upsert(新建/重命名/导入共用)。
func (s *Server) handleSpaceArchivesSave(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Archives []spaceArchive `json:"archives"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	if len(req.Archives) == 0 {
		writeErr(w, http.StatusBadRequest, "缺少归档内容")
		return
	}
	if len(req.Archives) > 500 {
		writeErr(w, http.StatusBadRequest, "单次最多同步 500 个归档")
		return
	}
	owner := spaceOwner(r)
	now := time.Now().Unix()
	encoded := make([]string, len(req.Archives))
	for i := range req.Archives {
		if !normalizeSpaceArchive(&req.Archives[i], owner, now) {
			writeErr(w, http.StatusBadRequest, "归档字段无效")
			return
		}
		b, err := encodeSpaceArchiveItems(req.Archives[i].Items)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		encoded[i] = b
	}
	tx, err := sp.db.Begin()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "保存归档失败")
		return
	}
	defer func() { _ = tx.Rollback() }()
	var count int
	if err := tx.QueryRow(`SELECT COUNT(*) FROM space_archives WHERE owner = ?`, owner).Scan(&count); err != nil {
		writeErr(w, http.StatusInternalServerError, "保存归档失败: "+err.Error())
		return
	}
	if count > spaceArchiveMaxCount {
		writeErr(w, http.StatusBadRequest, "归档数量已达上限")
		return
	}
	var totalBytes int
	if err := tx.QueryRow(
		`SELECT COALESCE(SUM(LENGTH(CAST(items AS BLOB))), 0) FROM space_archives WHERE owner = ?`,
		owner,
	).Scan(&totalBytes); err != nil {
		writeErr(w, http.StatusInternalServerError, "保存归档失败: "+err.Error())
		return
	}
	seen := map[string]bool{}
	for i, a := range req.Archives {
		if seen[a.ID] {
			continue
		}
		seen[a.ID] = true
		var oldLen int
		if err := tx.QueryRow(
			`SELECT COALESCE(LENGTH(CAST(items AS BLOB)), 0) FROM space_archives WHERE owner = ? AND id = ?`,
			owner, a.ID,
		).Scan(&oldLen); err != nil && err != sql.ErrNoRows {
			writeErr(w, http.StatusInternalServerError, "保存归档失败: "+err.Error())
			return
		}
		if oldLen == 0 {
			// 新归档计入总数限制。
			var exists int
			_ = tx.QueryRow(`SELECT COUNT(*) FROM space_archives WHERE owner = ? AND id = ?`, owner, a.ID).Scan(&exists)
			if exists == 0 && count+1 > spaceArchiveMaxCount {
				writeErr(w, http.StatusBadRequest, "归档数量已达上限")
				return
			}
		}
		totalBytes += len(encoded[i]) - oldLen
		if totalBytes > spaceArchiveMaxDataBytes {
			writeErr(w, http.StatusRequestEntityTooLarge, "归档总大小超出上限")
			return
		}
		if _, err := tx.Exec(
			`INSERT INTO space_archives (owner, id, conv_id, title, target_name, kind, created, updated, items)
			 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
			 ON CONFLICT(owner, id) DO UPDATE SET
			   conv_id = excluded.conv_id,
			   title = excluded.title,
			   target_name = excluded.target_name,
			   kind = excluded.kind,
			   created = excluded.created,
			   updated = excluded.updated,
			   items = excluded.items`,
			owner, a.ID, a.Conv, a.Title, a.TargetName, a.Type, a.Created, a.Updated, encoded[i],
		); err != nil {
			writeErr(w, http.StatusInternalServerError, "保存归档失败: "+err.Error())
			return
		}
	}
	if err := tx.Commit(); err != nil {
		writeErr(w, http.StatusInternalServerError, "保存归档失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"saved": len(seen)})
}

// handleSpaceArchivesDelete POST /api/space/archives/delete {"id":"..."}
func (s *Server) handleSpaceArchivesDelete(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	id := strings.TrimSpace(req.ID)
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少归档 id")
		return
	}
	res, err := sp.db.Exec(`DELETE FROM space_archives WHERE owner = ? AND id = ?`, spaceOwner(r), id)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "删除归档失败: "+err.Error())
		return
	}
	n, _ := res.RowsAffected()
	writeJSON(w, http.StatusOK, map[string]any{"deleted": n})
}

