package main

import (
	"bufio"
	"encoding/json"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

type AuditEntry struct {
	Time   int64  `json:"time"`
	User   string `json:"user"`
	IP     string `json:"ip"`
	Action string `json:"action"`
	Method string `json:"method"`
	Path   string `json:"path"`
	Target string `json:"target"`
	Status int    `json:"status"`
}

type auditLog struct {
	mu      sync.Mutex
	entries []AuditEntry
	path    string
	file    *appendFile
	w       *asyncWriter
}

const auditMax = 5000

func newAuditLog(dataDir string) *auditLog {
	l := &auditLog{path: filepath.Join(dataDir, "audit.log")}
	// 追加写入走「常开句柄 + 异步批量落盘」:原来每条日志都要 open/write/close,
	// 且全程持锁,批量操作时会把审计串行化到磁盘 IO 上。
	l.file = newAppendFile(l.path)
	l.w = newAsyncWriter(l.file)
	if f, err := os.Open(l.path); err == nil {
		sc := bufio.NewScanner(f)
		sc.Buffer(make([]byte, 0, 64*1024), 1<<20)
		for sc.Scan() {
			var e AuditEntry
			if json.Unmarshal(sc.Bytes(), &e) == nil {
				l.entries = append(l.entries, e)
			}
		}
		_ = f.Close()
		if len(l.entries) > auditMax {
			l.entries = l.entries[len(l.entries)-auditMax:]
		}
	}
	return l
}

func (l *auditLog) Add(e AuditEntry) {
	l.mu.Lock()
	l.entries = append(l.entries, e)
	if len(l.entries) > auditMax {
		l.entries = l.entries[len(l.entries)-auditMax:]
	}
	l.mu.Unlock()
	if raw, err := json.Marshal(e); err == nil && l.w != nil {
		// 只写内存缓冲,不再持锁做文件 IO(见 asynclog.go)。
		_, _ = l.w.Write(append(raw, '\n'))
	}
}

// Close 把缓冲里的日志落盘并关闭文件句柄(进程退出前调用)。
func (l *auditLog) Close() error {
	var err error
	if l.w != nil {
		err = l.w.Close()
	}
	if l.file != nil {
		if cerr := l.file.Close(); err == nil {
			err = cerr
		}
	}
	return err
}

func (l *auditLog) Recent(limit int) []AuditEntry {
	l.mu.Lock()
	defer l.mu.Unlock()
	n := len(l.entries)
	if limit <= 0 || limit > n {
		limit = n
	}
	out := make([]AuditEntry, 0, limit)
	for i := n - 1; i >= n-limit && i >= 0; i-- {
		out = append(out, l.entries[i])
	}
	return out
}

var auditActions = []struct{ prefix, action string }{
	// 外置工具必须放最前:前缀匹配顺序敏感,/api/tools/... 不能被其它前缀截走。
	{"/api/tools", "外置工具"},
	{"/api/users", "用户管理"},
	{"/api/auth/profile", "修改个人资料"},
	{"/api/auth/avatar", "更换头像"},
	{"/api/auth/revoke", "吊销会话"},
	{"/api/maintenance/cleanup", "维护清理"},
	{"/api/wol", "网络唤醒"},
	{"/api/shares", "分享"},
	{"/api/libs/update", "编辑存储库"},
	{"/api/libs", "存储库"},
	{"/api/settings", "修改设置"},
	{"/api/mkdir", "新建文件夹"},
	{"/api/rename", "改名"},
	{"/api/delete", "删除"},
	{"/api/zip/extract", "解压"},
	{"/api/move", "移动"},
	{"/api/copy", "复制"},
	{"/api/upload/complete", "上传"},
	{"/api/upload/abort", "取消上传"},
	{"/api/reindex", "重建索引"},
	{"/api/trash", "回收站"},
	{"/api/devices/clear", "清空设备"},
	{"/api/server/tls/trust", "安装证书信任"},
	{"/api/quality/superres", "AI 超分"},
	{"/api/quality", "画质档位"},
}

func auditAction(p string) string {
	for _, m := range auditActions {
		if strings.HasPrefix(p, m.prefix) {
			return m.action
		}
	}
	return ""
}

func shouldAudit(r *http.Request) bool {
	if r.Method != "POST" && r.Method != "DELETE" {
		return false
	}
	p := r.URL.Path
	// 保险箱读写涉及隐私:不写入普通审计日志(操作日志/总览最近活动)。
	if strings.HasPrefix(p, "/api/vault") {
		return false
	}
	if p == "/api/upload/chunk" || p == "/api/upload/status" || p == "/api/auth/status" || p == "/api/auth/login" {
		return false
	}
	return auditAction(p) != ""
}

type statusRecorder struct {
	http.ResponseWriter
	status int
}

func (s *statusRecorder) WriteHeader(c int) {
	s.status = c
	s.ResponseWriter.WriteHeader(c)
}
func (s *statusRecorder) Write(b []byte) (int, error) {
	if s.status == 0 {
		s.status = 200
	}
	return s.ResponseWriter.Write(b)
}
func (s *statusRecorder) Flush() {
	if f, ok := s.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

// safeAuditQuery 从审计用的查询串里移除凭据类参数，避免 ?token=... 落盘。
func safeAuditQuery(r *http.Request) string {
	q := r.URL.Query()
	changed := false
	// vt = 保险箱解锁会话令牌:流式直链(<img>/<video>/下载)无法自定义头,
	// 只能走 ?vt=,它会随 URL 进各类日志,必须与 token 同等待遇脱敏。
	// ttok = 外置工具激活票据,与 token 同等待遇,不得落审计日志。
	for _, key := range []string{"token", "vt", "ttok", "password", "pw", "secret"} {
		if _, ok := q[key]; ok {
			q.Del(key)
			changed = true
		}
	}
	if !changed {
		return r.URL.RawQuery
	}
	return q.Encode()
}

func (s *Server) auditLog(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !shouldAudit(r) {
			next.ServeHTTP(w, r)
			return
		}
		rec := &statusRecorder{ResponseWriter: w, status: 200}
		next.ServeHTTP(rec, r)
		target := auditTarget(r)
		s.audit.Add(AuditEntry{
			Time: time.Now().Unix(), User: currentUserName(r), IP: clientIP(r),
			Action: auditAction(r.URL.Path), Method: r.Method, Path: r.URL.Path,
			Target: target, Status: rec.status,
		})
	})
}

// auditTargetMax 限制审计目标列长度,防止超长路径把日志撑爆。
const auditTargetMax = 512

// 对话空间删除 / 清理的独立审计动作(这些接口不在 auditActions 中间件表内,
// 由 handler 在操作成功后通过 addAudit 直接补写)。
const (
	auditActionSpaceDeleteMessage = "删除空间消息"
	auditActionSpaceCleanup       = "清理对话空间"
	auditActionSpaceDeleteConv    = "删除会话"
)

// addAudit 直接补写一条独立审计记录,字段口径与 auditLog 中间件一致
// (User=当前账号、IP=来源、Path=请求路径、Status=响应状态)。
func (s *Server) addAudit(r *http.Request, action string, status int, target string) {
	if s == nil || s.audit == nil {
		return
	}
	if len(target) > auditTargetMax {
		target = target[:auditTargetMax]
	}
	s.audit.Add(AuditEntry{
		Time: time.Now().Unix(), User: currentUserName(r), IP: clientIP(r),
		Action: action, Method: r.Method, Path: r.URL.Path,
		Target: target, Status: status,
	})
}

// auditHeaderTarget 读取客户端带来的操作目标(百分号编码,规避 HTTP 头只能放
// ISO-8859-1 的限制)。Web 端写操作的参数都在 JSON body 里,服务端中间件读不到,
// 所以由客户端在请求头里带一份关键标识(文件路径 / 收藏 id / 重命名前名等)。
func auditHeaderTarget(r *http.Request) string {
	raw := r.Header.Get("X-Audit-Target")
	if raw == "" {
		return ""
	}
	if dec, err := url.QueryUnescape(raw); err == nil {
		raw = dec
	}
	if len(raw) > auditTargetMax {
		raw = raw[:auditTargetMax]
	}
	return raw
}

// auditTarget 推导操作日志的「目标」列:优先 query(vpath → id),其次客户端头,
// 最后退回整条 query(已过滤 token 等凭据)。
func auditTarget(r *http.Request) string {
	target := r.URL.Query().Get("vpath")
	if target == "" {
		target = r.URL.Query().Get("id")
	}
	if target == "" {
		target = auditHeaderTarget(r)
	}
	if target == "" && r.URL.RawQuery != "" {
		target = safeAuditQuery(r)
	}
	return target
}

// ---------------- 分享链接 ----------------
