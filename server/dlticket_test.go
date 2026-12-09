package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// 一次性下载票据(评审安全 #16)的单元与端到端测试。

func TestDLTicketIssueRedeemOnce(t *testing.T) {
	st := newDLTickets()
	tk, exp := st.issue("/lib1/a.txt", time.Minute)
	if tk == "" || len(tk) != 32 {
		t.Fatalf("票据应为 32 位十六进制,得到 %q", tk)
	}
	if !exp.After(time.Now()) {
		t.Fatalf("过期时间应在未来: %v", exp)
	}
	if st.len() != 1 {
		t.Fatalf("签发后应有 1 张票据,得到 %d", st.len())
	}
	vp, ok := st.redeem(tk)
	if !ok || vp != "/lib1/a.txt" {
		t.Fatalf("首次兑换应成功: ok=%v vp=%q", ok, vp)
	}
	if _, ok := st.redeem(tk); ok {
		t.Fatal("同一票据第二次兑换必须失败(用后即焚)")
	}
	if st.len() != 0 {
		t.Fatalf("兑换后票据表应为空,得到 %d", st.len())
	}
}

func TestDLTicketExpiredFails(t *testing.T) {
	st := newDLTickets()
	base := time.Now()
	st.now = func() time.Time { return base }
	tk, _ := st.issue("/lib1/a.txt", 30*time.Second)
	// 时间推进到过期之后
	st.now = func() time.Time { return base.Add(31 * time.Second) }
	if _, ok := st.redeem(tk); ok {
		t.Fatal("过期票据不得兑换成功")
	}
}

func TestDLTicketCleanupOnIssue(t *testing.T) {
	st := newDLTickets()
	base := time.Now()
	st.now = func() time.Time { return base }
	st.issue("/lib1/a.txt", time.Second)
	st.now = func() time.Time { return base.Add(2 * time.Second) }
	st.issue("/lib1/b.txt", time.Minute)
	// 第一张过期,签发时应被清掉,只剩新的一张
	if st.len() != 1 {
		t.Fatalf("过期票据应被清理,剩余 %d", st.len())
	}
}

func TestHandleDownloadTicketIssuesAndServesOnce(t *testing.T) {
	s := newDownloadTestServer(t)
	s.dlTickets = newDLTickets()
	alice := dlAlice()

	rec := postJSON(t, s, s.handleDownloadTicket, "/api/downloads/ticket", map[string]any{
		"vpath": "/lib1/a.txt",
	}, alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("签发票据失败: %s", rec.Body.String())
	}
	var resp struct {
		Ticket    string `json:"ticket"`
		URL       string `json:"url"`
		ExpiresAt int64  `json:"expiresAt"`
		TTL       int    `json:"ttl"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("响应不是 JSON: %s", rec.Body.String())
	}
	if resp.Ticket == "" || resp.URL != "/api/dl/"+resp.Ticket {
		t.Fatalf("票据/URL 不匹配: %+v", resp)
	}
	if resp.TTL != 60 || resp.ExpiresAt <= time.Now().Unix() {
		t.Fatalf("TTL/过期时间不对: %+v", resp)
	}

	// 兑换:免 token(不带 ctx user),直接 GET
	req := httptest.NewRequest(http.MethodGet, resp.URL, nil)
	w := httptest.NewRecorder()
	s.handleTicketDownload(w, req)
	if w.Code != http.StatusOK {
		t.Fatalf("兑换应 200,得到 %d: %s", w.Code, w.Body.String())
	}
	if got := w.Body.String(); got != "hello" {
		t.Fatalf("内容应为 hello,得到 %q", got)
	}
	if cd := w.Header().Get("Content-Disposition"); !strings.Contains(cd, "attachment") {
		t.Fatalf("应带附件下载头,得到 %q", cd)
	}
	if cc := w.Header().Get("Cache-Control"); cc != "no-store" {
		t.Fatalf("一次性链接不得缓存,得到 %q", cc)
	}

	// 第二次兑换必须 404
	req2 := httptest.NewRequest(http.MethodGet, resp.URL, nil)
	w2 := httptest.NewRecorder()
	s.handleTicketDownload(w2, req2)
	if w2.Code != http.StatusNotFound {
		t.Fatalf("重复兑换应 404,得到 %d", w2.Code)
	}
}

func TestHandleDownloadTicketRejectsDir(t *testing.T) {
	s := newDownloadTestServer(t)
	s.dlTickets = newDLTickets()
	rec := postJSON(t, s, s.handleDownloadTicket, "/api/downloads/ticket", map[string]any{
		"vpath": "/lib1",
	}, dlAlice())
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("目录应被拒绝(400),得到 %d: %s", rec.Code, rec.Body.String())
	}
}

func TestHandleDownloadTicketRejectsUnknownPath(t *testing.T) {
	s := newDownloadTestServer(t)
	s.dlTickets = newDLTickets()
	rec := postJSON(t, s, s.handleDownloadTicket, "/api/downloads/ticket", map[string]any{
		"vpath": "/lib1/nope.txt",
	}, dlAlice())
	if rec.Code != http.StatusNotFound {
		t.Fatalf("不存在的文件应 404,得到 %d: %s", rec.Code, rec.Body.String())
	}
}
