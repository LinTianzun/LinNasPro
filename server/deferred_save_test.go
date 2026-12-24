package main

import (
	"encoding/json"
	"os"
	"testing"
	"time"
)

// 合并写盘窗口内更新只标 dirty 时,必须在窗口到期后主动落盘一次,
// 不能等下一次请求或进程正常退出(用户读完直接关页/断电会丢最后进度)。
func TestDocProgressDelayedFlushWithoutNextRequest(t *testing.T) {
	dir := t.TempDir()
	st := newDocProgressStore(dir)
	st.saveInterval = 25 * time.Millisecond

	e1 := docProgressEntry{VPath: "/lib1/book.txt", Chapter: 1, Pct: 10, At: time.Now().UnixMilli()}
	if _, ok := st.set("u1", e1); !ok {
		t.Fatal("首次进度应被接受")
	}
	// 强制让第二次写入落在合并窗口内,必定走 dirty + 定时器分支。
	st.mu.Lock()
	st.lastSave = time.Now()
	st.mu.Unlock()
	e2 := e1
	e2.Chapter, e2.Pct, e2.At = 2, 20, time.Now().UnixMilli()+1000
	if _, ok := st.set("u1", e2); !ok {
		t.Fatal("第二次进度应被接受")
	}
	// 不调用 flush,只等定时器把第二次进度写到磁盘。
	deadline := time.Now().Add(2 * time.Second)
	for {
		raw, err := os.ReadFile(st.path)
		if err == nil {
			var doc docProgressDoc
			if json.Unmarshal(raw, &doc) == nil {
				for _, e := range doc.Users["u1"] {
					if e.VPath == e2.VPath && e.Chapter == 2 && e.Pct == 20 {
						return
					}
				}
			}
		}
		if time.Now().After(deadline) {
			t.Fatalf("合并窗口到期后进度未自动落盘: err=%v raw=%s", err, raw)
		}
		time.Sleep(10 * time.Millisecond)
	}
}

func TestPlaybackDelayedFlushWithoutNextRequest(t *testing.T) {
	dir := t.TempDir()
	st := newPlaybackStore(dir)
	st.saveInterval = 25 * time.Millisecond

	if _, keep := st.set("u1", "/lib1/movie.mp4", 10, 100); !keep {
		t.Fatal("首次进度应保留")
	}
	st.mu.Lock()
	st.lastSave = time.Now()
	st.mu.Unlock()
	if _, keep := st.set("u1", "/lib1/movie.mp4", 42, 100); !keep {
		t.Fatal("第二次进度应保留")
	}
	deadline := time.Now().Add(2 * time.Second)
	for {
		raw, err := os.ReadFile(st.path)
		if err == nil {
			var doc playbackDoc
			if json.Unmarshal(raw, &doc) == nil {
				for _, e := range doc.Users["u1"] {
					if e.VPath == "/lib1/movie.mp4" && e.Position == 42 {
						return
					}
				}
			}
		}
		if time.Now().After(deadline) {
			t.Fatalf("合并窗口到期后播放进度未自动落盘: err=%v raw=%s", err, raw)
		}
		time.Sleep(10 * time.Millisecond)
	}
}
