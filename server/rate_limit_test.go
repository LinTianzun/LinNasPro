package main

import (
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

// T-11:登录外接口速率限制。锁住四件事:档位分类、窗口内突发后 429、
// 窗口滑过后恢复、健康检查豁免(Android 轮询不能误报离线)。

func TestRateTierClassification(t *testing.T) {
	cases := []struct {
		path string
		want int
	}{
		{"/api/health", -1},          // 豁免:定时轮询
		{"/api/health/deep", -1},     // 前缀匹配
		{"/api/raw?vpath=%2Flib1%2Fa.mp4", 1},  // 高成本:原文流
		{"/api/thumb?vpath=%2Flib1%2Fpic.jpg", 1}, // 高成本:缩略图(要起 ffmpeg)
		{"/api/search?q=abc", 1},     // 高成本:全文搜索
		{"/api/browse?vpath=%2Flib1", 0},      // 普通
		{"/api/upload/init", 0},      // 普通
	}
	for _, c := range cases {
		if got := rateTier(c.path); got != c.want {
			t.Errorf("rateTier(%q) = %d, want %d", c.path, got, c.want)
		}
	}
}

// 突发上限之内放行,撞上限立刻 429 并带 Retry-After。
func TestRateLimiterAllowsBurstThenRejects(t *testing.T) {
	rl := newRateLimiter()
	max := 3
	for i := 0; i < max; i++ {
		ok, retry := rl.allow("1.2.3.4", max)
		if !ok {
			t.Fatalf("第 %d 次请求应放行", i+1)
		}
		if retry != 0 {
			t.Fatalf("放行时 retryAfter 应为 0, got %v", retry)
		}
	}
	ok, retry := rl.allow("1.2.3.4", max)
	if ok {
		t.Fatal("第 4 次请求应被拒")
	}
	if retry <= 0 {
		t.Fatalf("被拒时应给出正的 retryAfter, got %v", retry)
	}
}

// 不同 key 互不干扰(多设备各自计数)。
func TestRateLimiterKeysAreIndependent(t *testing.T) {
	rl := newRateLimiter()
	for i := 0; i < rateExpensiveMax; i++ {
		rl.allow("10.0.0.1", rateExpensiveMax)
	}
	if ok, _ := rl.allow("10.0.0.2", rateExpensiveMax); !ok {
		t.Fatal("另一个 IP 不应受第一个 IP 的计数影响")
	}
}

// 窗口滑过后恢复:注入时钟推进 rateWindow+ε。
func TestRateLimiterWindowRecovery(t *testing.T) {
	base := time.Date(2026, 12, 7, 12, 0, 0, 0, time.UTC)
	cur := base
	rl := newRateLimiter()
	rl.now = func() time.Time { return cur }
	max := 2
	for i := 0; i < max; i++ {
		if ok, _ := rl.allow("9.9.9.9", max); !ok {
			t.Fatalf("第 %d 次应放行", i+1)
		}
	}
	if ok, _ := rl.allow("9.9.9.9", max); ok {
		t.Fatal("窗口内第 3 次应被拒")
	}
	cur = base.Add(rateWindow + time.Second)
	if ok, _ := rl.allow("9.9.9.9", max); !ok {
		t.Fatal("窗口滑过后应恢复放行")
	}
}

// 中间件层:高成本接口撞上限返回 429 + Retry-After,普通接口不受影响。
func TestRateLimitMiddleware(t *testing.T) {
	s := &Server{}
	ok := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	})
	h := s.rateLimit(ok)

	// /api/raw 属 expensive 档,默认上限 180。
	for i := 0; i < rateExpensiveMax; i++ {
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/raw?vpath=x", nil))
		if rec.Code != http.StatusOK {
			t.Fatalf("第 %d 次 /api/raw 应放行, got %d", i+1, rec.Code)
		}
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/raw?vpath=x", nil))
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("第 %d 次 /api/raw 应 429, got %d", rateExpensiveMax+1, rec.Code)
	}
	if ra := rec.Header().Get("Retry-After"); ra == "" {
		t.Fatal("429 应带 Retry-After 头")
	}

	// /api/health 豁免:远超任何上限也不限。
	for i := 0; i < rateNormalMax*2; i++ {
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/health", nil))
		if rec.Code != http.StatusOK {
			t.Fatalf("/api/health 第 %d 次应豁免限流, got %d", i+1, rec.Code)
		}
	}
}

// 排序验证:限流在鉴权之前——没有凭据的洪水同样被挡(而不是先 401)。
func TestRateLimitWrapsBeforeWithToken(t *testing.T) {
	s, sess := newMediaCookieServer(t)
	inner := s.withToken(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	h := s.rateLimit(inner)

	// 无凭据请求:前 rateExpensiveMax 次因限流未到而 401(未撞上限),
	// 之后撞上限 → 429。若限流在鉴权之后,应始终 401。
	rec := httptest.NewRecorder()
	for i := 0; i <= rateExpensiveMax; i++ {
		rec = httptest.NewRecorder()
		h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/raw?vpath=x", nil))
		if i < rateExpensiveMax && rec.Code != http.StatusUnauthorized {
			t.Fatalf("第 %d 次无凭据请求应 401(未撞限流上限), got %d", i+1, rec.Code)
		}
	}
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("撞上限后应 429(证明限流先于鉴权), got %d", rec.Code)
	}
	_ = sess
}
