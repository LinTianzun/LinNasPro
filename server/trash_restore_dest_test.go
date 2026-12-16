package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

func TestTrashRestoreToChosenDir(t *testing.T) {
	s := newMaintTestServer(t)
	lib := s.cfg.LibraryByID("lib1")
	seedTrashItem(t, s, *lib, "r1", "报告.txt", 0)

	archive := filepath.Join(lib.Path, "归档")
	if err := os.MkdirAll(archive, 0o755); err != nil {
		t.Fatal(err)
	}
	body, _ := json.Marshal(map[string]string{"id": "r1", "lib": "lib1", "dest": "/lib1/归档"})
	rec := httptest.NewRecorder()
	s.handleTrashRestore(rec, httptest.NewRequest(http.MethodPost, "/api/trash/restore", bytes.NewReader(body)))
	if rec.Code != http.StatusOK {
		t.Fatalf("恢复到指定目录失败: %d %s", rec.Code, rec.Body.String())
	}
	if _, err := os.Stat(filepath.Join(archive, "报告.txt")); err != nil {
		t.Fatalf("文件没到目标目录: %v", err)
	}
}

func TestTrashRestoreRejectsForeignLib(t *testing.T) {
	s := newMaintTestServer(t)
	lib := s.cfg.LibraryByID("lib1")
	seedTrashItem(t, s, *lib, "r1", "报告.txt", 0)
	body, _ := json.Marshal(map[string]string{"id": "r1", "lib": "lib1", "dest": "/lib2/归档"})
	rec := httptest.NewRecorder()
	s.handleTrashRestore(rec, httptest.NewRequest(http.MethodPost, "/api/trash/restore", bytes.NewReader(body)))
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("跨库恢复应被拒绝: %d %s", rec.Code, rec.Body.String())
	}
}

// TestTrashRestoreRejectsOutsideOrigPath 回归:回收站 meta 的 OrigPath 被改到库外时,
// 默认(不传 dest)的恢复也必须 400,不能把文件搬出库根。
func TestTrashRestoreRejectsOutsideOrigPath(t *testing.T) {
	s := newMaintTestServer(t)
	lib := s.cfg.LibraryByID("lib1")
	seedTrashItem(t, s, *lib, "r1", "报告.txt", 0)
	metaPath := trashMetaPath(trashDirForLib(*lib), "r1")
	raw, err := os.ReadFile(metaPath)
	if err != nil {
		t.Fatal(err)
	}
	var it trashItem
	if err := json.Unmarshal(raw, &it); err != nil {
		t.Fatal(err)
	}
	outside := filepath.Join(filepath.Dir(lib.Path), "escape.txt")
	it.OrigPath = outside
	raw, _ = json.Marshal(it)
	if err := os.WriteFile(metaPath, raw, 0o644); err != nil {
		t.Fatal(err)
	}
	body, _ := json.Marshal(map[string]string{"id": "r1", "lib": "lib1"})
	rec := httptest.NewRecorder()
	s.handleTrashRestore(rec, httptest.NewRequest(http.MethodPost, "/api/trash/restore", bytes.NewReader(body)))
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("库外原始位置恢复应被拒绝: %d %s", rec.Code, rec.Body.String())
	}
	if _, err := os.Stat(outside); err == nil {
		t.Fatalf("越界文件不应被写出: %s", outside)
	}
}

// TestTrashRestoreOriginalPathStillWorks 正常的 OrigPath 默认恢复不受新校验影响。
func TestTrashRestoreOriginalPathStillWorks(t *testing.T) {
	s := newMaintTestServer(t)
	lib := s.cfg.LibraryByID("lib1")
	seedTrashItem(t, s, *lib, "r1", "报告.txt", 0)
	body, _ := json.Marshal(map[string]string{"id": "r1", "lib": "lib1"})
	rec := httptest.NewRecorder()
	s.handleTrashRestore(rec, httptest.NewRequest(http.MethodPost, "/api/trash/restore", bytes.NewReader(body)))
	if rec.Code != http.StatusOK {
		t.Fatalf("默认恢复失败: %d %s", rec.Code, rec.Body.String())
	}
	if _, err := os.Stat(filepath.Join(lib.Path, "报告.txt")); err != nil {
		t.Fatalf("文件没回原位置: %v", err)
	}
}
