package main

import (
	"errors"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
)

// 自签证书的信任引导。
//
// 背景:服务端启用 HTTPS 后用的是自签证书(见 tls.go),浏览器不认就会拦页面
// 并提示「不安全」。局域网里没有公网域名可做 ACME,常规做法是「把证书装进
// 本机/系统的信任列表」。这里提供两条路径:
//
//  1. GET  /api/server/tls/cert  —— 免登录下载证书(PEM),用户手动导入;
//  2. POST /api/server/tls/trust —— 仅管理员:让服务端把这张证书装进「跑服务端的
//     这台电脑」的信任库(Windows 用 certutil 装进当前用户的受信任根证书库)。
//
// 两条路都不引入 CA 体系:局域网 NAS 用「自签 + 客户端固定指纹(TOFU)」已经够用,
// 这里只是把「用户不知道怎么让浏览器认这张证书」这一步补上。
//
// 注意:证书本身是公开信息(它就贴在 HTTPS 端点上),所以 cert 接口免登录;
// 但「往系统信任库里写东西」是系统级操作,必须仅管理员可调用。

// tlsTrustCertFileName 是下发给浏览器的证书文件名。
//
// Web 端 tlsGuide.ts 的 certFileName() 必须与这里保持一致,否则下载下来的
// 文件名对不上,用户按步骤导入时容易找不到文件。
const tlsTrustCertFileName = "linnaspro-server.crt"

// errTLSTrustUnsupported 表示当前平台没有自动安装能力(非 Windows 构建)。
var errTLSTrustUnsupported = errors.New("当前平台不支持自动安装证书")

// errTLSTrustFailed 表示自动安装跑完了但没成功(certutil 输出里带 error)。
//
// certutil 的失败信息在 stdout(它失败时照样返回 exit 0),所以要把原始输出
// 一起带出来,否则用户只看到一句「安装失败」无从下手。
func errTLSTrustFailed(output string) error {
	msg := output
	if len(msg) > 300 {
		msg = msg[:300] + "…"
	}
	return fmt.Errorf("certutil 报告失败: %s", msg)
}

// tlsCertPath 返回自签证书的落盘路径。
//
// 路径规则与 ensureTLSMaterial 一致(数据目录下的 tls/server.crt),单独抽出来
// 是为了让「签发」和「下发/安装」两处永远指向同一个文件。
func tlsCertPath(dataDir string) string {
	return filepath.Join(dataDir, "tls", "server.crt")
}

// tlsTrustResult 是 POST /api/server/tls/trust 的响应结构。
//
// ok=false 但 supported=true 表示「这台机器支持自动安装,但执行失败」(看 message);
// ok=false 且 supported=false 表示「这台机器根本不支持自动安装」(按 steps 手动来)。
type tlsTrustResult struct {
	OK        bool     `json:"ok"`
	Supported bool     `json:"supported"`
	Store     string   `json:"store,omitempty"`
	Output    string   `json:"output,omitempty"`
	Message   string   `json:"message"`
	Steps     []string `json:"steps,omitempty"`
}

// handleServerTLSCert GET /api/server/tls/cert —— 下载自签证书(PEM)。
//
// 免登录:用户还没装证书时浏览器就拦住了 HTTPS 页面,这时候让他能拿到证书
// 才是关键。证书是公开信息,不含私钥。
func (s *Server) handleServerTLSCert(w http.ResponseWriter, r *http.Request) {
	if s.cfg == nil || s.cfg.DataDir == "" {
		writeErr(w, http.StatusNotFound, "证书尚未生成")
		return
	}
	path := tlsCertPath(s.cfg.DataDir)
	f, err := os.Open(path)
	if err != nil {
		writeErr(w, http.StatusNotFound, "证书尚未生成(HTTPS 未启用或证书已被删除)")
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取证书失败")
		return
	}
	w.Header().Set("Content-Type", "application/x-pem-file")
	w.Header().Set("Content-Disposition", `attachment; filename="`+tlsTrustCertFileName+`"`)
	http.ServeContent(w, r, tlsTrustCertFileName, st.ModTime(), f)
}

// handleServerTLSTrust POST /api/server/tls/trust —— 把证书装进本机信任库。
//
// 仅管理员(路由表里登记为 accessAdmin)。Windows 上用 certutil 写当前用户的
// 受信任根证书库;其它平台不支持时回退为人工步骤(见 tlsTrustManualSteps)。
func (s *Server) handleServerTLSTrust(w http.ResponseWriter, r *http.Request) {
	if s.cfg == nil || s.cfg.DataDir == "" {
		writeErr(w, http.StatusNotFound, "证书尚未生成")
		return
	}
	certPath := tlsCertPath(s.cfg.DataDir)
	if _, err := os.Stat(certPath); err != nil {
		writeErr(w, http.StatusNotFound, "证书尚未生成(HTTPS 未启用或证书已被删除)")
		return
	}
	steps := tlsTrustManualSteps()
	if !tlsTrustSupported() {
		writeJSON(w, http.StatusOK, tlsTrustResult{
			OK:        false,
			Supported: false,
			Message:   "当前平台不支持自动安装证书,请按下面的步骤手动导入。",
			Steps:     steps,
		})
		return
	}
	store, output, err := tlsTrustInstall(certPath)
	if err != nil {
		writeJSON(w, http.StatusOK, tlsTrustResult{
			OK:        false,
			Supported: true,
			Store:     store,
			Output:    output,
			Message:   "自动安装失败:" + err.Error(),
			Steps:     steps,
		})
		return
	}
	writeJSON(w, http.StatusOK, tlsTrustResult{
		OK:        true,
		Supported: true,
		Store:     store,
		Output:    output,
		Message:   "证书已装入本机信任库。",
	})
}

// tlsTrustManualSteps 是「跑服务端的这台电脑」上手动导入证书的步骤。
//
// 服务端通常跑在 Windows 上,所以这里给的是 Windows 步骤;浏览器端拿到的是
// 「浏览器所在那台机器」的步骤(web/src/lib/tlsGuide.ts),两者互为兜底。
func tlsTrustManualSteps() []string {
	return []string{
		"打开数据目录下的 tls\\server.crt 文件(与下载到的证书内容一致)",
		"双击该文件,打开「安装证书」向导",
		"存储位置选择「本地计算机」(没有管理员权限时选「当前用户」)",
		"选择「将所有证书放入下列存储」",
		"点击「浏览」,选择「受信任的根证书颁发机构」",
		"点击「完成」,在安全警告对话框里点「是」",
		"重启浏览器后重新打开 https 地址",
	}
}
