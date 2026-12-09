package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// 分享下载一次性票据(C3):票据短时效、单次兑换,兑换后重新校验分享状态。

func TestSLTicketIssueRedeemOnce(t *testing.T) {
	st := newSLTickets()
	tk, exp := st.issue("s1", "sub/a.txt", time.Minute)
	if tk == "" || len(tk) != 32 {
		t.Fatalf("票据应为 32 位十六进制,得到 %q", tk)
	}
	if !exp.After(time.Now()) {
		t.Fatalf("过期时间应在未来")
	}
	sid, rel, ok := st.redeem(tk)
	if !ok || sid != "s1" || rel != "sub/a.txt" {
		t.Fatalf("首次兑换应成功: ok=%v share=%q rel=%q", ok, sid, rel)
	}
	if _, _, ok := st.redeem(tk); ok {
		t.Fatal("同一票据第二次兑换必须失败")
	}
	if st.len() != 0 {
		t.Fatalf("兑换后应为空,得到 %d", st.len())
	}
}

func TestSLTicketExpiredFails(t *testing.T) {
	st := newSLTickets()
	base := time.Now()
	st.now = func() time.Time { return base }
	tk, _ := st.issue("s1", "", 30*time.Second)
	st.now = func() time.Time { return base.Add(31 * time.Second) }
	if _, _, ok := st.redeem(tk); ok {
		t.Fatal("过期票据不得兑换")
	}
}

func TestSLTicketCleanupOnIssue(t *testing.T) {
	st := newSLTickets()
	base := time.Now()
	st.now = func() time.Time { return base }
	st.issue("s1", "", time.Second)
	st.now = func() time.Time { return base.Add(2 * time.Second) }
	st.issue("s2", "", time.Minute)
	if st.len() != 1 {
		t.Fatalf("过期票据应被清理,剩余 %d", st.len())
	}
}

func newSLTestServer(t *testing.T, files map[string]string) (*Server, string) {
	t.Helper()
	s, _, root := newShareTestServer(t)
	s.slTickets = newSLTickets()
	for name, body := range files {
		full := filepath.Join(root, filepath.FromSlash(name))
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			t.Fatalf("mkdir: %v", err)
		}
		if err := os.WriteFile(full, []byte(body), 0o644); err != nil {
			t.Fatalf("写入测试文件失败: %v", err)
		}
	}
	return s, root
}

func getTicket(t *testing.T, s *Server, shareID, pw, rel string) (*httptest.ResponseRecorder, map[string]any) {
	t.Helper()
	url := "/api/share/" + shareID + "/ticket?pw=" + pw
	if rel != "" {
		url += "&p=" + rel
	}
	req := httptest.NewRequest(http.MethodGet, url, nil)
	req.SetPathValue("id", shareID)
	rec := httptest.NewRecorder()
	s.handleShareTicket(rec, req)
	var out map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &out)
	return rec, out
}

func serveTicket(t *testing.T, s *Server, ticket string) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, "/api/sl/"+ticket, nil)
	rec := httptest.NewRecorder()
	s.handleShareTicketDownload(rec, req)
	return rec
}

func TestShareTicketEndToEnd(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "hello-share"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	rec, out := getTicket(t, s, "s1", "", "")
	if rec.Code != 200 {
		t.Fatalf("签发票据应 200,得到 %d: %s", rec.Code, rec.Body.String())
	}
	url, _ := out["url"].(string)
	if !strings.HasPrefix(url, "/api/sl/") {
		t.Fatalf("url 应以 /api/sl/ 开头: %q", url)
	}
	tk := strings.TrimPrefix(url, "/api/sl/")

	// 第一次兑换:成功,且是附件下载。
	rec = serveTicket(t, s, tk)
	if rec.Code != 200 || rec.Body.String() != "hello-share" {
		t.Fatalf("首次兑换应 200 且内容一致: %d %q", rec.Code, rec.Body.String())
	}
	if cd := rec.Header().Get("Content-Disposition"); !strings.Contains(cd, "attachment") {
		t.Fatalf("应带 attachment: %q", cd)
	}
	if rec.Header().Get("Cache-Control") != "no-store" {
		t.Fatal("下载响应必须 no-store")
	}
	// 第二次兑换:票据已焚。
	if rec = serveTicket(t, s, tk); rec.Code != 404 {
		t.Fatalf("重复兑换应 404,得到 %d", rec.Code)
	}
}

func TestShareTicketRequiresPassword(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "x"})
	sh := Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}
	sh.PasswordSalt, sh.PasswordHash = hashPassword("pw123")
	if err := s.shares.Add(sh); err != nil {
		t.Fatalf("add share: %v", err)
	}
	if rec, _ := getTicket(t, s, "s1", "", ""); rec.Code != 403 {
		t.Fatalf("无密码应 403,得到 %d", rec.Code)
	}
	if rec, _ := getTicket(t, s, "s1", "wrong", ""); rec.Code != 403 {
		t.Fatalf("错误密码应 403,得到 %d", rec.Code)
	}
	if rec, _ := getTicket(t, s, "s1", "pw123", ""); rec.Code != 200 {
		t.Fatalf("正确密码应 200,得到 %d: %s", rec.Code, rec.Body.String())
	}
}

func TestShareTicketRespectsAllowDownloadAndState(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "x"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: false}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	if rec, _ := getTicket(t, s, "s1", "", ""); rec.Code != 403 {
		t.Fatalf("禁止下载的分享应 403,得到 %d", rec.Code)
	}
	// 不存在的分享
	if rec, _ := getTicket(t, s, "nope", "", ""); rec.Code != 404 {
		t.Fatalf("不存在的分享应 404,得到 %d", rec.Code)
	}
}

func TestShareTicketRejectsDirAndTraversal(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"d/a.txt": "x", "secret.txt": "s"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/d", Name: "d", IsDir: true, AllowDownload: true}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	// 目录本身不能签票据
	if rec, _ := getTicket(t, s, "s1", "", ""); rec.Code != 404 {
		t.Fatalf("目录应 404,得到 %d", rec.Code)
	}
	// 路径清洗后仍限制在分享根内(取不到 → 404);无论如何不得读到根外文件。
	if rec, _ := getTicket(t, s, "s1", "", "../secret.txt"); rec.Code < 400 {
		t.Fatalf("根外路径必须被拒,得到 %d", rec.Code)
	}
	// Windows 风格的反斜杠穿越同样要被限制。
	if rec, _ := getTicket(t, s, "s1", "", "..\\..\\secret.txt"); rec.Code < 400 {
		t.Fatalf("反斜杠穿越必须被拒,得到 %d", rec.Code)
	}
	// 正常子文件
	if rec, _ := getTicket(t, s, "s1", "", "a.txt"); rec.Code != 200 {
		t.Fatalf("子文件应 200,得到 %d: %s", rec.Code, rec.Body.String())
	}
}

func TestShareTicketConsumesDownloadQuota(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "0123456789"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true, MaxDownloads: 1}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	// 第一次票据可用。
	_, out := getTicket(t, s, "s1", "", "")
	tk := strings.TrimPrefix(out["url"].(string), "/api/sl/")
	if rec := serveTicket(t, s, tk); rec.Code != 200 {
		t.Fatalf("首次下载应 200,得到 %d", rec.Code)
	}
	// 配额用尽后,连签票据都应被拒。
	if rec, _ := getTicket(t, s, "s1", "", ""); rec.Code != 403 {
		t.Fatalf("配额用尽后签发应 403,得到 %d", rec.Code)
	}
}

func TestShareTicketSupportsRange(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "0123456789"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	_, out := getTicket(t, s, "s1", "", "")
	tk := strings.TrimPrefix(out["url"].(string), "/api/sl/")
	req := httptest.NewRequest(http.MethodGet, "/api/sl/"+tk, nil)
	req.Header.Set("Range", "bytes=2-4")
	rec := httptest.NewRecorder()
	s.handleShareTicketDownload(rec, req)
	if rec.Code != http.StatusPartialContent || rec.Body.String() != "234" {
		t.Fatalf("Range 应 206 且返回 234,得到 %d %q", rec.Code, rec.Body.String())
	}
}

func TestShareTicketDeletedAfterIssueFails(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "x"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	_, out := getTicket(t, s, "s1", "", "")
	tk := strings.TrimPrefix(out["url"].(string), "/api/sl/")
	// 票据签发后、兑换前分享被删除:兑换时必须重新校验并拒绝。
	s.shares.Delete("s1")
	if rec := serveTicket(t, s, tk); rec.Code != 404 {
		t.Fatalf("分享已删除应 404,得到 %d", rec.Code)
	}
}

func TestShareRawRefusesInlineDownloadParam(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "x"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	req := httptest.NewRequest(http.MethodGet, "/api/share/s1/raw?dl=1", nil)
	req.SetPathValue("id", "s1")
	rec := httptest.NewRecorder()
	s.handleShareRaw(rec, req)
	if rec.Code != 403 {
		t.Fatalf("raw?dl=1 应被拒绝(403),得到 %d: %s", rec.Code, rec.Body.String())
	}
	// 不带 dl 的预览仍然可用。
	req2 := httptest.NewRequest(http.MethodGet, "/api/share/s1/raw", nil)
	req2.SetPathValue("id", "s1")
	rec2 := httptest.NewRecorder()
	s.handleShareRaw(rec2, req2)
	if rec2.Code != 200 {
		t.Fatalf("预览应仍可用,得到 %d", rec2.Code)
	}
}
