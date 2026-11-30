# 当前任务（CURRENT TASK）

> 这是一个「活」文件：记录此刻正在做 / 紧接着要做的事。稳定后的结论应迁移到 [TASK_HISTORY.md](TASK_HISTORY.md)，整体状态见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)。更新时间：2026-11-30。

> 项目渊源：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**。

## 进行中

- **Android 现代化 · 波次 1（拆 MainActivity）**：A3a 已完成（`TabState` + `MainViewModel`）；A3b 进行中——媒体与传输两个 Tab 已拆成 `ui/tabs/MediaTabController` 与 `ui/tabs/TransferTabController`，共用契约 `ui/tabs/TabHost`，`MainActivity` 2537 → 2222 行（1.8.23 曾降到 1998，1.8.24–1.8.30 新增设备 / 告警 / 合集 / 对话空间等入口后回涨）。剩余：文件 Tab、设置 Tab。规划见 [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md)。
- Wave 0「重构止血」已完成并验证；服务端 Wave 1 等待确认。

## 下一步（待办）

1. **对话空间 P1**：消息搜索、引用回复、发送失败重试态、SSE / WebSocket 推送与文件浏览分享入口；Android 锁屏 / 后台通知另行评估。详见 [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md) §对话空间「现状与后续演进」。
2. **Android A3b 收尾 → A3c**：继续拆 `FileTabController`（浏览/筛选/排序/搜索/批量操作）与 `SettingsTabController`（备份/用户与设备/主题/系统信息），再把每秒轮询与 ViewBinding 收口，目标 `MainActivity` < 800 行。
3. **Web 波次 1（护栏，可并行）**：ESLint + Prettier + CI 门禁 → `@vue/test-utils` 组件测试 → `useAsync` + 错误边界 → 死代码与样式收敛，详见 [WEB_MODERNIZATION_PLAN.md](WEB_MODERNIZATION_PLAN.md)。
4. **服务端 Wave 1（待确认）**：统一 JSON 状态持久化层 → 声明式路由/权限 → 服务端按域拆文件，详见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)。
5. （可选）在 Android 7 / 14 双版本补测关键路径，含 WolActivity Compose 试点页。
6. 发布产物按 [RELEASING.md](../RELEASING.md) 执行；递增版本号时同步 `server/config.go` / `android/app/build.gradle.kts` / `web/package.json` 与 README、PLAN、CHANGELOG、AGENTS 版本表。

## 阻塞 / 风险

- 单机基本回归已通过；完整多机型 / 系统版本矩阵未覆盖。

## 最近完成

- 2026-11-30 **M39 自动异地备份**：新增服务端备份引擎（状态清单 + `VACUUM INTO` 快照 + tar.gz + 可选 AES-256-GCM），支持本机 / 外置盘 / UNC 目标、定时调度、保留轮换、失败告警与历史；Web 设置新增「异地备份」页签（立即备份 / 恢复演练），并提供 `-restore-backup` 离线恢复。服务端 1.13.0、Web 1.6.0，内嵌 UI 已重建。
- 2026-11-30 **M38 对话空间 P0**：`space.db` / WAL/SHM / `space/files/**` 纳入备份恢复；按账号与设备持久化已读游标，Web / Android 显示未读角标；新增账号配额、单文件上限、保留期、用量统计和当前账号确认清理。Web 设置新增「对话空间」页签，Android 对话页新增「管理」。Android 1.8.31（vc40）APK 与更新清单已产出；Go / Web / Android 测试和构建通过。
- 2026-11-30 **文档对齐**：按当前版本（服务端 1.12.6 / Web 1.5.1 / Android 1.8.30 vc39）更新 README、ARCHITECTURE、DATA_BACKUP、COEXISTENCE、CURRENT_TASK、TASK_HISTORY、ROADMAP_BACKLOG、FEATURE_ROADMAP、WEB/ANDROID 现代化规划与各子项目 README；对话空间补齐「现状与后续演进」。
- 2026-11-30 **M37 Android 1.8.30**：保险箱单文件 / 批量 / 打包 / 菜单下载统一保存到设置选择的 SAF 下载目录，未选择时存系统「下载/LinNasPro」；删除确认明确永久删除不进回收站。
- 2026-11-30 **M36 服务端 1.12.6 / Android 1.8.29**：Web 登录闲置锁定默认 7 天并迁移旧值；保险箱会话 24h 滑动续期、进程内保持解锁；导入改「先搬入后自动加密」并支持目录 / 多选；`vault_tasks.json` 后台任务与进度持久化；Android 保险箱长按多选、批量操作、移入保险箱选目标；上传任务落盘可续传。
- 2026-11-30 **M35 服务端 1.12.5 / Android 1.8.28**：对话空间来源名称取设备别名（改名即时生效）；Android 按本机设备 ID 正确左右分栏并显示来源。
- 2026-11-30 **M34 服务端 1.12.4 / Web 1.5.1 / Android 1.8.27**：对话空间来源端（设备 / 平台标签）、气泡样式重写；设备按 IP 归并、`X-Device-Id` 统一携带；设备页在线状态；上传限速即时生效。
- 2026-11-30 **M33 Android 1.8.26**：上传 / 下载默认不限速，设置页新增可选上传限速；保险箱导入多选；长按批量选择并新增「移入保险箱」。
- 2026-11-29 **M32 服务端 1.12.3 / Android 1.8.25**：传输速度移到卡片左下角、文件间并行上传 4 路；多选上传改 `OpenMultipleDocuments`；`/api/backup/prefs` 持久化备份目录与指纹；设备按 `X-Device-Id` 去重归并。
- 2026-11-29 **M31 服务端 1.12.2 / Android 1.8.24**：16 MiB 分片、`.part` 句柄常驻、下载分段重试、转码 seek 缓存、播放三级兜底、SQLite 索引、Web 长列表分批；Android 设备管理 / 告警中心 / 存储分析 / 正文搜索 / 继续观看。
- 2026-11-29 **M30 Web 1.5.0**：存储空间 7 页签共用工具栏与偏好、概览库卡、趋势多库面积图、大文件筛选分页与批量回收、重复文件保留策略、巡检定位、自动整理试运行与作业分页。
- 2026-11-29 **M29 服务端 1.12.0 / Web 1.4.4 / Android 1.8.23**：阶段 C 加固（优雅关闭 / 日志轮转 / 请求 ID / 路由表 / 缩略图调度 / IO 限流 / lockouts）、阶段 D；修复播放器浮窗、音乐心形收藏、保险箱面包屑。
- 2026-11-29 **M28 服务端 1.11.0 / Web 1.4.0 / Android 1.8.22**：阶段 B（快捷键与多选、FTS5、会话 token 哈希、媒体分批渲染）；修复空合集空白、加入合集无反应、浮窗越界、画中画取消后停播等。
- 2026-11-29 **M27 服务端 1.10.0 / Web 1.3.0 / Android 1.8.21**：合集、媒体隐藏全端、搜索列表/网格切换、Web 可拖动浮窗与 PiP、Android 真实宽高比 PiP、保险箱弹窗可滚动。
- 2026-11-29 **M26 服务端 1.9.1 / Web 1.2.1 / Android 1.8.20**：保险箱旧数据接管、系统目录过滤、保险箱 rename/move/copy/info/zip、Web/Android 保险箱站内查看与操作。
- 2026-11-29 **M25 服务端 1.9.0 / Web 1.2.0 / Android 1.8.19**：保险箱 AES-256-GCM 静态加密、文件夹搜索、5GB 未知大小上传修复。
