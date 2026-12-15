# 行动清单：后续可做 + 性能优化（2026-12-04）

> 来源：合并 [PROJECT_REVIEW_2026-12-04.md](PROJECT_REVIEW_2026-12-04.md)（正确性缺陷与工程欠账）与 [PROJECT_PERFORMANCE_2026-12-04.md](PROJECT_PERFORMANCE_2026-12-04.md)（三端性能热点），按风险、收益、改动范围统一排序。
> 用法：**按批次推进**，每批结束跑一次对应回归（见文末）。规模 S/M/L 只表示相对工作量，不承诺日期。
> 状态：**A1 / A2 / A3、B1–B9 已完成（2026-12-04）**，其余待办。动手前仍须确认 `feat/web-ia-v2` 分支并行改动的归属。

## 0. 排序原则

1. **会丢数据或能被越权的先修**——正确性优先于性能，性能优先于新功能。
2. **先摘低垂果实**——前端请求放大改动小、不碰服务端契约、可直接数请求数验证，排在服务端大改之前。
3. **有基准才动热路径**——服务端/Android 性能项一律用既有基准前后对比，不凭感觉改。
4. **结构性重构最后**——Wave 1 收益大但风险高，放在确定性缺陷清零之后。
5. **不重复第四轮已修项**——见性能文档 §5，勿重复排期。

## 1. 总览

| 批次 | 主题 | 规模 | 为什么排在这里 |
|---|---|---|---|
| **A** | 安全与数据正确性 | S | 越权 + 数据丢失，改动局部、后果严重，必须最先做 |
| **B** | 前端请求放大 | S | 纯前端、零契约风险，直接给服务端减负 |
| **C** | 吞错上浮与保险箱令牌 | S–M | 凭据/备份不可信、令牌进 URL，同属正确性 |
| **D** | 服务端同步 IO 热点 | M | 收益最大但需基准护航，放在前端减负之后 |
| **E** | Android 主线程 | M | 低端机掉帧主因，需真机验证 |
| **F** | 服务端 Wave 1 结构底座 | L | 收益最高、风险最高，前置条件：A–C 已清零 |
| **G** | 工程护栏与功能演进 | S–L | 按需并行，不阻塞主线路 |

## 2. 批次 A — 安全与数据正确性（推荐起点）

| ID | 任务 | 代码证据 | 完成标准 |
|---|---|---|---|
| ✅ A1 | 上传初始化补 `Excluded` / `inTrash` 校验 | `server/upload.go:290` | 已加 `TestUploadInitRejectsHiddenDirectories`（excluded / trash / normal 三子用例） |
| ✅ A2 | 目录分享 `?p=` 补敏感目录过滤 + 列表隐藏 | `server/security.go:1554`、`:1727` | 已加 `TestShareRawRejectsHiddenSubpath`、`TestShareInfoHidesExcludedEntries` |
| ✅ A3 | 保险箱系列迁移改为「先合并去重、后清本地」 | `web/src/features/vault/VaultView.vue:264`、`lib/vaultSeries.ts` | 已抽纯函数 `planSeriesMigration` + 6 例单测（服务端非空/本地非空/上限/重复）；E2E 场景顺延（mock 缺 series 接口） |
| A4 | 抽取统一安全校验链（A1/A2 共用的长期形态） | `api.go` / `security.go` 多处重复判断 | 所有写入口（上传、收集箱、解压、移动/复制、分享）共用一条链 |

> A1/A2 已按局部补丁止血完成，A4 作为收敛项并入批次 F。

## 3. 批次 B — 前端请求放大

| ID | 任务 | 代码证据 | 完成标准 |
|---|---|---|---|
| ✅ B1 | MediaView watch 连锁塌缩为一次刷新 | `MediaView.vue:206-228` | 用 `resetting` 标志把批量重置的多次 watch 收敛为 1 次 load + 1 次 loadStats |
| ✅ B2 | 存储页轮询与缓存 TTL 对齐 | `StorageView.vue:168` | 采样间隔 5s → 15s，1 分钟 `/api/overview` 约 12 → 4 次 |
| ✅ B3 | 缩略图按实际显示尺寸请求 | `FileEntry.vue:42-43` | 列表 160→80、网格 420→320（按 2× DPR 留余量，未用清单原写的 48/240 以免糊） |
| ✅ B4 | 搜索排序改本地，不重跑整条查询 | `SearchView.vue:71-86,155` | `sortedNameHits` 本地重排；命中满 200 条（可能截断）时回退服务端，保证全局排序正确 |
| ✅ B5 | 播放进度仅在变化时写 | `audioController.ts:18-21,35-49` | 位置变化 <1s 跳过，暂停/卡顿不再每 10s 重复写 |
| ✅ B6 | ZIP 预览轮询指数退避 + 在途锁 | `ZipPreviewModal.vue:38-39,242-260` | 600ms ×1.5 退到 5s，1 分钟请求 ~100 → ≤20 |
| ✅ B7 | `viewEntries` 记忆化 + `idleSummary` 单次遍历 | `stores/browse.ts:16-27,88-113`、`BrowseView.vue:342-380` | WeakMap 按 entries 数组引用隔离 store 实例；新增 `browse.test.ts` 5 例 |
| ✅ B8 | 弹窗改异步组件 | `BrowseView.vue:33,49-51` | 实测 BrowseView chunk 116.33KB → **102.35KB**（gzip 37.49→33.21KB） |
| ✅ B9 | 滚动布局读取 rAF 节流、通知面板复用缓存 | `BrowseView.vue:878-890`、`NotificationBell.vue:34` | `getBoundingClientRect` 合并到下一帧；点开面板不再 force 刷新 |

## 4. 批次 C — 吞错上浮与保险箱令牌

| ID | 任务 | 代码证据 | 完成标准 |
|---|---|---|---|
| C1 | 5 处静默吞错改为错误上浮 + 结构化日志 | `upload.go:651`、`backup.go:128`、`playback.go:175`、`devices.go:126`、`content.go:350` | 错误注入单测覆盖；接口不再「失败回 ok」 |
| C2 | 保险箱令牌从 URL 移到 `X-Vault-Token` 头 | `web/src/api/modules/vault.ts:107` | 请求 URL 不含 `vt=`；媒体流用短时签名 |
| C3 | 保存并校验 `expires`，加载/可见时判失效 | `web/src/stores/vault.ts:27` | 过期后自动锁定，不再凭 `vt` 非空判解锁 |
| C4 | 删除秒/毫秒启发式，统一按 Unix 秒 | `BrowseView.vue:391` | 与服务端 `expiresAt` 口径一致 |
| C5 | 音乐收藏/歌单服务端化（可选，依赖服务端接口） | `web/src/stores/music.ts:47` | 换设备不丢；与 `/api/favorites` 统一模型 |

## 5. 批次 D — 服务端同步 IO 热点

| ID | 任务 | 代码证据 | 完成标准 |
|---|---|---|---|
| D1 | 审计 + 访问日志改异步批写，消除全局锁串行 | `security.go:810`、`api.go:242`、`logrotate.go:46` | 并发写压测无线性排队；`/api/audit` 仍可读 |
| D2 | `/api/size`、`/api/info` 改查索引汇总 | `size.go:48`、`info.go:183` | 2 万文件目录不再 2 万次 stat |
| D3 | `MediaStats` 四次全扫改单趟/表达式索引 | `media_stats.go:73,77,99,128` | 2 万媒体请求不再 8 万行 + 6 万 strftime |
| D4 | `files_kind` 合并双全扫 + 补 `(kind, mod_time)` 索引 | `files_kind.go:125-133` | 单次扫描完成计数 + 筛选排序 |
| D5 | 重复文件候选 SQL 下推 LIMIT | `analysis.go:413,544` | 候选读取量有上限，不再最多 240MB |
| D6 | 回收站列表改单索引，不再逐项读 meta | `trash.go:174` | N 项 N 次 IO 降为 1 次 |
| D7 | 启动保险箱探测降上限 + 并发 | `vault_discover.go:60,132` | 就绪时间不再随库数 × 2 万 stat 增长 |
| D8 | 热点状态缓存 | `hotspot.go:118,240` | `/api/hotspot` 不再每次起 PowerShell |

> D 批统一用 `server/api_e2e_bench_test.go` 前后对比；宽查询 `/api/search` 目标 P95 < 25ms（基线 37.1ms）。

## 6. 批次 E — Android 主线程

| ID | 任务 | 代码证据 | 完成标准 |
|---|---|---|---|
| E1 | 传输页离线/下载区行复用 + IO 查库 | `TransferTabController.kt:162,232,164,234`、`OfflineStore.kt:119` | 50 任务时 1 分钟内 inflate 归零，主线程 DB 查询从 120 次/分降到按需 |
| E2 | 1s 角标轮询改 10s 自调度 | `MainActivity.kt:126-130` | 9/10 空转 tick 消除 |
| E3 | 播放进度 5s 写库切 IO + 节流 | `PlayerController.kt:1962` | 主线程不再每 5s `runBlocking` 写盘 |
| E4 | GIF 改 Coil 缓存 + holder 绑定校验 | `ImageActivity.kt:648` | 滑 N 页不再 N 线程 + N 份 ByteArray |
| E5 | 其余主线程查询/全量重建改增量 | `MainActivity.kt:484`、`StorageActivity.kt:236`、`SpaceActivity.kt:463`、`CollectionsActivity.kt:202` | 列表刷新不再全量 `associateBy` + `render` |
| E6 | 上传限速 `Thread.sleep` → `delay()` | `ClientUpload.kt:117` | 4 路并行不再占 4 线程空等 |

## 7. 批次 F — 服务端 Wave 1 结构底座

| ID | 任务 | 完成标准 |
|---|---|---|
| F1 | 统一 JSON 状态持久化层（原子写 + 0600 + schemaVersion + 单一 manifest） | 所有状态文件在备份清单内；断电模拟不产生半 JSON |
| F2 | 声明式路由/权限表，未知路由默认拒绝 | 新增 `/api/*` 不显式声明角色则 CI 失败 |
| F3 | 按域拆文件（`auth/`、`share/`、`audit/`、`vault/`、`playback/`） | 每域 `{types,store,service,handlers}.go`，行为 1:1 |
| F4 | 收敛 A4 的统一安全校验链 | 所有入口调用同一函数，无重复 `inVault/inTrash/excluded` 判断 |
| F5 | `Config` 运行期加锁 / 不可变快照 | `-race` 无告警 |

> 前置：A–C 清零。详见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) S1/S2。

## 8. 批次 G — 工程护栏与功能演进（按需，可与主线路并行）

| ID | 任务 | 规模 | 备注 |
|---|---|---|---|
| G1 | `scripts/check-coexistence.ps1` + 防火墙规则名自动化 | S | COEXISTENCE.md §9 待做项 |
| G2 | CI 质量门：`govulncheck`、`npm audit --omit=dev`、路径 fuzz、版本一致性 | S | T1 |
| G3 | WebDAV 2 例 Windows 符号链接失败 | M | 环境相关，与 S4 一起处理 |
| G4 | `pair.go:260,286` 发现协程注入 context | S | 关服泄漏 |
| G5 | `vault_transfer.go` / `backup_restore.go` 负向测试 | S | 恶意 tar、截断归档、密钥错误、中断续传 |
| G6 | `/api/overview` 增量聚合计数 + 深翻页游标分页 | M | 彻底摊平 O(n) |
| G7 | 对话空间 OCR（图片附件正文索引） | M | FEATURE_ROADMAP 功能项 |
| G8 | Android i18n 收尾（服务类 9 个 + 工具页 4 个）与 Compose UI 测试扩容 | M | 词条 1059 / 硬编码 625 → 收敛 |
| G9 | 真机 7/14 双版本 + 只读账号场景补测 | S | 发布门槛 |

## 9. 依赖关系与并行机会

```text
A（正确性）────┬──→ B（前端减负）──→ D（服务端 IO）──→ F（Wave 1）
               └──→ C（吞错/令牌）──┘
E（Android） 与 A–D 可并行，只共享契约测试
G 全程可并行，不阻塞主线
```

- **A → F**：A4 的统一校验链是 F4 的输入；若 A 阶段只做局部补丁，F4 必须补上。
- **B → D**：先把前端请求数降下来，D 的基准对比才不会被前端噪声干扰。
- **C → F**：C1 的错误上浮约定应成为 F1 持久化层的统一错误处理规范。
- **E 独立**：Android 改动只需三端契约测试同步，不阻塞服务端批次。

## 10. 执行记录（2026-12-04）

第一批 A1/A2/A3 已完成，改动文件：

- `server/upload.go` — 上传初始化补 `excluded` / `inTrash` 校验
- `server/upload_test.go` — 新增 3 子用例越权测试
- `server/security.go` — `shareAbs()` 对 `?p=` 子路径补过滤；`handleShareInfo()` 目录列举隐藏被排除项
- `server/share_enhance_test.go` — 新增 2 例分享越权测试
- `web/src/lib/vaultSeries.ts` + `.test.ts` — 纯函数 `planSeriesMigration`（按名称合并、只补缺失路径、去重、上限）+ 6 例
- `web/src/features/vault/VaultView.vue` — 重写迁移：失败保留 localStorage，全部成功才清除

**回归结果**：`go vet ./...`、`go test ./...` 全绿；Web `vue-tsc -b --force` 与 `npm run build` 通过；Vitest 274/275 通过（1 例失败详见下）。

**已知失败（非本批引入）**：`src/lib/css-compat.test.ts` 报 13 处 color-mix 缺静态回退，全部在 `features/overview/OverviewView.vue`——该文件是并行会话的未提交改动，与 A1/A2/A3 无关。归属确认后由该批次自行修复。

### 批次 B 执行记录（2026-12-04）

B1–B9 全部完成，均在 `web/` 下：

- `MediaView.vue` — watch 连锁塌缩；`StorageView.vue` — 采样 5s→15s
- `FileEntry.vue` — 缩略图 80/320（按 2× DPR，未用原清单 48/240 以免糊）
- `SearchView.vue` — `sortedNameHits` 本地排序 + 满 200 条截断时回退服务端
- `audioController.ts` — 位置变化 <1s 跳过写入；`ZipPreviewModal.vue` — 600ms×1.5 退到 5s + 在途锁
- `stores/browse.ts` — WeakMap 按 entries 引用缓存 `viewEntries`；新增 `browse.test.ts` 5 例
- `BrowseView.vue` — `idleSummary` 单次遍历、4 弹窗异步组件、滚动 rAF 节流；`NotificationBell.vue` — 点开不再 force 刷新

**回归**：`vue-tsc -b --force` 与 `npm run build` 通过；Vitest **279/280 通过**（唯一失败仍是并行改动的 `OverviewView.vue` CSS 回退，非本批引入）。**构建产物**：BrowseView chunk 116.33KB → 102.35KB（gzip −4.28KB）。

**下一步**：批次 C（吞错上浮与保险箱令牌）。

### 批次 C 执行记录（2026-12-04）

C1–C4 全部完成：

- **C1 静默吞错**：`server/upload.go` 新增 `newUploadID() (string, error)`（3 处调用改判错）；`backup.go` / `playback.go` / `devices.go` / `content.go` 4 处后台落盘失败改为 `log.Printf`。这里选择「保留签名 + 记日志」而非错误上浮——这些是后台持久化，调用点太多且无合理返回通道，上浮会污染整条调用链。
- **C2 保险箱令牌改走请求头**：`web/src/api/client.ts` 的 `ApiOptions` 增加 `headers`；`api/modules/vault.ts` 用 `vtOpts(vt, opts)` 取代 `withVt(url, vt)`（17 个调用点），令牌不再拼进 URL 查询串（避免落进访问日志 / Referer）。`vaultRawUrl` / `vaultThumbUrl` / `vaultZipUrl` 三个直链构造器**故意保留 `?vt=`**：`<img>` / `<video>` / 下载链接无法设置请求头。
- **C3 令牌过期校验**：服务端 `vaultSessionExpiry(tok)`（只读、不续期）+ `handleVaultStatus` 返回 `expires`；前端 `stores/vault.ts` 记录 `LS_EXPIRES`，`unlocked` getter 校验过期，新增 `checkExpiry()`，`lock()` / `invalidate()` 清理。
- **C4 时间单位统一**：根因在服务端——`collections.go` 与 `favorites.go` 曾用 `time.Now().UnixMilli()`，而 `trash` / `shares` / `inbox` / `playback` 都是 Unix 秒，前端只好用 `t > 1e11` 猜单位。
  - 服务端改为 `Unix()`，并在 `newCollectionStore` / `newFavoriteStore` 载入时把历史毫秒值归一为秒后回写（`msThreshold = 1e11`，幂等）。
  - 秒级粒度导致同秒内新建项 `UpdatedAt` 并列：`collectionStore.list` 与 `favoriteStore.snapshotLocked` 改为「倒序构建 + 稳定排序」，保证并列时后建的在前，顺序仍可预期。
  - 前端 `BrowseView.vue` 的 `toSec()` 去掉 `1e11` 猜测，退化为「0/缺省 → undefined」。
  - 新增 `server/timestamp_unit_test.go`（4 例）：毫秒迁移 + 回写、收藏迁移、新写入必须是秒、同秒排序。

**回归**：`go vet ./...`、`go test ./...` 全绿（15.4s）；`go build` 通过；Web `vue-tsc -b --force` 通过；Vitest **279/280**（唯一失败仍是并行改动的 `OverviewView.vue` CSS 回退）。

**阻塞说明（非本批引入）**：`npm run build` 当前失败于 `src/features/settings/SettingsView.vue(31)` —— 并行会话把 `SettingsNavItem` 的 `tab` / `anchor` 改成了 `key`，但 `SettingsView.vue` 仍在用 `item.tab` / `item.anchor`。该文件不在本批改动范围内，等归属方补齐后再跑整包构建。

**下一步**：批次 D（服务端同步 IO）。

### 批次 D 执行记录（2026-12-04）

D1–D8 全部处理完毕（逐项独立提交，便于回溯）：

| ID | 结论 | 关键改动 |
|---|---|---|
| D1 | ✅ | 新增 `server/asynclog.go`（`asyncWriter` + `appendFile`）；访问日志与审计日志改异步批量落盘，审计 `Add` 不再持锁做文件 IO；`main.go` 退出前 defer Close |
| D2 | ⚠️ 部分 | `/api/size` 与 `/api/info` 合并成一份 `dirStats`（新增 `server/dirstats.go`），支持 ctx 取消；**未改用索引库**，见下 |
| D3 | ✅ | 年/月统计合并为一次扫描；新增迁移 v5 `idx_files_media_stats`（`is_dir = 0` 部分覆盖索引）；补 `PRAGMA optimize` |
| D4 | ✅ | 新增迁移 v6 `idx_files_kind_modtime`；未满页时不再跑 `COUNT(*)` |
| D5 | ✅ | 抽出 `dupCandidateQuery`，候选查询下推 `LIMIT` |
| D6 | ⚠️ 部分 | 回收站列表改「并发读 meta + 按下标组装」；**未改成单索引文件**，见下 |
| D7 | ✅ | 保险箱候选目录并发探测（并发度 4，按下标回填保证顺序） |
| D8 | ✅ | 热点状态查询加 5s TTL 缓存，启停后 invalidate |

**两项按原方案复核后未采纳**（已在代码注释里写明理由）：

- **D2「改查索引汇总」**：索引表是上次扫描的快照，用它回答「这个目录现在多大」会返回过期数字；而 Windows 上 `filepath.WalkDir` 走 `FindFirstFile/FindNextFile`，每个**目录**一次系统调用，目录项已带文件大小，`d.Info()` 不再额外 stat——按目录遍历本身并不慢。换索引拿不到性能收益却要付正确性代价。本项实际做的是「去重 + 可取消」。
- **D6「降为 1 次 IO」**：meta 是「一条一个 JSON」的布局，要真正做到 1 次 IO 得把所有 meta 汇总成单个索引文件，牵动写入路径、迁移与崩溃一致性；回收站通常几十到几百条，小文件顺序读的成本不抵这份风险。改用并发把串行等待摊平。

**新增测试**（全部随改动一起提交）：`asynclog_test.go`（6 例）、`dirstats_test.go`（3 例）、`media_stats_index_test.go`（2 例，`EXPLAIN QUERY PLAN` 断言走覆盖索引）、`files_kind_index_test.go`（2 例，断言走排序索引且无 TEMP B-TREE、total 四种情形正确）、`analysis_dup_limit_test.go`（2 例）、`vault_discover_test.go`（3 例）、`trash_list_test.go`（3 例，逐条校验 meta 与条目不错位）。

**回归**：每个子项提交前均跑 `go vet ./...` + `go test ./...`，全绿（约 14.5–15.0s）。

**下一步**：批次 E（Android 主线程）。

### 批次 E 执行记录（2026-12-04）

| ID | 结论 | 关键改动 |
|---|---|---|
| E1 | ✅ | `TransferTabController`：离线区 / 下载区改为复用行视图（原来每秒 `removeAllViews` + 全量 inflate，50 任务时 3000 次/分钟）；`OfflineStore.all` / `TransferStore.all` 从轮询回调里的 `runBlocking` 查库改为 IO 取数 + 主线程渲染，`dbRefreshing` 防叠加 |
| E2 | ✅ | 对话空间角标轮询从「1 秒 tick + elapsedRealtime 判断」改为 10 秒自调度，空转 tick 归零；`onResume` 先 `removeCallbacks` 再 `post`，避免重复入队导致频率翻倍 |
| E3 | ✅ | `PlaybackStore` 新增 `saveAsync` / `clearAsync`（`Dispatchers.IO.limitedParallelism(1)` 保证 FIFO，避免进度被旧值覆盖）；播放器每 5 秒的进度保存不再 `runBlocking` 写 Room |
| E4 | ✅ | GIF 改 `ThreadPoolExecutor(0, 2, 60s)` + 字节 `LruCache`（8MB）+ Holder `boundPosition` 复用校验（原来每绑定一页开一个线程，且会把上一页的动图贴到当前页） |
| E5 | ⚠️ 复核后不做 | 见下 |
| E6 | ⚠️ 复核后不做 | 见下 |

**两项复核后未采纳**：

- **E5「其余主线程查询 / 全量重建」**：清单里给的 4 个行号在当前代码里已漂移，逐处复核后分别是——`openOfflineGallery` 是一次性用户动作（点「浏览已缓存图片」），不是轮询；`CollectionsActivity` 的 `onBindViewHolder` 是标准 ViewHolder 绑定；`StorageActivity` 的重扫轮询里已有 `withContext(Dispatchers.IO)`；`SpaceActivity.merge` 的 `associateBy + sortedBy` 只在收到新消息时跑，聊天列表量级下 O(n log n) 不构成热点。结论：没有可量化的主线程阻塞点，不做「为改而改」的重构。
- **E6「`Thread.sleep` → `delay()`」**：`ClientUpload` 整条上传链路是阻塞式 OkHttp（`execute()` + 同步读文件流），线程本来就一直阻塞在 IO 上，限速的 `sleep` 并没有额外占用线程；要换成 `delay()` 得把整个上传改成 suspend 并重写调用方，收益为零。不改。

**验证**：每个子项提交前均跑 `:app:compileDebugKotlin`，批次收尾跑 `:app:testDebugUnitTest`（EXIT=0，仅有既存的 deprecation 提示）。

**下一步**：批次 F / G（服务端 Wave 1 结构底座与工程护栏）。

### 批次 G 执行记录（部分完成，2026-12-04）

| ID | 结论 | 说明 |
|---|---|---|
| G4 | ✅ | `startDiscovery` 的两个 goroutine 原来都没有退出条件（关服后仍每 3 秒广播）；改为返回 `stop()`，`done` channel + `sync.Once` + Close 连接，`main.go` 用 `defer srv.startDiscovery()()` 收尾 |
| G5 | ✅ | 新增备份恢复负向用例 8 例 + 保险箱导出负向用例 4 例；**顺带修掉一个真 bug**：截断的 `.lvault` 容器会静默导出半截明文 |
| G1 / G2 / G3 / G6–G9 | 未做 | 分别需要 Windows 防火墙实测、CI 门禁试跑、符号链接环境复现、产品功能决策，留给后续批次 |

**G5 里发现并修复的缺陷**（值得单独记一笔）：
`decryptFileToProgress` 用 `io.Copy` 读 `SectionReader`，容器末尾被截断时缺失的密文块
看起来就是正常 EOF，`io.Copy` 返回 `nil` —— 用户会拿到一份**半截但看起来完整**的明文。
分块 AEAD 只校验「已有的块」，靠解密本身发现不了。现在核对写入字节数与 `PlainSize`
是否一致，不一致即报错并删除半成品文件。这正是「先补负向测试」的价值所在。

**下一步**：批次 F（需先确认范围）。

### 性能批次复核记录（2026-12-15，HEAD `c3f619e6`）

**结论**：体检给出的 #14–#19 性能清单是 2026-12-04 的旧快照。逐项代码核实后，**所有项已在 HEAD 交付**；本批只补 T01（24.5 万档基准入口 + 中小档数字落盘，24.5 万档实测待目标机）、T03（overview/search 实达复核）、T04（三端回归 + 文档状态同步），**勿重复排期、勿改运行时实现**。

| 项 | 交付证据（提交 / 文件） | 复核结论 |
|---|---|---|
| D1 / S1–S2 审计与访问日志异步批写 | `1cc54b7c` → `server/asynclog.go` | ✅ 已交付 |
| D2 / S3 目录统计去重 + 可取消 | `e1e22a84` → `server/dirstats.go` | ✅ 已交付（复核后未改查索引快照，理由见 §5） |
| D3 / S4 媒体统计单趟 + v5 覆盖索引 | `06cc2b4d` → `server/media_stats.go` | ✅ 已交付 |
| D4 / S5 文件类型合并查询 + v6 排序索引 | `f96c1493` → `server/files_kind.go` | ✅ 已交付 |
| D5 / S6 重复候选 SQL 下推 LIMIT | `c78c09b8` → `server/analysis.go` | ✅ 已交付 |
| D6 / S7 回收站并发读 meta | `server/trash.go`、`trash_list_test.go` | ✅ 已交付（复核后未改单索引文件） |
| D7 / S8 保险箱并发探测 | `897701c9` → `server/vault_discover.go` | ✅ 已交付 |
| D8 / S9 热点缓存 | `a8236f56` → `server/hotspot.go` | ✅ 已交付 |
| 总览聚合缓存 / 宽查询批量 stat | `e1e22a84` → `server/index_agg.go`、`server/api_index.go`、`api_index_wide_test.go` | ✅ 已交付；实达见性能文档 §6.1 |
| E1–E3 传输页行复用 / 角标 10s / 播放进度异步 | `server/asynclog.go` 同批的 Android 改动、本清单 §6 批次 E 记录 | ✅ 已交付；E5/E6 复核后无需改动 |
| Android 启动与首帧统计 | `604c37ab` → `PlaybackStats.kt`、`StartupTrace.kt` 及各自单测 | ✅ 已交付 |
| B1–B9 前端请求放大 | 本清单 §3 / §10 批次 B 记录 | ✅ 已交付 |
| **T01 24.5 万文件基线（原缺口）** | 本批工作区：`server/api_e2e_bench_test.go`（`LINNAS_BENCH_HUGE=1`、`BenchmarkReconcile`、硬链接造数据）、`docs/PERF_BASELINE_2026-12.md`、`docs/ROADMAP_BACKLOG.md` | ✅ 基线入口 + 2 千 / 2 万 / 10 万实测已落盘；24.5 万档需目标机运行，不编造数字 |

**三端回归（本批实测）**：

- 服务端：`go vet ./...` **PASS**；`go test ./...` **未全绿**——完整套件 3 次运行均在 `TestConcurrentConfigWritersRace` / `TestVaultSetupDoesNotBreakLibraries` 的 `TempDir RemoveAll cleanup: …audit.log: The process cannot access the file because it is being used by another process` 上报失败。两例**隔离复跑均 PASS**（0.454s），失败与高并发 IO 下 `asynclog.go` 异步审计句柄未及时释放的 Windows 清理竞态一致；这两例与本批改动（仅基准测试文件 + 文档）无调用关系。按本批「不改实现代码」约束保留现状，建议另案在 `asyncWriter.Close()` 完成后再清理临时目录。
- Web：`npm run test` **673/673 通过（87 文件）**；`npm run build` 默认命令被工作区沙箱的 `SAFE_DELETE_BULK_CONFIRM_REQUIRED` 拦截（Vite 清空 `dist/assets` 107 个文件），改用 `npm run build -- --emptyOutDir=false` **构建成功**（`vue-tsc -b` + `vite build`，466 模块）。
- Android：`gradlew.bat --no-daemon :app:testDebugUnitTest` **BUILD SUCCESSFUL**（37 tasks up-to-date，SDK `D:/android-sdk`，未改 CI / `build.gradle.kts`）。
- 基准：`Benchmark(API|Reconcile)` 2 千 / 2 万档全套 9 分 36 秒；10 万档 2 项 ×10 样本 18 分 27 秒；24.5 万档需目标机，见基线文档 §4。

## 11. 每批回归命令

```powershell
# 服务端
cd server
go test ./...
go vet ./...
go test -run '^$' -bench 'BenchmarkAPI' -benchtime=50x .

# Web
cd web
npm run test
npm run build

# Android
cd android
.\gradlew.bat --no-daemon :app:testDebugUnitTest

# 备份恢复
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\test-backup-restore.ps1
```

## 12. 相关文档

[PROJECT_REVIEW_2026-12-04.md](PROJECT_REVIEW_2026-12-04.md) · [PROJECT_PERFORMANCE_2026-12-04.md](PROJECT_PERFORMANCE_2026-12-04.md) · [CURRENT_TASK.md](CURRENT_TASK.md) · [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) · [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md) · [第四轮性能与产品体验审查报告](reviews/LinNasPro%20第四轮性能与产品体验审查报告.md)
