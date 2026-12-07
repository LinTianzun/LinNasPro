# 当前任务（CURRENT TASK）

> 这是一个「活」文件：记录此刻正在做 / 紧接着要做的事。稳定后的结论应迁移到 [TASK_HISTORY.md](TASK_HISTORY.md)，整体状态见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)。更新时间：2026-12-05。

> 项目渊源：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**。

## 进行中

- **Android 四维评审 → 六批整改（B0–B5 / B7 / B8 已落地）＋ B9 单项收尾（A-16 / A-17 / 样式 05）＋ B10 / A-18 第一批（Compose 版动作单，1.10.0 / vc202）＋ A-18 第二批（Compose 版输入框 / 确认框，1.10.1 / vc203）＋ A-18 第三批（Compose 版详情 / 单选弹层，2.0.0 / vc204）＋ 更新包下载 401 修复与 A-18 第四批（批量操作 / 内容搜索，2.1.0 / vc205）＋ A-18 第五批（批量删除确认 / 保险箱解锁 / 目录选择，2.2.0 / vc206）＋ 2.2.0 播放页闪退热修（B5 漏网主线程查库，2.2.1 / vc207）＋ A-18 第六批（最后 3 处 View 弹层 → Compose，2.2.2 / vc208）＋ B15 无障碍 07/08 与启动图标（2.3.0 / vc209）＋ B16 首帧懒装配与去列表 crossfade（2.3.1 / vc210）**：按 [ANDROID_QUALITY_BACKLOG.md](ANDROID_QUALITY_BACKLOG.md) 的「四维评审合并」表推进——B0 度量与守门（StrictMode、`reportFullyDrawn`、10 主题 × 3 页 41 张截图基线、Room schema 入库、`release.ps1` 默认 release 包）、B1 安全第一批（退登清凭据、`allowBackup=false` + 口令加密、FileProvider 收窄、崩溃脱敏、通知锁屏隐藏、保险箱缩略图禁缓存）、B2 可见性事故（A-01~A-04）、B3 主题与对话框（按 `design/tokens.json` 重生成 `colors.xml` 修掉 10 个主色漂移、M3 容器槽位对齐消掉对话框紫灰底、播放器固定纯黑、`LinNasComposeThemeTest` 改为读 `colors.xml` 的真漂移校验）、B4 性能四连（缩略图按显示尺寸请求 + 行分区 / 日期格式化 / `AndroidView.update` 去重、两个 1Hz 定时器收敛为可见时轮询与事件推送、冷启动并发取数且 `/api/disks` 只调 1 次、GIF 改协程 + 32MB 上限、相册备份限非计费网络 + 退避）、B7 会话 token 移出 URL（改走 `X-Token`，唯一例外是外部应用打开附件）、B8 交互收敛（媒体页长按 / `⋯` 复用文件页动作表、搜索结果长按动作单、回收站按名称 / 大小 / 删除时间真排序、筛选无结果时的空态与一键清筛选）均已完成；六批整改到此收官；B9 又补掉三处「同一件事各写一套」的收尾项——样式 05（`BaseThemedActivity` 统一二级页主题入口 + 护栏测试）、A-16（扩展名分类只剩 `FileKinds` 一份）、A-17（体积文案只剩 `FileFormat.size/sizeMB` 一份，顺带修掉 `fmtGB` 的 GB/TB 进位 bug）。B10 又把文件页 / 媒体页 / 批量操作共用的动作单换成 Compose 实现（`ui/sheet/ActionSheet.kt` + 浮层宿主），Compose 界面不再反向 new View 层弹层，其余 148 处 `Sheet` 留作 A-18 后续批次；A-18 第二批再把「新建文件夹 / 重命名 / 删除确认」三处输入与确认弹层换成 Compose（`ui/sheet/SheetDialogs.kt` 的 `InputSheet` / `ConfirmSheet`），弹层从此不必反向 `new` View 组件，A-18 第三批再把「文件详情」与「类型 / 大小 / 时间筛选」换成 Compose（`InfoSheet` / `ChoiceSheet`），A-18 第四批再把「批量操作」与「内容搜索输入框」换成 Compose（`ActionItem` 增 `iconRes` 保留图标），并修掉 2.0.0 内测发现的「更新包下载 HTTP 401」（`VersionCheckActivity.downloadApk` 漏加 `X-Token` 头，`/api/app/apk` 是 `accessUser` 守卫），A-18 第五批再把批量删除确认、保险箱解锁、保险箱目录选择换成 Compose（`InputSheetState` 新增 `password` 支持掩码与密码键盘），`FileTabController` 的 `Sheet(ctx` 从 6 处降到 3 处（收藏最近、内容搜索结果、搜索历史），A-18 已在「文件」页收官（`FileTabController` 内 View 层弹层 0 处，`SheetDialogsTest` 三条护栏守着）。2.2.0 上线后真机发现点视频闪退（`PlayerActivity.onCreate` 里 `PlayerController.bind()` 同步调 `OfflineStore.localFile(…, touch = true)`，B5 摘掉主线程查库开关后必崩），2.2.1 改为读内存索引 `localFileCached` + `touchAsync` 后台写 `lastAccess`，并修掉 `TransferTabController.playOffline/exportOffline` 两处同类点。Android 版本号自此进入 2.x。只剩 TLS 排队与评审 #4（首帧懒装配）、#21（去 crossfade）两个观察项。每批一次 `versionCode` + 一次发版。
- （无）本轮 Web 管理端 8 条需求已全部落地（分支 `feat/web-ia-v2`，提交 836285b）：主题预览面板、总览换卡与活动卡美化、文件分享新建与分享码编辑、聚合视图分页提示修复、收藏计数实时刷新、8 项交互打磨；该批版本 2.2.2 / 1.18.14 已打包并重启实例（当前已到 Web 2.3.7 / 服务端 1.18.23，Android 1.9.72/vc174）。
- Web 管理端第二批反馈（8 条）+ 全站审查 A / B / C 三批已全部落地（分支 `feat/web-ia-v2`，提交 4a0cd97 / 9a3a236 / 6ef0741 / 本提交），Vitest 259 例、E2E 70 例、Go 全量全绿；版本 2.2.0 / 1.18.11 的文档与重新打包已同步。
- Android 现代化 · 波次 1（拆 MainActivity）：**A3a / A3b / A3c 均已完成**（2026-12-01 复核）。`MainActivity.kt` 已降至 641 行，`ui/tabs/` 下 4 个 Controller（媒体 / 传输 / 设置 / 文件）齐全，ViewBinding + 轮询收敛已落地；规划与实际进度见 [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md)。剩余为 C1 的 Compose 化阶段 2–5（顶栏已 Compose，逐块替换中），不属波次 1。

## 下一步（待办）

1. **Android 四维评审六批整改（已收官）**：按 [ANDROID_QUALITY_BACKLOG.md](ANDROID_QUALITY_BACKLOG.md) 的顺序推进；B5 删 `allowMainThreadQueries()` 前必须先把主线程阻塞点（评审 #2/#3/#5–#9）包装到 IO，B7 已把缩略图 / 播放 / 下载 / 打包 / 字幕的令牌从 URL 移到 `X-Token` 头（唯一例外是外部应用打开附件），B8 已把媒体 / 搜索 / 回收站的动作入口与空态收敛到同一套语义。TLS 仍排在六批之后单独迭代；评审 #4（首帧懒装配）与 #21（去 crossfade）作为 B4 遗留观察项；多选模式与排序栏未做。
2. **Web 复核 A / B / C 的实测效果**：重点看窄屏工具条、聚合范围工具条、保险箱系列跨浏览器、>2000 项目录的分页提示；`docs/WEB_REVIEW_2026-12-03.md` 的 P2 剩余项（设备/分享等长列表分页、审计日志页签）按需排期。
2. **Web 出包**：确认要发布时执行 `cd web && npm run build:embed` → `cd server && go build …` → `scripts/release.ps1 -ServerOnly`（当前 Web 2.3.7 / 服务端 1.18.23 / Android 1.9.72-vc174）；`server/ui/dist` 已随本批提交同步。
3. **对话空间 P1 剩余**：文件浏览「分享到对话空间」、Android 锁屏 / 后台通知、多人会话与安全审计。详见 [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md)。
4. **Android C1 Compose 化阶段 2–5**：`PlayerActivity` 顶栏已 Compose，继续逐块替换播放页其余区域，每阶段出 APK 真机回归；A3 拆分已收官（`MainActivity` 641 行），不再列为待办。
5. **服务端 Wave 1（待确认）**：统一 JSON 状态持久化层 → 声明式路由/权限 → 服务端按域拆文件，详见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)。
6. **统一行动清单 → 批次 F（需确认范围）**：[ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md) 的 A1–A3、B1–B9、C1–C4、D1–D8、E1–E4 全部落地，G4 / G5 已完成；D2 / D6 / E5 / E6 四项按原方案复核后未采纳，理由逐条写在清单 §10。批次 F 是服务端 Wave 1 结构底座（统一持久化层 / 声明式路由权限 / 按域拆文件），改动面大且与并行会话的 `features/settings/` 改动无交集，建议先确认范围再动手。注意并行会话正在改 `features/settings/`，`SettingsView.vue` 因 `SettingsNavItem` 去掉 `tab`/`anchor` 而类型报错、`OverviewView.vue` 有 13 处 color-mix 缺回退，两者均待其归属方修复，期间 `npm run build` 无法跑通整包。
7. （可选）在 Android 7 / 14 双版本补测关键路径，含 WolActivity Compose 试点页。
8. 发布产物按 [RELEASING.md](../RELEASING.md) 执行；递增版本号时同步 `server/config.go` / `android/app/build.gradle.kts` / `web/package.json` 与 README、PLAN、CHANGELOG、AGENTS 版本表。

## 阻塞 / 风险

- 单机基本回归已通过；完整多机型 / 系统版本矩阵未覆盖。

## 最近完成

- 2026-12-04 **行动清单批次 G（部分）**：G4 局域网发现协程补退出条件（关服后不再每 3 秒广播）；G5 补备份恢复 8 例 + 保险箱导出 4 例负向测试，并修掉「截断的 `.lvault` 容器静默导出半截明文」——分块 AEAD 只校验已有块，缺块看起来就是正常 EOF，现在核对字节数。见 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md)。
- 2026-12-04 **行动清单批次 E（Android 主线程，E1–E4）**：传输页离线/下载区改复用行视图并把 Room 取数移出主线程；对话空间角标轮询改 10 秒自调度；播放进度周期保存改 `PlaybackStore.saveAsync`（串行 IO 队列）；GIF 改有界线程池 + 字节 LRU + Holder 复用校验。E5（其余主线程查询）与 E6（`Thread.sleep` → `delay`）逐处复核后确认无可量化收益，不做。每项独立提交，`:app:compileDebugKotlin` / `:app:testDebugUnitTest` 通过。见 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md)。
- 2026-12-04 **行动清单批次 D（服务端同步 IO 热点，D1–D8）**：访问/审计日志改异步批量落盘（`asynclog.go`，审计不再持锁做文件 IO）；`/api/size` 与 `/api/info` 合并为可取消的 `dirStats`；媒体时间轴统计年月合并 + 迁移 v5 覆盖索引 + `PRAGMA optimize`；按类型列文件补迁移 v6 `(kind, mod_time)` 排序索引、未满页不再精确计数；重复扫描候选查询下推 LIMIT；回收站列表并发读 meta；保险箱候选目录并发探测；热点状态加 5s TTL 缓存。D2「改查索引汇总」与 D6「单索引文件」复核后未采纳（前者会返回过期数字、Windows 遍历本就不慢；后者牵动写入路径与崩溃一致性，收益不抵风险）。每项独立提交，`go vet` / `go test ./...` 全绿。见 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md)。
- 2026-12-04 **行动清单批次 C（吞错上浮 / 保险箱令牌 / 时间单位）**：5 处静默吞错改为显式判错或 `log.Printf`（`upload.go` 新增 `newUploadID`，`backup/playback/devices/content.go` 记日志）；保险箱令牌从 URL 查询串改走 `X-Vault-Token` 请求头（`client.ts` 支持 `headers`，`vault.ts` 17 个调用点改 `vtOpts`，三个直链构造器保留 `?vt=`）；服务端 `handleVaultStatus` 返回 `expires`，前端按过期时间判定 `unlocked`；`collections.go` / `favorites.go` 时间戳由 `UnixMilli` 统一为 Unix 秒，载入时迁移历史毫秒值并回写，`BrowseView.vue` 去掉 `1e11` 单位猜测，新增 `timestamp_unit_test.go` 4 例。`go vet` / `go test ./...` / `go build` / `vue-tsc` 通过，Vitest 279/280（唯一失败仍为并行改动的 OverviewView CSS）。见 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md)。
- 2026-12-04 **行动清单批次 B（前端请求放大，B1–B9）**：MediaView watch 连锁塌缩、存储页采样 5s→15s、缩略图按显示尺寸（80/320）、搜索本地排序（满 200 条回退服务端）、音频进度变化才写、ZIP 轮询指数退避 + 在途锁、`viewEntries` WeakMap 缓存（新增 5 例单测）、4 个弹窗异步组件、滚动 rAF 节流、通知面板复用缓存。`vue-tsc`/`npm run build` 通过，Vitest 279/280（唯一失败为并行改动的 OverviewView CSS）；BrowseView chunk 116→102KB。见 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md)。
- 2026-12-04 **行动清单 A1/A2/A3（安全与数据正确性止血）**：服务端上传初始化补 Excluded / 回收站校验（`upload.go` + 3 子用例）；分享 `?p=` 子路径补敏感目录过滤且目录列举隐藏被排除项（`security.go` + 2 例）；Web 保险箱系列迁移改按名称合并、失败保留 localStorage（`vaultSeries.ts` 纯函数 + 6 例，`VaultView.vue` 重写）。`go vet` / `go test ./...` / `vue-tsc` / `npm run build` 全通过；Vitest 274/275（1 例 CSS 兼容失败来自并行改动的 `OverviewView.vue`，非本批引入）。见 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md)。
- 2026-12-04 **项目整体审查（纯审查，未改代码）**：三端并行扫描 + backlog 交叉核对，新发现 P0 缺陷（上传 / 分享绕过 Exclude 过滤、Web 保险箱系列迁移删本地数据、5 处静默吞错）与 P1/P2 清单，逐条带代码证据；澄清 3 项误报（Android A3 已完成、CI 有模拟器测试、续播阈值是有意分叉）。见 [PROJECT_REVIEW_2026-12-04.md](PROJECT_REVIEW_2026-12-04.md)。
- 2026-12-03 **全站审查 A / B / C 三批（Web 2.2.0 / 服务端 1.18.11）**：A 批工具条两行化 + 窄屏筛选浮层、详情空态摘要、统计口径、多选栏动态上移、筛选空态、图片加载策略、存储页润色；B 批新增 `GET /api/counts` 聚合端点（左栏计数 9 → 1 个请求）、SSE 让位、hero 读实例名；C 批面包屑同级下拉、移动/复制空间预判、`/api/ls` 服务端分页（>2000 项）、保险箱系列服务端化、`StorageView` 拆 7 页签、删除 4 个旧独立页面。验证：Vitest 259 例 / 37 文件、E2E 70 例、Go 全量。提交 4a0cd97 · 9a3a236 · 6ef0741 · 本提交。
- 2026-12-03 **实机反馈修复（9 条，Web 2.1.1 / 服务端 1.18.10）**：主区撑满可用高度；窄屏详情面板改按需抽屉（修掉左栏被遮挡与「双击进目录没内容」）；隐私保险箱默认目录浏览、网格与我的文件同规格、新增右侧详情面板；「我的系列」改为用户自建合集（新建 / 重命名 / 删除 / 加入 / 移出，存 localStorage）。验证：Web Vitest 257 例 / 37 文件、E2E 57 例。提交 de5582f · dded8d4 · f2b81d2 · 1491dde。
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
