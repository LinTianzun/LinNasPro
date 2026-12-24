package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestFeedbackHistoryStorePersistsAndCaps(t *testing.T) {
	dir := t.TempDir()
	st := newFeedbackHistoryStore(dir)
	for i := 0; i < feedbackHistoryMaxPerUser+5; i++ {
		if err := st.add("u:alice", feedbackHistoryEntry{Number: i + 1, Title: "标题", CreatedAt: int64(i)}); err != nil {
			t.Fatalf("add: %v", err)
		}
	}
	if err := st.add("u:bob", feedbackHistoryEntry{Number: 99, Title: "别人的", CreatedAt: 1}); err != nil {
		t.Fatalf("add bob: %v", err)
	}
	list := st.list("u:alice")
	if len(list) != feedbackHistoryMaxPerUser {
		t.Fatalf("len=%d want %d", len(list), feedbackHistoryMaxPerUser)
	}
	if list[0].Number != feedbackHistoryMaxPerUser+5 {
		t.Fatalf("最新一条应在最前: %+v", list[0])
	}
	if got := st.list("u:bob"); len(got) != 1 || got[0].Number != 99 {
		t.Fatalf("账号隔离失败: %+v", got)
	}
	// 重新加载后仍在
	st2 := newFeedbackHistoryStore(dir)
	if got := st2.list("u:alice"); len(got) != feedbackHistoryMaxPerUser || got[0].Number != list[0].Number {
		t.Fatalf("重新加载失败: len=%d", len(got))
	}
	if got := st2.list("u:nobody"); got == nil || len(got) != 0 {
		t.Fatalf("空账号应返回空数组而不是 nil: %#v", got)
	}
}

func TestFeedbackSubmitRecordsHistoryForAccount(t *testing.T) {
	s, _ := newFeedbackTestServer(t, "example/repo", "tok")
	s.feedbackNow = func() time.Time { return time.Date(2026, 12, 24, 11, 0, 0, 0, time.UTC) }
	s.feedbackHistory = newFeedbackHistoryStore(s.cfg.DataDir)

	body := `{"category":"bug","title":"反馈页打不开","content":"点击反馈与建议后直接报错退出，希望尽快修复。","platform":"android","clientVersion":"2.4.157"}`
	req := feedbackRequestFor(t, s, "alice", "user", body)
	rec := httptest.NewRecorder()
	s.handleFeedbackSubmit(rec, req)
	if rec.Code != http.StatusCreated {
		t.Fatalf("submit status=%d body=%s", rec.Code, rec.Body.String())
	}

	// 同一账号读取自己的历史
	histReq := httptest.NewRequest(http.MethodGet, "/api/feedback/history", nil)
	histReq.RemoteAddr = req.RemoteAddr
	histReq.Header.Set("X-Token", req.Header.Get("X-Token"))
	hrec := httptest.NewRecorder()
	s.handleFeedbackHistory(hrec, histReq)
	if hrec.Code != http.StatusOK {
		t.Fatalf("history status=%d", hrec.Code)
	}
	var resp struct {
		Items []feedbackHistoryEntry `json:"items"`
	}
	if err := json.Unmarshal(hrec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode history: %v", err)
	}
	if len(resp.Items) != 1 {
		t.Fatalf("history items=%d want 1", len(resp.Items))
	}
	it := resp.Items[0]
	if it.Number != 7 || it.URL == "" || it.Repo != "example/repo" || it.Title != "反馈页打不开" ||
		it.Category != "bug" || it.Platform != "android" || it.ClientVersion != "2.4.157" || it.CreatedAt == 0 || it.ID == "" {
		t.Fatalf("历史记录字段不完整: %+v", it)
	}
}
