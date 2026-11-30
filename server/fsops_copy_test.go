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

// TestCopyTreeRejectsSymlink 确认递归复制不会跟随符号链接 / junction。
func TestCopyTreeRejectsSymlink(t *testing.T) {
	src := t.TempDir()
	outside := t.TempDir()
	if err := os.WriteFile(filepath.Join(outside, "secret.txt"), []byte("secret"), 0o600); err != nil {
		t.Fatal(err)
	}
	linkDir(t, outside, filepath.Join(src, "escape"))

	if err := copyTree(src, filepath.Join(t.TempDir(), "dst")); err == nil {
		t.Fatal("包含符号链接/联接点的目录不应被复制")
	}
}

// TestCopyVerifiedCleansTempOnFailure 确认复制失败时不留下正式目标或隐藏临时目录。
func TestCopyVerifiedCleansTempOnFailure(t *testing.T) {
	parent := t.TempDir()
	src := filepath.Join(parent, "src")
	if err := os.MkdirAll(src, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(src, "a.txt"), []byte("a"), 0o600); err != nil {
		t.Fatal(err)
	}
	outside := t.TempDir()
	linkDir(t, outside, filepath.Join(src, "escape"))

	destDir := filepath.Join(parent, "dest")
	if err := os.MkdirAll(destDir, 0o755); err != nil {
		t.Fatal(err)
	}
	dst := filepath.Join(destDir, "src")
	if err := copyVerified(src, dst); err == nil {
		t.Fatal("包含链接的目录不应复制成功")
	}
	if _, err := os.Stat(dst); !os.IsNotExist(err) {
		t.Fatalf("失败后不应留下正式目标: %v", err)
	}
	ents, err := os.ReadDir(destDir)
	if err != nil {
		t.Fatal(err)
	}
	for _, e := range ents {
		if strings.HasPrefix(e.Name(), copyTempPrefix) {
			t.Fatalf("失败后残留临时目标 %s", e.Name())
		}
	}
}

// TestCopyVerifiedCopiesTree 确认正常目录复制后文件数与字节一致。
func TestCopyVerifiedCopiesTree(t *testing.T) {
	parent := t.TempDir()
	src := filepath.Join(parent, "src")
	if err := os.MkdirAll(filepath.Join(src, "sub"), 0o755); err != nil {
		t.Fatal(err)
	}
	files := map[string]string{
		"a.txt":     "hello",
		"sub/b.txt": strings.Repeat("x", 4096),
	}
	for name, body := range files {
		if err := os.WriteFile(filepath.Join(src, filepath.FromSlash(name)), []byte(body), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	dst := filepath.Join(parent, "dst")
	if err := copyVerified(src, dst); err != nil {
		t.Fatalf("复制失败: %v", err)
	}
	want, err := scanTree(src)
	if err != nil {
		t.Fatal(err)
	}
	got, err := scanTree(dst)
	if err != nil {
		t.Fatal(err)
	}
	if want != got {
		t.Fatalf("复制结果不一致: want %+v, got %+v", want, got)
	}
	for name, body := range files {
		raw, err := os.ReadFile(filepath.Join(dst, filepath.FromSlash(name)))
		if err != nil || string(raw) != body {
			t.Fatalf("%s 内容不一致: err=%v", name, err)
		}
	}
}

// TestHandleCopyRejectsLinkTree 从接口层确认复制含链接的目录时整体失败且不生成目标。
func TestHandleCopyRejectsLinkTree(t *testing.T) {
	root := t.TempDir()
	libDir := filepath.Join(root, "lib")
	if err := os.MkdirAll(filepath.Join(libDir, "src"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(filepath.Join(libDir, "dest"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(libDir, "src", "a.txt"), []byte("a"), 0o600); err != nil {
		t.Fatal(err)
	}
	linkDir(t, t.TempDir(), filepath.Join(libDir, "src", "escape"))

	s := &Server{cfg: &Config{
		DataDir:   root,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
	}}
	body := `{"vpaths":["/lib1/src"],"dest":"/lib1/dest"}`
	rec := httptest.NewRecorder()
	s.handleCopy(rec, httptest.NewRequest(http.MethodPost, "/api/copy", strings.NewReader(body)))
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, body=%s", rec.Code, rec.Body.String())
	}
	var resp struct {
		OK     bool `json:"ok"`
		Count  int  `json:"count"`
		Errors []struct {
			Path string `json:"path"`
			Msg  string `json:"msg"`
		} `json:"errors"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("解析响应: %v (%s)", err, rec.Body.String())
	}
	if resp.OK || resp.Count != 0 || len(resp.Errors) == 0 {
		t.Fatalf("含链接的复制应失败并返回错误: %+v", resp)
	}
	if _, err := os.Stat(filepath.Join(libDir, "dest", "src")); !os.IsNotExist(err) {
		t.Fatalf("失败后不应生成目标目录: %v", err)
	}
}

// TestHandleCopyNormalTree 从接口层确认正常目录复制成功。
func TestHandleCopyNormalTree(t *testing.T) {
	root := t.TempDir()
	libDir := filepath.Join(root, "lib")
	if err := os.MkdirAll(filepath.Join(libDir, "src"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(filepath.Join(libDir, "dest"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(libDir, "src", "a.txt"), []byte("a"), 0o600); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{
		DataDir:   root,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
	}}
	body := `{"vpaths":["/lib1/src"],"dest":"/lib1/dest"}`
	rec := httptest.NewRecorder()
	s.handleCopy(rec, httptest.NewRequest(http.MethodPost, "/api/copy", strings.NewReader(body)))
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, body=%s", rec.Code, rec.Body.String())
	}
	var resp struct {
		OK     bool `json:"ok"`
		Count  int  `json:"count"`
		Errors []any `json:"errors"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatal(err)
	}
	if !resp.OK || resp.Count != 1 || len(resp.Errors) != 0 {
		t.Fatalf("正常复制应成功: %+v", resp)
	}
	raw, err := os.ReadFile(filepath.Join(libDir, "dest", "src", "a.txt"))
	if err != nil || string(raw) != "a" {
		t.Fatalf("目标文件内容不一致: %v", err)
	}
}
