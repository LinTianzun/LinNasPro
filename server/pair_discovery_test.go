package main

import (
	"testing"
	"time"
)

// startDiscovery 原来起的两个 goroutine 都没有退出条件:关服后仍会每 3 秒
// 向广播地址发一次 UDP 包,直到进程结束。这里锁定「stop 能收尾且可重复调用」。
func TestStartDiscoveryStops(t *testing.T) {
	s := &Server{cfg: &Config{Port: 52780, ServerName: "test"}}

	stop := s.startDiscovery()
	if stop == nil {
		t.Fatal("startDiscovery 应返回 stop 函数")
	}

	// 让 beacon 至少跑完第一轮 send()(它是同步调用的,紧接着才进 ticker)。
	time.Sleep(50 * time.Millisecond)

	stopped := make(chan struct{})
	go func() {
		stop()
		stop() // 重复调用不应 panic(内部 sync.Once)
		close(stopped)
	}()
	select {
	case <-stopped:
	case <-time.After(3 * time.Second):
		t.Fatal("stop 未在 3 秒内返回,可能有 goroutine 卡住")
	}
}
