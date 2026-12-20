package main

// 保险箱视频转码桥回归：客户端(Web/Android)把 /api/vault/temp 导出的
// /api/temp?sid=<token> 交给 /api/stream?vpath=... 转码;此前 handleStream /
// handleInfo 只走 cfg.Resolve,直接 400「存储库不存在」,导致保险箱里非原生
// 容器(HEVC/MKV/AVI…)全部播放失败。这里锁死桥接、归属校验、复用与淘汰。

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func exportVaultTempForTest(t *testing.T, s *Server, vt, token, path string) (sid string, bytes int64) {
	t.Helper()
	req := httptest.NewRequest(http.MethodPost, "/api/vault/temp?path="+url.QueryEscape(path)+"&vt="+vt, nil)
	req.Header.Set("X-Token", token)
	rec := httptest.NewRecorder()
	s.handleVaultTemp(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("vault/temp status = %d; body: %s", rec.Code, rec.Body.String())
	}
	var out struct {
		URL   string `json:"url"`
		Bytes int64  `json:"bytes"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if !strings.HasPrefix(out.URL, "/api/temp?sid=") {
		t.Fatalf("export url = %q", out.URL)
	}
	return strings.TrimPrefix(out.URL, "/api/temp?sid="), out.Bytes
}

func TestVaultTempStreamBridgeAcceptsExportedTemp(t *testing.T) {
	s := newVaultTestServer(t)
	s.playGauge = &activityGauge{}
	testTranscodeTempDir(t)
	mustSetupVault(t, s, "goodpass")
	vt, _ := unlockVault(t, s, "goodpass")
	payload := []byte("not-a-real-video-but-enough-for-bridge-routing")
	uploadVaultFile(t, s, vt, "", "clip.mkv", payload)

	sid, n := exportVaultTempForTest(t, s, vt, "web-session", "clip.mkv")
	if n != int64(len(payload)) {
		t.Fatalf("exported bytes = %d, want %d", n, len(payload))
	}
	tempVP := "/api/temp?sid=" + sid

	// 之前这里 400「存储库不存在」;修后必须进入临时源分支(503=缺 ffmpeg 或已开始出流转码)。
	req := httptest.NewRequest(http.MethodGet, "/api/stream?vpath="+url.QueryEscape(tempVP)+"&force=1", nil)
	req.Header.Set("X-Token", "web-session")
	rec := httptest.NewRecorder()
	s.handleStream(rec, req)
	if rec.Code == http.StatusBadRequest || rec.Code == http.StatusNotFound {
		t.Fatalf("stream with temp vpath = %d, want non-400/404; body: %s", rec.Code, rec.Body.String())
	}
	if strings.Contains(rec.Body.String(), "存储库不存在") || strings.Contains(rec.Body.String(), "临时地址无效") {
		t.Fatalf("unexpected error body: %s", rec.Body.String())
	}

	// 别人的登录态读不到这条临时源。
	reqOther := httptest.NewRequest(http.MethodGet, "/api/stream?vpath="+url.QueryEscape(tempVP), nil)
	reqOther.Header.Set("X-Token", "another-session")
	recOther := httptest.NewRecorder()
	s.handleStream(recOther, reqOther)
	if recOther.Code != http.StatusNotFound {
		t.Fatalf("foreign owner stream = %d, want 404", recOther.Code)
	}
	// 伪造 sid 一律 404,不再落到 Resolve 报 400。
	reqBogus := httptest.NewRequest(http.MethodGet, "/api/stream?vpath="+url.QueryEscape("/api/temp?sid=bogus"), nil)
	reqBogus.Header.Set("X-Token", "web-session")
	recBogus := httptest.NewRecorder()
	s.handleStream(recBogus, reqBogus)
	if recBogus.Code != http.StatusNotFound {
		t.Fatalf("bogus sid stream = %d, want 404", recBogus.Code)
	}

	// /api/info 也接受临时源(供播放页拿时长),按视频描述。
	infoReq := httptest.NewRequest(http.MethodGet, "/api/info?vpath="+url.QueryEscape(tempVP), nil)
	infoReq.Header.Set("X-Token", "web-session")
	infoRec := httptest.NewRecorder()
	s.handleInfo(infoRec, infoReq)
	if infoRec.Code != http.StatusOK {
		t.Fatalf("info with temp vpath = %d, want 200; body: %s", infoRec.Code, infoRec.Body.String())
	}
	var info struct {
		Ext  string `json:"ext"`
		Kind string `json:"kind"`
	}
	_ = json.Unmarshal(infoRec.Body.Bytes(), &info)
	if info.Ext != "mp4" || info.Kind != "video" {
		t.Fatalf("info ext/kind = %q/%q, want mp4/video", info.Ext, info.Kind)
	}
	infoBogus := httptest.NewRecorder()
	reqIB := httptest.NewRequest(http.MethodGet, "/api/info?vpath="+url.QueryEscape("/api/temp?sid=bogus"), nil)
	s.handleInfo(infoBogus, reqIB)
	if infoBogus.Code != http.StatusNotFound {
		t.Fatalf("info bogus sid = %d, want 404", infoBogus.Code)
	}
}

func TestVaultTempExportReusesSameFile(t *testing.T) {
	s := newVaultTestServer(t)
	dir := testTranscodeTempDir(t)
	mustSetupVault(t, s, "goodpass")
	vt, _ := unlockVault(t, s, "goodpass")
	uploadVaultFile(t, s, vt, "", "clip.mkv", []byte("video-bytes"))

	sid1, _ := exportVaultTempForTest(t, s, vt, "web-session", "clip.mkv")
	sid2, _ := exportVaultTempForTest(t, s, vt, "web-session", "clip.mkv")
	if sid1 != sid2 {
		t.Fatalf("同一登录态重复导出应复用 sid: %q vs %q", sid1, sid2)
	}
	ents, _ := os.ReadDir(dir)
	if len(ents) != 1 {
		t.Fatalf("temp dir entries = %d, want 1 (复用不应再落一份明文)", len(ents))
	}
	// 不同登录态不共享(各自导出自己的副本,归属隔离)。
	sid3, _ := exportVaultTempForTest(t, s, vt, "pc-session", "clip.mkv")
	if sid3 == sid1 {
		t.Fatal("不同登录态不应复用同一条临时地址")
	}
	_ = filepath.Join(dir, sid3+".media")
}

func TestTranscodeTempReserveEvictsOwnOldestAtCap(t *testing.T) {
	dir := testTranscodeTempDir(t)
	_ = dir
	if err := os.MkdirAll(dir, 0o700); err != nil {
		t.Fatal(err)
	}
	var toks []string
	for i := 0; i < transcodeTempMaxLive; i++ {
		tok, code := transcodeTemps.reserve("t:user-a", transcodeTempTTL)
		if code != 0 {
			t.Fatalf("reserve #%d code=%d", i, code)
		}
		// 先给每条落一个小文件并 commit,模拟已导出完成。
		transcodeTemps.mu.Lock()
		p := transcodeTemps.entries[tok].path
		transcodeTemps.mu.Unlock()
		if err := os.WriteFile(p, []byte("x"), 0o600); err != nil {
			t.Fatal(err)
		}
		if !transcodeTemps.commit(tok, 1) {
			t.Fatalf("commit #%d failed", i)
		}
		// 拉开过期时间,保证能识别「最早」。
		transcodeTemps.mu.Lock()
		transcodeTemps.entries[tok].expiresAt = time.Now().Add(time.Duration(i+1) * time.Minute)
		transcodeTemps.mu.Unlock()
		toks = append(toks, tok)
	}
	// 同一 owner 已满:淘汰自己最早的一条,而不是 503(连看多集不被卡住)。
	newTok, code := transcodeTemps.reserve("t:user-a", transcodeTempTTL)
	if code != 0 || newTok == "" {
		t.Fatalf("own-owner reserve at cap code=%d, want 0 (应淘汰自己的最早条目)", code)
	}
	if _, ok := transcodeTemps.lookup(toks[0], "t:user-a"); ok {
		t.Fatal("最早的同 owner 条目应被淘汰")
	}
	if _, err := os.Stat(filepath.Join(dir, toks[0]+".media")); err == nil {
		t.Fatal("被淘汰条目的明文文件应被删除")
	}
	if _, ok := transcodeTemps.lookup(toks[1], "t:user-a"); !ok {
		t.Fatal("其余条目不应被误删")
	}
	// 别的账号占满全部名额、当前账号没有可淘汰的条目时,仍按原逻辑 503。
	transcodeTemps.purgeAll()
	for i := 0; i < transcodeTempMaxLive; i++ {
		if _, c := transcodeTemps.reserve("t:user-b", transcodeTempTTL); c != 0 {
			t.Fatalf("fill user-b #%d code=%d", i, c)
		}
	}
	if _, c := transcodeTemps.reserve("t:user-c", transcodeTempTTL); c != http.StatusServiceUnavailable {
		t.Fatalf("other owner at cap code=%d, want 503", c)
	}
}
