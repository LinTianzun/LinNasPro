package main

import (
	"encoding/json"
	"errors"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// TestBackupDrillSchedulingStateMachine 覆盖演练调度的判定状态机(now 可注入):
// 无成功快照 / 从未演练 / 未到周期 / 已到周期 / 关闭 / 越界夹紧。
func TestBackupDrillSchedulingStateMachine(t *testing.T) {
	s := backupTestServer(t)
	s.cfg.BackupEnabled = true
	s.cfg.BackupDrillDays = 7
	now := time.Now()

	// 没有成功快照:没东西可校验,不演练。
	if s.drillDue(now) {
		t.Fatal("没有成功备份时不应演练")
	}

	// 有成功快照、从未演练:首次到期。
	s.backup.runs = []backupRun{{OK: true, FinishedAt: now.Add(-time.Hour).Unix(), File: "x.lnbak"}}
	if !s.drillDue(now) {
		t.Fatal("有成功快照且从未演练时应到期")
	}

	// 24 小时前刚演练过:未满 7 天,不到期。
	s.backup.lastDrillRes = &backupDrillResult{OK: true, FinishedAt: now.Add(-24 * time.Hour).Unix()}
	if s.drillDue(now) {
		t.Fatal("距上次演练不足 7 天不应到期")
	}

	// 8 天后:到期。
	if !s.drillDue(now.Add(8 * 24 * time.Hour)) {
		t.Fatal("超过周期应到期")
	}

	// 关闭(0):永不演练。
	s.cfg.BackupDrillDays = 0
	if s.drillDue(now.Add(30 * 24 * time.Hour)) {
		t.Fatal("关闭演练后不应到期")
	}

	// 非法大值按 maxBackupDrillDays(30) 夹紧。
	s.cfg.BackupDrillDays = 99
	s.backup.lastDrillRes = &backupDrillResult{OK: true, FinishedAt: now.Unix()}
	if s.drillDue(now.Add(29 * 24 * time.Hour)) {
		t.Fatal("夹紧到 30 天内不应到期")
	}
	if !s.drillDue(now.Add(30 * 24 * time.Hour)) {
		t.Fatal("达到夹紧上限 30 天应到期")
	}
}

// TestBackupDrillRunsVerifyAndRecords 覆盖一次演练的执行:复用校验函数、
// 记录最近演练结果、成功=info、失败=warn(含原因)、不一致=失败。
func TestBackupDrillRunsVerifyAndRecords(t *testing.T) {
	s := backupTestServer(t)
	s.cfg.BackupEnabled = true
	s.cfg.BackupDrillDays = 7
	now := time.Now()
	s.backup.runs = []backupRun{{OK: true, FinishedAt: now.Unix(), File: "linnas-backup-test.lnbak"}}

	calledPath := ""
	s.backup.verifyFn = func(path, password string) (*backupVerifyReport, error) {
		calledPath = path
		return &backupVerifyReport{OK: true, Files: 3, Checked: 3}, nil
	}
	res := s.backup.runDrill(s, now)
	if !res.OK || res.Files != 3 || res.Checked != 3 {
		t.Fatalf("unexpected drill result: %+v", res)
	}
	if !strings.Contains(calledPath, "linnas-backup-test.lnbak") {
		t.Fatalf("校验函数未收到归档路径: %q", calledPath)
	}
	last := s.backup.lastDrill()
	if last == nil || !last.OK || last.File != "linnas-backup-test.lnbak" {
		t.Fatalf("演练结果未记录: %+v", last)
	}
	// 成功在 1 小时内 -> 一条 info。
	if a := s.backupDrillAlerts(); len(a) != 1 || a[0].ID != "backup:drill-ok" || a[0].Level != "info" {
		t.Fatalf("期望 drill-ok info, 得到 %+v", a)
	}

	// 失败路径:校验报错 -> warn,文案含原因。
	s.backup.verifyFn = func(path, password string) (*backupVerifyReport, error) {
		return nil, errors.New("归档损坏")
	}
	res = s.backup.runDrill(s, time.Now())
	if res.OK || !strings.Contains(res.Error, "归档损坏") {
		t.Fatalf("unexpected failure result: %+v", res)
	}
	a := s.backupDrillAlerts()
	if len(a) != 1 || a[0].ID != "backup:drill-failed" || a[0].Level != "warn" || !strings.Contains(a[0].Text, "归档损坏") {
		t.Fatalf("期望 drill-failed warn 含原因, 得到 %+v", a)
	}

	// 报告 OK=false(存在不一致)-> 失败。
	s.backup.verifyFn = func(path, password string) (*backupVerifyReport, error) {
		return &backupVerifyReport{OK: false, Mismatches: []string{"a.bin"}}, nil
	}
	res = s.backup.runDrill(s, time.Now())
	if res.OK || !strings.Contains(res.Error, "a.bin") {
		t.Fatalf("期望不一致失败, 得到 %+v", res)
	}
}

// TestBackupDrillAlertsDedup 覆盖告警去重:反复计算只有一条;
// 通过 alert store 合并两次仍只有一条;成功 info 超过 1 小时后消失。
func TestBackupDrillAlertsDedup(t *testing.T) {
	s := backupTestServer(t)
	s.cfg.BackupEnabled = true

	// 关闭演练时不产生演练告警。
	s.cfg.BackupDrillDays = 0
	s.backup.lastDrillRes = &backupDrillResult{OK: false, Error: "x", FinishedAt: time.Now().Unix()}
	if a := s.backupDrillAlerts(); len(a) != 0 {
		t.Fatalf("演练关闭时不应有告警: %+v", a)
	}

	s.cfg.BackupDrillDays = 7
	s.backup.lastDrillRes = &backupDrillResult{OK: false, Error: "共享不可读", FinishedAt: time.Now().Unix()}
	a1 := s.backupDrillAlerts()
	a2 := s.backupDrillAlerts()
	if len(a1) != 1 || len(a2) != 1 || a1[0].ID != "backup:drill-failed" {
		t.Fatalf("unexpected drill failure alerts: %+v / %+v", a1, a2)
	}
	// 告警 store 按 ID 合并:连续两次 Sync 同一条(同 ID)只保留 1 条,不会刷屏。
	st := newAlertStore(t.TempDir())
	now := time.Now()
	st.Sync([]spaceAlert{{ID: a1[0].ID, Level: a1[0].Level, Text: a1[0].Text}}, now)
	st.Sync([]spaceAlert{{ID: a2[0].ID, Level: a2[0].Level, Text: a2[0].Text}}, now.Add(time.Minute))
	if got := st.List(); len(got) != 1 {
		t.Fatalf("告警去重失败,期望 1 条,实际 %d: %+v", len(got), got)
	}

	// 成功 1 小时内 -> 一条 info;超过 1 小时 -> 不再出现(1 小时内不重复刷)。
	s.backup.lastDrillRes = &backupDrillResult{OK: true, Files: 2, FinishedAt: time.Now().Unix()}
	if a := s.backupDrillAlerts(); len(a) != 1 || a[0].ID != "backup:drill-ok" || a[0].Level != "info" {
		t.Fatalf("unexpected drill ok alert: %+v", a)
	}
	s.backup.lastDrillRes = &backupDrillResult{OK: true, Files: 2, FinishedAt: time.Now().Add(-2 * time.Hour).Unix()}
	if a := s.backupDrillAlerts(); len(a) != 0 {
		t.Fatalf("超过 1 小时的成功通知应消失,得到 %+v", a)
	}
}

// TestMaybeRunScheduledDrillTriggers 用注入的校验函数验证「到点触发→后台执行→结果落库」。
func TestMaybeRunScheduledDrillTriggers(t *testing.T) {
	s := backupTestServer(t)
	s.cfg.BackupEnabled = true
	s.cfg.BackupDrillDays = 7
	s.backup.runs = []backupRun{{OK: true, FinishedAt: time.Now().Unix(), File: "x.lnbak"}}

	done := make(chan struct{})
	s.backup.verifyFn = func(path, password string) (*backupVerifyReport, error) {
		close(done)
		return &backupVerifyReport{OK: true, Files: 1, Checked: 1}, nil
	}
	if !s.maybeRunScheduledDrill(time.Now()) {
		t.Fatal("到点应触发演练")
	}
	select {
	case <-done:
	case <-time.After(3 * time.Second):
		t.Fatal("演练未在 3 秒内执行")
	}
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		if ld := s.backup.lastDrill(); ld != nil && ld.OK {
			for s.backup.drillIsRunning() && time.Now().Before(deadline) {
				time.Sleep(5 * time.Millisecond)
			}
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatal("演练结果未记录")
}

// TestBackupStatusIncludesDrillFields 确认 /api/system/backup/status 下发新增字段,
// 且是附加键(不影响老字段)。
func TestBackupStatusIncludesDrillFields(t *testing.T) {
	s := backupTestServer(t)
	s.cfg.BackupEnabled = true
	s.cfg.BackupDrillDays = 7
	s.backup.runs = []backupRun{{OK: true, FinishedAt: time.Now().Unix(), File: "x.lnbak", Files: 1}}
	s.backup.lastDrillRes = &backupDrillResult{OK: true, Files: 1, Checked: 1, FinishedAt: time.Now().Unix()}

	rec := httptest.NewRecorder()
	req := httptest.NewRequest("GET", "/api/system/backup/status", nil)
	s.handleBackupStatus(rec, req)
	if rec.Code != 200 {
		t.Fatalf("status=%d body=%s", rec.Code, rec.Body.String())
	}
	var body map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("响应不是合法 JSON: %v", err)
	}
	for _, k := range []string{"drillDays", "lastDrill", "lastDrillAt", "lastDrillOK", "lastDrillError", "nextDrillAt", "drillRunning"} {
		if _, ok := body[k]; !ok {
			t.Fatalf("响应缺少新字段 %q: %v", k, body)
		}
	}
	if body["lastDrillOK"] != true {
		t.Fatalf("lastDrillOK=%v, want true", body["lastDrillOK"])
	}
	// 老字段仍然存在(向后兼容)。
	if _, ok := body["lastSuccessAt"]; !ok {
		t.Fatal("响应丢失老字段 lastSuccessAt")
	}
}
