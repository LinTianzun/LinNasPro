package main

// ============================================================
//  对话空间交互态:表情回应 / 收藏 / 置顶 / 撤回 / 删除撤销 / 会话标记
//  - 全部落 space.db,Web 与 Android 行为一致,刷新与换设备不丢失;
//  - 每条消息操作校验 owner 归属 + 会话成员身份,避免越权;
//  - 变更通过 SSE publishSpaceConvEvent 广播给会话全体成员。
// ============================================================

import (
	"database/sql"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"
)

// spaceMsgRef 是消息类请求的公共字段。
type spaceMsgRef struct {
	Conv string `json:"conv"`
	Seq  int64  `json:"seq"`
}

// spaceMsgRefOK 校验引用并归一化 convID;返回 (convID, owner, deviceID, ok)。
func (s *Server) spaceMsgRefOK(w http.ResponseWriter, r *http.Request, ref spaceMsgRef) (string, string, string, *spaceStore, bool) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return "", "", "", nil, false
	}
	if ref.Seq <= 0 {
		writeErr(w, http.StatusBadRequest, "消息序号无效")
		return "", "", "", nil, false
	}
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID
	if ok, cerr := sp.convMemberDevice(ref.Conv, owner, deviceID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return "", "", "", nil, false
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return "", "", "", nil, false
	}
	return spaceNormConvID(ref.Conv, owner), owner, deviceID, sp, true
}

// spaceLoadMsg 读取一条消息并校验其归属与所在会话。
func spaceLoadMsg(sp *spaceStore, seq int64, convID, owner string) (spaceMessage, error) {
	var m spaceMessage
	if err := sp.db.QueryRow(`SELECT `+spaceMessageColumns+` FROM space_messages WHERE seq = ?`, seq).
		Scan(scanTargets(&m)...); err != nil {
		return spaceMessage{}, err
	}
	if err := decodeSpaceMessageFlags(&m); err != nil {
		return spaceMessage{}, err
	}
	var c, o string
	if err := sp.db.QueryRow(`SELECT conv_id, owner FROM space_messages WHERE seq = ?`, seq).Scan(&c, &o); err != nil {
		return spaceMessage{}, err
	}
	if o != owner || c != convID {
		return spaceMessage{}, errSpaceConvForbidden
	}
	return m, nil
}

// handleSpaceStar POST /api/space/messages/star {conv, seq, starred}
func (s *Server) handleSpaceStar(w http.ResponseWriter, r *http.Request) {
	var req struct {
		spaceMsgRef
		Starred bool `json:"starred"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	convID, owner, _, sp, ok := s.spaceMsgRefOK(w, r, req.spaceMsgRef)
	if !ok {
		return
	}
	if _, err := spaceLoadMsg(sp, req.Seq, convID, owner); err != nil {
		spaceWriteMsgErr(w, err)
		return
	}
	flag := 0
	if req.Starred {
		flag = 1
	}
	if _, err := sp.db.Exec(`UPDATE space_messages SET starred = ? WHERE seq = ?`, flag, req.Seq); err != nil {
		writeErr(w, http.StatusInternalServerError, "更新收藏失败: "+err.Error())
		return
	}
	m, err := sp.messageBySeq(req.Seq)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败: "+err.Error())
		return
	}
	s.applySpaceAliases([]spaceMessage{m})
	s.publishSpaceConvEvent(sp, req.Conv, owner, "message", req.Seq)
	writeJSON(w, http.StatusOK, m)
}

// handleSpacePin POST /api/space/messages/pin {conv, seq, pinned}
// 同一会话只允许一条置顶消息;置顶新消息会清掉旧置顶。
func (s *Server) handleSpacePin(w http.ResponseWriter, r *http.Request) {
	var req struct {
		spaceMsgRef
		Pinned bool `json:"pinned"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	convID, owner, deviceID, sp, ok := s.spaceMsgRefOK(w, r, req.spaceMsgRef)
	if !ok {
		return
	}
	if _, err := spaceLoadMsg(sp, req.Seq, convID, owner); err != nil {
		spaceWriteMsgErr(w, err)
		return
	}
	tx, err := sp.db.Begin()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "开启事务失败")
		return
	}
	defer func() { _ = tx.Rollback() }()
	if req.Pinned {
		if convID == "" {
			if _, err := tx.Exec(`UPDATE space_messages SET pinned = 0 WHERE owner = ? AND conv_id = '' AND pinned = 1`, owner); err != nil {
				writeErr(w, http.StatusInternalServerError, "清除旧置顶失败")
				return
			}
		} else {
			if _, err := tx.Exec(`UPDATE space_messages SET pinned = 0 WHERE conv_id = ? AND pinned = 1`, convID); err != nil {
				writeErr(w, http.StatusInternalServerError, "清除旧置顶失败")
				return
			}
		}
	}
	flag := 0
	if req.Pinned {
		flag = 1
	}
	if _, err := tx.Exec(`UPDATE space_messages SET pinned = ? WHERE seq = ?`, flag, req.Seq); err != nil {
		writeErr(w, http.StatusInternalServerError, "更新置顶失败")
		return
	}
	if err := tx.Commit(); err != nil {
		writeErr(w, http.StatusInternalServerError, "提交失败")
		return
	}
	m, err := sp.messageBySeq(req.Seq)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败")
		return
	}
	s.applySpaceAliases([]spaceMessage{m})
	s.publishSpaceConvEvent(sp, req.Conv, owner, "message", req.Seq)
	_ = deviceID
	writeJSON(w, http.StatusOK, m)
}

// handleSpaceReaction POST /api/space/messages/reaction {conv, seq, emoji, add}
// 按设备去重:同一设备对同一 emoji 只有一次回应,重复点击即取消。
func (s *Server) handleSpaceReaction(w http.ResponseWriter, r *http.Request) {
	var req struct {
		spaceMsgRef
		Emoji string `json:"emoji"`
		Add   bool   `json:"add"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	req.Emoji = strings.TrimSpace(req.Emoji)
	if req.Emoji == "" || len([]rune(req.Emoji)) > 8 {
		writeErr(w, http.StatusBadRequest, "表情无效")
		return
	}
	convID, owner, deviceID, sp, ok := s.spaceMsgRefOK(w, r, req.spaceMsgRef)
	if !ok {
		return
	}
	m, err := spaceLoadMsg(sp, req.Seq, convID, owner)
	if err != nil {
		spaceWriteMsgErr(w, err)
		return
	}
	rs := m.Reactions
	idx := -1
	for i := range rs {
		if rs[i].Emoji == req.Emoji {
			idx = i
			break
		}
	}
	if idx < 0 {
		if req.Add {
			rs = append(rs, spaceReaction{Emoji: req.Emoji, Devices: []string{deviceID}})
		}
	} else {
		if req.Add {
			// add=true 幂等:同一设备已回应过就不重复计数(toggle 由客户端显式传 add=false)。
			found := false
			for _, d := range rs[idx].Devices {
				if d == deviceID {
					found = true
					break
				}
			}
			if !found {
				rs[idx].Devices = append(rs[idx].Devices, deviceID)
			}
		} else {
			devs := rs[idx].Devices[:0]
			for _, d := range rs[idx].Devices {
				if d != deviceID {
					devs = append(devs, d)
				}
			}
			rs[idx].Devices = devs
			// 无人回应时移除该 emoji。
			if len(devs) == 0 {
				rs = append(rs[:idx], rs[idx+1:]...)
			}
		}
	}
	encoded := encodeSpaceReactions(rs)
	if _, err := sp.db.Exec(`UPDATE space_messages SET reactions = ? WHERE seq = ?`, encoded, req.Seq); err != nil {
		writeErr(w, http.StatusInternalServerError, "更新表情回应失败")
		return
	}
	out, err := sp.messageBySeq(req.Seq)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败")
		return
	}
	s.publishSpaceConvEvent(sp, req.Conv, owner, "message", req.Seq)
	writeJSON(w, http.StatusOK, out)
}

// handleSpaceRecall POST /api/space/messages/recall {conv, seq}
// 仅发送者本人、2 分钟内可撤回;撤回是软标记,5 分钟内可用 restore 撤销。
func (s *Server) handleSpaceRecall(w http.ResponseWriter, r *http.Request) {
	var req spaceMsgRef
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	convID, owner, _, sp, ok := s.spaceMsgRefOK(w, r, req)
	if !ok {
		return
	}
	m, err := spaceLoadMsg(sp, req.Seq, convID, owner)
	if err != nil {
		spaceWriteMsgErr(w, err)
		return
	}
	if m.Sender != currentUserName(r) {
		writeErr(w, http.StatusForbidden, "只能撤回自己发送的消息")
		return
	}
	if time.Now().Unix()-m.Created > int64((2*time.Minute)/time.Second) {
		writeErr(w, http.StatusBadRequest, "超过 2 分钟无法撤回")
		return
	}
	if m.Deleted {
		writeErr(w, http.StatusBadRequest, "消息已删除")
		return
	}
	if _, err := sp.db.Exec(`UPDATE space_messages SET recalled = 1, reactions = '', pinned = 0 WHERE seq = ?`, req.Seq); err != nil {
		writeErr(w, http.StatusInternalServerError, "撤回失败")
		return
	}
	s.publishSpaceConvEvent(sp, req.Conv, owner, "message", req.Seq)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "seq": req.Seq})
}

// handleSpaceSoftDelete POST /api/space/messages/soft-delete {conv, seq}
// 供「删除带撤销」使用:只打软删除标记,不清理附件,5 分钟内可用 restore 恢复。
// 原 /api/space/messages/delete 保持硬删除行为不变(兼容既有调用方与测试)。
func (s *Server) handleSpaceSoftDelete(w http.ResponseWriter, r *http.Request) {
	var req spaceMsgRef
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	convID, owner, _, sp, ok := s.spaceMsgRefOK(w, r, req)
	if !ok {
		return
	}
	if _, err := spaceLoadMsg(sp, req.Seq, convID, owner); err != nil {
		spaceWriteMsgErr(w, err)
		return
	}
	if _, err := sp.db.Exec(`UPDATE space_messages SET deleted = 1, deleted_at = ?, pinned = 0, reactions = '' WHERE seq = ?`,
		time.Now().Unix(), req.Seq); err != nil {
		writeErr(w, http.StatusInternalServerError, "删除失败")
		return
	}
	s.publishSpaceConvEvent(sp, req.Conv, owner, "delete", req.Seq)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "seq": req.Seq, "undoUntil": time.Now().Add(spaceUndoWindow).Unix()})
}

// handleSpaceRestore POST /api/space/messages/restore {conv, seq}
// 撤销删除 / 撤回:软删除或撤回后 5 分钟内可恢复。
func (s *Server) handleSpaceRestore(w http.ResponseWriter, r *http.Request) {
	var req spaceMsgRef
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	convID, owner, _, sp, ok := s.spaceMsgRefOK(w, r, req)
	if !ok {
		return
	}
	var m spaceMessage
	if err := sp.db.QueryRow(`SELECT `+spaceMessageColumns+` FROM space_messages WHERE seq = ?`, req.Seq).
		Scan(scanTargets(&m)...); err != nil {
		spaceWriteMsgErr(w, err)
		return
	}
	if err := decodeSpaceMessageFlags(&m); err != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败")
		return
	}
	var c, o string
	if err := sp.db.QueryRow(`SELECT conv_id, owner FROM space_messages WHERE seq = ?`, req.Seq).Scan(&c, &o); err != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败")
		return
	}
	if o != owner || c != convID {
		writeErr(w, http.StatusForbidden, "无权操作该消息")
		return
	}
	if !m.Deleted && !m.Recalled {
		writeErr(w, http.StatusBadRequest, "消息无需撤销")
		return
	}
	// 软删除记录 deleted_at;撤回记录用 created 作为窗口起点。
	start := m.flagDeletedAt
	if start == 0 {
		var created int64
		if err := sp.db.QueryRow(`SELECT created FROM space_messages WHERE seq = ?`, req.Seq).Scan(&created); err == nil {
			start = created
		}
	}
	if time.Now().Unix()-start > int64(spaceUndoWindow/time.Second) {
		writeErr(w, http.StatusBadRequest, "超过撤销时限")
		return
	}
	if _, err := sp.db.Exec(`UPDATE space_messages SET deleted = 0, deleted_at = 0, recalled = 0 WHERE seq = ?`, req.Seq); err != nil {
		writeErr(w, http.StatusInternalServerError, "撤销失败")
		return
	}
	s.publishSpaceConvEvent(sp, req.Conv, owner, "message", req.Seq)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "seq": req.Seq})
}

// handleSpaceConvFlags POST /api/space/conversations/flags {conv, pinned?, unread?}
// unread=true 把会话标为未读(至少 1 条);false 则清除强制未读并按已读游标重算。
func (s *Server) handleSpaceConvFlags(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Conv   string `json:"conv"`
		Pinned *bool  `json:"pinned"`
		Unread *bool  `json:"unread"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID
	if ok, cerr := sp.convMemberDevice(req.Conv, owner, deviceID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	convID := spaceNormConvID(req.Conv, owner)
	// 读取当前值再按需更新,未提供的字段保持原样。
	var pinned, forced int64
	_ = sp.db.QueryRow(`SELECT pinned, forced_unread FROM space_conv_flags
		WHERE owner = ? AND device_id = ? AND conv_id = ?`, owner, deviceID, convID).Scan(&pinned, &forced)
	if req.Pinned != nil {
		if *req.Pinned {
			pinned = 1
		} else {
			pinned = 0
		}
	}
	if req.Unread != nil {
		if *req.Unread {
			forced = 1
		} else {
			forced = 0
		}
	}
	if _, err := sp.db.Exec(`INSERT INTO space_conv_flags(owner, device_id, conv_id, pinned, forced_unread, updated)
		VALUES(?, ?, ?, ?, ?, ?)
		ON CONFLICT(owner, device_id, conv_id) DO UPDATE SET
			pinned = excluded.pinned, forced_unread = excluded.forced_unread, updated = excluded.updated`,
		owner, deviceID, convID, pinned, forced, time.Now().Unix()); err != nil {
		writeErr(w, http.StatusInternalServerError, "更新会话标记失败: "+err.Error())
		return
	}
	s.publishSpaceConvEvent(sp, req.Conv, owner, "conversation", 0)
	writeJSON(w, http.StatusOK, map[string]any{
		"conv": req.Conv, "pinned": pinned != 0, "unread": forced != 0,
	})
}

// handleSpaceMessageOne GET /api/space/message?seq=&conv=
// 供 SSE 交互事件定点刷新一条消息(收藏/置顶/表情/撤回的 seq 不变,after 游标拉不到)。
func (s *Server) handleSpaceMessageOne(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	seq, err := strconv.ParseInt(r.URL.Query().Get("seq"), 10, 64)
	if err != nil || seq <= 0 {
		writeErr(w, http.StatusBadRequest, "消息序号无效")
		return
	}
	owner := spaceOwner(r)
	conv := strings.TrimSpace(r.URL.Query().Get("conv"))
	if ok, cerr := sp.convMemberDevice(conv, owner, spaceDeviceOf(r).ID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	m, err := spaceLoadMsg(sp, seq, spaceNormConvID(conv, owner), owner)
	if err != nil {
		spaceWriteMsgErr(w, err)
		return
	}
	s.applySpaceAliases([]spaceMessage{m})
	writeJSON(w, http.StatusOK, m)
}

// spaceWriteMsgErr 把存储层错误映射为 HTTP 状态。
func spaceWriteMsgErr(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, sql.ErrNoRows), errors.Is(err, errSpaceForwardMissing):
		writeErr(w, http.StatusNotFound, "消息不存在")
	case errors.Is(err, errSpaceConvForbidden):
		writeErr(w, http.StatusForbidden, "无权操作该消息")
	default:
		writeErr(w, http.StatusInternalServerError, "操作失败: "+err.Error())
	}
}
