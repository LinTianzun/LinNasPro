package main

// 保险箱后台扫描(重复文件 / 损坏文件)共用的并发与采样助手。

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"os"
	"runtime"
	"sync"
	"sync/atomic"
)

const vaultSampleBytes int64 = 64 * 1024

// vaultScanWorkers 限制并发解密线程数:吃满多核,又不至于把机械大盘打爆。
func vaultScanWorkers() int {
	n := runtime.NumCPU()
	if n < 1 {
		n = 1
	}
	if n > 8 {
		n = 8
	}
	return n
}

// vaultParallelFor 用固定 worker 并发执行 fn(0..n-1),fn 内部写各自下标互不冲突。
func vaultParallelFor(n int, fn func(i int)) {
	if n <= 0 {
		return
	}
	workers := vaultScanWorkers()
	if workers > n {
		workers = n
	}
	var next atomic.Int64
	var wg sync.WaitGroup
	wg.Add(workers)
	for w := 0; w < workers; w++ {
		go func() {
			defer wg.Done()
			for {
				i := int(next.Add(1) - 1)
				if i >= n {
					return
				}
				fn(i)
			}
		}()
	}
	wg.Wait()
}

// vaultPlainSampleSHA256 计算保险箱明文的首 64KB + 尾 64KB 快照哈希。
// size <= 64KB 时就是全文 SHA-256,可直接当作最终哈希复用。
func vaultPlainSampleSHA256(mk []byte, abs string, size int64) (string, error) {
	var ef *encryptedFile
	var f *os.File
	var err error
	if isEncryptedContainer(abs) {
		ef, err = openEncryptedFile(abs, mk)
		if err != nil {
			return "", err
		}
		defer func() { _ = ef.Close() }()
	} else {
		f, err = os.Open(abs)
		if err != nil {
			return "", err
		}
		defer func() { _ = f.Close() }()
	}
	readAt := func(buf []byte, off int64) (int, error) {
		if ef != nil {
			return ef.ReadAt(buf, off)
		}
		return f.ReadAt(buf, off)
	}
	h := sha256.New()
	head := size
	if head > vaultSampleBytes {
		head = vaultSampleBytes
	}
	if head > 0 {
		buf := make([]byte, head)
		n, rerr := readAt(buf, 0)
		if rerr != nil && !errors.Is(rerr, io.EOF) {
			return "", rerr
		}
		if int64(n) != head {
			return "", io.ErrUnexpectedEOF
		}
		h.Write(buf[:n])
	}
	if size > vaultSampleBytes {
		tail := size - vaultSampleBytes
		if tail > vaultSampleBytes {
			tail = vaultSampleBytes
		}
		buf := make([]byte, tail)
		n, rerr := readAt(buf, size-tail)
		if rerr != nil && !errors.Is(rerr, io.EOF) {
			return "", rerr
		}
		if int64(n) != tail {
			return "", io.ErrUnexpectedEOF
		}
		h.Write(buf[:n])
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}