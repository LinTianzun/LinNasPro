package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// 设备管理必须「常驻」:访问记录要落盘,重启后列表里仍在(在线与否由 Last 推导),
// 不能等设备下次上线才重新出现。
func TestDeviceRegistryPersistsRecords(t *testing.T) {
	dir := t.TempDir()
	r := newDeviceRegistry(dir)
	r.record("192.168.1.10", "LinNasPro-Android/1.9.0 (Pixel; Android 13)", "客厅手机", "did-abc")
	r.record("192.168.1.11", "Mozilla/5.0 (Windows NT 10.0) Chrome/120", "", "")

	// 落盘是节流的,测试里强制写一次(等价于 30 秒节流窗口到期)。
	r.mu.Lock()
	r.saveLocked()
	r.mu.Unlock()

	raw, err := os.ReadFile(filepath.Join(dir, "devices.json"))
	if err != nil {
		t.Fatalf("devices.json 未生成: %v", err)
	}
	if len(raw) == 0 || !strings.Contains(string(raw), `"records"`) || !strings.Contains(string(raw), `"did:did-abc"`) || !strings.Contains(string(raw), "客厅手机") {
		t.Fatalf("devices.json 未包含访问记录: %s", raw)
	}

	// 重启:新的注册表从磁盘恢复,两台设备都应还在。
	r2 := newDeviceRegistry(dir)
	items := r2.list()
	if len(items) != 2 {
		t.Fatalf("重启后设备数 = %d,期望 2(设备必须常驻): %v", len(items), items)
	}
	var named, ipOnly bool
	for _, it := range items {
		if it["name"] == "客厅手机" && it["id"] != "" {
			named = true
			if it["online"] != true {
				t.Errorf("刚记录过的设备应在线: %v", it)
			}
		}
		if it["ip"] == "192.168.1.11" {
			ipOnly = true
		}
	}
	if !named || !ipOnly {
		t.Fatalf("重启后记录不完整: %v", items)
	}

	// 设备 ID 稳定归并也要跨重启保留:换 IP 后仍归并到同一台设备。
	r2.record("192.168.1.99", "LinNasPro-Android/1.9.0 (Pixel; Android 13)", "客厅手机", "did-abc")
	if n := len(r2.list()); n != 2 {
		t.Fatalf("带 X-Device-Id 的设备换 IP 后不应新增记录,当前 %d 条", n)
	}

	// 关机一段时间后再启动:记录仍在,但应显示离线。
	r2.mu.Lock()
	for _, v := range r2.m {
		v.Last = time.Now().Add(-10 * time.Minute).Unix()
	}
	r2.saveLocked()
	r2.mu.Unlock()
	r3 := newDeviceRegistry(dir)
	for _, it := range r3.list() {
		if it["online"] == true {
			t.Errorf("10 分钟没访问的设备应为离线: %v", it)
		}
	}

	// 清空记录要落盘:重启后不再残留。
	r3.clear()
	if n := len(newDeviceRegistry(dir).list()); n != 0 {
		t.Fatalf("清空后重启仍有 %d 条记录", n)
	}
}
