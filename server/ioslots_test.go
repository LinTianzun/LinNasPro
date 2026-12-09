package main

import (
	"testing"
	"time"
)

func TestIOSlotCountDefault(t *testing.T) {
	t.Setenv("LINNAS_IO_SLOTS", "")
	if got := ioSlotCount(); got != 4 {
		t.Fatalf("默认令牌数 = %d, want 4", got)
	}
}

func TestIOSlotCountEnvOverride(t *testing.T) {
	cases := []struct {
		env  string
		want int
	}{
		{"2", 2},
		{"8", 8},
		{"32", 32},
		{"99", 32}, // 硬上限
		{"0", 4},   // 非正数回退默认
		{"-3", 4},
		{"abc", 4}, // 非法值回退默认
		{"", 4},
	}
	for _, c := range cases {
		t.Setenv("LINNAS_IO_SLOTS", c.env)
		if got := ioSlotCount(); got != c.want {
			t.Fatalf("LINNAS_IO_SLOTS=%q 时令牌数 = %d, want %d", c.env, got, c.want)
		}
	}
}

// TestIOSlotsLimitsConcurrency 验证令牌确实限流:占满后第 N+1 次获取阻塞,
// 归还一个后立即放行。
func TestIOSlotsLimitsConcurrency(t *testing.T) {
	n := cap(ioSlots)
	for i := 0; i < n; i++ {
		acquireIOSlot()
	}
	acquired := make(chan struct{})
	released := make(chan struct{})
	go func() {
		acquireIOSlot()
		close(acquired)
		releaseIOSlot() // 归还自己占用的令牌
		close(released)
	}()
	select {
	case <-acquired:
		t.Fatal("令牌已满时第 N+1 次获取不应立即成功")
	case <-time.After(150 * time.Millisecond):
	}
	releaseIOSlot()
	select {
	case <-acquired:
	case <-time.After(time.Second):
		t.Fatal("归还一个令牌后阻塞的获取应立即放行")
	}
	<-released
	for i := 1; i < n; i++ {
		releaseIOSlot()
	}
	if got := len(ioSlots); got != 0 {
		t.Fatalf("全部归还后队列长度 = %d, want 0", got)
	}
}
