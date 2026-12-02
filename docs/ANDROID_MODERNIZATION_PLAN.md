# Android 端渐进式现代化规划

> 制定日期：2026-11-28 ｜ 基线：Android 1.8.16（versionCode 25，包名 `com.linnaspro.app`）；**2026-11-30 复核：当前 1.8.36（versionCode 45）**
> 本文是 Android 端后续重构的**独立规划文档**。原方案见 `.zcode/plans/plan-sess_bbbc4882-…md` 的 Track 2（已部分完成）；本文按**当前代码实际状态**重排剩余工作。当前状态见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)，整体优化地图见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)。

## 0. 一句话结论

三阶段原计划只走完一半：**纯逻辑状态机已抽出（Phase A 的 A1~A2d）、Compose 地基与六主题映射已落地（Phase B1）、Tab 状态与 ViewModel 已接入（A3a）**，并已按 Tab 拆出媒体 / 传输 / 设置 / 文件四个控制器（A3b 完成）。**2026-12-01 复核：1.8.31–1.8.47 交付正文搜索、合集、对话空间、保险箱批量等产品功能，本次完成 A3c（ViewBinding + 轮询收敛，`MainActivity` 1781 → 625 行）、B2（SessionsActivity Compose 试点）、C2（Room 化收藏/播放进度/离线/传输四类集合存储）、C3（Hilt 注入仓库层/ViewModel）与 C1a（`PlayerActivity` 播放逻辑抽成 `PlayerController`，2131 → 135 行薄壳），A3、B、C 全部收官**——C1 的 Compose 化已启动：阶段0（Compose 宿主 + `AndroidView`）与阶段1（顶栏换 `PlayerTopBar`）已落地，阶段2–5 逐块替换、每阶段出 APK 真机回归。

## 1. 现状盘点（对照原计划）

| 原计划项 | 状态 | 证据 |
|---|---|---|
| A1 依赖 + 仓库层 + 连接状态机 | ✅ 完成 | `data/NasRepository.kt`、`domain/ConnectionStateMachine.kt` |
| A2a 传输行装配 / A2b 媒体文件夹 / A2c 文件路径 / A2d 设置页 | ✅ 完成 | `transfer/UploadRows.kt`、`domain/{MediaFolderState,BrowsePathState,SettingsState}.kt`，共 4 个纯状态类 |
| **A3 按 4 Tab 拆 MainActivity（TabController + ViewModel/StateFlow）** | ✅ 完成（A3a ✅ / A3b ✅ / A3c ✅） | A3a：`domain/TabState.kt` + `ui/MainViewModel.kt` + `TabStateTest`（10 例）；A3b：`ui/tabs/{TabHost,MediaTabController,TransferTabController,SettingsTabController,FileTabController}.kt` 共 ~2900 行搬出；A3c：ViewBinding + 轮询收敛，`MainActivity.kt` **671 → 625 行** |
| B1 Compose BOM + 六主题映射 + 试点 | ✅ 完成 | `compose/LinNasComposeTheme.kt`（显式表）、`LinNasTheme.kt`（运行时解析 XML 属性）、`WolActivity`（B1）+ `SessionsActivity`（B2）两个 Compose 页 |
| **B2 SessionsActivity 试点 / B3 新页面一律 Compose** | ✅ 完成（B2 ✅ / B3 规则已定） | `WolActivity`（B1）+ `SessionsActivity`（B2）两个 Compose 试点；B3 规则见下文 |
| C1 Player Compose 化 / C2 Room / C3 Hilt | ✅ 完成（C1a ✅ / C2 ✅ / C3 ✅） | C1a：`PlayerActivity` 播放逻辑抽成 `PlayerController`（经 `PlayerHost` 契约），`PlayerActivity.kt` **2131 → 135 行**薄壳，绑定现有 `activity_player.xml`，Compose 化留待日后；C2：Room 2.6.1 + KSP，`data/AppDatabase.kt`（6 实体/6 DAO，`linnas_room.db`），收藏/播放进度/离线缓存/传输任务四类集合存储从 SharedPreferences 迁入；C3：Hilt 2.52（`@HiltAndroidApp` / `@AndroidEntryPoint` / `@HiltViewModel` / `@ActivityRetainedScoped`），仓库层 + 两个 Compose 页注入 |

代码规模（Kotlin 源文件，按行数）：

```
 625  MainActivity.kt        2114  PlayerController.kt
1249  FileTabController.kt   1482  LinNasClient.kt
1202  VaultActivity.kt        998  ScreenScaffold.kt
 632  SpaceActivity.kt        611  ImageActivity.kt
 607  OfflineDownloader.kt    135  PlayerActivity.kt（薄壳）
```
（2026-12-01 实测；共 68 个 Kotlin 源文件。上次盘点为 671 / 1966 / 1482 / 1202 / 998 / 632 / 611 / 607；本次 `PlayerActivity` 2131 → 135 行、新增 `PlayerController` 2114 + `PlayerHost` 49。）

本地存储调用点：`MainActivity` 24 处、`LoginActivity` 24 处、`PlayerController` 18 处、`Models` 14 处——Room 化的主要工作面。

## 2. 三波路线图

```
波次 1 · 走完 Phase A          波次 2 · Phase B 剩余         波次 3 · Phase C（可选）
拆 MainActivity（2537→625 行）     SessionsActivity 试点         Player Compose / Room / Hilt
  A3a ViewModel + Tab 状态 ✅     B2 列表+吊销对话框重写         C1a PlayerController 抽取 ✅
  A3b 4 个 TabController(4/4)    B3 新页面一律 Compose          C2 20+ 处 SharedPreferences → Room
  A3c 视图绑定与轮询收敛         沉淀 Compose 组件库             C3 Hilt 注入仓库层 ✅
  目标 < 800 行 ✅              旧页面只修不改、不回退           按需，不必一次做完
  B2 SessionsActivity 试点 ✅     C2 Room 化四类集合存储 ✅     C1 Compose 化留待日后
```

### 波次 1：走完 Phase A —— 拆 MainActivity（最高优先，风险最高）

 MainActivity 是 4 Tab 共用的巨型 Activity，所有状态（当前 tab、连接、列表筛选、下载）都靠散字段 + `findViewById` 直接读写。已抽出的 5 个纯状态类为此提供了良好基础。

- **A3a 引入 `MainViewModel` + Tab 状态** —— ✅ 已完成（2026-11-28）
  - 新增 `domain/TabState.kt`：`Tab` 枚举（`inOrder` 固定顺序、`fromId` 按 R.id 反查）+ `TabViewState`（4 个 page 可见性、FAB 可见性、是否轮询）+ `TabState`（`select`/`restore`）。
  - 新增 `ui/MainViewModel.kt`：工程内首个 `ViewModel` + `StateFlow`，包装 `TabState`；`currentTab` 以只读属性对外。
  - `MainActivity`：`mainVm by viewModels()`；`currentTab` 由散字段改为**只读属性**（`Tab` → `R.id.tab_*` 映射）；`setupBottomNav` 改走 `mainVm.select(tab, canWrite())`，用 `TabViewState` 统一写 4 个 page 与 FAB 的 visibility；`UiPrefs.lastTab` 持久化行为不变。
  - 单测：`TabStateTest`（10 例）覆盖顺序、反查、FAB、轮询、单一 page 可见、select/restore。全工程 JVM 单测 **103 例全绿**。
  - 顺带修复：`buildFeatures` 补 `buildConfig = true`（`LinNasClient` 的 UA 拦截器需要 `BuildConfig.VERSION_NAME`）。
- **A3b 4 个 TabController** —— ✅ 完成（媒体 / 传输 / 设置 / 文件）
  - 新增 `ui/tabs/TabHost.kt`：控制器与宿主之间的契约，只暴露**跨 Tab 复用**的能力（`context` / `client` / `launch` / `toast` / `dp` / `canWrite` / `selectTab` / `showDownloadDirDialog` / `openOfflineGallery` / `playlistFor` / `findSubtitle` / `startPlayer`，以及为拆文件 / 设置 Tab 扩充的 `libs` / `disks` / `serverVersion` / `currentPath` / `currentLibReadOnly` / `showDirPicker` / `vaultMove` / `startDownload` / `toggleOffline` / `enqueueUpload` / `refreshTransfers`，本次再补 `scope` / `fetchLibs`）。控制器只依赖接口，不依赖 MainActivity 具体类型。
  - 新增 `ui/tabs/MediaTabController.kt`（210 行）：媒体 Tab 的适配器 / 平铺与文件夹模式切换 / 类型切换 / 加载分页 / 打开条目全部搬入；`MediaFolderState` 纯状态类不动。
  - 新增 `ui/tabs/TransferTabController.kt`（513 行）：上传 / 离线缓存 / 下载三段渲染、行视图缓存（防进度条闪烁）、每秒轮询入口 `refresh()`（A3c 后由宿主 `startPolling` / `stopPolling` 驱动，构造 lambda `shouldRefresh` 做可见才渲染判定）、下载入队、打开、三种删除路径（SAF / FileProvider / 私有目录）、离线缓存的播放 / 另存 / 开关。
  - 新增 `ui/tabs/SettingsTabController.kt`（~800 行）：设置页全部搬入——`setupSettings`（含上传限速）、`bindSettings`、备份（`setupBackup` / `saveBackup` / `updateBackupStatus` / `showBackupRecords`）、用户与设备 / 主题（`setupTheme` / `themeCell`）、系统信息、发现 / 手动连接、Token / 退出登录、保险箱与目录选择经 `TabHost` 回调宿主、`ensureMediaPermission`、`showPcDirPicker`。`MainActivity` 侧新增 `settingsTab` 字段并在 `onCreate` 绑定，`onResume` / `setupBottomNav` / `handleBack` / 连接效果与登录后都改走 `settingsTab.*`。
  - `MainActivity` 相应瘦身 **2537 → 1998 → 1781 → 671 → 625 行**，只保留生命周期、连接状态机与导航分发（文件 / 设置 Tab 已全部搬出）。
  - 新增 `ui/tabs/FileTabController.kt`（~1250 行）：文件 Tab 全部搬入——浏览（`showRoot` / `enterLib` / `navigateTo` / `loadDir` / `filterFiles`）、面包屑与排序视图（`renderCrumbs` / `chip` / `setupSortView`）、长按多选与批量操作（`startSelection` / `toggleSelection` / `exitSelection` / `renderSelection` / `showBatchActions` / `confirmBatchDelete` / `batchTransfer` / `batchOffline`）、行操作（`onRowOpen` / `onRowMore` / `openFile` / `openImageGallery` / `showInfoDialog`）、收藏与最近（`showFavoritesAndRecents`）、内容 / 历史搜索（`showContentSearch` / `runContentSearch` / `showSearchHistory`）、类型 / 大小 / 时间筛选（`chooseTypeFilter` / `chooseSizeFilter` / `chooseTimeFilter`）、媒体库排除（`isMediaHidden` / `toggleMediaHide` / `batchMediaHide`）、目录选择与移动复制（`showDirPicker` / `transferEntry`）、保险箱批量移入（`moveToVault` / `startVaultMove` / `withVaultToken` / `askVaultPassword` / `showVaultTargetPicker` / `importToVault` / `pollVaultTask`）、上传入队（`enqueueUpload`）。跨 Tab 能力走 `TabHost`。
- **A3c 视图绑定与轮询收敛**：引入 ViewBinding（依赖已开启），替换散落的 `findViewById`；把每秒 `poller`（`:150-155`）收进 TransferTabController（`startPolling` / `stopPolling`，随 `onResume` / `onPause` 启停，经构造 lambda `shouldRefresh` 做「传输 Tab 可见才渲染」判定），10 秒一次的空间未读角标轮询保留在宿主。
- **验收**：MainActivity **625 行**（< 800）；`:app:testDebugUnitTest`（138 例）+ `:app:assembleDebug` 通过；**回归重点**：返回键三态（`handleBack`）、每秒传输轮询、会话失效重连（`onResume`）均未动语义。

### 波次 2：Phase B 剩余 —— 扩 Compose 试点

- **B2 SessionsActivity Compose 重写** —— ✅ 完成：第 2 个试点（原 ScreenScaffold + ScreenUi 实现整体重写，114 → 327 行），验证"列表（当前/其他会话分组）+ 吊销对话框 + 改密码对话框"这类中等复杂度页面；数据走 `NasRepository`，主题走 `LinNasTheme`（`LocalLinNasColors` 语义色），与原页面行为 1:1（顶栏「改密码 / 刷新」、分组「当前会话 / 其他会话」、行点按吊销、当前会话显示「本机」）。
- **B3 规则与组件沉淀**：明确"新页面一律 Compose、旧页面只修不改不回退"；沉淀 Compose 组件库（按钮 / 卡片 / 列表行 / 对话框），与六主题 token 对齐。**组件库已落地（2026-12-01）**：新增 `ui/compose/LinNasComponents.kt`（package `com.linnaspro.app.ui.compose`），把 WolActivity 与 SessionsActivity 里逐字相同的私有 `SectionHeader` / `EmptyState` / `ConfirmDialog` 收敛为共享组件（颜色统一改读 `LocalLinNasColors`，去掉透传的 `lin` 参数），并把两处内联顶栏参数化为 `ScreenTopBar(title, onBack, actions)`；两 Activity 改用共享组件、删除各自私有副本，行为 1:1。`SectionHeader` / `EmptyState` / `ConfirmDialog` / `ScreenTopBar` 现为跨页复用入口，新页面优先复用。列表行（HostRow / SessionRow）实现差异较大、表单对话框（AddHostDialog / ChangePasswordDialog）字段与校验各异，保留各自实现。
- **验收**：2 个 Compose 页主题跟随六主题无漂移；真机回归（Android 7 / 14）。

### 波次 3：Phase C —— 基础设施升级（可选，按需）

- **C1 PlayerActivity Compose 化** —— ✅ 阶段0–5b 全部完成（1.8.63：`activity_player.xml` 已删除，播放页 UI 全部 Compose）：
  - **阶段0 Compose 宿主**：`PlayerActivity.onCreate` 从 `setContentView` 改为 `inflate` 后经 `setContent { LinNasTheme { AndroidView { root } } }` 挂载同一棵 `activity_player.xml`，Compose 成为宿主根；`PlayerController.bind` 增加 `root: View` 形参 + `rootView` 字段，62 处 `activity.findViewById` 改走 `rootView.findViewById`（绑 inflate 出的子树）。C1a 播放逻辑抽成 `PlayerController.kt`（经 `PlayerHost` 契约），`PlayerActivity` 退为薄壳（135 行）。
  - **阶段1 顶栏**：`activity_player.xml` 顶栏（`btn_back` / `player_title` / `btn_more` / `btn_exit_fullscreen`）替换为 `ComposeView#player_top_bar`；新建 `ui/player/PlayerOverlay.kt`（`PlayerUiState` + `PlayerTopBar` + `playerTitle` + `middleEllipsis` + `PlayerIconButton` + `MiddleEllipsisText`），渐变底、44dp 图标、15sp 标题、中间省略全部与 XML 时代一致；控制器经 `uiState.title` 驱动标题、三个点击回调走 Compose。纯逻辑 8 例单测（`PlayerOverlayTest`）。**1.8.56 真机反馈修复**：顶栏标题首帧为空（`bind` / `switchMedia` 补 `updateTitleWithIndex`，`playIdx < 0` 时不加 `n/N` 前缀）；竖屏选集区上方空白（1.8.57 改为 `fitContentHeight` 冻结高度，见阶段2）。
  - **阶段2 底栏**：`activity_player.xml` 的 `bottomBar` 整段替换为 `ComposeView#player_bottom_bar`；`PlayerOverlay.kt` 新增 `PlayerBottomBar`（进度 / 时间 / 清晰度 / 画面比例 / 字幕 / 倍速 / 选集，同渐变底与内边距）、自绘 `PlayerScrubber`（拖动只预览、松手才 seek，点轨道直接跳）、`PlayerChip`（复刻 `bg_player_chip` 按下态）、纯函数 `formatClock`；`PlayerUiState` 增 `positionMs` / `durationMs` / `quality` / `aspect` / `speed` / `showEpisodes` / `bottomInsetPx`，控制器删除 `seekBarLand` / `tvPos` / `tvDur` / `btnSpeed` / `btnEpisodes` / `tvQuality` 字段与监听。**同版修复**：竖屏简介展开会让选集区上下移动/闪烁 —— `applyContentShare` 方案本身会重排，改为 `fitContentHeight()` 按「简介收起」量高并冻结，简介展开只在冻结框内滚动，选集区起点固定。`PlayerOverlayTest` 172 例 0 失败。
  - **阶段3 弹层**（进行中，按容器拆分）：**3a 竖屏弹层（1.8.58 完成）** ——「更多」/「倍速」/「字幕」内容改 Compose：新建 `ui/player/PlayerSheets.kt`（`PlayerSheetCard` / `PlayerMoreSheet` / `PlayerOptionSheet` + `PlayerMoreAction` + 纯逻辑 `sleepSegmentIndex` / `sleepCustomLabel` / `speedLabel`），容器仍用 `BottomSheetDialog`（透明背板、0.12 压暗、互斥不叠层），`ComposeView` 需 `installHostOwners()` 补齐 Lifecycle / SavedStateRegistry 宿主；`PlayerUiState` 增 `sleepSeg` / `sleepCustomLabel` / `autoNext` / `loopMode` / `mirror`，控制器 `syncMoreState()` 单向推送；单测 6 例。**3b 横屏面板（1.8.60 完成）**：`playerMorePanel` / `landEpisodePanel` 的**内容**改 Compose（外壳玻璃底、宽度、滑入滑出、scrim、互斥不动），内层换成 `ComposeView#player_more_compose` / `#land_episodes_compose`；`PlayerSheets.kt` 抽出 `ColumnScope.PlayerMoreSections` 与竖屏共用，新增 `LandSheetState`（`None/More/Options/Message`）+ `LandEpisodesState` + `PlayerLandSheet` + `PlayerLandEpisodes`（`LazyColumn` 定位当前集）+ `PlayerMessageSheet`；控制器 `openLandSheet()` 去 builder、四入口「先写状态再开面板」、新增 `onMoreAction` 统一分发并删掉两份重复 `when`，删除 `buildMoreContent` 等 XML 构建器（净减 144 行）。`PlayerLandPanelTest` 5 例，单测 187 例全绿。
  - **阶段3c 竖屏选集（1.8.61 完成）**：竖屏选集两条路径都改 Compose —— 底部抽屉用 `PlayerEpisodesSheet`（主题底色 + 顶部 20dp 圆角 + 列表 `heightIn(56% 屏高)` 自滚动 + `LaunchedEffect` 定位当前集），详情页 `rv_episodes` 换 `ComposeView#episodes_compose` + `PlayerEpisodeList`；`EpisodeAdapter` 与 `dialog_player_sheet.xml` / `item_episode.xml` / `dialog_player_more.xml` / `panel_player_sheet.xml` 一并删除，三处列表共用 `PlayerEpisodeRow`（`onDark` 切换白字/主题色）。
  - **阶段4 状态收拢（1.8.61 完成）**：`PlayerUiState` 成为唯一状态根，`landSheet` / `landEpisodes` / `landSheetOpen` / `landEpisodesOpen` / `showControls` / `episodes` / `episodeIndex` 挂到 state 上；`setControlsShown()` 是控制层可见性的唯一写入口（替换 7 处 `overlay.visibility` 赋值与 1 处读取）。`PlayerUiStateTest` 4 例，单测 191 例全绿。
  - **后台播放（1.8.59 完成）**：更多面板「自动连播」下方新增开关（Compose 面板 `SwitchRow` + 横屏 XML `more_row_bgaudio` 共用 `applyBackgroundAudio`），新增 `player/PlaybackService`（前台 `mediaPlayback` 服务 + 常驻通知，暂停 / 继续 / 关闭 / 回到播放页）承担切后台与锁屏时的保活；`onStop` 由纯函数 `bgShouldKeepPlaying(bgAudio, inPip, playWhenReady)` 决定继续或暂停，`onStart` 收掉服务；ExoPlayer 所有权不变。`BackgroundPlaybackPolicyTest` 4 例，单测 182 例全绿。
  - **阶段5a 竖屏详情区（1.8.62 完成）**：`activity_player.xml` 的 `contentScroll`（标题 / 简介折叠条 / 概要 / 进度 / 操作行）与 `episodeArea`（选集标题 + 上一集/下一集 + `PlayerEpisodeList`）整段删除，换成单个 `ComposeView#player_detail_compose`；新建 `ui/player/PlayerDetailPane.kt`（`PlayerDetailState` + `PlayerContentPane` + `DetailItems` + `ActionCell` + `EpisodeHeaderRow` + `EpisodeChip`）。高度分界沿用阶段2 的冻结策略：详情区按「收起态」量一次后冻结（150dp ~ 62% 屏高），简介展开只在详情区内部滚动，选集区不位移；`PlayerScrubber` 增加 `trackColor` / `playedColor` / `thumbColor` 与拖动中的内部比例（拖动跟手、松手才 seek），竖屏用主题色、横屏底栏仍用白色。控制器删除 `contentScroll` / `episodeArea` / `seekBar` / `tvPosP` / `tvDurP` / `detailBody` / `tvDetailToggle` / `imgDetailChevron` 八个字段与 `fitContentHeight()` / `applyEpisodeAreaVisibility()` / `setupSeekBar()` 三个方法。`PlayerDetailPaneTest` 3 例，单测 194 例全绿。
  - **阶段5b 整页 Compose（1.8.63 完成）**：视频层与横屏控制层外壳搬进 Compose，`activity_player.xml` 整份删除 —— 新建 `ui/player/PlayerRoot.kt`（`PlayerRoot` / `PlayerActions` / `PortraitRoot` / `LandscapeRoot` / `PortraitChrome` / `LandControls` / `LandPanel` / `VideoSurface` / `HintLayer` / `CircleIconButton` / `SeekChip`）：竖屏视频区高度 `min(235dp, 屏宽×9/16)` 下限 160dp；横屏控制层 `AnimatedVisibility` 复刻原淡入淡出；两个右侧面板 `AnimatedVisibility` + `slideInHorizontally/slideOutHorizontally`（180/160ms）+ scrim 淡入淡出，宽度 `min(340dp/300dp, 屏宽×0.44/0.42)`；手势（单击显示/隐藏控制层、双击播放暂停、长按 2x、左右滑动进度、左半亮度右半音量）改用 Compose `pointerInteropFilter` 把 MotionEvent 原样交给控制器，`setupGestures()` 拆成 `buildGestureDetector()` + `handleVideoTouch()`；竖屏「更多 / 倍速 / 字幕 / 选集 / 播放失败」的 `BottomSheetDialog` 容器也由 `PlayerActions` 回调驱动。`PlayerUiState` 增 `playing` / `hint` / `showPrevNext` / `pip`；控制器删除 `rootView` / `videoContainer` / `overlay` / `hintView` / `detailPane` / `btnPlay` / `btnPortraitPlay` / `landEpisodePanel` / `landEpisodeScrim` / `playerMorePanel` / `playerMoreScrim` 等 View 字段与 `setupButtons()`，`bind(root, bundle)` → `bind(bundle)` 且由控制器调用 `setContent`；`PlayerActivity` 143 行纯壳。唯一保留的 XML 是最小 `res/layout/view_player_surface.xml`（仅 `PlayerView`；`surface_type=texture_view` 是镜像翻转生效的前提，media3 1.4.1 的 `PlayerView` 无 `setSurfaceType` API）。单测 194 例全绿，产出 1.8.63 APK。**1.8.64 真机修复**：`toggleExpanded` 曾把展开态当收起态传参导致「简介」点不开，改为 `applyDetailCollapsed(detailState.expanded, true)`；新增 `exitPlayerPage()` —— 开启后台播放且正在播时，左上角退出改为 `moveTaskToBack(true)` 保活音频与通知，否则正常 `finish()`，竖屏返回键页面出口复用同一入口。

- **C2 Room 化本地存储** —— ✅ 完成：收藏、播放进度、离线缓存、传输任务四类集合存储从 SharedPreferences 迁入 Room（`androidx.room:room-runtime/room-ktx:2.6.1` + `room-compiler` 经 KSP）；`data/AppDatabase.kt`（version=1，`linnas_room.db`，6 实体 / 6 DAO：Playback / Offline / Transfer / Favorite / Recent / Search）。`PlaybackStore` / `OfflineStore` / `TransferStore` / `FavoritesStore` 公开 API 全部不变（save / position / remainingMin / clear / put / get / remove / all / favorites / isFavorite / toggleFavorite / recents / touchRecent / clearRecents / searchHistory / addSearch / clearSearch），内部改 `runBlocking { dao.x() }`；单值 UI 偏好（`ThemeStore` / `UiPrefs` / `PlayerActivity` player_* / `LinNasClient` 会话 / `BiometricGate` / `PhotoBackup`）保留 SharedPreferences（惯用、迁移性价比低）。续播策略仍走 `PlaybackProgressPolicy`（跨端契约不动）。`FavoritesStore.scopeKeys` → `scopeOf(vault)`（"normal"/"vault"）。
- **C3 Hilt 注入** —— ✅ 完成：`com.google.dagger:hilt-android:2.52` + `hilt-android-compiler`（KSP），根 / app 构建脚本加 `com.google.dagger.hilt.android` 插件；`LinNasProApp` → `@HiltAndroidApp`；`MainViewModel` → `@HiltViewModel @Inject constructor()`；`NasRepository` → `@ActivityRetainedScoped @Inject constructor(client)`（客户端经 `di/AppModule.kt` 的 `@Provides @Singleton` 提供，请求期才读 `ServerConfig` 静态量，构造无需运行时配置）；`SessionsActivity` / `WolActivity` → `@AndroidEntryPoint` + `@Inject lateinit var repo`；`MainActivity` 仍持 `repo = NasRepository(client)` 作为连接根（客户端按会话配置的过渡出口，暂不注入）。行为 1:1，138 单测 0 失败 + `assembleDebug` 通过。
- **验收**：仅在确有长期维护 / 多机型扩展需求时启动；每小步可独立回退。

### B③-6 收尾:回收站 Compose 化与死资源清理(2026-12-02,1.8.75)

- 新增 `android/app/src/main/java/com/linnaspro/app/FileRows.kt`:把 `ListRow`、扩展名分类 `FileKinds`(VIDEO/IMAGE/AUDIO + `extOf`/`isPlayable`/`hasThumb`)、格式化 `FileFormat`(`size`/`date`)、行身份 `listRowKey`/`listRowSameItem`/`listRowSameContent` 从适配器抽出；删除 `FileListAdapter.kt`。
- 新增 `android/app/src/main/java/com/linnaspro/app/ui/trash/TrashScreen.kt`:`TrashUiState`(`hint`/`rows`/`empty`)、`TrashRow`、`TrashScreen`、纯函数 `trashMetaLabel(size, trashedAt, libName)` / `trashHint(count)`；`TrashActivity` 改为 `setContent`，保留恢复 / 彻底删除 / 清空与只读判定逻辑。
- 删除 `android/app/src/main/res/layout/activity_trash.xml`、`item_file.xml`;`AdapterDiff.kt` 只保留 `dispatchDiff`(媒体网格 / 目录仍用)。
- 清理 11 个无引用 drawable:`bg_player_circle`/`bg_player_panel`/`bg_player_row`/`bg_selected`/`bg_sheet_seg_off`/`bg_sheet_seg_on`/`bg_sheet_tile`/`bg_theme_check`/`bg_tile`/`ic_player_sleep`/`ic_power`。
- 新增 `AdapterDiffTest`(8 例,含 FileKinds/FileFormat)与 `TrashScreenTest`(4 例)；`:app:testDebugUnitTest` 247 例 0 失败。

### B③-5b 文件列表 / 网格 Compose 化(2026-12-02,1.8.74)

- 新增 `android/app/src/main/java/com/linnaspro/app/ui/files/FilesList.kt`：`FilesListState`(rows/gridMode/selecting/selected/hidden/resumeLabels/basePath)、`FilesList`(列表 `LazyColumn` / 网格 `LazyVerticalGrid(Fixed(2))`)、`FileListRowItem`(圆底图标或 Coil 缩略图 + 名称/副标题 + 更多)、`FileGridCard`；纯函数 `rowKey` / `rowVpath` / `rowMeta` / `rowIcon` / `rowThumb` / `rowKeys`。
- `activity_main.xml`：`RecyclerView#fileList` 与 `#fileGrid` 两节点换成单个 `ComposeView#files_list_compose`。
- `ui/tabs/FileTabController.kt`：删 `fileList` / `fileGrid` / `fileAdapter` / `gridAdapter` 四个字段与适配器构造，新增 `listState` + `installFilesList()`；`applyAndSubmit()` 写 `rows` / `basePath` / `gridMode` / `hidden`，`renderSelection()` 写 `selecting` / `selected`，`prefetchResumeLabels()` 写 `resumeLabels` (反向同步:Compose 只读状态，不再 `refreshVisuals`)。
- 删除 `android/app/src/main/java/com/linnaspro/app/FileGridAdapter.kt`（`FileListAdapter.kt` 仅作常量/格式化工具被其他页引用，保留）。
- 新增 `FilesListTest` 8 例，`:app:testDebugUnitTest` 243 例 0 失败。

### B③-5a 文件 Tab 顶部区 Compose 化(2026-12-02,1.8.73)

- 新增 `android/app/src/main/java/com/linnaspro/app/ui/files/FilesHeader.kt`：`FilesHeaderState`(crumbs/query/sortLabel/gridMode/globalSearch/empty/selectionCount)、`FilesHeaderBar`、`FilesEmptyState`、`FilesBatchBar`,纯函数 `sortLabel(key, asc, filtered)` 与 `crumbPairs(crumbs)`。
- `activity_main.xml`：文件页的 `HorizontalScrollView#crumbs`、工具行(`btnGlobal`/`btnSort`/`btnView`)、`TextInputLayout#searchWrap`、`filesEmpty`、`batchBar` 五块换成 `files_header_compose` / `files_empty_compose` / `batch_bar_compose`(917 → 759 行)。
- `ui/tabs/FileTabController.kt`：删 `crumbsBar`/`filesEmpty`/`searchInput` 字段与 `chip()`/面包屑分隔符构建;`renderCrumbs()` 只写状态;`filterFiles()`/`onSearchChanged()` 读 `headerState.query`;排序文案走 `sortLabel(...)`;新增 `installHeaderChrome()`/`showSortPopup()`/`toggleViewMode()`/`toggleGlobalSearch()`。
- 新增 `FilesHeaderTest` 5 例,`:app:testDebugUnitTest` 235 例 0 失败。
- 下一步 B③-5b：文件列表 / 网格行改 Compose(`FileListAdapter` / `FileGridAdapter`)。

### B③-4 设置「传输与外观」页 Compose 化(2026-12-02,1.8.72)

- 新增 `android/app/src/main/java/com/linnaspro/app/ui/settings/SettingsAppearanceScreen.kt`：`SettingsAppearanceState`(`limitOn`/`limitText`/`themeIndex`)、`SettingsAppearanceScreen`、`ThemeGrid`/`ThemeCell`,纯函数 `uploadLimitHint(on)`、`parseUploadLimitKbps(text)`、`themeGridRows(total)`、常量 `THEME_GRID_COLUMNS = 5`。
- `activity_main.xml`：`settingsPageAppearance`(上传限速行 + 输入框 + 保存 + 配色网格)内层换成 `ComposeView#settings_appearance_compose`。
- `ui/tabs/SettingsTabController.kt`：删 `setupTheme()` 里手搓 `themeGrid`/`HorizontalScrollView`/`themeCell()` 的 120 行视图代码与 `showSettingsPage()` 里 6 处限速控件绑定,改 `syncAppearanceUi()`/`applyUploadLimitToggle()`/`saveUploadLimit()`/`pickTheme()`;配色切换仍 `ThemeStore.setIndex` + `activity.recreate()`。
- 新增 `SettingsAppearanceTest` 5 例（文案 / 范围校验 / 网格切分 / 状态默认值），`:app:testDebugUnitTest` 230 例 0 失败。
- 下一步：B③-5 文件 Tab(`ui/tabs/FileTabController.kt`,57.5KB)迁移 —— 设置页全部完成。

### B③-3 设置「内容与服务」「管理与维护」页 Compose 化(2026-12-02,1.8.71)

- 新增 `android/app/src/main/java/com/linnaspro/app/ui/settings/SettingsContentScreen.kt`：`SettingsContentState`(未读角标)、`SettingsAdminState`(`canAdmin`)、`SettingsContentScreen`、`SettingsAdminScreen`、`SettingsRowDivider`、`adminRowsFor(canAdmin)`(纯函数,单测锁定角色过滤)。
- `activity_main.xml`：`settingsPageContent`(6 行)与 `settingsPageAdmin`(7 行 + 管理员卡片)内层各换成 `ComposeView`,外层 `LinearLayout` 保留做显隐。
- `ui/tabs/SettingsTabController.kt`：删 `spaceBadge` 与 13 处 `findViewById`/监听;`setSpaceUnread()` 写状态;`bindSettings()` 的 4 行管理员可见性改 `adminState.canAdmin`。
- 新增 `SettingsContentTest` 4 例（角标规则 / 角色过滤 / 行顺序 / 状态默认值），`:app:testDebugUnitTest` 225 例 0 失败。
- 下一步：B③-4「传输与外观」页(上传限速 / 配色 / 密度 / 实验开关等) → B③-5 文件 Tab。

### B③-2 设置「连接与账号」页 Compose 化(2026-12-02,1.8.70)

- 新增 `android/app/src/main/java/com/linnaspro/app/ui/settings/SettingsConnectionScreen.kt`：`SettingsConnectionState`(`serverTitle`/`serverSubtitle`/`tokenLabel`/`loginUserLabel`/`loggedIn`/`bioEnabled`)+ `SettingsConnectionScreen`,以及可复用的 `SettingsSectionTitle`/`SettingsGroupCard`/`SettingsIconTile`。
- `activity_main.xml`：`settingsPageConnection` 内「连接 / 账号 / 服务器与安全」三段(约 290 行)换成 `ComposeView#settings_connection_compose`,外层 `LinearLayout` 保留作显隐容器。
- `ui/tabs/SettingsTabController.kt`：删 `private lateinit var swBio: MaterialSwitch` 与 12 处 `findViewById`/监听,改为 `connectionState` + `setContent { LinNasTheme { SettingsConnectionScreen(...) } }`;`bindSettings()` 的文案改写入状态;生物识别开关由 `onBio` 回调统一持久化 + toast。
- 新增 `SettingsConnectionTest` 4 例（初始态 / 快照 / 游客标记 / 行顺序），`:app:testDebugUnitTest` 221 例 0 失败。
- 下一步：B③-3「内容与服务」「管理与维护」两页合并迁移 → B③-4「传输与外观」→ B③-5 文件 Tab。

### B③-1 设置首页 Compose 化(2026-12-02,1.8.69)

> - 新增 `ui/settings/SettingsHomeScreen.kt`:`SettingsHomeState`(应用/服务端版本两行文案)、`SettingsHomeScreen(state, onCategory)`、`SETTINGS_CATEGORIES`(page 1–4 与标题固定)。
> - `activity_main.xml`:`tvSettingsHome` / `cardSettingsHome`(4 张分类卡) / `tvSecAbout` / `cardAbout` 整段(约 250 行)替换为 `<ComposeView android:id="@+id/settings_home_compose" />`。
> - `SettingsTabController`:`setupSettings()` 里 4 个 `btnCat*` 监听删除 → Compose `onCategory = { showSettingsPage(it) }`;`bindSettings()` 的 `setAppVersion`/`setServerVersion` 改 `homeState` 状态;`showSettingsPage()` 的可见集合与 id 列表改用 `settings_home_compose`。
> - 视觉沿用 XML 样式:56dp 行高、42dp 圆形图标底(9dp 内边距)、15sp 标题 + 12sp 副标题、18sp chevron、16dp 圆角 + 1dp `lOutline` 描边、分割线左缩进 72dp。
> - 测试:`SettingsHomeTest` 5 例;217 例单测 0 失败。

### 画中画行为修复(2026-12-02,1.8.68)

> - `pipParams()` 的 `setAutoEnterEnabled(true)` → `false`:系统自动进入会在主动结束播放页时也触发(退出后出现空小窗);进小窗统一由 `onUserLeaveHint` 显式进入。
> - 新增 `leavingPage` 标记:退出/返回/已在 PiP 中结束页面时置位,`onUserLeaveHint` 首行即返回;`onStart` 复位。
> - `pipCloseCheck` 新增纯函数 `shouldPauseAfterPipDismiss(inPip, pageResumed, finishing)`:原实现用 `host.isActive()`(仅表示未 finish/destroy)判断「没回前台」,
>   小窗被关掉但页面仅进入 stop 时永不暂停 → 后台一直出声;现以 `Lifecycle.State.RESUMED` 判断,未回前台即停播并 `finishAndRemoveTask()`,
>   后台播放开着时改为 `transferToBackground()`。
> - 测试:`PipDismissPolicyTest` 4 例;212 例单测 0 失败。

### B② 保险箱 Compose 化(2026-12-02,1.8.67)

> 新增 `ui/vault/VaultScreen.kt`:`VaultUiState`(unlocked / hint / items / empty / selection / progress)+ 顶栏(返回 / 标题 / 收藏 / 新建文件夹 / 修改密码 / 锁定)、
> 锁定态居中说明 + 解锁按钮、行列表(combinedClickable 长按多选、右侧「⋯」、44dp 圆形图标底、Coil 缩略图走 AndroidView)、空态、进度条、多选工具条、底部三键。
> `VaultActivity` 删掉 `activity_vault.xml` 与全部 findViewById / vaultRowViews / applyVaultRowSelection,改为状态赋值;解锁、上传、导入、导出、批量、任务轮询逻辑不变。
> 目录切换会 validateSelection() 剔除遗留选中项。测试 208 例 0 失败。

### B① ScreenScaffold 收口(2026-12-02,1.8.66)

> `ScreenScaffold` 是 8 个管理页(告警 / 审计 / 设备 / 用户 / 存储 / 维护 / 媒体库 / 版本检查)的基类,原先用 400 行手搓 View 建外壳。
> 现在外壳交给 `ui/compose/ScreenScaffoldHost`(顶栏返回 + 单行省略标题 + 右侧动作 + 1dp 分隔线 + 滚动容器),
> 内容区仍是同一个 `content: LinearLayout`,8 个页面代码零改动;后续可逐页把内容迁到 Compose(宿主同时支持 Compose 与 `AndroidView` 内容)。

### 播放器打磨(2026-12-02,1.8.65)

> 三波收尾后按「用户可感知优先」做的第一轮:①选集搜索(竖屏抽屉 + 横屏面板,`searchEpisodes` 返回原下标);②「更多」新增「播放设置」入口(网格 3→4 列),
> 内含快进步长 / 手势灵敏度 / 字幕字号三组,持久化 `player_seek_step`、`player_gesture_sens`、`player_subtitle_scale`,横屏 −N/+N 与手势系数联动。
> 竖屏 `PlayerSettingsSheet` 与横屏 `LandContent.Settings` 共用 `PlayerSettingsSections`,不产生双源。测试 202 例 0 失败。

### C⑥ Compose UI 测试基建(2026-12-02,1.8.80)

**问题**:Compose 化之后界面没有任何自动化保障 —— 单元测试只覆盖纯函数,UI 行为(行渲染、点击、开关)只能靠真机手点。

**方案**:`Robolectric 4.14.1` + `androidx.compose.ui:ui-test-junit4`(来自 Compose BOM 2024.09.03),
让 Compose UI 测试跑在 **JVM** 上,直接并入 `:app:testDebugUnitTest`;`testOptions.unitTests.isIncludeAndroidResources = true`
让测试能读真实资源,`debugImplementation("androidx.compose.ui:ui-test-manifest")` 提供宿主 Activity。

**踩坑**:Robolectric 首次运行要下载 `android-all-instrumented`(约 160 MB)。本机访问 Maven Central 只有 ~70 KB/s,
一次测试跑 40 分钟不动;**解决办法是在 build 里把 `robolectric.dependency.repo.url` 指向国内镜像**
(默认阿里云,可用 `-ProbolectricRepo=` 或 `ROBOLECTRIC_REPO` 覆盖),下载后缓存在 `~/.m2`,后续秒级。

**首批 12 例**:`FilesUiTest`(文件列表行/目录「文件夹」标签/点击打开/长按多选/网格模式/续播标签)、
`PlayerSheetsUiTest`(更多面板入口与开关/倍速入口回调/后台播放开关/定时关闭分段/播放设置面板)、`RobolectricBaselineTest`(基础设施自检)。

**现状**:`./gradlew :app:testDebugUnitTest` **276 例 0 失败**(含 13 例 UI 测试 + 1 例静态守卫,约 +30 秒)。

**上线后的第一个真实回归(1.8.81)**:用户真机进入**空文件夹**时崩在 `FilesEmptyState` ——
空状态插图 `bg_empty` 是 `<layer-list>`,而 Compose 的 `painterResource` 只接受 `<vector>`/位图,
运行时抛 `IllegalArgumentException`。有内容的目录不走空状态分支,所以直到遇到空目录才暴露。
修复:改用 Compose 直接绘制同心圆;并补两处防护 —— `FilesUiTest.emptyStateRendersWithoutCrash`
(渲染即会复现)与 `architecture/ComposeDrawableGuardTest`(扫描所有 `painterResource(R.drawable.*)`,
命中 shape/layer-list/selector 即失败;注意读取资源要剥掉 UTF-8 BOM 与 XML 声明再判断首元素)。

### C⑤ Android Lint 基线(2026-12-02,1.8.79)

**起点**:`:app:lintDebug` 直接失败 —— 14 处 error(NewApi 12 / MissingPermission 1 /
PermissionImpliesUnsupportedChromeOsHardware 1),另有 222 warning;因为 never 跑过 lint,历史欠账一次性暴露。

**修掉的 error**:
- `NewApi`(BiometricPrompt API 28、PiP API 26):`pipParams()` 改成「SDK < O 返回 null」并让两个调用点处理 null;
  `PlayerActivity.enterPip` 与 `authenticatePlatform` 加显式版本守卫/`@RequiresApi`。
- `MissingPermission`(POST_NOTIFICATIONS):把权限检查挪进 `notify()` 同一个方法,让 lint 能看见守卫。
- `PermissionImpliesUnsupportedChromeOsHardware`:Manifest 补 `<uses-feature android:hardware.camera required="false">`。
- `UnsafeOptInUsageError` ×50(media3 `@UnstableApi` 是 Java `@RequiresOptIn`):5 个文件加
  `@file:OptIn(UnstableApi::class)`(编译期约束)+ `@file:Suppress("UnsafeOptInUsageError")`(lint 只认 Java 注解)。
- `UseAppTint` ×14:布局里 `android:tint` → `app:tint`(`item_media_folder`/`item_server` 补 `xmlns:app`)。
- `UnrememberedMutableState` ×4:两个 Compose 对话框的 `mutableStateOf` 加 `remember`(真 bug:重组时输入被清空)。

**修掉的 warning(30 条)**:`DefaultLocale`(10,`String.format` 显式 `Locale.US`)、
`UseCompatLoadingForDrawables`(8,改 `AppCompatResources.getDrawable`)、`ObsoleteSdkInt`(3,删 minSdk 已覆盖的判断)、
`UseCompatTextViewDrawableXml`(2,`app:drawableStartCompat`/`app:drawableTint`)、`ManifestOrder`(1)、
`InflateParams`(1,加说明性抑制)、`ClickableViewAccessibility`(1,`ZoomableImageView` 补 `performClick`)、
`StaticFieldLeak`/`HardwareIds`(2,`Prefs` 持有 Application Context 与 ANDROID_ID 是有意为之,加说明性抑制)。

**基线**:0 error / **192 warning**(原 222)。剩余以 i18n 为主(HardcodedText 73、SetTextI18n 28)与
未用资源(UnusedResources 70);`Overdraw`/`ModifierParameter`/`UseCompoundDrawables`/`SelectedPhotoAccess`/
`LockedOrientationActivity` 保留为设计性告警,后续做 i18n 专项时一并处理。

### C④ 页面数据访问收口(2026-12-02,1.8.78)

**问题**:UI 层散着 45 处 `client.xxx()` 直调(文件页签 26、设置页签 11、媒体页签 5、主页面 6),
每处各自 `withContext(Dispatchers.IO)`,既重复又让「换实现」要改遍页面。

**做法**:把 `NasRepository`(Phase A 已建的仓库层)补全为唯一数据入口 —— 新增文件/传输、保险箱、账号设置备份、
概览与 URL 拼装五组方法(共 40 个),页面改调 `host.repo.*` / `MainActivity.repo.*`;仓库内部统一 `io { }` 切线程,
页面里 29 处单表达式 `withContext(Dispatchers.IO)` 直接内联删除。URL 拼装(`thumbUrl`/`rawUrl`/`streamUrl`/`zipUrl`/
`absoluteUrl`)做成**非挂起**方法,便于主线程直接拼地址。

**守卫**:新增 `DataAccessGuardTest`,扫描 `ui/**` 与 `MainActivity.kt` 源码,禁止出现
`client.<接口名>(` 与 `host.client.`,命中即失败并打印文件行;这样后续新增页面不会把直连写法带回来。

**结果**:界面层 `client.*` 直调 45 → 0,`MainActivity.kt` 里 `repo.call { client.x() }` 包装一并去掉;
262 例单测全绿。

### C③ 播放器控制器拆分(2026-12-02,1.8.77)

- `PlayerController.kt` 2075 → 1950 行,抽出四块互不依赖的实现:
  - `ui/player/PlayerGestureController.kt`:单击/双击/长按 2 倍速 + 上下滑音量/亮度 + 左右滑进度,副作用全部走回调;
  - `ui/player/PlayerGestureMath.kt`:模式判定、音量/亮度/进度换算与提示文案的纯函数;
  - `ui/player/PlayerSleepTimer.kt`:定时关闭状态机(关 / N 分钟 / 播完本集)与 `player_sleep` 持久化;
  - `ui/player/PlayerSettingsStore.kt`:快进步长 / 手势灵敏度 / 字幕字号的读取、钳制与写回。
- `fmtTime` 与 `formatClock` 合并为一个实现;新增 14 例单测(手势换算边界、定时轮询间隔、设置默认值与越界回落)。

### C①/C② 网络客户端工程化(2026-12-02,1.8.76)

- `LinNasClient.kt` 2024 行 → 10 个文件:`LinNasClient.kt`(265 行:包级注释 + `LinNasProClient` 核心字段 `P_SETTINGS` / `uaInterceptor` / `http` / `effectiveToken` / `url` / `withSession` / `get` / `post` / `del` / `apiFailure` / `parseErr` / 内嵌 `BackupCommand`),`Prefs.kt`、`ApiTypes.kt`、`HttpCore.kt`、`ClientFiles.kt`(文件/媒体库/回收站/分享)、`ClientMedia.kt`(媒体/检索/合集)、`ClientAdmin.kt`(系统管理/运维/设备/备份)、`ClientVault.kt`、`ClientSpace.kt`、`ClientUpload.kt`。
- 拆分方式:`LinNasProClient` 的成员方法改为**同包扩展函数**(`internal fun LinNasProClient.xxx(...)`),跨包调用点只补 `import com.linnaspro.app.xxx`;必要的私有助手(`url`/`get`/`post`/`del`/`parseErr`/`apiFailure`/`effectiveToken`/`absBase`/`http`/`P_SETTINGS`/`toListEntry`/`parseCollection`)放宽为 `internal`。
- `BackupDevice` / `BackupPrefs` 两个内嵌 data class 提升为顶层类;`SettingsTabController` 引用点同步。
- 验证:`:app:compileDebugKotlin` + `:app:testDebugUnitTest` **247 例 0 失败**;行为零改动。

## 3. 跨端事项（不在原 Track 2 内，建议搭车）

- **C1 跨端契约**（见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) 的 C1）：续播阈值（`playerKit.ts` / `PlaybackProgressPolicy.kt`）、分块上传（`uploader.ts` / `UploadService.kt`）在两端各写一遍，重构时收敛为共享测试向量。
- **C2 设计令牌单一来源**（同上 C2）：`colors.xml` → `tokens.css` → Compose 色板三处手工同步，可用 `design/tokens.json` 生成三端产物 + CI 校验。

## 4. 贯穿三波的硬约束

1. **行为 1:1**：每步只搬结构不改行为，尤其返回键、轮询、会话恢复；状态机已保证纯逻辑可单测。
2. **测试伴随**：每步配 JVM 单测，`:app:testDebugUnitTest` + `:app:assembleDebug` 必过。
3. **真机回归**：每波结束在 Android 7 / 14 双版本回归关键路径（连接 / 文件 / 播放 / 传输）。
4. **提交纪律**：中文提交，代码 + 单测 + 文档同步，一次一推（沿用仓库既有约定）。
5. **不回退**：已交付功能只增不减；Compose 试点失败可回退到 XML 页面，不破坏主流程。

## 5. 建议落地顺序

| 波次 | 内容 | 目标 | 前置条件 |
|---|---|---|---|
| 波次 1 | A3a → A3b → A3c | MainActivity 拆分完成、可测 | 本规划文档 |
| 波次 2 | B2 → B3 | 2 个 Compose 试点页（Wol + Sessions）+ 组件库 | 波次 1 完成 |
| 波次 3 | C1 → C2 → C3 | 播放器控制器抽取/Compose + 存储/注入升级（C1a ✅ / C2 ✅ / C3 ✅，C1 Compose 化按需） | 明确长期维护需求 |

每波以 `LINNASPRO_DATA` + 独立端口起副实例验证（`LINNAS_NO_AUTOSTART=1` 避免影响正在运行的 52780 正式实例）。

## 5.4 国际化(i18n)

1.8.82 起启动文案国际化专项:资源进 `res/values/strings.xml`(中文默认)+ `values-en/strings.xml`,首批迁移播放器外壳、播放详情区、文件行、回收站四处共 17 条文案,并用 `I18nGuardTest` 把「硬编码中文总数」固定在基线(`src/test/resources/i18n-baseline.txt`,1800 处 / 70 文件)上只降不升;Android 13+ 的应用内语言入口由 `android:localeConfig="@xml/locales_config"` 提供。分期计划(i18n-2 播放器弹层与设置页 → i18n-3 纯函数文案 → i18n-4 Activity 与 XML 布局 → i18n-5 格式化/复数/语言切换)与词条命名约定见 [INTERNATIONALIZATION.md](INTERNATIONALIZATION.md)。

## 5.5 选集顺序与 i18n 第二期(2026-12-03,1.8.83)

选集列表此前只有顺序固定的呈现:`PlayerEpisodeList` / `PlayerEpisodesSheet` / `PlayerLandEpisodes` 各写一份索引映射。1.8.83 抽出`orderedEpisodeIndexes(count, order)`、`nextEpisodeOrder(order)`、`episodeOrderLabelRes(order)` 三个纯函数,三处列表统一读 `uiState.episodeOrder`(持久化键 `player_episode_order`),标题行共用 `EpisodeOrderChip`;因为映射只作用于展示,`playIdx` / 当前集高亮 / 续播键都不受影响,搜索时的下标也统一走 `orderedEpisodeIndexes` + `searchEpisodes` 的交集。

i18n 第二期沿用 1.8.82 的闸门:新增 83 条中英词条,并把四类「列表型文案」从 Kotlin 字面量改成资源 ID —— 快进步长(`player_seconds_format` + `seekStepLabels()`)、手势灵敏度(`gestureSensLabels()`)、字幕字号(`subtitleScaleLabels()`)、定时关闭的「自定义」(`sleepCustomLabel(custom, ...)` 由调用方传 `getString`);设置页的行顺序常量(内容 / 管理与维护 / 连接与账号)由 `List<String>` 改为 `List<Int>` 资源 id,单测改为断言 id,避免测试锁死中文。基线从 1800 处 / 70 文件降到 1686 处 / 65 文件。

## 5.6 i18n 第三期:文件页与纯函数文案(2026-12-03,1.8.84)

- **范围**:文件页顶部区(`ui/files/FilesHeader.kt` 12 处)+ 由函数产出的文案 —— `sortLabel`、`crumbPairs`、
  `rowMeta` / `dirMetaLabel`(`ui/files/FilesList.kt`)、`trashHint` / `DEFAULT_HINT`(`ui/trash/TrashScreen.kt`)、
  `detailToggleLabel` / `episodeHeaderText` / `DETAIL_META`(`ui/player/PlayerDetailPane.kt`)。
- **改法**:能返回词条的直接返回 `@StringRes Int`(`sortKeyRes` / `detailToggleRes` / `episodeHeaderRes`);
  需要拼装的接受 `Resources`(`sortLabel(res, …)` / `trashHintText(res, count)`);`rowMeta` 拆成语义类型
  `RowMeta`(`Lib` / `Resume` / `Folder` / `Plain`)+ `rowMetaKind`,文案只在 Compose 侧用 `stringResource` 拼。
- **词条**:新增 25 条(总数 104 → 129);`files_sort_filtered` 用引号包住前导空格(否则 aapt 会裁掉)。
- **测试**:`FilesHeaderTest` / `TrashScreenTest` 改 Robolectric(`zh-rCN` 限定)断言真实文案;`FilesListTest` 断言语义类型;
  `PlayerDetailPaneTest` 断言资源 id;`FilesUiTest` 的 `@Config` 补 `zh-rCN`(默认 locale 会命中 `values-en`)。
- **基线**:1686 处 / 65 文件 → **1658 处 / 61 文件**;287 例单测全绿,`lintDebug` 仍 0 error。

## 5.12 i18n 第四期 c-1:XML 布局文案(2026-12-03,1.8.90)

- 范围:`res/layout/` 下 10 个文件 67 处(`activity_login` 13、`activity_main` 30、`activity_image` 5、`activity_crash` 4、`activity_shares` 4、`item_media` 3、`item_transfer` 3、`item_server` 2、`dialog_password` 2、`item_media_folder` 1)。
- 手法:`android:text/hint/title/contentDescription` → `@string/<key>`;同一个中文串在多个文件出现时复用同一词条(`action_back`/`action_close`/`files_folder`/`action_selected`/`files_hidden_badge` 等)。
- 结果:词条 620 → 668;`res/layout/` 下中文字面量归零;单测保持 291。剩余 i18n-4c-2/3 为各 Tab 控制器代码内文案。

## 5.11 i18n 第四期 b-3:存储分析与版本检查页(2026-12-03,1.8.89)

- 范围:`StorageActivity`(81)、`VersionCheckActivity`(64)。
- 手法:同前;存储页把「文件总数 / 占用空间 / 重复组 / 可释放空间 / 巡检四态 / 规则启停 / 作业移动失败」等参数化文案全部改成位置化格式串;版本检查页把下载进度、校验失败、安装权限引导、直链复制等提示资源化,`ApiException(getString(...))` 保持异常消息可本地化。
- 结果:词条 493 → 620;基线 1176 → **1031 处 / 52 文件**;单测保持 291。i18n-4b 收口。

## 5.10 i18n 第四期 b-2:设备管理与维护页(2026-12-03,1.8.88)

- 范围:`DevicesActivity`(57)、`MaintenanceActivity`(57)。
- 手法:同 4a/4b-1;`DevicesActivity.runUpdate(..., okText: String)` 的提示由调用方传 `getString(...)`;`devicePlatform()` 的平台名与 `devices_summary`/`devices_last_seen` 等带参文案走位置化格式串;`MaintenanceActivity` 的索引状态、正文索引统计、清理结果(`maint_cleanup_done`)全部参数化。
- 结果:词条 408 → 493;基线 1290 → **1176 处 / 54 文件**;单测保持 291。

## 5.9 i18n 第四期 b-1:四个管理页(2026-12-03,1.8.87)

- 范围:`AlertsActivity`(34)、`AuditActivity`(35)、`LibraryAdminActivity`(34)、`UserAdminActivity`(35),共 138 处中文字面量。
- 手法与 4a 一致:字面量换 `getString(R.string.*)`;带参文案用位置化格式串(`alerts_summary`、`lib_capacity`、`lib_delete_body`、`user_delete_body`、`user_created`);共用词条抽出来(`action_refresh`/`action_save`/`action_add`/`action_new`/`action_cancel`/`state_saved`/`state_deleted`/`state_disabled`/`read_failed_title`/`save_failed`/`delete_failed`/`create_failed`)。
- `UserAdminActivity.ROLE_LABELS` 是 Activity 属性初始化,早于 Context 挂载,改成 `by lazy { listOf(getString(...)) }`。
- `AuditActivity.matches()` 里 `e.action.contains("登录")` 是**匹配服务端返回文本**,不翻译,基线保留 1 处并加注释说明。
- 结果:词条 303 → 408;基线 1427 → **1290 处 / 56 文件**;单测保持 291。

## 5.8 设置页语言切换(2026-12-03,1.8.86)

**动机**:i18n 做完了词条,但用户没有任何入口切语言 —— `locales_config.xml` 只在系统设置里可见,App 内不可达。

**做法(Per-App Language,零新依赖)**:
- `MainActivity` 等页面本就继承 `AppCompatActivity`,项目已带 `androidx.appcompat:appcompat:1.7.0`,直接用 `AppCompatDelegate.setApplicationLocales(LocaleListCompat)`。
- `SettingsAppearanceScreen` 新增「语言」分区:`LANGUAGE_TAGS = ["", "zh-CN", "en"]`(空串 = 跟随系统)、`languageLabelRes(tag)`、`normalizeLanguageTag(tags)`(把 `getApplicationLocales().toLanguageTags()` 归一成候选);每一行带选中勾。
- `SettingsTabController.applyLanguage(tag)`:`tag` 为空 → `getEmptyLocaleList()`,否则 `forLanguageTags(tag)`;AppCompat 触发界面重建,`syncAppearanceUi()` 回到状态里。
- Manifest 加 `AppLocalesMetadataHolderService` + `autoStoreLocales=true`,选择持久化。

**结果**:切换立即生效、重启保持;新增词条 6 条(总计 303);单测 289 → 291。

## 5.7 i18n 第四期 a:保险箱与图片查看(2026-12-03,1.8.85)

- **范围**:`VaultActivity.kt`(162 处)、`ui/vault/VaultScreen.kt`(18 处)、`ImageActivity.kt`(17 处)。
- **改法**:Activity 侧统一 `getString(R.string.*)`,带参文案改成位置化格式串(`vault_upload_progress` `上传 %1$d/%2$d · %3$s`、
  `vault_delete_selected_hint`、`vault_downloaded_to`、`vault_task_done_partial` 等);Compose 侧 `stringResource(...)`;
  「已保存到「X」」抽成共用词条 `saved_to_named`,与后续文件页/下载复用。
- **词条**:新增 168 条(合计 297),`values` 与 `values-en` 一一对应。
- **测试**:新增 `VaultScreenUiTest`(Robolectric + `zh-rCN`:锁定态标题/解锁按钮、解锁后空状态与三个底部按钮);
  `VaultScreenTest` 保持纯状态断言;单测 289 全绿。
- **基线**:1658 处 / 61 文件 → **1427 处 / 59 文件**。

## 5.13 i18n 第四期 c-2（文件 Tab，2026-12-03，1.8.91）

- `ui/tabs/FileTabController.kt` 197 处中文文案 → `ctx.getString`；新增 113 条 `ft_*` 词条。
- 硬编码基线 1031 → 835 处（52 文件不变）。

## 5.14 i18n 第四期 c-3/c-4（2026-12-03，1.8.92）

- 脚本化迁移：24 个文件、269 处中文字面量 → `getString` / `ctx.getString`；新增 391 条词条（总计 1059）。
- 基线 835 → **625 处 / 48 文件**；`PlayerController`、`OfflineDownloader`、`TransferService`、`ThemeStore`、`BiometricGate`、`UploadService`、`PhotoBackup`、`PlaybackService`、`ScreenScaffold` 因上下文形态复杂回退到 main 版本待办。
- 剩余集中在上下文无关工具类与带插值文案（`AddLibrarySheet` 42、`SpaceActivity` 90、`CollectionsActivity` 35、`SharesActivity` 47 等）。

## 6. 相关文档

[ARCHITECTURE.md](ARCHITECTURE.md) · [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) · [DESIGN.md](../DESIGN.md) · [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) · [CHANGELOG.md](../CHANGELOG.md)
