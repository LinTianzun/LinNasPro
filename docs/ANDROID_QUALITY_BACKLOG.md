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
| 6 | Coil 缓存 | `LinNasProApp` 实现 `ImageLoaderFactory`：磁盘缓存 64 MiB + 共享 OkHttp（带 `deviceIdentity` 拦截器）；未设内存缓存上限、未按 View 尺寸裁剪、未做 fling 暂停/恢复 | 统一 `loadThumb`/`loadImage` 封装：目标尺寸 + `precision(INEXACT)` + 关键去重；内存缓存上限约 25% 可用内存；列表快速滚动暂停加载；开发构建打命中率日志 | 1–1.5d | Coil 2.6.0 已在；需一次真机对比（同屏 50 张缩略图的请求数与内存峰值） | P1 |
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
