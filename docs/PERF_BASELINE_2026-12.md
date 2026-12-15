# 大库性能基线（2026-12-15）

> 补齐 [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) BL-020 / BL-022 标注「仍缺」的 **24.5 万文件量级索引 / 对账基线入口与中小档实测**：基准框架、可复现命令及 2 千 / 2 万 / 10 万档 P50/P95 已落盘；**24.5 万档仍待目标机实测**。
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

## 4. 24.5 万档：需在目标机运行（本机未跑完）

**本机未执行 24.5 万档**，理由有实测支撑：

- `files=20000` 全套（6 个基准 × 2 档、50 样本）已耗时 **9 分 36 秒**；
- `files=100000` 只跑 2 个基准 × 10 样本，就耗时 **18 分 27 秒**（见 §3）；
- 24.5 万档造数据 / 建索引约为 10 万档的 2.45 倍，且 6 个基准各自建一份库，`b.TempDir()` 需清理约 **147 万**硬链接；按上述实测外推，全套 50 样本将耗时数小时，超出本机可承受窗口。

**因此本文件不填 24.5 万档的 P50/P95，任何数字须由目标机实跑产出。**

在目标机依次运行（文件总数 245,000，每目录 200，共 1,225 个目录；硬链接造数据，实际占用数据量约 1 字节 × 1 份种子）：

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
