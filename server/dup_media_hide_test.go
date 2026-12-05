package main

import (
	"os"
	"path/filepath"
	"testing"
)

// 「仅媒体库隐藏」(MediaHide)不是「从磁盘消失」:这些文件仍然要参与重复文件扫描,
// 否则用户明明有两个一模一样的文件,扫描却报「没有重复」。
func TestDupScanIncludesMediaHiddenFiles(t *testing.T) {
	dataDir := t.TempDir()
	root := filepath.Join(dataDir, "libroot")
	if err := os.MkdirAll(filepath.Join(root, "私密"), 0o755); err != nil {
		t.Fatal(err)
	}
	body := "same-content-0123456789"
	files := []string{
		filepath.Join(root, "a.jpg"),
		filepath.Join(root, "b.jpg"),
		filepath.Join(root, "私密", "c.jpg"),
	}
	for _, p := range files {
		if err := os.WriteFile(p, []byte(body), 0o644); err != nil {
			t.Fatal(err)
		}
	}

	ix, err := OpenIndex(dataDir)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })

	cfg := &Config{DataDir: dataDir, Libraries: []Library{{
		ID: "lib1", Name: "磁盘", Enabled: true, Path: root,
		MediaHide: []string{"私密"},
	}}}
	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind)
		VALUES (?,?,?,?,0,?,1,?)`
	for _, p := range files {
		rel, _ := filepath.Rel(root, p)
		vpath := "/lib1/" + filepath.ToSlash(rel)
		if _, e := ix.db.Exec(ins, "lib1", vpath, DirVirtual(vpath), filepath.Base(p), int64(len(body)), "image"); e != nil {
			t.Fatal(e)
		}
	}

	s := &Server{cfg: cfg, index: ix, dup: newDupScanState()}
	// 同步跑一次全量扫描(不走后台 goroutine,便于断言)。
	s.runDupScan("", 0, nil, "")

	var groups int
	var seen = map[string]bool{}
	for _, g := range s.dup.groups {
		groups++
		for _, f := range g.Files {
			seen[f.Path] = true
		}
	}
	if groups != 1 {
		t.Fatalf("三个同内容文件应合成 1 组,得到 %d 组: %#v", groups, s.dup.groups)
	}
	for _, p := range []string{"/lib1/a.jpg", "/lib1/b.jpg", "/lib1/私密/c.jpg"} {
		if !seen[p] {
			t.Fatalf("媒体库隐藏的文件 %s 必须参与重复扫描,实际结果: %#v", p, s.dup.groups)
		}
	}
}

// 「仅媒体库隐藏」只影响媒体库:收藏与合集里仍然能看到、能播。
func TestFavoritesAndCollectionsKeepMediaHidden(t *testing.T) {
	dataDir := t.TempDir()
	root := filepath.Join(dataDir, "libroot")
	if err := os.MkdirAll(filepath.Join(root, "私密"), 0o755); err != nil {
		t.Fatal(err)
	}
	p := filepath.Join(root, "私密", "c.mp4")
	if err := os.WriteFile(p, []byte("video"), 0o644); err != nil {
		t.Fatal(err)
	}
	cfg := &Config{DataDir: dataDir, Libraries: []Library{{
		ID: "lib1", Name: "磁盘", Enabled: true, Path: root,
		MediaHide: []string{"私密"},
	}}}
	s := &Server{cfg: cfg, favorites: newFavoriteStore(dataDir), collections: newCollectionStore(dataDir), index: nil}

	// 收藏里保留(收藏是用户主动挑出来的,不应被隐藏规则吞掉)。
	if _, err := s.favorites.add("u1", favoriteItem{VPath: "/lib1/私密/c.mp4", Name: "c.mp4"}); err != nil {
		t.Fatal(err)
	}
	items := s.favorites.list("u1")
	if len(items) != 1 || items[0].VPath != "/lib1/私密/c.mp4" {
		t.Fatalf("收藏应保留媒体库隐藏的文件: %#v", items)
	}

	// 合集条目解析同样绕过 MediaHide(返回的 vpath 列表包含该文件)。
	coll, err := s.collections.create("u1", "我的合集")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.collections.addEntries("u1", coll.ID, []collectionEntry{{VPath: "/lib1/私密/c.mp4", Name: "c.mp4"}}); err != nil {
		t.Fatal(err)
	}
	if paths, _ := s.collections.entryVPaths("u1", coll.ID); len(paths) != 1 || paths[0] != "/lib1/私密/c.mp4" {
		t.Fatalf("合集应保留媒体库隐藏的文件: %#v", paths)
	}
}
