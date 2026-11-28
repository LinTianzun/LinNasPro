# LinNasPro 后续优化重构地图（Android / Web 之外）

> 评估日期：2026-11-28 ｜ 基线：Windows 服务端 1.8.6、Android 1.8.16、Web 1.0.0
> 本文是对 `server/`、`scripts/`、`.github/workflows/`、`docs/` 的只读评估，不重复展开 Android 渐进式现代化（Phase A/B）与 Web Vue 3 重构方案，聚焦**还没被覆盖的区域**。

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
| F1 | 服务端功能债（ZIP 安全解压、收集箱、对话空间、异地备份） | P2 | 已有 backlog，建议排在架构底座之后 | 按项评估 |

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
| 7 | `config.json` 非原子写、无锁 | `config_store.go:53-58` 直接 `os.WriteFile`；`Config`（`config.go:15-40`）无互斥量，后台任务与设置接口并发读写 | 用 `SaveJSON` 临时文件 + rename；对运行期可变字段加锁或改为不可变快照 |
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

**建议**：用 OpenAPI / JSON Schema 作为契约源，生成 TS 与 Kotlin DTO（或至少生成类型 + 契约测试）；为 Range 206、分块上传 409 偏移对齐、续播阈值、分享次数耗尽等建立三端共享测试向量；CI 增加 schema 校验，避免服务端字段变更后一端悄悄失效。

### C2｜设计令牌单一来源

**现状**：`web/src/styles/tokens.css` 色值手工取自 `android/.../colors.xml`；Android Phase B 的 `compose/LinNasColors.kt` 又手工映射一遍。

**建议**：维护 `design/tokens.json` 作为唯一来源，生成 `colors.xml`、`tokens.css`、Compose 色板与 DESIGN.md 表格；CI 校验生成物无漂移。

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

### F1｜服务端功能债（不是重构，但同属服务端）

已有 backlog：BL-010 对话空间、BL-011 ZIP 预览与安全解压、BL-012 上传收集箱、BL-016 自动化异地备份。建议排在 C/D 类底座之后：zip 安全解压依赖 S4 的边界统一，对话空间依赖 S2/S3 的状态与任务框架，异地备份依赖 D1 的清单与恢复演练。

---

## 4. 建议落地顺序

| 波次 | 内容 | 目标 | 粗略周期 |
|---|---|---|---|
| **Wave 0：止血** | 第 2 节 9 项 quick fix + 文档版本对齐 + 备份白名单 | 不改架构，先消除确定缺陷 | 0.5–1 天 |
| **Wave 1：底座** | S2 持久化层 → S1 路由/权限声明化 → D1 清单化备份 | 行为 1:1，测试护航，逐域迁移 | 1–2 周 |
| **Wave 2：运行时** | S3 任务框架 → S4 剩余加固 → S6 可观测 → T1 契约/fuzz/CI 门 | 后台任务统一、问题可定位 | 2–4 周 |
| **Wave 3：演进** | S5 FTS5/迁移 → C1/C2 跨端生成 → S7 平台适配 → F1 功能债 | 按需，不必一次做完 | 持续 |

**灰度方式**：用 `LINNAS_DATA` + 独立端口起副实例（仓库已有 `LINNAS_NO_AUTOSTART=1`），配 `-ui-dir` 验证 UI，不影响正在运行的 52700 正式实例。

## 5. 全局验收原则

- 任何重构保持「虚拟路径 → `Config.Resolve` 校验 → 敏感目录过滤 → 角色权限」这条安全链不变；
- `Exclude` / `MediaHide` / 回收站 / 保险箱语义不变；破坏性操作仍需人工确认且走回收站；
- 每波结束 `go test ./...`、`go test -race ./...`、`go vet ./...`、`npm run test`、`npm run build`、`gradlew :app:testDebugUnitTest` 全绿；
- 服务端、Android、Web 版本号继续独立演进，不互相推算；
- 用户可见改动写入 `CHANGELOG.md` 与 `PLAN.md`，当前状态写 `DEVELOPMENT_STATUS.md`。

---

## 6. 相关文档

[ARCHITECTURE.md](ARCHITECTURE.md) · [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) · [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) · [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md) · [DATA_BACKUP.md](../DATA_BACKUP.md)
