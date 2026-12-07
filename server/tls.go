package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/hex"
	"encoding/pem"
	"fmt"
	"math/big"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// DefaultTLSPort 是启用 HTTPS 时额外监听的端口。
//
// 与 HTTP(52780)、UDP 发现(52781)、上游 LinNAS(52700) 全部错开,
// 由 `coexistence_test.go` 与 `tls_test.go` 一起守住。详见 docs/COEXISTENCE.md。
const DefaultTLSPort = DefaultPort + 2

// tlsCertValidity 是自签证书的有效期。局域网 NAS 换机器/换系统都很慢,
// 有效期长一点省得用户莫名其妙连不上;真正的安全来自客户端固定指纹(TOFU)。
const tlsCertValidity = 10 * 365 * 24 * time.Hour

// tlsRenewBefore 是「证书快到期就重签」的提前量。
const tlsRenewBefore = 30 * 24 * time.Hour

// tlsMaterial 是运行期持有的证书材料。
type tlsMaterial struct {
	Certificate tls.Certificate
	// Fingerprint 是叶子证书 DER 的 SHA-256,大写十六进制、无分隔符(64 字符)。
	// 客户端 TOFU 固定与配对页展示都用这个值。
	Fingerprint string
	// FingerprintColon 是给人读的形态:AB:CD:EF:...(95 字符)。
	FingerprintColon string
	// Hosts 是本次签发覆盖的 IP / 域名。
	Hosts []string
	// NotAfter 证书到期时间。
	NotAfter time.Time
}

// TLSPortOrDefault 返回生效的 HTTPS 端口。
func (c Config) TLSPortOrDefault() int {
	if c.TLSPort > 0 {
		return c.TLSPort
	}
	return DefaultTLSPort
}

// Scheme 返回对外公布的协议前缀:启用 HTTPS 时为 https,否则 http。
func (c Config) Scheme() string {
	if c.TLSEnabled {
		return "https"
	}
	return "http"
}

// PublicPort 返回对外公布的端口(HTTPS 启用时为 TLS 端口)。
func (c Config) PublicPort() int {
	if c.TLSEnabled {
		return c.TLSPortOrDefault()
	}
	return c.Port
}

// tlsHostsFor 汇总证书要覆盖的名字:本机全部 IPv4 + 回环 + 主机名 + 主机名.local。
//
// NAS 通常是 DHCP,IP 会变;`ensureTLSMaterial` 发现当前 IP 不在证书里就重签,
// 所以这里每次启动都要重新取。
func tlsHostsFor() []string {
	seen := map[string]bool{}
	var out []string
	add := func(h string) {
		h = strings.TrimSpace(h)
		if h == "" || seen[h] {
			return
		}
		seen[h] = true
		out = append(out, h)
	}
	for _, ip := range localIPs() {
		add(ip)
	}
	add("127.0.0.1")
	add("::1")
	add("localhost")
	if hn, err := os.Hostname(); err == nil {
		add(hn)
		add(hn + ".local")
	}
	return out
}

// formatFingerprint 把 64 位十六进制改写成 AB:CD:… 的展示形态。
func formatFingerprint(fp string) string {
	var b strings.Builder
	for i := 0; i < len(fp); i += 2 {
		if i > 0 {
			b.WriteByte(':')
		}
		end := i + 2
		if end > len(fp) {
			end = len(fp)
		}
		b.WriteString(fp[i:end])
	}
	return b.String()
}

// certCoversHosts 判断证书是否已经覆盖给定的 IP / 域名。
func certCoversHosts(leaf *x509.Certificate, hosts []string) bool {
	ips := map[string]bool{}
	for _, ip := range leaf.IPAddresses {
		ips[ip.String()] = true
	}
	names := map[string]bool{}
	for _, n := range leaf.DNSNames {
		names[strings.ToLower(n)] = true
	}
	for _, h := range hosts {
		if ip := net.ParseIP(h); ip != nil {
			if !ips[ip.String()] {
				return false
			}
			continue
		}
		if !names[strings.ToLower(h)] {
			return false
		}
	}
	return true
}

// ensureTLSMaterial 读取或生成自签证书。以下情况会重新签发:
// 文件缺失 / 解析失败 / 有效期不足 30 天 / 当前 IP 或主机名不在证书里(路由器换了 DHCP 地址)。
func ensureTLSMaterial(dataDir string, hosts []string) (*tlsMaterial, error) {
	dir := filepath.Join(dataDir, "tls")
	certPath := filepath.Join(dir, "server.crt")
	keyPath := filepath.Join(dir, "server.key")

	if pemCert, err := os.ReadFile(certPath); err == nil {
		if pemKey, err2 := os.ReadFile(keyPath); err2 == nil {
			if pair, err3 := tls.X509KeyPair(pemCert, pemKey); err3 == nil && len(pair.Certificate) > 0 {
				if leaf, err4 := x509.ParseCertificate(pair.Certificate[0]); err4 == nil {
					if certCoversHosts(leaf, hosts) && time.Until(leaf.NotAfter) > tlsRenewBefore {
						return materialFrom(pair, leaf, hosts), nil
					}
				}
			}
		}
		// 落到这里说明证书不可用或已过期/不覆盖当前地址,按「重签」处理。
	}

	certPEM, keyPEM, leaf, err := generateSelfSigned(hosts)
	if err != nil {
		return nil, err
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, fmt.Errorf("创建证书目录失败: %w", err)
	}
	if err := os.WriteFile(certPath, certPEM, 0o644); err != nil {
		return nil, fmt.Errorf("写入证书失败: %w", err)
	}
	// 私钥只给本机当前用户读。
	if err := os.WriteFile(keyPath, keyPEM, 0o600); err != nil {
		return nil, fmt.Errorf("写入私钥失败: %w", err)
	}
	pair, err := tls.X509KeyPair(certPEM, keyPEM)
	if err != nil {
		return nil, err
	}
	return materialFrom(pair, leaf, hosts), nil
}

func materialFrom(pair tls.Certificate, leaf *x509.Certificate, hosts []string) *tlsMaterial {
	sum := sha256.Sum256(leaf.Raw)
	fp := strings.ToUpper(hex.EncodeToString(sum[:]))
	return &tlsMaterial{
		Certificate:      pair,
		Fingerprint:      fp,
		FingerprintColon: formatFingerprint(fp),
		Hosts:            hosts,
		NotAfter:         leaf.NotAfter,
	}
}

// generateSelfSigned 生成一张 ECDSA P-256 自签证书。
//
// 自签 + 客户端固定指纹(TOFU)是局域网 NAS 的常规做法:没有公网域名可做 ACME,
// 而「用户第一次连接时确认指纹、之后指纹变了就拒绝」比明文 HTTP 强得多。
func generateSelfSigned(hosts []string) (certPEM, keyPEM []byte, leaf *x509.Certificate, err error) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return nil, nil, nil, err
	}
	serial, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 128))
	if err != nil {
		return nil, nil, nil, err
	}
	tmpl := &x509.Certificate{
		SerialNumber: serial,
		Subject: pkix.Name{
			CommonName:   "LinNasPro",
			Organization: []string{"LinNasPro (self-signed)"},
		},
		NotBefore:             time.Now().Add(-1 * time.Hour),
		NotAfter:              time.Now().Add(tlsCertValidity),
		KeyUsage:              x509.KeyUsageDigitalSignature | x509.KeyUsageKeyEncipherment | x509.KeyUsageCertSign,
		ExtKeyUsage:           []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		BasicConstraintsValid: true,
		IsCA:                  true, // 允许把它直接装进系统/浏览器信任列表
	}
	for _, h := range hosts {
		if ip := net.ParseIP(h); ip != nil {
			tmpl.IPAddresses = append(tmpl.IPAddresses, ip)
			continue
		}
		tmpl.DNSNames = append(tmpl.DNSNames, h)
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		return nil, nil, nil, err
	}
	leaf, err = x509.ParseCertificate(der)
	if err != nil {
		return nil, nil, nil, err
	}
	keyDER, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		return nil, nil, nil, err
	}
	certPEM = pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	keyPEM = pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: keyDER})
	return certPEM, keyPEM, leaf, nil
}

// serverTLSConfig 返回 http.Server 用的 TLS 配置(只允许 TLS 1.2+)。
func (m *tlsMaterial) serverTLSConfig() *tls.Config {
	return &tls.Config{
		Certificates: []tls.Certificate{m.Certificate},
		MinVersion:   tls.VersionTLS12,
	}
}

// handleServerTLS 免登录返回当前 HTTPS 状态与证书指纹。
//
// 指纹是公开信息(它就是「这张证书的名字」),配对页要在登录前展示它,
// 用户拿它和手机端首次连接时显示的指纹对照,确认没有被中间人替换。
func (s *Server) handleServerTLS(w http.ResponseWriter, r *http.Request) {
	resp := map[string]any{
		"enabled": s.cfg.TLSEnabled,
		"port":    s.cfg.TLSPortOrDefault(),
		"scheme":  s.cfg.Scheme(),
		"hosts":   []string{},
	}
	if s.tls != nil {
		resp["hosts"] = s.tls.Hosts
		resp["fingerprint"] = s.tls.Fingerprint
		resp["fingerprintColon"] = s.tls.FingerprintColon
		resp["notAfter"] = s.tls.NotAfter.UTC().Format(time.RFC3339)
	}
	writeJSON(w, http.StatusOK, resp)
}
