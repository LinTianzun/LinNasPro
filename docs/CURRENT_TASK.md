# 当前任务（CURRENT TASK）

> 这是一个「活」文件：记录此刻正在做 / 紧接着要做的事。稳定后的结论应迁移到 [TASK_HISTORY.md](TASK_HISTORY.md)，整体状态见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)。更新时间：2026-12-03。

> 项目渊源：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**。

## 进行中

- （无）Web 管理端 IA v2 的 #4 组件拆分 / #5 聚合闭环 / #10 效率增强 / #9 大目录性能已全部收尾并提交（分支 `feat/web-ia-v2`，最新 c91b502），工作区干净、E2E 51 例全绿。下一步等确认后再开新阶段。
- Android 现代化 · 波次 1（拆 MainActivity）：A3a 已完成（`TabState` + `MainViewModel`）；A3b 停在媒体 / 传输两个 Tab 已拆（`ui/tabs/MediaTabController`、`TransferTabController`、`TabHost`），剩余文件 Tab、设置 Tab，规划见 [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md)。

## 下一步（待办）

1. **Web IA v2 剩余候选**（优化清单 §12.10 P2 未做项）：面包屑下拉直达兄弟目录、移动 / 复制前空间提示、分享 / 回收站 / 合集 / 设备等长列表统一分页、图片 `decoding="async"` 铺开；`StorageView` 七页签拆分（§12.10 P1#5 遗留）。
2. **Web 出包**：确认要发布时执行 `cd web && npm run build:embed` → `cd server && go build …` → `scripts/release.ps1 -ServerOnly`（当前 Web 2.0.0 / 服务端 1.18.8）；`server/ui/dist` 已随本批提交同步。
3. **对话空间 P1 剩余**：文件浏览「分享到对话空间」、Android 锁屏 / 后台通知、多人会话与安全审计。详见 [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md)。
4. **Android A3b 收尾 → A3c**：继续拆 `FileTabController` 与 `SettingsTabController`，再把每秒轮询与 ViewBinding 收口，目标 `MainActivity` < 800 行。
5. **服务端 Wave 1（待确认）**：统一 JSON 状态持久化层 → 声明式路由/权限 → 服务端按域拆文件，详见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)。
6. （可选）在 Android 7 / 14 双版本补测关键路径，含 WolActivity Compose 试点页。
7. 发布产物按 [RELEASING.md](../RELEASING.md) 执行；递增版本号时同步 `server/config.go` / `android/app/build.gradle.kts` / `web/package.json` 与 README、PLAN、CHANGELOG、AGENTS 版本表。

## 阻塞 / 风险

- 单机基本回归已通过；完整多机型 / 系统版本矩阵未覆盖。

## 最近完成

- 2026-12-03 **Web IA v2 收尾（#4 / #5 / #10 / #9，Web 2.0.0 / 服务端 1.18.8）**：`BrowseView.vue` 拆出 `FileToolbar` / `FileList` / `FileGrid` / `DetailPanel` 与 `useBrowseSelection`；收藏与回收站「定位到所在库」，合集 / 分享 / 回收站补齐复制链接、访问统计、撤销、恢复、彻底删除与清空；删除撤销、批量进度、上传同名冲突三选一、拖到左栏、最近访问、列头排序、`Ctrl+L`；大目录虚拟滚动（>120 项窗口化）与缩略图强缓存头 + 条件请求。验证：Web Vitest 248 例 / 36 文件、E2E 51 例、Go 全量测试通过。提交 3ffb0ae…c91b502（详见 [PLAN.md](../PLAN.md) 与 TASK_HISTORY）。
- 2026-12-01 **M64 传输页崩溃修复与对话空间多选复制**：Room 迁移后主线程查询导致传输页崩溃，数据库允许主线程查询；对话空间双端支持消息复制与多选复制（Web 单条复制 / 多选按钮 + 底部已选条；Android 长按「多选复制」+ 顶部已选条），引用回复保留。服务端 1.18.3、Web 1.10.3、Android 1.8.50（vc59）。
- 2026-12-01 **M63 文件夹收起覆盖视频 / 音频**：媒体库文件夹视图改为超过一行即可收起，视频 / 音频中正好两行的文件夹也有按钮并可正常收起；一行及以内仍不显示。服务端 1.18.2、Web 1.10.2。
- 2026-12-01 **M62 清理反馈与媒体体验修复**：重复文件批量清理后立即从结果中剔除并在弹窗显示进度 / 剩余组数；相册备份把回收站纳入存在性判断，清理过的照片不再重新上传；媒体库文件夹视图按实际列数判断行数（>2 行才可收起，预览一行），入口改名「文件夹」；Android 媒体库首屏 300 条渐进渲染 + 60 秒类型缓存。服务端 1.18.1、Web 1.10.1、Android 1.8.49（vc58）。
- 2026-12-01 **M61 照片备份状态与多设备管理**：Android 相册备份上报每台设备的最近状态（开关 / 目录 / 仅 Wi-Fi / 结果 / 上传跳过失败 / 指纹数），服务端按账号 + `X-Device-Id` 保存（`backup_prefs.json` 的 `devices`），新增上报 / 列表 / 删除接口；Web 设备页新增「照片备份」面板（健康度、最近运行、结果与数量、移除记录），Android 设置页详情同步展示多设备状态。服务端 1.18.0、Web 1.10.0、Android 1.8.48（vc57）。
- 2026-11-30 **M44 Android 设置重构与体验优化**：设置页按类别拆二级页（连接与账号 / 内容与服务 / 管理与维护 / 传输与外观），首页仅保留分类入口；对话空间通知移入「对话空间 → 管理」；添加存储库移入「存储库管理」右上角；操作日志改为概览卡 + 按日期分组 + 筛选；存储库行新增容量进度条；上传 / 设置页更多菜单隐藏新建文件夹与类型 / 大小 / 时间筛选；服务端 ffprobe / 视频缩略图子进程隐藏窗口。服务端 1.15.2、Android 1.8.36（vc45）。
- 2026-11-30 **M43 相册备份去重 + 重复文件清理**：新增 `POST /api/backup/exists` 按索引查询备份目录（含子目录）同名同大小文件，Android 备份根层未命中时批量查询并跳过；重复文件默认保留路径更长（层级更深）的文件，新增一键勾选 / 取消全选，清理失败提示首个错误；删除对陈旧文件幂等成功并重试 Windows 占用。服务端 1.15.1、Web 1.8.1、Android 1.8.35（vc44）。
- 2026-11-30 **M42 Android 系统分享面板**：新增 `ShareReceiverActivity`，其他 App 可把文件 / 多文件 / 文字分享进来，选择发送到对话空间或上传到最近存储库目录；未登录提示登录；未知大小文件缓存兜底。Android 1.8.34（vc43）。
- 2026-11-30 **M41 文件分享 + 后台通知 + 存储页补全**：文件浏览分享到对话空间（链接附件，不复制不占配额）；Android 15 分钟后台通知与设置开关；存储页类型下钻、预计写满、建议操作、库健康与骨架 / 空态。服务端 1.15.0、Web 1.8.0、Android 1.8.33（vc42）。
- 2026-11-30 **M40 对话空间 P1 + 搜索增强**：消息搜索 / 引用回复 / 失败重试 / 音视频站内播放；新增 SSE 实时推送（断线回退轮询）；PDF 正文索引与搜索排序、最近搜索、「仅 PDF」筛选。服务端 1.14.0、Web 1.7.0、Android 1.8.32（vc41）。
- 2026-11-30 **M39.1 备份线收尾**：新增 stale 健康告警（超过 2 倍间隔且不少于 48 小时未成功）、成功完成通知（告警中心 info，约 1 小时后自动恢复）与状态字段 `health` / `lastSuccessAt` / `staleAfterHours`；Web 设置展示健康状态与最近成功时间。服务端 1.13.1、Web 1.6.1。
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
