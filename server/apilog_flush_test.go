package main

import (
	"net/http"
	"net/http/httptest"
	"testing"
)

// /api 的日志中间件把 ResponseWriter 包了一层,必须透传 http.Flusher,
// 否则 SSE 端点(/api/tasks/stream、/api/space/events)会回 500「服务器不支持流式响应」。
func TestLoggingResponseWriterKeepsFlusher(t *testing.T) {
	s := &Server{}
	called := false
	h := s.logRequests(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		called = true
		f, ok := w.(http.Flusher)
		if !ok {
			t.Fatalf("打包后的 ResponseWriter 丢了 http.Flusher,SSE 会失败")
		}
		f.Flush()
		if _, ok := w.(interface{ Unwrap() http.ResponseWriter }); !ok {
			t.Fatalf("打包后的 ResponseWriter 丢了 Unwrap,http.ResponseController 无法穿透")
		}
	}))
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/tasks/stream", nil))
	if !called {
		t.Fatal("中间件没有调用到下一个 handler")
	}
}
