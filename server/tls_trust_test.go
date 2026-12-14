package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// TestTLSCertPathMatchesGeneratedCert 确认下发/安装用的证书路径与实际签发的文件
// 是同一个——两边路径一旦漂移,浏览器下载到的证书和服务端在用的证书就会不是同一张,
// 用户装完信任库浏览器照样拦。
func TestTLSCertPathMatchesGeneratedCert(t *testing.T) {
	dir := t.TempDir()
	if _, err := ensureTLSMaterial(dir, []string{"192.168.1.10"}); err != nil {
		t.Fatalf("生成证书失败: %v", err)
	}
	want := filepath.Join(dir, "tls", "server.crt")
	if got := tlsCertPath(dir); got != want {
		t.Fatalf("证书路径不一致: 期望 %s,实际 %s", want, got)
	}
	if _, err := os.Stat(tlsCertPath(dir)); err != nil {
		t.Fatalf("tlsCertPath 指向的文件不存在: %v", err)
	}
}

// TestHandleServerTLSCertServesPEM 确认下载接口返回的是 PEM 证书正文,
// 且带正确的下载文件名(前端 tlsGuide.certFileName() 与它必须一致)。
func TestHandleServerTLSCertServesPEM(t *testing.T) {
	dir := t.TempDir()
	if _, err := ensureTLSMaterial(dir, []string{"192.168.1.10"}); err != nil {
		t.Fatalf("生成证书失败: %v", err)
	}
	s := &Server{cfg: &Config{Port: DefaultPort, TLSEnabled: true, DataDir: dir}}
	rec := httptest.NewRecorder()
	s.handleServerTLSCert(rec, httptest.NewRequest(http.MethodGet, "/api/server/tls/cert", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("期望 200,实际 %d: %s", rec.Code, rec.Body.String())
	}
	body := rec.Body.String()
	if !strings.Contains(body, "-----BEGIN CERTIFICATE-----") {
		t.Fatalf("响应不是 PEM 证书: %q", body)
	}
	if strings.Contains(body, "PRIVATE KEY") {
		t.Fatalf("响应里混进了私钥,严重问题")
	}
	if cd := rec.Header().Get("Content-Disposition"); !strings.Contains(cd, tlsTrustCertFileName) {
		t.Fatalf("Content-Disposition 应带文件名 %s: %q", tlsTrustCertFileName, cd)
	}
	if ct := rec.Header().Get("Content-Type"); !strings.Contains(ct, "x-pem-file") {
		t.Fatalf("Content-Type 应为 x-pem-file: %q", ct)
	}
}

// TestHandleServerTLSCertMissing 确认证书还没生成时返回 404 而不是 500/空文件。
func TestHandleServerTLSCertMissing(t *testing.T) {
	s := &Server{cfg: &Config{Port: DefaultPort, TLSEnabled: true, DataDir: t.TempDir()}}
	rec := httptest.NewRecorder()
	s.handleServerTLSCert(rec, httptest.NewRequest(http.MethodGet, "/api/server/tls/cert", nil))
	if rec.Code != http.StatusNotFound {
		t.Fatalf("期望 404,实际 %d: %s", rec.Code, rec.Body.String())
	}
}

// TestHandleServerTLSCertNoDataDir 确认没有数据目录时不会 panic。
func TestHandleServerTLSCertNoDataDir(t *testing.T) {
	s := &Server{cfg: &Config{Port: DefaultPort, TLSEnabled: true}}
	rec := httptest.NewRecorder()
	s.handleServerTLSCert(rec, httptest.NewRequest(http.MethodGet, "/api/server/tls/cert", nil))
	if rec.Code != http.StatusNotFound {
		t.Fatalf("期望 404,实际 %d", rec.Code)
	}
}

// TestHandleServerTLSTrustUnsupported 确认在不支持自动安装的平台,
// 接口仍然返回 200 + 可照做的步骤(而不是报错让用户无路可走)。
func TestHandleServerTLSTrustUnsupported(t *testing.T) {
	if tlsTrustSupported() {
		t.Skip("当前平台支持自动安装,跳过")
	}
	dir := t.TempDir()
	if _, err := ensureTLSMaterial(dir, []string{"192.168.1.10"}); err != nil {
		t.Fatalf("生成证书失败: %v", err)
	}
	s := &Server{cfg: &Config{Port: DefaultPort, TLSEnabled: true, DataDir: dir}}
	rec := httptest.NewRecorder()
	s.handleServerTLSTrust(rec, httptest.NewRequest(http.MethodPost, "/api/server/tls/trust", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("期望 200,实际 %d: %s", rec.Code, rec.Body.String())
	}
	var res tlsTrustResult
	if err := json.Unmarshal(rec.Body.Bytes(), &res); err != nil {
		t.Fatalf("响应不是合法 JSON: %v", err)
	}
	if res.OK {
		t.Fatalf("不支持自动安装时 ok 应为 false: %+v", res)
	}
	if res.Supported {
		t.Fatalf("不支持自动安装时 supported 应为 false: %+v", res)
	}
	if len(res.Steps) == 0 {
		t.Fatalf("不支持自动安装时应给出手动步骤")
	}
	if res.Message == "" {
		t.Fatalf("应给出说明文案")
	}
}

// TestHandleServerTLSTrustMissingCert 确认证书不存在时返回 404。
func TestHandleServerTLSTrustMissingCert(t *testing.T) {
	s := &Server{cfg: &Config{Port: DefaultPort, TLSEnabled: true, DataDir: t.TempDir()}}
	rec := httptest.NewRecorder()
	s.handleServerTLSTrust(rec, httptest.NewRequest(http.MethodPost, "/api/server/tls/trust", nil))
	if rec.Code != http.StatusNotFound {
		t.Fatalf("期望 404,实际 %d: %s", rec.Code, rec.Body.String())
	}
}

// TestTLSTrustManualSteps 确认手动步骤覆盖关键动作,且不含敏感词。
func TestTLSTrustManualSteps(t *testing.T) {
	steps := tlsTrustManualSteps()
	if len(steps) < 5 {
		t.Fatalf("手动步骤过少: %d 步", len(steps))
	}
	joined := strings.Join(steps, "\n")
	for _, want := range []string{"受信任的根证书颁发机构", "server.crt"} {
		if !strings.Contains(joined, want) {
			t.Fatalf("手动步骤应包含 %q: %s", want, joined)
		}
	}
	for _, bad := range []string{"token", "password", "passwd"} {
		if strings.Contains(strings.ToLower(joined), bad) {
			t.Fatalf("手动步骤不应包含敏感词 %q: %s", bad, joined)
		}
	}
}

// TestTLSTrustSupportedMatchesPlatform 确认「能不能自动装」这个能力与平台一致,
// 且两个平台实现都给出非空的库名语义(Windows 用 CurrentUser\\Root)。
func TestTLSTrustSupportedMatchesPlatform(t *testing.T) {
	if tlsTrustSupported() {
		if tlsTrustStoreNameForTest() == "" {
			t.Fatalf("支持自动安装时必须给出信任库名")
		}
		return
	}
	if _, _, err := tlsTrustInstall(""); err == nil {
		t.Fatalf("不支持的平台调用安装应返回错误")
	}
}

// TestErrTLSTrustFailedKeepsOutput 确认失败时带上 certutil 的原始输出,
// 否则用户只看到「安装失败」,无从判断是权限问题还是证书问题。
func TestErrTLSTrustFailedKeepsOutput(t *testing.T) {
	err := errTLSTrustFailed("CertUtil: Error 0x80070005 拒绝访问")
	if err == nil {
		t.Fatalf("应返回错误")
	}
	if !strings.Contains(err.Error(), "拒绝访问") {
		t.Fatalf("错误信息应带上原始输出: %v", err)
	}
}

// tlsTrustStoreNameForTest 抹平平台差异:Windows 返回写入的库名,其它平台返回空串。
func tlsTrustStoreNameForTest() string {
	if !tlsTrustSupported() {
		return ""
	}
	return tlsTrustStoreName
}
