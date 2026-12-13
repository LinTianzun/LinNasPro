package main

import (
	"testing"
	"time"
)

// startDiscovery 原来起的两个 goroutine 都没有退出条件:关服后仍会每 3 秒
// 向广播地址发一次 UDP 包,直到进程结束。现在用 WaitGroup 收尾,这里锁定
// 「stop 返回时协程必已退出、可重复调用、关服后计数归零」。
//
// 用 discoveryActive 这个原子计数器代替 runtime.NumGoroutine 前后对比:
// 计数只统计发现协程本身,不受测试框架/GC 的临时协程干扰,判定更确定。
func TestStartDiscoveryStops(t *testing.T) {
	base := discoveryActive.Load()
	s := &Server{cfg: &Config{Port: 18080, ServerName: "test"}}

	stop := s.startDiscovery()
	if stop == nil {
		t.Fatal("startDiscovery 应返回 stop 函数")
	}
	if n := discoveryActive.Load(); n < base+1 {
		t.Fatalf("发现协程未启动:active=%d base=%d", n, base)
	}

	// 让 beacon 至少跑完第一轮 send()(它是同步调用的,紧接着才进 ticker)。
	time.Sleep(50 * time.Millisecond)

	stopped := make(chan struct{})
	go func() {
		stop()
		stop() // 重复调用不应 panic(内部 sync.Once + wg.Wait 可多次调用)
		close(stopped)
	}()
	select {
	case <-stopped:
	case <-time.After(3 * time.Second):
		t.Fatal("stop 未在 3 秒内返回,可能有 goroutine 卡住")
	}
	// stop() 内部已 wg.Wait():返回时两个协程必已退出,计数回到基线。
	if n := discoveryActive.Load(); n != base {
		t.Fatalf("关服后仍有残留发现协程:active=%d base=%d", n, base)
	}
}

// 多轮启动→关闭后计数应逐轮回到基线,证明不会一轮一轮地泄漏。
func TestStartDiscoveryNoLeakAcrossCycles(t *testing.T) {
	base := discoveryActive.Load()
	for i := 0; i < 5; i++ {
		s := &Server{cfg: &Config{Port: 18080, ServerName: "test"}}
		stop := s.startDiscovery()
		if stop == nil {
			t.Fatalf("cycle %d: startDiscovery 返回 nil", i)
		}
		time.Sleep(10 * time.Millisecond)
		stop()
		if n := discoveryActive.Load(); n != base {
			t.Fatalf("cycle %d: 残留发现协程 active=%d base=%d", i, n, base)
		}
	}
}
