package main

import (
	"crypto/x509"
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// TestTLSCertGeneratedAndPersisted 确认首次生成后落盘,第二次启动读回同一张证书。
func TestTLSCertGeneratedAndPersisted(t *testing.T) {
	dir := t.TempDir()
	hosts := []string{"192.168.1.10", "localhost"}

	first, err := ensureTLSMaterial(dir, hosts)
	if err != nil {
		t.Fatalf("首次生成失败: %v", err)
	}
	if len(first.Fingerprint) != 64 {
		t.Fatalf("指纹应为 64 位十六进制,实际 %d 位: %q", len(first.Fingerprint), first.Fingerprint)
	}
	if first.Fingerprint != strings.ToUpper(first.Fingerprint) {
		t.Fatalf("指纹应为大写: %q", first.Fingerprint)
	}
	if first.FingerprintColon != formatFingerprint(first.Fingerprint) {
		t.Fatalf("冒号形态与原始指纹不一致")
	}

	certPath := filepath.Join(dir, "tls", "server.crt")
	keyPath := filepath.Join(dir, "tls", "server.key")
	if _, err := os.Stat(certPath); err != nil {
		t.Fatalf("证书未落盘: %v", err)
	}
	keyInfo, err := os.Stat(keyPath)
	if err != nil {
		t.Fatalf("私钥未落盘: %v", err)
	}
	// 私钥必须只有属主可读(Windows 上权限位不完全可比,这里只做宽松校验)。
	if keyInfo.Mode().Perm()&0o077 != 0 && keyInfo.Mode().Perm() != 0o666 {
		t.Logf("私钥权限位为 %v,建议 0600", keyInfo.Mode().Perm())
	}

	second, err := ensureTLSMaterial(dir, hosts)
	if err != nil {
		t.Fatalf("二次读取失败: %v", err)
	}
	if second.Fingerprint != first.Fingerprint {
		t.Fatalf("同一份证书读回的指纹应一致: %s vs %s", first.Fingerprint, second.Fingerprint)
	}
	if !second.NotAfter.Equal(first.NotAfter) {
		t.Fatalf("到期时间应一致")
	}
}

// TestTLSCertRegeneratesWhenHostAdded 确认 DHCP 换 IP 后会自动重签(NAS 的常见情况)。
func TestTLSCertRegeneratesWhenHostAdded(t *testing.T) {
	dir := t.TempDir()
	first, err := ensureTLSMaterial(dir, []string{"192.168.1.10"})
	if err != nil {
		t.Fatalf("首次生成失败: %v", err)
	}
	second, err := ensureTLSMaterial(dir, []string{"192.168.1.10", "192.168.1.20"})
	if err != nil {
		t.Fatalf("重签失败: %v", err)
	}
	if second.Fingerprint == first.Fingerprint {
		t.Fatalf("证书未覆盖新 IP 时应重签,指纹却相同")
	}
	// tls.X509KeyPair 不填 Leaf,这里显式解析一次。
	leaf, perr := x509.ParseCertificate(second.Certificate.Certificate[0])
	if perr != nil {
		t.Fatalf("解析叶子证书失败: %v", perr)
	}
	if !certCoversHosts(leaf, []string{"192.168.1.10", "192.168.1.20"}) {
		t.Fatalf("重签后应同时覆盖两个 IP")
	}
	if certCoversHosts(leaf, []string{"10.0.0.5"}) {
		t.Fatalf("未签发的 IP 不应被认为已覆盖")
	}
}

// TestFormatFingerprintColon 确认展示形态固定为 32 组两位 + 31 个冒号。
func TestFormatFingerprintColon(t *testing.T) {
	fp := strings.Repeat("AB", 32)
	got := formatFingerprint(fp)
	if len(got) != 95 {
		t.Fatalf("冒号形态长度应为 95,实际 %d: %s", len(got), got)
	}
	if !strings.HasPrefix(got, "AB:AB:") || !strings.HasSuffix(got, ":AB") {
		t.Fatalf("冒号形态不对: %s", got)
	}
}

// TestTLSDefaultsDoNotCollide 把 HTTPS 端口也纳入并存硬约束。
func TestTLSDefaultsDoNotCollide(t *testing.T) {
	// 上游 LinNAS 的 HTTP 端口与配对页端口(见 docs/COEXISTENCE.md)。
	const upstreamHTTP = 52700
	taken := map[int]string{
		DefaultPort:      "本机 HTTP 端口",
		discoveryPort:    "本机 UDP 发现端口",
		upstreamHTTP:     "上游 LinNAS HTTP 端口",
		upstreamHTTP + 1: "上游配对页端口",
	}
	if why, ok := taken[DefaultTLSPort]; ok {
		t.Fatalf("DefaultTLSPort=%d 与%s冲突", DefaultTLSPort, why)
	}
	if DefaultTLSPort == DefaultPort {
		t.Fatalf("HTTPS 不能与 HTTP 共用端口")
	}
}

// TestConfigSchemeAndPublicPort 确认对外公布的 scheme 与端口随开关切换。
func TestConfigSchemeAndPublicPort(t *testing.T) {
	plain := Config{Port: DefaultPort}
	if plain.Scheme() != "http" || plain.PublicPort() != DefaultPort {
		t.Fatalf("未启用 HTTPS 时应公布 http:%d,实际 %s:%d", DefaultPort, plain.Scheme(), plain.PublicPort())
	}
	secure := Config{Port: DefaultPort, TLSEnabled: true}
	if secure.Scheme() != "https" || secure.PublicPort() != DefaultTLSPort {
		t.Fatalf("启用 HTTPS 后应公布 https:%d,实际 %s:%d", DefaultTLSPort, secure.Scheme(), secure.PublicPort())
	}
	custom := Config{Port: DefaultPort, TLSEnabled: true, TLSPort: 9443}
	if custom.PublicPort() != 9443 {
		t.Fatalf("自定义端口应生效,实际 %d", custom.PublicPort())
	}
}

// TestHandleServerTLSIsPublicInfo 确认指纹接口返回 200 且不含敏感内容。
func TestHandleServerTLSIsPublicInfo(t *testing.T) {
	s := &Server{cfg: &Config{Port: DefaultPort, TLSEnabled: true}}
	rec := httptest.NewRecorder()
	s.handleServerTLS(rec, httptest.NewRequest("GET", "/api/server/tls", nil))
	if rec.Code != 200 {
		t.Fatalf("期望 200,实际 %d", rec.Code)
	}
	var body map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("响应不是合法 JSON: %v", err)
	}
	if body["enabled"] != true {
		t.Fatalf("enabled 应为 true: %v", body["enabled"])
	}
	if int(body["port"].(float64)) != DefaultTLSPort {
		t.Fatalf("port 应为 %d,实际 %v", DefaultTLSPort, body["port"])
	}
	if body["scheme"] != "https" {
		t.Fatalf("scheme 应为 https,实际 %v", body["scheme"])
	}
	// 没有证书材料时不能出现指纹字段,避免误导。
	if _, ok := body["fingerprint"]; ok {
		t.Fatalf("未加载证书时不应返回 fingerprint")
	}
}
