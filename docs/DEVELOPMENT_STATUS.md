# 开发状态（DEVELOPMENT STATUS）

> 快照时间：2026-11-28（Asia/Shanghai）。
> **项目渊源**：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**。
> 本文件是**当前状态**快照；任务流水见 [TASK_HISTORY.md](TASK_HISTORY.md)，正在做的事见 [CURRENT_TASK.md](CURRENT_TASK.md)。

## 版本

| 组件 | 版本 | 说明 |
|---|---|---|
| Windows 服务端 | 1.8.6 | `server/config.go` 的 `const Version` |
| Android 客户端 | 1.8.16（versionCode 25，包名 com.linnaspro.app） | `android/app/build.gradle.kts` |
| Web 管理端 | 1.0.0（Vue 3 版，已切换） | `web/package.json` 的 `version` |

## 里程碑进度

- **M1–M13 均已交付**（逐项见 [PLAN.md](../PLAN.md) 与 [TASK_HISTORY.md](TASK_HISTORY.md)）：
  - 服务端：核心文件 API / Range、媒体库索引与增量 + 对账、转码、WebDAV、安全（多用户 / 会话 / 分享 / 审计）、Zip、WoL、音乐、存储分析、媒体库排除。
  - Android：连接 / 发现、浏览 / 上传 / 下载、播放器、主题、保险箱、回收站、分享、多用户、离线缓存、传输中心、生物识别、版本检查。
- **M10（Android 端到端验收）已通过真机基本回归**：2026-11-26 用户单设备实测未发现阻断问题；完整 Android 7 / 14 多机型矩阵与只读账号场景列为可选补测。
- **M15 已全部交付**：批次 1（趋势快照 / 磁盘健康 / 空间告警）与批次 2（校验巡检 + 磁盘健康按存储库过滤），2026-11-26 部署到本机 52700；**M16 已全部交付**：批次 3（正文索引与内容搜索）2026-11-26、批次 4（自动整理规则：预览 → 执行 → 记录 → 撤销）2026-11-27 均部署到本机 52700，服务端随之升至 **1.8.0**（文本类 UTF-8 优先 / GB18030 兜底，PDF 未索引；磁盘健康默认只显示承载已添加存储库的磁盘）。
- **Web 管理端重构（已完成,2026-11-28 切换）**：2026-11-27 启动，Vue 3 + Vite + TypeScript，设计 token 与 Android DESIGN.md 同源。**P0 已交付**（工程脚手架、六主题 token 与切换、组件库核心件、API 客户端 `X-Token` 鉴权、登录页、路由骨架、应用壳与锁屏）；**P1 已交付**（文件浏览视图全功能：列表/网格/面包屑/排序/类型筛选、新建/重命名/删除/移动/复制、内部拖拽移动、多选批量操作、单文件与 Zip 下载、分块上传管理器 + 上传中心面板、整窗拖入上传、服务器目录选择器 / 目标文件夹选择器 / 添加存储库）；**P2 已交付**（媒体库三态网格、全局搜索文件名+正文高亮、视频播放器：列表连播/断点续播/字幕/倍速/PiP/快捷键、图片浏览器缩放平移、Ctrl+K）；**P3 已交付**（音乐页收藏/三态循环/睡眠定时、迷你播放器、回收站恢复/删除/清空、保险箱创建/解锁/浏览/上传/导出/改密、分享管理创建/统计/批量撤销）；**P4 已交付（全部 14 视图到位）**（总览仪表盘、存储空间七页签、设备、远程访问、手机连接、操作日志、系统设置弹窗含用户管理、活跃会话弹窗）。**P5 已交付（2026-11-28）**：`npm run build:embed` 输出到 `server/ui/dist`（Vite base=/ui/）、`/ui/` 缓存策略（assets immutable / index no-cache，`api.go uiCacheHeaders`）、CI 新增 `web-build`、`scripts/e2e/smoke.mjs` 适配新 UI（4 场景全过）、全套文档对齐 1.0.0；旧版 JS UI 退役（源码在 git 历史）。新版 exe 由用户重新编译后生效。仓库迁移至独立仓库 `LinTianzun/LinNasPro`（origin），上游 `LinTianzun/LinNasPro` 保留为 upstream。

## 测试与 CI

- 服务端：`go vet ./...` 通过；`go test ./...` 本机仍有 2 个既有的 WebDAV 符号链接用例失败（`TestWebDAVHidesVaultReachedThroughSymlink`、`TestWebDAVRejectsBrokenSymlinkWrites`，未改动 `webdav.go`，Windows 符号链接环境相关），其余单测通过；Wave 0 新增权限白名单、审计脱敏、客户端 IP、配置原子写等单测。
- Android：`:app:testDebugUnitTest` 通过（当前 **103 个 JVM 单测**，含连接 / 文件路径 / 媒体文件夹 / 设置页 / **底部 Tab** 状态机、UA 构造与 Compose 六主题映射）；`:app:assembleDebug` BUILD SUCCESSFUL（镜像 Gradle 8.7 + JDK 21）。
- Web 管理端：`npm run test`（Vitest）通过（当前 42 个单测：format 8 + speedmeter 4 + uploader 3 + playerKit 11 + charts 6 + files 2 + deviceName 8）；`npm run build`（vue-tsc 类型检查 + Vite 构建）通过，主包 gzip 约 49 KB；dev 代理与 Playwright 无头实测：登录页渲染、路由守卫跳转、health 探测（已连接 v1.8.5）均正常。
- CI：`.github/workflows/ci.yml` 三个任务 —— `go-windows`（测试 / vet / 构建 + Android 单测与 debug 构建并上传产物）、`go-race`（竞态检测）、`android-emulator`（API 34 模拟器跑 `connectedDebugAndroidTest`）；Web 端构建将在 P5 切换时接入 CI。

## 最近改动

- 2026-11-28 **Android A3a（波次 1 第一步：Tab 状态 + ViewModel）**：新增 `domain/TabState.kt`（`Tab` 枚举含 `inOrder`/`fromId`、`TabViewState` 统一 4 个 page 可见性 + FAB + 轮询判定、`TabState.select/restore`）与 `ui/MainViewModel.kt`（工程内首个 ViewModel + StateFlow）；`MainActivity` 的 `currentTab` 从散字段改为只读属性（`Tab` ↔ `R.id.tab_*` 映射），`setupBottomNav` 改走 `mainVm.select(tab, canWrite())` 并用 `TabViewState` 统一写 visibility，`UiPrefs.lastTab` 持久化与主题 recreate 恢复 tab 行为不变；`TabStateTest` 10 例，全工程 **103 例全绿**、`assembleDebug` 通过。顺带在 `buildFeatures` 补 `buildConfig = true`（`LinNasClient` UA 拦截器依赖 `BuildConfig.VERSION_NAME`）。下一步 A3b 拆 4 个 TabController，见 [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md)。
- 2026-11-28 **Wave 0 重构止血**（按 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)）：备份/恢复改用 `scripts/linnas-state.ps1` 单一清单并升 v2 格式（兼容 v1），覆盖会话/告警/巡检/播放进度/整理作业等全部应用状态；审计日志脱敏 `token`，XFF 仅信任本机代理，全局口令常量时间比较，非 admin 权限改白名单默认拒绝；Web 媒体/搜索下载改用 `rawDownloadUrl()` 并修复 `streamUrl()` 重复 `?`；上传文档口径改为「偏移 + 声明大小校验」；`config.json` 改原子写（0600）。配置字段运行期锁顺延 Wave 1/S2；本轮不升版本号。
- 2026-11-28 **文档修复 + A2d/Phase B 收尾**：对齐全仓版本快照（服务端 1.8.6 / Android 1.8.16 vc25 / Web 1.0.0），补充「本项目是 LinNAS 重构完善版本」与原版链接（README / PLAN / ARCHITECTURE / CHANGELOG / 各组件 README）；修正 DESIGN.md / ARCHITECTURE.md「无 Compose」与 web/README「Placeholder 占位」等过时描述；新增 `domain/SettingsState.kt`（设置页文案与可见性纯状态）+ `SettingsStateTest`（15 例）完成 **A2d**，新增 `compose/LinNasComposeTheme.kt`（六主题显式色板映射）+ `LinNasComposeThemeTest`（10 例）补齐 **Phase B** 主题映射；`:app:testDebugUnitTest` 全绿（89 例）。
- 2026-11-28 Android 渐进式现代化 **Phase B1(Compose 落地 + WolActivity 试点)**：根 Gradle 引入 `org.jetbrains.kotlin.plugin.compose:2.0.20`（Kotlin 2.0 内置编译器插件），app 开启 `buildFeatures.compose` 并引入 Compose BOM 2024.09.03（ui/material3/activity-compose/tooling）；新增 `compose/LinNasColors.kt`（DESIGN.md 语义层色板纯数据 + `of(…)` 纯工厂 + `luminance` 深浅判定，纯 JVM 可测）与 `compose/LinNasTheme.kt`（**运行时从当前 XML 主题属性解析颜色**——六主题与 XML 页面自动同源，无需 Compose 侧另维护色板；Material3 colorScheme 映射 + LocalLinNasColors 组合局部）；**WolActivity 整页重写为 Compose**（首个试点：原 ScreenScaffold+ScreenUi 实现替换为 setContent+LinNasTheme，列表/空态/加载/添加对话框/删除确认全部 Compose 化，数据改走 Phase A 的 NasRepository）。:app:testDebugUnitTest 64/64、assembleDebug 通过；**待真机验收**（WoL 列表/添加/发送/删除与主题跟随）。

- 2026-11-28 Android 渐进式现代化 **Phase A2c(文件 Tab 路径状态机)**：新增 `domain/BrowsePathState.kt` —— 把文件页的 curPath/crumbs/返回键纯逻辑抽成可单测状态类：showRoot/enterLib/enterChild/navigateTo（命中面包屑截断其后、未命中只改路径——搜索跳转场景）、back() 三态（根→ExitApp / 栈上→GoUp / 无栈→GoRoot）、childPath 子条目拼路径、zipName 批量打包命名（单选文件名去扩展名 / 多选目录名+N项 / 根兜底 LinNasPro）。MainActivity 的 showRoot/enterLib/navigateTo/handleBack/renderCrumbs/onRowOpen 目录分支/收藏跳转/全部 curPath 守卫与拼接（16 处）改走该状态类，删除 curPath 与 crumbs 两个散字段（行为 1:1）。新增 BrowsePathStateTest 16 例。:app:testDebugUnitTest 64/64、assembleDebug 通过。至此文件 Tab 只剩视图编排，路径逻辑全部可脱离 Android 单测。

- 2026-11-28 Android 渐进式现代化 **Phase A2b(媒体文件夹模式状态机)**：新增 `domain/MediaFolderState.kt` —— 把 MainActivity 媒体页文件夹模式的纯逻辑抽成可单测状态类：vpath 目录推导（当前目录下一层 = 前缀命中且无更深一层，根目录只推导第一级，与旧实现口径一致）、导航栈（enter/back/resetPath）、直属文件口径（currentFiles 与 listCurrent().files 同源）。MainActivity 的 renderMediaFolder/mediaFolderFiles/onMediaOpenFolder/mediaFolderBack/类型与模式切换全部改走该状态类，删除 mediaFolderPath/mediaFolderStack/mediaFolderEntries 三个散字段（行为 1:1，文件夹模式下返回键一律被吞的旧语义保留）。新增 MediaFolderStateTest 11 例。:app:testDebugUnitTest 48/48、assembleDebug 通过。

- 2026-11-28 品牌/产物名改名 **LinNasPro**（服务端 1.8.6 / Android 1.8.16，详见 CHANGELOG 1.8.6 行与 PLAN.md M23）：服务端显示品牌、二进制 `linNasPro-server.exe`、APK `linNasPro-<版本>-*.apk`（应用内更新扫描新前缀并兼容旧 `linnas-`）、bat / 防火墙规则 / 自启脚本改名（启动时自动迁移旧 `linNas-autostart.vbs`）；Android 包名 `com.linnas.app` → `com.linnaspro.app`（需卸载重装）；Web 管理端品牌同步（`build:embed` 已刷新 `server/ui/dist`）；数据目录 / 环境变量 / 协议常量 / 本地存储键全部不变（零迁移）。新增 `LINNAS_NO_AUTOSTART=1`：并行体验/副实例跳过自启迁移与自愈，避免改写正式实例的自启。体验实例：`release\linNasPro-server-1.8.6-windows-amd64.exe` 端口 52799、独立数据目录 `release\linNasPro-demo-data`、启动脚本 `release\启动LinNasPro-体验实例.bat`；体验 APK `release\linNasPro-1.8.16-debug.apk`。

- 2026-11-28 Android 渐进式现代化 **Phase A2a(传输装配层)**：新增 `transfer/UploadRows.kt` —— 把 MainActivity.renderUploads 里「任务状态 → 文案/进度百分比/进度条可见性/操作按钮文案」的计算抽成纯函数 `UploadRows.build(name,state,sent,size,meter,nowMs)`（接受原始字段而非 Task 对象，绕开 android.net.Uri 依赖，纯 JVM 可测），视图层只渲染 `UploadRowUi` 模型；MainActivity.renderUploads 改为装配后渲染（行为 1:1：暂停/继续/重试/取消四态按钮、完成隐藏进度条与按钮、失败原文显示、速度滚动窗文案不变）。新增 UploadRowsTest 9 例。:app:testDebugUnitTest 37/37、assembleDebug 通过。

- 2026-11-28 Android 渐进式现代化 **Phase A1**（依赖 + 仓库层 + 连接状态机）：`app/build.gradle.kts` 开启 ViewBinding 并新增 `lifecycle-viewmodel-ktx:2.8.4`；新增 `data/NasRepository.kt`（把 LinNasProClient 的同步 OkHttp 调用包装为 suspend + Dispatchers.IO，raw 属性作为旧调用点过渡出口）；新增 `domain/ConnectionStateMachine.kt`（纯 Kotlin 连接流程状态机，ProbeStarted/HealthResult/AuthStatusResult/LibsResult/SessionExpired 五类事件 → Offline/Connecting/Online 三态 + ShowDiscovery/ShowLogin/ClearSession/Toast/SetLed 副作用，转移规则与原 connectAndLoad/loadAfterAuth 一一对应）；MainActivity.connectAndLoad/loadAfterAuth/onResume 会话校验改走仓库层与状态机（行为 1:1，保留 ServerConfig.multiUser 写回）；新增 13 个状态机单测。:app:testDebugUnitTest 28/28、assembleDebug 通过。此前 2026-11-28 先做检查点提交（219c2ed），收录本地未提交的 1.9.0 开发进度：品牌/包名 com.linnaspro.app 重命名、服务端多项更新与新启动脚本、web/index.html 标题对齐、dist 重构建。

- 2026-11-28 Web 管理端 **1.0.0**（重构 P5 切换）：`web/vite.config.ts` 设置 `base: '/ui/'`（修正构建产物资源路径 404）、`npm run build:embed` 输出到 `server/ui/dist` 替换旧版 JS UI；服务端 `api.go` 新增 `uiCacheHeaders`（assets 内容哈希 immutable 长缓存 / index.html no-cache）；CI 新增 `web-build` 任务（npm ci → Vitest → vue-tsc+Vite 构建 → 产物上传）；`scripts/e2e/smoke.mjs` 重写适配新 UI（页面加载与路由守卫/健康信息渲染/主题 token/静态资源 4 场景，dev 代理实测 4/4 PASS）；RELEASING.md 补 Web 构建流程，全套文档（README/AGENTS/ARCHITECTURE/PLAN/CHANGELOG/DEVELOPMENT_STATUS/web-README）对齐 1.0.0；go vet/test 全绿、go:embed 单 exe 编译验证通过。**用户需重新 `go build` 并重启服务端后新 UI 生效**。

- 2026-11-27 Web 管理端 **0.5.0**（重构 P4 管理与分析——14 个视图全部到位）：**总览仪表盘**（`/overview`：六项 KPI、存储库容量进度条、类型统计、近期活动、空间/索引告警与「全部已读」/api/alerts/ack、快捷入口）；**存储空间分析**（`/storage` 七页签：概览库卡片、增长趋势 `lib/charts.ts` SVG 面积图 7/30/90 天、磁盘健康表格、大文件 TopN 下载/移入回收站、重复文件扫描轮询与分组展示、校验巡检 quick/deep 进度条与三组结果、自动整理规则编辑器/预览/执行/撤销/作业历史）；**设备管理**（`/devices` 平台识别、清空记录）；**远程访问**（`/remote` Tailscale 状态与 serve 开关、局域网地址复制）；**手机连接**（`/pair` 配对二维码 + 地址复制）；**操作日志**（`/audit` 动作筛选/关键词/分页）；**系统设置弹窗**（TopBar 齿轮:常规[名称/口令/闲置锁定/回收站保留/转码缓存/对账间隔/告警阈值]、网络唤醒主机管理、维护清理、系统信息、内嵌用户管理 UsersPanel[创建/改角色/停用/删除/重置密码]）；**活跃会话弹窗**（用户菜单:查看/吊销,当前会话标记）。新增 `api/modules/admin.ts` 与 `storage.ts`、`lib/charts.ts`(+3 单测)。构建 + 29 单测全绿;至此新版与旧版功能对齐,进入 P5 切换。
- 2026-11-27 Web 管理端 **0.4.0**（重构 P3 音乐与安全视图）：**音乐页**（曲目列表、收藏 localStorage 持久化、三态循环 列表/单曲/随机[与 Android 同源]、睡眠定时 15/30/45/60/90 分钟到点自动暂停、播放全部/双击播放）；**迷你播放器**（播放器最小化为左下角悬浮条继续播放,令牌联动 play/pause）；**回收站视图**（按库筛选、图片/视频缩略图 /api/trash/thumb、恢复到原位置、彻底删除与清空二次确认）；**隐私保险箱视图**（三态:未创建 → 设密码 / 已锁 → 解锁 / 已解锁 → 浏览面包屑/上传/新建文件夹/删除/导出到存储库[FolderPickModal]/修改密码/手动上锁;vt 令牌 localStorage + 401 自动失效重解锁）；**分享链接管理**（创建可设密码/有效期 24h~30d/下载次数上限/单次链接、复制链接、访问/下载/IP 统计、单个撤销 + 勾选批量撤销 DELETE /api/shares?ids=）。player store 增加 loop/minimized/sleepAt/toggleTick/playingTick;PlayerModal 支持最小化与循环模式。构建 + 26 单测全绿。
- 2026-11-27 Web 管理端 **0.3.0**（重构 P2 媒体与播放）：媒体库视图（视频/图片/音频三态、按库筛选、最新/名称/大小排序、分页加载、缩略图网格、卡片悬浮下载）；**视频播放器**（`PlayerModal`：/api/stream 自动直连或转码、播放列表自动连播、断点续播 `lib/playerKit.ts` 本地+服务端取较新[与 Android PlaybackProgressPolicy 同源:保存>10s 且距尾>30s、清除<3s]、外挂字幕 /api/subtitle 加载与循环切换、0.75~3× 倍速、画中画、全屏、进度/音量条、键盘快捷键 空格/←→/↑↓/M/N/P/Esc）；音频播放形态（旋转唱片）；**图片浏览器**（全屏、←/→ 切换、滚轮缩放、双击放大、拖拽平移、下载）；**全局搜索视图**（文件名/正文/全部范围 + 按库筛选、正文命中片段 start/len 高亮与展开收起、媒体命中直接播放/看图）；文件浏览媒体点击接入播放器/看图；应用壳挂载 PlayerModal/ImageViewer 并实现 Ctrl+K 唤起搜索。Vitest 26 单测（新增 playerKit 11 个，jsdom 环境）、构建全绿。
- 2026-11-27 Web 管理端 **0.2.0**（重构 P1 文件浏览）：`/browse` 视图全功能——列表/网格双模式（网格图片/视频走服务端缩略图）、面包屑导航（可拖拽条目到面包屑完成移动）、名称/大小/时间升降序、类型筛选 chips、视图模式/排序/筛选偏好 localStorage 持久化；新建文件夹/重命名/删除（确认弹窗 → 逐项进回收站）、移动/复制到目标目录（FolderPickModal 先选库再逐级进目录）、**内部拖拽移动**（条目拖到文件夹行/面包屑）、多选批量操作栏（移动/复制/打包下载/删除/取消）、单文件下载与多选 Zip 流式打包下载、条目详情弹窗；**分块上传管理器**（`lib/uploader.ts`：5MiB 分块、3 并发、暂停/恢复/取消、409 偏移向服务端对齐、指数退避重试 3 次、3 秒滚动窗测速）与上传中心面板（悬浮球 + 进度/速度/逐任务操作）；整窗拖入上传遮罩；服务器目录选择器（`DirPickModal`，盘符→逐级）用于**添加存储库**（侧栏入口，管理员）；Playwright 无头实测登录页/路由守卫/health。Vitest 15 单测、构建全绿。
- 2026-11-27 Web 管理端 **0.1.0**（重构 P0）：新建 `web/`（Vue 3 + Vite 7 + TypeScript + Vue Router hash 模式 + Pinia）；六主题设计 token（`src/styles/tokens.css`，色值逐字取自 Android `colors.xml`：墨蓝/墨绿/琥珀/青瓷/云白/暖沙 + 跟随系统，扁平无阴影、4px 间距节奏、150-250ms ease-out）；自研组件库核心件（LnBtn/LnCard/LnInput/LnField/LnModal/LnDrawer/LnChip/LnEmptyState/LnSpinner/LnToastHost/LnIcon 图标全量移植）；API 客户端（`X-Token` 头鉴权，修复旧版 token 进 URL；401 统一处理）；登录页（多用户账号密码 + 单用户访问口令双模式）；路由骨架（14 视图 hash 路由）；应用壳（顶栏连接状态与用户/主题菜单、分组侧栏 + ≤899px 抽屉、锁屏罩层）。Vitest 8 单测、vue-tsc + vite build 全绿；dev 代理实测对接运行中 52700。
- 2026-11-27 仓库工程：新建独立仓库 **LinTianzun/LinNasPro**（private），origin 切换至新仓库并推送全量基线（保留上游提交历史），上游 `LinTianzun/LinNasPro` 保留为 `upstream` 便于同步。
- 2026-11-27 Android **1.8.15**（M13.15）：无选集时收起选集区——新增 pplyEpisodeAreaVisibility()，playlist.isNotEmpty() && !isLandscape() 才显示 episodeArea，单集视频不再空出半屏；多集仍上下分栏。:app:testDebugUnitTest 15/15、ssembleDebug 成功。
- 2026-11-27 Android **1.8.14**（M13.14）：选集列表从详情 ScrollView 里移出，成为同级独立滚动区（episodeArea + 
v_episodes 0dp/weight=1/自身滚动），滑动选集只动列表，上方标题与简介不再被顶走、不会被视频盖住。:app:testDebugUnitTest 15/15、ssembleDebug 成功。
- 2026-11-27 Android **1.8.13**（M13.13）：修复竖屏详情页选集列表「只能看到前 5 集、划不动」——
v_episodes 在 ScrollView 里被 wrap_content 测量成可见几行且自身不滚动，现超过 5 集时改为固定高度（最多屏高 55%）并开启列表自身滚动。:app:testDebugUnitTest 15/15、ssembleDebug 成功。
- 2026-11-27 服务端 **1.8.5**（M22 / BL-017 分享增强）：分享链接支持**下载次数上限**（`maxDownloads`，`dl=1` 下载前 `shareStore.ConsumeDownload`，耗尽后 `Disabled` 并返回 403「下载次数已用完」，`X-Downloads-Remaining` 告知剩余）、**单次链接**（`oneTime`，下载 1 次即失效）、**批量撤销**（`DELETE /api/shares?ids=a,b,c`，权限沿用 admin 或创建者）与**访问统计**（`RecordVisit` 记录 visits / lastVisitAt / lastVisitIp；`List()` 返回 downloads / remaining / visits 等）；Web 创建对话框加次数上限与单次开关，管理列表行内显示统计并支持勾选批量撤销，分享页显示剩余下载次数。新增 `server/share_enhance_test.go`（7 个单测全绿）；隔离实例端到端实测：2 次下载后第 3 次 403，列表显示 disabled:true / downloads:2 / remaining:0 / visits:1。本版本同时含 M21 跨设备播放进度。
- 2026-11-27 Android **1.8.12**（M13.12）：保险箱解锁后密码弹层自动关闭；指纹凭据与保险箱密码按服务器地址分开保存（换服务器先密码登录、换回原服务器指纹可用）；视频镜像翻转生效（PlayerView 改 texture_view）；媒体文件夹模式选集只取当前文件夹、切类型回根目录；竖屏选集可滚动、打开对齐到播放中集并加粗显示。:app:testDebugUnitTest 15/15、assembleDebug 成功。
- 2026-11-27 跨设备播放进度（M21 / BL-013）：新增 `server/playback.go` 与 `playback_test.go`（按账号隔离、`DataDir/playback.json` 原子写、`GET/POST /api/playback` 与 `GET /api/playback/recent`，viewer 可读写自己的进度）；Web 播放器读取远端/本地较新位置并每 10s 回写；Android `LinNasProClient.getPlayback/putPlayback` + `PlayerActivity` 启动恢复与每 15s/暂停/结束同步。`go test/vet` 与 `node --check` 通过，Android `:app:testDebugUnitTest` / `:app:assembleDebug` 通过。
- 2026-11-27 发布工程（M20 / BL-002、BL-003）：`android/app/build.gradle.kts` 增加 `signingConfigs.release`（环境变量或 `android/keystore.properties`）与 R8 `isMinifyEnabled`，新增 `android/app/proguard-rules.pro`；未配置密钥时回退 debug 签名仅供本地验证。新增 `.github/workflows/release.yml`：`v*` 标签触发双端构建 + `.sha256` + GitHub Release（密钥走 Secrets）。本地 `:app:assembleRelease` 通过，release APK 4.85 MB；`:app:testDebugUnitTest` 通过。
- 2026-11-27 服务端 **1.8.4**（M19）：修开机自启仍拉起旧版 1.7.0——`server/autostart.go` 拆出 `autostartScript` / `autostartExeFromScript` / `autostartTargetAt` / `autostartSetAt` / `samePath` / `autostartStaleTarget` / `autostartHeal`，`main.go` 启动时自愈脚本（旧路径→当前 exe 并记日志），`GET /api/autostart` 新增 `target` / `stale`；端口被旧实例占用时托盘弹窗提示；新增 `server/autostart_test.go`；本机已把旧 `linNasPro.exe` 退役，52700 由 `linNasPro-server.exe` 提供服务。
- 2026-11-27 服务端 **1.8.3** + Android **1.8.11**（M13.11）：添加存储库支持**路径自动创建**——`POST /api/libs` 对不存在的绝对路径 `os.MkdirAll` 自动建目录；新增 `POST /api/fs/mkdir`（`fsops.go`，按绝对路径建目录、补建父目录、拒绝盘符根，仅管理员）与 `fsops_mkdir_test.go`；Android 侧「手动输入路径」改为先创建再进入、新增**「新建文件夹」**入口（`LinNasProClient.fsMkdir`）；`go test/vet` 全绿、Android 单测 15/15、出包 `release/linNasPro-1.8.11-debug.apk`。
- 2026-11-27 服务端 **1.8.2**：播放器与登录体验——音乐三态播放模式（列表/单曲循环/随机，记忆）、睡眠定时剩余时间显示与自定义 1–600 分钟、侧栏存储库行高与选中竖条修复（`.lib-list` flex 压缩根因）、登录会话持久化（`sessions.json`，重启免登录、停机不计闲置超时）；`go test/vet` 与 `node --check` 全绿，已重建部署 52700。
- 2026-11-27 服务端 **1.8.1**：界面与体验改进（用户 8 项反馈）——磁盘健康容量进度条 + 按卷容量（`totalGB`/`freeGB`，修复多分区显示整盘容量）、双击 exe 静默启动（隐藏控制台 + 自动开浏览器 + 托盘，`LINNAS_QUIET=1`，日志写 `linnas.log`）、图片上一张/下一张（同组图片播放列表 + 方向键）、音乐音量记忆与播放器增强（均衡器/睡眠/静音/收藏/扩展名徽标）、服务器自定义名称（`serverName` → 标题/品牌/扫码）、移除总览「规划中」占位卡、侧栏选中态竖条；`go build/vet/test` 全绿，已重建部署 52700。
- 2026-11-27 服务端 **1.8.0**：M16（内容搜索 + 自动整理）全部交付后版本升级（`server/config.go` `const Version` 1.7.0 → 1.8.0），同步 README / PLAN / RELEASING / CHANGELOG 等；重新构建并部署到本机 52700。
- 2026-11-27 自动整理（批次 4）：新增 `server/organize.go` 与 `server/organize_test.go`；规则 CRUD（`organize.json`，admin only）、`POST /api/organize/preview` 只读预览、`/run` 单飞执行（`os.Rename`、同名加序号、跨库/只读/保险箱/回收站/排除目录跳过、单次上限 5000、`journal-<jobID>.jsonl`、完成后调 `Index.UpdatePaths` 增量刷新）、`/undo` 按 journal 倒序回搬、`/jobs` 最近 50 条、`/cancel`；撤销后整理作业不再提供撤销。UI 存储空间页新增「自动整理」页签（规则列表 / 编辑对话框 / 预览前 50 条 / 执行确认 / 进度 / 作业历史与撤销）。真实环境端到端验收通过；`go build/vet/test` 全绿。已构建并部署到本机 52700（已提交）。
- 2026-11-26 内容搜索（批次 3）：新增 `server/content.go`（`content` / `content_meta` 表、后台抽取并发 2、单文件 ≤2MB、文本截断 1MB、UTF-8 优先 / GB18030 兜底；txt/md/log/csv/json/xml/html/htm/srt/ass/vtt 直读 + docx/xlsx/pptx 抽取，PDF 未索引）与 `GET /api/search/content`、`GET /api/content/status`；索引扫描 / 对账完成后异步增量入队；UI 搜索范围切换（文件名 / 内容 / 全部）、片段高亮与索引状态提示；磁盘健康默认只显示承载已添加存储库的磁盘（`lib=all` 才返回全部）。新增 `content_test.go`，扩充 `disk_health_test.go`；`go build/vet/test` 全绿。已构建并部署到本机 52700（已提交）。
- 2026-11-26 存储空间分析增强（批次 2）：新增**校验巡检** `server/patrol.go`（`file_sig` 表、quick/deep 签名、单飞可取消、只报告不修改、`patrol.json` 保留 20 条）与 `POST/GET /api/storage/patrol/{start,status,cancel,last}`；`GET /api/disks/health` 支持 `?lib=` 按存储库过滤磁盘（`driveOfPath` / `filterDisksByDrive`，库不存在 404）。UI 存储空间页新增「巡检」页签（快速/深度、进度与取消、内容已变化 / 文件缺失 / 读取失败三组、上次巡检摘要）与磁盘健康「存储库」下拉。新增 `patrol_test.go`，扩充 `disk_health_test.go`；`go build/vet/test` 全绿，Playwright 实测巡检 125/125 与缺失项、下拉切库后仅显示 E:。已构建并部署到本机 52700。
- 2026-11-26 存储空间分析增强（批次 1）：`GET /api/storage/trend` 增长趋势与总览 sparkline、`GET /api/disks/health` 磁盘健康（5 分钟缓存）、`storage_snapshots` 表与 `Index.Snapshot()`、空间告警阈值 `spaceWarnPercent`/`spaceCriticalPercent` 可配置、告警存储与已读（`GET /api/alerts`、`POST /api/alerts/ack`）；新增 `server/{trend,disk_health,alerts}.go` 与三个单测文件；`go build/vet/test` 全绿，Playwright 实测趋势图 3 张、磁盘健康 7 行、告警「全部已读」。已构建并部署到本机 52700。
- 2026-11-26 M10 真机基本回归通过（单设备，未发现阻断问题）。
- 2026-11-26 Web UI 总览页与侧栏分组重构（已提交 `b70a9f8` / `3beb836`）：主区改全宽消除宽屏左侧死区，侧栏拆为总览 / 媒体 / 存储 / 设备与网络 / 分享与管理；新增总览仪表盘（六项 KPI + 容量 / 内容 / 快捷入口 / 近期活动 / 规划中五张卡片）；后端新增 `server/overview.go` 与 `GET /api/overview`（子查询失败只降级字段），新增 `server/overview_test.go`。`go build/vet/test`、`node --check` 通过；Playwright 1586px 与 800px 两档验证通过；已重新构建并部署到本机 52700。
- 2026-11-26 服务端 1.7.0 修补：媒体库自动分页加载（每页 500，自动拉完剩余页，去掉必须手动「加载更多」）；回收站新增 `GET /api/trash/thumb`，网格/列表显示图片与视频缩略图；「不在媒体库展示」改用睁眼/闭眼图标并即时显示「已隐藏」徽标。新增 `server/trash_thumb_test.go`；`go build/vet/test` 与 `node --check` 通过。已重新构建并部署到本机 52700（提交 `d9590bf`）。
- 已完成文档补全并对齐，提交并推送到 GitHub `origin/main`：
  - `f72a517` 新增 `AGENTS.md`、`CHANGELOG.md`、`docs/{ARCHITECTURE,DEVELOPMENT_STATUS,TASK_HISTORY,CURRENT_TASK}.md`，README 补充存储空间分析 / 媒体库排除 / 自动对账（并删除拼写错误的 `RELEGSING.md`）。
  - `faefea0` 对齐 `README.md`、`android/README.md`、`server/README.md`、`docs/FEATURE_ROADMAP.md` 的版本与功能描述。

## 风险 / 已知限制

- **发布门槛**：真机基本回归已通过（2026-11-26，单设备）；建议在 Android 7 / 14 双版本与只读账号场景补测 [ANDROID_TESTING.md](../ANDROID_TESTING.md) 后再发布。
- APK 为 **debug 签名**，仅适合安装测试，不是生产签名包。
- `linnas-data` 备份不含媒体文件与保险箱实际文件，迁移 / 备份需另行处理。
- Windows 上 5353（mDNS）可能被系统 DNS Client 占用，发现依赖 UDP 52701 / 网段扫描兜底。
- `server/linnas-data/` 内有本地运行数据与日志（已被忽略），勿提交。

## 下一步（候选，未排期）

1. 完成 release 签名与 CI 发布自动化（见 [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) BL-002 / BL-003）。
2. （可选）在 Android 7 / 14 双版本补测关键路径；单机基本回归已通过。
3. 后续功能方向见 [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md) 与 [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md)（M15 / M16 已排定实施计划）。
