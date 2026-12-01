package main

import (
	"fmt"
	"os"
	"path/filepath"
	"testing"
)

// TestFilterHits 覆盖 filterHits 的过滤语义:存在的文件/目录保留,已删除、
// 保险箱内、库外、未知库的条目一律剔除,file/dir/all 三种模式各自正确。
func TestFilterHits(t *testing.T) {
	dir := t.TempDir()
	libDir := filepath.Join(dir, "lib")
	subDir := filepath.Join(libDir, "sub")
	vault := filepath.Join(libDir, ".linNasVault")
	for _, d := range []string{libDir, subDir, vault} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			t.Fatalf("mkdir %s: %v", d, err)
		}
	}
	writeFilterTestFile(t, filepath.Join(libDir, "keep.mp4"))
	writeFilterTestFile(t, filepath.Join(subDir, "nested.mp4"))
	writeFilterTestFile(t, filepath.Join(vault, "secret.bin"))
	writeFilterTestFile(t, filepath.Join(libDir, "gone.mp4"))
	if err := os.Remove(filepath.Join(libDir, "gone.mp4")); err != nil {
		t.Fatalf("remove: %v", err)
	}
	// 库外文件:模拟「库路径改小之前扫到的整盘文件」残留在索引里。
	outside := filepath.Join(dir, "outside.mp4")
	writeFilterTestFile(t, outside)

	cfg := &Config{
		DataDir:   dir,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
	}
	s := &Server{cfg: cfg}

	hit := func(p string) IndexHit { return IndexHit{LibID: "lib1", Path: p, Name: filepath.Base(p)} }
	eq := func(t *testing.T, got []IndexHit, want ...string) {
		t.Helper()
		g := hitPaths(got)
		if len(g) != len(want) {
			t.Fatalf("got %v, want %v", g, want)
		}
		for i := range want {
			if g[i] != want[i] {
				t.Fatalf("got %v, want %v", g, want)
			}
		}
	}

	all := []IndexHit{
		hit("/lib1/keep.mp4"),
		hit("/lib1/sub"),
		hit("/lib1/sub/nested.mp4"),
		hit("/lib1/gone.mp4"),
		hit("/lib1/.linNasVault/secret.bin"),
		hit("/lib9/unknown.mp4"),
		hit("/lib1/../outside.mp4"),
		hit("/lib1"),
	}

	t.Run("file", func(t *testing.T) {
		eq(t, s.filterHits(all, SearchModeFile),
			"/lib1/keep.mp4", "/lib1/sub/nested.mp4")
	})
	t.Run("dir", func(t *testing.T) {
		eq(t, s.filterHits(all, SearchModeDir), "/lib1/sub", "/lib1")
	})
	t.Run("all", func(t *testing.T) {
		eq(t, s.filterHits(all, SearchModeAll),
			"/lib1/keep.mp4", "/lib1/sub", "/lib1/sub/nested.mp4", "/lib1")
	})
	t.Run("empty", func(t *testing.T) {
		got := s.filterHits(nil, SearchModeFile)
		if got == nil || len(got) != 0 {
			t.Fatalf("want non-nil empty slice, got %#v", got)
		}
	})
	t.Run("library_root_missing", func(t *testing.T) {
		// 库根离线(外置盘未挂载):放行后由 Lstat 判定,条目自然全部剔除。
		offline := &Config{
			DataDir:   dir,
			Libraries: []Library{{ID: "lib1", Name: "lib", Path: filepath.Join(dir, "nope")}},
		}
		so := &Server{cfg: offline}
		eq(t, so.filterHits([]IndexHit{hit("/lib1/keep.mp4")}, SearchModeFile))
	})
}

// TestFilterHitsSymlink 验证符号链接条目的处理与 Config.Resolve 一致:
// 指向库外的不出现,指向库内的正常保留。
func TestFilterHitsSymlink(t *testing.T) {
	dir := t.TempDir()
	libDir := filepath.Join(dir, "lib")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatalf("mkdir: %v", err)
	}
	outsideDir := filepath.Join(dir, "outside")
	if err := os.MkdirAll(outsideDir, 0o755); err != nil {
		t.Fatalf("mkdir: %v", err)
	}
	writeFilterTestFile(t, filepath.Join(outsideDir, "escape.mp4"))
	inner := filepath.Join(libDir, "real.mp4")
	writeFilterTestFile(t, inner)

	if err := os.Symlink(filepath.Join(outsideDir, "escape.mp4"), filepath.Join(libDir, "link-out.mp4")); err != nil {
		t.Skipf("符号链接不可用(需要开发者模式或管理员权限): %v", err)
	}
	if err := os.Symlink(inner, filepath.Join(libDir, "link-in.mp4")); err != nil {
		t.Skipf("符号链接不可用: %v", err)
	}

	s := &Server{cfg: &Config{
		DataDir:   dir,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
	}}
	hits := []IndexHit{
		{LibID: "lib1", Path: "/lib1/real.mp4", Name: "real.mp4"},
		{LibID: "lib1", Path: "/lib1/link-in.mp4", Name: "link-in.mp4"},
		{LibID: "lib1", Path: "/lib1/link-out.mp4", Name: "link-out.mp4"},
	}
	got := s.filterHits(hits, SearchModeFile)
	names := hitPaths(got)
	if len(names) != 2 || names[0] != "/lib1/real.mp4" || names[1] != "/lib1/link-in.mp4" {
		t.Fatalf("got %v, want [/lib1/real.mp4 /lib1/link-in.mp4]", names)
	}
}

func writeFilterTestFile(t *testing.T, p string) {
	t.Helper()
	if err := os.WriteFile(p, []byte("x"), 0o600); err != nil {
		t.Fatalf("write %s: %v", p, err)
	}
}

// newFilterBenchServer 构造一个含 n 个真实文件的存储库，用于测量 filterHits
// 每条命中的路径校验开销（Resolve + inVault + os.Stat）。
func newFilterBenchServer(b *testing.B, n int) (*Server, []IndexHit) {
	b.Helper()
	dir := b.TempDir()
	libDir := filepath.Join(dir, "lib")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		b.Fatalf("mkdir: %v", err)
	}
	hits := make([]IndexHit, 0, n)
	for i := 0; i < n; i++ {
		name := fmt.Sprintf("file-%04d.mp4", i)
		if err := os.WriteFile(filepath.Join(libDir, name), []byte("x"), 0o600); err != nil {
			b.Fatalf("write: %v", err)
		}
		hits = append(hits, IndexHit{
			LibID: "lib1",
			Path:  "/lib1/" + name,
			Name:  name,
			Size:  1,
			Kind:  "video",
		})
	}
	cfg := &Config{
		DataDir:   dir,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
	}
	return &Server{cfg: cfg}, hits
}

// BenchmarkResolveCost 拆解一条命中在 filterHits 里到底付出了什么：
// Resolve 内部的 finalPath（Windows 上= os.Open + GetFinalPathNameByHandleW ×2）
// 是主要成本来源，与 os.Stat / os.Lstat 对比即可看出优化空间。
// go test -bench ResolveCost -benchmem -run '^$' -benchtime=50x .
func BenchmarkResolveCost(b *testing.B) {
	dir := b.TempDir()
	libDir := filepath.Join(dir, "lib")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		b.Fatalf("mkdir: %v", err)
	}
	const n = 100
	paths := make([]string, 0, n)
	abss := make([]string, 0, n)
	for i := 0; i < n; i++ {
		name := fmt.Sprintf("file-%04d.mp4", i)
		abs := filepath.Join(libDir, name)
		if err := os.WriteFile(abs, []byte("x"), 0o600); err != nil {
			b.Fatalf("write: %v", err)
		}
		paths = append(paths, "/lib1/"+name)
		abss = append(abss, abs)
	}
	cfg := &Config{
		DataDir:   dir,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
	}

	b.Run("Resolve", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			for _, p := range paths {
				if _, _, err := cfg.Resolve(p); err != nil {
					b.Fatalf("resolve: %v", err)
				}
			}
		}
	})
	b.Run("finalPath_root", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			for range paths {
				if _, err := finalPath(libDir); err != nil {
					b.Fatalf("finalPath: %v", err)
				}
			}
		}
	})
	b.Run("finalPath_file", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			for _, abs := range abss {
				if _, err := finalPath(abs); err != nil {
					b.Fatalf("finalPath: %v", err)
				}
			}
		}
	})
	b.Run("Stat", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			for _, abs := range abss {
				if _, err := os.Stat(abs); err != nil {
					b.Fatalf("stat: %v", err)
				}
			}
		}
	})
	b.Run("Lstat", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			for _, abs := range abss {
				if _, err := os.Lstat(abs); err != nil {
					b.Fatalf("lstat: %v", err)
				}
			}
		}
	})
}

// BenchmarkFilterHitsWide 是 filterHits 的最坏情况:每条命中都位于不同目录,
// 父目录真实路径缓存完全命中不了,只剩库根缓存生效。
// go test -bench FilterHitsWide -benchmem -run '^$' -benchtime=200x .
func BenchmarkFilterHitsWide(b *testing.B) {
	for _, n := range []int{100, 500} {
		b.Run(fmt.Sprintf("n%d", n), func(b *testing.B) {
			dir := b.TempDir()
			libDir := filepath.Join(dir, "lib")
			hits := make([]IndexHit, 0, n)
			for i := 0; i < n; i++ {
				sub := filepath.Join(libDir, fmt.Sprintf("d%04d", i))
				if err := os.MkdirAll(sub, 0o755); err != nil {
					b.Fatalf("mkdir: %v", err)
				}
				name := fmt.Sprintf("file-%04d.mp4", i)
				if err := os.WriteFile(filepath.Join(sub, name), []byte("x"), 0o600); err != nil {
					b.Fatalf("write: %v", err)
				}
				hits = append(hits, IndexHit{
					LibID: "lib1",
					Path:  fmt.Sprintf("/lib1/d%04d/%s", i, name),
					Name:  name,
					Size:  1,
					Kind:  "video",
				})
			}
			s := &Server{cfg: &Config{
				DataDir:   dir,
				Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
			}}
			b.ReportAllocs()
			b.ResetTimer()
			for i := 0; i < b.N; i++ {
				if got := s.filterHits(hits, SearchModeFile); len(got) != n {
					b.Fatalf("filtered %d, want %d", len(got), n)
				}
			}
		})
	}
}

// BenchmarkFilterHits 量化搜索 / 媒体分页里每条命中「重复校验」的成本。
// 500 对应 handleSearch 的取数上限，100/200 对应媒体页大小。
// go test -bench FilterHits -benchmem -run '^$' .
func BenchmarkFilterHits(b *testing.B) {
	for _, n := range []int{100, 200, 500} {
		b.Run(fmt.Sprintf("n%d", n), func(b *testing.B) {
			s, hits := newFilterBenchServer(b, n)
			b.ReportAllocs()
			b.ResetTimer()
			for i := 0; i < b.N; i++ {
				if got := s.filterHits(hits, SearchModeFile); len(got) != n {
					b.Fatalf("filtered %d, want %d", len(got), n)
				}
			}
		})
	}
}

// hitPaths 提取命中条目的虚拟路径,便于测试比对顺序与内容。
func hitPaths(hits []IndexHit) []string {
	out := make([]string, 0, len(hits))
	for _, h := range hits {
		out = append(out, h.Path)
	}
	return out
}
