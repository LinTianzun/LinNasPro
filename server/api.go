package main

import (
	"bytes"
	"compress/gzip"
	"encoding/json"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"runtime/debug"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/net/webdav"
)

// Server ties config and handlers together.
type Server struct {
	cfg *Config
	// cfgMu 保护 cfg 的所有可变字段(P0-2):不仅是 Libraries/VaultDir,还包括
	// settings.go / wol.go / fsops.go / media_hide.go / vault.go 里 handler 裸写的
	// Port/TrashMaxMB/WolHosts/lib.MediaHide 等。写 handler 必须 Lock 后改字段再
	// SaveConfig,读快照(libraries)用 RLock;标量字段的读维持不持锁(与现状一致,
	// P0-2 的范围是写-写序列化,消除半写配置与库列表丢失)。没有它 Go 会在
	// -race 下报数据竞争,slice 撕裂时甚至会越界 panic。
	cfgMu sync.RWMutex
	// tls 是启用 HTTPS 时持有的自签证书材料(nil = 未启用)。
	tls      *tlsMaterial
	mux      *http.ServeMux
	index    *Index
	uploads  *uploadSessionStore
	davLocks webdav.LockSystem
	devices  *deviceRegistry
	auth     *authStore
	audit    *auditLog
	shares   *shareStore
	dup      *dupScanState
	// alerts 保存空间/健康告警的首次出现时间与已读状态(DataDir/alerts.json)。
	alerts *alertStore
	// notifAcks 保存通知中心的通用已读标记(DataDir/notifications.json),
	// 覆盖磁盘/索引/备份/上传/系统等全部通知类型。
	notifAcks *notificationAckStore
	// diskHealth 缓存物理磁盘健康采集结果(5 分钟)。
	diskHealth *diskHealthCache
	// patrol 保存校验巡检的单飞状态与历史(DataDir/patrol.json)。
	patrol *patrolManager
	// content 保存正文索引的后台抽取队列与统计。
	content *contentIndexer
	// organize 保存自动整理的规则、单飞作业状态与作业历史(DataDir/organize.json)。
	organize *organizeManager
	// playback 按账号保存跨设备播放进度(DataDir/playback.json)。
	playback *playbackStore
	// docProgress 按账号保存跨设备阅读进度(DataDir/doc_progress.json)。
	docProgress *docProgressStore
	// docSaved 按账号保存跨设备书签与书单(DataDir/doc_saved.json)。
	docSaved *docSavedStore
	// collections 按账号保存的媒体合集(DataDir/collections.json)。
	collections *collectionStore
	favorites   *favoriteStore
	favFolders  *favFolderStore
	// vaultSeries 是保险箱「我的系列」(DataDir/vault_series.json)。
	vaultSeries *vaultSeriesStore
	// backupPrefs 按账号保存相册备份目录与已备份指纹(DataDir/backup_prefs.json)。
	backupPrefs *backupPrefsStore
	// vaultRoot 是启动时解析出的保险箱实际目录(含旧版自动接管),空则按配置计算。
	vaultRoot string
	// vaultTasks 保存保险箱导入/导出后台队列(DataDir/vault_tasks.json)。
	vaultTasks *vaultTaskManager
	// vaultNameMu / vaultReserved 防止并发上传、导入同名文件时落到同一个确定性
	// token 路径互相截断;vaultReserved 的 key 是小写的最终容器绝对路径。
	vaultNameMu   sync.Mutex
	vaultReserved map[string]bool
	// vaultTransferMu 串行化保险箱导入/导出搬运:同一时刻只有一个条目在目标目录落盘,
	// 避免同步接口与后台任务并发时抢同一个目标名或同时解密把磁盘/内存打满。
	vaultTransferMu sync.Mutex
	// vaultEncryptCh / vaultEncryptOnce 驱动「导入后自动加密」的后台协程。
	vaultEncryptCh   chan struct{}
	vaultEncryptOnce sync.Once
	// zipJobs 保存 ZIP 解压后台任务(进度 / 取消 / 结果)。
	zipJobs *zipJobManager
	// dlTickets 是一次性下载票据(内存,60 秒 TTL,兑换即焚),用于浏览器直链下载。
	dlTickets *dlTicketStore
	// slTickets 是分享页下载的一次性票据(内存,60 秒 TTL,兑换即焚),
	// 让分享下载 URL 不再是「带明文密码、长期可用」的链接。
	slTickets *slTicketStore
	// backup 保存异地备份历史与单飞状态(DataDir/backup_history.json)。
	backup *backupManager
	// space 保存对话空间的消息与附件索引(DataDir/space.db)。
	// 首次访问时才打开,避免只用文件功能的测试也创建/占用数据库文件。
	space     *spaceStore
	spaceMu   sync.Mutex
	spaceFail bool
	// spaceEvents 向已连接的 Web / Android 推送对话空间变更(SSE)。
	spaceEvents *spaceBroker
	// tasks 是统一任务中心(上传 / 下载 / 照片备份),DataDir/tasks.json 落盘,按账号隔离。
	tasks     *taskManager
	taskHooks map[TaskKind]func(*Task, string) bool
	// downloads 管理打包下载任务的后台 zip 生成 + 临时文件目录(DataDir/transfers)。
	downloads *downloadManager
	// setup 记录首次启动向导是否已完成(DataDir/setup.json)。
	setup *setupStore
	// inbox 保存上传收集箱与待审核文件(DataDir/inbox.json + DataDir/inbox/)。
	inbox *inboxStore
	// net 统计进程实际收发的 HTTP 字节,用于总览的实时上传 / 下载速率。
	net *netMeter
	// pairCodes 是配对码池(T-04):短时效、单次使用,首次当凭据用时升级成正式会话。
	// 惰性初始化,见 pairCodeStoreOf。
	pairCodes *pairCodeStore
	pairMu    sync.Mutex
	// profiles 是视频画质档位注册表(门 2,DataDir/profiles.json)。
	profiles    *ProfileRegistry
	profileOnce sync.Once
	// tools 是外置工具注册表(E01/E02/E03,DataDir/tools.json);
	// toolTickets 是激活签发的短时效只读票据池(见 tools_ticket.go)。
	tools       *ToolRegistry
	toolTickets *toolTicketStore
	// rateLimiter 是登录外接口的速率限制(T-11),同样惰性初始化,见 rateLimiterOf。
	rateLimiter *rateLimiter
	rlOnce      sync.Once
	// shareRateLimiter / uploadRateLimiter 是按目标的专项限流(门 1.2):
	// 分享按 (share id, clientIP),上传控制接口按 clientIP,同样惰性初始化。
	shareRateLimiter  *rateLimiter
	shareRLOnce       sync.Once
	uploadRateLimiter *rateLimiter
	uploadRLOnce      sync.Once
	// upFlow / downFlow 是全局限速令牌桶;upGate / downGate 是并发闸门。
	// playGauge 记录正在播放/转码的会话数,用于「播放时自动降速」。
	upFlow    *flowLimiter
	downFlow  *flowLimiter
	upGate    *dynGate
	downGate  *dynGate
	playGauge *activityGauge
	// startedAt 服务启动时间,用于总览 uptime。
	startedAt time.Time
	// feedbackMu / feedbackHits 是用户反馈提交的账号级限流状态(内存)。
	feedbackMu   sync.Mutex
	feedbackHits map[string][]time.Time
	// feedbackHTTP / feedbackAPIBase / feedbackNow 供单测替换 GitHub 客户端与时钟。
	feedbackHTTP    *http.Client
	feedbackAPIBase string
	feedbackNow     func() time.Time
	// feedbackHistory 保存每个账号提交过的反馈（DataDir/feedback_history.json）。
	feedbackHistory *feedbackHistoryStore
}

// NewServer creates the HTTP mux with all routes registered.
func NewServer(cfg *Config) *Server {
	s := &Server{
		cfg:             cfg,
		mux:             http.NewServeMux(),
		uploads:         newUploadSessionStore(),
		davLocks:        webdav.NewMemLS(),
		devices:         newDeviceRegistry(cfg.DataDir),
		auth:            newAuthStore(cfg.DataDir, cfg.IdleLockMinutes),
		audit:           newAuditLog(cfg.DataDir),
		shares:          newShareStore(cfg.DataDir),
		dup:             newDupScanState(),
		alerts:          newAlertStore(cfg.DataDir),
		notifAcks:       newNotificationAckStore(cfg.DataDir),
		diskHealth:      &diskHealthCache{},
		patrol:          newPatrolManager(cfg.DataDir),
		content:         &contentIndexer{},
		organize:        newOrganizeManager(cfg.DataDir),
		playback:        newPlaybackStore(cfg.DataDir),
		docProgress:     newDocProgressStore(cfg.DataDir),
		docSaved:        newDocSavedStore(cfg.DataDir),
		feedbackHistory: newFeedbackHistoryStore(cfg.DataDir),
		collections:     newCollectionStore(cfg.DataDir),
		vaultSeries:     newVaultSeriesStore(cfg.DataDir),
		favorites:       newFavoriteStore(cfg.DataDir),
		favFolders:      newFavFolderStore(cfg.DataDir),
		backupPrefs:     newBackupPrefsStore(cfg.DataDir),
		backup:          newBackupManager(cfg.DataDir),
		spaceEvents:     newSpaceBroker(),
		tasks:           newTaskManager(cfg.DataDir),
		taskHooks:       map[TaskKind]func(*Task, string) bool{},
		downloads:       newDownloadManager(cfg.DataDir),
		zipJobs:         newZipJobManager(),
		dlTickets:       newDLTickets(),
		slTickets:       newSLTickets(),
		toolTickets:     newToolTicketStore(),
		vaultTasks:      newVaultTaskManager(cfg.DataDir),
		vaultEncryptCh:  make(chan struct{}, 1),
		setup:           newSetupStore(cfg.DataDir),
		inbox:           newInboxStore(cfg.DataDir),
		net:             newNetMeter(),
		profiles:        newProfileRegistry(cfg.DataDir),
		tools:           LoadTools(cfg.DataDir),
		upFlow:          &flowLimiter{},
		downFlow:        &flowLimiter{},
		upGate:          newDynGate(),
		downGate:        newDynGate(),
		playGauge:       &activityGauge{},
		startedAt:       time.Now(),
	}
	// 会话绝对存活上限(天);0 = 不限制。闲置锁定在 newAuthStore 里已按 IdleLockMinutes 设好。
	s.auth.SetMaxAge(cfg.SessionMaxDays)
	// 保险箱视频转码桥的临时导读区(DataDir/transcode-temp):启动即清空上次残留的明文,
	// 关闭时在 main 里清空。DataDir 为空时保持停用(接口返回 501)。
	if cfg.DataDir != "" {
		transcodeTemps.setDir(filepath.Join(cfg.DataDir, "transcode-temp"))
		transcodeTemps.purgeAll()
	}
	s.vaultRoot = resolveVaultDir(cfg)
	// 外置工具：注入 C 类档位解析回调（避免 Registry 反向依赖 Server）。
	s.tools.SetProfileResolver(func(id string) (TranscodePreset, bool) {
		p, err := s.profiles.Resolve(id)
		if err != nil || p == nil {
			return TranscodePreset{}, false
		}
		return TranscodePreset{
			ID:        p.ID,
			Label:     p.Label,
			MaxWidth:  p.Clarity.MaxWidth,
			MaxHeight: p.Clarity.MaxHeight,
			VideoBps:  p.Clarity.VideoBps,
			AudioBps:  p.Clarity.AudioBps,
			Container: p.Clarity.Container,
			Note:      p.Note,
		}, true
	})
	// 保险箱解锁会话落盘(DataDir/vault-sessions.json):绑定数据目录并恢复上次
	// 仍有效的会话。VMK 以 DPAPI(Windows 当前用户)或 AES-GCM 包裹,不存明文;
	// 重启后 24 小时内无需再次输入保险箱密码,详见 vault_session_persist.go。
	// 必须在开始处理 HTTP 请求之前完成;DataDir 为空时保持原来的纯内存行为。
	vaultSessionBindDir(cfg.DataDir)
	vaultSessionRestore()
	// 统一任务中心:注册各 kind 的 pause/resume/cancel 副作用钩子。
	registerUploadTaskHooks(s)
	registerDownloadTaskHooks(s)
	registerPhotoBackupTaskHooks(s)

	// /api 路由统一由 routes.go 的声明式表注册;Method 为空表示不限制方法。
	api := http.NewServeMux()
	for _, rt := range apiRoutes {
		pattern := rt.Path
		if rt.Method != "" {
			pattern = rt.Method + " " + rt.Path
		}
		api.HandleFunc(pattern, func(w http.ResponseWriter, r *http.Request) {
			rt.Handler(s, w, r)
		})
	}
	s.mux.Handle("/api/", s.rateLimit(s.uploadControlLimit(s.withToken(s.auditLog(s.recordDevice(s.logRequests(api)))))))
	// WebDAV 的限流必须在鉴权之前:匿名洪水同样要被挡住。它继续接受 X-Token 与
	// BasicAuth(见 withWebDAVAuth),与 /api/ 的会话链彼此独立。
	s.mux.Handle("/dav/", s.rateLimit(s.withWebDAVAuth(s.auditWebDAV(s.recordDevice(s.logRequests(http.HandlerFunc(s.handleWebDAV)))))))
	// 分享链接公开访问(免登录),更具体的路径优先于 /api/。
	// 注意:这些 handler 注册在比 /api/ 更长的 pattern 上,不会被 /api/ 那层中间件
	// 覆盖,必须显式挂上公开链,否则限流/日志/设备记录会被整体绕过。
	s.mux.Handle("GET /api/share/{id}", s.publicAPI(http.HandlerFunc(s.handleShareInfo)))
	s.mux.Handle("GET /api/share/{id}/raw", s.publicAPI(http.HandlerFunc(s.handleShareRaw)))
	s.mux.Handle("GET /api/share/{id}/cover", s.publicAPI(http.HandlerFunc(s.handleShareCover)))
	// 分享页下载:先换一次性票据,再凭票据取文件(票据只能用一次、60 秒有效)。
	s.mux.Handle("GET /api/share/{id}/ticket", s.publicAPI(http.HandlerFunc(s.handleShareTicket)))
	s.mux.Handle("GET /api/sl/{ticket}", s.publicAPI(http.HandlerFunc(s.handleShareTicketDownload)))
	s.mux.HandleFunc("GET /s/{id}", s.handleSharePage)
	// 上传收集箱公开访问(免登录),同样注册在更具体的路径上。
	s.mux.Handle("GET /api/inbox/{id}", s.publicAPI(http.HandlerFunc(s.handleInboxPublicInfo)))
	s.mux.Handle("POST /api/inbox/{id}/upload", s.publicAPI(http.HandlerFunc(s.handleInboxUpload)))
	s.mux.HandleFunc("GET /c/{id}", s.handleInboxPage)
	// 配对相关接口必须免 token(新设备还没有令牌),注册在更具体的路径上即可优先于 /api/。
	s.mux.Handle("GET /api/pair", s.publicAPI(http.HandlerFunc(s.handlePairInfo)))
	s.mux.Handle("GET /api/pair/qr", s.publicAPI(http.HandlerFunc(s.handlePairQR)))
	// 配对码换取会话:手机端还没有凭据,必须公开;码本身短时效且一次性。
	s.mux.Handle("POST /api/pair/claim", s.publicAPI(http.HandlerFunc(s.handlePairClaim)))
	// 一次性下载票据:票据本身就是凭证(签发要登录,兑换免登录但只能用一次)。
	s.mux.Handle("GET /api/dl/{ticket}", s.publicAPI(http.HandlerFunc(s.handleTicketDownload)))
	// /pair 是页面路由(不是 /api/),保持公开且不限流,上面三个公开接口均不依赖它。
	s.mux.HandleFunc("GET /pair", s.handlePairPage)
	// Web UI 由自定义 handler 直接服务:内容哈希 ETag + gzip + 显式 MIME。
	s.mux.Handle("/ui/", newUIHandler(uiFS, uiFSImmutable))
	s.mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/" {
			http.NotFound(w, r)
			return
		}
		http.Redirect(w, r, "/ui/", http.StatusFound)
	})
	return s
}

// publicAPI 是「免 token 的 /api/ 公开接口」统一中间件链。
//
// Go 的 ServeMux 采用最长前缀优先:/api/pair、/api/share/{id}、/api/inbox/{id}
// 这些更具体的 pattern 不会经过 /api/ 那条链,过去因此完全没有限流、访问日志、
// 审计与设备记录。这里复用与 /api/ 相同的四层包装,但刻意**不加 withToken**——
// 配对与分享必须在拿到凭据之前就能访问;配对码自身的短时效与一次性是另一道防线。
func (s *Server) publicAPI(next http.Handler) http.Handler {
	return s.rateLimit(s.auditLog(s.recordDevice(s.logRequests(next))))
}

// Handler returns the root handler.
// 最外层兜住 panic,并给所有路由(/api/、/ui/、/dav/、分享页等)统一加安全响应头。
func (s *Server) Handler() http.Handler {
	return s.recoverPanic(s.netMeterMiddleware(s.securityHeaders(s.mux)))
}

// securityHeaders 为所有响应设置基础安全头。CSP 在 ui_handler.go 中只对
// 内嵌 Web UI 的 HTML 文档下发(不含分享页 / 配对页,它们仍依赖内联脚本)。
func (s *Server) securityHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("X-Frame-Options", "SAMEORIGIN")
		h.Set("Referrer-Policy", "strict-origin-when-cross-origin")
		h.Set("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
		next.ServeHTTP(w, r)
	})
}

// panicResponseWriter 记录响应头是否已经写出,供 recoverPanic 判断能否补写 500。
type panicResponseWriter struct {
	http.ResponseWriter
	wrote bool
}

func (w *panicResponseWriter) WriteHeader(code int) {
	w.wrote = true
	w.ResponseWriter.WriteHeader(code)
}

func (w *panicResponseWriter) Write(p []byte) (int, error) {
	w.wrote = true
	return w.ResponseWriter.Write(p)
}

func (w *panicResponseWriter) Flush() {
	if f, ok := w.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

// recoverPanic 捕获处理链中的 panic:记录调用栈,未写响应头时返回 500 JSON。
func (s *Server) recoverPanic(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		pw := &panicResponseWriter{ResponseWriter: w}
		defer func() {
			if rec := recover(); rec != nil {
				log.Printf("请求处理 panic: %s %s: %v\n%s", r.Method, r.URL.Path, rec, debug.Stack())
				if pw.wrote {
					return
				}
				w.Header().Set("Content-Type", "application/json; charset=utf-8")
				w.WriteHeader(http.StatusInternalServerError)
				_ = json.NewEncoder(w).Encode(map[string]string{"error": "服务内部错误"})
			}
		}()
		next.ServeHTTP(pw, r)
	})
}

// ListenAddr formats host:port for net.Listen.
func (s *Server) ListenAddr() string {
	return net.JoinHostPort(s.cfg.Host, strconv.Itoa(s.cfg.Port))
}

// logRequests 记录单行 JSON 访问日志,并保证每个请求都带 X-Request-ID
// (客户端未提供时生成 16 位十六进制随机 ID),便于把一次请求的日志串起来。
func (s *Server) logRequests(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		rid := strings.TrimSpace(r.Header.Get("X-Request-ID"))
		if rid == "" {
			rid = randHex(8)
			r.Header.Set("X-Request-ID", rid)
		}
		w.Header().Set("X-Request-ID", rid)
		lrw := &loggingResponseWriter{ResponseWriter: w, status: 200}
		next.ServeHTTP(lrw, r)
		entry := map[string]any{
			"time":      start.Format(time.RFC3339),
			"requestId": rid,
			"method":    r.Method,
			"path":      r.URL.Path,
			"status":    lrw.status,
			"durMs":     time.Since(start).Milliseconds(),
			"ip":        clientIP(r),
			"user":      currentUserName(r),
		}
		if raw, err := json.Marshal(entry); err == nil {
			log.Printf("%s", raw)
		}
	})
}

type loggingResponseWriter struct {
	http.ResponseWriter
	status int
	wrote  bool
}

func (w *loggingResponseWriter) WriteHeader(code int) {
	if !w.wrote {
		w.status = code
		w.wrote = true
	}
	w.ResponseWriter.WriteHeader(code)
}

// Flush 让 SSE 端点(/api/tasks/stream、/api/space/events)能穿过这层日志包装。
// 少了它,handler 里的 w.(http.Flusher) 断言失败,SSE 会直接回 500「不支持流式响应」。
func (w *loggingResponseWriter) Flush() {
	if f, ok := w.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

// Unwrap 供 http.ResponseController 沿链找到底层 writer(ReadDeadline/SetWriteDeadline 等)。
func (w *loggingResponseWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }

// withToken enforces authentication and role-based authorization.
// 未配置任何用户且未设口令时开放访问(局域网单机默认行为)。
// 否则接受两种凭据:全局访问口令(视为 admin 兜底)或用户登录会话 token。
func (s *Server) withToken(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		p := r.URL.Path
		// 免 token 白名单由 routes.go 的 publicPaths 提供。
		if publicPaths[p] {
			next.ServeHTTP(w, r)
			return
		}
		if s.cfg.Token == "" && !s.auth.MultiUser() {
			next.ServeHTTP(w, r)
			return
		}
		got := r.Header.Get("X-Token")
		if got == "" && (r.Method == http.MethodGet || r.Method == http.MethodHead) {
			// 媒体直链(<video>/<img>/<a download>)带不了自定义请求头,用 HttpOnly Cookie
			// 兜底,令牌不再拼进 URL(浏览器历史 / referrer / 代理日志都看不到)。
			// 只对安全方法生效:POST/PUT/DELETE 仍必须带 X-Token,避免 CSRF。
			if c, err := r.Cookie(mediaCookieName); err == nil {
				got = c.Value
			}
		}
		if got == "" && (r.Method == http.MethodGet || r.Method == http.MethodHead) {
			// 兼容:外部播放器 / 旧书签仍可能带 ?token=。只对安全方法生效——
			// 写操作若也认 query token,就会绕过「媒体 Cookie 只给 GET/HEAD」的
			// CSRF 边界(URL 可被跨站页面直接触发)。Web 端写操作一律带 X-Token。
			got = r.URL.Query().Get("token")
		}
		var sess *Session
		viaAdoptedAlias := false
		adoptedToken := ""
		if s.cfg.Token != "" && subtleEqual(got, s.cfg.Token) {
			// 全局口令有硬性绝对寿命:超过上限后这把「万能钥匙」不再被接受,
			// 管理员必须在设置页重新设一次。签发时刻未知的老配置(TokenSetAt==0)
			// 不追溯判死,免得升级就把所有人锁在门外。
			if s.cfg.globalTokenExpired(time.Now()) {
				writeErrCode(w, http.StatusUnauthorized, "global_token_expired",
					"访问口令已超过有效期,请在「设置 → 账号与安全」里重新设置")
				return
			}
			sess = &Session{Username: "admin", Role: "admin", Token: got}
		} else if ss, via := s.auth.ResolveToken(got); ss != nil {
			sess = ss
			viaAdoptedAlias = via
		} else if e, ok := s.pairCodeStoreOf().Take(got, time.Now()); ok {
			// T-04 / 2.0 门 1.1:配对码首次被当作凭据使用 → 升级成正式会话。
			// 2.0 起会话令牌是全新随机串(会话主键是它的 sha256),配对码本身只登记
			// 24h 兼容别名;能读响应头的老客户端可切换到新令牌,读不到的在过渡期内
			// 继续用原码,到期后必须重新扫码或升级到 /api/pair/claim。
			sess = s.auth.AdoptSession(got, e.userID, e.username, e.role, clientIP(r))
			if sess != nil && sess.Token != "" {
				adoptedToken = sess.Token
				w.Header().Set("X-Session-Token", sess.Token)
				w.Header().Set("X-Session-Upgrade", "pair-code-deprecated-use-/api/pair/claim")
			}
			s.audit.Add(AuditEntry{Time: time.Now().Unix(), User: e.username, IP: clientIP(r),
				Action: "配对登录", Method: r.Method, Path: r.URL.Path, Status: http.StatusOK})
		}
		if sess == nil {
			if s.auth.IsExpiredAdoptedAlias(got) {
				writeErrCode(w, http.StatusUnauthorized, "pair_code_session_expired",
					"配对码兼容会话已过期，请升级客户端后重新扫码配对")
				return
			}
			writeErr(w, http.StatusUnauthorized, "未登录或登录已过期")
			return
		}
		if viaAdoptedAlias {
			if sess.Token != "" {
				w.Header().Set("X-Session-Token", sess.Token)
			}
			w.Header().Set("X-Session-Upgrade", "pair-code-deprecated-use-/api/pair/claim")
		}
		// 迁移兜底:升级前登录的浏览器只有 localStorage 里的 X-Token、没有媒体 Cookie。
		// 这里顺手补发一个,免得上线后图片 / 视频直链全部 401(用户不必重新登录)。
		// 经兼容别名(或刚用配对码换到新令牌)来的请求,把 Cookie 升级成正式会话 token。
		cookieTok := got
		if sess.Token != "" {
			cookieTok = sess.Token
		}
		if _, err := r.Cookie(mediaCookieName); err != nil || viaAdoptedAlias || adoptedToken != "" {
			s.setMediaCookie(w, r, cookieTok)
		}
		if !s.authorize(sess, r) {
			writeErr(w, http.StatusForbidden, "无权限执行此操作")
			return
		}
		// 仍使用默认密码的账号(目前只有 EnsureDefaultAdmin 会打这个标记)在改密前
		// 只能查询当前会话、退出登录、修改自己的密码,避免默认凭据长期可操作全站。
		if sess.UserID != "" && s.auth.MustChangePasswordFor(sess.UserID) && !passwordChangePathAllowed(p) {
			writeErrCode(w, http.StatusForbidden, "password_change_required", "请先修改默认密码")
			return
		}
		next.ServeHTTP(w, r.WithContext(withUser(r.Context(), sess)))
	})
}

// passwordChangePathAllowed 是「必须修改密码」状态下仍放行的接口白名单。
func passwordChangePathAllowed(p string) bool {
	switch p {
	case "/api/auth/me", "/api/auth/logout", "/api/users/password":
		return true
	}
	return false
}

// 非 admin 角色的可访问接口白名单。未知路由一律拒绝：新增 /api/* 接口
// 必须显式登记，避免旧实现中「没写拒绝分支就默认放行」的 fail-open 风险。
var nonAdminReadPaths = map[string]bool{
	"/api/health": true, "/api/libs": true, "/api/disks": true,
	"/api/overview": true, "/api/alerts": true, "/api/notifications": true, "/api/ls": true,
	"/api/size": true, "/api/info": true, "/api/subtitle": true,
	"/api/subtitle/content": true, "/api/raw": true, "/api/stream": true,
	"/api/thumb": true, "/api/video/frame": true, "/api/search": true, "/api/search/content": true,
	// 配对二维码(带短时效码):配对码继承签发者自己的角色,因此任何登录角色都可以
	// 给自己的手机签一枚,不会越权。
	"/api/pair/qr/connect": true,
	"/api/files/by-kind":   true,
	"/api/counts":          true,
	"/api/content/status":  true, "/api/media": true, "/api/media/stats": true, "/api/media/doc": true, "/api/media/doc/asset": true, "/api/doc/progress": true, "/api/doc/saved": true, "/api/index/status": true,
	"/api/upload/status": true, "/api/settings": true, "/api/feedback/status": true, "/api/feedback/history": true,
	"/api/devices": true, "/api/remote": true, "/api/autostart": true,
	"/api/trash": true, "/api/trash/thumb": true, "/api/zip": true,
	"/api/zip/list": true, "/api/zip/extract/status": true,
	"/api/app/version": true, "/api/app/apk": true,
	"/api/app/server-version": true, "/api/app/server": true, "/api/wol": true,
	"/api/hotspot": true, "/api/qr": true, "/api/shares": true, "/api/shares/qr": true, "/api/shares/access": true, "/api/shares/update": true,
	"/api/inbox": true, "/api/inbox/qr/view": true, "/api/inbox/file/download": true, "/api/tasks": true, "/api/favorites": true, "/api/favfolders": true,
	"/api/quality/profiles": true, "/api/quality/settings": true,
	"/api/quality/available": true, "/api/quality/superres/status": true,
	// 外置工具:可用性列表与激活(签发短时效票据)是前台功能,任何登录角色可用;
	// 管理写接口(/api/tools 增删改、预设库)不在白名单内 → 仅 admin。
	"/api/tools/available": true,
	// 保险箱视频转码桥的一次性导出地址:归属键绑定发起导出的登录令牌,
	// 普通角色也要能播放自己的保险箱视频。
	"/api/temp": true,
}

var nonAdminReadPrefixes = []string{
	"/api/storage/", "/api/vault/", "/api/auth/", "/api/playback", "/api/trash/", "/api/collections",
	"/api/space/", "/api/backup/", "/api/tasks/", "/api/downloads/", "/api/favfolders/",
}

var nonAdminWritePaths = map[string]bool{
	"/api/favorites":  true,
	"/api/favfolders": true, "/api/doc/progress": true, "/api/doc/saved": true,
	"/api/mkdir": true, "/api/rename": true, "/api/delete": true,
	"/api/move": true, "/api/copy": true, "/api/hotspot": true,
	"/api/shares": true, "/api/shares/update": true, "/api/users/password": true, "/api/alerts/ack": true,
	"/api/notifications/ack": true, "/api/feedback": true,
	"/api/inbox": true, "/api/inbox/archive": true, "/api/inbox/discard": true,
	"/api/inbox/update": true, "/api/inbox/restore": true,
	"/api/zip/extract": true, "/api/zip/extract/cancel": true,
	"/api/quality/activate": true, "/api/quality/filters/apply": true, "/api/quality/superres/generate": true,
	"/api/tools/activate": true,
}

var nonAdminWritePrefixes = []string{
	"/api/upload/", "/api/vault/", "/api/trash/", "/api/storage/", "/api/auth/", "/api/playback", "/api/collections",
	"/api/space/", "/api/backup/", "/api/tasks/", "/api/downloads/", "/api/favfolders/",
}

// vaultAdminOnlyPaths 是保险箱的全局配置类接口:保险箱是全局单实例(单一 vault.json +
// 单一密码),这些接口只有管理员能调——普通 user 若可改密码会把管理员锁在外面(P1-6)。
// 注意要同时从 nonAdminAllowed 的 /api/vault/ 前缀白名单里豁免(见 nonAdminAllowed)。
var vaultAdminOnlyPaths = map[string]bool{
	"/api/vault/setup": true, "/api/vault/password": true,
	"/api/vault/migrate": true,
}

func nonAdminAllowed(p, m string) bool {
	// 保险箱全局配置类接口仅管理员(在 /api/vault/ 前缀白名单之前先挡掉)
	if vaultAdminOnlyPaths[p] {
		return false
	}
	switch m {
	case http.MethodGet, http.MethodHead:
		if nonAdminReadPaths[p] {
			return true
		}
		for _, prefix := range nonAdminReadPrefixes {
			if strings.HasPrefix(p, prefix) {
				return true
			}
		}
	case http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete:
		if nonAdminWritePaths[p] {
			return true
		}
		for _, prefix := range nonAdminWritePrefixes {
			if strings.HasPrefix(p, prefix) {
				return true
			}
		}
	}
	return false
}

// authorize 根据角色限制访问:admin 全部;user 可读写文件但不能改系统/用户;viewer 只读。
func (s *Server) authorize(sess *Session, r *http.Request) bool {
	if sess == nil {
		return false
	}
	// 防御纵深:会话创建后用户被禁用,旧 token 必须立刻失效。
	// UserID 为空表示全局口令 / 开放模式(单用户形态),没有对应用户可查,不受影响。
	if sess.UserID != "" && s.auth != nil && s.auth.userDisabled(sess.UserID) {
		return false
	}
	role := sess.Role
	if role == "admin" {
		return true
	}
	p := r.URL.Path
	m := r.Method
	// 任何登录用户都可以修改自己的密码
	if p == "/api/users/password" {
		return true
	}
	// 告警已读状态只影响本人看到的提醒,任意登录角色(含 viewer)都可以标记。
	if p == "/api/alerts/ack" {
		return true
	}
	// 对话空间已读游标只影响本人本机的未读状态,viewer 也可以标记。
	if p == "/api/space/read" {
		return true
	}
	// 播放进度是每个账号自己的数据,任意登录角色(含 viewer)都可以读写。
	if strings.HasPrefix(p, "/api/playback") {
		return true
	}
	// 文档 / 小说阅读进度、书签与书单同样是账号私有数据,任意登录角色(含 viewer)都可以读写。
	if p == "/api/doc/progress" || p == "/api/doc/saved" {
		return true
	}
	// 用户反馈:任意登录角色(含 viewer)都可以向管理员配置的 GitHub 仓库提交 Issue。
	if p == "/api/feedback" || p == "/api/feedback/status" || p == "/api/feedback/history" {
		return true
	}
	// 媒体合集是每个账号自己的数据,任意登录角色(含 viewer)都可以管理自己的合集。
	if strings.HasPrefix(p, "/api/collections") {
		return true
	}
	// 我的收藏同样是每个账号自己的数据,任意登录角色(含 viewer)都可以增删。
	if strings.HasPrefix(p, "/api/favorites") {
		return true
	}
	// 收藏夹(收藏分组)同样是账号私有数据。
	if strings.HasPrefix(p, "/api/favfolders") {
		return true
	}
	// 管理员专属
	if strings.HasPrefix(p, "/api/users") || strings.HasPrefix(p, "/api/audit") {
		return false
	}
	if p == "/api/settings" && m != "GET" {
		return false
	}
	if (p == "/api/libs" || p == "/api/libs/update" || p == "/api/libs/media-hide") && m != "GET" {
		return false
	}
	// 在电脑本机任意位置新建目录(添加存储库用),属于系统级写操作,仅管理员
	if p == "/api/fs/mkdir" {
		return false
	}
	if p == "/api/devices/clear" {
		return false
	}
	// 远程访问与开机自启属于系统级设置,只有管理员能动
	if (p == "/api/remote/serve" || p == "/api/autostart") && m != "GET" {
		return false
	}
	// 维护操作(清理回收站/转码缓存)仅管理员
	if p == "/api/maintenance/cleanup" {
		return false
	}
	// Wake-on-LAN 的增删与发送属于系统级操作,仅管理员
	if strings.HasPrefix(p, "/api/wol") && m != "GET" {
		return false
	}
	// 自动整理会移动文件,全部接口(含规则与作业列表)仅管理员
	if strings.HasPrefix(p, "/api/organize") {
		return false
	}
	// 只读角色禁止一切写操作(读、登录、退出、解锁除外)。
	// PUT / PATCH 与 POST / DELETE 一样会改动服务端状态,不能漏掉。
	if role == "viewer" && (m == "POST" || m == "PUT" || m == "PATCH" || m == "DELETE") {
		switch {
		case strings.HasPrefix(p, "/api/auth"):
			return true
		case p == "/api/vault/unlock" || p == "/api/vault/lock":
			return true
		}
		return false
	}
	return nonAdminAllowed(p, m)
}

func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	// 只有来自本机的反向代理才会被信任；局域网客户端自带的 X-Forwarded-For
	// 不得影响登录失败计数与审计来源，否则可绕过防爆破。
	if ip := net.ParseIP(host); ip != nil && ip.IsLoopback() {
		if forwarded := r.Header.Get("X-Forwarded-For"); forwarded != "" {
			return strings.TrimSpace(strings.Split(forwarded, ",")[0])
		}
	}
	return host
}

// ---- JSON helpers ----

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	if v != nil {
		_ = json.NewEncoder(w).Encode(v)
	}
}

// jsonGzipMinBytes 是启用响应压缩的阈值:小于它的 JSON 体压缩后反而更大,
// 且多出的 CPU 与头部开销不划算。
const jsonGzipMinBytes = 2 << 10 // 2 KiB

// gzip 缓冲池:大响应压缩每次都 new 一个 gzip.Writer 与 bytes.Buffer 会带来
// 每请求约 1 MB 的临时分配,压到池里后只剩输出缓冲本身。
var (
	jsonBufPool  = sync.Pool{New: func() any { return new(bytes.Buffer) }}
	jsonGzipPool = sync.Pool{New: func() any { return gzip.NewWriter(io.Discard) }}
)

// writeJSONGzip 与 writeJSON 输出完全相同的字节(含结尾换行),但会在
// 响应体达到 jsonGzipMinBytes 且客户端声明支持 gzip 时压缩后发送。
//
// 只用于「一次性返回大 JSON」的接口(目录列表 / 搜索结果 / 媒体列表 / 仪表盘),
// 不要用于 SSE 或长轮询:那些需要逐条 flush,压缩会引入缓冲(第四轮审查 GO-P-16)。
func writeJSONGzip(w http.ResponseWriter, r *http.Request, status int, v any) {
	data, err := json.Marshal(v)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "编码响应失败: "+err.Error())
		return
	}
	data = append(data, '\n') // 与 json.Encoder.Encode 保持一致
	h := w.Header()
	h.Set("Content-Type", "application/json; charset=utf-8")
	h.Add("Vary", "Accept-Encoding")
	if len(data) >= jsonGzipMinBytes && acceptsGzip(r.Header.Get("Accept-Encoding")) {
		buf := jsonBufPool.Get().(*bytes.Buffer)
		buf.Reset()
		zw := jsonGzipPool.Get().(*gzip.Writer)
		zw.Reset(buf)
		_, werr := zw.Write(data)
		cerr := zw.Close()
		if werr == nil && cerr == nil {
			h.Set("Content-Encoding", "gzip")
			h.Set("Content-Length", strconv.Itoa(buf.Len()))
			w.WriteHeader(status)
			_, _ = w.Write(buf.Bytes())
			jsonGzipPool.Put(zw)
			jsonBufPool.Put(buf)
			return
		}
		// 压缩失败时退回未压缩的原始字节,不影响可用性。
		jsonGzipPool.Put(zw)
		jsonBufPool.Put(buf)
	}
	h.Set("Content-Length", strconv.Itoa(len(data)))
	w.WriteHeader(status)
	_, _ = w.Write(data)
}

func writeErr(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]string{"error": msg})
}

// writeErrCode 在错误响应里额外带机器可读的 code,供客户端触发专门流程
// (如 password_change_required → 强制改密)。
func writeErrCode(w http.ResponseWriter, status int, code, msg string) {
	writeJSON(w, status, map[string]string{"error": msg, "code": code})
}

func readJSON(r *http.Request, dst any) error {
	r.Body = http.MaxBytesReader(nil, r.Body, 1<<20) // 1MB
	return json.NewDecoder(r.Body).Decode(dst)
}

// ---- handlers ----

// excluded reports whether abs sits inside an excluded sub-path of its library.
func (s *Server) excluded(lib *Library, abs string) bool {
	return s.cfg.ExcludedAbs(lib, abs)
}

// resolveReadable 是读取类接口的统一路径入口：Resolve 虚拟路径后依次过
// 「保险箱 → 排除目录 → 回收站」三道守卫（与 handleRaw 的准入一致）。
// 返回 status==0 表示通过；非 0 时调用方直接 writeErr(w, status, msg) 返回。
func (s *Server) resolveReadable(vp string) (lib *Library, abs string, status int, msg string) {
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		return nil, "", 400, err.Error()
	}
	if s.inVault(abs) {
		return nil, "", 403, "请通过「隐私保险箱」访问"
	}
	if s.excluded(lib, abs) {
		return nil, "", 403, "该路径已被排除"
	}
	if s.inTrash(abs) {
		return nil, "", 403, "回收站中的文件请通过「回收站」访问"
	}
	if hasForeignSystemSegment(abs) {
		return nil, "", 403, "该目录由 LinNasProMax 管理，已忽略"
	}
	return lib, abs, 0, ""
}

// resolveWritable 是写入类接口的统一路径入口（mkdir/rename/move/copy/附件另存/收集箱归档/保险箱导入导出）：
// 与 resolveReadable 一致地过「保险箱 → 排除目录 → 回收站」三道守卫，防止写路径漏掉回收站校验
// （普通 user 可借此改写 .linNasTrash 及其 .meta 元数据，导致已删文件无法恢复）。
// 返回 status==0 表示通过；非 0 时调用方直接 writeErr(w, status, msg) 返回。
// 只读存储库（lib.ReadOnly）的校验由调用方按需追加。
func (s *Server) resolveWritable(vp string) (lib *Library, abs string, status int, msg string) {
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		return nil, "", 400, err.Error()
	}
	if s.inVault(abs) {
		return nil, "", 403, "请通过「隐私保险箱」操作"
	}
	if s.excluded(lib, abs) {
		return nil, "", 403, "该目录已被排除"
	}
	if s.inTrash(abs) {
		return nil, "", 403, "回收站中的文件请通过「回收站」访问"
	}
	if hasForeignSystemSegment(abs) {
		return nil, "", 403, "该目录由 LinNasProMax 管理，已忽略"
	}
	return lib, abs, 0, ""
}

// handleHealth returns basic service info.
// checks 里的各项失败不会让顶层 ok 变 false,便于调用方区分「服务活着」与「依赖降级」。
func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	checks := map[string]bool{
		"index":   s.indexPing() == nil,
		"ffmpeg":  findFFmpeg() != "",
		"content": s.index != nil,
		"io":      s.dataDirWritable(),
	}
	writeJSON(w, 200, map[string]any{
		"ok":      true,
		"version": Version,
		"name":    s.cfg.DisplayName(),
		"checks":  checks,
	})
}

// indexPing 对索引数据库做一次轻量检查(未启用索引时视为不可用)。
func (s *Server) indexPing() error {
	if s.index == nil {
		return os.ErrNotExist
	}
	return s.index.Ping()
}

// dataDirWritable 在数据目录写一个临时文件再删除,验证磁盘可写。
func (s *Server) dataDirWritable() bool {
	if s.cfg == nil || s.cfg.DataDir == "" {
		return false
	}
	f, err := os.CreateTemp(s.cfg.DataDir, ".health-*")
	if err != nil {
		return false
	}
	name := f.Name()
	_, werr := f.Write([]byte("ok"))
	cerr := f.Close()
	rerr := os.Remove(name)
	return werr == nil && cerr == nil && rerr == nil
}

func (s *Server) handleListLibs(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, s.cfg.Libraries)
}

type addLibReq struct {
	Name     string   `json:"name"`
	Path     string   `json:"path"`
	ReadOnly bool     `json:"readOnly"`
	Exclude  []string `json:"exclude"`
}

func (s *Server) handleAddLib(w http.ResponseWriter, r *http.Request) {
	var req addLibReq
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	req.Path = strings.TrimSpace(req.Path)
	req.Name = strings.TrimSpace(req.Name)
	if req.Path == "" {
		writeErr(w, 400, "路径不能为空")
		return
	}
	if !filepath.IsAbs(req.Path) {
		writeErr(w, 400, "请填写绝对路径,例如 D:\\媒体")
		return
	}
	info, err := os.Stat(req.Path)
	if err != nil {
		// 手输的路径不存在:按输入直接创建(MkdirAll 会一并补建缺失的父目录)
		if mkErr := os.MkdirAll(req.Path, 0o755); mkErr != nil {
			writeErr(w, 400, "路径不存在且创建失败: "+mkErr.Error())
			return
		}
		info, err = os.Stat(req.Path)
		if err != nil || !info.IsDir() {
			writeErr(w, 400, "路径不存在或不是目录")
			return
		}
	} else if !info.IsDir() {
		writeErr(w, 400, "该路径是文件,不是目录")
		return
	}
	abs, err := filepath.Abs(req.Path)
	if err != nil {
		writeErr(w, 400, "路径无效")
		return
	}
	s.cfgMu.Lock()
	defer s.cfgMu.Unlock()
	for _, l := range s.cfg.Libraries {
		if strings.EqualFold(filepath.Clean(l.Path), filepath.Clean(abs)) {
			writeErr(w, 409, "该路径已注册")
			return
		}
	}
	if req.Name == "" {
		req.Name = filepath.Base(abs)
	}
	lib := Library{
		ID:       nextLibID(s.cfg),
		Name:     req.Name,
		Path:     abs,
		ReadOnly: req.ReadOnly,
		Enabled:  true,
		Exclude:  cleanExcludes(req.Exclude),
	}
	s.cfg.Libraries = append(s.cfg.Libraries, lib)
	if err := s.cfg.SaveConfig(); err != nil {
		writeErr(w, 500, "保存配置失败: "+err.Error())
		return
	}
	if s.index != nil {
		s.index.RescanLib(s.cfg, lib.ID)
	}
	writeJSON(w, 200, lib)
}

// nextLibID 分配一个**永不复用**的存储库 ID。
// 保险箱文件令牌(vaultFileToken)依赖 "lib:<id>" 前缀,若删库后新库复用同一 ID,
// 旧书签/旧导入任务会解析到另一个库的保险箱,可能读到甚至覆盖别的库的文件。
func nextLibID(cfg *Config) string {
	seq := cfg.LibSeq
	for _, l := range cfg.Libraries {
		if n, err := strconv.Atoi(strings.TrimPrefix(l.ID, "lib")); err == nil && n > seq {
			seq = n
		}
	}
	seq++
	cfg.LibSeq = seq
	return "lib" + strconv.Itoa(seq)
}

func (s *Server) handleRemoveLib(w http.ResponseWriter, r *http.Request) {
	id := r.URL.Query().Get("id")
	s.cfgMu.Lock()
	defer s.cfgMu.Unlock()
	var keep []Library
	found := false
	for _, l := range s.cfg.Libraries {
		if l.ID == id {
			found = true
			continue
		}
		keep = append(keep, l)
	}
	if !found {
		writeErr(w, 404, "存储库不存在")
		return
	}
	s.cfg.Libraries = keep
	if err := s.cfg.SaveConfig(); err != nil {
		writeErr(w, 500, "保存配置失败: "+err.Error())
		return
	}
	if s.index != nil {
		s.index.RemoveLibRows(id)
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// lsResp is the directory listing response.
type lsResp struct {
	Lib     Library       `json:"lib"`
	Path    string        `json:"path"`
	Entries []ListEntries `json:"entries"`
	Exists  bool          `json:"exists"`
	// Total 是该目录过滤后的条目总数(与分页无关);Offset/Limit 回显本次分页参数。
	// 小于 total 的 entries 意味着还有下一页,前端据此显示「继续加载」。
	Total  int `json:"total"`
	Offset int `json:"offset,omitempty"`
	Limit  int `json:"limit,omitempty"`
}

// atoiDefault 解析查询参数里的整数,空串或非法值回落到默认值。
func atoiDefault(raw string, def int) int {
	if raw == "" {
		return def
	}
	n, err := strconv.Atoi(raw)
	if err != nil {
		return def
	}
	return n
}

func (s *Server) handleList(w http.ResponseWriter, r *http.Request) {
	vp := r.URL.Query().Get("vpath")
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	resp := lsResp{Lib: *lib, Path: vp}
	if s.inVault(abs) {
		writeErr(w, 403, "请通过「隐私保险箱」访问")
		return
	}
	if s.excluded(lib, abs) {
		writeErr(w, 403, "该目录已被排除")
		return
	}
	if s.inTrash(abs) {
		writeErr(w, 403, "回收站中的文件请通过「回收站」访问")
		return
	}
	if hasForeignSystemSegment(abs) {
		writeErr(w, 403, "该目录由 LinNasProMax 管理，已忽略")
		return
	}
	info, statErr := os.Stat(abs)
	if statErr != nil || !info.IsDir() {
		resp.Exists = false
		writeJSON(w, 200, resp)
		return
	}
	resp.Exists = true
	ents, err := s.dirEntriesFiltered(lib, abs)
	if err != nil {
		writeErr(w, 500, "读取目录失败: "+err.Error())
		return
	}
	resp.Total = len(ents)
	// 可选分页:超大目录前端一次取 2000 条、滚动到底再取下一页。
	// 不传 limit 时行为与过去完全一致(全量返回),老客户端不受影响。
	if limit := atoiDefault(r.URL.Query().Get("limit"), 0); limit > 0 {
		off := atoiDefault(r.URL.Query().Get("offset"), 0)
		if off < 0 {
			off = 0
		}
		if off > len(ents) {
			off = len(ents)
		}
		if limit > len(ents)-off {
			limit = len(ents) - off
		}
		end := off + limit
		if end > len(ents) {
			end = len(ents)
		}
		resp.Offset = off
		resp.Limit = limit
		resp.Entries = ents[off:end]
		writeJSONGzip(w, r, 200, resp)
		return
	}
	resp.Entries = ents
	writeJSONGzip(w, r, 200, resp)
}

// handleRaw streams a file with full Range support (206) — the core of
// in-browser video playback with seeking.
func (s *Server) handleRaw(w http.ResponseWriter, r *http.Request) {
	vp := r.URL.Query().Get("vpath")
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(abs) {
		writeErr(w, 403, "请通过「隐私保险箱」访问")
		return
	}
	if s.excluded(lib, abs) {
		writeErr(w, 403, "该路径已被排除")
		return
	}
	if s.inTrash(abs) {
		writeErr(w, 403, "回收站中的文件请通过「回收站」访问")
		return
	}
	if hasForeignSystemSegment(abs) {
		writeErr(w, 403, "该目录由 LinNasProMax 管理，已忽略")
		return
	}
	info, err := os.Stat(abs)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	if info.IsDir() {
		writeErr(w, 400, "这是目录")
		return
	}
	f, err := os.Open(abs)
	if err != nil {
		writeErr(w, 500, "打开文件失败: "+err.Error())
		return
	}
	defer f.Close()

	// 并发闸门 + 下载限速(播放流由 handleStream 打了 skip 标记,不受影响)。
	if !skipThrottle(r.Context()) {
		release, gerr := s.acquireTransfer(r.Context(), true)
		if gerr != nil {
			return
		}
		defer release()
	}
	w = s.wrapDownload(w, r)

	if r.URL.Query().Get("dl") != "" {
		w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+urlPathEscape(BaseVirtual(vp)))
	}
	w.Header().Set("Accept-Ranges", "bytes")
	// ServeContent handles Range/If-Range/206 automatically.
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}

func urlPathEscape(s string) string {
	// minimal RFC 5987 filename* escaping; browsers handle encoded UTF-8
	var b strings.Builder
	for _, c := range []byte(s) {
		if (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
			c == '-' || c == '.' || c == '_' || c == '~' {
			b.WriteByte(c)
		} else {
			const hexd = "0123456789ABCDEF"
			b.WriteByte('%')
			b.WriteByte(hexd[c>>4])
			b.WriteByte(hexd[c&0xf])
		}
	}
	return b.String()
}

func (s *Server) handleMkdir(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath string `json:"vpath"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	lib, abs, status, msg := s.resolveWritable(req.VPath)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	if lib.ReadOnly {
		writeErr(w, 403, errReadOnly.Error())
		return
	}
	if err := os.MkdirAll(abs, 0o755); err != nil {
		writeErr(w, 500, "创建目录失败: "+err.Error())
		return
	}
	invalidateDirCache(filepath.Dir(abs))
	s.indexUpdate(IndexChange{Add: req.VPath})
	writeJSON(w, 200, map[string]string{"vpath": req.VPath})
}

func (s *Server) handleRename(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath   string `json:"vpath"`
		NewName string `json:"newName"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if !SafeName(req.NewName) {
		writeErr(w, 400, "名称不合法")
		return
	}
	lib, abs, status, msg := s.resolveWritable(req.VPath)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	if lib.ReadOnly {
		writeErr(w, 403, errReadOnly.Error())
		return
	}
	dst := filepath.Join(filepath.Dir(abs), req.NewName)
	if _, err := os.Stat(dst); err == nil {
		writeErr(w, 409, "同名文件已存在")
		return
	}
	if err := os.Rename(abs, dst); err != nil {
		writeErr(w, 500, "重命名失败: "+err.Error())
		return
	}
	invalidateDirCache(filepath.Dir(abs))
	newVPath := JoinVirtual(DirVirtual(req.VPath), req.NewName)
	s.indexUpdate(IndexChange{Remove: req.VPath}, IndexChange{Add: newVPath})
	writeJSON(w, 200, map[string]string{"vpath": newVPath})
}

func (s *Server) handleDelete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath     string `json:"vpath"`
		Recursive bool   `json:"recursive"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	lib, abs, err := s.cfg.Resolve(req.VPath)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(abs) {
		writeErr(w, 403, "请通过「隐私保险箱」操作")
		return
	}
	if s.excluded(lib, abs) {
		writeErr(w, 403, "该路径已被排除")
		return
	}
	if hasForeignSystemSegment(abs) {
		writeErr(w, 403, "该目录由 LinNasProMax 管理，已忽略")
		return
	}
	if lib.ReadOnly {
		writeErr(w, 403, errReadOnly.Error())
		return
	}
	if filepath.Clean(abs) == filepath.Clean(lib.Path) {
		writeErr(w, 400, "不能删除存储库根目录")
		return
	}
	info, err := os.Stat(abs)
	if err != nil {
		if os.IsNotExist(err) {
			// 扫描结果可能已过期:目标已不存在视为删除成功,避免批量清理被单个陈旧项卡住。
			invalidateDirCache(filepath.Dir(abs))
			s.indexUpdate(IndexChange{Remove: req.VPath})
			s.dup.removePaths([]string{req.VPath})
			writeJSON(w, 200, map[string]bool{"ok": true})
			return
		}
		writeErr(w, 404, "文件不存在")
		return
	}
	if s.inTrash(abs) {
		writeErr(w, 403, "回收站中的文件请通过「回收站」访问")
		return
	}
	var derr error
	if info.IsDir() {
		// 移入回收站(同一存储库内),失败再彻底删除
		if _, terr := s.moveToTrash(lib, abs); terr != nil {
			derr = os.RemoveAll(abs)
		}
	} else {
		if _, terr := s.moveToTrash(lib, abs); terr != nil {
			derr = os.Remove(abs)
		}
	}
	if derr != nil {
		writeErr(w, 500, "删除失败: "+derr.Error())
		return
	}
	invalidateDirCache(filepath.Dir(abs))
	if !info.IsDir() {
		// 已删除文件的缩略图缓存不再有用,顺手清掉,避免删图后磁盘仍残留预览。
		s.purgeThumbFor(abs)
	}
	s.indexUpdate(IndexChange{Remove: req.VPath})
	// 重复文件列表可能正被打开:立即剔除已删除项,避免清理后页面看起来没变化。
	s.dup.removePaths([]string{req.VPath})
	writeJSON(w, 200, map[string]bool{"ok": true})
}
