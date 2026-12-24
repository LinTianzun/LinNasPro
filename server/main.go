package main

import (
	"context"
	"embed"
	"fmt"
	"io"
	"io/fs"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

// 用 all: 前缀:go:embed 默认会跳过以 "_" 或 "." 开头的文件,而 Vite 会产出
// `_plugin-vue_export-helper-*.js` 这类共享 chunk,不加前缀会被漏嵌导致页面报 404。
//
//go:embed all:ui
var uiEmbedded embed.FS

// uiFS is the web UI root: the embedded copy by default, or an on-disk
// directory when started in development mode (-ui-dir / LINNAS_UI_DIR).
var uiFS fs.FS

// uiFSImmutable 标记 uiFS 是否为进程内不可变的内嵌产物。
// 内嵌产物不会变,可以常驻缓存响应素材;开发期的磁盘目录会被编辑器改动,
// 必须保持 false,让每次请求都重新读取。
var uiFSImmutable bool

// embeddedUIFS returns the UI embedded in the binary, rooted at server/ui/dist.
func embeddedUIFS() (fs.FS, error) {
	return fs.Sub(uiEmbedded, "ui/dist")
}

// resolveUIFS picks the web UI filesystem. If dir is non-empty and contains an
// index.html file, the UI is served straight from that on-disk directory and the
// source is "disk"; otherwise it falls back to the UI embedded in the binary and
// the source is "embedded". When a disk directory was requested but could not be
// used, an error explains why while the returned fs.FS is still the usable
// embedded UI, so callers never crash on a bad directory.
func resolveUIFS(dir string) (fs.FS, string, error) {
	if dir != "" {
		if info, statErr := os.Stat(filepath.Join(dir, "index.html")); statErr == nil && !info.IsDir() {
			return os.DirFS(dir), "disk", nil
		}
		emb, embErr := embeddedUIFS()
		if embErr != nil {
			return nil, "embedded", fmt.Errorf("目录 %q 不可用,且内嵌 UI 加载失败: %w", dir, embErr)
		}
		return emb, "embedded", fmt.Errorf("目录 %q 下未找到 index.html,已回退内嵌 UI", dir)
	}
	emb, err := embeddedUIFS()
	if err != nil {
		return nil, "embedded", err
	}
	return emb, "embedded", nil
}

func init() {
	var err error
	uiFS, err = embeddedUIFS()
	if err != nil {
		panic(err)
	}
	uiFSImmutable = true
}

func main() {
	// -restore-backup <file> 进入离线恢复模式:解压并校验归档后退出,不启动服务。
	if runRestoreCommand(os.Args[1:]) {
		return
	}
	// -snapshot-data <数据目录> <输出目录>:用 VACUUM INTO 生成一致的 SQLite 快照后退出,
	// 供 scripts/backup-data.ps1 在服务运行中安全备份(不需要停服)。
	if runSnapshotCommand(os.Args[1:]) {
		return
	}
	// -no-browser disables auto-opening the admin page on start.
	// -tray runs the server with a system tray icon (no console window).
	// -console keeps a console attached for debugging (see below).
	openBrowser := true
	trayMode := false
	trayExplicit := false
	consoleMode := false
	// -ui-dir <dir> serves the web UI straight from an on-disk directory
	// (development mode: edit CSS/JS, no rebuild). LINNAS_UI_DIR is the
	// environment equivalent; the command-line flag wins when both are set.
	uiDir := os.Getenv("LINNAS_UI_DIR")
	args := os.Args[1:]
	for i := 0; i < len(args); i++ {
		switch arg := args[i]; arg {
		case "-no-browser":
			openBrowser = false
		case "-tray":
			trayMode = true
			trayExplicit = true
			openBrowser = false
		case "-console":
			consoleMode = true
		case "-ui-dir":
			if i+1 >= len(args) {
				log.Printf("参数 -ui-dir 缺少目录值,忽略")
				continue
			}
			i++
			uiDir = args[i]
		default:
			if v, ok := strings.CutPrefix(arg, "-ui-dir="); ok {
				uiDir = v
			}
		}
	}

	// LINNAS_CONSOLE=1 等价于 -console(方便快捷方式 / 计划任务里调试)。
	switch strings.ToLower(strings.TrimSpace(os.Getenv("LINNAS_CONSOLE"))) {
	case "1", "true", "yes", "on":
		consoleMode = true
	}
	// release 版是 windowsgui 子系统程序(双击/托盘启动不弹 CMD 黑窗),默认没有
	// 控制台,stdout/stderr 不可见。开发调试可传 -console(或 LINNAS_CONSOLE=1):
	// 尝试接管启动本进程的父终端,把 stdout/stderr 指回去;没有父控制台(双击、
	// 计划任务)时安静回退,日志仍写入数据目录的 linnas.log。
	consoleAttached := false
	if consoleMode {
		if attachConsole() {
			consoleAttached = true
		} else {
			consoleMode = false
			log.Printf("未能接管父控制台(-console 无效),日志改为写入数据目录")
		}
	}

	// 双击 exe(无命令行参数)启动:隐藏控制台黑窗、自动打开浏览器;托架可用时
	// 同时驻留托盘,方便随时「打开管理界面 / 退出」。从已有终端里启动则保留窗口。
	// LINNAS_QUIET=1 可强制安静启动(给快捷方式 / 计划任务用)。
	forceQuiet := false
	switch strings.ToLower(strings.TrimSpace(os.Getenv("LINNAS_QUIET"))) {
	case "1", "true", "yes", "on":
		forceQuiet = true
	}
	quietLaunch := false
	if !consoleMode && ((len(args) == 0 && !launchedFromTerminal()) || forceQuiet) {
		hideConsoleWindow()
		quietLaunch = true
		if traySupported() {
			trayMode = true
			if len(args) == 0 {
				openBrowser = true // 托盘模式默认不开浏览器,但双击启动仍要跳转网页
			}
		}
	}

	// 数据目录:默认放在 exe 旁的 linnaspro-data/,可用 LINNASPRO_DATA 覆盖。
	// 刻意与上游 LinNAS 的 linnas-data/ 分开,避免两个 exe 落在同一父目录时
	// 互相覆盖 config.json / users.json / index.db。详见 docs/COEXISTENCE.md。
	dataDir := resolveDataDir()
	if filepath.Base(dataDir) == legacyDataDirName {
		log.Printf("数据目录沿用旧版 %s/:%s(迁移步骤见 docs/COEXISTENCE.md §5.2)", legacyDataDirName, dataDir)
	}

	// windowsgui 子系统进程没有控制台,日志只能落盘;控制台子系统构建(
	// go build 不带 -H windowsgui,开发用)仍保留终端输出。文件按 10MB 轮转,
	// 最多保留 3 个备份,避免长期运行把磁盘写满。
	if quietLaunch || guiSubsystem {
		rw := newRotatingWriter(filepath.Join(dataDir, "linnas.log"), 10<<20, 3)
		// 异步批量落盘:每个请求一行访问日志,同步写会让所有请求在同一个
		// rotatingWriter 互斥锁上排队等磁盘(见 asynclog.go)。
		logAsync = newAsyncWriter(rw)
		// 能拿到控制台(-console 接管成功 / 终端启动)时同时输出到终端。
		if consoleAttached || launchedFromTerminal() {
			log.SetOutput(io.MultiWriter(os.Stderr, logAsync))
		} else {
			log.SetOutput(io.MultiWriter(logAsync))
		}
		defer func() { _ = logAsync.Close() }()
		log.Printf("===== %s 启动 (pid %d) =====", Version, os.Getpid())
		if guiSubsystem && !consoleAttached {
			log.Printf("GUI 子系统程序(无控制台):日志写入 %s", filepath.Join(dataDir, "linnas.log"))
		}
	}

	resolvedUIFS, uiSource, uiErr := resolveUIFS(uiDir)
	if uiErr != nil {
		log.Printf("Web UI 回退: %v", uiErr)
	}
	uiFS = resolvedUIFS
	uiFSImmutable = uiSource != "disk"
	if uiSource == "disk" {
		abs, absErr := filepath.Abs(uiDir)
		if absErr != nil {
			abs = uiDir
		}
		log.Printf("Web UI 来源: 磁盘目录 %s", abs)
	} else {
		log.Printf("Web UI 来源: 内嵌")
	}
	if trayMode && !traySupported() {
		log.Printf("当前系统不支持托盘,忽略 -tray")
		trayMode = false
	}

	cfg, err := LoadConfig(dataDir)
	if err != nil {
		log.Fatalf("读取配置失败: %v", err)
	}
	// 崩溃残留的 config.json-*.tmp 随机临时文件:启动时清一次（见 SaveConfig）。
	startupCleanupConfigTmp(dataDir)
	// 用户可在网页里关闭「托盘运行」:静默/开机启动时只跑后台服务,不常驻托盘。
	// 显式 -tray 或终端启动不受影响。
	if trayMode && !trayExplicit && !cfg.Tray {
		trayMode = false
		log.Printf("配置已关闭托盘运行,本次不创建托盘图标")
	}

	// LINNAS_NO_AUTOSTART=1 跳过自启迁移与自愈:供并行体验/副实例使用,
	// 避免副实例改写启动文件夹脚本、抢占正式实例的开机自启。
	if os.Getenv("LINNAS_NO_AUTOSTART") == "1" {
		log.Printf("LINNAS_NO_AUTOSTART=1,跳过开机自启迁移与自愈")
	} else {
		// 品牌改名迁移:linNas 时代的旧启动脚本(linNas-autostart.vbs)迁到新文件名,
		// 避免开机拉起改名前的旧版本 exe;迁移后下面的自愈逻辑会把目标改为当前 exe。
		if autostartMigrateLegacy() {
			log.Printf("已把改名前的开机自启脚本迁移为 %s", autostartFileName)
		}

		// 开机自启自愈:启动脚本里写的是绝对路径,exe 改名或换目录后脚本仍指向旧文件,
		// 重开机就会跑起旧版本。这里发现指向别处就用当前 exe 重写。
		if autostartEnabled() {
			if old, healErr := autostartHeal(); old != "" {
				if healErr != nil {
					log.Printf("开机自启指向 %s(非当前 exe),改写失败: %v", old, healErr)
				} else {
					log.Printf("开机自启原指向旧版本 %s,已更新为 %s", old, autostartExe())
				}
			}
			// 让启动脚本的 -tray 参数与用户设置保持一致。
			if setErr := autostartSetTray(cfg.Tray); setErr != nil {
				log.Printf("同步开机自启托盘设置失败: %v", setErr)
			}
		}
	}

	// 首次运行:自动注册存在的 H:\、I:\ 外置盘,省得手动添加
	if len(cfg.Libraries) == 0 {
		candidates := []struct{ name, path string }{
			{"H盘", `H:\`},
			{"I盘", `I:\`},
		}
		added := false
		for _, c := range candidates {
			if info, statErr := os.Stat(c.path); statErr == nil && info.IsDir() {
				cfg.Libraries = append(cfg.Libraries, Library{
					ID: nextLibID(cfg), Name: c.name, Path: c.path, Enabled: true,
				})
				added = true
				log.Printf("已自动注册存储库: %s (%s)", c.name, c.path)
			}
		}
		if added {
			if saveErr := cfg.SaveConfig(); saveErr != nil {
				log.Printf("保存配置失败: %v", saveErr)
			}
		}
	}

	srv := NewServer(cfg)
	// 操作日志同样走异步落盘,退出前必须 flush,否则最后几条审计会丢。
	defer func() {
		if srv.audit != nil {
			_ = srv.audit.Close()
		}
	}()
	// 播放进度按 2 秒合并落盘,退出前强制 flush,避免正常关闭时丢掉最后几秒进度。
	defer func() {
		if srv.playback != nil {
			_ = srv.playback.flush()
		}
	}()
	// 阅读进度同样按 2 秒合并落盘,退出前强制 flush。
	defer func() {
		if srv.docProgress != nil {
			_ = srv.docProgress.flush()
		}
	}()
	// 书签 / 书单同步数据同样按 2 秒合并落盘,退出前强制 flush。
	defer func() {
		if srv.docSaved != nil {
			_ = srv.docSaved.flush()
		}
	}()
	// 分享访问 / 下载计数同样按 2 秒合并落盘,退出前强制 flush。
	defer func() {
		if srv.shares != nil {
			_ = srv.shares.Close()
		}
	}()
	// 首次启动:没有任何用户且未设置全局访问口令时,创建默认 admin/admin,
	// 并提醒用户尽快修改密码(Web 登录后会自动弹出改密提示)。
	if cfg.Token == "" {
		if created, err := srv.auth.EnsureDefaultAdmin(); err != nil {
			log.Printf("创建默认管理员失败: %v", err)
		} else if created {
			log.Printf("已创建默认管理员账号 admin/admin,请尽快在 Web 端修改密码")
		}
	}
	if srv.space != nil {
		defer func() { _ = srv.space.Close() }()
	}

	// 后台探测硬件编码器,避免首次播放非原生格式时因探测而延迟。
	if ff := findFFmpeg(); ff != "" {
		go pickVideoEncoder(ff)
	}

	// 媒体/文件索引(SQLite,纯 Go 驱动)。失败不影响主功能。
	if ix, ixErr := OpenIndex(dataDir); ixErr != nil {
		log.Printf("打开索引失败(搜索/媒体库降级): %v", ixErr)
	} else {
		srv.index = ix
		defer func() { _ = ix.Close() }()
		// 扫描/对账完成后异步触发内容索引增量入队(不阻塞索引与 HTTP)。
		ix.SetAfterIndex(func() { srv.enqueueContentIndex() })
		go func() {
			time.Sleep(1500 * time.Millisecond)
			if ix.NeedsScan(6 * time.Hour) {
				ix.ScanAll(cfg) // 后台建索引,不阻塞启动
			} else {
				log.Printf("索引较新(%s),跳过启动扫描", ix.lastScanText())
				// 索引较新时也补一次内容索引(可能上次未完成)。
				srv.enqueueContentIndex()
			}
			// 升级到带 EXIF 拍摄时间的索引后,为旧图片补一次 taken_time。
			ix.BackfillTakenTimes(cfg)
		}()
		// 周期性增量对账:发现资源管理器等外部改动(移动/删除/重命名)。
		// 首次延迟,避免与启动全量扫描抢资源(扫描中 Reconcile 会自然跳过)。
		go func() {
			time.Sleep(30 * time.Second)
			for {
				secs := cfg.IndexRefreshSeconds // 运行期可变化,每次重新读取
				if secs <= 0 {
					time.Sleep(30 * time.Second)
					continue
				}
				time.Sleep(time.Duration(secs) * time.Second)
				if cfg.IndexRefreshSeconds <= 0 {
					continue
				}
				ix.ReconcileAll(cfg)
			}
		}()
	}
	// mDNS 广播:手机端可直接发现本机,无需手输 IP。
	if adv := startMDNS(cfg.Port, cfg.DisplayName()); adv != nil {
		defer adv.Close()
		log.Printf("mDNS 广播已启动: %s", mdnsServiceType)
	}
	// UDP 局域网发现(应答 + 周期广播),作为 mDNS 的兜底:部分 Windows 环境
	// 无法绑定 5353,广播能在同网段可靠送达。
	defer srv.startDiscovery()()
	// 后台维护:回收站自动清理 + 转码缓存淘汰 + 过期保险箱会话清理
	srv.startHousekeeping()
	// 异地备份:启用后按间隔自动生成加密归档并轮换旧备份。
	srv.startBackupScheduler()
	// 保险箱后台队列与自动加密:重启后续跑未完成的导入/导出,并把明文补成加密容器。
	srv.vaultTasks.start(srv)
	srv.kickVaultAutoEncrypt()

	addr := srv.ListenAddr()
	// 退出时清空保险箱转码桥留下的明文临时文件(托盘退出与信号退出两条路径都要走)。
	defer transcodeTemps.purgeAll()
	httpSrv := &http.Server{
		Addr:              addr,
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
	}

	ln, err := net.Listen("tcp", addr)
	if err != nil {
		// 托盘/静默启动时没有控制台可看,这种情况多半是「旧版 LinNasPro 还在运行」,
		// 弹个提示,否则用户只看到托盘里还是旧版本、网页也连不上。
		msg := fmt.Sprintf("LinNasPro %s 无法监听 %s:\n%v\n\n通常表示已有一个 LinNasPro 在运行(可能是升级前的旧版本)。\n"+
			"请先在托盘图标上右键「退出 LinNasPro」,或在任务管理器结束旧的 LinNasPro 进程后再启动。", Version, addr, err)
		if trayMode || quietLaunch {
			showErrorBox("LinNasPro 启动失败", msg)
		}
		log.Fatalf("%s", msg)
	}

	// 可选 HTTPS:与 HTTP 并存(老客户端不受影响),客户端首次连接时固定证书指纹(TOFU)。
	var tlsSrv *http.Server
	if cfg.TLSEnabled {
		mat, tlsErr := ensureTLSMaterial(dataDir, tlsHostsFor())
		if tlsErr != nil {
			log.Printf("HTTPS 已启用但证书准备失败: %v(本次仅提供 HTTP)", tlsErr)
		} else {
			srv.tls = mat
			tlsAddr := net.JoinHostPort(cfg.Host, strconv.Itoa(cfg.TLSPortOrDefault()))
			tlsSrv = &http.Server{
				Addr:              tlsAddr,
				Handler:           srv.Handler(),
				ReadHeaderTimeout: 10 * time.Second,
				IdleTimeout:       120 * time.Second,
				TLSConfig:         mat.serverTLSConfig(),
			}
			if tln, lerr := net.Listen("tcp", tlsAddr); lerr != nil {
				log.Printf("HTTPS 端口 %s 监听失败: %v(本次仅提供 HTTP)", tlsAddr, lerr)
				tlsSrv = nil
			} else {
				go func() {
					if err := tlsSrv.ServeTLS(tln, "", ""); err != nil && err != http.ErrServerClosed {
						log.Printf("HTTPS 服务异常: %v", err)
					}
				}()
				log.Printf("HTTPS 已启用: https://%s:%d/", primaryIP(), cfg.TLSPortOrDefault())
				log.Printf("  证书指纹(SHA-256): %s", mat.FingerprintColon)
				log.Printf("  证书覆盖: %v", mat.Hosts)
			}
		}
	} else {
		log.Printf("HTTPS 未启用(配置 tlsEnabled=true 可开启,见 docs/TLS.md)")
	}

	// Print local IPs so the phone can be pointed at one.
	log.Printf("%s 启动", cfg)
	log.Printf("配置目录: %s", dataDir)
	for _, ip := range localIPs() {
		log.Printf("  手机浏览器访问: http://%s:%d/", ip, cfg.Port)
	}
	log.Printf("  手机配对(二维码页): http://%s:%d/pair", primaryIP(), cfg.Port)
	// 服务端不解耦 HTTP/TLS：把边界说清楚,避免用户直接把端口映射到公网。
	log.Printf("  安全提示: 以上地址为 HTTP 明文,请仅在可信局域网或 Tailscale 内使用;如需公网访问,请通过 HTTPS 反向代理,不要直接暴露该端口")
	if len(cfg.Libraries) == 0 {
		log.Printf("尚未注册存储库,请打开管理界面添加 H:\\ I:\\ 等目录")
	}
	if openBrowser {
		url := "http://127.0.0.1:" + strconv.Itoa(cfg.Port) + "/ui/"
		log.Printf("正在打开管理界面: %s", url)
		go openInBrowser(url)
	}
	if trayMode {
		hideConsoleWindow()
	}

	go func() {
		if err := httpSrv.Serve(ln); err != nil && err != http.ErrServerClosed {
			log.Fatalf("HTTP 服务异常: %v", err)
		}
	}()

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, os.Interrupt, syscall.SIGTERM)
	// 自更新/回滚成功后由更新接口触发优雅退出，交给后台 PowerShell 助手完成 exe 替换并重启。
	updateExit := make(chan struct{}, 1)
	requestAppExitFunc = func() {
		select {
		case updateExit <- struct{}{}:
		default:
		}
	}

	if trayMode {
		// 托盘模式:主线程跑 systray 的消息循环(Win32 要求),HTTP 服务跑在后台
		// goroutine 里;托盘菜单点「退出」或收到系统信号都通过 shutdown 通道收尾。
		shutdown := make(chan struct{})
		var once sync.Once
		finish := func() { once.Do(func() { close(shutdown) }) }
		go func() {
			select {
			case <-stop:
			case <-updateExit:
			}
			finish()
		}()
		runTray(trayOptions{
			URL:      "http://127.0.0.1:" + strconv.Itoa(cfg.Port) + "/ui/",
			DataDir:  dataDir,
			Version:  Version,
			Port:     cfg.Port,
			Shutdown: finish,
		})
		<-shutdown
		log.Printf("正在关闭...")
		shutdownHTTP(httpSrv)
		if tlsSrv != nil {
			shutdownHTTP(tlsSrv)
		}
		return
	}

	select {
	case <-stop:
	case <-updateExit:
	}
	log.Printf("正在关闭...")
	shutdownHTTP(httpSrv)
	if tlsSrv != nil {
		shutdownHTTP(tlsSrv)
	}
}

// shutdownHTTP 优雅关闭 HTTP 服务:最多等待 30 秒让在途请求完成,
// 超时或失败时再强制关闭,保证进程能正常退出。
func shutdownHTTP(srv *http.Server) {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	if err := srv.Shutdown(ctx); err != nil {
		log.Printf("HTTP 优雅关闭失败: %v,改为强制关闭", err)
		if closeErr := srv.Close(); closeErr != nil {
			log.Printf("HTTP 强制关闭失败: %v", closeErr)
		}
		return
	}
	log.Printf("HTTP 服务已关闭")
}

// localIPs lists non-loopback IPv4 addresses of this machine.
func localIPs() []string {
	var out []string
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return out
	}
	for _, a := range addrs {
		if ipnet, ok := a.(*net.IPNet); ok && !ipnet.IP.IsLoopback() {
			if v4 := ipnet.IP.To4(); v4 != nil {
				out = append(out, v4.String())
			}
		}
	}
	return out
}

// openInBrowser opens url in the default browser (best effort, never fatal).
func openInBrowser(url string) {
	// Give the HTTP server a moment to accept connections.
	time.Sleep(300 * time.Millisecond)
	var err error
	switch runtime.GOOS {
	case "windows":
		c := exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
		c.SysProcAttr = hiddenProcAttr()
		err = c.Start()
	case "darwin":
		err = exec.Command("open", url).Start()
	default:
		err = exec.Command("xdg-open", url).Start()
	}
	if err != nil {
		log.Printf("自动打开浏览器失败(%v),请手动访问 %s", err, url)
	}
}
