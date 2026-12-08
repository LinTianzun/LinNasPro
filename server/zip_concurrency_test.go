package main

import (
	"path/filepath"
	"testing"
)

// zipGenGate 打包门禁:同时打包数有上限,满了快速拒绝而不是把内存吃满。
func TestZipGenGateBackpressure(t *testing.T) {
	s := &Server{cfg: &Config{DataDir: t.TempDir()}, downloads: newDownloadManager(t.TempDir()), tasks: newTaskManager(t.TempDir())}
	// 占满 4 个名额
	for i := 0; i < 4; i++ {
		s.startZipGen("t"+string(rune(48+i)), "u1", "rel.zip", []dlItem{})
	}
	// 门禁满:第 5 个被拒,不 panic、不产 zip
	s.startZipGen("t5", "u1", "rel.zip", []dlItem{})
	matches, _ := filepath.Glob(filepath.Join(s.cfg.DataDir, "rel*.zip"))
	if len(matches) != 0 {
		t.Fatalf("门禁满时不应产出 zip: %v", matches)
	}
}
