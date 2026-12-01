package main

import (
	"encoding/json"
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
	_ = os.Rename(tmp, b.path)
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

// POST /api/backup/report — Android 上报本次相册备份结果(按 X-Device-Id 归并)。
func (s *Server) handleBackupReport(w http.ResponseWriter, r *http.Request) {
	var req struct {
		DeviceID string `json:"deviceId"`
		Name     string `json:"name"`
		Dir      string `json:"dir"`
		Enabled  bool   `json:"enabled"`
		WifiOnly bool   `json:"wifiOnly"`
		Result   string `json:"result"`
		Uploaded int    `json:"uploaded"`
		Skipped  int    `json:"skipped"`
		Failed   int    `json:"failed"`
		Keys     int    `json:"keys"`
		LastTs   int64  `json:"lastTs"`
		RanAt    int64  `json:"ranAt"`
	}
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
	st := s.backupPrefs.reportDevice(playbackUserKey(r), backupDeviceStatus{
		ID: id, Name: name, Dir: req.Dir, Enabled: req.Enabled, WifiOnly: req.WifiOnly,
		Result: truncateRunes(req.Result, backupMaxResLen), Uploaded: req.Uploaded,
		Skipped: req.Skipped, Failed: req.Failed, Keys: req.Keys, LastTs: req.LastTs, RanAt: req.RanAt,
	})
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "device": st})
}

// GET /api/backup/devices — 当前账号各设备的最近备份状态。
func (s *Server) handleBackupDevices(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"devices": s.backupPrefs.devices(playbackUserKey(r))})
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
