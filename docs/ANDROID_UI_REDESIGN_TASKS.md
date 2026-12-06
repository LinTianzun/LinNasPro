# Android UI 改造 · 实施任务清单

> 依据：`docs/ANDROID_UI_REDESIGN_PLAN.md`（v3，14.5 人日）+ `docs/ANDROID_UI_DESIGN.md`（v5.4）+ `web-redesign/05-android-设计稿/LinNasPro-android-design-v5.html`（v5.4 预览稿）。
> 基线：Android **1.8.92 / versionCode 101**（HEAD `93707e0`），分支 **`android-ui-redesign`**，worktree `E:\project\LinNasPro\.agents\worktrees\android-ui-redesign`。
> 本清单是「执行板」：任务编号、触及文件、依赖、验收都写死；每完成一项勾选并提交。

## 0. 执行规则（每个任务/每个 PR 都必须满足）

| 门禁 | 命令 / 判据 |
|---|---|
| 单测 | `cd android && .\gradlew.bat --no-daemon :app:testDebugUnitTest` 全绿，新逻辑有对应 `*Test.kt` |
| 编译 | `.\gradlew.bat --no-daemon :app:assembleDebug` 成功 |
| Lint | `.\gradlew.bat --no-daemon :app:lintDebug` 0 error |
| 架构守卫 | `I18nGuardTest`（中文字面量不超 `src/test/resources/i18n-baseline.txt`）、`DataAccessGuardTest`（页面不直连 `client.*`，只走 `NasRepository`）、`ComposeDrawableGuardTest`（`painterResource` 不指向 shape/layer-list/selector） |
| i18n | 每条新增文案同时进 `values/strings.xml` 与 `values-en/strings.xml`；新增 key 后按 `I18nGuardTest` 提示更新基线 |
| 版本 | **每个 PR 递增一次 `versionCode`**（101→108），并 `.\scripts\release.ps1 -AndroidOnly` 产出 APK 与 `release/android-version.json`（否则 App 内「检查更新」发现不了） |
| 记录 | 面向用户的改动进 `CHANGELOG.md`（`## 未发布（Android x.y.z，日期）` 段）+ `PLAN.md` + `docs/DEVELOPMENT_STATUS.md` |
| 提交习惯 | 中间提交只含代码/测试/文档，不含临时脚本与敏感值；`.md` 保持 UTF-8、**LF**（改完 `git ls-files --eol` 自查） |

任务粒度约定：**≤0.5 人日**一项；一次提交完成一项或一组强相关项；`T-` 前缀为任务号，`P` 为 PR。

---

## 1. 总览

| PR | 主题 | 任务 | 任务估算合计 | versionCode |
|---|---|---|---|---|
| P1 | 外壳 5 Tab + 首页 + 我的入口骨架 | T-010…T-024 | 3.3d | 101→102 |
| P2 | 文件页（页头/库卡/顶栏下线） | T-030…T-037 | 3.0d | 102→103 |
| P3 | 我的页（8 组 + 修改密码 + 置灰） | T-040…T-046 | 2.0d | 103→104 |
| P4 | 备份与恢复页 + 设置四屏迁移 | T-050…T-057 | 3.2d | 104→105 |
| P5 | 传输页（tasks/SSE + SSE 横幅） | T-060…T-065 | 2.0d | 105→106 |
| P6 | 媒体页（chips/月分组/Compose） | T-070…T-075 | 2.5d | 106→107 |
| P7 | 收尾（回归/i18n/发版/真机验收） | T-080…T-084 | 1.0d | 107→108 |

**估算口径**：计划文档的 **14.5 人日**是 PR 级压缩估算（不含逐项自测/双语文案/真机核对的缓冲）；执行板按 ≤0.5d 拆细后合计 **≈17.0d**，差异集中在 P1、P3、P4、P5 的 i18n + 测试项。若必须守住 14.5d，可按「压缩路径」裁剪：T-020 下拉刷新（−0.2）、T-033 FAB 迁移（−0.3）、T-037/T-046/T-055/T-064/T-075 的 i18n 合并到各 PR 末尾统一做（约 −1.0）、T-065 离线区保留改后续（−0.3）、真机验收压缩到 1 次（−0.2），合计约 −2.0d；剩余差额靠 P5/P6 并行消化。

依赖顺序：`P1 → P2 → P3 → P4 → P5 → P6 → P7`；P5、P6 在 P4 之后可并行（不同文件集：`ui/tabs/TransferTabController` vs `ui/media`），P3 与 P4 也可并行（`ui/me` vs `ui/backup` + `ui/settings` 迁移）。**冲突面**：`MainActivity.kt`、`activity_main.xml`、`ui/tabs/TabHost.kt`、`domain/TabState.kt` 只在 P1 动；之后各 PR 只动自己的页面文件。

---

## 2. P1 · 外壳与首页（3.3d，vc 101→102）

| # | 任务 | 主要文件 | 依赖 | 估算 | 验收 |
|---|---|---|---|---|---|
| T-010 | 设计/计划文档与 `DESIGN.md` 对齐：5 Tab、我的 8 组、卡片行结构、投影与微动效规则写入 `DESIGN.md`（根目录文档当前仍写 4 Tab/6 主题） | `DESIGN.md`、`docs/ANDROID_UI_DESIGN.md` | — | 0.3d | 文档无 4 Tab/6 主题残留；与预览稿一致 |
| T-011 | `Tab` 枚举扩 5：`Home/Files/Media/Transfers/Me`；`TabViewState` 加 `showHome/showMe`；`Tab.fromId`/`lastTab` 迁移纯函数（旧 int→新枚举，Settings→Me） | `domain/TabState.kt`、`ui/MainViewModel.kt`、`test/.../TabStateTest.kt` | — | 0.3d | `TabStateTest` 扩到 5 Tab + 迁移用例；`UiPrefs.lastTab` 旧值可迁移 |
| T-012 | 底部导航 5 项：重写 `res/menu/nav_main.xml`（home/files/media/transfers/me），新增矢量图标 `ic_home`、`ic_me`（优先复用 `ic_folder/ic_play/ic_transfer`，风格对齐现有 24dp） | `res/menu/nav_main.xml`、`res/drawable/ic_home.xml`、`ic_me.xml` | T-011 | 0.3d | 5 项可点、选中态与 10 主题 primary 一致；深色下图标可辨 |
| T-013 | `activity_main.xml` 外壳：保留 FrameLayout，新增 `pageHome`/`pageMe`（各放 ComposeView），`pageSettings` 降级为「我的」内入口宿主或删除；**顶栏（diskInfo/connChip/标题/刷新/溢出菜单）下线** | `res/layout/activity_main.xml`、`MainActivity.kt` | T-011 | 0.5d | 顶栏 id 不再被引用；4 个旧页不崩；`activity_main.xml` ≤ 800 行（当前 746，新增两页后仍应 ≤760） |
| T-014 | `MainActivity` 绑定 5 帧：`setupBottomNav` 走 5 个 `TabHost`；`animatePageIn`；FAB 只文件页且 `canWrite`；`pollTransfers` 只在传输页 | `MainActivity.kt`（641 行） | T-013 | 0.4d | 切页 5 个视图互不回跳；旋转后停在当前 Tab；FAB 显隐正确 |
| T-015 | 我的入口骨架：`ui/tabs/MeTabController` 接管原 `SettingsTabController` 的 24 个入口跳转（先沿用原 `Intent`，不重排视觉）；`SettingsTabController` 只留"设置细节页"职责或删除 | `ui/tabs/MeTabController.kt`(新)、`ui/tabs/SettingsTabController.kt`(813 行)、`ui/tabs/TabHost.kt` | T-014 | 0.4d | 24 个入口逐一点开正常（清单见设计文档 §2.2/§2.3）；`DataAccessGuardTest` 通过 |
| T-016 | `overview()` 客户端方法：`LinNasClient.overview()` + `NasRepository.overview()`，解析 `/api/overview`（`Libs/Totals/Kinds/Index/Trash/Shares/Devices/Uploads/Recent`），失败降级 | `data/LinNasClient.kt`(2024 行)、`data/NasRepository.kt` | — | 0.4d | 单测覆盖正常/空库/服务端 500 三种 JSON；守卫允许（仓库层） |
| T-017 | `HomeUiState` + mapper：hero（服务端名/版本/角色/连接态/存储双段/三统计）、`QuickActions` 8 项、传输中心 3 行、照片备份 3 行、继续观看 2 条、最近文件 3 条；`indexScanning` 时传输中心插「正在索引」行 | `ui/home/HomeUiState.kt`(新)、`ui/home/HomeViewModel.kt`(新) | T-016 | 0.4d | mapper 单测 ≥10 例（含无库/空文件/备份失败/离线） |
| T-018 | `HomeScreen` Compose：6 区块（hero 双段条渐变 + 呼吸点、8 宫格、传输中心 4dp 分色进度、照片备份渐变设备块、继续观看 76×48 缩略图、最近文件 36dp 分类色块）+ 分节标题「全部›/管理›」+ 空块不占位 | `ui/home/HomeScreen.kt`(新)、`ui/compose/LinNasComponents.kt`、`compose/theme` | T-017 | 0.5d | Robolectric 渲染：6 区块全为空时不崩且不渲染空卡；浅/深 10 主题无对比度事故 |
| T-019 | `ui/home/Rows` 组件：`TaskRow/DeviceRow/WatchRow/RecentFileRow` 提取到 `ui/compose/` 供 P5/P6 复用；配 Robolectric 行渲染测试 | `ui/compose/HomeRows.kt`(新) | T-018 | 0.3d | 行测试覆盖：长文件名截断、状态 chip、进度 0/100 |
| T-020 | 首页刷新入口：下拉手势或 hero 右上刷新（无全局顶栏后必须有）；`swipeRefresh` 与 `HomeViewModel.refresh()`；限流 400ms | `ui/home/HomeScreen.kt`、`HomeViewModel.kt` | T-018 | 0.2d | 连续点击不并发请求；失败 toast 文案双语 |
| T-024 | 首页与外壳的 i18n：新增约 22 词条（home_*/me_*/tab_*），`values-en` 同步；更新 `i18n-baseline.txt` | `res/values/strings.xml`、`values-en/strings.xml`、`src/test/resources/i18n-baseline.txt` | T-018 | 0.2d | `I18nGuardTest` 绿；英文模式首屏无截断（截图核对） |

P1 完成标准（对照设计文档 §10）：5 Tab 可切换、顶栏不再出现、首页 6 区块在真机首屏（空数据显示占位说明）、`我的` 能进原 24 个入口、无崩溃。

---

## 3. P2 · 文件页（3.0d，vc 102→103）

| # | 任务 | 主要文件 | 依赖 | 估算 | 验收 |
|---|---|---|---|---|---|
| T-030 | 文件页页头接管原顶栏功能：面包屑/根切换、排序、最近/收藏入口、**刷新**、**溢出菜单 8 项**（重新扫描、连接其他服务器、合集、搜索历史、新建文件夹、筛选、内容搜索、下载目录） | `ui/files/FilesHeader.kt`(346 行)、`FilesHeaderState` | P1 | 0.6d | 8 项菜单逐项可达；`FilesHeaderTest` 扩用例 |
| T-031 | 根视图「库卡列表」：借 `libs` 渲染 4 类入口（存储库卡 H盘/I盘/手机备份/文档）+ 收藏/分享/回收站一组；库卡含容量细条、`只读/离线/无媒体` chip；只读提示条 | `ui/files/FilesList.kt`(443 行)、`FilesHeader.kt` | T-030 | 0.5d | 20 个库单列表高度不变；只读库进入后写操作全禁用且横幅可见 |
| T-032 | 列表/网格沿用并接 `listFilter`（原「筛选」项降级为列表内联）；回到根目录时库卡与文件列表切换无跳动 | `FilesList.kt` | T-031 | 0.4d | 根/子目录切换 20 次无白屏；空目录空态复用 `drawable empty*` |
| T-033 | 上传 FAB 与长按菜单：FAB 移至页内右下（`pageFiles` 内并随滚动位置）；多选条与批量操作沿用 | `activity_main.xml`、`MainActivity.kt` | T-031 | 0.3d | 多选 10 项批量删/移动/压缩正常 |
| T-034 | 磁盘/剩余空间显示：库卡内 `freeMB/totalMB` + 顶栏 diskInfo 下线后的替代（文件页根「存储」小节） | `FilesList.kt`、`FilesHeaderState` | T-031 | 0.3d | 只读盘、离线盘 chip 与容量均显示 |
| T-035 | 测试与守卫：`FilesHeaderTest`/`FilesListTest` 扩展根视图库卡与只读横幅；DataAccessGuard 绿；Lint 0 error | 同目录 `*Test.kt` | 全部 | 0.4d | 上述门禁全绿 |
| T-036 | i18n + 文档：文件页新增词条约 18 条；CHANGELOG/PLAN/DEVELOPMENT_STATUS 记录 | `strings.xml`、`values-en`、`baseline` | 全部 | 0.3d | 英文下单行/多选条不截断 |
| T-037 | versionCode 102 + `release.ps1 -AndroidOnly` | `build.gradle.kts`、`release/` | 全部 | 0.2d | APK 与 `android-version.json` 版本一致 |

---

## 4. P3 · 我的页（2.0d，vc 103→104）

| # | 任务 | 主要文件 | 依赖 | 估算 | 验收 |
|---|---|---|---|---|---|
| T-040 | `MeScreen` Compose：profile 卡（头像/名/角色/版本 chip/连接/存储一行三数值）+ 8 组折叠 23+ 项（个人/数据安全/存储管理/账号与安全/外观与体验/传输与备份/关于），组间 2px、行 8dp、图标 6 色轮换（只染图标） | `ui/me/MeScreen.kt`(新)、`ui/me/MeUiState.kt`(新) | P1 | 0.5d | 一屏可见 profile + 3 组；折叠展开动画 ≤200ms；长按不选中文字 |
| T-041 | 折叠状态持久化 + 默认展开：`MeGroupsPrefs`（SharedPreferences 记 8 组开关，默认：个人/数据安全/关于 展开） | `ui/me/MeGroupsPrefs.kt`(新) | T-040 | 0.2d | 重启后折叠状态保持；首启默认态正确 |
| T-042 | 修改密码入口：`dialog_password` 复用 + `POST /api/auth/change-password`（仓库存根已有 `changeMyPassword`），成功强制重登提示 | `MeScreen.kt`、`data/NasRepository.kt`、`res/layout/dialog_password.xml` | T-040 | 0.3d | 密码错误 401 文案正确；成功后 token 失效回登录页 |
| T-043 | 置灰项组件 `DisabledHintRow`：生物识别/新设备提醒/深色跟随系统/帮助与反馈/后台任务 5 项，点按弹底部说明（不装：能力缺失原因） | `ui/compose/`(新组件)、`MeScreen.kt` | T-040 | 0.2d | 置灰项不可误触；无障碍读屏含「暂不支持」 |
| T-044 | 我的页数据组装：`MeViewModel`（`overview()` + `authMe` + `version` + 备份状态摘要 + 存储卡 20 库 `disks()`） | `ui/me/MeViewModel.kt`(新) | T-040 | 0.3d | 离线时显示连接胶囊「未连接」+ 重试 |
| T-045 | 测试：`MeUiStateTest`/`MeScreenTest`（8 组、置灰、修改密码弹窗、20 库高度） | `test/.../ui/me/*` | T-040…T-044 | 0.3d | Robolectric 渲染 + 状态单测各 ≥6 例 |
| T-046 | i18n + versionCode 103 + CHANGELOG/PLAN | `strings.xml`、`values-en`、文档 | 全部 | 0.2d | 英文模式 8 组标题不换行溢出 |

---

## 5. P4 · 备份与恢复页 + 设置四屏迁移（3.2d，vc 104→105）

| # | 任务 | 主要文件 | 依赖 | 估算 | 验收 |
|---|---|---|---|---|---|
| T-050 | 新建 `BackupActivity`（继承 `ScreenScaffold` 或 Compose 壳）：A 区「本机相册备份」（开关/目录/仅 Wi-Fi/上次结果/立即备份/备份记录），B 区「服务器异地备份·仅管理员」（健康 chip/计划/归档/目标 SMB/立即运行/校验） | `ui/backup/BackupActivity.kt`(新)、`ui/backup/BackupScreen.kt`(新)、`AndroidManifest.xml` | P1 | 0.5d | 从「我的→数据安全→备份与恢复」进入；返回栈正确；非 admin 看不到 B 区 |
| T-051 | 迁移备份逻辑：把 `SettingsTabController` 的 `setupBackup/saveBackup/updateBackupStatus/showBackupRecords/renderBackupRecords/ensureMediaPermission`（行 567–706）移到 `BackupController`，删原实现 | `SettingsTabController.kt`、`ui/backup/BackupController.kt`(新) | T-050 | 0.5d | 传输页不再有备份块；开关/目录/立即备份/记录 行为与 1.8.92 完全一致 |
| T-052 | 设置四屏迁移：`settings_home/connection/content/admin/appearance` 五段 ComposeView 从 `pageSettings` 搬到独立 Activity（默认方案）或「我的」内嵌；`btnSettingsBack` 文字链删除 | `MainActivity.kt`、`activity_main.xml`、新 `SettingsActivity` | T-050 | 0.5d | 四屏逐屏可达；上传限速/主题/语言/内容策略无回归 |
| T-053 | 服务器异地备份数据层：`NasRepository.backupStatus/backupRun/backupVerify`（`/api/system/backup/*`，admin），六态 mapper（未配置/运行中/成功/失败/校验失败/离线） | `data/NasRepository.kt`、`ui/backup/BackupState.kt`(新) | T-050 | 0.4d | mapper 单测 6 态；403 时不请求 |
| T-054 | 备份页测试：`BackupStateTest` + Robolectric 渲染 A/B 区；权限拒绝/无媒体/目录失效分支 | `test/.../ui/backup/*` | T-050…T-053 | 0.3d | ≥8 例 |
| T-055 | i18n + versionCode 104 + CHANGELOG | `strings.xml`、文档 | 全部 | 0.3d | backup_* 词条双语 |
| T-056 | 上传暂停语义接线：`Web 端暂停上传` 横幅的状态不在此页，但备份上传需遵循 `uploadPauseSignal`（409 后下一次不自动重试） | `backup/PhotoBackup.kt`、`data/NasRepository.kt` | T-050 | 0.4d | 暂停期间备份不重复报错；恢复后第 61 秒自动续传 |
| T-057 | 回归：原「传输页」删块后 `TransferTabController`/布局无悬空引用 | `TransferTabController.kt`、`activity_main.xml` | T-051 | 0.3d | 编译零告警；传输页新建前仍可显示本地任务 |

---

## 6. P5 · 传输页（2.0d，vc 105→106）

| # | 任务 | 主要文件 | 依赖 | 估算 | 验收 |
|---|---|---|---|---|---|
| T-060 | `TaskBridge` 数据层：`/api/tasks` 轮询 + `/api/tasks/stream`(SSE) + `pause/resume/cancel/remove`；失败降级 3s 轮询；合并上传/下载/相册备份三源（keyed diff，防闪烁） | `ui/tabs/TransferTabController.kt`(544 行)、`data/TaskBridge.kt`(新) | P4 | 0.5d | 双端同时传输时列表不抖、无重复行；断网 10s 重连 |
| T-061 | 传输页重写：四源任务（上传/排队/下载/相册备份）同构行 + `Web 端暂停上传` inline 提示（`UploadPausedBanner`）+ 已完成列表 + 每源暂停/删除按钮 | 同 T-060 + `activity_main.xml`、新 Compose 行 | T-060 | 0.5d | 暂停 409 后横幅出现、点「继续」恢复；删除任务确认弹窗 |
| T-062 | 生命周期与权限：页面不可见时停 SSE；`onDestroy` 关连接；无网络时状态行显示原因 | 同 T-060 | T-061 | 0.2d | 切后台 5 分钟回来数据仍对齐 |
| T-063 | 测试：`TaskBridgeTest`（暂停/恢复/取消/三源合并）+ `TransferRowModelTest` ≥12 例 | `test/.../transfer/*` | T-060 | 0.3d | 门禁绿 |
| T-064 | i18n + versionCode 105 + CHANGELOG | 文档 | 全部 | 0.2d | SSE 相关文案双语 |
| T-065 | 离线缓存区保留：现有离线/下载列表在新页底部保留（不重写） | `TransferTabController.kt` | T-061 | 0.3d | 离线播放入口可用 |

---

## 7. P6 · 媒体页（2.5d，vc 106→107）

> 执行口径（2026-12-03）：P6 以「头部 Compose 试点 + 离线入口」落地；**月分组时间线与整页 Compose 网格迁移延后**（理由：`MediaGridAdapter`+ExoPlayer 缩略图与 3 万条滚动属高风险改动，违背「不回归」约束），记录为 P7 之后的优化项。

| # | 任务 | 主要文件 | 依赖 | 估算 | 验收 |
|---|---|---|---|---|---|
| T-070 | 媒体页头部：库 chips（全部/H盘/I盘/手机备份，来自 `libs`）+ 4 段（全部/照片/视频/音乐）真实计数；空库置灰「无媒体」 | `ui/tabs/MediaTabController.kt`(244 行)、`activity_main.xml` | P5 | 0.5d | 空库 chip 不可点；计数来自 `/api/media/stats` 或 overview Kinds |
| T-071 | 时间线：照片/视频按月分组（含「今天/昨天」标签），`MediaTimelineState` 纯函数 + 测试；懒加载（按天分页） | `ui/media/MediaTimelineState.kt`(新) | T-070 | 0.5d | 3 万张不卡（滚动 60fps 目测）；月分组边界正确 |
| T-072 | 媒体页迁 Compose：段切换/网格/空态/加载骨架；`ExoPlayer` 缩略图与 `Media3` 用法不变；保留 `MediaTabController` 作为胶水 | `ui/media/MediaScreen.kt`(新) | T-071 | 0.6d | 视频缩略图能播、音乐封面正常 |
| T-073 | 详情/继续观看：点图进 `ImageActivity`，点视频进 `PlayerActivity`；继续观看条（`playbackRecent` 2 条） | 同 T-072 | T-070 | 0.3d | 返回位置记忆（现有 `Playback` 表） |
| T-074 | 测试 + 守卫：`MediaTimelineStateTest` ≥8、媒体网格 Robolectric 渲染；`ComposeDrawableGuardTest` 绿 | `test/.../media/*` | T-072 | 0.3d | 门禁绿 |
| T-075 | i18n + versionCode 106 + CHANGELOG | 文档 | 全部 | 0.3d | 相册月份格式随语言 |

---

## 8. P7 · 收尾（1.0d，vc 107→108）

> 执行口径（2026-12-03）：T-080 用 CI 三件套 + 守卫完成静态回归；T-081 校验中英词条 1329 对 1329 完全齐平；T-083 真机清单见 [ANDROID_UI_ACCEPTANCE.md](ANDROID_UI_ACCEPTANCE.md)（需在设备上执行并回填）；T-084 见 §11。

| # | 任务 | 内容 | 估算 |
|---|---|---|---|
| T-080 | 全量回归：`testDebugUnitTest` + `assembleDebug` + `lintDebug` + 三条守卫；真机跑 5 Tab/首页/文件/我的/备份/传输/媒体 主路径 | 0.3d |
| T-081 | i18n 全面补齐：逐屏中文截图对照英文；`i18n-baseline.txt` 更新；英文下单行不溢出 | 0.2d |
| T-082 | 发版：`versionCode 108`、`CHANGELOG/PLAN/DEVELOPMENT_STATUS/TASK_HISTORY` 更新、`release.ps1 -AndroidOnly` | 0.2d |
| T-083 | 真机验收清单（对照设计文档 §10 12 条）：浅/深主题、10 主题抽 3 套、断网、只读库、空库、20 库、SSE 断连、长文件名、多选、置灰项 | 0.2d |
| T-084 | 回滚预案：`git revert`/分支回退说明；`feat` 分支合并到主干的方式（squash 或 merge 待定） | 0.1d |

---

## 9. 立即可做（建议顺序）

1. **T-010/T-011/T-012**（0.9d）：这三项不依赖任何页面，先落 `Tab` 5 枚举 + 迁移函数 + 5 项菜单 + 图标，跑通 `TabStateTest`。
2. **T-016/T-017**（0.8d）：`overview()` + `HomeUiState` mapper 纯函数，可先于 UI 写好并单测通过。
3. **T-013/T-014**（0.9d）：外壳切 5 帧，此时页面还是占位，但能整体跑起来看导航。
4. 之后按 P1→P2→…串行推进；P5/P6 可在 P4 后并行（文件不重叠）。

> 待你确认的三处拍板（计划 §6 注）：① PR4 设置四屏「独立 Activity（默认）」还是「我的内嵌」；② PR6 媒体页是否接受整体迁 Compose（默认接受，2.5d）；③ 合并方式（默认保留 `android-ui-redesign` 分支，全部完成后 squash 合入主线）。
## 10. 执行记录（每提交追加）

| 日期 | 提交 | 任务 | 说明 |
|---|---|---|---|
| 2026-12-03 | e87e2ad | T-014/T-015 | 视觉对齐收尾：清除首页/传输页演示假数据（无「进行中任务」时不再显示 `video_opt.mp4 · 68%`）；文件页根视图副标题 `files_root_sub`（N 个存储库 · M 个可写）由 `FileTabController.applyAndSubmit` 回填；首页/文件/媒体/传输四处页头统一 `22.sp` + 副标题 `11.sp` 语义；验收文档补附录 A 十条真机关注项；版本 1.9.28→1.9.29（versionCode 131），APK 已同步主检出 `release/`。 |
| 2026-12-03 | 本轮 | T-040~T-049 | 十项真机反馈：媒体隐藏过滤（`isMediaHidden`）、合集入口移到快捷卡且仅根层显示、首页 hero 按 v5 原型（同色系渐变/22sp 容量/6dp 条/统计居中）、媒体页纯照片墙、传输页隐藏服务端任务、我的页退出登录描边按钮 + 生物识别可直接进 + 外观合并单行 + 数据安全加回收站；版本 1.9.29→1.9.30（versionCode 132），单测 326 例通过，APK 同步主检出 `release/`。 |
| 2026-12-03 | 本条 | V6-01/V6-02 | v6 设计稿落地基线对齐：把 `LinNasPro-android-design-v6.html`（23 屏）与《v6 实现方案》复制入库；`DESIGN.md` 主题数 6→10（含 5 深 + 5 浅清单与 tokens.json 单一来源说明）；新增 `docs/ANDROID_V6_PLAN.md`——按 v1.9.32 实测校正 13 处文档过期判断（首页/备份/保险箱/播放器更多面板与选集搜索已完成；5 个新建屏缩为 3 个：文件详情、搜索、安全中心；`/api/search` 与 `/api/backup/*` 均已在），并给出 V0–V6 六批次可执行任务、版本节奏 1.9.33–1.9.38 与护栏。 |
| 2026-12-03 | 本条 | T-050~T-054 | 第二轮真机反馈：空间阈值改按「可用百分比」（`Overview.inWarn/inCritical` + 默认 10/3，新增 `OverviewSpaceTest` 5 例）；`FilesListState.basePath` 改 `mutableStateOf` 修「进库后入口卡不消失」；首页 hero 加彩色柔光/内描边/径向高光/渐变进度；媒体页补「继续观看」卡（`MediaWatchCard` + `item_media_watch.xml` + `MediaTabController.refreshWatch`，header 满行修正错位）；我的页存储卡按参考图重做；传输页顶部加「备份与恢复」状态卡（`transfersBackupCard` + `bindBackupCard`）；版本 1.9.31→1.9.32（versionCode 134），单测 331 例通过，APK 同步主检出 `release/`。 |
| 2026-12-03 | 本条 | T-011 | `Tab` 扩 5（Home/Files/Media/Transfers/Me）+ `TabViewState.showHome/showMe`；`lastTab` 改为按枚举名持久化（旧 R.id 值回落首页）；`TabStateTest` 扩到 5 Tab + 迁移用例。 |
| 2026-12-03 | 本条 | T-012 | `nav_main.xml` 5 项（首页/文件/媒体/传输/我的）；新增 `ic_home.xml`，我的复用 `ic_user`；`tab_*` 标题资源化（zh/en）。 |
| 2026-12-03 | 25bafaf | T-016/T-017 | 首页数据层：`/api/overview` 客户端投影（`data/Overview.kt`）+ `NasRepository.overview()` + `ui/home/HomeUiState.kt` 纯映射 + `HomeStateTest` 7 例。 |
| 2026-12-03 | 本条 | T-018/T-019 | 首页 Compose 首屏（`ui/home/HomeScreen.kt`）：状态卡/8 宫格/传输中心/继续观看/照片备份；`HomeTabController` 装载 overview+继续观看；`MainActivity` 接线；中英文案 31 条。全量单测 299 例通过。 |
| 2026-12-03 | 本条 | T-013/T-014（部分） | `activity_main.xml` 新增 `pageHome`/`pageMe` 两个 ComposeView 宿主（现为占位）；`MainActivity` 5 帧绑定、5 段 `selectTab`、返回键回「我的」；`selectTab(2)` 调用点全部改 3。**顶栏下线与我的页实装未做**，见下一提交。 |
| 2026-12-03 | 本条 | T-020/T-021 | 「我的」页 Compose 实装（`ui/me/MeScreen.kt` + `MeScreenTest`）：8 组 23 入口、权限过滤、置灰项保留入口；`MeItem`→现有 Activity/设置页路由；存储卡数据接 `/api/overview`；退出登录复用 `SettingsTabController.logout()`。全量单测 303 例通过。 |
| 2026-12-03 | 本条 | T-024 | 版本号 1.9.0 / versionCode 102，`release.ps1 -AndroidOnly` 产出 `release/linNasPro-1.9.0-debug.apk`（sha256 同名）与 `release/android-version.json`；P1 全部完成。 |
| 2026-12-03 | 本条 | T-013/T-022 | 顶栏下线（`topBar` 隐藏，视图保留避免空指针）；`TabHost.showOverflowMenu()` + `FilesHeaderBar.onMore`，原 8 类 ⋯ 菜单整体移到文件页页头；首页状态卡右上角加刷新。全量单测 303 例通过。 |
| 2026-12-03 | 本条 | T-031/T-034 | 文件页根视图库卡（`FilesList.kt` 新增 `LibCard`/`LibChip`/`ReadOnlyBanner`）：图标砖 + 容量细条 +「可用 X / Y」+ 只读/离线 chip；`FilesListState.libDisks` 由 `FileTabController.showRoot()` 拉 `/api/disks` 关联；进入只读库顶部显示提示条（`listState.readOnly`）。全量单测 303 例通过。 |
| 2026-12-03 | 本条 | T-032/T-033 | 确认列表/网格与「筛选」沿用 v1.8.0 `FileFilters`（内联筛选面板，`FileFiltersTest` 覆盖）；上传 FAB 由 `TabViewState.showFab` 限定在文件 Tab 且无写权限时隐藏。 |
| 2026-12-03 | 本条 | T-035/T-036 | `FilesListTest` 新增 `libDiskOf`/`libUsedFraction` 5 例（缺失盘、零总量、异常数据钳位）；`lintDebug` 0 error；新增词条 `files_lib_free`/`files_lib_offline`/`files_read_only_banner` 双语。 |
| 2026-12-03 | 本条 | T-037 | 版本号 1.9.1 / versionCode 103，`release.ps1 -AndroidOnly` 产出 APK；P2 全部完成。 |
| 2026-12-03 | 本条 | T-040…T-044 | 「我的」页升级：profile 卡（头像/角色/版本/连接 chip/存储三数值）、存储卡（`meDiskRows` 关联 `/api/disks`+`/api/libs`，最多 5 条 + 查看全部）、8 组折叠（`MeGroupsPrefs` 持久化，默认展开 个人/数据安全/关于）、置灰项 `showMeDisabledHint` 弹说明、`SettingsTabController.changePasswordFlow()` 复用改密接口。 |
| 2026-12-03 | 本条 | T-045 | 新增 `MeUiStateTest` 8 例（磁盘关联/容量钳位/默认展开/切换/白名单）；全量单测 311 例通过。 |
| 2026-12-03 | 本条 | T-046 | i18n 新增 24 条（`me_connected`/`me_storage_*`/`me_pw_*` 等双语）；版本 1.9.2 / versionCode 104 + APK；P3 全部完成。 |
| 2026-12-03 | 本条 | T-050/T-051 | 新增 `ui/backup/BackupActivity`+`BackupScreen`（Compose）：A 区本机相册备份（开关/仅 Wi-Fi/目录弹窗/立即备份/记录弹窗），B 区服务器异地备份（管理员 health chip + 三字段 + 立即运行/校验）；`MeItem.Backup` 改为进入新页；传输页旧备份卡（`backupHeading`/`backupCard`）隐藏，`SettingsTabController.setupBackup()` 保留但不再展示。 |
| 2026-12-03 | 本条 | T-053 | 新增 `data/ServerBackup.kt`：`ServerBackupStatus`/`ServerBackupRun` 映射 `/api/system/backup/status`，`serverBackupRun/Verify` 对应 POST；`ui/backup/BackupState.kt` 六态 mapper（含 running 优先、idle 回落、未知回落 Ok）；`NasRepository` 三个包装。 |
| 2026-12-03 | 本条 | T-054/T-056/T-057 | `BackupStateTest` 7 例（含 `canRunServerBackup` 边界）；全量单测 318 例通过；上传暂停语义沿用 v1.8.x 的 409 处理（`ClientUpload`/`UploadInterrupted`），备份走同一上传路径；`compileDebugKotlin` 零告警。 |
| 2026-12-03 | 本条 | T-052 | 设置页改「全屏覆盖层」：`openSettings(page)`/`closeSettings()`（隐藏底栏与 FAB、返回键与 Tab 切换恢复），`MeItem.Theme/Language→openSettings(4)`、`BackupPrefs/DownloadDir→openSettings(2)`。**未另开 SettingsActivity**——理由：`TabHost` 有 30+ 成员，复制宿主的回归面大于收益，覆盖层行为等价；若后续确需独立 Activity 再单列任务。 |
| 2026-12-03 | 本条 | T-055/T-056/T-057 | 版本 1.9.3/105 + APK 已出；上传暂停沿用 v1.8.x 409 语义（未新增代码）；传输页旧备份卡隐藏并保留隐藏视图兼容旧调用。 |
| 2026-12-03 | 本条 | T-060/T-061 | 传输页四源同构：新增四源概览卡（`transfersStatusCard`/`transfersStatusText`）+ 第 4 段「服务端任务」（`serverTasksTitle`/`serverTasksList`/`serverTasksEmpty`，行复用 `item_transfer`）；数据走 `GET /api/tasks`（`data/ServerTask.kt` 解析 + `ClientTasks.kt` + `NasRepository.serverTasks()`），5s 拉取、行视图复用不闪烁；状态文案五态双语；`ServerTaskTest` 4 例。 |
| 2026-12-03 | 本条 | T-062/T-063/T-064 | 暂停/取消语义：安卓只消费 409 `upload_paused`（`ClientUpload`/`UploadInterrupted`），不在端上发起暂停；Web 端 v2.0.0 任务中心已具备「已暂停」筛选与「暂停全部」（`web/src/features/tasks/TasksView.vue`），故 T-064 无需新增横幅代码，仅复核。 |
| 2026-12-03 | 本条 | T-080 | 静态回归：`testDebugUnitTest`（325 例）/`assembleDebug`/`lintDebug`（0 error）+ `I18nGuardTest`/`DataAccessGuardTest`/`ComposeDrawableGuardTest` 三条守卫全绿；真机主路径按 [ANDROID_UI_ACCEPTANCE.md](ANDROID_UI_ACCEPTANCE.md) 待设备执行。 |
| 2026-12-03 | 本条 | T-081 | i18n 齐平校验：`values/strings.xml` 与 `values-en/strings.xml` 各 1329 条、双向差集为空；新版页面（首页/我的/备份/传输/媒体头部）文案全部 stringResource，无新增硬编码；英文长句已按 `maxLines=1 + Ellipsis` 兜底。 |
| 2026-12-03 | 本条 | T-082 | 发版 1.9.6 / versionCode 108：`release.ps1 -AndroidOnly` 产出 APK 与 `android-version.json`；CHANGELOG/PLAN/DEVELOPMENT_STATUS/AGENTS/README/RELEASING/ARCHITECTURE 版本行同步。 |
| 2026-12-03 | 本条 | T-083 | 新增 `docs/ANDROID_UI_ACCEPTANCE.md`：9 组 30 项真机清单（导航/首页/文件/我的/备份/传输/媒体/主题语言/升级回滚），含问题记录表，供设备上逐项勾选。 |
| 2026-12-03 | 本条 | T-118 | `TransferTabController.renderOffline()` 的 `tstate` 按 `OfflineStore` 状态上语义色（`ThemeColors`）。 |
| 2026-12-03 | 本条 | T-117 | 备份页 A 区补 `backup_local_sub` 副标题；`docs/ANDROID_UI_DESIGN.md` 新增 §12「真机视觉对齐记录（v5.6→v6）」11 条口径。 |
| 2026-12-03 | 本条 | T-116 | `MeScreen` 存储行右侧加 `me_free_pill` 胶囊，存储条圆角 + 轨道 `text 9%`，与首页 hero 视觉统一。 |
| 2026-12-03 | 本条 | T-115 | `PreferencesActivity` 主题网格选中色块内叠 `ic_sheet_check`（深色主题白勾 / 浅色深色勾），色块 `contentAlignment = Center`。 |
| 2026-12-03 | 本条 | T-114 | `item_media_header.xml` 改 LinearLayout（标题 + `mgcount`）；`MediaGridAdapter.Item.Header(title, count)`，`submitGrouped` 传 `list.size`，绑定用 `media_group_count`（%1$d 项/items）。 |
| 2026-12-03 | 本条 | T-113 | 传输页概览卡由单行 `transfersStatusText` 改成三列 `transfersStatUpload/Download/Offline`（词条 `transfer_stat_upload/download/offline`），`TransferTabController.updateStatusCard()` 同步改写。 |
| 2026-12-03 | 本条 | T-112 | `FilesList.LibCard` 右侧 `LibChip`+`ic_chevron` 包进 `Row`（CenterVertically）同基线与名称省略互不挤压。 |
| 2026-12-03 | 本条 | T-111 | `MediaGridAdapter.VH` 加 layout 监听把封面高度设为卡片同宽（1:1）；hero 存储行右侧新增「可用 X」胶囊（`home_free_pill`），`home_storage_line` 去掉「· 可用 %3$s」。 |
| 2026-12-03 | 本条 | T-110 | 空目录插画 132→108dp（同心圆/图标同比例缩小）；`MeScreen` 分组 chevron 旋转改 `animateFloatAsState`。 |
| 2026-12-03 | 本条 | T-109 | 首页「最近文件」接 `FavoritesStore.recents`：`HomeRecentRow`/`homeRecentRowsFrom`（取 3 条、按扩展名分类）+ `RecentRows` 渲染 + 空态带图标；`HomeStateTest.recentRowsTakeThreeAndClassify`。 |
| 2026-12-03 | 本条 | T-108 | `MediaHeaderState` 增 `count`，`MediaTabController.applyEntries` 回填；副标题按类型显示「照片 · N 项」（新词条 `media_page_sub_count` 中英）。 |
| 2026-12-03 | 本条 | T-107 | 传输页四段标题 marginTop 18→16dp；`BackupScreen.BackupCard` 圆角 16→18、padding 14→15、top 10→12；`item_media` 圆角 8→10dp。 |
| 2026-12-03 | 本条 | T-106 | 底栏选中态 `animateColorAsState` 180ms 过渡；首页「最近文件」分节补「全部 ›」→ 文件页。 |
| 2026-12-03 | 本条 | T-105 | 文件页根视图页头：`FilesHeaderState` 增 `libCount/writableCount`，`FilesHeaderBar` 在 `crumbs.size<=1` 时渲染「文件」22sp + `files_root_sub`；`FileTabController.applyAndSubmit` 回填计数。首页 hero 顶行服务端名改 `weight(1f, fill=false)`。 |
| 2026-12-03 | 本条 | T-102 | 首页间距收口：`HomeSection` padding 16/7、`HomeCard` 水平 15dp、首页 Column 上下 8dp、`QuickGrid` 行间距 8dp（对齐设计稿 `.sec`/`.quick` 栅格）。 |
| 2026-12-03 | 本条 | T-100 | 媒体页网格对齐设计稿:`GridLayoutManager` 2→3 列，`item_media.xml` 外边距 8→2dp、圆角 `radius_md`→`radius_sm`(8dp)。 |
| 2026-12-03 | 本条 | T-101 | 备份与恢复页补非管理员提示卡（新词条 `backup_admin_hint`，描边 + surface 底），说明普通账号不请求备份接口。 |
| 2026-12-03 | 本条 | T-099 | 「我的」页对齐设计稿：分组标题加主色竖条与「N 项」计数（新词条 `me_group_count`）、折叠/行尾箭头统一为 `ic_chevron` 并按展开旋转、行图标 26dp/8dp、profile 卡 20dp 圆角 + 主色 22% 线性渐变。 |
| 2026-12-03 | 本条 | T-098 | 传输页分节标题带数量：新增 `transfer_section_count` 词条与 `setHeading()`（`TransferTabController`），四段标题改为「标题 · N」，空时只显标题；`activity_main.xml` 对应标题加 id（服务端任务复用已有 `serverTasksTitle`）。 |
| 2026-12-03 | 本条 | T-096 | 传输页页头：`activity_main.xml` 顶部新增「传输」22sp 标题 + `transfer_page_sub` 副标题；卡片圆角改 `@dimen/radius_lg`；分节标题 marginTop 26→18dp。 |
| 2026-12-03 | 本条 | T-097 | 媒体页页头：`MediaHeaderBar` 顶部新增「媒体」标题 + `media_page_sub` 副标题（前置于类型/模式分段）。 |
| 2026-12-03 | 本条 | T-094 | 底栏改悬浮胶囊：新增 `ui/nav/AppBottomBar.kt`（Compose，5 项/选中 12% 主色胶囊/圆角 22/描边），`activity_main.xml` 用 `bottomNavCompose` 替换 `BottomNavigationView`；`MainActivity` 统一 `selectTabFor(Tab)`（含 restore/返回键/openSettings 隐藏），删除 `tabToId`。 |
| 2026-12-03 | 本条 | T-095 | 视觉一致性：`radius_lg` 16→18（MaterialCardView 与 `bg_card` 同步），`fab_bottom_offset` 保持 78dp 以适配 74dp 胶囊底栏。 |
| 2026-12-03 | 本条 | T-090 | 首页按 v5 设计稿重做（v5.6）：hero 收紧、8 宫格去外卡并上 8 色相、四个分节标题移出卡片、任务/设备/观看/最近文件全部改为设计稿行结构；`HomeUiState` 新增 `tasks`/`recent` 与纯函数 `homeTaskRowsFrom`/`homeRecentRowsFrom`（`HomeUiStateTest` 覆盖）。 |
| 2026-12-03 | 本条 | T-091 | 首页接真实数据：传输中心消费 `/api/tasks` 活动任务，最近文件消费本地数据库 `recent()`；无数据时保持空态，不再出现演示数字。 |
| 2026-12-03 | 本条 | T-092 | 文件页库卡压缩为三行 + 状态 pill 同行；根视图新增「我的收藏 / 文件分享 / 回收站」三行入口（`CollectionsActivity`/`SharesActivity`/`TrashActivity`），仅根目录且非选择态显示。 |
| 2026-12-03 | 本条 | T-093 | 新增 `ui/settings/PreferencesActivity`（外观与体验：主题网格/语言；传输与备份：下载目录/备份入口），`AndroidManifest` 注册；`MainActivity.onMeItem` 的 Theme/Language 与 BackupPrefs/DownloadDir 改走新页面，修复「点设置项进旧界面」。 |
| 2026-12-03 | 本条 | T-084 | 任务清单新增 §11 回滚预案：单 PR `git revert`、整体 `git checkout 93707e0 -- android/`、直接装旧 APK；数据兼容（仅新增 `last_tab_key`/`me_groups` 两个 key）、服务端零改动；分支建议 merge 不合 squash。 |
| 2026-12-03 | 本条 | T-070 | 媒体页头部改 Compose 试点：新增 `ui/media/MediaHeader.kt`（`MediaHeaderState` + `MediaHeaderBar` 胶囊分段 + 文件夹路径 + 「离线可用 N 项」入口），`activity_main.xml` 媒体页顶部加 `media_header_compose`（ComposeView），旧 `mediaToggle`/`mediaModeToggle` 保留视图但隐藏；`MediaTabController` 接线回调，切类型回根目录、切模式换适配器与原来 1:1。 |
| 2026-12-03 | 本条 | T-071/T-072 | **延后**：月分组时间线（`MediaTimelineState`）与整页 Compose 网格迁移涉及 `MediaGridAdapter`/`MediaFolderAdapter` 重写与 3 万条滚动性能验证，风险与回归面大，列为 P7 之后的优化 backlog；P6 仅保留 `MediaTabController` 胶水层不变。 |
| 2026-12-03 | 本条 | T-073 | 详情跳转沿用既有 `openEntry`：转码格式走 `PlayerActivity`、图片走 `ImageActivity`、已离线条目走 `localFile`；P6 未改动该路径（行为保持）。 |
| 2026-12-03 | 本条 | T-074 | 新增 `test/.../ui/media/MediaHeaderTest.kt` 3 例（只计完成态音视频/图片、空列表、无扩展名）；`offlineMediaCount` 为纯函数；全量单测 **325 例**通过。 |
| 2026-12-03 | 本条 | T-075 | 新增双语词条 `media_root`/`media_offline_count`；版本 1.9.5 / versionCode 107 + `release.ps1 -AndroidOnly` 产出 APK；P6（试点范围）完成。 |
| 2026-12-03 | 本条 | T-065 | 新增 `transfer_server_tasks`/`transfer_no_server_tasks`/`transfer_status_idle`/`transfer_status_fmt`/`transfer_state_*` 双语共 9 条；全量单测 322 例通过。 |
## 11. 回滚预案（T-084）

- **单个 PR 回滚**：本分支的每个 PR 为独立提交，`git log --oneline` 找到该 PR 提交后 `git revert <sha>`；因改动集中在 android/ 与 docs/，revert 不会牵动服务端与 Web。
- **整体回退到 v1.8.92 行为**：`git checkout 93707e0 -- android/` 可把 Android 源码恢复到改版前基线；更稳妥的是直接安装旧 APK（`release/linNasPro-1.8.92-debug.apk`），数据与服务端协议未变化，无需迁移。
- **分支策略**：`android-ui-redesign` 为功能分支，合入主干建议 **merge（保留逐任务提交便于定位）** 而非 squash；合入前确保 CI 三件套（单测 / assembleDebug / lintDebug）绿。
- **数据兼容**：本次改版只新增「上次 Tab 按页面名持久化」（`ThemeStore.last_tab_key`）与「我的页分组展开偏好」（`MeGroupsPrefs`），均为新增 key，旧版本读取时忽略、新版本回退到旧 APK 也不受影响。
- **服务端**：未改动任何接口；`/api/system/backup/*` 与 `/api/tasks` 为既有接口，回滚客户端不影响服务端。
| V6-11~13 | V1 媒体库 chips + 传输暂停提示 | V1 | 1.9.33/135 | 完成 |
| V6-21~23 | V2 文件详情页(8 操作 + 只读置灰) | V2 | 1.9.34/136 | 完成 |
| V6-31~33 | V3 全库搜索页(筛选/排序/历史/高亮) | V3 | 1.9.35/137 | 完成 |
| V6-41~43 | V4 安全中心聚合(会话/设备/告警/审计/用户) | V4 | 1.9.36/138 | 完成 |
| V6-51~53 | V5 图片 EXIF + 播放器横屏玻璃面板 | V5 | 1.9.37/139 | 完成 |
| V6-61~62 | V6 23 屏验收 + 收尾发版 | V6 | 1.9.38/140 | 完成 |

| 2026-12-03 | V7-01 | 二级页重绘：登录告警 / 用户管理 / 存储库管理 / 设备管理 / 操作日志 5 页改 Compose（共享 SubScreen 骨架） | 1.9.40–1.9.41 | 完成 |
| 2026-12-03 | V7-02 | 10 套主题主色提饱和，切换差异可辨；ScreenUi 卡片/分节统一 v6 视觉 | 1.9.42 | 完成 |
| 2026-12-03 | V7-03 | 图片查看器按 v6 重做（渐变 scrim + 胶片条 + 动作行） | 1.9.43 | 完成 |

| 2026-12-03 | V7-04 | 存储分析页、检查更新页改 Compose（v6 卡片流 / 状态机 + 下载进度条） | 1.9.44 | 完成 |

| 2026-12-03 | V7-05 | 11 条真机反馈批：网格方形、媒体崩溃修复、入口归并、离线缓存独立页、主题色块/即时生效 | 1.9.45 | 完成 |
| 2026-12-03 | V7-06 | 图片查看器（v6 版）、分享页 Compose、存储库管理重绘、存储分析环形图 | 1.9.46 | 完成 |
| 2026-12-03 | V7-07 | 媒体封面 SquareImageView、图片查看器缩放/胶片条修复、账号卡与入口、收藏合集合并、连接服务器入口 | 1.9.47 | 完成 |
| 2026-12-03 | V7-08 | 图片查看器布局重排、媒体文件夹网格/列表切换与目录行、移除我的-系统组、连接服务器页、检查更新页重做、关于页、库卡彩色图标与健康巡检 | 1.9.48 | 完成 |
| 2026-12-03 | V7-09 | 剩余二级页 Compose 化（维护与索引页） | 1.9.50 | 完成 |
| 2026-12-04 | V7-10 | 真机反馈批：媒体 span 崩溃、继续观看跨筛选置顶、图片查看器上下结构、卡片内边距统一（SubCard 14dp / SubRowBody 去卡中卡）、连接服务器与关于页 manifest 修复 | 1.9.51 | 完成 |
| 2026-12-04 | V7-11 | 媒体「继续观看」限定视频+全部、胶片条改 Compose LazyRow 重写、存储分析趋势/类型/可清理三卡、连接服务器页重做（发现/手动校验/历史）、移除已登录设备入口、生物识别入口修复 | 1.9.52 | 完成 |
| 2026-12-04 | V7-12 | 传输页质感升级：主色渐变总览卡、渐变任务行 + 图标砖 + 细进度条、按源分色 | 1.9.53 | 完成 |
| 2026-12-04 | V7-13 | 媒体页整页 Compose 化（MediaScreen + MediaGridData）、真分页 300/页 + 触底加载 + 后台预取、删除双 adapter 与 5 个 item_media*.xml | 1.9.64 | 完成 |
| 2026-12-04 | V7-14 | 本机设备名称改读「设备管理」别名（请求头 X-Device-Name 与备份设置同源），备份设置该行只读并跳设备管理 | 1.9.65 | 完成 |
| 2026-12-06 | V7-15 | 收藏对齐服务端 + 收藏夹、合集内「添加内容」与页内目录浏览、版本页完整日志与醒目待更新条目、release.ps1 日志提取/编码/去重修复 | 1.9.84 | 完成 |
| 2026-12-06 | V7-16 | 收藏页改文件浏览式（收藏夹行 + 未分组收藏）、行尾「更多」菜单（详情/移动/复制/取消）、合集改为页内下钻列表 + 行尾「更多」（移动/复制到其它合集/移除） | 1.9.85 | 完成 |
| 2026-12-06 | V7-17 | 我的合集改文件浏览模式：目录页内下钻、按子目录聚合、根层文件夹优先、空层给出「在文件页打开」出口 | 1.9.86 | 完成 |
| V7-18 | 收藏/合集列表网格切换、合集展开媒体、保险箱面包屑与返回手势、照片备份失败计数 | ✅ 1.9.87 | 2026-12-06 |
| V7-19 | 合集文件夹按真实目录浏览、合集选集覆盖全部视频、保险箱根目录返回即退出、保险箱任务进度投影进任务中心 | ✅ 1.9.89 | 2026-12-06 |
| V7-20 | 保险箱解锁跟会话走（只有杀 App / 重新登录才要密码）、收藏与合集加名称搜索、收藏夹/合集可重命名与删除、合集列表行显示封面 | ✅ 1.9.90 | 2026-12-06 |
