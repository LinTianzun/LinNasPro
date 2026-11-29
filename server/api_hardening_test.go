package main

import (
	"bytes"
	"encoding/json"
	"log"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

func newBareServer() *Server {
	return &Server{mux: http.NewServeMux(), cfg: &Config{DataDir: os.TempDir()}}
}

func TestLogRequestsAddsRequestIDAndJSONLog(t *testing.T) {
	s := newBareServer()
	var buf bytes.Buffer
	oldOut := log.Writer()
	log.SetOutput(&buf)
	defer log.SetOutput(oldOut)

	h := s.logRequests(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusCreated)
	}))
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/ls?vpath=/lib1", nil)
	h.ServeHTTP(rec, req)

	rid := rec.Header().Get("X-Request-ID")
	if len(rid) != 16 {
		t.Fatalf("X-Request-ID = %q, want 16 hex chars", rid)
	}
	for _, c := range rid {
		if !strings.ContainsRune("0123456789abcdef", c) {
			t.Fatalf("X-Request-ID %q is not hex", rid)
		}
	}

	line := buf.String()
	start := strings.IndexByte(line, '{')
	if start < 0 {
		t.Fatalf("log line is not JSON: %q", line)
	}
	var entry map[string]any
	if err := json.Unmarshal([]byte(line[start:]), &entry); err != nil {
		t.Fatalf("decode access log: %v (line %q)", err, line)
	}
	for _, key := range []string{"time", "requestId", "method", "path", "status", "durMs", "ip", "user"} {
		if _, ok := entry[key]; !ok {
			t.Errorf("access log missing %q: %s", key, line)
		}
	}
	if entry["requestId"] != rid {
		t.Errorf("requestId = %v, want %q", entry["requestId"], rid)
	}
	if entry["method"] != http.MethodGet || entry["path"] != "/api/ls" {
		t.Errorf("method/path = %v/%v", entry["method"], entry["path"])
	}
	if entry["status"] != float64(http.StatusCreated) {
		t.Errorf("status = %v, want 201", entry["status"])
	}
}

func TestLogRequestsReusesClientRequestID(t *testing.T) {
	s := newBareServer()
	var buf bytes.Buffer
	oldOut := log.Writer()
	log.SetOutput(&buf)
	defer log.SetOutput(oldOut)

	h := s.logRequests(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/ls", nil)
	req.Header.Set("X-Request-ID", "0123456789abcdef")
	h.ServeHTTP(rec, req)

	if got := rec.Header().Get("X-Request-ID"); got != "0123456789abcdef" {
		t.Fatalf("X-Request-ID = %q, want client-provided value", got)
	}
	if !strings.Contains(buf.String(), `"requestId":"0123456789abcdef"`) {
		t.Fatalf("access log did not reuse request id: %q", buf.String())
	}
}

func TestRecoverPanicReturns500JSON(t *testing.T) {
	s := newBareServer()
	s.mux.HandleFunc("/boom", func(w http.ResponseWriter, r *http.Request) {
		panic("boom")
	})

	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/boom", nil))
	if rec.Code != http.StatusInternalServerError {
		t.Fatalf("status = %d, want 500", rec.Code)
	}
	var resp map[string]string
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode panic response: %v", err)
	}
	if resp["error"] != "服务内部错误" {
		t.Fatalf("error = %q, want 服务内部错误", resp["error"])
	}
}

func TestRecoverPanicDoesNotRewriteStartedResponse(t *testing.T) {
	s := newBareServer()
	s.mux.HandleFunc("/partial", func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusAccepted)
		_, _ = w.Write([]byte("partial"))
		panic("late")
	})

	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/partial", nil))
	if rec.Code != http.StatusAccepted {
		t.Fatalf("status = %d, want 202 (already written)", rec.Code)
	}
	if rec.Body.String() != "partial" {
		t.Fatalf("body = %q, want %q", rec.Body.String(), "partial")
	}
}

func TestSecurityHeadersAppliedToAllRoutes(t *testing.T) {
	s := newBareServer()
	s.mux.HandleFunc("/anything", func(w http.ResponseWriter, r *http.Request) {})

	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/anything", nil))
	want := map[string]string{
		"X-Content-Type-Options": "nosniff",
		"X-Frame-Options":        "SAMEORIGIN",
		"Referrer-Policy":        "strict-origin-when-cross-origin",
		"Permissions-Policy":     "camera=(), microphone=(), geolocation=()",
	}
	for k, v := range want {
		if got := rec.Header().Get(k); got != v {
			t.Errorf("%s = %q, want %q", k, got, v)
		}
	}
}

func TestShutdownHTTPClosesServer(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	srv := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {})}
	done := make(chan error, 1)
	go func() { done <- srv.Serve(ln) }()

	shutdownHTTP(srv)
	select {
	case err := <-done:
		if err != http.ErrServerClosed {
			t.Fatalf("Serve returned %v, want http.ErrServerClosed", err)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("Serve did not return after shutdownHTTP")
	}
}
