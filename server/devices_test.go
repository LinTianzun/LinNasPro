package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestDeviceRegistryRecordName(t *testing.T) {
	d := newDeviceRegistry(t.TempDir())
	d.record("1.2.3.4", "Mozilla/5.0", "  My Phone  ", "")
	list := d.list()
	if len(list) != 1 {
		t.Fatalf("want 1 device, got %d", len(list))
	}
	if got := list[0]["name"]; got != "My Phone" {
		t.Fatalf("name = %v, want My Phone", got)
	}
	// 同名设备重复请求:更新上报名(改名即时生效),不新增条目。
	d.record("1.2.3.4", "Mozilla/5.0", "New Name", "")
	list = d.list()
	if len(list) != 1 {
		t.Fatalf("want 1 device after rename, got %d", len(list))
	}
	if got := list[0]["name"]; got != "New Name" {
		t.Fatalf("name after rename = %v, want New Name", got)
	}
	if got := list[0]["count"]; got != int64(2) {
		t.Fatalf("count = %v, want 2", got)
	}
}

func TestDeviceRegistryNameMax80(t *testing.T) {
	d := newDeviceRegistry(t.TempDir())
	long := strings.Repeat("a", 100)
	d.record("1.2.3.4", "UA", long, "")
	got := d.list()[0]["name"].(string)
	if len(got) != 80 {
		t.Fatalf("name length = %d, want 80", len(got))
	}
}

func TestDeviceRegistrySkipEmptyIP(t *testing.T) {
	d := newDeviceRegistry(t.TempDir())
	d.record("", "UA", "Name", "")
	if len(d.list()) != 0 {
		t.Fatalf("empty IP should not be recorded")
	}
}

func TestDeviceUpdatePersistsAliasAndBlock(t *testing.T) {
	dir := t.TempDir()
	d := newDeviceRegistry(dir)
	d.record("1.2.3.4", "UA", "", "")
	id := d.list()[0]["id"].(string)

	d.update(id, "客厅电视", true)
	if !d.blocked("1.2.3.4", "UA", "") {
		t.Fatalf("device should be blocked")
	}

	// 重新加载后别名与黑名单仍在(重启不丢)。
	d2 := newDeviceRegistry(dir)
	d2.record("1.2.3.4", "UA", "", "")
	it := d2.list()[0]
	if it["alias"] != "客厅电视" || it["blocked"] != true {
		t.Fatalf("meta not persisted: %+v", it)
	}

	d2.update(id, "", false)
	if d2.blocked("1.2.3.4", "UA", "") {
		t.Fatalf("device should be unblocked")
	}
}

func TestDeviceClearKeepsMeta(t *testing.T) {
	dir := t.TempDir()
	d := newDeviceRegistry(dir)
	d.record("1.2.3.4", "UA", "", "")
	id := d.list()[0]["id"].(string)
	d.update(id, "旧手机", true)

	d.clear()
	if len(d.list()) != 0 {
		t.Fatalf("access records should be cleared")
	}
	if !d.blocked("1.2.3.4", "UA", "") {
		t.Fatalf("blacklist should survive clear")
	}
}

// S1 回归:公开分享 / 收集箱 / 配对入口不受设备黑名单约束,也不会记录匿名访客。
// 修复前这三条路径没有 recordDevice,挂上统一公开链后必须同步豁免门禁。
func TestPublicAPIExemptFromDeviceGate(t *testing.T) {
	s := newPublicAPIServer(t)
	const ip, ua = "198.51.100.77", "Blocked-Browser/1.0"
	s.devices.update(deviceID(ip, ua), "被禁设备", true)
	if !s.devices.blocked(ip, ua, "") {
		t.Fatal("测试前置条件:该设备应已被禁止")
	}

	call := func(method, path string) int {
		req := httptest.NewRequest(method, path, nil)
		req.RemoteAddr = ip + ":1234"
		req.Header.Set("User-Agent", ua)
		rec := httptest.NewRecorder()
		s.Handler().ServeHTTP(rec, req)
		return rec.Code
	}

	for _, c := range []struct {
		method string
		path   string
	}{
		{http.MethodGet, "/api/share/nope"},
		{http.MethodGet, "/api/inbox/nope"},
		{http.MethodPost, "/api/inbox/nope/upload"},
		{http.MethodGet, "/api/pair"},
	} {
		if got := call(c.method, c.path); got == http.StatusForbidden {
			t.Fatalf("公开入口 %s %s 不应被设备门禁拦截, got %d", c.method, c.path, got)
		}
	}
	// 保留管理段不能被前缀豁免顺手放过:它们仍要登录会话 + 设备门禁。
	for _, path := range []string{"/api/inbox/archive", "/api/inbox/discard"} {
		if got := call(http.MethodPost, path); got != http.StatusForbidden {
			t.Fatalf("管理接口 %s 应仍被设备门禁拦截, got %d", path, got)
		}
	}
	// 被禁设备访问普通 API 仍应被挡,证明黑名单本身生效。
	if got := call(http.MethodGet, "/api/ls"); got != http.StatusForbidden {
		t.Fatalf("普通 API 应仍被设备门禁拦截, got %d", got)
	}
	// 匿名访客不应写进设备管理列表(列表里只有被禁前记录的那一条元数据)。
	if got := len(s.devices.list()); got != 0 {
		t.Fatalf("公开入口不应记录匿名访客设备, got %d 条", got)
	}
}

func TestCanonicalUAStripsAppVersion(t *testing.T) {
	a := canonicalUA("LinNasPro-Android/1.8.20 (Pixel 7; Android 14)")
	b := canonicalUA("LinNasPro-Android/1.8.25 (Pixel 7; Android 14)")
	if a != b {
		t.Fatalf("canonicalUA 未去掉版本号: %q vs %q", a, b)
	}
	if got := canonicalUA("Mozilla/5.0 (X11; Linux)"); got != "Mozilla/5.0 (X11; Linux)" {
		t.Fatalf("普通 UA 不应被改写: %q", got)
	}
}

func TestDeviceIdentityStableAcrossUAAndIP(t *testing.T) {
	k1, id1 := deviceIdentity("192.168.1.10", "LinNasPro-Android/1.8.20 (Pixel 7)", "abc123")
	k2, id2 := deviceIdentity("192.168.1.99", "LinNasPro-Android/1.8.25 (Pixel 7)", "abc123")
	if k1 != k2 || id1 != id2 {
		t.Fatalf("同一设备 ID 应归并: %q/%s vs %q/%s", k1, id1, k2, id2)
	}
}

func TestDeviceIdentityFallsBackToCanonicalUA(t *testing.T) {
	k1, id1 := deviceIdentity("10.0.0.2", "LinNasPro-Android/1.8.20 (Pixel 7)", "")
	k2, id2 := deviceIdentity("10.0.0.2", "LinNasPro-Android/1.8.25 (Pixel 7)", "")
	if k1 != k2 || id1 != id2 {
		t.Fatalf("旧客户端升级后不应新增设备: %q/%s vs %q/%s", k1, id1, k2, id2)
	}
}

func TestDeviceRegistryMergesByDeviceID(t *testing.T) {
	d := newDeviceRegistry(t.TempDir())
	d.record("192.168.1.10", "LinNasPro-Android/1.8.20 (Pixel 7)", "Pixel 7", "did-1")
	d.record("192.168.1.11", "LinNasPro-Android/1.8.25 (Pixel 7)", "Pixel 7", "did-1")
	list := d.list()
	if len(list) != 1 {
		t.Fatalf("设备应归并为 1 条,实际 %d 条: %+v", len(list), list)
	}
	if c, _ := list[0]["count"].(int64); c != 2 {
		t.Fatalf("访问次数应为 2,实际 %v", list[0]["count"])
	}
}

// 同一台手机上的 App、播放器、下载器(后两者没有 X-Device-Id)
// 必须合并成一台设备,而不是在列表里出现多条。
func TestDeviceRegistryMergesClientsByIP(t *testing.T) {
	d := newDeviceRegistry(t.TempDir())
	d.record("192.168.1.10", "LinNasPro-Android/1.8.27 (RMX5010)", "RMX5010", "did-phone")
	d.record("192.168.1.10", "LinNasPro-Android/1.8.27 (RMX5010)", "", "") // 播放器
	d.record("192.168.1.10", "okhttp/4.12.0", "", "")                      // 下载 / 缩略图
	d.record("192.168.1.10", "Mozilla/5.0 (Linux; Android 14) Chrome/120", "", "")
	list := d.list()
	if len(list) != 1 {
		t.Fatalf("同一 IP 的客户端应归并为 1 条,实际 %d 条: %+v", len(list), list)
	}
	if list[0]["name"] != "RMX5010" {
		t.Fatalf("应保留上报的设备名,实际 %v", list[0]["name"])
	}
}

// 对话空间按设备 ID 取展示名:别名优先于客户端上报名,重启后未访问也能取到。
func TestDeviceRegistryDisplayNameFor(t *testing.T) {
	dir := t.TempDir()
	d := newDeviceRegistry(dir)
	d.record("192.168.1.10", "LinNasPro-Android/1.8.27 (RMX5010)", "RMX5010", "did-phone")
	id := d.list()[0]["id"].(string)
	d.update(id, "林知雨的手机", false)

	if got := d.displayNameFor("did-phone"); got != "林知雨的手机" {
		t.Fatalf("displayNameFor = %q, want 别名", got)
	}
	if got := d.displayNameFor("did-unknown"); got != "" {
		t.Fatalf("未知设备应返回空,实际 %q", got)
	}

	// 重启后设备尚未访问:仍能按稳定 ID 找回别名。
	d2 := newDeviceRegistry(dir)
	if got := d2.displayNameFor("did-phone"); got != "林知雨的手机" {
		t.Fatalf("重启后 displayNameFor = %q, want 别名", got)
	}
}

// 同一台机器上的 App 与浏览器各自上报不同的设备 ID,仍应归并为一台。
func TestDeviceRegistryMergesDifferentDidsOnSameIP(t *testing.T) {
	d := newDeviceRegistry(t.TempDir())
	d.record("192.168.1.10", "LinNasPro-Android/1.8.27 (RMX5010)", "RMX5010", "did-app")
	d.record("192.168.1.10", "Mozilla/5.0 (Linux; Android 14) Chrome/120", "Chrome · Android", "did-web")
	list := d.list()
	if len(list) != 1 {
		t.Fatalf("同 IP 的 App 与浏览器应归并为 1 条,实际 %d 条: %+v", len(list), list)
	}
}

// 无设备 ID 的请求先到时按 IP 建记录;后续带设备 ID 的请求要吸收它。
func TestDeviceRegistryAbsorbsIPRecordWhenDidAppears(t *testing.T) {
	d := newDeviceRegistry(t.TempDir())
	d.record("192.168.1.10", "okhttp/4.12.0", "", "")
	if got := len(d.list()); got != 1 {
		t.Fatalf("初始应有 1 条,实际 %d", got)
	}
	d.record("192.168.1.10", "LinNasPro-Android/1.8.27 (RMX5010)", "RMX5010", "did-phone")
	list := d.list()
	if len(list) != 1 {
		t.Fatalf("设备 ID 出现后应吸收旧记录,实际 %d 条: %+v", len(list), list)
	}
	if list[0]["name"] != "RMX5010" {
		t.Fatalf("应更新为上报的设备名,实际 %v", list[0]["name"])
	}
	if c, _ := list[0]["count"].(int64); c != 2 {
		t.Fatalf("访问次数应累计为 2,实际 %v", list[0]["count"])
	}
}

// 被禁设备仍可登录:否则用户无法进「设备管理」解禁自己(App 侧表现为「登录不上」)。
func TestDeviceGateExemptsLogin(t *testing.T) {
	for _, p := range []string{
		"/api/auth/login", "/api/auth/status", "/api/auth/me", "/api/health",
		"/api/setup/status", "/api/app/version", "/api/pair/qr", "/api/discover/scan",
		// 配对页要在登录前展示 HTTPS 证书指纹,被禁设备也得能取到
		"/api/server/tls",
	} {
		if !deviceGateExempt(p) {
			t.Fatalf("%s 应豁免设备禁止校验", p)
		}
	}
	for _, p := range []string{"/api/files", "/api/backup/report", "/api/upload/init"} {
		if deviceGateExempt(p) {
			t.Fatalf("%s 不应豁免", p)
		}
	}
}

// 公开入口按显式登记豁免:匿名访客用的分享 / 收集箱、一次性下载票据不放行。
func TestDeviceGateExemptPatterns(t *testing.T) {
	for _, p := range []string{
		"/api/pair",
		"/api/pair/qr",
		"/api/pair/claim",
		"/api/share/xxx",
		"/api/share/xxx/raw",
		"/api/share/xxx/ticket",
		"/api/inbox/xxx",
		"/api/inbox/xxx/upload",
		"/api/discover/scan",
	} {
		if !deviceGateExempt(p) {
			t.Fatalf("%s 应豁免设备禁止校验", p)
		}
	}
	for _, p := range []string{
		// 收集箱的管理动作需登录,不能因共用前缀就一起豁免(防御纵深)
		"/api/inbox/xxx/archive",
		"/api/inbox/xxx/discard",
		// 「扫码直连」二维码必须已登录才能签发
		"/api/pair/qr/connect",
		// 下载票据属于受保护资源,被拉黑的设备不应兑换下载
		"/api/dl/xxx",
		"/api/sl/xxx",
	} {
		if deviceGateExempt(p) {
			t.Fatalf("%s 不应豁免", p)
		}
	}
}

// 通配只认单段:多一级路径不会被 {x} 命中。
func TestDeviceGateWildcardSingleSegment(t *testing.T) {
	for _, p := range []string{
		"/api/share/xxx/extra",
		"/api/inbox/xxx/upload/extra",
		"/api/pair/qr/extra",
	} {
		if deviceGateExempt(p) {
			t.Fatalf("%s 多一级路径不应命中单段通配", p)
		}
	}
}

// 白名单是显式登记的:未登记的接口默认不豁免(防止将来新增接口静默漏门禁)。
func TestDeviceGateUnlistedPathNotExempt(t *testing.T) {
	for _, p := range []string{
		"/api/files",
		"/api/backup/report",
		"/api/upload/init",
		"/api/inbox",
		"/api/inbox/archive",
		"/api/shares",
		"/api/space/messages",
	} {
		if deviceGateExempt(p) {
			t.Fatalf("%s 未登记到白名单,不应豁免", p)
		}
	}
}
