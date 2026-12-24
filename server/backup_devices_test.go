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
		Devices []map[string]any `json:"devices"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil {
		t.Fatalf("解析响应失败: %v", err)
	}
	if len(got.Devices) != 2 {
		t.Fatalf("设备数量应为 2,实际 %+v", got.Devices)
	}
	// 最近运行时间倒序
	if got.Devices[0]["id"] != "did-new" || got.Devices[1]["id"] != "did-old" {
		t.Fatalf("排序不正确: %+v", got.Devices)
	}
	if got.Devices[1]["name"] != "旧手机" || got.Devices[1]["uploaded"] != float64(3) || got.Devices[1]["keys"] != float64(12) {
		t.Fatalf("字段丢失: %+v", got.Devices[1])
	}
	if got.Devices[0]["enabled"] != false || got.Devices[0]["failed"] != float64(2) {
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

// ---- Phase 4:照片备份实时进度 + 远程暂停/重试 ----

// newBackupTaskTestServer 构造一个带 backupPrefs + tasks 的服务端,用于任务投影 / 控制指令测试。
func newBackupTaskTestServer(t *testing.T) *Server {
	t.Helper()
	dir := t.TempDir()
	s := &Server{backupPrefs: newBackupPrefsStore(dir)}
	s.tasks = newTaskManager(dir)
	s.taskHooks = map[TaskKind]func(*Task, string) bool{}
	registerPhotoBackupTaskHooks(s)
	return s
}

func TestBackupReportProjectsPhotoBackupTask(t *testing.T) {
	s := newBackupTaskTestServer(t)
	owner := playbackUserKey(httptest.NewRequest("GET", "/", nil)) // guest

	// 运行中增量上报(每 3 张一次)
	reportBackupDevice(t, s, "did-1", "手机", `{
		"dir":"/lib1/备份","enabled":true,"state":"running",
		"uploaded":3,"skipped":1,"total":10,"ranAt":1700000000}`)
	tid := backupTaskID("did-1")
	tk := s.tasks.get(owner, tid)
	if tk == nil {
		t.Fatal("运行中上报应创建 photo_backup 任务")
	}
	if tk.Kind != TaskKindPhotoBackup || tk.State != TaskRunning {
		t.Fatalf("kind/state = %s/%s, want photo_backup/running", tk.Kind, tk.State)
	}
	if tk.DeviceID != "did-1" || tk.DoneBytes != 4 || tk.TotalBytes != 10 {
		t.Fatalf("进度错误: device=%s done=%d total=%d", tk.DeviceID, tk.DoneBytes, tk.TotalBytes)
	}

	// 继续上报:进度前移
	reportBackupDevice(t, s, "did-1", "手机", `{
		"dir":"/lib1/备份","enabled":true,"state":"running",
		"uploaded":6,"skipped":2,"total":10,"ranAt":1700000010}`)
	if got := s.tasks.get(owner, tid).DoneBytes; got != 8 {
		t.Fatalf("增量后 done = %d, want 8", got)
	}

	// 结束上报:任务置 done
	reportBackupDevice(t, s, "did-1", "手机", `{
		"dir":"/lib1/备份","enabled":true,"state":"done",
		"uploaded":8,"skipped":2,"total":10,"ranAt":1700000020}`)
	if got := s.tasks.get(owner, tid).State; got != TaskDone {
		t.Fatalf("结束上报后任务应 done,实际 %s", got)
	}
}

func TestBackupReportFailedMarksTaskFailed(t *testing.T) {
	s := newBackupTaskTestServer(t)
	owner := playbackUserKey(httptest.NewRequest("GET", "/", nil))
	tid := backupTaskID("did-f")
	reportBackupDevice(t, s, "did-f", "手机", `{"enabled":true,"state":"running","uploaded":1,"total":5,"ranAt":1}`)
	reportBackupDevice(t, s, "did-f", "手机", `{"enabled":true,"state":"failed","result":"网络中断","uploaded":1,"total":5,"ranAt":2}`)
	if got := s.tasks.get(owner, tid).State; got != TaskFailed {
		t.Fatalf("失败上报后任务应 failed,实际 %s", got)
	}
}

func TestBackupTaskPauseWritesDeviceControl(t *testing.T) {
	s := newBackupTaskTestServer(t)
	owner := playbackUserKey(httptest.NewRequest("GET", "/", nil))
	reportBackupDevice(t, s, "did-p", "手机", `{"enabled":true,"state":"running","uploaded":2,"total":9,"ranAt":1}`)
	tid := backupTaskID("did-p")
	// 任务中心请求暂停 → 写入 device.Control=paused(owner 与上报一致,均为 guest)
	preq := httptest.NewRequest("POST", "/api/tasks/pause?id="+tid, nil)
	prec := httptest.NewRecorder()
	s.handleTaskPause(prec, preq)
	if prec.Code != 200 {
		t.Fatalf("pause 失败: %s", prec.Body.String())
	}
	ctrl, _, ok := s.backupPrefs.deviceControl(owner, "did-p")
	if !ok || ctrl != "paused" {
		t.Fatalf("pause 应写 device.Control=paused,实际 %q (ok=%v)", ctrl, ok)
	}
	// resume → resume
	rreq := httptest.NewRequest("POST", "/api/tasks/resume?id="+tid, nil)
	rrec := httptest.NewRecorder()
	s.handleTaskResume(rrec, rreq)
	if rrec.Code != 200 {
		t.Fatalf("resume 失败: %s", rrec.Body.String())
	}
	if ctrl, _, _ := s.backupPrefs.deviceControl(owner, "did-p"); ctrl != "resume" {
		t.Fatalf("resume 应写 device.Control=resume,实际 %q", ctrl)
	}
}

func TestBackupCommandReturnsControl(t *testing.T) {
	s := newBackupTaskTestServer(t)
	owner := playbackUserKey(httptest.NewRequest("GET", "/", nil))
	reportBackupDevice(t, s, "did-c", "手机", `{"enabled":true,"state":"running","uploaded":1,"total":5,"ranAt":1}`)

	// 初始无指令
	rec := httptest.NewRecorder()
	s.handleBackupCommand(rec, httptest.NewRequest("GET", "/api/backup/command?deviceId=did-c", nil))
	var got struct {
		Control string `json:"control"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &got)
	if got.Control != "" {
		t.Fatalf("初始应无指令,实际 %q", got.Control)
	}

	// 下发 pause 后命令端点返回 paused
	s.backupPrefs.setDeviceControl(owner, "did-c", "paused")
	rec = httptest.NewRecorder()
	s.handleBackupCommand(rec, httptest.NewRequest("GET", "/api/backup/command?deviceId=did-c", nil))
	if rec.Code != 200 {
		t.Fatalf("command 失败: %d %s", rec.Code, rec.Body.String())
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &got)
	if got.Control != "paused" {
		t.Fatalf("应返回 paused,实际 %q", got.Control)
	}

	// 未知设备 → 404
	rec = httptest.NewRecorder()
	s.handleBackupCommand(rec, httptest.NewRequest("GET", "/api/backup/command?deviceId=nope", nil))
	if rec.Code != 404 {
		t.Fatalf("未知设备应 404,实际 %d", rec.Code)
	}
}

func TestBackupTaskTitleFollowsDeviceDisplayName(t *testing.T) {
	s := taskTestServer(t)
	s.devices.record("127.0.0.1", "LinNasPro/1.0", "RMX5010", "did-title")
	s.devices.update(deviceRegistryID("did-title"), "我的主力机", false)
	reportBackupDevice(t, s, "did-title", "RMX5010", `{"dir":"/lib1/备份","enabled":true,"state":"running","uploaded":2,"total":5,"ranAt":1}`)
	list := decodeTaskList(t, doTaskReq(s, s.handleTaskList, "GET", "/api/tasks", "", nil))
	if len(list) != 1 || list[0].Kind != TaskKindPhotoBackup {
		t.Fatalf("应有一条备份任务: %+v", list)
	}
	if list[0].Title != "我的主力机" {
		t.Fatalf("备份任务名应取设备管理别名,实际 %q", list[0].Title)
	}
	// 设备管理里改名后,不重新上报也应立即反映到任务列表。
	s.devices.update(deviceRegistryID("did-title"), "客厅备用机", false)
	list = decodeTaskList(t, doTaskReq(s, s.handleTaskList, "GET", "/api/tasks", "", nil))
	if list[0].Title != "客厅备用机" {
		t.Fatalf("改别名后任务列表应同步新名称,实际 %q", list[0].Title)
	}
}

func TestBackupTaskTitleFallsBackToReportedName(t *testing.T) {
	s := taskTestServer(t)
	reportBackupDevice(t, s, "did-plain", "手机", `{"dir":"/lib1/备份","enabled":true,"state":"running","uploaded":1,"total":3,"ranAt":1}`)
	list := decodeTaskList(t, doTaskReq(s, s.handleTaskList, "GET", "/api/tasks", "", nil))
	if len(list) != 1 || list[0].Title != "手机" {
		t.Fatalf("没有别名时应显示设备上报名,实际 %+v", list)
	}
}

func TestBackupDevicesMergeAndAlias(t *testing.T) {
	dir := t.TempDir()
	s := &Server{backupPrefs: newBackupPrefsStore(dir), devices: newDeviceRegistry(dir)}
	// 同一台手机重装 / 系统多开:两个设备 ID、同一机型名 → 展示层合并为一条。
	reportBackupDevice(t, s, "id-aaa", "RMX5010", `{"dir":"/lib1/备份","enabled":true,"uploaded":3,"keys":10,"ranAt":1700000000}`)
	reportBackupDevice(t, s, "id-bbb", "RMX5010", `{"dir":"/lib1/备份","enabled":true,"uploaded":5,"keys":20,"ranAt":1700000100}`)
	// 设备管理里给 id-aaa 设了别名 → 优先显示别名。
	s.devices.record("127.0.0.1", "LinNasPro/1.0", "RMX5010", "id-aaa")
	s.devices.update(deviceRegistryID("id-aaa"), "我的手机", false)

	rec := httptest.NewRecorder()
	s.handleBackupDevices(rec, httptest.NewRequest("GET", "/api/backup/devices", nil))
	var got struct {
		Devices []map[string]any `json:"devices"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil {
		t.Fatalf("解析响应失败: %v", err)
	}
	if len(got.Devices) != 1 {
		t.Fatalf("同机型设备应合并为 1 条,实际 %d: %+v", len(got.Devices), got.Devices)
	}
	d := got.Devices[0]
	if d["alias"] != "我的手机" {
		t.Fatalf("应显示设备管理别名: %+v", d)
	}
	if d["uploaded"] != float64(8) || d["keys"] != float64(30) || d["ranAt"] != float64(1700000100) {
		t.Fatalf("合并后计数/时间不正确: %+v", d)
	}
	// 原始记录保持两条,删除主 ID 只清一条(合并只影响展示)。
	raw := s.backupPrefs.devices("guest")
	if len(raw) != 2 {
		t.Fatalf("原始记录不应被合并: %+v", raw)
	}
}
