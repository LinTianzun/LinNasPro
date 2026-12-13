package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"strconv"
	"strings"
	"testing"
	"time"
)

// ============================================================
//  对话空间多会话(会话 / 成员 / 签名附件 / 审计 / 限流)的 HTTP handler 测试。
//  说明:直接调用 handler(而非走 s.Handler())，因为新路由由 lead 在 routes.go
//  统一注册，本文件只验证 server 侧 handler 的语义与权限边界。
// ============================================================

func newConvTestServer(t *testing.T) *Server {
	t.Helper()
	s := newSpaceTestServer(t)
	for _, u := range []struct{ name, role string }{
		{"alice", "user"}, {"bob", "user"}, {"carol", "user"}, {"dave", "user"}, {"root", "admin"},
	} {
		if _, err := s.auth.CreateUser(u.name, "pw-123456", u.role); err != nil {
			t.Fatalf("CreateUser(%s): %v", u.name, err)
		}
	}
	return s
}

func convSession(t *testing.T, s *Server, name string) *Session {
	t.Helper()
	u := s.auth.findByName(name)
	if u == nil {
		t.Fatalf("测试账号不存在: %s", name)
	}
	return &Session{UserID: u.ID, Username: u.Username, Role: u.Role}
}

func convKey(t *testing.T, s *Server, name string) string {
	t.Helper()
	u := s.auth.findByName(name)
	if u == nil {
		t.Fatalf("测试账号不存在: %s", name)
	}
	return "id:" + u.ID
}

// convDo 以某个账号身份直接调用 handler。
func convDo(t *testing.T, ses *Session, method, target string, body any, device string, fn http.HandlerFunc) *httptest.ResponseRecorder {
	t.Helper()
	var rdr io.Reader
	if body != nil {
		raw, err := json.Marshal(body)
		if err != nil {
			t.Fatal(err)
		}
		rdr = bytes.NewReader(raw)
	}
	req := httptest.NewRequest(method, target, rdr)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	req.Header.Set("User-Agent", "convtest")
	if device != "" {
		req.Header.Set("X-Device-Id", device)
	}
	if ses != nil {
		req = req.WithContext(withUser(req.Context(), ses))
	}
	rec := httptest.NewRecorder()
	fn(rec, req)
	return rec
}

func convCreate(t *testing.T, s *Server, ses *Session, kind string, members []string, title string) spaceConversation {
	t.Helper()
	rec := convDo(t, ses, http.MethodPost, "/api/space/conversations",
		map[string]any{"kind": kind, "members": members, "title": title}, "", s.handleSpaceCreateConversation)
	if rec.Code != http.StatusOK {
		t.Fatalf("创建会话失败: %d %s", rec.Code, rec.Body.String())
	}
	var c spaceConversation
	decodeJSON(t, rec, &c)
	return c
}

func convSend(t *testing.T, s *Server, ses *Session, conv, text, device string) spaceMessage {
	t.Helper()
	rec := convDo(t, ses, http.MethodPost, "/api/space/messages",
		map[string]any{"conv": conv, "text": text}, device, s.handleSpaceSend)
	if rec.Code != http.StatusOK {
		t.Fatalf("发送消息失败: %d %s", rec.Code, rec.Body.String())
	}
	var m spaceMessage
	decodeJSON(t, rec, &m)
	return m
}

// seedConvAttachment 在存储层造一条附件(带一个真实文件),供签名/下载/审计测试使用。
func seedConvAttachment(t *testing.T, s *Server, owner, id, content string) {
	t.Helper()
	sp := s.spaceStore()
	if err := os.WriteFile(sp.filePath(id), []byte(content), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := sp.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, vpath, created)
		VALUES(?, ?, 0, ?, ?, ?, '', '', ?)`, id, owner, "a.txt", len(content), "text/plain", time.Now().Unix()); err != nil {
		t.Fatal(err)
	}
}

// 1) 旧消息(conv_id 为空)按账号解析为 self 会话,可通过消息列表与会话列表读到。
func TestSpaceConvLegacyMessagesBelongToSelf(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	aliceKey := convKey(t, s, "alice")

	convSend(t, s, alice, "", "旧会话消息", "dev-a")

	rec := convDo(t, alice, http.MethodGet, "/api/space/messages", nil, "dev-a", s.handleSpaceMessages)
	if rec.Code != http.StatusOK {
		t.Fatalf("拉取 self 消息失败: %d %s", rec.Code, rec.Body.String())
	}
	var list struct {
		Messages []spaceMessage `json:"messages"`
		Latest   int64          `json:"latest"`
	}
	decodeJSON(t, rec, &list)
	if len(list.Messages) != 1 || list.Messages[0].Text != "旧会话消息" {
		t.Fatalf("self 会话应包含旧消息: %+v", list.Messages)
	}

	rec = convDo(t, alice, http.MethodGet, "/api/space/conversations", nil, "", s.handleSpaceConversations)
	if rec.Code != http.StatusOK {
		t.Fatalf("会话列表失败: %d %s", rec.Code, rec.Body.String())
	}
	var cl struct {
		Items []spaceConversation `json:"items"`
	}
	decodeJSON(t, rec, &cl)
	if len(cl.Items) == 0 {
		t.Fatal("会话列表应包含隐式 self 会话")
	}
	self := cl.Items[0]
	if self.ID != "self:"+aliceKey || self.Kind != "self" {
		t.Fatalf("self 会话标识异常: %+v", self)
	}
	if self.Last == nil || self.Last.Text != "旧会话消息" {
		t.Fatalf("self 会话 last 摘要异常: %+v", self.Last)
	}
}

// 2) 非成员访问会话消息返回 403。
func TestSpaceConvNonMemberForbidden(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")
	carol := convSession(t, s, "carol")

	conv := convCreate(t, s, alice, "direct", []string{convKey(t, s, "bob")}, "")

	rec := convDo(t, carol, http.MethodGet, "/api/space/messages?conv="+url.QueryEscape(conv.ID), nil, "", s.handleSpaceMessages)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("非成员拉取应 403, got %d %s", rec.Code, rec.Body.String())
	}
	rec = convDo(t, carol, http.MethodPost, "/api/space/messages",
		map[string]any{"conv": conv.ID, "text": "偷偷发"}, "", s.handleSpaceSend)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("非成员发送应 403, got %d %s", rec.Code, rec.Body.String())
	}
	// 成员 bob 可发。
	convSend(t, s, bob, conv.ID, "我是成员", "")
}

// 3) direct 会话幂等:同两人无论谁发起、无论重复几次,id 都一样;单聊选多人报错。
func TestSpaceConvDirectIdempotent(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")

	bobKey := convKey(t, s, "bob")
	c1 := convCreate(t, s, alice, "direct", []string{bobKey}, "")
	c2 := convCreate(t, s, alice, "direct", []string{bobKey}, "")
	if c1.ID != c2.ID {
		t.Fatalf("direct 重复创建 id 不一致: %s vs %s", c1.ID, c2.ID)
	}
	if want := directConvID(convKey(t, s, "alice"), bobKey); c1.ID != want {
		t.Fatalf("direct id = %s, want %s", c1.ID, want)
	}
	c3 := convCreate(t, s, bob, "direct", []string{convKey(t, s, "alice")}, "")
	if c3.ID != c1.ID {
		t.Fatalf("反向发起应命中同一会话: %s vs %s", c3.ID, c1.ID)
	}

	rec := convDo(t, alice, http.MethodPost, "/api/space/conversations",
		map[string]any{"kind": "direct", "members": []string{convKey(t, s, "bob"), convKey(t, s, "carol")}}, "", s.handleSpaceCreateConversation)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("单聊选多人应 400, got %d %s", rec.Code, rec.Body.String())
	}
}

// 4) 群聊:成员完整、创建者为 owner;仅 owner 可改标题;成员均可发消息。
func TestSpaceConvGroupMembersAndOwner(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")
	aliceKey := convKey(t, s, "alice")

	conv := convCreate(t, s, alice, "group", []string{convKey(t, s, "bob"), convKey(t, s, "carol")}, "项目群")
	if conv.Kind != "group" || len(conv.Members) != 3 {
		t.Fatalf("群会话成员数异常: %+v", conv)
	}
	foundAlice := false
	for _, m := range conv.Members {
		if m.Key == aliceKey {
			foundAlice = m.IsMe
		}
	}
	if !foundAlice {
		t.Fatalf("创建者应为成员且 IsMe=true: %+v", conv.Members)
	}

	// 非 owner 改标题 403。
	rec := convDo(t, bob, http.MethodPost, "/api/space/conversations/update",
		map[string]any{"id": conv.ID, "title": "bob 乱改"}, "", s.handleSpaceUpdateConversation)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("非 owner 改标题应 403, got %d %s", rec.Code, rec.Body.String())
	}
	// owner 改标题成功。
	rec = convDo(t, alice, http.MethodPost, "/api/space/conversations/update",
		map[string]any{"id": conv.ID, "title": "新群名"}, "", s.handleSpaceUpdateConversation)
	if rec.Code != http.StatusOK {
		t.Fatalf("owner 改标题失败: %d %s", rec.Code, rec.Body.String())
	}
	var updated spaceConversation
	decodeJSON(t, rec, &updated)
	if updated.Title != "新群名" {
		t.Fatalf("标题未更新: %q", updated.Title)
	}
	// 成员可发消息。
	convSend(t, s, bob, conv.ID, "群消息", "")
}

// 5) 签名附件:正确签名可下载,过期/篡改一律 403。
func TestSpaceConvAttachmentSignature(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	sp := s.spaceStore()
	id := "fa-sigtest01"
	seedConvAttachment(t, s, convKey(t, s, "alice"), id, "hello-signature")

	exp := time.Now().Add(time.Hour).Unix()
	sig := sp.signAttachment(id, exp)
	target := "/api/space/attachment?id=" + id + "&exp=" + strconv.FormatInt(exp, 10) + "&sig=" + sig
	rec := convDo(t, alice, http.MethodGet, target, nil, "", s.handleSpaceAttachment)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "hello-signature") {
		t.Fatalf("正确签名应可下载, got %d %s", rec.Code, rec.Body.String())
	}

	// 过期:用过去的 exp 正常签名,verify 通过但时间已过 -> 403 过期。
	oldExp := time.Now().Add(-time.Minute).Unix()
	oldSig := sp.signAttachment(id, oldExp)
	rec = convDo(t, alice, http.MethodGet,
		"/api/space/attachment?id="+id+"&exp="+strconv.FormatInt(oldExp, 10)+"&sig="+oldSig, nil, "", s.handleSpaceAttachment)
	if rec.Code != http.StatusForbidden || !strings.Contains(rec.Body.String(), "过期") {
		t.Fatalf("过期签名应 403 且提示过期, got %d %s", rec.Code, rec.Body.String())
	}

	// 篡改:改动签名首字符。
	tampered := sig
	if tampered[0] == 'a' {
		tampered = "b" + tampered[1:]
	} else {
		tampered = "a" + tampered[1:]
	}
	rec = convDo(t, alice, http.MethodGet,
		"/api/space/attachment?id="+id+"&exp="+strconv.FormatInt(exp, 10)+"&sig="+tampered, nil, "", s.handleSpaceAttachment)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("篡改签名应 403, got %d %s", rec.Code, rec.Body.String())
	}
}

// 6) 下载审计:合法下载写 space_downloads(账号/ip/ua);普通用户仅见自己,管理员见全量。
func TestSpaceConvDownloadAudit(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	root := convSession(t, s, "root")
	sp := s.spaceStore()
	aliceKey := convKey(t, s, "alice")
	id := "fa-audit01"
	seedConvAttachment(t, s, aliceKey, id, "audit-bytes")

	exp := time.Now().Add(time.Hour).Unix()
	sig := sp.signAttachment(id, exp)
	rec := convDo(t, alice, http.MethodGet,
		"/api/space/attachment?id="+id+"&exp="+strconv.FormatInt(exp, 10)+"&sig="+sig, nil, "", s.handleSpaceAttachment)
	if rec.Code != http.StatusOK {
		t.Fatalf("下载附件失败: %d %s", rec.Code, rec.Body.String())
	}

	var cnt int
	if err := sp.db.QueryRow(`SELECT COUNT(*) FROM space_downloads
		WHERE attachment = ? AND account = ? AND ua = ? AND ip <> ''`, id, aliceKey, "convtest").Scan(&cnt); err != nil {
		t.Fatal(err)
	}
	if cnt != 1 {
		t.Fatalf("应写入 1 条下载审计(含 ip/ua), got %d", cnt)
	}

	// 造一条 bob 的下载记录,验证普通用户/管理员可见范围。
	sp.recordDownload("fa-otheracc", "id:bob", "1.2.3.4", "bobua")

	rec = convDo(t, alice, http.MethodGet, "/api/space/downloads", nil, "", s.handleSpaceDownloads)
	if rec.Code != http.StatusOK {
		t.Fatalf("普通用户读下载记录失败: %d %s", rec.Code, rec.Body.String())
	}
	var mine struct {
		Items []spaceDownloadRecord `json:"items"`
	}
	decodeJSON(t, rec, &mine)
	if len(mine.Items) == 0 {
		t.Fatal("普通用户至少应看到自己的下载记录")
	}
	for _, it := range mine.Items {
		if it.Account != aliceKey {
			t.Fatalf("普通用户不应看到他人下载记录: %+v", it)
		}
	}

	rec = convDo(t, root, http.MethodGet, "/api/space/downloads", nil, "", s.handleSpaceDownloads)
	if rec.Code != http.StatusOK {
		t.Fatalf("管理员读下载记录失败: %d %s", rec.Code, rec.Body.String())
	}
	var all struct {
		Items []spaceDownloadRecord `json:"items"`
	}
	decodeJSON(t, rec, &all)
	if len(all.Items) < 2 {
		t.Fatalf("管理员应看到全量下载记录, got %d", len(all.Items))
	}
}

// 7) 发送限流:每账号 60s 内 60 条,第 61 条返回 429 且带 retryAfter。
func TestSpaceConvSendRateLimit(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")

	for i := 0; i < spaceSendLimit; i++ {
		convSend(t, s, alice, "", "刷屏"+strconv.Itoa(i), "")
	}
	rec := convDo(t, alice, http.MethodPost, "/api/space/messages",
		map[string]any{"text": "超限"}, "", s.handleSpaceSend)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("第 %d 条应 429, got %d %s", spaceSendLimit+1, rec.Code, rec.Body.String())
	}
	var e struct {
		Error      string `json:"error"`
		RetryAfter int    `json:"retryAfter"`
	}
	decodeJSON(t, rec, &e)
	if e.RetryAfter <= 0 || !strings.Contains(e.Error, "频繁") {
		t.Fatalf("429 响应应带 retryAfter 与中文错误: %+v", e)
	}
}

// 8) status.unreadByConv 与会话未读一致:发 3 条 -> 未读 3,标记已读 -> 0。
func TestSpaceConvUnreadByConv(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")

	conv := convCreate(t, s, alice, "direct", []string{convKey(t, s, "bob")}, "")
	var last spaceMessage
	for i := 0; i < 3; i++ {
		last = convSend(t, s, alice, conv.ID, "未读"+strconv.Itoa(i), "alice-dev")
	}

	rec := convDo(t, bob, http.MethodGet, "/api/space/status", nil, "bob-dev", s.handleSpaceStatus)
	if rec.Code != http.StatusOK {
		t.Fatalf("读取 status 失败: %d %s", rec.Code, rec.Body.String())
	}
	var st spaceStatus
	decodeJSON(t, rec, &st)
	if st.UnreadByConv[conv.ID] != 3 {
		t.Fatalf("unreadByConv[%s] = %d, want 3", conv.ID, st.UnreadByConv[conv.ID])
	}

	rec = convDo(t, bob, http.MethodPost, "/api/space/read",
		map[string]any{"conv": conv.ID, "seq": last.Seq}, "bob-dev", s.handleSpaceRead)
	if rec.Code != http.StatusOK {
		t.Fatalf("标记已读失败: %d %s", rec.Code, rec.Body.String())
	}
	var st2 spaceStatus
	decodeJSON(t, rec, &st2)
	if st2.UnreadByConv[conv.ID] != 0 {
		t.Fatalf("标记已读后 unreadByConv[%s] = %d, want 0", conv.ID, st2.UnreadByConv[conv.ID])
	}
}

// 9) 单机模式(无账号)创建会话返回 400 中文错误。
func TestSpaceConvSingleMachineRejected(t *testing.T) {
	s := newSpaceTestServer(t) // 不建任何账号 -> MultiUser()==false
	rec := convDo(t, nil, http.MethodPost, "/api/space/conversations",
		map[string]any{"kind": "group", "members": []string{"name:bob"}}, "", s.handleSpaceCreateConversation)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("单机模式创建会话应 400, got %d %s", rec.Code, rec.Body.String())
	}
	if !strings.Contains(rec.Body.String(), "单机") {
		t.Fatalf("应返回中文单机模式提示: %s", rec.Body.String())
	}
}
