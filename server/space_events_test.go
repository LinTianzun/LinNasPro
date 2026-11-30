package main

import (
	"bytes"
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

// sseRecorder 是并发安全的 SSE 响应收集器,避免测试读写 ResponseRecorder 竞争。
type sseRecorder struct {
	mu  sync.Mutex
	h   http.Header
	buf bytes.Buffer
}

func newSSERecorder() *sseRecorder { return &sseRecorder{h: http.Header{}} }

func (w *sseRecorder) Header() http.Header { return w.h }
func (w *sseRecorder) WriteHeader(int)     {}

func (w *sseRecorder) Write(p []byte) (int, error) {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.buf.Write(p)
}

func (w *sseRecorder) Flush() {}

func (w *sseRecorder) body() string {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.buf.String()
}

func waitSSE(t *testing.T, w *sseRecorder, substr string) string {
	t.Helper()
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if s := w.body(); strings.Contains(s, substr) {
			return s
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatalf("等待 SSE 片段 %q 超时,当前输出: %q", substr, w.body())
	return ""
}

// TestSpaceEventsDeliversNewMessage 验证订阅建立后发布的消息能即时推送到 SSE。
func TestSpaceEventsDeliversNewMessage(t *testing.T) {
	s := newSpaceTestServer(t)
	h := s.Handler()

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	req := httptest.NewRequest(http.MethodGet, "/api/space/events?after=0", nil).WithContext(ctx)
	w := newSSERecorder()
	done := make(chan struct{})
	go func() {
		defer close(done)
		s.handleSpaceEvents(w, req)
	}()
	// 新实现先订阅再写响应头,看到 retry 即说明订阅已就绪。
	waitSSE(t, w, "retry: 3000")

	rec := spaceReq(t, h, http.MethodPost, "/api/space/messages", []byte(`{"text":"hi"}`))
	if rec.Code != http.StatusOK {
		t.Fatalf("发送失败: %d %s", rec.Code, rec.Body.String())
	}
	var msg spaceMessage
	decodeJSON(t, rec, &msg)

	waitSSE(t, w, fmt.Sprintf(`"seq":%d`, msg.Seq))

	cancel()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("取消后 SSE 处理未退出")
	}
}
