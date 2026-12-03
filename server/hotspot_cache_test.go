package main

import (
	"testing"
	"time"
)

// /api/hotspot 每次都要起 PowerShell,前端轮询会拖慢整机;
// 这里锁定「TTL 内复用、超时重新查询、启停后立即失效」的语义。
func TestHotspotStatusCache(t *testing.T) {
	var c hotspotStatusCache
	now := time.Unix(1_800_000_000, 0)

	if _, ok := c.get(now); ok {
		t.Fatal("空缓存不应命中")
	}

	body := map[string]any{"supported": true, "running": true}
	c.put(now, body)
	got, ok := c.get(now.Add(hotspotStatusTTL - time.Millisecond))
	if !ok {
		t.Fatal("TTL 内应命中")
	}
	if got["supported"] != true || got["running"] != true {
		t.Fatalf("缓存内容不符: %+v", got)
	}

	if _, ok := c.get(now.Add(hotspotStatusTTL)); ok {
		t.Fatal("TTL 到期应失效")
	}
	if _, ok := c.get(now.Add(hotspotStatusTTL + time.Second)); ok {
		t.Fatal("超过 TTL 应失效")
	}

	c.put(now, body)
	c.invalidate()
	if _, ok := c.get(now); ok {
		t.Fatal("invalidate 后应失效")
	}
}

// 失败结果也要缓存:PowerShell 不可用时不能每次轮询都重新起进程。
func TestHotspotStatusCacheStoresFailure(t *testing.T) {
	var c hotspotStatusCache
	now := time.Unix(1_800_000_000, 0)
	fail := map[string]any{"supported": false, "running": false, "reason": "error", "error": "boom"}
	c.put(now, fail)
	got, ok := c.get(now)
	if !ok {
		t.Fatal("失败结果也应命中缓存")
	}
	if got["reason"] != "error" || got["error"] != "boom" {
		t.Fatalf("失败缓存内容不符: %+v", got)
	}
}
