package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"image/png"
	"log"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

// discoveryPort is the UDP port used for lan discovery (probe + beacon).
// It sits next to the HTTP port (52780) so it is easy to remember/firewall.
// 刻意与上游 LinNAS(52701)错开,避免两套系统同机时互相应答。见 docs/COEXISTENCE.md。
const discoveryPort = 52781

// discoveryMagic is the probe payload an app/client sends to find the server.
const discoveryMagic = "LINNASPRO_DISCOVER"

// legacyDiscoveryMagic 是上游 LinNAS 的探测魔数。应答侧仍然宽容接受它
// (手写探测脚本 / 旧调试工具常硬编码旧魔数),但广播(beacon)只使用
// discoveryMagic,避免新版客户端把本机误认成 LinNAS。
const legacyDiscoveryMagic = "LINNAS_DISCOVER"

// discoveryActive 记录当前仍在运行的发现协程数(应答 + beacon)。
// 仅用于诊断与测试:关服后必须回到 0,用来证明 Stop/Close 之后没有残留协程。
// 用 atomic 而非普通 int,因为被测协程会在任意时刻增减它。
var discoveryActive atomic.Int32

// isDiscoveryProbe 判断收到的 UDP 报文是否是发现探测。
// 用 HasPrefix 是为了容忍 "LINNASPRO_DISCOVER:1" 这类带版本后缀的写法。
func isDiscoveryProbe(msg string) bool {
	msg = strings.TrimSpace(msg)
	return strings.HasPrefix(msg, discoveryMagic) || strings.HasPrefix(msg, legacyDiscoveryMagic)
}

// PairInfo is the payload handed to the phone (and encoded into the QR code).
type PairInfo struct {
	Name    string `json:"name"`
	Version string `json:"version"`
	Port    int    `json:"port"`
	// Scheme / TLSPort / Fingerprint 让配对页与二维码能直接给出 https 地址与证书指纹。
	Scheme      string `json:"scheme"`
	TLSPort     int    `json:"tlsPort,omitempty"`
	Fingerprint string `json:"fingerprint,omitempty"`
	IPs         []string `json:"ips"`
	URLs        []string `json:"urls"`
	// Token 只在「已登录后生成的配对二维码」里出现,值是**短时效配对码**(见 paircode.go),
	// 不是全局访问令牌;字段名沿用 token 只是为了兼容老版本 App 的二维码解析。
	Token string `json:"token,omitempty"`
	// Code 是同一枚配对码的规范字段名,新客户端应读它并 POST /api/pair/claim 换取会话。
	Code string `json:"code,omitempty"`
	// ExpiresIn 是配对码剩余有效秒数(0 表示这份 payload 不含凭据)。
	ExpiresIn int    `json:"expiresIn,omitempty"`
	URI       string `json:"uri"`
}

// primaryIP prefers a private LAN IPv4 (192.168./10./172.16-31) over others.
// Order: 192.168.* > 10.* > 172.16-31.* > anything else reachable.
// Link-local 169.254.* and CGNAT/VPN ranges are only used as a last resort.
func primaryIP() string {
	best := ""
	rank := func(ip string) int {
		switch {
		case strings.HasPrefix(ip, "192.168."):
			return 1
		case strings.HasPrefix(ip, "10."):
			return 2
		case strings.HasPrefix(ip, "172."):
			var b, c int
			fmt.Sscanf(ip, "172.%d.%d", &b, &c)
			if b >= 16 && b <= 31 {
				return 3
			}
			return 8
		case strings.HasPrefix(ip, "169.254."):
			return 9
		default:
			return 5
		}
	}
	bestRank := 99
	for _, ip := range localIPv4s() {
		if r := rank(ip); r < bestRank {
			bestRank = r
			best = ip
		}
	}
	if best != "" {
		return best
	}
	return "127.0.0.1"
}

// localIPv4s returns all non-loopback IPv4 addresses (dotted quad), ordered.
func localIPv4s() []string {
	var out []string
	ifaces, err := net.Interfaces()
	if err != nil {
		return out
	}
	for _, ifc := range ifaces {
		if ifc.Flags&net.FlagUp == 0 || ifc.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := ifc.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipnet, ok := a.(*net.IPNet)
			if !ok {
				continue
			}
			v4 := ipnet.IP.To4()
			if v4 == nil {
				continue
			}
			out = append(out, v4.String())
		}
	}
	return out
}

// PairInfoFor builds the pairing payload for a given advertised IP.
//
// 这份 payload **不含任何凭据**:它同时被局域网 UDP 广播(每 3 秒一次)、
// 公开的 GET /api/pair 与公开的 /pair 页使用,一旦带上令牌就等于把全站钥匙
// 撒到整个网段。要「扫码直连」请用 PairInfoForConnect(需已登录)。
func (s *Server) PairInfoFor(ip string) PairInfo {
	return s.pairInfo(ip, "", 0)
}

// PairInfoForConnect 生成带配对码的 payload(仅供已登录的配对页 / 引导页)。
// 配对码短时效、绑定签发者身份,首次当凭据使用时升级成正式会话
// (2.0 起会话令牌为全新随机串,配对码只作 24h 兼容别名)。
func (s *Server) PairInfoForConnect(ip, userID, username, role string) PairInfo {
	code := s.pairCodeStoreOf().Mint(userID, username, role, time.Now())
	return s.pairInfo(ip, code, int(pairCodeTTL/time.Second))
}

// pairInfo 是两种 payload 的共同骨架;code 为空表示这份 payload 不带凭据。
func (s *Server) pairInfo(ip, code string, expiresIn int) PairInfo {
	if ip == "" {
		ip = primaryIP()
	}
	ips := localIPv4s()
	// 让主地址排在最前,便于 UI/日志一致。
	ordered := make([]string, 0, len(ips))
	for _, v := range ips {
		if v == ip {
			ordered = append(ordered, v)
		}
	}
	for _, v := range ips {
		if v != ip {
			ordered = append(ordered, v)
		}
	}
	ips = ordered
	scheme := s.cfg.Scheme()
	publicPort := s.cfg.PublicPort()
	urls := make([]string, 0, len(ips))
	for _, v := range ips {
		urls = append(urls, fmt.Sprintf("%s://%s:%d", scheme, v, publicPort))
	}
	uri := fmt.Sprintf("linnas://pair?ip=%s&port=%d&name=%s",
		url.QueryEscape(ip), publicPort, url.QueryEscape("LinNasPro"))
	if s.cfg.TLSEnabled {
		uri += "&tls=1"
		if s.tls != nil {
			uri += "&fp=" + url.QueryEscape(s.tls.Fingerprint)
		}
	}
	if code != "" {
		// code 是新字段名;token 仅为兼容 2.4.x 及更早的 App——它们的二维码解析
		// 只认 token,并把值原样存成自己的凭据。两者是同一枚配对码,
		// 服务端会在首次使用时把它升级成正式会话(见 withToken)。
		uri += "&code=" + url.QueryEscape(code) + "&token=" + url.QueryEscape(code)
	}
	fp := ""
	if s.tls != nil {
		fp = s.tls.Fingerprint
	}
	return PairInfo{
		Name:        "LinNasPro",
		Version:     Version,
		Port:        s.cfg.Port,
		Scheme:      scheme,
		TLSPort:     s.cfg.TLSPortOrDefault(),
		Fingerprint: fp,
		IPs:         ips,
		URLs:        urls,
		Token:       code,
		Code:        code,
		ExpiresIn:   expiresIn,
		URI:         uri,
	}
}

// handlePairInfo returns the JSON pairing descriptor.
// 公开接口(新设备还没有凭据),因此**不含任何凭据**:只给地址 / 端口 / 证书指纹。
func (s *Server) handlePairInfo(w http.ResponseWriter, r *http.Request) {
	info := s.PairInfoFor(r.URL.Query().Get("ip"))
	writeJSON(w, http.StatusOK, info)
}

// pairQRSize 解析并夹取二维码边长(默认 320,范围 128–1024)。
func pairQRSize(r *http.Request) int {
	size := 320
	if v := r.URL.Query().Get("size"); v != "" {
		fmt.Sscanf(v, "%d", &size)
	}
	if size < 128 {
		size = 128
	}
	if size > 1024 {
		size = 1024
	}
	return size
}

func writePairQR(w http.ResponseWriter, uri string, size int) {
	png, err := qrcode.Encode(uri, qrcode.Medium, size)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	w.Header().Set("Content-Type", "image/png")
	// 每次渲染都可能生成新的配对码,绝不能被缓存。
	w.Header().Set("Cache-Control", "no-store")
	w.Write(png)
}

// handlePairQR renders a PNG QR code of the pairing URI (public, 不含凭据).
// 公开的 /pair 页用它「只填地址」,扫码后由 App 走正常登录。
// Query: ip (optional), size (optional, default 320, max 1024).
func (s *Server) handlePairQR(w http.ResponseWriter, r *http.Request) {
	info := s.PairInfoFor(r.URL.Query().Get("ip"))
	writePairQR(w, info.URI, pairQRSize(r))
}

// handlePairQRConnect renders a QR that carries a **short-lived pair code**
// (需已登录)。Web 管理端的「配对」页与首启引导页用它实现「扫码直连」。
// 每次请求都会新签一枚码,旧码不会因此失效(各自独立过期)。
func (s *Server) handlePairQRConnect(w http.ResponseWriter, r *http.Request) {
	// 开放模式(还没有任何用户 / 口令)下没有会话上下文,按单用户 admin 处理。
	userID, username, role := "", "admin", "admin"
	if u := userFrom(r); u != nil {
		userID, username, role = u.UserID, u.Username, u.Role
	}
	info := s.PairInfoForConnect(r.URL.Query().Get("ip"), userID, username, role)
	writePairQR(w, info.URI, pairQRSize(r))
}

// handlePairClaim 用一枚配对码换一个**全新**会话 token(POST /api/pair/claim)。
// 这是新客户端应走的路径:配对码因此真正是一次性的——换完即从池中删除,
// 且换出来的 token 与原码无关,截图 / 日志里出现过的码不可能再被复用。
func (s *Server) handlePairClaim(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Code string `json:"code"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	code := strings.TrimSpace(req.Code)
	if code == "" {
		// 兼容:老客户端可能把码放在 token 字段里。
		code = strings.TrimSpace(r.URL.Query().Get("token"))
	}
	e, ok := s.pairCodeStoreOf().Take(code, time.Now())
	if !ok {
		s.audit.Add(AuditEntry{Time: time.Now().Unix(), User: "", IP: clientIP(r), Action: "配对码无效", Method: "POST", Path: "/api/pair/claim", Status: http.StatusUnauthorized})
		writeErr(w, http.StatusUnauthorized, "配对码无效或已过期,请在服务端重新生成二维码")
		return
	}
	// 配对码可能是在「签发者账号被删掉」之前生成的(码本身只有 2 分钟寿命,
	// 但用户被删与码被消费之间只差几秒)。签发一个归属不明/已停用账号的会话
	// 等于给手机发一把当场就失效的钥匙——用户看到的是「配对成功,马上又掉登录」。
	// 这里先把身份核实一遍:账号还在且未被停用才继续。
	username, role, ok2 := s.auth.resolveSessionIdentity(e.userID, e.username, e.role)
	if !ok2 {
		s.audit.Add(AuditEntry{Time: time.Now().Unix(), User: "", IP: clientIP(r), Action: "配对码签发者已失效", Method: "POST", Path: "/api/pair/claim", Status: http.StatusUnauthorized})
		writeErr(w, http.StatusUnauthorized, "配对码对应的账号已不存在或已停用,请重新生成二维码")
		return
	}
	sess := s.auth.NewSession(e.userID, username, role, clientIP(r))
	s.audit.Add(AuditEntry{Time: time.Now().Unix(), User: sess.Username, IP: clientIP(r), Action: "配对登录", Method: "POST", Path: "/api/pair/claim", Status: http.StatusOK})
	writeJSON(w, http.StatusOK, map[string]any{
		"token": sess.Token, "username": sess.Username, "role": sess.Role,
		"expiresIn": int(s.auth.idle / time.Second),
		// 手机端配对成功后要一次写全套会话:默认密码标记决定要不要立刻弹改密,
		// multiUser 决定重启后是否走登录页(老客户端忽略这两个字段即可)。
		"mustChangePassword": s.auth.MustChangePasswordFor(e.userID),
		"multiUser":          s.auth.MultiUser(),
	})
}

// handlePairPage serves a tiny self-contained pairing page (QR + addresses).
// It is registered on the root mux (not under /api so it needs no token).
//
// 这一页是**公开**的,所以只给地址与「只填地址」的二维码:要「扫码直连」
// 必须到已登录的管理端「配对」页,那里才会签发短时效配对码。
func (s *Server) handlePairPage(w http.ResponseWriter, r *http.Request) {
	info := s.PairInfoFor(r.URL.Query().Get("ip"))
	var rows strings.Builder
	for i, u := range info.URLs {
		ip := info.IPs[i]
		mark := ""
		if ip == info.IPs[0] {
			mark = " <span class=\"tag\">推荐</span>"
		}
		rows.WriteString(fmt.Sprintf("<li><code>%s</code>%s</li>", u, mark))
	}
	if len(info.URLs) == 0 {
		rows.WriteString("<li><code>未检测到局域网地址</code></li>")
	}
	html := `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>LinNasPro 配对</title>
<style>
:root{color-scheme:dark}
body{margin:0;background:#0B0D11;color:#E9EDF5;font-family:system-ui,-apple-system,"Segoe UI",Roboto,"Helvetica Neue",Arial,"Noto Sans SC",sans-serif}
.wrap{max-width:560px;margin:0 auto;padding:28px 20px 48px}
h1{font-size:22px;margin:0 0 4px;letter-spacing:.02em}
.sub{color:#8A94A6;font-size:13px;margin:0 0 22px}
.card{background:#14181F;border:1px solid #2A323E;border-radius:18px;padding:20px;text-align:center}
.card img{width:100%;max-width:320px;height:auto;background:#fff;border-radius:12px;padding:10px}
.steps{color:#8A94A6;font-size:13px;line-height:1.8;margin:16px 0 0;text-align:left}
ul{list-style:none;padding:0;margin:18px 0 0}
li{background:#1C222C;border:1px solid #2A323E;border-radius:12px;padding:10px 12px;margin:8px 0;font-size:13px}
code{color:#79E2B6;font-size:13px}
.tag{color:#6EA8FE;font-size:11px;border:1px solid #6EA8FE33;border-radius:999px;padding:1px 7px;margin-left:6px}
.tip{color:#8A94A6;font-size:12px;line-height:1.7;margin:16px 0 0;text-align:left}
.tip b{color:#C8D2E0;font-weight:600}
</style></head><body><div class="wrap">
<h1>LinNasPro · 配对</h1>
<p class="sub">用手机 App 扫描下方二维码,或从列表里选择地址连接。无需手动输入 IP。</p>
<div class="card">
<img src="/api/pair/qr?size=320&ip=` + url.QueryEscape(info.IPs0()) + `" alt="配对二维码">
<p class="steps">① 手机打开 LinNasPro App<br>② 点「扫码配对」扫这张图<br>③ 按提示登录,或 App 自动发现后点选本机</p>
</div>
<p class="tip">这张二维码只包含服务器地址,不含登录凭据。要<b>扫码即直连</b>(免输密码),
请在已登录的管理端「设置 → 手机连接 → 配对」里生成二维码——那里的码 2 分钟内有效,过期需重新生成。</p>
<ul>` + rows.String() + `</ul>
</div></body></html>`
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.Write([]byte(html))
}

// IPs0 returns the first IP or empty.
func (p PairInfo) IPs0() string {
	if len(p.IPs) > 0 {
		return p.IPs[0]
	}
	return ""
}

// startDiscovery runs a UDP discovery responder and periodic beacon.
// Any client on the LAN can send the ASCII probe "LINNASPRO_DISCOVER" to
// UDP :52781 and gets back a JSON PairInfo unicast to its address; the
// server also broadcasts the same JSON every few seconds so clients that
// only listen can find it.
//
// 端口与魔数都刻意与上游 LinNAS(52701 / LINNAS_DISCOVER)错开,
// 详见 docs/COEXISTENCE.md。旧魔数仍被应答,但不再广播。
// 返回的 stop 用于关服时停掉应答与广播,并等待两个 goroutine 真正退出
// (WaitGroup 收尾),保证 Stop/Close 返回后不残留协程。
func (s *Server) startDiscovery() (stop func()) {
	var stopOnce sync.Once
	done := make(chan struct{})
	var wg sync.WaitGroup
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: discoveryPort})
	if err != nil {
		log.Printf("局域网发现: 无法监听 UDP %d: %v(将仅发送广播)", discoveryPort, err)
		conn = nil
	}
	if conn != nil {
		wg.Add(1)
		discoveryActive.Add(1)
		go func() {
			defer wg.Done()
			defer discoveryActive.Add(-1)
			buf := make([]byte, 512)
			for {
				n, addr, err := conn.ReadFromUDP(buf)
				if err != nil {
					// 关服时 stop() 会 Close 连接,这里据此退出。
					return
				}
				msg := strings.TrimSpace(string(buf[:n]))
				if isDiscoveryProbe(msg) {
					ip := primaryIP()
					if local := addr.IP.String(); !strings.HasPrefix(local, "127.") {
						// reply with the address the client can actually reach us on:
						// if we share a subnet, use our address on that subnet.
						if sameSubnet(addr.IP) != "" {
							ip = sameSubnet(addr.IP)
						}
					}
					payload, _ := json.Marshal(s.PairInfoFor(ip))
					conn.WriteToUDP(payload, addr)
				}
			}
		}()
		log.Printf("局域网发现: UDP 应答已启动 (端口 %d)", discoveryPort)
	}

	// Beacon every 3s to broadcast addresses.
	wg.Add(1)
	discoveryActive.Add(1)
	go func() {
		defer wg.Done()
		defer discoveryActive.Add(-1)
		send := func() {
			payload, _ := json.Marshal(s.PairInfoFor(primaryIP()))
			targets := [][4]byte{{255, 255, 255, 255}}
			for _, b := range broadcastIPv4() {
				targets = append(targets, [4]byte{b[0], b[1], b[2], b[3]})
			}
			for _, t := range targets {
				addr := &net.UDPAddr{IP: net.IPv4(t[0], t[1], t[2], t[3]), Port: discoveryPort}
				c, err := net.DialUDP("udp4", nil, addr)
				if err != nil {
					continue
				}
				c.Write(payload)
				c.Close()
			}
		}
		send()
		t := time.NewTicker(3 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-done:
				return
			case <-t.C:
				send()
			}
		}
	}()

	return func() {
		stopOnce.Do(func() {
			close(done)
			if conn != nil {
				_ = conn.Close()
			}
		})
		// 等待两个协程退出后再返回,确保关服后没有残留协程。
		// 重复调用 stop 也安全:sync.Once 只关一次,wg.Wait 可多次调用。
		wg.Wait()
	}
}

// sameSubnet returns our IPv4 address that shares a subnet with remote, or "".
func sameSubnet(remote net.IP) string {
	r4 := remote.To4()
	if r4 == nil {
		return ""
	}
	ifaces, err := net.Interfaces()
	if err != nil {
		return ""
	}
	for _, ifc := range ifaces {
		if ifc.Flags&net.FlagUp == 0 || ifc.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := ifc.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipnet, ok := a.(*net.IPNet)
			if !ok {
				continue
			}
			v4 := ipnet.IP.To4()
			if v4 == nil {
				continue
			}
			if ipnet.Contains(r4) {
				return v4.String()
			}
		}
	}
	return ""
}

// broadcastIPv4 returns subnet-directed broadcast addresses for up interfaces.
func broadcastIPv4() [][]byte {
	var out [][]byte
	ifaces, err := net.Interfaces()
	if err != nil {
		return out
	}
	for _, ifc := range ifaces {
		if ifc.Flags&net.FlagUp == 0 || ifc.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := ifc.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipnet, ok := a.(*net.IPNet)
			if !ok {
				continue
			}
			v4 := ipnet.IP.To4()
			if v4 == nil || len(ipnet.Mask) != 4 {
				continue
			}
			b := make([]byte, 4)
			for i := 0; i < 4; i++ {
				b[i] = v4[i] | ^ipnet.Mask[i]
			}
			out = append(out, b)
		}
	}
	return out
}

// pairPNG is a helper used by tests/CLI to render a QR to bytes.
func pairPNG(uri string, size int) ([]byte, error) {
	var buf bytes.Buffer
	q, err := qrcode.New(uri, qrcode.Medium)
	if err != nil {
		return nil, err
	}
	if err := png.Encode(&buf, q.Image(size)); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}
