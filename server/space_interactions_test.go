package main

import (
	"encoding/json"
	"net/http"
	"testing"
)

// 读取一条交互消息(用 messageBySeq 拿到完整字段,含交互态)。
func interactionMsg(t *testing.T, s *Server, seq int64) spaceMessage {
	t.Helper()
	m, err := s.spaceStore().messageBySeq(seq)
	if err != nil {
		t.Fatalf("messageBySeq(%d): %v", seq, err)
	}
	return m
}

// 发送一条 self 会话消息,返回 seq。
func interactionSend(t *testing.T, s *Server, ses *Session, device, text string) int64 {
	t.Helper()
	rec := convDo(t, ses, http.MethodPost, "/api/space/messages",
		map[string]any{"text": text}, device, s.handleSpaceSend)
	if rec.Code != http.StatusOK {
		t.Fatalf("send status=%d body=%s", rec.Code, rec.Body.String())
	}
	var m spaceMessage
	if err := json.Unmarshal(rec.Body.Bytes(), &m); err != nil {
		t.Fatal(err)
	}
	return m.Seq
}

func TestSpaceStarPersists(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	seq := interactionSend(t, s, alice, "dev-a", "收藏我")

	rec := convDo(t, alice, http.MethodPost, "/api/space/messages/star",
		map[string]any{"seq": seq, "starred": true}, "dev-a", s.handleSpaceStar)
	if rec.Code != http.StatusOK {
		t.Fatalf("star status=%d body=%s", rec.Code, rec.Body.String())
	}
	if !interactionMsg(t, s, seq).Starred {
		t.Fatal("收藏后 starred 应为 true")
	}
	// 重新打开 store 前先确认列已落库:用另一条查询路径读回。
	var n int
	if err := s.spaceStore().db.QueryRow(`SELECT starred FROM space_messages WHERE seq = ?`, seq).Scan(&n); err != nil || n != 1 {
		t.Fatalf("starred 未落库: n=%d err=%v", n, err)
	}
	// 取消收藏。
	rec = convDo(t, alice, http.MethodPost, "/api/space/messages/star",
		map[string]any{"seq": seq, "starred": false}, "dev-a", s.handleSpaceStar)
	if rec.Code != http.StatusOK || interactionMsg(t, s, seq).Starred {
		t.Fatalf("取消收藏失败: status=%d", rec.Code)
	}
}

func TestSpacePinOnlyOnePerConv(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	a := interactionSend(t, s, alice, "dev-a", "置顶一")
	b := interactionSend(t, s, alice, "dev-a", "置顶二")

	for _, seq := range []int64{a, b} {
		rec := convDo(t, alice, http.MethodPost, "/api/space/messages/pin",
			map[string]any{"seq": seq, "pinned": true}, "dev-a", s.handleSpacePin)
		if rec.Code != http.StatusOK {
			t.Fatalf("pin(%d) status=%d body=%s", seq, rec.Code, rec.Body.String())
		}
	}
	if interactionMsg(t, s, a).Pinned {
		t.Fatal("置顶新消息后,旧消息应取消置顶")
	}
	if !interactionMsg(t, s, b).Pinned {
		t.Fatal("最新置顶消息应为 pinned")
	}
}

func TestSpaceReactionToggleByDevice(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	seq := interactionSend(t, s, alice, "dev-a", "回应我")

	add := func(device string, code int) {
		rec := convDo(t, alice, http.MethodPost, "/api/space/messages/reaction",
			map[string]any{"seq": seq, "emoji": "👍", "add": true}, device, s.handleSpaceReaction)
		if rec.Code != code {
			t.Fatalf("reaction device=%s status=%d want=%d body=%s", device, rec.Code, code, rec.Body.String())
		}
	}
	add("dev-a", http.StatusOK)
	add("dev-b", http.StatusOK)
	m := interactionMsg(t, s, seq)
	if len(m.Reactions) != 1 || m.Reactions[0].Emoji != "👍" || len(m.Reactions[0].Devices) != 2 {
		t.Fatalf("两个设备回应后应计数 2: %+v", m.Reactions)
	}
	// 同设备重复 add 不重复计数。
	add("dev-a", http.StatusOK)
	if got := len(interactionMsg(t, s, seq).Reactions[0].Devices); got != 2 {
		t.Fatalf("重复回应不应增加计数, got=%d", got)
	}
	// 取消(dev-a 用 add=false)。
	rec := convDo(t, alice, http.MethodPost, "/api/space/messages/reaction",
		map[string]any{"seq": seq, "emoji": "👍", "add": false}, "dev-a", s.handleSpaceReaction)
	if rec.Code != http.StatusOK {
		t.Fatalf("remove status=%d", rec.Code)
	}
	if got := len(interactionMsg(t, s, seq).Reactions[0].Devices); got != 1 {
		t.Fatalf("取消后应剩 1 个设备, got=%d", got)
	}
}

func TestSpaceRecallAndUndo(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	seq := interactionSend(t, s, alice, "dev-a", "撤回我")

	rec := convDo(t, alice, http.MethodPost, "/api/space/messages/recall",
		map[string]any{"seq": seq}, "dev-a", s.handleSpaceRecall)
	if rec.Code != http.StatusOK {
		t.Fatalf("recall status=%d body=%s", rec.Code, rec.Body.String())
	}
	if !interactionMsg(t, s, seq).Recalled {
		t.Fatal("撤回后 recalled 应为 true")
	}
	// 撤回后列表正文应替换为占位。
	rec = convDo(t, alice, http.MethodGet, "/api/space/messages", nil, "dev-a", s.handleSpaceMessages)
	var resp struct {
		Messages []spaceMessage `json:"messages"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatal(err)
	}
	found := false
	for _, m := range resp.Messages {
		if m.Seq == seq {
			found = true
			if m.Text != "该消息已撤回" {
				t.Fatalf("撤回正文应被替换, got=%q", m.Text)
			}
		}
	}
	if !found {
		t.Fatal("撤回消息仍应出现在列表(显示占位)")
	}
	// 撤销撤回。
	rec = convDo(t, alice, http.MethodPost, "/api/space/messages/restore",
		map[string]any{"seq": seq}, "dev-a", s.handleSpaceRestore)
	if rec.Code != http.StatusOK {
		t.Fatalf("restore status=%d body=%s", rec.Code, rec.Body.String())
	}
	if interactionMsg(t, s, seq).Recalled {
		t.Fatal("撤销后 recalled 应为 false")
	}
}

func TestSpaceSoftDeleteAndUndo(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	seq := interactionSend(t, s, alice, "dev-a", "删除撤销我")

	rec := convDo(t, alice, http.MethodPost, "/api/space/messages/soft-delete",
		map[string]any{"seq": seq}, "dev-a", s.handleSpaceSoftDelete)
	if rec.Code != http.StatusOK {
		t.Fatalf("soft-delete status=%d body=%s", rec.Code, rec.Body.String())
	}
	if !interactionMsg(t, s, seq).Deleted {
		t.Fatal("软删除后 deleted 应为 true")
	}
	// 列表不应再出现。
	rec = convDo(t, alice, http.MethodGet, "/api/space/messages", nil, "dev-a", s.handleSpaceMessages)
	var resp struct {
		Messages []spaceMessage `json:"messages"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatal(err)
	}
	for _, m := range resp.Messages {
		if m.Seq == seq {
			t.Fatal("软删除消息不应出现在列表")
		}
	}
	// 撤销删除。
	rec = convDo(t, alice, http.MethodPost, "/api/space/messages/restore",
		map[string]any{"seq": seq}, "dev-a", s.handleSpaceRestore)
	if rec.Code != http.StatusOK {
		t.Fatalf("restore status=%d body=%s", rec.Code, rec.Body.String())
	}
	if interactionMsg(t, s, seq).Deleted {
		t.Fatal("撤销后 deleted 应为 false")
	}
}

func TestSpaceConvFlagsPinAndUnread(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	seq := interactionSend(t, s, alice, "dev-a", "会话标记用")

	// 标为未读 + 置顶 self 会话。
	rec := convDo(t, alice, http.MethodPost, "/api/space/conversations/flags",
		map[string]any{"conv": "", "pinned": true, "unread": true}, "dev-a", s.handleSpaceConvFlags)
	if rec.Code != http.StatusOK {
		t.Fatalf("flags status=%d body=%s", rec.Code, rec.Body.String())
	}
	// 先读掉再标未读,验证 forced_unread 至少显示 1 条。
	convDo(t, alice, http.MethodPost, "/api/space/read",
		map[string]any{"seq": seq}, "dev-a", s.handleSpaceRead)

	rec = convDo(t, alice, http.MethodGet, "/api/space/conversations", nil, "dev-a", s.handleSpaceConversations)
	var resp struct {
		Items []spaceConversation `json:"items"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatal(err)
	}
	found := false
	for _, c := range resp.Items {
		if c.Kind == "self" {
			found = true
			if !c.Pinned {
				t.Fatal("self 会话应显示 pinned")
			}
			if c.Unread < 1 {
				t.Fatalf("标为未读后 unread 至少为 1, got=%d", c.Unread)
			}
		}
	}
	if !found {
		t.Fatal("会话列表应含 self 会话")
	}
}

func TestSpaceRecallRejectsOtherSender(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")
	seq := interactionSend(t, s, alice, "dev-a", "别人不能撤回")

	// bob 与 alice 没有共享会话,self 会话成员校验即失败。
	rec := convDo(t, bob, http.MethodPost, "/api/space/messages/recall",
		map[string]any{"seq": seq}, "dev-b", s.handleSpaceRecall)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("跨账号撤回应被拒绝, status=%d body=%s", rec.Code, rec.Body.String())
	}
}
