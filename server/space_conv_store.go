package main

import (
	"crypto/hmac"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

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
	st.applyConvFlags(&conv, viewer, deviceID, id)
	return conv, nil
}

// applyConvFlags 读取会话的置顶/标未读标记,并让「标为未读」至少显示 1 条未读。
func (st *spaceStore) applyConvFlags(conv *spaceConversation, owner, deviceID, convID string) {
	var pinned, forced int64
	err := st.db.QueryRow(`SELECT pinned, forced_unread FROM space_conv_flags
		WHERE owner = ? AND device_id = ? AND conv_id = ?`, owner, deviceID, spaceNormConvID(convID, owner)).
		Scan(&pinned, &forced)
	if err != nil {
		return // 无记录时保持默认,不阻塞会话列表
	}
	conv.Pinned = pinned != 0
	if forced != 0 && conv.Unread < 1 {
		conv.Unread = 1
	}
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
	st.applyConvFlags(&self, owner, deviceID, "")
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
	// 搜索覆盖：正文 + 引用快照 + 附件名 / 落盘路径 / OCR 文本（与设计稿的"正文、路径、文件名、链接、引用"一致）。
	args = append(args, pattern, pattern, pattern, pattern, pattern, limit)
	rows, err := st.db.Query(`SELECT `+spaceMessageColumns+` FROM space_messages m
		WHERE `+cond+` AND m.deleted = 0 AND (m.body LIKE ? ESCAPE '\' OR m.reply_text LIKE ? ESCAPE '\' OR EXISTS (
			SELECT 1 FROM space_attachments a
			WHERE a.message_seq = m.seq
			  AND (a.name LIKE ? ESCAPE '\' OR a.path LIKE ? ESCAPE '\' OR a.ocr_text LIKE ? ESCAPE '\')))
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

// listStarredConv 返回当前会话内的全部收藏消息（不受已加载分页限制）。
// 侧栏收藏面板与导出要覆盖历史消息，不能只从前端已加载的那一页里 filter。
func (st *spaceStore) listStarredConv(convID, owner, deviceID string, limit int) ([]spaceMessage, error) {
	if limit <= 0 || limit > 1000 {
		limit = 1000
	}
	cond := "m.conv_id = ?"
	args := []any{spaceNormConvID(convID, owner)}
	if spaceIsSelfConv(convID, owner) {
		cond = "m.owner = ? AND m.conv_id = ''"
		args = []any{owner}
	} else if devIDs, scoped, err := st.convDeviceScope(convID, owner); err != nil {
		return nil, err
	} else if scoped {
		clause, dargs := spaceDeviceIn("m.device_id", devIDs)
		cond += clause
		args = append(args, dargs...)
	}
	args = append(args, limit)
	rows, err := st.db.Query(`SELECT `+spaceMessageColumns+` FROM space_messages m
		WHERE `+cond+` AND m.deleted = 0 AND m.starred = 1
		ORDER BY m.seq DESC LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	msgs := make([]spaceMessage, 0)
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
