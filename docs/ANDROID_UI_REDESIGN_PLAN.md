# LinNasPro Android —— 按 v4 原型改造方案（v3 · 已拍板 · 按 1.8.92 复核）

> **原型（仅作参考）**：[../web-redesign/04-原型/LinNasPro原型v4_android.html](../web-redesign/04-原型/LinNasPro原型v4_android.html)（575 行，5 Tab + 二级页，HTML 演示稿；只定视觉与信息「感觉」，数据/能力一律以本项目为准）
> **对象**：`android/`（Kotlin，当前 **1.8.92 / versionCode 101**，minSdk 24 / targetSdk 34，JDK 17）
> **范围**：只动 `android/`（+ 一份 `design/tokens.json` 的分类色）。`server/` / `web/` 不改
> **阶段**：方案 v3。v1 的 5 个待定项已由用户拍板（见下表）；v3 在此基础上补了一次 **1.8.54→1.8.92 复核**（§0.1：Compose 化/仓库层/i18n/守卫已落地，任务结构与工期修订为 7 PR ≈14.5 人日；配套设计见 [ANDROID_UI_DESIGN.md](ANDROID_UI_DESIGN.md)，按设计再 +0.5d 后合计 **15.0 人日**）；**仍不含代码**。
> **配套设计**：[ANDROID_UI_DESIGN.md](ANDROID_UI_DESIGN.md) —— 本项目原生界面设计（v5 设计稿 + `web-redesign/05-android-设计稿/` 预览 HTML）。HTML 原型只作参考，页面结构/文案/数据全部按本项目真实能力重做。

## 决策记录（2026-12-02 用户拍板）

| # | 议题 | 结论 | 对方案的影响 |
|---|---|---|---|
| D1 | 首页技术 | **Jetpack Compose** | 首页整页 Compose（复用已有 `LinNasTheme` 主题桥），不再走 XML Controller |
| D2 | 传输页数据源 | **只重排本地三区**（上传 / 下载 / 离线），**不接 `/api/tasks`** | P5 去掉 SSE/任务中心，工作量 ↓；原型「SSE 实时 · 支持跨端暂停」文案删掉 |
| D3 | 备份界面 | **拆出独立「备份与恢复」页**：相册备份整块从传输页迁走（含设备列表），服务端异地备份（admin）同页 | 新增 1 个 Activity 与 1 个 PR；传输页改为「摘要行一跳」 |
| D4 | 「我的」分组 | **8 组**（原型 7 组 + 「连接与服务器」；相册备份移出后原「传输与备份」改「传输与下载」） | 见 §3.4 分组表 |
| D5 | 无法实现的原型项 | **置灰「即将支持」+ 配额换成真实已用/总量** | 置灰项：新设备提醒 / 深色跟随系统 / 后台任务 / 帮助与反馈；**「语言」已由 1.8.86 实现中英切换 → 改为真实入口**（§0.1.2 第 9 条）；profile 卡用 `overview.totals` 展示存储池已用/总量 |
| — | 多对话空间 | **后续功能，本期不做** | 对话空间保持现有单收件箱；原型「家庭/项目组/旅行计划」三空间结构**不实现**，记入 v2 |

---

## 0.1 本轮复核（v3 · 2026-12-03）：1.8.54 → 1.8.92 之后的变化

> 复核对象：`android/` 当前 **1.8.92 / versionCode 101**（工作区 70 个文件未提交，分支 `feat/web-ia-v2`）。
> 原型已移到 `web-redesign/04-原型/LinNasPro原型v4_android.html`（与 v2 复核时内容一致：5 Tab、我的 7 组 23 项、媒体 4 段、文件页存储库卡）。
> **结论：方向不变，任务结构变了。** 1.8.55~1.8.92 这 38 个版本把「渲染层」「数据层」「文案层」都换代了：v2 里最大的换皮工作量（设置/文件/回收站/保险箱/播放器/管理页）已经落地，同时新增 i18n 与三条架构守卫——**净工期 15.5d → 14.5d，但每个 PR 的形状要改**（配套设计另 +0.5d，见 §6 注）。

### 0.1.1 这 38 个版本做了什么（与本方案相关）

| 能力 | 版本 | 现状（可核对） | 对 v2 的影响 |
|---|---|---|---|
| 设置页 Compose 化 | 1.8.69~1.8.72 | `ui/settings/SettingsHomeScreen.kt`(178)、`SettingsConnectionScreen.kt`(258)、`SettingsContentScreen.kt`(169，含 `SettingsAdminScreen`)、`SettingsAppearanceScreen.kt`(321)；`pageSettings` 只剩 ScrollView + 5 个 ComposeView | PR4「我的」由「XML 重排」改为「复用 row 组件 + 重排 IA」，并删除 4 个分类页 |
| 文件页 Compose 化 | 1.8.73~1.8.74 | `ui/files/FilesHeader.kt`(346) + `FilesList.kt`(443)；`pageFiles` = 4 个 ComposeView；列表/网格已是 Compose | PR1「文件页换皮」缩为「根视图库卡 + 页头动作」 |
| 其它页 Compose / 统一外壳 | 1.8.62~1.8.75 | 播放器整页（`ui/player/*` 4 文件）、回收站 `ui/trash/`、保险箱 `ui/vault/`、8 个管理页走 `ScreenScaffoldHost`；布局文件 19 → **12** | PR7 换皮只剩 5 Tab 外壳 + 媒体/传输两页表面 |
| 数据层收口 | 1.8.78 | 页面统一走 `NasRepository`（`TabHost.repo`）；`DataAccessGuardTest` 禁止 `ui/**` / `MainActivity` 直连 `LinNasClient` | PR2/3 的新接口必须挂到 `NasRepository` + `LinNasClient` |
| i18n | 1.8.82~1.8.92 | 词条 **1059** 条（zh + `values-en` 各一份）；硬编码中文基线 **625** 处；`I18nGuardTest` 双向守卫；语言切换在「设置 › 传输与外观 › 语言」 | 新页面文案全部双语；**「语言」不再是置灰项** |
| 质量线 | 1.8.79~1.8.81 | Lint 0 错误；Robolectric + Compose UI 测试（12 例，JVM 直接跑）；`ComposeDrawableGuardTest` 禁 `painterResource` 吃 shape/layer-list | 新 UI 必须补 Robolectric UI 测试；空态插图用 Compose 画 |

### 0.1.2 直接结论（按用途分组）

**变简单**

① **PR7 视觉 2.5d → 1d**：设置 4 页、文件页、回收站、保险箱、播放器已是 Compose + `ScreenUi`，不再重复换皮；只剩外壳视觉、媒体/传输表面、分类色 token、`DESIGN.md`（6→10 主题）。
② **PR3 备份与恢复 2d → 1.5d**：新页用 `ScreenScaffoldHost`（Compose 顶栏）+ `ScreenUi.row/card/keyValue` 或普通 Compose 搭，不必再手写 XML 布局；`ScreenUi` 的 row/card/keyValue 已覆盖「图标 + 主副标题 + 值/箭头」全部样式。
③ **PR5 传输 2d → 1.5d**：`UploadRows`/`TransferFormat`/`SpeedMeter`/`repo` 都已就位，只差归一模型、两段式排版、闪烁修复。
④ **PR4 我的 2.5d 不变**：4 个分类页的 row 组件可复用（登录/改口令/生物识别/主题/语言/上传限速不用重写），但 IA 重排、profile/存储卡、修改密码对话框、未读角标仍是新工作。

**变复杂**

⑤ **PR1 外壳 2d → 2.5d**：全局顶栏下线后，文件页页头要接住「刷新 + ⋯ 菜单（重新扫描/切换服务器/合集/收藏与最近/内容搜索/搜索历史/新建文件夹/筛选）」；文件页根视图要加「存储库卡 + 收藏/分享/回收站」；`lastTab` 迁移（现 4 Tab `Tab.fromId`）仍要做。
⑥ **PR6 媒体 1.5d → 2.5d**：媒体页仍是 XML（`MediaTabController` 244 行 + `item_media*` 3 个布局 + `AdapterDiffTest`），原型要 4 段 + 「全部」聚合 + 月分组 + 唱片卡 → 按 Compose 重写列表（沿用 `FilesList` 模式）比在 XML 上改更省。
⑦ **所有 PR 多一项 i18n**：新文案进 `values/strings.xml` + `values-en/strings.xml`（估 **260~340** 条），硬编码基线不得上升。
⑧ **新数据接口必须过仓库**并补守卫覆盖：`ui/home`、`ui/me`、`ui/backup` 都在 `DataAccessGuardTest` 扫描范围。

**已过时 / 需修订的拍板**

⑨ **D5「语言置灰」作废**：1.8.86 已支持中英切换 → 我的 › 外观与体验 › 语言改为**真实入口**（直接复用 `SettingsAppearanceScreen` 的 `languageLabelRes/normalizeLanguageTag` 与语言 Sheet）。
⑩ **「后台任务」原型项**：按 D2 不接 `/api/tasks` → 与「新设备提醒 / 深色跟随系统 / 帮助与反馈」同列置灰「即将支持」。
⑪ **设置 4 个分类页在 PR4 后消失**：内容并入我的 8 组；`btnSettingsBack` 文字链与 `showSettingsPage(1..4)` 一并删；二级页仍走独立 Activity（统一 `ScreenScaffoldHost` 的「← 标题」）。

**确认仍未做（v2 的活一个没少）**

- 5 Tab（现 4 Tab）、全局顶栏下线、首页、我的、备份与恢复页（视图仍在 `activity_main.xml:337-420`，逻辑在 `SettingsTabController.kt:567-706`，约 140 行）、修改密码 UI（`changeMyPassword` 客户端与仓库都有，无界面）、媒体 4 段/月分组/唱片卡、传输两段式与闪烁修复（`renderOffline` :163 / `renderDownloads` :233 仍每秒 `removeAllViews`）、我的「存储空间」卡（数据取 `overview.totals` + `libs`）。

### 0.1.3 工期重估

| PR | v2 | v3 | 变化原因 |
|---|---|---|---|
| PR1 外壳 + 文件页页头/根卡 | 2d | 2.5d | 顶栏 8 项菜单迁入文件页 header；根视图库卡 |
| PR2 首页 Compose | 3d | 3d | 组件现成，但新增 i18n 词条 + 4 种空/错/断网态 |
| PR3 备份与恢复 | 2d | 1.5d | `ScreenScaffold`/`ScreenUi` 复用 |
| PR4 我的 | 2.5d | 2.5d | 拆 4 页省下，但词条多 + 修改密码新 UI |
| PR5 传输 | 2d | 1.5d | 归一/格式化组件全在 |
| PR6 媒体 | 1.5d | 2.5d | 顺带从 XML 迁 Compose |
| PR7 视觉/i18n 收口 | 2.5d | 1d | 换皮已完成，只剩外壳视觉 + token + 文档 |
| **合计** | **15.5d** | **14.5d** | i18n 已折算进各 PR |

### 0.1.4 每个 PR 新增的固定门槛

- `:app:testDebugUnitTest`（纯函数单测 + 新增 Robolectric UI 测试）、`:app:assembleDebug`、`lintDebug` 零错误；
- `I18nGuardTest`（新文案 zh/en 双份、硬编码基线不升）、`DataAccessGuardTest`（页面不直连 client）、`ComposeDrawableGuardTest`（图标只 vector/bitmap）；
- `versionCode` **101 → 108**（7 次），每次 `release.ps1 -AndroidOnly` 出 APK；
- 同步 `CHANGELOG` / `PLAN` / `docs/DEVELOPMENT_STATUS.md`；`DESIGN.md` 修正（6→10 主题 + 分类色）。

---

## 0. 结论先行

| # | 结论 | 依据 |
|---|---|---|
| 1 | 原型 5 个一级 Tab（首页/文件/媒体/传输/我的），现状 4 个（文件/媒体/传输/设置）。真正**新增**的是「首页」和「备份与恢复」页，真正**重写**的是「我的」；文件/媒体/传输是换皮 + 局部重排 | `res/menu/nav_main.xml` 4 项 vs 原型 `#tabbar` 5 项 |
| 2 | 数据侧约 **90% 已就位**。首页所需 `/api/overview`（含 `totals`/`libs`/`index`/`devices`/`alerts`）、`/api/playback/recent`、`/api/backup/devices` 全部已有；客户端只需补 `overview()`/`backupStatus()`/`backupRunNow()`/`backupVerify()` 四个方法（`/api/tasks` 按 D2 不用）。**服务端 0 改动** | `server/routes.go` vs `data/NasRepository.kt` + `net/LinNasClient.kt` |
| 3 | 1.8.55~1.8.92 已把**换皮大头做完**：`activity_main.xml` 从 1892 行压到 **746 行 / 12 个布局**，设置 4 页、文件页、回收站、保险箱、播放器、8 个管理页都是 Compose。剩下的外壳活是「5 Tab + 顶栏下线 + 我的 8 组 + 文件页页头/根卡」，不是「重写全部 UI」 | §0.1、§1.1 |
| 4 | Compose 在工程里**已大面积落地**（36 个文件含 Compose，12 处 `ComposeView`）：`LinNasTheme` 运行时主题桥、`ScreenScaffold`/`ScreenUi`/`Sheet` 组件库、`FilesHeader`/`FilesList` 可作首页与媒体列表的模板；首页不引入新依赖 | `compose/LinNasTheme.kt`、`ScreenScaffold.kt`、`ui/settings/*`、`ui/files/*` |
| 5 | 视觉「神似不形似」：原型是 Web 语言（写死 `#4f6ef7`、`135deg` 渐变、投影、10~10.5sp 小字），Android 受 `DESIGN.md` + `design/tokens.json` 单一色源约束（10 主题、扁平无投影、字号 ≥11sp） | §4 |
| 6 | 原型**演示数据与真实能力的差异只剩 3 处**（多对话空间已定 v2；「我的配额 1.2TB」改 `overview.totals`；保险箱「密钥仅保存在本机内存」按真实命文案；「应用状态备份」不做）；**「语言」已由 1.8.86 实现 → 不再是差异项** | §0.1.2、§3.6、§9 |

**一句话**：7 个 PR、约 **15.0 人日**（其中 0.5 人日来自配套设计，见 §6 注）：外壳 + 文件页页头（P0）→ 首页 Compose（P1）→ 备份与恢复新页（P2）→ 我的（P3）→ 传输重排（P4）→ 媒体（P5）→ 视觉与 i18n 收口（P6）。每个 PR 都要过 i18n 与三条架构守卫，`versionCode` 101 → 108。

---

## 1. 现状盘点

### 1.1 代码与结构

| 项 | 现状 | 说明 |
|---|---|---|
| 主入口 | `MainActivity.kt` **641 行**（`@AndroidEntryPoint`，实现 `TabHost`） | 薄壳：绑 4 个 TabController、底部导航、返回键、扫码/上传选择器 |
| Tab 控制器 | `ui/tabs/`：`FileTabController` **1353**、`SettingsTabController` **813**、`TransferTabController` **544**、`MediaTabController` **244** | 经 `TabHost` 接口与宿主解耦；`TabHost` 已暴露 `repo: NasRepository`（页面读写走仓库层） |
| Tab 状态机 | `domain/TabState.kt`：`Tab{Files,Media,Transfers,Settings}` + `TabViewState` + `TabState.select/restore` | 纯 JVM 可测，`TabStateTest` 覆盖 |
| 主布局 | `res/layout/activity_main.xml` **746 行 / 12 个布局**（1.8.6x 起 Compose 化后从 1892 行压缩） | 全局顶栏 + 4 个 `page*` + `bottomNav` + `fabUpload`；`pageFiles`/`pageSettings` 已基本只剩 `ComposeView` |
| 二级页 | **19 个 Activity**（其中 8 个管理页走 `ScreenScaffoldHost`，回收站/保险箱/播放器/设置子屏为 Compose） | 独立 Activity 栈，不受 Tab 结构影响 |
| 传输数据源 | `UploadService.progress`（`ConcurrentHashMap<String,Task>`，Task 含 `uri/name/size/sent/state/id`）、`OfflineStore.all(ctx)`（`Item` 含 `vpath/name/size/bytes/status/percent/speedBps`）、`TransferStore`（下载 `Item`：`id/title/fileName/kind/total/done/state/speedBps`） | 三源字段不同，需归一（§3.5） |
| 格式化 | `TransferFormat.size/speed/progress/progressWithSpeed`；`transfer/UploadRows.build(...)` → `UploadRowUi`（状态文案/进度/动作标签，已单测）；`SpeedMeter` | 传输重排直接复用 |
| 备份能力 | `backup/PhotoBackup.kt`：`BackupConfig`（enabled/dir/wifiOnly/lastResult/uploadedKeys…）、`PhotoBackupScheduler`、`BackupCommandScheduler`；UI 绑定在 `SettingsTabController.setupBackup/saveBackup/updateBackupStatus/showBackupRecords/renderBackupRecords/ensureMediaPermission`（**567–706 行，约 140 行**），视图 id 仍在 `pageTransfers` | 「备份 UI 在设置控制器、视图在传输页」这个错位正是本次要拆掉的 |
| Compose 现状 | 36 个文件含 Compose：`compose/LinNasTheme.kt`（运行时从 XML 主题属性解析 10 套主题）、`ui/settings/` 4 屏（Home/Connection/Content+Admin/Appearance）、`ui/files/FilesHeader.kt` + `FilesList.kt`、`ui/player/*`、`ui/trash/`、`ui/vault/`、`ui/compose/{LinNasComponents,ScreenScaffoldHost}`、`ScreenScaffold.kt`（legacy 基类 + `ScreenUi` + `Sheet`） | 首页直接沿用这套模式；新页用 `ScreenScaffold` 或 `ScreenScaffoldHost`，不要再用 legacy `ScreenScaffold`（它直连 client） |
| 依赖 | `compose-bom 2024.09.03`、`material3`、`activity-compose 1.9.2`、`viewBinding=true`、`compose=true` | **无** `material-icons-extended`、**无** `lifecycle-runtime-compose` → 图标用 `painterResource(R.drawable.ic_*)`，状态用 `StateFlow.collectAsState()`（compose-runtime 自带） |
| 设计系统 | `DESIGN.md` + `design/tokens.json`（唯一色源）+ `scripts/gen-tokens.mjs`（生成 `res/values/colors.xml`、`web/src/styles/tokens.css`、`compose/LinNasComposeTheme.kt`，CI `design-tokens` 挡漂移） | `tokens.androidOnly` 的键会被原样生成进 `colors.xml`（scrim_ 除外）→ 加分类色**不用改生成器** |
| 主题切换 | `SettingsTabController.kt:793` → `Activity.recreate()` | Compose 首页随 Activity 重建自动换主题，无需额外机制 |
| i18n | **1059 条**词条（`values/strings.xml` + `values-en/strings.xml`）；硬编码中文基线 **625** 处；`I18nGuardTest` 双向守卫；语言切换在「设置 › 传输与外观 › 语言」（1.8.86） | 新页面文案必须双语；硬编码基线不得上升 |
| 测试与守卫 | **51 个 `*Test.kt`**：纯 JVM 单测 + Robolectric/Compose UI 测试 12 例 + `architecture/{I18nGuardTest,DataAccessGuardTest,ComposeDrawableGuardTest}`；Lint 0 错误 | 新逻辑补纯函数单测；新 UI 补 Robolectric UI 测试 |

### 1.2 现状问题（已有评审结论，本次一并解决）

`docs/UI_POLISH_PLAN.md`（2026-11-30，基于实拍）：

- **A1 顶栏层级冗余（高）**：全局「LinNasPro + 剩余空间」，设置子页又叠「设置 + 副标题 + ← 返回设置」文字链。→ P0 下线全局顶栏，P3 消灭二级页层级。
- **A2 文件页留白失衡（高）**：存储库胶囊到排序行之间大片空白。→ P1 前先做文件页换皮（P0 内顺带）。
- **A4 媒体两级分段重复（中）**：「视频/图片/音乐」+「全部/文件夹」两层 pill。→ P5。
- **A5 设置子页文字链返回**：折叠分组后该层级整体消失。→ P3。

---

## 2. 原型 → 现有实现映射

### 2.1 外壳

```
[原型]  底部 5 Tab：首页 · 文件 · 媒体 · 传输 · 我的（64dp，图标 21dp + 10.5sp 标签）
[现状]  底部 4 Tab：文件 · 媒体 · 传输 · 设置（BottomNavigationView）

[原型]  无全局顶栏；每页自带 header（首页 = hero 渐变卡；其它页 = 标题 + 副标题）
[现状]  全局顶栏：LinNasPro / 剩余空间 / 连接胶囊 / 刷新 / 更多菜单

[原型]  二级页隐藏 TabBar，顶部「← + 标题」   ≈ 现状 Activity 栈（方向一致）
```

### 2.2 页面级映射

| 原型页 | 现有实现 | 动作 |
|---|---|---|
| **首页** | 无 | **新建**：Compose 整页（`ui/home/`） |
| **文件** | `pageFiles` + `FileTabController`（根态/浏览/搜索/多选/筛选齐全） | **换皮**：标题+搜索上移、去掉双层胶囊、卡片化；逻辑不动 |
| **媒体** | `pageMedia` + `MediaTabController`（类型 3 段 + 模式 2 段 + 3 个 `item_media*` 布局） | **重排**：类型 4 段（含「全部」），模式下沉为右上视图按钮；列表顺带迁 Compose（PR6） |
| **传输** | `pageTransfers` + `TransferTabController`（上传/下载/离线三区 + 相册备份设置整块） | **重排**：进行中/已完成两段；相册备份整块**迁出**，页首留摘要行一跳 |
| **我的** | `pageSettings` + `SettingsTabController`（4 分类 → 4 个**已 Compose 化**的子屏 + 文字链返回） | **重写**：Compose 8 组折叠 + profile/存储卡，「备份与恢复」新入口；4 个子屏改内嵌复用并删除分类页 |
| 二级：隐私保险箱 | `VaultActivity`（全功能） | 复用，仅换皮 + 文案按真实实现 |
| 二级：对话空间 | `SpaceActivity`（**单账号私人收件箱**，Web↔Android） | 复用，**不做多空间**（D-多空间 v2） |
| 二级：备份与恢复 | **无**（备份 UI 散在传输页视图 + 设置控制器逻辑） | **新建** `BackupActivity`：照片备份（所有人）+ 异地备份（admin）+ 设备列表 |
| 二级：照片备份设备 | 无独立页（记录在设置页 Sheet 里） | **并入**「备份与恢复」页，不单独建页 |
| 二级：照片 / 视频 | 媒体页内 | 新建两个二级页（或媒体页内分段 + 返回栈，见 D6） |
| Toast | `toast()` | 复用 |

### 2.3 「入口不得丢失」清单

现有 `SettingsTabController.setupSettings()` 绑定 20 个按钮 + 顶栏溢出菜单 8 项；改造后每项必须有明确落点（迁移说明书「已实现能力不得删除」）。

| 现有入口 | 现在位置 | 新落点 |
|---|---|---|
| 扫码连接 / 手动连接 / 更换访问口令 | 设置 › 连接与账号 | 我的 › **连接与服务器** |
| 服务器信息 / 系统信息 | 设置 › 连接与账号 | 我的 › 连接与服务器 › 服务器信息 |
| 登录 / 退出登录 | 设置 › 连接与账号 | 我的（profile 卡）+ 底部退出按钮 |
| 设备管理（已登录设备） | 设置 › 管理与维护 | 我的 › 账号与安全 › 已登录设备 |
| 用户管理（admin） | 设置 › 管理与维护 | 我的 › 账号与安全 › 用户管理 |
| 操作日志（admin） | 设置 › 管理与维护 | 我的 › 数据安全 › 操作日志 |
| 活跃会话 | 设置 › 管理与维护 | 我的 › 账号与安全 › 活跃会话 |
| 存储库管理 | 设置 › 管理与维护 | 我的 › 存储管理 › 存储库管理 |
| 存储空间分析 | 设置 › 内容与服务 | 我的 › 存储管理 › 存储空间分析 |
| 校验巡检 / 维护 | 设置 › 管理与维护 | 我的 › 存储管理 › 校验巡检 |
| 上传限速 | 设置 › 传输与外观 | 我的 › 传输与下载 › 上传限速 |
| **相册备份设置**（开关/目录/仅 Wi-Fi/保存/立即备份/状态/记录/设备） | **传输页顶部视图 + 设置控制器逻辑** | **我的 › 数据安全 › 备份与恢复**（整块迁入） |
| 下载保存位置（SAF） | 传输页 | 我的 › 传输与下载 › 下载保存位置 |
| 离线缓存 | 传输页 | 我的 › 传输与下载 › 离线缓存 |
| 保险箱 | 设置 › 内容与服务 | 我的 › 个人 › 隐私保险箱 |
| 对话空间（含未读角标、通知开关） | 设置 › 内容与服务 | 我的 › 个人 › 对话空间 |
| 合集 | 顶栏「更多」 | 文件页顶栏「更多」保留 + 我的 › 存储管理 › 合集 |
| 回收站 | 设置 › 内容与服务 | 文件页根态一组（原型即如此）+ 我的 › 存储管理 |
| 分享链接 | 设置 › 内容与服务 | 我的 › 数据安全 › 分享链接 |
| 主题（10 套） | 设置 › 传输与外观 | 我的 › 外观与体验 › 主题 |
| 生物识别登录 | 设置首页行 | 我的 › 账号与安全 › 生物识别登录 |
| 检查更新 / 关于版本 | 设置 › 管理与维护 | 我的 › 关于 › 检查更新 |
| WoL 网络唤醒 | 设置 › 管理与维护 | 我的 › 连接与服务器 › 网络唤醒 |
| 文件页 FAB / 新建文件夹 / 筛选 / 搜索历史 | 文件页 | 不变 |

> 权限：用户管理 / 操作日志 / 校验巡检 / 备份与恢复的「异地备份」区仅 admin；`viewer` 隐藏所有写入口（沿用 `TabHost.canWrite()` + 会话角色）。

---

## 3. 页面改造清单（按实施顺序）

### 3.1 P0 外壳（其它都依赖它）

1. **底部导航 4 → 5**：`res/menu/nav_main.xml` 加 `tab_home`（新 `ic_home.xml`），`tab_settings`→`tab_me`（文案「我的」，新 `ic_person.xml`）；`BottomNavigationView` 显式 `app:labelVisibilityMode="labeled"`（5 项 shifted 模式可能吞标签，中文默认 2 字不会截断）。
2. **Tab 状态机扩到 5**：`domain/TabState.kt` 的 `Tab` 加 `Home`，`TabViewState` 加 `showHome`，`Tab.inOrder`/`fromId` 同步；`UiPrefs.lastTab` 存的是 `R.id` int → 新增纯函数 `migrateLegacy(id: Int): Tab?`（旧 4 值可映射，未知值回退 `Home`）+ 单测。
3. **去掉全局顶栏**：从 `activity_main.xml` 移除标题 / `diskInfo` / `connChip`·`connDot`·`connText` / `btnRefresh` / `btnMenu` 整行；连接状态与剩余空间由首页 hero 承担，各页 header 自带刷新；`btnMenu` 的 8 项按 §2.3 归位（不能静默消失）。`MainActivity` 里对应的 `setConnection()`、刷新、`showTopMenu()` 一并迁移（连接状态保留到 `MainViewModel`，供各页 header 用）。
4. **布局拆分**：`activity_main.xml` 里新增两个容器 `pageHome` 与 `pageMe`（各自一个 `ComposeView`，见 §3.2/§3.4）；`pageHome`/`pageMe` 各自 ≤300 行；红线「`activity_main.xml` 不再增长（当前 **746 行**，上限 **800 行**）」。
5. **文件页顺带换皮（A2）**：`FilesHeader`/`FilesList` 已是 Compose，本项改为：① 页头补「刷新 + ⋯ 更多」，承接原全局顶栏 8 项（重新扫描/切换服务器/合集/收藏与最近/内容搜索/搜索历史/新建文件夹/筛选）；② 根视图加「存储库卡（`libs`）+ 收藏/分享/回收站一组」；③ 去掉存储库胶囊与排序行之间的空白。`BrowsePathState`/搜索/多选逻辑不动。
6. **保留**：页面切换动效（`animatePageIn` + `UiMotion`）、FAB 仅文件页且 `canWrite`、返回键三态、`lastTab` 恢复。

**验收**：5 Tab 可点；杀进程恢复上次 Tab（含旧值迁移）；顶栏下线后每页仍能刷新/进「更多」；`testDebugUnitTest + assembleDebug` 通过。

### 3.2 P1 首页（新页，Compose）

**技术落地**（零新增依赖）

| 项 | 做法 |
|---|---|
| 宿主 | `activity_main.xml` 页面栈加 `<androidx.compose.ui.platform.ComposeView android:id="@+id/composeHome"/>`；`MainActivity.onCreate` 里 `composeHome.setContent { LinNasTheme { HomeScreen(state, actions) } }`；页面可见性沿用 `TabViewState.showHome` 的 `visibility` |
| 主题 | 直接 `LinNasTheme {}`（`compose/LinNasTheme.kt` 运行时读 `lInk/lSurface/…` 语义 attr），10 套主题自动跟随；主题切换走 Activity `recreate()`，无需额外处理 |
| 状态 | `ui/home/HomeViewModel.kt`（`@HiltViewModel`，注入 `LinNasClient`/`NasRepository`）暴露 `StateFlow<HomeUiState>`；`HomeScreen` 用 `collectAsState()`（compose-runtime 自带，不引 lifecycle-runtime-compose） |
| 聚合 | `domain/HomeAggregator.kt` 纯函数：输入 `overview` 摘要 + `backupDevices` + `playbackRecent` + 本地 `recent` + `me` → `HomeUiState`；**单源失败只影响对应卡片**，整体不空白；JVM 单测 |
| 图标 | 无 `material-icons-extended` → `painterResource(R.drawable.ic_*)` 复用现有矢量图 |
| 组件 | 复用 `ui/compose/LinNasComponents.kt`（SectionHeader/EmptyState/ConfirmDialog/ScreenTopBar），新增首页专用组件（§4.3） |
| 刷新 | MainActivity `onResume` 且 `Tab==Home` → `vm.onVisible()`；切走 / `onPause` → `vm.onHidden()`；30s 节流 + 下拉刷新；**不在前台不发请求** |

**布局（自上而下）**

| 区块 | 内容 | 数据源 | 空/异常态 |
|---|---|---|---|
| hero 卡 | 连接胶囊（在线/离线）+ 服务端版本；时段问候 + 用户名；存储「已用 X / 共 Y · 可用 Z」+ **每库一段双色条**（`libs[]`）；三统计（已索引文件 `index.fileCount` / 进行中任务 / 备份设备正常） | `overview.libs/totals/index` + 本地三源运行数 + `backupDevices` | 未连接：hero 变「未连接 · 点此连接」直达发现页 |
| 快捷宫格 | 8 个：文件 / 媒体 / 传输 / 保险箱 / 对话 / 备份 / 设备 / 照片 | 本地跳转（`selectTab` / `startActivity`） | 无 |
| 传输中心 | 最多 3 行（类型图标、名称、进度条、速率 + 剩余时间） | `UploadService.progress` + `OfflineStore` + `TransferStore`（与 P4 同一归一模型） | 「暂无进行中的任务」+「去传输页 ›」 |
| 照片备份 | 最多 3 台设备（名称、上次时间/张数、健康标签）+「管理 ›」→ `BackupActivity` | `backupDevices()` | 未开启 → 「开启相册备份」引导 |
| 继续观看 | 2 条（封面渐变占位 + 标题 + 分辨率/时长 + 进度条） | `playbackRecent(5)` 过滤视频 | 隐藏整段 |
| 最近文件 | 3 条（类型图标 + 名称 + 时间 + 大小） | **本地 Room `recent` 表**（`RecentDao`，已有） | 「还没有最近文件」 |

**实现要点**

- `HomeUiState` 分四态：`Loading`（骨架屏，首帧 <300ms）/ `Content` / `Partial`（部分卡片降级，带重试）/ `Disconnected`。
- 时间问候与格式化（MB/GB、ETA、相对时间）全部放 `HomeAggregator`，不写在 Composable 里 → 全部可单测。
- 首页不做大图（继续观看封面用渐变占位），避免 6 个区块同时拉图。

**验收**：断网 / 未连接 / 已连接空库 / 部分接口失败 / 大字号 5 种情形正确；不在前台不发请求；`HomeAggregatorTest` ≥15 例。

### 3.3 P2 备份与恢复（新页，承接迁移）

现状错位：备份的**视图**在 `pageTransfers`（`swBackup`/`swWifi`/`etBackupDir`/`btnBackupDir`/`backupStatus`/`btnSaveBackup`/`btnBackupNow`），**逻辑**在 `SettingsTabController.kt:567-706`（`setupBackup`/`saveBackup`/`updateBackupStatus`/`showBackupRecords`/`renderBackupRecords`/`ensureMediaPermission`，约 140 行）。本次整块迁入新页。

**新文件** `backup/BackupActivity.kt` + `ui/backup/BackupScreen.kt`（Compose）。外壳用 `ScreenScaffoldHost(title, actions, onBack) { ... }`（1.8.66 起 8 个管理页同款，Compose 顶栏「← + 标题」），内容用 `LinNasTheme` 下的普通 Compose；**不要**继承 legacy `abstract class ScreenScaffold`（它直连 `LinNasProClient`，与 1.8.78 的仓库层收口冲突）。

| 区块 | 面向 | 内容 |
|---|---|---|
| A. 照片备份（本机 → 服务器） | 所有人 | 开关 `swBackup`；目标目录（`btnBackupDir` → 目录选择器，也支持手输）；仅 Wi-Fi `swWifi`；保存 `btnSaveBackup`；立即备份 `btnBackupNow`（→ `PhotoBackupScheduler.runNow`）；状态行「上次 X · 累计 N 张 · 详情 ›」；**多设备状态**（`backupDevices()`：名称/是否开启/上次运行/结果）；已备份记录 Sheet（`BackupConfig.uploadedNames` + 「清空记录」→ `backupSave(clearKeys=true)`） |
| B. 服务器异地备份（admin） | 仅 admin | `GET /api/system/backup/status`：`enabled`/`target`/`intervalHours`/`keep`/`hasPassword`/`running`/`health`(`ok|failed|stale|disabled|unconfigured|idle`)/`lastRun{ok,files,bytes,encrypted,startedAt,finishedAt,file,error}`/`nextRunAt`/`archiveCount`/`archiveBytes`；按钮「立即备份」`POST /api/system/backup/run`、「校验归档」`POST /api/system/backup/verify`（返回 `checked`/`ok`/`mismatches[]`） |

**迁移要点**

- 目录选择器：把 `MainActivity.showDirPicker` 抽成共享 `DirPicker.kt`（`registerForActivityResult(OpenDocumentTree)`），`MainActivity` 与 `BackupActivity` 共用。
- 运行时权限：`ensureMediaPermission()` 原样迁入（≥33 `READ_MEDIA_IMAGES/VIDEO`，否则 `READ_EXTERNAL_STORAGE`），`BackupActivity` 自持 `permLauncher`。
- 保持上报：`backupReport(enabled, wifiOnly, dir, result, keys, lastTs)` 照旧，Web 设备页可见性不变。
- `BackupConfig` / `PhotoBackupScheduler` / `BackupCommandScheduler` 一律不动（只换调用方）。
- `SettingsTabController` 删除 `setupBackup/saveBackup/showBackupRecords/renderBackupRecords/ensureMediaPermission` 与对应视图 id；`pageTransfers` 里删掉备份卡片，改成一行摘要（§3.5）。

**验收**：开关/目录/仅 Wi-Fi 保存后与服务端 `backupPrefs` 一致；立即备份能触发；记录 Sheet 与「清空记录」正常；非 admin 看不到 B 区；传输页摘要行能一跳进入。

### 3.4 P3 我的（重写设置页）

- 新文件 `ui/me/MeScreen.kt`（Compose，宿主是 `activity_main.xml` 的 `pageMe` 里那个 `ComposeView`）+ `MeMenuState.kt`（分组/权限/折叠纯逻辑）。**可复用的现成件**：`SettingsHomeScreen` 的 `SettingsCard`/`CategoryRow`、`SettingsAppearanceScreen` 的主题网格与语言 Sheet（`languageTag`/`languageLabelRes`/`normalizeLanguageTag`）、`SettingsConnectionScreen` 的登录/连接行。`SettingsTabController` 瘦身为「数据 + 回调提供者」，不要复制逻辑。
- **顶部 profile 卡**（渐变 hero，与首页同色系）：头像首字 + 用户名 + `角色 · 服务器名`；下行三统计：**存储池已用/总量**（`overview.totals.bytes`+`totalMB`，即 D5 的「配额」替代）、已索引文件、在线设备（`overview.devices`）。**存储卡**：每库一段进度（`libs[]`：name/used/total/offline）。
- **8 组折叠**（默认展开「个人」「数据安全」，其余折叠；折叠态存 `UiPrefs`）：

| # | 分组 | 条目 |
|---|---|---|
| 1 | 个人 | 对话空间（未读角标）/ 隐私保险箱 |
| 2 | 数据安全 | **备份与恢复** / 分享链接 / 操作日志（admin） |
| 3 | 存储管理 | 存储库管理 / 存储空间分析 / 校验巡检 / 合集 / 后台任务（置灰·D2 不接 `/api/tasks`） |
| 4 | 账号与安全 | 修改密码（**新增 UI**，复用已有 `changePassword()`）/ 活跃会话 / 已登录设备 / 用户管理（admin）/ 生物识别登录 / 新设备提醒（置灰·即将支持） |
| 5 | 传输与下载 | 下载保存位置 / 离线缓存 / 上传限速 |
| 6 | 外观与体验 | 主题（10 套）/ 语言（**真实入口**，复用 1.8.86 的中英切换）/ 深色模式跟随系统（置灰） |
| 7 | 连接与服务器 | 扫码连接 / 手动连接 / 访问口令 / 服务器信息 / 网络唤醒 |
| 8 | 关于 | 检查更新 / 关于 LinNasPro / 帮助与反馈（置灰） |

- 底部：「退出登录」独立的危险色按钮（原型样式）。
- **置灰项统一样式**：`textDim` + 右侧「即将支持」小标签 + 点击 toast，不跳转。
- 删 `btnSettingsBack` 文字链、`pageSettings` 的 ScrollView 与 4 个分类页容器（`settingsPageConnection/Content/Admin/Appearance`）以及 `SettingsTabController.showSettingsPage(1..4)`；4 个 Compose 设置屏保留为复用件（改由 MeScreen 内嵌或独立 Activity 承载，二选一在 PR4 定）。

**验收**：§2.3 的 24 项逐条可达；三角色切换可见项正确；折叠态重启保留；置灰项点击只出 toast；语言切换即时生效且重启保持；`MeMenuStateTest` ≥10 例。

### 3.5 P4 传输页重排（本地三区，不接 /api/tasks）

**结构**（原型布局，D2 定案）

```
副标题：本机上传统计（删掉「SSE 实时 · 支持跨端暂停」）
① 相册备份摘要行：开关状态 · 上次结果 · 累计 N 张 ·  ›   → BackupActivity
② 进行中（N）：上传 / 下载 / 离线三类混排，最多不限
③ 已完成（N）：合并三类已完成/失败，上限 50 条 + 「清空已完成」
④ 空态：EmptyState
```

**统一行模型** `transfer/TransferRowModel.kt`（纯函数 + 单测）

```kotlin
enum class TransferKind { UPLOAD, DOWNLOAD, OFFLINE }
data class TransferRow(
    val kind: TransferKind, val id: String, val name: String,
    val done: Long, val total: Long, val state: RowState,   // RUNNING/PAUSED/QUEUED/DONE/FAILED
    val speedBps: Long, val etaSec: Long,
    val canPause: Boolean, val canResume: Boolean, val canCancel: Boolean, val canOpen: Boolean,
)
fun build(uploads, downloads, offline, nowMs): List<TransferRow>
fun split(rows: List<TransferRow>): Pair<List<TransferRow>, List<TransferRow>>  // 进行中 / 已完成
```

- 归一化：`UploadService.ST_QUEUED/RUNNING/PAUSED/DONE/失败*`、`OfflineStore.status`、`TransferStore.state` → 5 个 `RowState`；状态文案统一（去掉「上传中…」这类各写一套的重复）。
- 剩余时间：新增 `TransferFormat.eta(sec)` → 「剩余 1 分 20 秒」/「计算中」；`etaSec = (total-done)/speedBps`（`speedBps<=0` 时显示「计算中」）。
- 排序：进行中 `RUNNING > QUEUED > PAUSED > FAILED`；已完成按 `updatedAt/createdAt` 倒序。
- **修闪烁**：`renderOffline`（`TransferTabController.kt:163`）与 `renderDownloads`（`:233`）现在每秒 `removeAllViews` + 重建，改成与 `renderUploads`（`:99-159`，1.8.1 已修）相同的 keyed map 复用（`uploadViews` 那套）。
- 每行操作保持现有能力：上传 暂停/继续/取消/移除；下载 打开文件/删除；离线 播放/导出到下载目录/删除（`openTransferFile`/`playOffline`/`exportOffline` 原样保留）。
- 下载目录按钮从传输页移走（去我的 › 传输与下载），`setDownloadDir` 视图随迁。

**验收**：三类任务混排状态正确；暂停/继续/取消/移除生效；已完成清空生效；轮询 1s 不闪烁（对比录屏）；`TransferRowModelTest` ≥12 例。

### 3.6 P5 媒体重排

- 类型分段 3 → 4：**全部 / 照片 / 视频 / 音乐**；「全部」页 = 继续观看 + 最近照片网格（`media("image",0,9)`）+「更多」。
- 视图模式（列表 / 文件夹分组）从第二层 pill 改为右上角图标切换（解决 A4）。
- 照片按月分组吸顶标题（`/api/media` 已返回 `takenTime`）；新增纯状态 `MediaTimelineState`（可单测）。
- 音乐：唱片卡（复用全局播放器链路 `PlayerActivity`）+ 播放列表 3 首。
- 视频卡：16:9 封面 + 时长角标（Coil `thumbUrl`）。

### 3.7 P6 视觉组件与二级页换皮

| 组件 | 侧 | 来源/去向 |
|---|---|---|
| `HeroCard`（渐变 + 存储条 + 三统计） | Compose | 首页 + 我的 profile 卡共用 |
| `StatPill`、`QuickTile`、`TaskRow`、`DeviceRow`、`MediaListRow`、`SkeletonBlock` | Compose | `ui/home/components/` |
| `CollapsibleGroup`（标题 + 计数 + 未读角标 + 展开动画） | Compose | `ui/me/`，与 `SettingsCard` 同风格 |
| `Segmented`（4 段） | Compose | 媒体页（随 PR6 迁移） |
| `TransferRowView`（替换 `item_transfer`） | XML 保留 | 传输页仍用 XML + keyed 复用；首页用 Compose 版，共用 `TransferRowModel` |
| `DisabledHintRow`（置灰 + 即将支持） | Compose | 我的 |

二级页统一外壳（`ScreenScaffoldHost` 的 Compose 顶栏「← + 标题」）→ 卡片列表 → 空态：保险箱 / 对话空间 / 照片 / 视频 / 备份与恢复（新）。注意 legacy `ScreenScaffold` 直连 `client`，新页不要继承（`DataAccessGuardTest` 未扫到它，但会破坏仓库层收口）。

---

## 4. 视觉映射：v4 原型 → Android token

### 4.1 硬约束

1. 色值只引用 `?attr/l*` / `R.color.*`（由 tokens 生成）；新增颜色先进 `design/tokens.json` 再 `node scripts/gen-tokens.mjs`，**禁止手改产物**（CI `design-tokens` 会挡）。
2. 扁平无投影（`cardElevation=0`），层级靠 `lSurface`/`lSurfaceHigh` + 1dp `lOutline`。
3. 字号走 `@dimen/text_*`，最小 11sp；Compose 侧同样不得低于 11sp。
4. 触控区 ≥44dp（原型 32dp 图标按钮靠 padding 补）。
5. 10 套主题 × 深浅两档都要成立；主题切换走 `Activity.recreate()`。

### 4.2 逐项映射

| 原型 | 原型值 | Android 落地 | 取舍 |
|---|---|---|---|
| `--bg` / `--card` / `--border` | `#f5f7fb` / `#fff` / `#e8ecf4` | `lInk` / `lSurface` / `lOutline` | 不引入新底 |
| `--primary` | `#4f6ef7` | `lPrimary` | **不新增主色**，hero 自动跟随 10 主题 |
| 分类色 6 个 | 蓝/紫/绿/粉/橙/灰 | `tokens.androidOnly` 新增 `cat_image/cat_video/cat_doc/cat_audio/cat_archive/cat_other`（固定一套，兼顾深浅） | 生成器**无需改**（`androidOnly` 已全量生成）；不按 10 主题展开（60 值膨胀） |
| hero 渐变 | `135deg #4f6ef7→#8b5cf6` + 装饰圆 | Compose `Brush.linearGradient(listOf(lPrimary, lPrimary.copy(alpha=.78f)))` + 右上 8% 白圆 | 每主题只有 primary 可用，靠透明度做层次 |
| 阴影 | `0 4px 16px rgba(...)` | **不做**（1dp 描边） | DESIGN.md 硬约束；浅色主题卡片「浮不起来」是已知取舍 |
| 字号 10 / 10.5 | — | 11sp 起（`text_xs`） | 系统大字号下不能塌 |
| 卡片圆角 14/18 | — | `radius_lg` 16 / `radius_xl` 20 | 复用现有刻度 |
| TabBar 64dp / 10.5sp | — | Material 默认 80dp / 12sp | 触控优先，不硬压 |
| Toast | 底部胶囊 | 现有 `toast()` | 复用 |

### 4.3 新增 token 清单

```jsonc
// design/tokens.json → androidOnly 追加（自动生成到 res/values/colors.xml）
"cat_image": "#5B7CFA",
"cat_video": "#8B5CF6",
"cat_doc":   "#1FA971",
"cat_audio": "#DE5A9E",
"cat_archive": "#D98B0E",
"cat_other": "#64748B"
```

Compose 侧 `ui/home/CategoryColors.kt` 用 `colorResource(R.color.cat_image)` 读取，**不改 `LinNasColors`**（避免影响 Wol/Sessions/Player 三个已上线 Compose 页）。用途：快捷宫格图标底色（12% alpha）+ 类型图标着色 + 列表行缩略图占位。

---

## 5. 数据与接口

### 5.1 首页/我的用到的接口（全部已存在）

| 模块 | 接口 | 客户端现状 |
|---|---|---|
| 存储容量 / 库列表 / 已索引 / 在线设备 / 告警 | `GET /api/overview` | ❌ 缺 `overview()`（唯一要补的方法） |
| 继续观看 | `GET /api/playback/recent` | ✅ `playbackRecent()` |
| 照片备份设备 | `GET /api/backup/devices` | ✅ `backupDevices()` |
| 相册备份设置 | `GET/POST /api/backup/prefs`、`/api/backup/report` | ✅ |
| 异地备份（admin） | `GET /api/system/backup/status`、`POST /run`、`POST /verify` | ❌ 缺 3 个方法（P2 补） |
| 用户/角色 | `GET /api/auth/me` | ✅ `authMe()` |
| 对话空间未读 | `GET /api/space/status` | ✅ |
| 修改密码 | `POST /api/auth/password`（现有 `changePassword()`） | ✅ 方法有、**UI 缺** |
| 其余（回收站/分享/保险箱/设备/会话/审计/存储分析/巡检/WoL/版本） | 各自接口 | ✅ 已覆盖 |

### 5.2 客户端新增（约 60 行，挂到 `NasRepository`）

```kotlin
fun overview(): JSONObject                                  // GET /api/overview
fun backupStatus(): JSONObject                              // GET /api/system/backup/status (admin)
fun backupRunNow(): JSONObject                              // POST /api/system/backup/run
fun backupVerify(): JSONObject                              // POST /api/system/backup/verify
```

注意：1.8.78 起页面不直连 `LinNasClient` —— 这 4 个方法实现在 `LinNasClient`、经 `NasRepository` 暴露（`DataAccessGuardTest` 扫描 `ui/**` 与 `MainActivity.kt`）。

（`/api/tasks`、`/api/tasks/stream`、`/api/media/stats` 本期**都不加**：D2 已定传输只读本地；媒体计数用 `media()` 首屏即可。）

### 5.3 为什么服务端零改动

- 首页 6 个区块 + 我的 profile 卡全部可由 `/api/overview` + 本地三源 + 本地 Room 拼出。
- 「最近文件」服务端没有接口（`/api/overview` 的 `recent` 是**审计活动**，不是文件）→ 用本地 `recent` 表：零后端成本、零隐私风险（不把浏览记录上传），且「最近」本就该是本地语义。跨设备最近文件列入 v2。
- 「配额」按 D5 改为展示存储池已用/总量，不需要用户配额接口。

### 5.4 与「跨端任务中心」的关系

服务端 M65 已有 `/api/tasks` + SSE，且**手机上传已接暂停语义**（服务端返回 `409 code=upload_paused` → `LinNasClient.uploadPauseSignal()` → 优雅停止保留 `.part`）。按 D2，本期 Android **不接**任务列表：传输页只展示本机三类任务，删掉「SSE 实时 · 支持跨端暂停」文案。**能力不丢**（Web 暂停手机上传仍生效），只是不在 App 内呈现跨端任务清单；后续要接，加 `tasks()/tasksStream()` 即可，UI 与 P4 的 `TransferRow` 模型可复用。

---

## 6. 提交拆分与工期

| PR | 内容（v3） | 主要文件 | 验收 | 预估 |
|---|---|---|---|---|
| **PR1** P0 外壳 + 文件页页头 | 5 Tab、`Tab` 扩 Home、`migrateLegacy`、顶栏下线、`FilesHeader` 承接「刷新 + ⋯ 8 项菜单」、文件页根视图加存储库卡/收藏分享回收站、`pageHome`/`pageMe` 两个 ComposeView 容器 | `nav_main.xml`、`ic_home/ic_person.xml`、`domain/TabState.kt`、`MainActivity.kt`、`MainViewModel.kt`、`activity_main.xml`、`ui/files/FilesHeader.kt` | 5 Tab 可达；旧 Tab 记忆迁移；8 项菜单零丢失；`TabStateTest` ≥14 | 2.5d |
| **PR2** P1 首页 | ComposeView 宿主、`HomeViewModel`、`HomeAggregator`、6 区块、骨架屏/降级/断网、`overview()` 经 `NasRepository` | `ui/home/*`、`domain/HomeAggregator.kt`、`NasRepository.kt`、`net/LinNasClient.kt` | 4 种状态正确；`HomeAggregatorTest` ≥15；文案双语 | 3.5d |
| **PR3** P2 备份与恢复 | `BackupActivity`（`ScreenScaffoldHost` 外壳 + Compose 内容）；迁 140 行逻辑与 `pageTransfers` 备份视图；抽 `DirPicker`；admin 异地备份区；3 个 client 方法 | `backup/BackupActivity.kt`、`ui/backup/BackupScreen.kt`、`DirPicker.kt`、`SettingsTabController.kt`（删）、`activity_main.xml`（删备份卡）、`NasRepository.kt` | 功能逐项等价；admin/非 admin；`backupReport` 上报不变；Web 设备页可见 | 1.5d |
| **PR4** P3 我的 | `ui/me/MeScreen.kt`（Compose）+ 8 组折叠 + profile/存储卡 + 24 入口归位 + 修改密码对话框 + 未读角标 + 置灰项；语言复用 `SettingsAppearanceScreen`；删 4 个分类页与 `showSettingsPage(1..4)` | `ui/me/*`、`pageMe`、`ui/settings/SettingsHomeScreen.kt`（改复用件）、`SettingsTabController.kt`（瘦身） | 24 项逐条可达；三角色；折叠持久化；语言即时生效；`MeMenuStateTest` ≥10 | 2.5d |
| **PR5** P4 传输 | 两段式、`TransferRowModel`、`TransferFormat.eta`、keyed 复用修闪烁、相册备份摘要行、下载目录迁出 | `ui/tabs/TransferTabController.kt`、`pageTransfers`、`transfer/TransferRowModel.kt`、`TransferFormat.kt` | 三源混排正确；1 分钟无闪烁；`TransferRowModelTest` ≥12 | 1.5d |
| **PR6** P5 媒体 | 4 段、全部页、月分组、唱片卡、视图切换图标；顺带把 `MediaTabController` 列表迁 Compose（沿用 `FilesList` 模式） | `ui/media/*`（新）、`MediaTabController.kt`、`domain/MediaTimelineState.kt`、`pageMedia` | 4 段不丢滚动位置；月分组正确；`MediaTimelineStateTest` ≥8 | 2.5d |
| **PR7** P6 视觉与 i18n 收口 | `HeroCard`/`QuickTile`/`TaskRow`/`CollapsibleGroup`/`DisabledHintRow` 组件、6 个分类色 token（`androidOnly`）、tabbar/topbar 视觉、`DESIGN.md` 修正（6→10 主题）、全量词条补齐 | `ui/home/components/`、`ui/me/*`、`design/tokens.json`、`res/values*/strings.xml`、`docs/DESIGN.md` | 10 主题 × 2 档字号无塌；无裸色值；`I18nGuardTest` 全绿 | 1d |
| | | | | **≈15.0d** |

> **注**：PR2 的 3.5d 含配套设计（[ANDROID_UI_DESIGN.md](ANDROID_UI_DESIGN.md) §9）新增的首页三块真实状态区（库细条 / 告警行 / 索引行）；PR1/PR3–PR7 不变。

**每个 PR 的固定门槛（AGENTS.md）**

```powershell
cd android
.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
# 有 UI 改动时：模拟器/真机跑 connectedDebugAndroidTest
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -AndroidOnly
```

- **必须递增 `versionCode`**（**101 → 108**，共 7 次），否则 App 内「检查更新」发现不到新版本；
- 每个 PR 固定过 `I18nGuardTest`（新词条 zh/en 双份、硬编码基线 625 不升）、`DataAccessGuardTest`、`ComposeDrawableGuardTest`、`lintDebug`（0 错误）；
- 同步 `CHANGELOG.md`、`PLAN.md`、`docs/DEVELOPMENT_STATUS.md`；改 token 必须跑 `gen-tokens.mjs`；
- 不动包名 / 图标 / 端口 / 发现标识（`docs/COEXISTENCE.md`）。

---

## 7. 测试计划

| 层 | 内容 |
|---|---|
| 纯逻辑单测 | `TabStateTest` 扩到 5 Tab + `migrateLegacy` + 旧 4 Tab id 迁移（≥14）；新增 `HomeAggregatorTest`（≥15）、`MeMenuStateTest`（≥10，覆盖权限/折叠/置灰项）、`TransferRowModelTest`（≥12）、`MediaTimelineStateTest`（≥8）、`TransferFormat.eta`（≥4） |
| Compose UI（Robolectric，JVM） | 沿用 1.8.80 的跑法（无需模拟器）：首页骨架/内容/断网三态、我的 8 组展开折叠与置灰行、备份页开关与 admin 区可见性、传输两段式；`ThemeContrastTest` 扩到 hero 卡（10 主题） |
| 架构守卫 | `I18nGuardTest`（新词条 zh/en 双份、硬编码基线不升）、`DataAccessGuardTest`（`ui/home`、`ui/me`、`ui/backup` 不直连 client）、`ComposeDrawableGuardTest`（新图标只 vector/bitmap） |
| 手工回归 | 未连接 / 连接失败 / 已连接空库 / 多用户 / viewer 只读 / admin 才有的项 / 10 主题 / 大字号 1.3×&2× / TalkBack / Android 7 与 14 / 上传中杀进程 / 备份开关与立即备份 / 传输页 1 分钟观察闪烁 |
| 视觉 | `shots/` 补 5 Tab × 深浅截图；`grep -rnE "#[0-9A-Fa-f]{6}" app/src/main/res/layout app/src/main/res/values` 确认无新增裸色值 |

---

## 8. 风险与对策

| 风险 | 影响 | 对策 |
|---|---|---|
| `activity_main.xml` 继续膨胀 | 编译慢、改一处动全身 | PR1 强制拆 `pageHome`/`pageMe`（各一个 `ComposeView`）；红线 ≤800 行（当前 746） |
| 去全局顶栏丢入口 | 用户找不到「重新扫描 / 连接其他服务器」 | §2.3 逐项验收；`btnMenu` 8 项分到文件页 header + 我的 › 连接与服务器 |
| `lastTab` int→枚举 | 杀进程落到错误 Tab | `migrateLegacy()` 纯函数 + 单测 + 未知值回退首页 |
| Compose 首页与 XML 主题不同源 | 两套颜色漂移 | 首页只用 `LinNasTheme`（运行时读 XML attr），禁止在 Compose 里写 `Color(0xFF…)`；分类色也走 `R.color` |
| ComposeView 在不可见页面仍组合 | 切 Tab 卡顿/浪费 | 首页只组合一次；数据刷新由 `onVisible/onHidden` 控制；`LazyColumn` 惰性组合 |
| 备份逻辑迁移遗漏 | 自动备份静默失效 | PR3 验收对照 `setupBackup` 原 6 个能力逐项勾检；`PhotoBackupScheduler` 不动；迁移后跑一次真机备份看 `backupReport` 上报 |
| 目录选择器抽离影响主流程 | 上传/备份选目录不可用 | `DirPicker` 先抽后接，MainActivity 行为不变，PR1 内先落地的旧调用点回归 |
| 传输页三源合并状态错乱 | 暂停/取消作用到错任务 | 用稳定 `id`（上传已有 UUID，下载 `TransferStore.id`，离线 `vpath`）作 key，禁止用文件名 |
| 5 项底栏中文标签截断 | 视觉塌陷 | `labelVisibilityMode="labeled"`；文案均 2 字 |
| 置灰项被当成故障 | 用户报 bug | 置灰行右侧明示「即将支持」，点击 toast；`CHANGELOG` 说明 |
| 大字号 / TalkBack | 无障碍不合格 | 组件 `wrap_content` + `minHeight`；进度条带 `contentDescription`；两档字号手工跑 |
| `versionCode` 忘记递增 | App 内检查更新失效 | PR 模板 checklist + 发版脚本产物核对 |
| i18n 词条漏翻或硬编码 | `I18nGuardTest` 直接红、发版被挡 | 新页面一律 `stringResource`；词条按模块前缀（`home_`/`me_`/`backup_`/`transfer_`）归档；每 PR 跑守卫 |
| 新页误用 legacy `ScreenScaffold` | 直连 client，破坏仓库层收口 | 新页只用 `ScreenScaffoldHost`（Compose 顶栏）或 `ComposeView + LinNasTheme`；legacy 基类留给未迁移旧页 |
| Robolectric 跑 Compose 测试不稳 | UI 测试误报 | 沿用 1.8.80 已验证配置；断言以语义树/text 为主，不做截图比对 |

---

## 9. 明确不做（本期范围外 → v2 清单）

| 项 | 原因 |
|---|---|
| **多对话空间**（原型的家庭/项目组/旅行计划） | 用户已定后续功能。现有 `/api/space/*` 是**同账号 Web↔Android 私人收件箱**，无「空间」概念；要做需建表 + 权限模型 + 三端改造 |
| `/api/tasks` 跨端任务中心 | D2 定案本期不接（能力在，UI 后补） |
| 服务端新增接口（`/api/recent`、`/api/favorites`） | 本地 Room 已够用；跨设备最近文件列 v2 |
| 「新设备提醒」「深色模式跟随系统」「后台任务」「帮助与反馈」 | 无实现，置灰占位（D5）；**「语言」已在 1.8.86 实现，不再属于此列** |
| 保险箱文案「密钥仅保存在本机内存」 | 实际是**服务端** `.lvault` 容器静态加密（AES-256-GCM / 64KB 分块 / 信封密钥 / 文件名加密），口令派生、服务端解锁 → 文案按真实实现写，否则是错误的安全承诺 |
| 「应用状态备份（不含用户文件）」 | 实际是**管理员**的自动异地备份（tar.gz + 可选加密 + 校验演练），不是 App 状态备份 → 文案与权限按实际 |
| Compose 全量重写其它页 | 与渐进式现代化节奏冲突；本期只在首页 + 组件层局部使用 |
| Web / 服务端 UI 同步改造 | 本次只对齐 Android；Web 走自己的 IA 方案 |

---

## 10. 验收标准

1. **结构**：5 Tab 与原型一致；「我的」8 组折叠；§2.3 的 24 个入口逐项可达，无功能回退。
2. **首页**：6 个模块全部读真实数据（禁止硬编码）；未连接/断网/空库/部分失败 4 种情形有明确提示与重试；不在前台不发请求。
3. **备份**：相册备份在「备份与恢复」页可完整操作（开关/目录/仅 Wi-Fi/立即备份/记录/清空）；admin 可看异地备份状态并触发 run/verify；传输页只留摘要行。
4. **传输**：本机三类任务混排、分段、暂停/继续/取消/移除可用，1 分钟观察无闪烁。
5. **视觉**：10 主题 × 2 档字号无塌陷；`res/` 无新增裸色值；hero 对比度自动测试通过。
6. **无障碍**：触控区 ≥44dp；进度条/图标有 `contentDescription`；TalkBack 能走完首页与我的。
7. **测试与发版**：`testDebugUnitTest` 全绿（基线 **51 个测试文件** + 新增纯函数与 Robolectric UI 测试）；`assembleDebug`、`lintDebug` 通过；`I18nGuardTest`/`DataAccessGuardTest`/`ComposeDrawableGuardTest` 全绿；`versionCode` **101→108** 且每次 `release.ps1 -AndroidOnly` 产物齐全。
8. **文档**：`CHANGELOG` / `PLAN` / `DEVELOPMENT_STATUS` / `DESIGN.md`（10 主题 + 分类色）同步。

---

## 11. 遗留待确认（不影响开工）

| # | 问题 | 默认方案 |
|---|---|---|
| D6 | 原型「照片 / 视频」两个二级页：新建 Activity，还是媒体页内分段 + 返回栈？ | **媒体页内分段**（少两个 Activity；返回键走 `MediaTabController` 自身状态，P5 定） |
| D7 | 我的 › 存储管理 › 合集：保留独立入口，还是只在文件页「更多」里？ | 两处都有（入口成本低，`CollectionsActivity` 已存在） |
| D8 | 首页快捷宫格第 7 项「设备」指向 `DevicesActivity`（已登录设备）还是 `BackupActivity` 的设备区？ | 指向 `BackupActivity` 的照片备份设备区（原型语义一致） |
| D9 | PR 合并节奏：7 个 PR 各自递增 versionCode（101→108）并出 APK，还是合并成 2–3 个发版点？ | 每 PR 递增（团队按 AGENTS.md 要求 App 内可检查更新；如嫌碎可 3 个发版点合并） |
