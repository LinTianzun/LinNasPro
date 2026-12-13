package main

import (
	"os"
	"path/filepath"
	"testing"
)

func newDuparcTestServer(t *testing.T) (*Server, string) {
	t.Helper()
	s, libDir := newZipTestServer(t)
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatalf("OpenIndex: %v", err)
	}
	t.Cleanup(func() { ix.Close() })
	s.index = ix
	return s, libDir
}

// addArchiveRow 把磁盘上的文件按索引行插入(虚拟路径 /lib1/<name>),大小取真实 stat。
func addArchiveRow(t *testing.T, s *Server, libDir, name string) {
	t.Helper()
	st, err := os.Stat(filepath.Join(libDir, name))
	if err != nil {
		t.Fatalf("stat %s: %v", name, err)
	}
	insertSuggestRow(t, s.index, "lib1", "/lib1/"+name, "other", st.Size(), st.ModTime().Unix())
}

// TestStorageSuggestionsDuparcFingerprintGroups 校验重复归档按指纹分组:
// 内容相同(即使条目顺序不同)= 同组;内容不同 = 不组;非归档不参与;bytes=sum-max 且计入 totalReclaim。
func TestStorageSuggestionsDuparcFingerprintGroups(t *testing.T) {
	s, libDir := newDuparcTestServer(t)
	writeSeedZip(t, filepath.Join(libDir, "a.zip"), []zipSeed{
		{name: "x.txt", body: "same-x"},
		{name: "sub/y.txt", body: "same-y"},
	})
	// 内容相同、条目写入顺序相反 —— 指纹应与顺序无关。
	writeSeedZip(t, filepath.Join(libDir, "a-copy.zip"), []zipSeed{
		{name: "sub/y.txt", body: "same-y"},
		{name: "x.txt", body: "same-x"},
	})
	writeSeedZip(t, filepath.Join(libDir, "b.zip"), []zipSeed{
		{name: "x.txt", body: "other-x"},
	})
	for _, n := range []string{"a.zip", "a-copy.zip", "b.zip"} {
		addArchiveRow(t, s, libDir, n)
	}
	if err := os.WriteFile(filepath.Join(libDir, "notes.txt"), []byte("hi"), 0o644); err != nil {
		t.Fatal(err)
	}
	addArchiveRow(t, s, libDir, "notes.txt")

	resp := callSuggest(t, s, "lib=lib1")
	dups := filterKind(resp.Items, "duparc")
	if len(dups) != 1 {
		t.Fatalf("应识别 1 组重复归档,得到 %d: %#v", len(dups), resp.Items)
	}
	g := dups[0]
	if g.Kind != "duparc" || g.Count != 2 || len(g.Paths) != 2 {
		t.Fatalf("重复归档 kind=%q count=%d paths=%v, want duparc/2/2", g.Kind, g.Count, g.Paths)
	}
	var sum, max int64
	for _, p := range g.Paths {
		if p == "/lib1/b.zip" {
			t.Error("内容不同的 b.zip 不应进入重复归档组")
		}
		st, err := os.Stat(filepath.Join(libDir, filepath.Base(p)))
		if err != nil {
			t.Fatal(err)
		}
		sum += st.Size()
		if st.Size() > max {
			max = st.Size()
		}
	}
	if g.Bytes != sum-max || g.Bytes <= 0 {
		t.Errorf("duparc bytes=%d, want sum-max=%d", g.Bytes, sum-max)
	}
	if resp.TotalReclaimBytes != g.Bytes {
		t.Errorf("totalReclaimBytes=%d, want %d", resp.TotalReclaimBytes, g.Bytes)
	}
}
