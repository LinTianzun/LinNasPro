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

func TestCollectionStoreCRUDAndIsolation(t *testing.T) {
	dir := t.TempDir()
	cs := newCollectionStore(dir)

	c1, err := cs.create("id:u1", "电影")
	if err != nil {
		t.Fatal(err)
	}
	if c1.ID == "" || c1.Name != "电影" {
		t.Fatalf("create got %+v", c1)
	}
	time.Sleep(2 * time.Millisecond) // 保证 UpdatedAt 毫秒级不同,验证排序
	c2, err := cs.create("id:u1", "纪录片")
	if err != nil {
		t.Fatal(err)
	}

	list := cs.list("id:u1")
	if len(list) != 2 {
		t.Fatalf("u1 should have 2 collections, got %d", len(list))
	}
	// 按更新时间倒序:c2 较新在前。
	if list[0].ID != c2.ID {
		t.Fatalf("list should be sorted by updatedAt desc, got %#v", list)
	}

	// 跨账号隔离。
	if len(cs.list("id:u2")) != 0 {
		t.Fatal("u2 must not see u1's collections")
	}
	if _, ok := cs.get("id:u2", c1.ID); ok {
		t.Fatal("get must be isolated by user")
	}

	// 重命名。
	renamed, err := cs.rename("id:u1", c1.ID, "电影合集")
	if err != nil || renamed.Name != "电影合集" {
		t.Fatalf("rename got %+v err=%v", renamed, err)
	}

	// 删除。
	if err := cs.remove("id:u1", c1.ID); err != nil {
		t.Fatal(err)
	}
	if len(cs.list("id:u1")) != 1 {
		t.Fatal("after delete should have 1")
	}

	// 持久化:重新打开应恢复。
	cs2 := newCollectionStore(dir)
	if got := cs2.list("id:u1"); len(got) != 1 || got[0].ID != c2.ID {
		t.Fatalf("persistence failed, got %#v", got)
	}

	// 操作不存在的合集返回错误。
	if _, err := cs.rename("id:u1", "nope", "x"); err == nil {
		t.Fatal("rename missing should error")
	}
	if err := cs.remove("id:u1", "nope"); err == nil {
		t.Fatal("remove missing should error")
	}
}

func TestCollectionStoreEntriesDedupCapRemove(t *testing.T) {
	cs := newCollectionStore(t.TempDir())
	c, err := cs.create("id:u1", "测试")
	if err != nil {
		t.Fatal(err)
	}
	entries := []collectionEntry{
		{VPath: "/lib1/a.mp4", Name: "a.mp4"},
		{VPath: "/lib1/b.mp4", Name: "b.mp4"},
		{VPath: "/lib1/a.mp4", Name: "a.mp4"}, // 重复
	}
	got, err := cs.addEntries("id:u1", c.ID, entries)
	if err != nil {
		t.Fatal(err)
	}
	if len(got.Entries) != 2 {
		t.Fatalf("dedup failed, got %d entries: %#v", len(got.Entries), got.Entries)
	}

	// 另一个账号不能往 u1 的合集加。
	if _, err := cs.addEntries("id:u2", c.ID, []collectionEntry{{VPath: "/lib1/x.mp4"}}); err == nil {
		t.Fatal("addEntries must be isolated by user")
	}

	// 移除条目。
	got, err = cs.removeEntries("id:u1", c.ID, []string{"/lib1/a.mp4"})
	if err != nil {
		t.Fatal(err)
	}
	if len(got.Entries) != 1 || got.Entries[0].VPath != "/lib1/b.mp4" {
		t.Fatalf("removeEntries failed, got %#v", got.Entries)
	}
}

func TestCollectionStoreRejectsBadName(t *testing.T) {
	cs := newCollectionStore(t.TempDir())
	if _, err := cs.create("id:u1", ""); err == nil {
		t.Fatal("empty name should be rejected")
	}
	if _, err := cs.create("id:u1", strings.Repeat("长", collectionMaxName+1)); err == nil {
		t.Fatal("overlong name should be rejected")
	}
}

// TestIndexMediaUnderPathsBypassesHide 验证合集解析绕过 MediaHide,
// 且目录条目递归子文件、文件条目精确匹配、相似前缀不误伤。
func TestIndexMediaUnderPathsBypassesHide(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()
	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind)
		VALUES (?,?,?,?,0,?,1,?)`
	rows := []struct{ lib, path, name, kind string }{
		{"lib1", "/lib1/pub/a.mp4", "a.mp4", "video"},
		{"lib1", "/lib1/priv/b.mp4", "b.mp4", "video"},      // 被 media-hide 隐藏
		{"lib1", "/lib1/priv/sub/c.mp4", "c.mp4", "video"},  // priv 的子目录
		{"lib1", "/lib1/privv/d.mp4", "d.mp4", "video"},     // 相似前缀,不应被 priv 命中
		{"lib1", "/lib1/cover.jpg", "cover.jpg", "image"},
	}
	for _, r := range rows {
		if _, e := ix.db.Exec(ins, r.lib, r.path, DirVirtual(r.path), r.name, int64(10), r.kind); e != nil {
			t.Fatal(e)
		}
	}
	// 普通 /api/media 会排除 priv。
	normal, _ := ix.Media("video", "", "", 0, 100, []string{"/lib1/priv"})
	for _, h := range normal {
		if h.Name == "b.mp4" || h.Name == "c.mp4" {
			t.Fatalf("normal media should exclude hidden, got %#v", normal)
		}
	}

	// 合集包含 priv(目录)与 cover.jpg(文件)→ 应绕过隐藏,递归 priv,精确命中 cover。
	hits, err := ix.MediaUnderPaths("video", []string{"/lib1/priv"}, "", 0, 100)
	if err != nil {
		t.Fatal(err)
	}
	names := map[string]bool{}
	for _, h := range hits {
		names[h.Name] = true
	}
	if !names["b.mp4"] || !names["c.mp4"] {
		t.Errorf("collection media should include hidden entries, got %#v", hits)
	}
	if names["a.mp4"] || names["d.mp4"] {
		t.Errorf("collection media should not include unrelated/similar-prefix entries, got %#v", hits)
	}
	// kind 过滤:cover.jpg 是 image,查 video 不应出现。
	if names["cover.jpg"] {
		t.Error("kind filter should exclude image when querying video")
	}

	// 空 paths 返回空。
	if got, _ := ix.MediaUnderPaths("video", []string{}, "", 0, 100); len(got) != 0 {
		t.Fatal("empty paths should return empty")
	}
}

// TestCollectionsHandlersEndToEnd 端到端:u1 创建合集→加入一个被 media-hide 的文件→
// u2 不可见→合集媒体解析绕过隐藏返回该文件。
func TestCollectionsHandlersEndToEnd(t *testing.T) {
	dataDir := t.TempDir()
	libDir := t.TempDir()
	secretDir := filepath.Join(libDir, "secret")
	if err := os.MkdirAll(secretDir, 0o755); err != nil {
		t.Fatal(err)
	}
	videoFile := filepath.Join(secretDir, "a.mp4")
	if err := os.WriteFile(videoFile, []byte("data"), 0o644); err != nil {
		t.Fatal(err)
	}

	cfg := &Config{
		DataDir: dataDir,
		Libraries: []Library{
			{ID: "lib1", Name: "L", Path: libDir, Enabled: true, MediaHide: []string{"secret"}},
		},
	}
	ix, err := OpenIndex(dataDir)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { ix.Close() })
	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind)
		VALUES (?,?,?,?,0,?,1,?)`
	if _, e := ix.db.Exec(ins, "lib1", "/lib1/secret/a.mp4", DirVirtual("/lib1/secret/a.mp4"), "a.mp4", int64(4), "video"); e != nil {
		t.Fatal(e)
	}

	s := &Server{cfg: cfg, index: ix, collections: newCollectionStore(dataDir)}
	u1 := &Session{UserID: "u1", Username: "alice", Role: "user"}
	u2 := &Session{UserID: "u2", Username: "bob", Role: "user"}

	// u1 创建合集。
	createReq := httptest.NewRequest(http.MethodPost, "/api/collections", strings.NewReader(`{"name":"私房"}`))
	createReq = createReq.WithContext(withUser(createReq.Context(), u1))
	createRec := httptest.NewRecorder()
	s.handleCollectionsCreate(createRec, createReq)
	if createRec.Code != http.StatusOK {
		t.Fatalf("create status=%d body=%s", createRec.Code, createRec.Body.String())
	}
	// 空合集必须序列化为 "entries":[],不能是 null——前端会直接读 entries.length。
	if body := createRec.Body.String(); !strings.Contains(body, `"entries":[]`) {
		t.Fatalf("empty collection must serialize entries as [], got %s", body)
	}
	// 解析创建返回的 id。
	var created collection
	if err := json.Unmarshal(createRec.Body.Bytes(), &created); err != nil || created.ID == "" {
		t.Fatalf("create response invalid: %s err=%v", createRec.Body.String(), err)
	}

	// u1 加入 /lib1/secret/a.mp4(该路径被 media-hide)。
	addBody := `{"id":"` + created.ID + `","entries":[{"vpath":"/lib1/secret/a.mp4"}]}`
	addReq := httptest.NewRequest(http.MethodPost, "/api/collections/entries", strings.NewReader(addBody))
	addReq = addReq.WithContext(withUser(addReq.Context(), u1))
	addRec := httptest.NewRecorder()
	s.handleCollectionsEntriesAdd(addRec, addReq)
	if addRec.Code != http.StatusOK {
		t.Fatalf("add entries status=%d body=%s", addRec.Code, addRec.Body.String())
	}

	// u2 列表应为空(隔离)。
	u2Req := httptest.NewRequest(http.MethodGet, "/api/collections", nil)
	u2Req = u2Req.WithContext(withUser(u2Req.Context(), u2))
	u2Rec := httptest.NewRecorder()
	s.handleCollectionsList(u2Rec, u2Req)
	if !strings.Contains(u2Rec.Body.String(), `"items":[]`) {
		t.Fatalf("u2 should not see u1 collections: %s", u2Rec.Body.String())
	}

	// 合集媒体解析应返回被隐藏的 a.mp4(绕过 MediaHide)。
	mediaReq := httptest.NewRequest(http.MethodGet, "/api/collections/media?id="+created.ID+"&type=video", nil)
	mediaReq = mediaReq.WithContext(withUser(mediaReq.Context(), u1))
	mediaRec := httptest.NewRecorder()
	s.handleCollectionsMedia(mediaRec, mediaReq)
	if mediaRec.Code != http.StatusOK {
		t.Fatalf("media status=%d body=%s", mediaRec.Code, mediaRec.Body.String())
	}
	if !strings.Contains(mediaRec.Body.String(), "a.mp4") {
		t.Fatalf("collection media should include hidden file, got %s", mediaRec.Body.String())
	}
}
