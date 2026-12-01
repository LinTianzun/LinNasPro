# Android 端渐进式现代化规划

> 制定日期：2026-11-28 ｜ 基线：Android 1.8.16（versionCode 25，包名 `com.linnaspro.app`）；**2026-11-30 复核：当前 1.8.36（versionCode 45）**
> 本文是 Android 端后续重构的**独立规划文档**。原方案见 `.zcode/plans/plan-sess_bbbc4882-…md` 的 Track 2（已部分完成）；本文按**当前代码实际状态**重排剩余工作。当前状态见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)，整体优化地图见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)。

## 0. 一句话结论

三阶段原计划只走完一半：**纯逻辑状态机已抽出（Phase A 的 A1~A2d）、Compose 地基与六主题映射已落地（Phase B1）、Tab 状态与 ViewModel 已接入（A3a）**，并已按 Tab 拆出媒体与传输两个控制器（A3b 进行中），但"剩下两个 Tab 的拆分"与"SessionsActivity Compose 试点"未做，Phase C 未开始。**2026-11-30 复核：1.8.17–1.8.30 主要交付产品功能（设备管理、告警、存储分析、正文搜索、合集、对话空间、保险箱批量与下载目录等），结构欠账未减少**——`MainActivity` 因新入口回涨到 2222 行，下一步仍是把文件 / 设置两个 Tab 拆开，再扩 Compose 试点，最后按需要升级基础设施。

## 1. 现状盘点（对照原计划）

| 原计划项 | 状态 | 证据 |
|---|---|---|
| A1 依赖 + 仓库层 + 连接状态机 | ✅ 完成 | `data/NasRepository.kt`、`domain/ConnectionStateMachine.kt` |
| A2a 传输行装配 / A2b 媒体文件夹 / A2c 文件路径 / A2d 设置页 | ✅ 完成 | `transfer/UploadRows.kt`、`domain/{MediaFolderState,BrowsePathState,SettingsState}.kt`，共 4 个纯状态类 |
| **A3 按 4 Tab 拆 MainActivity（TabController + ViewModel/StateFlow）** | 🚧 进行中（A3a ✅ / A3b 媒体·传输·设置 ✅ / A3c 待做） | A3a：`domain/TabState.kt` + `ui/MainViewModel.kt` + `TabStateTest`（10 例）；A3b：`ui/tabs/{TabHost,MediaTabController,TransferTabController,SettingsTabController}.kt` 共 ~1500 行搬出；`MainActivity.kt` 在 1.8.23 为 1998 行，1.8.24–1.8.30 新增入口后为 2222 行，本次拆出设置 Tab 后为 **1781 行** |
| B1 Compose BOM + 六主题映射 + 试点 | ✅ 完成 | `compose/LinNasComposeTheme.kt`（显式表）、`LinNasTheme.kt`（运行时解析 XML 属性）、`WolActivity`（唯一 Compose 页） |
| **B2 SessionsActivity 试点 / B3 新页面一律 Compose** | ❌ 未做 | 其余 14 个 Activity 仍是 XML + `ScreenScaffold` 代码动态视图 |
| C1 Player Compose 化 / C2 Room / C3 Hilt | ❌ 未开始 | 无 Room / DataStore 依赖；本地存储为 20+ 处散落的 `SharedPreferences` |

代码规模（Kotlin 源文件，按行数）：

```
1781  MainActivity.kt        1966  PlayerActivity.kt
1482  LinNasClient.kt         1202  VaultActivity.kt
 998  ScreenScaffold.kt        632  SpaceActivity.kt
 611  ImageActivity.kt        607  OfflineDownloader.kt
```
（2026-11-30 实测；共 65 个 Kotlin 源文件。上次盘点为 1998 / 1809 / 1078 / 1077 / 676 / 642 / 469 / 468。）

本地存储调用点：`MainActivity` 24 处、`LoginActivity` 24 处、`PlayerActivity` 18 处、`Models` 14 处——Room 化的主要工作面。

## 2. 三波路线图

```
波次 1 · 走完 Phase A          波次 2 · Phase B 剩余         波次 3 · Phase C（可选）
拆 MainActivity（2537→1781 行）     SessionsActivity 试点         Player Compose / Room / Hilt
  A3a ViewModel + Tab 状态 ✅     B2 列表+吊销对话框重写         C1 PlayerActivity（最难）
  A3b 4 个 TabController(3/4)    B3 新页面一律 Compose          C2 20+ 处 SharedPreferences → Room
  A3c 视图绑定与轮询收敛         沉淀 Compose 组件库             C3 Hilt 注入仓库层
  目标 < 800 行                 旧页面只修不改、不回退           按需，不必一次做完
```

### 波次 1：走完 Phase A —— 拆 MainActivity（最高优先，风险最高）

 MainActivity 是 4 Tab 共用的巨型 Activity，所有状态（当前 tab、连接、列表筛选、下载）都靠散字段 + `findViewById` 直接读写。已抽出的 5 个纯状态类为此提供了良好基础。

- **A3a 引入 `MainViewModel` + Tab 状态** —— ✅ 已完成（2026-11-28）
  - 新增 `domain/TabState.kt`：`Tab` 枚举（`inOrder` 固定顺序、`fromId` 按 R.id 反查）+ `TabViewState`（4 个 page 可见性、FAB 可见性、是否轮询）+ `TabState`（`select`/`restore`）。
  - 新增 `ui/MainViewModel.kt`：工程内首个 `ViewModel` + `StateFlow`，包装 `TabState`；`currentTab` 以只读属性对外。
  - `MainActivity`：`mainVm by viewModels()`；`currentTab` 由散字段改为**只读属性**（`Tab` → `R.id.tab_*` 映射）；`setupBottomNav` 改走 `mainVm.select(tab, canWrite())`，用 `TabViewState` 统一写 4 个 page 与 FAB 的 visibility；`UiPrefs.lastTab` 持久化行为不变。
  - 单测：`TabStateTest`（10 例）覆盖顺序、反查、FAB、轮询、单一 page 可见、select/restore。全工程 JVM 单测 **103 例全绿**。
  - 顺带修复：`buildFeatures` 补 `buildConfig = true`（`LinNasClient` 的 UA 拦截器需要 `BuildConfig.VERSION_NAME`）。
- **A3b 4 个 TabController** —— 🚧 进行中（媒体 / 传输 / 设置已完成，文件待做）
  - 新增 `ui/tabs/TabHost.kt`：控制器与宿主之间的契约，只暴露**跨 Tab 复用**的能力（`context` / `client` / `launch` / `toast` / `dp` / `canWrite` / `selectTab` / `showDownloadDirDialog` / `openOfflineGallery` / `playlistFor` / `findSubtitle` / `startPlayer`，以及为拆文件 / 设置 Tab 扩充的 `libs` / `disks` / `serverVersion` / `currentPath` / `currentLibReadOnly` / `showDirPicker` / `vaultMove` / `startDownload` / `toggleOffline` / `enqueueUpload` / `refreshTransfers`）。控制器只依赖接口，不依赖 MainActivity 具体类型。
  - 新增 `ui/tabs/MediaTabController.kt`（210 行）：媒体 Tab 的适配器 / 平铺与文件夹模式切换 / 类型切换 / 加载分页 / 打开条目全部搬入；`MediaFolderState` 纯状态类不动。
  - 新增 `ui/tabs/TransferTabController.kt`（461 行）：上传 / 离线缓存 / 下载三段渲染、行视图缓存（防进度条闪烁）、每秒轮询入口 `refresh()`、下载入队、打开、三种删除路径（SAF / FileProvider / 私有目录）、离线缓存的播放 / 另存 / 开关。
  - 新增 `ui/tabs/SettingsTabController.kt`（~800 行）：设置页全部搬入——`setupSettings`（含上传限速）、`bindSettings`、备份（`setupBackup` / `saveBackup` / `updateBackupStatus` / `showBackupRecords`）、用户与设备 / 主题（`setupTheme` / `themeCell`）、系统信息、发现 / 手动连接、Token / 退出登录、保险箱与目录选择经 `TabHost` 回调宿主、`ensureMediaPermission`、`showPcDirPicker`。`MainActivity` 侧新增 `settingsTab` 字段并在 `onCreate` 绑定，`onResume` / `setupBottomNav` / `handleBack` / 连接效果与登录后都改走 `settingsTab.*`。
  - `MainActivity` 相应瘦身 **2537 → 1998 → 1781 行**，只保留生命周期、连接状态机、导航分发与文件 Tab（设置 Tab 已全部搬出）。
  - 待做：`FileTabController`（最大一块：浏览 / 筛选 / 排序 / 搜索 / 批量操作 / 保险箱 / 目录选择 / 各类对话框）。
- **A3c 视图绑定与轮询收敛**：引入 ViewBinding（依赖已开启），替换散落的 `findViewById`；把每秒 `poller`（`:150-155`）也收进 TransferTabController（A3b 已把 `refreshTransfers` 搬过去，poller 目前仍在宿主）。
- **验收**：MainActivity < 800 行；`:app:testDebugUnitTest` + `:app:assembleDebug` 通过；**回归重点**：返回键三态（`handleBack`:404）、每秒传输轮询、会话失效重连（`onResume`:341-359）。

### 波次 2：Phase B 剩余 —— 扩 Compose 试点

- **B2 SessionsActivity Compose 重写**：第 2 个试点，验证"列表 + 吊销对话框"这类中等复杂度页面；数据走 `NasRepository`，主题走 `LinNasTheme`。
- **B3 规则与组件沉淀**：明确"新页面一律 Compose、旧页面只修不改不回退"；沉淀 Compose 组件库（按钮 / 卡片 / 列表行 / 对话框），与六主题 token 对齐。
- **验收**：2 个 Compose 页主题跟随六主题无漂移；真机回归（Android 7 / 14）。

### 波次 3：Phase C —— 基础设施升级（可选，按需）

- **C1 PlayerActivity Compose 化**：1809 行，最硬一块——ExoPlayer 桥接、手势、倍速 / 字幕 / 选集 / PiP、睡眠定时，建议最后做且保留原 PlayerView 作为兼容层。
- **C2 Room 化本地存储**：把收藏、播放进度、离线缓存、主题、会话等 20+ 处 `SharedPreferences` 收敛到 Room；与跨端契约（续播策略）联动。
- **C3 Hilt 注入**：仓库层 / ViewModel 依赖注入，配合 Room 的 Repository 注入。
- **验收**：仅在确有长期维护 / 多机型扩展需求时启动；每小步可独立回退。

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
| 波次 2 | B2 → B3 | 2 个 Compose 试点页 + 组件库 | 波次 1 完成 |
| 波次 3 | C1 → C2 → C3 | 播放器 Compose + 存储/注入升级 | 明确长期维护需求 |

每波以 `LINNASPRO_DATA` + 独立端口起副实例验证（`LINNAS_NO_AUTOSTART=1` 避免影响正在运行的 52780 正式实例）。

## 6. 相关文档

[ARCHITECTURE.md](ARCHITECTURE.md) · [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) · [DESIGN.md](../DESIGN.md) · [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) · [CHANGELOG.md](../CHANGELOG.md)
