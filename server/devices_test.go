package main

import (
	"strings"
	"testing"
)

func TestDeviceRegistryRecordName(t *testing.T) {
	d := newDeviceRegistry()
	d.record("1.2.3.4", "Mozilla/5.0", "  My Phone  ")
	list := d.list()
	if len(list) != 1 {
		t.Fatalf("want 1 device, got %d", len(list))
	}
	if got := list[0]["name"]; got != "My Phone" {
		t.Fatalf("name = %v, want My Phone", got)
	}
	// 同名设备重复请求:更新上报名(改名即时生效),不新增条目。
	d.record("1.2.3.4", "Mozilla/5.0", "New Name")
	list = d.list()
	if len(list) != 1 {
		t.Fatalf("want 1 device after rename, got %d", len(list))
	}
	if got := list[0]["name"]; got != "New Name" {
		t.Fatalf("name after rename = %v, want New Name", got)
	}
	if got := list[0]["count"]; got != int64(2) {
		t.Fatalf("count = %v, want 2", got)
	}
}

func TestDeviceRegistryNameMax80(t *testing.T) {
	d := newDeviceRegistry()
	long := strings.Repeat("a", 100)
	d.record("1.2.3.4", "UA", long)
	got := d.list()[0]["name"].(string)
	if len(got) != 80 {
		t.Fatalf("name length = %d, want 80", len(got))
	}
}

func TestDeviceRegistrySkipEmptyIP(t *testing.T) {
	d := newDeviceRegistry()
	d.record("", "UA", "Name")
	if len(d.list()) != 0 {
		t.Fatalf("empty IP should not be recorded")
	}
}
