# LinNasPro 项目审查报告（2026-12-21）

> 审查基线：服务端 **2.0.14** / Web **2.5.75** / Android **2.4.102（vc313）**（含当前未提交的工作区改动）。
> 方式：**只读审查，未修改任何代码**。以当前源码为准，对 2026-12-14 / 12-16 / 12-18 的旧审查报告逐条复核，再补做一轮安全、正确性、性能与界面扫描（服务端 Go 路由/鉴权/写路径守卫/限流/空间接口；Web XSS 面/轮询/大文件/打包产物；Android 清单/凭据/TLS/Intent 入口/触控尺寸/测试覆盖）。
> 严重度：**P1** 应尽快修（安全边界 / 数据完整性 / 发布风险）｜**P2** 近期修（体验闭环 / 健壮性 / 测试缺口）｜**P3** 打磨与优化。

---

## 一、总体结论

项目整体处在**较高工程质量**：前几轮审查指出的大多数 P0 / P1 已修复并有回归测试，安全基线（会话哈希、CSP、限流、常量时间比较、路径守卫、Android Keystore 凭据与 TLS 指纹固定）扎实。本轮新发现的核心问题只有一类：**服务端「写路径」缺少回收站守卫的同族遗漏**，与 12-16 审查修掉的「写路径缺 excluded 守卫」（N2-S-2）完全同构，值得优先补齐。

| 维度 | 评价 | 依据 |
|---|---|---|
| 安全 | 强（84） | 鉴权矩阵 + 路由表交叉测试；CSP/安全头/限流/登录锁定/会话哈希；HMAC 常量时间验签；Android Keystore 加密凭据 + TLS 指纹固定；访问日志只记 `URL.Path` 不落 `?token=`。**唯一缺口：写路径未拦回收站目录（见 P1-1）** |
| 正确性 | 较强（80） | 旧 P0/P1 已关闭；新发现写接口 `inTrash` 遗漏；部分 `backup/exists` 未过统一守卫 |
| 性能 | 较好（80） | 路由全懒加载、服务端预压缩 gzip + ETag、Web 轮询均按 `document.hidden` 暂停、连接池与 WAL + `busy_timeout(30s)` + `PRAGMA optimize`；余下主要是 N+1、巨型组件与不可维护风险 |
| 界面/布局 | 良好（82） | 旧 UI 审核（12-18）的 P1 大多已复核修复；剩余是 Android 触控尺寸 42 处偏小、3 个置灰入口、错误原文上屏 |
| 工程/流程 | 中（70） | 145 项改动未提交、发布产物来自未提交树；androidTest 仅 3 文件；二级页快照覆盖为零；部分文档版本口径滞后 |

---

## 二、已复核「已修复 / 不再成立」的旧条目（避免重复上报）

对照当前源码确认以下旧问题已闭环，后续不要再排期：

- Web（12-18 审核）：对话空间窄屏 placeholder 已按 `isNarrow` 切换为「输入消息…」（`SpaceView.vue:249-253`）；媒体工具栏已加「类型」「视图」轴标签（`MediaView.vue:740/766`）；文件详情未选中时不再显示 0 值统计（`DetailPanel.vue:171-180`）；路由 20 个视图全部动态 `import()` 懒加载（`router.ts:14-40`）。
- Web（12-14 审核）：`SpaceView` 轮询与 SSE 在 `document.hidden` 时暂停；对象 URL 创建 7 处 / 释放 9 处；`v-html` 仅 `LnIcon.vue:26`（内置图标）与 `StorageTrendTab.vue:174`（服务端 SVG）两处；无 `innerHTML` 赋值、无 `eval/new Function`、无 `target="_blank"` 缺 `rel`。
- Android（12-18 审核）：共享组件「取消/返回」与 10 个主题名已迁字符串资源（`ThemeStore.labelRes` 已替代中文 label）；播放器操作行 `ActionCell` 已 `maxLines = 1` + Ellipsis；存储页「大文件」清理行已接 `onShowFile`（`StorageScreen.kt:672-678`）；回收站空态已隐藏底部动作区（`TrashScreen.kt:191`）。
- Android（12-14 审核）：`handleSpaceAttachmentSave` 已补 `excluded` 守卫；`Discovery` 已改 400ms 聚合窗；`HomeTabController` 已并发 `async`；`Color.White` 已收口到 `LinNasAccents.onHero`；release 已开 `isShrinkResources = true`。

---

## 三、P1 — 应尽快修

### P1-1（新发现）服务端写接口缺少回收站守卫（与已修的 excluded 遗漏同族）

**位置（均已核对当前源码）：**

| 接口 | 位置 | 现状 |
|---|---|---|
| `POST /api/mkdir` | `server/api.go:1115-1146` | 校验 inVault / excluded / ReadOnly，**无 `inTrash`** |
| `POST /api/rename` | `server/api.go:1148-1190` | 同上，**无 `inTrash`** |
| `POST /api/move`、`/api/copy` | `server/fsops.go:183-287`（目标 198-209、源 228-239） | 同上，**无 `inTrash`** |
| `POST /api/space/attachments/save` | `server/space_attachments.go:253-296` | 有 inVault / excluded / ReadOnly，**无 `inTrash`** |

**对照（这些地方是对的）：** `handleDelete`（`api.go:1234`）、`handleSpaceShare`（`space_attachments.go:37`）、`openSpaceAttachment`（`space_store.go:718`）、上传（`upload.go:425`）、解压（`zip_extract.go:164/696/719`）都检查了 `inTrash`。

**为什么真实可利用：** `nonAdminAllowed`（`api.go:537-553`）把 `/api/mkdir`、`/api/rename`、`/api/move`、`/api/copy` 与 `/api/space/` 写前缀都放给了普通 `user` 角色；`inTrash(abs)` 对 `.linNasTrash` 目录本身及其中任意子路径都返回 true（`trash.go:46-60` + `withinRoot` 含等号 `store.go:176`）。

**影响：**
1. 普通用户可重命名 `.linNasTrash/.meta` 或 `.linNasTrash` 本身 → 回收站元数据（原始路径/大小）失联，已删文件**无法恢复**，且不触发任何审计。
2. `mkdir` 可在回收站目录里制造垃圾；`move` 可把文件直接搬进/搬出回收站，绕过回收站流程与清理策略；`copy` 可把大量数据写进回收站占配额。
3. `attachments/save` 可把对话附件另存到回收站目录里「藏起来」。

**修复建议（约 0.5–1 天）：**
- 抽统一的 `resolveWritable(vpath)`（inVault → excluded → **inTrash** → ReadOnly 四道守卫，仿照已有的 `resolveReadable`），上述 4 个 handler 与 `upload`/`zip_extract` 统一走它，避免再出现「同族遗漏」。
- 纵深防御：在 `excluded()` / `ExcludedAbs()` 里把 `.linNasTrash`、`.linNasVault`、`copyTempPrefix` 临时目录视为内置排除。
- 补回归：`TestWriteHandlersRejectTrashPath`（mkdir / rename 回收站及其子项 / move 目标与源 / copy / 空间附件另存各 1 例），并加一条**源码护栏测试**断言 4 个 handler 函数体内出现 `inTrash`。

### P1-2 发布可追溯性：发布产物来自未提交工作区

- `git status`：`main...origin/main [ahead 2]`，工作区 **145 项变更/新增**（含 `server/ui/dist` 内嵌资源、版本号文件、Android 源码）；刚发布的 `linNasPro-2.4.102-release.apk` / `linNasPro-server-2.0.14-windows-amd64.exe` 均由该工作区构建。
- 风险：产物与任何 commit 无法一一对应，出问题难以回滚对比；远端 `origin/main` 不含这 2 个提交。
- 建议：把这轮改动按「服务端 / Web / Android」拆成 2–3 个提交并推送，打 `v2.0.14` 类 tag 触发 `release.yml`；发版前跑一次 `git status` 确认干净（旧审查 S-P2-9 的同款提醒）。

---

## 四、P2 — 近期修

### P2-1 Android 用户可见文案直接拼原始异常

- 抽样仍存在：`BackupActivity.kt:335/347`（`getString(R.string.backup_server_fail, e.message ?: "")`）、`ChangePasswordActivity.kt:116`、`PreferencesActivity.kt:120/367/386/398/432`，`HomeTabController.kt:113` 把 `e.message` 直接写进状态。
- 影响：断网/超时会让用户看到 `java.net.SocketTimeoutException: timeout` 这类原文。
- 建议：统一走已有 `ErrorText.kt` 的友好文案层，原始异常只进日志；加一条源码护栏测试（禁止 `toast(getString(..., e.message` 形态）。

### P2-2 Android 「我的」页 3 个置灰入口长期占位

- `MeScreen.kt:100/106/118`：`Tasks`、`NewDeviceAlert`、`Help` 均 `enabled = false`，点击提示「即将到来」。
- 建议：要么接上（后两个成本低：新设备告警页可复用现有告警中心；帮助页静态文案），要么从列表移除，避免成品里出现死入口。

### P2-3 Android 触控目标偏小（42 处显式 40/42/44dp）

- 当前源码仍有 **42 处** `.size(40/42/44.dp)` / `.height(...)` / `.heightIn(min = ...)`，与 `docs/ANDROID_UI_DESIGN.md` 的「触控 ≥ 48dp」不符；设置页分区胶囊仍是 `horizontalScroll`（`SettingsScreen.kt:291`），窄屏第 5 项被右缘裁掉。
- 建议：先修高频页（首页搜索/刷新、文件页头、设置胶囊、回收站底栏、分享接收行），并加 `TouchTargetGuardTest`；设置胶囊加两侧渐隐遮罩。

### P2-4 Android 测试与快照缺口

- `androidTest/` 仍只有 **3 个文件**，主链路（登录→配对→浏览→上传/下载→播放）无端到端仪器测试；Roborazzi 快照只覆盖 9 个页面/组件、48 张，Space / Vault / Backup / Storage / Login 等 20+ 页零快照。
- 登录页未设 `windowSoftInputMode="adjustResize"`，`LoginScreen` 也无 `imePadding()`（仅 ShareActivity 等设了）——键盘是否遮挡「跳过/登录」需真机确认。
- 建议：先补 `Space / Vault / Trash / Login / Search` 五页快照基线；再建 `TestAppModule` + Fake 仓库层补 4 条主链路 Robolectric 用例。

### P2-5 对话空间双端仍存在的功能/对齐缺口（承接上轮核对表）

| 缺口 | 位置 | 建议 |
|---|---|---|
| Android 会话列表无筛选输入、无「我的设备 / 单聊 / 群聊」分组 | `SpaceHomeScreen.kt` | 对齐 Web `SpaceConversations.vue` 的筛选/分组 |
| Android 附件操作条 3 图标（下载/保存/复制）都打开同一个面板，且「复制」复制的是 **文件名** 而非链接 | `SpaceChatScreen.kt` | 下载/保存直接执行；「复制」改为复制可访问链接或改为「复制文件名」并改文案 |
| Android 合并转发 / 引用树 / 保险箱高级入口仍是占位 toast | `SpaceProtoSheets.kt` | 查清是设计稿要求还是遗留，未做则隐藏或标「即将上线」 |
| Android 预测性返回仅聊天页启用 | `AndroidManifest.xml:110` | 其余二级页按需开启 `enableOnBackInvokedCallback` |
| 收藏 / 归档为端内本机存储（Web `localStorage` / Android `SharedPreferences`），不跨端 | `SpaceView` / `SpaceHomeFlows` | 若要跨端一致，需服务端 `space_stars` / `space_archive` 表（M）；短期至少在 UI 标注「仅本机」 |
| Web 收藏不随搜索词筛选 | `SpaceView` / `SpaceConversations.vue` | 与 Android 行为对齐 |

### P2-6 服务端对话空间 N+1 查询

- `handleSpaceAttachmentsZip`（`server/space_handlers.go:713-715`）对每个 `seq` 单独 `QueryRow` 校验归属；`space_handlers.go:327-333`、`:460-476` 同样是循环内逐条查。大选择量（几百条）会放大 SQLite 往返。
- 建议：改成一次 `SELECT ... WHERE seq IN (?,?,...)` 建 map；顺手给单次请求 `seqs` 加数量上限（如 ≤500，超限 400）。

### P2-7 `backup/exists` 未过统一守卫（低风险，顺手收口）

- `server/backup_exists.go:14-42`：`Resolve(dir)` 后直接查索引与回收站文件名，没有 inVault / excluded / inTrash 判断。目前因索引本身不含这些目录，泄漏面有限；但一旦索引口径变化（例如以后索引回收站）就会变成路径探针。
- 建议：换用统一入口（与 P1-1 同批抽的 `resolveWritable`/读守卫）。

### P2-8 Android 外部入口小加固

- `MainActivity` 为 `exported="true"`，`consumeOpenVpath`（`MainActivity.kt:385-390`）会接受**任意应用**通过 `open_vpath` extra 发起的导航（仅限制 `/lib` 前缀）。风险低（越权路径服务端仍校验），但可被恶意应用把界面切走/试探路径。
- 建议：改为内部专用、非导出的转发 Activity，或校验 `Intent` 来源（`getLaunchedFromPackage`，API 34+；低版本用显式组件约束）。
- `usesCleartextTraffic="true"` 全局开启（`AndroidManifest.xml:43`）：LAN 场景可理解，但 HTTP 下 `X-Token` / `?token=` 在局域网明文传输；建议配对页/设置页对 HTTP 连接给出明确提示并引导开启服务端 `tlsEnabled`（Android 端 TOFU 指纹固定已就绪）。

---

## 五、P3 — 打磨与性能优化

### 5.1 Web

| 项 | 现状（实测） | 建议 |
|---|---|---|
| 巨型组件 | `VaultView.vue` 3563 / `BrowseView.vue` 3221 / `MediaView.vue` 2281 / `StorageOverviewTab.vue` 2043 / `OverviewView.vue` 1789 / `SpaceView.vue` 1653（守卫上限 1800，余量仅 8%） | 按 12-16 拆分踩坑经验，**纯逻辑先抽 `.ts`（不改模板）**，小步提交 + 每次 `vue-tsc`；优先 `VaultView` 与 `SpaceView` |
| 图片懒加载 | 53 个 `<img>`，仅 24 个带 `loading=` | API/缩略图列表里的 `<img>` 统一加 `loading="lazy" decoding="async"`，头像与首屏图保持 eager |
| `v-html` 两处 | `LnIcon.vue:26`（内置常量，安全）；`StorageTrendTab.vue:174`（`trendSvg` 来自服务端） | 在服务端生成趋势 SVG 时对任何标签/文本做 XML 转义并加单测（目前看是数值图表，风险低） |
| 打包体积 | `server/ui/dist` 117 文件 / 1.8 MB，最大 chunk `BrowseView` 175 KB、`index` 154 KB；路由全懒加载；服务端已预压缩 gzip + 强 ETag | 无需进一步拆分；保持重型弹窗 `defineAsyncComponent` 用法 |
| 轮询 | 6 处页面级 + 3 处全局，全部在 `document.hidden` 时跳过；对象 URL 7 建 9 释 | 已达标，不建议再动 |

### 5.2 Android

| 项 | 现状 | 建议 |
|---|---|---|
| 启动性能 | `docs/BASELINE_PROFILE.md` 仍是「未生成 baseline-prof.txt / 未接 macrobenchmark」（3 项未勾） | 真机跑 `:app:generateBaselineProfile` 入库，冷启动可省几十到上百毫秒 |
| 大文件 | `MainActivity.kt` 1092 / `SpaceChatScreen.kt` 986 / `StorageScreen.kt` 942 / `FileTabController.kt` 904 | 继续按「控制器逻辑外移到扩展文件」的既有模式，把 Space 列表渲染与输入条分开 |
| 快照/无障碍 | 仅 9 页基线；TalkBack 仅靠 `contentDescription` 局部覆盖 | 结合 P2-4 补基线；挑 3 条主链路（登录、发消息、播放）做 TalkBack 走查 |

### 5.3 服务端

- 静态资源已做**预压缩 gzip + 强 ETag + If-None-Match**（`server/ui_handler.go`），访问日志只记 `Path`（`api.go:352-361`），无需改。
- 性能基线：`docs/PERF_BASELINE_2026-12.md` 的 24.5 万档仍需目标机实测（BL-022 未完全收口）。

### 5.4 文档口径

- `docs/ROADMAP_BACKLOG.md:3` 基线仍写「2.0.1 / 2.4.88 / 2.5.62」，现已是 2.0.14 / 2.4.102 / 2.5.75；`ANDROID_ACCEPTANCE_SIGNOFF.md`、`BASELINE_PROFILE.md` 勾选框未更新；`i18n-baseline.txt` 头部注释的处数/文件数与实际行数需核对。
- 建议每次版本号变更时同步 `DEVELOPMENT_STATUS.md` 与 Backlog 基线，避免下次审查再以旧数字为锚。

---

## 六、建议落地顺序

1. **批次 1（0.5–1 天，安全/数据完整性）**：P1-1 统一写路径守卫 + 回归与护栏测试；顺手收 P2-7。
2. **批次 2（0.5 天，流程）**：P1-2 提交推送 + 确认发版流程；同步文档基线（5.4）。
3. **批次 3（1–2 天，Android 体验）**：P2-1 错误文案层、P2-2 三个置灰入口、P2-3 触控尺寸（先高频 5 页）、登录页 `adjustResize` 真机验证。
4. **批次 4（功能闭环）**：P2-5 对话空间缺口（Android 会话筛选/分组、附件复制语义、收藏/归档跨端方案拍板）；P2-6 服务端 N+1。
5. **持续**：P2-4 快照/仪器测试补齐、5.1 Web 纯逻辑拆分、5.2 Baseline Profile。

---

*本报告为只读审查结论，所有行号对应当前工作区（含未提交改动）；提交后行号可能漂移，请按函数名定位。*

---

## 追加：按建议推进（2026-12-21 第三轮，随 2.0.17 / 2.5.78 / 2.4.105 发布）

| 建议项 | 状态 | 说明 |
|---|---|---|
| ② 保险箱导出异步化 | 已完成 | 服务端 `async=1` 任务 + `status` 进度 + `cancel` 取消 + 2 并发闸门 + 同文件任务/结果复用；Web 与 Android 改为轮询进度、可取消并通知服务端清理残片 |
| ③ Android 智能画质 | 已完成 | 局域网（私有网段 / localhost / .local / IPv6 链路本地与 ULA）默认原画，记忆的转码档不再自动套到每个视频（保留给外网）；首次提示可手动切换；手动选转码档提示可能较慢可切回原画 |
| ④ 转码失败自动降档 | 已完成 | 画质档位触发的转码流失败后自动切回原画重载并提示「转码播放失败，已自动切回原画」，保进度、不改写已保存偏好 |
| ⑫ 并发压测 | 已完成（自动化） | `TestVaultTempAsyncConcurrencyStress` 6 个导出任务并发，峰值并发 ≤2、全部完成、无文件泄漏；`go test ./...` 全绿 |
| ① 真机回归 | 待真机 | Android 2.4.105 + Web 视频播放、预测性返回与键盘阈值需真机 / 实机确认；链路已有自动化覆盖 |
| ⑥ 截图基线 / ⑦ Baseline Profile | 待 CI / 真机 | Space / 登录 / 搜索截图基线需 Linux CI 录制；Baseline Profile 与冷启动需真机 macrobenchmark（见 `BASELINE_PROFILE.md`） |
---

## 处理进展（2026-12-21 第二轮：P2 / P3 收口）

| 项 | 状态 | 说明 |
|---|---|---|
| P1-1 写路径回收站守卫 | 已完成（2.0.15） | `resolveWritable` 统一 mkdir/rename/move·copy/附件保存/收件箱归档/保险箱导入导出 + `writable_guard_test.go` |
| P1-2 发布可追溯性 | 已完成（2.0.15） | 拆提交推送 + `v2.0.15` tag；本轮续打 `v2.0.16` |
| P2-1 异常文案上屏 | 已完成 | `ErrorText.reason(context, e)` / `reason(e)` 重载；批量收口 40+ 文件；`ErrorTextGuardTest` 护栏 |
| P2-2 我的页置灰入口 | 已完成 | 新设备提醒→告警中心；帮助→新增 `HelpActivity`（静态说明 + 引导入口）；未实现的 Tasks 从列表移除；`MeScreenTest` 更新 |
| P2-3 触控目标 | 已完成 | 基线剩余 6 处（MediaHeader / VaultPanels / VaultScreen）提到 48dp，`touch-target-baseline.txt` 清零；设置胶囊渐隐已具备 |
| P2-4 测试与登录页键盘 | 部分完成 | 登录页 `imePadding` + `adjustResize` 已做；新增 `P2FlowsTest` 7 例（登录输入/错误文案/设置明文警示/帮助页/内部导航）；Space、Login、Search 截图基线需 Linux CI 环境录制（本机无设备），已在 `BASELINE_PROFILE.md` 登记 |
| P2-5 上轮清单 | 已完成（2.0.15） | 会话筛选分组、附件动作拆分、合并记录/引用树/保险箱入口、预测性返回、归档同步、Web 收藏筛选 |
| P2-6 循环查询 | 已完成 | `messagesMetaBySeqs` / `messageAttachmentsBySeqs` 批量 IN 查询；删除/转发/打包限单次 500 条；`space_batch_guard_test.go` |
| P2-7 backup/exists 守卫 | 已完成 | `handleBackupExists` 改走 `resolveWritable` + 测试 |
| P2-8 外部入口加固 | 已完成 | `InternalNav` 进程内通道 + API 34 来源校验，外部 `open_vpath` Intent 失效；`/lib` 前缀与 `..` 校验；设置页非 TLS 时显示明文风险警示 |
| P3 Web | 已完成 | 列表图片补 `loading="lazy" decoding="async"`；SpaceView 纯逻辑抽到 `spaceModel.ts`（+单测）；图表颜色/标签 XML 转义（server 侧 SVG 由 `web/src/lib/charts.ts` 生成，无服务端 SVG 接口）+ 注入回归测试 |
| P3 Android / 文档 | 已完成可做部分 | 触控基线清零；`BASELINE_PROFILE.md` / `DEVELOPMENT_STATUS.md` / `ROADMAP_BACKLOG.md` 口径同步；Baseline Profile 与 5 页截图基线需真机/Linux CI，明确登记未做原因 |

---

## 追加：视频播放故障与性能（2026-12-21 同批修复，随 2.0.16 / 2.5.77 / 2.4.104 发布）

| 现象 | 根因 | 修复 |
|---|---|---|
| 保险箱外视频全部「播放失败」 | 2.0.15 `handleStream` 普通路径分支用 `:=` 遮蔽外层 `abs`，ffmpeg 收到空输入立即退出，HTTP 已回 200 空流；任何走转码的普通视频（Android 记住的 2K 增强档、非原生容器）全挂 | 抽出 `streamSource` 返回真实绝对路径，`stream_source_test.go` 锁死 `-i` 参数非空 |
| 局域网也慢、经常卡顿 | ① 硬件编码器探测源 `testsrc` 为 rgb24，AMF 初始化报错致探测恒失败、永远 libx264 软件编码（1080p→1440p 增强转码跟不上实时）；② 大文件保险箱导出慢（32KiB 读导致 64KiB 块解两遍） | 探测参数补 `-pix_fmt yuv420p`（本机 AMF 实测 2K 增强约 75fps）；保险箱导出改 512KiB 缓冲 + 单块解密缓存 |
| 保险箱内部分视频播放失败 | 2.4.103 对所有保险箱视频先整文件解密导出，4.9GB 导出约 5 分钟，Android 共享客户端 60s 读超时打断被吞成空串 → 退回仅发原生字节的直链，非原生容器必失败 | Android / Web 均改为直链优先、仅解码失败才导出；Android vaultTempUrl 用 30 分钟超时派生客户端并 toast 提示；Web PlayerModal 导出成功后保进度续播 |
---

## 追加：按建议推进（2026-12-21 第四轮：2 / 5 / 6 / 7 / 8 / 13 / 12，随 2.0.18 / 2.5.79 / 2.4.106 发布）

| 建议项 | 状态 | 说明 |
|---|---|---|
| ② Web 导出进度加取消按钮 | 已完成 | 进度 toast 带「取消」动作；取消通知服务端并停止任务，不再误报加载失败 |
| ⑤ 视频缓冲与起播 / seek 优化 | 已完成 | 服务端 ffmpeg `-force_key_frames 2s` + `-flush_packets 1`；Android LoadControl 起播 0.7s / 重缓冲 1.5s / 预读 60s、HTTP 连接失败重试、加载错误策略重试 5 次；Web `<video preload="auto">` |
| ⑥ 转码缓存与并发调度复用 | 已完成 | 缓存命中刷新 mtime + `X-Transcode-Cache: hit`；`.part` 在拿到单飞执行权后截断复用并清残片；存在活跃播放转码流时导出让路 |
| ⑦ 保险箱导出增强 | 已完成 | 队列位次 / 速率 / ETA、`/api/vault/temp/jobs` 任务列表、Web/Android 失败自动重试一次、进度气泡显示详细信息 |
| ⑧ 真实并发压测 | 已完成 | `LINNAS_STRESS=1` 3 路真实 ffmpeg 转码 + 3 路 16MiB 导出并发：0 失败，stream TTFB 337–343ms，导出 16.1–18.0 MB/s（`docs/PERF_STRESS_2026-12.md`） |
| ⑬ 异步导出安全收尾 | 已完成 | 20 次/分钟限流 + `Retry-After`；pending/running 超时失败；孤儿残片清理；export/cancel 审计；越权隔离回归 |
| ⑫ 巨型组件继续拆分 | 部分完成 | `PlayerModal.vue` 样式外移 `playerModal.css`；Android 导出逻辑拆出 `PlayerVaultExport.kt`；Web 导出文案纯函数拆出 `vaultExportText.ts`；`SpaceView.vue` 维持在 1800 行守卫内（约 1637 行），后续可继续拆列表渲染 |