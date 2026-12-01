package main

import (
	"bytes"
	"compress/gzip"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
)

// gunzipBody 解压响应体,便于与未压缩版本逐字节比较。
func gunzipBody(tb testing.TB, body []byte) []byte {
	tb.Helper()
	zr, err := gzip.NewReader(bytes.NewReader(body))
	if err != nil {
		tb.Fatalf("不是合法的 gzip 响应: %v", err)
	}
	defer zr.Close()
	out, err := io.ReadAll(zr)
	if err != nil {
		tb.Fatalf("解压失败: %v", err)
	}
	return out
}

// 大响应在客户端支持时必须压缩,且解压后与未压缩版本完全一致(第四轮审查 GO-P-16)。
func TestWriteJSONGzipCompressesLargeBody(t *testing.T) {
	type row struct {
		Path string `json:"path"`
		Size int64  `json:"size"`
	}
	payload := make([]row, 400)
	for i := range payload {
		payload[i] = row{Path: "/lib1/some/directory/file-" + string(rune('a'+i%26)) + ".bin", Size: int64(i)}
	}

	req := httptest.NewRequest(http.MethodGet, "/api/list", nil)
	req.Header.Set("Accept-Encoding", "gzip")
	rec := httptest.NewRecorder()
	writeJSONGzip(rec, req, 200, payload)

	if rec.Code != 200 {
		t.Fatalf("状态码 = %d", rec.Code)
	}
	if got := rec.Header().Get("Content-Encoding"); got != "gzip" {
		t.Fatalf("Content-Encoding = %q, want gzip", got)
	}
	if !bytes.Contains([]byte(rec.Header().Get("Vary")), []byte("Accept-Encoding")) {
		t.Fatalf("缺少 Vary: Accept-Encoding, got %q", rec.Header().Get("Vary"))
	}
	raw := gunzipBody(t, rec.Body.Bytes())

	// 与 writeJSON 的字节输出对比(包含结尾换行)。
	ref := httptest.NewRecorder()
	writeJSON(ref, 200, payload)
	if !bytes.Equal(raw, ref.Body.Bytes()) {
		plain, _ := json.Marshal(payload)
		t.Logf("压缩后 %d 字节,解压 %d 字节,原始 %d 字节", rec.Body.Len(), len(raw), len(plain)+1)
		t.Fatalf("解压内容与 writeJSON 输出不一致")
	}
	if rec.Body.Len() >= len(raw) {
		t.Fatalf("压缩后 %d 字节,未小于原始 %d 字节", rec.Body.Len(), len(raw))
	}
}

// 小响应不压缩:压缩后可能更大,且多一次 CPU。
func TestWriteJSONGzipSkipsSmallBody(t *testing.T) {
	req := httptest.NewRequest(http.MethodGet, "/api/x", nil)
	req.Header.Set("Accept-Encoding", "gzip")
	rec := httptest.NewRecorder()
	writeJSONGzip(rec, req, 200, map[string]int{"ok": 1})
	if got := rec.Header().Get("Content-Encoding"); got != "" {
		t.Fatalf("小响应不应压缩, Content-Encoding=%q", got)
	}
}

// 客户端不支持 gzip(或明确 q=0)时返回明文。
func TestWriteJSONGzipRespectsAcceptEncoding(t *testing.T) {
	payload := make([]string, 400)
	for i := range payload {
		payload[i] = "条目内容用于撑大响应体"
	}
	for _, ae := range []string{"", "identity", "gzip;q=0"} {
		req := httptest.NewRequest(http.MethodGet, "/api/list", nil)
		if ae != "" {
			req.Header.Set("Accept-Encoding", ae)
		}
		rec := httptest.NewRecorder()
		writeJSONGzip(rec, req, 200, payload)
		if got := rec.Header().Get("Content-Encoding"); got != "" {
			t.Fatalf("Accept-Encoding=%q 时不应压缩, got %q", ae, got)
		}
	}
}

// 基准:1000 条目录项的响应体,压缩前后字节数与耗时。
func BenchmarkWriteJSONGzip(b *testing.B) {
	type ent struct {
		Name    string `json:"name"`
		Path    string `json:"path"`
		Size    int64  `json:"size"`
		ModTime int64  `json:"modTime"`
		IsDir   bool   `json:"isDir"`
		Kind    string `json:"kind"`
	}
	payload := make([]ent, 1000)
	for i := range payload {
		payload[i] = ent{
			Name: "sample-video-file-0001.mp4", Path: "/lib1/media/2024/sample-video-file-0001.mp4",
			Size: int64(1024 * 1024 * (i + 1)), ModTime: 1700000000 + int64(i), Kind: "video",
		}
	}
	b.Run("plain", func(b *testing.B) {
		req := httptest.NewRequest(http.MethodGet, "/api/list", nil)
		b.ReportAllocs()
		size := 0
		for i := 0; i < b.N; i++ {
			rec := httptest.NewRecorder()
			writeJSONGzip(rec, req, 200, payload)
			size = rec.Body.Len()
		}
		b.ReportMetric(float64(size), "respB")
	})
	b.Run("gzip", func(b *testing.B) {
		req := httptest.NewRequest(http.MethodGet, "/api/list", nil)
		req.Header.Set("Accept-Encoding", "gzip")
		b.ReportAllocs()
		size := 0
		for i := 0; i < b.N; i++ {
			rec := httptest.NewRecorder()
			writeJSONGzip(rec, req, 200, payload)
			size = rec.Body.Len()
		}
		b.ReportMetric(float64(size), "respB")
	})
}
