package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// findTrashItem 必须和 listTrash 定位到同一个条目、同一个真实文件路径,
// 否则缩略图/恢复/彻底删除会对外表现不一致(第四轮审查 GO-P-09)。
func TestFindTrashItemMatchesListTrash(t *testing.T) {
	const n = 40
	s, _ := seedTrash(t, n)
	lib := s.cfg.LibraryByID("lib1")
	if lib == nil {
		t.Fatal("测试库未构造成功")
	}

	items := s.listTrash("")
	if len(items) != n {
		t.Fatalf("listTrash 返回 %d 条, want %d", len(items), n)
	}
	for _, want := range items {
		got, src, ok := s.findTrashItem(lib, want.ID)
		if !ok {
			t.Fatalf("id=%s 应能被找到(meta 存在性=%v)", want.ID, want.Name != "")
		}
		if got.ID != want.ID || got.Name != want.Name || got.LibID != "lib1" {
			t.Fatalf("id=%s 定位结果不一致: got=%+v want=%+v", want.ID, got, want)
		}
		if got.IsDir != want.IsDir {
			t.Fatalf("id=%s IsDir=%v, want %v", want.ID, got.IsDir, want.IsDir)
		}
		if !want.IsDir && got.Size != want.Size {
			t.Fatalf("id=%s Size=%d, want %d", want.ID, got.Size, want.Size)
		}
		st, err := os.Stat(src)
		if err != nil {
			t.Fatalf("id=%s 返回的路径不可用 %q: %v", want.ID, src, err)
		}
		if st.IsDir() != want.IsDir {
			t.Fatalf("id=%s 路径类型与条目不一致", want.ID)
		}
	}
}

// meta 缺失时要能退化为目录项前缀匹配(seedTrash 里 i%5==0 的条目没有 meta)。
func TestFindTrashItemFallsBackWithoutMeta(t *testing.T) {
	s, td := seedTrash(t, 12)
	lib := s.cfg.LibraryByID("lib1")

	// id0005 由 seedTrash 跳过写 meta。
	if _, err := os.Stat(trashMetaPath(td, "id0005")); !os.IsNotExist(err) {
		t.Fatalf("前置条件错误:id0005 不应有 meta(err=%v)", err)
	}
	it, src, ok := s.findTrashItem(lib, "id0005")
	if !ok {
		t.Fatal("meta 缺失的条目应能通过目录项找到")
	}
	if it.Name != "f0005.bin" {
		t.Fatalf("回退得到 Name=%q, want f0005.bin", it.Name)
	}
	if _, err := os.Stat(src); err != nil {
		t.Fatalf("回退路径不可用: %v", err)
	}
}

func TestFindTrashItemUnknown(t *testing.T) {
	s, _ := seedTrash(t, 5)
	lib := s.cfg.LibraryByID("lib1")
	if _, _, ok := s.findTrashItem(lib, "nope"); ok {
		t.Fatal("不存在的 id 不应被找到")
	}
	if _, _, ok := s.findTrashItem(lib, ""); ok {
		t.Fatal("空 id 不应被找到")
	}
	if _, _, ok := s.findTrashItem(nil, "id0001"); ok {
		t.Fatal("lib 为 nil 时不应被找到")
	}
}

// 基准:500 条回收站里按 id 取一条。
func BenchmarkFindTrashItem(b *testing.B) {
	s, _ := seedTrash(b, 500)
	lib := s.cfg.LibraryByID("lib1")
	items := s.listTrash("")
	// 取最后一个:两种实现都要「走到底」,避免只测到最前面的条目。
	target := items[len(items)-1].ID
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if _, _, ok := s.findTrashItem(lib, target); !ok {
			b.Fatalf("未找到 %s", target)
		}
	}
}

// 基准:优化前的实现(listTrash 全量 + 线性查找),仅用于对比。
func BenchmarkListTrashThenScan(b *testing.B) {
	s, _ := seedTrash(b, 500)
	lib := s.cfg.LibraryByID("lib1")
	items := s.listTrash("")
	target := items[len(items)-1].ID
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		found := false
		for _, it := range s.listTrash(lib.ID) {
			if it.ID == target {
				found = true
				break
			}
		}
		if !found {
			b.Fatalf("未找到 %s", target)
		}
	}
}

// 清空回收站原先在库循环里各自调用 listTrash(lib.ID),随库数平方增长;
// 这里用多库场景走真实 handler,确保一次清空能清掉全部库的条目。
func TestTrashEmptyAcrossLibraries(t *testing.T) {
	dir := t.TempDir()
	const libN, perLib = 3, 3
	libs := make([]Library, 0, libN)
	for i := 0; i < libN; i++ {
		libDir := filepath.Join(dir, fmt.Sprintf("lib%d", i))
		td := filepath.Join(libDir, ".linNasTrash")
		if err := os.MkdirAll(filepath.Join(td, ".meta"), 0o755); err != nil {
			t.Fatalf("mkdir: %v", err)
		}
		libID := fmt.Sprintf("lib%d", i)
		for j := 0; j < perLib; j++ {
			id := fmt.Sprintf("l%did%d", i, j)
			name := "a.bin"
			if err := os.WriteFile(filepath.Join(td, id+"__"+name), []byte("x"), 0o600); err != nil {
				t.Fatalf("write entry: %v", err)
			}
			raw, err := json.Marshal(trashItem{ID: id, Name: name, OrigPath: "/" + libID + "/" + name, LibID: libID})
			if err != nil {
				t.Fatalf("marshal meta: %v", err)
			}
			if err := os.WriteFile(trashMetaPath(td, id), raw, 0o644); err != nil {
				t.Fatalf("write meta: %v", err)
			}
		}
		libs = append(libs, Library{ID: libID, Name: "l", Path: libDir})
	}
	s := &Server{cfg: &Config{DataDir: dir, Libraries: libs}}
	if got := len(s.listTrash("")); got != libN*perLib {
		t.Fatalf("前置条件:应枚举到 %d 条,实际 %d", libN*perLib, got)
	}

	rec := httptest.NewRecorder()
	s.handleTrashEmpty(rec, httptest.NewRequest(http.MethodPost, "/api/trash/empty", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("清空返回 %d, body=%s", rec.Code, rec.Body.String())
	}
	var resp struct {
		Count int `json:"count"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("解析响应: %v", err)
	}
	if resp.Count != libN*perLib {
		t.Fatalf("清理计数 = %d, want %d", resp.Count, libN*perLib)
	}
	if got := len(s.listTrash("")); got != 0 {
		t.Fatalf("清空后仍剩 %d 条", got)
	}
	// 指定 lib 时只清该库。
	for i := 0; i < libN; i++ {
		libDir := filepath.Join(dir, fmt.Sprintf("lib%d", i))
		td := filepath.Join(libDir, ".linNasTrash")
		if err := os.MkdirAll(filepath.Join(td, ".meta"), 0o755); err != nil {
			t.Fatalf("mkdir: %v", err)
		}
		id := fmt.Sprintf("only%d", i)
		if err := os.WriteFile(filepath.Join(td, id+"__b.bin"), []byte("x"), 0o600); err != nil {
			t.Fatalf("write entry: %v", err)
		}
	}
	body := strings.NewReader(`{"lib":"lib1"}`)
	rec = httptest.NewRecorder()
	s.handleTrashEmpty(rec, httptest.NewRequest(http.MethodPost, "/api/trash/empty", body))
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("解析响应: %v", err)
	}
	if resp.Count != 1 {
		t.Fatalf("按库清空计数 = %d, want 1", resp.Count)
	}
	if got := len(s.listTrash("")); got != libN-1 {
		t.Fatalf("按库清空后应剩 %d 条,实际 %d", libN-1, got)
	}
}
