# Android 质量 backlog（QUALITY BACKLOG）

> **版本基线**：1.9.55 / versionCode 157 ｜ Android v6 改版（五 Tab + 二级页重绘）已完成，本表把「E 质量」里可执行的部分排成可认领的条目。
> 配套：[ANDROID_RELEASE_RUNBOOK.md](ANDROID_RELEASE_RUNBOOK.md)（发版流程）、[ANDROID_ACCEPTANCE_SIGNOFF.md](ANDROID_ACCEPTANCE_SIGNOFF.md)（真机签收）、[ANDROID_TESTING.md](../ANDROID_TESTING.md)（现有测试与验收清单）。
>
> **量级单位**：人日（d），为「一个人专注完成」的估算，含自测，不含等 CI 的排队时间。
> **优先级**：P0 = 影响可度量性/用户可感知问题，近期必须做；P1 = 收益明确、风险低，排在 P0 之后；P2 = 收益高但依赖多或回归风险高，需前置条件。

## 总览

| # | 项 | 现状 | 目标 | 量级 | 依赖 | 优先级 |
|---|---|---|---|---|---|---|
| 1 | 截图回归（Roborazzi） | 0 处截图断言；Robolectric 4.14.1 + Compose UI 测试环境已就绪，3 个 Compose 测试文件只做语义断言；配色共 10 套（深 5 · 浅 5）组合爆炸 | 首批 **20 张**基线（12 主路径关键屏 × 浅色默认 + 首页/文件/媒体 3 屏深色），CI 出 diff 图，任一屏像素变化即失败并需人工确认 | 2.5–3.5d（接入 0.5d + 基线稳定化 2d + CI 0.5d） | Roborazzi 插件；统一截图规格（固定 360×800dp、关动画、固定字重）；**基线必须与 CI 同 OS（ubuntu）生成**，跨 OS 字体渲染不同会假阳性 | P1 |
| 2 | Compose UI 测试 | 3 个 `createComposeRule` 文件（`FilesUiTest` / `PlayerSheetsUiTest` / `VaultScreenUiTest`），只覆盖 Compose 组件级；23 屏里主 Tab 的页面级流程无断言 | 12 主路径每屏 ≥1 条交互断言（约 35–45 例）：先 Compose 化页面（首页卡片/媒体头部/传输页/设置四屏/关于/维护与索引），View 侧用 Robolectric + Espresso 补关键路径 | 3–4d | Robolectric 4.14.1 + `ui-test-junit4` 已在；需补 `ui-test-manifest`；Activity 级测试需要网络层 fake（见「共通前置」） | P2 |
| 3 | lint 基线冻结 | 无 lint 配置、无 `android/app/lint-baseline.xml`；本地从未跑过 lint（`build/reports/` 只有 tests/）；新增 `.github/workflows/android-ci.yml` 已把 `:app:lintDebug` 纳入 CI | 首轮 lint 生成基线入库；基线只减不增；CI 从「报告模式」转「硬门禁」（新增告警即红） | 0.5–1d | 一次完整 `:app:lintDebug`（需 SDK 34）；逐条确认 Error 级告警（会让 build 直接失败） | P0 |
| 4 | 启动耗时 | 无 macrobenchmark 模块、无冷启动基线；启动路径含 Hilt + Room + Coil 初始化 + 主题读取 + 会话校验 | 建立冷启动 P50/P90 基线（中端机），回归阈值 ≤ +10%；「首页可交互」纳入指标 | 1.5–2d | `com.android.benchmark` macrobenchmark 模块 + AGP 8.x + `profileinstaller`；**必须真机或 Gradle Managed Device**，模拟器数据只作参考 | P0 |
| 5 | 传输页重组热点 | `TransferTabController.kt`（732 行）每秒轮询一次；上传区已按 id 复用行视图（`uploadViews`），**离线区与下载区每秒 `removeAllViews()` 后重新 inflate** `item_transfer` | 离线/下载区照抄上传区复用；每秒「全量重建」降为「只 bind 变化行」；掉帧率 < 1% | 1d | 无需新依赖；验证手段复用 #4（或先用开发者选项「GPU 渲染分析」） | P1 |
| 6 | Coil 缓存 | `LinNasProApp` 实现 `ImageLoaderFactory`：磁盘缓存 64 MiB + 共享 OkHttp（带 `deviceIdentity` 拦截器）；未设内存缓存上限、未按 View 尺寸裁剪、未做 fling 暂停/恢复 | 统一 `loadThumb`/`loadImage` 封装：目标尺寸 + `precision(INEXACT)` + 关键去重；内存缓存上限约 25% 可用内存；列表快速滚动暂停加载；开发构建打命中率日志 | 1–1.5d | Coil 2.6.0 已在；需一次真机对比（同屏 50 张缩略图的请求数与内存峰值） | P1 |
| 7 | Baseline Profile | 无 `baseline-prof.txt`；release 已 R8 + 资源压缩（包体约 6.6 MB） | 生成 profile 覆盖冷启动 + 首页/文件/媒体首屏 + 播放器起播，随 APK 打包；验收启动指标提升 ≥ 10% | 2–3d | #4 的 benchmark 模块（`BaselineProfileRule`）+ `profileinstaller` + 真机/GMD；profile 需在 **arm64-v8a 真机**生成，x86_64 模拟器产物不代表真机 | P2 |
| 8 | 双 adapter 合并 | `MediaGridAdapter` + `MediaFolderAdapter` 两套 adapter、两套 LayoutManager（`flatManager`/`folderManager`），各自一份 `listMode`；切模式/视图时仍有 `notifyDataSetChanged`（`MediaTabController.kt:151`、`:173-174`）；行渲染与封面绑定逻辑重复 | 合并为单 adapter（多 view type：网格卡 / 列表行 / 文件夹行 / 头部卡），切模式只换数据源，全部走 `AdapterDiff.dispatchDiff`，删掉 3 处 `notifyDataSetChanged` | 1.5–2d | 无新依赖；**必须先有 #2 的切换测试兜底**；建议单独提交便于回滚 | P2 |

估算合计：约 **13–18 人日**（不含后续维护：截图基线每改一屏约 +0.2d）。

## 共通前置（建议先做，0.5–1d）

#1 / #2 / #8 都需要同一套测试基础设施，否则每个条目都要重复造轮子：

- **Fake 网络层**：把 `Api`/`SharedHttp` 抽成可注入接口，测试里用固定 JSON 响应（现在 Activity 级测试一旦真连网就不稳定）。
- **固定调度器**：`Dispatchers.setMain(StandardTestDispatcher())`，避免 Coroutine 时序导致的偶发失败。
- **主题包装器**：一条 `ComposeTestRule.setContent` 工具，统一套 `LinNasComposeTheme`（配色/深色/字号可参数化），截图与交互测试共用。
- **测试数据工厂**：`MediaItem` / `FileEntry` / 传输任务的构造器，避免每个用例手写大对象。

## 1. 截图回归（Roborazzi）

**做法**：`roborazzi` + `roborazzi-compose` 接入 `app` 的 `testImplementation`；每屏一条 `captureRoboImage()`；
基线存 `app/src/test/screenshots/`（PNG 需纳入版本库，注意仓库体积——建议只挑关键屏，不要全量 23 屏 × 10 配色）。
**验收**：CI 上截图任务通过；故意改一处颜色后本地/CI 必须变红并产出 diff 图。
**风险**：① 跨 OS 字体渲染差异 → 基线统一在 ubuntu（与 CI 一致）生成；② 时间/网络相关 UI（首页时间、进度）要注入固定值，否则每次 diff；③ 动画要在截图前 `mainClock.advanceTimeBy()` 推完或关闭。

## 2. Compose UI 测试

**做法**：按「页面能打开 → 关键控件存在 → 关键交互生效」三层写；优先 Compose 页面，View 页面用 Robolectric ActivityScenario + Espresso。
**验收**：`./gradlew --no-daemon :app:testDebugUnitTest` 全绿且新增用例数 ≥ 35；CI 时长增加控制在 +3 分钟内。
**风险**：Activity 级测试若走真实 Hilt/网络会不稳定，务必先做「共通前置」的 fake 网络。

## 3. lint 基线冻结

**做法**：
1. 本地跑 `./gradlew.bat --no-daemon :app:lintDebug`，看 `android/app/build/reports/lint-results-debug.html`；
2. 在 `app/build.gradle.kts` 的 `android { lint { ... } }` 里固化配置（`baseline = file("lint-baseline.xml")`、`checkReleaseBuilds`、`abortOnError`）；
3. 首次生成基线入库，CI 去掉「报告模式」，让新增告警直接失败。
**验收**：CI `:app:lintDebug` 绿；修改代码引入一条新告警时 CI 变红；`lint-baseline.xml` 条目数只降不升。
**风险**：`Error` 级告警本就该修，不要为了绿把所有 Error 塞进基线（基线只该兜住历史 `Warning`）。

## 4. 启动耗时

**做法**：新增 `benchmark` 模块（`com.android.test` + macrobenchmark），`StartupTimingMetric` 跑 `timeToInitialDisplay` 与 `timeToFullDisplay`；固定一台中端真机，连续 10 次取 P50/P90，结果记进 `docs/`（可放本表下方附表）。
**验收**：有可复现的基线数字；优化前后对比以同一台机器同一天的数据为准。
**风险**：debug 包不能用于测启动（R8 关掉、体积差 3 倍）→ 必须用 release 包 + 正式签名，且 `profileable` 由 benchmark 模块保证。

## 5. 传输页重组热点

**做法**：把 `renderUploads()` 的「按 id 复用 + stale 清理」模式抽成通用小工具（`reuseRows(container, items, key, bind)`），`renderOffline()` / `renderDownloads()` 改用它；行内点击回调注意别捕获旧 item（用 tag 或 by id 查最新数据）。
**验收**：开发者选项「GPU 渲染模式分析」里传输页每秒的条形明显变短；长列表（≥30 行）滚动不掉帧。
**风险**：进度条动画 `setProgressCompat(pct, true)` 在复用行上要判断 `isNew`（上传区已有正确写法，照抄）。

## 6. Coil 缓存

**做法**：统一缩略图请求（按 `ImageView` 实际尺寸 + `precision(INEXACT)`）；给 `ImageLoader` 配 `memoryCache` 上限；
`RecyclerView` 滚动时 `setPauseRecyclerViewLoading(true)`；开发构建用 `EventListener` 打「命中内存/磁盘/网络」计数。
**验收**：同屏 50 张缩略图，二次进入页面请求数接近 0；滚动峰值内存不高于现状。
**风险**：同一 URL 不同尺寸会各占一份缓存 → 先统一尺寸再开关键去重，否则缓存反而更碎。

## 7. Baseline Profile

**做法**：`baselineprofile` 模块用 `BaselineProfileRule` 采集冷启动与三主 Tab 首屏，生成 `baseline-prof.txt` 并作为 `assets` 随包分发（AGP 8.x 的 baselineProfile 插件已能自动产出）；对比 #4 的基线出报告。
**验收**：启动指标提升 ≥ 10%；`release` 包内确认存在 profile 资产。
**风险**：profile 与 ABI/机型相关，必须真机 arm64-v8a 采集；每次大改首屏要重采，否则收益衰减。

## 8. 双 adapter 合并

**做法**：先补「类型 × 模式 × 视图」三维切换的 UI 测试（#2 的子集，约 6 例），再合并：
单 `RecyclerView.Adapter` + `getItemViewType`（网格卡 / 列表行 / 文件夹行 / 头部卡），单 LayoutManager 选择器随 `viewMode` 切换，数据变化统一走 `AdapterDiff.dispatchDiff`。
**验收**：删掉 3 处 `notifyDataSetChanged`；切换模式/视图/类型仍不闪退（历史上「切换模式闪退」与 span 崩溃都出在这块）；滚动位置与选中态不丢。
**风险**：**高**——媒体页是 23 屏里交互最复杂的之一，务必单独提交、单独回滚；没有测试兜底前不要动。

## 排序建议

```
第一批（P0，约 2–3d）  #3 lint 基线冻结 → #4 启动耗时基线
第二批（P1，约 3.5d）  #5 传输页热点 → #6 Coil 缓存 → #1 截图回归首批 20 张
第三批（P2）           #2 Compose 测试扩面 → #7 Baseline Profile → #8 双 adapter 合并
```

先做 P0 的理由：没有 lint 基线与启动基线，后续所有优化都「无据可依」，也无法证明 v6 改版没有把性能拖垮。

## 明确不做 / 暂缓

| 项 | 原因 |
|---|---|
| 23 屏 × 10 套配色的全量截图矩阵 | 组合爆炸且维护成本高；只挑浅色默认 + 3 屏深色代表 |
| `connectedAndroidTest` 进 CI（真机/模拟器矩阵） | 现有 `ci.yml` 的 `android-emulator` 任务依赖的 `android/gradlew` 未入库，跑不起来；且模拟器上跑 UI 测试慢且不稳，先把 Robolectric/单测做扎实 |
| 把 lint 升级为 `:app:lint`（全变体） | 双变体翻倍耗时，debug 一份足够 |
| 全量 Compose 迁移（View → Compose） | 属功能改造不属质量项；23 屏已 Compose 化常驻页面，剩余二级页按需再迁 |
