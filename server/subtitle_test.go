package main

import (
	"crypto/sha1"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// TestEmbeddedSubtitleFlow 覆盖 mkv 内嵌软字幕的完整链路:
// ffprobe 探测 → /api/subtitle 列出内嵌轨 → /api/subtitle/content 抽取为 WebVTT。
// 需要 ffmpeg/ffprobe(缺失时跳过,与 transcode_test 同策略)。
func TestEmbeddedSubtitleFlow(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过内嵌字幕用例")
	}
	dir := t.TempDir()
	subPath := filepath.Join(dir, "v.zh.srt")
	subBody := "1\n00:00:01,000 --> 00:00:02,000\n你好世界\n\n2\n00:00:03,000 --> 00:00:04,000\n第二句\n\n"
	if err := os.WriteFile(subPath, []byte(subBody), 0o600); err != nil {
		t.Fatalf("写测试字幕: %v", err)
	}
	videoPath := filepath.Join(dir, "v.mkv")
	// 2 秒纯色视频 + 内嵌一条 srt 字幕轨。
	cmd := exec.Command(ff,
		"-y", "-v", "error",
		"-f", "lavfi", "-i", "color=size=64x64:duration=2",
		"-i", subPath,
		"-map", "0:v:0", "-map", "1:s:0",
		"-c:v", "libx264", "-preset", "ultrafast",
		"-c:s", "srt",
		videoPath,
	)
	out, err := cmd.CombinedOutput()
	if err != nil {
		t.Fatalf("生成测试 mkv: %v: %s", err, out)
	}

	s := &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}

	// 列字幕:外部 srt 与内嵌轨都应出现。
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle?vpath=/lib1/v.mkv&embedded=1", nil)
	s.handleSubtitleList(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("列字幕返回 %d: %s", rec.Code, rec.Body.String())
	}
	var tracks []subTrack
	if err := json.Unmarshal(rec.Body.Bytes(), &tracks); err != nil {
		t.Fatalf("解析字幕列表: %v", err)
	}
	var embedded *subTrack
	for i := range tracks {
		if strings.Contains(tracks[i].URL, "track=") {
			embedded = &tracks[i]
		}
	}
	if embedded == nil {
		t.Fatalf("未列出内嵌字幕轨: %+v", tracks)
	}
	if !strings.HasPrefix(embedded.URL, "/api/subtitle/content?vpath=") {
		t.Fatalf("内嵌轨 URL 形态不对: %q", embedded.URL)
	}

	// 抽取内嵌轨:输出必须是 WebVTT 且内容来自内嵌字幕。
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.mkv&track=0", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("抽取返回 %d: %s", rec.Code, rec.Body.String())
	}
	body := rec.Body.String()
	if !strings.HasPrefix(body, "WEBVTT") {
		t.Fatalf("内嵌字幕未转成 WebVTT: %q", body)
	}
	if !strings.Contains(body, "你好世界") || !strings.Contains(body, "第二句") {
		t.Fatalf("WebVTT 内容缺失: %q", body)
	}
	if !strings.Contains(body, "-->") {
		t.Fatalf("WebVTT 缺少时间轴: %q", body)
	}

	// 非法轨道序号应 400,而不是 500/panic。
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.mkv&track=abc", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("非法序号应返回 400,实际 %d", rec.Code)
	}
}

// TestEmbeddedSubtitleAbsent 无内嵌字幕轨的视频不应凭空多出轨道
// (探测失败/无字幕流时回退到「只有外部文件」或空列表)。
func TestApplyVTTShift(t *testing.T) {
	vtt := "WEBVTT\n\n1\n00:00:10.000 --> 00:00:12.000\n第一句\n\n2\n00:00:15.000 --> 00:00:18.000 align:start\n第二句\n\n3\n00:00:18.000 --> 00:00:20.000\n第三句\n"
	got := applyVTTShift(vtt, 12)
	if !strings.HasPrefix(got, "WEBVTT") {
		t.Fatalf("平移后丢了 WEBVTT 头: %q", got)
	}
	if strings.Contains(got, "第一句") {
		t.Fatalf("结束时间在平移点之前的 cue 应丢弃: %q", got)
	}
	if !strings.Contains(got, "00:00:03.000 --> 00:00:06.000 align:start") {
		t.Fatalf("第二条 cue 时间未平移(含 cue settings): %q", got)
	}
	if !strings.Contains(got, "00:00:06.000 --> 00:00:08.000") {
		t.Fatalf("第三条 cue 时间未平移: %q", got)
	}
	if strings.Contains(got, "00:00:10.000") || strings.Contains(got, "00:00:15.000") {
		t.Fatalf("仍残留绝对时间戳: %q", got)
	}
	if applyVTTShift(vtt, 0) != vtt {
		t.Fatalf("shift<=0 应原样返回")
	}
	// 非法/负值参数按 0 处理
	for _, q := range []string{"", "abc", "-3", "NaN", "999999"} {
		req := httptest.NewRequest(http.MethodGet, "/api/x?shift="+q, nil)
		if got := subShiftFromQuery(req); got != 0 {
			t.Fatalf("shift=%q 应归零，实际 %v", q, got)
		}
	}
	req := httptest.NewRequest(http.MethodGet, "/api/x?shift=3.5", nil)
	if got := subShiftFromQuery(req); got != 3.5 {
		t.Fatalf("shift=3.5 解析失败: %v", got)
	}
}

func TestSubtitleShiftHandler(t *testing.T) {
	dir := t.TempDir()
	subPath := filepath.Join(dir, "v.zh.srt")
	subBody := "1\n00:00:01,000 --> 00:00:02,000\n第一句\n\n2\n00:00:05,000 --> 00:00:07,000\n第二句\n\n"
	if err := os.WriteFile(subPath, []byte(subBody), 0o600); err != nil {
		t.Fatalf("写测试字幕: %v", err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.zh.srt&shift=3", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("字幕平移返回 %d: %s", rec.Code, rec.Body.String())
	}
	body := rec.Body.String()
	if strings.Contains(body, "第一句") {
		t.Fatalf("平移点之前的 cue 应丢弃: %q", body)
	}
	if !strings.Contains(body, "00:00:02.000 --> 00:00:04.000") || !strings.Contains(body, "第二句") {
		t.Fatalf("字幕时间未按 shift 平移: %q", body)
	}
}

func TestEmbeddedSubtitleAbsent(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过内嵌字幕用例")
	}
	dir := t.TempDir()
	videoPath := filepath.Join(dir, "plain.mp4")
	cmd := exec.Command(ff,
		"-y", "-v", "error",
		"-f", "lavfi", "-i", "color=size=64x64:duration=1",
		"-c:v", "libx264", "-preset", "ultrafast",
		videoPath,
	)
	if out, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("生成测试 mp4: %v: %s", err, out)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle?vpath=/lib1/plain.mp4&embedded=1", nil)
	s.handleSubtitleList(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("列字幕返回 %d: %s", rec.Code, rec.Body.String())
	}
	var tracks []subTrack
	if err := json.Unmarshal(rec.Body.Bytes(), &tracks); err != nil {
		t.Fatalf("解析字幕列表: %v", err)
	}
	for _, tr := range tracks {
		if strings.Contains(tr.URL, "track=") {
			t.Fatalf("无内嵌字幕轨的视频不应列出内嵌轨: %+v", tracks)
		}
	}
}

func TestNormalizeVTTSameTimeBilingual(t *testing.T) {
	vtt := "WEBVTT\n\n" +
		"00:00:01.000 --> 00:00:03.000\n你好世界\n\n" +
		"00:00:01.000 --> 00:00:03.000\nHello World\n"
	want := "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\n你好世界\nHello World\n"
	if got := normalizeVTT(vtt); got != want {
		t.Fatalf("同起止双语 cue 应合并为多行一条:\n got=%q\nwant=%q", got, want)
	}
	// 带 cue id 的输入也应合并并去掉 id。
	withIDs := "WEBVTT\n\n1\n00:00:01.000 --> 00:00:03.000\n中文\n\n2\n00:00:01.000 --> 00:00:03.000\nEnglish\n"
	if got := normalizeVTT(withIDs); got != "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\n中文\nEnglish\n" {
		t.Fatalf("带 id 的同起止 cue 合并结果不对: %q", got)
	}
}

func TestNormalizeVTTPartialOverlapSplits(t *testing.T) {
	vtt := "WEBVTT\n\n" +
		"00:00:00.000 --> 00:00:02.000\nA\n\n" +
		"00:00:01.000 --> 00:00:03.000\nB\n"
	want := "WEBVTT\n\n" +
		"00:00:00.000 --> 00:00:01.000\nA\n\n" +
		"00:00:01.000 --> 00:00:02.000\nA\nB\n\n" +
		"00:00:02.000 --> 00:00:03.000\nB\n"
	if got := normalizeVTT(vtt); got != want {
		t.Fatalf("部分重叠应拆分为互不重叠的三段:\n got=%q\nwant=%q", got, want)
	}
}

func TestNormalizeVTTNestedContainment(t *testing.T) {
	vtt := "WEBVTT\n\n" +
		"00:00:00.000 --> 00:00:10.000\n外层\n\n" +
		"00:00:02.000 --> 00:00:04.000\n内层\n"
	want := "WEBVTT\n\n" +
		"00:00:00.000 --> 00:00:02.000\n外层\n\n" +
		"00:00:02.000 --> 00:00:04.000\n外层\n内层\n\n" +
		"00:00:04.000 --> 00:00:10.000\n外层\n"
	if got := normalizeVTT(vtt); got != want {
		t.Fatalf("嵌套包含应拆成三段且外层文本保留:\n got=%q\nwant=%q", got, want)
	}
}

func TestNormalizeVTTAdjacentUnchanged(t *testing.T) {
	vtt := "WEBVTT\n\n" +
		"00:00:00.000 --> 00:00:01.000\n第一句\n\n" +
		"00:00:01.000 --> 00:00:02.000\n第二句\n"
	if got := normalizeVTT(vtt); got != vtt {
		t.Fatalf("相邻不重叠的 cue 应保持不变:\n got=%q\nwant=%q", got, vtt)
	}
}

func TestNormalizeVTTEmptyAndDuplicateText(t *testing.T) {
	vtt := "WEBVTT\n\n" +
		"00:00:00.000 --> 00:00:02.000\n重复\n\n" +
		"00:00:00.000 --> 00:00:02.000\n重复\n\n" +
		"00:00:00.000 --> 00:00:02.000\n\n" +
		"00:00:01.000 --> 00:00:03.000\n\n" +
		"00:00:04.000 --> 00:00:06.000\nA\nA\n"
	want := "WEBVTT\n\n" +
		"00:00:00.000 --> 00:00:02.000\n重复\n\n" +
		"00:00:04.000 --> 00:00:06.000\nA\n"
	if got := normalizeVTT(vtt); got != want {
		t.Fatalf("重复文本应去重、空文本 cue 不应输出:\n got=%q\nwant=%q", got, want)
	}
}

func TestNormalizeVTTMillisecondPrecision(t *testing.T) {
	vtt := "WEBVTT\n\n" +
		"00:00:01.234 --> 00:00:02.500\nA\n\n" +
		"00:00:01.987 --> 00:00:03.001\nB\n"
	want := "WEBVTT\n\n" +
		"00:00:01.234 --> 00:00:01.987\nA\n\n" +
		"00:00:01.987 --> 00:00:02.500\nA\nB\n\n" +
		"00:00:02.500 --> 00:00:03.001\nB\n"
	if got := normalizeVTT(vtt); got != want {
		t.Fatalf("毫秒边界应精确拆分:\n got=%q\nwant=%q", got, want)
	}
	// MM:SS.mmm 简写与缺失 WEBVTT 头也应输出合法 VTT。
	short := "00:01.500 --> 00:02.500\nX\n"
	got := normalizeVTT(short)
	if want := "WEBVTT\n\n00:00:01.500 --> 00:00:02.500\nX\n"; got != want {
		t.Fatalf("缺失 WEBVTT 头应补齐: got=%q want=%q", got, want)
	}
	// BOM + CRLF。
	crlf := "\ufeffWEBVTT\r\n\r\n00:00:01.000 --> 00:00:02.000\r\nY\r\n"
	if want := "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nY\n"; normalizeVTT(crlf) != want {
		t.Fatalf("CRLF/BOM 输入处理不对: %q", normalizeVTT(crlf))
	}
}

func TestNormalizeVTTHeaderAndSettings(t *testing.T) {
	vtt := "WEBVTT - 演示\nKind: captions\nLanguage: zh\n\n" +
		"NOTE 这是注释\n\n" +
		"00:01.000 --> 00:03.000 align:start line:80%\n中文\n\n" +
		"00:02.000 --> 00:04.000 align:end\nEnglish\n"
	want := "WEBVTT - 演示\nKind: captions\nLanguage: zh\n\n" +
		"NOTE 这是注释\n\n" +
		"00:00:01.000 --> 00:00:02.000 align:start line:80%\n中文\n\n" +
		"00:00:02.000 --> 00:00:03.000 align:start line:80%\n中文\nEnglish\n\n" +
		"00:00:03.000 --> 00:00:04.000 align:end\nEnglish\n"
	got := normalizeVTT(vtt)
	if got != want {
		t.Fatalf("头部/设置保留不对:\n got=%q\nwant=%q", got, want)
	}
}

func TestNormalizeVTTThenShift(t *testing.T) {
	vtt := "WEBVTT\n\n" +
		"00:00:01.000 --> 00:00:03.000\n中\n\n" +
		"00:00:02.000 --> 00:00:04.000\nEN\n"
	got := applyVTTShift(normalizeVTT(vtt), 1.5)
	want := "WEBVTT\n\n" +
		"00:00:00.000 --> 00:00:00.500\n中\n\n" +
		"00:00:00.500 --> 00:00:01.500\n中\nEN\n\n" +
		"00:00:01.500 --> 00:00:02.500\nEN\n"
	if got != want {
		t.Fatalf("先归一化再平移结果不对:\n got=%q\nwant=%q", got, want)
	}
	// 平移点之前的 cue 丢弃(结束时间 <= shift)。
	got = applyVTTShift(normalizeVTT(vtt), 3)
	want = "WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nEN\n"
	if got != want {
		t.Fatalf("平移后裁剪结果不对:\n got=%q\nwant=%q", got, want)
	}
	// 归一化幂等。
	once := normalizeVTT(vtt)
	if twice := normalizeVTT(once); twice != once {
		t.Fatalf("normalizeVTT 应幂等:\n once=%q\ntwice=%q", once, twice)
	}
}

func TestSubtitleContentVTTNormalizesOverlap(t *testing.T) {
	dir := t.TempDir()
	subPath := filepath.Join(dir, "v.zh.vtt")
	body := "WEBVTT\n\n" +
		"00:00:01.000 --> 00:00:03.000\n中文\n\n" +
		"00:00:01.000 --> 00:00:03.000\nEnglish\n"
	if err := os.WriteFile(subPath, []byte(body), 0o600); err != nil {
		t.Fatalf("写测试字幕: %v", err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.zh.vtt", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("外部 vtt 返回 %d: %s", rec.Code, rec.Body.String())
	}
	got := rec.Body.String()
	if !strings.HasPrefix(got, "WEBVTT") {
		t.Fatalf("缺少 WEBVTT 头: %q", got)
	}
	if n := strings.Count(got, "-->"); n != 1 {
		t.Fatalf("同起止重叠 cue 应合并成一条，实际 %d 条: %q", n, got)
	}
	if !strings.Contains(got, "中文\nEnglish") {
		t.Fatalf("合并后文本缺失: %q", got)
	}
	// 带 shift 也应在归一化后的时间轴上平移。
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.zh.vtt&shift=1", nil)
	s.handleSubtitleContent(rec, req)
	got = rec.Body.String()
	if !strings.Contains(got, "00:00:00.000 --> 00:00:02.000\n中文\nEnglish") {
		t.Fatalf("归一化+平移结果不对: %q", got)
	}
}

func TestSubtitleContentSRTNormalizesOverlap(t *testing.T) {
	dir := t.TempDir()
	subPath := filepath.Join(dir, "v.zh.srt")
	body := "1\n00:00:01,000 --> 00:00:03,000\n中文\n\n2\n00:00:02,000 --> 00:00:04,000\nEnglish\n\n"
	if err := os.WriteFile(subPath, []byte(body), 0o600); err != nil {
		t.Fatalf("写测试字幕: %v", err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.zh.srt", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("外部 srt 返回 %d: %s", rec.Code, rec.Body.String())
	}
	got := rec.Body.String()
	want := "WEBVTT\n\n" +
		"00:00:01.000 --> 00:00:02.000\n中文\n\n" +
		"00:00:02.000 --> 00:00:03.000\n中文\nEnglish\n\n" +
		"00:00:03.000 --> 00:00:04.000\nEnglish\n"
	if got != want {
		t.Fatalf("srt 路径应归一化重叠 cue:\n got=%q\nwant=%q", got, want)
	}
}

func TestEmbeddedSubtitleCacheNormalized(t *testing.T) {
	dir := t.TempDir()
	dataDir := t.TempDir()
	videoPath := filepath.Join(dir, "v.mkv")
	if err := os.WriteFile(videoPath, []byte("fake-video"), 0o600); err != nil {
		t.Fatalf("写伪视频: %v", err)
	}
	info, err := os.Stat(videoPath)
	if err != nil {
		t.Fatalf("stat 伪视频: %v", err)
	}
	vp := "/lib1/v.mkv"
	keyRaw := fmt.Sprintf("%s|%d|%d|s%d", strings.ToLower(vp), info.Size(), info.ModTime().UnixNano(), 0)
	sum := sha1.Sum([]byte(keyRaw))
	cacheDir := filepath.Join(dataDir, "subtitle-cache")
	if err := os.MkdirAll(cacheDir, 0o755); err != nil {
		t.Fatalf("创建缓存目录: %v", err)
	}
	cachePath := filepath.Join(cacheDir, hex.EncodeToString(sum[:])+".vtt")
	// 模拟旧版本写下的未归一化缓存(同起止双语重叠 cue)。
	cacheBody := "WEBVTT\n\n" +
		"00:00:01.000 --> 00:00:03.000\n中文\n\n" +
		"00:00:01.000 --> 00:00:03.000\nEnglish\n"
	if err := os.WriteFile(cachePath, []byte(cacheBody), 0o644); err != nil {
		t.Fatalf("写缓存: %v", err)
	}
	s := &Server{cfg: &Config{DataDir: dataDir, Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.mkv&track=0", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("内嵌缓存读取返回 %d: %s", rec.Code, rec.Body.String())
	}
	got := rec.Body.String()
	if n := strings.Count(got, "-->"); n != 1 {
		t.Fatalf("旧缓存重叠 cue 读出时应归一化为一条，实际 %d 条: %q", n, got)
	}
	if !strings.Contains(got, "00:00:01.000 --> 00:00:03.000\n中文\nEnglish") {
		t.Fatalf("缓存归一化结果不对: %q", got)
	}
	// 缓存读取后叠加 shift 仍按归一化时间轴工作。
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.mkv&track=0&shift=2", nil)
	s.handleSubtitleContent(rec, req)
	got = rec.Body.String()
	if !strings.Contains(got, "00:00:00.000 --> 00:00:01.000\n中文\nEnglish") {
		t.Fatalf("缓存+shift 结果不对: %q", got)
	}
}

// TestEmbeddedSubtitleOverlapNormalized 验证内嵌字幕抽取后写入缓存前已归一化。
// 需要 ffmpeg(缺失时跳过)。
func TestEmbeddedSubtitleOverlapNormalized(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过内嵌字幕重叠用例")
	}
	dir := t.TempDir()
	subPath := filepath.Join(dir, "v.zh.srt")
	subBody := "1\n00:00:00,500 --> 00:00:01,500\n中文\n\n2\n00:00:01,000 --> 00:00:02,000\nEnglish\n\n"
	if err := os.WriteFile(subPath, []byte(subBody), 0o600); err != nil {
		t.Fatalf("写测试字幕: %v", err)
	}
	videoPath := filepath.Join(dir, "v.mkv")
	cmd := exec.Command(ff,
		"-y", "-v", "error",
		"-f", "lavfi", "-i", "color=size=64x64:duration=2",
		"-i", subPath,
		"-map", "0:v:0", "-map", "1:s:0",
		"-c:v", "libx264", "-preset", "ultrafast",
		"-c:s", "srt",
		videoPath,
	)
	if out, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("生成测试 mkv: %v: %s", err, out)
	}
	dataDir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dataDir, Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.mkv&track=0", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("内嵌抽取出错 %d: %s", rec.Code, rec.Body.String())
	}
	got := rec.Body.String()
	if n := strings.Count(got, "-->"); n != 3 {
		t.Fatalf("重叠内嵌字幕应拆成 3 段(实际 %d): %q", n, got)
	}
	if !strings.Contains(got, "00:00:01.000 --> 00:00:01.500\n中文\nEnglish") {
		t.Fatalf("重叠时段文本未合并: %q", got)
	}
	// 缓存文件本身必须是归一化结果，二次读取不再出现重叠。
	info, err := os.Stat(videoPath)
	if err != nil {
		t.Fatalf("stat 视频: %v", err)
	}
	keyRaw := fmt.Sprintf("%s|%d|%d|s%d", strings.ToLower("/lib1/v.mkv"), info.Size(), info.ModTime().UnixNano(), 0)
	sum := sha1.Sum([]byte(keyRaw))
	cachePath := filepath.Join(dataDir, "subtitle-cache", hex.EncodeToString(sum[:])+".vtt")
	cacheBytes, err := os.ReadFile(cachePath)
	if err != nil {
		t.Fatalf("读取归一化缓存: %v", err)
	}
	if n := strings.Count(string(cacheBytes), "-->"); n != 3 {
		t.Fatalf("缓存文件应存归一化结果(3 段)，实际 %d 段: %q", n, cacheBytes)
	}
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.mkv&track=0&shift=1", nil)
	s.handleSubtitleContent(rec, req)
	if got := rec.Body.String(); strings.Count(got, "-->") != 2 {
		t.Fatalf("缓存复用+shift 应丢弃起点前的一段，实际: %q", got)
	}
}
