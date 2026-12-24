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

type vaultFlatResp struct {
	Items  []vaultEntry    `json:"items"`
	Total  int             `json:"total"`
	Offset int             `json:"offset"`
	Limit  int             `json:"limit"`
	Counts vaultFlatCounts `json:"counts"`
}

func callVaultFlat(t *testing.T, s *Server, tok, target string) vaultFlatResp {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, target, nil)
	if tok != "" {
		req.Header.Set("X-Vault-Token", tok)
	}
	rec := httptest.NewRecorder()
	s.handleVaultFlat(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("flat status=%d want 200; body=%s", rec.Code, rec.Body.String())
	}
	var out vaultFlatResp
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode flat response: %v; body=%s", err, rec.Body.String())
	}
	return out
}

func seedVaultFlatFiles(t *testing.T, s *Server) string {
	t.Helper()
	root, err := s.vaultAbs("")
	if err != nil {
		t.Fatalf("vaultAbs: %v", err)
	}
	if err := os.MkdirAll(filepath.Join(root, "sub"), 0o755); err != nil {
		t.Fatalf("mkdir sub: %v", err)
	}
	files := map[string]int{
		"a.mp4":     1000,
		"b.txt":     7,
		"c.jpg":     10,
		"sub/d.mp4": 2000,
	}
	for rel, size := range files {
		p := filepath.Join(root, filepath.FromSlash(rel))
		if err := os.WriteFile(p, bytes.Repeat([]byte("x"), size), 0o644); err != nil {
			t.Fatalf("write %s: %v", rel, err)
		}
	}
	return root
}

func TestHandleVaultFlatCountsFilterAndPaging(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "flat-test-password")
	tok, _ := unlockVault(t, s, "flat-test-password")
	seedVaultFlatFiles(t, s)

	all := callVaultFlat(t, s, tok, "/api/vault/flat?limit=0")
	if all.Total != 5 {
		t.Fatalf("total=%d want 5 (1 dir + 4 files)", all.Total)
	}
	if len(all.Items) != 0 {
		t.Fatalf("limit=0 should return counts only, got %d items", len(all.Items))
	}
	if all.Counts.Dirs != 1 || all.Counts.Files != 4 || all.Counts.Bytes != 3017 {
		t.Fatalf("counts=%+v want dirs=1 files=4 bytes=3017", all.Counts)
	}
	if all.Counts.Kinds["video"] != 2 || all.Counts.Kinds["image"] != 1 || all.Counts.Kinds["doc"] != 1 {
		t.Fatalf("kind counts=%+v want video=2 image=1 doc=1", all.Counts.Kinds)
	}

	videos := callVaultFlat(t, s, tok, "/api/vault/flat?kind=video&sort=name&order=asc")
	if videos.Total != 2 || len(videos.Items) != 2 {
		t.Fatalf("kind=video total=%d items=%d want 2/2", videos.Total, len(videos.Items))
	}
	if videos.Items[0].Name != "a.mp4" || videos.Items[1].Name != "d.mp4" {
		t.Fatalf("video order=%q,%q want a.mp4,d.mp4", videos.Items[0].Name, videos.Items[1].Name)
	}

	page := callVaultFlat(t, s, tok, "/api/vault/flat?kind=video&limit=1&offset=1")
	if page.Total != 2 || page.Offset != 1 || page.Limit != 1 || len(page.Items) != 1 {
		t.Fatalf("paging=%+v want total=2 offset=1 limit=1 items=1", page)
	}
	if page.Items[0].Name != "d.mp4" {
		t.Fatalf("page item=%q want d.mp4", page.Items[0].Name)
	}

	found := callVaultFlat(t, s, tok, "/api/vault/flat?q=mp4")
	if found.Total != 2 {
		t.Fatalf("q=mp4 total=%d want 2", found.Total)
	}
}

func TestHandleVaultFlatPathScopesSubtree(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "flat-path-password")
	tok, _ := unlockVault(t, s, "flat-path-password")
	root := seedVaultFlatFiles(t, s)
	if err := os.MkdirAll(filepath.Join(root, "sub", "deep"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "sub", "deep", "e.mp4"), []byte("video"), 0o644); err != nil {
		t.Fatal(err)
	}
	// 当前目录递归搜索:只返回 sub 及其后代里匹配 mp4 的条目,不包含根目录的 a.mp4。
	got := callVaultFlat(t, s, tok, "/api/vault/flat?path=sub&q=mp4")
	if got.Total != 2 {
		t.Fatalf("path=sub q=mp4 total=%d want 2 (%+v)", got.Total, got.Items)
	}
	for _, it := range got.Items {
		if it.Name == "a.mp4" {
			t.Fatalf("path scope leaked root file: %+v", it)
		}
	}
	if got.Counts.Files != 2 || got.Counts.Kinds["video"] != 2 {
		t.Fatalf("subtree counts=%+v want files=2 video=2", got.Counts)
	}
	deep := callVaultFlat(t, s, tok, "/api/vault/flat?path=sub/deep&q=mp4")
	if deep.Total != 1 || deep.Items[0].Name != "e.mp4" {
		t.Fatalf("deep search=%+v want only e.mp4", deep.Items)
	}
}

func TestHandleVaultFlatRequiresUnlock(t *testing.T) {
	s := newVaultTestServer(t)
	req := httptest.NewRequest(http.MethodGet, "/api/vault/flat", nil)
	rec := httptest.NewRecorder()
	s.handleVaultFlat(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("status=%d want 401; body=%s", rec.Code, rec.Body.String())
	}
}
