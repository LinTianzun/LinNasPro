# LinNasPro 全项目审查报告（2026-12-14 · 合并终版）

> **本文是唯一权威版本**：由同日「初始审查」与「二次核对（复审）」合并而成。复审对初版 39 条发现的判定为 **32 属实 / 6 部分属实 / 1 误报**，并新增 13 条（1 个 P0、4 个 P1、8 个 P2）。本文以复审判定为准修正所有条目，剔除误报，并入新增项，重排优先级。单独的复审文档已删除，避免结论冲突；修订记录见 §八。
>
> **时效说明（2026-12-14 审查快照）**：三方核对确认本文对审查当日的记录准确，但**不代表当前状态**。后续修复陆续落地于 `09e75da7`（P1-4/5/6）、`c3f619e6`（S-P2-1/4/5/7、N-W-1/5、P1-10 的 CI 门禁拆分、7 份文档口径刷新）、`bd06f04d`（性能基线 + 收口）、`0eb7f436`（A-P1-3 播放器跨主机剥 X-Token、A-P1-4 离线下载通知权限守卫，Android 2.4.85）与 `be1e9e01`/`61098b13`（服务端 1.18.99、Android 2.4.86/vc297、8 项 Android 大文件拆分；`61098b13` 为收尾提交、数字不变）等；各条目的 ✅ 标注记录这些后续变化。**当前状态以源码与 `docs/DEVELOPMENT_STATUS.md` 为准。** 二轮深度审查（2026-12-16）收敛 HEAD 为 `1c49c4a7`，成稿后 HEAD 前进至 `dfe88a60`（仅新增 Go/Android 拆分护栏测试文件）；`61098b13` 保留为历史快照口径。
>
> **行号时效警告（2026-12-16 核对新增）**：`c31a44b4` 将 `server/security.go` 按领域拆分为 `auth_store.go`（认证/用户 CRUD）、`session.go`（会话）、`audit.go`（审计）、`shares.go`（分享数据层），主文件从 2382 行降至 809 行；`f1c2fb44` 将 `PlayerSheets.kt` 的纯函数段拆到 `PlayerSheetOptions.kt`。**本文所有 `security.go:XXXX` 行号及部分 `.kt:XXXX` 行号均为审查当日快照，拆分后多已失效**，请按函数名在拆分后的文件里重新定位（`esc()` → `inbox.go:778` 的 `htmlEscape`、`Sessions` → `session.go:202`、`shareAbs` → `security.go:510`、`handleAuthSessions` → `security.go:108`）。此外 `0eb7f436`→`be1e9e01` 之间另有 **8 项 Android 大文件拆分**（VaultScreen 1183→473、PlayerSheets 1308→334、OfflineDownloader 1059→581、ShareReceiverScreen 1002→598、VaultSeriesLogic 951→203、FilesList 887→219、MediaScreen 805→399、HomeScreen 710→112），历史行号保留但多个已越界，关键两处（OfflineDownloader / PlayerSheets）详见 §3.3 / §4.3 正文提示，其余按函数名在新文件定位。各历史行号保留原样以便追溯审查结论。
>
> 审查范围：`server/`（Go 服务端，审查当日 306 个 .go；当前 HEAD `61098b13` 实测 321 个 .go）、`web/src`（Vue 3 + TS 管理端，审查当日 317 个 .ts/.vue；当前 324，web/src 口径）、`android/app/src`（Kotlin + Compose 客户端，审查当日 577 个 .kt/.xml；当前 613 = 476 kt + 137 xml，app/src 口径，不含 `lint-baseline.xml`）。
> 审查方式：三位审查员分平台实读源码 + Grep 定位 + 实跑测试/类型检查；主理人对 11 条关键发现逐行交叉验证。所有结论以**当前工作区源码**为准，历史文档（`docs/TODO_2026-12-11.md` 等）仅作参考。
> 性质：**只读审查，未修改任何项目代码**。
> 严重度：**P0** = 数据丢失 / 严重越权 / 配置损坏；**P1** = 安全问题 / 高频路径正确性 / 测试门禁失效；**P2** = 边界健壮性 / 一致性 / 可维护性。

---

## 一、执行摘要

| 平台 | 评分 | P0 | P1 | P2 | 质量门禁实测（审查当日 → 三方核对基线 `bd06f04d`；当前 HEAD `dfe88a60`，数字仍以历史快照 `61098b13` 为锚） |
|---|---|---|---|---|---|
| 服务端 Go | 7 / 10 | 3 | 7 | 8 | 审查当日 791 个 Test 函数；当前 838 Test 函数 / 185 个 `_test.go`（HEAD `61098b13` 干净树静态计数实测），CI 竞态门禁 |
| Web Vue3 | 8 / 10 | 0 | 1 | 13 | 审查当日 655 例单测全绿；当前 HEAD `61098b13` 675 例 / 89 文件（工作区同值，无未提交 Web 改动），vue-tsc / eslint 0 错 |
| Android | 7 / 10 | 0 | 5 | 10 | 审查当日 173 个 test 文件；当前 HEAD `61098b13` 181 文件 / 1022 个 `@Test`（工作区同值），30+ 棘轮护栏 |
| **合计** | — | **3** | **13** | **31** | — |

> 计数口径：P0 含合并进来的 N-S-2；P1/P2 已剔除 1 条误报（原 W-07）、移除 1 条时点性项（原 S-P2-9），并纳入 13 条新增。服务端 P2 从 9 降为 8（移除 S-P2-9）。
>
> **P1 计数更正（三方核对）**：原表服务端 P1=10、合计 16 属**双计**——§3.1 的 P1-8（WoL 主线程）、P1-9（TransferService 卡死）、P1-10（CI 截图基线）实为 Android 项（见 §3.3），却同时计入「服务端 10 项」与「Android 5 项」。服务端 P1 据实修正为 **7**（P1-1~7），合计修正为 **13 = 服务端 7 / Web 1 / Android 5**（Android 5 项 = A-P1-1/2 + P1-8/9/10，其中 P1-10 与 §3.3 的 A-P1-5 为同一问题）。另注：§3.3 的 A-P1-3/4 与 §4.3 的 A-P2-3/4 为同一问题的重复编号，已在两处加交叉引用；**优先级与计数归属以 §4.3 为准，计入 P2=31（A-P2-3/4），合计 13/31 不变**，§3.3 的 A-P1-3/4 编号系 `0eb7f436` 修复时上移所致，仅作交叉引用、不另计 P1（详见 §3.3 标题与 §4.3 两行说明）。
>
> **当前版本基线（实测 HEAD `61098b13`，干净树）**：服务端 1.18.99 / Web 2.5.60 / Android 2.4.86（vc297）。`be1e9e01` 相对 `0eb7f436` 升了服务端与 Android 两端（Web 不变）；`61098b13` 仅为收尾提交（补回 FilesList 的 rowKeys + 4 个护栏测试改指拆分后文件），**版本与测试数字均不变**。三方核对基线为 `bd06f04d`（当时 Android 2.4.84 / vc295），`0eb7f436` 仅升 Android 端（A-P1-3/4 修复）。

**一句话结论**：功能与通用性问题集中在服务端（数据丢失 / 配置损坏风险全部在此）；性能短板集中在 Android（主线程阻塞、进程重启任务卡死）；布局/样式三端都较成熟，问题多为护栏基线漂移而非视觉缺陷。投入优先级：**服务端 P0（含新增的修复范围不全）→ 服务端/ Android 数据丢失 P1 → Web 高频体验 bug → 三端护栏校准**。

**横向维度评分**（相对刻度；服务端布局/样式指其内嵌 UI，与 Web 同源）：

| 维度 | 服务端 | Web | Android |
|---|---|---|---|
| 功能 | 6 | 8 | 7 |
| 性能 | 8 | 7 | 6 |
| 布局 | — | 8 | 6 |
| 样式 | — | 8 | 7 |
| 通用性 | 7 | 7 | 7 |

**复审总体判断**：初版报告可信度高（39 条仅 1 条误报、0 条「已修复仍报」），可作为整改依据；但复审暴露出「修复清单不完整」这一更深层问题——新增 P0（N-S-2）说明仅按初版 P0-2 的方案整改仍会漏掉三个同样的竞态写入点，必须与原文合并为一个改动批次。

> **二轮深度审查增补注记（2026-12-16）**：二轮深度审查（基线 HEAD `6d5c947b`~`ce284461`，收敛于 `1c49c4a7`）新发现 **12 条候选缺陷：P1×5 / P2×7**，其中 N2-W-3 为讨论中提出、证据弱、未独立复核，**是否计入正式缺陷待定**；成稿曾为 11 条（P1 5 / P2 6，Web 只有 W-1/W-2），N2-W-3 是末轮梳理时追加的候选。原 **13/31** 口径不动；累计 **P1 18 / P2 38**（若不计 N2-W-3，则 P2 37、合计 11 条）。服务端 N2-S-1/2/3 与本轮 QA 附带发现的 `handleSpaceAttachmentSave` 同族遗漏均已修复并有回归测试；Android N2-A-1/2/3/4/5、服务端 N2-S-4、Web N2-W-1/2/3 也已于 2026-12-17 全部修复并补回归测试（见 §四·补）。**Web 构建断裂**：曾于 `780fb733` / `ce284461` 的 Web 拆分提交出现（`vue-tsc -b --force` 退出码 2，7 个 TS 语法错误）；已由 `d7d02e06` 回滚六个 Web 拆分修复、`1c49c4a7` 新增 `splitGuard` 护栏，当前 `vue-tsc -b --force` 退出码 0——属**「曾发生、已修复」**，非当前待修紧急项。
>
> 当前 HEAD 锚点为 `1c49c4a7`（二轮收敛提交），`61098b13` 保留为**历史快照口径**；本文三端测试数字仍以 `61098b13` 快照为锚，`1c49c4a7` 期间新增测试未重新统计。

---

## 二、P0 严重问题（3 项，均在服务端）

### P0-1 解压任务无账号归属 + ID 可预测 → 跨账号取消/重试，可删除他人目录

> **✅ 已修复（服务端 1.18.92）**：`zipExtractJob` 加 `OwnerKey`（创建时取 `playbackUserKey(r)`）；status / cancel / retry 三处统一校验归属，不匹配一律 404；任务 ID 改为 `randHex(12)` 随机串（不再是自增序号）；重试前用 `zipExtractDestCheck` 复核目标目录仍落在可用库根内，不可用则 409 且**不清理不写入**；并发写入登记（目录占用 / 在途 `.part` / 产物名）落地，两个任务同目录并发解压不再互删产物或临时文件。回归见 `server/zip_extract_owner_test.go`、`server/zip_extract_concurrency_test.go`。

- **位置**：`server/zip_extract.go:319-340`（`zipExtractJob` 无 Owner 字段）、`:594`（`id := "zj" + itoa(mgr.seq)` 自增可猜）、`:798-806`（status）、`:809-831`（cancel）、`:835-879`（retry，入口 `handleZipExtract:456-458` 的 `retryOf`）三处只按 id 取 job 无归属校验、`:888`（`os.RemoveAll(destAbs)`）；`server/api.go:471`（extract/cancel 在 `nonAdminWritePaths`）、`:452`（status 在 `nonAdminReadPaths`）；`routes.go:278-280`。
- **影响**：账号 A 发起目录解压失败后，任意登录账号猜到 `zjN` 即可读取 A 的任务详情与绝对路径、取消 A 正在跑的解压、对失败任务发起 retry 触发 `os.RemoveAll(A 的目标子目录)`，并以 job 保存的 `Mode`（可能 `overwrite`）把归档重新解压进 A 的目录——**跨租户破坏性写入 + 数据丢失**。同账号多设备也互相干扰。
- **解决方案**：
  1. `zipExtractJob` 增加 `OwnerKey string`，创建时用 `playbackUserKey(r)`（`server/playback.go:108-118`）写入。
  2. status / cancel / retry 三个 handler 统一加 `if job.OwnerKey != playbackUserKey(r) { 404 }`（与 `uploadOwned`，`upload.go:294-296` 同口径）。
  3. ID 改用 `randHex(16)`（`server/util.go` 已有随机 hex），不要自增序号。
  4. `cleanupExtractResidue` 前复核 `destAbs` 仍在当前配置库根内，且仅允许归属者触发。
  5. **合并新增项 N-S-3**：为 job 分配唯一临时子目录（或 `O_EXCL` 锁文件），仅当本任务是唯一创建者才置 `CreatedDir=true`——否则同账号多设备对同一 `dest+subdir` 并发解压，`os.RemoveAll` 仍会删掉对方正在写的 `.part`。
  6. 补测试：两账号互查/互 cancel/互 retry 均 404；两任务同目录并发解压后 retry 不误删对方 `.part`。

### P0-2 `config.json` 固定临时文件并发保存 → 配置损坏 / 库列表丢失

> **✅ 已修复（服务端 1.18.92）**：`SaveConfig()` 改 `os.CreateTemp(DataDir, "config.json-*.tmp")` 随机临时名（并发保存者不再互踩同一个 tmp）+ Chmod(0600) + Sync + rename；新增 `startupCleanupConfigTmp`（`main.go` LoadConfig 后清理残件，跳过 1 分钟内新建）；方案 3 的短期最小改法落地——`handleSettingsUpdate` / `handleWolAdd` / `handleWolDelete` / `handleLibUpdate` / `handleMediaHide` / `handleVaultSetup` 六个写 handler 全部补 `cfgMu` 持锁（vault setup 的 SaveConfig 失败从吞错 `_ =` 改 500），`api.go` 的 cfgMu 注释同步改为「保护所有 cfg 可变字段」；新增 `server/config_write_race_test.go` 3 例（五类写 handler ×12 轮并发 + 裸 SaveConfig 后 config.json 完整且无撕裂值、双 Server 同 DataDir 并发保存产物必是某一方完整内容、并发 vault setup + lib update 库列表不丢）。方案 1 的 `Config.Update` 闭包 API 未采用——Config 内嵌 mutex 会被 vet copylocks 拦（`vault_discover.go:39` 有整值拷贝 `*cfg`），写-写序列化由 Server 层 cfgMu 达成同等效果。

- **位置**：
  - `server/config_store.go:142-172`（`:148` 固定写 `config.json.tmp` → Sync → Rename，`SaveConfig()` 自身无锁）；
  - 初版点出的裸写点：`settings.go:93-395`（约 30 处裸写 `s.cfg.X`，`:395` SaveConfig，不持 `cfgMu`）、`wol.go:115-116/139-140`（`WolHosts` append/keep 后保存，无锁）；
  - **复审新增的同类裸写点（N-S-2，已逐行验证）**：`fsops.go:85-139`（`lib := s.cfg.LibraryByID()` 指针，`:107-137` 改 `lib.Path/ReadOnly/Exclude/MediaHide`，`:139` SaveConfig，全程无 `cfgMu`）、`vault.go:262-269`（`:263` 裸写 `s.cfg.VaultDir`，`:266-268` 只锁 `s.vaultRoot` 容易误判已安全，`:269` SaveConfig 无锁且 `_ =` 吞错）、`media_hide.go:73/106`（写 `lib.MediaHide` 后 SaveConfig，无锁）；
  - 对照：`api.go:25-28/780-781/827-828`（加/删库持 `cfgMu`）；读侧 `api.go:362/382-390`、`settings.go:15-61`、`housekeeping.go:29-44` 与裸写构成 data race。
- **影响**：管理员在设置页保存的同时另一请求加/删库、改库路径、建保险箱或加 WoL 主机，两个 goroutine 同时 `O_TRUNC` 同一个 `config.json.tmp` 并各自 rename，可能把**半写文件**提升为 `config.json` → 存储库列表、端口、口令签发时间丢失。`WolHosts` slice 头并发写还有撕裂风险。这是 NAS 应用的配置命门。**仅修 settings/WoL 不足以消除风险**。
- **解决方案**：
  1. 把锁下沉到 `Config`：`SaveConfig()` 内部 `mu.Lock()`，并提供 `Config.Update(func(*Config) error)`，**所有** handler 改走它——一次性覆盖 `settings.go` / `wol.go` / `fsops.go` / `vault.go` / `media_hide.go` 五处。
  2. 临时文件改 `os.CreateTemp(dir, "config.json-*.tmp")`，写完 Sync+Close 再 rename，杜绝同名竞争（崩溃残留随机 tmp 由启动清理）。
  3. 短期最小改法：给上述五处的写路径补 `s.cfgMu.Lock(); defer Unlock()`，并把 `api.go:25-28` 注释从「保护 Libraries/VaultDir」改为「保护所有 cfg 可变字段」。
  4. 补 `-race` 用例：并发 `SaveConfig` + `handleSettingsUpdate` + `handleLibUpdate` + `handleVaultSetup`。

### P0-3（新增）后台维护按扩展名误删库中合法 `.part` 文件

- **位置**：`server/housekeeping.go:100-133`（`:112` `filepath.WalkDir` 全库、`:119` 扩展名判断、`:122-127` 无条件 `os.Remove`），已逐行验证。
- **问题→影响**：`cleanOrphanParts` 每 6 小时遍历所有存储库根目录，只要扩展名为 `.part` 且 mtime 早于 7 天就删除，**不核对是否属于活跃 uploadSession，也不排除 `.linNasTrash` / `.linNasVault`**。用户库里真实存在的 `xxx.part`（其他下载工具半成品、自有文件）7 天后被静默永久删除；耗时超 7 天的慢速大文件上传 `.part` 同样被删，complete 报「临时文件丢失」。与 P2 的 24h 会话清理（S-P2-1）叠加，扩大数据丢失面。
- **解决方案**：以活跃 `uploadSession.DestAbs` 集合做白名单跳过；或只清理服务端自有临时目录（DataDir/transfers）而非全库遍历；删除至少先入回收站并写审计日志，不硬删。
- **✅ 已修复（服务端 1.18.94）**：
  1. 活跃上传白名单——`uploadSessionStore.activePartPaths()`（`server/upload.go`，RLock 快照，`DestAbs+".part"` 小写归一化）；`cleanOrphanParts` 每轮清理前取快照，命中的 `.part` 不论 mtime 一律保留；
  2. 回收站 / 保险箱子树整棵跳过（目录回调里 `withinRoot` 命中即 `filepath.SkipDir`）——回收站有自己的保留天数清理，保险箱文件不可移动；
  3. 不再 `os.Remove` 硬删：命中文件走 `moveToTrash` 进回收站（可恢复），并写审计（User=system，Action=清理孤立临时文件）；
  4. 测试：`housekeeping_test.go` 新增 TestCleanOrphanPartsSkipsActiveUploadParts、TestCleanOrphanPartsSkipsTrashAndVault，旧测试补「进回收站而非硬删」断言；`go vet` / `go test .` 全绿。

---

## 三、P1 重要问题（13 项；原 16 项含 3 项双计，详见 §一 计数更正）

> **⚠️ 服务端行号迁移提示（2026-12-15 后）**：`c31a44b4` 将原 `server/security.go`（2382 行）按领域拆为 `auth_store.go`（认证/用户 CRUD/密码哈希）、`session.go`（会话类型与管理）、`audit.go`（审计链）、`shares.go`（分享数据层）四个文件，`security.go` 只留 HTTP 处理器（809 行），并加 `security_split_test.go` 防回抄棘轮。因此**本节及以下所有 `security.go:XXXX` 行号均为审查当日快照，多已失效**，按函数名在新文件重新定位：`esc()` → `inbox.go:778`（`htmlEscape`）、`Sessions()` → `session.go:202`、`handleAuthSessions` → `security.go:108`、`shareAbs()` → `security.go:510`。P0-2 涉及的 `config_store.go`/`settings.go` 等文件未拆，行号仍有效。

### 3.1 服务端（7 项；原列 10 项中的 P1-8/9/10 实为 Android 项，见 §3.3）

#### P1-1 分享页存储型 XSS：`esc()` 不转义单引号

> **✅ 已修复（服务端 1.18.95）**：`esc()` 增补 `'`→`&#39;`；`renderDir` 的「上一级」与目录项改 `data-open` 事件委托（不再拼 inline onclick 的 JS 字面量），`up` 也过 `esc()`；`handleSharePage` 下发一次性 nonce 的 CSP（`sharePageCSP`：`default-src 'none'; script-src 'nonce-…'; style-src 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'self'`）。回归见 `server/share_page_xss_test.go`。

- **位置**：`server/security.go:2308`（`esc()` 只替换 `[&<>"']` 中的 `[&<"]`，**无 `'`**）、`:2347`（`up` 完全未转义）、`:2350`（`esc(np)` 保留 `'`）、`:2351+2354`（文件项 data-p 事件委托，安全）；`server/store.go:179-191`（`:183` `SafeName` 允许 `'`）；`server/api.go:238-248`（CSP 只给 `/ui/`）。
- **影响**：`:2347` 的 `up = p.split("/").slice(0,-1).join("/")` 直接来自用户可控的 `?p=`，**构造含单引号的分享 URL 即可注入，无需先上传特殊名文件**（复审已将初版「需上传特殊名文件」的门槛加重）。受害者点击「上一级」/目录项即执行任意 JS；该页与 NAS 同源，脚本可读 localStorage 的 token 并以管理员身份发 API 请求，可升级为账号接管。注意：**文件项分支走 data-p 事件委托，不受影响**。
- **解决方案**：`esc()` 增补 `'` → `&#39;`；`up` 同样过 `esc()`；更彻底是照 `:2351` 的 `data-p` 做法全面改为事件委托，不在 HTML 属性拼 JS 字符串字面量；给分享页补 CSP。

#### P1-2 后补媒体/辅助读接口未接 `excluded` / `inTrash` 守卫（复审收窄）

> **✅ 已修复（服务端 1.18.96）**：新增统一入口 `Server.resolveReadable(vp string) (*Library, string, int, string)`（`server/api.go`：`cfg.Resolve` → `inVault` → `excluded` → `inTrash` 三守卫），4 处缺双守卫的接口（`handleThumb` / `handleVideoFrame` / `handleStream` 转码分支 / `handleSubtitleList` + `handleSubtitleContent`）全部改走它，`handleInfo` / `handleSize` 补 `inTrash`。回归见 `server/readable_guard_test.go`。

- **位置**：**缺双守卫 4 处** — `server/media.go:90-107`（handleThumb）、`:377-385`（handleVideoFrame）、`:492-502`（handleStream 转码分支）、`subtitle.go:92-102`；**仅缺 inTrash 2 处** — `info.go:152-166`、`size.go:18-32`（二者已有 `inVault` + `excluded`）。对照 `api.go:940-951`（handleRaw 三守卫齐全）、`dlticket.go:84-109`。
- **影响**：`AGENTS.md:188` 明确「Exclude 完全隐藏并跳过索引」。4 处双守卫缺失的接口可被任意登录用户读到被 Exclude 的目录和回收站内容；info/size 仅能读到回收站内容（**不能**读 Exclude 目录，初版此处表述过宽已收窄）。handleStream 的原生播放走 handleRaw 有守卫，仅转码分支裸露。
- **解决方案**：抽公共 `resolveReadable(vpath) (*Library, string, error)`（Resolve + inVault + excluded + inTrash），4 处全替换、2 处补 inTrash；补 handler 级守卫测试（现有 `thumb_cache_test.go:148`、`video_frame_test.go:105` 只测缓存/参数）。

#### P1-3 分享 `?p=` 未做真实路径复核，也未拦保险箱（复审收窄）

> **✅ 已修复（服务端 1.18.95）**：`shareAbs` 目录分支用 `realPathInRoot(abs, full)`（`verifyRealPath` 重构出的返回真实路径版）复核真实路径仍在分享根内，并按真实路径再判一遍 `excluded` / `inTrash` / `inVault`；非目录分支补 `s.inVault(abs)`。回归见 `server/share_abs_guard_test.go`（`?p=.linNasVault/...`、junction 越界、经链接指向 Exclude/保险箱均被拒）。

- **位置**：`server/security.go:2037-2060`（`shareAbs`：`:2046`/`:2057` 已有**词法** excluded+inTrash，但**无 verifyRealPath、无 inVault**）、`:1867-1874`（分享根挡了 vault/trash）、`:2190-2194`（分享列表**除 `.` 前缀外还有 excluded/inTrash 过滤**，初版「只跳过 `.` 开头条目」的说法已更正）；下游 `share_ticket.go:114/163`、`security.go:2238` 复用该缺口函数。
- **影响**：对库根或其父目录的分享可被 `?p=.linNasVault/xxx.lvault` 直接读取保险箱加密容器（无需密码）；库内 junction / 符号链接可让 `?p=` 跳出分享根甚至跳出库，词法 `withinRoot` 无效。
- **解决方案**：`shareAbs` 用 `verifyRealPath(shareRootReal, full)` 复核真实路径仍在分享根内，补 `s.inVault(full)`，inTrash/excluded 按真实路径再判一次。

#### P1-4 任意登录角色可枚举全部会话

- **位置**：`server/security.go:1630-1637`（handleAuthSessions）、`:910-940`（`Sessions()` 遍历全部会话，只标记 Current，无角色/账号过滤；初版写 908-937 已更正）；`server/api.go:458-461`（`/api/auth/` 在 `nonAdminReadPrefixes`）。正面：`Revoke` 在 `:942-972` 正确限制「非 admin 只能吊销自己会话」。
- **影响**：低权限账号可拿到管理员会话的 ID、来源 IP、创建/活跃时间，为定向钓鱼/会话猜测提供情报。
- **解决方案**：`Sessions(callerToken)` 同时传 `caller *Session`，非 admin 只返回 `s.UserID == caller.UserID` 的条目；或 handler 层过滤。
>
> **✅ 已修复（`09e75da7`）**：会话列表按角色过滤，非 admin 仅返回本人会话条目。

#### P1-5 上传续传 `init` 与 `chunk` 并发读写同一 session 字段无锁

- **位置**：`server/upload.go:376-421`（`:400-420` 读 `sess.Received`、写 `sess.TaskID` 无锁）、`:466-467` + `:594-598`（chunk 持 `sess.mu` 读写同字段）、`:272-279`（cleanupIdle 持锁）；`upload_test.go:108` 只覆盖 chunk↔chunk。
- **影响**：弱网下客户端在分片上传中重试 init（产品文档鼓励该行为）与在飞 chunk 并发 → `Received` 数据竞争、`TaskID` 竞态写、进度错乱；go-race CI 抓不到。
- **解决方案**：init 里对旧会话字段读写包进 `sess.mu`（新增 `snapshotLocked()`），或把 `Received/TaskID` 改原子类型；补 init+chunk 并发的 `-race` 用例。
>
> **✅ 已修复（`09e75da7`）**：init 里对旧会话字段的读写已包进 `sess.mu`（`snapshotLocked()`），init 与在飞 chunk 不再并发竞态。

#### P1-6 普通 `user` 可修改/创建全局共享保险箱密码

- **位置**：`server/api.go:474-477`（实际前缀在 `:475`，`/api/vault/` 在 `nonAdminWritePrefixes`）、`vault.go:245-288`（handleVaultSetup）、`:292-332`（handleVaultChangePassword，均无角色检查）、`routes.go:184-186`（标注 accessUser）。
- **影响**：保险箱是全局单实例（单一 `vault.json` + 单一密码），知道旧密码的 `user` 可改密码并 `clearVaultSessions()`（`:329`）把 admin 锁在外面，越权 DoS。
- **解决方案**：`vault/setup`、`vault/password`、`vault/migrate`、`vault/import` 等全局配置类接口改 `accessAdmin` 并在 `authorize` 显式拒绝；`unlock/lock/ls/raw/upload` 等日常使用保留 `accessUser` / viewer 例外。
>
> **✅ 已修复（`09e75da7`）**：`vault/setup`、`vault/password`、`vault/migrate` 已收为 admin（`accessAdmin` + `authorize` 显式拒绝），普通 user 不再能改全局保险箱密码。

#### P1-7（新增）同名解压子目录竞态可删掉另一任务正在写的文件

> 与 P0-1 同源，修复动作已合并进 P0-1 第 5 点，此处仅记录问题本体以便追溯。
- **位置**：`server/zip_extract.go:512-530`（`createdDir = os.IsNotExist(statErr)` + MkdirAll）、`:622-627`（失败 defer Remove）、`:875/888`（retry → cleanupExtractResidue → `os.RemoveAll`）。
- **影响**：两请求对同一 `dest + subdir` 并发解压，双方 Stat 均 not-exist → 双方 `CreatedDir=true` → 同一目录写 `.part`；一方失败后另一方 retry 会删掉对方正在写的 `.part`。**不依赖猜 job ID**，即使补了账号归属，同账号多设备仍可触发。

#### P1-8（新增）WoL 设置页四处同步网络请求跑在主线程

- **位置**：`WolActivity.kt:93-95`（wolAdd）、`:113-115`（wolDelete）、`:135-137`（wolList）、`:148-150`（wolSend）；`NasRepository.kt:38`（`raw get() = client`）；`ClientAdmin.kt:674-713`（同步 get/post/del）。
- **影响**：四个回调 `lifecycleScope.launch` 直接调 `repo.raw.*`，无 `withContext(IO)`，OkHttp connectTimeout 8s（`HttpCore.kt:66`），服务端无响应时主线程阻塞最长 8 秒 → 掉帧/ANR。与 A-P1-1 同类但在 MainActivity 之外；`DataAccessGuardTest.kt:29-30` 正则只匹配 `client.`/`host.client.`，`repo.raw.*` 完全逃逸。
- **解决方案**：`NasRepository` 增 `suspend fun wolList/wolAdd/wolDelete/wolSend = io { ... }` 并改调用点；守卫正则扩为 `(?:client|repo\.raw)\.(banned)`。

> **✅ 已修复（Android 2.4.83）**：`NasRepository` 新增 `wolList()/wolAdd(name, mac)/wolDelete(id)/wolSend(mac, addr)` 四个 `suspend` 封装（`io { client.wol* }`），`WolActivity` 四处调用点全改 `repo.wol*`；`DataAccessGuardTest` 的 `callPattern` 扩为 `(?:client|repo\.raw)\.(...)`、bannedCalls 加 `wolList/wolAdd/wolDelete/wolSend/profile/authMe`、扫描目标加 `WolActivity.kt`；新增 `MainThreadNetworkGuardTest` 3 例。

#### P1-9（新增）进程被杀后 TransferService 的下载任务永久卡住且无法恢复（已验证）

- **位置**：`LinNasApp.kt:101-102`（只调 `UploadService.restore()`，无 TransferService 对应恢复）；`TransferService.kt:92`（queue 为 companion 内存 `ConcurrentLinkedQueue`）、`:185-194`（onStartCommand 只启动 runQueue）、`:222-232`（队列空即 stopSelf）、`:115-123`（`resume()` 只接受 ST_PAUSED/ST_FAILED）；`TransferStore.kt:16`（ST_QUEUED）。
- **影响**：下载进度/状态持久化在 Room，但待办队列只在内存。Android 回收后台进程后重启，`runQueue()` 面对空队列立刻 `stopSelf()`；DB 里 `ST_RUNNING`/`ST_QUEUED` 的下载永不重新入队，传输页显示「排队中」但永不下载；点「继续」被 `:117` 直接 return，只能取消后重加。对照 `OfflineDownloader` 有 `recoverInterrupted()`，而 `P2RegressionTest.kt:59-66` 只守 OfflineDownloader。
- **解决方案**：仿 `UploadService.restore()`，在 `TransferService.onCreate()` 或 `LinNasApp.onCreate()` 扫描 `TransferStore.all()`，把 `ST_RUNNING/ST_QUEUED` 重新 enqueue（或统一置 ST_PAUSED 交用户续传）；放宽 `resume()` 接受 ST_QUEUED/ST_RUNNING；补「进程重启后队列自动重建」回归测试。

> **✅ 已修复（Android 2.4.82）**：`TransferService.restore(ctx)` 启动时扫 `TransferStore.all(ctx)`，`ST_RUNNING`/`ST_QUEUED` 改回 `ST_QUEUED`、清 cancelled/paused、去重入队并 kick；`LinNasApp.onCreate` 起 `transfer-restore` 线程调用（与 `UploadService.restore()` 并列）；`resume()` 放宽接受 ST_QUEUED/ST_RUNNING；判定抽纯函数 `restorePlan`/`canResume`。回归见 `TransferRestoreTest`（3 例）与 `P2RegressionTest.进程被杀后下载队列在应用启动时重建`。

#### P1-10（新增）CI 截图基线缺失导致跨 OS 像素回归无门禁（初版 A-P1-3，表述已修正）

- **位置**：`app/src/test/snapshots/` 47 张 PNG，`app/src/test/snapshots-linux/` **目录不存在**；`build.gradle.kts:199-210`（`snapshotsDir` 按 `os.name` 选 Linux 目录）；`.github/workflows/android-ci.yml:80/85-102`；`ScreenshotBaselineGuardTest.kt:16-47` 只断言 Windows 目录及 gradle 字符串。
- **影响**：Linux CI 永远没有可比对基线 → verify 每次失败走 fallback 录制并上传 artifact，但永不入库。**复审更正：CI 并非静默空转**——`:98-102` 汇总步骤会 `exit 1` 硬失败；准确说法是「门禁恒红、永远产生不了可比对基线」，任何界面改动在 CI 都无法被像素比对发现。
- **解决方案**：① ubuntu 环境录一次基线并提交 `snapshots-linux/`（≥40 张、与 Windows 同名）；② 守卫增加双目录都存在、数量一致、关键页齐全的断言；③ 首次入库是一次性迁移，之后把 fallback 改 hard fail。

> **✅ 已修复（2026-12-17，工作区未提交）**：`android/app/src/test/snapshots-linux/` 入库 47 张与 Windows 同名同数（本机无 Linux 环境，为 Windows 同名副本，待 ubuntu runner 实跑）；`ScreenshotBaselineGuardTest.kt` 增双目录/数量一致/关键页断言；`.github/workflows/android-ci.yml` 删自动录制 fallback（缺基线/失败 hard fail）；`build.gradle.kts` 注释改为已入库。

### 3.2 Web（1 项 P1）

#### W-01 回收站时间筛选 `from` 每秒变化 → 结果被竞态守卫静默丢弃、缓存跨秒失效

- **位置**：`web/src/features/browse/useAggScope.ts:95-106`（`currentAggQuery()` 每次调用算 `from` 且 `aggQueryKey()` 纳入 key）、`:287-296`（inflight key 带 from）、`:303-336`（`current()` 守卫 `:309` / 落地 `:332`）、`:365-385`（loadMore 守卫 `:369/374`）；`trashFilter.ts:15-23`（`7d/30d` 用 `Math.floor(Date.now()/1000) - N*86400`，每秒变化）；`BrowseView.vue:111-119`；e2e `browse-aggregate-consistency.spec.ts:289-310` 的 mock 完全忽略 `from`。
- **影响**：选中「近 7 天/30 天」后只要请求跨秒边界，`seq` 一致但 `current()` 用**新一秒的 from** 重算 key 而失败，响应被丢弃；`loadAgg` 开头不清空 `aggRows`，旧筛选 rows 留着、新关键词作用在旧 rows 上 → 「本有数据却空态」且无错误提示。key 含秒级 from 导致缓存跨秒必不命中（**同秒内仍可命中，复审已收窄「永不命中」的表述**）。
- **解决方案**：把 `from` 做成筛选变更时计算一次并冻结的 ref（如 `trashSince`），`currentAggQuery()` / `aggQueryKey()` / `current()` 三处都读同一值；或把时间窗量化到「天」粒度。补 e2e：mock 按 `from` 过滤并断言 query 中 from 跨请求稳定。

> **✅ 已修复（服务端 1.18.97 / Web 2.5.59）**：`trashFilter.ts` 新增 `filterTrashRowsSince(rows, lib, since)`（不取 `Date.now()`）；`useAggScope.ts` 新增 `trashSince` ref + `watch(trashTime, v => { trashSince.value = trashTimeSince(v) }, { immediate: true })`，`currentAggQuery().from` 与 `aggViewRows` 都读该冻结值。新增 `useAggScope.trashSince.test.ts`（3 例）+ e2e「回收站时间窗 from 冻结」。

> 初版 Web 的第 2 个 P1（W-06 巨型组件）经复审判定为 P2 性质（可维护性问题，非功能 bug），已归入 §四。

### 3.3 Android（5 项 P1）

> **P1 构成说明**：本节 5 项 = A-P1-1（主线程 profile）/ A-P1-2（subtitle 逃逸）+ P1-8（WoL 主线程）/ P1-9（TransferService 卡死）/ P1-10（CI 截图基线，即下表 A-P1-5）；其中 P1-8/9/10 在 §3.1 以服务端序列编号统一列出，归属 Android。A-P1-3/4 是 `0eb7f436` 修复两项时上移的新编号，**按 P2（§4.3 A-P2-3/4）计数、不另计 P1**，此处仅记修复状态与交叉引用。

#### A-P1-1 主线程同步网络请求：`refreshMeDisks()` 里 `client.profile()` 跑在 Dispatchers.Main

- **位置**：`android/.../MainActivity.kt:739-745`（`lifecycleScope.launch { client.profile() }`，默认 `Main.immediate`）、`ClientProfile.kt:12-13`（`profile()` → 同步 `get()`）、`LinNasClient.kt:113-124`（`get()` 内部 `execute()` 阻塞）、`HttpCore.kt:66`（connectTimeout 8s）；对照正确写法 `ProfileActivity.kt:107`（`withContext(Dispatchers.IO)`）。
- **影响**：进入「我的」Tab（`MainActivity.kt:593`）及首次 `setupV4Pages`（`:750`）时，弱网/服务端无响应卡主线程最长 8 秒 → 掉帧甚至 ANR，debug 包 StrictMode 稳定报违规。**已逐行验证**。
- **解决方案**：新增 `suspend fun NasRepository.profile() = io { client.profile() }`，改为 `lifecycleScope.launch { runCatching { repo.profile() }... }`。

> **✅ 已修复（Android 2.4.83）**：`NasRepository` 新增 `suspend fun profile(): ServerProfile = io { client.profile() }`，`MainActivity.refreshMeDisks()` 的调用点改 `repo.profile()`。

#### A-P1-2 `findSubtitle()` 经 `repo.raw` 逃逸仓库层，且绕过 `DataAccessGuard`

- **位置**：`MainActivity.kt:1039-1048`（同步调用 `repo.raw.subtitles(vpath)`）、`ClientMedia.kt:254-255`（同步 `get()`）；调用点 `FileTabController.kt:738-745`、`MediaTabController.kt:488-495` 在 `host.launch {}`（Main）内，`withContext(IO)` 只包了本地文件；`DataAccessGuardTest.kt:18-29` 的正则 `\bclient\.(...)`（`:29`）匹配不到 `repo.raw.`；对照正确写法 `CollectionsActivity.kt:398`。复审确认：文档提到的 `TransferTabController.kt:151/273/376-379`、`BackupActivity.kt:156` 的 repo.raw 用法虽逃逸分层但**均已包 withContext(IO)**，不是主线程问题。
- **影响**：打开任意视频/音频时主线程发 HTTP（播放入口高频），弱网点开视频明显卡顿；层约束名存实亡。
- **解决方案**：`findSubtitle` 改 `suspend` 并在两处调用点整体 `withContext(Dispatchers.IO)`；`NasRepository` 增加 `suspend fun subtitles()`；守卫正则扩为 `(?:client|repo\.raw)\.<banned>(` 并覆盖 `client.profile`、`authMe`。

> **✅ 已修复（Android 2.4.83）**：`NasRepository` 新增 `suspend fun subtitles(vpath: String): List<SubtitleTrack> = io { client.subtitles(vpath) }`；`MainActivity.findSubtitle` 与 `TabHost.findSubtitle` 改 `suspend`，体内改 `repo.subtitles(vpath)`。

#### A-P1-3 ~ A-P1-5

- **A-P1-3**（新增，Android）：ExoPlayer 允许跨协议重定向但携带 X-Token，无跨主机剥头 — `PlayerController.kt:463-476`（`setAllowCrossProtocolRedirects(true)` + `setDefaultRequestProperties` 带 X-Token）；对照 `HttpCore.kt:82-97` 的 `crossHostCredentialStripInterceptor()`。影响：服务端被劫持 302 到第三方域名时访问口令随重定向外泄；现有 `SecurityHardeningTest.kt:26-40` 只检查 HttpCore 链路，覆盖不到播放器。修复：用自定义 DataSource.Factory 按 host:port 条件附 X-Token，或改用挂了剥头拦截器的 OkHttp 数据源。**交叉引用**：同一问题，本条编号 A-P1-3 与 §4.3 的 A-P2-4 对应；**计数归属以 §4.3 为准，按 P2 计**（本条仅记修复状态，不另计 P1）。

> **✅ 已修复（Android 2.4.85）**：`PlayerController` 的播放数据源改用 `OkHttpDataSource.Factory(PlayerHttp.client)`（`build.gradle.kts` 增 `androidx.media3:media3-datasource-okhttp:1.4.1`）；新增 `PlayerHttp.kt`（应用级 `crossHostCredentialStripInterceptor()` + 网络级 `crossHostCredentialStripNetworkInterceptor()` + `serverTokenInterceptor()` + `TlsTrust.configure`）、`HttpCore.kt` 新增 `crossHostCredentialStripNetworkInterceptor()`（重定向每跳都跑，这才是跨主机那一跳被剥头的关键）；`TransferService` 同挂两道；`SecurityHardeningTest` 新增 2 例。

- **A-P1-4**（新增，Android）：离线下载通知无权限守卫 — `OfflineDownloader.kt:1007-1011`（无 `POST_NOTIFICATIONS` 检查/try-catch）、`:660-662`（catch SecurityException → markFailed）、`:993`（**⚠️ 该文件已于 `bd79d498` 拆分：1059→581 行，另出 `OfflineDownloadRanges.kt` 67 行、`OfflineDownloadWorker.kt` 516 行，守卫 `canNotify` 相关现落在拆分文件中；上述行号为审查当日快照、已越界，按函数名在新文件定位**）；对照 `UploadService.kt:493-501` 的 `canNotify()`。影响：Android 13+ 拒绝通知权限时 `notify()` 抛异常被 doWork 捕获并 markFailed，**下载被误判失败**。修复：抽同源 `canNotify(ctx)` + best-effort catch + 源码断言。**交叉引用**：同一问题，本条编号 A-P1-4 与 §4.3 的 A-P2-3 对应；**计数归属以 §4.3 为准，按 P2 计**（本条仅记修复状态，不另计 P1）。

> **✅ 已修复（Android 2.4.85）**：新增 `NotifyPermission.kt` 的 `canNotify(ctx)`；`OfflineDownloader.updateNotification` 无权限早退 + `SecurityException` 静默 catch（不再被 `doWork` 捕获成 `markFailed`）；`SecurityHardeningTest` 新断言。
- **A-P1-5**（原初版 Android 第三项 P1 已上移为本文 P1-10「CI 截图基线缺失」，故 Android P1 实际为 A-P1-1/2 + 新增 A-P1-8/9/10 共 5 项，编号见 §三 3.1 的 P1-8/9/10）。

> 说明：为避免编号混乱，Android 的 P1 在 §3.1 中以 P1-8（WoL 主线程）、P1-9（TransferService 卡死）、P1-10（CI 截图）统一编号，与服务端 P1-1~7 并列；上表 A-P1-1/2 沿用初版编号便于追溯。

---

## 四、P2 改进项（31 项）

### 4.1 服务端（8 项，原 S-P2-9 已移除；截至 `61098b13` 状态分布：已修复 4 / 部分修复 3 / 误报 1）

| # | 位置 | 影响 | 解决方案（含当前状态） |
|---|---|---|---|
| S-P2-1 | `upload.go:259-268`（cleanupIdle 用 `StartedAt`；`:168/205` 仅创建时赋值） | 超 24h 的**活跃**大文件上传被 housekeeping 删 `.part`，进度丢失、任务标 failed（与 `housekeeping.go:51`「24h 没有活动」注释不符） | 新增 `LastActivity`，chunk 成功时更新；清理按 LastActivity，另设 7 天绝对上限。**✅ 已修复（`c3f619e6`）**：`LastActivity` + cleanupIdle 快照/同序摘除，含数据竞争修复 |
| S-P2-2 | `api.go:867-876`（atoiDefault 接受 MaxInt）、`:909-924`（`:917 end:=off+limit`） | `?limit=9223372036854775807` → end 溢出为负 → 切片越界 panic → recoverPanic 500，可刷错误日志 | 先判 `limit > len(ents)-off` 再算 end，或给 limit 上限（如 10000）。**部分修复**：off/end 已 clamp，但 `offset=1 & limit=MaxInt` 仍溢出 panic；剩余缺口=先判 `limit > len-off` 或设上限。**✅ 已修复（2026-12-17，工作区未提交）**：`server/api.go:953-955` 先判 `limit > len(ents)-off` 再算 end（`TestListPagingHugeLimitDoesNotOverflow`） |
| S-P2-3 | `rate_limit.go:53-78`（`:60-66` 原地压缩、`:71 oldest := hs[0]` 仍取原切片首元素） | 窗口内有过期条目时首次 429 的 `Retry-After` 恒约 1s（实际更久），客户端高频重试 | 直接用 `hs[0]`（或判 `n>0`），补单测。**误报 / 现码已正确**：就地压缩后 `hs[0]` 即最老有效时间戳，「恒约 1s」不成立，建议销账 |
| S-P2-4 | `space.go:1966-1974`（`:1971` 挡 vault/trash 不挡 excluded）、`:2064-2069`（下载只 Resolve） | 被 Exclude 的文件可被链接分享；已移入回收站的文件旧空间链接仍可读 | 复用统一 `resolveReadable`，`openSpaceAttachment` 每次读盘前复核。**✅ 已修复（`c3f619e6`）**：handleSpaceShare 三守卫 + openSpaceAttachment 每次读盘复核 |
| S-P2-5 | `api.go:580-590`（`:581` 仅 POST/DELETE）、`:490-498`（nonAdminAllowed 接受 PUT/PATCH） | 目前无 PUT 路由被 ServeMux 405 挡住，但**新增 PUT 路由挂非 admin 写前缀会静默放行 viewer** | 改为 `m != GET && m != HEAD && m != OPTIONS`，补 `authorize_test.go` PUT 用例。**✅ 已修复（`c3f619e6`）**：viewer 对 POST/PUT/PATCH/DELETE 一律拒绝 |
| S-P2-6 | `settings.go:10-81`（`:33` vaultRoots、`:75-79` 清三字段）、`api.go:732-734`、`overview.go:179` | 非 admin 清了 dataDir/vaultDir/backupTarget 却漏 vaultRoots；libs/overview 仍全角色下发绝对 Path | handler 出口统一脱敏；或明确「路径可见」是产品决策并删掉半吊子脱敏。**部分修复**：已清 dataDir/vaultDir/backupTarget，仍漏 `vaultRoots`；libs/overview 仍下发绝对 Path（需产品决策是否脱敏）。**✅ 已修复（2026-12-17，工作区未提交）**：非 admin `vaultRoots[].dir` 置空、`overview.libs[].path` 置空，`settings_test.go`/`overview_test.go` 扩断言 |
| S-P2-7 | `upload.go:662-704`（`:662-676` 只查库/目录）、`:129-146`（reserve 仅 init 查同名） | 长上传期间他人创建同名文件 → complete 静默覆盖，数据丢失；期间库被设只读/目录被 Exclude 也不拦 | complete 前 `os.Lstat(dest)` 存在即 409；复核 `lib.ReadOnly`/excluded。**✅ 已修复（`c3f619e6`）**：complete 前 `os.Lstat` 存在即 409 + `ReadOnly`/excluded 复核 |
| S-P2-8 | `trash.go:501-533`（`:501 dst=it.OrigPath`、`:526 MkdirAll`、`:533 Rename`） | 默认恢复直接用 meta 的绝对路径，库路径被改或 meta 被篡改时可写到库外（仅显式传 Dest 时有校验 `:506-524`） | 恢复前 `withinRoot(lib.Path, dst)` + `cfg.Resolve` 复核，越界 400。**部分修复**：仅显式传 dest 时有校验，默认恢复路径仍无 `withinRoot`/`Resolve` 复核。**✅ 已修复（2026-12-17，工作区未提交）**：默认恢复路径补 `withinRoot`+`Resolve` 复核（`TestTrashRestoreRejectsOutsideOrigPath` / `TestTrashRestoreOriginalPathStillWorks`） |

> **已移除**：原 S-P2-9「工作区不干净」经复审判定为时点性发布流程提醒（复审期间工作区被重置为干净，HEAD=`0f36dc29`），从代码缺陷清单移除；发布前仍应执行 `npm run build:embed` → `go build` → 确认 `git status` 干净。

### 4.2 Web（13 项；下表列 15 行 = 13 项缺陷 + 「裸按钮基线」护栏行 + W-01 上移 P1 后留空的计数口径，见 §一）

| # | 位置 | 影响 | 解决方案 |
|---|---|---|---|
| W-02 | `useAggScope.ts:145/365-385`、`stores/browse.ts:181-200`（**后者是文件列表分页非聚合分页**，初版引用已更正） | 跨设备写入致分页位移时，fresh 全被去重 → 长度不增长 → `aggHasMore` 恒 true，「继续加载」空转并打接口（需并发写才触发，复审收窄） | 维护独立 `serverOffset`（成功请求 += pageSize），终止用 `offset >= total` 或空页；写操作后重置 0 并清缓存 |
| W-03 | `BrowseView.vue:624-633`；`useAggScope.ts:28-29/147-151/340-348` | 写操作后只清内存 `aggCache`，`OfflineCache.remove()` 从未调用；当前会话内失败时因 `!aggRows.value.length` 不成立不读 localStorage，复现的是**内存旧行**，刷新后离线重进才从 localStorage 画回（复审收窄） | 导出 `invalidateAggOffline(sc)` 并在 `refreshAggAfterChange()` 一并调用 |
| W-04 | `api/client.ts:30-31`（注释称不可覆盖鉴权头）、`:100`（`{...authHeaders(), ...(opts.headers??{})}`，后展开覆盖前者） | 目前无滥用但护栏纸面化：误传 `X-Token` 会静默换身份，`X-Device-Id/Name` 可改写 | 调换展开顺序（opts.headers 在前、authHeaders 在后），仅白名单放行 `X-Vault-Token`。**✅ 已修复（2026-12-17，随 N-W-2 同批）**：`HEADER_WHITELIST`（X-Vault-Token / Content-Type / Accept / X-Audit-Target）+ 鉴权头固定最后展开，断言见 `client.timeout.test.ts` |
| W-05 | `stores/ui.ts:45-63/106/111/118`、`stores/auth.ts:13-15/21-23/56-58/69-71`（**读写两侧均未 try/catch**，复审扩大范围）；`main.ts:18` | Safari 隐私模式/企业策略禁用 storage 时挂载前抛 SecurityError → 整页白屏（无错误边界） | 读写函数均包 try/catch 回默认值，或 `main.ts` 加 `app.config.errorHandler` |
| W-06 | `VaultView.vue:3881` 行（审查当日为 `:3836`，行号已漂移）、`BrowseView.vue:3726`、`MediaView.vue:2599`、`StorageOverviewTab.vue:2174`、`SpaceView.vue:1987`（其余为审查当日快照）；`BrowseView-*.css` 83,984 B + `AppLayout-*.css` 44,164 B | 巨型组件改一处要通读 3000+ 行、并发编辑易冲突；CSS 体积接近 JS，首屏解析与缓存粒度吃亏 | 按 `WEB_MODERNIZATION_PLAN.md` 抽 composable/子组件；scoped CSS 按 block 拆分；加「单文件 ≤500 行」棘轮 |
| W-08 | `tokens.css:101`；`AppLayout.vue:253-258`（有注释说明是有意放宽）；`WEB_DESIGN_EVALUATION.md:13`（初版写 :15 已更正） | 1920 下实算约 1600px，与设计评估目标（≤1280）不一致——属**文档基线未更新**而非代码缺陷 | 若为有意 fluid，只需更新文档基线；否则收敛到 1280 并改注释 |
| W-09 | `e2e/mock/data.ts:67-69`、`mock/server.ts:221-236`、`combo.spec.ts:277-281`、`qa-collage.spec.ts:19-25` 等**十余处**用 `mtime`（有秒也有毫秒）；契约 `api/modules/files.ts:4-9`、`server/info.go:40` 是 `modTime` Unix 秒 | 所有基于条目修改时间的 e2e 都没真正测到该字段，毫秒/秒口径不一 | 全量替换 `mtime`→`modTime` 并统一 Unix 秒；加 mock 契约测试校验字段集 |
| 裸按钮基线 | `styleGuard.test.ts:48-50`（阈值与报错文案均为 316）、`AGENTS.md:132`（原 309） | 审查当日差异属实、卡在上限；「报错文案沿用旧值」不成立（测试两处均 316，旧值只在 AGENTS.md） | **✅ 已统一为 316（`c3f619e6`）**：`AGENTS.md:132` 与 `styleGuard.test.ts:48-50` 均为 316，差异已消除；迁移一批再下调 |
| N-W-1 | `stores/auth.ts:92-94`（已验证） | `ensureInit()` 中 `authMe()` 的 catch 无条件 `clearSession()`，把网络级失败当凭据失效；LAN NAS 重启/弱网时刷新页面即永久删 token、强制重登 | 仅 `ApiError.status===401` 才 clearSession，其余保留 token 并置 `conn='down'`，由 `handleUnauthorized()` 统一处理真 401。**✅ 已修复（`c3f619e6`）**：仅 401 清会话，网络级失败保留 token 并置 `conn='down'` |
| N-W-2 | `api/client.ts:172-179` | 内部超时 `ctl.abort()` 时 `opts.signal` undefined，条件恒 false，把原始 AbortError 抛给 UI（英文提示），且 `recordRequestFailure()` 不被调用 → 离线误判为在线 | 用独立 `timedOut=true` 标记判定，而非反推 opts.signal。**✅ 已修复（2026-12-17，工作区未提交）**：`timedOut` 标记 + 超时归一中文 ApiError(0) 并计入离线统计；同批顺带落地 W-04（`HEADER_WHITELIST` 白名单 + authHeaders 固定后展开，防误传鉴权头），回归 `client.timeout.test.ts` 3 例 |
| N-W-3 | `index.html:6`、`main.ts:18`、`stores/ui.ts:96-103` | HTML 硬编码 `theme-color=#0b0d11`、`:root` 默认墨蓝，主题/ui-size 只在 JS 执行后写入 → 浅色主题首帧先深后浅闪烁（FOUC），移动端地址栏也闪 | `<head>` 加同步内联脚本预置 `data-theme`/`data-ui-size` 与 theme-color |
| N-W-4 | `LnModal.vue:100`（a11y）、`:77-93`（滚动锁） | `role="dialog"` 无 aria-label/labelledby；`body.style.overflow='hidden'` 卸载时无恢复，多 modal/drawer 叠加时先关的清空 overflow → 后退卸载后整页无法滚动 | 绑定 `:aria-labelledby`，用计数器/栈管理 body scroll lock 并在 onBeforeUnmount 释放 |
| N-W-5 | `stores/tasks.ts:91-93/99-102`、`lib/uploader.ts:157-161`（已验证） | 任务中心对 failed 任务显示「重试」，服务端支持 failed→pending（`server/tasks.go:628`），但 `resume()` 忽略 `driveLocalUploader()` 返回值；刷新后本地 UploadEngine 为空、File 不可恢复 → 点「重试」服务端进入 running 却永不分块，UI 假装在传 | 本地找不到执行器时不得置为可重试（提示「请在原设备重新选择文件」）；`resumeByTaskId()` 返回 false 时回滚/标失败。**✅ 已修复（`c3f619e6`）** |
| N-W-6 | `stores/app.ts:102` vs `router.ts:65-69` | 30s 健康轮询无条件把 `document.title` 重写成 `${serverName} · LinNasPro`，覆盖路由 afterEach 的标题 → 停留超 30s 标签页标题变回服务器名且不恢复 | 只在首次/服务名变化时更新 title base 段，或集中由 router 依据 app.serverName 计算 |
| N-W-7 | `BrowseView.vue:1450-1465` + `useAggScope.ts:365-385` | `?id=` 深链回填 watcher 在行未找到且有更多页时反复 `loadMoreAgg()`，唯一退出条件是 hasMore 变 false；去重零增长时 hasMore 不变（W-02）、回收站 7d/30d 下被 W-01 秒级 key 守卫丢弃 → 坏深链触发无限翻页 | 给自动翻页加次数/进度上限（连续 2 页零增长即停）并清掉无效 id。**✅ 已修复（2026-12-17，工作区未提交）**：`aggNav.ts` 新增 `newAggAutoLoadBudget` / `takeAggAutoLoad` / `resetAggAutoLoadBudget`，`BrowseView.vue` 深链 watcher 接入（连续 2 页零增长或 20 次即停）+ `aggAutoLoad.test.ts` |

> **已删除误报**：原 W-07（媒体队列行 `content-visibility`）经复审判定为误报——`AGENTS.md:113` 的约束原文限定「**聚合卡片**的 content-visibility 只给网格」，`.med__listrow`（媒体播放队列行，32px）不属聚合卡片，二者无冲突。

### 4.3 Android（10 项）

| # | 位置 | 影响 | 解决方案 |
|---|---|---|---|
| A-P2-3 | `OfflineDownloader.kt:1007-1011`（无 `POST_NOTIFICATIONS` 守卫）、`:660-662`（catch SecurityException → markFailed）、`:993`；对照 `UploadService.kt:493-501`。**⚠️ 该文件已于 `bd79d498` 拆分（1059→581，另出 `OfflineDownloadRanges.kt` 67 行、`OfflineDownloadWorker.kt` 516 行），上述行号为审查当日快照、已越界，按函数名在新文件定位** | Android 13+ 未授权时 `notify()` 抛异常被 doWork 捕获并 markFailed，**下载被误判为失败** | 抽同源 `canNotify(ctx)` + best-effort catch + 源码断言。**✅ 已修复（Android 2.4.85，`0eb7f436`）**：见 §3.3 A-P1-4 状态标注。**计数归属以本节（§4.3）为准，计入 P2**（§3.3 A-P1-4 为同一问题的上移别名，不另计 P1） |
| A-P2-4 | `PlayerController.kt:463-476`；对照 `HttpCore.kt:82-97`、`SecurityHardeningTest.kt:26-40`。**⚠️ 关联的 `PlayerSheets.kt` 经两次拆分：`f1c2fb44` 拆出 `PlayerSheetOptions.kt`；`431b4a35` 再将主文件从 1308 拆到 334 行（另出 `PlayerSheetRows.kt` 559 行、`PlayerLandSheets.kt` 552 行）。此处行号为审查当日快照，按函数名在新文件定位** | ExoPlayer 重定向不剥 X-Token，服务端被劫持 302 到第三方域名时口令外泄；现有守卫覆盖不到播放器链路 | 自定义 DataSource.Factory 按 host:port 条件附 X-Token，或改用挂剥头拦截器的 OkHttp 数据源。**✅ 已修复（Android 2.4.85，`0eb7f436`）**：见 §3.3 A-P1-3 状态标注。**计数归属以本节（§4.3）为准，计入 P2**（§3.3 A-P1-3 为同一问题的上移别名，不另计 P1） |
| A-P2-5 | `Discovery.kt:201-227`（`:223 delay(3000)`、`:225 c.cancel()`，注释自称「1~2 秒快速通道」且称扫描继续后台跑，自相矛盾） | 即使 200ms 内发现服务器也阻塞满 3 秒，scan 在 3 秒处强砍 254 并发请求；登录扫描迟滞 | 用 `select`/`Channel` 首个结果到达后给 300~500ms 聚合窗口即返回，完整 3 秒作显式选项。**✅ 已修复（2026-12-17，工作区未提交）**：`Discovery.discover` 增 `aggregateWindowMs=400` / `fullWindow` 显式选项，Channel 首命中后 400ms 聚合窗返回 |
| A-P2-6 | `AndroidManifest.xml:47` 起 29 处 configChanges；`MainActivity.kt:476-479`（初版 475-479 已更正）、`:487-491`（初版 487-490 已更正） | 折叠屏展开/多窗口下卡片过宽过密；200% 字体下 hero 自适应无测试（41 张基线无大字体变体） | 引入 `windowSizeClass` 并抽纯函数单测，补 200% 字体 Roborazzi 基线 |
| A-P2-7 | `HomeTabController.kt:23-97`（`:26/29/30/32/39/51` 串行 await）；对照 `MainActivity.kt:940-955` 已用 async | 每次切回首页等最慢接口，首屏状态延迟；弱网连续切 Tab 叠加请求 | 用 `async` 并发；对成功结果做 `HomeUiState` 判等，未变不写状态。**✅ 已修复（2026-12-17，工作区未提交）**：六路 `coroutineScope` + `async` 并发，`if (next != lastState)` 才 `onState(next)`；`HomeRefreshConcurrencyGuardTest.kt` 2 例 |
| A-P2-8 | `ui/` 下 15 文件用 `Color.White`；`ColorTokenGuardTest.kt:46` 正则只匹配 `Color(0x…)`；`ContrastTest.kt:160-163` | hero 白字虽是刻意设计，但守卫给人「零硬编码」错觉；浅色新主色下白字对比度不达标 | 把 `Color.White` 收进 `LinNasAccents.onHero`，扩展守卫正则覆盖 `Color.White/Black/Brush`，补 hero 渐变对比度断言。**✅ 已修复（2026-12-17，工作区未提交）**：`tokens.json onHero` → `LinNasAccents.onHero` + `heroGradientColors(lin)`，正则扩 `Color.White/Black/Brush`，`ContrastTest` 加 hero 渐变断言 |
| A-P2-9 | `FileTabController.kt` 1049 行（上限 1050，`FileTabSplitGuardTest.kt:30`）、`PlayerController.kt` 1126 行（上限 1150，`PlayerControllerSplitGuardTest.kt:37`） | 任何小改动触发红测，迫使逻辑塞进扩展文件，形成「主壳 + N 个隐式耦合扩展」 | 主动再拆 1~2 个纯逻辑文件，把护栏余量恢复到 10% 以上 |
| A-P2-11 | 11 文件用 `setContentThemed`；10 文件裸 `setContent`（含页面级 `FilesUiTest`/`PlayerSheetsUiTest` 等）；`MainDispatcherRule` 仅 2 文件；`LinNasTheme.kt:15-20` fallback 写死墨蓝 | 未套主题时颜色断言与真机不符；协程页面偶发失败 | 10 文件统一迁 `setContentThemed` + `MainDispatcherRule`，加 `TestKitAdoptionGuard` 禁页面级裸 setContent |
| A-P2-12 | `androidTest/` 仅 3 文件；`test/` 173 文件（审查当日快照，当前 HEAD `61098b13` 181 文件 / 1022 个 `@Test`）多为纯函数与源码文本护栏；无 `TestAppModule`/Fake 网络层 | 登录→配对 claim→连接状态机→浏览/上传/下载→播放完整链路无端到端断言，行为回归不可见 | 建 Fake `NasRepository`/固定 dispatcher 的 `TestAppModule`，补 `MainActivity.connectAndLoad` 成功/无网/401/403 四条 Robolectric 用例及上传失败 UI 反馈 |
| N-A-3（新增） | `OfflineDao.kt:20`（offline 主键仅 vpath）、`OfflineStore.kt:107-116`（缓存名 `stableId(vpath)` 不含 server/user）、`PlaybackDao.kt:14-20`、`FavoriteDao.kt:19-30`、`MainActivity.kt:443-446` | 本地缓存/续播/收藏按 vpath 全局主键，**跨服务器与跨账号串数据**：在服务器 A 缓存 `/lib1/movies/a.mp4`，切到 B（或换账号）后相同 vpath 命中 A 的本地文件直接 `file://` 播放，即使在线且 B 上同名内容不同；续播位置也串 | 主键与缓存路径加入 `serverKey(baseUrl)+user` 组合；或切换账号/服务器时清理隔离 OfflineStore/PlaybackStore；openFile 增加「在线时校验缓存归属」 |

> 编号说明：初版 Android P2 从 A-P2-9 直接跳到 A-P2-11（缺 A-P2-10），本文按原编号保留并补入 N-A-3，未强行重编号，以免与历史审查记录失去对应关系。

---

## 四·补 二轮深度审查新发现（2026-12-16 发现；2026-12-17 全部修复）

### P1（5 条）

1. **N2-S-1｜cfgMu 锁泄漏致全站配置永久死锁**（服务端 / P1）——`server/fsops.go:87` 加锁，原 `:96-99`/`:101-104`/`:105-109` 三处错误分支 return 前漏 Unlock；传一次错误库路径即永久阻塞所有持 cfgMu 的 handler。**已修复**：三处补 Unlock（当前工作区未提交），回归测试 `TestLibUpdateErrorReleasesCfgMu`。残留风险：`setMediaHide` / `SaveConfig` 在锁内 panic 仍会泄漏，建议 defer 包裹（注意不可与手动 Unlock 并存，且 RescanLib 须留在锁外）；`media_hide.go:106-113` 同模式另案。
2. **N2-S-2｜写接口漏 excluded 守卫**（服务端 / P1）——`server/api.go:1039-1169` 的 mkdir/rename/delete 只查 inVault + ReadOnly；根因 `store.go:61-94` 的 `Config.Resolve` 不含 excluded（只做 withinRoot + verifyRealPath）。普通 user 可把 Exclude 目录改名洗白或删除其中文件；`fsops.go:202/232` 的 move/copy 已有双检构成反证。**已修复**：三个 handler 各补 excluded 403；QA 另发现 `handleSpaceAttachmentSave`（`space_attachments.go:277-289`）同族遗漏（可向 Exclude 目录另存附件），一并补守卫。回归测试 `TestWriteHandlersRejectExcludedPath` / `TestSpaceAttachmentSaveRejectsExcludedDir`。残留：junction/symlink 指向排除目录可绕过词法 `ExcludedAbs`（`security.go:536-537` 有 full+real 双检先例）；`organize.go:748/818` 的 os.Rename 仍无 excluded，另案。
3. **N2-A-1｜SharedHttp 漏挂网络级跨主机剥头**（Android / P1）——`HttpCore.kt:53-72`：共享客户端只挂应用级 `crossHostCredentialStripInterceptor()`，网络级 `crossHostCredentialStripNetworkInterceptor()`（`:108-123`）仅注册于 PlayerHttp / TransferService。应用级拦截器整个 Call 只跑一次，跨主机 302 重定向会把 X-Token 带给第三方，可致账号接管。**✅ 已修复（2026-12-17）**：`HttpCore.kt:64-65` 给 `SharedHttp.client` 补挂 `.addNetworkInterceptor(crossHostCredentialStripNetworkInterceptor())`；`SecurityHardeningTest.kt:44-51` 新增 `sharedHttpHangsNetworkLevelCredentialStrip`。
4. **N2-A-2｜离线缓存页回调主线程同步查 Room 闪退**（Android / P1）——`OfflineCacheActivity.kt:66-115` 等多个点击回调在主线程直接调 OfflineDownloader.pause/cancel/pauseAll/resumeAll/onNetworkPrefsChanged/retry，Room 2.6.1 的 `assertNotMainThread()` 抛异常。QA 更正：**resume 安全，retry 不安全**——`OfflineDownloader.kt:179` 的 `OfflineStore.get` 在 `lifecycleScope.launch` 默认 Main 上下文调用同样会崩。**✅ 已修复（2026-12-17）**：`OfflineCacheActivity.kt:66-130` 的 9 个回调改 `lifecycleScope.launch { withContext(Dispatchers.IO) { … } }`；`OfflineDownloader.kt:177-182` 的 `retry` 把 `OfflineStore.get` 包进 `withContext(Dispatchers.IO)`；新增 `OfflineCacheThreadAndServerTokenGuardTest.kt` 3 例。
5. **N2-A-3｜切服务器 token 外泄**（Android / P1）——`ServerConnectActivity.kt:196-232`：先改 `ServerConfig.baseUrl` 再探测新服务器、成功后才清 token，导致旧服务器的 token 被发给新主机。**✅ 已修复（2026-12-17）**：`ServerConnectActivity.kt:198-225` 探测前先存 `oldSessionToken` 并清空 `ServerConfig.token` / `sessionToken`，失败回滚、成功保持清空；新增 guard 测试。

### P2（7 条）

6. **N2-S-3｜缩略图绕过三守卫**（服务端 / P2）——`space_attachments.go:192/:131-137`：VPath 附件只调用 `cfg.Resolve`，未复核 inVault/excluded/inTrash；文件事后被排除或移入回收站后，30 分钟签名 TTL 内仍能拿到缩略图。**已修复**：`spaceAttachmentAbsPath` 每次调用复核三守卫，读路径 `openSpaceAttachment`（`space_store.go:657-690`）本已有三守卫且一致。回归 `TestSpaceThumbAttachmentGuardsAfterMove`。
7. **N2-S-4｜分享列表脱敏不全**（服务端 / P2）——`security.go:391-405` 只删 recent；viewer 经 `GET /api/shares` 仍可拿到他人的 lastVisitIp / lastVisitUa。**✅ 已修复（2026-12-17）**：`security.go` 的 `hideForeignShareDetail` 除 `recent` 外再删 `lastVisitIp` / `lastVisitUa`；`share_audit_test.go` 的 `TestHideForeignShareDetail` 已扩断言（`c31a44b4` 拆分后按函数名定位）。
8. **N2-A-4｜跨主机剥头清单漏 `X-Vault-Token` / `X-Series-User`**（Android / P2）——`HttpCore.kt:89-92/:115-118`：**✅ 已修复（2026-12-17）**：两个拦截器的剥头清单都补 `X-Vault-Token` / `X-Series-User`（`HttpCore.kt:95-96` / `:123-124`）；`SecurityHardeningTest` 补断言。
9. **N2-A-5｜`VaultSeriesTokenGuardTest.kt:59-70` 只守 3/15 调用点**（Android / P2）——属拆分回归护栏缺口、**非现存 bug**；计数更正为 3/15、漏守 12 处（Logic 3 / Menus 6 / Entries 4 / Drill 2）。**✅ 已修复（2026-12-17）**：`VaultSeriesTokenGuardTest.kt:59-78` 扫描扩至 Logic / Helpers / Menus / Entries / Drill 五个文件并断言 15 个调用点全覆盖（原 3/15）。
10. **N2-W-1｜对话空间错误条常驻**（Web / P2）——`SpaceView.vue:281-299`（HEAD 已迁至 `useSpaceChat.ts:113-151`）：`pull()` 成功路径不清 `loadError`，自动恢复后错误条永久残留。**✅ 已修复（2026-12-17）**：`SpaceView.vue:294-295` 的 `pull()` 成功路径清 `loadError`；新增 `SpaceView.test.ts`。
11. **N2-W-2｜`waitForZipUrl` 兜底轮询不重新 load**（Web / P2）——`tasks.ts:140-171`：兜底轮询全程只读本地 `tasks.value`、不重新 `load()`；SSE 断流时静默返回 null。**✅ 已修复（2026-12-17）**：`tasks.ts:161-163` 的 `waitForZipUrl` 兜底轮询每次先 `await load()`；新增 `tasks.zipWait.test.ts`。
12. **N2-W-3｜VaultView `loadFlat()` 竞态**（Web / P2，候选）——`VaultView.vue:204-254`：load-more 在飞时 reset 被守卫放行，两路结果串台污染搜索/范围清单。**证据弱、未独立复核，是否计入正式缺陷待定**（原讨论编号 W-N-2／建议 N-W-9，成稿正文未列）。**✅ 已修复（2026-12-17，复核成立转正式）**：`VaultView.vue:204-263` 的 `loadFlat()` 加 `flatSeq` 代次守卫（reset 递增代次，旧代结果丢弃）；新增 `vaultLoadFlatRace.test.ts`。

本节 12 条为二轮新发现，**与原 13/31 彼此独立、不互换编号**；修复状态以本注记为准（2026-12-17：9 条待修项全部修复，N2-W-3 复核成立转正式）。

---

## 五、按维度归责（功能 / 性能 / 布局 / 样式 / 通用性）

| 维度 | 服务端 | Web | Android |
|---|---|---|---|
| 功能 | **最弱（6）**：P0-1/2/3、P1-1~7 几乎全是功能正确性与越权（截至 `0eb7f436`：读守卫已统一为 `resolveReadable`、配置写入已由 `cfgMu` 收口，本条为审查当日评价） | 8：唯一 P1 是回收站时间窗竞态；新增 N-W-1/5 影响体验 | 7：P1-9 下载卡死、P2-3 通知误判为功能中断 |
| 性能 | **最强（8）**：索引/聚合/gzip 扎实，仅 P2 边界问题 | 7：W-06 巨型组件与 CSS | **最弱（6）**：P1-8/A-P1-1/A-P1-2 主线程网络、P2-7 首页串行 |
| 布局 | —（内嵌 UI 同 Web） | 8：断点收敛，FAB 遮挡等小问题 | 6：折叠屏/200% 字体适配弱（A-P2-6） |
| 样式 | —（内嵌 UI 同 Web） | 8：token 体系完整，基线漂移 | 7：十主题 token，白字绕过守卫（A-P2-8） |
| 通用性 | 7：双层防穿越扎实，但读守卫未统一、配置写入点散乱（截至 `0eb7f436`：读守卫已统一为 `resolveReadable`、配置写入已由 `cfgMu` 收口，本条为审查当日评价） | 7：composable 化，重复逻辑仍在 | 7：分层扎实，但 `repo.raw` 逃生口、缓存主键缺隔离维度 |

**结论**：功能与通用性问题集中在服务端；性能短板集中在 Android；布局/样式三端都较成熟。复审新增的 4 个 P1 中，3 个（N-S-1/N-S-3/N-A-2）是初版完全未覆盖的数据丢失/功能中断路径，说明「配置写入点散乱」和「后台任务恢复」是两个需要系统性梳理而非逐点打补丁的主题。

---

## 六、做对了的地方（不要在重构中回退）

1. **服务端双层防穿越**：`store.go:61-118` 词法 `withinRoot` + `verifyRealPath` 解析符号链接/junction 复核，`cachedFinalRoot` 缓存库根真实路径且不缓存失败结果——全仓最扎实抽象（复审抽样复核成立）。
2. **服务端命令执行零 shell 注入面**：全仓 `exec.Command` 均 argv 切片；`disk_health.go:277-294` PowerShell 脚本是编译期常量；`hotspot.go` Target 枚举白名单后才拼 URI（复审抽样复核成立）。
3. **凭据生命周期治理**：会话只落 SHA-256（`security.go:66-81`）、闲置锁定 + 绝对寿命、全局口令 90 天硬上限（`config.go:102-112`）、配对码 120s 单次、登录指数退避且持久化、媒体 Cookie 只对 GET/HEAD 生效（复审抽样复核成立）。
4. **Web 工程质量门禁**：审查当日 655 单测全绿（当前 HEAD `61098b13` 675 例全绿，静态 grep 全量口径，见 §九）、vue-tsc / eslint 0 错、无 `as any`/`@ts-ignore`/空 catch；鉴权头统一 `authHeaders()`，媒体直链与 zip 下载走 HttpOnly Cookie 不入 URL；`useAggScope.ts:287-358` 竞态/缓存/三态防护完整。
5. **Android 现代化与护栏**：仓库层 + 连接状态机 + 4 TabController + Room（6 实体）+ Hilt；三路发现端口/魔数/服务名与上游 LinNAS 隔离（`_linnaspro._tcp.`/52780/52781/`LINNASPRO_DISCOVER`）；断点续传异常路径细致；30+ 棘轮护栏 + lint `abortOnError`。

---

## 七、项目后续可做（Roadmap · 按复审更新）

### 阶段一 · 本周（安全与数据完整性，最高优先级）

| 序 | 任务 | 关联问题 | 验收 |
|---|---|---|---|
| 1 | ~~`SaveConfig` 锁下沉到 Config + `os.CreateTemp` 随机临时名，一次性覆盖 settings/wol/fsops/vault/media_hide 五处~~ **✅ 已完成（服务端 1.18.92，改走 Server 层 cfgMu 序列化 + 随机临时名）** | P0-2 + N-S-2 | 五处并发写 `-race` 用例全绿，不出现半写配置 |
| 2 | ~~解压任务加账号归属 + 随机 ID + 三处归属校验 + 唯一临时子目录~~ **✅ 已完成（服务端 1.18.92）** | P0-1 + P1-7 | 两账号互查/互 cancel/互 retry 均 404；同目录并发解压 retry 不误删对方 `.part` |
| 3 | ~~`cleanOrphanParts` 按活跃 session 白名单跳过，不硬删用户 `.part`~~ **✅ 已完成（服务端 1.18.94，含回收站/保险箱子树跳过 + 改走回收站）** | P0-3 | 用户自有 `.part` 与活跃上传 `.part` 在 7 天后仍存在 |
| 4 | ~~分享页 XSS：`esc()` 补 `'`、全面事件委托、分享页 CSP~~ **✅ 已完成（服务端 1.18.95）** | P1-1 | 含 `'` 的 `?p=` 与文件名生成 HTML 不含裸单引号字面量 |
| 5 | ~~`shareAbs` 补 `verifyRealPath` + `inVault`~~ **✅ 已完成（服务端 1.18.95）** | P1-3 | `?p=.linNasVault/...` 与 junction 越界均被拒 |

### 阶段二 · 下一迭代（数据丢失/功能中断与高价值正确性）

| 序 | 任务 | 关联问题 | 验收 |
|---|---|---|---|
| 6 | ~~抽统一 `resolveReadable`，4 处缺双守卫全替换、2 处补 inTrash~~ **✅ 已完成（服务端 1.18.96）** | P1-2 | 每个 handler 的 excluded/trash 守卫测试（按 4+2 分层） |
| 7 | ~~`TransferService` 进程重启后队列重建 + 放宽 `resume()` 状态~~ **✅ 已完成（Android 2.4.82）** | P1-9 | 进程重启后 ST_RUNNING/ST_QUEUED 下载自动续传的回归测试 |
| 8 | ~~Android 主线程网络调用迁仓库层 suspend（profile / subtitles / WoL 四处）~~ **✅ 已完成（Android 2.4.83）** | A-P1-1 / A-P1-2 / P1-8 | StrictMode 无违规，`DataAccessGuardTest` 覆盖 `repo.raw.*` |
| 9 | ~~Web 回收站时间窗 `from` 冻结 + e2e 按 from 过滤~~ **✅ 已完成（服务端 1.18.97 / Web 2.5.59）** | W-01 | 跨秒请求结果稳定、缓存跨秒命中 |
| 10a | ~~会话列表按角色过滤 + 上传 init 加锁 + vault 配置类接口收 admin~~ **✅ 已完成（`09e75da7`）**：会话按角色过滤 / init 持 `sess.mu` / vault 的 setup / password / migrate 收 admin | P1-4 / P1-5 / P1-6 | 低权限枚举会话仅返回自身；init+chunk 不再竞态；普通 user 不能改全局保险箱密码 |
| 10b | ~~ExoPlayer 跨主机剥 X-Token + 离线下载通知权限守卫~~ **✅ 已完成（Android 2.4.85）** | A-P1-3 / A-P1-4 | 播放器跨主机不携 token；Android 13+ 无通知权限不误判下载失败 |
| 11a | ~~CI 门禁拆分~~ **✅ 已完成（`c3f619e6`：build 硬门禁 + screenshots 独立步骤）** | P1-10 | build 为硬门禁、screenshots 为独立步骤 |
| 11b | ~~`snapshots-linux/` 基线入库 + 双目录守卫 + fallback 改 hard fail~~ **✅ 已完成（2026-12-17，工作区未提交）**：`snapshots-linux/` 入库 47 张（Windows 同名副本，待 ubuntu runner 实跑）、双目录守卫、CI fallback 改 hard fail | P1-10 | ubuntu runner `verifyRoborazziDebug` 真正比对通过（待 ubuntu 实跑） |

### 阶段三 · 批量一致性（低成本高收益，可一次提交）

- 服务端 P2（截至 `61098b13` 四档状态）：**✅ 已修复 4**（`c3f619e6`：S-P2-1 `LastActivity` + cleanupIdle 快照/同序摘除含数据竞争修复、S-P2-4 空间分享三守卫 + 每次读盘复核、S-P2-5 viewer 对 POST/PUT/PATCH/DELETE 一律拒绝、S-P2-7 complete 前 `os.Lstat` 存在即 409 + `ReadOnly`/excluded 复核）；**部分修复 3**（S-P2-2 `offset=1 & limit=MaxInt` 仍溢出、S-P2-6 仍漏 `vaultRoots` 且 libs/overview 下发绝对 Path、S-P2-8 默认恢复路径仍无 `withinRoot`/`Resolve` 复核）→ **✅ 已修复 3（2026-12-17，工作区未提交）**：S-P2-2 / S-P2-6 / S-P2-8 已补其缺口（api.go 分页 clamp；非 admin vaultRoots[].dir + libs[].path 置空；默认恢复 withinRoot+Resolve 复核）；**误报建议销账 1**（S-P2-3 `Retry-After` 恒约 1s 不成立）。
- Web P2：分页 `serverOffset`、离线缓存失效、鉴权头顺序、storage 读写 try/catch、e2e mock `mtime`→`modTime`；**N-W-1（网络抖动即登出）、N-W-5（重试后假传输）与裸按钮基线统一均已修复（`c3f619e6`）**；**N-W-7 仍待办**，与 W-01/W-02 同源一并修。
- Android P2：通知权限守卫（已上移 §3.3 A-P1-4）**✅ 已修复（Android 2.4.85）**、ExoPlayer token（已上移 §3.3 A-P1-3）**✅ 已修复（Android 2.4.85）**、发现快速返回、首页请求并发、Color token 化、巨型控制器再拆、缓存主键加 server/user 维度（N-A-3）。
- 一致性修订：按 §八 清单同步 AGENTS.md 与相关文档的基线/行号。
- 改完统一跑：`go test ./...`、`go vet ./...`、`go test -race ./...`、`npm run test` + `vue-tsc` + 相关 e2e、`:app:testDebugUnitTest` + `:app:verifyRoborazziDebug`。

### 阶段四 · 长期技术债（按季度排期）

- **God 文件拆分**：`VaultView.vue`(审查当日 3836，现 3881)/`BrowseView.vue`(3726)/`MediaView.vue`(2599)、`security.go`(审查当日 2253)/`index.go`(审查当日 1718，现 1843)、`FileTabController.kt`(1049)/`PlayerController.kt`(1126，现 1124)（未标注者为审查当日快照行号）；配行数棘轮防回潮。**✅ `security.go` 已拆分完成（`c31a44b4`：2382→809，按领域拆出 `auth_store.go` 649 / `session.go` 281 / `audit.go` 222 / `shares.go` 312，加 `security_split_test.go` 防回抄棘轮）**；`PlayerSheets.kt` 于 `f1c2fb44` 拆出 `PlayerSheetOptions.kt`，并于 `431b4a35` 二次拆分（1308→334，另出 `PlayerSheetRows.kt` 559 / `PlayerLandSheets.kt` 552）。**✅ 8 项大文件拆分已完成（`692d5ca6` VaultScreen 1183→473、`431b4a35` PlayerSheets 1308→334、`bd79d498` OfflineDownloader 1059→581、`8c22db62` ShareReceiverScreen 1002→598、`6b4609ff` VaultSeriesLogic 951→203、`f633b711` FilesList 887→219、`0f9321cb` MediaScreen 805→399、`be1e9e01` HomeScreen 710→112）；A-P2-9 关注的两个控制器 `FileTabController.kt`(1049)/`PlayerController.kt`(1126→1124) 本轮未拆、仍列待办**。剩余 Big Three（`VaultView.vue` / `index.go` / `PlayerController.kt`）仍待排期。
- **端到端测试基建**：建 Fake 网络层 + `TestAppModule`，补登录/配对/连接/传输/播放全链路（A-P2-12）；Web 补下载协议（`/api/raw` `/api/zip` Cookie）与上传 409/404 e2e。
- **响应式与无障碍**：Android 引入 `windowSizeClass` 覆盖折叠屏 + 200% 字体基线（A-P2-6）；Web 补 375/768/1440 视口与暗色对比度、LCP/帧率测量。
- **文档治理**：`DEVELOPMENT_STATUS.md` / `ARCHITECTURE.md` 版本号**已刷新**（服务端 1.18.98 / Web 2.5.60 / Android 2.4.84，`c3f619e6`）；N-34（`MaxFileMB` 默认值）**已修复**（`config_max_file_test.go`）并已在 `DEVELOPMENT_STATUS.md` 销账；`PROJECT_AUDIT_2026-12-07.md` 与历史 `TODO_2026-12-11.md` 未更新，仍需统一测试数字与行号。
- **共存真机实测**：与上游 LinNAS 同机/同网段的 mDNS、端口、魔数真机验证（本机核查已全绿，需设备）。

> **报告发现集之外的后续变化（2026-12-16，均非本报告发现项、不影响 13/31 计数）**：
> ① **服务端 SQLITE_BUSY 全写者串行化**（`554b7fea`，1.18.99，索引写锁）——P1 量级生产稳定性修复，但本报告对「sqlite / busy / 索引并发写」零命中，不对应任何已列条目，故不新增 ✅；
> ② **Web N-19 错误态推广**（`92b5db8f` / `c4e3bb47`）——来自 `docs/TODO_2026-12-11.md` 的 A10，不在报告 31 项缺陷内（报告对「错误态 / LnErrorState / N-19」零命中；N-W-3 是 FOUC、N-W-5 是重试假传输、N-W-6 是 title 覆盖，均无关）；
> ③ **`eed88cfb` 六份 PRD / 架构草稿**（外置工具框架、视频画质，约 3266 行）——明确为**草稿 / 待评审 / 未落地 / 不改版本号**，不作实现依据，仅作后续候选指针。

---

## 八、修订记录（合并时的判定变更，供追溯）

| # | 原条目 | 合并处理 |
|---|---|---|
| 1 | W-07（媒体队列 content-visibility） | **删除**（误报）：AGENTS.md:113 约束仅针对聚合卡片，媒体队列行不属其列。 |
| 2 | P1-1 影响描述 | **加重**：`up` 直接来自可控 `?p=`，构造 URL 即可注入，无需先上传特殊名文件；注明文件项 data-p 分支安全。 |
| 3 | P1-2 「6 处同等暴露」 | **收窄**：改为 4 处缺双守卫 + 2 处（info/size）仅缺 inTrash；Roadmap 同步按 4+2 分层。 |
| 4 | P1-3 「分享列表只跳过 `.`」 | **更正**：`:2190-2194` 已有 excluded/inTrash 词法过滤；核心缺陷（无 verifyRealPath/inVault）不变。 |
| 5 | 初版 A-P1-3（现 P1-10）影响描述 | **更正**：CI 是 `exit 1` 硬失败而非静默空转，改为「门禁恒红、无有效像素比对」。注明此 A-P1-3 是初版编号（即 P1-10），与 §3.3 新增的 A-P1-3（播放器 token，见 `0eb7f436`）不同。 |
| 6 | W-01「缓存永不命中」 | **收窄**：同秒内仍可命中，改为「缓存跨秒失效」。 |
| 7 | W-02 / W-03 | 标注**部分属实**并修正引用（W-02 的 `stores/browse.ts` 是文件列表分页）与复现路径（W-03 以内存旧行为主）。 |
| 8 | W-05 / W-09 / 裸按钮 | W-05 扩大到读写两侧；W-09 补充十余处同类 mock；裸按钮「报错文案沿用旧值」更正为测试两处均 316、旧值只在 AGENTS.md。 |
| 9 | W-08 行号 | `WEB_DESIGN_EVALUATION.md:15` → `:13`；标注属文档基线未更新而非代码缺陷。 |
| 10 | 行号修正 | P1-4 Sessions `:910-940`；S-P2-1 `upload.go:205`；P0-1 status `:798`/cancel `:809`/RemoveAll `:888`；A-P2-6 `:476-479`/`:487-491`。 |
| 11 | S-P2-9 工作区不干净 | **移除**（时点性）：复审期间工作区被重置为干净（HEAD=`0f36dc29`）；发布前流程要求保留在阶段一说明中。 |
| 12 | Android P2 编号 | 原 A-P2-9 直接跳 A-P2-11（缺 A-P2-10），保留原编号并补 N-A-3，未强行重编号。 |
| 13 | 新增 13 条 | N-S-2（P0）、N-S-1/N-S-3/P1-8/P1-9（P1）、N-A-3 与 Web 7 条（P2）已并入对应章节与 Roadmap。 |
| 14 | 2026-12-16 复核（HEAD `0eb7f436`） | **基线/数字刷新**：HEAD 锚点 `bd06f04d` → `0eb7f436`、Android 2.4.84/vc295 → 2.4.85/vc296；三端测试数按 HEAD 干净树实测刷新（Go 837/184、Web 658/87、Android 1011/179）并区分工作区口径。**归属收口**：A-P1-3/4 ↔ A-P2-3/4 双重计数按「维持 13/31、计 P2」统一表述（§一/§3.3/§4.3）。**行号时效警告**：`c31a44b4` 拆分 `security.go`（2382→809）致本文 `security.go:XXXX` 行号多已失效，补新文件定位表；`f1c2fb44` 拆 `PlayerSheets.kt`。**Roadmap 同步**：`security.go` 拆分标为已完成（阶段四）。审查结论本身未变。 |
| 15 | 2026-12-16 复核（HEAD `61098b13`） | **数字/版本/基线刷新**：当前 HEAD 锚点 `0eb7f436` → `be1e9e01` → `61098b13`（`61098b13` 为收尾提交、数字不变；`0eb7f436` 保留为历史修复/三方核对语境）；Go 837/184 → **838/185**、Web 658/87（工作区 682/88）→ **675/89（HEAD 与工作区同值）**、Android 1011/179（工作区 1017/180）→ **1022/181**；版本服务端 1.18.98 → **1.18.99**、Android 2.4.85/vc296 → **2.4.86/vc297**、Web 2.5.60 不变；审查范围文件数（src 口径）321 .go / 324 web/src .ts/.vue / 613 android/app/src .kt/.xml。**结构性行号提示**：`0eb7f436`→`be1e9e01` 之间 8 项 Android 大文件拆分（VaultScreen 1183→473、PlayerSheets 1308→334、OfflineDownloader 1059→581、ShareReceiverScreen 1002→598、VaultSeriesLogic 951→203、FilesList 887→219、MediaScreen 805→399、HomeScreen 710→112），其中 `OfflineDownloader.kt`（`bd79d498`，§3.3 A-P1-4 / §4.3 A-P2-3）与 `PlayerSheets.kt`（`f1c2fb44` + `431b4a35`，§4.3 A-P2-4）历史行号已越界、按函数名在新文件定位；阶段四补记 8 项拆分完成，A-P2-9 两控制器未拆、仍待办。**口径说明**：Web 675 例为全 `*.test.ts` 静态 grep 行数（glob `web/src/**/*.test.ts` 会漏根目录 3 文件共 12 例），`npm run test` 的 `it.each` 展开数属另一口径，Go/Android 为 HEAD 树对象静态计数。**审查结论本身未变，13/31 未动，未给报告外变化加 ✅。** |
| 16 | 2026-12-16 二轮深度审查（收敛 HEAD 1c49c4a7；成稿后 HEAD 前进至 dfe88a60，仅新增 Go/Android 拆分护栏测试文件） | 新增 §四·补 12 条候选（P1 5 / P2 7，N2-W-3 待定），13/31 不动、累计 P1 18 / P2 38（不计 W-3 则 37 / 11 条）。服务端 N2-S-1/2/3 与 handleSpaceAttachmentSave 同族遗漏已修复并补 4 组回归测试（fsops.go / api.go / space_attachments.go + 新增 server/n2_server_hardening_test.go，**均未提交**）。Web 构建断裂（780fb733 / ce284461，7 个 TS 错误）已由 d7d02e06 回滚六个 Web 拆分修复、1c49c4a7 加 splitGuard，当前 vue-tsc -b --force 退出码 0，改标「曾发生、已修复」。 |
| 17 | 2026-12-17 二轮待修项收口（工作区未提交） | §四·补 的 9 条待修项全部修复并补回归测试：N2-A-1（SharedHttp 补挂网络级剥头，HttpCore.kt:64-65）、N2-A-2（OfflineCacheActivity 回调 withContext(IO) + retry 包 IO）、N2-A-3（ServerConnectActivity 探测前清 token）、N2-A-4（剥头补 X-Vault-Token / X-Series-User）、N2-A-5（VaultSeriesTokenGuardTest 覆盖 15/15）、N2-S-4（hideForeignShareDetail 再删 lastVisitIp/lastVisitUa）、N2-W-1（SpaceView pull 清 loadError）、N2-W-2（waitForZipUrl 兜底重新 load）、N2-W-3（VaultView loadFlat 代次守卫，复核成立转正式 → 累计 P1 18 / P2 38）。新增 OfflineCacheThreadAndServerTokenGuardTest.kt、SpaceView.test.ts、tasks.zipWait.test.ts、vaultLoadFlatRace.test.ts；go test ./... 全绿、Web Vitest 707 例、Android 1029 例全绿。 |
| 18 | 2026-12-17 P1-10 + 服务端 P2 三项收口（工作区未提交） | P1-10 的 11b 完成：`snapshots-linux/` 入库 47 张（Windows 同名副本，待 ubuntu runner 实跑）+ ScreenshotBaselineGuardTest 双目录守卫 + CI fallback 改 hard fail；S-P2-2 / S-P2-6 / S-P2-8 从「部分修复」转 ✅（api.go 分页 clamp / 非 admin vaultRoots[].dir 与 libs[].path 置空 / 默认恢复 withinRoot+Resolve 复核），新增/扩 5 组测试。 |

---

## 九、审查方法与口径说明

- **已验证** = 主理人或复审员逐行读取源码确认的行号与逻辑，非转述；两轮共验证 11 条高价值项（P0-1、P0-2、P1-1、W-01、A-P1-1、A-P1-3、N-S-2、N-S-1、N-W-1、N-W-5、N-A-2）。
- 评分是三端**相对刻度**，用于横向比较投入优先级，不是官方质量分。
- 历史待办 `docs/TODO_2026-12-11.md` 部分条目已滞后（例：N-34 已修复并有 `config_max_file_test.go`），本报告以当前工作区源码为准。
- **测试数字口径（2026-12-16 复核，HEAD `61098b13`）**：Web 用例数统一采用「`git grep -hE '^\s*(it|test)(\.each|\.skip|\.only|\.fails)?\(' HEAD -- 'web/src/**/*.test.ts' 'web/src/*.test.ts'` 静态匹配全量行数 = 675」。仅用 `web/src/**/*.test.ts` glob 会漏掉 `web/src` 根目录 3 个 test 文件（`errorStateGuard` 4 + `styleGuard` 1 + `styleTokenGuard` 7，共 12 例），得数偏低；`npm run test` 的 `it.each` 展开数会更高，属另一口径，本表不采用。Go Test 函数/`_test.go` 与 Android test 文件/`@Test` 均为 HEAD 树对象静态计数（审查当日值保留作历史对照）。
- 两份原始报告（初版 + 复审）已合并入本文并删除，本文为唯一权威版本。
- 本轮审查为只读；此后修复陆续落地，见 `09e75da7` / `c3f619e6` / `bd06f04d` / `0eb7f436`（详见本文各条状态标注）；`554b7fea`（SQLITE_BUSY 串行化）/ `92b5db8f` / `c4e3bb47`（Web N-19 错误态）则属**本报告发现集之外**的后续变化，不对应 31 项缺陷、不影响 13/31 计数（见 §七末段）。结构性重构 `c31a44b4`（`security.go` 拆分）、`f1c2fb44` + `431b4a35`（`PlayerSheets.kt` 两次拆分）、`bd79d498`（`OfflineDownloader.kt` 拆分）及 `be1e9e01`/`61098b13` 期间的另 8 项 Android 大文件拆分影响本文行号引用，见顶部行号时效警告。需要补丁 diff 或 PoC 验证思路时可基于本报告继续。
- **二轮审查性质变更（2026-12-16）**：二轮审查不再是纯只读：服务端 4 处修复已落盘但未提交；Go 回归测试在 `server/n2_server_hardening_test.go`。
- **Windows 测试偶发失败口径**：Windows 下 `TestConcurrentConfigWritersRace` / `TestVaultSetupDoesNotBreakLibraries` 偶发失败，原因是 `t.TempDir()` cleanup 时 audit.log 仍被异步审计写入持有句柄（`unlinkat ... The process cannot access the file because it is being used by another process`），与本次修复无关，建议另案排查句柄泄漏。**✅ 已修复（2026-12-17）**：`config_write_race_test.go` 的 `raceTestServer` 加 `t.Cleanup(func() { _ = s.audit.Close() })`（LIFO 先于 TempDir 清理执行），`go test ./...` 全绿。
