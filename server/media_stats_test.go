package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// TestQueryMediaAndStats 覆盖媒体时间轴筛选(EXIF 优先 / 修改时间回退)与自动相册统计。
func TestQueryMediaAndStats(t *testing.T) {
	libRoot := t.TempDir()
	if err := os.MkdirAll(filepath.Join(libRoot, "2020"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(filepath.Join(libRoot, "2021"), 0o755); err != nil {
		t.Fatal(err)
	}
	// 带 EXIF 拍摄时间(2020-05-04)的照片。
	exifPath := filepath.Join(libRoot, "2020", "old.jpg")
	if err := os.WriteFile(exifPath, wrapJPEGAPP1(buildTestEXIFTIFF()), 0o644); err != nil {
		t.Fatal(err)
	}
	// 无 EXIF 的照片:回退修改时间(2021-06-01)。
	plainPath := filepath.Join(libRoot, "2021", "new.jpg")
	if err := os.WriteFile(plainPath, []byte(strings.Repeat("x", 4096)), 0o644); err != nil {
		t.Fatal(err)
	}
	plainTime := time.Date(2021, 6, 1, 10, 0, 0, 0, time.Local)
	if err := os.Chtimes(plainPath, plainTime, plainTime); err != nil {
		t.Fatal(err)
	}

	cfg := &Config{
		DataDir: t.TempDir(),
		Libraries: []Library{{
			ID: "lib1", Name: "磁盘", Path: libRoot, Enabled: true,
		}},
	}
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { ix.Close() })
	if err := ix.scanLib(cfg, cfg.Libraries[0], ""); err != nil {
		t.Fatal(err)
	}

	// 默认按 taken_time 倒序:2021 的照片在前,2020 的 EXIF 照片在后。
	hits, err := ix.QueryMedia(MediaQuery{Kind: "image", SortBy: "taken", Limit: 10})
	if err != nil {
		t.Fatal(err)
	}
	if len(hits) != 2 {
		t.Fatalf("hits = %d, want 2 (%#v)", len(hits), hits)
	}
	if hits[0].Name != "new.jpg" || hits[1].Name != "old.jpg" {
		t.Fatalf("时间轴顺序错误: %#v", []string{hits[0].Name, hits[1].Name})
	}
	wantEXIF := parseEXIFDate("2020:05:04 12:34:56")
	if hits[1].TakenTime != wantEXIF {
		t.Fatalf("EXIF 拍摄时间未写入索引: got %d want %d", hits[1].TakenTime, wantEXIF)
	}
	if hits[0].TakenTime != plainTime.Unix() {
		t.Fatalf("无 EXIF 照片应回退修改时间: got %d want %d", hits[0].TakenTime, plainTime.Unix())
	}

	// 日期区间筛选:只保留 2020 年。
	from := time.Date(2020, 1, 1, 0, 0, 0, 0, time.Local).Unix()
	to := time.Date(2020, 12, 31, 23, 59, 59, 0, time.Local).Unix()
	hits, _ = ix.QueryMedia(MediaQuery{Kind: "image", From: from, To: to, Limit: 10})
	if len(hits) != 1 || hits[0].Name != "old.jpg" {
		t.Fatalf("日期筛选结果错误: %#v", hits)
	}

	// 相册前缀:2021 目录。
	hits, _ = ix.QueryMedia(MediaQuery{Kind: "image", Prefix: "/lib1/2021", Limit: 10})
	if len(hits) != 1 || hits[0].Name != "new.jpg" {
		t.Fatalf("相册前缀筛选结果错误: %#v", hits)
	}

	// 大小筛选:>= 1KB 只剩 4KB 的 new.jpg。
	hits, _ = ix.QueryMedia(MediaQuery{Kind: "image", MinSize: 1024, Limit: 10})
	if len(hits) != 1 || hits[0].Name != "new.jpg" {
		t.Fatalf("大小筛选结果错误: %#v", hits)
	}

	// 统计:总数、年份、月份与自动相册。
	st, err := ix.MediaStats("image", "", "", nil)
	if err != nil {
		t.Fatal(err)
	}
	if st.Total != 2 {
		t.Fatalf("total = %d, want 2", st.Total)
	}
	if len(st.Years) != 2 || st.Years[0].Year != "2021" || st.Years[1].Year != "2020" {
		t.Fatalf("年份统计错误: %#v", st.Years)
	}
	if len(st.Months) != 2 || st.Months[0].Year != "2021" || st.Months[0].Month != 6 {
		t.Fatalf("月份统计错误: %#v", st.Months)
	}
	if len(st.Albums) != 2 {
		t.Fatalf("相册数 = %d, want 2: %#v", len(st.Albums), st.Albums)
	}
	byPath := map[string]MediaAlbum{}
	for _, a := range st.Albums {
		byPath[a.Path] = a
	}
	if byPath["/lib1/2020"].Count != 1 || byPath["/lib1/2020"].Cover != "/lib1/2020/old.jpg" {
		t.Fatalf("2020 相册错误: %#v", byPath["/lib1/2020"])
	}
	if byPath["/lib1/2021"].Count != 1 || byPath["/lib1/2021"].Name != "2021" {
		t.Fatalf("2021 相册错误: %#v", byPath["/lib1/2021"])
	}
}

// TestRunDupScanKindFilter 校验「重复照片」只扫描图片,不会把视频并进同组。
func TestRunDupScanKindFilter(t *testing.T) {
	root := t.TempDir()
	names := []struct {
		name, kind string
	}{
		{"a1.jpg", "image"}, {"a2.jpg", "image"},
		{"v1.mp4", "video"}, {"v2.mp4", "video"},
	}
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { ix.Close() })
	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
		VALUES (?,?,?,?,0,?,?,?,?)`
	for i, n := range names {
		data := []byte(strings.Repeat("x", 32)) // 四份内容相同、大小相同
		if err := os.WriteFile(filepath.Join(root, n.name), data, 0o644); err != nil {
			t.Fatal(err)
		}
		if _, err := ix.db.Exec(ins, "lib1", "/lib1/"+n.name, "/lib1", n.name, 32, i, n.kind, i); err != nil {
			t.Fatal(err)
		}
	}
	s := &Server{
		cfg:   &Config{Libraries: []Library{{ID: "lib1", Name: "磁盘", Path: root, Enabled: true}}},
		index: ix,
		dup:   newDupScanState(),
	}
	s.runDupScan("", 0, nil, "image")
	groups := s.dup.groups
	if len(groups) != 1 || len(groups[0].Files) != 2 {
		t.Fatalf("重复照片应只有 1 组 2 个文件,得到 %#v", groups)
	}
	for _, f := range groups[0].Files {
		if f.Kind != "image" {
			t.Fatalf("重复照片组混入了 %s: %#v", f.Kind, f)
		}
	}
}

func TestAlbumKeyOf(t *testing.T) {
	cases := []struct{ lib, parent, want string }{
		{"lib1", "/lib1", "/lib1"},
		{"lib1", "", "/lib1"},
		{"lib1", "/lib1/2026", "/lib1/2026"},
		{"lib1", "/lib1/2026/05/04", "/lib1/2026"},
		{"lib2", "/lib2/手机备份/camera", "/lib2/手机备份"},
	}
	for _, c := range cases {
		if got := albumKeyOf(c.lib, c.parent); got != c.want {
			t.Errorf("albumKeyOf(%q,%q) = %q, want %q", c.lib, c.parent, got, c.want)
		}
	}
}
