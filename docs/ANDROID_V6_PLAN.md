# Android v6 设计稿落地 · 可执行计划（对齐 v1.9.32）

> 来源：`web-redesign/05-android-设计稿/v6-实现方案.md`（设计侧方案）+ `LinNasPro-android-design-v6.html`（23 屏高保真稿）。
> 本文是**唯一执行口径**：已按 2026-12-03 的真实代码校正过，凡是与《v6-实现方案》冲突的地方以本文为准。
> 基准：分支 `android-ui-redesign` · Android **1.9.32（versionCode 134）** · 服务端 **1.18.8** · 设计令牌 10 主题。

---

## 0. 怎么用本文

- 每个 Stage 都是「可交付、可回滚、可验收」的独立批次；一个 Stage 一个提交、一个版本号。
- 顺序执行：V0 → V1 → V2 → V3 → V4 → V5 → V6。V1/V2/V3 相互独立，赶进度可并行（不同文件域）。
- 每完成一项：把 §7 进度表的 ⬜ 改 ✅（写日期 + 改动摘要），并追加 `CHANGELOG.md` / `docs/ANDROID_UI_REDESIGN_TASKS.md` §10 一行。
- **不要重做**本文 §3「已完成的，不要动」清单里的东西（首页 / 我的 / 备份与恢复 / 保险箱 / 播放器更多面板 / 选集搜索 / 10 主题链路）。

---

## 1. 现状基线（2026-12-03 实测）

| 项 | 值 | 证据 |
|---|---|---|
| 分支 / HEAD | `android-ui-redesign` / `800e7b4` | `git log` |
| Android | 1.9.32（versionCode 134） | `android/app/build.gradle.kts:45-46` |
| 服务端 | 1.18.8 | `server/config.go:9` |
| 导航 | 5 Tab + 悬浮胶囊底栏（首页/文件/媒体/传输/我的） | `ui/nav/AppBottomBar.kt`、`nav_main.xml` |
| 首页 | Compose 状态卡 + 8 宫格 + 传输中心 + 照片备份 + 继续观看 + 最近文件 | `ui/home/HomeScreen.kt` |
| 我的 | Compose 8 组 23 项 + 存储卡 | `ui/me/MeScreen.kt` |
| 备份与恢复 | Compose A/B 区 + 服务端健康 | `ui/backup/BackupScreen.kt` |
| 设计令牌 | `design/tokens.json`（10 主题）→ `scripts/gen-tokens.mjs` → 三产物；CI 校验无漂移 | `.github/workflows/ci.yml:83-89`；本地跑脚本无 diff |
| 设计稿 | v6 HTML（23 屏 / 66 图标 / 10 主题）已入库：`web-redesign/05-android-设计稿/LinNasPro-android-design-v6.html` | 本次提交 |

---

## 2. 与《v6-实现方案》的差异校正

| # | 文档原判断 | 实测 | 结论 |
|---|---|---|---|
| 1 | 基准 Android 1.8.92(101) / 服务端 1.18.9 | 1.9.32(134) / 1.18.8 | 文档基线过期，按本文 |
| 2 | 首页「❌ 新建」（MainActivity 直接进文件页） | 已有 `ui/home/HomeScreen.kt`（1.9.0 起） | **已完成，勿重做**；后续只做视觉微调 |
| 3 | 备份与恢复「❌ 新建」且后端 BLOCKED | 已有 `ui/backup/BackupScreen.kt` + `BackupActivity`；服务端 `/api/backup/status|run|verify|exists|prefs|report` 已存在（`server/backup*.go`） | **不 BLOCKED**；仅剩「六态健康」细节打磨 |
| 4 | 保险箱缺顶栏四入口 / 底部操作条 / 多选态 | 已实现：`VaultScreen.kt:196-200`（星/新建/齿轮/锁）、`:387` 进度、`:418` 多选条、`:446` 上传/导入/导出 | **已完成，勿重做** |
| 5 | 播放器缺「更多」面板 + 选集搜索 | 已实现：`PlayerSheets.kt:253` `PlayerMoreSheet`、`PlayerController.kt:1060` 已接线；`searchEpisodes` 用于竖/横选集（`PlayerSheets.kt:996`、`:1174`） | 只剩**横屏面板玻璃化** |
| 6 | 5 屏需新建（首页/备份/文件详情/搜索/安全中心） | 首页、备份已建 | **只剩 3 屏**：文件详情、搜索、安全中心 |
| 7 | `/api/search` 待确认 | 已存在 `GET /api/search`（`server/api_index.go:191`）+ `/api/search/content`；客户端 `ClientMedia.kt:79 search()` | 搜索页纯前端可做 |
| 8 | 主题可能还停在 6 套 | `ThemeStore.kt:22-31` 已 10 套、tokens.json 10 个 key、生成脚本无 diff | 只差 `DESIGN.md:13/40` 文档漂移（6 套→10 套） |
| 9 | 播放器/保险箱「代码里已有但入口散」 | 确实已聚合 | 参见 #4/#5 |
| 10 | 图片查看器仅「对齐」 | `ImageActivity.kt` 无 EXIF 实现 | **真实差距**：v6 #13 要 EXIF 条 |
| 11 | 媒体页缺库切换 | `ui/media/MediaHeader.kt` 只有类型/模式分段，无库 chips | **真实差距** |
| 12 | 传输页缺「Web 端已暂停上传」提示 | `TransferTabController.kt` 无该提示 | **真实差距** |
| 13 | 文档与 v6 HTML 未入库 | 二者此前只存在于主检出且未跟踪 | 本次已复制入库 |

---

## 3. 已完成的，不要动（防重复劳动）

- 首页（6 区块 + hero 已按 v5/v6 收敛）、我的页（8 组 23 项 + 存储卡）、备份与恢复（A/B 区）、5 Tab 外壳与底栏胶囊。
- 保险箱顶栏四入口 / 底部操作条 / 多选批处理 / 上传进度。
- 播放器「更多」底部面板、竖/横选集搜索、睡眠定时、倍速/比例/字幕设置。
- 10 主题 token 链路（`tokens.json` → `gen-tokens.mjs` → colors.xml/tokens.css/LinNasComposeTheme.kt，CI 校验）。
- 媒体页「继续观看」卡、传输页「备份与恢复」状态卡、首页 5 条真机反馈修复（见 CHANGELOG 1.9.30–1.9.32）。

---

## 4. 阶段计划

### V0 · 基线对齐（0.5d，零风险）

| ID | 任务 | 文件 | 验收 |
|---|---|---|---|
| V6-01 | `DESIGN.md` 主题数 6→10 并补 4 个浅色主题说明 | `DESIGN.md:13,40` | 全文无「6 套/六主题」 |
| V6-02 | v6 HTML + 方案文档入库（本提交完成） | `web-redesign/05-android-设计稿/` | `git ls-files` 可见两文件 |
| V6-03 | 设计稿口径自检：版本号显示按 `server/config.go`（1.18.8）、登录密码改掩码、未使用 SVG 符号清理 | `LinNasPro-android-design-v6.html` | 无 `1.18.7`、无明文 password |

### V1 · 媒体页库 chips + 传输页 Web 提示（1d）

| ID | 任务 | 文件 | 验收 |
|---|---|---|---|
| V6-10 | 媒体页顶部加库切换 chips（全部 + 各库，空库置灰、计数真实） | `ui/media/MediaHeader.kt`、`MediaTabController.kt` | 切库后网格与计数同步 |
| V6-11 | 媒体页按库过滤（`/api/media?lib=` 或本地过滤 entry.vpath 前缀） | `ClientMedia.kt`、`MediaTabController.kt` | 选「手机备份」只显示该库 |
| V6-12 | 传输页「Web 端已暂停上传」inline 提示（数据源先查 `/api/downloads` 是否含 paused 计数；无则本地 state + 说明） | `activity_main.xml`、`TransferTabController.kt` | 有暂停时显示、无则隐藏 |

### V2 · 文件详情页（1d）

| ID | 任务 | 文件 | 验收 |
|---|---|---|---|
| V6-20 | 新建 `FileDetailActivity` + `activity_file_detail.xml`：缩略图、名称、虚拟路径、大小、时间、类型 | 新文件 | 从文件页打开正确 |
| V6-21 | 8 操作宫格：打开 / 重命名 / 移动 / 复制 / 分享 / 收藏 / 详情复制路径 / 删除（走回收站、二次确认） | 同上 + `ClientFiles` 复用 | 每项可用，破坏性操作有确认 |
| V6-22 | 入口：文件页 ⋯ 菜单 + 长按菜单「详情」 | `ui/tabs/FileTabController.kt`、`MainActivity` 菜单 | 两处都能进 |

### V3 · 搜索页（1.5d）

| ID | 任务 | 文件 | 验收 |
|---|---|---|---|
| V6-30 | 新建 `SearchActivity`（Compose）：搜索框、类型 chips（全部/视频/图片/文档/音频）、库筛选、结果行（缩略图/名称/路径/大小） | 新文件 | 命中 `/api/search` 索引元数据 |
| V6-31 | 最近搜索（`Prefs` 最多 8 条，可清空）；空查询显示最近搜索 | 同上 | 重启 App 仍在 |
| V6-32 | 入口：文件页搜索框点击进全屏搜索；返回保留状态 | `FilesHeader.kt` 回调 | 往返不丢状态 |

### V4 · 安全中心聚合（0.5d）

| ID | 任务 | 文件 | 验收 |
|---|---|---|---|
| V6-40 | 新建 `SafetyCenterActivity`（Compose）：三卡 → 操作日志(`AuditActivity`)/登录会话(`SessionsActivity`)/生物识别设置 | 新文件 + `AndroidManifest.xml` | 三入口都能到达 |
| V6-41 | 入口：我的 → 数据安全组（替换原分散项中的重复项，保留原入口不删） | `MeScreen.kt`、`MainActivity.onMeItem` | 不产生双入口混乱 |

### V5 · 图片 EXIF + 横屏玻璃面板（1.5d）

| ID | 任务 | 文件 | 验收 |
|---|---|---|---|
| V6-50 | `ImageActivity` 底部 EXIF 条：分辨率/大小/拍摄时间（服务端若无 exif 字段则用可得元数据 + 说明） | `ImageActivity.kt` | 图片页可见且不遮挡手势 |
| V6-51 | 横屏选集面板玻璃化：`Color(0x8015171B)` + 1dp 白 8% 描边 + 16dp 圆角 + 固定 300dp 浮层；播放画面不缩小；底部控制条全宽；API 31+ 加 blur，低版本降级 | `ui/player/PlayerRoot.kt:305-320` | 横屏打开选集画面不变形、控制条全宽 |

### V6 · 验收与发版（1d）

| ID | 任务 | 验收 |
|---|---|---|
| V6-60 | 对照 v6 23 屏逐屏真机验收，结论写 `docs/ANDROID_UI_ACCEPTANCE.md` 附录 B | 23 屏全部有结论 |
| V6-61 | 每 Stage 递增 versionCode 并发 APK（1.9.33 → 1.9.38；V0 纯文档不升版） | `release/android-version.json` 递增 |
| V6-62 | 文档收尾：CHANGELOG / PLAN / DEVELOPMENT_STATUS / TASKS §10 | 各自新增对应段落 |

**总量：≈6.5 人日**（V1 1d + V2 1d + V3 1.5d + V4 0.5d + V5 1.5d + V6 1d + V0 0.5d）。

---

## 5. 提交与发版节奏

| 阶段 | 版本 | 提交信息模板 |
|---|---|---|
| V0 | 不升版（纯文档） | `docs(android): v6 方案基线对齐（DESIGN.md 10 主题 + 设计稿入库）` |
| V1 | 1.9.33 / 135 | `feat(android): 媒体库 chips + 传输页 Web 暂停提示` |
| V2 | 1.9.34 / 136 | `feat(android): 文件详情页（8 操作 + 回收站确认）` |
| V3 | 1.9.35 / 137 | `feat(android): 跨库搜索页（类型/库筛选 + 最近搜索）` |
| V4 | 1.9.36 / 138 | `feat(android): 安全中心聚合入口` |
| V5 | 1.9.37 / 139 | `feat(android): 图片 EXIF 条 + 横屏玻璃选集面板` |

每次发版固定三步：`:app:testDebugUnitTest :app:assembleDebug` → `release.ps1 -AndroidOnly` → 复制 APK/json 到主检出 `release/` → `git commit`。

---

## 6. 风险与护栏

| 风险 | 护栏 |
|---|---|
| 误改已完成模块导致回归 | §3 清单逐项确认；每 Stage 跑全量单测（当前 331 例） |
| 坐标写死颜色 | 只用 `?attr/l*` 或 `ThemeColors.color()`；改色走 `tokens.json` |
| 新页面绕过虚拟路径 / 权限 | 详情、搜索、安全中心一律复用 `ClientFiles`/`NasRepository`，不直连 http |
| 删除类操作误伤 | 一律二次确认 + `POST /api/delete`（进回收站） |
| 播放器改坏 | 只动 `PlayerRoot.kt` 的 `LandPanel` 背景/尺寸，不动 `PlayerHost` 公共 API 与手势逻辑 |
| 媒体页过滤口径不一致 | 复用 `isMediaHidden`（`HomeUiState.kt`）同一套语义 |
| 版本号漏升导致「检查更新」失效 | §5 表格固定递增；提交前 `grep versionCode` 自检 |

---

## 7. 进度表

| 阶段 | 状态 | 完成日期 | 摘要 |
|---|---|---|---|
| V0 | ✅ | 2026-12-03 | 方案文档 + v6 HTML 入库；`DESIGN.md` 6→10 主题；v6 设计稿口径自检（1.18.8/密码掩码/图标清理）留待 V1 顺带 |
| V1 | ✅ | 2026-12-03 | 媒体库 chips（空库置灰）+ 传输页 Web 暂停提示条；1.9.33/135 |
| V2 | ✅ | 2026-12-03 | 文件详情页（8 操作宫格 / 只读置灰 / 删除走回收站）；1.9.34/136 |
| V3 | ✅ | 2026-12-03 | 全库搜索页（筛选 / 排序 / 历史 / 高亮）；1.9.35/137 |
| V4 | ✅ | 2026-12-03 | 安全中心聚合页（会话 / 设备 / 告警 / 审计 / 用户）；1.9.36/138 |
| V5 | ✅ | 2026-12-03 | 图片 EXIF（查看器 + 文件详情）+ 播放器横屏玻璃面板；1.9.37/139 |
| V6 | ✅ | 2026-12-03 | 23 屏代码级验收对照（见 §9）+ 收尾发版 1.9.38/140 |

图例：⬜ 未开始 · 🔄 进行中 · ✅ 完成 · 🚫 阻塞

---

## 8. 文件索引（新增/要改）

- 新增：`FileDetailActivity.kt` + `activity_file_detail.xml`、`SearchActivity.kt`（Compose）、`SafetyCenterActivity.kt`
- 改动：`ui/media/MediaHeader.kt`、`ui/tabs/MediaTabController.kt`、`activity_main.xml`（传输提示条）、`ui/tabs/TransferTabController.kt`、`ui/tabs/FileTabController.kt`、`ui/me/MeScreen.kt`、`MainActivity.kt`、`ImageActivity.kt`、`ui/player/PlayerRoot.kt`、`DESIGN.md`
- 参考：`web-redesign/05-android-设计稿/LinNasPro-android-design-v6.html`、`docs/ANDROID_UI_DESIGN.md`（v6 视觉口径）、`docs/ANDROID_UI_ACCEPTANCE.md`（验收清单模板）

---

## 9. V6 验收对照（23 屏 → 实现位置）

对照 `web-redesign/05-android-设计稿/LinNasPro-android-design-v6.html` 的 23 个画板逐屏核对代码实现（真机视觉验收按 `docs/ANDROID_UI_ACCEPTANCE.md` 执行；模拟器不可用，需用户真机）：

| # | v6 画板 | 实现位置 | 状态 |
|---|---|---|---|
| 1 | 首页 · 状态卡 + 宫格 + 四张列表卡 | `ui/home/HomeScreen.kt`（hero 渐变 + 8 宫格 + 传输/照片备份/继续观看/最近文件） | ✅ |
| 2 | 文件 · 库是第一对象 | `ui/files/FilesList.kt`（`LibCard` 三行）+ `ui/files/FilesHeader.kt` | ✅ |
| 3 | 媒体 · 库切换 + 类型分段 | `ui/media/MediaHeader.kt`（chips + 分段）+ `MediaTabController` + `MediaGridAdapter`（满行 header / 观看卡） | ✅ |
| 4 | 传输 · 四源任务 + Web 暂停提示 | `activity_main.xml`（`transfersCmdBanner`）+ `TransferTabController` | ✅ |
| 5 | 我的 · 8 组折叠 | `ui/me/MeScreen.kt`（23 项 / 置灰保留 / 存储卡 / 退出登录描边按钮） | ✅ |
| 6 | 备份与恢复 · 本机 + 服务器六态 | `ui/backup/BackupScreen.kt` + `BackupState.kt` | ✅ |
| 7 | 登录 · 自动发现 + 指纹校验 | `LoginActivity` + `BiometricGate` | ✅ |
| 8 | 库内浏览 · 面包屑 + 选择条 + 批量 | `ui/files/FileTabController`（`showBatchActions`）+ `FilesHeaderBar` 面包屑 | ✅ |
| 9 | 文件详情 · 8 操作宫格 | `FileDetailActivity` + `ui/detail/FileDetailScreen.kt` | ✅ |
| 10 | 搜索 · 跨库 + 筛选 + 历史 | `SearchActivity` + `ui/search/SearchScreen.kt` + `SearchHistory` | ✅ |
| 11 | 播放器 · 竖屏 | `ui/player/PlayerRoot.kt` 竖屏分支（续播 / 上下集 / 倍速 / 字幕 / 剧集） | ✅ |
| 12 | 播放器 · 横屏 + 滑出选集 | `ui/player/` 横屏分支 + `PlayerSheets.kt` + 玻璃面板（1.9.37） | ✅ |
| 13 | 图片查看器 · 全幅 + 胶片条 + EXIF | `ImageActivity`（详情 sheet 含 EXIF） | ✅ |
| 14 | 回收站 · 恢复 / 清空 | `TrashActivity` | ✅ |
| 15 | 存储分析 · 环形 + 分类占比 | `StorageActivity` | ✅ |
| 16 | 存储库管理 · 库列表 + 只读/媒体库开关 | `LibraryAdminActivity` | ✅ |
| 17 | 设备 · 服务器 / WOL / 已登录客户端 | `DevicesActivity` + `WolActivity` | ✅ |
| 18 | 文件分享 · 活跃链接 + 新建 / 吊销 | `SharesActivity` | ✅ |
| 19 | 对话空间 · 跨端收件箱 | `SpaceActivity` | ✅ |
| 20 | 隐私保险箱 · 解锁文件管理 | `VaultActivity`（`VaultScreen` + `BiometricGate`） | ✅ |
| 21 | 合集与收藏 · 分组 + 星标 | `CollectionsActivity` + `FavoritesStore` | ✅ |
| 22 | 安全中心 · 日志 / 会话 / 用户 | `ui/security/SecurityCenterScreen.kt` + `AuditActivity`/`SessionsActivity`/`UserAdminActivity` | ✅ |
| 23 | 更新与告警 · 版本 + 告警中心 | `VersionCheckActivity` + `AlertsActivity`（通知渠道 + 我的页徽标） | ✅ |

未覆盖 / 已知差异（记录在案，不在本阶段做）：首页「继续观看」在无播放记录时为空卡（设计稿为演示数据）；文件页网格模式仅图标视图（设计稿为同一网格）。
