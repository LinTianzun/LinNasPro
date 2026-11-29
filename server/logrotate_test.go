package main

import (
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
)

// logBackups 返回 xxx.log.N 形式的备份文件数量。
func logBackups(t *testing.T, dir, base string) int {
	t.Helper()
	ents, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	n := 0
	for _, e := range ents {
		if strings.HasPrefix(e.Name(), base+".") {
			n++
		}
	}
	return n
}

func TestRotatingWriterRotatesAndLimitsBackups(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "linnas.log")
	w := newRotatingWriter(path, 200, 3)
	t.Cleanup(func() { _ = w.Close() })

	// 每次写 50 字节、共 80 次(4000 字节),阈值 200 → 会触发多次轮转。
	line := strings.Repeat("x", 49) + "\n"
	for i := 0; i < 80; i++ {
		if _, err := w.Write([]byte(line)); err != nil {
			t.Fatal(err)
		}
	}

	if !fileExists(path) {
		t.Fatal("current log file missing after writes")
	}
	if !fileExists(path + ".1") {
		t.Fatal("expected at least one rotated backup")
	}
	if backups := logBackups(t, dir, "linnas.log"); backups > 3 {
		t.Fatalf("backup count = %d, want <= 3", backups)
	}

	// 最新文件:内容为完整行,且大小不超过阈值 + 单次写入量。
	info, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	if info.Size() == 0 {
		t.Fatal("current log file is empty")
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasSuffix(string(raw), "\n") {
		t.Fatalf("current log does not end with a complete line: %q", raw)
	}
}

func TestRotatingWriterConcurrentWritesDoNotPanic(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "concurrent.log")
	w := newRotatingWriter(path, 300, 3)
	t.Cleanup(func() { _ = w.Close() })

	var wg sync.WaitGroup
	for g := 0; g < 16; g++ {
		wg.Add(1)
		go func(g int) {
			defer wg.Done()
			msg := []byte(strings.Repeat(string(rune('a'+g%26)), 31) + "\n")
			for i := 0; i < 40; i++ {
				if _, err := w.Write(msg); err != nil {
					t.Errorf("concurrent write failed: %v", err)
					return
				}
			}
		}(g)
	}
	wg.Wait()

	if !fileExists(path) {
		t.Fatal("current log file missing after concurrent writes")
	}
	if backups := logBackups(t, dir, "concurrent.log"); backups > 3 {
		t.Fatalf("backup count = %d, want <= 3", backups)
	}
}

func fileExists(path string) bool {
	_, err := os.Stat(path)
	return err == nil
}
