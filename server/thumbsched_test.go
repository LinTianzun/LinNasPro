package main

import (
	"errors"
	"fmt"
	"strconv"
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

// 失败缓存必须有界:反复浏览坏文件不应让 thumbFailures 无限增长(GO-P-13)。
func TestThumbFailuresBounded(t *testing.T) {
	resetThumbFailures()
	t.Cleanup(resetThumbFailures)

	fail := func() error { return errors.New("boom") }
	for i := 0; i < thumbFailureMax+512; i++ {
		_ = generateThumbOnce("test-bounded-"+strconv.Itoa(i), fail)
	}
	thumbSchedMu.Lock()
	got := len(thumbFailures)
	thumbSchedMu.Unlock()
	if got > thumbFailureMax {
		t.Fatalf("失败缓存条目数 = %d,超过上限 %d", got, thumbFailureMax)
	}
	if got == 0 {
		t.Fatal("失败缓存被清空,应保留最近失败的条目")
	}
}

// 过期条目在插入新失败时被清理,不会永久占用内存。
func TestThumbFailuresPruneExpired(t *testing.T) {
	resetThumbFailures()
	t.Cleanup(resetThumbFailures)

	// 先塞满上限,全部标记为已过期。
	thumbSchedMu.Lock()
	for i := 0; i < thumbFailureMax; i++ {
		thumbFailures["stale-"+strconv.Itoa(i)] = thumbFailure{
			at:  time.Now().Add(-2 * thumbFailTTL),
			err: errors.New("boom"),
		}
	}
	thumbSchedMu.Unlock()

	fail := func() error { return errors.New("boom") }
	if err := generateThumbOnce("test-after-prune", fail); err == nil {
		t.Fatal("应返回 error")
	}

	thumbSchedMu.Lock()
	_, staleKept := thumbFailures["stale-0"]
	_, freshKept := thumbFailures["test-after-prune"]
	size := len(thumbFailures)
	thumbSchedMu.Unlock()
	if staleKept {
		t.Fatal("过期条目应被清理")
	}
	if !freshKept {
		t.Fatal("新失败条目应被保留")
	}
	if size != 1 {
		t.Fatalf("清理后只应剩 1 条,实际 %d", size)
	}
}

func resetThumbFailures() {
	thumbSchedMu.Lock()
	thumbFailures = map[string]thumbFailure{}
	thumbSchedMu.Unlock()
}
