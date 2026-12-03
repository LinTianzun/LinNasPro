package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// 项目内对外暴露的时间字段一律为 Unix 秒(前端 fmtTime 按秒解释)。
// 早期 collections / favorites 曾误用 UnixMilli,读取时需归一,避免前端靠 1e11 猜测单位。
// 本文件锁定该约定。

func TestCollectionStoreMigratesMillisecondTimestamps(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "collections.json")
	ms := time.Now().UnixMilli()
	doc := map[string]any{
		"users": map[string]any{
			"id:u1": []map[string]any{{
				"id":        "c1",
				"name":      "旧数据",
				"createdAt": ms,
				"updatedAt": ms,
				"entries": []map[string]any{{
					"vpath":   "/lib1/a.mp4",
					"name":    "a.mp4",
					"isDir":   false,
					"addedAt": ms,
				}},
			}},
		},
	}
	raw, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, raw, 0o600); err != nil {
		t.Fatal(err)
	}

	cs := newCollectionStore(dir)
	got, ok := cs.get("id:u1", "c1")
	if !ok {
		t.Fatal("collection should be loaded")
	}
	want := ms / 1000
	if got.CreatedAt != want || got.UpdatedAt != want {
		t.Fatalf("createdAt/updatedAt = %d/%d, want %d", got.CreatedAt, got.UpdatedAt, want)
	}
	if len(got.Entries) != 1 || got.Entries[0].AddedAt != want {
		t.Fatalf("entry addedAt = %+v, want %d", got.Entries, want)
	}

	// 迁移结果应已回写磁盘,避免每次启动重复归一。
	saved, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	var back collectionDoc
	if err := json.Unmarshal(saved, &back); err != nil {
		t.Fatal(err)
	}
	if back.Users["id:u1"][0].CreatedAt != want {
		t.Fatalf("on-disk createdAt = %d, want %d", back.Users["id:u1"][0].CreatedAt, want)
	}
}

func TestFavoriteStoreMigratesMillisecondTimestamps(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "favorites.json")
	ms := time.Now().UnixMilli()
	doc := map[string]any{
		"users": map[string]any{
			"id:u1": []map[string]any{{
				"vpath":   "/lib1/a.mp4",
				"name":    "a.mp4",
				"isDir":   false,
				"addedAt": ms,
			}},
		},
	}
	raw, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, raw, 0o600); err != nil {
		t.Fatal(err)
	}

	fs := newFavoriteStore(dir)
	items := fs.list("id:u1")
	if len(items) != 1 {
		t.Fatalf("should have 1 favorite, got %d", len(items))
	}
	if want := ms / 1000; items[0].AddedAt != want {
		t.Fatalf("addedAt = %d, want %d", items[0].AddedAt, want)
	}
}

// 新写入的时间戳必须是秒级,不能再用毫秒。
func TestStoresWriteSecondTimestamps(t *testing.T) {
	dir := t.TempDir()
	now := time.Now().Unix()

	cs := newCollectionStore(dir)
	col, err := cs.create("id:u1", "新合集")
	if err != nil {
		t.Fatal(err)
	}
	if col.CreatedAt >= msThreshold || col.UpdatedAt >= msThreshold {
		t.Fatalf("collection timestamps should be seconds, got %d/%d", col.CreatedAt, col.UpdatedAt)
	}
	if d := col.CreatedAt - now; d < -2 || d > 2 {
		t.Fatalf("collection createdAt %d far from now %d", col.CreatedAt, now)
	}

	fs := newFavoriteStore(dir)
	items, err := fs.add("id:u1", favoriteItem{VPath: "/lib1/a.mp4", Name: "a.mp4"})
	if err != nil {
		t.Fatal(err)
	}
	if len(items) != 1 {
		t.Fatalf("should have 1 favorite, got %d", len(items))
	}
	if items[0].AddedAt >= msThreshold {
		t.Fatalf("favorite addedAt should be seconds, got %d", items[0].AddedAt)
	}
	if d := items[0].AddedAt - now; d < -2 || d > 2 {
		t.Fatalf("favorite addedAt %d far from now %d", items[0].AddedAt, now)
	}
}

// 秒级时间戳并列时,后创建的合集应排在前(不依赖毫秒精度)。
func TestCollectionListOrderWithinSameSecond(t *testing.T) {
	dir := t.TempDir()
	cs := newCollectionStore(dir)
	var ids []string
	for i := 0; i < 3; i++ {
		c, err := cs.create("id:u1", "合集"+string(rune('A'+i)))
		if err != nil {
			t.Fatal(err)
		}
		ids = append(ids, c.ID)
	}
	list := cs.list("id:u1")
	if len(list) != 3 {
		t.Fatalf("want 3, got %d", len(list))
	}
	for i, want := range []string{ids[2], ids[1], ids[0]} {
		if list[i].ID != want {
			t.Fatalf("index %d = %s, want %s (order %v)", i, list[i].ID, want, ids)
		}
	}
}
