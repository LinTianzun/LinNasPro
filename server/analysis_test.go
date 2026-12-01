package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// mustWrite 写入一个测试文件(字节内容)。
func mustWrite(t *testing.T, p, content string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(p, []byte(content), 0o644); err != nil {
		t.Fatal(err)
	}
}

func TestSampleHashOfFile(t *testing.T) {
	dir := t.TempDir()
	a := filepath.Join(dir, "a.bin")
	b := filepath.Join(dir, "b.bin")
	c := filepath.Join(dir, "c.bin")
	mustWrite(t, a, "hello world 1234")
	mustWrite(t, b, "hello world 1234")
	mustWrite(t, c, "HELLO WORLD 5678") // 同长度不同内容

	ha, err := sampleHashOfFile(a, 16)
	if err != nil {
		t.Fatal(err)
	}
	hb, err := sampleHashOfFile(b, 16)
	if err != nil {
		t.Fatal(err)
	}
	hc, err := sampleHashOfFile(c, 16)
	if err != nil {
		t.Fatal(err)
	}
	if ha != hb {
		t.Errorf("相同内容抽样哈希不一致: %s vs %s", ha, hb)
	}
	if ha == hc {
		t.Errorf("不同内容抽样哈希相同(不应): %s", ha)
	}
	if _, err := sampleHashOfFile(filepath.Join(dir, "missing.bin"), 1); err == nil {
		t.Error("对不存在的文件应返回错误")
	}
}

func TestGroupDuplicatesBySizeAndContent(t *testing.T) {
	dir := t.TempDir()
	a1 := filepath.Join(dir, "a1.dat")
	a2 := filepath.Join(dir, "a2.dat")
	b := filepath.Join(dir, "b.dat")
	u := filepath.Join(dir, "unique.dat")
	mustWrite(t, a1, "hello world 1234") // 16 字节
	mustWrite(t, a2, "hello world 1234") // 与 a1 同大小同内容
	mustWrite(t, b, "HELLO WORLD 5678")  // 与 a1 同大小不同内容
	mustWrite(t, u, "xyz")               // 独一无二的大小

	files := []dupCandidate{
		{LibID: "lib1", VPath: "/lib1/a1.dat", Name: "a1.dat", Size: 16, Kind: "other", Abs: a1},
		{LibID: "lib1", VPath: "/lib1/a2.dat", Name: "a2.dat", Size: 16, Kind: "other", Abs: a2},
		{LibID: "lib1", VPath: "/lib1/b.dat", Name: "b.dat", Size: 16, Kind: "other", Abs: b},
		{LibID: "lib1", VPath: "/lib1/unique.dat", Name: "unique.dat", Size: 3, Kind: "other", Abs: u},
	}

	var lastDone, lastTotal int
	groups := groupDuplicates(files, func(done, total int) { lastDone, lastTotal = done, total })

	if len(groups) != 1 {
		t.Fatalf("应只有 1 个重复组,得到 %d: %#v", len(groups), groups)
	}
	g := groups[0]
	if g.Size != 16 {
		t.Errorf("组大小 = %d, want 16", g.Size)
	}
	if len(g.Files) != 2 {
		t.Fatalf("组内文件数 = %d, want 2", len(g.Files))
	}
	got := map[string]bool{}
	for _, f := range g.Files {
		got[f.Name] = true
	}
	if !got["a1.dat"] || !got["a2.dat"] {
		t.Errorf("重复组应包含 a1.dat 与 a2.dat,得到 %#v", g.Files)
	}
	if got["b.dat"] {
		t.Error("同大小不同内容的 b.dat 不应进入重复组")
	}
	if lastDone != lastTotal {
		t.Errorf("进度回调最终 done=%d total=%d,应相等", lastDone, lastTotal)
	}
}

// TestHandleStorageLargeFiltersAndPaging 校验大文件接口的 kind / minSizeMB / 排序 / 分页与聚合。
func TestHandleStorageLargeFiltersAndPaging(t *testing.T) {
	dataDir := t.TempDir()
	ix, err := OpenIndex(dataDir)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { ix.Close() })

	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind)
		VALUES (?,?,?,?,0,?,1,?)`
	rows := []struct {
		path, name, kind string
		size             int64
	}{
		{"/lib1/big-video.mp4", "big-video.mp4", "video", 200 << 20},
		{"/lib1/small-video.mp4", "small-video.mp4", "video", 100 << 20},
		{"/lib1/tiny-video.mp4", "tiny-video.mp4", "video", 1 << 20},
		{"/lib1/photo.jpg", "photo.jpg", "image", 300 << 20},
	}
	for _, r := range rows {
		if _, e := ix.db.Exec(ins, "lib1", r.path, DirVirtual(r.path), r.name, r.size, r.kind); e != nil {
			t.Fatal(e)
		}
	}

	s := &Server{index: ix}
	var resp struct {
		Items     []IndexHit `json:"items"`
		Count     int        `json:"count"`
		Total     int        `json:"total"`
		TotalSize int64      `json:"totalSize"`
		Limit     int        `json:"limit"`
		Offset    int        `json:"offset"`
	}
	call := func(query string) {
		t.Helper()
		rec := httptest.NewRecorder()
		s.handleStorageLarge(rec, httptest.NewRequest(http.MethodGet, "/api/storage/large?"+query, nil))
		if rec.Code != http.StatusOK {
			t.Fatalf("status=%d body=%s", rec.Code, rec.Body.String())
		}
		if e := json.Unmarshal(rec.Body.Bytes(), &resp); e != nil {
			t.Fatalf("响应解析失败: %v body=%s", e, rec.Body.String())
		}
	}

	// 只看 video 且 >= 10MB:命中 2 个,合计 300MB;升序分页每页 1 条。
	call("kind=video&minSizeMB=10&sort=size&order=asc&limit=1&offset=0")
	if resp.Total != 2 || resp.TotalSize != 300<<20 {
		t.Fatalf("聚合结果 total=%d totalSize=%d, want 2 / %d", resp.Total, resp.TotalSize, int64(300<<20))
	}
	if resp.Count != 1 || len(resp.Items) != 1 || resp.Items[0].Name != "small-video.mp4" {
		t.Fatalf("第一页应为 small-video.mp4,得到 %#v", resp.Items)
	}

	// 第二页:offset=1 应拿到 big-video.mp4。
	call("kind=video&minSizeMB=10&sort=size&order=asc&limit=1&offset=1")
	if resp.Offset != 1 || resp.Count != 1 || resp.Items[0].Name != "big-video.mp4" {
		t.Fatalf("第二页应为 big-video.mp4,得到 %#v", resp.Items)
	}
}

func TestDupRemovePathsDropsDeleted(t *testing.T) {
	st := newDupScanState()
	st.groups = []dupGroup{
		{Size: 10, Files: []dupFile{
			{Path: "/lib1/a/1.jpg"}, {Path: "/lib1/a/2.jpg"}, {Path: "/lib1/b/3.jpg"},
		}},
		{Size: 20, Files: []dupFile{
			{Path: "/lib1/c/1.jpg"}, {Path: "/lib1/c/2.jpg"},
		}},
	}
	st.removePaths([]string{"/lib1/a/2.jpg"})
	if len(st.groups) != 2 || st.wastedBytes != 30 || st.candidateFiles != 4 {
		t.Fatalf("删除单个文件后应保留两组: %#v wasted=%d files=%d", st.groups, st.wastedBytes, st.candidateFiles)
	}
	// 删除目录:其下所有文件都应从结果中剔除,不足两个文件的组一并移除。
	st.removePaths([]string{"/lib1/c"})
	if len(st.groups) != 1 || st.wastedBytes != 10 || st.candidateGroups != 1 {
		t.Fatalf("删除 /lib1/c 后应只剩一组: %#v wasted=%d", st.groups, st.wastedBytes)
	}
	// 再删一个只剩一个文件,该组失去「重复」意义。
	st.removePaths([]string{"/lib1/b/3.jpg"})
	if len(st.groups) != 0 || st.wastedBytes != 0 || st.candidateFiles != 0 {
		t.Fatalf("只剩一个文件时该组应消失: %#v", st.groups)
	}
}

func TestGroupDuplicatesSkipsUnreadable(t *testing.T) {
	dir := t.TempDir()
	a1 := filepath.Join(dir, "a1.dat")
	a2 := filepath.Join(dir, "a2.dat")
	mustWrite(t, a1, "abcdefghijklmnop")
	mustWrite(t, a2, "abcdefghijklmnop")
	files := []dupCandidate{
		{LibID: "lib1", VPath: "/lib1/a1.dat", Name: "a1.dat", Size: 16, Abs: a1},
		{LibID: "lib1", VPath: "/lib1/a2.dat", Name: "a2.dat", Size: 16, Abs: a2},
		{LibID: "lib1", VPath: "/lib1/missing.dat", Name: "missing.dat", Size: 16, Abs: filepath.Join(dir, "nope.dat")},
	}
	groups := groupDuplicates(files, nil)
	if len(groups) != 1 || len(groups[0].Files) != 2 {
		t.Fatalf("读失败的文件应被跳过,仍应得到 a1+a2 一组,得到 %#v", groups)
	}
}

// TestHandleStorageLargeOlderThan 校验「长期未访问」按修改时间过滤。
func TestHandleStorageLargeOlderThan(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { ix.Close() })

	now := time.Now().Unix()
	rows := []struct {
		path string
		mod  int64
	}{
		{"/lib1/old.mkv", now - 400*86400},
		{"/lib1/fresh.mkv", now - 10*86400},
	}
	for _, r := range rows {
		if _, err := ix.db.Exec(`INSERT INTO files
			(lib_id,path,parent,name,is_dir,size,mod_time,kind) VALUES (?,?,?,?,0,?,?,?)`,
			"lib1", r.path, "/lib1", filepath.Base(r.path), 10, r.mod, "video"); err != nil {
			t.Fatal(err)
		}
	}

	s := &Server{index: ix}
	call := func(query string) (total int, names []string) {
		t.Helper()
		rec := httptest.NewRecorder()
		s.handleStorageLarge(rec, httptest.NewRequest(http.MethodGet, "/api/storage/large?"+query, nil))
		if rec.Code != http.StatusOK {
			t.Fatalf("status=%d body=%s", rec.Code, rec.Body.String())
		}
		var resp struct {
			Items []IndexHit `json:"items"`
			Total int        `json:"total"`
		}
		if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
			t.Fatalf("解析失败: %v", err)
		}
		for _, it := range resp.Items {
			names = append(names, it.Name)
		}
		return resp.Total, names
	}

	total, names := call("olderThanDays=365&sort=time&order=asc")
	if total != 1 || len(names) != 1 || names[0] != "old.mkv" {
		t.Fatalf("olderThanDays=365 应只命中 old.mkv,得到 total=%d names=%v", total, names)
	}
	if total, _ := call("olderThanDays=0"); total != 2 {
		t.Fatalf("不带过滤应命中 2 个,得到 %d", total)
	}
}
