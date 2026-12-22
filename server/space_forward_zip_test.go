package main

import (
	"archive/zip"
	"bytes"
	"io"
	"net/http"
	"net/url"
	"os"
	"testing"
	"time"
)

// ============================================================
//  task-16 新增能力:设备成员键、同账号设备会话、转发、批量删除、附件打包 zip。
//  复用 space_conversations_test.go / space_test.go 的 helper。
// ============================================================

// 1) 成员键解析:账号 key 含冒号(id:u1)、设备 ID 含冒号,必须右拆。
func TestSpaceParseMemberDeviceKey(t *testing.T) {
	acct := "id:u1"
	dev := "9f0cab12"
	key := spaceDeviceMemberKey(acct, dev)
	if key != "dev:id:u1:9f0cab12" {
		t.Fatalf("设备成员键构造异常: %q", key)
	}
	ga, gd, isDev := spaceParseMember(key)
	if !isDev || ga != acct || gd != dev {
		t.Fatalf("设备成员键解析异常: acct=%q dev=%q isDev=%v", ga, gd, isDev)
	}
	// 普通账号成员。
	pa, pd, pdev := spaceParseMember("id:u1")
	if pdev || pa != "id:u1" || pd != "" {
		t.Fatalf("普通成员解析异常: acct=%q dev=%q isDev=%v", pa, pd, pdev)
	}
}

// 2) 设备会话:成员设备可见,同账号非成员设备 403,其他账号 403。
func TestSpaceDeviceConversationIsolation(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")
	akey := convKey(t, s, "alice")

	// 先让 dev-a / dev-b 在 self 会话产生消息,使 accountDeviceExists 成立。
	convSend(t, s, alice, "", "seed-a", "dev-a")
	convSend(t, s, alice, "", "seed-b", "dev-b")

	// 以 dev-a 身份创建设备会话,成员显式列出 dev-b(dev-a 自动加入)。
	rec := convDo(t, alice, http.MethodPost, "/api/space/conversations",
		map[string]any{"kind": "device", "members": []string{spaceDeviceMemberKey(akey, "dev-b")}, "title": "设备"},
		"dev-a", s.handleSpaceCreateConversation)
	if rec.Code != http.StatusOK {
		t.Fatalf("创建设备会话失败: %d %s", rec.Code, rec.Body.String())
	}
	var conv spaceConversation
	decodeJSON(t, rec, &conv)
	if conv.Kind != "device" {
		t.Fatalf("设备会话 kind 异常: %+v", conv)
	}

	m1 := convSend(t, s, alice, conv.ID, "来自A", "dev-a")

	// dev-b 是成员 → 可见 dev-a 的消息。
	rec = convDo(t, alice, http.MethodGet, "/api/space/messages?conv="+url.QueryEscape(conv.ID), nil, "dev-b", s.handleSpaceMessages)
	if rec.Code != http.StatusOK {
		t.Fatalf("成员设备拉取失败: %d %s", rec.Code, rec.Body.String())
	}
	var list struct {
		Messages []spaceMessage `json:"messages"`
	}
	decodeJSON(t, rec, &list)
	if len(list.Messages) != 1 || list.Messages[0].Seq != m1.Seq {
		t.Fatalf("成员设备应看到消息: %+v", list.Messages)
	}

	// 同账号非成员设备 dev-c → 403(拉取与发送)。
	rec = convDo(t, alice, http.MethodGet, "/api/space/messages?conv="+url.QueryEscape(conv.ID), nil, "dev-c", s.handleSpaceMessages)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("非成员设备拉取应 403, got %d %s", rec.Code, rec.Body.String())
	}
	rec = convDo(t, alice, http.MethodPost, "/api/space/messages", map[string]any{"conv": conv.ID, "text": "x"}, "dev-c", s.handleSpaceSend)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("非成员设备发送应 403, got %d %s", rec.Code, rec.Body.String())
	}

	// 其他账号 bob 访问 → 403。
	rec = convDo(t, bob, http.MethodGet, "/api/space/messages?conv="+url.QueryEscape(conv.ID), nil, "dev-x", s.handleSpaceMessages)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("其他账号访问设备会话应 403, got %d %s", rec.Code, rec.Body.String())
	}
}

// 2b) /api/space/peers 里 self=true 的账号也列出自己的设备(带 id/name/platform)。
func TestSpacePeersSelfDevices(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	convSend(t, s, alice, "", "seed-a", "dev-a")
	convSend(t, s, alice, "", "seed-b", "dev-b")

	rec := convDo(t, alice, http.MethodGet, "/api/space/peers", nil, "dev-a", s.handleSpacePeers)
	if rec.Code != http.StatusOK {
		t.Fatalf("拉取 peers 失败: %d %s", rec.Code, rec.Body.String())
	}
	var out struct {
		Accounts []struct {
			Key     string `json:"key"`
			Self    bool   `json:"self"`
			Devices []struct {
				ID       string `json:"id"`
				Name     string `json:"name"`
				Platform string `json:"platform"`
			} `json:"devices"`
		} `json:"accounts"`
	}
	decodeJSON(t, rec, &out)
	selfIdx := -1
	for i := range out.Accounts {
		if out.Accounts[i].Self {
			selfIdx = i
			break
		}
	}
	if selfIdx < 0 {
		t.Fatal("peers 应包含 self=true 的账号")
	}
	ids := map[string]bool{}
	for _, d := range out.Accounts[selfIdx].Devices {
		ids[d.ID] = true
	}
	if !ids["dev-a"] || !ids["dev-b"] {
		t.Fatalf("self 账号应列出自己的设备 dev-a/dev-b, got %+v", out.Accounts[selfIdx].Devices)
	}
}

// 2c) 设备管理里改过别名后,「新建会话」里列出的设备要显示别名(而不是消息表里的旧名)。
func TestSpacePeersUsesDeviceAlias(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	convSend(t, s, alice, "", "seed-a", "dev-a")

	// 在设备管理里给 dev-a 起别名(模拟用户在「设备管理」页改名)。
	s.devices.record("192.168.1.10", "LinNasPro-Android/2.4.79 (RMX5010)", "RMX5010", "dev-a")
	s.devices.update(deviceRegistryID("dev-a"), "林知雨的手机", false)

	rec := convDo(t, alice, http.MethodGet, "/api/space/peers", nil, "dev-a", s.handleSpacePeers)
	if rec.Code != http.StatusOK {
		t.Fatalf("拉取 peers 失败: %d %s", rec.Code, rec.Body.String())
	}
	var out struct {
		Accounts []struct {
			Self    bool `json:"self"`
			Devices []struct {
				ID   string `json:"id"`
				Name string `json:"name"`
			} `json:"devices"`
		} `json:"accounts"`
	}
	decodeJSON(t, rec, &out)
	found := false
	for _, acc := range out.Accounts {
		for _, d := range acc.Devices {
			if d.ID != "dev-a" {
				continue
			}
			found = true
			if d.Name != "林知雨的手机" {
				t.Fatalf("dev-a 在 peers 里应显示别名「林知雨的手机」,实际 %q", d.Name)
			}
		}
	}
	if !found {
		t.Fatalf("peers 里应列出 dev-a,实际 %+v", out.Accounts)
	}
}

// 2d) /api/space/peers 的设备带 online 字段:刚访问过的设备 online=true,
// 从未在设备管理里记录过的设备 online=false(侧栏在线绿点依赖它)。
func TestSpacePeersDeviceOnline(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	convSend(t, s, alice, "", "seed-a", "dev-a")
	convSend(t, s, alice, "", "seed-b", "dev-b")

	// 只有 dev-a 在设备管理里留下过近期访问记录。
	s.devices.record("192.168.1.10", "LinNasPro-Android/2.4.96 (RMX5010)", "RMX5010", "dev-a")

	rec := convDo(t, alice, http.MethodGet, "/api/space/peers", nil, "dev-a", s.handleSpacePeers)
	if rec.Code != http.StatusOK {
		t.Fatalf("拉取 peers 失败: %d %s", rec.Code, rec.Body.String())
	}
	var out struct {
		Accounts []struct {
			Devices []struct {
				ID     string `json:"id"`
				Online bool   `json:"online"`
			} `json:"devices"`
		} `json:"accounts"`
	}
	decodeJSON(t, rec, &out)
	got := map[string]bool{}
	for _, acc := range out.Accounts {
		for _, d := range acc.Devices {
			got[d.ID] = d.Online
		}
	}
	if !got["dev-a"] {
		t.Fatalf("dev-a 近期访问过,online 应为 true, got %+v", got)
	}
	if got["dev-b"] {
		t.Fatalf("dev-b 从未上报访问,online 应为 false, got %+v", got)
	}
}

// 2e) /api/space/peers 按设备管理归一化去重:同一台设备的历史消息 ID 与登记记录只出现一次;
// 仅登记过、从未发过消息的设备也能出现在自己的设备列表里并用于创建设备会话。
func TestSpacePeersDedupeAndRegistryDevices(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	akey := convKey(t, s, "alice")
	convSend(t, s, alice, "", "seed-a", "dev-a")
	convSend(t, s, alice, "", "seed-b", "dev-b")

	// dev-b 在设备管理里登记过;dev-new 只在设备管理里登记、从未发过消息。
	s.devices.record("192.168.1.10", "LinNasPro-Android/2.4.96 (RMX5010)", "RMX5010", "dev-b")
	s.devices.record("192.168.1.20", "LinNasPro-Android/2.4.96 (23046RP50C)", "23046RP50C", "dev-new")

	rec := convDo(t, alice, http.MethodGet, "/api/space/peers", nil, "dev-a", s.handleSpacePeers)
	if rec.Code != http.StatusOK {
		t.Fatalf("拉取 peers 失败: %d %s", rec.Code, rec.Body.String())
	}
	var out struct {
		Accounts []struct {
			Self    bool `json:"self"`
			Devices []struct {
				ID   string `json:"id"`
				Name string `json:"name"`
			} `json:"devices"`
		} `json:"accounts"`
	}
	decodeJSON(t, rec, &out)
	var self []string
	for _, acc := range out.Accounts {
		if !acc.Self {
			continue
		}
		for _, d := range acc.Devices {
			self = append(self, d.ID)
		}
	}
	count := map[string]int{}
	for _, id := range self {
		count[id]++
	}
	if count["dev-b"] != 1 {
		t.Fatalf("dev-b 应合并为一条(原始 ID 与登记 ID 不重复), got %v", self)
	}
	if count[deviceRegistryID("dev-b")] != 0 {
		t.Fatalf("登记展示 ID 不应与已有消息设备重复出现, got %v", self)
	}
	if count["dev-new"] != 1 {
		t.Fatalf("只登记未发消息的设备也应出现在我的设备里, got %v", self)
	}

	// 选择仅登记过的设备创建设备会话应成功,而不是报「设备尚未在使用对话空间」。
	crec := convDo(t, alice, http.MethodPost, "/api/space/conversations",
		map[string]any{"kind": "device", "members": []string{spaceDeviceMemberKey(akey, "dev-new")}, "title": "设备"},
		"dev-a", s.handleSpaceCreateConversation)
	if crec.Code != http.StatusOK {
		t.Fatalf("用设备管理登记的设备创建设备会话失败: %d %s", crec.Code, crec.Body.String())
	}
}

// attachToMessage 为某条消息造一条真实文件附件。
func attachToMessage(t *testing.T, s *Server, owner string, seq int64, id, name, content string) {
	t.Helper()
	sp := s.spaceStore()
	if err := os.WriteFile(sp.filePath(id), []byte(content), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := sp.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, vpath, created)
		VALUES(?, ?, ?, ?, ?, ?, '', '', ?)`,
		id, owner, seq, name, len(content), "text/plain", time.Now().Unix()); err != nil {
		t.Fatal(err)
	}
}

//  3. 转发:同 self 会话内转发,body 原样、reply_* 置空、附件字节复制到新路径、计入配额;
//     非本人消息转发 403。
func TestSpaceForwardMessages(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")
	akey := convKey(t, s, "alice")

	orig := convSend(t, s, alice, "", "原始消息", "dev-a")
	attachToMessage(t, s, akey, orig.Seq, "att-orig", "a.txt", "hello-world")

	rec := convDo(t, alice, http.MethodPost, "/api/space/messages/forward",
		map[string]any{"fromConv": "", "toConv": "", "seqs": []int64{orig.Seq}}, "dev-a", s.handleSpaceForward)
	if rec.Code != http.StatusOK {
		t.Fatalf("转发失败: %d %s", rec.Code, rec.Body.String())
	}
	var out struct {
		Messages []spaceMessage `json:"messages"`
	}
	decodeJSON(t, rec, &out)
	if len(out.Messages) != 1 {
		t.Fatalf("应转发 1 条, got %d", len(out.Messages))
	}
	m := out.Messages[0]
	if m.Seq == orig.Seq || m.Text != "原始消息" || m.ReplyTo != 0 || m.ReplyText != "" {
		t.Fatalf("转发消息内容异常: %+v", m)
	}
	if len(m.Attachments) != 1 {
		t.Fatalf("应复制 1 个附件, got %d", len(m.Attachments))
	}
	na := m.Attachments[0]
	if na.ID == "att-orig" || na.Name != "a.txt" {
		t.Fatalf("附件应新建: %+v", na)
	}
	sp := s.spaceStore()
	got, err := os.ReadFile(sp.filePath(na.ID))
	if err != nil || string(got) != "hello-world" {
		t.Fatalf("转发附件字节缺失/不符: err=%v got=%q", err, string(got))
	}
	// 原附件仍在。
	if _, err := os.Stat(sp.filePath("att-orig")); err != nil {
		t.Fatalf("原附件不应被删除: %v", err)
	}

	// bob 不能转发 alice 的消息。
	rec = convDo(t, bob, http.MethodPost, "/api/space/messages/forward",
		map[string]any{"fromConv": "", "toConv": "", "seqs": []int64{orig.Seq}}, "dev-b", s.handleSpaceForward)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("非本人消息转发应 403, got %d %s", rec.Code, rec.Body.String())
	}
}

// 4) 批量删除:返回 {ok:true, deleted:[...]};旧单条协议保持 {ok:true};非本人消息 403。
func TestSpaceDeleteBatch(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")

	m1 := convSend(t, s, alice, "", "一", "dev-a")
	m2 := convSend(t, s, alice, "", "二", "dev-a")
	m3 := convSend(t, s, alice, "", "三", "dev-a")

	rec := convDo(t, alice, http.MethodPost, "/api/space/messages/delete",
		map[string]any{"seqs": []int64{m1.Seq, m2.Seq}, "conv": ""}, "dev-a", s.handleSpaceDelete)
	if rec.Code != http.StatusOK {
		t.Fatalf("批量删除失败: %d %s", rec.Code, rec.Body.String())
	}
	var del struct {
		OK      bool    `json:"ok"`
		Deleted []int64 `json:"deleted"`
	}
	decodeJSON(t, rec, &del)
	if !del.OK || len(del.Deleted) != 2 {
		t.Fatalf("批量删除结果异常: %+v", del)
	}

	// 只剩 m3。
	rec = convDo(t, alice, http.MethodGet, "/api/space/messages", nil, "dev-a", s.handleSpaceMessages)
	var list struct {
		Messages []spaceMessage `json:"messages"`
	}
	decodeJSON(t, rec, &list)
	if len(list.Messages) != 1 || list.Messages[0].Seq != m3.Seq {
		t.Fatalf("批量删除后剩余消息异常: %+v", list.Messages)
	}

	// 旧单条协议 {seq} 仍返回 {ok:true}。
	rec = convDo(t, alice, http.MethodPost, "/api/space/messages/delete",
		map[string]any{"seq": m3.Seq}, "dev-a", s.handleSpaceDelete)
	if rec.Code != http.StatusOK {
		t.Fatalf("旧单条删除失败: %d %s", rec.Code, rec.Body.String())
	}
	var single map[string]any
	decodeJSON(t, rec, &single)
	if single["ok"] != true {
		t.Fatalf("旧单条删除应 ok:true, got %+v", single)
	}

	// bob 删除 alice 的消息 → 403。
	m4 := convSend(t, s, alice, "", "四", "dev-a")
	rec = convDo(t, bob, http.MethodPost, "/api/space/messages/delete",
		map[string]any{"seqs": []int64{m4.Seq}, "conv": ""}, "dev-b", s.handleSpaceDelete)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("非本人批量删除应 403, got %d %s", rec.Code, rec.Body.String())
	}
}

// 5) 附件打包 zip:直出 application/zip、按 seqs 顺序、重名加 (1) 去重;无附件 404。
func TestSpaceAttachmentsZip(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	akey := convKey(t, s, "alice")

	m1 := convSend(t, s, alice, "", "带附件1", "dev-a")
	m2 := convSend(t, s, alice, "", "带附件2", "dev-a")
	attachToMessage(t, s, akey, m1.Seq, "zip-a", "a.txt", "AAA")
	attachToMessage(t, s, akey, m2.Seq, "zip-b", "a.txt", "BBB")

	rec := convDo(t, alice, http.MethodPost, "/api/space/attachments/zip",
		map[string]any{"conv": "", "seqs": []int64{m1.Seq, m2.Seq}}, "dev-a", s.handleSpaceAttachmentsZip)
	if rec.Code != http.StatusOK {
		t.Fatalf("打包失败: %d %s", rec.Code, rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); ct != "application/zip" {
		t.Fatalf("Content-Type 异常: %q", ct)
	}
	if cd := rec.Header().Get("Content-Disposition"); !bytes.Contains([]byte(cd), []byte(`filename="space-self-`)) {
		t.Fatalf("Content-Disposition 异常: %q", cd)
	}
	raw := rec.Body.Bytes()
	zr, err := zip.NewReader(bytes.NewReader(raw), int64(len(raw)))
	if err != nil {
		t.Fatalf("响应不是合法 zip: %v", err)
	}
	if len(zr.File) != 2 {
		t.Fatalf("zip 条目数应为 2, got %d", len(zr.File))
	}
	if zr.File[0].Name != "a.txt" || zr.File[1].Name != "a (1).txt" {
		t.Fatalf("重名去重异常: %q, %q", zr.File[0].Name, zr.File[1].Name)
	}
	read := func(f *zip.File) string {
		rc, err := f.Open()
		if err != nil {
			t.Fatal(err)
		}
		defer rc.Close()
		b, _ := io.ReadAll(rc)
		return string(b)
	}
	if read(zr.File[0]) != "AAA" || read(zr.File[1]) != "BBB" {
		t.Fatalf("zip 内容/顺序异常: %q, %q", read(zr.File[0]), read(zr.File[1]))
	}

	// 无附件 → 404。
	plain := convSend(t, s, alice, "", "纯文本", "dev-a")
	rec = convDo(t, alice, http.MethodPost, "/api/space/attachments/zip",
		map[string]any{"conv": "", "seqs": []int64{plain.Seq}}, "dev-a", s.handleSpaceAttachmentsZip)
	if rec.Code != http.StatusNotFound {
		t.Fatalf("无附件应 404, got %d %s", rec.Code, rec.Body.String())
	}
}
