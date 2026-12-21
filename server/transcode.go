package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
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
	// sourceProbeCache 缓存 ffprobe 的汇总结果(像素格式/有无音视频/字幕编码),
	// 键含路径/大小/修改时间,避免同一文件的多次 seek 转码重复跑 ffprobe。
	sourceProbeCache sync.Map
	// streamFFmpeg 是 streamVideo 查找 ffmpeg 的入口,单测可替换为假 ffmpeg 记录参数。
	streamFFmpeg = findFFmpeg
)

// sourceProbe 是对源文件的一次 ffprobe 汇总结果。
type sourceProbe struct {
	// Probed 表示 ffprobe 是否成功跑过;false 时下面各项都不可信,调用方需回退。
	Probed bool
	// PixFmt 是「真实视频轨」的像素格式(attached_pic 封面不计入)。
	PixFmt string
	// HasVideo / HasAudio 表示是否存在真实视频轨 / 音频轨。
	HasVideo bool
	HasAudio bool
	// SubCodecs 按字幕轨出现顺序给出编码名;下标即 -map 0:s:<i> 的 i。
	SubCodecs []string
}

// probeSourceStreams 用 ffprobe 一次读出「真实视频轨像素格式 + 有无音视频 + 各字幕轨编码」。
//
// 关键点:视频轨要排除 attached_pic 封面(mkv/epub 常见),否则 ffprobe 的
// -select_streams v:0 会把封面当成真视频(它排在流表前面),像素格式与编码选择全错。
func probeSourceStreams(abs string) sourceProbe {
	key := abs
	if info, err := os.Stat(abs); err == nil {
		key = fmt.Sprintf("%s|%d|%d", abs, info.ModTime().UnixNano(), info.Size())
	}
	if v, ok := sourceProbeCache.Load(key); ok {
		return v.(sourceProbe)
	}
	p := sourceProbe{}
	if fp := findFFprobe(); fp != "" {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		cmd := exec.CommandContext(ctx, fp,
			"-v", "error",
			"-show_entries", "stream=codec_type,codec_name,pix_fmt:stream_disposition=attached_pic",
			"-of", "json", abs)
		cmd.SysProcAttr = hiddenProcAttr()
		out, err := cmd.Output()
		cancel()
		if err == nil {
			var probed struct {
				Streams []struct {
					CodecType  string `json:"codec_type"`
					CodecName  string `json:"codec_name"`
					PixFmt     string `json:"pix_fmt"`
					Disposition struct {
						AttachedPic int `json:"attached_pic"`
					} `json:"disposition"`
				} `json:"streams"`
			}
			if json.Unmarshal(out, &probed) == nil {
				p.Probed = true
				for _, st := range probed.Streams {
					switch st.CodecType {
					case "video":
						if st.Disposition.AttachedPic == 1 {
							continue // 封面图,不是真视频轨
						}
						if !p.HasVideo {
							p.HasVideo = true
							p.PixFmt = st.PixFmt
						}
					case "audio":
						p.HasAudio = true
					case "subtitle":
						p.SubCodecs = append(p.SubCodecs, st.CodecName)
					}
				}
			}
		}
	}
	sourceProbeCache.Store(key, p)
	return p
}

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
	p := probeSourceStreams(abs)
	if !p.Probed || p.PixFmt == "" {
		return true
	}
	allowed := hardwareFriendlyPixelFormat(p.PixFmt)
	if !allowed {
		log.Printf("源视频像素格式 %s 不适合硬件编码,改用 libx264: %s", p.PixFmt, filepath.Base(abs))
	}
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

// encoderProbeArgs 拼出编码器可用性探测的完整参数。
//
// 关键:必须带 `-pix_fmt yuv420p`(与实际转码流一致)。testsrc 默认是 rgb24,
// AMD AMF 等硬件编码器直接吃 rgb24 会在 Init() 阶段报错(错误码 5),探测因此
// 永远失败、退回 libx264 软件编码 —— 1080p→1440p 的 2K 增强转码在 6 核 CPU 上
// 跟不上实时,表现为「局域网也慢、卡顿」。探测参数与真实转码对齐才能测出真实能力。
func encoderProbeArgs(args []string) []string {
	probeArgs := []string{
		"-v", "error", "-nostdin",
		// 720p / 25fps:128x72 这类过小或 1fps 的测试源会被 AMF 以 Init error 5 拒绝,
		// 探测必须用硬件编码器真正支持的分辨率与帧率。
		"-f", "lavfi", "-i", "testsrc=size=1280x720:rate=25:duration=1",
		"-frames:v", "5",
	}
	probeArgs = append(probeArgs, args...)
	probeArgs = append(probeArgs, "-pix_fmt", "yuv420p", "-f", "null", "-")
	return probeArgs
}

// encoderWorks 用 1 秒测试图案实际编码一次,避免「encoders 列表里有、运行时却失败」。
func encoderWorks(ff string, args []string) bool {
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, ff, encoderProbeArgs(args)...)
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

// activePlaybackStreams 记录正在运行的播放转码进程数;保险箱后台导出在拷贝每块数据前
// 会看它一眼并主动让路(见 writePlainFileCtx),保证「正在看的视频」优先于「后台导出」。
var activePlaybackStreams int64

func playbackTranscodeActive() bool { return atomic.LoadInt64(&activePlaybackStreams) > 0 }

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
	// 命中缓存时刷新 mtime:trimTranscodeCache 按 mtime 做 LRU,常看的旧文件不该先被淘汰。
	now := time.Now()
	_ = os.Chtimes(final, now, now)
	w.Header().Set("Content-Type", "video/mp4")
	w.Header().Set("Cache-Control", "public, max-age=86400")
	w.Header().Set("Accept-Ranges", "bytes")
	w.Header().Set("X-Transcode-Cache", "hit")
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

// textSubtitleCodec 判断字幕轨能否转成 mp4 的 mov_text 文本字幕。
// 位图字幕(PGS/DVD/DVB 等)是画面而非文本,mov_text 编不了,
// 老实现用 -map 0:s? 全量映射,遇到位图字幕会直接让整条转码失败。
func textSubtitleCodec(codec string) bool {
	switch strings.ToLower(strings.TrimSpace(codec)) {
	case "subrip", "srt", "ass", "ssa", "webvtt", "mov_text", "text",
		"microdvd", "sami", "realtext", "subviewer", "subviewer1", "stl", "ttml":
		return true
	}
	return false
}

// transcodeMapArgs 按源探测结果拼出 ffmpeg 的 -map / -c:s 参数。
//
// 关键:视频轨必须用大写 V 选择器(排除 attached_pic 封面)。mkv/epub 的封面
// 通常排在流表最前面,-map 0:v:0 会把封面当主视频,产出「只有字幕没有画面」的
// mp4 —— 客户端表现为完全黑屏/播不了,而 ffmpeg 退出码仍是 0。
func transcodeMapArgs(p sourceProbe) []string {
	args := []string{
		// 真实视频轨(排除封面);没有视频时用 ? 允许跳过。
		"-map", "0:V:0?",
		// 音频轨全带:Android 播放器支持切多音轨(国语/原声),
		// 丢掉多音轨等于砍功能。? 保证无音轨时不报错。
		"-map", "0:a?",
	}
	for i, codec := range p.SubCodecs {
		if !textSubtitleCodec(codec) {
			continue
		}
		// 下标是字幕轨在源文件里的序号(与 ffprobe 的 s 顺序一致),
		// 跳过位图字幕后仍用原始序号,避免错位。
		args = append(args, "-map", fmt.Sprintf("0:s:%d", i))
	}
	// 内嵌软字幕(mkv 等)随转码一起带进 mp4:下载/外部播放器(VLC 等)能直接显示。
	// `?` 表示无源可跳(无字幕轨的视频不报错);mov_text 是 mp4 的标准字幕编码。
	// 浏览器页内播放仍走 /api/subtitle 的 WebVTT 轨(Chrome 不渲染 mp4 内嵌字幕)。
	args = append(args, "-c:s", "mov_text")
	return args
}

// transcodeOutputHasVideo 校验转码产物确实含视频轨。
// 老实现可能产出「只有字幕没有画面」的 mp4,一旦落盘缓存,之后每次秒开都播不了,
// 所以缓存前必须确认产物里有真视频。
func transcodeOutputHasVideo(path string) bool {
	fp := findFFprobe()
	if fp == "" {
		return true // 没有 ffprobe 就无法校验,别把缓存挡掉
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, fp,
		"-v", "error", "-select_streams", "v:0",
		"-show_entries", "stream=codec_type",
		"-of", "csv=p=0", path)
	cmd.SysProcAttr = hiddenProcAttr()
	out, err := cmd.Output()
	if err != nil {
		return false
	}
	return strings.TrimSpace(string(out)) == "video"
}

// probeFFprobe 是 findFFprobe 的可注入替身:完好性判定单测用它模拟
// 「ffprobe 对损坏产物报错/缺失」。生产始终走 findFFprobe。
var probeFFprobe = findFFprobe

// transcodeOutputIntact 校验转码产物是否「结构完整且时长完整」。
//
// 背景:ffmpeg 6.1 的 libaom-av1 解码器在「输入 seek + 带字幕轨」场景下会大量
// get_buffer() 分配失败并以非零码退出(实测 exit=-12/127),但只要 demux 能推进
// 到窗口末尾,产物本身帧数齐全、完整可解码 —— 这种文件不应被丢掉,否则同一
// seek 点每次播放都要重新转码。而真被中断(客户端断开/磁盘满)的产物 ffprobe
// 会报 Invalid NAL unit size / partial file 且退出码非零。
//
// 判定:结构上要有视频轨(ffprobe -count_packets 能干净退出),且当请求了
// expectSec 时长时,产物时长不得明显短于它(留 0.6s 容差,吸收容器包装误差)。
// expectSec <= 0 时只查结构;源无时长信息时同样只查结构。
func transcodeOutputIntact(path string, expectSec float64) bool {
	fp := probeFFprobe()
	if fp == "" {
		return true // 没有 ffprobe 就无法校验,别把缓存挡掉
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, fp,
		"-v", "error",
		"-select_streams", "v:0",
		"-count_packets",
		"-show_entries", "stream=codec_type,nb_read_packets:format=duration",
		"-of", "json", path)
	cmd.SysProcAttr = hiddenProcAttr()
	out, err := cmd.Output()
	if err != nil {
		// ffprobe 非零退出 = 产物有解码层面的损坏(截断/坏包),不能进缓存。
		return false
	}
	var probed struct {
		Streams []struct {
			CodecType     string `json:"codec_type"`
			NbReadPackets string `json:"nb_read_packets"`
		} `json:"streams"`
		Format struct {
			Duration string `json:"duration"`
		} `json:"format"`
	}
	if json.Unmarshal(out, &probed) != nil {
		return false
	}
	hasVideo := false
	packets := 0
	for _, st := range probed.Streams {
		if st.CodecType == "video" {
			hasVideo = true
			if n, err := strconv.Atoi(strings.TrimSpace(st.NbReadPackets)); err == nil {
				packets = n
			}
		}
	}
	if !hasVideo || packets <= 0 {
		return false
	}
	if expectSec > 0 {
		dur, err := strconv.ParseFloat(strings.TrimSpace(probed.Format.Duration), 64)
		if err != nil || dur < expectSec-0.6 {
			return false
		}
	}
	return true
}

// transcodeSourceDuration 用 ffprobe 读取源视频时长(秒);失败返回 0,
// 调用方按「源无时长信息」降级为只查结构。
func transcodeSourceDuration(abs string) float64 {
	fp := probeFFprobe()
	if fp == "" {
		return 0
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, fp,
		"-v", "error",
		"-show_entries", "format=duration",
		"-of", "csv=p=0", abs)
	cmd.SysProcAttr = hiddenProcAttr()
	out, err := cmd.Output()
	if err != nil {
		return 0
	}
	dur, err := strconv.ParseFloat(strings.TrimSpace(string(out)), 64)
	if err != nil || dur < 0 {
		return 0
	}
	return dur
}

// streamVideo transcodes a video with ffmpeg while streaming it to the client.
// The output is also written to a disk cache so that repeat playback can be
// served with full Range/seek support (http.ServeContent) instead of
// re-transcoding. Seek requests (?t=) are cached under a t-specific key, so
// dragging back to the same time point is instant on the second visit.
func (s *Server) streamVideo(w http.ResponseWriter, r *http.Request, abs string, info os.FileInfo, t string, profiles ...*QualityProfile) {
	ff := streamFFmpeg()
	if ff == "" {
		writeErr(w, 503, "未安装 ffmpeg,无法转码该格式")
		return
	}
	var profile *QualityProfile
	if len(profiles) > 0 {
		profile = profiles[0]
	}
	cacheAllowed := true
	var final, part string
	var pf *os.File
	var cacheKey string
	// partOpened 标记本请求是否已经拿过 .part 写权限;只在成为单飞生产者后才打开,
	// 避免等待者提前 O_EXCL 占坑导致后续无人能写缓存,也顺手清掉上次崩溃残留的 .part。
	partOpened := false
	if cacheAllowed {
		// v4:在 v3 基础上把画质档位参数签名（profileSig）并入 key，
		// 档位变化生成独立缓存；v3 旧缓存随 LRU 自然淘汰。
		cacheKey = buildCacheKeyV4(abs, info.ModTime().UnixNano(), info.Size(), t, profile)
		dir := filepath.Join(s.cfg.DataDir, "transcode")
		if err := os.MkdirAll(dir, 0o755); err == nil {
			final = filepath.Join(dir, cacheKey+".mp4")
			if s.serveTranscodeCache(w, r, final) {
				return
			}
			part = final + ".part"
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
	if part != "" {
		if f, err := os.OpenFile(part, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o644); err == nil {
			pf = f
			partOpened = true
		} else {
			log.Printf("打开转码缓存临时文件失败 %s: %v", part, err)
		}
	}

	cleanup := func() {
		if pf != nil {
			_ = pf.Close()
			pf = nil
		}
		if part != "" && partOpened {
			_ = os.Remove(part)
			partOpened = false
		}
	}

	// 转码没有窗口参数(-t),产物时长 ≈ 源时长 − seek 起点;
	// expectSec 用于异常退出后判断产物是否「转到了窗口末尾」。
	seekSec := 0.0
	if t != "" && t != "0" {
		if v, ok := parseFrameSeek(t); ok {
			seekSec = v
		}
	}
	expectSec := 0.0
	if seekSec > 0 {
		if srcDur := transcodeSourceDuration(abs); srcDur > seekSec {
			expectSec = srcDur - seekSec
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
	// 画质档位：清晰度缩放 + 基础滤镜（-vf）+ 视频码率；音频码率随之调整。
	videoArgs, audioBps := qualityTranscodeArgs(profile)
	args = append(args, videoArgs...)
	// 统一输出 8-bit 4:2:0(yuv420p):源若是 10-bit(AV1/HEVC 常见 yuv420p10le),
	// libx264 会照搬 High 10 profile,大量 Android 设备与浏览器解不了;
	// 显式指定 pix_fmt 才能让输出退回通用的 Baseline/Main 8-bit。
	args = append(args, "-pix_fmt", "yuv420p")
	args = append(args,
		"-c:a", "aac", "-b:a", audioBps, "-ac", "2",
	)
	// 显式指定要映射的流:视频用大写 V 排除封面,音频全带(支持切音轨),
	// 字幕按源编码挑能转 mov_text 的(见 transcodeMapArgs)。
	args = append(args, transcodeMapArgs(probeSourceStreams(abs))...)
	args = append(args,
		// 章节/元数据对播放没用,省掉可避免个别容器因元数据不兼容而失败。
		"-map_chapters", "-1", "-map_metadata", "-1",
		// 每 2 秒强制一个关键帧 + 每个包立刻刷出:起播首帧和拖动 seek 都不必等长 GOP,
		// 也避免 stdout 缓冲把已经编好的分片憋在管道里造成「明明局域网却半天不播」。
		"-force_key_frames", "expr:gte(t,n_forced*2)",
		"-flush_packets", "1",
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
		cleanup()
		writeErr(w, 500, "启动转码失败: "+err.Error())
		return
	}
	defer releaseIOSlot()
	atomic.AddInt64(&activePlaybackStreams, 1)
	defer atomic.AddInt64(&activePlaybackStreams, -1)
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
	waitErr := cmd.Wait()
	if copyErr == nil && pf != nil {
		_ = pf.Close()
		pf = nil
		// 落盘前确认产物「结构 + 时长」完整:老实现会产出「只有字幕没有画面」
		// 的 mp4,而 libaom-av1 在输入 seek + 字幕场景下会非零码退出但产物完好
		// (见 transcodeOutputIntact)。前者靠 ffprobe 失败挡掉,后者照常入缓存,
		// 否则同一 seek 点每次播放都要重转。
		if waitErr != nil {
			if transcodeOutputIntact(part, expectSec) {
				log.Printf("转码进程非零退出但产物完整,仍写入缓存 %s: %v %s", abs, waitErr, strings.TrimSpace(stderr.String()))
				if err := os.Rename(part, final); err == nil && s.cfg.TranscodeCacheMB > 0 {
					go s.trimTranscodeCache(s.cfg.TranscodeCacheMB)
				} else if err != nil {
					_ = os.Remove(part)
				}
			} else {
				log.Printf("转码进程异常退出且产物不完整,不写入缓存 %s: %v %s", abs, waitErr, strings.TrimSpace(stderr.String()))
				_ = os.Remove(part)
			}
		} else if !transcodeOutputHasVideo(part) {
			log.Printf("转码产物无视频轨,不写入缓存: %s %s", abs, strings.TrimSpace(stderr.String()))
			_ = os.Remove(part)
		} else if err := os.Rename(part, final); err != nil {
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
