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

func TestCleanupIdleDropsStaleSessionsAndParts(t *testing.T) {
	dir := t.TempDir()
	us := newUploadSessionStore()

	old := &uploadSession{
		ID:        "old",
		DestAbs:   filepath.Join(dir, "old.bin"),
		StartedAt: time.Now().Add(-25 * time.Hour).Unix(),
	}
	fresh := &uploadSession{
		ID:        "fresh",
		DestAbs:   filepath.Join(dir, "fresh.bin"),
		StartedAt: time.Now().Unix(),
	}
	us.sessions[old.ID] = old
	us.sessions[fresh.ID] = fresh
	for _, s := range []*uploadSession{old, fresh} {
		if err := os.WriteFile(s.DestAbs+".part", []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}

	if n := us.cleanupIdle(time.Now().Add(-24 * time.Hour)); n != 1 {
		t.Fatalf("cleanupIdle removed %d sessions, want 1", n)
	}
	if _, ok := us.get(old.ID); ok {
		t.Error("stale session was not removed")
	}
	if _, ok := us.get(fresh.ID); !ok {
		t.Error("fresh session was removed")
	}
	if fileExists(filepath.Join(dir, "old.bin.part")) {
		t.Error("stale .part file was not removed")
	}
	if _, err := os.Stat(filepath.Join(dir, "fresh.bin.part")); err != nil {
		t.Errorf("fresh .part file should be kept: %v", err)
	}
}

func TestCleanOrphanPartsOnlyRemovesOldFiles(t *testing.T) {
	root := t.TempDir()
	libDir := filepath.Join(root, "library")
	sub := filepath.Join(libDir, "sub")
	if err := os.MkdirAll(sub, 0o755); err != nil {
		t.Fatal(err)
	}
	oldPart := filepath.Join(sub, "old.bin.part")
	newPart := filepath.Join(libDir, "new.bin.part")
	normal := filepath.Join(libDir, "keep.bin")
	for _, p := range []string{oldPart, newPart, normal} {
		if err := os.WriteFile(p, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	oldTime := time.Now().Add(-8 * 24 * time.Hour)
	if err := os.Chtimes(oldPart, oldTime, oldTime); err != nil {
		t.Fatal(err)
	}

	s := &Server{cfg: &Config{DataDir: root, Libraries: []Library{{ID: "lib1", Path: libDir, Enabled: true}}}}
	if n := s.cleanOrphanParts(7 * 24 * time.Hour); n != 1 {
		t.Fatalf("cleanOrphanParts removed %d files, want 1", n)
	}
	if fileExists(oldPart) {
		t.Error("old orphan .part should be removed")
	}
	if !fileExists(newPart) {
		t.Error("recent .part should be kept")
	}
	if !fileExists(normal) {
		t.Error("non-.part file should be kept")
	}
}

func TestCheckpointIndex(t *testing.T) {
	s := &Server{}
	if err := s.checkpointIndex(); err != nil {
		t.Fatalf("checkpointIndex without index = %v, want nil", err)
	}

	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })
	s.index = ix
	if err := s.checkpointIndex(); err != nil {
		t.Fatalf("checkpointIndex = %v, want nil", err)
	}
}

func TestHealthChecksIncludeDetails(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}}

	rec := httptest.NewRecorder()
	s.handleHealth(rec, httptest.NewRequest(http.MethodGet, "/api/health", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200", rec.Code)
	}
	var resp struct {
		OK      bool            `json:"ok"`
		Version string          `json:"version"`
		Name    string          `json:"name"`
		Checks  map[string]bool `json:"checks"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode health response: %v", err)
	}
	if !resp.OK || resp.Version != Version || resp.Name == "" {
		t.Fatalf("basic health fields = %+v", resp)
	}
	for _, key := range []string{"index", "ffmpeg", "content", "io"} {
		if _, ok := resp.Checks[key]; !ok {
			t.Errorf("checks missing %q", key)
		}
	}
	// 未打开索引时 index/content 为 false,但 io 应为 true。
	if resp.Checks["index"] || resp.Checks["content"] {
		t.Errorf("index/content should be false without index: %+v", resp.Checks)
	}
	if !resp.Checks["io"] {
		t.Errorf("io check should succeed in a temp dir: %+v", resp.Checks)
	}

	// 打开索引后 index/content 变为 true。
	ix, err := OpenIndex(dir)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })
	s.index = ix
	rec = httptest.NewRecorder()
	s.handleHealth(rec, httptest.NewRequest(http.MethodGet, "/api/health", nil))
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatal(err)
	}
	if !resp.Checks["index"] || !resp.Checks["content"] {
		t.Errorf("index/content should be true with an open index: %+v", resp.Checks)
	}
}
