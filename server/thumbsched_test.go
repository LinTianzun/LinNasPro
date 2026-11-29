package main

import (
	"errors"
	"fmt"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

// 同一 key 并发请求只真正执行一次,其余请求复用同一结果。
func TestGenerateThumbOnceSingleFlight(t *testing.T) {
	var runs int32
	fn := func() error {
		atomic.AddInt32(&runs, 1)
		time.Sleep(30 * time.Millisecond)
		return nil
	}
	const workers = 8
	var wg sync.WaitGroup
	errCh := make(chan error, workers)
	for i := 0; i < workers; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			errCh <- generateThumbOnce("test-singleflight-key", fn)
		}()
	}
	wg.Wait()
	close(errCh)
	for err := range errCh {
		if err != nil {
			t.Fatalf("generateThumbOnce 返回错误: %v", err)
		}
	}
	if got := atomic.LoadInt32(&runs); got != 1 {
		t.Fatalf("生成次数 = %d, want 1", got)
	}
}

// 不同 key 并发时,同时执行数不得超过全局并发上限。
func TestGenerateThumbOnceConcurrencyCap(t *testing.T) {
	var cur, max int32
	var mu sync.Mutex
	fn := func() error {
		n := atomic.AddInt32(&cur, 1)
		mu.Lock()
		if n > max {
			max = n
		}
		mu.Unlock()
		time.Sleep(40 * time.Millisecond)
		atomic.AddInt32(&cur, -1)
		return nil
	}
	const workers = 6
	var wg sync.WaitGroup
	for i := 0; i < workers; i++ {
		key := fmt.Sprintf("test-cap-key-%d", i)
		wg.Add(1)
		go func(k string) {
			defer wg.Done()
			_ = generateThumbOnce(k, fn)
		}(key)
	}
	wg.Wait()
	mu.Lock()
	got := max
	mu.Unlock()
	if got > int32(thumbMaxConcurrent) {
		t.Fatalf("同时生成数 = %d,超过上限 %d", got, thumbMaxConcurrent)
	}
}

// 失败结果在 5 分钟内被缓存,不会重复调用 ffmpeg。
func TestGenerateThumbOnceCachesFailure(t *testing.T) {
	var runs int32
	fail := func() error {
		atomic.AddInt32(&runs, 1)
		return errors.New("boom")
	}
	if err := generateThumbOnce("test-fail-key", fail); err == nil {
		t.Fatal("首次失败应返回 error")
	}
	if err := generateThumbOnce("test-fail-key", fail); err == nil {
		t.Fatal("5 分钟内重复调用应返回缓存的 error")
	}
	if got := atomic.LoadInt32(&runs); got != 1 {
		t.Fatalf("失败后被重复执行 %d 次, want 1", got)
	}
}
