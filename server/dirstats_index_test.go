package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// writeStatsFile 在 base 下创建文件(自动建父目录)。
func writeStatsFile(t *testing.T, base, rel, data string) {
	t.Helper()
	p := filepath.Join(base, filepath.FromSlash(rel))
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(p, []byte(data), 0o644); err != nil {
		t.Fatal(err)
	}
}

// buildStatsIndexFixture 建一棵同时包含「应计入 / 应跳过」各类条目的目录树,
// 并把它索引进 index.db,同时把索引标记为「新鲜」(模拟一次成功扫描后的状态)。
//
//	lib/
//	  a.txt (3B)  real.txt (1B)
//	  sub/b.txt (5B)  sub/deep/c.txt (7B)
//	  skipme/d.txt          <- Exclude,应跳过
//	  .linNasTrash/e.txt    <- 回收站,应跳过
//	  .linNasVault/secret   <- 保险箱,应跳过
//	  junk.part             <- 上传临时文件,索引与统计都应跳过
//	  desktop.ini / Thumbs.db <- 系统隐藏文件,索引与统计都应跳过
func buildStatsIndexFixture(t *testing.T) (*Server, *Index, *Config, *Library, string) {
	t.Helper()
	root := t.TempDir()
	libDir := filepath.Join(root, "lib")
	writeStatsFile(t, libDir, "a.txt", "abc")
	writeStatsFile(t, libDir, "real.txt", "z")
	writeStatsFile(t, libDir, "sub/b.txt", "12345")
	writeStatsFile(t, libDir, "sub/deep/c.txt", "1234567")
	writeStatsFile(t, libDir, "skipme/d.txt", "012345678901234567890")
	writeStatsFile(t, libDir, ".linNasTrash/e.txt", "0123456789")
	writeStatsFile(t, libDir, ".linNasVault/secret.bin", "01234567890123456789")
	writeStatsFile(t, libDir, "junk.part", "012345678")
	writeStatsFile(t, libDir, "desktop.ini", "abc")
	writeStatsFile(t, libDir, "Thumbs.db", "12345")

	cfg := &Config{
		DataDir:             root,
		IndexRefreshSeconds: 120,
		Libraries: []Library{{
			ID: "lib1", Name: "L", Path: libDir, Enabled: true,
			Exclude: []string{"skipme"},
		}},
	}
	ix, err := OpenIndex(filepath.Join(root, "index"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })

	s := &Server{cfg: cfg, index: ix}
	if err := ix.scanLib(cfg, cfg.Libraries[0], vaultDirForConfig(cfg)); err != nil {
		t.Fatalf("scanLib: %v", err)
	}
	// 模拟一次成功扫描:lastScan/lastActivity 置为现在,使 dirStats 走索引路径。
	ix.mu.Lock()
	ix.lastScan = time.Now()
	ix.lastActivity = time.Now()
	ix.mu.Unlock()

	return s, ix, cfg, &cfg.Libraries[0], libDir
}

// TestDirStatsIndexMatchesWalk 断言索引汇总与 WalkDir 汇总对同一目录给出
// 完全一致的 files/dirs/bytes(含子目录、排除目录、回收站、保险箱、系统隐藏项)。
func TestDirStatsIndexMatchesWalk(t *testing.T) {
	s, _, cfg, lib, libDir := buildStatsIndexFixture(t)
	if !s.dirStatsIndexReady() {
		t.Fatal("索引应被判定为就绪")
	}
	walkOnly := &Server{cfg: cfg} // index=nil,强制走 WalkDir

	check := func(dir string) {
		t.Helper()
		iF, iD, iB := s.dirStats(context.Background(), lib, dir)        // 索引路径
		wF, wD, wB := walkOnly.dirStats(context.Background(), lib, dir) // WalkDir 路径
		if iF != wF || iD != wD || iB != wB {
			t.Fatalf("%s: 索引(%d,%d,%d) != WalkDir(%d,%d,%d)", dir, iF, iD, iB, wF, wD, wB)
		}
		// 再直接调用底层实现,确保两条路径本身也一致。
		f2, d2, b2, ok := s.dirStatsFromIndex(context.Background(), lib, dir)
		if !ok {
			t.Fatalf("%s: dirStatsFromIndex 应成功", dir)
		}
		if f2 != wF || d2 != wD || b2 != wB {
			t.Fatalf("%s: fromIndex(%d,%d,%d) != WalkDir(%d,%d,%d)", dir, f2, d2, b2, wF, wD, wB)
		}
	}

	check(libDir)
	check(filepath.Join(libDir, "sub"))

	// 根目录的确定值:a.txt(3)+real.txt(1)+sub/b.txt(5)+sub/deep/c.txt(7)=4 文件 16B;sub、sub/deep=2 目录。
	f, d, b := s.dirStats(context.Background(), lib, libDir)
	if f != 4 || d != 2 || b != 16 {
		t.Fatalf("根目录 = (%d,%d,%d), want (4,2,16)", f, d, b)
	}
	// 子目录 sub:b.txt(5)+deep/c.txt(7)=2 文件 12B;deep=1 目录。
	f, d, b = s.dirStats(context.Background(), lib, filepath.Join(libDir, "sub"))
	if f != 2 || d != 1 || b != 12 {
		t.Fatalf("sub = (%d,%d,%d), want (2,1,12)", f, d, b)
	}
}

// TestSizeInfoConsistent 断言 /api/size 与 /api/info 在「索引路径」与「WalkDir
// 路径」下对同一目录给出完全一致的数字。
func TestSizeInfoConsistent(t *testing.T) {
	s, _, cfg, _, libDir := buildStatsIndexFixture(t)
	walkOnly := &Server{cfg: cfg} // index=nil

	callSize := func(srv *Server, vp string) sizeResp {
		r := httptest.NewRequest(http.MethodGet, "/api/size?vpath="+url.QueryEscape(vp), nil)
		w := httptest.NewRecorder()
		srv.handleSize(w, r)
		if w.Code != http.StatusOK {
			t.Fatalf("size %s: code=%d body=%s", vp, w.Code, w.Body.String())
		}
		var out sizeResp
		if err := json.Unmarshal(w.Body.Bytes(), &out); err != nil {
			t.Fatalf("size %s 解析失败: %v", vp, err)
		}
		return out
	}
	callInfo := func(srv *Server, vp string) infoResp {
		r := httptest.NewRequest(http.MethodGet, "/api/info?vpath="+url.QueryEscape(vp), nil)
		w := httptest.NewRecorder()
		srv.handleInfo(w, r)
		if w.Code != http.StatusOK {
			t.Fatalf("info %s: code=%d body=%s", vp, w.Code, w.Body.String())
		}
		var out infoResp
		if err := json.Unmarshal(w.Body.Bytes(), &out); err != nil {
			t.Fatalf("info %s 解析失败: %v", vp, err)
		}
		return out
	}

	for _, vp := range []string{"/lib1", "/lib1/sub"} {
		si := callSize(s, vp)
		ii := callInfo(s, vp)
		sw := callSize(walkOnly, vp)
		iw := callInfo(walkOnly, vp)
		if si.Files != ii.Files || si.Dirs != ii.Dirs || si.Bytes != ii.TotalBytes {
			t.Fatalf("%s: size(%d,%d,%d) != info(%d,%d,%d)", vp, si.Files, si.Dirs, si.Bytes, ii.Files, ii.Dirs, ii.TotalBytes)
		}
		if si != sw || ii.Files != iw.Files || ii.Dirs != iw.Dirs || ii.TotalBytes != iw.TotalBytes {
			t.Fatalf("%s: 索引路径与 WalkDir 路径不一致 size=%+v/%+v info=(%d,%d,%d)/(%d,%d,%d)",
				vp, si, sw, ii.Files, ii.Dirs, ii.TotalBytes, iw.Files, iw.Dirs, iw.TotalBytes)
		}
	}
	_ = libDir
}
