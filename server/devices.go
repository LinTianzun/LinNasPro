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
//  设备管理:记录访问过的客户端(IP + User-Agent + 活跃时间)
//  别名 / 禁止访问等元数据持久化到 DataDir/devices.json;
//  访问记录本身只驻留内存(重启后随下一次访问重建)。
// ============================================================

const deviceOnlineWindow = 90 * time.Second

type deviceInfo struct {
	Key     string `json:"-"` // 归并键:did:xxx 或 ip:xxx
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

// deviceRecord 是持久化的访问记录:重启后设备仍然常驻列表(在线与否只看 Last),
// 不再「等设备下次上线才出现」。
type deviceRecord struct {
	Key   string `json:"key"`
	ID    string `json:"id"`
	IP    string `json:"ip"`
	UA    string `json:"ua"`
	Name  string `json:"name,omitempty"`
	First int64  `json:"first"`
	Last  int64  `json:"last"`
	Count int64  `json:"count"`
}

type deviceMetaDoc struct {
	Meta    map[string]deviceMeta `json:"meta"`
	Records []deviceRecord        `json:"records,omitempty"`
}

type deviceRegistry struct {
	mu       sync.Mutex
	m        map[string]*deviceInfo // 归并键(did:xxx / ip:xxx) -> 记录
	meta     map[string]deviceMeta  // 设备 ID -> 别名/禁止状态
	dids     map[string]string      // 客户端设备 ID -> 归并键(跨 IP 变化保持稳定)
	path     string
	lastSave int64 // 上次落盘时间(秒):访问记录每 30 秒最多写一次盘
}

func newDeviceRegistry(dataDir string) *deviceRegistry {
	d := &deviceRegistry{
		m:    map[string]*deviceInfo{},
		meta: map[string]deviceMeta{},
		dids: map[string]string{},
		path: filepath.Join(dataDir, "devices.json"),
	}
	d.load()
	return d
}

// deviceID 用 IP+UA 的摘要作为稳定标识(重启后不变,可供别名/禁止状态复用)。
// 没有 X-Device-Id 的旧客户端仍走这条兜底路径。
func deviceID(ip, ua string) string {
	_, id := deviceIdentity(ip, ua, "")
	return id
}

// canonicalUA 去掉客户端版本号等易变字段,保证升级 App 后仍是同一个设备键。
// 例:LinNasPro-Android/1.8.24 (Pixel; Android 13) → LinNasPro-Android (Pixel; Android 13)
func canonicalUA(ua string) string {
	ua = normUA(ua)
	const appPrefix = "linnaspro-android/"
	if strings.HasPrefix(strings.ToLower(ua), appPrefix) {
		if i := strings.IndexByte(ua, ' '); i > 0 {
			return "LinNasPro-Android" + ua[i:]
		}
		return "LinNasPro-Android"
	}
	return ua
}

// legacyDeviceID 是旧版「IP + 完整 UA(含 App 版本)」的摘要,
// 用于把升级前保存的别名 / 禁止状态迁移到新的稳定设备 ID 上。
func legacyDeviceID(ip, ua string) string {
	sum := sha256.Sum256([]byte(ip + "|" + normUA(ua)))
	return hex.EncodeToString(sum[:6])
}

// deviceIdentity 计算设备的归并键与展示 ID。
// 优先用客户端上报的稳定 X-Device-Id;没有时按 IP 归并:
// 同一台机器上的 App、浏览器、下载器、播放器不再各算一台设备。
func deviceIdentity(ip, ua, did string) (key, id string) {
	did = strings.TrimSpace(did)
	if did != "" {
		if len(did) > 128 {
			did = did[:128]
		}
		key = "did:" + did
	} else {
		key = "ip:" + strings.TrimSpace(ip)
	}
	sum := sha256.Sum256([]byte(key))
	return key, hex.EncodeToString(sum[:6])
}

func (d *deviceRegistry) load() {
	raw, err := os.ReadFile(d.path)
	if err != nil {
		return
	}
	var doc deviceMetaDoc
	if json.Unmarshal(raw, &doc) != nil {
		return
	}
	if doc.Meta != nil {
		d.meta = doc.Meta
	}
	// 恢复访问记录:设备管理要「常驻」,重启后列表不能空,在线状态由 Last 推导。
	for _, r := range doc.Records {
		if r.Key == "" || r.ID == "" {
			continue
		}
		info := &deviceInfo{Key: r.Key, ID: r.ID, IP: r.IP, UA: r.UA, Name: r.Name, First: r.First, Last: r.Last, Count: r.Count}
		if m, ok := d.meta[r.ID]; ok {
			info.Alias = m.Alias
			info.Blocked = m.Blocked
		}
		d.m[r.Key] = info
		// did:xxx 的归并键可以直接还原「设备 ID → 归并键」,换 IP 后仍归并到同一台设备。
		if strings.HasPrefix(r.Key, "did:") {
			d.dids[strings.TrimPrefix(r.Key, "did:")] = r.Key
		}
	}
}

// maxPersistDevices 限制落盘设备数:按最近活跃时间保留最近 300 台,避免 devices.json 无界增长。
const maxPersistDevices = 300

func (d *deviceRegistry) saveLocked() {
	records := make([]deviceRecord, 0, len(d.m))
	for _, v := range d.m {
		records = append(records, deviceRecord{
			Key: v.Key, ID: v.ID, IP: v.IP, UA: v.UA, Name: v.Name,
			First: v.First, Last: v.Last, Count: v.Count,
		})
	}
	if len(records) > maxPersistDevices {
		sort.Slice(records, func(i, j int) bool { return records[i].Last > records[j].Last })
		records = records[:maxPersistDevices]
	}
	raw, err := json.MarshalIndent(deviceMetaDoc{Meta: d.meta, Records: records}, "", "  ")
	if err != nil {
		return
	}
	// 访问记录每次 API 请求都可能触发落盘,必须原子替换,避免进程退出/断电
	// 恰好截断 devices.json 后把设备别名、禁止访问名单一并丢掉。
	if err := writeFile0600Atomic(d.path, raw); err != nil {
		log.Printf("设备元数据落盘失败: %v", err)
		return
	}
	d.lastSave = time.Now().Unix()
}

// persistLocked 把访问记录落盘:默认最多 30 秒一次(每个 API 请求都会 record,不能每次都写盘);
// force 用于别名 / 禁止 / 清空这类必须立即生效的变更。
func (d *deviceRegistry) persistLocked(now int64, force bool) {
	if !force && now-d.lastSave < 30 {
		return
	}
	d.saveLocked()
}

// normUA 统一 UA 的清洗规则,保证记录与禁止判断使用同一 key。
func normUA(ua string) string {
	ua = strings.TrimSpace(ua)
	if len(ua) > 400 {
		ua = ua[:400]
	}
	return ua
}

// resolveLocked 决定本次请求归并到哪条记录(调用方需持有 d.mu)。
// 规则:一个 IP 只保留一条设备记录。
//   - 带 X-Device-Id:先按 dids 找回原记录(跨 IP 变化),否则并入该 IP 已有记录,
//     都没有才新建;
//   - 不带 X-Device-Id:并入该 IP 唯一/代表记录,都没有才按 IP 新建。
func (d *deviceRegistry) resolveLocked(ip, ua, did string) (key, id string) {
	ip = strings.TrimSpace(ip)
	did = strings.TrimSpace(did)
	if len(did) > 128 {
		did = did[:128]
	}
	if did != "" {
		if k, ok := d.dids[did]; ok {
			if rec, has := d.m[k]; has {
				return k, rec.ID
			}
			delete(d.dids, did)
		}
		if k, rec := d.pickByIPLocked(ip); rec != nil {
			d.dids[did] = k
			return k, rec.ID
		}
		key, id = deviceIdentity(ip, ua, did)
		d.dids[did] = key
		return key, id
	}
	if k, rec := d.pickByIPLocked(ip); rec != nil {
		return k, rec.ID
	}
	return deviceIdentity(ip, ua, "")
}

// pickByIPLocked 选同 IP 的代表记录:优先有上报名、最近活跃的一条。
func (d *deviceRegistry) pickByIPLocked(ip string) (string, *deviceInfo) {
	var bestKey string
	var best *deviceInfo
	for k, v := range d.m {
		if v.IP != ip {
			continue
		}
		if best == nil {
			best, bestKey = v, k
			continue
		}
		switch {
		case v.Name != "" && best.Name == "":
			best, bestKey = v, k
		case (v.Name != "") == (best.Name != "") && v.Last > best.Last:
			best, bestKey = v, k
		}
	}
	return bestKey, best
}

func (d *deviceRegistry) record(ip, ua, name, did string) {
	if ip == "" {
		return
	}
	ua = normUA(ua)
	name = strings.TrimSpace(name)
	if len(name) > 80 {
		name = name[:80]
	}
	now := time.Now().Unix()
	d.mu.Lock()
	defer d.mu.Unlock()
	key, id := d.resolveLocked(ip, ua, did)
	legacy := legacyDeviceID(ip, ua)
	// 服务端升级后的第一台旧客户端:把旧 ID 下的别名 / 禁止状态搬过来。
	if legacy != id {
		if _, ok := d.meta[id]; !ok {
			if m, ok := d.meta[legacy]; ok {
				d.meta[id] = m
				delete(d.meta, legacy)
				d.saveLocked()
			}
		}
	}
	di, ok := d.m[key]
	if !ok {
		di = &deviceInfo{Key: key, ID: id, IP: ip, UA: ua, First: now}
		d.m[key] = di
	}
	// 设备 ID 上报后,吸收同一 IP 上此前按 IP 归并的旧记录。
	if ipKey := "ip:" + ip; key != ipKey {
		if old, has := d.m[ipKey]; has {
			if old.First > 0 && (di.First == 0 || old.First < di.First) {
				di.First = old.First
			}
			di.Count += old.Count
			if m, has := d.meta[old.ID]; has {
				if _, exist := d.meta[id]; !exist {
					d.meta[id] = m
				}
				delete(d.meta, old.ID)
				d.saveLocked()
			}
			delete(d.m, ipKey)
		}
	}
	// 设备 ID 稳定归并后,IP / UA(含 App 版本)变化只更新展示,不新建设备。
	di.IP = ip
	di.UA = ua
	// 上报名随请求更新(客户端改名后即时生效);没有上报名时保留已有名称。
	if name != "" {
		di.Name = name
	}
	di.Last = now
	di.Count++
	if m, ok := d.meta[di.ID]; ok {
		di.Alias = m.Alias
		di.Blocked = m.Blocked
	}
	d.persistLocked(now, false)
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

// spaceIDFromUA 与 spaceDeviceOf 的兜底规则一致:没有 X-Device-Id 的客户端按规范化 UA 派生设备 ID。
func spaceIDFromUA(ua string) string {
	sum := sha256.Sum256([]byte("ua:" + canonicalUA(ua)))
	return hex.EncodeToString(sum[:6])
}

// canonicalID 把对话空间里的设备 ID 归一为设备管理记录 ID。
// 原始 X-Device-Id(dids 映射 / did: 归并键)、记录展示 ID 以及无上报 ID 的 UA 派生值
// 都视为同一台物理设备,用于把历史消息里的旧 ID 与设备管理记录合并、避免重复。
func (d *deviceRegistry) canonicalID(did string) (string, bool) {
	did = strings.TrimSpace(did)
	if did == "" {
		return "", false
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if key, ok := d.dids[did]; ok {
		if rec, has := d.m[key]; has {
			return rec.ID, true
		}
	}
	if rec, ok := d.m["did:"+did]; ok {
		return rec.ID, true
	}
	for _, rec := range d.m {
		if rec.ID == did {
			return rec.ID, true
		}
		if strings.HasPrefix(rec.Key, "ip:") && spaceIDFromUA(rec.UA) == did {
			return rec.ID, true
		}
	}
	if _, ok := d.meta[did]; ok {
		return did, true
	}
	if _, ok := d.meta[deviceRegistryID(did)]; ok {
		return deviceRegistryID(did), true
	}
	return "", false
}

// knownSpaceDevice 报告对话空间的某个设备 ID 是否已在设备管理里登记过。
func (d *deviceRegistry) knownSpaceDevice(did string) bool {
	_, ok := d.canonicalID(did)
	return ok
}

// peersDevices 返回设备管理里登记过的设备(供对话空间新建会话补全候选),
// 设备 ID 用对话空间可识别的原始 X-Device-Id(没有上报时回退 UA 派生 ID),
// 以便与历史消息里的 device_id、会话成员键保持一致;已被禁止的设备不列出。
func (d *deviceRegistry) peersDevices() []spacePeerDevice {
	d.mu.Lock()
	defer d.mu.Unlock()
	now := time.Now().Unix()
	out := make([]spacePeerDevice, 0, len(d.m))
	seen := map[string]bool{}
	for _, v := range d.m {
		if v.ID == "" {
			continue
		}
		if m, ok := d.meta[v.ID]; ok && m.Blocked {
			continue
		}
		sid := strings.TrimPrefix(v.Key, "did:")
		if sid == "" || sid == v.Key {
			sid = spaceIDFromUA(v.UA)
		}
		if seen[sid] {
			continue
		}
		seen[sid] = true
		name := v.Name
		if m, ok := d.meta[v.ID]; ok && m.Alias != "" {
			name = m.Alias
		}
		out = append(out, spacePeerDevice{
			ID:       sid,
			Name:     name,
			Platform: spacePlatform(v.UA),
			LastSeen: v.Last,
			Online:   now-v.Last <= int64(deviceOnlineWindow/time.Second),
		})
	}
	return out
}

// displayNameFor 返回某台设备当前应显示的来源名称:别名 > 客户端上报名称 > 空。
// 供对话空间等场景把历史消息里的旧名称替换成设备管理中的最新命名。
func (d *deviceRegistry) displayNameFor(did string) string {
	did = strings.TrimSpace(did)
	if did == "" {
		return ""
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if key, ok := d.dids[did]; ok {
		if rec, has := d.m[key]; has {
			if m, ok := d.meta[rec.ID]; ok && m.Alias != "" {
				return m.Alias
			}
			return rec.Name
		}
	}
	// 设备本次重启后尚未访问:按稳定 ID 从元数据里找回别名。
	_, id := deviceIdentity("", "", did)
	if m, ok := d.meta[id]; ok && m.Alias != "" {
		return m.Alias
	}
	return ""
}

// onlineFor 报告某台设备(按对话空间的设备 ID)当前是否在线。
// 口径与 list() 的 online 一致:最近一次访问在 deviceOnlineWindow 内。
func (d *deviceRegistry) onlineFor(did string) bool {
	did = strings.TrimSpace(did)
	if did == "" {
		return false
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	now := time.Now().Unix()
	if key, ok := d.dids[did]; ok {
		if rec, has := d.m[key]; has {
			return now-rec.Last <= int64(deviceOnlineWindow/time.Second)
		}
	}
	if rec, ok := d.m[deviceRegistryID(did)]; ok {
		return now-rec.Last <= int64(deviceOnlineWindow/time.Second)
	}
	return false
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
func (d *deviceRegistry) blocked(ip, ua, did string) bool {
	ua = normUA(ua)
	d.mu.Lock()
	defer d.mu.Unlock()
	_, id := d.resolveLocked(ip, ua, did)
	legacy := legacyDeviceID(ip, ua)
	return d.meta[id].Blocked || (legacy != id && d.meta[legacy].Blocked)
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
	d.saveLocked()
	d.mu.Unlock()
}

// deviceGateExemptPatterns 是「设备被拉黑时仍允许访问」的路径白名单。
//
// 显式登记(不是前缀通配):{x} 代表任意单段(按 / 分段匹配,不是字符串前缀)。
// 新增公开接口默认不豁免,必须在此登记,否则被拉黑的设备访问它会被 403 拒绝;
// route_test.go 里的棘轮测试会把 publicPaths / accessPublic 路由与本表交叉校验。
//
// 注意不要把受保护资源写进来:/api/dl/{ticket} 与 /api/sl/{ticket} 是一次性
// 下载票据的兑换口,票据本身虽是凭证,但兑换的是受保护文件,被拉黑的设备
// 不应借它把文件拿走,故一律不放行(与旧实现一致)。
var deviceGateExemptPatterns = []string{
	// 登录链路:设备被禁后用户仍需能登录进「设备管理」解禁自己
	// (App 侧表现为「登录不上」)。
	"/api/health",
	"/api/auth/status",
	"/api/auth/login",
	"/api/auth/me",
	"/api/setup/status",
	"/api/app/version",
	"/api/app/apk",
	"/api/app/server-version",
	"/api/app/server",
	// HTTPS 状态与证书指纹:配对页要在登录前展示指纹供用户核对。
	"/api/server/tls",
	// 证书下载:浏览器被自签证书拦住时,用户还没登录也得能拿到证书。
	"/api/server/tls/cert",
	// 配对入口本来就没经过设备门禁;S1 给公开接口统一挂 recordDevice 后,
	// 这里必须同步豁免,否则被禁设备连二维码都拿不到(和豁免登录同理)。
	"/api/pair",
	"/api/pair/{x}",
	// 分享 / 收集箱是给匿名访客的公开入口:既不该被黑名单挡住,也不该把
	// 路过点开链接的访客写进「设备管理」列表。
	"/api/share/{x}",
	"/api/share/{x}/raw",
	"/api/share/{x}/ticket",
	// 收集箱只公开「看说明」与「上传」两个动作。
	"/api/inbox/{x}",
	"/api/inbox/{x}/upload",
	// 局域网发现目前走 UDP 广播、没有 HTTP 路由;这里保留旧的豁免语义,
	// 以免将来真的加 /api/discover 接口时被门禁静默拦住。
	"/api/discover",
	"/api/discover/{x}",
}

// deviceGateReservedSegments 是各公开前缀下不能被 {x} 通配命中的保留段。
// 收集箱的 archive / discard 是需登录的管理接口(POST /api/inbox/archive、
// /api/inbox/discard),与公开入口 /api/inbox/{id} 共用前缀,不能因为共用
// 前缀就一起豁免设备门禁(防御纵深;旧实现也是显式排除这两个段的)。
// inbox id 是 randHex(6) 的 12 位十六进制,不会撞这两个保留段。
var deviceGateReservedSegments = map[string]map[string]bool{
	"/api/inbox": {"archive": true, "discard": true, "update": true, "restore": true, "qr": true, "file": true},
}

// deviceGateExempt 报告该路径是否豁免「设备禁止」校验。
// 只认 deviceGateExemptPatterns 里显式登记的模式,新增接口默认不豁免。
func deviceGateExempt(path string) bool {
	for _, p := range deviceGateExemptPatterns {
		if deviceGateMatch(p, path) {
			return true
		}
	}
	return false
}

// deviceGateMatch 判断 path 是否命中一条白名单模式。
// 模式按 / 分段匹配:{x} 代表任意单段(非空),其余段必须字面相等。
func deviceGateMatch(pattern, path string) bool {
	pSeg := strings.Split(strings.TrimPrefix(pattern, "/"), "/")
	qSeg := strings.Split(strings.TrimPrefix(path, "/"), "/")
	if len(pSeg) != len(qSeg) {
		return false
	}
	for i, seg := range pSeg {
		if len(seg) > 2 && seg[0] == '{' && seg[len(seg)-1] == '}' {
			if qSeg[i] == "" {
				return false
			}
			if deviceGateReserved("/"+strings.Join(pSeg[:i], "/"), qSeg[i]) {
				return false
			}
			continue
		}
		if seg != qSeg[i] {
			return false
		}
	}
	return true
}

// deviceGateReserved 报告该段是否属于该前缀的保留段(不被 {x} 通配命中)。
func deviceGateReserved(prefix, seg string) bool {
	reserved, ok := deviceGateReservedSegments[prefix]
	if !ok {
		return false
	}
	return reserved[seg]
}

// recordDevice middleware records every client touch (best effort).
func (s *Server) recordDevice(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// 登录 / 状态 / 配对 永远不被「设备禁止」拦截:设备被禁后用户仍需能登录
		// 进「设备管理」解禁,否则会把自己永久锁在门外(App 报「登录不上」)。
		if !deviceGateExempt(r.URL.Path) {
			ip, ua := clientIP(r), r.UserAgent()
			did := r.Header.Get("X-Device-Id")
			if s.devices.blocked(ip, ua, did) {
				writeErr(w, http.StatusForbidden, "此设备已被禁止访问")
				return
			}
			s.devices.record(ip, ua, r.Header.Get("X-Device-Name"), did)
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
