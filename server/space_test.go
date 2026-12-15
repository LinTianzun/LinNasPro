package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

// newSpaceTestServer 创建带临时数据目录的服务端,并在测试结束时关闭数据库
// (否则 Windows 上 TempDir 清理会因文件占用失败)。
func newSpaceTestServer(t *testing.T) *Server {
	t.Helper()
	s := NewServer(&Config{DataDir: t.TempDir()})
	t.Cleanup(func() {
		s.uploads.closeAll()
		if s.space != nil {
			_ = s.space.Close()
		}
	})
	return s
}

// spaceReq 发起一次对话空间相关的 HTTP 请求并返回响应。
func spaceReq(t *testing.T, h http.Handler, method, path string, body []byte) *httptest.ResponseRecorder {
	t.Helper()
	return spaceDeviceReq(t, h, method, path, body, "")
}

func spaceDeviceReq(t *testing.T, h http.Handler, method, path string, body []byte, deviceID string) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(method, path, bytes.NewReader(body))
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if deviceID != "" {
		req.Header.Set("X-Device-Id", deviceID)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func decodeJSON(t *testing.T, rec *httptest.ResponseRecorder, dst any) {
	t.Helper()
	if err := json.Unmarshal(rec.Body.Bytes(), dst); err != nil {
		t.Fatalf("响应不是合法 JSON: %v, body=%s", err, rec.Body.String())
	}
}

func TestSpaceSendListAndIdempotency(t *testing.T) {
	s := newSpaceTestServer(t)
	h := s.Handler()

	rec := spaceReq(t, h, http.MethodPost, "/api/space/messages",
		[]byte(`{"text":"你好","clientId":"c-1"}`))
	if rec.Code != http.StatusOK {
		t.Fatalf("发送失败: %d %s", rec.Code, rec.Body.String())
	}
	var first spaceMessage
	decodeJSON(t, rec, &first)
	if first.Seq <= 0 || first.Text != "你好" || first.Kind != "text" {
		t.Fatalf("消息字段异常: %+v", first)
	}

	// 相同 clientId 重试必须返回同一条消息,不产生重复。
	rec = spaceReq(t, h, http.MethodPost, "/api/space/messages",
		[]byte(`{"text":"你好","clientId":"c-1"}`))
	var again spaceMessage
	decodeJSON(t, rec, &again)
	if again.Seq != first.Seq {
		t.Fatalf("clientId 幂等失效: %d != %d", again.Seq, first.Seq)
	}

	rec = spaceReq(t, h, http.MethodPost, "/api/space/messages",
		[]byte(`{"text":"第二条","clientId":"c-2"}`))
	var second spaceMessage
	decodeJSON(t, rec, &second)

	rec = spaceReq(t, h, http.MethodGet, "/api/space/messages", nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("拉取失败: %d %s", rec.Code, rec.Body.String())
	}
	var list struct {
		Messages []spaceMessage `json:"messages"`
		Latest   int64          `json:"latest"`
	}
	decodeJSON(t, rec, &list)
	if len(list.Messages) != 2 || list.Latest != second.Seq {
		t.Fatalf("列表异常: %+v", list)
	}

	// 增量游标只返回 after 之后的消息。
	rec = spaceReq(t, h, http.MethodGet, "/api/space/messages?after="+spaceItoa(first.Seq), nil)
	decodeJSON(t, rec, &list)
	if len(list.Messages) != 1 || list.Messages[0].Seq != second.Seq {
		t.Fatalf("增量拉取异常: %+v", list.Messages)
	}
}

func TestSpaceAttachmentUploadSendAndDownload(t *testing.T) {
	s := newSpaceTestServer(t)
	h := s.Handler()

	rec := spaceReq(t, h, http.MethodPost, "/api/space/upload/init",
		[]byte(`{"name":"notes.txt","size":5,"mime":"text/plain"}`))
	if rec.Code != http.StatusOK {
		t.Fatalf("init 失败: %d %s", rec.Code, rec.Body.String())
	}
	var initResp struct {
		UploadID string `json:"uploadId"`
	}
	decodeJSON(t, rec, &initResp)
	if initResp.UploadID == "" {
		t.Fatal("init 未返回 uploadId")
	}

	rec = spaceReq(t, h, http.MethodPost,
		"/api/upload/chunk?id="+initResp.UploadID+"&offset=0", []byte("hello"))
	if rec.Code != http.StatusOK {
		t.Fatalf("chunk 失败: %d %s", rec.Code, rec.Body.String())
	}

	rec = spaceReq(t, h, http.MethodPost, "/api/upload/complete",
		[]byte(`{"uploadId":"`+initResp.UploadID+`"}`))
	if rec.Code != http.StatusOK {
		t.Fatalf("complete 失败: %d %s", rec.Code, rec.Body.String())
	}
	var completeResp struct {
		Attachment spaceAttachment `json:"attachment"`
	}
	decodeJSON(t, rec, &completeResp)
	att := completeResp.Attachment
	if att.ID == "" || att.Size != 5 || att.Name != "notes.txt" {
		t.Fatalf("附件元数据异常: %+v", att)
	}

	rec = spaceReq(t, h, http.MethodPost, "/api/space/messages",
		[]byte(`{"text":"文件来了","attachments":["`+att.ID+`"]}`))
	if rec.Code != http.StatusOK {
		t.Fatalf("带附件发送失败: %d %s", rec.Code, rec.Body.String())
	}
	var msg spaceMessage
	decodeJSON(t, rec, &msg)
	if len(msg.Attachments) != 1 || msg.Kind != "file" {
		t.Fatalf("消息附件异常: %+v", msg)
	}

	rec = spaceReq(t, h, http.MethodGet, "/api/space/attachment?id="+att.ID, nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("下载失败: %d %s", rec.Code, rec.Body.String())
	}
	if rec.Body.String() != "hello" {
		t.Fatalf("下载内容异常: %q", rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); !strings.HasPrefix(ct, "text/plain") {
		t.Fatalf("Content-Type 异常: %q", ct)
	}

	// 附件已被消息占用后不能再次关联。
	rec = spaceReq(t, h, http.MethodPost, "/api/space/messages",
		[]byte(`{"text":"重复","attachments":["`+att.ID+`"]}`))
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("已使用附件应被拒绝, got %d %s", rec.Code, rec.Body.String())
	}
}

func TestSpaceDeleteRemovesMessageAndAttachment(t *testing.T) {
	s := newSpaceTestServer(t)
	h := s.Handler()

	rec := spaceReq(t, h, http.MethodPost, "/api/space/upload/init",
		[]byte(`{"name":"a.bin","size":3,"mime":"application/octet-stream"}`))
	var initResp struct {
		UploadID string `json:"uploadId"`
	}
	decodeJSON(t, rec, &initResp)
	spaceReq(t, h, http.MethodPost, "/api/upload/chunk?id="+initResp.UploadID+"&offset=0", []byte("abc"))
	rec = spaceReq(t, h, http.MethodPost, "/api/upload/complete",
		[]byte(`{"uploadId":"`+initResp.UploadID+`"}`))
	var completeResp struct {
		Attachment spaceAttachment `json:"attachment"`
	}
	decodeJSON(t, rec, &completeResp)

	rec = spaceReq(t, h, http.MethodPost, "/api/space/messages",
		[]byte(`{"attachments":["`+completeResp.Attachment.ID+`"]}`))
	var msg spaceMessage
	decodeJSON(t, rec, &msg)

	rec = spaceReq(t, h, http.MethodPost, "/api/space/messages/delete",
		[]byte(`{"seq":`+spaceItoa(msg.Seq)+`}`))
	if rec.Code != http.StatusOK {
		t.Fatalf("删除失败: %d %s", rec.Code, rec.Body.String())
	}
	rec = spaceReq(t, h, http.MethodGet, "/api/space/messages", nil)
	var list struct {
		Messages []spaceMessage `json:"messages"`
	}
	decodeJSON(t, rec, &list)
	if len(list.Messages) != 0 {
		t.Fatalf("删除后仍有消息: %+v", list.Messages)
	}
	rec = spaceReq(t, h, http.MethodGet, "/api/space/attachment?id="+completeResp.Attachment.ID, nil)
	if rec.Code != http.StatusNotFound {
		t.Fatalf("删除后附件应 404, got %d", rec.Code)
	}
}

func TestSpaceStoreIsolatesAccounts(t *testing.T) {
	st, err := openSpaceStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	if _, err := st.send("id:a", "a 的消息", "", "", nil, spaceDevice{}, 0); err != nil {
		t.Fatal(err)
	}
	if _, err := st.send("id:b", "b 的消息", "", "", nil, spaceDevice{}, 0); err != nil {
		t.Fatal(err)
	}
	aMsgs, _, err := st.list("id:a", 0, 0, 50)
	if err != nil {
		t.Fatal(err)
	}
	if len(aMsgs) != 1 || aMsgs[0].Text != "a 的消息" {
		t.Fatalf("账号隔离失效: %+v", aMsgs)
	}
	bMsgs, _, err := st.list("id:b", 0, 0, 50)
	if err != nil {
		t.Fatal(err)
	}
	if len(bMsgs) != 1 || bMsgs[0].Text != "b 的消息" {
		t.Fatalf("账号隔离失效: %+v", bMsgs)
	}
}

func TestSpaceReplyAndSearch(t *testing.T) {
	st, err := openSpaceStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	first, err := st.send("id:a", "原始消息 关于 山与海", "小林", "", nil, spaceDevice{}, 0)
	if err != nil {
		t.Fatal(err)
	}
	reply, err := st.send("id:a", "收到", "阿青", "", nil, spaceDevice{}, first.Seq)
	if err != nil {
		t.Fatal(err)
	}
	if reply.ReplyTo != first.Seq || reply.ReplySender != "小林" ||
		!strings.Contains(reply.ReplyText, "山与海") {
		t.Fatalf("引用快照不正确: %+v", reply)
	}
	if _, err := st.send("id:a", "引用不存在的消息", "", "", nil, spaceDevice{}, 9999); !errors.Is(err, errSpaceReplyMissing) {
		t.Fatalf("不存在的引用应报错, got %v", err)
	}
	// 其他账号不能引用本账号消息。
	if _, err := st.send("id:b", "越权引用", "", "", nil, spaceDevice{}, first.Seq); !errors.Is(err, errSpaceReplyMissing) {
		t.Fatalf("跨账号引用应报错, got %v", err)
	}

	hits, err := st.search("id:a", "山与海", 20)
	if err != nil {
		t.Fatal(err)
	}
	if len(hits) != 1 || hits[0].Seq != first.Seq {
		t.Fatalf("正文搜索未命中: %+v", hits)
	}
	if hits, _ := st.search("id:b", "山与海", 20); len(hits) != 0 {
		t.Fatalf("搜索必须按账号隔离: %+v", hits)
	}
}

func TestSpaceShareFileIsLinkOnly(t *testing.T) {
	st, err := openSpaceStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	msg, err := st.shareFile("id:a", "/lib1/movie.mkv", "movie.mkv", 5<<30,
		"video/x-matroska", "小林", "", spaceDevice{})
	if err != nil {
		t.Fatal(err)
	}
	if len(msg.Attachments) != 1 || msg.Attachments[0].VPath != "/lib1/movie.mkv" {
		t.Fatalf("分享附件应保留 vpath: %+v", msg.Attachments)
	}
	att, err := st.attachment("id:a", msg.Attachments[0].ID)
	if err != nil || att.VPath != "/lib1/movie.mkv" {
		t.Fatalf("读取分享附件失败: %+v %v", att, err)
	}
	// 链接附件不复制文件,也不计入配额。
	stt, err := st.status("id:a", "", 10<<30, 6<<30, 0)
	if err != nil {
		t.Fatal(err)
	}
	if stt.AttachmentBytes != 0 {
		t.Fatalf("分享文件不应计入占用: %d", stt.AttachmentBytes)
	}
	ids, err := st.delete("id:a", msg.Seq)
	if err != nil {
		t.Fatal(err)
	}
	if len(ids) != 0 {
		t.Fatalf("删除分享消息不应返回待删文件: %v", ids)
	}
}

func TestSpaceBrokerFiltersByOwner(t *testing.T) {
	b := newSpaceBroker()
	a := b.subscribe("id:a")
	other := b.subscribe("id:b")
	b.publish("id:a", "message", 7)
	select {
	case ev := <-a.ch:
		if ev.Type != "message" || ev.Seq != 7 {
			t.Fatalf("unexpected event: %+v", ev)
		}
	case <-time.After(time.Second):
		t.Fatal("订阅者未收到事件")
	}
	select {
	case ev := <-other.ch:
		t.Fatalf("其他账号不应收到事件: %+v", ev)
	default:
	}
	b.unsubscribe(a)
}

func spaceItoa(v int64) string { return strconv.FormatInt(v, 10) }

// TestSpaceDeviceRecorded 校验消息会记录发送端,供 Web/Android 区分左右与来源。
func TestSpaceDeviceRecorded(t *testing.T) {
	s := newSpaceTestServer(t)
	h := s.Handler()

	req := httptest.NewRequest(http.MethodPost, "/api/space/messages",
		strings.NewReader(`{"text":"来自手机","clientId":"dev-1"}`))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("User-Agent", "LinNasPro-Android/1.8.27 (RMX5010; Android 14)")
	req.Header.Set("X-Device-Id", "did-phone")
	req.Header.Set("X-Device-Name", "RMX5010")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("发送失败: %d %s", rec.Code, rec.Body.String())
	}
	var msg spaceMessage
	decodeJSON(t, rec, &msg)
	if msg.DeviceID != "did-phone" || msg.DeviceName != "RMX5010" || msg.Platform != "Android" {
		t.Fatalf("发送端记录异常: %+v", msg)
	}

	// 浏览器请求没有设备 ID 时,按 UA 派生稳定标识并识别为 PC。
	req = httptest.NewRequest(http.MethodPost, "/api/space/messages",
		strings.NewReader(`{"text":"来自电脑","clientId":"dev-2"}`))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120 Safari/537.36")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var webMsg spaceMessage
	decodeJSON(t, rec, &webMsg)
	if webMsg.DeviceID == "" || webMsg.Platform != "PC" || webMsg.DeviceName == "" {
		t.Fatalf("浏览器发送端记录异常: %+v", webMsg)
	}
}

func TestSpaceUnreadCursorPerDeviceAndMonotonic(t *testing.T) {
	s := newSpaceTestServer(t)
	h := s.Handler()
	send := func(device, text string) spaceMessage {
		t.Helper()
		body, _ := json.Marshal(map[string]string{"text": text, "clientId": device + "-" + text})
		rec := spaceDeviceReq(t, h, http.MethodPost, "/api/space/messages", body, device)
		if rec.Code != http.StatusOK {
			t.Fatalf("发送失败: %d %s", rec.Code, rec.Body.String())
		}
		var msg spaceMessage
		decodeJSON(t, rec, &msg)
		return msg
	}
	status := func(device string) spaceStatus {
		t.Helper()
		rec := spaceDeviceReq(t, h, http.MethodGet, "/api/space/status", nil, device)
		if rec.Code != http.StatusOK {
			t.Fatalf("状态失败: %d %s", rec.Code, rec.Body.String())
		}
		var st spaceStatus
		decodeJSON(t, rec, &st)
		return st
	}

	first := send("phone", "第一条")
	if got := status("phone").Unread; got != 0 {
		t.Fatalf("发送端不应有自己的未读: %d", got)
	}
	if got := status("web"); got.Unread != 1 || got.Latest != first.Seq {
		t.Fatalf("另一设备未读异常: %+v", got)
	}
	second := send("web", "第二条")
	if got := status("web").Unread; got != 0 {
		t.Fatalf("Web 发送后应全部已读: %d", got)
	}
	if got := status("phone").Unread; got != 1 {
		t.Fatalf("手机只应有 Web 新消息未读: %d", got)
	}

	read := func(device string, seq int64) spaceStatus {
		t.Helper()
		body, _ := json.Marshal(map[string]int64{"seq": seq})
		rec := spaceDeviceReq(t, h, http.MethodPost, "/api/space/read", body, device)
		if rec.Code != http.StatusOK {
			t.Fatalf("已读失败: %d %s", rec.Code, rec.Body.String())
		}
		var st spaceStatus
		decodeJSON(t, rec, &st)
		return st
	}
	if got := read("phone", first.Seq); got.Unread != 1 {
		t.Fatalf("读到第一条后仍应有第二条未读: %+v", got)
	}
	if got := read("phone", second.Seq+1000); got.Unread != 0 || got.ReadSeq != second.Seq {
		t.Fatalf("已读序号应钳制到 latest: %+v", got)
	}
	if got := read("phone", first.Seq); got.Unread != 0 || got.ReadSeq != second.Seq {
		t.Fatalf("已读游标不应回退: %+v", got)
	}
	if got := status("tablet").Unread; got != 2 {
		t.Fatalf("新设备应独立统计未读: %d", got)
	}
}

func TestSpaceUploadQuotaAndUnknownSize(t *testing.T) {
	s := NewServer(&Config{DataDir: t.TempDir(), SpaceQuotaMB: 1, SpaceMaxFileMB: 1})
	t.Cleanup(func() {
		s.uploads.closeAll()
		if s.space != nil {
			_ = s.space.Close()
		}
	})
	h := s.Handler()
	initUpload := func(size int64) *httptest.ResponseRecorder {
		body, _ := json.Marshal(map[string]any{"name": "a.bin", "size": size, "mime": "application/octet-stream"})
		return spaceReq(t, h, http.MethodPost, "/api/space/upload/init", body)
	}
	const mib = int64(1 << 20)
	if rec := initUpload(mib + 1); rec.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("超过单文件上限应返回 413: %d %s", rec.Code, rec.Body.String())
	}

	const firstSize = int64(768 * 1024)
	rec := initUpload(firstSize)
	if rec.Code != http.StatusOK {
		t.Fatalf("配额内上传初始化失败: %d %s", rec.Code, rec.Body.String())
	}
	var initResp struct {
		UploadID string `json:"uploadId"`
	}
	decodeJSON(t, rec, &initResp)
	rec = spaceReq(t, h, http.MethodPost, "/api/upload/chunk?id="+initResp.UploadID+"&offset=0",
		bytes.Repeat([]byte{'x'}, int(firstSize)))
	if rec.Code != http.StatusOK {
		t.Fatalf("配额内分块失败: %d %s", rec.Code, rec.Body.String())
	}
	rec = spaceReq(t, h, http.MethodPost, "/api/upload/complete",
		[]byte(`{"uploadId":"`+initResp.UploadID+`"}`))
	if rec.Code != http.StatusOK {
		t.Fatalf("配额内上传完成失败: %d %s", rec.Code, rec.Body.String())
	}
	if rec := initUpload(512 * 1024); rec.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("已有附件 + 新附件超过配额应返回 413: %d %s", rec.Code, rec.Body.String())
	}

	// size=0 的旧客户端上传也必须在分块入口受剩余配额限制。
	rec = initUpload(0)
	if rec.Code != http.StatusOK {
		t.Fatalf("未知大小上传初始化失败: %d %s", rec.Code, rec.Body.String())
	}
	decodeJSON(t, rec, &initResp)
	rec = spaceReq(t, h, http.MethodPost, "/api/upload/chunk?id="+initResp.UploadID+"&offset=0",
		bytes.Repeat([]byte{'x'}, 512*1024))
	if rec.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("未知大小上传不应绕过配额: %d %s", rec.Code, rec.Body.String())
	}
	rec = spaceDeviceReq(t, h, http.MethodGet, "/api/space/status", nil, "quota-device")
	var st spaceStatus
	decodeJSON(t, rec, &st)
	if st.AttachmentBytes != firstSize || st.QuotaBytes != mib || st.MaxFileBytes != mib {
		t.Fatalf("容量状态异常: %+v", st)
	}
}

func TestSpaceCleanupRetentionAndAccountIsolation(t *testing.T) {
	st, err := openSpaceStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	dev := spaceDevice{ID: "device"}
	oldA, _ := st.send("a", "a-old", "", "", nil, dev, 0)
	newA, _ := st.send("a", "a-new", "", "", nil, dev, 0)
	oldB, _ := st.send("b", "b-old", "", "", nil, dev, 0)
	newB, _ := st.send("b", "b-new", "", "", nil, dev, 0)
	oldTime := time.Now().Add(-48 * time.Hour).Unix()
	for _, seq := range []int64{oldA.Seq, oldB.Seq} {
		if _, err := st.db.Exec(`UPDATE space_messages SET created = ? WHERE seq = ?`, oldTime, seq); err != nil {
			t.Fatal(err)
		}
	}
	addAttachment := func(owner, id string, seq int64, content string) {
		t.Helper()
		if err := os.WriteFile(st.filePath(id), []byte(content), 0o644); err != nil {
			t.Fatal(err)
		}
		_, err := st.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, created)
			VALUES(?, ?, ?, ?, ?, 'application/octet-stream', ?, ?)`,
			id, owner, seq, id+".bin", len(content), filepath.Base(st.filePath(id)), time.Now().Unix())
		if err != nil {
			t.Fatal(err)
		}
	}
	addAttachment("a", "old-a", oldA.Seq, "aaaa")
	addAttachment("b", "old-b", oldB.Seq, "bbbbbb")
	addAttachment("a", "orphan-a", 0, "orphan")

	messages, atts, err := st.cleanup("", time.Now().Add(-24*time.Hour), false)
	if err != nil {
		t.Fatal(err)
	}
	if messages != 2 || len(atts) != 2 {
		t.Fatalf("后台保留期应清理所有账号的过期消息: messages=%d atts=%d", messages, len(atts))
	}
	st.removeAttachmentFiles(atts)
	for _, id := range []string{"old-a", "old-b"} {
		if _, err := os.Stat(st.filePath(id)); !os.IsNotExist(err) {
			t.Fatalf("过期附件文件未删除: %s, err=%v", id, err)
		}
	}
	if msgs, _, _ := st.list("a", 0, 0, 10); len(msgs) != 1 || msgs[0].Seq != newA.Seq {
		t.Fatalf("账号 a 保留期清理异常: %+v", msgs)
	}
	if msgs, _, _ := st.list("b", 0, 0, 10); len(msgs) != 1 || msgs[0].Seq != newB.Seq {
		t.Fatalf("账号 b 保留期清理异常: %+v", msgs)
	}

	messages, atts, err = st.cleanup("a", time.Now(), true)
	if err != nil {
		t.Fatal(err)
	}
	if messages != 1 || len(atts) != 1 || atts[0].ID != "orphan-a" {
		t.Fatalf("全部清理应包含当前账号孤立附件: messages=%d atts=%+v", messages, atts)
	}
	st.removeAttachmentFiles(atts)
	if msgs, _, _ := st.list("a", 0, 0, 10); len(msgs) != 0 {
		t.Fatalf("账号 a 全部清理后仍有消息: %+v", msgs)
	}
	if msgs, _, _ := st.list("b", 0, 0, 10); len(msgs) != 1 || msgs[0].Seq != newB.Seq {
		t.Fatalf("账号 a 清理不应影响账号 b: %+v", msgs)
	}
	if _, err := os.Stat(st.filePath("orphan-a")); !os.IsNotExist(err) {
		t.Fatalf("孤立附件未删除: %v", err)
	}
}

// newSpaceShareTestServer 构造一个带存储库的对话空间服务端,用于验证存储库链接的
// 路径守卫(分享瞬间 + 读附件时都要复核)。
func newSpaceShareTestServer(t *testing.T) (*Server, string) {
	t.Helper()
	dataDir := t.TempDir()
	root := t.TempDir()
	s := NewServer(&Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "test", Path: root, Enabled: true}},
	})
	t.Cleanup(func() {
		s.uploads.closeAll()
		if s.space != nil {
			_ = s.space.Close()
		}
	})
	return s, root
}

// 保险箱 / 回收站 / 排除目录里的存储库文件不得分享到对话空间。
func TestSpaceShareRejectsHiddenPaths(t *testing.T) {
	s, root := newSpaceShareTestServer(t)
	lib := &s.cfg.Libraries[0]
	lib.Exclude = []string{"hidden"}
	dirs := []string{".linNasVault", ".linNasTrash", "hidden"}
	for _, d := range dirs {
		dir := filepath.Join(root, d)
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(filepath.Join(dir, "secret.txt"), []byte("secret"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	for _, tc := range []struct{ name, vpath string }{
		{"vault", "/lib1/.linNasVault/secret.txt"},
		{"trash", "/lib1/.linNasTrash/secret.txt"},
		{"excluded", "/lib1/hidden/secret.txt"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			body, _ := json.Marshal(map[string]string{"vpath": tc.vpath})
			rec := httptest.NewRecorder()
			s.handleSpaceShare(rec, httptest.NewRequest(http.MethodPost, "/api/space/share", bytes.NewReader(body)))
			if rec.Code != http.StatusForbidden {
				t.Fatalf("share status = %d, want 403; body: %s", rec.Code, rec.Body.String())
			}
		})
	}
}

// 分享本身合法,但源文件随后进入隐藏目录时,打开附件必须按当前路径复核并拒绝。
func TestSpaceAttachmentRechecksPathOnOpen(t *testing.T) {
	s, root := newSpaceShareTestServer(t)
	lib := &s.cfg.Libraries[0]
	lib.Exclude = []string{"hidden"}
	docs := filepath.Join(root, "docs")
	if err := os.MkdirAll(docs, 0o755); err != nil {
		t.Fatal(err)
	}
	src := filepath.Join(docs, "share.txt")
	if err := os.WriteFile(src, []byte("hello"), 0o644); err != nil {
		t.Fatal(err)
	}
	for _, d := range []string{"hidden", ".linNasVault", ".linNasTrash"} {
		dir := filepath.Join(root, d)
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(filepath.Join(dir, "secret.txt"), []byte("secret"), 0o600); err != nil {
			t.Fatal(err)
		}
	}

	body, _ := json.Marshal(map[string]string{"vpath": "/lib1/docs/share.txt"})
	shareRec := httptest.NewRecorder()
	s.handleSpaceShare(shareRec, httptest.NewRequest(http.MethodPost, "/api/space/share", bytes.NewReader(body)))
	if shareRec.Code != http.StatusOK {
		t.Fatalf("share: %d %s", shareRec.Code, shareRec.Body.String())
	}
	var msg spaceMessage
	if err := json.Unmarshal(shareRec.Body.Bytes(), &msg); err != nil {
		t.Fatal(err)
	}
	if len(msg.Attachments) != 1 {
		t.Fatalf("attachments = %d, want 1", len(msg.Attachments))
	}
	sp := s.spaceStore()
	// VPath 不参与 JSON 序列化,HTTP 响应里的附件没有它;从库里按 ID 读回真实元数据。
	att, err := sp.attachmentByID(msg.Attachments[0].ID)
	if err != nil {
		t.Fatal(err)
	}
	if att.VPath != "/lib1/docs/share.txt" {
		t.Fatalf("vpath = %q, want /lib1/docs/share.txt", att.VPath)
	}

	f, _, err := s.openSpaceAttachment(sp, att)
	if err != nil {
		t.Fatalf("正常附件应能打开: %v", err)
	}
	_ = f.Close()

	// 模拟源文件被移入隐藏目录后仍持有旧附件元数据:指向隐藏位置的链接必须拒绝。
	for _, tc := range []struct{ name, vpath string }{
		{"excluded", "/lib1/hidden/secret.txt"},
		{"vault", "/lib1/.linNasVault/secret.txt"},
		{"trash", "/lib1/.linNasTrash/secret.txt"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			moved := att
			moved.VPath = tc.vpath
			f, _, err := s.openSpaceAttachment(sp, moved)
			if err == nil {
				_ = f.Close()
				t.Fatalf("%s 路径的附件不应能打开", tc.name)
			}
		})
	}
}
