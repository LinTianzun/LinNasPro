package main

import (
	"archive/zip"
	"database/sql"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)


func (s *Server) currentSpaceStatus(st *spaceStore, r *http.Request) (spaceStatus, error) {
	owner := spaceOwner(r)
	return st.status(owner, spaceDeviceOf(r).ID, s.spaceQuotaBytes(), s.spaceMaxFileBytes(), s.cfg.SpaceRetentionDays)
}

// handleSpaceStatus GET /api/space/status — 未读角标、占用与当前策略。
func (s *Server) handleSpaceStatus(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	status, err := s.currentSpaceStatus(sp, r)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取对话空间状态失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, status)
}

// handleSpaceRead POST /api/space/read {seq} — 单调推进本机已读游标。
func (s *Server) handleSpaceRead(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Conv string `json:"conv"`
		Seq  int64  `json:"seq"`
	}
	if err := readJSON(r, &req); err != nil || req.Seq < 0 {
		writeErr(w, http.StatusBadRequest, "已读序号无效")
		return
	}
	owner := spaceOwner(r)
	conv := strings.TrimSpace(req.Conv)
	if ok, err := sp.convMemberDevice(conv, owner, spaceDeviceOf(r).ID); err != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+err.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	if err := sp.markReadConv(conv, owner, spaceDeviceOf(r).ID, req.Seq); err != nil {
		writeErr(w, http.StatusInternalServerError, "保存已读状态失败: "+err.Error())
		return
	}
	status, err := s.currentSpaceStatus(sp, r)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取未读状态失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, status)
}

// handleSpaceCleanup POST /api/space/cleanup {all:true};all=false 时按保留期清理。
func (s *Server) handleSpaceCleanup(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		All bool `json:"all"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	if !req.All && s.cfg.SpaceRetentionDays <= 0 {
		writeErr(w, http.StatusBadRequest, "尚未设置对话保留期")
		return
	}
	cutoff := time.Now().AddDate(0, 0, -s.cfg.SpaceRetentionDays)
	messages, atts, err := sp.cleanup(spaceOwner(r), cutoff, req.All)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "清理对话空间失败: "+err.Error())
		return
	}
	freed := sp.removeAttachmentFiles(atts)
	status, err := s.currentSpaceStatus(sp, r)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取清理后状态失败: "+err.Error())
		return
	}
	s.addAudit(r, auditActionSpaceCleanup, http.StatusOK,
		fmt.Sprintf("all=%t deletedMessages=%d deletedAttachments=%d freedBytes=%d", req.All, messages, len(atts), freed))
	writeJSON(w, http.StatusOK, map[string]any{
		"ok": true, "deletedMessages": messages, "deletedAttachments": len(atts),
		"freedBytes": freed, "status": status,
	})
}

// handleSpaceMessages GET /api/space/messages?after=&before=&limit=
func (s *Server) handleSpaceMessages(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	limit := spaceDefaultPage
	if v, err := strconv.Atoi(r.URL.Query().Get("limit")); err == nil && v > 0 {
		limit = v
	}
	after, _ := strconv.ParseInt(r.URL.Query().Get("after"), 10, 64)
	before, _ := strconv.ParseInt(r.URL.Query().Get("before"), 10, 64)
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID
	conv := strings.TrimSpace(r.URL.Query().Get("conv"))
	if ok, cerr := sp.convMemberDevice(conv, owner, deviceID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	query := strings.TrimSpace(r.URL.Query().Get("q"))
	starredOnly := r.URL.Query().Get("starred") == "1" || strings.EqualFold(r.URL.Query().Get("starred"), "true")
	if starredOnly && query == "" {
		msgs, serr := sp.listStarredConv(conv, owner, deviceID, limit)
		if serr != nil {
			writeErr(w, http.StatusInternalServerError, "读取收藏失败: "+serr.Error())
			return
		}
		latest, _ := sp.convLatest(conv, owner, deviceID)
		s.applySpaceAliases(msgs)
		writeJSON(w, http.StatusOK, map[string]any{
			"messages":   msgs,
			"latest":     latest,
			"starred":    true,
			"total":      len(msgs),
			"serverTime": time.Now().Unix(),
		})
		return
	}
	if query != "" {
		msgs, serr := sp.searchConv(conv, owner, deviceID, query, limit)
		if serr != nil {
			writeErr(w, http.StatusInternalServerError, "搜索消息失败: "+serr.Error())
			return
		}
		latest, _ := sp.convLatest(conv, owner, deviceID)
		s.applySpaceAliases(msgs)
		writeJSON(w, http.StatusOK, map[string]any{
			"messages":   msgs,
			"latest":     latest,
			"query":      query,
			"total":      len(msgs),
			"serverTime": time.Now().Unix(),
		})
		return
	}
	msgs, latest, err := sp.listConv(conv, owner, deviceID, after, before, limit)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败: "+err.Error())
		return
	}
	s.applySpaceAliases(msgs)
	writeJSON(w, http.StatusOK, map[string]any{
		"messages":   msgs,
		"latest":     latest,
		"serverTime": time.Now().Unix(),
	})
}

// handleSpaceSend POST /api/space/messages {text, clientId, attachments:[id]}
func (s *Server) handleSpaceSend(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Conv        string   `json:"conv"`
		Text        string   `json:"text"`
		ClientID    string   `json:"clientId"`
		Attachments []string `json:"attachments"`
		ReplyTo     int64    `json:"replyTo"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	text := strings.TrimSpace(req.Text)
	if utf8.RuneCountInString(text) > spaceMaxTextRunes {
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("文字消息不能超过 %d 字", spaceMaxTextRunes))
		return
	}
	if text == "" && len(req.Attachments) == 0 {
		writeErr(w, http.StatusBadRequest, "消息不能为空")
		return
	}
	if len(req.Attachments) > spaceMaxAttachments {
		writeErr(w, http.StatusBadRequest, "单条消息附件过多")
		return
	}
	if len(req.ClientID) > 128 {
		writeErr(w, http.StatusBadRequest, "clientId 过长")
		return
	}
	owner := spaceOwner(r)
	conv := strings.TrimSpace(req.Conv)
	if ok, cerr := sp.convMemberDevice(conv, owner, spaceDeviceOf(r).ID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	if ok, retry := sp.sendLimiter.allow(owner, time.Now()); !ok {
		writeJSON(w, http.StatusTooManyRequests, map[string]any{"error": "发送过于频繁", "retryAfter": retry})
		return
	}
	msg, err := sp.sendConv(spaceNormConvID(conv, owner), owner, text, currentUserName(r),
		strings.TrimSpace(req.ClientID), req.Attachments, spaceDeviceOf(r), req.ReplyTo)
	if errors.Is(err, errSpaceAttachmentBusy) || errors.Is(err, errSpaceReplyMissing) {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "发送失败: "+err.Error())
		return
	}
	s.publishSpaceConvEvent(sp, conv, owner, "message", msg.Seq)
	// 真实附件另存一份到用户指定的落盘目录(Windows 可见、不进 Nas 索引)。
	s.mirrorSpaceAttachments(sp, owner, msg.Attachments, spaceNormConvID(conv, owner))
	// 图片附件异步 OCR(装了 tesseract 才生效),结果写入正文索引供搜索命中。
	s.asyncOCRAttachments(sp, msg.Attachments)
	out := []spaceMessage{msg}
	s.applySpaceAliases(out)
	writeJSON(w, http.StatusOK, out[0])
}

// handleSpaceDelete POST /api/space/messages/delete
//   - 兼容旧请求 {seq:N}(按账号归属删除,不校验会话);
//   - 批量请求 {seqs:[..], conv:".."}(conv 可为空串,表示 self 会话):
//     逐条校验 owner + 会话成员后删除,返回 {ok:true, deleted:[seq]}。
func (s *Server) handleSpaceDelete(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Seq  int64   `json:"seq"`
		Seqs []int64 `json:"seqs"`
		Conv string  `json:"conv"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID

	batch := len(req.Seqs) > 0
	if batch && len(req.Seqs) > spaceMaxSeqsPerRequest {
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("单次最多处理 %d 条消息", spaceMaxSeqsPerRequest))
		return
	}
	if !batch && req.Seq <= 0 {
		writeErr(w, http.StatusBadRequest, "消息序号无效")
		return
	}

	// 旧单条协议:仅校验 owner(保持既有行为)。
	if !batch && strings.TrimSpace(req.Conv) == "" {
		ids, err := sp.delete(owner, req.Seq)
		if errors.Is(err, sql.ErrNoRows) {
			writeErr(w, http.StatusNotFound, "消息不存在")
			return
		}
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "删除失败: "+err.Error())
			return
		}
		for _, id := range ids {
			_ = os.Remove(sp.filePath(id))
		}
		s.publishSpaceEvent(owner, "delete", req.Seq)
		s.addAudit(r, auditActionSpaceDeleteMessage, http.StatusOK, fmt.Sprintf("seq=%d", req.Seq))
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
		return
	}

	// 批量 / 带会话的单条:校验会话成员与每条消息归属。
	conv := strings.TrimSpace(req.Conv)
	if ok, cerr := sp.convMemberDevice(conv, owner, deviceID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	cid := spaceNormConvID(conv, owner)
	devIDs, scoped, derr := sp.convDeviceScope(conv, owner)
	if derr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+derr.Error())
		return
	}
	devSet := make(map[string]bool, len(devIDs))
	for _, d := range devIDs {
		devSet[d] = true
	}

	seqs := req.Seqs
	if !batch {
		seqs = []int64{req.Seq}
	}
	seen := map[int64]bool{}
	uniq := make([]int64, 0, len(seqs))
	for _, seq := range seqs {
		if seq <= 0 || seen[seq] {
			continue
		}
		seen[seq] = true
		uniq = append(uniq, seq)
	}
	// 一次 IN 查询取回全部待删消息的归属,替代原先循环内逐条 QueryRow。
	metas, merr := sp.messagesMetaBySeqs(uniq)
	if merr != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败: "+merr.Error())
		return
	}
	// 先整批校验,任一不通过则一条都不删。
	for _, seq := range uniq {
		meta, ok := metas[seq]
		if !ok {
			writeErr(w, http.StatusNotFound, "消息不存在")
			return
		}
		if meta.Owner != owner {
			writeErr(w, http.StatusForbidden, "无权删除该消息")
			return
		}
		if meta.Conv != cid {
			writeErr(w, http.StatusBadRequest, "消息不属于该会话")
			return
		}
		if scoped && !devSet[meta.Device] {
			writeErr(w, http.StatusForbidden, "无权删除该消息")
			return
		}
	}
	deleted := make([]int64, 0, len(uniq))
	for _, seq := range uniq {
		ids, derr := sp.delete(owner, seq)
		if derr != nil {
			writeErr(w, http.StatusInternalServerError, "删除失败: "+derr.Error())
			return
		}
		for _, id := range ids {
			_ = os.Remove(sp.filePath(id))
		}
		deleted = append(deleted, seq)
	}
	if batch {
		for _, seq := range deleted {
			s.publishSpaceConvEvent(sp, conv, owner, "delete", seq)
		}
		s.addAudit(r, auditActionSpaceDeleteMessage, http.StatusOK,
			fmt.Sprintf("conv=%s seqs=%s", spaceAuditConvLabel(cid), spaceAuditSeqs(deleted)))
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "deleted": deleted})
		return
	}
	s.publishSpaceConvEvent(sp, conv, owner, "delete", deleted[0])
	s.addAudit(r, auditActionSpaceDeleteMessage, http.StatusOK,
		fmt.Sprintf("conv=%s seqs=%s", spaceAuditConvLabel(cid), spaceAuditSeqs(deleted)))
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "deleted": deleted})
}

// spaceMaxSeqsPerRequest 是批量接口（删除 / 转发 / 打包）单次请求允许的最大消息序号数,
// 防止构造超大 seqs 放大 SQLite 往返与内存占用。
const spaceMaxSeqsPerRequest = 500

// spaceSeqPlaceholders 返回 n 个逗号分隔的 SQL 占位符（"?,?,?"）。
func spaceSeqPlaceholders(n int) string {
	return strings.TrimSuffix(strings.Repeat("?,", n), ",")
}

// spaceSeqArgs 把序号切片转成 []any,便于展开到 IN (?,?,...) 参数里。
func spaceSeqArgs(seqs []int64) []any {
	out := make([]any, len(seqs))
	for i, s := range seqs {
		out[i] = s
	}
	return out
}

// spaceMsgMeta 是批量校验消息归属所需的轻量字段。
type spaceMsgMeta struct {
	Seq    int64
	Conv   string
	Owner  string
	Device string
}

// messagesMetaBySeqs 一次性按 seq 批量读取消息归属（替代循环内逐条 QueryRow）。
// 返回 map 中缺少的 seq 表示消息不存在。
func (sp *spaceStore) messagesMetaBySeqs(seqs []int64) (map[int64]spaceMsgMeta, error) {
	out := make(map[int64]spaceMsgMeta, len(seqs))
	if len(seqs) == 0 {
		return out, nil
	}
	rows, err := sp.db.Query(`SELECT seq, conv_id, owner, device_id FROM space_messages WHERE seq IN (`+
		spaceSeqPlaceholders(len(seqs))+`)`, spaceSeqArgs(seqs)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var m spaceMsgMeta
		if err := rows.Scan(&m.Seq, &m.Conv, &m.Owner, &m.Device); err != nil {
			return nil, err
		}
		out[m.Seq] = m
	}
	return out, rows.Err()
}

// messageAttachmentsBySeqs 一次性读取多条消息的附件（含 vpath）,按 message_seq 分组,
// 组内保持 created ASC, id ASC 的稳定顺序。
func (sp *spaceStore) messageAttachmentsBySeqs(owner string, seqs []int64) (map[int64][]spaceAttachment, error) {
	out := make(map[int64][]spaceAttachment, len(seqs))
	if len(seqs) == 0 {
		return out, nil
	}
	args := append([]any{owner}, spaceSeqArgs(seqs)...)
	rows, err := sp.db.Query(`SELECT message_seq, id, name, size, mime, created, vpath FROM space_attachments
		WHERE owner = ? AND message_seq IN (`+spaceSeqPlaceholders(len(seqs))+`)
		ORDER BY message_seq ASC, created ASC, id ASC`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var msgSeq int64
		var a spaceAttachment
		if err := rows.Scan(&msgSeq, &a.ID, &a.Name, &a.Size, &a.Mime, &a.Created, &a.VPath); err != nil {
			return nil, err
		}
		sp.stamp(&a)
		out[msgSeq] = append(out[msgSeq], a)
	}
	return out, rows.Err()
}

// spaceAuditConvLabel 返回审计目标里的会话标识:普通会话用 conv id,
// self 会话(conv 为空)记为 self(账号已在 User 列)。
func spaceAuditConvLabel(cid string) string {
	if cid == "" {
		return "self"
	}
	return cid
}

// spaceAuditSeqs 把已删除消息序号拼成紧凑的审计目标片段(最多列出 64 个)。
func spaceAuditSeqs(seqs []int64) string {
	var b strings.Builder
	for i, seq := range seqs {
		if i > 0 {
			b.WriteByte(',')
		}
		if i >= 64 {
			b.WriteString("...")
			break
		}
		b.WriteString(strconv.FormatInt(seq, 10))
	}
	return b.String()
}

// messageAttachmentsFull 读取某条消息的全部附件(含 vpath,用于转发/打包)。
func (st *spaceStore) messageAttachmentsFull(owner string, seq int64) ([]spaceAttachment, error) {
	rows, err := st.db.Query(`SELECT id, name, size, mime, created, vpath FROM space_attachments
		WHERE owner = ? AND message_seq = ? ORDER BY created ASC, id ASC`, owner, seq)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []spaceAttachment
	for rows.Next() {
		var a spaceAttachment
		if err := rows.Scan(&a.ID, &a.Name, &a.Size, &a.Mime, &a.Created, &a.VPath); err != nil {
			return nil, err
		}
		st.stamp(&a)
		out = append(out, a)
	}
	return out, rows.Err()
}

// copyFileBytes 把 src 的字节复制到 dst(新建);失败时清理半成品。
func copyFileBytes(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		_ = out.Close()
		_ = os.Remove(dst)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(dst)
		return err
	}
	return nil
}

// forwardMessages 把 fromConv 中属于 owner 的若干条消息转发到 toConv:
// 每条消息在目标会话新建一条(body 原样、sender=当前账号、device=当前设备、reply_* 置空),
// 附件复制字节并在新路径建新行,计入 owner 配额;任一步失败清理已复制的文件与行。
func (s *Server) forwardMessages(sp *spaceStore, owner, deviceID, fromConv, toConv string, seqs []int64, dev spaceDevice, sender string) ([]spaceMessage, error) {
	fromCID := spaceNormConvID(fromConv, owner)
	toCID := spaceNormConvID(toConv, owner)

	type fwdSrc struct {
		m    spaceMessage
		atts []spaceAttachment
	}
	// 去重并保序,一次查询取回全部源消息(替代逐条 QueryRow)。
	seen := map[int64]bool{}
	uniq := make([]int64, 0, len(seqs))
	for _, seq := range seqs {
		if seq <= 0 || seen[seq] {
			continue
		}
		seen[seq] = true
		uniq = append(uniq, seq)
	}
	if len(uniq) == 0 {
		return nil, errSpaceForwardMissing
	}
	bySeq := make(map[int64]spaceMessage, len(uniq))
	rows, qerr := sp.db.Query(`SELECT `+spaceMessageColumns+` FROM space_messages WHERE seq IN (`+
		spaceSeqPlaceholders(len(uniq))+`)`, spaceSeqArgs(uniq)...)
	if qerr != nil {
		return nil, qerr
	}
	for rows.Next() {
		var m spaceMessage
		if err := rows.Scan(scanTargets(&m)...); err != nil {
			_ = rows.Close()
			return nil, err
		}
		if err := decodeSpaceMessageFlags(&m); err != nil {
			_ = rows.Close()
			return nil, err
		}
		bySeq[m.Seq] = m
	}
	if err := rows.Err(); err != nil {
		_ = rows.Close()
		return nil, err
	}
	_ = rows.Close()

	// 归属校验先用一次 IN 查询整批做完,避免转发到一半才发现无权。
	metas, merr := sp.messagesMetaBySeqs(uniq)
	if merr != nil {
		return nil, merr
	}
	for _, seq := range uniq {
		if _, ok := bySeq[seq]; !ok {
			return nil, errSpaceForwardMissing
		}
		meta, ok := metas[seq]
		if !ok {
			return nil, errSpaceForwardMissing
		}
		if meta.Owner != owner {
			return nil, errSpaceConvForbidden
		}
		if meta.Conv != fromCID {
			return nil, errSpaceForwardNotInConv
		}
	}
	// 一次查询取回全部源消息的附件(替代逐条 messageAttachmentsFull)。
	attBySeq, aerr := sp.messageAttachmentsBySeqs(owner, uniq)
	if aerr != nil {
		return nil, aerr
	}
	var srcs []fwdSrc
	for _, seq := range uniq {
		srcs = append(srcs, fwdSrc{m: bySeq[seq], atts: attBySeq[seq]})
	}

	// 配额校验:统计需要复制的真实文件字节数(vpath 链接不复制、不占配额)。
	sp.uploadMu.Lock()
	defer sp.uploadMu.Unlock()
	budget, err := s.spaceUploadBudget(sp, owner, "")
	if err != nil {
		return nil, err
	}
	var need int64
	for _, src := range srcs {
		for _, a := range src.atts {
			if a.VPath == "" {
				need += a.Size
			}
		}
	}
	if need > budget {
		return nil, errSpaceQuota
	}

	created := time.Now().Unix()
	// 先把附件字节复制到新的随机 ID 路径;任何失败都清理已复制文件。
	var madeFiles []string
	cleanupFiles := func() {
		for _, p := range madeFiles {
			_ = os.Remove(p)
		}
	}
	prepared := make([][]spaceAttachment, len(srcs))
	for i, src := range srcs {
		rowAtts := make([]spaceAttachment, 0, len(src.atts))
		for _, a := range src.atts {
			na := spaceAttachment{ID: randHex(16), Name: a.Name, Size: a.Size, Mime: a.Mime, Created: created, VPath: a.VPath}
			if a.VPath == "" {
				dst := sp.filePath(na.ID)
				if err := copyFileBytes(sp.filePath(a.ID), dst); err != nil {
					cleanupFiles()
					return nil, err
				}
				madeFiles = append(madeFiles, dst)
			}
			sp.stamp(&na)
			rowAtts = append(rowAtts, na)
		}
		prepared[i] = rowAtts
	}

	tx, err := sp.db.Begin()
	if err != nil {
		cleanupFiles()
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()
	out := make([]spaceMessage, 0, len(srcs))
	for i, src := range srcs {
		rowAtts := prepared[i]
		kind := "text"
		if len(rowAtts) > 0 {
			kind = "file"
			if len(rowAtts) == 1 && strings.HasPrefix(strings.ToLower(rowAtts[0].Mime), "image/") {
				kind = "image"
			}
		}
		res, err := tx.Exec(`INSERT INTO space_messages
			(conv_id, owner, kind, body, sender, client_id, device_id, device_name, platform, created, reply_to, reply_sender, reply_text)
			VALUES(?, ?, ?, ?, ?, '', ?, ?, ?, ?, 0, '', '')`,
			toCID, owner, kind, src.m.Text, sender, dev.ID, dev.Name, dev.Platform, created)
		if err != nil {
			cleanupFiles()
			return nil, err
		}
		seq, err := res.LastInsertId()
		if err != nil {
			cleanupFiles()
			return nil, err
		}
		for _, na := range rowAtts {
			pathBase := ""
			if na.VPath == "" {
				pathBase = na.ID + ".bin"
			}
			if _, err := tx.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, vpath, created)
				VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)`,
				na.ID, owner, seq, na.Name, na.Size, na.Mime, pathBase, na.VPath, created); err != nil {
				cleanupFiles()
				return nil, err
			}
		}
		out = append(out, spaceMessage{
			Seq: seq, Kind: kind, Text: src.m.Text, Sender: sender,
			DeviceID: dev.ID, DeviceName: dev.Name, Platform: dev.Platform,
			Created: created, Attachments: rowAtts,
		})
	}
	if err := tx.Commit(); err != nil {
		cleanupFiles()
		return nil, err
	}
	return out, nil
}

// handleSpaceForward POST /api/space/messages/forward {fromConv, seqs:[int64], toConv}
func (s *Server) handleSpaceForward(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		FromConv string  `json:"fromConv"`
		ToConv   string  `json:"toConv"`
		Seqs     []int64 `json:"seqs"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	// 注意:toConv 允许为空串——Web 端 self 会话以省略/空串表示,空串即 self 会话。
	if len(req.Seqs) == 0 {
		writeErr(w, http.StatusBadRequest, "缺少待转发的消息序号")
		return
	}
	if len(req.Seqs) > spaceMaxSeqsPerRequest {
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("单次最多转发 %d 条消息", spaceMaxSeqsPerRequest))
		return
	}
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID
	for _, cv := range []string{req.FromConv, req.ToConv} {
		if ok, cerr := sp.convMemberDevice(cv, owner, deviceID); cerr != nil {
			writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
			return
		} else if !ok {
			writeErr(w, http.StatusForbidden, "无权访问该会话")
			return
		}
	}
	msgs, err := s.forwardMessages(sp, owner, deviceID, req.FromConv, req.ToConv, req.Seqs, spaceDeviceOf(r), currentUserName(r))
	if err != nil {
		switch {
		case errors.Is(err, errSpaceForwardMissing):
			writeErr(w, http.StatusNotFound, err.Error())
		case errors.Is(err, errSpaceForwardNotInConv):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, errSpaceConvForbidden):
			writeErr(w, http.StatusForbidden, "只能转发自己的消息")
		case errors.Is(err, errSpaceQuota):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "转发失败: "+err.Error())
		}
		return
	}
	for _, m := range msgs {
		s.publishSpaceConvEvent(sp, req.ToConv, owner, "message", m.Seq)
		s.mirrorSpaceAttachments(sp, owner, m.Attachments, spaceNormConvID(req.ToConv, owner))
	}
	s.applySpaceAliases(msgs)
	writeJSON(w, http.StatusOK, map[string]any{"messages": msgs})
}

// zipEntryName 为压缩包内的条目做重名去重:原名重复时依次加 (1)/(2)…,保留扩展名。
func zipEntryName(base string, n int) string {
	if n <= 0 {
		return base
	}
	ext := filepath.Ext(base)
	stem := strings.TrimSuffix(base, ext)
	return fmt.Sprintf("%s (%d)%s", stem, n, ext)
}

// zipSafeName 把会话 id 变成可放入文件名的安全串。
func zipSafeName(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return "self"
	}
	var b strings.Builder
	for _, r := range s {
		switch {
		case r >= 'a' && r <= 'z', r >= 'A' && r <= 'Z', r >= '0' && r <= '9', r == '-', r == '_':
			b.WriteRune(r)
		default:
			b.WriteByte('_')
		}
	}
	return b.String()
}

// handleSpaceAttachmentsZip POST /api/space/attachments/zip {conv, seqs:[]}
// 按 seqs 顺序收集会话消息里的附件,直接流式返回 application/zip(不落盘)。
func (s *Server) handleSpaceAttachmentsZip(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Conv string  `json:"conv"`
		Seqs []int64 `json:"seqs"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	if len(req.Seqs) == 0 {
		writeErr(w, http.StatusBadRequest, "缺少待打包的消息序号")
		return
	}
	if len(req.Seqs) > spaceMaxSeqsPerRequest {
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("单次最多打包 %d 条消息", spaceMaxSeqsPerRequest))
		return
	}
	owner := spaceOwner(r)
	deviceID := spaceDeviceOf(r).ID
	conv := strings.TrimSpace(req.Conv)
	if ok, cerr := sp.convMemberDevice(conv, owner, deviceID); cerr != nil {
		writeErr(w, http.StatusInternalServerError, "校验会话失败: "+cerr.Error())
		return
	} else if !ok {
		writeErr(w, http.StatusForbidden, "无权访问该会话")
		return
	}
	cid := spaceNormConvID(conv, owner)

	// 去重保序后一次查询校验归属、一次查询取回全部附件(替代循环内逐条 QueryRow)。
	seen := map[int64]bool{}
	uniq := make([]int64, 0, len(req.Seqs))
	for _, seq := range req.Seqs {
		if seq <= 0 || seen[seq] {
			continue
		}
		seen[seq] = true
		uniq = append(uniq, seq)
	}
	metas, merr := sp.messagesMetaBySeqs(uniq)
	if merr != nil {
		writeErr(w, http.StatusInternalServerError, "读取消息失败: "+merr.Error())
		return
	}
	valid := make([]int64, 0, len(uniq))
	for _, seq := range uniq {
		meta, ok := metas[seq]
		if !ok {
			continue
		}
		if meta.Owner != owner || meta.Conv != cid {
			continue // 只打包本会话、本人消息的附件
		}
		valid = append(valid, seq)
	}
	attBySeq, aerr := sp.messageAttachmentsBySeqs(owner, valid)
	if aerr != nil {
		writeErr(w, http.StatusInternalServerError, "读取附件失败: "+aerr.Error())
		return
	}
	var entries []spaceAttachment
	for _, seq := range valid {
		entries = append(entries, attBySeq[seq]...)
	}
	if len(entries) == 0 {
		http.Error(w, "没有可打包的附件", http.StatusNotFound)
		return
	}

	ts := time.Now().Unix()
	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", fmt.Sprintf("attachment; filename=%q", fmt.Sprintf("space-%s-%d.zip", zipSafeName(conv), ts)))
	w.WriteHeader(http.StatusOK)
	zw := zip.NewWriter(w)
	flush := func() {
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
	}
	used := map[string]int{}
	for _, a := range entries {
		base := a.Name
		if base == "" {
			base = a.ID
		}
		name := zipEntryName(base, used[base])
		used[base]++
		f, mod, err := s.openSpaceAttachment(sp, a)
		if err != nil {
			// 头已发出,无法再回写 JSON;截断压缩包由客户端感知。
			_ = zw.Close()
			return
		}
		fh := &zip.FileHeader{Name: name, Method: zip.Deflate}
		if !mod.IsZero() {
			fh.Modified = mod
		} else {
			fh.Modified = time.Unix(a.Created, 0)
		}
		aw, err := zw.CreateHeader(fh)
		if err == nil {
			_, err = io.Copy(aw, f)
		}
		_ = f.Close()
		if err != nil {
			_ = zw.Close()
			return
		}
		flush() // 边写边 flush,大文件包不必全部缓冲
	}
	_ = zw.Close()
}

// handleSpaceShare POST /api/space/share {vpath} 把存储库文件作为链接分享到对话空间。
