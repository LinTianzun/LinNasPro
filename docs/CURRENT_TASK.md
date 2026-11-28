# 当前任务（CURRENT TASK）

> 这是一个「活」文件：记录此刻正在做 / 紧接着要做的事。稳定后的结论应迁移到 [TASK_HISTORY.md](TASK_HISTORY.md)，整体状态见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)。更新时间：2026-11-29。

> 项目渊源：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**。

## 进行中

- **Android 现代化 · 波次 1（拆 MainActivity）**：A3a 已完成（`TabState` + `MainViewModel`）；A3b 进行中——媒体与传输两个 Tab 已拆成 `ui/tabs/MediaTabController`（210 行）与 `ui/tabs/TransferTabController`（461 行），共用契约 `ui/tabs/TabHost`，`MainActivity` 2537 → 1998 行。剩余：文件 Tab、设置 Tab。规划见 [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md)。
- Wave 0「重构止血」已完成并验证；服务端 Wave 1 等待确认。

## 下一步（待办）

1. **Android A3b 收尾 → A3c**：继续拆 `FileTabController`（浏览/筛选/排序/搜索/批量操作）与 `SettingsTabController`（备份/用户与设备/主题/系统信息），再把每秒轮询与 ViewBinding 收口，目标 `MainActivity` < 800 行。
2. **服务端 Wave 1（待确认）**：统一 JSON 状态持久化层 → 声明式路由/权限 → 服务端按域拆文件，详见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)。
3. **Web 波次 1（护栏，可并行）**：ESLint + Prettier + CI 门禁 → `@vue/test-utils` 组件测试 ≥30 例 → `useAsync` + 错误边界 → 死代码与样式收敛，详见 [WEB_MODERNIZATION_PLAN.md](WEB_MODERNIZATION_PLAN.md)。
3. （可选）在 Android 7 / 14 双版本补测关键路径，含 WolActivity Compose 试点页；M10 单机基本回归已通过。
4. 发布正式产物：release 签名与 CI 发布自动化已配置（见 [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) BL-002 / BL-003），按 [RELEASING.md](../RELEASING.md) 流程执行（`scripts/release.ps1`，若再递增版本号，同步更新 `server/config.go` / `android/app/build.gradle.kts` 与 README、PLAN、CHANGELOG）。

## 阻塞 / 风险

- 单机基本回归已通过；完整多机型 / 系统版本矩阵未覆盖。
- APK 为 debug 签名，不是生产签名包。

## 最近完成

- 2026-11-29 **Web 1.1.0 + Web 端重构规划**：`web/package.json` 1.0.0 → **1.1.0**（对应 13 项体验改造：`LnSelect` 替换全部原生下拉、总览 8 KPI + 三色容量堆叠条 + sparkline、列表缩略图 + 全选半选 + 工具栏重排、媒体库文件夹分组、音乐页双栏 + `audioEngine`、回收站双视图、热点卡、日志分页器、设备友好名称），全仓版本快照同步；新增 [WEB_MODERNIZATION_PLAN.md](WEB_MODERNIZATION_PLAN.md)（三波：工程护栏 → 拆 4 个上帝组件 → 性能与可访问性，含验收基线与硬约束）。Web 42 例单测与 `vue-tsc + Vite` 构建通过，产物哈希未变（内嵌 dist 无需重新打包 exe）。
- 2026-11-28 **Android A3b（波次 1 第二步，进行中）**：新增 `ui/tabs/TabHost.kt` 契约（跨 Tab 能力：`client`/`launch`/`toast`/`dp`/`canWrite`/`selectTab`/`showDownloadDirDialog`/`openOfflineGallery`/`playlistFor`/`findSubtitle`/`startPlayer`）；媒体 Tab 搬入 `MediaTabController`（适配器、平铺/文件夹模式、类型切换、分页加载、打开条目）；传输 Tab 搬入 `TransferTabController`（三段渲染、行视图缓存防闪烁、轮询入口、下载入队/打开、SAF·FileProvider·私有目录三种删除、离线缓存播放/另存/开关）。`MainActivity` 2537 → **1998 行**，JVM 单测 103 例全绿、`assembleDebug` 通过。行为 1:1。
- 2026-11-28 **Android A3a（波次 1 第一步）**：新增 `domain/TabState.kt`（`Tab` 枚举 + `TabViewState` 可见性映射 + `TabState.select/restore`）与 `ui/MainViewModel.kt`（工程内首个 ViewModel + StateFlow），`MainActivity.setupBottomNav` 改走 `mainVm.select(tab, canWrite())`，`currentTab` 从散字段改为只读属性（`Tab` ↔ `R.id.tab_*` 映射），`UiPrefs.lastTab` 持久化与主题 recreate 恢复行为不变；`TabStateTest` 10 例，`:app:testDebugUnitTest` 103 例全绿、`:app:assembleDebug` 通过。顺带在 `buildFeatures` 补 `buildConfig = true`（UA 拦截器依赖 `BuildConfig.VERSION_NAME`）。
- 2026-11-28 **Wave 0 重构止血**（按 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) 执行）：备份/恢复改用 `scripts/linnas-state.ps1` 单一清单，覆盖 sessions/alerts/patrol/playback/organize 等全部应用状态（格式 v2，兼容 v1）；审计日志脱敏 `token` 等参数；`X-Forwarded-For` 仅信任本机代理；全局口令改常量时间比较；非 admin 权限改为白名单默认拒绝；Web 媒体/搜索下载改用 `rawDownloadUrl()` 并修复 `streamUrl()` 在已有查询串后重复拼 `?`；上传文档口径改为「偏移 + 声明大小校验」；`config.json` 改临时文件 + fsync + rename 原子写（权限 0600）。配置字段运行期加锁顺延到 Wave 1/S2。Go 单测/静态检查、Web Vitest 42 例与构建、备份自测通过；本机 `go test ./...` 仍有 2 个既有的 WebDAV 符号链接用例失败（未改动 webdav.go，属环境相关历史问题）。
- 2026-11-28 文档修复与 A2d/Phase B 收尾：对齐全仓版本快照（服务端 1.8.6 / Android 1.8.16 vc25 / Web 1.0.0），补充「本项目是 LinNAS 重构完善版本」与原版链接，修正 DESIGN.md / ARCHITECTURE.md 的「无 Compose」过时描述及 web/README 的 Placeholder 占位说明；新增 `domain/SettingsState.kt` + `SettingsStateTest`（15 例）完成 A2d 设置 Tab 状态抽取，新增 `compose/LinNasComposeTheme.kt` + `LinNasComposeThemeTest`（10 例）补齐 Phase B 六主题显式映射；`:app:testDebugUnitTest` 全绿（89 例）。
- 2026-11-27 服务端 **1.8.4（M19）开机自启修正**：启动文件夹 VBS 里写死的绝对路径指向改名前的 `linNasPro.exe`（1.7.0），导致每次登录都拉起旧版本、旧进程又占住 52700 让新版静默绑定失败；现启动时自动把脚本改写为当前 exe（`autostartHeal` + 日志），`GET /api/autostart` 返回 `target`/`stale`，托盘模式下端口被占改弹窗提示；新增 `server/autostart_test.go`。旧 exe 已改名退役，52700 现由 `linNasPro-server.exe` 1.8.4 提供服务。
- 2026-11-27 服务端 **1.8.2（M18）播放器与登录体验**：音乐播放模式改为三态单键（列表 ⥁ / 单曲循环 ⥂ / 随机 ⤨，点击循环切换并记忆，移除右侧重复/随机按钮）；睡眠定时显示 `🌙 mm:ss` 剩余并每秒刷新，菜单支持 15/30/45/60 分钟与自定义 1–600 分钟、关闭定时；侧栏存储库行高 ≥40px、选中/悬停竖条贯穿整行（修复 `.lib-list` 被 flex 压缩导致的裁切与内部滚动条）；登录会话写入 `sessions.json`，服务重启后无需重新登录（停机不计闲置超时，吊销/退出/删用户即时失效）。`go test/vet`、`node --check` 全绿，已重建部署 52700。
- 2026-11-27 服务端 **1.8.1（M17）体验改进**：`GET /api/disks/health` 增加 `totalGB` / `freeGB`（卷容量）与 UI 容量进度条；双击 exe 静默启动（隐藏控制台、自动开浏览器、托盘、`LINNAS_QUIET=1`、日志 `linnas.log`）；图片预览上一张/下一张与方向键；音乐音量记忆 + 均衡器/睡眠/静音/收藏；服务器自定义名称（`serverName`，作用于标题/品牌/扫码）；移除总览「规划中」占位卡；侧栏选中竖条。`go test/vet/build` 全绿，已重建部署 52700。

- 2026-11-27 服务端 **1.8.0 发布**：M16（内容搜索 + 自动整理）全部交付后，把 `server/config.go` 的 `const Version` 从 1.7.0 升到 1.8.0，并同步 README / PLAN / RELEASING / CHANGELOG / ARCHITECTURE / DEVELOPMENT_STATUS / TASK_HISTORY；重新构建 `linNasPro-server.exe` 并部署到本机 52700（启动信息与 `/api/health` 返回 1.8.0）。
- 2026-11-27 服务端 1.7.0：自动整理（批次 4）——新增 `server/organize.go` 与 `server/organize_test.go`；规则模型 `organizeRule{match{matchPathPrefix,exts,nameContains,kind,minSizeMB,maxSizeMB,olderThanDays}, action{moveTo,groupBy}}` 存 `organize.json`，`GET/POST/PUT/DELETE /api/organize/rules`；`POST /api/organize/preview` 只读预览、`/run` 单飞执行（`os.Rename`、同名加序号、跨库/只读/保险箱/回收站/排除跳过、上限 5000、`journal-<jobID>.jsonl`、完成后 `Index.UpdatePaths`）、`/undo` 倒序回搬、`/jobs` 最近 50 条、`/cancel`；全部接口 admin only，不删除文件。UI 存储空间页新增「自动整理」页签（规则列表 / 编辑对话框 / 预览前 50 条 / 执行确认 / 进度 / 作业历史与撤销）。真实环境端到端验收通过（6 文件预览=执行、索引即时可见、撤销完全回原位）。已构建并部署到本机 52700。
- 2026-11-26 服务端 1.7.0：内容搜索（批次 3）——正文索引 `server/content.go`（`content` / `content_meta` 表、后台抽取并发 2、单文件 ≤2MB、文本截断 1MB、UTF-8 优先 / GB18030 兜底；txt/md/log/csv/json/xml/html/htm/srt/ass/vtt 直读、docx/xlsx/pptx 抽取，PDF 未索引）与 `GET /api/search/content`、`GET /api/content/status`；索引扫描 / 对账完成后异步增量入队；UI 搜索范围切换（文件名 / 内容 / 全部）、片段高亮与索引状态提示；磁盘健康默认只显示承载已添加存储库的磁盘（`lib=all` 才返回全部）。已构建并部署到本机 52700。
- 2026-11-26 服务端 1.7.0：存储空间分析增强（批次 2）——校验巡检 `server/patrol.go`（quick/deep 签名、单飞可取消、只报告不修改、`file_sig` 表、`patrol.json` 历史 20 条）与 `POST/GET /api/storage/patrol/{start,status,cancel,last}`；磁盘健康 `GET /api/disks/health?lib=` 按存储库过滤；UI 新增「巡检」页签与磁盘健康「存储库」下拉；已构建并部署到本机 52700。
- 2026-11-26 服务端 1.7.0：存储空间分析增强（批次 1）——增长趋势 `GET /api/storage/trend`（7/30/90 天 + 总览 sparkline）、磁盘健康 `GET /api/disks/health`、空间告警阈值可配置与 `GET /api/alerts` / `POST /api/alerts/ack`；新增 `server/{trend,disk_health,alerts}.go` 与单测；已构建并部署到本机 52700。
- 2026-11-26 M10 真机基本回归通过（单设备，未发现阻断问题）。
- 2026-11-26 服务端 1.7.0：Web UI 总览仪表盘（六项 KPI + 容量 / 内容 / 快捷入口 / 近期活动 / 规划中五卡）与侧栏分组重构；主区全宽消除宽屏左侧死区；新增 `GET /api/overview` 与单测；已构建并部署到本机 52700（已提交 `b70a9f8` / `3beb836`）。
- 2026-11-26 服务端 1.7.0 修补：媒体库自动分页加载、回收站网格/列表缩略图、媒体库隐藏状态的睁眼/闭眼图标与徽标；已构建并部署到本机 52700（提交 `d9590bf`）。
- 文档补全与对齐：commit `f72a517`、`faefea0`，已推送 GitHub `origin/main`。
- M13：Android v1.8.0 体验升级（传输中心 / 多选批量 / 生物识别 / 版本检查 / 播放器重做 / 媒体分组 / 视觉打磨）。
- M12：Android v1.7.0 对齐服务端 v1.7.0。
- M11：服务端 v1.7.0（索引增量 + 对账、安全加固、多媒体增强、存储分析、媒体库排除）。