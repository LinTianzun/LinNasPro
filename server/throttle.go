package main

import (
	"context"
	"io"
	"math"
	"net/http"
	"sync"
	"time"
)

// 传输限速与并发闸门(服务端全局)。
//
// 为什么放在服务端:带宽是 NAS 的物理资源,只有服务端限才管得住——客户端各自
// 设一个上限,换个客户端、直接用 curl、或者跑 WebDAV 就绕过了。四个参数
// (上传限速 / 下载限速 / 同时上传数 / 同时下载数)加一个「播放时自动降速」开关,
// 都落在 config.json,Web 管理端与 Android 设置页都能改,改完立即生效。
//
// 限速用令牌桶按 64KB 小块排队;并发用可动态改变上限的闸门。二者都读当前配置,
// 所以设置页改完不用重启。

const (
	// defaultMaxUploads / defaultMaxDownloads 并发默认值。
	defaultMaxUploads   = 3
	defaultMaxDownloads = 3
	// throttleBlock 限速时的最大单次读写块。
	throttleBlock = 64 << 10
	// playbackFallbackBps 播放中自动降速的兜底带宽(用户未设限速时):2MB/s。
	playbackFallbackBps = 2 << 20
	// playbackThrottlePercent 播放中把设定限速压到 30%。
	playbackThrottlePercent = 30
)

// flowLimiter 是单向令牌桶。速率每次调用传入(可能随设置变化),桶容量取
// max(速率, 本次块大小),保证低速率下也不会永远凑不满一个块。
type flowLimiter struct {
	mu     sync.Mutex
	tokens float64
	last   time.Time
}

func (f *flowLimiter) take(ctx context.Context, rate int64, n int) error {
	if rate <= 0 || n <= 0 {
		return nil
	}
	for {
		f.mu.Lock()
		now := time.Now()
		if f.last.IsZero() {
			f.last = now
		}
		f.tokens += float64(rate) * now.Sub(f.last).Seconds()
		f.last = now
		capacity := math.Max(float64(rate), float64(n))
		if f.tokens > capacity {
			f.tokens = capacity
		}
		if f.tokens >= float64(n) {
			f.tokens -= float64(n)
			f.mu.Unlock()
			return nil
		}
		wait := time.Duration((float64(n) - f.tokens) / float64(rate) * float64(time.Second))
		f.mu.Unlock()
		if wait < time.Millisecond {
			wait = time.Millisecond
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(wait):
		}
	}
}

// dynGate 是上限可动态变化的并发闸门(到达上限时按 ctx 等待)。
type dynGate struct {
	mu  sync.Mutex
	cur int
	ch  chan struct{}
}

func newDynGate() *dynGate { return &dynGate{ch: make(chan struct{})} }

func (g *dynGate) acquire(ctx context.Context, limit int) error {
	if limit <= 0 {
		limit = 1
	}
	for {
		g.mu.Lock()
		if g.cur < limit {
			g.cur++
			g.mu.Unlock()
			return nil
		}
		wait := g.ch
		g.mu.Unlock()
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-wait:
		}
	}
}

func (g *dynGate) release() {
	g.mu.Lock()
	if g.cur > 0 {
		g.cur--
	}
	c := g.ch
	g.ch = make(chan struct{})
	g.mu.Unlock()
	close(c)
}

// activityGauge 记录「正在播放/转码」的会话数。
type activityGauge struct {
	mu sync.Mutex
	n  int
}

func (g *activityGauge) inc() { g.mu.Lock(); g.n++; g.mu.Unlock() }
func (g *activityGauge) dec() {
	g.mu.Lock()
	if g.n > 0 {
		g.n--
	}
	g.mu.Unlock()
}
func (g *activityGauge) active() int {
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.n
}

// ctxSkipThrottle 标记「这条请求是播放流」:播放本身不能再被下载限速或并发闸门
// 掐住,否则看视频时自动降速会把正在看的视频也限了。
type ctxKeySkipThrottle struct{}

func withSkipThrottle(ctx context.Context) context.Context {
	return context.WithValue(ctx, ctxKeySkipThrottle{}, true)
}

func skipThrottle(ctx context.Context) bool {
	v, _ := ctx.Value(ctxKeySkipThrottle{}).(bool)
	return v
}

// effLimitBps 取当前生效的限速(字节/秒,0 = 不限),播放中按规则压到 30%。
func (s *Server) effLimitBps(download bool) int64 {
	kbps := s.cfg.UploadLimitKBps
	if download {
		kbps = s.cfg.DownloadLimitKBps
	}
	if kbps < 0 {
		kbps = 0
	}
	base := int64(kbps) * 1024
	if s.playGauge == nil || !s.cfg.ThrottleDuringPlayback || s.playGauge.active() == 0 {
		return base
	}
	if base <= 0 {
		return playbackFallbackBps
	}
	return base * playbackThrottlePercent / 100
}

func (s *Server) maxUploads() int {
	if s.cfg.MaxUploads <= 0 {
		return defaultMaxUploads
	}
	return s.cfg.MaxUploads
}

func (s *Server) maxDownloads() int {
	if s.cfg.MaxDownloads <= 0 {
		return defaultMaxDownloads
	}
	return s.cfg.MaxDownloads
}

// acquireTransfer 抢占一个传输并发名额,返回释放函数。播放流不占名额。
func (s *Server) acquireTransfer(ctx context.Context, download bool) (func(), error) {
	g, limit := s.upGate, s.maxUploads()
	if download {
		g, limit = s.downGate, s.maxDownloads()
	}
	if g == nil { // 测试里直接构造 &Server{} 时没有闸门,等价不限并发
		return func() {}, nil
	}
	if err := g.acquire(ctx, limit); err != nil {
		return nil, err
	}
	return g.release, nil
}

// throttleWriter 把下载响应按当前下载限速切块写出。
type throttleWriter struct {
	s   *Server
	ctx context.Context
	w   io.Writer
}

func (t *throttleWriter) Write(p []byte) (int, error) {
	written := 0
	for len(p) > 0 {
		n := len(p)
		if n > throttleBlock {
			n = throttleBlock
		}
		if t.s.downFlow != nil {
			if err := t.s.downFlow.take(t.ctx, t.s.effLimitBps(true), n); err != nil {
				return written, err
			}
		}
		m, err := t.w.Write(p[:n])
		written += m
		if err != nil {
			return written, err
		}
		p = p[n:]
	}
	return written, nil
}

// throttleReader 把上传请求体按当前上传限速读出。
type throttleReader struct {
	s   *Server
	ctx context.Context
	r   io.Reader
}

func (t *throttleReader) Read(p []byte) (int, error) {
	if len(p) > throttleBlock {
		p = p[:throttleBlock]
	}
	n, err := t.r.Read(p)
	if n > 0 {
		if t.s.upFlow != nil {
			if werr := t.s.upFlow.take(t.ctx, t.s.effLimitBps(false), n); werr != nil {
				return 0, werr
			}
		}
	}
	return n, err
}

// Close 透传给底层请求体(保持 io.ReadCloser 契约)。
func (t *throttleReader) Close() error {
	if c, ok := t.r.(io.Closer); ok {
		return c.Close()
	}
	return nil
}

// throttleResponseWriter 让 http.ServeContent 的写入经过限速器。
type throttleResponseWriter struct {
	http.ResponseWriter
	tw *throttleWriter
}

func (w *throttleResponseWriter) Write(p []byte) (int, error) { return w.tw.Write(p) }

// wrapDownload 按需包装响应写入器(播放流、未限速时原样返回)。
func (s *Server) wrapDownload(w http.ResponseWriter, r *http.Request) http.ResponseWriter {
	if skipThrottle(r.Context()) || s.downFlow == nil || s.effLimitBps(true) <= 0 {
		return w
	}
	return &throttleResponseWriter{
		ResponseWriter: w,
		tw:             &throttleWriter{s: s, ctx: r.Context(), w: w},
	}
}

// wrapUpload 按需包装上传请求体。
func (s *Server) wrapUpload(r *http.Request) {
	if s.upFlow != nil && s.effLimitBps(false) > 0 {
		r.Body = &throttleReader{s: s, ctx: r.Context(), r: r.Body}
	}
}
