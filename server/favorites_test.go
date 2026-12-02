package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// 我的收藏:增删查、幂等、账号隔离、路径校验、落盘重载。
func TestFavoritesLifecycleAndIsolation(t *testing.T) {
	dataDir := t.TempDir()
	libDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(libDir, "a.mp4"), []byte("x"), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.Mkdir(filepath.Join(libDir, "影集"), 0o700); err != nil {
		t.Fatal(err)
	}
	cfg := &Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "L", Path: libDir, Enabled: true}},
	}
	s := &Server{cfg: cfg, favorites: newFavoriteStore(dataDir)}
	u1 := &Session{UserID: "u1", Username: "alice", Role: "user"}
	u2 := &Session{UserID: "u2", Username: "bob", Role: "viewer"}

	post := func(path, body string, sess *Session) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodPost, path, strings.NewReader(body))
		req = req.WithContext(withUser(req.Context(), sess))
		rec := httptest.NewRecorder()
		s.handleFavoritesAdd(rec, req)
		return rec
	}

	// 文件与目录都能收藏,响应始终是 items 数组。
	if rec := post("/api/favorites", `{"vpath":"/lib1/a.mp4"}`, u1); rec.Code != http.StatusOK {
		t.Fatalf("add file status=%d body=%s", rec.Code, rec.Body.String())
	}
	rec := post("/api/favorites", `{"vpath":"lib1/影集"}`, u1) // 缺前导斜杠也应规整
	if rec.Code != http.StatusOK {
		t.Fatalf("add dir status=%d body=%s", rec.Code, rec.Body.String())
	}
	var added struct {
		Items []favoriteItem `json:"items"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &added); err != nil {
		t.Fatalf("bad json: %v", err)
	}
	if len(added.Items) != 2 {
		t.Fatalf("want 2 items, got %d: %s", len(added.Items), rec.Body.String())
	}
	if added.Items[0].VPath != "/lib1/影集" || !added.Items[0].IsDir {
		t.Fatalf("dir favorite not first/marked: %+v", added.Items)
	}
	if added.Items[1].Name != "a.mp4" || added.Items[1].IsDir {
		t.Fatalf("file favorite meta wrong: %+v", added.Items[1])
	}

	// 重复加入同一路径:幂等,不产生重复条目。
	if rec := post("/api/favorites", `{"vpath":"/lib1/a.mp4"}`, u1); !strings.Contains(rec.Body.String(), `"items":[`) ||
		strings.Count(rec.Body.String(), `"vpath":"/lib1/a.mp4"`) != 1 {
		t.Fatalf("duplicate add should be idempotent: %s", rec.Body.String())
	}

	// 越权路径与不存在路径被拒绝。
	if rec := post("/api/favorites", `{"vpath":"/lib9/a.mp4"}`, u1); rec.Code != http.StatusBadRequest {
		t.Fatalf("unknown lib should be 400, got %d", rec.Code)
	}
	if rec := post("/api/favorites", `{"vpath":"/lib1/../../etc/passwd"}`, u1); rec.Code != http.StatusBadRequest {
		t.Fatalf("traversal should be 400, got %d", rec.Code)
	}
	if rec := post("/api/favorites", `{"vpath":"/lib1/missing.mp4"}`, u1); rec.Code != http.StatusNotFound {
		t.Fatalf("missing file should be 404, got %d", rec.Code)
	}

	// 账号隔离:u2 看不到 u1 的收藏,但 viewer 也能收藏自己的。
	u2Req := httptest.NewRequest(http.MethodGet, "/api/favorites", nil)
	u2Req = u2Req.WithContext(withUser(u2Req.Context(), u2))
	u2Rec := httptest.NewRecorder()
	s.handleFavoritesList(u2Rec, u2Req)
	if !strings.Contains(u2Rec.Body.String(), `"items":[]`) {
		t.Fatalf("u2 should see empty list: %s", u2Rec.Body.String())
	}
	if rec := post("/api/favorites", `{"vpath":"/lib1/a.mp4"}`, u2); rec.Code != http.StatusOK {
		t.Fatalf("viewer add status=%d", rec.Code)
	}

	// 删除:幂等,删空后列表为空。
	del := func(vpath string, sess *Session) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodDelete, "/api/favorites?vpath="+vpath, nil)
		req = req.WithContext(withUser(req.Context(), sess))
		r := httptest.NewRecorder()
		s.handleFavoritesRemove(r, req)
		return r
	}
	if rec := del("/lib1/a.mp4", u1); rec.Code != http.StatusOK {
		t.Fatalf("delete status=%d", rec.Code)
	}
	if rec := del("/lib1/a.mp4", u1); rec.Code != http.StatusOK {
		t.Fatalf("delete twice should be idempotent, got %d", rec.Code)
	}

	// 落盘后重新加载仍能看到剩余条目。
	reloaded := newFavoriteStore(dataDir)
	if items := reloaded.list("id:u1"); len(items) != 1 || items[0].VPath != "/lib1/影集" {
		t.Fatalf("reload lost favorites: %+v", items)
	}
	if items := reloaded.list("id:u2"); len(items) != 1 {
		t.Fatalf("u2 favorites not persisted: %+v", items)
	}
}
