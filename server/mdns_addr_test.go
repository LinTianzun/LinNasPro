package main

import "testing"

// TestCollectIPv4AddrsInvariants 验证 mDNS 取址只收「非回环 IPv4」。
// 这条断言守的是告警的前提:一旦把回环或 IPv6 混进来,广播出去手机也连不上,
// 而「空列表」分支就永远不会触发,告警形同虚设。
func TestCollectIPv4AddrsInvariants(t *testing.T) {
	for _, ip := range collectIPv4Addrs() {
		if ip.To4() == nil {
			t.Fatalf("collectIPv4Addrs 返回了非 IPv4 地址: %v", ip)
		}
		if ip.IsLoopback() {
			t.Fatalf("collectIPv4Addrs 不应包含回环地址: %v", ip)
		}
		if ip.IsUnspecified() {
			t.Fatalf("collectIPv4Addrs 不应包含 0.0.0.0: %v", ip)
		}
	}
}
