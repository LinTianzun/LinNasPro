package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func shareInfoGet(t *testing.T, s *Server, id, query string) *httptest.ResponseRecorder {
	t.Helper()
	url := "/api/share/" + id
	if query != "" {
		url += "?" + query
	}
	req := httptest.NewRequest(http.MethodGet, url, nil)
	req.SetPathValue("id", id)
	req.RemoteAddr = "10.9.8.1:1111"
	rec := httptest.NewRecorder()
	s.handleShareInfo(rec, req)
	return rec
}

// 单文件分享:目标文件被删除后 info 必须返回 404,而不是 200 让落地页渲染死播放器。
func TestShareInfoMissingFileReturns404(t *testing.T) {
	s, _, root := newShareTestServer(t)
	p := filepath.Join(root, "gone.txt")
	if err := os.WriteFile(p, []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := s.shares.Add(Share{ID: "sg1", VPath: "/lib1/gone.txt", Name: "gone.txt", IsDir: false, AllowDownload: true}); err != nil {
		t.Fatal(err)
	}
	rec := shareInfoGet(t, s, "sg1", "")
	if rec.Code != http.StatusOK {
		t.Fatalf("文件存在时应 200, got %d %s", rec.Code, rec.Body.String())
	}
	var out map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if out["size"] == nil || out["modTime"] == nil {
		t.Fatalf("文件分享 info 应回传 size / modTime: %s", rec.Body.String())
	}
	if err := os.Remove(p); err != nil {
		t.Fatal(err)
	}
	rec2 := shareInfoGet(t, s, "sg1", "")
	if rec2.Code != http.StatusNotFound {
		t.Fatalf("目标文件已删除应 404, got %d %s", rec2.Code, rec2.Body.String())
	}
	if !strings.Contains(rec2.Body.String(), "已不存在") {
		t.Fatalf("404 文案应说明文件已不存在: %s", rec2.Body.String())
	}
}

// 目录分享:只有打开根目录(?p 为空)才计一次访问,逐级下钻子目录不再累加。
func TestShareInfoDirSubpathDoesNotInflateVisits(t *testing.T) {
	s, _, root := newShareTestServer(t)
	sub := filepath.Join(root, "d", "sub")
	if err := os.MkdirAll(sub, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(sub, "a.txt"), []byte("a"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := s.shares.Add(Share{ID: "sd1", VPath: "/lib1/d", Name: "d", IsDir: true, AllowDownload: true}); err != nil {
		t.Fatal(err)
	}
	for i := 0; i < 2; i++ {
		if rec := shareInfoGet(t, s, "sd1", ""); rec.Code != http.StatusOK {
			t.Fatalf("根目录 info 应 200, got %d %s", rec.Code, rec.Body.String())
		}
	}
	for i := 0; i < 3; i++ {
		rec := shareInfoGet(t, s, "sd1", "p=sub")
		if rec.Code != http.StatusOK {
			t.Fatalf("子目录 info 应 200, got %d %s", rec.Code, rec.Body.String())
		}
		if !strings.Contains(rec.Body.String(), "a.txt") {
			t.Fatalf("子目录应列出 a.txt: %s", rec.Body.String())
		}
	}
	sh, _ := s.shares.Resolve("sd1")
	if sh == nil {
		t.Fatal("分享应仍存在")
	}
	if sh.Visits != 2 {
		t.Fatalf("访问次数应只统计根路径 2 次, got %d", sh.Visits)
	}
}

// 目录分享的根目录被删:应返回 404 而不是 500。
func TestShareInfoMissingDirReturns404(t *testing.T) {
	s, _, root := newShareTestServer(t)
	d := filepath.Join(root, "gone-dir")
	if err := os.MkdirAll(d, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := s.shares.Add(Share{ID: "sd2", VPath: "/lib1/gone-dir", Name: "gone-dir", IsDir: true}); err != nil {
		t.Fatal(err)
	}
	if err := os.RemoveAll(d); err != nil {
		t.Fatal(err)
	}
	rec := shareInfoGet(t, s, "sd2", "")
	if rec.Code != http.StatusNotFound {
		t.Fatalf("目录已删除应 404, got %d %s", rec.Code, rec.Body.String())
	}
}