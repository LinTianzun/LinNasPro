package main

// ============================================================
//  对话空间:同一账号的 Web 与 Android 之间的私人收件箱
//  - 消息与附件元数据存 DataDir/space.db,与可重建的 index.db 分离;
//  - 附件文件存 DataDir/space/files/<附件ID>.bin,不进入普通存储库;
//  - 账号隔离键复用 playbackUserKey(未登录的局域网开放模式归入 guest);
//  - 大文件复用现有分块上传协议(init 由本文件提供,chunk/status/complete
//    仍走 /api/upload/*),complete 时写入附件表而不是文件索引。
// ============================================================

import (
	"archive/zip"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"log"
	"mime"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

const (
	// spaceMaxTextRunes 限制单条文字消息长度,避免把数据库/界面撑爆。
	spaceMaxTextRunes = 4000
	// spaceMaxAttachments 限制一条消息携带的附件数量。
	spaceMaxAttachments = 20
	// spaceDefaultPage / spaceMaxPage 控制单次拉取消息数量。
	spaceDefaultPage = 50
	spaceMaxPage     = 200
	// spaceOrphanTTL 是未关联到消息的附件保留时间,超时由后台维护清理。
	spaceOrphanTTL = 24 * time.Hour
	// spaceAttachmentTTL 是附件下载签名 URL 的有效期,每次列表/发送重新签发。
	spaceAttachmentTTL = 30 * time.Minute
	// spaceThumbWidth 是对话附件缩略图的默认宽度(px)。
	spaceThumbWidth = 320
	// spaceSendWindow / spaceSendLimit 是每账号发送限流的滑动窗口与上限。
	spaceSendWindow = 60 * time.Second
	spaceSendLimit  = 60
)

// errSpaceReplyMissing 表示引用回复指向的消息不存在或不属于当前账号。
var errSpaceReplyMissing = errors.New("引用的消息不存在")

// errSpaceAttachmentBusy 表示附件不存在、已属于其他消息,或不属于当前账号。
var errSpaceAttachmentBusy = errors.New("附件不存在或已被使用")

var (
	errSpaceQuota            = errors.New("对话空间附件配额不足")
	errSpaceFileTooLarge     = errors.New("附件超过单文件大小上限")
	errSpaceForwardMissing   = errors.New("消息不存在")
	errSpaceForwardNotInConv = errors.New("消息不属于来源会话")
)

// spaceAttachment 是一条消息附带的文件/图片元数据。
type spaceAttachment struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Size    int64  `json:"size"`
	Mime    string `json:"mime"`
	Created  int64  `json:"created"`
	URL      string `json:"url"`
	ThumbURL string `json:"thumbUrl,omitempty"` // 非图片附件的缩略图直链(与 URL 同 TTL);图片为空
	VPath    string `json:"-"`                  // 非空表示存储库文件链接
}

// spaceMessage 是对话空间里的一条消息。
type spaceMessage struct {
	Seq         int64             `json:"seq"`
	Kind        string            `json:"kind"` // text | image | file
	Text        string            `json:"text"`
	Sender      string            `json:"sender"`
	ClientID    string            `json:"clientId,omitempty"`
	DeviceID    string            `json:"deviceId,omitempty"`   // 发送端稳定标识,用于判断「是否本机发出」
	DeviceName  string            `json:"deviceName,omitempty"` // 发送端可读名称(Pixel 7 / Chrome · Windows)
	Platform    string            `json:"platform,omitempty"`   // PC | Android | iOS
	Created     int64             `json:"created"`
	ReplyTo     int64             `json:"replyTo,omitempty"`
	ReplySender string            `json:"replySender,omitempty"`
	ReplyText   string            `json:"replyText,omitempty"`
	Attachments []spaceAttachment `json:"attachments,omitempty"`
}

// spaceMessageColumns 是查询消息时统一使用的列顺序,新增列时只需改这里。
const spaceMessageColumns = `seq, kind, body, sender, client_id, device_id, device_name, platform, created, reply_to, reply_sender, reply_text`

// spaceStatus 同时提供未读与容量信息,供入口角标和设置页共用。
type spaceStatus struct {
	Latest          int64 `json:"latest"`
	ReadSeq         int64 `json:"readSeq"`
	Unread          int64 `json:"unread"`
	// UnreadByConv 是分会话未读数(键为会话 id),Unread 为各会话之和。
	UnreadByConv map[string]int64 `json:"unreadByConv"`
	MessageCount    int64 `json:"messageCount"`
	AttachmentBytes int64 `json:"attachmentBytes"`
	QuotaBytes      int64 `json:"quotaBytes"`
	MaxFileBytes    int64 `json:"maxFileBytes"`
	RetentionDays   int   `json:"retentionDays"`
}

// spaceDevice 是发送端身份,由请求头 X-Device-Id / X-Device-Name 与 UA 推导。
type spaceDevice struct {
	ID       string
	Name     string
	Platform string
}

// spaceStore 是对话空间的 SQLite 存储。
type spaceStore struct {
	db       *sql.DB
	filesDir string
	// uploadMu 串行化对话附件的容量预检、分块写入与完成入库,
	// 使并发上传不能把同一账号的实际占用推过配额。
	uploadMu sync.Mutex
	// secretMu / secret 缓存附件下载签名密钥(space_meta,首次随机生成)。
	secretMu sync.Mutex
	secret   []byte
	// sendLimiter 是每账号发送限流(内存滑动窗口,进程重启清零)。
	sendLimiter *spaceSendLimiter
}

func openSpaceStore(dataDir string) (*spaceStore, error) {
	if strings.TrimSpace(dataDir) == "" {
		return nil, errors.New("数据目录为空")
	}
	filesDir := filepath.Join(dataDir, "space", "files")
	if err := os.MkdirAll(filesDir, 0o755); err != nil {
		return nil, err
	}
	dbPath := filepath.Join(dataDir, "space.db")
	dsn := "file:" + filepath.ToSlash(dbPath) +
		"?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=synchronous(NORMAL)"
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(4)
	if err := applySchemaMigrations(db, "space", dbPath, spaceMigrations); err != nil {
		_ = db.Close()
		return nil, err
	}
	// 会话/成员/下载审计/元数据表:幂等 DDL,老库(已登记 v1)打开时也会补齐。
	if err := spaceSchemaV2(db); err != nil {
		_ = db.Close()
		return nil, err
	}
	st := &spaceStore{db: db, filesDir: filesDir, sendLimiter: newSpaceSendLimiter(spaceSendLimit, spaceSendWindow)}
	if err := st.loadOrCreateAttachmentSecret(); err != nil {
		_ = db.Close()
		return nil, err
	}
	return st, nil
}

// spaceMigrations 是对话空间数据库的版本化迁移清单(version 从 1 连续递增)。
// 会话/成员/下载审计/元数据这几张表用幂等 DDL,由 spaceSchemaV2 在打开库时统一补齐,
// 因此基线之后无需再登记新版本(老库同样在每次打开时被补齐)。
var spaceMigrations = []schemaMigration{
	{version: 1, name: "baseline", apply: spaceSchemaV1},
}

// spaceSchemaV1 是对话空间的基线结构(幂等 DDL):
// 新库直接建全;旧库由 ensure* 补齐缺失列,并在 schema_migrations 登记版本。
func spaceSchemaV1(ex schemaExecer) error {
	for _, stmt := range []string{
		`CREATE TABLE IF NOT EXISTS space_messages (
			seq       INTEGER PRIMARY KEY AUTOINCREMENT,
			owner     TEXT NOT NULL,
			conv_id   TEXT NOT NULL DEFAULT '',
			kind      TEXT NOT NULL,
			body      TEXT NOT NULL,
			sender    TEXT NOT NULL,
			client_id TEXT NOT NULL DEFAULT '',
			created   INTEGER NOT NULL,
			reply_to     INTEGER NOT NULL DEFAULT 0,
			reply_sender TEXT NOT NULL DEFAULT '',
			reply_text   TEXT NOT NULL DEFAULT ''
		)`,
		`CREATE INDEX IF NOT EXISTS idx_space_msg_owner_seq ON space_messages(owner, seq)`,
		// 同一账号内 client_id 幂等:离线重试不会产生重复消息。
		`CREATE UNIQUE INDEX IF NOT EXISTS idx_space_msg_client
			ON space_messages(owner, client_id) WHERE client_id <> ''`,
		`CREATE TABLE IF NOT EXISTS space_attachments (
			id          TEXT PRIMARY KEY,
			owner       TEXT NOT NULL,
			message_seq INTEGER NOT NULL DEFAULT 0,
			name        TEXT NOT NULL,
			size        INTEGER NOT NULL,
			mime        TEXT NOT NULL,
			path        TEXT NOT NULL,
			vpath       TEXT NOT NULL DEFAULT '',
			created     INTEGER NOT NULL
		)`,
		`CREATE INDEX IF NOT EXISTS idx_space_att_msg ON space_attachments(message_seq)`,
		`CREATE INDEX IF NOT EXISTS idx_space_att_owner ON space_attachments(owner, created)`,
		// 已读位置按账号 + 设备隔离;read_seq 只能单调向前。
		`CREATE TABLE IF NOT EXISTS space_read_cursors (
			owner     TEXT NOT NULL,
			device_id TEXT NOT NULL,
			read_seq  INTEGER NOT NULL DEFAULT 0,
			updated   INTEGER NOT NULL,
			PRIMARY KEY(owner, device_id)
		)`,
	} {
		if _, err := ex.Exec(stmt); err != nil {
			return err
		}
	}
	if err := ensureSpaceAttachmentColumns(ex); err != nil {
		return err
	}
	return ensureSpaceMessageColumns(ex)
}

// ensureSpaceMessageColumns 为旧库补上发送端设备列(SQLite 不支持加列时 IF NOT EXISTS)。
func ensureSpaceMessageColumns(db schemaExecer) error {
	rows, err := db.Query(`PRAGMA table_info(space_messages)`)
	if err != nil {
		return err
	}
	have := map[string]bool{}
	for rows.Next() {
		var (
			cid, notNull, pk int
			name, typ        string
			dflt             any
		)
		if err := rows.Scan(&cid, &name, &typ, &notNull, &dflt, &pk); err != nil {
			rows.Close()
			return err
		}
		have[name] = true
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}
	for _, col := range []struct{ name, ddl string }{
		{"conv_id", "TEXT NOT NULL DEFAULT ''"},
		{"device_id", "TEXT NOT NULL DEFAULT ''"},
		{"device_name", "TEXT NOT NULL DEFAULT ''"},
		{"platform", "TEXT NOT NULL DEFAULT ''"},
		{"reply_to", "INTEGER NOT NULL DEFAULT 0"},
		{"reply_sender", "TEXT NOT NULL DEFAULT ''"},
		{"reply_text", "TEXT NOT NULL DEFAULT ''"},
	} {
		if have[col.name] {
			continue
		}
		if _, err := db.Exec(`ALTER TABLE space_messages ADD COLUMN ` + col.name + ` ` + col.ddl); err != nil {
			return err
		}
	}
	return nil
}

// ensureSpaceAttachmentColumns 为旧库补充 vpath:非空表示附件是存储库文件链接,不占对话空间配额。
func ensureSpaceAttachmentColumns(db schemaExecer) error {
	rows, err := db.Query(`PRAGMA table_info(space_attachments)`)
	if err != nil {
		return err
	}
	have := map[string]bool{}
	for rows.Next() {
		var cid int
		var name, typ string
		var notNull, pk int
		var dflt any
		if err := rows.Scan(&cid, &name, &typ, &notNull, &dflt, &pk); err != nil {
			rows.Close()
			return err
		}
		have[name] = true
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}
	if !have["vpath"] {
		if _, err := db.Exec(`ALTER TABLE space_attachments ADD COLUMN vpath TEXT NOT NULL DEFAULT ''`); err != nil {
			return err
		}
	}
	return nil
}

// spaceDeviceOf 从请求头与 UA 识别消息来源端,供两端区分「本机/对端」。
func spaceDeviceOf(r *http.Request) spaceDevice {
	ua := normUA(r.UserAgent())
	did := strings.TrimSpace(r.Header.Get("X-Device-Id"))
	name := strings.TrimSpace(r.Header.Get("X-Device-Name"))
	platform := spacePlatform(ua)
	if name == "" {
		name = spaceClientLabel(ua)
	}
	if len(name) > 80 {
		name = name[:80]
	}
	if did == "" {
		// 旧客户端没有 X-Device-Id:用规范化 UA 派生稳定标识,
		// 至少能区分「PC 浏览器」与「Android 浏览器」。
		sum := sha256.Sum256([]byte("ua:" + canonicalUA(ua)))
		did = hex.EncodeToString(sum[:6])
	}
	if len(did) > 128 {
		did = did[:128]
	}
	return spaceDevice{ID: did, Name: name, Platform: platform}
}

func spacePlatform(ua string) string {
	lu := strings.ToLower(ua)
	switch {
	case strings.Contains(lu, "linnaspro-android"), strings.Contains(lu, "android"):
		return "Android"
	case strings.Contains(lu, "iphone"), strings.Contains(lu, "ipad"), strings.Contains(lu, "ios"):
		return "iOS"
	default:
		return "PC"
	}
}

// spaceClientLabel 为没有上报名(X-Device-Name)的请求推断可读名称。
func spaceClientLabel(ua string) string {
	ua = strings.TrimSpace(ua)
	if ua == "" {
		return "未知客户端"
	}
	lu := strings.ToLower(ua)
	var browser, osName string
	switch {
	case strings.Contains(lu, "edg/"):
		browser = "Edge"
	case strings.Contains(lu, "firefox/"):
		browser = "Firefox"
	case strings.Contains(lu, "chrome/"), strings.Contains(lu, "crios/"):
		browser = "Chrome"
	case strings.Contains(lu, "safari/"):
		browser = "Safari"
	}
	switch {
	case strings.Contains(lu, "windows"):
		osName = "Windows"
	case strings.Contains(lu, "android"):
		osName = "Android"
	case strings.Contains(lu, "iphone"), strings.Contains(lu, "ipad"):
		osName = "iOS"
	case strings.Contains(lu, "mac os"), strings.Contains(lu, "macintosh"):
		osName = "macOS"
	case strings.Contains(lu, "linux"):
		osName = "Linux"
	}
	switch {
	case browser != "" && osName != "":
		return browser + " · " + osName
	case browser != "":
		return browser
	case osName != "":
		return osName
	case strings.HasPrefix(lu, "linnaspro-android/"):
		return "Android App"
	}
	return "未知客户端"
}

// applySpaceAliases 用设备管理里的命名覆盖消息来源名称,
// 让设备改名后历史消息也立即显示新名称。
func (s *Server) applySpaceAliases(msgs []spaceMessage) {
	if s.devices == nil {
		return
	}
	cache := map[string]string{}
	for i := range msgs {
		did := msgs[i].DeviceID
		if did == "" {
			continue
		}
		name, ok := cache[did]
		if !ok {
			name = s.devices.displayNameFor(did)
			cache[did] = name
		}
		if name != "" {
			msgs[i].DeviceName = name
		}
	}
}

func (st *spaceStore) Close() error {
	if st == nil || st.db == nil {
		return nil
	}
	return st.db.Close()
}

// spaceStore 惰性打开对话空间数据库;首次失败后不再反复重试。
func (s *Server) spaceStore() *spaceStore {
	s.spaceMu.Lock()
	defer s.spaceMu.Unlock()
	if s.space != nil {
		return s.space
	}
	if s.spaceFail {
		return nil
	}
	sp, err := openSpaceStore(s.cfg.DataDir)
	if err != nil {
		log.Printf("打开对话空间数据库失败(对话空间不可用): %v", err)
		s.spaceFail = true
		return nil
	}
	s.space = sp
	return sp
}

// spaceOwner 返回当前请求的账号隔离键。
func spaceOwner(r *http.Request) string { return playbackUserKey(r) }

// attachURL 生成带过期时间与 HMAC 签名的附件下载地址。
// 签名让同一附件的其他会话成员也能下载(不再按 owner 校验),而 URL 被篡改或过期即拒绝。
func (st *spaceStore) attachURL(id string) string {
	exp := time.Now().Add(spaceAttachmentTTL).Unix()
	return "/api/space/attachment?id=" + url.QueryEscape(id) +
		"&exp=" + strconv.FormatInt(exp, 10) + "&sig=" + st.signAttachment(id, exp)
}

// thumbURL 生成非图片附件的缩略图地址:与下载链接同一 HMAC 签名与 TTL,
// 前端可直接交给 Coil / <img> 加载(签名已覆盖 id+exp)。
func (st *spaceStore) thumbURL(id string) string {
	exp := time.Now().Add(spaceAttachmentTTL).Unix()
	return "/api/space/attachment/thumb?id=" + url.QueryEscape(id) +
		"&exp=" + strconv.FormatInt(exp, 10) +
		"&sig=" + st.signAttachment(id, exp) +
		"&w=" + strconv.Itoa(spaceThumbWidth)
}

// stamp 为附件补齐下载直链;非图片附件再补缩略图直链(图片本身无需缩略图)。
func (st *spaceStore) stamp(a *spaceAttachment) {
	a.URL = st.attachURL(a.ID)
	if !isImageMime(a.Mime) {
		a.ThumbURL = st.thumbURL(a.ID)
	}
}

// isImageMime 判断 MIME 是否为图片。
func isImageMime(m string) bool {
	return strings.HasPrefix(strings.ToLower(strings.TrimSpace(m)), "image/")
}

// send 追加一条消息,并把指定附件关联到该消息。
// clientID 非空时按 (owner, clientID) 幂等,重复提交返回已有消息。
func (st *spaceStore) send(owner, text, sender, clientID string, attIDs []string, dev spaceDevice, replyTo int64) (spaceMessage, error) {
	return st.sendConv("", owner, text, sender, clientID, attIDs, dev, replyTo)
}

// sendConv 在指定会话里追加一条消息;convID 为空表示账号默认(self)会话。
// owner 是发送者账号(也是消息归属),会话成员可见性由上层会话成员校验保证。
func (st *spaceStore) sendConv(convID, owner, text, sender, clientID string, attIDs []string, dev spaceDevice, replyTo int64) (spaceMessage, error) {
	if clientID != "" {
		var seq int64
		err := st.db.QueryRow(`SELECT seq FROM space_messages WHERE owner = ? AND client_id = ?`,
			owner, clientID).Scan(&seq)
		if err == nil {
			return st.messageBySeq(seq)
		}
		if !errors.Is(err, sql.ErrNoRows) {
			return spaceMessage{}, err
		}
	}

	tx, err := st.db.Begin()
	if err != nil {
		return spaceMessage{}, err
	}
	defer func() { _ = tx.Rollback() }()

	atts := make([]spaceAttachment, 0, len(attIDs))
	for _, id := range attIDs {
		var a spaceAttachment
		err := tx.QueryRow(`SELECT id, name, size, mime, created FROM space_attachments
			WHERE id = ? AND owner = ? AND message_seq = 0`, id, owner).
			Scan(&a.ID, &a.Name, &a.Size, &a.Mime, &a.Created)
		if errors.Is(err, sql.ErrNoRows) {
			return spaceMessage{}, errSpaceAttachmentBusy
		}
		if err != nil {
			return spaceMessage{}, err
		}
		st.stamp(&a)
		atts = append(atts, a)
	}

	kind := "text"
	if len(atts) > 0 {
		kind = "file"
		if len(atts) == 1 && strings.HasPrefix(strings.ToLower(atts[0].Mime), "image/") {
			kind = "image"
		}
	}
	// 引用回复只快照发送者与摘要,原消息删除后仍能显示引用内容。
	var replySender, replyText string
	if replyTo > 0 {
		var origSender, origBody string
		// self 会话仍按账号隔离(不能引用他人消息);群聊/单聊内可引用同会话任意成员的消息。
		replyWhere := "owner = ? AND conv_id = ''"
		replyArg := any(owner)
		if convID != "" {
			replyWhere = "conv_id = ?"
			replyArg = convID
		}
		err := tx.QueryRow(`SELECT sender, body FROM space_messages WHERE `+replyWhere+` AND seq = ?`,
			replyArg, replyTo).Scan(&origSender, &origBody)
		if errors.Is(err, sql.ErrNoRows) {
			return spaceMessage{}, errSpaceReplyMissing
		}
		if err != nil {
			return spaceMessage{}, err
		}
		replySender = origSender
		replyText = spaceReplySnippet(origBody)
	}
	created := time.Now().Unix()
	res, err := tx.Exec(`INSERT INTO space_messages
		(conv_id, owner, kind, body, sender, client_id, device_id, device_name, platform, created, reply_to, reply_sender, reply_text)
		VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		convID, owner, kind, text, sender, clientID, dev.ID, dev.Name, dev.Platform, created,
		replyTo, replySender, replyText)
	if err != nil {
		// 并发重复提交:唯一索引冲突后回读已存在的那条。
		if clientID != "" {
			var seq int64
			if qerr := st.db.QueryRow(`SELECT seq FROM space_messages WHERE owner = ? AND client_id = ?`,
				owner, clientID).Scan(&seq); qerr == nil {
				return st.messageBySeq(seq)
			}
		}
		return spaceMessage{}, err
	}
	seq, err := res.LastInsertId()
	if err != nil {
		return spaceMessage{}, err
	}
	for i := range atts {
		if _, err := tx.Exec(`UPDATE space_attachments SET message_seq = ? WHERE id = ? AND owner = ?`,
			seq, atts[i].ID, owner); err != nil {
			return spaceMessage{}, err
		}
	}
	// 发送者已经在会话里,本机游标随新消息前进,不给自己显示未读角标。
	if dev.ID != "" {
		if convID == "" {
			if _, err := tx.Exec(`INSERT INTO space_read_cursors(owner, device_id, read_seq, updated)
				VALUES(?, ?, ?, ?)
				ON CONFLICT(owner, device_id) DO UPDATE SET
					read_seq = MAX(space_read_cursors.read_seq, excluded.read_seq),
					updated = excluded.updated`, owner, dev.ID, seq, created); err != nil {
				return spaceMessage{}, err
			}
		} else if _, err := tx.Exec(`INSERT INTO space_conv_read(owner, device_id, conv_id, read_seq, updated)
			VALUES(?, ?, ?, ?, ?)
			ON CONFLICT(owner, device_id, conv_id) DO UPDATE SET
				read_seq = MAX(space_conv_read.read_seq, excluded.read_seq),
				updated = excluded.updated`, owner, dev.ID, convID, seq, created); err != nil {
			return spaceMessage{}, err
		}
	}
	if err := tx.Commit(); err != nil {
		return spaceMessage{}, err
	}
	return spaceMessage{
		Seq: seq, Kind: kind, Text: text, Sender: sender,
		ClientID: clientID, DeviceID: dev.ID, DeviceName: dev.Name, Platform: dev.Platform,
		Created: created, ReplyTo: replyTo, ReplySender: replySender, ReplyText: replyText,
		Attachments: atts,
	}, nil
}

// shareFile 把存储库文件作为链接附件发送到对话空间,不复制文件、不占对话空间配额。
func (st *spaceStore) shareFile(owner, vpath, name string, size int64, mimeType, sender, clientID string, dev spaceDevice) (spaceMessage, error) {
	return st.shareFileConv("", owner, vpath, name, size, mimeType, sender, clientID, dev)
}

// shareFileConv 在指定会话里分享存储库文件;convID 为空表示 self 会话。
func (st *spaceStore) shareFileConv(convID, owner, vpath, name string, size int64, mimeType, sender, clientID string, dev spaceDevice) (spaceMessage, error) {
	if clientID != "" {
		var seq int64
		if err := st.db.QueryRow(`SELECT seq FROM space_messages WHERE owner = ? AND client_id = ?`,
			owner, clientID).Scan(&seq); err == nil {
			return st.messageBySeq(seq)
		}
	}
	kind := "file"
	if strings.HasPrefix(strings.ToLower(mimeType), "image/") {
		kind = "image"
	}
	tx, err := st.db.Begin()
	if err != nil {
		return spaceMessage{}, err
	}
	defer func() { _ = tx.Rollback() }()
	created := time.Now().Unix()
	res, err := tx.Exec(`INSERT INTO space_messages
		(conv_id, owner, kind, body, sender, client_id, device_id, device_name, platform, created)
		VALUES(?, ?, ?, '', ?, ?, ?, ?, ?, ?)`,
		convID, owner, kind, sender, clientID, dev.ID, dev.Name, dev.Platform, created)
	if err != nil {
		return spaceMessage{}, err
	}
	seq, err := res.LastInsertId()
	if err != nil {
		return spaceMessage{}, err
	}
	att := spaceAttachment{
		ID: "fa" + randHex(12), Name: name, Size: size, Mime: mimeType,
		Created: created, VPath: vpath,
	}
	if _, err := tx.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, vpath, created)
		VALUES(?, ?, ?, ?, ?, ?, '', ?, ?)`,
		att.ID, owner, seq, att.Name, att.Size, att.Mime, att.VPath, att.Created); err != nil {
		return spaceMessage{}, err
	}
	if dev.ID != "" {
		if convID == "" {
			if _, err := tx.Exec(`INSERT INTO space_read_cursors(owner, device_id, read_seq, updated)
				VALUES(?, ?, ?, ?)
				ON CONFLICT(owner, device_id) DO UPDATE SET
					read_seq = MAX(space_read_cursors.read_seq, excluded.read_seq),
					updated = excluded.updated`, owner, dev.ID, seq, created); err != nil {
				return spaceMessage{}, err
			}
		} else if _, err := tx.Exec(`INSERT INTO space_conv_read(owner, device_id, conv_id, read_seq, updated)
			VALUES(?, ?, ?, ?, ?)
			ON CONFLICT(owner, device_id, conv_id) DO UPDATE SET
				read_seq = MAX(space_conv_read.read_seq, excluded.read_seq),
				updated = excluded.updated`, owner, dev.ID, convID, seq, created); err != nil {
			return spaceMessage{}, err
		}
	}
	if err := tx.Commit(); err != nil {
		return spaceMessage{}, err
	}
	st.stamp(&att)
	return spaceMessage{
		Seq: seq, Kind: kind, Sender: sender, ClientID: clientID,
		DeviceID: dev.ID, DeviceName: dev.Name, Platform: dev.Platform,
		Created: created, Attachments: []spaceAttachment{att},
	}, nil
}

// openSpaceAttachment 打开附件:存储库链接读源文件,普通附件读 space/files。
func (s *Server) openSpaceAttachment(st *spaceStore, att spaceAttachment) (*os.File, time.Time, error) {
	if att.VPath != "" {
		lib, abs, err := s.cfg.Resolve(att.VPath)
		if err != nil {
			return nil, time.Time{}, err
		}
		// 分享瞬间的守卫挡不住「事后移动」:源文件可能已被移入排除目录、
		// 保险箱或回收站。每次读盘都按当前真实路径复核,避免绕过隐藏规则。
		if s.inVault(abs) {
			return nil, time.Time{}, errors.New("附件源文件位于隐私保险箱,无法打开")
		}
		if s.excluded(lib, abs) {
			return nil, time.Time{}, errors.New("附件源文件位于排除目录,无法打开")
		}
		if s.inTrash(abs) {
			return nil, time.Time{}, errors.New("附件源文件位于回收站,无法打开")
		}
		f, err := os.Open(abs)
		if err != nil {
			return nil, time.Time{}, err
		}
		info, err := f.Stat()
		if err != nil {
			_ = f.Close()
			return nil, time.Time{}, err
		}
		return f, info.ModTime(), nil
	}
	f, err := os.Open(st.filePath(att.ID))
	if err != nil {
		return nil, time.Time{}, err
	}
	return f, time.Unix(att.Created, 0), nil
}

// spaceReplySnippet 生成引用摘要:合并空白并截断到 120 个字符。
func spaceReplySnippet(body string) string {
	s := strings.Join(strings.Fields(body), " ")
	if s == "" {
		return "[附件]"
	}
	if r := []rune(s); len(r) > 120 {
		return string(r[:120]) + "…"
	}
	return s
}

// list 按游标拉取 self 会话消息(兼容旧调用)。
func (st *spaceStore) list(owner string, after, before int64, limit int) ([]spaceMessage, int64, error) {
	return st.listConv("", owner, "", after, before, limit)
}

// listConv 按会话拉取消息,返回消息列表与当前最大 seq。
//   - convID 为空(或 self:<owner>)表示账号默认会话,按 owner 隔离;
//   - 其他会话按 conv_id 过滤,成员可见性由上层校验。
//   - before > 0:seq < before 的最近 limit 条(升序);after > 0:seq > after 的最早 limit 条(升序);
//   - 两者都为 0:最近 limit 条(升序)。
func (st *spaceStore) listConv(convID, owner, deviceID string, after, before int64, limit int) ([]spaceMessage, int64, error) {
	if limit <= 0 {
		limit = spaceDefaultPage
	}
	if limit > spaceMaxPage {
		limit = spaceMaxPage
	}
	where, args := spaceConvWhere(convID, owner)
	// 设备会话按成员设备过滤:只返回成员设备(含发件人自己设备)的消息。
	if devIDs, scoped, derr := st.convDeviceScope(convID, owner); derr != nil {
		return nil, 0, derr
	} else if scoped {
		clause, dargs := spaceDeviceIn("device_id", devIDs)
		where += clause
		args = append(args, dargs...)
	}
	latest, err := st.convLatest(convID, owner, deviceID)
	if err != nil {
		return nil, 0, err
	}
	var rows *sql.Rows
	switch {
	case before > 0:
		rows, err = st.db.Query(`SELECT `+spaceMessageColumns+`
			FROM space_messages WHERE `+where+` AND seq < ? ORDER BY seq DESC LIMIT ?`,
			append(args, before, limit)...)
	case after > 0:
		rows, err = st.db.Query(`SELECT `+spaceMessageColumns+`
			FROM space_messages WHERE `+where+` AND seq > ? ORDER BY seq ASC LIMIT ?`,
			append(args, after, limit)...)
	default:
		rows, err = st.db.Query(`SELECT `+spaceMessageColumns+`
			FROM space_messages WHERE `+where+` ORDER BY seq DESC LIMIT ?`,
			append(args, limit)...)
	}
	if err != nil {
		return nil, 0, err
	}
	defer rows.Close()
	msgs := make([]spaceMessage, 0, limit)
	for rows.Next() {
		var m spaceMessage
		if err := scanSpaceMessage(rows, &m); err != nil {
			return nil, 0, err
		}
		msgs = append(msgs, m)
	}
	if err := rows.Err(); err != nil {
		return nil, 0, err
	}
	// DESC 查询与 after 增量都需要按 seq 升序交给客户端。
	if before > 0 || (after == 0 && before == 0) {
		for i, j := 0, len(msgs)-1; i < j; i, j = i+1, j-1 {
			msgs[i], msgs[j] = msgs[j], msgs[i]
		}
	}
	if err := st.attachAll("", msgs); err != nil {
		return nil, 0, err
	}
	return msgs, latest, nil
}

// messageBySeq 按全局唯一序号读取一条消息(seq 跨账号唯一,无需 owner 过滤)。
func (st *spaceStore) messageBySeq(seq int64) (spaceMessage, error) {
	var m spaceMessage
	err := st.db.QueryRow(`SELECT `+spaceMessageColumns+`
		FROM space_messages WHERE seq = ?`, seq).
		Scan(&m.Seq, &m.Kind, &m.Text, &m.Sender, &m.ClientID,
			&m.DeviceID, &m.DeviceName, &m.Platform, &m.Created,
			&m.ReplyTo, &m.ReplySender, &m.ReplyText)
	if err != nil {
		return spaceMessage{}, err
	}
	msgs := []spaceMessage{m}
	if err := st.attachAll("", msgs); err != nil {
		return spaceMessage{}, err
	}
	m.Attachments = msgs[0].Attachments
	return m, nil
}

// scanSpaceMessage 按 spaceMessageColumns 的顺序读取一行消息。
func scanSpaceMessage(rows *sql.Rows, m *spaceMessage) error {
	return rows.Scan(&m.Seq, &m.Kind, &m.Text, &m.Sender, &m.ClientID,
		&m.DeviceID, &m.DeviceName, &m.Platform, &m.Created,
		&m.ReplyTo, &m.ReplySender, &m.ReplyText)
}

// latest 返回当前账号的最大消息序号。
func (st *spaceStore) latest(owner string) (int64, error) {
	var latest int64
	err := st.db.QueryRow(`SELECT COALESCE(MAX(seq), 0) FROM space_messages WHERE owner = ?`, owner).Scan(&latest)
	return latest, err
}

// search 在正文与附件名中查找消息(按 seq 倒序,最多 100 条)。
func (st *spaceStore) search(owner, q string, limit int) ([]spaceMessage, error) {
	q = strings.TrimSpace(q)
	if q == "" {
		return []spaceMessage{}, nil
	}
	if limit <= 0 || limit > 100 {
		limit = 100
	}
	pattern := "%" + likeEscape(q) + "%"
	rows, err := st.db.Query(`SELECT `+spaceMessageColumns+` FROM space_messages m
		WHERE m.owner = ? AND (m.body LIKE ? ESCAPE '\' OR EXISTS (
			SELECT 1 FROM space_attachments a
			WHERE a.owner = m.owner AND a.message_seq = m.seq AND a.name LIKE ? ESCAPE '\'))
		ORDER BY m.seq DESC LIMIT ?`, owner, pattern, pattern, limit)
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
	if err := st.attachAll(owner, msgs); err != nil {
		return nil, err
	}
	return msgs, nil
}

// attachAll 一次性把附件挂到消息列表上,避免逐条查询。
func (st *spaceStore) attachAll(_ string, msgs []spaceMessage) error {
	if len(msgs) == 0 {
		return nil
	}
	bySeq := make(map[int64]int, len(msgs))
	args := make([]any, 0, len(msgs))
	for i := range msgs {
		bySeq[msgs[i].Seq] = i
		args = append(args, msgs[i].Seq)
	}
	placeholders := strings.TrimSuffix(strings.Repeat("?,", len(msgs)), ",")
	rows, err := st.db.Query(`SELECT message_seq, id, name, size, mime, created
		FROM space_attachments WHERE message_seq IN (`+placeholders+`)
		ORDER BY created ASC, id ASC`, args...)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var seq int64
		var a spaceAttachment
		if err := rows.Scan(&seq, &a.ID, &a.Name, &a.Size, &a.Mime, &a.Created); err != nil {
			return err
		}
		st.stamp(&a)
		if i, ok := bySeq[seq]; ok {
			msgs[i].Attachments = append(msgs[i].Attachments, a)
		}
	}
	return rows.Err()
}

// attachment 按账号校验附件归属。
func (st *spaceStore) attachment(owner, id string) (spaceAttachment, error) {
	var a spaceAttachment
	err := st.db.QueryRow(`SELECT id, name, size, mime, created, vpath FROM space_attachments
		WHERE id = ? AND owner = ?`, id, owner).
		Scan(&a.ID, &a.Name, &a.Size, &a.Mime, &a.Created, &a.VPath)
	if err != nil {
		return spaceAttachment{}, err
	}
	st.stamp(&a)
	return a, nil
}

// delete 删除一条消息及其附件,返回需要从磁盘删除的附件 ID。
func (st *spaceStore) delete(owner string, seq int64) ([]string, error) {
	tx, err := st.db.Begin()
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()

	rows, err := tx.Query(`SELECT id FROM space_attachments
		WHERE owner = ? AND message_seq = ? AND vpath = ''`, owner, seq)
	if err != nil {
		return nil, err
	}
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return nil, err
		}
		ids = append(ids, id)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if _, err := tx.Exec(`DELETE FROM space_attachments WHERE owner = ? AND message_seq = ?`, owner, seq); err != nil {
		return nil, err
	}
	res, err := tx.Exec(`DELETE FROM space_messages WHERE owner = ? AND seq = ?`, owner, seq)
	if err != nil {
		return nil, err
	}
	n, err := res.RowsAffected()
	if err != nil {
		return nil, err
	}
	if n == 0 {
		return nil, sql.ErrNoRows
	}
	if err := tx.Commit(); err != nil {
		return nil, err
	}
	return ids, nil
}

// cleanupOrphans 删除超过 cutoff 仍未关联消息的附件记录,返回删除数量。
func (st *spaceStore) cleanupOrphans(cutoff time.Time) (int, error) {
	rows, err := st.db.Query(`SELECT id FROM space_attachments WHERE message_seq = 0 AND created < ?`,
		cutoff.Unix())
	if err != nil {
		return 0, err
	}
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return 0, err
		}
		ids = append(ids, id)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return 0, err
	}
	// 上传中断留下的 .part 按同一时限清理(与是否有孤立附件记录无关)。
	if entries, err := os.ReadDir(st.filesDir); err == nil {
		for _, e := range entries {
			if e.IsDir() || !strings.HasSuffix(e.Name(), ".part") {
				continue
			}
			if info, ierr := e.Info(); ierr == nil && info.ModTime().Before(cutoff) {
				_ = os.Remove(filepath.Join(st.filesDir, e.Name()))
			}
		}
	}
	if len(ids) == 0 {
		return 0, nil
	}
	if _, err := st.db.Exec(`DELETE FROM space_attachments WHERE message_seq = 0 AND created < ?`,
		cutoff.Unix()); err != nil {
		return 0, err
	}
	for _, id := range ids {
		_ = os.Remove(st.filePath(id))
	}
	return len(ids), nil
}

func (st *spaceStore) filePath(id string) string {
	return filepath.Join(st.filesDir, id+".bin")
}

func (s *Server) effectiveSpaceQuotaMB() int {
	if s.cfg.SpaceQuotaMB <= 0 {
		return defaultSpaceQuotaMB
	}
	return s.cfg.SpaceQuotaMB
}

func (s *Server) effectiveSpaceMaxFileMB() int {
	if s.cfg.SpaceMaxFileMB <= 0 {
		return defaultSpaceMaxFileMB
	}
	return s.cfg.SpaceMaxFileMB
}

func spaceMBToBytes(mb int) int64 {
	if mb > 1024*1024 {
		mb = 1024 * 1024
	}
	return int64(mb) << 20
}

func (s *Server) spaceQuotaBytes() int64 { return spaceMBToBytes(s.effectiveSpaceQuotaMB()) }
func (s *Server) spaceMaxFileBytes() int64 {
	return spaceMBToBytes(s.effectiveSpaceMaxFileMB())
}

// status 返回当前账号各会话的未读数与实际附件占用(包含尚未发送的孤立附件)。
// Unread 为各会话未读之和,UnreadByConv 键为会话 id(self 会话用 self:<owner>)。
func (st *spaceStore) status(owner, deviceID string, quotaBytes, maxFileBytes int64, retentionDays int) (spaceStatus, error) {
	out := spaceStatus{QuotaBytes: quotaBytes, MaxFileBytes: maxFileBytes, RetentionDays: retentionDays,
		UnreadByConv: map[string]int64{}}
	// 默认(self)会话沿用「按设备全局已读游标」。
	err := st.db.QueryRow(`SELECT read_seq FROM space_read_cursors WHERE owner = ? AND device_id = ?`,
		owner, deviceID).Scan(&out.ReadSeq)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return spaceStatus{}, err
	}
	var selfLatest, selfCount, selfUnread int64
	if err := st.db.QueryRow(`SELECT COALESCE(MAX(seq), 0), COUNT(*),
		COALESCE(SUM(CASE WHEN seq > ? THEN 1 ELSE 0 END), 0)
		FROM space_messages WHERE owner = ? AND conv_id = ''`, out.ReadSeq, owner).
		Scan(&selfLatest, &selfCount, &selfUnread); err != nil {
		return spaceStatus{}, err
	}
	latest := selfLatest
	out.MessageCount = selfCount
	out.Unread = selfUnread
	out.UnreadByConv[spaceSelfConvID(owner)] = selfUnread
	// 其他会话按 (owner, device, conv) 已读游标统计。
	type statusConv struct {
		id   string
		kind string
	}
	rows, err := st.db.Query(`SELECT c.id, c.kind FROM space_conversations c
		JOIN space_members m ON m.conv_id = c.id
		WHERE m.member = ? OR m.member LIKE ? ESCAPE '\'`, owner, spaceDeviceLikePattern(owner))
	if err != nil {
		return spaceStatus{}, err
	}
	var convs []statusConv
	for rows.Next() {
		var c statusConv
		if err := rows.Scan(&c.id, &c.kind); err != nil {
			rows.Close()
			return spaceStatus{}, err
		}
		convs = append(convs, c)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return spaceStatus{}, err
	}
	for _, c := range convs {
		convID := c.id
		// 设备会话只统计当前设备可访问的(非成员设备不显示未读)。
		where := "conv_id = ?"
		wargs := []any{convID}
		if devIDs, scoped, derr := st.convDeviceScope(convID, owner); derr != nil {
			return spaceStatus{}, derr
		} else if scoped {
			if ok, merr := st.convMemberDevice(convID, owner, deviceID); merr != nil {
				return spaceStatus{}, merr
			} else if !ok {
				continue
			}
			clause, dargs := spaceDeviceIn("device_id", devIDs)
			where += clause
			wargs = append(wargs, dargs...)
		}
		var convRead int64
		if err := st.db.QueryRow(`SELECT read_seq FROM space_conv_read
			WHERE owner = ? AND device_id = ? AND conv_id = ?`,
			owner, deviceID, convID).Scan(&convRead); err != nil && !errors.Is(err, sql.ErrNoRows) {
			return spaceStatus{}, err
		}
		var cLatest, cCount, cUnread int64
		if err := st.db.QueryRow(`SELECT COALESCE(MAX(seq), 0), COUNT(*),
			COALESCE(SUM(CASE WHEN seq > ? THEN 1 ELSE 0 END), 0)
			FROM space_messages WHERE `+where, append([]any{convRead}, wargs...)...).
			Scan(&cLatest, &cCount, &cUnread); err != nil {
			return spaceStatus{}, err
		}
		out.UnreadByConv[convID] = cUnread
		out.Unread += cUnread
		out.MessageCount += cCount
		if cLatest > latest {
			latest = cLatest
		}
	}
	out.Latest = latest
	if err := st.db.QueryRow(`SELECT COALESCE(SUM(size), 0) FROM space_attachments
		WHERE owner = ? AND vpath = ''`, owner).
		Scan(&out.AttachmentBytes); err != nil {
		return spaceStatus{}, err
	}
	return out, nil
}

// markRead 单调推进游标,并把客户端序号钳制到当前 latest,避免错误的大序号藏掉未来消息。
func (st *spaceStore) markRead(owner, deviceID string, seq int64) error {
	if deviceID == "" {
		return errors.New("设备标识为空")
	}
	tx, err := st.db.Begin()
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	var latest int64
	if err := tx.QueryRow(`SELECT COALESCE(MAX(seq), 0) FROM space_messages WHERE owner = ?`, owner).
		Scan(&latest); err != nil {
		return err
	}
	if seq < 0 {
		seq = 0
	}
	if seq > latest {
		seq = latest
	}
	if _, err := tx.Exec(`INSERT INTO space_read_cursors(owner, device_id, read_seq, updated)
		VALUES(?, ?, ?, ?)
		ON CONFLICT(owner, device_id) DO UPDATE SET
			read_seq = MAX(space_read_cursors.read_seq, excluded.read_seq),
			updated = excluded.updated`, owner, deviceID, seq, time.Now().Unix()); err != nil {
		return err
	}
	return tx.Commit()
}

// spaceUploadBudget 返回一个新上传或续传会话最多可以占用的总字节数。
// 调用方必须持有 st.uploadMu;其他在途上传按声明大小预留,未知大小按已接收量计。
func (s *Server) spaceUploadBudget(st *spaceStore, owner, excludeID string) (int64, error) {
	quota := s.spaceQuotaBytes()
	var used int64
	if err := st.db.QueryRow(`SELECT COALESCE(SUM(size), 0) FROM space_attachments
		WHERE owner = ? AND vpath = ''`, owner).
		Scan(&used); err != nil {
		return 0, err
	}
	if used < 0 {
		return 0, errors.New("对话空间占用统计异常")
	}
	if used >= quota {
		return 0, nil
	}
	remaining := quota - used
	s.uploads.mu.RLock()
	defer s.uploads.mu.RUnlock()
	for _, other := range s.uploads.sessions {
		if !other.Space || other.Owner != owner || other.ID == excludeID {
			continue
		}
		reserved := other.Received
		if other.Size > 0 {
			reserved = other.Size
		}
		if reserved < 0 {
			return 0, errors.New("对话空间上传大小异常")
		}
		if reserved >= remaining {
			remaining = 0
			break
		}
		remaining -= reserved
	}
	if maxFile := s.spaceMaxFileBytes(); remaining > maxFile {
		remaining = maxFile
	}
	return remaining, nil
}

// cleanup 在事务中删除消息与附件记录;调用方在提交成功后再删除磁盘文件。
// owner 为空仅用于后台按保留期清理所有账号;all=true 时必须指定账号。
func (st *spaceStore) cleanup(owner string, cutoff time.Time, all bool) (int64, []spaceAttachment, error) {
	if all && owner == "" {
		return 0, nil, errors.New("拒绝清理所有账号的对话空间")
	}
	filter := "created < ?"
	args := []any{cutoff.Unix()}
	if all {
		filter = "owner = ?"
		args = []any{owner}
	} else if owner != "" {
		filter = "owner = ? AND created < ?"
		args = []any{owner, cutoff.Unix()}
	}

	tx, err := st.db.Begin()
	if err != nil {
		return 0, nil, err
	}
	defer func() { _ = tx.Rollback() }()
	var messageCount int64
	if err := tx.QueryRow(`SELECT COUNT(*) FROM space_messages WHERE `+filter, args...).
		Scan(&messageCount); err != nil {
		return 0, nil, err
	}
	attFilter := "message_seq IN (SELECT seq FROM space_messages WHERE " + filter + ")"
	attArgs := append([]any(nil), args...)
	if all {
		attFilter = "owner = ?" // 同时清掉上传后尚未关联消息的附件
		attArgs = []any{owner}
	}
	rows, err := tx.Query(`SELECT id, size, vpath FROM space_attachments WHERE `+attFilter, attArgs...)
	if err != nil {
		return 0, nil, err
	}
	var atts []spaceAttachment
	for rows.Next() {
		var a spaceAttachment
		if err := rows.Scan(&a.ID, &a.Size, &a.VPath); err != nil {
			rows.Close()
			return 0, nil, err
		}
		atts = append(atts, a)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return 0, nil, err
	}
	if _, err := tx.Exec(`DELETE FROM space_attachments WHERE `+attFilter, attArgs...); err != nil {
		return 0, nil, err
	}
	if _, err := tx.Exec(`DELETE FROM space_messages WHERE `+filter, args...); err != nil {
		return 0, nil, err
	}
	if err := tx.Commit(); err != nil {
		return 0, nil, err
	}
	return messageCount, atts, nil
}

func (st *spaceStore) removeAttachmentFiles(atts []spaceAttachment) int64 {
	var freed int64
	for _, a := range atts {
		if a.VPath != "" {
			continue // 存储库链接不占空间,删除消息不能删源文件
		}
		if err := os.Remove(st.filePath(a.ID)); err == nil {
			freed += a.Size
		}
	}
	return freed
}

// ---- handlers ----

func (s *Server) currentSpaceStatus(st *spaceStore, r *http.Request) (spaceStatus, error) {
	owner := spaceOwner(r)
	return st.status(owner, spaceDeviceOf(r).ID, s.spaceQuotaBytes(), s.spaceMaxFileBytes(), s.cfg.SpaceRetentionDays)
}

// handleSpaceStatus GET /api/space/status — 未读角标、占用与当前策略。
func (s *Server) handleSpaceStatus(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	status, err := s.currentSpaceStatus(sp, r)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取对话空间状态失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, status)
}

// handleSpaceRead POST /api/space/read {seq} — 单调推进本机已读游标。
func (s *Server) handleSpaceRead(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Conv string `json:"conv"`
		Seq  int64  `json:"seq"`
	}
	if err := readJSON(r, &req); err != nil || req.Seq < 0 {
		writeErr(w, http.StatusBadRequest, "已读序号无效")
		return
	}
	owner := spaceOwner(r)
	conv := strings.TrimSpace(req.Conv)
	if ok, err := sp.convMemberDevice(conv, owner, spaceDeviceOf(r).ID); err != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+err.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	if err := sp.markReadConv(conv, owner, spaceDeviceOf(r).ID, req.Seq); err != nil {
		writeErr(w, http.StatusInternalServerError, "保存已读状态失败: "+err.Error())
		return
	}
	status, err := s.currentSpaceStatus(sp, r)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取未读状态失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, status)
}

// handleSpaceCleanup POST /api/space/cleanup {all:true};all=false 时按保留期清理。
func (s *Server) handleSpaceCleanup(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		All bool `json:"all"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	if !req.All && s.cfg.SpaceRetentionDays <= 0 {
		writeErr(w, http.StatusBadRequest, "尚未设置对话保留期")
		return
	}
	cutoff := time.Now().AddDate(0, 0, -s.cfg.SpaceRetentionDays)
	messages, atts, err := sp.cleanup(spaceOwner(r), cutoff, req.All)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "清理对话空间失败: "+err.Error())
		return
	}
	freed := sp.removeAttachmentFiles(atts)
	status, err := s.currentSpaceStatus(sp, r)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取清理后状态失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok": true, "deletedMessages": messages, "deletedAttachments": len(atts),
		"freedBytes": freed, "status": status,
	})
}

// handleSpaceMessages GET /api/space/messages?after=&before=&limit=
func (s *Server) handleSpaceMessages(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	limit := spaceDefaultPage
	if v, err := strconv.Atoi(r.URL.Query().Get("limit")); err == nil && v > 0 {
		limit = v
	}
	after, _ := strconv.ParseInt(r.URL.Query().Get("after"), 10, 64)
	before, _ := strconv.ParseInt(r.URL.Query().Get("before"), 10, 64)
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID
	conv := strings.TrimSpace(r.URL.Query().Get("conv"))
	if ok, cerr := sp.convMemberDevice(conv, owner, deviceID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	query := strings.TrimSpace(r.URL.Query().Get("q"))
	if query != "" {
		msgs, serr := sp.searchConv(conv, owner, deviceID, query, limit)
		if serr != nil {
			writeErr(w, http.StatusInternalServerError, "搜索消息失败: "+serr.Error())
			return
		}
		latest, _ := sp.convLatest(conv, owner, deviceID)
		s.applySpaceAliases(msgs)
		writeJSON(w, http.StatusOK, map[string]any{
			"messages":   msgs,
			"latest":     latest,
			"query":      query,
			"total":      len(msgs),
			"serverTime": time.Now().Unix(),
		})
		return
	}
	msgs, latest, err := sp.listConv(conv, owner, deviceID, after, before, limit)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败: "+err.Error())
		return
	}
	s.applySpaceAliases(msgs)
	writeJSON(w, http.StatusOK, map[string]any{
		"messages":   msgs,
		"latest":     latest,
		"serverTime": time.Now().Unix(),
	})
}

// handleSpaceSend POST /api/space/messages {text, clientId, attachments:[id]}
func (s *Server) handleSpaceSend(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Conv        string   `json:"conv"`
		Text        string   `json:"text"`
		ClientID    string   `json:"clientId"`
		Attachments []string `json:"attachments"`
		ReplyTo     int64    `json:"replyTo"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	text := strings.TrimSpace(req.Text)
	if utf8.RuneCountInString(text) > spaceMaxTextRunes {
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("文字消息不能超过 %d 字", spaceMaxTextRunes))
		return
	}
	if text == "" && len(req.Attachments) == 0 {
		writeErr(w, http.StatusBadRequest, "消息不能为空")
		return
	}
	if len(req.Attachments) > spaceMaxAttachments {
		writeErr(w, http.StatusBadRequest, "单条消息附件过多")
		return
	}
	if len(req.ClientID) > 128 {
		writeErr(w, http.StatusBadRequest, "clientId 过长")
		return
	}
	owner := spaceOwner(r)
	conv := strings.TrimSpace(req.Conv)
	if ok, cerr := sp.convMemberDevice(conv, owner, spaceDeviceOf(r).ID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	if ok, retry := sp.sendLimiter.allow(owner, time.Now()); !ok {
		writeJSON(w, http.StatusTooManyRequests, map[string]any{"error": "发送过于频繁", "retryAfter": retry})
		return
	}
	msg, err := sp.sendConv(spaceNormConvID(conv, owner), owner, text, currentUserName(r),
		strings.TrimSpace(req.ClientID), req.Attachments, spaceDeviceOf(r), req.ReplyTo)
	if errors.Is(err, errSpaceAttachmentBusy) || errors.Is(err, errSpaceReplyMissing) {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "发送失败: "+err.Error())
		return
	}
	s.publishSpaceConvEvent(sp, conv, owner, "message", msg.Seq)
	out := []spaceMessage{msg}
	s.applySpaceAliases(out)
	writeJSON(w, http.StatusOK, out[0])
}

// handleSpaceDelete POST /api/space/messages/delete
//   - 兼容旧请求 {seq:N}(按账号归属删除,不校验会话);
//   - 批量请求 {seqs:[..], conv:".."}(conv 可为空串,表示 self 会话):
//     逐条校验 owner + 会话成员后删除,返回 {ok:true, deleted:[seq]}。
func (s *Server) handleSpaceDelete(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Seq  int64   `json:"seq"`
		Seqs []int64 `json:"seqs"`
		Conv string  `json:"conv"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID

	batch := len(req.Seqs) > 0
	if !batch && req.Seq <= 0 {
		writeErr(w, http.StatusBadRequest, "消息序号无效")
		return
	}

	// 旧单条协议:仅校验 owner(保持既有行为)。
	if !batch && strings.TrimSpace(req.Conv) == "" {
		ids, err := sp.delete(owner, req.Seq)
		if errors.Is(err, sql.ErrNoRows) {
			writeErr(w, http.StatusNotFound, "消息不存在")
			return
		}
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "删除失败: "+err.Error())
			return
		}
		for _, id := range ids {
			_ = os.Remove(sp.filePath(id))
		}
		s.publishSpaceEvent(owner, "delete", req.Seq)
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
		return
	}

	// 批量 / 带会话的单条:校验会话成员与每条消息归属。
	conv := strings.TrimSpace(req.Conv)
	if ok, cerr := sp.convMemberDevice(conv, owner, deviceID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	cid := spaceNormConvID(conv, owner)
	devIDs, scoped, derr := sp.convDeviceScope(conv, owner)
	if derr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+derr.Error())
		return
	}
	devSet := make(map[string]bool, len(devIDs))
	for _, d := range devIDs {
		devSet[d] = true
	}

	seqs := req.Seqs
	if !batch {
		seqs = []int64{req.Seq}
	}
	seen := map[int64]bool{}
	deleted := make([]int64, 0, len(seqs))
	for _, seq := range seqs {
		if seq <= 0 || seen[seq] {
			continue
		}
		seen[seq] = true
		var c, o, did string
		err := sp.db.QueryRow(`SELECT conv_id, owner, device_id FROM space_messages WHERE seq = ?`, seq).
			Scan(&c, &o, &did)
		if errors.Is(err, sql.ErrNoRows) {
			writeErr(w, http.StatusNotFound, "消息不存在")
			return
		}
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "读取消息失败: "+err.Error())
			return
		}
		if o != owner {
			writeErr(w, http.StatusForbidden, "无权删除该消息")
			return
		}
		if c != cid {
			writeErr(w, http.StatusBadRequest, "消息不属于该会话")
			return
		}
		if scoped && !devSet[did] {
			writeErr(w, http.StatusForbidden, "无权删除该消息")
			return
		}
		ids, derr := sp.delete(owner, seq)
		if derr != nil {
			writeErr(w, http.StatusInternalServerError, "删除失败: "+derr.Error())
			return
		}
		for _, id := range ids {
			_ = os.Remove(sp.filePath(id))
		}
		deleted = append(deleted, seq)
	}
	if batch {
		for _, seq := range deleted {
			s.publishSpaceConvEvent(sp, conv, owner, "delete", seq)
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "deleted": deleted})
		return
	}
	s.publishSpaceConvEvent(sp, conv, owner, "delete", deleted[0])
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "deleted": deleted})
}

// messageAttachmentsFull 读取某条消息的全部附件(含 vpath,用于转发/打包)。
func (st *spaceStore) messageAttachmentsFull(owner string, seq int64) ([]spaceAttachment, error) {
	rows, err := st.db.Query(`SELECT id, name, size, mime, created, vpath FROM space_attachments
		WHERE owner = ? AND message_seq = ? ORDER BY created ASC, id ASC`, owner, seq)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []spaceAttachment
	for rows.Next() {
		var a spaceAttachment
		if err := rows.Scan(&a.ID, &a.Name, &a.Size, &a.Mime, &a.Created, &a.VPath); err != nil {
			return nil, err
		}
		st.stamp(&a)
		out = append(out, a)
	}
	return out, rows.Err()
}

// copyFileBytes 把 src 的字节复制到 dst(新建);失败时清理半成品。
func copyFileBytes(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		_ = out.Close()
		_ = os.Remove(dst)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(dst)
		return err
	}
	return nil
}

// forwardMessages 把 fromConv 中属于 owner 的若干条消息转发到 toConv:
// 每条消息在目标会话新建一条(body 原样、sender=当前账号、device=当前设备、reply_* 置空),
// 附件复制字节并在新路径建新行,计入 owner 配额;任一步失败清理已复制的文件与行。
func (s *Server) forwardMessages(sp *spaceStore, owner, deviceID, fromConv, toConv string, seqs []int64, dev spaceDevice, sender string) ([]spaceMessage, error) {
	fromCID := spaceNormConvID(fromConv, owner)
	toCID := spaceNormConvID(toConv, owner)

	type fwdSrc struct {
		m    spaceMessage
		atts []spaceAttachment
	}
	var srcs []fwdSrc
	for _, seq := range seqs {
		if seq <= 0 {
			continue
		}
		var m spaceMessage
		if err := sp.db.QueryRow(`SELECT `+spaceMessageColumns+` FROM space_messages WHERE seq = ?`, seq).
			Scan(&m.Seq, &m.Kind, &m.Text, &m.Sender, &m.ClientID, &m.DeviceID, &m.DeviceName,
				&m.Platform, &m.Created, &m.ReplyTo, &m.ReplySender, &m.ReplyText); err != nil {
			if errors.Is(err, sql.ErrNoRows) {
				return nil, errSpaceForwardMissing
			}
			return nil, err
		}
		var conv, ownr string
		if err := sp.db.QueryRow(`SELECT conv_id, owner FROM space_messages WHERE seq = ?`, seq).
			Scan(&conv, &ownr); err != nil {
			return nil, err
		}
		if ownr != owner {
			return nil, errSpaceConvForbidden
		}
		if conv != fromCID {
			return nil, errSpaceForwardNotInConv
		}
		atts, err := sp.messageAttachmentsFull(owner, seq)
		if err != nil {
			return nil, err
		}
		srcs = append(srcs, fwdSrc{m: m, atts: atts})
	}
	if len(srcs) == 0 {
		return nil, errSpaceForwardMissing
	}

	// 配额校验:统计需要复制的真实文件字节数(vpath 链接不复制、不占配额)。
	sp.uploadMu.Lock()
	defer sp.uploadMu.Unlock()
	budget, err := s.spaceUploadBudget(sp, owner, "")
	if err != nil {
		return nil, err
	}
	var need int64
	for _, src := range srcs {
		for _, a := range src.atts {
			if a.VPath == "" {
				need += a.Size
			}
		}
	}
	if need > budget {
		return nil, errSpaceQuota
	}

	created := time.Now().Unix()
	// 先把附件字节复制到新的随机 ID 路径;任何失败都清理已复制文件。
	var madeFiles []string
	cleanupFiles := func() {
		for _, p := range madeFiles {
			_ = os.Remove(p)
		}
	}
	prepared := make([][]spaceAttachment, len(srcs))
	for i, src := range srcs {
		rowAtts := make([]spaceAttachment, 0, len(src.atts))
		for _, a := range src.atts {
			na := spaceAttachment{ID: randHex(16), Name: a.Name, Size: a.Size, Mime: a.Mime, Created: created, VPath: a.VPath}
			if a.VPath == "" {
				dst := sp.filePath(na.ID)
				if err := copyFileBytes(sp.filePath(a.ID), dst); err != nil {
					cleanupFiles()
					return nil, err
				}
				madeFiles = append(madeFiles, dst)
			}
			sp.stamp(&na)
			rowAtts = append(rowAtts, na)
		}
		prepared[i] = rowAtts
	}

	tx, err := sp.db.Begin()
	if err != nil {
		cleanupFiles()
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()
	out := make([]spaceMessage, 0, len(srcs))
	for i, src := range srcs {
		rowAtts := prepared[i]
		kind := "text"
		if len(rowAtts) > 0 {
			kind = "file"
			if len(rowAtts) == 1 && strings.HasPrefix(strings.ToLower(rowAtts[0].Mime), "image/") {
				kind = "image"
			}
		}
		res, err := tx.Exec(`INSERT INTO space_messages
			(conv_id, owner, kind, body, sender, client_id, device_id, device_name, platform, created, reply_to, reply_sender, reply_text)
			VALUES(?, ?, ?, ?, ?, '', ?, ?, ?, ?, 0, '', '')`,
			toCID, owner, kind, src.m.Text, sender, dev.ID, dev.Name, dev.Platform, created)
		if err != nil {
			cleanupFiles()
			return nil, err
		}
		seq, err := res.LastInsertId()
		if err != nil {
			cleanupFiles()
			return nil, err
		}
		for _, na := range rowAtts {
			pathBase := ""
			if na.VPath == "" {
				pathBase = na.ID + ".bin"
			}
			if _, err := tx.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, vpath, created)
				VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)`,
				na.ID, owner, seq, na.Name, na.Size, na.Mime, pathBase, na.VPath, created); err != nil {
				cleanupFiles()
				return nil, err
			}
		}
		out = append(out, spaceMessage{
			Seq: seq, Kind: kind, Text: src.m.Text, Sender: sender,
			DeviceID: dev.ID, DeviceName: dev.Name, Platform: dev.Platform,
			Created: created, Attachments: rowAtts,
		})
	}
	if err := tx.Commit(); err != nil {
		cleanupFiles()
		return nil, err
	}
	return out, nil
}

// handleSpaceForward POST /api/space/messages/forward {fromConv, seqs:[int64], toConv}
func (s *Server) handleSpaceForward(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		FromConv string  `json:"fromConv"`
		ToConv   string  `json:"toConv"`
		Seqs     []int64 `json:"seqs"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	// 注意:toConv 允许为空串——Web 端 self 会话以省略/空串表示,空串即 self 会话。
	if len(req.Seqs) == 0 {
		writeErr(w, http.StatusBadRequest, "缺少待转发的消息序号")
		return
	}
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID
	for _, cv := range []string{req.FromConv, req.ToConv} {
		if ok, cerr := sp.convMemberDevice(cv, owner, deviceID); cerr != nil {
			writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
			return
		} else if !ok {
			writeErr(w, http.StatusForbidden, "无权访问该会话")
			return
		}
	}
	msgs, err := s.forwardMessages(sp, owner, deviceID, req.FromConv, req.ToConv, req.Seqs, spaceDeviceOf(r), currentUserName(r))
	if err != nil {
		switch {
		case errors.Is(err, errSpaceForwardMissing):
			writeErr(w, http.StatusNotFound, err.Error())
		case errors.Is(err, errSpaceForwardNotInConv):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, errSpaceConvForbidden):
			writeErr(w, http.StatusForbidden, "只能转发自己的消息")
		case errors.Is(err, errSpaceQuota):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "转发失败: "+err.Error())
		}
		return
	}
	for _, m := range msgs {
		s.publishSpaceConvEvent(sp, req.ToConv, owner, "message", m.Seq)
	}
	s.applySpaceAliases(msgs)
	writeJSON(w, http.StatusOK, map[string]any{"messages": msgs})
}

// zipEntryName 为压缩包内的条目做重名去重:原名重复时依次加 (1)/(2)…,保留扩展名。
func zipEntryName(base string, n int) string {
	if n <= 0 {
		return base
	}
	ext := filepath.Ext(base)
	stem := strings.TrimSuffix(base, ext)
	return fmt.Sprintf("%s (%d)%s", stem, n, ext)
}

// zipSafeName 把会话 id 变成可放入文件名的安全串。
func zipSafeName(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return "self"
	}
	var b strings.Builder
	for _, r := range s {
		switch {
		case r >= 'a' && r <= 'z', r >= 'A' && r <= 'Z', r >= '0' && r <= '9', r == '-', r == '_':
			b.WriteRune(r)
		default:
			b.WriteByte('_')
		}
	}
	return b.String()
}

// handleSpaceAttachmentsZip POST /api/space/attachments/zip {conv, seqs:[]}
// 按 seqs 顺序收集会话消息里的附件,直接流式返回 application/zip(不落盘)。
func (s *Server) handleSpaceAttachmentsZip(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Conv string  `json:"conv"`
		Seqs []int64 `json:"seqs"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	if len(req.Seqs) == 0 {
		writeErr(w, http.StatusBadRequest, "缺少待打包的消息序号")
		return
	}
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID
	conv := strings.TrimSpace(req.Conv)
	if ok, cerr := sp.convMemberDevice(conv, owner, deviceID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	cid := spaceNormConvID(conv, owner)

	var entries []spaceAttachment
	for _, seq := range req.Seqs {
		var c, o string
		err := sp.db.QueryRow(`SELECT conv_id, owner FROM space_messages WHERE seq = ?`, seq).Scan(&c, &o)
		if errors.Is(err, sql.ErrNoRows) {
			continue
		}
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "读取消息失败: "+err.Error())
			return
		}
		if o != owner || c != cid {
			continue // 只打包本会话、本人消息的附件
		}
		atts, err := sp.messageAttachmentsFull(owner, seq)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "读取附件失败: "+err.Error())
			return
		}
		entries = append(entries, atts...)
	}
	if len(entries) == 0 {
		http.Error(w, "没有可打包的附件", http.StatusNotFound)
		return
	}

	ts := time.Now().Unix()
	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", fmt.Sprintf("attachment; filename=%q", fmt.Sprintf("space-%s-%d.zip", zipSafeName(conv), ts)))
	w.WriteHeader(http.StatusOK)
	zw := zip.NewWriter(w)
	flush := func() {
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
	}
	used := map[string]int{}
	for _, a := range entries {
		base := a.Name
		if base == "" {
			base = a.ID
		}
		name := zipEntryName(base, used[base])
		used[base]++
		f, mod, err := s.openSpaceAttachment(sp, a)
		if err != nil {
			// 头已发出,无法再回写 JSON;截断压缩包由客户端感知。
			_ = zw.Close()
			return
		}
		fh := &zip.FileHeader{Name: name, Method: zip.Deflate}
		if !mod.IsZero() {
			fh.Modified = mod
		} else {
			fh.Modified = time.Unix(a.Created, 0)
		}
		aw, err := zw.CreateHeader(fh)
		if err == nil {
			_, err = io.Copy(aw, f)
		}
		_ = f.Close()
		if err != nil {
			_ = zw.Close()
			return
		}
		flush() // 边写边 flush,大文件包不必全部缓冲
	}
	_ = zw.Close()
}

// handleSpaceShare POST /api/space/share {vpath} 把存储库文件作为链接分享到对话空间。
func (s *Server) handleSpaceShare(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		VPath    string `json:"vpath"`
		ClientID string `json:"clientId"`
	}
	if err := readJSON(r, &req); err != nil || strings.TrimSpace(req.VPath) == "" {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	lib, abs, err := s.cfg.Resolve(strings.TrimSpace(req.VPath))
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	// 与读取接口一致:保险箱 / 回收站 / 排除目录里的文件都不能作为链接分享。
	if s.inVault(abs) || s.inTrash(abs) || s.excluded(lib, abs) {
		writeErr(w, http.StatusForbidden, "该位置的文件不能分享到对话空间")
		return
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, http.StatusNotFound, "文件不存在")
		return
	}
	if info.Size() > s.spaceMaxFileBytes() {
		writeErr(w, http.StatusRequestEntityTooLarge, "文件超过对话空间单文件上限")
		return
	}
	mimeType := mime.TypeByExtension(filepath.Ext(abs))
	if mimeType == "" {
		mimeType = "application/octet-stream"
	}
	owner := spaceOwner(r)
	msg, err := sp.shareFile(owner, req.VPath, filepath.Base(abs), info.Size(), mimeType,
		currentUserName(r), strings.TrimSpace(req.ClientID), spaceDeviceOf(r))
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "分享失败: "+err.Error())
		return
	}
	s.publishSpaceEvent(owner, "message", msg.Seq)
	out := []spaceMessage{msg}
	s.applySpaceAliases(out)
	writeJSON(w, http.StatusOK, out[0])
}

// handleSpaceAttachment GET /api/space/attachment?id=&dl=1
func (s *Server) handleSpaceAttachment(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	q := r.URL.Query()
	id := strings.TrimSpace(q.Get("id"))
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少附件标识")
		return
	}
	var att spaceAttachment
	var err error
	if q.Get("sig") != "" || q.Get("exp") != "" {
		// 新协议:签名 URL,任何人凭有效签名可下载(同一会话成员共享),过期/篡改一律拒绝。
		exp, _ := strconv.ParseInt(q.Get("exp"), 10, 64)
		if exp <= 0 || !sp.verifyAttachment(id, exp, q.Get("sig")) {
			writeErr(w, http.StatusForbidden, "附件链接无效")
			return
		}
		if exp < time.Now().Unix() {
			writeErr(w, http.StatusForbidden, "附件链接已过期")
			return
		}
		att, err = sp.attachmentByID(id)
	} else {
		// 旧客户端/直连兼容:无签名时按当前账号归属校验。
		att, err = sp.attachment(owner, id)
	}
	if errors.Is(err, sql.ErrNoRows) {
		writeErr(w, http.StatusNotFound, "附件不存在")
		return
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取附件失败: "+err.Error())
		return
	}
	sp.recordDownload(att.ID, owner, clientIP(r), r.UserAgent())
	f, modTime, err := s.openSpaceAttachment(sp, att)
	if err != nil {
		writeErr(w, http.StatusNotFound, "附件文件不存在")
		return
	}
	defer f.Close()
	if ct := strings.TrimSpace(att.Mime); ct != "" {
		w.Header().Set("Content-Type", ct)
	}
	disp := "inline"
	if r.URL.Query().Get("dl") == "1" || !isInlineMime(att.Mime) {
		disp = "attachment"
	}
	if cd := mime.FormatMediaType(disp, map[string]string{"filename": att.Name}); cd != "" {
		w.Header().Set("Content-Disposition", cd)
	}
	// 附件按随机 ID 不可变,允许客户端缓存,减少重复下载。
	w.Header().Set("Cache-Control", "private, max-age=86400")
	http.ServeContent(w, r, att.Name, modTime, f)
}

// spaceAttachmentAbsPath 返回附件源文件的绝对路径(存储库链接解析 vpath,普通附件读 space/files)。
func (s *Server) spaceAttachmentAbsPath(st *spaceStore, att spaceAttachment) (string, error) {
	if att.VPath != "" {
		_, abs, err := s.cfg.Resolve(att.VPath)
		return abs, err
	}
	return st.filePath(att.ID), nil
}

// spaceThumbKind 判断附件能否生成缩略图:图片缩放、视频取首帧;PDF/文档/其他一律不支持(前端回落到类型图标)。
func spaceThumbKind(name, mime string) bool {
	ext := fileExt(name)
	if isImageExt(ext) || isVideoExt(ext) {
		return true
	}
	m := strings.ToLower(strings.TrimSpace(mime))
	return strings.HasPrefix(m, "image/") || strings.HasPrefix(m, "video/")
}

// handleSpaceAttachmentThumb GET /api/space/attachment/thumb?id=&exp=&sig=&w=320
// 为对话里的非图片附件(视频首帧 / 图片)按需生成并缓存缩略图,缓存键 <id>-<w>.jpg,
// 同 key 并发经 generateThumbOnce 单飞去重。仅接受有效签名(过期/篡改/未签名一律 403),
// PDF / 文档 / 其他类型返回 404 让前端用类型图标。缩略图不写下载审计。
func (s *Server) handleSpaceAttachmentThumb(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	q := r.URL.Query()
	id := strings.TrimSpace(q.Get("id"))
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少附件标识")
		return
	}
	// 缩略图只走签名 URL:未签名/签名不符/已过期都拒绝。
	exp, _ := strconv.ParseInt(q.Get("exp"), 10, 64)
	if q.Get("sig") == "" || exp <= 0 || !sp.verifyAttachment(id, exp, q.Get("sig")) {
		writeErr(w, http.StatusForbidden, "缩略图链接无效")
		return
	}
	if exp < time.Now().Unix() {
		writeErr(w, http.StatusForbidden, "缩略图链接已过期")
		return
	}
	att, err := sp.attachmentByID(id)
	if errors.Is(err, sql.ErrNoRows) {
		writeErr(w, http.StatusNotFound, "附件不存在")
		return
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取附件失败: "+err.Error())
		return
	}
	if !spaceThumbKind(att.Name, att.Mime) {
		writeErr(w, http.StatusNotFound, "该类型没有缩略图")
		return
	}
	width := spaceThumbWidth
	if n, perr := strconv.Atoi(q.Get("w")); perr == nil && n >= 64 && n <= 1024 {
		width = n
	}
	abs, err := s.spaceAttachmentAbsPath(sp, att)
	if err != nil {
		writeErr(w, http.StatusNotFound, "附件文件不存在")
		return
	}
	dir := filepath.Join(s.cfg.DataDir, "space", "thumbs")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		writeErr(w, http.StatusInternalServerError, "缩略图缓存不可用: "+err.Error())
		return
	}
	out := filepath.Join(dir, att.ID+"-"+strconv.Itoa(width)+".jpg")
	var modNano int64
	if info, serr := os.Stat(abs); serr == nil {
		modNano = info.ModTime().UnixNano()
	}
	// 同一缓存键并发只生成一次;已存在则直接复用。
	if err := generateThumbOnce("space-thumb:"+out, func() error {
		if st, serr := os.Stat(out); serr == nil && st.Size() > 0 {
			return nil
		}
		return generateThumbFile(findFFmpeg(), abs, out, filepath.Ext(att.Name), width, modNano)
	}); err != nil {
		writeErr(w, http.StatusNotFound, "缩略图生成失败")
		return
	}
	f, err := os.Open(out)
	if err != nil {
		writeErr(w, http.StatusNotFound, "缩略图文件不存在")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取缩略图失败: "+err.Error())
		return
	}
	serveThumbFile(w, r, att.Name+".jpg", `"`+att.ID+"-"+strconv.Itoa(width)+`"`, info.ModTime(), f)
}

func isInlineMime(m string) bool {
	m = strings.ToLower(strings.TrimSpace(m))
	return strings.HasPrefix(m, "image/") || strings.HasPrefix(m, "video/") ||
		strings.HasPrefix(m, "audio/") || strings.HasPrefix(m, "text/") ||
		m == "application/pdf"
}

// handleSpaceAttachmentSave POST /api/space/attachments/save {id, vpath}
// 把对话附件显式复制到用户指定的普通存储库目录。
func (s *Server) handleSpaceAttachmentSave(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		ID    string `json:"id"`
		VPath string `json:"vpath"`
	}
	if err := readJSON(r, &req); err != nil || strings.TrimSpace(req.ID) == "" {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	att, err := sp.attachment(spaceOwner(r), req.ID)
	if errors.Is(err, sql.ErrNoRows) {
		writeErr(w, http.StatusNotFound, "附件不存在")
		return
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取附件失败: "+err.Error())
		return
	}
	lib, dirAbs, err := s.cfg.Resolve(req.VPath)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if s.inVault(dirAbs) {
		writeErr(w, http.StatusForbidden, "请通过「隐私保险箱」保存")
		return
	}
	if lib.ReadOnly {
		writeErr(w, http.StatusForbidden, errReadOnly.Error())
		return
	}
	if info, statErr := os.Stat(dirAbs); statErr != nil || !info.IsDir() {
		writeErr(w, http.StatusNotFound, "目标目录不存在")
		return
	}
	src, _, err := s.openSpaceAttachment(sp, att)
	if err != nil {
		writeErr(w, http.StatusNotFound, "附件文件不存在")
		return
	}
	defer src.Close()
	name := att.Name
	if !SafeName(name) {
		name = "附件"
	}
	dest := filepath.Join(dirAbs, uniqueName(dirAbs, name))
	out, err := os.OpenFile(dest, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o644)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "保存失败: "+err.Error())
		return
	}
	if _, err := io.Copy(out, src); err != nil {
		_ = out.Close()
		_ = os.Remove(dest)
		writeErr(w, http.StatusInternalServerError, "保存失败: "+err.Error())
		return
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(dest)
		writeErr(w, http.StatusInternalServerError, "保存失败: "+err.Error())
		return
	}
	vpath := VirtualPath(lib, dest)
	s.indexUpdate(IndexChange{Add: vpath})
	writeJSON(w, http.StatusOK, map[string]any{
		"ok": true, "vpath": vpath, "name": filepath.Base(dest),
	})
}

// handleSpaceUploadInit POST /api/space/upload/init {name, size, mime}
// 后续分块仍走 /api/upload/chunk,完成走 /api/upload/complete(space 分支)。
func (s *Server) handleSpaceUploadInit(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Name string `json:"name"`
		Size int64  `json:"size"`
		Mime string `json:"mime"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	if req.Size < 0 {
		writeErr(w, http.StatusBadRequest, "文件大小不能为负数")
		return
	}
	if req.Size > s.spaceMaxFileBytes() {
		writeErr(w, http.StatusRequestEntityTooLarge,
			fmt.Sprintf("%s(%d MB)", errSpaceFileTooLarge.Error(), s.effectiveSpaceMaxFileMB()))
		return
	}
	if !SafeName(req.Name) {
		writeErr(w, http.StatusBadRequest, "文件名不合法")
		return
	}
	mimeType := sanitizeMime(req.Mime, req.Name)
	sp.uploadMu.Lock()
	defer sp.uploadMu.Unlock()
	budget, err := s.spaceUploadBudget(sp, spaceOwner(r), "")
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "校验对话空间配额失败: "+err.Error())
		return
	}
	if req.Size > budget {
		writeErr(w, http.StatusRequestEntityTooLarge,
			fmt.Sprintf("%s(每账号上限 %d MB)", errSpaceQuota.Error(), s.effectiveSpaceQuotaMB()))
		return
	}
	sess, err := s.uploads.reserveSpace(spaceOwner(r), sp.filesDir, req.Name, req.Size, mimeType)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "准备上传失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"uploadId":  sess.ID,
		"received":  sess.Received,
		"chunkSize": chunkSize,
	})
}

// sanitizeMime 过滤非法字符并按扩展名补齐,避免把任意字符串写进响应头。
func sanitizeMime(raw, name string) string {
	m := strings.TrimSpace(raw)
	if strings.ContainsAny(m, "\r\n") || len(m) > 128 {
		m = ""
	}
	if m == "" {
		m = mime.TypeByExtension(filepath.Ext(name))
	}
	if m == "" {
		m = "application/octet-stream"
	}
	return m
}

// finalizeSpaceUpload 在调用方持有 sess.mu 时把 .part 落到最终文件并写入附件表。
func (s *Server) finalizeSpaceUpload(sess *uploadSession) (spaceAttachment, error) {
	sp := s.spaceStore()
	if sp == nil {
		return spaceAttachment{}, errors.New("对话空间不可用")
	}
	sp.uploadMu.Lock()
	defer sp.uploadMu.Unlock()
	if sess.Received > s.spaceMaxFileBytes() {
		return spaceAttachment{}, errSpaceFileTooLarge
	}
	budget, err := s.spaceUploadBudget(sp, sess.Owner, sess.ID)
	if err != nil {
		return spaceAttachment{}, err
	}
	if sess.Received > budget {
		return spaceAttachment{}, errSpaceQuota
	}
	sess.closePart()
	if err := os.Rename(sess.DestAbs+".part", sess.DestAbs); err != nil {
		return spaceAttachment{}, err
	}
	att := spaceAttachment{
		ID:      sess.AttachmentID,
		Name:    sess.FileName,
		Size:    sess.Received,
		Mime:    sess.Mime,
		Created: time.Now().Unix(),
	}
	sp.stamp(&att)
	_, err = sp.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, created)
		VALUES(?, ?, 0, ?, ?, ?, ?, ?)`,
		att.ID, sess.Owner, att.Name, att.Size, att.Mime, filepath.Base(sess.DestAbs), att.Created)
	if err != nil {
		_ = os.Remove(sess.DestAbs)
		return spaceAttachment{}, err
	}
	return att, nil
}
