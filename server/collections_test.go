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
	// 时间戳为秒级,同一秒内创建的合集应「后创建的在前」(list 倒序构建 + 稳定排序)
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

// TestCollectionsListEnrichesEntries 覆盖 Q3 合集列表角标:列表里每个条目
// 都要带 missing/size,但 collections.json 的落盘结构保持不变。
func TestCollectionsListEnrichesEntries(t *testing.T) {
	dataDir := t.TempDir()
	libDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(libDir, "a.mp4"), []byte("data"), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.Mkdir(filepath.Join(libDir, "剧集"), 0o700); err != nil {
		t.Fatal(err)
	}
	cfg := &Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "L", Path: libDir, Enabled: true}},
	}
	s := &Server{cfg: cfg, collections: newCollectionStore(dataDir)}
	user := "id:u1"
	c, err := s.collections.create(user, "测试")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.collections.addEntries(user, c.ID, []collectionEntry{
		{VPath: "/lib1/a.mp4", Name: "a.mp4"},
		{VPath: "/lib1/剧集", Name: "剧集", IsDir: true},
		{VPath: "/lib1/gone.mp4", Name: "gone.mp4"}, // 条目存在但文件已删除
	}); err != nil {
		t.Fatal(err)
	}

	req := httptest.NewRequest(http.MethodGet, "/api/collections", nil)
	sess := &Session{UserID: "u1", Username: "alice", Role: "user"}
	req = req.WithContext(withUser(req.Context(), sess))
	rec := httptest.NewRecorder()
	s.handleCollectionsList(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("list status=%d body=%s", rec.Code, rec.Body.String())
	}
	var resp struct {
		Items []struct {
			ID      string `json:"id"`
			Entries []struct {
				VPath   string `json:"vpath"`
				Missing bool   `json:"missing"`
				Size    int64  `json:"size"`
			} `json:"entries"`
		} `json:"items"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("bad json: %v body=%s", err, rec.Body.String())
	}
	if len(resp.Items) != 1 || resp.Items[0].ID != c.ID {
		t.Fatalf("want one collection, got %s", rec.Body.String())
	}
	got := map[string]struct {
		Missing bool
		Size    int64
	}{}
	for _, e := range resp.Items[0].Entries {
		got[e.VPath] = struct {
			Missing bool
			Size    int64
		}{e.Missing, e.Size}
	}
	if v, ok := got["/lib1/a.mp4"]; !ok || v.Missing || v.Size != 4 {
		t.Fatalf("existing file should have size 4, got %+v (body=%s)", got, rec.Body.String())
	}
	if v, ok := got["/lib1/剧集"]; !ok || v.Missing || v.Size != 0 {
		t.Fatalf("directory should be present with zero size, got %+v", got)
	}
	if v, ok := got["/lib1/gone.mp4"]; !ok || !v.Missing {
		t.Fatalf("deleted entry should be missing, got %+v", got)
	}
	raw, err := os.ReadFile(filepath.Join(dataDir, "collections.json"))
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(string(raw), `"missing"`) || strings.Contains(string(raw), `"size"`) {
		t.Fatalf("collections.json must keep original fields, got %s", raw)
	}
}

// TestCollectionMutationResponsesDoNotExposeViewFields 锁定 Q3 契约的另一半:
// missing/size 只在 GET 列表出现,合集写操作仍返回原始 collection DTO。
func TestCollectionMutationResponsesDoNotExposeViewFields(t *testing.T) {
	dataDir := t.TempDir()
	libDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(libDir, "a.mp4"), []byte("data"), 0o600); err != nil {
		t.Fatal(err)
	}
	cfg := &Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "L", Path: libDir, Enabled: true}},
	}
	s := &Server{cfg: cfg, collections: newCollectionStore(dataDir)}
	sess := &Session{UserID: "u1", Username: "alice", Role: "user"}

	post := func(path, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodPost, path, strings.NewReader(body))
		req = req.WithContext(withUser(req.Context(), sess))
		rec := httptest.NewRecorder()
		switch path {
		case "/api/collections":
			s.handleCollectionsCreate(rec, req)
		case "/api/collections/entries":
			s.handleCollectionsEntriesAdd(rec, req)
		case "/api/collections/entries/remove":
			s.handleCollectionsEntriesRemove(rec, req)
		}
		return rec
	}
	createRec := post("/api/collections", `{"name":"测试"}`)
	if createRec.Code != http.StatusOK {
		t.Fatalf("create status=%d body=%s", createRec.Code, createRec.Body.String())
	}
	var created collection
	if err := json.Unmarshal(createRec.Body.Bytes(), &created); err != nil || created.ID == "" {
		t.Fatalf("bad create response: %s err=%v", createRec.Body.String(), err)
	}
	addRec := post("/api/collections/entries", `{"id":"`+created.ID+`","entries":[{"vpath":"/lib1/a.mp4"}]}`)
	if addRec.Code != http.StatusOK {
		t.Fatalf("add status=%d body=%s", addRec.Code, addRec.Body.String())
	}
	rmRec := post("/api/collections/entries/remove", `{"id":"`+created.ID+`","vpaths":["/lib1/a.mp4"]}`)
	if rmRec.Code != http.StatusOK {
		t.Fatalf("remove status=%d body=%s", rmRec.Code, rmRec.Body.String())
	}
	for name, body := range map[string]string{
		"create": createRec.Body.String(), "entries-add": addRec.Body.String(), "entries-remove": rmRec.Body.String(),
	} {
		if strings.Contains(body, `"missing"`) || strings.Contains(body, `"size"`) {
			t.Fatalf("%s response must not expose view fields: %s", name, body)
		}
	}
}

// TestCollectionStoreReorderEntries 覆盖「拖拽排序」的语义:order 列出的条目按 order 位置,
// 未列出的条目保持原相对顺序追加,重复/空串忽略,跨账号拒绝。
func TestCollectionStoreReorderEntries(t *testing.T) {
	cs := newCollectionStore(t.TempDir())
	c, err := cs.create("id:u1", "剧集")
	if err != nil {
		t.Fatal(err)
	}
	_, err = cs.addEntries("id:u1", c.ID, []collectionEntry{
		{VPath: "/lib1/s1", Name: "第一季"},
		{VPath: "/lib1/s2", Name: "第二季"},
		{VPath: "/lib1/s3", Name: "第三季"},
		{VPath: "/lib1/trailer.mp4", Name: "trailer.mp4"},
	})
	if err != nil {
		t.Fatal(err)
	}

	// s3 → s1 → s2;trailer 没列出,应留在末尾。
	got, err := cs.reorderEntries("id:u1", c.ID, []string{"/lib1/s3", "/lib1/s1", "/lib1/s1", "", "/lib1/s2"})
	if err != nil {
		t.Fatal(err)
	}
	want := []string{"/lib1/s3", "/lib1/s1", "/lib1/s2", "/lib1/trailer.mp4"}
	if len(got.Entries) != len(want) {
		t.Fatalf("reorder must not drop entries, got %#v", got.Entries)
	}
	for i, p := range want {
		if got.Entries[i].VPath != p {
			t.Fatalf("position %d want %s got %s (%#v)", i, p, got.Entries[i].VPath, got.Entries)
		}
	}

	// 只列出部分条目时,其余保持相对顺序。
	got, err = cs.reorderEntries("id:u1", c.ID, []string{"/lib1/trailer.mp4"})
	if err != nil {
		t.Fatal(err)
	}
	want2 := []string{"/lib1/trailer.mp4", "/lib1/s3", "/lib1/s1", "/lib1/s2"}
	for i, p := range want2 {
		if got.Entries[i].VPath != p {
			t.Fatalf("partial order position %d want %s got %s", i, p, got.Entries[i].VPath)
		}
	}

	// 跨账号拒绝 + 不存在的合集报错。
	if _, err := cs.reorderEntries("id:u2", c.ID, []string{"/lib1/s1"}); err == nil {
		t.Fatal("reorder must be isolated by user")
	}
	if _, err := cs.reorderEntries("id:u1", "nope", nil); err == nil {
		t.Fatal("reorder missing collection should error")
	}
}

// TestIndexMediaUnderPathsOrdered 覆盖「合集内所有文件」按条目顺序铺开:
// 第一个文件夹的文件排完再接第二个,文件夹内部自然序(第2集在第10集前),跨组去重与分页。
func TestIndexMediaUnderPathsOrdered(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()
	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind)
		VALUES (?,?,?,?,0,?,1,?)`
	paths := []string{
		"/lib1/s2/e10.mp4", "/lib1/s2/e2.mp4", "/lib1/s2/e1.mp4",
		"/lib1/s1/e3.mp4", "/lib1/s1/e1.mp4",
		"/lib1/loose.mp4",
	}
	for _, p := range paths {
		name := filepath.Base(p)
		if _, e := ix.db.Exec(ins, "lib1", p, DirVirtual(p), name, int64(10), "video"); e != nil {
			t.Fatal(e)
		}
	}

	// 顺序:s2 文件夹 → s1 文件夹 → 最后的散文件。
	hits, err := ix.MediaUnderPathsOrdered("video", []string{"/lib1/s2", "/lib1/s1", "/lib1/loose.mp4"}, "", 0, 100)
	if err != nil {
		t.Fatal(err)
	}
	got := make([]string, 0, len(hits))
	for _, h := range hits {
		got = append(got, h.Name)
	}
	want := []string{"e1.mp4", "e2.mp4", "e10.mp4", "e1.mp4", "e3.mp4", "loose.mp4"}
	if len(got) != len(want) {
		t.Fatalf("want %v got %v", want, got)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("order mismatch at %d: want %v got %v", i, want, got)
		}
	}

	// 分页:offset/limit 在拼接之后切,不能把第二个文件夹的文件提前。
	page, err := ix.MediaUnderPathsOrdered("video", []string{"/lib1/s2", "/lib1/s1", "/lib1/loose.mp4"}, "", 2, 2)
	if err != nil {
		t.Fatal(err)
	}
	if len(page) != 2 || page[0].Name != "e10.mp4" || page[1].Name != "e1.mp4" {
		t.Fatalf("pagination should slice concatenated list, got %#v", page)
	}

	// 同一路径重复出现只返回一次。
	dedup, err := ix.MediaUnderPathsOrdered("video", []string{"/lib1/s1", "/lib1/s1"}, "", 0, 100)
	if err != nil {
		t.Fatal(err)
	}
	if len(dedup) != 2 {
		t.Fatalf("duplicate paths must be deduped, got %d", len(dedup))
	}
}

// TestNaturalLess 锁住自然序:数字段按数值比较,前导零与不同长度都要正确。
func TestNaturalLess(t *testing.T) {
	cases := []struct {
		a, b string
		want bool
	}{
		{"e2.mp4", "e10.mp4", true},
		{"e10.mp4", "e2.mp4", false},
		{"第2集", "第10集", true},
		{"a007", "a7", false},
		{"a7", "a007", false},
		{"abc", "abd", true},
		{"ab", "abc", true},
	}
	for _, c := range cases {
		if got := naturalLess(c.a, c.b); got != c.want {
			t.Errorf("naturalLess(%q,%q)=%v want %v", c.a, c.b, got, c.want)
		}
	}
}

// TestCollectionCoverAndPartialUpdate 覆盖「合集管理」:只改名 / 只换封面 / 清除封面,
// 以及封面必须是存储库里真实存在的图片(合集条目不受影响——封面只存引用)。
func TestCollectionCoverAndPartialUpdate(t *testing.T) {
	dataDir := t.TempDir()
	libDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(libDir, "cover.png"), []byte("png"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(libDir, "note.txt"), []byte("txt"), 0o644); err != nil {
		t.Fatal(err)
	}
	cfg := &Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "L", Path: libDir, Enabled: true}},
	}
	ix, err := OpenIndex(dataDir)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { ix.Close() })
	s := &Server{cfg: cfg, index: ix, collections: newCollectionStore(dataDir)}
	u1 := &Session{UserID: "u1", Username: "alice", Role: "user"}

	c, err := s.collections.create("id:u1", "剧集")
	if err != nil {
		t.Fatal(err)
	}
	post := func(body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodPost, "/api/collections/update", strings.NewReader(body))
		req = req.WithContext(withUser(req.Context(), u1))
		rec := httptest.NewRecorder()
		s.handleCollectionsUpdate(rec, req)
		return rec
	}

	// 只换封面:名称保持,响应里带 cover。
	rec := post(`{"id":"` + c.ID + `","cover":"/lib1/cover.png"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("set cover status=%d body=%s", rec.Code, rec.Body.String())
	}
	if !strings.Contains(rec.Body.String(), `"cover":"/lib1/cover.png"`) || !strings.Contains(rec.Body.String(), `"name":"剧集"`) {
		t.Fatalf("set cover response unexpected: %s", rec.Body.String())
	}
	// 只改名:封面必须保留。
	rec = post(`{"id":"` + c.ID + `","name":"新名字"}`)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"name":"新名字"`) || !strings.Contains(rec.Body.String(), `"cover":"/lib1/cover.png"`) {
		t.Fatalf("rename response unexpected: code=%d body=%s", rec.Code, rec.Body.String())
	}
	// 非图片 / 不存在 / 目录 / 空 body 各自被拒。
	if rec = post(`{"id":"` + c.ID + `","cover":"/lib1/note.txt"}`); rec.Code != http.StatusBadRequest {
		t.Fatalf("non-image cover should be 400, got %d %s", rec.Code, rec.Body.String())
	}
	if rec = post(`{"id":"` + c.ID + `","cover":"/lib1/nope.png"}`); rec.Code != http.StatusBadRequest {
		t.Fatalf("missing cover should be 400, got %d", rec.Code)
	}
	if rec = post(`{"id":"` + c.ID + `","cover":"/lib1"}`); rec.Code != http.StatusBadRequest {
		t.Fatalf("dir cover should be 400, got %d", rec.Code)
	}
	if rec = post(`{"id":"` + c.ID + `"}`); rec.Code != http.StatusBadRequest {
		t.Fatalf("empty patch should be 400, got %d", rec.Code)
	}
	// 空串清除封面;合集条目始终为空——封面不写进 entries。
	rec = post(`{"id":"` + c.ID + `","cover":""}`)
	if rec.Code != http.StatusOK || strings.Contains(rec.Body.String(), `"cover"`) {
		t.Fatalf("clear cover unexpected: code=%d body=%s", rec.Code, rec.Body.String())
	}
	if !strings.Contains(rec.Body.String(), `"entries":[]`) {
		t.Fatalf("cover must not become an entry: %s", rec.Body.String())
	}
	// 别人的合集改不动。
	req := httptest.NewRequest(http.MethodPost, "/api/collections/update", strings.NewReader(`{"id":"`+c.ID+`","name":"x"}`))
	req = req.WithContext(withUser(req.Context(), &Session{UserID: "u2", Username: "bob"}))
	rec = httptest.NewRecorder()
	s.handleCollectionsUpdate(rec, req)
	if rec.Code != http.StatusNotFound {
		t.Fatalf("other user should get 404, got %d", rec.Code)
	}
}
