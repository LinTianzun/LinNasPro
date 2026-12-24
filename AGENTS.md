# AGENTS.md — 面向 AI / 协作开发者的仓库约定

本文件给在本仓库工作的 AI 编码助手与人类贡献者提供最小必要上下文与硬性约定。开始改动前，先读 [README.md](README.md)、[PLAN.md](PLAN.md) 与 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 项目简介

LinNasPro 是局域网内的「本地云盘 / NAS」：一台 Windows PC 挂外置硬盘跑 Go 服务端，手机（Android）与浏览器在同一 WiFi 下像云盘一样上传 / 浏览 / 下载并在线播放视频；可选通过 Tailscale 远程访问。数据保存在自己的硬盘，不依赖第三方云。

**项目渊源**：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**——保留原版局域网云盘核心，持续完善服务端、以 Vue 3 重写 Web 管理端，并对 Android 做渐进式现代化（分层 / 状态机 / Jetpack Compose 试点）。仓库保留原版历史提交；涉及"原版行为"的判断可对照原版仓库。

## 目录结构

```
server/     Go 服务端 + 内嵌 Web UI（单文件 exe），模块见 docs/ARCHITECTURE.md
android/    Android 客户端（Kotlin + Media3/ExoPlayer，Gradle 工程）
web/        Web 管理端新版（Vue 3 + Vite + TypeScript，重构中；构建产物最终替换 server/ui/dist）
docs/       架构 / 状态 / 历史文档与截图
scripts/    release.ps1、backup-data.ps1、restore-data.ps1 等 PowerShell 脚本
shots/      各版本界面预览截图
release/    构建产物（APK / 服务端 exe，已被 .gitignore 忽略）
```

根目录还有：`README.md`（总览）、`PLAN.md`（里程碑与历史）、`RELEASING.md`（构建发布）、`DESIGN.md`（Android 设计系统）、`DATA_BACKUP.md`、`ANDROID_TESTING.md`、`CHANGELOG.md`；`docs/FEATURE_ROADMAP.md`（后续候选）、`docs/COEXISTENCE.md`（与上游 LinNAS 的共存硬约束）。

> **硬约束（改端口 / 发现标识 / 图标 / 数据目录前必读）**：LinNasPro 必须能与上游 [LinNAS](https://github.com/LinTianzun/LinNAS) 同机、同网段并存。端口、mDNS 类型、发现魔数、数据目录、托盘与 Android 图标都不得与上游重名或重值，详见 [docs/COEXISTENCE.md](docs/COEXISTENCE.md)；`server/coexistence_test.go` 会在 CI 里挡住回退。

## 组件与版本（各自独立演进）

| 组件 | 当前版本 | 版本号位置 |
|---|---|---|
| Windows 服务端 | 2.0.67 | `server/config.go` 的 `const Version` |
| Android 客户端 | 2.4.148（versionCode 359） | `android/app/build.gradle.kts` |
| Web 管理端 | 2.5.126 | `web/package.json` 的 `version` |

改版本号时同时更新对应 README、`PLAN.md` 与 `RELEASING.md`；两个组件版本号互不推算。

## 构建与测试

服务端（在 `server/` 下）：

```powershell
cd server
go test ./...
go vet ./...
go build -trimpath -ldflags "-s -w -H windowsgui" -o linNasPro-server.exe .
```

- `-H windowsgui` 让 exe 走 GUI 子系统:双击 / 托盘启动不再弹出 CMD 黑窗,代价是**没有控制台**,
  所以启动逻辑始终把日志写进数据目录的 `linnas.log`(按 10MB 轮转、保留 3 个备份)。开发调试需要看
  控制台输出时用 `go build`(不带 `-H windowsgui`,控制台子系统)或给 release 版加 `-console`
  (等价环境变量 `LINNAS_CONSOLE=1`):它会尝试接管启动它的父终端,失败就安静回退、日志照常落盘。

- **产物必须校验子系统**：手工 `go build` 极易漏掉 `-H windowsgui`，产出的 exe 双击就会先弹一个
  CMD 黑窗。构建后跑一次 `scripts/check-exe-subsystem.ps1 <exe 路径>`（读 PE 可选头 Subsystem，
  2=GUI / 3=Console），`scripts/release.ps1` 已经把它做成强制门禁。

- **exe 图标走资源对象，不要手工塞 PE**：`server/rsrc_windows_amd64.syso` 是 `go run ./tools/genrsrc -ico assets/linNasPro.ico -out rsrc_windows_amd64.syso` 的产物（纯标准库 COFF 生成器，见 `server/tools/genrsrc`）。改了 `assets/linNasPro.ico` 之后**必须重新生成 syso 再 `go build`**，否则 exe 仍是旧图标；`TestRsrcObjectWellFormed` 会校验 syso 的段结构与组图标条目数。

- Go 1.27；SQLite 用 `modernc.org/sqlite`（纯 Go，无 CGO，保证单 exe）。
- Web UI 用 `//go:embed ui` 内嵌；改 `server/ui/` 后**必须重新 `go build`** 才生效。开发时可用 `-ui-dir <目录>` 或 `LINNAS_UI_DIR` 直接读磁盘目录、免重建。

Android（在 `android/` 下）：

```powershell
cd android
.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat --no-daemon :app:connectedDebugAndroidTest   # 需设备 / 模拟器
```

- `minSdk 24 / targetSdk 34 / compileSdk 34`，JDK 17+，Gradle Wrapper 8.7。

Web 管理端新版（在 `web/` 下，Node ≥18）：

```powershell
cd web
npm install          # 首次
npm run dev          # 开发:/api 代理到运行中的服务端(默认 52780),旧 UI 不受影响
npm run test         # Vitest 单测
npm run build        # 类型检查(vue-tsc)+ 构建,产物到 web/dist
npm run build:embed  # 构建 Vue UI 并输出到 server/ui/dist 供 go:embed;改 UI 后必须先跑这步再 go build
```

- 新 UI 鉴权走 `X-Token` 头;设计 token 与 Android 端 DESIGN.md 同源(`web/src/styles/tokens.css`,色值取自 `android/.../colors.xml` 十主题)。
- `web/` 的 node_modules 已被忽略,不会被 go:embed 卷入;UI 已切换为 Vue 3 版(当前 1.5.1),改 `web/` 后流程:`npm run build:embed` → `go build`。

发布与数据：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1     # 构建带版本号产物 + SHA256
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\backup-data.ps1 -Destination <目录>
```

- **服务端 / Web 版本号一旦更新，必须重新打包 exe 并落到 `release/`**（UI 是 `go:embed` 进 exe 的，所以 Web 版本变化同样要重打包）：
  `npm run build:embed`（在 `web/` 下）→ `powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -ServerOnly`。
  产物固定为 `E:\project\LinNasPro\release\linNasPro-server-<版本>-windows-amd64.exe` 与同名 `.sha256`。
  若该版本已存在，先确认是有意重做再加 `-Overwrite`，否则先递增版本号。

## 硬性约定 / 注意

- **运行期数据目录** `server/linnaspro-data/`（新默认；旧版 `server/linnas-data/` 仅当新目录不存在且旧目录存在时沿用。可用 `LINNASPRO_DATA` / `LINNAS_DATA` 覆盖，解析规则见 `server/datadir.go`）已被忽略，勿提交：含 `config.json`、`users.json`、`shares.json`、`audit.log`、`index.db`（WAL）、`thumbs/`、`transcode/`。
- **不要提交构建产物与本地文件**：`release/`、`server/*.exe`、`*.apk`、`linnaspro-data/`（及旧 `linnas-data/`）、`ui-preview/`、`*.bak`、`*.part` 等，见 `.gitignore`。
- **安全**：日志 / 文档 / 提交里不要出现密码、token、会话串等敏感值；`.md` 文件保持 UTF-8。
- **含中文的 `.ps1` 必须存为 UTF-8 with BOM**：Windows PowerShell 5.1 对无 BOM 的 `.ps1` 按系统 ANSI（GBK）解码，UTF-8 中文字节会被错位，**可能把下一行的换行符一并吞掉**。`scripts/linnas-state.ps1` 就曾因此让 `$script:LinnasDataDirName = "linnaspro-data"` 被并进上一行中文注释，导致默认数据目录解析成 `server/`（而不是 `server/linnaspro-data`），备份出来是空目录。改写 `.ps1` 后用 `[System.IO.File]::WriteAllText($p, $text, [System.Text.UTF8Encoding]::new($true))` 落盘，并跑一次对应脚本验证。
- **截图基线与 OS 绑定**：Roborazzi 的像素比对受字体栅格化影响，Windows 与 ubuntu 结果必然不同。
  `app/build.gradle.kts` 按 `os.name` 选 `src/test/snapshots`（Windows）或 `snapshots-linux`（CI）。
  改界面后 `:app:recordRoborazziDebug` 重录对应 OS 的基线；比对失败先看
  `app/build/outputs/roborazzi/*_compare.png`，确认是有意改动再重录。详见 [ANDROID_TESTING.md](ANDROID_TESTING.md)。
- **Compose 页面测试用底座**：新写页面级测试请用 `ui/testkit/ComposeTestKit.kt` 的
  `setContentThemed { }`（真实主题，避免 fallback 颜色）、`MainDispatcherRule`（Main 换测试调度器）、
  `Fixtures`（固定数据）。`ComposeTestKitTest` 会自检底座本身仍可用。详见 [ANDROID_TESTING.md](ANDROID_TESTING.md)。
- **测试随改动提供**：Go 单测与实现同目录（`*_test.go`）；Android 单测在 `android/app/src/test/`；Web 端单测在 `web/src/**/*.test.ts`（Vitest）。动到下载协议、索引、鉴权、回收站、Zip、WoL 等请在对应 `*_test.go` 增补断言；动到 Web 端纯逻辑（格式化、上传协议、图表）请补 `*.test.ts`。
- **e2e 里滚动用滚轮，别直接改 `scrollTop`**：`BrowseView` 换目录 / 换视图后会进入 1.5 秒的「恢复上次位置」窗口，`onMainScroll` 会把程序化改动的 `scrollTop` 拉回目标值（通常是 0），表现为「滚了没反应」。真实滚轮 / 触摸 / 按键会触发 `cancelScrollRestore`，所以测试用 `page.mouse.wheel()` 滚，既贴近真实操作也不会和恢复逻辑打架。
- **聚合卡片的 `content-visibility` 只给网格**：列表行是 44px 的密集交互行（勾选 / 恢复 / 永久删除都在行尾），跳过渲染会让滚动后的命中点落在渲染前坐标上，e2e 与快速点击都会点偏（`trash-purge` 曾被详情栏拦截）。改这块前先跑 `aggregate.spec.ts`。
- **聚合列表分页是可选的**：`GET /api/favorites|collections|shares|trash` 的 `limit/offset` 不传时必须保持老响应形状（回收站仍是裸数组），传了才带 `total/offset/limit`；前端分页封装同时兼容裸数组与 `{items}`。写 e2e mock 时要匹配带查询串的 URL（收藏/合集/回收站用 `**/api/xxx*`，分享用 `/\/api\/shares(?:\?|$)/` 正则，别把 `/api/shares/qr`、`/api/shares/update` 一起吃掉）。
- **目录深链与 hash 路由**：文件浏览的 `?lib=&path=` 由 `browseRoute.ts` 统一归一，进入目录写 URL（push，留历史），面包屑/左栏/定位用 `setDirQuery()`（replace，不留重复历史），聚合/类型/下钻各自接管 query。e2e 读 query 必须从 `location.hash` 里 `?` 之后解析——Vue Router 是 hash 模式，`new URL(page.url()).searchParams` 永远是空的。
- **聚合筛选与三态**：`q/kind/lib/from/to` 已下沉服务端，`total/offset/limit` 在「分页或筛选」任一情况都下发；前端缓存键必须带筛选快照（`aggQueryKey`），首次加载失败才用整块错误态，已有数据时失败保留列表并给内联错误条，`aggViewRows` 在这段时间跳过没生效的筛选。新状态标统一走 `AggStatusTag.vue`（图标 + 文案 + 语义色 + `data-status`），别再在卡片里手写带色 chip。
- **状态标与扁平约束（第二批后）**：库卡/文件卡的离线、只读、介质类型、隐藏都走 `AggStatusTag`——需要定位（如封面右上角）就给组件加 `class` 覆写 `position`，别复制一份外观；`mediaType` 为 `Unspecified` 不渲染。悬停与选中态一律「描边 + 底色 + `outline`」，不要再加 `box-shadow`（`LibraryGrid` / `FileEntry` / `FileToolbar` 已清 5 处）。文件卡图标区不要用 `background-blend-mode`（`soft-light` 等在低端 GPU 上走慢路径，深浅主题观感也不一致）。
- **左栏数字只有一种口径**：范围栏右侧一律是「文件数」，容量只出现在 `title` 与右侧详情面板；`driveOf()` 只对 Windows 路径返回盘符，非 Windows 返回空串（否则两个库都叫「本地 · xxx」）。窄列下先省略名称、不要让状态标被压成「离…」（`.librow__title > :deep(.aggstatus) { flex: none }`）。
- **媒体库 e2e 的 mock 必须尊重 `offset/limit`**：`/api/media` 的 mock 若对每次请求都返回全量，自动「加载更多」会把同一批数据重复追加（60 项变 120 项），胶片条等列表断言会假红。按真实分页切片即可（`hits.slice(offset, offset + limit)`）。
- **文件夹分组在「加载更多」后保持收起是刻意行为**：用户手点过的收起状态不能被滚动重新铺开。门禁要断言分组计数增长、收起预览卡片数不变、手动「展开全部」后新项进入 DOM，不要断言收起预览自动变长。
- **聚合页键盘与文件列表互斥**：`BrowseView` 里有两套 `useHotkeys`——文件列表靠 `navEnabled`（已加 `!aggScope && !typeKind`），聚合范围靠 `aggNavEnabled`。加新按键前先确认它在哪一侧生效，否则同一按键会同时移动两个光标。Delete 在回收站是**恢复**（`aggNav.ts` 的 `aggDeleteAction`），不是永久删除。
- **分享二维码不要走 `/api/qr?text=`**：那条路径会把完整分享链接（含分享码）写进访问日志/referrer；用 `GET /api/shares/qr?id=xxx`，服务端按 id 查记录后拼链接再编码。
- **源码文本护栏（棘轮，别绕过）**：仓库有一批扫描源码文本的护栏测试，各自锁一类回归——改代码前先知道它们挡什么：
  - `TokenUrlTest`（Android）：token 不得进 URL/日志（除白名单）；
  - `I18nGuardTest`（Android）：硬编码中文只减不增；
  - `DataAccessGuard` / `ComposeDrawableGuard`（Android）：数据访问与 Drawable 资源的分层约束；
  - `PerfBudgetTest`（Android）：性能预算；
  - `ColorTokenGuardTest`（Android）：界面不得写死 `Color(0xFF......)`，颜色只走 tokens.json / `LinNasAccents`；
  - `LazyComposeTest`（Android）：首页 / 媒体 / 传输 / 我的四页只在首次进入时组合、文件页详情栏只在双栏装配、传输轮询只在前台跑；
  - `UpdateIntegrityTest`（Android）：更新包 sha256 校验链路与「拒绝降级」不得被绕过；
  - `BiometricKeyHardeningTest`（Android）：敏感串密钥必须要求「设备已解锁」、旧密钥密文必须迁移且旧密钥删除、密钥不得改成 per-use 认证；
  - `web/src/styleGuard.test.ts`：Web 裸 `<button>` 只减不增（新代码用 `LnBtn`；基线 316）。
  - `web/src/stores/safeStorageGuard.test.ts`：Web 本地存储读写必须走 `web/src/lib/safeStorage.ts`（禁止裸 `localStorage`/`sessionStorage`，隐私模式降级不抛错）。
  - `web/src/features/vault/vaultViewSplitGuard.test.ts`：VaultView 拆出 useVaultFlat 的防回抄棘轮——VaultView.vue ≤3900 行（3841）、useVaultFlat 关键符号在 return、VaultView 不得回抄 `loadFlat`/`flatSeq`/`flatPageSize`。
  - `web/src/features/browse/browseViewSplitGuard.test.ts`：BrowseView 拆出 useBrowseTypeView 的防回抄棘轮——BrowseView.vue ≤3650 行（3594）、useBrowseTypeView 关键符号在 return、BrowseView 不得回抄 `loadType`/`typeScrollLoadTimer`/`openTypeScope`/`typeNavEnabled`。
  - `web/src/features/media/mediaViewSplitGuard.test.ts`：MediaView 拆出 useMediaDupInfo 的防回抄棘轮——MediaView.vue ≤2550 行（2549）、useMediaDupInfo 关键符号在 return、MediaView 不得回抄 `openDuplicates`/`dupTimer`/`showInfo`。
  - `web/src/features/storage/storageOverviewTabSplitGuard.test.ts`：StorageOverviewTab 拆出 useStorageOverviewBreakdown / useStorageOverviewStale 的防回抄棘轮——StorageOverviewTab.vue ≤2095 行（2090）、两个组合式关键符号在 return、StorageOverviewTab 不得回抄 `loadBreakdown`/`toggleDir`/`breakRows`/`loadStalePreview`/`staleThumb`/`openStale`/`STALE_DAYS`。
  - `web/src/features/space/spaceViewSplitGuard.test.ts`：SpaceView 拆出 useSpaceSearch / useSpaceFiles / useSpaceBatch 的防回抄棘轮——SpaceView.vue ≤1800 行（1774）、三个组合式关键符号在 return、SpaceView 不得回抄 `jumpToSeq`/`runSearch`/`openFiles`/`previewFile`/`enterSelect`/`submitForward`/`confirmBatchDelete`。
  - `web/src/features/combo/comboViewSplitGuard.test.ts`：ComboView 拆出 useComboFlat / useComboDrag / useComboMorePop 的防回抄棘轮——ComboView.vue ≤1470 行（1444）、三组合式关键符号在 return、ComboView 不得回抄展平（`fetchFlatFromMedia`/`fetchFlatFromLs`/`dedupeFlat`/`flatCache`）与拖拽/菜单实现，document 监听归组合式、`moreBtn`/`morePop` 模板 ref 留主文件。
  - `web/e2e/performance.spec.ts`：三条渲染硬门禁——长列表真实帧率（400 项滚动 800ms，rAF 采样均帧 <40ms、p95 <80ms、帧数 >20）、
    断点横向溢出（375 / 768 / 1440 下 `scrollWidth - clientWidth` ≤1）、主题对比度（深色 + `cloud` 浅色，正文 ≥4.5、辅助 ≥3）。
  - `web/e2e/browse-dir-deeplink.spec.ts`：文件浏览目录深链——`?lib=&path=` 直达子目录、进目录写回 URL、面包屑清 path、浏览器后退回上一级；
  - `web/e2e/browse-aggregate-consistency.spec.ts`：四个聚合范围的一致性——收藏/合集/分享/回收站都能多选且浮条动作按范围注入、
    来回切 scope 命中缓存不重复请求、回收站保留天数读设置（0 = 长期保留）、网格卡片的 `content-visibility` 兜底、
    三态失败重试与内联错误、状态标 `data-status` 与栅格密度自适应。
  - `ThumbLoaderGuardTest`（Android）：热点列表页缩略图必须走 `ui/Thumbs.kt` 的 `loadThumb`（按控件尺寸 + `INEXACT` 解码），`ImageLoader` 必须显式设内存缓存上限；
  - `TypographyGuardTest`（Android）：**整个 `app/`**（除 `compose/LinNasDesign.kt`）裸 `N.sp` 字面量只减不增（基线 86，2026-12-11 重设；旧版只扫 `ui/` 形同虚设）；
  - `ScreenshotBaselineGuardTest`（Android）：Roborazzi 基线 ≥40 张且关键页在、基线必须按 OS 分目录
    （`snapshots/` vs `snapshots-linux/`）、CI 必须真跑 `:app:verifyRoborazziDebug` 且失败时给出可操作提示；
  - `PairErrorMessageGuardTest`（Android）：`ApiException` 必须携带 HTTP `code`，扫码 claim 失败必须按 5xx / 403 / 其余分流，不得一律报「配对码过期」；
  - `SecurityHardeningTest`（Android）：跨主机重定向必须剥凭据头、设备标识必须是随机值而非 FROM ANDROID_ID 派生、
    `ShareReceiver` 不得再声明 `text/plain` 且纯文字来源必须有页面提示、广播发现的服务器必须标「未验证」并二次确认；
  - `DialogsAndInputGuardTest`（Android）：业务代码不得再用 AppCompat `AlertDialog`、View 版 `Sheet` 类不得复活、
    登录密码框必须禁自动填充与输入法学习、相册备份必须排除截图与下载目录；
  - `P2RegressionTest`（Android）：分享 URI 必须持久化授权、`clearAll` 必须删盘上文件、非 206 响应先归零再算总长、
    重启后未完成下载必须重新入队、翻页失败必须可重试、字幕选择必须跨集记住、多音轨可切且换集复位、
    按 Home 必须进画中画、保险箱/图片/分享必须 `FLAG_SECURE`、保险箱解锁一次后进程内保持
    （不得退后台自锁；重新验证仅在手动锁定/修改密码/退出登录/升级/进程被杀）；

  - `SheetUnificationGuardTest`（Android）：播放器 5 个竖屏弹层必须关掉 Material 拖拽（`isDraggable = false`）
    并挂共享 `rememberSheetDragState`，`PlayerSheetCard` 必须用共享 `SheetDragHandle`；空间附件「保存到」必须走
    `DirBrowserSheet`（面包屑 + 回上级 + 当前目录保存），不得退回「每层重开 ActionSheet」。
  - `LargeFontGuardTest`（Android）：任何 `LinNasType.TITLE` 标题必须 `maxLines = 1`；页头文字按钮必须
    `TextOverflow.Ellipsis` 且限宽（160dp）；多选计数必须省略；文件页排序不得再用 View `PopupMenu`（走 `ChoiceSheet`）。
  - `PlayerControllerSplitGuardTest`（Android）：`PlayerController.kt` 不得超过 1150 行，`PlayerProgressTranscode.kt` / `PlayerWindowController.kt` / `PlayerPlaylistFlow.kt` / `PlayerMediaInfo.kt` 的关键扩展函数必须仍在（防止拆出去的逻辑被复制回主文件或另起一份实现）；
  - `UploadRetryPolicyTest` / `UploadResumeGuardTest`（Android，服务端侧为 `server/upload_test.go` 的 `TestUploadInit*`）：分片失败必须退避重试并从已收字节续传（`resyncReceived` + `seekInput`），暂停/取消/4xx 不得重试；`/api/upload/init` 必须支持 `uploadId` 续传、并对同账号同目录同名同大小的活跃会话复用 `.part`（不得再产生「名字 (1)」从头重传）；
  - `VaultSplitGuardTest`（Android）：`VaultActivity.kt` 不得超过 520 行，`VaultLockPrompt.kt` / `VaultListCore.kt` / `VaultOpeners.kt` / `VaultTransferOps.kt` 的关键扩展函数必须仍在；
  - `SpaceSplitGuardTest`（Android）：`SpaceActivity.kt` 不得超过 700 行，`SpaceMessageList.kt` / `SpaceComposeSend.kt` / `SpaceSelectSearch.kt` / `SpaceAttachmentOps.kt` 的关键扩展函数必须仍在；
  - `FileTabSplitGuardTest`（Android）：`ui/tabs/FileTabController.kt` 不得超过 1050 行，`FileTabBatchOps.kt` / `FileTabSortView.kt` / `FileTabDirPicker.kt` / `FileTabVaultTransfer.kt` 的关键扩展函数必须仍在（防止复制回主文件）；
  - `FavColSplitGuardTest`（Android）：`FavColActivity.kt` 不得超过 950 行，`FavColCards.kt` / `FavColDialogs.kt` / `FavColAddPanel.kt` / `FavColActions.kt` 的关键扩展函数必须仍在（新拆出的页面同理：主文件只留状态与页面骨架）；
  - `ImageComposeGuardTest`（Android）：图片查看器 `ImageActivity` 不得回退 XML 顶栏/底栏（禁 `R.layout.activity_image`、
    `R.id.topBar`、`lateinit var topBar`），必须经 `ImageTopBar(` / `ImageBottomPanel(` / `ImagePageHost(` 承载，
    `activity_image.xml` 不得复活，主文件行数 ≤ 1000，`ui/image/ImageScreen.kt` 必须走 `LinNasType` 与主题色、不得写死 ARGB；
  - `VersionScreenSplitGuardTest`（Android）：`VersionCheckActivity.kt` 不得超过 620 行，正文/待装日志/要点解析
    必须留在 `ui/version/VersionScreen.kt`（`VersionScreen(` / `VersionUiState` / `PendingLogCard` / `pointsOf`），
    状态类不得引用 Activity 生命周期（防止 composable 再堆回 Activity）；
  - `StorageScreenSplitGuardTest`（Android）：`StorageActivity.kt` 不得超过 300 行，15 张卡片 composable 与
    `StoragePage` 必须留在 `ui/storage/StorageScreen.kt`（不得抄回 Activity）；
  - `InboxSplitGuardTest`（Android）：`InboxActivity.kt` 不得超过 420 行，收集箱逻辑必须留在 `ui/inbox/InboxLogic.kt`
    （`inboxExpiry/inboxExpiryText/inboxSizeText/inboxParseExts/inboxToggleAllVisible/inboxValidateCreate`），不得抄回 Activity；
  - `LintGateTest` / `RememberSaveableGuardTest` / `ThemeFallbackGuardTest`（Android）：lint 必须保持
    `abortOnError = true` 且 CI 真调 `:app:lintDebug`、`lint-baseline.xml` 问题数只减不增；`ui/` 下
    `rememberSaveable` 调用数只增不减（搜索框/目录路径等旋转不丢）；`ThemeColors` 兜底色不得写死 ARGB，
    必须取 `?android:attr/textColorSecondary`；
  - `ServerTransferGuardTest`（Android）：传输策略取值归一化（并发 1–16 / 限速 0–1GB/s）、
    中英文案齐全、设置页卡片→保存回调→仓库 `settingsUpdate` 链路不得断；能读到 `server/` 源码时会校验
    `config.go` 的五个 json 字段、`throttle.go` 的播放降速与兜底带宽、上传/下载的限速包装仍在。
  - `P1RegressionTest`（Android）：相册查询必须按 API 分支（29+ `RELATIVE_PATH` / 24-28 `DATA`）且失败不得静默、
    备份失败不得推进水位线、全选只选筛选后可见行、`loadDir` 必须校验请求代号、出队后暂停/取消必须生效、
    续传定位失败必须退化为读丢弃、换字幕必须保留播放意图、睡眠定时回前台必须重挂、锁定必须取消在飞任务并清临时明文、
    保险箱列表不得吞异常。
  - `server/platform_guard_test.go`（服务端）：**Windows 专有符号必须待在平台文件里**——扫 `server/*.go`，
    `syscall.NewLazyDLL` / `syscall.UTF16PtrFromString` / `syscall.UTF16ToString` / `syscall.GetFileAttributes` /
    `syscall.SysProcAttr{` / `golang.org/x/sys/windows` 任一符号都必须带 `//go:build windows` 约束或 `_windows.go` 后缀
    （否则 Linux 构建编译失败，CI 的 go-race job 会红）；平台桩文件（`disks_*` / `fsops_*` / `realpath_*` /
    `tls_trust_*` / `tray_*` / `vault_hide_*`）的符号必须齐全，别删成半个实现。
  - `server/security_split_test.go`（服务端）：`security.go` 只留 HTTP 处理器，鉴权存储（`auth_store.go`）、
    会话（`session.go`）、审计（`audit.go`）、分享（`shares.go`）四个领域文件的关键符号必须在位，
    security.go 不得再堆回领域类型声明、不得超过 1200 行（防回抄棘轮，与 android 端各 SplitGuard 同款）。
  - `server/index_split_test.go`（服务端）：index 域拆分棘轮——`index_store.go` 只留入口 / 结构体 / 共享助手与 schema 迁移，
    扫描（`index_scan.go`）、增量（`index_update.go`）、对账（`index_reconcile.go`）关键符号必须在位；
    `index_store.go` 不得再堆回扫描 / 增量 / 对账实现，并不得超过 468 行（其余 index 文件各有行数上限，只减不增）。
  新增同类护栏请一并登记于此；棘轮基线只在迁移完成后下调。
- **虚拟路径与防穿越**：所有文件访问走 `/libN/...` 虚拟路径，经 `Config.Resolve` 校验；不要绕过。
- **权限模型**：角色 `admin / user / viewer`；新增写接口要在 `security.go` 的 `authorize` 中正确守卫。
- **媒体库 / 排除语义**：`Exclude` 完全隐藏并跳过索引；`MediaHide` 仍索引、可在文件浏览 / 搜索访问，只是不出现在媒体库。
- **破坏性操作需人工确认**：重复文件 / 大文件清理等必须先由用户确认，再走 `POST /api/delete`（进回收站）。

## 变更记录习惯

- 面向用户的改动写进 [CHANGELOG.md](CHANGELOG.md) 与 [PLAN.md](PLAN.md)。
- 当前进度见 [docs/DEVELOPMENT_STATUS.md](docs/DEVELOPMENT_STATUS.md)，任务流水见 [docs/TASK_HISTORY.md](docs/TASK_HISTORY.md)。
- **Android 每次更新都必须让 App 内可检查到更新**：改动 Android 后必须递增 `versionCode`（`android/app/build.gradle.kts`），并运行
  `powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -AndroidOnly`
  产出 `release/linNasPro-<版本>-release.apk` 与 `release/android-version.json`（脚本自动写入 versionName/versionCode/file）。
  脚本默认出 release 签名包；本地调试需要可 attach 的 debug 包时显式加 `-DebugBuild`（产物不可分发）。
  服务端 `GET /api/app/version` 只读取这两个产物；不发版、不递增 `versionCode`，App 内「检查更新」就不会发现新版本。

## 上下文压缩失败时怎么办（写给后续 AI）

本会话的 `compress` 工具会按「消息引用」（`mNNNNN`）折叠历史。引用是**按顺序生成、不可预分配**的，因此以下情况会连续报错，并且**重试同一批区间一定继续失败**：

- 报错 `startId="mXXXXX" is above this session's highest allocated ref (mYYYYY)` —— 说明引用的区间来自**上一代会话**（模型/上游切换会让引用从 m00001 重新计数）或已被折叠；当前会话根本不存在这些消息。
- 报错 `overlaps an earlier range in the batch` —— 同一批里区间互相重叠；区间必须**互不重叠**。
- 报错 `folded nothing — every message in it is already covered by active block(s)` —— 该区间早已被折叠，属于重复提交。
- 连续 3–5 次失败后会出现 **COMPRESS CIRCUIT BREAKER**：本会话后续 `compress` 全部拒绝。

**正确做法（按顺序）**：

1. **立刻停止**，不要重试同一区间，也不要换一个区间碰运气——熔断后所有调用都会失败。
2. 调用 `acp_status` 看**当前这一代**的可压缩区间与最高引用；只压缩它列出的、`startId` 与 `endId` 都不超过最高引用的区间。
3. 一次 `compress` 调用里放**多个互不重叠**的区间（每块以 `mNNNNN–mNNNNN 主题` 开头），不要一个区间一次调用。
4. 如果 `acp_status` 显示「无可压缩区间」，就**直接继续任务**，不要再调 `compress`、也不要轮询 `acp_status`。压缩失败不会损坏会话或文件，只是白费一次调用。
5. 每次模型/上游切换后，`mNNNNN` 引用会重置；**切换后的第一件事是重新 `acp_status`**，不要沿用旧引用。
6. 熔断通常在**新会话/新生成**后自动解除；若换新会话仍复现，按工具描述到 `github.com/ranxianglei/billion-context` 反馈，并附完整报错（含越界区间）。
