# 项目整体审查（2026-12-04）

> 基线：服务端 1.18.14 / Android 1.8.92（versionCode 101）/ Web 2.2.2。工作区在 `feat/web-ia-v2` 分支，存在并行会话的未提交改动（服务端 `api.go`/`routes.go`/`config.go`/`security.go`、`server/ui/dist` 资产、多个文档）。
> 性质：原为**只读审查**。2026-12-04 追加：P0 中的 A1/A2/A3 已按 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md) 修复并带单测，下方 §1 保留原始问题记录供追溯。核对方式：三端并行代码扫描 + 逐条回读代码行确认 + 与现有 backlog 文档交叉去重。

## 0. 一句话结论

功能覆盖已经很完整，真正欠账的不是「新功能」，而是**确定性缺陷**（越权、数据丢失、静默吞错）与**工程底座**。建议先修 P0（改动小、收益直接），再决定是否推进服务端 Wave 1。既有路线图（`REFACTOR_OPPORTUNITIES.md` / `ROADMAP_BACKLOG.md` / `FEATURE_ROADMAP.md`）的宏观方向仍然有效，本文只补充它们**没覆盖到**的具体问题。

## 1. P0 — 确定性缺陷（建议优先修）

### 1.1 上传绕过敏感目录过滤（服务端）【✅ 已修 A1】

- 证据：`server/upload.go:290` 的 init 校验只检查 `s.inVault(dirAbs)` 和 `lib.ReadOnly`，未检查 `Excluded` / `inTrash`。
- 对照：`inbox.go:319`、`zip_extract.go:155` 都做了完整校验。
- 后果：被 `Exclude`「完全隐藏」的目录仍可被上传写入，违反 AGENTS.md 的排除语义。
- 建议：抽取统一的「虚拟路径 → `Config.Resolve` → 敏感目录 → 权限」校验链，所有写入口（上传、收集箱、解压、移动/复制）共用；补越权单测。

### 1.2 分享链接可读被隐藏目录（服务端）【✅ 已修 A2】

- 证据：`server/security.go:1554` 的 `shareAbs()` 对目录分享只做 `withinRoot(abs, full)`，`?p=` 指向 `Exclude` 子目录时照常放行；`handleShareRaw:1727` 同样未查。
- 后果：分享者可把 `Exclude` 目录整个分享出去，绕过隐藏语义。
- 建议：目录分享的 `full` 路径补 `ExcludedAbs` / `inTrash` 检查；与 1.1 共用同一条校验链。

### 1.3 保险箱系列迁移静默丢失本地数据（Web）【✅ 已修 A3】

- 证据：`web/src/features/vault/VaultView.vue:272` 的 `migrateLocalSeries()`：当 `series.value.length > 0`（服务端已有系列）时跳过上传，但函数末尾 `:291` 无条件 `localStorage.removeItem(SERIES_KEY)`。
- 后果：升级后服务端已有系列的老用户，本地旧系列被删除且从未上传。
- 建议：迁移前先合并去重（`name` + `paths` 指纹），确认写入成功后再清本地；补「服务端非空 + 本地非空」场景的 E2E。

### 1.4 静默吞错（服务端，5 处）

| 位置 | 被吞的错误 | 风险 |
|---|---|---|
| `server/upload.go:651` | `_, _ = rand.Read(b)` | `uploadId` 是 bearer 凭据，熵失败时可能全零重复 |
| `server/backup.go:128` | `_ = os.Rename(tmp, b.path)` | `.tmp` 残留、备份历史未落盘且无提示 |
| `server/playback.go:175` | `_ = p.saveLocked(false)` | 接口仍回 `ok:true`，断电即丢进度 |
| `server/devices.go:126` | `_ = os.WriteFile` | 设备别名 / 禁用状态静默丢失 |
| `server/content.go:350` | `_ = execFTSWrite(DELETE...)` | 搜索残留已删文件 |

建议：统一改为「错误上浮 + 结构化日志」，涉及用户可见结果的接口返回明确错误。

## 2. P1 — 工程底座与一致性

- **服务端 Wave 1**（`REFACTOR_OPPORTUNITIES.md` S2 → S1）：统一 JSON 状态持久化 → 声明式路由/权限 → 按域拆文件。仍是结构性欠账中价值最高的一项，但工作量大，排在 P0 之后。
- **Android 错误分流不一致**：`LinNasClient.kt:167` 的 `del()` 漏了 `get/post` 已有的 401/429 处理；`ClientUpload.kt:102` 用裸 `newCall` 只识别 409 `upload_paused`。会话过期与限流在各接口表现不一致。建议抽取统一错误分流。
- **Android 主线程阻塞**：`FavoritesStore.kt:33-86` 每步 `runBlocking` 查 Room，`FileTabController.kt:323` 一次触发 5+ 次。建议改 suspend / 事务。
- **Android 生命周期泄漏**：`FileTabController.kt:998` 的搜索 `postDelayed` 无 `removeCallbacks`，销毁后仍持有宿主。
- **Web 保险箱令牌**：`vault.ts:107` 把 `vt` 塞进 URL query（与 `client.ts:2`「令牌不进 URL」冲突）；`stores/vault.ts:27` 丢弃 `expires`，`vt` 非空即判已解锁，从不校验过期。建议改 `X-Vault-Token` 头并保存 `expires`，加载/可见时校验。
- **Web 时间单位猜测**：`BrowseView.vue:391` 用 `1e11` 猜秒/毫秒，服务端 `expiresAt` 明确为 Unix 秒。建议删启发式，统一按秒。
- **共存自检脚本**：`COEXISTENCE.md` §9 的 `scripts/check-coexistence.ps1` 与防火墙规则名自动化仍待做。

## 3. P2 / P3 — 质量护栏与功能演进

- WebDAV 2 例 Windows 符号链接用例仍失败（环境相关，已顺延 Wave 2 / S4，未改 `webdav.go`）。
- CI 缺 `govulncheck`、`npm audit --omit=dev`、路径穿越 fuzz、文档版本一致性检查。
- `server/pair.go:260,286` 的发现应答 / beacon goroutine 无退出条件（conn 不关、ticker 无 done），关服泄漏；该文件无单测。建议注入 context。
- `vault_transfer.go:20` 整树加解密 35 处错误分支无单测；`backup_restore.go:107` 恢复缺恶意 tar / 截断归档负向用例。
- 功能侧按 `FEATURE_ROADMAP.md`「后续可做方向（2026-12-03 盘点）」推进：overview O(n)、search 逐条 Lstat、对话空间 OCR、Android i18n 收尾与 Compose UI 测试。

## 4. 已核实为误报（勿重复排期）

| 疑似问题 | 核实结论 |
|---|---|
| Android A3b 仅完成 2 个 Tab | **已完成**：`MainActivity.kt` 641 行，`ui/tabs/` 下 4 个 Controller 齐全（`ANDROID_MODERNIZATION_PLAN.md` 已记 A3a/b/c 收官）。滞后的是 `docs/CURRENT_TASK.md`，已在本文同步修正。 |
| CI 不跑 Android 仪器测试 | **在跑**：`.github/workflows/ci.yml:125` 有 `android-emulator` job，`:136` 用 `reactivecircus/android-emulator-runner@v2` 执行 `connectedDebugAndroidTest`。 |
| 续播阈值 10s/30s 与服务端 3s 矛盾 | **有意分叉**：`design/contracts.json` 的 `divergences` 明确记录（Android ms + 10s/30s、Web s + 5s/3s 双源合并、服务端 3s 为「不必续播」下限），两端测试共享 `shouldSave` 向量，不是漂移。 |

## 5. 工作区状态提醒

本次审查期间工作区在 `feat/web-ia-v2` 分支，有大量未提交改动，与 `main` 分离。动手修 P0 前先 `git status --short` 确认改动归属，避免把并行会话的产物混进同一提交。

## 6. 性能专项与统一行动清单

本文聚焦正确性缺陷。性能优化另见 [PROJECT_PERFORMANCE_2026-12-04.md](PROJECT_PERFORMANCE_2026-12-04.md)。两者已合并为按批次排序的 [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md)，推荐从 A1/A2/A3 开始。

## 7. 相关文档

[REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) · [FEATURE_ROADMAP.md](FEATURE_ROADMAP.md) · [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) · [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) · [CURRENT_TASK.md](CURRENT_TASK.md) · [COEXISTENCE.md](COEXISTENCE.md) · [PROJECT_PERFORMANCE_2026-12-04.md](PROJECT_PERFORMANCE_2026-12-04.md)
