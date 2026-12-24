package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestDocProgressStoreIsolationAndPersistence(t *testing.T) {
	dir := t.TempDir()
	st := newDocProgressStore(dir)
	now := time.Now().UnixMilli()
	st.set("id:u1", docProgressEntry{VPath: "/lib1/小说/帝尊.txt", Chapter: 3, Para: 12, Page: 7, Pct: 42, Mode: "Scroll", At: now})
	st.set("id:u2", docProgressEntry{VPath: "/lib1/小说/帝尊.txt", Chapter: 1, Para: 2, Pct: 5, At: now - 1000})

	if e, ok := st.get("id:u1", "/lib1/小说/帝尊.txt"); !ok || e.Pct != 42 || e.Chapter != 3 || e.Page != 7 {
		t.Fatalf("u1 progress = %+v ok=%v", e, ok)
	}
	if e, ok := st.get("id:u2", "/lib1/小说/帝尊.txt"); !ok || e.Pct != 5 {
		t.Fatalf("u2 progress = %+v ok=%v", e, ok)
	}
	if _, ok := st.get("guest", "/lib1/小说/帝尊.txt"); ok {
		t.Fatal("guest must not see other users' progress")
	}
	if err := st.flush(); err != nil {
		t.Fatalf("flush: %v", err)
	}
	st2 := newDocProgressStore(dir)
	if e, ok := st2.get("id:u1", "/lib1/小说/帝尊.txt"); !ok || e.Pct != 42 || e.Mode != "Scroll" {
		t.Fatalf("u1 not persisted: %+v ok=%v", e, ok)
	}
	if e, ok := st2.get("id:u2", "/lib1/小说/帝尊.txt"); !ok || e.Pct != 5 {
		t.Fatalf("u2 not persisted: %+v ok=%v", e, ok)
	}
}

func TestDocProgressStoreLastWriteWinsAndClamp(t *testing.T) {
	st := newDocProgressStore(t.TempDir())
	st.saveInterval = time.Hour
	now := time.Now().UnixMilli()
	// 首次写入立即落盘,且字段被规范化。
	e1, ok := st.set("guest", docProgressEntry{
		VPath: "/lib1/a.txt", Chapter: -5, Para: -2, Pct: 130, Mode: "Bad",
		ChapterTitle: string(bytes.Repeat([]byte("长"), docProgressMaxTitle+10)),
		At:           now,
	})
	if !ok {
		t.Fatal("first write should be accepted")
	}
	if e1.Chapter != 0 || e1.Para != 0 || e1.Pct != 100 || e1.Mode != "" {
		t.Fatalf("entry not clamped: %+v", e1)
	}
	if n := len([]rune(e1.ChapterTitle)); n != docProgressMaxTitle {
		t.Fatalf("title length = %d, want %d", n, docProgressMaxTitle)
	}

	// 更旧的写入被拒绝,并返回现有较新记录。
	kept, accepted := st.set("guest", docProgressEntry{VPath: "/lib1/a.txt", Chapter: 9, Pct: 88, At: now - 5000})
	if accepted {
		t.Fatal("stale write must be rejected")
	}
	if kept.Pct != 100 || kept.Chapter != 0 {
		t.Fatalf("stale write should return existing progress, got %+v", kept)
	}

	// 更新的重置(pct=0, at 更大)应被接受,保证跨设备重置也能同步。
	e2, accepted := st.set("guest", docProgressEntry{VPath: "/lib1/a.txt", Pct: 0, At: now + 1000})
	if !accepted || e2.Pct != 0 {
		t.Fatalf("newer reset should win: %+v accepted=%v", e2, accepted)
	}

	// 明显超前的时钟被收敛到服务端时间附近,不会永远压住别的设备。
	future := now + int64(72*time.Hour/time.Millisecond)
	e3, _ := st.set("guest", docProgressEntry{VPath: "/lib1/b.txt", Pct: 10, At: future})
	if e3.At > time.Now().UnixMilli()+int64(time.Hour/time.Millisecond) {
		t.Fatalf("future At should be clamped, got %d", e3.At)
	}
}

func TestDocProgressStoreFlushAndLimit(t *testing.T) {
	dir := t.TempDir()
	st := newDocProgressStore(dir)
	st.saveInterval = time.Hour
	now := time.Now().UnixMilli()
	st.set("guest", docProgressEntry{VPath: "/lib1/a.txt", Pct: 10, At: now})
	if _, ok := newDocProgressStore(dir).get("guest", "/lib1/a.txt"); !ok {
		t.Fatal("first write should be on disk already")
	}
	// 高频写入合并落盘,flush 补齐最新。
	for i := 1; i <= 5; i++ {
		st.set("guest", docProgressEntry{VPath: "/lib1/a.txt", Pct: 10 + i, At: now + int64(i)})
	}
	if e, _ := newDocProgressStore(dir).get("guest", "/lib1/a.txt"); e.Pct == 15 {
		t.Fatal("disk write should be coalesced before flush")
	}
	if err := st.flush(); err != nil {
		t.Fatalf("flush: %v", err)
	}
	if e, ok := newDocProgressStore(dir).get("guest", "/lib1/a.txt"); !ok || e.Pct != 15 {
		t.Fatalf("flushed progress = %+v ok=%v", e, ok)
	}
}

func TestValidDocProgressPath(t *testing.T) {
	for _, ok := range []string{"/lib1/a.txt", "/lib1/小说/帝尊.txt", "/doc.pdf"} {
		if !validDocProgressPath(ok) {
			t.Errorf("path %q should be valid", ok)
		}
	}
	for _, bad := range []string{"", "lib1/a.txt", "/lib1/../a.txt", "/lib1/a\nb.txt", "/lib1/\x00.txt"} {
		if validDocProgressPath(bad) {
			t.Errorf("path %q should be invalid", bad)
		}
	}
	if validDocProgressPath("/" + string(bytes.Repeat([]byte("a"), docProgressMaxVPath))) {
		t.Error("overlong path should be invalid")
	}
}

func TestDocProgressHandlers(t *testing.T) {
	s := &Server{docProgress: newDocProgressStore(t.TempDir())}

	// 初始列表为空。
	rec := httptest.NewRecorder()
	s.handleDocProgressGet(rec, httptest.NewRequest(http.MethodGet, "/api/doc/progress", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("GET list status = %d", rec.Code)
	}
	var listResp struct {
		Items []docProgressEntry `json:"items"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &listResp); err != nil || len(listResp.Items) != 0 {
		t.Fatalf("initial list = %s err=%v", rec.Body.String(), err)
	}

	// 非法 vpath → 400。
	rec = httptest.NewRecorder()
	s.handleDocProgressGet(rec, httptest.NewRequest(http.MethodGet, "/api/doc/progress?vpath=relative.txt", nil))
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("invalid path GET status = %d", rec.Code)
	}

	now := time.Now().UnixMilli()
	body, _ := json.Marshal(docProgressEntry{VPath: "/lib1/书.txt", Chapter: 4, Para: 8, Page: 2, Pct: 33, Mode: "Horizontal", At: now})
	rec = httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodPost, "/api/doc/progress", bytes.NewReader(body))
	s.handleDocProgressSet(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("POST status = %d body=%s", rec.Code, rec.Body.String())
	}
	var setResp struct {
		OK       bool             `json:"ok"`
		Accepted bool             `json:"accepted"`
		Progress docProgressEntry `json:"progress"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &setResp); err != nil || !setResp.OK || !setResp.Accepted || setResp.Progress.Pct != 33 {
		t.Fatalf("POST response = %s err=%v", rec.Body.String(), err)
	}

	// 单条查询命中。
	rec = httptest.NewRecorder()
	s.handleDocProgressGet(rec, httptest.NewRequest(http.MethodGet, "/api/doc/progress?vpath=%2Flib1%2F%E4%B9%A6.txt", nil))
	var getResp struct {
		Found    bool             `json:"found"`
		Progress docProgressEntry `json:"progress"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &getResp); err != nil || !getResp.Found || getResp.Progress.Chapter != 4 {
		t.Fatalf("GET single = %s err=%v", rec.Body.String(), err)
	}

	// 旧的写入被拒绝并返回现有最新进度。
	oldBody, _ := json.Marshal(docProgressEntry{VPath: "/lib1/书.txt", Chapter: 1, Pct: 5, At: now - 1000})
	rec = httptest.NewRecorder()
	s.handleDocProgressSet(rec, httptest.NewRequest(http.MethodPost, "/api/doc/progress", bytes.NewReader(oldBody)))
	if err := json.Unmarshal(rec.Body.Bytes(), &setResp); err != nil || setResp.Accepted || setResp.Progress.Pct != 33 {
		t.Fatalf("stale POST response = %s err=%v", rec.Body.String(), err)
	}

	// 全部列表包含该条。
	rec = httptest.NewRecorder()
	s.handleDocProgressGet(rec, httptest.NewRequest(http.MethodGet, "/api/doc/progress", nil))
	if err := json.Unmarshal(rec.Body.Bytes(), &listResp); err != nil || len(listResp.Items) != 1 || listResp.Items[0].Pct != 33 {
		t.Fatalf("GET all = %s err=%v", rec.Body.String(), err)
	}

	// 未初始化的 store 返回 503 而不是 panic。
	empty := &Server{}
	rec = httptest.NewRecorder()
	empty.handleDocProgressGet(rec, httptest.NewRequest(http.MethodGet, "/api/doc/progress", nil))
	if rec.Code != http.StatusServiceUnavailable {
		t.Fatalf("nil store status = %d, want 503", rec.Code)
	}
}
