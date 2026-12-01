package main

import (
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func reportBackupDevice(t *testing.T, s *Server, did, name, body string) {
	t.Helper()
	req := httptest.NewRequest("POST", "/api/backup/report", strings.NewReader(body))
	req.Header.Set("X-Device-Id", did)
	req.Header.Set("X-Device-Name", name)
	rec := httptest.NewRecorder()
	s.handleBackupReport(rec, req)
	if rec.Code != 200 {
		t.Fatalf("上报失败: %d %s", rec.Code, rec.Body.String())
	}
}

func TestBackupDeviceReportAndList(t *testing.T) {
	dir := t.TempDir()
	s := &Server{backupPrefs: newBackupPrefsStore(dir)}

	reportBackupDevice(t, s, "did-old", "旧手机", `{
		"dir":"/lib1/手机备份","enabled":true,"wifiOnly":true,
		"result":"本次上传 3 张,跳过 1 张,失败 0 张","uploaded":3,"skipped":1,"keys":12,"ranAt":1700000000}`)
	reportBackupDevice(t, s, "did-new", "新手机", `{
		"dir":"/lib1/新手机","enabled":false,"result":"本次上传 0 张","uploaded":0,"failed":2,"ranAt":1700000100}`)

	rec := httptest.NewRecorder()
	s.handleBackupDevices(rec, httptest.NewRequest("GET", "/api/backup/devices", nil))
	var got struct {
		Devices []backupDeviceStatus `json:"devices"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil {
		t.Fatalf("解析响应失败: %v", err)
	}
	if len(got.Devices) != 2 {
		t.Fatalf("设备数量应为 2,实际 %+v", got.Devices)
	}
	// 最近运行时间倒序
	if got.Devices[0].ID != "did-new" || got.Devices[1].ID != "did-old" {
		t.Fatalf("排序不正确: %+v", got.Devices)
	}
	if got.Devices[1].Name != "旧手机" || got.Devices[1].Uploaded != 3 || got.Devices[1].Keys != 12 {
		t.Fatalf("字段丢失: %+v", got.Devices[1])
	}
	if got.Devices[0].Enabled || got.Devices[0].Failed != 2 {
		t.Fatalf("状态不正确: %+v", got.Devices[0])
	}

	// 重新加载:模拟服务端重启后状态仍在。
	s2 := &Server{backupPrefs: newBackupPrefsStore(dir)}
	devices := s2.backupPrefs.devices("guest")
	if len(devices) != 2 || devices[0].ID != "did-new" {
		t.Fatalf("持久化未生效: %+v", devices)
	}
}

func TestBackupDeviceReportRejectsBadInput(t *testing.T) {
	s := &Server{backupPrefs: newBackupPrefsStore(t.TempDir())}

	// 既没有 X-Device-Id 也没有 body.deviceId
	rec := httptest.NewRecorder()
	s.handleBackupReport(rec, httptest.NewRequest("POST", "/api/backup/report", strings.NewReader(`{"enabled":true}`)))
	if rec.Code != 400 {
		t.Fatalf("缺少设备标识应被拒绝,实际 %d", rec.Code)
	}

	// 非法备份目录
	req := httptest.NewRequest("POST", "/api/backup/report", strings.NewReader(`{"dir":"../etc","enabled":true}`))
	req.Header.Set("X-Device-Id", "did-x")
	rec = httptest.NewRecorder()
	s.handleBackupReport(rec, req)
	if rec.Code != 400 {
		t.Fatalf("非法目录应被拒绝,实际 %d", rec.Code)
	}
}

func TestBackupDeviceDelete(t *testing.T) {
	s := &Server{backupPrefs: newBackupPrefsStore(t.TempDir())}
	reportBackupDevice(t, s, "did-1", "手机", `{"enabled":true}`)

	rec := httptest.NewRecorder()
	s.handleBackupDeviceDelete(rec, httptest.NewRequest(
		"POST", "/api/backup/devices/delete", strings.NewReader(`{"deviceId":"did-1"}`)))
	var got struct {
		OK      bool `json:"ok"`
		Removed bool `json:"removed"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil {
		t.Fatalf("解析响应失败: %v", err)
	}
	if !got.OK || !got.Removed || len(s.backupPrefs.devices("guest")) != 0 {
		t.Fatalf("删除失败: %+v", got)
	}

	// 再删一次:返回 ok 但 removed=false,不报错。
	rec = httptest.NewRecorder()
	s.handleBackupDeviceDelete(rec, httptest.NewRequest(
		"POST", "/api/backup/devices/delete", strings.NewReader(`{"deviceId":"did-1"}`)))
	if rec.Code != 200 {
		t.Fatalf("重复删除不应失败: %d", rec.Code)
	}
}

// 被「重复文件清理」移入回收站的照片,不应在下次相册备份时重新上传。
func TestBackupMatchesInTrash(t *testing.T) {
	root := t.TempDir()
	lib := Library{ID: "lib1", Path: root}
	s := &Server{cfg: &Config{Libraries: []Library{lib}}}
	td := trashDirForLib(lib)
	if err := os.MkdirAll(td, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(td, "20260101-010203-photo__photo.jpg"), make([]byte, 123), 0o644); err != nil {
		t.Fatal(err)
	}

	items := []BackupNameSize{
		{Name: "photo.jpg", Size: 123},
		{Name: "PHOTO.JPG", Size: 123}, // 大小写不敏感
		{Name: "photo.jpg", Size: 999}, // 大小不同,不是同一份
		{Name: "other.jpg", Size: 1},
	}
	existing := []bool{false, false, true, false}
	s.backupMatchesInTrash("lib1", items, existing)
	want := []bool{true, true, true, false}
	for i := range want {
		if existing[i] != want[i] {
			t.Fatalf("item %d (%s): got %v, want %v", i, items[i].Name, existing[i], want[i])
		}
	}

	// 只查请求指定的存储库。
	other := &Server{cfg: &Config{Libraries: []Library{{ID: "lib2", Path: t.TempDir()}}}}
	flags := []bool{false}
	other.backupMatchesInTrash("lib2", []BackupNameSize{{Name: "photo.jpg", Size: 123}}, flags)
	if flags[0] {
		t.Fatalf("不应把 lib1 回收站里的文件算到 lib2")
	}
}

func TestBackupDeviceLimitEvictsOldest(t *testing.T) {
	st := newBackupPrefsStore(t.TempDir())
	for i := 0; i < backupMaxDevices; i++ {
		id := "did-" + string(rune('a'+i%26)) + string(rune('a'+i/26))
		st.reportDevice("guest", backupDeviceStatus{ID: id, RanAt: int64(1700000000 + i)})
	}
	st.reportDevice("guest", backupDeviceStatus{ID: "did-latest", RanAt: 1700009999})
	if n := len(st.devices("guest")); n != backupMaxDevices {
		t.Fatalf("设备数量应保持上限 %d,实际 %d", backupMaxDevices, n)
	}
	for _, d := range st.devices("guest") {
		if d.ID == "did-aa" {
			t.Fatalf("最久未运行的设备应被淘汰: %+v", d)
		}
	}
}
