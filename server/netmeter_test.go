package main

import (
	"testing"
	"time"
)

// TestNetMeterRate 覆盖最近窗口的收发速率计算与窗口外数据淘汰。
func TestNetMeterRate(t *testing.T) {
	m := newNetMeter()
	m.addUp(1000)
	m.addDown(2000)

	up, down := m.rate(time.Now())
	if up != 200 || down != 400 {
		t.Fatalf("速率 = %d/%d, 应为 200/400(窗口 5 秒)", up, down)
	}

	// 窗口之后的数据不再计入。
	up, down = m.rate(time.Now().Add(10 * time.Second))
	if up != 0 || down != 0 {
		t.Fatalf("过期窗口速率 = %d/%d, 应为 0/0", up, down)
	}
}

// TestNetMeterNilSafe 覆盖未初始化时的空指针调用。
func TestNetMeterNilSafe(t *testing.T) {
	var m *netMeter
	if up, down := m.rate(time.Now()); up != 0 || down != 0 {
		t.Fatalf("nil meter = %d/%d, 应为 0/0", up, down)
	}
	m.addUp(1)
	m.addDown(1)
}
