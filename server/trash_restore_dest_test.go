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
