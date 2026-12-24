package main

import (
	"database/sql"
	"errors"
	"fmt"
	"io"
	"mime"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

func (s *Server) handleSpaceShare(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		VPath    string `json:"vpath"`
		ClientID string `json:"clientId"`
	}
	if err := readJSON(r, &req); err != nil || strings.TrimSpace(req.VPath) == "" {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	lib, abs, err := s.cfg.Resolve(strings.TrimSpace(req.VPath))
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	// 与读取接口一致:保险箱 / 回收站 / 排除目录里的文件都不能作为链接分享。
	if s.inVault(abs) || s.inTrash(abs) || s.excluded(lib, abs) {
		writeErr(w, http.StatusForbidden, "该位置的文件不能分享到对话空间")
		return
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, http.StatusNotFound, "文件不存在")
		return
	}
	if info.Size() > s.spaceMaxFileBytes() {
		writeErr(w, http.StatusRequestEntityTooLarge, "文件超过对话空间单文件上限")
		return
	}
	mimeType := mime.TypeByExtension(filepath.Ext(abs))
	if mimeType == "" {
		mimeType = "application/octet-stream"
	}
	owner := spaceOwner(r)
	msg, err := sp.shareFile(owner, req.VPath, filepath.Base(abs), info.Size(), mimeType,
		currentUserName(r), strings.TrimSpace(req.ClientID), spaceDeviceOf(r))
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "分享失败: "+err.Error())
		return
	}
	s.publishSpaceEvent(owner, "message", msg.Seq)
	out := []spaceMessage{msg}
	s.applySpaceAliases(out)
	writeJSON(w, http.StatusOK, out[0])
}

// handleSpaceAttachment GET /api/space/attachment?id=&dl=1
func (s *Server) handleSpaceAttachment(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	q := r.URL.Query()
	id := strings.TrimSpace(q.Get("id"))
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少附件标识")
		return
	}
	var att spaceAttachment
	var err error
	if q.Get("sig") != "" || q.Get("exp") != "" {
		// 新协议:签名 URL,任何人凭有效签名可下载(同一会话成员共享),过期/篡改一律拒绝。
		exp, _ := strconv.ParseInt(q.Get("exp"), 10, 64)
		if exp <= 0 || !sp.verifyAttachment(id, exp, q.Get("sig")) {
			writeErr(w, http.StatusForbidden, "附件链接无效")
			return
		}
		if exp < time.Now().Unix() {
			writeErr(w, http.StatusForbidden, "附件链接已过期")
			return
		}
		att, err = sp.attachmentByID(id)
	} else {
		// 旧客户端/直连兼容:无签名时按当前账号归属校验。
		att, err = sp.attachment(owner, id)
	}
	if errors.Is(err, sql.ErrNoRows) {
		writeErr(w, http.StatusNotFound, "附件不存在")
		return
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取附件失败: "+err.Error())
		return
	}
	sp.recordDownload(att.ID, owner, clientIP(r), r.UserAgent())
	f, modTime, err := s.openSpaceAttachment(sp, att)
	if err != nil {
		writeErr(w, http.StatusNotFound, "附件文件不存在")
		return
	}
	defer f.Close()
	if ct := strings.TrimSpace(att.Mime); ct != "" {
		w.Header().Set("Content-Type", ct)
	}
	disp := "inline"
	if r.URL.Query().Get("dl") == "1" || !isInlineMime(att.Mime) {
		disp = "attachment"
	}
	if cd := mime.FormatMediaType(disp, map[string]string{"filename": att.Name}); cd != "" {
		w.Header().Set("Content-Disposition", cd)
	}
	// 附件按随机 ID 不可变,允许客户端缓存,减少重复下载。
	w.Header().Set("Cache-Control", "private, max-age=86400")
	// 对话空间附件同样支持清晰度/滤镜档位:带 profile 时复用普通视频的转码/烧录管线。
	// 只对视频附件启用;其它类型保持直接返回原文件。
	if profileParam := normalizeProfileQueryParam(q.Get("profile")); profileParam != "" &&
		(strings.HasPrefix(strings.ToLower(att.Mime), "video/") || isVideoExt(fileExt(att.Name))) {
		qp, perr := s.resolveStreamProfile(r)
		if perr != nil {
			writeProfileErr(w, perr)
			return
		}
		if profileNeedsQualityPipeline(qp) {
			abs, aerr := s.spaceAttachmentAbsPath(sp, att)
			if aerr != nil {
				writeErr(w, http.StatusNotFound, "附件文件不存在")
				return
			}
			info, serr := os.Stat(abs)
			if serr != nil {
				writeErr(w, http.StatusNotFound, "附件文件不存在")
				return
			}
			s.streamVideo(w, r, abs, info, q.Get("t"), qp)
			return
		}
	}
	http.ServeContent(w, r, att.Name, modTime, f)
}

// spaceAttachmentAbsPath 返回附件源文件的绝对路径(存储库链接解析 vpath,普通附件读 space/files)。
// 存储库链接每次都按当前真实路径复核三守卫:分享瞬间的守卫挡不住「事后移动」——
// 源文件可能已被移入排除目录、保险箱或回收站,与 openSpaceAttachment 的读盘复核保持一致。
func (s *Server) spaceAttachmentAbsPath(st *spaceStore, att spaceAttachment) (string, error) {
	if att.VPath != "" {
		lib, abs, err := s.cfg.Resolve(att.VPath)
		if err != nil {
			return "", err
		}
		if s.inVault(abs) {
			return "", errors.New("附件源文件位于隐私保险箱,无法生成缩略图")
		}
		if s.excluded(lib, abs) {
			return "", errors.New("附件源文件位于排除目录,无法生成缩略图")
		}
		if s.inTrash(abs) {
			return "", errors.New("附件源文件位于回收站,无法生成缩略图")
		}
		return abs, nil
	}
	return st.filePath(att.ID), nil
}

// spaceThumbKind 判断附件能否生成缩略图:图片缩放、视频取首帧;PDF/文档/其他一律不支持(前端回落到类型图标)。
func spaceThumbKind(name, mime string) bool {
	ext := fileExt(name)
	if isImageExt(ext) || isVideoExt(ext) {
		return true
	}
	m := strings.ToLower(strings.TrimSpace(mime))
	return strings.HasPrefix(m, "image/") || strings.HasPrefix(m, "video/")
}

// handleSpaceAttachmentThumb GET /api/space/attachment/thumb?id=&exp=&sig=&w=320
// 为对话里的非图片附件(视频首帧 / 图片)按需生成并缓存缩略图,缓存键 <id>-<w>.jpg,
// 同 key 并发经 generateThumbOnce 单飞去重。仅接受有效签名(过期/篡改/未签名一律 403),
// PDF / 文档 / 其他类型返回 404 让前端用类型图标。缩略图不写下载审计。
func (s *Server) handleSpaceAttachmentThumb(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	q := r.URL.Query()
	id := strings.TrimSpace(q.Get("id"))
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少附件标识")
		return
	}
	// 缩略图只走签名 URL:未签名/签名不符/已过期都拒绝。
	exp, _ := strconv.ParseInt(q.Get("exp"), 10, 64)
	if q.Get("sig") == "" || exp <= 0 || !sp.verifyAttachment(id, exp, q.Get("sig")) {
		writeErr(w, http.StatusForbidden, "缩略图链接无效")
		return
	}
	if exp < time.Now().Unix() {
		writeErr(w, http.StatusForbidden, "缩略图链接已过期")
		return
	}
	att, err := sp.attachmentByID(id)
	if errors.Is(err, sql.ErrNoRows) {
		writeErr(w, http.StatusNotFound, "附件不存在")
		return
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取附件失败: "+err.Error())
		return
	}
	if !spaceThumbKind(att.Name, att.Mime) {
		writeErr(w, http.StatusNotFound, "该类型没有缩略图")
		return
	}
	width := spaceThumbWidth
	if n, perr := strconv.Atoi(q.Get("w")); perr == nil && n >= 64 && n <= 1024 {
		width = n
	}
	abs, err := s.spaceAttachmentAbsPath(sp, att)
	if err != nil {
		writeErr(w, http.StatusNotFound, "附件文件不存在")
		return
	}
	dir := filepath.Join(s.cfg.DataDir, "space", "thumbs")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		writeErr(w, http.StatusInternalServerError, "缩略图缓存不可用: "+err.Error())
		return
	}
	out := filepath.Join(dir, att.ID+"-"+strconv.Itoa(width)+".jpg")
	var modNano int64
	if info, serr := os.Stat(abs); serr == nil {
		modNano = info.ModTime().UnixNano()
	}
	// 同一缓存键并发只生成一次;已存在则直接复用。
	if err := generateThumbOnce("space-thumb:"+out, func() error {
		if st, serr := os.Stat(out); serr == nil && st.Size() > 0 {
			return nil
		}
		return generateThumbFile(findFFmpeg(), abs, out, filepath.Ext(att.Name), width, modNano)
	}); err != nil {
		writeErr(w, http.StatusNotFound, "缩略图生成失败")
		return
	}
	f, err := os.Open(out)
	if err != nil {
		writeErr(w, http.StatusNotFound, "缩略图文件不存在")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取缩略图失败: "+err.Error())
		return
	}
	serveThumbFile(w, r, att.Name+".jpg", `"`+att.ID+"-"+strconv.Itoa(width)+`"`, info.ModTime(), f)
}

func isInlineMime(m string) bool {
	m = strings.ToLower(strings.TrimSpace(m))
	return strings.HasPrefix(m, "image/") || strings.HasPrefix(m, "video/") ||
		strings.HasPrefix(m, "audio/") || strings.HasPrefix(m, "text/") ||
		m == "application/pdf"
}

// handleSpaceAttachmentSave POST /api/space/attachments/save {id, vpath}
// 把对话附件显式复制到用户指定的普通存储库目录。
func (s *Server) handleSpaceAttachmentSave(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		ID    string `json:"id"`
		VPath string `json:"vpath"`
	}
	if err := readJSON(r, &req); err != nil || strings.TrimSpace(req.ID) == "" {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	att, err := sp.attachment(spaceOwner(r), req.ID)
	if errors.Is(err, sql.ErrNoRows) {
		writeErr(w, http.StatusNotFound, "附件不存在")
		return
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取附件失败: "+err.Error())
		return
	}
	lib, dirAbs, status, msg := s.resolveWritable(req.VPath)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	if lib.ReadOnly {
		writeErr(w, http.StatusForbidden, errReadOnly.Error())
		return
	}
	if info, statErr := os.Stat(dirAbs); statErr != nil || !info.IsDir() {
		writeErr(w, http.StatusNotFound, "目标目录不存在")
		return
	}
	src, _, err := s.openSpaceAttachment(sp, att)
	if err != nil {
		writeErr(w, http.StatusNotFound, "附件文件不存在")
		return
	}
	defer src.Close()
	name := att.Name
	if !SafeName(name) {
		name = "附件"
	}
	dest := filepath.Join(dirAbs, uniqueName(dirAbs, name))
	out, err := os.OpenFile(dest, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o644)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "保存失败: "+err.Error())
		return
	}
	if _, err := io.Copy(out, src); err != nil {
		_ = out.Close()
		_ = os.Remove(dest)
		writeErr(w, http.StatusInternalServerError, "保存失败: "+err.Error())
		return
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(dest)
		writeErr(w, http.StatusInternalServerError, "保存失败: "+err.Error())
		return
	}
	vpath := VirtualPath(lib, dest)
	s.indexUpdate(IndexChange{Add: vpath})
	invalidateDirCache(dirAbs)
	writeJSON(w, http.StatusOK, map[string]any{
		"ok": true, "vpath": vpath, "name": filepath.Base(dest),
	})
}

// handleSpaceUploadInit POST /api/space/upload/init {name, size, mime}
// 后续分块仍走 /api/upload/chunk,完成走 /api/upload/complete(space 分支)。
func (s *Server) handleSpaceUploadInit(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Name string `json:"name"`
		Size int64  `json:"size"`
		Mime string `json:"mime"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	if req.Size < 0 {
		writeErr(w, http.StatusBadRequest, "文件大小不能为负数")
		return
	}
	if req.Size > s.spaceMaxFileBytes() {
		writeErr(w, http.StatusRequestEntityTooLarge,
			fmt.Sprintf("%s(%d MB)", errSpaceFileTooLarge.Error(), s.effectiveSpaceMaxFileMB()))
		return
	}
	if !SafeName(req.Name) {
		writeErr(w, http.StatusBadRequest, "文件名不合法")
		return
	}
	mimeType := sanitizeMime(req.Mime, req.Name)
	sp.uploadMu.Lock()
	defer sp.uploadMu.Unlock()
	budget, err := s.spaceUploadBudget(sp, spaceOwner(r), "")
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "校验对话空间配额失败: "+err.Error())
		return
	}
	if req.Size > budget {
		writeErr(w, http.StatusRequestEntityTooLarge,
			fmt.Sprintf("%s(每账号上限 %d MB)", errSpaceQuota.Error(), s.effectiveSpaceQuotaMB()))
		return
	}
	sess, err := s.uploads.reserveSpace(spaceOwner(r), sp.filesDir, req.Name, req.Size, mimeType)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "准备上传失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"uploadId":  sess.ID,
		"received":  sess.Received,
		"chunkSize": chunkSize,
	})
}

// sanitizeMime 过滤非法字符并按扩展名补齐,避免把任意字符串写进响应头。
func sanitizeMime(raw, name string) string {
	m := strings.TrimSpace(raw)
	if strings.ContainsAny(m, "\r\n") || len(m) > 128 {
		m = ""
	}
	if m == "" {
		m = mime.TypeByExtension(filepath.Ext(name))
	}
	if m == "" {
		m = "application/octet-stream"
	}
	return m
}

// finalizeSpaceUpload 在调用方持有 sess.mu 时把 .part 落到最终文件并写入附件表。
func (s *Server) finalizeSpaceUpload(sess *uploadSession) (spaceAttachment, error) {
	sp := s.spaceStore()
	if sp == nil {
		return spaceAttachment{}, errors.New("对话空间不可用")
	}
	sp.uploadMu.Lock()
	defer sp.uploadMu.Unlock()
	if sess.Received > s.spaceMaxFileBytes() {
		return spaceAttachment{}, errSpaceFileTooLarge
	}
	budget, err := s.spaceUploadBudget(sp, sess.Owner, sess.ID)
	if err != nil {
		return spaceAttachment{}, err
	}
	if sess.Received > budget {
		return spaceAttachment{}, errSpaceQuota
	}
	sess.closePart()
	if err := os.Rename(sess.DestAbs+".part", sess.DestAbs); err != nil {
		return spaceAttachment{}, err
	}
	att := spaceAttachment{
		ID:      sess.AttachmentID,
		Name:    sess.FileName,
		Size:    sess.Received,
		Mime:    sess.Mime,
		Created: time.Now().Unix(),
	}
	sp.stamp(&att)
	_, err = sp.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, created)
		VALUES(?, ?, 0, ?, ?, ?, ?, ?)`,
		att.ID, sess.Owner, att.Name, att.Size, att.Mime, filepath.Base(sess.DestAbs), att.Created)
	if err != nil {
		_ = os.Remove(sess.DestAbs)
		return spaceAttachment{}, err
	}
	return att, nil
}
