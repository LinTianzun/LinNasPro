package main

import (
	"os"
	"path/filepath"
	"testing"
)

// 单文件视频分享与仅含视频的目录分享,未自定义封面时应回退到视频本身,
// 交由 handleShareCover 抽首帧(曾因 filepath.Ext 带点传给 isVideoExt 导致永远失败)。
func TestFallbackShareCoverForVideo(t *testing.T) {
	root := t.TempDir()
	libDir := filepath.Join(root, "lib")
	movies := filepath.Join(libDir, "movies")
	if err := os.MkdirAll(movies, 0o755); err != nil {
		t.Fatal(err)
	}
	vid := filepath.Join(movies, "a.mp4")
	if err := os.WriteFile(vid, []byte{0, 0, 0}, 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{
		DataDir:   root,
		Libraries: []Library{{ID: "lib1", Name: "L", Path: libDir, Enabled: true}},
	}}
	for _, sh := range []*Share{
		{ID: "file", VPath: "/lib1/movies/a.mp4", IsDir: false},
		{ID: "dir", VPath: "/lib1/movies", IsDir: true},
	} {
		got, err := s.resolveShareCover(sh)
		if err != nil {
			t.Fatalf("%s: resolveShareCover: %v", sh.ID, err)
		}
		if got != vid {
			t.Fatalf("%s: got %q want %q", sh.ID, got, vid)
		}
	}
}
