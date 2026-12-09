package main

import (
	"io"
	"log"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// S1:公开接口曾因注册在更具体的 ServeMux pattern 上而绕过 /api/ 的限流链。
// 这组测试从真实 NewServer 路由进入,逐个确认「免 token 但不限流豁免」。

func newPublicAPIServer(t *testing.T) *Server {
	t.Helper()
	cfg := &Config{
		DataDir: t.TempDir(),
		Libraries: []Library{{
			ID: "lib1", Name: "test", Path: t.TempDir(), Enabled: true,
		}},
	}
	s := NewServer(cfg)
	// 配对码失败会写异步审计日志;不关掉常开文件句柄,Windows 上 t.TempDir 清不掉。
	t.Cleanup(func() { _ = s.audit.Close() })
	return s
}

func TestPublicAPIRoutesAreRateLimited(t *testing.T) {
	// 下面要发 4000+ 次请求,访问日志写到 io.Discard 保持测试输出干净。
	prev := log.Writer()
	log.SetOutput(io.Discard)
	t.Cleanup(func() { log.SetOutput(prev) })

	cases := []struct {
		name      string
		method    string
		target    string
		realBurst bool
	}{
		{"pair info", http.MethodGet, "/api/pair", false},
		{"pair qr", http.MethodGet, "/api/pair/qr", false},
		// GET / POST 各选一条代表性路由跑真实高频请求,验证滑动窗口本身。
		{"pair claim", http.MethodPost, "/api/pair/claim", true},
		{"share info", http.MethodGet, "/api/share/nope", true},
		// 其余路由只需证明「这条 pattern 确实挂了限流中间件」,直接填满窗口,
		// 避免 4000+ 次请求把整套测试拖慢(窗口算法已由上面两条覆盖)。
		{"share raw", http.MethodGet, "/api/share/nope/raw", false},
		{"inbox info", http.MethodGet, "/api/inbox/nope", false},
		{"inbox upload", http.MethodPost, "/api/inbox/nope/upload", false},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			s := newPublicAPIServer(t)
			makeReq := func() *http.Request {
				req := httptest.NewRequest(tc.method, tc.target, strings.NewReader("{}"))
				req.RemoteAddr = "198.51.100.7:1234"
				return req
			}

			// 第一次请求必须能到达 handler(不被鉴权拦住、也不被限流挡住)。
			rec := httptest.NewRecorder()
			s.Handler().ServeHTTP(rec, makeReq())
			if rec.Code == http.StatusTooManyRequests {
				t.Fatalf("首次请求不应被限流, got %d", rec.Code)
			}
			if rec.Header().Get("X-Request-ID") == "" {
				t.Fatal("公开接口也应经过 logRequests,带 X-Request-ID")
			}

			if tc.realBurst {
				// 真实高频请求跑满滑动窗口(不注入假时间戳):漏挂限流就会一直 200/401。
				for i := 1; i < rateNormalMax; i++ {
					rec = httptest.NewRecorder()
					s.Handler().ServeHTTP(rec, makeReq())
					if rec.Code == http.StatusTooManyRequests {
						t.Fatalf("第 %d 次请求过早被限流", i+1)
					}
				}
			} else {
				// 注入满窗口:只验证该 pattern 挂了中间件;窗口算法由 realBurst 用例验证。
				now := time.Now()
				hits := make([]time.Time, rateNormalMax)
				for i := range hits {
					hits[i] = now
				}
				s.rateLimiterOf().hits[clientIP(makeReq())] = hits
			}
			rec = httptest.NewRecorder()
			s.Handler().ServeHTTP(rec, makeReq())
			if rec.Code != http.StatusTooManyRequests {
				t.Fatalf("第 %d 次请求应 429, got %d", rateNormalMax+1, rec.Code)
			}
			if rec.Header().Get("Retry-After") == "" {
				t.Fatal("429 应带 Retry-After")
			}
		})
	}
}

// /s/{id}、/c/{id}、/pair 是页面路由而不是 API,不能被误挂限流链。
func TestPublicPageRoutesStayUnlimited(t *testing.T) {
	s := newPublicAPIServer(t)
	// 这里仍用注入假时间戳的写法:本测试只关心「页面路由根本没挂限流」,
	// 窗口算法本身已由上面的真实高频请求覆盖。
	for _, target := range []string{"/pair", "/s/nope", "/c/nope"} {
		req := httptest.NewRequest(http.MethodGet, target, nil)
		req.RemoteAddr = "203.0.113.9:1234"
		now := time.Now()
		hits := make([]time.Time, rateNormalMax)
		for i := range hits {
			hits[i] = now
		}
		s.rateLimiterOf().hits[clientIP(req)] = hits
		rec := httptest.NewRecorder()
		s.Handler().ServeHTTP(rec, req)
		if rec.Code == http.StatusTooManyRequests {
			t.Fatalf("页面路由 %s 不应被限流, got %d", target, rec.Code)
		}
	}
}
