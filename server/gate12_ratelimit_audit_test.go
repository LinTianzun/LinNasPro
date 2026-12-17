package main

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// 门 1.2:分享 / 上传专项限流 + 对话空间删除 / 清理独立审计。

// 上传控制接口(init / abort / status)按来源 IP 合计 60 次/分钟;
// 第 61 次 429 + Retry-After,换 IP 不受影响,窗口滑过后恢复。
func TestUploadControlRateLimitAndRecovery(t *testing.T) {
	s := newSpaceTestServer(t)
	h := s.Handler()
	base := time.Date(2026, 12, 18, 0, 0, 0, 0, time.UTC)
	cur := base
	rl := s.uploadRateLimiterOf()
	rl.now = func() time.Time { return cur }

	do := func(method, path, body, remote string) *httptest.ResponseRecorder {
		t.Helper()
		req := httptest.NewRequest(method, path, strings.NewReader(body))
		if body != "" {
			req.Header.Set("Content-Type", "application/json")
		}
		req.RemoteAddr = remote
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		return rec
	}
	const ip = "192.0.2.10:5000"
	for i := 0; i < 20; i++ {
		if rec := do(http.MethodPost, "/api/upload/init", `{}`, ip); rec.Code == http.StatusTooManyRequests {
			t.Fatalf("第 %d 次 init 不应被限流", i+1)
		}
		if rec := do(http.MethodPost, "/api/upload/abort?id=missing", "", ip); rec.Code == http.StatusTooManyRequests {
			t.Fatalf("第 %d 次 abort 不应被限流", i+1)
		}
		if rec := do(http.MethodGet, "/api/upload/status?id=missing", "", ip); rec.Code == http.StatusTooManyRequests {
			t.Fatalf("第 %d 次 status 不应被限流", i+1)
		}
	}
	rec := do(http.MethodGet, "/api/upload/status?id=missing", "", ip)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("第 %d 次上传控制请求应 429, got %d %s", 3*20+1, rec.Code, rec.Body.String())
	}
	if rec.Header().Get("Retry-After") == "" {
		t.Fatal("429 应带 Retry-After")
	}
	// 另一个来源 IP 独立计数。
	if rec := do(http.MethodGet, "/api/upload/status?id=missing", "", "192.0.2.11:5000"); rec.Code == http.StatusTooManyRequests {
		t.Fatal("另一个 IP 不应受该 IP 的计数影响")
	}
	// 窗口滑过后恢复。
	cur = base.Add(rateWindow + time.Second)
	if rec := do(http.MethodGet, "/api/upload/status?id=missing", "", ip); rec.Code == http.StatusTooManyRequests {
		t.Fatal("窗口滑过后应恢复放行")
	}
}

// 分享路径按 (share id, clientIP) 限流:错误密码尝试同样计入并最终 429,
// 429 记入分享访问日志(result=rate_limited),其他分享 / 其他 IP 不受影响。
func TestShareTargetRateLimitCoversPasswordFailures(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "x"})
	for _, id := range []string{"s1", "s2"} {
		sh := Share{ID: id, VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}
		sh.PasswordSalt, sh.PasswordHash = hashPassword("pw123")
		if err := s.shares.Add(sh); err != nil {
			t.Fatalf("add share %s: %v", id, err)
		}
	}
	base := time.Date(2026, 12, 18, 0, 0, 0, 0, time.UTC)
	cur := base
	s.shareRateLimiterOf().now = func() time.Time { return cur }
	const ip = "192.0.2.20:4000"
	info := func(id, pw, remote string) *httptest.ResponseRecorder {
		t.Helper()
		target := "/api/share/" + id
		if pw != "" {
			target += "?pw=" + pw
		}
		req := httptest.NewRequest(http.MethodGet, target, nil)
		req.SetPathValue("id", id)
		req.RemoteAddr = remote
		rec := httptest.NewRecorder()
		s.handleShareInfo(rec, req)
		return rec
	}
	// 前 59 次未带密码(同样走密码校验分支,返回 needPassword)。
	for i := 0; i < rateShareTargetMax-1; i++ {
		rec := info("s1", "", ip)
		if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"needPassword":true`) {
			t.Fatalf("第 %d 次应返回 needPassword, got %d %s", i+1, rec.Code, rec.Body.String())
		}
	}
	// 第 60 次错误密码仍放行并计入额度。
	if rec := info("s1", "wrong", ip); rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"needPassword":true`) {
		t.Fatalf("第 60 次错误密码应仍放行, got %d %s", rec.Code, rec.Body.String())
	}
	// 第 61 次错误密码被专项限流挡下。
	rec := info("s1", "wrong", ip)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("第 61 次应 429, got %d %s", rec.Code, rec.Body.String())
	}
	if rec.Header().Get("Retry-After") == "" {
		t.Fatal("429 应带 Retry-After")
	}
	log, ok := s.shares.AccessLog("s1")
	if !ok || len(log) == 0 {
		t.Fatal("应有分享访问日志")
	}
	if log[0].Result != shareResultRateLimited || log[0].Action != shareActionVisit || log[0].IP != "192.0.2.20" {
		t.Fatalf("被限流访问应记 visit/rate_limited, got %+v", log[0])
	}
	// 同 IP 访问另一个分享不受影响。
	if rec := info("s2", "wrong", ip); rec.Code != http.StatusOK {
		t.Fatalf("另一个分享不应被连带限流, got %d", rec.Code)
	}
	// 同一分享换一个来源 IP 不受影响。
	if rec := info("s1", "wrong", "192.0.2.21:4000"); rec.Code != http.StatusOK {
		t.Fatalf("另一个 IP 不应被连带限流, got %d", rec.Code)
	}
	// 窗口滑过后恢复:正确密码可正常进入。
	cur = base.Add(rateWindow + time.Second)
	rec = info("s1", "pw123", ip)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"allowDownload":true`) {
		t.Fatalf("窗口恢复后应放行, got %d %s", rec.Code, rec.Body.String())
	}
}

// raw 预览与票据签发共用同一 (share id, clientIP) 额度;耗尽后两者都 429。
func TestShareRawAndTicketShareTargetBudget(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "hello"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	base := time.Date(2026, 12, 18, 0, 0, 0, 0, time.UTC)
	cur := base
	s.shareRateLimiterOf().now = func() time.Time { return cur }
	raw := func() *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodGet, "/api/share/s1/raw?p=a.txt", nil)
		req.SetPathValue("id", "s1")
		rec := httptest.NewRecorder()
		s.handleShareRaw(rec, req)
		return rec
	}
	half := rateShareTargetMax / 2
	for i := 0; i < half; i++ {
		if rec := raw(); rec.Code != http.StatusOK || rec.Body.String() != "hello" {
			t.Fatalf("第 %d 次 raw 应 200, got %d %q", i+1, rec.Code, rec.Body.String())
		}
	}
	for i := 0; i < half; i++ {
		if rec, _ := getTicket(t, s, "s1", "", ""); rec.Code != http.StatusOK {
			t.Fatalf("第 %d 次签发票据应 200, got %d %s", i+1, rec.Code, rec.Body.String())
		}
	}
	rec := raw()
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("raw 撞上限应 429, got %d", rec.Code)
	}
	if rec.Header().Get("Retry-After") == "" {
		t.Fatal("429 应带 Retry-After")
	}
	if rec, _ := getTicket(t, s, "s1", "", ""); rec.Code != http.StatusTooManyRequests {
		t.Fatalf("ticket 与 raw 共用额度,撞上限应 429, got %d", rec.Code)
	}
	log, _ := s.shares.AccessLog("s1")
	if len(log) == 0 || log[0].Result != shareResultRateLimited {
		t.Fatalf("票据签发被限流应记 rate_limited, got %+v", log)
	}
	cur = base.Add(rateWindow + time.Second)
	if rec := raw(); rec.Code != http.StatusOK || rec.Body.String() != "hello" {
		t.Fatalf("窗口滑过后应恢复, got %d %q", rec.Code, rec.Body.String())
	}
}

// 票据兑换(/api/sl/{ticket})同样按 (share id, clientIP) 限流;被限流时不得消耗一次性票据。
func TestShareTicketDownloadRateLimitedKeepsTicket(t *testing.T) {
	s, _ := newSLTestServer(t, map[string]string{"a.txt": "hello"})
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}); err != nil {
		t.Fatalf("add share: %v", err)
	}
	base := time.Date(2026, 12, 18, 0, 0, 0, 0, time.UTC)
	cur := base
	s.shareRateLimiterOf().now = func() time.Time { return cur }
	rec, out := getTicket(t, s, "s1", "", "")
	if rec.Code != http.StatusOK {
		t.Fatalf("签发票据失败: %d %s", rec.Code, rec.Body.String())
	}
	tk := strings.TrimPrefix(out["url"].(string), "/api/sl/")
	// 票据签发 1 次 + info 59 次 = 60,填满同一 (share, IP) 额度。
	for i := 0; i < rateShareTargetMax-1; i++ {
		req := httptest.NewRequest(http.MethodGet, "/api/share/s1", nil)
		req.SetPathValue("id", "s1")
		r2 := httptest.NewRecorder()
		s.handleShareInfo(r2, req)
		if r2.Code != http.StatusOK {
			t.Fatalf("第 %d 次 info 应 200, got %d %s", i+1, r2.Code, r2.Body.String())
		}
	}
	rec = serveTicket(t, s, tk)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("额度耗尽后兑换应 429, got %d %s", rec.Code, rec.Body.String())
	}
	if rec.Header().Get("Retry-After") == "" {
		t.Fatal("429 应带 Retry-After")
	}
	if s.slTickets.len() != 1 {
		t.Fatalf("被限流的兑换不应消耗一次性票据,剩余 %d", s.slTickets.len())
	}
	log, _ := s.shares.AccessLog("s1")
	if len(log) == 0 || log[0].Result != shareResultRateLimited || log[0].Action != shareActionDownload {
		t.Fatalf("票据下载被限流应记 download/rate_limited, got %+v", log)
	}
	cur = base.Add(rateWindow + time.Second)
	rec = serveTicket(t, s, tk)
	if rec.Code != http.StatusOK || rec.Body.String() != "hello" {
		t.Fatalf("窗口恢复后票据应仍可兑换, got %d %q", rec.Code, rec.Body.String())
	}
	if s.slTickets.len() != 0 {
		t.Fatalf("兑换成功后票据应被消耗,剩余 %d", s.slTickets.len())
	}
}

// sweep 必须裁掉窗口外时间戳并回收空 key,保证限流器内存有界。
func TestRateLimiterSweepReclaimsExpiredKeys(t *testing.T) {
	base := time.Date(2026, 12, 18, 0, 0, 0, 0, time.UTC)
	cur := base
	rl := newRateLimiter()
	rl.now = func() time.Time { return cur }
	for i := 0; i < 100; i++ {
		rl.allow(fmt.Sprintf("k%d", i), 5)
	}
	if len(rl.hits) != 100 {
		t.Fatalf("应有 100 个 key, got %d", len(rl.hits))
	}
	cur = base.Add(rateWindow + time.Second)
	rl.sweep()
	if len(rl.hits) != 0 {
		t.Fatalf("窗口外的 key 应被清理,剩余 %d", len(rl.hits))
	}
	rl.allow("fresh", 5)
	rl.sweep()
	if len(rl.hits) != 1 || len(rl.hits["fresh"]) != 1 {
		t.Fatalf("窗口内的 key 应保留, got %+v", rl.hits)
	}
}

// ---------------- 对话空间删除 / 清理独立审计 ----------------

func lastAuditEntry(t *testing.T, s *Server) AuditEntry {
	t.Helper()
	if s.audit == nil {
		t.Fatal("服务端未初始化审计日志")
	}
	recent := s.audit.Recent(1)
	if len(recent) != 1 {
		t.Fatal("审计日志为空")
	}
	return recent[0]
}

func TestSpaceDeleteWritesAudit(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	m1 := convSend(t, s, alice, "", "一", "dev-a")
	m2 := convSend(t, s, alice, "", "二", "dev-a")
	m3 := convSend(t, s, alice, "", "三", "dev-a")

	// 旧单条协议 {seq}:目标含 seq。
	rec := convDo(t, alice, http.MethodPost, "/api/space/messages/delete",
		map[string]any{"seq": m1.Seq}, "dev-a", s.handleSpaceDelete)
	if rec.Code != http.StatusOK {
		t.Fatalf("单条删除失败: %d %s", rec.Code, rec.Body.String())
	}
	e := lastAuditEntry(t, s)
	if e.Action != auditActionSpaceDeleteMessage || e.User != "alice" || e.Method != http.MethodPost ||
		e.Path != "/api/space/messages/delete" || e.Status != http.StatusOK ||
		e.Target != fmt.Sprintf("seq=%d", m1.Seq) || e.IP == "" {
		t.Fatalf("单条删除审计异常: %+v", e)
	}

	// 批量 {seqs, conv}:目标含会话标识与已删序号列表。
	rec = convDo(t, alice, http.MethodPost, "/api/space/messages/delete",
		map[string]any{"seqs": []int64{m2.Seq, m3.Seq}, "conv": ""}, "dev-a", s.handleSpaceDelete)
	if rec.Code != http.StatusOK {
		t.Fatalf("批量删除失败: %d %s", rec.Code, rec.Body.String())
	}
	e = lastAuditEntry(t, s)
	want := fmt.Sprintf("conv=self seqs=%d,%d", m2.Seq, m3.Seq)
	if e.Action != auditActionSpaceDeleteMessage || e.User != "alice" || e.Method != http.MethodPost ||
		e.Path != "/api/space/messages/delete" || e.Status != http.StatusOK ||
		e.Target != want || e.IP == "" {
		t.Fatalf("批量删除审计异常: %+v (want target %q)", e, want)
	}
}

func TestSpaceCleanupWritesAudit(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	convSend(t, s, alice, "", "将被清理", "dev-a")

	rec := convDo(t, alice, http.MethodPost, "/api/space/cleanup",
		map[string]any{"all": true}, "dev-a", s.handleSpaceCleanup)
	if rec.Code != http.StatusOK {
		t.Fatalf("清理失败: %d %s", rec.Code, rec.Body.String())
	}
	e := lastAuditEntry(t, s)
	if e.Action != auditActionSpaceCleanup || e.User != "alice" || e.Method != http.MethodPost ||
		e.Path != "/api/space/cleanup" || e.Status != http.StatusOK ||
		!strings.Contains(e.Target, "all=true") || e.IP == "" {
		t.Fatalf("清理审计异常: %+v", e)
	}
}

func TestSpaceDeleteConversationWritesAudit(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	conv := convCreate(t, s, alice, "group",
		[]string{convKey(t, s, "bob"), convKey(t, s, "carol")}, "审计群")

	rec := convDo(t, alice, http.MethodDelete, "/api/space/conversations?id="+conv.ID,
		nil, "", s.handleSpaceDeleteConversation)
	if rec.Code != http.StatusOK {
		t.Fatalf("删除会话失败: %d %s", rec.Code, rec.Body.String())
	}
	e := lastAuditEntry(t, s)
	if e.Action != auditActionSpaceDeleteConv || e.User != "alice" || e.Method != http.MethodDelete ||
		e.Path != "/api/space/conversations" || e.Status != http.StatusOK ||
		e.Target != "conv="+conv.ID || e.IP == "" {
		t.Fatalf("删除会话审计异常: %+v", e)
	}
}
