# 全项目核对报告（Web / 服务端 / Android）

> 日期：2026-12-24 · 范围：`LinNasPro` 主仓（服务端 Go、Web Vue 3、Android Kotlin/Compose）
> 方式：全仓静态核对 + 三端全量单测 / 构建 / Lint + 文档与阅读模块逐行复查。未进行真机手工回归，结论基于代码与自动化验证。

## 1. 验证基线

| 端 | 规模 | 核对结果 |
|---|---|---|
| 服务端 Go | 172 个业务 `.go`、223 个 `_test.go` | `go vet ./...` 通过；`go test -count=1 ./...` 全通过 |
| Web Vue 3 | 136 个 `.vue`、134 个测试文件 | `npm run test` 1030 passed（0 failed）；`npm run build` / `build:embed` 通过；ESLint 0 errors / 5 warnings |
| Android | 347 个主源码 `.kt`、220 个测试 `.kt` | 文档/小说测试及全量单测（含 I18n / ColorToken / Typography / LazyCompose / Sheet / TouchTarget 等守卫）通过；release 构建通过 |

版本：服务端 2.0.61（仅重新嵌入 Web UI）、Web 2.5.120、Android 2.4.142（vc353）。

## 2. 本轮修复的问题

### Web 文档阅读器
1. **书单详情移出错书（严重）**：侧边书单详情里每行的「移出」按钮只传了书单 `id`，`removeFromList` 内部使用当前打开文档的 `row.path`，导致点 A 书的 × 实际移出的是当前正在读的文档。已改为 `removeFromList(listId, path)`，详情行传入 `s.path`，管理弹窗仍默认当前文档。
2. **续读位置不是最新**：`savedPageFor` 原为 `进度 || 书签 || 书单`，与注释「取较新的」不符，新书签会被旧进度覆盖。新增纯函数 `pickLatestSavedPage()` 按 `at` 时间戳选最新有效页码（旧数据无时间戳时保持原优先级），并补单测。
3. **快速切文档丢进度**：阅读位置用 400ms 防抖落盘，切到另一篇文档时旧文档的待写进度可能来不及保存。已改为切换前清理定时器并立即按旧路径落盘进度、书签与书单同步。

### Android 小说阅读空间
1. **书签删除后被旧数据“复活”**：旧版单书签迁移成新书签后未清理旧存储；删空新书签后再次进入阅读器会把旧书签重新迁回来。迁移完成即清理旧记录，删除单条书签 / 从书架移除本书全部书签时同步清理旧记录。
2. **重置进度无效**：`NovelLogic.books` 取 `max(meta.at, legacy.at)`，重置时 `meta.at = 0` 但旧 progress 时间戳仍保留，书会被顶回「继续阅读」。改为存在新 `meta` 时完全以 `meta` 为准，仅无 `meta` 的旧书回退 legacy。
3. **「最近加入」排序漂移**：`addedAt` 取 `max(modTime, meta.at)`，阅读一次就会把书顶到「最近加入」最前。改为按文档入库时间 `modTime`。
4. **书单「读全部」受搜索 / 全局筛选影响**：改用书单完整藏书 `listBooks` 选择续读目标；进入书单详情时清空书架旧搜索词，避免带着旧关键词看到“空书单”。
5. **加载失败暴露原始异常**：阅读器加载文档异常改用 `ErrorText.reason(ctx, e)` 统一友好文案。
6. **未闭环入口**：顶部胶囊原为「在其他设备上续读」，点击只弹“暂未接入”；改为真实状态「阅读进度已保存在本机」且不可误点；操作抽屉的跨设备同步按钮改为说明文案。
7. **构建警告**：`MediaTabController` 使用已弃用的 `androidx.compose.ui.platform.LocalLifecycleOwner`，已改为 `androidx.lifecycle.compose.LocalLifecycleOwner` 并补充 `lifecycle-runtime-compose:2.8.4`。

### 测试
- Web `docBookLists.test.ts` 新增 `pickLatestSavedPage` 用例（总 1030 通过）。
- Android `NovelLogicTest` 新增 `resetProgressIgnoresLegacyTimestampAndAddedSortUsesModTime`。

## 3. 功能闭环核对结论

核心链路均已入口 → 接口 → 状态持久化 → 失败提示闭环：
- **服务端**：认证 / 远程访问、文件与存储、媒体（视频 / 图片 / 音频 / 文档）、保险箱（含异步导出、转码缓存）、分享（品牌 / 封面 / 统计）、收藏 / 合集 / 回收站、搜索、设备 / 操作日志 / 告警、设置等路由与测试完整；TXT 小说卷章解析（2.0.60）已覆盖《帝尊》与多来源样本。
- **Web**：各管理页面路由、空态 / 错误态 / 确认弹窗、文档阅读（目录、滚动 / 分页、双页、书单、书签、搜索）、视频播放器、收藏 / 合集 / 分享 / 回收站 / 保险箱 / 收集箱 / 设置均可用；本轮修掉文档书单与续读问题。
- **Android**：媒体库 / 播放器、文档阅读（2.4.140–141 小说阅读空间：书架、书单、三模式阅读、四主题、听书、六类抽屉）、文件浏览 / 搜索、收藏 / 合集、分享、回收站、保险箱、任务 / 收集箱、设备 / 日志 / 告警、个人中心 / 设置均已对齐 Web 核心能力。

## 4. 仍可继续改善（按优先级）

### P1（产品闭环，工作量中等）
1. **跨设备阅读进度同步**：服务端目前没有用户级阅读进度接口，Web `localStorage` 与 Android `SharedPreferences` 各存各的。建议新增 `GET/PUT /api/doc/progress`（按用户 + `vpath` 存储 `chapter/para/page/pct/mode/at`，last-write-wins），双端打开阅读器时合并、退后台 / 定时回写；完成后可恢复真正的「续读胶囊」。当前 UI 已如实标注本机保存，不再误导。
2. **Web 对齐 Android 小说阅读空间**：Web 已有「小说模式 + 单文档书签 + 书单」，但缺少 Android 的独立书架页、多书签（按页 / 段）、听书与自动滚动；同时 Android 有独立书架入口而 Web 只有阅读器内书单。建议复用 `docBookLists.ts` 在 Web 媒体文档页加「小说阅读空间」入口，并把 Web `bookmarks` 从“每文档一条”升级为多条（id + page/pct + 摘要），以支持多书签列表与跳转。

### P2（体验 / 性能）— 2.4.144 已完成
3. ~~**Android 阅读器细节**~~ ✅：横排分页已接入双页布局；听书接入 `onRangeStart` 按实际字符位置精确跳转（暂停续播 + ±15 秒跨段跨章）；分页长按按落点段落加书签；滚动模式章首新增「上一章」。
4. ~~**大书分页性能**~~ ✅：Android 新增 `DocPageCache`（LRU 2 本）缓存章节 / 分页 / 页起始段落，键含 vpath、大小、修改时间、正文字数、章节数；Web 在 2.5.123 新增 `docPaging.ts` 纯函数与 `docPaging.worker.ts`，分章 / 分页 / 段落预计算移入 Web Worker（切文档 / 卸载终止旧任务，不支持或失败回退主线程同步分页，云端续读在分页就绪后恢复），补 `docPaging.test.ts` 6 例单测。
5. ~~**Android 媒体页小说入口计数**~~ ✅：`allDocs()` 分页拉取全部文档（上限 5000），入口藏书数与书架列表不再受预加载条数 / 单页 500 限制。

### P2.5（主题一致性）— 2.4.145 已完成
- **Android 小说入口 / 书架主题联动** ✅：`novelColors()` 改由 `LocalLinNasColors` 派生，媒体文档页小说入口卡、书架页、书单与底部抽屉全部跟随 `ThemeStore` 十套深浅主题（背景 / 卡片 / 选中态 / 主色按钮 / 文字 / 描边）；书籍封面插画渐变保持固定，打开书籍后的阅读界面与阅读器抽屉继续用纸白 / 羊皮 / 护眼 / 夜间四套阅读主题。

### P3（工程 / 质量）
6. **截图基线**：✅ Windows 平台 Roborazzi 基线已重录 43 张（`app/src/test/snapshots`）并通过 `:app:verifyRoborazziDebug`；⚠️ Linux 基线（`snapshots-linux`）需在 Linux / CI 环境重录（Windows 本机无法生成 Linux 字体栅格基线）。
7. ~~**Web Lint 警告**~~ ✅（2.5.122）：`StorageView.vue` console 改 warn、`useSpaceMentions.test.ts` 去除 `any`，lint 0 警告。
8. ~~**提交与版本管理**~~ ✅（2.0.64 / 2.5.123 / 2.4.145）：长期未提交改动已按版本归档 commit 并打 tag；后续版本保持「验证 → 文档 → 发版 → commit / tag」节奏。
9. ~~**书签与书单跨设备同步**~~ ✅（2.0.65 / 2.5.124 / 2.4.146）：服务端新增账号级 `GET/POST /api/doc/saved`（书签条目 `at` / 书单整单 `updatedAt` LWW + 删除墓碑 + 延迟落盘）；Web `docSavedSync` 与 Android `NovelSavedSync` 打开时合并、修改防抖回推、离线静默降级，跨端书签按 `pct` 定位；修复 Web 删空书签/书单后旧键复活与端上旧数据复活问题。
10. ~~**Web e2e 门禁**~~ ✅（2.5.124）：`doc-saved-sync.spec.ts` 覆盖远端拉取 / 本机推送 / 书架同步；CI `web-build` 执行 Playwright（本地 Windows 用 Edge，CI 用 Chromium）；全量 Playwright 通过。顺带修复 e2e 暴露的真实问题：目录 / 合集 / 文档 GET 绕过 1.2 秒短期缓存、复制前强制刷新目标库容量、切类型播放保留历史条目避免 `popstate` 误关播放器。
11. **Linux 截图基线**：⚠️ `snapshots-linux` 仍需在 Linux / CI 环境重录（Windows 无法生成 Linux 字体栅格基线）。
## 5. P1 / P2 续作（2026-12-24，服务端 2.0.66 / Web 2.5.125 / Android 2.4.147 vc358）

### 5.1 十套主题对比度审计（P1）✅
- **问题**：浅色主题主色在部分底色上对比度不足 4.5:1 —— blush `#C25E75` 对白底约 4.08:1；mono `#2E7D6B`、lilac `#6C5CE7` 在 `surfaceHigh` / `ink` / 强调浅底上也不足。另有 `gen-tokens.mjs` 不识别手工追加在 `colors.xml` 末尾的 64 个 `novel_*` 颜色和 `tokens.css` 移动端命中区 `@media` 块（直接运行生成器会被清掉）。
- **修复**：在唯一来源 `design/tokens.json` 保持色相略压暗三套主色：mono `#286C5C`、lilac `#6050E2`、blush `#A93D55`（light / warm 不变），重新生成 `colors.xml` / `LinNasComposeTheme.kt` / `tokens.css`，同步 Web `ui.ts`、`TopBar.vue` 与服务端 `share_page.go` 内联主题色；64 个 `novel_*` 颜色迁入 `androidComponentColors` 由生成器产出；`gen-tokens.mjs` 保留移动端命中区 `@media` 块。
- **组件**：`NovelComponents.kt` 抽出 `novelColorsFor()` 与 `NovelDrawerPanel()`，`NovelEntryCard` TXT 徽章改实色 `accentSoft` + 30% accent 描边；`PlayerSheetRows.kt` `MoreStateCard` 选中副文案由 `primary` 改 `TextBody`。
- **守卫与基线**：`ContrastTest` 新增五套浅色主题小说组件与播放器配对 ≥4.5（图标 ≥3.0）守卫；`LinNasComposeThemeTest` 更新三套主色期望；新增 `NovelThemeSnapshotTest`（5 主题 × 入口卡 / 书架 / 抽屉）与播放器浅色主题快照 8 张，共 23 张新基线，Windows 全量 71 张通过 `:app:verifyRoborazziDebug`；`snapshots-linux` 同名占位已同步（需 Linux / CI 重录实际基线）。

### 5.2 Web 阅读器对齐 Android 能力（P2）✅
- 新增 `web/src/features/media/docReadAssist.ts`：`buildSpeechSegments`（三模式朗读队列，小说模式先读章节标题再逐段）、`chunkSpeechText`（按标点切句 ≤180 字）、`DocSpeechPlayer`（顺序播报 / 暂停继续 / 停止 / 跳段 / 变速变声重播当前段 / 取消类错误静默跳过）、`createBrowserSpeechEngine`（`speechSynthesis` 适配，代次号拦截迟到回调）、`listSpeechVoices`、`nextAutoScrollTop` 与偏好归一化；配 `docReadAssist.test.ts` 14 例。
- `DocReader.vue` 工具栏新增「听书 / 自动滚动」：听书浮条（状态 / 当前章节与段号 / 暂停继续 / 语速 0.8–1.5× / 中文音色 / 重读 / 关闭），当前段在竖屏、小说、分页模式同步高亮，自动展开未挂载页 / 章并居中滚动；自动滚动按 24 / 36 / 54 / 78 px/s 推进，手动滚轮、触摸、翻页键立即暂停，切模式 / 切文档 / 卸载自动停止，偏好走 `safeStorage`。
- e2e：`doc-reader.spec.ts` 新增 mock `speechSynthesis` 的听书 + 自动滚动用例（高亮 / 暂停 / 继续 / 变速 / 关闭、自动滚动速度切换 / 推进 / 手动暂停）。

### 5.3 超大文档分页优化（P2）✅
- `docPaging.ts`：Worker 只计算 `DocPagedIndex`（`refs` 页引用 + `chapterParas`），不再返回每页正文与段落副本；主线程 `materializeDocPages` 生成页壳，`text` / `paras` 为惰性 getter，首次访问才从章节段落切片生成并缓存；超长段硬切用 `slice` 引用描述。千万字级文本跨线程克隆与常驻内存约省掉两份正文。
- 真实页数上限：动态页长 1200–12000 字（`MIN_CHARS_PER_PAGE` / `HARD_MAX_CHARS_PER_PAGE`）、目标约 1200 页（`TARGET_PAGES`）、硬上限 2000 页（`MAX_PAGES`），超出后停止分页并标记 `truncated`，阅读器顶部显示明确提示（不静默截断）。
- 大书首屏：滚动模式页数 > 80 时初始只挂 4 页；`docPaging.test.ts` 补页数上限 / 截断标记 / 惰性物化 / 段落共享用例。

### 5.4 Android 平板与折叠屏适配（P2）✅
- `NovelLogic.shelfColumns(widthDp)`：书架网格按宽度 3 / 4 / 5 / 6 列（720 / 900 / 1200dp 分档）；`NovelShelfScreen` 使用 `LocalConfiguration.screenWidthDp` 自适应列数。
- `NovelLogic.autoDoublePage(isTablet, landscape, preferDouble)`：平板 / 折叠屏展开态（`smallestScreenWidthDp ≥ 600`）横屏时横排模式自动双页，手机保持用户设置；`NovelReaderScreen` 接入。
- 宽屏限宽居中：单页正文（横排单页与竖排）最大 720dp，顶栏 / 悬浮进度条 / 底部 dock 限宽 720dp，`NovelDrawer` 底部抽屉面板最大 640dp；`NovelLogicTest` 补列数与自动双页用例。

### 5.5 导入格式扩展评估（P2）✅（仅评估，不改协议）
- 详见 `docs/DOC_FORMATS_EVALUATION_2026-12-24.md`：EPUB 当前只抽纯文本、内嵌图片被丢弃，图片展示需扩展章节 / 分页块模型并加分阶段方案；MOBI / AZW3 解析复杂度高且 DRM 不可绕过，建议不自研、保持明确提示并引导转 EPUB / TXT；书单 / 书签数据已在 `/api/doc/saved` 就绪，**优先做 JSON 导出 / 导入合并与 Markdown 导出**（无需服务端改动），个人笔记字段随后单独排期。
## 6. 视频播放手感 + 小说阅读体验增强（2026-12-24，服务端 2.0.67 / Web 2.5.126 / Android 2.4.148 vc359）

### 6.1 Web 视频播放界面
- 舞台长按 380ms 进入 2× 临时倍速，松手恢复用户倍速，并在捕获阶段吞掉松手后的误触 click（避免误暂停/误全屏）；仅播放中生效，排除 hover 控件 / 画中画条 / 错误层与其他按钮（保留大播放按钮可长按）。
- 快捷键新增 `J/L` 前后 10 秒、`<` / `,` 减速、`>` / `.` 加速；倍速标签在临时加速时高亮显示「2× 快进中」。
- 长按与整套视频键盘快捷键抽到 `useMediaVideoBoost.ts`，`MediaView.vue` 行数 1495（≤1525 守卫）；新增真实 `e2e/fixtures/tiny.webm` 测试夹具与 Playwright 门禁。

### 6.2 Web 阅读器
- 目录抽屉新增搜索（按章名/卷名过滤、保留卷分组与「匹配 N 章」计数、空态）和正序/倒序切换（倒序时卷分组与组内章节一起反转、卷标题仍在组首），纯逻辑在 `docToc.ts`（9 例单测）。
- 外观新增段距与版心宽度，6 项偏好统一持久化到 `linnas.doc.appearance.v1`（`docAppearance.ts` 归一化，`DocReader.vue` watch 写回）。
- 听书浮条新增上一段/下一段（`DocSpeechPlayer.jumpTo`）与 15/30/60 分钟定时关闭（到点自动停止并提示，手动停止清理定时）。

### 6.3 Android 小说目录 / 外观 / 听书
- 目录：`NovelLogic.tocRows(chapters, query, desc)` 支持章名/卷名不区分大小写过滤（卷名命中保留该卷全部章节）与倒序；`NovelTocSheet` 新增搜索框（清空按钮）、总章数/匹配章数与正序/倒序切换胶囊，输入或切换排序后回到列表顶部；`NovelLogicTest` 补搜索/倒序/叠加用例。
- 外观四子面板：字体（字号四档快捷 + 字距三档）、段落（行距三档快捷 + 首行缩进 + 两端对齐）、屏幕（页边距三档快捷 + 阅读时屏幕常亮，退出恢复系统策略）、主题（双行预览卡 + 恢复默认外观）；新增 `letterSpacing` / `firstLineIndent` / `justifyText` / `keepScreenOn` 偏好并接入 `bodyStyle` 与 `NovelStore` 读写、中英文案。
- 听书：语速快捷档（0.75×–2.0×）、定时关闭 15/30/60 分钟 + mm:ss 倒计时（到点自动停止，手动停止/播完清理）、朗读自动跟随（跨段/跨章通过 `goToPosition` 翻到当前段落，可通过 `audioAutoFollow` 关闭）。

## 7. 全项目核对（2026-12-24，服务端 2.0.68 / Web 2.5.127 / Android 2.4.149 vc360）

### 7.1 核对范围与基线
- 按功能闭环 / bug / 操作手感 / 性能重新核对三端，并实跑：Go `go vet ./...` + `go test -count=1 ./...`（全绿）；Web ESLint、Vitest 138 文件 1075 项、全量 Playwright 320 项；Android `:app:testDebugUnitTest --rerun`、`:app:lintDebug`、release 构建。上一轮只跑了 32 项相关 Playwright，本轮补齐全量。
- 静态核对：三端占位文案 / TODO / 不可达入口（Android 「我的」全部可见行与安全中心行均有路由）；服务端路由表 288 条 / 客户端 API 抽查；依赖与版本守卫通过。

### 7.2 本轮修复
- **Web 小说阅读空间漏书 + 跨设备进度不生效（P1 闭环）**：`DocShelfModal` 原先直接使用媒体库当前类型的 `hits`（第一页 100 条），且只读本机 `linnas.doc.progress.v1`，不拉 `/api/doc/progress`；藏书多时书单 / 在读 / 继续阅读漏书，Android 端读过的书在 Web 书架上没有进度。现改为打开时 `mediaList('doc')` 每页 500 拉全量（上限 5000，与 Android `allDocs()` 一致）+ `docProgressList()` 合并（同一 LWW 规则：只接受 `at` 更新记录、保留 200 条，落回本机缓存），三个请求并行 `allSettled`，离线 / 失败静默回退本机与已加载行；`DocShelfModal` 增加「同步中…」状态。e2e 新增 101 本分页 + 云端进度用例。
- **Android lint 门禁失败（工程质量 / CI 会红）**：`:app:lintDebug` 实测 7 Error / 303 warnings —— `DocReaderActivity.dispatchKeyEvent` / `super.dispatchKeyEvent`（RestrictedApi ×3）、`LiveVideoFilters` 的 `disableLocalFiltersForRecovery` / `applyLiveVideoEffects`（UnsafeOptInUsageError ×2）、`values-en/strings.xml` 的 `novel_zone_tap_desc` 含未转义 `28%`（StringFormatInvalid ×2）。修复：`@SuppressLint("RestrictedApi")` 保留窗口级音量键翻页；两函数补 `@OptIn(UnstableApi::class)`；`novel_zone_tap_desc` 与同样含 `30%` 的 `settings_throttle_playback_hint` 中英文都加 `formatted="false"`。复跑 0 errors / 300 warnings。
- **Android 文件大小本地化不一致**：`SpaceFilesModel.formatFileSize` 用默认 Locale 的 `String.format("%.1f")`，部分系统语言会输出逗号小数，与 Web `toFixed(1)` 及既有单测期望不一致；改 `Locale.US`。
- **Web 全量 e2e 偶发假红**：首轮全量 319 项中 `doc-reader.spec.ts` 听书用例失败（单跑 11.7s 通过），mock 朗读 `onend` 仅等 120ms，并行负载高时会在暂停 / 变速 / 跳段断言之间提前自动跳段；等待改为 800ms 后重跑全量通过。

### 7.3 功能闭环核对结论（本轮）
- **服务端**：认证 / 文件与存储 / 媒体（视频 / 图片 / 音频 / 文档）/ 保险箱 / 分享 / 收藏合集回收站 / 搜索 / 设备日志告警 / 设置 / 对话空间 / 外置工具 / 画质档位等路由完整，Go 全量测试通过；本轮未改业务代码（仅版本号随内嵌 UI 递增）。
- **Web**：19 个路由页面 + 小说阅读空间（书架 / 书单 / 书签 / 听书 / 自动滚动 / 目录搜索倒序 / 外观扩展）均闭环；全量 Playwright 320 项通过。
- **Android**：「我的」/ 安全中心 / 设置分区 / 媒体文档小说入口与书架均有真实路由，无置灰占位（`me_soon` 仅作兜底）；全量单测与 lintDebug 通过；播放界面本轮未改动。
- **仍可继续改善（非阻塞）**：① `snapshots-linux` 仍需在 Linux / CI 重录（Windows 无法生成）；② lint 仍有 300 条 warning（主要为 `UnusedResources` 142 / `PluralsCandidate` 97，可分批清理并把基线只减不增地下调）；③ Web 小说阅读空间目前是模态书架，尚未像 Android 那样在媒体页做独立整页 + 书单管理，可在下一轮产品迭代评估；④ EPUB 内嵌图 / 书单导出按 `docs/DOC_FORMATS_EVALUATION_2026-12-24.md` 排期。