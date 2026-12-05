package main

import (
	"bytes"
	"io"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// ============================================================
//  异步批量写:把「每个请求一行日志」这类高频小写入攒起来,由单个后台
//  goroutine 定期落盘,避免每个请求都在全局锁上等一次文件写系统调用。
//
//  取舍:崩溃时最多丢失一个 flush 间隔内的日志(默认 200ms)。访问日志与
//  操作日志都属于「可接受的轻微丢失」,换取请求路径彻底不碰磁盘。
// ============================================================

const (
	// asyncFlushInterval 是后台落盘周期。
	asyncFlushInterval = 200 * time.Millisecond
	// asyncMaxBufBytes 是缓冲区上限,超过就立刻同步落盘,避免高频写入把内存撑大。
	asyncMaxBufBytes = 64 << 10
)

// logAsync 是进程级访问日志的异步写入器,仅在 quietLaunch(双击启动、
// 控制台隐藏)时创建;终端启动时日志直接进 stderr,不需要额外缓冲。
var logAsync *asyncWriter

// asyncWriter 是带缓冲的 io.Writer。Write 只在内存里追加,后台按周期 flush。
// 所有方法并发安全;Close 会把剩余内容写完再返回。
type asyncWriter struct {
	out io.Writer

	mu     sync.Mutex
	buf    bytes.Buffer
	closed bool
	err    error

	quit chan struct{}
	done chan struct{}
	once sync.Once
}

func newAsyncWriter(out io.Writer) *asyncWriter {
	w := &asyncWriter{
		out:  out,
		quit: make(chan struct{}),
		done: make(chan struct{}),
	}
	go w.loop()
	return w
}

// Write 把 p 追加进缓冲。缓冲超过上限时同步落盘,避免内存无界增长。
func (w *asyncWriter) Write(p []byte) (int, error) {
	w.mu.Lock()
	if w.closed {
		w.mu.Unlock()
		return 0, io.ErrClosedPipe
	}
	n, _ := w.buf.Write(p)
	over := w.buf.Len() >= asyncMaxBufBytes
	w.mu.Unlock()
	if over {
		_ = w.flush()
	}
	return n, nil
}

func (w *asyncWriter) loop() {
	defer close(w.done)
	t := time.NewTicker(asyncFlushInterval)
	defer t.Stop()
	for {
		select {
		case <-t.C:
			_ = w.flush()
		case <-w.quit:
			_ = w.flush()
			return
		}
	}
}

// flush 把缓冲区内容写到底层 Writer。写失败时丢弃该批数据并记录错误,
// 否则失败的批次会一直卡在缓冲里反复重试,把后续日志一起堵死。
func (w *asyncWriter) flush() error {
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.buf.Len() == 0 {
		return w.err
	}
	data := w.buf.Bytes()
	if _, err := w.out.Write(data); err != nil {
		w.err = err
		w.buf.Reset()
		return err
	}
	w.buf.Reset()
	return nil
}

// Close 停止后台 goroutine 并把剩余内容落盘(可重复调用)。
func (w *asyncWriter) Close() error {
	w.once.Do(func() {
		w.mu.Lock()
		w.closed = true
		w.mu.Unlock()
		close(w.quit)
		<-w.done
	})
	return w.flush()
}

// appendFile 以 O_APPEND 打开一次文件并复用句柄。
// 原来每次写都要 open/write/close 三跳系统调用,在 Windows 上尤其昂贵。
type appendFile struct {
	mu   sync.Mutex
	path string
	f    *os.File
}

func newAppendFile(path string) *appendFile { return &appendFile{path: path} }

func (a *appendFile) Write(p []byte) (int, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.f == nil {
		if dir := filepath.Dir(a.path); dir != "" {
			if err := os.MkdirAll(dir, 0o755); err != nil {
				return 0, err
			}
		}
		f, err := os.OpenFile(a.path, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o600)
		if err != nil {
			return 0, err
		}
		a.f = f
	}
	return a.f.Write(p)
}

// Close 关闭文件句柄(Windows 下不关闭会阻止删除/改名)。
func (a *appendFile) Close() error {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.f == nil {
		return nil
	}
	err := a.f.Close()
	a.f = nil
	return err
}
