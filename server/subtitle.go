package main

import (
	"bytes"
	"crypto/sha1"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
)

func isSubExt(ext string) bool {
	switch ext {
	case "srt", "vtt", "ass", "ssa", "sub":
		return true
	}
	return false
}

type subTrack struct {
	Label string `json:"label"`
	Lang  string `json:"lang,omitempty"`
	Name  string `json:"name"`
	URL   string `json:"url"`
}

// embeddedSubCache 缓存「某视频内嵌字幕轨」的探测结果,键含路径/大小/修改时间,
// 避免每次列字幕都跑一遍 ffprobe(与 pixFmtCache 同思路)。
var embeddedSubCache = struct {
	sync.Mutex
	m map[string][]subTrack
}{m: map[string][]subTrack{}}

// probeEmbeddedSubs 用 ffprobe 列出容器内嵌的软字幕轨(mkv/mp4/mov 等)。
// ffprobe 缺失或探测失败时返回 nil(调用方回退到「无内嵌字幕」)。
// 轨道序号 i 对应 ffmpeg 的 -map 0:s:i(按字幕流出现顺序编号)。
func probeEmbeddedSubs(vp, abs string) []subTrack {
	fp := findFFprobe()
	if fp == "" {
		return nil
	}
	cmd := exec.Command(fp, "-v", "error", "-select_streams", "s",
		"-show_entries", "stream=index:stream_tags=language,title",
		"-of", "json", abs)
	cmd.SysProcAttr = hiddenProcAttr()
	var out, errb bytes.Buffer
	cmd.Stdout = &out
	cmd.Stderr = &errb
	if err := cmd.Run(); err != nil {
		log.Printf("探测内嵌字幕失败: %v", strings.TrimSpace(errb.String()))
		return nil
	}
	var probed struct {
		Streams []struct {
			Index int    `json:"index"`
			Lang  string `json:"language"`
			Title string `json:"title"`
		} `json:"streams"`
	}
	if err := json.Unmarshal(out.Bytes(), &probed); err != nil || len(probed.Streams) == 0 {
		return nil
	}
	tracks := make([]subTrack, 0, len(probed.Streams))
	for i, st := range probed.Streams {
		label := st.Title
		if label == "" {
			label = st.Lang
		}
		if label == "" {
			label = fmt.Sprintf("字幕 %d", i+1)
		}
		tracks = append(tracks, subTrack{
			Label: label,
			Lang:  st.Lang,
			Name:  fmt.Sprintf("(内嵌) %s", label),
			URL:   "/api/subtitle/content?vpath=" + url.PathEscape(vp) + "&track=" + fmt.Sprint(i),
		})
	}
	return tracks
}

// handleSubtitleList returns the subtitle tracks found next to a video,
// plus embedded subtitle tracks inside the container (mkv/mp4/mov 等)。
// GET /api/subtitle?vpath=/lib1/movie.mkv
func (s *Server) handleSubtitleList(w http.ResponseWriter, r *http.Request) {
	vp := r.URL.Query().Get("vpath")
	_, abs, status, msg := s.resolveReadable(vp)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	stem := strings.TrimSuffix(filepath.Base(abs), filepath.Ext(abs))
	dir := filepath.Dir(abs)
	entries, err := os.ReadDir(dir)
	if err != nil {
		writeJSON(w, 200, []subTrack{})
		return
	}
	tracks := []subTrack{}
	prefix := vp
	if i := strings.LastIndex(vp, "/"); i >= 0 {
		prefix = vp[:i+1]
	}
	for _, e := range entries {
		if e.IsDir() {
			continue
		}
		name := e.Name()
		ext := fileExt(name)
		if !isSubExt(ext) {
			continue
		}
		nstem := strings.TrimSuffix(name, filepath.Ext(name))
		if nstem != stem && !strings.HasPrefix(nstem, stem+".") {
			continue
		}
		extra := strings.Trim(strings.TrimPrefix(nstem, stem), ".")
		label := "字幕"
		if extra != "" {
			label = extra
		}
		subvp := prefix + name
		tracks = append(tracks, subTrack{
			Label: label,
			Lang:  extra,
			Name:  name,
			URL:   "/api/subtitle/content?vpath=" + url.PathEscape(subvp),
		})
	}
	// 内嵌软字幕轨:探测结果按文件身份缓存;无 ffprobe / 无内嵌轨时为空。
	if info, serr := os.Stat(abs); serr == nil {
		key := fmt.Sprintf("%s|%d|%d", strings.ToLower(abs), info.Size(), info.ModTime().UnixNano())
		embeddedSubCache.Lock()
		cached, ok := embeddedSubCache.m[key]
		embeddedSubCache.Unlock()
		if !ok {
			cached = probeEmbeddedSubs(vp, abs)
			embeddedSubCache.Lock()
			embeddedSubCache.m[key] = cached
			embeddedSubCache.Unlock()
		}
		tracks = append(tracks, cached...)
	}
	writeJSON(w, 200, tracks)
}

func srtToVTT(s string) string {
	s = strings.TrimPrefix(s, "\ufeff")
	s = strings.ReplaceAll(s, "\r\n", "\n")
	s = strings.ReplaceAll(s, "\r", "\n")
	var b strings.Builder
	b.WriteString("WEBVTT\n\n")
	wroteAny := false
	for _, ln := range strings.Split(s, "\n") {
		t := strings.TrimSpace(ln)
		if t == "" || isAllDigits(t) { // skip blank lines and SRT cue index lines
			continue
		}
		if strings.Contains(ln, "-->") {
			if wroteAny {
				b.WriteString("\n") // blank line separates cues in WebVTT
			}
			ln = strings.ReplaceAll(ln, ",", ".")
		}
		b.WriteString(strings.TrimRight(ln, " \t"))
		b.WriteString("\n")
		wroteAny = true
	}
	return b.String()
}

func isAllDigits(s string) bool {
	if s == "" {
		return false
	}
	for _, c := range s {
		if c < '0' || c > '9' {
			return false
		}
	}
	return true
}

// subShiftFromQuery 读取字幕时间轴平移量(秒)：转码流带 ?t=<秒> 时播放器时间轴
// 从 0 开始，而字幕文件仍是整片绝对时间，需要把字幕整体向前平移对应秒数。
// 非法/负值/过大值按 0 处理。
func subShiftFromQuery(r *http.Request) float64 {
	q := r.URL.Query().Get("shift")
	if q == "" {
		return 0
	}
	v, err := strconv.ParseFloat(q, 64)
	if err != nil || v <= 0 || v != v || v > 86400 {
		return 0
	}
	return v
}

// parseVTTTime 解析 WebVTT 时间戳(HH:MM:SS.mmm 或 MM:SS.mmm)，返回秒。
func parseVTTTime(s string) (float64, bool) {
	s = strings.TrimSpace(strings.ReplaceAll(s, ",", "."))
	parts := strings.Split(s, ":")
	if len(parts) < 2 || len(parts) > 3 {
		return 0, false
	}
	var sec float64
	last, err := strconv.ParseFloat(parts[len(parts)-1], 64)
	if err != nil {
		return 0, false
	}
	sec = last
	if len(parts) == 3 {
		h, err1 := strconv.Atoi(parts[0])
		m, err2 := strconv.Atoi(parts[1])
		if err1 != nil || err2 != nil {
			return 0, false
		}
		return float64(h)*3600 + float64(m)*60 + sec, true
	}
	m, err := strconv.Atoi(parts[0])
	if err != nil {
		return 0, false
	}
	return float64(m)*60 + sec, true
}

func formatVTTTime(sec float64) string {
	if sec < 0 {
		sec = 0
	}
	ms := int64(sec*1000 + 0.5)
	h := ms / 3600000
	ms %= 3600000
	m := ms / 60000
	ms %= 60000
	s := ms / 1000
	ms %= 1000
	return fmt.Sprintf("%02d:%02d:%02d.%03d", h, m, s, ms)
}

// applyVTTShift 把 WebVTT 的所有 cue 时间整体减 shiftSec 秒，丢弃结束时间
// 已经落到 shiftSec 之前的 cue（转码从 t 秒开始，这些 cue 已在起点之前）。
func applyVTTShift(vtt string, shiftSec float64) string {
	if shiftSec <= 0 {
		return vtt
	}
	norm := strings.ReplaceAll(vtt, "\r\n", "\n")
	norm = strings.ReplaceAll(norm, "\r", "\n")
	blocks := strings.Split(norm, "\n\n")
	out := make([]string, 0, len(blocks))
	for i, block := range blocks {
		lines := strings.Split(block, "\n")
		tsIdx := -1
		for j, ln := range lines {
			if strings.Contains(ln, "-->") {
				tsIdx = j
				break
			}
		}
		if tsIdx < 0 {
			// 头部(WEBVTT 等)或无时间轴的块原样保留；全空块丢弃。
			if strings.TrimSpace(block) != "" || i == 0 {
				out = append(out, block)
			}
			continue
		}
		arrow := strings.Index(lines[tsIdx], "-->")
		left := strings.TrimSpace(lines[tsIdx][:arrow])
		right := strings.TrimSpace(lines[tsIdx][arrow+3:])
		fields := strings.Fields(right)
		if len(fields) == 0 {
			out = append(out, block)
			continue
		}
		start, ok1 := parseVTTTime(left)
		end, ok2 := parseVTTTime(fields[0])
		if !ok1 || !ok2 {
			out = append(out, block)
			continue
		}
		if end <= shiftSec {
			continue
		}
		settings := ""
		if len(fields) > 1 {
			settings = " " + strings.Join(fields[1:], " ")
		}
		start -= shiftSec
		end -= shiftSec
		if start < 0 {
			start = 0
		}
		lines[tsIdx] = formatVTTTime(start) + " --> " + formatVTTTime(end) + settings
		out = append(out, strings.Join(lines, "\n"))
	}
	res := strings.Join(out, "\n\n")
	if !strings.HasSuffix(res, "\n") {
		res += "\n"
	}
	return res
}

// handleSubtitleContent serves one subtitle track as WebVTT:
//   - 外部字幕文件(?vpath=xxx.srt):转换同目录文件(既有行为);
//   - 内嵌字幕轨(?vpath=xxx.mkv&track=0):ffmpeg 从容器里抽出该轨。
// 抽取结果按「文件身份 + 轨道序号」缓存到数据目录,重复播放不再跑 ffmpeg。
// GET /api/subtitle/content?vpath=/lib1/movie.mkv&track=0
func (s *Server) handleSubtitleContent(w http.ResponseWriter, r *http.Request) {
	vp := r.URL.Query().Get("vpath")
	shift := subShiftFromQuery(r)
	_, abs, status, msg := s.resolveReadable(vp)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	if track := r.URL.Query().Get("track"); track != "" {
		s.serveEmbeddedSub(w, r, vp, abs, track, shift)
		return
	}
	ext := fileExt(abs)
	if !isSubExt(ext) {
		writeErr(w, 415, "不是字幕文件")
		return
	}
	raw, err := os.ReadFile(abs)
	if err != nil {
		writeErr(w, 404, "字幕文件不存在")
		return
	}
	w.Header().Set("Content-Type", "text/vtt; charset=utf-8")
	w.Header().Set("Cache-Control", "public, max-age=3600")
	if ext == "vtt" {
		if !bytes.HasPrefix(raw, []byte("WEBVTT")) {
			raw = []byte("WEBVTT\n\n" + string(raw))
		}
		w.Write([]byte(applyVTTShift(string(raw), shift)))
		return
	}
	if ext == "srt" || ext == "sub" {
		w.Write([]byte(applyVTTShift(srtToVTT(string(raw)), shift)))
		return
	}
	// ass/ssa:ask ffmpeg to convert to WebVTT
	ff := findFFmpeg()
	if ff == "" {
		writeErr(w, 503, "未安装 ffmpeg,无法转换该字幕")
		return
	}
	cmd := exec.Command(ff, "-v", "error", "-nostdin", "-i", abs, "-f", "webvtt", "pipe:1")
	cmd.SysProcAttr = hiddenProcAttr()
	var out, errb bytes.Buffer
	cmd.Stdout = &out
	cmd.Stderr = &errb
	if err := cmd.Run(); err != nil {
		writeErr(w, 500, "字幕转换失败: "+strings.TrimSpace(errb.String()))
		return
	}
	w.Write([]byte(applyVTTShift(out.String(), shift)))
}

// serveEmbeddedSub 从容器视频里抽出第 idx 条内嵌字幕轨,转成 WebVTT 输出。
// 抽取走 srt 中转(与外部 ass 文件同一条转换链),结果缓存到
// 数据目录 subtitle-cache/,键含路径/大小/修改时间/轨道序号。
func (s *Server) serveEmbeddedSub(w http.ResponseWriter, r *http.Request, vp, abs, track string, shift float64) {
	idx := 0
	if _, err := fmt.Sscanf(track, "%d", &idx); err != nil || idx < 0 {
		writeErr(w, 400, "字幕轨序号无效")
		return
	}
	info, err := os.Stat(abs)
	if err != nil {
		writeErr(w, 404, "视频不存在")
		return
	}
	keyRaw := fmt.Sprintf("%s|%d|%d|s%d", strings.ToLower(vp), info.Size(), info.ModTime().UnixNano(), idx)
	sum := sha1.Sum([]byte(keyRaw))
	cacheKey := hex.EncodeToString(sum[:])
	dir := filepath.Join(s.cfg.DataDir, "subtitle-cache")
	final := filepath.Join(dir, cacheKey+".vtt")
	if cached, rerr := os.ReadFile(final); rerr == nil {
		w.Header().Set("Content-Type", "text/vtt; charset=utf-8")
		w.Header().Set("Cache-Control", "public, max-age=86400")
		w.Write([]byte(applyVTTShift(string(cached), shift)))
		return
	}
	ff := findFFmpeg()
	if ff == "" {
		writeErr(w, 503, "未安装 ffmpeg,无法抽取内嵌字幕")
		return
	}
	// -map 0:s:idx 只取第 idx 条字幕流;不重编码视频,抽取是纯流复制,很快。
	cmd := exec.Command(ff, "-v", "error", "-nostdin", "-i", abs,
		"-map", "0:s:"+fmt.Sprint(idx), "-c:s", "srt", "-f", "srt", "pipe:1")
	cmd.SysProcAttr = hiddenProcAttr()
	var out, errb bytes.Buffer
	cmd.Stdout = &out
	cmd.Stderr = &errb
	if err := cmd.Run(); err != nil || out.Len() == 0 {
		writeErr(w, 500, "抽取内嵌字幕失败: "+strings.TrimSpace(errb.String()))
		return
	}
	vtt := srtToVTT(out.String())
	if err := os.MkdirAll(dir, 0o755); err == nil {
		_ = os.WriteFile(final, []byte(vtt), 0o644)
	}
	w.Header().Set("Content-Type", "text/vtt; charset=utf-8")
	w.Header().Set("Cache-Control", "public, max-age=86400")
	w.Write([]byte(applyVTTShift(vtt, shift)))
}
