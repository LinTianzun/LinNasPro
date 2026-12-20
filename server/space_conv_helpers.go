package main

import (
	"errors"
	"strings"
)

var (
	errSpaceSelfConv      = errors.New("默认会话不支持该操作")
	errSpaceConvNotFound  = errors.New("会话不存在")
	errSpaceConvForbidden = errors.New("无权操作该会话")
	errSpaceConvBadKind   = errors.New("会话类型无效")
	errSpaceConvDirect    = errors.New("单聊只能选择一位成员")
	errSpaceConvGroup     = errors.New("群聊至少需要两位其他成员")
	errSpaceConvSingle    = errors.New("单机模式没有其他账号，无法创建会话")
	errSpaceConvMember    = errors.New("成员账号不存在")
	errSpaceConvDevice    = errors.New("设备会话至少需要两台设备")
)

// ---- 会话 id 约定 ----

// spaceSelfConvID 是账号默认会话的 id;空 conv_id 的消息归属它。
func spaceSelfConvID(owner string) string { return "self:" + owner }

// spaceIsSelfConv 判断 conv 参数是否指向账号默认会话(省略即 self)。
func spaceIsSelfConv(convID, owner string) bool {
	return convID == "" || convID == spaceSelfConvID(owner)
}

// spaceNormConvID 把 self 会话归一为空串(消息落库用 ''),其他原样返回。
func spaceNormConvID(convID, owner string) string {
	if spaceIsSelfConv(convID, owner) {
		return ""
	}
	return convID
}

// spaceConvWhere 返回 space_messages 的会话过滤条件与参数。
// 软删除的消息对普通列表不可见(撤销窗口内仍存在库中,仅供 restore 使用)。
func spaceConvWhere(convID, owner string) (string, []any) {
	if spaceIsSelfConv(convID, owner) {
		return "owner = ? AND conv_id = '' AND deleted = 0", []any{owner}
	}
	return "conv_id = ? AND deleted = 0", []any{spaceNormConvID(convID, owner)}
}

// ---- 成员键:账号成员为账号 key;设备成员为 dev:<accountKey>:<deviceID> ----
//
// 账号 key 形如 id:u1(本身含冒号),因此设备成员键含多个冒号;解析时必须从右侧切:
// 先去掉 dev: 前缀,再用最右侧冒号拆出 deviceID,其余整体作为账号 key。
// 例如 dev:id:u1:9f0c1779bfe645a0 → account=id:u1, device=9f0c1779bfe645a0。

const spaceDeviceMemberPrefix = "dev:"

// spaceMemIsDevice 判断成员键是否为设备成员键。
func spaceMemIsDevice(member string) bool {
	return strings.HasPrefix(strings.TrimSpace(member), spaceDeviceMemberPrefix)
}

// spaceDeviceMemberKey 构造设备成员键。
func spaceDeviceMemberKey(account, deviceID string) string {
	return spaceDeviceMemberPrefix + strings.TrimSpace(account) + ":" + strings.TrimSpace(deviceID)
}

// spaceParseMember 解析成员键。非设备成员返回 (原 key, "", false)。
func spaceParseMember(member string) (account, deviceID string, isDevice bool) {
	member = strings.TrimSpace(member)
	if !spaceMemIsDevice(member) {
		return member, "", false
	}
	rest := strings.TrimPrefix(member, spaceDeviceMemberPrefix)
	if i := strings.LastIndex(rest, ":"); i >= 0 {
		return rest[:i], rest[i+1:], true
	}
	return rest, "", true
}

// convIsDevice 判断一组成员里是否含设备成员(即设备会话)。
func convIsDevice(members []string) bool {
	for _, m := range members {
		if spaceMemIsDevice(m) {
			return true
		}
	}
	return false
}

// spaceDeviceIn 生成 device_id IN (...) 过滤子句;devIDs 为空时用恒假条件。
func spaceDeviceIn(column string, devIDs []string) (string, []any) {
	if len(devIDs) == 0 {
		return " AND 1=0", nil
	}
	ph := strings.TrimSuffix(strings.Repeat("?,", len(devIDs)), ",")
	args := make([]any, len(devIDs))
	for i, d := range devIDs {
		args[i] = d
	}
	return " AND " + column + " IN (" + ph + ")", args
}

// spaceDeviceLikePattern 生成匹配「该账号名下设备成员」的 LIKE 模式(已转义 %_\\)。
func spaceDeviceLikePattern(owner string) string {
	return spaceDeviceMemberPrefix + likeEscape(owner) + ":%"
}

// directConvID 生成单聊的确定性 id:两个账号键排序后用 | 连接,保证幂等。
func directConvID(a, b string) string {
	if a > b {
		a, b = b, a
	}
	return "direct:" + a + "|" + b
}

// dedupeStrings 去空白、去重并剔除 owner 自身,保持出现顺序。
func dedupeStrings(in []string, owner string) []string {
	seen := map[string]bool{}
	out := make([]string, 0, len(in))
	for _, s := range in {
		s = strings.TrimSpace(s)
		if s == "" || s == owner || seen[s] {
			continue
		}
		seen[s] = true
		out = append(out, s)
	}
	return out
}

// ---- 会话数据结构(JSON 形状与 web SpaceConversation 对齐) ----

type spaceConvMember struct {
	Key  string `json:"key"`
	Name string `json:"name"`
	IsMe bool   `json:"isMe"`
}

type spaceConvLast struct {
	Seq     int64  `json:"seq"`
	Text    string `json:"text"`
	Kind    string `json:"kind"`
	Created int64  `json:"created"`
	Sender  string `json:"sender"`
}

type spaceConversation struct {
	ID      string            `json:"id"`
	Kind    string            `json:"kind"`
	Title   string            `json:"title"`
	Members []spaceConvMember `json:"members"`
	Last    *spaceConvLast    `json:"last"`
	Unread  int64             `json:"unread"`
	Updated int64             `json:"updated"`
	Pinned  bool              `json:"pinned"`
}

// ---- scheme V2:会话 / 成员 / 下载审计 / 元数据 / 会话级已读游标 ----

func spaceSchemaV2(ex schemaExecer) error {
	stmts := []string{
		`CREATE TABLE IF NOT EXISTS space_conversations (
			id      TEXT PRIMARY KEY,
			kind    TEXT NOT NULL,
			title   TEXT NOT NULL DEFAULT '',
			owner   TEXT NOT NULL,
			created INTEGER NOT NULL,
			updated INTEGER NOT NULL
		)`,
		`CREATE INDEX IF NOT EXISTS idx_space_conversations_updated ON space_conversations(updated)`,
		`CREATE TABLE IF NOT EXISTS space_members (
			conv_id TEXT NOT NULL,
			member  TEXT NOT NULL,
			role    TEXT NOT NULL DEFAULT 'member',
			added   INTEGER NOT NULL,
			PRIMARY KEY(conv_id, member)
		)`,
		`CREATE INDEX IF NOT EXISTS idx_space_members_member ON space_members(member)`,
		`CREATE TABLE IF NOT EXISTS space_downloads (
			id         INTEGER PRIMARY KEY AUTOINCREMENT,
			attachment TEXT NOT NULL,
			account    TEXT NOT NULL,
			ip         TEXT NOT NULL DEFAULT '',
			ua         TEXT NOT NULL DEFAULT '',
			at         INTEGER NOT NULL
		)`,
		`CREATE INDEX IF NOT EXISTS idx_space_downloads_account ON space_downloads(account, at)`,
		`CREATE TABLE IF NOT EXISTS space_meta (
			k TEXT PRIMARY KEY,
			v TEXT NOT NULL
		)`,
		`CREATE TABLE IF NOT EXISTS space_conv_read (
			owner    TEXT NOT NULL,
			device_id TEXT NOT NULL,
			conv_id  TEXT NOT NULL,
			read_seq INTEGER NOT NULL DEFAULT 0,
			updated  INTEGER NOT NULL,
			PRIMARY KEY(owner, device_id, conv_id)
		)`,
		// 会话级交互态:置顶与「标为未读」按账号+设备隔离,和已读游标同维度。
		`CREATE TABLE IF NOT EXISTS space_conv_flags (
			owner        TEXT NOT NULL,
			device_id    TEXT NOT NULL,
			conv_id      TEXT NOT NULL,
			pinned       INTEGER NOT NULL DEFAULT 0,
			forced_unread INTEGER NOT NULL DEFAULT 0,
			updated      INTEGER NOT NULL,
			PRIMARY KEY(owner, device_id, conv_id)
		)`,
		// 每账号的附件落盘子目录(相对 DataDir/space/drop);不在任何存储库下,
		// 因此不进文件浏览/媒体索引,但 Windows 资源管理器可见真实文件。
		`CREATE TABLE IF NOT EXISTS space_drop_dirs (
			owner  TEXT PRIMARY KEY,
			dir    TEXT NOT NULL DEFAULT '',
			updated INTEGER NOT NULL
		)`,
		// 附件 → 落盘副本的精确映射。同名文件会用 -2/-3 区分,
		// 删除时必须按 attachment id 找到这一行,不能按文件名删,否则会误删别的附件。
		`CREATE TABLE IF NOT EXISTS space_drop_files (
			attachment TEXT PRIMARY KEY,
			owner      TEXT NOT NULL,
			conv_id    TEXT NOT NULL DEFAULT '',
			dir        TEXT NOT NULL,
			rel        TEXT NOT NULL,
			trash      TEXT NOT NULL DEFAULT '',
			created    INTEGER NOT NULL
		)`,
		`CREATE INDEX IF NOT EXISTS idx_space_drop_files_owner ON space_drop_files(owner, created)`,
		// 归档合集按账号同步:items 存消息快照 JSON,Web 与 Android 共用。
		`CREATE TABLE IF NOT EXISTS space_archives (
			owner       TEXT NOT NULL,
			id          TEXT NOT NULL,
			conv_id     TEXT NOT NULL DEFAULT '',
			title       TEXT NOT NULL DEFAULT '',
			target_name TEXT NOT NULL DEFAULT '',
			kind        TEXT NOT NULL DEFAULT 'archive',
			created     INTEGER NOT NULL DEFAULT 0,
			updated     INTEGER NOT NULL DEFAULT 0,
			items       TEXT NOT NULL DEFAULT '[]',
			PRIMARY KEY(owner, id)
		)`,
		`CREATE INDEX IF NOT EXISTS idx_space_archives_owner ON space_archives(owner, conv_id, created)`,
	}
	for _, q := range stmts {
		if _, err := ex.Exec(q); err != nil {
			return err
		}
	}
	// 先补列再建索引:已经登记过 v1 的老库不会再跑 baseline,此时 space_messages
	// 可能还没有 conv_id,若先建 idx_space_msg_conv 会以 "no such column" 失败,
	// 导致整个对话空间 503(1.18.84 的真实事故)。
	if err := ensureSpaceMessageColumns(ex); err != nil {
		return err
	}
	// 图片 OCR 文本列(可选):老库补列,装了 tesseract 时异步写入,供消息搜索命中图片内容。
	// 注意:极老的库可能还没有 space_attachments 表(该表由 baseline 建),此时跳过,
	// 下次打开库时 spaceSchemaV2 仍会重跑补列,不会遗漏。
	rows, err := ex.Query(`SELECT count(*) FROM sqlite_master WHERE type='table' AND name='space_attachments'`)
	if err != nil {
		return err
	}
	var attTable int
	if rows.Next() {
		if err := rows.Scan(&attTable); err != nil {
			_ = rows.Close()
			return err
		}
	}
	_ = rows.Close()
	if attTable > 0 {
		if _, err := ex.Exec(`ALTER TABLE space_attachments ADD COLUMN ocr_text TEXT NOT NULL DEFAULT ''`); err != nil &&
			!strings.Contains(err.Error(), "duplicate column") {
			return err
		}
	}
	if _, err := ex.Exec(`CREATE INDEX IF NOT EXISTS idx_space_msg_conv ON space_messages(conv_id, seq)`); err != nil {
		return err
	}
	return nil
}

// ---- 附件签名(HMAC-SHA256,密钥存 space_meta,首次随机生成) ----

