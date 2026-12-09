package main

import (
	"path/filepath"
	"testing"
	"time"
)

// waitZipJobs 等所有打包 goroutine 收尾。
// 不收尾就返回,t.TempDir 的清理会和仍在写盘的 goroutine 抢同一个目录,
// Windows 上稳定报 "TempDir RemoveAll cleanup: ... The directory is not empty"。
// jobs 在 goroutine 结束时被删除,map 空即全部结束。
func waitZipJobs(t *testing.T, s *Server) {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		s.downloads.mu.Lock()
		n := len(s.downloads.jobs)
		s.downloads.mu.Unlock()
		if n == 0 {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatalf("打包 goroutine 5 秒内未收尾,jobs 仍有 %d 个", func() int {
		s.downloads.mu.Lock()
		defer s.downloads.mu.Unlock()
		return len(s.downloads.jobs)
	}())
}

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
	// 先等 4 个任务跑完再让 TempDir 清理,否则会和写盘 goroutine 抢目录(见 waitZipJobs)。
	waitZipJobs(t, s)
}
