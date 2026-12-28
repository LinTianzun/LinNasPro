package main

// 「我的文件」必须忽略 LinNasProMax 在存储库里创建的隐藏目录：
// .linNasMaxTrash（Max 回收站）与 .linNasSpace（Max 对话空间），
// 列表 / 索引 / 打包 / 直链读写 / 上传 / 下载票据都不能透出。

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func newForeignHiddenServer(t *testing.T) *Server {
	t.Helper()
	libDir := t.TempDir()
	for _, rel := range []string{
		"正常/keep.txt",
		".linNasMaxTrash/old.apk",
		".linNasSpace/files/x.zip",
	} {
		p := filepath.Join(libDir, filepath.FromSlash(rel))
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			t.Fatalf("mkdir: %v", err)
		}
		if err := os.WriteFile(p, []byte("data"), 0o644); err != nil {
			t.Fatalf("write: %v", err)
		}
	}
	return &Server{
		cfg: &Config{
			DataDir:   t.TempDir(),
			Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
		},
		playGauge: &activityGauge{},
	}
}

func TestForeignSystemNames(t *testing.T) {
	for _, name := range []string{".linNasMaxTrash", ".linNasSpace", ".LINNASMAXTRASH", ".linnasspace"} {
		if !isForeignSystemName(name) {
			t.Errorf("%q should be foreign reserved dir", name)
		}
		if !isSystemHiddenEntry(name, true) {
			t.Errorf("%q should be hidden in listings/index", name)
		}
	}
	for _, name := range []string{"正常", ".linNasTrash", ".linNasVault", ".linNasSpace2"} {
		if isForeignSystemName(name) {
			t.Errorf("%q should not be foreign reserved dir", name)
		}
	}
	if !hasForeignSystemSegment(`C:\nas\.linNasMaxTrash\a.apk`) || !hasForeignSystemSegment("/nas/.linNasSpace/files/a") {
		t.Fatal("path segment detector should catch both separators")
	}
	if hasForeignSystemSegment(`/nas/正常/keep.txt`) {
		t.Fatal("normal path should not be flagged")
	}
}

func TestForeignDirsHiddenFromListAndIndex(t *testing.T) {
	s := newForeignHiddenServer(t)
	lib := &s.cfg.Libraries[0]
	ents, err := s.dirEntriesFiltered(lib, lib.Path)
	if err != nil {
		t.Fatalf("list: %v", err)
	}
	for _, e := range ents {
		if isForeignSystemName(e.Name) {
			t.Errorf("list should hide %q", e.Name)
		}
	}
	if len(ents) != 1 || ents[0].Name != "正常" {
		t.Fatalf("unexpected entries: %+v", ents)
	}
	vaultDir := vaultDirForConfig(s.cfg)
	for _, rel := range []string{".linNasMaxTrash", ".linNasSpace"} {
		p := filepath.Join(lib.Path, rel)
		info, _ := os.Lstat(p)
		d := fakeDirEntry{name: rel, dir: info.IsDir()}
		dec := indexWalkDecision(s.cfg, lib, vaultDir, p, d)
		if !dec.skip || !dec.skipSubtree {
			t.Errorf("index should skip subtree %s, got %+v", rel, dec)
		}
	}
}

type fakeDirEntry struct {
	name string
	dir  bool
}

func (f fakeDirEntry) Name() string               { return f.name }
func (f fakeDirEntry) IsDir() bool                { return f.dir }
func (f fakeDirEntry) Type() os.FileMode          { return 0 }
func (f fakeDirEntry) Info() (os.FileInfo, error) { return nil, os.ErrNotExist }

func TestForeignDirsBlockedByReadWriteGuards(t *testing.T) {
	s := newForeignHiddenServer(t)
	denied := []string{
		"/lib1/.linNasMaxTrash/old.apk",
		"/lib1/.linNasSpace/files/x.zip",
	}
	for _, vp := range denied {
		if _, _, status, _ := s.resolveReadable(vp); status != http.StatusForbidden {
			t.Errorf("resolveReadable(%q) = %d, want 403", vp, status)
		}
		if _, _, status, _ := s.resolveWritable(vp); status != http.StatusForbidden {
			t.Errorf("resolveWritable(%q) = %d, want 403", vp, status)
		}
		if _, status, _ := s.ticketTarget(vp); status != http.StatusForbidden {
			t.Errorf("ticketTarget(%q) = %d, want 403", vp, status)
		}
		enc := url.QueryEscape(vp)
		for name, h := range map[string]http.HandlerFunc{
			"raw":  s.handleRaw,
			"list": s.handleList,
			"zip":  s.handleZip,
		} {
			rec := guardGet(s, h, "/api/"+name+"?vpath="+enc+"&vpaths="+enc)
			if rec.Code != http.StatusForbidden {
				t.Errorf("%s(%q) = %d, want 403 (body=%s)", name, vp, rec.Code, rec.Body.String())
			}
		}
	}
	if _, _, status, _ := s.resolveReadable("/lib1/正常/keep.txt"); status != 0 {
		t.Errorf("normal file should remain readable, got %d", status)
	}
}

func TestForeignDirsBlockedUploadTarget(t *testing.T) {
	s := newForeignHiddenServer(t)
	req := httptest.NewRequest(http.MethodPost, "/api/upload/init",
		strings.NewReader(`{"vpath":"/lib1/.linNasMaxTrash","name":"a.txt","size":1}`))
	rec := httptest.NewRecorder()
	s.handleUploadInit(rec, req)
	if rec.Code != http.StatusForbidden || !strings.Contains(rec.Body.String(), "LinNasProMax") {
		t.Fatalf("upload into foreign dir = %d %s, want 403 LinNasProMax", rec.Code, rec.Body.String())
	}
}