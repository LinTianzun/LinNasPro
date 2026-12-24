package main

import (
	"bytes"
	"encoding/json"
	"mime/multipart"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func inboxMultipart(t *testing.T, fields map[string]string, files map[string]string) (*bytes.Buffer, string) {
	t.Helper()
	buf := &bytes.Buffer{}
	mw := multipart.NewWriter(buf)
	for k, v := range fields {
		if err := mw.WriteField(k, v); err != nil {
			t.Fatal(err)
		}
	}
	for name, content := range files {
		fw, err := mw.CreateFormFile("files", name)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := fw.Write([]byte(content)); err != nil {
			t.Fatal(err)
		}
	}
	if err := mw.Close(); err != nil {
		t.Fatal(err)
	}
	return buf, mw.FormDataContentType()
}

func inboxPost(t *testing.T, s *Server, path, body string) *httptest.ResponseRecorder {
	t.Helper()
	rec := httptest.NewRecorder()
	req := httptest.NewRequest("POST", path, strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	s.Handler().ServeHTTP(rec, req)
	return rec
}

// TestInboxReviewWorkflow 覆盖上传者/留言、编辑配置、免审核自动归档、撤销入库、拒绝历史与下载 / 二维码。
func TestInboxReviewWorkflow(t *testing.T) {
	dataDir := t.TempDir()
	libDir := t.TempDir()
	cfg := &Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "测试库", Path: libDir, Enabled: true}},
	}
	s := NewServer(cfg)
	id := "review1"
	if err := os.MkdirAll(s.inbox.stagingDir(id), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := s.inbox.Add(Inbox{
		ID: id, Name: "收件箱", TargetVPath: "/lib1", CreatedAt: time.Now().Unix(),
		ExpiresAt: time.Now().Add(time.Hour).Unix(), MaxFiles: 10, MaxFileMB: 5,
	}); err != nil {
		t.Fatal(err)
	}

	// 1) 带 uploader/message 上传 → 进入待审核并记住 meta。
	body, ct := inboxMultipart(t, map[string]string{"uploader": "张三", "message": "请查收"}, map[string]string{"a.txt": "hello"})
	rec := httptest.NewRecorder()
	req := httptest.NewRequest("POST", "/api/inbox/"+id+"/upload", body)
	req.Header.Set("Content-Type", ct)
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != 200 {
		t.Fatalf("上传 = %d body=%s", rec.Code, rec.Body.String())
	}
	var up struct {
		OK           bool     `json:"ok"`
		Accepted     []string `json:"accepted"`
		AutoArchived []string `json:"autoArchived"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &up); err != nil {
		t.Fatal(err)
	}
	if !up.OK || len(up.Accepted) != 1 || len(up.AutoArchived) != 0 {
		t.Fatalf("上传结果不对: %+v", up)
	}
	ib := s.inbox.Get(id)
	if ib == nil || ib.Meta["a.txt"].Uploader != "张三" || ib.Meta["a.txt"].Message != "请查收" {
		t.Fatalf("待审核 meta 未记录: %+v", ib)
	}

	// 2) 待审核文件可下载。
	rec = httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest("GET", "/api/inbox/file/download?id="+id+"&name=a.txt", nil))
	if rec.Code != 200 || rec.Body.String() != "hello" {
		t.Fatalf("待审核下载 = %d body=%q", rec.Code, rec.Body.String())
	}

	// 3) 编辑收集箱:说明 + 免审核自动归档 + 永久有效。
	rec = inboxPost(t, s, "/api/inbox/update", `{"id":"review1","name":"收件箱2","description":"放在这里","targetVpath":"/lib1","expiresHours":0,"maxFiles":20,"maxFileMb":5,"autoApprove":true,"disabled":false}`)
	if rec.Code != 200 {
		t.Fatalf("编辑 = %d body=%s", rec.Code, rec.Body.String())
	}
	ib = s.inbox.Get(id)
	if ib == nil || ib.Description != "放在这里" || !ib.AutoApprove || ib.ExpiresAt != 0 || ib.Name != "收件箱2" {
		t.Fatalf("编辑未生效: %+v", ib)
	}
	// 公开信息反映说明与自动归档。
	rec = httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest("GET", "/api/inbox/"+id, nil))
	if !strings.Contains(rec.Body.String(), "放在这里") || !strings.Contains(rec.Body.String(), `"autoApprove":true`) {
		t.Fatalf("公开信息未带新字段: %s", rec.Body.String())
	}

	// 4) 自动归档:新上传直接落到目标目录并产生 archived 记录,响应带 autoArchived。
	body, ct = inboxMultipart(t, map[string]string{"uploader": "李四"}, map[string]string{"b.txt": "auto"})
	rec = httptest.NewRecorder()
	req = httptest.NewRequest("POST", "/api/inbox/"+id+"/upload", body)
	req.Header.Set("Content-Type", ct)
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != 200 {
		t.Fatalf("自动归档上传 = %d body=%s", rec.Code, rec.Body.String())
	}
	up = struct {
		OK           bool     `json:"ok"`
		Accepted     []string `json:"accepted"`
		AutoArchived []string `json:"autoArchived"`
	}{}
	if err := json.Unmarshal(rec.Body.Bytes(), &up); err != nil {
		t.Fatal(err)
	}
	if len(up.AutoArchived) != 1 || up.AutoArchived[0] != "b.txt" {
		t.Fatalf("autoArchived 不对: %+v", up)
	}
	if b, err := os.ReadFile(filepath.Join(libDir, "b.txt")); err != nil || string(b) != "auto" {
		t.Fatalf("自动归档文件未落盘: %v %q", err, b)
	}
	ib = s.inbox.Get(id)
	var archived inboxRecord
	for _, r := range ib.History {
		if r.Name == "b.txt" && r.Status == "archived" {
			archived = r
		}
	}
	if archived.ID == "" || archived.Uploader != "李四" || archived.ReviewedBy != "auto" || archived.StoredVpath == "" {
		t.Fatalf("archived 记录不对: %+v", ib.History)
	}

	// 5) 已入库记录可下载(record=)。
	rec = httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest("GET", "/api/inbox/file/download?id="+id+"&record="+archived.ID, nil))
	if rec.Code != 200 || rec.Body.String() != "auto" {
		t.Fatalf("已入库下载 = %d body=%q", rec.Code, rec.Body.String())
	}

	// 6) 撤销入库:文件回到待审核区,历史记录移除。
	rec = inboxPost(t, s, "/api/inbox/restore", `{"id":"review1","recordId":"`+archived.ID+`"}`)
	if rec.Code != 200 {
		t.Fatalf("撤销入库 = %d body=%s", rec.Code, rec.Body.String())
	}
	if _, err := os.Stat(filepath.Join(libDir, "b.txt")); !os.IsNotExist(err) {
		t.Fatalf("撤销后目标目录仍有文件: %v", err)
	}
	if _, err := os.Stat(filepath.Join(s.inbox.stagingDir(id), "b.txt")); err != nil {
		t.Fatalf("撤销后待审核区缺少文件: %v", err)
	}
	for _, r := range s.inbox.Get(id).History {
		if r.ID == archived.ID {
			t.Fatalf("撤销后历史仍保留记录: %+v", r)
		}
	}

	// 7) 拒绝待审核文件:删除文件并追加 rejected 记录。
	rec = inboxPost(t, s, "/api/inbox/discard", `{"id":"review1","names":["a.txt"]}`)
	if rec.Code != 200 {
		t.Fatalf("拒绝 = %d body=%s", rec.Code, rec.Body.String())
	}
	var rejected bool
	for _, r := range s.inbox.Get(id).History {
		if r.Name == "a.txt" && r.Status == "rejected" && r.Uploader == "张三" {
			rejected = true
		}
	}
	if !rejected {
		t.Fatalf("拒绝后缺少 rejected 历史: %+v", s.inbox.Get(id).History)
	}

	// 8) 二维码接口返回 PNG。
	rec = httptest.NewRecorder()
	req = httptest.NewRequest("GET", "/api/inbox/qr/view?id="+id+"&size=180", nil)
	req.Host = "127.0.0.1:52780"
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != 200 || !bytes.HasPrefix(rec.Body.Bytes(), []byte("\x89PNG")) {
		t.Fatalf("二维码 = %d body=%q", rec.Code, rec.Body.String())
	}

	// 9) 暂停收集:disabled 后公开上传被拒绝。
	rec = inboxPost(t, s, "/api/inbox/update", `{"id":"review1","disabled":true}`)
	if rec.Code != 200 {
		t.Fatalf("暂停 = %d body=%s", rec.Code, rec.Body.String())
	}
	body, ct = inboxMultipart(t, nil, map[string]string{"c.txt": "x"})
	rec = httptest.NewRecorder()
	req = httptest.NewRequest("POST", "/api/inbox/"+id+"/upload", body)
	req.Header.Set("Content-Type", ct)
	s.Handler().ServeHTTP(rec, req)
	if rec.Code == 200 {
		t.Fatalf("暂停后上传仍被接受: %s", rec.Body.String())
	}
}