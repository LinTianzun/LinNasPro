package main

import (
	"encoding/json"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  通知中心:把上传、备份、索引、磁盘/空间告警聚合到一个入口。
//  数据来源(全部只读,不新增业务数据):
//   - 磁盘/空间告警:alertStore(与 /api/alerts 同源,含已读状态);
//   - 索引:媒体索引扫描状态 + 正文索引队列/错误;
//   - 备份:异地备份健康状态(失败/过期/未配置);
//   - 上传:当前进行中的上传会话数量。
//  额外持久化「通用已读标记」(DataDir/notifications.json),让跨类型的通知
//  (磁盘/索引/备份/上传/系统)都能被单独标记已读,而不只是空间告警。
// ============================================================

// notificationItem 是通知中心里的一条统一通知。
type notificationItem struct {
	ID     string `json:"id"`
	Type   string `json:"type"`  // disk|index|backup|upload|system
	Level  string `json:"level"` // info|warn|error|success
	Title  string `json:"title"`
	Detail string `json:"detail,omitempty"`
	Time   int64  `json:"time"`
	Link   string `json:"link,omitempty"` // 前端路由
	Acked  bool   `json:"acked"`
	Active bool   `json:"active"`
}

type notificationsResp struct {
	Items       []notificationItem `json:"items"`
	Unread      int                `json:"unread"`
	GeneratedAt int64              `json:"generatedAt"`
}

// ============================================================
//  通用已读标记持久化(DataDir/notifications.json)
//  结构:{acked:{"<id>":unix 秒}, savedAt},上限 notificationAckMax 条(按 ack
//  时间保留最新的),原子写、0600。启动时从同一文件加载。
// ============================================================

// notificationAckMax 是保留的已读标记上限(防止文件随历史通知无限增长)。
const notificationAckMax = 500

// notificationAckDoc 是 notifications.json 的落盘结构。
type notificationAckDoc struct {
	Acked   map[string]int64 `json:"acked"`
	SavedAt int64            `json:"savedAt"`
}

// notificationAckStore 保存「通知 id → 已读时间」的映射(受 mu 保护)。
type notificationAckStore struct {
	mu    sync.Mutex
	acked map[string]int64
	path  string
}

// newNotificationAckStore 打开 DataDir/notifications.json(不存在时从空表开始)。
func newNotificationAckStore(dataDir string) *notificationAckStore {
	st := &notificationAckStore{
		acked: map[string]int64{},
		path:  filepath.Join(dataDir, "notifications.json"),
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc notificationAckDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Acked != nil {
			st.acked = doc.Acked
		}
	}
	return st
}

// saveLocked 把已读表写盘(调用方需持有 mu)。先写临时文件再原子替换,
// 避免进程中途退出留下半截文件;0600 仅本用户可读。
func (n *notificationAckStore) saveLocked() error {
	raw, err := json.MarshalIndent(notificationAckDoc{Acked: n.acked, SavedAt: time.Now().Unix()}, "", "  ")
	if err != nil {
		return err
	}
	tmp := n.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, n.path)
}

// pruneLocked 控制已读标记总量:按 ack 时间保留最新的 notificationAckMax 条。
func (n *notificationAckStore) pruneLocked() {
	if len(n.acked) <= notificationAckMax {
		return
	}
	type entry struct {
		id string
		at int64
	}
	list := make([]entry, 0, len(n.acked))
	for id, at := range n.acked {
		list = append(list, entry{id, at})
	}
	sort.Slice(list, func(i, j int) bool {
		if list[i].at != list[j].at {
			return list[i].at > list[j].at
		}
		return list[i].id < list[j].id
	})
	kept := make(map[string]int64, notificationAckMax)
	for _, e := range list[:notificationAckMax] {
		kept[e.id] = e.at
	}
	n.acked = kept
}

// IsAcked 报告某条通知是否已被标记已读。
func (n *notificationAckStore) IsAcked(id string) bool {
	n.mu.Lock()
	defer n.mu.Unlock()
	_, ok := n.acked[id]
	return ok
}

// Ack 标记已读;返回本次新写入的条数(已读过的 id 不重复计数)。
// 空 id 忽略;写入后若总量超限则按时间裁剪,并落盘。
func (n *notificationAckStore) Ack(ids []string, now time.Time) int {
	n.mu.Lock()
	defer n.mu.Unlock()
	ts := now.Unix()
	added := 0
	for _, id := range ids {
		if id == "" {
			continue
		}
		if _, ok := n.acked[id]; ok {
			continue
		}
		n.acked[id] = ts
		added++
	}
	if added == 0 {
		return 0
	}
	n.pruneLocked()
	if err := n.saveLocked(); err != nil {
		log.Printf("保存通知已读状态失败: %v", err)
	}
	return added
}

// activeCount 返回进行中的上传会话数。
func (us *uploadSessionStore) activeCount() int {
	us.mu.RLock()
	defer us.mu.RUnlock()
	return len(us.sessions)
}

// notificationUnread 判断一条通知是否计为「未读」。口径:
//   - 已读(acked)的永远不算未读;
//   - 未读且 level 为 warn/error,或通知仍在进行中(active)的,计为未读;
//   - success/info 且已结束(非 active)的未读通知按「已读」处理,
//     避免大量历史信息类通知长期堆积成未读红点。
func notificationUnread(it notificationItem) bool {
	if it.Acked {
		return false
	}
	return it.Level == "warn" || it.Level == "error" || it.Active
}

// buildNotifications 汇总各类状态为统一通知列表(纯读取)。
// 会把持久化的通用已读标记合并进 items,计算全局未读数,并按「active 优先、
// 组内 time 倒序」排序;不做查询过滤(过滤在 handleNotifications 里做)。
func (s *Server) buildNotifications() notificationsResp {
	now := time.Now()
	resp := notificationsResp{Items: []notificationItem{}, GeneratedAt: now.Unix()}

	if s.alerts != nil {
		for _, a := range s.alerts.List() {
			level := a.Level
			if level == "" {
				level = "info"
			}
			resp.Items = append(resp.Items, notificationItem{
				ID: a.ID, Type: "disk", Level: level, Title: a.Text,
				Time: a.LastAt, Link: "/storage", Acked: a.Acked, Active: a.Active,
			})
		}
	}

	if s.index != nil {
		st := s.index.Status()
		scanning, _ := st["scanning"].(bool)
		lastScan, _ := st["lastScan"].(int64)
		hasLibs := s.cfg != nil && len(s.cfg.Libraries) > 0
		switch {
		case scanning:
			resp.Items = append(resp.Items, notificationItem{
				ID: "index:scanning", Type: "index", Level: "info",
				Title: "正在建立媒体索引", Detail: "扫描期间搜索与媒体库结果可能不完整", Time: now.Unix(), Link: "/settings", Active: true,
			})
		case lastScan == 0 && hasLibs:
			resp.Items = append(resp.Items, notificationItem{
				ID: "index:firstscan", Type: "index", Level: "info",
				Title: "索引尚未完成首次扫描", Detail: "可在「存储空间」中手动重建索引", Time: now.Unix(), Link: "/storage", Active: true,
			})
		}
	}

	if s.content != nil {
		ci := s.content
		ci.mu.Lock()
		queued, failed, lastErr, lastAt := ci.queued, ci.failed, ci.lastError, ci.lastAt
		ci.mu.Unlock()
		if lastErr != "" {
			resp.Items = append(resp.Items, notificationItem{
				ID: "index:content:error", Type: "index", Level: "error",
				Title: "正文索引出现错误", Detail: lastErr, Time: lastAt, Link: "/search", Active: true,
			})
		}
		if queued > 0 {
			resp.Items = append(resp.Items, notificationItem{
				ID: "index:content:queued", Type: "index", Level: "info",
				Title: "正在建立正文索引", Detail: "已累计失败 " + strconv.FormatInt(failed, 10) + " 个文件", Time: now.Unix(), Link: "/search", Active: true,
			})
		}
	}

	if s.backup != nil && s.cfg != nil {
		health := backupHealth(s)
		var detail string
		if run := s.backup.lastRun(); run != nil && !run.OK {
			detail = run.Error
		}
		switch health {
		case "failed":
			resp.Items = append(resp.Items, notificationItem{
				ID: "backup:failed", Type: "backup", Level: "error",
				Title: "异地备份失败", Detail: detail, Time: now.Unix(), Link: "/storage", Active: true,
			})
		case "stale":
			resp.Items = append(resp.Items, notificationItem{
				ID: "backup:stale", Type: "backup", Level: "warn",
				Title: "异地备份已超过预期时间", Detail: "请检查备份目标是否可用", Time: now.Unix(), Link: "/storage", Active: true,
			})
		case "unconfigured":
			resp.Items = append(resp.Items, notificationItem{
				ID: "backup:unconfigured", Type: "backup", Level: "warn",
				Title: "异地备份已开启但未设置目标", Detail: "在「存储空间 → 备份」中填写备份目录", Time: now.Unix(), Link: "/storage", Active: true,
			})
		}
	}

	if s.uploads != nil {
		if n := s.uploads.activeCount(); n > 0 {
			resp.Items = append(resp.Items, notificationItem{
				ID: "upload:active", Type: "upload", Level: "info",
				Title: "有 " + itoa(n) + " 个上传正在进行", Time: now.Unix(), Link: "/browse", Active: true,
			})
		}
	}

	s.finalizeNotifications(&resp)
	return resp
}

// finalizeNotifications 合并持久化已读标记、计算全局未读数并排序。
func (s *Server) finalizeNotifications(resp *notificationsResp) {
	if s.notifAcks != nil {
		for i := range resp.Items {
			if resp.Items[i].Acked {
				continue
			}
			if s.notifAcks.IsAcked(resp.Items[i].ID) {
				resp.Items[i].Acked = true
			}
		}
	}
	unread := 0
	for i := range resp.Items {
		if notificationUnread(resp.Items[i]) {
			unread++
		}
	}
	resp.Unread = unread
	// 排序:active 优先,组内按 time 倒序,同时间按 ID 升序(稳定可预期)。
	sort.SliceStable(resp.Items, func(i, j int) bool {
		a, b := resp.Items[i], resp.Items[j]
		if a.Active != b.Active {
			return a.Active
		}
		if a.Time != b.Time {
			return a.Time > b.Time
		}
		return a.ID < b.ID
	})
}

// backupHealth 复刻 handleBackupStatus 的健康判定(避免为了一个字段去构造完整响应)。
func backupHealth(s *Server) string {
	if !s.cfg.BackupEnabled {
		return "disabled"
	}
	if s.cfg.BackupTarget == "" {
		return "unconfigured"
	}
	last := s.backup.lastRun()
	if last != nil && !last.OK {
		return "failed"
	}
	success := s.backup.lastSuccess()
	if success != nil && time.Since(time.Unix(success.FinishedAt, 0)) >= backupStaleLimit(s.cfg) {
		return "stale"
	}
	if success != nil {
		return "ok"
	}
	return "idle"
}

// notificationTypes 是 GET /api/notifications?type= 允许的取值集合。
var notificationTypes = map[string]bool{
	"disk": true, "index": true, "backup": true, "upload": true, "system": true,
}

// parseNotificationTypes 解析 type 查询参数(逗号分隔多选)。忽略未知取值;
// 一个合法类型都没有时返回 nil(表示不过滤,返回全部类型)。
func parseNotificationTypes(raw string) map[string]bool {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return nil
	}
	out := map[string]bool{}
	for _, part := range strings.Split(raw, ",") {
		if t := strings.TrimSpace(part); notificationTypes[t] {
			out[t] = true
		}
	}
	if len(out) == 0 {
		return nil
	}
	return out
}

const (
	// notificationLimitDefault 是 GET /api/notifications 默认返回条数上限。
	notificationLimitDefault = 100
	// notificationLimitMax 是 GET /api/notifications 允许的最大返回条数。
	notificationLimitMax = 200
)

// parseNotificationLimit 解析 limit 参数:缺省/非法/<=0 取默认 100,超过 200 截为 200。
func parseNotificationLimit(raw string) int {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return notificationLimitDefault
	}
	n, err := strconv.Atoi(raw)
	if err != nil || n <= 0 {
		return notificationLimitDefault
	}
	if n > notificationLimitMax {
		return notificationLimitMax
	}
	return n
}

// handleNotifications GET /api/notifications — 通知中心聚合入口。
// 可选查询参数:
//   - type=disk|index|backup|upload|system(逗号分隔多选,未知值忽略);
//   - unread=1(只返回未读条目);
//   - limit(默认 100,最大 200)。
//
// unread 字段始终是「全类型」的未读总数(先于 type/unread/limit 过滤计算)。
func (s *Server) handleNotifications(w http.ResponseWriter, r *http.Request) {
	resp := s.buildNotifications()
	q := r.URL.Query()
	types := parseNotificationTypes(q.Get("type"))
	unreadOnly := q.Get("unread") == "1"
	limit := parseNotificationLimit(q.Get("limit"))

	items := make([]notificationItem, 0, len(resp.Items))
	for _, it := range resp.Items {
		if types != nil && !types[it.Type] {
			continue
		}
		if unreadOnly && !notificationUnread(it) {
			continue
		}
		items = append(items, it)
	}
	if len(items) > limit {
		items = items[:limit]
	}
	resp.Items = items
	writeJSON(w, 200, resp)
}

// handleNotificationsAck POST /api/notifications/ack {ids?,all?} — 标记已读。
//   - all=true:清空未读,标记当前所有计为未读的通知(含仍活跃的与未读的 warn/error);
//   - 否则只标记 ids 中、且确实存在于当前通知集合的 id(未知/重复 id 忽略)。
//
// 返回 {ok:true, unread:N}(N 为标注后的全类型未读数)。/api/alerts/ack 的行为不变。
func (s *Server) handleNotificationsAck(w http.ResponseWriter, r *http.Request) {
	var req struct {
		IDs []string `json:"ids"`
		All bool     `json:"all"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	cur := s.buildNotifications()
	var targets []string
	if req.All {
		for _, it := range cur.Items {
			if notificationUnread(it) {
				targets = append(targets, it.ID)
			}
		}
	} else {
		known := make(map[string]bool, len(cur.Items))
		for _, it := range cur.Items {
			known[it.ID] = true
		}
		seen := make(map[string]bool, len(req.IDs))
		for _, id := range req.IDs {
			if id == "" || seen[id] || !known[id] {
				continue // 未知/重复 id 忽略
			}
			seen[id] = true
			targets = append(targets, id)
		}
	}
	if s.notifAcks != nil && len(targets) > 0 {
		s.notifAcks.Ack(targets, time.Now())
	}
	unread := s.buildNotifications().Unread
	writeJSON(w, 200, map[string]any{"ok": true, "unread": unread})
}
