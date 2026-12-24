package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
	"time"
)

func TestDocSavedStoreBookmarkLWWAndTombstone(t *testing.T) {
	dir := t.TempDir()
	st := newDocSavedStore(dir)
	st.saveInterval = time.Hour
	now := time.Now()
	at := now.UnixMilli()

	out, err := st.merge("id:u1", docSavedPayload{Bookmarks: []docSavedBookmark{{
		ID: "b1", VPath: "/lib1/书.txt", Name: "书.txt", Page: 3, Pct: 20, At: at,
	}}}, now)
	if err != nil || len(out.Bookmarks) != 1 || out.Bookmarks[0].Page != 3 {
		t.Fatalf("merge create: out=%+v err=%v", out, err)
	}
	// 更旧的更新被忽略。
	out, err = st.merge("id:u1", docSavedPayload{Bookmarks: []docSavedBookmark{{
		ID: "b1", VPath: "/lib1/书.txt", Page: 9, Pct: 90, At: at - 1000,
	}}}, now)
	if err != nil || out.Bookmarks[0].Page != 3 || out.Bookmarks[0].Pct != 20 {
		t.Fatalf("stale update must be ignored: %+v err=%v", out, err)
	}
	// 删除墓碑更新时生效,且保留 vpath。
	out, err = st.merge("id:u1", docSavedPayload{Bookmarks: []docSavedBookmark{{
		ID: "b1", At: at + 1000, Deleted: true,
	}}}, now)
	if err != nil || len(out.Bookmarks) != 1 || !out.Bookmarks[0].Deleted || out.Bookmarks[0].VPath != "/lib1/书.txt" {
		t.Fatalf("tombstone merge: %+v err=%v", out.Bookmarks, err)
	}
	// 更旧的活动记录不能复活删除的书签。
	out, _ = st.merge("id:u1", docSavedPayload{Bookmarks: []docSavedBookmark{{
		ID: "b1", VPath: "/lib1/书.txt", Page: 2, At: at + 500,
	}}}, now)
	if !out.Bookmarks[0].Deleted {
		t.Fatalf("stale active write resurrected bookmark: %+v", out.Bookmarks[0])
	}
	if err := st.flush(); err != nil {
		t.Fatalf("flush: %v", err)
	}
	st2 := newDocSavedStore(dir)
	got := st2.snapshot("id:u1")
	if len(got.Bookmarks) != 1 || !got.Bookmarks[0].Deleted {
		t.Fatalf("tombstone not persisted: %+v", got.Bookmarks)
	}
	if got := st2.snapshot("id:u2"); len(got.Bookmarks) != 0 || len(got.BookLists) != 0 {
		t.Fatalf("accounts must be isolated: %+v", got)
	}
}

func TestDocSavedStoreDelayedSaveWithoutNextRequest(t *testing.T) {
	dir := t.TempDir()
	st := newDocSavedStore(dir)
	st.saveInterval = 20 * time.Millisecond
	now := time.Now()
	if _, err := st.merge("id:u1", docSavedPayload{Bookmarks: []docSavedBookmark{{
		ID: "auto1", VPath: "/lib1/书.txt", Name: "书.txt", Page: 7, Pct: 55, At: now.UnixMilli(),
	}}}, now); err != nil {
		t.Fatalf("merge: %v", err)
	}
	deadline := time.Now().Add(2 * time.Second)
	for {
		st2 := newDocSavedStore(dir)
		got := st2.snapshot("id:u1")
		if len(got.Bookmarks) == 1 && got.Bookmarks[0].ID == "auto1" && got.Bookmarks[0].Page == 7 {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("delayed save did not flush without a follow-up request: %+v", got.Bookmarks)
		}
		time.Sleep(10 * time.Millisecond)
	}
	if err := st.flush(); err != nil {
		t.Fatalf("flush after timer save: %v", err)
	}
}

func TestDocSavedStoreListWholeSnapshotLWW(t *testing.T) {
	st := newDocSavedStore(t.TempDir())
	st.saveInterval = time.Hour
	now := time.Now()
	at := now.UnixMilli()
	out, err := st.merge("guest", docSavedPayload{BookLists: []docSavedList{{
		ID: "l1", Name: "推理", CreatedAt: at, UpdatedAt: at,
		Items: []docSavedListItem{{Path: "/lib1/a.txt", Name: "a.txt", At: at}, {Path: "/lib1/b.txt", Name: "b.txt", At: at}},
	}}}, now)
	if err != nil || len(out.BookLists) != 1 || len(out.BookLists[0].Items) != 2 {
		t.Fatalf("create list: %+v err=%v", out.BookLists, err)
	}
	// 旧整单快照不覆盖更新后的重命名与删除条目。
	out, _ = st.merge("guest", docSavedPayload{BookLists: []docSavedList{{
		ID: "l1", Name: "旧名", CreatedAt: at, UpdatedAt: at - 1,
		Items: []docSavedListItem{{Path: "/lib1/a.txt", Name: "a.txt", At: at}},
	}}}, now)
	if out.BookLists[0].Name != "推理" || len(out.BookLists[0].Items) != 2 {
		t.Fatalf("stale list write accepted: %+v", out.BookLists[0])
	}
	out, _ = st.merge("guest", docSavedPayload{BookLists: []docSavedList{{
		ID: "l1", Name: "悬疑", CreatedAt: at, UpdatedAt: at + 100,
		Items: []docSavedListItem{{Path: "/lib1/b.txt", Name: "b.txt", At: at + 100}},
	}}}, now)
	if out.BookLists[0].Name != "悬疑" || len(out.BookLists[0].Items) != 1 || out.BookLists[0].Items[0].Path != "/lib1/b.txt" {
		t.Fatalf("newer list replacement failed: %+v", out.BookLists[0])
	}
	// 删除墓碑覆盖整单。
	out, _ = st.merge("guest", docSavedPayload{BookLists: []docSavedList{{ID: "l1", UpdatedAt: at + 200, Deleted: true}}}, now)
	if len(out.BookLists) != 1 || !out.BookLists[0].Deleted || out.BookLists[0].Name != "悬疑" {
		t.Fatalf("list delete tombstone failed: %+v", out.BookLists)
	}
	if len(out.BookLists[0].Items) != 0 {
		t.Fatalf("deleted list should drop items: %+v", out.BookLists[0].Items)
	}
}

func TestDocSavedNormalizeAndLimits(t *testing.T) {
	now := time.Now()
	at := now.UnixMilli()
	longName := string(bytes.Repeat([]byte("长"), docSavedMaxListName+20))
	longText := string(bytes.Repeat([]byte("长"), docSavedMaxSnippet+50))
	items := make([]docSavedListItem, 0, docSavedMaxItems+10)
	for i := 0; i < docSavedMaxItems+10; i++ {
		items = append(items, docSavedListItem{Path: "/lib1/" + strings.Repeat("x", i+1) + ".txt", Name: longName, Page: -3, Pct: 300, At: at})
	}
	out, err := normalizeDocSavedPayload(docSavedPayload{
		Bookmarks: []docSavedBookmark{{
			ID: " b1 ", VPath: "/lib1/a.txt", Name: longText, Snippet: longText,
			ChapterTitle: longText, Page: -1, Pct: 200, Platform: "bad", At: at,
		}},
		BookLists: []docSavedList{{ID: "l1", Name: longName, CreatedAt: 0, UpdatedAt: at, Items: items}},
	}, now)
	if err != nil {
		t.Fatalf("normalize: %v", err)
	}
	b := out.Bookmarks[0]
	if b.Page != 0 || b.Pct != 100 || b.Platform != "" {
		t.Fatalf("bookmark clamp failed: %+v", b)
	}
	if len([]rune(b.Name)) != docSavedMaxName || len([]rune(b.Snippet)) != docSavedMaxSnippet {
		t.Fatalf("bookmark length clamp failed: %d/%d", len([]rune(b.Name)), len([]rune(b.Snippet)))
	}
	l := out.BookLists[0]
	if len([]rune(l.Name)) != docSavedMaxListName || len(l.Items) != docSavedMaxItems {
		t.Fatalf("list clamp failed: name=%d items=%d", len([]rune(l.Name)), len(l.Items))
	}
	if l.Items[0].Page != 0 || l.Items[0].Pct != 100 {
		t.Fatalf("item clamp failed: %+v", l.Items[0])
	}
	if _, err := normalizeDocSavedPayload(docSavedPayload{Bookmarks: []docSavedBookmark{{ID: "b", VPath: "../etc/passwd", At: at}}}, now); err == nil {
		t.Fatal("invalid vpath must be rejected")
	}
	if _, err := normalizeDocSavedPayload(docSavedPayload{BookLists: []docSavedList{{ID: "l", Name: "  ", UpdatedAt: at}}}, now); err == nil {
		t.Fatal("empty list name must be rejected")
	}
}

func TestDocSavedHandlers(t *testing.T) {
	srv := &Server{docSaved: newDocSavedStore(t.TempDir())}
	srv.docSaved.saveInterval = time.Hour

	// 空状态(无登录上下文按 guest 处理)
	req := httptest.NewRequest(http.MethodGet, "/api/doc/saved", nil)
	rr := httptest.NewRecorder()
	srv.handleDocSavedGet(rr, req)
	if rr.Code != http.StatusOK || !strings.Contains(rr.Body.String(), `"bookmarks":[]`) {
		t.Fatalf("GET empty: code=%d body=%s", rr.Code, rr.Body.String())
	}

	// POST 合并并返回全量
	at := strconv.FormatInt(time.Now().UnixMilli(), 10)
	body := `{"bookmarks":[{"id":"b1","vpath":"/lib1/a.txt","name":"a.txt","page":2,"pct":30,"at":` + at +
		`}],"booklists":[{"id":"l1","name":"收藏","updatedAt":` + at +
		`,"items":[{"path":"/lib1/a.txt","name":"a.txt","at":` + at + `}]}]}`
	req = httptest.NewRequest(http.MethodPost, "/api/doc/saved", strings.NewReader(body))
	rr = httptest.NewRecorder()
	srv.handleDocSavedSync(rr, req)
	if rr.Code != http.StatusOK {
		t.Fatalf("POST code=%d body=%s", rr.Code, rr.Body.String())
	}
	var resp docSavedPayload
	if err := json.Unmarshal(rr.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if len(resp.Bookmarks) != 1 || resp.Bookmarks[0].ID != "b1" || len(resp.BookLists) != 1 || resp.BookLists[0].Name != "收藏" {
		t.Fatalf("POST merged response: %+v", resp)
	}

	// 非法 JSON / 非法路径返回 400
	for _, bad := range []string{"{", `{"bookmarks":[{"id":"b2","vpath":"../bad","at":1}]}`} {
		req = httptest.NewRequest(http.MethodPost, "/api/doc/saved", strings.NewReader(bad))
		rr = httptest.NewRecorder()
		srv.handleDocSavedSync(rr, req)
		if rr.Code != http.StatusBadRequest {
			t.Fatalf("bad body %q => code=%d body=%s", bad, rr.Code, rr.Body.String())
		}
	}
}
