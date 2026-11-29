package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"testing"
)

// seedSearchIndexRow 插入一行索引(目录或文件),用于搜索模式测试。
func seedSearchIndexRow(t *testing.T, ix *Index, libID, vpath, name string, isDir bool, kind string) {
	t.Helper()
	dir := 0
	if isDir {
		dir = 1
	}
	if _, err := ix.db.Exec(`INSERT INTO files
		(lib_id,path,parent,name,is_dir,size,mod_time,kind) VALUES (?,?,?,?,?,?,?,?)`,
		libID, vpath, DirVirtual(vpath), name, dir, 0, 1, kind); err != nil {
		t.Fatal(err)
	}
}

// TestSearchDirModes 覆盖 /api/search?type=file|dir|all 的结果、
// all 的目录优先排序,以及保险箱路径与索引残留路径的排除。
func TestSearchDirModes(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()

	root := t.TempDir()
	libDir := filepath.Join(root, "library")
	if err := os.MkdirAll(filepath.Join(libDir, "报告资料"), 0o755); err != nil {
		t.Fatal(err)
	}
	// 保险箱目录(默认位于第一个可写库的 .linNasVault 下)
	if err := os.MkdirAll(filepath.Join(libDir, ".linNasVault", "报告保险箱"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(libDir, "报告.txt"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(libDir, "报告资料", "报告2.txt"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}

	cfg := &Config{
		DataDir:   root,
		Libraries: []Library{{ID: "lib1", Name: "test", Path: libDir, Enabled: true}},
	}
	s := &Server{cfg: cfg, index: ix}

	seedSearchIndexRow(t, ix, "lib1", "/lib1/报告资料", "报告资料", true, "dir")
	seedSearchIndexRow(t, ix, "lib1", "/lib1/报告.txt", "报告.txt", false, "other")
	seedSearchIndexRow(t, ix, "lib1", "/lib1/报告资料/报告2.txt", "报告2.txt", false, "other")
	// 索引残留:磁盘上已不存在
	seedSearchIndexRow(t, ix, "lib1", "/lib1/已删除报告目录", "已删除报告目录", true, "dir")
	seedSearchIndexRow(t, ix, "lib1", "/lib1/已删除报告.txt", "已删除报告.txt", false, "other")
	// 保险箱内目录必须被排除
	seedSearchIndexRow(t, ix, "lib1", "/lib1/.linNasVault/报告保险箱", "报告保险箱", true, "dir")

	call := func(target string) []IndexHit {
		t.Helper()
		rec := httptest.NewRecorder()
		s.handleSearch(rec, httptest.NewRequest(http.MethodGet, target, nil))
		if rec.Code != http.StatusOK {
			t.Fatalf("%s 返回 %d: %s", target, rec.Code, rec.Body.String())
		}
		var hits []IndexHit
		if err := json.Unmarshal(rec.Body.Bytes(), &hits); err != nil {
			t.Fatalf("%s 响应不是合法 JSON: %v", target, err)
		}
		return hits
	}
	q := url.QueryEscape("报告")

	// file(默认):只返回文件,残留与保险箱都被排除。
	for _, target := range []string{
		"/api/search?q=" + q + "&type=file",
		"/api/search?q=" + q, // 缺省 type 等价 file
	} {
		hits := call(target)
		if len(hits) != 2 {
			t.Fatalf("%s 应返回 2 个文件,得到 %#v", target, hits)
		}
		for _, h := range hits {
			if h.Kind == "dir" {
				t.Fatalf("%s 不应返回目录: %#v", target, h)
			}
		}
	}

	// dir:只返回真实存在的目录,残留目录与保险箱目录都被排除。
	dirHits := call("/api/search?q=" + q + "&type=dir")
	if len(dirHits) != 1 || dirHits[0].Name != "报告资料" || dirHits[0].Kind != "dir" {
		t.Fatalf("dir 应只返回 报告资料,得到 %#v", dirHits)
	}

	// all:文件 + 目录,目录优先。
	allHits := call("/api/search?q=" + q + "&type=all")
	if len(allHits) != 3 {
		t.Fatalf("all 应返回 3 条(1 目录 + 2 文件),得到 %#v", allHits)
	}
	if allHits[0].Kind != "dir" || allHits[0].Name != "报告资料" {
		t.Fatalf("all 结果应目录优先,得到 %#v", allHits)
	}
	seenDir := 0
	for _, h := range allHits {
		if h.Kind == "dir" {
			seenDir++
		}
		if h.Name == "已删除报告目录" || h.Name == "已删除报告.txt" || h.Name == "报告保险箱" {
			t.Fatalf("all 不应包含残留/保险箱条目: %#v", h)
		}
	}
	if seenDir != 1 {
		t.Fatalf("all 应只包含 1 个目录,得到 %d: %#v", seenDir, allHits)
	}
}
