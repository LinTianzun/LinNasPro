package main

import (
	"archive/zip"
	"bytes"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// zipEntryOrder 返回 zip 条目的原始顺序(不排序),用来校验并行预读没有
// 打乱写出顺序 —— zip.Writer 必须按收集顺序逐条写入。
func zipEntryOrder(t *testing.T, data []byte) []string {
	t.Helper()
	zr, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
	if err != nil {
		t.Fatalf("读取 zip 失败: %v", err)
	}
	names := make([]string, 0, len(zr.File))
	for _, f := range zr.File {
		names = append(names, f.Name)
	}
	return names
}

// TestHandleZipPrefetchContentAndOrder 覆盖并行预读:条目数远超预读窗口,
// 每个文件内容各不相同,用来抓「预读串台 / 写出顺序错乱 / 丢条目」这类
// 并发 bug —— 这些问题在只有 3 个文件的旧用例里根本碰不到窗口边界。
func TestHandleZipPrefetchContentAndOrder(t *testing.T) {
	s, libDir := newZipTestServer(t)

	// 40 个文件 ≫ zipPrefetchWindow(4),worker 会反复取下标、反复归还令牌。
	const n = 40
	for i := 0; i < n; i++ {
		p := filepath.Join(libDir, "sub", fmt.Sprintf("f%02d.txt", i))
		if err := os.WriteFile(p, []byte(fmt.Sprintf("content-%02d", i)), 0o644); err != nil {
			t.Fatalf("写入测试文件失败: %v", err)
		}
	}

	rec := doZip(t, s, []string{"/lib1/sub"}, "")
	if rec.Code != 200 {
		t.Fatalf("状态码 %d: %s", rec.Code, rec.Body.String())
	}
	data := rec.Body.Bytes()

	// 写出顺序必须与收集顺序一致(预读只允许提前读,不允许提前写)。
	var gotFiles []string
	for _, name := range zipEntryOrder(t, data) {
		if strings.HasPrefix(name, "sub/f") && strings.HasSuffix(name, ".txt") {
			gotFiles = append(gotFiles, name)
		}
	}
	if len(gotFiles) != n {
		t.Fatalf("文件条目数 = %d,期望 %d(全部: %v)", len(gotFiles), n, zipEntryOrder(t, data))
	}
	for i := 0; i < n; i++ {
		want := fmt.Sprintf("sub/f%02d.txt", i)
		if gotFiles[i] != want {
			t.Fatalf("第 %d 个条目 = %q,期望 %q(写出顺序被预读打乱?)", i, gotFiles[i], want)
		}
	}

	// 每个条目的内容必须与自己对应,不能串台。
	for i := 0; i < n; i++ {
		name := fmt.Sprintf("sub/f%02d.txt", i)
		wantContent := fmt.Sprintf("content-%02d", i)
		if got := readZipEntry(t, data, name); got != wantContent {
			t.Errorf("%s 内容 = %q,期望 %q", name, got, wantContent)
		}
	}
}

// TestHandleZipLargeFileSkipsPrefetch 覆盖超过预读上限的文件:worker 不预读、
// 由消费方流式读取,内容仍必须完整。刻意再带一个小文件,确保走的是多条目
// (预读)路径而不是单条目捷径。
func TestHandleZipLargeFileSkipsPrefetch(t *testing.T) {
	s, libDir := newZipTestServer(t)

	// 比单文件预读上限多 1KiB,确保命中「跳过预读」分支。
	size := zipPrefetchMaxFile + 1024
	big := filepath.Join(libDir, "big.txt")
	if err := os.WriteFile(big, bytes.Repeat([]byte("A"), size), 0o644); err != nil {
		t.Fatalf("写入大文件失败: %v", err)
	}
	small := filepath.Join(libDir, "small.txt")
	if err := os.WriteFile(small, []byte("small"), 0o644); err != nil {
		t.Fatalf("写入小文件失败: %v", err)
	}

	rec := doZip(t, s, []string{"/lib1/big.txt", "/lib1/small.txt"}, "")
	if rec.Code != 200 {
		t.Fatalf("状态码 %d: %s", rec.Code, rec.Body.String())
	}
	data := rec.Body.Bytes()

	zr, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
	if err != nil {
		t.Fatalf("读取 zip 失败: %v", err)
	}
	if len(zr.File) != 2 {
		t.Fatalf("条目数 = %d,期望 2", len(zr.File))
	}
	for _, f := range zr.File {
		if f.Name != "big.txt" {
			continue
		}
		rc, err := f.Open()
		if err != nil {
			t.Fatalf("打开 big.txt 条目失败: %v", err)
		}
		// 只读开头确认内容,避免把 8MiB 整块读进测试内存。
		head := make([]byte, 8)
		if _, err := io.ReadFull(rc, head); err != nil {
			rc.Close()
			t.Fatalf("读取 big.txt 条目失败: %v", err)
		}
		rc.Close()
		if string(head) != "AAAAAAAA" {
			t.Errorf("big.txt 开头 = %q,期望 AAAAAAAA", head)
		}
	}
	if got := readZipEntry(t, data, "small.txt"); got != "small" {
		t.Errorf("small.txt 内容 = %q", got)
	}
}

// TestHandleZipPrefetchKeepsStoreMethod 确认预读分支没有丢掉压缩策略:
// 已压缩格式仍用 Store,其余仍用 Deflate。
func TestHandleZipPrefetchKeepsStoreMethod(t *testing.T) {
	s, libDir := newZipTestServer(t)

	// 造足够多的条目,确保全部经过预读 worker。
	for i := 0; i < 6; i++ {
		if err := os.WriteFile(filepath.Join(libDir, "sub", fmt.Sprintf("m%d.mp4", i)), []byte("v"), 0o644); err != nil {
			t.Fatalf("写入 mp4 失败: %v", err)
		}
		if err := os.WriteFile(filepath.Join(libDir, "sub", fmt.Sprintf("t%d.txt", i)), []byte("v"), 0o644); err != nil {
			t.Fatalf("写入 txt 失败: %v", err)
		}
	}

	rec := doZip(t, s, []string{"/lib1/sub"}, "")
	if rec.Code != 200 {
		t.Fatalf("状态码 %d: %s", rec.Code, rec.Body.String())
	}
	data := rec.Body.Bytes()

	zr, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
	if err != nil {
		t.Fatalf("读取 zip 失败: %v", err)
	}
	checked := 0
	for _, f := range zr.File {
		if strings.HasSuffix(f.Name, "/") {
			continue
		}
		want := zip.Store
		if !zipStoreExt(strings.ToLower(filepath.Ext(f.Name))) {
			want = zip.Deflate
		}
		if f.Method != want {
			t.Errorf("%s 压缩方式 = %d,期望 %d", f.Name, f.Method, want)
		}
		checked++
	}
	if checked < 12 {
		t.Errorf("实际校验条目 = %d,期望至少 12", checked)
	}
}
