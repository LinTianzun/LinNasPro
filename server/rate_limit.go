package main

import (
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"
)

// T-11:登录外接口的速率限制。登录本身已有「用户名 + IP」指数退避锁定
// (security.go 的 bruteState),这一层补的是其余接口:按来源 IP 做滑动
// 窗口计数。局域网里任何设备(含被入侵的手机、恶意脚本)都能对服务端
// 发起洪水,高成本接口(缩略图生成要起 ffmpeg、原文抽取、全文搜索要扫
// 索引)尤其容易被单点打垮。
const (
	// rateWindow 是计数窗口长度。
	rateWindow = time.Minute
	// rateNormalMax 普通接口每分钟上限。浏览 / 上传 / 下载的正常节奏
	// 远低于此,只有脚本化洪水会撞上。
	rateNormalMax = 600
	// rateExpensiveMax 高成本接口每分钟上限。单请求成本高得多,
	// 收紧一档;媒体库首屏 60 张缩略图仍是一次性突发,不受影响。
	rateExpensiveMax = 180
	// rateSweepEvery 每多少次请求做一次全表清理,防止 map 随来源 IP
	// 无限增长(每个来过一次的 IP 都留一个 key)。
	rateSweepEvery = 512
	// rateShareTargetMax 是单个分享对单个来源 IP 每分钟的访问上限,
	// 覆盖密码校验、内容读取、票据签发与兑换。通用 IP 限流是 600/min,
	// 这层按 (share id, clientIP) 收紧,防止针对某一个分享的密码爆破与刷取。
	rateShareTargetMax = 60
	// rateUploadControlMax 是单 IP 每分钟 init/status/abort 三个控制接口的
	// 合计上限。分片(chunk)不在这里限:它已由并发闸门 + 带宽限速覆盖,
	// 且正常上传的分片请求量远高于 60/min。
	rateUploadControlMax = 60
)

var (
	// rateSkipPrefixes 完全不限流的路径。健康检查被 Android 定时轮询,
	// 限流会让「服务器在线」误报离线。
	rateSkipPrefixes = []string{"/api/health"}
	// rateExpensivePrefixes 高成本接口前缀(缩略图 / 原文流 / 全文搜索)。
	rateExpensivePrefixes = []string{"/api/raw", "/api/thumb", "/api/search"}
)

// rateLimiter 是按 key(来源 IP)的滑动窗口限流器。
// now 可注入,便于测试确定性推进时间。
type rateLimiter struct {
	mu     sync.Mutex
	hits   map[string][]time.Time
	now    func() time.Time
	sweeps int
}

func newRateLimiter() *rateLimiter {
	return &rateLimiter{hits: map[string][]time.Time{}, now: time.Now}
}

// allow 判定 key 在「每分钟 max 次」的窗口内还能不能再来一次;
// 放行时记录本次时间戳。retryAfter 仅在被拒时有意义。
func (rl *rateLimiter) allow(key string, max int) (bool, time.Duration) {
	rl.mu.Lock()
	defer rl.mu.Unlock()
	now := rl.now()
	cut := now.Add(-rateWindow)
	hs := rl.hits[key]
	// 丢弃窗口外的旧时间戳(就地压缩,避免切片无限膨胀)
	n := 0
	for _, ts := range hs {
		if ts.After(cut) {
			hs[n] = ts
			n++
		}
	}
	if n < max {
		rl.hits[key] = append(hs[:n], now)
		return true, 0
	}
	oldest := hs[0]
	retry := oldest.Add(rateWindow).Sub(now)
	if retry < 0 {
		retry = 0
	}
	rl.hits[key] = hs[:n]
	return false, retry
}

// sweep 清掉过期的窗口外时间戳并回收空 key,保证 map 与切片不随历史来源无限增长。
func (rl *rateLimiter) sweep() {
	rl.mu.Lock()
	defer rl.mu.Unlock()
	cut := rl.now().Add(-rateWindow)
	for k, hs := range rl.hits {
		n := 0
		for _, ts := range hs {
			if ts.After(cut) {
				hs[n] = ts
				n++
			}
		}
		if n == 0 {
			delete(rl.hits, k)
		} else {
			rl.hits[k] = hs[:n]
		}
	}
}

// rateTier 返回接口档位:1 = 高成本,0 = 普通,-1 = 完全不限流。
func rateTier(p string) int {
	for _, prefix := range rateSkipPrefixes {
		if strings.HasPrefix(p, prefix) {
			return -1
		}
	}
	for _, prefix := range rateExpensivePrefixes {
		if strings.HasPrefix(p, prefix) {
			return 1
		}
	}
	return 0
}

// rateLimiterOf 惰性初始化 Server 上的限流器(与 pairCodeStoreOf 同款:
// 测试里大量直接用 &Server{...} 字面量构造,不能要求每处都记得初始化)。
func (s *Server) rateLimiterOf() *rateLimiter {
	s.rlOnce.Do(func() { s.rateLimiter = newRateLimiter() })
	return s.rateLimiter
}

// rateLimit 包装整个 /api 子链:在鉴权之前限流,未登录的洪水同样被挡。
// 已登录用户的正常浏览不受影响(阈值按「每分钟」计,远高于人工节奏)。
func (s *Server) rateLimit(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		tier := rateTier(r.URL.Path)
		if tier < 0 {
			next.ServeHTTP(w, r)
			return
		}
		max := rateNormalMax
		if tier > 0 {
			max = rateExpensiveMax
		}
		rl := s.rateLimiterOf()
		ok, retry := rl.allow(clientIP(r), max)
		if !ok {
			writeRateLimited(w, "请求过于频繁,请稍后再试", retry)
			return
		}
		if rl.tick() {
			rl.sweep()
		}
		next.ServeHTTP(w, r)
	})
}

// writeRateLimited 写出 429 并带 Retry-After(秒,向上取整到至少 1 秒)。
func writeRateLimited(w http.ResponseWriter, msg string, retry time.Duration) {
	secs := int64(retry.Seconds()) + 1
	w.Header().Set("Retry-After", strconv.FormatInt(secs, 10))
	writeErr(w, http.StatusTooManyRequests, msg)
}

// shareRateLimiterOf / uploadRateLimiterOf 惰性初始化按目标的专项限流器。
func (s *Server) shareRateLimiterOf() *rateLimiter {
	s.shareRLOnce.Do(func() { s.shareRateLimiter = newRateLimiter() })
	return s.shareRateLimiter
}

func (s *Server) uploadRateLimiterOf() *rateLimiter {
	s.uploadRLOnce.Do(func() { s.uploadRateLimiter = newRateLimiter() })
	return s.uploadRateLimiter
}

// allowUploadControl 按来源 IP 对上传控制接口(init/status/abort)合计限流。
func (s *Server) allowUploadControl(ip string) (bool, time.Duration) {
	rl := s.uploadRateLimiterOf()
	ok, retry := rl.allow("upload\x00"+ip, rateUploadControlMax)
	if rl.tick() {
		rl.sweep()
	}
	return ok, retry
}

// allowShareTarget 按 (分享 id, 来源 IP) 做滑动窗口限流。
func (s *Server) allowShareTarget(shareID, ip string) (bool, time.Duration) {
	rl := s.shareRateLimiterOf()
	ok, retry := rl.allow("share\x00"+shareID+"\x00"+ip, rateShareTargetMax)
	if rl.tick() {
		rl.sweep()
	}
	return ok, retry
}

// uploadControlLimit 只拦 /api/upload/init、status、abort 三个控制接口;
// 分片(chunk)与完成(complete)不在此限,分别由 throttle 与单次收尾覆盖。
func (s *Server) uploadControlLimit(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/api/upload/init", "/api/upload/status", "/api/upload/abort":
		default:
			next.ServeHTTP(w, r)
			return
		}
		if ok, retry := s.allowUploadControl(clientIP(r)); !ok {
			writeRateLimited(w, "上传操作过于频繁,请稍后再试", retry)
			return
		}
		next.ServeHTTP(w, r)
	})
}

// tick 计数并在达到 rateSweepEvery 时提示该清理了(调用方拿返回值决定 sweep)。
func (rl *rateLimiter) tick() bool {
	rl.mu.Lock()
	defer rl.mu.Unlock()
	rl.sweeps++
	if rl.sweeps >= rateSweepEvery {
		rl.sweeps = 0
		return true
	}
	return false
}
