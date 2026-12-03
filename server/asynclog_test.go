package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

// syncBuffer 是可并发读写的内存 Writer,用于观察异步落盘时机。
type syncBuffer struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func (b *syncBuffer) Write(p []byte) (int, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.Write(p)
}

func (b *syncBuffer) String() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.String()
}

func TestAsyncWriterFlushesOnClose(t *testing.T) {
	var out syncBuffer
	w := newAsyncWriter(&out)
	if _, err := w.Write([]byte("hello\n")); err != nil {
		t.Fatal(err)
	}
	if got := out.String(); got != "" {
		t.Fatalf("Write 不应同步落盘, got %q", got)
	}
	if err := w.Close(); err != nil {
		t.Fatal(err)
	}
	if got := out.String(); got != "hello\n" {
		t.Fatalf("Close 后应落盘, got %q", got)
	}
	// Close 可重复调用,不应 panic 或重复写。
	if err := w.Close(); err != nil {
		t.Fatal(err)
	}
	if got := out.String(); got != "hello\n" {
		t.Fatalf("重复 Close 不应重复写, got %q", got)
	}
}

func TestAsyncWriterFlushesOnInterval(t *testing.T) {
	var out syncBuffer
	w := newAsyncWriter(&out)
	defer func() { _ = w.Close() }()
	if _, err := w.Write([]byte("tick\n")); err != nil {
		t.Fatal(err)
	}
	deadline := time.Now().Add(asyncFlushInterval * 8)
	for time.Now().Before(deadline) {
		if out.String() == "tick\n" {
			return
		}
		time.Sleep(asyncFlushInterval / 4)
	}
	t.Fatalf("后台未在预期时间内落盘, got %q", out.String())
}

// 高并发写入不应丢行、不应交错破坏单行内容。
func TestAsyncWriterConcurrentWritesKeepLines(t *testing.T) {
	var out syncBuffer
	w := newAsyncWriter(&out)
	const goroutines, perG = 16, 40
	var wg sync.WaitGroup
	for g := 0; g < goroutines; g++ {
		wg.Add(1)
		go func(g int) {
			defer wg.Done()
			for i := 0; i < perG; i++ {
				if _, err := w.Write([]byte(fmt.Sprintf("g%02d-i%03d\n", g, i))); err != nil {
					t.Errorf("write: %v", err)
					return
				}
			}
		}(g)
	}
	wg.Wait()
	if err := w.Close(); err != nil {
		t.Fatal(err)
	}
	lines := strings.Split(strings.TrimSuffix(out.String(), "\n"), "\n")
	if len(lines) != goroutines*perG {
		t.Fatalf("行数 = %d, want %d", len(lines), goroutines*perG)
	}
	seen := make(map[string]bool, len(lines))
	for _, ln := range lines {
		if len(ln) != len("g00-i000") {
			t.Fatalf("单行被截断/交错: %q", ln)
		}
		if seen[ln] {
			t.Fatalf("重复行: %q", ln)
		}
		seen[ln] = true
	}
}

// Write 在 Close 之后应报错,而不是静默吞掉。
func TestAsyncWriterWriteAfterClose(t *testing.T) {
	var out syncBuffer
	w := newAsyncWriter(&out)
	if err := w.Close(); err != nil {
		t.Fatal(err)
	}
	if _, err := w.Write([]byte("late\n")); err == nil {
		t.Fatal("Close 之后写入应返回错误")
	}
}

// 审计日志改为异步批量写后,Close 必须保证内容真正落盘,
// 否则进程退出会丢掉最后几条操作记录。
func TestAuditLogPersistsAfterClose(t *testing.T) {
	dir := t.TempDir()
	l := newAuditLog(dir)
	l.Add(AuditEntry{Time: 1, User: "alice", Action: "删除", Path: "/api/delete", Status: 200})
	l.Add(AuditEntry{Time: 2, User: "alice", Action: "改名", Path: "/api/rename", Status: 200})
	if err := l.Close(); err != nil {
		t.Fatal(err)
	}

	// 重新打开:应能从 audit.log 读回两条。
	l2 := newAuditLog(dir)
	defer func() { _ = l2.Close() }()
	got := l2.Recent(10)
	if len(got) != 2 {
		t.Fatalf("want 2 entries, got %d: %+v", len(got), got)
	}
	// Recent 按时间倒序返回。
	if got[0].Action != "改名" || got[1].Action != "删除" {
		t.Fatalf("unexpected order: %+v", got)
	}
}

// Add 不再持锁做文件 IO:并发 Add 不应死锁,且内存与文件内容一致。
func TestAuditLogConcurrentAdd(t *testing.T) {
	dir := t.TempDir()
	l := newAuditLog(dir)
	const n = 50
	var wg sync.WaitGroup
	for i := 0; i < n; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			l.Add(AuditEntry{Time: int64(i), Action: fmt.Sprintf("a%d", i)})
		}(i)
	}
	wg.Wait()
	if got := len(l.Recent(0)); got != n {
		t.Fatalf("want %d entries, got %d", n, got)
	}
	if err := l.Close(); err != nil {
		t.Fatal(err)
	}

	raw, err := os.ReadFile(filepath.Join(dir, "audit.log"))
	if err != nil {
		t.Fatal(err)
	}
	lines := strings.Split(strings.TrimSuffix(string(raw), "\n"), "\n")
	if len(lines) != n {
		t.Fatalf("文件行数 = %d, want %d", len(lines), n)
	}
	for _, ln := range lines {
		var e AuditEntry
		if err := json.Unmarshal([]byte(ln), &e); err != nil {
			t.Fatalf("坏行 %q: %v", ln, err)
		}
	}
}
