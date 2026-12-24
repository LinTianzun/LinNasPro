package main

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"io"
	"math"
	"net/http"
	"os"
	"sort"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  保险箱导出异步任务(POST /api/vault/temp?async=1)
//
//  大文件导出要几十秒到几分钟:同步请求会一直占着连接,客户端也没法显示进度
//  或取消。异步模式下请求立即返回任务快照,后台解密落盘,客户端轮询
//  GET /api/vault/temp/status?id= 看进度,必要时 POST /api/vault/temp/cancel?id=
//  取消(立刻停止拷贝并删除残片明文)。
//
//  约束:
//   - 同时最多 vaultTempExportConcurrency 个导出真正落盘,机械盘上排队而不是互相拖慢;
//   - 同一 owner 同一路径导出中时复用同一个任务,重复点播不会重复解密;
//   - 已导出完成的文件仍由 transcodeTemps.findKey 复用,异步请求直接回 done;
//   - 任务只对发起者可见(owner 校验),终态任务保留 15 分钟后清理;
//   - 任务持有 vmk 副本,结束即清零,不依赖请求结束后的会话状态。
// ============================================================

const (
	vaultTempJobPending   = "pending"
	vaultTempJobRunning   = "running"
	vaultTempJobDone      = "done"
	vaultTempJobFailed    = "failed"
	vaultTempJobCancelled = "cancelled"

	// 同时真正执行解密的导出数:机械盘上超过 2 个并发会互相抢随机读写,反而更慢。
	vaultTempExportConcurrency = 2
	// 终态任务的保留时间(秒级进度查询偶尔晚到也还能拿到结果)。
	vaultTempJobKeepDone = 15 * time.Minute
	// 同一登录态每分钟最多发起多少次导出(含异步/同步、复用命中不额外计费口径一致)。
	// 正常点播远低于此;脚本刷 /api/vault/temp 起大量解密任务会被 429 + Retry-After 拦住。
	vaultTempStartMaxPerMin = 20
	// 排队超过该时长仍未拿到并发槽 → 自动失败,避免异常任务长期占着临时文件名额。
	vaultTempPendingMax = 10 * time.Minute
	// 运行中超过该时长无任何进度 → 判定卡死并取消,由 runVaultTempExport 清理残片。
	vaultTempRunningMax = 30 * time.Minute
	// 未提交的保留条目 / 目录里未登记的残片超过该时长视为孤儿占用。
	vaultTempOrphanMaxAge = 30 * time.Minute
)

// vaultTempStartLimiter 按 owner 限制导出创建频率;测试可直接替换/重置。
var vaultTempStartLimiter = newRateLimiter()

// vaultExportYieldDelay 是播放转码进行中时,后台导出每拷贝 512KiB 后主动让出的时长(测试可调)。
var vaultExportYieldDelay = 25 * time.Millisecond

// vaultTempExportSlots 是导出任务的全局并发闸门。测试直接复用即可。
var vaultTempExportSlots = make(chan struct{}, vaultTempExportConcurrency)

// vaultTempExportAfterAcquire 仅测试使用:拿到并发槽后回调,用于观测同时在跑的导出数。
var vaultTempExportAfterAcquire func()

// vaultTempJob 描述一个后台导出任务;所有字段只在 vaultTempJobStore.mu 下读写。
type vaultTempJob struct {
	id         string
	owner      string
	key        string
	tok        string // 预留的 /api/temp?sid= 令牌
	path       string // 临时落盘路径
	state      string
	done       int64
	total      int64
	url        string
	bytes      int64
	errMsg     string
	cancel     context.CancelFunc
	createdAt  time.Time
	startedAt  time.Time
	finishedAt time.Time
	// 速率估算:记录上一次进度采样点,用指数滑动平均抹平单次抖动。
	lastReportAt    time.Time
	lastReportBytes int64
	speedBps        int64
}

// vaultTempJobView 是对外的 JSON 快照。Done/Total 为字节数,Percent 为 0-100。
type vaultTempJobView struct {
	ID            string `json:"id,omitempty"`
	State         string `json:"state"`
	Done          int64  `json:"done"`
	Total         int64  `json:"total"`
	Percent       int    `json:"percent"`
	URL           string `json:"url,omitempty"`
	Bytes         int64  `json:"bytes,omitempty"`
	Error         string `json:"error,omitempty"`
	QueuePosition int    `json:"queuePosition,omitempty"`
	SpeedBps      int64  `json:"speedBps,omitempty"`
	EtaSeconds    int    `json:"etaSeconds,omitempty"`
}

func (j *vaultTempJob) viewLocked() vaultTempJobView {
	v := vaultTempJobView{
		ID:    j.id,
		State: j.state,
		Done:  j.done,
		Total: j.total,
		URL:   j.url,
		Bytes: j.bytes,
		Error: j.errMsg,
	}
	switch j.state {
	case vaultTempJobDone:
		v.Percent = 100
	case vaultTempJobPending, vaultTempJobRunning:
		if j.total > 0 {
			p := int(j.done * 100 / j.total)
			if p < 0 {
				p = 0
			}
			if p > 99 {
				p = 99
			}
			v.Percent = p
		}
		if j.state == vaultTempJobRunning && j.speedBps > 0 {
			v.SpeedBps = j.speedBps
			if j.total > j.done {
				eta := float64(j.total-j.done) / float64(j.speedBps)
				v.EtaSeconds = int(math.Ceil(eta))
			}
		}
	}
	return v
}

type vaultTempJobStore struct {
	mu   sync.Mutex
	jobs map[string]*vaultTempJob
}

var vaultTempJobs = &vaultTempJobStore{jobs: map[string]*vaultTempJob{}}

func newVaultTempJobID() (string, error) {
	raw := make([]byte, 16)
	if _, err := rand.Read(raw); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(raw), nil
}

func (j *vaultTempJobStore) add(job *vaultTempJob) {
	j.mu.Lock()
	j.jobs[job.id] = job
	j.mu.Unlock()
}

// queuePositionsLocked 计算当前排队中(pending)任务的位置:1 表示下一个拿到并发槽。
// 全局槽位共享,按 createdAt + id 稳定排序。调用方需持有 j.mu。
func (j *vaultTempJobStore) queuePositionsLocked() map[string]int {
	pending := make([]*vaultTempJob, 0)
	for _, job := range j.jobs {
		if job.state == vaultTempJobPending {
			pending = append(pending, job)
		}
	}
	sort.Slice(pending, func(a, b int) bool {
		if !pending[a].createdAt.Equal(pending[b].createdAt) {
			return pending[a].createdAt.Before(pending[b].createdAt)
		}
		return pending[a].id < pending[b].id
	})
	pos := make(map[string]int, len(pending))
	for i, job := range pending {
		pos[job.id] = i + 1
	}
	return pos
}

func (j *vaultTempJobStore) withQueueLocked(job *vaultTempJob, pos map[string]int) vaultTempJobView {
	v := job.viewLocked()
	if v.State == vaultTempJobPending {
		v.QueuePosition = pos[job.id]
	}
	return v
}

// findRunning 找同一 owner 同一路径正在导出/排队的任务,返回其快照。
func (j *vaultTempJobStore) findRunning(owner, key string) (vaultTempJobView, bool) {
	j.mu.Lock()
	defer j.mu.Unlock()
	for _, job := range j.jobs {
		if job.owner != owner || job.key != key {
			continue
		}
		if job.state == vaultTempJobPending || job.state == vaultTempJobRunning {
			return j.withQueueLocked(job, j.queuePositionsLocked()), true
		}
	}
	return vaultTempJobView{}, false
}

func (j *vaultTempJobStore) viewFor(id, owner string) (vaultTempJobView, bool) {
	j.mu.Lock()
	defer j.mu.Unlock()
	job, ok := j.jobs[id]
	if !ok || job.owner != owner {
		return vaultTempJobView{}, false
	}
	return j.withQueueLocked(job, j.queuePositionsLocked()), true
}

// listFor 返回某 owner 的任务快照:运行中 → 排队中(按位置) → 最近结束的终态,最多 limit 条。
func (j *vaultTempJobStore) listFor(owner string, limit int) []vaultTempJobView {
	j.mu.Lock()
	defer j.mu.Unlock()
	pos := j.queuePositionsLocked()
	rows := make([]vaultTempJobView, 0)
	for _, job := range j.jobs {
		if job.owner != owner {
			continue
		}
		rows = append(rows, j.withQueueLocked(job, pos))
	}
	rank := func(v vaultTempJobView) int {
		switch v.State {
		case vaultTempJobRunning:
			return 0
		case vaultTempJobPending:
			return 1
		default:
			return 2
		}
	}
	sort.Slice(rows, func(a, b int) bool {
		ra, rb := rank(rows[a]), rank(rows[b])
		if ra != rb {
			return ra < rb
		}
		if ra == 1 {
			return rows[a].QueuePosition < rows[b].QueuePosition
		}
		return rows[a].ID < rows[b].ID
	})
	if limit > 0 && len(rows) > limit {
		rows = rows[:limit]
	}
	return rows
}

func (j *vaultTempJobStore) markRunning(id string) bool {
	j.mu.Lock()
	defer j.mu.Unlock()
	job, ok := j.jobs[id]
	if !ok || job.state != vaultTempJobPending {
		return false
	}
	now := time.Now()
	job.state = vaultTempJobRunning
	job.startedAt = now
	job.lastReportAt = now
	job.lastReportBytes = job.done
	return true
}

func (j *vaultTempJobStore) setProgress(id string, done int64) {
	j.mu.Lock()
	defer j.mu.Unlock()
	job, ok := j.jobs[id]
	if !ok || job.state != vaultTempJobRunning {
		return
	}
	if done <= job.done {
		return
	}
	now := time.Now()
	if !job.lastReportAt.IsZero() {
		if dt := now.Sub(job.lastReportAt).Seconds(); dt > 0 {
			inst := float64(done-job.lastReportBytes) / dt
			if inst > 0 {
				if job.speedBps > 0 {
					job.speedBps = int64(0.6*float64(job.speedBps) + 0.4*inst)
				} else {
					job.speedBps = int64(inst)
				}
			}
		}
	}
	job.lastReportAt = now
	job.lastReportBytes = done
	job.done = done
}

// sweepStale 处理异常占用:排队超时 / 运行卡死(长时间无进度)的任务标记失败,
// 并返回它们的 cancel 与临时令牌,由调用方取消协程并释放明文条目。
func (j *vaultTempJobStore) sweepStale(now time.Time) (cancels []context.CancelFunc, toks []string) {
	j.mu.Lock()
	defer j.mu.Unlock()
	for _, job := range j.jobs {
		switch job.state {
		case vaultTempJobPending:
			if now.Sub(job.createdAt) <= vaultTempPendingMax {
				continue
			}
			job.state = vaultTempJobFailed
			job.errMsg = "排队超时,请重试"
			job.finishedAt = now
		case vaultTempJobRunning:
			ref := job.startedAt
			if job.lastReportAt.After(ref) {
				ref = job.lastReportAt
			}
			if ref.IsZero() {
				ref = job.createdAt
			}
			if now.Sub(ref) <= vaultTempRunningMax {
				continue
			}
			job.state = vaultTempJobFailed
			job.errMsg = "导出超时,请重试"
			job.finishedAt = now
		default:
			continue
		}
		if job.cancel != nil {
			cancels = append(cancels, job.cancel)
			job.cancel = nil
		}
		if job.tok != "" {
			toks = append(toks, job.tok)
		}
	}
	return cancels, toks
}

func (j *vaultTempJobStore) finishDone(id, url string, size int64) {
	j.mu.Lock()
	defer j.mu.Unlock()
	job, ok := j.jobs[id]
	if !ok || job.state == vaultTempJobCancelled || job.state == vaultTempJobDone {
		return
	}
	job.state = vaultTempJobDone
	job.done = size
	job.total = size
	job.url = url
	job.bytes = size
	job.errMsg = ""
	job.finishedAt = time.Now()
	job.cancel = nil
}

func (j *vaultTempJobStore) finishFailed(id, msg string) {
	j.mu.Lock()
	defer j.mu.Unlock()
	job, ok := j.jobs[id]
	if !ok || job.state == vaultTempJobCancelled || job.state == vaultTempJobDone {
		return
	}
	job.state = vaultTempJobFailed
	job.errMsg = msg
	job.finishedAt = time.Now()
	job.cancel = nil
}

func (j *vaultTempJobStore) finishCancelled(id string) {
	j.mu.Lock()
	defer j.mu.Unlock()
	job, ok := j.jobs[id]
	if !ok || job.state == vaultTempJobDone || job.state == vaultTempJobFailed {
		return
	}
	job.state = vaultTempJobCancelled
	job.finishedAt = time.Now()
	job.cancel = nil
}

// cancel 取消任务(仅发起者可取消)。已结束的任务原样返回当前状态。
func (j *vaultTempJobStore) cancel(id, owner string) (vaultTempJobView, bool) {
	j.mu.Lock()
	job, ok := j.jobs[id]
	if !ok || job.owner != owner {
		j.mu.Unlock()
		return vaultTempJobView{}, false
	}
	cancel := job.cancel
	if job.state == vaultTempJobPending || job.state == vaultTempJobRunning {
		job.state = vaultTempJobCancelled
		job.finishedAt = time.Now()
		job.cancel = nil
	}
	view := job.viewLocked()
	j.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	return view, true
}

// prune 清理超过保留期的终态任务。
func (j *vaultTempJobStore) prune(now time.Time) {
	j.mu.Lock()
	defer j.mu.Unlock()
	for id, job := range j.jobs {
		if job.finishedAt.IsZero() {
			continue
		}
		if now.Sub(job.finishedAt) > vaultTempJobKeepDone {
			delete(j.jobs, id)
		}
	}
}

// cancelOwner 取消并移除某个登录态的全部导出任务(锁定保险箱时调用)。
func (j *vaultTempJobStore) cancelOwner(owner string) {
	j.mu.Lock()
	for id, job := range j.jobs {
		if job.owner != owner {
			continue
		}
		if job.cancel != nil {
			job.cancel()
		}
		delete(j.jobs, id)
	}
	j.mu.Unlock()
}

// cancelAll 取消并清空所有任务(关机 / 测试清理)。
func (j *vaultTempJobStore) cancelAll() {
	j.mu.Lock()
	var cancels []context.CancelFunc
	for _, job := range j.jobs {
		if job.cancel != nil {
			cancels = append(cancels, job.cancel)
		}
	}
	j.jobs = map[string]*vaultTempJob{}
	j.mu.Unlock()
	for _, c := range cancels {
		c()
	}
}

// wantAsyncVaultTemp 判断本次导出是否走异步任务(async=1/true/yes)。
func wantAsyncVaultTemp(r *http.Request) bool {
	switch strings.ToLower(strings.TrimSpace(r.URL.Query().Get("async"))) {
	case "1", "true", "yes":
		return true
	}
	return false
}

// writeVaultTempErr 把 reserve 的错误码翻成统一的中文错误响应。
func writeVaultTempErr(w http.ResponseWriter, code int) {
	switch code {
	case http.StatusNotImplemented:
		writeErr(w, code, "服务端未启用临时导读区")
	case http.StatusServiceUnavailable:
		writeErr(w, code, "临时导出数已满,请稍后再试")
	default:
		writeErr(w, code, "分配临时地址失败")
	}
}

// startVaultTempJob 处理异步导出请求:复用已完成条目 / 进行中的任务,否则新建后台任务。
func (s *Server) startVaultTempJob(w http.ResponseWriter, r *http.Request, vmk []byte, abs string, encrypted bool, total int64, owner, key string) {
	if existing, ok := transcodeTemps.findKey(owner, key); ok {
		if ent, iok := transcodeTemps.lookup(existing, owner); iok {
			size := ent.size
			s.addAudit(r, "vault.temp.export", http.StatusOK, "reuse")
			writeJSON(w, 200, vaultTempJobView{
				State:   vaultTempJobDone,
				Done:    size,
				Total:   size,
				Percent: 100,
				URL:     "/api/temp?sid=" + existing,
				Bytes:   size,
			})
			return
		}
	}
	if view, ok := vaultTempJobs.findRunning(owner, key); ok {
		s.addAudit(r, "vault.temp.export", http.StatusOK, "job="+view.ID+" reuse")
		writeJSON(w, 200, view)
		return
	}
	vaultTempJobs.prune(time.Now())
	tok, code := transcodeTemps.reserve(owner, transcodeTempTTL)
	if code != 0 {
		writeVaultTempErr(w, code)
		return
	}
	ent, ok := transcodeTemps.lookup(tok, owner)
	if !ok {
		transcodeTemps.release(tok)
		writeErr(w, 500, "分配临时地址失败")
		return
	}
	transcodeTemps.setKey(tok, key)
	jobID, jerr := newVaultTempJobID()
	if jerr != nil {
		transcodeTemps.release(tok)
		writeErr(w, 500, "分配临时任务失败")
		return
	}
	ctx, cancel := context.WithCancel(context.Background())
	job := &vaultTempJob{
		id:        jobID,
		owner:     owner,
		key:       key,
		tok:       tok,
		path:      ent.path,
		state:     vaultTempJobPending,
		total:     total,
		cancel:    cancel,
		createdAt: time.Now(),
	}
	vaultTempJobs.add(job)
	// 后台解密要用到 vmk;请求返回后外层 defer 会清零原切片,这里先复制一份交给任务。
	vmkCopy := append([]byte(nil), vmk...)
	go runVaultTempExport(ctx, jobID, tok, ent.path, abs, encrypted, total, vmkCopy)
	s.addAudit(r, "vault.temp.export", http.StatusOK, "job="+jobID)
	if view, ok := vaultTempJobs.viewFor(jobID, owner); ok {
		writeJSON(w, 200, view)
		return
	}
	writeJSON(w, 200, map[string]any{"id": jobID, "state": vaultTempJobPending})
}

// runVaultTempExport 后台执行解密/拷贝。无论成功、失败还是被取消都会清理临时条目。
func runVaultTempExport(ctx context.Context, jobID, tok, entryPath, abs string, encrypted bool, total int64, vmk []byte) {
	defer zeroKeyBytes(vmk)
	var failMsg string
	committed := false
	defer func() {
		if committed {
			return
		}
		transcodeTemps.release(tok)
		if ctx.Err() != nil {
			vaultTempJobs.finishCancelled(jobID)
		} else if failMsg != "" {
			vaultTempJobs.finishFailed(jobID, failMsg)
		} else {
			vaultTempJobs.finishCancelled(jobID)
		}
	}()

	// 并发闸门:忙时排队,期间被取消就直接放弃(不占名额也不落盘)。
	select {
	case vaultTempExportSlots <- struct{}{}:
		defer func() { <-vaultTempExportSlots }()
	case <-ctx.Done():
		return
	}
	if !vaultTempJobs.markRunning(jobID) {
		return
	}
	if hook := vaultTempExportAfterAcquire; hook != nil {
		hook()
	}

	var src io.Reader
	var closer io.Closer
	if encrypted {
		ef, oerr := openEncryptedFile(abs, vmk)
		if oerr != nil {
			failMsg = "解密失败: " + oerr.Error()
			return
		}
		src, closer = ef, ef
	} else {
		f, oerr := os.Open(abs)
		if oerr != nil {
			failMsg = "文件不存在"
			return
		}
		src, closer = f, f
	}
	defer closer.Close()

	var lastReport time.Time
	onProgress := func(n int64) {
		now := time.Now()
		if n >= total || now.Sub(lastReport) >= 250*time.Millisecond {
			lastReport = now
			vaultTempJobs.setProgress(jobID, n)
		}
	}
	size, err := writePlainFileCtx(ctx, entryPath, src, onProgress)
	if err != nil {
		if ctx.Err() == nil {
			failMsg = "导出临时文件失败: " + err.Error()
		}
		return
	}
	if !transcodeTemps.commit(tok, size) {
		failMsg = "文件过大,不提供转码导出"
		return
	}
	_ = hideVaultPath(entryPath)
	committed = true
	vaultTempJobs.finishDone(jobID, "/api/temp?sid="+tok, size)
}

// handleVaultTempStatus GET /api/vault/temp/status?id=&vt=
// 返回导出任务快照: {id,state,done,total,percent,url?,bytes?,error?}。
func (s *Server) handleVaultTempStatus(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	zeroKeyBytes(vmk)
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" || strings.ContainsAny(id, "/\\") {
		writeErr(w, 400, "缺少任务编号")
		return
	}
	view, found := vaultTempJobs.viewFor(id, transcodeTempOwner(r))
	if !found {
		writeErr(w, 404, "导出任务不存在或已过期")
		return
	}
	writeJSON(w, 200, view)
}

// handleVaultTempCancel POST /api/vault/temp/cancel?id=&vt=
// 取消进行中的导出任务(仅发起者);已结束的任务返回当前状态。
func (s *Server) handleVaultTempCancel(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	zeroKeyBytes(vmk)
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" || strings.ContainsAny(id, "/\\") {
		writeErr(w, 400, "缺少任务编号")
		return
	}
	view, found := vaultTempJobs.cancel(id, transcodeTempOwner(r))
	if !found {
		s.addAudit(r, "vault.temp.cancel", http.StatusNotFound, "job="+id)
		writeErr(w, 404, "导出任务不存在或已过期")
		return
	}
	s.addAudit(r, "vault.temp.cancel", http.StatusOK, "job="+view.ID+" state="+view.State)
	writeJSON(w, 200, map[string]any{"ok": true, "id": view.ID, "state": view.State})
}

// handleVaultTempJobs GET /api/vault/temp/jobs?vt=
// 返回当前登录态的导出任务列表(运行中 / 排队中带位次 / 最近结束),便于客户端展示队列。
func (s *Server) handleVaultTempJobs(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	zeroKeyBytes(vmk)
	vaultTempJobs.prune(time.Now())
	writeJSON(w, 200, map[string]any{"jobs": vaultTempJobs.listFor(transcodeTempOwner(r), 50)})
}
