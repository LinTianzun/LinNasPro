package main

import (
	"net/http/httptest"
	"testing"
	"time"
)

// TestEnsureDefaultAdminAndPasswordChange 覆盖首次启动默认账号、改密后清除标记。
func TestEnsureDefaultAdminAndPasswordChange(t *testing.T) {
	dir := t.TempDir()
	a := newAuthStore(dir, 60)
	if a.PendingPasswordChange() {
		t.Fatal("全新 store 不应有待改密账号")
	}
	created, err := a.EnsureDefaultAdmin()
	if err != nil || !created {
		t.Fatalf("EnsureDefaultAdmin = %v, %v; want true, nil", created, err)
	}
	if a.UserCount() != 1 || !a.PendingPasswordChange() {
		t.Fatalf("默认账号状态不对: count=%d pending=%v", a.UserCount(), a.PendingPasswordChange())
	}
	// 再次调用不应重复创建。
	if created, _ := a.EnsureDefaultAdmin(); created {
		t.Fatal("已有用户时不应重复创建默认管理员")
	}

	sess, err := a.Login("admin", "admin", "10.0.0.1")
	if err != nil {
		t.Fatalf("默认密码应可登录: %v", err)
	}
	if !a.MustChangePasswordFor(sess.UserID) {
		t.Error("默认 admin 应带 mustChangePassword 标记")
	}
	if err := a.SetPassword(sess.UserID, "new-pass-123"); err != nil {
		t.Fatal(err)
	}
	if a.PendingPasswordChange() || a.MustChangePasswordFor(sess.UserID) {
		t.Error("改密后必须清除 mustChangePassword 标记")
	}
	if _, err := a.Login("admin", "admin", "10.0.0.2"); err == nil {
		t.Error("改密后旧密码不应再能登录")
	}
}

// TestSetupStatusAndComplete 覆盖向导状态的公开读取与完成标记。
func TestSetupStatusAndComplete(t *testing.T) {
	s := NewServer(&Config{DataDir: t.TempDir()})
	st := s.buildSetupStatus()
	if !st.NeedsSetup {
		t.Fatal("没有存储库且默认密码未改时应需要向导")
	}
	if st.Steps["library"].Done || st.Steps["account"].Done {
		t.Errorf("初始步骤状态不对: %#v", st.Steps)
	}

	// 状态接口免 token 可访问。
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest("GET", "/api/setup/status", nil))
	if rec.Code != 200 {
		t.Fatalf("GET /api/setup/status = %d, want 200", rec.Code)
	}

	// 无用户/无口令时按单机默认放行,完成标记应生效。
	rec = httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest("POST", "/api/setup/complete", nil))
	if rec.Code != 200 {
		t.Fatalf("POST /api/setup/complete = %d, want 200", rec.Code)
	}
	if !s.buildSetupStatus().Done {
		t.Fatal("完成后 Done 应为 true")
	}
	if s.buildSetupStatus().NeedsSetup {
		t.Fatal("完成后不再需要向导")
	}
}

// TestNotificationsAggregate 覆盖告警 / 索引错误 / 上传统计聚合。
func TestNotificationsAggregate(t *testing.T) {
	s := NewServer(&Config{DataDir: t.TempDir()})
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()
	s.index = ix

	s.alerts.Sync([]spaceAlert{{
		ID: "space:lib1:crit", Level: "warn", LibID: "lib1", Text: "存储空间不足", Active: true,
	}}, time.Now())
	s.content.setLastError("写入内容索引失败(/lib1/a.md): database disk image is malformed")

	resp := s.buildNotifications()
	// 升级后 unread 覆盖全部类型:磁盘 warn 告警 + 正文索引 error 各计 1 条未读。
	if resp.Unread != 2 {
		t.Errorf("unread=%d, want 2", resp.Unread)
	}
	var disk, indexErr bool
	for _, it := range resp.Items {
		switch {
		case it.Type == "disk" && it.Level == "warn":
			disk = true
		case it.Type == "index" && it.Level == "error":
			indexErr = true
		}
	}
	if !disk {
		t.Error("应包含磁盘/空间告警")
	}
	if !indexErr {
		t.Error("应包含正文索引错误通知")
	}

	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest("GET", "/api/notifications", nil))
	if rec.Code != 200 {
		t.Fatalf("GET /api/notifications = %d, want 200", rec.Code)
	}
}
