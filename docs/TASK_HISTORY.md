# 任务历史（TASK HISTORY）

> 记录已完成的任务 / 里程碑与近期提交。详细逐项见 [PLAN.md](../PLAN.md)；当前状态见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)，正在做的事见 [CURRENT_TASK.md](CURRENT_TASK.md)。

## 里程碑演进

| 里程碑 | 日期 | 组件 / 版本 | 主要内容 |
|---|---|---|---|
| M72 | 2026-12-05 | 服务端 1.18.23 / Web 2.3.7 / Android 1.9.70 (vc172) | `feat/web-ia-v2` 合回 `main`:main 从此是「Android + Web 2.x」完整线(此前主线 Web 仍 2.0.0);合入分支侧 Web 2.3.7 全部功能与 main 侧 Android 1.9.70(Compose 设计系统 / 字阶 / hero 深色化);冲突仅 7 个文档(取分支侧内容,并把合并说明里的 Android 版本补成 1.9.70 / vc172),`web/` 与 `server/*.go` 零冲突;`server/ui/dist` 与 `server/config.go` 均取分支侧,无需重新构建即可发布;合并后 `go vet`/`go test`、`vue-tsc`、Vitest 复验通过 |
| M71 | 2026-12-05 | 服务端 1.18.22 / Web 2.3.6 / Android 1.9.69 (vc171) | 与 main 合并:合入 main 的 104 个提交——Android 回到 Compose 化 + i18n 第四期 + SSE 任务流(1.9.69 / vc171),Web 保持本分支 2.3.6(主线 Web 仍 2.0.0);冲突仅 8 个文档/版本表 + 3 个 Android 文件(取 main 版),`web/` 与 `server/*.go` 零冲突;合并后 Go 全绿、Vitest 300 例、Playwright 115 例、exe 冒烟 `/api/counts` `/api/tasks/stream` `/api/favfolders` `/api/vault/series` `/api/shares/update` 共存;遗留 Android 两项优化待在新 Compose 结构上重放 |
| M70 | 2026-12-04 | 服务端 1.18.21 / Web 2.3.5 | 流式内容宽度 + 媒体库播放语义 + 合集与收藏夹整理:主内容宽度 `clamp(1120px, 84vw, 2160px)`(修上一轮固定 1280 造成宽屏两侧空白);媒体库「播放」按当前类型进入对应界面(播放器 / 图片查看器 / 页内音乐播放界面),不再与类型互斥,深链换类型自动退出;合集内嵌页去掉第二套视图切换并新增「添加内容」弹窗(浏览存储库勾选加入);收藏夹改文件夹式卡片并支持把收藏拖拽归档;设置导航选中态改实心主色胶囊;保险箱解锁卡垂直居中;三态收口第二批 7 处改 `LnEmptyState`;`BrowseView` 拆出 `aggRows.ts`(6 例单测)与 `useRecentDirs.ts`。测试:Vitest 42 文件 300 例、Playwright 115 例、Go 全绿 |
| M69 | 2026-12-04 | 服务端 1.18.20 / Web 2.3.4 | 按《Web 设计评估》修复:主内容 1280px 居中(首次用 `--page-max`)、页头标题统一 24/700 且 10 页补 ≤720 降级、我的文件删重复容量条并修右栏 0 值统计、聚合范围骨架屏+统一空态(`LnSkeleton`/`LnEmptyState`)、概览活动过滤 `/api/...`、媒体库轴标签、移动端三处硬伤(对话空间隐藏 FAB、设置首节展开、我的文件详情抽屉)、登录按钮文案与焦点可达性。测试:Playwright 111 例(新增 layout 5 例)、Vitest 41 文件 294 例、Go 全绿 |
| M68 | 2026-12-04 | 服务端 1.18.19 / Web 2.3.3 | 媒体库隐藏参与查重 + 收藏/合集就地观看 + 媒体库「播放」互斥 + Web 设计评估:重复文件扫描不再排除「仅媒体库隐藏」路径(`server/analysis.go` 去掉 `req.Exclude` 合并与 `hiddenFilesClause`,新增 `dup_media_hide_test.go` 断言隐藏目录 3 份同内容文件成 1 组),「完全隐藏」仍完全不参与;收藏与合集里的视频/音乐/图片在当前页就地播放/看图(`BrowseView.openAggMedia`、`ComboView.open` 走播放器 store),文件夹仍定位、其它类型仍下载;媒体库「播放」从视图段移到类型段末尾成为互斥选项(选中后类型/视图不再高亮、视图按钮禁用,点任一类型或视图退出)。新增 `docs/WEB_DESIGN_EVALUATION.md`(20 页评分、三档尺寸实测、三态分裂与移动端硬伤、30 条带行号改进清单、3 批顺序)。测试:新增 `dup_media_hide_test.go`、`aggregate.spec.ts` 2 例、`combo.spec.ts` 互斥例;Vitest 41 文件 294 例、Playwright 105 例、Go 全绿 |
| M67 | 2026-12-04 | 服务端 1.18.18 / Web 2.3.2 | 系统设置「存储库与索引」下沉一层:新增「存储库与隐藏规则」,每个存储库一张卡,把「完全隐藏(既不显示也不索引)」与「仅媒体库隐藏(仍可搜索)」做成标签式编辑——输入相对路径回车/添加、标签 × 移除、「从目录选择」自动换算相对库根,校验盘符/UNC 绝对路径、`..` 越界、超长与重复;按库保存并显示未保存状态,保存时整体回传只读/启用避免重置。服务端 `POST /api/libs/update` 增加 `mediaHide` 并复用 `setMediaHide`(归一/去重/祖先覆盖后代),排除规则清洗收紧。新增 `server/lib_rules_test.go` 3 例、`web/src/components/settings/libRules.test.ts` 12 例、`web/e2e/settings.spec.ts` 3 例;Vitest 41 文件 / 294 例、Playwright 全量、Go 全绿 |
| M66 | 2026-12-04 | 服务端 1.18.17 / Web 2.3.1 | 音乐播放改为媒体库页内展开（侧栏去掉独立「音乐」）；收藏夹与合集改为原地打开（`ComboView` 支持 `embedded`），「我的收藏」右上角新增「新建收藏夹」，分享列表模式单行紧凑化；顶栏右侧分三组加竖线分隔、图标 34×34 命中区并补回缺失浮层定位；系统设置页视觉重做（分节卡 / 字段行节奏 / 自绘开关 / 分组导航 / 毛玻璃保存条 / 危险徽标）；服务端 release 以 `-H windowsgui` 构建消除 CMD 黑窗、日志统一落 `linnas.log` 并支持 `-console`；保险箱解锁会话持久化（DPAPI 包裹密钥、24h 滑动续期、锁定即失效）后重启无需重登。Vitest 282 例 / Playwright 全量 / Go 全绿 |
| M65 | 2026-12-01 | 服务端 1.18.4 / Web 1.10.4 / Android 1.8.53 (vc62) | 统一任务中心：服务端新增 `tasks.json` 落盘 `TaskManager` + `taskBroker`（SSE）与 `/api/tasks`（列表 / get / pause / resume / cancel / remove / stream，按账号隔离）；上传 init/chunk/complete/abort 投影为任务并支持跨端暂停（409 `upload_paused` 优雅停止、保留进度）；下载改为服务端后台打包临时 zip（可取消、`/api/downloads/file` Range 断点续传、24h TTL）+ 单文件登记；照片备份 report 支持 `state=running` 增量进度投影任务、`/api/backup/command` 下发暂停 / 重试（Android 15min 命令检查兜底）；Web 右下角任务中心面板（过滤 Tab / 进度 / 操作）+ 下载触发点全部接入。Go / Web 185 例 / Android 单测与构建、三端契约护栏通过，服务端 exe 与 Android 更新产物已生成 |
| M64 | 2026-12-01 | 服务端 1.18.3 / Web 1.10.3 / Android 1.8.50 (vc59) | 修复 Room 迁移后传输页主线程查询崩溃（`allowMainThreadQueries`，表均为小型键值数据）；对话空间双端消息复制 / 多选 / 引用：Web 新增单条复制与多选按钮、底部已选条，Android 长按菜单新增「多选复制」与顶部已选条，原有引用回复保留；多选复制跳过空消息并以空行分隔。Web 168 例 Vitest、Go 测试、Android 单测与构建通过 |
| M63 | 2026-12-01 | 服务端 1.18.2 / Web 1.10.2 | 媒体库文件夹收起阈值从「>2 行」改为「>1 行」：视频 / 音频中正好两行的文件夹也能收起，只有一行及以内不显示按钮；按实际列数计算行数的逻辑不变。Web 单测 / 构建、Go 测试通过 |
| M62 | 2026-12-01 | 服务端 1.18.1 / Web 1.10.1 / Android 1.8.49 (vc58) | 修复重复文件清理无反馈：`/api/delete` 成功即从重复扫描结果剔除路径（含目录前缀）并重算释放空间，Web 弹窗显示进度、完成后提示剩余组数；相册备份存在性检查纳入回收站（同名同大小视为已备份），清理过的照片不再回传，指纹上限提升到 10 万；媒体库文件夹视图按实测列数判断行数，>2 行才显示收起、预览保持一行，入口改名「文件夹」；Android 媒体库改 300 条/页渐进渲染 + 60 秒类型缓存 + 过期响应丢弃。Go / Web 166 例 / Android 单测与构建通过 |
| M61 | 2026-12-01 | 服务端 1.18.0 / Web 1.10.0 / Android 1.8.48 (vc57) | 照片备份状态与多设备管理：Android 备份 Worker 每次运行上报开关 / 目录 / 仅 Wi-Fi / 结果 / 上传跳过失败与指纹数（`X-Device-Id` 归并）；服务端 `backup_prefs.json` 增加按账号的 `devices` 状态（上限 32，淘汰最久未运行），新增 `/api/backup/report`、`/api/backup/devices`、`/api/backup/devices/delete`；Web 设备页「照片备份」面板展示健康度（正常 / 有失败 / 已停滞 / 已关闭 / 待运行）、最近运行、目录与结果并可移除记录；Android 设置页详情节列出多设备状态。Go 备份设备用例、Web 7 例 Vitest、Android 编译与单测通过 |
| M60 | 2026-12-01 | 服务端 1.17.0 / Web 1.9.0 | 照片时间轴：索引新增 `taken_time`（EXIF 拍摄时间优先，缺失回退修改时间），自动迁移 + 后台回填；`/api/media` 支持日期 / 相册前缀 / 大小筛选并返回 `takenTime`，新增 `/api/media/stats`；Web 图片默认按月 / 日分组时间轴、滚动自动加载、年份 / 月份 / 大小筛选；库根一级目录自动成为相册卡片；卡片「媒体信息」展示分辨率 / 时长 / 编码 / EXIF；「重复照片」按大小 + 抽样内容识别（仅提示，删除需人工确认）。Go 测试 / vet、Web 159 例 Vitest 与构建通过，内嵌 UI 重建 |
| M45 | 2026-11-30 | 服务端 1.15.3 / Web 1.8.2 / Android 1.8.37 (vc46) | 通知中心（上传 / 备份 / 索引 / 磁盘告警聚合 + Web 铃铛面板）；首次启动创建 admin/admin 并提示改密，新增「选库 → 设账号 → 连手机」向导与 setup 状态接口；正文索引 FTS 失步自动重建重试、忙时退避，修复片段匹配越界；Android 收藏与最近访问按普通 / 保险箱分库。Go/Web/Android 测试与构建通过，服务端 exe 与 Android 更新产物已生成 |
| M44 | 2026-11-30 | 服务端 1.15.2 / Android 1.8.36 (vc45) | 设置页按类别拆二级页（连接与账号 / 内容与服务 / 管理与维护 / 传输与外观）；对话空间通知并入「对话空间 → 管理」，添加存储库并入存储库管理；操作日志重做为概览卡 + 按日期分组 + 筛选；存储库行增加容量进度条；上传 / 设置页更多菜单隐藏新建文件夹与筛选；服务端补齐 ffprobe / 视频缩略图子进程隐藏窗口，不弹 cmd。Android 编译、单测、`assembleDebug` 与发布产物通过 |
| M43 | 2026-11-30 | 服务端 1.15.1 / Web 1.8.1 / Android 1.8.35 (vc44) | 相册备份去重：新增 `POST /api/backup/exists` 按索引查询备份目录（含任意子目录）同名同大小文件，Android 根层未命中时批量查询并跳过；重复文件默认保留路径更长（层级更深）的文件，新增一键勾选 / 取消全选，清理失败提示首个错误；`/api/delete` 对陈旧文件幂等成功、Windows 占用重试。Go/Web/Android 测试与构建通过，服务端 exe 与 Android 更新产物已生成 |
| M42 | 2026-11-30 | Android 1.8.34 (vc43) | 接入 Android 系统分享面板：新增 exported `ShareReceiverActivity` 处理 SEND / SEND_MULTIPLE，支持文件 / 多文件 / 图文 / 纯文字；文件可发对话空间（合并一条消息）或上传到最近目录；未知大小文件查文件描述符或落缓存；新增 ShareIntake 单测，构建与发布产物通过 |
| M41 | 2026-11-30 | 服务端 1.15.0 / Web 1.8.0 / Android 1.8.33 (vc42) | 文件分享到对话空间（`POST /api/space/share` + `space_attachments.vpath`，链接不复制不占配额，保险箱 / 回收站拒绝）；Android WorkManager 15 分钟后台通知（增量游标、过滤本机、设置开关、Android 13 权限）；存储空间页类型下钻、预计写满、建议操作、库健康与骨架 / 空态；三端测试与构建通过，产物已生成 |
| M40 | 2026-11-30 | 服务端 1.14.0 / Web 1.7.0 / Android 1.8.32 (vc41) | 对话空间 P1：消息搜索、引用回复（快照摘要）、失败重试（同 clientId）、音视频附件站内播放；新增 SSE `/api/space/events`（按账号广播、心跳、catchup），Web/Android 优先 SSE、断线回退 10 秒轮询。搜索增强：PDF 正文索引（纯 Go、≤32MB/10s）、`/api/search` 支持 sort/order；Web 增加名称排序、最近搜索与「仅 PDF」。Go/Web/Android 测试与构建通过，内嵌 UI 与 Android 1.8.32 更新产物已生成 |
| M39.1 | 2026-11-30 | 服务端 1.13.1 / Web 1.6.1 | 备份线收尾：新增 stale 健康告警（超过 max(2×间隔, 48h) 未成功）、成功完成通知（告警中心 info，1h 后自动恢复）、状态接口 `health` / `lastSuccessAt` / `staleAfterHours`，Web 设置展示健康状态与最近成功时间；补 Go 告警用例，测试与构建通过 |
| M39 | 2026-11-30 | 服务端 1.13.0 / Web 1.6.0 | 自动异地备份：按状态清单收集应用数据，SQLite `VACUUM INTO` 一致快照，tar.gz + 可选 AES-256-GCM 分块加密，写入本机 / 外置盘 / UNC 共享；每 5 分钟检查调度，按保留份数轮换，失败进总览告警并记录历史。新增管理员接口 `system/backup/status|run|verify`，Web 设置新增「异地备份」页签（目标 / 间隔 / 保留 / 口令 / 立即备份 / 恢复演练），并提供 `-restore-backup` 离线解密校验与解压。Go 全量测试 / vet、Web 95 例与构建、`build:embed` + 服务端构建全部通过 |
| M38 | 2026-11-30 | 服务端 1.12.6 / Web 1.5.1 / Android 1.8.31 (vc40) | 对话空间 P0：备份清单与恢复自测纳入 `space.db`、WAL/SHM、`space/files/**`；按账号 / 设备持久化已读 `seq`，`space/status` 返回未读与用量，`space/read` 单调推进并夹紧到最新，发送设备同事务自动已读；Web 侧栏 / 抽屉与 Android 设置入口显示角标。新增账号配额、单文件上限、保留期与用量统计，初始化 / 逐块 / 完成上传均限制且覆盖未知大小；`space/cleanup` 支持保留期或确认后清理当前账号，Web 设置与 Android「管理」提供入口。Go / Web / Android 测试、构建与备份恢复脚本全绿，产出 1.8.31 APK / 更新清单 |
| M37 | 2026-11-30 | Android 1.8.30 (vc39) | 保险箱下载（单文件 / 批量 / 打包 / ⋯ 菜单）统一保存到设置里选择的下载文件夹（SAF）；未选择时存到系统「下载/LinNasPro」（Android 10+ MediaStore，低版本有权限写公共目录、否则退回 App 外部下载目录并提示位置）；不再落到 App 私有目录。删除确认框补充「保险箱内容永久删除、不进回收站」 |
| M36 | 2026-11-30 | 服务端 1.12.6 / Android 1.8.29 (vc38) | Web 登录闲置锁定默认 7 天并迁移旧值；保险箱会话 24h 滑动续期，Android 进程内保持解锁（登出/升级/进程重启才重新解锁）；锁定态导入/移入保险箱用已保存密码静默解锁；导入改为「先搬入后自动加密」、不带父目录链、支持目录与多选；去掉「加密现有文件」入口，明文由服务端自动加密；新增 `vault_tasks.json` 后台任务（导入/导出进度持久化、重启续跑、`/api/vault/tasks`）；Android 保险箱长按多选与批量操作、文件夹整体导入、移入保险箱先选目标目录；`TransferFormat` 统一「5.0 MB / 100.0 MB · 42%」进度文案，上传任务落盘并在启动恢复为可继续 |
| M35 | 2026-11-30 | 服务端 1.12.5 / Android 1.8.28 (vc37) | 对话空间来源名称优先取设备别名（`deviceRegistry.displayNameFor` + `applySpaceAliases`），设备管理改名后历史消息立即更新；Android `toSpaceMessage()` 补 `deviceId/deviceName/platform`，本机消息正确靠右、来源标签不再显示「其他」 |
| M34 | 2026-11-30 | 服务端 1.12.4 / Web 1.5.1 / Android 1.8.27 (vc36) | 对话空间 `space_messages` 新增 `device_id/device_name/platform`（旧库自动迁移）并按 UA 推导来源；Web / Android 气泡与来源胶囊重写；设备身份无 `X-Device-Id` 时按 IP 归并、ID 出现后吸收别名与禁止状态；Android 各 HTTP 通道统一携带设备头；设备页在线状态；上传限速即时生效并按活跃任务分摊 |
| M33 | 2026-11-30 | Android 1.8.26 (vc35) | 上传 / 下载默认不限速，设置页新增「上传限速」开关与 KB/s（`UploadService.limitBytesPerSec`，分片按速率再切小片）；保险箱导入支持多选与整目录；主列表长按进入批量选择（单击勾选、全选、取消），新增「移入保险箱」，移除「更多 → 批量选择」 |
| M32 | 2026-11-29 | 服务端 1.12.3 / Android 1.8.25 (vc34) | 传输页速度改卡片左下角独立文案；文件间并行上传 3 → 4 路、OkHttp 每主机连接 8；多选上传改 `OpenMultipleDocuments`；新增 `/api/backup/prefs`（`backup_prefs.json`，按账号保存目录 / 指纹 / MediaStore 游标）并在启动、Worker、保存设置时双向同步；上传前同名同大小兜底去重；Android 携带 `X-Device-Id / X-Device-Name`，服务端优先按设备 ID 归并并迁移旧别名 |
| M31 | 2026-11-29 | 服务端 1.12.2 / Android 1.8.24 (vc33) | 传输 / 播放性能收尾：分片 8 → 16 MiB、`.part` 句柄常驻、256 KiB 缓冲池、文件间 3 路并行；多段下载分段重试与完成位图；转码 seek 片段落盘；播放器三级兜底与 512 MB 磁盘缓存；SQLite 补 `size` / 复合索引；Web 长列表 200 项分批。Android 对齐：设备管理页、告警中心、存储分析只读页、正文搜索、继续观看、缩略图占位。`go test`、Vitest 78 例、Android 105 例与 `assembleDebug` 全绿，产出 1.8.24 APK |
| M30 | 2026-11-29 | Web 1.5.0（服务端 1.12.1 兼容增强） | 存储空间页完善：7 页签共用工具栏（存储库筛选 / 刷新 / 导出 CSV）并持久化偏好；概览库卡改为使用率条 + 文件数 + 状态 + `···` 菜单，添加卡与库卡同高、磁盘健康摘要限 2 行；趋势新增 `multiAreaChart`（按库分色图例 / 悬停数值 / 容量-文件数切换，4 例 Vitest）；大文件支持大小、类型、排序、分页与批量移入回收站（二次确认）；重复文件支持最小大小与排除目录、扫描进度、组内「保留」+ 一键勾选其余；巡检结果可定位 / 下载并展示历史；自动整理规则可试运行看命中数、全部启停、作业分页与撤销确认；表格 <760px 转卡片。服务端 `/api/storage/large` 增 `kind/minSizeMB/sort/order/offset` 与 `total/totalSize`（`analysis_test.go` 筛选分页用例），重复扫描支持 `exclude` 目录前缀。Vitest 78 例、`npm run build`、`go test ./...`、`build:embed`、`go build` 全绿 |
| M29 | 2026-11-29 | 服务端 1.12.0 / Web 1.4.4 / Android 1.8.23 (vc32) | 阶段 C（P2）服务端加固：C1 优雅关闭 30s + `IdleTimeout` 120s、`logrotate.go` 10MB×3、`recoverPanic`、上传会话 24h / 孤立 `.part` 7 天回收、WAL checkpoint + optimize；C2 `/ui/` ETag + gzip + nosniff、缩略图调度（并发 2 / 单飞 / 失败缓存 5min）、后台 IO 限流；C3 `X-Request-ID` + JSON 访问日志、安全响应头、`lockouts.json`、health `checks`；C4 `routes.go` 126 条路由表 + `route_test.go`。阶段 D：`isShrinkResources`、Coil 64MiB 磁盘缓存、主列表「移入保险箱」。修复：播放器浮窗 `inset:auto !important`、音乐收藏心形、`releaseDir` 兼容 exe 在 `release/` 内、保险箱面包屑识别不到箱内文件夹（`lib/vaultPath.ts` + 6 例 Vitest）。Web 1.4.4：多选拖拽整批移动、合集/选集按名称自然排序（`lib/naturalSort.ts`）、合集详情可直接从存储库勾选文件/文件夹添加（`LibraryPickModal`）、文件/文件夹行菜单新增「分享」+ 分享新建支持单选文件（`ShareCreateModal`）、手机连接页右列卡片按行对齐。设备页：统计卡 + 搜索/筛选 + 改名/禁止/踢下线，别名与黑名单持久化 `devices.json`，被禁止设备接口 403。 |
| M28 | 2026-11-29 | 服务端 1.11.0 / Web 1.4.0 / Android 1.8.22 (vc31) | 阶段 B（P1）：B1 `lib/hotkeys.ts` + 浏览/保险箱/播放器快捷键 + 顶栏 `?` 帮助 + 对话框 Enter/Esc + Ctrl/Shift 多选（`hotkeys.test.ts` 6 例）；B2 `content_fts` FTS5（trigram + 触发器 + 老库自动 rebuild，≥3 字符 MATCH / <3 字符 LIKE，`content_fts_test.go`）；B3 `sessions.json` 只落盘 SHA-256（旧格式自动迁移，`TestSessionFileStoresHashOnly`）；B4 媒体库每帧 80 项 + `content-visibility:auto`。回归修复：空合集 `entries:null` 整页空白、「加入合集」无反应、播放器浮窗 rect 越界不可见、保险箱面包屑、音乐「加入歌单」选择器；Android 画中画取消后停播 + `onNewIntent` 切新片 + 用户角色分段选择。`go test`/`go vet`、Vitest 61 例、`build:embed`、`go build`、Android 单测 + `assembleDebug` 全绿 |
| M27 | 2026-11-29 | 服务端 1.10.0 / Web 1.3.0 / Android 1.8.21 (vc30) | 媒体库「合集」（按账号保存、多设备同步、多用户隔离，解析时绕过 MediaHide）：服务端新增 `collections.go` + `/api/collections` CRUD/条目/媒体解析路由与权限守卫 + 单测；Web 新增合集页与「加入合集」选择器；Android 新增 `CollectionsActivity` + 设置/顶栏入口 + 行菜单/批量加入；「不在媒体库展示」全端 UI（Web/Android 行菜单切换 + eye-off 徽标，Android 仅管理员）；Web 搜索文件名结果列表/网格切换 + 缩略图；Web 播放器可拖动可缩放浮窗 + 浏览器 PiP；Android PiP 用真实宽高比 + 自动进入 + 返回键收小窗；Android 保险箱等长列表弹窗改 `NestedScrollView` 修复不可滚动。`go test`/`go vet`、Vitest、`build:embed`、`go build`、Android 单测 + `assembleDebug` 全绿 |
| M26 | 2026-11-29 | 服务端 1.9.1 / Web 1.2.1 / Android 1.8.20 (vc29) | 保险箱旧数据接管：启动探测配置值 / 库根 / 盘符根 / DataDir 附近 `.linNasVault`，**按数据量**择优并写回配置（盘符根测试小容器不再顶掉库内真实保险箱）；解锁时若密钥解不开容器，自动在本机数据目录 / 各磁盘浅层寻找旧版 `vault.json`，用输入口令验证并接管（备份 `vault.json.bak`）；浏览/索引/搜索/下载统一过滤 `.linNasVault`、`$RECYCLE.BIN`、`System Volume Information`、`pagefile.sys` 等系统条目；新增保险箱 `rename/move/copy/info/zip` API（目录改名重算 token、旧 v1 容器补写加密名）；Web 保险箱站内播放/看图 + 操作菜单 + 移入保险箱 + 拖拽移动；Android 点击查看、普通/ZIP 下载、重命名/移动/复制/详情/删除、拖入文件夹、移入保险箱；加密视频缩略图改回环 HTTP（Range）喂 ffmpeg 修复 `moov` 末尾无图。Go 单测（新增系统过滤 / 旧目录接管 / 旧密钥接管 / 保险箱操作 / 视频缩略图）、`go vet`、Vitest、`build:embed`、`go build`、Android 单测 + `assembleDebug` 全绿 |
| M25 | 2026-11-29 | 服务端 1.9.0 / Web 1.2.0 / Android 1.8.19 (vc28) | 保险箱静态加密（阶段 A，对齐上游 1.9.0）：`.lvault` AES-256-GCM 容器 / 64KB 分块 / 信封密钥 VMK+CEK / 文件名加密 / Range 解密；`POST /api/vault/migrate` dry-run + 逐文件迁移，Web/Android 入口；保险箱缩略图内存解密不落盘，普通缩略图按路径哈希分目录并清理旧缓存；`GET /api/search?type=file\|dir\|all` 与 Web「文件夹」范围；Android 未知大小 `content://` 改 chunked 上传修复 5GB 视频不可见。`go test ./...`、`go vet`、Vitest 42 例、`build:embed`、`go build`、Android 单测 + `assembleDebug` 全绿 |
| — | 2026-11-29 | Web 1.1.0 | 对齐原版 + 13 项体验改造：`LnSelect`（泛型 + 浮层 + 键盘）替换 11 处原生 `select`；总览 8 KPI + 12 列栅格 + 每库三色容量堆叠条 + `sparkline` + 磁盘健康摘要 + 告警已读即消失；`FileEntry` 列表 160px / 网格 420px 缩略图；`browse` store 增 `folder` 筛选与 `toggleSelectAll`、工具栏重排 + Ctrl+A + 「已选 n/N」；媒体库文件夹分组 + hover 打开所在文件夹 + 音频单击播放；音乐页双栏 + `lib/audioEngine.ts` 单例 + `lib/audioController.ts`；回收站列表/网格双视图；`PairView` 热点卡三态；`LnPagination` 前端分页；`DevicesView` 友好名称（`lib/deviceName.ts`）。新增 `docs/WEB_MODERNIZATION_PLAN.md`（三波重构规划）。Vitest 42 例、`vue-tsc + Vite` 构建通过 |
| — | 2026-11-28 | Android 现代化 波次 1 | A3a：`domain/TabState.kt`（`Tab` 枚举 / `TabViewState` / `TabState`）+ `ui/MainViewModel.kt`（首个 ViewModel + StateFlow）+ `TabStateTest` 10 例；`MainActivity` 的 `currentTab` 改只读属性、`setupBottomNav` 走 `mainVm.select(tab, canWrite())`；`buildFeatures` 补 `buildConfig = true`；JVM 单测 103 例全绿、`assembleDebug` 通过 |
| — | 2026-11-28 | 文档 + Android 现代化 | 文档修复：对齐全仓版本快照（服务端 1.8.6 / Android 1.8.16 vc25 / Web 1.0.0）、补「LinNAS 重构完善版本」与原版链接、修正「无 Compose」/「Placeholder 占位」等过时描述；A2d：`domain/SettingsState.kt` + 15 例单测；Phase B 补齐：`compose/LinNasComposeTheme.kt` 六主题显式映射 + 10 例单测；新增独立规划文档 `docs/ANDROID_MODERNIZATION_PLAN.md` |
| M22 | 2026-11-27 | 服务端 1.8.5 | 跨设备播放进度（BL-013）+ 分享增强（BL-017）：`server/playback.go` 按账号保存到 `DataDir/playback.json`（`GET/POST /api/playback`、`GET /api/playback/recent`），Web/Android 互相续播；`server/security.go` 的 `Share`/`shareStore` 支持下载次数上限、单次链接、批量撤销（`DELETE /api/shares?ids=`）与访问统计（`visits/lastVisitAt/lastVisitIp/downloads/remaining`），分享页显示剩余次数；新增 `playback_test.go`、`share_enhance_test.go` |
| M21 | 2026-11-27 | 服务端 + Web + Android | 跨设备播放进度（BL-013）：`server/playback.go` 按账号保存到 `DataDir/playback.json`（`GET /api/playback?vpath=`、`POST /api/playback`、`GET /api/playback/recent`，viewer 也可读写自己的进度）；Web 播放器 `openPreviewSrc` 读取远端/本地较新位置并每 10s 回写；Android `LinNasProClient.getPlayback/putPlayback` + `PlayerActivity` 启动恢复、每 15s / 暂停 / 结束时同步 |
| M20 | 2026-11-27 | 发布工程（BL-002 / BL-003） | release 签名与构建加固：`signingConfigs.release` 走环境变量 / `android/keystore.properties`，R8 `isMinifyEnabled` + `proguard-rules.pro`，release APK 4.85 MB；CI 发布：`.github/workflows/release.yml` 在 `v*` 标签时构建双端产物、生成 `.sha256` 并创建 GitHub Release |
| M19 | 2026-11-27 | Windows 服务端 1.8.4 | 开机自启修正：启动脚本写死绝对路径指向改名前的 `linNasPro.exe`（1.7.0），每次登录拉起旧版并占住 52700，新版静默绑定失败；`server/autostart.go` 拆出 `autostartScript` / `autostartExeFromScript` / `autostartTargetAt` / `autostartSetAt` / `samePath` / `autostartStaleTarget` / `autostartHeal`，`main.go` 启动自愈 + 日志，`GET /api/autostart` 增加 `target` / `stale`，端口占用时托盘弹窗；新增 `server/autostart_test.go` |
| M13.15 | 2026-11-27 | Android 1.8.15 (vc24) | 无选集时收起 episodeArea：新增 pplyEpisodeAreaVisibility()，单集视频详情区独占整屏，多集才上下分栏 |
| M13.14 | 2026-11-27 | Android 1.8.14 (vc23) | 选集改为独立滚动区：
v_episodes 移出详情 ScrollView 到同级 episodeArea，滑动选集不再带动标题/简介被视频遮住 |
| M13.13 | 2026-11-27 | Android 1.8.13 (vc22) | 竖屏详情页选集列表可滚动：超过 5 集时固定高度 + 自身滚动，打开对齐播放中一集（v1.8.12 只修了底部弹层） |
| M13.12 | 2026-11-27 | Android 1.8.12 (vc21) | 保险箱/指纹与播放器选集修复：保险箱解锁后密码弹层自动关闭；指纹凭据与保险箱密码按服务器分开保存；视频镜像翻转生效（PlayerView 	exture_view）；媒体文件夹模式选集只取当前文件夹、切类型回根目录；竖屏选集可滚动并高亮播放中 |
| M13.11 | 2026-11-27 | 服务端 1.8.3 + Android 1.8.11 (vc20) | 添加存储库路径自动创建与新建文件夹：服务端 `POST /api/libs` 对不存在的绝对路径 `os.MkdirAll` 自动创建、新增 `POST /api/fs/mkdir`（`fsops.go`，绝对路径建目录、补建父目录、拒绝盘符根，仅管理员）与 `fsops_mkdir_test.go`；Android「手动输入路径」先创建再进入（主按钮「创建并进入」）、新增「新建文件夹」入口（`LinNasProClient.fsMkdir`）；`go test/vet` 全绿、Android 单测 15/15 |
| M18 | 2026-11-27 | Windows 服务端 1.8.2 | 播放器与登录体验（用户 4 项）：音乐三态播放模式（列表/单曲循环/随机）、睡眠定时剩余时间显示与自定义时间、侧栏存储库行高与选中竖条修复、登录会话持久化（`sessions.json`，重启免登录） |
| M17 | 2026-11-27 | Windows 服务端 1.8.1 | 界面与体验改进（用户 8 项）：磁盘健康容量进度条 + 按卷容量、双击 exe 静默启动、图片上一张/下一张、音乐音量记忆与播放器增强、服务器自定义名称、移除总览「规划中」、侧栏选中态竖条 |
| M16.3 | 2026-11-27 | 服务端 **1.8.0** | 版本升级：M16（内容搜索 + 自动整理）全部交付后，`server/config.go` 的 `const Version` 由 1.7.0 升至 1.8.0，同步 README / PLAN / RELEASING / CHANGELOG / ARCHITECTURE / DEVELOPMENT_STATUS / TASK_HISTORY；重新构建并部署本机 52700 |
| M16.2 | 2026-11-27 | 服务端 1.7.0 | 自动整理规则：`server/organize.go`（规则 CRUD `organize.json`、`POST /api/organize/preview` 只读预览、`/run` 单飞执行 `os.Rename` + 同名加序号 + 跨库/只读/保险箱/回收站/排除跳过 + 上限 5000 + `journal-<jobID>.jsonl` + `Index.UpdatePaths`、`/undo` 倒序回搬、`/jobs` 最近 50 条、`/cancel`）；全部 admin only，不删除文件；UI「自动整理」页签（规则列表 / 编辑 / 预览前 50 条 / 执行确认 / 作业历史与撤销）；真实环境端到端验收通过 |
| M16.1 | 2026-11-26 | 服务端 1.7.0 | 正文索引与内容搜索：`server/content.go`（`content` / `content_meta` 表、后台抽取并发 2、单文件 ≤2MB、文本截断 1MB、UTF-8 优先 / GB18030 兜底、txt/md/log/csv/json/xml/html/htm/srt/ass/vtt 直读 + docx/xlsx/pptx 抽取、PDF 未索引）、`GET /api/search/content` / `GET /api/content/status`；索引扫描 / 对账后异步增量入队；UI 搜索范围切换与片段高亮；磁盘健康默认只显示承载已添加存储库的磁盘 |
| M15.2 | 2026-11-26 | 服务端 1.7.0 | 校验巡检：`server/patrol.go`（quick 抽样 / deep 全文件 SHA-256、单飞可取消、只报告不修改）、`file_sig` 表、`patrol.json` 保留 20 条、`POST/GET /api/storage/patrol/{start,status,cancel,last}`；`GET /api/disks/health?lib=` 按存储库过滤磁盘；UI 巡检页签 + 磁盘健康存储库下拉 |
| M15.1 | 2026-11-26 | 服务端 1.7.0 | 存储空间分析增强（批次 1）：`GET /api/storage/trend` 增长趋势、`GET /api/disks/health` 磁盘健康、`storage_snapshots` 与 `Index.Snapshot()`、空间告警阈值可配置 + `GET /api/alerts` / `POST /api/alerts/ack`；新增 `server/{trend,disk_health,alerts}.go` 与单测 |
| M14 | 2026-11-26 | 服务端 1.7.0（Web UI） | 总览仪表盘（`GET /api/overview`：容量 / 内容 / 系统状态 / 近期活动 / 快捷入口 / 规划中）；侧栏按总览 / 媒体 / 存储 / 设备与网络 / 分享与管理分组；主区全宽消除宽屏左侧死区 |
| M13.10 | 2026-11-27 | Android 1.8.10 (vc19) | 修复图库 GIF 只显示第一帧（`ImageDecoder` 返回的 `AnimatedImageDrawable` 不自动播放，改为设 `REPEAT_INFINITE` + `start()`）；修复添加存储库弹层过高致底部按钮被挤出屏幕（新增 `SheetScrollView`，`onMeasure` 以 `AT_MOST` 限高屏高 58%，超出内部滚动） |
| M13.9 | 2026-11-27 | Android 1.8.9 (vc18) | 服务器信息改为「名称 + IP」同时展示：设置页「当前服务器」行主标题为服务端自定义名称（无名称退回地址）、新增 `setServerAddr` 小字单独显示 `host:port`（无名称时隐藏）；登录页 `tvServer` 放宽到两行避免长名称截断；局域网发现仍显示「名 · ip」并缓存名称 |
| M13.8 | 2026-11-27 | Android 1.8.8 (vc17) | 服务器自定义名替代 IP 展示（`LinNasProClient.serverName()` + `Prefs.setServerName/serverNameFor` 按 baseUrl 缓存 + `ServerConfig.displayLabel()`，设置页与登录页均显示「名 · host」，发现选中即缓存）；图库支持 GIF 动图（`ImageDecoder`/`Movie` 兜底逐帧播放）；添加存储库「手动输入路径」改统一 `Sheet`，该页弹层全部统一 |
| M13.7 | 2026-11-27 | Android 1.8.7 (vc16) | 应用内更新装成旧包修复（更新包按版本号命名 + 装前 `getPackageArchiveInfo` 校验包名/versionCode + 安装后清理旧包 + 授权返回自动续装）；退出登录后指纹登录可用（Keystore 加密保存账号密码、退登只清 token、指纹通过后旧会话失效则密码换新 token）；新增应用内图片浏览器 `ImageActivity`（缩放/双击/保存/分享/详情，媒体页·文件页·离线点图均内置）；添加存储库改单弹层逐级浏览（面包屑/返回上级/就选这个目录，seq 丢弃过期回调消除闪烁） |
| M13.6 | 2026-11-27 | Android 1.8.6 (vc15) | 指纹入口常显（不再依赖已存会话）+ 进入前 authMe() 校验修复「验证通过却进不去」；切换服务器改 Sheet 并支持局域网扫描发现；保险箱去勾选、密码一次后自动指纹（5 分钟免密）；修复 g_sheet_tile layer-list alpha 失效导致的图标同色隐形（统一改动态圆底 + tint 双保险），设备图标改实心镂空、按 Android/桌面/命令行/未知区分 |
| M13.5 | 2026-11-26 | Android 1.8.5 (vc14) | 播放器「更多」3×2 图标网格、横屏右侧滑出并与选集互斥、修复进度条被手势条/按钮行遮挡、倍速/字幕/错误面板统一玻璃样式（AlertDialog 归零）；青瓷与云白换序 + 一次性迁移；设备管理按平台区分图标；设置页 10 个新图标去重；生物识别总开关；保险箱指纹解锁 + 5 分钟免密（新建后直接进入）；登录去 Autofill 黄高亮；存储库容量显示；Sheet 分段/勾选选中态重做 |
| M13.4 | 2026-11-26 | Android 1.8.4 (vc13) | 应用内更新修复（REQUEST_INSTALL_PACKAGES + 未知来源授权引导 + 一次性重试 + 安装包校验，Android 16 可拉起安装器）、浏览器更新入口与直链复制；登录页美化 + 会话加密持久化与旧版迁移（重启/更新不再重复登录、指纹一键/自动登录）；播放器「更多」面板玻璃渐变更透明；主题「月白」→「青瓷」；回收站/保险箱/分享/用户/会话/WoL/存储库/操作日志/维护 26 处弹窗统一 Sheet |
| M13.3 | 2026-11-26 | Android 1.8.3 (vc12) | 浅色主题「月白」（原纯黑）；播放页 B 站式重做（横屏右下倍速/字幕/选集、选集面板半透明可关闭、三点菜单三段式、竖屏简介可收起）；`Sheet` 主题化底部弹窗统一重做二级弹窗；传输页删除已下载/已缓存（含 SAF 副本）；传输效率（共享 `TransferHttp`、256KB 缓冲、写盘缓冲） |
| M13.2 | 2026-11-26 | Android 1.8.2 (vc11) | `SpeedMeter` 实时速度（上传/缓存/下载）、修复进度条闪烁、缓存自动复制到下载目录、应用内下载更新、横屏右侧选集带缩略图、播放器图标网格更多菜单、长按 2x 加速、竖屏滑动进度；二级页 `ScreenScaffold` 统一视觉重做 |
| M13.1 | 2026-11-26 | Android 1.8.1 (vc10) | 媒体库双模式（全部/文件夹）、横屏播放与退出全屏、主题色块双色预览、面包屑主题色与省略、⋮ 改底部动作面板、缓存完成隐藏进度条并可打开/另存、添加存储库解析磁盘 JSON、相册备份逐文件指纹去重 |
| M13 | 2026-11-26 | Android 1.8.0 (vc9) | 统一传输中心（下载 / ZIP 前台服务、暂停续传 / 重试 / 取消 / SAF 目录）、文件多选批量操作、生物识别、版本检查、收藏 / 最近 / 搜索历史与筛选、播放器 B 站式重做、媒体库按文件夹分组、设置页重排、`DESIGN.md` 视觉规范 |
| M12 | 2026-11-26 | Android 1.7.0 (vc8) | 对齐服务端 v1.7.0：活跃会话、用户管理、维护、网络唤醒、存储库管理、Zip 下载、保险箱增强、429 倒计时 |
| M11 | 2026-11-25 | 服务端 1.7.0 | 索引增量更新 + 定时对账、登录防爆破、活跃会话、回收站 / 转码缓存自动清理、Zip 打包下载、WoL、在线音乐播放器；存储空间分析、媒体库排除 |
| M10 | 2026-11-26 | Android | 离线下载协议加固、播放器音频焦点 / 恢复、主题无障碍与对比度检查、下载 / 主题单测、CI 模拟器；真机基本回归通过（单设备，未发现阻断问题） |
| M9 | 2026-11-25 | 服务端 1.6.0 | WebDAV、上传并发加固、索引事务化、备份 / 恢复脚本、GitHub Actions |
| M8 | 2026-11-25 | 服务端 1.5.0 / Android 1.4.0、1.5.0 | Tailscale 远程访问、托盘 / 自启；Android 多用户 / 分享 / 回收站 / 离线缓存 / 画中画、播放器与设置重做、6 套主题 |
| M7 | 2026-11-25 | 服务端 1.4.0 | 多用户与角色、空闲自动锁定、分享链接、操作日志、登录会话 |
| M6 | 2026-11-24 | 服务端 1.3.0 | 文件 / 媒体详情（ffprobe）、字幕、转码缓存、可编辑路径、播放列表、媒体分组 |
| M5 / M5.1 | 2026-11-24 | 服务端 1.1.0 / 1.1.1、Android 1.1.x | mDNS + UDP 52701 + 二维码配对；Web UI「手机连接」入口 |
| M4 – M4.5 | 2026-11-24 | Android 0.5.0 – 1.0.0 | 相册自动备份、界面重构、局域网发现、主题 / 排序 / 磁盘、功能对齐、崩溃加固、播放体验包 |
| M1 – M3.1 | 2026-11-24 | 服务端 0.2.0 – 1.2.0、Android 0.2.0 – 0.4.0 | 核心：文件 API / Range 206、分块上传、媒体库 SQLite 索引、缩略图、ffmpeg 转码、效率与传输增强（筛选 / 快捷键 / 跨库拖拽） |

（M2 / M3 等为早期 Android 构建阶段，逐项记录见 [PLAN.md](../PLAN.md)。）

## 近期提交（git log）

- 本次 merge: feat/web-ia-v2 → main（Web 2.3.7 / 服务端 1.18.23 / Android 1.9.70 vc172）
- feat(web): 按《Web 设计评估》修复尺度 / 三态 / 移动端（Web 2.3.4 / 服务端 1.18.20）
- 本次 feat(web,server): 媒体库隐藏参与查重 + 收藏/合集就地观看 + 媒体库「播放」互斥 + Web 设计评估（Web 2.3.3 / 服务端 1.18.19）
- 本次 feat(web,server): 设置页「存储库与隐藏规则」——每库卡片的排除 / 媒体隐藏可视化编辑（Web 2.3.2 / 服务端 1.18.18）
- 本次 feat(web,server): 音乐页内播放 / 收藏夹与合集原地打开 / 顶栏与设置页重做 / 无黑窗启动 / 保险箱免重登（Web 2.3.1 / 服务端 1.18.17）
- 本次 feat(web,server): 音乐独立播放页 / 合集与收藏夹打开页 / 分享·回收站视图切换（Web 2.3.0 / 服务端 1.18.16）
- 本次 feat(web,browse,media): 侧边栏联动 / 分享卡片 / 回收站表格 / 按类型缩略图网格 / 音乐内嵌播放器（Web 2.2.3 / 服务端 1.18.15）
- 本次 feat(web): 界面细节与交互打磨——主题预览面板、总览换卡与活动卡美化、文件分享新建与分享码编辑、8 项交互优化（Web 2.2.2 / 服务端 1.18.14）
- 本次 feat(web): 第九轮反馈收尾——总览续播接回真实进度与卡片换位、任务中心三段式重排（Web 2.2.1 / 服务端 1.18.13）
- 本次 fix(server): 「隐藏」等于完全隐藏——搜索 / 媒体 / 最近播放 / 任务 / 日志 / 存储分析全部过滤(1.18.12)
- 第 C 批（本提交）feat(web): 第C批——面包屑同级下拉 / 大目录分页 / 保险箱系列服务端化 / 存储页拆分 / 删除旧页面
- `6ef0741` feat(perf): 第B批——左栏计数聚合端点、轮询按 SSE 让位、hero 读实例名
- `9a3a236` feat(web): 第A批（纯前端）——工具条两行化、详情空态、统计口径、图片属性、存储页润色
- `4a0cd97` fix(web): 实机反馈第二轮——保险箱详情常驻/加载提速、聚合保留工具栏、排序下拉修复、多选栏让开统计行
- `de5582f` fix(web): 我的文件撑满可用高度 + 窄屏详情改按需抽屉
- `dded8d4` feat(web): 隐私保险箱默认目录浏览、网格与我的文件同规格、面板撑满高度
- `f2b81d2` feat(web): 隐私保险箱新增右侧详情面板
- `1491dde` feat(web): 保险箱「我的系列」改为用户自建合集

- `c91b502` perf(web): 大目录虚拟滚动——只渲染可视窗口,替换「加载更多」分批
- `2608d49` perf(server): 缩略图强缓存头 + 条件请求(ETag/If-None-Match)
- `3bbc169` feat(web): 第10项(五) 左栏拖拽——拖到库/收藏/回收站
- `d62b9c0` feat(web): 第10项(四) 最近访问——记录打开过的目录,一键跳回
- `590cc43` feat(web): 第10项(三) 上传同名冲突三选一(自动改名/覆盖/跳过)
- `b6fccb9` feat(web): 第10项(二) 列表列头排序 + Ctrl+L 路径跳转
- `436e9df` feat(web): 第10项(一) 删除撤销 + 批量进度
- `98fa803` feat(web): 第5项(一) 聚合范围闭环——定位到所在库 / 行菜单 / 详情面板动作
- `7f0b3fd` refactor(web): 第4项(四) 详情面板拆出 DetailPanel.vue,#4 完成
- `74c03c3` refactor(web): 第4项(三) 列表/网格拆出 FileList.vue、FileGrid.vue
- `3ffb0ae` refactor(web): 第4项(二) 工具条拆出 FileToolbar.vue
- `5b39f95` fix(autostart): 服务端 1.8.4 —— 开机自启指向旧版本自愈 + 端口占用弹窗提示
- `0374bcc` feat: v1.8.11 存储库路径自动创建与新建文件夹（服务端 1.8.3：POST /api/fs/mkdir + addLib 自动建目录）
- `7f0f5ad` fix(ui): 睡眠倒计时徽标移到播放器右上角；手机连接页热点输入框美化
- `c27960f` feat(ui): 服务端 1.8.2 —— M18 播放器与登录体验
- `edff434` fix(android): v1.8.10 GIF 动图不播放与添加存储库底部按钮被挤出屏幕
- `e9dc8e4` feat(android): v1.8.9 服务器名称与 IP 同时展示
- `5462633` feat(android): v1.8.8 服务器自定义名展示、GIF 动图与手动路径弹层统一
- `7cc4a3f` fix(ui): 音乐音量首次默认 70%
- `0813d8d` feat(ui): 服务端 1.8.1 —— M17 界面与体验改进
- `482cacd` feat(android): v1.8.7 更新包版本核对、指纹登录可用与应用内图片浏览
- `3bc4a70` chore(release): 服务端 1.8.0 —— M16 全部交付后升版本
- `81773a9` feat(organize): M16 批次 4 —— 自动整理规则（预览 / 执行 / 撤销 / 作业）
- `e8889ac` feat(android): v1.8.6 指纹登录修复、保险箱免勾选与设备图标修复
- `0153a1f` feat(android): v1.8.5 播放器面板重做、生物识别开关、保险箱免密与选中态修复
- `446f759` feat(search): M16 批次 3 —— 正文索引与内容搜索 + 磁盘健康默认范围
- `e4f8635` feat(android): v1.8.4 更新安装修复、登录持久化、弹窗收尾与主题/播放器面板打磨
- `2ecbe93` feat(storage): M15 批次 2 —— 校验巡检与磁盘健康按存储库过滤
- `0ce76bf` feat(android): v1.8.3 浅色主题、播放页 B 站式重做、二级弹窗统一与传输增强
- `2b63d37` feat(storage): M15 批次 1 —— 存储增长趋势、磁盘健康与空间告警
- `dbf92cd` docs: 对齐版本到 Android 1.8.2 并补 M10 真机设备
- `34d184b` docs: CHANGELOG 补 1.8.1/1.8.2，ARCHITECTURE 版本对齐 1.8.2
- `0574c47` docs: 记录 M10 真机基本回归通过（单设备）
- `12b5c2a` feat(android): v1.8.0 体验升级（传输中心 / 多选批量 / 生物识别 / 版本检查 / 播放器重做 / 收藏筛选 / 媒体分组 / 视觉打磨）
- `03efa0d` feat(web): 媒体库分组折叠留一行 + 音乐播放器优化；补 vault/ui-dir 单测与 e2e 冒烟脚本
- `22bcb1c` docs: PLAN/RELEASING 更新（M12 Android 对齐 v1.7.0）；忽略 release/ 构建产物
- `d3c1166` feat(android): v1.7.0 会话 / 用户 / 维护 / WoL / 存储库管理页与 ZIP 打包下载、保险箱增强
- `61e458f` feat(server): 热点信息归一化 + Web UI 对齐 v1.7.0（会话 / 维护 / WoL / 音乐等入口）
- `082ce2f` feat(server): v1.7.0 索引增量更新、登录防爆破与会话管理、回收站 / 转码缓存清理、Zip 打包下载、WoL 与在线音乐播放器
- `4671933` docs: 新增后续功能方向文档（对话空间等候选构想）
- `54ce0f4` feat(android): v1.5.0 体验改版（播放器重做 / 设置页分区 / 6 套主题 / 保险箱界面）
