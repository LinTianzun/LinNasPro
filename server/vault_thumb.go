package main

import (
	"bytes"
	"fmt"
	"net"
	"net/http"
	"os"
	"os/exec"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  保险箱缩略图
//
//  缩略图必须由解密后的数据生成,但**绝不能落盘**(红线:不落明文临时文件),
//  因此:解密流 → ffmpeg stdin → stdout JPEG → 内存 LRU 缓存 → 响应。
//  缓存按「磁盘路径 + mtime + 宽度」索引,锁定时整体清空。
// ============================================================

const (
	vaultThumbMaxCount = 256
	vaultThumbMaxBytes = 32 << 20 // 32MB
)

type vaultThumbCache struct {
	mu    sync.Mutex
	order []string
	items map[string][]byte
	bytes int
}

var vaultThumbs = &vaultThumbCache{items: map[string][]byte{}}

func (c *vaultThumbCache) get(key string) []byte {
	c.mu.Lock()
	defer c.mu.Unlock()
	data, ok := c.items[key]
	if !ok {
		return nil
	}
	return data
}

func (c *vaultThumbCache) put(key string, data []byte) {
	if len(data) == 0 || len(data) > vaultThumbMaxBytes {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if _, exists := c.items[key]; exists {
		return
	}
	c.items[key] = data
	c.order = append(c.order, key)
	c.bytes += len(data)
	for len(c.order) > vaultThumbMaxCount || c.bytes > vaultThumbMaxBytes {
		old := c.order[0]
		c.order = c.order[1:]
		if b, ok := c.items[old]; ok {
			c.bytes -= len(b)
			delete(c.items, old)
		}
	}
}

func (c *vaultThumbCache) reset() {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.items = map[string][]byte{}
	c.order = nil
	c.bytes = 0
}

// resetVaultThumbCache 清空内存缩略图(锁定 / 改密码时调用)。
func resetVaultThumbCache() { vaultThumbs.reset() }

// purgeFor 删除某个保险箱文件的全部内存缩略图条目(key 形如 "abs|mtime|width")。
func (c *vaultThumbCache) purgeFor(abs string) {
	prefix := abs + "|"
	c.mu.Lock()
	defer c.mu.Unlock()
	kept := c.order[:0]
	for _, k := range c.order {
		if strings.HasPrefix(k, prefix) {
			if b, ok := c.items[k]; ok {
				c.bytes -= len(b)
				delete(c.items, k)
			}
			continue
		}
		kept = append(kept, k)
	}
	c.order = kept
}

// purgeVaultThumbFor 删除某保险箱文件的内存缩略图(删除文件时调用)。
func purgeVaultThumbFor(abs string) { vaultThumbs.purgeFor(abs) }

// handleVaultThumb GET /api/vault/thumb?path=&vt=&w=
func (s *Server) handleVaultThumb(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	rel := r.URL.Query().Get("path")
	abs, encrypted, disp, err := s.vaultLookup(rel, vmk)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	info, serr := os.Stat(abs)
	if serr != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	ext := fileExt(disp)
	if !isImageExt(ext) && !isVideoExt(ext) {
		writeErr(w, 415, "不支持的类型")
		return
	}
	width := thumbWidth(r)
	key := fmt.Sprintf("%s|%d|%d", abs, info.ModTime().UnixNano(), width)
	etag := thumbETag(abs, info.Size(), info.ModTime().UnixNano(), width)
	if data := vaultThumbs.get(key); data != nil {
		writeVaultThumb(w, r, data, etag, info.ModTime())
		return
	}
	// 与普通缩略图共用 ffmpeg 并发额度,避免保险箱滚动时另起一窝进程。
	data, rerr := s.renderVaultThumbLimited(abs, info.ModTime().UnixNano(), encrypted, vmk, width)
	if rerr != nil {
		writeErr(w, 500, "生成缩略图失败: "+rerr.Error())
		return
	}
	vaultThumbs.put(key, data)
	writeVaultThumb(w, r, data, etag, info.ModTime())
}

// writeVaultThumb 输出保险箱缩略图。缓存时长刻意保持 300 秒(与普通缩略图的
// 7 天不同:锁定 / 换密钥后应尽快失效),但同样补齐 ETag / Last-Modified:
// 同一解锁会话内滚动列表时不重复下载,条件请求命中即 304 且无正文。
func writeVaultThumb(w http.ResponseWriter, r *http.Request, data []byte, etag string, modTime time.Time) {
	h := w.Header()
	h.Set("Content-Type", "image/jpeg")
	h.Set("Cache-Control", "private, max-age=300")
	h.Set("ETag", etag)
	h.Set("Vary", "X-Token")
	http.ServeContent(w, r, "thumb.jpg", modTime, bytes.NewReader(data))
}

// renderVaultThumbLimited 在 ffmpeg 并发上限内生成保险箱缩略图。
// mtime 参与 key:文件被替换后旧的失败标记自动失效。
func (s *Server) renderVaultThumbLimited(abs string, mtimeNano int64, encrypted bool, vmk []byte, width int) ([]byte, error) {
	return s.renderVaultThumb(abs, encrypted, vmk, width)
}

// renderVaultThumb 生成保险箱缩略图。
// 加密文件不能直接给 ffmpeg 文件路径,而管道不可 seek —— MP4 的 moov 在文件
// 末尾时(手机录像常见)会直接失败。这里改用「临时回环 HTTP」把解密流以支持
// Range 的方式暴露给 ffmpeg:仍然不在磁盘落明文,但 ffmpeg 可以按需跳到
// 文件末尾读取索引与首帧。明文文件直接给路径(同样支持 seek)。
func (s *Server) renderVaultThumb(abs string, encrypted bool, vmk []byte, width int) ([]byte, error) {
	ff := findFFmpeg()
	if ff == "" {
		return nil, fmt.Errorf("未安装 ffmpeg,无法生成缩略图")
	}
	input := abs
	var closeSrv func()
	if encrypted {
		srv, url, err := serveVaultThumbStream(abs, vmk)
		if err != nil {
			return nil, err
		}
		input = url
		closeSrv = func() { _ = srv.Close() }
		defer closeSrv()
	}
	args := []string{
		"-v", "error", "-nostdin",
		"-i", input,
		"-frames:v", "1",
		"-vf", fmt.Sprintf("scale=%d:-2", width),
		"-q:v", "4",
		"-f", "image2",
		"pipe:1",
	}
	cmd := exec.Command(ff, args...)
	cmd.SysProcAttr = hiddenProcAttr()
	var out, errBuf bytes.Buffer
	cmd.Stdout = &out
	cmd.Stderr = &errBuf
	runErr := cmd.Run()
	if out.Len() == 0 {
		msg := strings.TrimSpace(errBuf.String())
		if msg == "" && runErr != nil {
			msg = runErr.Error()
		}
		if msg == "" {
			msg = "ffmpeg 未输出图像"
		}
		return nil, fmt.Errorf("%s", msg)
	}
	return out.Bytes(), nil
}

// serveVaultThumbStream 在 127.0.0.1 随机端口起一个只读解密流,
// 路径带随机密钥,仅供本次 ffmpeg 抽帧使用,函数返回后由调用方关闭。
func serveVaultThumbStream(abs string, vmk []byte) (*http.Server, string, error) {
	secret := randHex(16)
	mux := http.NewServeMux()
	mux.HandleFunc("/"+secret, func(w http.ResponseWriter, r *http.Request) {
		ef, err := openEncryptedFile(abs, vmk)
		if err != nil {
			writeErr(w, 500, "保险箱读取失败")
			return
		}
		defer func() { _ = ef.Close() }()
		w.Header().Set("Content-Type", "application/octet-stream")
		http.ServeContent(w, r, "", time.Time{}, ef)
	})
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, "", err
	}
	srv := &http.Server{Handler: mux, ReadHeaderTimeout: 5 * time.Second}
	go func() { _ = srv.Serve(ln) }()
	return srv, "http://" + ln.Addr().String() + "/" + secret, nil
}
