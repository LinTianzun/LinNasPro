package main

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"testing"
)

// seedTrashSized 在回收站里放 n 个文件条目,每个 size 字节,
// TrashedAt 依次递增(base, base+1, ...),用于验证「最旧优先」淘汰。
func seedTrashSized(tb testing.TB, sizes []int64) (*Server, string) {
	tb.Helper()
	dir := tb.TempDir()
	libDir := filepath.Join(dir, "lib")
	td := filepath.Join(libDir, ".linNasTrash")
	if err := os.MkdirAll(filepath.Join(td, ".meta"), 0o755); err != nil {
		tb.Fatalf("mkdir: %v", err)
	}
	const base = int64(1_700_000_000)
	for i, size := range sizes {
		id := fmt.Sprintf("id%04d", i)
		name := fmt.Sprintf("f%04d.bin", i)
		abs := filepath.Join(td, id+"__"+name)
		if err := os.WriteFile(abs, make([]byte, size), 0o600); err != nil {
			tb.Fatalf("write entry: %v", err)
		}
		raw, err := json.Marshal(trashItem{
			ID: id, Name: name, OrigPath: "/lib1/" + name,
			LibID: "lib1", Size: size, TrashedAt: base + int64(i),
		})
		if err != nil {
			tb.Fatalf("marshal meta: %v", err)
		}
		if err := os.WriteFile(trashMetaPath(td, id), raw, 0o644); err != nil {
			tb.Fatalf("write meta: %v", err)
		}
	}
	s := &Server{cfg: &Config{
		DataDir:   dir,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir}},
	}}
	return s, td
}

// 超出上限时按「最旧优先」淘汰,且**最新一项永远保留**。
func TestCleanTrashBySizeEvictsOldest(t *testing.T) {
	// 4 项 × 1000 字节 = 4000;上限 2500 → 需淘汰 2 项(最旧两条)。
	s, td := seedTrashSized(t, []int64{1000, 1000, 1000, 1000})

	removed, freed := s.cleanTrashBySize(2500)
	if removed != 2 || freed != 2000 {
		t.Fatalf("应淘汰 2 项 / 释放 2000 字节,got %d / %d", removed, freed)
	}
	if _, err := os.Stat(filepath.Join(td, "id0000__f0000.bin")); !os.IsNotExist(err) {
		t.Fatal("最旧的一项应被淘汰")
	}
	if _, err := os.Stat(filepath.Join(td, "id0001__f0001.bin")); !os.IsNotExist(err) {
		t.Fatal("第二旧的一项应被淘汰")
	}
	for _, keep := range []string{"id0002__f0002.bin", "id0003__f0003.bin"} {
		if _, err := os.Stat(filepath.Join(td, keep)); err != nil {
			t.Fatalf("较新的一项 %s 应保留: %v", keep, err)
		}
	}
	// 总占用降到 2000,已在上限内。
	if got := pathSize(td); got > 2500 {
		t.Fatalf("淘汰后仍超上限: %d", got)
	}
}

// 未超上限时不做任何事。
func TestCleanTrashBySizeNoopUnderLimit(t *testing.T) {
	s, _ := seedTrashSized(t, []int64{100, 100})
	if removed, freed := s.cleanTrashBySize(10 * 1024 * 1024); removed != 0 || freed != 0 {
		t.Fatalf("未超上限不应淘汰,got %d / %d", removed, freed)
	}
}

// 上限为 0 表示不限制,直接跳过(不遍历、不删除)。
func TestCleanTrashBySizeDisabled(t *testing.T) {
	s, td := seedTrashSized(t, []int64{10_000_000})
	if removed, _ := s.cleanTrashBySize(0); removed != 0 {
		t.Fatalf("上限 0 表示不限制,不应淘汰,got %d", removed)
	}
	if _, err := os.Stat(filepath.Join(td, "id0000__f0000.bin")); err != nil {
		t.Fatal("关闭上限时文件应保留")
	}
}

// 只有一项且它本身超过上限:保留它,不能为了凑数字把用户刚删的东西吃掉。
func TestCleanTrashBySizeKeepsNewestEvenIfOversized(t *testing.T) {
	s, td := seedTrashSized(t, []int64{5000})
	if removed, _ := s.cleanTrashBySize(1000); removed != 0 {
		t.Fatalf("唯一(最新)一项应始终保留,got removed=%d", removed)
	}
	if _, err := os.Stat(filepath.Join(td, "id0000__f0000.bin")); err != nil {
		t.Fatal("唯一一项不应被删除")
	}
}

// 最新一项本身就超上限时,旧条目仍要被淘汰(不能因为凑不齐数字就一条不删),
// 只是超限状态要留痕(调用侧/函数内打日志)。
func TestCleanTrashBySizeEvictsOldEvenWhenNewestOversized(t *testing.T) {
	// 3000 + 100 + 100 = 3200;上限 1000 → 最新一项(3000)自身就超上限,
	// 但两条旧条目(共 200)仍应被淘汰,最新一项保留。
	s, td := seedTrashSized(t, []int64{100, 100, 3000})

	removed, freed := s.cleanTrashBySize(1000)
	if removed != 2 || freed != 200 {
		t.Fatalf("旧条目应被淘汰 2 项 / 释放 200 字节,got %d / %d", removed, freed)
	}
	for _, keep := range []string{"id0002__f0002.bin"} {
		if _, err := os.Stat(filepath.Join(td, keep)); err != nil {
			t.Fatalf("最新一项 %s 应保留: %v", keep, err)
		}
	}
	// 淘汰后仍超限(3000 > 1000)是预期:最新一项保留,日志留痕。
	info, err := os.Stat(filepath.Join(td, "id0002__f0002.bin"))
	if err != nil {
		t.Fatalf("最新一项应保留: %v", err)
	}
	if info.Size() != 3000 {
		t.Fatalf("期望最新一项为 3000 字节,got %d", info.Size())
	}
}

// 目录条目要按递归大小计入,否则删一个大目录不会触发淘汰。
func TestCleanTrashBySizeCountsDirectorySize(t *testing.T) {
	dir := t.TempDir()
	libDir := filepath.Join(dir, "lib")
	td := filepath.Join(libDir, ".linNasTrash")
	if err := os.MkdirAll(filepath.Join(td, ".meta"), 0o755); err != nil {
		t.Fatalf("mkdir: %v", err)
	}
	// 一个「大目录」条目(内含 3000 字节),一个「小文件」条目(100 字节,更新)。
	bigDir := filepath.Join(td, "id0000__big")
	if err := os.MkdirAll(filepath.Join(bigDir, "sub"), 0o755); err != nil {
		t.Fatalf("mkdir big: %v", err)
	}
	if err := os.WriteFile(filepath.Join(bigDir, "sub", "a.bin"), make([]byte, 3000), 0o600); err != nil {
		t.Fatalf("write a: %v", err)
	}
	small := filepath.Join(td, "id0001__small.bin")
	if err := os.WriteFile(small, make([]byte, 100), 0o600); err != nil {
		t.Fatalf("write small: %v", err)
	}
	metas := []trashItem{
		{ID: "id0000", Name: "big", OrigPath: "/lib1/big", LibID: "lib1", IsDir: true, TrashedAt: 1_700_000_000},
		{ID: "id0001", Name: "small.bin", OrigPath: "/lib1/small.bin", LibID: "lib1", Size: 100, TrashedAt: 1_700_000_100},
	}
	for _, it := range metas {
		raw, _ := json.Marshal(it)
		if err := os.WriteFile(trashMetaPath(td, it.ID), raw, 0o644); err != nil {
			t.Fatalf("write meta: %v", err)
		}
	}
	s := &Server{cfg: &Config{DataDir: dir, Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir}}}}

	if got := pathSize(bigDir); got != 3000 {
		t.Fatalf("pathSize 应统计到 3000,got %d", got)
	}
	// 总 3100,上限 500 → 淘汰最旧的目录条目(最新一项 small 保留)。
	removed, freed := s.cleanTrashBySize(500)
	if removed != 1 || freed != 3000 {
		t.Fatalf("应淘汰大目录(3000),got removed=%d freed=%d", removed, freed)
	}
	if _, err := os.Stat(bigDir); !os.IsNotExist(err) {
		t.Fatal("大目录条目应被淘汰")
	}
	if _, err := os.Stat(small); err != nil {
		t.Fatal("最新一项应保留")
	}
}
