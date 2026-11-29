package main

import (
	"fmt"
	"os"
	"path/filepath"
	"sync"
)

// rotatingWriter 是按大小切分的日志写入器:当前文件写满 maxBytes 后,
// 把 xxx.log 改名为 xxx.log.1,旧的 .1 → .2 … 依次后移,最多保留 keep 个备份
// (即 .1 ~ .keep,超出上限的最旧备份直接删除)。所有方法并发安全。
type rotatingWriter struct {
	mu       sync.Mutex
	path     string
	maxBytes int64
	keep     int
	f        *os.File
	size     int64
}

// newRotatingWriter 创建日志写入器。文件在首次写入时才真正打开,
// 已存在的日志文件会接续追加(并读取其大小作为轮转判断依据)。
func newRotatingWriter(path string, maxBytes int64, keep int) *rotatingWriter {
	w := &rotatingWriter{path: path, maxBytes: maxBytes, keep: keep}
	if info, err := os.Stat(path); err == nil {
		w.size = info.Size()
	}
	return w
}

// Close 关闭当前日志文件,释放句柄(Windows 下不关闭会阻止删除/改名)。
func (w *rotatingWriter) Close() error {
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.f == nil {
		return nil
	}
	err := w.f.Close()
	w.f = nil
	return err
}

// Write 实现 io.Writer。写入前检查当前文件大小,达到上限先轮转。
func (w *rotatingWriter) Write(p []byte) (int, error) {
	w.mu.Lock()
	defer w.mu.Unlock()
	if err := w.openLocked(); err != nil {
		return 0, err
	}
	if w.maxBytes > 0 && w.size >= w.maxBytes {
		if err := w.rotateLocked(); err != nil {
			return 0, err
		}
		if err := w.openLocked(); err != nil {
			return 0, err
		}
	}
	n, err := w.f.Write(p)
	w.size += int64(n)
	return n, err
}

// openLocked 确保日志文件已打开(调用方需持有 w.mu)。
func (w *rotatingWriter) openLocked() error {
	if w.f != nil {
		return nil
	}
	if dir := filepath.Dir(w.path); dir != "" {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return err
		}
	}
	f, err := os.OpenFile(w.path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o644)
	if err != nil {
		return err
	}
	if info, statErr := f.Stat(); statErr == nil {
		w.size = info.Size()
	}
	w.f = f
	return nil
}

// rotateLocked 关闭当前文件并滚动备份(调用方需持有 w.mu)。
func (w *rotatingWriter) rotateLocked() error {
	if w.f != nil {
		_ = w.f.Close()
		w.f = nil
	}
	if w.keep <= 0 {
		// 不保留备份:直接清空当前文件。
		_ = os.Remove(w.path)
		w.size = 0
		return nil
	}
	// 删除最旧的一份备份,再把 .N-1 → .N 依次后移,最后 xxx.log → xxx.log.1。
	_ = os.Remove(fmt.Sprintf("%s.%d", w.path, w.keep))
	for i := w.keep - 1; i >= 1; i-- {
		_ = os.Rename(fmt.Sprintf("%s.%d", w.path, i), fmt.Sprintf("%s.%d", w.path, i+1))
	}
	if err := os.Rename(w.path, w.path+".1"); err != nil && !os.IsNotExist(err) {
		return err
	}
	w.size = 0
	return nil
}
