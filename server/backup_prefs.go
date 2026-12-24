package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  相册备份偏好(按账号保存):备份目录 + 已备份文件指纹。
//  以前这两项只存在 Android 本机 SharedPreferences,重装/换机后
//  目录会退回默认值、指纹清空导致整库重传;改由服务端按账号持久化,
//  手机端启动备份时先从服务端恢复。
// ============================================================

const (
	// 指纹上限足够覆盖大型相册,避免因截断导致旧照片被重新上传。
	backupMaxKeys   = 100000
	backupMaxDirLen = 1024
	backupMaxKeyLen = 512
	// 每账号最多保留的设备备份状态条数(超出按最近运行时间淘汰最旧)。
	backupMaxDevices  = 32
	backupMaxNameLen  = 64
	backupMaxResLen   = 200
	backupMaxDeviceID = 128
)

// backupDeviceStatus 是一台设备上一次相册备份的结果,由 Android 端上报。
// 按账号隔离保存:同一账号在不同手机上开启备份时,Web 可看到每台设备的
// 最近备份时间、结果与上传/跳过/失败数量。
type backupDeviceStatus struct {
	ID       string `json:"id"`
	Name     string `json:"name,omitempty"`
	Dir      string `json:"dir,omitempty"`
	Enabled  bool   `json:"enabled"`
	WifiOnly bool   `json:"wifiOnly"`
	Result   string `json:"result,omitempty"`
	Uploaded int    `json:"uploaded"`
	Skipped  int    `json:"skipped"`
	Failed   int    `json:"failed"`
	Keys     int    `json:"keys"`
	LastTs   int64  `json:"lastTs,omitempty"`
	RanAt    int64  `json:"ranAt"`
	Updated  int64  `json:"updated"`
	// Control 是 Web 任务中心下发给该设备的远程控制指令(none|paused|resume|retry),
	// Android 命令检查 worker 轮询消费;ControlAt 是下发时间(设备据此识别新指令)。
	Control   string `json:"control,omitempty"`
	ControlAt int64  `json:"controlAt,omitempty"`
}

type backupUserPrefs struct {
	Dir     string                        `json:"dir,omitempty"`
	Keys    []string                      `json:"keys,omitempty"`
	LastTs  int64                         `json:"lastTs,omitempty"`
	Devices map[string]backupDeviceStatus `json:"devices,omitempty"`
	Updated int64                         `json:"updated"`
}

type backupPrefsDoc struct {
	Users map[string]backupUserPrefs `json:"users"`
}

type backupPrefsStore struct {
	mu    sync.Mutex
	users map[string]backupUserPrefs
	path  string
}

func newBackupPrefsStore(dataDir string) *backupPrefsStore {
	st := &backupPrefsStore{
		users: map[string]backupUserPrefs{},
		path:  filepath.Join(dataDir, "backup_prefs.json"),
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc backupPrefsDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Users != nil {
			st.users = doc.Users
		}
	}
	return st
}

func (b *backupPrefsStore) saveLocked() {
	raw, err := json.MarshalIndent(backupPrefsDoc{Users: b.users}, "", "  ")
	if err != nil {
		return
	}
	tmp := b.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return
	}
	if err := os.Rename(tmp, b.path); err != nil {
		log.Printf("备份偏好落盘失败 %s: %v", b.path, err)
	}
}

func (b *backupPrefsStore) get(user string) backupUserPrefs {
	b.mu.Lock()
	defer b.mu.Unlock()
	p := b.users[user]
	p.Keys = append([]string(nil), p.Keys...)
	if len(p.Devices) > 0 {
		devices := make(map[string]backupDeviceStatus, len(p.Devices))
		for k, v := range p.Devices {
			devices[k] = v
		}
		p.Devices = devices
	}
	return p
}

// set 更新目录与指纹;dir 为 nil 表示不改目录,addKeys 追加,clearKeys 清空。
func (b *backupPrefsStore) set(user string, dir *string, addKeys []string, clearKeys bool, lastTs *int64) backupUserPrefs {
	b.mu.Lock()
	defer b.mu.Unlock()
	p := b.users[user]
	if clearKeys {
		p.Keys = nil
	}
	if dir != nil {
		p.Dir = *dir
	}
	if lastTs != nil && *lastTs > p.LastTs {
		p.LastTs = *lastTs
	}
	seen := make(map[string]bool, len(p.Keys)+len(addKeys))
	keys := make([]string, 0, len(p.Keys)+len(addKeys))
	for _, k := range p.Keys {
		if k == "" || seen[k] {
			continue
		}
		seen[k] = true
		keys = append(keys, k)
	}
	for _, k := range addKeys {
		k = strings.TrimSpace(k)
		if k == "" || len(k) > backupMaxKeyLen || seen[k] {
			continue
		}
		seen[k] = true
		keys = append(keys, k)
	}
	if len(keys) > backupMaxKeys {
		keys = keys[len(keys)-backupMaxKeys:]
	}
	p.Keys = keys
	p.Updated = time.Now().Unix()
	b.users[user] = p
	b.saveLocked()
	out := p
	out.Keys = append([]string(nil), p.Keys...)
	return out
}

// reportDevice 记录/更新一台设备的备份状态。设备数超过上限时淘汰最久未运行的一台。
func (b *backupPrefsStore) reportDevice(user string, st backupDeviceStatus) backupDeviceStatus {
	b.mu.Lock()
	defer b.mu.Unlock()
	p := b.users[user]
	if p.Devices == nil {
		p.Devices = map[string]backupDeviceStatus{}
	}
	st.Uploaded = clampCount(st.Uploaded)
	st.Skipped = clampCount(st.Skipped)
	st.Failed = clampCount(st.Failed)
	st.Keys = clampCount(st.Keys)
	st.RanAt = clampTimestamp(st.RanAt)
	st.Updated = time.Now().Unix()
	if _, exists := p.Devices[st.ID]; !exists && len(p.Devices) >= backupMaxDevices {
		oldestID, oldestAt := "", int64(1<<62)
		for id, d := range p.Devices {
			if d.RanAt < oldestAt {
				oldestID, oldestAt = id, d.RanAt
			}
		}
		if oldestID != "" {
			delete(p.Devices, oldestID)
		}
	}
	p.Devices[st.ID] = st
	p.Updated = st.Updated
	b.users[user] = p
	b.saveLocked()
	return st
}

func (b *backupPrefsStore) deleteDevice(user, id string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	p := b.users[user]
	if _, ok := p.Devices[id]; !ok {
		return false
	}
	delete(p.Devices, id)
	p.Updated = time.Now().Unix()
	b.users[user] = p
	b.saveLocked()
	return true
}

// setDeviceControl 下发一条远程控制指令(paused|resume|retry)给指定设备。
// 返回 false 表示该账号下不存在此设备。
func (b *backupPrefsStore) setDeviceControl(user, id, control string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	p := b.users[user]
	d, ok := p.Devices[id]
	if !ok {
		return false
	}
	d.Control = control
	d.ControlAt = time.Now().Unix()
	p.Devices[id] = d
	p.Updated = d.ControlAt
	b.users[user] = p
	b.saveLocked()
	return true
}

// deviceControl 返回某设备待执行的远程控制指令(空串表示无)。
func (b *backupPrefsStore) deviceControl(user, id string) (string, int64, bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	p := b.users[user]
	d, ok := p.Devices[id]
	if !ok {
		return "", 0, false
	}
	return d.Control, d.ControlAt, true
}

// devices 返回按最近运行时间倒序排列的设备备份状态。
func (b *backupPrefsStore) devices(user string) []backupDeviceStatus {
	b.mu.Lock()
	p := b.users[user]
	out := make([]backupDeviceStatus, 0, len(p.Devices))
	for _, d := range p.Devices {
		out = append(out, d)
	}
	b.mu.Unlock()
	sort.Slice(out, func(i, j int) bool {
		if out[i].RanAt != out[j].RanAt {
			return out[i].RanAt > out[j].RanAt
		}
		return out[i].ID < out[j].ID
	})
	return out
}

func clampCount(n int) int {
	if n < 0 {
		return 0
	}
	if n > 1<<30 {
		return 1 << 30
	}
	return n
}

// clampTimestamp 清洗时间戳:未来的时间按当前时间处理,避免客户端时钟漂移影响「最近备份」。
func clampTimestamp(ts int64) int64 {
	now := time.Now().Unix()
	if ts <= 0 || ts > now+300 {
		return now
	}
	return ts
}

// truncateRunes 按字符截断,避免把 UTF-8 切坏。
func truncateRunes(s string, max int) string {
	s = strings.TrimSpace(s)
	if max <= 0 || len([]rune(s)) <= max {
		return s
	}
	return string([]rune(s)[:max])
}

func validBackupDir(dir string) bool {
	if dir == "" {
		return true
	}
	return len(dir) <= backupMaxDirLen && strings.HasPrefix(dir, "/") && !strings.Contains(dir, "..")
}

// GET /api/backup/prefs — 当前账号的备份目录与已备份指纹。
func (s *Server) handleBackupPrefsGet(w http.ResponseWriter, r *http.Request) {
	p := s.backupPrefs.get(playbackUserKey(r))
	writeJSON(w, http.StatusOK, map[string]any{
		"dir": p.Dir, "keys": p.Keys, "lastTs": p.LastTs, "updated": p.Updated,
	})
}

// POST /api/backup/prefs {dir?, addKeys?, clearKeys?} — 更新备份偏好。
func (s *Server) handleBackupPrefsSet(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Dir       *string  `json:"dir"`
		AddKeys   []string `json:"addKeys"`
		ClearKeys bool     `json:"clearKeys"`
		LastTs    *int64   `json:"lastTs"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 2<<20)).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	if req.Dir != nil && !validBackupDir(*req.Dir) {
		writeErr(w, http.StatusBadRequest, "备份目录不合法")
		return
	}
	p := s.backupPrefs.set(playbackUserKey(r), req.Dir, req.AddKeys, req.ClearKeys, req.LastTs)
	writeJSON(w, http.StatusOK, map[string]any{
		"ok": true, "dir": p.Dir, "count": len(p.Keys), "lastTs": p.LastTs, "updated": p.Updated,
	})
}

// backupReportReq 是相册备份上报请求体(state=running 表示运行中增量进度)。
type backupReportReq struct {
	DeviceID string `json:"deviceId"`
	Name     string `json:"name"`
	Dir      string `json:"dir"`
	Enabled  bool   `json:"enabled"`
	WifiOnly bool   `json:"wifiOnly"`
	Result   string `json:"result"`
	State    string `json:"state"`
	Uploaded int    `json:"uploaded"`
	Skipped  int    `json:"skipped"`
	Failed   int    `json:"failed"`
	Total    int    `json:"total"`
	Keys     int    `json:"keys"`
	LastTs   int64  `json:"lastTs"`
	RanAt    int64  `json:"ranAt"`
}

// POST /api/backup/report — Android 上报本次相册备份结果(按 X-Device-Id 归并)。
// state="running" 表示运行中增量进度(每 N 张上报一次),投影为 photo_backup 任务;
// 其余(state 空 / done / failed)为结束上报,任务落到 done / failed。
func (s *Server) handleBackupReport(w http.ResponseWriter, r *http.Request) {
	var req backupReportReq
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 64<<10)).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	id := strings.TrimSpace(r.Header.Get("X-Device-Id"))
	if id == "" {
		id = strings.TrimSpace(req.DeviceID)
	}
	if id == "" || len(id) > backupMaxDeviceID {
		writeErr(w, http.StatusBadRequest, "设备标识不合法")
		return
	}
	if !validBackupDir(req.Dir) {
		writeErr(w, http.StatusBadRequest, "备份目录不合法")
		return
	}
	name := truncateRunes(r.Header.Get("X-Device-Name"), backupMaxNameLen)
	if name == "" {
		name = truncateRunes(req.Name, backupMaxNameLen)
	}
	owner := playbackUserKey(r)
	st := s.backupPrefs.reportDevice(owner, backupDeviceStatus{
		ID: id, Name: name, Dir: req.Dir, Enabled: req.Enabled, WifiOnly: req.WifiOnly,
		Result: truncateRunes(req.Result, backupMaxResLen), Uploaded: req.Uploaded,
		Skipped: req.Skipped, Failed: req.Failed, Keys: req.Keys, LastTs: req.LastTs, RanAt: req.RanAt,
	})
	// 投影为统一任务中心的 photo_backup 任务(运行中实时进度 / 结束态)。
	s.projectBackupTask(owner, id, name, req.State, req)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "device": st})
}

// backupTaskID 返回某设备当前备份运行对应的确定性任务 ID(一台设备同时只跑一次)。
func backupTaskID(deviceID string) string {
	return "tkbk_" + sanitizeTaskID(deviceID)
}

// sanitizeTaskID 把设备 ID 限制成任务 ID 安全字符集。
func sanitizeTaskID(s string) string {
	var b strings.Builder
	for _, c := range strings.ToLower(strings.TrimSpace(s)) {
		if (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_' {
			b.WriteRune(c)
		} else {
			b.WriteRune('_')
		}
		if b.Len() >= 40 {
			break
		}
	}
	if b.Len() == 0 {
		return "dev"
	}
	return b.String()
}

// backupDisplayName 取备份任务在任务中心展示的名称:优先设备管理里设置的别名,
// 其次设备上报名(按机型名分组合并),最后才回退到任务上记录的名字。
func (s *Server) backupDisplayName(owner, deviceID, fallback string) string {
	model := ""
	if s.backupPrefs != nil {
		for _, d := range s.backupPrefs.devices(owner) {
			if d.ID == deviceID && d.Name != "" {
				model = d.Name
				break
			}
		}
	}
	alias := ""
	aliasByModel := map[string]string{}
	regID := deviceRegistryID(deviceID)
	if s.devices != nil {
		for _, d := range s.devices.list() {
			a, _ := d["alias"].(string)
			if a == "" {
				continue
			}
			id, _ := d["id"].(string)
			n, _ := d["name"].(string)
			if id == regID {
				alias = a
			}
			if n != "" && aliasByModel[n] == "" {
				aliasByModel[n] = a
			}
		}
	}
	if alias != "" {
		return alias
	}
	if model != "" {
		if a := aliasByModel[model]; a != "" {
			return a
		}
		return model
	}
	if fallback != "" {
		return fallback
	}
	return "相册备份"
}

// projectBackupTask 把一次备份上报(运行中增量 / 结束)投影为 photo_backup 任务。
// 用确定性 ID(upsert):运行中反复更新进度,结束落到终态。
func (s *Server) projectBackupTask(owner, deviceID, deviceName, state string, req backupReportReq) {
	if s.tasks == nil {
		return // 无任务中心(部分测试 / 极简构造),仅记录设备状态
	}
	title := s.backupDisplayName(owner, deviceID, deviceName)
	meta, _ := json.Marshal(map[string]any{
		"deviceId": deviceID,
		"dir":      req.Dir,
		"total":    req.Total,
	})
	tid := backupTaskID(deviceID)
	done := req.Uploaded + req.Skipped
	total := req.Total
	if total < done {
		total = done
	}
	// 已存在则复用(保留 createdAt),否则新建。
	existing := s.tasks.get(owner, tid)
	if existing == nil {
		s.tasks.add(owner, &Task{
			ID:         tid,
			Kind:       TaskKindPhotoBackup,
			State:      TaskRunning,
			Title:      title,
			TotalBytes: int64(total),
			DoneBytes:  int64(done),
			Origin:     "android",
			DeviceID:   deviceID,
			Meta:       meta,
		})
		return
	}
	s.tasks.setTitle(owner, tid, title)
	s.tasks.updateTotal(owner, tid, int64(total))
	s.tasks.updateProgress(owner, tid, int64(done))
	switch state {
	case "running":
		s.tasks.setState(owner, tid, TaskRunning, "")
	case "failed":
		s.tasks.setState(owner, tid, TaskFailed, truncateRunes(req.Result, backupMaxResLen))
	default: // 结束(成功 / 停止):置 done
		s.tasks.setState(owner, tid, TaskDone, "")
	}
}

// GET /api/backup/devices — 当前账号各设备的最近备份状态。
// deviceRegistryID 把备份上报的 X-Device-Id 换算成设备管理里的展示 ID。
// 算法与 devices.go 的 deviceIdentity 一致(带 did 的请求按 did 归并,
// 展示 ID = sha256("did:"+did) 前 6 字节),两端才能对上同一台设备。
func deviceRegistryID(did string) string {
	sum := sha256.Sum256([]byte("did:" + strings.TrimSpace(did)))
	return hex.EncodeToString(sum[:6])
}

func (s *Server) handleBackupDevices(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"devices": s.mergedBackupDevices(playbackUserKey(r))})
}

// mergedBackupDevices 在原始记录上叠加设备管理里设置的别名,并把显示名相同的条目
// 合并成一条:同一台手机重装 / 系统多开会产生两个设备 ID,机型名相同,页面会出现
// 「重复设备」。合并只影响展示,原始记录不动;删除按钮作用于合并组的主 ID。
func (s *Server) mergedBackupDevices(user string) []map[string]any {
	aliasOf := map[string]string{}
	if s.devices != nil {
		for _, d := range s.devices.list() {
			if id, _ := d["id"].(string); id != "" {
				if alias, _ := d["alias"].(string); alias != "" {
					aliasOf[id] = alias
				}
			}
		}
	}
	type group struct {
		rep                       backupDeviceStatus
		ids                       []string
		uploaded, skipped, keys   int
		failed                    int
		ranAt, updated, lastTs    int64
		alias                     string
	}
	groups := map[string]*group{}
	order := []string{}
	for _, d := range s.backupPrefs.devices(user) {
		// 合并键用机型名:同一台手机重装 / 系统多开会产生两个设备 ID、机型名相同,
		// 按机型名合并后页面不再出现「重复设备」。别名只影响显示,不影响归组。
		key := d.Name
		if key == "" {
			key = d.ID
		}
		g, ok := groups[key]
		if !ok {
			g = &group{
				rep: d, ids: []string{d.ID},
				uploaded: d.Uploaded, skipped: d.Skipped, failed: d.Failed, keys: d.Keys,
				ranAt: d.RanAt, updated: d.Updated, lastTs: d.LastTs,
			}
			groups[key] = g
			order = append(order, key)
		} else {
			g.ids = append(g.ids, d.ID)
			g.uploaded += d.Uploaded
			g.skipped += d.Skipped
			g.failed += d.Failed
			g.keys += d.Keys
			if d.RanAt > g.ranAt {
				g.ranAt = d.RanAt
			}
			if d.Updated > g.updated {
				g.updated = d.Updated
			}
			if d.LastTs > g.lastTs {
				g.lastTs = d.LastTs
			}
		}
		if a := aliasOf[deviceRegistryID(d.ID)]; a != "" && g.alias == "" {
			g.alias = a
		}
	}
	out := make([]map[string]any, 0, len(order))
	for _, key := range order {
		g := groups[key]
		out = append(out, map[string]any{
			"id":       g.rep.ID,
			"name":     g.rep.Name,
			"dir":      g.rep.Dir,
			"alias":    g.alias,
			"enabled":  g.rep.Enabled,
			"wifiOnly": g.rep.WifiOnly,
			"result":   g.rep.Result,
			"uploaded": g.uploaded,
			"skipped":  g.skipped,
			"failed":   g.failed,
			"keys":     g.keys,
			"lastTs":   g.lastTs,
			"ranAt":    g.ranAt,
			"updated":  g.updated,
		})
	}
	return out
}

// GET /api/backup/command?deviceId= — Android 命令检查 worker 轮询:返回该设备的
// 待执行远程控制指令(paused|resume|retry,空串表示无)。指令粘滞保留(不读即清),
// 设备据 ControlAt 识别新指令,避免重复执行。
func (s *Server) handleBackupCommand(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("deviceId"))
	if id == "" {
		id = strings.TrimSpace(r.Header.Get("X-Device-Id"))
	}
	if id == "" || len(id) > backupMaxDeviceID {
		writeErr(w, http.StatusBadRequest, "设备标识不合法")
		return
	}
	owner := playbackUserKey(r)
	control, at, ok := s.backupPrefs.deviceControl(owner, id)
	if !ok {
		writeErr(w, http.StatusNotFound, "设备不存在")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"deviceId": id, "control": control, "controlAt": at})
}

// registerPhotoBackupTaskHooks 把 photo_backup 任务的 pause/resume/retry 副作用
// 写入对应设备的 Control 字段(Android 命令检查 worker 轮询消费)。由 NewServer 调用。
func registerPhotoBackupTaskHooks(s *Server) {
	s.taskHooks[TaskKindPhotoBackup] = func(t *Task, action string) bool {
		if t == nil || t.DeviceID == "" {
			return true
		}
		owner := t.Owner
		switch action {
		case "pause":
			_ = s.backupPrefs.setDeviceControl(owner, t.DeviceID, "paused")
		case "resume":
			_ = s.backupPrefs.setDeviceControl(owner, t.DeviceID, "resume")
		case "cancel":
			// 取消备份运行 = 暂停(停止当前 run,不删已传)。
			_ = s.backupPrefs.setDeviceControl(owner, t.DeviceID, "paused")
		}
		return true
	}
}

// POST /api/backup/devices/delete {deviceId} — 移除一台设备的备份记录(不影响已上传文件)。
func (s *Server) handleBackupDeviceDelete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		DeviceID string `json:"deviceId"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 8<<10)).Decode(&req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	id := strings.TrimSpace(req.DeviceID)
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少设备标识")
		return
	}
	removed := s.backupPrefs.deleteDevice(playbackUserKey(r), id)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "removed": removed})
}
