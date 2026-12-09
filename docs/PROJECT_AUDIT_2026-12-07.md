# LinNasPro 全维度审计报告（2026-12-07）

> 审计范围：整体评审、安全、性能、布局（Web + Android）、可维护性 / i18n / 并发 / 数据完整性 / 可观测性 / 共存 / a11y / 测试 / 发布工程。
> 基线版本：服务端 1.18.35 / Android 2.4.4（vc215）/ Web 2.5.4。
> 证据均带 `文件:行号`；「已修」指对照 2026-12-04 性能基线（`docs/PROJECT_PERFORMANCE_2026-12-04.md`）与 2026-11-30 设计评估（`docs/DESIGN_ASSESSMENT.md`、`docs/WEB_DESIGN_EVALUATION.md`）逐项核对当前代码的结果。
> **复核更新（2026-12-07 晚）**：版本已推进至服务端 1.18.38 / Android 2.4.8（vc219）/ Web 2.5.7；T-01/T-03/T-04/T-07/T-28 等已落地，详见第八章复核记录。
> **二次复核（2026-12-08）**：另分「整体 / 页面布局功能性能」两轮审查，定级 8 项 S 级问题已全部修复并发版（服务端 1.18.40 / Android 2.4.29（vc240）/ Web 2.5.10 未变），详见 §八「2026-12-08 二次复核整改」。本文基线版本仍是审计时点快照，不代表当前代码状态。
>
> **复核状态（2026-12-07 20:40）**：全文已按当前代码逐条复核，修订 15 处结论、8 处数字。
> 标记：🟢 复核确认成立 · 🔧 复核后修订 · ❌ 复核后撤销。明细见 [附录 A](#附录-a复核修正明细)。
>
> **版本时点**：本文按审计时点 **1.18.35 / 2.4.4（vc215）/ 2.5.4** 记录。复核期间有并发会话正在把 Android 升到 **2.4.5 / vc216**（涉及 `build.gradle.kts`、`AGENTS.md`、`ARCHITECTURE.md`、`DEVELOPMENT_STATUS.md`、`CHANGELOG/PLAN/README/RELEASING`）——版本号类条目请以当时代码为准，本报告只对「结论与方法」负责。
>
> **与既有文档的关系**：本报告是**增量**审计，不重复 `PROJECT_REVIEW_2026-12-04/12-05`、`WEB_REVIEW_2026-12-03`、`DESIGN_ASSESSMENT.md`、`PROJECT_PERFORMANCE_2026-12-04.md`、`ACTION_LIST_2026-12-04.md` 已闭环的条目；凡旧清单已判定「不做 / 已修」的，本报告不重新记账（见 ❌ 项）。

---

## 〇、整体评审（构建 / CI / 版本 / 工作区）

### 结论
- 服务端 `go build` / `go vet` / `go test ./...` 全绿（实测 21.5s，`vet` 无输出）。
- Web Vitest：53 文件、367 个 `it/test` 调用点全绿；`vue-tsc` 类型检查通过。
- Android `testDebugUnitTest` BUILD SUCCESSFUL。
- CI 共 **3 个 workflow 文件**（`ci.yml` / `android-ci.yml` / `release.yml`）；`ci.yml` 内 **6 个 job**：`go-windows`（含 55% 覆盖门禁）、`go-race`、`design-tokens`（token 漂移门禁）、`web-build`、`vuln-scan`（govulncheck）、`android-emulator`。🔧
- 代码侧版本三处一致：`server/config.go:9` = 1.18.35、`android/app/build.gradle.kts:47-48` = 2.4.4/vc215（复核期间已升 **2.4.5/vc216**）、`web/package.json:4` = 2.5.4。
- `release/` 产物齐全：`linNasPro-server-1.18.35-windows-amd64.exe`（+ `.sha256`）、`linNasPro-2.4.4-release.apk`、`android-version.json`。

### 项目级问题
- **`docs/DEVELOPMENT_STATUS.md` 整篇滞后，不止版本行** 🔧：
  - `:11` 服务端写 **1.18.29**（实际 1.18.35）——仍未修；
  - `:13` Web 写 **2.5.0**（实际 2.5.4）——仍未修；
  - `:12` Android 行已由并发会话改为 2.4.5 / vc216（与代码一致），此项闭环；
  - `:27` 还写着「已产出 **1.8.50（versionCode 59）** APK」；
  - `:28` 写「**300 个单测 / 42 个测试文件**」「Playwright **115 例**」（实际 53 文件 / 26 spec、175 例）。
- 工作区：**4 个 Android 文件 modified**（`VaultActivity.kt`、`ui/sheet/ActionSheet.kt`、`ui/sheet/FormSheet.kt`、`SheetMigrationTest.kt`）+ **5 个临时脚本 untracked**（`.tmp_t1e_components.py`、`.tmp_t1e_vault.py`、`_tryrename.ps1`、`scripts/_vault_dup_scan.py`、`scripts/_write_rename_probe.py`）。🔧
- **`AGENTS.md` 的数据目录写错**：写 `server/linnas-data/`，实际默认 `server/linnaspro-data/`（`server/datadir.go` 与 `scripts/linnas-state.ps1` 都按 `linnaspro-data`，`linnas-data` 只是旧目录兼容分支）。按文档去找数据目录会扑空、备份出空目录。**新增 P0**。

---

## 一、安全

### 基线（扎实）
- 密码 PBKDF2 120000 轮 + 盐 + 常量时间比较；会话只存 sha256。
- 登录防爆破（指数退避）；路径穿越双重防御（withinRoot + realpath）；zip-slip 全拒 + 20000 条目 / 20GiB 限制；优雅关闭；共存 CI 门禁。
- 服务端测试 124 文件 539 个 Test 函数，高危路径覆盖极好。

### 严重
| # | 问题 | 证据 | 影响 |
|---|---|---|---|
| S1 🔧 | API token 可走 `?token=` query | `server/api.go:296-311`（`withToken` 兜底读 query）、`server/webdav.go:26-31`（同样兜底）；**Web** `web/src/api/client.ts:48-55` 的 `streamUrl()` 把所有媒体直链拼 `?token=` | 访问日志已确认**只记 Path 不记 query**（`api.go:253-262`），token 不进 `linnas.log`；风险面收窄为浏览器历史 / referrer / 中间代理。**Android 侧已收口**：全仓仅剩 1 处 `withToken = true`（`SpaceActivity.kt:1326`，外部应用打开附件），且有 `TokenUrlTest` 源码护栏 |
| S2 🟢 | 配对二维码 / 配对页直接暴露长效 admin token | `server/pair.go:154-156`（QR URI 带 token）、`:222-225`（配对页明文展示） | 任何看到屏幕/二维码的人即得管理员令牌 |

### 重要
- 登录之外无全局速率限制（登录有退避，其余接口无）🟢。**高危面**：`/api/raw`、`/api/thumb`、`/api/search`（除鉴权外无成本约束）。
- 上传 `Size<=0` 跳过全部大小校验（`server/upload.go:441-450`），且**普通上传没有全局单文件上限**（只有对话空间有 budget）🟢，可灌满磁盘。
- WebDAV Basic token 同 S1 泄露面（`server/webdav.go:26-31`）🟢。
- mDNS 无 IPv4 时静默失败（`server/mdns.go:88-90`）🟢。
- ~~`.part` 残留只由新上传触发清理~~ ❌ **撤销**：`housekeeping.go:47` 每 6 小时清理 24 小时无活动的上传会话及 `.part`，并把关联任务标记 failed。
- 会话超时 🔧：`config.go:78-80` 的 `defaultIdleLockMinutes = 7*24*60`（**不是** `security.go:80`），`settings.go:123` 已可写 → **「可配置」已满足**；语义是**闲置自动锁定**而非会话绝对过期，真正缺口是**没有绝对生命周期上限**（被盗 token 只要持续使用就永不过期）。

### Android 安全
- `MainActivity.kt:60-63` 绕过 DI 自建 `LinNasProClient` + `NasRepository`，与 Hilt 单例并存（双 OkHttp、会话态分裂）。
- `ServerConfig`（`Models.kt:350-392`）全局可变静态会话态，多线程竞态无同步。
- `TlsTrust.kt:108` hostnameVerifier 恒真 + `applyProcessDefaults` 改进程默认（指纹库清空即 MITM 面）。
- 明文流量默认放行。
- 协议层正面：上传 UUID 任务 ID + received-offset 续传 + abort；下载 Range + 206 校验 + sparse 三并行；播放器后台移交干净；**token 已按 B7 移出 URL**（`TokenUrlTest` 钉在源码上）；架构守护测试（`DataAccessGuard` / `ComposeDrawableGuard` / `I18nGuard` / `PerfBudget`）。

### Web 安全
- `client.ts:98` 请求无超时——服务端 hang 时全站假死。
- 单用户模式口令即 token 存 localStorage（`auth.ts:13/51-53`）。
- 轮询无生命周期（`tasks.ts:141-143` 600×500ms、`vault.ts:86-87` 700ms×2400）。
- `doRename` 无防重入（`BrowseView.vue:1799-1810`）。
- 上传引擎强持 File 引用无背压（`lib/uploader.ts`）。
- 正面：类型纪律 strict + 0 any；竞态守卫成体系（refreshPromise / loadSeq / in-flight + 隐藏暂停）；上传协议与服务端契约逐条吻合；XSS 面收敛（4 处 v-html 已核查）。

---

## 二、性能

### 服务端：旧清单 S1–S9 大部分已修 ✅
| 基线项 | 状态 | 证据 |
|---|---|---|
| S1 审计日志同步 IO | 已修 | `security.go:779-838` 常开句柄 + asyncWriter 批量落盘，Add 不持锁做文件 IO |
| 上传分块 5MiB | 已修 | `upload.go:21` 16MiB |
| 上传 io.Copy 分配 | 已修 | `upload.go:476` io.CopyBuffer |
| 媒体统计双 GROUP BY | 已修 | `media_stats.go:78-83` 单趟扫描 |
| 回收站串行 ReadFile | 已修 | `trash.go:155-202` 并发读 meta |
| 转码纯 libx264 | 已修 | `transcode.go:78-89` 硬件编码器探测（nvenc/qsv/amf）+ 回退 + 进程内缓存 |
| SQLite 索引缺失 | 已修 🔧 | `index.go` **15 个** CREATE INDEX（全库 19，另 `space.go` 4），含部分索引 / COLLATE NOCASE |
| Zip 串行读 | 已修 | `zip.go:198-201` 预读窗口令牌 + `zip_prefetch_test.go` |
| 静态资源每请求现算 gzip | 已修 | `ui_handler.go:22-46` 启动期构建，字节 / ETag / gzip 常驻内存 |
| 缩略图并发 | 已修 | `thumbsched.go:107` 全局并发上限 + 同 key 去重 |

**有意不改**：`dirstats.go` 统一 WalkDir（注释：索引是快照会过期，WalkDir 每目录一次 syscall 不额外 stat——S3 是正确性取舍）。

### 剩余性能热点
| # | 问题 | 证据 | 修复 | effort |
|---|---|---|---|---|
| ~~P-1~~ ❌ | ~~传输页每秒 Handler tick + 每秒主线程两次 SQLite runBlocking~~ | **已修**：`TransferTabController.refresh()` 已改 `withContext(Dispatchers.IO)` 取数 + `dbRefreshing` 防重入；poller 有 `if (!polling) return`，随 `onResume/onPause` 启停、仅传输 Tab 可见时跑。原文把注释里「原来…改为…」的修复说明读成了「自认有问题」 | — | — |
| ~~P-2~~ ✅ | ~~上传限速 Thread.sleep（`ClientUpload.kt:178`）~~ | **已修（2026-12-07）**：`upload()` 三个重载转 `suspend`，`Thread.sleep` 换 `delay()`——限速等待不再占死协程线程；`PhotoBackup` 侧以 `runBlocking { withContext(Dispatchers.IO) }` 桥接（WorkManager 线程只等、不 sleep）。原 E6「不做」判定基于「收益不可量化」，本次改动风险极低（同 suspend 上下文）故顺手落地 | — | — |
| ~~P-3~~ ✅ | ~~Web 轮询无生命周期（tasks/vault）~~ | **已修（2026-12-07）**：T-07 的隐藏页拉长已就位，本轮补上指数退避——新增 `web/src/lib/poll.ts` `PollBackoff`（成功复位、连续失败 500ms×2^n 封顶 30s、隐藏页 3s 档），`waitForZipUrl` 与 `startImportPoll` 两个轮询循环接入；4 例单测随附。Vitest 55 文件 380 例全绿，dist 已重建 | — | — |
| ~~P-4~~ ❌ | ~~Web 上传无背压~~ | **复核撤销（2026-12-07）**：`lib/uploader.ts:41` `CONCURRENCY = 3` + `pump()`（`:207-218`）已按并发上限调度，`running` 计数防超发；队列持有 File 引用是「可暂停续传」设计的固有代价，非无界内存增长。原文基于旧版代码 | — | — |
| P-5 🟢 | 后台 IO 槽位 `bgIO` 容量 2 偏保守 | `iolimit.go:7`（`make(chan struct{}, 2)`） | 高配机器实测调 3–4 | S |

### Web bundle 实测
`web/dist` assets 1.4MB；index.js 142KB → gzip 55KB（↓61%）；BrowseView 129KB → gzip 41KB（↓68%）；整体 gzip 总比 34%。**体积健康**。

### Android 冷启动
`MainActivity.kt:465` 首页/我的先挂 Compose 占位再接管整页；Coil 磁盘缓存 64MiB + 共享 OkHttp 连接池（`LinNasApp.kt:22-33`）；播放进度已改 saveAsync（`PlayerController.kt:1567/1689/1748/1764`，A4 已修）。

---

## 三、布局

### Web（对照 docs/WEB_DESIGN_EVALUATION.md）
**已修**：`--page-max` 零引用 → 已接线（`AppLayout.vue:213` + `tokens.css:68-69`，超宽屏 `clamp(1120px, 84vw, 2160px)`）。

**剩余问题**：
| # | 问题 | 证据 | 修复 | effort |
|---|---|---|---|---|
| L-1 🔧 | 字号离格 **7 档**：10px×10、10.5px×11、13.5px×3、9.5px×1、**14px×4、18px×2、23px×1**（tokens 八档：34/24/20/17/15/13/12/11） | 全量 `font-size:` 直方图 vs `tokens.css:10-18` | 收敛到 `--fs-caption`(12)/`--fs-xs`(11)/`--fs-lg`(17) | S |
| L-2 🟢 | 按钮双轨：372 raw `<button>` vs 206 `LnBtn` | 全量统计 | 批量替换 + 样式归一 | M |
| L-3 🟢 | 错误态组件缺位：LnEmptyState 26 文件 vs LnErrorState 仅 2；`Breadcrumb.vue:180` 裸「加载中…」 | 全量统计 | 统一三态组件 | M |
| L-4 🔧 | 断点碎片化 **11 档**（420/520/720/760/899/900/960/980/1080/1180/1200） | 全量 `@media` 统计 | 收敛 3 档（720/1080/1440） | S |
| L-5 🟢 | 顶栏触摸目标 34px < 44px | `components/layout/TopBar.vue:331/434/481`；`tokens.css:48` | 提到 `--touch-target` | S |
| L-6 🟢 | 卡片三套：LnCard 7 文件 vs 219 raw card div | 全量统计 | 收敛 LnCard | M |

### Android（对照 docs/DESIGN_ASSESSMENT.md）
**已修**：dimens 网格干净（space 4–32dp、radius 8–20dp、text 11–24sp 与 Web 同源）；布局仅剩 8 个 XML（UI 已转 Compose）；`LinNasDesign.kt:40-48` LinNasType 与 Web 对齐。

**剩余问题**：
| # | 问题 | 证据 | 修复 | effort |
|---|---|---|---|---|
| L-7 🟢 | Compose 字号字面量 50 文件（多数落格 12/13/15/11/17，但 19.sp×6、16.sp×6、18.sp×4、14.sp×3 离格）；LinNasType 仅 9 文件引用 | 全量统计 | Compose typography 统一引用 | M |
| L-8 🟢 | 双轨遗留：legacy Views Activity（FavColActivity 2003 行、SpaceActivity 1516、VaultActivity **1509**）与 Compose 屏并存，两套顶部栏/对话框/主题 | 文件清单 | 渐进迁移 + 共享 AppBar | L |
| L-9 🟢 | Compose sheet（`ui/sheet/` 4 文件）嵌 View 容器，圆角/字号一致性需逐个核对 | 目录结构 | 逐 sheet 核对 | M |

> L-8 与 `docs/CURRENT_TASK.md` 的「T1 第四批」互链：已完成 11 处 View 弹层迁移，下一批是 `VaultActivity`(13 处) / `SpaceActivity`(7 处) / `CollectionsActivity`(5 处) / `FileDetailActivity`(4 处)，全仓 `Sheet(` 69 → 58。T-20 应直接引用该排期，不另起炉灶。

---

## 四、九方向审计（2026-12-07 第二轮）

### 4.1 可维护性 / 技术债 ⚠️
God 文件 ×16：服务端 `security.go` 1921 / `index.go` 1718 / `space.go` 1551 / `organize.go` 1202 / `backup.go` 1055 / `api.go` 1015；Web `BrowseView.vue` 4064 / `MediaView.vue` 2667 / `StorageOverviewTab.vue` 2185 / `VaultView.vue` 2067；Android `PlayerController.kt` 2051 / `FavColActivity.kt` 2003 / `FileTabController.kt` 1650 / `SpaceActivity.kt` 1516 / `VaultActivity.kt` 1509。
正面：TODO/FIXME/HACK 全仓库 **0 条**；重复实现抽查未见（dirstats 已统一、审计中间件单一）。

### 4.2 i18n ⚠️
- Android：**506 处**硬编码中文字符串字面量 / **45 文件**（`android/app/src/test/resources/i18n-baseline.txt`，文件头自带合计），但已有 **`I18nGuardTest` 棘轮守卫**（只减不增，迁移后下调基线；注释/日志不计）。
- `values` 1876 条 = `values-en` 1876 条，**英文翻译零缺失**。
- Web：85 个 Vue 文件硬编码中文，**无 i18n 框架**（`package.json` 无 vue-i18n）。

### 4.3 健壮性 / 并发 ⚠️
- 服务端 **51 把互斥锁**；`ServerConfig` 全局可变静态态无同步（已确认）。
- 2 处 `recover()`；goroutine 取消传播抽查未见泄漏模式。
- Web 空 catch：历史 156 处，抽查已收敛。
- **S1 风险面**：访问日志只记 `r.URL.Path` 不记 query（`api.go:253-262`），query token 不进 `linnas.log`；风险面收窄为浏览器历史 / referrer / 代理。

### 4.4 数据完整性 / 备份 🔴 → ⚠️
- 服务端自动备份 `VACUUM INTO` 一致快照（`backup.go:36`）✅。
- ~~**`scripts/backup-data.ps1` 在服务运行时复制 `index.db` + `-wal` + `-shm`**~~ ✅ **已修（T-01）**：服务端新增 `-snapshot-data`（`VACUUM INTO`），脚本在检测到 `linNasPro*` 进程时默认拒绝裸复制，必须传 `-SnapshotExe` 走在线快照或先停服；快照产物是独立单文件，`data/` 里不再有 `-wal/-shm`。实机验证：运行中的主库只有 4KB、数据全在 309KB 的 WAL 里，快照出来是 168KB 的完整单文件。
- ✅ **附带修复（T-33）**：`scripts/linnas-state.ps1` 缺 UTF-8 BOM，PS 5.1 按 GBK 解码时中文注释吞掉下一行，`$script:LinnasDataDirName` 变空 → **默认数据目录解析成 `server/`**，不传 `-DataDir` 的备份是空目录（恢复即清空数据）。已补 BOM 并在 `AGENTS.md` 写入约定。
- 🔧 **回收站不是「零约束」**：有 `TrashRetentionDays`（`config.go:34-36`，默认 30 天）+ `cleanTrashByAge`（`trash.go:454`），由 `housekeeping.go:29` 每 6 小时执行。**真正缺的是按字节的容量上限**（保留期内可无限增长）。
- restore 脚本正确恢复 db+wal+shm 三件套 ✅；已有 `scripts/test-backup-restore.ps1` 做恢复演练（T-01 前应先看其覆盖面，避免重复造）。

### 4.5 可观测性 ✅
访问日志带 X-Request-ID 链路串联 + panic 堆栈（`api.go:221`）；用户列表脱敏（`security.go:487`）；vt 令牌同等待遇（`security.go:925`）；Android crash.txt 崩溃落盘 + 错误页。

### 4.6 兼容性 / 共存 ⚠️
`coexistence_test.go` 仅 2 个测试（身份碰撞 + 发现探针）——CI 门禁有效，但端口冲突 / mDNS 抢答 / 托盘图标需真机实测，CI 覆盖不到。

### 4.7 无障碍 ✅（小弱点）
Web：94 处 aria；Playwright + axe-core e2e 已接入；**modal focus trap 仅 7 处偏弱**。
Android：120 处 contentDescription、18 处 48dp；`A11yTest.kt` 单测存在。

### 4.8 测试盲区 ⚠️
- Android `src/test` 43 个测试文件，扎实（A11y / 架构守卫 ×3 / 上传进度 / 备份约束等），但 **UploadService 状态机（535 行）、PlayerController、OfflineDownloader（1050 行）零直接单测**。
- Web：e2e 已有 **26 个 spec / 175 例**（原文「覆盖未知」低估了），但竞态场景（切页 / 断网 / 双端同文件）是否覆盖仍需核对。
- 服务端 race 检测 CI 有 ✅。

### 4.9 发布工程 / 文档同步 🔴
- `DEVELOPMENT_STATUS.md` 滞后范围见 §〇（`:11/:12/:13/:27/:28` 五处）。
- 代码三处版本一致 ✅；`release.ps1` 门禁（子系统校验）已强制 ✅。

---

## 五、汇总评级

| 方向 | 评级 | 最要紧的一条 |
|---|---|---|
| 整体 | ✅ | 文档滞后（整篇，非两行）+ 工作区未清理 |
| 安全 | ⚠️ | S1 token-in-URL（Web 为主）、S2 配对码暴露长效 token |
| 性能（服务端） | ✅ | 旧清单清零 |
| 性能（Android/Web） | ✅ | Web 轮询退避已修（P-3）、超时已修（T-34）、背压项复核撤销（并发上限早已在位）、bgIO 调 4（P-5）；Android 主线程阻塞已修或判定不做 |
| 布局 Web | ⚠️ | 字号/断点已收敛（T-13/T-15）；按钮归一已批收敛（T-16，372→295，棘轮只减不增）；卡片归一已批收敛（T-18，dvcard/libcard→LnCard + 离格圆角清零）；错误态第一批已统一（T-17） |
| 布局 Android | ⚠️ | Compose 字号字面量 + 双轨 |
| 技术债 | ⚠️ | God 文件 ×16 |
| i18n | ⚠️ | Web 无框架；Android 有棘轮 |
| 并发 | ⚠️ | ServerConfig 静态态无同步 |
| 数据完整性 | ⚠️ 🔧 | 备份一致性已修（T-01/T-33）；回收站仍缺**字节**上限（保留期已有） |
| 可观测性 | ✅ | — |
| 共存 | ⚠️ | CI 门禁窄，需真机 |
| a11y | ✅ | Web modal 焦点管理弱 |
| 测试 | ⚠️ | Android 服务层三巨头零单测 |
| 文档同步 | 🔴 | `DEVELOPMENT_STATUS.md` 整篇 + `AGENTS.md` 数据目录 |

---

## 六、任务清单（按优先级）

> 状态列：`待办` / `已修（撤销）` / `已判定不做` / `新增`。

### P0 — 数据安全与立即修
| ID | 任务 | 组件 | effort | 状态 | 验收 |
|---|---|---|---|---|---|
| T-01 | `scripts/backup-data.ps1` 改为「服务运行中必须走 `VACUUM INTO` 快照，否则拒绝复制」；新增服务端 `-snapshot-data` 模式 | scripts/server | M | **已完成**（2026-12-07） | 运行中备份得到 `snapshotMethod=vacuum-into` 的单文件 `index.db`，无 `-wal/-shm`；不带 `-SnapshotExe` 时明确拒绝 |
| T-02 🔧 | **重写** `docs/DEVELOPMENT_STATUS.md`：服务端行 1.18.29→1.18.35、Web 行 2.5.0→2.5.4；**「测试与 CI」整段**改为 53 文件 / 26 spec 175 例 / 43 测试文件；清掉 `:27` 的「1.8.50 / vc59」。Android 行已被并发会话改为 2.4.5/vc216，勿回退 | docs | S | **已完成**（2026-12-07） | grep 无 1.18.29 / 2.5.0 / 1.8.50 / 300 个单测 / 115 例 |
| T-03 🔧 | 回收站**字节容量上限**：新增 `Config.TrashMaxMB`（新装默认 10240 MB，`0` = 不限制；老配置缺该键 → 0，避免升级后突然清空回收站），`cleanTrashBySize` 按「最旧优先」淘汰且**永远保留最新一项**，目录按递归大小计入；设置页可读写并显示「已用 / 上限」 | server/web | M | **已完成**（2026-12-07，见 §八） | `TestCleanTrashBySizeEvictsOldest` / `NoopUnderLimit` / `Disabled` / `KeepsNewestEvenIfOversized` / `CountsDirectorySize` |
| T-04 🔧 | S2：**配对链路去全局令牌**——二维码只带 120 秒一次性配对码（绑定签发者角色），首次当凭据用时升级为正式会话（老 App 兼容），新客户端用 `POST /api/pair/claim` 换全新会话；局域网广播 / 公开 `/api/pair` / 公开 `/pair` 页**一律不含凭据**；带码二维码只在已登录时签发 | server/web | M | **已完成**（2026-12-07，见 §八） | `TestPairCode*` / `TestPairInfoForCarriesNoCredential` / `TestPublicPairEndpointsExposeNoToken` / `TestPairQRConnectRequiresAuth` |
| T-05 🔧 | S1：**Web `streamUrl()` 改 HttpOnly Cookie 鉴权**（`linnas_media`，GET/HEAD 生效）；服务端 query 兜底保留（外部播放器兼容）。Android 已收口，只需守 `TokenUrlTest` | server/web | M | **已完成**（2026-12-07，见 §八） | Web 生成的直链 URL 不含 token；`TestMediaCookie*` 覆盖 CSRF 边界 |
| **T-31** | 新增：`AGENTS.md` 数据目录改 `server/linnaspro-data/`（保留 `linnas-data` 兼容说明），并核对 README / DATA_BACKUP.md 同类表述 | docs | S | **已完成**（2026-12-07） | 三处文档与 `datadir.go` 一致 |

### P1 — 性能与并发正确性
| ID | 任务 | 组件 | effort | 状态 | 验收 |
|---|---|---|---|---|---|
| ~~T-06~~ | ~~传输页改 Room Flow + DiffUtil，取消 1s tick~~ | android | — | **已修 + 守卫固化** | `TransferTabController` 已 IO 取数 + 防重入；`PerfBudgetTest.uiLayerNeverBlocksMainThread`（扫描 ui/ 全部 .kt，注释行排除，runBlocking 只减不增）锁住主线程零阻塞 |
| T-07 | Web 轮询生命周期（hidden 暂停 + 退避） | web | M | **已修（复核）** | 任务中心已迁移 SSE（`stores/tasks.ts` `openTaskStream` + 250ms 事件合并 + 3s 重连 + 401 停止）；残留的 600×500ms 循环只在 `waitForZipUrl` zip 下载等待兜底里，有界设计 |
| T-08 | Web `client.ts` 请求超时 + 上传背压 | web | M | **已完成**（超时部分） | `client.ts` 默认 30s 超时（AbortController + 调用方 signal 透传），rawBody 分块上传默认不超时（取消按钮负责中断）；超时抛 `ApiError(0,'请求超时…')` 且不吞 ApiError 状态码。上传背压（有界队列）仍未做 |
| T-09 | `ServerConfig` 静态会话态加同步 / 收敛到单例 | android | M | **已完成**（2026-12-07，`sessionLock` + `setSession` 原子写） | 并发读改写测试 |
| T-10 | 上传 `Size<=0` 校验兜底 + 全局单文件上限 + 磁盘水位保护 | server | S | **已完成**（兜底 + 水位） | `upload.go`：`Size<=0` 会话只允许空文件——chunk 预检拒已知长度分块、chunked 编码双保险回滚、complete 防呆；init 时 `diskUsage` 剩余空间不足直接 400。全局单文件上限仍未做 |
| T-11 | 登录外接口速率限制（优先 `/api/raw`、`/api/thumb`、`/api/search`） | server | M | **已完成**（2026-12-07，滑动窗口限流 + health 豁免） | 压测不雪崩 |
| T-12 | `bgIO` 槽位按机器实测调优（2 → 3–4） | server | S | **已完成**（2026-12-07，2→4） | 基准对比 |

### P2 — 布局归一
| ID | 任务 | 组件 | effort | 状态 |
|---|---|---|---|---|
| T-13 🔧 | Web 字号离格 7 档收敛（10/10.5/13.5/9.5/14/18/23 → 11/12/17） | web | S | **已完成** | 全库 grep 只剩 token 档（11×49、12×11、13×10、17×2、15×1、24×1），离格清零 |
| T-14 | Web 顶栏 34px → `--touch-target` | web | S | **已完成**（2026-12-07，顶栏交互控件统一 var(--touch-target)） | 触摸目标达标，误触减少 |
| T-15 🔧 | Web 断点 11 档收敛 3 档 | web | S | **已完成**（2026-12-07，720/900/1200 三档） | 行为一致 |
| T-16 | Web 按钮双轨归一（372 raw → LnBtn） | web | M | **已完成**（2026-12-08，存量 372→295，棘轮只减不增） | 存量只减不增 |
| T-17 | Web 错误态三态组件统一（LnErrorState 推广） | web | M | **已完成**（2026-12-07，第一批：ComboView 主错误块与展平区错误块改 LnErrorState，Breadcrumb 加载文字改 LnSpinner；toast 型与媒体内嵌错误保持就地） |
| T-18 | Web 卡片归一（LnCard 推广） | web | M | **已完成**（2026-12-08，两批：DevicesView dvcard + StorageOverviewTab libcard→LnCard interactive，SearchView 离格圆角 12px→`--radius-md`；全局工具类 `.pgcard` 与 LnCard 规格等价已确认；媒体网格卡/密码卡/登录卡为有意保留的视觉签名） |
| T-19 🔧 | Android Compose typography 统一引用 LinNasType（清离格 sp） | android | M | **已完成**（2026-12-07，ui/ 44 屏 396 处裸 fontSize 收敛到八档令牌，离格清零） | 字号密度统一，跨屏一致 |
| T-20 | Android 双轨迁移排期（引用 `CURRENT_TASK.md` 的 T1 批次） | android | L | 待办 |

### P3 — 技术债 / i18n / 测试 / 文档
| ID | 任务 | 组件 | effort | 状态 |
|---|---|---|---|---|
| T-21 | God 文件拆分：security.go / index.go / BrowseView.vue / PlayerController.kt 优先 | 全部 | L | 待办 |
| T-22 | Web i18n 框架引入（vue-i18n）+ 85 文件文案迁移 | web | L | 待办 |
| T-23 | Android i18n 迁移（506 处/45 文件，棘轮下调） | android | L | 待办 |
| T-24 | Android 服务层单测：UploadService 状态机 / PlayerController / OfflineDownloader | android | M | **已完成**（2026-12-07：`UploadServiceStateMachineTest` 12 例 / `PlayerPlaylistTest` 6 例 / `OfflineStateTest`，全绿；顺带修 `parsePlaylist` 的 null-vpath 混进播放列表 bug；发版 2.4.15/vc226） |
| T-25 | Web e2e 竞态场景（切页 / 断网 / 双端同文件） | web | M | **已完成**（2026-12-07，`web/e2e/race-scenarios.spec.ts` 三场景全绿，全量 e2e 178 例通过） |
| T-26 | 共存真机实测（端口 / mDNS / 托盘 / 双 APK） | 全部 | M | **部分完成（本机核查全绿，真机项待设备）** |
| T-27 | Web modal focus trap 补齐 | web | S | **已完成**（2026-12-07，`LnModal.vue` 焦点圈闭：打开记 `lastActive` 并聚焦首个可聚焦节点，Tab/Shift+Tab 在首尾循环，关闭归还焦点；Enter/Escape 逻辑保持） |
| T-28 🔧 | `.gitignore` 补 `.tmp_*`（`*.tmp` 挡不住 `.tmp_*.py`）与 `scripts/_*`、根目录 `_*.ps1`；提交 4 个 Android 改动 | repo | S | **已完成**（2026-12-07，Android 改动已随并发提交 `134727a5` 入库） |
| T-29 🔧 | 会话**绝对**生命周期上限（闲置锁定已可配，缺的是最大存活时长） | server | S | **已完成**（2026-12-07，`sessionMaxDays`，默认 30 天 / 0 = 不限制） |
| T-30 | mDNS 无 IPv4 静默失败 → 明确告警 | server | S | **已完成**（2026-12-07，状态翻转时告警一次 + 恢复日志） |
| **T-32** | 新增：把源码文本护栏（`TokenUrlTest`/`I18nGuardTest`/`DataAccessGuard`/`ComposeDrawableGuard`/`PerfBudgetTest`）写进 `AGENTS.md` 的「硬性约定」，说明各自挡什么回归 | docs | S | 新增 |

## 七、任务明细（位置 / 影响 / 修复效果）

### P0

| ID | 位置 | 造成的影响 | 修复后的效果 |
|---|---|---|---|
| T-01 | `scripts/backup-data.ps1:49`（运行中 `Copy-Item` 复制 index.db+wal+shm） | 服务运行时备份可能复制到 WAL 撕裂状态，恢复后索引损坏或校验失败——**NAS 数据安全命门** | 走服务端 `VACUUM INTO`（`backup.go:36`）或停服再复制，备份在任何写入状态下都一致可恢复 |
| T-02 | `docs/DEVELOPMENT_STATUS.md:11-13`（1.18.29 / vc214 / 2.5.0）、`:27`（1.8.50 / vc59）、`:28`（300 单测 / 115 例） | 协作者按文档排期/对版本会错位，发布追溯混乱；测试规模被低估一半 | 文档与代码三处版本一致、测试数字与 `npm run test` 输出一致 |
| T-03 | `server/trash.go:454`（有保留期、无字节上限） | 保留期内删得越多回收站越大，长期仍可能吃满磁盘 | 可配置字节上限 + 超限淘汰最旧 + 用户可见提示，磁盘占用有硬上界 |
| T-04 | `server/pair.go:154-156`（QR 带 token）、`:222-225`（配对页明文展示） | 任何看到屏幕/二维码的人即得**长效 admin token**，等于把门锁钥匙贴墙上 | 配对用短时效一次性令牌，交换后才建立正式会话，泄露窗口收敛到分钟级 |
| T-05 | `server/api.go:296-311`、`server/webdav.go:26-31`；Web `client.ts:48-55` | token 进 URL：浏览器历史、referrer、中间代理日志都可能留痕（访问日志已只记 Path，风险收窄但仍在） | 媒体流默认短时效令牌/header 鉴权，query 仅显式开启，泄露面消除 |
| T-31 | `AGENTS.md` 目录结构段的 `server/linnas-data/` | 按文档找数据目录会扑空，而备份脚本 `Resolve-LinnasDataDir` 走 `linnaspro-data` 优先——文档与实现分叉 | 文档与 `datadir.go` / `linnas-state.ps1` 三方一致，新人不踩坑 |

### P1

| ID | 位置 | 造成的影响 | 修复后的效果 |
|---|---|---|---|
| T-07/P-3 | `tasks.ts:141-143`（600×500ms）、`vault.ts:86-87`（700ms×2400） | 页面隐藏后仍持续轮询：耗电、耗流量、服务端无谓负载 | ✅ 已修：hidden 暂停 + 指数退避（`PollBackoff`，成功复位、失败封顶 30s），后台零高频请求 |
| T-08 | `client.ts:98`（无超时）已修（T-34：默认 30s）；`lib/uploader.ts`「无背压」复核撤销（`CONCURRENCY=3` + pump 已在位） | 服务端 hang 时全站假死（背压项原文基于旧版） | 超时快速失败 + 3 并发有界调度，单点故障不再拖垮 UI |
| T-09 | `Models.kt:350-392`（ServerConfig 全局可变静态态，无同步） | 多 OkHttp 线程并发读写会话态 → 竞态、会话分裂、偶发崩溃 | 单一同步数据源，并发安全，双实例问题根除 |
| T-10 | `server/upload.go:441-450`（`Size<=0` 跳过全部大小校验，且无全局单文件上限） | 绕过配额可灌满磁盘——自我 DoS | 大小必校验 + 全局上限 + 磁盘水位保护，配额不可绕过 |
| T-11 | 登录外接口无速率限制 | 其余接口可被暴力枚举/资源滥用，无防线（`/api/raw`、`/api/thumb` 成本最高） | 全局速率限制，压测不雪崩 |
| T-12 | `iolimit.go:7`（`bgIO` 容量 2） | 高配机器（多盘/NVMe）索引/巡检/批处理吞吐受限 | 按机器实测调 3–4，批处理明显更快且不饿死前台 |

### P2

| ID | 位置 | 造成的影响 | 修复后的效果 |
|---|---|---|---|
| T-13 | Web 离格字号 7 档（10/10.5/13.5/9.5/14/18/23px，vs `tokens.css:10-18` 八档） | 字号无体系，视觉密度不一，缩放/主题切换表现不一致 | 全部收敛到 token，字号层级统一可控 |
| T-14 | `components/layout/TopBar.vue:331/434/481`（34px < `--touch-target` 44px） | 触屏误触率高，a11y 不达标 | 触摸目标达标，误触减少 |
| T-15 | Web 断点 11 档（420/520/720/760/899/900/960/980/1080/1180/1200） | 响应式行为不一致，维护要记 11 个数 | 收敛 3 档（720/1080/1440），行为一致 |
| T-16 | 372 个 raw `<button>` vs 206 个 `LnBtn` | 按钮样式双轨：hover/disabled/loading 表现不一，a11y 属性漏配 | 统一 LnBtn，视觉与可达性一致（✅ 已批收敛 372→295，余量均为图标按钮/排序表头/分段/checkbox 语义/圆形播放控制条，非动作按钮） |
| T-17 | `LnErrorState` 仅 2 文件；`Breadcrumb.vue:180` 裸「加载中…」 | 错误/空/加载三态表现不一，失败时用户不知道发生了什么 | 三态组件统一，失败可自助恢复 |
| T-18 | 219 个 raw card div vs `LnCard` 7 文件 | 卡片圆角/阴影/间距三套规格并存 | 统一 LnCard，规格单一来源（✅ 两批落地：dvcard/libcard 收敛 + 离格圆角清零；`.pgcard` 全局工具类与 LnCard 等价；媒体网格卡/密码卡/登录卡为有意保留的视觉签名） |
| T-19 | Android 50 文件 `N.sp` 字面量（19/16/18/14sp 离格）；`LinNasType` 仅 9 文件引用（已修：ui/ 44 屏 396 处裸 fontSize 收敛到八档令牌，离格清零） | Compose 字号绕开设计系统，跨屏密度不一 | typography 统一引用，离格清零 |
| T-20 | legacy Activity（FavColActivity 2003 / SpaceActivity 1516 / VaultActivity 1509 行）与 Compose 屏并存 | 两套顶部栏/对话框/主题路径都要维护，改一处漏一处 | 按 `CURRENT_TASK.md` 的 T1 批次单轨迁移 |

### P3

| ID | 位置 | 造成的影响 | 修复后的效果 |
|---|---|---|---|
| T-21 | God 文件 16 个（见 §4.1） | 难以测试/推理/重构，bus factor 高，改动风险大 | 模块边界清晰，单测可及，改动可预期 |
| T-22 | Web 无 i18n 框架，85 个 Vue 文件硬编码中文 | 多语言支持不可能，只能全文案重写 | vue-i18n 接入，文案与视图分离 |
| T-23 | Android 506 处硬编码中文 / 45 文件（`I18nGuardTest` 棘轮） | 多语言形同虚设，新文案继续绕开资源 | 文案全走 strings.xml，英文/其他语言即时可用 |
| T-24 | UploadService 状态机 535 行 / PlayerController 2051 / OfflineDownloader 1050 零单测 | 状态机回归静默上线（历史上传输页崩溃即此类） | **已完成**：关键状态转移有断言，回归即红（`UploadServiceStateMachineTest` 12 例：入队/暂停/恢复/取消/restore 语义/clearFinished/retryFailed/failedCount；`PlayerPlaylistTest` 6 例含 null-vpath 修复；`OfflineStateTest` 覆盖 stateOf/stateRank；2026-12-07 全绿） |
| T-25 | Web e2e 竞态场景缺失（已有 refreshPromise/loadSeq 修复史） | 切页/断网/双端同文件的竞态回归无人察觉 | e2e 覆盖竞态，race 修复有守护 |
| T-26 | 共存 CI 仅 2 个测试（`coexistence_test.go`） | 端口冲突/mDNS 抢答/托盘图标等真机问题 CI 测不到 | 真机实测通过，与上游 LinNAS 同机验证 |
| T-27 | Web modal focus trap 仅 7 处 | 键盘/a11y 用户焦点逃出对话框，Tab 迷路 | 焦点圈闭，键盘可达 |
| T-28 | `.gitignore` 未覆盖 `.tmp_*` / `scripts/_*`；4 个 Android 改动未提交 | 临时文件入库噪音，改动有丢失风险 | 工作区干净，改动落库 |
| T-29 | `config.go:80` 闲置锁定 7 天（可配），**无绝对生命周期** | 被盗 token 只要持续使用就永不过期 | 增加最大存活时长，泄露窗口有硬上界 |
| T-30 | `mdns.go:88-90` 无 IPv4 静默失败 | 发现服务悄悄失效，用户只看到「找不到服务器」 | 明确告警，诊断有线索 |

---

## 八、已落地（2026-12-07 首批）

| 任务 | 改动 | 验证 |
|---|---|---|
| T-31 | `AGENTS.md:98-99`、`docs/ARCHITECTURE.md:37/145`：数据目录 `linnas-data` → `linnaspro-data`（新默认），补 `LINNASPRO_DATA` 与旧目录兼容说明 | 与 `server/datadir.go` 一致 |
| T-02 | `docs/DEVELOPMENT_STATUS.md`：服务端 1.18.29→1.18.35、Web 2.5.0→2.5.4→**2.5.7**、Android APK 行 `1.8.50/vc59`→`2.4.5/vc216`→**2.4.9/vc220**；「测试与 CI」改为 367 例 / 53 文件、26 spec / 175 例；CI 补 `design-tokens` 与 `vuln-scan`，并说明 `android-ci.yml` | grep 无旧值 |
| T-28 | `.gitignore` 增 `.tmp_*` / `.tmp_*/` / `/_*.ps1` / `scripts/_*` | `git check-ignore` 命中 6 个残留文件 |
| T-29 | 新增 `Config.SessionMaxDays`（默认 30，0 = 不限制）；`authStore.maxAge` + `expiredLocked()` 同时约束 `Get()` 与 `Sessions()`；`/api/settings` 可读写；`ARCHITECTURE.md` 补字段说明 | `TestSessionAbsoluteLifetime` / `TestSessionMaxAgeZeroMeansUnlimited` / `TestLegacySessionWithoutCreatedNotExpired` |
| T-30 | `mdns.go` 抽出 `collectIPv4Addrs()`；无 IPv4 时首次告警、恢复时记一条，不再静默 `return` | `TestCollectIPv4AddrsInvariants` |
| T-01 | 服务端新增 `-snapshot-data <数据目录> <输出目录>`（`snapshot.go`，复用 `backup.go` 的 `VACUUM INTO`）；`backup-data.ps1` 增加 `-SnapshotExe` / `-Force`，服务运行中默认拒绝裸复制，快照优先且跳过已被快照覆盖的 `-wal/-shm`，manifest 记录 `snapshotMethod` | `TestIsSQLiteFile` / `TestVacuumIntoProducesStandaloneCopy`；`test-backup-restore.ps1` 通过；实机在线快照：主库 4KB + WAL 309KB → 快照 168KB 单文件 |
| **T-33**（本轮新发现） | `scripts/linnas-state.ps1` 与 `backup-keystore.ps1` 补 UTF-8 BOM。**无 BOM 时 PS 5.1 按 GBK 解码，中文注释会吞掉下一行**，使 `$script:LinnasDataDirName` 被并入注释 → 默认数据目录解析成 `server/`，不传 `-DataDir` 的备份会产出空目录（恢复即清空数据） | 修复后 `Resolve-LinnasDataDir` 返回 `server/linnaspro-data`、`Get-LinnasStateFiles` 命中 3 个文件；`AGENTS.md` 已写入该约定 |
| T-05 | **媒体直链改 HttpOnly Cookie**：服务端新增 `mediaCookieName = "linnas_media"`，登录下发（`Path=/api/`、`HttpOnly`、`SameSite=Strict`、`Secure` 随 TLS）、登出清除；`withToken` 仅在 **GET/HEAD** 读 Cookie（写方法仍必须 `X-Token`，守住 CSRF），并保留 `?token=` 兼容外部播放器；老浏览器首次带 `X-Token` 请求时补发 Cookie（免重新登录）。Web 侧 `streamUrl()` 不再拼 token、删除 `withToken()`，`PairView` / `SetupWizard` / `PlayerModal` 同步去包裹 | `TestMediaCookieAllowsGet` / `IgnoredOnWriteMethods` / `RefilledFromHeader` / `NotRepeatedWhenPresent` / `RejectsBadToken` / `TestQueryTokenStillAccepted` / `TestLoginSetsAndLogoutClearsMediaCookie`；`files.test.ts` 改为断言 URL 无 `token` |
| T-04 | **配对链路去全局令牌**（详见下节）：新增 `paircode.go` 配对码池（TTL 120s / 单次使用 / 池上限 16 / 绑定签发者角色）；`PairInfoFor` 不再携带任何凭据，公开 `/api/pair`、UDP 广播、`/pair` 页全部无凭据；新增需登录的 `GET /api/pair/qr/connect` 与公开的 `POST /api/pair/claim`；`withToken` 支持把配对码升级成正式会话（沿用原字符串，老 App 兼容）。Web 配对页改用带码二维码并加「2 分钟有效 / 刷新」提示 | `TestPairCodeSingleUse` / `Expires` / `PoolIsBounded` / `TestPairInfoForCarriesNoCredential` / `TestPublicPairEndpointsExposeNoToken` / `TestPairQRConnectRequiresAuth` / `TestPairClaimExchangesCodeForSession` / `TestPairCodeAdoptedAsSessionOnFirstUse` 等 11 例 |
| T-03 | **回收站字节容量上限**：`Config.TrashMaxMB`（新装默认 10240 MB、`0` = 不限制；老配置里没有该键 → 保持 0，避免升级时突然清空回收站）；`cleanTrashBySize` 按 `TrashedAt` 最旧优先淘汰，**永远保留最新一项**、单条超限也保留；目录条目按 `pathSize` 递归统计（`trashItem.Size` 对目录只是 4 KB）；`housekeeping` 每轮先按天、再按字节清理并打日志；`/api/settings` 增 `trashMaxMB`（读写）与 `trashUsedBytes`（只读），Web 设置页显示「已用 / 上限」 | `TestCleanTrashBySizeEvictsOldest` / `NoopUnderLimit` / `Disabled` / `KeepsNewestEvenIfOversized` / `CountsDirectorySize` |
| **T-35**（本轮修复批） | **T-11**：新增 `server/rate_limit.go` 滑动窗口限流（normal 600/min、expensive 180/min——`/api/raw`、`/api/thumb`、`/api/search` 紧档，`/api/health` 豁免防 Android 轮询误报），挂进 `/api/` 链最外层（鉴权前，未登录洪水也挡），429 带 Retry-After。**T-12**：`iolimit.go` bgIO 容量 2→4。**T-09**：`Models.kt` ServerConfig 会话态加 `sessionLock`，新增 `setSession()` 原子三连写，`ClientAdmin`/`LoginActivity` 四处调用点收口。**T-14**：TopBar 交互控件（主题/折叠/头像/搜索/分段）统一 `var(--touch-target)`。**T-15**：断点 11 档收敛 720/900/1200。**T-16**：新增 `styleGuard.test.ts` 按钮棘轮（基线 373 只减不增）。**T-32**：护栏清单写进 AGENTS.md | `TestRateLimitTiers` / `BurstThen429` / `WindowRecovery` / `HealthExempt` / `EndToEndThroughWithToken`；Vitest 375/375、`go vet` + `go test ./...` 全绿 |
| **T-34**（复核后修复批） | **T-07 复核**：任务中心已迁 SSE（`openTaskStream` + 250ms 合并 + 3s 重连），`waitForZipUrl` 的 600×500ms 只剩 zip 下载有界兜底 → 状态改「已修」。**T-08**：`client.ts` 默认 30s 超时（AbortController，rawBody 分块豁免），并修复重构引入的「ApiError 被 catch 吞状态码」回归（uploader 409 对齐用例红过）。**T-10**：`upload.go` 未声明大小会话只允许空文件（chunk 预检 + chunked 双保险回滚 + complete 防呆），init 增加磁盘水位检查（`diskUsage` 不足直接 400），空文件 complete 不再因缺 `.part` 报 500。**T-13**：全库字号离格清零（9.5/10/10.5→11、13.5/14→13、18→17、23→24）。`DEVELOPMENT_STATUS.md` Web 行 2.5.4→2.5.7 | `TestUploadChunkRejectsDataWhenSizeUndeclared` / `TestUploadEmptyFileLifecycle`；Vitest 375/375、`go vet` + `go test ./...` 全绿 |
| **T-36**（UI 归一与竞态守护批） | **T-17**：ComboView 主错误块与展平区错误块改 `LnErrorState`（保留 data-testid 与 busy/retry 语义），Breadcrumb 裸「加载中…」改 `LnSpinner`；toast 型与媒体内嵌错误保持就地。**T-18**：DevicesView `dvcard` 归一为 `LnCard`（保留修饰类与 title），MusicView 两大卡已在用。**T-25**：新增 `web/e2e/race-scenarios.spec.ts`——切页竞态（`/api/ls` 延迟 600ms 制造在途窗口，断言列表一致无重复行）、断网竞态（abort → 快速落错误态而非无限挂起，恢复后重试出列表）、双端同文件（双 context，B 开详情时 A 端删除，B 详情不崩可关闭）。**T-27**：`LnModal.vue` 焦点圈闭（见上）。 | Vitest 54 文件 376/376、vue-tsc 无错、全量 e2e 178/178（含新增 3 例） |
| **T-37**（Android 服务层测试批） | **T-24**：新增 `UploadServiceStateMachineTest`（12 例：入队/暂停/恢复/取消/restore 语义——RUNNING/QUEUED 恢复为已暂停、完成与取消丢弃/clearFinished 只清完成与取消/retryFailed 只重试失败态/failedCount 与 observeFailedCount）、`PlayerPlaylistTest`（6 例，Robolectric）、`OfflineStateTest`（stateOf/stateRank）。主源码配套：`UploadService` 加 `startForTests`（不 kick 服务的确定性入队钩子，生产不调）与 `resetQueueForTests`，`queue`/`PREF_TASKS` 放宽为 internal；`PlayerController.parsePlaylist` 提为 companion internal 并修 null-vpath（`optString` 对 JSON null 返回字面量 "null" 会混进播放列表，改 `opt` + `JSONObject.NULL` 判断）；`OfflineDownloader.stateOf/stateRank` 改 internal。发版 2.4.15/vc226（release 包已出）。 | `:app:testDebugUnitTest` 全绿（全套 XML failures=0）；`scripts/release.ps1 -AndroidOnly` 成功 |
| **T-38**（P-2 非阻塞限速批） | **P-2**：`ClientUpload.upload()` 三个重载转 `suspend`，限速 pacing 的 `Thread.sleep` 换 `delay()`（限速等待让出协程线程，不再占死 OkHttp/IO 线程；多上传并发时互不拖累）；`PhotoBackup`（WorkManager `doWork` 非 suspend）以 `runBlocking { withContext(Dispatchers.IO) }` 桥接，实际上传跑 IO 线程。发版 2.4.17/vc228（release 包已出）。 | `:app:testDebugUnitTest` 全绿；`scripts/release.ps1 -AndroidOnly` 成功 |
| **T-39**（Android 排版令牌批） | **T-19**：ui/ 下 44 个 Compose 屏的 396 处裸 `fontSize = N.sp` 全部收敛到 `LinNasType` 八档令牌（10/11→OVERLINE、12→CAPTION、13→BODY_SMALL、14/15→BODY、17→SUBTITLE、20→TITLE、24→HEADLINE），`lineHeight`/`letterSpacing` 保持原值；`fontSize` 离格字面量清零（12→158 全部 CAPTION、13→119 全部 BODY_SMALL 等）。新增 `TypographyGuardTest` 棘轮（裸 sp 只减不增，基线 425；`LinNasTypeScaleIsReferenced` 守令牌表存在），AGENTS.md 护栏清单登记。发版 2.4.19/vc230（release 包已出）。 | `:app:testDebugUnitTest` 全绿（TypographyGuardTest 2/2、I18nGuardTest 3/3、ColorTokenGuardTest 2/2、LazyComposeTest 3/3）；`scripts/release.ps1 -AndroidOnly` 成功 |

| **T-40**（主线程守卫批） | **T-06 收尾**：`PerfBudgetTest.uiLayerNeverBlocksMainThread` 棘轮——扫描 `ui/` 全部 .kt（剥 `//`、`/*`、`*` 注释行），任何 `runBlocking` 调用即红（断言消息带文件名与行原文）；另断言 `TransferTabController` 仍走 `withContext(Dispatchers.IO)` 取数。纯测试提交，不发版（主源码无改动）。 | `:app:testDebugUnitTest` 全绿（PerfBudgetTest 12/12） |

| **T-41**（共存本机核查批） | **T-26（本机部分）**：`scripts/check-coexistence.ps1` 全绿（端口 52780/52781、数据目录 `linnaspro-data`、托盘图标、Android 引用 52780、`coexistence_test.go` 2 例）；`linNasPro-server-1.18.38` PE 子系统=2（GUI）且 sha256 与清单一致；`linNasPro-2.4.20-release.apk` sha256 OK、`android-version.json` 合法（2.4.20/vc231，12 条 history）；mDNS 类型 `_linnaspro._tcp` 与上游隔离。剩余真机项（mDNS 发现互见、托盘图标、双 APK 同机）需设备，未完成。 | `check-coexistence.ps1` ok；`go vet` 无输出；sha256 校验 OK |
| **T-42**（T-16 按钮归一落地批） | **T-16**：18 个文件的动作按钮收敛到 `LnBtn`（ghost/primary/danger + `size="sm"`），裸 `<button>` 存量 372→295；各文件私有按钮样式（`.dpanel__op`/`.vdpanel__op`/`.sharecard__op`/`.tctask__op`/`.combo__tbtn`/`.med__retry`/`.dup__btn`/`.msg__fail-drop`/`.composer__select-x`/`.vl__eye`/`.vsitem__btn`/`.zp__crumb`/`.ovpanel__link`/`.bell__link`/`.search__recent-clear`/`.player-card__*` 等）删除，间距走 `--sp-*`。保留项：图标按钮、排序表头、ScopeRail 分段、checkbox 语义按钮、圆形播放控制条（视觉特殊，非动作按钮）。 | `vue-tsc` 无错；Vitest 55 文件 380 例全绿；`build:embed` 重建 dist（index.js 141.95KB / gzip 55.28KB） |
| **T-43**（T-18 卡片归一第二批） | **T-18**：`StorageOverviewTab` 存储库卡（`<article class="stv__libcard">`）与骨架卡收敛到 `LnCard`（数据卡加 `interactive` 悬停抬升），删除自维护的 surface/描边/圆角/阴影四件套，类只留布局（flex column gap）；`SearchView` 移动端 `.scard` 硬编码 `border-radius: 12px` 收敛到 `var(--radius-md)`（离格字面量清零）。保留项：媒体网格卡（radius-md 网格语言）、密码卡（radius 20px 视觉签名）、登录卡——均为有意保留。 | `vue-tsc` 无错；Vitest 55 文件 380 例全绿；`build:embed` 重建 dist（index.js 141.95KB / gzip 55.29KB） |
| **T-44**（媒体播放 P1+P2 与门禁批） | **P1**：媒体库页内视频 / 图片态加 `N`/`P`/`Home`/`End` 队列键盘导航（视频另加 `[` `]` 调字幕偏移），4 个切换按钮补 `data-testid`（`media-vid-prev` / `media-vid-next` / `media-img-prev` / `media-img-next`），e2e 不再靠 `title` 文案定位；`media.videoPrefs` 4→7 字段（`subOff`/`subLabel`/`subDelay`），字幕轨与偏移随片源沿用，`vidPickTrack()` 显式选轨写偏好（默认轨点第 1 条时下标不变、watcher 不触发）；`useImageStage.ts` 导出 `preloadRadius()` 按 Network Information API 降级（`saveData`/2G→0、3G→1、其余→2）；`pushPlayerHistory()` + `popstate` 让浏览器后退先退出播放态。**P2**：合并 `year`/`month` 双 watcher（改年份只发一次列表请求）；新增真实帧率门禁（400 项滚动 800ms，rAF 采样均帧 <40ms / p95 <80ms / 帧数 >20）、断点横向溢出门禁（375/768/1440 下 `scrollWidth - clientWidth` ≤1）、主题对比度门禁（深色 + `cloud`，正文 ≥4.5 / 辅助 ≥3）；`.combo__tbtn` `min-height: 32px`（原 23px，与同排控件不齐）、`--l-border`/`--l-green` 补别名、`--page-max-fluid` 上限 1613→1600；**T-16 棘轮基线 373→317**（373 留了 56 个空位，等于没锁住）。 | Vitest 60 文件 419 例、Playwright 全量 191 例全绿；`vue-tsc -b` 无错 |


> **T-05 选型说明**：最初候选是「短时效签名 URL」与「`?token=` 加 TTL + 来源绑定」。两者都要新增签名密钥与过期逻辑，且 Android 外部播放器、旧书签仍得留 query 兜底，收益有限。改走 **HttpOnly Cookie** 的好处是令牌彻底离开 URL（历史/referrer/代理日志都不留痕），且不改动任何媒体接口签名；代价是需要一条 CSRF 边界规则——**Cookie 只对 GET/HEAD 生效**，写操作必须带 `X-Token`，这条已由 `TestMediaCookieIgnoredOnWriteMethods` 钉死。

### T-04：配对链路（比 T-05 更严重的一处）

复核时发现，原实现把**全局访问令牌**（`cfg.Token`，等价永久 admin）同时暴露在三个地方，任何同网段设备都能拿到：

1. `PairInfoFor` 把 `Token` 填进 payload，而这份 payload 被 **UDP 广播每 3 秒发一次**；
2. `GET /api/pair` 是公开接口（注册在更具体的路径上，绕过 `withToken`），直接返回它；
3. `GET /pair` 公开配对页把它**明文打印**在页面上。

改法：

| 位置 | 现在 |
|---|---|
| `paircode.go`（新） | 配对码池：`randHex(16)`、TTL 120 秒、命中即删（单次使用）、池上限 16、绑定签发者的 `userID/username/role` |
| `PairInfoFor` | 骨架 `pairInfo(ip, code, expiresIn)`；公开调用 `code=""` → payload 与 URI **完全无凭据** |
| `PairInfoForConnect` | 仅已登录时调用，签发一枚码；URI 同时带 `&code=` 与 `&token=`（后者只为 2.4.x 及更早 App 的解析兼容，值与码相同） |
| `GET /api/pair/qr` | 公开，只渲染**地址**二维码（`/pair` 页用）；渲染时不签发任何码 |
| `GET /api/pair/qr/connect` | **`accessUser`**，带码二维码只能由已登录者签发，否则等于把凭据公开给全网段 |
| `POST /api/pair/claim` | 公开；`Take` 掉码后 `auth.NewSession` 发**全新** token（与码无关，真正的单次使用） |
| `withToken` | 新增一条：凭据不是全局令牌、也不是会话时，试 `pairCodes.Take` → `auth.AdoptSession`（**沿用原字符串**，否则老 App 立刻 401）。升级后是普通会话：出现在「活跃会话」里、可单独吊销、受闲置锁定与 `sessionMaxDays` 约束 |
| 公开 `/pair` 页 | 去掉令牌段落，改为提示「要扫码直连请在已登录的管理端生成」 |
| Web `PairView` / `SetupWizard` | 二维码改用 `/api/pair/qr/connect`；配对页加「2 分钟有效 / 刷新二维码」提示（`qrNonce` 驱动重新请求） |

**残留风险（已记录，未做）**：老版本 App 把码当 token 长期使用，所以这枚码在被使用后**不会**按 120 秒过期（它已经变成会话，受 30 天 `sessionMaxDays` 与闲置锁定约束）。要让码真正「用一次就失效」，需要 Android 改为读 `code=` 并调 `POST /api/pair/claim`——这需要递增 `versionCode` 并重新发 APK，留给下一轮 Android 批次。

回归：`go vet ./...` 干净、`go test ./...` 全绿（19.2s，新增 `paircode_test.go` 11 例）；`vue-tsc --noEmit` 无错、Vitest 53 文件 375 例全绿。

---

## 附录 A：复核修正明细

| # | 原文结论 | 复核结果 | 依据 |
|---|---|---|---|
| 1 | P-1 / T-06：传输页每秒主线程两次 SQLite runBlocking | ❌ **已修**。`refresh()` 已 `withContext(Dispatchers.IO)` + `dbRefreshing` 防重入；poller 仅在传输 Tab 可见时跑 | `ui/tabs/TransferTabController.kt` 的 poller 与 refresh 实现（注释即修复说明） |
| 2 | Web `loadMore` 无去重 | ❌ **有去重**（`new Set` + filter） | `web/src/stores/browse.ts` loadMore |
| 3 | `.part` 只由新上传触发清理 | ❌ **每 6 小时清理** 24h 空闲会话及 `.part` | `server/housekeeping.go:47` |
| 4 | 回收站「零容量约束、长期无限增长」 | 🔧 **有保留期**（默认 30 天）+ 每 6h 自动清理；缺的是**字节上限** | `config.go:34-36`、`trash.go:454`、`housekeeping.go:29` |
| 5 | S1：Android `url(withToken)` 同病 | 🔧 **已收口**，仅剩 1 处（外部应用打开附件）+ `TokenUrlTest` 护栏 | `SpaceActivity.kt:1326`；`app/src/test/.../TokenUrlTest.kt` |
| 6 | 会话超时 `security.go:80`，不可配 | 🔧 行号应为 **`config.go:78-80`**；`IdleLockMinutes` **已可配**（`settings.go:123`）；语义是闲置锁定 | `config.go`、`settings.go` |
| 7 | P-2：上传限速 `Thread.sleep` 待改 | ✅ **已修**（2026-12-07，`upload()` 转 suspend + `delay()`，PhotoBackup 以 `runBlocking{withContext(IO)}` 桥接；原「不做」判定被低风险顺手落地取代） | `ClientUpload.kt`、`backup/PhotoBackup.kt`；提交 c7f12cf1 |
| 8 | CI「4 条工作流」 | 🔧 **3 个 yml / 6 个 job**，漏了 `design-tokens` 与 `vuln-scan` | `.github/workflows/` |
| 9 | `DEVELOPMENT_STATUS` 只有两行滞后 | 🔧 审计时为**五处**；复核期间 Android 行已被并发会话修正，**仍剩四处**（服务端 1.18.29、Web 2.5.0、`1.8.50/vc59`、测试规模） | `docs/DEVELOPMENT_STATUS.md:11-13/27-28` |
| 10 | 索引「16+」 | 🔧 `index.go` **15 个**，全库 19 | `grep -c "CREATE INDEX"` |
| 11 | Web 离格字号 4 档 | 🔧 **7 档**（补 14px×4、18px×2、23px×1） | `font-size:` 直方图 |
| 12 | 断点「10 档」 | 🔧 **11 档**（补 420/520/1200） | `@media` 统计 |
| 13 | `backup-data.ps1` 是「裸 Copy-Item」 | 🔧 `:49` 行号准确，但脚本已是 **manifest v2**（每文件 sha256 + 格式版本 + 越界校验）；一致性风险结论不变 | `scripts/backup-data.ps1`、`scripts/linnas-state.ps1` |
| 14 | 工作区「12 个 Android 文件未提交」 | 🔧 **4 modified + 5 个临时脚本 untracked**；点名的 `.tmp_snap/`、`.tmp_t1_patch*.py` 不存在 | `git status --short` |
| 15 | `VaultActivity.kt` 1371 行 | 🔧 **1509 行** | `wc -l` |
| 16 | Web e2e「竞态覆盖未知」 | 🔧 已有 **26 spec / 175 例**，是覆盖度待核对而非空白 | `web/e2e/*.spec.ts` |
| 17 | 未提 `AGENTS.md` 数据目录错误 | ➕ **新增 T-31** | `AGENTS.md` vs `server/datadir.go` |
| 18 | 未提源码文本护栏体系 | ➕ **新增 T-32** | `TokenUrlTest`/`I18nGuardTest`/`DataAccessGuard`/`ComposeDrawableGuard`/`PerfBudgetTest` |
| 19 | 未发现「默认数据目录解析错」 | ➕ **新增 T-33**：`linnas-state.ps1` 无 UTF-8 BOM，PS 5.1 按 GBK 解码时中文注释吞掉下一行，`$script:LinnasDataDirName` 变空 → 默认数据目录解析成 `server/`，不传 `-DataDir` 的备份是空目录 | 实测 `Resolve-LinnasDataDir` 返回 `E:\...\server\`；补 BOM 后返回 `server\linnaspro-data` |

---

## 九、2026-12-08 二次复核整改（S 级清零）

两轮追加审查（整体一致性 / 页面布局功能性能）由软件团队三维度并行完成：架构师查文档与布局、工程师查代码漏洞与功能、QA 做实测。所有 P0/P1 结论均经主理人独立复核。**8 项 S 级已全部修复并发版**（服务端 1.18.40 / Android 2.4.29（vc240）/ Web 2.5.10 无 UI 源码改动故未升）。

| ID | 问题 | 修复 | 证据 |
|---|---|---|---|
| S1 | 公开接口绕过限流：更具体 pattern 优先于 `/api/` 链 | 新增 `publicAPI()` 统一链（限流→审计→设备→日志，无 withToken），7 条公开接口改挂；同步豁免分享/收集箱设备门禁（并排除 archive/discard 管理段） | `api.go:164-175,196`；`devices.go:355-375` |
| S2 | 回收站上限升级默认值错误（上轮 T-03 引入） | 缺 `trashMaxMB` 键→0（不限制）、负值→0、新装→10240 | `config_store.go:47-59` |
| S3 | Android 扫码只写 token 不写全套会话 | 新增 `ScannedPairing.saveClaimedSession()`：`setSession` + 角色 + mustChangePassword + saveSessionMeta | `ScannedPairing.kt` |
| S4 | 扫码 claim 在主线程跑阻塞网络 | `withContext(Dispatchers.IO)` 包住 `client.claimPair()` | `MainActivity.kt:111` |
| S5 | 二维码 TLS 指纹解析后丢弃 | `applyFingerprint()` pin + 一次性 trust manager（claim 阶段 baseUrl 未切） | `ScannedPairing.kt`、`TlsTrust.trustManagerFor()` |
| S6 | WebDAV 非恒定时间比较 + query token 写方法 + 无限流 | `subtleEqual`；`?token=` 仅读方法；`/dav/` 挂限流 | `webdav.go:30-42,93`；`api.go:160` |
| S7 | 写操作可纯 `?token=` 鉴权 | `withToken` 的 query 兜底限定 GET/HEAD | `api.go:343` |
| S8 | 禁用用户旧会话仍可用 | `Get()`/`userDisabled()` 拒绝 Disabled=true，`authorize()` 纵深校验；空 UserID 不受影响 | `security.go:389,643` |

**QA 两轮验证**：Round 1 三端全量（server 592 测试函数、Android 713 例 0 失败、web 类型检查）；Round 2 针对 S1 设备门禁回归复验。S1 首次修复曾引入「分享链接被拉黑设备 403」回归，Round 2 查出后已修（含 archive/discard 保留段精确化）。测试质量两处弱点也已改：删掉读源码字符串的假测试、429 改真实高频请求。

**残留（未修，供决策）**：① S8 禁用态目前无 API 写入路径（`handleUsersUpdate` 只接受 password/role），需手工改 `users.json`；② `userDisabled()` 对查不到用户放行（备份恢复导致 users.json 与 sessions.json 不一致时旧 token 可用）；③ `deviceGateExempt` 是黑名单式，未来新增 `/api/inbox/*` 管理接口需同步排除；④ e2e 曾实测 173/178，5 红全是测试过时（选择器 `.tctask__op` vs `.tctask__ops`、combo 按钮数），已修测试后 178/178 全绿；⑤ 测试规模数字失准：实测 Vitest 55 文件 380 例、server 131 文件 583 函数（上轮后再增）、Android 112 文件、e2e 27 spec/178 例。

---

*生成：2026-12-07 审计会话（服务端 / Web / Android 三端全量静态审核 + 构建测试实测）；2026-12-07 20:40 按当前代码复核修订；2026-12-08 追加二次复核整改章节。*
