# LinNasPro 渐进靠拢方案（不重写）· v2（核对完成 + 性能优先）

> 编写日期：2026-12-22（v2：补齐 9 项未核对项，按「优化性能、不影响性能」重排优先级）
> 代码基线：HEAD `122f390c`（server 2.0.36 / web 2.5.97 / android 2.4.120 vc331）；工作区当时有 161 项未提交改动（含 `server/ui/dist` 重建的 67 删 67 增、三端源码约 20 处）
> 测试基线（本地实测）：`go test ./...` 全绿（37.8s）；Web Vitest 130 文件 / 1003 例全绿；Android 未在本机跑（由 CI `android-ci.yml` 覆盖）
> 关联文档：[REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)、[MIGRATION_MATRIX.md](MIGRATION_MATRIX.md)、[TLS.md](TLS.md)、[PERF_BASELINE_2026-12.md](PERF_BASELINE_2026-12.md)

---

## 0. 总原则（v2 调整）

1. **性能是一等验收指标**：每一阶段必须「性能中性或更好」，不允许以结构整理为由拖慢请求路径、启动或写盘。验收必须带性能门禁（见 §5）。
2. **只动内部边界，不改用户可见行为**；对外 API 只增不删，旧端点保留兼容别名至少一个版本。
3. **每阶段独立可合并、可回滚**，不跨阶段共享未完成依赖。
4. **先样板后铺开**：每阶段先挑影响面最小的对象做成样板 + 测试，再批量迁移。
5. **护栏棘轮只降不增**；结构性改动完成后下调对应上限。

---

## 1. 核对结果总览（9 项未核对项全部给出结论）

| # | 核对项 | 结论 | 关键事实 |
|---|---|---|---|
| 1 | 恢复侧与清单一致性 | ✅ 自洽，但**两份清单已漂移** | `backup_restore.go`（`-restore-backup`）：解压到临时目录 → 按 manifest 逐文件校验 size+SHA256 → 原子 rename；`restore-data.ps1`：用 `linnas-state.ps1` 的 `Test-LinnasStatePath` 校验白名单 + SHA256 + 文件数；两边都自洽，**但 Go 的 `backupStateFiles`(13 项) 与 PS 的 `linnas-state.ps1`(21+项) 是两套独立清单**，且都漏掉收藏/合集/设备/通知/tasks/vault_* 等约 13 个文件 |
| 2 | CI 实际 job | ✅ 已有性能门禁与 token 校验 | `ci.yml`：go-windows（test+vet+build）、**perf-gate**（`LINNAS_PERF_GATE=1 TestPerfThresholds`）、go-race（ubuntu build）、**design-tokens**（跑 `gen-tokens.mjs` 后 `git diff --exit-code`）、web-build、vuln-scan、android-emulator；`android-ci.yml`：单测+lint+assembleDebug+Roborazzi+截图 diff；`release.yml`：tag 触发发布 |
| 3 | `withToken` / `authorize` 全部分支 | ⚠️ **三级 Access 不够用** | 凭据链：X-Token > Cookie（仅 GET/HEAD）> `?token=`（兼容）> 配对码升级；全局口令过期检查；`MustChangePassword` 门；`authorize` 内还有：禁用用户拒绝、admin 全通、viewer 写拒绝（仅放行 auth 与 vault unlock/lock）、**账号私有数据对所有角色放行**（password/alerts ack/space read/playback/collections/favorites/favfolders）、admin-only 前缀与路径、`nonAdminAllowed`（路径白名单+前缀白名单，未知拒绝）。方案需为 `apiRoute` 增加访问类别（如 `private-data` / `adminOnly` / `fileWrite`）或直接挂 policy，且白名单本身是第二个真源 |
| 4 | 35 处 `os.WriteFile` 分类 | ✅ 约 24 处于状态保存，11 处非状态 | 状态 store：alerts/auth(users+lockouts+sessions)/backup_core/backup_prefs/collections/devices/favfolders/favorites/inbox/notifications/organize(规则+jobs)/patrol/playback/profiles/setup/shares/tasks/tools/vault_series/vault_task/vault.json；非状态：autostart 脚本、hotspot 脚本、tls 证书、trash `.meta`、upload complete 记录、vault_legacy_key、subtitle 临时、restore report 等。`config.go` 已用 tmp+rename（不含 WriteFile）。`playback`/`tasks`/`vault_task` 已有 2 秒级节流 `saveLocked(force)` |
| 5 | `tasks.go` 与 `vault_task.go` 投影关系 | ✅ | `tasks.json` 是统一任务中心（上传/下载/相册备份），vault 任务**数据仍在 `vault_tasks.json`**，只在 snapshot/list 时用 `vaultTaskAsTask` 投影进任务中心；两者都有 2 秒节流；`vaultTask` 重启时 running → pending 续跑 |
| 6 | `space_events.go` SSE 语义 | ✅ 只有 125 行 | 订阅先于读取最新序号（避免 catchup 与推送之间漏事件）；按 `owner` 过滤；每连接带 catchup 事件；20s 心跳；channel 缓冲 32；`tasks.go` 复用同款 broker 模式但独立实现 |
| 7 | 168 文件依赖图 | ⚠️ 强耦合，**没有零依赖文件** | 用 `go/parser` 做文件级近似（标识符匹配，非类型精确）：被依赖最多的是 `main.go`、`api.go`、`webdav.go`(误报多)、`config.go`、`vault.go`、`store.go`、`session.go`；低出度叶子：`datadir.go`、`iolimit.go`、`util.go`、`logrotate.go`、`schema_migrations.go`、`asynclog.go`、`pagination.go` 等；`store.go`(30+ 文件依赖) 与 auth 域(27+) 拆分风险高 → Phase 5 只挪小工具包/新包，不强拆核心 |
| 8 | 客户端本地持久化与重复逻辑 | ✅ | Web 统一走 `lib/safeStorage.ts`（`lsGet/lsSet/lsRemove`，4 个文件导入）；Android 有 13 个 `*Store/*Prefs/Offline*` 本地存储；**真正的重复逻辑**：上传引擎（Web `lib/uploader` vs Android `ClientUpload/UploadService/UploadQueuePolicy/TransferStore`）、播放进度策略（Web `playerKit` vs Android `PlaybackProgressPolicy`）、格式化（Web `format.ts` vs Android `FileTabFormat/TransferFormat`）、速度计（Web `speedmeter` vs Android `SpeedMeter`）。**主题 token 单一来源已完成**：`design/tokens.json` + `scripts/gen-tokens.mjs` 生成 `colors.xml`/`tokens.css`/`LinNasComposeTheme.kt`，CI design-tokens job 校验 diff |
| 9 | 测试/性能基线 | ✅ 绿；Android 未本地跑 | `go test ./...` 全绿（37.8s）；Vitest 130 文件 / 1003 例全绿；现有性能门禁：服务端 `perf_gate_test.go`（`LINNAS_PERF_GATE=1`，search 宽查询 P95 门禁 30ms/目标 25ms，overview P95 门禁 3ms）；Web `e2e/performance.spec.ts`（400 项滚动均帧 <40ms、p95 <80ms、断点溢出、对比度）；Android `PerfBudgetTest` |

---

## 2. 现状基线（已实测）

| 指标 | 实测值 |
|---|---|
| 服务端非测试 Go 文件 | 168 个，56,180 行，全部 `package main` |
| 路由声明 | `routes.go` 275 条 `apiRoute{Method, Path, Access, Handler}`；Access 仅用于声明/回归测试，鉴权仍走 `withToken`/`authorize` |
| JSON 状态文件 | 约 26 个 + audit.log / linnas.log / quality-usage.log / organize journal |
| 状态写入 | 非测试代码 35 处 `os.WriteFile(`、51 处 `os.Rename(`；无公共原子写 helper（只有 `vault_session_persist.go:writeFile0600Atomic`） |
| 备份覆盖 | Go `backupStateFiles` 13 项；PS `linnas-state.ps1` 21 文件 + 3 通配 + vault/** + space/files/**；两者均漏收藏/合集/设备/通知/tasks/vault_* 等约 13 个状态文件 |
| SQLite | `index.db`、`space.db` 独立，已有 `schema_migrations` 框架 |
| 统一任务中心 | `tasks.go`（tasks.json + `/api/tasks/stream` SSE；vault 为投影） |
| SSE | `space_events.go`、`tasks.go` 两处 |
| TLS | 已有自签+TOFU（opt-in，`tlsEnabled`，端口 52782，`/api/server/tls*`） |
| 护栏测试 | Android 39 个 `*GuardTest*`；Web 14 个 guard 测试；服务端 9 个 guard/split |
| 契约 / 模块 | 无 OpenAPI；Android `settings.gradle.kts` 仅 `include(":app")` |
| 设计 token | 已单一来源（`design/tokens.json` → `scripts/gen-tokens.mjs`，CI 校验） |
| 工作区 | 161 项未提交（含 `server/ui/dist` 重建） |

---

## 3. 阶段计划（按「性能优先」重排）

### Phase 0 — 基线冻结 + 性能基线（约 0.5 天，无行为变化）

- 处理工作区 161 项未提交改动（提交/暂存/切分支），保证基线干净。
- 新增 `scripts/arch-baseline.ps1`：输出 §2 全部指标（文件/行数/路由/状态文件/WriteFile/护栏/模块数）。
- 跑一次性能基线并存档：`LINNAS_PERF_GATE=1 go test -run '^TestPerfThresholds$' -v -count=1 .`、`go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x -count=1 .`（2 千/2 万档）、Web `npx playwright test e2e/performance.spec.ts`。
- 校正 AGENTS.md / ARCHITECTURE.md 的过时版本号（写 2.0.17 等，实际 2.0.36 / 2.5.97 / 2.4.120）。

**验收**：基线脚本可复跑；性能基线数字落盘；文档口径一致。

---

### Phase 1 — 状态持久化收口（P0，含性能优化项）

**1a. 统一原子写（按热度分级，绝不拖慢热路径）**

- `server/statefile.go` 提供两级 API：
  - `saveCriticalJSON(path, v)`：临时文件 → **fsync** → rename → 目录 fsync，0600。仅用于 `config/users/sessions/shares/vault.json/backup_prefs/setup/...` 这类冷路径、低频、安全敏感状态。
  - `saveHotJSON(path, v)`：临时文件 → rename（**不加 fsync**），保留调用方已有节流。用于 `tasks.json`、`vault_tasks.json`、`playback.json` 这类高频写。
- 逐个替换 §1-#4 列出的 ~24 处状态 store；11 处非状态 `os.WriteFile` 不进替换白名单。加守卫测试：状态保存点不得出现裸 `os.WriteFile`（白名单列出非状态点）。

**1b. 热状态写入优化（性能收益，一并做）**

- `tasks.go:246`、`vault_task.go`、`playback.go` 等热路径的 `json.MarshalIndent` 改为 `json.Marshal`（去掉缩进：省 CPU、缩小写盘量，文件仍可读）。
- 合并写：内存 `dirty` 标记 + 单写协程（或保留现有 2 秒节流 + 进程退出 `flush()`），**禁止在 HTTP 请求 goroutine 内同步序列化+写全量 JSON**。
- 上限保护：`tasks.json` / `vault_tasks.json` 保留最近 N 条终态任务的既有策略（若现有已修剪则核对一次）。

**1c. 单一状态清单（修数据丢失 + 去掉重复）**

- 新增 `server/state_manifest.go`：`{Name, Sensitive, InBackup, Hot}` 一条记录一个文件；`backupStateFiles` 从它派生。
- 把漏掉的 13 个文件（favorites/favfolders/collections/devices/notifications/tasks/vault_series/vault_tasks/vault-sessions/backup_history/backup_prefs/setup/lockouts）纳入备份；同步 `linnas-state.ps1` 与 `DATA_BACKUP.md`；加测试保证两份清单集合一致。
- 恢复侧核对已做（§1-#1），补一次真实恢复演练作为验收。

**性能验收**
- 基准：与 Phase 0 性能基线对比，search/overview P95 不退化；`tasks.json` 写盘耗时/大小不高于改造前（compact JSON 应更优）。
- 不允许任何热路径（upload complete、playback set、task 更新）出现新增 fsync。

**不做**：不迁单 SQLite；`schemaVersion` 只留钩子。

---

### Phase 2 — 路由权限单轨化（P0–P1，安全 + 性能双收益）

**依据**：§1-#3 已确认 `authorize` 存在大量特殊规则，三级 Access 不够。

1. 给 `apiRoute` 增加访问类别：`accessPublic / accessUser / accessPrivate（账号私有数据，含 viewer）/ accessAdmin`，并对少数例外（`/api/users/password`、`/api/alerts/ack`、`/api/vault/unlock|lock`、`/api/space/read`、全局口令过期、MustChangePassword）保留显式规则表。
2. `withToken` 之后直接用**请求方法 + 路径**查一张预构建的 `map`（或 radix 前缀表）得出策略，替代 `authorize` 里 10+ 次 `strings.HasPrefix` 与白名单双份判断 → **每请求更少分配与前缀匹配**，同时消除「新增路由默认放行」风险。
3. 删除 `nonAdminReadPaths/nonAdminWritePaths/...` 手工清单，由路由表派生；`route_test.go` 改为从单一真源生成权限矩阵 `docs/API_PERMISSIONS.md`。
4. 新增未声明类别的路由注册时直接失败（默认拒绝）。

**性能验收**：perf-gate 通过；`/api/ls` 等带鉴权请求基准 P95 不退化（可顺带记录 authorize 耗时对比）。

**回滚**：保留一版旧 `authorize` 开关可退回。

---

### Phase 3 — 长任务接入统一任务中心（P1）

**依据**：§1-#5 已确认 tasks 是统一中心、vault 是投影。

1. 在 `tasks.go` 上抽 `jobRunner`（Start/Status/Cancel/Subscribe），复用现有任务表与 `/api/tasks/stream`，**不新建引擎**。
2. 样板优先选 vault 投影类（已有 2 并发限制 + 终态清理 + 压测，改动最小）：先补「vault 任务详情/取消通过统一任务 API 走」的样板与并发压力测试。
3. 逐个接入：zip_extract → organize → patrol → backup → content → index 对账；原进度轮询端点标 deprecated 保留一版。
4. **性能注意**：新推送走已有的 SSE（每客户端单连接）；任务进度节流沿用 2 秒；不引入额外轮询 goroutine；不把单请求转码塞进任务表。

**验收**：并发/取消 `-race` 无泄漏；重启后状态一致；`/api/tasks/stream` 无额外序列化风暴；perf-gate 通过。

---

### Phase 4 — SSE broker 合并（P1）

**依据**：§1-#6 已确认 space broker 语义。

- 抽共享 broker：必须保留①「先订阅、再读最新序号」防空洞、②按 owner 过滤、③catchup 事件、④20s 心跳、⑤channel 缓冲背压策略；`space_events` 与 `tasks` 共用一个实现，旧端点路径不变。
- 性能：订阅/发布 O(订阅者数) 不变；不引入额外 goroutine 轮询；每条连接不重复 JSON 序列化公共消息（按事件共享 payload）。

**验收**：现有 space SSE 测试与 tasks SSE 测试全过；消息不丢不串账号。

---

### Phase 5 — 服务端模块边界（P2，零运行时开销）

**依据**：§1-#7 依赖图显示强耦合，没有完全独立的文件。

- 只挪/新建真正叶子的包：`internal/statefile`（Phase 1 产物）、`internal/eventbus`（Phase 4 产物）、`internal/datadir`（`datadir.go`）等小工具包；连同测试一起挪，每步跑全量 `go test ./...` + perf-gate。
- `store.go`（vfs 防穿越，被 30+ 文件依赖）与 auth 域（27+）**排在最后且只搬依赖方向清晰的部分**，不强拆。
- 收益是维护性，不是性能；因此优先级低于 Phase 1–4。

---

### Phase 6 — 三端契约与共享层（P2）

**依据**：§1-#8 已确认 token 单一来源已完成，不重复做。

1. 从路由表生成 OpenAPI 草案（先路径/参数级），CI 校验与路由表一致；Web 新代码用生成的 TS 类型（现有 Web 28 个 api 模块、Android 13 个 `Client*.kt` 手写）。
2. Android 先只拆 `:core:network`（API client/类型）与 `:core:designsystem`；不一次性全拆。
3. **可选（靠后）**：上传队列策略、播放进度策略两端重复逻辑做共享（KMP 或生成式），这是维护收益，注意别影响启动耗时与体积。

---

### Phase 7 — 安全默认值（P3，需拍板）

TLS 已有 opt-in（52782 + TOFU）。剩下只是默认值决策与配对页展示指纹；会改变现有默认行为，不在本轮排期。

---

## 4. 性能优化机会（本次核对新发现的、可直接做的收益项）

| 机会 | 现状证据 | 预期收益 | 风险 |
|---|---|---|---|
| 热状态写改用 compact JSON | `tasks.go:246`、`vault_task.go:116` 用 `json.MarshalIndent` 写全量 | 降 CPU、缩写盘量 | 极低（字段不变） |
| 请求 goroutine 不做同步全量序列化 | tasks/vault_task 的 `saveLocked` 在状态变更调用方里直接 Marshal+Write+Rename | 高并发传输时降低请求延迟抖动 | 低（退出时 flush 兜底） |
| 权限查表替代前缀链 | `authorize` 含 10+ 次 `strings.HasPrefix` + 两套白名单 map | 每请求少几次分配/比较；同时去重 | 中（安全规则须逐条对照 §1-#3） |
| 热路径不加 fsync | 现状：部分 tmp+rename，无统一策略 | 避免把 Phase 1 做成性能回退 | 需分级设计（已完成） |
| 不再重复主题 token 工作 | 已由 `gen-tokens.mjs` + CI 校验 | 省工 | — |

**性能红线（每阶段都要过）**
- `LINNAS_PERF_GATE=1 go test -run '^TestPerfThresholds$' -v -count=1 .`：search 宽查询 P95 < 30ms、overview P95 < 3ms（目标线 25ms）。
- 大库基准 `go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x -count=1 .` 对比 Phase 0 基线不退化。
- Web `web/e2e/performance.spec.ts`：400 项滚动均帧 < 40ms、p95 < 80ms、375/768/1440 无横向溢出、对比度达标。
- Android `:app:testDebugUnitTest`（含 `PerfBudgetTest`）。

---

## 5. 对上一轮说法的更正（核对后）

- 「服务端 80 个文件」→ 168 个非测试文件、56,180 行。
- 「路由每条手写 authorize」→ 已有 275 条声明表，问题是双轨且 `Access` 只有三级，不覆盖账号私有/全局配置等规则。
- 「TLS 从零做」→ 已有 opt-in TLS + TOFU，剩默认值决策。
- 「无迁移框架」→ `schema_migrations` 已存在（index.db / space.db）。
- 「无统一任务引擎」→ `tasks.go` 已存在（vault 为投影）。
- 「主题 token 手工同步」→ **已做**：`design/tokens.json` → `gen-tokens.mjs` → 三端产物，CI design-tokens job 校验。
- 「所有写都加 fsync」→ 改为轻重分级，热路径不加。
- 「工作区 5 处改动」→ 161 项（含 dist 重建）。
- 「CI 未核对」→ 已核对：已有 perf-gate、design-tokens、vuln-scan、android-emulator 等 job。

---

## 6. 复核命令（可复跑）

```powershell
# 服务端测试（本地实测 37.8s 全绿）
cd server; go test ./...
# 性能门禁
$env:LINNAS_PERF_GATE="1"; go test -run '^TestPerfThresholds$' -v -count=1 .
# Web 单测（本地实测 130 文件 / 1003 例全绿）
cd ..\web; npm run test -- --run
# 规模指标
(Get-ChildItem ..\server\*.go | ? Name -notlike '*_test.go').Count
(Select-String -Path ..\server\routes.go -Pattern '^\s*\{http\.Method').Count
(Get-ChildItem ..\server\*.go | ? Name -notlike '*_test.go' | Select-String 'os\.WriteFile\(').Count
```