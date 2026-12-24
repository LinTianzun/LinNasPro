package main

import (
	"path/filepath"
	"testing"
)

func newTestFavFolderStore(t *testing.T) *favFolderStore {
	t.Helper()
	return newFavFolderStore(t.TempDir())
}

func TestFavFolderCreateRenameDelete(t *testing.T) {
	st := newTestFavFolderStore(t)
	f, err := st.create("alice", "  周末片单  ")
	if err != nil {
		t.Fatalf("create: %v", err)
	}
	if f.Name != "周末片单" || len(f.Entries) != 0 {
		t.Fatalf("unexpected folder: %+v", f)
	}
	if _, err := st.create("alice", "   "); err == nil {
		t.Fatal("空名称应失败")
	}
	got, err := st.rename("alice", f.ID, "片单 2026")
	if err != nil || got.Name != "片单 2026" {
		t.Fatalf("rename: %v %+v", err, got)
	}
	if _, err := st.rename("bob", f.ID, "别人的"); err == nil {
		t.Fatal("账号之间应隔离")
	}
	if err := st.remove("alice", f.ID); err != nil {
		t.Fatalf("remove: %v", err)
	}
	if list := st.list("alice"); len(list) != 0 {
		t.Fatalf("删除后应为空: %+v", list)
	}
}

func TestFavFolderCreateSameSecondUniqueID(t *testing.T) {
	st := newTestFavFolderStore(t)
	seen := map[string]bool{}
	for _, name := range []string{"单图", "三图", "四图"} {
		f, err := st.create("alice", name)
		if err != nil {
			t.Fatalf("create %s: %v", name, err)
		}
		if seen[f.ID] {
			t.Fatalf("同秒创建的收藏夹 ID 碰撞: %q", f.ID)
		}
		seen[f.ID] = true
	}
	list := st.list("alice")
	if len(list) != 3 {
		t.Fatalf("应有 3 个收藏夹: %+v", list)
	}
	// 向第二个收藏夹加条目不应落到第一个上。
	if _, err := st.addEntries("alice", list[1].ID, []favFolderEntry{{VPath: "/lib1/b.mp4", Name: "b.mp4"}}); err != nil {
		t.Fatalf("addEntries: %v", err)
	}
	list = st.list("alice")
	if len(list[0].Entries) != 0 || len(list[1].Entries) != 1 || len(list[2].Entries) != 0 {
		t.Fatalf("条目应只写入目标收藏夹: %+v", list)
	}
}

func TestFavFolderEntries(t *testing.T) {
	st := newTestFavFolderStore(t)
	f, _ := st.create("alice", "收藏夹")
	got, err := st.addEntries("alice", f.ID, []favFolderEntry{
		{VPath: "/lib1/a.mp4", Name: "a.mp4"},
		{VPath: "/lib1/a.mp4", Name: "a.mp4"},
		{VPath: "/lib2/b", Name: "b", IsDir: true},
	})
	if err != nil {
		t.Fatalf("addEntries: %v", err)
	}
	if len(got.Entries) != 2 {
		t.Fatalf("去重后应为 2 条: %+v", got.Entries)
	}
	if got.Entries[0].AddedAt == 0 {
		t.Fatal("AddedAt 应被填充")
	}
	got, err = st.removeEntries("alice", f.ID, []string{"/lib1/a.mp4"})
	if err != nil || len(got.Entries) != 1 || got.Entries[0].VPath != "/lib2/b" {
		t.Fatalf("removeEntries: %v %+v", err, got)
	}
	if paths, ok := st.entryVPaths("alice", f.ID); !ok || len(paths) != 1 {
		t.Fatalf("entryVPaths: %v %v", ok, paths)
	}
}

func TestFavFolderMoveEntries(t *testing.T) {
	st := newTestFavFolderStore(t)
	a, _ := st.create("alice", "当前收藏夹")
	b, _ := st.create("alice", "目标收藏夹")
	_, _ = st.addEntries("alice", a.ID, []favFolderEntry{
		{VPath: "/lib1/a.mp4", Name: "a.mp4"},
		{VPath: "/lib1/b.mp4", Name: "b.mp4"},
	})
	_, _ = st.addEntries("alice", b.ID, []favFolderEntry{{VPath: "/lib1/b.mp4", Name: "b.mp4"}})
	from, to, err := st.moveEntries("alice", a.ID, b.ID, []string{"/lib1/a.mp4", "/lib1/b.mp4"})
	if err != nil {
		t.Fatalf("moveEntries: %v", err)
	}
	if len(from.Entries) != 0 {
		t.Fatalf("源收藏夹应清空: %+v", from.Entries)
	}
	if len(to.Entries) != 2 {
		t.Fatalf("目标收藏夹应有 2 条(去重合并): %+v", to.Entries)
	}
	// 落盘后读回确认。
	again := newFavFolderStore(st.path[:len(st.path)-len(filepath.Base(st.path))])
	for _, f := range again.list("alice") {
		if f.ID == a.ID && len(f.Entries) != 0 {
			t.Fatalf("源收藏夹落盘后应无条目: %+v", f.Entries)
		}
		if f.ID == b.ID && len(f.Entries) != 2 {
			t.Fatalf("目标收藏夹落盘后应有 2 条: %+v", f.Entries)
		}
	}
	if _, _, err := st.moveEntries("alice", a.ID, a.ID, []string{"/lib1/a.mp4"}); err == nil {
		t.Fatal("移入自己应报错")
	}
	if _, _, err := st.moveEntries("alice", a.ID, b.ID, []string{"/lib1/a.mp4"}); err == nil {
		t.Fatal("已不在源收藏夹的条目应报错")
	}
}

func TestFavFolderPersistsAcrossReload(t *testing.T) {
	dir := t.TempDir()
	st := newFavFolderStore(dir)
	f, err := st.create("alice", "跨重启")
	if err != nil {
		t.Fatalf("create: %v", err)
	}
	if _, err := st.addEntries("alice", f.ID, []favFolderEntry{{VPath: "/lib1/x.txt", Name: "x.txt"}}); err != nil {
		t.Fatalf("add: %v", err)
	}
	again := newFavFolderStore(dir)
	list := again.list("alice")
	if len(list) != 1 || list[0].Name != "跨重启" || len(list[0].Entries) != 1 {
		t.Fatalf("落盘后读回失败: %+v", list)
	}
	if filepath.Base(again.path) != "favfolders.json" {
		t.Fatalf("落盘文件名不对: %s", again.path)
	}
}

func TestFavFolderCaps(t *testing.T) {
	st := newTestFavFolderStore(t)
	f, _ := st.create("alice", "上限")
	entries := make([]favFolderEntry, favFolderMaxEntries+10)
	for i := range entries {
		entries[i] = favFolderEntry{VPath: "/lib1/f" + itoaMini(i), Name: "f"}
	}
	got, err := st.addEntries("alice", f.ID, entries)
	if err != nil {
		t.Fatalf("addEntries: %v", err)
	}
	if len(got.Entries) > favFolderMaxEntries {
		t.Fatalf("条目数超过上限: %d", len(got.Entries))
	}
}

// itoaMini 避免为一个测试引入 strconv 依赖,也避免包内已有 itoa 冲突。
func itoaMini(n int) string {
	if n == 0 {
		return "0"
	}
	buf := [12]byte{}
	i := len(buf)
	for n > 0 {
		i--
		buf[i] = byte('0' + n%10)
		n /= 10
	}
	return string(buf[i:])
}
