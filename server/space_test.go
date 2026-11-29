package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
)

// newSpaceTestServer 创建带临时数据目录的服务端,并在测试结束时关闭数据库
// (否则 Windows 上 TempDir 清理会因文件占用失败)。
func newSpaceTestServer(t *testing.T) *Server {
	t.Helper()
	s := NewServer(&Config{DataDir: t.TempDir()})
	t.Cleanup(func() {
		if s.space != nil {
			_ = s.space.Close()
		}
	})
	return s
}

// spaceReq 发起一次对话空间相关的 HTTP 请求并返回响应。
func spaceReq(t *testing.T, h http.Handler, method, path string, body []byte) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(method, path, bytes.NewReader(body))
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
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

	if _, err := st.send("id:a", "a 的消息", "", "", nil, spaceDevice{}); err != nil {
		t.Fatal(err)
	}
	if _, err := st.send("id:b", "b 的消息", "", "", nil, spaceDevice{}); err != nil {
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
