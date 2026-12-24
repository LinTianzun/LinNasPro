<img src="docs/brand/linNasPro-logo-256.png" width="112" align="right" alt="LinNasPro 图标" />

# LinNasPro

局域网内的「本地云盘 / NAS」方案：一台 Windows PC 挂载外置硬盘跑服务端，手机在家连同一 WiFi 即可像云盘一样上传、浏览、下载，并在线播放视频。全程局域网直连；可选通过 Tailscale 远程访问，不需要公网 IP 或端口映射。

> **项目渊源**：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**——在保留原版「局域网本地云盘 + 单 exe 服务端 + Android 客户端」核心能力的基础上，服务端持续完善（增量索引 / 存储分析 / 安全与分享增强等），Web 管理端重写为 Vue 3 版本，Android 端渐进式现代化（分层 + 状态机 + Jetpack Compose 试点）。仓库历史保留原版提交，原版仓库地址见上。

> 当前组件版本：Windows 服务端 **2.0.65**；Android 客户端 **2.4.146**（`versionCode` 357）；Web 管理端 **2.5.124**（Vue 3 + Vite + TS 重构版,已切换为内嵌 UI）。组件独立演进，版本号不要求一致。发布说明见 [RELEASING.md](RELEASING.md)。

## 组成

| 模块 | 技术栈 | 说明 |
|---|---|---|
| PC 服务端 | Go（标准库 `net/http`，单文件 exe，Web UI 嵌入） | 文件 API、WebDAV、Range 流式播放、16MB 分块上传、SQLite 媒体索引（增量更新 + 定时自动对账）、文件名/文件夹/正文 FTS5 搜索、ffmpeg 按需转码（硬编探测 + seek 缓存）、存储空间分析（趋势 / 磁盘健康 / 大文件 / 重复 / 巡检 / 自动整理）、合集、媒体库排除、AES-256-GCM 隐私保险箱、多用户与登录防爆破、设备管理、活跃会话、分享、音乐、Zip 打包与预览解压、对话空间、网络唤醒（WoL）、Tailscale 等 |
| Android 客户端 | Kotlin 原生 + Media3/ExoPlayer + OkHttp | 局域网自动发现、浏览/上传/下载、内置播放器（PiP/选集/兜底）、离线缓存（多段下载）、统一传输中心、相册自动备份、保险箱、合集、设备管理、告警中心、存储分析、正文搜索、对话空间、多用户、生物识别、版本检查 |
| Web 管理端 | Vue 3 + Vite + TypeScript（源码 `web/`,构建产物经 `//go:embed` 内嵌 exe） | 全部视图:总览仪表盘、文件浏览（多选/拖拽/分块上传/Zip 与解压）、媒体库与合集、视频播放器（续播/字幕/倍速/PiP/浮窗）、音乐页、全局搜索（文件名/文件夹/正文）、回收站、保险箱、分享、存储空间七页签、设备、远程访问、手机连接、操作日志、设置、用户/会话管理、对话空间;六主题与 Android 端同源 |

## 目录结构

```
android/    Android 客户端（Kotlin，Gradle 工程）
server/     Go 服务端与 Web UI
web/        Web 管理端（Vue 3 + Vite + TypeScript，已切换为内嵌 UI）
docs/       截图与文档
shots/      各版本界面预览截图
release/    各版本 APK 与版本化服务端构建产物
PLAN.md     方案与里程碑
CHANGELOG.md 版本变更日志
AGENTS.md   AI / 协作开发约定（构建、测试、规范）
docs/ARCHITECTURE.md 架构说明
docs/COEXISTENCE.md 与上游 LinNAS 共存规范（端口 / 发现标识 / 数据目录 / 图标）
docs/FEATURE_ROADMAP.md 后续功能方向与对话空间构想
RELEASING.md Windows 构建、校验与发布流程
DATA_BACKUP.md 应用数据备份与恢复
ANDROID_TESTING.md Android 测试与真机验收
```

## 核心特性

- **Range 流式播放**：`206 Partial Content`，拖动进度条、按需转码（AVI/RMVB/FLV 等老格式走 ffmpeg 边转边发）
- **分块上传 + 断点续传**：16MB 分块，失败只重传该块，按服务端偏移校验、完成前核对声明大小
- **媒体库**：SQLite 索引（文件增删改后**增量更新**，并按可配置间隔**自动对账**发现资源管理器等外部改动）、全局搜索、缩略图（ffmpeg 抽帧）
- **存储空间分析**：库占用概览、大文件 Top N、重复文件候选（按大小分组 + 抽样哈希判定，**人工确认后**才移入回收站）
- **媒体库排除**：存储库内的文件/文件夹可标记「不在媒体库展示」，不影响文件浏览、搜索与访问
- **局域网发现**：mDNS 广播 + 配对二维码，无需手输 IP
- **多用户与角色权限 / 登录防爆破（连续失败锁定）/ 活跃会话查看与吊销 / 操作日志 / 可设密码和有效期的分享链接**
- **隐私保险箱（AES-256-GCM 静态加密）/ 回收站（可设保留天数自动清理）/ 存储库排除目录 / 设备管理**
- **在线音乐播放器**：渐变唱片界面、播放列表、进度拖动、自动连播
- **文件夹 Zip 打包下载**：多选或整个文件夹服务端流式打包
- **网络唤醒（Wake-on-LAN）**：记录主机 MAC，一键发送唤醒包
- **相册自动备份**（Android，WorkManager 增量备份）
- **自动异地备份**：按间隔把应用状态打包为可选 AES-256-GCM 加密的单个归档，写入本机 / 外置盘或 SMB 共享，按份数自动轮换；失败进告警中心，支持恢复演练与离线恢复命令
- **可选远程访问**：通过 Tailscale，不开放公网端口
- **WebDAV**：按存储库挂载，可供兼容客户端访问；权限继承现有账号与存储库设置

## 快速开始

**服务端（Windows）**

```bat
cd server
go build -o linNasPro-server.exe .
.\linNasPro-server.exe
```

也可直接用 `server/启动LinNasPro.bat` 一键启动并自动打开浏览器（默认端口 52780）。详见 `server/README.md`。

**Android**

用 Android Studio / Gradle 打开 `android/` 构建 `app`，或直接安装 `release/` 下的 APK。详见 `android/README.md`。

## 部署与安全边界

LinNasPro 默认通过 **HTTP 明文**在局域网提供服务（Android 的 `usesCleartextTraffic` 也是为同一 WiFi 直连），账号密码、会话 Token 与文件内容在传输中不加密。

- **仅在可信局域网或 Tailscale 私有网络中使用**；不要把 HTTP 端口直接映射 / 转发到公网。
- 如需公网访问，请在服务端前加 **HTTPS 反向代理**（Nginx / Caddy 等），保留 `X-Token` 鉴权与角色权限；不要把服务端本身当成 TLS 终点。
- 不要通过关闭客户端证书校验来解决 HTTPS 问题。
- 首次登录后立即修改默认 `admin/admin` 密码；Web 端已提示 `mustChangePassword`，Android 请同样尽快改密。
- Web 管理端的 HTML 文档已下发 CSP（`script-src 'self'` 等），但它不能替代网络层防护。

## 当前状态

- **Web 管理端 2.5.75（Vue 3 重构版，已切换）**：全部视图交付并与旧版功能对齐——文件浏览（多选/拖拽/分块上传/16 MiB 分片/Zip 打包与预览解压）、媒体库与合集、视频播放器（断点续播/字幕/倍速/画中画/可拖动浮窗/键盘快捷键）、音乐页（收藏/三态循环/睡眠定时/迷你播放器）、全局搜索（文件名/文件夹/正文高亮，Ctrl+K）、回收站、隐私保险箱（站内播放/看图）、分享管理、总览仪表盘、存储空间七页签、设备、远程访问、手机连接、操作日志、系统设置（含用户管理、异地备份）、活跃会话与对话空间（SSE 实时推送、消息搜索与定位、引用回复、失败重试、音视频附件站内播放、文件浏览分享到对话空间、按设备已读、入口未读角标、占用统计、保留策略与确认清理）；搜索支持名称 / 时间 / 大小排序、最近搜索与「仅 PDF」；存储空间支持类型下钻、预计写满、建议操作与库健康。1.2–1.8.0 追加：FTS5 全文搜索、键盘快捷键与 Ctrl/Shift 多选、设备改名/禁止/踢下线、合集与跨库挑选、存储空间与传输页完善、对话空间、ZIP 预览与安全解压、登录闲置锁定默认 7 天。hash 路由、`X-Token` 头鉴权、六主题 token 与 Android DESIGN.md 同源、自研组件库；P5 切换与 CI `web-build`（Vitest + vue-tsc + Vite）均已就绪，构建产物输出到 `server/ui/dist`。后续重构规划见 [docs/WEB_MODERNIZATION_PLAN.md](docs/WEB_MODERNIZATION_PLAN.md)。
- **Windows 服务端 2.0.14**：文件管理、媒体索引（增量更新 + 定时自动对账外部改动）、播放/转码（硬件编码探测 + 转码缓存上限）、多用户与登录防爆破、活跃会话管理、分享（次数上限/单次/批量撤销/访问统计）、Tailscale 远程访问、WebDAV、在线音乐播放器、Zip 打包与预览解压、网络唤醒（WoL）、回收站按天自动清理、媒体库排除；**总览仪表盘与侧栏分组**；**存储空间分析**（容量趋势 / 磁盘健康 / 空间告警 / 大文件 / 重复文件 / 校验巡检 / 自动整理）；**文件名、文件夹、正文与 FTS5 全文搜索**（含 PDF 正文索引与结果排序）；**合集**（跨库挑选、按账号隔离）；**跨设备播放进度**；**设备归并与设备管理**（改名 / 禁止 / 踢下线）；**对话空间**（独立 `space.db`，文字与附件，按 `seq` 游标同步，按账号 / 设备已读与未读统计，配额 / 单文件上限 / 保留期及账号内清理，数据库与附件纳入备份恢复，支持消息搜索、引用回复、SSE 实时推送与存储库文件链接分享）；**自动异地备份**（定时快照应用状态，可选 AES-256-GCM 加密，写到本机 / 外置盘或 SMB 共享，保留轮换、失败告警、恢复演练与离线恢复命令）；**阶段 A–D 加固**（AES-256-GCM 保险箱、优雅关闭、日志轮转、请求 ID、路由表鉴权校验、上传 16 MiB 分块与 `.part` 句柄常驻、多段下载、WAL checkpoint）；**视频画质增强（2.0 门面）**：统一清晰度档位（`profiles.json` 可配、admin 管理、非 admin 脱敏）、Web/Android 手动切档（保进度）、Web CSS 滤镜本地预览（不落盘）、转码参数化 + v3/v4 缓存 key 隔离、传统锐化。品牌 LinNasPro 自 1.8.6 起，数据目录与协议常量保持零迁移。
- **Android 2.4.102**：文件/媒体/传输/设置、扫码配对、离线缓存（多段下载）、相册备份、保险箱（AES 容器、长按多选、目录导入、下载存系统下载目录）、回收站、分享与多用户登录、操作日志；统一传输中心（下载/ZIP 暂停续传·重试·取消，速度独立显示）、文件长按批量选择与移入保险箱、生物识别、版本检查、收藏/最近/搜索历史与筛选、B 站式播放器（选集抽屉/手势/倍速/字幕/睡眠定时/画中画/错误兜底）、媒体库按文件夹分组、合集、设备管理、告警中心、存储分析只读页、正文搜索、对话空间（SSE 实时推送、消息搜索与定位、引用回复、失败重试、音视频附件站内播放、文件分享到对话空间、15 分钟后台 / 锁屏通知、系统分享面板接入、按设备已读、设置入口未读角标、用量 / 策略查看与确认清理）；十套主题（5 深 + 5 浅，播放页深色纯黑 / 浅色皮肤）。1.8.17–1.8.34 追加：服务端版本清单使 App 内检查更新可用、包名 `com.linnaspro.app`、播放进度跨设备同步、release 签名与 CI 发布、传输并行与 16 MiB 分片、上传限速开关（默认不限速）、备份目录偏好持久化、设备去重与在线状态、保险箱后台导入/导出任务进度、进程重启后上传续传。当前进行**渐进式现代化**：Phase A 状态机与 Phase B Compose 主题映射已落地（A3b 仍在拆分文件/设置 Tab）。
- **仍未实现**：国际化（i18n）及对话空间后续演进（多人会话、安全审计、iOS / 公网访问），见 [docs/FEATURE_ROADMAP.md](docs/FEATURE_ROADMAP.md)。**已交付**（此前曾列本项、现已完成）：上传收集箱、通知与首次启动向导、TAR/GZIP 解压、对话空间 MVP 与 P0（备份恢复、按设备未读、配额 / 保留期 / 清理）、P1（消息搜索、引用回复、失败重试、SSE 推送、音视频站内播放）及文件分享 / Android 后台通知；ZIP 预览与安全解压、对话空间功能细节见上文三端状态。优先级与验收见 [docs/ROADMAP_BACKLOG.md](docs/ROADMAP_BACKLOG.md)。

详细历史与路线图见 [PLAN.md](PLAN.md)；变更日志见 [CHANGELOG.md](CHANGELOG.md)；架构说明见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)；**与上游 LinNAS 的共存规范（端口 / 发现标识 / 数据目录 / 图标）见 [docs/COEXISTENCE.md](docs/COEXISTENCE.md)**；开发约定见 [AGENTS.md](AGENTS.md)；构建发布见 [RELEASING.md](RELEASING.md)；应用数据备份与恢复见 [DATA_BACKUP.md](DATA_BACKUP.md)；Android 自动化测试与真机验收见 [ANDROID_TESTING.md](ANDROID_TESTING.md)。
后续功能候选与“对话空间”构想见 [docs/FEATURE_ROADMAP.md](docs/FEATURE_ROADMAP.md)。

## 品牌与图标

<img src="docs/brand/linNasPro-logo-64.png" width="48" align="left" alt="LinNasPro" />

同一张源图贯穿三端：`server/assets/app-icon.png`（1536×1536 原图）→ 托盘/窗口图标 `server/assets/linNasPro.ico`、Android 启动图标 `android/app/src/main/res/mipmap-*/ic_launcher*.png`、Web favicon `web/public/favicon.png`、README 标识 `docs/brand/linNasPro-logo-256.png`。

- 重新生成 ico 与各尺寸：`cd server && go run ./tools/genicons -from assets/app-icon.png -out assets/linNasPro.ico -png preview.png`
- 重新生成 exe 资源对象（改过 ico 后必须做，否则 exe 图标不更新）：`cd server && go run ./tools/genrsrc -ico assets/linNasPro.ico -out rsrc_windows_amd64.syso`
- 图标与上游 LinNAS 必须保持区分，见 [docs/COEXISTENCE.md](docs/COEXISTENCE.md)。
