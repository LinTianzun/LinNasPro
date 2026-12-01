# LinNasPro 后续优化重构地图（Android / Web 之外）

> 评估日期：2026-11-28（2026-11-30 复核）｜ 基线：Windows 服务端 1.15.2、Android 1.8.36、Web 1.8.1
> 本文是对 `server/`、`scripts/`、`.github/workflows/`、`docs/` 的只读评估，不重复展开 Android 渐进式现代化（Phase A/B）与 Web Vue 3 重构方案，聚焦**还没被覆盖的区域**。
>
> **执行状态（2026-11-30 复核）**：Wave 0 已完成，见文末「Wave 0 执行结果」。第 2 节 9 项中 8 项已修；第 7 项的 `config.json` 原子写已完成、运行期锁仍顺延到 Wave 1/S2。**阶段 A–D 的服务端加固已随 1.10.0–1.12.0 交付**（路由表 `routes.go` + 鉴权校验、日志轮转、请求 ID、缩略图调度、IO 限流、会话哈希、lockouts），但 **Wave 1 的结构性重构（S1–S4：状态持久化层、按域拆文件、路由声明化）尚未开始**。另新增 **X1 身份隔离**（端口 / 发现标识 / 数据目录 / 图标），规范见 [COEXISTENCE.md](COEXISTENCE.md)。

## 0. 一句话结论

现阶段产品功能已经很完整，真正欠账的是**服务端内部结构、状态持久化与工程底座**：

- 服务端 74 个 Go 文件全部平铺在 `package main`，`security.go` 1474 行、`organize.go` 1198 行、`index.go` 1062 行、`content.go` 800 行、`api.go` 762 行；
- 路由注册（`api.go:63-210`）与角色判定（`api.go:313-376`）靠字符串前缀，新增接口容易「默认放行」；
- 十多处 JSON 状态文件各自实现读写，原子性、权限位、schema 版本都不统一；
- 备份白名单（`scripts/backup-data.ps1:40-49`）停留在早期文件集合，新增的会话 / 告警 / 巡检 / 播放进度 / 整理作业**不会被备份**；
- 三端 API 没有单一契约源，版本文档互相矛盾，CI 没有一致性检查。

建议顺序：**先修确定的小洞 → 再做服务端分层与声明式路由/权限 → 然后统一状态持久化与后台任务 → 最后做跨端契约与可观测性**。

---

## 1. 优先级总览

### A. 服务端内部（最高价值）

| ID | 方向 | 优先级 | 主要收益 | 风险 / 成本 |
|---|---|---|---|---|
| S1 | 服务端分层 + 路由/权限声明化 | P1 | 新增接口不再改 `authorize`；权限矩阵可自动生成 | 中（大范围移动文件，需逐域迁移） |
| S2 | 统一 JSON 状态持久化层 | P0 | 消除半写、权限位不一致、备份漏文件 | 小—中（可先包一层，不改调用方） |
| S3 | 后台任务框架（单飞/取消/进度/状态） | P1 | 收敛 7+ 套自造轮子，可统一观测与恢复 | 中 |
| S4 | 安全边界与中间件加固 | P0 | 堵住令牌记录、IP 伪造、默认放行等实际缺口 | 小（多为单点修改） |
| S5 | 索引 / SQLite / 搜索治理 | P2 | 大库查询与 schema 演进可控 | 中—高（需验证 FTS5 支持） |
| S6 | 结构化日志 / 健康细分 / 指标 | P2 | 「重启后还是旧版」类问题可快速定位 | 小—中 |
| S7 | Windows 平台适配层 | P3 | PowerShell / WinRT / 托盘可 mock，为跨平台留口 | 中 |

### B. 数据与工程底座

| ID | 方向 | 优先级 | 主要收益 | 风险 / 成本 |
|---|---|---|---|---|
| D1 | 备份 / 恢复覆盖全部状态 + 恢复演练 | **P0** | 恢复后不丢会话、告警、整理作业、播放进度 | 小 |
| C1 | 跨端 API 契约与共享测试向量 | P1 | 减少三端协议漂移（token、Range、续播、分块） | 中 |
| C2 | 设计令牌单一来源 | P2 | 消除 `colors.xml` → `tokens.css` → Compose 手工同步 | 小 |
| T1 | 测试金字塔与 CI 质量门 | P1 | 路径穿越 fuzz、契约测试、依赖漏洞扫描、版本一致性检查 | 小—中 |
| E1 | 文档 / 版本治理 | P0 | 消除版本号互相矛盾，降低升级误操作 | 小 |
| **X1** | **与上游 LinNAS 的身份隔离（端口 / 发现标识 / 数据目录 / 图标）** | **P0** | 两套系统可同机同网段并存，互不干扰 | 小（常量 + 资源），但需三端成对发布 |
| F1 | 服务端功能债（ZIP 安全解压、收集箱、对话空间、异地备份） | P2 | ZIP 与对话空间已交付；收集箱、异地备份待办 | 按项评估 |

---

## 2. 立即可以修的具体问题（已核对到代码行）

| # | 问题 | 证据 | 建议 |
|---|---|---|---|
| 1 | 备份漏掉新增状态文件 | `scripts/backup-data.ps1:40-49`、`restore-data.ps1:34-43` 白名单只有 8 个文件；缺 `sessions.json`、`alerts.json`、`patrol.json`、`playback.json`、`organize.json`、`organize/jobs.json`、journal、`linnas.log` | 改为「状态清单作为单一来源」，备份脚本从清单枚举；`DATA_BACKUP.md:5` 同步 |
| 2 | 审计日志可能记录令牌 | `security.go:713-714` 把整个 `r.URL.RawQuery` 当 target，`?token=...` 会落盘 | 记录前对 `token` 等参数脱敏 |
| 3 | 客户端 IP 可伪造 | `api.go:378-387` 无条件信任 `X-Forwarded-For`，影响防爆破计数与审计 | 只信任配置的可信代理；否则用 `RemoteAddr` |
| 4 | 全局口令非常量时间比较 | `api.go:295` `got == s.cfg.Token` | 改用 `subtle.ConstantTimeCompare`（文件内已有 `subtleEqual`） |
| 5 | 下载直链不带 token | `web/src/features/media/MediaView.vue:81`、`web/src/features/search/SearchView.vue:102` 用 `location.href = '/api/raw...'`；正确写法见 `web/src/api/modules/files.ts:88` `rawDownloadUrl()` | 两处改为 `rawDownloadUrl()`，否则开启口令后必 401 |
| 6 | 上传 SHA-256 校验「文档有、代码无」 | `server/upload.go` 全文无 `crypto/sha256`；README / PLAN 宣称校验 | 要么补实现（分块摘要 + 完成后校验），要么改文档口径 |
| 7 | `config.json` 非原子写、无锁 | `config_store.go:53-58` 直接 `os.WriteFile`；`Config`（`config.go:15-40`）无互斥量，后台任务与设置接口并发读写 | 原子写已完成；运行期字段加锁 / 不可变快照顺延 Wave 1/S2 |
| 8 | ~~版本文档互相矛盾~~（2026-11-28 已修复） | 曾出现 `RELEASING.md` 写 1.8.5/1.8.15(24)、`ROADMAP_BACKLOG.md` 基线 1.8.4/1.8.11、`README.md` 当前状态写 1.8.4 等漂移；本轮已统一为 1.8.6 / 1.8.16(25) / Web 1.0.0，并补「LinNAS 重构完善版本」说明 | 长期方案：版本号只在代码常量里维护，文档表格由脚本生成 + CI 校验 |
| 9 | 权限靠路径前缀、默认放行 | `api.go:313-376` 用 `strings.HasPrefix` 列举拒绝项；未列举的新 `/api/xxx` 对 `user`/`viewer` 默认可访问 | 改成路由表元数据驱动，未知路由默认拒绝 |

---

## 3. 逐项重构建议

### S1｜服务端分层 + 声明式路由 / 权限

**现状**：`api.go:63-210` 集中注册约 100 条路由；`security.go` 单文件包含 auth、会话、防爆破、审计、分享 store、分享页 HTML 与 20+ handler；`organize.go`、`index.go`、`content.go` 同理混合了领域逻辑、SQL、状态持久化和 HTTP 处理。

**建议**：
1. 先保持 `package main` 不拆 module，按领域拆文件：`auth/`、`share/`、`audit/`、`vault/`、`playback/` 各自 `{types,store,service,handlers}.go`，降低改动风险。
2. 引入路由注册表：`route{method, pattern, handler, role, public, audit}`，`NewServer` 从表生成 mux，`withToken` 从表读权限，取消路径字符串判断。
3. handler 收敛为「解析请求 → 调 domain service → 写响应」，业务规则（如 `organizePlan`、`patrol` 签名比对）不依赖 `http.ResponseWriter`。
4. 由路由表生成权限矩阵测试，替换/扩展现有 `authorize_test.go` 的手工清单。

**验收**：新增一条 `/api/*` 路由若不显式声明角色，CI 测试失败；现有 `go test ./...` / `-race` 全绿。

### S2｜统一状态持久化层

**现状**：`config.json`、`users.json`、`sessions.json`、`shares.json`、`alerts.json`、`patrol.json`、`playback.json`、`organize.json`、`organize/jobs.json`、`vault.json` 各自 `json.MarshalIndent + os.WriteFile`；原子性不一致——`playback.go:63-67` 与 `organize.go:221-225` 用临时文件 + rename，其余多为直接覆盖；权限位 0644/0600 混用；无 schema 版本。

**建议**：实现 `statestore.SaveJSON(path, v, opts)`：临时文件 → `fsync` → `rename` → 目录 `fsync`；敏感文件固定 0600；文档带 `schemaVersion` 与迁移钩子；维护一份 `state.Manifest()` 供备份脚本消费。

**验收**：断电/并发写模拟不产生半 JSON；所有状态文件都在备份 manifest 中；`go vet` 无新增告警。

### S3｜后台任务框架

**现状**：`go func(` 在服务端有 20+ 处；`index.go:249/513/735/928`、`content.go:172`、`patrol.go:534`、`organize.go:1048/1196`、`analysis.go:216`、`housekeeping.go:12` 分别实现单飞、取消、进度轮询与状态持久化，接口形态各不相同。

**建议**：`JobManager.Start(ctx, kind, key, fn)` 提供单飞键、context 取消、进度快照、最近 N 次结果持久化；现有 `/api/storage/patrol/*`、`/api/organize/*`、`/api/content/status` 保留为兼容别名。

**验收**：所有后台任务都能取消、都有统一进度字段、服务重启后能恢复/报告未完成作业；无 goroutine 泄漏（`-race` + 超时测试）。

### S4｜安全边界加固

除第 2 节 quick wins 外，补充：
- 分享页 / WebDAV / raw 下载统一走「凭据 → 虚拟路径 → 敏感目录 → 权限」一条校验链，避免每个 handler 重复 `inVault/inTrash/excluded` 判断（`api.go:555-599` 是典型重复）。
- 给上传、分享访问、登录以外的高频写接口加轻量速率限制；`viewer` 的写操作继续只读。
- Web UI 增加基础 CSP / `X-Content-Type-Options` / `Referrer-Policy`；令牌不再进 URL（短期无法去掉时确保审计脱敏）。

### S5｜索引 / SQLite / 搜索治理

**现状**：`index.go` 1062 行混合扫描、增量更新、对账与 SQL；内容搜索用 `LIKE '%q%'`（`PLAN.md` M16）；无 schema 版本表；`file_sig`、`content`、`storage_snapshots` 随功能逐步加表。

**建议**：`schema_migrations` 表 + 版本化迁移；把 SQL 拆到 repository（files / content / sig / snapshots），`Index` 只做编排；验证 `modernc.org/sqlite` 的 FTS5/trigram 支持后再决定是否替换 `LIKE`；统一 WAL checkpoint 与连接池参数；把重复文件候选、巡检、正文抽取共用的哈希计算抽成带限速的单一服务。

**注意**：保持 `Exclude` 完全隐藏、`MediaHide` 仍可浏览/搜索的语义不变；FTS5 需先做可行性验证。

### S6｜可观测性

**现状**：`api.go:252-259` 用 `log.Printf` 平铺输出；审计日志上限 5000 条且启动读入内存；`/api/health` 只返回 `ok/version/name`。

**建议**：用 `log/slog` 输出结构化日志并带 request ID；`GET /api/health?verbose=1` 细分 DB、索引、ffmpeg、Tailscale、磁盘队列；新增 `/api/metrics`（QPS、P95 延迟、后台队列长度、缓存命中/淘汰）；日志与审计按大小/天数轮转。

### S7｜Windows 平台适配层

**现状**：`disk_health.go` 调 PowerShell、`hotspot.go` 走 WinRT/PowerShell、`autostart.go` 写 VBS、`tray_windows.go` / `tray_other.go` 构建变体、`tailscale.go` 依赖本机安装。

**建议**：抽 `platform` 接口（`DiskHealth`、`Hotspot`、`Autostart`、`Tray`）+ build tag 实现，测试中注入 fake；为将来 ARM / Linux / 真 NAS 迁移留口，但不改变当前单 exe 分发方式。

### D1｜备份 / 恢复完整性

**现状**：备份与恢复脚本白名单只有 8 个文件（第 2 节 #1）；`DATA_BACKUP.md` 描述的范围也停留在早期状态；没有恢复演练的自动化验证；媒体文件与保险箱实际文件仍不在范围（已知限制）。

**建议**：
1. 以 `state.Manifest()` 为单一来源，备份脚本枚举 DataDir 下所有应用状态（含子目录 jsonl），显式排除 `thumbs/`、`transcode/`、`*.part`。
2. `backup formatVersion` 升到 2 并保持向后兼容读取。
3. 把 `scripts/test-backup-restore.ps1` 扩展为「真实状态样本 → 备份 → 破坏 → 恢复 → 逐文件比对」演练，纳入 CI 或本地发布清单。
4. 之后再接 BL-016 的加密 / 保留策略 / 异地备份。

### C1｜跨端 API 契约与共享测试向量

**现状**：Web（`web/src/api/`）、Android（`LinNasProClient.kt`）、server 各自维护 DTO 与协议；续播策略在 `playerKit.ts` 与 `PlaybackProgressPolicy.kt` 各写一遍；分块上传在 `uploader.ts` 与 `UploadService.kt` 各写一遍；下载 URL 靠 query string 携带 token（第 2 节 #5 已暴露问题）。

**已落地（2026-12-01,部分）**：新建 **[design/contracts.json](../design/contracts.json)** 作为续播/分块上传语义的唯一权威描述。其中 `playback.save`（10s/30s）是两端**完全同源**的纯逻辑,以 `sharedVectors.shouldSave` 共享测试向量形式声明 —— Web `playerKit.test.ts` 直接读本文件遍历向量,Android `PlaybackProgressPolicyTest` 镜像同一组(秒→ms 换算),改契约只改 contracts.json 两端测试同步生效。续播 `resume`/`clear` 与分块上传参数在两端**有意分叉**(Android ms + 10s/30s vs Web s + 5s/3s 双源合并;Android 分块服务端下发兜底 16MiB vs Web 固定 5MiB),已作为已知产品决策记录在 contracts.json 的 `divergences` 注释里,避免悄悄漂移。

**建议（剩余）**：用 OpenAPI / JSON Schema 作为 DTO 契约源,生成 TS 与 Kotlin 类型（或至少生成类型 + 契约测试）；为 Range 206、分块上传 409 偏移对齐、分享次数耗尽等建立三端共享测试向量；CI 增加 schema 校验，避免服务端字段变更后一端悄悄失效。

### C2｜设计令牌单一来源【✅ 已完成 2026-12-01】

**现状**：~~`web/src/styles/tokens.css` 色值手工取自 `android/.../colors.xml`；Android Phase B 的 `compose/LinNasColors.kt` 又手工映射一遍~~ → 已收敛为单一来源 [design/tokens.json](../design/tokens.json)。收敛前三端已实际漂移:云白/暖沙/丁香 outline 三处 hex 在 colors.xml / tokens.css / Compose 不一致,且 Compose 只有 6 套主题(落后于 XML/CSS 的 10 套)。

**已落地**：`design/tokens.json` 是唯一来源(10 主题 × 10 语义色 + 语义默认色 + Android 专属图标/遮罩 + Web 静态 token),`scripts/gen-tokens.mjs` 生成 `colors.xml` / `tokens.css` / `compose/LinNasComposeTheme.kt` 三端产物。CI 新增 `design-tokens` job(生成器 + `git diff --exit-code`)挡漂移;`LinNasComposeThemeTest` 断言 10 主题色值/深浅/danger 变体/三处 outline 对齐。改色值一律改 tokens.json 后重跑生成器,勿手改产物。

### T1｜测试金字塔与 CI 质量门

**现状**：CI 有 `go-windows`、`go-race`、`web-build`、`android-emulator` 四个任务；Go / Android / Web 单测数量已相当可观，但缺少契约测试、路径穿越 fuzz、性能基线、依赖漏洞扫描与文档版本一致性检查；`scripts/e2e/smoke.mjs` 只有 4 个场景。

**建议**：
- `store.Resolve` / ZIP（解压落地后）等路径逻辑加 fuzz 测试；
- 权限矩阵从路由表生成（见 S1）；
- 用临时库 + 真实 SQLite 做 index/upload/trash 的集成测试；
- 24.5 万文件场景的性能基准（`go test -bench`）作为回归基线；
- CI 增加 `govulncheck`、`npm audit --omit=dev`、文档版本一致性脚本；
- release workflow 首次打 tag 做一次干跑，确认签名与产物齐全。

### E1｜文档 / 版本治理

**现状**：服务端版本真源是 `server/config.go:9`，Android 是 `build.gradle.kts`，Web 是 `package.json`；但 `RELEASING.md`、`ROADMAP_BACKLOG.md`、`CURRENT_TASK.md`、`README.md` 中的「当前版本」各自停留在不同历史版本（第 2 节 #8）。

**建议**：文档不再手写版本表，改由脚本从三个真源生成；CI 检查 floating 文档与代码版本不一致即失败；`PLAN.md` 定位为历史里程碑，当前状态只看 `DEVELOPMENT_STATUS.md`。

### X1｜与上游 LinNAS 的身份隔离

**现状**：LinNasPro 是 LinNAS 的重构版本，重构期为降低迁移摩擦沿用了上游的一整套标识——默认端口 `52700`、发现端口 `52701`、发现魔数 `LINNAS_DISCOVER`、mDNS 类型 `_linnas._tcp.`、数据目录 `linnas-data`、环境变量 `LINNAS_DATA`、托盘与 Android 图标。单独部署时无感，但两套系统要**同机并存**时这些「沿用」全部变成冲突源（详见 [COEXISTENCE.md](COEXISTENCE.md) §1 的冲突后果表）。

**约束**：任何一侧的安装 / 启动 / 升级 / 卸载 / 自启 / 防火墙放行 / 局域网发现，都不得改变另一侧的可运行状态。出现冲突时改 LinNasPro，不动 LinNAS。

**方案**：把「身份」收敛成一张可核对的表（`COEXISTENCE.md` §3），逐项替换为自己的值：端口 `52780 / 52781`、魔数 `LINNASPRO_DISCOVER`（服务端仍应答旧魔数，保证旧客户端可发现）、mDNS `_linnaspro._tcp.`、数据目录 `linnaspro-data`（旧目录自动沿用，避免升级后「数据丢失」观感）、图标改为琥珀色六边形 / 圆角方块。

**验收**：在已运行 LinNAS 的机器上走一遍 `COEXISTENCE.md` §8 清单；发布检查自动化排在 Wave 2 / T1。

### F1｜服务端功能债（不是重构，但同属服务端）

已有 backlog：BL-010 对话空间（✅ MVP 已完成，后续见 FEATURE_ROADMAP）、BL-011 ZIP 预览与安全解压（✅ 已完成）、BL-012 上传收集箱、BL-016 自动化异地备份。剩余两项建议排在 C/D 类底座之后：异地备份依赖 D1 的清单与恢复演练；收集箱依赖 S4 的边界统一与 BL-023 的限速。

---

## 4. 建议落地顺序

| 波次 | 内容 | 目标 | 粗略周期 |
|---|---|---|---|
| **Wave 0：止血** | 第 2 节 9 项 quick fix + 文档版本对齐 + 备份白名单 + **X1 身份隔离** | 不改架构，先消除确定缺陷与共存冲突 | 0.5–1 天 |
| **Wave 1：底座** | S2 持久化层 → S1 路由/权限声明化 → D1 清单化备份 | 行为 1:1，测试护航，逐域迁移 | 1–2 周 |
| **Wave 2：运行时** | S3 任务框架 → S4 剩余加固 → S6 可观测 → T1 契约/fuzz/CI 门 | 后台任务统一、问题可定位 | 2–4 周 |
| **Wave 3：演进** | S5 FTS5/迁移 → C1/C2 跨端生成 → S7 平台适配 → F1 功能债 | 按需，不必一次做完 | 持续 |

**灰度方式**：用 `LINNASPRO_DATA` + 独立端口起副实例（仓库已有 `LINNAS_NO_AUTOSTART=1`），配 `-ui-dir` 验证 UI，不影响正在运行的正式实例。

## 5. 全局验收原则

- 任何重构保持「虚拟路径 → `Config.Resolve` 校验 → 敏感目录过滤 → 角色权限」这条安全链不变；
- `Exclude` / `MediaHide` / 回收站 / 保险箱语义不变；破坏性操作仍需人工确认且走回收站；
- 每波结束 `go test ./...`、`go test -race ./...`、`go vet ./...`、`npm run test`、`npm run build`、`gradlew :app:testDebugUnitTest` 全绿；
- 服务端、Android、Web 版本号继续独立演进，不互相推算；
- 用户可见改动写入 `CHANGELOG.md` 与 `PLAN.md`，当前状态写 `DEVELOPMENT_STATUS.md`。

---

## 6. Wave 0 执行结果（2026-11-28）

- **备份/恢复**：新增 `scripts/linnas-state.ps1` 作为状态清单唯一来源；`backup-data.ps1` / `restore-data.ps1` 覆盖 sessions / alerts / patrol / playback / organize 规则与作业日志 / 运行日志，格式升 v2 并兼容 v1；`scripts/test-backup-restore.ps1` 扩展为全量状态样本验证，通过。
- **服务端安全**：审计查询串脱敏；`clientIP` 仅信任本机代理转发的 `X-Forwarded-For`；全局口令改 `subtleEqual`；`authorize` 改为白名单默认拒绝，新增接口不显式登记即 403；`user` 不再能改媒体库展示隐藏设置。
- **Web**：媒体/搜索下载改走 `rawDownloadUrl()`；`streamUrl()` 修复已有查询串时重复拼 `?` 导致多用户 token 失效；补 `files.test.ts`。顺带修复 `PlayerModal.vue` 音频全屏引用不存在的 `audioEl`、`TrashView.vue` 未使用声明两处类型检查错误。
- **稳定性/文档**：`config.json` 临时文件 + fsync + rename（0600）；上传口径改为「偏移 + 声明大小校验」；RELEASING / ROADMAP_BACKLOG 版本快照对齐；CHANGELOG / PLAN / DEVELOPMENT_STATUS / CURRENT_TASK 同步。
- **X1 身份隔离**：默认端口 `52700→52780`、发现端口 `52701→52781`、魔数 `LINNAS_DISCOVER→LINNASPRO_DISCOVER`（服务端仍应答旧魔数）、mDNS `_linnas._tcp.→_linnaspro._tcp.`、数据目录 `linnas-data→linnaspro-data`（旧目录自动沿用）、环境变量 `LINNASPRO_DATA`（`LINNAS_DATA` 兜底）；托盘图标与 Android 图标重绘为琥珀色系，与上游蓝色圆形图标区分。规范见 [COEXISTENCE.md](COEXISTENCE.md)。
- **验证**：`go vet ./...` 通过；Web Vitest 42 例与 `npm run build` 通过；备份自测通过；`go test ./...` 除 2 个既有的 WebDAV 符号链接用例外通过（未改动 `webdav.go`，Windows 符号链接环境相关）。
- **未做（顺延）**：配置字段运行期锁（S2）、WebDAV 符号链接用例修复（建议 Wave 2 与 S4 一起处理）、端口占用可操作报错（S6）、共存检查脚本自动化（T1）、`npm run build:embed` 后的 exe 重编译按发布流程执行。

---

## 7. 相关文档

[COEXISTENCE.md](COEXISTENCE.md) · [ARCHITECTURE.md](ARCHITECTURE.md) · [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) · [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) · [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md) · [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md) · [WEB_MODERNIZATION_PLAN.md](WEB_MODERNIZATION_PLAN.md) · [DATA_BACKUP.md](../DATA_BACKUP.md)
