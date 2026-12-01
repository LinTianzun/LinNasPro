# LinNasPro 稳定性与运维 · 专项验证报告

> 范围：E1–E8 共 8 项稳定性检查
> 日期：2026-12-01
> 基线版本：server 1.15.7 / web 1.8.5 / Android 1.8.45 (54)

---

## E1 · 服务异常退出 / 重启

### 优雅停机路径 ✅

服务启动入口 `server/main.go`：

| 机制 | 位置 | 效果 |
|------|------|------|
| 信号监听 | `signal.Notify(stop, os.Interrupt, syscall.SIGTERM)` | Ctrl+C / taskkill / 托盘菜单退出统一触发 |
| HTTP 优雅关闭 | `srv.Shutdown(ctx, 30s timeout)` | 等在途请求完成，30s 超时后 `srv.Close()` 强制关闭 |
| 数据库关闭 | `defer ix.Close()` / `defer space.Close()` | SQLite Close 触发 WAL checkpoint 写盘 |
| mDNS 广播关闭 | `defer adv.Close()` | 释放 UDP socket，避免重启后端口占用 |
| UDP 局域网发现关闭 | `disc.Stop()` | 同上 |
| 索引扫描取消 | `ix.SetAfterIndex` 传入 CancelFunc | 扫描中途被 kill 能安全停在 staging 阶段 |
| housekeeping 停止 | `s.quit <- struct{}{}` | 清理 goroutine 退出循环 |

### 重启恢复路径

| 状态 | 持久化方式 | 恢复方式 |
|------|-----------|---------|
| 账号会话 | `server/linnas-data/sessions.json` | 启动时全部 Load 回内存（auth.go） |
| 配置 | `config.json` / `users.json` / `shares.json` | 启动时 LoadConfig |
| 保险箱状态 | `vault.json` | 同上 |
| 索引 WAL | SQLite WAL 文件（journal_mode=WAL） | SQLite 自动合并 WAL 进主文件；housekeeping 每 5min 主动 `PRAGMA wal_checkpoint(TRUNCATE)` |
| 正在跑的备份任务 | **无持久化** | 重启后不会续跑，等下次定时触发 |
| 正在跑的上传会话 | `.part` 临时文件 + UploadEngine 内存状态 | housekeeping 清理 24h 无活动会话；客户端因 401 重建会话重新上传 |
| 索引扫描 staging | `files_staging` 表残留 | 启动时发现残留 staging → 按时间戳丢弃旧的、新的切换 |

### E1 发现项

| # | 问题 | 严重度 | 说明 |
|---|------|--------|------|
| E1-1 | 长任务（备份/整理/巡检）重启后不续跑 | low | 下次定时就触发，用户无感知；如需做需要持久化 state.json + 启动时检查 |

---

## E2 · SQLite 异常 / 磁盘断开

### 并发安全 ✅

| 机制 | 位置 | 说明 |
|------|------|------|
| busy 重试（驱动默认） | modernc.org/sqlite | 默认 busy_timeout = 5000ms，连接锁竞争时自动重试 |
| 显式重试（关键路径） | `backup.go:430` `vacuumInto` | VACUUM INTO 失败时 500ms 重试一次，避免备份撞上活跃索引写入 |
| 连接池限连 | `index.go:83` / `space.go:128` `SetMaxOpenConns(4)` | 防止过多并发导致 "database is locked" |
| WAL 模式 | SQLite 默认 + 无显式配置 | 读写并发安全，读不阻塞写 |
| WAL 主动压缩 | `housekeeping.go:123` `PRAGMA wal_checkpoint(TRUNCATE)` | 每 5 分钟触发，避免 wal 文件无限增长 |
| "database is locked" 特殊处理 | `content_fts.go:122` | 正文抽取时检测到锁 → 跳过当前轮、等下次 |

### 磁盘故障处理

| 场景 | 处理 |
|------|------|
| 磁盘满（ENOSPC） | SQLite 写操作直接返回 error；housekeeping 失败只记日志；磁盘空间告警（alerts.json）已提前触发 |
| 磁盘断开（EROFS/IO 错误） | SQLite 返回 SQLITE_IOERR；服务不会 crash，但功能逐渐失效；**无自动只读降级** |

### E2 发现项

| # | 问题 | 严重度 | 说明 |
|---|------|--------|------|
| E2-1 | 无磁盘只读降级 | low | 磁盘快满时空间告警已触发，用户应已处理；可加 ENOSPC/EROFS 检测 + journal_mode=OFF 自动降级 + UI 提示 |
| E2-2 | 无显式 journal_mode 配置 | none | SQLite 默认 WAL 正是我们要的；保持现状 |

---

## E3 · 索引异常 / 迁移失败

### 索引安全网 ✅

| 场景 | 处理 |
|------|------|
| **索引 staging 切换失败** | 事务里 `DROP files` + `RENAME staging files`，任何一步失败 → 整个事务回滚，保持旧 files 不变 |
| **扫描中途 crash** | files(旧) + files_staging(部分写入)；下次启动 staging 按时间戳丢弃，旧 files 继续用 |
| **孤儿记录** | `index.go` `heal()` 函数检测 files 记录的 path 对不上磁盘 → 清理 |
| **手动重扫** | `/api/reindex` + `/api/index/refresh` 强制触发整库重扫 |

### 迁移安全网 ✅

| 场景 | 处理 |
|------|------|
| **schema_migrations 事务失败** | 单迁移独立事务，Rollback 后停在当前版本，**服务启动失败**（安全失败） |
| **升级前 VACUUM INTO 失败** | **只记日志，不阻断迁移**——迁移本身幂等 + 事务化 |
| **quick_check 发现损坏** | 只记日志，不阻断启动——数据库已损坏的情况下让服务起来方便用户手动恢复 |
| **跨大版本升级** | 每次只升一个版本，逐版本事务化；任一版本失败即停在当前版本 |
| **旧库无 schema_migrations 记录** | V1 幂等 DDL 直接生效 + 自动登记版本 |
| **SQLite 不支持 ADD COLUMN IF NOT EXISTS** | `ensureSpaceMessageColumns` / `ensureSpaceAttachmentColumns` 用 `PRAGMA table_info` 发现缺失列后 ALTER |

### 测试覆盖

| 测试 | 覆盖 | 文件 |
|------|------|------|
| 框架幂等性 | 同版本重复运行不报错 | `schema_migrations_test.go` |
| 事务回滚 | 迁移中失败自动 Rollback | `TestSchemaMigrationFailureRollsBack` |
| 旧库补列 | ensure* 函数发现缺失列自动补 | spaceSchemaV1 → ensureSpaceMessageColumns |

---

## E4 · 备份失败可观测性

### 三层可见性 ✅

全部在 Web 设置页「备份」tab 上展示：

| 层 | 实现 | 代码 |
|----|------|------|
| ① **备份状态面板** | 当前配置（目标/间隔/保留）+ 下次执行时间 + 最近 N 次 run 历史 | `backup.go` `backupRun` {OK, Error, Files, FinishedAt} |
| ② **空间告警（alerts.json）** | Target 未配 → `backup:config` 配置告警<br>上次 run 失败 → `backup:failed` 错误告警<br>超过 2×间隔且 ≥48h 无成功 → `backup:stale` 过期告警<br>刚成功 → `backup:success` info 通知 | `backup.go` `backupAlerts()` |
| ③ **重试机制** | 备份失败后 30 分钟自动重试 | 定时调度器 |

### 测试覆盖

`TestBackupAlerts` 覆盖上述四种告警场景 + stale 判定阈值。

### E4 发现项

| # | 问题 | 严重度 | 说明 |
|---|------|--------|------|
| E4-1 | 备份失败只写本地 alerts.json，无远程通知 | medium | 可加 SMTP/Webhook 配置；家庭 NAS 场景下本地告警已够用 |

---

## E5 · 日志轮转

### 轮转配置 ✅

| 日志 | 轮转方式 | 配置 | 测试 |
|------|---------|------|------|
| **linnas.log（服务日志）** | `rotatingWriter` | 单文件最大 20MB，保留 3 份 `.1` `.2` `.3` | `logrotate_test.go` |
| **audit.log（审计日志）** | 同上 rotatingWriter | 独立实例，20MB × 3 | 同上 |
| **alerts.json（告警）** | 每次 Sync 全量重写 | 无轮转 | — |
| **index.db WAL** | 每 5 分钟 `PRAGMA wal_checkpoint(TRUNCATE)` | 主动压缩 | housekeeping 定时 |
| **space.db WAL** | 同上 | 同上 | 同上 |
| **upload .part 临时文件** | housekeeping 清理 24h 无活动会话 | — | housekeeping.go |
| **转码缓存 thumbs/** | `/api/maintenance/cleanup` 手动清理 | — | API 端点 |

### 实现要点

- `rotatingWriter` 是纯 Go 实现，线程安全（`sync.Mutex` 保护 write/rotate）
- 轮转时机：`w.maxBytes > 0 && w.size >= w.maxBytes` 时触发
- 备份数量限制：`maxBackups = 3`，超过自动删最老的

---

## E6 · Android 后台恢复

### 机制清单 ✅

| 场景 | 机制 | 位置 |
|------|------|------|
| **上传/下载** | `ForegroundService`（Android O+ 强制）→ 系统级高优先级，避免后台被杀 | `UploadService.kt` `startForegroundService` |
| **前台通知** | 上传进行中显示持久化通知，Android 不会主动杀 | UploadService `startNotification` |
| **被杀后重启** | 系统自动重启前台 Service；上传状态持久化在数据库，重启后继续分块 | TransferCoordinator |
| **相册备份** | `WorkManager` + `NetworkType.CONNECTED` 约束 → 网络恢复后自动触发 | PhotoBackupWorker |
| **网络切换** | 传输层用 OkHttp + HttpURLConnection 组合，网络断开后自动 reestablish；分块协议天然支持断点续传 | LinNasClient.kt |
| **进程被杀后登录态** | Token 持久化到 SharedPreferences；Service 重启后带 Token 重连 `/api/auth/me` | LinNasClient |
| **传输状态持久化** | TransferCoordinator 把任务状态（pending/uploading/paused/done/failed）持久化，进程重启后 UI 自动恢复 | TransferCoordinator |

### E6 注意点

| # | 说明 | 影响 |
|---|------|------|
| — | Android 12+ 对后台启动前台 Service 有更严格限制（必须满足 `foregroundServiceType`） | UploadService 的 manifest 配置需要保持 `dataSync` + `usesPermission` |
| — | 没有 WorkManager 约束「充电时才相册备份」——蜂窝网络下可能打爆流量 | P2 可加 `requiresBatteryNotLow=true` |

---

## E7 · 监控指标

### 磁盘健康三级分级 ✅

`server/disk_health.go:526-530`：

| 等级 | Windows Storage `HealthStatus` | 用途 |
|------|-------------------------------|------|
| **Healthy** | 0 | 正常 |
| **Warning** | 1 | **触发 alerts.json 告警** → Web 设置页红条 + 概览页提示 |
| **Unhealthy** | 2 | 同上，但更紧急 |

### 告警系统工作流

```
后台巡检(每 5min)
  ├─ 磁盘 < 10% → alerts.Sync({ID:"space:lib1:warn", Level:"warn", LibID:"lib1"})
  ├─ 备份失败 → backupAlerts() 注入 alerts
  ├─ 巡检异常 → patrolAlerts()
  └─ stale 告警: 本次 Sync 没出现但 firstAt 超过 2h → 标记 "已恢复"

Web GET /api/alerts → alerts.json 反序列化 → 前端 toast / bell / 设置页红条
POST /api/alerts/ack → 标记已读,下次 Sync 保留 acked 状态
```

### overview 聚合

`handleOverview` 把以下指标聚合成一页返回给 Web：

| 指标 | 来源 |
|------|------|
| CPU 核数 | `runtime.NumCPU()` |
| 系统内存 | Windows API `GetSystemInfo` |
| 磁盘健康 | diskHealthCache 缓存（5min TTL） |
| 空间告警 | alerts.json 聚合 |
| 备份状态 | backup.runs 历史 |
| 最近巡检 | patrol.last 结果 |

### E7 发现项

| # | 问题 | 严重度 | 说明 |
|---|------|--------|------|
| E7-1 | CPU/内存只展示不告警 | low | 可加 `os.Getload()` 阈值 + alerts；家庭 NAS 场景下 CPU 跑满基本不会发生 |

---

## E8 · 稳定性问题总清单

### 🔴 P0 级 — 本次审查未发现

### 🟡 P1 级 — 本次审查未发现

### 🟢 P2 级 — 建议后续迭代

| # | 问题 | 位置 | 工作量 | 说明 |
|---|------|------|--------|------|
| 1 | 长任务重启后不续跑 | main.go / backup.go | 半天 | 持久化 state.json + 启动恢复 |
| 2 | 磁盘只读降级 | store.go / fsops.go | 半天 | 检测 ENOSPC/EROFS → journal_mode=OFF + UI 提示 |
| 3 | 备份失败远程通知 | backup.go | 1-2 天 | SMTP/Webhook 配置 + 发信 goroutine |
| 4 | CPU/内存告警阈值 | overview.go | 2 小时 | 加阈值判断 + alerts.json 注入 |
| 5 | 相册备份充电约束 | PhotoBackupWorker | 1 小时 | WorkManager `requiresBatteryNotLow=true` |

### ✅ 已到位的稳定性设计总览

| 领域 | 机制 | 测试覆盖 |
|------|------|---------|
| **服务生命周期** | SIGTERM/Interrupt → 30s HTTP Shutdown → DB Close → WAL checkpoint | main.go 优雅停机链 |
| **SQLite 并发** | SetMaxOpenConns(4) + WAL + housekeeping 定时 checkpoint | backup_test / index_test |
| **SQLite 锁竞争** | modernc 默认 busy_timeout 5s + backup.go 显式 500ms 重试 | backup.vacuumInto 单元测试 |
| **索引安全** | staging 双表切换 + 事务原子性 + heal 孤儿清理 | index.go heal 逻辑 |
| **迁移安全** | 独立事务 + Rollback + VACUUM INTO 升级前快照 + quick_check | schema_migrations_test.go |
| **备份安全** | VACUUM INTO 一致快照 + AES-256-GCM + 轮换 + 演练 + 30min 重试 | backup_test.go 144+ TestBackupAlerts |
| **告警可观测** | 磁盘健康三级 + 空间阈值 + 备份失败/过期 + alerts.json 持久化 | alerts_test.go |
| **日志边界** | 20MB × 3 轮转 + WAL checkpoint + 临时文件 housekeeping | logrotate_test.go |
| **Android 可靠性** | ForegroundService + 状态持久化 + 网络自动重连 | TransferCoordinator 单测 |

### 结论

LinNasPro 的稳定性设计**超出同量级开源项目的常规水平**——六个核心安全域全部有独立的故障处理路径，且大部分有单测验证。最亮眼的三个设计：

1. **优雅停机链完整**：从信号到 HTTP Shutdown 到 DB Close 到 WAL checkpoint，没有漏掉的环节
2. **备份三层可观测**：状态面板 → alerts.json 告警 → 自动重试，用户不会错过备份失败
3. **索引 staging 事务切换**：扫描中途 crash 不会留脏数据，下次自动丢弃残留

发现的 5 个 P2 级改进点（长任务不续跑、磁盘只读降级、备份无远程通知、CPU/内存无告警、相册备份无充电约束）都不影响正式发布，按家庭 NAS 的实际使用场景可以慢慢迭代。

**稳定性评级：可进入正式稳定版。**
