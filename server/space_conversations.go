package main

// ============================================================
//  对话空间 · 会话 / 群聊 / 成员 / 附件签名 / 下载审计 / 发送限流
//  设计契约见 docs/SPACE_CONVERSATIONS.md。
//  本文件承载 scheme V2 迁移、会话存储层与全部新 HTTP handler；
//  旧 self 收件箱语义(owner 隔离、按设备全局已读)保持兼容。
// ============================================================

import (
	"crypto/hmac"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ---- 会话相关的哨兵错误 ----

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
func spaceConvWhere(convID, owner string) (string, []any) {
	if spaceIsSelfConv(convID, owner) {
		return "owner = ? AND conv_id = ''", []any{owner}
	}
	return "conv_id = ?", []any{spaceNormConvID(convID, owner)}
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
	if _, err := ex.Exec(`CREATE INDEX IF NOT EXISTS idx_space_msg_conv ON space_messages(conv_id, seq)`); err != nil {
		return err
	}
	return nil
}

// ---- 附件签名(HMAC-SHA256,密钥存 space_meta,首次随机生成) ----

func (st *spaceStore) loadOrCreateAttachmentSecret() error {
	st.secretMu.Lock()
	defer st.secretMu.Unlock()
	var v string
	err := st.db.QueryRow(`SELECT v FROM space_meta WHERE k = 'attachment_secret'`).Scan(&v)
	if err == nil && v != "" {
		st.secret = []byte(v)
		return nil
	}
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	v = randHex(32)
	if _, err := st.db.Exec(`INSERT INTO space_meta(k, v) VALUES('attachment_secret', ?)
		ON CONFLICT(k) DO UPDATE SET v = excluded.v`, v); err != nil {
		return err
	}
	st.secret = []byte(v)
	return nil
}

func (st *spaceStore) attachmentSecret() []byte {
	st.secretMu.Lock()
	defer st.secretMu.Unlock()
	if len(st.secret) == 0 {
		return []byte("linnaspro-space-attachment")
	}
	return st.secret
}

func (st *spaceStore) signAttachment(id string, exp int64) string {
	mac := hmac.New(sha256.New, st.attachmentSecret())
	mac.Write([]byte(id + "|" + strconv.FormatInt(exp, 10)))
	return hex.EncodeToString(mac.Sum(nil))
}

func (st *spaceStore) verifyAttachment(id string, exp int64, sig string) bool {
	if id == "" || exp <= 0 || sig == "" {
		return false
	}
	want := st.signAttachment(id, exp)
	return hmac.Equal([]byte(want), []byte(sig))
}

// attachmentByID 不按 owner 过滤读取附件元数据(签名 URL 已验签)。
func (st *spaceStore) attachmentByID(id string) (spaceAttachment, error) {
	var a spaceAttachment
	err := st.db.QueryRow(`SELECT id, name, size, mime, created, vpath FROM space_attachments
		WHERE id = ?`, id).
		Scan(&a.ID, &a.Name, &a.Size, &a.Mime, &a.Created, &a.VPath)
	if err != nil {
		return spaceAttachment{}, err
	}
	st.stamp(&a)
	return a, nil
}

// recordDownload 写一条下载审计(失败不阻塞下载)。
func (st *spaceStore) recordDownload(attachment, account, ip, ua string) {
	if st == nil || st.db == nil {
		return
	}
	_, _ = st.db.Exec(`INSERT INTO space_downloads(attachment, account, ip, ua, at)
		VALUES(?, ?, ?, ?, ?)`, attachment, account, ip, ua, time.Now().Unix())
}

type spaceDownloadRecord struct {
	ID         int64  `json:"id"`
	Attachment string `json:"attachment"`
	Account    string `json:"account"`
	IP         string `json:"ip"`
	UA         string `json:"ua"`
	At         int64  `json:"at"`
}

// ---- 每账号发送限流(内存滑动窗口) ----

type spaceSendLimiter struct {
	mu     sync.Mutex
	limit  int
	window time.Duration
	hits   map[string][]time.Time
}

func newSpaceSendLimiter(limit int, window time.Duration) *spaceSendLimiter {
	return &spaceSendLimiter{limit: limit, window: window, hits: map[string][]time.Time{}}
}

// allow 记录一次发送;超限返回 (false, retryAfter 秒)。
func (l *spaceSendLimiter) allow(key string, now time.Time) (bool, int) {
	if l == nil || l.limit <= 0 {
		return true, 0
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	cutoff := now.Add(-l.window)
	hs := l.hits[key]
	i := 0
	for i < len(hs) && !hs[i].After(cutoff) {
		i++
	}
	hs = hs[i:]
	if len(hs) >= l.limit {
		retry := int(hs[0].Add(l.window).Sub(now).Seconds() + 0.999)
		if retry < 1 {
			retry = 1
		}
		l.hits[key] = hs
		return false, retry
	}
	l.hits[key] = append(hs, now)
	return true, 0
}

// ---- 会话存储层 ----

func (st *spaceStore) convMembers(convID string) ([]string, error) {
	rows, err := st.db.Query(`SELECT member FROM space_members WHERE conv_id = ?
		ORDER BY added ASC, member ASC`, convID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var m string
		if err := rows.Scan(&m); err != nil {
			return nil, err
		}
		out = append(out, m)
	}
	return out, rows.Err()
}

// convMember 校验 owner 是否为 convID 的成员;self 会话恒为真。
func (st *spaceStore) convMember(convID, owner string) (bool, error) {
	if spaceIsSelfConv(convID, owner) {
		return true, nil
	}
	var n int
	if err := st.db.QueryRow(`SELECT COUNT(*) FROM space_members WHERE conv_id = ? AND member = ?`,
		spaceNormConvID(convID, owner), owner).Scan(&n); err != nil {
		return false, err
	}
	return n > 0, nil
}

// convMemberDevice 校验 owner 的当前设备能否访问 convID。
//   - self 会话:恒为真;
//   - 账号成员(账号 key):对同账号全部设备可见;
//   - 设备成员(dev:acct:dev):仅当 acct==owner 且 dev==deviceID 时可见。
func (st *spaceStore) convMemberDevice(convID, owner, deviceID string) (bool, error) {
	if spaceIsSelfConv(convID, owner) {
		return true, nil
	}
	members, err := st.convMembers(spaceNormConvID(convID, owner))
	if err != nil {
		return false, err
	}
	for _, m := range members {
		acct, dev, isDev := spaceParseMember(m)
		if isDev {
			if acct == owner && dev != "" && dev == deviceID {
				return true, nil
			}
			continue
		}
		if m == owner {
			return true, nil
		}
	}
	return false, nil
}

// convDeviceScope 返回设备会话里属于该账号的成员设备 ID 集合与 scoped 标志。
// scoped=false 表示这不是设备会话(普通单聊/群聊),消息列表不做按设备过滤。
func (st *spaceStore) convDeviceScope(convID, owner string) (devIDs []string, scoped bool, err error) {
	members, err := st.convMembers(spaceNormConvID(convID, owner))
	if err != nil {
		return nil, false, err
	}
	seen := map[string]bool{}
	for _, m := range members {
		acct, dev, isDev := spaceParseMember(m)
		if !isDev || acct != owner || dev == "" || seen[dev] {
			continue
		}
		seen[dev] = true
		scoped = true
		devIDs = append(devIDs, dev)
	}
	return devIDs, scoped, nil
}

// accountDeviceExists 校验 deviceID 是否是该账号已在对话空间出现过的设备。
// devices.json 是全局设备登记表、没有账号归属,因此「同账号设备」唯一可靠来源是
// space_messages 里 owner+device_id 的聚合结果(与 peerDevices 一致)。
func (st *spaceStore) accountDeviceExists(owner, deviceID string) bool {
	deviceID = strings.TrimSpace(deviceID)
	if deviceID == "" {
		return false
	}
	var n int
	if err := st.db.QueryRow(`SELECT COUNT(*) FROM space_messages WHERE owner = ? AND device_id = ?`,
		owner, deviceID).Scan(&n); err == nil && n > 0 {
		return true
	}
	return false
}

// convInfo 读取会话元数据。
func (st *spaceStore) convInfo(convID string) (kind, owner, title string, updated int64, err error) {
	err = st.db.QueryRow(`SELECT kind, owner, title, updated FROM space_conversations WHERE id = ?`, convID).
		Scan(&kind, &owner, &title, &updated)
	return
}

// convLatest 返回指定会话当前最大序号(设备会话按成员设备过滤)。
func (st *spaceStore) convLatest(convID, owner, deviceID string) (int64, error) {
	where, args := spaceConvWhere(convID, owner)
	if devIDs, scoped, derr := st.convDeviceScope(convID, owner); derr != nil {
		return 0, derr
	} else if scoped {
		clause, dargs := spaceDeviceIn("device_id", devIDs)
		where += clause
		args = append(args, dargs...)
	}
	var latest int64
	err := st.db.QueryRow(`SELECT COALESCE(MAX(seq), 0) FROM space_messages WHERE `+where, args...).Scan(&latest)
	return latest, err
}

// lastMessage 读取会话最后一条消息摘要,nil 表示空会话。
func (st *spaceStore) lastMessage(where string, args ...any) (*spaceConvLast, error) {
	var l spaceConvLast
	err := st.db.QueryRow(`SELECT seq, body, kind, sender, created FROM space_messages
		WHERE `+where+` ORDER BY seq DESC LIMIT 1`, args...).
		Scan(&l.Seq, &l.Text, &l.Kind, &l.Sender, &l.Created)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return &l, nil
}

// convUnread 统计某会话在该设备上的未读数。
func (st *spaceStore) convUnread(convID, owner, deviceID string) (int64, error) {
	var readSeq int64
	if spaceIsSelfConv(convID, owner) {
		if err := st.db.QueryRow(`SELECT read_seq FROM space_read_cursors WHERE owner = ? AND device_id = ?`,
			owner, deviceID).Scan(&readSeq); err != nil && !errors.Is(err, sql.ErrNoRows) {
			return 0, err
		}
	} else if err := st.db.QueryRow(`SELECT read_seq FROM space_conv_read
		WHERE owner = ? AND device_id = ? AND conv_id = ?`,
		owner, deviceID, convID).Scan(&readSeq); err != nil && !errors.Is(err, sql.ErrNoRows) {
		return 0, err
	}
	where, args := spaceConvWhere(convID, owner)
	if devIDs, scoped, derr := st.convDeviceScope(convID, owner); derr != nil {
		return 0, derr
	} else if scoped {
		clause, dargs := spaceDeviceIn("device_id", devIDs)
		where += clause
		args = append(args, dargs...)
	}
	var unread int64
	err := st.db.QueryRow(`SELECT COALESCE(SUM(CASE WHEN seq > ? THEN 1 ELSE 0 END), 0)
		FROM space_messages WHERE `+where, append([]any{readSeq}, args...)...).Scan(&unread)
	return unread, err
}

// buildConversation 组装单个非 self 会话的完整视图。
func (st *spaceStore) buildConversation(id, kind, title string, updated int64, viewer, deviceID string) (spaceConversation, error) {
	conv := spaceConversation{ID: id, Kind: kind, Title: title, Updated: updated}
	members, err := st.convMembers(id)
	if err != nil {
		return conv, err
	}
	conv.Members = make([]spaceConvMember, 0, len(members))
	for _, m := range members {
		acct, dev, isDev := spaceParseMember(m)
		isMe := false
		if isDev {
			isMe = acct == viewer && dev != "" && dev == deviceID
		} else {
			isMe = m == viewer
		}
		conv.Members = append(conv.Members, spaceConvMember{Key: m, IsMe: isMe})
	}
	last, err := st.lastMessage(`conv_id = ?`, id)
	if err != nil {
		return conv, err
	}
	conv.Last = last
	if last != nil && last.Created > conv.Updated {
		conv.Updated = last.Created
	}
	if conv.Unread, err = st.convUnread(id, viewer, deviceID); err != nil {
		return conv, err
	}
	return conv, nil
}

func (st *spaceStore) buildConversationByID(convID, viewer, deviceID string) (spaceConversation, error) {
	kind, _, title, updated, err := st.convInfo(convID)
	if err != nil {
		return spaceConversation{}, err
	}
	return st.buildConversation(convID, kind, title, updated, viewer, deviceID)
}

// conversationSummaries 返回账号可见的全部会话(含隐式 self),按 updated 降序。
func (st *spaceStore) conversationSummaries(owner, deviceID string) ([]spaceConversation, error) {
	out := make([]spaceConversation, 0)
	self := spaceConversation{
		ID: spaceSelfConvID(owner), Kind: "self", Title: "",
		Members: []spaceConvMember{{Key: owner, IsMe: true}},
	}
	last, err := st.lastMessage(`owner = ? AND conv_id = ''`, owner)
	if err != nil {
		return nil, err
	}
	self.Last = last
	if last != nil {
		self.Updated = last.Created
	}
	if self.Unread, err = st.convUnread("", owner, deviceID); err != nil {
		return nil, err
	}
	out = append(out, self)

	rows, err := st.db.Query(`SELECT id, kind, title, created, updated FROM space_conversations c
		WHERE EXISTS (SELECT 1 FROM space_members m WHERE m.conv_id = c.id
			AND (m.member = ? OR m.member LIKE ? ESCAPE '\'))
		ORDER BY updated DESC`, owner, spaceDeviceLikePattern(owner))
	if err != nil {
		return nil, err
	}
	type convRow struct {
		id, kind, title string
		updated         int64
	}
	var convs []convRow
	for rows.Next() {
		var r convRow
		var created int64
		if err := rows.Scan(&r.id, &r.kind, &r.title, &created, &r.updated); err != nil {
			rows.Close()
			return nil, err
		}
		convs = append(convs, r)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}
	for _, r := range convs {
		// 设备会话只对成员设备可见:当前设备不是成员时整条隐藏。
		if r.kind == "device" {
			if ok, verr := st.convMemberDevice(r.id, owner, deviceID); verr != nil {
				return nil, verr
			} else if !ok {
				continue
			}
		}
		conv, err := st.buildConversation(r.id, r.kind, r.title, r.updated, owner, deviceID)
		if err != nil {
			return nil, err
		}
		out = append(out, conv)
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].Updated > out[j].Updated })
	return out, nil
}

// createConversation 创建单聊(幂等)或群聊。
func (st *spaceStore) createConversation(owner, kind, title string, others []string) (spaceConversation, error) {
	var convID string
	now := time.Now().Unix()
	switch kind {
	case "direct":
		if len(others) != 1 {
			return spaceConversation{}, errSpaceConvDirect
		}
		convID = directConvID(owner, others[0])
		var exists int
		if err := st.db.QueryRow(`SELECT COUNT(*) FROM space_conversations WHERE id = ?`, convID).
			Scan(&exists); err != nil {
			return spaceConversation{}, err
		}
		if exists > 0 {
			return st.buildConversationByID(convID, owner, "")
		}
	case "group":
		if len(others) < 2 {
			return spaceConversation{}, errSpaceConvGroup
		}
		convID = "group:" + randHex(8)
	case "device":
		// 同账号「设备↔设备」会话:成员全部是 dev:<account>:<deviceID>,设备 id 排序后
		// 拼接成确定性 conv id,保证同两台设备重复创建幂等。
		if len(others) < 2 {
			return spaceConversation{}, errSpaceConvDevice
		}
		others = append([]string{}, others...)
		sort.Strings(others)
		convID = "device:" + strings.Join(others, "|")
		var exists int
		if err := st.db.QueryRow(`SELECT COUNT(*) FROM space_conversations WHERE id = ?`, convID).
			Scan(&exists); err != nil {
			return spaceConversation{}, err
		}
		if exists > 0 {
			return st.buildConversationByID(convID, owner, "")
		}
	default:
		return spaceConversation{}, errSpaceConvBadKind
	}

	tx, err := st.db.Begin()
	if err != nil {
		return spaceConversation{}, err
	}
	defer func() { _ = tx.Rollback() }()
	if _, err := tx.Exec(`INSERT INTO space_conversations(id, kind, title, owner, created, updated)
		VALUES(?, ?, ?, ?, ?, ?)`, convID, kind, title, owner, now, now); err != nil {
		return spaceConversation{}, err
	}
	if kind == "device" {
		// 设备会话不写入账号成员行,否则「账号成员对所有设备可见」会破坏设备隔离;
		// 只登记 dev: 成员,首台设备作为 owner 角色。
		for i, m := range others {
			role := "member"
			if i == 0 {
				role = "owner"
			}
			if _, err := tx.Exec(`INSERT INTO space_members(conv_id, member, role, added) VALUES(?, ?, ?, ?)`,
				convID, m, role, now); err != nil {
				return spaceConversation{}, err
			}
		}
	} else {
		if _, err := tx.Exec(`INSERT INTO space_members(conv_id, member, role, added) VALUES(?, ?, 'owner', ?)`,
			convID, owner, now); err != nil {
			return spaceConversation{}, err
		}
		for _, m := range others {
			if _, err := tx.Exec(`INSERT INTO space_members(conv_id, member, role, added) VALUES(?, ?, 'member', ?)`,
				convID, m, now); err != nil {
				return spaceConversation{}, err
			}
		}
	}
	if err := tx.Commit(); err != nil {
		return spaceConversation{}, err
	}
	return st.buildConversationByID(convID, owner, "")
}

// updateConversation 仅 owner 可改标题、增删成员。
func (st *spaceStore) updateConversation(owner, convID string, title *string, add, remove []string) (spaceConversation, error) {
	if spaceIsSelfConv(convID, owner) {
		return spaceConversation{}, errSpaceSelfConv
	}
	cid := spaceNormConvID(convID, owner)
	_, convOwner, _, _, err := st.convInfo(cid)
	if errors.Is(err, sql.ErrNoRows) {
		return spaceConversation{}, errSpaceConvNotFound
	}
	if err != nil {
		return spaceConversation{}, err
	}
	if convOwner != owner {
		return spaceConversation{}, errSpaceConvForbidden
	}
	now := time.Now().Unix()
	tx, err := st.db.Begin()
	if err != nil {
		return spaceConversation{}, err
	}
	defer func() { _ = tx.Rollback() }()
	if title != nil {
		if _, err := tx.Exec(`UPDATE space_conversations SET title = ? WHERE id = ?`, strings.TrimSpace(*title), cid); err != nil {
			return spaceConversation{}, err
		}
	}
	for _, m := range dedupeStrings(add, owner) {
		if _, err := tx.Exec(`INSERT OR IGNORE INTO space_members(conv_id, member, role, added)
			VALUES(?, ?, 'member', ?)`, cid, m, now); err != nil {
			return spaceConversation{}, err
		}
	}
	for _, m := range dedupeStrings(remove, owner) {
		if _, err := tx.Exec(`DELETE FROM space_members WHERE conv_id = ? AND member = ?`, cid, m); err != nil {
			return spaceConversation{}, err
		}
	}
	if _, err := tx.Exec(`UPDATE space_conversations SET updated = ? WHERE id = ?`, now, cid); err != nil {
		return spaceConversation{}, err
	}
	if err := tx.Commit(); err != nil {
		return spaceConversation{}, err
	}
	return st.buildConversationByID(cid, owner, "")
}

// leaveConversation 成员退出;owner 退出即解散群。
func (st *spaceStore) leaveConversation(owner, convID string) (bool, error) {
	if spaceIsSelfConv(convID, owner) {
		return false, errSpaceSelfConv
	}
	cid := spaceNormConvID(convID, owner)
	_, convOwner, _, _, err := st.convInfo(cid)
	if errors.Is(err, sql.ErrNoRows) {
		return false, errSpaceConvNotFound
	}
	if err != nil {
		return false, err
	}
	tx, err := st.db.Begin()
	if err != nil {
		return false, err
	}
	defer func() { _ = tx.Rollback() }()
	if convOwner == owner {
		for _, q := range []string{
			`DELETE FROM space_members WHERE conv_id = ?`,
			`DELETE FROM space_conv_read WHERE conv_id = ?`,
			`DELETE FROM space_conversations WHERE id = ?`,
		} {
			if _, err := tx.Exec(q, cid); err != nil {
				return false, err
			}
		}
		if err := tx.Commit(); err != nil {
			return false, err
		}
		return true, nil
	}
	if _, err := tx.Exec(`DELETE FROM space_members WHERE conv_id = ? AND member = ?`, cid, owner); err != nil {
		return false, err
	}
	if _, err := tx.Exec(`UPDATE space_conversations SET updated = ? WHERE id = ?`, time.Now().Unix(), cid); err != nil {
		return false, err
	}
	if err := tx.Commit(); err != nil {
		return false, err
	}
	return false, nil
}

// deleteConversation 仅 owner 可删除;self 会话不可删。
func (st *spaceStore) deleteConversation(owner, convID string) error {
	if spaceIsSelfConv(convID, owner) {
		return errSpaceSelfConv
	}
	cid := spaceNormConvID(convID, owner)
	_, convOwner, _, _, err := st.convInfo(cid)
	if errors.Is(err, sql.ErrNoRows) {
		return errSpaceConvNotFound
	}
	if err != nil {
		return err
	}
	if convOwner != owner {
		return errSpaceConvForbidden
	}
	tx, err := st.db.Begin()
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	for _, q := range []string{
		`DELETE FROM space_members WHERE conv_id = ?`,
		`DELETE FROM space_conv_read WHERE conv_id = ?`,
		`DELETE FROM space_conversations WHERE id = ?`,
	} {
		if _, err := tx.Exec(q, cid); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// markReadConv 推进某会话在该设备上的已读游标;self 沿用全局游标。
func (st *spaceStore) markReadConv(convID, owner, deviceID string, seq int64) error {
	if spaceIsSelfConv(convID, owner) {
		return st.markRead(owner, deviceID, seq)
	}
	if deviceID == "" {
		return errors.New("设备标识为空")
	}
	cid := spaceNormConvID(convID, owner)
	tx, err := st.db.Begin()
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	where := "conv_id = ?"
	wargs := []any{cid}
	if devIDs, scoped, derr := st.convDeviceScope(convID, owner); derr != nil {
		return derr
	} else if scoped {
		clause, dargs := spaceDeviceIn("device_id", devIDs)
		where += clause
		wargs = append(wargs, dargs...)
	}
	var latest int64
	if err := tx.QueryRow(`SELECT COALESCE(MAX(seq), 0) FROM space_messages WHERE `+where, wargs...).
		Scan(&latest); err != nil {
		return err
	}
	if seq < 0 {
		seq = 0
	}
	if seq > latest {
		seq = latest
	}
	if _, err := tx.Exec(`INSERT INTO space_conv_read(owner, device_id, conv_id, read_seq, updated)
		VALUES(?, ?, ?, ?, ?)
		ON CONFLICT(owner, device_id, conv_id) DO UPDATE SET
			read_seq = MAX(space_conv_read.read_seq, excluded.read_seq),
			updated = excluded.updated`, owner, deviceID, cid, seq, time.Now().Unix()); err != nil {
		return err
	}
	return tx.Commit()
}

// searchConv 在指定会话内按正文与附件名搜索。
func (st *spaceStore) searchConv(convID, owner, deviceID, q string, limit int) ([]spaceMessage, error) {
	q = strings.TrimSpace(q)
	if q == "" {
		return []spaceMessage{}, nil
	}
	if limit <= 0 || limit > 100 {
		limit = 100
	}
	pattern := "%" + likeEscape(q) + "%"
	var cond string
	var args []any
	if spaceIsSelfConv(convID, owner) {
		cond = "m.owner = ? AND m.conv_id = ''"
		args = []any{owner}
	} else {
		cond = "m.conv_id = ?"
		args = []any{spaceNormConvID(convID, owner)}
		if devIDs, scoped, derr := st.convDeviceScope(convID, owner); derr != nil {
			return nil, derr
		} else if scoped {
			clause, dargs := spaceDeviceIn("m.device_id", devIDs)
			cond += clause
			args = append(args, dargs...)
		}
	}
	args = append(args, pattern, pattern, limit)
	rows, err := st.db.Query(`SELECT `+spaceMessageColumns+` FROM space_messages m
		WHERE `+cond+` AND (m.body LIKE ? ESCAPE '\' OR EXISTS (
			SELECT 1 FROM space_attachments a
			WHERE a.message_seq = m.seq AND a.name LIKE ? ESCAPE '\'))
		ORDER BY m.seq DESC LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	msgs := make([]spaceMessage, 0, limit)
	for rows.Next() {
		var m spaceMessage
		if err := scanSpaceMessage(rows, &m); err != nil {
			return nil, err
		}
		msgs = append(msgs, m)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if err := st.attachAll("", msgs); err != nil {
		return nil, err
	}
	return msgs, nil
}

// ---- 账号名解析 ----

func (s *Server) accountName(key string) string {
	key = strings.TrimSpace(key)
	switch {
	case key == "" || key == "guest":
		return "访客"
	case strings.HasPrefix(key, "id:"):
		if s.auth != nil {
			if u := s.auth.findByID(strings.TrimPrefix(key, "id:")); u != nil {
				if u.DisplayName != "" {
					return u.DisplayName
				}
				return u.Username
			}
		}
		return strings.TrimPrefix(key, "id:")
	case strings.HasPrefix(key, "name:"):
		return strings.TrimPrefix(key, "name:")
	}
	return key
}

// spaceMemberName 把成员键解析成展示名:账号成员走 accountName;设备成员显示
// 「账号名 · 设备名(别名优先)」。
func (s *Server) spaceMemberName(key string) string {
	acct, dev, isDev := spaceParseMember(key)
	if !isDev {
		return s.accountName(acct)
	}
	name := ""
	if s.devices != nil {
		name = s.devices.displayNameFor(dev)
	}
	if name == "" {
		name = dev
	}
	return s.accountName(acct) + " · " + name
}

func (s *Server) accountExists(key string) bool {
	if s.auth == nil {
		return false
	}
	if strings.HasPrefix(key, "id:") {
		return s.auth.findByID(strings.TrimPrefix(key, "id:")) != nil
	}
	if strings.HasPrefix(key, "name:") {
		return s.auth.findByName(strings.TrimPrefix(key, "name:")) != nil
	}
	return false
}

// ---- 实时推送(向会话全体成员广播) ----

func (s *Server) publishSpaceConvEvent(sp *spaceStore, convID, owner, typ string, seq int64) {
	if spaceIsSelfConv(convID, owner) {
		s.publishSpaceEvent(owner, typ, seq)
		return
	}
	members, err := sp.convMembers(spaceNormConvID(convID, owner))
	if err != nil || len(members) == 0 {
		s.publishSpaceEvent(owner, typ, seq)
		return
	}
	for _, m := range members {
		s.publishSpaceEvent(m, typ, seq)
	}
}

// ============================================================
//  HTTP handlers
// ============================================================

// handleSpaceConversations GET /api/space/conversations — 会话列表(含隐式 self)。
func (s *Server) handleSpaceConversations(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	list, err := sp.conversationSummaries(owner, spaceDeviceOf(r).ID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取会话列表失败: "+err.Error())
		return
	}
	for i := range list {
		for j := range list[i].Members {
			list[i].Members[j].Name = s.spaceMemberName(list[i].Members[j].Key)
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": list})
}

// handleSpaceCreateConversation POST /api/space/conversations {kind,members,title}
func (s *Server) handleSpaceCreateConversation(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Kind    string   `json:"kind"`
		Members []string `json:"members"`
		Title   string   `json:"title"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	owner := spaceOwner(r)
	if s.auth == nil || !s.auth.MultiUser() {
		writeErr(w, http.StatusBadRequest, errSpaceConvSingle.Error())
		return
	}
	kind := strings.TrimSpace(req.Kind)
	var others []string
	if kind == "device" {
		set := map[string]bool{}
		for _, m := range req.Members {
			m = strings.TrimSpace(m)
			if m == "" {
				continue
			}
			acct, did, isDev := spaceParseMember(m)
			if !isDev || acct != owner || did == "" {
				writeErr(w, http.StatusBadRequest, "设备会话成员必须是同一账号下的设备 (dev:<account>:<deviceID>)")
				return
			}
			if !sp.accountDeviceExists(owner, did) {
				writeErr(w, http.StatusBadRequest, "该设备尚未在使用对话空间")
				return
			}
			set[spaceDeviceMemberKey(owner, did)] = true
		}
		// 发起请求的设备自动成为成员。
		if dev := spaceDeviceOf(r); dev.ID != "" {
			set[spaceDeviceMemberKey(owner, dev.ID)] = true
		}
		for m := range set {
			others = append(others, m)
		}
		sort.Strings(others)
		if len(others) < 2 {
			writeErr(w, http.StatusBadRequest, errSpaceConvDevice.Error())
			return
		}
	} else {
		others = dedupeStrings(req.Members, owner)
		for _, m := range req.Members {
			m = strings.TrimSpace(m)
			if m == "" || m == owner {
				continue
			}
			if !s.accountExists(m) {
				writeErr(w, http.StatusBadRequest, errSpaceConvMember.Error())
				return
			}
		}
	}
	conv, err := sp.createConversation(owner, kind, strings.TrimSpace(req.Title), others)
	if err != nil {
		switch err {
		case errSpaceConvDirect, errSpaceConvGroup, errSpaceConvBadKind, errSpaceConvDevice:
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "创建会话失败: "+err.Error())
		}
		return
	}
	for j := range conv.Members {
		conv.Members[j].Name = s.spaceMemberName(conv.Members[j].Key)
	}
	writeJSON(w, http.StatusOK, conv)
}

// handleSpaceUpdateConversation POST /api/space/conversations/update {id,title?,addMembers?,removeMembers?}
func (s *Server) handleSpaceUpdateConversation(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		ID            string   `json:"id"`
		Title         *string  `json:"title"`
		AddMembers    []string `json:"addMembers"`
		RemoveMembers []string `json:"removeMembers"`
	}
	if err := readJSON(r, &req); err != nil || strings.TrimSpace(req.ID) == "" {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	owner := spaceOwner(r)
	for _, m := range req.AddMembers {
		m = strings.TrimSpace(m)
		if m == "" || m == owner {
			continue
		}
		if spaceMemIsDevice(m) {
			acct, did, _ := spaceParseMember(m)
			if acct != owner || !sp.accountDeviceExists(owner, did) {
				writeErr(w, http.StatusBadRequest, "该设备尚未在使用对话空间")
				return
			}
			continue
		}
		if !s.accountExists(m) {
			writeErr(w, http.StatusBadRequest, errSpaceConvMember.Error())
			return
		}
	}
	conv, err := sp.updateConversation(owner, strings.TrimSpace(req.ID), req.Title, req.AddMembers, req.RemoveMembers)
	if err != nil {
		switch err {
		case errSpaceSelfConv:
			writeErr(w, http.StatusBadRequest, err.Error())
		case errSpaceConvNotFound:
			writeErr(w, http.StatusNotFound, err.Error())
		case errSpaceConvForbidden:
			writeErr(w, http.StatusForbidden, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "更新会话失败: "+err.Error())
		}
		return
	}
	for j := range conv.Members {
		conv.Members[j].Name = s.spaceMemberName(conv.Members[j].Key)
	}
	writeJSON(w, http.StatusOK, conv)
}

// handleSpaceLeaveConversation POST /api/space/conversations/leave {id}
func (s *Server) handleSpaceLeaveConversation(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil || strings.TrimSpace(req.ID) == "" {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	deleted, err := sp.leaveConversation(spaceOwner(r), strings.TrimSpace(req.ID))
	if err != nil {
		switch err {
		case errSpaceSelfConv:
			writeErr(w, http.StatusBadRequest, err.Error())
		case errSpaceConvNotFound:
			writeErr(w, http.StatusNotFound, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "退出会话失败: "+err.Error())
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "deleted": deleted})
}

// handleSpaceDeleteConversation DELETE /api/space/conversations?id=
func (s *Server) handleSpaceDeleteConversation(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少会话 id")
		return
	}
	if err := sp.deleteConversation(spaceOwner(r), id); err != nil {
		switch err {
		case errSpaceSelfConv:
			writeErr(w, http.StatusBadRequest, err.Error())
		case errSpaceConvNotFound:
			writeErr(w, http.StatusNotFound, err.Error())
		case errSpaceConvForbidden:
			writeErr(w, http.StatusForbidden, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "删除会话失败: "+err.Error())
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

type spacePeerDevice struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Platform string `json:"platform"`
	LastSeen int64  `json:"lastSeen"`
}

type spacePeerAccount struct {
	Key     string            `json:"key"`
	Name    string            `json:"name"`
	Self    bool              `json:"self"`
	Devices []spacePeerDevice `json:"devices"`
}

// applyPeerAliases 用设备管理里的命名覆盖账号设备列表里的设备名。
// 取值口径与 applySpaceAliases 一致:别名 > 设备管理里记录的最新客户端名 > 原值;
// 取不到(设备从未访问过)时保留消息表里的原名,不做任何覆盖。
func (s *Server) applyPeerAliases(accounts []spacePeerAccount) {
	if s.devices == nil {
		return
	}
	cache := map[string]string{}
	for i := range accounts {
		for j := range accounts[i].Devices {
			did := accounts[i].Devices[j].ID
			if did == "" {
				continue
			}
			name, ok := cache[did]
			if !ok {
				name = s.devices.displayNameFor(did)
				cache[did] = name
			}
			if name != "" {
				accounts[i].Devices[j].Name = name
			}
		}
	}
}

// peerDevices 聚合 space_messages 里的设备信息(按 owner + device_id)。
func (st *spaceStore) peerDevices() (map[string][]spacePeerDevice, error) {
	rows, err := st.db.Query(`SELECT owner, device_id, device_name, platform, MAX(created) AS last
		FROM space_messages WHERE device_id <> '' GROUP BY owner, device_id ORDER BY last DESC`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string][]spacePeerDevice{}
	for rows.Next() {
		var owner string
		var d spacePeerDevice
		if err := rows.Scan(&owner, &d.ID, &d.Name, &d.Platform, &d.LastSeen); err != nil {
			return nil, err
		}
		out[owner] = append(out[owner], d)
	}
	return out, rows.Err()
}

// handleSpacePeers GET /api/space/peers — 可发起会话的账号与设备候选。
func (s *Server) handleSpacePeers(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	devs, err := sp.peerDevices()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取账号设备失败: "+err.Error())
		return
	}
	out := make([]spacePeerAccount, 0)
	seen := map[string]bool{}
	if s.auth != nil {
		for _, u := range s.auth.List() {
			id := asString(u["id"])
			if id == "" {
				continue
			}
			key := "id:" + id
			name := asString(u["username"])
			if dn := asString(u["displayName"]); dn != "" {
				name = dn
			}
			out = append(out, spacePeerAccount{Key: key, Name: name, Self: key == owner, Devices: devs[key]})
			seen[key] = true
		}
	}
	for key, ds := range devs {
		if seen[key] {
			continue
		}
		out = append(out, spacePeerAccount{Key: key, Name: s.accountName(key), Self: key == owner, Devices: ds})
		seen[key] = true
	}
	if !seen[owner] {
		out = append(out, spacePeerAccount{Key: owner, Name: s.accountName(owner), Self: true, Devices: devs[owner]})
	}
	// 确保当前设备出现在自己的设备列表里(即使它还没发过消息),带 deviceID/名称/平台,
	// 供前端发起「同账号设备↔设备」会话时选择。
	if cur := spaceDeviceOf(r); cur.ID != "" {
		for i := range out {
			if !out[i].Self {
				continue
			}
			found := false
			for _, d := range out[i].Devices {
				if d.ID == cur.ID {
					found = true
					break
				}
			}
			if !found {
				name := cur.Name
				if s.devices != nil {
					if nm := s.devices.displayNameFor(cur.ID); nm != "" {
						name = nm
					}
				}
				out[i].Devices = append([]spacePeerDevice{{
					ID: cur.ID, Name: name, Platform: cur.Platform, LastSeen: time.Now().Unix(),
				}}, out[i].Devices...)
			}
		}
	}
	for i := range out {
		if out[i].Devices == nil {
			out[i].Devices = []spacePeerDevice{}
		}
	}
	// 设备管理里改过名(别名)后,「新建会话」里列出的设备也要显示别名 ——
	// 否则前端拿到的还是消息里记录的旧名称(甚至 UA 派生的默认名)。
	// 与 applySpaceAliases 同源:别名 > 客户端上报名 > 原值。
	s.applyPeerAliases(out)
	sort.SliceStable(out, func(i, j int) bool {
		if out[i].Self != out[j].Self {
			return out[i].Self
		}
		return out[i].Name < out[j].Name
	})
	writeJSON(w, http.StatusOK, map[string]any{"accounts": out})
}

// handleSpaceDownloads GET /api/space/downloads?limit= — 管理员看全部,普通仅自己。
func (s *Server) handleSpaceDownloads(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	limit := 50
	if v, err := strconv.Atoi(r.URL.Query().Get("limit")); err == nil && v > 0 {
		limit = v
	}
	if limit > 500 {
		limit = 500
	}
	owner := spaceOwner(r)
	u := userFrom(r)
	admin := u != nil && u.Role == "admin"
	var rows *sql.Rows
	var err error
	if admin {
		rows, err = sp.db.Query(`SELECT id, attachment, account, ip, ua, at FROM space_downloads
			ORDER BY at DESC, id DESC LIMIT ?`, limit)
	} else {
		rows, err = sp.db.Query(`SELECT id, attachment, account, ip, ua, at FROM space_downloads
			WHERE account = ? ORDER BY at DESC, id DESC LIMIT ?`, owner, limit)
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取下载记录失败: "+err.Error())
		return
	}
	defer rows.Close()
	items := make([]spaceDownloadRecord, 0, limit)
	for rows.Next() {
		var rec spaceDownloadRecord
		if err := rows.Scan(&rec.ID, &rec.Attachment, &rec.Account, &rec.IP, &rec.UA, &rec.At); err != nil {
			writeErr(w, http.StatusInternalServerError, "读取下载记录失败: "+err.Error())
			return
		}
		items = append(items, rec)
	}
	if err := rows.Err(); err != nil {
		writeErr(w, http.StatusInternalServerError, "读取下载记录失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": items})
}

func asString(v any) string {
	if s, ok := v.(string); ok {
		return s
	}
	return ""
}
