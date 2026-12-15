﻿# LinNasPro 架构说明

> 更新：2026-12-15。当前版本：Windows 服务端 1.18.98；Android 2.4.84（versionCode 295，包名 com.linnaspro.app）；Web 管理端 2.5.60（Vue 3 版，已切换为内嵌 UI）。
> **项目渊源**：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**，在原版 Go 服务端 + Kotlin 客户端基础上持续完善并重写 Web 管理端。
> 本文描述**现状**；里程碑与版本演进见 [PLAN.md](../PLAN.md)，后续候选见 [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md)。

## 1. 目标与约束

- 一台 Windows PC 挂载外置机械硬盘（如 `H:\`、`I:\`）运行服务端；Android 手机在同一 WiFi 下像本地云盘一样上传 / 浏览 / 下载、在线播放视频；浏览器可做管理端。
- 全程局域网直连，不依赖公网 / 云；数据保留在本地磁盘，盘上文件不被改名或打包。
- 可选通过 Tailscale 远程访问（不开放公网端口）。
- 服务端编译为**单个 exe**、无运行时依赖（含内嵌 UI 与纯 Go SQLite 驱动），可双击运行。

## 2. 总体架构

```
[Android App]         [任意浏览器 PC / 手机]
      \   HTTP REST / WebDAV         /
       \                            /
        [Windows 服务端 linNasPro-server(.exe)]
         ├─ 内嵌 Web UI（//go:embed ui）
         ├─ REST API（/api/*）+ 分享页（/s/{id}）+ 配对页（/pair）+ WebDAV（/dav/<lib>/）
         ├─ SQLite 索引（index.db，WAL）
         ├─ 对话空间（space.db + space/files/，独立于索引）
         ├─ 缩略图 / 转码缓存（thumbs/、transcode/）
         └─ mDNS 广播 + UDP 52781 发现
                |
      [H盘] [I盘] ... 存储库（原始文件；保险箱 .linNasVault；回收站 .linNasTrash）
```

- 通信全部走 HTTP：App 与浏览器共用同一套 REST API；少量 UDP / mDNS 用于局域网发现。
- 写操作经中间件链鉴权与审计：`withToken → auditLog → recordDevice → logRequests`。

## 3. Windows 服务端（Go）

- 技术：Go 1.27，`net/http` 标准库；SQLite 使用 `modernc.org/sqlite`（纯 Go，无 CGO）；托盘 `github.com/getlantern/systray`；二维码 `github.com/skip2/go-qrcode`；mDNS `golang.org/x/net`。
- 启动（`server/main.go`）：解析 `-no-browser / -tray / -ui-dir`；数据目录默认 exe 同级 `linnaspro-data`（旧版 `linnas-data` 仅在新目录不存在时沿用；`LINNASPRO_DATA` / `LINNAS_DATA` 覆盖，规则见 `server/datadir.go`）；首次运行自动注册存在的 `H:\`、`I:\`；后台启动索引扫描、增量对账、mDNS / UDP 发现、housekeeping（回收站 / 转码缓存 / 保险箱会话清理）。
- Web UI 以 `//go:embed ui` 内嵌 `ui/dist`；`-ui-dir` / `LINNAS_UI_DIR` 可切换到磁盘目录（开发免重建）。

### 3.1 主要源文件（`server/`）

| 文件 | 职责 |
|---|---|
| `main.go` | 启动、参数、数据目录、UI embed / 回退、自动注册库、后台任务启动、托盘 |
| `config.go` / `config_store.go` | `Config` / `Library` 定义与持久化；`Version`、默认端口 52780 |
| `store.go` | 虚拟路径 `/libN/...` 解析与**防穿越**、库内路径换算、名称校验、排除 / 隐藏目录过滤 |
| `api.go` | 路由注册、中间件链、`Server` 结构、通用处理器 |
| `security.go` | 用户 / 会话（pbkdf2 120000 轮）、自动锁定、角色 `authorize`、审计日志、分享链接与分享页 |
| `index.go` / `api_index.go` | SQLite 索引（全量扫描、`UpdatePaths` 增量、`ReconcileAll` 对账）、搜索 / 媒体查询 |
| `upload.go` | 分块上传（16 MiB）会话、断点续传、常驻 `.part` 句柄、偏移 / 声明大小校验、冲突 / 回滚 |
| `media.go` / `subtitle.go` / `transcode.go` / `info.go` | 缩略图抽帧；字幕列表 / 转 WebVTT；ffmpeg 按需转码与缓存；ffprobe 详情 |
| `vault*.go` | 隐私保险箱：`.lvault` AES-256-GCM 容器（64KB 分块 / 信封密钥 / 文件名加密 / Range 解密）、旧数据接管、导入导出后台任务（`vault_tasks.json`）、缩略图内存解密 |
| `space.go` | 对话空间：同账号 Web/Android 收件箱，文字与附件、引用回复、消息搜索、`seq` 游标分页、设备来源与别名、按账号 / 设备已读游标与未读统计、配额与单文件限制、保留期及账号内清理、孤立附件 24h 回收、存储库文件链接分享（`vpath`，不复制不占配额）；`space.db` + `space/files/` |
| `space_events.go` | 对话空间 SSE：按账号广播 message / delete，心跳与 catchup，连接断开自动退出 |
| `zip_extract.go` | ZIP 只读预览与安全解压（路径穿越 / 设备名 / 压缩炸弹防护，后台任务与取消） |
| `collections.go` | 合集：跨库文件/文件夹条目、按账号保存、媒体解析时绕过 MediaHide |
| `routes.go` / `logrotate.go` / `thumbsched.go` / `iolimit.go` | 集中路由表与鉴权一致性校验、10MB×3 日志轮转、缩略图调度（单飞 / 失败缓存）、后台 IO 限流 |
| `trash.go` | 回收站（`.linNasTrash` + `.meta`，恢复 / 彻底删除 / 清空 / 按天清理 / 缩略图） |
| `fsops.go` / `size.go` / `disks.go` | 目录选择器 / 盘符枚举、移动 / 复制 / 改名 / 删除、目录递归大小、磁盘剩余 |
| `analysis.go` | 存储空间分析：概览、大文件 Top N、重复文件候选（后台抽样哈希，人工确认后删除） |
| `media_hide.go` | 「不在媒体库展示」路径的增删查（仍索引、仍可访问） |
| `trend.go` | 存储增长趋势：`storage_snapshots` 按小时快照 + `GET /api/storage/trend`（7/30/90 天，SVG 面积图） |
| `disk_health.go` | 磁盘健康：Windows `Get-PhysicalDisk`/`Get-Volume`，5 分钟缓存，`GET /api/disks/health`（非 Windows → supported:false） |
| `alerts.go` | 空间告警存储：`alerts.json` 触发 / 恢复 / 已读，`GET /api/alerts`、`POST /api/alerts/ack` |
| `patrol.go` | 校验巡检（`file_sig` 表）：quick（大小 + 首尾 64KB 抽样 SHA-256）/ deep（全文件 SHA-256，~20MB/s 限速）签名比对，单飞可取消，只报告不修改；`POST /api/storage/patrol/{start,cancel}`、`GET /api/storage/patrol/{status,last}` |
| `overview.go` | 总览仪表盘数据：`GET /api/overview`（库容量、全库与类型统计、索引 / 回收站 / 分享 / 设备、近期活动、空间与索引告警） |
| `content.go` | 正文索引与内容搜索：`content` / `content_meta` 表、后台抽取 worker（并发 2、300ms 软超时、可取消、单文件 ≤2MB、文本截断 1MB、UTF-8 优先 / GB18030 兜底）、`GET /api/search/content`（命中片段高亮）、`GET /api/content/status` |
| `organize.go` | 自动整理规则：规则 CRUD（`organize.json`）、`POST /api/organize/preview`（只读预览）、`/run`（单飞执行，`os.Rename`、同名加序号、跨库/只读/保险箱/回收站/排除目录跳过、上限 5000、journal jsonl、完成后 `Index.UpdatePaths`）、`/undo`（按 journal 倒序回搬）、`/jobs`（最近 50 条）；全部接口 admin only，不删除文件 |
| `playback.go` | 跨设备播放进度：按账号保存到 `DataDir/playback.json`（临时文件 + rename 原子写、每账号上限 1000 条、进度过前或接近结尾自动删除），`GET /api/playback?vpath=`、`POST /api/playback`、`GET /api/playback/recent`；任何登录角色（含 viewer）可读写自己的进度 |
| `webdav.go` | WebDAV 服务（`/dav/<库ID>/`，继承账号 / 只读，敏感目录不可访问） |
| `zip.go` | 文件夹 / 多选服务端流式 Zip 打包 |
| `wol.go` | 网络唤醒主机管理与 magic packet |
| `mdns.go` / `pair.go` / `paircode.go` | mDNS 广播 `_linnaspro._tcp.`、UDP 52781 发现 / 广播、配对 JSON / 二维码 / 配对页；配对码池（短时效、单次使用、绑定签发者角色）与 `POST /api/pair/claim` |
| `tailscale.go` / `hotspot.go` | Tailscale 状态与 serve；Windows 移动热点（WinRT）辅助未同网时配对 |
| `autostart.go` / `tray*.go` | 开机自启、系统托盘（Windows / 其它平台构建变体） |
| `housekeeping.go` | 周期维护：回收站按天清理、转码缓存淘汰、过期保险箱会话、对话空间孤立附件与全账号保留期清理 |
| `backup.go` | 异地备份：状态清单收集、SQLite `VACUUM INTO` 快照、tar.gz + 可选 AES-256-GCM 分块加密、原子落盘、保留轮换、历史与定时调度、失败告警、恢复演练 |
| `backup_restore.go` | 离线恢复命令 `-restore-backup`：解密校验后解压到新目录，避免覆盖运行中的数据 |
| `app_update.go` | `GET /api/app/version`、`GET /api/app/apk`（来源 `release/android-version.json` 与 APK，防穿越） |
| `settings.go` / `devices.go` / `util.go` / `icon_windows.go` | 设置读写、设备记录、工具、Windows 图标 |

### 3.2 API 概览（`/api/*`，`X-Token` 头鉴权；GET/HEAD 另认 HttpOnly Cookie）

> **三种凭据的边界**：① 写操作（POST/PUT/DELETE）**必须**带 `X-Token` 头；② GET/HEAD 可带 `X-Token`，也可只靠登录下发的 HttpOnly Cookie `linnas_media`（`Path=/api/`、`SameSite=Strict`）——`<video src>` / `<img src>` / `<a download>` 这类浏览器直链带不了自定义头，Web 端已改为完全依赖它，令牌不再进 URL；③ `?token=` 仅为兼容外部播放器与旧书签保留，Web 端不再生成。Cookie 不对写操作生效，因此不引入 CSRF 风险。

- 文件：`ls`、`raw`、`stream`、`thumb`、`upload/{init,chunk,complete,abort,status}`、`mkdir`、`rename`、`move`、`copy`、`delete`、`zip`、`zip/list`、`zip/extract`、`size`、`info`
- 媒体 / 索引：`search`（`type=file|dir|all`）、`search/content`、`content/status`、`media`、`index/status`、`index/refresh`（仅管理员）、`reindex`（仅管理员）、`subtitle`、`subtitle/content`
- 合集 / 对话空间：`collections`（CRUD + entries + media）、`space/messages`、`space/messages/delete`、`space/share`（存储库文件链接分享）、`space/attachment`、`space/attachments/save`、`space/upload/init`、`space/events`（SSE）、`space/status`、`space/read`、`space/cleanup`
- 异地备份（仅管理员）：`system/backup/status`、`system/backup/run`、`system/backup/verify`
- 自动整理：`organize/rules`（GET/POST/PUT/DELETE）、`organize/preview`、`organize/run`、`organize/undo`、`organize/status`、`organize/cancel`、`organize/jobs`（全部 admin only；规则存 `organize.json`，作业 `organize/jobs.json`，日志 `organize/journal-<jobID>.jsonl`）
- 存储库 / 磁盘：`libs`（GET / POST / DELETE / update / media-hide）、`fs/dirs`、`disks`
- 安全 / 账号：`auth/{login,logout,me,status,sessions,revoke}`、`users`（+password / update）、`audit`、`devices`（+update / kick）、`shares`、`share/{id}`、`share/{id}/raw`、`backup/prefs`
- 保险箱：`vault/{status,setup,unlock,lock,ls,raw,upload,delete,mkdir,import,export,rename,move,copy,info,zip,tasks,task,改密}`
- 回收站：`trash`、`trash/{restore,delete,empty,thumb}`
- 其它：`health`、`settings`（GET 任意登录角色，绝对路径字段仅管理员可见）、`pair`（公开，无凭据）、`pair/qr`（公开，无凭据二维码）、`pair/qr/connect`（**需登录**，二维码内含短时效配对码）、`pair/claim`（公开，用配对码换会话）、`qr`、`remote`、`remote/serve`、`hotspot`、`autostart`、`app/version`、`app/apk`、`wol`、`wol/send`、`maintenance/cleanup`、`system/open`（仅管理员）、`overview`、`playback`、`playback/recent`、`storage/{summary,large,duplicates,duplicates/scan,trend}`、`disks/health`（可 `?lib=` 按存储库过滤）、`alerts`、`alerts/ack`、`storage/patrol/{start,status,cancel,last}`
- 非 `/api`：`/pair`（配对页）、`/s/{id}`（分享页）、`/dav/<lib>/`（WebDAV）、`/ui/`（管理端）

### 3.3 鉴权与权限

- 无用户且无全局口令：局域网开放（原单用户模式）。
- 设了全局访问口令：视为 `admin`。
- 创建用户后进入多用户模式，需登录拿会话 token；会话闲置超 `idleLockMinutes`（默认 30）视为自动锁定。
- 角色：`admin` 全通；`user` 可读写文件但不能改 settings / libs / users / audit 等；`viewer` 只读（保险箱解锁 / 上锁、上报本人当前设备的对话已读游标除外）。
- 登录防爆破：按「用户名 + IP」计失败，连续 5 次锁定 30s 起、指数退避封顶 15min，返回 `429` + 剩余秒数并入审计。

## 4. Android 客户端（Kotlin）

- 技术：Kotlin 原生 + Media3/ExoPlayer（播放）+ OkHttp（网络 / 分块上传）；`minSdk 24 / targetSdk 34 / compileSdk 34`；`applicationId com.linnaspro.app`。
- 界面：底部 4 Tab（文件 / 媒体 / 传输 / 设置）+ 顶部连接状态 / 搜索 / 面包屑；主体仍是 **XML 布局 + 代码动态视图**，渐进式现代化中已引入 Jetpack Compose（六主题映射 `compose/LinNasComposeTheme.kt` + `LinNasTheme.kt` 运行时解析 XML 属性，WolActivity 为 Compose 试点）；设计规范见 [DESIGN.md](../DESIGN.md)。
- 分层（进行中）：`data/NasRepository.kt`（网络仓库层）、`domain/`（连接 / 文件 / 媒体 / 设置状态机，纯 Kotlin 可单测）、`transfer/`（传输装配）、`compose/`（Compose 主题），均不依赖 Android 视图，配 JVM 单测。

主要类（`android/app/src/main/java/com/linnaspro/app/`）：

| 类别 | 文件 |
|---|---|
| 主界面 / 导航 | `MainActivity.kt`、`ScreenScaffold.kt`、`LinNasProApp.kt`（全局崩溃捕获 → `crash.txt` + `CrashActivity`） |
| 连接 / 发现 | `Discovery.kt`（UDP 52781 + /24 扫描）、`MdnsDiscovery.kt`（NsdManager）、`QrCode.kt`、`LoginActivity.kt`、`LinNasProClient.kt`、`Models.kt` |
| 文件 / 媒体展示 | `FileListAdapter.kt`、`FileGridAdapter.kt`、`MediaGridAdapter.kt`、`FileFilters.kt` |
| 播放 | `PlayerActivity.kt`（ExoPlayer、手势、倍速、字幕、睡眠定时）、`PlaybackStore.kt`、`PlaybackProgressPolicy.kt` |
| 传输 / 离线 | `upload/UploadService.kt`、`transfer/TransferService.kt`、`TransferStore.kt`、`Downloads.kt`、`OfflineDownloader.kt`、`OfflineDownloadProtocol.kt`、`OfflineStore.kt` |
| 保险箱 / 安全 | `VaultActivity.kt`、`BiometricGate.kt`（BiometricPrompt / FingerprintManager + Keystore AES/GCM） |
| 管理页 | `SessionsActivity.kt`、`UserAdminActivity.kt`、`MaintenanceActivity.kt`、`LibraryAdminActivity.kt`、`WolActivity.kt`、`SharesActivity.kt`、`TrashActivity.kt`、`AuditActivity.kt`、`VersionCheckActivity.kt` |
| 对话空间 | `SpaceActivity.kt`（SSE + 轮询兜底、消息搜索 / 引用 / 重试 / 音视频播放、按设备已读上报、用量与策略查看、二次确认清理）；`space/SpaceNotify.kt`（WorkManager 15 分钟后台通知，可设置关闭）；`MainActivity.kt` 设置入口未读角标、文件分享到对话空间与前台节流刷新 |
| 偏好 / 主题 | `ThemeStore.kt`、`ThemeColors.kt`、`FavoritesStore.kt` |
| 备份 | `backup/PhotoBackup.kt`（WorkManager 相册增量备份） |
| 单测 | `app/src/test/java/com/linnaspro/app/`（如 `FileFiltersTest`、`OfflineDownloadProtocol` 等） |

## 5. Web 管理端

Web 管理端已于 2026-11-28 完成 Vue 3 重构切换(P0~P5),**旧版原生 JS UI 已退役**(源码在 git 历史中)。

### 5.1 现行版(Vue 3 + Vite + TypeScript,`web/`)

- 技术栈:Vue 3 + Vite 7 + TypeScript + Vue Router(**hash 模式**,兼容旧 `#remote` 深链)+ Pinia;自研组件库(LnBtn/LnCard/LnModal/LnDrawer 等,不引第三方 UI 库)。
- **设计 token 与 Android 端同源**:`web/src/styles/tokens.css` 语义层色值逐字取自 `android/app/src/main/res/values/colors.xml` 六主题(墨蓝/墨绿/琥珀深色,青瓷/云白/暖沙浅色)+ 跟随系统;字号/间距/圆角/扁平无阴影规范照搬 DESIGN.md。
- 结构:`src/api/`(fetch 封装,**`X-Token` 头鉴权**,修复旧版 token 进 URL)、`src/stores/`(app/auth/browse/collection/music/player/toast/ui/upload/vault 10 个 Pinia store)、`src/lib/`(uploader 分块上传引擎、speedmeter、playerKit 进度策略、charts SVG 图表、format、icons)、`src/components/`(ui 组件库、layout 壳、upload 面板、settings 弹窗)、`src/features/`(18 个功能视图)。
- 构建:`npm run build:embed` 输出到 `server/ui/dist`(Vite `base: '/ui/'`),再 `go build` 内嵌;开发期 `npm run dev` 经代理对接运行中的服务端。`/ui/` 缓存策略:`assets/`(内容哈希)immutable 长缓存,`index.html` no-cache(`api.go` `uiCacheHeaders`)。
- 功能:总览仪表盘、文件浏览(多选/拖拽/5 MiB 分块上传管理器/Zip 打包与预览解压)、媒体库与合集、视频播放器(断点续播/字幕/倍速/PiP/可拖动浮窗)、音乐页(收藏/三态循环/睡眠定时/迷你播放器)、全局搜索(文件名/文件夹/正文 FTS5)、回收站、保险箱(站内播放/看图)、分享管理、存储空间七页签、设备(改名/禁止/踢下线)、远程访问、手机连接、操作日志、系统设置(含用户管理)、活跃会话、对话空间（按设备已读、侧栏 / 抽屉未读角标、用量与策略设置、当前账号确认清理）、异地备份（目标 / 间隔 / 保留 / 加密、立即备份、恢复演练）。
- 质量门:Vitest 95 单测(`npm run test`)、vue-tsc 类型检查 + 构建(`npm run build`)、`scripts/e2e/smoke.mjs` 浏览器冒烟(4 场景)、CI `web-build`(含 `build:embed`) 任务。

### 5.2 旧版(已退役,仅供历史参考)

- 原生 JavaScript + CSS 单文件(`app.js` 5442 行),无构建步骤;视图 hidden 切换、`?token=` 传令牌。源码见 git 历史(切换提交之前)。

## 6. 数据与存储

- **数据目录** `server/linnaspro-data/`（新默认；旧版 `server/linnas-data/` 仅在新目录不存在时沿用；`LINNASPRO_DATA` / `LINNAS_DATA` 可覆盖）：
  - `config.json`：端口、库列表、口令、`idleLockMinutes`、`sessionMaxDays`（会话绝对存活上限，0 = 不限制）、`trashRetentionDays`、`transcodeCacheMB`、`indexRefreshSeconds`、`wolHosts`、对话空间 `spaceQuotaMB` / `spaceMaxFileMB` / `spaceRetentionDays`，以及异地备份 `backupEnabled` / `backupTarget` / `backupIntervalHours` / `backupKeep` / `backupPassword`（口令只写不回传）。
  - `users.json`、`shares.json`、`audit.log`（≤5000 条，启动读入）。
  - `index.db`（SQLite，WAL；伴随 `-wal/-shm`）；`thumbs/`、`transcode/`。
  - `space.db`（消息、附件元数据与按账号 / 设备已读游标，WAL/SHM）与 `space/files/`（附件实体）；数据库及附件均纳入应用状态备份恢复。
  - `backup_history.json`：最近 20 次异地备份的结果（触发器、归档名、大小、错误），供设置页与告警展示；归档本体在用户指定的备份目录。
  - 备份覆盖应用数据与对话空间；媒体文件、保险箱文件（存储库内 `.linNasVault`）需另行备份，见 [DATA_BACKUP.md](../DATA_BACKUP.md)。
- **存储库 `Library`**：`ID`（`lib1`…）、`Name`、`Path`（绝对路径）、`ReadOnly`、`Enabled`、`Exclude`（完全隐藏且不索引）、`MediaHide`（仍索引 / 可访问，仅不在媒体库展示）。
- **索引表** `files(lib_id, path, parent, name, is_dir, size, mod_time, kind)`；全量扫描约 24.5 万文件 ~75s；启动 6 小时内不重扫。
- **辅助表** `storage_snapshots(lib_id, ts, bytes, files)`（按小时容量快照，趋势用，保留 400 天）；`file_sig(lib_id, path, size, mod_time, sig, sig_at)`（巡检签名基线，`sig` 带 `quick:`/`deep:` 前缀）；`content(lib_id, path, mtime, size, text, indexed_at, PRIMARY KEY(lib_id, path))` 与 `content_meta(k, v)`（正文索引与抽取批次统计）。自动整理的规则与作业为独立 JSON 文件而非 SQLite 表：`organize.json`（规则）、`organize/jobs.json`（最近 50 个作业）、`organize/journal-<jobID>.jsonl`（逐条移动日志，撤销依据）。
- **隐藏目录**：保险箱 `.linNasVault`、回收站 `.linNasTrash`（含 `.meta`），不出现在浏览 / 搜索 / 索引。

## 7. 关键设计点

- **Range 206**：视频拖动进度条的核心；`/api/raw`、`/api/stream`、分享 raw、WebDAV 均支持 Range。
- **分块上传**：服务端单块上限 16 MiB（`server/upload.go` 的 `chunkSize`）；Web 端按 5 MiB 分块（`web/src/api/modules/upload.ts` 的 `CHUNK_SIZE`），Android 按 16 MiB。块大小只需不超过服务端上限；失败只重传该块，逐块按偏移校验、完成前核对声明大小；`.part` 不显示不入索引。
- **按需转码**：AVI / RMVB / FLV 等老格式走 ffmpeg 边转边发（frag-mp4），结果按 `sha1(abs|mtime|size|v1)` 缓存复用。
- **三路发现**：mDNS + UDP 52781 广播 + /24 扫描；Windows 上 5353 常被系统占用，故叠加兜底。
- **单 exe 分发**：UI 内嵌 + 纯 Go SQLite，无 CGO / 无外部运行时；改 UI 需重编译。
- **独立版本**：服务端与 Android 版本号互不关联，见 [RELEASING.md](../RELEASING.md)。

## 8. 相关文档

[README.md](../README.md) · [PLAN.md](../PLAN.md) · [RELEASING.md](../RELEASING.md) · [DESIGN.md](../DESIGN.md) · [DATA_BACKUP.md](../DATA_BACKUP.md) · [ANDROID_TESTING.md](../ANDROID_TESTING.md) · [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md) · [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) · [TASK_HISTORY.md](TASK_HISTORY.md)
