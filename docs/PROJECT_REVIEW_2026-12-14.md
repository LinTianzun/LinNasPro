# LinNasPro 全项目审查报告（2026-12-14）

> 审查范围：`server/`（Go 服务端，306 个 .go）、`web/`（Vue 3 + TS 管理端，317 个 .ts/.vue）、`android/`（Kotlin + Compose 客户端，577 个 .kt/.xml）。
> 审查方式：三位审查员分别实读源码 + Grep 定位 + 实跑测试/类型检查；主理人对 5 条关键发现逐行交叉验证。所有结论以**当前工作区源码**为准，历史文档（`docs/TODO_2026-12-11.md` 等）仅作参考。
> 性质：**只读审查，未修改任何项目代码**。
> 严重度定义：**P0** = 数据丢失 / 严重越权 / 配置损坏；**P1** = 安全问题 / 高频路径正确性 / 测试门禁失效；**P2** = 边界健壮性 / 一致性 / 可维护性。

---

## 一、执行摘要

| 平台 | 评分 | P0 | P1 | P2 | 质量门禁实测 |
|---|---|---|---|---|---|
| 服务端 Go | 7 / 10 | 2 | 6 | 9 | 791 个 Test 函数，CI 竞态门禁 |
| Web Vue3 | 8 / 10 | 0 | 2 | 7 | 655 例单测全绿，vue-tsc / eslint 0 错 |
| Android | 7 / 10 | 0 | 3 | 9 | 173 个 test 文件，30+ 棘轮护栏 |

**一句话结论**：功能与通用性问题集中在服务端（唯一有数据丢失风险的 P0 在此）；性能短板集中在 Android（主线程阻塞）；布局/样式三端都较成熟，问题多为护栏基线漂移而非视觉缺陷。投入优先级应为「服务端 P0 → Android 性能 P1 → 三端护栏校准」。

**横向维度评分**（相对刻度；服务端布局/样式指其内嵌 UI，与 Web 同源）：

| 维度 | 服务端 | Web | Android |
|---|---|---|---|
| 功能 | 6 | 8 | 7 |
| 性能 | 8 | 7 | 6 |
| 布局 | — | 8 | 6 |
| 样式 | — | 8 | 7 |
| 通用性 | 7 | 7 | 7 |

---

## 二、P0 严重问题（2 项，均在服务端）

### P0-1 解压任务无账号归属 + ID 可预测 → 跨账号取消/重试，可删除他人目录

- **位置**：`server/zip_extract.go:319-340`（`zipExtractJob` 无 Owner 字段）、`:594`（`id := "zj" + itoa(mgr.seq)` 自增可猜）、`:797-805`（status）、`:808-831`（cancel）、`:835-879`（retry）三处只按 id 取 job 无归属校验、`:887-890`（`os.RemoveAll(destAbs)`）；`server/api.go:471`（extract/cancel 在 `nonAdminWritePaths`）、`:452`（status 在 `nonAdminReadPaths`）。
- **影响**：账号 A 发起目录解压失败后，任意登录账号猜到 `zjN` 即可读取 A 的任务详情与绝对路径、取消 A 正在跑的解压、对失败任务发起 retry 触发 `os.RemoveAll(A 的目标子目录)`，并以 job 保存的 `Mode`（可能 `overwrite`）把归档重新解压进 A 的目录——**跨租户破坏性写入 + 数据丢失**。同账号多设备也互相干扰。
- **解决方案**：
  1. `zipExtractJob` 增加 `OwnerKey string`，创建时用 `playbackUserKey(r)`（`server/playback.go:108-118`）写入。
  2. status / cancel / retry 三个 handler 统一加 `if job.OwnerKey != playbackUserKey(r) { 404 }`（与 `uploadOwned`，`upload.go:294-296` 同口径）。
  3. ID 改用 `randHex(16)`（`server/util.go` 已有随机 hex），不要自增序号。
  4. `cleanupExtractResidue` 前复核 `destAbs` 仍在当前配置库根内，且仅允许归属者触发。
  5. 补测试：两账号互查/互 cancel/互 retry 均 404（现有 `archive_verify_test.go:144-260` 只测单账号语义）。

### P0-2 `config.json` 固定临时文件并发保存 → 配置损坏 / 库列表丢失

- **位置**：`server/config_store.go:147-169`（`SaveConfig()` 固定写 `config.json.tmp` → Sync → Rename，自身无锁）；`server/settings.go:136-392`（约 30 处裸写 `s.cfg.X` 后调 `SaveConfig()`，全程不持 `cfgMu`）；`server/wol.go:115/139`（`s.cfg.WolHosts` append/keep 后保存，无锁）；对照 `server/api.go:780/827`（加/删库持 `cfgMu`）；读侧 `api.go:362/382-390`、`settings.go:15-61`、`housekeeping.go:29-44` 与裸写构成 data race。
- **影响**：管理员在设置页保存的同时另一请求加/删库或加 WoL 主机，两个 goroutine 同时 `O_TRUNC` 同一个 `config.json.tmp` 并各自 rename，可能把**半写文件**提升为 `config.json` → 存储库列表、端口、口令签发时间丢失。`WolHosts` slice 头并发写还有撕裂风险。这是 NAS 应用的配置命门。
- **解决方案**：
  1. 把锁下沉到 `Config`：`SaveConfig()` 内部 `mu.Lock()`，并提供 `Config.Update(func(*Config) error)`，所有 handler 改走它。
  2. 临时文件改 `os.CreateTemp(dir, "config.json-*.tmp")`，写完 Sync+Close 再 rename，杜绝同名竞争（崩溃残留随机 tmp 由启动清理）。
  3. 短期最小改法：`handleSettingsUpdate`、`handleWolAdd/Delete` 补 `s.cfgMu.Lock(); defer Unlock()`，并把 `api.go:25-28` 的 `cfgMu` 注释从「保护 Libraries/VaultDir」改为「保护所有 cfg 可变字段」。
  4. 补 `-race` 用例：并发 `SaveConfig` + `handleSettingsUpdate`。

---

## 三、P1 重要问题（11 项）

### 3.1 服务端（6 项）

#### P1-1 分享页存储型 XSS：`esc()` 不转义单引号

- **位置**：`server/security.go:2308`（`esc()` 只替换 `[&<>"]`）、`:2347`（`onclick="load('...'+up+'...')"`，`up` 完全未转义）、`:2350`（`esc(np)` 保留 `'`）；`server/store.go:183-190`（`SafeName` 允许单引号）；`server/api.go:238-248`（CSP 只给 `/ui/`）。
- **影响**：上传名为 `x');alert(document.domain);//` 的文件（或父目录名含引号）并生成目录分享，受害者点击目录项即执行任意 JS。该页与 NAS 同源，脚本可读 localStorage 的 token 并以管理员身份发 API 请求，可升级为账号接管。
- **解决方案**：`esc()` 增补 `'` → `&#39;`；`up` 同样过 `esc()`；更彻底方案是照 `:2351` 的 `data-p` 做法改为事件委托，不在 HTML 属性拼 JS 字符串字面量；给分享页补 CSP。

#### P1-2 后补媒体/辅助读接口未接 `excluded` / `inTrash` 守卫

- **位置**：`server/media.go:492-502`（handleStream）、`:92-101`（handleThumb）、`:377-385`（handleVideoFrame）、`server/subtitle.go:94-102`、`server/info.go:154-166`、`server/size.go:20-32` — 均只有 `inVault` 或只有 `excluded`；对照 `api.go:944-951`（handleRaw 三守卫齐全）、`dlticket.go:84-109`。
- **影响**：`AGENTS.md:188` 明确「Exclude 完全隐藏并跳过索引」。任何登录用户知道虚拟路径即可用缩略图/转码流/字幕/元数据接口读到被 Exclude 的目录和回收站内容，绕过 Web 列表层隐藏，属产品硬约定被破坏 + 越权读。
- **解决方案**：抽公共 `resolveReadable(vpath) (*Library, string, error)`（Resolve + inVault + excluded + inTrash），替换上述 6 处及 handleRaw/handleList/dlticket；补 handler 级守卫测试（现有 `thumb_cache_test.go:148`、`video_frame_test.go:105` 只测缓存/参数）。

#### P1-3 分享 `?p=` 未做真实路径复核，也未拦保险箱

- **位置**：`server/security.go:2037-2060`（`shareAbs` 仅 `filepath.Join` + 词法 `withinRoot` + 词法 excluded/inTrash，未调 `verifyRealPath`，未检查 `inVault`）、`:1867-1874`（只在分享根挡了 vault/trash）、`:2187-2189`（分享列表只跳过 `.` 开头条目）；下游 `share_ticket.go:114/163`、`security.go:2238` 全部复用该缺口函数。
- **影响**：对库根或其父目录的分享可被 `?p=.linNasVault/xxx.lvault` 直接读取保险箱加密容器（无需密码）；库内 junction / 符号链接可让 `?p=` 跳出分享根甚至跳出库，词法 `withinRoot` 无效。
- **解决方案**：`shareAbs` 用 `verifyRealPath(shareRootReal, full)` 复核真实路径仍在分享根内，补 `s.inVault(full)`，inTrash/excluded 按真实路径再判一次。

#### P1-4 任意登录角色可枚举全部会话

- **位置**：`server/security.go:1630-1637`（handleAuthSessions）、`:908-937`（`Sessions()` 遍历全部会话，只标记 Current，无角色/账号过滤）；`server/api.go:458-461`（`/api/auth/` 在 `nonAdminReadPrefixes`）。正面：`Revoke` 在 `:942-972` 正确限制「非 admin 只能吊销自己会话」。
- **影响**：低权限账号可拿到管理员会话的 ID、来源 IP、创建/活跃时间，为定向钓鱼/会话猜测提供情报。
- **解决方案**：`Sessions(callerToken)` 同时传 `caller *Session`，非 admin 只返回 `s.UserID == caller.UserID` 的条目；或 handler 层过滤。

#### P1-5 上传续传 `init` 与 `chunk` 并发读写同一 session 字段无锁

- **位置**：`server/upload.go:376-421`（handleUploadInit 复用旧会话时读 `sess.Received`、写 `sess.TaskID`，均无 `sess.mu`）、`:466-467/594-598`（handleUploadChunk 持 `sess.mu` 读写同字段）、`:275-277`（cleanupIdle 持锁读 TaskID）；`upload_test.go:108` 只覆盖 chunk↔chunk。
- **影响**：弱网下客户端在分片上传中重试 init（产品文档鼓励该行为）与在飞 chunk 并发 → `Received` 数据竞争、`TaskID` 竞态写、进度错乱；go-race CI 抓不到。
- **解决方案**：init 里对旧会话字段读写包进 `sess.mu`（新增 `snapshotLocked()`），或把 `Received/TaskID` 改原子类型；补 init+chunk 并发的 `-race` 用例。

#### P1-6 普通 `user` 可修改/创建全局共享保险箱密码

- **位置**：`server/api.go:474-477`（`/api/vault/` 在 `nonAdminWritePrefixes`）、`server/vault.go:245-288`（handleVaultSetup）、`:292-332`（handleVaultChangePassword，均无角色检查）、`server/routes.go:184-187`（标注 accessUser）。
- **影响**：保险箱是全局单实例（单一 `vault.json` + 单一密码），知道旧密码的 `user` 可改密码并 `clearVaultSessions()`（`:329`）把 admin 锁在外面，越权 DoS。
- **解决方案**：`vault/setup`、`vault/password`、`vault/migrate`、`vault/import` 等全局配置类接口改 `accessAdmin` 并在 `authorize` 显式拒绝；`unlock/lock/ls/raw/upload` 等日常使用保留 `accessUser` / viewer 例外。

### 3.2 Web（2 项）

#### W-01 回收站时间筛选 `from` 每秒变化 → 结果被竞态守卫静默丢弃、缓存永不命中

- **位置**：`web/src/features/browse/useAggScope.ts:95-106`（`currentAggQuery()` 每次调用算 `from: trashTimeSince(...)`，且 `aggQueryKey()` 把 from 放进 key）、`trashFilter.ts:21-22`（`7d/30d` 返回 `Math.floor(Date.now()/1000) - N*86400`，每秒变化）、`useAggScope.ts:309/332/374`（守卫重算新 key，key 不等就 return，结果不落地）；e2e `browse-aggregate-consistency.spec.ts:289-310` 的 mock 完全忽略 `from`。
- **影响**：选中「近 7 天/30 天」后只要请求跨秒边界，`seq` 一致但 `current()` 因 `from` 变了失败，响应被丢弃；`loadAgg` 开头不清空 `aggRows`，旧筛选 rows 留着、新关键词作用在旧 rows 上 → 显示「本有数据却空态」且无错误提示。key 每秒不同，`aggCache` 写入即过期，缓存策略完全失效。已逐行验证属实。
- **解决方案**：把 `from` 做成筛选变更时计算一次并冻结的 ref（如 `trashSince`），`currentAggQuery()` / `aggQueryKey()` / `current()` 三处都读同一值；或把时间窗量化到「天」粒度。补 e2e：mock 按 `from` 过滤并断言 query 中 from 跨请求稳定。

#### W-06 巨型单文件与页面级 CSS 未治理

- **位置**：`web/src/features/vault/VaultView.vue:1`（3836 行）、`BrowseView.vue:1`（3726 行）、`MediaView.vue:1`（2599 行）、`StorageOverviewTab.vue`（2174 行）、`SpaceView.vue`（1987 行）；产物 `server/ui/dist/assets/BrowseView-*.css` 83,984 B、`AppLayout-*.css` 44,164 B（合计约 128 KB）。
- **影响**：任何小改要通读 3000+ 行；多工作流并发编辑易冲突（文档已记录 Vault 并发导致 vue-tsc 60 错误）；CSS 体积接近 JS，首屏样式解析与缓存粒度吃亏。
- **解决方案**：按 `WEB_MODERNIZATION_PLAN.md` W2a/W2d 继续抽 composable / 子组件；scoped CSS 按 block 拆到 `styles/features/*.css`；加「单文件 ≤500 行」棘轮测试，基线只减不增。

### 3.3 Android（3 项）

#### A-P1-1 主线程同步网络请求：`refreshMeDisks()` 里 `client.profile()` 跑在 Dispatchers.Main

- **位置**：`android/.../MainActivity.kt:739-745`（`lifecycleScope.launch { client.profile() }`，默认 Main.immediate）、`ClientProfile.kt:12-13`（`profile()` → 同步 `get()`）、`LinNasClient.kt:113-124`（`execute()` 阻塞）、`HttpCore.kt:66`（connectTimeout 8s）；对照正确写法 `ProfileActivity.kt:107`（`withContext(Dispatchers.IO)`）。
- **影响**：进入「我的」Tab（`MainActivity.kt:593`）及首次 `setupV4Pages`（`:750`）时，弱网/服务端无响应卡主线程最长 8 秒 → 掉帧甚至 ANR，debug 包 StrictMode 稳定报违规。已逐行验证属实。
- **解决方案**：新增 `suspend fun NasRepository.profile() = io { client.profile() }`，改 `lifecycleScope.launch { runCatching { repo.profile() }... }`。

#### A-P1-2 `findSubtitle()` 经 `repo.raw` 逃逸仓库层，且绕过 `DataAccessGuard`

- **位置**：`MainActivity.kt:1039-1047`（同步调用 `repo.raw.subtitles(vpath)`）、`ClientMedia.kt:254-255`（同步 `get()`）；调用点 `FileTabController.kt:738-745`、`MediaTabController.kt:488-495` 在 `host.launch {}`（Main）内，`withContext(IO)` 只包了本地文件；`DataAccessGuardTest.kt:18-29` 的 bannedCalls 含 `subtitles` 但正则只匹配 `client.subtitles(`，改写 `repo.raw.subtitles(` 即绕过；对照正确写法 `CollectionsActivity.kt:398`。
- **影响**：打开任意视频/音频时主线程发 HTTP（播放入口高频），弱网点开视频明显卡顿；层约束名存实亡，`repo.raw` 已成 `TransferTabController.kt:151/273/376-379`、`BackupActivity.kt:156` 的通用逃生口。
- **解决方案**：`findSubtitle` 改 `suspend` 并在两处调用点整体 `withContext(Dispatchers.IO)`；`NasRepository` 增加 `suspend fun subtitles()`；扩展 `DataAccessGuardTest` 正则覆盖 `repo.raw.<banned>(` 与 `client.profile`、`authMe` 等方法名。

#### A-P1-3 CI 截图门禁实际空转：`snapshots-linux/` 为 0 张

- **位置**：`app/src/test/snapshots/` 47 张 PNG，`app/src/test/snapshots-linux/` **目录不存在**；`build.gradle.kts`（`snapshotsDir` 按 `os.name` 选 Linux 目录）；`.github/workflows/android-ci.yml:80`（ubuntu runner 跑 `verifyRoborazziDebug`）、`:86-101`（失败后 fallback `recordRoborazziDebug` + 上传 artifact）；`ScreenshotBaselineGuardTest.kt:16-25` 只断言 Windows 目录，`:29-35` 只检查 gradle 有 `snapshots-linux` 字样。已实测验证属实。
- **影响**：Linux CI 永远没有可比对基线 → verify 每次失败走 fallback 录制，但永不自动入库 → 跨 OS 像素回归事实上**没有门禁**，任何界面改动在 CI 都无法被截图比对发现。
- **解决方案**：① ubuntu 环境录一次基线并提交 `snapshots-linux/`（≥40 张、与 Windows 同名）；② `ScreenshotBaselineGuardTest` 增加双目录都存在、数量一致、关键页齐全的断言；③ CI 把 fallback 改 hard fail（首次入库是一次性迁移，不应长期兜底）。

---

## 四、P2 改进项（25 项）

### 4.1 服务端（9 项）

| # | 位置 | 影响 | 解决方案 |
|---|---|---|---|
| S-P2-1 | `upload.go:259-266`（cleanupIdle 用 `StartedAt`；`:168/204` 仅创建时赋值） | 超 24h 的**活跃**大文件上传被 housekeeping 删 `.part`，进度丢失、任务标 failed（与 `housekeeping.go:51`「24h 没有活动」注释不符） | 新增 `LastActivity`，chunk 成功时更新；清理按 LastActivity，另设 7 天绝对上限 |
| S-P2-2 | `api.go:909-924`（`end := off + limit` 溢出）；`:867-876`（atoiDefault 接受 MaxInt） | `?limit=9223372036854775807` → 切片越界 panic → recoverPanic 转 500，可刷错误日志 | 先判 `limit > len(ents)-off` 再算 end，或给 limit 上限（如 10000） |
| S-P2-3 | `rate_limit.go:59-77`（压缩后 `oldest := hs[0]` 仍取原始切片首元素） | 窗口内有过期条目时首次 429 的 `Retry-After` 恒约 1s（实际更久），客户端高频重试 | 压缩已原地写回，直接用 `hs[0]`（或判 `n>0`），补单测 |
| S-P2-4 | `space.go:1966-1974`（handleSpaceShare 只挡 vault/trash）、`:2064-2069`（下载只 Resolve 无二次守卫） | 被 Exclude 的文件可被链接分享；已移入回收站的文件旧空间链接仍可读 | 复用统一 `resolveReadable`，`openSpaceAttachment` 每次读盘前复核 |
| S-P2-5 | `api.go:581-589`（viewer 写拦截只覆盖 POST/DELETE，漏 PUT/PATCH） | 目前路由声明 Method 被 ServeMux 405 挡住，但**新增 PUT 路由挂非 admin 写前缀会静默放行 viewer** | 改为 `m != GET && m != HEAD && m != OPTIONS`，补 `authorize_test.go` PUT 用例 |
| S-P2-6 | `settings.go:15-61`（对 non-admin 清 dataDir/vaultDir/backupTarget，但 `:33` 的 `vaultRoots` 未清）；`api.go:733`、`overview.go:179` 全角色下发绝对 Path | 路径脱敏策略形同虚设，低权限账号可摸清宿主目录结构 | handler 出口统一脱敏；或明确「路径可见」是产品决策并删掉 settings 的半吊子脱敏 |
| S-P2-7 | `upload.go:662-698`（complete 只复核库/目录存在）；`:129-143`（reserve 只在 init 查同名） | 长上传期间他人创建同名文件 → complete 静默覆盖，数据丢失；期间库被设只读/目录被 Exclude 也不拦 | complete 前 `os.Lstat(dest)` 存在即 409；复核 `lib.ReadOnly`/excluded |
| S-P2-8 | `trash.go:501-533`（restore 用 meta 的 `it.OrigPath` 直接 MkdirAll + Rename，未校验仍在原库根内） | 库路径被改或 meta 被篡改时，恢复可写到库外任意路径 | 恢复前 `withinRoot(lib.Path, dst)` + `cfg.Resolve` 复核，越界 400 |
| S-P2-9 | `git status --short server/`：8 个 .go modified + `ui/dist` 129 旧资源 deleted / 新资源 untracked | 此刻 `go build` 内嵌半新半旧 UI；`release/` 的 1.18.90 exe 与源码不一致，发布不可复现 | 提交前 `npm run build:embed` → `go build` → 确认 `git status` 干净再走 `scripts/release.ps1` |

### 4.2 Web（7 项）

| # | 位置 | 影响 | 解决方案 |
|---|---|---|---|
| W-02 | `useAggScope.ts:373/375-380`、`stores/browse.ts:191-195`（offset 取渲染数组长度） | 跨设备写入致分页位移时，fresh 全被去重 → 长度不增长 → `aggHasMore` 恒 true，「继续加载」空转并持续打接口 | 维护独立 `serverOffset`（成功请求 += pageSize），终止用 `offset >= total` 或空页；写操作后重置 0 并清缓存 |
| W-03 | `BrowseView.vue:624-633`（只清内存 `aggCache`）；`useAggScope.ts:29/340-348`（离线缓存无失效入口） | 删除收藏/回收站条目后若断网或请求失败，旧数据从 localStorage 被画回，用户以为删除失败 | 导出 `invalidateAggOffline(sc)` 并在 `refreshAggAfterChange()` 一并调用 |
| W-04 | `api/client.ts:30-31`（注释称不可覆盖鉴权头）、`:100`（`{..., authHeaders(), ...(opts.headers??{})}`，后展开覆盖前者） | 目前无滥用，但护栏纸面化：新代码误传 `X-Token` 会静默换身份，`X-Device-Id/Name` 可改写 | 调换展开顺序（opts.headers 在前、authHeaders 在后），仅白名单放行 `X-Vault-Token` |
| W-05 | `stores/ui.ts:45-47/54-56/58-62`（`localStorage.getItem` 无 try/catch）；`main.ts:18`（挂载前 init） | Safari 隐私模式/企业策略禁用 storage 时挂载前抛 SecurityError → 整页白屏（无错误边界） | 三个读取函数包 try/catch 回默认值，`auth.ts:13-15` readToken 一并加固，或 `main.ts` 加 `app.config.errorHandler` |
| W-07 | `MediaView.vue:2505-2513`（`.med__listrow` 用 `content-visibility:auto`），与 AGENTS.md:113 约束有张力 | 媒体队列行风险低于聚合密集行，不算真 bug；但文字约束与代码不一致易被误引用 | 在 AGENTS.md:113 明确约束仅针对聚合密集交互行，或补「滚动后点击命中正确行」e2e |
| W-08 | `tokens.css:101`（`--page-max-fluid: clamp(1120px,84vw,1600px)`）vs `WEB_DESIGN_EVALUATION.md:15`（1920 下 ≤1280px） | 超宽屏行长过长、可读性下降 | 若为有意改 fluid，只需更新文档基线；否则把上限收敛到 1280 并改注释 |
| W-09 | `e2e/mock/data.ts:67-69`、`performance.spec.ts:16`、`browse-sync.spec.ts:11-12` 用 `mtime`（性能 mock 给毫秒）；真实契约 `api/modules/files.ts:4-9` 是 `modTime`，服务端 `info.go:40` 是 `json:"modTime"` Unix 秒 | 所有基于条目修改时间的 e2e 都没真正测到该字段，毫秒/秒口径不一 | 全量替换 `mtime`→`modTime` 并统一 Unix 秒；加一条 mock 契约测试校验字段集 |

> 补充一致性项：裸 `<button>` 实测基线 `styleGuard.test.ts:48-50` 为 **316**，而 `AGENTS.md:132` 写 **309**（多放行 7 个）；`styleGuard.test.ts` 报错文案仍沿用旧值，需统一。

### 4.3 Android（9 项）

| # | 位置 | 影响 | 解决方案 |
|---|---|---|---|
| A-P2-3 | `OfflineDownloader.kt:996-1011`（通知无 `POST_NOTIFICATIONS` 守卫/try-catch）；对照 `UploadService.kt:490-495` 的 `canNotify()` | Android 13+ 未授权时 `notify()` 抛 SecurityException 被 `doWork` catch（`:660-662`）→ `markFailed`，**下载被误判为失败** | 抽同源 `canNotify(ctx)`，`updateNotification` 前置守卫 + best-effort catch，补源码断言 |
| A-P2-4 | `PlayerController.kt:463-476`（`setAllowCrossProtocolRedirects(true)` + `X-Token` 请求属性）；对照 `HttpCore.kt:82-97` 剥头拦截器 | ExoPlayer 默认数据源重定向不剥自定义头，服务端被劫持 302 到第三方域名时**访问口令随重定向外泄** | 用自定义 DataSource.Factory 按 host:port 条件附 X-Token，或改用挂了剥头拦截器的 OkHttp 数据源 |
| A-P2-5 | `Discovery.kt:218-227`（`delay(3000)` 后 join，注释自称「快速通道 1~2 秒」） | 即使 200ms 内发现服务器也阻塞满 3 秒，`scan` 在 3 秒处强砍 254 并发请求；登录扫描体验迟滞 | 用 `select`/`Channel` 首个结果到达后给 300~500ms 聚合窗口即返回，完整 3 秒作显式选项 |
| A-P2-6 | `AndroidManifest.xml:47` 等 29 处 `configChanges`，仅 `MainActivity.kt:475-479` 手动重算双栏；阈值写死 600/720dp（`:487-490`） | 折叠屏展开/多窗口下卡片过宽过密；200% 字体下 hero 自适应无测试（41 张基线无大字体变体） | 引入 `windowSizeClass` 并抽纯函数单测，补 200% 字体 Roborazzi 基线 |
| A-P2-7 | `HomeTabController.kt:23-90`（overview→libs→playbackRecent→recents→backupDevices→serverTasks 全顺序 await）；对照 `MainActivity.kt:940-947` 已用 async | 每次切回首页等最慢接口，首屏状态延迟；弱网连续切 Tab 叠加请求 | 照 `loadAfterAuth` 用 `async` 并发；对成功结果做 `HomeUiState` 判等，未变不写状态 |
| A-P2-8 | `ui/home/HomeScreen.kt:135/140/154` 等 15 个 UI 文件用 `Color.White`；`ColorTokenGuardTest.kt:46` 正则只匹配 `Color(0x…)` | hero 白字虽是刻意设计，但守卫给人「零硬编码」错觉；浅色新主色下白字对比度不达标（`ContrastTest.kt:160-163` 只校验 primary/onPrimary） | 把 `Color.White` 收进 `LinNasAccents.onHero` 令牌，扩展守卫正则覆盖 `Color.White/Black/Brush`，补 hero 渐变对比度断言 |
| A-P2-9 | `FileTabController.kt` 1049 行（上限 1050，`FileTabSplitGuardTest`）、`PlayerController.kt` 1126 行（上限 1150） | 任何小改动触发红测，迫使逻辑塞进扩展文件，形成「主壳 + N 个隐式耦合扩展」 | 主动再拆 1~2 个纯逻辑文件（如 `playlistFor`/`jsonEscape`），把护栏余量恢复到 10% 以上 |
| A-P2-11 | `setContentThemed` 仅 11 个测试文件用；10 个文件用裸 `setContent`（含 `FilesUiTest`/`PlayerSheetsUiTest` 等页面级）；`MainDispatcherRule` 仅 2 文件用 | 未套主题时 `LocalLinNasColors` 取 fallback 写死墨蓝色（`LinNasTheme.kt:16-20`），颜色断言与真机不符；协程页面偶发失败 | 10 个文件统一迁 `setContentThemed` + `MainDispatcherRule`，加 `TestKitAdoptionGuard` 禁页面级裸 setContent |
| A-P2-12 | `androidTest/` 仅 3 个文件；`test/` 173 文件多为纯函数与源码文本护栏；BACKLOG 记载 Fake 网络层未建 | 登录→配对 claim→连接状态机→浏览/上传/下载→播放完整链路无端到端断言，行为回归不可见 | 先建 Fake `NasRepository`/固定 dispatcher 的 `TestAppModule`，补 `MainActivity.connectAndLoad` 成功/无网/401/403 四条 Robolectric 用例及上传失败 UI 反馈 |

---

## 五、做对了的地方（不要在重构中回退）

1. **服务端双层防穿越**：`store.go:61-118` 词法 `withinRoot` + `verifyRealPath` 解析符号链接/junction 复核，`cachedFinalRoot` 缓存库根真实路径且不缓存失败结果——全仓最扎实抽象。
2. **服务端命令执行零 shell 注入面**：全仓 `exec.Command` 均 argv 切片；`disk_health.go:277-294` PowerShell 脚本是编译期常量；`hotspot.go` Target 枚举白名单后才拼 URI。
3. **凭据生命周期治理**：会话只落 SHA-256（`security.go:66-81`）、闲置锁定 + 绝对寿命、全局口令 90 天硬上限（`config.go:102-112`）、配对码 120s 单次、登录指数退避且持久化、媒体 Cookie 只对 GET/HEAD 生效。
4. **Web 工程质量门禁**：655 单测全绿、vue-tsc / eslint 0 错、无 `as any`/`@ts-ignore`/空 catch；鉴权头统一 `authHeaders()`，媒体直链与 zip 下载走 HttpOnly Cookie 不入 URL；`useAggScope.ts:287-358` 竞态/缓存/三态防护完整。
5. **Android 现代化与护栏**：仓库层 + 连接状态机 + 4 TabController + Room（6 实体）+ Hilt；三路发现端口/魔数/服务名与上游 LinNAS 隔离（`_linnaspro._tcp.`/52780/52781/`LINNASPRO_DISCOVER`）；断点续传异常路径细致；30+ 棘轮护栏 + lint `abortOnError`。

---

## 六、项目后续可做（Roadmap）

### 阶段一 · 本周（安全与数据完整性，最高优先级）

| 序 | 任务 | 关联问题 | 验收 |
|---|---|---|---|
| 1 | 解压任务加账号归属 + 随机 ID + 三处归属校验 + 清理前复核路径 | P0-1 | 两账号互查/互 cancel/互 retry 均 404 的测试 |
| 2 | `SaveConfig` 锁下沉 + 随机临时文件 + settings/WoL 补锁 | P0-2 | 并发保存 `-race` 用例全绿 |
| 3 | 分享页 XSS 转义 + 事件委托 + CSP | P1-1 | 含 `'` 文件名生成 HTML 不含裸单引号字面量的断言 |
| 4 | `shareAbs` 补 `verifyRealPath` + `inVault` | P1-3 | `?p=.linNasVault/...` 与 junction 越界均被拒 |
| 5 | 工作区收尾：`npm run build:embed` → `go build` → 确认 `git status` 干净 | S-P2-9 | 发版产物与源码一致 |

### 阶段二 · 下一迭代（性能与高价值正确性）

| 序 | 任务 | 关联问题 | 验收 |
|---|---|---|---|
| 6 | 抽统一 `resolveReadable` 接入 6 处读接口 | P1-2 | 每个 handler 的 excluded/trash 守卫测试 |
| 7 | Android 两处主线程网络调用迁仓库层 suspend | A-P1-1 / A-P1-2 | StrictMode 无违规，`DataAccessGuardTest` 覆盖 `repo.raw.*` |
| 8 | Web 回收站时间窗 `from` 冻结 + e2e 按 from 过滤 | W-01 | 跨秒请求结果稳定、缓存命中 |
| 9 | 会话列表按角色过滤 + 上传 init 加锁 + vault 配置类接口收 admin | P1-4 / P1-5 / P1-6 | 低权限枚举会话返回 403/仅自身；init+chunk `-race` 用例 |
| 10 | CI 截图基线入库 `snapshots-linux/` + 双目录守卫 + fallback 改 hard fail | A-P1-3 | ubuntu runner `verifyRoborazziDebug` 真正比对通过 |

### 阶段三 · 批量一致性（低成本高收益，可一次提交）

- 服务端 P2：`LastActivity`、limit 溢出、`Retry-After`、viewer PUT/PATCH、路径脱敏、complete 防覆盖、trash 恢复越界（S-P2-1~8）。
- Web P2：分页 `serverOffset`、离线缓存失效、鉴权头顺序、storage try/catch、e2e mock `mtime`→`modTime`、裸按钮基线 316/309 统一（W-02~05/09 + 补充项）。
- Android P2：通知权限守卫、ExoPlayer 剥头、发现快速返回、首页请求并发、Color token 化、巨型控制器再拆（A-P2-3/4/5/7/8/9）。
- 改完统一跑：`go test ./...`、`go vet ./...`、`npm run test` + `vue-tsc` + 相关 e2e、`:app:testDebugUnitTest` + `:app:verifyRoborazziDebug`。

### 阶段四 · 长期技术债（按季度排期）

- **God 文件拆分**：`VaultView.vue`(3836)/`BrowseView.vue`(3726)/`MediaView.vue`(2599)、`security.go`(2253)/`index.go`(1718)、`FileTabController.kt`(1049)/`PlayerController.kt`(1126)；配行数棘轮防回潮。
- **端到端测试基建**：建 Fake 网络层 + `TestAppModule`，补登录/配对/连接/传输/播放全链路（A-P2-12）；Web 补下载协议（`/api/raw` `/api/zip` Cookie）与上传 409/404 e2e。
- **响应式与无障碍**：Android 引入 `windowSizeClass` 覆盖折叠屏 + 200% 字体基线（A-P2-6）；Web 补 375/768/1440 视口与暗色对比度、LCP/帧率测量。
- **文档治理**：`docs/DEVELOPMENT_STATUS.md`、`ARCHITECTURE.md`、`PROJECT_AUDIT_2026-12-07.md` 的版本号与测试数字统一到当前基线；已闭环项（如 N-34 `MaxFileMB` 默认值，实际已修复并有 `config_max_file_test.go`）标注销账，避免每轮重复计。
- **共存真机实测**：与上游 LinNAS 同机/同网段的 mDNS、端口、魔数真机验证（本机核查已全绿，需设备）。

---

## 七、审查方法与口径说明

- 「已验证」= 主理人逐行读取源码确认的行号与逻辑（P0-1、P0-2、P1-1、W-01、A-P1-1、A-P1-3），非转述。
- 评分是三端**相对刻度**，用于横向比较投入优先级，不是官方质量分。
- 历史待办 `docs/TODO_2026-12-11.md` 部分条目已滞后（例：N-34 已修复），本报告以当前工作区源码为准。
- 本轮为只读审查；所有修复建议均为方案设计，未落地代码。需要补丁 diff 或 PoC 验证思路时可基于本报告继续。
