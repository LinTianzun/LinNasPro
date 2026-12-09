# Android 质量 backlog（QUALITY BACKLOG）

> **版本基线**：1.9.55 / versionCode 157 ｜ Android v6 改版（五 Tab + 二级页重绘）已完成，本表把「E 质量」里可执行的部分排成可认领的条目。
> 配套：[ANDROID_RELEASE_RUNBOOK.md](ANDROID_RELEASE_RUNBOOK.md)（发版流程）、[ANDROID_ACCEPTANCE_SIGNOFF.md](ANDROID_ACCEPTANCE_SIGNOFF.md)（真机签收）、[ANDROID_TESTING.md](../ANDROID_TESTING.md)（现有测试与验收清单）。
>
> **进度（1.9.60 / E1 质量-工程侧）**：#3 lint 基线冻结、#5 传输页重组热点已闭环；#8 里的 3 处 `notifyDataSetChanged` 已改成 `dispatchDiff`，adapter 合并本体仍未动。细节与证据见文末「已处理记录」。
> **量级单位**：人日（d），为「一个人专注完成」的估算，含自测，不含等 CI 的排队时间。
> **优先级**：P0 = 影响可度量性/用户可感知问题，近期必须做；P1 = 收益明确、风险低，排在 P0 之后；P2 = 收益高但依赖多或回归风险高，需前置条件。

## 总览

| # | 项 | 现状 | 目标 | 量级 | 依赖 | 优先级 |
|---|---|---|---|---|---|---|
| 1 | 截图回归（Roborazzi） | **已建立骨架（E2）**：`io.github.takahirom.roborazzi` 插件 + `roborazzi` / `roborazzi-compose` **1.43.1** 已接入 `app`，`snapshot/SnapshotTest.kt` 用假 UiState 渲染 6 屏并 `captureRoboImage("build/snapshots/<name>.png")`；基线未入库、CI 未接验证任务。原现状：0 处截图断言，配色 10 套组合爆炸 | 首批 **20 张**基线（12 主路径关键屏 × 浅色默认 + 首页/文件/媒体 3 屏深色），CI 出 diff 图，任一屏像素变化即失败并需人工确认 | 2.5–3.5d（接入 0.5d + 基线稳定化 2d + CI 0.5d） | Roborazzi 插件；统一截图规格（固定 360×800dp、关动画、固定字重）；**基线必须与 CI 同 OS（ubuntu）生成**，跨 OS 字体渲染不同会假阳性 | P1 |
| 2 | Compose UI 测试 | **已补 3 屏关键态（E2）**：新增 `ui/search/SearchScreenTest`（历史/提示、分组标题、错误重试）、`ui/offline/OfflineCacheScreenTest`（容量条数值、两个开关、空态）、`ui/trash/TrashScreenTest` 增 Compose 用例（只读账号隐藏「清空回收站」，生产代码门控补齐前 `@Ignore`）。原现状：3 个 `createComposeRule` 文件只覆盖组件级，23 屏页面级流程无断言 | 12 主路径每屏 ≥1 条交互断言（约 35–45 例）：先 Compose 化页面（首页卡片/媒体头部/传输页/设置四屏/关于/维护与索引），View 侧用 Robolectric + Espresso 补关键路径 | 3–4d | Robolectric 4.14.1 + `ui-test-junit4` 已在；需补 `ui-test-manifest`；Activity 级测试需要网络层 fake（见「共通前置」） | P2 |
| 3 | ✅ lint 基线冻结 | 已处理（1.9.60，见文末）：`app/build.gradle.kts` 已加 `lint { baseline = file("lint-baseline.xml") }`，`android/app/lint-baseline.xml` 已入库；首轮 10 条 Error 全部就地修/精准抑制，461 条 Warning 进基线 | 基线只减不增；CI 从「报告模式」转「硬门禁」（新增 Error 即红） | 0.5–1d | 后续每收敛一批就删基线里的行（`updateLintBaseline` 会重写整个 XML） | P0 |
| 4 | 启动耗时 | 无 macrobenchmark 模块、无冷启动基线；启动路径含 Hilt + Room + Coil 初始化 + 主题读取 + 会话校验 | 建立冷启动 P50/P90 基线（中端机），回归阈值 ≤ +10%；「首页可交互」纳入指标 | 1.5–2d | `com.android.benchmark` macrobenchmark 模块 + AGP 8.x + `profileinstaller`；**必须真机或 Gradle Managed Device**，模拟器数据只作参考 | P0 |
| 5 | ✅ 传输页重组热点 | 已处理（1.9.60，见文末）：离线区/下载区改为「任务快照 + 速度文案 + 另存目录名」去重，快照未变化时直接跳过 `removeAllViews()`；`TransferTabController.kt` 现 965 行，1s 轮询保留（上传区本就按 id 复用行视图） | 每秒「全量重建」降为「只重建真变了的帧」；掉帧率 < 1% | 1d | 无需新依赖；验证手段复用 #4（或先用开发者选项「GPU 渲染分析」） | P1 |
| 6 | Coil 缓存（✅ 2.4.36：`loadThumb` 收口 + 内存缓存 25%） | `LinNasProApp` 实现 `ImageLoaderFactory`：磁盘缓存 64 MiB + 共享 OkHttp（带 `deviceIdentity` 拦截器）；未设内存缓存上限、未按 View 尺寸裁剪、未做 fling 暂停/恢复 | 统一 `loadThumb`/`loadImage` 封装：目标尺寸 + `precision(INEXACT)` + 关键去重；内存缓存上限约 25% 可用内存；列表快速滚动暂停加载；开发构建打命中率日志 | 1–1.5d | Coil 2.6.0 已在；需一次真机对比（同屏 50 张缩略图的请求数与内存峰值） | P1 |
| 7 | Baseline Profile | 无 `baseline-prof.txt`；release 已 R8 + 资源压缩（包体约 6.6 MB） | 生成 profile 覆盖冷启动 + 首页/文件/媒体首屏 + 播放器起播，随 APK 打包；验收启动指标提升 ≥ 10% | 2–3d | #4 的 benchmark 模块（`BaselineProfileRule`）+ `profileinstaller` + 真机/GMD；profile 需在 **arm64-v8a 真机**生成，x86_64 模拟器产物不代表真机 | P2 |
| 8 | 双 adapter 合并 | `MediaGridAdapter` + `MediaFolderAdapter` 两套 adapter、两套 LayoutManager（`flatManager`/`folderManager`），各自一份 `listMode`；切模式/视图原先靠 `notifyDataSetChanged`（1.9.60 已改为 `setListMode` → `dispatchDiff`，见文末）；行渲染与封面绑定逻辑重复 | 合并为单 adapter（多 view type：网格卡 / 列表行 / 文件夹行 / 头部卡），切模式只换数据源，全部走 `AdapterDiff.dispatchDiff`，删掉 3 处 `notifyDataSetChanged` | 1.5–2d | 无新依赖；**必须先有 #2 的切换测试兜底**；建议单独提交便于回滚 | P2 |

估算合计：约 **13–18 人日**（不含后续维护：截图基线每改一屏约 +0.2d）。

## 共通前置（建议先做，0.5–1d）

#1 / #2 / #8 都需要同一套测试基础设施，否则每个条目都要重复造轮子：

- **Fake 网络层**：把 `Api`/`SharedHttp` 抽成可注入接口，测试里用固定 JSON 响应（现在 Activity 级测试一旦真连网就不稳定）。
- **固定调度器**：`Dispatchers.setMain(StandardTestDispatcher())`，避免 Coroutine 时序导致的偶发失败。
- **主题包装器**：一条 `ComposeTestRule.setContent` 工具，统一套 `LinNasComposeTheme`（配色/深色/字号可参数化），截图与交互测试共用。
- **测试数据工厂**：`MediaItem` / `FileEntry` / 传输任务的构造器，避免每个用例手写大对象。

## 1. 截图回归（Roborazzi）

**现状（E2 已建立骨架）**：`io.github.takahirom.roborazzi` 插件 + `roborazzi` / `roborazzi-compose`
**1.43.1** 已接入 `app`（`testImplementation`；`testOptions.unitTests.isIncludeAndroidResources` 原已开启）。
`android/app/src/test/java/com/linnaspro/app/snapshot/SnapshotTest.kt` 用假 UiState 渲染 6 个核心屏
（首页 / 文件 / 媒体页头 / 传输任务卡 / 我的 / 回收站）并 `captureRoboImage("build/snapshots/<name>.png")`；
媒体网格与传输页仍是 View 实现，暂只快照其 Compose 部分。基线尚未入库，CI 尚未接验证任务。

- **测试命令**：`./gradlew.bat --no-daemon :app:recordRoborazziDebug`（录图）→ 人工确认 → `./gradlew.bat --no-daemon :app:verifyRoborazziDebug`（比对）；普通 `:app:testDebugUnitTest` 下捕获调用空转，不影响现有在途测试。
- **截图目录**：`android/app/build/snapshots/`（`home.png` / `files.png` / `media.png` / `transfer.png` / `me.png` / `trash.png`；`build/` 已忽略，不提交）；基线入库目录约定 `app/src/test/screenshots/`。

**做法**：`roborazzi` + `roborazzi-compose` 接入 `app` 的 `testImplementation`；每屏一条 `captureRoboImage()`；
基线存 `app/src/test/screenshots/`（PNG 需纳入版本库，注意仓库体积——建议只挑关键屏，不要全量 23 屏 × 10 配色）。
**验收**：CI 上截图任务通过；故意改一处颜色后本地/CI 必须变红并产出 diff 图。
**风险**：① 跨 OS 字体渲染差异 → 基线统一在 ubuntu（与 CI 一致）生成；② 时间/网络相关 UI（首页时间、进度）要注入固定值，否则每次 diff；③ 动画要在截图前 `mainClock.advanceTimeBy()` 推完或关闭。

## 2. Compose UI 测试

**现状（E2 补测）**：新增/扩充 3 个空态/错误态用例文件，断言文案全部取自 `R.string.*`（不新增中文字面量）：

| 文件 | 覆盖 |
|---|---|
| `ui/search/SearchScreenTest.kt` | 空查询显示历史 + 搜索提示；无历史显示空历史提示；有结果时分组标题（`search_group_count`）与结果数出现；错误态显示「重试」 |
| `ui/offline/OfflineCacheScreenTest.kt` | 容量条数值（`512.0 MB / 2.0 GB`、无限额回退）；下载设置两个开关渲染且状态正确；空队列空态文案 + 设置区仍可见 |
| `ui/trash/TrashScreenTest.kt`（原纯函数用例保留） | 可写账号可见「清空回收站」；只读账号应隐藏——生产侧 `FooterActions` 尚未按 `readOnly` 门控，该用例暂标 `@Ignore` |

- **测试命令**：`./gradlew.bat --no-daemon :app:testDebugUnitTest`（Robolectric + `createComposeRule`，无需真机）。
- 关掉 `@Ignore` 的前置改动：`TrashScreen.kt` 的 `FooterActions` 把「恢复全部 / 清空回收站」也纳入 `state.readOnly` 门控。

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

**已处理（1.9.60）**：三步已落地——`app/build.gradle.kts` 加 `lint { baseline = file("lint-baseline.xml"); abortOnError = true }`；首轮 10 条 Error 全部就地修 / 精准抑制（不进基线），458 条 Warning 进 `android/app/lint-baseline.xml`；再次 `:app:lintDebug` 已 `BUILD SUCCESSFUL`（0 issues）。明细与 CI 注意事项见文末「已处理记录」。

## 4. 启动耗时

**做法**：新增 `benchmark` 模块（`com.android.test` + macrobenchmark），`StartupTimingMetric` 跑 `timeToInitialDisplay` 与 `timeToFullDisplay`；固定一台中端真机，连续 10 次取 P50/P90，结果记进 `docs/`（可放本表下方附表）。
**验收**：有可复现的基线数字；优化前后对比以同一台机器同一天的数据为准。
**风险**：debug 包不能用于测启动（R8 关掉、体积差 3 倍）→ 必须用 release 包 + 正式签名，且 `profileable` 由 benchmark 模块保证。

## 5. 传输页重组热点

**做法**：把 `renderUploads()` 的「按 id 复用 + stale 清理」模式抽成通用小工具（`reuseRows(container, items, key, bind)`），`renderOffline()` / `renderDownloads()` 改用它；行内点击回调注意别捕获旧 item（用 tag 或 by id 查最新数据）。
**验收**：开发者选项「GPU 渲染模式分析」里传输页每秒的条形明显变短；长列表（≥30 行）滚动不掉帧。
**风险**：进度条动画 `setProgressCompat(pct, true)` 在复用行上要判断 `isNew`（上传区已有正确写法，照抄）。

**已处理（1.9.60）**：离线区 / 下载区改为「任务快照 + 速度文案 + 另存目录名」去重，快照未变即跳过 `removeAllViews()` 重建；**没有**采用本节原计划的 `reuseRows()` 抽工具重构（对 900+ 行类做大改风险更高）。上传区本就按 id 复用行视图，未动；1s 轮询保留。细节见文末。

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

**已处理（1.9.60，仅 3 处刷新）**：`MediaGridAdapter` / `MediaFolderAdapter` 各加 `setListMode(Boolean)`（内部走 `dispatchDiff`；`areItemsTheSame` 恒 false 以强制按新 viewType 重建 ViewHolder），`MediaTabController` 3 处改为调它并删掉 `notifyDataSetChanged()`，`listMode` 收为 `private set`。**adapter 合并本体仍未做**（按本节「高」风险 + 测试前置要求，留给独立提交）。

## 排序建议

```
第一批（P0，约 2–3d）  #3 lint 基线冻结（✅ 1.9.60） → #4 启动耗时基线
第二批（P1，约 3.5d）  #5 传输页热点（✅ 1.9.60） → #6 Coil 缓存 → #1 截图回归首批 20 张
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

## 已处理记录（1.9.60 / E1 质量-工程侧）

> 本轮只做「低风险、可验证」的部分：lint 基线落地 + 三处性能热点。全部为代码 / 配置 / 文档改动，未提交。

### #3 lint 基线冻结 ✅

- **配置**（`android/app/build.gradle.kts` 的 `android { }` 末尾）：
  ```kotlin
  lint {
      baseline = file("lint-baseline.xml")
      abortOnError = true
  }
  ```
  没有 `checkReleaseBuilds = false` 一刀切，也没有 `disable` 任何 issue id。
- **首轮基线**：`./gradlew --no-daemon :app:lintDebug` → **10 error / 461 warning**。Error 级 10 条**全部就地修或单行精准抑制**（不进基线）：

  | issue | 位置 | 处理 |
  |---|---|---|
  | `NewApi` ×1 | `MainActivity.kt`（`pkg.longVersionCode`，API 28 vs minSdk 24 → 24–27 上会 `NoSuchMethodError`） | 换成 `PackageInfoCompat.getLongVersionCode(pkg)`（`androidx.core` 已在依赖里） |
  | `UnsafeOptInUsageError` ×7 | `FileDetailActivity.kt`（media3 `PlayerActivity.EXTRA_*` 常量） | 文件头加 `@file:OptIn(androidx.media3.common.util.UnstableApi::class)` + `@file:Suppress("UnsafeOptInUsageError")`，与 `MainActivity.kt` / `PlayerController.kt` 既有范式一致 |
  | `MissingPermission` ×2 | `OfflineDownloader.notifyWifiPaused()`、`UploadService.updateNotification()` | 调用点本就 try/catch 兜住，且 `UploadService` 首行有自定义守卫 `canNotify()`（lint 看不穿）→ 方法级 `@SuppressLint("MissingPermission")` + KDoc 说明是有意的 best-effort |

- **告警侧**：461 → **458**（少掉的 3 条正是被换掉的 `NotifyDataSetChanged`）。大头：`UnusedResources` 326、`PluralsCandidate` 64、`SetTextI18n` 19。
- **基线**：`android/app/lint-baseline.xml`，**5356 行 / 487 个 `<issue>` / 约 208 KB**，**只装 Warning 级、0 条 Error**；由 `./gradlew --no-daemon :app:updateLintBaseline` 生成（该任务会重写整个 XML）。
- **验证**：带基线再跑 `:app:lintDebug` → `BUILD SUCCESSFUL`，报告 `0 errors, 0 warnings（458 warnings filtered by baseline）`。CI 的 `:app:lintDebug` 由「每次必红」变成**「新增 Error 才红」的真门禁**。
- **CI 注意（两条）**：① 门禁只覆盖 **Error 级**——新引入 Warning 只会被报告、不会让构建红。曾试开 `warningsAsErrors = true` 并通过（2026-12 验证），但 lint 基线按「文件 + 行号」匹配，多分支/多代理并发改动会让条目漂移，升级后极易假红，故**未开启**；等代码稳定后可加这一行收紧，前提是先 `:app:updateLintBaseline` 吸收存量。② 基线**按行号冻结**：挪动代码可能让某条目失效、对应告警重新出现（不会变红，只会出现在报告里）；升级依赖后跑一次 `:app:updateLintBaseline` 刷新，diff 里逐条 review，基线只减不增。
- 路径以 `android/app/lint-baseline.xml` 为准（AGP 模块相对路径），仓库里**没有** `android/lint-baseline.xml`。

### #5 传输页重组热点 ✅

- 实现沿用文件里**已有**的「快照去重」范式（`renderServerTasksIfChanged()` 就是这么做的），不新增抽象：
  - 新增两个私有快照 `offlineSnap` / `downloadSnap`，内容 = 任务列表（整条 `OfflineStore.Item` / `TransferStore.Item` data class 参与比较，避免手写字段白名单漏字段）+ 速度文案列表 + 另存目录名（`UiPrefs.downloadTreeName()`）；
  - 速度文案（`offlineSpeedText()` / `downloadSpeedText()`）**必须先算再建快照**：它们会顺带把速度写进 `offlineSpeeds` / `downloadSpeeds` 做「最近速度」记忆，跳过渲染时也要更新，否则暂停/中断任务的文案会冻住；
  - 快照相同 → 直接 `return`，跳过每秒的 `removeAllViews()` + 逐行 inflate；速度表的 `retainAll` 清理提前到 return 之前（否则记忆表会无限增长）。
- `TransferTabController.kt` 935 → 965 行（+30 行注释与快照逻辑）。1s 轮询保留（上传速度/进度就是 1 Hz 语义）。
- **未验证**：真机「GPU 渲染模式分析」前后对比（本环境无设备）→ 留给 #4 的 benchmark 或真机签收。

### #8 的 3 处 `notifyDataSetChanged` ✅（合并本体未做）

- `MediaGridAdapter` / `MediaFolderAdapter` 各加 `setListMode(isList)`：形态未变直接返回；变了则置位 `listMode` 后走 `dispatchDiff(current, current, areItemsTheSame = { _, _ -> false }, …)`。**故意**让 DiffUtil 产出「整段移除 + 整段插入」——`getItemViewType` 决定 `item_media` / `item_media_list` 两套布局，ViewHolder 必须按新 viewType 重建（`notifyItemRangeChanged` 不够），同时保留动画与滚动锚点语义。
- `MediaTabController` 3 处（文档旧行号 :151 / :173-174，现 :144 / :152 / :174-175）改为 `setListMode(...)`，删掉 `notifyDataSetChanged()`；`setSpan(...)` 调用保持在其之前。
- 两个 adapter 的 `listMode` 收为 `private set`，切换只能走方法。
- **仍未做**：双 adapter 合并本体（P2，风险高，需 #2 的切换测试兜底）。

### 附：离线缓存页每秒轮询降频（无编号项）

- 排查结论：`StorageActivity.startDupScan()` 早已是 `repeat(60) { delay(2000) … if (i % 5 == 0) load() }`（2s 采样、10s 才整页刷新）——**不是热点，未改**；`OfflineCacheScreen.kt` 是纯 Compose 展示层，本身没有轮询。
- 真正的每秒热点在宿主 `OfflineCacheActivity`：原来每秒在**主线程**做两次 `runBlocking { dao(…).… }` Room 查询 + 整页状态重写。改法：
  - 轮询间隔 1000ms → **2000ms**；轮询改调 `refreshOffMain()`（`collectFrame()` 在 `Dispatchers.IO` 上取数）；
  - `applyFrame(Frame)` 逐字段判等，一帧内容没变就**零状态写入**（Compose 侧也就不重组）；
  - 用户操作后的 `refresh()` 仍走同步路径立即刷新，15 处调用点未动（没有把 `refresh()` 改成 `suspend`）。


## 已处理（1.9.63 / 护栏四件套）

- **截图回归**：Roborazzi 基线入库 `android/app/src/test/snapshots/`（6 屏，1.2 MB），CI 命令加 `:app:verifyRoborazziDebug`，差异报告上传 `app/build/outputs/roborazzi/` 与 `app/build/reports/roborazzi/`。
- **底栏回归测试**：`ui/nav/AppBottomBarTest.kt`（整屏宿主 + 高度 56–88dp 断言），对应 1.9.60→1.9.62 的事故。
- **签名密钥备份**：`scripts/backup-keystore.ps1` + `docs/ANDROID_KEYSTORE_BACKUP.md`（两份离线、口令分离、SHA256 校验）。
- **lint 基线维护约定**：依赖升级后跑 `./gradlew :app:updateLintBaseline`，diff 逐条 review、只减不增；`abortOnError` 保持开启。

## 四维评审合并（2026-12-06，Android 1.9.90 → 1.9.91）

来源：[reviews/LinNasPro_Android_四维评审_2026-12-06.md](reviews/LinNasPro_Android_四维评审_2026-12-06.md)（109 条，另加我补充的 8 条）。原报告按「严重度」分批，实际实施按「能否同时验收、能否独立回滚」重切成 B0–B8；**本表是唯一排期依据**，原报告只作证据出处。

| 批次 | 内容 | 量级 | 状态 |
|---|---|---|---|
| B0 | 度量与守门：StrictMode（debug）、`reportFullyDrawn`、Roborazzi 10 主题 × 3 页基线、Room `exportSchema` 入库、`release.ps1` 默认出 release 包、文档归一 | 0.5d | ✅ 1.9.91 |
| B1 | 安全第一批：导出配置收窄、退出登录清生物识别、FileProvider 收窄（含评审 D4 决定） | 1d | ✅ 1.9.92 |
| B2 | 可见性事故（A-01 搜索词幽灵过滤等 4 条） | 2d | ✅ 1.9.93 |
| B3 | 主题与对话框：以 `design/tokens.json` 为准重生成 `colors.xml`、10 主题截图重拍、对话框统一 | 1.5d | ✅ 1.9.94 |
| B4 | 性能四连（启动 IO、列表、图片、轮询） | 2d | ✅ 1.9.95 |
| B5 | 删 `allowMainThreadQueries()` | 1d | ✅ 1.9.96 |
| B6 | TLS（自签 / 域名） | 2–3d | 排队：等 Web 改版落盘后单独迭代 |
| B7 | 会话 token 移出 URL（ExoPlayer / Coil / DownloadManager 三处登录） | 1.5d | ✅ 1.9.97 |
| B8 | 交互收敛（长按 / 下拉 / 空态 / 动效） | 3d+ | ✅ 1.9.98 |

原报告里有 6 处需要按本仓库实况修正，实施时以下列为准：

1. **A-01 比报告写的更重**：搜索词在 v6.1 之后已没有输入控件，唯一写入路径是搜索历史（`ui/tabs/FileTabController.kt:919`），而 `filterFiles()` 无条件按它过滤（同文件 `:397`），进目录 / 返回根 / 切库都不复位，`clearFilters()` 也不清它 → 用户看不到原因，只能杀进程。
2. **132 个 debug 包是脚本默认值造成的**：旧 `scripts/release.ps1:144` 默认 `assembleDebug`，而文档最常推荐 `-AndroidOnly` → 不是「忘了发 release」。B0 已把默认改成 `assembleRelease`，debug 包改为显式 `-DebugBuild`。
3. **`?token=` 的成本比报告估的高**：播放器用裸 `DefaultHttpDataSource.Factory()`（`PlayerController.kt:404`）、Coil 只挂设备身份拦截器 → 摘 token 要同时改 ExoPlayer / Coil / DownloadManager 三条路，不是改一个 Api 客户端。
4. **FileProvider 降 P2**：`android:exported="false"` + `grantUriPermissions="true"`，`file_paths.xml` 的 `files-path "."` 只是范围过宽，不能任意读。
5. **播放通知 `VISIBILITY_PUBLIC` 是有意的**（`player/PlaybackService.kt:100`），不按隐私问题处理。
6. **上传分块早已双端对齐 16 MiB**（`server/upload.go:21`、`ClientUpload.kt:21`），报告 §1.3 C 的协议错位不存在。

### B0 已处理记录（1.9.91 / versionCode 193）

- **StrictMode（debug）**：`LinNasApp.kt` 的 `LinNasProApp.onCreate` 最前面装 disk read/write/network + leaked closable，`penaltyLog`；release 包不生效，零行为变化。
- **冷启动口径**：`MainActivity` 在 `setContentView` 后 `binding.root.post { reportFullyDrawn() }`，logcat 的 `Displayed` / `Fully drawn` 两条即可做改造前后对比，不必先上 macrobenchmark。
- **截图基线 11 → 41 张**：新增 10 主题 × 首页 / 文件 / 设置（`theme_<key>_<screen>.png`）。做法是 `ContextThemeWrapper` 切 XML 样式 + `LinNasTheme` 从 `R.attr` 解析，与运行期同一条路径；`setContent` 只调一次，靠 `mutableStateOf` 驱动重组换主题与页面（`ComposeContentTestRule` 不允许二次 `setContent`）。
- **Room schema 入库**：`exportSchema = true` + `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`，快照落在 `android/app/schemas/com.linnaspro.app.data.AppDatabase/`，并把该目录挂到 `androidTest` assets，后续 `MigrationTestHelper` 直接可用。
- **发版脚本默认值**：`scripts/release.ps1` 默认 `:app:assembleRelease` → `linNasPro-<版本>-release.apk`；本地调试要 debug 包时显式 `-DebugBuild`（与 `-ServerOnly` / `-AllowDebugSigning` 互斥，脚本会直接报错）。
- **文档口径**：AGENTS.md 的「六主题」→「十主题」、`-debug.apk` → `-release.apk`；RELEASING.md 同步。

### B1 已处理记录（1.9.92 / versionCode 194）

- **退出登录清凭据（评审 D4）**：`ui/settings/SettingsLogic.kt` 的 `logout()` 在 `ServerConfig.clearSession()` 之前调 `Prefs.clearBioCredentials(ctx)`（键按 `baseUrl` 拼接，必须早于清 session），并继续清保险箱密码；代价是退出后不能再指纹静默重登。
- **导出配置收窄（安全 #2）**：`AndroidManifest.xml` 的 `<application>` 加 `android:allowBackup="false"`（原为默认 true，`linnas.xml` 会随 Auto Backup 上云）。
- **口令加密落盘（安全 #2 主项）**：`Prefs` 新增 `access_token` 键与 `activeAccessToken` 内存缓存；`init()` 里 `migrateLegacyAccessToken()` 把旧明文 `token` 迁进 `BiometricGate`（Keystore AES/GCM）并删旧键；`get/set` 对 `token` 特判。拦截器仍同步读内存值，无额外 IO。
- **FileProvider 收窄（安全 #14）**：`res/xml/file_paths.xml` 删除 `files-path "."` / `cache-path "."`，roots 改为 `Download/`、`offline/`、`internal=filesDir/Download/`、`share=cache/share/`、`update=cache/update/`、`Download/LinNasPro/`；`VersionCheckActivity`（分享已装包、下载更新包）、`ImageActivity`（图片另存）改落 `cache/share` / `cache/update`；`ui/tabs/TransferTabController.fileProviderToFile` 同步映射（`internal` 要补回 `Download` 段）。
- **崩溃脱敏（安全 #9）**：新增 `SecurityRedact`（`?token=` / `&vt=` / `&ticket=` / `X-Token:` / `Authorization:` / `Cookie:` → `***`，保留 `t=` 等排查字段）；`LinNasApp` 崩溃处理器与 `CrashActivity` 都过一遍；`crash.txt` 从 `getExternalFilesDir` 移到 `filesDir`（安全 #10）。
- **通知锁屏隐藏（安全 #11）**：`OfflineDownloader` 下载通知、`space/SpaceNotify` 对话通知加 `setVisibility(VISIBILITY_SECRET)`；播放通知保持 `VISIBILITY_PUBLIC`（有意，便于锁屏控制）。
- **保险箱缩略图不进磁盘缓存（安全 #4）**：`ui/vault/VaultScreen.kt` 的 Coil 请求加 `diskCachePolicy(CachePolicy.DISABLED)`，避免解密后的缩略图留在 `cache/image_cache`。
- **不做 / 延后**：安全 #5 保险箱闲置超时（用户决定保持进程级解锁）；安全 #6 Keystore 绑生物识别、#18 ShareReceiver 收窄留后续批次。
- **护栏**：新增 `test/.../SecurityTest.kt`（脱敏用例 + manifest `allowBackup="false"` + `file_paths.xml` 不得出现 `path="."`），另注意 `I18nGuardTest` 对三引号字符串里的中文会误判，`SecurityRedact` 因此不使用 `"""`。



### B2 已处理记录（1.9.93 / versionCode 195）

- **A-01 搜索词幽灵过滤（P0）**：删掉 `FilesHeaderState.query`、`FilesHeaderBar` 的 `onQueryChange` / `onGlobalToggle` 入参、
  `FileTabController.onSearchChanged()` 的本地过滤分支与 `searchSeq` / `globalSearch` 字段；`filterFiles()` 只做类型 / 大小 / 时间筛选。
  头部失效的「全库」胶囊一并移除（搜索已独立成 `SearchActivity`，范围在搜索页里选），顺带删掉 `files_global`、`files_search_global`、
  `files_search_current`、`ft_global_search_on`、`ft_dir_search_on`、`search_dir_hint` 六个词条（`values` 与 `values-en` 同步）。
  「更多 → 搜索历史」点词改为 `SearchActivity.start(ctx, q)` 预填并直接检索，不再写回隐形状态。
- **A-02 搜索命中文件夹（P0）**：`SearchActivity.openHit()` 的 isDir 分支改走 `Intent(MainActivity).putExtra("open_vpath", vpath)`
  + `FLAG_ACTIVITY_CLEAR_TOP or SINGLE_TOP`（与收藏页同一条通道，`MainActivity.consumeOpenVpath` 负责定位），删掉剪贴板 + Toast 实现与三个不再使用的 import；
  `SearchActivity.start(ctx, query = "")` 新增预填参数。
- **A-03 首页「照片」入口（P0）**：`MainActivity.onHomeQuick` 拆出 `HomeQuick.Photos` 分支，先 `mediaTab.setType("image")` 再 `selectTab(2)`；
  `MediaTabController` 新增 `pendingType` + `setType(t)`，在 `onTabSelected()` 里一次性消费后清空，避免页头 / 库列表未就绪时先加载一次。
- **A-04 传输页统计口径（P0）**：`TransferTabController.updateStatusCard()` 的 `downloads` 改读 `renderDownloads()` 记下的
  `lastDownloadsCount`（与下方列表同源），删掉 `Downloads.tasks(ctx)` 与对应 import；IO 取数回调里补一次 `updateStatusCard()`，数字即时跟上。
- **回归网**：新增 `VisibilityTest`（5 条源码断言：`FilesHeaderState` 不得再有 `query`、`filterFiles` 不得再读它、搜索历史必须走
  `SearchActivity.start(ctx, q)`、搜索命中文件夹必须带 `open_vpath`、首页「照片」必须 `setType("image")`、统计卡不得再调 `Downloads.tasks(ctx)`）。
- **快照**：文件页头部少了一个「全库」胶囊，`files.png` 与 10 张 `theme_*_files.png` 已重录，`home` / `settings` 30 张未变。
- **验证**：`:app:testDebugUnitTest` 全绿、`:app:lintDebug` 0 error、`release.ps1 -AndroidOnly` 打包成功，
  产物 `release/linNasPro-1.9.93-release.apk` + `android-version.json`（1.9.93 / 195）。

### B3 已处理记录（1.9.94 / versionCode 196）

- **样式 03 / 主题漂移（D1：以 `design/tokens.json` 为准）**：仓库本就有单一来源链路 `design/tokens.json → scripts/gen-tokens.mjs → colors.xml / tokens.css / LinNasComposeTheme.kt`，但 `colors.xml` 被手改过，10 个 `t_*_primary` 与令牌不符。重跑生成器即修正（blue `#6EA8FE`、green `#59D3A6`、amber `#E7B368`、mono `#2E7D6B`、light `#285BC8`、warm `#A0521B`、rose `#C08BD9`、teal `#4FB8C9`、lilac `#6C5CE7`、blush `#C25E75`）；`tokens.css` 与 `LinNasComposeTheme.kt` 重生成后无变化（说明只有 XML 漂了）。
- **`space_input_stroke` 归口**：原为手写进 `colors.xml` 的 `#4DFFFFFF`（`res/drawable/bg_space_input.xml:9`、`SpaceActivity.kt:324` 引用），不在令牌里，重跑生成器会删掉它导致编译失败。已新增 `tokens.json` 的 `androidComponentColors.spaceInputStroke`，`gen-tokens.mjs` 输出「组件专用色(非主题化)」小节。
- **对话框紫灰底（样式 01）**：`compose/LinNasTheme.kt` 用 `copy()` 覆盖 M3 容器槽位——`surfaceContainer` / `surfaceContainerHigh` / `surfaceContainerHighest` → `lin.surfaceHigh`，`surfaceContainerLow` → `lin.surface`，`surfaceContainerLowest` → `lin.ink`，`inverseSurface` → `lin.surfaceHigh`，`inverseOnSurface` → `lin.text`，`outlineVariant` → `lin.outline`，`secondary` / `tertiary` → `lin.primary`，`onSecondary` / `onTertiary` → `lin.onPrimary`，`secondaryContainer` → `lin.surfaceHigh`，`onSecondaryContainer` → `lin.text`，`errorContainer` → `lin.danger`，`onError` → `lin.ink`。注意 Compose Material3 1.2 的参数名是 `inverseOnSurface`（不是 `onInverseSurface`，写错会编译失败）。
- **播放器主题（样式 02）**：`PlayerActivity.onCreate` 删除 `setTheme(ThemeStore.styleRes(this))`，固定 `Theme.LinNasPro.Player`；`res/values/themes.xml` 里该主题补 `lInk/lSurface/lSurfaceHigh/lOutline/lText/lTextDim/lPrimary/lOnPrimary/lDanger/lSuccess`，避免 `ThemeColors.color()` 兜底灰。
- **漂移护栏**：`LinNasComposeThemeTest` 新增 `colorsXmlFile()` / `readColorsXml()` / `assertXmlColor()` 与三个测试（逐值 100 项、主题集合、`space_input_stroke` 存在）。解析正则 `<color name="([^"]+)">\s*(#[0-9A-Fa-f]+)\s*</color>`；主题 key 取 `removePrefix("t_").substringBefore("_")`（用 `substringBeforeLast` 会把 `t_blue_surface_high` 解析错）。
- **截图基线**：10 套主题主色全部变化，41 张快照全量重录（`:app:recordRoborazziDebug`），深浅与布局未变。
- **文档**：`DESIGN.md` 增加「Material3 色槽映射（B3 起）」与「非主题化组件色归 `androidComponentColors`」两段；10 套主题的说明本来就以 tokens.json 为准，无需改色值。

### B4 已处理记录（1.9.95 / versionCode 197）

评审第 5 章 22 条性能项里，本轮只做「不改视觉 + 能被单测守住」的部分：

| 项 | 改动 | 位置 |
|---|---|---|
| #26 缩略图过宽 | 新增 `object ThumbWidth { LIST = 160; GRID = 280; DETAIL = 720; PLAYER_PICKER = 240; forViewMode(gridMode) }`，列表 / 网格 / 详情 / 选集改用它 | `ThumbWidth.kt`（新增）、`ui/tabs/FileTabController.kt`、`ui/tabs/MediaTabController.kt` |
| #16 行分区每帧重算 | `val (libRows, fileRows) = remember(state.rows) { state.rows.partition { it is ListRow.Lib } }`；网格分支用 `row as ListRow.Lib` | `ui/files/FilesList.kt:250` |
| #17 `AndroidView.update` 每帧重新 load | `if (view.tag != url) { view.tag = url; view.load(url) { … } }` | `ui/files/FilesList.kt` Thumb() |
| #10 每行 new `SimpleDateFormat` | `private val recentDateFormat / oldDateFormat = object : ThreadLocal<java.text.SimpleDateFormat>()` | `FileRows.kt` `object FileFormat` |
| #13 两个 1Hz 定时器 | ① `TransferTabController` 新增 `private var polling`，`startPolling()` 置 true、`stopPolling()` 置 false、poller `run()` 首行 `if (!polling) return`；`MainActivity.onResume` 与 `selectTabFor` 按 `bottomTab == Tab.Transfers` 启停 ② 文件页失败数改 `UploadService.observeFailedCount { }` + `awaitDispose { off() }`（`failedListeners` = `CopyOnWriteArraySet`，回调切主线程，`persist()` 首行 `notifyFailedCount()`） | `TransferTabController.kt`、`MainActivity.kt`、`FileTabController.kt`、`upload/UploadService.kt` |
| #19/#20 冷启动重复与串行请求 | `disksDeferred / versionDeferred / nameDeferred = async { … }`；`meDisks.value = meDiskRows(loadedLibs, loadedDisks)` 取代 `refreshMeDisks()` | `MainActivity.kt` `loadAfterAuth` |
| #11 每次请求一次 `getPackageInfo` IPC | `Prefs.versionName()` 加 `@Volatile cachedVersionName`；`HttpCore.deviceHeaders()` 加 `@Volatile cachedDeviceHeaders` | `Prefs.kt`、`HttpCore.kt` |
| #12 GIF 裸线程 + 无字节上限 | `lifecycleScope.launch(Dispatchers.IO)` + `holder.zoom.tag = url` / `if (holder.zoom.tag != url) return@withContext` 防错位；`MAX_IMAGE_BYTES = 32L * 1024 * 1024` + `readLimited(InputStream)`，本地文件同样按长度过滤 | `ImageActivity.kt` |
| #25 相册备份调度 | `NetworkType.UNMETERED` + `setRequiresBatteryNotLow(true)` + `setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)` | `backup/PhotoBackup.kt` |

护栏：新增 `android/app/src/test/java/com/linnaspro/app/PerfBudgetTest.kt`（11 例）——`FileFormat.date` 近 7 天 / 更早两种格式、`ThumbWidth.forViewMode` 行为，其余为源码断言（ThreadLocal 复用、`if (!polling) return`、`observeFailedCount` 且不再有 `delay(1_000)`、`async { repo.disks() }`、`MAX_IMAGE_BYTES = 32L * 1024 * 1024` 且无 `Thread {`、`remember(state.rows) { … partition … }`、`cachedDeviceHeaders` / `cachedVersionName`、`UNMETERED` + 退避）。

验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（2m51s，84 个测试类），`:app:recordRoborazziDebug` BUILD SUCCESSFUL（`files.png` / `settings.png` 更新，30 张 `theme_*` 不变），`files.png` 目视抽查正常。产物 `release/linNasPro-1.9.95-release.apk`。

未做（明确留后）：#4 首帧前 8 个 ComposeView 懒装配、#21 去掉列表 `crossfade(true)`、#2/#3/#5–#9/#14/#15 的主线程阻塞点包装（与 B5 一起做，B5 才能删 `allowMainThreadQueries()`）。

### B5 已处理记录（1.9.96 / versionCode 198）

- **开关移除**：`data/AppDatabase.kt` 删除 `.allowMainThreadQueries()`。注意：注释里也不能再写这个名字——`DbThreadingTest` 会全仓扫描 `src/main` 的 `.kt`。
- **`OfflineStore.kt` 内存索引**：`private var doneIndex: Map<String, Long>`（`@Volatile`）、`fun primeIndex(ctx)`（后台整表重建）、`indexPut/indexDrop`（在 `put`/`putDurable`/`updateIfStatus`/`remove`/`clearAll`/`trimTo` 内维护）、`fun localFileCached(ctx, vpath): File?`、`fun localFilesCached(ctx, vpaths): Map<String, File>`、`fun cachedSize(vpath): Long`。
- **`PlaybackStore.kt` 续播缓存**：`private var resumeCache: Map<String, Long>`（`@Volatile`）、`fun primeCache(ctx)`（读 `dao.all()`，用 `PlaybackProgressPolicy.resumePosition` 过滤）、`fun positionCached(key): Long`；`save()` 在 `runBlocking { upsert }` 后更新缓存，`clear()` 删除键。
- **启动预热**：`LinNasApp.kt` 用 `Thread({ ... }, "linnas-offline-index")` 依次 `OfflineStore.primeIndex` 与 `PlaybackStore.primeCache`（`runCatching` 包住，失败不影响启动）。
- **调用点**：`PlayerController`（`bind` 的 `startPosition`、`switchEpisode` 的 `resume`、`switchMedia`）改用 `positionCached`；`introSizeFallback()` 改 `OfflineStore.cachedSize(playbackKey)`；`MainActivity.openOfflineGallery` 改 `lifecycleScope.launch { withContext(Dispatchers.IO) { ... Triple(vp, nm, us) } }`；`ImageActivity.applyOfflineSources` 改 `OfflineStore.localFilesCached`；`CollectionsActivity` 的 `localFile(touch = true)` 包 IO；`FileTabController` 两处、`MediaTabController` 两处（含 `offlineCount` 计算）包 IO；`OfflineCacheActivity.refresh()` 改为 `lifecycleScope.launch { refreshOffMain() }`、`onClearAll` 的 `clearAll` 包 IO；`TransferService` 五个状态变更函数改 `suspend ... = withContext(Dispatchers.IO)`，`TransferTabController` 的 `onDownloadAction`/`startDownload`/`toggleOffline`/`confirmDeleteDownload`/`confirmRemoveOffline` 全部在 `host.launch` 内调用并把 `TransferStore.remove` / `OfflineStore.remove` 包 `withContext(Dispatchers.IO)`。
- **护栏** `android/app/src/test/java/com/linnaspro/app/DbThreadingTest.kt`（9 例）：`mainThreadQueries开关已移除且全仓无残留`（walk `src/main`）、`OfflineStore提供主线程安全的内存索引`、`PlaybackStore提供主线程安全的续播缓存`、`App启动时后台预热两个缓存`、`播放器不再同步查库或扫离线目录`、`文件与媒体Tab不再同步扫离线目录`（`badCalls()` 允许上一行是 `withContext(` 的换行写法）、`传输Tab所有改库操作都在协程里`、`离线缓存页不再在主线程采集状态`、`传输服务状态变更是挂起函数`。
- **踩坑**：① `patch` 脚本重跑会重复插入——第二次执行同一段 `old` 若在 `new` 里也出现会二次匹配，必须用「新文本已存在则跳过」判据；② 注释里出现 `allowMainThreadQueries` 字面量会让「全仓无残留」护栏失败。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（2m4s；518 → 527 例，含 `DbThreadingTest` 9 例；lint 0 error）。产物 `release/linNasPro-1.9.96-release.apk`。

### B7 已处理记录（1.9.97 / versionCode 199）

- **为什么**：`?token=` 进 URL 后会被服务端访问日志、反向代理缓存、`Referer`、以及「复制链接」带出去；局域网里同 WiFi 抓到一次 URL 就等于拿到口令。
- **拦截器**：`HttpCore.serverTokenInterceptor()` 只在 `host:port` 与服务端一致时加 `X-Token`（Coil 可能加载外链图片，不能无脑加）；已带同名头则短路。挂在 `SharedHttp.client` 与 `TransferHttp.client`。
- **构造器去令牌**：`rawUrl` / `streamUrl` / `thumbUrl` / `zipUrl` / `spaceAttachmentUrl` / `vaultRawUrl` / `vaultThumbUrl` / `vaultUpload` / `vaultZip` / `vaultDownload` / 分块上传 / `absoluteUrl`（字幕）。
- **必须显式加头的三处**（拿不到 OkHttp 拦截器）：`PlayerController` 的 `DefaultHttpDataSource.Factory().setDefaultRequestProperties(...)`、`Downloads.enqueue` 的 `DownloadManager.Request.addRequestHeader`、`VersionCheckActivity.fetchVersion()`。
- **唯一保留 `withToken = true` 的地方**：`SpaceActivity.openExternally()` 的 `ACTION_VIEW`——外部应用无法自定义请求头，令牌只能进这一次性 URL（不复制、不外传）。`TokenUrlTest` 断言全仓只有这 1 处。
- **护栏** `TokenUrlTest`（6 例）：直链类文件不得含 `withToken = true`、外部打开例外计数、播放器 / 下载器 `X-Token`、`serverTokenInterceptor` 定义与两处挂载、主机比对与短路、更新检查无 `?token=`。
- **踩坑**：① 用 bash heredoc 传中文给 python 会按 cp936 写坏 `.kt` 里的中文（本次 `HttpCore.kt` 中招后整段重写）；中文补丁脚本必须用文件工具落盘再执行。② 同一行 KDoc 在仓库里有重复副本，`replace` 要显式指定 `count=2`，否则断言失败。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（1m53s，524 例、lint 0 error）、`:app:verifyRoborazziDebug` BUILD SUCCESSFUL（41 张基线未变）。产物 `release/linNasPro-1.9.97-release.apk`。

### B8 已处理记录（1.9.98 / versionCode 200）

- **范围说明**：评审文档没有独立的「第 6 章 交互收敛」，B8 条目取自第 2 章 §2.2/§2.3/§2.4 的 A-05 / A-06 / A-07 / A-14。多选模式、排序栏、`Sheet` → Compose、动效统一仍未做，留待 B8 之后。
- **A-05 媒体页动作入口**：`TabHost.showEntryActions(e: Entry)`（跨 Tab 通道）→ `MainActivity` → `FileTabController.showRowActionsFor(e: Entry)`；`onRowMore(row, anchor)` 保留为「ListRow → Entry」的薄包装。`MediaScreen` 三层透传 `onRowMore`，`MediaCell`/`MediaRow` 用 `combinedClickable`（`@OptIn(ExperimentalFoundationApi::class)`），`MediaRow` 行尾 `IconButton(ic_more)`。
- **A-06 搜索结果长按**：`SearchScreen(onRowMore)` → `SearchResultList` → `SearchRow(combinedClickable)`；`SearchActivity.showHitActions()` 先 `ServerFavorites.isFavorite` 再拼 `Sheet`，收藏文案随状态变（`action_favorite` / `action_unfavorite`），「打开所在目录」走 `MainActivity` + `open_vpath`（复用 `consumeOpenVpath`）。
- **A-07 回收站排序**：`ui/trash/TrashScreen.kt` 的 `enum class TrashSort(val labelRes: Int) { TIME, NAME, SIZE; fun next() }` 与 `internal fun trashSorted(items: List<TrashItem>, sort: TrashSort)`（TIME 倒序 `trashedAt`、NAME 用 `compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }`、SIZE 倒序 `size`）；`TrashScreen(onSort)`，`SectionHeader(count, labelRes, onClick)` 整行 `clip + clickable`。
- **A-14 筛选空态**：`FilesHeaderState.filtered`、`filterFiles()` 顺序改为「过滤 → applyAndSubmit → 置 filtered」，`FilesEmptyState(filtered = true, onClearFilters)` 显示 `files_empty_filtered_title/hint` 与可点 `ui_clear_filters`。
- **新增字符串**（中英各 6 条）：`files_empty_filtered_title`、`files_empty_filtered_hint`、`trash_sort_name`、`trash_sort_size`、`search_action_open`、`search_action_open_parent`。
- **护栏** `InteractionTest`（9 例）：`trashSorted` 三种排序 + `TrashSort.next()` 循环；源码断言 `TabHost.showEntryActions`、`MediaTabController` 用 `host.showEntryActions`、`MediaScreen` 含 `onLongClick` 与 `ic_more`、`SearchScreen` 含 `combinedClickable` 与 `onRowMore`、`FileTabController` 含 `headerState.filtered`、`FilesHeader` 含筛选空态文案与清除入口、`TrashScreen` 表头 `clickable`、`TrashActivity.rebuildRows()`。
- **踩坑**：① `Sheet.row()` 第一个参数是 `iconRes`、第二个是必填 `title`，只传一个 lambda 编译不过。② `SearchResultList` 是独立 composable，`onRowMore` 必须逐层透传，只改 `SearchScreen` 会 `Unresolved reference`。③ `combinedClickable` 属 `ExperimentalFoundationApi`，用到它的 composable 必须 `@OptIn`。④ `SnapshotTest` 的 `MediaScreen(...)` 与 `SearchScreenTest` 的 `SearchScreen(...)` 新增参数后要同步补 `onRowMore = {}`。⑤ `TrashItem.libId` 是 `String` 不是 `Int`。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（1m40s，533 例、lint 0 error）；`:app:recordRoborazziDebug` BUILD SUCCESSFUL（37s），`files.png` / `settings.png` / `trash.png` 更新、30 张 `theme_*` 未变；`trash.png` 目视：表头 `Deleted · 0` 与右侧 `By deletion time ›`、保留天数提示卡、Restore all / Empty recycle bin 按钮均正常。产物 `release/linNasPro-1.9.98-release.apk`。

### B9 单项收尾记录（1.9.99 / versionCode 201）

按「先修可见的、再收数据自相矛盾的」顺序从剩余项里挑了三件：样式 05（主题入口）、A-16（扩展名集合）、A-17（体积格式化）。

- **样式 05 / 二级页主题**：新增 `BaseThemedActivity`，`onCreate` 首行 `setTheme(ThemeStore.styleRes(this))`；`ScreenScaffold : BaseThemedActivity()` 并删掉自己那行 `setTheme`。**核对结论**：评审说的 8 个页面（`AuditActivity` / `UserAdminActivity` / `MaintenanceActivity` / `DevicesActivity` / `AlertsActivity` / `StorageActivity` / `LibraryAdminActivity` / `VersionCheckActivity`）都继承 `ScreenScaffold`，而 `ScreenScaffold.onCreate:571` 早在 1.9.40 前就有 `setTheme`（无一个覆写 `onCreate`）→ 评审是按文件 `grep` 漏了基类，实际没有活 bug。改动的价值是把这条约定钉在基类 + 用 `SizeThemeConsistencyTest.每个Activity都有主题入口` 挡住新页面漏套主题（该测试解析 manifest 的全部 `<activity>`，允许 `ScreenScaffold`/`BaseThemedActivity` 继承或显式 `setTheme(ThemeStore.styleRes)` / `Theme_LinNasPro_Player`）。
- **A-16 / 扩展名单一来源**：`FileFilters` 删除 `VIDEO` / `IMAGE` / `AUDIO` / `ARCHIVE` 四个集合（原本无外部引用，且 `IMAGE` 缺 avif/svg、`AUDIO` 缺 opus/ape），`matches()` 改引用 `FileKinds.*`；`ui/trash/TrashScreen.kt` 删除 `imageExts/videoExts/audioExts` 改引用 `FileKinds`（并补 `import com.linnaspro.app.FileKinds`）；`FileKinds.IMAGE` 补 `tif` / `tiff`，避免收敛后回收站认不出 TIFF。
- **A-17 / 体积文案单一实现**：`FileFormat` 新增 `sizeMB(mb: Long)` 与 `sizeMB(mb: Double)`（MB 口径也走 1024 进位）；委托改造 `TransferFormat.size`、`ShareIntake.humanSize`、`PlayerController.fmtSize`、`SpaceActivity.fmtSize`、`ui/home/HomeUiState.sizeTextMB`、`ui/tabs/FileTabController.fmtGB`、`LibraryAdminActivity.formatBytes`、`AddLibrarySheet.formatMb`、`StorageActivity.formatGB`。**顺带修 bug**：`FileTabController.fmtGB` 原为 `if (mb >= 1024) "%.1f TB" else "%.1f GB"`，把「GB 数 ≥ 1024」当成该进 TB → 剩 1.5 GB 的盘显示 `0.0 TB`。
- **护栏**：新增 `android/app/src/test/java/com/linnaspro/app/SizeThemeConsistencyTest.kt` 5 例 —— `sizeMB走同一套进位`（含 `sizeMB(1536) == "1.5 GB"` 这个原 bug 用例）、`所有体积入口给出同一字符串`（`FileFormat` / `TransferFormat` / `ShareIntake.humanSize` 三入口同串）、`不再有本地体积格式化实现`（扫 `src/main` 全部 `.kt`，剥注释后不得再出现 `%.2f GB` / `%.0f GB` / `%.1f TB` / `%.0f MB` / `%.2f TB`）、`扩展名分类只有一份来源`、`每个Activity都有主题入口`。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（538 例全绿、lint 0 error）；`:app:recordRoborazziDebug` 46s，`files.png` / `settings.png` / `trash.png` 三张基线更新（体积小数位与首页容量口径变化），30 张 `theme_*` 未变；目视核对 `theme_light_home.png`（`537 GB / 2.1 TB`、`1.6 TB free`）与 `files.png`（`2.2 GB · 11-09 06:13`、`500.0 KB`）正常。
- **未做（仍在剩余清单里）**：A-18（`Sheet` 82 处）、A-19/样式 10（空态 9 套）、样式 06~26 的其余项、安全 #1 TLS、#6、#12、#13 等、性能 #4 / #21。

### B10 / A-18 第一批记录（1.10.0 / versionCode 202）

A-18 原文是「`Sheet` 82 处实例化，Compose 反向依赖 View 层」。一次全量替换风险过大，先做**最常露面的一处**，验证「浮层宿主 + Compose 动作单」这条路径。

- **新增 `android/app/src/main/java/com/linnaspro/app/ui/sheet/ActionSheet.kt`**：`data class ActionItem(label, destructive, onClick)`、`data class ActionSheetState(title, items)`、纯函数 `isDestructiveAction(label, deleteWord, clearWord, removeWord)`（与原 `showActionSheet` 的 `startsWith(删除) || startsWith(清空) || contains(移除)` 完全等价）、`@Composable fun ActionSheet(state, onDismiss)`（`Dialog` + 底部面板，`usePlatformDefaultWidth = false`，行高 52dp / 面板上圆角 24dp / 危险色 `lin.danger`，列表高度上限取屏幕 58% 与旧 `SheetScrollView` 一致）。
- **接入点**：`FileTabController` 新增 `private var actionSheet by mutableStateOf<ActionSheetState?>(null)`；`installDirPickerHost()` 更名 `installOverlayHost()`，在 `R.id.app_overlay_compose` 的 composition 里先渲染 `actionSheet`、再渲染 `dirPicker`（两者共用 activity 根部的浮层宿主，切 Tab 也能弹）；`showActionSheet(title, actions)` 改建成 `ActionSheetState` 并调用 `installOverlayHost()`，不再 `Sheet(ctx, …)`。
- **覆盖面**：`showRowActionsFor` 是文件页行内 `⋯`、媒体页长按 / 行尾 `⋯`（A-05）与批量操作的共同入口 → 一处替换同时覆盖三个入口；`SearchActivity` 的搜索结果动作单仍是 View 层 `Sheet`（A-06 时新加，留作下一批）。
- **护栏**：新增 `ActionSheetTest` 8 例 —— `删除开头的动作算危险` / `清空开头的动作算危险` / `含移除词的动作算危险` / `普通动作不算危险`（含「取消收藏」不算危险的边界）/ `动作单项默认不危险` / `动作单状态保留标题与顺序` / `文件页动作单走Compose实现`（截取 `showActionSheet` 函数体，断言不含 `Sheet(ctx`、必须含 `ActionSheetState(` / `isDestructiveAction(` / `installOverlayHost()`）/ `Compose动作单文件存在且声明了data class`。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（546 例全绿、lint 0 error）；`:app:recordRoborazziDebug` 后 41 张基线逐像素未变（动作单不在快照范围内，说明改动没有波及既有页面排版）。
- **剩余**：另外 148 处 `Sheet(` 仍在（详情、筛选、重命名、输入框、确认框等都有 `Sheet.input` / `section` / `checked` 依赖），要按「一批 3~5 个」继续推；`Sheet.input` 需要一并设计 Compose 输入框版本。

### A-18 第二批记录（1.10.1 / versionCode 203）

第一批只换了动作单（列表可用数据驱动）；这一批换成**有输入与二次确认**的弹层，难点是输入框：View 层 `Sheet.input` 是 `EditText`，Compose 侧要自己接一个受控文本状态。

- **新增 `android/app/src/main/java/com/linnaspro/app/ui/sheet/SheetDialogs.kt`**：`data class InputSheetState(title, subtitle, hint, initial, emptyError, confirmLabel, cancelLabel, numeric, onConfirm)`、`data class ConfirmSheetState(title, subtitle, confirmLabel, cancelLabel, destructive, onConfirm)`；`@Composable fun InputSheet(state, onDismiss)`（`Dialog` + 底部面板 + `OutlinedTextField`，`OutlinedTextFieldDefaults.colors` 全部取 `LocalLinNasColors`，`isError` + 就地错误文案，`KeyboardOptions(imeAction = Done)` + `KeyboardActions(onDone)`，与旧 `Sheet.input`「单行 + 回车提交」对齐）、`@Composable fun ConfirmSheet(state, onDismiss)`（确认按钮危险色由 `destructive` 决定，点击先 `onDismiss()` 再 `onConfirm()`）。
- **接入**：`FileTabController` 新增 `inputSheet` / `confirmSheet` 两个 `mutableStateOf`，在 `installOverlayHost()` 的 composition 里与 `actionSheet`、`dirPicker` 并列渲染；`mkdirDialog()` / `renameDialog()` 改为构造 `InputSheetState`（`renameDialog` 带 `initial = oldName`、两处都带 `emptyError = R.string.vault_name_empty`），`deleteConfirm()` 改为 `ConfirmSheetState`；配套 `doMkdir(name: String)` / `doRename(vp, name: String)` 去掉 `Sheet` 参数，成功后只 `loadDir()`（旧代码的 `sheet.dismiss()` 由状态的 `onDismiss` 负责）。
- **护栏**：新增 `android/app/src/test/java/com/linnaspro/app/SheetDialogsTest.kt` 5 例 —— `Compose输入框与确认框已定义`、`新建文件夹不再实例化View层弹层`、`重命名不再实例化View层弹层`（并要求 `initial = oldName`）、`删除确认不再实例化View层弹层`、`空名称校验仍然存在`（`emptyError` 必须出现 2 次）。辅助 `functionBody()` 用「签名行 → 下一个同缩进 `}`」截函数体做局部断言，避免整文件里的其它 `Sheet(` 误报。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（551 例全绿、lint 0 error）。弹层不在截图快照范围内，41 张基线未动。
- **剩余**：仍是 15 处 `Sheet(`（详情、筛选、内容搜索、搜索结果、批量、目录选择器等），下一批可挑「详情 + 筛选」这类纯选择型弹层。

### A-18 第三批记录（2.0.0 / versionCode 204）

第二批判了「有输入」的弹层；这一批是「纯展示」和「纯单选」两类，判断标准是「能不能完全用数据描述」——`Sheet.section` / `keyValue` / `row(checked=)` 三种能力各对应一个 Compose 数据结构即可。

- **新增（追加在 `ui/sheet/SheetDialogs.kt`）**：`data class ChoiceOption(label, checked, onPick)` / `ChoiceSheetState(title, options, closeLabel)` / `@Composable fun ChoiceSheet(...)`（选中项 `lin.surfaceHigh` 底 + 主色加粗 + 右侧 8dp 主色圆点，`Haptics.tap` 后先 `onDismiss()` 再执行）；`data class InfoRow(label, value, mono)` / `InfoSection(label, rows)` / `InfoSheetState(title, subtitle, sections, closeLabel)` / `@Composable fun InfoSheet(...)`（分组标题 `textDim` 加粗，行内标签 96dp 固定宽、值 `weight(1f)`，`mono` 行用 `FontFamily.Monospace`，内容区 `verticalScroll` 且 `heightIn(max = 420.dp)`）。同时抽出 `private val PanelShape = RoundedCornerShape(24.dp)`、`PanelColumn`、`PanelHandle` 三个共用件，前两批的面板代码可继续沿用它。
- **`FileTabController.showInfoDialog`**：原来 8 次 `sheet.keyValue(...)` 改为先构造 `mutableListOf(InfoRow(...))`，文件夹追加「包含 / 总大小」两行，媒体技术信息按 `hasMedia` 判定后单独成 `InfoSection`（分辨率 / 时长 / 帧率 / 码率 / 视频编码 / 音频编码），最后 `InfoSheetState(...)` + `installOverlayHost()`。
- **三个筛选**：`chooseTypeFilter` / `chooseSizeFilter` / `chooseTimeFilter` 各自的 `keys` / `names` 数组原样保留（7 / 5 / 4 项），`checked` 仍读 `typeFilter` / `sizeFilter` / `timeFilter`，`onPick` 仍是「赋值 + `filterFiles()`」——只是从 `Sheet.row` 循环改成 `ChoiceSheetState(options = keys.mapIndexed { ... })`。
- **护栏**：`SheetDialogsTest` 由 5 例增至 8 例，新增 `Compose详情与单选弹层已定义`、`文件详情不再实例化View层弹层`（并要求保留 `InfoSection(` 的媒体分组）、`三个筛选弹层改走单选弹层`（逐个函数体断言不含 `Sheet(ctx`、含 `ChoiceSheetState(` 与 `ChoiceOption(`）。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（554 例全绿、lint 0 error）。
- **剩余**：`FileTabController` 里仍有 11 处 `Sheet(`（内容搜索、搜索结果、搜索历史、批量操作、收藏、目录选择器说明、解压目标等），其中「内容搜索」有输入框、「批量操作」有 `checked` 多选，可分别复用第二、三批的两种状态类。

### 更新包下载 401 修复（2.1.0 / versionCode 205）

- **症状**：2.0.0 内测「检查更新」能列出新版本，点「下载并安装」立刻失败，日志里是 `HTTP 401`。
- **根因**：B7（令牌出 URL）把 `X-Token` 挂到了 `SharedHttp.client` 与 `TransferService.TransferHttp.client`，但 `VersionCheckActivity` 自建了独立的 `http = OkHttpClient.Builder()…`，只有 `fetchVersion()` 手动加了头，`downloadApk()` 仍是裸 `Request.Builder().url(ver.url).get()`；而服务端 `/api/app/apk` 在 `routes.go:262` 是 `accessUser`，`api.go:306` 只认 `X-Token` 头或 `?token=`，且 `handleAppVersion` 只在请求带 `?token=` 时才把它回显进 `url`（B7 后客户端不再带，回显自然为空）。
- **修法**：`downloadApk()` 补 `header("X-Token", token)`（`sessionToken` 优先、退回 `token`），并把 `resp.code == 401` 映射为 `R.string.vc_session_expired`。护栏：`TokenUrlTest.更新包下载走XToken请求头`（截 `downloadApk` 函数体断言请求头与 401 文案）。
- **未修（有意）**：「复制直链」得到的 `/api/app/apk` 不含令牌，浏览器打开仍 401 —— 浏览器无法自定义请求头，B7 已决定不在 URL 里带令牌；正解是服务端签发一次性下载票据（评审安全 #16），排在后续。

### A-18 第四批记录（2.1.0 / versionCode 205）

- **`ActionItem` 增加 `iconRes: Int? = null`**：`ActionSheet` 的行从 `Box(Text)` 改成 `Row(Icon 20dp + Text)`，`tint` 危险动作取 `lin.danger`、其余 `lin.textDim`；旧调用点不传图标保持原样。
- **批量操作**：`FileTabController.showBatchActions` 从 `Sheet` + 逐条 `sheet.row(iconRes, …)` 改成先 `mutableListOf<ActionItem>()` 逐条 `items += ActionItem(…, iconRes = R.drawable.ic_…)`，再 `actionSheet = ActionSheetState(title = files_selected_count, items = items)` + `installOverlayHost()`；打包下载 / 删除 / 移动 / 复制 / 移入保险箱 / 加入合集 / 媒体隐藏与恢复 / 离线缓存 / 详情 的**全部条件分支与顺序保持原样**（`host.canWrite()`、`currentLibReadOnly()`、`sessionRole == "admin"`、`picked.size == 1`）。
- **内容搜索**：`showContentSearch` → `InputSheetState(title = ft_content_search, subtitle = ft_content_search_sub, hint = ft_keyword_hint, confirmLabel = action_search, cancelLabel = action_cancel)`，`onConfirm` 内保留「`trim().length < 2` → toast `ft_need_two_chars`」校验，成功后关弹层再 `runContentSearch(q)`。
- **护栏**：`SheetDialogsTest` 新增 `批量操作走Compose动作单并带图标`（不得 `Sheet(ctx`、必须 `ActionSheetState(`、必须 `iconRes = R.drawable.ic_`）与 `内容搜索走Compose输入弹层`（不得 `Sheet(ctx`、必须 `InputSheetState(`、必须保留 `ft_need_two_chars`）。
- **剩余**：`FileTabController` 里还剩 6 处 `Sheet(ctx` —— 收藏最近列表、内容搜索结果、搜索历史、批量删除确认、保险箱解锁输入、保险箱目录选择；其中后三处可直接复用 `ConfirmSheet` / `InputSheet`，下一批处理。

### A-18 第五批记录（2.2.0 / versionCode 206）

把上一批点名的三处「用户能看见的」View 弹层换成 Compose：

- **批量删除确认**：`confirmBatchDelete` → `confirmSheet = ConfirmSheetState(title = ft_batch_delete_title(n), subtitle = ft_batch_delete_sub, confirmLabel = action_delete, cancelLabel = action_cancel, destructive = true, onConfirm = { host.launch { …逐条 repo.delete… } })`；`ConfirmSheet` 自己先 `onDismiss()` 再执行，所以函数体里不再有 `sheet.dismiss()`。
- **保险箱解锁**：`askVaultPassword` → `InputSheetState(password = true, emptyError = ft_enter_password, confirmLabel = action_unlock, …)`；`SheetDialogs.kt` 的 `InputSheetState` 新增 `val password: Boolean = false`，`InputSheet` 据此用 `PasswordVisualTransformation()` 与 `KeyboardType.Password`（`numeric` 分支保留，二者互斥时密码优先）。解锁失败仍 toast，成功后 `VaultSession.unlock` + `BiometricGate.saveSecret`，最后回调 `action(tok)`。
- **保险箱目录选择**：`showVaultTargetPicker` 改 `ChoiceSheetState`。每层 `load(path)` 都重建选项：首项「导入到此 · <当前路径>」（点它 `onPick(path)`）、非根目录时「返回上一级」、其后是 `vaultList(token, path)` 里的文件夹（`📁 name`，点它进下一层）。原 `NestedScrollView` + `LinearLayout` + `TextView` 自建列表整段删除。
- **护栏**：`SheetDialogsTest` 557→561 例，新增 `批量删除确认走Compose确认弹层`、`保险箱解锁走密码输入弹层`（含 `val password: Boolean = false,` 与 `PasswordVisualTransformation()` 两处源码断言）、`保险箱目录选择走Compose单选弹层`（不得 `NestedScrollView(`，必须有 `ft_import_here` 与 `vault_up_one`）、`文件页只剩三处View弹层`（`Sheet(ctx` 计数必须等于 3，防止反弹）。
- **剩余**：无。A-18 在 `FileTabController` 内的 View 层弹层已清零，下一步转无障碍（样式 07/08）。

### A-18 第六批记录（2.2.2 / versionCode 208）

- **做了什么**：`FileTabController` 最后 3 处 `Sheet(ctx …)` 换 Compose —— ① `showFavoritesAndRecents()`（收藏 / 最近 / 继续观看三段列表）② `runContentSearch()`（结果列表，含空态文案）③ `showSearchHistory()`（历史词列表 + 危险色「清空」）。
- **新增组件**：`ui/sheet/SheetDialogs.kt` 里 `ListSheetRow(title, subtitle, value, iconRes, onClick)`、`ListSheetSection(label)`、`ListSheetState(title, subtitle, sections, rows, emptyText, closeLabel, clearLabel, onClear)`、`@Composable fun ListSheet(state, onDismiss)`（`PanelColumn`/`PanelHandle` 面板壳、`Column + verticalScroll` 限高 `screenHeightDp * 0.6`、`Haptics.tap`、`lin.danger` 清空按钮）。分组用 `sections` 先于 `rows` 渲染（与原三段 section 的视觉顺序一致）。
- **状态**：`FileTabController` 新增 `private var listSheet by mutableStateOf<ListSheetState?>(null)`，并在 `installOverlayHost()` 的 composition 里最后渲染（与 actionSheet/inputSheet/confirmSheet/choiceSheet/infoSheet 并列）。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL，563 例 0 失败、lint 0 error；`:app:verifyRoborazziDebug` 41 张基线逐像素未变。
- **护栏**：`SheetDialogsTest` 从 11 例扩到 14 例 —— `文件页已没有View层弹层`（`Regex("Sheet\(ctx")` 必须为 0）、`收藏与最近搜索历史走Compose列表弹层`（必须 `listSheet = ListSheetState(`，且不得出现 `sheet.section(` / `sheet.row(` / `sheet.show(`）、`列表弹层支持分组与清空动作`（`ListSheetState`/`ListSheetRow`/`ListSheetSection` 必须存在，清空按钮用 `lin.danger`，列表 `heightIn(max = maxListHeight)`）。
- **教训**：`import` 是按符号逐个写的，新增 Compose 组件后必须同时补 `ListSheet` / `ListSheetRow` / `ListSheetSection` / `ListSheetState` 四个 import，否则报 `Unresolved reference 'ListSheet'` 并连带 `Cannot infer type for this parameter`（`onDismiss` 的 lambda 参数推断不出来）。

### B5 补漏：2.2.0 播放页闪退（2.2.1 / versionCode 207）

- **现象**：2.2.0 里点视频进播放页直接崩，`java.lang.IllegalStateException: Cannot access database on the main thread`，堆栈 `PlayerActivity.onCreate` → `…runBlocking`。
- **根因**：B5 摘掉 `AppDatabase` 的「允许主线程查库」开关时，`PlayerController.bind()` 这条主线程路径漏了 —— 里面对非直链、非保险箱的 vpath 执行 `OfflineStore.localFile(context, vp, touch = true)`，而 `localFile` 内部 `runBlocking { dao.get }` + `touch` 写库。`bind()` 由 `PlayerActivity.onCreate` 同步调用，于是必崩。**摘开关的价值正在于此：漏一处就立刻暴露，而不是安静 ANR。**
- **修法**：`bind()` 改 `OfflineStore.localFileCached(context, vp)`（只读 `doneIndex` 内存索引 + `fileFor` stat），命中时调新增的 `OfflineStore.touchAsync(context, vp)` 把 `lastAccess` 投递到 `CoroutineScope(SupervisorJob() + Dispatchers.IO)`；`touchAsync` 对空白 vpath / 无 applicationContext 直接返回。
- **同时修掉的同类点**：`ui/tabs/TransferTabController.playOffline`、`exportOffline` —— 都是 View 点击回调（主线程）里直接 `OfflineStore.localFile(...)`，已整体移进 `host.launch { withContext(Dispatchers.IO) { … } }`（`exportOffline` 的「下载目录未设置 → 弹选择框」逻辑一并搬进协程，行为不变）。
- **护栏**：`DbThreadingTest` 新增 `播放页不在主线程查离线表`（`PlayerController.kt` 不得出现 `OfflineStore.localFile(`，必须用 `localFileCached(` 与 `touchAsync(`；`OfflineStore` 必须定义 `fun touchAsync(ctx: Context, vpath: String)`）与 `传输Tab离线播放与另存不在主线程查库`（两个函数体内必须有 `withContext(Dispatchers.IO)`）。
- **教训（很重要）**：B5 只按「已知 13 处」清单改是不够的，摘开关后的第一批真机点击就是回归测试。凡是 `runBlocking` 封装的 `object`（`OfflineStore`/`PlaybackStore`/`FavoritesStore`）的**非 suspend** 方法，都要逐个确认调用方线程；`localFile`/`get`/`all` 这类名字最容易在 Activity 生命周期里被顺手调用。

### B15 无障碍 07/08 + 启动图标（2.3.0 / versionCode 209）

- **热区**：`res/values/dimens.xml` 的 `button_height`、`touch_target` 44dp → 48dp；`ui/common/SubScreen.kt` 的 `SubAction` `.height(42.dp)` → `.heightIn(min = 48.dp)`；6 处 40dp 圆钮 → 48dp（`ui/search/SearchScreen.kt` 三条、`ui/picker/DirPicker.kt`、`ui/security/SecurityCenterScreen.kt`、`ServerConnectActivity.kt`）；`ui/connect/ServerConnectScreen.kt` 两个 44dp 主按钮 → `heightIn(min = 48.dp)`。
- **语义**：新增 `ui/a11y/A11y.kt` 的 `Modifier.asButton(label: String? = null, buttonRole: Role = Role.Button)`，挂在搜索结果返回、安全中心返回、目录选择关闭、媒体页「上一级」4 处。
- **图标**：`res/mipmap-{m,h,xh,xxh,xxxh}dpi/` 三套位图（`ic_launcher`、`ic_launcher_round`、`ic_launcher_foreground`）；`design/tokens.json` 的 `androidOnly.ic_bg` 由 `#0B1220` 改 `#95B2D4`（源图四角 24×24 均值）→ `node scripts/gen-tokens.mjs`；`AndroidManifest.xml` 改 `@mipmap/ic_launcher` + `android:roundIcon`；`mipmap-anydpi-v26/ic_launcher.xml` 与新增 `ic_launcher_round.xml` = `@color/ic_bg` + `@mipmap/ic_launcher_foreground`；删除 `drawable/ic_launcher_vec.xml`、`drawable/ic_fg.xml`。
- **护栏**：`A11yTest` 7 例（见 PLAN 记录）。
- **注意**：`colors.xml` 是全量生成物，`ic_bg` / `ic_accent` 必须改 `design/tokens.json` 再重跑生成器；本仓库单测用 **JUnit4**（`org.junit.Test` / `org.junit.Assert.assertTrue`，`assertTrue(message, condition)` 参数顺序），不是 `kotlin.test`。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` 570 例 0 失败、lint 0 error；`recordRoborazziDebug` 仅 4 张 `share_receiver*.png` 变。

### B16 首帧懒装配 + 去列表 crossfade（2.3.1 / versionCode 210）

- **#4 首帧懒装配**：`MainActivity` 改动 ① 构造 `MediaTabController` / `TransferTabController` 时不再 `.also { it.bind(tabRoot) }`；② 新增 `mediaTabBound` / `transferTabBound` / `homeComposed` / `meComposed` 四个一次性标记 + `ensureTabBound(tab: Tab)`；③ `selectTabFor()` 里 `bottomTab = tab` 之后立刻 `ensureTabBound(tab)`；④ `setupV4Pages()` 只保留数据准备（`meExpanded` / `refreshMeDisks` / `homeTab` 构造），两段 `setContent` 抽成 `composeHome()` / `composeMe()`。
- **#21 去 crossfade**：7 个滚动列表文件删掉 `crossfade(true)`；`FileDetailPane` / `ImageActivity` 的大图保留（只有一张图，不抢帧）。
- **为什么文件页仍 eager**：`FileTabController.bind()` 里会 `installOverlayHost()`，而媒体页长按 / 批量动作都通过 `host.showEntryActions` 复用它；文件页又是主页面，保持 eager 更稳。
- **护栏**：`PerfLazyTest` 5 例（见上）。
- **不可测性说明**：这两条只在真机冷启动 / 滚动时体现，单测与 Roborazzi 都测不出「快了多少」；因此用源码结构护栏 + `reportFullyDrawn` / StrictMode 的真机口径验收，不要在报告里编造毫秒数。
- **验证**：575 例 0 失败、lint 0 error、41 张基线逐像素未变。

## T2 安全收口记录（服务端 1.18.35 / Android 2.4.0 / versionCode 211）

评审安全 #1「全链路明文 HTTP」落地为「自签证书 + 客户端 TOFU 固定指纹」，不引入 CA 依赖、不改原有端口。

- **服务端**（`server/tls.go`、`config.go`、`api.go`、`routes.go`、`pair.go`、`main.go`）：新增 `DefaultTLSPort = DefaultPort + 2`（52782），与 HTTP 52780 / 发现 52781 / 上游 52700・52701 均不冲突（`coexistence_test.go` 守住）；`ensureTLSMaterial()` 在 `<数据目录>/tls/` 生成并复用 ECDSA P-256 自签证书，剩余不足 30 天 / 文件损坏 / 当前局域网 IP 不在覆盖范围时自动重签；`GET /api/server/tls` 为公开接口，返回 `enabled/port/scheme/hosts/fingerprint/fingerprintColon/notAfter`。
- **客户端**（`TlsTrust.kt`、`TlsBootstrap.kt`）：指纹 = 叶子证书 DER 的 SHA-256 大写十六进制，按 `host:port` 固定；不一致抛 `SSLPeerUnverifiedException`（文案走 `R.string.tls_fingerprint_mismatch`，I18n 护栏会拦硬编码中文）；`TlsTrust.configure()` 注入全部四处 OkHttp 客户端，`applyProcessDefaults()` 覆盖 `HttpsURLConnection` 默认信任链（ExoPlayer 播放走它）；`TlsBootstrap.preferred()` 在连接时探测并自动把 HTTP 升级为 HTTPS，`/api/health` 通过才切换。
- **用户可见**：设置 →「连接与账号」→「服务器与安全」显示证书指纹，「重新信任证书」带中间人风险说明。
- **取舍**：系统 `DownloadManager` 独立进程无法注入信任链（App 下载统一走 `TransferService`）；mDNS 仍只广播 HTTP，靠连接时探测升级；浏览器直链下载的一次性票据（安全 #16）仍待办。
- **验证**：`go test ./...` 全绿（13.5s，含新增 `server/tls_test.go` 6 例）；`:app:testDebugUnitTest :app:lintDebug` **582 例 0 失败**、lint 0 error；`recordRoborazziDebug` 41 张基线逐像素未变；新增 `TlsTest.kt` 7 例。
- **踩坑**：`I18nGuardTest` 以文件为单位统计「硬编码中文字面量」，新文件基线为 0——异常文案必须走 `strings.xml`（`TlsTrust` 里用 `LinNasProApp.instance?.getString(...)` 取，取不到时回落英文）；`transfer/TransferService` 在子包，需显式 `import com.linnaspro.app.TlsTrust`。
- **文档**：新增 `docs/TLS.md`，`docs/COEXISTENCE.md` 补 52782 两行。

### T1 设计系统一致性第一批（2.4.1 / versionCode 212）

对应评审布局样式 #06（`LinNasRadius` / `LinNasSpace` 零引用、63 种 dp、17 种圆角）、#13（24 种字号含半档）、#14（`items()` 缺 key）、#24（hero 渐变写死色）。

- **字号**：21 处 `10.5 / 11.5 / 12.5 / 13.5 sp` → `LinNasType.OVERLINE` / `CAPTION` / `BODY_SMALL`（11 / 12 / 13）。文件：`FavColActivity.kt`（13 处）、`VersionCheckActivity.kt`（3 处）、`ui/vault/VaultScreen.kt`、`ui/nav/AppBottomBar.kt`、`ui/media/MediaScreen.kt`、`ui/common/EmptyState.kt`。
- **列表 key**：`ui/sheet/ActionSheet.kt`（`items(state.items, key = { it.label })`）、`ui/player/PlayerSheets.kt`（`shown.size` 两处 + `orderIdx.size`）、`ui/backup/BackupActivity.kt`（`names.size`，key 用索引前缀保证唯一）。
- **令牌落地（像素不变）**：`LinNasRadius` 增 `ROW = 12`、`SHEET = 24`；`LinNasSpace` 增 `sheetHorizontal = 20.dp`、`sheetVertical = 18.dp`、`rowVertical = 14.dp`（全部取自既有弹层实测值，所以快照零变化）；`ActionSheet.kt` / `SheetDialogs.kt` 的 `.padding(horizontal = 20.dp, vertical = 18.dp)`（3 处）、`RoundedCornerShape(12.dp)`（3 处）、`.padding(horizontal = 12.dp, vertical = 12.dp)`（2 处）、行内边距 `12 / 14` 全部改为令牌。
- **hero 暗角**：`ui/home/HomeScreen.kt` 的 `Color(0xFF04060A)` 收敛为 `compose/LinNasDesign.kt` 新增的 `LinNasScrim.hero`，KDoc 明确「非主题化：叠着白字，跟主题走会在浅色主题下失去对比度」。**踩坑**：先试过改成 `lin.ink`，浅色主题下 hero 底部被洗成浅蓝、白字对比度明显下降（新旧截图逐像素对比后确认），故回退为固定暗色 + 令牌化。
- **护栏**：新增 `DesignSystemTest.kt` 5 例——`字号只取LinNasType阶梯`（扫 `src/main` 的 `.kt`，剥掉注释后不得出现半档字号）、`列表项都带稳定key`、`设计令牌被真实使用`（`LinNasType` ≥ 10、`LinNasSpace` ≥ 5、`LinNasRadius` ≥ 6）、`弹层面板走间距与圆角令牌`、`首页hero暗角走令牌而不是裸颜色`（同时禁止 `HomeScreen.kt` 出现裸 `Color(0x…)`）。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` 587 例 0 失败、lint 0 error；`verifyRoborazziDebug` 41 张基线逐像素未变（先按旧基线校验失败 → 定位为 hero 改动 → 换成等值令牌后恢复零 diff）。
- **未做（下一批）**：Toast 28 处 → Snackbar、空态 4 套（`ui/common/EmptyStateCard` / `ui/compose/EmptyState` / `ui/trash/TrashScreen.EmptyState` / `FilesEmptyState`）统一、`ThemeColors` 兜底灰 `0xFF88919F`、`rememberSaveable` 0 次、令牌在其余页面继续铺开（`Sheet(ctx` 类 View 弹层仍有约 76 处）。

### T1 设计系统一致性第二批（2.4.2 / versionCode 213）

对应评审布局样式 #17（Toast 28 处、无 Snackbar）。

- **新增 `Snack.kt`**：`object Snack`。`attach(app)` 注册 `ActivityLifecycleCallbacks`，只记 `WeakReference<Activity>`（onResume 赋值，onPause/onDestroy 清空，不在回调里持强引用，避免泄漏）；`show(message, actionLabel = null, onAction = null)` 直接取当前可见 Activity，另有 `show(context, …)` 重载供拿 Context 的旧代码使用；`findViewByIdActivity()` 逐层拆 `ContextWrapper` 兜底。
- **样式**：`MaterialShapeDrawable(ShapeAppearanceModel.setAllCornerSizes(12dp))` + `lSurfaceHigh` 填充 + `lOutline` 1dp 描边 + 8dp elevation + 外边距 16dp；子 `TextView` 统一 `lText`，`setActionTextColor(lPrimary)`。因此十套主题都跟随，也不会像系统 Toast 那样压在底部导航上。
- **回退**：`activity == null || isFinishing || isDestroyed` 时退回 `Toast.makeText(...)`——后台任务或页面正在关闭时提示依然会显示。
- **迁移**：24 个文件 24 处 `Toast.makeText(this/ctx, msg, LENGTH_SHORT).show()` → `Snack.show(msg)`。`grep -rn "Toast.makeText" src/main` 现在只命中 `Snack.kt` 的回退行与它的 KDoc。
- **踩坑**：① 替换脚本把自己的 `Snack.kt` 也扫了，KDoc 里举例的 `Toast.makeText(...)` 字面量后面没有 `.show()` → `AssertionError`，改成扫描时跳过 `Snack.kt`；② 子包（`ui/settings`、`ui/backup`）要显式 `import com.linnaspro.app.Snack`，根包文件加了同包 import 反而是多余的（已清掉）。
- **护栏**：新增 `SnackTest.kt` 4 例（`不再直接用Toast`、`Snack只在拿不到Activity时退回Toast`、`应用启动时注册Snack`、`提示调用点已经迁移`）。
- **验证**：`:app:testDebugUnitTest :app:lintDebug` 591 例 0 失败、lint 0 error；`verifyRoborazziDebug` 41 张基线逐像素未变。
- **未做（下一批）**：空态 4 套统一（`ui/common/EmptyStateCard` 插画版 / `ui/compose/LinNasComponents.EmptyState` 圆占位版 / `ui/trash/TrashScreen.EmptyState` 图标版 / `FilesEmptyState` 筛选空态）、`ThemeColors` 兜底灰 `0xFF88919F`、`rememberSaveable` 0 次、`LinNasRadius`/`LinNasSpace` 继续铺开。

### T1 设计系统一致性第三批（2.4.3 / versionCode 214）

覆盖评审 布局样式 #10（空态 3 套）、#22（`ThemeColors` 兜底灰）、#15（`rememberSaveable` 0 次）。

- **空态统一**：`ui/common/EmptyState.kt` 抽出私有 `EmptyStateBody(kind, title, hint, actionLabel, onAction, titleSize)` 与新的 `EmptyStateView(...)`（页面级、不带卡片底，支持 `verticalPadding` 与 `centerVertically`）；`EmptyKind` 新增 `Trash`（Canvas 画桶身 / 桶盖提手 / 两条竖纹）。四套旧空态改为委托，逐条：

  | 旧实现 | 新实现 |
  |---|---|
  | `ui/compose/LinNasComponents.kt` `EmptyState(title, hint)`（88dp 圆占位 + 纯文字，会话 / 唤醒页用） | `EmptyStateView(EmptyKind.Generic, …)`，`centerVertically = true` |
  | `ui/media/MediaScreen.kt` `EmptyState(onRetry)`（已用插画） | `EmptyStateView(EmptyKind.Media, …, actionLabel = search_retry)` |
  | `ui/trash/TrashScreen.kt` `EmptyState()`（`ic_trash_bin` 图标版） | `EmptyStateView(EmptyKind.Trash, …, verticalPadding = 44.dp)` |
  | `ui/files/FilesHeader.kt` `FilesEmptyState(...)`（同心三层圆 + 文件夹图标） | `EmptyStateView(EmptyKind.Files / Search, …, actionLabel = ui_clear_filters)` |

- **胶囊按钮的坑（值得记）**：动作胶囊最初沿用「背景画在 `Text` 的 modifier 上」的写法，在高度受限的容器里会被压成 4px 高的一条线（`heightIn` 会被父级 `maxHeight` 强制收缩）。改为背景画在 `Box` 上 + `heightIn(min = 34.dp)` + 内层 `Text(maxLines = 1)`；同时快照容器要给足高度（模板里每格 300dp），否则仍然是「容器太矮」而不是组件本身的问题。
- **主题兜底**：`ThemeColors.color` 先 `ta.hasValue(0)`，缺失时 `BuildConfig.DEBUG` 下 `Log.w("ThemeColors", "missing theme attribute 0x…")`（日志必须用英文字面量，否则触发 i18n 护栏）再回落 `0xFF88919F`。**复核结论**：评审「兜底灰导致 `isDark` 误判」已不成立——`compose/LinNasColors.kt:26` 是 `val isDark get() = luminance(ink) < 0.5f`，不经过 `ThemeColors`；真实风险是「属性缺失时静默变灰」，已用日志暴露。
- **`rememberSaveable`**：`ui/sheet/SheetDialogs.kt` 的 `InputSheet` 文本 `remember(state)` → `rememberSaveable(state)`。其余页面的滚动位置本由 `rememberLazyListState`（内部即 saveable）保存，无需改。
- **护栏**：新增 `android/app/src/test/java/com/linnaspro/app/EmptyStateTest.kt` 6 例——`空态插画只有一个实现`（全仓只有 `EmptyState.kt` 有 `fun EmptyIllustration(`）、`四套页面空态都委托EmptyStateView`（且不得再出现 `EmptyIllustration(`）、`回收站有独立插画分支`、`主题属性缺失时不静默兜底`（必须 `hasValue(0)` + `BuildConfig.DEBUG` + `Log.w(`）、`输入弹层文本可保存`、`暗色判定来自主题底色`（必须含 `luminance(ink)`）。
- **快照**：新增 `empty_states.png`（文件空态 + 筛选无结果带「清空筛选」）与 `empty_states_2.png`（回收站 + 媒体库带「重试」），均人工目视核对；41 张旧基线未变。
- **验证**：`:app:testDebugUnitTest :app:lintDebug :app:verifyRoborazziDebug` BUILD SUCCESSFUL，**599 例 0 失败**、lint 0 error。

### T1 设计系统一致性第四批（2.4.4 / versionCode 215）

**目标**：把「信息 + 输入 + 多个动作」这类弹层从 View 版 `Sheet` 迁到 Compose，同时给 View 版二级页一个可复用的 Compose 弹层宿主。

**新增基础设施**

- `android/app/src/main/java/com/linnaspro/app/ui/sheet/SheetHost.kt`：`class SheetHost(private val activity: ComponentActivity)`，`show(block: @Composable () -> Unit)` / `dismiss()`。宿主 `ComposeView` 尺寸 `ViewGroup.LayoutParams(1, 1)`，叠在 `android.R.id.content` 最上层，`ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed`，首次 `show()` 惰性创建；因为弹层由 `Dialog` 在独立窗口绘制，1dp 宿主足够且不挡页面点击。
- `android/app/src/main/java/com/linnaspro/app/ui/sheet/FormSheet.kt`：`FormSheetState(title, subtitle, texts: List<String>, info: List<InfoRow>, fields: List<FormField>, segments: List<String>, selectedSegment: Int, actions: List<FormAction>, extra: (@Composable () -> Unit)?)`；`FormField(hint, initial, numeric, password, required, requiredError)`；`FormAction(label, style, onClick(values: List<String>, segment: Int))`；`FormActionStyle { Primary, Tonal, Danger }`。`FormPanel`（非 Dialog，可单独渲染/快照）与 `FormSheet`（Dialog + 底部对齐）分离；内容区 `verticalScroll`，避免长表单把按钮挤出屏幕；必填留空 → `errors[i] = f.requiredError ?: f.hint` 并阻止动作。
- `ui/sheet/SheetDialogs.kt` 的 `PanelColumn` / `PanelHandle` 由 `private` 改 `internal`，供 `FormSheet` 复用同一套面板外观（`LinNasSpace.sheetHorizontal/sheetVertical`、`RoundedCornerShape(24.dp)`、`lSurface` + `lOutline`）。

**迁移清单（11 处 → 0）**

| 文件 | 原弹层 | 迁移后 |
|---|---|---|
| `TrashActivity.kt` | 行操作（恢复 / 彻底删除）、彻底删除确认、清空回收站确认 | `ActionSheet` + 2×`ConfirmSheet` |
| `DevicesActivity.kt` | 设备详情（键值 + 别名输入 + 4 个动作）、拉黑确认、踢下线确认、清空设备确认 | `FormSheet` + 3×`ConfirmSheet` |
| `SharesActivity.kt` | 行操作（复制 / 取消）、分享链接（地址 + 密码/下载 + 二维码）、新建分享（3 输入 + 分段）、取消分享确认 | `ActionSheet` + 2×`FormSheet` + `ConfirmSheet` |

全仓 `Sheet(` 实例化：69 → 58 处（按 `grep -rc "[^a-zA-Z]Sheet("` 统计，排除 Compose 弹层组件自身）。

**护栏**：`android/app/src/test/java/com/linnaspro/app/SheetMigrationTest.kt` 6 例——`回收站与设备与分享页不再newView弹层`、`已迁移页面都挂了Compose弹层宿主`、`弹层宿主不遮挡页面点击`、`表单弹层会拦住空的必填项`、`表单弹层支持信息键值文本分段与附加内容`、`二维码在Compose里渲染而不是塞View`。

**经验**：① 分享二维码原来靠 `sheet.customArea()` 往弹层里塞 `ImageView`，Compose 化后直接用 `Image(bitmap.asImageBitmap())`，`dp()` 转换函数随之删除；② `OutlinedTextField` 在 Material3 1.2 没有 `supportText` 参数（只有 `supportingText`），别照着记忆写；③ 新建文件里不要出现中文字面量（`I18nGuardTest` 对新文件基线为 0），需要文案就走 `strings.xml`。

**验证**：`:app:compileDebugKotlin` 33s 通过；`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL 2m6s，**605 例 0 失败**、lint 0 error；`:app:verifyRoborazziDebug` 43 张基线逐像素未变。

### T1 设计系统一致性第五批（2.4.5 / versionCode 216）

- 范围：评审 A-18 的第五批 —— `VaultActivity.kt` 的 13 处 View 弹层。
- 组件增强（`ui/sheet/`）：`ActionItem.subtitle`、`ActionSheetState.subtitle`、`FormAction.iconRes`、`FormSheetState.errorText`、`FormSheetState.validate((values, segment) -> String?)`；`FormPanel` 内 `formError` 优先于 `errorText` 渲染，动作点击先过 `validate`。
- 迁移（11 处）：`promptSetup` / `showChangePassword` / `showPasswordSheet`（+ `error` 参数，密码错误重开面板）→ `FormSheet`；`showMkdir` / `renameEntry` → `InputSheet`；`showBatchActions`（5 项，图标 + 副标题）/ `showEntryMenu`（10 项）→ `ActionSheet`；`showVaultFavorites` → `ListSheet`；`showVaultInfo` → `InfoSheet`；`confirmBatchDelete` / `confirmDelete` → `ConfirmSheet`。
- `unlockWithPassword` 的 `sheet: Sheet?` 参数改为 `close: (() -> Unit)?`，避免弹层实现泄漏到解锁逻辑里。
- 未做（下一批）：`showVaultDirPicker` / `pickLibrary` 仍是 `customArea()` + 手工 `LinearLayout`/`NestedScrollView`（多选、长按加选、当前目录定位），需要新组件 `DirBrowserSheet` 一并替换。
- 验证：`608 例 0 失败`、lint 0 error、43 张基线未变。
- 教训：`onConfirm = { ... return@InputSheet }` 不成立 —— 该 lambda 是 `InputSheetState` 的构造参数，不是直接传给 `InputSheet(...)` 的尾随 lambda，Kotlin 报 `'return' is prohibited here`；改成 `if (...) { ... }` 结构。

### T1 设计系统一致性第六批（2.4.6 / versionCode 217）

- 新增 `ui/sheet/DirBrowserSheet.kt`：`DirEntry(label, path, isDir, pickOnClick, longPick)`、`DirBrowserState(title, primaryLabel, cancelLabel, crumbText, loader, onPrimary, subtitle, multiSelect, rootEntry, upEntry, currentFolderEntry, pickedNoneHint, pickedCountText)`、`DirBrowserSheet`。
- 迁移：`VaultActivity.showVaultDirPicker`（移动到 / 复制到，含「不能移动到自身子目录」校验与就地报错）、`VaultActivity.pickLibrary`（导出到存储库 = 单选目录；导入文件 = 多选，文件点击勾选、目录长按整体加入、「导入当前文件夹」动作行）。
- `VaultActivity` 的 `Sheet(this` 2 → **0**，`currentPath` 字段随之删除；全页弹层统一为 Compose。
- `SheetMigrationTest` 9 → 10 例。
- 教训：`CombinedClickable` 的 `onLongClick` 是 `(() -> Unit)?`，给 `null` 即为普通点击；多选勾选样式靠 `picked` 快照列表读值触发重组，不需要额外的 `refresh()`。

### T1 设计系统一致性第七批（2.4.7 / versionCode 218）

- 迁移 `SpaceActivity` 7 处 View 弹层：`showMessageActions`（`ActionSheet`，回复行 `subtitle` 放原文摘要）、`showAttachmentActions`（`ActionSheet`，标题下 `subtitle` 放文件大小）、`pickLibrary`（存储库列表 → `ActionSheet`，`subtitle` 放库路径）、`browseDir`（每层重建 `ActionItem` 列表：保存到当前文件夹 / 子目录 / 上一级）、`showManage`（`FormSheet`：`subtitle` 是容量摘要，`extra` 放 `SwitchRow`，`FormActionStyle.Danger` 的「清空这个账号的空间」仅非 viewer 角色可见）、`confirmCleanup` / `confirmDelete`（`ConfirmSheet`，`destructive = true`）。
- 新增 `ui/space/SpaceNotifySwitchRow.kt`：`@Composable fun SwitchRow(title, subtitle, checked, onCheckedChange)`，文案全部由调用方传入（新文件不得出现中文字面量，`I18nGuardTest` 守着）；开关配色走 `lin.primary` / `lin.surfaceHigh` / `lin.outline`，跟随十套主题。
- `SpaceActivity` 的 `Sheet(this` 7 → **0**，改用 `private val sheets = SheetHost(this)`；`MaterialSwitch` 手工行、`customArea()` 全部消失。
- `SheetMigrationTest` 10 → 12 例：新增「对话空间页没有View弹层了」（`Regex("Sheet\\(this")` 计数 0、无 `sheet.row(` / `sheet.danger(` / `customArea()`、必须有 `SheetHost` 且用到 ActionSheet/FormSheet/ConfirmSheet）与「空间管理弹层用Compose开关行」（`SpaceActivity` 必须用 `SwitchRow(`、不得再有 `notifySwitch` 变量；组件必须有 `onCheckedChange` 且不含中文）。
- 验证：`611 例 0 失败`、lint 0 error、43 张基线未变。

### T1 设计系统一致性第八批（2.4.8 / versionCode 219）

- 迁移 `CollectionsActivity` 5 处：`showCollectionActions`（`ActionSheet`，`subtitle` = 条目数）、`showCreateSheet` / `showRenameSheet`（`InputSheet`，`emptyError` 就地报错；`doCreate` / `doRename` 改为收名称字符串）、`confirmDelete`（`ConfirmSheet`）、`showManageEntries`（`ListSheet`，`emptyText` 为空合集文案，行的 `subtitle` 是「文件夹 / 文件」，点一行移除该条目）。
- 连续移除：`confirmRemoveEntry` → `removeEntry`，成功后 `loadDetail()` 刷新页面、再 `client.collectionsList()` 取最新合集并 `showManageEntries()` 重开面板（原来 View 版是 `dismissOnClick = false`，面板不关可以连着删；Compose 版靠重开保持同样的操作节奏）。
- 迁移 `FileDetailActivity` 4 处：`shareSheet`（`ActionSheet`，注意 lambda 里 `Intent(this@FileDetailActivity, …)`，Compose lambda 的 `this` 不是 Activity）、`renameSheet`（`InputSheet`，成功才 `sheets.dismiss()`，失败留在面板）、`moveSheet`（`ActionSheet`，先 `libs.filter { "/${it.id}" != "/${libIdOf(vpath)}" }` 排掉当前库，再把「取消」作为最后一个 `ActionItem`）、`deleteSheet`（`ConfirmSheet`）。
- 坑：`grep "Sheet(this"` 数不到写成多行的 `Sheet(\n            this,` —— `FileDetailActivity.deleteSheet` 就是这种写法，只按 grep 计数会漏掉第四处，迁移时必须按函数逐个过。
- 两页 `Sheet(this` / `= Sheet(` 均归零，改用 `SheetHost`；`SheetMigrationTest` 12 → 14 例。
- 验证：613 例 0 失败、lint 0 error、43 张基线未变。

### T1 设计系统一致性第九批（2.4.9 / versionCode 220）

- 新增 `android/app/src/main/java/com/linnaspro/app/ui/sheet/FsDirPickerSheet.kt`：`FsDirRow(label, path, iconRes, pick)`、`FsDirAction(label, style, onClick(path, name))`、`FsDirPickerState(title, subtitle(path), nameHint, initialPath, initialName, autoName(path), load(path), extraActions, primaryLabel, cancelLabel, emptyPathHint, emptyText, onPrimary(path, name))` + `FsDirPickerSheet` / `FsDirPickerPanel`。自动命名只在用户还没改过名称时跟随目录（`if (!nameEdited)`）；`path` 为空时点 `pick` 行报 `emptyPathHint`；加载中显示 `…`，读失败显示异常信息。文件内不含中文字面量（`I18nGuardTest` 新文件基线 0）。
- `AddLibrarySheet.kt` 全量重写：删掉 `customArea()`、手拼 `LinearLayout`、`TextWatcher`；`loadRows` 的根目录读 `drives`（`磁盘 X · 剩余 …`）、非根读 `dirs` 并追加 `FsDirRow("✓ 就选这个目录", p, ic_sheet_check, pick = true)` 与首行 `.. 返回上一级`；`showNewFolder` / `showManualPath` 改走 `InputSheet`。**坑：Kotlin 局部函数不能前向引用**，`createFolder` / `submitManual` 重开选择器必须经 `var openPicker: (String) -> Unit = {}` 间接调用，否则 `Unresolved reference 'showPicker'`。
- `UserAdminActivity`：`showCreate` / `showEdit` → `FormSheet`（`segments = ROLE_LABELS`、`selectedSegment = ROLE_CODES.indexOf(...)`；编辑时密码非必填，留空不改）、`confirmDelete` → `ConfirmSheet`（`user_delete_body` 带用户名）。
- `MainActivity`：`showMeDisabledHint` → `FormSheet`；`showDownloadDirDialog` → `FormSheet`（选择目录 / 清除 / 取消三个动作）；`showActionSheet` → `ActionSheet`（按文案前缀「删除 / 清空 / 移除」自动标危险色）。
- `ui/tabs/TabHost.kt` 接口新增 `val sheets: com.linnaspro.app.ui.sheet.SheetHost`；`TransferTabController` 三处 `Sheet(ctx, …)` → `host.sheets.show { ConfirmSheet(...) }`。
- `SheetMigrationTest` 14 → 17 例：新增「用户管理与添加存储库没有View弹层了」「传输页与主页没有View弹层了」「目录选择弹层支持逐级浏览与自动命名」。
- 验证：`616 例 0 失败`、lint 0 error（73 Warning + 3 Information）、43 张基线未变。

### T1 设计系统一致性第十批（2.4.10 / versionCode 221）

- `LibraryAdminActivity`：`showEdit` → `FormSheet`（两个必填 `FormField`，`requiredError` 用 `lib_name_required`；只读开关走 `segments`，启用开关放 `extra` 复用 `com.linnaspro.app.ui.space.SwitchRow`，`enabled` 用局部 `var` 捕获——`SwitchRow` 自己持有 `remember(checked)` 的视觉状态）；`confirmDelete` → `ConfirmSheet`（`lib_delete_body` 带库名）。
- `StorageActivity`：`showPath` → `InfoSheet`（单段 `InfoSection`，路径 `mono = true`）；`showDupGroups` → `ListSheet`（行的 `subtitle` 是前三个文件名，超 30 组追加一行提示）。
- `VersionCheckActivity`：两处 → `FormSheet`。动作点击不会自动关面板，必须自己 `sheets.dismiss()`；`checkUpdate()` 与 `installPermissionLauncher.launch(...)` 都放在 dismiss 之后。
- `AuditActivity`：`showDetail` → `InfoSheet`（请求行 `mono`）；`showFilter` → `ChoiceSheet`，`ChoiceOption` 的 `onPick` 在 `onDismiss` 之后执行，所以回调里只需改 `filterState`。
- 坑：`ListSheetRow.onClick` 无默认值，纯展示行也要显式 `onClick = {}`，否则 `No value passed for parameter 'onClick'`。
- `SheetMigrationTest` 17 → 20 例（新增四页无 View 弹层、库编辑用表单+开关行、存储与日志只读内容用 Compose 面板）。
- 验证：`619 例 0 失败`、lint 0 error、43 张基线未变。

### T1 设计系统一致性第十一批（2.4.11 / versionCode 222）

- 收口最后 11 处 View 版 `Sheet`：`SearchActivity`、`LoginActivity`、`MaintenanceActivity`、`AlertsActivity`、`CollectionPicker`、`ui/tabs/FileTabController`、`ImageActivity`、`FavColActivity`。
- 新增 `SheetMigrationTest` 3 例（含「全仓不再有 View 版弹层构造」的全量目录扫描），累计 23 例。
- 遗留（不在本批）：`FavColActivity.promptRename` / `moveToFolderDialog` 仍用 `AlertDialog`（不是 `Sheet`，属下一轮「对话框统一」）；`PlayerController` 的「更多 / 选集」两个 `BottomSheetDialog`；`ScreenScaffold.kt` 里的 `Sheet` 类本身等全仓清零后再删。

### T1 设计系统一致性第十二批（2.4.12 / versionCode 223）

- `FavColActivity`：9 处 `AlertDialog` 全部换 Compose —— `promptRename` / `newFolderDialog` / `newCollectionDialog` → `InputSheet`；`deleteFolderConfirm` / `deleteCollectionConfirm` → `ConfirmSheet`；`favoriteMenu` → `ActionSheet`；`pickFolderFor` / `moveToFolderDialog` / `moveToCollectionDialog` → `ListSheet`。
- 该文件 `AlertDialog.Builder` 归零，`SheetMigrationTest` 23 → 24 例（新增「收藏页对话框都换成 Compose 弹层」：禁止 `AlertDialog.Builder(`，并要求 `InputSheet` / `ConfirmSheet` / `ListSheet` / `ActionSheet` 齐全）。
- 明确不做：`PlayerController` 的「更多 / 选集」两个 `BottomSheetDialog`——内容已是 Compose，外层只提供拖拽关闭与 peekHeight 展开手势，迁到通用 `Dialog` 会丢手势；留作「弹层手势统一」专项。
- 坑（第二次踩）：`cut(text, start, end, new)` 必须让 `end` 不参与替换（`j = index(end, i)`），否则 end 锚点被吃掉、后续断言 `start count=0` 失败；`end` 锚点还要保证全文唯一（`setNegativeButton(...).show()\n    }` 这类尾片段会出现多次，要用下一个函数头或注释做锚点）。
### T1 设计系统一致性第十三批（2.4.13 / versionCode 224）

- **非令牌色归口**：`tokens.json` 的 `androidComponentColors` 扩到 10 项（五个强调色 + 深浅两支警示琥珀 + 两支遮罩），
  `colors.xml` 由生成器输出 `accent_* / warn_on_* / scrim / scrim_strong`。Compose 侧统一从 `compose/LinNasAccents.kt` 取。
- **迁移清单**：`LibraryAdminActivity.LIB_TINTS`、`FilesList.LIB_ACCENTS`、`SettingsHomeScreen.CATEGORY_ACCENTS` 三处完全重复的五色表删除；
  `StorageActivity` 弧线与图例、`SearchScreen.kindTint`、`TrashScreen` 的类型色与警示色、`DirPicker` 文件夹色、`FavColActivity` 三处遮罩全部改走 `LinNasAccents`。
- **棘轮**：`architecture/ColorTokenGuardTest.kt` 按文件比对 `src/test/resources/color-baseline.txt`（未登记文件上限 0），
  第二例断言 `colors.xml` 真含这些颜色资源、`LinNasAccents` 真用 `colorResource`。颜色总数 76 → 45，剩 45 处集中在 `ui/player/`（刻意固定的深色）与 `LinNasDesign`（影院底）。
- **教训**：`ColorTokenGuardTest` 的基线文件是「数量\t路径」，与 `I18nGuardTest` 一致；第一版写成「路径\t数量」直接 `NumberFormatException`。
  正则必须带 `(?<![A-Za-z])` 前缀判断，否则 `setBackgroundColor(0x22FFFFFF)` 这种非 Compose 调用会被误算。
- **视觉影响**：搜索页 / 回收站 / 目录选择的类型色改为强调色后色相略有变化（例如视频 `#5EA0FF` → `#6EA8FE`、回收站图片 `#5B8DEF` → `#6EA8FE`），
  这三处不在 Roborazzi 基线里，41+2 张快照全部未变。

### T1 设计系统一致性第十四批（2.4.14 / versionCode 225）

弹层手势统一（下拉关闭）：

- 新增 `android/app/src/main/java/com/linnaspro/app/ui/sheet/SheetDrag.kt`（`SheetDragState`、`rememberSheetDragState`、
  `Modifier.sheetDrag`、`SheetDragHandle`，阈值 `SheetDismissDragDp = 96`）。
- `PanelColumn` 加 `drag` 形参；九个面板接线：`ActionSheet`、`ChoiceSheet`、`ConfirmSheet`、`InputSheet`、`InfoSheet`、
  `ListSheet`、`FormPanel`、`DirBrowserSheet`、`FsDirPickerPanel`。
- 手势只挂拖柄、只吃竖向拖、`change.consume()` 防止和滚动抢；未过阈值 `animateTo(0f)` 回弹。
- 新增 `SheetDragTest`（三个断言：面板接手势、不得有死把手 `PanelHandle()`、阈值只在 `SheetDrag.kt`）。
- 未做：`PlayerController` 的两个 `BottomSheetDialog` 仍用 Material 自带下拉手势（内容已是 Compose），
  若要完全统一容器，留到「播放器弹层专项」。

### T1 设计系统一致性第十五批（2.4.16 / versionCode 227）

评审 #4「首帧前建 8 个 ComposeView」的残余收口。

- 已核实：`MainActivity.ensureTabBound(tab)` 早已按 Tab 懒装配（`homeComposed` / `mediaTabBound` /
  `transferTabBound` / `meComposed` 四个标志），首页、媒体、传输、我的都不在 `onCreate` 组合。
- 本轮补的洞：`ui/tabs/FileTabController.kt` 的 `bind()` 无条件调 `installDetailPane()`，而双栏详情栏在
  手机上是 `GONE`——首帧白组合 `FileDetailPane` 整套树（含缩略图槽位与两行动作）。
- 改法：`bind()` 去掉该调用；新增 `private var detailPaneInstalled` + `ensureDetailPane()`，
  在 `setDualPane(true)`、`selectForDetail()` 时按需装配；`setDualPane(false)` 仍是 `clearDetail()`。
- 护栏：新增 `architecture/LazyComposeTest.kt`（3 例）锁住「四页懒装配 + `onCreate` 不得直接组合」「详情栏只在双栏装配」
  「传输页轮询只在前台」，并在 `AGENTS.md` 的护栏清单登记 `LazyComposeTest`。
- 未做：`#21` 去 `crossfade`（列表滚动时的淡入抢帧）；文件页多选与排序栏重做。

### T1 安全加固第十六批（2.4.18 / versionCode 229）

评审安全第 13 条「更新包无 hash 校验、可降级」的收口。

- 服务端：`server/app_update.go` 的 `appVersionInfo` 加 `Sha256 string `json:"sha256,omitempty"``，`handleAppVersion`
  在非空时回填 `sha256`；`scripts/release.ps1` 生成 `release/android-version.json` 时用
  `Get-FileHash -Algorithm SHA256` 写入 `sha256`（文件不存在则留空）。
- 客户端：新增 `com/linnaspro/app/UpdateIntegrity.kt`（`sha256Hex(bytes)` / `sha256Hex(file)` / `matches(expected, actual)`）；
  `VersionCheckActivity.downloadApk()` 下完即比对清单哈希，不一致删除并抛 `vc_apk_hash_mismatch`；
  `installApk()` 增加 `expected.code <= localCode` 的降级拦截（`vc_apk_downgrade_blocked`）。
- 兼容性：旧服务端清单没有 `sha256` → `matches("")` 返回 true，安装路径不受影响；旧客户端忽略新字段。
- 护栏：`android/app/src/test/java/com/linnaspro/app/UpdateIntegrityTest.kt`（5 例，含清单/脚本/客户端源码断言）。
- 未做：服务端 `Version` 未递增、未重打 exe —— `server/` 当前有并行会话的在飞改动，避免把半成品打进发版产物；
  服务端版本与 exe 随下一批服务端改动统一发布。

### T1 安全加固第十六批之二（2.4.20 / versionCode 231）

评审安全第 6 条「Keystore 未绑生物识别」的低风险收口（用户选 A 案：不加额外指纹，只加设备解锁约束）。

- `BiometricGate`：密钥别名 `linnas_secure_key_v2`，生成时 API 28+ 加 `setUnlockedDeviceRequired(true)`
  （锁屏状态下密钥不可用）；256 位不可用回退 128 位；生成失败（设备无安全锁屏等）回退为不带约束。
- 迁移：`BiometricGate.migrate()` 在 `LinNasProApp.onCreate` 的后台线程跑一次，把 `linnas_secure` 里
  旧别名密文用新密钥重存，全部成功后 `deleteEntry("linnas_bio_key")` 删除旧密钥；中途失败保持原样。
- 兼容：`loadSecret` 新密钥失败时回退旧密钥并顺手重存；`hasSecret()` 提供不解密的存在性判断，
  `Prefs.hasBioCredentials` 与 `VaultActivity.bioUnlockAvailable()` 改用它，主线程不再做 AES。
- 护栏：`android/app/src/test/java/com/linnaspro/app/BiometricKeyHardeningTest.kt`（4 例）。
- 未做（需真机 + 接受体验变化）：per-use CryptoObject 绑定、`setInvalidatedByBiometricEnrollment(true)`、StrongBox 后端。

### T1 安全加固第十六批之三（2.4.21 / versionCode 232）

- 2.4.20 的回归修复：`Prefs.migrateLegacyAccessToken()` 中 `sp.edit().remove(KEY_TOKEN)` 改为仅在
  `BiometricGate.saveSecret(...)` 返回 true 时执行。锁屏下被后台拉起时加密失败 → 保留明文键，
  下次启动再迁移，避免「删了明文没存密文」导致口令丢失、强制重登。
- 护栏：`BiometricKeyHardeningTest.legacyPlaintextIsKeptWhenEncryptionFails`（源码断言）。

### T1 安全加固第十八批（2.4.22 / versionCode 233）：密钥按用途拆分 + 弹窗 / 输入 / 备份收尾

- 评审 #6 口径变更（用户裁定「仅保险箱密码加约束、会话 token 不加」）：`BiometricGate` 拆两支密钥——
  `ALIAS_VAULT = "linnas_secure_vault_v2"`（`setUnlockedDeviceRequired(true)`，API 28+，保险箱密码专用）、
  `ALIAS_GENERAL = "linnas_secure_general_v2"`（会话令牌、指纹账号密码，不约束）；`isVaultKey()` 以
  `VaultSession` 的 vault 前缀区分，`targetAlias()` 选别名。迁移来源为 `linnas_bio_key`（v1）与
  `linnas_secure_key_v2`（2.4.20），`migrate()` 在 `isDeviceLocked()` 时直接返回，全部重存成功才删旧别名。
- 残留 AppCompat `AlertDialog` 清零：新增 `ui/compose/ComposeDialogs.kt`（把透明 `ComposeView` 挂到
  `android.R.id.content`）与 `InfoDialog`；`MainActivity.showAboutDialog()`、`PreferencesActivity.confirmRetrust()`
  迁移。核对结论：只有这两处，`WolActivity` / `SessionsActivity` 的 `AlertDialog(` 本就是 Material3 Compose。
- `ScreenScaffold.kt` 删除 View 版 `Sheet` 体系（`SheetScrollView` + `Sheet`，1120 → 733 行），并删
  `FileTabController.kt` 的悬空 `import com.linnaspro.app.Sheet`（删类后编译报 `Unresolved reference 'Sheet'`）。
- 评审 #19：`LoginActivity` 密码框 `importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS`
  （`Build.VERSION_CODES.O` 守卫，否则 lint `NewApi` 报错）、`isSaveEnabled = false`、
  `imeOptions or IME_FLAG_NO_PERSONALIZED_LEARNING`。
- 评审 #23：`PhotoBackup.queryNewMedia()` selection 增加
  `(RELATIVE_PATH IS NULL OR (RELATIVE_PATH NOT LIKE 'Screenshots%' AND RELATIVE_PATH NOT LIKE 'Download%'))`。
- 护栏：新增 `DialogsAndInputGuardTest`（4 例）；`BiometricKeyHardeningTest` 改写为 6 例（两支密钥、迁移守卫、失败保留明文）。
- 验证：106 suite / 669 例 0 失败；lint 0 Error（Warning 80 / Info 3）；43 张快照未变。

### T1 安全加固第十九批（2.4.23 / versionCode 234）：剩余 P2 纵深项

- **#15 跨主机重定向剥凭据**：`HttpCore.kt` 的 `crossHostCredentialStripInterceptor()`（撤销 `X-Token` / `Authorization` /
  `X-Device-Id` / `X-Device-Name`），注册在 `serverTokenInterceptor()` 之前。
- **#16 发现结果「未验证」+ 二次确认**：`ConnectServer.verified`、`ServerConnectState.pendingUnverified`、
  `ServerConnectScreen` 徽标、`ServerConnectActivity` 的 `ConfirmDialog`。
- **#18 分享入口**：删 `text/plain` SEND 过滤器；`ShareReceiverState.textFromOtherApp` + `share_text_external_hint` 提示。
- **#22 设备标识随机化**：`Prefs.deviceId()` 用 `UUID.randomUUID()` 截 16 位并持久化到 `device_id`。
- **#20 / #21**：仅 KDoc 澄清。
- **#17 Photo Picker 已完成（2.4.37 / vc248）**：上传入口改为 `PickMultipleVisualMedia`（FAB 先弹来源：
  「照片和视频」走系统照片选择器、「其他文件」走 SAF），`READ_MEDIA_*` 收编到 `BackupActivity` 只在开启备份 /
  立即备份时申请（34+ 含 `READ_MEDIA_VISUAL_USER_SELECTED`，部分授权也能备份），护栏 `PhotoPickerGuardTest` 4 例。
  仍需真机回归 Android 13/14 权限弹窗（本机无设备）。
- **未做（单排）**：
  - **#16 二维码一次性票据**：需服务端 `POST /api/pair/ticket`（60s 短票据、换真 token、用后即焚），与 TLS/B6 同批。
- 验证：107 suite / 674 例 0 失败；lint 0 Error（78 Warning / 3 Info）；43 张快照未变。

### 第二十批（2.4.24 / versionCode 235，2026-12-08）：播放页双皮肤
- 播放页原先固定纯黑（`PlayerActivity` 不再 setTheme）。现改为：深色主题=纯黑（逐值不变），浅色主题=浅色皮肤。
- 实现：`ui/player/PlayerPalette.kt`（`playerPaletteFor(lin)` 纯函数 + `LocalPlayerPalette`）、`PlayerSheets` 15 色改名 `…Dark`
  并保留同名 `@Composable get()`（60 处调用点零改动）、`PlayerRoot/PlayerOverlay` 渐变取 palette、`PlayerDetailPane` 写死色清零。
- 未跟随主题的部分（有意）：叠在视频画面上的顶部/底部控制条、按钮、进度条、提示气泡——黑画面上的浅色玻璃不可读。
- 护栏：`PlayerPaletteTest`（深色逐值 + 浅色派生）；新增 `PlayerThemeSnapshotTest` 4 张快照（注意必须 `@GraphicsMode(NATIVE)`）。
- **同日 4 路只读审查（files / player / vault / data）给出的 P1 待排**：
  1. `backup/PhotoBackup.kt:504-508` `RELATIVE_PATH` 需 API 29，minSdk 24 上抛异常被 `:520` 的 `catch(_: Exception)` 吞掉 → 相册备份静默「成功」；
  2. `backup/PhotoBackup.kt:428-434` 上传失败仍推进 `lastTs` → 失败照片永久跳过；
  3. `ui/tabs/FileTabController.kt:510-515` 筛选态「全选」选的是未过滤全集 → 批量删除会删看不见的文件；
  4. `ui/tabs/FileTabController.kt:415-430` `loadDir()` 无请求代号校验 → 快速切目录时旧响应覆盖；
  5. `upload/UploadService.kt:361-378` 出队后正在 `slots.acquire()` 时暂停落空并改回 RUNNING；
  6. `ClientUpload.kt:121-126` 续传 `input.skip(sent)` 返回 ≤0 仍继续发 → 分片错位写坏文件；
  7. `PlayerController.kt:1063` 换字幕时 `prepare()` 后再读 `isPlaying`（恒 false）→ 正在播的视频被暂停；
  8. `PlayerController.kt:1744/1729` 睡眠定时 onStop cancel 但 onStart 不 restore → 切后台回来定时永久失效；
  9. `PlayerController.kt:1710/1630` `switchMedia` / `retryPlayback` 不重置 `playbackFallbacks`/`forceTranscode`；
  10. `PlayerController.kt:1473-1475` 注释称 `onUserLeaveHint` 进画中画，实际全仓无该覆写（`setAutoEnterEnabled(false)`）；
  11. `VaultActivity.kt:430/433` 锁定时不取消导入/导出协程、不清 `vault_dl` 临时明文与 `vaultEntries`、后台栈仍带 `vt`；
  12. `ClientVault.kt:37` 吞掉所有异常返回空列表 → 会话失效回退成死代码，用户只看到「保险箱是空的」；
  13. `ShareReceiverActivity.kt:466` 未 `takePersistableUriPermission` 就入队 → 后台 `SecurityException`；
  14. 全仓 `FLAG_SECURE` 0 处、无退后台自动锁定；`OfflineStore.kt:267-270` `clearAll` 只清表不删盘上文件。

### 第二十一批（2.4.25 / versionCode 236，2026-12-08）：四路审查 P1 清零
上批记的 14 条里，10 条 P1 已修（详见 `PLAN.md` 同版本段与 `P1RegressionTest`）：
1. `PhotoBackup.kt` 相册查询按 API 分支（29+ `RELATIVE_PATH` / 24-28 `DATA`）+ 失败上报 `R.string.backup_query_failed`；
2. `PhotoBackup.kt` 失败不推进 `lastTs`（`stalled` 冻结位）；
3. `FileTabController.selectAllFiles()` 只选 `listState.rows`；
4. `FileTabController.loadDir()` 加 `dirGen` 代号；
5. `UploadService` 拿到并发槽后复核 `ST_PAUSED/ST_CANCELLED`；
6. `ClientUpload` 续传 `skip` 落空退化为 `read` 丢弃；
7. `PlayerController.applySubtitle()` 保留 `wasPlaying`；
8. `PlayerSleepTimer.resumeTicking()` + `onStart` 重挂；
9. `VaultActivity.lockNow()` 取消在飞任务 + 清 `vault_dl` + 清 `vaultEntries`；
10. `ClientVault.vaultList()` 不再吞异常。

**仍未做（P2）**：`ShareReceiverActivity` 未 `takePersistableUriPermission`（后台必 `SecurityException`）、
`OfflineStore.clearAll()` 只清表不删盘上文件、全仓 `FLAG_SECURE` 0 处与退后台自动锁定、播放器无音轨选择、
字幕开关不持久化、`onUserLeaveHint` 画中画未实现、`OfflineDownloader` 重启后不自动续传、
`TransferService` 进度 `total` 先算后归零、`MediaTabController` 翻页失败无法重试。

### 第二十二批（2.4.26 / versionCode 237，2026-12-08）：P2 清单清零
- 分享 URI 持久化授权（`ShareReceiverActivity`）、`OfflineStore.clearAll()` 删盘上文件、
  `TransferService` 非 206 先归零再算总长、`OfflineDownloader` 重启改回 `QUEUED` 自动续传、
  `MediaTabController` 翻页失败 5s 退避可重试、字幕选择跨集记忆（`player_subtitle`）、
  新增音轨切换（`PlayerMoreAction.AUDIO` + `ic_player_audio` + `TrackSelectionOverride`）、
  按 Home 进画中画（`PlayerActivity.onUserLeaveHint`）、`FLAG_SECURE`（保险箱/图片/分享）+ 保险箱退后台自锁。
- 护栏：`P2RegressionTest`（9 例）。
- 仍未做：`#16` 二维码一次性票据（需服务端 `POST /api/pair/ticket`）、
  per-use CryptoObject（需真机），以及 TLS / 服务端侧纵深项。
- 已完成：`#17` Photo Picker（2.4.37 / vc248，见上）。

### 第三十九批（2.4.37 / versionCode 248，2026-12-09）：上传改走系统照片选择器（#17）
- `MainActivity`：新增 `pickVisual`（`ActivityResultContracts.PickMultipleVisualMedia(MAX_VISUAL_PICK = 100)`，
  `PickVisualMediaRequest(ImageAndVideo)`），FAB 改 `fileTab.showUploadChooser(onPhotos, onFiles)`；
  `FileTabController.showUploadChooser` 复用既有 `showActionSheet`（Compose 动作面板，不走 AppCompat AlertDialog）。
- `BackupActivity.ensureMediaPermission`：`RequestPermission` → `RequestMultiplePermissions`；33+ 申请
  `READ_MEDIA_IMAGES/VIDEO`，34+ 追加 `READ_MEDIA_VISUAL_USER_SELECTED`，`none granted` 才弹框。
- 清单新增 `READ_MEDIA_VISUAL_USER_SELECTED`；`READ_EXTERNAL_STORAGE` 保持 `maxSdkVersion=32`。
- 护栏：新增 `PhotoPickerGuardTest` 4 例；全套单测 743 例 0 失败。

### 第二十三批（2.4.27 / versionCode 238，2026-12-08）：保险箱自锁按用户反馈撤销
- 2.4.26 的「退后台自动锁定」与用户预期冲突（用户要求解锁一次、退出软件/登出/升级才再验证），
  撤掉 `VaultActivity.onStop()` 自锁与 `suppressAutoLock`；`FLAG_SECURE` 保留。
- `P2RegressionTest` 相应改为「不得退后台自锁」+「手动锁/登出/升级仍会锁」双向护栏。

## 2026-12-09（Android 2.4.38 / vc249）本轮收口

- **评审安全 #16（下载直链）已完成**：服务端 `server/dlticket.go` 新增 60 秒一次性票据（签发顺手清过期、兑换即删除），
  `POST /api/downloads/ticket` 校验虚拟路径/保险箱/排除/回收站后签发，`GET /api/dl/{ticket}` 免 token、兑换后**再校验一次**、
  支持 Range；Android `ClientFiles.downloadTicketUrl()` 接入「复制直链」（`FileDetailActivity`、`FavColActivity`，失败退回 `rawUrl`）。
  6 例 Go 单测 + 4 例 Android 护栏。**注意：这是「下载直链」票据，第 690/740 行提到的「配对二维码一次性票据」是另一条接口，仍未做。**
- **字幕背景**：`PlayerSettingsStore` 新增 `player_subtitle_bg`（无底/半透明/实底），`applySubtitleStyle()` 同时生效字号与 `CaptionStyleCompat`。
- **Toast / 空态**：现状复核为「已收口」——业务代码无 `Toast.makeText`（仅 `Snack.kt` 兜底），空态插画只有 `ui/common/EmptyState.kt` 一处实现，
  本轮用 `FeedbackAndTicketGuardTest` 把两条都钉死。

## 已处理（2026-12-09，Android 2.4.40 / vc251：质量基线三件 + 服务端分享票据）

| 项 | 结果 | 证据 |
|---|---|---|
| A3 lint 真门禁 | ✅ 已固化 | `app/src/test/java/com/linnaspro/app/architecture/LintGateTest.kt`（3 例）：lint 块必须 `abortOnError = true` + 引用基线、`.github/workflows/android-ci.yml` 必须调用 `:app:lintDebug`、`lint-baseline.xml` 问题数 ≤ 487 |
| B3 rememberSaveable 铺开 | ✅ 3 → 7 处 | 播放器轨道/字幕搜索框 ×2、`VaultScreen` 顶部菜单、`DirBrowserSheet` 路径、`FsDirPickerSheet` 路径/名称；`RememberSaveableGuardTest`（2 例，棘轮 ≥7） |
| B4 ThemeColors 兜底灰 | ✅ 收口 | `app/src/main/java/com/linnaspro/app/ThemeColors.kt` 不再写死 `0xFF88919F`，改取 `?android:attr/textColorSecondary`；`ThemeFallbackGuardTest`（2 例） |
| C3 分享链接一次性票据 | ✅ 服务端完成（随下次发版） | `server/share_ticket.go` + `server/share_ticket_test.go`（11 例）；`GET /api/share/{id}/ticket` 签发 60 秒票据、`GET /api/sl/{ticket}` 兑换即焚并扣次数、支持 Range；`raw?dl=1` 一律 403 |
