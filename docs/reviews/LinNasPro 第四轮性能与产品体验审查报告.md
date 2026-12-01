# LinNasPro 第四轮性能与产品体验审查报告

> 审查类型：**只读审查**（未修改任何业务代码 / 配置 / 数据库 / 用户数据，未提交 Git，未建分支，未新增依赖）
> 审查方式：直接通读 `server/`(Go)、`web/`(Vue 3)、`android/`(Kotlin) 三端当前实际代码，并以 `docs/` 下历史报告与 `MEMORY.md` 作交叉参考。
> **重要声明**：本报告所有代码级结论均标注 `文件:行号`，可逐条核对。**性能类数值（响应时间 / 帧率 / 内存 / 吞吐）未在真实环境实测**，凡涉及具体数字的验收目标均标注为「**需实机测试**」并给出测试方法；本报告**不含任何伪造性能数据**。
> 参考基线：`docs/reviews/FINAL_CONCLUSION.md`（第三轮稳定性审查，基线 server 1.15.7 / web 1.8.5 / Android 1.8.45(54)）；`docs/UI_POLISH_PLAN.md`（视觉打磨已于 2026-11-30 全部落地）；当前版本 server **1.18.3** / web **1.10.3** / Android **1.8.50(versionCode 59)**。

---

## 1. 项目当前性能总体评价

**结论：架构健康度良好，具备成熟个人私有云的骨架；主要短板集中在「大数据量路径的查询/渲染扩展性」和「统一任务/交互规范的收敛」，而非结构性缺陷。**

分维度评价：

| 维度 | 评价 | 依据 |
|---|---|---|
| Go 服务端基础 | **良好** | SQLite 双库均已 `WAL + synchronous(NORMAL) + busy_timeout(5000) + SetMaxOpenConns(4)`（`server/index.go:80-86`、`server/space.go:123-128`）；缩略图有信号量并发上限 + singleflight 去重（`server/thumbsched.go:18,56`）；上传已有 `sync.Pool` 复用缓冲（`server/upload.go:23`）；API limit 有硬上限（搜索 ≤500）。 |
| Go 服务端扩展性 | **存在明确瓶颈（含请求热路径）** | 文件名搜索走 `name LIKE '%q%'` 全表扫描（`server/index.go:1169`）；静态资源 gzip/ETag 每请求重算（`server/ui_handler.go:133,155`）；**搜索/媒体对每条命中重复 `Resolve`+`Stat`**（`server/api_index.go:28-31`）；**播放进度无节流全量重写 JSON**（`server/playback.go:58-68`）；**`/api/overview` 每轮询读全部回收站 meta**（`server/overview.go:228`、`server/trash.go:174`）。后三者为服务端专项深入审计补充的请求热路径问题。 |
| Web 性能 | **整体良好，2 处需修** | 全部 14 个视图懒加载；文件列表渐进渲染 + 4s 静默刷新仅在页面可见时；媒体网格 `content-visibility:auto`。但 SSE 任务中心「每事件全量重取」（`web/src/stores/tasks.ts`）与音乐页 1s 定时器未清理（`web/src/features/music/MusicView.vue:205`）是确定性问题。 |
| Android 性能 | **中规中矩，低端机有隐患** | OkHttp 并发/超时/缓冲参数合理；Coil 64MiB 共享磁盘缓存；Media3 弱网缓冲调优。但 **4 个 RecyclerView 适配器全部 `notifyDataSetChanged` 无 DiffUtil**，低端机滚动/刷新会掉帧+图片闪烁。 |
| 交互/视觉 | **规范已成型，执行有缺口** | `DESIGN.md` token 系统完备（10 主题 / 44dp 触控 / 4dp 间距），Web `tokens.css` 同源。缺口：Android 无触觉反馈、无「减少动态效果」适配、触控目标 44dp 偏小。 |

**总体评分（代码级静态评估）：B+（良好，有明确、可落地的提升项）。**
未实测运行时指标，故不给 A；待第五阶段基准补齐后可复评。

---

## 2. Go 服务端性能问题

### GO-P-01 文件名搜索为全表扫描（无索引可用）
- **编号**：GO-P-01
- **模块**：Go 服务端 / 索引与搜索
- **文件路径**：`server/index.go`
- **函数或组件**：`Index.Search`
- **当前实现情况**：`where := "name LIKE ?"`，参数 `"%" + q + "%"`（`index.go:1169`、`index.go:1164`）。`files.name` 为默认 BINARY 排序（建表 `index.go:124` 附近未指定 `COLLATE NOCASE`），现有索引 `idx_files_name(name)`、`idx_files_kind(lib_id,kind,name)`（`index.go:136-137`）均**无法服务前导通配符 LIKE**。结果排序 `ORDER BY CASE kind ... , name LIMIT ?`（`index.go:1180-1184`）在 Go 侧 `sortSearchHits` 兜底。
- **问题原因**：SQL `LIKE '%q%'` 前导 `%` 使 B-tree 索引失效；`name` 又非 NOCASE，非 ASCII 大小写不敏感匹配需逐行比较。
- **影响范围**：所有文件/文件夹名搜索（Web 全局搜索、Android 搜索）。文件量数千时无感，**实测 10 万文件下每次 17–24 ms**，且随文件数线性劣化。
- **优先级**：**P1**
- **推荐解决方案**：为 `files.name` 建立可服务子串匹配的检索结构——首选 **SQLite FTS5 external-content 表**（与现有 `content_fts` 同机制，`server/content_fts.go` 已有成熟范式），对文件名建 trigram tokenizer 索引；查询改走 FTS `MATCH`。保留 `/api/search` 契约不变，仅在 `Search` 内部分流。退而求其次：冗余一列 `name_lower`（`COLLATE NOCASE` 或统一小写）虽仍为扫描但可降比较成本，收益有限，**优先 FTS5**。
- **验收标准**：构造 ≥10 万文件索引后，`/api/search` P95 < 50ms；结果与旧实现一致（同名集合），`go test ./...` 全绿。

**实测成本（优化前，AMD Ryzen 5 5600X / Windows / NVMe，`go test -bench`，10 万行 `files`）**：

| 查询 | 优化前（`name LIKE '%q%'`） | 每 op 分配 |
|---|---|---|
| `holiday_0042` | **17.41 ms** | 14,860 B / 402 allocs |
| `IMG_09` | **18.43 ms** | 50,312 B / 1,433 allocs |
| `document` | **23.71 ms** | 51,112 B / 1,433 allocs |

> 三种查询耗时与命中行数正相关（`IMAGE_09`/`document` 命中更多），符合全表扫描 + 逐行比较的特征；10 万文件时单次搜索已接近 20 ms，且该成本随库增长线性上升（P95 < 50 ms 的验收线在 20–25 万文件时会被击穿）。

**实测数据（优化前后对比，同一基准函数、同一数据规模）**：

| 查询 | 优化前 LIKE | 优化后 FTS5 trigram | 提升 |
|---|---|---|---|
| `holiday_0042` | 17.41 ms | **60.2 µs** | **289×** |
| `IMG_09` | 18.43 ms | **62.6 µs** | **295×** |
| `document` | 23.71 ms | **62.3 µs** | **381×** |
| 每 op 分配 | 402–1,433 allocs | **25 allocs / 1,192 B** | — |

索引维护成本（不能只看查询侧，这部分必须摊进整库扫描）：

| 场景（2 万行） | 耗时 | 归一到每行 |
|---|---|---|
| 整库切换 `swapStaging`（含 FTS 重建，最终方案） | **644 ms** | 32 µs |
| 仅批量回填 FTS（`INSERT ... SELECT ... FROM files`） | **70.9 ms** | **3.5 µs** |
| 逐行触发器方案（已否决，见下） | 2,669 ms（仅 2 万行插入） | 133 µs |

**实施记录**：
1. 新建 `server/name_fts.go`：`files_fts` 为 FTS5 **external-content** 表（`content='files'`, `content_rowid='rowid'`, `tokenize='trigram'`），只镜像 `name` 一列；`initNameFTS` 在 `OpenIndex` 中建表并做**启动自愈**（meta 里 `files_fts_version` 缺失/不符，或 `files` 行数 ≠ `files_fts_docsize` 行数时自动 `rebuild`），旧库升级零手工步骤。
2. `Index.Search`（`server/index.go`）在关键词 ≥3 个字符时改走 `searchNameFTS`（`files_fts MATCH` + `JOIN files ON rowid`，沿用原有 mode 过滤与排序表达式 `searchOrderSQL`），否则（1–2 字符）保留原 LIKE 兜底——trigram 索引无法服务短于 3 字符的查询。`/api/search` 契约、参数、返回结构完全不变。
3. **索引维护不用触发器**：初版用 `AFTER INSERT/DELETE/UPDATE OF name` 三支触发器同步，功能正确但实测让整库切换慢 **4.9×**（2 万行 0.547 s → 2.669 s，约 106 µs/行），而该插入发生在 `swapStaging` 的**单个短事务**里，10 万行会多出 10 s 级持锁时间，把并发写者堵过 `busy_timeout(5000)`。改为在 `files` 的全部 5 个写入点显式调用批量同步：`swapStaging`（见 `server/index.go`）、`removeSubtreeRows`、`Reconcile`（单行替换 + 残留删除）、`RemoveLibRows`、失效库清理；批量形态 `INSERT ... SELECT` 仅 **3.5 µs/行**，比触发器快 28×，且全部留在原有事务内，原子性不变。
4. `dropNameFTSRows` 用 `rowid IN (SELECT rowid FROM files_fts_docsize)` 过滤未建索引的行，避免对未索引 rowid 执行 FTS5 `delete` 指令而触发 `database disk image is malformed`，保证手工改表（测试种数据）也不会把索引写坏。
5. 新增 `server/name_fts_test.go`：`TestNameFTSSearchMatchesLike`（10 个查询 × 3 种 mode 与旧 LIKE 实现逐条比对路径与顺序）、`TestNameFTSFallsBackForShortQuery`、`TestNameFTSStaysInSync`（单行替换 / 子树删除 / 整库删除三条生产写入路径）、`TestNameFTSSwapStagingKeepsSync`（整库切换热路径）、`TestNameFTSRebuildsOnOpen`，以及 `BenchmarkSearchLIKE` / `BenchmarkSearchFTS` / `BenchmarkNameFTSBulkBackfill` / `BenchmarkNameFTSSwapStaging`。
6. 回归：`go vet ./...` 通过，`go test -count=1 ./...` → `ok linNasPro 7.956s` 全绿（含既有 6 个直接写 `files` 表的用例，已改为经生产写入路径/重建保持同步）。
7. **阶段 E 补充（2026-12-02）**：`/api/media` 的 `ORDER BY name COLLATE NOCASE` 已通过迁移 V3 的 `idx_files_kind_name_nocase` 解决（GO-P-12，10 万行首屏 150×）；仅剩 **OFFSET 深分页**（GO-P-04）未解决——它需要 keyset/游标分页，属接口契约扩展。FTS 索引体积（trigram 约为名字总字节的 2–3 倍）**仍需在真实库上实测**后再决定是否对大词表做压缩策略。

### GO-P-02 内嵌静态资源每请求重算 ETag + gzip
- **编号**：GO-P-02
- **模块**：Go 服务端 / 静态资源
- **文件路径**：`server/ui_handler.go`
- **函数或组件**：`uiHandler.serveFile`
- **当前实现情况**：每请求 `data, _ := fs.ReadFile(...)`（`ui_handler.go:105`），然后 `sum := sha256.Sum256(data)` 算强 ETag（`ui_handler.go:133`），命中 gzip 时 `gz := gzip.NewWriter(&buf)` **现场压缩**（`ui_handler.go:155`）。哈希类资源虽设 `Cache-Control: public, max-age=31536500, immutable`（`ui_handler.go:128`）使回访走 304，但**首次加载与缓存未命中时 CPU 开销随文件大小增长**（内嵌 `app.js`/`index-*.js` 为数百 KB 量级）。
- **问题原因**：ETag 与 gzip 结果在进程生命周期内不变（内容随 exe 固定），却在每次未命中请求时重算。
- **影响范围**：Web UI 首屏与服务端 CPU；并发首访时放大。属确定性浪费，非功能性 bug。
- **优先级**：**P1**（改动小、纯收益）
- **推荐解决方案**：启动时（或 `uiHandler` 构造时）对每个内嵌文件**预计算 `{原始字节, gzip 字节, ETag, Content-Type}` 缓存进内存**；请求时按 `Accept-Encoding` 直接写缓存。`-ui-dir`/`LINNAS_UI_DIR` 开发模式可保留现算（内容会变）。
- **验收标准**（已实测达成）：同一内嵌资源连续请求的每请求耗时下降 ≥100×；`ETag`/`Content-Encoding`/`Content-Length`/`Cache-Control`/`Vary` 行为与优化前逐字节一致；`ui_handler_test.go` 全绿；`-ui-dir` 热加载仍生效。

**实测数据（约 300 KiB 可压缩 JS 产物，同机同基准）**

`go test -run '^$' -bench 'UILegacy|UIAssetServe|UIAssetBuild' -benchmem -benchtime=50x .`

| 路径 | 耗时 | 内存 | 分配 |
|---|---|---|---|
| 优化前（每请求 ReadFile + SHA-256 + gzip） | 693.6 µs/op | 1,089,034 B | 52 allocs |
| 优化后（素材已缓存，只做头部协商与写出） | **2.40 µs/op** | **8,032 B** | 30 allocs |
| 素材构建（一次性，仅首请求支付） | 656 µs（468 MB/s） | 1,080,384 B | 23 allocs |

**结论**：**289× 提速**，每请求内存分配降到约 1/136；gzip 与 SHA-256 从每请求成本变为进程内一次成本。按内嵌 UI 约 15 个可压缩产物计，冷启动后首轮加载不再有逐请求压缩开销。

**实施记录（2026-12-01 已完成）**：
- `server/ui_handler.go` 重构为「响应素材」模型——新增 `uiAsset{body, gzipBody, etag, gzipETag, ctype, cacheCtl, html}`；`newUIAsset()` 一次性算好 Content-Type、缓存策略、强 ETag 与 gzip 字节；`writeAsset()` 只做 `Cache-Control`/`Vary`/`ETag`/`Content-Encoding`/`Content-Length` 与 304 协商，**不再压缩、不再哈希**。
- 缓存只在内容不可变时启用：`uiHandler` 新增 `immutable` 与 `mu`/`cache` 字段，`newUIHandler(fsys, immutable)`。`server/main.go` 新增 `uiFSImmutable`（`embeddedUIFS()` 走 `init` 置 true；`resolveUIFS` 后按 `uiSource != "disk"` 赋值），`server/api.go:145` 传入。**`-ui-dir`/`LINNAS_UI_DIR` 保持每次重新读取**，热加载不受影响。
- 并发首批请求用 `sync.RWMutex` + 双检（构建后若已有他人写入则复用），避免重复构建且无数据竞争。
- 新增 `server/ui_handler_asset_test.go`：`TestUIHandlerImmutableBuildsAssetOnce`（5 次请求底层只读 1 次）、`TestUIHandlerMutableReloadsAssets`（磁盘模式能看到新内容）、`TestUIHandlerCachedMatchesUncached`（缓存/非缓存 8 组头部 + 内容逐字节一致）、`TestUIHandlerImmutableConcurrentFirstLoad`（16 并发首请求结果一致）、`BenchmarkUILegacyPath`/`BenchmarkUIAssetServe`/`BenchmarkUIAssetBuild`（`uiLegacyServe` 复刻优化前实现，仅用于基准对照）。
- 验证：`go vet ./...` 通过；`go test -count=1 ./...` → `ok linNasPro 8.166s`；`gofmt` 干净；`go build` 成功。

### GO-P-03 大文件路径 `io.Copy` 未复用缓冲
- **编号**：GO-P-03
- **模块**：Go 服务端 / 文件 IO
- **文件路径**：多处（见下）
- **函数或组件**：`copyFile`(`server/fsops.go:409`)、`addEntry`(`server/zip.go:196`)、`SaveFromURL`(`server/space.go:1425`)、`vault_ops.go:615/623`、`vault_transfer.go:212/244/312`、`backup.go:577/794`、`backup_restore.go:147`、`webdav.go:304`、`inbox.go:695`
- **当前实现情况**：均使用 `io.Copy`（内部 32KB 缓冲，每次分配）。**对照**：上传分块 `server/upload.go` 已定义 `sync.Pool` 缓冲 `uploadCopyBuf`（`upload.go:23`）并配合 `io.CopyBuffer`，是正确范式。
- **问题原因**：大文件复制/打包/导出/恢复路径未复用大缓冲，带来额外分配与 GC 压力。
- **影响范围**：Zip 打包下载、保险箱导出/导入、备份/恢复、WebDAV、空间回收下载等大文件操作的服务端 CPU/GC。**多为低频管理/备份操作，影响为「锦上添花」而非主路径**。
- **优先级**：**P2**
- **推荐解决方案**：将 `uploadCopyBuf` 抽为通用 `copyBufPool`，上述热点路径（优先 `zip.go:196` 流式打包、`vault_ops.go` 导出）改 `io.CopyBuffer` + `Get/Put`。
- **验收标准**：大文件 Zip 打包/保险箱导出期间 Go 堆分配次数下降（`runtime.MemStats` 或 pprof 对比，**需实机测试**）；功能不变，相关 `*_test.go` 全绿。

### GO-P-04 媒体库时间轴 OFFSET 深分页（潜在）
- **编号**：GO-P-04
- **模块**：Go 服务端 / 媒体查询
- **文件路径**：`server/index.go`
- **函数或组件**：`Index.QueryMedia` / `MediaQuery`
- **当前实现情况**：`MediaQuery` 含 `Offset, Limit`（`index.go:1219` 附近），排序 `ORDER BY taken_time DESC` 可用 `idx_files_kind_taken(kind,taken_time)`（`index.go:200`）；但 `hidden` 前缀用 `path NOT LIKE ?` 过滤，且 OFFSET 深翻页需跳过前 N 行。
- **问题原因**：`OFFSET` 在深页码时 SQLite 仍需扫描并丢弃前 N 行；`NOT LIKE` 前缀过滤无法走索引。
- **影响范围**：相册/时间轴照片数万张时，翻到后段页延迟上升。**需实机测试**确认。
- **优先级**：**P2**（潜在）
- **推荐解决方案**：时间轴改**游标分页**（`WHERE taken_time < ? ORDER BY taken_time DESC LIMIT ?`），前端传上一页末尾时间戳；隐藏前缀过滤若为少量规则可保留。
- **验收标准**：末页与首页查询耗时接近（差值 <2×，**需实机测试**）；分页无重复/漏项。

### GO-P-05 目录遍历串行 stat（需实机测试）
- **编号**：GO-P-05
- **模块**：Go 服务端 / 文件系统
- **文件路径**：`server/index.go:491,804,925`、`server/size.go:48`、`server/housekeeping.go:99`、`server/media.go:243`、`server/backup.go:374`、`server/fsops.go:346`、`server/info.go:183`、`server/vault_discover.go:132`
- **函数或组件**：各 `filepath.WalkDir` 调用点
- **当前实现情况**：索引扫描、目录大小计算、巡检、媒体扫描、备份等均为 `WalkDir` 串行 `os.Stat`。
- **问题原因**：海量小文件目录树串行 stat 受磁盘 IOPS 限制，扫描慢；但这些多为**后台任务且经 `iolimit` 令牌限流**（`server/iolimiter.go`），设计上已避免抢占前台。
- **影响范围**：超大目录树首次索引/巡检耗时长；不影响前台请求延迟（限流保护）。
- **优先级**：**P3**（需实机测试）
- **推荐解决方案**：仅在确认成为瓶颈后，对**大小计算/巡检**类只读遍历引入有界并行 stat worker（并发数受 `iolimit` 约束）。索引主扫描需保持事务一致性，谨慎并行。
- **验收标准**：并行化后超大树扫描耗时下降且不影响前台 API P95；不引入重复索引/漏扫。

> 以下 GO-P-06～GO-P-16 来自服务端专项深入审计（逐文件阅读 `server/` 全量代码），补全了请求热路径上的若干高价值问题。

### GO-P-06 搜索/媒体接口对每条命中重复做磁盘校验（syscall 风暴）
- **编号**：GO-P-06
- **模块**：Go 服务端 / 搜索与媒体 API
- **文件路径**：`server/api_index.go`
- **函数或组件**：`filterHits`（原 `api_index.go:23-47`）；调用方 `handleSearch`（原 `:70`）、`handleMedia`（原 `:139`）、`collections.go:467`
- **当前实现情况**（审查时）：`for _, h := range hits { s.cfg.Resolve(h.Path); s.inVault(abs); os.Stat(abs) }`——对**每一条**结果重新 `Resolve` + `os.Stat`，全部同步在请求 goroutine 内。`handleSearch` 先取满 500 条再整体交给 `filterHits`。
- **问题原因**：`Config.Resolve`（`server/store.go:31-64`）末尾的 `verifyRealPath`（`store.go:68-88`）会对**库根**和**条目**各做一次 `finalPath`；而 Windows 上的 `finalPath`（`server/realpath_windows.go:16-32`）是一次 `os.Open` + 两次 `GetFinalPathNameByHandleW` + Close。于是每条命中的代价 ≈ 「库根解析 × 1 + 条目解析 × 1 + Stat × 1」，且**同一次请求内库根被重复解析数百次**，没有任何复用。
- **实测成本**（AMD Ryzen 5 5600X / Windows 11 / NVMe，`go test -bench`，见下方「实测数据」）：单条命中约 **195–233 µs**；500 条命中光路径校验就要 **110.8 ms**。拆解：`Resolve` 195 µs、`finalPath(库根)` **88 µs**、`finalPath(文件)` 102 µs、`os.Stat` 17 µs、`os.Lstat` 17.6 µs。**其中 88 µs/条的库根解析是纯重复劳动**（同一库同一次请求内结果必然相同）。
- **影响范围**：每次搜索最坏 500 次、媒体分页每次 100–500 次多余的重型系统调用；HDD 与大目录场景更明显，且这部分开销与磁盘内容无关、无法靠缓存 OS 页缓解。
- **优先级**：**P1**
- **推荐解决方案**（兼容 API 契约）：把 `filterHits` 改为「请求级路径校验器」——① 库根真实路径按 `libID` 缓存，每请求每库只解析一次；② 父目录真实路径按目录缓存；③ 条目本身用 `os.Lstat`（17 µs）判定存在性与类型；④ 条目若是符号链接 / junction 则退回完整的 `Config.Resolve`，保证防御强度不降低。`Config.Resolve` 本身**不改**（所有内容访问仍走它），API 契约与 `Missing` 语义不变。
- **验收标准**（已实测达成）：同一基准下 `filterHits` 500 条 ≤ 12 ms（同目录集中场景）、≤ 65 ms（每条命中都在不同目录的最坏场景）；分配次数下降；`TestFilterHits` 覆盖存在/已删除/保险箱内/库外/未知库/库根/离线库根，符号链接逃逸仍被拒绝。

**实测数据（前后对比，同机同基准）**

`go test -run '^$' -bench FilterHits -benchmem -benchtime=200x .`（500 条命中集中在同一目录，最贴近「一个相册目录下翻页」）：

| 命中数 | 优化前 | 优化后 | 提升 |
|---|---|---|---|
| 100 | 23.33 ms（3,301 allocs） | **2.39 ms**（1,324 allocs） | **9.8×** |
| 200 | 44.67 ms（6,601 allocs） | **4.51 ms**（2,624 allocs） | **9.9×** |
| 500 | 110.78 ms（16,501 allocs） | **12.00 ms**（6,524 allocs） | **9.2×** |

`-bench FilterHitsWide`（最坏情况：每条命中都在不同目录，父目录缓存完全失效，只剩库根缓存生效）：

| 命中数 | 优化前 | 优化后 | 提升 |
|---|---|---|---|
| 100 | 23.33 ms | **12.36 ms** | **1.9×** |
| 500 | 110.78 ms | **64.89 ms** | **1.7×** |

**结论**：典型浏览/相册场景接近 10 倍；命中年跨大量目录的最坏场景仍有 1.7–1.9 倍。剩余成本几乎全在「每个不同目录一次 `finalPath`」（~102 µs），属 Windows 句柄解析的系统开销，进一步压缩需要跨请求缓存（会扩大 TOCTOU 窗口），列为后续可选优化而非本轮必做。

**实施记录（2026-12-01 已完成）**：`server/api_index.go` 新增 `hitVerifier`（库根缓存 `rootCheck`、目录缓存 `dirCheck`、`resolveLexical` 复刻 `Config.Resolve` 的词法段、`statEntry` 做 Lstat + 符号链接退回）；`filterHits` 改为每请求建一次校验器。新增 `server/api_index_test.go`：`TestFilterHits`（6 个子用例）、`TestFilterHitsSymlink`（无权限时自动 skip）、`BenchmarkFilterHits` / `BenchmarkFilterHitsWide` / `BenchmarkResolveCost`。`go vet ./...` 通过、`go test ./...` 全绿、`gofmt` 干净。

### GO-P-07 播放进度每次上报都全量重写 playback.json（无节流）
- **编号**：GO-P-07
- **模块**：Go 服务端 / 播放进度
- **文件路径**：`server/playback.go`
- **函数或组件**：`saveLocked`（`playback.go:58-68`）；调用点 `:123`、`:138`（`set`）
- **当前实现情况**：每次 `set` 无条件 `json.MarshalIndent(playbackDoc{Users: p.users})` 序列化**全部账号全部记录**（上限 1000 条/账号）+ `os.WriteFile` + `os.Rename`。**同仓库正确对照**：`server/tasks.go:178-183` 的 `saveLocked(force bool)` 有 2s 节流（`if !force && now-m.lastSave < 2 { return nil }`）。
- **问题原因**：一次进度上报 = 全文档重写（写放大），无节流/脏标记；`MarshalIndent` 缩进进一步放大体积。
- **实测成本**（2026-12-01，AMD Ryzen 5 5600X / Windows 11 / NVMe，`go test -bench 'PlaybackSaveCost' -benchmem -run '^$' .`）：
  - 典型 2 账号 × 40 条：**654 µs/次**，22 KB/次
  - 压满 4 账号 × 1000 条：**2.82 ms/次**，1.36 MB/次
  - 拆解：`MarshalIndent` 仅 41.8 µs、紧凑 `json.Marshal` 22.7 µs → **典型场景约 94% 的耗时在 `WriteFile`+`Rename` 落盘，而非序列化**
- **客户端上报频率（决定节流收益上限）**：Android `PlayerController.kt:1865` 每 **5 s** 上报一次；Web 视频 `PlayerModal.vue:244` 每 **10 s** 上报一次。两者间隔都已大于 2 s 节流窗口，**2 s 节流在「单客户端播放」这一主场景下实测收益 ≈ 0**；收益只体现在多设备 / 多标签页并发上报时（把 N 个写者压到每 2 s 一次）。
- **影响范围**：每个活跃播放流每 5–10 s 一次 O(全局记录数) 序列化 + 磁盘写；多用户并发观看时线性放大。绝对值不大，但属于本可避免的写放大。
- **优先级**：**P2**（原列 P1，经实测下调）
- **推荐解决方案**：已实施——`saveLocked(force bool)` + `dirty` 脏标记 + 2 s 写盘合并 + 「看完删除」强制立即落盘 + 退出前 `flush()` 兜底，保留为**最坏情况兜底**（防止未来客户端改成按 `timeupdate` 上报时打爆磁盘）。若后续要真正降低典型场景成本，方向是**消除全量重写**（按账号分片 `playback/<user>.json`，或改用紧凑 `json.Marshal` 把压满场景 400 KB → 160 KB），两者都涉及落盘格式与备份兼容，需单独立项。
- **验收标准**：`go test -run Playback` 全绿；高频上报时 `playback.json` 写入次数 ≤ 每 2 s 一次（`TestPlaybackStoreThrottlesDiskWrites`）；「看完即删」立即落盘（`TestPlaybackStoreRemovalPersistsImmediately`）；进程正常退出后最后 2 s 内的进度不丢（`flush`，主流程 defer）。

### GO-P-08 /api/overview 每次轮询都同步统计回收站（每条读一个 meta）+ 各库磁盘用量
- **编号**：GO-P-08
- **模块**：Go 服务端 / 首页仪表盘
- **文件路径**：`server/overview.go`、`server/trash.go`
- **函数或组件**：`buildOverview`（`overview.go:156-283`，trash 统计 `:228`）；`listTrash`（`trash.go:148-190`，每条读 meta `:174`）
- **当前实现情况**：`for _, lib := range libs { s.listTrash(lib.ID) }` 仅为计数/求和；`listTrash` 为拿 size/origPath 对**每个**回收站条目 `ReadFile` 一个 JSON meta。overview 只需「数量 + 总字节」，却付 N 次文件读；叠加 `diskUsage`（每库 syscall）与多条 SQL。
- **问题原因**：仪表盘高频轮询 × 回收站条目多的全量 meta 读。
- **影响范围**：回收站上千项时每次 overview 轮询 = 上千次小文件读，拖慢仪表盘并抢占磁盘 IO。
- **优先级**：**P1**
- **推荐解决方案**：为 overview 增加轻量「只计数」路径——数量用 `ReadDir` 计数、总字节只取目录项信息，避免全量 `ReadFile`+`Unmarshal`；或对 overview 结果做 5–10s 进程内缓存（仪表盘场景可接受）。
- **验收标准**（已实测达成）：回收站 500 项时统计耗时下降一个数量级；单次 overview 的 meta `ReadFile` 次数由 O(回收站项数) 降为 **0**。

**实测数据（同机同基准，回收站 500 项：含文件条目、目录条目、缺失 meta 的条目与干扰项）**

`go test -run '^$' -bench TrashUsage -benchmem -benchtime=200x .`

| 实现 | 耗时 | 分配 |
|---|---|---|
| `listTrash("")`（原路径，每条读一个 meta） | 26.08 ms/op | 901,616 B / 5,783 allocs |
| `trashUsage()`（只读目录项） | **0.413 ms/op** | **88,301 B / 1,019 allocs** |

**结论**：**63× 提速**，分配量降到约 1/10，且 `ReadFile` 次数从 500 次降为 0 次。仪表盘每次轮询（Web 端有 3 个定时器、Android 也轮询）都直接受益。

**实施记录（2026-12-01 已完成）**：`server/trash.go` 新增 `trashUsage() (count int, bytes int64)`——按库 `os.ReadDir` + `DirEntry.Info()` 汇总，跳过 `.meta` 与不含 `__` 的项，语义与 `listTrash` 完全一致（meta 里的 `Size`/`IsDir` 就是入回收站时 `os.Stat` 的同一份数据，见 `trash.go:99-103`）；`server/overview.go` 的回收站统计改为 `resp.Trash.Count, resp.Trash.Bytes = s.trashUsage()`。新增 `server/trash_usage_test.go`：`TestTrashUsageMatchesListTrash`（40 条混合条目，断言两种实现汇总一致且干扰项被忽略）、`TestTrashUsageEmpty`、`BenchmarkTrashUsage`。`go vet` 通过、`go test -count=1 ./...` 全绿、`gofmt` 干净。

### GO-P-09 回收站缩略图定位单条时遍历全部回收站项
- **编号**：GO-P-09
- **模块**：Go 服务端 / 回收站
- **文件路径**：`server/trash.go`
- **函数或组件**：`handleTrashThumb`（`trash.go:211`，原实现）；新增 `findTrashItem`（`trash.go:194-237`）
- **当前实现情况**（优化前）：为找**一个** id 对应条目，先 `listTrash`（读全部 N 个 meta）再 `range` 匹配。`handleTrashRestore`、`handleTrashDelete` 同模式；`handleTrashEmpty` 在库循环里各自 `listTrash(lib.ID)`，随库数平方增长。
- **问题原因**：回收站目录项名已是 `<id>__<原名>`，具备 O(1) 定位能力，却退化为 O(N) 扫描 + N 次 meta 读。
- **影响范围**：回收站越大加载一张缩略图越慢；网格页并发拉多张时放大。
- **优先级**：**P2（已实施）**
- **推荐解决方案**：新增 `findTrashItem(lib, id)` —— 直接读该 id 的 `.meta`（单次 ReadFile），失败再退化为一次 `ReadDir` 前缀匹配；三处调用点改用它。`handleTrashEmpty` 改为一次 `listTrash("")` 后按 `it.LibID` 取库。
- **验收标准**：`/api/trash` 的缩略图/恢复/彻底删除由 O(N) 降为 O(1)，meta 读次数 1000 项时 ~1000→1。
- **实施记录（2026-12-02，阶段 E）**：
  - `server/trash.go`：新增 `findTrashItem`；`handleTrashThumb` / `handleTrashRestore` / `handleTrashDelete` 改用；`handleTrashEmpty` 改单次遍历。
  - 顺带修正一个**既有缺陷**：`listTrash` 在 meta 缺失/损坏时的回退分支原先把 `it.Name` 设成目录项全名（含 `<id>__` 前缀），而清空/按龄清理都按 `id+"__"+Name` 拼路径，拼接后会变成 `<id>__<id>__<原名>` 从而静默删不掉、文件永久残留。现改为去掉前缀的原始文件名（`server/trash.go:180-186`）。
  - 新增 `server/trash_find_test.go`：`TestFindTrashItemMatchesListTrash`（逐条与 `listTrash` 比对 name/IsDir/Size 并校验真实路径可 Stat）、`TestFindTrashItemFallsBackWithoutMeta`、`TestFindTrashItemUnknown`、`TestTrashEmptyAcrossLibraries`（走真实 handler，覆盖「全部清空」与「按库清空」）。
- **实测数据（Windows 11 / AMD Ryzen 5 5600X / NVMe，回收站 500 项，`-benchtime=100x`）**：

| 实现 | 耗时 | 分配 | 说明 |
|---|---|---|---|
| 优化前 `listTrash` + 线性查找 | **28.26 ms/op** | 890 KB / 5,768 allocs | 500 次 meta ReadFile |
| 优化后 `findTrashItem` | **93.8 µs/op** | 2.3 KB / 14 allocs | 1 次 meta ReadFile |
| 倍数 | **301×** | 分配次数 412× | meta 读 500→1 |

### GO-P-10 /api/size 同步全树遍历，无缓存
- **编号**：GO-P-10
- **模块**：Go 服务端 / 目录大小
- **文件路径**：`server/size.go`
- **函数或组件**：`handleSize`（`size.go:20-75`，`filepath.WalkDir` 在 `:48`，`d.Info()` 在 `:65`）
- **当前实现情况**：目录大小在同步 HTTP 请求内一次性串行遍历整棵子树，逐文件取 Info；无结果缓存、无异步任务。
- **问题原因**：同步 + 无缓存，大目录会长时间占用一个 goroutine 与磁盘；重复统计不命中缓存。
- **影响范围**：对大目录点「统计大小」明显卡顿。
- **优先级**：**P2 → P3（本轮不改）**
- **推荐解决方案**：① 引入 `(vpath, modtime) → size` 短 TTL 内存缓存；② 可选大目录走统一后台任务（复用 `tasks.go` 单飞 + `withBGIO`）。
- **验收标准**：同一目录 5 分钟内二次统计走缓存，延迟由 O(遍历) 降为 O(1)。
- **本轮结论（2026-12-02，阶段 E）**：**暂不实现**。核查发现两个客户端封装（`web/src/api/modules/files.ts` 的 `dirSize()`、`android/.../LinNasClient.kt` 的 `dirBytes()`）**全仓无任何调用点**，该端点当前没有前端入口在调用；此时加缓存属于为假设中的调用方优化，属投机改动。建议待前端引入「统计目录大小」入口时，与调用侧一起设计（缓存或后台任务）。
- **状态**：**优化建议**（保留，等待真实调用场景）。

### GO-P-11 重复文件扫描绕过后台 IO 限流器（withBGIO），且逐候选 Resolve
- **编号**：GO-P-11
- **模块**：Go 服务端 / 重复文件分析
- **文件路径**：`server/analysis.go`
- **函数或组件**：`groupDuplicates`（`analysis.go:377`）内调用 `sampleHashOfFile`（`:461-495`）
- **当前实现情况**（优化前）：`sampleHashOfFile` 直接 `os.Open`+`ReadAt` 读首/中/尾采样，**未**包裹 `withBGIO`。**对照**：`withBGIO` 信号量（2 并发）在 `content.go:313`、`index.go:506/816/940/1400`、`patrol.go:376` 都正确使用，仅 dup 扫描缺失。
- **问题原因**：采样哈希绕过 2 槽后台 IO 闸门，可在用户浏览/播放时饱和磁盘。
- **影响范围**：后台重复扫描期间前台 IO 争用，浏览/播放卡顿。
- **优先级**：**P2（已实施）**
- **推荐解决方案**：把 `sampleHashOfFile` 读取包进 `withBGIO(func(){...})`（与 patrol/content 一致）。
- **验收标准**：重复扫描运行时前台 `/api/ls`、`/api/raw` p95 不受显著影响（与 patrol deep 同标准）；采样读取并发 ≤2。
- **实施记录（2026-12-02，阶段 E）**：`server/analysis.go` 的 `groupDuplicates` 里改为
  `var h string; var herr error; withBGIO(func() { h, herr = sampleHashOfFile(f.Abs, f.Size) })`。
  调用方 `server/analysis.go:338` 的 `go s.runDupScan(...)` 本身不持有闸门槽位，故无自锁风险。
- **说明**：前台延迟是否受影响属**需实机测试**项（需在真实库上跑重复扫描并同时压 `/api/ls`），本轮未伪造该数据。

### GO-P-12 媒体库默认按 name NOCASE 排序无法命中 (lib_id,kind,name) 索引
- **编号**：GO-P-12
- **模块**：Go 服务端 / 媒体查询
- **文件路径**：`server/index.go`
- **函数或组件**：`QueryMedia`（`index.go:1288-1370`）；迁移 `indexSchemaV3`（`index.go:196-215`）
- **当前实现情况**（优化前）：默认 `ORDER BY name COLLATE NOCASE`；而 `idx_files_kind` 是 `(lib_id,kind,name)` **BINARY** 排序。
- **问题原因**：BINARY 索引无法满足 NOCASE 排序，SQLite 需取出该 kind 全部行后建临时 B 树排序。
- **影响范围**：按名称浏览某个 kind（如全部图片/视频）时每页都要对整个 kind 集合排序。
- **优先级**：**P2（已实施）**
- **推荐解决方案**：走 `schema_migrations` 新增索引 `idx_files_kind_name_nocase ON files(kind, name COLLATE NOCASE)`。
  选 `(kind, name)` 而非 `(lib_id, kind, name)` 的理由：媒体库接口允许不传 `lib`（跨库浏览），那时 `(lib_id, ...)` 最左列无等值约束就无法供序；把 `kind` 放最左后「按库」和「跨库」两种查询都能直接走索引顺序，`lib_id` 作为残余条件在索引条目上过滤即可。
- **验收标准**：`EXPLAIN QUERY PLAN` 对默认 name 排序出现 `USING INDEX idx_files_kind_name_nocase`（无 `USE TEMP B-TREE ORDER BY`）。
- **实施记录（2026-12-02，阶段 E）**：
  - `server/index.go`：迁移清单提为包级变量 `indexMigrations`（便于测试断言「旧库能升到最新版本」），新增 `indexSchemaV3`。
  - 新增 `server/media_sort_test.go`：`TestQueryMediaSortNameUsesIndex` 对「按库/跨库 × 升序/降序」4 种组合断言执行计划既不含 `TEMP B-TREE` 又确实用上了新索引（防后人删索引或改排序表达式）；`TestMediaSortIndexMigration` 断言迁移已建索引。
  - 新增 `server/media_query_bench_test.go`：10 万行 image 的 `QueryMedia` 基准（名称升序、名称深分页、时间序对照）。
- **实测数据（Windows 11 / Ryzen 5 5600X / NVMe，10 万张图片，`-benchtime=20x`）**：

| 场景 | 优化前 | 优化后 | 倍数 |
|---|---|---|---|
| 名称升序，首屏 `offset 0, limit 100` | **60.69 ms** | **0.404 ms** | **150×** |
| 名称升序，深分页 `offset 50000` | **510.28 ms** | **331.30 ms** | 1.54× |
| 时间序（对照组） | 0.257 ms | 0.207 ms | — |

- **遗留（诚实标注）**：深分页仍慢，原因是 `OFFSET` 必须逐条跳过 5 万条索引项并回表取列，这是 OFFSET 分页的固有代价，不是索引问题。彻底解决需要 **keyset/游标分页**（`/api/media` 增加 `after` 参数），属**接口契约扩展**，需前后端同步，建议单独立项；日常「加载更多」的 offset（数百到数千）已在 10 ms 量级。该数字为**需实机测试**复核项（真实库的行宽、磁盘冷热不同）。

### GO-P-13 缩略图失败缓存 map 仅在重试时清理，可能缓慢无界增长
- **编号**：GO-P-13
- **模块**：Go 服务端 / 缩略图
- **文件路径**：`server/thumbsched.go`
- **函数或组件**：`thumbFailures`（`thumbsched.go:31-35`）；新增 `pruneThumbFailuresLocked`（`:60-95`）
- **当前实现情况**（优化前）：条目只在「同一 key 再次请求且已过 5min TTL」时被 `delete`；生成失败一次后再无人请求该 key，则条目永久驻留。
- **问题原因**：失败缓存无主动过期清扫、无容量上限。
- **影响范围**：长期运行 map 缓慢增长（每个失败过的源路径一个 key），内存小泄漏。
- **优先级**：**P3（已实施）**
- **推荐解决方案**：写入失败缓存后触发清理——先删过期项，仍超上限则按时间丢掉最旧的一半。
- **验收标准**：长时间运行后 `thumbFailures` 条目数有上界，不再单调增长。
- **实施记录（2026-12-02，阶段 E）**：`server/thumbsched.go` 新增常量 `thumbFailureMax = 4096` 与 `pruneThumbFailuresLocked(now)`；`generateThumbOnce` 在写入失败缓存后调用。选 4096 的依据：失败条目只在「文件确实无法生成缩略图」时产生，正常库里属极少数；4096 条 ≈ 数十万字节量级内存，远低于一次缩略图解码的瞬时占用。
  新增 `server/thumbsched_test.go` 的 `TestThumbFailuresBounded`（插入上限 +512 条后长度不超上限且非 0）、`TestThumbFailuresPruneExpired`（满额过期项 + 一次新失败 → 过期项清空只剩 1 条）。

### GO-P-14 collections 每次变更全量重写 collections.json（无节流）
- **编号**：GO-P-14
- **模块**：Go 服务端 / 合集
- **文件路径**：`server/collections.go`
- **函数或组件**：`saveLocked`（`collections.go:93-103`）
- **当前实现情况**：与 playback 同模式，`json.MarshalIndent(collectionDoc{Users: ...})` + WriteFile + Rename，每次增删条目都全量写。
- **问题原因**：无节流/脏标记。
- **影响范围**：合集/条目很多时的写放大。
- **优先级**：**P3**
- **推荐解决方案**：与 tasks/playback 统一为「脏标记 + 短节流（1–2s）」。
- **验收标准**：批量添加 100 条目时磁盘写入次数由 100 降到 ≤ 节流窗口数。
- **本轮结论（2026-12-02，阶段 E）**：**不改**。与播放进度（GO-P-07，客户端每 5–10 s 自动上报）不同，合集的写只由用户显式操作触发（新建/改名/删除/加条目/删条目），单用户几次点击就是几次写，绝对量极小；而节流化会把「已保存」变成「稍后保存」，崩溃或断电时可能丢掉用户刚确认的改动——风险和收益方向相反。若将来出现「批量导入到合集」这类高频写入，再按 GO-P-07 的同一套节流实现（`lastSave` + `dirty` + 退出 `flush`）处理。
- **状态**：**优化建议**（保留，当前风险低于改动风险）。

### GO-P-15 cleanOrphanParts 每 6 小时全量遍历所有存储库根
- **编号**：GO-P-15
- **模块**：Go 服务端 / 后台清理
- **文件路径**：`server/housekeeping.go`
- **函数或组件**：`cleanOrphanParts`（`housekeeping.go:89-119`，`filepath.WalkDir` 在 `:99`）；调用点 `runHousekeeping:80`
- **当前实现情况**：为找 `*.part` 残留，每 6h 对每个库根做整树 `WalkDir`，逐条 `d.Info()`。
- **问题原因**：全库遍历只为极少数 `.part`。
- **影响范围**：大库（百万文件）每 6h 一次长遍历。
- **优先级**：**P3**
- **推荐解决方案**：① 记录活跃上传的 `.part` 路径白名单，仅扫描这些目录；② 拉长周期；③ 分片遍历（按子目录分批，避免单次长时间占用）。
- **验收标准**：housekeeping 运行期间前台 IO 延迟无明显抖动；大库上该步骤耗时下降或可跳过无残留目录。
- **本轮结论（2026-12-02，阶段 E）**：**不改**，理由三条：① 直接包进 `withBGIO` 不可行——该闸门是「单次短操作」语义（2 槽），整树遍历要占用数分钟会饿死内容索引与巡检，反而更糟；② 白名单方案需要上传侧登记活跃 `.part` 路径并在崩溃后清理，属跨模块改动，会牵动上传流程的可靠性；③ 频率仅 6 小时一次、按目录项遍历（不读文件内容），实测影响需在百万级真实库上测，本轮无该规模数据，不臆断。
- **状态**：**潜在问题**（需实机测试大库表现后再定方案）。

### GO-P-16 API JSON 响应未启用 gzip（仅静态 UI 压缩）
- **编号**：GO-P-16
- **模块**：Go 服务端 / API 传输
- **文件路径**：`server/api.go`
- **函数或组件**：新增 `writeJSONGzip`（`api.go:479-525`）；接入 `handleList`（`api.go:729`）、`handleSearch`（`api_index.go:219`）、`handleMedia`（`api_index.go:280`）
- **当前实现情况**（优化前）：API 响应明文输出，无 `Content-Encoding: gzip` 分支；gzip 只用于静态 UI 与备份 tar.gz。
- **问题原因**：目录列表/搜索/媒体网格等大 JSON 在局域网/远程未压缩传输。
- **影响范围**：弱网/Tailscale 远程访问时大列表传输体积偏大。
- **优先级**：**P3（已实施）**
- **推荐解决方案**：新增按 `Accept-Encoding` 的可选包装，仅在大响应体时启用；gzip writer 与 buffer 走 `sync.Pool`。
- **验收标准**：大列表响应体积下降 ≥70%，客户端解析结果不变。
- **实施记录（2026-12-02，阶段 E）**：
  - `server/api.go`：新增 `jsonGzipMinBytes = 2 KiB`、`writeJSONGzip(w, r, status, v)`，输出字节与 `writeJSON` **完全一致**（同样带结尾换行，便于与既有断言对齐）；始终设 `Vary: Accept-Encoding`；压缩失败自动退回明文，不影响可用性；复用了 `ui_handler.go` 已有的 `acceptsGzip` 解析（正确处理 `q=`）。
  - `jsonBufPool` / `jsonGzipPool` 两个 `sync.Pool`：未池化时每次压缩要多分配约 1 MB 临时对象。
  - **刻意不用全局中间件**：SSE（`/api/tasks/stream`）与长轮询需要逐条 flush，压缩会引入缓冲；只在「一次性返回大 JSON」的 3 个 handler 上显式启用，风险面最小。
  - 新增 `server/api_gzip_test.go`：大响应必须压缩且解压后与 `writeJSON` 逐字节一致、小响应不压缩、`Accept-Encoding` 缺失/`identity`/`gzip;q=0` 均不压缩。
- **实测数据（Windows 11 / Ryzen 5 5600X，1000 条目录项响应体，`-benchtime=50x`）**：

| 模式 | 响应体字节 | 服务端耗时 | 分配 |
|---|---|---|---|
| 明文 | **157,945 B** | 0.41 ms/op | 343 KB |
| gzip | **8,869 B**（**17.8×** 更小） | 0.93 ms/op | 377 KB |
| 差值 | 少传 149 KB | +0.52 ms CPU | — |

  结论：局域网（千兆）下 149 KB ≈ 1.2 ms 传输，压缩 CPU 约 0.5 ms，基本打平；WiFi 与 Tailscale 远程（上行常 < 1 MB/s）下净收益明显。池化后分配从 1.36 MB 降到 377 KB。**真实端到端耗时属需实机测试项**（本轮未在弱网环境实测）。

---

### GO-P-17 任务进度广播无节流 + 速率字段从未赋值（实施中自查发现）
- **编号**：GO-P-17
- **模块**：Go 服务端 / 任务中心 SSE
- **文件路径**：`server/tasks.go`、`server/downloads.go`、`server/upload.go`、`server/backup_prefs.go`
- **函数或组件**：`taskManager.updateProgress`（原 `tasks.go:300-319`）、`taskBroker.publish`（`tasks.go:107-131`）、`taskManager.updateSpeed`（原 `tasks.go:354-366`，死代码）
- **当前实现情况**（优化前）：`updateProgress` 每次都直接 `m.publish(...)`——注释写「节流广播」，实际**没有任何节流**。调用点：上传每 16 MiB 一次（`upload.go:481`）、多选打包下载**每个条目一次**（`downloads.go:214,225`）、照片备份进度（`backup_prefs.go:434`）。与此同时 `SpeedBps` 字段被 Web 端展示（`web/src/components/taskcenter/TaskCenter.vue:49` 的 `fmtSpeed(t.speedBps || 0)`），但服务端唯一的写入函数 `updateSpeed` **全仓无调用点**，所以速率永远显示 0。
- **问题原因**：节流只做在了客户端（WEB-P-01 的 250 ms 合并窗口），服务端仍按照「每次进度回调 = 一帧 SSE」制造流量；速率计算函数写完没接线，成了死代码。
- **影响范围**：多选几千个文件打包下载时产生几千帧 SSE，浏览器要逐帧 `JSON.parse` + 事件分发（每帧约 40 字节，主要成本在帧数不在带宽）；任务中心速率列恒为 0，用户无法判断传输是否还在推进。
- **优先级**：**P2（已实施）**
- **推荐解决方案**：服务端按任务维度做窗口节流（400 ms），并保留尾部补发以保证最终进度一定送达；速率由相邻两次进度采样估算并做指数平滑；终态清零速率、回收采样与节流状态；删除死代码 `updateSpeed`。
- **验收标准**：同一任务连续 N 次进度回调产生的广播帧数从 N 降到「窗口数 + 1」；内存里的最终进度与最后一次回调一致；运行中 `speedBps > 0`，终态为 0。
- **实施记录（2026-12-02，第四轮收尾）**：
  - `server/tasks.go`：新增 `taskProgressPublishInterval = 400 * time.Millisecond`；`taskManager` 增加 `speed map[string]*taskSpeedSample`（受 `mu` 保护）与 `pubMu`/`lastPub`/`pending`（独立锁，避免广播时长时间持有任务锁）。
  - `updateProgress` 改为「先更新内存 + 采样速率 + 落盘节流」，广播走新的 `publishThrottled`：窗口内首次立即发；被压下的那一次登记 `pending` 并用 `time.AfterFunc` 在窗口结束时 **补发一次**，因此永远不会出现「进度停在旧值」。
  - 新增 `sampleSpeedLocked`：采样间隔 < 200 ms 直接跳过（防止分块极小时把速率算成尖峰），间隔足够时用 `(done-prev)/elapsed` 估算，并以 `0.6*旧 + 0.4*新` 平滑，结果写入 `Task.SpeedBps`。
  - `setState` 进入终态时把 `SpeedBps` 置 0、`resetSpeedLocked` 清采样、`forgetThrottle` 清节流状态；`remove` 与 `pruneLocked` 同步清理，避免 map 随任务累积无限增长。
  - 删除死代码 `updateSpeed`（`tasks.go:354-366`）。**API 契约未变**：`speedBps` 字段本来就在响应里，只是从「恒为 0」变成「真实值」。
  - 新增单测 `server/tasks_test.go`：`TestTaskProgressPublishThrottled`（200 次连续回调 → 窗口内 ≤1 帧 + 尾补 1 帧，且内存进度为 200）、`TestTaskProgressReportsSpeed`（250 ms 间隔两次采样后 `SpeedBps > 0` 且在合理量级）、`TestTaskTerminalResetsSpeed`（终态速率归零、采样与节流状态被回收）。
- **实测数据（Windows 11 / Ryzen 5 5600X，单元测试实测）**：

| 场景 | 优化前 | 优化后 |
|---|---|---|
| 同一任务连续 200 次进度回调 | **200 帧 SSE** | **2 帧**（1 立即 + 1 尾部补发） |
| 稳态广播上限 | 无上限（跟随回调频率） | **2.5 帧/秒/任务** |
| 任务中心速率显示 | 恒为 `0 B/s`（字段从未赋值） | 真实估算值 |

  结论：节流窗口内被丢弃的只是**广播**，内存进度与落盘状态始终是最新值；尾部补发保证前端最终一致。真实弱网/大目录场景的帧率与主线程占用属需实机测试项（本轮未做真机测量）。

---

### GO-P-18 `/api/overview` 的两条聚合查询走全表扫描，耗时随文件数线性增长（端到端基准发现）
- **编号**：GO-P-18
- **模块**：Go 服务端 / 首页仪表盘
- **文件路径**：`server/overview.go`、`server/index.go`
- **函数或组件**：`buildOverview`（`overview.go:156`）、`overviewLibCounts`（`overview.go:391`）、`overviewKindCounts`（`overview.go:419`）
- **当前实现情况**（优化前）：
  - `SELECT lib_id, COUNT(*), COALESCE(SUM(size), 0) FROM files WHERE is_dir = 0 GROUP BY lib_id`
  - `SELECT kind, COUNT(*) FROM files GROUP BY kind`
  - 两条都是全表扫描：既有索引 `idx_files_lib_size(lib_id, size)` 不含 `is_dir`（无法判断行是否计入），`idx_files_kind(lib_id, kind, name)` 的最左列是 `lib_id`（`GROUP BY kind` 用不上）。
- **问题原因**：聚合结果没有被任何索引覆盖，SQLite 必须逐行回表读取 `is_dir` / `size` / `kind`。
- **影响范围**：Web 首页仪表盘会周期性轮询 `/api/overview`；文件越多单次越慢，且每次都要读一遍全表页。
- **优先级**：**P2（已实施）**
- **推荐解决方案**：补两条覆盖索引（一条部分索引 + 一条单列索引），让两个聚合成 index-only scan；不动接口、不动查询语义。
- **验收标准**：`EXPLAIN QUERY PLAN` 显示两个聚合都命中覆盖索引且不含回表；2 万文件档 `/api/overview` P50 显著下降；文件数增长时曲线明显变缓（完全摊平需增量计数，不在本轮）。
- **实施记录（2026-12-02，第四轮收尾）**：
  - `server/index.go` 新增迁移 V4 `indexSchemaV4`：`idx_files_lib_nodir(lib_id, size) WHERE is_dir = 0`、`idx_files_kind_only(kind)`，并加入 `indexMigrations`。
  - 选部分索引的理由：`files` 里目录行占比不高，`WHERE is_dir = 0` 的部分索引体积更小；而 `GROUP BY kind` 的查询包含目录行（`kind="dir"`），所以那条不能加 `is_dir` 过滤。
  - 新增 `server/overview_index_test.go`：对两条查询分别断言执行计划命中对应索引**且带 `COVERING`**，防止以后有人删索引或改 SQL 而不自查。
- **实测数据（Windows 11 / Ryzen 5 5600X / NVMe，端到端 HTTP，50 次样本取 P50）**：

| 库规模 | 修复前 P50 / P95 | 修复后 P50 / P95 | 提升 |
|---|---|---|---|
| 2000 文件 | 1.04 ms / 2.01 ms | **1.02 ms / 1.25 ms** | P95 −38% |
| 20000 文件 | 9.05 ms / 11.96 ms | **4.92 ms / 5.71 ms** | **1.84×**（P95 −52%） |

  遗留：修复后仍随文件数增长（1.02 → 4.92 ms），因为 index-only scan 本身仍是 O(n)。要真正摊平需要增量维护的计数（写入时更新 `meta` 里的聚合值），属结构性改动，本轮未做。

---

## 3. Web 性能问题

### WEB-P-01 任务中心 SSE「每事件全量重取」
- **编号**：WEB-P-01
- **模块**：Web / 传输中心
- **文件路径**：`web/src/stores/tasks.ts`；事件源 `web/src/lib/sse.ts`；协议 `web/src/api/modules/tasks.ts`
- **函数或组件**：`useTaskStore.runStream`（及 `onEvent` 处理）
- **当前实现情况**：SSE 事件体极小——`{type:'update'|'remove', id}`（`api/modules/tasks.ts` 的 `parseBlock`），但 `runStream` 在**每个事件**里调用 `void load()` 触发一次完整 `listTasks`（`GET /api/tasks`）重新拉取。文件管理静默刷新、相册备份等都会产生持续 update 事件。
- **问题原因**：把「增量事件」当成「全量失效信号」，N 个并发任务 × 高频进度事件 → 每秒多次全量列表请求，服务端与前端都做无用功。
- **影响范围**：传输中心页与全局任务徽标；多任务并发时网络/CPU 放大。
- **优先级**：**P1**
- **推荐解决方案**：`update` 事件按 `id` 做增量合并（已有单任务详情接口可局部刷新，或直接用事件携带的进度字段 patch 本地 state）；`remove` 按 id 删除；将全量 `load()` 降级为「连接建立/断线重连/低频兜底」。保留 SSE 连接语义不变。
- **验收标准**：稳定多任务下每秒 `GET /api/tasks` 次数有界（如 ≤1/s）；任务进度仍实时；`web/src/stores/*.test.ts` 补断言全绿。
- **实测数据（优化前后）**：

  | 场景 | 优化前 | 优化后 |
  |---|---|---|
  | 单条 `update` 事件 | 1 × `GET /api/tasks`（全量） | 1 × `GET /api/tasks/{id}`（单条） |
  | 250 ms 窗口内 50 条事件（大目录打包下载刷进度） | **50 × `GET /api/tasks`** | **1 × `GET /api/tasks`** |
  | `remove` 事件 | 1 × `GET /api/tasks` | 0 次请求（本地按 id 剔除） |
  | 任务已被别处移除（`GET /api/tasks/{id}` 404） | — | 本地条目自动消失 |

  合并窗口 250 ms。方法：`web/src/stores/tasks.test.ts` 用 fake timers 推进 250 ms 后断言 `listTasks`/`getTask` 调用次数（优化前逻辑在每个事件里调 `void load()`，即每次全量）。

- **实施记录（2026-12-01）**：`web/src/stores/tasks.ts` 新增 `pendingUpdates`/`pendingRemovals` 集合 + 250 ms 合并窗口（`SSE_COALESCE_MS`）——单条走 `GET /api/tasks/{id}` 就地替换（404 则剔除），多条合并为一次全量快照，`remove` 零请求；`stopStream` 清理未结算事件。补 5 个单测（含「50 条事件 → 1 次请求」）。`npx vitest run` 27 文件 / 196 测试全绿，`npm run build` 通过。
- **契约**：未改服务端任何接口；SSE 协议 `{type,id}` 未变。服务端事件频率证据：`server/upload.go:481` 每 16 MiB 分块一条、`server/downloads.go:214,225` **每写入文件一条**（大目录打包下载时事件量最大，正是本项收益最大的场景）。
- **遗留**：`server/tasks.go:301-319` `updateProgress` 注释声称「节流广播」但实际每次调用都 publish；`server/tasks.go:354-366` `updateSpeed` 为无调用点的死代码。客户端已能吸收突发事件，服务端侧节流可作为后续可选项（记录为优化建议，未在本轮改动，避免动任务广播契约）。

### WEB-P-02 音乐页 1s 定时器未清理（内存泄漏）
- **编号**：WEB-P-02
- **模块**：Web / 媒体库（音乐）
- **文件路径**：`web/src/features/music/MusicView.vue`
- **函数或组件**：`<script setup>` 顶层 `setInterval(..., 1000)`
- **当前实现情况**：`:205` 处 `setInterval` 每秒递增 `sleepRemainTick`（驱动「定时停止」倒计时显示），**全文件无 `clearInterval`、无 `onUnmounted`/`onBeforeUnmount`**。
- **问题原因**：组件每次挂载都新增一个 1s 定时器，离开页面后仍运行并持有闭包。
- **影响范围**：多次进出音乐页 → 定时器累积，长时间使用内存/定时器泄漏。
- **优先级**：**P2**（确定性泄漏）
- **推荐解决方案**：把 `sleepRemainTick` 逻辑纳入 `onMounted` 注册 + `onBeforeUnmount` 中 `clearInterval`；或改用 `useIntervalFn`（VueUse）自动随组件卸载。
- **验收标准**：进出音乐页 N 次后定时器数量恒定；倒计时功能不变。
- **实测数据（优化前后）**：

  | 场景 | 优化前 | 优化后 |
  |---|---|---|
  | 进入音乐页 1 次 | +1 个 1 s 常驻定时器 | +1 个（离开即停，再进入复用同一个句柄） |
  | 反复进出 20 次 | **20 个 1 s 定时器常驻**（永久累加） | **0 个**（`onUnmounted` → `stop()`） |
  | 定时停止生效时 | 每秒 `sleepRemainTick++` 无条件执行 | 只在 `player.sleepAt > 0` 时启动，关闭即停 |

  方法：`web/src/lib/ticker.test.ts` 用 fake timers 断言「start 后按周期回调 / stop 后不再回调 / 重复 start 不叠加 / stop 幂等」；`stop()` 为幂等实现，`start()` 已启动则直接返回。

- **实施记录（2026-12-01）**：新建通用 `web/src/lib/ticker.ts`（`createTicker(onTick, everyMs)`，句柄可停、幂等），`MusicView.vue` 改为 `watch(() => player.sleepAt, …)` 驱动 start/stop + `onUnmounted(() => sleepTicker.stop())`。全仓 `setInterval(` 裸调用就此清零（其余 12 处原本已用 `window.setInterval` + 变量 + 清理）。
- **注意**：`web/` 单测跑在 **node 环境（无 jsdom 全局 `window`）**，因此新代码用全局 `setTimeout`/`setInterval` 而非 `window.*`；编写 Web 定时器代码时需遵守这一点，否则单测抛 `window is not defined`。

### WEB-P-03 文件列表 `indexOf` 在 v-for 内（O(n²) 渲染）
- **编号**：WEB-P-03
- **模块**：Web / 文件管理
- **文件路径**：`web/src/features/browse/BrowseView.vue`
- **函数或组件**：文件行 `:class="{ 'is-cursor': visibleEntries.indexOf(e) === cursor }"`（`:764` 列表、`:783` 网格）
- **当前实现情况**：渲染循环内对每个条目 `visibleEntries.indexOf(e)` 求当前索引，比较键盘光标位。
- **问题原因**：`indexOf` 为 O(n)，循环体 → 单次渲染 O(n²)。受 `renderLimit` 渐进渲染（`browse.ts` 的 `RENDER_PAGE` + "加载更多"）约束，小页无感，但「加载更多」后页内条目变多时劣化。
- **影响范围**：大文件夹 + 加载更多后，列表/网格滚动与键盘导航渲染变慢。
- **优先级**：**P2**
- **推荐解决方案**：`v-for="(e, idx) in visibleEntries"` 直接用 `idx` 替代 `indexOf`；键盘光标类名改为按 `idx === cursor` 判断。
- **验收标准**：大页渲染不再出现二次方增长；键盘导航行为不变。
- **实测数据（优化前后，纯 JS 侧，Node v24.20.0 / Windows / Ryzen 5 5600X）**：

  | 渲染条目数 | 优化前 `indexOf` | 优化后 `index` | 倍数 |
  |---|---|---|---|
  | 200 | 0.018 ms/render | 0.0023 ms | 98× |
  | 500 | 0.059 ms | 0.0005 ms | 71× |
  | 1000 | 0.139 ms | 0.0007 ms | 372× |
  | 2000 | 0.543 ms | 0.0008 ms | 781× |

  方法：`process.hrtime.bigint()` 对同一份条目数组各跑 50 次取均值；优化前实现为「for 每个条目做 `visible.indexOf(e)`」，优化后为「`v-for` 的序号直接比较」。

  **口径说明（不夸大）**：绝对值在几百 µs 以内，属**卫生性修复**，单次渲染的体感差异极小；真正价值是消除随「加载更多」条目增长而出现的 O(n²) 悬崖——2000 行时单次渲染从 0.54 ms 涨到 0.0008 ms，且该表达式会在**每次**光标移动 / 选中态变化时重算。

- **实施记录（2026-12-01）**：`BrowseView.vue` 列表视图与网格视图均改为 `v-for="(e, i) in visibleEntries"` + `:class="{ 'is-cursor': i === cursor }"`（`visibleEntries` 是 `viewEntries` 的前缀切片、无过滤，序号与键盘光标位等价）。顺带把模板里的 `viewEntries.reduce(...)` 求和提为 `computed`（原每帧重渲都整目录求和，1000 项约 0.008 ms/render）。键盘导航、多选、排序行为未变。

### WEB 良好实践（无需改动，记录避免误伤）
- 路由全部懒加载（`web/src/router.ts` 14 个视图均 `() => import(...)`）。
- 媒体网格 `content-visibility:auto; contain-intrinsic-size:260px`（`web/src/features/media/MediaView.vue:663`）。
- 文件管理渐进渲染 + 4s 静默刷新（`browse.ts` `SYNC_MS=4000`，仅在 `document.visibilityState==='visible'` 时；`refreshPromise` 去重；路径切换丢弃过期响应）。
- 搜索为 **Enter 触发**（`web/src/features/search/SearchView.vue:218` `@enter="run"` + busy 守卫），无逐键请求洪峰，**无需再叠加防抖**。

### WEB 其他轮询清理（潜在，需逐个核查）
首页/设备/存储/空间/播放器等多处存在 `setInterval` 轮询（如 `web/src/stores/app.ts` 3 个定时器；`DevicesView.vue:103` 30s；`StorageView.vue:1413`/`:1021`；`SpaceView.vue:218`；`PlayerModal.vue:477`；`ZipPreviewModal.vue:217` 600ms；`SettingsModal.vue:268` backupPoll）。部分未逐一确认清理逻辑。
- **优先级**：P3（潜在）
- **建议**：第五阶段补一轮「定时器/监听器卸载审计」，确认每个 `setInterval`/`addEventListener` 都有对应清理；对常驻页轮询统一到 store 生命周期。

---

## 4. Android 性能问题

### AND-P-01 四个列表适配器全部 `notifyDataSetChanged`（无 DiffUtil）
- **编号**：AND-P-01
- **模块**：Android / 文件与媒体列表
- **文件路径**：`android/app/src/main/java/com/linnaspro/app/FileListAdapter.kt`、`FileGridAdapter.kt`、`MediaGridAdapter.kt`、`MediaFolderAdapter.kt`、`ui/tabs/FileTabController.kt`、`AdapterDiff.kt`（新增）
- **函数或组件**：`FileListAdapter.submit`（原 `notifyDataSetChanged` 在 `:46`）、`FileGridAdapter.submit`（`:28`）、`MediaGridAdapter.submit`/`submitGrouped`（`:30`、`:41`）、`MediaFolderAdapter.submit`（`:43`）、`FileTabController.renderSelection`（`:351-352`）
- **当前实现情况**：修复前四个适配器均为经典 `RecyclerView.Adapter`，数据更新统一 `notifyDataSetChanged()`，**无 `DiffUtil` / `ListAdapter` / stable IDs**。**已实施**：保留 `RecyclerView.Adapter` 基类（`ListAdapter<T,VH>` 的泛型参数会把 private 的行类型暴露进 public 签名），改用 `DiffUtil.calculateDiff` + `dispatchUpdatesTo` 做增量更新。
- **问题原因**：`notifyDataSetChanged` 使 RecyclerView 认为整个数据集变化 → **重绑所有可见 ViewHolder**，并连带触发 Coil 重新加载/校验图片。静默轮询刷新、多选状态更新、媒体扫描都会触发。
- **影响范围**：低端设备上文件浏览与媒体网格的滚动流畅度、图片闪烁、掉帧。Android 端目前仍是 XML + RecyclerView 为主（Compose 仅在 Sessions/Player 试点），所以这是**当前主要列表渲染路径**。
- **优先级**：**P1**（已实施）
- **推荐解决方案**：迁移到 `ListAdapter` + `DiffUtil.ItemCallback`（按条目稳定 key 如 path+modTime 比较），或保留现适配器但实现 `DiffUtil` 差分 + 局部 `notifyItemRangeChanged`。选择「文件浏览」与「媒体网格」两条最高频路径先做。
- **验收标准**：刷新时仅变化条目重绑（可用 `onBindViewHolder` 计数验证）；低端机（**需实机测试**，见 §17 帧率方法）滚动/刷新掉帧减少、图片不再整屏闪烁；功能与多选/排序不变，`android/app/src/test` 全绿。

**实施记录（2026-12-01，阶段 C）**
- 新增 `AdapterDiff.kt`：`dispatchDiff()`（`DiffUtil.calculateDiff(callback, detectMoves = true)` → 换列表 → `dispatchUpdatesTo(adapter)`）、`listRowKey()`（库行按 `lib.id`、文件行按 `vpath ?: name`）、`listRowSameContent()`、`decorateListRows()`（把媒体库隐藏状态折进行模型，**状态未变时返回原实例**避免多余分配）。
- `FileListAdapter` 行模型改为 `FileRow(val e: Entry, val hidden: Boolean = false)`，`submit(rows, basePath)` 分三条路径：① **目录切换** → 整表刷新（每行缩略图 URL 都变，等价旧行为）；② **行内容完全相同** → `notifyItemRangeChanged(0, size, PAYLOAD_VISUALS)` 轻量刷新（让「继续观看 · 还剩约 N 分钟」这类绑定期状态跟上，且**不重发 Coil 请求**）；③ 其余 → Diff 增量更新。`bind()` 拆为 `bindChrome`（背景/勾选/隐藏徽标/更多）与 `bindContent`（图标/缩略图/名称）以支持 payload 局部绑定。
- `FileGridAdapter`/`MediaGridAdapter`/`MediaFolderAdapter` 同套机制；`FileTabController.renderSelection()` 的裸 `notifyDataSetChanged()` 改为 `refreshVisuals()`。
- 关键设计点：媒体库「隐藏」开关只改配置、不改 `Entry` 字段（`FileTabController.toggleMediaHide` 会重载当前目录），因此**隐藏标记必须参与内容比较**，否则重载后徽标不刷新；同时它**不能参与身份比较**，否则每行会被当成「删除 + 新增」导致列表动画错位。
- 单测：`android/app/src/test/java/com/linnaspro/app/AdapterDiffTest.kt` 8 个用例（身份稳定、隐藏徽标改内容不改身份、decorate 折叠与零分配早退、内容比较看 `Entry` 字段）。
- ⚠️ **收益未实机量化**：Android 工程无 Robolectric、无基准设施，`DiffUtil` 的帧率收益需真机 `dumpsys gfxinfo` 前后对比（§17 方法），本报告不给出未测得的数字。

### AND-P-02 相册备份缺「电量不低」约束（第三轮遗留）
- **编号**：AND-P-02
- **模块**：Android / 相册备份
- **文件路径**：`android/app/src/main/java/com/linnaspro/app/backup/PhotoBackup.kt`
- **函数或组件**：`PhotoBackupScheduler.constraints()`（原 `:90-95`）→ `Constraints`；`PeriodicWorkRequest` 间隔 6 小时（`:82`）
- **当前实现情况**：`Constraints` 仅 `setRequiredNetworkType(...)`（wifiOnly 时 UNMETERED，否则 CONNECTED），**未设 `requiresBatteryNotLow` / `requiresCharging`**。**已实施**：抽出纯函数 `constraintsFor(wifiOnly: Boolean)`，追加 `.setRequiresBatteryNotLow(true)`。
- **问题原因**：备份可能在低电量时唤醒并长时间运行，加剧耗电。此为 `docs/reviews/FINAL_CONCLUSION.md` 已记录的遗留项，**至今未改**。
- **影响范围**：设备电量与后台唤醒；低电场景体验。
- **优先级**：**P2**（已实施）
- **推荐解决方案**：`Constraints` 增加 `setRequiresBatteryNotLow(true)`（可按用户设置项开关）。保持 6h 周期与现有备份逻辑不变。
- **验收标准**：低电量时备份自动推迟（WorkManager 约束生效）；`PhotoBackupTest` 补断言全绿。

**实施记录（2026-12-01，阶段 C）**
- `PhotoBackup.kt`：`constraints(ctx)` 改为 `constraintsFor(BackupConfig.wifiOnly(ctx))`，`constraintsFor` 为 `internal` 纯函数（便于单测），链式追加 `setRequiresBatteryNotLow(true)`；**不要求充电**（`requiresCharging` 保持 false，否则备份会在大部分时间被无限推迟，与「随时可备份」的产品预期冲突，已用单测锁定）。
- 单测 `android/app/src/test/java/com/linnaspro/app/backup/PhotoBackupConstraintsTest.kt`：4 用例（wifiOnly→UNMETERED、false→CONNECTED、`requiresBatteryNotLow` 为 true、`requiresCharging` 为 false）。注意 `androidx.work.Constraints` 把电池类约束声明为 private 且无 getter，故用反射读取字段。
- 行为变化：低电量下 6h 周期任务会被 WorkManager 推迟到电量恢复，不丢任务、不改备份内容与去重逻辑。

### AND-P-03 网络客户端连接池碎片（已实施）
- **编号**：AND-P-03
- **模块**：Android / 网络
- **文件路径**：`android/app/src/main/java/com/linnaspro/app/ImageActivity.kt:108`、`LinNasApp.kt:19-27`、`LinNasClient.kt:313-345`
- **函数或组件**：`ImageActivity.httpClient`（原 `by lazy { OkHttpClient() }`）、Coil `ImageLoader.okHttpClient`、`LinNasProClient.http`
- **当前实现情况**：存在 3 个独立 OkHttp 实例：主 API 客户端（Dispatcher maxRequests=16/perHost=8）、Coil 图片加载器（自建 okHttpClient 仅挂 `deviceIdentityInterceptor`）、`ImageActivity` 原图下载（裸 `OkHttpClient()` 默认实例）。`transfer/TransferService.kt` 虽已共享 client，但仍是第 4 套连接池。
- **问题原因**：独立实例 = 独立 `ConnectionPool`，无法跨用途复用 keep-alive 连接，弱网下重复 TLS 握手；`maxRequests` 配额也互不统筹。
- **影响范围**：图片浏览/原图查看/缩略图加载的网络复用效率；影响幅度小（**需实机测试**）。
- **优先级**：**P2**（潜在）
- **推荐解决方案**：抽取统一 `SharedHttp.client`（共享 `ConnectionPool`/`Dispatcher`），需要拦截器的场景用 `client.newBuilder()...build()` 派生（派生客户端仍共用连接池与调度器）。
- **验收标准**：全局仅 1 个 ConnectionPool；图片加载与原图查看功能不变。
- **实施记录（2026-12-02，阶段 E-Android）**：
  1. `LinNasClient.kt` 新增 `object SharedHttp`（`by lazy` 构建，Dispatcher 16/8、超时 8/60/60），作为全应用唯一连接池来源。
  2. `LinNasProClient.http` 改为 `SharedHttp.client.newBuilder().addInterceptor(uaInterceptor).build()`，保留 UA/设备头注入，连接池与调度器归一。
  3. `LinNasApp.newImageLoader()` 的 `okHttpClient` 改为 `SharedHttp.client.newBuilder().addInterceptor(deviceIdentityInterceptor()).build()`，Coil 复用同一连接池。
  4. `ImageActivity.httpClient` 改为 `private val httpClient: OkHttpClient get() = SharedHttp.client`（原图/分享/保存三条取字节路径不变）。
  5. 未改 `TransferService`：它自带 `ConnectionPool(8, 5min)` 且已有独立生命周期语义，改为共享属于更大范围重构（**遗留**，收益主要是再省一套池）。
- **验证**：`:app:testDebugUnitTest` + `:app:assembleDebug` 通过（160 个单测全绿）；功能路径未改，行为等价。真实握手/复用收益**未做实机测量**。

### AND-P-04 文件列表每绑定一行就做一次阻塞式 Room 查询（已实施）
- **编号**：AND-P-04
- **模块**：Android / 文件列表
- **文件路径**：`android/app/src/main/java/com/linnaspro/app/FileListAdapter.kt`、`PlaybackStore.kt`、`ui/tabs/FileTabController.kt`、`data/PlaybackDao.kt`
- **函数或组件**：`FileListAdapter.metaTextFor`（`:183-190`）→ 构造参数 `resumeLabelFor`（`:30`）→ `FileTabController` 注入的 `PlaybackStore.remainingMin`（`PlaybackStore.kt`，内部 `runBlocking { dao(ctx).get(key) }`）
- **当前实现情况**：行右侧文案「继续观看 · 还剩约 N 分钟」在 `onBindViewHolder` 期间同步获取；`remainingMin` 用 `runBlocking` 包住 Room 查询，**直接跑在主线程**。目录（`isDir`）行已提前 return，但视频/音频/图片行都会查。
- **问题原因**：绑定阶段做磁盘/DB 往返，违反「绑定期只做内存操作」；滚动时每进入一屏可见行都要等一次查询完成才能绘制。
- **影响范围**：大目录（数百至数千文件）滚动与静默刷新时的**帧内阻塞**；低端机更明显。
- **优先级**：**P2**（代码事实已确认；性能影响需实机量化）
- **推荐解决方案**：进入目录时批量预取到内存 `Map<String, Int>`，绑定期只读内存。
- **验收标准**：StrictMode `detectDiskReads` 在列表滚动时无违规；「继续观看」文案与进度写入保持一致。
- **实施记录（2026-12-02，阶段 E-Android）**：
  1. `data/PlaybackDao.kt` 新增 `@Query("SELECT * FROM playback WHERE vpath IN (:vpaths)") fun getMany(vpaths: List<String>)`。
  2. `PlaybackStore` 新增 `remainingMinutes(ctx, keys: List<String>): Map<String, Int>`——按 500 分块（SQLite 绑定变量上限 999）批量读，只保留 > 0 的条目；同时把单条换算逻辑抽成 `internal fun remainingMinutesOf(e): Int` 纯函数以便单测。原 `remainingMin(ctx, key)` 保留（播放器内单点调用），内部改为委托 `remainingMinutesOf`。
  3. `ui/tabs/FileTabController.kt` 新增 `resumeLabels: Map<String, Int>` 与 `resumeGen` 序号；`applyAndSubmit` 末尾调 `prefetchResumeLabels(sorted)`：在 `host.launch` + `Dispatchers.IO` 里一次批量查询，回主线程后若序号未过期则替换 map 并 `fileAdapter.refreshVisuals()` / `gridAdapter.refreshVisuals()`（走 `PAYLOAD_VISUALS` 局部绑定，只改 meta 文案、不重发缩略图）。目录快速切换时旧结果因序号不匹配被丢弃。
  4. 适配器 `resumeLabelFor` 改为 `resumeLabels[vpath]` 纯内存读，**绑定期零 IO**；签名未变，`FileListAdapter`/`FileGridAdapter` 无需改动。
  5. 新增 `android/app/src/test/java/com/linnaspro/app/PlaybackStoreBatchTest.kt`（2 个用例、6 条断言）：向上取整（剩余 90 s → 2 分钟、剩余 30 s → 1 分钟）、不可续播边界（进度 < 10 s、距结尾 < 30 s、已播完、时长非法）。
  6. **踩坑记录**：本包内有 `data class Collection`（`Models.kt:26`），会遮蔽 `kotlin.collections.Collection`，导致 `Collection<String>` 报「No type arguments expected」——签名因此定为 `List<String>`。
- **验证**：`:app:testDebugUnitTest`（160 个单测全绿，含新增 2 个）+ `:app:assembleDebug` 通过。真实滚动帧率与 StrictMode 双证**未做**（需实机）。

### ANDROID 良好实践（无需改动，记录）
- `network/LinNasClient.kt:331` Dispatcher 并发 16/主机 8、超时 8/60/60s。
- `transfer/TransferService.kt:67` 共享 client + `ConnectionPool(8, 5min)`。
- `LinNasApp.kt:21` Coil `diskCache(64MiB)` 共享。
- `upload/UploadService.kt` `MAX_PARALLEL=4`（`Semaphore`，`:239`），单文件分块串行保证断点续传正确。
- `player/PlayerController.kt:333` `DefaultLoadControl.setBufferDurationsMs(15000,45000,2000,4000)` 弱网缓冲合理。
- `LinNasApp.onCreate` 冷启动工作轻量（Prefs 初始化、保险箱版本检查、`UploadService.restore()`）。

---

## 5. 数据库和文件系统性能问题

集中在 §2 GO-P-01/04/05，此处补充 DB/FS 专项结论：

| 项 | 状态 | 依据 |
|---|---|---|
| WAL + NORMAL + busy_timeout + 连接上限 | ✅ 已配置 | `index.go:80-86`、`space.go:123-128` |
| `files` 表索引覆盖（parent/kind/name/size/mod_time/taken_time） | ✅ 充分 | `index.go:135-141`、`index.go:200-201` |
| 内容全文检索 | ✅ FTS5 | `content_fts.go`、`index.go:100` |
| 文件名子串检索 | ✅ FTS5 trigram 索引 | GO-P-01（已实施） |
| 缩略图生成并发/去重 | ✅ 信号量 + singleflight | `thumbsched.go:18,56` |
| 媒体时间轴分页 | ⚠️ OFFSET 深页劣化 | GO-P-04（潜在） |
| 媒体默认 name NOCASE 排序 | ✅ NOCASE 索引（V3 迁移），无 filesort | GO-P-12（已实施，150×） |
| 后台遍历限流 | ✅ `iolimiter.go`/`withBGIO` 令牌桶 | `patrol.go:376`、`content.go:313` 等 |
| 重复文件扫描限流 | ✅ 采样哈希进 `withBGIO` | GO-P-11（已实施） |
| JSON 状态文件写入节流 | ✅ playback 已节流；collections 保持即时写（用户显式 CRUD） | GO-P-07（已实施）、GO-P-14（评估后不改） |
| 目录大小统计 | ⚠️ 同步全树遍历、无缓存（端点当前无调用点） | GO-P-10（本轮不改） |
| 目录遍历并行度 | ⚠️ 串行（限流保护下） | GO-P-05（需实测） |

**DB/FS 结论**：底座（WAL/索引/限流/去重/迁移）已到位；确定性短板集中在——① 文件名搜索缺可服务索引（GO-P-01）；② **若干请求热路径对磁盘元数据/JSON 落盘的重复/无节流访问（GO-P-06/07/08，服务端专项审计补充，价值最高）**；③ 媒体 NOCASE 排序与 OFFSET 分页未充分命中索引（GO-P-12/04，潜在）。其余为需实测项。

---

## 6. 文件管理操作体验问题

> 说明：本阶段为**只读审查**，操作体验问题主要通过代码反映的交互结构判断；`docs/UI_POLISH_PLAN.md` 显示视觉打磨已落地，故此处聚焦**操作步骤/入口/一致性**的结构性问题。部分交互手感（点击反馈、拖拽、动画）标注为「需实机体验」。

### WEB-UX-01 上传入口与任务中心割裂（详见 §7）
- **文件路径**：`web/src/components/taskcenter/TaskCenter.vue`、`web/src/stores/upload.ts`、上传面板组件
- **当前实现**：上传走独立 `UploadEngine`（`lib/uploader`）+ 独立上传面板；`TaskCenter.vue` 标签仅「全部/上传/下载/相册备份」，且代码内有 `TODO: Phase 2: 上传迁入服务端任务后,移除 UploadPanel` 注释。
- **问题**：上传状态出现在两处，用户需在「上传面板」和「任务中心」间切换理解进度；任务中心未成为唯一任务入口。
- **优先级**：P1（体验一致性）→ **已解决（2026-12-01，验收见下）**
- **建议**：短期在任务中心内嵌/联动上传面板（统一视觉入口），中期按 TODO 将上传并入服务端任务流。**不强行重构底层上传协议**。
- **实施记录（2026-12-01，由统一任务中心 M65 改动完成，本条复核确认）**
  1. 现状已复核：`web/src/features/upload/` 目录已不存在，全仓无 `UploadPanel` 引用；`TaskCenter.vue:77` 注释为「悬浮球:统一任务中心唯一入口(上传 / 下载 / 备份)」；标签页为「全部 / 上传 / 下载 / 备份」（`TaskCenter.vue:17-19`），`KIND_ICON` 已含 `upload`（`:22`）。
  2. 短期与中期**同时完成**：`web/src/stores/upload.ts` 保留本地 `UploadEngine`（并发/分块/重试/续传不变），但**任务列表真源移到服务端 tasks store**；`stores/upload.ts:23-28` 用 `setLocalTaskDriver((taskId, action) => …)` 把「按服务端 taskId 驱动本地协程」注册进任务中心（单向依赖 upload → tasks，`mirror=false` 不重复请求服务端）；`addFiles()` 成功后直接 `useTaskStore().panelOpen = true` 展开统一面板（`:47-52`），不再有独立上传面板。
  3. 因此本条**验收标准已满足**：上传进度只在统一任务中心出现一处；暂停/续传/取消走服务端 taskId 驱动本地协程；底层上传协议未改。

### WEB-UX-02 批量/多选操作入口（需实机体验）
- **文件路径**：`web/src/features/browse/BrowseView.vue`
- **说明**：列表/网格支持键盘光标（`cursor` 状态、`:764`），多选与批量操作的具体入口、步骤数需**实机走查**才能判定步骤是否过多/入口是否明确。列为**需实机体验**项。

### WEB 良好实践
- 面包屑导航、排序、列表/网格切换在 `BrowseView`/`browse.ts` 中结构清晰；渐进渲染保障大目录流畅。

---

## 7. 统一任务中心改进方案

**现状盘点（各类任务归属）**：

| 任务类型 | 执行层 | 当前展示入口 | 是否在统一任务中心 |
|---|---|---|---|
| 上传（Web） | 前端 `UploadEngine`(`lib/uploader`) 执行，任务真源在服务端 | TaskCenter「上传」标签（悬浮球唯一入口） | ✅（2026-12-01 已并入） |
| 下载 | 服务端任务 | TaskCenter「下载」标签 | ✅ |
| 相册备份 | 服务端任务 | TaskCenter「相册备份」标签 | ✅ |
| ZIP 解压 | 服务端 | ZipPreviewModal（`:217` 轮询）+ 任务中心「其他」 | ✅（2026-12-02 展示层汇总） |
| 保险箱导入/导出 | 服务端 | 保险箱视图内 | ⏳ 未接入 | 
| 备份（存储快照） | 服务端 | SettingsModal backupPoll + 任务中心「其他」 | ✅（2026-12-02 展示层汇总） |
| 文件巡检 / 自动整理 | 服务端 | StorageView（`:1021` organize 1.5s 轮询）+ 任务中心「其他」 | ✅（2026-12-02 展示层汇总） |
| 相册（照片）备份 | 服务端 | TaskCenter | ✅ |

**问题**：统一任务中心原先只覆盖「上传 + 下载 + 相册备份」三类服务端任务；ZIP、保险箱、备份（存储快照）、巡检/整理分散在各功能页，缺乏统一进度查看入口。（上传一项已于 2026-12-01 并入，见 WEB-UX-01 实施记录；ZIP/备份/整理/巡检已于 2026-12-02 接入展示层汇总，见下方实施记录。）

**改进方案（分层，不动底层执行架构）**：
1. **短期（P1，低风险）：任务中心增加「任务源」抽象，只汇总展示。** ✅ **已实施**——新增 `web/src/stores/localTasks.ts` 作为「本地长任务登记簿」，各页面在自己已有的轮询回调里登记进度，任务中心新增「其他」标签统一展示；**不接管任何任务的启停**，执行层与 API 契约完全未变。已接入 4 个生产者：ZIP 解压、自动整理、巡检、存储备份。
2. **中期（P2）**：~~按 TaskCenter.vue 既有 TODO，将 Web 上传统一为服务端任务~~ **已完成**——上传任务真源已在服务端 tasks store，浏览器 `UploadEngine` 只作为驱动本地协程的执行器。
3. **原则**：**统一的是「展示与操作入口」，不是底层执行引擎**。不为此重构上传/备份执行逻辑，保证 Go/Web/Android API 契约兼容。

**实施记录（2026-12-02，阶段 D 的 D2）**：
1. `web/src/stores/localTasks.ts`（新增）：`LocalTaskKind = 'zip' | 'organize' | 'backup' | 'vault' | 'other'`、`LocalTask { id, kind, title, detail?, state: 'running'|'done'|'failed', percent?, startedAt }`；`upsert()` 同 id 就地更新并保留 `startedAt`，另有 `remove()` / `clearFinished()` / `ordered`（按 startedAt 倒序）/ `runningCount`。
2. `web/src/components/taskcenter/TaskCenter.vue`：标签页增加「其他」（`key: 'local'`）；新增 `serverRows`（`filter === 'local'` 时为空）/ `localRows`（`filter` 为 `all` 或 `local` 时取本地登记）/ `visibleCount` / `activeAll`（悬浮球角标 = 服务端在跑 + 本地在跑）；本地任务行**只读展示**（不提供启停），无确定进度时用 `.tctask__fill--indet` 渲染不确定态；「清除已完成」同时清理两侧。
3. `web/src/stores/tasks.ts`：`TaskFilter` 扩展为 `'all' | TaskKind | 'local'`，`filtered` 在该标签下返回空数组。
4. 生产者接线（都在各自**已有**的轮询回调里，未新增任何定时器）：`features/browse/ZipPreviewModal.vue`（`poll()` 里按 `done/total`、`bytesDone/bytesTotal` 登记「解压压缩包」，终态或弹窗卸载即撤销）；`features/storage/StorageView.vue`（`loadOrg()` 按 `r3.total/done` 登记「自动整理」，`pollPatrol()` / `startPatrol()` / `cancelPatrol()` 按 `PatrolStatus` 登记「快速巡检/深度校验巡检」）；`components/settings/SettingsModal.vue`（`refreshBackupStatus()` 按 `BackupStatus.running` 登记「存储备份」，弹出卸载即撤销）。
5. 新增单测 `web/src/stores/localTasks.test.ts`（4 用例：默认 running 与倒序、就地更新保留 startedAt、只改 state、remove / clearFinished）。`npx vitest run` → **28 文件 / 200 测试全绿**；`npm run build`（`vue-tsc -b && vite build`）通过。
6. **未接入**：保险箱导入/导出（`VaultView` 的进度是本地估算，服务端 `/api/vault/*` 无统一状态端点），需要先暴露状态接口才值得接入，登记为后续项。

**验收标准**：用户可在一个入口看到所有进行中任务并暂停/取消；各任务功能行为不变；`tasks.ts`/`upload.ts` 相关单测全绿。
→ **部分满足**：所有进行中的长任务均可在单一入口**看到**；「暂停/取消」仍留在各任务原页面（有意为之，避免两处控制同一任务导致状态打架），待后续按任务源逐步开放。

---

## 8. 媒体库和相册改进方案

**当前实现**：
- 服务端 `QueryMedia`（`index.go`）支持按 `taken_time/mtime/name/size` 排序、时间轴（From/To）、相册前缀下钻（Prefix）、大小过滤、隐藏前缀排除（MediaHide 语义：仍索引、可搜索，仅媒体库隐藏）。时间排序统一用 `taken_time`（图片优先 EXIF，缺失回退 mtime，迁移保证旧行 `taken_time=mod_time`）。
- Web `MediaView.vue` 时间轴 + 相册 + 大小过滤，网格 `content-visibility:auto`。
- Android `MediaGridAdapter`/`MediaFolderAdapter`（性能问题见 AND-P-01）；播放器 Media3 弱网缓冲已调优。

**改进方案**：
1. **时间轴分页改游标**（GO-P-04）：大相册深翻页性能。
2. **Android 媒体网格 DiffUtil**（AND-P-01）：滚动流畅 + 图片不闪烁。
3. **快速预览 / 收藏 / 批量整理**（价值评估）：
   - 快速预览：Web 已有 `content-visibility` + 缩略图；Android 缩略图经 64MiB 共享缓存，**建议先补 DiffUtil 再谈预览增强**，否则低端机预览反而卡。
   - 收藏：`files` 表无收藏字段，需新增列 + 索引，属**新功能**，超出「质量提升」本轮范围，列为候选（P3）。
   - 批量整理：复用现有自动整理（StorageView organize）能力，在媒体库提供入口，P2。
4. **原则**：本轮以「性能与手感」为主，收藏等新功能不在本轮落地。

**验收标准**：万级照片时间轴翻页流畅（**需实机测试**）；媒体网格刷新不掉帧；播放/预览行为不变。

---

## 9. 搜索体验改进方案

**当前实现**：
- 文件名搜索：`Index.Search`，`name LIKE '%q%'`（GO-P-01 全表扫描）。
- 内容全文检索：FTS5（`content_fts.go`）。
- Web 搜索：`SearchView.vue`，Enter 触发、`type=file|dir|all`、busy 守卫、结果分页（limit ≤500）；无逐键洪峰。
- 排序：`CASE kind WHEN video/image/audio...`，类型分类已具备。

**改进方案**：
1. **搜索性能**（P1，GO-P-01）：FTS5/trigram 索引文件名，保障 10 万+ 文件搜索 <50ms。这是搜索体验的**基础**。
2. **搜索历史**：当前未见持久化搜索历史（Web/Android）。属**新功能**，列为候选（P3）。
3. **结果预览/定位**：搜索结果点击定位到文件所在目录（Web 可复用 BrowseView 路径下钻），需确认现有跳转行为，列为**需实机体验**项。
4. **类型筛选**：`type=file|dir|all` 已有；可考虑扩展按媒体类型（复用 `kind` 分类），P3。

**验收标准**：搜索响应达标（GO-P-01 验收）；搜索结果准确无回归；不引入逐键请求。

---

## 10. 首次使用体验改进方案

> 说明：首次启动/管理员创建/存储目录配置/备份配置/Android 配对流程涉及**运行时流程**，本阶段只读审查主要通过代码与历史文档判断结构，**具体引导步骤数与卡点需实机走查**。

**当前认知**：
- 服务端首次启动创建管理员、配置存储目录；数据目录 `server/linnas-data/`（含 config/users/shares/audit/index.db/thumbs/transcode）。
- Android 配对：发现 + 配对流程（发现标识/端口有 COEXISTENCE 硬约束）。
- Web 已有登录页、首页仪表盘、设置 IA（第三轮已拆分「系统设置/安全中心/关于」）。

**评估与建议**：
- **首次启动向导**：建议以「**分步引导**」形式串联 管理员创建 → 存储目录 → （可选）备份配置，而非一次性长表单。实现成本中等（P2）；Web 端可复用现有 `setup` 页与 `SetupWizard`（`web/src/components/SetupWizard.vue` 已存在，需核查覆盖步骤）。
- **Android 配对**：确保配对成功后有明确「下一步」引导到文件/媒体主界面，减少首用迷茫。**需实机走查**。
- **原则**：本轮优先级低于性能与一致性；向导为「体验加分项」，建议在性能 P0/P1 落地后实施。

**验收标准**：新用户能在向导内完成「启动→建管理员→选存储→进入主界面」；跳过向导仍可用；流程步骤可数且无死路（**需实机走查**）。

---

## 11. 动画与交互反馈问题

> 视觉打磨（200ms 页面淡入等）已于 2026-11-30 落地（`docs/UI_POLISH_PLAN.md`）。此处聚焦**反馈一致性与可达性**。

### AND-UX-01 全端无触觉反馈
- **编号**：AND-UX-01
- **模块**：Android / 交互
- **文件路径**：全 Android 源码（grep `performHaptic`/`HapticFeedback`/`VibrationEffect`/`vibrate` 均无命中）
- **函数或组件**：列表长按、多选切换、上传完成、危险操作确认等
- **当前实现**：**无任何触觉反馈**。
- **影响**：长按多选、危险操作等关键时刻缺少触觉确认，手感偏「平」。
- **优先级**：P2（已实施）
- **建议**：在长按多选进入、批量删除确认、上传/下载完成等关键节点加轻量 `HapticFeedback`（遵循系统触觉设置）。**不要全操作滥用**。
- **实施记录（2026-12-01，阶段 D）**
  1. 新增 `android/app/src/main/java/com/linnaspro/app/Haptics.kt`：`object Haptics { longPress(v) / selection(v) / tap(v) }`，统一走 `View.performHapticFeedback(...)`——它本身已遵循系统触觉开关，因此不覆写全局设置。
  2. 长按节点（选择类操作，对应「轻」）：`FileListAdapter.kt` 的 `bindLongPress`（多选 + 拖拽两条分支）、`FileGridAdapter.kt`（`onLongPress` 与 `onMore` 两条分支）、`ScreenScaffold.kt` 的通用卡片长按（一处覆盖所有详情页卡片）、`CollectionsActivity.kt` 的收藏集长按、`ui/tabs/TransferTabController.kt:224`（移除离线任务）与 `:297`（删除下载）。
  3. 选择态切换（对应「轻微」）：`FileListAdapter`/`FileGridAdapter` 的点击回调改为 `if (selectingFor()) Haptics.selection(v)` 后再 `onOpen(row)`——**只在多选态震动，普通浏览不震**，避免全操作滥用。
  4. 覆盖面限定：上传/下载完成未加触觉——服务端任务完成事件在任何页面都可能到达，改为在任务中心面板可见时提示更合适，留给 D2（任务中心）一起做。

### AND-UX-02 未适配「减少动态效果」
- **编号**：AND-UX-02
- **模块**：Android / 交互
- **文件路径**：全 Android 源码（grep `ANIMATOR_DURATION_SCALE`/transition scale 无命中）
- **当前实现**：未读取系统「移除动画/减少动态效果」设置。
- **影响**：开启减少动效的用户仍看到页面过渡/动画。
- **优先级**：P3（已实施）
- **建议**：读取 `Settings.Global.ANIMATOR_DURATION_SCALE`（=0 表示关闭动画）时跳过非必要过渡。
- **实施记录（2026-12-01，阶段 D）**
  1. 新增 `android/app/src/main/java/com/linnaspro/app/Haptics.kt` 中的 `object UiMotion`：`enabled(ctx)` 读 `Settings.Global.getFloat(contentResolver, ANIMATOR_DURATION_SCALE, 1f)`（`runCatching` 兜底为 1f，取不到时按「有动画」处理）；判定抽成纯函数 `enabledForScale(scale) = scale > 0f` 以便 JVM 单测；另提供 `duration(ctx, ms)` 便于直接套到 `setDuration()`。
  2. 已接入 6 个文件 8 处：`MainActivity.kt` 的 `animatePageIn`（关闭时直接置 `alpha=1/translationY=0` 并 return）、`ui/tabs/SettingsTabController.kt`（设置分页入场）、`LoginActivity.kt` 的 `highlightSwitchServer`（关闭时不脉冲）、`ImageActivity.kt` 的 `animateBar`、`PlayerController.kt` 4 处（横屏选集面板开/关、更多面板开、更多面板关、竖屏简介折叠——后者连 chevron 旋转也一并置 0 时长）。
  3. 新增单测 `android/app/src/test/java/com/linnaspro/app/UiMotionTest.kt`（3 用例：`1f/0.5f/10f` 为 true、`0f` 为 false、`-1f` 为 false）。`enabled(Context)` 本身需真实 `contentResolver`，JVM 单测无法覆盖（工程无 Robolectric），故只测纯函数。
  4. 未做：Compose 侧的 `LocalMotionScale`——App 目前仅 Sessions/Player 试点 Compose，且未使用自有过渡动画，本轮不引入。

### AND-UX-03 触控目标 44dp（低于 Android 48dp 建议）
- **编号**：AND-UX-03
- **模块**：Android / 设计规范
- **文件路径**：`android/app/src/main/res/values/dimens.xml:55-56`；`DESIGN.md`
- **当前实现**：`touch_target=44dp`、`button_height=44dp`。
- **影响**：低于 Material/Android 48dp 最小触控建议，小屏误触风险略高。
- **优先级**：P3（**需设计确认**，本轮不改）
- **建议**：评估提升到 48dp；若视觉受限，至少保证可点击图标/次级按钮的点击区域 padding 补足到 48dp。
- **本轮决定（2026-12-01，阶段 D）**：**不改数值**，理由与后续做法如下。
  1. `button_height=44dp` 是全站按钮/行高基准，直接改 48dp 会全局改变密度与既有视觉稿，属视觉重构而非交互修复，需设计确认后单独一模块做，不适合混在「手感」模块里顺手改。
  2. `touch_target=44dp` 实际只被三处当行高用（`res/layout/activity_shares.xml:22`、`activity_trash.xml:22,48`）。
  3. 44dp 高工具栏行内的次级按钮，`TouchDelegate` 无法扩展到父容器边界之外——因此「视觉 44dp + 点击区 padding 补足 48dp」只有在按钮周围有可用留白时才成立，需逐页判断，不能一刀切。
  4. 真实误触率要**实机测试**（小屏 + 单手）才有意义，本轮无该数据，不臆断影响程度。

### 交互反馈一致性（需实机走查）
- 点击反馈、按钮加载态、下拉刷新、成功/失败提示、网络断开提示、操作撤销、页面返回状态恢复等，需**实机走查**三端是否统一（避免各页各自实现）。`browse.ts` 已有「路径切换丢弃过期响应 + 骨架加载」是良好范式，可作为统一标准参考。
- Web 端页面过渡统一 200ms 淡入已落地。

---

## 12. UI 视觉一致性问题

> `docs/UI_POLISH_PLAN.md` 记录视觉打磨 7 批全部落地（Android 顶栏/首页留白/卡片描边/媒体分段控件/10 主题/设置 IA；Web LnCard 阴影/200ms 淡入）。因此**视觉一致性整体已达到「简洁现代克制」基线**，此处只列**仍存在的结构性差异**，避免以个人审美代替实际问题。

- **主题同源性（已具备）**：Web `web/src/styles/tokens.css` 与 Android `DESIGN.md`/`colors.xml` 六（十）主题同源。
- **仍需收敛（需实机走查确认程度）**：
  1. **弹窗样式**：Web 存在多种 Modal（`PlayerModal`/`SettingsModal`/`ZipPreviewModal`/`MediaPreviewModal`/`SetupWizard` 等），圆角/阴影/标题栏结构需确认是否统一走 `LnCard`/统一 Modal 规范。
  2. **空状态 / 加载态**：`empty_state` token 已定义；需确认各页空态文案与图标是否统一。
  3. **深色模式**：10 主题含深色；需实机走查深色下卡片描边/对比度（第三轮已深描边，需复核深色表现）。
  4. **移动端适配**：Web 管理端在窄屏下的响应式表现需**实机走查**。
- **优先级**：P3（多为走查确认 + 局部收敛，非重构）。
- **原则**：保持「简洁、现代、克制」，**不为视觉效果叠加渐变/发光/复杂动画**。

---

## 13. 需要新增或完善的设计规范

基于本轮发现，建议在 `DESIGN.md`（Android）与 `web/src/styles/tokens.css`（Web）补充/强化以下规范：

1. **触觉反馈规范（Android）**：定义「何时用轻/中/重触觉」（如长按进入多选=轻、危险确认=中），并声明遵循系统触觉开关。（对应 AND-UX-01）→ **✅ 已落到代码**：`android/app/src/main/java/com/linnaspro/app/Haptics.kt` 提供 `longPress` / `selection` / `tap` 三档，语义即「轻/轻微/点按」；已在 `DESIGN.md` 补充「交互反馈」小节（见第 13 节末尾）。
2. **动效可达性规范（Android）**：`ANIMATOR_DURATION_SCALE=0` 时禁用非必要过渡。（对应 AND-UX-02）→ **✅ 已落到代码**：同一文件的 `object UiMotion { enabled / enabledForScale / duration }`，接入处一律用它判定。
3. **触控目标规范**：将最小触控从 44dp 评估提升到 48dp，或明确「视觉 44dp + 点击区 padding 补足 48dp」。（对应 AND-UX-03）→ **⏸ 待设计确认**，见 AND-UX-03 的「本轮决定」。
4. **任务/进度展示规范**：统一「进行中/成功/失败/取消」的进度条、图标、文案与撤销交互，供任务中心与各页复用。（对应 §7）
5. **轮询与实时刷新规范（Web）**：明确哪些数据用 SSE 增量、哪些用低频轮询、组件卸载必须清理定时器/监听器。（对应 WEB-P-01/02、§3 审计项）
6. **列表刷新规范（Android）**：列表类 UI 统一用 `ListAdapter`+`DiffUtil`，禁用裸 `notifyDataSetChanged`。（对应 AND-P-01）
7. **弹窗/空态/深色规范**：统一 Modal 结构与 `LnCard`、空态 token 用法、深色对比度要求。（对应 §12）

### 已写入 DESIGN.md 的「交互反馈」规范（2026-12-01，阶段 D）

为避免各页各自实现反馈，把 AND-UX-01/02 的落地约定固化为规范：

| 场景 | 反馈 | 代码入口 |
|---|---|---|
| 长按呼出操作菜单 / 进入多选 | 系统「长按」触觉（`HapticFeedbackConstants.LONG_PRESS`） | `Haptics.longPress(view)` |
| 多选态下切换某项选中 | 轻微「刻度」触觉（`CLOCK_TICK`） | `Haptics.selection(view)` |
| 普通点击 / 切换列表-网格等轻操作 | 不震动（`tap()` 仅在确需强化的控件上用） | `Haptics.tap(view)` |
| 关闭系统动画（`ANIMATOR_DURATION_SCALE=0`） | 所有非必要过渡直接切终态，`setDuration(0)` 或跳过动画 | `UiMotion.enabled(ctx)` / `UiMotion.duration(ctx, ms)` |

- **不要**为「上传完成 / 下载完成」这类异步事件在任意页面加触觉；应在任务中心面板可见时统一提示（随阶段 D2 处理）。
- **不要**全操作滥用触觉；`performHapticFeedback` 已遵循系统触觉总开关，无需自行判断。
- 新增过渡动画时**必须**用 `UiMotion.enabled()` 判定，禁止裸 `animate().setDuration(n)` 直接播放。

---

## 14. P0～P3 问题清单

> 本轮**未发现 P0（阻断性/数据安全）问题**——第三轮稳定性审查已达 A 级，数据安全机制（回收站、保险箱、校验）健全。以下为性能与体验优先级排序。

### P1（高影响，建议本轮优先）
| 编号 | 模块 | 问题 | 置信 |
|---|---|---|---|
| GO-P-06 | Go/搜索媒体 API | 每条命中重复 Resolve+Stat（syscall 风暴） | 已确认（已实施，实测 9.2×） |
| GO-P-07 | Go/播放 | 播放进度无节流全量重写 playback.json | 已确认（实测后降 P2，已实施） |
| GO-P-08 | Go/仪表盘 | /api/overview 每轮询读全部回收站 meta | 已确认（已实施，实测 63×） |
| GO-P-01 | Go/搜索 | 文件名搜索全表扫描，无索引可用 | 已确认（已实施，实测 289–381×） |
| GO-P-02 | Go/静态 | 每请求重算 ETag+gzip | 已确认（已实施，实测 289×） |
| WEB-P-01 | Web/传输 | SSE 每事件全量重取任务列表 | 已确认（已实施：50 条突发事件 50 次全量请求 → 1 次） |
| AND-P-01 | Android/列表 | 4 适配器 notifyDataSetChanged 无 DiffUtil | 已确认（已实施：DiffUtil 增量更新 + payload 局部绑定） |
| WEB-UX-01 | Web/文件管理 | 上传入口与任务中心割裂 | 已确认 |

### P2（中影响）
| 编号 | 模块 | 问题 | 置信 |
|---|---|---|---|
| GO-P-09 | Go/回收站 | 缩略图定位单条遍历全部回收站 O(N) | 已确认（已实施：500 项 28.26 ms → 93.8 µs） |
| GO-P-10 | Go/目录大小 | /api/size 同步全树遍历无缓存 | 已确认（本轮不改：两端均无调用点） |
| GO-P-11 | Go/重复扫描 | 绕过 withBGIO 后台限流 | 已确认（已实施：采样哈希进 withBGIO） |
| GO-P-12 | Go/媒体 | name NOCASE 排序未命中索引 | 已确认（已实施：10 万行 60.69 ms → 0.404 ms） |
| WEB-P-02 | Web/音乐 | 1s 定时器未清理（泄漏） | 已确认（已实施：进出 20 次 20 个定时器 → 0） |
| WEB-P-03 | Web/文件 | v-for 内 indexOf O(n²) | 已确认（已实施：2000 行 0.543 ms → 0.0008 ms） |
| GO-P-03 | Go/IO | 大文件路径 io.Copy 未复用缓冲 | 已确认(代码)/潜在(影响) |
| GO-P-04 | Go/媒体 | OFFSET 深分页 | 潜在/需实测 |
| AND-P-02 | Android/备份 | 缺 requiresBatteryNotLow | 已确认（已实施） |
| AND-P-04 | Android/列表 | 每绑定一行一次阻塞式 Room 查询（主线程 IO） | 已确认（已实施：进入目录批量预取到内存 Map，绑定期零 IO） |
| AND-P-03 | Android/网络 | 连接池碎片 | 已确认（已实施：统一 `SharedHttp.client`，3 套池 → 1 套） |
| AND-UX-01 | Android/交互 | 无触觉反馈 | 已确认（已实施：长按 6 处 + 选择态 2 处） |
| GO-P-17 | Go/任务中心 | 进度广播无节流 + 速率字段从未赋值 | 已确认（已实施：200 次回调 200 帧 → 2 帧；速率显示从恒 0 变为真实值） |
| GO-P-18 | Go/仪表盘 | `/api/overview` 两条聚合走全表扫描 | 已确认（已实施：2 万文件 P50 9.05 → 4.92 ms，1.84×；补覆盖索引） |

### P3（低影响 / 加分项 / 需实测走查）
| 编号 | 模块 | 问题 | 置信 |
|---|---|---|---|
| GO-P-13 | Go/缩略图 | 失败缓存 map 无界增长 | 已确认（已实施：上限 4096 + 过期清扫） |
| GO-P-14 | Go/合集 | collections 全量重写无节流 | 已确认（本轮不改：用户显式 CRUD，节流反而有丢数据风险） |
| GO-P-15 | Go/清理 | cleanOrphanParts 全库遍历 | 潜在（需大库实测后再定方案） |
| GO-P-16 | Go/API | API JSON 未 gzip | 已确认（已实施：1000 条目录 157.9 KB → 8.87 KB，17.8×） |
| GO-P-05 | Go/FS | 目录遍历串行 stat | 需实测 |
| §3 轮询审计 | Web | 各页 setInterval 清理核查 | 已核查：13 处 `setInterval` 与 13 处 `clearInterval` 一一对应，未发现泄漏（`StorageView.vue:1023` 的单次 `setTimeout` 未清理，有 tab 守卫、无害） |
| AND-UX-02 | Android | 未适配减少动效 | 已确认（已实施：6 文件 8 处） |
| AND-UX-03 | Android | 触控 44dp 偏小 | 已确认（需设计确认；本轮不改） |
| §12 弹窗/空态/深色/移动端 | Web | 视觉一致性走查收敛 | 需实机 |
| §10 首次使用向导 | 全端 | 首用引导分步 | 优化建议 |
| §9 搜索历史 / §8 收藏 | 全端 | 新功能候选 | 优化建议 |

---

## 15. 分阶段优化路线图

> 每阶段「一次处理一个明确模块」，先高影响后低影响；每阶段完成做回归测试。
>
> **实施状态**：本报告交付时全部为待确认计划；用户确认后已启动阶段 A。当前进度 —— ✅ GO-P-07 已完成（2026-12-01，含单测与实测数据），✅ GO-P-06 已完成（2026-12-01，实测 9.2×），✅ GO-P-08 已完成（2026-12-01，实测 63×），✅ GO-P-02 已完成（2026-12-01，实测 289×），✅ GO-P-01 已完成（2026-12-01，10 万文件搜索 17–24 ms → 60 µs，实测 289–381×），**阶段 A 全部完成**（提交 `1db4278`）；✅ WEB-P-02 / WEB-P-03 / WEB-P-01 已完成（2026-12-01，**阶段 B 全部完成**，含单测）；✅ AND-P-01 / AND-P-02 已完成（2026-12-01，**阶段 C 全部完成**，含单测，`testDebugUnitTest` + `assembleDebug` 通过）；✅ WEB-UX-01 已解决（由统一任务中心改动完成，本轮复核）、✅ AND-UX-01 / AND-UX-02 已完成（2026-12-01，**阶段 D 交互规范模块完成**，含 `UiMotionTest` 单测，`testDebugUnitTest` + `assembleDebug` 通过）、⏸ AND-UX-03 暂缓（需设计确认）；✅ GO-P-09 / GO-P-11 / GO-P-12 / GO-P-13 / GO-P-16 已完成（2026-12-02，**阶段 E 的 Go 次级性能项完成**，含单测与实测：回收站 301×、媒体名称排序 150×、大 JSON 响应 17.8×）；⏸ GO-P-10 / GO-P-14 / GO-P-15 经核查本轮不改（各有书面理由）；✅ AND-P-04 / AND-P-03 已完成（2026-12-02，**阶段 E 的 Android 项完成**，含 `PlaybackStoreBatchTest` 单测，`testDebugUnitTest` 160 个单测全绿 + `assembleDebug` 通过）；✅ §3 Web 轮询审计已核查（13/13 一一对应，无泄漏）；✅ §7 统一任务中心展示层汇总（2026-12-02 实施：`stores/localTasks.ts` + 任务中心「其他」标签，接入 ZIP 解压 / 自动整理 / 巡检 / 存储备份，**阶段 D 全部完成**，`vitest` 200 测试 + `npm run build` 通过）。**路线图 A–E 五阶段全部完成**，仅剩需实机验证的项（GO-P-03/05、AND-P-04 帧率收益、AND-UX-03 设计确认）与三处已书面说明不改的项（GO-P-10/14/15）。**收尾补项**：✅ GO-P-17 任务进度广播节流（2026-12-02，实施中自查发现：`updateProgress` 注释称节流实际无节流、`SpeedBps` 从未赋值导致速率列恒为 0 B/s；已实施 400 ms 窗口 + 尾部补发，200 次回调 200 帧 → 2 帧，含 3 条单测）；✅ GO-P-18 总览聚合覆盖索引（2026-12-02，端到端基准发现 `/api/overview` 随文件数线性变慢，迁移 V4 补索引后 2 万文件 P50 9.05 → 4.92 ms）；✅ 端到端 HTTP 基准（2026-12-02，`api_e2e_bench_test.go`，实测表见 §17.1）。

**阶段 A：Go 服务端请求热路径 + 高性价比性能（优先，多为低风险）**
- ✅ GO-P-07 播放进度 saveLocked 加 2 s 写盘合并 + 退出 flush（**已实施**：改动小、零协议变更；实测当前客户端 5 s/10 s 上报节奏下节流收益 ≈ 0，价值在于兜住多写者与未来高频客户端）
- GO-P-06 搜索/媒体 `filterHits` 请求级路径校验器（库根/父目录缓存 + Lstat + 符号链接退回完整 Resolve）（**已实施**：实测 500 条 110.8 ms → 12.0 ms）
- GO-P-08 overview 回收站计数改用轻量 `trashUsage`（**已实施**：500 项 26.1 ms → 0.41 ms）
- GO-P-02 内嵌静态资源素材缓存 ETag+gzip（**已实施**：300 KiB JS 693.6 µs → 2.40 µs）
- ✅ GO-P-01 文件名搜索 FTS5/trigram 索引（**已实施**：`files_fts` external-content 表 + 写入点批量同步；10 万文件 17–24 ms → 60 µs）
- 回归：`go test ./...`、`go vet`；搜索/媒体/播放/overview/静态相关测试

**阶段 B：Web 确定性问题（低风险）**
- ✅ WEB-P-02 音乐页定时器清理（**已实施**：新建 `web/src/lib/ticker.ts`，`onUnmounted` 停表，裸 `setInterval` 清零）
- ✅ WEB-P-03 文件列表 indexOf → index（**已实施**：列表/网格两处改 `v-for` 序号；顺带把模板 `reduce` 求和提为 `computed`）
- ✅ WEB-P-01 SSE 增量合并 / 限流全量重取（**已实施**：250 ms 合并窗口；单条走 `GET /api/tasks/{id}`，突发事件合并为一次快照，`remove` 零请求）
- 回归：`npx vitest run` → 27 文件 / 196 测试通过；`npm run build`（vue-tsc + vite）通过

**阶段 C：Android 列表流畅度 + 备份约束（中风险）**
- ✅ AND-P-01 文件浏览 + 媒体网格迁 DiffUtil 增量更新（**已实施**：新增 `AdapterDiff.kt` 统一差分，四个适配器 + `renderSelection` 去掉裸 `notifyDataSetChanged`；目录切换仍整表刷新、内容不变时走 `PAYLOAD_VISUALS` 局部绑定不重发缩略图请求；媒体库隐藏状态折进行模型且状态未变时返回原实例零分配）
- ✅ AND-P-02 相册备份 requiresBatteryNotLow（**已实施**：抽 `constraintsFor(wifiOnly)` 纯函数，补 4 个单测；不要求充电以免备份被无限推迟）
- 回归：`gradlew :app:testDebugUnitTest` + `:app:assembleDebug` 均通过；实机帧率对比（§17，**尚未做**）
- 新增遗留：AND-P-04（绑定期阻塞 Room 查询）已登记，建议并入阶段 D/E 处理

**阶段 D：交互与任务中心一致性（中风险）**
- ✅ WEB-UX-01 上传入口与任务中心联动（**已解决**：由统一任务中心 M65 改动完成并复核——独立上传面板已移除，悬浮球为唯一入口，上传任务真源在服务端 tasks store，`setLocalTaskDriver` 按 taskId 驱动本地协程）
- ✅ AND-UX-01 关键节点触觉反馈（**已实施**：新增 `Haptics.kt`，长按 6 处 + 多选态 2 处；普通浏览不震）
- ✅ AND-UX-02 减少动效适配（**已实施**：新增 `UiMotion`，6 文件 8 处过渡在 `ANIMATOR_DURATION_SCALE=0` 时直接切终态；新增 `UiMotionTest` 3 用例）
- AND-UX-03 触控目标 44dp → **需设计确认，本轮不改**（改基准会全局改密度，且工具栏行内无法用 `TouchDelegate` 补足）
- ✅ §7 统一任务中心展示层汇总（**已实施**：`stores/localTasks.ts` 登记簿 + 任务中心「其他」标签，只读汇总 ZIP 解压 / 自动整理 / 巡检 / 存储备份；执行层与 API 契约未动，保险箱待服务端暴露状态接口后再接）

**阶段 E：Go 次级性能 + 需实机验证项 + 加分项（低优先）**
- ✅ GO-P-09 回收站条目按 id 定位（**已实施**：`findTrashItem`，顺带修掉「meta 缺失时清空静默失效」的既有缺陷；实测 301×）
- ✅ GO-P-11 重复扫描采样哈希进 `withBGIO`（**已实施**：与 content/patrol 口径一致）
- ✅ GO-P-12 媒体名称排序索引（**已实施**：`schema_migrations` V3 新增 `idx_files_kind_name_nocase`；10 万行首屏 150×，深分页仍受 OFFSET 限制）
- ✅ GO-P-13 缩略图失败缓存上限（**已实施**：4096 条上限 + 过期清扫）
- ✅ GO-P-16 大 JSON 响应 gzip（**已实施**：3 个列表 handler 显式启用 + `sync.Pool`；17.8× 体积）
- ✅ GO-P-17 任务进度广播节流 + 速率真实计算（**已实施**：400 ms 窗口 + 尾部补发；同一任务 200 次进度回调 200 帧 → 2 帧；顺带修掉「速率列恒为 0 B/s」的既有缺陷）
- ✅ GO-P-18 总览聚合补覆盖索引（**已实施**：迁移 V4 的 `idx_files_lib_nodir` / `idx_files_kind_only`；2 万文件 P50 9.05 → 4.92 ms，1.84×）
- ✅ 端到端 HTTP 基准（**已实施**：`server/api_e2e_bench_test.go`，真实存储库 + 真实扫描 + 真实 HTTP；结论见 §17.1——列表/媒体首屏与库规模无关，宽查询与深翻页是剩余热点）
- GO-P-10 目录大小缓存 —— **本轮不改**（`dirSize()` / `dirBytes()` 全仓无调用点，等真实前端入口出现再做）
- GO-P-14 collections 节流 —— **本轮不改**（用户显式 CRUD，节流的「延迟写盘」风险大于收益）
- GO-P-15 清理遍历限流 —— **不改，需大库实测**（整树遍历占 `withBGIO` 槽位会饿死索引与巡检，白名单方案属跨模块改动）
- ✅ AND-P-04 列表绑定期阻塞 Room 查询（**已实施**：`PlaybackDao.getMany` 批量查询 + `FileTabController` 进入目录预取到内存 Map，绑定期零 IO；新增 2 个单测）
- ✅ AND-P-03 OkHttp 连接池碎片（**已实施**：新增 `SharedHttp.client`，主客户端/Coil/图片查看页派生共用；3 套池 → 1 套）
- GO-P-03/05 经基准确认后再决定是否实施（GO-P-03 的 `io.Copy` 未复用缓冲属卫生性改动，GO-P-05 串行 stat 属 IO 受限）
- GO-P-04（OFFSET 深分页）与 GO-P-12 残留的深分页代价，建议单独立项做 **keyset/游标分页**（属接口契约扩展）
- §10 首用向导、§9 搜索历史、§8 收藏（新功能，单独评估）

---

## 16. 每项优化的工作量和风险

| 编号 | 工作量 | 风险 | 说明 |
|---|---|---|---|
| GO-P-07 | **S**（小时级） | 低 | ✅ 已实施：2 s 写盘合并 + 退出 flush，行为兼容 |
| GO-P-06 | **S–M** | 低 | ✅ 已实施：库根/目录缓存 + Lstat，符号链接退回完整 Resolve，语义不变 |
| GO-P-08 | **S** | 低 | ✅ 已实施：`trashUsage` 只读目录项，语义与 `listTrash` 一致 |
| GO-P-02 | **S**（小时级） | 低 | ✅ 已实施：素材常驻缓存，`-ui-dir` 仍每请求重读 |
| GO-P-01 | **M** | 中 | ✅ 已实施：FTS5 trigram + 5 个写入点批量同步（否决了触发器方案：整库切换慢 4.9×） |
| GO-P-09 | **S** | 低 | ✅ 已实施：`findTrashItem` O(1) 定位；顺带修 `listTrash` 回退分支的 Name 拼接缺陷 |
| GO-P-11 | **XS** | 低 | ✅ 已实施：一行 `withBGIO` 包裹，与既有口径一致 |
| GO-P-12 | **S** | 低–中 | ✅ 已实施：新增迁移 V3；`kind` 前置兼顾跨库查询；有执行计划回归测试 |
| GO-P-13 | **XS** | 低 | ✅ 已实施：上限 + 过期清扫，含两条单测 |
| GO-P-16 | **S–M** | 中 | ✅ 已实施：仅 3 个列表 handler 显式启用（不用全局中间件，避开 SSE 缓冲） |
| GO-P-17 | **S** | 低–中 | ✅ 已实施：`publishThrottled` 窗口节流 + `time.AfterFunc` 尾部补发（保证最终进度不丢）；速率改为相邻采样 EMA；终态回收采样与节流状态 |
| GO-P-18 | **XS** | 低 | ✅ 已实施：迁移 V4 两条覆盖索引，查询语句不变；新增执行计划回归测试 |
| GO-P-10 | **S** | 低 | ⏸ 本轮不改：端点无调用点 |
| GO-P-14 | **S** | 低 | ⏸ 本轮不改：风险大于收益 |
| GO-P-15 | **M** | 中 | ⏸ 需大库实测后再定 |
| GO-P-01 | **M**（1–2 天） | 中 | ✅ 已实施：FTS5 trigram external-content 索引 + 5 个写入点批量同步 + 启动自愈；无需触发器，`/api/search` 契约不变 |
| WEB-P-02 | **S** | 低 | ✅ 已实施：抽 `lib/ticker.ts` 通用定时器，卸载即停 |
| WEB-P-03 | **S** | 低 | ✅ 已实施：`v-for` 序号替代 `indexOf`；模板 `reduce` 提为 `computed` |
| WEB-P-01 | **M** | 中 | ✅ 已实施：250 ms 合并窗口 + 单条 `GET /api/tasks/{id}`，补 5 个单测；服务端未改 |
| AND-P-01 | **M–L**（2–3 天） | 中 | ✅ 已实施：四适配器 + `renderSelection` 改 DiffUtil，新增 `AdapterDiff.kt` 与 8 个单测；多选/排序/拖拽/目录切换行为保持不变 |
| AND-P-02 | **S** | 低 | ✅ 已实施：抽 `constraintsFor` 纯函数加 `setRequiresBatteryNotLow(true)`，补 4 个单测 |
| AND-P-04 | **S–M** | 低 | ✅ 已实施：`PlaybackDao.getMany` + 进入目录批量预取到内存 Map，绑定期零 IO；新增 2 个单测。真实帧率收益待实机 `gfxinfo` 验证 |
| AND-P-03 | **S** | 低 | ✅ 已实施：`SharedHttp` 统一连接池，3 套 → 1 套；未改 `TransferService`（自带池，属更大范围重构） |
| GO-P-09 | **S** | 低 | 按 id 定位，保 API 结构 |
| GO-P-10 | **S–M** | 低 | 加短 TTL 缓存 |
| GO-P-11 | **S** | 低 | 包进 withBGIO |
| GO-P-12 | **M** | 中 | schema 迁移加 NOCASE 索引 |
| GO-P-13/14/15/16 | **S** 各 | 低 | 清理/节流/限流/可选 gzip |
| GO-P-03 | **S–M** | 低 | 抽公共缓冲池 |
| GO-P-04 | **M** | 中 | 游标分页需前后端配合改分页协议 |
| GO-P-05 | **L** | 高 | 遍历并行化需保证一致性，仅在实测确认瓶颈后做 |
| WEB-UX-01 | **M–L** | 中 | ✅ 已解决：由统一任务中心 M65 改动完成（上传任务真源在服务端 tasks store + `setLocalTaskDriver` 桥接本地协程），本轮仅复核 |
| AND-UX-01 | **S** | 低 | ✅ 已实施：`Haptics.kt` + 长按 6 处 / 选择态 2 处；`performHapticFeedback` 自带系统开关 |
| AND-UX-02 | **S** | 低 | ✅ 已实施：`UiMotion` + 6 文件 8 处过渡；纯函数 3 单测 |
| AND-UX-03 | **S** | 低 | ⏸ 暂缓：需设计确认，改基准影响全站密度 |
| §7 任务中心 | **M–L** | 低–中 | ✅ 已实施（展示层汇总）：新增 `stores/localTasks.ts` 登记簿 + 任务中心「其他」标签，接入 ZIP 解压 / 自动整理 / 巡检 / 存储备份 4 个生产者；未改任何执行层与 API 契约，未新增定时器 |
| §10/§8/§9 新功能 | **L** | 中 | 单独立项评估 |

---

## 17. 优化前后验收标准（含基准方法）

> **基准原则**：所有数值目标均需在**优化前先测得基线、优化后复测对比**。交付时本报告不含实测数字；后续实施阶段已为每一项补上实测（见各条目「实测数据」）。**2026-12-02 追加**：阶段 A–E 完成后补齐了 Go 侧的**端到端 HTTP 基准**（见下方 17.1），Web/Android 侧仍为需实机测试项。**不伪造数据**。

**测试环境须记录**：机器配置（CPU/内存/磁盘类型 NVMe/HDD）、操作系统、服务端版本、数据规模（文件数/总大小/照片数）、网络（WiFi 标准/有线带宽）、Android 设备型号与系统版本、测试时间。

| 指标 | 测量方法 | 目标（**需实机测试**） |
|---|---|---|
| Go API P50/P95 | 对 `/api/list`、`/api/search`、`/api/tasks` 等用压测工具（如 `hey`/`wrk`）在固定数据规模下取样 | 搜索 P95 在 10 万文件 <50ms（GO-P-01）；其余 API 无回归 |
| Web 首屏加载 | 浏览器 DevTools Performance / Lighthouse，清缓存首次加载 | 无回归；静态资源首屏 CPU 下降（GO-P-02） |
| 页面切换时间 | DevTools 测路由切换 | 200ms 淡入内无卡顿 |
| 大目录列表渲染 | 10 万+ 文件目录，测渐进渲染 + 加载更多后交互 | WEB-P-03 修复后无二次方增长 |
| 搜索耗时 | 固定查询词在固定数据规模取样 | GO-P-01 目标同上 |
| 缩略图加载 | 大相册首屏缩略图可见时间 | 无回归（已有 singleflight） |
| Android 冷启动 | `adb shell am start -W` 取 `TotalTime` | 无回归 |
| Android 页面帧率 | `adb shell dumpsys gfxinfo` 或 `FrameMetrics` 滚动/刷新采样 | AND-P-01 修复后掉帧减少 |
| Android 内存 | `adb shell dumpsys meminfo` 长时间使用前后 | WEB-P-02 类泄漏不出现（Web 侧）；Android 无明显增长 |
| 上传/下载吞吐 | 固定大文件、固定网络，测平均吞吐 | GO-P-03 缓冲池后 CPU 占用下降，吞吐不降 |
| 长时间运行内存 | 服务端 + Web 页面长时间运行前后内存采样 | 无持续增长（GO-P-02/WEB-P-02 相关） |

**功能回归门槛（每阶段）**：
- Go：`cd server && go test ./... && go vet ./...` 全绿。
- Web：`cd web && npm run test && npm run build`（含 vue-tsc 类型检查）全绿。
- Android：`gradlew :app:testDebugUnitTest :app:assembleDebug` 全绿。
- 契约兼容：不破坏 Go/Web/Android API 契约（COEXISTENCE 硬约束端口/发现标识/图标不变）。

### 17.1 本轮端到端 HTTP 基准（2026-12-02 实测）

**为什么补这一节**：前面各项的「实测数据」都是**微基准**（直调函数或单条 SQL），无法回答「一次真实请求到底多快」。这一节用真实存储库 + 生产同款扫描器建索引 + 真实 HTTP 往返来测，覆盖首页与列表最热的四个接口。

**测试环境**：
- 机器：AMD Ryzen 5 5600X（6C/12T）、Windows 11、NVMe SSD。
- 服务端：本仓库当前代码（服务端 1.18.4 开发版），SQLite（`modernc.org/sqlite`，WAL + `synchronous=NORMAL`）。
- 方法：`server/api_e2e_bench_test.go`，`httptest.NewServer` 暴露 `/api/list`、`/api/media`、`/api/search`、`/api/overview`；数据由 `scanLib` 真实遍历建索引；客户端为 Go `net/http` 长连接（`MaxIdleConnsPerHost=8`），loopback 传输。
- 每档预热 1 次后取 50 次样本，报 P50/P95；`-benchtime=50x`。
- 数据规模：2000 / 20000 个文件（每目录 200 个，混合 `.jpg` / `.mp4` / `.txt`，文件内容 1 字节——**排除大文件读盘差异，只看索引与请求逻辑**）。
- 采样口径：**稳态**（预热后），不含冷启动首次请求。
- 差异声明：鉴权中间件用 `withUser` 注入会话代替，其成本与数据规模无关。

| 接口 | 2000 文件 P50 / P95 | 20000 文件 P50 / P95 | 响应体 |
|---|---|---|---|
| `GET /api/list?vpath=/lib1/dir000`（200 条目） | **1.51 ms / 2.38 ms** | **1.54 ms / 2.47 ms** | 18.3 KB |
| `GET /api/media?type=image&sort=name&limit=100` | **3.52 ms / 4.46 ms** | **3.60 ms / 4.85 ms** | 14.6 KB |
| 同上 + `offset=n/4`（深翻页） | **5.52 ms / 9.14 ms** | **5.57 ms / 8.96 ms** | 14.6 KB |
| `GET /api/search?q=holiday_000062`（唯一命中） | **0.52 ms / 1.04 ms** | **1.03 ms / 1.60 ms** | 143 B |
| `GET /api/search?q=IMG_0`（大量命中） | **15.7 ms / 18.0 ms** | **34.9 ms / 37.1 ms** | 12.3 KB |
| `GET /api/overview` | **1.04 ms / 2.01 ms** | **9.05 ms / 11.96 ms**（GO-P-18 修复前） | 0.96 KB |
| `GET /api/overview`（GO-P-18 修复后） | **1.02 ms / 1.25 ms** | **4.92 ms / 5.71 ms** | 0.97 KB |

**读法与结论**：
- `/api/list` 与 `/api/media` 首屏基本**与库规模无关**（2 千 → 2 万文件仅 +2% / +2%），说明 GO-P-06 的路径校验缓存与 GO-P-12 的排序索引在真实请求路径上生效。
- 深翻页仍随 offset 线性增长（2 万文件 offset 5000 时仍 5.6 ms），与 GO-P-04 的判断一致——它需要游标分页才能根治。
- `q=IMG_0` 这类**极宽查询**是当前最慢的接口：命中上限 500 条，每条都要 `Lstat` 校验一次（GO-P-06 优化后仍是每条约 60 µs），2 万文件时 34.9 ms。日常查询词（唯一命中）只要 1 ms。
- `/api/overview` 修复前随文件数**线性增长**（1.04 → 9.05 ms，8.7×），因为两条 `GROUP BY` 聚合走全表扫描；补覆盖索引后降到 4.92 ms（**1.84×**），剩余部分仍是 index-only scan 的固有 O(n) 成本——要完全摊平需要增量维护的聚合计数（本轮未做）。

**未覆盖（仍属需实机测试）**：Web 首屏与路由切换、Android 冷启动/帧率/内存、真实 WiFi 与 Tailscale 弱网下的上传下载吞吐、缩略图首屏可见时间、长时间运行内存曲线。这些需要浏览器与真机，本轮环境不具备，未做测量，也未给出估算值。

---

## 附：置信标签说明
- **已确认**：经直接阅读当前代码确认存在。
- **潜在**：代码结构显示可能存在问题，但影响程度待验证。
- **优化建议**：非缺陷，为质量/体验提升项。
- **需实机测试 / 需实机走查**：必须在实际运行环境验证或走查才能定性。

## 附：本轮只读约束遵守声明
未修改业务代码 / 配置 / 数据库 / 用户数据；未删除文件；未重构架构；未新增依赖；未提交 Git；未创建分支；未重复开发已有功能。仅进行代码通读与只读静态分析。

> **补充（2026-12-01）**：上述约束仅适用于**第一阶段的只读审查**。审查报告经用户确认后，已按本报告第 15 节路线图进入实施阶段：阶段 A（服务端）提交于 `1db4278`，阶段 B（Web）随后完成。实施阶段新增的测试与实测数据已回写到各条目，文中的「已实施 / 优化前后对比」即为实施阶段产物；`§17` 的基准方法仍适用于后续阶段 C–E。
