package main

import (
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// newNotifyTestServer 构造一个带 3 条磁盘 warn 告警 + 1 条正文索引 error 的测试服务端,
// 共 4 条全类型通知、全部未读(便于验证 unread / 过滤 / 分页)。
func newNotifyTestServer(t *testing.T) (*Server, string) {
	t.Helper()
	dir := t.TempDir()
	s := NewServer(&Config{DataDir: dir})
	s.alerts.Sync([]spaceAlert{
		{ID: "space:lib1:crit", Level: "warn", LibID: "lib1", Text: "「H盘」可用空间不足 3%"},
		{ID: "space:lib2:crit", Level: "warn", LibID: "lib2", Text: "「I盘」可用空间不足 3%"},
		{ID: "space:lib3:warn", Level: "warn", LibID: "lib3", Text: "「J盘」可用空间不足 10%"},
	}, time.Now())
	s.content.setLastError("写入内容索引失败(/lib1/a.md): database disk image is malformed")
	return s, dir
}

func notifyGet(t *testing.T, s *Server, url string) notificationsResp {
	t.Helper()
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest("GET", url, nil))
	if rec.Code != 200 {
		t.Fatalf("GET %s = %d, want 200; body=%s", url, rec.Code, rec.Body.String())
	}
	var resp notificationsResp
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("解析 GET %s 响应失败: %v; body=%s", url, err, rec.Body.String())
	}
	return resp
}

func notifyAck(t *testing.T, s *Server, body string) (ok bool, unread int) {
	t.Helper()
	rec := httptest.NewRecorder()
	req := httptest.NewRequest("POST", "/api/notifications/ack", strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != 200 {
		t.Fatalf("POST /api/notifications/ack = %d, want 200; body=%s", rec.Code, rec.Body.String())
	}
	var out struct {
		Ok     bool `json:"ok"`
		Unread int  `json:"unread"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("解析 ack 响应失败: %v; body=%s", err, rec.Body.String())
	}
	return out.Ok, out.Unread
}

// TestNotificationsAckSingleAndAll 覆盖 ack 单条与 all=true。
func TestNotificationsAckSingleAndAll(t *testing.T) {
	s, _ := newNotifyTestServer(t)

	if resp := notifyGet(t, s, "/api/notifications"); resp.Unread != 4 {
		t.Fatalf("初始 unread=%d, want 4; items=%#v", resp.Unread, resp.Items)
	}

	// 单条 ack。
	ok, unread := notifyAck(t, s, `{"ids":["space:lib1:crit"]}`)
	if !ok {
		t.Error("ack 单条应返回 ok=true")
	}
	if unread != 3 {
		t.Errorf("ack 单条后 unread=%d, want 3", unread)
	}
	// 已读的那条 acked=true,且不计入未读;unread=1 只返回剩余 3 条未读。
	resp := notifyGet(t, s, "/api/notifications")
	if len(resp.Items) != 4 {
		t.Errorf("全部通知应为 4 条,得到 %d", len(resp.Items))
	}
	for _, it := range resp.Items {
		if it.ID == "space:lib1:crit" && !it.Acked {
			t.Error("被 ack 的条目 acked 应为 true")
		}
	}
	if got := len(notifyGet(t, s, "/api/notifications?unread=1").Items); got != 3 {
		t.Errorf("unread=1 应返回 3 条,得到 %d", got)
	}

	// all=true 清空未读。
	ok, unread = notifyAck(t, s, `{"all":true}`)
	if !ok || unread != 0 {
		t.Errorf("ack all 后 ok=%v unread=%d, want true/0", ok, unread)
	}
	for _, it := range notifyGet(t, s, "/api/notifications").Items {
		if !it.Acked {
			t.Errorf("ack all 后所有条目 acked 应为 true: %#v", it)
		}
	}
}

// TestNotificationsFilterByType 覆盖 type 过滤(单选 / 多选 / 未知值忽略)。
func TestNotificationsFilterByType(t *testing.T) {
	s, _ := newNotifyTestServer(t)

	disk := notifyGet(t, s, "/api/notifications?type=disk")
	if len(disk.Items) != 3 {
		t.Fatalf("type=disk 应返回 3 条,得到 %d", len(disk.Items))
	}
	for _, it := range disk.Items {
		if it.Type != "disk" {
			t.Errorf("type=disk 过滤后出现 type=%s", it.Type)
		}
	}
	// 未读数是全类型口径,不因 type 过滤而变。
	if disk.Unread != 4 {
		t.Errorf("type=disk 时 unread 仍应为全类型 4,得到 %d", disk.Unread)
	}

	index := notifyGet(t, s, "/api/notifications?type=index")
	if len(index.Items) != 1 || index.Items[0].Type != "index" {
		t.Fatalf("type=index 应只返回 1 条 index,得到 %#v", index.Items)
	}

	both := notifyGet(t, s, "/api/notifications?type=disk,index")
	if len(both.Items) != 4 {
		t.Errorf("type=disk,index 应返回 4 条,得到 %d", len(both.Items))
	}

	// 未知 type 被忽略,等价于不过滤。
	if got := len(notifyGet(t, s, "/api/notifications?type=bogus").Items); got != 4 {
		t.Errorf("未知 type 应忽略(返回全部 4 条),得到 %d", got)
	}
}

// TestNotificationsLimit 覆盖 limit 截断(含默认值与上限解析)。
func TestNotificationsLimit(t *testing.T) {
	s, _ := newNotifyTestServer(t)

	if got := len(notifyGet(t, s, "/api/notifications?limit=2").Items); got != 2 {
		t.Errorf("limit=2 应返回 2 条,得到 %d", got)
	}
	// limit 只截断 items,unread 仍是全量。
	if resp := notifyGet(t, s, "/api/notifications?limit=2"); resp.Unread != 4 {
		t.Errorf("limit 截断后 unread 仍应为 4,得到 %d", resp.Unread)
	}
	if got := len(notifyGet(t, s, "/api/notifications").Items); got != 4 {
		t.Errorf("默认 limit 应返回全部 4 条,得到 %d", got)
	}

	cases := map[string]int{
		"":      notificationLimitDefault,
		"abc":   notificationLimitDefault,
		"0":     notificationLimitDefault,
		"-5":    notificationLimitDefault,
		"5":     5,
		"999":   notificationLimitMax,
		"200":   notificationLimitMax,
		" 150 ": 150,
	}
	for raw, want := range cases {
		if got := parseNotificationLimit(raw); got != want {
			t.Errorf("parseNotificationLimit(%q)=%d, want %d", raw, got, want)
		}
	}
}

// TestNotificationAckStorePersistence 覆盖落盘、重载与原子写(写后 json.Unmarshal 校验)。
func TestNotificationAckStorePersistence(t *testing.T) {
	dir := t.TempDir()
	now := time.Unix(1700000000, 0)
	st := newNotificationAckStore(dir)
	if n := st.Ack(nil, now); n != 0 {
		t.Errorf("无 id 的 Ack 应返回 0,得到 %d", n)
	}
	if n := st.Ack([]string{"a", "b"}, now); n != 2 {
		t.Errorf("Ack 两条应返回 2,得到 %d", n)
	}
	if n := st.Ack([]string{"a"}, now.Add(time.Minute)); n != 0 {
		t.Errorf("重复 Ack 已读 id 应返回 0,得到 %d", n)
	}

	// 新建 store 从同一文件读回。
	st2 := newNotificationAckStore(dir)
	if !st2.IsAcked("a") || !st2.IsAcked("b") {
		t.Error("重新加载后 a/b 应为已读")
	}
	if st2.IsAcked("c") {
		t.Error("重新加载后不存在的 id 不应已读")
	}

	// 原子写:文件为完整合法 JSON,且没有残留 .tmp 半文件。
	path := filepath.Join(dir, "notifications.json")
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("读取 notifications.json 失败: %v", err)
	}
	var doc notificationAckDoc
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatalf("notifications.json 不是合法 JSON(可能写了半文件): %v; raw=%s", err, raw)
	}
	if doc.Acked["a"] == 0 || doc.SavedAt == 0 {
		t.Errorf("落盘内容不完整: %#v", doc)
	}
	if _, err := os.Stat(path + ".tmp"); !os.IsNotExist(err) {
		t.Errorf("原子写后不应残留 .tmp 文件,stat err=%v", err)
	}
}

// TestNotificationsAckUnknownIDIgnored 未知 id 与空 id 被忽略,不写入、不影响未读。
func TestNotificationsAckUnknownIDIgnored(t *testing.T) {
	s, dir := newNotifyTestServer(t)
	ok, unread := notifyAck(t, s, `{"ids":["does-not-exist",""]}`)
	if !ok || unread != 4 {
		t.Errorf("未知 id 的 ack 后 ok=%v unread=%d, want true/4", ok, unread)
	}
	if s.notifAcks.IsAcked("does-not-exist") {
		t.Error("未知 id 不应被记为已读")
	}
	raw, err := os.ReadFile(filepath.Join(dir, "notifications.json"))
	if err == nil && strings.Contains(string(raw), "does-not-exist") {
		t.Error("未知 id 不应写入 notifications.json")
	}

	// 重复 id 去重,只计一次。
	ok, unread = notifyAck(t, s, `{"ids":["space:lib1:crit","space:lib1:crit"]}`)
	if !ok || unread != 3 {
		t.Errorf("重复 id ack 后 ok=%v unread=%d, want true/3", ok, unread)
	}
}

// TestNotificationsAckPersistsAcrossReload ack 后新建 Server 从同一 DataDir 读回已读状态。
func TestNotificationsAckPersistsAcrossReload(t *testing.T) {
	s, dir := newNotifyTestServer(t)
	if _, unread := notifyAck(t, s, `{"ids":["space:lib1:crit"]}`); unread != 3 {
		t.Fatalf("ack 后 unread=%d, want 3", unread)
	}

	// 用同一 DataDir 重新构建服务端:告警与已读标记都从磁盘恢复。
	s2 := NewServer(&Config{DataDir: dir})
	s2.alerts.Sync([]spaceAlert{
		{ID: "space:lib1:crit", Level: "warn", LibID: "lib1", Text: "「H盘」可用空间不足 3%"},
		{ID: "space:lib2:crit", Level: "warn", LibID: "lib2", Text: "「I盘」可用空间不足 3%"},
		{ID: "space:lib3:warn", Level: "warn", LibID: "lib3", Text: "「J盘」可用空间不足 10%"},
	}, time.Now())
	s2.content.setLastError("正文索引失败")
	if resp := notifyGet(t, s2, "/api/notifications"); resp.Unread != 3 {
		t.Errorf("重新加载后 unread=%d, want 3(已读状态应持久化)", resp.Unread)
	}
	for _, it := range notifyGet(t, s2, "/api/notifications").Items {
		if it.ID == "space:lib1:crit" && !it.Acked {
			t.Error("重新加载后 space:lib1:crit 应仍为已读")
		}
	}
}
