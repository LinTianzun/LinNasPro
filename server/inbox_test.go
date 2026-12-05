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

// multipartBody 构造一个多文件上传请求体。
func multipartBody(t *testing.T, files map[string]string) (*bytes.Buffer, string) {
	t.Helper()
	buf := &bytes.Buffer{}
	mw := multipart.NewWriter(buf)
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

// TestInboxUploadArchiveAndLimits 覆盖匿名上传的类型/数量限制与审核归档。
func TestInboxUploadArchiveAndLimits(t *testing.T) {
	dataDir := t.TempDir()
	libDir := t.TempDir()
	cfg := &Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "测试库", Path: libDir, Enabled: true}},
	}
	s := NewServer(cfg)
	id := "inboxtest"
	if err := os.MkdirAll(s.inbox.stagingDir(id), 0o755); err != nil {
		t.Fatal(err)
	}
	ib := Inbox{
		ID: id, Name: "收件箱", TargetVPath: "/lib1", CreatedAt: time.Now().Unix(),
		ExpiresAt: time.Now().Add(time.Hour).Unix(), MaxFiles: 2, MaxFileMB: 1,
		AllowedExts: []string{"txt"},
	}
	if err := s.inbox.Add(ib); err != nil {
		t.Fatal(err)
	}

	// 公开信息可读。
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest("GET", "/api/inbox/"+id, nil))
	if rec.Code != 200 {
		t.Fatalf("GET /api/inbox/%s = %d, body=%s", id, rec.Code, rec.Body.String())
	}

	// 不支持的类型直接被拒绝(此时未达到数量上限)。
	body, ct := multipartBody(t, map[string]string{"c.exe": "bin"})
	rec = httptest.NewRecorder()
	req := httptest.NewRequest("POST", "/api/inbox/"+id+"/upload", body)
	req.Header.Set("Content-Type", ct)
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != 400 {
		t.Fatalf("不支持的类型应返回 400,得到 %d body=%s", rec.Code, rec.Body.String())
	}

	// 两个 txt 通过。
	body, ct = multipartBody(t, map[string]string{
		"a.txt": "hello", "b.txt": "world",
	})
	rec = httptest.NewRecorder()
	req = httptest.NewRequest("POST", "/api/inbox/"+id+"/upload", body)
	req.Header.Set("Content-Type", ct)
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != 200 {
		t.Fatalf("上传 = %d, body=%s", rec.Code, rec.Body.String())
	}
	var up struct {
		OK       bool     `json:"ok"`
		Accepted []string `json:"accepted"`
		Errors   []string `json:"errors"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &up); err != nil {
		t.Fatal(err)
	}
	if !up.OK || len(up.Accepted) != 2 || len(up.Errors) != 0 {
		t.Fatalf("上传结果不对: %+v", up)
	}
	if files := listInboxFiles(s.inbox.stagingDir(id)); len(files) != 2 {
		t.Fatalf("待审核文件应为 2 个,得到 %d", len(files))
	}

	// 达到文件数上限后继续上传应被拒绝。
	body2, ct2 := multipartBody(t, map[string]string{"d.txt": "x"})
	rec = httptest.NewRecorder()
	req = httptest.NewRequest("POST", "/api/inbox/"+id+"/upload", body2)
	req.Header.Set("Content-Type", ct2)
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != 403 {
		t.Fatalf("超过文件数上限应返回 403,得到 %d body=%s", rec.Code, rec.Body.String())
	}

	// 审核归档到目标目录。
	payload := `{"id":"` + id + `","names":["a.txt","b.txt"]}`
	rec = httptest.NewRecorder()
	req = httptest.NewRequest("POST", "/api/inbox/archive", strings.NewReader(payload))
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != 200 {
		t.Fatalf("归档 = %d, body=%s", rec.Code, rec.Body.String())
	}
	for _, name := range []string{"a.txt", "b.txt"} {
		if _, err := os.Stat(filepath.Join(libDir, name)); err != nil {
			t.Errorf("归档后目标目录缺少 %s: %v", name, err)
		}
	}
	if files := listInboxFiles(s.inbox.stagingDir(id)); len(files) != 0 {
		t.Errorf("归档后待审核目录应为空,得到 %d", len(files))
	}
}

// TestInboxPurgeExpired 覆盖过期收集箱与待审核文件一起清理。
func TestInboxPurgeExpired(t *testing.T) {
	s := NewServer(&Config{DataDir: t.TempDir()})
	id := "expired1"
	dir := s.inbox.stagingDir(id)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "x.txt"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := s.inbox.Add(Inbox{ID: id, ExpiresAt: time.Now().Add(-time.Hour).Unix()}); err != nil {
		t.Fatal(err)
	}
	if n := s.inbox.purgeExpired(time.Now()); n != 1 {
		t.Fatalf("应清理 1 个过期收集箱,得到 %d", n)
	}
	if s.inbox.Get(id) != nil {
		t.Error("过期收集箱应从列表移除")
	}
	if _, err := os.Stat(dir); !os.IsNotExist(err) {
		t.Errorf("过期收集箱目录应被删除,stat err=%v", err)
	}
}

// TestInboxNormalizeExtsAndNames 覆盖扩展名归一化与上传文件名安全校验。
func TestInboxNormalizeExtsAndNames(t *testing.T) {
	got := normalizeInboxExts([]string{".TXT", " jpg ", "txt", "b@d", "mp4;mov"})
	want := []string{"txt", "jpg", "mp4", "mov"}
	if strings.Join(got, ",") != strings.Join(want, ",") {
		t.Errorf("normalizeInboxExts = %v, want %v", got, want)
	}

	safe := map[string]string{
		"../../etc/passwd": "passwd",
		`a\b.txt`:          "b.txt",
		"照片 1.jpg":        "照片 1.jpg",
	}
	for in, want := range safe {
		got, ok := inboxSafeBaseName(in)
		if !ok || got != want {
			t.Errorf("inboxSafeBaseName(%q) = %q, %v; want %q", in, got, ok, want)
		}
	}
	for _, bad := range []string{"", ".", "..", "a/b\x00"} {
		if _, ok := inboxSafeBaseName(bad); ok {
			t.Errorf("inboxSafeBaseName(%q) 应拒绝", bad)
		}
	}
}

// TestInboxIPLimiter 同 IP 在滑动窗口内超限后拒绝,窗口过后自动放行;
// 不同 IP 互不影响;拿不到 IP 时不拦。
func TestInboxIPLimiter(t *testing.T) {
	l := &inboxIPLimiter{hits: map[string][]time.Time{}, limit: 3, window: time.Minute}
	now := time.Now()
	for i := 0; i < 3; i++ {
		if !l.allow("192.0.2.9", now) {
			t.Fatalf("第 %d 次上传应放行", i+1)
		}
	}
	if l.allow("192.0.2.9", now) {
		t.Fatal("超过窗口上限后应拒绝")
	}
	// 别的 IP 不受影响。
	if !l.allow("198.51.100.7", now) {
		t.Fatal("不同 IP 应互不影响")
	}
	// 窗口滑过后旧记录失效,重新放行。
	if !l.allow("192.0.2.9", now.Add(2*time.Minute)) {
		t.Fatal("窗口滑过后应重新放行")
	}
	// 空 IP 不拦。
	if !l.allow("", now) {
		t.Fatal("拿不到来源 IP 时不应拦截")
	}
}
