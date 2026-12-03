package main

import (
	"bytes"
	"crypto/sha1"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ---- ffmpeg discovery ----

var (
	ffmpegOnce sync.Once
	ffmpegPath string
)

// findFFmpeg locates ffmpeg (PATH first, then common Windows install spots).
func findFFmpeg() string {
	ffmpegOnce.Do(func() {
		if p, err := exec.LookPath("ffmpeg"); err == nil {
			ffmpegPath = p
			return
		}
		candidates := []string{
			filepath.Join(os.Getenv("LOCALAPPDATA"), "Programs", "ffmpeg", "bin", "ffmpeg.exe"),
			`C:\ffmpeg\bin\ffmpeg.exe`,
			`C:\Program Files\ffmpeg\bin\ffmpeg.exe`,
		}
		for _, c := range candidates {
			if st, err := os.Stat(c); err == nil && !st.IsDir() {
				ffmpegPath = c
				return
			}
		}
	})
	return ffmpegPath
}

// ext lists
func isVideoExt(ext string) bool {
	switch ext {
	case "mp4", "mkv", "mov", "avi", "wmv", "flv", "webm", "m4v", "ts", "m2ts", "rmvb", "rm", "mpg", "mpeg", "vob", "3gp", "ogv", "asf":
		return true
	}
	return false
}

func isImageExt(ext string) bool {
	switch ext {
	case "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "avif", "tiff":
		return true
	}
	return false
}

// nativePlayable reports whether the container/codec can be served as-is
// to browsers/ExoPlayer without transcoding.
func nativePlayable(ext string) bool {
	switch ext {
	case "mp4", "m4v", "webm", "mov", "mkv", "ts", "m2ts", "3gp":
		return true
	}
	return false
}

func fileExt(name string) string {
	i := strings.LastIndex(name, ".")
	if i < 0 {
		return ""
	}
	return strings.ToLower(name[i+1:])
}

// ---- 缩略图 ----

// handleThumb generates/caches a JPEG thumbnail for an image or video.
// GET /api/thumb?vpath=/lib1/a.mp4&w=320
func (s *Server) handleThumb(w http.ResponseWriter, r *http.Request) {
	vp := r.URL.Query().Get("vpath")
	_, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(abs) {
		writeErr(w, 403, "请通过「隐私保险箱」访问")
		return
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	s.serveThumbAbs(w, r, abs, thumbWidth(r))
}

// thumbWidth parses ?w= (default 320, clamped 64..1280).
func thumbWidth(r *http.Request) int {
	width := 320
	if v := r.URL.Query().Get("w"); v != "" {
		if n, err := strconv.Atoi(v); err == nil {
			if n < 64 {
				n = 64
			}
			if n > 1280 {
				n = 1280
			}
			width = n
		}
	}
	return width
}

// serveThumbAbs generates/caches a JPEG thumbnail for an absolute image or
// video path; shared by /api/thumb and /api/trash/thumb.
func (s *Server) serveThumbAbs(w http.ResponseWriter, r *http.Request, abs string, width int) {
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	ext := fileExt(abs)
	if !isImageExt(ext) && !isVideoExt(ext) {
		writeErr(w, 415, "不支持的类型")
		return
	}
	thumbDir := s.thumbCacheDir(abs)
	if err := os.MkdirAll(thumbDir, 0o755); err != nil {
		writeErr(w, 500, "创建缓存目录失败")
		return
	}
	out := filepath.Join(thumbDir, fmt.Sprintf("%d_%d.jpg", width, info.ModTime().UnixNano()))

	if _, err := os.Stat(out); err != nil {
		// 只有缓存缺失时才需要 ffmpeg:已生成的缩略图不该因为 ffmpeg 被卸载而 503。
		ff := findFFmpeg()
		if ff == "" {
			writeErr(w, 503, "未安装 ffmpeg,无法生成缩略图")
			return
		}
		// 缓存缺失时才进入调度器:同一输出文件并发只生成一次、全局并发受限,
		// 失败结果缓存 5 分钟,避免反复拉起 ffmpeg。
		genErr := generateThumbOnce(out, func() error {
			return generateThumbFile(ff, abs, out, ext, width, info.ModTime().UnixNano())
		})
		if genErr != nil {
			// 缩略图是"尽力而为"的附件:文件损坏 / 编码不支持 / ffmpeg 解码失败都属常态,
			// 返回 404 让前端回落到类型图标,避免每次浏览都在控制台刷 500。
			writeErr(w, 404, "无法生成缩略图")
			return
		}
	}

	f, err := os.Open(out)
	if err != nil {
		writeErr(w, 500, "读取缩略图失败")
		return
	}
	defer f.Close()
	// 缓存头由 serveThumbFile 统一补齐:ETag 与 Last-Modified 都取自**源文件**的
	// size+mtime(缩略图文件名本身就带这两者),源文件被替换后条件请求必然拿到新图。
	serveThumbFile(w, r, filepath.Base(out), thumbETag(abs, info.Size(), info.ModTime().UnixNano(), width), info.ModTime(), f)
}

// thumbCacheControl 是缩略图响应的缓存策略:内容只由「源文件 + 宽度」决定,
// 可以放心长时间缓存;private 避免共享代理把它发给别的客户端。源文件变化时
// ETag 随之变化,浏览器下一次条件请求就会拿到 200 新图,无需降级为短缓存。
const thumbCacheControl = "private, max-age=604800" // 7 天

// thumbETag 由源文件身份(size+mtime)与缩略图宽度派生稳定 ETag:
// 同一文件重复请求取值不变(否则永远命中不了 304),文件被改写/替换后必然变化。
// 把路径也算进摘要里,避免不同目录下的同名同大小文件在浏览器缓存里互相顶替。
func thumbETag(abs string, size, modNano int64, width int) string {
	sum := sha1.Sum([]byte(fmt.Sprintf("%s|%d|%d|%d", strings.ToLower(filepath.Clean(abs)), size, modNano, width)))
	return `"` + hex.EncodeToString(sum[:16]) + `"`
}

// serveThumbFile 统一输出缩略图:补齐缓存语义后再交给 http.ServeContent,
// 由标准库处理 Last-Modified / If-Modified-Since / If-None-Match(304,无正文)
// 以及 Range / HEAD,避免自己手写条件请求判断。
func serveThumbFile(w http.ResponseWriter, r *http.Request, name, etag string, modTime time.Time, f io.ReadSeeker) {
	h := w.Header()
	h.Set("Content-Type", "image/jpeg")
	h.Set("Cache-Control", thumbCacheControl)
	h.Set("ETag", etag)
	// 鉴权既接受 X-Token 头也接受 ?token= 查询串(见 withToken);
	// 声明 Vary 让缓存按令牌区分,同一 URL 的响应不会被别的令牌复用。
	h.Set("Vary", "X-Token")
	http.ServeContent(w, r, name, modTime, f)
}

// generateThumbFile 调用 ffmpeg 生成一张缩略图并原子替换到 out。
// 生成失败时清理半成品临时文件,返回可直接展示给用户的错误文案。
func generateThumbFile(ff, abs, out, ext string, width int, modNano int64) error {
	tmp := out + "." + strconv.FormatInt(modNano, 36) + ".tmp.jpg"
	args := []string{"-v", "error", "-nostdin"}
	if isVideoExt(ext) {
		args = append(args, "-ss", "00:00:02")
	}
	args = append(args,
		"-i", abs,
		"-frames:v", "1",
		"-vf", fmt.Sprintf("scale=%d:-2", width),
		"-q:v", "4",
		"-f", "image2",
		"-y", tmp,
	)
	cmd := exec.Command(ff, args...)
	cmd.SysProcAttr = hiddenProcAttr()
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	if runErr := cmd.Run(); runErr != nil {
		// 视频首帧在 2s 处可能取不到(短片),退回 0s 再试一次
		if isVideoExt(ext) {
			args2 := []string{"-v", "error", "-nostdin", "-i", abs,
				"-frames:v", "1", "-vf", fmt.Sprintf("scale=%d:-2", width),
				"-q:v", "4", "-f", "image2", "-y", tmp}
			cmd2 := exec.Command(ff, args2...)
			cmd2.SysProcAttr = hiddenProcAttr()
			var stderr2 bytes.Buffer
			cmd2.Stderr = &stderr2
			if err2 := cmd2.Run(); err2 != nil {
				_ = os.Remove(tmp)
				msg := strings.TrimSpace(stderr.String())
				if m := strings.TrimSpace(stderr2.String()); m != "" {
					msg = m
				}
				return errors.New("生成缩略图失败: " + msg)
			}
		} else {
			_ = os.Remove(tmp)
			return errors.New("生成缩略图失败: " + strings.TrimSpace(stderr.String()))
		}
	}
	if st, err := os.Stat(tmp); err != nil || st.Size() == 0 {
		_ = os.Remove(tmp)
		return errors.New("缩略图生成失败")
	}
	if err := os.Rename(tmp, out); err != nil {
		_ = os.Remove(tmp)
		return errors.New("缩略图生成失败")
	}
	return nil
}

// thumbCacheDir 按源文件路径哈希分目录,便于删除/移动文件时整目录清理,
// 也避免几十万缩略图平铺在一个目录里。
func (s *Server) thumbCacheDir(abs string) string {
	sum := sha1.Sum([]byte(strings.ToLower(filepath.Clean(abs))))
	return filepath.Join(s.cfg.DataDir, "thumbs", hex.EncodeToString(sum[:]))
}

// purgeThumbFor 删除某个源文件对应的缩略图缓存。
func (s *Server) purgeThumbFor(abs string) {
	_ = os.RemoveAll(s.thumbCacheDir(abs))
}

// purgeThumbForTree 删除目录树下所有文件对应的缩略图缓存(移入保险箱前调用)。
func (s *Server) purgeThumbForTree(root string) {
	_ = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return nil
		}
		s.purgeThumbFor(p)
		return nil
	})
}

// cleanThumbCache 清理旧版平铺缩略图与 30 天未访问的缓存目录。
// 旧版会把保险箱明文缩略图写在 thumbs/ 根目录,升级后必须清掉。
func (s *Server) cleanThumbCache() (legacy, stale int) {
	root := filepath.Join(s.cfg.DataDir, "thumbs")
	ents, err := os.ReadDir(root)
	if err != nil {
		return 0, 0
	}
	cutoff := time.Now().Add(-30 * 24 * time.Hour)
	for _, e := range ents {
		if !e.IsDir() {
			if strings.HasSuffix(strings.ToLower(e.Name()), ".jpg") {
				if os.Remove(filepath.Join(root, e.Name())) == nil {
					legacy++
				}
			}
			continue
		}
		info, ierr := e.Info()
		if ierr != nil {
			continue
		}
		if info.ModTime().Before(cutoff) {
			if os.RemoveAll(filepath.Join(root, e.Name())) == nil {
				stale++
			}
		}
	}
	return legacy, stale
}

// ---- 转码流 ----

// handleStream serves a video: native formats are proxied to handleRaw
// (full Range/206 support), others are transcoded on the fly to fragmented MP4
// via ffmpeg. Optional ?t=SECONDS seeks to a start offset (transcode only).
// GET /api/stream?vpath=/lib1/old.avi&t=0
func (s *Server) handleStream(w http.ResponseWriter, r *http.Request) {
	vp := r.URL.Query().Get("vpath")
	_, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(abs) {
		writeErr(w, 403, "请通过「隐私保险箱」访问")
		return
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	ext := fileExt(abs)
	force := r.URL.Query().Get("force") == "1"
	if !force && nativePlayable(ext) {
		s.handleRaw(w, r)
		return
	}
	s.streamVideo(w, r, abs, info, r.URL.Query().Get("t"))
}

type flushWriter struct {
	w io.Writer
	f http.Flusher
}

func (fw *flushWriter) Write(p []byte) (int, error) {
	n, err := fw.w.Write(p)
	if fw.f != nil {
		fw.f.Flush()
	}
	return n, err
}
