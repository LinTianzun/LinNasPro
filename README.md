<p align="center">
  <img src="docs/brand/linNasPro-logo-256.png" width="112" alt="LinNasPro 图标" />
</p>

<h1 align="center">LinNasPro</h1>

<p align="center">
  <b>把家庭影音室、书房和保险柜，收进你自己的局域网。</b>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/服务端-Windows%20·%20Go%20单 exe-1f6feb?style=flat-square" alt="服务端" />
  <img src="https://img.shields.io/badge/Web-Vue%203%20·%20Vite%20·%20TypeScript-42b883?style=flat-square" alt="Web" />
  <img src="https://img.shields.io/badge/Android-Kotlin%20·%20Media3%20·%20Compose-3ddc84?style=flat-square" alt="Android" />
  <img src="https://img.shields.io/badge/数据-只存在你自己的硬盘-0ea5e9?style=flat-square" alt="本地数据" />
  <img src="https://img.shields.io/badge/反馈-GitHub%20Issues-181717?style=flat-square" alt="用户反馈" />
</p>

<p align="center">
  <a href="https://github.com/LinTianzun/LinNasPro/releases/latest"><b>下载最新 Release</b></a>
  ·
  <a href="docs/ARCHITECTURE.md">架构说明</a>
  ·
  <a href="CHANGELOG.md">更新日志</a>
  ·
  <a href="PLAN.md">路线图</a>
</p>

---

LinNasPro 是一套**局域网内的本地云盘 / NAS**：找一台常开的 Windows PC，挂上硬盘，跑起一个双击即用的单文件服务端；手机、平板和电脑浏览器连上同一个 WiFi，就能像用云盘一样上传、浏览、下载、在线看视频、听音乐、读小说与文档。

它不替你租服务器，也不把你的照片交给第三方云。**文件在硬盘里，索引在 SQLite 里，访问就在局域网里**；需要出门访问时，可选通过 Tailscale 回家，不需要公网 IP，也不需要端口映射。

> **项目渊源**：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**。在保留原版「局域网本地云盘 + 单 exe 服务端 + Android 客户端」核心能力的基础上，服务端持续增强（增量索引、存储分析、安全与分享、文档解析等），Web 管理端用 Vue 3 完整重写，Android 端渐进式现代化（分层、状态机、Jetpack Compose 试点、书架/阅读器/播放器精修）。仓库保留了原版的历史提交。

## 目录

- [一眼看懂](#一眼看懂)
- [界面速览](#界面速览)
- [功能地图](#功能地图)
- [技术架构](#技术架构)
- [快速开始](#快速开始)
- [部署与安全边界](#部署与安全边界)
- [当前版本](#当前版本)
- [开发与测试](#开发与测试)
- [文档地图](#文档地图)
- [品牌与图标](#品牌与图标)

## 一眼看懂

| 你想要的 | LinNasPro 给你的 |
|---|---|
| 手机照片自动回家 | Android 相册增量备份（WorkManager），按目录偏好持久化 |
| 电脑上的电影在手机上看 | 局域网直连 + Range 流式播放 + 字幕 / 倍速 / 画中画 / 浮窗 / 跨设备续播 |
| 老格式视频也能播 | ffmpeg 按需转码、硬件编码探测、seek 缓存，AVI / RMVB / FLV 不必先手工转换 |
| 安静的阅读空间 | TXT / Markdown / EPUB 阅读器：卷章目录、书签、书单、听书、自动滚动；Android 还有独立小说书架 |
| 重要文件单独上锁 | AES-256-GCM 隐私保险箱，静态加密；与普通存储库隔离 |
| 知道硬盘都装了什么 | 容量趋势、磁盘健康、大文件、重复文件、巡检、清理建议、自动整理 |
| 不怕误删 / 误操作 | 回收站按天自动清理；破坏性操作需人工确认；操作日志可检索、可导出 CSV |
| 人和设备之间传点东西 | 对话空间：文字、图片、音视频附件、引用回复、搜索、SSE 实时推送 |
| 换一台设备接着来 | 播放进度、阅读进度、书签、书单跨设备同步 |
| 有问题想反馈 | Web 顶栏 / Android「我的 → 反馈与建议」登录即可提交，自动创建 GitHub Issue 并可在 GitHub 跟进 |

## 界面速览

> 以下截图来自一个**隔离运行的演示实例**：全部文件、书名、歌曲名、照片与活动记录均为脚本生成的**虚构数据**，不包含任何真实用户数据。

### 🖥️ Web 管理端

<p align="center">
  <img src="docs/screenshots/readme/overview.png" alt="总览仪表盘" width="100%" />
  <br /><sub><b>总览</b> · 运行状态、存储摘要、索引与最近活动，一屏掌握这台 NAS 的呼吸</sub>
</p>

**文件与媒体**：多存储库统一虚拟路径，列表 / 网格 / 详情面板，拖拽与分块上传；媒体库按文件夹分组，海报式卡片直达播放。

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/readme/browse.png" alt="文件浏览" /><br /><sub><b>我的文件</b> · 存储库、类型与容量一目了然</sub></td>
    <td width="50%"><img src="docs/screenshots/readme/browse-files.png" alt="目录浏览" /><br /><sub><b>目录浏览</b> · 面包屑、筛选胶囊、排序与详情栏</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/readme/media.png" alt="媒体库" /><br /><sub><b>媒体库</b> · 视频海报墙，按目录分组与收起</sub></td>
    <td><img src="docs/screenshots/readme/image-viewer.png" alt="图片查看器" /><br /><sub><b>图片查看</b> · 大图画布、缩放旋转、同批胶片条与信息面板</sub></td>
  </tr>
</table>

**播放与阅读**：全高视频播放页，传输控制、进度拖拽、倍速、清晰度、滤镜与播放列表在同一条工作流里；文档阅读器支持竖屏滚动 / 小说模式 / 分页，带卷章目录、书签、书单与听书。

<p align="center">
  <img src="docs/screenshots/readme/player.png" alt="视频播放器" width="100%" />
  <br /><sub><b>视频播放</b> · 全高舞台 + 单行控制条 + 队列侧栏，支持续播与字幕</sub>
</p>

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/readme/media-doc.png" alt="媒体库文档" /><br /><sub><b>文档库</b> · 文档卡片、类型筛选与「小说阅读空间」入口</sub></td>
    <td width="50%"><img src="docs/screenshots/readme/reader.png" alt="文档阅读器" /><br /><sub><b>阅读器</b> · 卷章目录、搜索 / 倒序、外观调节、听书与书单</sub></td>
  </tr>
</table>

**音乐、搜索、存储与主题**：唱片式音乐播放器、文件名 / 正文双通道搜索、实时存储驾驶舱，以及全项目统一的十套主题。

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/readme/music.png" alt="音乐播放器" /><br /><sub><b>音乐</b> · 唱片封面、进度 / 音量、循环与睡眠定时</sub></td>
    <td width="50%"><img src="docs/screenshots/readme/search.png" alt="全局搜索" /><br /><sub><b>全局搜索</b> · 文件名命中与正文高亮片段并排呈现</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/readme/storage.png" alt="存储空间" /><br /><sub><b>存储空间</b> · 实时驾驶舱、趋势、大文件、重复与巡检</sub></td>
    <td><img src="docs/screenshots/readme/settings-theme.png" alt="主题设置" /><br /><sub><b>十套主题</b> · 墨蓝 / 墨绿 / 琥珀 / 玫紫 / 深湖 + 青瓷 / 云白 / 暖沙 / 丁香 / 桃粉</sub></td>
  </tr>
</table>

### 📱 Android 客户端

> Android 端截图由 Roborazzi 在 Pixel 5 视口与虚构演示数据下渲染，覆盖深色 / 浅色主题、文件、小说书架、播放器、传输与主题设置。

<table>
  <tr>
    <td width="25%"><img src="docs/screenshots/readme/android-home.png" alt="Android 首页" /><br /><sub><b>首页总览</b> · 存储仪表盘、快捷入口、传输与续播</sub></td>
    <td width="25%"><img src="docs/screenshots/readme/android-home-light.png" alt="Android 浅色主题" /><br /><sub><b>浅色主题</b> · 与深色同结构的云白 / 青瓷视觉</sub></td>
    <td width="25%"><img src="docs/screenshots/readme/android-files.png" alt="Android 文件列表" /><br /><sub><b>文件浏览</b> · 面包屑、类型筛选、排序与多选</sub></td>
    <td width="25%"><img src="docs/screenshots/readme/android-themes.png" alt="Android 十套主题" /><br /><sub><b>十套主题</b> · 深色 5 + 浅色 5，跟随系统或手动切换</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/readme/android-novel-shelf.png" alt="Android 小说书架" /><br /><sub><b>小说书架</b> · 搜索、筛选、书单与续读进度卡片</sub></td>
    <td><img src="docs/screenshots/readme/android-player.png" alt="Android 播放器" /><br /><sub><b>视频播放</b> · 进度、字幕、倍速、选集与更多面板</sub></td>
    <td><img src="docs/screenshots/readme/android-transfer.png" alt="Android 传输中心" /><br /><sub><b>传输中心</b> · 上传、下载、离线缓存与相册备份</sub></td>
    <td valign="middle"><sub><b>与 Web 同源的能力</b><br />扫码配对与局域网发现、Range 流式播放、断点续传、隐私保险箱、对话空间、跨设备进度同步与用户反馈。</sub></td>
  </tr>
</table>

## 功能地图

### 文件与传输

- **虚拟路径与多存储库**：所有文件访问统一走 `/libN/...`，经服务端 `Resolve` 校验防目录穿越；目录可设为只读、可排除、可标记「不在媒体库展示」（仍可浏览与搜索）。
- **分块上传 + 断点续传**：16 MiB 分片，失败只重传该块并按服务端已收偏移续传；同账号同目录同名同大小的活跃会话复用 `.part`，避免产生「名字 (1)」。
- **浏览器工作流**：多选、拖拽上传、Ctrl / Shift 连选、列表 / 网格切换、目录深链与 hash 路由、面包屑、详情面板、键盘快捷键（`/` 聚焦搜索、`Ctrl K` 全局搜索等）。
- **ZIP / 归档**：多选或整个文件夹服务端流式打包；支持 ZIP 预览与安全解压、TAR / GZIP 解压。
- **回收站**：删除先入回收站，保留天数可设（0 = 长期保留）；恢复 / 永久删除都在受控流程里。

### 媒体与播放

- **媒体库**：视频 / 图片 / 音乐 / 文档统一索引，文件夹分组、排列密度自适应、重复照片扫描；`MediaHide` 只影响媒体库展示，不影响文件访问。
- **视频播放**：Range `206 Partial Content`；Web 端全高播放页、字幕、倍速、画中画、浮窗、可拖动进度预览、循环 / 上一首 / 下一首、音量、清晰度与 CSS 滤镜；Android 端 B 站式播放器（手势、选集抽屉、睡眠定时、错误兜底、按 Home 进 PiP）。
- **按需转码**：ffmpeg 硬编探测 + 参数化档位 + v3/v4 缓存 key 隔离 + seek 缓存；非 admin 看到的档位信息会脱敏。
- **图片查看**：缩放 / 旋转 / 棋盘格透明底 / 原图、同批胶片条、信息面板；Web 与 Android 都支持站内看图。
- **音乐**：唱片式封面、播放列表、歌单与收藏、三态循环、睡眠定时、迷你播放器；支持读取音频内嵌封面。

### 文档与小说

- **文档阅读**：TXT / Markdown / EPUB（含内嵌图片，Web 与 Android 阅读器均支持）以及 PDF / Office 文档正文抽取；竖屏滚动、小说模式、分页三种阅读方式；字号、行距、段距、衬线、底色、版心可调。
- **目录与检索**：卷名 / 章节智能解析，兼容中文数字与阿拉伯数字、卷名独立成行、卷名与章节名同行、卷末标记；目录支持搜索、正序 / 倒序，点击按索引跳转高亮。
- **书签与书单**：多书签、书单分组、导出 / 导入；书签、书单与阅读进度通过服务端跨设备同步。
- **听书与自动滚动**：Web 用浏览器 `speechSynthesis`，Android 用系统 TTS；语速预设、定时关闭、自动跟随。
- **Android 小说阅读空间**：从媒体库文档入口进入独立书架，书架与入口卡跟随项目十套主题；阅读器内部四套样式只作用于打开书籍后的阅读界面；书架支持搜索、筛选、书单与续读卡片。
- **大文档优化**：Web 端分章分页索引进 Worker，Android 缓存章节分页结果；低置信度目录解析保留人工修正空间。
- **文档格式导入扩展**：EPUB 内嵌图片可显示，TXT / MD / EPUB 之外常见格式走内容抽取兜底。

### 安全与隐私

- **多用户与角色**：`admin / user / viewer` 权限模型，写接口在统一路由表鉴权；默认 `admin/admin` 首次登录强制改密。
- **登录保护**：连续失败锁定、限流、登录闲置锁定（默认 7 天）、活跃会话查看与吊销、Token 走 `X-Token` 头且不进 URL / 日志。
- **隐私保险箱**：AES-256-GCM 静态加密，独立挂载与访问控制；支持站内播放 / 看图、批量上传、目录导入、重复与损坏扫描。
- **分享**：可设密码、有效期与访问次数；二维码按分享 ID 生成，链接不写入访问日志；品牌头与封面可编辑，带每日访问统计与批量撤销。
- **设备与审计**：设备改名 / 禁用 / 踢下线，操作日志筛选、搜索、排序与 CSV 导出；日志按大小轮转，敏感值不落盘。
- **自动异地备份**：按间隔把应用状态打包为可选 AES-256-GCM 加密归档，写到本机 / 外置盘 / SMB，保留轮换与失败告警；支持恢复演练与离线恢复。

### 用户反馈

- **双端直达 GitHub Issues**：Web 顶栏 / 用户菜单与 Android「我的 → 反馈与建议」都可以提交 Bug、功能建议、体验问题或其他反馈；服务端代理调用 GitHub REST API 创建 Issue，客户端与浏览器始终拿不到 Token。
- **开箱即用**：发布版服务端内置反馈仓库与最小权限凭据（构建时由本机配置注入，不写入源码、不随接口回显、不落日志），安装后登录即可直接提交，无需任何配置；自建构建可用 `LINNAS_FEEDBACK_REPO` / `LINNAS_FEEDBACK_TOKEN` 环境变量或 `config.json` 覆盖。
- **固定只读**：Web「系统设置 → 反馈与建议」只读展示反馈仓库与通道状态，不再提供 Token 输入框、清除按钮或保存配置按钮；仓库与 Token 一旦生效即锁定，服务端拒绝通过接口改写。Android 反馈页同样展示当前反馈仓库与「查看已有反馈」入口。

### 检查更新

- **本地优先 + GitHub Release 兜底**：Web「系统设置 → 系统信息」与 Android「我的 → 检查更新」都会先看服务端 `release/` 目录里有没有比当前更新的包，有就直接给出本地更新包；没有时由服务端代理查询 GitHub 最新 Release（私有仓库用内置/环境变量 Token，公开仓库自动匿名回退），客户端不直接访问 GitHub。
- **下载与校验**：Web 端支持可暂停/继续/取消的断点续传（`Range` 206 续传，服务端忽略 Range 时自动归零重下，断线自动重试 2 次，合并后再做 SHA-256 校验才保存）；Android 端展示更新来源与更新日志、下载 APK 并校验 SHA-256 与 APK 签名证书指纹（与本机不一致直接拦截删除）后调起系统安装。服务端提供 `GET /api/app/server-version`、`GET /api/app/server`，并扩展 `GET /api/app/version`、`GET /api/app/apk` 支持 `source=github` 代理下载。
- **更新体验**：Web 端可「应用到服务端并重启」——服务端校验 SHA-256（配置公钥时同时验签）后写 PowerShell 助手，退出托盘 → 备份当前 exe 为 `.bak` → 替换 → 以原参数重启；支持「回滚到上一版本」与「清理旧更新包」（每个 release 目录保留最新 2 个版本）。Web 顶栏会在后台检查发现新版本时显示徽标（启动 6 秒后检查，每 6 小时或重新聚焦且距上次超过 1 小时再查）；Android 由 WorkManager 每 12 小时后台检查并发送通知（同一版本只提醒一次，打开检查更新页即清除）。
- **更新安全与通道**：`channel=beta`（或环境变量 `LINNAS_UPDATE_CHANNEL=beta`）可纳入 GitHub prerelease 抢先版；可选 Ed25519 验签：设置 `LINNAS_UPDATE_PUBKEY`（base64/hex）后检查响应带 `signatureState`（`verified/signed/unsigned/missing/invalid`），缺失或无效签名时拒绝应用；发布时设置 `LINNAS_UPDATE_SIGNING_KEY`（或放置 `release/update-signing.key`）会在 `release.ps1` 中自动调用 `go run ./tools/signupdate` 生成 `.sig`。`POST /api/app/server/apply|rollback|cleanup` 仅管理员可调用。
- **GitHub 通道权限引导**：遇到私有仓库 / 403 / 令牌缺 `Contents: Read` 时，Web 检查更新面板与 Android 检查更新页都会展示权限引导（Web 附仓库设置与 Token 管理链接，Android 附仓库设置入口）；可给 `LINNAS_UPDATE_TOKEN` 配置只读 Token、用 `LINNAS_UPDATE_REPO` 覆盖仓库，或把仓库设为公开（公开后无需 Token 即可匿名读取 Release 与资产）。
- **替换说明**：Windows 运行中的 exe 不能被自身覆盖，Web 下载完成后可交给「应用并重启」自动替换；也可手动退出托盘替换后重启，数据目录与配置不受影响。

### 连接与生活化能力

- **局域网发现与配对**：mDNS 广播 + 配对二维码 + Android 扫码；局域网内无需手输 IP。
- **对话空间**：独立 `space.db`，支持单聊 / 群聊 / 设备互通、附件直落存储库、消息搜索与定位、引用回复、失败重试、SSE 实时推送、按设备未读、配额与保留策略清理；包含在备份恢复范围内。
- **存储空间驾驶舱**：容量趋势、磁盘健康、空间告警、大文件 Top N、重复文件候选（人工确认后进回收站）、巡检、清理建议、自动整理。
- **网络唤醒（WoL）**：记录主机 MAC，一键发唤醒包。
- **WebDAV**：按存储库挂载，权限继承现有账号与存储库设置。
- **手机连接与上传收集箱**：未安装 App 也能通过收集箱向指定目录投文件；远程访问页可查看 Tailscale 状态与引导。
- **十套主题**：5 套深色 + 5 套浅色，token 与 Android 端同源（`web/src/styles/tokens.css` ← `design/tokens.json` → `colors.xml`），切换即时生效，跟随系统。

## 技术架构

```mermaid
flowchart LR
  subgraph Clients["客户端"]
    A["Android App<br/>Kotlin · Media3 · Compose"]
    W["Web 管理端<br/>Vue 3 · Vite · TypeScript"]
    D["WebDAV / 浏览器 / 分享页"]
  end

  subgraph Server["Windows 服务端 · Go 单 exe"]
    API["HTTP API<br/>X-Token 鉴权 · 路由权限表"]
    IDX[("SQLite 索引<br/>WAL · FTS5 · 增量对账")]
    FS["存储库 /lib1 · /lib2 …<br/>虚拟路径 Resolve 防穿越"]
    VAULT[("隐私保险箱<br/>AES-256-GCM")]
    MEDIA["媒体能力<br/>缩略图 · 转码 · 文档解析"]
    SPACE[("对话空间<br/>space.db + 附件")]
  end

  A --> API
  W --> API
  D --> API
  API --> IDX
  API --> FS
  API --> VAULT
  API --> SPACE
  API --> MEDIA
  MEDIA --> FS
  IDX --> FS
```

| 模块 | 技术栈 | 职责 |
|---|---|---|
| **PC 服务端** | Go（标准库 `net/http`，单文件 exe，Web UI 通过 `//go:embed` 内嵌） | 文件 API、WebDAV、Range 流式播放、分块上传、SQLite 索引与 FTS5、媒体转码、文档解析、存储分析、保险箱、用户与分享、对话空间、WoL、备份 |
| **Android 客户端** | Kotlin + Media3 / ExoPlayer + OkHttp + Jetpack Compose（渐进迁移） | 自动发现与扫码配对、浏览 / 上传 / 下载、统一传输中心、离线缓存、相册备份、保险箱、小说书架与阅读器、播放器、搜索、对话空间、十套主题 |
| **Web 管理端** | Vue 3 + Vite + TypeScript，构建产物输出到 `server/ui/dist` 后内嵌 exe | 全部管理视图、媒体库、播放器、文档 / 小说阅读器、书单管理、搜索、存储驾驶舱、设置、十套主题 |

## 快速开始

### 1. 直接用发布包（推荐）

到 [Releases](https://github.com/LinTianzun/LinNasPro/releases/latest) 下载：

- Windows 服务端：`linNasPro-server-<版本>-windows-amd64.exe`（另附 `.sha256`）
- Android 客户端：`linNasPro-<版本>-release.apk`（另有 `android-version.json` 供 App 内检查更新）

双击服务端 exe（或运行 `server/启动LinNasPro.bat`），浏览器会自动打开管理端；默认端口 **52780**。首次登录用 `admin / admin`，按向导立即修改密码并选择要共享的文件夹。服务端日志写入数据目录的 `linnas.log`（10 MB 轮转，保留 3 个备份）。发布包已内置用户反馈通道，登录后即可在 Web 顶栏或 Android「我的 → 反馈与建议」直接提交反馈，无需再配置 GitHub Token。需要升级时，Web「系统设置 → 系统信息」与 Android「我的 → 检查更新」会优先发现本机 `release/` 目录里的新包，缺失时再回退到 GitHub Release。

> 运行期数据默认在 `server/linnaspro-data/`（含 `config.json`、`users.json`、`shares.json`、`audit.log`、`index.db`、`thumbs/` 等）；可用 `LINNASPRO_DATA` 覆盖。

### 2. 从源码构建

**服务端（Windows，Go 1.27）**

```powershell
cd server
go test ./...
go vet ./...
go build -trimpath -ldflags "-s -w -H windowsgui" -o linNasPro-server.exe .
..\scripts\check-exe-subsystem.ps1 .\linNasPro-server.exe   # 从 server/ 目录校验 PE 子系统（2=GUI）
```

`-H windowsgui` 让 exe 走 GUI 子系统，双击/托盘启动不再弹黑框；开发时要看控制台可改用普通 `go build`，或给 release 版加 `-console`（等价 `LINNAS_CONSOLE=1`）。改过 `server/assets/linNasPro.ico` 后必须先运行 `go run ./tools/genrsrc` 重新生成 `rsrc_windows_amd64.syso` 再构建。

**Web 管理端（Node ≥ 18）**

```powershell
cd web
npm install
npm run dev          # 开发：/api 代理到运行中的服务端（默认 52780）
npm run test         # Vitest 单测
npm run build        # vue-tsc 类型检查 + 构建到 web/dist
npm run build:embed  # 构建 Vue UI 并输出到 server/ui/dist 供 go:embed
```

改 `web/` 后要重新 `npm run build:embed` → `go build` 才会进入 exe。

**Android（JDK 17+，Gradle Wrapper 8.7）**

```powershell
cd android
.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat --no-daemon :app:connectedDebugAndroidTest   # 需要设备或模拟器
```

也可以直接用 Android Studio 打开 `android/` 构建 `app`，或安装 `release/` 下的 APK。

### 3. 发布新版本

```powershell
# 服务端 / Web：先 build:embed，再打带版本号 exe 与 SHA256
cd web; npm run build:embed; cd ..
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -ServerOnly

# Android：递增 versionCode 后打包 release APK 并写 android-version.json
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -AndroidOnly
```

Android 每次更新都必须递增 `versionCode`，否则 App 内「检查更新」发现不了新版本；`GET /api/app/version` 只读取 `release/` 下的产物和版本清单。

## 部署与安全边界

LinNasPro 默认通过 **HTTP 明文**在局域网提供服务（Android 的 `usesCleartextTraffic` 也是为同一 WiFi 直连），账号密码、会话 Token 与文件内容在传输中不加密。

- **只在可信局域网或 Tailscale 私有网络中使用**；不要把 HTTP 端口映射或转发到公网。
- 如需公网访问，请在服务端前加 **HTTPS 反向代理**（Nginx / Caddy 等），保留 `X-Token` 鉴权与角色权限；不要把服务端本身当 TLS 终点。
- 不要通过关闭客户端证书校验来解决 HTTPS 问题。
- 首次登录后立即修改默认 `admin/admin` 密码；Android 端也请尽快改密。
- Web 管理端已下发 CSP（`script-src 'self'` 等），但它不能替代网络层防护。
- 与上游 LinNAS 同机 / 同网段共存时，端口、mDNS 类型、发现魔数、数据目录、托盘与图标都不得重名（见 [docs/COEXISTENCE.md](docs/COEXISTENCE.md)）。

## 当前版本

| 组件 | 当前版本 | 版本号位置 |
|---|---|---|
| Windows 服务端 | **2.0.83** | `server/config.go` 的 `const Version` |
| Android 客户端 | **2.4.162**（`versionCode` 373） | `android/app/build.gradle.kts` |
| Web 管理端 | **2.5.137** | `web/package.json` 的 `version` |

三个组件独立演进，版本号互不推算。最近一轮（2.0.83 / 2.5.137 / 2.4.162）的主要变化：

- **保险箱导出原子落盘，防文件损坏**：单文件先写目标目录隐藏临时文件，核对明文字节数并落盘后再原子改名；目录导出先解密到隐藏临时目录，整棵树成功后再改名为最终目录。截断容器、磁盘写满或进程崩溃都不会留下半截「正式」文件，也不会覆盖已有同名文件；导出名统一清洗路径分隔符与非法结尾。
- **保险箱导入导出冲突保护**：搬运加全局串行互斥；导出同名文件 / 目录自动改唯一名；同名目录导入仅在目标是源目录子集（跨盘复制中断半成品）时续写，续写遇到内容不同的旧文件先改名保留，否则导入为 `目录 (1)` 不合并覆盖已有目录。
- **大量文件性能与竞态修复**：任务超过 200 项时逐项完成走节流落盘（2 秒），结束时强制保存，避免上万次全量重写 `vault_tasks.json`；后台导出重新校验目标可写且非只读库；暂停状态加锁读取消除竞态；同批导入成功即时更新去重表。
- **回归验证**：新增 `server/vault_transfer_safety_test.go`，`go vet ./...` 与全量 `go test ./...` 通过。

此前一轮（2.0.82 / 2.5.137 / 2.4.162）的主要变化：

- **对话空间支持压缩包与 APK**：服务端对话空间附件保持任意文件可传；Web 拖拽区、提示与附件入口明确支持压缩包 / APK；Android 输入区新增「压缩包 / 安装包」快捷选择（带 MIME 过滤与 octet-stream 兜底），并可一键发送。
- **修复 Android 下载 APK 与打包下载失败**：`DownloadMime` 统一显式映射 APK / ZIP / RAR / 7Z 等类型，不再依赖部分 ROM 缺失的 `MimeTypeMap`；`TransferService` 在 SAF 创建文档失败时自动换通用 MIME 重试，仍失败则回退到应用私有目录继续下载，不再刚拿到响应头就断开；对话空间附件下载统一改走 `TransferService`（可暂停 / 续传 / 重试）；系统 DownloadManager 的目录类型参数一并修正。
- **「我的文件」忽略 LinNasProMax 创建的隐藏目录**：`.linNasMaxTrash`、`.linNasSpace` 在文件列表、索引、打包下载、直链读写、上传、删除、下载票据中全部隐藏 / 拦截，避免另一个项目的私有目录出现在 LinNasPro。
- **回归验证**：新增 `server/foreign_hidden_test.go`、Android `DownloadMimeTest`；Go `go vet` / 全量测试、Web 1096 项单测、Android 单测与构建通过。

此前一轮（2.0.81 / 2.5.136 / 2.4.161）的主要变化：

- **服务端权限与隐藏路径守卫加固**：`/api/ls` 拒绝直接列出回收站物理目录；文档正文与 EPUB 内嵌图片接口统一走只读守卫，不再绕过保险箱 / 排除目录 / 回收站；收藏新增、合集封面、公开分享目录与回退封面、外置工具激活全部补齐隐藏路径拦截；写接口统一补回收站守卫。
- **并发与持久化健壮性**：ZIP 打包并发闸门修复为真正限制 4 并发；工具下载取消通道改为 `sync.Once` 防止并发取消 panic；文档阅读进度与播放进度增加延迟落盘定时器，窗口内无后续请求也会写盘；用户 / 会话 / 分享 / 收集箱 / 保险箱 / 设备 / 系统设置 / 告警等元数据全部改为临时文件 + fsync + 原子替换。
- **回收站长文件名与读写一致性**：接近系统文件名上限的条目入回收站时生成确定性截断物理名，列表 / 恢复 / 彻底删除统一走同一路径；目录缓存失效补齐；收藏夹、合集、收集箱、上传与保险箱导出等链路的边界条件修复。
- **回归测试**：新增 `server_audit_guards_test.go`、`deferred_save_test.go` 与 `hardening_test.go`,覆盖隐藏路径守卫、回收站往返、并发取消、延迟落盘、目录缓存失效、分享策略事务等；`go vet ./...` 与全量测试通过。

此前一轮（2.0.80 / 2.5.136 / 2.4.161）的主要变化：

- **Android 逐页核对修复**：通知中心 `/search`、`/browse`、`/settings` 深链可正确跳转（搜索页、文件页、系统设置），列表刷新防旧响应覆盖；收藏切换失败不再伪装成功也不再静默，图片 / 文件详情 / 搜索结果 / 收藏夹 / 项目选择器统一给出失败提示；合集与收藏夹加载失败不再显示成空列表，并防止快速切换时的旧响应串页；图片查看器快速翻页时 EXIF / 收藏态不再串图；收藏状态统一以服务端为准并兼容离线回退。
- **全项目逐页核对修复（Web）**：反馈未就绪文案与只读配置对齐；阅读器目录倒序偏好跨书籍持久化；书单管理切换 / 新建书单清空候选搜索词防串扰；上传收集箱入库全部失败时补失败提示、撤销入库后自动收起空壳详情弹窗。
- **回收站 E2E 跨午夜修复**：测试夹具「今天」按本地零点构造，避免凌晨运行偶发落到昨天。
- **全端回归通过**：Android 1323 项单测、`lintDebug` 通过；Web lint / 1096 项单测 / 构建、Go `go vet` / 全量测试、Playwright 330 项通过。

此前一轮的主要变化：

- **Android 更新检查失败重试**：检查更新错误态新增「检查更新」按钮，无需退出页面即可重试。
- **Android 触控与大字号**：反馈分类 / 页面胶囊与后台间隔胶囊提升到 48dp，间隔选项改 `FlowRow` 自动换行。
- **服务端大库索引基准**：新增 `index_bench_test.go`，覆盖 5000 文件全量 staging 与单文件增量更新基准。

此前一轮（2.0.78 / 2.5.135 / 2.4.159）的主要变化：

- **反馈「我的反馈」跨端历史**：服务端按账号保存反馈提交记录并提供 `GET /api/feedback/history`，Web 与 Android 反馈页展示自己的历史记录并可点击打开 GitHub Issue。
- **Web 更新包流式落盘**：支持 File System Access API 的浏览器可边下载边写入所选文件，SHA-256 校验通过后才正式提交，失败不留半成品；不支持时自动回退 Blob 下载。
- **Android lint 基线 407 → 182**：清理 227 条未使用字符串资源并同步下调门禁上限。
- **Android 反馈入口修复**：`FeedbackActivity` 补上 `AndroidManifest.xml` 注册。

此前一轮的主要变化：

- **Android 反馈入口崩溃修复**：`FeedbackActivity` 补上 `AndroidManifest.xml` 注册（此前遗漏，点击「反馈与建议」会因 `ActivityNotFoundException` 报错退出），并补充清单守卫测试。
- **Android 更新包断点续传**：下载中可暂停 / 继续 / 取消，保留 `.part` 并用 `Range` 从断点恢复（206 追加、200 自动重下、416 清分片重下），同时修复下载速度一直显示 `—`。
- **Android 后台更新检查设置**：可开关自动检查、选择 6 / 12 / 24 / 72 小时频率、仅 Wi-Fi 检查、发现新版本是否通知，修改后立即重新排期。
- **Web 更新历史与上次结果**：持久化最近 20 条检查 / 下载 / 应用 / 回滚 / 清理记录，展示「上次更新结果」与失败原因，可一键清空。
- **Web 大更新包下载内存优化**：增量 SHA-256 随分片计算 + 分块 `Blob` 直接拼装，不再合并整包字节，非安全上下文也可校验。

此前一轮（2.0.76 / 2.5.133 / 2.4.156）的主要变化：

- **修复自更新助手不执行**：根因是写入 `update/apply-update.ps1` 时未带 UTF-8 BOM（Windows PowerShell 5.1 按 ANSI 解码，中文字节吞换行导致脚本语法错误静默退出），现改为 UTF-8 with BOM；助手同时改用 `CREATE_NO_WINDOW | CREATE_NEW_PROCESS_GROUP` 启动、替换 exe 带重试并在异常时拉起服务，2.0.76 起自动更新与回滚可正常完成，从 2.0.74 首次升级需手动替换一次 exe。
- **更新签名默认生效**：官方发布包默认内置更新验签公钥并自动生成 `.sig` 资产；`LINNAS_UPDATE_PUBKEY` 仍可覆盖，自更新前校验版本、SHA-256 与 Ed25519 签名。
- **升级失败自动回滚**：替换并重启后轮询 `/api/health` 与期望版本 45 秒，未就绪自动恢复 `.bak` 并重启旧版；手动回滚不触发二次自动回滚。
- **灰度 / 分批发布**：GitHub Release 正文写 `<!-- rollout: 30 -->` 即可只向 30% 设备推送正式版（`beta` 抢先通道全量），设备分桶稳定且支持 `LINNAS_UPDATE_ROLLOUT_FORCE=1` 强制命中。
- **Android EPUB 内嵌图片**：阅读器滚动与横竖分页模式直接渲染 EPUB 内嵌位图，图片随项目阅读主题自适应，听书自动跳过图片段。
- **CI 门禁**：Windows CI 构建补上 GUI 子系统与 Android `:app:lintDebug` 门禁；GitHub Release workflow 支持签名与反馈配置 secrets，上传前清理临时私钥。

完整历史见 [CHANGELOG.md](CHANGELOG.md) 与 [PLAN.md](PLAN.md)。

## 开发与测试

仓库有一批扫描源码文本与结构护栏的测试，改代码前先了解它们挡什么（详见 [AGENTS.md](AGENTS.md)）：

- **服务端**：`go test ./...` + `go vet ./...`；索引、上传、鉴权、保险箱、文档解析均有对应 `*_test.go`；`platform_guard_test.go` 保证 Windows 专有符号留在平台文件里。
- **Web**：`npm run test`（Vitest）覆盖格式化、上传协议、阅读器分页、书签同步等纯逻辑；`npx playwright test` 用 `page.route()` mock 全部 `/api/*`，不需要真实后端；`web/e2e/performance.spec.ts` 守住长列表帧率、横向溢出与主题对比度。
- **Android**：`:app:testDebugUnitTest`、`:app:lintDebug`、`:app:verifyRoborazziDebug`；Roborazzi 截图基线按 OS 分目录（Windows `snapshots/`，Linux CI `snapshots-linux/`）；多个 `*SplitGuardTest` 防止拆出去的大文件逻辑被回抄。
- **文档与版本**：面向用户的改动同步写 [CHANGELOG.md](CHANGELOG.md) 与 [PLAN.md](PLAN.md)；进度见 [docs/DEVELOPMENT_STATUS.md](docs/DEVELOPMENT_STATUS.md)，流水见 [docs/TASK_HISTORY.md](docs/TASK_HISTORY.md)。

## 文档地图

| 文档 | 内容 |
|---|---|
| [AGENTS.md](AGENTS.md) | 面向 AI / 协作开发者的仓库约定、构建命令与源码护栏清单 |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 服务端 / Web / Android 模块划分与数据流 |
| [docs/COEXISTENCE.md](docs/COEXISTENCE.md) | 与上游 LinNAS 同机共存的硬约束 |
| [RELEASING.md](RELEASING.md) | Windows 服务端与 Android 构建、校验、发布流程 |
| [DATA_BACKUP.md](DATA_BACKUP.md) | 应用数据备份、恢复演练与离线恢复 |
| [ANDROID_TESTING.md](ANDROID_TESTING.md) | Android 单测、Compose 测试底座、Roborazzi 基线维护 |
| [docs/FEATURE_ROADMAP.md](docs/FEATURE_ROADMAP.md) | 后续功能候选与对话空间演进构想 |
| [CHANGELOG.md](CHANGELOG.md) · [PLAN.md](PLAN.md) | 版本变更与里程碑历史 |
| [DESIGN.md](DESIGN.md) | Android 设计系统与主题色取值 |

## 品牌与图标

<img src="docs/brand/linNasPro-logo-64.png" width="48" align="left" alt="LinNasPro" />

同一张源图贯穿三端：`server/assets/app-icon.png`（1536×1536 原图）→ 托盘 / 窗口图标 `server/assets/linNasPro.ico`、Android 启动图标 `android/app/src/main/res/mipmap-*/ic_launcher*.png`、Web favicon `web/public/favicon.png`、README 标识 `docs/brand/linNasPro-logo-256.png`。

- 重新生成 ico 与各尺寸：`cd server && go run ./tools/genicons -from assets/app-icon.png -out assets/linNasPro.ico -png preview.png`
- 重新生成 exe 资源对象（改过 ico 后必须做，否则 exe 图标不更新）：`cd server && go run ./tools/genrsrc -ico assets/linNasPro.ico -out rsrc_windows_amd64.syso`
- 图标与上游 LinNAS 必须保持区分，见 [docs/COEXISTENCE.md](docs/COEXISTENCE.md)。

---

<p align="center">
  <sub>LinNasPro · 数据在自己手里，家在局域网里。</sub>
</p>