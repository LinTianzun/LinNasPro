# 项目性能优化方案（2026-12-04）

> 基线：服务端 1.18.14 / Android 1.8.92 / Web 2.2.2。
> 性质：初版（2026-12-04）为代码只读审查 + 交叉核对，**当时未修改代码、未实测本轮数字**；2026-12-15 已按文末口径实测复核，结论见 §6「实达状态」与 [PERF_BASELINE_2026-12.md](PERF_BASELINE_2026-12.md)。性能批次收敛时未改运行时实现。
> 与既有文档的关系：`docs/reviews/LinNasPro 第四轮性能与产品体验审查报告.md`（下称「第四轮报告」，基线 1.18.3，2026-12-02 实测）的 18 项服务端 + 3 项 Web + 4 项 Android 中，大部分已由后续 perf 提交修掉；本文只列**第四轮之后仍存在或新发现**的热点，并在 §5 明确哪些已修、勿重复排期。

## 0. 结论与建议顺序

第四轮把「请求热路径的明显瓶颈」治了一轮（搜索 FTS、路径校验缓存、排序索引、播放进度节流、gzip、任务广播节流、端到端基准）。本轮剩下的瓶颈集中在三类：

1. **同步磁盘 IO 阻塞**（audit 日志、size/info 全树遍历、Android 传输页每秒全量重建）——影响所有用户路径，随数据量/任务数线性恶化；
2. **前端请求放大**（MediaView watch 连锁、存储页 5s 轮询撞 TTL、缩略图尺寸错配）——直接给服务端加压，改动小；
3. **主线程占用**（Android 1s 空转 tick、每秒主线程 Room 查询、GIF 绑定线程风暴）——低端机掉帧的主因。

建议顺序：**P0 前端请求放大（1–2 天）→ P1 服务端同步 IO（3–5 天）→ P2 Android 主线程（3–5 天）**，每步用既有基准回归。

## 1. P0 — 前端请求放大与带宽浪费（改动小、见效快）

| # | 位置 | 现象与量化影响 | 建议 |
|---|---|---|---|
| ✅ W1 | `web/src/features/media/MediaView.vue:204-214` | `watch([type,lib])` 重置 `albumPrefix/year/month` 会连带触发另两个 watch，一次切换发 **4 次请求**（2 列表 + 2 统计）；`loadSeq` 只丢旧响应不 abort | 合并 watch；重置时手动调一次 `loadStats()` + `load(true)`；用 AbortController 取消在途 |
| ✅ W2 | `web/src/features/storage/StorageView.vue:169,176` + `api/modules/storage.ts:196` | 5s 轮询，缓存 TTL 恰为 5000ms，边界上几乎每次真发请求；停留 1 分钟约 **12 次全量 `/api/overview`** | TTL 提到 15s，或 poll 命中缓存直接跳过；与 SSE 对齐 |
| ✅ W3 | `web/src/features/browse/FileEntry.vue:42-43` | 列表模式请求 w=160 缩略图却显示 40×40px，网格 w=420 却约 200px；**带宽约 4×/2× 浪费** | 按实际显示尺寸请求 w=48 / w=240；配合 DPR 上限 2（实装 80/320 留 2× DPR 余量） |
| ✅ W4 | `web/src/features/search/SearchView.vue:144` | `watch([sortBy,order])` 重跑整条搜索，本可本地排序；每次切排序 1–2 次网络 + 全量重渲染 | 对已有 hits 本地 sort，仅筛选条件变化才请求 |
| ✅ W5 | `web/src/lib/audioController.ts:97-99` | 每 10s 无变化也同步写 localStorage + 发 `playbackSet`；听歌 1 小时 = **360 次同步写 + 360 次请求** | 仅在进度变化 ≥1s 时写并指数退避；与服务端 `playbackSaveInterval`（2s）对齐 |
| ✅ W6 | `web/src/features/browse/ZipPreviewModal.vue:242` | 600ms 固定间隔 poll 无退避；解压 1 分钟 ≈ **100 次请求** | 指数退避（600ms→5s）或改 SSE |
| ✅ W7 | `web/src/stores/browse.ts:77-94` | `viewEntries` getter 每次访问 filter+sort 全量 O(N log N)，被 dirCount/fileCount/模板/selectAll 共用；2000 项约 **2.2 万次比较/变更** | 记忆化排序结果，按 `(entries, sortKey, order)` 缓存 |
| ✅ W8 | `web/src/features/browse/BrowseView.vue:340-369` | `idleSummary` 对 entries 做 filter/filter/reduce 三次全量遍历；2000 项 = **6000+ 次遍历/更新** | 合并为单次循环统计 |
| ✅ W9 | `web/src/features/browse/BrowseView.vue:33,49-51` | 4 个弹窗组件同步 import，BrowseView chunk 112KB + 46KB CSS（仅次 index 136KB） | `defineAsyncComponent` 按需加载 |

## 2. P1 — 服务端同步 IO 与查询热点

| # | 位置 | 现象与量化影响 | 建议 |
|---|---|---|---|
| ✅ S1 | `server/security.go:810` | 审计写持全局 `mu`，`OpenFile(O_APPEND)` + 2×`Write` + `Close` = 每写操作 **4 次 syscall 且全局串行**；N 并发写线性排队 | 持久句柄 + channel 异步批写；保留内存环形缓冲供 `/api/audit` 读（`server/asynclog.go`） |
| ✅ S2 | `server/api.go:242` / `logrotate.go:46` | 每请求 `json.Marshal` + `log.Printf`，双全局锁同步落盘；N 并发全部排队 | 与 S1 合并为统一异步日志通道（`server/asynclog.go`） |
| ✅ S3 | `server/size.go:48` / `info.go:183` | `/api/size`、`/api/info` 对目录 `WalkDir` 且每文件 `d.Info()`；**2 万文件 = 2 万次 stat/请求**，零缓存（第四轮 GO-P-10 仍未修） | 复核后调整范围：合并为可取消的 `dirStats`（`server/dirstats.go`），不改为查索引快照（会返回过期数字），见 ACTION_LIST §5 |
| ✅ S4 | `server/media_stats.go:73,77,99,128` | 4 次全表扫描，3 次 `strftime`/行；**2 万媒体 = 8 万行 + 6 万 strftime/请求** | 单趟扫描聚合 years/months/albums；或建 `taken_year/taken_month` 表达式索引（v5 覆盖索引） |
| ✅ S5 | `server/files_kind.go:125-133` | `COUNT(*)` 与 `lower(name) LIKE '%x%' ORDER BY mod_time` 分两次全扫；2 万行扫两遍再排序，`mod_time` 无索引 | 合并单查询；补 `(kind, mod_time)` 索引（v6），复用 FTS 名称索引 |
| ✅ S6 | `server/analysis.go:413,544` | `size IN (SELECT … GROUP BY size)` 无 LIMIT，Go 侧才截断；候选各 3×4KB `ReadAt`，**最多 240MB 读** | SQL 下推 LIMIT；先按索引筛候选再读文件 |
| ✅ S7 | `server/trash.go:174` | 列表逐项 `os.ReadFile(meta)` + `Unmarshal`；**N 项 N 次 IO**，随回收站线性增长（第四轮 GO-P-08/09 部分修） | 复核后调整范围：并发读 meta + 按下标组装，不引入单索引文件（写入/迁移/崩溃一致性成本高于收益），见 ACTION_LIST §5 |
| ✅ S8 | `server/vault_discover.go:60,132` | 启动探测 `2+2L+2` 个候选目录，各 `WalkDir` 上限 2 万条并 `d.Info()`；3 库约 **20 万 stat 后才就绪** | 降上限 + 并发探测；仅对已配置库做深扫 |
| ✅ S9 | `server/hotspot.go:118,240` | 每次 `GET /api/hotspot` 起 PowerShell（60s 超时）且持全局锁；**1 进程/请求，串行阻塞** | 状态缓存 5–10s；只在前台且用户触发时刷新 |

## 3. P2 — Android 主线程与列表

| # | 位置 | 现象与量化影响 | 建议 |
|---|---|---|---|
| ✅ A1 | `ui/tabs/TransferTabController.kt:162,232` | `renderOffline` / `renderDownloads` 每秒 `removeAllViews` + 重 inflate 全部行；**N 个任务 = 60N 次/分 inflate + findViewById** | 复用行视图或改 RecyclerView + DiffUtil（第四轮 AND-P-01 已覆盖上传区，离线/下载区遗漏） |
| ✅ A2 | `ui/tabs/TransferTabController.kt:164,234` + `OfflineStore.kt:119` | 主线程每秒 `OfflineStore.all()` / `TransferStore.all()`，内部 `runBlocking` 查 Room 全表；**2 次/秒主线程 DB 阻塞**（第四轮 AND-P-04 修了文件列表，传输页遗漏） | 移 IO 调度 + 增量查询；UI 只消费 StateFlow |
| ✅ A3 | `MainActivity.kt:126-130` | 1s Handler 轮询只为 10s 一次的角标，**9/10 tick 空转**，前台每秒唤醒主线程 | 改 10s 延时自调度；可见性变化时立即刷一次 |
| ✅ A4 | `PlayerController.kt:1962` | 播放中每 5s 主线程 `PlaybackStore.save()`（`runBlocking` 写库）；**每 5s 一次主线程写盘**，可致帧抖动 | 切 IO + 合并节流（`saveAsync` FIFO），与服务端 2s `playbackSaveInterval` 对齐；配套 `PlaybackStats.kt` |
| ✅ A5 | `ImageActivity.kt:648` | GIF 每次 onBind 新建 Thread 全量 `fetchBytes` + 解码，无缓存/池化；滑 N 页 = **N 线程 + N 份 ByteArray**，且 `post` 回写可能已回收 holder | 用 Coil `GifDrawable` + 按 url 缓存；回写前校验 `position` 与 holder 绑定 |
| ✅ 已复核（无需改动） A6 | `MainActivity.kt:484` | 主线程 `OfflineStore.all()` 后逐项 `localFile()`（内含 `runBlocking` + `isFile`/`length`）；**全表 + 2N 次主线程 IO** | 复核后为一次性用户动作而非轮询，无量化热点；见 ACTION_LIST §6 E5 |
| ✅ 已复核（无需改动） A7 | `StorageActivity.kt:236` | 去重扫描轮询每 10s `load()` 全页重建，2 分钟约 **12 次全量刷新** | 复核后重扫轮询已在 `Dispatchers.IO`；见 ACTION_LIST §6 E5 |
| ✅ 已复核（无需改动） A8 | `SpaceActivity.kt:463` | 每次 pull/SSE 后全量 `associateBy` + `sortedBy` + `render()`；每 10s **O(N log N) 主线程全列表重建** | 复核后仅在收到新消息时执行，聊天量级非热点；见 ACTION_LIST §6 E5 |
| ✅ 已复核（无需改动） A9 | `ClientUpload.kt:117` | 限速用 `Thread.sleep` 阻塞协程线程；4 路并行占 4 个线程空等 | 复核后整条上传链路为阻塞式 OkHttp，`sleep` 不额外占线程，改 `delay()` 收益为零；见 ACTION_LIST §6 E6 |

## 4. P3 — 其他可选项

- `server/pair.go:260,286`：发现应答 / beacon 协程无退出条件，关服泄漏（性能影响小，稳定性收益大，与 P0 审查 §3 重合）。
- `web/src/components/layout/NotificationBell.vue:34`：每次开面板强制绕过 in-flight 去重；短 TTL 复用即可。
- `web/src/features/browse/BrowseView.vue:914-918,874-880`：scroll 事件里读 `getBoundingClientRect`，ResizeObserver 读 `offsetHeight`/`getComputedStyle`；高频滚动强制同步布局，改 rAF 节流。
- `web/src/stores/music.ts:65` + `lib/playerKit.ts:66`：每次变更 stringify 整个 playlists，每个播放文件单独一个 localStorage key；批量合并写入。
- `android/app/src/main/java/com/linnaspro/app/CollectionsActivity.kt:202`：onBind 中 `firstOrNull` 线性找封面，每卡新建 Coil 请求；预计算封面 vpath。

## 5. 第四轮报告已修项（勿重复排期）

| 原编号 | 内容 | 现状 |
|---|---|---|
| GO-P-01 | 文件名搜索 `LIKE '%q%'` | ✅ 已建 FTS5（`name_fts_test.go` 含 `BenchmarkSearchFTS`） |
| GO-P-02/16 | 静态资源 ETag/gzip、API JSON gzip | ✅ `2608d49`、`5c878d7`、`api_gzip_test.go` |
| GO-P-06 | 搜索/媒体每条命中重复 Resolve+Stat | ✅ 路径校验缓存生效（基准：list/media 与库规模基本无关） |
| GO-P-07 | 播放进度无节流全量重写 | ✅ `playbackSaveInterval = 2s` |
| GO-P-09 | 回收站单条定位 O(n) | ✅ `5c878d7` 回收站 O(1) 定位 |
| GO-P-12 | 媒体 name NOCASE 排序无索引 | ✅ `9ca3c01` 覆盖索引 + `media_query_bench_test.go` |
| GO-P-17 | 任务广播无节流 / 速率字段未赋值 | ✅ `a9da8a9` |
| GO-P-18 | `/api/overview` 全表聚合 | ✅ 覆盖索引，2 万文件 9.05ms → 4.92ms（第四轮实测） |
| WEB-P-01/02/03 | SSE 全量重取、音乐定时器、列表 `indexOf` | ✅ 统一任务中心、SSE 让位轮询等批次已处理 |
| AND-P-01/04 | 适配器无 DiffUtil、文件列表阻塞查库 | ✅ `bbea8d0`、`da843b6`（**注意**：传输页的离线/下载区仍遗漏，见本文 A1/A2） |

第四轮遗留结论的 **2026-12-15 复核**：`/api/search` 宽查询 2 万文件旧值 34.9ms → 本次实测 P95 25.468ms（`batchLstat` + `hitVerifier` 已消除逐条 `finalPath`）；`/api/overview` 旧值 9.05→4.92ms、仍是 index-only scan → 现由 `index_agg.go` 脏标记缓存收口，2000→20000 文件 P95 0.568→0.944ms；深翻页随 offset 线性增长仍成立（需游标分页，另案）。逐项数字见 §6 与 [PERF_BASELINE_2026-12.md](PERF_BASELINE_2026-12.md)。

## 6. 验收方法（沿用既有基准，不新造口径）

```powershell
# 服务端端到端基准 + 全量对账（2000 / 20000 文件，50 次样本，P50/P95）
cd server
go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x .
# 十万级 / 24.5 万级（造数据较慢，显式开启；24.5 万档建议目标机）
LINNAS_BENCH_BIG=1 go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x .
LINNAS_BENCH_HUGE=1 go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x .

# 单项微基准
go test -run '^$' -bench 'Benchmark(FilterHitsWide|QueryMediaSort|PlaybackSave|FindTrashItem)' .

# Web / Android
cd web && npm run test && npm run build
cd android && .\gradlew.bat --no-daemon :app:testDebugUnitTest
```

**目标（初版待复测；2026-12-15 实达数字见 §6.1）**：
- `/api/search` 宽查询 2 万文件 P95 < 25ms（基线 37.1ms）；
- `/api/size` 与 `/api/info` 对 2 万文件目录不再随文件数线性增长；
- MediaView 切换 type/lib 的网络请求数从 4 降到 2；
- 存储概览页停留 1 分钟的 `/api/overview` 请求数从 ~12 降到 ≤4；
- Android 传输页有 50 个任务时，1 分钟内 `inflate` 次数归零（行复用），主线程 DB 查询从 120 次/分降到按需。

### 6.1 实达状态（2026-12-15 实测复核，HEAD `c3f619e6`）

口径：沿用本节 `-benchtime=50x`、50 样本取 P50/P95；环境 Windows / Go 1.27.4 / Ryzen 5 5600X；原始数字见 [PERF_BASELINE_2026-12.md](PERF_BASELINE_2026-12.md)。本批**未改运行时实现代码**，只复核与回填。

| 目标 / 复核项 | 实达数字 / 证据 | 结论 |
|---|---|---|
| `/api/search` 宽查询 2 万文件 P95 < 25ms（基线 37.1ms） | 2 万文件 `many`（500 候选 / 回 100 条）P50 **21.945ms**、P95 **25.468ms**；2 千文件 P50 10.084ms / P95 12.783ms | ⚠️ **未达标**：P95 高于阈值 0.468ms（P50 已达标），较 34.9–37.1ms 基线下降约 31%。按 `batchLstat`(32 并发/≤4 串行) + `hitVerifier` 已消除逐条 `finalPath`；为 0.47ms 再改热路径不划算，**建议另案**（减少命中候选或结果缓存），本批不重构 |
| `/api/overview` 不随文件数线性增长 | 2,000→20,000 文件（10×）：P95 **0.568→0.944ms**（1.66×），平均 0.361→0.283ms；P50 基准上报 0µs（微秒截断，勿单独引用） | ✅ **达标**：缓存由 `server/index_agg.go` 的按库脏标记 + `fileCount`/隐藏前缀兜底实现，锁定 `agg.mu → ix.mu`；增长显著亚线性 |
| `/api/size`、`/api/info` 对 2 万文件目录不再随文件数线性增长 | 代码路径复核：合并为 `server/dirstats.go` 的可取消 `dirStats`；Windows `WalkDir` 目录项自带大小，`d.Info()` 不再额外 stat。本批未对这两个接口单独跑基准 | ✅ 按平台事实闭环；**数字另案**（如需曲线请补专用基准，不编造） |
| MediaView 切换 type/lib 请求数 4 → 2 | `MediaView.vue` 用 `resetting` 标志把批量 watch 收敛为 1 次 load + 1 次 loadStats（ACTION_LIST B1） | ✅ 已交付（代码确认；本批未重做浏览器抓包计数） |
| 概览页停留 1 分钟 `/api/overview` 请求 ~12 → ≤4 | `StorageView.vue` 采样 5s→15s，与缓存 TTL 对齐（ACTION_LIST B2） | ✅ 已交付（按 15s 间隔理论 4 次/分；本批未重做浏览器计时） |
| Android 传输页 50 任务：inflate 归零、主线程 DB 查询降到按需 | `TransferTabController` 行视图复用 + `saveAsync`/IO 取数（ACTION_LIST E1–E3）；`:app:testDebugUnitTest` BUILD SUCCESSFUL | ✅ 实现已交付（代码 + 单测；真机 50 任务计数待补，需目标机验证） |
| 24.5 万文件量级索引 / 对账基线（BL-020 / BL-022 原缺口） | `LINNAS_BENCH_HUGE=1` + `BenchmarkReconcile` 已就位；本机实测到 2 千 / 2 万 / 10 万档，24.5 万档需目标机运行 | 🟡 **部分完成**：基准入口与中小档数字已落盘；**24.5 万档实测待目标机**，不填本机未测数字，可复现命令见基线文档 §4 |

> 未达标项只有「宽查询 P95 差 0.47ms」一条，且已明显优于历史基线；按主理人要求**不为达标而重构**，另案评估。

## 7. 相关文档

按批次排序的统一执行清单见 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md)。

[PROJECT_REVIEW_2026-12-04.md](PROJECT_REVIEW_2026-12-04.md) · [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md)（§后续可做方向/性能） · [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) · [第四轮性能与产品体验审查报告](reviews/LinNasPro%20第四轮性能与产品体验审查报告.md) · [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)
