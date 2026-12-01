package main

import (
	"io"
	"net/http"
	"sync"
	"time"
)

// ============================================================
//  网络吞吐统计:按秒分桶记录上传(请求体)与下载(响应体)字节数,
//  总览页据此展示当前项目的实时上传 / 下载速率。
//  统计口径基于本进程实际收发的 HTTP 字节,不依赖外部网卡计数。
// ============================================================

const (
	netWindowSec = 5 // 速率取最近 5 秒窗口
	netBuckets   = 8 // 环形桶数量,需大于窗口
)

type netBucket struct {
	sec  int64
	up   int64 // 请求体字节(客户端 → 服务端)
	down int64 // 响应体字节(服务端 → 客户端)
}

type netMeter struct {
	mu      sync.Mutex
	buckets [netBuckets]netBucket
}

func newNetMeter() *netMeter { return &netMeter{} }

func (m *netMeter) bucketLocked(sec int64) *netBucket {
	idx := int(sec % netBuckets)
	if idx < 0 {
		idx += netBuckets
	}
	b := &m.buckets[idx]
	if b.sec != sec {
		b.sec = sec
		b.up = 0
		b.down = 0
	}
	return b
}

func (m *netMeter) addUp(n int64) {
	if m == nil || n <= 0 {
		return
	}
	m.mu.Lock()
	b := m.bucketLocked(time.Now().Unix())
	b.up += n
	m.mu.Unlock()
}

func (m *netMeter) addDown(n int64) {
	if m == nil || n <= 0 {
		return
	}
	m.mu.Lock()
	b := m.bucketLocked(time.Now().Unix())
	b.down += n
	m.mu.Unlock()
}

// rate 返回最近 netWindowSec 秒的平均上传 / 下载速率(B/s)。
func (m *netMeter) rate(now time.Time) (up, down int64) {
	if m == nil {
		return 0, 0
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	sec := now.Unix()
	for _, b := range m.buckets {
		if b.sec > sec-netWindowSec && b.sec <= sec {
			up += b.up
			down += b.down
		}
	}
	return up / netWindowSec, down / netWindowSec
}

// netReadCloser 统计请求体读取的字节数(上传)。
type netReadCloser struct {
	io.ReadCloser
	up *netMeter
}

func (r *netReadCloser) Read(p []byte) (int, error) {
	n, err := r.ReadCloser.Read(p)
	if n > 0 {
		r.up.addUp(int64(n))
	}
	return n, err
}

// netResponseWriter 统计响应体写出的字节数(下载),并透传 Flush 供 SSE / 流式响应使用。
type netResponseWriter struct {
	http.ResponseWriter
	down *netMeter
}

func (w *netResponseWriter) Write(p []byte) (int, error) {
	n, err := w.ResponseWriter.Write(p)
	if n > 0 {
		w.down.addDown(int64(n))
	}
	return n, err
}

func (w *netResponseWriter) Flush() {
	if f, ok := w.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

func (w *netResponseWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }

// netMeterMiddleware 在整条 HTTP 链路上统计收发字节数。
func (s *Server) netMeterMiddleware(next http.Handler) http.Handler {
	if s.net == nil {
		return next
	}
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Body != nil {
			r.Body = &netReadCloser{ReadCloser: r.Body, up: s.net}
		}
		next.ServeHTTP(&netResponseWriter{ResponseWriter: w, down: s.net}, r)
	})
}
