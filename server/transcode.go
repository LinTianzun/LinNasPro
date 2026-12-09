package main

import (
	"bytes"
	"context"
	"crypto/sha1"
	"encoding/hex"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// videoEncoder 描述一套可直接拼进 ffmpeg 命令的视频编码参数。
type videoEncoder struct {
	name string
	args []string
}

var (
	encoderOnce   sync.Once
	encoderPicked videoEncoder
	// pixFmtCache 缓存「源文件是否适合硬件编码」,键含路径/大小/修改时间,
	// 避免同一文件的多次 seek 转码重复跑 ffprobe。
	pixFmtCache sync.Map
)

func softwareVideoEncoder() videoEncoder {
	return videoEncoder{
		name: "libx264",
		args: []string{"-c:v", "libx264", "-preset", "veryfast", "-tune", "zerolatency"},
	}
}

// hardwareFriendlyPixelFormat 只放行常见 8-bit 4:2:0 像素格式;
// 10/12-bit 与 4:2:2/4:4:4 在多数消费级硬件编码器上不可用。
func hardwareFriendlyPixelFormat(pixFmt string) bool {
	switch strings.ToLower(strings.TrimSpace(pixFmt)) {
	case "yuv420p", "yuvj420p", "nv12", "nv21":
		return true
	}
	return false
}

// sourceAllowsHardwareEncoder 用 ffprobe 读取源视频像素格式;探测失败时放行,
// 保持与没有该检查时一致的行为。
func sourceAllowsHardwareEncoder(abs string) bool {
	info, err := os.Stat(abs)
	key := abs
	if err == nil {
		key = fmt.Sprintf("%s|%d|%d", abs, info.ModTime().UnixNano(), info.Size())
	}
	if v, ok := pixFmtCache.Load(key); ok {
		return v.(bool)
	}
	allowed := true
	if fp := findFFprobe(); fp != "" {
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		cmd := exec.CommandContext(ctx, fp,
			"-v", "error", "-select_streams", "v:0",
			"-show_entries", "stream=pix_fmt",
			"-of", "default=nw=1:nk=1", abs,
		)
		cmd.SysProcAttr = hiddenProcAttr()
		out, perr := cmd.Output()
		cancel()
		if perr == nil {
			if pf := strings.TrimSpace(string(out)); pf != "" {
				allowed = hardwareFriendlyPixelFormat(pf)
				if !allowed {
					log.Printf("源视频像素格式 %s 不适合硬件编码,改用 libx264: %s", pf, filepath.Base(abs))
				}
			}
		}
	}
	pixFmtCache.Store(key, allowed)
	return allowed
}

// pickVideoEncoder 探测可用的硬件编码器(优先 NVENC → QSV → AMF),
// 都不可用时回退 libx264。探测结果在进程内缓存,避免每次转码重复试错。
// LINNAS_TRANSCODE_ENCODER=libx264 可强制关闭硬件编码。
func pickVideoEncoder(ff string) videoEncoder {
	encoderOnce.Do(func() {
		software := softwareVideoEncoder()
		candidates := []videoEncoder{
			{
				name: "h264_nvenc",
				args: []string{"-c:v", "h264_nvenc", "-preset", "p4", "-tune", "ll", "-rc", "vbr", "-cq", "23", "-b:v", "0"},
			},
			{
				name: "h264_qsv",
				args: []string{"-c:v", "h264_qsv", "-preset", "veryfast", "-global_quality", "23"},
			},
			{
				name: "h264_amf",
				args: []string{"-c:v", "h264_amf", "-quality", "speed", "-rc", "cqp", "-qp_i", "22", "-qp_p", "24"},
			},
		}
		forced := strings.TrimSpace(os.Getenv("LINNAS_TRANSCODE_ENCODER"))
		if forced != "" && forced != "libx264" && forced != "software" {
			for _, c := range candidates {
				if c.name == forced {
					encoderPicked = c
					log.Printf("视频转码编码器(手动指定): %s", c.name)
					return
				}
			}
		}
		encoderPicked = software
		if forced != "" {
			log.Printf("视频转码编码器(手动指定): %s", software.name)
			return
		}
		for _, c := range candidates {
			if encoderWorks(ff, c.args) {
				encoderPicked = c
				break
			}
		}
		if encoderPicked.name == "libx264" {
			log.Printf("硬件编码器不可用,使用 libx264 软件编码")
		} else {
			log.Printf("视频转码编码器: %s", encoderPicked.name)
		}
	})
	return encoderPicked
}

// encoderWorks 用 1 秒测试图案实际编码一次,避免「encoders 列表里有、运行时却失败」。
func encoderWorks(ff string, args []string) bool {
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	probeArgs := []string{
		"-v", "error", "-nostdin",
		"-f", "lavfi", "-i", "testsrc=size=128x72:rate=1:duration=1",
		"-frames:v", "3",
	}
	probeArgs = append(probeArgs, args...)
	probeArgs = append(probeArgs, "-f", "null", "-")
	cmd := exec.CommandContext(ctx, ff, probeArgs...)
	cmd.SysProcAttr = hiddenProcAttr()
	return cmd.Run() == nil
}

// transcodeInflight 对同一转码 key 做单飞:多个设备同时首看同一视频时,
// 只有第一个真正跑 ffmpeg,其余等待其完成后直接复用落盘缓存(带完整 Range 支持)。
// 等待上限 transcodeWaitMax:超过则自行转码,避免长时间挂起。
var (
	transcodeMu       sync.Mutex
	transcodeInflight = map[string]*transcodeCall{}
)

type transcodeCall struct {
	done chan struct{}
}

// transcodeBufPool 复用 256KiB 读取缓冲:每请求新建大块缓冲带来 GC 压力,
// 池化后稳态零分配。
var transcodeBufPool = sync.Pool{New: func() any { return make([]byte, 256<<10) }}

var transcodeWaitMax = 30 * time.Second

// registerTranscode 登记一次进行中的转码;返回登记句柄,完成后 close。
func registerTranscode(key string) *transcodeCall {
	call := &transcodeCall{done: make(chan struct{})}
	transcodeMu.Lock()
	transcodeInflight[key] = call
	transcodeMu.Unlock()
	return call
}

// serveTranscodeCache 若缓存文件已存在则直接按 Range 服务,返回是否命中。
func (s *Server) serveTranscodeCache(w http.ResponseWriter, r *http.Request, final string) bool {
	f, err := os.Open(final)
	if err != nil {
		return false
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		return false
	}
	w.Header().Set("Content-Type", "video/mp4")
	w.Header().Set("Cache-Control", "public, max-age=86400")
	w.Header().Set("Accept-Ranges", "bytes")
	http.ServeContent(w, r, filepath.Base(final), st.ModTime(), f)
	return true
}

// acquireTranscodeOrCache 取同 key 转码执行权:已有进行中则等待其完成;
// 完成后缓存已落盘则直接服务(true),否则自行转码(false)。
// 等待上限 transcodeWaitMax,超时自行接管(登记覆盖,清理带身份校验,
// 避免生产者/接管者互相删掉对方的登记)。
func (s *Server) acquireTranscodeOrCache(w http.ResponseWriter, r *http.Request, key, final string) bool {
	for {
		transcodeMu.Lock()
		call, exists := transcodeInflight[key]
		transcodeMu.Unlock()
		if !exists {
			return false
		}
		select {
			case <-call.done:
				// 生产者结束:重查缓存文件,再决定自行转码
				if s.serveTranscodeCache(w, r, final) {
					return true
				}
				continue
			case <-time.After(transcodeWaitMax):
				// 超时自行接管:登记覆盖(清理带身份校验,避免生产者/接管者互删)。
				// 注意:此处已持有 transcodeMu,必须内联登记——再调 registerTranscode
				// 会重锁同一把不可重入锁,直接自死锁。
				transcodeInflight[key] = &transcodeCall{done: make(chan struct{})}
				return false
			}
	}
}

// streamVideo transcodes a video with ffmpeg while streaming it to the client.
// The output is also written to a disk cache so that repeat playback can be
// served with full Range/seek support (http.ServeContent) instead of
// re-transcoding. Seek requests (?t=) are cached under a t-specific key, so
// dragging back to the same time point is instant on the second visit.
func (s *Server) streamVideo(w http.ResponseWriter, r *http.Request, abs string, info os.FileInfo, t string) {
	ff := findFFmpeg()
	if ff == "" {
		writeErr(w, 503, "未安装 ffmpeg,无法转码该格式")
		return
	}
	cacheAllowed := true
	var final, part string
	var pf *os.File
	var cacheKey string
	if cacheAllowed {
		// v2:转码输出自本版起携带内嵌字幕轨(-map 0:s? -c:s mov_text),
		// 旧 v1 缓存(无字幕)不能沿用,升版让它们自然失效重新生成。
		keyRaw := fmt.Sprintf("%s|%d|%d|v2", strings.ToLower(abs), info.ModTime().UnixNano(), info.Size())
		if t != "" && t != "0" {
			keyRaw += "|t=" + t
		}
		sum := sha1.Sum([]byte(keyRaw))
		cacheKey = hex.EncodeToString(sum[:])
		dir := filepath.Join(s.cfg.DataDir, "transcode")
		if err := os.MkdirAll(dir, 0o755); err == nil {
			final = filepath.Join(dir, cacheKey+".mp4")
			if s.serveTranscodeCache(w, r, final) {
				return
			}
			part = final + ".part"
			if f, err := os.OpenFile(part, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o644); err == nil {
				pf = f
			}
		}
	}

	// 单飞:同 key 正在转码时等待复用其缓存,避免每设备各起一个 ffmpeg;
	// 缓存不存在时登记本次为生产者,清理只删自己的登记。
	var call *transcodeCall
	if cacheKey != "" {
		if s.serveTranscodeCache(w, r, final) {
			return
		}
		if s.acquireTranscodeOrCache(w, r, cacheKey, final) {
			return
		}
		call = &transcodeCall{done: make(chan struct{})}
		transcodeMu.Lock()
		transcodeInflight[cacheKey] = call
		transcodeMu.Unlock()
		defer func() {
			transcodeMu.Lock()
				if cur, ok := transcodeInflight[cacheKey]; ok && cur == call {
					delete(transcodeInflight, cacheKey)
				}
			transcodeMu.Unlock()
			close(call.done)
		}()
	}

	cleanup := func() {
		if pf != nil {
			_ = pf.Close()
			pf = nil
		}
	}

	args := []string{"-v", "error", "-nostdin"}
	if t != "" && t != "0" {
		args = append(args, "-ss", t)
	}
	args = append(args,
		"-i", abs,
	)
	enc := pickVideoEncoder(ff)
	if enc.name != "libx264" && !sourceAllowsHardwareEncoder(abs) {
		enc = softwareVideoEncoder()
	}
	args = append(args, enc.args...)
	args = append(args,
		"-c:a", "aac", "-b:a", "160k", "-ac", "2",
		// 内嵌软字幕(mkv 等)随转码一起带进 mp4:下载/外部播放器(VLC 等)能直接显示。
		// `?` 表示无源可跳(无字幕轨的视频不报错);mov_text 是 mp4 的字幕编码。
		// 浏览器页内播放仍走 /api/subtitle 的 WebVTT 轨(Chrome 不渲染 mp4 内嵌字幕)。
		"-map", "0:s?", "-c:s", "mov_text",
		"-movflags", "frag_keyframe+empty_moov+default_base_moof",
		"-f", "mp4",
		"pipe:1",
	)
	cmd := exec.Command(ff, args...)
	cmd.SysProcAttr = hiddenProcAttr()
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		if part != "" {
			cleanup()
			_ = os.Remove(part)
		}
		writeErr(w, 500, "启动转码失败: "+err.Error())
		return
	}
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	acquireIOSlot() // 转码读源 + 写分段 MP4 是磁盘密集操作,限住并行转码数
	if err := cmd.Start(); err != nil {
		releaseIOSlot()
		if part != "" {
			cleanup()
			_ = os.Remove(part)
		}
		writeErr(w, 500, "启动转码失败: "+err.Error())
		return
	}
	defer releaseIOSlot()
	stop := make(chan struct{})
	go func() {
		select {
		case <-r.Context().Done():
			if cmd.Process != nil {
				_ = cmd.Process.Kill()
			}
		case <-stop:
		}
	}()

	w.Header().Set("Content-Type", "video/mp4")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	flusher, _ := w.(http.Flusher)
	var dst io.Writer = w
	if pf != nil {
		dst = io.MultiWriter(w, pf)
	}
	fw := &flushWriter{w: dst, f: flusher}
	// 256 KiB 读取缓冲:比 io.Copy 默认 32 KiB 少 7/8 次读循环与 flush,
	// 又不改变 ffmpeg 已有数据的到达延迟。
	buf := transcodeBufPool.Get().([]byte)
	_, copyErr := io.CopyBuffer(fw, stdout, buf)
	transcodeBufPool.Put(buf)
	close(stop)
	_ = cmd.Wait()
	if copyErr == nil && pf != nil {
		_ = pf.Close()
		pf = nil
		if err := os.Rename(part, final); err != nil {
			_ = os.Remove(part)
		} else if mb := s.cfg.TranscodeCacheMB; mb > 0 {
			// 转码缓存写入成功后,异步按最久未用淘汰,避免缓存无限增长
			go s.trimTranscodeCache(mb)
		}
	} else if pf != nil {
		cleanup()
		_ = os.Remove(part)
	}
	if copyErr != nil {
		log.Printf("转码流出错 %s: %v %s", abs, copyErr, strings.TrimSpace(stderr.String()))
	}
}

// trimTranscodeCache 按最久未用(mtime)淘汰 DataDir/transcode 下的 .mp4,
// 使缓存总量不超过 maxMB。maxMB <= 0 表示不限制。返回删除数量与释放字节数。
func (s *Server) trimTranscodeCache(maxMB int) (removed int, freed int64) {
	if maxMB <= 0 {
		return 0, 0
	}
	dir := filepath.Join(s.cfg.DataDir, "transcode")
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0, 0
	}
	type fentry struct {
		path string
		size int64
		mod  time.Time
	}
	var files []fentry
	var total int64
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(strings.ToLower(e.Name()), ".mp4") {
			continue
		}
		info, ierr := e.Info()
		if ierr != nil {
			continue
		}
		files = append(files, fentry{filepath.Join(dir, e.Name()), info.Size(), info.ModTime()})
		total += info.Size()
	}
	limit := int64(maxMB) * 1024 * 1024
	if total <= limit {
		return 0, 0
	}
	sort.Slice(files, func(i, j int) bool { return files[i].mod.Before(files[j].mod) })
	for _, f := range files {
		if total <= limit {
			break
		}
		if err := os.Remove(f.path); err == nil {
			total -= f.size
			removed++
			freed += f.size
		}
	}
	if removed > 0 {
		log.Printf("转码缓存超限,淘汰 %d 个文件,释放 %.1f MB", removed, float64(freed)/(1024*1024))
	}
	return removed, freed
}
