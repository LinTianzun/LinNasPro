package main

import (
	"crypto/sha256"
	"encoding/hex"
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
//  设备管理:记录访问过的客户端(IP + User-Agent + 活跃时间)
//  别名 / 禁止访问等元数据持久化到 DataDir/devices.json;
//  访问记录本身只驻留内存(重启后随下一次访问重建)。
// ============================================================

const deviceOnlineWindow = 2 * time.Minute

type deviceInfo struct {
	ID      string `json:"id"`
	IP      string `json:"ip"`
	UA      string `json:"ua"`
	Name    string `json:"name"` // 客户端上报名(X-Device-Name);为空时前端按 UA 推导
	Alias   string `json:"alias,omitempty"`
	Blocked bool   `json:"blocked,omitempty"`
	First   int64  `json:"first"`
	Last    int64  `json:"last"`
	Count   int64  `json:"count"`
}

type deviceMeta struct {
	Alias   string `json:"alias,omitempty"`
	Blocked bool   `json:"blocked,omitempty"`
}

type deviceMetaDoc struct {
	Meta map[string]deviceMeta `json:"meta"`
}

type deviceRegistry struct {
	mu   sync.Mutex
	m    map[string]*deviceInfo // ip|ua -> 记录
	meta map[string]deviceMeta  // 设备 ID -> 别名/禁止状态
	path string
}

func newDeviceRegistry(dataDir string) *deviceRegistry {
	d := &deviceRegistry{
		m:    map[string]*deviceInfo{},
		meta: map[string]deviceMeta{},
		path: filepath.Join(dataDir, "devices.json"),
	}
	d.load()
	return d
}

// deviceID 用 IP+UA 的摘要作为稳定标识(重启后不变,可供别名/禁止状态复用)。
func deviceID(ip, ua string) string {
	sum := sha256.Sum256([]byte(ip + "|" + ua))
	return hex.EncodeToString(sum[:6])
}

func (d *deviceRegistry) load() {
	raw, err := os.ReadFile(d.path)
	if err != nil {
		return
	}
	var doc deviceMetaDoc
	if json.Unmarshal(raw, &doc) == nil && doc.Meta != nil {
		d.meta = doc.Meta
	}
}

func (d *deviceRegistry) saveLocked() {
	raw, err := json.MarshalIndent(deviceMetaDoc{Meta: d.meta}, "", "  ")
	if err != nil {
		return
	}
	_ = os.WriteFile(d.path, raw, 0o600)
}

// normUA 统一 UA 的清洗规则,保证记录与禁止判断使用同一 key。
func normUA(ua string) string {
	ua = strings.TrimSpace(ua)
	if len(ua) > 400 {
		ua = ua[:400]
	}
	return ua
}

func (d *deviceRegistry) record(ip, ua, name string) {
	if ip == "" {
		return
	}
	ua = normUA(ua)
	name = strings.TrimSpace(name)
	if len(name) > 80 {
		name = name[:80]
	}
	key := ip + "|" + ua
	now := time.Now().Unix()
	d.mu.Lock()
	defer d.mu.Unlock()
	di, ok := d.m[key]
	if !ok {
		di = &deviceInfo{ID: deviceID(ip, ua), IP: ip, UA: ua, First: now}
		d.m[key] = di
	}
	// 上报名随请求更新(客户端改名后即时生效)。
	di.Name = name
	di.Last = now
	di.Count++
	if m, ok := d.meta[di.ID]; ok {
		di.Alias = m.Alias
		di.Blocked = m.Blocked
	}
}

func (d *deviceRegistry) list() []map[string]any {
	d.mu.Lock()
	items := make([]*deviceInfo, 0, len(d.m))
	for _, v := range d.m {
		c := *v
		if m, ok := d.meta[c.ID]; ok {
			c.Alias = m.Alias
			c.Blocked = m.Blocked
		}
		items = append(items, &c)
	}
	d.mu.Unlock()
	sort.Slice(items, func(i, j int) bool { return items[i].Last > items[j].Last })
	now := time.Now().Unix()
	out := make([]map[string]any, 0, len(items))
	for _, it := range items {
		out = append(out, map[string]any{
			"id":      it.ID,
			"ip":      it.IP,
			"ua":      it.UA,
			"name":    it.Name,
			"alias":   it.Alias,
			"blocked": it.Blocked,
			"online":  now-it.Last <= int64(deviceOnlineWindow/time.Second),
			"first":   it.First,
			"last":    it.Last,
			"count":   it.Count,
		})
	}
	return out
}

// get 返回某台设备的快照(用于踢下线时取 IP)。
func (d *deviceRegistry) get(id string) *deviceInfo {
	d.mu.Lock()
	defer d.mu.Unlock()
	for _, v := range d.m {
		if v.ID == id {
			c := *v
			return &c
		}
	}
	return nil
}

// blocked reports whether the client is currently banned.
func (d *deviceRegistry) blocked(ip, ua string) bool {
	id := deviceID(ip, normUA(ua))
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.meta[id].Blocked
}

// update 保存别名与禁止状态;别名置空且未禁止时删除该条元数据。
func (d *deviceRegistry) update(id, alias string, blocked bool) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if alias == "" && !blocked {
		delete(d.meta, id)
	} else {
		d.meta[id] = deviceMeta{Alias: alias, Blocked: blocked}
	}
	d.saveLocked()
}

// clear 只清空访问记录,保留别名与黑名单。
func (d *deviceRegistry) clear() {
	d.mu.Lock()
	d.m = map[string]*deviceInfo{}
	d.mu.Unlock()
}

// recordDevice middleware records every client touch (best effort).
func (s *Server) recordDevice(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/api/health" {
			ip, ua := clientIP(r), r.UserAgent()
			if s.devices.blocked(ip, ua) {
				writeErr(w, http.StatusForbidden, "此设备已被禁止访问")
				return
			}
			s.devices.record(ip, ua, r.Header.Get("X-Device-Name"))
		}
		next.ServeHTTP(w, r)
	})
}

// handleDevices GET /api/devices — 已连接/访问过的设备
func (s *Server) handleDevices(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, s.devices.list())
}

// handleDevicesClear POST /api/devices/clear — 清空设备记录(保留别名与黑名单)
func (s *Server) handleDevicesClear(w http.ResponseWriter, r *http.Request) {
	s.devices.clear()
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// handleDevicesUpdate POST /api/devices/update {id,alias,blocked} — 别名 / 禁止访问
func (s *Server) handleDevicesUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID      string `json:"id"`
		Alias   string `json:"alias"`
		Blocked bool   `json:"blocked"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	id := strings.TrimSpace(req.ID)
	if len(id) < 6 {
		writeErr(w, 400, "设备标识无效")
		return
	}
	alias := strings.TrimSpace(req.Alias)
	if len(alias) > 40 {
		alias = alias[:40]
	}
	s.devices.update(id, alias, req.Blocked)
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// handleDeviceKick POST /api/devices/kick {id} — 踢掉该设备的全部登录会话
func (s *Server) handleDeviceKick(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	d := s.devices.get(strings.TrimSpace(req.ID))
	if d == nil {
		writeErr(w, 404, "未找到该设备")
		return
	}
	except := ""
	if caller := userFrom(r); caller != nil {
		except = caller.TokenHash
	}
	n := s.auth.RevokeByIP(d.IP, except)
	writeJSON(w, 200, map[string]any{"ok": true, "revoked": n})
}
