# 大库性能基线（2026-12-15；2026-12-18 补 24.5 万档对账 / overview 与 CI 门禁）

> 补齐 [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) BL-020 / BL-022 标注「仍缺」的 **24.5 万文件量级索引 / 对账基线入口与中小档实测**：基准框架、可复现命令及 2 千 / 2 万 / 10 万档 P50/P95 已落盘；**24.5 万档的 `ReconcileAll` 与 `/api/overview` 已于 2026-12-18 在本机补测（见 §4）**；**CI 阈值门禁（门 1.3.1）已建立（见 §6）**。
> 本文件只记录**实测**与**可复现命令**；没有跑出来的档位明确标注「需目标机运行」，不填推算或编造数字。

## 1. 口径与环境

| 项 | 值 |
|---|---|
| 提交 | `c3f619e6`（本批只新增基准入口与文档，未改运行时实现） |
| 日期 | 2026-12-15 |
| 机器 | Windows / AMD Ryzen 5 5600X 6-Core |
| 工具链 | `go version go1.27.4 windows/amd64` |
| 样本 | 每档 `-benchtime=50x`，即 50 个请求/迭代，取 P50 / P95；预热一次不计入 |
| 数据 | `server/api_e2e_bench_test.go:benchSeedLibrary` 造真实库并跑生产同款 `scanLib` 扫描建索引；每目录 200 文件，混合图片 / 视频 / 文本 |
| 路线 | `httptest` 真 HTTP 往返，含路由、handler、SQLite、路径校验、JSON+gzip；鉴权用 `withUser` 注入（与数据规模无关） |
| 大库造数据 | `n >= 100000` 时改用**硬链接**指向库外同一份 1 字节种子文件（NTFS / POSIX 均支持，失败自动回退普通写入），避免 24.5 万份独立文件体积；种子在库目录之外，不进索引 |
| 2026-12-18 复测环境 | 同一台机器：AMD Ryzen 5 5600X 6-Core、`go1.27.4 windows/amd64`；项目盘 `E:` 与 `%TEMP%`（造库位置）均在 `CT1000P5SSD8` NVMe SSD、NTFS；24.5 万档走硬链接路径，未回退普通写入（详见 §4） |

**可复现命令**（在仓库根目录）：

```powershell
# 2000 / 20000 档（默认，全套约 9 分 36 秒）
cd server
go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x -count=1 .

# 10 万档（硬链接路径，显式开启）
$env:LINNAS_BENCH_BIG=1
go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x -count=1 .

# 24.5 万档（默认不跑，需在目标机；命令见 §4）
$env:LINNAS_BENCH_HUGE=1
go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x -count=1 .

# CI 性能阈值门禁（门 1.3.1；默认 go test ./... 会 Skip，见 §6）
$env:LINNAS_PERF_GATE=1
go test -run '^TestPerfThresholds$' -v -count=1 .
```

> Bash / CI 写法：`LINNAS_BENCH_HUGE=1 go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x .`

## 2. 实测：2000 / 20000 档

单位毫秒（原始上报为 µs，`ReportMetric` 名 `p50µs` / `p95µs`）。`ns/op` 是 Go 自带的每操作平均耗时，列作交叉校验。

| 接口 / 基准 | 文件数 | P50 | P95 | ns/op | 响应字节 |
|---|---:|---:|---:|---:|---:|
| `/api/list` 目录 200 项 | 2,000 | 3.189 | 18.800 | 7,087,868 | 18,312 |
| `/api/list` 目录 200 项 | 20,000 | 2.052 | 4.138 | 2,238,994 | 18,312 |
| `/api/media` 首屏 image | 2,000 | 2.579 | 4.354 | 2,749,236 | 14,602 |
| `/api/media` 首屏 image | 20,000 | 2.125 | 3.345 | 2,195,968 | 14,602 |
| `/api/media` 深翻页 offset=n/4 | 2,000 | 2.358 | 5.702 | 2,753,518 | 14,602 |
| `/api/media` 深翻页 offset=n/4 | 20,000 | 4.687 | 8.020 | 5,011,182 | 14,602 |
| `/api/search` few（`holiday_000062`） | 2,000 | 1.043 | 2.229 | 1,140,944 | 143 |
| `/api/search` few | 20,000 | 1.012 | 2.253 | 1,187,978 | 143 |
| `/api/search` **many 宽查询**（`IMG_0`，取 500 候选 / 回 100 条） | 2,000 | 10.084 | 12.783 | 10,032,664 | 12,302 |
| `/api/search` **many 宽查询** | 20,000 | 21.945 | **25.468** | 22,349,962 | 12,302 |
| `/api/overview` 首页总览 | 2,000 | <0.001（上报 0µs） | 0.568 | 360,944 | 976 |
| `/api/overview` 首页总览 | 20,000 | <0.001（上报 0µs） | 0.944 | 282,766 | 972 |
| **`ReconcileAll` 全量对账** | 2,000 | 19.340 | 23.457 | 19,445,180 | — |
| **`ReconcileAll` 全量对账** | 20,000 | 190.611 | 221.812 | 193,571,888 | — |

**读表注意事项**

1. `BenchmarkReconcile` 测的是索引已与磁盘一致时的稳态全量对账：`WalkDir` + 逐文件元数据 + 与 DB 差异比对 + 单事务提交，每次迭代调用一次 `ReconcileAll`，`b.ResetTimer()` 后计时，预热一次不计入。
2. 对账耗时随文件数近线性（2000→20000 十倍文件，P50 19.3ms→190.6ms，约 9.9×），这与 `WalkDir` 逐条目读取元数据的实现一致；它是后台/手动触发路径，不在请求热路径上。
3. `/api/overview` 的 P50 被基准上报为 `0µs`（`Microseconds()` 截断到整微秒）。该读数不代表请求真正免耗时，请用 P95 与 `ns/op` 判断，勿直接引用 P50。
4. 首档 `/api/list` 的 P95 18.8ms 与平均值 7.1ms 差异较大：该轮前台同时跑着 Web 测试与服务端全量测试，存在 IO/CPU 争用；`files=20000` 同项 P95 反而只有 4.1ms。数字如实保留，不挑选。
5. 深翻页随 offset 线性增长（20000 档 offset=5000 时 P95 8.0ms vs 首页 3.3ms），与「游标分页另案」的既有结论一致，本批不重构。

## 3. 10 万档：硬链接路径验证

`LINNAS_BENCH_BIG=1` 使用与 24.5 万档**完全相同**的硬链接造数据 helper（`benchWriteSeedFile`）。验证结果见本节，用来确认该造数据方式在 Windows NTFS 上可用、索引与对账在十万级仍能跑通。

`LINNAS_BENCH_BIG=1 go test -run '^$' -bench '(BenchmarkReconcile|BenchmarkAPIOverview)/files=100000' -benchtime=10x -count=1 .`

| 接口 / 基准 | 文件数 | P50 | P95 | ns/op | 响应字节 | 样本 |
|---|---:|---:|---:|---:|---:|---:|
| `/api/overview` | 100,000 | 0.507 | 0.513 | 339,490 | 990 | 10 |
| `ReconcileAll` 全量对账 | 100,000 | 781.538 | 1,125.0 | 915,018,330 | — | 10 |

**结论**：硬链接造数据在 Windows NTFS 上可用，10 万文件（100,500 索引项）建库 + 扫描 + 对账全部跑通；`BenchmarkReconcile` 输出中预热那次对账记「新增/更新 2 项、移除 0 项」，说明索引与磁盘基本一致，计时段测的是稳态对账。

**口径差异**：本档为 `-benchtime=10x`（10 样本，仅验证大库路径可用性），与 §2 的 50 样本口径不同，**不可直接与 §2 的 P95 做严格对比**。该命令两次建库共耗时约 **18 分 27 秒**（日志显示每次 10 万档「造硬链接 + `scanLib` 建索引」约 30–50 秒，其余主要为 `b.TempDir()` 清理 10 万硬链接的开销），这就是 §4 不在本机跑 24.5 万档的直接原因。

对账耗时随规模：2 千 P50 19.3ms → 2 万 190.6ms → 10 万 781.5ms，约随文件数近线性（10 万档每文件成本略降，受目录项缓存与批量事务摊薄影响）；仍属后台路径，不在请求热路径上。

## 4. 24.5 万档：对账与 /api/overview 已补测（2026-12-18），其余接口仍待目标机

2026-12-15 时本机未跑 24.5 万档（`files=20000` 全套 9 分 36 秒、`files=100000` 2 基准 × 10 样本 18 分 27 秒，全套外推数小时）。**2026-12-18 改为只选关键单基准，在同一台本机（Ryzen 5 5600X / NVMe SSD / NTFS）跑完 `BenchmarkReconcile/files=245000` 与 `BenchmarkAPIOverview/files=245000`，各 50 样本，结果如下。**

### 4.1 实测数字（2026-12-18）

单位毫秒（原始上报为 µs，`ReportMetric` 名 `p50µs` / `p95µs`）。`ns/op` 为 Go 自带每操作平均耗时，列作交叉校验。

| 接口 / 基准 | 文件数 | P50 | P95 | ns/op | 响应字节 | 样本 |
|---|---:|---:|---:|---:|---:|---:|
| `/api/overview` 首页总览 | 245,000 | <0.001（上报 0µs） | 1.129 | 243,420 | 993 | 50 |
| **`ReconcileAll` 全量对账** | 245,000 | 1,853.738 | 2,212.835 | 1,898,151,466 | — | 50 |

**机器信息（本次实跑）**：

| 项 | 值 |
|---|---|
| 日期 | 2026-12-18 |
| 机器 | Windows / AMD Ryzen 5 5600X 6-Core（6 核 12 线程） |
| 工具链 | `go version go1.27.4 windows/amd64` |
| 磁盘与文件系统 | 项目盘 `E:` 与 `%TEMP%`（`b.TempDir()` 造库位置）均在 `CT1000P5SSD8` NVMe SSD，**NTFS** |
| 造数据路径 | `n >= 100000` 走**硬链接**（`benchWriteSeedFile`），日志与索引项数正常，**未回退普通写入** |
| 索引规模 | 246,225 项（245,000 文件 + 1,225 个目录） |
| 样本口径 | `-benchtime=50x -count=1`，50 个请求 / 迭代，预热不计入；与 §2 同口径 |

**命令与耗时**（在 `server/` 下；`go test` 对子基准会先执行一轮 `N=1` 的发现轮，日志可见两次完整造库 + 建索引，正式 50x 采样前预热不计入）：

```powershell
$env:LINNAS_BENCH_HUGE=1
go test -run '^$' -bench 'BenchmarkReconcile/files=245000' -benchtime=50x -count=1 .
# → 50 samples, 1898151466 ns/op, 1853738 p50µs, 2212835 p95µs；go test 583.514s（约 9 分 44 秒），PASS

go test -run '^$' -bench 'BenchmarkAPIOverview/files=245000' -benchtime=50x -count=1 .
# → 50 samples, 243420 ns/op, 0 p50µs, 1129 p95µs, 993.0 resp-B；go test 507.027s（约 8 分 27 秒），PASS
```

**读表**：

- 对账随规模仍近线性：2 千 P50 19.3ms → 2 万 190.6ms → 10 万 781.5ms → 24.5 万 1,853.7ms（24.5 万相对 2 万 12.25× 文件，P50 9.7×）；它是后台 / 手动路径，不在请求热路径，不为它重构。
- `/api/overview` 2 万→24.5 万文件（12.25×）P95 0.944ms → 1.129ms（1.2×），仍亚线性，符合 §6 目标；P50 仍因微秒截断上报 0µs，勿单独引用。
- 单基准墙钟约 8–10 分钟，主要耗在两轮造库 / 建索引与 `b.TempDir()` 清理 24.5 万硬链接；**6 个基准 × 50 样本的全套仍预计数小时，本次未跑**。

### 4.2 尚未补测的 24.5 万档

`/api/list`、`/api/media` 首屏 / 深翻页、`/api/search`（few / many）在 24.5 万档**仍未实测**，须在目标机按下面命令跑完整套后回填，**不填推算或编造数字**：

```powershell
cd server
$env:LINNAS_BENCH_HUGE=1
go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x -count=1 .
```

只跑对账档（更快拿到关键数字）：

```powershell
cd server
$env:LINNAS_BENCH_HUGE=1
go test -run '^$' -bench 'BenchmarkReconcile/files=245000' -benchtime=50x -count=1 .
```

建议把输出贴回本文件 §2 的同款表格，并附目标机的 `go version`、CPU、磁盘类型（SSD/HDD）与是否为 NTFS。若目标机 NTFS 不可用，helper 会自动回退到逐文件写入，耗时数字需注明「回退路径」。

## 5. 与性能目标文档的关系

- [PROJECT_PERFORMANCE_2026-12-04.md](PROJECT_PERFORMANCE_2026-12-04.md) §6 的目标与 §6.1 实达复核。
- 本批未改任何运行时实现代码（`server/index_agg.go`、`server/api_index.go` 仅审读），不因数字接近阈值而重构。

## 6. CI 性能阈值门禁（门 1.3.1，2026-12-18 上线）

把「已有 2 万档基准」变成 CI 可判定指标：**不再只上报 P50/P95，P95 超阈值即 fail**。

- **实现位置**：`server/perf_gate_test.go`
  - `TestPerfThresholds`：造一份 2 万文件真实库（复用 `server/api_e2e_bench_test.go` 的 `benchSeedLibrary` / `benchRoutes` / `benchGet` / `percentile`），对 `/api/search?q=IMG_0`（宽查询 `many`）与 `/api/overview` 各预热一次、采样 50 次取 P95，与阈值比较；失败信息含实测 P95、阈值、P50、样本数与阈值来源文档。
  - `TestPerfGateEvaluation`：纯判定函数 `perfGateCheckP95` 的合成样本单测，默认 `go test ./...` 即覆盖「超阈值必 fail」。
- **阈值常量**（集中在 `server/perf_gate_test.go` 顶部，来源见常量注释）：

| 门禁项 | 判定线（fail） | 目标线 / 文档依据 |
|---|---:|---|
| `/api/search` 宽查询 2 万档 P95 | **30ms** | `PROJECT_PERFORMANCE_2026-12-04.md` §6 目标 `<25ms`；§6.1 实测 25.468ms 已拍板「另案、不重构」，`SERVER_2_0_GATE.md` §3/§4 写明「25.468ms 按另案接受、不阻塞」。判定线取 30ms：高于已接受基线并留 CI 噪声余量，同时低于优化前 34.9–37.1ms（回归即 fail）。25ms 目标线仅在日志打印、不判 fail。 |
| `/api/overview` 2 万档 P95 | **3ms** | §6 目标「不随文件数线性增长」；§6.1 实测 2 千→2 万 P95 0.568→0.944ms（亚线性，`index_agg.go` 脏标记缓存），缓存上线前第四轮实测 4.92ms。3ms 约为已实测基线的 3 倍，且能挡住缓存失效回退到 4.92ms。 |

- **触发方式**：
  - 默认 `go test ./...`（含 `go test -race ./...`、覆盖率步骤）**自动 Skip**（`TestPerfThresholds` 检查 `LINNAS_PERF_GATE=1`），不造 2 万文件库；
  - CI `.github/workflows/ci.yml` 新增 `perf-gate` job（`windows-latest`，与基线 OS 一致），显式设置 `LINNAS_PERF_GATE: "1"` 运行 `go test -run '^TestPerfThresholds$' -v -count=1 .`；
  - 本机复现：`cd server; $env:LINNAS_PERF_GATE=1; go test -run '^TestPerfThresholds$' -v -count=1 .`
- **本机实测（2026-12-18，与 §4 同机，门禁全绿）**：
  - `/api/search` 宽查询 2 万档：P50 **25.516ms**、P95 **28.164ms**（50 样本，响应 12,302B，门禁 30ms **通过**；超 25ms 目标线，按 §6.1 另案）；
  - `/api/overview` 2 万档：P95 **1.025ms**（50 样本，响应 951B，门禁 3ms **通过**）；
  - `TestPerfThresholds` 用时 **14.62s**（`go test` 14.788s；含编译总墙钟约 29s），可放进 CI。
  - 注：本机 28.164ms 较 §2 的 25.468ms 高约 10%，为共享机器并发负载下的噪声；判定线 30ms 即为此留出的余量，首次 CI 实跑后可按 runner 读数校准常量（只改常量与注释，不改采样口径）。
- **本批边界**：未改运行时实现与基准采样语义（只把 `benchSeedLibrary` / `benchRoutes` / `benchWriteSeedFile` 的接收者由 `*testing.B` 放宽为 `testing.TB` 以供测试复用）。
