package main

import (
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

// 后台 IO 任务并发数不得超过信号量容量。
func TestBGIOConcurrencyCap(t *testing.T) {
	capacity := cap(bgIO)
	if capacity <= 0 {
		t.Fatalf("bgIO 容量 = %d, want > 0", capacity)
	}
	var cur, max int32
	var mu sync.Mutex
	var wg sync.WaitGroup
	for i := 0; i < capacity*4; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			withBGIO(func() {
				n := atomic.AddInt32(&cur, 1)
				mu.Lock()
				if n > max {
					max = n
				}
				mu.Unlock()
				time.Sleep(30 * time.Millisecond)
				atomic.AddInt32(&cur, -1)
			})
		}()
	}
	wg.Wait()
	mu.Lock()
	got := max
	mu.Unlock()
	if got > int32(capacity) {
		t.Fatalf("同时执行数 = %d,超过容量 %d", got, capacity)
	}
}
