package main

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

// chunkSize is the upload chunk size advertised to clients. 16 MiB 把 5 GB 文件的
// HTTP 往返次数从约 640 次降到 320 次,单块内存占用仍在可控范围。
const chunkSize = 16 << 20

// uploadCopyBuf 复用上传分片的读取缓冲,避免每个分片分配 256 KiB。
var uploadCopyBuf = sync.Pool{
	New: func() any {
		b := make([]byte, 256<<10)
		return &b
	},
}

// uploadSession tracks one in-flight resumable upload.
type uploadSession struct {
	mu        sync.Mutex
	ID        string
	LibID     string
	DestAbs   string
	Size      int64
	Received  int64
	StartedAt int64
	// LastActivity 是最近一次收到分块 / 续传握手的时间(Unix 秒),受 mu 保护。
	// 空闲清理按它判超时,持续有数据的慢速大上传不会因创建时间太旧被误清。
	LastActivity int64
	// part 是常驻的 .part 句柄。分片之间不再反复 open/close/seek,
	// 5 GB 文件可少 300+ 次文件句柄操作;受 mu 保护,会话结束/清理时关闭。
	part *os.File
	// Space 为 true 表示这是对话空间附件上传:完成后写入附件表,
	// 不进入存储库索引;Owner/AttachmentID/FileName/Mime 仅此时使用。
	Space        bool
	Owner        string
	AttachmentID string
	FileName     string
	Mime         string
	// OwnerKey 是创建会话时的账号隔离键(playbackUserKey)。后续
	// status/chunk/complete/abort 必须来自同一账号,避免 uploadId 被当作
	// 可转交的 bearer 凭据。创建后不再修改。
	OwnerKey string
	// TaskID 是统一任务中心里对应的任务 ID(Phase 2)。init 时创建任务并回填,
	// 使 chunk/complete/abort 能更新任务进度与状态;Space 附件上传不建任务(留空)。
	TaskID string
	// Paused 为 true 表示任务中心请求暂停:chunk 返回 409 + code=upload_paused,
	// 不删 .part、保留进度,客户端应停止推送并等待 resume。
	Paused bool
}

// partFile 返回常驻的 .part 句柄,首次调用时打开。调用方必须持有 sess.mu。
func (s *uploadSession) partFile() (*os.File, error) {
	if s.part != nil {
		return s.part, nil
	}
	f, err := os.OpenFile(s.DestAbs+".part", os.O_CREATE|os.O_WRONLY, 0o644)
	if err != nil {
		return nil, err
	}
	s.part = f
	return f, nil
}

// closePart 关闭并释放常驻句柄(幂等)。调用方必须持有 sess.mu。
func (s *uploadSession) closePart() {
	if s.part == nil {
		return
	}
	_ = s.part.Close()
	s.part = nil
}

// completedUpload 记下最近完成的上传会话:客户端发完 complete 后若响应丢失,
// 会用同一个 uploadId 重试。没有这份记录时 init 会另起会话,把整份文件再传一遍
// (还容易被同名冲突改成「名字 (1)」)。只留内存,重启后走正常的同名探测逻辑。
type completedUpload struct {
	OwnerKey string
	VPath    string
	Name     string
	Size     int64
	TaskID   string
	At       time.Time
}

type uploadSessionStore struct {
	mu        sync.RWMutex
	sessions  map[string]*uploadSession
	completed map[string]completedUpload
}

func newUploadSessionStore() *uploadSessionStore {
	return &uploadSessionStore{
		sessions:  make(map[string]*uploadSession),
		completed: make(map[string]completedUpload),
	}
}

/** 记住一次成功完成,供 complete 响应丢失后的幂等重试。 */
func (us *uploadSessionStore) markComplete(sess *uploadSession, ownerKey, vpath, name string) {
	us.mu.Lock()
	defer us.mu.Unlock()
	if us.completed == nil {
		us.completed = make(map[string]completedUpload)
	}
	us.completed[sess.ID] = completedUpload{
		OwnerKey: ownerKey, VPath: vpath, Name: name,
		Size: sess.Size, TaskID: sess.TaskID, At: time.Now(),
	}
	// 上限 + 24h 清理,避免长时间运行后无限增长(内存里的轻量记录)。
	if len(us.completed) > 512 {
		for id, c := range us.completed {
			if time.Since(c.At) > 24*time.Hour || len(us.completed) > 512 {
				delete(us.completed, id)
			}
		}
	}
}

/** 查已完成的会话;仅同账号可用,避免把别人的上传结果泄露出去。 */
func (us *uploadSessionStore) completedBy(id, ownerKey string) (completedUpload, bool) {
	us.mu.RLock()
	defer us.mu.RUnlock()
	c, ok := us.completed[id]
	return c, ok && c.OwnerKey == ownerKey
}

// Count 返回当前活跃上传会话数量。
func (u *uploadSessionStore) Count() int {
	u.mu.RLock()
	defer u.mu.RUnlock()
	return len(u.sessions)
}

// activePartPaths 返回所有活跃上传会话的 .part 绝对路径(小写归一化)。
// 供 cleanOrphanParts 做白名单:还在上传的 .part 不管 mtime 多旧都不能当「孤立残留」处理。
func (u *uploadSessionStore) activePartPaths() map[string]bool {
	u.mu.RLock()
	defer u.mu.RUnlock()
	out := make(map[string]bool, len(u.sessions))
	for _, sess := range u.sessions {
		if sess == nil || sess.DestAbs == "" {
			continue
		}
		out[strings.ToLower(filepath.Clean(sess.DestAbs+".part"))] = true
	}
	return out
}

func (us *uploadSessionStore) reserve(ownerKey, libID, dir, name string, size int64) (*uploadSession, error) {
	us.mu.Lock()
	defer us.mu.Unlock()

	// 先看有没有「同一账号、同目录同名、同大小」的未完成会话:断网重试 / App 重启后
	// 客户端没带上 uploadId 时也要接回原来的 .part,而不是分配「名字 (1)」从头再来。
	for _, active := range us.sessions {
		if active.Space || active.OwnerKey != ownerKey || active.Paused {
			continue
		}
		if !strings.EqualFold(filepath.Clean(active.DestAbs), filepath.Clean(filepath.Join(dir, name))) {
			continue
		}
		if size > 0 && active.Size > 0 && active.Size != size {
			continue
		}
		if st, err := os.Stat(active.DestAbs + ".part"); err == nil && (size <= 0 || st.Size() <= size) {
			return active, nil
		}
	}

	for suffix := 0; ; suffix++ {
		candidateName := name
		if suffix > 0 {
			ext := filepath.Ext(name)
			base := strings.TrimSuffix(name, ext)
			candidateName = fmt.Sprintf("%s (%d)%s", base, suffix, ext)
		}
		dest := filepath.Join(dir, candidateName)

		if _, err := os.Stat(dest); err == nil {
			continue
		} else if !errors.Is(err, os.ErrNotExist) {
			return nil, err
		}

		inUse := false
		for _, active := range us.sessions {
			if strings.EqualFold(filepath.Clean(active.DestAbs), filepath.Clean(dest)) {
				inUse = true
				break
			}
		}
		if inUse {
			continue
		}

		received := int64(0)
		if st, err := os.Stat(dest + ".part"); err == nil {
			received = st.Size()
			if size > 0 && received > size {
				return nil, fmt.Errorf("已有临时文件大小超过本次上传声明")
			}
		} else if !errors.Is(err, os.ErrNotExist) {
			return nil, err
		}

		id, err := newUploadID()
		if err != nil {
			return nil, err
		}
		now := time.Now().Unix()
		sess := &uploadSession{
			ID:           id,
			LibID:        libID,
			DestAbs:      dest,
			Size:         size,
			Received:     received,
			StartedAt:    now,
			LastActivity: now,
			OwnerKey:     ownerKey,
		}
		us.sessions[sess.ID] = sess
		return sess, nil
	}
}

// reserveSpace 为对话空间附件创建一个上传会话。目标文件按随机附件 ID 命名,
// 因此不存在同名冲突;未完成的 .part 由后台维护统一清理。
func (us *uploadSessionStore) reserveSpace(owner, filesDir, name string, size int64, mimeType string) (*uploadSession, error) {
	if err := os.MkdirAll(filesDir, 0o755); err != nil {
		return nil, err
	}
	attID, err := newUploadID()
	if err != nil {
		return nil, err
	}
	dest := filepath.Join(filesDir, attID+".bin")
	var received int64
	if st, err := os.Stat(dest + ".part"); err == nil {
		received = st.Size()
		if size > 0 && received > size {
			return nil, fmt.Errorf("已有临时文件大小超过本次上传声明")
		}
	} else if !errors.Is(err, os.ErrNotExist) {
		return nil, err
	}
	id, err := newUploadID()
	if err != nil {
		return nil, err
	}
	now := time.Now().Unix()
	sess := &uploadSession{
		ID:           id,
		DestAbs:      dest,
		Size:         size,
		Received:     received,
		StartedAt:    now,
		LastActivity: now,
		Space:        true,
		Owner:        owner,
		AttachmentID: attID,
		FileName:     name,
		Mime:         mimeType,
		OwnerKey:     owner,
	}
	us.mu.Lock()
	us.sessions[sess.ID] = sess
	us.mu.Unlock()
	return sess, nil
}

func (us *uploadSessionStore) get(id string) (*uploadSession, bool) {
	us.mu.RLock()
	defer us.mu.RUnlock()
	sess, ok := us.sessions[id]
	return sess, ok
}

func (us *uploadSessionStore) isCurrent(sess *uploadSession) bool {
	us.mu.RLock()
	defer us.mu.RUnlock()
	return us.sessions[sess.ID] == sess
}

func (us *uploadSessionStore) remove(sess *uploadSession) {
	us.mu.Lock()
	defer us.mu.Unlock()
	if us.sessions[sess.ID] == sess {
		delete(us.sessions, sess.ID)
	}
}

// closeAll 关闭所有会话的常驻句柄(测试清理用;运行期由空闲清理负责)。
func (us *uploadSessionStore) closeAll() {
	us.mu.RLock()
	all := make([]*uploadSession, 0, len(us.sessions))
	for _, sess := range us.sessions {
		all = append(all, sess)
	}
	us.mu.RUnlock()
	for _, sess := range all {
		sess.mu.Lock()
		sess.closePart()
		sess.mu.Unlock()
	}
}

// cleanupIdle 移除 LastActivity 早于 cutoff 的上传会话,并尽力删除对应的 .part 临时文件。
// 返回被清理的会话数量。LastActivity 在收到分块 / 续传握手时刷新(受 sess.mu 保护),
// 慢速大上传只要还在推进就不会因 StartedAt 太旧被误清。
// 锁顺序:先在 us.mu 下取会话快照后释放,再逐会话按 sess.mu → us.mu 读取并摘除,
// 与 status/chunk/complete/abort 的既有序一致;不能在 us.mu 下取 sess.mu,
// 否则会与 complete/abort 的 sess.mu → us.mu 构成死锁环。
// onRemove 为可选回调,对每个被清理且关联了统一任务的会话回调 (ownerKey, taskID),
// 供调用方(持有 s.tasks)把任务标记为 failed;.part 已删、无法续传。
func (us *uploadSessionStore) cleanupIdle(cutoff time.Time, onRemove ...func(ownerKey, taskID string)) int {
	// LastActivity 的写入方(chunk / init)持 sess.mu,这里也必须持 sess.mu 读,
	// 否则后台 housekeeping 与在飞分块构成数据竞争。但取 sess.mu 时不能持有 us.mu,
	// 故先快照会话列表(与 closeAll 同样的模式),再逐个判定。
	us.mu.RLock()
	all := make([]*uploadSession, 0, len(us.sessions))
	for _, sess := range us.sessions {
		all = append(all, sess)
	}
	us.mu.RUnlock()

	cutoffUnix := cutoff.Unix()
	var stale []*uploadSession
	for _, sess := range all {
		sess.mu.Lock()
		if sess.LastActivity < cutoffUnix {
			// 与 complete/abort 同序:sess.mu → us.mu。复查实例是否仍在表内,
			// 避免并发 complete/abort 已摘除后重复回调 / 误删新会话。
			us.mu.Lock()
			if us.sessions[sess.ID] == sess {
				delete(us.sessions, sess.ID)
				stale = append(stale, sess)
			}
			us.mu.Unlock()
		}
		sess.mu.Unlock()
	}

	removed := 0
	for _, sess := range stale {
		// 关闭常驻句柄后再删临时文件(Windows 下打开中的文件无法删除)。
		sess.mu.Lock()
		sess.closePart()
		taskID := sess.TaskID
		ownerKey := sess.OwnerKey
		sess.mu.Unlock()
		// 删除临时文件是「尽力而为」,失败(如已被完成上传改名)不影响会话清理。
		_ = os.Remove(sess.DestAbs + ".part")
		if taskID != "" {
			for _, cb := range onRemove {
				cb(ownerKey, taskID)
			}
		}
		removed++
	}
	return removed
}

// ---- handlers ----

// uploadOwned 确认上传会话属于当前账号。它把 uploadId 限定为「创建者本人的续传凭据」,
// 不同账号拿到同一 ID 也按不存在处理,避免泄露会话是否存在。
func (s *Server) uploadOwned(r *http.Request, sess *uploadSession) bool {
	return sess.OwnerKey == playbackUserKey(r)
}

// handleUploadInit creates an upload session.
// Request: {"vpath":"/lib1/videos","name":"movie.mp4","size":12345}
// Response: {"uploadId":"...","received":0,"chunkSize":16777216}
func (s *Server) handleUploadInit(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath string `json:"vpath"`
		Name  string `json:"name"`
		Size  int64  `json:"size"`
		// UploadID 是上次会话的续传凭据。断网 / 失败后重试时带上它,
		// 服务端直接复用原会话与 .part,从已收字节继续;不传则按名字+大小匹配。
		UploadID string `json:"uploadId"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if req.Size < 0 {
		writeErr(w, 400, "文件大小不能为负数")
		return
	}
	if !SafeName(req.Name) {
		writeErr(w, 400, "文件名不合法")
		return
	}
	lib, dirAbs, err := s.cfg.Resolve(req.VPath)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(dirAbs) {
		writeErr(w, 403, "请通过「隐私保险箱」上传")
		return
	}
	// 与收集箱 / 解压预览保持一致:被排除和回收站目录不接纳写入,
	// 否则「完全隐藏」的路径仍可被上传落盘,且不会进索引。
	if s.excluded(lib, dirAbs) {
		writeErr(w, 403, "该目录已被排除")
		return
	}
	if s.inTrash(dirAbs) {
		writeErr(w, 403, "回收站内容无法上传")
		return
	}
	if hasForeignSystemSegment(dirAbs) {
		writeErr(w, 403, "该目录由 LinNasProMax 管理，已忽略")
		return
	}
	if lib.ReadOnly {
		writeErr(w, 403, errReadOnly.Error())
		return
	}
	if info, err := os.Stat(dirAbs); err != nil || !info.IsDir() {
		writeErr(w, 404, "目标目录不存在")
		return
	}
	if req.Size > 0 {
		// 磁盘水位:剩余空间装不下声明大小就拒绝,别把盘写满到上传中途。
		//
		// 拿不到剩余空间时不能当成「空间充足」放行——旧实现是
		// `derr == nil && free < size`,一旦 diskUsage 失败(目录不在本机卷上、
		// 网络路径失效、权限不足)就直接跳过整道检查,等于水位保护彻底失效:
		// 盘写满后连索引、日志都写不进去,只能人工清理。
		// 现在改成「拿不到余量 ⇒ 拒绝」,错误信息说清是探测失败而非空间不足。
		free, _, derr := diskUsageFn(dirAbs)
		if derr != nil {
			log.Printf("上传水位检查:无法读取 %s 剩余空间: %v\n", dirAbs, derr)
			writeErr(w, 503, "无法读取目标磁盘剩余空间,请检查磁盘是否在线后重试")
			return
		}
		if free < uint64(req.Size) {
			writeErr(w, 400, fmt.Sprintf("磁盘剩余空间不足:可用约 %.0f MB,本次上传需要约 %.0f MB", float64(free)/(1<<20), float64(req.Size)/(1<<20)))
			return
		}
	}
	// 全局单文件上限:init 按声明大小拦。未声明大小(size=0)的会话在 complete
	// 处按实际落盘大小复核(见 handleUploadComplete)。
	if s.cfg.MaxFileMB > 0 && req.Size > int64(s.cfg.MaxFileMB)<<20 {
		writeErr(w, 400, fmt.Sprintf("单文件超过上限 %d MB", s.cfg.MaxFileMB))
		return
	}
	owner := playbackUserKey(r)
	var sess *uploadSession
	if req.UploadID != "" {
		if old, ok := s.uploads.get(req.UploadID); ok && s.uploadOwned(r, old) && !old.Space &&
			filepath.Dir(old.DestAbs) == filepath.Clean(dirAbs) && old.Size == req.Size &&
			s.uploads.isCurrent(old) {
			// 续传:同一个 .part 继续写,不再分配新名字(避免出现「名字 (1)」并从头重传)。
			sess = old
		}
	}
	if sess == nil && req.UploadID != "" {
		// complete 的响应丢了:客户端拿着同一个 uploadId 重试。告诉它字节已全收,
		// 它随后重发 complete 会拿到幂等成功,而不是另起会话把整份文件重传。
		if done, ok := s.uploads.completedBy(req.UploadID, owner); ok {
			writeJSON(w, 200, map[string]any{
				"uploadId": req.UploadID, "received": done.Size,
				"chunkSize": chunkSize, "taskId": done.TaskID,
			})
			return
		}
	}
	if sess == nil {
		var err error
		sess, err = s.uploads.reserve(owner, lib.ID, dirAbs, req.Name, req.Size)
		if err != nil {
			writeErr(w, 500, "准备上传失败: "+err.Error())
			return
		}
	}
	// 续传的 init 可能与在飞 chunk 并发(弱网重试 init 是产品鼓励的行为):
	// Received / TaskID 都是 sess.mu 保护的字段(P1-5),这里必须持锁读改写,
	// 否则和 handleUploadChunk 的 `sess.Received += n` 构成数据竞争。
	sess.mu.Lock()
	defer sess.mu.Unlock()
	// 续传握手(含新建会话)也算一次活动:客户端可能长时间停在 init 与首块之间,
	// 若不刷新会被 cleanupIdle 当成闲置会话清掉。
	sess.LastActivity = time.Now().Unix()
	// 纳入统一任务中心:库上传建任务并回填 TaskID,使进度 / 状态跨端可见。
	// Space 附件上传不建任务(属对话空间,生命周期短且不经任务中心管理)。
	// 续传复用旧会话时沿用原 TaskID,不重复建任务。
	meta, _ := json.Marshal(map[string]string{
		"uploadId": sess.ID,
		"vpath":    req.VPath,
		"name":     req.Name,
	})
	if tk := s.tasks.findByUploadID(owner, sess.ID); tk != nil {
		// 续传:沿用原任务,只把已收字节与状态对齐。
		sess.TaskID = tk.ID
		s.tasks.updateProgress(owner, tk.ID, sess.Received)
		s.tasks.setState(owner, tk.ID, TaskRunning, "")
	} else if tk := s.tasks.add(owner, &Task{
		Kind:       TaskKindUpload,
		State:      TaskRunning,
		Title:      req.Name,
		TotalBytes: req.Size,
		DoneBytes:  sess.Received,
		Origin:     taskOrigin(r),
		Meta:       meta,
	}); tk != nil {
		sess.TaskID = tk.ID
	}
	writeJSON(w, 200, map[string]any{
		"uploadId":  sess.ID,
		"received":  sess.Received,
		"chunkSize": chunkSize,
		"taskId":    sess.TaskID,
	})
}

// handleUploadStatus reports progress for resume.
func (s *Server) handleUploadStatus(w http.ResponseWriter, r *http.Request) {
	sess, ok := s.uploads.get(r.URL.Query().Get("id"))
	if !ok {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	if !s.uploadOwned(r, sess) {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	sess.mu.Lock()
	defer sess.mu.Unlock()
	if !s.uploads.isCurrent(sess) {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	writeJSON(w, 200, map[string]any{
		"received":  sess.Received,
		"size":      sess.Size,
		"chunkSize": chunkSize,
		"done":      sess.Received >= sess.Size,
	})
}

// handleUploadChunk appends one chunk. Query: id, offset. Body: raw bytes.
func (s *Server) handleUploadChunk(w http.ResponseWriter, r *http.Request) {
	id := r.URL.Query().Get("id")
	offset, err := strconv.ParseInt(r.URL.Query().Get("offset"), 10, 64)
	if err != nil {
		writeErr(w, 400, "offset 无效")
		return
	}
	sess, ok := s.uploads.get(id)
	if !ok {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	if !s.uploadOwned(r, sess) {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	sess.mu.Lock()
	defer sess.mu.Unlock()
	if !s.uploads.isCurrent(sess) {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	if offset != sess.Received {
		writeErr(w, 409, fmt.Sprintf("offset 不匹配,期望 %d,收到 %d", sess.Received, offset))
		return
	}
	// 任务中心请求暂停:返回机器可读 code=upload_paused,保留 .part 与进度,
	// 客户端应停止推送(识别为暂停而非失败),等 resume 后从 offset 续传。
	if sess.Paused {
		writeErrCode(w, 409, "upload_paused", "上传已暂停")
		return
	}
	maxChunk := int64(chunkSize)
	if sess.Space {
		sp := s.spaceStore()
		if sp == nil {
			writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
			return
		}
		sp.uploadMu.Lock()
		defer sp.uploadMu.Unlock()
		budget, err := s.spaceUploadBudget(sp, sess.Owner, sess.ID)
		if err != nil {
			writeErr(w, 500, "校验对话空间配额失败: "+err.Error())
			return
		}
		allowance := budget - sess.Received
		if allowance <= 0 {
			writeErr(w, http.StatusRequestEntityTooLarge, "附件超过单文件上限或对话空间配额")
			return
		}
		if allowance < maxChunk {
			maxChunk = allowance
		}
	}
	if sess.Size > 0 {
		remaining := sess.Size - sess.Received
		if remaining <= 0 {
			writeErr(w, 409, "上传数据已达到声明大小")
			return
		}
		if remaining < maxChunk {
			maxChunk = remaining
		}
	} else if !sess.Space && r.ContentLength > 0 {
		// 未声明大小的非空间会话只允许空文件:带数据的分块一律拒绝。
		// 否则 size=0 可绕过所有大小校验,把磁盘灌满(自我 DoS)。
		// 对话空间会话不走这里——它上面已按 spaceUploadBudget 扣减配额,
		// maxChunk 被压到剩余额度,未知大小同样绕不过配额(见 space_test)。
		writeErr(w, 409, "上传未声明文件大小,拒绝接收数据")
		return
	}
	if r.ContentLength > maxChunk {
		writeErr(w, http.StatusRequestEntityTooLarge, "分块超过允许大小")
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, maxChunk)

	// 并发闸门 + 上传限速:超出「同时上传数」的分片请求在这里排队。
	if release, gerr := s.acquireTransfer(r.Context(), false); gerr != nil {
		return
	} else {
		defer release()
	}
	s.wrapUpload(r)

	// 复用会话常驻句柄;TRUNCATE/SEEK 只用于丢弃上次失败分片可能残留的尾部。
	f, err := sess.partFile()
	if err != nil {
		writeErr(w, 500, "写文件失败: "+err.Error())
		return
	}
	start := sess.Received
	if err := f.Truncate(start); err != nil {
		sess.closePart()
		writeErr(w, 500, "准备临时文件失败: "+err.Error())
		return
	}
	if _, err := f.Seek(start, io.SeekStart); err != nil {
		sess.closePart()
		writeErr(w, 500, "定位临时文件失败: "+err.Error())
		return
	}
	// 复用 256 KiB 缓冲,减少分片写入的系统调用次数。
	buf := uploadCopyBuf.Get().(*[]byte)
	acquireIOSlot() // 并行上传过多时互相打断磁头;令牌把在飞的磁盘写压到小窗口
	n, copyErr := io.CopyBuffer(f, r.Body, *buf)
	releaseIOSlot()
	uploadCopyBuf.Put(buf)
	if copyErr != nil {
		// 回滚到分片起点后关闭句柄:错误分支较少发生,重试时会重新打开。
		if truncateErr := f.Truncate(start); truncateErr != nil {
			sess.closePart()
			writeErr(w, 500, "回滚不完整分块失败: "+truncateErr.Error())
			return
		}
		sess.closePart()
		var maxErr *http.MaxBytesError
		if errors.As(copyErr, &maxErr) {
			writeErr(w, http.StatusRequestEntityTooLarge, "分块超过允许大小")
			return
		}
		writeErr(w, 500, "接收数据失败: "+copyErr.Error())
		return
	}
	if sess.Size <= 0 {
		// 双保险:chunked 编码下 ContentLength 为 -1,预检放行;真读到数据立即回滚。
		// 未声明大小的会话只允许空文件,Received 永远停在 0。
		if n > 0 {
			if truncateErr := f.Truncate(start); truncateErr != nil {
				sess.closePart()
				writeErr(w, 500, "回滚未声明大小分块失败: "+truncateErr.Error())
				return
			}
		}
		sess.closePart()
		writeErr(w, 409, "上传未声明文件大小,拒绝接收数据")
		return
	}
	if n == 0 {
		sess.closePart()
		writeErr(w, 400, "上传分块不能为空")
		return
	}
	sess.Received += n
	sess.LastActivity = time.Now().Unix()
	// 进度上报到统一任务中心(节流写盘由 TaskManager 负责)。TaskID 在锁内读取安全。
	if sess.TaskID != "" {
		s.tasks.updateProgress(playbackUserKey(r), sess.TaskID, sess.Received)
	}
	writeJSON(w, 200, map[string]any{"received": sess.Received})
}

// handleUploadComplete renames .part to the final file.
func (s *Server) handleUploadComplete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		UploadID string `json:"uploadId"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	sess, ok := s.uploads.get(req.UploadID)
	if !ok {
		// 已完成过的会话(complete 响应丢失后重试):幂等返回原结果,不再从头上传。
		if done, ok := s.uploads.completedBy(req.UploadID, playbackUserKey(r)); ok {
			writeJSON(w, 200, map[string]string{"vpath": done.VPath, "name": done.Name})
			return
		}
		writeErr(w, 404, "上传会话不存在")
		return
	}
	if !s.uploadOwned(r, sess) {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	sess.mu.Lock()
	defer sess.mu.Unlock()
	if !s.uploads.isCurrent(sess) {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	if sess.Size != sess.Received {
		if sess.Size > 0 {
			writeErr(w, 409, fmt.Sprintf("已接收 %d 字节,声明大小为 %d 字节", sess.Received, sess.Size))
		} else {
			// 防御:未声明大小的会话不该收到任何数据(分块阶段已拦)
			writeErr(w, 409, "上传未声明文件大小")
		}
		return
	}
	// 全局单文件上限复核:size=0 未声明会话在此按实际落盘大小拦;
	// 声明大小超过上限的已在 init 拒绝,这里兜住「声明后改小」的绕过。
	if s.cfg.MaxFileMB > 0 && !sess.Space {
		if sess.part != nil {
			if st, serr := sess.part.Stat(); serr == nil && st.Size() > int64(s.cfg.MaxFileMB)<<20 {
				sess.closePart()
				s.uploads.remove(sess)
				_ = os.Remove(sess.DestAbs + ".part")
				writeErr(w, http.StatusRequestEntityTooLarge, fmt.Sprintf("文件超过单文件上限 %d MB", s.cfg.MaxFileMB))
				return
			}
		}
	}
	// 对话空间附件:落到 space/files 并写入附件表,不进入文件索引。
	if sess.Space {
		att, err := s.finalizeSpaceUpload(sess)
		if errors.Is(err, errSpaceQuota) || errors.Is(err, errSpaceFileTooLarge) {
			writeErr(w, http.StatusRequestEntityTooLarge, err.Error())
			return
		}
		if err != nil {
			writeErr(w, 500, "完成失败: "+err.Error())
			return
		}
		s.uploads.remove(sess)
		writeJSON(w, 200, map[string]any{"attachment": att})
		return
	}
	lib := s.cfg.LibraryByID(sess.LibID)
	if lib == nil {
		sess.closePart()
		writeErr(w, 500, "存储库已移除")
		return
	}
	// 完成前重校验目标目录:创建会话到 complete 之间目录可能被删掉或
	// 存储库路径被改过,此时明确报错而不是让 rename 抛一个晦涩的失败。
	if sess.DestAbs != "" {
		if info, err := os.Stat(filepath.Dir(sess.DestAbs)); err != nil || !info.IsDir() {
			sess.closePart()
			writeErr(w, 409, "目标目录已不存在,请重新上传")
			return
		}
		// 会话创建后配置可能被改过(库转只读、目录被加入排除),complete 必须
		// 复用 init 的守卫,不能让旧会话把文件落进「完全隐藏」的路径。
		if s.excluded(lib, sess.DestAbs) {
			sess.closePart()
			writeErr(w, http.StatusForbidden, "该目录已被排除")
			return
		}
		if lib.ReadOnly {
			sess.closePart()
			writeErr(w, http.StatusForbidden, errReadOnly.Error())
			return
		}
		// 同名防覆盖:init 时目标不存在,但会话期间别人可能已写入同名文件。
		// 直接 Rename 会静默覆盖它(Windows 上目标被占用还会报晦涩错误);
		// 只有确认「不存在」才继续,探测失败一律拒绝,避免绕过检查。
		if _, err := os.Lstat(sess.DestAbs); err == nil {
			sess.closePart()
			writeErr(w, http.StatusConflict, "目标文件已存在,未覆盖")
			return
		} else if !errors.Is(err, os.ErrNotExist) {
			sess.closePart()
			writeErr(w, 500, "检查目标文件失败: "+err.Error())
			return
		}
	}
	// Windows 下重命名前必须先关闭常驻句柄。
	partMissing := false
	if _, statErr := os.Stat(sess.DestAbs + ".part"); errors.Is(statErr, os.ErrNotExist) {
		if sess.Received == 0 {
			// 空文件从未推送分块,自然没有 .part:直接落 0 字节文件。
			partMissing = true
		} else {
			sess.closePart()
			writeErr(w, 500, "完成失败: 临时文件丢失")
			return
		}
	}
	sess.closePart()
	if partMissing {
		// O_EXCL 而不是 WriteFile:探测与落盘之间若有别的请求抢先创建了同名文件,
		// 宁可报 409 也不能把对方已完成的文件截断成 0 字节。
		f, werr := os.OpenFile(sess.DestAbs, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o644)
		if werr != nil {
			if errors.Is(werr, os.ErrExist) {
				writeErr(w, http.StatusConflict, "目标文件已存在,未覆盖")
			} else {
				writeErr(w, 500, "完成失败: "+werr.Error())
			}
			return
		}
		if cerr := f.Close(); cerr != nil {
			writeErr(w, 500, "完成失败: "+cerr.Error())
			return
		}
	} else if err := os.Rename(sess.DestAbs+".part", sess.DestAbs); err != nil {
		writeErr(w, 500, "完成失败: "+err.Error())
		return
	}
	invalidateDirCache(filepath.Dir(sess.DestAbs))
	s.uploads.markComplete(sess, playbackUserKey(r), VirtualPath(lib, sess.DestAbs), filepath.Base(sess.DestAbs))
	s.uploads.remove(sess)
	// 上传完成:任务置 done(保留在中心供历史 / 移除)。
	if sess.TaskID != "" {
		s.tasks.setState(playbackUserKey(r), sess.TaskID, TaskDone, "")
	}
	s.indexUpdate(IndexChange{Add: VirtualPath(lib, sess.DestAbs)})
	writeJSON(w, 200, map[string]string{
		"vpath": VirtualPath(lib, sess.DestAbs),
		"name":  filepath.Base(sess.DestAbs),
	})
}

// handleUploadAbort discards a session and its partial file (used when the
// user cancels an upload).
func (s *Server) handleUploadAbort(w http.ResponseWriter, r *http.Request) {
	var req struct {
		UploadID string `json:"uploadId"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	sess, ok := s.uploads.get(req.UploadID)
	if !ok {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	if !s.uploadOwned(r, sess) {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	sess.mu.Lock()
	defer sess.mu.Unlock()
	if !s.uploads.isCurrent(sess) {
		writeErr(w, 404, "上传会话不存在")
		return
	}
	// 先关闭常驻句柄,否则 Windows 上删除会失败(文件被占用)。
	sess.closePart()
	if err := os.Remove(sess.DestAbs + ".part"); err != nil && !errors.Is(err, os.ErrNotExist) {
		writeErr(w, 500, "清理临时文件失败: "+err.Error())
		return
	}
	s.uploads.remove(sess)
	// 用户取消上传:任务置 canceled(.part 已删,不可续传)。
	if sess.TaskID != "" {
		s.tasks.setState(playbackUserKey(r), sess.TaskID, TaskCanceled, "")
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// ---- helpers ----

// taskOrigin 从请求推断任务发起端,仅用于任务中心展示,不参与鉴权。
func taskOrigin(r *http.Request) string {
	if strings.Contains(strings.ToLower(r.Header.Get("User-Agent")), "okhttp") {
		return "android"
	}
	return "web"
}

// registerUploadTaskHooks 把 upload 任务的 pause/resume/cancel 副作用接到
// uploadSession 上。由 NewServer 调用,保持 tasks.go 通用、无 kind 依赖。
func registerUploadTaskHooks(s *Server) {
	s.taskHooks[TaskKindUpload] = func(t *Task, action string) bool {
		return s.uploadTaskAction(t, action)
	}
}

// uploadTaskAction 对 upload 任务执行 pause / resume / cancel 副作用。
// pause/resume 置位 / 清除 session.Paused(chunk 门控);cancel 删除 .part 并移除会话。
func (s *Server) uploadTaskAction(t *Task, action string) bool {
	if t == nil {
		return true
	}
	var meta struct {
		UploadID string `json:"uploadId"`
	}
	if t.Meta == nil || json.Unmarshal(t.Meta, &meta) != nil || meta.UploadID == "" {
		return true // 无关联会话(如重启后),放行状态切换
	}
	sess, ok := s.uploads.get(meta.UploadID)
	if !ok {
		return true // 会话已不存在,放行(任务仅做状态记录)
	}
	switch action {
	case "pause":
		sess.mu.Lock()
		sess.Paused = true
		sess.mu.Unlock()
		return true
	case "resume":
		sess.mu.Lock()
		sess.Paused = false
		sess.mu.Unlock()
		return true
	case "cancel":
		// 复用既有 abort 清理逻辑:关句柄 + 删 .part + 移除会话。
		sess.mu.Lock()
		sess.closePart()
		sess.mu.Unlock()
		_ = os.Remove(sess.DestAbs + ".part")
		s.uploads.remove(sess)
		return true
	}
	return true
}

// newUploadID 生成上传会话 ID。它是继续上传的 bearer 凭据,
// 熵源失败时必须报错,不能返回全零 ID 造成会话互相覆盖。
func newUploadID() (string, error) {
	b := make([]byte, 16)
	if _, err := rand.Read(b); err != nil {
		return "", fmt.Errorf("生成上传 ID 失败: %w", err)
	}
	return hex.EncodeToString(b), nil
}

// uniqueName finds "name (1).ext", "name (2).ext" ... inside dir.
func uniqueName(dir, name string) string {
	x := filepath.Ext(name)
	base := strings.TrimSuffix(name, x)
	for i := 1; ; i++ {
		cand := fmt.Sprintf("%s (%d)%s", base, i, x)
		if _, err := os.Stat(filepath.Join(dir, cand)); err != nil {
			return cand
		}
	}
}
