# LinNasPro 第二轮审查修复跟踪

> 依据：[SECOND_REVIEW.md](SECOND_REVIEW.md)
> 核对基线：服务端 1.15.7 / Android 1.8.44（versionCode 53）/ Web 1.8.5
> 核对方式：源码静态核对（未做漏洞利用验证）
> 状态图例：`已修复` / `待处理` / `已确认·推迟` / `已确认·需决策`

## 一、总览

| 编号 | 问题 | 主要位置 | 风险 | 阶段 | 状态 |
|---|---|---|---|---|---|
| 1 | `/api/fs/dirs` 对普通用户开放 | `server/routes.go`、`server/api.go` | P1 | P0 | **已修复（2026-11-30）** |
| 2 | 文件 API 未统一处理符号链接 / junction | `server/store.go`、`server/realpath_windows.go` | P1 | P1 | **已修复（2026-11-30）** |
| 3 | 默认 admin 密码无服务端强制修改 | `server/api.go`、`server/security.go`、`server/setup.go` | P1 | P0 | **已修复（2026-12-01，仅默认 admin 严格模式 + Android 适配）** |
| 4 | 上传会话未绑定创建者（含对话空间） | `server/upload.go`、`server/space.go` | P2 | P1 | **已修复（2026-11-30）** |
| 5 | 移动 / 复制缺少失败回滚与校验 | `server/fsops.go`、`server/trash.go` | P2 | P1 | **已修复（2026-11-30）** |
| 6 | 全量索引扫描长时间持有写事务 | `server/index.go` | P2 | P2 | **已修复（2026-11-30）** |
| 7 | SQLite 无版本化迁移 | `server/index.go`、`server/space.go` | P2 | P2 | **已修复（2026-11-30）** |
| 8 | Android 现代化仍处过渡期 | `MainActivity.kt`、`PlayerActivity.kt`、`LinNasClient.kt` | P2 | P2 | 待处理 |
| 9 | Android 所有 API 请求把 Token 放进 URL | `android/.../LinNasClient.kt` | P2 | P1 | **已修复（2026-11-30）** |
| 10 | 上传任务以文件名为主键 | `android/.../upload/UploadService.kt` | P2 | P1 | **已修复（2026-11-30）** |
| 11 | 上传 / 下载队列退出竞态 | `UploadService.kt`、`TransferService.kt` | P2 | P1 | **已修复（2026-11-30）** |
| 12 | 三端 API 契约人工维护 | `web/src/api/modules/*`、Android `JSONObject` | P2 | P2 | **部分修复（2026-12-01，路径级契约测试）** |
| 13 | Web Token 存 localStorage | `web/src/stores/auth.ts` | P2 | P2 | **已缓解（2026-12-01，CSP；Token 存储方案待决策）** |
| 14 | 全局轮询无 in-flight / 取消 | `web/src/stores/app.ts` | P3 | P3 | **已修复（2026-12-01）** |
| 15 | 对话空间 SSE 订阅竞态 | `server/space_events.go` | P2 | P1 | **已修复（2026-11-30）** |
| 16 | HTTP 明文与 `usesCleartextTraffic` | `server/main.go`、`AndroidManifest.xml` | P1（条件性） | P0 | **已修复（2026-12-01，文档 / 提示）** |

### 报告遗漏（新增）

| 编号 | 问题 | 主要位置 | 风险 | 状态 |
|---|---|---|---|---|
| N1 | `/api/settings` GET 向 user/viewer 返回服务器绝对路径 | `server/settings.go` | P3 | **已修复（2026-12-01）** |
| N2 | `/api/system/open` 对 user 开放 | `server/routes.go`、`server/api.go` | P3 | **已修复（2026-12-01）** |
| N3 | `/api/reindex`、`/api/index/refresh` 对 user 开放 | `server/routes.go` | P3 | **已修复（2026-12-01）** |
| N4 | 对话空间上传会话 Owner 未校验 | `server/space.go`、`server/upload.go` | P2 | 已修复（并入 #4，2026-11-30） |
| N5 | Web 5 MiB / 服务端 16 MiB 分块常量缺文档 | `web/src/api/modules/upload.ts`、`server/upload.go` | P3 | **已修复（2026-12-01，并入 #12 文档）** |

## 二、分批计划

### 批次 1（已交付）：问题 1
- 修改：`server/routes.go`（`accessAdmin`）、`server/api.go`（移出 `nonAdminReadPaths`）、`server/authorize_test.go`（角色矩阵 + HTTP 层 401/403/200）、`server/README.md`（标注仅管理员）。
- 验证：`go test ./... -count=1` 通过；`go vet ./...` 通过；`go build` 通过。
- 兼容性：接口路径与响应结构不变；Web / Android 的 `fs/dirs` 调用点均在管理员流程。回滚：单提交 `git revert`，无数据变更。

### 批次 2（已交付）：问题 2 + 5
- 修改：`server/store.go`（`Resolve` 增加真实路径复核、隐藏临时前缀）、`server/realpath_windows.go`（句柄级真实路径与 reparse point 判断）、`server/fsops.go`（`copyVerified` / `scanTree`、拒绝链接、临时目标校验后改名）、`server/trash.go`（跨盘移动/恢复复用校验复制）。
- 验证：新增 `server/store_realpath_test.go`、`server/fsops_copy_test.go`；`go test ./... -count=1`、`go vet ./...`、`go build` 全部通过。
- 兼容性：`Resolve` 返回的仍是词法路径，API 结构与虚拟路径不变；库内链接正常访问，指向库外的链接统一拒绝；库根不存在时保持「不存在」语义。
- 回滚：单提交 revert 即可，无数据迁移。

### 批次 3（已交付）：问题 4（含 N4）+ 15
- 修改：`server/upload.go`（`OwnerKey` 归属键、普通与空间附件会话写入、四个续传接口校验）、`server/space_events.go`（先订阅后读最新序号 + 跳过重复 seq）。
- 验证：新增 `server/space_events_test.go`，`upload_test.go` 增加双账号越权用例；`go test ./... -count=1`、`go vet ./...`、`go build` 全部通过。
- 兼容性：请求/响应结构不变；同一账号的 Web/Android 续传不受影响；开放模式与全局口令模式仍按 `guest` / `name:admin` 归属，行为不变。跨账号持有 uploadId 由「可读可写」变为 404。
- 回滚：单提交 revert；无持久化结构变更（会话仅存内存）。

### 批次 4（已交付）：问题 9 + 10 + 11
- 修改：
  - `android/.../LinNasClient.kt`：`url()` 新增 `withToken`（默认 false），普通 JSON API 只走 `X-Token`；媒体/直链/上传分块/空间附件/zip 保留 `?token=`；`withSession()` 改为会话 token 优先、全局口令兜底。
  - `android/.../upload/UploadService.kt`：`Task` 增加 UUID `id`，进度表与暂停/继续/取消/清理改用 `id`；恢复旧 `upload_tasks_v1` 时补 `id` 并回写；队列退出与启动共用 `schedulerLock`，用 `stopSelf(startId)` 安全停止。
  - `android/.../transfer/TransferService.kt`：worker 结束后在锁内复核队列再退出，`running` 改为实例字段，`stopSelf(startId)` 防误停。
  - `android/.../ui/tabs/TransferTabController.kt`：上传列表视图/测速缓存改按任务 `id` 索引。
  - `android/app/build.gradle.kts`：versionCode 50 / versionName 1.8.41。
- 验证：`.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug` 通过；`release.ps1 -AndroidOnly` 产出 `linNasPro-1.8.41-debug.apk` 与 `android-version.json`。
- 兼容性：服务端接口与鉴权方式不变（服务端本就同时接受 `X-Token` 与 `?token=`）；旧上传任务数据自动迁移，无需用户操作。
- 回滚：单提交 revert；旧客户端连接新服务端、新客户端连接旧服务端均兼容。

### 批次 5（已交付）：问题 6 + 7
- 修改：
  - `server/schema_migrations.go`（新增）：`schema_migrations(version,name,applied_at)` 版本化迁移执行器；每迁移独立事务，失败回滚并记录失败版本；真实升级前 `VACUUM INTO` 备份、升级后 `PRAGMA quick_check(1)`（结果记日志）。
  - `server/index.go`：schema 收敛为 `indexSchemaV1` 并接入迁移；新增 `files_staging` 表；`scanLib` 改为「遍历只写 staging（每 2000 行短事务）→ 末尾短事务切换正式表」，失败保留旧索引并清理 staging。
  - `server/space.go`：schema 收敛为 `spaceSchemaV1` 并接入迁移，`ensureSpace*Columns` 改为接受事务接口。
  - 测试：新增 `server/schema_migrations_test.go`（旧 index/space 库升级、失败回滚）、`index_test.go` 增加 staging 清理用例。
- 验证：`go build ./...`、`go vet ./...`、`go test ./... -count=1` 全部通过。
- 兼容性：数据库表结构与数据不变，只新增 `schema_migrations` / `files_staging` 两张表；旧库首次启动自动登记 v1（幂等 DDL），无需手工迁移；API 无变化。
- 回滚：单提交 revert；新增表不影响旧代码（旧版本会忽略它们）。

### 批次 6（已交付）：问题 12 + 13 + 14、N1–N3、N5
契约、Web 安全与质量收尾。

- 修改：
  - `server/routes.go` + `server/api.go`：`/api/reindex`、`/api/index/refresh`、`/api/system/open` 改为 `accessAdmin`，并从 `nonAdminWritePaths` 移除（N2/N3）。
  - `server/settings.go`：`GET /api/settings` 对非管理员把 `dataDir` / `vaultDir` / `backupTarget` 置空，字段与其余响应不变（N1）。
  - `server/ui_handler.go`：内嵌 Web UI 的 HTML 文档下发 CSP（`script-src 'self'` 等），分享页 / 配对页不受影响（#13 缓解）。
  - `server/api_contract_test.go`（新增）：扫描 Web 与 Android 源码中的 `/api/...` 调用，核对服务端路由（#12 路径级契约）。
  - `web/src/stores/app.ts` + `system.ts` + `space.ts`：轮询增加 in-flight 控制、AbortController、页面隐藏中止、可见 / 网络恢复立即刷新（#14）。
  - `web/src/stores/app.test.ts`（新增）：覆盖不重复发起、结束后继续、stopPolling 中止。
  - `web/src/api/modules/upload.ts` 与 `docs/ARCHITECTURE.md`：修正 Web 5 MiB / 服务端 16 MiB 分块常量的文档说明（N5）。
- 验证：`go build ./...`、`go vet ./...`、`go test ./... -count=1` 通过；`npm run test`（148 项）、`npm run build`、`npm run build:embed` 通过；`go build`（内嵌新 UI）通过。
- 兼容性：所有接口路径与响应结构不变；非管理员仅多了 403（原本对 `/api/system/open` 也由 handler 拒绝）与路径字段置空；管理员 / Android 维护页行为不变。Web 轮询逻辑只影响刷新时机与并发，不改变数据格式。
- 回滚：单提交 revert；无数据库变更、无持久化结构变更。若只需回滚 CSP，可单独移除 `ui_handler.go` 中的 CSP 头。
- 版本：服务端 1.15.6、Web 1.8.5；Android 无改动保持 1.8.41（versionCode 50）。

### 批次 7（已交付）：问题 16
HTTP 明文的部署边界：文档、服务端启动提示与 Android 地址提示。

- 修改：
  - `README.md`、`server/README.md`：新增「部署与安全边界」——仅可信局域网 / Tailscale，公网必须走 HTTPS 反向代理，不要关闭证书校验，首次登录立即改默认密码。
  - `server/main.go`：启动日志增加一行明文 HTTP 安全提示。
  - Android 新增 `domain/NetworkSafety.kt`（公网地址判断纯逻辑）、`NetworkSafetyHint.kt`（非阻断提示视图）；`MainActivity.showManualDialog` 与 `LoginActivity.showSwitchServerSheet` 的地址输入弹层挂载提示，公网 IP / 公网域名时以 `lDanger` 颜色显示，局域网 / Tailscale / `.local` 等不显示。
  - 新增 `NetworkSafetyTest.kt`（私有网段、Tailscale、公网 IPv4/域名、IPv6、空输入）。
  - Android 版本 1.8.43（versionCode 52），`release/linNasPro-1.8.43-debug.apk` 与 `android-version.json` 已生成。
- 验证：`go build ./...`、`go vet ./...`、`go test ./... -count=1` 通过；`.\gradlew.bat --no-daemon :app:testDebugUnitTest` 通过；`release.ps1 -AndroidOnly` 构建成功。
- 兼容性：不改变服务端协议、端口与 Android 连接行为；提示仅显示、不阻断保存 / 连接。仍不内置 TLS，HTTPS 由部署侧反向代理提供。
- 回滚：单提交 revert；Android 回退到 1.8.42（versionCode 51）即可，无数据迁移。

### 批次 8（已交付）：问题 3
默认管理员强制改密：仅默认 admin/admin 严格模式 + Android 适配。

- 修改：
  - `server/api.go`：`withToken` 在 `authorize` 之后检查 `MustChangePassword`；为 true 时仅放行 `/api/auth/me`、`/api/auth/logout`、`/api/users/password`，其余返回 `403 {"error":"请先修改默认密码","code":"password_change_required"}`；新增 `writeErrCode` 与 `passwordChangePathAllowed`。
  - `server/password_guard_test.go`（新增）：默认 admin 被拦 / 白名单放行 / 改密后恢复；普通账号与全局口令模式不受影响。
  - `web/src/components/layout/TopBar.vue`：设置向导页（`/setup`）也自动弹改密弹层（服务端已限制其它接口）。
  - Android：`Models.kt` 的 `LoginResp` / `MeResp` 增加 `mustChangePassword`，`ServerConfig` 持久化标记；`LinNasClient.kt` 解析标记、把 403 code 转为 `PasswordChangeRequiredException`，`login` / `authMe` / `changeMyPassword` / `logout` 同步标记；`MainActivity.kt` 新增强制改密弹层（`onResume` / `loadAfterAuth` / 收到 403 触发），成功后继续加载，也可退出登录。
  - Android 1.8.44（versionCode 53），`release/linNasPro-1.8.44-debug.apk` 与 `android-version.json` 已生成；服务端 1.15.7。
- 验证：`go build ./...`、`go vet ./...`、`go test ./... -count=1` 通过；`npm run test`（148）与 `build:embed` 通过；`.\gradlew.bat --no-daemon :app:testDebugUnitTest` 通过；`release.ps1 -AndroidOnly` 构建成功。
- 兼容性：只影响带 `MustChangePassword` 标记的账号（目前仅默认 `admin/admin`），普通账号、已改密账号与全局口令模式无变化；不修改任何账号密码或标记。旧 Android（≤1.8.43）在默认 admin 未改密时会收到 403 但没有改密入口，需升级到 1.8.44。
- 回滚：单提交 revert；Android 回退到 1.8.43（versionCode 52）；服务端回退后不再拦截。

## 三、变更记录

| 日期 | 批次 | 内容 | 验证 |
|---|---|---|---|
| 2026-11-30 | 批次 1 | `/api/fs/dirs` 收紧为仅管理员；路由与白名单同步；新增角色矩阵与 HTTP 鉴权用例 | `go test ./...`、`go vet ./...`、`go build` 均通过 |
| 2026-11-30 | 批次 2 | 统一真实路径复核（symlink/junction）；移动/复制改为临时目标 + 校验 + 原子改名；复制拒绝链接；回收站跨盘路径复用 | `go test ./...`、`go vet ./...`、`go build` 均通过 |
| 2026-11-30 | 批次 3 | 上传会话绑定创建者（含空间附件）；跨账号续传按 404；SSE 先订阅后读序号并跳过重复事件 | `go test ./...`、`go vet ./...`、`go build` 均通过 |
| 2026-11-30 | 批次 4 | Android 普通 API 改用 `X-Token`；上传任务 UUID 主键并兼容旧数据；上传/下载队列退出竞态修复 | `:app:testDebugUnitTest`、`:app:assembleDebug` 通过；release 产物 1.8.41 (50) 已生成 |
| 2026-11-30 | 批次 5 | 索引扫描改 staging + 短事务切换；index.db / space.db 接入版本化迁移（备份 + 完整性检查 + 旧库升级测试） | `go build ./...`、`go vet ./...`、`go test ./...` 均通过 |
| 2026-12-01 | 批次 6 | 索引维护 / 系统设置页收紧为管理员；settings 绝对路径脱敏；Web UI 增加 CSP；轮询 in-flight / 中止 / 可见性与网络恢复刷新；新增三端路径契约测试与分块常量文档 | `go build/vet/test` 通过；`npm run test`（148）`npm run build` `npm run build:embed` 通过 |
| 2026-12-01 | 批次 7 | HTTP 明文部署边界：README / server README 文档、启动日志提示；Android 手动地址弹层对公网地址显示非阻断明文风险提示；新增 `NetworkSafety` 单测；Android 1.8.43（52） | `go build/vet/test` 通过；`:app:testDebugUnitTest` 通过；`release.ps1 -AndroidOnly` 产出 1.8.43 APK 与版本清单 |
| 2026-12-01 | 批次 8 | 默认 admin 强制改密：服务端仅放行会话/退出/改密，其它接口 `403 password_change_required`；Web 设置向导页先改密；Android 新增强制改密弹层并适配 403；Android 1.8.44（53）、服务端 1.15.7 | `go build/vet/test` 通过；`npm run test`（148）与 `build:embed` 通过；`:app:testDebugUnitTest` 通过；`release.ps1 -AndroidOnly` 产出 1.8.44 APK |

### 独立推进：问题 8
Android 架构迁移（渐进式，不推倒重写），不阻塞上述批次。
