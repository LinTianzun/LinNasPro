# 服务端 2.0 准入门槛

> 更新：2026-12-18。当前服务端 **1.19.0**（权威源 `server/config.go:10` 的 `const Version`）；Android 2.4.87 / vc298、Web 2.5.61。
> 性质：本文是**版本准入判定标准**，不是已排期的承诺，也不要求"性能优化到极致"。它回答一个问题——服务端做到什么程度，可以名正言顺升 2.0。
> 口径来源：本项目 `CHANGELOG.md` 的 2.0 先例、`docs/ROADMAP_BACKLOG.md`、`docs/PROJECT_PERFORMANCE_2026-12-04.md`、`docs/PERF_BASELINE_2026-12.md`、`docs/FEATURE_ROADMAP.md`。每条门槛都附**当前证据**，复核后若已闭环请销账、不要重复排期。

## 0. 结论先行

**服务端 2.0 不由性能分数决定。**

看本项目自己的先例就清楚：`CHANGELOG.md:1248-1250` 记 Android 从 1.10.1 跳到 2.0.0，原文是"没有破坏性变更，功能上承接这一轮弹层改造"；Web 2.0.0 同样是视觉与交互改造。所以本项目的**大版本号 = 里程碑能力包的标记**，不是 SemVer 意义上的 breaking change。

因此服务端 2.0 的准入门槛是三件事：**卸掉一次兼容债 + 清零可宣告"稳定"的欠账 + 一个够格的发布理由**。性能只要达到"可宣告可靠"的线即可，不追求最优。

## 1. 门 1（硬门槛，不满足不发版）

### 1.1 卸载配对码直升级会话的兼容路径 —— ✅ 已完成（2026-12-18，代码与测试落地）

这是文档里**唯一明确点名要留到大版本处理**的破坏性项。

- 证据：`CHANGELOG.md:654` 原文——"≤2.4.27 的老客户端仍走「配对码直接升级成长期会话」的兼容路径（令牌即码值），**建议下个大版本移除该兼容**"。
- 代码位置：`server/api.go:402` 的 `s.auth.AdoptSession(...)`、`server/session.go:125-133`（注释直言"不做随机化"）、`server/p0_hardening_test.go:129-138`（幂等与 `Adopted` 标记断言）。
- 2.0 已做：`AdoptSession` 改为**签发全新随机 token**（`server/session.go:203-259`），会话主键是随机 token 的 sha256，配对码原文不再登记为会话主键；配对码只登记一条 24h 兼容别名（只存 `sha256(code) → 会话 hash`，不存原文，`server/auth_store.go:96-110` 的 `adoptedAliasEntry` / `adoptedSessionTTL`），老客户端（≤2.4.27）在过渡期内继续可用，别名到期后 401 并返回 `code=pair_code_session_expired` 提示重新扫码/升级（`server/api.go:420-425`）；首次签发/别名访问时经响应头 `X-Session-Token` 下发新 token、`X-Session-Upgrade` 提示改走 `/api/pair/claim`（`server/api.go:407-418,431-436`）。
- 迁移与吊销：旧版落盘的 Adopted 会话（主键 = 配对码 hash）在载入时就地迁移成新随机会话主键 + 别名（`server/auth_store.go:279-342`，过期旧会话直接丢弃）；Logout / Revoke / RevokeByIP / Sessions 清理 / SetDisabled / DeleteUser 统一走 `removeSessionLocked` 连带清别名（`server/session.go:67-74`、`server/auth_store.go:606-612,644-648`），别名不能成为绕过吊销的后门。
- 测试：`server/session_adopted_test.go`（随机 token、落盘不含原文、重启持久、24h 硬到期与升级提示、全吊销路径、旧格式迁移/过期丢弃、响应头）、`server/p0_hardening_test.go:117-181`、`server/paircode_test.go:352-407`；`go test ./...` 与 `go vet ./...` 全绿。
- 发布要求：这是破坏性变更，必须在 `CHANGELOG.md` 的 2.0 条目写清兼容性说明（哪些老客户端会受影响、如何升级）。新客户端已走 `/api/pair/claim`，不受影响。

### 1.2 安全欠账：先复核，别照抄 backlog

`docs/ROADMAP_BACKLOG.md:190` 的 BL-023 仍标"部分完成、仍缺 govulncheck 纳入 CI / 分享上传限速 / CSP 评估"。**这句已经过时**——2026-12-17 逐项核对代码后：

| 项 | 真实状态 | 证据 |
|---|---|---|
| govulncheck 纳入 CI | ✅ **已落地** | `.github/workflows/ci.yml:137-141`，`govulncheck ./...` 已是 CI 步骤 |
| CSP 评估 | ✅ **已落地** | `server/ui_handler.go:199-201`（HTML 下发 `uiContentSecurityPolicy`）、`server/security.go:749-761`（分享页 nonce CSP）+ `share_page_xss_test.go` |
| 限流 | ✅ **通用层已落地，需复核专项** | `server/rate_limit.go:38-141` 滑动窗口、`api.go:187` 包住整个 `/api` 子链、`api.go:232` 包住公开链、`inbox.go:689` 匿名上传按 IP 限流 |
| 会话哈希 / 锁定持久化 / 安全头 / XFF 信任策略 / 口令常量时间比较 / 非 admin 白名单默认拒绝 | ✅ 已落地 | `ROADMAP_BACKLOG.md:190` 自身已列"已完成"部分 |

**复核结论（2026-12-18，门 1.2 已补齐并销账）**：

- 通用 IP 限流与上传 chunk 并发/带宽限速原本已存在（`rate_limit.go`、`throttle.go`）。
- 本轮补齐两处缺口：① 分享四条路径 `/api/share/{id}`（含密码校验失败）、`/api/share/{id}/raw`、`/api/share/{id}/ticket`、`/api/sl/{ticket}` 按 `(share id, clientIP)` 60 次/分钟滑动窗口限流：超限 429 + `Retry-After`，被限流记入分享访问日志 `result=rate_limited`，票据兑换被限流不消耗一次性票据（`rate_limit.go` 的 `rateShareTargetMax` / `shareRateLimiterOf` / `allowShareTarget`，`share_audit.go` 的 `shareRateLimited`，`security.go`、`share_ticket.go`）。② 上传控制接口 `init/status/abort` 按 IP 合计 60 次/分钟（chunk/complete 不叠加，仍由 throttle 的并发+带宽覆盖，`rateUploadControlMax` / `uploadControlLimit` / `allowUploadControl`，`api.go:187` 串联）。③ 空间删除消息（单条/批量）、清理对话空间、删除会话成功路径写独立 `AuditEntry`（`audit.go` 新增 `auditActionSpaceDeleteMessage` / `auditActionSpaceCleanup` / `auditActionSpaceDeleteConv` 与 `addAudit`；`space_handlers.go` 的 `handleSpaceDelete` / `handleSpaceCleanup`、`space_conv_handlers.go` 的 `handleSpaceDeleteConversation`）。
- 回归测试：`server/gate12_ratelimit_audit_test.go` 8 项（上传控制限流与恢复、分享密码失败计入限流、raw+ticket 共享额度、票据兑换限流不烧票据、limiter sweep 回收、空间三类删除审计）。
- 文档同步：`docs/ROADMAP_BACKLOG.md` BL-023 已更新为「已完成（2026-12-18 复核）」，`FEATURE_ROADMAP.md:62` 的「删除操作暂无独立审计记录」表述一并按此修订；GATE 中 govulncheck 行号以 `.github/workflows/ci.yml` 实际为准。

> 遗留可调项：上传控制 60 次/IP/分钟对高频状态轮询偏紧、分享 raw 的 Range 拖动按次计数，阈值集中在 `rate_limit.go` 常量可按真机流量调高。

### 1.3 性能验收门禁（当前最大欠账）—— 1.3.1/1.3.2 已交付（2026-12-18），1.3.3 待 Android 真机

`docs/PROJECT_PERFORMANCE_2026-12-04.md` 与 `docs/PERF_BASELINE_2026-12.md` 反复标注"门禁与真机计数待补，不代表全部验收完成"。前一轮性能优化只有文档数字、没有 CI 守门，2.0 一发就可能被后续提交悄悄回退——`ScreenshotBaselineGuardTest` 的由来（`verify` 一直红着没人发现）就是前车之鉴。

必须交付三件：

1. **CI 阈值断言** ✅ 已完成（2026-12-18）：`server/perf_gate_test.go` 的 `TestPerfThresholds`（默认 `go test ./...` 自动 Skip，只有 `LINNAS_PERF_GATE=1` 才跑；造 2 万文件库、预热 1 次、50 样本，对 `/api/search?q=IMG_0` 宽查询与 `/api/overview` 断言 P95）+ 纯判定函数单测 `TestPerfGateEvaluation`；`.github/workflows/ci.yml` 新增 `perf-gate` job 显式设置 `LINNAS_PERF_GATE: "1"` 运行。判定线：search 宽查询 P95 **30ms**（高于已接受基线 25.468ms、低于优化前 34.9–37.1ms；25ms 目标线只打印不 fail），overview P95 **3ms**（基线 0.944ms，能挡住缓存失效回退到 4.92ms）。本机实测：search P50 25.516ms / P95 28.164ms，overview P95 1.025ms，均通过；阈值常量集中在 `server/perf_gate_test.go` 顶部。
2. **24.5 万档目标机实测** ✅ 部分完成（2026-12-18，本机 Ryzen 5 5600X / NVMe SSD / NTFS / go1.27.4）：`BenchmarkReconcile/files=245000 -benchtime=50x` PASS：P50 1853.738ms / P95 2212.835ms（ns/op 1,898,151,466，50 样本，约 9m46s）；`BenchmarkAPIOverview/files=245000 -benchtime=50x` PASS：P50 上报 0µs / P95 1.129ms（ns/op 243,420，50 样本，约 8m28s）；数字与机器信息已回填 `docs/PERF_BASELINE_2026-12.md` §4/§6，硬链接路径生效。`/api/list`、`/api/media` 首屏/深翻页、`/api/search` 的 24.5 万档仍未实测，§4 明确保留「须目标机实跑」，未填推算或编造数字。
3. **Android 真机计数** ⏳ 未做：`StartupTrace.kt` / `PlaybackStats.kt` 埋点已交付，但冷启动、首帧、50 任务 inflate 归零都还只是"代码确认"，无真机数字。

## 2. 门 2（够格门槛，让 2.0 名副其实）

`docs/FEATURE_ROADMAP.md` 里两个大件都还是**设计态未落地**，二选一作为 2.0 的门面：

| 候选 | 首个可交付（P0） | 判断 |
|---|---|---|
| **视频画质增强**（推荐） | T02 统一 profile 模型 → T03 转码参数化 + 缓存 key 扩展 → T04 手动切档 Web/Android / T05 Web 滤镜预览 | 零新增依赖、不碰单 exe、复用 `transcode.go` 的单飞 / 缓存 / Range / seek；AI 超分已拍板不做。风险最低 |
| 外置工具框架与工具生态 | E01 数据层 + 预设库 embed → E02 能力标签闸门 → E03 schema + API → E04 Web 预设库 + 动态表单 | 牵扯"服务端执行命令"红线（C·exec admin 双闸门、默认关），复杂度与审计面更大，建议放 2.x |

**替代方案**：若确实没时间落地能力包，可以明确把 2.0 定位成"**稳定化版本**"——但必须在发布说明里写清楚，不能含糊带过。

## 3. 门 3（不阻塞项，别拿这些拖住 2.0）

以下都是 2.x 的持续优化项，**不作为 2.0 的发布阻塞条件**：

- `/api/search` 宽查询 P95 25.468ms 对 25ms 阈值差 0.47ms——文档已拍板"不为达标而重构，另案"（`PROJECT_PERFORMANCE_2026-12-04.md:115`）。
- 深翻页随 offset 线性增长（2 万档 offset=5000 时 P95 8.020ms vs 首屏 3.345ms）——游标分页另案。
- 高频 JSON 状态的写放大：15+ 处 `saveLocked()` 全量序列化 + 原子替换，`playback` 每 2s 全量重写所有账号进度（`playback_test.go` 自身注释已点出）。
- 复合命中缓存、短 TTL 去重——引入写后一致性风险，排在候选收敛之后。
- `ReconcileAll` 的近线性增长（2 千 P50 19.3ms → 10 万 781.5ms）是**后台路径**，不在请求热路径，不为它重构。

## 4. 性能"够 2.0"的可判定线

满足以下条件即判定"性能维度够 2.0"，不再追加优化：

| 判定项 | 门槛 | 当前状态 |
|---|---|---|
| `/api/search` 宽查询 2 万文件 P95 | ≤ 25ms（25.468ms 按另案接受） | ⚠️ 近似达标，不阻塞 |
| `/api/overview` P95 增长 | 2 千→2 万文件亚线性 | ✅ 已达标（0.568→0.944ms） |
| 24.5 万档索引 / 对账实测 | 目标机数字回填基线 | ✅ 对账与 `/api/overview` 已回填（2026-12-18），其余接口待补测（见 `PERF_BASELINE_2026-12.md` §4.2） |
| CI 关键 P95 阈值断言 | 存在且会 fail | ✅ 已建（`server/perf_gate_test.go` + `ci.yml` 的 `perf-gate` job） |
| Android 冷启动 / 首帧真机计数 | 有真机数字 | ❌ 待补 |

## 5. 发版前必须对齐的版本记录

当前版本号是漂的，发 2.0 时一次性对齐（权威源为 `server/config.go:10`）：

| 位置 | 当前值 | 处理 |
|---|---|---|
| `server/config.go:10` | 2.0.2 | 权威源，2.0.1 发版后因滤镜烧录/字幕修复递增为 2.0.2（已完成 2026-12-18） |
| `README.md:9` | 2.0.2 | 同步为 2.0.2（已完成） |
| `docs/ARCHITECTURE.md:3` | 2.0.2 | 同步为 2.0.2（已完成） |
| `docs/FEATURE_ROADMAP.md:220` | 2.0.2 | 同步为 2.0.2（已完成） |
| `AGENTS.md` 版本表 | 2.0.2 | 同步为 2.0.2（已完成） |
| `PLAN.md` / `RELEASING.md` / `CHANGELOG.md` | — | 已按 `AGENTS.md` 约定同步（2026-12-18） |

服务端与 Android / Web 版本号互不推算，各自独立演进。

## 6. 发布检查清单

- [x] 门 1.1：`AdoptSession` 不再把配对码原文当长期令牌；老客户端兼容 TTL 受限；CHANGELOG 写明破坏性影响（2026-12-18 代码/测试/文档已落地，CHANGELOG 2.0 条目见同日「服务端 2.0 门槛准备」）
- [x] 门 1.2：分享 / 上传专项限速与删除审计复核完成（缺失则补齐，已存在则销账）（2026-12-18）
- [x] 门 1.3.1：CI 关键 P95 阈值断言上线（2026-12-18，`perf_gate_test.go` + `ci.yml` perf-gate job）
- [x] 门 1.3.2：24.5 万档目标机实测数字回填 `PERF_BASELINE_2026-12.md`（2026-12-18 已回填 `ReconcileAll` / `/api/overview`；其余接口仍列 §4.2 待补测）
- [ ] 门 1.3.3：Android 冷启动 / 首帧真机计数入库
- [x] 门 2：画质增强 P0 落地（T02/T03 服务端 + T04 Web/Android 手动切档 + T05 Web 滤镜预览/设置，2026-12-18；T06 服务端滤镜烧录已落地 2.0.2，超分按 Q8 仍为 P2）；审查收口：滤镜映射对齐 Web 预览 + `qualityMappingVersion` 缓存失效、损坏 profiles 恢复重写、usage log 串行化 + 轮转、停用默认档回落 `original`、Web 禁用停用档 / direct 清空滤镜、Android 管线判定与切档状态收口（2026-12-18 2.0.1）
- [x] 版本记录全表对齐（§5）（2026-12-18，服务端 2.0.2 / Web 2.5.63 / Android 2.4.89 vc300）
- [x] `go test ./...` + `go vet ./...` 全绿（2026-12-18）
- [x] 若 UI 有变化：先 `npm run build:embed`（在 `web/` 下），再打包 exe 并落 `release/`；产物校验 PE Subsystem = 2（GUI）（2026-12-18 已执行：`release/linNasPro-server-2.0.1-windows-amd64.exe`，PE Subsystem=2；2.0.0 产物保留）
- [x] 与上游 LinNAS 共存自检：`scripts/check-coexistence.ps1` 通过（端口 / mDNS / 魔数 / 数据目录 / 图标不得回退）（2026-12-18 通过）

## 7. 验收命令（沿用既有口径，不新造指标）

```powershell
cd server
go test ./...
go vet ./...

# 2000 / 20000 档（50 样本，P50/P95）
go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x -count=1 .
# 24.5 万档：目标机运行，结果回填 PERF_BASELINE_2026-12.md
$env:LINNAS_BENCH_HUGE=1
go test -run '^$' -bench 'BenchmarkReconcile/files=245000' -benchtime=50x -count=1 .
```

## 8. 相关文档

[PROJECT_PERFORMANCE_2026-12-04.md](PROJECT_PERFORMANCE_2026-12-04.md) · [PERF_BASELINE_2026-12.md](PERF_BASELINE_2026-12.md) · [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) · [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md) · [VIDEO_QUALITY_ARCHITECTURE.md](VIDEO_QUALITY_ARCHITECTURE.md) · [COEXISTENCE.md](COEXISTENCE.md) · [CHANGELOG.md](../CHANGELOG.md) · [AGENTS.md](../AGENTS.md)
