package main

import (
	"bytes"
	"crypto/sha1"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"math"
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
	_, abs, status, msg := s.resolveReadable(vp)
	if status != 0 {
		writeErr(w, status, msg)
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

// ---- seek 画面预览(R20:进度条悬停预览) ----

const (
	// frameDefaultWidth 是悬停预览默认宽度;方案约定 160~240 之间。
	frameDefaultWidth = 200
	frameMinWidth     = 64
	frameMaxWidth     = 640
	// frameMaxSeek 限制 seek 时间点(24h),避免异常参数制造海量缓存文件。
	frameMaxSeek = 24 * 3600.0
)

// frameFFmpeg 是 findFFmpeg 的可注入替身:单测覆盖「无 ffmpeg → 503」分支时
// 不能依赖真实可执行文件,故留一个 seam。生产始终走 findFFmpeg。
var frameFFmpeg = findFFmpeg

// parseFrameSeek 解析 ?t= 秒数:缺省 0;负数夹到 0;NaN/Inf 视为非法参数。
func parseFrameSeek(raw string) (float64, bool) {
	if raw == "" {
		return 0, true
	}
	v, err := strconv.ParseFloat(raw, 64)
	if err != nil || math.IsNaN(v) || math.IsInf(v, 0) {
		return 0, false
	}
	if v < 0 {
		v = 0
	}
	if v > frameMaxSeek {
		v = frameMaxSeek
	}
	return v, true
}

// parseFrameWidth 解析 ?w= 宽度:非法值回退默认;越界夹到 [64,640]。
func parseFrameWidth(raw string) int {
	if raw == "" {
		return frameDefaultWidth
	}
	n, err := strconv.Atoi(raw)
	if err != nil {
		return frameDefaultWidth
	}
	if n < frameMinWidth {
		return frameMinWidth
	}
	if n > frameMaxWidth {
		return frameMaxWidth
	}
	return n
}

// handleVideoFrame 生成视频在指定时间点的 JPEG 画面,供播放器进度条悬停预览。
// GET /api/video/frame?vpath=/lib1/a.mp4&t=12.5&w=200
// 路径校验走 Config.Resolve(与 /api/thumb 完全一致,不绕过虚拟路径边界),
// 仅视频可用;无 ffmpeg → 503、非视频 → 415、路径非法/不存在 → 400/404、
// 解码失败 → 404(让前端静默回退为「仅时间文字」,不刷 500)。
func (s *Server) handleVideoFrame(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	seek, ok := parseFrameSeek(q.Get("t"))
	if !ok {
		writeErr(w, 400, "t 参数非法")
		return
	}
	width := parseFrameWidth(q.Get("w"))
	vp := q.Get("vpath")
	_, abs, status, msg := s.resolveReadable(vp)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	if !isVideoExt(fileExt(abs)) {
		writeErr(w, 415, "仅支持视频画面预览")
		return
	}
	s.serveVideoFrame(w, r, abs, width, seek, info)
}

// serveVideoFrame 复用缩略图的磁盘缓存目录与调度器:缓存键含时间点,
// 不同 t 互不覆盖;生成失败走 generateThumbOnce 的 5 分钟短缓存,
// 成功后落盘并由 serveThumbFile 给出 7 天长缓存 + ETag/304 协商。
func (s *Server) serveVideoFrame(w http.ResponseWriter, r *http.Request, abs string, width int, seek float64, info os.FileInfo) {
	name := frameCacheName(seek, width, info.ModTime().UnixNano())
	out := filepath.Join(s.thumbCacheDir(abs), name)
	if _, err := os.Stat(out); err != nil {
		ff := frameFFmpeg()
		if ff == "" {
			writeErr(w, 503, "未安装 ffmpeg,无法生成预览画面")
			return
		}
		genErr := generateThumbOnce(out, func() error {
			return generateSeekFrame(ff, abs, out, width, seek, info.ModTime().UnixNano())
		})
		if genErr != nil {
			// 视频末尾 seek 常取不到帧,属常态:404 让前端静默降级,不刷 500。
			writeErr(w, 404, "无法生成预览画面")
			return
		}
	}
	f, err := os.Open(out)
	if err != nil {
		writeErr(w, 500, "读取预览画面失败")
		return
	}
	defer f.Close()
	etag := frameETag(abs, info.Size(), info.ModTime().UnixNano(), width, seek)
	serveThumbFile(w, r, name, etag, info.ModTime(), f)
}

// frameCacheName 以毫秒表示时间点,保证同一秒内的不同 t 也各自独立缓存;
// 同时带上宽度与源文件 mtime,源文件被替换后旧缓存自然失效。
func frameCacheName(seek float64, width int, modNano int64) string {
	ms := int64(math.Round(seek * 1000))
	return fmt.Sprintf("frame_%d_%d_%d.jpg", ms, width, modNano)
}

// frameETag 在 thumbETag 的「源文件身份 + 宽度」基础上再算入时间点,
// 使浏览器缓存按 t 区分,不会把 t=10 的画面复用到 t=20。
func frameETag(abs string, size, modNano int64, width int, seek float64) string {
	ms := int64(math.Round(seek * 1000))
	sum := sha1.Sum([]byte(fmt.Sprintf("%s|%d|%d|%d|%d|frame", strings.ToLower(filepath.Clean(abs)), size, modNano, width, ms)))
	return `"` + hex.EncodeToString(sum[:16]) + `"`
}

// generateSeekFrame 用 ffmpeg 在指定时间点抽一帧 JPEG。
// -ss 放在 -i 前做快速 seek;时间点字符串与缓存键同源(毫秒折算),
// 避免「缓存按 t=12.5、命令却按 t=12.5001」的细微不一致。
func generateSeekFrame(ff, abs, out string, width int, seek float64, modNano int64) error {
	tmp := out + "." + strconv.FormatInt(modNano, 36) + ".tmp.jpg"
	t := strconv.FormatFloat(float64(int64(math.Round(seek*1000)))/1000, 'f', 3, 64)
	args := []string{
		"-v", "error", "-nostdin",
		"-ss", t,
		"-i", abs,
		"-frames:v", "1",
		"-vf", fmt.Sprintf("scale=%d:-2", width),
		"-q:v", "4",
		"-f", "image2",
		"-y", tmp,
	}
	cmd := exec.Command(ff, args...)
	cmd.SysProcAttr = hiddenProcAttr()
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		_ = os.Remove(tmp)
		return errors.New("生成预览画面失败: " + strings.TrimSpace(stderr.String()))
	}
	if st, err := os.Stat(tmp); err != nil || st.Size() == 0 {
		_ = os.Remove(tmp)
		return errors.New("预览画面生成失败")
	}
	if err := os.Rename(tmp, out); err != nil {
		_ = os.Remove(tmp)
		return errors.New("预览画面生成失败")
	}
	return nil
}

// streamSource 解析 /api/stream 的播放源:
//   - 保险箱转码桥临时源(/api/temp?sid=...)按归属/过期校验;
//   - 普通虚拟路径走 resolveReadable 的保险箱/排除目录/回收站守卫。
//
// 单独抽出来是为了锁死「普通路径 abs 必须真正落到外层」这一契约:
// 2.0.15 曾在 else 块里用 `:=` 重新声明 abs,遮蔽了外层变量 → ffmpeg 收到空输入,
// 所有需要转码的普通视频都返回 200 空流,客户端报「播放失败」。
// 返回 status==0 表示通过;非 0 时调用方直接 writeErr。
func (s *Server) streamSource(r *http.Request, vp string) (abs string, info os.FileInfo, status int, msg string) {
	if ent, ok := transcodeTemps.tempStreamSource(vp, transcodeTempOwner(r)); ok {
		st, serr := os.Stat(ent.path)
		if serr != nil || st.IsDir() || st.Size() != ent.size {
			return "", nil, http.StatusNotFound, "临时地址无效或已过期"
		}
		return ent.path, st, 0, ""
	}
	if isTempVPath(vp) {
		return "", nil, http.StatusNotFound, "临时地址无效或已过期"
	}
	_, abs, status, msg = s.resolveReadable(vp)
	if status != 0 {
		return "", nil, status, msg
	}
	st, serr := os.Stat(abs)
	if serr != nil || st.IsDir() {
		return "", nil, http.StatusNotFound, "文件不存在"
	}
	return abs, st, 0, ""
}

// ---- 转码流 ----

// handleStream serves a video: native formats are proxied to handleRaw
// (full Range/206 support), others are transcoded on the fly to fragmented MP4
// via ffmpeg. Optional ?t=SECONDS seeks to a start offset (transcode only).
// GET /api/stream?vpath=/lib1/old.avi&t=0
func (s *Server) handleStream(w http.ResponseWriter, r *http.Request) {
	// 播放/转码期间:(1) 打标记,让下载限速与并发闸门放行这条流;
	// (2) 计入播放计数,「播放时自动降速」据此把上传/下载压到设定值的 30%。
	r = r.WithContext(withSkipThrottle(r.Context()))
	s.playGauge.inc()
	defer s.playGauge.dec()

	vp := r.URL.Query().Get("vpath")
	// 外置工具票据（E03）：/api/stream?vpath=...&ttok=... 的 vpath 取自票据绑定，
	// 只在 @activate 时经 cfg.Resolve 校验过。票据过期或条目 revision 变化
	// （tools.json 被改）即失效；路径准入四道守卫下面照常执行。
	if tok := r.URL.Query().Get("ttok"); tok != "" {
		tv, ok := s.toolVPathFromTicket(tok)
		if !ok {
			writeErr(w, http.StatusForbidden, "工具票据无效或已过期")
			return
		}
		if q := r.URL.Query().Get("vpath"); q != "" && q != tv {
			writeErr(w, http.StatusForbidden, "工具票据与路径不匹配")
			return
		}
		vp = tv
	}
	// 保险箱视频转码桥:vpath=/api/temp?sid=<token> 是 /api/vault/temp 导出的临时源,
	// 不走 cfg.Resolve,只对导出者本人、未过期的条目放行(见 vault_temp.go)。
	// 之前这里直接 resolveReadable → 400「存储库不存在」,导致保险箱转码兜底整条链路失效。
	abs, info, status, msg := s.streamSource(r, vp)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	ext := fileExt(abs)
	force := r.URL.Query().Get("force") == "1"
	// 临时源的文件名是 <sid>.media,没有可识别的扩展名:一律走转码流水线(临时区本身
	// 就是为「原生字节播不了」准备的),即使客户端没带 force=1。
	if isTempVPath(vp) {
		force = true
	}
	qp, perr := s.resolveStreamProfile(r)
	if perr != nil {
		writeProfileErr(w, perr)
		return
	}
	needsQuality := profileNeedsQualityPipeline(qp)
	if qp != nil {
		w.Header().Set("X-Quality-Profile", qp.ID)
	}
	if !needsQuality {
		if !force && nativePlayable(ext) {
			s.handleRaw(w, r)
			return
		}
		s.streamVideo(w, r, abs, info, r.URL.Query().Get("t"))
		return
	}
	if qp != nil && qp.ID != "original" {
		cl, ok := normalizeClient(r.URL.Query().Get("client"))
		if !ok {
			cl = "pc"
		}
		s.appendQualityUsage(qualityUsageEntry{
			Time: time.Now().Unix(), User: currentUserName(r), IP: clientIP(r),
			Profile: qp.ID, Client: cl, Kind: "stream", Result: "ok",
		})
	}
	// 画质档位：原生格式也按档位缩放/滤镜，强制走转码流水线。
	s.streamVideo(w, r, abs, info, r.URL.Query().Get("t"), qp)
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
