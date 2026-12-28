## 服务端 2.0.83 / Web 2.5.137 / Android 2.4.162 vc373（2026-12-29）

保险箱导入 / 导出健壮性加固（本轮仅服务端改动）：

- **导出原子落盘，崩溃不再留下半截明文**：单文件解密先写目标目录隐藏临时文件（`.linnas-tmp-*`），核对明文字节数、`Sync` 与关闭成功后再原子改名；目录导出先解密到隐藏临时目录，整棵树成功后再改名为最终目录。失败、容器截断、磁盘写满或进程中途退出都不会留下「看起来完整实际残缺」的文件，也不会误删已有同名文件。
- **导入 / 导出串行互斥与冲突不覆盖**：保险箱搬运加全局互斥，避免同步接口与后台任务同时抢目标名；导出遇到同名目标自动改名（`name (1)`），同一目录解出同名文件也自动改名；解出的显示名清洗 `/`、`\`、结尾点 / 空格与非法名，阻止旧容器把文件写到目标目录之外。
- **同名目录导入不再合并覆盖**：仅在目标目录内容确为源目录子集（跨盘复制中断的半成品）时续写原目录，且续写遇到内容不同的同名文件会先改名保留旧文件；否则一律导入为唯一新目录（`目录 (1)`），不会覆盖用户已有同名目录。
- **大量文件导出 / 导入性能与竞态修复**：任务条目超过 200 时逐项完成不再强制重写整个 `vault_tasks.json`，改为 2 秒节流并在结束时强制落盘，避免大量小文件导出产生上万次全量 JSON 写入；后台导出任务重新校验目标目录可写与只读库；任务暂停状态改在锁内读取，消除与暂停 / 恢复并发读写的数据竞争；同批导入去重表在成功后即时更新。
- **测试**：新增 `server/vault_transfer_safety_test.go` 覆盖截断容器导出保留旧目标、导出目录不覆盖已有目录、导入同名目录不合并、导出名清洗；现有目录续写回归保持通过。`go vet ./...` 与全量 `go test ./...` 通过；Web 2.5.137 / Android 2.4.162 不变。

## 服务端 2.0.82 / Web 2.5.137 / Android 2.4.162 vc373（2026-12-29）

对话空间压缩包 / APK 传递与下载链路修复：

- **Android 修复 APK / ZIP 下载失败**：此前点击 APK 或打包下载时直接把 `.apk`/`.zip` 的 MIME 交给 SAF 创建文档，部分 ROM 的 `MimeTypeMap` 缺失或目录授权失效会返回空，表现为刚拿到 200 响应就报「操作失败」。现统一走 `DownloadMime` 显式映射（APK、ZIP、RAR、7Z、TAR、GZ 等），SAF 创建失败时用 `application/octet-stream` 重试，仍失败则自动回退到应用私有下载目录继续完成，并保留暂停 / 续传 / 重试；系统 DownloadManager 的 `dirType` 参数一并修正。
- **对话空间支持压缩包与 APK**：Android 输入区新增「压缩包 / 安装包」快捷选择入口（支持 ZIP/RAR/7Z/TAR/GZ/APK 及 octet-stream 兜底），普通文件入口仍可选任意文件；Web 拖拽区与入口提示明确支持压缩包、APK；附件下载统一走 `TransferService`，避免签名过期和系统下载器目录错误；Android / Web 均可直接发送并经消息附件下载。
- **「我的文件」忽略 LinNasProMax 创建的目录**：服务端列表、索引、打包下载、只读 / 可写守卫、直链、票据、上传与删除全部忽略 `.linNasMaxTrash` 与 `.linNasSpace`，不再显示另一个项目创建的隐藏目录。
- **测试**：新增 `server/foreign_hidden_test.go` 与 Android `DownloadMimeTest`；Go `go vet` / 全量测试、Web 1096 项单测、Android 单测与构建通过。
## 服务端 2.0.81 / Web 2.5.136 / Android 2.4.161 vc372（2026-12-25）

服务端全面核对：权限与隐藏路径守卫、并发与持久化健壮性、性能细节（本轮仅服务端改动）：

- **隐藏路径守卫补齐**：`/api/ls` 拒绝 `vpath=/lib1/.linNasTrash` 直接列出回收站物理文件与元数据；`/api/media/doc` 与 `/api/media/doc/asset` 改走 `resolveReadable`，不再绕过保险箱 / 排除目录 / 回收站读取 `.txt` / `.epub` 正文或内嵌图片；`POST /api/favorites` 新增收藏改用只读守卫，隐藏路径返回 403 且不落库；合集封面更新补排除目录检查；公开分享目录列表与回退封面补 `inVault` 检查；外置工具激活 `requireToolTargetFile` 改走只读守卫，隐藏路径不再签发无效票据；写操作统一补回收站守卫。
- **并发与取消修复**：ZIP 打包并发闸门此前在启动协程前就释放，4 并发上限实际失效，现移入执行协程内释放；ZIP 任务取消增加 `sync.Once`，多端并发取消不再重复关闭通道导致 panic；收集箱 `ReserveUpload` 返回深拷贝避免调用方改写共享状态。
- **进度落盘不丢尾**：文档阅读进度与播放进度的 2 秒合并写盘改为 `saveTimer`，窗口内没有后续请求时也会自动落盘；显式 `flush` 会停止定时器，写失败只记日志不阻塞请求。
- **元数据原子写盘**：用户表 / 登录锁定 / 会话、分享、收集箱、保险箱、设备、系统设置、告警、vault.json 等落盘统一改为 `writeFile0600Atomic`（临时文件 + fsync + rename），降低断电或崩溃时 JSON 被截断的风险。
- **回收站超长文件名**：原文件名接近系统组件上限时，物理名按确定性规则截断（保留短扩展名），完整原名仍存 meta；列表、恢复、按龄 / 容量清理、彻底删除统一走新 helper，修复超长名无法入回收站 / 恢复的问题；移动入回收站后补目录缓存失效。
- **目录缓存与其它一致性**：收藏夹、合集、收集箱、上传、保险箱导出、WebDAV、ZIP 解压、空间附件、文件操作等链路修正缓存失效、边界条件与错误处理；分享访问策略改为事务化落盘。
- **测试**：新增 `server/server_audit_guards_test.go`、`server/deferred_save_test.go` 与 `server/hardening_test.go`；`go vet ./...`、`go test ./... -count=1` 全量通过。

## 服务端 2.0.80 / Web 2.5.136 / Android 2.4.161 vc372（2026-12-25）

Android 端逐页核对修复与异常反馈打磨（本轮仅 Android 改动）：

- **通知中心深链与刷新**：`/search` → 搜索页、`/browse` → 文件页、`/settings` → 系统设置页（原映射到个人中心），此前点击搜索 / 浏览类通知无反应；刷新加请求令牌防慢响应覆盖新结果，并统一走 `notifySort` 排序。
- **收藏切换失败不再伪装成功**：`ServerFavorites.toggle` 服务端失败改为返回 `null`，文件详情、图片查看器、搜索结果动作、文件页更多菜单、收藏夹取消收藏统一提示失败；此前失败仍弹出「已收藏 / 已取消收藏」甚至执行刷新。
- **图片查看器防串页**：快速翻页时 EXIF / 库信息 / 收藏态只允许当前页写回，详情弹层不在已翻页后弹出旧图；收藏态改读服务端（断网回退本机缓存），切换失败给出提示且不污染新图的收藏状态。
- **合集 / 收藏夹读取失败提示**：合集列表与详情、收藏夹列表与收藏夹详情、封面选择器、加入合集选择器读取失败时不再显示成「暂无内容」或「合集不存在」，保留已有数据并提示「加载失败」；合集与收藏夹请求加令牌，避免来回切换时旧响应串页。
- **文件详情收藏对齐**：收藏态优先取服务端数据，断网回退本地缓存；失败提示不再误报。

## 服务端 2.0.80 / Web 2.5.136 / Android 2.4.160 vc371（2026-12-24）

全项目逐页核对与细节修复（本轮仅 Web 改动，Android 保持 2.4.160）：

- **反馈通道文案对齐只读配置**：反馈表单在通道未就绪时不再提示「配置 GitHub 仓库与 Token」，改为提示稍后重试或联系管理员检查通道状态；管理员提示只读查看下方状态，普通用户提示前往「系统设置 → 反馈与建议」检查。
- **阅读器目录正倒序偏好持久化**：目录倒序从 localStorage 恢复，切换书籍不再被重置为正序，偏好键 `linnas.doc.tocDesc.v1` 走 `safeStorage`。
- **书架书单管理防串扰**：切换管理面板书单、新建书单时清空候选搜索词，避免上一书单的搜索残留把新书单候选全部过滤；两个搜索框补充 `type="search"` 与 `aria-label`。
- **上传收集箱入库与撤销闭环**：入库接口返回 `errors` 而非抛异常且全部失败时给出失败数量与排查提示；撤销入库后若当前条目已不在待审核列表，自动关闭详情弹窗，不再显示空壳。
- **回收站 E2E 跨午夜稳定性**：修正测试夹具「今天」数据固定用 `now-5h` 在凌晨落到昨天的问题，改为按本地零点构造当天时间戳。
- **验证**：Web ESLint / 142 个测试文件 1096 项 / `npm run build` 通过；Go `go vet` 与全量测试通过；Android 全量单测与 `lintDebug` 通过；Playwright 全量 330 项通过（首轮 4 项失败中 3 项为并发高负载超时、1 项为跨午夜夹具问题，修复后复跑通过）。

## 服务端 2.0.79 / Web 2.5.135 / Android 2.4.160 vc371（2026-12-24）

更新失败重试、触控目标 / 大字号适配与大库索引基准：

- **Android 更新检查失败可直接重试**：检查更新进入错误态时除错误文案外新增「检查更新」按钮，无需退出页面重新进入即可重试；错误态沿用已有 `vc_check_update` 文案。
- **Android 无障碍与折叠屏细节**：反馈页分类 / 页面胶囊与检查更新页后台间隔胶囊的最小高度提升到 48dp，满足 TalkBack / 大字号下的触控目标建议；后台检查间隔选项由单行 `Row` 改为 `FlowRow`，窄屏或大字体下自动换行不再横向裁切。
- **服务端大库索引性能基准**：新增 `server/index_bench_test.go`，用合成存储库度量万级规模全量 staging 扫描与单文件增量更新；本机 5000 文件全量 staging 约 180ms / 9MB 分配，单文件 `updateSubtree` 约 10ms。
- **核对既有更新与门禁能力**：Android 更新页已展示待装版要点与多版本历史日志（`/api/app/version` 的 `history`），Web 更新面板在无更新时已提供 GitHub Release 链接；GitHub Actions 已包含 `:app:verifyRoborazziDebug`、`:app:lintDebug`、全量 Playwright 与带 secrets 条件注入的发布流程，本轮核对通过无需改动。

## 服务端 2.0.78 / Web 2.5.135 / Android 2.4.159 vc370（2026-12-24）

反馈历史、Web 更新包流式落盘与 Android lint 基线清理：

- **反馈「我的反馈」跨端历史**：服务端新增 `DataDir/feedback_history.json` 按账号保存提交记录（最多 100 条，仅存分类 / 标题 / 平台 / 版本 / Issue 编号与链接，不存联系方式与诊断信息），新增 `GET /api/feedback/history`（任意登录角色可读自己的记录）；Web 反馈表单与 Android 反馈页底部新增「我的反馈」列表，展示 `#编号 · 分类 · 平台 · 日期` 并可点击打开 GitHub Issue，提交成功后自动刷新；旧版服务端无该接口时客户端静默降级。
- **Web 更新包流式落盘**：`pickUpdateFileSink` 接入 File System Access API（`showSaveFilePicker`），`ServerUpdateDownloadSession` 支持 `UpdateFileSink` 边收边写用户选择的文件，增量 SHA-256 校验通过后才 `commitSink()` 提交，校验失败 / 取消 / 异常调用 `abortSink()` 不留下半成品；暂停 / 继续沿用同一写入端，服务端忽略 Range 返回 200 或 416 时 `truncate(0) + seek(0)` 重置；Firefox / Safari 等不支持时自动回退 Blob 下载。
- **Android lint 基线 407 → 182**：清理 227 条未使用字符串资源（`values/strings.xml` 与 `values-en/strings.xml` 同步删除）、1 条未用字符串 `vc_resume_expired`，并把 `vc_bg_hours` 的 `PluralsCandidate` 误报标记 `tools:ignore`；`LintGateTest.BASELINE_CEILING` 从 407 下调到 182，剩余 69 条 `UnusedResources` 多为 Compose 主题色 / 旧 dimen / style 等受生成器或运行时约束的资源。
- **测试与验证**：Go 新增 `feedback_history_test.go`（账号隔离 / 上限 / 重启持久化 / 提交后记录）与全量测试通过；Web 新增 `system.update.test.ts` 流式写入端用例（边收边写、commit、取消 abort）、`feedback.spec.ts` 历史条断言，ESLint / vue-tsc / build 通过；Android 编译、全量单测与 lint 通过。

## Android 2.4.158 vc369（2026-12-24）

- **修复 Android「反馈与建议」进入时报错**：`FeedbackActivity` 遗漏了 `AndroidManifest.xml` 注册，`FeedbackActivity.start()` 会抛出 `ActivityNotFoundException`；现已补上清单声明（`Theme.LinNasPro.Child`、`windowSoftInputMode=adjustResize`、横竖屏 `configChanges`），页面可正常打开并加载反馈通道状态。
- **补充守卫**：`FeedbackAndTicketGuardTest` 新增「反馈页必须在清单中注册」，防止清单声明再被遗漏；本次仅 Android 端变更，服务端 2.0.77 与 Web 2.5.134 不变。

## 服务端 2.0.77 / Web 2.5.134 / Android 2.4.157 vc368（2026-12-24）

更新体验增强（二批）：Android 更新包断点续传与后台检查设置、Web 更新历史与下载内存优化：

- **Android 更新包断点续传**：下载更新包时保留 `.part` 分片，暂停/失败后继续下载会带 `Range: bytes=<已收>-` 续传（服务端本地 APK 走 `ServeContent`、GitHub 代理透传单段 Range，206 追加、200 自动归零重下、416 断点失效清分片重下）；新增 `ui/version/UpdateDownloader.kt` 与 `UpdateDownloadController.kt`，检查更新页提供「暂停下载 / 继续下载 / 取消下载」，暂停保留分片、取消删除分片，页面销毁中止请求但保留断点；同时修复下载速度一直显示 `—`（此前未调用 `SpeedMeter.update`）。
- **Android 后台更新检查设置**：检查更新页新增「后台更新检查」卡片——自动检查总开关、检查频率（6 / 12 / 24 / 72 小时）、仅 Wi-Fi 下检查、发现新版本时通知；`ui/version/UpdateSettings.kt` 持久化配置，`UpdateCheckWorker` 按设置生成周期任务与网络约束（仅 Wi-Fi 用 `NetworkType.UNMETERED`），开关 / 频率 / 仅 Wi-Fi 变化时取消旧任务重新排期；修复 `LinNasApp` 中 `Prefs.init` 晚于 `UpdateCheckWorker.schedule` 导致启动首次读取不到设置的问题；`SubSwitch` 支持整行点击切换。
- **Web 更新历史与上次结果**：`stores/update.ts` 持久化最多 20 条更新记录（检查 / 下载 / 应用 / 回滚 / 清理，含版本、成功与否、失败原因与时间）；检查更新面板新增「上次更新结果」与可清空的「更新记录」列表；应用 / 回滚接口返回 `ok=false` 时按失败处理并记录原因；同步调整 `settings.spec.ts` 更新相关断言改用 `data-testid`，避免与历史详情文本重复命中。
- **Web 大更新包下载内存优化**：新增 `lib/sha256.ts` 纯 TS 增量 SHA-256，`downloadServerUpdate` 与 `ServerUpdateDownloadSession` 在接收分片时边收边算摘要，并直接把分块数组交给 `Blob` 拼装——去掉整包 `merged` 字节拷贝与 `crypto.subtle.digest` 的二次内存占用，且在非安全上下文（无 `subtle`）也能计算校验值。
- **测试与验证**：Go `go vet ./...` 与全量测试通过；Web Vitest 142 个文件 1095 项、ESLint、`npm run build` / `build:embed`、Playwright `settings.spec.ts` 15 项通过；Android 全量单测 1321 项与 `:app:lintDebug`（0 error / 0 warning）通过；新增 `UpdateDownloaderTest`（续传决策 / Content-Range / 文件名 / 频率归一化 / 重排条件）、`sha256.test.ts`、`updateHistory.test.ts` 与版本页暂停 / 设置交互测试，并同步更新 `TokenUrlTest` / `UpdateIntegrityTest` 守卫到新的下载器文件。

## 服务端 2.0.76 / Web 2.5.133 / Android 2.4.156 vc367（2026-12-24）

更新签名默认生效、升级失败自动回滚、灰度分批发布、Android EPUB 内嵌图片与 CI 门禁完善：

- **修复自更新助手不执行（2.0.76）**：根因是写入 `update/apply-update.ps1` 时未带 UTF-8 BOM——Windows PowerShell 5.1 会把无 BOM 的 `.ps1` 按系统 ANSI（中文环境 GBK）解码，UTF-8 中文字节吞掉后续换行导致脚本语法错误、助手静默退出，表现为 apply 后服务端已退出但 exe 未被替换；现改为 UTF-8 with BOM 写入并新增单测锁定。同时助手改用 `CREATE_NO_WINDOW | CREATE_NEW_PROCESS_GROUP` 启动（不再使用会让无控制台 PowerShell 5.1 静默退出的 `DETACHED_PROCESS`），替换 exe 改为带重试的 `Replace-File`（容忍进程退出瞬间的文件锁），并在替换/回滚异常时自动拉起当前 target，避免服务失联。从 2.0.74 首次升级需手动替换一次 exe，2.0.76 起自动更新/回滚可正常使用。

- **更新包签名开箱即用**：`scripts/release.ps1` 在存在 `release/update-signing.key`（或 `LINNAS_UPDATE_SIGNING_KEY`）时推导 Ed25519 公钥并通过 `-ldflags -X main.updateBuiltinPubkey=...` 内置进服务端 exe；发布包默认即可校验官方更新包签名，`LINNAS_UPDATE_PUBKEY` 仍可覆盖。`server/tools/signupdate` 新增 `-pubkey` 仅打印公钥（不输出私钥），发布流程自动生成 `.sig` 资产。
- **更新失败自动回滚**：自更新助手在替换并重启新版后轮询 `/api/health` 与期望版本号 45 秒；若新进程退出、端口不通或版本不符，自动停止新进程、恢复 `.bak` 并重启旧版，写入 `update/auto-rollback.txt` 标记，旧版启动后不再误报「可回滚」。手动回滚不触发二次自动回滚。
- **灰度 / 分批发布**：GitHub Release 正文写入 `<!-- rollout: 30 -->` 表示仅向 30% 设备推送（正式通道生效，`beta` 抢先通道始终全量，`LINNAS_UPDATE_ROLLOUT_FORCE=1` 可强制命中）；设备分桶由主机名 + 仓库稳定哈希得到，`/api/app/server-version` 返回 `rolloutPercent/rolloutBucket/rolloutEligible` 并在未命中时给出可读说明。
- **Android EPUB 内嵌图片**：`docRead` 对 EPUB 自动带 `assets=1`；浏览/阅读器「小说阅读空间」滚动模式与横竖分页模式渲染 `[[img:<assetID>]]` 占位为自适应图片块（`LinNasProClient.getBytes` 带 `X-Token` 请求 `/api/media/doc/asset`，`BitmapFactory` 解码 + 24 张 LRU 内存缓存与主题化边框/占位/失败提示），听书跳过图片段并顺延到下一段正文。
- **CI / 发布门禁**：`ci.yml` 的 Windows 服务端构建补 `-H windowsgui`，Android 单测步骤增加 `:app:lintDebug`；`release.yml` 支持从 `UPDATE_SIGNING_KEY` / `LINNAS_FEEDBACK_REPO` / `LINNAS_FEEDBACK_TOKEN` secrets 注入签名、内置公钥与反馈配置，并在上传前删除临时私钥。
- **测试与验证**：Go `go vet ./...` 与全量测试通过（唯一一次失败是 `TestPairClaimRejectsDeadIssuer` 的 Windows TempDir 清理竞态，孤立复跑通过）；Android 全量单测 0 失败、`:app:lintDebug` 0 error / 0 warning（407 条基线过滤）；新增服务端灰度解析/分桶、内置公钥回退、助手自动回滚脚本断言、脚本 UTF-8 BOM 断言与进程创建参数断言；Android 新增 `EpubImageMarkersTest`。隔离实例实测真实自更新（GitHub 源经本地模拟 API：版本检测 → 验签 `verified` apply → `/api/health` 2.0.76 → 手动回滚 → `/api/health` 2.0.75，`apply.log` 记录替换与 health ok），并对公开 GitHub Release v2.0.76 实测版本检测与 `verified` 验签状态（本机网络将 `release-assets.githubusercontent.com` 解析为 127.0.0.1，GitHub 资产直连下载未在回归环境完成）。

## 服务端 2.0.74 / Web 2.5.133 / Android 2.4.155 vc366（2026-12-24）

更新体验增强、更新安全与治理、GitHub 通道权限引导、Android lint 告警清理：

- **服务端更新治理**：新增 `server/app_update_governance.go`，`GET /api/app/server-version` 支持抢先通道 `channel=beta`（读取 `/releases` 选最高版本，含 prerelease；也可用 `LINNAS_UPDATE_CHANNEL=beta`）与可选 Ed25519 验签（`LINNAS_UPDATE_PUBKEY` + `.sig` 资产，状态 `verified/signed/unsigned/missing/invalid`）；`/api/app/server` 代理支持单段 `Range` 续传（206 透传、多段 416）；新增管理员接口 `POST /api/app/server/apply`（校验文件名/版本/SHA-256/签名后写 PowerShell 助手，退出托盘 → 备份 `.bak` → 替换 exe → 以原参数重启）、`/api/app/server/rollback`（恢复上一版本并重启）、`/api/app/server/cleanup`（每个 release 目录保留最新 2 个版本并清理 `update/` 残留）。新增 `server/tools/signupdate` 与 `scripts/release.ps1` 可选签名步骤（存在 `LINNAS_UPDATE_SIGNING_KEY` 或 `release/update-signing.key` 时生成 `.sig`）；Windows 助手脚本在 `app_update_helper_windows.go`，非 Windows 为不支持桩；`GET /api/app/version` 增加 `repo` 字段供客户端权限引导。
- **Web 更新体验**：`system.ts` 新增可暂停/继续/取消的 `ServerUpdateDownloadSession`（继续带 `Range`，服务端忽略 Range 时自动归零重下，断线自动重试 2 次，完成后计算 SHA-256）及 `applyServerUpdate` / `rollbackServerUpdate` / `cleanupServerReleases`；`UpdatePanel.vue` 支持抢先版开关、暂停/继续/取消、应用到服务端并重启（等待重启后刷新版本）、回滚、清理旧更新包、签名状态展示与 GitHub 权限引导（含仓库设置/Token 权限链接）；修复暂停状态未置位导致被当作取消清空断点、以及清理成功提示被后续静默刷新清空两处问题。新增后台更新检查 store（启动 6 秒后检查、每 6 小时或窗口重新聚焦且距上次超过 1 小时再查），顶栏显示「发现新版本」徽标，点击跳到系统设置 → 系统信息。
- **Android 更新体验与安全**：`VersionCheckActivity` 安装前增加 APK 签名证书 SHA-256 与本机比对（`ui/version/ApkSigner.kt`，明确不一致时拦截并删除，读取失败放行），新增 `UpdateCheckWorker` 每 12 小时后台检查更新并发送通知（同一版本只提醒一次，打开检查更新页清除）；检查更新页在 GitHub 403/私有仓库/令牌缺 `Contents: Read` 时展示权限引导与仓库设置入口；`/api/app/version` JSON 解析抽到 `ui/version/VersionApi.kt` 并支持 `source/message/repo` 字段，404 错误保留服务端可读原因。
- **Android lint 清理**：剩余 6 条 `PluralsCandidate` 误报（英文反馈文案）加 `tools:ignore`；21 处 `mutableStateOf(0/0L/30)` 转为 `mutableIntStateOf` / `mutableLongStateOf`；重新生成 `lint-baseline.xml`（414 → 407 条），`LintGateTest.BASELINE_CEILING` 同步下调到 407；`:app:lintDebug` 0 error。
- **测试与验证**：新增 `server/app_update_governance_test.go`（抢先通道、Ed25519 签名状态、apply/回滚、篡改包拒绝、GitHub Range 代理、旧包清理）；Web `system.update.test.ts` 扩充到 7 项（抢先通道、治理接口、暂停/继续 Range 206、200 回退）并新增 Playwright 3 条（暂停继续、权限引导/应用/回滚/清理、顶栏徽标）；Android 新增 `ApkSignerTest`（签名比对、权限提示、版本解析、后台通知判断）。Go `go vet` + 全量测试、Web ESLint / vue-tsc / Vitest / `build:embed` / Playwright `settings.spec.ts` 15 项、Android 全量单测与 `:app:lintDebug` 均通过；服务端 2.0.74 与 Android 2.4.155 APK 已产出。
- **提示**：更新包签名默认可选（未配置 `LINNAS_UPDATE_PUBKEY` 时状态为 unsigned，仅 SHA-256 + TLS 校验）；`POST /api/app/server/apply|rollback|cleanup` 仅管理员可调用；私有仓库需给更新 Token 增加 `Contents: Read` 或设置 `LINNAS_UPDATE_TOKEN`，仓库公开后即可匿名读取 Release。

## 服务端 2.0.73 / Web 2.5.132 / Android 2.4.154 vc365（2026-12-24）

检查更新（本地优先 + GitHub Release 回退）：

- **服务端更新源代理**：新增 `server/app_update_remote.go`，提供 `GET /api/app/server-version`（当前/最新版本、是否有更新、来源 `local|github|none`、下载地址、文件名、大小、SHA-256、更新日志、发布时间、Release 链接）与 `GET /api/app/server`（下载本地或 GitHub 资产）；`GET /api/app/version` 与 `GET /api/app/apk` 扩展为本地 `release/` 优先、缺失或较旧时回退 GitHub Release 并代理下载 APK / `android-version.json`。仓库可用 `LINNAS_UPDATE_REPO` 覆盖（默认 `LinTianzun/LinNasPro`），Token 优先级 `LINNAS_UPDATE_TOKEN` > 反馈通道 Token（env > config.json > 发布包内置）；GitHub 元数据缓存 10 分钟（失败 45 秒），`refresh=1` 跳过缓存；带 Token 遇 401/403/404 时自动匿名重试一次（公开仓库无需 Token），仍失败时返回中文降级提示且不回显 GitHub 响应正文；资产下载与下载链接同样不向前端暴露 Token。
- **本地优先**：本机 `release/` 目录已有比当前服务端 `Version` 更新的 `linNasPro-server-*-windows-amd64.exe` 时直接返回 `source=local`，完全不访问 GitHub；GitHub 不可用或无新版本时仍返回 200 与可读原因；Android 侧本地 APK / `android-version.json` 可用时即返回 `source=local`，缺失时才回退 GitHub。
- **Web 检查更新**：系统设置 → 系统信息顶部新增 `UpdatePanel.vue`，自动静默检查并展示当前版本、最新版本、来源徽章（本机 release 目录 / GitHub Release / 未发现更新源）、包名与大小、更新日志、提示与 Release 链接；手动「检查更新」带 `refresh=1`；下载走 `fetch` + `X-Token` 头流式读取并展示进度、支持取消；清单提供 SHA-256 时在浏览器本地计算比对，不符拒绝保存，一致才触发保存并提示退出托盘替换 exe（数据目录与配置不受影响）。`settingsNav` 系统信息条目补充检查更新 / 更新 / 升级 / release 关键词。
- **Android 检查更新**：`VersionCheckActivity` 与 `VersionScreen` 新增 `source` 解析与「更新通道」展示（本地更新包（优先） / GitHub Release），手动检查带 `refresh=1`；新增 `isRemoteNewer` 与 `compareVersionNames`：双方有 `versionCode` 时按版本码比较，GitHub 回退缺少 `versionCode` 时按语义版本名比较（`2.4.9 < 2.4.10`）；保留下载前版本码防降级校验；中英文文案同步（`vc_channel_local` / `vc_channel_github`）。
- **测试与验证**：新增 `server/app_update_remote_test.go`（本地优先不访问 GitHub、GitHub 回退与代理下载、Android 本地/GitHub 回退、Token 403 匿名重试、GitHub 不可用降级、文件名安全校验与 APK 排序）；Web 新增 `system.update.test.ts`（3 项）与 Playwright「检查更新」两条（下载 + SHA-256 校验通过 / 哈希不符拒绝保存），`UpdatePanel` 补齐 `color-mix` 静态回退与 720px 断点。Go `go vet` + 全量测试通过；Web ESLint 0 错误、Vitest 140 文件 / 1084 项通过、`build:embed` 通过、Playwright `settings.spec.ts` 12 项通过；Android 全量单测与 `:app:lintDebug` 通过；服务端 2.0.73 与 Android 2.4.154 APK 已产出。
- **提示**：当前 GitHub 仓库为私有，且发布包内置的反馈 Token 仅有 Issues 写权限；GitHub Release 回退需要给该 Token 增加 `Contents: Read`（或通过 `LINNAS_UPDATE_TOKEN` 提供只读 Token），或将仓库设为公开。本地 `release/` 优先路径不依赖 GitHub，可离线使用。

## 服务端 2.0.72 / Web 2.5.131 / Android 2.4.153 vc364（2026-12-24）

用户反馈开箱即用 + README 增补 Android 截图：
- **发布包内置反馈通道**：`scripts/release.ps1` 构建服务端 exe 时自动读取本机运行期 `config.json`（或 `LINNAS_FEEDBACK_BUILD_CONFIG` / `LINNAS_FEEDBACK_REPO`+`LINNAS_FEEDBACK_TOKEN`），经 `-ldflags -X` 注入 `main.feedbackBuiltinRepo` 与 XOR+hex 混淆的 `main.feedbackBuiltinSecretHex`；源码与普通构建保持为空，运行期生效优先级为环境变量 > config.json > 发布包内置，用户安装发布包后登录即可直接反馈，无需配置。脚本与日志不打印 Token。
- **仓库与 Token 双重锁定**：`feedbackEndpointConfigLocked` 增加 `builtin` 来源；`handleSettingsUpdate` 在仓库或 Token 已生效时拒绝改写/清空（409）。Web「系统设置 → 反馈与建议」简化为只读展示当前仓库与通道状态，移除 Token 输入框、清除按钮与保存配置按钮；Android 反馈页就绪提示卡新增当前「反馈仓库」展示，未就绪文案同步调整（中英文）。
- **README 焕新**：新增 Android 客户端截图分区（首页深/浅主题、文件、十套主题、小说书架、播放器、传输中心，均由 Roborazzi 以虚构演示数据渲染），补充用户反馈功能说明、Top 徽章与快速开始提示。
- **验证**：Go `go vet` + 全量测试通过（新增发布包内置配置、来源优先级、Token 不回显与锁定 409 回归用例）；Web ESLint 0 错误、Vitest 139 文件 / 1081 项、`build:embed` 通过、Playwright `feedback.spec.ts` 3 项通过；Android 全量单测与 lint 通过；服务端 2.0.72（含内置反馈配置）与 Android 2.4.153 APK 已产出。

## 服务端 2.0.71 / Web 2.5.130 / Android 2.4.152 vc363（2026-12-24）

用户反馈细节修复（固定仓库 + 修复提交按钮不可点）：
- **仓库固定**：Web 设置页的 GitHub 仓库输入框在已配置后置灰锁死，不再允许页面内修改；服务端 `POST /api/settings` 收到与当前生效仓库不一致的 `feedbackRepo`（含清空）时返回 409 并保持配置不变，更换需修改服务端 `config.json` 的 `feedbackRepo` 或环境变量 `LINNAS_FEEDBACK_REPO`；Token 来源为环境变量时输入框与「清除 Token」按钮也一并禁用，避免无效写入。
- **提交按钮修复**：Web `FeedbackForm` 与 Android `FeedbackScreen` 原先用字数校验控制按钮 `disabled`，标题不足 2 字或描述不足 10 字时按钮灰掉且看不到任何原因（Android 的校验提示永远无法触发）。现改为通道就绪且未提交时按钮始终可点，点击后校验并展示明确提示；Web 底部同时显示当前还缺什么（`标题需 2–100 个字` / `描述需 10–4000 个字`），输入变化时清除旧错误条。
- **验证**：Go `go vet` + 全量测试通过（含新增固定仓库 409 用例）；Web ESLint 0 错误、Vitest 139 文件 / 1081 项通过、`build:embed` 通过、Playwright `feedback.spec.ts` 3 项通过（新增可点校验与仓库置灰断言）；Android 全量单测与 lint 通过；服务端 2.0.71 exe 与 Android 2.4.152 APK 已产出。

## 服务端 2.0.70 / Web 2.5.129 / Android 2.4.151 vc362（2026-12-24）

用户反馈 → GitHub Issues（双端入口 + 服务端代理）：
- **服务端**：新增 `server/feedback.go` 与 `GET /api/feedback/status`、`POST /api/feedback`：校验分类（bug / feature / experience / other）、标题 2–100 字、描述 10–4000 字、联系方式与诊断信息长度，按账号限流（15 秒 1 条、每小时 10 条，超限 429 + `Retry-After`），经 GitHub REST API 创建带 `[用户反馈][分类]` 标题的 Issue；`LINNAS_FEEDBACK_REPO` / `LINNAS_FEEDBACK_TOKEN` 优先于 config 的 `feedbackRepo` / `feedbackToken`，仓库支持 `owner/repo` / GitHub URL / `.git` / SSH 形式规范化，Token 只存服务端、日志与响应不回显，GitHub 错误映射为中文提示且不泄露响应体；所有登录角色（含 viewer）均可查看状态并提交。`server/settings.go` 支持管理员配置仓库与 Token（留空保持、可清除，非法仓库预校验不会部分写入）；新增 `feedback_test.go` 覆盖配置优先级、校验、限流、Issue 组装与错误映射。
- **Web**：新增 `FeedbackForm.vue` / `FeedbackDialog.vue` 与 `api/modules/feedback.ts`（自动附带 Web 诊断信息，成功展示 Issue 编号与 GitHub 链接）；顶栏图标与用户菜单新增「反馈与建议」入口；系统设置新增「反馈与建议」独立页（`FeedbackSettings.vue`，管理员可配置仓库 / Token / 清除 Token，所有角色可提交，接入保存条与 Ctrl+S）；新增 `web/e2e/feedback.spec.ts` 3 条用例。
- **Android**：新增 `ClientFeedback.kt`、`FeedbackActivity.kt`、`ui/feedback/FeedbackScreen.kt` 与 `FeedbackLogic.kt`（Compose 页面，沿用 Help 页顶栏 / 卡片体系与十套主题，分类胶囊、字数计数、诊断信息开关、成功 Issue 链接与「再写一条」）；「我的 → 关于」新增「反馈与建议」入口；新增 `FeedbackLogicTest` 5 例与中英文案。
- **验证**：Go `go vet ./...` + `go test -count=1 ./...` 通过；Web `npm run lint` 0 错误、Vitest 139 文件 / 1081 项通过、`npm run build:embed` 通过、Playwright `feedback.spec.ts` 3 项通过；Android `:app:testDebugUnitTest :app:lintDebug` 通过；服务端 `linNasPro-server-2.0.70-windows-amd64.exe`（GUI 子系统校验通过）与 Android `linNasPro-2.4.151-release.apk` 已产出。

## 服务端 2.0.69 / Web 2.5.128 / Android 2.4.150 vc361（2026-12-24）

书单管理 / 导出导入 / EPUB 内嵌图片 + Android lint 告警大清理：
- **Web 小说阅读空间完整书单管理**（不做独立整页）：`DocShelfModal` 保留继续阅读、统计、搜索 / 筛选 / 排序与书单筛选，新增内嵌「管理书单」面板——新建、内联重命名（`renameBookList`，空名 / 重名拒绝）、删除（确认 + 墓碑同步）、书单内文档列表与「移出」、从全量文档搜索并「加入」（候选不再受当前选中书单 chip 过滤）；底栏新增「导出 JSON」（与 `/api/doc/saved` 同形，可被 Web / Android 导入合并）、「导出 Markdown」与「导入」（`docExport.ts`：`savedExportJson` / `booklistsToMarkdown` / `parseSavedImport` + `applyImportedSaved` 按 `at` / `updatedAt` LWW 合并）。
- **Android 书单与书签导出**：新增 `DocSavedExport.kt`（JSON 与 Markdown 同属纯逻辑 + 6 例 Robolectric 单测），书架顶栏新增导出按钮，写两份文件到 `cacheDir/share` 后经 `FileProvider` + 系统分享保存 / 发送；新增中英文案 `novel_export*`。
- **EPUB 内嵌图片（服务端 + Web）**：`server/doc_epub_images.go` 在章节正文按 `<img>` / `<image>` 生成独立占位段 `[[img:<assetID>]]`（仅 jpeg/png/gif/webp，单张 ≤5MB、单本 ≤200 张，跳过 SVG / 外链 / `data:`）；`/api/media/doc?...&assets=1` 才输出占位（旧客户端行为不变）；新增 `GET /api/media/doc/asset?vpath=&id=`（登录可读、`ETag` / `If-None-Match` 304、`nosniff`、`Cache-Control: private`），复用 manifest 解析并拒绝路径穿越；Web `DocReader` 三模式按占位渲染 `<figure>`，听书分段自动跳过图片占位；新增 Go 专项测试与 Playwright EPub 图片 e2e。
- **Android lint 告警清理**：删除 142 个未使用资源（12 个 `bg_*` drawable、`layout/item_server.xml`、遗留 `IconCircle` / `RowIcon` 样式、`tile_md`、未用色值 / 字符串 / 样式）并给 162 条 `values-en` 含数量英文文案加 `tools:ignore="PluralsCandidate"`（本轮报告 97 条 + 旧基线 65 条）；另外把 37 处 `mutableStateOf(0 / 0f / 0L)` 改为 `mutableIntStateOf` / `mutableFloatStateOf` / `mutableLongStateOf`；删除旧基线后重新生成 `lint-baseline.xml`：**486 → 414 条**，同步把 `LintGateTest.BASELINE_CEILING` 从 487 下调到 414；`colorsXml组件专用色仍在` 改守仍在使用的 `scrim` / `novel_on_cover`；`:app:lintDebug` 0 error。
- **验证**：Go `go vet ./...` + `go test -count=1 ./...` 通过；Web ESLint 0 错误、Vitest 139 文件 / 1080 项通过、`build:embed` 通过、全量 Playwright 322 项通过（含新增书单管理 / 导出与 EPUB 图片 e2e）；Android 全量单测 1296 项通过、`:app:lintDebug` 0 error（414 条旧告警归档在新基线，无新增）、release APK `linNasPro-2.4.150-release.apk` 构建成功；服务端 `linNasPro-server-2.0.69-windows-amd64.exe`（GUI 子系统校验通过）已产出。

## 服务端 2.0.68 / Web 2.5.127 / Android 2.4.149 vc360（2026-12-24）

全项目核对：Web 小说书架跨设备闭环 + Android lint 门禁修复 + 细节修正：
- **Web 小说阅读空间**：`DocShelfModal` 打开时不再只统计媒体库当前已加载的第一页文档，改为分页拉取全部文档（每页 500、上限 5000，与 Android 书架一致）；同时拉取 `/api/doc/progress` 并按 `at` 新旧合并到本机进度（与阅读器同一 LWW 规则、最多保留 200 条），Android / Web 跨端「继续阅读」、在读统计与书单过滤打开书架即生效；离线或接口失败静默回退本机进度与已加载列表，同步中显示「同步中…」；新增 101 本分页 + 云端进度合并 Playwright 门禁。
- **Android lint 门禁修复**：`:app:lintDebug` 从 7 Error / 303 warnings 修到 **0 Error / 300 warnings**——`DocReaderActivity.dispatchKeyEvent` 受限 API 覆写加 `@SuppressLint("RestrictedApi")`（保留音量键翻页）；`LiveVideoFilters` 的 `disableLocalFiltersForRecovery` / `applyLiveVideoEffects` 补 `@OptIn(UnstableApi::class)`；`novel_zone_tap_desc`（含 `28%`）与 `settings_throttle_playback_hint` 增加 `formatted="false"`，消除 StringFormatInvalid / StringFormatCount 与潜在 `getString` 格式化崩溃。
- **细节修正**：Android `SpaceFilesModel.formatFileSize` 改用 `Locale.US` 格式化小数，避免非英文系统语言下出现逗号小数、与 Web 口径不一致；Web `doc-reader.spec.ts` 听书 mock 的 `onend` 等待由 120ms 提到 800ms，消除全量并行 Playwright 时在暂停 / 变速 / 跳段断言之间提前自动跳段的偶发假红（单跑通过）。
- **验证**：Go `go vet ./...` 与 `go test -count=1 ./...` 通过；Web ESLint 0 错误、Vitest 138 文件 / 1075 项通过、`build:embed` 通过、全量 Playwright 320 项通过（本地 Chromium）；Android `:app:testDebugUnitTest --rerun` 通过、`:app:lintDebug` 通过（0 error）。

## 服务端 2.0.67 / Web 2.5.126 / Android 2.4.148 vc359（2026-12-24）

视频播放手感与小说阅读体验：目录搜索/排序、外观扩展、听书进阶：
- **Web 视频播放界面**：舞台支持长按 380ms 进入 2× 临时倍速（松手恢复原倍速并吞掉误触 click）、`J/L` 前后 10 秒、`<` / `>` 或 `,` / `.` 调节倍速；倍速标签高亮为「2× 快进中」；视频键盘快捷键与长按逻辑抽入 `useMediaVideoBoost.ts`（`MediaView.vue` 行数回落到 1495 行，满足 1525 行守卫）；新增真实 `tiny.webm` 测试夹具与 e2e 门禁。
- **Web 阅读器**：目录抽屉新增搜索框（按卷名/章名过滤并按卷分组、显示「匹配 N 章」与空态）和正序/倒序切换（卷标题仍在分组组首）；外观扩展段距与版心宽度并持久化到 `linnas.doc.appearance.v1`（`docAppearance.ts` / `docToc.ts` 纯逻辑与单测）；听书浮条新增上一段/下一段（`DocSpeechPlayer.jumpTo`）与 15/30/60 分钟定时关闭（到点自动停止并提示）。
- **Android 小说目录**：`NovelLogic.tocRows(chapters, query, desc)` 支持按章名/卷名不区分大小写搜索（卷名命中保留该卷全部章节）与倒序（卷分组与组内章节一起反转、卷标题仍在组首），`NovelTocSheet` 新增搜索框（带清空按钮）、章节计数/匹配计数与正序/倒序切换胶囊，补 `NovelLogicTest` 用例。
- **Android 外观四个子面板扩展**：字体（字号四档快捷 + 字距三档）、段落（行距三档快捷 + 首行缩进 + 两端对齐开关）、屏幕（页边距三档快捷 + 阅读时屏幕常亮，退出恢复系统策略）、主题（预览卡双行质感 + 恢复默认外观）；新增 `letterSpacing` / `firstLineIndent` / `justifyText` / `keepScreenOn` / `audioAutoFollow` 偏好并同步 `NovelStore` 读写与渲染样式。
- **Android 听书增强**：语速快捷档（0.75× / 1.0× / 1.25× / 1.5× / 2.0×）、定时关闭（15 / 30 / 60 分钟 + 倒计时，到点自动停止，手动停止/播完自动清定时）、朗读自动跟随（跨段/跨章翻到当前段落，可关）；新增中英文文案。

## 服务端 2.0.66 / Web 2.5.125 / Android 2.4.147 vc358（2026-12-24）

十套主题对比度审计 + P2：Web 阅读器听书/自动滚动、超大文档按需分页、Android 平板适配、格式扩展评估：
- **十套主题对比度审计与修复**：`design/tokens.json` 调整三套浅色主题主色（mono `#2E7D6B`→`#286C5C`、lilac `#6C5CE7`→`#6050E2`、blush `#C25E75`→`#A93D55`，保持色相并使正文 / 强调字 / 按钮字对白底、surfaceHigh、ink 均 ≥4.5:1），同步到 `colors.xml`、`LinNasComposeTheme.kt`、Web `tokens.css`、`web/src/stores/ui.ts`、`TopBar.vue` 与 `server/share_page.go`；64 个 `novel_*` 颜色迁入 `tokens.json` 的 `androidComponentColors` 由 `scripts/gen-tokens.mjs` 统一生成，生成器保留 Web 移动端命中区 `@media` 块；Android 小说入口卡 TXT 徽章改实色 `accentSoft` + 描边、抽屉抽出 `NovelDrawerPanel`、播放器 `MoreStateCard` 选中副文案改 `TextBody`；`ContrastTest` 新增五套浅色主题小说组件与播放器对比度守卫；新增 `NovelThemeSnapshotTest`（5 主题 × 入口 / 书架 / 抽屉 = 15 张）并扩展播放器主题快照（+8 张），Windows Roborazzi 基线共 71 张通过 `:app:verifyRoborazziDebug`（Linux 基线待在 Linux / CI 重录）。
- **Web 阅读器听书与自动滚动**：新增 `docReadAssist.ts`（朗读队列、分句切分、`DocSpeechPlayer`、浏览器 `speechSynthesis` 适配层、中文语音列表、自动滚动纯函数与偏好归一化）与 14 例单测；`DocReader.vue` 工具栏新增「听书 / 自动滚动」，听书浮条支持暂停/继续/重读、语速 0.8–1.5×、中文音色选择与关闭，当前朗读段落在竖屏 / 小说 / 分页三模式同步高亮并自动跨页跨章续读；自动滚动按像素/秒推进（24 / 36 / 54 / 78 px/s 可切换），手动滚轮、触摸或翻页键立即暂停，到末尾提示，偏好走 `safeStorage`；`doc-reader.spec.ts` 新增 mock `speechSynthesis` 的听书 + 自动滚动 e2e 门禁。
- **超大文档分页优化**：`docPaging.ts` 拆为轻量页引用索引 `buildDocPageIndex` 与主线程惰性物化页正文两段，Worker 只回传 `refs` 与 `chapterParas`，页 `text` / `paras` 首次访问才生成，千万字级文本跨线程克隆与常驻内存约省掉两份正文；动态页长 1200–12000 字、目标约 1200 页、真实页数上限 2000 页，超限时标记 `truncated` 并在阅读器顶部明确提示；大书首屏滚动模式减少初始挂载页数；补分页上限 / 惰性物化 / 段落共享单测。
- **Android 平板与折叠屏适配**：`NovelLogic.shelfColumns` 按宽度 3→6 列（720 / 900 / 1200dp 分档）；平板 / 折叠屏展开态横屏时横排模式自动双页（`autoDoublePage`，手机仍按用户设置）；单页正文、顶栏、悬浮进度条与底部 dock 限宽 720dp 居中，书单 / 操作底部抽屉限宽 640dp；补 JVM 单测。
- **格式扩展评估**：新增 `docs/DOC_FORMATS_EVALUATION_2026-12-24.md`：EPUB 内嵌图片分阶段方案与模型影响、MOBI / AZW3 不自研结论、优先做书单 / 书签 JSON + Markdown 导出的建议与排期。
- **验证**：Go `go vet ./...` 与全量 `go test` 通过；Web ESLint 0 错误、全量单测与 `build:embed` 通过、全量 Playwright e2e 通过；Android 全量单测与 `:app:verifyRoborazziDebug`（71 张 Windows 基线）通过、release 构建通过。

## 服务端 2.0.65 / Web 2.5.124 / Android 2.4.146 vc357（2026-12-24）

书签与书单跨设备同步 + Web e2e 门禁：
- **服务端**：新增账号级书签 / 书单同步接口 `GET/POST /api/doc/saved`，按账号持久化到 `DataDir/doc_saved.json`（2 秒合并写盘 + 延迟落盘定时器 + 原子替换 + 退出 flush）；书签按条目 `at`、书单按整单 `updatedAt` 做 LWW，删除写墓碑并保留清理上限（书签 800、书单 60、每书单 200 条）；校验虚拟路径、长度、时间戳与 pct，任意登录角色（含 viewer）可读写自己的数据。新增 `doc_saved_test.go` 覆盖 LWW / 墓碑 / 账号隔离 / 校验 / 延迟落盘。
- **Web 同步**：`DocReader` / `DocShelfModal` 接入 `docSavedSync`（本地沿用 v3 书签与 v2 书单键，新增墓碑键），打开时与云端合并、本机增删改 600ms 防抖回推、离开 flush；Android 无页码书签按 `pct` 换算页码展示与跳转，书签补充章节 / 摘要 / 平台信息；修复删空书签或书单后空数组被旧键回退“复活”的问题。
- **Android 同步**：`ClientMedia` 新增 `docSavedGet/docSavedSync`，`NovelSavedSync` 与 Web 同口径合并（LWW + 墓碑 + 离线静默降级），`NovelStore` 维护书单 `updatedAt` 与书签 / 书单墓碑，`DocReaderActivity` / `NovelShelfActivity` 进入前同步、修改后 500ms 防抖回推；跳转 Web 书签时按 `pct` 映射到分页；补齐 `NovelSavedSyncTest`。
- **Web 稳定性与 e2e 门禁**：`playwright.config.ts` 本地 Windows 默认用系统 Edge、CI 用 Playwright Chromium，`.github/workflows/ci.yml` 的 web-build 已接入 Playwright 步骤；新增 `doc-saved-sync.spec.ts`。同时修复 e2e 暴露的问题：目录列表 / 合集条目与展平 / 文档进度与书签的 GET 绕过 1.2 秒短期缓存（`noCache`）；`overviewFresh` 同时绕过 5 秒 TTL 与 API 客户端 1.2 秒缓存（含在飞请求合并），复制 / 跨库移动前强制刷新容量，避免漏掉空间不足确认；音乐切视频时保留播放器历史条目，避免异步 `popstate` 立刻关掉新播放器；更新过时的 QA 用例断言（原地播放器、自动续页、统一 `toolbar-select-all`）。
- **验证**：Go `go vet ./...` 与全量测试通过；Web ESLint 0 警告、全量单测 136 文件 1048 项、`npm run build:embed` 通过；Web 全量 Playwright e2e 317 项通过；Android 全量单测 221 文件 1282 项 0 失败，release 构建通过。

## 服务端 2.0.64 / Web 2.5.123 / Android 2.4.145 vc356（2026-12-24）

Android 小说入口 / 书架跟随项目十套主题 + P3 工程收尾：
- **Android 主题联动**：小说阅读空间的媒体入口卡、书架页、书单与全部底部抽屉改为从 `LocalLinNasColors` 派生（背景 / 卡片 / 选中态 / 主色按钮 / 文字与描边随 `ThemeStore` 的十套深浅主题切换）；书籍封面渐变保持固定插画色，打开书籍后的阅读界面与阅读器抽屉继续使用纸白 / 羊皮 / 护眼 / 夜间四套阅读主题。
- **Web 大文档索引 Worker**：新增 `docPaging.ts` 纯函数与 `docPaging.worker.ts`，把分章 / 分页（1200–6000 字动态页长）/ 段落预计算移入 Web Worker；切换文档 / 卸载时终止旧任务，浏览器不支持或 Worker 失败自动回退主线程同步分页；打开大 TXT 主线程不再卡顿，云端续读进度在分页就绪后再恢复；补充 `docPaging.test.ts` 6 例单测（空文档、分页边界、超长段硬切、章节下标、封面标题去扩展名、超大书页长上限）。
- **截图基线**：Windows 平台 Roborazzi 基线重录 43 张（`app/src/test/snapshots`，覆盖首页 / 文件 / 媒体 / 我的 / 设置 / 主题十色 / 播放器 / 回收站 / 分享接收 / 大字体），`:app:verifyRoborazziDebug` 通过；Linux 基线（`snapshots-linux`）需在 Linux / CI 环境重录。
- **工程管理**：按版本归档历史未提交改动并打 tag，后续版本保持「验证 → 文档 → 发版 → commit / tag」节奏。
- **验证**：Android 全量单测（含各源码守卫）与 release 构建通过；Web ESLint 0 警告、全量 135 文件 1040 项单测、类型检查、构建与 `build:embed` 通过；Go `go vet` 与全量测试通过。

## 服务端 2.0.63 / Web 2.5.122 / Android 2.4.144 vc355（2026-12-24）

Android 阅读器 P2 细节与性能优化 + 工程清理：
- **横排双页**：操作抽屉在横排分页下新增「横排双页」开关，接入新分页器（一屏并排两页、按屏翻页、同章右页不重复显示章节标题、跳转 / 进度 / 书签仍按实际页记录，兼容奇偶页恢复与末页单页）；分页状态同步、点按翻页、章节目录、进度条、查找、书签跳转全部按屏映射。
- **滚动模式章首「上一章」**：章首新增与章尾对称的上一章胶囊入口，滚动列表下标随章首项偏移，继续阅读 / 目录定位 / 查找 / 自动滚动段落映射保持准确。
- **分页长按书签按压段落**：段落记录窗口内边界（按列过滤左右页与预组合邻页），分页长按按落点命中最近段落加减书签，不再固定落在页首段；滚动模式仍用当前可见段落。
- **听书精确跳转**：`NovelTtsEngine` 接入 `onRangeStart` 记录实际朗读字符位置；暂停后从原字符续播；±15 秒按当前段内字符偏移与语速（约 5 字/秒 × 倍速）换算，支持段间与跨章跳转（上一章末段 / 下一章首段），并给 `NovelLogic.seekInChapter` 补单测。
- **大书分页缓存**：新增 `DocPagedDoc` 与 `DocPageCache`（LRU 2 本，键含 vpath / 大小 / 修改时间 / 正文字数 / 章节数），阅读器一次缓存章节、分页与页起始段落，再次进入直接复用；文件变化自动失效；补缓存单测。
- **同步文案与入口计数**：顶部续读胶囊与操作抽屉文案改为如实说明「已支持跨设备同步，离线先存本机」；媒体文档页小说入口藏书数与书架列表改为分页拉取全部文档（最多 5000 本），不再受已加载条数 / 单页 500 条限制。
- **Web 工程清理**：`StorageView.vue` 2 处 `console.debug` 改 `console.warn`，`useSpaceMentions.test.ts` 3 处 `any` 改为 `SpacePeerAccount[]`，Web lint 0 警告；Web 全量 134 文件 1034 项单测通过。
- **验证**：Android 全量单测（含各源码守卫）与 release 构建通过；Web 构建并重新内嵌到服务端 UI；Go 全量测试与 vet 通过。

## 服务端 2.0.62 / Web 2.5.121 / Android 2.4.143 vc354（2026-12-24）

跨设备阅读进度同步 + Web 小说阅读空间与多书签：
- **服务端**：新增账号级阅读进度接口 `GET /api/doc/progress`（带 `?vpath=` 查单条，不带返回全部列表）与 `POST /api/doc/progress`，持久化到 `DataDir/doc_progress.json`（2 秒合并写盘、原子替换、每账号上限 1000 条、退出时 flush）；按客户端 `at` 做 last-write-wins，旧写入被拒绝并返回较新记录；校验路径与 pct 范围、mode / platform 白名单；任意登录角色（含 viewer）可读写自己的阅读进度。新增 `doc_progress_test.go` 覆盖合并、持久化、校验与旧写入拒绝。
- **Web 阅读进度云端同步**：`DocReader` 打开文档时并行拉取云端进度（8 秒超时且失败静默回退本机），按 `at` 合并；阅读进度 900ms 合并回写、切换 / 离开时 flush；来自 Android 的章内页号进度按 `pct` 换算全文页码，同端仍用精确页码。补充 `pickLatestSavedPage` Android / pct 单测。
- **Web 小说阅读空间与多书签**：媒体库「文档」工具栏新增「小说阅读空间」入口，弹出独立书架（继续阅读卡、文档 / 在读 / 书签 / 书单统计、搜索、全部 / 在读 / 有书签筛选、最近 / 名称排序、书单筛选、书架网格与进度条）；书签升级为多书签（`v3` 存储，兼容迁移 `v2` / `v1`），同一篇文档可给多页加书签、当前页再点即移除、固定锚点不再随翻页改写、侧栏点击同文档直接跳页 / 跨文档打开后定位到书签页；新增纯逻辑单测覆盖多书签增删与上限。
- **Android 阅读进度云端同步**：`ClientMedia` 新增 `docProgressGet / docProgressList / putDocProgress`；`NovelStore.mergeRemoteProgress / mergeRemoteProgressAll` 按 `at` last-write-wins 合并（全零进度视为重置、Web 进度用 `Pct` 占位不回写覆盖、本机较新条目回传）；`NovelLogic.pageForPercent` 与 `resolvePosition` 支持 `Pct` 恢复；阅读器落盘时同步上传，书架重置 / 标记已读同步上传；打开文档前合并单本云端进度，进入书架合并全部并回传本机较新条目；离线静默降级。新增 `NovelSyncTest` 与 `NovelLogicTest` 的 Pct 恢复用例。
- **核对与验证**：Go `go vet ./...`、全量测试通过；Web 全量单测、类型检查、构建、lint 通过；Android 全量单测与 release 构建通过。

## 服务端 2.0.61 / Web 2.5.120 / Android 2.4.142 vc353（2026-12-24）

全项目（服务端 / Web / Android）功能闭环、Bug、性能与交互核对修复：
- **Web 文档阅读器**：修复书单详情中点某一本的「移出」却移掉当前打开文档的问题，改为按该行文档路径移出；续读页码改为在阅读进度 / 书签 / 书单条目中按时间戳选最新有效位置（旧数据无时间戳仍保持原优先级）；切换文档前立即落盘旧文档进度，修复 400ms 防抖窗口内切文档丢进度；补充对应单测。
- **Android 小说阅读空间**：修复旧版单书签迁移后删除新书签又被旧记录“复活”的问题（迁移完成即清理旧存储，删除单条 / 清空本书书签同步清理旧记录）；修复重置阅读进度后被旧版进度时间戳顶回「继续阅读」的问题（存在新 meta 时完全以 meta 为准）；「最近加入」排序改按文档入库时间，不再随阅读时间漂移；书单详情「读全部」使用书单完整藏书不受搜索 / 全局筛选影响，进入书单自动清空书架旧搜索词；阅读加载失败改走统一友好错误文案层；阅读器顶部改为真实的「阅读进度已保存在本机」状态，操作抽屉的跨设备同步改为说明文案，去掉点了只弹“暂未接入”的伪入口；替换已弃用的 `LocalLifecycleOwner` 引入并同步 `lifecycle-runtime-compose`。
- **服务端**：重新嵌入构建后的 Web UI 并升级版本；Go 全量测试与 vet 通过（无业务逻辑改动）。
- **核对结论**：跨设备阅读进度同步仍缺服务端接口（双端目前本机保存，UI 已如实标注）；Web 端书签仍是单文档单条、暂无独立「小说阅读空间」书架页；Android 分页双页设置与听书精确时段等非阻塞项已记入 `docs/PROJECT_AUDIT_2026-12-24.md`。

## Android 2.4.141 vc352（2026-12-24）

Android 小说阅读空间体验打磨与问题修复：
- **进度与翻页 bug**：阅读进度新增 `mode` 字段并按模式换算，修复「分页保存的页号切回滚动被当成段落下标 / 滚动进度切分页错位」；分页点按翻页、进度条跳转、目录跳转统一同步当前章节与页起始段落，修复章节标题/书签高亮滞后；旧版无模式数据保持兼容。
- **目录与查找**：目录抽屉按数据版本计算、不再对全本大列表做 equals 比较，打开时自动定位到当前章；查找抽屉打开自动聚焦并弹键盘，清空按钮触控区加大；段落书签按章下标优先匹配（兼容重解析与旧数据），从书架创建的分页书签按百分比准确定位。
- **阅读视觉与手感**：抽屉遮罩改用统一深色 scrim，修复夜间主题遮罩发白；外观主题改为 2×2 颜色预览卡，手动选主题自动关闭「跟随系统」；听书抽屉显示正在朗读 / 暂停的段落号，播放与切段按钮加入按压缩放与震动反馈；底部 dock 加入按压反馈；上下滚动模式章尾新增「下一章 / 已读完全书」落点；打开抽屉时音量键交还系统调音量；分页内容按数据版本重置滚动位置。
- **书架**：书单详情忽略全局筛选并统一显示真实藏书数，「读全部」优先继续最近在读；移出书架同步清理书单悬空引用，导入抽屉新增「已移出书架」列表可一键加回；修复网格/列表「更多」按钮与清空按钮过小；空态提示更明确；新建书单自动聚焦名称并弹键盘，编辑书单列表可随键盘收缩、保存按钮始终可达。
- 新增跨模式进度恢复与书签章节匹配单测；Android 全量单测 1267 项通过（含各源码守卫）。

## Android 2.4.140 vc351（2026-12-24）

Android 小说阅读空间（按参考 HTML 与 9 张移动端设计图补齐）：
- **入口与书架**：媒体「文档」页新增「小说阅读空间」入口卡（展示藏书 / 书单数量，`onResume` 刷新），点击进入 `NovelShelfActivity`；书架含搜索、藏书 / 已读 / 时长 / 书签真实统计、继续阅读卡、书单横条与书单详情（新建 / 重命名 / 删除 / 加入 / 移出）、筛选与排序、三列网格 / 列表切换、书籍动作单（加入 / 移出书架、书签、书单等），从阅读器返回自动刷新进度、书签、统计与入口卡计数。
- **阅读器主界面**：顶栏（返回 / 书名 / 耳机）、续读胶囊、正文、悬浮进度条（上一页 / 滑块 / 百分比 / 下一页）、6 项 dock（目录、书签、外观、操作、查找、夜读 / 日间）；支持滚动、横排分页、竖排分页三种模式，纸白 / 羊皮 / 护眼 / 夜间四主题并与系统栏同步；分区点按翻页（左 / 右 / 中）、长按正文加 / 移书签、音量键翻页、自动滚动（10–80 px/s，抽屉或后台暂停）。
- **底部抽屉**：听书（系统 TTS 段落朗读、上 / 下段、±15 秒按段估算、语速 / 间隔 / 仅中文、朗读高亮与错误提示）、目录（卷 / 章层级与当前章高亮、点按跳转）、书签（新增 / 删除 / 跳转与空态）、外观（2×2 主卡 + 字体 / 段落 / 屏幕 / 主题子面板）、操作（模式、自动滚动、音量键、章节动画等）、查找（章内 / 整书防抖搜索、命中高亮与结果跳转）。
- **持久化与健壮性**：阅读进度 / 偏好 / 统计 / 书签 / 书单本地持久化并兼容旧数据；`ON_PAUSE` 落盘进度并停止 TTS / 自动滚动、`ON_RESUME` 重新计时避免后台计入阅读时长；`DocPager` 超长章拆分保留卷 / 章元数据；长列表段落左书签条改 `drawBehind` 消除双重测量卡顿；TTS 出错状态收敛；新文件通过 I18n / ColorToken / Typography / LazyCompose / Sheet 等守卫，Android 全量单测通过。

## 服务端 2.0.60（2026-12-23）

TXT 小说卷名与章节目录智能解析：
- **卷 / 章识别**：支持卷名与章节名同行（`☆、第一卷 家有妖狐 第一章 家有狐妖`）、卷名独立成行、`卷一` / `上卷` / `Volume 1`、无「第」字的章节标题、`【帝尊】` / `正文 ` 前缀、`☆、★` 等装饰前缀、行尾反斜杠；卷结束标记（`第一卷终。`、`（第三卷完。）`、`第一卷 完`）不创建新卷。
- **重复卷名兼容**：同一卷号在每章行重复出现（如 `第二卷 黑暗战士 第一章 ...`）时只生成章节不重复建卷；卷尾附带的 `prologue` / `epilogue` / `过场` / `后记` 拆为卷内特殊章节。
- **数字与误判防护**：支持中文数字、阿拉伯数字、全角数字、`拾/佰/仟/把/廿/卅` 与常见笔误（`第一千一千二八章` → 1128）；正文中含句号的章节引用、非独立的重复章节号行不误识别为标题；连续重复标题（含括号促销后缀）合并并跳过。
- **结构化输出与异常**：章节扩展 `kind / volume / volumeIndex / number / startLine / endLine / confidence / anomalies`（旧字段不变，旧客户端可忽略）；响应新增 `warnings`，识别卷序号 / 章节序号跳跃、重复、空标题、空正文、卷缺失、目录截断、疑似正文标题等；日志只记录文件名与告警计数，不记录小说正文。
- **兼容与进度**：保留 UTF-8 / UTF-8 BOM / GBK / GB18030 编码检测、CRLF / CR 换行与 24000 字 / 5000 条上限；原 `chapters` 字段结构不变，阅读进度 / 书签 / 书单存储格式未改。
- **验证**：新增 `doc_txt_parser_test.go` 覆盖格式 A–F、数字、前缀变体、正文引用 / 重复标题、编码 BOM、结构化字段与多来源样例；`帝尊.txt` 识别 6 卷 1642 条目录（1632 章 + 6 卷 + 4 前导/特殊块），缺失章号来自源文件本身跳号 / 重号 / 笔误并全部进入告警；同目录《呢喃诗章》《不死者之王》兼容性测试通过。Go `go vet ./...` 与 `go test ./...` 全过。

## 服务端 2.0.59 / Web 2.5.119 / Android 2.4.139 vc350（2026-12-23）

整体核对后的收尾修复与双端阅读搜索对齐：
- **Web 文档阅读器**：宽屏默认展开左侧目录且切换文档不再强制收起；目录展开时仍可用空格 / PageDown / PageUp / Home / End 翻页；修复分页模式 Shift+Space 同时命中前进与后退分支导致净位移为 0；小说模式搜索命中后自动展开对应章节并滚动定位；删除书单改用统一确认框 `askConfirm`，不再弹原生 `window.confirm`。
- **Web 系统设置**：设置页存在未保存改动时，切换左侧设置项、路由离开或关闭页面都会先确认是否放弃修改，取消则留在当前页并保留草稿。
- **服务端文档**：EPUB 字数统计改为遍历完整章节累加，不再受下发正文截断影响。
- **Android 文档阅读器**：搜索命中后新增「下一处」按钮，可循环跳到下一处命中所在的页 / 章节，补齐 Web 搜索定位能力。
- **验证**：Go `go vet` 与全量测试、Web 134 文件 1029 例单测与构建、Android 全量单测（含 I18n / 视觉守卫）全部通过；`doc-reader` / `settings` e2e 11 例通过。

## 服务端 2.0.58 / Web 2.5.118 / Android 2.4.138 vc349（2026-12-23）

文档阅读目录识别、Web 滚动流畅度与 Android 阅读报错修复（双端对齐）：
- **卷名 / 章节名识别（服务端）**：纯文本标题识别支持 UTF-8 BOM、全角空格、冒号 / 无空格（`第一章：初见`、`第2章风起云涌`）、卷 / 部标题（`第一卷`、`卷二`、`上卷`、`Volume 1`）、英文 `Chapter 4: Dawn` 与 `尾声 / 番外 / 前言`；识别为标题的行不再重复写进正文。章节新增 `level`（1=卷/部、2=章）。
- **目录生成健壮性（服务端）**：EPUB 解析 NCX 与 EPUB3 nav 目录标签作为章节标题，其次 XHTML `<title>` / h1–h3，再回退序号标题；超大章节按 24000 字拆为「（续N）」，目录上限 5000 条防止异常文本生成十万级目录；按 rune 切片避免大文本重复内存。新增 3 组 Go 单测覆盖变体标题、超大章节与 EPUB TOC。
- **Web 阅读滚动流畅度**：`DocReader.vue` 预计算每页段落与章节下标，避免模板每次渲染重复分段 / 高亮；移除平滑滚动并用 `requestAnimationFrame` 节流滚动事件；`IntersectionObserver` 跟踪当前页 / 章（滚动与小说模式进度不再停在第 1 页）；目录按索引映射起止页、空卷指向后续正文、按索引高亮同名章节；长目录分批（120 起，每次 +200）、正文页分批挂载 + `content-visibility:auto`；补充空格 / PageUp / PageDown / Home / End 翻动与 Esc 先关搜索 / 目录。
- **Android 阅读报错修复**：修复 `loading=true` 时调用 `listState.scrollToItem` 等待首次布局导致的永久转圈 / 卡死（先结束 loading 再滚动，续读期间暂停首页回写）；分页 / 目录 / 章节映射 / 搜索计数全部移到 `Dispatchers.Default`，不再在主线程重复 join 全文；章节按 24000 字兜底拆分、`DocPager.chapterStarts` O(n+m) 映射页码；捕获 OOM 提示 `doc_too_large`、补全空错误文案、修复书单 / 书签批外文档重试无效；`docRead` 读超时放宽到 180s 并共享连接池；目录侧栏对齐卷项（◆ + 半粗体）与按索引高亮；`DocReaderActivity` / 媒体库打开文档时把当前文档兜底进兄弟列表。
- **验证**：Go `go test ./...` 全过；Web 134 文件 1029 例单测（含全部样式 / 拆分守卫）与 `vue-tsc` / Vite 构建通过；Android 全量 1253 例单测 0 失败（新增 `DocPager` 层级映射 / 大章节拆分 / 搜索计数 3 例）。
## 服务端 2.0.57 / Web 2.5.117 / Android 2.4.137 vc348（2026-12-23）

**Web 媒体库视频播放器视觉重做（对照 6 张参考图）**：
- **整体布局**：顶栏改为「返回媒体库 / 居中片名与副信息 / 右侧下载·文件夹·队列图标」；主区改为浅色圆角观看卡 + 深色影院舞台 + 底部白色控制台；舞台左上新增半透明胶囊标签、片名与「存储库 / 目录 · 大小 · 时间」副信息，中央新增播放 / 暂停圆钮（播放中为半透明暂停钮）。
- **右侧播放列表可收起**：控制条最右与顶栏右上都有队列开关，收起后播放区与控制条铺满整行；列表保持单行紧凑（文件名 / 目录 / 大小同行，32px 行高，`content-visibility` 长队列优化不变），序号改为渐变缩略徽章，选中行浅色描边高亮。
- **清晰度 / 滤镜浮层**：不再全屏居中 + 暗色遮罩，改为锚定在触发按钮正上方的白色浮层（全屏时 Teleport 进全屏元素）；点浮层外或另一个入口可直接关闭 / 切换，Esc 只关浮层不退出播放。清晰度浮动层改为单列档位列表（左侧方形档位徽章 + 名称 + 服务端 note + 右侧勾选，底部统计档位数）；滤镜浮层改为「标题 / 副标题 / 系统·我的计数 / 4 列缩略图预设 / 双列滑块 / 恢复原画·重置·应用到播放」，保留服务端烧录语义与诚实提示。
- **控制条**：按参考图重排为「上一个 / 后退 10s / 主播放（紫色圆钮） / 前进 10s / 下一个 / 循环 / 倍速 / 清晰度 / 滤镜 / 字幕 / 静音 + 音量 / 画中画 / 全屏 / 队列」；核心 `.med__ctl` 仍为 9 个，进度条改为细条 + 右侧「当前 / 总时长」；窄屏 900px 以下自动换行，375px 无横向溢出。
- **全屏与画中画**：全屏为纯舞台铺满 + 底部黑色渐变压条（细进度条 + 白色控件 + 紫色主播放），隐藏舞台悬停胶囊；画中画改为页内右下角深色悬浮小窗（左上「本地媒体」胶囊、左下片名、底部紫色播放 / 上下集 / 迷你进度 / 时间 / 全屏 / 关闭），Esc 先退出画中画、再退出播放界面。
- **顺手修复**：浮层打开时 Esc 会误触发退出播放界面（现在只关浮层）；画质 / 滤镜两个入口互相切换被透明遮罩拦截（改为文档级 pointerdown 判定）。
- **验证**：Web 单测 134 文件 1029 例（含全部样式 / 拆分守卫）与 `vue-tsc` / Vite 构建通过；媒体播放器相关 e2e（media-view-fixes / media-list-compact / media-order-fit / media-playback-enhancements / qa-independent-fixes）播放器断言全部通过；1440 / 390 宽度截图核对无溢出。

## 服务端 2.0.56 / Web 2.5.116 / Android 2.4.137 vc348（2026-12-23）

文档阅读器修复 + 布局重做 + 书单闭环（双端对齐）：
- **修复新上传文档打不开**：此前纯文本（TXT/MD/LOG 等）走内容索引通道，被 2MB 上限拦截并返回 `too-large`（8MB / 29.8MB 小说直接显示「文档读取失败」）。服务端改为阅读器专用读取通道，纯文本上限提升到 64MB 且不再截断；识别中文小说常见章节标题（第 X 章 / 序章 / 番外 / Chapter N 等）生成目录；超大文本只下发 `chapters` 单份正文，避免响应翻倍。
- **大文档性能**：分页按 1200–6000 字自适应并设单页上限、超长无换行段落自动硬切；Web 小说模式分批挂载章节（避免几千章一次性铺 DOM）、滚动模式远距离跳页自动切分页模式、分页缩略条只渲染当前页附近；Android 分页缩略条走 LazyRow、正文搜索文本只缓存一次。
- **Web 文档阅读器布局**：对照参考图改为「左侧目录 + 中间正文 + 右侧文档信息」三栏；左侧目录支持高亮当前章节、章节页码与底部阅读进度条；顶部改为返回 / 居中标题副标题 / 书签、书单·N、下载、所在文件夹；分页模式新增「上一页 · 第 X / Y 页 · 下一页」指示条与页缩略条；右侧补齐文件名、格式 / 页数 / 章节 / 已收藏胶囊、字数、操作区与书单管理。
- **书单闭环（Web + Android）**：支持创建多个命名书单（去空白、限长 24 字、禁止重名、最多 30 个）、把当前文档加入 / 移出指定书单、删除书单（二次确认，不删文档）、书单详情查看并移出条目、阅读进度自动同步到所有包含该文档的书单；旧版单一「书单」数据自动迁移为「我的书单」，书签与书单继续本地持久化。
- **Android 对齐**：新增 `DocBookLists.kt` 纯逻辑与 `DocBookListsTest` 4 例；`DocReaderStore` 升级为多书单持久化；文档阅读器新增左侧目录侧栏（平板默认展开、手机可收起）+ 底部阅读进度与页码、分页页缩略条、书单管理弹窗（新建 / 加入 / 移出 / 删除确认）与右侧书单面板。
- **验证**：Go 全量测试通过；Web 134 文件 1029 单测 + `vue-tsc`/Vite 构建通过；Android 全量单测 1250 例 0 失败（含全部守卫）与 Debug / Release 打包通过。

## Android 2.4.136 / versionCode 347（2026-12-23）

Android 告警中心 / 安全中心打磨：
- 告警中心统计卡标签修正：「告警总数 / 生效中 / 未读」不再错用「告警状态 / 告警列表」；未读数按当前列表实时统计。
- 新增状态筛选胶囊（全部 / 未读 / 生效中 / 已恢复），随列表实时过滤；筛选无匹配时显示专属空态与提示。
- 未读告警点击即可查看详情弹层（此前只静默标记已读不展示详情），后台补一次 ack 并刷新列表，失败提示原因。
- 加载失败补可重试入口：无数据时整块错误态带重试按钮；已有数据时保留列表并内联显示错误条与重试。
- 安全中心改为每次 `onResume` 自动刷新摘要（会话数 / 在线设备 / 未读告警），从会话、设备、告警、审计等页面返回后计数不再过期；首屏不再重复请求。
- 新增纯逻辑 `AlertFilter.kt` 与 `AlertFilterTest` 3 例；验证：Android 全量单测 1246 例 0 失败（含全部守卫），`:app:assembleDebug` 与 `release.ps1 -AndroidOnly` 打包通过。

## Android 2.4.135 / versionCode 346（2026-12-23）

Android 媒体库 / 收藏夹 / 任务中心进一步打磨：
- 媒体库排序：对齐 Web 提供「最新 / 名称 / 大小」三档排序（默认最新，按拍摄/修改时间倒序），头部新增紧凑排序分段条；`/api/media` 客户端与仓库层透传 `sort` 参数，媒体缓存键纳入排序口径，切换排序回到根目录并重新拉取，分页 / 后台预取沿用同一排序。
- 收藏夹交互修复：收藏夹详情长按条目不再直接静默移出，改为与行尾「⋯」一致先弹动作单（查看详情 / 移动 / 复制链接 / 移出收藏夹），避免误触丢归类；收藏夹内搜索无匹配时显示明确的「没有匹配的内容」空态，不再只留空白列表。
- 任务中心（传输页）：服务端任务展开已结束记录后，右上角操作文案由固定的「显示已完成」切换为「收起已结束」，收起后恢复「显示已完成」，不再出现展开后仍提示「显示已完成」的误导。
- 新增 `MediaSortTest` 2 例；验证：Android 全量单测 1243 例 0 失败（含全部守卫），`:app:assembleDebug` 与 `release.ps1 -AndroidOnly` 打包通过。

## Android 2.4.134 / versionCode 345（2026-12-23）

Android 全局搜索对齐 Web 搜索 v2：
- 新增搜索范围：全部（文件名 + 正文）、文件名、文件夹、内容；文件夹范围固定按目录检索且隐藏冗余类型筛选，内容范围隐藏类型/排序（与 Web 一致）。
- 新增正文内容搜索 `/api/search/content`（支持库筛选与命中片段），与文件名检索并行请求、分别容错，单项失败保留另一项结果并在列表底部提供重试；默认「全部」同时返回文件名与正文命中。
- 结果区新增「正文内容」分组，命中行展示文件名、最多两段关键词高亮片段、路径与大小，点击进入文件详情；结果总数合并文件名与正文命中；空查询页新增「热门搜索」词条（照片 / 文档 / 视频 / 音乐 / PDF），点击即搜。
- 纯逻辑 `SearchScope.kt`（`searchSpecFor` / `searchSnippetLines` / `searchResultTotal`）+ `SearchScopeTest` 6 例，`SearchScreenTest` 补 2 例正文分组与热门搜索渲染断言。
- 验证：Android 全量单测 1241 例 0 失败（含全部守卫），`:app:assembleDebug` 与 `release.ps1 -AndroidOnly` 打包通过。

## Android 2.4.133 / versionCode 344（2026-12-23）

Android 端继续对齐 Web 能力并修复快捷入口：
- 文件分享编辑补齐：更多菜单新增「编辑分享」，可修改有效期（0 = 永久）、设置或清除访问密码、是否允许下载、下载次数上限与单次链接（1 次即单次），提交走 `/api/shares/update` 的完整策略字段，保存后刷新列表；分享详情补齐有效期与下载次数行，列表元信息显示次数上限；校验与初始值换算收敛到纯逻辑 `SharePolicyLogic.kt`，新增 `SharePolicyLogicTest` 7 例。
- 操作日志 CSV 导出：顶栏新增「导出 CSV」，按当前筛选结果生成带 UTF-8 BOM 的 CSV（中文表头、CRLF、逗号/引号/换行转义），经 `FileProvider`（`cache-path share`）交给系统分享保存或发送；无匹配记录时提示；纯逻辑 `AuditCsv.kt` + `AuditCsvTest` 3 例。
- 个人中心快捷入口「系统设置」改为进入设置首页（`SECTION_HOME = "home"`），不再直接跳到外观分区。
- 验证：Android 全量单测 1233 例 0 失败（含全部守卫），`:app:assembleDebug` 与 `release.ps1 -AndroidOnly` 打包通过。

## Android 2.4.132 / versionCode 343（2026-12-23）

Android 端对齐近期 Web 重做的设备管理 / 操作日志 / 个人中心，并修复遗留体验问题：
- 个人中心：重做资料横幅（主题渐变、圆形头像环、角色/头像/待改密标签、登录名一键复制），显示名编辑改为内联卡片（自定义输入框、取消/保存按钮、按压反馈）；头像来源卡统一为存储库/相册/恢复默认三个按钮并复用共享 HTTP 客户端；新增账号信息卡、快捷入口（设备管理 / 操作日志 / 系统设置）与两列自助操作卡片网格（修改密码 / 活跃会话 / 设备管理 / 账户安全，管理员额外显示操作日志与用户管理）；首屏加载失败改为可重试错误态，已有资料刷新失败不再清空页面。
- 设备管理：新增「全部 / 在线 / 离线 / 已禁止」筛选胶囊并带数量；设备按在线优先、最近活跃倒序排列；修复在线设备 trailing 文案与状态圆点重复显示「● 在线」的问题；新增未读告警入口卡；错误态保留已有列表并可重试。
- 操作日志：筛选从顶栏弹层改为页面内联胶囊（全部 / 失败 / 登录 / 文件 / 管理），新增关键词搜索（用户 / IP / 动作 / 方法 / 路径 / 目标 / 状态码）、全部/今天/近 7 天时间范围、最新/最早排序切换、无结果一键清除筛选、日志详情副标题；筛选与排序下沉到纯逻辑 `AuditFilter.kt` 并新增 `AuditFilterTest` 5 例。
- 验证：Android 全量单测（1223 例，含所有守卫）通过，`:app:assembleDebug` 与 `release.ps1 -AndroidOnly` 打包通过。

## 服务端 2.0.55 / Web 2.5.115（2026-12-23）

本轮整体审查修复：
- 图标缺失：补齐 `history` / `clock` / `filter` / `pie` / `arrow-right` 五个 `ICONS` 中缺失的图标定义（此前配对二维码倒计时、保险箱按时间排序、文件筛选按钮、存储空间空态、合集无 ID 入口图标显示为空白）。
- 远程访问：Tailscale 状态首字母大写（如 `Running`）未映射成中文的问题，改为归一化大小写/下划线后查表；KV 信息改为「标签在上、值在下」布局，长域名与带端口地址不再被挤成多行断字。
- 设备：窄屏筛选 chip 被压窄导致文字竖排换行，改为不收缩 + 不换行横向滚动；照片备份摘要对缺失字段按 0 兜底，不再出现 `undefined`。
- 个人中心：资料卡横幅加入主题色浅渐变，与页面层次更协调。
- 验证：Web 风格守卫、全量 133 文件 1023 单测、Playwright profile/audit/settings/errors 19 条 e2e、`build:embed` 与 Go 全量测试通过；并用 1440/390 截图复核设备、日志、设置、个人中心、远程访问页面。
## 服务端 2.0.54 / Web 2.5.114（2026-12-23）

- 远程访问：修复顶部三张状态卡图标因 `.rm__stat span` 选择器误命中图标底板而偏移、未居中。
- 设备：重做统计概览（图标着色卡）；筛选 chip 带数量；在线优先 + 最近活动倒序；记住列表/网格视图；新增设备详情弹窗（IP/访问次数/首末时间/UA 复制、重命名/禁止/踢下线集中操作）；非管理员显示只读提示；空态区分无设备与筛选无结果并可清除筛选；网格/列表操作改用规范按钮。
- 操作日志：重做统计卡；新增状态（成功/失败）与时间范围（今日/近 7 天）筛选、最新/最早排序、搜索清空、筛选摘要与清除、筛选无结果区分、导出 CSV；行改为双行时间 + 用户头像 + 动作标签；新增日志详情弹窗（可复制目标/请求路径）；窄屏转为卡片列表。
- 系统设置：左侧导航支持 `/` 聚焦搜索、Esc 清空、↑↓ 在设置项间移动、清空按钮、分组计数与快捷键提示，激活项自动滚入视口，选中后自动收起搜索；页头显示「第 n / N 项」，底部新增上一项/下一项翻页；保存条补充切换页提示并支持 Ctrl/⌘ + S 保存。
- 个人中心：重做资料头（横幅、头像环与在线点、角色/待改密标签、登录名复制、编辑面板与加载骨架）；账号信息与快捷入口（设备/日志/设置）两栏；自助操作改为带图标与说明的卡片网格（修改密码/活跃会话/锁定屏幕/用户与权限/退出登录）。
## 服务端 2.0.53 / Web 2.5.113（2026-12-23）

- 上传收集箱：修复编辑/新建弹窗「有效期」标签折行与下拉框样式不匹配（单行标签 + 永久有效/精确剩余小时选项）；修复弹窗内下拉被遮罩盖住无效（`LnSelect` 浮层 z-index 提升到弹窗之上）；修复「更换目录」被编辑弹窗遮住（目录选择器调整到编辑弹窗之后）。
- 手机连接：重做页面——配对二维码 2 分钟倒计时与过期遮罩/一键刷新、页头状态、多地址列表与复制全部、已连接设备管理（在线优先、可断开）、移动热点状态与一键启停、连接提示带图标与远程访问入口。
- 远程访问：重做页面——状态概览卡（远程访问/局域网地址/后台运行）、Tailscale 三步安装引导、HTTPS 分享地址高亮与复制/打开、MagicDNS/IP 等 KV 网格、局域网地址列表、运行设置（开机自启/托盘/端口脏检查）。
## 服务端 2.0.52 / Web 2.5.112 / Android 2.4.131 vc342（2026-12-23）
- **上传收集箱全面重做（Web + 公开页 `/c/{id}`）**：顶部四统计卡（总数 / 正在收集中 / 待审核文件 / 已入库）；收集箱卡片展示状态胶囊、待审核角标、说明、目标目录、链接复制/打开、收集进度条、格式/自动归档/需提取码标签与编辑/二维码/删除动作，并新增虚线「新建收集箱」卡；下方统一「收件与审核」面板支持搜索文件名/上传者/留言、状态筛选（全部/待审核/已入库/已拒绝带计数）、行内详情/入库/拒绝/位置/撤销与批量「全部入库」；新增编辑收集箱、收件详情、二维码弹层；公开页支持说明、上传者、留言与自动归档提示。
- **服务端收集箱能力（`server/inbox.go`）**：新增 `POST /api/inbox/update`（名称/说明/目标目录/有效期自保存重算或永久/上限/扩展名/密码与清除/免审核自动归档/暂停收集）、`POST /api/inbox/restore`（撤销入库回待审核区并移除索引）、`GET /api/inbox/file/download`（待审核与已入库下载）、`GET /api/inbox/qr/view`（服务端按 id 生成二维码 PNG）；审核历史（已入库/已拒绝，上限 500）与上传者/留言元数据持久化；新增 Go 单测覆盖完整审核闭环。
- **Android 上传收集箱对齐**：`InboxModel/InboxLogic/InboxScreen` 重做为 LazyColumn（统计 2x2、新卡片、虚线新建卡、统一「收件与审核」搜索/状态筛选/行内操作）；新增 `InboxReviewActions.kt`（编辑表单、收件详情、入库/拒绝/撤销/全部入库、定位到入库目录）；修复待审核文件 `modTime` 解析；补齐中英文文案；`InboxScreenTest` 调整滚动后通过。
- **兼容性门禁**：为 Web 全量源码中缺少静态回退的 `color-mix()` 声明补齐静态回退（`src/lib/css-compat.test.ts` 恢复通过）；Web 收集箱编辑上限与服务端对齐为 200 个 / 10240 MB。
## 服务端 2.0.51 / Web 2.5.111 / Android 2.4.130 vc341（2026-12-23）
- **趋势图表重做（Web）**：新增 `TrendChart.vue`，按容器实测宽度自适应排版（窄屏收窄边距、减少刻度并降低高度，刻度字号不变形）；平滑贝塞尔曲线 + 每序列垂直渐变面积 + 虚线网格 + 纵轴容量刻度 + 时间范围横轴；图例可点击显隐系列；悬停/触摸显示十字准线与浮层（时间 + 各系列数值）。
- **长期未访问铺满（Web）**：概览最多展示 12 张缩略图，网格改为 12 列等分，随屏宽（≤1200 / ≤900 / ≤720）逐级隐藏多余项，宽屏不再留大片空白。
- **存储库卡片加宽（Web）**：`stv__libgrid` 改为 `auto-fit` 弹性轨道，现有卡片撑满整行，空轨道自动折叠。
- **空间构成多色（Web）**：新增 `BREAK_PALETTE` 调色板，目录模式按顶层目录逐项取色、子级取同色浅化，类型模式补充 `doc` / `archive` 配色，顶部堆叠条与行内进度条颜色一一对应。
- **Android「存储空间」对齐**：新增 `StorageCharts.kt`，趋势改为多存储库平滑面积图（纵轴刻度 + 网格 + 渐变面积 + 末端光点 + 图例 + 日期范围）；空间构成新增多色顶部堆叠比例条与独立配色进度行（含文档 / 压缩包）；概览改为双汇总数字卡 + 每库配色进度条与占比；磁盘健康改为健康胶囊 + 使用率进度条。验证：Android 存储单测与守卫通过。

## 服务端 2.0.50 / Web 2.5.110（2026-12-23）
- **存储空间概览（Web）**：长期未访问缩略图改用 1:1 小网格并自适应铺开（最多 8 张），悬停轻浮起与封面缩放；存储库卡片重构为「标题 + 健康/运行状态胶囊 → 容量进度条与已用占比 → 剩余空间 / 文件占用两列迷你指标（可用 ≤10% 高亮提醒） → 标签胶囊 → 索引扫描状态与浏览/更多操作」，标题与阈值不再挤成竖排；空间构成新增顶部堆叠比例条，分类图标、进度条与子级缩进层次更清晰。
- **存储空间 7 个页签视觉与手感（Web）**：新增共享 `storageTabs.css`，统计卡加左侧主题色竖条 / 柔和渐变 / 悬停轻浮起，工具栏统一为表面卡片，状态胶囊改半透明底色 + 细描边，表格悬浮与键盘焦点更明确，并适配减弱动效。
- **趋势**：支持导出 CSV（存储库 / 时间 / 容量 / 文件数），预测卡新增已用占比进度条与已用/可用/总容量摘要（高风险配色切换）。
- **磁盘健康**：新增健康磁盘计数胶囊、「重新读取」按钮，读取失败提供内联错误条与重试。
- **大文件**：行操作新增「在文件浏览中定位」，操作列与图标按钮对齐优化。
- **重复文件**：概览改为重复组数 / 涉及文件 / 最多可释放三张统计卡；每组件新增「保留最早」（按修改时间自动设为保留项并同步取消其勾选）。
- **清理建议**：新增「全部 / 重复文件 / 长期未改动 / 大文件」类型筛选胶囊与筛选空态，全选/反选仅作用于当前筛选；确认弹窗新增清理进度条与百分比，清理中禁用取消并阻止误关闭。
- **巡检**：异常结果顶部新增摘要条（异常条目数与分类数）与「复制清单」按钮（剪贴板不可用时退回 `execCommand`），无结果时导出返回提示。
- **自动整理**：执行中展示进度条与百分比；作业结果改为「移动 / 跳过 / 失败」胶囊展示；预览弹窗新增命中总数、同名冲突计数与高亮，并提示超出 50 条的未展示数量。
- 验证：Web `vue-tsc` + Vite 构建（`npm run build:embed`）通过；Vitest 样式护栏与存储/保险箱 14 文件 88 例通过；Playwright 存储 5 例通过。服务端仅版本号递增（UI 已重新内嵌）。

## 服务端 2.0.49 / Web 2.5.109 / Android 2.4.129 vc340（2026-12-23）
- **保险箱重复扫描删除后自动刷新（Web / Android / 服务端）**：服务端在成功删除保险箱文件后自动作废旧的重复扫描与损坏扫描结果（`invalidateVaultDupScan` / `invalidateVaultIntegrityScan`）；Web 体检面板暴露 `reload()`，删除副本完成后立即重新拉状态并自动重扫；Android 在 `confirmBatchDelete` 完成后回调重新打开扫描面板并刷新进度，不再残留已经不存在的重复组。
- **存储空间概览视觉与手感（Web）**：驾驶舱加入顶栏（实时采样指示灯、最近更新时间、容量趋势 / 刷新快捷按钮），存储空间卡可点击直达趋势页；4 张汇总卡加入图标与悬停高亮；建议操作卡加入箭头提示与悬停反馈；页头补充容量摘要与最近更新时间。
- **存储空间功能完善（Web）**：「重新统计」跳过 5 秒缓存强制取新数据；索引卡片新增「立即扫描」按钮（直接提交索引刷新并在 1.5 秒后自动回读）；清理确认弹窗加入实时进度条并在清理中禁用取消；页签加入图标与 aria-current，过渡与焦点样式更清晰。
- **存储空间代码整理（Web）**：将 hero 三张趋势图拆为独立 `StorageHeroCharts.vue`（含独立 scoped 样式），主文件行数控制在守卫上限内。
- 验证：服务端 `go vet ./...`、`go test ./...` 通过；Web 构建、Vitest 保险箱/存储/样式护栏 88 例、Playwright 存储 5 例 + 保险箱重复扫描布局 4 例通过；Android `:app:testDebugUnitTest` 全量通过。

## 服务端 2.0.48 / Web 2.5.108 / Android 2.4.128 vc339（2026-12-23）
- **隐私保险箱（Android 对齐）**：解锁页新增渐变 / 点阵 / 光环 / 柔光斑背景与渐变徽章，和 Web 视觉对齐。
- **隐私保险箱体检（Android）**：溢出菜单新增「重复文件扫描」「损坏文件扫描」；面板显示进度、重复组（可一键删除多余副本并二次确认）与损坏文件清单，返回键优先关闭面板。
- **目录递归搜索（Android）**：目录内搜索接服务端 `/api/vault/flat?path=` 递归下钻全部子目录，输入防抖并丢弃过期响应；频繁切换目录时 5 秒内复用体检任务同步结果，减少卡顿。
- **隐私保险箱体验与性能（Web）**：解锁界面改渐变 / 点阵 / 光环 / 毛玻璃卡片；`refreshStatus` 1.5 秒合并探活、减少进入页面多余请求、卸载时清理导入续接定时器；目录搜索走服务端递归并补专用空态；系列根支持按名称搜索过滤与空态；健康体检面板扩为重复 / 损坏双 Tab。
- **损坏文件扫描（服务端）**：新增 `GET /api/vault/integrity` 与 `POST /api/vault/integrity/scan`，后台并发全量校验每个加密容器的头 / 长度布局 / AES-GCM 标签 / 明文长度，同时校验旧版明文可完整读取，返回进度与损坏清单（含原因）。
- **重复文件扫描提速（服务端）**：单次打开读头取显示名与明文大小；两阶段哈希（首尾各 64KB 采样先筛、再对候选大文件做完整 SHA-256），固定并发 worker，进度按两阶段工作量计。
- 验证：服务端 `go vet ./...`、`go test ./...` 全过；Web `vue-tsc` + Vite 构建、Vitest 保险箱与样式护栏 10 文件 56 例、Playwright 保险箱 30 例全过；Android `:app:testDebugUnitTest` 全量通过。

## 服务端 2.0.47 / Web 2.5.107 / Android 2.4.127 vc338（2026-12-23）
- **隐私保险箱完整性复核与服务端修复**：
  - 修复并发上传 / 导入同名文件时按同一确定性 token 路径 `O_TRUNC` 互相截断、写坏容器的竞态：新增 `vaultReserved` 名称预约（`reserveVaultDisplay`），上传与导入在写盘前原子占位、写完后释放，后续请求自动改用 `name (1)`。
  - 修复同名文件删除后重新上传仍复用旧转码临时明文的问题：`/api/vault/temp` 复用键加入解析后的磁盘路径、文件大小与 `mtime`；锁定保险箱时立即取消该登录态的导出任务并清理其解密临时文件，其他账号不受影响。
  - 打包下载（`/api/vault/zip`）发响应头前预检所有容器的密钥可解性与长度是否符合 `PlainSize` 推算值，损坏/截断文件直接返回 500；写入途中出错立即中止，不再静默跳过损坏文件继续产出半截 ZIP。
  - `rewriteVaultNameInPlace` 写回新显示名后校验短写并 `Sync()` 刷盘；`vaultEntryInfo` 改为单次打开读取容器 magic 与 header（列表/平铺扫描 I/O 减半），旧版短明文文件仍按普通文件处理。
  - `encryptedFile.ReadAt` 按 `io.ReaderAt` 契约在读到文件尾不足请求长度时返回 `io.EOF`。
- **隐私保险箱性能**：
  - `blockOffset` 由逐块累加 O(n²) 改为按固定编码块长 O(1) 计算，大文件拖动/导出/顺序解密不再随块数二次增长。
  - `encryptedFile` 与 `writeEncryptedStreamNamed` 复用同一个 AES-GCM `cipher.AEAD`，不再每 64KB 重建一次加密器。
- **隐私保险箱（Android 对齐与加固）**：
  - 保险箱单文件下载与打包下载改为先写 `.part` 临时文件、校验 `Content-Length` 与实际字节数一致并 `fsync` 后再改名，失败/取消自动清理残片，不再留下截断明文；已知大小的上传核对服务端返回的 `size`。
  - 补充 `VaultScreenUiTest` 子目录搜索无结果用例（保留 `..` 返回上级，空结果提示只显示一次）。
  - 新增服务端回归测试 `vault_integrity_test.go`（并发同名上传完整性、截断容器导出与 ZIP 拦截、锁定清理转码明文、同路径新内容不复用旧临时地址、块偏移与 `ReadAt` EOF 契约）。
- 验证：服务端 `go vet ./...`、`go test ./...` 全过；Android `:app:testDebugUnitTest` 全量通过；Web 未改动界面/逻辑（仍为 2.5.107）。

## 服务端 2.0.46 / Web 2.5.107 / Android 2.4.126 vc337（2026-12-23）
- **隐私保险箱（Web）**：
  - 新增排序菜单（名称 / 修改时间 / 大小 + 升序 / 降序），目录优先、同组按所选字段排序、同值按名称兜底，排序偏好持久化到 `safeStorage`；系列内保持手工顺序不被打乱。
  - 保险箱搜索框新增一键清空按钮；修复搜索过滤后按方向键 / 回车仍选中隐藏条目的键盘导航问题。
  - 修复 1440 宽双侧栏同时展开时中间列过窄、工具条按钮溢出并盖住面包屑的问题：工具栏改为弹性换行 + 容器查询，窄列下按钮收成图标并把操作区落到第二行，宽屏自动恢复文字按钮。
  - 修复页面入场动画残留的 `transform` 导致全站 `position: fixed` 元素（多选批量条等）以页面容器而不是视口为包含块、位置偏移与底部留白不准的问题。
  - 存储库总览卡片显示已用百分比；不可用存储库不再触发进入加载，也不显示误导性的「查看」。
- **隐私保险箱（Android 对齐）**：
  - 新增保险箱内搜索（按名称 / 所属库筛选、目录 `..` 始终置顶且不被过滤）、输入即过滤与一键清空；新增排序下拉（名称 / 修改时间 / 大小 + 升降序，偏好持久化），使用自然数字名称排序。
  - 根总览卡片新增已用百分比，不可用根点击不再触发加载；补充中英文案与 `VaultListToolsTest` 单测。
- 验证：Web `vue-tsc`、Vitest 132 文件 / 1019 例全过、Playwright 保险箱 30 例全过（含新增排序 / 升降序 / 搜索清空回归）；Android `:app:testDebugUnitTest` 全量通过。

## 服务端 2.0.45 / Web 2.5.106（2026-12-23）
- **我的收藏**：
  - 收藏夹内支持把条目移入另一个收藏夹：支持单条「移入」与批量「移入收藏夹」，选择器自动排除当前收藏夹（支持同时新建目标收藏夹），服务端 `POST /api/favfolders/entries/move` 校验同账号 / 目标存在 / 容量上限、目标已有同路径不重复添加、条目时间刷新；新建目标失败时回滚空收藏夹。
  - 修复双击收藏夹/合集内媒体播放后返回时页面样式变化：收藏/合集内媒体改为当前页全屏播放 / 查看浮层，播放前收起右侧详情栏，不再跳转 `/media`，关闭后保留原筛选、视图与滚动位置。
- **文件分享**：
  - 新增完整「编辑分享」弹窗与卡片/菜单入口：可修改分享码、有效期、公开访问或访问密码、允许下载、下载次数上限、单次链接；关闭公开访问且原无密码时强制设置密码，公开时清空旧密码，关闭下载时自动禁用单次/次数上限；保存后按最新策略重新判定过期/停用并可恢复有效。
  - 保留轻量「改分享码」入口兼容原有流程；分享卡片操作行压缩到 7 个按钮不溢出卡片圆角。
- **悬停裁切修复**：聚合网格（文件分享 / 回收站 / 收藏 / 合集）给 `content-visibility` 单元格留出顶部头寸（负 margin 抵消不改变静止位置），媒体库文件夹网格 `media__row` 取消 `overflow: hidden` 并留头寸，修复卡片 hover 上浮后顶部描边被裁掉一线。
- **顺带修复**：合集根视图按视频等类型筛选把文件夹过滤空时，展平区不再被空态顶掉；合集工具条补回「取消选择」；修复分享编辑弹窗加入按需挂载列表后导致的弹窗索引错位。
- 验证：服务端 `go test ./...` 全过；Web `vue-tsc`、Vitest 131 文件 / 1016 例全过；Playwright 收藏合集 + 聚合分享 44 例全过（含新增收藏夹移入与分享编辑 2 例）。

## 服务端 2.0.44 / Web 2.5.105（2026-12-23）
- **任务中心修复（Web + 服务端）**：
  - 展开「已结束」大量任务时不再压扁顶部类型 Tab、搜索框、状态胶囊与任务行：面板内只有任务列表负责滚动（头部 / 工具条 / 分组 / 任务行均禁止 flex 收缩），列表内部滚动。
  - 修复保险箱投影任务（移入 / 导出 / 移动 / 复制保险箱）在失败或完成后无法移除、移除后列表不刷新的问题：`DELETE /api/tasks/remove` 支持删除已结束的 `vault_tasks.json` 记录并广播 SSE；`store.remove()` 成功后先本地摘除再刷新，`clearFinished()` 改为 `allSettled`，单条失败不再阻断其余清理与列表刷新。保险箱任务同时支持任务中心内暂停 / 继续，失败任务不再显示无效的「重试」与「取消」。
  - 修复任务中心备份任务名称与设备列表不一致：备份任务标题优先取设备管理里的别名，其次取设备上报名（同机型合并组共享别名），改别名后下次拉取立即生效；后续备份上报也会同步更新任务标题。
  - 检查并修复：保险箱任务类型补齐图标 / 标签与 TS 类型（`vault`），失败错误条、分组折叠与批量清理链路保持一致。
  - 新增测试：服务端保险箱失败任务移除 / 运行中拒绝移除 / 暂停继续、备份任务别名标题与改别名同步；Web E2E 新增大量已结束展开不压缩与保险箱失败任务可移除两例（`tasks-enhancements.spec.ts` 共 6 例）。
- 验证：服务端 `go test ./...`；Web `vue-tsc`、Vitest（任务 store 与样式护栏）、Playwright 任务中心 / 任务增强 11 例全过。

## 服务端 2.0.43 / Web 2.5.104（2026-12-23）
- **任务中心视觉二次打磨（Web）**：
  - 类型 Tab 改为宽屏等分的分段控制器（外框 + 选中浮起卡片 + 数量角标），状态筛选改为 30px 描边胶囊，搜索框 / 排序框统一 40px 高，修复窄容器下标签拥挤与换行。
  - 任务行重排：进行中 / 暂停任务保留进度条与信息行；失败任务隐藏误导性的满格红条，错误信息改为浅红提示条；已完成 / 已取消任务改为单行紧凑布局（图标 + 名称 + 状态 + 总量 + 移除），不再显示横跨整行的满格绿条，总量文案不再重复「大小/大小」（照片备份显示「N 张」）。
  - 分组支持折叠；「已结束」超过 20 条时默认收起并显示数量，点击分组头展开/收起，避免历史任务淹没进行中与失败任务。
  - 统计卡改为「左侧图标 + 标签、右侧大数字」的 KPI 布局；快捷动作卡改为图标 / 标题描述纵向卡片，右侧箭头定位到右上角，宽屏不再空洞；Hero 进度卡加宽。
  - 新增 E2E：已结束超过 20 条默认折叠、点击展开与已完成总量文案断言（`tasks-enhancements.spec.ts` 共 4 例）。
- 验证：Web `vue-tsc`、Vitest 131 文件 / 1016 例、Playwright 任务 / 任务增强 / 上传 / 布局 18 例 + 增强 4 例全过；`npm run build:embed` 完成。

## 服务端 2.0.42 / Web 2.5.103（2026-12-23）
- **任务中心界面 v2（Web）**：
  - 视觉：页头升级为主题渐变 Hero 卡（「后台作业」眉标、进行中批次总进度条与「定位进行中任务」入口）；4 个统计卡改为可点击按钮并显示真实「进行中」口径（不再把已暂停算进去）；快捷动作卡与打包完整性卡片统一主题描边 / 图标底板 / 悬停反馈，裸按钮全部换成 `LnBtn`；任务行改为卡片式列表（状态左侧色条、主题化类型图标、状态徽标、进度条与信息行），任务面板新增分组标题与连接状态文案。
  - 手感与功能：统计卡与状态胶囊双向联动筛选（再点恢复全部）；类型 Tab 增加数量角标；内联任务列表新增搜索框（匹配名称、类型、错误信息）、5 个状态筛选胶囊（全部 / 进行中 / 已暂停 / 已完成 / 失败）与排序下拉（进行中优先 / 最新优先 / 按名称，偏好走 `safeStorage` 持久化）；默认按状态分组（进行中 / 已暂停 / 失败 / 已结束），切换排序后自动变成单列表；空态按搜索 / 筛选给出不同文案和「清除筛选」；加载中显示骨架屏，刷新失败保留旧列表并给出内联错误条与重试。
  - 修复：暂停全部 / 清除已结束 / 单条暂停 / 继续 / 取消 / 移除统一接入错误兜底与 loading 禁用态，避免未捕获 Promise 拒绝与重复点击；「清除已结束」同时清理服务端任务与本地登记任务；刷新按钮补齐失败提示；定位进行中任务修正为按行状态 class 查找（原选择器匹配不到任务行）；修复 Web 任务页 Hero 在弹性布局下被压缩裁切的问题。
  - 测试：新增 `web/e2e/tasks-enhancements.spec.ts`（3 例：统计卡/状态胶囊联动、搜索组合筛选空态、智能分组与按名称排序）；顺带修正 `upload.spec.ts` 中与详情空态按钮冲突的严格选择器。
- 验证：Web `vue-tsc`、Vitest 131 文件 / 1016 例、Playwright 任务中心 / 上传 / 布局 18 例全过；`npm run build:embed` 完成。

## 服务端 2.0.41 / Web 2.5.102（2026-12-23）
- **全局搜索界面 v2（Web）**：
  - 视觉：搜索工作台 Hero 卡（主题渐变 + 双统计胶囊）、圆角搜索栏（`/` 聚焦提示、清空按钮、范围分段控件）、最近搜索胶囊、底部快捷键提示、主题化类型/PDF 筛选胶囊、分区标题与命中卡片（左侧主题强调条/高亮词主题化）、列表行与网格卡悬停/选中反馈，支持 900 / 720 窄屏重排。
  - 手感与功能：输入停顿 420ms 自动搜索（≥2 字符，回车/按钮立即搜索并取消防抖）；类型筛选（视频/图片/音频/文档/文件夹 + 仅 PDF）与一键清除；`↑↓` 在文件命中中移动选中（自动滚动）、`Enter` 打开选中项、`Esc` 取消、`/` 聚焦搜索框；清空按钮同步重置结果与加载态；文件/正文分段只计算一次，不再重复 `Array.from`；文档等非媒体命中改为跳转文件浏览预览；最近搜索与视图偏好改走 `safeStorage`。
  - 修复：排序切换逻辑写反（结果未截断仍重复请求）、空查询仍残留旧结果、并发搜索旧响应覆盖新结果（`AbortController` + 序号令牌，离开页面自动取消请求）。
- **反复进出页面卡顿 / 页面加载不出来**：
  - 移除路由 `Transition mode="out-in"`：快速连续切页时离场动画会阻塞新页面挂载，导致空白或页面迟迟不出现；改为纯 CSS 入场动画（不阻塞挂载，兼容 reduced-motion）。
  - API 客户端新增 GET 1.2 秒短期缓存 + 同 URL 并发请求合并（带鉴权隔离、返回数据副本、任何写请求立即失效、带 `signal` 不缓存），避免反复进出页面重复打服务器；顺带修复外部 `signal` 监听未移除的泄漏。
- 验证：Web `vue-tsc`、Vitest 131 文件 / 1016 例、Playwright 搜索/性能 17 例 + 媒体库 27 例全过；`npm run build:embed` 完成。

## 服务端 2.0.40 / Web 2.5.101 / Android 2.4.125 vc336（2026-12-22）
- **媒体库与播放/查看器继续打磨（Web）**：
  - 图片播放按钮统一改为「查看」并使用眼睛图标；图片卡悬停出现「查看」提示与封面轻动效；视频暂停时舞台中央新增主题化大播放按钮；播放条、观看卡片、选中列表行与音乐卡补充主题描边/渐变，层级更清晰。
  - 视频清晰度与滤镜弹层重做为贴合当前主题的毛玻璃遮罩 + 圆角卡片 + 主题色描边，支持 Esc 关闭与移动端底部抽屉；`QualityMenu` / `FilterPanel` 改用设计 token（保留原有 data-testid 与交互契约）。
- **文档阅读器持久化与书单（Web + Android）**：
  - Web `DocReader.vue`：书签升级为 v2（路径 + 名称 + 页码 + 百分比，兼容旧版路径数组），新增书单与每篇阅读进度持久化（`safeStorage`），打开自动续读；右侧改为「同批 / 书单 / 书签」三 tab，顶部新增「加入书单」，可点击书单/书签打开批内或批外文档；移除打印入口与打印样式；滚动/页码进度写入做 400ms 防抖。
  - Android 新增 `DocReaderStore.kt`（SharedPreferences + JSON，最多 200 条）持久化书签、书单与进度；`DocReaderScreen.kt` 接入自动续读、同批/书单/书签三 tab、分页模式单页/双页切换（双页并排带页码区间），新增中英文字符串。
- 验证：Web `vue-tsc`、Vitest 130 文件 / 1008 例、媒体库 Playwright 5 个 spec 27/27；Android `compileDebugKotlin`、`testDebugUnitTest` 全量通过。

## 服务端 2.0.39 / Web 2.5.100 / Android 2.4.124 vc335（2026-12-22）
- **媒体库按重设计稿升级（Web + Android 对齐）**：
  - **文档媒体类型与阅读器**：服务端新增 `GET /api/media/doc?vpath=`（复用内容抽取，支持 txt/md/pdf/docx/xlsx/pptx 等，EPUB 按 OPF spine 真实拆章；旧版二进制格式返回 `supported=false` 提示原因），`/api/media?type=doc` 走 `kind='other'` + 文档扩展名并支持 `ext` 筛选、`/api/counts` 增加文档计数。Web 新增「文档」类型段与 `DocReader.vue`：竖屏滚动 / 小说 / 分页三种模式、字号 / 行距 / 衬线 / 四种底色、文内搜索高亮、目录、书签（`safeStorage`）、打印、右侧文档信息与同批文档。Android 新增 `DocReaderActivity` / `DocReaderScreen` / `DocPager`（文档类型段、三模式、字号行距底色搜索目录同批文档）并补齐中英文案与单测。
  - **统一卡片与音乐/文档封面**：Web 新增 `MediaCard.vue` 统一视频 / 图片 / 音乐 / 文档卡；音乐卡按路径哈希生成渐变底 + SVG 黑胶唱片 / 音符 / 声波 / 格式徽标；文档卡为纸张缩略图 + 格式徽标 + 阅读入口。Android 新增 `MediaCovers.kt` 的 `MusicCover` / `DocCover` 并对齐卡片。
  - **全高播放 / 查看与自动加载**：Web 视频 / 图片 / 音乐 / 文档播放态撑满内容区、内部滚动不触发外层页面滚动；播放态保留类型段（仅隐藏视图段与筛选工具），图片工具栏浮到舞台右上角、胶片条与卡片紧凑化，保证 720p 下图片舞台高度 > 45vh；类型段保持可用以便播放中直接切类型。媒体库列表改为滚动自动补载（`maybeAutoFill` + 扩大 rootMargin），去掉手动「加载更多」；修复文档打开时过滤 / 换库后旧列表找不到条目的问题。
  - 媒体库头部新增「文档 N」统计与「可见性规则」说明弹窗；类型筛选新增文档格式下拉，播放按钮对文档显示「阅读」。Web 媒体库 e2e 全部通过（27/27 含截图回归），Web Vitest 130 文件 / 1008 例、服务端 `go test ./...`、Android `testDebugUnitTest` 通过。

## 服务端 2.0.38 / Web 2.5.99 / Android 2.4.123 vc334（2026-12-22）
- **回收站全面优化（Web + Android 对齐）**：
  - **概览策略卡**：保留期文案 + 统计胶囊（共 N 项 / 占用大小 / 已到期 / 3 天内到期 / 保留期内可随时恢复）+ 按紧迫度分段的占比条；保留期 0（不自动清理）时不再倒计时、只显示长期保留文案与统计，管理员可一键跳设置页调整保留天数。Web 新增 `trashSummary()` 纯函数，Android 新增 `trashBuckets()` / `trashTier()` 同口径分档。
  - **筛选与空态**：Web `TrashScopeView.vue` 抽出独立视图（BrowseView 缩至约 2430 行，低于 2500 守卫上限），保留库/时间下拉并修复选中某库后下拉塌成只剩一项的问题（跨筛选累计见过的库）；Android 新增按库 / 删除时间（全部、今天、近 7 天、近 30 天）本地筛选胶囊与筛选空态「清除筛选」出口；两端筛选无结果都显示「没有匹配的内容」与清除筛选 CTA。
  - **排序**：Web 表头名称/大小/删除时间可点击切换升降序（`sortTrashRows()`，不强制文件夹置顶），窄容器下两行布局仍保留大小/删除时间并提供筛选条「排序」下拉；Android 分节行右侧排序胶囊（图标 + 文案 + chevron）可点击循环切换，新增 Android 紧凑概览与筛选单测（`TrashScreenTest` 15 例）。
  - **操作手感与视觉**：列表恢复主操作改主题色淡底 + 描边，彻底删除保持危险轮廓；网格改结构化卡片（类型图标砖、两行标题、路径、大小/删除时间信息格、剩余标签、底部操作），悬停/选中统一「描边 + 底色」不叠阴影；响应式改容器查询，详情面板展开后的窄内容区不再挤压或藏掉关键信息；Android 图标砖加主题描边、恢复胶囊加淡主题底、统计卡与进度条复用主题 token。
  - **按库清空**：Web 选中某库后页头按钮变「清空该库回收站」，确认弹窗与请求体 `lib` 只清该库；Android 修复保留期为 0 时被误回退成 30 天的问题，并区分「长期保留 / 即将清理」文案。
  - 新增 `web/e2e/trash-redesign.spec.ts`（5 条）与 `trashPolicy` / `aggRows` 单测；Web Vitest 130 文件 / 1008 例、Android `testDebugUnitTest` 全量通过。

## 服务端 2.0.37 / Web 2.5.98 / Android 2.4.122 vc333（2026-12-22）
- **修复 Android 手机 App 无法连接服务器（DHCP 换址后连接页成功、登录页却报「无法连接」）**：`LoginActivity.applySavedSession` 恢复加密会话时无条件把会话元数据里的旧 `baseUrl` 写回 `ServerConfig`，覆盖用户刚在连接页连上的新服务器地址；随后 `/api/auth/me` 仍请求旧 IP（如 PC 从 `192.168.10.2` 变成 `192.168.18.114`），服务端日志里只有新地址的健康检查、没有后续接口请求。现按服务器地址绑定会话：地址不一致时不复用旧会话、不覆盖当前地址，改由账号密码 / 指纹凭据重新登录并把新地址写回会话；`SessionRestore` 复用同一 `sessionBaseMatches` 判定。新增 `SessionBaseMatchTest`。

## 服务端 2.0.37 / Web 2.5.98 / Android 2.4.121 vc332（2026-12-22）
- **我的收藏列表缩略图修复**：`FavFolderShelf` 列表模式封面缩到 34px 时未重置合集拼贴网格（n2/n3/n4 仍多列），只显示首图被压成细条；`AggCard` 合集 n3 首图 `grid-row: span 2` 也在列表下覆盖；现列表下统一 `1fr` 单格并重置首图跨度。
- **对话空间设备去重**：
  - 服务端 `/api/space/peers`：设备管理登记 ID（sha256 派生 12 位）与消息里的原始设备 ID 经 `canonicalID` 归一（`did:` 去前缀、`ip:` 回退 UA 派生），当前设备优先代表 ID；同一平台已登记时过滤未登记的旧消息设备；跨账号同物理设备也按 canonical 去重。新增 `spaceDeviceAllowed` 让仅登记未发消息的设备可创建/更新设备会话。
  - Web/Android 成员弹窗：同一物理设备跨账号（同名同平台）合并为一行，在线态取或，副标题展示归属账号；成员行展示真实账号头像，设备行按 Android/iOS/PC 显示手机/显示器图标。
- **视频分享封面首帧**：未自定义封面时，单文件视频分享回退到自身；目录分享无图片时回退首段视频；`/api/share/{id}/cover` 对视频走缩略图抽帧（960px），公开页自动展示。修复 `filepath.Ext` 带点传给 `isVideoExt` 导致回退恒失败（实测 `/api/share/{id}` 回传 `cover` 且端点返回 200 image/jpeg）。
- **合集根视图统一卡片**：根视图把顶层条目与展平文件包进单张 `.combo__sections--unified` 卡片，新增「合集条目」分组头，保留 `combo-entry-*` / `combo-flat-*` e2e 契约与上下顺序。
- **消息行头像与平台图标**：Web `SpaceMessageRow` 头像按账号头像显示，无头像按发送平台（Android/iOS/PC）选手机/显示器图标；Android `SpaceChatScreen` 与成员弹窗接入 `SpacePeer.avatarUrl`（带令牌直链，Coil 加载）、平台图标与分组（会话成员 / 在线互通设备）。
- 测试：`go test ./...` 全绿（新增 `TestSpacePeersDedupeAndRegistryDevices`）；Web Vitest 130 文件 / 1003 例通过（ComboView 行数守卫 1005≤1010）；Android `testDebugUnitTest` 全量通过（含 I18nGuard/TypographyGuard 等护栏）。

## 服务端 2.0.36 / Web 2.5.97 / Android 2.4.120 vc331（2026-12-22）
- **合集下钻详情跟随选中条目**：`ComboView` 下钻目录、单击文件时把条目元信息推给右侧详情；`BrowseView.onComboPreview` 保留真实 `isDir`（此前硬编码为 `false`，导致下钻后详情停留在合集本身）。
- **合集封面快捷入口**：合集卡片 ⋯ 菜单新增「更换封面」，独立 `CollectionCoverPicker.vue` 图片选择器（仅图片、单选），选中即 `collectionUpdate` 写回合集并刷新列表与选中行，不必再进合集管理弹窗。
- **分享卡片与弹窗排版修复**：
  - `ShareCard` 网格操作行命中区收一档（28px）、间距压到 1px、复制按钮内边距收紧，最右侧撤销图标不再半溢出卡片圆角；既有操作按钮 testid 全部保留。
  - `LnBtn` 按钮文本强制不折行，窄弹窗/卡片操作行被挤压时标签不再换成两行；二维码弹窗、新建分享结果弹窗按钮改 `size="sm"` 并缩短标签（复制链接→复制、打开分享页→打开）；二维码链接胶囊约束 `width:100%/min-width:0`，长路径正常省略，不再出现横向滚动条。
- **对话空间成员弹窗**：成员头像取服务端下发 `avatarUrl`（已设头像显图片，否则回落首字色块）；设备平台图标按大小写不敏感口径区分 Android 手机 / iOS / PC（此前 `=== 'android'` 严格比较导致 Android 误显显示器图标）。
- **新建会话设备同步**：`/api/space/peers` 自账号合并设备管理登记过、但尚未在对话里发过消息的设备（按设备 ID 去重、已封禁设备不列出、平台按 UA 推断、在线口径与设备管理一致），新会话「我的设备」候选不再漏设备。
- **品牌封面默认首图兜底**：未自定义封面时，单文件图片分享用自身作封面；目录分享取根目录第一张可见图片（仅看根目录、不递归扫盘）；`resolveShareCover` 回退解析并由落地页横幅自动出现，封面端点对回退图同样返回 `image/*`。视频首帧封面本轮未纳入。
- **统计弹窗观感**：分享名过长时标题单行省略截断（不再顶坏观感）；统计弹窗头部标题/图标由危险红改为常规文本色与主色描边，复用删除确认头部样式时不再误染红色。
- 测试：`go test ./...` 全绿；Web `vue-tsc -b`、改动范围 ESLint 0 error、Vitest 130 文件 / 1003 例通过（更新合集菜单键快照含 `cover`）；Android `testDebugUnitTest` 全量通过；Playwright 合集/聚合/空间/QA 相关 146 例通过。

## 服务端 2.0.35 / Web 2.5.96 / Android 2.4.119 vc330（2026-12-22）

- **公共分享页自定义品牌 / 封面图**：
  - 服务端：`Share` 新增 `brandTitle`（≤40 字）/ `brandTagline`（≤60 字）/ `coverVPath` 与每日统计桶 `daily`；`normalizeShareBrand` 校验封面必须为存储库内存在的常见图片（jpg/jpeg/png/gif/webp/bmp/avif，≤20MB，禁止 vault/trash/排除目录）；新增 `GET /api/share/{id}/cover`（带密码校验、不记访问、`Cache-Control: private, max-age=300`）；`POST /api/shares/update` 改指针字段，仅改品牌/封面时分享码保持不变，空串可清除；`GET /api/share/{id}` 回传品牌字段与 `cover` 地址。
  - 分享落地页 `/s/{id}`：有自定义品牌时标题/副标题/首字 logo 替换默认（同时更新 `document.title`），有封面时在 hero 上方渲染横幅（带渐变遮罩与加载失败自动隐藏），密码门验证后同样应用品牌。
  - Web 管理端：新增 `ShareBrandModal.vue`（品牌标题/副标题/封面路径 + 实时预览卡 + 校验）与 `ShareCreateModal` 内可选品牌字段；卡片菜单与详情面板展示品牌信息。
- **分享统计可视化图表**：服务端 `GET /api/shares/access` 新增 `days`（7/14/30）、`daily` 连续日期序列（缺日补零）与 `totals`；访问/下载在 `RecordVisitUA` / `ConsumeDownload` 打点并按 30 天窗口滚动清理。Web 新增 `ShareDailyChart.vue`（分组柱状图 + 7/14/30 天切换 + 汇总/峰值/图例/空态），统计弹窗接入图表并支持切换天数重拉。
- **管理端批量撤销与筛选增强**：`GET /api/shares?state=` 支持全部/有效/已过期/已停用/有密码/单次/禁下载（`ValidShareState` + `ListPageFiltered`，非分页且带 state 时返回 `{items,total}`）；Web 工具栏新增分享状态筛选胶囊（compact 弹层复用），分享多选操作条新增「复制链接 / 撤销分享」，撤销走 `DELETE /api/shares?ids=a,b,c` 单请求。
- **Android 对齐**：
  - 文件分享：列表新增状态筛选胶囊、多选模式（复制所选链接 / 批量撤销单请求）、行菜单新增「品牌与封面」「访问统计」；创建与编辑表单支持品牌标题/副标题/封面路径；分享详情弹层与统计弹层内嵌 Compose 每日趋势柱状图；修复 `shares()` 的 `hasPassword` 解析（旧代码只读 `passwordSalt` 恒为 false），链接改用服务端下发 `url` 以支持自定义分享码。
  - 我的收藏 / 我的合集：新增类型筛选胶囊（全部/文件夹/视频/图片/音频/文档/压缩包/其他，复用 `FileKinds` 权威口径）；收藏页按条目类型过滤，收藏夹仅在全部/文件夹下展示；合集页按「内含该类条目」筛选（对齐 Web `filterCollectionRows`）。
- 测试：`go test ./...` 全绿（新增 `share_brand_stats_test.go`）；Web `vue-tsc -b`、改动范围 ESLint 0 error、Vitest 130 文件 / 1003 例通过（更新 `useAggScope` 查询快照含 `state`）；Android `testDebugUnitTest` 全量通过（新增 `SharesFilterTest`、`FavColKindsTest`；新增文案全部入 `strings.xml` + 英文翻译，无新增硬编码中文与裸 sp）。
## 服务端 2.0.34 / Web 2.5.95 / Android 2.4.118 vc329（2026-12-22）

- **公共分享页 `/s/{id}` 全面重构（新增 `server/share_page.go`）**：
  - 页面骨架：品牌头部 + 安全胶囊、卡片容器、hero（图标瓦片 + 名称 + 副标题 + 有效期 / 剩余下载 / 一次性 / 仅预览 / 已通过密码验证 chips）、目录搜索框 + 按类型着色的类型筛选胶囊（带计数）+ 排序下拉、可点击面包屑 + 右侧计数；按文件类型着色的 SVG 图标行、悬停高亮；保留 10 套主题色板与 CSP nonce、`share_page_xss_test.go` 全部断言。
  - 交互：目录内媒体条目（视频/音频/图片）点击弹出页内预览浮层（Esc / 遮罩关闭并释放 src）；下载改走一次性 ticket，toast 提示并本地扣减「剩余下载」，单次下载用完后自动切换失效态；密码门重做（分享名 + 显示/隐藏密码 + 空密码/错误提示 + loading，成功后 `history.replaceState` 去掉 `?pw=`）；文件分享页提供大尺寸播放/预览 + 下载主按钮 + 新窗口打开 + 媒体 error 兜底；加载/失败/空态卡片与 toast。
  - 安全与正确性修复（`server/security.go`）：① `/s/{id}` 对应文件/目录已被删除时落地页正确返回 404「分享的文件已不存在 / 分享的目录已不存在」，不再渲染坏播放器（同时单文件分享回传 `size`/`modTime`）；② `GET /api/share/{id}` 带 `?p=` 的子目录请求不再累加访问次数（仅根请求记访问，异常分支仍逐条记录）；③ 分享页响应新增 `X-Content-Type-Options: nosniff`、`X-Robots-Tag: noindex, nofollow`、`Referrer-Policy: no-referrer`；④ 修复子目录 / 下载 / 预览请求 URL 漏带 `p` 参数（`qs(p)` 实际用到了未传入的第二参）导致面包屑变了而列表仍是根目录的问题。新增 `server/share_info_extra_test.go`。
- **Web「文件分享」管理界面（`#/browse?scope=shares`）**：
  - `ShareCard.vue` 网格卡重做：16/10 状态色渐变封面区（图标瓦片 + 右上状态标 + 左下链接胶囊 + 右下悬停「打开 ›」胶囊），名称 + 单行元信息 + 分隔线操作行；列表模式保留。
  - `DetailPanel.vue` 新增分享专属详情：渐变预览、链接瓦片 + 状态标签、可复制的分享链接框（`detail-share-copy`）、chips、三格统计（访问 / 下载 / 剩余下载）、信息卡（类型、有效期、下载上限、单次、来源路径、存储库、创建于）、带 globe 图标的主按钮。
  - 卡片/行 `⋯` 菜单补全并分组（操作：打开分享页 / 复制链接 / 二维码 / 修改分享码 / 统计；危险：撤销分享），`useBrowseAggOps.ts` 支持 `open` 打开落地页、提交分享码后就地回写并刷新选中行、新增 `onShareCreated`（列表强制刷新 + 计数刷新 + 选中新分享 + toast），修复「新建分享」成功后列表不刷新与改分享码后选中行不更新。
  - 拆出 `ShareCodeModal.vue`（4~32 位校验、错误提示、实时链接预览、Enter 提交）与 `ShareQrModal.vue`（二维码 + 链接胶囊复制 + 打开分享页）；`AggScopeView` shares 列宽 230px 并取消 1200 以下强制单列。
  - `ShareCreateModal.vue` 重构：新增「1 小时」有效期；下载上限整数校验（修复输入小数导致 400）+ 错误文案 + 禁用态；关闭下载时禁用「单次」「下载上限」，单次与下载上限互斥；创建成功态展示标签 chips、分享链接、二维码（220px，失败隐藏）及「复制链接 / 打开分享页 / 再建一个 / 完成」。
- 测试：`go test ./...` 全绿（含新增分享页测试）；Web `vue-tsc -b`、ESLint 0 error、Vitest 130 文件 / 1001 例、Playwright 聚合/一致性/合集/QA 66 例通过；实测公共分享页子目录下钻返回正确列表（12 项）。

## 服务端 2.0.33 / Web 2.5.94 / Android 2.4.118 vc329（2026-12-21）

- **Web「我的合集」界面优化（与收藏夹卡片统一视觉语言）**：
  - 列表卡：`AggScopeView` 合集网格加宽到 `minmax(212px, 1fr)`；`AggCard` 新增合集变体——封面优先显式封面图，否则取合集内前 4 张图片/视频条目做 1/2/3/4 张自适应拼贴（目录、失效、非媒体条目跳过），底部渐变 + 左下「N 项」角标，右下悬停「打开 ›」胶囊按钮（点击直接下钻，不误触选中），正文显示名称 + 「N 项内容」+ 更新时间；悬停浮起、按压回弹、键盘 Enter/Space 可达；列表模式显示首张封面并把操作收成整行。
  - 详情面板：合集选中时展示拼贴预览与「类型 合集 / 包含 N 项内容 / 失效 N 项 / 更新」，主按钮改为「打开合集」（不再让用户绕道管理弹窗才能看内容）；卡片悬停/选中态与收藏夹一致（2px 主色内描边）。
  - 卡片 ⋯ 菜单补齐全套闭环：打开合集 / 合集管理 / 重命名 / 统计 / 复制清单｜危险：撤销合集（分组标题 + 分隔线）；新增轻量 `CollectionRenameModal.vue`，改名后同步刷新列表与详情（与合集管理弹窗同一接口 `collectionRename`）。
  - 修复合集范围类型胶囊筛选恒为空：合集是容器，现按「内含条目类型」筛选（`filterCollectionRows`：文件夹→含文件夹、视频→含视频、图片→含图片…；失效条目不计数），关键词仍匹配合集名与条目路径。
  - 修复合集条目为字符串路径（旧数据 / 测试替身）时封面计算崩溃的问题：`useAggScope` 统一归一为 `{vpath,name,isDir,missing}`。
- **合集下钻页（ComboView）打磨**：
  - 网格卡封面区铺满卡片宽度（16/10 比例）+ 图标模式同步放大，「移除」按钮移到左上角胶囊，不再压住底部元信息；卡片圆角/溢出裁切统一。
  - 「合集内所有文件」展平区改为可折叠小节（标题即按钮，带 chevron 与 `aria-expanded`），大合集可一键收起；与文件夹区之间加分隔线。
- **合集管理弹窗（CollectionManageDialog）**：条目列表加 48×34 缩略图（图片/视频真实缩略图，失败隐藏）、路径副标题、失效标记，标题补「N 个文件夹 · M 个文件」计数。
- 测试：Web `vue-tsc -b`、ESLint 0 error、Vitest 130 文件 / 1001 例通过（新增合集类型筛选 2 例、合集菜单键更新）、Playwright 合集/聚合/浏览/QA 回归 111 例通过。

## 服务端 2.0.32 / Web 2.5.93 / Android 2.4.118 vc329（2026-12-21）

- **修复 Android 滤镜切换又失效（根因：首次未建立 VideoSink 效果管线）**：反编译 Media3 1.4.1 `MediaCodecVideoRenderer.onEnabled` 确认——渲染器只在播放器实例第一次 `onEnabled` 时根据 `videoEffects != null` 决定是否创建 `VideoSink`（GPU 效果管线），随后把 `hasSetVideoSink` 永久置 true 不再创建；2.4.117 为避开切清晰度报错，在无滤镜时跳过首次 `setVideoEffects(emptyList())`，导致 `videoEffects` 保持 null、走直通输出，之后点击预设的 `setVideoEffects(非空)` 只改字段（`videoSink == null`）画面毫无变化。修复（`player/LiveVideoFilters.kt` `syncLiveVideoEffectsBeforePrepare`）：每个新播放器实例首次 prepare 前**必须无条件下发一次** `setVideoEffects(effects)`（哪怕是空列表）先建立效果管线；同一播放器实例后续 `force=false` 且效果状态一致时仍不重复下发（保留「开滤镜切清晰度不报错」修复），`force=true`（点预设/拖滑杆/恢复原画/出错恢复）立即生效。新增单测 `firstSyncOnNewPlayerAlwaysSendsEffectsEvenWhenEmpty` 守护。
- **Web「我的收藏」界面继续优化**：
  - 新增 `FavFolderShelf.vue`（收藏夹小节头 + 卡片网格 + scoped 样式）：卡片放大到 `minmax(212px,1fr)`、圆角卡片悬停浮起/按压缩放/键盘聚焦环；封面按张数拼贴（1 张铺满、2 张并排、3 张首图占左列两行、4 张 2×2，修复单图只占左上角）；封面底部渐变 + 项数角标，右侧悬停「打开 ›」胶囊按钮；卡片正文显示名称 + 「N 项内容」+ 更新时间；支持 Tab/Enter/Space 键盘操作；列表模式只显示首张封面（修复原 `nth-child` 误伤首图）并把「打开」压成图标按钮。
  - 有收藏夹但没有散落收藏时：大号居中空态改为矮提示条（图标 + 「收藏都在收藏夹里」+ 拖拽归组说明 + 去浏览文件），消除整页大片留白；有散落收藏时补「散落的收藏 N 项」小节头与「收藏夹」层级对齐。
  - 计数口径统一：页头 `跨存储库聚合 · N 个收藏夹 · M 项`（收藏夹内条目 + 散落收藏）；页脚 `收藏夹 N 个 · 散落收藏 M 项`；详情空态摘要位置同步。
  - 修复选中收藏夹卡片后详情面板「打开」报「缺少存储库信息」及出现「取消收藏」误操作：收藏夹行标记 `favFolder`，主按钮改「打开收藏夹」并走收藏夹下钻，动作列表为空；详情面板类型显示「收藏夹」、包含「N 项内容」、更新日期。
- **修复收藏夹同秒创建 ID 碰撞（顺手发现的 bug）**：`newFavFolderID` 只用秒级时间戳，同一秒内创建多个收藏夹会得到相同 ID，后续对其中一个加条目/改名/删除会命中错误收藏夹（实测连续创建 3 个全部落到第一个）。新增 `uniqueFavFolderID` 在冲突时追加递增序号，并补 Go 测试 `TestFavFolderCreateSameSecondUniqueID`。
- 验证：Web `vue-tsc -b`、ESLint 0 error、Vitest **130 文件 / 999 例**、Playwright 收藏/聚合/合集/QA 回归 **96 例**通过；Android 全量单测 **1186 例** 0 失败；go test 全绿；`release.ps1 -AndroidOnly` 产出 `release/linNasPro-2.4.118-release.apk`（+sha256）。
## 服务端 2.0.31 / Web 2.5.92（2026-12-21，热修）

- **修复「文件行「⋯」更多菜单点了没反应，并且页面抖动」**：根因是 `browseView.css` 以 `<style scoped>` 挂在 `BrowseView.vue` 上，但行菜单 DOM 由子组件 `BrowseRowMenu.vue` Teleport 到 `body`，带的是子组件自己的 scope id，导致 `.rowmenu` / `.rowmenu-mask` 的 `position: fixed`、层级、宽高、圆角等样式全部失效；菜单掉进文档流尾部（视口下方）把页面高度瞬间顶高约 577px、出现/消失滚动条（页面抖动），菜单本体在首屏之外看不见，点外部也无法关闭。修复：将全部行菜单/窄屏上滑面板样式迁入 `BrowseRowMenu.vue` 的 `<style scoped>`，并移除 `browseView.css` 中失效规则；用真实 2.0.30 服务 + 无头浏览器实测：菜单出现在光标附近（204×560，位于视口内），遮罩铺满视口，点外部正常关闭，页面高度不再变化。
- **修复播放器 setup 阶段 TDZ 报错**：`PlayerModal.vue` 的 `{ immediate: true }` 换源 watcher 在声明 `vaultFallbackSeq / vaultFallbackBusy / vaultFallbackTried` 之前就执行，启动即抛 `ReferenceError: Cannot access '...' before initialization`（`AppLayout` chunk）；已将保险箱直链兜底状态声明前移到 watcher 之前。
- **E2E 修正**：`efficiency.spec.ts` 批量删除用例仍在点旧版 `select-all`，改为新顶栏 `toolbar-select-all`（`efficiency.spec` 11/11 通过）。
- 验证：Web `vue-tsc -b`、ESLint 0 error、Vitest **130 文件 / 999 例**通过（新增 行菜单样式归属、播放器 watcher 声明顺序 2 例守卫）；服务端发布构建 + `go test` 通过；Android 端本轮无改动（仍 2.4.117 / vc328）。

## 服务端 2.0.30 / Web 2.5.91 / Android 2.4.117（2026-12-21）

- **双端修复「开了滤镜再切换清晰度视频播放报错」**：
  - **Android 根因**：`prepareMedia` 在 `prepareMediaEx()`（`setMediaItem` + `prepare`）之后又调用 `applyLiveVideoEffects(immediate = true)`，切换清晰度重建解码器时 `ExoPlayer.setVideoEffects` 通过 renderer message 重配 GPU 效果管线，与 MediaCodec / VideoSink 初始化竞争导致播放报错；且兜底重试 `tryPlaybackFallback` 不关闭滤镜，会反复失败循环。
  - **Android 修复**（`player/LiveVideoFilters.kt`、`PlayerProgressTranscode.kt`、`PlayerMediaItem.kt`、`PlayerGestureAndError.kt`、`PlayerController.kt`）：新增 `syncLiveVideoEffectsBeforePrepare(force)`，在 `setMediaItem` **之前**同步效果（同一播放器同参数已生效时不重复 `setVideoEffects`，无滤镜且此前未启用效果时不进入效果管线），取消 prepare 后的二次重配；`prepareMediaEx` / `reloadTranscode` / `prepareVaultTranscode` / 字幕重建 / 失败重试统一改走该入口；出错重试阶段或解码/帧处理类错误（`isLikelyVideoPipelineError`）自动 `disableLocalFiltersForRecovery()` 复位滤镜并提示「滤镜已暂时关闭，正在恢复播放」（中/英），避免死循环。
  - **Web 修复**（`stores/quality.ts`、`FilterPanel.vue`、`PlayerModal.vue`、`api/modules/quality.ts`）：`quality.load(client, force)` 支持强制刷新且旧在途请求作废（用 `loadSeq`），新增 `upsertProfile`；应用滤镜成功后强制刷新档位，若 `/available` 仍未包含新 `filter-*` 档位则用 `/filters/apply` 响应补齐（含 `label`），避免 `setProfile` 失败、当前档停在旧清晰度导致切换错乱；`onVideoError` 回退到切换前档位/原画时同步 `pendingQualitySeek.profileId`，`loadedmetadata` 不再把实际在播档位误记为失败的目标清晰度。
  - **「更多」按钮/菜单点击仍无反应（Web）**：`LnMenu.vue` 锚点改在捕获阶段处理（`@click.capture`），避开插槽内按钮 `@click.stop` 吞掉点击导致菜单不弹的问题（已进入本次内嵌前端产物）。
- **测试**：Web `vue-tsc -b`、ESLint 0 error、Vitest **130 文件 / 997 例**通过（新增 force load 防旧响应覆盖、upsertProfile 补齐滤镜档 2 例）；Android 全量单测通过（新增管线错误判定、切流前同步效果与兜底关滤镜护栏 2 例）。

## 服务端 2.0.29 / Web 2.5.90 / Android 2.4.116（2026-12-21）

- **Android 滤镜改为本地实时 GPU 效果（不再黑屏/不再需要「应用」）**：
  - 新增 `player/LiveVideoFilters.kt`：用 Media3 `setVideoEffects`（新增 `media3-effect:1.4.1` 依赖）把 brightness/contrast/saturate/grayscale/sepia/hue/sharpen 合成 4x4 色彩矩阵，blur 走 `GaussianBlur`，vignette 通过 `PlayerView` foreground 的径向渐变叠层实时预览，参数变化直接刷新渲染链，不向服务端烧录、不重新 prepare/拉流；因此本地 `file://`、任意第三方直链、普通库、保险箱、对话空间附件全部即时支持滤镜。
  - 预设点击 → `applyFilterPreset` 立即生效；拖动滑杆 → `setFilterValue` 以约 20fps 合并刷新，边拖边看效果；移除滤镜面板底部「应用」按钮（保留「恢复原画 / 重置」）；换流/清晰度切换/重试兜底后自动重刷本地效果。
- **Android 文件页顶部工具栏按参考图两行重构**：第一行标题/面包屑 + 右侧视图切换/更多；第二行类型胶囊（全部/文件夹/视频/图片/音频/压缩包/其他，横向滚动）+ 搜索图标 + 排序；类型筛选直接从胶囊切换，不再只藏在筛选弹层里，`FileTabController` / `FileTabSortView` 同步 `headerState.typeFilter`。
- **全站「⋯」点击修复（Web）**：
  - `LnMenu.vue` 弹层改为 Teleport 到 body + fixed 定位（自动向上翻转、滚动/缩放重定位、点击外部/Esc 收起），不再被卡片 `overflow:hidden` 或层叠上下文裁切。
  - `AggCard.vue`：LnMenu 根节点作为右上角锚点；无 `moreActions` 的聚合页按钮恢复右上角绝对定位，避免被误挪到卡片流内。
  - `LibraryGrid.vue`：去掉外层 `@click.stop` 拦截（它阻止了点击冒泡到 `LnMenu` 锚点，导致存储库卡片「⋯」点击无效）。
- **Web 媒体库工具栏视觉对齐**：类型/视图 `.med__seg` 改为参考图同款无边框胶囊（选中浅主题底 + 主色文字）；媒体内联播放器控制条在 ≤1440 下收紧按钮/间距并隐藏音量百分比，修复新增画质/滤镜入口后控制条换行导致的几何失败（`qa-independent-fixes` 现已通过）。
- **测试**：Web `vue-tsc -b`、ESLint 0 error、Vitest 130 文件 / 995 例全绿；`qa-independent-fixes` + `aggregate` + `layout` + `media-order-fit` 41 例 E2E 全过；Android 全量单测通过（新增 `LiveVideoFiltersTest`）。

## 服务端 2.0.28 / Web 2.5.89 / Android 2.4.114（2026-12-21）

- **Android 对话空间收藏跳转修复**（`SpaceHomeScreen.kt` / `SpaceHomeFlows.kt` / `SpaceSelectSearch.kt` / `SpaceChatScreen.kt` / `SpaceActivity.kt` / `SpaceConversationFlows.kt`）：
  - `loadStarred` 记录收藏列表对应的会话 `starredConv`，切会话时丢弃过期请求；点收藏优先定位原会话，会话列表未加载/过期时先刷新一次再跳转，不再误回落自会话或弹「暂无可选账号」。
  - 去掉固定 160ms 延时，等待目标会话最新一页加载完成后再定位；`revealMessage` 改为 `pendingRevealSeq`，由 `SpaceProtoMessageList` 在真实渲染行集合（已按撤回/系统消息开关过滤）上消费，彻底消除与自动滚底的竞态与行索引错位；目标已不在可见行时清掉标记，滚动加 `runCatching` 兜底。
- **Android 对话空间视频滤镜/清晰度修复**（服务端 `quality_profile_api.go` / `space_attachments.go`；Android `QualityFilters.kt` / `QualityMenu.kt` / `PlayerProgressTranscode.kt`）：
  - 根因:空间附件走 `http://.../api/space/attachment?id=...` 签名直链，`applyPlayerFilter`/`pickQualityProfile`/`loadQualityProfiles` 原先只接受 `/` 与 `vault:` 键，直接静默返回；现在允许空间附件直链并给直链追加 `profile`/`client=android`（保留签名参数），拖动/重试兜底同步带 `profile`/`t`，失败自动降回原画。
  - 服务端：`handleQualityFilterBurn` / `handleQualityActivate` 对附件 URL 直接返回原附件直链 + `profile/client` 而非无效的 `/api/stream?vpath=...`；`handleSpaceAttachment` 对带 `profile` 的视频附件复用 `streamVideo` 转码/烧录管线；新增 Go 测试覆盖附件 URL 与签名参数保留。
- **Android 多选栏主题化**（`SpaceChatScreen.kt`）：`SpaceMultiBar` 改用主题 token（`surface/surfaceHigh/outline/primary/danger`），浅色/深色主题一致；消息选中框由圆形统一为 4dp 圆角方形。
- **Web 全站「⋯」交互与展示**：
  - 修复聚合卡片「⋯」点击无效果：`AggCard.vue` 去掉按钮上多余的 `@click.stop`（此前拦截冒泡导致外层 `LnMenu` 锚点收不到点击），菜单打开时卡片 `overflow: visible` 不再裁切弹层。
  - 文件行/网格、聚合卡、会话列表、存储库卡片、保险箱行/网格统一恢复为悬停才显示，保留键盘聚焦、当前/选中态、菜单展开（触屏 `hover: none` 常显兜底）。
- **Web 顶部工具栏统一**（`BrowseView.vue` / `ViewSeg.vue` / `browseView.css`）：目录、全部存储库、收藏、合集、分享、回收站、按类型页全部统一为参考图两行——第一行面包屑/范围标题 + 右侧「最近 / 视图 / 全选 / 刷新」，第二行类型胶囊 + 搜索 + 排序 + 升降序；按类型页补齐页头图标映射；同步更新 E2E 几何断言。
- **测试**：Go 新增附件滤镜 URL 测试并通过；Web `vue-tsc -b`、ESLint 0 error（5 既有 warning）、Vitest 130 文件 / 995 例全绿、聚合/工具栏 Playwright 29 例通过；Android `:app:compileDebugKotlin` 与相关单测（QualityFilters / Space / 拆分守卫）通过。

## 服务端 2.0.27 / Web 2.5.88 / Android 2.4.113（2026-12-21）

- **Web 聚合页与交互视觉统一（用户 6 条清单）**：
  - **聚合页卡片 / 筛选条统一**（`AggCard.vue` / `ShareCard.vue` / `TrashRow.vue` / `AggFilterBar.vue` / `ComboView.vue` / `comboView.css` / `browseView.css`）：聚合卡、分享卡、回收站卡、收藏夹卡统一圆角 `--radius-lg` + 悬停抬起 / 阴影 + 淡色渐变封面；`AggFilterBar` 类型胶囊改为无边框 + 选中浅主题底粗字，排序文案统一「按名称 / 按大小 / 按时间」，视图切换改纯图标分段；合集分类 chip 与搜索框同步新工具栏语言。
  - **全站选中框统一为 `LnCheck`**：新增 `components/ui/LnCheck.vue`（圆角方形 5px + 主色实底对勾 + 半选态 + 键盘焦点圈 + 隐藏原生 input 保留 `.check()` 兼容），替换文件列表/网格、聚合卡、分享卡、回收站、文件与聚合工具栏全选、合集与收藏夹下钻、合集添加、目录选择器、压缩包预览、保险箱浏览/导入/系列添加、分享创建与上传冲突「记住选择」中的原生 checkbox / square 图标 / 圆形 tick；保险箱自有勾选框同步 16px / 5px 圆角。
  - **「⋯」全部常显**：文件行/网格、聚合卡、会话列表更多按钮不再依赖 hover 才出现（会话行给标题预留按钮宽度，不再悬停隐藏时间）。
  - **窄屏行菜单改底部动作面板**：新增 `BrowseRowMenu.vue` 从 `BrowseView.vue` 外移，≤720px 时以遮罩 + 底部上滑面板（拖拽把手 / 44px 项高 / 取消按钮 / 安全区 / 减少动效适配）呈现；桌面仍按点击坐标定位。
  - **存储库卡片「⋯」闭环**（`LibraryGrid.vue` / `api/modules/storage.ts` 新增 `libUpdate`）：管理员卡片右上角常显「⋯」，提供「重命名」（弹窗调用 `POST /api/libs/update`，携带当前 `readOnly` 避免误改只读状态）与「管理存储库」（跳转 `/settings?section=index`）；重命名后同步刷新卡片、详情与侧栏。
  - **文件夹「包含 N 项」按路径缓存**（`useBrowseDetailExtras.ts` 新增可测 `createDirCountLoader`）：按 vpath 缓存 30s + 并发去重 + 命中缓存同步显示，避免重复选中同一文件夹反复请求 `/api/info`；新增 `useBrowseDetailExtras.test.ts` 3 例。
  - **工具栏响应式修复**：`FileToolbar.vue` 在主区被详情面板/侧卫挤窄时整体换行（类型筛选一行、搜索排序一行），不再出现子项互相压住或溢出到相邻栏；聚合页头部去掉外层横向滚动。
- **顺手修复**：清理 `ShareCard.vue` / `TrashRow.vue` / `comboView.css` / `AppLayout.vue` / `settingsPanel.css` / `TasksView.vue` 共 6 处 `monospace);` 多余右括号导致的 CSS 规则失效；文件列表选中态名称样式钩子由不存在的 `.fe__nm` 修正为 `.fe__name`；同步更新 `browse.spec.ts` 的全选入口与排序文案断言。
- **测试**：Web `vue-tsc -b` 通过、ESLint 0 error（5 既有 warning）、Vitest **130 文件 / 995 例**全绿；样式与拆分守卫全绿；相关 Playwright 用例（`browse-aggregate-consistency.spec.ts` 21 例、`browse.spec.ts` / `combo.spec.ts` / `combo-drill-rows.spec.ts` / `qa-independent-fixes.spec.ts` 受影响用例）通过；`BrowseView.vue` 2478 行、`ComboView.vue` 1001 行、`VaultView.vue` 2377 行。
- **版本与发版**：服务端 **2.0.27**、Web **2.5.88**（Android 本轮无改动，沿用 2.4.113）；产物 `release/linNasPro-server-2.0.27-windows-amd64.exe`（带 `.sha256`）。

## 服务端 2.0.26 / Web 2.5.87 / Android 2.4.113（2026-12-21）

- **Web 视觉按参考图整体改造（全部文件 + 保险箱）**：
  - **全部文件 · 存储库卡片**（`LibraryGrid.vue`）：白底圆角卡片 + 顶部淡色渐变封面区 + 居中圆角字母图标（蓝 / 紫 / 青三色轮换）+ 名称 / 已用与总量 / 彩色进度条 / 文件数与百分比；列表模式库标与进度条同步三色主色，告警色仍按容量级别覆盖。
  - **顶部工具栏**（`FileToolbar.vue` / `ViewSeg.vue` / `BrowseView.vue`）：目录页改为两行——第一行面包屑（库内带「全部存储库」根入口，根层显示「全部存储库 › 全部文件」）+ 右侧「最近 / 网格 / 列表 / 全选 / 刷新」图标组；第二行类型胶囊（无边框，选中浅主题色底）+ 胶囊搜索框「在本目录内搜索…」+ 排序「按名称 / 按大小 / 按时间」+ 排序方向。根层不再渲染空工具条。
  - **更多菜单分组**（`useBrowseRowMenuItems.ts` / `LnMenu.vue` / `BrowseView.vue`）：按参考图分为 传输（下载 / 预览解压 / Zip 下载 / 分享 / 分享到对话空间）、组织（加入合集 / 收藏 / 媒体库展示切换）、管理（重命名 / 移动到 / 复制到 / 移入保险箱 / 详情）、危险（删除，红色 + 分隔线）；菜单高度按分组估算防贴底裁切。
  - **详情面板**（`DetailPanel.vue`）：文件 / 文件夹 / 聚合行 / 存储库统一为「16:10 圆角预览（文件夹浅蓝渐变封面 + 大文件夹图标，视频深色底 + 居中播放按钮）→ 名称 → 描边信息卡（虚线分隔、值右对齐加粗）→ 胶囊快捷操作（下载 / 分享 / 收藏）→ 两列动作网格（打开主蓝实底、重命名 / 移动到 / 复制到 / Zip 下载 / 删除红色描边）」。未选择空态居中图标 + 说明 + 范围 / 位置 / 操作信息卡 + 新建 / 上传按钮。
  - **保险箱**（`VaultView.vue` / `vaultView.css`）：根总览网格卡片改为与全部文件同构的三色渐变封面卡（淡色渐变顶区 + 圆角图标块 + 名称 / 用量 / 进度条 / 文件数与占比），列表模式同步三色图标块；顶栏视图切换改为浅主题色高亮分段；移除点阵底纹，统一圆角间距；修复 `.vroot__chev` 多余右括号导致的 CSS 规则失效。
- **顺手闭环与 bug 修复**：文件夹详情「包含 N 项」改为选中后异步调 `/api/info` 统计真实子项数（失败保留「—」）；补齐详情空态「新建 / 上传」与顶栏刷新按钮；文件详情展示媒体库「展示 / 已隐藏」状态；收藏按钮文案与实心星标跟随状态；面包屑补齐「全部存储库」根级入口。
- **新增测试**：`useBrowseRowMenuItems.test.ts`（3 例锁定分组顺序 / 压缩包 / 只读分支）。
- **测试**：Web `vue-tsc -b` 通过、ESLint 0 error（5 既有 warning）、Vitest **129 文件 / 992 例**全绿、样式与拆分守卫（styleGuard / styleTokenGuard / css-compat / splitGuard / Browse·Vault 行数守卫）全绿；`npm run build:embed` 通过。
- **版本与发版**：服务端 **2.0.26**、Web **2.5.87**（Android 本轮无改动，继续沿用 2.4.113）；产物 `release/linNasPro-server-2.0.26-windows-amd64.exe`（带 `.sha256`）。

## 服务端 2.0.25 / Web 2.5.86 / Android 2.4.113（2026-12-21）

- **大文件拆分第四批（纯重构，无行为变更）**：
  - **Web**：`VaultView.vue` 2584→2366 行，键盘导航（条目列表与根卡两组 `useHotkeys`、光标移动 / 返回 / 上钻）抽到 `useVaultKeyboard.ts`，初始化 / 解锁 / 改密 / 旧容器迁移 / 新建文件夹 / 删除抽到 `useVaultSession.ts`；`BrowseView.vue` 2535→2465 行，目录键盘导航 / Ctrl+L 跳转快捷键 / 列头排序切换抽到 `useBrowseKeyboard.ts`；`PlayerModal.vue` 1402→1331 行，进度条悬停画面预览（悬停时间、防抖截图、序号防串帧、清理）抽到 `usePlayerSeekPreview.ts`。
  - **Web 守卫**：`vaultViewSplitGuard` 行数上限收紧到 2400、`browseViewSplitGuard` 收紧到 2500，并各新增新文件的防回抄断言；新增 `playerModalSplitGuard.test.ts`（上限 1360）。
  - **Android**：`ImageActivity.kt` 972→868 行，保存到 SAF 目录与分享（含 `prepareShareUri`）抽到 `ImageShareActions.kt`（`ImageActivity` 扩展函数），`urls`/`names`/`currentIndex`/`httpClient`/`isHttp`/`sanitize`/`toast` 放宽为 internal；`ImageComposeGuardTest` 行数上限收紧到 880 并新增保存/分享外移防回抄断言。
- **测试**：Go `go test ./...` 全绿；Web ESLint 0 error（5 既有 warning）、`vue-tsc -b` 通过、Vitest **128 文件 / 989 例**全绿、`npm run build:embed` 通过；Android `:app:testDebugUnitTest`（1178 例）全绿、`:app:lintDebug` 通过。
- **版本与发版**：服务端 **2.0.25**、Web **2.5.86**、Android **2.4.113（versionCode 324）**；产物 `release/linNasPro-server-2.0.25-windows-amd64.exe` 与 `release/linNasPro-2.4.113-release.apk`（各带 `.sha256`）及 `android-version.json`；改动已提交推送并附 `v2.0.25` 标签。
- **剩余大文件（后续可继续）**：Web `SpaceView.vue` 1536、`PlayerModal.vue` 1331、`SearchView.vue` 896、`SpaceConversations.vue` 882、`MusicView.vue` 773；Android `PlayerController.kt` 1012、`ui/tabs/TransferTabController.kt` 839、`ui/player/PlayerSheetsController.kt` 831、`ScreenScaffold.kt` 733、`SpaceHomeFlows.kt` 716、`ClientAdmin.kt` 713；服务端 Go 文件内聚度高，优先级最低。
## 服务端 2.0.24 / Web 2.5.85 / Android 2.4.112（2026-12-21）

- **大文件拆分第三批（纯重构，无行为变更）**：
  - **Web**：`ComboView.vue` 1469→1005 行，465 行 scoped 样式外移到 `comboView.css`，SFC 改为 `<style scoped src="./comboView.css">`；`comboViewSplitGuard.test.ts` 行数上限收紧到 1010，并新增样式外移防回抄断言。
  - **Android**：`MainActivity.kt` 1114→1051 行，关于弹窗 / 更多菜单 / 当前库只读判定 / 通用动作面板抽到 `MainActivityDialogs.kt`（`MainActivity` 扩展函数），`currentTab`、`transferTab`、`downloadTreeLauncher`、`meVersion` 放宽为 internal。
  - **Android 测试与基线**：`SheetMigrationTest` 主页弹层检查合并读取 `MainActivityDialogs.kt`；`i18n-baseline.txt` 中 `MainActivity.kt` 中文字面量 19→13，新增 `MainActivityDialogs.kt` 6 条。
- **测试**：Go `go test ./...` 全绿；Web ESLint 0 error（5 既有 warning）、`vue-tsc -b` 通过、Vitest **127 文件 / 985 例**全绿、`npm run build:embed` 通过；Android `:app:testDebugUnitTest` **1178 例**全绿、`:app:lintDebug` 通过。
- **版本与发版**：服务端 **2.0.24**、Web **2.5.85**、Android **2.4.112（versionCode 323）**；产物 `release/linNasPro-server-2.0.24-windows-amd64.exe` 与 `release/linNasPro-2.4.112-release.apk`（各带 `.sha256`）及 `android-version.json`；改动已提交推送并附 `v2.0.24` 标签。
- **剩余大文件（后续可继续）**：Web `VaultView.vue` 2584、`BrowseView.vue` 2535、`SpaceView.vue` 1536、`PlayerModal.vue` 1402、`SearchView.vue` 896、`SpaceConversations.vue` 882、`MusicView.vue` 773；Android `PlayerController.kt` 1012、`ImageActivity.kt` 972、`ui/tabs/TransferTabController.kt` 839、`ui/player/PlayerSheetsController.kt` 831、`ScreenScaffold.kt` 733、`SpaceHomeFlows.kt` 716、`ClientAdmin.kt` 713；服务端 Go 文件内聚度高，优先级最低。

## 服务端 2.0.23 / Web 2.5.84 / Android 2.4.111（2026-12-21）

- **大文件拆分第二批（纯重构，无行为变更）**：
  - **Web**：`StorageOverviewTab.vue` 2090→1142 行，947 行 scoped 样式外移到 `storageOverviewTab.css`；`MediaView.vue` 2376→1518 行，857 行样式外移到 `mediaView.css`；`OverviewView.vue` 1848→742 行，1105 行样式外移到 `overviewView.css`；`SettingsPanel.vue` 1709→1344 行，364 行样式外移到 `settingsPanel.css`；四个 SFC 均改为 `<style scoped src="...">`。
  - **Web 守卫**：`mediaViewSplitGuard.test.ts` 行数上限收紧到 1525、`storageOverviewTabSplitGuard.test.ts` 收紧到 1150，并各新增样式外移防回抄断言（SFC 不得再内联 `<style scoped>`、外移 CSS 必须存在）。
  - **Android**：`StorageScreen.kt` 973→714 行，建议卡文字按钮 / 建议行抽到 `ui/storage/StorageSuggestComponents.kt`，`CardHead` / `OverviewCard` / `DisksCard` / `LargeCard` 抽到 `ui/storage/StorageOverviewCards.kt`（同包 internal）；`FileTabController.kt` 1054→900 行，收藏 / 最近 / 内容搜索 / 搜索历史四个方法搬到 `ui/tabs/FileTabFavorites.kt`（`FileTabController` 扩展函数）。
  - **Android 守卫**：`StorageScreenSplitGuardTest` 新增行数上限 720 与两个新文件的防回抄断言；`FileTabSplitGuardTest` 非空行上限收紧到 820、新增 `FileTabFavorites.kt` 函数存在与防回抄断言；`SheetDialogsTest`、`VisibilityTest` 的 FileTab 源码拼接列表补入 `FileTabFavorites.kt`。
- **测试**：Go `go test ./...` 全绿；Web ESLint 0 error（5 既有 warning）、`vue-tsc -b` 通过、Vitest **127 文件 / 984 例**全绿、`npm run build:embed` 通过；Android `:app:testDebugUnitTest` **1178 例**全绿、`:app:lintDebug` 通过。
- **版本与发版**：服务端 **2.0.23**、Web **2.5.84**、Android **2.4.111（versionCode 322）**；产物 `release/linNasPro-server-2.0.23-windows-amd64.exe` 与 `release/linNasPro-2.4.111-release.apk`（各带 `.sha256`）及 `android-version.json`；改动已提交推送并附 `v2.0.23` 标签。
- **剩余大文件（后续可继续）**：Web `VaultView.vue` 2584、`BrowseView.vue` 2535、`SpaceView.vue` 1536、`ComboView.vue` 1469、`PlayerModal.vue` 1402、`SpaceConversations.vue` 882、`SearchView.vue` 896；Android `MainActivity.kt` 1114、`PlayerController.kt` 1012、`ImageActivity.kt` 972、`ui/tabs/TransferTabController.kt` 839、`ui/player/PlayerSheetsController.kt` 831、`ScreenScaffold.kt` 733、`SpaceHomeFlows.kt` 716；服务端 Go 文件内聚度高，优先级最低。

## 服务端 2.0.22 / Web 2.5.83 / Android 2.4.110（2026-12-21）

- **大文件拆分第一批（纯重构，无行为变更）**：
  - **Web**：`SpaceView.vue` 1736→1536 行，输入区（发送文字 / 上传附件 / 失败重试 / 拖拽粘贴上传 / 引用回复）抽到 `useSpaceComposer.ts`，附件落盘目录选择器（浏览 / 新建子目录 / 保存）抽到 `useSpaceDropDir.ts`；`VaultView.vue` 3714→2584 行，1034 行 scoped 样式外移到 `vaultView.css`，存储库总览根列表 / 根卡键盘导航 / 容量文案抽到 `useVaultRoots.ts`；`BrowseView.vue` 3391→2537 行，三个 scoped 样式块合并为 754 行 `browseView.css`，聚合范围键盘导航与深链回填抽到 `useBrowseAggNav.ts`，Ctrl+L 路径跳转抽到 `useBrowseJump.ts`。
  - **Android**：`SpaceChatScreen.kt` 1014→681 行，头像 / 附件 / 链接卡片 / 发送中与失败重试行 / 底部输入区抽到 `ui/space/SpaceChatComposer.kt`；`MainActivity.kt` 1208→1114 行，连接状态灯 / 状态机副作用 / 探活 / 登录后加载 / 首启向导抽到 `MainActivityConnection.kt` 扩展函数（宿主成员由 private 放宽为 internal），状态「未连接」文案改走 `R.string.main_status_disconnected`。
  - **守卫同步**：SpaceView / VaultView / BrowseView 拆分守卫收紧行数上限并新增防回抄断言（Space≤1600、Vault≤2700、Browse≤2650）；`styleTokenGuard.test.ts` 命中区豁免改指向 `vaultView.css` / `browseView.css`；`PerfBudgetTest.coldStartFetchesDisksInParallelOnce` 合并读取 `MainActivity.kt` + `MainActivityConnection.kt`。
- **测试**：Go `go test ./...` 全绿；Web ESLint 0 error（5 既有 warning）、`vue-tsc -b` 通过、Vitest **127 文件 / 982 例**全绿、`npm run build:embed` 通过；Android `:app:testDebugUnitTest` **1177 例**全绿、`:app:lintDebug` 通过。
- **版本与发版**：服务端 **2.0.22**、Web **2.5.83**、Android **2.4.110（versionCode 321）**；产物 `release/linNasPro-server-2.0.22-windows-amd64.exe` 与 `release/linNasPro-2.4.110-release.apk`（各带 `.sha256`）及 `android-version.json`；改动已提交推送并附 `v2.0.22` 标签。
- **剩余大文件（后续可继续）**：Web `MediaView.vue` 2376、`StorageOverviewTab.vue` 2090、`OverviewView.vue` 1848、`SettingsPanel.vue` 1709、`ComboView.vue` 1469、`PlayerModal.vue` 1402、`ZipPreviewModal.vue` 797、`SpaceConversations.vue` 882；Android `PlayerController.kt` 1012、`ImageActivity.kt` 972、`ui/tabs/FileTabController.kt` 1054、`ui/tabs/TransferTabController.kt` 839、`ui/storage/StorageScreen.kt` 973、`ui/player/PlayerSheetsController.kt` 831；服务端 Go 文件（`space_store.go` 1273、`api.go` 1204 等）内聚度高，优先级最低。

## 服务端 2.0.21 / Web 2.5.82 / Android 2.4.109（2026-12-21）

- **滤镜预设改为服务端下发（闭环上一轮审计项）**：① **服务端 2.0.21**：`PublicProfile` 新增 `preset` 标记（`kind=="filter"` 且 `Origin!="user"` 的内置/管理端滤镜档为 true，用户烧录的 `filter-*` 不带），`quality_profile_kind_test.go` 补齐断言；② **Web 2.5.82**：`lib/qualityFilters.ts` 新增 `presetsFromProfiles`（只取带 `preset` 标记、可用且有滤镜的纯滤镜档，内置预设去掉 `preset-` 前缀，参数经 `filtersToParams` 归一化），quality store 新增 `filterPresets` getter，`FilterPanel` 优先渲染服务端预设并始终保留首位「原图」，服务端未下发时回退本地 12 预设；新增 3 例单测；③ **Android 2.4.109（versionCode 320）**：`PublicProfile` 解析/透传 `preset`，`QualityFilters.kt` 新增 `presetsFromProfiles` / `filterPresetsFor`（内置预设复用本地多语言名、自定义预设用服务端 label），`FilterSections`、`applyFilterPreset`、`filterApplyLabel` 改用动态预设列表，服务端无预设时回退本地 12 预设；新增 3 例单测。
- **Android 压缩包内容预览（对齐 Web）**：接入 `GET /api/zip/list`（`ClientFiles.archiveList` / `NasRepository.archiveList`），新增 `ArchivePreviewSheet`（只读列出当前目录，目录可进入 / 返回上一级，文件显示未压缩大小，标记不安全 / 加密 / 符号链接 / 不支持条目与截断提示）；文件动作单新增「查看压缩包内容」（只读角色可用，解压仍需写权限），原「解压到…」保留；新增中英字符串各 11 条与 `ArchiveListingTest` 2 例。
- **审计澄清**：Android `StorageActivity` 明确只提供整理规则 / 作业查看，执行 / 撤销整理仍走 Web 管理端（原设计，非遗漏）；`/api/vault/dupes*`、`/api/tools/*` 等管理端能力同理。剩余待真机 / CI 项同上一轮。
- **测试**：Go `go vet ./...` / `go test ./...` 全绿；Web ESLint 0 error（5 warning）、`vue-tsc -b` 通过、Vitest **127 文件 / 981 例**全绿、`npm run build:embed` 通过；Android `:app:testDebugUnitTest` **1177 例**全绿、`:app:lintDebug` 通过。

## 服务端 2.0.20 / Web 2.5.81 / Android 2.4.108（2026-12-21）

- **清晰度与滤镜彻底分离**：界面样式拆开后，服务端 `/api/quality/available` 仍把 `preset-vivid/warm/film/...` 等纯滤镜预设和用户烧录滤镜生成的 `filter-xxxx` 档位混在清晰度档位里下发，导致底栏清晰度菜单仍出现滤镜名。① **服务端 2.0.20**：`PublicProfile` 新增 `kind`（`clarity` / `filter`，由 `profileKind` 按「转码 + 无分辨率上限 + 带滤镜」归类），`PublicFor` 下发 `kind`；若 `defaultProfile` 指向滤镜档则回退 `original`；`CreateWithOrigin` 在用户档位达 64 上限时淘汰最旧的用户滤镜档，修复连续调滤镜滑块后烧录失败；新增 `quality_profile_kind_test.go` 3 例。② **Web 2.5.81**：`quality` store 新增 `clarityProfiles` / `currentClarityProfileId`，`QualityMenu` 只列清晰度档；当前播放档为纯滤镜档时底栏清晰度名回退到原画档，且纯滤镜档不写入/不读取本地记忆（`load`、`setProfile`、`resetForNewVideo`、弱网建议均只认清晰度档）；`FilterPanel` 新增「恢复原画」按钮（无滤镜时禁用），当前档带滤镜时媒体库滤镜按钮高亮；新增 3 例单测。③ **Android 2.4.108（versionCode 319）**：`PublicProfile.kind` 解析透传，新增 `isFilterOnlyProfile` / `qualityMenuProfiles` 过滤纯滤镜档；清晰度记忆忽略滤镜档、底栏清晰度胶囊在滤镜档下不高亮且显示原画档 label；滤镜面板新增「恢复原画」（`clearPlayerFilters`，保留进度播放态），新增中英字符串 `player_filter_clear`；源码护栏新增 `qualityMenuExcludesFilterOnlyProfiles`。
- **测试**：Go `go vet ./...` / `go test ./...` 全绿；Web ESLint 0 error（5 warning）、`vue-tsc -b` 通过、Vitest **127 文件 / 978 例**全绿、`npm run build:embed` 通过；Android `:app:testDebugUnitTest` 全量 与 `:app:lintDebug` 全绿。
- **审计发现（未在本次改动，列为后续）**：① Android 未接入 `/api/zip/list`（压缩包预览）与 `/api/organize/preview|run|undo|cancel|status`（自动整理执行/撤销，目前只能看规则与记录），如需手机端全功能对齐 Web 需排期；② Android 缺失 `/api/vault/dupes*`（保险箱去重）、`/api/space/downloads`、`/api/tools/*`（工具管理）、`/api/quality/profiles*`（档位管理端）等入口，部分可按「仅 Web 管理端」定位收敛；③ 11 个 `preset-*` 滤镜预设档位在分离后不再从清晰度菜单可达，而两端滤镜面板的 12 个预设是本地硬编码参数，服务端自定义滤镜预设目前不会出现在客户端——建议后续让滤镜预设由服务端下发或在管理端明确说明；④ 服务端日志中 `/api/overview` 轮询频率偏高，疑为多标签页并存，未发现 5xx/panic；⑤ Android 真机回归、Space/登录/搜索截图基线与 Baseline Profile 仍待真机/CI。

## 服务端 2.0.19 / Web 2.5.80 / Android 2.4.107（2026-12-21）

- **服务端 2.0.19**：① **保险箱「文件不存在」根因修复**：`vaultRekeyTree` 单文件改名失败不再中断后续文件（先重试再记首错继续）；`vaultRenameFile` 改为先改磁盘名再改 header（失败回滚），杜绝「新显示名 + 旧 token 文件名」残档；`vaultLookup` 未命中时按容器头显示名在目录内兜底匹配并自动改回标准名（`vaultFindByDisplay` 自愈），已核对的 28 个残档文件加密内容完好、并非损坏；新增 `vault_stale_token_test.go` 两例；② 新增 `docs/VAULT_AND_QUALITY_UI_2026-12-21.md` 记录根因、修复与验证。
- **Web 2.5.80**：① 保险箱视频接入清晰度/滤镜：记录保险箱原始直链，抽出 `exportVaultTempSource`、新增 `switchVaultQuality`，切非原画档位时导出临时源并追加 `profile/client/t`，选原画切回直链，直链失败兜底流带当前档位，切档失败退回原画；`QualityMenu`/`FilterPanel` 不再排除保险箱；② 清晰度与滤镜从「更多」菜单拆出，播放器底栏各设独立入口（激活态高亮）；`QualityMenu` 改为当前档位摘要 + 两列卡片网格，`FilterPanel` 改为标题 + 预览徽标 + 四列预设网格 + 未预览禁用；新样式全部收敛到 design token；护栏测试同步更新。
- **Android 2.4.107（versionCode 318）**：① 保险箱视频接入清晰度/滤镜：`prepareMediaEx` 仅对非原画档位预导出带 `profile` 的转码流（原画仍直链秒开），`prepareVaultTranscode`/`reloadTranscode` 统一带档位，`loadQualityProfiles`/`pickQualityProfile`/`applyPlayerFilter` 放行保险箱视频，转码流失败自动降回原画直链；② 底栏拆成独立清晰度胶囊与滤镜胶囊（激活高亮），更多面板新增「画面」分组以带当前值的宽卡片展示两者，竖屏详情操作行新增独立滤镜入口，清晰度面板重做（当前档摘要 + 单选指示点 + 选中主色描边/底色）；新增中英文资源；新增 `VisualEntryLayoutGuardTest` 5 例。
- **测试**：Go `go test ./...` 全绿；Web ESLint 0 error、`vue-tsc` 通过、Vitest **127 文件 / 975 例**全绿、`npm run build:embed` 通过；Android `:app:testDebugUnitTest`（1171 例）与 `:app:lintDebug` 全绿。
## 服务端 2.0.18 / Web 2.5.79 / Android 2.4.106（2026-12-21）

- **服务端 2.0.18**：① **转码缓存与并发调度**：`serveTranscodeCache` 缓存命中刷新 mtime（LRU 保护）并回 `X-Transcode-Cache: hit`；转码输出去掉“先开 `.part` 再抢单飞”，改为拿到执行权后 `O_CREATE|O_TRUNC` 截断复用并清掉崩溃残片；ffmpeg 加 `-force_key_frames 2s` 与 `-flush_packets 1`，起播/seek 更快；② **保险箱导出增强**：任务视图新增 `queuePosition / speedBps / etaSeconds`，待处理与运行任务排队位次、指数滑动平均速率与 ETA；新增 `GET /api/vault/temp/jobs` 查本人最近 50 条任务；`startVaultTempJob` 写 `vault.temp.export` 审计（reuse/job/rate-limited），`cancel` 写 `vault.temp.cancel` 审计；③ **安全收尾**：同一 owner 20 次/分钟导出限流（429 + `Retry-After` + 审计）；pending 10 分钟 / running 30 分钟超时自动标记失败并取消后台任务；`sweep()` 清理过期/0 字节/未登记孤儿残片；④ **与播放协调**：存在活跃播放转码流时保险箱导出每 512KiB 让出 25ms，避免抢占播放；新增 `vault_temp_safety_test.go` 5 例与转码单飞/参数/残片清理测试；新增真实并发压测 `stream_stress_test.go`（`LINNAS_STRESS=1`，结果见 `docs/PERF_STRESS_2026-12.md`）。
- **Web 2.5.79**：① 保险箱转码导出进度 toast 新增「取消」按钮（60 秒有效），取消后通知服务端停止任务并提示「已取消导出」，不再误报加载失败；进度文案带排队位次 / 速率 / ETA，失败自动重试一次（仅服务端 failed，取消与网络异常不重试）；② 抽离 `vaultExportText.ts`（字节/速率/ETA 格式化）并补单测；③ `PlayerModal.vue` 内联样式整体外移到 `playerModal.css`（SFC 约 1222 行），`<video>` 设 `preload="auto"`；相关转码与护栏测试更新。
- **Android 2.4.106（versionCode 317）**：① 播放缓冲优化：LoadControl 起播 0.7s、重缓冲 1.5s、最多预读 60s；HTTP 客户端 `retryOnConnectionFailure(true)`；MediaSourceFactory 设置 `DefaultLoadErrorHandlingPolicy(5)` 减少局域网抖动直接失败；② 保险箱导出增强：`VaultTempJob` 解析队列位次 / 速率 / ETA，进度气泡显示「正在导出临时源 xx%（排队第 n 位 / 速率 / 剩余 xx，轻触取消）」，不足 2 次自动重试一次（仅 failed 或轮询连续超时）；③ 从 `PlayerProgressTranscode.kt` 拆出 `PlayerVaultExport.kt`（导出生命周期与纯函数），新增 `VaultExportNoteTest` 4 例并补齐中英文资源（I18nGuard / lint 通过）。
- **测试**：Go `go vet ./...` / `go test ./...` 全绿（38.2s），真实并发压测 3 路转码 + 3 路导出 0 失败；Web `npm run lint` 0 error（5 既有 warning）、`vue-tsc` 通过、Vitest **127 文件 / 975 例**全绿、`npm run build:embed` 通过；Android `:app:testDebugUnitTest` **1166 例**全绿、`:app:lintDebug` 通过。
- **版本与发版**：服务端 **2.0.18**、Web **2.5.79**、Android **2.4.106（versionCode 317）**；产物 `release/linNasPro-server-2.0.18-windows-amd64.exe` 与 `release/linNasPro-2.4.106-release.apk`（各带 `.sha256`）及 `android-version.json`；改动已提交推送并附 `v2.0.18` 标签。
- **待真机 / CI**：Android 真机回归（缓冲/起播/seek 手感、导出气泡与取消、弱网重试）；Space / 登录 / 搜索截图基线与 Baseline Profile 仍待 Linux CI / 真机。

## 服务端 2.0.17 / Web 2.5.78 / Android 2.4.105（2026-12-21）

- **服务端 2.0.17**：① **保险箱视频导出异步化**：`POST /api/vault/temp?async=1` 立即返回任务快照（`id/state/percent/done/total`），后台解密落盘；新增 `GET /api/vault/temp/status?id=` 查询进度、`POST /api/vault/temp/cancel?id=` 取消（立刻停止拷贝并删除残片明文）；同一登录态同一文件重复请求复用进行中 / 已完成任务（已完成在异步请求中直接回 `done + url`）；后台导出经过 2 并发闸门（机械盘排队而非互相拖慢），终态任务保留 15 分钟清理；旧同步接口保持兼容；新增 `vault_temp_job.go` / `vault_temp_job_test.go`（完成与复用、去重、取消、越权隔离、进度百分比、6 任务并发压力峰值 ≤2、取消删残片）；② `purgeAll` 先取消所有后台任务，`writePlainFileCtx` 每块检查取消并清理半截文件。
- **Web 2.5.78**：① `vaultTranscodeUrl` 改为异步任务 + 轮询进度 + `AbortSignal` 取消（取消时尽力通知服务端取消任务并删残片）；② `PlayerModal` 保险箱转码回退显示实时进度 `正在导出临时源 xx%…`（`stores/toast.ts` 新增 `update` 原地更新与定时器管理），切集 / 关窗 / 卸载时中止并通知服务端取消，完成后继续复用 `pendingQualitySeek` 保进度续播；③ 新增 `vault.transcode.test.ts` 5 例（进度轮询、复用直返、失败降级、取消通知、异常不抛出）。
- **Android 2.4.105（versionCode 316）**：① **保险箱异步导出**：`ClientVault` 新增 `vaultTempStart / vaultTempStatus / vaultTempCancel` 与 `VaultTempJob` 解析；`startVaultTranscode` 轮询进度写入 `uiState.vaultExportPercent`，中央气泡实时显示 `正在导出临时源 xx%（轻触取消）`，切集 / 换片 / 退出 / 销毁与主动轻触均通知服务端取消并清理；② **局域网智能画质**：新增 `isLanServerUrl`（私有网段 / `localhost` / `.local` / IPv6 链路本地与 ULA），局域网默认原画，不再把记忆的转码档自动套到每个视频（记忆偏好保留给外网），首次提示可手动切换；手动选转码档时提示可能较慢可切回原画；③ **转码失败自动降档**：画质档位触发的转码流失败后自动切回原画重载并提示 `转码播放失败，已自动切回原画`（不改写已保存偏好）；④ 补齐中英文文案（原画标签、局域网提示、导出进度/取消、降档提示）与单测（`QualityMenuTest` 局域网识别与初始档位策略、`VaultTranscodeUrlParseTest` 异步快照解析、`VaultTranscodeFallbackTest` 源码护栏）。
- **测试**：Go `go vet ./...` / `go test ./...` 全绿（34.9s）；Web `npm run lint` 0 error（5 warning）、Vitest **126 文件 / 970 例**全绿、`vue-tsc` 与 `npm run build:embed` 通过；Android `:app:testDebugUnitTest` **1162 例**全绿、`:app:lintDebug` 通过。
- **版本与发版**：服务端 **2.0.17**、Web **2.5.78**、Android **2.4.105（versionCode 316）**；产物 `release/linNasPro-server-2.0.17-windows-amd64.exe` 与 `release/linNasPro-2.4.105-release.apk`（各带 `.sha256`）及 `android-version.json`；改动已提交推送并附 `v2.0.17` 标签。
- **待真机 / CI**：真机回归（Android 2.4.105 + Web 视频播放、预测性返回与键盘阈值）；Space / 登录 / 搜索截图基线（需 Linux CI 录制）；Baseline Profile 与冷启动数据（需真机）。

## 服务端 2.0.16 / Web 2.5.77 / Android 2.4.104（2026-12-21）

- **服务端 2.0.16**：① P2-6 空间批量接口（删除 / 转发 / 打包）循环内逐条 QueryRow 改为 `messagesMetaBySeqs` / `messageAttachmentsBySeqs` 一次 IN 查询，单次 seqs 上限 500 条（`space_batch_guard_test.go`）；② P2-7 `/api/backup/exists` 改走统一写路径守卫 `resolveWritable`，回收站 / 排除目录 / 保险箱路径不再被当作探针；③ **修复普通视频全部播放失败**：`/api/stream` 普通路径分支的 `:=` 遮蔽外层 `abs`，ffmpeg 收到空输入立即退出、HTTP 却回 200 空流（2.0.15 引入）；抽出 `streamSource` 并补 `stream_source_test.go` 回归；④ **修复硬件编码器探测**：探测源 128x72/1fps + rgb24 会被 AMD AMF 以 Init error 5 拒绝，导致恒失败回退 libx264 软件编码（局域网也慢/卡顿根因）；探测源改为 720p/25fps 并补 `-pix_fmt yuv420p`（本机实测选中 `h264_amf`，1080p→1440p 2K 增强约 75fps），补 `encoderProbeArgs` 单测；⑤ 保险箱导出/顺序读改 512KiB 缓冲 + 单块解密缓存，避免 32KiB 读把 64KiB 加密块解两遍。
- **Android 2.4.104（versionCode 315）**：① P2-1 新增 `ErrorText.reason` 友好文案层并批量收口 40+ 个文件，用户可见处不再拼接原始异常 message，新增源码护栏 `ErrorTextGuardTest`；② P2-2「我的」页置灰入口收口：新设备提醒接入告警中心、帮助改为新增的静态帮助页 `HelpActivity`（含使用引导入口）、移除未实现的后台任务入口；③ P2-3 触控目标基线清零：MediaHeader / VaultPanels / VaultScreen 剩余 6 处可点尺寸提到 48dp；④ P2-4 登录页补 `imePadding` 与 `adjustResize`，新增 `P2FlowsTest` 7 例（登录输入、友好错误文案、HTTP 明文警示、帮助页、内部导航）；⑤ P2-8 新增 `InternalNav` 进程内通道，`open_vpath` 不再信任外部 Intent（仅 Android 14+ 且来源包名为本应用时兼容），并拒绝 `..`；设置页在非 TLS 连接时显示 HTTP 明文风险提示；⑥ 保险箱视频恢复直链优先（`/api/vault/raw` 按块解密 + Range 秒开），仅直链解码失败才导出临时源转码并 toast 提示等待；`/api/vault/temp` 改用 30 分钟读写超时的派生客户端，修复 5GB 级文件导出约 5 分钟被 60s 超时打断而报「播放失败」。
- **Web 2.5.77**：① P3 补齐列表 / 卡片图片 `loading="lazy"` 与 `decoding="async"`；② `SpaceView.vue` 视图纯逻辑（avTone / platformKind / senderLabel / metaWho）抽到 `spaceModel.ts` 并补单测（1758→1737 行）；③ `lib/charts.ts` 对颜色与自定义标签做 XML 转义，补注入回归测试；④ 保险箱视频改为直链优先播放，`PlayerModal` 收到 video error 时才调用 `/api/vault/temp` 导出临时源转码并保持进度续播，不再为每个视频预等待整文件导出。
- **测试**：Go `go vet ./...` / `go test ./...` 全绿（36.4s）；Web `npm run lint` 0 error（5 warning）、Vitest 125 文件 / 965 例全绿、`vue-tsc` 与 `npm run build:embed` 通过；Android `:app:testDebugUnitTest` 1155 例全绿、`:app:lintDebug` 通过。
- **版本与发版**：服务端 **2.0.16**、Web **2.5.77**、Android **2.4.104（versionCode 315）**；产物 `release/linNasPro-server-2.0.16-windows-amd64.exe` 与 `release/linNasPro-2.4.104-release.apk`（各带 `.sha256`）及 `android-version.json`；改动已提交推送并附 `v2.0.16` 标签。
- **待真机 / CI**：Space、登录、搜索三页截图基线（需 Linux CI 录制）；Baseline Profile 与冷启动数据（需真机）；预测性返回与键盘阈值手感。
## 服务端 2.0.15 / Web 2.5.76 / Android 2.4.103（2026-12-21）

- **服务端 2.0.15**：① **P1 写路径回收站守卫**：新增 `resolveWritable`（Resolve → 越界 → excluded → inTrash 四道守卫），统一用于 mkdir / rename / move·copy 源与目标 / 空间附件保存 / 收件箱归档 / 保险箱导入导出，补 `writable_guard_test.go`（含源码护栏）；② **保险箱视频转码桥修复**：`/api/stream`、`/api/info` 识别 `/api/temp?sid=` 临时导出地址并强制走转码流水线（`info` 返回 mp4/video 与时长），同一文件重复导出复用 sid，同 owner 满额淘汰最旧临时件，补 `vault_temp_stream_test.go`；③ **归档合集服务端同步**：新增 `space_archives` 表与 `GET/POST /api/space/archives`、`POST /api/space/archives/delete`，按账号隔离、按 id 幂等 upsert，限制条目数与总量，补 `space_archives_test.go`。
- **Web 2.5.76**：① 收藏面板接入关键词筛选（与归档共用侧栏搜索框，按正文 / 引用 / 附件名过滤，带「没有匹配的收藏」空态）；② 归档改服务端同步（localStorage 作为离线缓存：待删队列重放、本地独有条目补传、其他端归档回填）；③ 归档导出 JSON 带 `conv` 归属会话，新增「导入归档 JSON」（兼容 Android 导出格式，id 冲突自动换新）；新增 `useSpaceArchives.test.ts` 4 例。
- **Android 2.4.103（versionCode 314）**：① 会话 Tab 新增筛选输入（标题 / 成员 / 最近消息，大小写不敏感）与「我的设备 / 单聊 / 群聊」分组（组内按最近更新倒序）；② 图片附件操作条三图标拆成真正的下载 / 保存到存储库 / 复制链接（复制带签名绝对地址），附件面板同步补「复制链接」；③ 合并记录 / 引用树 / 合并转发对齐 Web：新增「合并记录」查看器（线性记录 + 引用树两 Tab，点击定位原消息）、引用树改为完整引用森林并高亮当前消息及祖先链、合并转发真正转发到目标会话；④ 移除没有真实落地的「转入保险箱」占位按钮（旧实现清空草稿却未保存）；⑤ 归档服务端同步（本地缓存 + 离线待删队列 + 补传）与归档 Tab「导入」JSON（兼容 Web 导出）；⑥ 进入会话不再自动弹键盘；预测性返回覆盖首页 Tab（收藏 / 归档 → 会话 Tab 跟手预览）并给 Tab 切换加横滑转场；⑦ 保险箱视频播放改异步导出临时源并走转码会话（修复主线程网络异常吞掉转码桥导致 HEVC / MKV / AVI 等「播放失败请重试」），失败回退提示走字符串资源。
- **测试**：Go `go vet ./...` / `go test ./...` 全绿；Web Vitest **125 文件 / 960 例**全绿、`npm run lint` 0 error、`vue-tsc` 与 `npm run build:embed` 通过；Android `:app:testDebugUnitTest` **1144 例**全绿、`:app:lintDebug` 0 error。
- **版本与发版**：服务端 **2.0.15**、Web **2.5.76**、Android **2.4.103（versionCode 314）**；产物 `release/linNasPro-server-2.0.15-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.103-release.apk` 与 `.sha256`、`android-version.json`；改动已提交并推送，附 `v2.0.15` 标签（P1-2 可追溯）。

## 服务端 2.0.14 / Web 2.5.75 / Android 2.4.102（2026-12-21）

- **Web 2.5.75**：① 右侧「空间与落盘信息 → 本会话近期文件」文件名超长被截断时，鼠标悬停可看到完整文件名（补 `title`），并修正图标 / 文件名 / 大小的弹性布局，长文件名不再挤压大小列；② 图片与附件消息的「保存到存储库」按钮从消息外部工具条移入附件操作行——图片位于「复制」右侧，其他附件位于「下载」右侧，与设计稿一致。
- **Android 2.4.102（versionCode 313）**：① 会话首页去掉右上角样式（主题）切换按钮；② 聊天页右侧消息行改为整行占满，发出的消息头像贴屏幕右边缘，不再在右侧留空缺；③ 输入区移除与「上传」重叠的图片按钮，仅保留上传（系统文档选择器可选图片、文件等任意附件）；④ 返回手势逐层回退并接入预测性返回：聊天页先退多选 / 搜索 / 引用，再退回会话首页；收藏 / 归档 Tab 先回会话 Tab；仅首页会话 Tab 才交给系统退出。跟手位移、松手取消回弹，并增加首页 ↔ 聊天页横滑转场；⑤ 收藏 / 归档对齐 Web：收藏页不再跳过「我的设备」空会话 id，切到收藏 Tab 实时向服务端刷新，加载失败展示原因与重试入口；收藏与归档卡片补发言人 / 时间元信息；归档支持单条导出 Markdown、全部导出 JSON、删除后可撤销；⑥ 聊天「更多」新增「会话文件」入口（对齐 Web 顶栏文件），收藏归档入口统一跳转首页收藏 Tab；会话菜单补齐重命名 / 退出 / 删除；⑦ 修复聊天「更多」里「折叠系统消息」开关此前无效的问题。
- **测试**：Web Vitest **124 文件 / 956 例**全绿、`npm run lint` 0 error、`vue-tsc` 与 `npm run build:embed` 通过；Android `:app:testDebugUnitTest` 全绿、`:app:lintDebug` 通过；Go `go test ./...` / `go vet ./...` 全绿。
- **版本与发版**：服务端 **2.0.14**、Web **2.5.75**、Android **2.4.102（versionCode 313）**；`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.14-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.102-release.apk` 与 `.sha256`、`android-version.json`。服务端行为无改动，仅版本号与内嵌 UI 更新。
## Android 2.4.101（2026-12-20）

- 对话空间按新 Android 原型重做：打开先进入「会话 / 收藏 / 归档」三 Tab 首页，点击会话卡片进入独立聊天页，返回后会话列表状态保持。
- 聊天页补齐搜索筛选（全部 / 文本 / 图片 / 链接 / 收藏）、命中计数与上下跳转、置顶条、多选工具条、日期分隔与消息生命周期状态；输入区支持敏感凭据提示、转入保险箱、落盘路径 pill、回复预览、`@` 候选联想与阅后即焚。
- 收藏走服务端 `starred=1` 全历史查询；归档按会话本机持久化并支持导出 / 重命名 / 删除；会话更多、聊天更多、落盘信息、成员、归档查看器、引用树与合并转发面板按原型重做，成员弹窗接入真实在线设备状态。
- 合并转发 / 保险箱 / 引用树高级入口本期为 UI + 提示，服务端语义未改。
- 测试：`:app:testDebugUnitTest` **1140 例**全绿（新增 `SpacePrototypeLogicTest` 7 例与颜色 / i18n / 拆分守卫）；`:app:lintDebug` 恢复通过（补齐 `QualityFilters.kt` 缺失的 Media3 `@file:OptIn`，消除 10 处 `UnsafeOptInUsageError` 假错误）；`:app:assembleRelease` 通过并产出正式 APK。

## 服务端 2.0.13 / Web 2.5.74 / Android 2.4.100（2026-12-20）

- **服务端 2.0.13**：对话空间补齐四个闭环接口——① `space_drop_files` 表建立 `attachment_id → 落盘副本路径` 精确映射（同名副本用 -2/-3 区分，避免按文件名误删），`POST /api/space/drop-files/delete|restore` 支持移入回收目录与撤销恢复；② `GET /api/space/messages?starred=1` 一次返回当前会话全部历史收藏，不受前端分页限制；③ `/api/space/peers` 已带其他账号设备的实时在线状态，供成员弹窗复用；④ 落盘映射写入纳入既有镜像流程。新增 `space_starred_drop_test.go` 覆盖删除/恢复、同名不误删与全量收藏查询。
- **Web 2.5.74**：① **真删除落盘文件**：图片卡片删除改调服务端精确映射接口，toast 撤销走 restore，不再只是本地隐藏；② **收藏全量范围**：新增 `useSpaceStarred.ts`，侧栏收藏面板与导出改走 `starred=1`，覆盖历史消息；③ **成员在线状态**：`SpaceMembersModal` 接收全部 peers 账号，按会话成员键解析真实在线设备（不再只识别本账号）；④ **@提及闭环**：新增 `useSpaceMentions.ts`（输入 `@` 联想会话成员/账号，↑↓/Enter/Tab 选择回填）与 `mentionsMe` 通知语义，消息行显示「提及了我」；⑤ **删除后侧栏即时刷新**：单条删除 / 撤回 / 批量删除后刷新会话预览、时间与计数；⑥ **系统监控缓存**：总览与存储概览共用 `systemMonitorCache.ts`，重新进入页面恢复历史曲线，不再从空数组重新采样，轮询 / 手动刷新才追加新点；⑦ **视觉细节**：侧栏选中行加主色细条、摘要行高优化，新增提及联想面板样式。主视图 `SpaceView.vue` 1766 行（≤1800 守卫），复制能力拆出 `useSpaceClipboard.ts`。
- **测试**：Web Vitest **124 文件 / 956 例**全绿、`vue-tsc` 与 `npm run build` 通过；对话空间 e2e **24 项**全绿（新增 @联想、提及通知、其他账号在线、删除后侧栏刷新、落盘文件删除接口）；`go test ./...` / `go vet ./...` 全绿。全量 e2e **294 项通过 / 2 项失败**，失败为并行会话的媒体控制条换行断言（`media-view-fixes`、`qa-independent-fixes`），非本次改动范围。
- **版本与发版**：服务端 **2.0.13**、Web **2.5.74**、Android **2.4.100（versionCode 311）**；`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.13-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.100-release.apk` 与 `.sha256`、`android-version.json`。Android 本轮无代码改动，仅版本号随三端惯例递增。

## 服务端 2.0.12 / Web 2.5.73 / Android 2.4.99（2026-12-20）

- **修复：保险箱视频在 Web / Android 上播放失败**。`/api/vault/raw` 只发解密后的原始字节，浏览器与 ExoPlayer 解不了的容器（HEVC、AVI、WMV、RMVB、盘点多帧 MKV）必然播不出；普通文件有 `/api/stream` 自动转码兜底，保险箱这条路却绕过了它。
  - **服务端**：新增 `POST /api/vault/temp?vt=&path=`（`vault_temp.go`）——校验保险箱已解锁与路径不越界，把解密后的文件落到数据目录的临时区并返回一次性只读地址 `url`（`/api/temp?sid=`）。`/api/stream?force=1` 收到临时地址后按普通文件走转码 / 直出链路，临时件随会话过期回收。
  - **Web**：`vaultTranscodeUrl()`（`web/src/api/modules/vault.ts`）先导出临时地址再拼 `/api/stream?force=1`；保险箱连播（`VaultView.vue` 的 `playVaultVideos`）改走它，导出失败退回原 `vault/raw` 直链，连点只认最后一次（`vaultPlaySeq`）。
  - **Android**：`ClientVault.vaultTempUrl/vaultTranscodeUrl` 同步导出逻辑；`PlayerProgressTranscode.prepareMediaEx` 在普通播放路径前识别 `vault:` 虚拟路径，导出成功即以转码会话方式播放（保留会话、跳过本地缓存），`tryPlaybackFallback` 的保险箱分支同样先导出再兜底。
- **测试**：Go `go test ./...` 全绿（含新增 `vault_temp_test.go`）、`go vet` 干净；Web Vitest **122 文件 / 948 例**全绿、`npm run build` 通过；Android `:app:testDebugUnitTest` **1133 例**全绿（新增 `VaultTranscodeFallbackTest`、Robolectric 版 `VaultTranscodeUrlParseTest`）。
- **版本与发版**：服务端 **2.0.12**、Web **2.5.73**、Android **2.4.99（versionCode 310）**；`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.12-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.99-release.apk` 与 `android-version.json`。

## 外置工具框架 P0（2026-12-20，服务端 / Web 预览，版本号未递增）
- **外置工具（E01–E04）**：服务端下发「可用工具」列表并受理激活——A 类（抓屏后处理）给操作指引，并如实标注本机是否可用；B 类（交给外部播放器/超分）签发 60 秒内有效的只读链接，不把登录 token 交给外部程序；C 类（转码）回到现有转码档位并返回可直接播放的流地址。六条预设（小黄鸭 Lossless Scaling、Magpie 超分、手机流畅播放、mpv / PotPlayer / VLC 打开）可在设置里一键加入，再用 / 停用；内置条目锁定类型与激活方式，防止被改成任意命令。
- **设置 → 外置工具（管理员）**：预设库、动态表单（按字段类型出控件）、能力标签徽章、内置锁定提示；播放器「更多 → 外置工具」列出当前端适用的工具，不适用项展示服务端给出的原因。
- **修复**：备份脚本此前不会备份新建的外置工具定义（`tools.json`）与画质档位（`profiles.json`），现已纳入。
- **测试**：`go test ./...` / `go vet ./...` 通过；Web Vitest 121 文件 / 945 例全绿，`vue-tsc` 通过。Android 本轮无改动。

## 服务端 2.0.11 / Web 2.5.72 / Android 2.4.98（2026-12-20）

- **服务端 2.0.11**：对话空间会话内搜索扩展——`searchConv` 关键词除正文与附件名外，新增命中引用快照 `reply_text`、附件落盘路径 `path` 与 OCR 文本 `ocr_text`，与 Web 端「正文 / 路径 / 文件名 / 链接 / 引用」搜索口径一致；新增 `space_search_test.go`（`TestSpaceConvSearchCoversReplyAndPath`）回归。
- **Web 2.5.72**：对话空间新设计稿功能补齐与体验修复——① 多会话隔离：归档合集（localStorage 按会话）、从落盘列表移除的附件记录、按会话落盘目录覆盖均按会话存储，切换会话联动刷新消息/收藏/归档/文件/落盘目录/成员设备，并清理搜索、多选、失败队列与生命周期状态；SSE 新消息同步刷新会话预览/时间/未读。② 收藏与归档完整管理：侧栏底部新增 `SpaceStarArchivePanel`（收藏 / 归档迷你面板，可折叠、取消收藏、导出收藏 / 全部归档 / 单个归档、重命名归档、删除归档带 toast 撤销、点击归档打开记录查看器），多选「归档」改为写入当前会话归档合集。③ 附件联动：发送 / 粘贴 / 拖拽上传落盘后消息与右侧抽屉文件 / 容量实时刷新，图片与非图片附件均可「保存」到存储库；图片卡片新增删除落盘记录（按会话持久化，可撤销）；会话文件弹层过滤已移除项。④ 搜索全覆盖：新增 全部 / 文本 / 图片·文件 / 链接 / 收藏 筛选条，服务端 + 本地合并结果支持关键词高亮、命中计数与上下跳转、无结果空态，侧栏归档同步按关键词过滤；消息行正文 / 引用支持关键词高亮与 @提及胶囊。⑤ 消息生命周期：发送中占位气泡 → 已落盘 → 已同步设备状态标签，失败保留重试 / 丢弃；输入法组合期 `isComposing` 防误发。⑥ 成员按钮改为 `SpaceMembersModal`（会话成员 + 在线互通设备 + 落盘目录），在线设备通过 SSE 事件 + 15s 定时 + 回退轮询实时刷新。⑦ 修复：进入会话长列表定位最新消息（多帧贴底兜底，e2e 覆盖 60 条）；会话侧栏「更多」按钮仅鼠标悬停 / 键盘焦点 / 展开时出现，「清空当前消息」改危险红色；消息区去掉居中限宽并收窄左右留白，气泡贴近侧栏与抽屉。新增 `spaceLocalState.ts`（纯函数 + 本地持久化 + 重置入口）、`useSpaceArchives.ts`、`useSpaceDelivery.ts`、`SpaceMembersModal.vue`、`SpaceStarArchivePanel.vue` 与 `spaceLocalState.test.ts`，`SpaceView.vue` 1795 行（≤1800 守卫）；e2e `space-redesign.spec.ts` 扩到 17 项。
- **Android 2.4.98（versionCode 309）**：进入 / 切换会话定位最新消息更稳——列表滚动 effect 增加「最后一行 key」触发条件，并在首帧布局后延迟补滚两次，避免新消息到达时因条数相同未触发而停在旧位置。
- **版本与发版**：服务端 **2.0.11**、Web **2.5.72**、Android **2.4.98（versionCode 309）**；`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.11-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.98-release.apk` 与 `android-version.json`。
- **测试**：Web Vitest **119 文件 / 885 例**全绿、`npm run build` 通过、e2e **289 项**全绿（含 `space-redesign.spec.ts` 17 项）；`go test ./...` / `go vet ./...` 通过；Android `:app:testDebugUnitTest` 全绿。

## 服务端 2.0.10 / Web 2.5.71 / Android 2.4.97（2026-12-20）

- **服务端 2.0.10**：对话空间设备与落盘增强——`GET /api/space/peers` 的每台设备新增 `online` 字段（按设备注册表最近访问窗口 `deviceOnlineWindow` 判定，自补当前设备为在线），新增 `deviceRegistry.onlineFor`；附件落盘目录新增只读浏览与新建接口 `GET /api/space/drop-dir/list?path=`（只列直接子目录、跳过 `.` 开头、返回 `path/parent/root/base/dirs/current`）与 `POST /api/space/drop-dir/mkdir`（校验越界路径并立即建目录），供双端目录选择器替代手输相对路径；新增 `TestSpaceDropDirListAndMkdir` 与 `TestSpacePeersDeviceOnline` 回归。
- **Web 2.5.71**：对话空间设计稿对齐二轮与流式响应式——会话侧栏重写：新建按钮主色带图标、头部与聊天头共用 `--sp-hd-h` 保证下边框对齐、分组标题带会话计数、行内头像在线绿点/时间标签/置顶图钉/未读角标、完整「更多」菜单（置顶、标未读、重命名、导出 Markdown、清空当前消息带二次确认、退出、删除），点外部或按 Esc 即关；聊天头补在线台数 pill、操作按钮改图标+文字（≤1600 收起文字留图标带 title）、发送按钮收紧为 32px 紧凑小按钮并带图标；多选 checkbox 改为让位布局不再被裁切、多选工具条 `fit-content` 居中不再铺满工具区；消息间距加大到 30px 防 hover 操作条遮挡；修正消息左右分栏（`isMine` 补无 deviceId 旧消息按设备名兜底）与进入会话定位最新消息（loading 结束后滚底）；抽屉开合状态用 localStorage 记忆、窄屏（≤1200）改浮层+遮罩不挤压聊天区；在线设备按 peers 优先去重并显示绿点/当前设备；附件落盘目录改目录选择器（浏览/进入/新建子目录/恢复默认）替代手输；多视口流式布局：侧栏/抽屉/搜索框 `clamp()`、消息阅读列 `--sp-read-w: clamp(680px, 68vw, 1180px)`、短列表贴底、1600/1200/900/720 断点（`styleTokenGuard` 白名单新增 1600 档并说明）；新增 `convTimeLabel/convTimeOf`、`isMine` 名称兜底等单测与 e2e 侧栏/聊天头/左右分栏/目录选择器断言（`space-redesign.spec.ts` 13 项）。
- **Android 2.4.97（versionCode 308）**：对话空间对齐 Web——对方气泡尖角由右侧改到左下（`bubbleBackground` 按本机右下/对端左下）；进入或切换会话强制定位最新消息，同会话仅在底部附近才自动滚底；发送按钮改为图标+文字并收紧（新增 `ic_send.xml`）；附件落盘目录由手输改为 `DirBrowserSheet` 目录选择器（逐层浏览、上一级、根目录、默认目录快捷项、可选新建子目录），`ClientSpace` 新增 `spaceDropDirList/mkdirSpaceDropDir`，`DirBrowserSheet` 增加可选新建子目录能力（`onCreateFolder/newFolderLabel/newFolderHint`）；补齐中英字符串资源。
- **版本与发版**：服务端 **2.0.10**、Web **2.5.71**、Android **2.4.97（versionCode 308）**；`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.10-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.97-release.apk` 与 `android-version.json`。
- **测试**：Web Vitest **118 文件 / 880 例**全绿、`npm run build` 通过、e2e `space-redesign.spec.ts` 13 项全绿；`go test ./...` / `go vet ./...` 通过；Android `:app:testDebugUnitTest` 全绿。

## 服务端 2.0.9 / Web 2.5.70 / Android 2.4.96（2026-12-19）

- **服务端 2.0.9**：对话空间附件落盘目录改为后端真实可配置——`space.db` schema V2 新增 `space_drop_dirs`（每账号一个相对目录）与 `space_attachments.ocr_text` 列；新 API `GET/POST /api/space/drop-dir`。落盘目录相对 `DataDir/space/drop/<owner>`，不在任何存储库下，因此 Windows 资源管理器可见但不进 Nas 文件浏览 / 媒体索引 / 搜索；发送的真实附件复制一份到该目录（原文件名，重名追加 `-2`），复制失败只记日志不丢消息。新增可选 OCR：系统装了 tesseract 时异步识别图片写入 `ocr_text`，搜索 SQL 同步命中，未装静默降级、不引入新依赖；OCR 并发用信号量限制为 2，避免批量图片打满 CPU。新增 `space_drop_test.go` 3 项、`space_ocr_test.go` 2 项；修复极老库升级无 `space_attachments` 表时补列报错。
- **Web 2.5.70**：对话空间视觉精致化与细节对齐——会话侧栏顶部与主对话顶部对齐、补会话计数与「筛选会话」输入（标题/成员/最近消息摘要匹配）；消息按天插入日期 pill；多选按钮改为顶部常驻、多选工具条改文档流内元素不再遮住选中框；输入区改整体圆角卡；附件落盘路径显示为可点击 pill，点开编辑落盘目录并调用新 API；进入对话空间默认定位最新会话（按 updated/last.created）；消息左右分栏增加 `clientId` 设备前缀兜底，修复双方都跑左边。`spaceModel.ts` 新增 `filterConversations` / `pickDefaultConvId` / `dayDividers`，`space.ts` 新增 `clientIdForDevice` / `clientIdIsMine` / `isMine` 及落盘目录 API，补纯函数单测与 e2e「会话筛选 / 日期分隔 / 落盘编辑」1 项。
- **Android 2.4.96（versionCode 307）**：对话空间视觉对齐 Web 新设计语言——顶栏补会话头像、输入区加相册多选图片入口（`PickMultipleVisualMedia`）；图片附件改为站内看图 `ImageActivity`（不再跳系统浏览器），图片卡片锁定高度不再撑破气泡；进入对话空间默认定位最新会话；账号落盘目录可通过设置入口编辑（`ClientSpace.kt` 新增 drop-dir API）。站内看图 URL 不拼令牌、走 Coil 的 X-Token 拦截器，符合 B7 安全约定。新增 `SpaceConvLogicTest` 2 项，补齐中英字符串资源。
- **版本与发版**：服务端 **2.0.9**、Web **2.5.70**、Android **2.4.96（versionCode 307）**；`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.9-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.96-release.apk` 与 `android-version.json`。
- **测试**：Web Vitest **118 文件 / 873 例**全绿、`npm run build` 通过、`e2e` 281 项全绿（含 `space-redesign.spec.ts` 会话筛选 / 日期分隔 / 落盘编辑）；`go test ./...` / `go vet ./...` 通过；Android `:app:testDebugUnitTest` 1126 例全绿。

## 服务端 2.0.8 / Web 2.5.69 / Android 2.4.95（2026-12-19）

- **服务端 2.0.8**：对话空间交互态持久化——`space.db` schema V2 扩展：`space_messages` 新增 `starred/pinned/recalled/deleted/reactions/deleted_at` 列（旧库补列迁移），新增 `space_conv_flags` 表按账号+设备+会话保存会话置顶与强制未读。新 API（`space_interactions.go` / `routes.go`）：`POST /api/space/messages/star|pin|reaction|recall|soft-delete|restore`、`POST /api/space/conversations/flags`、`GET /api/space/message`（seq 定点刷新）。语义：表情回应按设备去重且 `add=true` 幂等、每会话仅一条置顶、撤回限本人 2 分钟内、软删除/撤回 5 分钟内可撤销、软删除消息不进入普通列表与搜索、撤回正文替换为「该消息已撤回」。新增 `space_interactions_test.go` 7 项回归。
- **Web 2.5.69**：对话空间接入服务端真实交互态——`space.ts` 新增 8 个 API 与 `reactions/starred/pinned/recalled` 字段；`useSpaceReactions.ts` 提供 `*FromMessage` 派生函数（表情 count 按设备、`mine` 按本机设备），保留内存 hooks 供离线回退；`SpaceView.vue` 的收藏/置顶/表情/撤回/软删除改为真实 API，删除走 toast 撤销，SSE `message` 事件在 seq 已存在时定点刷新；多选工具条新增「归档」按钮（导出合集 MD）；消息行补「已落盘/已收藏」标识与图片类型角标；会话列表新增置顶会话/标为未读。新增 `useSpaceReactions.test.ts` 派生测试与 `space-redesign.spec.ts` 归档按钮 e2e。
- **Android 2.4.95（versionCode 306）**：对话空间功能对齐——`Models.kt` / `ClientSpace.kt` 解析交互字段并新增 7 个 API；消息行渲染 reactions pill、置顶/收藏/撤回标签；`SpaceSelectSearch.kt` 消息操作面板加表情回应、收藏、置顶、撤回，软删除带撤销入口；`SpaceConversationFlows.kt` 加会话置顶/标未读（self 会话也开放会话设置）。新增 `SpaceInteractionsTest.kt`（Robolectric），补齐中英字符串资源。
- **版本与发版**：服务端 **2.0.8**、Web **2.5.69**、Android **2.4.95（versionCode 306）**；`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.8-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.95-release.apk` 与 `android-version.json`。
- **测试**：Web Vitest **118 文件 / 865 例**全绿、`npm run build` 通过、`e2e` 280 项全绿（含 `space-redesign.spec.ts` 9 项）；`go test ./...` / `go vet ./...` 通过；Android `:app:testDebugUnitTest` 1127 例全绿。

## 服务端 2.0.7 / Web 2.5.68 / Android 2.4.94（2026-12-19）

- **Web 2.5.68**：对话空间按新设计稿完成一期改造（视觉 + 纯前端功能，不动后端，配色映射到项目十主题 token）——三栏骨架（会话列表 / 聊天主区 / 右侧「空间与落盘信息」抽屉），消息行 `SpaceMessageRow.vue` 按设计重做（左右气泡、设备标签、引用块、链接卡、附件/图片/音视频、表情回应 pill、悬浮操作条、多选 checkbox、thread badge），新增置顶条 `SpacePinnedBanner.vue`、多选工具条 `SpaceMultiToolbar.vue`、详情抽屉 `SpaceContextDrawer.vue`、合并记录/引用树查看器 `SpaceForwardViewer.vue`；纯前端功能含表情回应、收藏、只看收藏、置顶、引用树/合并记录、slash 命令、拖拽/粘贴上传、导出 MD、回到底部。新增 `useSpaceReactions.ts` / `spaceTree.ts`（含环形引用兜底）及单测，`SpaceView.vue` 的 743 行 scoped CSS 抽到 `spaceView.css`（1219 行，低于 1800 守卫）；新增图标 `pin`；新增 `e2e/space-redesign.spec.ts` 8 项。
- **服务端 2.0.7 / Android 2.4.94（versionCode 305）**：随 Web 内嵌 UI 更新递增版本并重新打包；无服务端与 Android 行为改动。
- **版本与发版**：服务端 **2.0.7**、Web **2.5.68**、Android **2.4.94（versionCode 305）**；`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.7-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`、`release/linNasPro-2.4.94-release.apk` 与 `android-version.json`。
- **测试**：Web Vitest **118 文件 / 862 例**全绿、`npm run build` 通过、`e2e` 279 项全绿（含 `space-redesign.spec.ts` 8 项）；`go test ./...` / `go vet ./...` 通过；Android `:app:testDebugUnitTest` 1121 例全绿。

## 服务端 2.0.6 / Web 2.5.67 / Android 2.4.93（2026-12-19）

- **服务端 2.0.6**：播放历史修复——`/api/playback/recent` 改为「先过滤隐藏媒体再按 limit 截断」，隐藏条目不再占用配额导致 Web「继续观看」只剩 1 条（`playback.go`，`hidden_test.go` 增 `TestHiddenDoesNotConsumePlaybackLimit`）。上传幂等——新增 `completedUpload` 完成记录，`complete` 响应丢失后同一 `uploadId` 重试 init/complete 幂等返回原结果，不再重新上传或产生 `(1)` 副本（`upload.go` / `upload_test.go`）。
- **Web 2.5.67**：总览页改版——新增系统监控卡（CPU / 内存折线趋势、实时网络速率、运行指标条，5 秒轮询 `overviewFresh()` 绕过缓存）、继续观看对齐 Android 口径（取 20 条、只留视频、按更新时间取 3，回前台刷新）、KPI 数值语义色、运行中呼吸小点、卡片悬停统一、最近活动卡内滚动、左右两列 `subgrid` 逐排对齐、媒体与内容统计补第六张「全部文件」卡；纯逻辑抽到 `overviewResume.ts` / `overviewMonitor.ts` 并补单测。传输——上传引擎动态并发（`uploader.ts` 支持运行时调并发、设置保存即推送），e2e mock 补齐系统字段。修复守卫测试与并行探针的 ENOENT 竞态。
- **Android 2.4.93（versionCode 304）**：传输——上传/下载并发改为每轮读取服务端设置、调高立即生效、调低不再开新任务（去掉固定 Semaphore / worker），失败重试复用 `uploadId` 续传 `.part`，服务端配合完成记录避免重传；上传行新增常驻「删除」按钮（取消在途、清理服务端未完成分片、移除本地记录）；设置页缓存上传/下载并发。`P1RegressionTest` 守卫改为校验动态并发语义。
- **版本与发版**：服务端 **2.0.6**、Web **2.5.67**、Android **2.4.93（versionCode 304）**；`npm run build:embed` → `release.ps1 -ServerOnly` 产出 `release/linNasPro-server-2.0.6-windows-amd64.exe`（PE GUI Subsystem=2）与 `.sha256`；`release.ps1 -AndroidOnly` 产出 `release/linNasPro-2.4.93-release.apk` 与 `android-version.json`。
- **测试**：`go test ./...` / `go vet ./...` 通过；Web Vitest **116 文件 / 852 例**全绿、`npm run build`、`e2e/overview.spec.ts` 5 项通过；Android `:app:testDebugUnitTest` **1121 例全绿**。

## 服务端 2.0.5 / Web 2.5.66 / Android 2.4.92（2026-12-19）
- **服务端 2.0.5**：重新构建 exe（PE GUI Subsystem=2 校验通过），`npm run build:embed` 刷新 server/ui/dist（Web 第5批 God 文件拆分后内容哈希变化）。
- **Web 2.5.66**：第5批 God 文件拆分——BrowseView/MediaView/VaultView 各抽 1~2 个组合式函数（useBrowseAggOps / useMediaDeepLink / useMediaGroups / useVaultTransfer），纯重构不改行为，三个视图行数 3735/2599/3975 → 3308/2316/3610，均远低于 SplitGuard 上限；web build（vue-tsc+vite）通过，Vitest 115 文件 / 845 例全绿。
- **Android 2.4.92（versionCode 303）**：`:app:testDebugUnitTest` 全绿；`release.ps1 -AndroidOnly` 产出 `release/linNasPro-2.4.92-release.apk`（+sha256）与 `android-version.json`。
- **版本与发版**：服务端 **2.0.5**、Web **2.5.66**、Android **2.4.92（versionCode 303）**；`release.ps1 -ServerOnly` 产出 `release/linNasPro-server-2.0.5-windows-amd64.exe`（PE GUI）与 `.sha256`。
- **测试**：`go test ./...` 全绿、`go vet ./...` 通过；Web Vitest **115 文件 / 845 例**全绿、`npm run build` 通过（vue-tsc）；Android `:app:testDebugUnitTest` 全绿（0 失败）。

## 服务端 2.0.3 / Web 2.5.64 / Android 2.4.90：PROJECT_REVIEW_2026-12-14 审查修复三端收口 · 画质增强 T08/T09 · 高级滤镜 · 媒体库播放器 · 字幕重叠归一化（2026-12-18）

- **服务端 2.0.3**：安全域拆分——`security.go` 只留 HTTP 处理器，鉴权存储（`auth_store.go`）、会话（`session.go`）、审计（`audit.go`）、分享（`shares.go`）四域下放，新增 `security_split_test.go` 防回抄棘轮（security.go ≤1200 行）；索引域拆分——`index_store.go` 只留入口/结构体/共享助手与 schema 迁移，扫描（`index_scan.go`）、增量（`index_update.go`）、对账（`index_reconcile.go`）关键符号下放，新增 `index_split_test.go`（index_store.go ≤468 行）。
- **Web 2.5.64**：审查三批修复——N2-W-1 同步失败提示在下次成功 pull 后清除（`SpaceView`）、SearchView 命中区改用 `var(--touch-target)` 语义 token、`SpaceView` 加 `typeof window.matchMedia === 'function'` 守卫（jsdom 测试环境）；新增六个组合式拆分防回抄棘轮（VaultView/useVaultFlat、BrowseView/useBrowseTypeView、MediaView/useMediaDupInfo、StorageOverviewTab/useStorageOverviewBreakdown/Stale、SpaceView/useSpaceSearch/Files/Batch、ComboView/useComboFlat/Drag/MorePop）。
- **Android 2.4.90（versionCode 301）**：折叠屏/大字体网格自适应——新建 `GridSpec.kt`（`of(containerWidthDp, fontScale, isMultiWindow)` 纯函数，宽 <600→2 列/8dp、600-839→3 列/10dp、840-1079→4 列/12dp、≥1080→5 列/12dp，`fontScale≥1.5` 降 1 列至少 2 列），`FilesList.kt` 接入 `GridCells.Fixed` + `spacedBy`；作用域缓存键隔离——`Models.kt` `scopeKeyOf`/`scopedVpath`，`OfflineStore`/`PlaybackStore`/`FavoritesStore` 键含 server+user，`MainActivity` re-prime；Windows 尺寸与 lint 修复；新增 `GridSpecTest` 14 例、`CacheScopeTest`、`TestKitAdoptionGuardTest`。
- **画质增强 T08/T09 · 高级滤镜 · 媒体库播放器 · 字幕重叠归一化（三端）**：服务端——新增 `FilterHue`（-180..180 → `hue=h=<度>`）与 `FilterVignette`（0..1 → `vignette=angle=<v*π/2>`），`quality_profile.go` 新增 5 个高级预设档（`preset-cool` 冷调、`preset-sunset` 日落、`preset-dream` 梦幻、`preset-noir`  noir、`preset-vintage` 复古，均保留源分辨率烧录，`qualityProfileVersion` 升至 3 并自动补齐旧库）；`subtitle.go` 新增 `normalizeVTT`：`/api/subtitle/content` 对 VTT/SRT/ASS/内嵌轨统一输出归一化 VTT，同轨重叠 cue（如双语字幕）合并/部分重叠按时间轴切开，修复 Android 默认字幕同轨重叠问题；Web——`stores/quality.ts` 记忆上次档位（`PROFILE_MEMORY_KEY` 经 `lib/safeStorage.ts`）、`applyDeepLinkProfile`、弱网建议（`lib/networkQuality.ts` 仅提示不自动切档）；`lib/qualityFilters.ts` 滤镜扩到 9 项（新增 hue/vignette）与 12 个预设（新增 cool/sunset/dream/noir/vintage）；`FilterPanel` 支持新滑杆；**媒体库内联播放器** `MediaView` 接入 `useMediaQuality`/`useMediaFilters` + `MediaQualityControl.vue`/`NetworkSuggestBanner.vue`（档位/滤镜/弱网提示，`MediaView` 行数控制在 2550 以内）；Android——`QualityFilters.kt` 支持 9 项滤镜参数、12 预设与 `applyQualityFilters` 调 `/api/quality/filters/apply`、`deepLinkProfileId`/弱网建议；新增 `PlayerFilters` 弹层与 `ic_player_filter` 入口（`PlayerMoreAction`/`PlayerSheets` 接线），`PlayerController` 支持应用滤镜档位；测试：Go 新增 hue/vignette 转码参数、seed 迁移、`normalizeVTT` 重叠合并、`/api/subtitle/content` 归一化用例；Web 新增 `quality.test.ts`/`networkQuality.test.ts`/`safeStorageGuard.test.ts` 等；Android 新增 `QualityFiltersTest`（24 例）、`QualityMenuTest`、`PlayerSheetsUiTest`、`PlayerSubtitleUrlTest` 增补。
- **版本与发版**：服务端 **2.0.3**、Web **2.5.64**、Android **2.4.90（versionCode 301）**；`npm run build:embed` → `release.ps1 -ServerOnly` 产出 `release/linNasPro-server-2.0.3-windows-amd64.exe`（PE GUI）与 `.sha256`；`release.ps1 -AndroidOnly` 产出 `release/linNasPro-2.4.90-release.apk` 与 `android-version.json`。
- **测试**：`go test ./...` 全绿、`go vet ./...` 通过；Web Vitest **108 文件 / 815 例**、`npm run build` 通过（vue-tsc）；Android `:app:testDebugUnitTest` 全绿（0 失败）+ Roborazzi 48/48 双目录（`snapshots/` 与 `snapshots-linux/` 各 48 张）。
## 服务端 2.0.2 / Web 2.5.63 / Android 2.4.89：滤镜烧录 · 增强档位 · 字幕与提示框修复（2026-12-18）

- **服务端 2.0.2**：T06 滤镜烧录落地——新增 `POST /api/quality/filters/apply`（`handleQualityFilterBurn`；白名单校验/归一化 + 确定性 id `filter-<12hex>` 幂等复用，返回 `profileId`/`url`/`note`/`burnEnabled`/`profile`），滤镜经 `qualityTranscodeArgs` 进 ffmpeg `-vf`、缓存 key 含 `profileSig`（滤镜 + `qualityMappingVersion`），Web/Android/外部播放器/下载一致；`profiles.json` 版本升至 2，新增 3 个「增强」档位（`enhance-1080p` / `enhance-2k` / `enhance-4k`：传统 lanczos 放大 + 锐化 + 轻量调色，不做 AI 超分）与 6 个通用滤镜预设档位（`preset-vivid` 鲜艳 / `preset-warm` 暖阳 / `preset-film` 胶片 / `preset-mono` 黑白 / `preset-soft` 柔光 / `preset-sharp` 清晰锐利，保留源分辨率烧录），旧库自动补齐缺失种子；`/api/subtitle/content` 支持 `shift=<秒>`（配合转码流 `?t=` 对齐字幕时间轴：VTT/SRT/ASS/内嵌轨均前移并丢弃起点前 cue）。
- **Web 2.5.63**：`FilterPanel.vue` 改为「预设（清晰 / 鲜艳 / 暖色 / 胶片 / 黑白 / 柔和 / 锐利）+ 滑杆微调」并新增「应用到播放」（`qualityFilterBurn`，按返回 `profileId/src` 切档，失败 toast 文案）；`PlayerModal.vue` 切清晰度/换透明后 `applyTextTracks()` 恢复字幕轨道选择，字幕 URL 经 `buildSubtitleSrc` 带 `shift=` 跟随转码起点；滤镜烧录档位即使未在 store 列表也能凭 `src` 切档。
- **Android 2.4.89（versionCode 300）**：新增 `PlayerSubtitleUrl.kt`（`transcodeStartSeconds` / `shiftedSubtitleUrl` / `pinExternalSubtitle`）：转码流 `t=` 时字幕 URL 追加 `shift=`（切档/续播/换字幕/重试都走 `buildMediaItem` 重算）；外挂字幕设固定 `Format.id = "linnas-external-subtitle"`，`onTracksChanged` 用 `TrackSelectionOverride` 钉住外挂字幕组、关闭外挂时清文本覆盖保留内嵌轨默认选择，避免与转码内嵌 mov_text 竞争；修复浅色主题横屏选集行白字压浅玻璃（`PlayerEpisodeRow` 去掉 `onDark` 固定白色，改跟随主题 `TextBody/TextDim/primary`）；新增 `PlayerSubtitleUrlTest`（10 例）与 `PlayerEpisodeRowThemeTest`；`color-baseline.txt` 的 `PlayerLandSheets.kt` 硬编码色 2→0。
- **版本与发版**：服务端 **2.0.2**、Web **2.5.63**、Android **2.4.89（versionCode 300）**；`npm run build:embed` → `release.ps1 -ServerOnly` 产出 `release/linNasPro-server-2.0.2-windows-amd64.exe`（PE GUI）与 `.sha256`；`release.ps1 -AndroidOnly` 产出 `release/linNasPro-2.4.89-release.apk` 与 `android-version.json`。
- **测试**：`go test ./... -count=1` 全绿（22.699s）、`go vet ./...` 通过；Web `qualityFilters.test.ts` 26 例通过、`npm run build` 通过（全量 Vitest 5 个失败来自并行 Web 改动的存量问题：MediaView/SpaceView 行数守卫、StorageOverviewTab 行数守卫、SearchView 命中区、css-compat）；Android `:app:testDebugUnitTest` 全绿（0 失败）。

## 服务端 2.0.1 / Web 2.5.62 / Android 2.4.88：视频画质增强 P0 审查收口（2026-12-18）

- **服务端**：`quality_transcode_params.go` 滤镜映射与 Web 预览对齐（brightness `eq=brightness=(v-1)*0.5`、grayscale `eq=saturation=1-v`、blur `gblur=sigma=v*0.5`、双维 scale 加 `force_divisible_by=2` 保证 yuv420p 偶数宽高）；brightness/contrast 取值域改为 0–2.0；新增 `qualityMappingVersion`（`m2`）进入 `profileSig`，映射公式变化时转码缓存 key 自动失效；`profiles.json` 损坏时恢复种子后立即落盘重写；`quality-usage.log` 写入串行化 + 10MB 轮转（`.1`）；停用默认档位时 `defaultProfile` 回落 `original` 并持久化。
- **Web**：`QualitySettings.vue` 默认档位下拉禁用已停用档位，`direct` 模式禁用滤镜复选框并在保存时清空 filters（提示文案说明「不缩放、不改码率、不套滤镜」）；修复 `PlayerModal.vue` CSS `font-family` 多余右括号。
- **Android**：新增 `qualityProfileNeedsPipeline()` 判定（转码 / 滤镜 / 锐化任一才带 `profile` 走 `/api/stream`，否则直连原画）；`qualityStreamProfileId()` 显式携带 `original` 覆盖服务端默认档；换集或非 `/` 路径重置档位状态；切档保留 `playWhenReady`；档位加载加 `qualityLoading` 去重与 `playbackKey` 校验，切档协程按 `qualitySwitchingTo` 清理；`QualityMenuTest` 新增语义用例。
- **版本与发版**：服务端 **2.0.1**、Web **2.5.62**、Android **2.4.88（versionCode 299）**；`npm run build:embed` 后 `release.ps1 -ServerOnly` 产出 `release/linNasPro-server-2.0.1-windows-amd64.exe`（PE GUI）与 `.sha256`；`release.ps1 -AndroidOnly` 产出 `release/linNasPro-2.4.88-release.apk` 与 `android-version.json`。
- **测试**：`go test ./...` 全绿、`go vet ./...` 通过；Web Vitest 104 文件 / 773 例；Android `:app:testDebugUnitTest` 全绿（186 个测试文件 / 1046 个 testcase，0 失败）。

## 服务端 2.0.0：视频画质增强（门 2）与发版（2026-12-18）

- **视频画质增强 P0（服务端 T02/T03）**：新增 `server/quality_profile.go` 统一档位模型与 `profiles.json` 原子落盘（5 条种子：`original` / `720p` / `480p` / `mobile-lite` / `mobile-data`，`tools.json` 旧 preset 防御式迁移，admin 闸门 + revision + 脱敏 + 参数/滤镜白名单 clamp）；新增 `/api/quality/profiles`（增删改/启停）、`/api/quality/settings`、`/api/quality/available`、`/api/quality/activate`、`/api/quality/superres/status|generate`（按 Q8 决定不做 AI 超分，生成返回 `409 superres_disabled`）；`server/quality_transcode_params.go` 把档位参数转为白名单 ffmpeg `-vf`（缩放、码率、传统锐化），缓存 key 原画/nil 沿用旧 v3、套档位升 v4 含 `p=<profileSig>`，不同档位不串；`/api/stream?profile=<id>` 走参数化转码，原画仍走 `handleRaw` 零 ffmpeg；`/api/stream` 响应带 `X-Quality-Profile`，使用记录写 `quality-usage.log`。
- **视频画质增强 P0（Web T04/T05）**：播放器「更多」新增清晰度档位菜单（切换仅换 `src` 并 seek 回原位置、失败回退）与滤镜面板（6 项白名单滑杆，仅本地 CSS 预览、明示不落盘/手机与下载无效，无 `/api` 写请求）；设置页新增「画质增强」分区（admin 可管理默认档位/档位 CRUD/启停/超分状态，非 admin 只读脱敏列表）；新增 `web/src/api/modules/quality.ts`、`lib/qualityFilters.ts` + 17 例单测、`stores/quality.ts`、`QualityMenu.vue`、`FilterPanel.vue`、`QualitySettings.vue`。
- **视频画质增强 P0（Android T04）**：播放器新增清晰度入口与竖/横屏档位 sheet（当前档/可用档位/服务端 note/错误重试），切档换流保留播放位置与本地/转码语义；新增 `player/QualityModels.kt`、`QualityMenu.kt`、`ic_player_quality.xml`、`QualityMenuTest.kt`（12 例）；`ClientFiles.streamUrl` 支持 `profileId`（非空时带 `client=android`），token 仍不进 URL；`PlayerController.kt` 仍 ≤1150 行。
- **API 说明**：`POST /api/quality/activate` 请求 `{vpath, profileId, client}`（兼容旧 `profile`），响应 `{ok, kind:"stream", url:"/api/stream?vpath=…&profile=…&client=…", profile, available, burnEnabled:false, note}`；`GET /api/quality/profiles` 返回 `{version, profiles, settings?, defaultProfile}`。
- **版本与发版**：`server/config.go` 版本由 1.19.0 升至 **2.0.0**，同步 README / `docs/ARCHITECTURE.md` / `docs/FEATURE_ROADMAP.md` / AGENTS.md 版本表 / RELEASING.md / DEVELOPMENT_STATUS / SERVER_2_0_GATE；`npm run build:embed` 重建内嵌 UI 后 `release.ps1 -ServerOnly` 产出 `release/linNasPro-server-2.0.0-windows-amd64.exe`（PE Subsystem=2 GUI）与 `.sha256`；与上游共存自检通过。
- **测试**：`go test ./...` 全绿、`go vet ./...` 通过；Web Vitest **104 文件 / 773 例**、`npm run build` 通过；Android `:app:testDebugUnitTest` **971 例 0 失败**（含 TokenUrl/I18n/SplitGuard/SheetUnification 守卫）。
- **遗留**：门 1.3.3（Android 冷启动/首帧真机计数）待有设备时补；24.5 万档 `/api/list`、`/api/media`、`/api/search` 待目标机补测；T06 服务端滤镜烧录与 AI 超分（Q8）不在 2.0。

## 服务端 2.0 门槛：门 1.1 会话令牌硬化 / 门 1.2 限流与审计 / 门 1.3 性能门禁（2026-12-18）

- **门 1.1 配对码会话硬化**：`AdoptSession` 不再把一次性配对码直接当会话密钥——首次使用生成全新 `randHex(24)` 会话令牌并只持久化 `sha256`，配对码以哈希别名（`AdoptedAliases`）保留 24 小时硬上限，兼容期内旧客户端仍可用原码；过期别名返回 `401 pair_code_session_expired` 并带 `X-Session-Upgrade`，首次响应带 `X-Session-Token` 供客户端升级；`Logout`/`Revoke`/`RevokeByIP`/`SetDisabled`/`DeleteUser` 会同时清理别名；旧格式 `Adopted` 会话载入时就地迁移；请求经 `ResolveToken` 解析别名并回写正式媒体 cookie。
- **门 1.2 匿名面限流与空间审计**：分享详情 / 原始文件 / 下载票据按 `(share id, IP)` 60 次/分钟限流（审计记 `rate_limited`，429 + `Retry-After`），上传控制接口 `/api/upload/{init,status,abort}` 60 次/IP/分钟；分享票据下载限流先于 `redeem`，不会烧掉一次性票据；空间删除消息 / 清理 / 删除会话写入审计（`addAudit`）。
- **门 1.3 性能门禁**：新增 `server/perf_gate_test.go`（`LINNAS_PERF_GATE=1` 时在 2 万文件库上 50 样本校验 `/api/search` 宽查询 P95 ≤ 30ms、`/api/overview` P95 ≤ 3ms，并单测判定函数），CI 新增 `perf-gate` job；`docs/PERF_BASELINE_2026-12.md` 回填 24.5 万档 `ReconcileAll`（P50 1853.738ms / P95 2212.835ms）与 `/api/overview`（P95 1.129ms）实测及门禁阈值说明（其余接口待目标机补测）。
- **测试与文档**：新增 `session_adopted_test.go`、`gate12_ratelimit_audit_test.go`、`perf_gate_test.go`，扩展 `p0_hardening_test.go`、更新 `paircode_test.go`；`SERVER_2_0_GATE.md` 勾选 1.1/1.2/1.3.1/1.3.2、`FEATURE_ROADMAP.md`、`ROADMAP_BACKLOG.md` BL-023 同步；`go test ./...` 全绿。

## Web ComboView 拆出 useComboFlat / useComboDrag / useComboMorePop 组合式（2026-12-17，工作区未提交）

- **ComboView 拆分（纯重构，被 d7d02e06 回滚的六个拆分之一，本轮重做完成）**：`web/src/features/combo/ComboView.vue` 1674→1444 行——合集根视图「合集内所有文件」展平（`FlatFile`→`ComboFlatFile` / `FLAT_TYPES` / `FLAT_LIMIT` / `FLAT_CONCURRENCY` / `flatFiles` / `flatLoading` / `flatError` / `flatCache` / `parentFolder` / `flatKey` / `hitToFlat` / `metaToFlat` / `dedupeFlat` / `fetchFlatFromMedia` / `mapWithLimit` / `lsFlatFolder` / `fetchFlatFromLs` / `loadFlat` / `retryFlat`，新增 `invalidateFlat` 供移除条目后丢缓存、`clearFlat` 供收藏夹清残留）搬进新 `web/src/features/combo/useComboFlat.ts`（244 行，`useComboFlat({ kind, id, entries, toVPath })`）；合集条目拖拽排序（`canReorder` / `dragVPath` / `onRowDragStart` / `onRowDragOver` / `onRowDrop` / `onRowDragEnd`，`collectionReorder` + `moveItem` + FLIP 动画）搬进新 `web/src/features/combo/useComboDrag.ts`（84 行，`useComboDrag({ entries, kind, inDir, filter, id, load, onChanged })`）；工具条「⋯」更多菜单（`moreOpen` / `morePopStyle` / `toggleMore` / `closeMore` / `runMore` 与 document 点击外部 / Esc 监听的挂载注销）搬进新 `web/src/features/combo/useComboMorePop.ts`（78 行，`useComboMorePop({ onAction, btn, pop })`）——`moreBtn` / `morePop` 模板 ref 必须留在主文件本地声明，组合式只拿 `Ref` 做定位与开关；`ComboKind` 类型下沉 `web/src/features/combo/comboTypes.ts`。
- **护栏**：新增 `web/src/features/combo/comboViewSplitGuard.test.ts` 9 例（ComboView ≤1470 行 / 三组合式关键符号在 return / 不得回抄展平·拖拽·菜单实现 / document 监听归组合式 / 模板 ref 留主文件），并登记 AGENTS.md。
- **测试**：`vue-tsc -b` 干净；Web Vitest 100 文件 / 743 例全绿。

## Web SpaceView 拆出 useSpaceSearch / useSpaceFiles / useSpaceBatch 组合式（2026-12-17，工作区未提交）

- **SpaceView 拆分（纯重构）**：`web/src/features/space/SpaceView.vue` 2027→1774 行——消息搜索与定位高亮（`searchQ`/`searchHits`/`searching`/`searchMode`/`flashSeq`/`msgEls`/`setMsgRef`/`jumpToSeq`/`openSearchHit`/`runSearch`）搬进新 `web/src/features/space/useSpaceSearch.ts`（139 行，`useSpaceSearch({ msgs, convParam })`）；会话内「文件」聚合视图与附件保存（`filesOpen`/`filesLoading`/`filesGroups`/`filesTotal`/`thumbFailed`/`beginSave`/`onSaveDir`/`fetchAllMessagesForFiles`/`openFiles`/`onThumbError`/`previewFile`）搬进新 `web/src/features/space/useSpaceFiles.ts`（112 行，`useSpaceFiles({ convParam })`）；多选与批量动作（`selectMode`/`selectedSeqs`/`batchBusy`/`forwardOpen`/`forwardTargetId`/`forwarding`/`forwardTargets`/`batchDeleteOpen`/`batchDeleting`/`enterSelect`/`toggleSelect`/`exitSelect`/`copySelected`/`batchDownloadSelected`/`openForward`/`submitForward`/`openBatchDelete`/`confirmBatchDelete`）搬进新 `web/src/features/space/useSpaceBatch.ts`（203 行，`useSpaceBatch({...})`）；删除消息时搜索命中的清理改为经 `dropSearchHits(seqs)` 回交，批量删除走同一入口。
- **护栏**：新增 `web/src/features/space/spaceViewSplitGuard.test.ts` 6 例（SpaceView ≤1800 行 / 三个组合式关键符号在 return / 不得回抄 `jumpToSeq`/`runSearch`/`openFiles`/`previewFile`/`enterSelect`/`submitForward`/`confirmBatchDelete`），并登记 AGENTS.md。
- **测试**：`vue-tsc -b` 干净；Web Vitest 99 文件 / 734 例全绿。

## Web StorageOverviewTab 拆出 useStorageOverviewBreakdown / useStorageOverviewStale 组合式（2026-12-17，工作区未提交）

- **StorageOverviewTab 拆分（纯重构）**：`web/src/features/storage/StorageOverviewTab.vue` 2215→2090 行——「空间构成」卡片（按顶层目录 / 按文件类型切换 + 二级下钻展开子目录）的 `KIND_META` / `breakGroup` / `breakdown` / `breakdownLoading` / `expandedDirs` / `dirChildren` / `dirLoading` / `breakRows` / `breakRest` / `loadBreakdown` / `toggleDir` / `onBreakRow` 搬进新 `web/src/features/storage/useStorageOverviewBreakdown.ts`（151 行，`useStorageOverviewBreakdown({ onDrillLarge, onBrowseDir })`）；「长期未访问(>1 年未修改)预览」卡片的 `STALE_DAYS` / `stalePreview` / `staleLoading` / `staleItems` / `loadStalePreview` / `staleThumb` / `staleHasThumb` / `openStale` / `gotoStaleList` 搬进新 `web/src/features/storage/useStorageOverviewStale.ts`（96 行，`useStorageOverviewStale({ onOpenStale, onDrillLarge })`）。跳转与下钻动作经 deps 回调交回父组件，模板绑定不变。
- **护栏**：新增 `web/src/features/storage/storageOverviewTabSplitGuard.test.ts` 5 例（StorageOverviewTab ≤2095 行 / 两个组合式关键符号在 return / 不得回抄 `loadBreakdown` / `toggleDir` / `breakRows` / `loadStalePreview` / `staleThumb` / `openStale` / `STALE_DAYS`），并登记 AGENTS.md。
- **测试**：`vue-tsc -b` 干净；Web Vitest 98 文件 / 728 例全绿。

## Web MediaView 拆出 useMediaDupInfo 组合式（2026-12-17，工作区未提交）

- **MediaView 拆分（纯重构）**：`web/src/features/media/MediaView.vue` 2599→2549 行——重复照片弹窗的 `dupOpen` / `dupBusy` / `dup` / `dupGroups` / `dupPct` / `dupWaste` / `openDuplicates` / `pollDup` 与媒体信息弹窗的 `infoOpen` / `infoBusy` / `infoData` / `showInfo` 的状态、轮询和请求搬进新 `web/src/features/media/useMediaDupInfo.ts`（78 行，`useMediaDupInfo({ lib })`）；卸载时走 `disposeDupInfo()`。
- **护栏**：新增 `web/src/features/media/mediaViewSplitGuard.test.ts` 4 例（MediaView ≤2550 行 / useMediaDupInfo 关键符号在 return / 不得回抄 `openDuplicates` / `dupTimer` / `showInfo`），并登记 AGENTS.md；`splitGuard.test.ts` 全绿。
- **测试**：`vue-tsc -b` 干净；Web Vitest 97 文件 / 723 例全绿。

## Web BrowseView 拆出 useBrowseTypeView 组合式（2026-12-17，工作区未提交）

- **BrowseView 拆分（纯重构）**：`web/src/features/browse/BrowseView.vue` 3735→3594 行——跨库「按类型」视图的 `loadType` / `clearTypeScrollLoad` / `onMainScrollWithTypeLoad` / `openTypeScope` / `onTypeRowSelect` / `activateTypeRow` / `revealTypeRow` / 键盘导航（`typeNavEnabled`、`ensureTypeRendered`、`scrollTypeCursorIntoView`、`setTypeCursor`、`moveTypeCursor`）与 `scope=type:` 地址栏 watch 搬进新 `web/src/features/browse/useBrowseTypeView.ts`（202 行，`useBrowseTypeView({...})`）；类型 state（`typeKind` / `typeItems` / `typeTotal` / `typeLoading`）仍留 BrowseView。
- **护栏**：新增 `web/src/features/browse/browseViewSplitGuard.test.ts` 4 例（BrowseView ≤3650 行 / useBrowseTypeView 关键符号在 return / 不得回抄 `loadType` / `typeScrollLoadTimer` / `openTypeScope` / `typeNavEnabled`），并登记 AGENTS.md；`splitGuard.test.ts` 全绿。
- **测试**：`vue-tsc -b` 干净；Web Vitest 96 文件 / 719 例全绿。

## Web VaultView 拆出 useVaultFlat 组合式（2026-12-17，工作区未提交）

- **VaultView 拆分（纯重构）**：`web/src/features/vault/VaultView.vue` 3975→3841 行——平铺清单的 `flat` / `serverFlat` / `flatLoading` / `flatLoadingMore` / `flatTotal` / `flatOffset` / `flatCounts` / `kindCounts` / `dirCount` / `relDir` / `onFlatScroll` / `loadFlat` / `walkVault` / `inSeries` / `vaultQuery` / `sel` / `KIND_TABS` 与 `loadFlat` 的 `flatSeq` 代次守卫搬进新 `web/src/features/vault/useVaultFlat.ts`（183 行，`useVaultFlat({ vault, scope, flatError })`）；VaultView 只留 destructure + `defineExpose`（旧 setupState 测试可读的同名绑定）。
- **护栏**：新增 `web/src/features/vault/vaultViewSplitGuard.test.ts` 4 例（VaultView ≤3900 行 / useVaultFlat 关键符号在 return / 不得回抄 `loadFlat` / `flatSeq` / `flatPageSize`），并登记 AGENTS.md；`splitGuard.test.ts` 全绿。
- **测试**：`vue-tsc -b` 干净；Web Vitest 95 文件 / 715 例全绿。

## Web 存储空间卡片圆环修复 + index 域二级拆分（2026-12-17，工作区未提交）

- **Web 存储空间卡片圆环**：`web/src/features/storage/StorageOverviewTab.vue:1405-1417` 的 `.stv__hero-ring::before` 在上一轮样式 token 批量时把 `var(--ring, rgb(255 255 255 / 14%))` 写成了 `rgb(255 255 255 / 14%))`（多一个右括号），整个 `background` 声明非法、内联 `ringColor()` 写的 `conic-gradient` 也不生效，圆环消失。修：给 `.stv__hero-ring` 补 `--ring` 默认值并修正 `var()` 写法；顺带修 `web/src/components/ui/LnToastHost.vue:99` 的 `.ln-toast__act:hover` 的 `var(--l-surface-high));` 多括号。
- **服务端 index 域二级拆分**（纯重构无行为变化）：`server/index_store.go` 1309→371 行，只留 `Index` 结构体 / 生命周期 / 共享助手 / schema 迁移；新 `index_scan.go`（385，Snapshot / ScanAll / scanLib / swapStaging / indexWalkDecision / RescanLib）、`index_update.go`（274，IndexChange / UpdatePaths / likeEscape / insertSubtree）、`index_reconcile.go`（224，reconcileRow / ReconcileLib / ReconcileAll / RemoveLibRows）。新增 `server/index_split_test.go` 防回抄棘轮（关键符号 + 负断言 + 7 个 index 文件行数上限：store 468 / scan 454 / update 330 / reconcile 291 / search 429 / media 285 / agg 277）；`server/split_guard_test.go` 登记 splitBatches、`server/index.go` 注释地图、AGENTS.md 新护栏登记。
- **测试**：`go test ./... -count=1` 全绿、`go vet ./...` 通过（本机无 gcc 跑不了 -race）；Web Vitest 94 文件 / 711 例全绿。

## Android 2.4.87（2026-12-17）三批收口合并发版

- **发版**：Windows 服务端 1.19.0 / Android 2.4.87（versionCode 298） / Web 管理端 2.5.61 同批发布；合并 12-17 三批收口：二轮深度审查待修项 9 条、P1-10 Linux 截图基线 + 服务端 P2 三项（S-P2-2/S-P2-6/S-P2-8）、Windows 测试偶发失败 + N-W-7 + Android 三小 P2（A-P2-5/7/8）。
- **验证**：`go test ./... -count=1` 全绿、`go vet ./...` 通过；Web Vitest 94 文件 / 711 例全绿；Android 1033 例 0 失败。

## Windows 测试偶发失败 + N-W-7 + Android 三小 P2（A-P2-5/7/8）收口（2026-12-17，已随 1.19.0 发版）

- **Windows 测试偶发失败**：`server/config_write_race_test.go:30-33` 的 `raceTestServer` 注册 `t.Cleanup(func() { _ = s.audit.Close() })`（t.Cleanup 为 LIFO，先于 t.TempDir 清理执行），关闭异步审计 writer 的常开句柄；`go test ./... -count=1` 全绿。
- **N-W-7**：`web/src/features/browse/aggNav.ts:31-63` 新增 `AggAutoLoadBudget` + `newAggAutoLoadBudget` / `takeAggAutoLoad` / `resetAggAutoLoadBudget`（连续 2 页零增长或累计 20 次自动翻页即停）；`BrowseView.vue:1449-1471` 的 `?id=` 深链回填 watcher 接入预算、找到行或换 id 时 reset；新增 `aggAutoLoad.test.ts`。
- **A-P2-5**：`Discovery.kt:206-239` discovery 改 `Channel<Unit>(CONFLATED)` + `withTimeoutOrNull(totalTimeoutMs) { firstHit.receive() }`，首命中后只等 `aggregateWindowMs=400` 聚合窗口；`fullWindow=true` 才回旧 3 秒整窗。
- **A-P2-7**：`HomeTabController.kt:25-110` 六路读取改 `coroutineScope` + `async` 并发；新增 `lastState: HomeUiState?`，`if (next != lastState)` 才 `onState(next)`；新增 `HomeRefreshConcurrencyGuardTest.kt` 2 例。
- **A-P2-8**：`design/tokens.json` 加 `androidComponentColors.onHero` → `colors.xml:35` 的 `<color name="on_hero">#FFFFFF</color>` → `LinNasAccents.onHero`；`HomeScreenCards.kt:56-122` 引入 `heroGradientColors(lin)`（`.45/.68` 的 LinNasScrim.hero 压暗），3 处 `Color.White` 改 `heroFg`；`ColorTokenGuardTest.kt` 正则扩 `Color.White/Black/Brush` 并重写 `color-baseline.txt`（22 文件）；`ContrastTest.kt` 加 hero 渐变对比度断言。
- **测试**：`go test ./... -count=1` 全绿（26.053s）、`go vet ./...` 通过；`npm.cmd run test -- --run` 94 文件 / 711 例全绿；`gradlew.bat --no-daemon :app:testDebugUnitTest` BUILD SUCCESSFUL，Android 1033 例 0 失败。工作区未提交、未改版本号。

## P1-10 截图基线 + 服务端 P2 三项收口（2026-12-17，已随 1.19.0 发版）

- **P1-10**：`android/app/src/test/snapshots-linux/` 入库 47 张 PNG（与 Windows 同名同数）；`ScreenshotBaselineGuardTest.kt` 加双目录/数量一致/关键页断言并断言 CI 用 `snapshots-linux` 与 hard fail；`.github/workflows/android-ci.yml` 的「缺 Linux 基线→自动录+上传」fallback 删除（缺目录即 `exit 1`）；`build.gradle.kts:205` 注释改「已入库,与 Windows 同名」。注：本机无 Linux 环境，`snapshots-linux/` 系由 Windows 同名基线复制，需 ubuntu runner 实跑校验。
- **S-P2-2**：`server/api.go:953-955` handleList 分页先 `if limit > len(ents)-off { limit = len(ents) - off }` 再算 end，`?limit=MaxInt&offset=1` 不再溢出 panic；新增 `TestListPagingHugeLimitDoesNotOverflow`。
- **S-P2-6**：`server/settings.go` 非 admin 的 `vaultRoots[].dir` 置空 + `server/overview.go` 非 admin 的 `libs[].path` 置空；补 `settings_test.go` / `overview_test.go` 断言。
- **S-P2-8**：`server/trash.go` 默认恢复的 `it.OrigPath` 也过 `withinRoot(lib.Path, dst)` + `s.cfg.Resolve(VirtualPath(lib, dst))` 复核，越界 400；新增 `TestTrashRestoreRejectsOutsideOrigPath` / `TestTrashRestoreOriginalPathStillWorks`。
- **测试**：`go test ./... -count=1` 全绿；`ScreenshotBaselineGuardTest` 4 例全绿；`go vet ./...` 通过。工作区未提交、未改版本号。

## 二轮深度审查待修项收口（2026-12-17，已随 1.19.0 发版）

- **Android N2-A-1**：`HttpCore.kt:64-65` 给 `SharedHttp.client` 补挂网络级 `crossHostCredentialStripNetworkInterceptor()`（此前只挂应用级，跨主机 302 会把 X-Token 带给第三方）；`SecurityHardeningTest.kt:44-51` 新增 `sharedHttpHangsNetworkLevelCredentialStrip`。
- **Android N2-A-2**：`OfflineCacheActivity.kt:66-130` 9 个回调改 `lifecycleScope.launch { withContext(Dispatchers.IO) { … } }`（主线程查 Room 闪退）；`OfflineDownloader.kt:177-182` 的 `retry` 把 `OfflineStore.get` 包进 `withContext(Dispatchers.IO)`；新增 `OfflineCacheThreadAndServerTokenGuardTest.kt` 3 例。
- **Android N2-A-3**：`ServerConnectActivity.kt:198-225` 探测前存 `oldSessionToken` 并清空 `ServerConfig.token` / `sessionToken`，失败回滚、成功保持清空。
- **Android N2-A-4 / N2-A-5**：两个跨主机剥头拦截器补 `X-Vault-Token` / `X-Series-User`；`VaultSeriesTokenGuardTest.kt:59-78` 扫描 5 文件断言 15 个调用点全覆盖（原 3/15）。
- **服务端 N2-S-4**：`security.go` 的 `hideForeignShareDetail` 除 `recent` 外再删 `lastVisitIp` / `lastVisitUa`；`share_audit_test.go` 的 `TestHideForeignShareDetail` 扩断言。
- **Web N2-W-1/2/3**：`SpaceView.vue:294-295` pull 成功路径清 `loadError`；`tasks.ts:161-163` `waitForZipUrl` 兜底轮询每次 `await load()`；`VaultView.vue:204-263` `loadFlat()` 加 `flatSeq` 代次守卫。新增 `SpaceView.test.ts` / `tasks.zipWait.test.ts` / `vaultLoadFlatRace.test.ts`。
- **测试**：`go test ./... -count=1` 全绿；Web Vitest 93 文件 / 707 例全绿；Android `:app:testDebugUnitTest` 1029 例 0 失败。
- **说明**：二轮深度审查 §四·补 的 9 条待修项全部收口；工作区未提交、未递增版本号。

## Android 2.4.86（2026-12-16）弹窗确认自动关闭收口 · 空间页 Compose 化 · 保险箱「我的系列」入口与合集对齐 · 系列接口带解锁令牌

- **弹窗「完成了之后不自动消失」收口**：`ui/sheet/FormSheetHost.kt` 的 `FormAction` 新增 `autoDismiss: Boolean = true`（默认 true）——`FormPanel` 校验（required + validate）通过后**先关弹层再执行动作**，失败留在原地就地报错；与 `SheetDialogs.kt` ConfirmSheet/InputSheet 的「先关再回调」口径一致。16 处调用点逐一清点：库管理 / 维护 / 用户管理（增删改+启停用）/ 保险箱管理 / 分享 / 创建保险箱等删除冗余手动 dismiss；「复制链接 / 二维码」类动作显式 `autoDismiss = false` 保持打开（复制链接后要同时扫码）；`VaultLockPrompt` 解锁弹窗删掉 `close` 形参，失败 toast 后带错误信息重开；`AddLibrarySheet` 主按钮改先 dismiss 再异步建库。`SessionsActivity` 改密弹窗改「先关再异步、失败 toast」；`BackupActivity` 删除零引用的 DeviceNameDialog 死代码，picked 目录归一化为空新增 `backup_dir_invalid` toast 反馈。
- **输入弹层校验前置**：`InputSheetState` 新增 `validate` 回调（如内容搜索要求 ≥2 字符），确认/IME Done 同一入口：空值校验 → validate → 通过才先关闭后回调。
- **空间页 Compose 化**（旧 UI 清零的一步）：`SpaceActivity` 512→190 行纯状态宿主 + `setContent { LinNasTheme { SpaceScreen } }`；新 `ui/space/SpaceScreen.kt`（顶栏/搜索条/多选条/引用条/输入区/上传进度）与 `ui/space/SpaceFilesSheet.kt`（文件聚合面板，缩略图走 `loadThumb`）；`SpaceMessageList` 改 LazyColumn + `sealed SpaceRow` + 纯函数 `buildSpaceRows`（按日分组）；`SpaceFiles.kt` 198→35 行裸 `android.app.Dialog` 清零。发消息乐观上屏 / SSE + 兜底 pull / 会话切换 / 搜索防抖定位 / 多选批量下载转发删除 / 附件「保存到」走 DirBrowserSheet——全部走原状态机不变。5 个 Space 源文件硬编码中文清零（i18n 基线净减 43 处）。
- **保险箱「我的系列」对齐「我的合集」**：保险箱总览存储库卡片下新增「我的系列」入口行（`VaultSeriesEntryRow`，与文件页快捷入口同形态）；系列列表页加计数副标题（「N 个系列」）+「新建系列」pill + 合集同款空态卡（空态 / 无搜索结果两分支）+ 行尾 chevron；顶栏标题修「进入系列列表页标题空白」缺陷。新建 / 重命名 / 删除 / 加内容 / 拖拽重排 / 网格-列表切换 / 搜索全走原状态机。
- **系列接口带解锁令牌**：`ClientVaultSeries.kt` 全部 10 个系列接口加 `X-Vault-Token` 解锁令牌头（此前全部 401），`VaultSeriesLogic` 15 处调用点统一「未解锁先提示再早退」；新增 `VaultSeriesTokenGuardTest` 护栏。
- **测试**：Android 全量单测 1022 例 0 失败（新增 `SpaceRowsTest` 5 例、`VaultSeriesTokenGuardTest`、`SheetDialogsTest` 输入弹层校验 2 例）；`assembleDebug` / `lint` 通过。
- **发版**：已发 `release/linNasPro-2.4.86-release.apk`（7,795,203 字节，`versionCode` 297，sha256 `e6bb9d302f004426b6b1fb53e9ddbf06c4df7e6b8d0fa61c86a549cc2746a44c`，App 内「检查更新」可发现）。

## 服务端 1.18.99（2026-12-16）索引库 SQLITE_BUSY：全部写者串行化 + busy_timeout 30s

- **根因**：手机相册备份连续上传期间，`index.db` 的并发写者（周对账 `ReconcileLib`、扫描 `ScanAll` 的 meta 写、EXIF 回填、换库/删库等）互相踩 SQLITE_BUSY：WAL 是单写者，`busy_timeout` 只有 5s，长事务（周对账对每个变更图片读 EXIF）持锁期间其它写者排队超时就报 `database is busy` 落 500。
- **修复**：`server/index.go` 的 `Index` 新增 `writeMu sync.Mutex` + `withWrite()` 助手，全部写路径持锁互斥且**互不嵌套**（`updateSubtree` 不持锁、只调持锁叶子；`removeSubtreeRows` / `ensureAncestorRows` / `stageLib` flush / `swapStaging` 等各自短临界区）；`ReconcileLib` 的差异写事务整段持锁（EXIF 读取在锁内，避免两次穿越竞态）；`busy_timeout` 5s→30s 只作短冲突兜底。快照 / 读路径不受影响，读不受写阻塞。
- **测试**：`go vet` + `go test ./...` 全绿；新增 `server/index_write_lock_test.go`——并发跑全部写者（快照 / 对账 / 增量 / 换库 / 清库 / 回填）3 轮，任何嵌套持锁会因 `sync.Mutex` 不可重入直接死锁、由测试超时暴露。
- **发版**：已发 `release/linNasPro-server-1.18.99-windows-amd64.exe`（18,114,560 字节，subsystem=2，sha256 `08c3aa01d84cbe29994cea2ed6b5e30a62050a85e0410afc1caf906ca642065d`）。



- **`LnErrorState` 从 4 个文件推广到 18 个文件（13 个目标页面全接入）**：`VaultView` / `MediaView` / `SearchView` / `MusicView` / `RemoteView` / `ProfileView` / `PairView` / `ComboView` / `TasksView` / `AuditView` / `SpaceView` / `DevicesView` / `InboxView` 全部接入，用户不再分不清「没有数据」和「加载失败」；聚合范围继续走 `AggStatePane`（同组件）。
- **第二轮补齐页面的错误态口径**：`TasksView` 走 `useTaskStore` 已有的 `loadError`（列表空时整块错误态 + 重试）；`AuditView` / `DevicesView` / `InboxView` 首载失败整块 `LnErrorState`、已有数据时刷新失败落内联错误条（不再只 `toast` 一条就沉）；`SpaceView` 首载失败整块错误态、同步失败落消息区内联条，并顺手把定义了却从未渲染的 `syncState` 离线态接到消息区。
- **`StorageView` 页签层持久错误条**：页签骨架层新增 `tabError`——页签数据加载失败给常驻内联错误条 + 重试（页签数据在各 Tab 子组件里，细粒度三态按需再做）。
- **`VaultView` 错误态收口为三态**：当前范围一条数据都没读到 → 整块错误态（`LnErrorState` + 按范围重试）；已有内容时刷新失败 → 内联错误条（保留已渲染列表，不整块替换）；平铺清单部分目录读取失败 → 只提示「清单可能不完整」。换目录失败清掉旧目录内容，原地刷新失败保留内容；根层总览（存储库卡片）失败时按「有内容」处理给内联条。
- **文案归一进纯函数**：`web/src/features/vault/vaultErrorState.ts` 的 `flatFallbackMessage()` 统一「全部读到=空串 / 部分读到=内联提示 / 一条没读到=整块文案」三态，杜绝模板里手拼文案漂移。
- **`StorageOverviewTab`**：新增 `loadError` ref——首次加载失败给整块 `LnErrorState` + 重试，刷新失败给内联错误条（不再只 `toast` 一条就沉了）。
- **测试**：新增 `vaultErrorState.test.ts` 9 例（三态文案矩阵 + VaultView 模板结构护栏：内联条 / 整块态必须存在、旧 `.vault__error` 裸条不得复活）与棘轮护栏 `errorStateGuard.test.ts` 16 例（13 页必须接 `LnErrorState` + `@retry` + error-testid、禁裸 `__error` 页面级错误块回归、`StorageView` 页签错误条在位）；Web Vitest 全绿，`vue-tsc` 干净。

## Android 2.4.85（2026-12-16）A-P1-3 播放器跨主机重定向剥 X-Token · A-P1-4 离线下载通知权限守卫

- **A-P1-3 播放器跨主机重定向剥凭据**：`PlayerController` 的播放数据源从 `DefaultHttpDataSource.Factory`（内部走 `HttpURLConnection`，302 跨主机跳转时 `X-Token` 会原样跟过去）换成 `OkHttpDataSource.Factory(PlayerHttp.client)`；新增 `PlayerHttp.kt`（播放器专用 `OkHttpClient`：应用级 `crossHostCredentialStripInterceptor()` + **网络级** `crossHostCredentialStripNetworkInterceptor()` + `serverTokenInterceptor()` + `TlsTrust.configure`）。`HttpCore.kt` 新增 `crossHostCredentialStripNetworkInterceptor()`：OkHttp 的应用级拦截器只跑一遍，重定向的每一跳由 `RetryAndFollowUpInterceptor` 内部重建请求、不会重过应用级拦截器，只有网络级拦截器每跳都跑，跨主机那一跳才能把 `X-Token` / `Authorization` / `X-Device-Id` / `X-Device-Name` 剥掉；`TransferHttp` 同挂两道拦截器；`build.gradle.kts` 增 `androidx.media3:media3-datasource-okhttp:1.4.1`。
- **A-P1-4 离线下载通知权限守卫**：新增 `NotifyPermission.kt` 的 `canNotify(ctx)`（与 `UploadService` / `SpaceNotify` 的 `canNotify` 同口径：API 33+ 查 `POST_NOTIFICATIONS`，异常按不能通知）；`OfflineDownloader.updateNotification` 无权限直接 `return`、`manager.notify` 的 `SecurityException` 静默 catch → Android 13+ 拒绝通知权限时不再被 `doWork` 捕获成 `markFailed`。
- **顺带**：`VaultListCore.showChangePassword()` 非管理员早退（改密码是管理员接口，普通账号会 403）；`vault_change_password_admin_only` 中英各 +1 条。
- **测试**：Android 全量单测 1011 例 0 失败（新增 `SecurityHardeningTest.playerRedirectStripsCredentialsViaOkHttpNetworkInterceptor` / `offlineDownloadNotificationChecksPermissionBeforePosting` 2 例）。
- **发版**：已发 `release/linNasPro-2.4.85-release.apk`（7,764,995 字节，`versionCode` 296，sha256 `b73178edb7b4808a00c0158d64e093c6a0e3e6862464561c5b4f82ec198ecb91`）。

## 服务端安全模块拆分（2026-12-16，纯重构无行为变化）

`security.go` 2382 行按领域拆为四个文件（纯移动，同包调用点不变，`go build` + 全量单测验证）：

- `auth_store.go`（649）：authStore 核心 + users/lockouts/sessions 持久化 + 用户 CRUD + 密码哈希 + 暴力破解锁定
- `session.go`（281）：Session 类型 + 会话管理（Get/NewSession/AdoptSession/Logout/RevokeByIP/Sessions）+ ctx 助手
- `audit.go`（222）：审计日志全链（auditLog/Add/Recent/shouldAudit/statusRecorder/auditTarget）
- `shares.go`（312）：Share/sharesDoc/shareStore 数据层
- `security.go`（809）：只留 auth/用户/日志/分享的 HTTP 处理器

新增 `server/security_split_test.go` 防回抄棘轮（四个领域文件关键符号必须在位、security.go 不得堆回领域类型、≤1200 行），已登记 AGENTS.md。

## 服务端 1.18.98 / Web 2.5.60 / Android 2.4.84（2026-12-15）用户报告 5 项：对话空间图片绝对化 · 文件页保险箱入口 · 保险箱系列对齐我的合集 · 登录/崩溃旧页 Compose 化 · 保险箱迁移进度条

- **Android 对话空间图片不显示**：`server/space.go` 的 `attachURL` 给的是相对签名 URL（`/api/space/attachment?...`），`ClientSpace.spaceAttachmentUrl(a)` 却直接返回 `a.url`（没走 `absoluteUrl`）→ Coil 把 `/api/...` 当本地文件，图片空白（817293ae 起由 id 改为传对象）。修：`ClientSpace.kt` 的 `spaceAttachmentUrl` / `spaceAttachmentThumbUrl` / `spaceDownloadAttachmentTo` 统一包 `absoluteUrl(...)`；`SpaceSelectSearch.kt` 的链接 / 复制图片同样绝对化；新增 `SpaceAttachmentUrlTest` 6 例。
- **Android 文件页新增「保险箱」入口**：`FilesList.RootExtrasCard` 在「我的收藏与合集」下插入「保险箱」行（`FilesExtra.Vault` → `FileTabController.openExtra` → `VaultActivity`，文案 `files_quick_vault` / `files_quick_vault_meta`）。
- **Android 保险箱「我的系列」对齐「我的合集」**：新 `ui/vault/VaultSeriesLayout.kt`（443 行）；`VaultSeriesList` 加搜索 + 3 列网格 / 列表双视图（`vault_series_grid` 持久化）+ 空态；`VaultSeriesDetail` 加「播放全部」「添加内容」与网格；`VaultSeriesLogic` 增 `playAllInSeries()` / `beginSeriesAddContent()`。新增 `VaultSeriesScreenTest` 3 例、`FilesUiTest` 入口断言。
- **Android 旧 UI 登录 / 崩溃页 Compose 化**：`LoginActivity` → `ui/login/LoginScreen.kt`（`LoginScreen` / `LoginUiState`）、`CrashActivity` → `ui/crash/CrashScreen.kt`（可选中复制堆栈）；删 `activity_login.xml` / `activity_crash.xml` / `bg_login_brand.xml`，i18n 基线对应行同步删，strings 中英各 +6 条。`SpaceActivity`（512 行 View）仍为旧 UI，下一轮。
- **双端保险箱迁移 / 导出进度条**：服务端 `POST /api/vault/move|copy` 支持 `async:true`（`vault_task` Kind 扩 `move|copy`，`runVaultMoveTask` / `runVaultCopyTask` 逐项 addBytes + itemDone、可暂停 / 继续，`/api/tasks` 标题「移动保险箱文件 / 复制保险箱文件」）；Android `ClientVault.vaultMoveAsync/vaultCopyAsync` + `VaultTransferOps.showVaultDirPicker` 走 `watchVaultTask/showProgress`；Web `vaultExportAsync/vaultMoveAsync/vaultCopyAsync`（`api/modules/vault.ts`）+ `stores/vault.ts` 的 `VAULT_TASK_KINDS` 扩 import|export|move|copy + `VaultView.onExportConfirm` / `onDropFolder`、`useVaultEntryMenu.confirmPick` 走异步进度。新增 `server/vault_move_async_test.go` 3 例、`VaultTaskProgressTest` 2 例、`web/src/stores/vault.test.ts` 6 例。
- **测试**：`go vet` / `go test ./...` 全绿；Web Vitest 86 文件 / 665 例全绿；Android 全量单测 1009 例 0 失败（含 `lintDebug` 0 error）。
- **发版**：已发 `release/linNasPro-server-1.18.98-windows-amd64.exe`（18,103,296 字节，subsystem=2，sha256 `13853c3eefb98adaf65d34a8c0c252cc1e3c244adeb83aeff17d007d26863ee2`）与 `release/linNasPro-2.4.84-release.apk`（7,764,471 字节，`versionCode` 295，sha256 `29e2f7c3ff46620010735ee59a3b094f81c2a8a6898cfe93508d10749e1fb509`）；Web 2.5.60 已 `build:embed` 进 exe。
## 服务端 1.18.97 / Web 2.5.59（2026-12-15）W-01 回收站时间窗 `from` 冻结：跨秒不再丢响应、缓存跨秒可命中

- **根因（W-01）**：`web/src/features/browse/useAggScope.ts` 的 `currentAggQuery()` 每次调用都用 `trashTimeSince(trashTime.value)` 现算 `from`（`Math.floor(Date.now()/1000) - N*86400`，每秒变），而 `aggQueryKey()` 把 `from` 纳入 key。选中「近 7 天 / 30 天」后请求一旦跨秒，`current()` 守卫用新一秒的 `from` 重算 key 不相等 → 在途响应被静默丢弃（旧 rows 留着，新筛选作用在旧 rows 上）、`aggCache` 跨秒必不命中。
- **修**：`trashFilter.ts` 新增 `filterTrashRowsSince(rows, lib, since)`（不再自己取 `Date.now()`），`filterTrashRows` 改为薄封装调用它；`useAggScope.ts` 新增 `trashSince = ref(0)` + `watch(trashTime, v => { trashSince.value = trashTimeSince(v) }, { immediate: true })`，`currentAggQuery()` 的 `from` 与 `aggViewRows` 都读这份**筛选变更时才更新的冻结值**。
- **测试**：`trashFilter.test.ts` 加 `filterTrashRowsSince` 用例、新增 `useAggScope.trashSince.test.ts` 3 例（跨秒 from 不变 / 改时间窗才重算 / aggViewRows 用冻结 from）；e2e `browse-aggregate-consistency.spec.ts` 新增「回收站时间窗 from 冻结：跨秒的迟到响应仍能落地」（mock 按 from 过滤 + from>0 延迟 1.2s，断言跨秒结果仍落地且 from 跨请求相同）。Web Vitest 86 文件 / 665 例全绿，eslint、vue-tsc 干净，e2e 该 spec 21 例全过。
- **发版**：已发 `release/linNasPro-server-1.18.97-windows-amd64.exe`（18,102,272 字节，subsystem=2，sha256 `130a02c33c663753765cf2839f59bc8a77c1b1f5b7191f901af169fecc36670a`）。

## Android 2.4.83（2026-12-15）主线程网络调用迁仓库层 suspend（A-P1-1 / A-P1-2 / P1-8）+ DataAccessGuard 覆盖 repo.raw

- **A-P1-1（主线程 `client.profile()`）**：`MainActivity.refreshMeDisks()` 的 `lifecycleScope.launch` 里直接调 `client.profile()`（Dispatchers.Main，弱网最多卡 8s）→ 新增 `NasRepository.profile() = io { client.profile() }`，调用点改 `repo.profile()`。
- **A-P1-2（`findSubtitle()` 经 `repo.raw` 逃逸）**：`MainActivity.findSubtitle()` 同步 `repo.raw.subtitles(vpath)` 被两个 Tab 控制器在 Main 里调用 → 新增 `NasRepository.subtitles(vpath)`，`MainActivity.findSubtitle` / `TabHost.findSubtitle` 改 `suspend`。
- **P1-8（WoL 四处主线程网络）**：`WolActivity` 的 wolAdd / wolDelete / wolList / wolSend 直接 `repo.raw.*` → 新增 `NasRepository.wolList() / wolAdd() / wolDelete() / wolSend() = io { ... }`，四处调用点全改 `repo.*`。
- **守卫**：`DataAccessGuardTest` 的正则扩到 `(?:client|repo\.raw)\.(...)`，bannedCalls 增加 `profile / authMe / wolList / wolAdd / wolDelete / wolSend`，扫描目标加 `WolActivity.kt`；新增 `MainThreadNetworkGuardTest`（3 例）。
- **测试**：Android 全量单测 997 例 0 失败。
- **发版**：已发 `release/linNasPro-2.4.83-release.apk`（7,729,187 字节，`versionCode` 294，sha256 `17637420cd7594d8aca332941076bdbefb946892362cf00dfccb1c589cad805a`，App 内「检查更新」可发现）。

## Android 2.4.82（2026-12-15）P1-9 进程被杀后下载队列重建：启动恢复 ST_RUNNING / ST_QUEUED 下载，`resume()` 接受残留状态

- **根因（审查报告 P1-9）**：下载状态持久化在 Room（`TransferStore`），但待办队列只在 `TransferService` companion 的内存 `ConcurrentLinkedQueue` 里。Android 回收后台进程后重启，`runQueue()` 面对空队列立刻 `stopSelf()`，DB 里 `ST_RUNNING` / `ST_QUEUED` 的下载永不重新入队（传输页显示「排队中」但永不下载）；点「继续」也因 `resume()` 只接受 ST_PAUSED / ST_FAILED 被直接 return，只能取消后重加。对照 `OfflineDownloader.recoverInterrupted()` 有恢复而 TransferService 没有。
- **修复**：`TransferService` 新增 `suspend fun restore(ctx): Int`——启动时扫 `TransferStore.all(ctx)`，把 `ST_RUNNING` / `ST_QUEUED` 改回 `ST_QUEUED`、清 cancelled/paused 标记、去重入队并 kick；`LinNasApp.onCreate` 起 `transfer-restore` 线程调用它（与 `UploadService.restore()` 并列）。`resume()` 放宽到也接受 `ST_QUEUED` / `ST_RUNNING`（进程被杀后 DB 残留状态可直接「继续」）。判定抽成纯函数 `restorePlan` / `canResume`。
- **测试**：新增 `TransferRestoreTest` 3 例（只重建 running/queued 两类、空列表全终态返回空、canResume 状态集），`P2RegressionTest` 加「进程被杀后下载队列在应用启动时重建」源码守卫；Android 全量单测 993 例 0 失败。
- **发版**：已发 `release/linNasPro-2.4.82-release.apk`（7,729,187 字节，`versionCode` 293，sha256 `adb1dcb9fea09c251884cf1cf58290a5ee634ed0e53fde75b7c2e27feaf68fe1`，App 内「检查更新」可发现）。

## 服务端 1.18.96（2026-12-15）P1-2 读取类接口统一守卫：`resolveReadable` 收口 excluded / inTrash

- **P1-2 后补媒体/辅助读接口守卫缺失**：`server/media.go` 的 `handleThumb` / `handleVideoFrame` / `handleStream`（转码分支）、`server/subtitle.go` 的 `handleSubtitleList` / `handleSubtitleContent` 只查 `inVault`，缺 `excluded` + `inTrash`——被 Exclude 的目录与回收站内容可被任意登录用户读到；`server/info.go` 的 `handleInfo` 与 `server/size.go` 的 `handleSize` 有 `inVault` + `excluded` 但缺 `inTrash`。
- **统一入口**：`server/api.go` 新增 `(s *Server) resolveReadable(vp string) (*Library, string, int, string)`：`cfg.Resolve` → `inVault` → `excluded` → `inTrash` 三守卫（与 handleRaw 的准入一致），`status == 0` 才通过。上述 7 个 handler 全部改走它。
- **测试**：新增 `server/readable_guard_test.go`（4 处缺双守卫 handler 的 excluded / inTrash 403 断言；info / size 的 excluded / inTrash 403；`resolveReadable` 直接分层；正常路径仍 200）；`go vet` / `go test ./...` 全绿。
- **发版**：已发 `release/linNasPro-server-1.18.96-windows-amd64.exe`（18,091,520 字节，subsystem=2，sha256 `1ebd33c52e910496e3cdd534d335b6766d1781748e15aa647151cf1eee06486d`）。本轮无用户可见功能变化，Android 与 Web 均无功能改动，不递增 Android `versionCode`、不改 Web 版本号。

## 服务端 1.18.95（2026-12-15）P1-1 分享页 XSS 收口 + P1-3 shareAbs 真实路径复核

- **P1-1 分享页存储型 XSS**：`server/security.go` 的 `esc()` 只替换 `[&<>"]`，**不转义单引号**——目录分享的 `?p=` 被 `renderDir` 直接拼进 `onclick="load('…')"` 的 JS 字符串字面量（`up` 完全未转义），构造含 `'` 的链接即可注入任意 JS（该页与 NAS 同源，可读 localStorage token）。修复：`esc()` 增补 `'`→`&#39;`；「上一级」与目录项全面改 `data-open` 事件委托（不再在 HTML 属性里拼 JS 字面量），`up` 也过 `esc()`；`handleSharePage` 下发一次性 nonce 的 CSP（`sharePageCSP`：`default-src 'none'; script-src 'nonce-…'; style-src 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'self'`），`<script nonce="__NONCE__">`。
- **P1-3 分享 `?p=` 补真实路径复核 + 保险箱**：`shareAbs` 目录分支用 `realPathInRoot(abs, full)`（`verifyRealPath` 重构出的返回真实路径版）复核真实路径仍在分享根内，并按真实路径再判一遍 `excluded` / `inTrash` / `inVault`；非目录分支补 `s.inVault(abs)`。`?p=.linNasVault/...` 与 junction / 符号链接越界均被拒。
- **测试**：新增 `server/share_page_xss_test.go`（CSP nonce + esc 单引号/事件委托断言）、`server/share_abs_guard_test.go`（保险箱直读、junction 越界、经链接指向 Exclude/保险箱、非目录文件分享在保险箱里均被拒、正常路径放行）；`go vet` / `go test ./...` 全绿。
- **发版**：已发 `release/linNasPro-server-1.18.95-windows-amd64.exe`（18,093,056 字节，subsystem=2，sha256 `1e3aaf19064e59d148fb2f3f1e8c9b5f0c8ccf4c5d6a8a19850c3b9e4b5bf636`）。本轮无用户可见功能变化，Android 与 Web 均无功能改动，不递增 Android `versionCode`、不改 Web 版本号。

## 服务端 1.18.94（2026-12-15）P0-3 孤立 `.part` 清理收口：活跃上传白名单 · 回收站/保险箱子树跳过 · 不再硬删改走回收站

- **根因**：`cleanOrphanParts`（`server/housekeeping.go`）每 6 小时遍历所有存储库根目录，只要扩展名为 `.part` 且 mtime 早于 7 天就 `os.Remove` 硬删——**不核对是否属于活跃 uploadSession，也不排除 `.linNasTrash` / `.linNasVault`**。用户库里真实存在的 `xxx.part`（其他下载工具半成品、自有文件）7 天后被静默永久删除；耗时超 7 天的慢速大文件上传 `.part` 同样被删，complete 报「临时文件丢失」。
- **活跃上传白名单**：`server/upload.go` 新增 `uploadSessionStore.activePartPaths()`（RLock 快照，`DestAbs+".part"` 小写归一化）；`cleanOrphanParts` 每轮清理前取快照，命中的 `.part` 不论 mtime 多旧一律保留。
- **回收站 / 保险箱子树整棵跳过**：目录回调里 `withinRoot` 命中 `trashDirForLib(lib)` 的回收站目录或 `vaultDirsAll()` 的任一保险箱目录即 `filepath.SkipDir`——回收站有自己的保留天数清理，保险箱文件不可移动。
- **不再硬删**：命中文件改 `s.moveToTrash(&lib, path)` 进回收站（可恢复），并写审计（User=system，Action=清理孤立临时文件）；遍历改按下标取 `lib := s.cfg.Libraries[i]`。
- **测试**：`server/housekeeping_test.go` 新增 `TestCleanOrphanPartsSkipsActiveUploadParts`、`TestCleanOrphanPartsSkipsTrashAndVault`，旧测试补「进回收站而非硬删」断言；`go vet` / `go test ./...` 全绿。
- **发版**：已发 `release/linNasPro-server-1.18.94-windows-amd64.exe`（18,091,008 字节，subsystem=2，sha256 `5f4b6f3d7de114e5e743b5db9ffc3391083aa016f1270d96537fb7eb1b86f467`）。本轮无用户可见功能变化，Android 与 Web 均无功能改动，不递增 Android `versionCode`、不改 Web 版本号。

## Android 2.4.81（2026-12-15）离线缓存截断自愈：`localFileCached` 校验文件实际长度，坏缓存自动作废

- **2.4.80 后复验的新根因**：装了 2.4.80 后用户仍报「播放失败」——日志里 `/api/info` 之后没有任何 `/api/raw` 或 `/api/stream` 请求，说明播放器根本没走网络。`OfflineStore.localFileCached`（主线程热路径）只看 `isFile` 不核对长度：被截断/损坏的离线缓存仍被当成有效缓存，`prepareMedia` 直接把它当 `file://` 交给 ExoPlayer，Media3 的 Matroska 提取器在坏容器上直接 `ERROR_CODE_PARSING_CONTAINER_MALFORMED`，服务端一条请求都看不到。
- **修复**：`OfflineStore.localFileCached` 命中内存索引 `doneIndex` 后再比 `f.length() != size`（登记的 size）→ 不一致就当作无缓存返回 null（调用方回落服务端地址），并异步删掉坏文件；`localFilesCached` 复用同一路径。新增 `OfflineStoreCachedTest`（4 例，Robolectric）：长度一致才有效、截断被拒并清理、未知 vpath 返回 null、批量映射同样剔除截断文件。
- **测试**：Android 全量单测 **989 例** 0 失败（2.4.80 的 985 例 + 新增 4 例）。
- **发版**：已发 `release/linNasPro-2.4.81-release.apk`（7,729,187 字节，`versionCode` 292，sha256 `1526c20e39eeea9d2947d20cd8b500a2b68c4783969c76bed8a4e63f7382b18d`，App 内「检查更新」可发现）；2.4.80 的 APK 不含此修复。

## 服务端 1.18.93 / Android 2.4.80 / Web 2.5.58（2026-12-15）五处用户报告问题修复：AV1/mkv 转码黑屏 · Web 宽屏两侧大片空白 · 播放失败弹层正文不可见 · 离线横幅误报常驻 · 新建会话设备不显示别名

- **② Android 视频播放失败（AV1 mkv 转码黑屏）**：`server/transcode.go` 老实现拼 ffmpeg 命令时用 `-map 0:v?`（「不带编号的 v 选择器」）配 `-map 0:s?`，**一旦映射了任何流，ffmpeg 的自动流选择就被关闭**，而 `0:v` 会把 mkv 里排在流表最前面的 attached_pic 封面图当成「主视频」——真实视频轨与音频轨全被丢弃，产出**只有字幕（mov_text + bin_data）没有画面**的 mp4，而 ffmpeg 退出码仍是 0，这个坏产物还被提升进转码缓存，之后每次秒开都播不了。另外源是 10-bit `yuv420p10le` 时走硬件编码也会失败。**修复**：新增 `probeSourceStreams()`（ffprobe 一次读出「真实视频轨像素格式（排除 attached_pic 封面）+ 有无音视频 + 各字幕轨编码」，按路径/大小/mtime 缓存）；`transcodeMapArgs()` 改用**大写 V 选择器** `-map 0:V:0?`（排除封面）+ `-map 0:a?` 带全部音轨（Android 支持切多音轨，不再丢）+ 只映射**文本字幕**轨（`textSubtitleCodec` 挡掉 PGS/DVD/DVB 位图字幕，mov_text 编不了它们），`-c:s mov_text`；新增 `transcodeOutputHasVideo()` **缓存前校验产物确实含视频轨**，ffmpeg 非零退出或产物无视频一律不进缓存并删除 `.part`；转码缓存键版本 v2→v3，旧坏缓存整体失效。新增 `server/transcode_map_test.go`（封面流不进映射/位图字幕被跳过/文本字幕带原始序号）与 `server/transcode_intact_test.go`（ffmpeg 失败不产缓存）。
- **④ Web 宽屏两侧大片空白**：`--page-max-fluid` 原为 `clamp(1120px, 84vw, 1600px)`，固定 1600px 上限让 2K/4K 屏两侧各空出两三百像素（`web/src/styles/tokens.css`、`design/tokens.json` `pageMaxFluid` 同步改为 `clamp(1280px, 96vw, 2560px)`）；只有超宽屏（>2560px）才留上限，行宽由各页自身的栅格/换行控制。`web/e2e/layout.spec.ts` 断言同步（1920 正文随视口放宽且左右居中、2560 两侧留白 ≤40px）。
- **① Android 播放失败弹层正文不可见**：`android/.../ui/player/PlayerSheets.kt` 的 `PlayerMessageSections` 正文原写死 `Color(0xB3FFFFFF)`（半透明白），浅色主题下在白玻璃上完全看不见；改走播放页配色 token `TextBody`（跟随深浅主题）。
- **③ Android「当前离线，正在显示缓存内容」横幅常驻**：`android/.../ui/offline/NetworkStatus.kt` 的 `recordSuccess()` 原先只清失败计数、不把 `online` 拉回 true——系统网络回调误报 `onLost`（Wi-Fi 切网、VPN 抢占等）后，横幅永久挂着。现在「任意请求拿到响应 = 链路真的通」，直接复位 `online = true`。新增 `NetworkStatusRecoveryTest`（响应即恢复在线）。
- **⑤ Web「新建会话」设备不显示别名**：设备管理里改过名后，`GET /api/space/peers` 列出的设备仍是消息表里的旧名（甚至 UA 派生的默认名）。`server/space_conversations.go` 新增 `applyPeerAliases()`：在 `handleSpacePeers` 输出前对所有账号的所有设备套用与 `applySpaceAliases` 同源的取值口径（**别名 > 设备管理里记录的最新客户端名 > 原值**，取不到保留原名）。新增 `TestSpacePeersUsesDeviceAlias` 回归。
- **测试**：服务端 `go test ./...` 全绿；Web Vitest **84 文件 / 655 例**全绿 + layout e2e 6 例通过；Android 全量单测 **985 例** 0 失败。
- **发版**：已发 `release/linNasPro-server-1.18.93-windows-amd64.exe`（18,088,448 字节，subsystem=2，sha256 `32b3058761ff0b70ef6692606ad3d0ec72b7f620ef72a0d5e590195e01dcc457`）与 `release/linNasPro-2.4.80-release.apk`（`versionCode` 291，App 内「检查更新」可通过 `release/android-version.json` 发现新版本）。

## 服务端 1.18.92 / Android 2.4.79 / Web 2.5.57（2026-12-15）P0 配置并发写收口：SaveConfig 随机临时名 + 启动清理残件 · 五处裸写 handler 补锁 · 并发回归用例

- **根因**：`SaveConfig()` 把 JSON 写到**固定名** `config.json.tmp` 再 rename，自身无锁；同时 `settings.go`（约 30 处裸写 `s.cfg.X`）、`wol.go`、`fsops.go`、`vault.go`、`media_hide.go` 五个写 handler 全程不持 `cfgMu`。管理员在设置页保存的同时另一请求加/删库、改库路径、建保险箱或加 WoL 主机，两个 goroutine 会**同时 O_TRUNC 同一个 tmp 并各自 rename**，可能把半写文件提升为 `config.json`——存储库列表、端口、口令签发时间丢失。这是配置命门（审查报告 P0-2 + 复审新增 N-S-2）。
- **SaveConfig 随机临时名（N-S-2 主修）**：`server/config_store.go` 的 `SaveConfig()` 改用 `os.CreateTemp(c.DataDir, configFileName+"-*.tmp")`（文件名互不覆盖，两个并发保存者再也不会互相踩同一个 tmp），落盘后 `Chmod(0o600)` + Sync + rename；新增 `startupCleanupConfigTmp(dataDir)`——启动时清理 `config.json-*.tmp` 残件（跳过目录与 1 分钟内新建的，防误删别的进程正在写的），`server/main.go` 在 LoadConfig 后调用。
- **五处裸写点补锁（写-写序列化）**：`handleSettingsUpdate`（readJSON 后整段持锁，含 Port/Tray/Token/TokenSetAt 等全部字段改写）、`handleWolAdd` / `handleWolDelete`（append/keep + SaveConfig 段）、`handleLibUpdate`（LibraryByID 拿指针后整段持锁，锁住 Path/Name/ReadOnly/Enabled/Exclude/MediaHide 裸写）、`handleMediaHide`（Resolve 拿 lib 指针后持锁）、`handleVaultSetup`（VaultDir 写入 + vaultRoot 同步 + SaveConfig 整段持锁，SaveConfig 失败从吞错 `_ =` 改为 500）。`api.go` 的 cfgMu 注释同步改为「保护 cfg 所有可变字段」。
- **新增并发回归用例 `server/config_write_race_test.go`（3 例）**：五类写 handler ×12 轮并发 + 裸 SaveConfig 并发后 config.json 仍是完整 JSON 且字段无撕裂值；两个 Config 同 DataDir 并发 SaveConfig 后产物必须是某一方的完整内容（随机临时名不互踩）；并发 vault setup ×20 + lib update ×20 后库列表不丢。`go vet` + 全部 3 例通过。
- **发版**：已发 `release/linNasPro-server-1.18.92-windows-amd64.exe`（18,082,816 字节，subsystem=2，sha256 `77802d551107b9bfa6aef73364213fcb4283bb054b193261e82cca21098d2a50`）。
- 本轮无用户可见功能变化，Android 与 Web 均无功能改动，不递增 Android `versionCode`、不改 Web 版本号。

## 服务端 1.18.91 / Android 2.4.79 / Web 2.5.57（2026-12-14）跨平台构建修复：Windows 专有符号隔离到平台文件 · 新增源文本护栏挡住回退 · CI 先产出 Linux 二进制

- **根因：CI 的 Linux 构建一直是坏的**。`go-race` job 跑在 ubuntu，但服务端代码里有三处 Windows 专有符号**没有 build tag**——`syscall.NewLazyDLL`（Win32 DLL 调用）、`syscall.UTF16PtrFromString`（UTF-16 路径转换）、`syscall.SysProcAttr{HideWindow:...}`（隐藏控制台窗口）。`GOOS=linux go build` 直接编译失败，只是因为该 job 先跑 `go test -race` 而这步更早暴露问题，所以一直没被单独发现。Windows 用户不受影响（目标平台就是 Windows），但这条路径让**服务端无法交叉编译、无法在 Linux 上跑单测**，也让「服务端单测必须在 Windows 与 Linux 都能过」这条约定事实上落不了地。
- **平台差异落到平台文件**（新增 8 个文件）：`server/win32_windows.go`（`//go:build windows`，`modkernel32 = syscall.NewLazyDLL("kernel32.dll")`）；`server/disks_windows.go`（`GetDiskFreeSpaceExW` 探测磁盘余量）与 `server/disks_unix.go`（`//go:build linux || darwin`，`unix.Statfs` 探测）与 `server/disks_other.go`（其他平台回退「不支持探测」）；`server/fsops_windows.go`（`GetLogicalDrives` + `GetDriveTypeW` 枚举盘符，2=可移动/3=固定/4=网络/5=光驱/6=内存盘，跳过光驱与未知类型，带 freeMB/totalMB）与 `server/fsops_other.go`（非 Windows 返回空列表）；`server/realpath_other.go`（`//go:build !windows`，`finalPath` 用 `filepath.EvalSymlinks`，`isReparsePath` 恒 false，`isLinkOrReparse` 按 `ModeSymlink` 判断——保留 `errors.Is(err, os.ErrNotExist)` 语义，因为 `resolveRealPath` 依赖它）；既有 `server/realpath_windows.go` 补上显式 `//go:build windows` tag（原先靠隐式文件名约定，容易被误改）。
- **`server/disks.go` / `server/fsops.go` / `server/hotspot.go` 去 Windows 化**：前两者删掉 syscall / unsafe import 与内联的 Win32 代码，只保留业务逻辑并把平台能力转成同名符号调用；`hotspot.go` 两处隐藏控制台的写法统一改成 `cmd.SysProcAttr = hiddenProcAttr()`（复用既有平台封装的 `hiddenProcAttr()`，`tray_windows.go` 返回 `HideWindow + 0x08000000`，`tray_other.go` 返回 nil），不再各自拼 syscall 结构体。
- **新增源文本护栏 `server/platform_guard_test.go`（2 例）**：`TestWindowsOnlySymbolsArePlatformScoped` 扫 `server/*.go`（跳过 `_test.go`），任何文件只要出现 `syscall.NewLazyDLL` / `syscall.UTF16PtrFromString` / `syscall.UTF16ToString` / `syscall.GetFileAttributes` / `syscall.SysProcAttr{` / `golang.org/x/sys/windows` 任一符号，**必须**带 `//go:build windows` 约束或 `_windows.go` 后缀，否则测试失败并指明文件与符号——「Linux 构建会因此编译失败」；`TestPlatformStubFilesAreComplete` 逐平台核对桩文件符号齐全（diskUsage / logicalDrives / finalPath+isReparsePath+isLinkOrReparse / modkernel32 / tlsTrustSupported+tlsTrustInstall+tlsTrustStoreName / hiddenProcAttr / hideVaultPath），防止平台文件被删成半个实现。
- **CI `go-race` job 前置 Linux 构建**：在 `go test -race ./...` 之前加一步 `go build -trimpath -ldflags "-s -w" -o linNasPro-server-linux-amd64 .`——Linux 构建坏掉时不必等 race 跑完才发现。
- **验证**：`GOOS=linux GOARCH=amd64 go build` / `go vet ./...` / `go test -c` 全部 exit 0；`GOOS=darwin GOARCH=amd64 go build` exit 0；Windows `go build` exit 0；Windows `go test ./...` 全绿（`ok linNasPro 37.524s`）。护栏做过**反向验证**：临时写入一个含 `syscall.NewLazyDLL` 且无 build tag 的探针文件，护栏如期失败并报出「zz_guard_probe.go 使用了 Windows 专有符号 [syscall.NewLazyDLL],但没有 //go:build windows 约束(文件名前缀 _windows.go 也算);Linux 构建会因此编译失败」，探针已删除。
- 本轮无用户可见功能变化，Android 与 Web 均无功能改动，不递增 Android `versionCode`、不改 Web 版本号。
- **产物**：已发 `release/linNasPro-server-1.18.91-windows-amd64.exe`（18,051,072 字节，subsystem=2，sha256 `06d6b65c60c992b1d5bed6ea29b2c305feead9e757499cc07106fb2e3c0c259e`）。

## 服务端 1.18.90 / Android 2.4.79 / Web 2.5.57（2026-12-14）浏览器 HTTPS 证书信任引导：一键下载证书 · 管理员一键装进本机信任库 · 按浏览器所在平台给手动步骤

- **新增 `GET /api/server/tls/cert`（公开）**：下发自签证书 PEM，`Content-Type: application/x-pem-file` + `Content-Disposition: attachment; filename="linnaspro-server.crt"`。**免登录**——用户还没装证书时浏览器就把 HTTPS 页面拦了，这时候让他能拿到证书才是关键；证书是公开信息（就贴在 HTTPS 端点上），不含私钥。证书路径与签发路径抽成同一个 `tlsCertPath(dataDir)`，保证「签发」和「下发/安装」永远指向同一个文件。
- **新增 `POST /api/server/tls/trust`（仅管理员）**：让服务端把证书装进**跑服务端这台电脑**的信任库。Windows 上执行 `certutil -user -addstore Root <certPath>`（30 秒超时、隐藏控制台窗口），装进**当前用户**的受信任根证书库；返回 `{ok, supported, store, output, message, steps}`。`ok=false` + `supported=false` = 这台机器不支持自动安装（按 `steps` 手动来）；`ok=false` + `supported=true` = 支持但执行失败，`message` 里带 certutil 的**原始输出**（certutil 失败时照样返回 exit 0，失败信息只在 stdout，所以必须把它带出来，否则用户只看到一句「安装失败」无从下手）。非 Windows 构建不支持自动安装，回退人工步骤。**装信任库是系统级操作，路由登记为 `accessAdmin`**；证书下载则登记为 `accessPublic`。
- **平台专属代码隔离**：新增 `server/tls_trust_windows.go`（`//go:build windows`）与 `server/tls_trust_other.go`（`//go:build !windows`），平台差异只落在 `tlsTrustSupported()` / `tlsTrustInstall()` / `tlsTrustStoreName` 三个符号上——Linux 的 go-race job 不会因为 Windows API 而挂。
- **Web 端「证书信任引导」卡片**（设置 → HTTPS/TLS）：「下载证书」按钮（`<a download>` 直接取公开接口，不需要带 `X-Token`）+「信任到本机」按钮（仅管理员可见；非管理员显示「请联系管理员在服务器电脑上操作」）。执行结果分三种呈现：成功（绿字，带装入的信任库名）、执行失败（红字，带失败原因）、平台不支持（按提示走手动步骤）。
- **手动步骤按「浏览器所在那台机器」给**：新增 `web/src/lib/tlsGuide.ts`——`detectPlatform(ua)` 先排 Android / iOS（UA 里也含 Linux、iOS 各浏览器 UA 形如 `CriOS/FxiOS`），再排 Windows / macOS / Linux；`trustSteps(platform)` 给 Windows（双击 → 安装证书 → 受信任的根证书颁发机构）、macOS（钥匙串 → 始终信任）、Linux（`/usr/local/share/ca-certificates` + `update-ca-certificates`）、Android（设置 → 安全 → 加密与凭据 → 安装证书 → CA 证书）、iOS（描述文件 + 证书信任设置 → 完全信任）各一套中文步骤。**服务端返回的 steps 描述的是「跑服务端那台电脑」，浏览器很可能在手机或另一台 PC 上**，所以前端优先用本地平台的步骤，本地没有时才回退服务端的 steps。
- **文档**：`docs/TLS.md` §六「浏览器访问」重写为「浏览器访问（信任引导）」——Web 设置页推荐路径、等价的手动做法、两个接口的权限与返回结构，并写清「信任到本机」只在跑服务端的那台电脑上有意义。
- **测试**：服务端 `go vet` 干净 + `go test ./...` 全绿（新增 `server/tls_trust_test.go` 9 例：证书路径与签发一致、cert 接口下发 PEM 且**不含 PRIVATE KEY**、证书缺失 404、无数据目录 404、非支持平台回退步骤、证书缺失时 trust 404、手动步骤含「受信任的根证书颁发机构」且不含 token/password 字样、平台支持度与实现一致、失败时保留原始输出）；Web Vitest **84 文件 / 655 例**全绿（新增 `web/src/lib/tlsGuide.test.ts`）+ `npm run lint` 干净。路由棘轮（`route_test.go`）与三端路径契约（`api_contract_test.go`）均通过——新路径已登记进 `apiRoutes` / `publicPaths` / 设备门禁白名单 / 审计动作表。
- Android 本轮无功能改动，不递增 `versionCode`。
- **产物**：已发 `release/linNasPro-server-1.18.90-windows-amd64.exe`（18,051,072 字节，subsystem=2，sha256 `da5565af8818b6904096d46063ad49501be9f8231c14fcab835dbfd1c9c0b8b1`）。

## 服务端 1.18.89 / Android 2.4.79 / Web 2.5.56（2026-12-14）P1 样式批量：字号/阴影/圆角/命中区全部归并到 token · 断点收敛三档 · 补齐样式棘轮护栏

- **字号归并到 `--fs-*`（90 处 → 0）**：全站写死的 `font-size: Npx` 全部改成 `var(--fs-*)`（11→`--fs-xs`、12→`--fs-caption`、13→`--fs-sm`、15→`--fs-md`、17/18→`--fs-lg`、24→`--fs-2xl`、36/40→`--fs-display`、10→`--fs-micro`）。新令牌 `fs-micro`（10px）补进 `design/tokens.json` 的 `webStatic.type`，compact/large 两档同步。`grep -rn "font-size:\s*[0-9]+px" web/src` 现在 **0 命中**。
- **阴影归并到 `--sh-*`（82 处 → 0）**：写死 `rgba()` 的 `box-shadow` / `text-shadow` 全部改用 `var(--sh-*)`。新增两类令牌：**几何型** `webStatic.shadow`（`ink-1…ink-5`、`ink-hair/lift/tight/up/float/wide/panel/drop/deep/stack`、`hl-top/soft/strong/ring/ring-soft`、`ring-neutral/mint/amber`、`text-strong/soft`、`disc`）与**主题型** `webStatic.themeShadow`（`ring-primary` / `ring-primary-strong` / `ring-primary-inset` / `ring-success` / `glow-soft/mid/strong/spot`）。设计取舍：**阴影色固定为暗色 `#0B1220`、不随主题 ink 走**——浅色主题同样需要可见投影，跟主题走会让浅色界面丢投影；`themeShadow` 用「几何 + 主题色 + 固定 alpha」而不是 `color-mix()`，这样旧浏览器也拿得到正确的焦点环。生成器 `scripts/gen-tokens.mjs` 新增 `rgba(hex, alpha)` 与 `themeShadowVars()`，逐主题写进各自的 `[data-theme]` 块。**7 处把 `--l-ink` 当阴影色用的错误同时修掉**（`--l-ink` 在浅色主题是浅底色，当阴影色等于阴影看不见）：MiniPlayer / SelectionBar / ComboView / MusicView / PairView / VaultView×2。**保留不动**：AggScopeView 与 ComboView 的 `inset 3px 0 0 …` 选中侧条（语义用法，不是投影）。
- **圆角归并到 `--radius-*`（离格 112 处 → 92 处归并，剩 20 处 ≤5px 语义小圆角）**：控件级 6~10px→`--radius-sm`、11/12px→`--radius-md`、14/16/18px→`--radius-lg`、20px→`--radius-xl`、999px→`--radius-pill`；新增 `radius-xs`（4px）。**刻意保留 ≤5px 的语义小圆角**：进度条 2px、圆点 2px、EQ 条 1/2px、搜索高亮 mark 3px、徽标 5px、主题条 2px——这些是「形状」而不是「容器圆角」，归并后会变成胶囊。
- **35 个幽灵 token 清零**：`--l-accent` / `--l-bg` / `--l-text-2` / `--l-text-3` / `--l-muted` / `--l-rose` / `--l-red` / `--l-warning` / `--l-primary-weak` / `--l-ink-2` / `--l-line` / `--l-accent-soft` / `--ln-border` / `--ln-surface` / `--ln-text` / `--ln-primary` / `--r-md` / `--r-sm` / `--surface` / `--surface-2` / `--text` / `--text-2` / `--text-3` / `--line` / `--accent` / `--danger` / `--warn` / `--font-mono` / `--ring` / `--fs-body` / `--selbar-gap` 等 31 个从未定义的变量（用了就回退成无效值）全部映射到既有语义 token（`--l-surface` / `--l-surface-high` / `--l-text` / `--l-text-dim` / `--l-outline` / `--l-primary` / `--l-danger` / `--l-amber` / `--radius-md` / `--radius-sm`）。审计脚本复核后**未定义变量剩 0 个**（仅 `--mx` / `--my` 是登录页运行时注入的鼠标跟随光晕，已在护栏白名单里）。
- **断点收敛到三档**：原先散落 720 / 760 / 860 / 1180 / 1199 / 420 / 520 / 640 / 719 等 9 个离格视口断点，全部收敛到 **720 / 900 / 1200**（唯一例外是 `VaultView.vue` 的 `min-width:1440px` 宽屏增强档），容器查询另算（唯一保留 `559px`，因为容器宽度 ≠ 视口宽度）。`@media` 断点现状：**720px×46、900px×21、1200px×9、min-width:1440px×1**。注意 `SelectionBar.vue` 原先的 640px（收紧间距）与 719px（隐藏按钮文字）语义不同，合并到 720px 后行为按 720px 档执行。
- **命中区三档化（`--touch-target` / `--icon-hit` / `--icon-hit-sm`）**：约 40 处写死的 28~50px 可点击控件尺寸改用令牌（现引用量 `--touch-target` 48 处、`--icon-hit` 45 处）；紧凑内联小按钮（22~26px）与纯布局尺寸（菜单宽 168px、面板高 300px 等）**刻意不动**。新增 `icon-hit`（40px）/ `icon-hit-sm`（32px）两档，`btn-h-sm`（36px）补进 `sizes`（compact 32 / large 40）。
- **修「大」档对密集工具条失效（N-37）**：`LnBtn.vue` 的 `.ln-btn--sm` 写死 `min-height: 36px`，不跟随 `--btn-h-sm` 档位走——在 large 档下小按钮仍是 36px，compact 档反而比默认矮。改为 `min-height: var(--btn-h-sm)`。
- **宽屏上限改为流体（`--page-max-fluid`）**：`pageMax` 固定 1280px 改为 `clamp(1120px, 84vw, 1600px)`，1920 宽屏下内容不再被压在 1280px 留出大片空白；`AppLayout.vue` 与 `web/e2e/layout.spec.ts` 同步（1920 断言上限改 1601）。
- **新增样式棘轮护栏 `web/src/styleTokenGuard.test.ts`（7 例）**：字号不写死、阴影不写死颜色、控件级圆角不写死像素、`var()` 引用的变量都有定义、命中区存量只减不增（按文件白名单）、视口断点只用三档、容器断点在白名单内。机械迁移一次就会回退的面必须有棘轮锁住，否则下一轮新增又会漂移。
- **测试**：Web Vitest **83 文件 / 638 例**全绿（新增 `styleTokenGuard.test.ts` 7 例）+ `vue-tsc` 类型检查通过 + `npm run build` 通过；Playwright e2e 全量 **257 passed / 8 failed**，8 例经 `git stash` 在干净基线（`91626e20`）上复现为**同样的 8 例失败**，属既有失败、与本轮改动无关。Android 本轮无功能改动（`colors.xml` 仅注释文案同步，`ComposeTheme` 零 diff），不递增 `versionCode`。
- **产物**：`release/linNasPro-server-1.18.89-windows-amd64.exe`（18,034,176 字节，subsystem=2，sha256 `71d6f99b628a9449a96021f1ce03807a9719007b82ac821551b5ef97e3571f00`）。

## 服务端 1.18.88 / Android 2.4.79 / Web 2.5.55（2026-12-14）P0 安全收口：账号失效即拒 · 设备门禁改白名单 · 配对码限时 · 全局口令有寿命 · 上传水位不再静默放行 · 单文件上限接上默认值 · 向导跳过不吞错

- **账号查不到就放行（N-10）**：`server/security.go` 的 `userDisabled` 原先 `return u != nil && u.Disabled`——会话对应的账号被删除后（`u == nil`）反而判为「没被禁用」，于是旧会话继续可用。改为 **fail-closed**：查不到用户即视为不可用；`Get()` 在发现会话归属账号已不存在时删掉该会话并落盘，不再放行。新增 `userByID`（返回**值拷贝**，避免把 `a.users` 切片里的内部指针交出去造成数据竞争）与 `resolveSessionIdentity`（配对换会话时以用户表当前状态为准）。
- **设备门禁从黑名单改白名单（N-11）**：`server/devices.go` 原先是「默认放行、列出例外」的写法，新增例外时容易漏。改为**默认拒绝、按显式白名单放行**：`deviceGateExemptPatterns` 逐条登记公开路径（`/api/health`、`/api/auth/*`、`/api/setup/status`、`/api/app/version`、`/api/server/tls`、`/api/pair*`、`/api/share*`、`/api/inbox*`、`/api/discover*`），`deviceGateMatch` 按 `/` 分段匹配（`{x}` 匹配任意单段），`deviceGateReservedSegments` 保留 `/api/inbox/archive`、`/api/inbox/discard` 这类需要单独判定的子路径。`server/route_test.go` 加棘轮测试 `TestPublicPathsAreDeviceGateExempt`，公开路由漏登记即失败。
- **配对码不再当长期凭据（N-07）**：老 App 会把二维码里的配对码直接当会话 token 用——那串码可能出现在截图、聊天记录或旁路日志里，等于发了一把不会过期的万能钥匙。现在「配对码升级成会话」时打上 `Adopted` 标记（`Session.Adopted`），并给它一条**硬性绝对寿命 `adoptedSessionTTL = 24h`**（即使管理员把会话绝对上限调成 0 也照常作废）；`server/pair.go` 的 `/api/pair/claim` 在签发前先核实签发者身份，账号已删或已停用则 401 并写审计。
- **全局访问口令有了寿命（N-08）**：`Config.Token` 这把「万能钥匙」历史上永不过期，`config.json` 也没有签发时刻。现在新增 `Config.TokenSetAt`（落盘键 `tokenSetAt`）与 `globalTokenMaxAge = 90 天`：`/api/settings` 改口令时打上签发时刻，`/api/settings` 回读时下发 `tokenSetAt / tokenExpiresAt / tokenExpired`；**HTTP 与 WebDAV 两条入口**（含 WebDAV 的 `username=token` BasicAuth 分支）在口令超期后一律 401 `global_token_expired`。老配置升级时按「升级这一刻」当作签发时刻（既不当场踢人，也不让泄露的钥匙永远不过期），用户改一次口令即换新钥匙。Web 设置页「账号与安全」新增「口令签发时间 / 口令有效期至」，过期会红字提示「已过期，请重新设置」。
- **上传不再在磁盘水位探测失败时静默放行（N-09）**：`server/upload.go` 的上传初始化原本写成 `if free, _, derr := diskUsage(dirAbs); derr == nil && free < 校验值`——探测失败就当没这回事直接放行，等于把「盘要满了」的判断整个跳过。现在探测失败改为 **503「无法读取目标磁盘剩余空间，请检查磁盘是否在线后重试」**，空间不足仍返回 400 并给出可用/所需 MB。`server/disks.go` 增加 `diskUsageFn` 变量作为可替换入口，便于测试注入。
- **单文件上限接上默认值（N-34）**：`MaxFileMB` 之前只有机制没有默认值。**新装默认 10 GB**（`defaultMaxFileMB = 10240`），**老配置升级按 0（不限制）解释**（避免老用户突然传不上去几十 GB 的大文件），显式值原样保留、负值归 0。Web 设置页新增「全局单文件上限(MB)」输入项（0 = 不限制），上传初始化与落盘复核都会校验。
- **Web 向导「跳过」不再吞错（N-06）**：`web/src/features/setup/` 新增 `setupSkip.ts`（区分「连不上服务端」与「跳过失败，请稍后重试」两类文案）与 `useSetupSkip.ts`（失败时不跳转、显示内联红条 + toast，成功才进总览），`SetupWizard.vue` 改为消费这两个模块；新增 `setupWizard.test.ts` 10 例。
- **测试**：服务端 `go vet ./...` 干净 + `go test ./...` 全绿；新增 `server/p0_hardening_test.go`（13 例：账号查不到即拒 / 账号被删后 HTTP 拒绝 / 配对会话 24h 硬寿命 / 普通会话不受影响 / 口令超期 401 / 有效期内仍可用 / 老配置不被误杀 / 改口令打戳 / 老配置迁移打戳 / 未设口令不打戳 / 磁盘探测失败 503 / 正常上传放行 / 空间不足 400）、`server/config_max_file_test.go`（4 例）、`server/devices_test.go`（白名单匹配）、`server/paircode_test.go`（配对换会话 + 签发者失效 401）；Web Vitest **82 文件 / 631 例**全绿 + `vue-tsc` 类型检查通过 + `npm run build` 通过；Playwright e2e 改动相关范围 27 例全绿（全量 257 passed / 8 failed 的 8 例已用 `git stash` 在干净基线上复现为同样失败，属既有失败、与本次改动无关）。Android 本轮无改动。

## 服务端 1.18.87 / Android 2.4.79 / Web 2.5.54（2026-12-14）Android 通知中心与首启向导 · 服务端通知全类型已读 · 冷启动/首帧埋点与首屏缩略图预取 · 弹层对比度修复

- **服务端通知中心增强**：新增 `DataDir/notifications.json` 持久化已读标记（`{acked:{"<id>":unix}}`，≤500 条按时间裁剪、`.tmp`→`os.Rename` 原子替换、0600、启动加载）；新增 `POST /api/notifications/ack {ids?|all?}`（accessUser，返回 `{ok,unread}`），`/api/alerts/ack` 原行为不变；`GET /api/notifications` 支持 `type=disk|index|backup|upload|system`（逗号多选）、`unread=1`、`limit`（默认 100、上限 200），`items` 补 `acked`/`time`；未读口径改为全类型（未 acked 且 `level∈warn,error` 或 `active`），`active` 优先、组内按时间倒序。新增 `server/notifications_test.go` 6 组（单条/全部 ack、类型过滤、`unread=1`、limit 截断、持久化重载、未知 id 忽略、原子写校验）。
- **Android 通知中心**：新增 `NotificationCenterActivity`（+ `ui/notify/NotificationLogic.kt`、`ui/notify/NotificationScreens.kt`、`ClientNotify.kt`），接 `GET /api/notifications`：全部/未读/磁盘/索引/备份/上传 筛选胶囊、类型图标、未读点、`active=false` 置灰标「已恢复」、相对时间、「全部已读」与单条「标记已读」（`POST /api/notifications/ack`，失败降级本地已读 + Snackbar）、`link` 跳转（`/storage`→存储页、`/settings`→我的、`/devices`→设备、`/search`、`/browse` 忽略）；「我的」新增「通知中心」入口（原「告警」保留）。
- **Android 首次启动向导**：新增 `OnboardActivity`（+ `ui/onboard/OnboardLogic.kt`、`OnboardScreens.kt`），4 步——①存储库（空则去添加）②账号（去改密码）③连接手机（配对码/二维码）④完成（访问方式 / 备份）；登录后未 onboarded 自动进一次、可跳过，状态写 `Prefs.onboarded`（`onboarded_done`），「我的 → 新手引导」可重看。
- **Android 性能可观测性**：新增 `StartupTrace`（`Process.getStartUptimeMillis()` → 首帧 `OnPreDraw`，最近 20 条存 Prefs `startup_traces`，阈值 冷启动<1200ms / 热启动<700ms，安全中心底部展示「最近一次冷启动」并可清空）、`PlaybackStats`（`prepare→onRenderedFirstFrame` 毫秒、20 条、`<500 / 500–1500 / >1500` 分档、路径经 `SecurityRedact`）、`ui/ThumbPrefetch.kt`（目录首次加载后为前 12 张图片以 96dp 预热 Coil 内存缓存，换目录清空、幂等）。
- **Android 弹层对比度修复**：新增 `ui/theme/Contrast.kt`（WCAG `relativeLuminance` / `contrastRatio` / `compositeOver` / `contrastVerdict`，正文 4.5、辅助 3.0）+ `ContrastTest` 8 例（十主题关键配对断言）；`LinNasComponents` 的 `LinAlertDialog` 正文与 `ConfirmDialog`/`InfoDialog` 由次要色 `textDim` 改主文字色 `text`，弹层正文对比度 5.06–6.85 → 13.25–15.75（深/浅十主题）。
- **测试**：服务端 `go vet` 干净 + `go test ./...` 全绿；Android 全量单测 **981 例** 0 失败（新增 `NotificationLogicTest` 7、`OnboardLogicTest` 5、`OnboardParseTest` 2、`StartupTraceTest` 4、`PlaybackStatsTest` 3、`ThumbPrefetchTest` 3、`ContrastTest` 8）；Web 本轮无改动（仍 2.5.54 / 612 例基线）。



## 服务端 1.18.86 / Android 2.4.78 / Web 2.5.54（2026-12-13）性能与可靠性：目录统计走索引 · 概览增量 · 宽查询批量 stat · 配对协程回收 · 备份自动演练 · 空间附件缩略图与文件视图 · 压缩包重复归档与按需解压 · 离线提示与缓存

- **目录体积查询走索引**：`server/dirstats.go` 新增 `dirStatsFromIndex`（按 `lib_id` + 虚拟路径前缀 `path >= base+"/" AND path < base+"0"` 做三条 `SUM(CASE …)`），索引未就绪或超出新鲜窗口时回落 `dirStatsWalk`（跳过排除目录、回收站、保险箱、`.part` 等）；同一份 2 万文件 / 200 目录、索引已热时目录统计 29.17ms→8.49ms（3.4×）。
- **概览增量**：新增 `server/index_agg.go`（`overviewAggCache` 按库与全局 kind 计数、dirty 库/类型失效、`fileCount` 兜底），`ScanAll/ReconcileAll/RemoveLibRows/RescanLib/UpdatePaths` 均接失效；`buildOverview` 改读缓存，热态 5.72ms→≈0。
- **宽查询批量 stat**：`server/api_index.go` 的 `filterHits` 改为「收集命中 → `batchLstat` 并发 32 → 顺序过滤」，500 命中从 17.45ms 降到 5.28ms（3.3×），结果顺序与过滤语义不变。
- **配对发现协程不再泄漏**：`startDiscovery` 增加 `sync.WaitGroup`，`stop` 里关闭 done/连接后 `wg.Wait()`，反复启停不再累积 goroutine；新增 `discoveryActive` 原子诊断计数与 `TestStartDiscoveryNoLeakAcrossCycles`。
- **备份定期自动演练**：新增 `Config.BackupDrillDays`（0–30，0=关闭，默认关闭），调度器每 5 分钟检查 `drillDue(now)`，到点用注入的校验函数跑一次恢复演练并记录 `lastDrill*`；失败发 `backup:drill-failed` 警告、成功后 1 小时内发一次 `backup:drill-ok`；`/api/system/backup/status` 增加 `drillDays/drillRunning/lastDrill/lastDrillAt/lastDrillOK/lastDrillError/nextDrillAt`。
- **对话空间附件缩略图与文件视图**：新增 `GET /api/space/attachment/thumb?id=&exp=&sig=&w=`（图片缩放、视频经 ffmpeg 取首帧，文档/音频/压缩包返 404 由前端回落类型图标；带 ETag/缓存头、`generateThumbOnce` 单飞、不写下载审计）；消息附件新增 `thumbUrl`。Web `SpaceView` 与 Android `SpaceMessageList` 均显示缩略图/视频 poster，双端新增「文件」聚合视图（按会话收集附件、分组、预览、下载/保存）。
- **压缩包重复归档 + 按需解压**：新增 `archiveFingerprint`（按排序后的条目路径/CRC/大小生成摘要，≤20000 条目、≤500MB），清理建议新增 `kind=duparc`（同一归档 ≥2 份，可回收=总和−最大）；`POST /api/zip/extract` 支持 `entries` 白名单（缺失条目返 400 并列出名称，空=全量，路径穿越与符号链接防护不变），Web 解压弹层可勾选并显示「解压选中 (N)」。
- **离线提示与缓存**：Web 新增 `lib/offlineState.ts`/`lib/offlineCache.ts`（LRU 30 键、总量 ≤6MB）与 `api/offline.ts` 全局横幅（恢复前先探测 `health` 再提示已恢复），文件浏览与聚合视图在网络级失败时回退缓存并标注「已缓存于 …」；Android 新增 `ui/OfflineState.kt`/`ui/offline/*` 与 `FileTabOffline`（内存 30 + 磁盘缓存），文件页显示离线横幅。
- **测试**：服务端 `go vet` 干净 + `go test ./...` 全绿（新增 `dirstats_index_test.go`、`overview_agg_test.go`、`api_index_wide_test.go`、`pair_discovery_test.go`、`backup_drill_test.go`、`archive_fingerprint_test.go`、`analysis_duparc_test.go`、`zip_selection_test.go`、`space_thumb_test.go`）；Web Vitest **612 例 / 80 文件** + `vue-tsc`；Android 全量单测 **949 例** 0 失败。

## 服务端 1.18.85 / Android 2.4.77 / Web 2.5.53（2026-12-13）修对话空间打不开 · 设备级会话 · 转发/批量删除/打包下载 · ZIP 校验重试 · 清理一键闭环

- **修「对话空间打不开」**：老库升级时 `spaceSchemaV2` 在补 `conv_id` 列之前就建索引，导致 `no such column: conv_id`，所有 `/api/space/*` 返回 503。改为先 `ensureSpaceMessageColumns` 再 `CREATE INDEX IF NOT EXISTS idx_space_msg_conv`；新增 `TestSpaceV2UpgradeFromRegisteredV1AddsConvID`（构造「schema_migrations 已登记 v1 但没有 conv_id」的老库），并用真实 `space.db` 副本实测 `status/conversations/peers` 正常。
- **设备级会话**：成员键 `dev:<accountKey>:<deviceID>`（`LastIndex(":")` 右拆），支持「同一账号下设备与设备」建会话；`GET /api/space/peers` 把当前设备补进 `Self.Devices`；`convLatest/convUnread/markRead/searchConv` 与消息/删除/转发按 `device_id` 过滤，非成员 403。
- **多选操作三件套**：`POST /api/space/messages/forward {fromConv,seqs,toConv}`（复制消息与附件文件、原消息保留、计配额、失败补偿）；`POST /api/space/messages/delete {seqs,conv}`（保留旧 `{seq}` 形状）；`POST /api/space/attachments/zip {conv,seqs}`（流式 zip、原名、重名加 `(1)`，不落盘）。Web 与 Android 多选工具条均加「转发 / 删除（二次确认）/ 下载（改走打包 zip）」。
- **ZIP 打包完整性校验 + 解压失败重试**：打包任务完成后 `task.meta` 记录 `sha256/entries/bytes/size`，默认重开 zip 流式校验条目数与 CRC，失败删产物并置 failed「打包校验失败: …」；解压任务失败可 `POST /api/zip/extract {"retryOf":"<失败任务id>"}` 重试（最多 3 次，重试前清理 `.part`/本次建出的目录），状态返回 `retries/maxRetries/error`。Web 文件行解压弹层在有失败时显示「重试 x/3」，任务中心「打包完整性」区块显示 SHA-256（可复制）、条目数、解压后总字节与 ZIP 大小。
- **存储清理建议一键闭环**：Web「清理建议」页签与 Android 建议卡支持勾选 / 全选 / 反选，底部汇总「已选 N 项 · 可回收 X」（大文件只计体积、不计可回收，UI 注明），二次确认后逐项移入回收站并刷新概览。
- **测试**：服务端 `go vet` 干净 + `go test ./...` 全绿（新增 `space_forward_zip_test.go` 6 例、`archive_verify_test.go` 6 例、`TestSpaceV2Upgrade*`）；Web Vitest **578 例 / 76 文件** + `vue-tsc`/`vite build` 通过；Android 全量单测 **937 例** 0 失败（新增 `SpaceBulkOpsExtTest` 7 例、`StorageSuggestModelTest` 5 例）。

## 服务端 1.18.84 / Android 2.4.76 / Web 2.5.52（2026-12-13）对话空间会话与群聊 · 附件签名与审计 · 存储清理建议

- **对话空间升级为「会话」模型**（服务端 `server/space_conversations.go`）：新增 `space_conversations / space_members / space_downloads / space_meta` 四张表，`space_messages` 增加 `conv_id`；**旧消息自动归入各自的「我的设备」会话**（`self:<accountKey>`，历史不丢）。接口：`GET/POST /api/space/conversations`、`POST .../update`、`.../leave`、`DELETE ?id=`、`GET /api/space/peers`（账号 + 设备候选）；`messages/read/status` 支持 `conv` 并做**服务端成员校验（非成员 403）**，`status` 新增 `unreadByConv`。单聊按成员集合幂等（`direct:<a|b>`），群聊 owner 可改名/增删成员/解散，成员可退出；单机模式（只有自己）创建会话返回 400 并给中文原因。
- **附件下载时效签名 + 审计**：列表/发送返回的 `attachment.url` 为 `/api/space/attachment?id=&exp=&sig=`（HMAC-SHA256，TTL 30 分钟，密钥首次随机生成存 `space_meta`）；过期或篡改 403，成功下载写 `space_downloads`（下载者/时间/IP/UA），`GET /api/space/downloads` 管理员看全量、普通用户只看自己。未带签名的旧链接仍按原逻辑放行，老版本 App 不会突然打不开。
- **发送限流**：每账号 60 秒最多 60 条，超限 `429` + `retryAfter`。
- **Web 对话空间**：会话侧栏分组「我的设备 / 单聊 / 群聊」+ 未读角标 + 新建会话（选账号自动带出其设备，群聊≥2 人、单聊恰 1 人、标题可选）+ 重命名/退出/删除；群聊消息显示「发送者 · 设备名」；消息多选新增「批量下载」（逐条下载并汇总成功/失败）；**复制图片按钮优先把图片本身写入剪贴板**（`ClipboardItem`），非安全上下文/无权限时回落复制链接并提示。纯逻辑在 `web/src/features/space/spaceModel.ts`（17 例）。
- **Android 对话空间**：标题点开会话弹层（我的设备置顶、未读副标题）、新建会话账号多选、会话设置（重命名/退出/删除）；群聊消息带发送者与设备名；多选「下载」按 seq 顺序批量落盘（Android 10+ MediaStore.Downloads，旧系统走 DownloadManager，逐条进度与失败汇总）；复制图片走 FileProvider content URI，失败回落链接；新增 `SpaceConversations.kt`、`SpaceBulkOps.kt`、`SpaceConversationFlows.kt` 与 10 例单测。
- **存储一键清理建议**：服务端新增只读 `GET /api/storage/suggestions?lib=`（`server/analysis_suggest.go`）：复用最近一次重复扫描缓存（按浪费体积 Top10）、≥500MB 大文件 Top10、≥100MB 且 730 天未改动 Top10，返回 `items[{kind,title,detail,bytes,count,paths}]` 与 `totalReclaimBytes`（只累计重复/陈旧，大文件不重复计入）；7 例单测。Web 存储页新增「清理建议」页签（可回收汇总、展开路径、查看文件、二次确认清理进回收站）；Android 存储页 `CleanupCard` 下新增建议卡（同口径，文案走 `strings_storage_suggest.xml`），6 例单测。
- **跨设备播放进度（BL-013）复验**：服务端 `playback.json` 按账号保存（已在备份清单），`/api/playback`、`/api/playback/recent` 与 Web `PlayerModal/audioController`、Android `PlayerProgressTranscode/PlayerPlaylistFlow` 读写链路完整，本轮双端复验通过，无缺口。
- 测试：服务端 `go vet` + `go test ./...` 全绿（新增 `TestSpaceConv*` 9 例、`analysis_suggest` 7 例）；Web Vitest **538 例** + `vue-tsc`/`vite build` 通过；Android 全量单测 **925 例** 绿（含 SpaceSplit/I18n/ColorToken/Typography 护栏）。

## 服务端 1.18.83 / Android 2.4.75 / Web 2.5.51（2026-12-13）Android 上传收集箱 · 分享访问明细审计

- **Android「上传收集箱」补齐完整管理**（服务端 M56 起就有接口，Android 端此前完全没有页面）：「我的」页安全组新增入口 → 收集箱列表（名称、目标目录、有效期剩余、已接收数、待审核文件数与体积、是否设密码）；新建表单走 `DirBrowserSheet` 选目标目录，可设有效期（1–8760 小时）、最多文件数（1–200）、单文件上限（1–10240 MB）、允许的扩展名、可选密码，创建后直接给出链接与二维码；卡片可复制链接、查看二维码、删除（二次确认）；「待审核」列表支持多选，归档到目标目录或丢弃（均二次确认）。页面按现有拆分习惯：`InboxActivity` 只留状态机与骨架（≤420 行），逻辑在 `ui/inbox/InboxLogic.kt`（`inboxExpiry/inboxSizeText/inboxParseExts/inboxToggleAllVisible/inboxValidateCreate`），另有 `InboxCreate.kt`、`InboxActions.kt`、`InboxScreen.kt`、`InboxPendingScreen.kt`；新增 `InboxSplitGuardTest`、`InboxLogicTest`、`InboxScreenTest`。文案中英各一份、FLAG_SECURE、颜色走主题 token。
- **服务端分享链接访问明细（最多 50 条）**：`Share` 新增 `recent` 环形缓冲（时间 / IP / 截断到 120 字节的 UA / 动作 visit|download / 结果 ok|password-fail|expired|blocked），在分享页 API（`handleShareInfo`）、预览（`handleShareRaw`）与票据下载（`/api/sl/{ticket}`）处逐次记录；`GET /api/shares` 列表对**非管理员且非创建者**抹掉逐条明细（汇总数字仍保留），新增 `GET /api/shares/access?id=` 只给管理员/创建者（单机形态视为本机所有者）。明细随 shares.json 合并窗口落盘。新增 `share_audit_test.go` 6 例（环形上限/UA 截断/未知分享忽略/Close 落盘/权限/接口形状+脱敏）。
- **Web 分享「访问统计」弹窗新增「最近访问明细」**：打开时按 `row.key` 拉 `/api/shares/access`，逐条显示「时间 · 浏览/下载 · 成功/密码错误/链接过期/已拦截」与「IP · 短 UA」，空态给「暂无记录」，无权限/失败只给一行提示、不影响原有汇总。纯逻辑在 `web/src/lib/shareAccess.ts`（`shareAccessSection/shareAccessRows/shortUa`）并补 `shareAccess.test.ts` 5 例；`aggregate.spec.ts` 与 `browse-aggregate-consistency.spec.ts` 补 mock 与断言。
- 测试：`go vet` + `go test ./...` 全绿；Android 全量单测 **909 例**绿；Web Vitest **520 例** + `vue-tsc` 无错 + Playwright（aggregate / browse-aggregate-consistency）**42 例**通过。
## 服务端 1.18.82 / Android 2.4.74 / Web 2.5.50（2026-12-13）合集筛选下仍可拖拽 · 保险箱根层详情补全 · 系列多选与递归播放

- **Android 合集在搜索/筛选状态下也能拖拽排序**：此前一旦有筛选就整列禁用拖拽（`draggable = ui.query.isBlank()`），用户只能清空筛选才能调顺序。现在按「当前可见的块」拖：`CollectionDetailList` 用 `canDrag = block.reorderable`，松手后由新纯函数 `entryOrderFromBlocks(blocks, entries)` 只重排可见且可拖的条目，**被筛掉的条目保持原槽位**，不会被挤到末尾。
- **Web 保险箱根层（存储库总览）详情补全**：右侧详情栏现在显示名称、绝对路径、文件数、保险箱已占用 / 总容量、占用百分比与占用条、是否可写、可用状态；不可用的存储库「打开保险箱」按钮置灰并给出原因。根卡选中态与文件卡统一（主色 14% 底 + 55% 主色内描边、无 box-shadow）；键盘 ↑↓ 移动、Home/End 首尾、Enter 进入、空格选中。
- **服务端 `/api/vault/roots` 补两个字段**：每根新增 `dir`（该保险箱根的绝对路径）与 `writable`（主根恒 true；库根 = 该库已启用且非只读），前端不再靠 `/api/settings` 二次合并才能拿到路径。
- **Android 保险箱「我的系列」**：系列详情根层新增「选择 / 完成」，勾选后批量「移除」（二次确认，走已有 `POST /api/vault/series/entries/remove`）；「播放全部」改为递归展开文件夹（最多 5 层，只收音视频，文件夹本身不入队，按系列条目顺序原位展开）；详情行也递归展开子目录（缩进、子行不可拖、不带序号与更多按钮）。
- 测试：服务端 `go vet` + `go test ./...` 全绿；Android 全量单测 **899 例**绿（含新增 `entryOrderFromBlocks_*`、`planSeriesRows_*`、`seriesQueueFlat_*`）；Web Vitest **516 例** + `vue-tsc` + Playwright 13 例绿。

## Android 2.4.73（2026-12-13）修复进合集崩溃（LazyColumn key 重复）

- **修「进入合集直接崩」**：`java.lang.IllegalArgumentException: Key "blk:/lib1/..." was already used`。两段式排列后，同一个文件夹既有「文件夹块」又有「该文件夹的文件分组块」，两者 `ownerVpath` 相同，`LazyColumn` 的 key 直接用了它，撞 key 崩溃。
- 现在每个拖拽块用稳定且互不相同的 `blockKey()`：文件夹块 `dir:<路径>`、根文件块 `file:<路径>`、文件分组块 `grp:<路径>`、兜底块 `leftover`；拖拽命中查找也用同一 key。网格模式 key 改为「序号 + 路径」，顺带消除多层目录下同名文件重复 key 的隐患。
- 新增 `CollectionOrderTest.blockKeys_areUniquePerBlock` 回归；Android 全量单测绿。

## 服务端 1.18.81 / Android 2.4.72 / Web 2.5.49（2026-12-13）保险箱根层单击详情 · 合集两段式排列 · 系统信息列出全部保险箱目录

- **Web 保险箱最外层（存储库总览）补上单击/双击语义**：单击只选中该存储库并在右侧显示它的详情（名称、可用状态、保险箱已占用 / 共多少、文件数、占用百分比、该保险箱根目录的绝对路径），**双击才进入**该库的保险箱；触摸设备没有双击，单击即进入；键盘 ↑↓ 在根卡间移动并同步选中、Home/End 跳首尾、Enter 进入、空格选中、Esc 取消，且总览下内部文件列表的快捷键自动让位，不会互相串。
- **Android 合集详情改为两段式排列**：上段平铺列出合集里的**全部文件夹条目**；下段列出**全部文件**，顺序为「文件夹 1 的所有文件 → 文件夹 2 的所有文件 → …… → 未归入文件夹的根文件」，每段带文件夹名小标题（列表模式）。拖拽排序仍以「每个文件夹条目一块 + 每个根文件一块」为单位落 `POST /api/collections/entries/reorder`，内部文件跟随其文件夹顺序。
- **系统信息里的「保险箱目录」列出全部根**：保险箱是多根的（默认主根 + 每个存储库自己的 `.linNasVault`），设置页不再只显示主根一个路径，而是一个根一行（名称 + 绝对路径，不可用标灰）；「复制诊断信息」里也逐个列出，方便反馈问题时对上实际目录。
- 测试：Web Vitest **509 例全绿**（新增 `vaultRootSelect.test.ts` 5 例）、`vue-tsc` 无错、Playwright `vault-roots.spec.ts` 2 例 + `vault.spec.ts` 10 例通过；Android 全量单测全绿（`CollectionOrderTest` 更新为两段式断言）；服务端无代码改动，仅为内嵌 UI 重新打包。

## 服务端 1.18.80 / Android 2.4.71 / Web 2.5.48（2026-12-13）合集/收藏对齐 Web · 封面本地上传 · 保险箱单击详情/双击打开 · 系列拖拽排序

- **Android「我的收藏 / 合集」这次改的是真正在用的页面**（此前改成了没人进入的旧页，用户看不到变化）：现在对应 `FavColActivity` 体系——合集卡 / 文件夹卡 / 收藏条目都显示缩略图（合集封面优先，其次取条目录里第一个图片或视频的缩略图，再退回占位图标）；详情按合集条目的手动顺序渲染，**每个文件夹条目后紧跟它内部的文件**，未归档的根文件排最后（与 Web `comboOrder.ts` 同语义）；「更多」从只有重命名升级为完整管理：改名、设置封面（存储库选图，仅图片、可进子目录）、**从手机本地选图上传为封面**（落到该库 `合集封面/`，文件名带合集名与时间戳）、清除封面、添加内容、移除条目（二次确认）；合集内支持长按拖拽条目排序，松手落 `POST /api/collections/entries/reorder`，失败回滚。
- **Web 保险箱单击详情、双击打开**：单击选中条目并在右侧详情栏显示（类型 / 是否文件夹 / 存储库 / 大小 / 修改时间 / 相对路径），双击才打开（文件夹进入、视频播放器、图片查看器、其它下载）；触摸设备没有双击，单击即打开；键盘方向键移动选中、Enter 打开、空格选中；勾选框与 Ctrl/Shift 多选不受影响。
- **Android 保险箱「我的系列」拖拽排序**：长按系列条目拖动调整顺序，落 `POST /api/vault/series/reorder`（文件夹保留结尾 `/`），失败回滚；展示顺序改为按系列顺序逐条展开——先文件夹 A 的文件，再文件夹 B 的文件，依次；无自定义顺序时按服务端自然序。
- 测试：Android 全量单测全绿（新增 `CollectionOrderTest` 7 例、`VaultSeriesOrderTest` 5 例）；Web Vitest 498 例全绿（新增 `vaultClick.test.ts` 4 例）、`vue-tsc` 无错；Playwright `vault.spec.ts` 10 例通过（含新增单击/双击、触摸两条）。

## Android 2.4.70（2026-12-13）保险箱默认根修复 · 合集排序与管理对齐 Web

- **修复「进入默认保险箱 → 读取失败 / 路径无效」**：根因在客户端 `VaultRoot.entryPath` 把「有 libId」当成「是库根」。服务端对主根（`id==""`）只要它物理上落在某个存储库内，就会下发 `libId` 用于展示容量归属，客户端据此拼出 `lib:<库ID>` 去打开库根，而该库的保险箱目录往往不存在（或与服务端根去重后解析不到），于是 400「路径无效」。现在主根一律用空串（服务端在空串时汇总列出所有库的保险箱）；另修 `vaultBack()` 主根返回改为回「存储库总览」，并把 `vaultRawUrl` 查询参数统一为 `path`。
- **合集封面显示**：`Collection` 模型新增 `cover`（旧服务端缺字段默认为空），列表卡片与详情页头部都会显示封面，无封面时保留原占位图标。
- **合集内排序对齐 Web**：新增 `sortByEntryRank`（rank + 组内自然序），语义与 Web 的 `rankEntries/sortGrouped` 一致——文件夹分组在前、组内按合集条目手动顺序；视频/图片/其他类型切换与拖拽排序后同序。
- **合集管理功能对齐 Web**：详情右上「管理」可改名、设置封面（从存储库挑图、可清除）、添加内容（文件多选 / 长按整加文件夹、自动去重）、移除条目（二次确认）、拖拽排序；逻辑拆到新增 `CollectionsManage.kt`，`CollectionsActivity.kt` 回到 520 行护栏内（新增守护断言）。
- 测试：Android 全量 **880 例全绿**，新增 `CollectionReorderTest`(15)、`CollectionCoverParseTest`(3)，以及 `VaultOverviewTest`/`VaultMultiRootTest` 的主根与父路径断言。服务端 / Web 本轮无改动。

## 服务端 1.18.79 / Android 2.4.69 / Web 2.5.47（2026-12-13）保险箱面包屑 · 跨库移动 · 根层列表切换 · 弹窗对比度

- **面包屑把存储库纳入（双端）**：保险箱现在是 `保险箱 › 库名 › 子目录…`，每一级都能点（「保险箱」回总览、库名回该库根）；主根显示「默认保险箱」。Android 端此前没有面包屑，这次新增。
- **A 库保险箱的文件可以移到 B 库保险箱**：`/api/vault/move|copy` 现在支持跨存储库目标；不同物理盘时自动走「复制 → 校验大小 → 删源」（EXDEV 兜底），目录递归复制后按目标路径重新加密命名；目标是只读库返回 403、库被禁用/移除返回 400「目标存储库不可用」。Web 移动/复制弹窗与 Android 目录选择器顶部都加了「各存储库保险箱」快捷入口。
- **系列自动跟随**：保险箱「系列」只存路径，过去文件被移动/重命名后系列会「文件不存在」；现在移动/重命名（含跨库移动、目录前缀移动）会同步改写系列里的路径、排序与 `@` 封面，复制不影响。
- **Web 根层存储库支持列表/网格切换**：总览页的视图按钮现在也作用于存储库总览（列表：一行一库 + 用量条 + 可用状态；网格卡重做，图标/标题/用量分层、悬停微抬）。「系列」里所有文件也跟随网格/列表切换，不再固定成行。
- **Android 修「一进保险箱就弹 该存储库不可用」误报**：只有真正进入某个具体库、且该库确认不可用时才提示；总览与主根不再误报；401/403 转为「请重新解锁」。
- **Android 弹窗对比度全局修复**：深色下弹窗正文此前是纯黑（≈1.3:1，不可读），根因是 Dialog/Sheet 是独立窗口、Material3 默认 `LocalContentColor` 回退黑色。现在主题根统一 `LocalContentColor = LinNasColors.text`，并新增 `Theme.LinNasPro.Dialog.Alert(.Light)` 挂 `android:alertDialogTheme`（正文 ≈13.6:1、次要 ≈6.2:1）。
- 新增 `server/vault_crossdevice.go`、`vault_move_crossroot_test.go`(5)、`vault_series_move_test.go`(5)、Android `DialogContrastTest`(3)、Web 两个 spec 的列表/跨库断言。

## 服务端 1.18.78 / Android 2.4.68 / Web 2.5.46（2026-12-13）保险箱根层总览 · 容量口径修正 · 悬停勾选与手感

- **保险箱先看「存储库」，再看库内保险箱**：Web / Android 进入保险箱的第一层现在是存储库总览卡片（每张卡显示该库保险箱的「保险箱已占用 X / 共 Y」、文件数、占用条、不可用徽标）；点进去才列该库保险箱里的文件。导入到保险箱默认落在**源文件所在存储库自己的**保险箱根（主根卡片点进去是「默认保险箱」）。新增 `GET /api/vault/roots`（未解锁 401；用量 20 秒缓存）。回归上保留旧路径：接口拿不到数据时前端回落到原来的根列表，不会出现打不开保险箱 / 打不开文件。
- **修掉全站容量偏小约 4.9%**：服务端一直用 `÷ 1e6` 却声称单位是 MB，而 Web（`fmtSize`）与 Android（`size`）都按 1024 还原。`disks.go` / `fsops.go` / `overview.go` 统一改为 `÷ (1 << 20)`，磁盘用量、存储分析、概览统计与客户端显示现在一致。
- **勾选改为悬停显现**：「我的合集」条目、「文件分享」卡片、回收站行默认隐藏勾选框，鼠标移上去 / 选中 / 键盘聚焦才显现（触摸设备常显）。
- **侧栏收起时的悬浮标题变小**：气泡字号从 `--fs-md` 降到 `--fs-sm`，内边距与圆角收紧，不再压过标题。
- **合集拖拽更耐看**：其他卡片让位的 FLIP 动画 180ms→260ms、缓动改为先快后稳，被拖起的卡片轻微放大 + 阴影 + 半透明，拖起来不再「一闪而过」。
- **Android 弹窗文字看得清了**：确认 / 提示弹窗、头像裁剪、会话卡片统一走 `LinNasTheme` 的 surfaceHigh / text / textDim 配色，不再出现「字与背景太接近」。
- 新增 `server/vault_roots_api.go`、`TestVaultRootsOverview`、`TestOverviewCapacityIsBinaryMB`、`web/e2e/vault-roots.spec.ts`、Android `VaultOverviewTest`（5 例）。

## 服务端 1.18.77 / Android 2.4.67 / Web 2.5.45（2026-12-13）勾选只悬停显现 · 保险箱 B 档 · 多根安全加固

- **勾选框彻底去掉白边、默认隐藏**：选中态不再用 `check-square`（它自身的外框会在主色实底上再画一圈白边），改成裸对勾 `check` 图标 + 主色实底；文件网格 / 文件列表 / 合集条目 / 保险箱的勾选框平时隐藏，鼠标悬停、选中或键盘聚焦时才显现（触摸设备无悬停，仍常显）。
- **保险箱安全档位选到 B（二次口令 + 短期票据 + 闲置自动上锁 + 审计）**：保险箱票据从 24 小时缩短为 **20 分钟滑动窗口**，并**绑定签发它的登录会话**（换个登录会话拿同一票据会被拒）；Web 端再加一道「15 分钟无操作自动上锁」（只认真实指针/键盘/触摸，不把后台请求算活跃）；解锁/上锁/解锁失败写入 `数据目录/vault-audit.log`（只记时间、动作、结果、用户、IP，不含任何文件名或路径；1MB 轮转保留 3 份）。
- **多根安全加固（只读审计后的 6 项修复）**：① `vault/delete` 以前只挡主根，`paths:["lib:<id>"]` 会递归删掉整个二级根的 `.linNasVault`——现改为拦截**任何**保险箱根；② 建目录/上传/删除/移动/复制/重命名统一校验根可写，**只读存储库的保险箱不再可写**；③ 导出任务在源库被移除/禁用时**明确失败**，不再记满进度假装成功；④ 导入去重改为「同名且同大小」（此前只比名字，同名的合法新文件会被静默跳过；自动改名产生的 `x (1).txt` 也能认出）；⑤ 存储库 ID **永不复用**（删库后新库不再拿到同一个 `libN`，避免旧书签/旧任务跨库读甚至覆盖别的库）；⑥ 存储库列表读写加锁（并发增删库不再有数据竞争/panic/写坏 config.json），并修掉「改保险箱目录后仍写旧目录」的问题。新增 `server/vault_hardening_test.go` 5 例 + `vault_ticket_test.go` 3 例（含并发增删库回归）。
- **Android 保险箱对齐多根协议**：`VaultEntry` 增加 `lib/libName`；新增 `vaultParentPath`/`vaultEntryRel`，`lib:<id>` 锚点的上一级是空串而不是被当成文件夹；目录选择器/上传目标/面包屑把 `lib:<id>` 显示成存储库名字，根层文件用服务端返回的 `path` 回传，不再把文件塞进主根；`lib:` 路径遇 4xx（库被禁用/移除）提示「存储库不可用」并退回上一层，不再白屏。新增 `VaultMultiRootTest` 6 例。

## 服务端 1.18.76 / Android 2.4.66 / Web 2.5.44（2026-12-12）勾选常显 · 封面缩略图 · 保险箱按存储库分目录

- **勾选常显 + 修掉选中后那圈白边**：文件网格 / 文件列表 / 合集条目的勾选框不再「只在悬停或选中时才出现」，默认以 75% 不透明度常驻；网格选中态的勾选框改为主色实底 + 白色对勾（此前只有列表有实底样式，网格选中时对勾图标仍是主色，压在深底上看起来只剩一圈白边）。
- **合集封面选择器改为缩略图网格**：`LibraryPickModal` 新增 `imagesOnly`，只列图片并按 240px 缩略图铺成网格，点图片即选中（不再是「在文件名列表里找不到哪张是想要的」）；点文件夹仍可进入，非图片文件不显示。
- **保险箱按存储库分目录（多根）**：每个「启用且可写」的存储库各有自己的保险箱根 `<库根>/.linNasVault`（只读库仅在目录已存在时可见），全部共用同一把保险箱钥匙；保险箱首页把各根内容汇总显示并标注来源存储库，面包屑显示存储库名而不是 `lib:<id>`。导入到保险箱时默认落到**源文件所在存储库自己的**保险箱根（指定目标目录时按指定）；「退出保险箱」会对所有根隐藏目录、重进即恢复。主根沿用原有目录（旧内容原地保留，无需迁移）；`.linNasVault` 仍被索引 / 文件浏览 / 搜索彻底跳过。新增 `server/vault_roots_test.go`（跨根路径与令牌隔离、导入落点、根合并列表）5 例。

## 服务端 1.18.75 / Android 2.4.66 / Web 2.5.43（2026-12-12）选中态与拖拽手感

- **选中态全站统一加强，并修正「只有鼠标悬停才看得见」**：文件列表 / 文件网格 / 媒体库卡 / 合集卡 / 分享卡 / 时集条目一律改为「2px 主色内描边（`outline-offset:-2px`，完全落在卡片内）+ 12% 主色底 + 名称主色加粗」，悬停只保留更浅的 1px 描边且用 `:not(.--selected)` 排除，选中后松手不再和悬停混淆。
- **修掉文件网格选中后外侧那圈白缝**：焦点环原先 `2px + offset 2px` 画在卡片外，白底上看起来像重影；改为 `offset:-2px` 的卡片内描边，且已选中的卡片不再叠加焦点环。
- **侧边栏收起后的悬浮标题放大**：气泡字号 11px→15px、加粗、内边距 7×12、圆角 10，带 140ms 滑入；去掉原生 `title` 提示（浏览器那条又小又慢，原来是它和自定义气泡同时出现）。
- **合集拖拽的动画效果**：拖动经过时其它条目用 FLIP 动画滑到新位置（`web/src/features/combo/flip.ts`，尊重 `prefers-reduced-motion`），被拖起的行改为虚描边 + 轻微抬起；合集管理弹窗内的排序同样生效。Android 端继续用 `Modifier.animateItem()` 的默认位移弹簧。

## 服务端 1.18.74 / Android 2.4.66 / Web 2.5.42（2026-12-12）合集管理弹窗 · 桌面式拖拽

- **Web 管理端**：
  - 「我的合集」详情里的「合集管理」改为弹窗：可改合集名称、换 / 清封面、增删合集内容，并在弹窗内直接拖拽排序；双击卡片仍是进入合集浏览内容。
  - 封面支持「从存储库选择」或「上传图片」；上传落 `<存储库>/合集封面/`，合集只记录图片引用，**封面图不会进入合集条目**。
  - 合集卡片与弹窗显示封面（无封面回退为首字占位）。
  - 合集内容拖拽改为「手机桌面式」：拖动经过时其它条目实时让位，松手才落库。
  - 文件浏览选中态加强：主色 14% 底 + 1px 主色内描边 + 名称主色加粗，与悬停一眼可分；勾选框选中变主色实底。
  - 侧边栏收起后每项缩为居中 44×40 圆角图标块，悬停只亮这一块；页头标题 24→27px、副标题与面包屑上调一档，详情面板标题 15→17px。
- **服务端**：合集新增 `cover` 字段（`json:"cover,omitempty"`，只存引用）；`POST /api/collections/update` 支持 `{id, name?, cover?}` 局部更新——封面必须是不存在的目录 / 保险箱 / 回收站之外的可解析图片文件，空串表示清除；新增 `TestCollectionCoverAndPartialUpdate` 覆盖换封面、只改名、非图片 / 不存在 / 目录 / 空 body / 清除 / 越权 404。
- **Android**：合集详情页长按拖拽排序（`CollectionReorder.kt` 纯逻辑 + `detectDragGesturesAfterLongPress` + `Modifier.animateItem()` 实时让位 + 边缘 72dp 自动滚动 + 触感反馈），详情媒体按条目顺序取；失败回滚并提示 `ui_reorder_failed`；854 例单测全绿。

## 服务端 1.18.73 / Android 2.4.65 / Web 2.5.41（2026-12-12）Web 视觉动效升级

- **Web 管理端**：新增一组「酷炫但守住规范」的视觉动效（只动颜色 / 描边 / 位移，不加外发光，符合 DESIGN.md 扁平约定），全部由 `web/src/styles/effects.css` 统一承载：
  - 登录页：mesh 极光渐变 + 细网格背景、跟随鼠标的 spotlight 柔光、状态灯呼吸；
  - 按钮：悬停斜向扫光 + 按下 1px 下沉（`LnBtn` 全站生效）；
  - 复选框：勾选时对勾缩放弹出（分页 / 多选 / 工具条等所有原生 checkbox）；
  - 骨架屏：斜向光带（只做 `transform` 平移，低端 GPU 也稳）；
  - 卡片：悬停 / 选中渐变描边（mask 只留 1px 边框，不引入阴影），`LnCard` 新增 `selected`；
  - 媒体库封面：悬停 3D 微倾斜；
  - `LnSpinner` 四种语义（环 / 三点 / 轨道 / 四柱），文件浏览加载改用四柱。
- 所有动画由 `prefers-reduced-motion` 全局兜底；`css-compat.test.ts` 的 `color-mix` 回退校验通过，vitest 494 例全绿。

## 服务端 1.18.72 / Android 2.4.65 / Web 2.5.40（2026-12-12）

合集可用性第二轮（用户 8 条反馈）：
- **Web 合集拖拽排序**：合集根视图的条目行可拖到另一条目上调整顺序（拖动中显示落点高亮），松手即 `POST /api/collections/entries/reorder` 保存；“合集内所有文件”按新顺序铺开，拖拽失败自动回滚并重载。
- **Web「合集管理」能进了**：此前详情栏按钮点击无任何反应，现进入合集下钻（`?drill=collection:<id>`）。
- **Web 合集统计修正**：页头从“只数顶层条目”改为“N 个文件夹 · M 个文件”，M 含各文件夹里的文件（经 `/api/collections/{id}/media`）。
- **Web 移除确认**：合集内“移除”改为二次确认（`awaitConfirm`），不再一点就消失。
- **Web 单击/勾选分离**：单击文件只在右侧详情栏预览（不选中、不打开），勾选框才进多选；根视图文件夹行整行可点进入，不再只认文件夹名字。
- **Web 面包屑可点**：“我的合集 › 剧集合集”两段都可点返回到合集根 / 列表。
- **Android 上传并行数走服务端策略**：不再写死 2 路，读 `maxUploads`（1–16，缺省 3），设置页加载/保存时缓存到本地。
- **Android 保险箱多选导入逐个隔离**：一个文件失败不再拖垮整批，逐条提示失败原因，最后汇总成功数；取消仍会正确中断。
- **服务端**：新增 `POST /api/collections/entries/reorder`（按 vpath 数组重排合集条目，需登录 + 合集 owner 校验）与 `index.MediaUnderPathsOrdered`（按条目顺序返回文件夹内媒体），附单测。
- **测试**：Web 新增 `comboOrder.test.ts` 6 例（移项/排序分组/统计）；Android 新增 `VaultMultiUploadGuardTest` 2 例、`UploadQueuePolicyTest` 改测并发数归一。


## 服务端 1.18.71 / Android 2.4.64 / Web 2.5.39（2026-12-12）

合集与回收站的一轮可用性修复（用户 7 条反馈）：
- **Web 合集**：空合集点「合集管理」不再只弹「这个合集还没有内容」，直接进入合集空态（带「添加内容」CTA）；「加入合集」弹窗在「组件挂载时就已经打开」的情况下`watch` 不触发、永远显示「还没有合集」——补 `{ immediate: true }` 后一打开就列出现有合集。
- **Web 回收站**：批量删除的动作名 / 确认标题 / 结果提示统一为「彻底删除」（原「永久删除」与行内文案不一致）；存储库 / 删除时间两个筛选由原生 `<select>` 换成主题化 `LnSelect`（自定义浮层、键盘可达），聚合排序下拉同步替换。
- **Android 保险箱**：退出保险箱页面会取消在飞的导入协程，`catch (Exception)` 把 `CancellationException` 当失败弹「导入失败」——已在 `VaultTransferOps` 全部相关 catch 前显式重抛取消异常，取消不再报错。
- **Android 提示框**：Compose 页面直接用 Material3 `AlertDialog`，容器与文字色取的是 MaterialTheme 默认色板，深色主题下「浅底白字」看不清——新增 `LinAlertDialog`（容器 / 标题 / 正文 / 图标统一绑 `LocalLinNasColors`），替换 5 个页面共 10 处调用。
- **测试**：新增 `web/e2e/qa-coll-empty-entry.spec.ts` 3 例（空合集可进入、弹窗即时加载、回收站自定义下拉）；`DialogsAndInputGuardTest` 增 2 例（`ui/` 不得直接 import Material3 `AlertDialog`、`VaultTransferOps` 必须重抛 `CancellationException`）。

## 服务端 1.18.70 / Android 2.4.63 / Web 2.5.38（2026-12-12）

传输限速与并发（双端同一个功能、改的是同一份 `config.json`）：
- 服务端：新增 `throttle.go` —— 令牌桶限速（上传/下载各一）+ 动态并发闸门 + 播放活动计数；`GET/POST /api/settings` 增加 `maxUploads`（1–16）、`maxDownloads`（1–16）、`uploadLimitKBps`、`downloadLimitKBps`（0–1GB/s，0 = 不限）、`throttleDuringPlayback`。默认并发 3/3、不限速、开播自动降速；老配置缺字段按默认迁移。
- 播放时自动降速：限速值压到 30%；没设限速时按 2MB/s 兜底；播放流本身（`/api/stream`）永不限速、也不占并发名额，避免「看视频把自己卡住」。
- 覆盖范围：原始文件/下载走下载限速与下载并发，上传分片走上行限速与上传并发，转码/缩略图等非传输接口不受影响。
- Web：设置 → 存储 → 「传输与限速」，四个数字 + 一个开关，保存后立即生效（显示「已同步」）。
- Android：设置 → 传输 → 「服务器传输策略」卡片，与 Web 同一份值；非管理员只读。
- 测试：服务端 `throttle_test.go`（限速节奏、播放 30%、闸门上限、默认值迁移、播放流不包装等）；Android 新增 `ServerTransferGuardTest`（取值归一化、双语文案、设置页接线，能读到服务端源码时校验字段名与实现不被改回）。
- 取消：为兼容测试里直接构造的 `Server{}`，限速/闸门在缺省时自动跳过（等价不限并发、不限速）。

## Web 2.5.37 / 服务端 1.18.69（2026-12-11）

「我的收藏 / 我的合集」下钻工具条按参考截图对齐左右分组：`.combo__bar-l2` 拆成左组 `.combo__filters`（分类胶囊 + 目录工具，`flex:1 1 auto` 占满剩余、内部横向滚动）与右组 `.combo__ops-right`（搜索 / 批量态 / 视图 / 全选 / 最近 / ⋯，`flex:0 0 auto` 贴齐右边缘），复用上级页 `FileToolbar.vue` 的 `.ftb__filters` + `.ftb__ops` 范式；只在 embedded 下横排生效，独立 `/combo` 页保留竖排兜底。`ComboView.vue` 的面包屑行、更多菜单 Teleport 定位与业务逻辑均未改动。`combo-drill-rows.spec.ts` 补左右锚定几何断言（分类贴左 ≤8px、⋯ 贴右 ≤8px、两组间隙 >8px）。vue-tsc 通过；定向 E2E 32 例全绿（combo-drill-rows / combo / qa-flat-compact-independent）。产物 `release/linNasPro-server-1.18.69-windows-amd64.exe`（17,541,120 字节，subsystem=2，sha256 `23fda464…8de7`）。

## Android 2.4.62（2026-12-11）
- 修复：图片查看器版式回到三段式——顶栏 / **大图区** / 底部缩略图条，大图只占中间区域（`ImagePageHost(Modifier.weight(1f))`），不再整屏铺开被底栏压住、上下留大片空白。切换 chrome（单击隐藏顶底栏）时大图区自动伸展。
- 测试：`ImageComposeGuardTest` 增加断言「大图区必须 `weight(1f)` 占中间，不得整屏」；全量 **836 例 0 失败**。

## Android 2.4.61（2026-12-11）
- 修复：大图进入查看器时按 1:1 原尺寸绘制、看起来「铺满整个屏幕」（`ZoomableImageView` 在 drawable 先于布局设好时矩阵留成单位阵）。适屏计算改在 `onLayout` 兜底，不再依赖 `post` 的执行时机。
- 修复：图片查看器**不再无条件禁止截屏**。`FLAG_SECURE` 改为只对保险箱来源生效（`ImageActivity.start(..., secure = true)`），普通相册 / 文件图片恢复可截图；保险箱图片仍禁止截屏 / 录屏。
- 测试：新增 `ZoomableImageFitTest` 2 例（4000×3000 大图适屏、小图等比放大居中）；`P2RegressionTest` 补断言「FLAG_SECURE 必须按 EXTRA_SECURE 条件生效、保险箱调用必须 secure = true」。全量 **835 例 0 失败**。

## Android 2.4.60（2026-12-11）
- 测试：补齐三屏屏级渲染契约 —— `MediaScreenRenderTest` 2 例（空态占位、条目名渲染）、`TransferScreenRenderTest` 2 例（页头、暂停横幅+备份副标题）、`HomeScreenRenderTest` 2 例（问候语、传输中心分区）。首页/媒体/传输此前只有逻辑层测试，现在有 `setContentThemed` 真实主题渲染断言。
- 基础设施：新增 `docs/BASELINE_PROFILE.md`（生成/测量/验收口径 + 未完成项登记）与 `tools/baselineprofile-template/`（`com.android.test` + macrobenchmark 生成器模板，**不接入 settings.gradle**，避免无真机环境破坏构建）。
- 回归：全量单测 **833 例 0 失败**；产物 `release/linNasPro-2.4.60-release.apk`（vc271）。

## Android 2.4.59（2026-12-11）
- 重构：存储分析页的 15 个卡片 composable 与快照类 `StoragePage` 从 `StorageActivity.kt` 拆到 `ui/storage/StorageScreen.kt`；Activity 773 → 206 行，只留数据拉取、重复扫描、文件详情与文件列表弹层。
- 测试：新增 `StorageScreenTest` 2 例（完整快照渲染三个分区、非管理员看不到自动整理分区）+ `StorageScreenSplitGuardTest` 2 例（Activity ≤300 行且卡片不得抄回、Screen 文件承载入口/快照/八张卡片）。
- 回归：全量单测 **827 例 0 失败**；产物 `release/linNasPro-2.4.59-release.apk`（vc270）。

## Android 2.4.58（2026-12-11）
- 重构：检查更新页的 composable（正文 / 待装日志卡片 / 版本要点解析）从 `VersionCheckActivity.kt` 拆到 `ui/version/VersionScreen.kt`，页面状态独立成 `VersionUiState`，Activity 只留 583 行（原 787）与网络/安装逻辑。
- 测试：新增 `VersionScreenTest` 5 例（本地/服务端版本、待装卡片与下载回调、已最新、错误态、要点解析回退历史）+ `VersionScreenSplitGuardTest` 3 例（Activity ≤620 行且不得抄回 composable、Screen 文件必须承载入口与状态、状态类不得引用生命周期）。
- 顺带修正 `UpdateIntegrityTest` 的降级断言到新字段名（`expected.code <= ui.localCode`）。
- 回归：全量单测 **831 例 0 失败**；产物 `release/linNasPro-2.4.58-release.apk`（vc269）。

## Android 2.4.57（2026-12-11）

- 图片查看器（C1-b）整页 Compose 化：删除 `activity_image.xml` 与 `findViewById` 顶栏/底栏，改由 `ui/image/ImageScreen.kt`
  的 `ImageTopBar` / `ImageBottomPanel` / `ImagePageHost` 承载——文件名与「3 / 12」计数上顶栏、保存/详情/收藏收进顶栏图标
  （保存按钮对非网络图自动置灰），底部仍是缩略图胶片条 + EXIF 信息卡；图片本体（自绘缩放 View、GIF `Movie`、背景混色）
  原样保留，只是由 Compose 的 `AndroidView` 挂载。
- 「减少动画」开启时 chrome 直接切终态，不再淡入淡出；顶栏/底栏内边距改用 Compose `WindowInsets` 处理系统栏。
- 新增 `ImageScreenTest` 4 例（名称/计数、保存可用性、四个动作回调）、`ImageComposeGuardTest` 4 例（禁回退 View、布局文件不得复活、行数上限、主题与字号）。
- 回归：Android 全量单测 **815 例 0 失败**、截图比对与 lint 通过。产物 `release/linNasPro-2.4.57-release.apk`（vc268）。

## Android 2.4.56（2026-12-11）

C1 第一页：**合集页整页 Compose 化**（`CollectionsActivity` 654 行 → 456 行，视图全部交给 `ui/collections/CollectionsScreen.kt`）。

- 新增 `CollectionsScreen.kt`：`CollectionsHeader`（标题单行省略、动作限宽）、`CollectionsListScreen`（2 列卡片：封面/名称/「N 项 · 更新于 …」+ 空态）、`CollectionDetailScreen`（类型分段条 + 播放全部 + 计数 + 2 列媒体网格 + 按类型空态）、`CoilThumb`（AndroidView 包 `loadThumb`，不新增 coil-compose 依赖）。
- `CollectionsActivity` 只留状态（`UiState` + `mutableStateOf`）与动作：数据加载、长按操作单、新建/重命名/删除、管理条目、播放列表拼接、打开图片查看器全部原样保留。
- 全部文案进 `strings.xml` / `values-en/strings.xml`（6 条新增），不再硬编码中文。
- 新护栏 `CollectionsComposeGuardTest`（3 例）：Activity 不得出现 `RecyclerView`/`buildListGrid`、必须引用两个 Screen、行数 ≤ 520；Screen 必须走主题色、复用 `EmptyStateView`、缩略图走 `loadThumb`、不得写死 ARGB。
- 新单测 `CollectionsScreenTest`（5 例）：空态文案、卡片名称与 meta、点卡片回传 id、详情空态按类型、详情渲染条目 + 类型切换回调。
- 回归：Android 全量单测 **807 例 0 失败**、截图比对与 lint 通过。产物 `release/linNasPro-2.4.56-release.apk`（vc267）。

## Android 2.4.55（2026-12-11）

质量 backlog B3 的「共通前置」：Compose 页面级测试底座。

- 新增 `android/app/src/test/java/com/linnaspro/app/ui/testkit/ComposeTestKit.kt`：
  - `LinNasTestTheme(themeKey) { }` / `ComposeContentTestRule.setContentThemed { }`——套**真实**主题（读 `ThemeStore` 的 style 属性）并垫主题底色，避免测试取到 fallback 颜色；
  - `MainDispatcherRule`——`Dispatchers.Main` 换测试调度器并在用例后复位，杜绝跨用例污染；
  - `Fixtures`——固定 mtime/尺寸的 `file()` / `dir()` / `rows()`，让快照与断言稳定。
- `ComposeTestKitTest`（5 例，含单独的 `MainDispatcherRuleTest`）自检底座：主题必须解析出非 `Unspecified` 的配色、按 key 切换后底色确实变化、主调度器确实排队、固定数据稳定。（第一版自检就抓到自己两个坑：`createComposeRule()` 也会接管 Main、`Dispatchers.Main` 是 `TestMainDispatcher` 而非 `TestDispatcher` 实例。）
- 首个采用者：`TrashScreenTest` 改用 `setContentThemed { }`（从现在起新页面测试请用底座）。
- 文档：[ANDROID_TESTING.md](../ANDROID_TESTING.md) 增「Compose 页面级测试底座」一节。
- 回归：Android 全量单测 **800 例 0 失败**、`verifyRoborazziDebug` 通过、`lintDebug` 通过。产物 `release/linNasPro-2.4.55-release.apk`（vc266）。

## Android 2.4.54（2026-12-11）

质量 backlog B1：截图回归基线修复 + 跨平台分目录 + CI 可操作性。

- **修掉一处真实漂移**：`me.png` 基线已过期（「账号与安全」从 3 行变 4 行、库容量文案变化），`verifyRoborazziDebug` 一直是红的。重录后本地连跑两次 verify 均通过（确定性 OK）。
- **基线按 OS 分目录**：像素比对受字体栅格化影响，Windows 与 ubuntu 不可能逐像素一致。`app/build.gradle.kts` 现在按 `os.name` 选 `src/test/snapshots`（Windows）或 `src/test/snapshots-linux`（CI）。
- **CI 从「静默红」变「可操作」**：`android-ci.yml` 的 verify 步骤改为 `continue-on-error`，失败时自动 `recordRoborazziDebug` 并把 `snapshots-linux/` 作为 artifact 上传，最后以明确的 `::error::` 说明是缺 Linux 基线还是真回归。
- 新增护栏 `ScreenshotBaselineGuardTest`（3 例）：基线 ≥40 张且关键页面在、必须按 OS 分目录、CI 必须真的跑 verify 且带可操作提示。
- 文档：[ANDROID_TESTING.md](../ANDROID_TESTING.md) 增「截图回归」一节（录制/比对/看 diff/首次 Linux 基线流程）。
- 回归：Android 全量单测 **794 例 0 失败**、`verifyRoborazziDebug` 通过、`lintDebug` 通过。产物 `release/linNasPro-2.4.54-release.apk`（vc265）。

## Android 2.4.53（2026-12-11）

质量 backlog 的 A 组小修（用户确认按此顺序推进）。

- **扫码配对失败不再一律说「配对码已过期」**：`ApiException` 现在带 `code`（`ApiTypes.kt`，默认 0 保持兼容），`LinNasClient` 的 401/`apiFailure` 都传真实状态码；`MainActivity` 的 claim 分支按 5xx → 「服务器出错了」、403 → 「没有权限」、其余才说码失效；兜底 `catch (Exception)` 也不再谎报过期。新增中英文案 `ui_server_error` / `ui_no_permission`。
- **`LinNasClient.kt` 重复 KDoc 清理**：同一段「非 2xx 响应统一转异常」注释连写 4 遍（坏合并残留），删至 1 遍。
- **字号棘轮修好（TypographyGuardTest）**：原基线写「ui/ 下 425 处」，实际 ui/ 只有 8 处、`ui/` 外 57 处从未被扫描。改为扫描整个 `app/`（排除 token 定义文件 `compose/LinNasDesign.kt`），基线按实测重设为 **86**，并保留「只减不增」方向。
- **新增护栏** `PairErrorMessageGuardTest`（3 例）：`ApiException` 必须带 code、claim 分支必须区分 5xx/403、两条新文案必须中英双份。
- 回归：Android 全量单测 **791 例 0 失败**、`lintDebug` 通过。产物 `release/linNasPro-2.4.53-release.apk`（vc264）。

## Android 2.4.52（2026-12-11）

保险箱页控制器拆分（纯重构，零行为变化）+ 拆分护栏。至此 Android 侧不再有 1000 行以上的巨型页面类。

- **`VaultActivity.kt` 1593 → 438 行**，拆出四个同包扩展文件（`internal fun VaultActivity.xxx()` 挂回，调用点零改动）：
  `VaultLockPrompt.kt`（275 行 / 9 个：首次设置、令牌包装、解锁/密码/生物识别、锁定）、
  `VaultListCore.kt`（298 / 12 个：列表加载、选中与批量条、进度、新建文件夹、改密码）、
  `VaultOpeners.kt`（320 / 10 个：打开/播放/系列播放、收藏夹、条目菜单、详情）、
  `VaultTransferOps.kt`（571 / 22 个：打包/重命名/批量导出下载/删除确认/目录选择/本地下载/导入与任务轮询/库选择）。
- 细节：`watchVaultTask` 保持 `suspend`；`tag` 常量改 `VaultActivity.TAG`；`vaultPwKey`/`showLocked`/`showUnlocked`/`toast`/`dp` 放宽为 `internal`。
- **护栏**：新增 `VaultSplitGuardTest`（主文件 ≤520 行 + 关键函数在位 + 不得复制回主文件）；`BiometricKeyHardeningTest` / `P1RegressionTest` / `P2RegressionTest` / `SheetMigrationTest` 改为合并读取五文件并归一化可见性。
- 回归：Android 全量单测 **788 例 0 失败**、`lintDebug` 通过。产物 `release/linNasPro-2.4.52-release.apk`（vc263）。

## Android 2.4.51（2026-12-11）

空间页控制器拆分（纯重构，零行为变化）+ 拆分护栏。

- **`SpaceActivity.kt` 1606 → 494 行**，按职责拆出四个同包扩展文件（`internal fun SpaceActivity.xxx()` 挂回，调用点零改动）：
  `SpaceMessageList.kt`（19 个：消息渲染、气泡背景、附件行、日期分隔、搜索高亮与结果行）、
  `SpaceComposeSend.kt`（12 个：发送、上传与重试、SSE 实时连接、拉取合并）、
  `SpaceSelectSearch.kt`（21 个：多选、搜索、消息动作与定位）、
  `SpaceAttachmentOps.kt`（11 个：播放、外部打开、保存到空间/目录、清理与进度）。
- 跨文件访问的字段/嵌套类型放宽为 `internal`（`PendingSend`/`Prepared` 保持嵌套、外部以 `SpaceActivity.Xxx` 引用）；`lateinit` 视图是否装配改走 `selBarReady()` / `boxReady()` 辅助（外部不能 `::prop.isInitialized`）；`this@SpaceActivity` 改为 `this@<函数名>` 标签。
- **护栏**：新增 `SpaceSplitGuardTest`（主文件 ≤700 行 + 关键函数在位 + 不得复制回主文件）；`SheetMigrationTest` / `TokenUrlTest` / `SheetUnificationGuardTest` 改为合并读取五文件；`i18n-baseline` 的 SpaceActivity 43 条按新文件重新分配（19/11/3/2/8）。
- 回归：Android 全量单测 **785 例 0 失败**、`lintDebug` 通过。产物 `release/linNasPro-2.4.51-release.apk`（vc262）。

## Android 2.4.50（2026-12-11）

文件页控制器拆分（纯重构，零行为变化）+ 新增拆分护栏。

- **`ui/tabs/FileTabController.kt` 1737 → 985 行**，按职责拆出四个同包文件，全部以 `internal fun FileTabController.xxx()` 扩展函数挂回，调用点零改动：
  `FileTabBatchOps.kt`（24 个：批量动作/新建/重命名/删除确认/上传入队/查询与转移/压缩/分享到空间/媒体隐藏）、
  `FileTabSortView.kt`（14 个：排序/视图切换/磁盘信息/上传来源/筛选）、
  `FileTabDirPicker.kt`（6 个：目录选择浮层与路径导航）、
  `FileTabVaultTransfer.kt`（7 个：移入保险箱的选目标/解锁/导入）。
- 主文件只留 `UiState`、`bind`、数据加载、多选与详情栏装配；被扩展访问的成员放宽为 `internal`，`MainActivity` 增 `import com.linnaspro.app.ui.tabs.*`。
- **护栏**：新增 `FileTabSplitGuardTest`（主文件 ≤1050 行、四文件关键函数仍在、主文件不得重复定义已拆出函数）；既有 7 个扫描 `FileTabController.kt` 的测试（`ActionSheetTest`/`SheetDialogsTest`/`P1RegressionTest`/`InteractionTest`/`PerfBudgetTest`/`SheetMigrationTest`/`VisibilityTest`/`LargeFontGuardTest`/`DbThreadingTest`）改为**合并读取五个文件**并把 `internal fun FileTabController.` / `internal fun` / `internal var|val` 归一化回 `private …`，断言文本不变。
- 回归：Android 全量单测 **782 例 0 失败**、`lintDebug` 通过（0 error）。产物 `release/linNasPro-2.4.50-release.apk`（vc261）。

## Web 2.5.36 / 服务端 1.18.68（2026-12-11）

按实际界面截图再对齐三处布局，并修一个偶发空列表。

- **保险箱批量条**：从上一版的全宽平条改回「我的文件」同款 **fixed 居中悬浮胶囊**（圆角、阴影、可拖动），仍浮在统计行正上方，实测 `selbar.bottom=805` / `stats.top=813`，间距 8px。系列批量条同样改回胶囊。
- **我的系列对齐我的合集**：系列列表改网格封面卡片（封面 + 名称 + 项数，勾选框在封面左上）；点进系列后新增「系列内所有文件 N 项」平铺区，系列根与下钻目录都显示，「文件夹」分类下隐藏。
- **下钻工具条控件顺序**：第二行改为「类型胶囊 → 搜索 → 视图 → 全选 → 最近 → ⋯」，与「我的收藏 / 我的合集」一致；「添加内容 / 重命名 / 删除 / 刷新」收进 `⋯` 菜单，仍保留原 data-testid。
- **修偶发空列表**：`useSeriesEntries.ts` 的 `watch(seriesDrill)` 监听对象引用，重复进入同一文件夹时不触发加载；会话未就绪时还会直接写空数组且不重试。改为监听路径字符串 + 请求序号防竞态 + `vt` 就绪等待重试 + 加载/错误态可见，并补「进→退→再进」与快速连点复现用例。
- **产物**：`release/linNasPro-server-1.18.68-windows-amd64.exe`（17,541,120 字节，subsystem=2，sha256 `4615fb73…89d3d8f`）。

## Android 2.4.49（2026-12-11）

收藏/合集页拆分（纯重构，零行为变化）+ 清掉拆分积累的 lint 债务。

- **`FavColActivity.kt` 2066 → 842 行**，其余按职责落到四个新文件（都在根包，仍以扩展函数挂回 Activity，不改任何调用点）：
  `FavColCards.kt`（16 个行/卡片/缩略图组件）、`FavColDialogs.kt`（18 个重命名/删除/移动/整理动作与弹层）、`FavColAddPanel.kt`（「添加内容」面板与库/目录加载）、`FavColActions.kt`（14 个打开/播放/合集导航动作）。
- **只放宽 6 个成员可见性**（`ui`/`sheets`/`client`/`load`/`loadFolder`/`openFolder` 改 `internal`），`UiState` 同步 `internal`。
- **修掉此前拆分遗留的 lint 错误**：`FavColActions.kt` / `PlayerMediaInfo.kt` / `PlayerPlaylistFlow.kt` 补 `@file:OptIn(UnstableApi::class)`，`lintDebug` 从 60 errors 归零。
- **护栏同步**：`SheetMigrationTest` 的收藏页断言改读「主文件 + FavColDialogs」并对 `private|internal val sheets` 宽容；`FeedbackAndTicketGuardTest` 的复制直链断言合并 `FavColActions.kt`；新增 `FavColSplitGuardTest`（主文件 ≤950 行、四个新文件关键函数仍在）。
- **回归**：Android 全量 **779 例 0 失败**，`lintDebug` 通过。

## Web 2.5.35 / 服务端 1.18.67（2026-12-11）

保险箱批量操作与系列交互、下钻工具条、媒体库播放态收尾。

- **保险箱批量条**：从视口底部悬浮改成贴在内容区统计行正上方（`SelectionBar` 新增 `inline` 模式，`.vault__foot` 用 `container-type: inline-size` + 容器查询，窄容器下按钮收成图标）。1440×900 实测单行 34px、底部整块 66px，7 个动作零溢出；「我的文件」的悬浮可拖动批量条保持不变。
- **保险箱系列**：卡片加勾选框（`series-toggle-select`）+ 独立选择集 + 系列专用批量条（一次确认批量删除）；系列内点面包屑现在会退出 `scope` 回到目录浏览（此前只换 `path`、视图没变）；系列内文件单击只高亮，只有勾选或 Ctrl/Shift 才出现批量条。
- **收藏夹/合集下钻**：容器工具条改两行——第 1 行 `我的收藏/我的合集 › 容器名（› 子目录）`，第 2 行全选/筛选/添加内容/重命名/删除/刷新 + 类型胶囊 + 视图切换，严格 `nowrap` 横向滚动，<720px 才折行。
- **媒体库播放**：修复 `closePlayers()` 漏重置 `playInline` 导致的「切类型后新播放界面叠在音乐界面下方」与「音乐播放点返回媒体库无效」；「播放」按钮改成开关（播放态再点一次退出）；`pickView()` 统一走 `closePlayers(false)` 以正确清理历史记录与播放进度。
- **回归**：`vue-tsc` 0 错；保险箱 42 例、下钻/聚合 45 例、媒体库 14 例 E2E 全绿（仅剩已知基线失败）。
- **产物**：`release/linNasPro-server-1.18.67-windows-amd64.exe`（17,531,904 字节，subsystem=2，sha256 `9dd6bff2…05887b4`）。

## 服务端 1.18.66 / Android 2.4.48（2026-12-11）

上传「断了自动重试、重试真续传」；播放页拆分批四。

### 上传：失败自动重试 + 断点续传（不再整份重传）
- **问题**：分片一断就整任务失败（要人点重试）；而点重试时服务端会给同名文件新开一个会话（`名字 (1).part`，`received=0`），于是**从头重传**，还留下重复文件。
- **服务端**（`server/upload.go`）：`POST /api/upload/init` 新增可选 `uploadId`——带上它直接复用原会话与 `.part`，从已收字节继续；`reserve()` 另加兜底：同一账号 + 同目录同名 + 同大小、且 `.part` 仍在的活跃会话直接复用，不再分配带序号的新名字。续传时沿用原任务（`findByUploadID`），不重复建任务。
- **客户端**（`ClientUpload.kt`）：分片失败按 1/2/4/8/16/30 秒退避重试（最多 6 次），每次重试先向 `/api/upload/status` 核对已收字节（上一片可能已落盘），再重开输入流并 `seekInput` 到该位置续传；429 按 `Retry-After` 退避；暂停/取消、4xx 业务错误、需改密码不重试。顺带修掉旧 `input.skip()` 返回 ≤0 仍继续发导致分片错位写坏文件的隐患。
- **上传服务**（`UploadService.kt`）：任务持久化 `uploadId`，重试与「App 重启后继续」都带上它接回同一个 `.part`；整任务级再加 2 次退避重试，覆盖 init/complete 阶段的瞬时失败。
- **护栏**：`UploadRetryPolicyTest`（4 例：退避序列、429 夹取、可重试/不可重试分类）、`UploadResumeGuardTest`（2 例：分片重试与续传链路、服务端会话 ID 持久化）、服务端 `TestUploadInitReusesSessionOnRetryWithoutID` / `TestUploadInitResumesWithExplicitUploadID` / `TestUploadInitDifferentSizeGetsNewSession`。

### Android 播放器拆分第四批（纯重构，行为不变）
- 播放列表 / 选集推进（`loadListIndex`、`findSubFor`、`subtitleKey`、`updateTitleWithIndex`、`refreshEpisodes`、`setupPlaylistButtons`）→ `PlayerPlaylistFlow.kt`；简介 / 清晰度 / 大小 / 倍速（`loadIntro`、`buildIntroText`、`updateQualityLabel`、`introSizeFallback`、`serverLabel`、`fmtSize`、`updateSpeedButton`、`persistSpeed`、`restoreSpeed`、`cycleSpeed`）→ `PlayerMediaInfo.kt`，仍以 `PlayerController` 扩展函数挂回。主文件 1272 → **1105 行**（本轮起点 2204 行，累计降约 50%）。
- 护栏随重构：`PlayerControllerSplitGuardTest` 行数阈值 1500 → 1150，新增两文件的关键函数留存断言与「不得复制回主文件」；`P2RegressionTest`（字幕跨集记住）改三文件合并读取；`i18n-baseline.txt` 的 `PlayerController.kt` 13 → 5、新增 `PlayerMediaInfo.kt: 8`。
- 回归：Android 全量单测 0 失败；服务端 `go test ./...`、`go vet ./...` 通过。

- **产物**：`release/linNasPro-server-1.18.66-windows-amd64.exe`（17,526,272 字节，subsystem=2，sha256 `e6dde15e…c297f183`）；`release/linNasPro-2.4.48-release.apk`（7,451,363 字节，sha256 `f878f195…c4d8fc1c`）。

## Web 2.5.34 / 服务端 1.18.65（2026-12-11）

聚合范围顶部改两行、保险箱统计行贴底。

- **聚合范围顶部两行**：「我的收藏 / 我的合集 / 文件分享 / 回收站」与「我的文件」统一为两行结构——第 1 行范围路径（`全部存储库 › 我的收藏`，图标随范围切换），第 2 行工具条（类型胶囊 + 搜索 + 名称排序 + 升降序 + 列表/网格 + 全选 + 最近）。此前聚合范围只有一行、且缺少「最近」按钮。
- **保险箱统计行贴底**：`.vault__body` 由块级流改为 flex 列，`.vault__stats` 的 `margin-top: auto` 才真正生效。此前统计行紧跟最后一张文件卡片，上边框压到卡片上；现在文件少时被推到内容区底部，文件多时整块内容区滚动、统计行 sticky 贴底，与「我的文件」`.browse__main` 同形态。
- **回归**：`vue-tsc -b` 通过；`aggregate` / `vault-series-layout` / `vault-batch` 共 27 例 E2E 全绿，新增「路径行 y 严格小于工具条行 y」「统计行距最后一张卡片 > 120px」等断言。
- **产物**：`release/linNasPro-server-1.18.65-windows-amd64.exe`（17,522,176 字节，subsystem=2，sha256 `9c58ad92…79469f`）。

## 2.4.47 (versionCode 258) — 2026-12-11

### Android（纯重构，行为不变）
- **PlayerController.kt 拆分第三批**：手势与错误处理再搬出 9 个函数、约 130 行 → 新文件 `PlayerGestureAndError.kt`。手势装配 `buildGestureController`、长按倍速 `startLongPressSpeed`/`endLongPressSpeed`、亮度桥接 `currentBrightness`/`setBrightness`、快进快退 `seekBy`、播放错误面板 `showPlaybackError`、重试 `retryPlayback`、外部播放器 `openExternalPlayer`，同样以 `PlayerController` 扩展函数挂回。主文件 1419 → **1272 行**（本轮起点 2204 行，累计降 42%）。
- 可见性只放宽 6 个成员：`videoW`、`videoH`、`audioManager`、`showControls`、`toggleControls`、`togglePlay`，加上前两批已有的 `longPressSpeed`/`longPressing`。
- 护栏随重构：`GestureTuningGuardTest`（长按倍速读设置档位）与 `SheetUnificationGuardTest`（5 个弹层关 Material 拖拽 + 共享 `rememberSheetDragState`）改为「三文件合并计数」；`i18n-baseline.txt` 的 `PlayerController.kt` 20 → 13、新增 `PlayerGestureAndError.kt: 6`；`PlayerControllerSplitGuardTest` 增加第三批 9 个函数的留存断言与「手势块不得复制回主文件」。
- 回归：Android 全量单测 0 失败、`:app:lintDebug` 通过。

## 2.4.46 (versionCode 257) — 2026-12-11

### Android（纯重构，行为不变）
- **PlayerController.kt 拆分第二批**：再搬出 21 个函数、约 296 行。播放进度 / 转码 / 媒体准备（`saveProgressToServer`、`prepareMedia`、`tryPlaybackFallback`、`reloadTranscode`、`seekToLogical`、`loadMediaDuration`、`logicalPosition/Duration`、`thumbUrlFor`、`vaultUrlFor`）→ 新文件 `PlayerProgressTranscode.kt`；全屏 / 旋转 / 画面比例 / 画中画（`enterFullscreen`、`exitFullscreen`、`toggleRotationLock`、`cycleResize`、`restoreUiPrefs`、`applyMirror`、`applyDetailCollapsed`、`supportsPip`、`pipParams`、`enterPictureInPictureIfPossible`、`onUserLeaveHintEnterPip`）→ 新文件 `PlayerWindowController.kt`。两者与第一批一样以 `PlayerController` 扩展函数挂回，主文件 1716 → 1419 行。
- **两个新文件放在 `com/linnaspro/app/` 根包而不是 `ui/player/`**：它们直接调 `client.*` 取流地址与上报进度，按 `DataAccessGuardTest`「ui 层不得直连 HTTP 客户端」的约定，控制器属于数据侧而非界面层。仍然只做 5 个新成员 `internal`（`TRANS_CODE`/`PREF_*` 常量本就 `internal`，改为显式 `PlayerController.` 前缀引用）。
- 护栏随重构：`P2RegressionTest`（音轨换集 / 按 Home 进 PiP）与 `DbThreadingTest`（播放页主线程查库）改为「主文件 + 新文件」合并读取；`i18n-baseline.txt` 的 `PlayerController.kt` 33 → 20，新增 `PlayerProgressTranscode.kt: 3`、`PlayerWindowController.kt: 10`；新增 `PlayerControllerSplitGuardTest`（主文件 ≤1500 行 + 两个拆分文件的关键函数仍在）。
- 回归：Android 全量单测 0 失败、`:app:lintDebug` 通过。
- 拆分脚本踩坑记录：按花括号配对找函数边界会把 `private fun x(): Boolean =`（表达式体、无花括号）一路吞到下一处 `{`，误切主文件；改为「遇到下一个成员声明即停」的解析器才对。

## Web 2.5.33 / 服务端 1.18.64（2026-12-11）

保险箱交互与浏览体验收尾：布局压缩、批量操作复用与按类型滚动加载。

- **保险箱布局**：底部进度行压缩到 26px，与「我的文件」底部口径一致；侧栏「我的系列」改为「我的合集」同层级单入口，不再展开具体系列；顶部工具栏改两列 grid 单行；系列分类 chip 从 `</style>` 之后移回 scoped style，改成分段胶囊 + 数量徽标。
- **批量操作**：保险箱多选复用「我的文件」底部悬浮条 `SelectionBar.vue`（移动/复制/导出/打包/加入系列/删除），勾选框可点，普通点选与 Ctrl/Shift 多选逻辑保留；删除原 `.vault__batch`。
- **浏览体验**：聚合工具条 `nowrap` 横向滚动；按类型页新增滚动自动追加下一页；`KindBrowser` 加载更多按钮加 `data-testid="type-load-more"`。
- **回归**：E2E 断言同步更新（`aggregate.spec.ts` 滚动加载与 nowrap、`vault-batch.spec.ts` 复用条与勾选框、`vault-series-layout.spec.ts` 侧栏单入口与分类胶囊）。
- **产物**：`release/linNasPro-server-1.18.64-windows-amd64.exe`（subsystem=2，sha256 `4470f056…64bcb`）。

## 2.4.45 (versionCode 256) — 2026-12-10

### Android（纯重构，行为不变）
- **PlayerController.kt 拆分第一批**：把「选集 / 倍速 / 字幕 / 音轨 / 更多 / 设置 / 通用选项 / 睡眠定时」这 22 个弹层函数（约 430 行）整体搬到新文件 `ui/player/PlayerSheetsController.kt`，以 `PlayerController` 的扩展函数挂回。主文件从 2204 行降到 1716 行，只保留播放内核（进度、转码、手势、生命周期、播放列表）。
- 被弹层共用的成员（`handler`、`uiState`、`playlist`、`playIdx`、`subtitles` 等 42 个）可见性由 `private` 放宽为 `internal`；`SLEEP_PRESETS`/`PREF_SUBTITLE`/`PREF_AUTOPLAY_NEXT` 同步 `internal`。
- ui 层数据访问守卫要求界面不直连 HTTP 客户端：新文件用到的 `client.subtitles` / `client.absoluteUrl` 由主类 `fetchSubtitleTracks()` / `absoluteUrlOf()` 代转，ui 层仍然零 `client.` 调用。
- 护栏随重构更新：`SheetUnificationGuardTest` 合并两文件计数（5 个 BottomSheetDialog / isDraggable / rememberSheetDragState）；`FeedbackAndTicketGuardTest` 与 `P2RegressionTest` 的字幕/音轨断言改为两文件合并；`i18n-baseline.txt` 的 `PlayerController.kt` 由 36 降到 33，新增 `PlayerSheetsController.kt: 3`。
- 回归：Android 全量 **771 例 0 失败**、`:app:lintDebug` 通过（`abortOnError=true`）。

## Web 2.5.32 / 服务端 1.18.63（2026-12-10）

隐私保险箱改造收尾：底部进度栏、安全交互、批量操作与规模性能一起落地。

- **布局与质感**：导入进度移到内容区底部统计行，与「我的文件」底部口径一致；页头状态 chip、两行工具条、三栏内容区、左栏快捷系列与类型色块统一，保留深浅主题与窄屏布局。
- **安全与交互**：解锁后展示会话倒计时；检测未加密旧文件并提供条件入口；重复副本删除改为二次确认；修正键盘导航与 Escape/Delete 作用域，避免误删与光标串线。
- **批量与筛选**：新增 Ctrl/⌘/Shift 多选、Ctrl+A、批量移动/复制/导出/打包/加入系列/删除；服务端新增 `/api/vault/flat`，支持名称/类型/时间/大小筛选、排序与分页，前端搜索 220ms 防抖、滚动追加下一页，替代长目录递归扫描。
- **性能与稳定性**：弹窗改为按需挂载；重复扫描改 `PollBackoff`（隐藏页降频、失败退避、成功复位）；缩略图失败集合加 LRU 上限；系列快捷入口支持播放全部与图片幻灯片。
- **回归**：服务端 `go test ./...` / `go vet ./...`、Web `vue-tsc -b --force`、Vitest 69 文件 488 例、保险箱 E2E 17 例全绿。全量 E2E 中 6 例历史基线失败已用干净工作树复核，与本次改造无关。
- **产物**：`release/linNasPro-server-1.18.63-windows-amd64.exe`（subsystem=2，sha256 `b091323e…befeb`）。

## 2.4.44 (versionCode 255) — 2026-12-10

### Android
- **继续观看卡片支持左右滑移除**：媒体页「继续观看」每张卡左/右滑露出红色「移除」背景，松手超过阈值即从服务端删除该条播放进度（复用 `POST /api/playback` 的 `position=0` 删除分支），本地立即消失并 toast 提示。
- **播放器面板空态**：字幕/音轨二级面板在没有可选项时不再只有一条孤零零的「关闭」行——渲染统一 `EmptyStateView` 空态并提示「字幕文件放在视频同目录即可自动识别」；选集面板搜索无结果同样换成带插画空态（原来只是灰字）。横屏面板同步支持。
- 新增护栏 `WatchSwipeGuardTest`（4 例）：滑除必须走服务端删除分支、不得硬编码颜色、空态分支与双语文案不得被绕过。

## 服务端 1.18.60 重新打包（2026-12-10）：exe 图标 + 品牌标识

- **exe 文件图标**：此前 `linNasPro-server.exe` 在资源管理器 / 任务栏里是 Go 默认的空白图标（托盘图标虽有，但那是运行期 `LoadImageW` 加载的内嵌 ICO，不是 PE 资源）。现在新增 `server/tools/genrsrc`——纯标准库、离线可用的 COFF 资源对象生成器，把 `assets/linNasPro.ico` 打包成 `server/rsrc_windows_amd64.syso`（`.rsrc$01` 目录树 + `.rsrc$02` 六个尺寸 16/24/32/48/64/128 的 32bpp 图像，数据项用 `ADDR32NB` 重定位），Go 链接器按 `-H windowsgui` 构建时自动并入 `.rsrc` 段。校验：`TestRsrcObjectWellFormed` 解析 syso 的 COFF 头 / 段表 / 组图标条目，尺寸与 ICO 目录必须一一对应；成品 exe 用 `ExtractAssociatedIcon` 取出 32×32 图标比对。
- **README 品牌标识**：`docs/brand/linNasPro-logo-256.png`（与 `server/assets/app-icon.png` 同源，居中裁方后缩放到 256/64px）作为 README 右上角图标。
- **产物**：`release/linNasPro-server-1.18.60-windows-amd64.exe` 同版本重打（内容为 1.18.60 源码 + 图标资源），SHA256 见同名 `.sha256`。

## 服务端 1.18.57（2026-12-10）

- **转码播放/下载现在带字幕了**：mkv 等容器内嵌软字幕此前在转码路径（mkv 无法直接流式播放时）被 ffmpeg 直接丢掉，转码出的 mp4 下载后无字幕。现在 `streamVideo` 加 `-map 0:s? -c:s mov_text`，内嵌字幕随转码进入 mp4，下载的文件（VLC 等外部播放器）能直接显示；无字幕轨的视频不受影响（`?` 可选映射）。浏览器页内播放仍走 `/api/subtitle` 的 WebVTT 轨（Chrome 不渲染 mp4 内嵌字幕，两条路互补）。转码缓存键升 v2，旧的无字幕缓存自然失效重新生成。回归：`transcode_subtitle_test.go`（mkv 内嵌 srt → 转码产物 ffprobe 验 mov_text 字幕流）。

## Android 2.4.41 / vc251→252（2026-12-10）

「B. Android 体验收尾」四项（B1 / B2 / B5 / B6）。

- **B1 播放器弹层手势统一**：竖屏 5 个底部弹层（选集 / 更多 / 设置 / 选项 / 消息）此前是 `BottomSheetDialog` + Material 自带拖拽，阻尼与阈值和应用内其他弹层不一致。现在 Material 拖拽关闭（`behavior.isDraggable = false`），下拉统一走共享的 `rememberSheetDragState` / `SheetDragHandle`（与 `ActionSheet`、`DirBrowserSheet` 同一套：拖动跟随、96dp 阈值、松手回弹）。
- **B2 排序菜单改 Compose**：文件页排序从 `PopupMenu(ctx, headerCompose)`（View 层系统菜单，圆角/字号/深浅主题都不跟令牌）改为 `ChoiceSheet`，带当前项勾选；新增 `files_sort_by` 中英文案。多选条与多选浮条本已是 Compose，补齐大字体省略。
- **B5 空间附件保存目录统一**：`SpaceActivity.pickLibrary` 的目录浏览原先「每进一层重开一张 ActionSheet」，没有面包屑、不能回根、不能在当前目录直接保存。现改为与保险箱/存储库共用的 `DirBrowserSheet`（面包屑 + 回上级 + 根目录 + 当前目录保存）。
- **B6 大字体不再硬裁**：仓库内 5 处 `LinNasType.TITLE` 标题补齐 `maxLines = 1` + `TextOverflow.Ellipsis`（`HomeScreen` / `SecurityCenterScreen` / `TransferScreen` / `SeriesCover` / `VaultScreen`），`HeaderTextButton` 加省略号并限制最大宽度（160dp），避免 1.3× 字号下把右侧图标挤出屏幕。
- **护栏**：新增 `SheetUnificationGuardTest` 3 例（5 个弹层必须关 Material 拖拽且挂共享 drag、`PlayerSheetCard` 必须用共享拖柄、保存目录必须走 `DirBrowserSheet`）与 `LargeFontGuardTest` 4 例（所有 TITLE 标题必须有 `maxLines`、页头文字按钮与多选计数必须省略、排序不得再用 `PopupMenu`）。
- **产物**：`release/linNasPro-2.4.41-release.apk` 与 `release/android-version.json`（App 内可检查到更新）。

## Android 2.4.40 / vc250→251（2026-12-09）

质量基线三件（A3 / B3 / B4），配套服务端「分享链接一次性下载票据」（C3，随下次服务端发版生效）。

- **A3 lint 变成真门禁**：`app/build.gradle.kts` 的 `lint { abortOnError = true; baseline = lint-baseline.xml }` 本就是硬失败，缺的是"没人守着它不被改回去"。新增 `LintGateTest` 3 例：lint 块必须保留 `abortOnError = true` 与基线引用、CI 必须真的调用 `:app:lintDebug`、`lint-baseline.xml` 的问题数不得超过 487（基线只能减不能加，禁止 `--update-baseline` 把新问题合法化）。
- **B3 进程重建不再丢界面状态**：`rememberSaveable` 从 3 处铺到 7 处——播放器轨道/字幕搜索框（`PlayerSheets.kt` 两处 query）、保险箱顶部菜单（`VaultScreen.kt`）、目录选择与文件系统目录选择面板的当前路径/新建名称（`DirBrowserSheet.kt`、`FsDirPickerSheet.kt` 共三处）。旋转屏幕或进程被杀后，用户已经输入的内容与所在目录不再清空。新增 `RememberSaveableGuardTest` 2 例（调用数棘轮 ≥7、PlayerSheets 不得退回 `remember`）。
- **B4 主题兜底色不再写死**：`ThemeColors` 原先用 `0xFF88919F` 常量兜底，十套主题明暗差异下浅色主题会变成"深灰字压浅底"。改为取平台 `?android:attr/textColorSecondary`（随当前主题明暗），取不到才退回 `Color.GRAY`。新增 `ThemeFallbackGuardTest` 2 例（不得出现 ARGB 字面量、必须引用平台属性）。
- **C3 分享链接改为一次性票据（服务端）**：`GET /s/{id}` 分享页上的下载按钮不再输出 `?dl=1` 直链（该链接含明文密码且长期可用、可被转发/日志记录），改为 `GET /api/share/{id}/ticket?pw=&p=` 换 60 秒、16 字节随机、**兑换即焚**的票据，`GET /api/sl/{ticket}` 兑换时才扣下载次数并 `http.ServeContent` 支持 Range。`/api/share/{id}/raw?dl=1` 现在直接 403 提示"请使用分享页上的下载按钮"。新增 `share_ticket_test.go` 11 例 + 改写 2 例既有分享下载测试。**服务端 1.18.55 已发版**：`release/linNasPro-server-1.18.55-windows-amd64.exe`（从提交 `e34ca786` 干净工作树构建，不含工作区里并行会话未提交的改动；已过 `check-exe-subsystem.ps1` GUI 子系统校验，冒烟验证 `/api/health` 报 1.18.55、`/api/share/{id}/ticket` 与 `/api/sl/{ticket}` 均按预期 404 且文案正确）。
- **护栏总数**：新增 7 例（LintGate 3 + RememberSaveable 2 + ThemeFallback 2）。Android 全套 124 suite / **760 例 0 失败**。

## Android 2.4.39 / vc249→250（2026-12-09）

播放设置新增两个自定义档位；配对的一次性票据经复核确认早已具备，此处补记录。

- **长按临时倍速可选 1.5x / 2x / 3x / 4x**：此前长按视频固定 2 倍速。现在「播放设置 → 长按临时倍速」四档可选并记忆（`player_longpress_speed`），松手仍立即恢复原速。
- **亮度灵敏度与音量分开**：此前音量与亮度共用一个「手势灵敏度」。现在左半屏上下滑（亮度）有独立的低 / 中 / 高三档（`player_brightness_sens`），右半屏（音量）保持原档——避免「调音量顺手、调亮度太冲」。
- **配对一次性票据（复核结论）**：`server/paircode.go` 自 2.4.28 起已是 120 秒短时效、绑定签发者身份、`Take` 单次消费的配对码，二维码/广播/公开接口都不含凭据，`POST /api/pair/claim` 用它换全新会话；已有 10 例 Go 单测（单次使用、过期、池上限、公开接口不泄露、claim 换会话）与 `PairClaimTest` 8 例。本批未新增服务端代码。
- **已知残余**：≤2.4.27 的老客户端仍走「配对码直接升级成长期会话」的兼容路径（令牌即码值），建议下个大版本移除该兼容。
- **护栏**：新增 `GestureTuningGuardTest` 4 例（长按倍速必须读设置不得写死 `2f`、亮度必须用独立灵敏度、两个新档位必须有持久化键、中英文案齐全）；`PlayerSettingsStoreTest` 增 2 例。Android 全套 753 例 0 失败。
## Android 2.4.38 / vc249（2026-12-09）

「剩下的三件」一起收口：一次性直链、字幕样式、提示与空态。

- **一次性下载票据（评审安全 #16）**：新增 `POST /api/downloads/ticket`（登录后签发 60 秒短票据）与 `GET /api/dl/{ticket}`（免 token、兑换即焚、支持 Range）。「复制直链」改为先签票据再复制，浏览器/第三方点开就能下——此前 `/api/raw` 必须带 `X-Token` 头，浏览器打开只会 401。票据只记录虚拟路径，兑换时重新校验保险箱/排除/回收站，文件在 60 秒内被移走也会被拒。服务端代码已提交，随下次服务端发版出包。
- **字幕背景可调并记忆**：播放设置新增「字幕背景」三档（无底 / 半透明 / 实底），与已有的字号档一起落 `linnas_ui`；`applySubtitleStyle()` 现在同时设置字号（`setFractionalTextSize`）与 `CaptionStyleCompat`（白字 + 描边 + 底色），亮画面上也能看清。
- **提示与空态确认收口**：全仓业务代码已无 `Toast.makeText`（只剩 `Snack.kt` 在拿不到 Activity 时的兜底），空态插画只有 `ui/common/EmptyState.kt` 一处实现——两条都用护栏钉死，防止回潮。
- **护栏**：新增 `FeedbackAndTicketGuardTest` 4 例（直链必须走票据、字幕背景必须持久化并应用、轻提示不得用 Toast、空态插画只能一处）；服务端新增 `dlticket_test.go` 6 例（一次性、过期、签发清理、兑换端到端含 Range/二次兑换 404、目录与不存在路径拒绝）。Android 全套 747 例、`go test ./...` 全绿。
## Android 2.4.37 / vc248（2026-12-09）

上传相册内容改用系统「照片选择器」，不再要全库权限。

- **上传不用再交出整个相册**：点上传按钮先选来源——「照片和视频」走系统自带的照片选择器（Android 13+ 原生界面，只把选中的那几张交给 App），「其他文件」仍走系统文档选择器。此前 `READ_MEDIA_IMAGES/VIDEO` 在安装时就声明为全库读取，等于把整个相册的读取权交给 App。
- **`READ_MEDIA_*` 只留给相册备份**：备份需要遍历全库，绕不开这个权限，但只在「开启备份 / 立即备份」时才弹框申请；Android 14 额外申请「仅选择部分照片」（`READ_MEDIA_VISUAL_USER_SELECTED`），选部分照片也能备份。
- **护栏**：新增 `PhotoPickerGuardTest` 4 例——上传入口必须用 `PickMultipleVisualMedia`、`MainActivity` 不得出现任何 `READ_MEDIA_*`、只有 `BackupActivity.kt` 可以申请全库权限、清单必须带 `READ_MEDIA_VISUAL_USER_SELECTED` 且旧权限带 `maxSdkVersion=32`。全套单测 743 例通过。

## Android 2.4.36 / vc247（2026-12-09）

缩略图、保险箱系列连播、进程被杀后回到原处，三件事一起收口。

- **缩略图统一走 `loadThumb`**：新增 `ui/Thumbs.kt`（`thumbRequestSize` + `ImageView.loadThumb`），按控件实测尺寸解码、`INEXACT` 精度允许缓存复用，尺寸夹在 64–1024；媒体/文件列表与详情栏/保险箱/合集共 8 处加载点全部改道，`ImageLoader` 显式把内存缓存设为可用内存 25%。此前直接 `load(url)` 按原图尺寸解码，几十张同屏时内存峰值与 GC 抖动明显。
- **保险箱系列连播**：`seriesQueueOf()` 按系列内顺序取音视频条目组播放队列，点任一集即从该集起播、播完自动下一条，上一集/下一集就是系列内前后项（此前只按同目录兄弟文件组队列，跨目录的系列播完就停）；系列里点图片则整组交给看图页左右滑。
- **进程被杀后回到原处**：文件页保存当前 vpath（`MainActivity.onSaveInstanceState` + `FileTabController.restorePath`，libs 到位后重建库与逐级面包屑再 `loadDir()`），保险箱保存所在子目录（`VaultActivity.STATE_VAULT_PATH`）。只记路径不记密码，解锁口径不变。
- **护栏**：新增 `ThumbLoaderGuardTest`（热点 5 文件必须走 `loadThumb`、`ImageLoader` 必须有内存缓存上限）、`ThumbRequestSizeTest` 4 例、`VaultSeriesLogicTest` 新增系列队列 2 例；全套单测通过。

## Web 2.5.31 / 服务端 1.18.62 / Android 2.4.43（2026-12-10）

个人中心细节修复 + 本地相册上传：补上上一版被反馈的四处体验问题。

- **Web 顶栏头像菜单对齐**：「个人中心」此前用 LnBtn 渲染，内部 `justify-content:center` + 文字不撑开，导致图标+文字居中，和其余左对齐菜单项对不上。用 `:deep()` 压过其 scoped 样式，改为左对齐并撑开文字。
- **Web 用户与权限背景**：用户管理是设置页里唯一没套 `SettingsSection` 的视图，列表行直接浮在页面白底上。给 `.set__users` 补上和其他分节一致的卡片底色、描边与圆角。
- **Android「我的」页显示头像**：顶部 profile 卡的通用图标改为按头像直链加载真实头像（无头像时回退显示名/登录名首字母）。`auth/me` 补 `displayName`/`avatarUrl`/`avatarVersion` 字段，相对路径在端上拼成带 token 的绝对直链；单用户模式另走 `/api/auth/profile` 补取，回到前台即刷新。
- **Android 个人中心「无效选项」修复**：根因是 `SubRow` 无条件渲染右箭头 chevron——三行只读信息（登录名/角色/头像）看着像可点菜单项，点了却没反应。改成箭头只在 `onClick`/`onLongClick` 存在时显示。顺带修「修改显示名」打开时草稿为空的问题（现在带入当前显示名）。
- **双端本地相册上传**：Web 头像选择器加「本地图片」按钮 + file input，Android 加系统照片选择器（`PickVisualMedia`，13+ 免权限），选完都走原有的 1:1 居中裁剪 → 256×256 JPG → 上传链路，Web 限制 5MB、非图片拒绝；裁剪预览/确认/破缓存逻辑复用。
- **回归**：Web 新增 e2e 2 例（本地图片上传走裁剪链路、头像菜单项左对齐）；`go test ./...`、Android 全量单测、`vue-tsc -b`、Vitest 484 例、全量 e2e 242 例全绿。
- **产物**：`release/linNasPro-server-1.18.62-windows-amd64.exe`（subsystem=2，sha256 `84bcedef…d762916`，内嵌 `index-CfQm4rdz.js` / `BrowseView-LWMCYASN.js`）；`release/linNasPro-2.4.43-release.apk`（R8 签名包，sha256 `04321c97…f50d58f6`，`android-version.json` 已更新到 vc254）。

## Web 2.5.30 / 服务端 1.18.61 / Android 2.4.42（2026-12-10）

个人中心 + 用户管理完善：双端共用一套账号接口，头像可直接从存储库挑。

- **服务端新增个人资料与头像接口**：`GET/POST /api/auth/profile` 读写 `displayName`，`POST/DELETE /api/auth/avatar` 上传/恢复头像，`GET /api/auth/avatar?id=&v=` 出图（带版本破缓存、5 分钟私有缓存）。头像是端上从存储库选图后裁成 256×256 的 JPG，服务端只校验类型/5MB 上限并重编码落 `DataDir/avatars/{userId}.jpg`——不存库内 vpath，避免文件被移动/删除后头像挂掉。新字段全部 `omitempty`，旧 `users.json` 无需迁移。
- **用户管理的真 bug 与护栏**：`handleUsersUpdate` 此前**根本不接 `disabled`**，全仓也没有 `SetDisabled`——Web 的「停用/启用」按钮是空操作。现在补上字段与 `SetDisabled`（停用立即吊销该用户全部会话）；补「最后一个管理员不得降权」（`DeleteUser` 早有此保护，`SetRole` 没有）、禁止自停用/自删、管理员重置密码后置 `mustChangePassword`；`/api/users` 列表补 `displayName`/头像/`mustChangePassword`。
- **Web 个人中心**：新路由 `/#/profile`，顶栏头像可点开菜单进入；页面含头像大卡、显示名编辑、账号信息、改密/会话/锁定/退出与管理员入口。头像选择器走 `/api/files/by-kind?kind=image`（按库筛选 + 翻页 + 缩略图），选中后 1:1 居中裁剪（缩放滑块）再上传。用户管理列表同步显示显示名、头像与「待改密」状态。
- **Android 个人中心**：`ProfileActivity`（我的 → 个人资料与头像）复用 `DirBrowserSheet` 浏览存储库图片，选中后居中裁剪上传；`ClientProfile.kt` 封装 profile/头像接口；用户管理补显示名、头像、状态列与停用/启用动作。中英文案齐全。
- **审计**：`修改个人资料` / `更换头像` 写入现有操作日志。
- **回归**：服务端新增 `profile_test.go`（头像往返、非法输入、停用吊销会话、角色护栏、auth/me 字段）；Web 新增 `e2e/profile.spec.ts` 3 例（资料与显示名、选图裁剪上传恢复、停用提交）。`go test ./...`、Android **767 例**、`vue-tsc -b`、Vitest **68 文件 484 例**、全量 e2e **240 例全绿**。
- **产物**：`release/linNasPro-server-1.18.61-windows-amd64.exe`（subsystem=2，sha256 `645d8b17…7d09b`，内嵌 `index-DY0WQRl7.js`）；`release/linNasPro-2.4.42-release.apk`（R8 签名包，sha256 `0998b681…30880d0c821`，`android-version.json` 已更新到 vc253）。

## Web 2.5.29 / 服务端 1.18.60（2026-12-10）

目录静默同步的两个真缺陷：大目录翻页被砍、网络抖动整页报错。

- **静默同步把翻过的页砍掉，还静默丢选中**：`refresh({ silent: true })` 原来一律 `entries = r.entries`，请求只取首页 2000 条。目录 3000 项、点过「继续加载」后，下一次轮询就把列表打回 2000，紧接着按首页名字集清选中——后 1000 项的选中被无声删掉，批量移动/删除少做了却没提示。现在 silent 按 `Math.max(LS_PAGE, 已加载条数)` 请求；服务端若仍限制单页条数则保留已加载尾部，选中按合并后的列表清理。
- **一次网络抖动把整页换成「目录读取失败」**：catch 原来无条件 `exists = false; entries = []`，模板 `v-else-if="!store.exists"` 直接渲染 LnErrorState。现在 silent 失败只记 `syncError`，列表原样保留，页头给一条「同步失败，仍显示上次列表」+ 重试按钮；下一次成功自动清除。非静默刷新（导航、手动重试）仍是整页错误态，行为不变。
- **轮询降频 + 退避**：4s → 10s；失败按 8/16/32s 退避；后台标签页不发请求，回前台立即刷一次。
- **总览缓存不再被轮询打掉**：`invalidateOverview()` 只在非 silent 刷新时调用。原来每 4 秒清一次 5s TTL，左栏/页头会反复重取 `/api/overview`。
- **回归**：单测 +6（`browse.test.ts`：翻页保留、尾部合并、选中保留、失败不清屏、告警清除、缓存失效），e2e +1（`browse-sync.spec.ts`：失败保留列表 + 轻提示 + 恢复后消失）。Vitest **68 文件 484 例**、`vue-tsc -b`、全量 e2e **237 例全绿**。
- **产物**：`release/linNasPro-server-1.18.60-windows-amd64.exe`（subsystem=2，sha256 `4eda11a7…44e4a7`，二进制内已核到 `index-BBcatdU1.js` 与 `BrowseView-DcjKM1VG.js`）。

## Web 2.5.28 / 服务端 1.18.59（2026-12-10）

下钻工具条分隔线 + 文件分享两态重做。

- **下钻工具条丢了分隔线**：上一批把下钻工具条从页头挪到「工具条那一格」时，只搬了内容没搬样式——`.browse__head` 有 `border-bottom` 与 `--l-surface` 底色，`.browse__comboslot` 没有，于是工具条与内容区糊成一片。补齐后两者视觉完全一致。
- **文件分享列表：五个文字按钮把行挤成三行**。根因是行用 `grid-template-columns: 30px 1.2fr auto 2fr auto`，而勾选框存在时子项有 6 个——操作列落进隐式列，宽度只剩几十像素，五个「复制 / 二维码 / 改码 / 统计 / 撤销」竖成一摞，名称和字段同时被压成「家…」。现在改成两行式 flex 行：第一行名称 + 右侧图标操作（5×28px，带 `title` / `aria-label`），第二行来源 · 状态 · 有效期/下载/访问；不再有隐式列，也不再靠省略号糊过去。
- **文件分享网格：按钮同样挤成一条，且满屏红框**。改成「顶部一行（勾选 + 状态标）→ 图标 → 名称 → 元信息 → 分隔线 → 操作」：勾选与状态标不再绝对定位压住图标；复制保留文字（主操作），其余四个纯图标；撤销只把图标染危险色，四张卡同时挂红框会把整页衬得像告警面板。
- **契约不变**：`share-card-copy/qr/edit/stats/revoke/thumb`、`.sharecard__check`、`.sharecard__status` 全部保留，`browse-aggregate-consistency` / `aggregate` / `combo` 三套 61 例原样通过。
- **回归**：Vitest 68 文件 478 例、`vue-tsc -b`、全量 e2e **236 例全绿**。
- **产物**：`release/linNasPro-server-1.18.59-windows-amd64.exe`（subsystem=2，sha256 `848a9357…94e4`，二进制内已核到 `index-DWyCUVNj.js` 与 `BrowseView-TdMHhRmQ.js`）。

## Web 2.5.27 / 服务端 1.18.58（2026-12-10）

「整个我的文件」第四批：规模性能；另修一处下钻标题层级回归。

- **下钻时页面标题仍是「我的收藏 / 我的合集」**：上一批为了让下钻时也有标题，把整块页头让给了 ComboView 的 Teleport 槽，结果收藏夹名 / 合集名直接顶替了页面标题——用户进了容器就不知道自己在哪个范围。现在页头常驻（`h1` 恒为范围名），下钻工具条独立占「工具条那一格」（`grid-column: 2 / row 1`），容器名在里面降为 `h2` 次级标题，与返回键、操作、分类同排。`combo.spec.ts` 两条用例加了门禁：`agg-scope-title` 必须是范围名、`combo-title` 必须是 `H2` 且在 `#browse-combo-slot` 内、整页只有一个 `h1`。

- **按类型页虚拟滚动**：类型页此前一次渲染全部已加载条目（每次 80，「加载更多」还会继续追加），每行都挂一张 320px 缩略图，翻到几百项就开始掉帧。现在复用文件列表那套窗口数学（`virtualWindow`，阈值 `VIRTUAL_MIN=120`），只渲染可视区 ± overscan，上下用等高占位撑起滚动高度；缩略图请求量随之被自然限流，不再需要额外并发闸门。键盘 `End` 落到第 300 项时会先按行高把目标行滚进窗口再定位（`ensureTypeRendered`）。
- **列表态缩略图按显示尺寸取图**：列表行只显示 34px 小图，却一直拉 320px；改成列表 96px（2x DPR）、网格 320px。同屏几十行时省下的解码与带宽很实在。
- **常驻弹窗按需挂载**：新建收藏夹 / 上传冲突 / 修改分享链接 / 分享二维码 / 详情 / 移入保险箱 / 恢复位置 / 合集选择 / 收藏夹选择 / Zip 预览这 10 个弹窗此前一直挂在模板里，从不打开也要跟着 BrowseView 建组件实例与 watcher。改成「首次打开才创建，之后保持挂载」——关闭动画仍由 `LnModal` 内部的 `Transition` 负责，观感不变。
- **抽出 `useComboDrill`**：下钻状态从 `ref` + 回填 watcher 改为**从 URL 派生**的 computed，URL 成为唯一真相，彻底消掉「scope watch 先清空、drill watch 再装回」的声明顺序依赖（挪一下 watch 就会刷新丢下钻）。`enter/close` 的 back-vs-replace 语义与名字回填一并搬进去，8 例单测覆盖深链、非法参数、后退、改名。
- **抽出 `useBrowseBatch`**：批量进度与「失败项逐项重试」的状态机独立成模块，6 例单测覆盖不确定态、失败不收起、只重跑失败项、重试再失败时清单收窄。
- **顺带修掉一个网格行高测量漏洞**：切到网格视图时此前从未重新量行高（只在条目数变化与窗口 resize 时量），`itemH` 停留在列表的 54px，导致虚拟滚动的总高度算短、滚动条撒谎。现在切视图也会重新测量。
- **回归**：Vitest **68 文件 478 例**（+2 文件 +14 例）、`vue-tsc -b`、全量 e2e **236 例全绿**（新增 1 条：300 项时只渲染可视窗口且 `End` 能到最后一项；`performance.spec.ts` 的网格用例改成按真实可滚高度滚动，不再写死 24000px——那个像素值正是靠上面那个测量漏洞才成立的）。服务端代码未变，1.18.58 只是因 UI 内嵌重新出包（1.18.57 是并行会话的转码字幕发版，未覆盖）。产物 `release/linNasPro-server-1.18.58-windows-amd64.exe`（subsystem=2，sha256 `2d754d85…08e3`，二进制内已核到 `index-DFmbJEkN.js` 与 `BrowseView-DvlaOrTr.js`）。

## Web 2.5.26 / 服务端 1.18.56（2026-12-09）

「整个我的文件」第三批：操作闭环 + 四处下钻/选中态修复。服务端版本从 1.18.55 提到 1.18.56，只因为 UI 内嵌要重新出包，同时把工作树里已通过 `go test ./...` 的并行改动（收藏/合集/回收站列表分页、`GET /api/shares/qr`）一并带进产物。

- **目录内搜索**：工具条新增「在本目录内搜索…」，只过滤当前目录已加载的条目（不再只靠类型筛选）。关键词存 `store.keyword` 且**不持久化**——`open` / `enter` / `goUp` / `jump` 四处换目录都会清空，否则进子目录先看到一片空白像是目录坏了。无命中时空态说清「搜的是什么、目录里一共几项」并给「清除搜索」；类型筛选 + 关键词并存时两条原因都写出来。
- **类型页键盘导航**：按类型页（`scope=type:*`）此前只能鼠标点。现在 ↑↓ 落位（未选中时正向选首项、反向选末项）、Home/End 到两端、Enter 打开；作用域与文件列表、聚合范围三套互斥（`typeNavEnabled`），弹窗/播放器/查看器打开时自动让位。
- **批量失败可逐项重试**：`runPerItem` 收集 `failedPaths`，有失败时进度条**不收起**，挂「重试失败项」只重跑失败的那几条——以前直接收起只剩一句「N 项失败」，想重试得重新勾选一遍。
- **移动/复制可撤销**：成功后提示带「撤销」——移动把目标目录里的这批按原目录搬回，复制则删掉副本（进回收站，还能恢复）。此前做错了只能手动搬回去。
- **收藏夹/合集下钻写入路由栈**：下钻状态改由 `?drill=kind:id` 承载，刷新停在同一层、浏览器后退直接退出、链接可分享；界面仍是页内展开，不换 path、scope 语义不变。退出时自己 push 出来的走 `back()`，深链直接进来的摘掉参数（避免把用户带回站外）。容器名字**不写进 URL**，由已加载的行回填，改名后深链不会显示旧名。
- **下钻标题行不再消失**（收藏夹 / 合集各一条）：页头原先在下钻时整块让位给 Teleport 槽，只剩工具行、标题被压成 14px。改为页头保留、下钻时只把槽位换进标题行（`browse__pagehead--combo`），`ComboView` 的工具条重排成「标题行 + 工具行」两行，返回箭头与标题回到 32px 视觉基线。
- **全部文件网格选中态不再多出一个「小方块」**：`outline: 2px` + `outline-offset: -1px` 会有 1px 落在圆角外侧，四个角露出方角。统一改 1px + -1px（`LibraryGrid` / `FileEntry`），与 `AggCard` / `ShareCard` 同一写法，仍是零 `box-shadow`。
- **全部文件视图切换贴右**：根范围此前漏了列表/网格段，只有「最近」孤零零靠左。抽出 `ViewSeg.vue`（`data-testid` 契约不变），根范围按 `recent-btn` 之后的最后一项靠右渲染，同时收掉 BrowseView 里两处自写视图段（裸 `button` 回到 309 基线）。
- **回归**：Vitest **66 文件 464 例**、`vue-tsc -b`、全量 e2e **235 例全绿**。新增 4 条门禁（`batch3-loop.spec.ts`：目录内搜索、类型页键盘导航、失败项重试、移动撤销）+ 改写 2 条下钻用例（断言 drill 入栈、刷新保持、后退退出）+ `aggNav.test.ts` 新增 4 例（`drillParam` / `parseDrillParam` / `drillQuery`）。产物 `release/linNasPro-server-1.18.56-windows-amd64.exe`（subsystem=2，sha256 `3272fb12…c7af`，二进制内已核到 `index-CqXzGn6P.js` 与 `BrowseView-DQskJ9LH.js`，无残留 1.18.55 串）。

## Web 2.5.25 / 服务端 1.18.54（2026-12-09）

「整个我的文件」审查后的第二批：内容语法统一。服务端代码未变，仅因 UI 内嵌重新出包。

- **左栏计数口径统一**：库项右侧此前显示「已用容量」，同一列里一半是容量一半是数量，横向没法比。现在统一为文件数，容量挪进 `title`（「已用 512 GB / 共 1.0 TB · 3 个文件」）与右侧详情面板——那里有成对进度条，本来就更适合看容量。
- **库标识不再拼「本地」**：`driveOf()` 只对 Windows 路径返回盘符，Linux 的 `/mnt/x`、macOS 的 `/Volumes/x` 以前一律被拼成「本地 · 名称」，两个库分不清谁是谁还挤掉一截名称。盘符改成独立小标（等宽数字 + 圆角底），没有盘符就只显示库名。
- **库页状态标接入统一语法**：列表行的 `.pill` / `.pill--off` / `.pill--kind` 与网格卡的 `.libcard__badge` 三套自造写法全部改走 `AggStatusTag`——离线 `warn`、只读 `neutral`，列表行另加介质类型 `info`（`SSD` / `HDD`）；网格卡只在封面右上角保留定位样式，外观由组件统一给。`mediaType` 为 `Unspecified` 时不再渲染空壳标。
- **文件条目隐藏标同一语法**：`fe__hide` / `feg__hide` 原先各自画圆底，现在都是 `AggStatusTag`（`neutral` + 闭眼图标 + 「隐藏」文案）；网格卡保留半透明深底保证浅色缩略图上可读。
- **扁平化收口**：库卡与文件卡的悬停/选中从投影改成描边 + 底色 + `outline`（`LibraryGrid`、`FileEntry` 各清 2 处 `box-shadow`），工具条视图切换去掉 1px 投影改内描边；文件卡图标区的 `radial-gradient` + `soft-light` 混合改成单层 `color-mix` 淡染（低端 GPU 不再走慢路径，深浅主题观感一致）。
- **窄列不再牺牲库名**：库行栅格把宽度优先给名称列（`1.8fr`，容量列 160→124px），容量文案在列表行去掉「已用 / 共」两个冗余词（进度条 + 百分比已表达），`aria-label` 仍保留完整说法；状态标设 `flex: none`，窄列下先省略库名而不是把标压成「离…」。
- **回归**：Vitest **66 文件 460 例**、`go test ./...`、`vue-tsc -b`、全量 e2e **231 例全绿**；新增 2 条门禁（左栏计数口径 + 盘符标、库页状态标 `data-status` 在列表/网格一致）。同时修掉 `qa-flat-compact-independent` 里 `counter.media` 的瞬时读竞态（与本次改动无关的偶发红）。产物 `release/linNasPro-server-1.18.54-windows-amd64.exe`（subsystem=2，sha256 `efaba811…43da54`）。

## Web 2.5.24 / 服务端 1.18.53（2026-12-09）

按「整个我的文件」而非四个聚合范围重新审查后的第一批：目录深链 + 详情面板。服务端代码未变，仅因 UI 内嵌重新出包。

- **目录深链双向同步**：文件浏览此前只认 `?lib=`，进子目录、返回上一级、面包屑跳转都不写 URL，刷新和分享链接只能回库根。现在 `?lib=&path=` 与目录双向同步：进目录写回地址栏并留历史，浏览器后退把目录带回去，面包屑/左栏/「定位到所在库」用 `replace` 不重复留历史；聚合范围、类型页、合集下钻各自的 query 语义不接管，其他 query（如 `?play=`）原样保留。跳转逻辑抽到 `browseRoute.ts`（4 例单测）。
- **详情面板空态不再浪费数据**：`idleSummary` 早就算好了文件夹数、文件数、合计大小，但组件只渲染「位置」。现在空态展示三张统计卡；全为 0 时整块不渲染，守住窄屏「不要 0 值统计」的契约。
- **详情真实预览**：图片/视频条目与跨库类型行显示真实缩略图，复用聚合封面的可缩略图判定（目录/文档不拼 URL），加载失败自动回退类型图标，切换条目时重置失败态。
- **回归**：Vitest **66 文件 460 例**、`go test ./...`、`vue-tsc -b`、全量 e2e **229 例全绿**；新增 3 条目录深链门禁、2 条详情门禁，窄屏空态断言随新行为更新。

## Web 2.5.23 / 服务端 1.18.52（2026-12-09）

「我的文件」第一批：把筛选下沉到服务端，并把四个范围残留的割裂感一次收掉。

- **筛选下沉服务端**：`GET /api/favorites|collections|shares|trash` 新增可选 `q / kind / lib / from / to`（`server/aggregate_filter.go`）。关键词、类型、回收站库与时间窗在服务端过滤后再分页，`total` 与 `offset/limit` 一并回传；纯筛选不分页时也回传元信息，老客户端不传筛选参数的响应形状不变。收藏/合集先切片再 enrich，分享只构造当前页 DTO，回收站按 `.meta` mtime 排序且只有筛选需要时才读 meta，避免为筛选翻遍回收站。
- **前端接入与旧结果隔离**：`currentAggQuery()` / `aggQueryKey()` 把筛选快照纳入缓存键，`pageQuery()` 统一拼参数；关键词 220ms 防抖、下拉即时，`aggLoadSeq` 丢弃旧筛选的在途结果。深链指向未加载行时只在未筛选状态下继续翻页，筛选后没有就是没有。分页条文案同步改成「筛选在服务端完成，排序仅对已加载部分生效」。
- **三态统一**：新增 `AggStatePane.vue`，四个范围共用加载骨架 / 失败重试 / 空态。首次加载失败显示整块错误态；已有数据时失败只给一条内联错误条并保留原列表（同时跳过这轮没生效的筛选，避免空态盖住旧数据）。
- **状态标同一语法**：新增 `AggStatusTag.vue`——图标 + 文案 + 语义色 + `data-status`，收藏失效角标、分享状态/chip、回收站剩余时间统一走它；回收站剩余列按图标宽度从 76/70/60px 调宽到 96/86/84px，表头与行共用同一列定义。
- **密度自适应**：`AggScopeView` 统一列宽规则——缩略图卡（收藏/合集）180px、信息卡（分享）260px，≤720px 分别降到 132/220px，用 `min(列宽, 100%)` 兜住窄屏横向溢出；分享原先散在 `BrowseView` 里的 `:deep` 列宽覆盖已收回。
- **回归**：Vitest 65 文件 456 例、`go test ./...`、`vue-tsc -b`、全量 e2e **224 例全绿**；新增两条一致性门禁（三态失败重试 + 内联错误、状态标语法 + 栅格密度）。

## Web 2.5.22 / 服务端 1.18.51（2026-12-09）

「我的文件」D 组：四个聚合范围补服务端分页，解决列表规模上去后「一次把整库拉回浏览器」的根因。

- **接口契约**：`GET /api/favorites`、`/api/collections`、`/api/shares`、`/api/trash` 新增可选 `limit/offset`（上限 500）。**不传 `limit` 时响应形状完全不变**，Android 与老客户端零改动；传了才附带 `total/offset/limit`。回收站未分页时仍返回裸数组，分页时返回 `{items,...}`，前端两种形状都兼容。
- **服务端只做当前页的重活**：收藏与合集先按 `limit/offset` 切片再逐项 enrich（`missing/size`），分享只把当前页构造成 DTO；回收站按 `.meta` 文件的 mtime 排序后只读取当前页的 meta 与条目信息，不再为了排序把整个回收站读一遍。同一秒并列按库/id 排，翻页不重不漏。
- **前端分页交互**：聚合页按 50 一条加载，有更多数据时出现独立的「继续加载」条（`agg-load-more`，与文件列表的 `load-more` 分开）；已加载页进 scope 缓存，来回切换不重发请求、不回退到首屏；追加按 key 去重。`?scope=&id=` 深链指向还没翻到的行时会自动继续翻页，不再误判成僵尸链接。排序/筛选仍只作用于已加载部分，分页条上明确提示。
- **回归**：Vitest 65 文件 454 例、`go test ./...`、`vue-tsc -b`、全量 e2e **221 例全绿**；新增 6 例 Go 分页单测、3 例前端参数单测与 2 条聚合分页/深链 e2e。旧 mock 返回裸数组或 `{items}` 都能工作，已有门禁未降级。

## Web 2.5.21 / 服务端 1.18.50（2026-12-09）

「我的文件」四范围第三批，接着上一批的收尾项做：回收站补齐筛选与恢复位置，卡片语法统一，并把「打开/管理」这类主操作放到详情面板最前。

- **回收站按库 / 删除时间筛选**：此前只有类型 + 关键词。现在筛选区加「存储库」「删除时间（今天 / 近 7 天 / 近 30 天）」两个下拉，有筛选时出现「清除筛选」，下拉只列实际上有回收站内容的库。纯前端过滤，逻辑抽到 `trashFilter.ts`（6 例单测）；切范围自动复位。
- **恢复位置可选**：点恢复先弹「回原位置 / 指定目录」，指定目录复用目录选择器，单条与批量同一入口。服务端 `POST /api/trash/restore` 新增可选 `dest`（库内虚拟路径），沿用 move/copy 的 `Resolve` 校验——跨库、保险箱、排除目录、只读库一律拒绝，同名自动改名不覆盖。服务端 2 例单测覆盖「恢复到指定目录」与「跨库拒绝」。
- **卡片语法统一 + 收藏两段分层**：分享卡从「chips + 八行字段」的信息型改成与聚合卡同一骨架——缩略图区 + 标题 + 右下角状态标 + 一行元信息，完整字段收进「访问统计」弹窗。收藏页的收藏夹段加独立小节头（图标 + 数量 + 可折叠），与「散落的收藏」拉开层级；折叠态不持久化，刷新默认展开。
- **访问明细与详情主操作**：服务端记录最近一次访问的 UA（截断 120 字符，不存全文），分享统计弹窗新增「访问设备」一行；长文本 hover 可看全。详情面板把「打开 / 合集管理 / 分享管理」放在动作区第一位，其后才是恢复、复制、撤销等。没有做 7 天趋势曲线——服务端只存累计次数与最近一次访问，按天数据需新增访问日志落盘，不造假数据。
- **回归**：Vitest 64 文件 451 例、Playwright 新增 6 例一致性门禁（筛选 / 恢复位置 / 卡片语法 / 收藏折叠 / 访问设备 / 主操作顺序）、`go test ./...` 与 `vue-tsc -b` 全绿。本批结束时全量 e2e 219 例中另有 2 例媒体模块失败，源文件与本批无交集。
- **媒体模块两条 e2e 的过期假设修正（同日收尾，不改产品代码）**：胶片条用例的 mock 忽略 `offset/limit`，自动「加载更多」把 60 项重复追加成 120 项——mock 改为按真实分页切片；文件夹用例原本要求「加载更多」自动展开收起分组，与当前「用户手点收起后不能被滚动重新铺开」的契约相反——改为断言分组计数增长、预览仍收起、手动展开后第 120 张可见。修正后 **全量 e2e 219 例全绿**。

## 服务端 1.18.50 / Web 2.5.20（2026-12-09）

「我的文件」四个聚合范围（我的收藏 / 我的合集 / 文件分享 / 回收站）第二批：把文件浏览区那套手感搬到聚合页，并治理规模上去后的请求风暴。

- **聚合页键盘导航与详情深链**：↑↓ 移动选中并同步详情、Home/End 跳首尾、Enter 打开、Ctrl+A 全选、Delete 按范围执行动作（回收站是**恢复**，收藏/合集/分享是撤销）。此前聚合页没有键盘操作，同一个页面里文件列表有、聚合范围没有，手感割裂。同时支持 `?scope=trash&id=t2` 直达详情并刷新保持；无效 id 自动清除，不留僵尸链接。四个范围的光标逻辑抽到 `aggNav.ts`（8 例单测）。
- **空态出口 / 回收站紧迫度 / 分享二维码**：四个范围的空态此前只有一句话，现在各带一个明确出口（去浏览文件 / 新建合集 / 去创建分享 / 去我的文件）。回收站剩余时间按 >7 天中性、≤3 天琥珀、≤1 天红、过期删除线分级（不自动清理时一律中性）。分享卡补二维码入口，走新增的 `GET /api/shares/qr?id=xxx`——服务端按 id 查记录后拼完整链接再编码，**分享码不进访问日志**；此前用 `/api/qr?text=` 会把链接写进日志/referrer。列表模式的 5 个操作按钮改 `LnBtn`，裸 `<button>` 棘轮 313 → 309。
- **封面拼贴请求治理**：目录卡进入视口时会各发一次 `/api/ls` 挑拼贴子项，几十张卡同屏就瞬间几十个随机 IO。新增有界并发（4）与首屏预算（12），缓存命中不算预算、切范围重置预算——第 13 张之后的卡滚到视口仍能加载，不会永远只有图标。调度逻辑抽到 `coverLimiter.ts`（3 例单测：并发峰值、失败释放槽位、预算用尽）。
- **回归**：Vitest 63 文件 445 例、Playwright 新增一致性门禁 10 例（键盘/深链/空态/紧迫度/二维码/拼贴预算），`go test ./...` 与 `vue-tsc -b` 全绿。全量 e2e 212 例中 2 例失败在媒体模块（图片胶片条 60 vs 120、文件夹「加载更多」），源文件与本次改动无交集，属并行提交引入。

## 服务端 1.18.49 / Web 2.5.18 / Android 2.4.32（2026-12-09）

- **安全：/api/ 公开接口补齐中间件链**：Go ServeMux 最长前缀优先，`/api/pair`、`/api/share/{id}`、`/api/inbox/{id}` 这些更具体的 pattern 一直绕过了 `/api/` 那层，过去没有限流、访问日志、审计与设备记录。新增 `publicAPI()`（`rateLimit → auditLog → recordDevice → logRequests`，刻意不加 `withToken`，配对/分享必须免凭据），公开接口与 WebDAV 全部接入（WebDAV 的限流放在鉴权之前，匿名洪水也挡住）。
- **安全：query token 只对安全方法生效**：`withToken` 以前 GET/POST 都认 `?token=`，写操作因此可被跨站页面直接触发，绕过「媒体 Cookie 只给 GET/HEAD」的 CSRF 边界；现在只有 GET/HEAD 接受 query token。
- **安全：禁用账号的旧会话立即失效**：`authStore.Get` 与 `authorize` 增加 `userDisabled` 检查（不删会话——重新启用可恢复，符合「禁用＝临时停权」）；`UserID` 为空的全局口令/开放模式不受影响。回归 `disabled_session_test.go`。
- **回收站策略前后端对齐**：`/api/counts` 增 `trashRetentionDays` / `trashMaxMB`，回收站页面不再写死 30 天，按管理员设置显示剩余天数与容量；`0` 表示不自动清理。老配置文件没有 `trashMaxMB` 键时按 0（不限制）解释，避免升级后超 10GB 内容被自动淘汰。
- **Web 媒体库：图片「文件夹视图」收起失败修复**：①判列数只在有网格时生效，分组默认收起时拿不到网格、`gridCols` 恒为 5，宽屏收起后只铺半行；②「加载更多」会把分组从 `collapsed` 里删掉，滚动哨兵随即又触发下一页，等于刚点收起就被自动展开。现按行宽实测列数（带首帧兜底，要求卡宽/行宽 ≥60px），并去掉自动展开；`userCollapsed` 与 `load(reset)` 一起复位。
- **Web 页内播放增强**：视频页内播放支持断点续播（本地与服务端取较新）、外挂字幕、进度条悬停画面预览（`useVideoExtras.ts`）；图片查看支持滚轮/双指缩放（指针锚点）、拖拽、双击放大、相邻预取与淡入（`useImageStage.ts`）；音乐列表改为读取同目录 cover/folder/front/album 封面，取不到回退黑胶。
- **Web 多选条与回收站文案抽离**：`selBar.ts` 定义多选条自定义动作类型（SFC `<script setup>` 不能导出类型），`trashPolicy.ts` 输出保留策略文案；聚合视图（收藏/合集/分享/回收站）动作按范围注入。
- **保险箱**：新增 `/api/vault/series/cover`、`/api/vault/series/reorder` 与重复文件扫描 `/api/vault/dupes`、`/api/vault/dupes/scan`（存储空间分析读不到加密容器，需解锁态逐容器解密算哈希），页面提供对应入口。
- **Android 扫码配对收尾**：新增 `ScannedPairing`（会话三元组 + 强制改密 + 多用户标记 + 加密会话元数据整体写入；二维码指纹在切换 baseUrl 前校验并固定；顺序：claim 成功 → 校验指纹 → 切地址 → 写会话，避免旧 token 流向新服务器），`TlsTrust` 增一次性信任管理器（只认二维码声明指纹，不读写全局 TOFU）。
- 回归：`go vet` / `go test ./...` 全绿（新增 `webdav_test.go` 101 行、`disabled_session_test.go`、`public_rate_limit_test.go`、`vault_dupes_test.go`、`devices_persist_test.go`）；Vitest 61 文件 429 例全绿；Android 全量单测通过。

## 服务端 1.18.50 / Web 2.5.19（2026-12-09）

- **可靠性三连**：①超大目录「继续加载」与媒体页「加载更多」加在飞守卫——连点/IntersectionObserver 重叠只会发起一次翻页请求（此前两次并发会重复请求同一页）；`loadMore` 先等 refresh 落地再按新 entries 翻页，避免用旧 offset 拿到重复页；服务端重名条目仍按 name 去重兜底。②文件页/设备页/保险箱三处「重命名」防重入——Enter 与按钮连点只发一次请求（此前并发两次会打到旧路径 404）。③备份进度（2s）与保险箱重复扫描（800ms）轮询加 `document.hidden` 守卫，页面切走暂停、回来立刻补一次。回归：`stores/browse.test.ts` 三例（并发只发一次请求 / 重名去重 / refresh 在飞时序）。

## 服务端 1.18.48 / Web 2.5.17（2026-12-09）

- **mkv 等容器内嵌软字幕现在能显示了**：此前 `/api/subtitle` 只列视频同目录的外部字幕文件，内嵌在 mkv/mp4 里的软字幕轨既不列出、转码成 mp4 时也被丢弃——「下载的 anime 是内嵌字幕，浏览器里播就没了」。现在 Web 端 `subtitleList()` 带 `embedded=1`，服务端用 ffprobe 探测内嵌字幕轨逐条列出，播放时经 `/api/subtitle/content?vpath=...&track=N` 用 ffmpeg 抽出该轨转成 WebVTT（抽取结果按文件身份+轨道序号缓存，重复播放不再跑 ffmpeg）。Web 与 Android 播放器的字幕轨菜单自动多出这些轨；Android 暂不传 `embedded=1`（它直接播原文件、内嵌字幕原生渲染，避免与 VTT 轨叠加重复），后续需要时再开启。回归：`server/subtitle_test.go` 两例（探测→列出→抽取 WebVTT 全链路；无内嵌轨不凭空多出轨道；非法序号 400）。

## 服务端 1.18.47（2026-12-09）

- **全局单文件上传上限（可配置，默认不限制）**：此前单文件大小只有磁盘水位与对话空间配额两道闸，库上传无上限、配置里也没有开关。新增 `Config.MaxFileMB`（`maxFileMB`，默认 0 = 不限制，升级不受影响）：`handleUploadInit` 按声明大小拦截（400「单文件超过上限 %d MB」），`handleUploadComplete` 再按 `.part` 实际落盘大小复核（兜住「声明后改小」与未声明大小的绕过，413）；管理员在设置页读写（clamp 0–100 TB）。对话空间附件仍走 `spaceMaxFileMB`，互不影响。

## Web 2.5.16（2026-12-09）

- **上传队列背压**：`web/src/lib/uploader.ts` 的 pending 队列改为有界——满 100 个时新加入的文件直接标错「上传队列已满(100 个在排队),请稍后再试」，而不是无限排队把任务列表与内存撑爆；上传中的任务不占 pending 名额。单测新增背压用例（`uploader.test.ts`）。

## 服务端 1.18.46（2026-12-09）

- **磁盘密集型操作并发闸（IO 令牌）**：并行上传 + 转码叠加时，机械硬盘磁头在随机小 IO 间来回摆动，吞吐反而下降。上传分块写（`upload.go`）与转码全程（`transcode.go` `cmd.Start` → `cmd.Wait`）现在经 `ioSlots` 信号量限流：默认同时在飞 4 个，可用 `LINNAS_IO_SLOTS` 调大（硬上限 32）；SSD / 高并发场景可调。新增 `server/ioslots.go` + `ioslots_test.go`（默认值 / 环境变量解析 / 满员阻塞与放行）。
- **测试端口字面量清理**：`backup_test.go` / `config_store_test.go` / `pair_discovery_test.go` / `paircode_test.go` / `settings_test.go` 里的 `52780` / `52700` 字面量改为中性值（`18080` / `18000`），测试不再引用这两个端口（它们本就只作 Config 元数据、不绑端口；`coexistence_test.go` / `tls_test.go` 里的 52700 是「与上游端口必须不同」的参照常量，保留语义）。

## Web 2.5.15（2026-12-09）

保险箱「我的系列」与侧栏交互修口（按使用反馈 7 条）：

- **解锁后系列列表为空 / 切网格列表「没反应」**：系列元数据原来只在 `onMounted` 拉一次，而解锁发生在挂载之后 → 列表永远空。改为 `vault.unlocked` 变化时一并 `loadSeries()`。
- **系列内文件夹移不出系列**：服务端存规范化路径（前导 `/`、目录带尾 `/`），前端条目有四种写法，`seriesRemoveKey` 原来只精确匹配一种 → 文件夹记录删不掉。改为四种候选 + 目录前缀兜底匹配。
- **删除后列表不刷新（刷新页面也不变）**：`doDelete` 只 `load()` 目录数据，系列视图条目来自扁平清单 `flat`；且系列记录仍指向已删文件会「合成」一条空条目。现在删除后 `Promise.all([load(), loadFlat(), loadSeries()])`，并把该路径从所有系列记录中摘除（同步服务端）。
- **系列内文件夹下钻**：文件夹记录原样显示、双击在系列内看子文件；用回归用例固化（`剧集A` → `a1.mp4 / a2.mp4`）。
- **超宽屏两边大片留白**：`.vault` 同时被 `--page-max-fluid` 与 `min(2400px,100%)` 夹住 → 改为 `max-width:100%`，吃满主区（2560 实测 x=268 / w=2260）。
- **折叠侧栏看不到容量**：折叠态新增存储占用迷你环（SVG 环 + 百分比，点击进「存储空间」），悬浮提示「存储库 x% 已用 · 可用 y」。
- **折叠侧栏提示不完整**：原生 `title` 延迟长、样式不可控，侧栏 `overflow:hidden` 又不能用 `::after` 溢出 → 改为 JS 定位 + `Teleport` 到 body 的气泡（`.sidenav__tip`），品牌 / 导航项 / 添加目录 / 迷你环都能即时显示完整名称。
- 回归：新增 `web/e2e/vault-series-layout.spec.ts` 4 例；Vitest 428 例通过；Playwright 全量 205 例（`qa-flat-compact-independent` 并发跑偶发计数超时，单跑 9 例通过）。

## 服务端 1.18.45（2026-12-09）

仅内嵌 UI 更新到 Web 2.5.15（保险箱「我的系列」与折叠侧栏交互修口，见上），服务端逻辑无改动；按发布流程递增版本号并重打 exe。

## Web 2.5.14（2026-12-09）

保险箱页面布局与详情区改造（按使用反馈）：

- **页面不再被夹窄**：`.vault` 由「撑满父级但被 `--page-max-fluid` 夹住」改为 `width:100%; max-width:min(2400px,100%)`，2560 宽屏下实测 x=268 / w=2260（修复前两侧大量留白）。
- **重复文件扫描移入详情栏底部**：新增 `.vault__aside` 纵向分区（`VaultDetail` 在上 `flex:1` 滚动，扫描入口在下 `flex:none`），入口按钮 `重复文件扫描`（`data-testid="vault-dupes-open"`）展开扫描面板；不再占用列表中栏、也不再把工具栏挤换行。
- **`VaultDupScan` 紧凑模式**：新增 `compact` 属性，标题栏交由外层按钮、组内改用网格（标签/大小/按钮两列），面板 38vh 内滚动、路径小字省略（`title` 完整路径 + 「打开位置」）。
- **顶部工具栏**：搜索框移入中栏头部（`.vl__head`），`+` 新建菜单右对齐，1366 / 768 下不再折行。
- 新增 e2e `web/e2e/vault-dupes-layout.spec.ts`（4 例：入口在详情栏下半部、展开后列出 2 组「可释放 898 KB」、768/1366/2560 横向溢出 ≤1px）；Vitest 428 例、Playwright 全量全绿；裸 `<button>` 棘轮未涨（新按钮全部走 `LnBtn`）。

## 服务端 1.18.44（2026-12-09）

服务端性能收口（审计清单 P1/P2 项落地）：

- **库根解析缓存**：`Config.Resolve` 每请求都重做 `finalPath`（符号链接解析 + 盘符规整）；现在 `cachedFinalRoot` 按小写化根路径缓存解析结果，失败不缓存。目录浏览 / 媒体流等高频路径不再重复解析。
- **目录列表 TTL 缓存 + 单飞**：`/api/ls` 的 `dirEntries` 加 5 分钟 TTL 缓存（超 `dirCacheMax` 时 prune 丢最早一半），同目录并发请求走单飞（`dirCacheInflight`），写路径失效对应条目，避免读到旧列表。
- **Zip 打包并发门禁**：`zipGenGate` 限制同时进行的 zip 生成协程为 4，满时新任务直接失败并提示「打包任务过多」，防止连点打包把 CPU/内存吃满。
- **转码缓冲池化 + 单飞等待上限**：`transcodeBufPool` 复用 256KiB 读取缓冲（稳态零分配）；同 key 转码单飞（`transcodeInflight`），等待者等生产者完成后直接服务缓存，超时（`transcodeWaitMax`）自行接管并登记覆盖——顺带修复超时分支持锁重入的自死锁。
- **测试**：`store_cache_test.go`（根缓存 / TTL / prune）、`zip_concurrency_test.go`（门禁背压）、`transcode_singleflight_test.go`（缓存命中 / 生命周期）；`go test ./...` 全绿。

## 服务端 1.18.44 / Web 2.5.13（2026-12-08）

「我的文件」四个聚合范围（我的收藏 / 我的合集 / 文件分享 / 回收站）先做一致性收口：同一类操作不再各写一套，长列表也不再一次性铺满。

- **回收站剩余天数改为读设置**：此前页面把 30 天写死在代码里（`TRASH_KEEP_DAYS`），管理员在「设置 → 回收站保留」改成 7 天后，回收站仍按 30 天倒计时；填 0（不自动清理）时还会显示一个永远不会到的倒计时。现在 `/api/counts` 一并下发 `trashRetentionDays` / `trashMaxMB`，页面据此计算，0 时显示「长期保留」、列头改「保留」，并在回收站顶部加一行策略说明（管理员可直接跳设置修改）。
- **四个范围的批量操作统一到底部多选条**：收藏与回收站此前各自在页头插按钮、合集有勾选框却没有批量动作、分享连勾选框都没有。现在四个范围都能多选，选中后弹出同一条浮动操作条，动作按范围注入——收藏（加入收藏夹 / 取消收藏）、合集（删除合集）、分享（撤销分享）、回收站（恢复 / 永久删除）。页头只留「新建」类与「清空回收站」这类作用于整个范围的动作，勾选后不再把标题挤动。
- **切范围不再重复请求**：每次切 scope 都全量重拉，来回切四趟就是 8 个请求加 4 次 loading 闪烁。现在加了 5 分钟行缓存，命中直接出内容、过期后台静默刷新；开页时 scope 监听与左栏刷新各发一次的并发重复请求也合并成一次。写操作后强制失效缓存，删掉的条目不会从缓存里被画回来。
- **网格节奏与长列表兜底**：收藏夹卡片 150px、收藏/合集卡片 160px、分享卡 300px 三套列宽收敛为「缩略图卡 180px / 信息卡 260px」两档，切范围时列数跳动明显变小；网格卡片加 `content-visibility: auto`（`contain-intrinsic-size` 232px），几千条收藏不再一次性布局。列表模式刻意不启用——密集交互行启用后滚动点击会点偏。
- **测试**：Vitest 61 文件 428 例、Playwright 全量 197 例全绿（新增聚合一致性 4 例：四范围多选与动作注入、切范围命中缓存、保留天数读设置、网格渲染兜底；回收站恢复按钮的断言改到浮条上），`vue-tsc -b` 无错。裸 `<button>` 棘轮基线 317 → 313。

- **「我的文件」滚动位置不再被冲回顶部**：长目录翻到中段后，点开图片看大图、静默刷新条数、或进出子文件夹，列表都会跳回顶部；根因是滚动位置只在「条数变化」时被同步，而换目录 / 换视图后浏览器会把空列表的 `scrollTop` 夹回 0 并覆盖已记下的值。现在改为在跳转前记录位置（面包屑跳转、进入文件夹、`u` / `alt+←` 返回共用 `rememberScroll()`），进入后 1.5 秒内粘性拉回并用 `wheel` / `touchstart` / `keydown` 立即放手，不再和用户抢滚动条。顺带修掉点第一条目就跳到顶部被误当成 bug 的判定。新增 `web/e2e/qa-selbar-scroll.spec.ts`（多选操作栏保持一行 + 进出目录滚动还原），Vitest 428 例、Playwright 相关 19 例全绿。

## 服务端 1.18.42 / Android 2.4.31 / Web 2.5.12（2026-12-08）

保险箱「我的系列」按实际使用反馈补齐：加入文件夹后系列里能直接看到内容、系列里可以主动添加保险箱文件、封面可以从保险箱或电脑里挑；Android 所有涉及电脑路径的地方一律改成点选。

- **系列里加入文件夹后不再是空的**：此前把文件夹加进系列，系列里记的是一个目录，点开没有任何内容。现在系列里记录文件夹（路径以 `/` 结尾），显示时自动展开成里面的文件（按加入顺序，清单没加载完时也先按路径显示，不再白屏）。从系列里移出一条展开出来的文件只删这一条，不会把整个文件夹移出。
- **系列里可以主动添加保险箱文件**：系列面板新增「添加文件」按钮，逐级浏览保险箱、勾选文件或整个文件夹，一次加入多项。
- **系列封面可从保险箱或电脑里选**：设置封面弹窗分「从系列里选 / 从保险箱里选 / 从电脑选」三种来源；从保险箱里选会只列图片并可进子目录，从电脑选会先上传成保险箱文件再设为封面。
- **加入系列时文件夹自动展开**：文件行与文件夹行的右键菜单都能「加入系列」，文件夹按「展开其中文件」处理；悬停按钮同样生效。
- **Android 不再让用户手输电脑路径**：添加存储库去掉了「手动输入路径」，只能在目录浏览器里逐级点选；停在磁盘根目录时提示「请点进一个子目录再添加」，避免误把整个磁盘加成存储库。
- **播放界面关闭后回到原来的滚动位置**：从媒体库列表中段点开视频 / 图片 / 音乐，退出时不再弹回顶部。页面实际滚动的是布局容器 `.shell__main`（不是 `window`），现在进入前记录容器位置，关闭后连补两帧还原；打开时容器与文档一起归位，避免舞台停在半空。
- **音乐播放界面接真实封面**：当前曲目自动查找同目录的 `cover` / `folder` / `front` / `album` / `poster` / `artwork` 图片（按目录缓存，找不到就回退黑胶标签），封面贴在唱片上并随播放旋转。
- **字幕时间偏移可调**：视频字幕菜单新增 −0.5s / 复位 / +0.5s 与 `[` `]` 快捷键，范围 ±10 秒；偏移始终基于字幕原始时间重算，反复调整不会累积漂移，切换片源沿用同一偏移。
- **图片胶片条跟随当前图片**：切到大序号图片时，底部小图条自动把激活项滚到可视区中央，不再停在最左侧；平滑滚动，原有小图点击切换保持不变。
- **播放界面整套键盘操作**：视频与图片都支持 `N` 下一项 / `P` 上一项 / `Home` 跳首 / `End` 跳尾（视频另加 `[` `]` 调字幕偏移），按钮提示同步标出快捷键；不必先点按钮再按方向键。
- **播放偏好一次记全**：`media.videoPrefs` 从「音量 / 静音 / 倍速 / 循环」扩到 7 项，字幕开关、上次选的字幕轨、字幕时间偏移都随片源沿用——上次关掉字幕、或把偏移调到 +1.5s，下次打开仍是这个状态。
- **图片预取按网络自适应**：读 Network Information API，`saveData` 或 2G 及以下不预取、3G 只预取相邻 1 张、4G 及更好预取前后各 2 张，避免省流模式或弱网下白白吃掉流量。
- **浏览器后退先退出播放界面**：打开播放界面时压入一条 history，按后退 / 手机返回手势先关掉播放界面回到列表，不会直接退出整个页面；关闭按钮仍会主动回退这条记录，不残留历史。
- **筛选切换只请求一次**：年份与月份此前是两个独立 watcher，改年份时连发两次列表请求；现在合成一个，且月份不在新选项里时先纠正再请求。
- **三条新的硬门禁**：① 真实帧率——400 项列表连续滚动 800ms 用 `requestAnimationFrame` 采样，均帧 <40ms、p95 <80ms、帧数 >20，长列表掉帧会直接红；② 断点溢出——375 / 768 / 1440 三档下媒体库 `scrollWidth - clientWidth` 必须 ≤1，防止窄屏横向溢出；③ 主题对比度——深色与 `cloud` 浅色两套主题都按 WCAG 计算，正文 ≥4.5、辅助文字 ≥3。另外合集工具条按钮统一 `min-height: 32px`（此前 23px，与同排控件不齐），`--l-border` / `--l-green` 补成 `--l-outline` / 品牌绿的别名，宽屏内容上限从 1613px 收到 1600px 整。
- **测试**：Vitest 60 文件 419 例、Playwright 全量 191 例全绿（新增滚动还原 / 胶片条跟随 / 音乐封面 / 键盘导航 / 后退退出 / 真实帧率 / 断点溢出 / 主题对比度等 e2e，字幕偏移与预取降级另有单测），`vue-tsc -b` 无错。

## 服务端 1.18.40 / Android 2.4.30 / Web（2026-12-08）

本轮按用户逐条反馈调整界面：合集列表去图标缩略图、存储库与分享列表重做、保险箱导入落到当前目录、保险箱「我的系列」做完整。

- **合集列表不再给缩略图加图标（Web / Android）**：合集内容列表此前每条都先把缩略图换成固定的合集图标，等于把封面全盖住。现在合集的列表与网格直接显示真实缩略图；合集卡片（列表里那一行）本身不再请求封面，省掉一轮无用的缩略图拉取。
- **保险箱导入加密落到当前目录**：在保险箱子目录里点「导入」时，挑选的文件直接加密写进这个子目录，不再一律落到最外层。
- **保险箱「我的系列」完整化（Android 新增，Web 完善）**：新建系列入口移到工具栏；给保险箱里的文件 / 文件夹批量「加入系列」（文件夹自动递归展开）；系列内按加入顺序排列、可上移下移调整播放顺序；系列卡可选封面（系列内任意媒体缩略图或纯色）、重命名、删除；系列里逐条播放，多选可批量移出。系列按账号保存（`vault_series.json`，`X-Series-User` 头指定所属账号）。系列缩略图沿用保险箱策略：不落磁盘缓存、不进相册。
## 服务端 1.18.40 / Android 2.4.29（2026-12-08）

两轮审查定级的 **8 项 S 级安全 / 正确性问题**全部修复，三端回归全绿（server 592 测试函数、Android 713 例 0 失败、web 类型检查通过）。

- **公开接口不再绕过限流**：配对、分享链接、匿名上传收集箱这些免登录接口，此前因为注册在更具体的路由 pattern 上而完全不过限流 / 访问日志 / 审计，其中失败的配对码请求还会每次写一条审计——现在统一走 `publicAPI()` 中间件链（限流 → 审计 → 设备记录 → 日志），同时豁免分享 / 收集箱的「设备禁止」门禁，避免拉黑设备打不开分享链接、匿名访客被写进设备列表。
- **回收站容量上限的升级默认值修正**：此前老配置缺少 `trashMaxMB` 键时会被填成新装默认的 10GB，导致升级后回收站里超过 10GB 的旧内容在 6 小时内被自动淘汰。现在明确区分——新装默认 10GB，老配置缺键视为 0（不限制），不会在升级时突然删数据。
- **写操作不再能用 URL 里的 token 鉴权**：`?token=` 现在只对 GET/HEAD 生效（保留外部播放器与旧书签兼容），POST/PUT/DELETE 必须带 `X-Token`；WebDAV 同样收紧——写方法要 header 或 BasicAuth，口令比较改为恒定时间，`/dav/` 也挂上限流。
- **被禁用户的旧会话立即失效**：只要用户被明确标记为禁用，其已签发的 token 立刻 401（重新启用后恢复）；全局口令 / 单用户模式不受影响。
- **扫码配对的 Android 侧收尾**：配对成功后完整写入会话（不再只写 token 就弹回登录页），网络请求移出主线程避免卡顿；二维码里的 TLS 指纹现在真正参与证书校验，不再盲信首次证书；claim 阶段会剥掉旧服务器的 token，避免把上一台服务器的凭据发给新服务器；限流 / 指纹不符 / 断网分别给出准确提示。

## Android 2.4.29（2026-12-08）

- **保险箱「我的系列」**：可以在保险箱里创建系列，把文件加入系列（详情面板「加入系列」、多选后批量加入），在系列里直接浏览、播放、拖拽排序、置顶与搜索；新建系列按钮移到保险箱顶部工具栏。
- **合集列表不再显示封面缩略图**：我的合集的列表与网格只显示合集名与数量，不再为每行请求封面图。

## Android 2.4.30（2026-12-08）

- **保险箱导入明确落在当前目录**：从保险箱工具栏「导入」加密文件时，目标目录就是当前所在的保险箱目录（含子目录），不再默认落到最外层。
- **内部**：版本号 2.4.30（versionCode 241）随本次发布一起产出 release 签名 APK。

## Web 2.5.11（2026-12-08）

- **全部文件页的存储库列表重做**：每个存储库一行——库名与路径、占用/容量进度条（按占用比例着色）、文件数与占比、右侧进入箭头；悬停整行高亮，宽度不足时逐级收起次要信息，不再出现图标块与文字挤在一起的情况。
- **文件分享列表重做**：分享列表改为「链接图标 + 名称与目标路径 + 状态标签 + 有效期/下载/访问信息 + 操作按钮」的一行式布局，复制链接、改口令、统计、撤销更易点；窄屏自动收起次要信息。
- **合集列表不再显示封面缩略图**：我的合集的列表与网格里只显示合集名与数量，不再为每张卡片请求封面图（也省掉了列表滚动时的图片请求）。
- **保险箱「我的系列」**：可以在保险箱里创建系列，把文件加入系列（详情面板「加入系列」、多选后批量加入），然后在系列里直接浏览与播放；系列支持重命名、删除、从系列移除，新建系列按钮移到顶部工具栏。
- **媒体库三播放界面能力对齐（界面 / 布局 / 功能 / 性能 完善方案首期）**：页内视频/图片/音乐三态共用同一套「顶栏 + 舞台 + 侧栏 + 控制栏」骨架。① 页内视频补齐**外挂字幕**（控制栏 CC 入口 + B/C 循环 + `<track>` 轨道，与全屏播放器同源）、**断点续播**（本地与服务端进度取较新，10 秒节流保存，关闭/卸载强制补写）、**进度条悬停画面预览**（防抖 150ms + 请求序号防旧帧覆盖，失败静默降级为仅时间文字）；② 页内图片补齐**指针锚点缩放**（滚轮/双指以指针为中心，放大处图像点保持不动）、**拖拽平移**、**双击放大/复位**、**相邻图预取**与**加载淡入**；③ 编排逻辑抽成 `useVideoExtras` / `useImageStage` 两个 composable，页内版与全屏版共享同一套纯函数层（playerKit / seekPreview / imageGestures），新增 16 个单测 + 2 个 e2e 门禁；④ 控制栏收紧间距与按钮尺寸，9 个控件仍保持单行；固定大舞台契约（横竖图舞台尺寸一致）保持不变。
- **媒体库三播放界面 P2 / P3：质感统一与长队列性能**：视频 / 图片舞台辉光与音乐播放卡统一为 9 秒极缓呼吸（`med-glow-breathe` / `glow-breathe`，`prefers-reduced-motion` 全局兜底），视频舞台补 1px 银幕描边（用 `outline` 负偏移，不占布局、不破坏「扁平无阴影」）；控制按钮加按压反馈与键盘焦点环，一律用 `outline` 不用 `box-shadow`。播放列表 60+ 行启用 `content-visibility:auto` + `contain-intrinsic-size:32px`，固定行高、DOM 全部保留，筛选 / 高亮 / 自动滚动不受影响。新增 e2e 门禁锁住动效与长列表渲染契约；银幕描边补上 `color-mix` 静态回退以过旧 WebView 兼容门禁。

## Web 2.5.10（2026-12-08）

- **修复：媒体库打开图片后画面「先缩小再放大」**——舞台高度随 hero 卡片被异步内容（列表行落定、图片信息行到达）二次撑高，图片在打开约半秒后从 592px 跳到 649px。图片查看器的 hero 现在固定为 `min(78vh, 720px)`，舞台从第一帧起就是终尺寸，列表过长仍在卡片内部滚动，不再牵动画面。

## Android 2.4.28（2026-12-08）

- **扫码连接改成「真正的一次性配对码」**：电脑端「配对 / 首启引导」页生成的二维码里带一枚 120 秒有效的配对码，手机扫码后先用它换一个正式会话，再用这个会话登录。此前的版本把二维码里的码直接当成长期凭据存进手机——码一旦被截图或在日志里出现，就相当于一把长期钥匙；现在换完即作废，换出来的令牌与原码无关，也能在电脑端「活跃会话」里单独吊销。
- **配对失败会明确告知**：码过期或已被用过时直接提示「请在电脑端刷新二维码后重新扫码」，不会再把失效的码当成凭据存下、导致连上服务器却处处 401。
- **权限不越权**：扫谁的二维码就拿到谁的权限（管理员 / 普通用户 / 只读），和登录的是同一个账号。
- **TLS 二维码可直接用**：二维码里带 `tls=1` 时按 https 连接（证书指纹沿用既有信任流程）。
- **内部**：新增 `PairClaimTest`（8 例）锁住「扫码只取码、不直接写全局凭据」「code 优先 / token 兜底」「claim 响应缺 token 视为失败」。

## Android 2.4.27（2026-12-08）

- **改进：保险箱解锁一次就够**——解锁后在这次使用 App 期间一直保持，切到后台、锁屏、回前台都不再重复要密码。重新需要验证的时机只有：手动点「锁定」、修改保险箱密码、退出登录、App 升级或手机把 App 杀掉重启。

## Android 2.4.26（2026-12-08）

- **修复：从别的 App 分享文件过来后，上传显示「已加入队列」但实际失败**——系统给的读取授权没有持久化，后台服务拿不到文件；现在会先记住授权。
- **修复：「清空离线缓存」后手机空间没有回来**——以前只清了记录没删文件，现在会连磁盘文件一起删掉。
- **修复：下载进度卡在 99%**——服务器不支持断点续传（整段重发）时，总长度算错了；现在会先归零再计算。
- **改进：App 被系统杀掉后，没下完的离线视频会自动继续下载**，不用再手动一个个点「继续」。
- **修复：媒体页翻页失败后永远卡在半截**——现在保留继续加载，并在 5 秒后允许重试。
- **新增：播放器音轨切换**（多音轨视频可选，换集自动复位）。
- **改进：字幕选择会被记住**——下一集 / 下个视频沿用同一字幕轨，也能记住「关闭」。
- **改进：按 Home 键离开播放页会自动进入画中画小窗**（播放中且设备支持时）。
- **安全：保险箱、图片浏览、分享列表禁止截屏 / 录屏；保险箱退到后台会自动锁定。**

## Android 2.4.25（2026-12-08）

- **修复：Android 7~9 上相册备份一直「备份了 0 张」**——查询用了新系统才有的字段，老系统直接报错又被静默吞掉；现在按系统版本走不同查询，失败会明确提示原因并自动重试。
- **修复：个别照片备份失败后再也不会重传**——失败时不再跳过那张照片的记录位置，下次仍会重试。
- **修复：筛选状态下「全选」会选中看不见的文件**——现在只选当前列表里真正显示的行，避免批量删除误删。
- **修复：快速切换文件夹时可能显示上一个文件夹的内容**——目录请求加了顺序校验，过期响应会被丢弃。
- **修复：上传任务在排队时点「暂停」有时不生效**，以及**断点续传偶尔把文件写坏**（续传定位失败时改为读丢弃补齐，不再错位发送）。
- **修复：切换字幕会把正在播放的视频暂停**。
- **修复：睡眠定时在切后台再回来后失效**。
- **修复：锁定保险箱后，正在跑的下载/导入任务仍在继续写明文**——锁定时立即取消这些任务并清掉临时文件。
- **修复：保险箱读取失败时会显示成「保险箱是空的」**，会话失效的提示重新生效。

## Android 2.4.24（2026-12-08）

- **播放页跟随主题**：深色主题保持原来的纯黑沉浸观感；浅色主题下页面底色、选集 / 字幕等面板、卡片与文字改为浅色皮肤（视频画面本身仍是黑底）。
- **叠在画面上的控制条不跟随主题**：顶部 / 底部控制栏与图标仍是半透明白色，保证在任何画面上都看得清。
- **内部**：播放页写死颜色清零，页面底色与面板颜色改由 `PlayerPalette` 统一派生；新增 `PlayerPaletteTest`（2 例）与 4 张主题快照。

## Android 2.4.23（2026-12-07）

- **连接服务器更谨慎**：局域网扫描到的设备会标「未验证」，首次连接前会说明「可能是别人伪装的设备」并要求确认。
- **分享文字有来源提示**：从别的 App 分享文字进来时，页面会用醒目颜色提示「以上文字来自其他 App」。
- **设备标识改为本机随机生成**：不再基于系统 ID 派生，降低在同一网络里被长期追踪的可能。
- **内部加固**：跨主机重定向不再携带令牌与设备标识（避免被 302 骗到第三方域名时泄露）。

## Android 2.4.22（2026-12-07）

- **保险箱密码单独加密，其它凭据不再受"必须解锁"牵连**：只有保险箱密码的密钥要求"设备已解锁"；会话令牌、
  指纹登录的账号密码换成不需要解锁的密钥。锁屏时被系统拉起的相册备份 / 下载重试不会再解密失败，
  也不会再出现"解锁后要重新登录"。
- **提示框统一成应用内样式**：关于页、重新信任证书两处提示框改为 Compose 实现，深色主题下不再是一块灰底。
- **登录密码框更谨慎**：不进入系统自动填充、不写入输入法词库，避免密码被联想或备份。
- **相册备份更克制**：不再扫描系统"截图"与"下载"目录。

## Android 2.4.21（2026-12-07）

- **修复：锁屏时被系统从后台拉起，可能把登录状态弄丢**（上一版引入）。加密密钥要求"设备已解锁"，
  这种时候加密会失败，上一版会删掉旧口令却没存下新的 → 下次冷启动要重新登录。现在改为失败就保留旧口令，
  等解锁后再迁移。

## Android 2.4.20（2026-12-07）

- **锁屏时本地密文解不开**：会话令牌、指纹登录账号密码、保险箱密码的加密密钥增加"设备必须已解锁"约束——
  手机锁屏状态下即使被 root / 接 ADB，拿到的密文也无法解密。解锁后功能与以前完全一致，不弹额外指纹。
- **升级自动迁移**：旧密钥加密的密文在后台用新密钥重存，迁移成功后旧密钥被删除（不留后门）；迁移失败也不影响使用。

## Android 2.4.19（2026-12-07）

- **内部质量（无界面变化）**：全部 Compose 屏的字号收敛到统一令牌（44 个屏、396 处），跨屏密度一致；新增排版棘轮护栏锁住「新代码必须走令牌」，防止字号再次散开。

## Android 2.4.18（2026-12-07）

- **安装包多一道校验**：下载更新时按服务端清单里的 SHA-256 逐字节比对，对不上就删掉并提示重新下载——错误页、半截包、传输中被替换的包都装不进来。
- **不再能被"降级"回去**：清单若指向比当前更旧的版本，安装会被直接拦下并说明原因。

## Android 2.4.17（2026-12-07）

- **内部质量（无界面变化）**：上传限速改为非阻塞（`Thread.sleep` → 协程 `delay`），限速期间不再占住工作线程。

## Android 2.4.16（2026-12-07）

- **冷启动少做一件没用的事**：文件页右边的「文件详情」栏只在平板 / 大屏双栏时才会建立，手机单栏首帧不再为一块看不见的区域付渲染开销。
- **新增惰性装配护栏**：首页 / 媒体 / 传输 / 我的四页「首次进入才渲染」、传输页轮询「只在前台跑」这两条行为写成测试锁住，避免以后又被改回一开机全量渲染。

## Android 2.4.15（2026-12-07）

- **内部质量（无界面变化）**：补齐上传状态机、播放列表、离线状态等服务层单元测试，为后续改动加一层回归网。

## Android 2.4.14（2026-12-07）

- **弹层都能往下拖关闭了**：动作单、输入框、确认框、列表、详情、表单、目录选择这些底部面板，按住顶部的
  小横条往下拖就能关掉，和系统底部面板的手感一致；往上滑不会误触发，内部列表滚动也不受影响。

## Android 2.4.13（2026-12-07）

- **界面配色统一到设计令牌**：存储库图例、文件类型、设置分类、弹层遮罩这些"不跟主题变"的颜色不再各自写死，
  统一由 `design/tokens.json` 生成，深色/浅色主题下更一致。
- **文件类型色统一**：搜索页、回收站、目录选择里的类型颜色改用设计系统强调色（色相有细微变化）。
- **新增颜色护栏**：界面代码不能再写死色值，后续改主题不会漏改某处。

## Android 2.4.12（2026-12-07）

- **收藏夹页的对话框都换成新面板了**：重命名收藏夹 / 合集、删除确认、新建收藏夹、新建合集、移动到收藏夹、把收藏条目移入收藏夹、合集条目移动或复制到别的合集，全部改用和其它页面一致的圆角面板，不再弹系统小对话框。

## Android 2.4.11（2026-12-07）

- **剩下的页面弹层都换成新面板了**：搜索结果的更多菜单、切换服务器的地址输入、局域网扫描结果、维护设置、告警详情、加入合集、图片详情（EXIF）、收藏夹与合集的整理菜单，全部改用和其它页面一致的 Compose 底部面板。
- **扫描局域网改成两步**：点「扫描局域网」后先把找到的服务器列成一张单，点一台回到地址输入并预填，仍需自己点保存——原来是扫描结果直接追加在输入框下面。

## Android 2.4.10（2026-12-07）

- **存储库管理、存储清理、更新检查、操作日志的弹层都换成新面板了**：编辑存储库（只读改成两段选择、
  「启用」改用开关行）、删除存储库确认、文件详情、重复文件清单、更新包校验失败提示与「允许安装」引导、
  日志详情，全部跟其它页面同一套圆角面板。
- **日志筛选改成点一下就生效**：原来要在分段条上点选再关面板，现在是列表单选，点哪一项立刻筛选并收起。

## Android 2.4.9（2026-12-07）

- **用户管理页的弹层换成新面板了**：新建用户、修改角色与密码（角色还是分段选择，密码留空表示不改）、
  删除用户确认都在同一套圆角面板里，用户名或密码没填会当场提示，不再只弹一条 toast。
- **添加存储库改成整块新面板浏览目录**：磁盘与目录逐级下钻、点「✓ 就选这个目录」确认、显示名称按目录名
  自动填好（可改），没选目录就点「添加为存储库」会当场提示；「手动输入路径」「新建文件夹」也走同一套面板，
  原来的小手拼弹层不再出现。
- **传输页与主页的确认 / 动作面板统一了**：删除下载记录、移除离线缓存、主页「更多」菜单和下载保存位置
  都换成与其它页面同一套圆角面板。

## Android 2.4.8（2026-12-07）

- **合集页（我的合集）的弹层也统一成新面板了**：长按合集卡片的重命名 / 删除、新建合集、重命名合集、
  删除确认，以及合集详情里的「条目管理」都用上与其它页面同一套圆角面板；条目管理里点一行就移除该项，
  面板会带着最新条目接着打开，可以连着删几个。
- **文件详情页的弹层一起换了**：分享（生成分享链接 / 复制直链）、重命名、移动到（只列出当前所在库以外的目标）、
  删除确认，全部换成同一套 Compose 面板，错误提示留在面板里而不是只弹一下就消失。

## Android 2.4.7（2026-12-07）

- **对话空间的弹层也统一成新面板了**：长按消息、附件操作、保存到存储库、逐层选文件夹、空间管理、
  清空空间与删除消息确认，都换成与其它页面同一套圆角面板；「空间管理」里的通知开关也搬进了面板，
  跟其余设置项一样跟随十套主题。
- **对话空间页已经没有旧版弹层**：这一页所有弹层都走同一套 Compose 组件。

## Android 2.4.6（2026-12-07）

- **保险箱的「移动到 / 复制到」和「导出到存储库 / 导入」也用上新面板了**：目录选择器换成与其它弹层同一套圆角面板，
  顶上是当前位置，逐层点进去，随时能回上一级或回根目录；导入时点文件勾选、长按文件夹整个加进来，勾选数量就显示在
  上面，选错会当场提示而不是只弹一下就走。
- **保险箱页已经没有旧版弹层**：这一页所有弹层都走同一套 Compose 组件，往后样式调整会一起生效。

## Android 2.4.5（2026-12-07）

- **保险箱的弹层也统一成新面板了**：新建保险箱、解锁、改密码、新建文件夹、重命名、收藏与最近、条目操作菜单、
  文件详情、单条删除与批量删除确认，这 11 处弹层换成与其它页面同一套圆角面板；标题旁的说明、动作图标、
  危险动作的红色也与别处一致。
- **密码输错不再「关掉再重开」**：解锁时密码不对会直接把错误显示在面板里；修改密码时两次格式不对也当场提示。
- **保险箱的目录选择还是原来的样子**：「移动到 / 复制到 / 导出到存储库 / 导入」用的目录选择弹层会在下一批一起换。

## Android 2.4.4（2026-12-07）

- **设备 / 分享 / 回收站的弹层也换成新面板了**：这三个页面原来还在用旧的 View 版底部弹层，现在与文件页、媒体页一致——信息、输入框、动作按钮都在同一块圆角面板里，分享二维码直接显示在面板中（不再往弹层里塞原生图片控件）。
- **表单留空会当场提示**：新建分享时路径为空，会就地标红提示「请输入路径」，不再点了没反应。

## 未发布（Web 2.5.9 / 服务端 1.18.39，2026-12-08）

- **回收站容量上限终于真的会淘汰了**：上限生效时如果「最新删的那一项」本身超过上限，旧逻辑会一条都不淘汰
  （淘汰循环到不了最后一项），回收站长期超限而无人知晓。现在旧条目照常按最旧优先淘汰，淘汰完仍超限时
  保留最新一项并写一条日志说明「保留项自身多大」，不再静默失效。
- **设置页新增「HTTPS/TLS」**：以前服务端开了 HTTPS 后，管理界面完全看不到证书状态——指纹、到期时间、
  主机全靠翻日志。现在「设置 → 访问 → HTTPS/TLS」直接显示启用状态、端口、主机、证书到期与 SHA-256 指纹，
  指纹一键复制，App 端首次连接 HTTPS 时拿它人工核对，防止证书被中间人替换。
- **「全部文件」页的列表切换对存储库也生效了**：以前工具栏切「列表」，只有文件列表变成行，存储库卡片
  永远是网格。现在存储库也会变成一行（图标 + 名称/用量 + 文件数/占比），和下面的文件行视觉一致。
- **媒体库打开图片/视频不再把整页拽走**：以前自动滚动当前项用的是会连带滚动所有祖先容器的 API，
  打开播放器或切换卡片时页面会「跳」。现在只滚侧栏自身，侧栏不滚动时完全不碰页面。
- **进入音乐页不再自动开播**：带定位参数进入时只高亮并把曲目滚进视野，点播放才出声。
- **「我的收藏」空态不再误报**：收藏都收在收藏夹里时，散落区空着会显示「没有匹配的内容」——
  现在改成「收藏都在收藏夹里」并提示点上方收藏夹卡片查看；只有搜索/筛选真的没结果才提示换条件。
- **「我的合集」列表行的勾选框不再压住封面**：列表模式下勾选框挪进行首列，和缩略图不再重合。
- **回收站多了容量上限**：以前只有「保留 30 天」，删掉一个几十 GB 的目录就能立刻把盘占满。现在可以设一个
  **容量上限**（设置 → 回收站，填 MB，填 0 = 不限制；新装默认 10 GB），超了按**最旧优先**淘汰，并写一条日志。
  两条安全规则：**最新删的那一项永远保留**（否则「删除」在用户眼里就成了永久删除），单条本身超过上限时也保留它。
  设置页会显示「当前占用 / 上限」，不用猜离满还有多远。老配置升级后默认仍是「不限制」，需要你在设置里手动开。
- **配对二维码不再等于「交出永久钥匙」**：以前二维码、局域网广播和公开的 `/pair` 页里塞的都是**全局访问令牌**，
  同网段任何设备抓一个 UDP 广播包就能拿到全站控制权，而且改口令之前无法失效。现在二维码只带一枚
  **2 分钟有效、一次性**的配对码，且只在已登录的管理端才签发；局域网广播与公开页面**完全不含凭据**。
  手机扫码后拿到的是一枚普通会话——会出现在「活跃会话」列表里、可以单独踢下线、受闲置锁定与 30 天寿命约束。
  老版本 App 扫码即用的体验不变（服务端会把码升级成会话），新版本可改用 `POST /api/pair/claim` 换全新令牌。
- **配对页多了「刷新二维码」**：码只有 2 分钟有效，过期或已扫过一次就点一下重新生成；页面上也写清了
  「公开的 `/pair` 页只给地址，要扫码直连请用管理端」。
- **媒体直链不再把令牌拼在地址里**：图片、视频、缩略图、视频抽帧、Zip 打包下载这些「浏览器直接打开」的链接，
  以前只能把登录令牌塞进 URL（`?token=...`），于是会留在浏览器历史、referrer 和中间代理日志里。现在改成登录时
  下发一枚 HttpOnly Cookie（`linnas_media`），直链地址干干净净；退出登录时一并清除。升级前已登录的浏览器
  第一次请求会自动补发，**不用重新登录**；外部播放器、旧书签仍可用 `?token=`，不受影响。写操作依旧必须带
  `X-Token` 头——Cookie 只对 GET/HEAD 生效，因此不会引入 CSRF 风险。
- **服务运行中也能安全备份了**：以前备份脚本直接复制 `index.db` 与 WAL 文件，服务正在写入时可能复制到「撕裂」
  状态，恢复后索引损坏。现在服务端提供 `-snapshot-data` 快照模式（走 SQLite `VACUUM INTO`），
  `backup-data.ps1` 检测到服务在跑就默认拒绝裸复制并提示改用快照；备份产物是单个自洽的 `index.db`
  （不再需要配套 `-wal/-shm`），manifest 里记录 `snapshotMethod`。
- **会话多了绝对寿命上限**：此前只有「闲置锁定」（一直用就永不过期），被盗令牌只要有人用就一直有效。新增
  `sessionMaxDays`（默认 30 天，`0` = 不限制），从登录起算、不因活跃而延长；升级前的老会话没有创建时间记录，
  不会被追溯判死。
- **mDNS 找不到局域网 IPv4 时会告警**：以前没有可用 IPv4 就静默不广播，用户只看到「找不到服务器」。现在首次
  失败打一条日志、恢复时再记一条，诊断有线索。
- **备份脚本「默认数据目录解析错」已修（重要）**：`scripts/linnas-state.ps1` 缺 UTF-8 BOM，PowerShell 5.1 按
  GBK 解码时中文注释会吞掉下一行，导致默认数据目录被解析成 `server/` 而不是 `server/linnaspro-data/`——不传
  `-DataDir` 的备份会产出空目录，**拿它恢复等于清空数据**。已补 BOM，并写进 `AGENTS.md` 作为硬性约定。
- **服务端可以开 HTTPS 了（自签证书 + 客户端固定指纹）**：`config.json` 里设 `"tlsEnabled": true` 后，服务端在
  `52782` 端口用自签证书提供 HTTPS，原来的 `52780` HTTP 继续可用（不打断旧书签与脚本）。证书在
  `<数据目录>/tls/` 下自动生成，局域网 IP 变了或快过期时自动重签；启动日志打印证书指纹，`GET /api/server/tls`
  可查（登录后）。客户端首次连接会记住证书指纹，之后指纹不符就**拒绝连接**并提示，而不是静默放行。
  详见 [docs/TLS.md](docs/TLS.md)。
- **媒体库打开图片/视频不再「页面抖动」**：打开播放界面时浏览区整体卸载、文档高度骤减，
  浏览器把滚动位置钳到新高度，页面会猛地一跳。现在打开图片查看、视频播放、内联音乐时
  都显式把页面滚回顶部，打开动作不再带页面跳动。

## Android 2.4.3（2026-12-07）

- **各页面的「空」长得一样了**：文件页、回收站、媒体库、会话 / 唤醒页原先各画一套空态（同心圆、垃圾桶图标、
  纯文字各不相同），现在共用同一份「插画 + 标题 + 说明 + 可选按钮」排版，回收站补上了自己的垃圾桶插画；
  筛选把文件全滤掉时也会给出「清空筛选」按钮，而不是一片空白。
- **主题色读不到时不再默默变灰**：内部取色兜底逻辑改为「缺属性就留日志」，避免主题漏配时整页颜色不对却查不出来。
- **输入框里的字旋转屏幕后不会丢**：新建文件夹 / 重命名等弹层里已经打好的字会保留。

## Android 2.4.2（2026-12-07）

- **提示条换成 App 自己的样式**：以前每条提示都是系统 Toast（屏幕最底、系统灰底、会压住底部导航）；
  现在统一成跟随主题的圆角提示条（深色主题深卡、浅色主题白卡），带描边与轻投影，从底部导航上方浮出。
  后台任务、或页面正在关闭时，仍会自动退回系统 Toast，提示不会丢。

## Android 2.4.1（2026-12-07）

- **字号不再有半档**：全 App 的 `10.5 / 11.5 / 12.5 / 13.5 sp` 统一收敛到 `LinNasType` 的 11 / 12 / 13 三档，
  同一类文字在全 App 是同一个大小（此前底栏标签、列表角标、弹层注脚各写各的）。新增 `DesignSystemTest`
  挡住以后新写的半档字号。
- **列表滚动更稳**：选集列表、排序列表、备份记录、动作单补齐稳定 key，增删条目时不再整段重建、也不会串位。
- **弹层的间距与圆角改用设计令牌**（`LinNasSpace` / `LinNasRadius`），像素与之前完全一致，以后调整只改一处。
- **首页 hero 暗角收进令牌**：底部压暗色不再散落在页面代码里，并明确标注「不跟随主题」——浅色主题下
  白字对比度保持不变。

## Android 2.4.0（2026-12-07）

- **连上 HTTPS 服务器时自动加密，并记住证身的指纹**：在「连接服务器」页填 IP 时，App 会先问一句服务端是否
  支持 HTTPS，支持就用 HTTPS 连，并把证书指纹记下来（第一次会提示一次指纹）。以后指纹变了会拒绝连接并告诉
  你「已记录 / 本次收到」两串指纹，避免被人冒充服务器偷口令。图片、视频播放、检查更新、下载全部走这条。
- **设置里能看到并重新信任证书**：设置 →「连接与账号」→「服务器与安全」新增「HTTPS 已启用 / 证书指纹 …」一行，
  点它可以清除已记录指纹（换服务器或重装服务端后需要这样做一次）。

- **图片 / 视频查看区改成固定大舞台**：`.med__hero` 高度加大到 `min(78vh, 720px)`，图片舞台不再随横图 / 竖图改变尺寸，吃掉视口下方留白；图片仅按统一舞台等比缩放，不再按宽高比自动切换查看模式，手动「适应宽度」保留。

## 未发布（Web 2.5.3 / 服务端 1.18.33，2026-12-07）

- **托盘与浏览器图标换成同一张品牌头像**：源图落到 `server/assets/app-icon.png`，`genicons` 新增 `-from` 参数，按居中裁剪 + 等比缩放从 PNG 采样，仍输出未压缩 DIB 条目的托盘 ICO（LoadImage 可加载）；浏览器 favicon 改为同源的 `web/public/favicon.png`（192×192），`index.html` 引用 `favicon.png?v=3`。

## Android 2.3.1（2026-12-07）

- **冷启动更轻**：首页、「媒体」、「传输」、「我的」四个页面的界面改为**第一次切到该页时才构建**，启动时只准备当前这一页。原来启动会把这几个页面连同里面的列表、封面一起建一遍，即使你根本不看。
- **列表滚动更顺**：文件列表、媒体网格、相册、剧集、收藏（含合集封面）、空间附件、保险箱列表里的缩略图不再做淡入过场——快速滑动时几十张图同时淡入会互相抢帧，去掉后滚动更跟手；单张大图浏览与文件详情页仍保留淡入。

## Android 2.3.0（2026-12-07）

- **桌面图标换成新的形象**：换成用户提供的立绘（深蓝斗篷、浅蓝底），补齐 m/h/xhdpi/xxhdpi/xxxhdpi 五个密度的方形图标、圆形图标与自适应图标前景，桌面启动器、圆形裁切与 Android 8+ 自适应图标下都完整；图标底色改由设计令牌（`design/tokens.json` 的 `androidOnly.ic_bg` = `#95B2D4`）生成，换主题色时不会再漏。
- **可点区域统一到 48dp 以上**：设置页右侧按钮、搜索结果页的返回 / 清空 / 删历史、目录选择页的关闭、连接服务器页的主按钮等原来 40–44dp 的触控热区全部放大到 48dp，单手点小图标不再容易点空（视觉大小不变，只是热区变大）。
- **读屏软件能听出「按钮」**：搜索结果返回、安全中心返回、目录选择关闭、媒体页「上一级」等自定义容器点击补上按钮语义，TalkBack 会念成「按钮」而不是一段普通文字。

## Android 2.2.2（2026-12-07）

- 「收藏 / 最近 / 继续观看」「内容搜索结果」「搜索历史」三个列表从旧的 View 弹层换成 Compose 实现：外观与其它弹层统一（同圆角、同语义色、同样式把手），弹层里的图标、副标题、右值不会再因深色/浅色主题串色。
- 内容搜索结果为空时直接在弹层里给出「没有命中」提示，不再只弹一个空列表。

## Android 2.2.1（2026-12-07）

- **修复「点视频进不了播放页，直接闪退」**：2.2.0 把「主线程不许查数据库」这条规矩收紧后，播放页启动时查「这个视频有没有缓存到本机」这一步漏在了主线程，于是点开视频就抛异常退出。现在改成读内存里的缓存索引，最近访问时间放到后台更新。顺带把「传输」页里「播放缓存」「另存缓存」两处同样的写法一起修了。

## Android 2.2.0（2026-12-07）

- **批量删除的二次确认换成新版确认框**：多选后删除，弹层跟随主题配色，删除按钮标红，取消 / 删除两个按钮在同一行，不再有「点了没反应」的旧样式。
- **保险箱解锁换成新版密码输入框**：密码照旧掩码显示、密码键盘，输入框跟随主题；密码错时提示更清楚，生物识别保存也照常生效。
- **保险箱导入的目录选择换成新版选择器**：列出当前目录下的子文件夹，「导入到此」一行随时可见，点文件夹逐层进入、可返回上一级，不再是自己拼的滚动列表。

## Android 2.1.0（2026-12-07）

- **修复「检查更新能看到新版本，下载却报 HTTP 401」**：2.0.0 上把访问令牌从 URL 挪到 `X-Token` 请求头时，更新包下载这条路径漏加了请求头，服务端 `/api/app/apk` 判为未登录；现在下载同样带令牌，登录失效时给的是「登录状态已失效，请重新登录」而不是一句 `HTTP 401`。
- **批量操作菜单换成新版动作单**：多选后弹出的操作菜单与文件页 / 媒体页的动作菜单统一，每行保留图标、危险动作标红，点了先收菜单再执行。
- **内容搜索的关键词输入换成新版输入框**：输入框跟随主题配色（浅色主题下不再是一块紫灰底），不足两个字符时仍会提示，键盘「完成」直接开始搜索。

## Android 2.0.0（2026-12-07）

- **版本号进入 2.x**：Android 客户端从 1.10.1 升到 2.0.0，功能上承接这一轮「弹层改造」，没有破坏性变更（升级可直接覆盖安装，登录状态与离线缓存都保留）。
- **文件 / 文件夹详情换成新版弹层**：路径、类型、大小、修改时间、文件夹的文件数与总大小、以及视频的清晰度 / 时长 / 帧率 / 码率 / 编码，仍然分「文件」「媒体」两组展示，长内容可在弹层内滚动，等宽字体只用于路径。
- **类型 / 大小 / 时间筛选换成新版弹层**：当前生效的筛选项高亮并带一个圆点，选完立即生效，样式与其它弹层一致。

## Android 1.10.1（2026-12-07）

- **新建文件夹、重命名、删除确认换成新版弹层**：这三处最常用的输入 / 确认框改成了与页面同源的 Compose 实现，输入框在浅色主题下不再是一块紫灰底，删除按钮沿用危险色；输入内容为空时提示直接显示在输入框下方，按键盘「完成」即可提交。
- **弹层位置与返回键更稳**：新弹层与页面同层渲染，先收起再执行动作，不会出现旧实现里「菜单还在、动作已经执行」的叠加现象。

## Android 1.10.0（2026-12-07）

- **长按文件弹出的动作菜单换成新的弹层**：文件页、媒体页、批量操作共用同一个底部动作单，观感与其它 Compose 页面一致（同样的圆角、行高与主题色），危险动作仍然标红；切换主题时菜单也会跟着换色，不再出现「页面是云白、菜单是墨蓝」。
- **动作菜单不再叠旧层**：旧实现是从 Compose 界面里反向创建一个 View 层底部弹层，关闭时机与返回键偶发不同步；新实现与列表同层，点动作会先收起菜单再执行，连点不会误触第二次。

## Android 1.9.99（2026-12-07）

- **同一份文件在各页面显示的大小终于一致了**：以前文件列表、传输页、文件详情、播放页信息、对话空间、首页容量条、存储库与存储分析各自算一套（有的保留 2 位小数、有的四舍五入到整 GB），同一个 1.5 GB 的文件在两页能显示成两个值；现在全部走同一个格式化入口。
- **修掉「存储库/文件页底部剩余空间」显示成 0.0 TB 的问题**：判断单位时把「GB 数 ≥ 1024」当成了该进 TB，一块还剩 1.5 GB 的盘会被显示成 `0.0 TB`，现在按真正的 1024 进位显示 `1.5 GB`。
- **文件类型判断归一**：筛选器的「视频 / 图片 / 音频 / 压缩包」与回收站、媒体库以前各记一套扩展名，tif/tiff、avif/svg、opus/ape 在不同页面被判成不同类型；现在只有一份类型表，筛选里选「图片」和回收站显示的图标不会再打架。
- **二级页面（告警 / 用户 / 设备 / 存储库 / 存储分析 / 维护 / 审计 / 检查更新）跟随所选主题**：这些页面原先各自进入时没有应用主题，选了云白/暖沙/丁香/桃粉会突然变回墨蓝深色；现在统一由基类在 `onCreate` 里先套主题，并加了护栏测试，新页面不可能再漏。

## Android 1.9.98（2026-12-07）

- **媒体页长按 / ⋯ 直接出动作单**：图片、视频、音乐和文件夹行不再只能点开看，长按或点行尾的 ⋯ 就能重命名、删除、移动复制、分享到对话空间、打包下载、加入合集 —— 和文件页同一套动作，不再需要先跳到文件页找。
- **搜索结果长按出动作单**：结果行长按可直接「打开 / 打开所在目录 / 收藏 / 详情」，在搜索里就能顺手整理，不用退回列表再定位。
- **回收站可以按名称 / 大小 / 删除时间排**：以前右上角「按删除时间 ›」只是个画上去的箭头，整行点不动；现在点一下就在三种排序间切换，切换只重排本地列表，不重新请求服务端，也不影响回收站保留天数的提示。
- **筛到没有结果时不再是一片黑**：文件页现在会区分「这个目录本来就空」和「筛选条件太严」，后者提示放宽条件并给一键「清除筛选」，不会再让人以为文件丢了。
## Android 1.9.97（2026-12-07）

- **访问口令不再出现在 URL 里**：以前缩略图、播放、下载、打包、字幕这些直链都会把 `?token=` 拼在地址上，服务端访问日志、反向代理、以及「复制链接」分享出去的内容都会带着口令。现在统一改成 `X-Token` 请求头（只在访问本机服务端时附带，不会发给第三方域名），链接里不再有口令。
- **播放、看图、下载照常**：ExoPlayer、Coil、系统下载器与传输服务都改成用请求头发令牌；崩溃日志的脱敏规则不变，`?token=` / `?vt=` 仍会被打码。
- **从外部应用打开对话空间附件时例外**：第三方应用无法自定义请求头，这种情况下仍会为这一次性地址附带口令（不复制、不外传）。
## Android 1.9.96（2026-12-07）

- **卡顿与「无响应」的根子在主线程查库,这次拔掉了**：App 以前允许在主线程直接读数据库(启动、播放、打开离线文件、切页时都在主线程同步查表),文件多或缓存多时就会出现几百毫秒的掉帧甚至 ANR。现在这个开关已关闭:启动时在后台把「已缓存的离线文件」和「续播进度」两份索引读进内存,播放、打开缓存、离线相册、文件列表这些热路径只读内存,写操作统一挪到后台线程。日志里若再出现主线程访问数据库,会被直接拦住并报错,便于定位遗漏。
- **离线缓存不再每次打开都做一次全表体检**：以前打开离线相册 / 离线文件会顺手把每条缓存记录都查一遍、每个文件 stat 一次,缓存几百个就明显卡;现在直接用启动时建好的索引,打开即列表。

## Android 1.9.95（2026-12-07）

- **滑动更顺、图片更省流量**：文件列表的日期格式化、缩略图请求与行分区不再每帧重算（此前滚动时每帧都新建日期格式化器、重新入队缩略图、分配两个新列表）；列表 / 网格缩略图改成按实际显示尺寸请求（160 / 280px，此前一律 320px），同一屏图片流量约减半。
- **传输页不再全天候轮询**：只有停在「传输」页时才每秒刷新，切走立刻停；文件页「N 个文件上传失败」提示改成状态推送，不再每秒唤醒主线程。
- **首页冷启动少发 2~3 个请求**：存储库、磁盘、版本、服务端名称并发获取，磁盘信息复用同一次结果（此前 5 个请求严格串行、`/api/disks` 一次启动要调 3 次）。
- **大图更稳**：GIF 解码不再每次绑定都起一个裸线程（快速翻页会堆线程，还可能把图贴到已被复用的格子上）；单张动图超过 32MB 直接放弃解码，避免一次吃掉上百 MB 内存。
- **相册备份只在非计费网络且电量不低时运行**，失败按指数退避重试（此前蜂窝网络也会跑、失败后 15 分钟又硬来一次）。

## Android 1.9.94（2026-12-07）

- **弹窗不再是紫灰底**：所有对话框、底部弹层、输入框容器的底色改成跟随当前主题（此前用的是 Material 默认的紫灰色，在墨蓝、云白等主题里很突兀）。
- **十套主题的主色按设计令牌校准**：例如「墨蓝」由 `#5B9BFF` 调为 `#6EA8FE`、「琥珀」由 `#F5A623` 调为 `#E7B368`，深浅与对比度不变；以后改令牌忘了重新生成，构建脚本与单测都会报错，不会再出现「设计稿和 App 对不上」。
- **播放器固定纯黑**：全屏播放页不再跟随浅色主题（以前云白 / 青瓷等主题下，纯黑画面顶部会压一条浅色状态栏）。

## Android 1.9.93（2026-12-07）

- **文件页不再「莫名其妙少文件」**：以前从「更多 → 搜索历史」点一个词，会把它写进一个没有输入框的隐藏过滤状态，之后每个目录都被静默过滤，界面上既看不到关键词也没有清除入口。现在文件页只按类型 / 大小 / 时间筛选；点搜索历史直接进搜索页并预填关键词。
- **搜索结果的文件夹能直接点进去**：点目录会回到文件页并定位到该目录（以前只把路径复制到剪贴板 + 弹一句提示，看起来像点了没反应）。
- **首页「照片」进的是照片**：以前和「媒体」共用一个入口分支，点进去是视频列表。
- **传输页统计卡与列表对得上**：卡片里的「下载」条数改按传输队列同源统计，不再出现「传了 3 个文件却显示 0」。
- **文件页移除失效的「全库」切换**：搜索已独立成页，搜索范围在搜索页里选。

## Android 1.9.92（2026-12-07）

- **退出登录会清掉所有「记住的密码」**：指纹登录保存的账号密码、生物识别保存的保险箱密码，退出登录时一并清除——手机交给别人前不用再手动检查；代价是下次登录要自己输密码（勾「记住」会重新保存）。
- **App 数据不再进系统云备份，访问口令改为加密存放**：关闭清单里的自动备份（原来默认开启，`config` 与口令会随备份上云）；全局访问口令从明文 SharedPreferences 迁移进 Keystore 加密存储，老版本升级会自动迁移。
- **隐私面收窄**：分享 / 另存 / 安装更新用的临时文件只落在 `cache/share`、`cache/update` 两个目录（不再暴露整个 files / cache 树）；崩溃详情里的 `token` / `vt` / `Authorization` 自动打码，崩溃日志从外部存储移到应用私有目录；下载与对话空间通知在锁屏上隐藏文件名与正文；保险箱缩略图不再写入图片磁盘缓存。
- **安装包改为 release 签名包**：发版脚本默认出 `linNasPro-<版本>-release.apk`（此前默认是 debug 包），体积更小、可直接分发；本地调试要 debug 包时显式传 `-DebugBuild`。
- **界面回归基线扩到 10 套主题**：首页 / 文件 / 设置三个页面在全部 10 套主题下都有截图基线（41 张），换主题、改配色时能自动发现「某一套主题的配色没跟上」。
- **启动与数据库的可观测性**：调试版启动即检测主线程磁盘 / 网络访问（只打日志、不影响 release 包）；数据库结构变更开始保留版本快照，升级路径可在测试里校验，避免老用户升级后闪退。

## Android 1.9.90（2026-12-06）

- **保险箱不再「每次进入都要密码 / 生物识别」**：解锁状态跟着这次登录的进程会话走——退出保险箱页面、去别的页面转一圈再回来都直接恢复；只有杀掉 App（进程结束）或退出登录后重新登录，才需要重新验证。想立刻锁上，用保险箱顶栏的锁定按钮。
- **我的收藏 / 我的合集补上搜索**：顶部新增搜索框，收藏夹、散落收藏、合集、合集内的目录与内容都按名称实时过滤；搜索无结果时给出「没有匹配的内容」，与「一条都没有」的空态区分开。
- **收藏夹、合集支持重命名与删除**：列表行与网格瓦片右上角新增 ⋮ 菜单（以前只能新建，建完既改不了名也删不掉）。删除收藏夹不会取消收藏，删除合集不会删磁盘上的文件，二次确认里写清楚了。
- **合集列表行显示封面**：列表模式下合集行用合集里第一张图片 / 视频的缩略图当封面，和网格瓦片保持一致。

> **未发布（Web 2.5.1 / 服务端 1.18.30，2026-12-07）**：修复两个保险箱问题——
> - **导入文件夹后系统重启出现 `a (1)` 重复目录**：跨盘复制到一半进程被杀，目标目录留下半成品；重启续跑时 `vaultUniqueDirName` 见目录名已被占用又建了一个 `a (1)`。修复为：中断续跑直接续写同一个目录（逐文件覆盖、幂等），不再新建；附 `TestVaultImportDirResumeNoDuplicate`。
> - **保险箱侧边「按类型」数字统计全是 0**：解锁后只在 scope 非 dir 时才扫全量清单，而解锁默认 scope 是 dir，flat 清单永远为空。修复为解锁后无条件后台扫描，侧栏统计解锁后即可见。

> **未发布（服务端 1.18.31，2026-12-07）**：保险箱目录重命名瞬时失败兜底——
> - **重命名保险箱里的文件夹偶发「重命名失败」**：Windows 上重命名目录要求目录里没有任何进程持有打开的句柄，杀毒 / 搜索索引刚扫完新写入的大文件时会瞬时报「Access is denied / being used by another process」，实测等 20 秒重试即成功。修复为服务端对这类瞬时锁自动重试（6 次 × 400ms），永久错误（权限 / 路径）仍立即返回；附 `TestRenameVaultDirRetry*` 两个单测。
## 未发布（Web 2.5.0 / 服务端 1.18.29，2026-12-06）

- **操作全部上移到顶部工具条，内容区只展示内容**：我的收藏 / 我的合集 / 文件分享 / 回收站四个范围的类型筛选、搜索、全选、排序、视图切换合并成页头唯一一条工具条（`FileToolbar`）；收藏夹卡片、散落收藏、合集下钻（`ComboView` embedded 通过 Teleport 把返回/标题/筛选/操作搬进页头）都不再在内容区多出一行；「新建收藏夹」与「新建合集」按钮统一到页头同一位置。
- **回收站表头去掉重复的全选**：全选只保留在顶部工具条一处，表头只剩列名（名称 / 大小 / 原位置 / 删除时间 / 剩余）。
- **媒体库视频播放器 / 图片查看器按音乐播放器版式重做**：从「一条播放条 + 卡片 + 列表」三件套塞进两列网格（左列大片空白、列表掉行）改为「顶部返回条 + 左观看卡 + 右列表/信息卡」；视频补齐倍速菜单（0.5×–3×）、循环、上一个/下一个、音量与静音、画中画、全屏与键盘快捷键（空格/K、←→ 5s、↑↓ 音量、M、F、Esc）；图片补齐缩放 / 旋转 / 适应窗口 / 幻灯片（3s）/ 胶片条，右侧改 EXIF 信息卡（尺寸、拍摄时间、相机、镜头、ISO、光圈、曝光、焦距、路径）与下载 / 原图 / 复制路径；收藏夹卡片改为 2×2 封面拼贴 + 悬停「打开」按钮，并支持把文件直接拖进收藏夹。
- **构建门禁：release exe 必须是 GUI 子系统**：新增 `scripts/check-exe-subsystem.ps1`（读 PE 可选头 Subsystem，2=GUI / 3=Console），`scripts/release.ps1` 构建后强制校验，手工 `go build` 漏掉 `-H windowsgui` 时会直接报错，避免再出现双击弹 CMD 黑窗的产物。
- **四界面 UX 优化收尾（我的收藏 / 我的合集 / 图片播放 / 视频播放，批 0~3）**：四范围（收藏/合集/分享/回收站）继续常驻「我的文件」主界面、不拆路由。批 0 抽出 `AggScopeView`/`AggCard`/`useCover`/`useAggSelection`/`AggFilterBar` 共用组件、下钻改用 `ComboView` embedded（点目录不再跳出 scope）；批 1 收藏/合集卡片用真实缩略图 + 失效角标、选中态去阴影、倍速 `[/]` 步进 bug 修复、服务端列表补 `missing`/`size`；批 2 分享/回收站迁入共用外壳、聚合页支持类型筛选/搜索/批量加入收藏夹、图片浏览器补触摸三手势 + 缩略图胶片条 + 幻灯片 + 旋转 + EXIF 信息、视频播放器控件分层 + `menuOpen` 浮层互斥 + cc 字幕 + 窄屏适配；批 3 视频进度条悬停画面预览（新增 `GET /api/video/frame` seek 抽帧接口，无 ffmpeg 时静默降级为时间文字）、文件夹封面 2×2 拼贴（视口内懒加载限流）、音乐页循环图标统一为 SVG。
- **保险箱导入进度条移到页内底部任务区（暂停 / 继续）**：进度条从悬浮条改为保险箱解锁后界面底部的专用任务区（高度与顶部操作栏一致）；从浏览页发起导入后切回保险箱页自动接续显示；「暂停 / 继续」按钮控制任务（条目边界暂停，剩余条目保持未完成）。
- **保险箱导入意外中断自动接续**：导入任务落盘（vault-tasks.json），页面加载时自动恢复活动任务继续跑完，中断不再从头再来。
- **保险箱「导入加密」按钮**：「上传加密」左侧新增「导入加密」——从存储库选文件夹、勾选文件或文件夹、指定保险箱目标目录（相对路径）批量导入加密。
- **重复导入去重**：目标目录已有同名条目自动跳过（目录按名、容器按头部大小、明文按大小），导入结果报告「已存在，跳过」。
- **查重升级为全局**：`vaultExistingMap` 从只扫目标目录改为递归扫描整个保险箱——同一文件导入到任意目录（根目录 / 子目录）都会按「同名同大小」跳过并计数，杜绝跨目录重复（用户曾因此同一文件在根目录与 sub/ 各存一份）。
- **保险箱「移入保险箱」改异步任务 + 底部进度条**：导入不再同步阻塞页面；发起后保险箱解锁界面底部固定一条进度（实时显示 done/total，完成后满格变绿），任务完成自动消失。
- **保险箱侧边「按类型」过滤生效**：图片 / 视频 / 音频等类型 chip 按文件类型过滤当前列表（目录 scope 不受影响）。
- **我的收藏 / 我的合集视图切换生效**：顶栏「列表 / 网格」对收藏夹主页卡片、下钻层、合集卡片全部生效（此前收藏夹恒为卡片、下钻恒为行，切换无感）。
- **收藏夹卡片样式与其它界面统一**：缩略图盒 + 名称 + 元信息左对齐，hover 主色描边，与合集 / 文件卡片一致。
- **合集下钻改「文件夹在上、文件在下」分区**：进入合集后上方文件夹区、下方文件区，点文件夹在当前页展开目录内容（修复「目录读取失败」——旧实现把目录条目丢了，只剩文件）。
- **播放 / 查看界面与媒体库视图互斥**：点开视频或图片后，播放器**替换**整个媒体库视图（不再与网格重合）；浏览态才显示网格。
- **收藏夹 / 合集下钻改为文件浏览模式**：下钻层用列表行（图标 + 名称 + 大小 + 时间）展示，所有操作在当前页面完成，不再跳「我的文件」目录。
- **修复「我的收藏」页 TDZ 崩溃**：收藏夹列表声明提前到聚合加载之前，进入页面不再报 `Cannot access 'Ye' before initialization`；有收藏夹时不再误显示「还没有收藏」空态。

- **媒体库右上角「新建合集」按钮去除**（合集入口在「我的合集」页保留）。
- **进入播放 / 查看界面后**：「视图」分段与右侧「全部存储库 / 全部大小 / 最新」三个筛选下拉自动隐藏，页面回到纯观看状态；点「返回媒体库」退出。
- **播放按钮选中态时点「类型」即可在三个播放界面切换**（视频 / 图片 / 音乐），播放器先关闭再切换，不再盖住网格。
- **视频 / 图片播放界面改为左右分栏**（参考音乐播放界面）：左侧观看（视频舞台 + 上一部 / 下一部；图片舞台 + 底部小图条），右侧列表（「全部」+ 文件夹名 chips 可切换、新建播单、曲目行点击跳转高亮）。
- **我的收藏**：进入后先展示收藏夹（文件夹样式卡片，单击选中、双击下钻夹内内容），散落收藏收在下方小节；空态文案分层（还没有收藏夹 / 还没有收藏）。
- **我的合集**：双击合集在当前界面进入下一层（不再弹窗），下一层按子目录 + 文件聚合展示。

## 未发布（Android 1.9.89 / 服务端 1.18.26，2026-12-06）

- **`/api/ls` 不带 vpath 的坑**：目录列表条目只有 name/isDir/size，合集子目录的 vpath 由父目录拼回，修掉「点进文件夹仍然空白」。
- **合集里点文件夹能看到内容了**：合集里放的常是「文件夹条目本身」，之前按前缀聚合拿不到任何子条目，点进去一片空白；现在进入子目录改为按真实目录列内容（目录在前、可继续下钻、文件直接打开）。
- **合集播放有选集**：从合集里播放视频时，选集范围是该合集里的**全部**视频（含文件夹里展开出来的，按路径排序去重），播放器的上一集 / 下一集可以一直在合集内走完。
- **保险箱根目录返回直接退出**：不再先锁屏再要求点第二次返回；仍会先锁定内容再离开页面，重新进入需要密码 / 生物识别。
- **Web 端「移入保险箱」手机端能看到进度**：保险箱导入 / 导出任务现在投影进统一任务中心（`/api/tasks` 与 SSE 推送，任务 kind 为 `vault`），手机端传输中心与首页「进行中任务」都能看到实时进度与百分比；这类行不显示暂停 / 清除按钮（任务归保险箱队列管理）。

## 未发布（Android 1.9.87，2026-12-06）

- **我的收藏 / 我的合集支持列表、网格切换**：顶栏右侧新增视图按钮，收藏夹、散落收藏、合集、合集内的内容都跟随同一个开关（记在本机偏好里，下次进入保持）。
- **合集打开不再像「没有内容」**：合集里放的多是文件夹，进入合集时会把文件夹里的视频 / 图片 / 音乐一并展开列出（列表里单列「合集里的内容」，网格里直接铺方块），文件夹仍可继续下钻；文件页「合集」入口也统一落到这个页面的合集 tab（旧的合集页只按视频类型展开，放文件夹时会显示「暂无视频」）。
- **保险箱新增面包屑**：顶栏下方显示「保险箱 / 子目录 / …」，点任意一段直接回到那一层。
- **保险箱手势不再一滑就退出**：返回手势/返回键先退一层；已在根目录时改为「锁屏」而不是关掉页面，要退出请用左上角返回（未解锁时）或锁屏后再退。
- **首页「照片备份」不再总显示失败**：读不到文件大小（云相册占位图等）的照片以前被计为失败，且一张失败会中断整批，导致同一张照片每次重跑都失败、首页永远挂着「有失败」。现在这类照片计入「跳过」，单张失败也不会中断整批（连续 3 张失败才停），下次同步即可恢复正常状态。

## 未发布（Android 1.9.86，2026-12-06）

- **我的合集改成文件浏览模式**：合集内的目录不再弹层，点一下就在当前页进入下一层（顶栏标题变成目录名、返回键退一层）；下一层会把合集里属于该目录的条目按「子目录 + 文件」聚合展示，和文件页看文件夹的方式一致。
- 合集根层也按「文件夹在前、文件在后」排序；目录只收录了单个文件时进到空层，会给出「在文件页打开」的出口。

## 未发布（Android 1.9.85，2026-12-06）

- **我的收藏改成文件浏览式**：进入后直接列出「收藏夹」（像文件夹，点进去看里面的条目）和「还没归进收藏夹的收藏」，不再是一排横向 chips；点内容即开始播放 / 查看（视频进播放器、图片进查看器、文档进详情）。
- **每行右侧「更多」**：收藏条目可「查看详情 / 移动（到其它收藏夹）/ 复制链接 / 取消收藏」；收藏夹里的条目为「移出收藏夹」。
- **我的合集改为页内下钻 + 列表**：点合集在当前界面进入下一层（不再弹窗），内容由三列宫格改成列表行；每行「更多」可「查看详情 / 移动到其它合集 / 复制到其它合集 / 从合集移除」。

## 未发布（Android 1.9.84，2026-12-06）

- **我的收藏对齐服务端**：收藏 / 取消收藏改走服务端 `/api/favorites`，与 Web 端同一份数据（此前只写本机 Room，Web 上收的收藏在 App 里看不到）。升级后若服务端为空而本机有旧收藏，会自动一次性迁移上去。
- **收藏夹**：收藏页新增「我的收藏 / 收藏夹」区块，可新建、删除收藏夹；长按收藏可选「移入收藏夹」「取消收藏」；点收藏内容直接查看（图片进查看器、音视频进播放器、文档进详情页）。
- **合集可以主动加内容**：合集详情右上新增「添加内容」，可浏览存储库逐级勾选文件加入合集；合集 / 收藏夹里的目录条目改为页内弹层浏览，不再跳「我的文件」。
- **版本检查默认显示完整更新日志**：打开页面即拉取清单并全部展开（去掉 260dp 内滚动，历史保留 12 版）；有新版本时日志区顶部插入醒目的「待更新」临时条目，安装该版本后自动并入正式日志。
- **发布脚本更新日志提取修复**：过去只识别「## 未发布（Android …」标题，已发布段落全被丢弃，日志才那么短；现在同时识别「## Android x.y.z（date）」，每版最多 10 条、保留 12 版，并改用 .NET 按 UTF-8 读取（无 BOM 也不会乱码）。

## Android 1.9.83 / 服务端 1.18.25（2026-12-06）

- **修复「检查更新永远显示已是最新版」**：`release.ps1` 在 PowerShell 5.1 下把单元素 `history[].notes` 压平成字符串，服务端按 `[]string` 解析整份 `android-version.json` 失败后回退为扫描 APK（`versionCode=0`），于是新版本永远比不上本机。现在脚本强制输出数组、Go 端也同时兼容字符串/数组两种形态（`AppVersionHistory.UnmarshalJSON`），并补了回归测试。
- **修复更新日志乱码**：`release.ps1` 用 `-Encoding UTF8` 读无 BOM 的 CHANGELOG.md 时按 ANSI 解码，中文全部损坏；给 CHANGELOG.md 加 UTF-8 BOM。
- **对话空间左右分栏**：本机发出的消息一律靠右、其它设备靠左。除原始设备 ID 外，现在也认服务端设备注册表的哈希 ID，并记录本会话刚发出的 seq，避免请求头缺失/ID 形态不一致时把「自己说的话」排到左边。

## 未发布（Web 体验修复，2026-12-06）

- **设置侧边栏选中效果撑满整行**：导航项是 `button`，Chrome 内在 flex 列里宽度塌成内容宽（98px），选中胶囊比侧栏窄一截；补 `width: 100%` 后选中项与侧栏同宽。
- **「我的合集」点文件夹页内展开**：合集内容里的目录条目不再跳「我的文件」，在弹窗里直接拉子项列表页内浏览（可逐级展开、返回合集）；媒体条目原地打开、文档仍跳所在目录定位。
- **媒体库页内播放 / 查看**：点视频卡片在媒体库页面内播放（页内播放器 + 上一部 / 下一部 + x/N 计数），点图片在页内查看（页内查看器 + 上一张 / 下一张），不再弹全屏。
- **媒体库图片抖动真因**：虚拟网格的 `content-visibility: auto` 用 260px 估算离屏卡片高度，滚入视口真实高度不同造成加载前后跳变；移除该规则（分帧渲染保留），卡片盒子稳定。
- **首页照片备份设备名与运行状态**：设备名优先用设备管理别名（此前显示机型名）；「未运行」判定此前只看 `lastTs`（旧值），改为 `max(ranAt, lastTs)`——设备今天跑过就不再误报未运行。
- **收藏 / 合集单击只选中、双击进入**：「我的收藏」「我的合集」统一遵循文件浏览的交互规则——单击只选中看详情（合集不再单击直接弹内容），双击才进入（打开合集内容 / 打开媒体）。
- **合集内展开目录不跳侧栏**：合集弹窗里点文件夹只在弹窗内拉子项列表（可逐级、返回合集），不再触发「定位到所在目录」的侧栏跳转；媒体原地打开、文档仍跳目录。
- **类型切换即退出页内播放 / 查看**：媒体库点播放后「播放」按钮呈选中态；此时切换类型（视频 / 图片 / 音乐）或视图，页内播放器 / 查看器先关闭再切——此前播放器盖住网格，切换看似无作用。
- **视频播放 / 图片查看界面影院化**：视频舞台改暗色影院底 + 画面投影，图片舞台改棋盘底衬 + 轻投影；顶栏统一为「返回 + 文件名 + x/N 胶囊」，上一部 / 下一部改为分段胶囊导航（与顶栏同款），替换此前的朴素提示行。

## 未发布（Android 1.9.82 / 服务端 1.18.24，2026-12-06）
## Android 1.9.82（2026-12-06）

- **图片查看器背景按主题 + 图片自适应**：不再固定纯黑。底色由当前主题（10 套）向 ink 压暗，浅色主题压得更狠以托住白字；再混入当前图片平均色（压暗到亮度 ≤0.34 后以 40% 混入）做余韵，切图时 260ms 渐变过渡。
- **底部导航按压层次**：栏高 62→68dp、子项最小高度 52dp、图标 22dp，按压缩放不再显得"贴底"。
- **合集与收藏页内详情**：点合集在当前页展开三列网格，可「播放全部」，空合集有引导文案；点图片直接进查看器、点音视频直接进播放器（合集内容作为播放列表），不再跳回旧版合集页。
- **设备管理改名即时同步**：改本机别名后首页「照片备份」卡立刻显示新名字，不再出现两处不一致。
- 服务端 1.18.24 补丁：被禁设备仍可访问登录 / 状态 / 配对接口（`deviceGateExempt`），避免设备被禁后 App「登录不上」而无法自助解禁。

## 服务端 1.18.24 / Web 2.3.8（2026-12-06）

- **照片备份设备不再重复、显示设备管理别名**：同一台手机重装 / 系统多开会上报两个 `X-Device-Id`，此前按上报 ID 各记一条、显示机型名——「设备」页的备份区块同机型出现两条且名字不是设置里起的别名。现服务端按机型名合并上报（计数累加、时间取最近），并按设备注册表把别名带进备份区块（`alias` 字段）；Web 显示优先用别名。设备注册表展示 ID 与备份上报 ID 的换算（sha256("did:"+id) 前 6 字节）两端对齐，同一物理设备不再分裂。
- **「我的合集」内点媒体原地打开**：合集内容弹窗里点图片 / 视频 / 音频不再跳到「我的文件」目录，直接在当前页用查看器 / 播放器打开（与浏览页内聚合媒体同款逻辑）；点文档仍跳到所在目录定位。
- **媒体库图片抖动修复**：网格封面此前被两条 `aspect-ratio` 规则覆盖（1/1 被 4/3 盖掉），图片加载前后盒子比例变化造成「尺寸变大又恢复」；统一为方形 1/1，加载中显示占位底色。
- **图片查看器增强**：相邻图预加载（解决「下方图片没加载出来」）、加载中转圈占位、淡入过渡、底部文件名 + 「x / N」计数。
- **视频播放器增强**：标题栏补「所在目录」副标题；选集抽屉更名「播放列表」（本就支持点选切换）。

## Android 1.9.81（2026-12-06）

- 见下条 1.9.82 前的转场 / 毛玻璃条目（同批次发布）。

## Android 1.9.81 转场与毛玻璃（2026-12-06）

- 二级页统一滑动转场：22 个二级页启用右侧滑入/滑出动画（`Theme.LinNasPro.Child` + 四向 anim）。
- 顶栏滚动收窄：文件 / 媒体 / 传输三页列表滚动后页头收窄为单行 + 半透明毛玻璃底；传输页吸顶胶囊条。
- 对话空间 / 保险箱视觉升级已在 1.9.80 交付。

## 未发布（Android 1.9.80，2026-12-06）

- 对话空间 v2：日期分隔胶囊、消息气泡主色渐变、智能自动滚底（读历史不再被新消息打断）、全圆角输入框（聚焦主色描边）、来源标签去描边。
- 保险箱 v2：列表行卡片化 + 按压缩放、选中徽标替代「✓」前缀、锁定页品牌化锁形徽章、选择栏浮动胶囊、进度条渐变填充。

## 未发布（Android 1.9.79，2026-12-06）

- 外观与体验：设置首页改为 v6 卡片语言（渐变卡 + 点缀色图标砖 + 按压缩放）；主题色卡新增迷你预览（顶栏/列表行/主色条），十套主题一眼可辨。
- 连接服务器：新增「扫码连接」。
- 图片查看器：深色渐变 + 中央光晕背景。

## 未发布（Android 1.9.78，2026-12-06）

- 连接服务器：新增「扫码连接」，扫电脑端「配对二维码」即可填好地址并直连。
- 图片查看器：背景改为「深灰渐变 + 中央光晕」，替代纯黑。
- 版本检查：历史更新日志卡片支持滚动查看最近 8 个版本；检查更新不再替换日志。
- 修复：我的收藏与合集页未在 manifest 注册导致点击报错。
- 文件详情操作宫格固定 4 列两行；首页「备份」宫格可跳转备份页。
- 设备管理：在线设备显示绿色状态点。

## 未发布（服务端性能优化第二批，2026-12-06）

- **分享计数不再每次访问都重写 `shares.json`**：`RecordVisit` / `ConsumeDownload` 此前每次调用都把整份分享列表 `MarshalIndent` + `WriteFile`，而分享页每进一个目录、每个 Range 续传请求都会触发，等于把全局锁一直卡在磁盘 IO 上。现改为按 2 秒窗口合并落盘（内存里配额判定仍即时生效），管理员增删改与进程退出仍立即写。**链接失效（单次链接用尽 / 下载次数用尽 → `Disabled`）属安全相关状态跃迁，强制立即持久化**，不等窗口——否则进程崩溃后已失效的链接会复活。`main.go` 退出时 `shares.Close()` 兜底落盘。
- **Zip 打包改「并行读、串行写」**：`handleZip` 原先串行 `WalkDir` + `os.Open` + `io.Copy`（32KiB 缓冲），小文件多的目录打包时磁盘读与写出完全串行。现拆成「先收集条目（只取元数据）→ 再写入」，写入阶段用窗口令牌限流的 worker 池并行预读下一批文件正文，让磁盘读与当前条目的 Deflate 压缩 / 网络发送重叠。令牌在**消费方写完后**归还（worker 写完就还会导致内存无界），已派发未写出条目数恒 ≤ 窗口（4），内存上限 ≈ 4 × 8MiB；超过 8MiB 的文件仍由消费方流式读取，不整块进内存。流式拷贝缓冲由 `io.Copy` 的 32KiB 换成 `sync.Pool` 复用的 256KiB。写入顺序与收集顺序一致，已压缩格式仍走 Store。

> 上一批（`c9e5db3`）已覆盖仪表盘回收站计数、备份匹配 N+1、空间分析下推 SQL。审计日志的异步批量落盘已由 `1cc54b7` 完成，本批无需重复。

## 未发布（Android 1.9.76 / Web 2.3.7 审查收尾，2026-12-06）

- **退出播放页不再阻塞主线程**：`onStop` / `onDestroy` / 播放失败 / 切视频四处此前在主线程同步写 Room（`runBlocking`），退页瞬间可能卡住动画与返回手势；全部改用既有的串行异步队列（`PlaybackStore.saveAsync` / `clearAsync`），落库仍按提交顺序 FIFO，进度不丢也不乱。
- **BrowseView 拆分第一步**：3760 行的浏览页把虚拟滚动窗口与键盘导航光标数学抽到 `browseMath.ts`（`virtualWindow` / `nextCursorIndex` / `cursorRange`），补 12 例单测——此前这些计算内联在 computed 里不可测，改滚动 / 导航时没人敢下手；视图侧只把响应式状态喂进去，行为不变。
- **`release.ps1 -Overwrite` 修复**：`Move-Item -Force` 在 PowerShell 5.1 目标已存在时报 "Cannot create a file when that file already exists"，重出同版本包必失败；改为 `Copy-Item -Force` + 删源，稳定覆盖。顺带修掉 write 工具写文件时丢掉的 UTF-8 BOM（PS 5.1 下无 BOM 的中文 here-string 解析失败）。

## 未发布（Android 1.9.75，2026-12-06）

- **触感补齐（P5）**：媒体网格/列表/文件夹行点击、文件列表与网格卡打开、「我的」入口行、全部二级页 `SubRow` 行统一补轻触反馈；`SubRow` 长按（呼出操作菜单）同步加长按触感。触觉走 `View.performHapticFeedback`，遵守系统触觉开关。
- **滚动质感（P5）**：首页与「我的」滚动超过 8px 后，页面顶端淡入一条与主题一致的渐变提示（内容从页头下滑出的层次感），减少动态效果开启时不播放。
- **主题一致性（P5）**：首页照片备份设备块渐变、我的页存储进度条渐变、连接服务器 hero 渐变的第二停色不再写死紫色，改由当前主题的 primary/ink/success/danger 派生 —— 10 套主题下渐变与整体色板一致。

## 未发布（Android 1.9.74，2026-12-06）

- 全局加载骨架升级：媒体/搜索加载占位改为带微光扫过效果的方块与行骨架（`Motion.kt` 的 `linShimmer`），二级页 `SubLoading` 改为行式骨架卡。
- 空态插画化：新增 `EmptyIllustration`（文件/媒体/搜索/传输/通用五种线稿插画），媒体、搜索、存储库、设备、告警、离线缓存等空态统一替换；离线缓存空态带「返回传输页」快捷操作。
- 首页状态卡数字滚动动画：已用容量与进度条随数据变化平滑过渡（720ms 缓动）。
- 媒体加载中显示「正在读取媒体…」提示行。
- 截图基线重录（骨架/空态样式变化）。

## 未发布（Android 1.9.73，2026-12-06）

- **内容密度（P3）· 首页宫格 2×4 分组**：8 个快捷入口按「文件/媒体/传输/保险箱」与「对话/备份/设备/照片」分成两块，组间多留 6dp —— 原来 8 个平铺格子视觉上成一整片，现在读得出两组语义；每格加按压缩放反馈。
- **内容密度（P3）· 媒体墙 4 列**：媒体网格从 3 列改 4 列（390dp 下每格约 84dp），间距收到 4dp/行距 8dp，首屏照片数从约 9 张提到 12 张；文件名收成单行 11sp（两行会把行高撑成封面两倍，破坏照片墙节奏），完整名在查看器里可见。
- **修复媒体占位图标过大**：占位图此前按 drawable 原始尺寸绘制，4 列下图标比格子还大；改为居中 + 内缩 18dp，加载成功后切 `CENTER_CROP` 铺满。
- **内容密度（P3）· 文件网格间距**：文件网格卡原「卡 8dp 外沿 + 页面 16dp」造成边缘 24dp 空白、两列被压窄；改为网格统一 8dp 间距、卡只留 4dp 外沿，首屏可见文件数增加。
- 截图基线与单测同步（474 例）。

## 未发布（Android 1.9.72，2026-12-05）

- **空间层级（P2）**：卡片底色从「同底色 + 描边」改为相对页面抬一档的竖向渐变（`linCardBackground`，卡中卡再抬一档），深色主题下终于能看出"一块卡"；描边透明度从 0.72 降到 0.55，层次交给底色与投影而不是线框。
- **按压反馈（P2）**：文件列表行、文件网格卡、媒体网格/列表/文件夹行、我的页入口行统一改用「缩放 + 压暗」的弹簧按压态（`linPressScale`，按下 0.965~0.99 缩、弹回 damping 0.62），替掉会溢出圆角、在深色下发灰的默认 ripple；不可点击的置灰行不加反馈，避免"点了没反应"的错觉。
- 截图基线同步更新（files / home / media / me / transfer / share_receiver 系列）。
- **审查修复（错误分流 / ANR）**：`del()` 与上传分片失败分支此前不识别 401/429——多用户模式 token 过期时删除静默失败、限流时不退避直接连打，现在与 `get()`/`post()` 同口径分流（429 抛 `LockoutException` 按 `Retry-After` 退避，401 抛会话过期）；收藏 / 最近 / 搜索历史的 15+ 处主线程 `runBlocking` Room 访问全部改为 `suspend`，文件页、保险箱、看图、详情、分享接收、首页均在协程内查询，消除 ANR 风险；顺带清理 `LinNasClient`/`ClientUpload` 的重复 KDoc。

## 未发布（服务端 1.18.23 / Web 2.3.7 审查修复，2026-12-05）

- **服务端审查修复**：共享收件箱上传新增每 IP 滑动窗口限流（60 次 / 10 分钟），防口令被暴力猜测打满磁盘；上传 complete 前重校验目标目录，目录被并发删除时返回 409 而非把文件落到根目录；自动整理规则目录名补 `TrimSpace`——纯空白目录名此前会绕过校验被当成根目录；SSE 任务帧在任务已终态清理后不再向客户端广播幽灵 `update` 帧。
- **保险箱会话续期落盘节流**：解锁会话续期不再每个请求都全量重写 `vault-sessions.json` + DPAPI 保护（多用户 + 高频访问时每请求一次磁盘写），改为 30 秒节流——过期时间照常滑动续期，仅在锚点回拨（换机 / 清缓存）或首访时立即落盘。
- 新增 `organize_rule_test.go`（整理规则校验 20+ 例）与 `space_pure_test.go`（对话空间纯函数 5 组），补齐此前零单测的整理规则与空间摘要逻辑。
- **Web 审查修复**：分享码输入框补 `maxlength="32"`（此前可超长提交被服务端拒绝）；总览页「刷新索引」的 1.2s 延迟刷新定时器在组件卸载时取消（此前离开页面仍会触发一次刷新请求）；命令面板结果过滤与键盘循环位移、数字滚动缓动抽出为 `commandPalette.ts` / `countUp.ts` 纯函数并补 17 例单测（此前零单测）。
- **保险箱流式令牌不再进日志**：`safeAuditQuery` 凭据键列表补 `vt`——保险箱解锁令牌此前会随 `?vt=` 流式 URL 明文写进审计与访问日志（与 token 同等待遇脱敏）。
- **Web 锁屏即作废会话**：单用户模式下「访问口令」本身就是会话令牌，此前锁屏只加罩层、令牌仍常驻 localStorage——锁了个寂寞。现 `lock()` 同时清掉内存与存储里的令牌（用户名保留供解锁界面，`unlock()` 重新认证）；锁定期间的 401 不再把人跳去登录页（罩层还在，直接走解锁）。
- 新增 `auth.test.ts`（3 例：锁屏清令牌、锁定期 401 不跳登录页、未锁定 401 仍跳登录页），此前 auth store 零单测。
- **工程卫生（审查收尾）**：七处状态落盘静默吞错全部改为结构化日志——自动整理作业状态、巡检历史、回收站元数据、账户锁定状态、备份偏好、任务状态、保险箱任务此前写盘 / rename 失败即无声丢弃（用户可见状态丢失且无痕迹），现在失败都进 `linnas.log`；`hidden.go` 包注释补收藏夹刻意不区分 MediaHide 的口径注记，防止后来者当 bug 修；CI 新增 `vuln-scan` job（`govulncheck` 扫服务端 + `npm audit --omit=dev` 扫 Web 生产依赖）；`scripts/check-coexistence.ps1` 发布自检脚本落地（静态隔离核对 + Go 共存单测 + 可选 `-ProbePorts` 端口探测），COEXISTENCE.md §9 相应项关闭。



## 未发布（Android 1.9.71，2026-12-05）

- **紧急修复：改过「本机设备名称」后连不上服务器**。设备管理里起的别名（中文 / emoji）会被拼进 `X-Device-Name` 请求头，OkHttp 对非 ASCII 头值直接抛异常，表现为所有请求失败、App 像断网。现在请求头统一走 ASCII 安全的 `headerDeviceName()`（本地命名 > 机型名，永不含别名），并对非 ASCII 字符做清洗；展示用名称不受影响。
- **传输页不再堆满已完成任务**：服务端任务默认只显示进行中 / 暂停的任务，终态（完成 / 失败 / 取消）折叠，标题右侧可点「显示已完成」展开。
- **图标语义补全**：新增「文档」「压缩包 / 安装包」两类图标（`ic_doc` / `ic_archive`），文件页、首页最近文件、媒体占位统一走 `FileKinds.visualOf/iconOf` 单一口径；首页最近文件里的视频不再错用播放三角、备份任务不再错用图片图标。
- **底栏动效**：底栏胶囊与选中图标改为弹簧过渡（`spring`），切换 Tab 时加轻触感反馈；选中态不再瞬间跳变。
- **修复备份页管理员判定**：此前读 `Prefs` 里从未写入的 `role`，管理员始终看不到「服务端备份」区，现改用登录会话角色。
- 新增 `BackupHeaderNameTest`（6 例）、`FileKindsVisualTest`（6 例），同步更新传输页与文件页既有用例；截图基线按新图标重录。

## 未发布（Android 1.9.70，2026-12-05）

- **设计系统落地**：新增 `compose/LinNasDesign.kt`，把 17 种散落字号收敛为 8 级字阶（32/24/20/17/15/13/12/11，含固定行高与字距），圆角收敛为 4/10/14/18 四档，间距收敛为 4/8/12/16/24/32 六档；`LinNasTheme` 把它们接进 `MaterialTheme(typography, shapes)`。
- **全 App 视觉归一化**：39 个文件按新刻度重排字号、圆角与卡片内边距，卡片内边距统一 12/16，行内距 12；消除同屏 5–6 种近似字号造成的"廉价感"。
- **卡片层次**：`SubCard`/`HomeCard`/文件库卡/我的页卡片统一加 `linCardShadow`（深色主题 14dp 环境光、浅色 6dp）与 1dp 顶部高光，卡片从"描边框"变为有浮起感的材质层。
- **首页状态卡深色化**：深浅主题统一为「高饱和主色 → 近黑」渐变 + 白字，修复浅色主题下浅底深字像禁用态、对比度不足的问题；统计数字与标签配色同步调整。
- 新增 `LinNasDesign.kt` 的字阶/圆角/间距/高度常量与 `linCardShadow`/`linCardTopHighlight` 修饰符；截图基线与全量单测同步更新。

## 未发布（Android 1.9.69 / 服务端 1.18.9，2026-12-05）

- **SSE 任务推送带完整任务快照**：`/api/tasks/stream` 的 `update` 帧在 `{type,id}` 之外新增 `task`（doneBytes/totalBytes/speedBps/state…），客户端可就地更新该行而不再每帧拉一次 `/api/tasks`；老客户端忽略新字段，行为不变。
- **安卓传输进度细化**：任务事件带快照时就地 upsert（首次见到的任务插到最前），只在老服务端/`remove` 时回落 refetch；上传分片按 256 KiB 切片上报，进度条不再每 16 MiB 跳一次（HTTP 分片与续传 offset 协议不变）。
- **分享接收可选保存位置**：目标卡可点「更换」，选择器先列可写库、再逐级进入文件夹（可回上一级/面包屑），支持「使用此文件夹」；选择持久化到 `share_target_dir`，目录失效自动回落到「最近上传目录 → 第一个可写库」，上传直接使用所选目录。
- 新增 `SliceRequestBody`/`ShareTargetLogic` 等单测与选择器快照；服务端 `tasks_test` 断言 update 帧携带任务快照。

## 未发布（Android 1.9.68，2026-12-04）

- 修复相册备份「本机设备名称」始终读不到设备管理别名：服务端设备 `id` 是 `sha256("did:"+X-Device-Id)` 前 6 字节 hex，与客户端 `deviceId` 不同源；客户端按同一算法复算本机 id 精确命中记录（`name` 兜底），备份页与后台 worker 都改用该口径。
- 分享接收流程整页 Compose 化：`ShareReceiverScreen.kt`（接收概览 / 目标位置 / 文件列表可移除 / 保存到服务器进度 / 失败重试三态），`ShareReceiverActivity` 从透明浮层 + BottomSheet + AlertDialog 改为独立 Compose 页；新增上传中取消（可确认）、失败可重试；修复重试被 `dispatched` 守卫挡死的缺陷；新增 12 例映射单测与 3 张快照。

## 未发布（Android 1.9.67，2026-12-04）

- 设置页整页 Compose 化：`PreferencesActivity` 成为唯一设置入口（连接/内容/管理/外观/传输/安全/关于 8 分区 + 分区胶囊），删除 `activity_main.xml` 的 `pageSettings` 页、5 个嵌入 ComposeView、851 行 `SettingsTabController` 与隐藏的 `view_backup_legacy.xml`。
- 设置逻辑抽到无 View 依赖的 `SettingsLogic`（口令规则/限速解析/语言映射/系统信息/登出），改密与强制改密独立为 `ChangePasswordActivity`；访问口令、系统信息改为 Compose 对话框；服务器发现统一走 `ServerConnectActivity`。
- 新增 `SettingsSectionTest`、`SettingsLogicTest` 12 例与设置页截图基线；全量单测 427 例通过。

## 未发布（Android 1.9.66，2026-12-04）

- 传输页整页 Jetpack Compose 化：`ui/transfers/TransferScreen.kt`（单 LazyColumn：提示条 → 备份卡 → 主色渐变总览 → 上传队列 → 离线缓存 → 下载与下载位置 → 服务端任务）+ `TransferUiData.kt` 纯映射层；1Hz 刷新改为「映射 → 值变了才写 state」的快照去重，任务行带稳定 key，避免整页重组。
- 删除 `item_transfer.xml` 与旧 renderer 的 findViewById 绑定；`activity_main.xml` 的传输页收敛为单个 `ComposeView`（961 → 370 行）；行内暂停/继续、重试、取消、删除本地缓存、打开、清除已完成等操作行为不变。
- 新增 `TransferUiDataTest` 16 例；传输页截图基线整页重录。

## 未发布（Android 1.9.65，2026-12-04）

- 备份与恢复：本机设备名称改为**直接读取「设备管理」里的本机命名**（别名优先，其次历史本地命名，最后机型名），请求头 `X-Device-Name`、备份设置展示、后台备份 worker 三处统一口径，避免命名不一致导致本机被服务端当成新设备、连接异常。
- 备份设置的「本机设备名称」行改为只读展示 + 提示，点击进入「设备管理」修改。

## 未发布（Android 1.9.64，2026-12-04）

- 媒体页整页 Compose 化：网格/列表/文件夹三种形态共用一套 `MediaScreen`，删除 `MediaGridAdapter`/`MediaFolderAdapter` 与 5 个 `item_media*.xml`（1.9.51 崩溃的「双 adapter + 双 LayoutManager」结构由此根除）。
- 媒体页真分页：首屏 300 条，触底追加（上限 1200），首屏就绪后后台静默预取剩余页，播放列表与图片左右滑仍覆盖全量。
- 网格保留月份分组，列表形态不再插月份标题；续播卡仍只在「视频 + 全部」出现。
- 附带：`CollectionsActivity` 内部改为轻量程序化 2 列网格（行为与旧视觉一致）。

## 未发布（Android 1.9.63，2026-12-04）

- 质量护栏：Roborazzi 截图基线入库（6 屏）并接入 CI `verifyRoborazziDebug`；新增底栏高度回归测试（覆盖 1.9.60 撑满屏幕事故）；签名密钥备份脚本与文档；lint 基线维护约定。
- 无面向用户的界面变更。

## 未发布（Android 1.9.62，2026-12-04）

- 紧急修复：1.9.60 的无障碍改动把底部五 Tab 胶囊栏撑满整个屏幕（`fillMaxHeight` + 无上限的 `heightIn(min)`），已移除子项 `fillMaxHeight` 并给栏高加上限 84dp；其余布局不受影响。

## 未发布（Android 1.9.61，2026-12-04）

- 质量工程：lint 基线落地（`app/lint-baseline.xml`，10 条 Error 已修/精准抑制，其中 `NewApi` 是 API 24–27 真实崩溃风险）；`assembleRelease`/CI 保持 `abortOnError`。
- 性能：传输页离线/下载区改为快照去重（1Hz 轮询不再每秒重建行）、离线缓存页轮询降到 2s 且 IO 线程取数、`notifyDataSetChanged` 全仓归零（改 `setListMode` + `dispatchDiff`）。
- 测试：新增 9 个单测（搜索页/离线页/回收站只读）+ Roborazzi 截图回归骨架（6 屏，`./gradlew :app:recordRoborazziDebug`）。
- 修复：回收站只读账号下页脚「恢复全部/清空回收站」不再出现。

## 未发布（Android 1.9.60，2026-12-04）

- 平板/大屏双栏：文件页左侧列表 + 右侧详情预览（≥600dp 或宽 ≥720dp 自动启用，旋转/分屏实时切换），小屏行为不变。
- 媒体页按月份分组时间线（照片/视频，组内倒序，未知时间置尾）。
- 无障碍：大字号下标题/标签不再截断（7 处 maxLines + 4 处高度下限）、次要文字统一 ≥11.5sp、图标触控区补到 ≥40dp、补齐 12 处 TalkBack 描述与图片「第 N 张」语义。
- 英文文案校对 26 条（省略号统一、大小写与语法修正）。

## 未发布（Android 1.9.59，2026-12-04）

- 播放器：顶栏倍速 chip（1.0/1.25/1.5/2.0 循环，记忆到下次）、睡眠定时与自动连播文案资源化、后台播放/自动连播偏好键名规范化（旧键自动迁移）。
- 文件多选：长按进入选择态，顶栏「已选 N / 全选 / 取消」，批量删除（进回收站）、移动、复制、打包下载、加入离线缓存；目标目录改为通用 Compose 目录选择器（与备份目录共用一套实现）。

## 未发布（Android 1.9.58，2026-12-04）

- 上传：2 文件并发、前台服务通知（渠道 `upload`，13+ 无权限静默降级）、失败文件页顶部聚合条一键重试；分块兜底常量统一为 16MiB。
- 搜索：类型（全部/文件/文件夹）与库 chips、结果分组（文件/文件夹/媒体，带计数）、历史单条删除与清空、回车即搜、空/加载/错误态完善。

## 未发布（Android 1.9.57，2026-12-04）

- 传输页接服务端 SSE（`/api/tasks/stream`）：进度实时刷新、内容变化才重建列表；行内支持暂停/继续/取消/移除（服务端任务端到端可用，恢复 v1.9.30 隐藏的服务端任务段）。
- 离线缓存完整化：下载队列（2 并发、持久化、断点恢复）、仅 Wi-Fi 下载（切回 Wi-Fi 自动继续）、缓存上限与 LRU 自动清理、离线图片/播放走本地文件、容量卡与「全部暂停/继续」。

## 未发布（Android 1.9.56，2026-12-04）

- 备份设置新增「本机设备名称」：改名后立即作为全局 `X-Device-Name` 上报（设备管理/备份记录/审计同步更新），不再只影响首页展示。
- 备份目录物理路径改为按需加载，取不到时显示「—」而不空白。
- 首页「照片备份」设备去重：同 deviceId 只保留最近一次，同名不同 id 合并，统计不重复计数。

## 未发布（Android 1.9.55，2026-12-04）

- 关于页：服务端版本改为实时拉取 `/api/health` 并缓存，不再显示「未知」。
- 生物识别：入口改走新版设置页「安全与登录」分区（含生物识别开关与会话管理入口），不再弹旧版设置覆盖层。
- 会话管理：修复主线程网络请求被吞导致的空白页（改 IO 线程 + 错误/空态），并资源化整页文案。
- 首页照片备份：只显示本机（用备份设置里的设备名），同名重复记录合并，其它设备折叠为「另有 N 台」。
- 主题切换：宿主 Activity 在 onResume 比对主题并重建，切换后立即全局生效。
- 回收站按设计稿重绘：保留期提示条、按删除时间排序、分类图标行、恢复/即将到期徽标、全部恢复与清空双按钮。
- 备份目录：改为「在存储库里逐级选目录」（保存虚拟路径，服务端原生支持），同时展示物理路径。
- 图片查看器：深灰渐变背景、胶片条随大图自动居中（首尾 3 张不居中）、选中缩略描边+微放大。

## 未发布（Android 1.9.54，2026-12-04）

- 工程：把 `main` 合并进 `android-ui-redesign`（分支不再领先/落后），冲突处保留 v6 改版实现；合并后单测 + debug/release 双构建通过。
- 发版：启用正式 release 签名（本地 `android/keystore.properties` + keystore，密钥与证书不入库），`assembleRelease` 产出已签名 APK。
- 瘦身：release 开启 R8 + 资源压缩 + 仅保留 arm64-v8a/armeabi-v7a ABI + 打包排除多余元数据，APK 由 **20.3 MB（debug）降到 6.6 MB（release）**。

## 未发布（Android 1.9.53，2026-12-04）

- 传输页整体提升质感：顶部改成主色渐变「总览卡」（上传 / 下载 / 离线三项大数字），备份与恢复入口卡、Web 暂停提示条改为高一层表面色，任务行改为渐变卡 + 32dp 图标砖 + 4dp 细进度条，上传/下载/离线行分别使用对应图标与着色。

## 未发布（Android 1.9.52，2026-12-04）

- 媒体页「继续观看」卡限定为**仅 视频 + 全部** 两个筛选下出现（此前误在照片/音乐也显示），文件夹模式不再出现。
- 图片查看器底部胶片条改用 Compose `LazyRow` 重写：缩略图改用与文件页一致、真机已确认可用的 Coil 本地图片加载，修复缩略图始终空白。
- 存储分析对齐设计稿：新增「近 30 天增长」柱状趋势卡、「按类型」占比卡（视频/照片/文档/音乐+其他，含进度条）、「可清理」卡（重复文件/大文件 Top/回收站）。
- 连接服务器页整体重做：渐变服务器卡、mDNS 发现列表（名称/地址/版本）、手动地址输入与连接校验（失败自动回滚地址）、最近连接历史。
- 我的：移除「账号与安全 → 已登录设备」入口（安全中心已有）；修复「生物识别登录」点击无效（之前只切了二级页而未显示设置覆盖层）。

## 未发布（Android 1.9.51，2026-12-04）

- 修复媒体页切换「全部 / 文件夹」闪退：网格 SpanSizeLookup 在列表态单列时不再返回多 span（bug.txt 里的 `requires 3 spans but GridLayoutManager has only 1 spans`）。
- 媒体页切换类型 / 模式 / 存储库后回到顶部，「继续观看」卡在任何媒体筛选下都能看到。
- 图片查看器改为上下结构：上方图片区、下方缩略图条 + 信息动作卡，图片不再铺满整屏；缩略图条左右留白、选中描边。
- 卡片内边距统一：所有 `SubCard` 卡片内容左右各留 14dp，图标 / 文字 / 进度条不再贴边；卡片内的行改为「行主体」嵌入，避免卡中卡。
- 「连接服务器」「关于 LinNasPro」两个二级页补上 AndroidManifest 声明（此前点击直接闪退）。

## Android 1.9.50（2026-12-03）

- 「维护与索引」页改为 Compose 卡片流（索引状态/清理/设置/重建索引），与其余二级页视觉统一；至此所有常驻页面均为 Compose 实现。

## Android 1.9.49（2026-12-03）

- 文件页存储库卡增加彩色图标底：多库时按顺序取蓝/绿/琥珀/紫/青五色，图标底部与容量条同色，超过 90% 仍转红色警示。

## Android 1.9.48（2026-12-03）

- 图片查看器布局按设计重排：顶部大面积图片区，其下一行可滑动缩略图，再往下是信息卡与「设为收藏 / 分享链接」按钮。
- 媒体页网格/列表切换持续可用：进入文件夹后同样保留切换；文件夹模式的目录行在列表态走紧凑行样式，网格态与文件同为 1:1 方形。
- 我的页移除「系统」分组与「用户管理」入口（安全中心内已有用户管理）。
- 新增「连接服务器」独立页面：当前服务器、手动输入地址、局域网扫描与连接。
- 「检查更新」页重做：版本号 + 更新通道 + 「检查更新 / 分享安装包」双按钮 + 更新日志区域。
- 新增「关于 LinNasPro」独立页面（版本、技术栈、隐私说明、项目链接），替换原先的单弹窗。
- 存储库管理：库卡加彩色图标，健康巡检接入真实磁盘健康数据。

## Android 1.9.47（2026-12-03）

- 媒体网格封面改为真正的 1:1 正方形（`SquareImageView`），不再依赖布局回写高度导致的「长条」首帧。
- 图片查看器修复：大图解码完成后按视口重新适配缩放（此前 4000px 原图按 1:1 绘制，看起来像铺满背景）；胶片条缩略图统一走 `imageData()` 处理裸本地路径并补底色。
- 我的页账号卡显示当前登录账号（`ServerConfig.sessionUser`）与真实角色（此前读 `Prefs` 不存在的键，回退成服务器名 + 「成员」）。
- 文件页「我的收藏」与「合集」合并为一个入口（Sheet 二选一）；账号与安全组移除「活跃会话」；新增「连接服务器」入口（跳设置-连接）。
- 存储库管理/存储分析卡片细节继续对齐设计稿。

## Android 1.9.46（2026-12-03）

- 图片查看器按 v6 设计重做：顶部标题/星标、底部计数 + 分享/下载/详情、胶片条、EXIF 信息卡（拍摄时间/尺寸/大小/位置/相机/所在库）、设为收藏与分享链接按钮。
- 分享管理页改为 Compose 卡片列表：概览三项 + 分享卡片（读写状态、过期提示），长按复制/取消。
- 存储库管理页按设计重绘：概览（库数/总容量/已用）、库卡（读写 chip + 容量进度条）、库设置卡（物理路径/虚拟前缀/只读开关）、健康与巡检（重新索引/编辑）。
- 存储分析页新增空间使用环形图 + 图例（媒体/其它/可用）。
- 修复：媒体页网格/列表切换崩溃（spanSizeLookup 与 spanCount 不匹配）；媒体分组标题占满宽度。

## 1.9.45（2026-12-03）

- **文件网格改方形卡片**:网格状态下文件卡固定 1:1(此前是竖向长条),名称一行省略。
- **修复媒体页切换网格/列表崩溃**:spans 越界(`Item at position 0 requires 3 spans but GridLayoutManager has only 1 spans`);库切换 chips 不再消失。
- **我的页**:删除与「备份与恢复」重复的「照片备份设备」入口;存储卡跳转改右侧「存储库管理」直达存储库管理页;系统设置组移除「告警与通知」「审计日志」(安全中心入口仍在)。
- **缓存与下载位置合并页**:新增独立页,展示离线缓存文件列表(进度/状态/删除/清空)+ 下载保存位置选择,不再跳转传输页。
- **主题色块**:设置页主题色块改用各主题主色(此前是近黑色底,几乎看不出差异)。

## 1.9.44（2026-12-03）

- **剩余两个二级页改 Compose**：存储分析页（占用概览/磁盘健康/大文件/重复扫描/巡检/整理规则与作业）整页重写为 v6 卡片流，支持触发重复扫描与轮询；检查更新页改为状态机 + 真实下载进度条（不再用实时文本拼进度），分享 APK、网页更新兜底、直链复制全部保留。

## 1.9.43（2026-12-03）

- **图片查看器按 v6 设计重做**：顶部改为渐变 scrim（返回 + 文件名 16sp + 计数「1 / N」12sp），操作从顶栏移到底部；底部新增**胶片条**（56dp 缩略、选中主色 2dp 描边、点击切页、随翻页平滑滚动）+ 信息/保存/分享 图标+文字动作行 + 手势提示。

# 变更日志（CHANGELOG）

本文件记录**面向用户**的版本变更。服务端、Android 客户端与 Web 管理端**独立版本号、分别演进**；详细技术记录见 [PLAN.md](PLAN.md) 里程碑与各组件 README。破坏性 / 兼容性说明写在对应版本条目内。

> **合并说明（2026-12-05）**：本分支与 `main` 合并。`main` 侧的 Android 1.9.x（Compose 化、i18n 第四期、SSE 任务帧等 104 个提交）已合入代码，`main` 侧 Android 1.9.x 的逐条用户可见变更见 `main` 上原有 CHANGELOG 条目，本次合并只在顶部记录整合本身。
> LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**：保留原版局域网本地云盘核心，持续完善服务端、重写 Vue 3 Web 管理端、对 Android 做渐进式现代化。

格式参考 Keep a Changelog；日期为本地时间（Asia/Shanghai）。

## Web 2.3.7 / 服务端 1.18.23（2026-12-05）

**全站高级感改造 + 与 `main` 合流**

## Web 2.3.7 / 服务端 1.18.23（2026-12-05）

**全站高级感改造：命令面板、三级纵深、字阶与网格纹理**

- **Ctrl+K 命令面板**：顶栏搜索框不再是"跳到搜索页"的假输入，改为一个入口搜**文件 + 设置项 + 动作**的完整面板——输入即防抖搜索文件，设置项直达对应分组，动作含常用跳转、刷新索引、锁屏、切换主题；方向键选择、Enter 执行、Esc 关闭。
- **设计系统升级（L0）**：新增 34px 展示字号与 24px 页面标题、四级字重 token、三级纵深 token（`--sh-1/2/3`，深色用内高光、浅色用外阴影）、28/40px 间距；侧栏 logo、存储条、头像焦点环等硬编码紫蓝改为主题派生，10 套主题不再串色；补齐 `--page-max-fluid`（此前缺失导致宽屏回落到 1280）。
- **组件手感（L2）**：按钮 hover 抬升 + 阴影、primary 加内高光，按压回落；卡片 hover 可抬升；空态插画主题化并加大标题；骨架屏微光与 toast 进度条均尊重系统"减少动效"。
- **页面视觉（L3）**：总览 hero 改为纯 CSS 细网格纹理 + 34px 展示字号 + 二级纵深；存储页"数据驾驶舱"深色面板加网格纹理并跟随主题主色；媒体库/文件库缩略图统一 4:3、网格间距加大、hover 抬升。
- **动效（L4）**：页面切换淡入上移、KPI 数字滚动、收藏星标弹跳、toast 滑入，全部在减少动效下关闭。
- **测试**：新增 `LnCountUp`、`CommandPalette`；Vitest 42 文件 300 例、Playwright 115 例全绿。



**与 `main` 合并：Android 1.9.x 与 Web 2.x 汇入同一基线**

- **分支合并**：`feat/web-ia-v2` 合入 `main`（104 个提交）。Android 侧带回 Compose 化界面、i18n 第四期与 SSE 任务流（任务中心实时进度、上传细粒度进度、分享接收可选保存位置），版本为 **Android 1.9.70 / versionCode 172**；Web 管理端保持本分支的 **2.3.7**（`main` 上的 Web 仍是 2.0.0）。
- **冲突处理**：仅文档与版本表以及 3 个 Android 文件需要人工合并——Android 取 `main` 版（Compose + SSE），服务端与 Web 全部取本分支版；`web/` 与 `server/*.go` 逻辑零冲突。
- **合并后全量验证**：`go vet` + `go test ./...` 全绿；`vue-tsc` 干净；Vitest 42 文件 300 例；Playwright 115 例；合并后 exe 冒烟——`/api/health` 正常，`/api/counts`、`/api/tasks/stream`、`/api/favfolders`、`/api/vault/series`、`/api/shares/update` 同时存在且需鉴权。
- **遗留**：`main` 的 Android Compose 重构后，本分支早期两项优化（Room 查询移出主线程、播放进度异步落盘）需在新结构上重放；`main` 侧 Android 1.9.x 的逐条用户可见变更仍以 `main` 原有条目为准。

## Web 2.3.5 / 服务端 1.18.21（2026-12-04）

**宽屏不再两侧空一片、媒体库播放按类型打开、合集与收藏夹可原地整理**

- **宽屏内容宽度改为流式**：主内容 `max-width` 从固定 1280px 改为 `clamp(1120px, 84vw, 2160px)`（宽松档 `clamp(1280px, 88vw, 2280px)`）。上一轮把上限钉成 1280 后，1920/2560 屏两侧会空出很大一条；现在窄屏仍是 1280，宽屏按视口比例放宽（1920 下约 1613px，左右留白对称）。
- **媒体库「播放」按当前类型打开对应界面**：视频 → 播放器、图片 → 图片查看器、音乐 → 当前页展开的音乐播放界面；**不再与类型互斥**——点了播放后左侧「视频 / 图片 / 音乐」仍保持选中，播放按钮只在音乐播放界面展开时高亮；切到别的类型（或用 `?type=` 深链）会自动退出播放界面。
- **我的合集可原地整理**：合集内嵌页去掉第二套「列表 / 网格」切换（统一用页面顶部那套），右上角「新建合集」改为主色按钮；合集页新增「添加内容」——弹窗左侧选存储库、右侧浏览目录，勾选文件或文件夹直接加入，已在合集里的条目置灰不可重复添加。
- **我的收藏的收藏夹变成「文件夹」**：顶部收藏夹改为方块卡片（文件夹图标 + 名称 + 项数），把收藏的文件**直接拖到文件夹上**即可归档（悬停高亮，松手提示「已加入收藏夹「x」1 项」）；空态提示可拖拽。
- **系统设置左栏选中态**：由淡色底 + 左侧细条改为**主色实心胶囊 + 白色文字/图标 + 轻投影**，层级更清楚。
- **保险箱解锁卡垂直居中**：解锁/创建保险箱卡片在高窗口下不再偏上。
- **三态收口（第二批）**：存储库空列表、设备上报、保险箱系列、任务中心、音乐歌单、隐藏规则、对话搜索无结果全部改用统一的 `LnEmptyState`（图标 + 标题 + 说明），不再是一行 13px 灰字。
- **`BrowseView` 继续拆分**：聚合排序与空态文案抽到 `features/browse/aggRows.ts`（附 6 例单测），最近访问抽到 `features/browse/useRecentDirs.ts`。
- **测试**：新增 `web/src/features/browse/aggRows.test.ts` 6 例；`combo.spec.ts` 新增「按类型播放 / 合集内添加内容 / 收藏夹拖拽」3 例，`layout.spec.ts` 宽度断言改为流式居中；Vitest 42 文件 300 例、Playwright 115 例、Go 全绿。

## 未发布（Web 2.3.4 / 服务端 1.18.20，2026-12-04）

**按《Web 设计评估》修掉尺度、三态与移动端问题**

- **宽屏内容不再无限拉伸**：主内容区宽度上限 1280px 并居中（此前 1920 屏会拉到 1620px，右侧留出大片空白、读长行很累）。
- **页头标题统一**：全站主标题统一为 24px / 700 / -0.01em；系统设置、对话空间、音乐、合集、初始化向导、占位页此前分别是 20px、760 字重或 `--fs-xl`，现在与其他页一致；≤720px 统一降到 20px（此前只有「我的文件」会降）。
- **「我的文件」去掉重复信息**：删除页头下方的存储库容量条（同一份容量此前在页头、容量条、右栏出现三次，且右栏「文件夹 1 / 文件 0 / 合计 0 B」与页头「25 项」互相矛盾）；头部内两行高度 85 → 76px；右栏未选中时只说「未选择文件」+ 位置，不再展示 0 值统计。
- **空态与加载态统一**：收藏 / 合集 / 分享 / 回收站范围在加载时显示骨架屏、空时显示带标题与提示的统一空状态（之前是一行 13px 灰字）；概览的三处裸文字空态、存储概览与整理页、上传收集箱的空态一并统一。
- **概览不再把接口路径当活动标题**：活动行的「目标」过滤掉 `/api/...` 这类内部路径。
- **媒体库两条轴看得清**：类型与视图两组分别标注「类型」「视图」，窄屏下可横向滑动而不是挤成两行。
- **移动端可用性**：对话空间不再被右下角任务悬浮球压住发送按钮（该页隐藏悬浮球，输入条恢复右侧留白）；系统设置在窄屏只折叠首张之后的分节，首张保持展开（之前进去只有一排标题、看不到任何设置项）；「我的文件」窄屏新增「详情」按钮打开抽屉（此前 ≤900 详情栏直接消失，没有办法查看选中文件）。
- **登录页按钮**：文案由「登 录」（靠空格排版）改为「登录」+ 字距样式，读屏与自动化都能正确识别。
- **无障碍**：抽屉与侧栏分组导航补上可访问名称；输入框获得焦点时显示主色光环（此前只有边框变色）；全站焦点环样式去重。

**测试**：Vitest 294 例 / 41 文件、Playwright 111 例（新增 `web/e2e/layout.spec.ts` 5 例与设置页移动端 1 例）、`go vet` + `go test ./...` 全绿。

## 未发布（Web 2.3.3 / 服务端 1.18.19，2026-12-04）

**媒体库隐藏的文件照常参与查重，收藏 / 合集里就地播放，「播放」成为独立选项**

- **重复文件扫描不再漏掉「仅媒体库隐藏」的文件**：以前重复扫描会把媒体库隐藏目录一起排除，导致同一份文件明明在磁盘上有多份却查不出来。现在「仅媒体库隐藏」只影响媒体库展示（以及概览 / 存储统计等展示口径），**重复文件扫描这类落在磁盘层面的查重照常把它算进去**；「完全隐藏」的路径依旧完全不参与任何扫描。真机验证：媒体库隐藏目录里的 3 份同内容文件被扫成 1 组 3 个，浪费空间 4 MB。
- **收藏与合集里就地观看**：在我的收藏 / 我的合集里双击视频、音乐、图片，直接在**当前页**弹播放器或图片查看器，不再跳回文件所在存储库；文件夹仍然定位到所在库，其它类型（压缩包等）走下载。
- **媒体库的「播放」是一个互斥选项**：视图段尾部的「播放」移到类型段末尾（单独一条分隔线），选中后左侧的类型（视频 / 图片 / 音乐）与视图（时间轴 / 网格 / 文件夹 / 相册）**都不再是选中态**，视图按钮同时变灰；点任一类型或视图即退出播放界面、恢复正常浏览。
- **新增《Web 设计评估》**：`docs/WEB_DESIGN_EVALUATION.md`——20 个页面逐页评分 + 实测尺寸（1440 / 430 / 1920 无横向溢出、页头标题 5 种字号、`--page-max` 零引用）、三态分裂（空态 / 加载态 / 错误态写法不统一）、移动端硬伤（FAB 压住发送按钮、设置分节默认折叠、详情栏在 ≤900 消失），附 30 条带文件行号的改进清单与 3 批落地顺序。

**测试**：Vitest 294 例 / 41 文件、Playwright 105 例、`go vet` + `go test ./...` 全绿。

## 未发布（Web 2.3.2 / 服务端 1.18.18，2026-12-04）

**系统设置：存储库的排除 / 媒体隐藏可视化编辑**

- **每个存储库一张规则卡**：系统设置 → 存储与索引 新增「存储库与隐藏规则」分节，按库列出名称、路径、只读 / 已停用徽标与「N 条排除 · M 条媒体隐藏」。两类规则分开编辑，语义写在卡上：**完全隐藏**的路径既不显示也不索引（文件浏览、搜索、媒体库、统计里都不会出现）；**仅媒体库隐藏**的路径仍然索引、仍可在文件浏览与搜索里访问，只是不出现在媒体库（视频 / 图片 / 音乐）。
- **标签式增删**：输入相对路径（如 `U盘备份`、`临时/下载`、`照片/私密`）回车或点「添加」即成为标签，标签上的 × 移除；也可以点「从目录选择」在目录树里挑（自动换算成相对库根；跨库或库根会提示）。校验会拦下盘符 / UNC 绝对路径、含 `..` 的越界路径、超长与重复项，并给出中文提示。
- **按库保存**：改完点卡片右下「保存规则」（旁边显示「有未保存的改动 / 与服务端一致」，可「放弃修改」），保存时整体回传该库的名称、路径、只读与启用状态，避免只读标记被服务端重置；保存后提示「… 的规则已保存」，索引随排除规则自动重建。非管理员只读查看，卡底提示「只读账号可以查看规则，但不能修改」。
- **服务端**：`POST /api/libs/update` 新增 `mediaHide` 字段（`null` 表示不改），复用 `setMediaHide` 做归一化、去重与「祖先目录覆盖后代」；排除规则的清洗同时收紧，绝对路径与含 `..` 的条目会被丢弃。（`server/fsops.go`）
- **测试**：新增 `server/lib_rules_test.go`（排除规则归一化与越界丢弃、媒体隐藏的祖先覆盖与落盘读回、传空数组清空规则）、`web/src/components/settings/libRules.test.ts`（12 例：校验 / 添加 / 去重 / 祖先覆盖 / 比较）、`web/e2e/settings.spec.ts` 新 describe 3 例（卡片与标签展示、增删保存且 `readOnly` 原样回传、非法路径提示）；Web Vitest 41 文件 / 294 例、Playwright 全量、`vue-tsc` / ESLint 干净，Go `go vet` + 全量 `go test ./...` 通过。

## 未发布（Web 2.3.1 / 服务端 1.18.17，2026-12-04）

**音乐改为页内播放 / 收藏夹与合集原地打开 / 顶栏与设置页重做 / 无黑窗启动 / 保险箱免重登**

- **音乐播放在当前页展开**：媒体库类型段的「播放」不再跳转新页面，点开就在文件区换成播放界面（左黑胶唱片卡、右播放列表，带「返回媒体库」），切换分组会带上下一个类型；侧栏不再单列「音乐」入口，音乐入口收进媒体库。（`web/src/features/media/MediaView.vue`、`web/src/features/music/MusicView.vue`、`web/src/components/layout/SideNav.vue`）
- **收藏夹与合集改成原地打开**：「我的收藏」右上角新增「新建收藏夹」，点收藏夹 / 合集卡都在当前页展开内容列表（不再跳 `/#/combo`），返回即回到列表；分享 / 回收站 / 收藏 / 合集的视图切换因此都在同一页内完成。（`web/src/features/combo/ComboView.vue` 增加 `embedded` 模式，`BrowseView` 内联挂载）
- **文件分享列表模式修复**：分享卡在列表模式下是卡片结构，切列表后拥挤错位；现在改为「图标 + 名称 + 公开徽标 + 链接 + 有效期/下载/访问 + 复制·改码·统计·撤销」一行，窄屏自动隐藏次要字段。
- **右上角区域重排**：主题芯片 / 帮助 / 通知 / 设置 / 头像分成三组，用 18px 细竖线分隔，图标统一 34×34 命中区与 10px 圆角；顺带补回此前缺失的图标命中区与用户浮层定位样式（浮层曾散落在文档流里）。（`web/src/components/layout/TopBar.vue`、`NotificationBell.vue`）
- **系统设置页视觉重做**：分节卡统一 20px 内边距 / 16px 圆角 / 15px 标题，字段行改为「标签 → 说明 → 控件」三行节奏并加细分隔线，输入框统一 34px 高 + 主色焦点环；开关改为自绘胶囊开关；左侧导航加分组大写字距标题、当前项 3px 主色条与主色文字、搜索框修正为不存在的 `--l-bg` 变量；保存条改为毛玻璃 + 左侧主色条 + 呼吸圆点，移动端给右下任务悬浮球让位；危险操作分节卡加「危险」徽标。（`web/src/components/settings/*`、`web/src/features/settings/*`）
- **双击启动不再弹 CMD 黑窗**：release 版以 `-H windowsgui`（GUI 子系统）构建，托盘 / 双击启动没有控制台窗口；同时所有启动路径都把日志写进数据目录的 `linnas.log`（10MB 轮转、保留 3 份），调试可用 `-console`（或 `LINNAS_CONSOLE=1`）把日志回接到启动它的终端。（`server/main.go`、`server/tray_windows.go`、`AGENTS.md`、`RELEASING.md`）
- **服务重启后保险箱不用重新解锁**：保险箱解锁会话（token 散列 → 到期时间 + 文件密钥）持久化到 `DataDir/vault-sessions.json`，24 小时内重启仍是解锁状态并按访问滑动续期；文件密钥用 Windows DPAPI（绑定当前用户与本机）包裹，非 Windows 或 DPAPI 不可用时退化为同目录随机密钥的 AES-256-GCM（只防误拷，不防本机读盘，日志会提示）；「锁定保险箱」或改密码会删除该文件并清零内存密钥。（`server/vault_session_persist*.go`、`server/vault.go`、`server/vault_keystore.go`）
- **测试**：新增 `server/vault_session_persist_test.go`（9 例：写盘不含明文密钥、重启恢复、滑动续期、过期不恢复、锁定即失效、密文被篡改不恢复、无目录纯内存、`NewServer` 装配、DPAPI 往返）；`web/e2e/combo.spec.ts` 改为页内断言并新增「收藏夹原地展开」「合集原地展开」「分享列表模式」3 例；Web Vitest 40 文件 / 282 例、Playwright 全量、`vue-tsc` / ESLint 干净，Go `go vet` + 全量 `go test ./...` 通过。

## 未发布（Web 2.3.0 / 服务端 1.18.16，2026-12-04）

**音乐独立播放页 / 合集与收藏夹可直接打开 / 分享与回收站视图切换**

- **音乐改为独立播放页**：媒体库类型段的「文件夹」后面新增「播放」入口，选中即进入 `/#/music`，不再是在页面底部临时浮出播放条。左侧黑胶唱片卡（封面主色 label、均衡器、可拖进度、循环 / 上一首 / 播放暂停 / 下一首、音量与睡眠定时），右侧播放列表（筛选、存储库下拉、全部 / 收藏 / 歌单、行内加入歌单与收藏），当前播放行显示跳动柱；从媒体库进入时会把所在分组与当前曲目带过去自动播放。（`web/src/features/music/MusicView.vue`、`web/src/features/media/MediaView.vue`、`web/src/router.ts`）
- **文件分享 / 回收站支持列表与网格切换**：分享范围不再被硬编码排除在网格外，回收站的表格只在列表模式渲染，切到网格变为卡片网格（行内「⋯」可恢复 / 彻底删除）。
- **合集可直接打开**：卡片单击进入 `/#/combo?kind=collection&id=…` 的合集页——标题与计数、失效条目标记（删除后被标灰并提示项数）、筛选、列表 / 网格切换、重命名、删除、全选与「从合集移除」；条目单击按类型分流（目录回到所在库、图片查看器、视频播放、音乐播放页、其它下载）。（`web/src/features/combo/ComboView.vue`）
- **新增「收藏夹」（收藏分组）**：选中文件后在多选栏点「加入收藏夹」，可新建分组并加入；「我的收藏」范围顶部出现收藏夹分组条（新建 / 打开），打开后与合集页同一套交互。后端新增 `GET/POST /api/favfolders*` 六个接口（`server/favfolders.go`），与合集一致的落盘与上限；合集与收藏夹的条目统一由 `GET /api/collections/entries`、`GET /api/favfolders/entries` 返回 `pathEntryMeta`（大小 / 时间 / 类型 / 所在库 / 是否失效，`server/entrymeta.go`）。
- **测试**：新增 `server/favfolders_test.go`（创建 / 改名 / 删除、账号隔离、条目去重、落盘读回、上限）、`web/e2e/combo.spec.ts`（合集页计数与失效标记、收藏夹页直接看到收藏文件、收藏夹分组条与新建、媒体库进入音乐页并播放）；Web Vitest 40 文件 / 282 例、Playwright 全量通过，`vue-tsc` / ESLint 干净；Go `go vet` + 全量 `go test ./...` 通过。

## 未发布（Web 2.2.2 / 服务端 1.18.14，2026-12-04）

**系统设置重做：一项一页**

- **导航与正文一一对应**：原来 13 个左侧分组只映射到 8 个页签——点「回收站」「存储库与索引」「缩略图与转码」「账号与安全」「通知」都会落到同一条超长的「常规」页，高亮项和看到的正文对不上。现在每个分组就是一个独立视图，点哪一项只显示那一页（`web/src/features/settings/settingsNav.ts`、`web/src/components/settings/SettingsPanel.vue`）。
- **维护动作归位**：「立即清理」跟到回收站、「刷新索引 / 快速巡检 / 深度巡检 / 重复文件扫描」跟到索引、「清理设备记录」跟到设备页，不再集中在一个需要额外记忆的「维护」页。
- **左侧导航加图标与激活色条**，13 项统一 38px 行高（窄屏 44px 触摸目标），搜索仍按口语关键词命中；页头显示「系统设置 / 分组」面包屑 + 当前页标题与说明，切换后自动回到页顶。
- **保存入口收敛为一个**：面板内原先散落 4 个「保存」按钮（常规 / 对话空间 / 异地备份 / 底部条），现在只保留底部 sticky 保存条，只在有改动时出现。
- **可读性**：通知阈值加三段式示意条（危急 / 告警 / 正常）与图例，并在危急阈值不小于告警阈值时给出提示；系统信息新增「复制诊断信息」；主题按深色 / 浅色分两排；单个数字字段不再被拉满整行。
- **顺带修掉两个会白屏的健壮性缺陷**：`GET /api/overview` 缺字段时 `OverviewView` 的 computed 会抛错、`GET /api/wol` 返回结构异常时 `hosts` 变 `undefined`——一次渲染异常会把整棵更新队列带崩（表现为别的页面突然空白），现在都在入口做了结构归一（`normalizeOverview`、`hosts ?? []`）。
- **测试**：`settingsNav` 单测覆盖 13 项 / 4 分组 / 搜索 / 图标字段；Playwright 设置页 5 例随新的分节标题更新定位器，全量 92 例通过；Web Vitest 40 文件 / 282 例、`vue-tsc`、ESLint 干净。

**界面细节与交互打磨（含文件分享的新建与分享码编辑）**

- **顶栏主题下拉重做**：原生 `<select>` 换成面板式菜单——10 套主题以两列网格展示迷你配色预览，选中项打勾，底部另有「跟随系统」；键盘 Esc / 点击外部关闭，`aria-checked` 同步。（`web/src/components/layout/TopBar.vue`）
- **总览布局**：「快捷入口」与「最近活动」两张卡互换位置（左栏 存储摘要 → 最近活动，右栏 继续观看 → 媒体统计 → 快捷入口）；最近活动每行加类型图标底板、目标路径等宽胶囊与相对时间，hover 有整行反馈。
- **文件分享**：进入分享范围时页头标题变为「文件分享」，右上角出现「新建分享」（选目录后直接生成链接，库根以库名命名）；分享链接的分享码可编辑——新增 `POST /api/shares/update`（`{id, code}`，4–32 位字母/数字/`-`/`_`，重复占用返回 400），`Share` 增加 `code` 字段，`/s/<码>` 与老的 `/s/<id>` 同时有效，列表返回实际链接。（`server/security.go`、`server/share_code_test.go`、`web/src/api/modules/shares.ts`）
- **「继续加载」不再误显示**：分页条只在「库内 + 未筛选 + 确实还有更多」时出现，聚合范围（收藏 / 合集 / 分享 / 回收站）与按类型视图不再残留上一目录的分页提示。
- **收藏计数实时更新**：加入 / 取消收藏后刷新左栏「我的收藏」数量（走 `GET /api/counts` 去抖刷新）。
- **交互与视觉打磨 8 项**：列表/网格勾选框改为 hover 或已选中才浮现；存储库卡、海报卡、快捷入口等 hover 不再上下位移，只变描边与阴影；全站键盘焦点环统一为主色 2px；存储页小标题加主色短杠并与正文拉开层级；宽表格行 hover 增加左侧 2px 主色条 + 轻底色；文件网格的非目录卡带主色光晕；隐私保险箱页面加点阵底纹，单卡不再孤悬；`transition` 只过渡颜色 / 边框 / 阴影，避免整块重绘掉帧。
- **测试**：新增 `web/e2e/theme.spec.ts`（主题菜单展开 / 选择 / 关闭）与聚合页分享相关 4 例；Web Vitest 39 文件 / 269 例、Playwright 全量通过，`vue-tsc` / ESLint 干净；Go `go vet` + 全量 `go test ./...` 通过。
- **界面细节与手感打磨**：修复 10 个文件共 18 行漏写 `var()` 的无效 CSS fallback；总览 hero 深蓝渐变改为随 10 套主题变化的 `color-mix`、内嵌白字改语义色；迷你播放器与刷新按钮补到 44px；快捷入口 hover 加上浮阴影、最近活动行加左侧主色 accent 条；零碎字号（10/10.5px）归一到 `--fs-xs`。

## 未发布（服务端性能优化，2026-12-04）

**仪表盘 / 相册备份去重 / 空间分析：热路径查询下推 SQL**

- 三处热路径把查询下推到 SQL，减少大库下的无效 I/O 与 CPU，行为与口径不变、仅更快：**左栏计数**的回收站数量改用只读目录项的轻量统计，不再为每个回收站条目额外读一个 `.meta` JSON（`server/counts.go`）；**相册备份去重**判存由「逐项一次 DB 往返」改为一条 `VALUES` 批量查询，导入大批照片时往返次数从 N 降到 1（`server/index.go` 的 `FindBackupMatches`）；**存储空间分析（按目录）** 的聚合下推到 SQL `GROUP BY`，不再把整张索引表的「路径 + 大小」拉到 Go 逐行做字符串前缀解析（`server/breakdown.go`）。
- **测试**：新增 `TestFindBackupMatchesBatchedDuplicates`（批量判存下的同名同大小 / 大小写不敏感 / 非法项）、`TestStorageBreakdownChildLevelMultiByte`（中文下钻层级分组不塌缩）；Go `go vet` + 全量 `go test ./...` 通过。

## 未发布（Web 2.2.1 / 服务端 1.18.13，2026-12-03）

**总览：继续观看接回真实进度，快捷入口与最近活动换位**

- 「继续观看」此前恒为空：过滤条件误用了播放记录里并不存在的 `found` 字段。现在改为「已播进度 > 0」并按最近播放倒序取 3 条，行内显示**剩余时间**（「还剩 8 分钟」）与**已看百分比**（「已看 20%」），点一下直接跳到对应目录并续播；没有播放记录时给出说明文案。
- 总览第二屏左右**换位**：左栏「存储摘要 → 快捷入口」，右栏「继续观看 → 媒体与内容统计 → 最近活动」，首屏视线不再先落在统计上。

**任务中心：按参考图重排行结构**

- 每个任务改为三段：第一行「类型图标 + 名称 + 状态徽标」，中间**通栏进度条**，底部一行信息（进度百分比 · 已传/总量 · 实时速度 · 剩余时间）与右侧操作按钮。
- 操作按钮改为常显的文字按钮（暂停 / 继续 / 重试 / 取消 / 移除），不再依赖鼠标悬停；完成任务的进度条变绿、失败变红，一眼能分。
- 本地任务（新建文件夹、移动、删除等）同样按新行结构展示。

**打包说明**

- 上一轮发布时 52780 端口实例仍在运行旧内嵌产物（缺少全局搜索改版、任务中心速度、审计目标列、设置页等），本轮按 `build:embed` → `go build` → `release.ps1 -ServerOnly` 重新出包并重启，上述改动全部生效。刷新页面（Ctrl+Shift+R）即可看到。

## 未发布（Web 2.2.0 / 服务端 1.18.12，2026-12-03）

**「隐藏」等于完全隐藏（服务端）**

- 被标记为隐藏（媒体库隐藏）的文件与目录，仍可在「我的文件」里照常浏览、打开，但除此之外不再留下任何痕迹：**全局搜索**（文件名与正文）不返回、**媒体库与媒体统计**不计入、总览「继续观看」与**最近播放**不出现、**任务中心**里指向它的上传任务不显示、**操作日志**不记录它的目标、**存储空间分析**（摘要 / 大文件 / 类型占比 / 各库占比 / 重复文件 / 巡检 / 自动整理候选）不计入、总览「近期活动」也不提。
- 口径与媒体库一致：按虚拟路径前缀判定（`/libID/相对路径`，大小写不敏感、含子路径），所有判定集中在一个文件里，避免各接口各自实现。
- 合集是用户主动挑选的内容，仍按既有约定绕过隐藏（`collections_test.go` 有断言），不受本次收紧影响。
- **测试**：新增 `server/hidden_test.go` 6 例（搜索、最近播放、任务中心、操作日志、存储摘要与大文件列表）；Go 全量 `go vet` + `go test ./...` 通过。

**系统设置（方案 A：左侧分组导航 + 分节卡片 + 移动端折叠）**

- 「系统设置」页由横向页签改为**左侧分组导航 + 右侧分节卡片**：通用 / 存储 / 访问 / 系统四组共 12 个小节（基础信息、外观与可访问性、存储库与索引、回收站与清理、缩略图与转码、账号与安全、设备与分享、网络与唤醒、通知、备份与维护、系统信息、用户与权限），点一下即切页并滚到对应小节；非管理员看不到「用户与权限」。
- 顶部可**搜索设置项**：输入「转码」「回收站」「唤醒」这类口语词即可定位（搜「转码」只剩「缩略图与转码」一项），支持 `/settings?section=transcode` 深链直达，无命中时给出提示。
- 有未保存修改时页面底部出现 **sticky 保存条**；窄屏（≤900px）分组收进折叠按钮，不再占满首屏。
- 每个小节是一张可折叠卡片，标题下一句灰字说明副作用（例如「改名后各端刷新即可看到」「调大更省 CPU、调小发现漏索引更快」）；小节数从 12 项扩到 **13 项**，新增「对话空间」（配额 / 保留期 / 清空对话）。
- **危险操作单独描边卡**：清空当前账号对话、清除异地备份口令都放在红框卡片里，按钮为危险色并二次确认（`askConfirm`）。
- 移动端（≤900px）为**手风琴**：导航收成一行「当前分组」按钮，各小节默认收起、点标题展开；「启用定时自动备份」等开关统一 `role="switch"` + `aria-checked`。
- 删除死代码 `SettingsModal.vue` 与面板内的旧页签渲染（页面版只剩面板内容，页签切换由左侧导航驱动）。
- **测试**：`settingsNav` 单测 6 例（13 项可见性与搜索）、`e2e/settings.spec.ts` 5 例（分组切换、搜索定位、保存条提交、分节折叠 + 危险卡描边、窄屏手风琴 + 开关语义）；Web 全量 vitest 269 例、Playwright 86 例通过。

## Web 2.2.0 / 服务端 1.18.11（2026-12-03，已发布）

按《全站审查》方案的 A / B / C 三批执行（细化清单见 `docs/WEB_REVIEW_2026-12-03.md`）：

**A 批（纯前端体验）**

- **工具条不再挤压**：页头拆成两行——第一行放范围/面包屑与「最近」，第二行放类型筛选、排序、升降序、视图切换与全选；窄屏（≤900px）时类型筛选收进「筛选」浮层，避免排序被截成「名…」、按钮文字折行。
- **详情面板空态可读**：未选中时显示范围名、文件夹/文件/合计与当前位置，取代原先「一个大号数字 + 当前目录条目」；文件夹详情不再展示 16:9 空预览框。
- **列表底部统计口径统一**：改为「文件夹 X · 文件 Y · 大小」（无文件夹时只显示文件数与大小），不再把文件夹按 0 字节计入。
- **多选操作栏让开统计行**：操作栏按统计行实际高度动态上移，任何视口下都不再盖住底部统计。
- **类型筛选空态**：筛选后为空时说明「已按「X」筛选，隐藏了 N 项」并给「查看全部」，不再是一片空白（此前筛选状态会跨目录记忆，容易误以为文件丢了）。
- **图片加载策略**：全部图片补 `decoding="async"`，缩略图与封面延迟加载，首屏主图优先加载。
- **存储空间页润色**：进程 CPU / 进程内存（并标明非系统级）、采样不足时显示骨架与「采样中，约 10 秒后出图」（原先白框像坏了）、汇总卡去重为存储库/最近扫描/分享链接/已登记设备、左侧存储条的容量单位统一为 GB/TB 自适应。

**B 批（前后端小改）**

- **左栏计数一次取回**：新增 `GET /api/counts`（一条聚合 SQL 算出视频/图片/音频/文档/压缩包/其他与收藏、合集、分享、回收站数量），左栏不再每次开页打 5 次 by-kind 加 4 个列表请求；改完文件后 300ms 去抖刷新并丢弃过期响应。实测开页计数请求由 9 个降为 1 个。
- **轮询让位给 SSE**：对话空间页 SSE 在线时不再同时轮询未读数，通知轮询由 30s 放宽到 60s，页面隐藏时暂停健康检查；实测空闲 60 秒的 API 请求数约减半。
- **总览标题读实例名**：总览 hero 显示所在实例的名称（不再固定写 LinNasPro），Android 版本旁标注「取自已发布 APK」，避免与源码版本不一致时误解。

**C 批（结构性）**

- **面包屑同级下拉**：点层级旁的箭头可直接跳到同一父目录下的其它目录，不必退上一级再进（点层级文字仍是跳转，行为不变）。
- **移动/复制前空间校验**：目标库只读时直接拦截；复制或跨库移动时按剩余空间与已选文件大小预判，不足时先确认（文件夹不计入并注明）。
- **大目录分页**：超过 2000 项的目录按页加载（每页 2000 项），底部显示「已加载 X / Y 项，继续加载」，并提示排序与筛选只作用于已加载部分；2000 项以内行为不变。
- **保险箱「我的系列」改为服务端存储**：系列与条目保存在服务端 `vault_series.json`（按账号隔离、随保险箱解锁校验），换浏览器/换设备仍可见；旧的本机 localStorage 系列会在首次打开时自动迁移。
- **存储空间页拆分为 tab 组件**：概览、趋势、磁盘健康、大文件、重复文件、巡检、自动整理各自独立，页面文件由 3000 余行降到千行级，加载与维护成本同步下降。
- **删除 4 个旧独立页面**：收藏、合集、文件分享、回收站统一在「我的文件」内以范围视图操作，旧路由与页面移除；总览/媒体库/存储页的相关入口改为跳转到「我的文件」对应范围。
- **测试**：Web 端 Vitest **259 例 / 37 个测试文件**，Playwright E2E **70 例**（新增面包屑同级跳转与空间校验 2 例、大目录分页 1 例）；服务端新增分页 3 例、计数 4 例、保险箱系列 5 例 Go 单测。

## Web 2.1.1 / 服务端 1.18.10（2026-12-03，已发布）

实机反馈修复（按用户 9 条反馈逐条处理，Web 2.1.0 → 2.1.1 / 服务端 1.18.9 → 1.18.10）：

- **我的文件不再「下面很空」**：页面根容器改为撑满可用高度（此前按内容撑高，大屏下方空出一大块），内容区与左栏、详情栏一起拉伸，滚动只发生在列表内部。
- **窄屏（≤1180px）详情面板改为按需抽屉**：此前详情面板在窄窗口下是无条件铺在底部的固定块，会盖住左栏下半部分，并让「双击进目录」的第二次点击落在面板上——表现为左栏点不动、双击没反应。现在只有选中条目并点开详情时才出现抽屉，点遮罩或关闭即收起，出现位置避开左栏；详情里的预览框同步收窄，元信息与操作按钮不再被挤出可视区。
- **视图切换 / 左栏快捷 / 双击进目录经修复后复测正常**：在 1161×641 窄窗口与桌面尺寸下逐项验证列表↔网格、我的收藏 / 合集 / 分享 / 回收站、「测试库 › 动画」双击进入，均有内容且状态一致。
- **隐私保险箱默认目录浏览**：解锁后直接进入目录视图（原先默认「全部文件」平铺），左栏顺序改为「目录浏览 / 全部文件 / 我的系列 / 按类型」，进入子目录后范围自动回到目录浏览。
- **隐私保险箱网格与我的文件同规格**：卡片尺寸、16:10 预览、圆角与悬浮阴影对齐我的文件；面板撑满高度不再留白。
- **隐私保险箱新增右侧详情面板**：预览、类型 / 大小 / 修改时间 / 位置，以及打开、下载、压缩、重命名、移动到、复制到、导出、删除（目录自动隐藏下载与导出）；窄屏变为底部抽屉。面板与行菜单共用同一套动作实现。
- **「我的系列」改为用户自建合集**：可新建、重命名、删除系列，从详情面板或行菜单把条目加入 / 移出，系列内按加入顺序展示，可一键返回系列列表；系列元数据保存在本机浏览器（localStorage），不入服务端明文，换设备不随行。
- **测试**：Web 端 Vitest **257 例 / 37 个测试文件**（新增保险箱系列纯逻辑 9 例），Playwright E2E **57 例**（新增保险箱目录浏览 / 网格 2 例、详情面板与窄屏抽屉 2 例、系列全流程 1 例、窄屏抽屉与撑满高度 2 例）。

IA v2 收尾（#4 组件拆分 / #5 聚合闭环 / #10 效率增强 / #9 大目录性能）：

- **我的文件组件拆分**：`BrowseView.vue` 由约 2280 行拆出 `FileToolbar`（类型筛选 / 排序 / 升降序 / 视图 / 全选）、`FileList`、`FileGrid`、`DetailPanel` 四个组件与 `useBrowseSelection` 组合式函数，详情面板四态收敛为单一状态源；既有 E2E 断言逐条保持通过。
- **聚合视图闭环**：收藏、回收站行菜单与详情面板新增「定位到所在库」——切到目标库与目录并选中、高亮那一行，跨库会同步路由与面包屑；合集 / 分享 / 回收站补齐复制链接（或名称）、访问与下载统计、撤销分享与合集、恢复到原位置、彻底删除与清空回收站，破坏性操作统一走 `LnModal` 确认。
- **效率增强**：删除后 5 秒内在 toast 里可「撤销」；批量删除 / 移动 / 收藏带进度；上传同名冲突三选一（自动改名 `名称 (1).ext` / 覆盖 / 跳过，可记住选择）；文件行可直接拖到左栏的库 / 收藏 / 回收站（落点高亮，离线库与自身子目录给出明确提示）；工具条新增「最近访问」下拉（最多 8 条、可清空）；列表视图支持点列头按名称 / 大小 / 时间排序，与工具条排序共用同一状态；`Ctrl+L` 打开路径跳转框，支持 `/lib2/视频` 跨库、`/lib1` 回库根、相对当前库与反斜杠归一。
- **大目录性能**：超过 120 项的目录改为虚拟滚动——只渲染可视窗口与少量 overscan，列表按行、网格按列对齐，上下用等高占位撑开滚动条，键盘移动到窗口外时自动滚到该行；≤120 项的目录仍全量渲染，行为与既有用例一致。同时移除挂在 `window` 滚动上的「加载更多」分批逻辑（实际滚动容器是内容区，原逻辑不会触发）。
- **缩略图缓存**：服务端缩略图响应改为 `private, max-age=604800` + 强 `ETag` / `Last-Modified` 条件请求（命中直接 304、零字节），滚动与重进目录不再逐张重传；顺带修复 ffmpeg 被移除后已生成缩略图仍返回 503 的问题，保险箱缩略图保持 5 分钟并同样支持条件请求。
- **测试（该批次验收时）**：Web 端 Vitest **248 例 / 36 个测试文件**（新增聚合动作、路径跳转、同名冲突、最近访问、虚拟滚动工具函数），Playwright E2E **51 例**（新增 `aggregate.spec.ts` 8 例、`performance.spec.ts` 2 例）；服务端新增缩略图缓存头 5 例 Go 单测。
- 服务端侧仅两项改动：缩略图响应改 `private, max-age=604800` + 强 `ETag`/`Last-Modified` 条件请求，并修复 ffmpeg 被移除后已生成缩略图仍返回 503；其余为本批 Web 产物重新内嵌。

## 未发布（Web 2.0.0 / 服务端 1.18.8，2026-12-03）

- **我的文件按参考图完成视觉收敛**：重排页头与真实容量摘要，统一左栏导航、存储库/文件卡片、右侧详情和底部统计；宽屏三栏、窄屏双栏/单栏自适应，深色主题同步适配。
- **新建文件夹与上传目标更明确**：在全部文件和跨库类型视图中也可先选择存储库与子目录，再执行新建或上传；只读库和聚合视图不显示不可用的写入口。
- **修复视图切换后的状态残留**：从库内多选进入收藏、合集、分享、回收站或类型视图时清理旧选择；返回全部文件或库存储时同步清除旧路由范围，避免面包屑和批量操作错位。

## 未发布（Android 1.8.92，2026-12-03）

- **英文/中文文案**:活动页与控制器（对话空间、合集、分享、登录、会话、唤醒、设置壳、传输/上传/备份服务提示等）大批文案进入资源表，切换语言后即时生效。
- 词条总量 1059 条（zh + en 各一份），硬编码基线从 835 处降到 625 处。

## 未发布（Android 1.8.91，2026-12-03）

- **英文/中文文案**:文件页（浏览、多选、批量操作、解压、保险箱导入、离线缓存、磁盘剩余提示）全部改为可翻译资源，切换语言后整页生效。

## 未发布（Android 1.8.90，2026-12-03）

- **布局层文案完成双语**:登录、主界面、崩溃页、图片查看、分享管理、媒体库卡片等 10 个布局的中文提示全部资源化,切到 English 后这些界面的按钮/提示/无障碍描述均显示英文。
- 版本:Android 1.8.90（`versionCode` 99）。

## 未发布（Android 1.8.89，2026-12-03）

- **存储分析 / 版本检查支持英文**:两页文案资源化,切到 English 后磁盘健康、重复文件扫描、巡检、自动整理与更新下载/校验提示均为英文。
- Android 端 i18n 第四期 b 全部完成(8 个管理页),剩余迁移集中在文件/媒体/设置等 Tab 页与 XML 布局(i18n-4c)。
- 版本:Android 1.8.89（`versionCode` 98）。

## 未发布（Android 1.8.88，2026-12-03）

- **设备管理 / 维护与索引支持英文**:两页文案资源化,切到 English 后设备状态、禁止/踢下线对话框、索引统计、清理结果等均为英文。
- 版本:Android 1.8.88（`versionCode` 97）。

## 未发布（Android 1.8.87，2026-12-03）

- **管理页支持英文**:告警中心、操作日志、存储库管理、用户管理四页的文案已资源化,配合设置里的语言切换可完整显示英文(此前这些页只有中文)。
- 版本:Android 1.8.87（`versionCode` 96）。

## 未发布（Android 1.8.86，2026-12-03）

- **设置里可以切语言了**:「设置 → 传输与外观」新增「语言」分区,可选 跟随系统 / 简体中文 / English,选中后整个 App 立即切换,重启后保持。
- 版本:Android 1.8.86（`versionCode` 95）。

## 未发布（Android 1.8.85，2026-12-03）

- **英文界面更完整**:保险箱、图片查看两个界面的全部文案(创建/解锁/改密/收藏、批量导出/打包/移动/删除、文件详情、图片详情与保存提示等)
  都改成中英双语资源,系统语言为英文时不再出现中文。
- 保险箱与图片查看的提示语统一走词条,后续改文案不必再改代码。

## 未发布（Android 1.8.84，2026-12-03）

- **英文体验补全:文件页与播放器详情区不再有中文残留。** 文件页的「全库 / 排序 / 搜索提示 / 空状态 / 已选 N 项 / 全选·操作·取消」、
  文件行的「文件夹 / 只读 / 继续观看 · 还剩约 N 分钟」、回收站的默认提示与条目计数、播放器详情区的「简介 · 展开/收起」「选集(N)」
  「离线优先 · 自动连播 · 画中画」现在都跟着系统语言走(中英双语),词条总数 104 → 129。

## 未发布（Android 1.8.83，2026-12-03）

- **新增:所有选集列表都能切换正序 / 倒序。** 竖屏详情区的选集、竖屏选集抽屉、横屏右侧选集面板的标题行都多了一个「正序 / 倒序」按钮;
  顺序只影响列表展示,正在播放的那一集依旧高亮并自动滚到可见位置,选择会被记住。
- **改进:界面英文覆盖更全(i18n 第二期)。** 播放器弹层(更多 / 倍速 / 字幕 / 选集 / 播放设置)与设置的五个二级页
  (连接与账号 / 内容与服务 / 管理与维护 / 传输与外观)全部抽成词条,新增 83 条中英翻译;切换系统语言后这些界面会跟着变。

## 未发布（Android 1.8.82，2026-12-03）

- **新增:界面支持英文,并可在系统里切换应用语言**(Android 13+ 的「设置 → 应用 → LinNasPro → 语言」)。
  首批覆盖播放器、文件列表、回收站等界面的按钮与提示;其余界面按 [i18n 专项](docs/INTERNATIONALIZATION.md) 逐步补齐。
- **修复:退出播放页不再自动进入画中画。** 之前按 Home 或切走应用会自动缩成小窗,现在只有主动点「画中画」才进小窗,
  后台播放开关的行为保持不变。
- **修复:保险箱里的视频有选集了。** 同一目录下的视频会组成选集列表,可以上/下一集,进度续播照常;
  保险箱条目的续播记录只保存相对路径,不含会话串。

## 未发布（Android 1.8.81，2026-12-02）

- **修复:进入空文件夹时闪退。** 空状态插图用的是 `layer-list`,而 Compose 的 `painterResource` 只接受矢量/位图,
  1.8.74 文件页 Compose 化后进入**空目录**必崩(有内容的目录不受影响,所以之前没暴露)。改为 Compose 直接绘制同心圆。
- 新增两条守卫:①空状态渲染的 UI 测试;②静态守卫扫描所有 `painterResource(R.drawable.*)`,发现 shape/layer-list/selector 直接失败。

## 未发布（Android 1.8.80，2026-12-02）

- **内部质量(C⑥)**:接入 Robolectric + Compose UI 测试,界面测试现在**跑在 JVM 上**(`./gradlew :app:testDebugUnitTest` 即可),不需要真机或模拟器;
  首批 12 例覆盖文件列表/网格(行渲染、目录标签、点击与长按、续播标签)与播放器弹层(入口、后台播放开关、定时关闭分段、播放设置)。界面不变。

## 未发布（Android 1.8.79，2026-12-02）

- **代码质量线(C⑤):Android Lint 从「14 处错误阻塞构建」降到 0 错误**,并把 30 处告警就地修掉
  (数字格式化显式 Locale、通知权限在同一方法内可见、图片/头像图标改用 AppCompat 取图、
  去掉 minSdk 已覆盖的无用版本判断、自定义图片控件补 `performClick` 让无障碍「点击」可用、
  播放页 inflate 与通知权限加了说明性抑制)。界面与行为不变。

## 未发布（Android 1.8.78，2026-12-02）

- **页面数据访问收口(C④)**:文件 / 媒体 / 设置 / 传输四个页签与主页面不再各自拼装网络调用,
  统一改走仓库层 `NasRepository`,线程切换也由它负责;并新增源码守卫单测,防止后续页面重新直连 HTTP 客户端。
  功能与界面行为不变。

## 未发布（Android 1.8.77，2026-12-02）

- **播放器工程化收尾(C③)**:播放页手势(单击/双击/长按 2 倍速、上下滑调音量与亮度、左右滑调进度)、
  睡眠定时、播放设置(快进步长/手势灵敏度/字幕字号)从 `PlayerController` 拆成独立模块,
  对外行为不变;顺带去掉 `fmtTime` 与 `formatClock` 的重复实现。
  - 版本:Android **1.8.77**(versionCode 86)。

## 未发布（Android 1.8.76，2026-12-02）

- **工程化(无界面变化)**：网络客户端按领域拆分为文件,便于定位与维护。
  - 版本:Android **1.8.76**(versionCode 85)。

## 未发布（Android 1.8.75，2026-12-02）

回收站界面统一为 Compose 渲染(行内容、恢复/彻底删除入口、只读提示与之前一致)；顺带清理了一批不再使用的旧图标与卡片背景，APK 体积略减。

## 未发布（Android 1.8.74，2026-12-02）

文件页的列表与网格改为 Compose 渲染：滚动、缩略图、长按多选、“继续观看”标签、媒体库隐藏徽标与之前一致，列表与网格切换不再需要两套适配器。

## 未发布（Android 1.8.73，2026-12-02）

文件页的顶部区改为 Compose 渲染,列表与网格本身保持原样(滚动、缩略图、长按多选均不变)。

- **面包屑**:仍是「存储库 / 库 / 子目录」胶囊链,可横向滑动,当前目录高亮。
- **工具行**:全库搜索开关(开启后变主色)、排序按钮(名称/大小/时间 + 升降序 + 有筛选时带「·筛」)、列表/网格切换。
- **搜索框**:输入即筛,带清空按钮与「搜索当前目录 / 搜索全库」提示。
- **空状态与多选条**:目录为空时的插画提示、长按多选后的「已选 N 项 / 全选 / 操作 / 取消」浮条,样式与旧版一致。

## 未发布（Android 1.8.72，2026-12-02）

设置里「传输与外观」页改为 Compose 渲染,上传限速与配色都在这页完成。

- **上传限速**:开关打开后出现限速值输入框与保存;关闭时提示「关闭时不限速」,开启后提示多文件共享速率、立即生效。
- **配色方案**:10 套主题按每行 5 个色块横向滑动展示,当前主题带描边与对勾,切换后立即重建界面生效。
- 校验规则不变:限速值限 1–1048576 KB/s,保存时自动打开开关。

## 未发布（Android 1.8.71，2026-12-02）

设置里「内容与服务」和「管理与维护」两页改为 Compose 渲染,与连接与账号页观感统一。

- **内容与服务**:设备管理 / 保险箱 / 合集 / 对话空间(未读角标改为页内红色圆角标记) / 回收站 / 分享管理。
- **管理与维护**:操作日志 / 会话管理 / 用户管理 / 网络唤醒 / 维护与索引 / 存储库管理 / 版本检查·更新;非管理员只看到会话管理、网络唤醒、版本检查三项(与旧行为一致)。
- 所有行统一 56dp 行高、42dp 圆形图标底、16dp 圆角卡片与 72dp 分割线缩进。

## 未发布（Android 1.8.70，2026-12-02）

设置页「连接与账号」改为 Compose 渲染,观感与操作和设置首页保持一致。

- **连接与账号页重绘**:当前服务器卡片(名称 / 地址 / 口令状态)、扫描局域网、手动输入地址、登录/退出、改访问口令、生物识别开关、系统信息,全部换成统一的 56dp 行高、42dp 圆形图标底与 16dp 圆角卡片;指纹开关支持整行点按切换。
- 文案与可见性逻辑不变(登录后显示「退出」),行为与此前一致。

## 未发布（Web 1.11.1 / 服务端 1.18.6，2026-12-02）

Web 管理端完成 IA v2 改造（分支 `feat/web-ia-v2`），并修复流式接口与缩略图的健壮性问题。

- **侧栏信息架构重构为 6 组 20 项**：个人空间 / 内容（我的文件=各存储库、我的收藏、合集、分享链接、回收站、媒体、全局搜索） / 传输与任务 / 安全（隐私保险箱、上传收集箱） / 存储 / 设备与系统（手机连接、远程访问、设备、操作日志、系统设置）。
- **我的收藏（新增全栈能力）**：服务端 `GET/POST/DELETE /api/favorites`（按用户隔离、落盘 `linnas-data/favorites.json`、防穿越校验），前端 `/favorites` 页 + 文件行/网格/详情栏/右键菜单四处入口。
- **我的文件交互重做**：单击条目主体只在右侧打开详情面板（类型 / 大小 / 修改 / 位置 / 收藏 + 8 个操作），勾选框负责选中，双击进入（文件夹与文件统一）；行内 ⋯ 菜单（文件夹 7 项 / 文件 8 项）、底部多选栏可拖拽并记忆位置、菜单内可直接收藏/取消收藏。
- **传输与任务独立页**：右下角任务中心可在整页模式下使用，`/tasks` 路由进入；页面内不再显示重复悬浮球。
- **系统设置从弹窗改为独立页**，7 个分组保持不变。
- **媒体合并音乐**：侧栏不再单列音乐，`/music` 深链自动跳转到「媒体 → 音乐」。
- **侧栏折叠记忆**：折叠状态写 `localStorage`，刷新后保持；紧凑 / 标准 / 大三档密度现在同时作用于字号、按钮、侧栏行高与顶栏控件。
- 修复：`/api/tasks/stream`、`/api/space/events` 因日志中间件未实现 `Flush` 而返回 500「服务器不支持流式响应」（任务进度与对话空间实时推送此前在不经过反向代理时也会偶发断流）。
- 修复：损坏或编码不支持的图片 / 视频请求 `/api/thumb` 时返回 500，现返回 404，前端回落到类型图标，控制台不再刷错误。
- 修复：总览「存储趋势」在采样点不足时显示空白，现给出空态说明；文件勾选框未选中态显示为空心方框。


## 未发布（Android 1.8.69，2026-12-02）

- 设置首页(分类入口 + 「关于」)换成新版渲染层,视觉与之前一致:四张分类卡片、圆形图标底、关于卡片里的应用/服务端版本与提示。
  - 这一版只改「画」的部分,点击进入二级页、版本号刷新、返回设置的行为都不变。
  - 后续会把「连接与账号 / 内容与服务 / 管理与维护 / 传输与外观」四个二级页与文件页逐步迁到同一套渲染层。

## 未发布（Android 1.8.68，2026-12-02）

- 修掉两处画中画相关的播放行为：
  - **退出播放页不会再自动弹出小窗**：以前结束播放页时系统会顺手把播放器收进小窗，现在只有你主动按 Home / 切到别的应用才会进小窗。
  - **小窗关掉后不会继续出声**：没开「后台播放」时，把画中画拖到取消或点小窗关闭，播放立即停止；开了后台播放则改为正常转后台播放、通知栏可控。
- 小窗还原回播放页时仍会无缝回到全屏继续播放，不受影响。

## 未发布（Android 1.8.67，2026-12-02）

- 修掉「小窗里再点一个新视频，旧的小窗还在」：现在新视频会接管小窗，旧的小窗立即收起，不会出现两路声音。
- 保险箱（私密文件）整页换新：锁定页、文件列表、空状态、上传进度、多选工具条、底部「上传 / 导入 / 导出」都和全站其他页面统一成同一套视觉与手势。
  - 列表行支持长按多选、右侧「⋯」菜单、图片 / 视频缩略图（仍由服务端加密下发）。
  - 进入下一层目录或返回上级时，上一层遗留的选中项会自动取消，不会误删看不见的文件。
  - 解锁、上传、导入、导出、批量操作的行为与之前一致。

## 未发布（Android 1.8.66，2026-12-02）

- 修好了播放页的退出：以前点左上角退出会把整个软件退到桌面，现在正常回到上一页；横屏时左上角是退出全屏。
- 后台播放更顺了：开着后台播放点左上角退出，会回到文件列表而不是退出软件，声音继续放，通知栏可以暂停 / 继续 / 关闭。
- 「告警 / 操作日志 / 设备 / 用户管理 / 存储 / 维护 / 媒体库 / 版本检查」这些管理页换成了统一的 Compose 顶栏与滚动容器，观感与其他页面一致（页面行为不变）。

## 未发布（Android 1.8.65，2026-12-02）

- 选集可以搜索了：竖屏选集抽屉和横屏选集面板顶部都加了搜索框，输入集号或文件名就能过滤，点 × 清空；不输入时和原来完全一样。
- 「更多」里新增「播放设置」：
  - 快进 / 快退时长可选 5 / 10 / 15 / 30 秒，横屏的 −N/+N 按钮会跟着变；
  - 手势灵敏度可选低 / 中 / 高，决定在视频区上下滑动调音量、亮度的快慢；
  - 字幕字号可选小 / 中 / 大，对内嵌字幕和外部字幕轨都生效。
  - 三项都会记住，下次进播放页沿用。

## 未发布（Android 1.8.64，2026-12-02）

- 修复竖屏「简介 · 展开」点不动：点击后始终停在收起状态的问题。
- 修复开启「后台播放」后，点播放页左上角退出一声就把声音停掉：现在退出会把播放页退到后台继续出声，通知栏可暂停 / 继续 / 关闭，点通知回到播放页；没开后台播放时退出行为不变。
- 顺手修：竖屏返回键在既不进画中画也没面板时也走同一套退出逻辑。

## 未发布（Android 1.8.63，2026-12-02）

- 播放页整页视图改为 Compose 渲染（`activity_player.xml` 已删除），界面观感、动画与手势与 1.8.62 一致：
  - 横竖屏切换、播放/暂停、快进快退、上下一集、音量与亮度手势、长按 2 倍速、双击播放暂停、重力感应横屏全部保持原行为。
  - 横屏右侧「更多 / 选集」面板保留滑入滑出动画与半透明遮罩，面板宽度仍随屏幕宽度自适应。
  - 竖屏视频区高度仍按屏幕宽度 16:9 计算（最大 235dp、最小 160dp），画中画、镜像翻转、锁定横屏不受影响。
- 唯一保留的布局文件是视频渲染面本身（Media3 `PlayerView` 需要 XML 声明 `texture_view`，否则镜像翻转失效）。

## 未发布（Android 1.8.62，2026-12-02）

- 播放器竖屏页面的「标题 / 简介 / 进度 / 操作栏 / 选集列表」改为统一的 Compose 渲染（此前是 XML + 逐个 findViewById 拼装）。
  - 观感与 1.8.61 一致：标题 18sp 两行、折叠条、概要 + 分隔线 + 简介、进度条、倍速/字幕/画中画/更多四张卡、选集标题与上一集/下一集胶囊。
  - **简介展开时选集区保持不动**（高度按收起态冻结），展开的内容只在详情区内滚动。
  - 竖屏进度条拖动改为跟手：拖动中指示点跟随手指，松手才真正跳转。
  - 横屏布局不变（`activity_player.xml` 只剩视频层与右侧面板外壳）。

## 未发布（Android 1.8.61，2026-12-02）

- **选集列表全面统一**：播放页详情区的选集列表、竖屏选集弹层、横屏右侧选集面板现在由同一套列表渲染——缩略图、序号、「播放中」标记、滚动定位到当前集的表现完全一致；顺带修掉了竖屏弹层里长列表只能滑几集就卡住的问题。
- **播放器内部状态整理**：控制层显示/隐藏、面板开关统一由单一状态驱动（用户侧无感，为后续把播放页彻底换成新架构打底）。

## 未发布（Android 1.8.60，2026-12-02）

- **播放器横屏面板与竖屏同款**：横屏下的「更多」「倍速」「字幕」面板和右侧选集列表改由同一套界面渲染，玻璃质感、开关、定时关闭分段、选集缩略图与竖屏完全一致，切换更顺、不再有两套样式。

## 未发布（Android 1.8.59，2026-12-02）

- **播放器后台播放**：播放页「更多」面板在「自动连播」下方新增「后台播放」开关（默认关，会记住选择）。打开后按 Home 键、切到其他 App 或锁屏，视频声音继续播放，通知栏出现常驻播放通知，可直接「暂停 / 继续」或「关闭」；点通知回到播放页；关掉开关或点通知「关闭」会立即停止。使用画中画时不额外占通知栏。横屏「更多」面板有同一个开关。

## 未发布（M65，2026-12-01，服务端 1.18.4 / Web 1.10.4 / Android 1.8.54）

- **统一任务中心（上传 / 下载 / 照片备份）**：三类任务收拢到服务端统一管理，单一真源、落盘持久化、跨页面 / 设备 / 重启一致。Web 右下角新增「任务中心」悬浮球 + 面板，按「全部 / 上传 / 下载 / 备份」过滤，统一支持暂停 / 恢复（重试）/ 取消 / 移除，实时进度经 SSE 推送。
- **上传纳入任务中心 + 跨端暂停**：库上传在服务端登记为任务，进度实时可见；从任一设备暂停 / 取消，其他设备的上传会在一个分块内优雅停止（保留进度、不误判失败），恢复后续传。浏览器刷新后未完成任务标记为「已断开」可移除。
- **下载任务**：文件夹 / 多选打包下载改为服务端先生成临时压缩包（带进度、可取消），完成后支持断点续传；单文件下载也在中心登记，便于查看历史与失败重试。临时文件自动按 24 小时清理。
- **照片备份实时进度 + 远程暂停 / 重试**：手机备份运行中实时上报进度（按张数），Web 任务中心可见；从 Web 可远程下发暂停 / 重试，Android 后台周期检查命令，最坏 15 分钟内生效（前台打开 App 即时响应）。
- **服务端性能（第四轮优化阶段 A，均含单测与实测数据）**：文件名搜索改走 FTS5 三元组索引（10 万文件实测 17–24 ms → 60–63 µs，快 289–381 倍），1–2 个字符的短词仍回退原有匹配；搜索结果与媒体列表的路径安全校验改为按请求缓存库根与目录真实路径（500 条结果 111 ms → 12 ms），符号链接仍走完整校验、安全语义不变；仪表盘回收站统计改为轻量计数，不再逐条读取每个条目的元数据（500 项 26 ms → 0.41 ms）；内嵌 Web 界面静态资源在启动时一次性算好 ETag 与 gzip 并缓存，单次请求 694 µs → 2.4 µs（用 `-ui-dir` 开发时仍实时读盘）；播放进度落盘改为 2 秒合并写入并在退出前补齐。上述接口（`/api/search`、`/api/media`、`/api/overview` 等）路径与响应结构均未改变；旧索引首次启动会自动重建搜索索引。
- **Web 性能（第四轮优化阶段 B，均含单测）**：任务中心的实时事件改为增量合并——单条更新只拉取该任务、250 ms 窗口内的突发事件合并为一次请求、任务移除直接在本地剔除，大目录打包下载这类高频场景下请求次数从「每个事件一次全量列表」降为常数（实测 50 条突发事件 50 次 → 1 次）；音乐页的 1 秒定时器改为随组件卸载停止（反复进出页面不再累积定时器）；文件列表的键盘光标判定与总大小统计去掉每次渲染的二次方开销（2000 行单次渲染 0.54 ms → 0.0008 ms）。接口与 SSE 协议未变。
- **Android 性能与省电（第四轮优化阶段 C，均含单测）**：文件列表与媒体网格改为差量刷新——只有真正变化的行才重绘，图片缩略图不再整屏重新请求，多选、静默轮询与媒体库刷新时的列表动画也不会再错位；媒体库「已隐藏」标记改为随行内容刷新，不会丢失更新。「继续观看 · 还剩约 N 分钟」这类绑定期文案在数据不变化时也会轻量更新，且不触发图片重载。相册自动备份新增「电量不低」约束，低电量时自动推迟到电量恢复后再传。
- **Android 交互手感（第四轮优化阶段 D，均含单测）**：长按进入多选、长按文件/卡片呼出操作菜单、长按删除下载或移除离线任务时，新增轻量系统触觉反馈；多选状态下切换选中项有轻微触觉确认，普通浏览与普通点击**不震动**（避免滥用）。新增统一入口 `Haptics`，遵循系统触觉总开关。同时在系统「移除动画 / 减少动态效果」开启（动画缩放为 0）时，页面切换、播放器面板、图片预览工具栏等过渡会直接切到终态，不再播放动画，减少眩晕与等待。
- **服务端性能（第四轮优化阶段 E，均含单测与实测数据）**：回收站里点缩略图、恢复或彻底删除单个条目不再扫描整个回收站（500 项实测 28.3 ms → 94 µs，快 301 倍），顺带修掉一个既有缺陷——条目元数据文件缺失或损坏时，「清空回收站」与「按天数自动清理」会拼错路径而静默删不掉、文件永久残留，现在能正常清理；媒体库按名称排序（图片 / 视频 / 音频默认视图）改为命中与排序规则匹配的索引，10 万张图片首屏 60.7 ms → 0.40 ms（快 150 倍），「加载更多」翻到几千条时也不再卡（翻到 5 万条仍有约 0.33 s 的固有开销，后续用游标分页彻底解决）；重复文件扫描的采样读取纳入后台 IO 限流（与内容索引、文件巡检同一闸门），扫描期间前台浏览 / 播放不再被抢占磁盘；缩略图失败缓存加上容量上限，长时间运行不会再缓慢增长。此外，文件列表、搜索结果、媒体列表三类较大的 JSON 响应在客户端支持时启用 gzip 压缩（1000 条目录响应 158 KB → 8.9 KB，约 1/18），局域网基本打平、WiFi 与远程访问明显更快；客户端与接口协议均无改动。
- **Android 性能（第四轮优化阶段 E，均含单测）**：文件列表每行右侧的「继续观看 · 还剩约 N 分钟」不再在滚动时逐行查本地数据库——进入目录时一次性批量取出、绑定行时直接读内存，大目录滚动更跟手；图片查看页与缩略图加载改用全应用共享的网络客户端，不再各自新建连接池（弱网下少一次重复握手）。播放进度、列表面板等行为不变。
- **Web 任务中心汇总长任务（第四轮优化阶段 D-2）**：任务中心新增「其他」标签，ZIP 解压、自动整理、文件巡检、存储备份这几类原来只在各自页面里看进度的长任务，现在也会出现在统一面板里（含进度条与当前项说明），悬浮球角标同时计入它们。这些任务的**开始 / 取消仍在原页面**——统一面板只做只读汇总，避免两处都能操作同一任务导致状态打架；各任务的行为、接口与执行方式都没有改动。
- **任务中心进度更省、速率可用（第四轮收尾，含单测）**：服务端的进度事件改为 400 ms 合并推送——同一任务连续上报进度时，浏览器收到的推送帧从「每上报一次一帧」降到「每个窗口至多一帧 + 结尾补一帧」（实测连续 200 次进度上报，推送帧 200 → 2），多选大目录打包下载这类高频场景下任务中心不再被海量小事件冲刷，进度显示的最终数值仍然准确。同时修掉一个既有缺陷：任务列表里的「速度」此前服务端从未赋值，界面上永远显示 0 B/s；现在按相邻进度采样估算并以平滑值展示，任务结束归零。接口字段与协议没有变化。
- **仪表盘更省 CPU（第四轮收尾，含测试）**：服务端总览接口每次被首页轮询时，原先要对整个索引表做两轮全表扫描来统计「各库文件数与占用」「各类型条目数」；现在补上两条与统计口径匹配的索引，查询退化为只读索引、不回表。2 万文件的库实测单次耗时从 9.05 ms 降到 4.92 ms（20 万文件级别的差距会更明显）。接口与返回结构完全没变。
- **版本**：服务端 **1.18.4**、Web **1.10.4**、Android **1.8.54（versionCode 63）**。

## 未发布（M64，2026-12-01，服务端 1.18.3 / Web 1.10.3 / Android 1.8.50）

- **修复 Android 打开传输页崩溃**：Room 迁移后大量调用点仍使用同步 API（传输页每秒刷新离线任务），主线程查询触发 `IllegalStateException: Cannot access database on the main thread`。数据库改为允许主线程查询（这些表都是小型键值数据，单次开销很小），传输页、设置页等同步读取恢复正常。
- **对话空间消息复制 / 多选 / 引用（双端）**：Web 消息新增「复制」与「多选复制」按钮，多选模式下点击消息勾选，底部操作条显示已选数量并可一键复制；Android 保留原有长按「复制文字 / 回复」，新增「多选复制」——长按任一消息进入多选，点击消息勾选，顶部操作条可复制选中内容。引用回复两端继续可用，多选复制自动跳过空消息并以空行分隔。
- **版本**：服务端 **1.18.3**、Web **1.10.3**、Android **1.8.50（versionCode 59）**。

## 未发布（M63，2026-12-01，服务端 1.18.2 / Web 1.10.2）

- **媒体库文件夹收起覆盖视频 / 音频**：收起阈值从「超过两行」调整为「超过一行」——视频、音频的文件夹常常正好两行，现在也会显示收起按钮并可正常工作；只有一行及以内的文件夹仍然不显示无效按钮。图片、视频、音频共用同一套按实际列数计算的逻辑。

## 未发布（M62，2026-12-01，服务端 1.18.1 / Web 1.10.1 / Android 1.8.49）

- **重复文件清理反馈**：清理选中后，服务端在删除成功的同时把路径（含目录前缀）从重复扫描结果中剔除并重算可释放空间，页面立即能看到文件消失、组数减少；清理弹窗显示 `正在清理 X / Y`，完成提示附带剩余重复组数，不再「点了没反应、不知道是否完成」。
- **清理过的备份文件不再回传**：相册备份的存在性判断新增回收站检查——同名同大小的文件即使已被「重复文件清理」移入回收站，也视为已备份并记录指纹，不会被下一轮备份重新上传；备份指纹上限从 2 万提升到 10 万，降低大型相册因截断导致旧照片重传的概率。
- **媒体库文件夹视图**：按实际网格列数计算文件夹占几行，只有超过两行才显示收起按钮（一两行不再出现无效按钮），收起时固定保留一行预览；入口名称由「按文件夹」改为「文件夹」。
- **Android 媒体库提速**：媒体列表改为每页 300 条、首屏立即渲染后继续分页补齐，切换图片 / 视频 / 音频时优先复用 60 秒内的结果并丢弃过期响应，切到图片不再长时间白屏。
- **版本**：服务端 **1.18.1**、Web **1.10.1**、Android **1.8.49（versionCode 58）**。

## 未发布（M61，2026-12-01，服务端 1.18.0 / Web 1.10.0 / Android 1.8.48）

- **照片备份状态**：Android 相册自动备份每次运行都会把本设备状态同步到服务端——备份开关、目标目录、是否仅 Wi-Fi、最近结果，以及本次上传 / 跳过 / 失败与已记录指纹数量；「无新增照片」与失败重试也会更新状态，不再只能在本机查看。
- **多设备照片备份管理**：服务端按账号 + 设备 ID 保存每台手机的备份状态（`backup_prefs.json` 的 `devices`，最多 32 台，超出淘汰最久未运行的一台），新增 `POST /api/backup/report`、`GET /api/backup/devices`、`POST /api/backup/devices/delete`。Web「设备」页新增「照片备份」面板：逐台显示健康度（正常 / 有失败 / 已停滞 / 已关闭 / 待运行）、最近运行时间、目录、网络限制、结果与数量，并可移除失效设备的记录（只清状态，不影响已上传照片）。Android 设置页「已备份文件」详情也会列出此账号下各设备的最近备份状态。
- **版本**：服务端 **1.18.0**、Web **1.10.0**、Android **1.8.48（versionCode 57）**。

## 未发布（M60，2026-12-01，服务端 1.17.0 / Web 1.9.0 / Android 1.8.47）

- **照片时间轴**：Web 媒体库的图片默认按时间轴展示——优先使用 EXIF 拍摄时间（没有 EXIF 时回退文件修改时间），按月 / 按日分组并显示数量，滚动到底自动加载更多；顶部新增年份、月份与「大于 2/10/50MB」筛选，网格与按文件夹分组视图保留。
- **相册分类**：媒体库根目录下的一级文件夹自动成为「相册」卡片（封面、张数），点开后在时间轴里浏览该相册；手动「合集」保持不变。
- **视频缩略图与媒体信息**：视频卡片沿用服务端 ffmpeg 首帧缩略图；每张卡片新增「媒体信息」入口，展示分辨率、时长、码率、音视频编码、帧率，以及照片的拍摄时间、相机、镜头、光圈、快门、ISO、焦距。
- **重复照片识别**：媒体库新增「重复照片」，按文件大小 + 抽样内容识别重复图片，列出每组可释放空间；只做识别与提示，删除仍需在文件浏览中人工确认（会进回收站）。
- **服务端**：索引新增 `taken_time`（EXIF 拍摄时间优先，缺失回退修改时间），旧索引升级自动迁移并在后台回填；`GET /api/media` 支持 `from/to/prefix/minSizeMB/order` 并返回 `takenTime`；新增 `GET /api/media/stats`（年份 / 月份分布 + 自动相册）；`GET /api/info` 返回照片 EXIF；重复扫描支持 `kind`，可只扫图片。
- **版本**：服务端 **1.17.0**、Web **1.9.0**；Android 无改动保持 **1.8.47（versionCode 56）**。

## 未发布（M59，2026-12-01，服务端 1.16.7 / Web 1.8.12 / Android 1.8.47）

- **Android 传输速度持续显示**：传输页的下载与离线缓存任务在排队、暂停、下载中都会保留速度（无新采样时显示上次速度，尚未开始显示 0 KB/s），完成后显示按总耗时计算的平均速度，不再出现速度显示一两秒就消失。
- **Web 文件列表自动同步**：文件浏览页在可见时每 4 秒静默刷新当前目录（不显示加载态，弹窗打开时暂停），其它设备 / 客户端对文件的修改会自动出现；本页上传完成后立即刷新列表，无需手动刷新。
- **多设备上传**：服务端对同名目标自动分配 `name (1).ext`，分块按上传会话串行并校验 offset，不同设备并发上传互不覆盖。
- **版本**：服务端 **1.16.7**、Web **1.8.12**、Android **1.8.47（versionCode 56）**。

## 未发布（M58，2026-12-01，服务端 1.16.6 / Web 1.8.11 / Android 1.8.46）

- **归档预览 / 解压支持 TAR / TAR.GZ / TGZ / GZ**：原本仅支持 ZIP 的「预览 / 解压」现已覆盖常见 tar 系归档与 gzip 单文件。服务端抽出统一的归档遍历层，预览与解压共用路径穿越、符号链接 / 硬链接 / 设备文件、加密条目、条目数（2 万）与总量（20 GiB）、压缩比等安全限制；`.gz` 按单文件解压并去掉 `.gz` 扩展名。
- **Web**：文件行菜单对 ZIP / TAR / TAR.GZ / TGZ / GZ 均显示「预览 / 解压」，默认解压子文件夹名自动去掉对应扩展名。
- **Android**：文件行菜单新增「解压到…」，选择目标目录后解压到同名子文件夹，后台轮询进度并在完成后刷新列表。
- **版本**：服务端 **1.16.6**、Web **1.8.11**、Android **1.8.46（versionCode 55）**。

## 未发布（M57，2026-12-01，服务端 1.16.5 / Web 1.8.10 / Android 1.8.45）

- **Web 存储空间概览重排为 6 张卡片**：上排 3 张实时指标卡（CPU / 内存 / 存储，环形仪表 + 明细行），下排 3 张趋势卡（当前值 + 实时折线），布局参考系统监控面板；窄屏自动单列。
- **去掉模拟时序数据**：原先每秒随机抖动的 CPU / 内存 / 网络折线改为真实采样——概览可见时每 5 秒拉取一次 `/api/overview`，记录 CPU 使用率、内存使用率与实时上传 / 下载速率；网络速率由服务端按最近 5 秒实际收发的 HTTP 字节统计（`upBps` / `downBps`），不再使用随机数。
- **库健康补充**：库卡片显示磁盘介质（SSD/HDD）、可用百分比、只读 / 离线状态，并展示可用空间告警阈值；服务端 `/api/overview` 新增 `spaceWarnPercent` / `spaceCriticalPercent`。
- **版本**：服务端 **1.16.5**、Web **1.8.10**；Android 无改动保持 **1.8.45（versionCode 54）**。

## 未发布（M56，2026-12-01，服务端 1.16.3 / Web 1.8.8 / Android 1.8.45）

- **上传收集箱（新功能）**：可创建「只上传、不浏览」的收集链接（`/c/{id}`），限制有效期、最多文件数、单文件大小与扩展名，可选访问密码；对方免登录上传后先进入待审核区，创建者在 Web「上传收集箱」页审核，再归档到指定存储库目录或丢弃。过期收集箱与待审核文件由后台定时清理；上传与归档都会写入审计。
- **服务端新接口**：`GET/POST/DELETE /api/inbox`、`POST /api/inbox/archive`、`POST /api/inbox/discard`；公开接口 `GET /api/inbox/{id}` 与 `POST /api/inbox/{id}/upload`。元数据存于 `DataDir/inbox.json`，待审核文件在 `DataDir/inbox/<id>/`，并纳入状态备份清单。
- **Web 存储空间：库健康补充**：库卡片显示磁盘介质（SSD/HDD）、只读与离线状态；路径不可访问的库不再从总览消失，而是标记「离线」并产生告警。
- **Web 存储空间：批量归档**：大文件 / 长期未访问列表选中文件后，可「归档到目录」移动到指定目录（复用现有移动接口，不删除文件）。
- **版本**：服务端 **1.16.3**、Web **1.8.8**；Android 无改动保持 **1.8.45（versionCode 54）**。

## 未发布（M55，2026-12-01，服务端 1.16.2 / Web 1.8.7 / Android 1.8.45）

- **Web 存储空间：长期未访问**：概览新增「长期未访问」卡片，列出超过 1 年未修改的文件（图片 / 视频显示缩略图），按修改时间升序展示，可「查看全部」跳到大文件页；「建议操作」自动多一条「N 个文件超过一年未变动 · 占用 X」。大文件页新增「修改时间」筛选（不限 / 早于 180 天 / 1 年 / 2 年）。
- **Web 存储空间：目录两级下钻**：「空间构成」的目录行可以就地展开子目录（第二级），子级占比按父目录体积计算；目录行本身仍可点击直达文件浏览对应路径。
- **服务端**：`GET /api/storage/large` 新增 `olderThanDays`（索引无访问时间，以修改时间近似）；`GET /api/storage/breakdown` 新增 `path` 参数用于子级聚合，返回项增加 `dir` 标记。
- **版本**：服务端 **1.16.2**、Web **1.8.7**；Android 无改动保持 **1.8.45（versionCode 54）**。

## 未发布（M54，2026-12-01，服务端 1.16.1 / Web 1.8.6 / Android 1.8.45）

- **Web 存储空间「空间构成」补齐**：概览页的「空间构成」卡片不再只按类型数文件个数，而是支持「按目录 / 按类型」切换，展示**体积与占比**；点击目录直接跳到文件浏览对应路径，点击类型沿用「大文件 → 按类型筛选」。
- **服务端新接口**：`GET /api/storage/breakdown?group=dir|kind&lib=&limit=`，按顶层目录或文件类型聚合索引体积，items 按体积降序并返回分组总数；直接位于库根的文件归入「根目录文件」，多库时名称带库名前缀。
- **版本**：服务端 **1.16.1**、Web **1.8.6**；Android 无改动保持 **1.8.45（versionCode 54）**。

## 未发布（M53，2026-12-01，服务端 1.15.7 / Web 1.8.5 / Android 1.8.44）

- **默认管理员强制改密（服务端）**：仍使用默认密码的账号（目前只有首次启动创建的 `admin/admin`）在改密前只能查询当前会话、退出登录、修改自己的密码；其余接口返回 `403 {"error":"请先修改默认密码","code":"password_change_required"}`。改密成功后立即解除；普通账号、已改密账号与全局口令模式不受影响，不会修改任何账号的密码或标记。
- **Web**：设置向导页也会先强制弹出改密弹层（服务端已限制其它接口），改密后继续初始化。
- **Android 1.8.44（versionCode 53）**：登录成功、会话校验或收到 `password_change_required` 时自动弹出强制改密弹层（当前密码 / 新密码 / 确认），改密成功后继续加载；也可直接退出登录。
- **兼容性提示**：1.8.43 及更早的 Android 在默认 `admin/admin` 未改密时会被服务端拦截且没有改密入口，请升级到 1.8.44（App 内「检查更新」可发现）；已改密账号与其它角色无影响。
- **版本**：服务端 **1.15.7**、Web **1.8.5**、Android **1.8.44（versionCode 53）**。

## 未发布（M51，2026-12-01，服务端 1.15.6 / Web 1.8.5 / Android 1.8.42）

- **Android 配色方案优化**：设置 → 外观 → 配色方案，深色 5 套 / 浅色 5 套每一行改为**内部可左右滑动**（`HorizontalScrollView`），每个色块固定宽度不再被屏幕宽度压缩；窄屏下左右滑动浏览，避免 10 个色块挤在一起。当前选中的主题落在该行时，进入页面自动滚到可见。
- **版本**：服务端 **1.15.6**、Web **1.8.5**、Android **1.8.42（versionCode 51）**；Android 更新产物已生成，App 内「检查更新」可发现。

## 未发布（M52，2026-12-01，服务端 1.15.6 / Web 1.8.5 / Android 1.8.43）

- **部署安全边界说明**：README / `server/README.md` 新增「部署与安全边界」——服务默认 HTTP 明文，仅建议在可信局域网或 Tailscale 内使用；公网访问请通过 HTTPS 反向代理，不要直接暴露 HTTP 端口，也不要关闭证书校验；首次登录立即修改默认密码。
- **服务端启动提示**：启动日志增加明文 HTTP 安全提示，避免用户误把端口映射到公网。
- **Android 地址安全提示**：手动输入服务器地址时，若主机为公网 IP / 公网域名，连接弹层以警示色显示 HTTP 明文风险（仅提示，不阻断连接）；局域网、回环、CGNAT / Tailscale（100.64/10、`*.ts.net`）与 `.local/.lan/.home` 不提示。新版本 **1.8.43（versionCode 52）**，APK 与版本清单已生成。
- **版本**：服务端 1.15.6、Web 1.8.5、Android 1.8.43。

## 未发布（M50，2026-12-01，服务端 1.15.6 / Web 1.8.5 / Android 1.8.41）

- **权限与信息暴露收紧**：
  - `POST /api/reindex`、`POST /api/index/refresh`（重建 / 对账索引）与 `POST /api/system/open`（在服务器本机打开系统设置页）收紧为**仅管理员**，普通用户与只读账号返回 403；管理员与 App 内维护页行为不变。
  - `GET /api/settings` 对 user / viewer 仍返回版本、配额等系统信息，但服务器绝对路径字段（`dataDir` / `vaultDir` / `backupTarget`）置空，避免普通账号获知宿主目录结构；字段本身保留，响应结构不变。
- **Web 安全与轮询质量**：
  - 内嵌 Web UI 的 HTML 文档增加 **CSP**（`script-src 'self'` 等），限制脚本只能加载同源构建产物，降低 XSS 注入执行面；分享页 / 配对页不受影响。
  - 健康检查、对话空间未读、通知中心轮询增加**同一时刻仅一个在途请求**的控制；页面隐藏时中止未读 / 通知请求，切回页面或网络恢复时立即刷新；离开页面会取消在途请求。
- **三端契约护栏**：新增路径级契约测试，扫描 Web 与 Android 源码中的 `/api/...` 调用并核对服务端路由，接口改名或客户端写错路径会让 `go test` 直接失败；同时修正 Web 5 MiB 分块常量与服务端 16 MiB 上限的文档说明（字段级 OpenAPI 仍列为后续决策）。
- **版本**：服务端 **1.15.6**、Web **1.8.5**、Android 仍为 **1.8.41（versionCode 50）**。

## 未发布（M49，2026-11-30，服务端 1.15.5 / Web 1.8.4 / Android 1.8.41）

- **Android 传输可靠性**：
  - **凭据不再进 URL**：普通 JSON API 只通过 `X-Token` 头鉴权，Token 不再出现在请求 URL 里；媒体播放、缩略图、直链下载、上传分块等由系统组件直接消费的地址仍保留 `?token=`，播放/下载不受影响。
  - **同名上传任务隔离**：上传任务改用 UUID 作为主键，同一文件名从不同目录上传时进度、暂停、继续、取消不再串到别的任务上；升级后旧的上传记录自动迁移，无需重新排队。
  - **队列结束竞态修复**：上传与下载服务在「取空队列准备退出」时与「新任务入队」互斥判断，并用启动序号安全停止，最后一项任务刚完成时新增的任务不会再滞留在队列里。
- **服务端索引与数据库升级**：
  - **索引扫描不再长时间锁库**：全量扫描先把新索引写入临时表（分批短事务），结束后再一次性切换；大库扫描期间其他写入与查询更少遇到忙等，扫描失败仍保留旧索引。
  - **数据库版本化迁移**：`index.db` 与对话空间 `space.db` 引入 `schema_migrations` 版本记录，按版本顺序执行、失败回滚；旧库首次启动自动登记，真实升级前自动生成数据库快照并在升级后做完整性检查。
- **版本**：服务端 **1.15.5**、Web **1.8.4**、Android **1.8.41（versionCode 50）**；Android 更新产物已生成。

## 未发布（M48，2026-11-30，服务端 1.15.5 / Web 1.8.4 / Android 1.8.40）

- **Android 界面美化（第三批，按实机反馈修正）**：
  - **配色方案换色**：浅色第 5 套「鼠尾草」与「青瓷」过于接近，替换为 **桃粉**（Android 与 Web 同步，色值逐字一致）。
  - **配色选中交互修复**：主题网格重建后自动恢复到之前所在的二级页（不再跳回设置首页）；选中项右上新增 primary 对勾角标（原被裁剪隐藏，已放宽裁剪并外移）。
  - **设置页 IA 收敛**：「关于」移回设置主界面；「传输」与「外观」合并回「传输与外观」一个二级页（上传限速 + 配色方案），设置首页不再空旷，分类行精简。
  - **返回手势**：设置二级页内用系统返回手势 / 物理返回键先回到设置首页，而不是直接切到其它 Tab。
  - **Web 媒体库分组**：文件夹条目数不多（≤ 两列预览）时不再显示展开 / 收起按钮，直接整组平铺；条目多才提供折叠。
- **版本**：服务端 **1.15.5**、Web **1.8.4**、Android **1.8.40（versionCode 49）**；服务端 exe 与 Android 更新产物已生成。

## 未发布（M47，2026-11-30，服务端 1.15.4 / Web 1.8.3 / Android 1.8.39）

- **安全收紧**：`GET /api/fs/dirs`（服务器绝对路径目录选择器）从「任意登录用户」收紧为「仅管理员」。该接口只服务于添加/编辑存储库，普通用户浏览文件继续走受存储库根目录限制的 `/api/ls`；接口路径与响应结构不变，非管理员现在返回 403。
- **文件边界与复制可靠性**：所有文件接口在词法路径检查后统一复核真实路径，库内符号链接 / junction 仍可访问，指向存储库外的链接一律拒绝；跨盘移动/复制改为「隐藏临时目标 → 校验文件数/目录数/总字节 → 原子改名」，失败自动清理、不会留下半成品或覆盖已有目标，源文件删除失败会明确提示「已复制到目标，但源文件删除失败」。
- **上传会话归属与空间消息推送**：上传 `uploadId` 绑定创建者账号，`status/chunk/complete/abort` 遇到其他账号一律按「上传会话不存在」处理（对话空间附件同样适用）；对话空间 SSE 改为先订阅、后读取最新序号，消除订阅瞬间的消息丢失窗口，并跳过与 catchup 重复的事件。
- **Android 界面美化（第二批，P3 动效 + 设置页 IA 收敛）**：
  - **页面切换动效**：主界面 4 个 Tab 与设置二级页切换统一 200ms ease-out 淡入 + 上移，替代生硬硬切（A10）。
  - **设置页 IA 拆分**：原「传输与外观」一页拆成「传输」（上传限速）与「外观与关于」（配色方案 + 关于）两个二级页；「关于」从设置首页并入外观页，设置首页不再重复堆叠。
- **版本**：服务端 **1.15.4**、Web **1.8.3**、Android **1.8.39（versionCode 48）**；服务端 exe 与 Android 更新产物已生成。

## 未发布（M46，2026-11-30，服务端 1.15.4 / Web 1.8.3 / Android 1.8.38）

- **Android 界面美化（第一批，P0-P2 落地）**：
  - **顶栏瘦身**：主页标题 `text_2xl(24sp)→text_xl(20sp)`、内边距收紧；设置子页去掉重复「设置」大标题与副标题、返回改为「返回设置」带左箭头链接，层级不再三重堆叠。
  - **主页留白收紧**：存储库标签到排序行的空白收窄，信息密度提升。
  - **浅色卡片浮起**：浅色主题（云白 / 暖沙 / 丁香 / 鼠尾草）卡片描边加深一档（如云白 outline `#DCE1EA→#CDD6E3`），卡片与背景区分度提升。
  - **配色方案 6→10 套**：新增深色 **玫紫 / 深湖**、浅色 **丁香 / 鼠尾草**；Android 与 Web 同步，设置页主题网格 3 列→5 列，选中项新增 primary 对勾角标（不再只靠描边）。
  - **传输页**：「立即备份」改实心主按钮、「保存设置」次级 tone 拉开主次；备份状态摘要一行 + 详情点击。
  - **媒体库**：两级分段控件间距收紧、「全部 / 文件夹」字级降低，叠放不再累赘。
  - **长列表**：设置页底部留白增大，末项不再贴边。
- **Web 管理端美化（W1-W6）**：
  - **卡片浮起**：浅色主题 `LnCard` 加 `box-shadow 0 1px 3px rgba(0,0,0,.05)`，卡片层次立现。
  - **新配色**：Web 同步新增玫紫 / 深湖 / 丁香 / 鼠尾草 4 套主题。
  - **微调**：总览 hero 标题、存储 hero 标题加大；侧栏分组间距收紧；媒体库分组标题加大加粗。
- **版本**：服务端 **1.15.4**、Web **1.8.3**、Android **1.8.38（versionCode 47）**；服务端 exe 与 Android 更新产物已生成。

## 未发布（M45，2026-11-30，服务端 1.15.3 / Web 1.8.2 / Android 1.8.37）

- **通知中心**：Web 顶栏新增铃铛入口，把上传进度、异地备份（失败 / 过期 / 未配置）、媒体与正文索引状态、磁盘 / 空间告警聚合成一个面板；错误与警告优先展示，可「全部已读」并一键跳转到对应页面（新增 `GET /api/notifications`）。
- **首次启动向导**：全新安装首次启动会创建默认账号 **admin / admin**（仅在没有用户且未设置全局访问口令时），登录后顶部提示并自动进入「选库 → 设账号 → 连手机」三步向导；改密后提示消失，顶栏「修改密码」也正式可用（新增 `GET /api/setup/status`、`POST /api/setup/complete`）。老用户升级不会被强制走向导。
- **媒体索引修复**：正文索引写入遇到 FTS 索引失步（`database disk image is malformed`）时会按 `content` 表自动重建全文索引并重试，数据库忙时退避重试，不再出现持续「写入内容索引失败」；同时修复正文搜索片段在非法 UTF-8 或大小写折长字符（如 `İ`）下可能偏移错乱 / 崩溃的问题。
- **Android 收藏与最近访问隔离**：普通界面与保险箱使用各自独立的收藏、最近访问存储与入口；保险箱新增自己的「收藏与最近」（条目 `⋯` 菜单可收藏），普通界面只展示 `/libN` 普通文件数据，两边互不混入。
- **验证**：新增 Go 用例（默认管理员与改密、向导状态 / 完成、通知聚合、FTS 失步自愈与片段安全）、Android `FavoritesScopeTest`；`go test ./...`、`go vet ./...`、Web 145 例 Vitest 与构建、Android 单测与 `assembleDebug` 均通过。
- **版本**：服务端 **1.15.3**、Web **1.8.2**、Android **1.8.37（versionCode 46）**；服务端 exe 与 Android 更新产物已生成。

## 未发布（M44，2026-11-30，服务端 1.15.2 / Android 1.8.36）

- **设置页按类别拆二级页**：首页只留「连接与账号 / 内容与服务 / 管理与维护 / 传输与外观」四个分类入口和「关于」，点进去是该类设置，顶部可返回；首屏信息密度明显下降。
- **入口归位**：对话空间后台通知移入「对话空间 → 管理」；「添加存储库」移入「存储库管理」右上角，管理页直接添加。
- **操作日志改版**：概览卡（记录数 / 失败数 / 涉及用户 / 最近一条）+ 按「今天 / 昨天 / 日期」分组 + 全部 / 失败 / 登录 / 文件 / 管理筛选，点击查看详情。
- **存储库容量进度条**：存储库管理每个库显示「已用 / 共 / 百分比」与占用进度条。
- **更多菜单精简**：上传页与设置页右上角更多里不再出现新建文件夹、类型 / 大小 / 时间筛选。
- **不再弹 cmd 窗口**：补齐 ffprobe 探测与保险箱视频缩略图子进程的隐藏窗口设置。
- **版本**：服务端 **1.15.2**、Android **1.8.36（versionCode 45）**。

## 未发布（M43，2026-11-30，服务端 1.15.1 / Web 1.8.1 / Android 1.8.35）

- **相册备份不再重复备份**：备份时除检查备份目录根层，还会批量查询服务端索引中**任意子目录**的同名同大小文件（新增 `POST /api/backup/exists`）；把照片整理进 `backup/other/` 后不会再被重新上传一份。
- **重复文件保留规则**：默认保留**路径更长（层级更深）**的文件，例如保留 `t/backup/other/1.jpg` 而非重新备份产生的 `t/backup/1.jpg`；仍可手动切换「保留」项。
- **重复文件一键勾选**：新增「一键勾选 / 取消全选」，自动勾选所有组内除保留项外的重复文件，便于一次清理。
- **清理更稳**：删除已不存在（扫描结果陈旧）的文件现在视为成功，不再让批量清理中断；Windows 上文件被短暂占用时对移动操作做少量重试；清理失败时提示首个错误原因。
- **验证**：新增服务端 `FindBackupMatches` 用例与 Web `dupSelection` 5 例 Vitest；`go test ./...`、`go vet ./...`、Web 145 例与构建、Android 单测与 `assembleDebug` 通过。
- **版本**：服务端 **1.15.1**、Web **1.8.1**、Android **1.8.35（versionCode 44）**；服务端 exe 与 Android 更新产物已生成。

## 未发布（M42，2026-11-30，Android 1.8.34）

- **Android 系统分享面板接入**：相册 / 文件管理器 / 其他 App 可把单个或多个文件、纯文字分享到 LinNasPro；文件可选「发送到对话空间」（分块上传后合并为一条消息）或「上传到存储库」（最近目录，否则首个可写库根）；未登录 / 未连接时提示并跳转登录。
- **未知大小文件**：分享进来但无法查询大小的 `content://` 文件会先查文件描述符，仍未知则落缓存后再上传，避免上传中断；结束后清理临时文件。
- **验证**：新增 ShareIntake 纯逻辑单测（9 项），Android 单测与 `assembleDebug` 通过；`release.ps1 -AndroidOnly` 已产出 1.8.34（versionCode 43）APK、SHA-256 与更新清单。
- **版本**：Android **1.8.34（versionCode 43）**；服务端 1.15.0、Web 1.8.0 不变。

## 未发布（M41，2026-11-30，服务端 1.15.0 / Web 1.8.0 / Android 1.8.33）

- **文件分享到对话空间**：Web 文件浏览行菜单与 Android 长按菜单新增「分享到对话空间」，把存储库文件按链接发送，不复制文件、不占对话空间配额；保险箱与回收站文件禁止分享；源文件删除后消息仍在但附件变为不可用。
- **Android 后台通知**：新增 WorkManager 15 分钟周期检查（系统最短间隔），按已通知游标增量拉取、过滤本机发出的消息并聚合为一条低优先级通知；支持设置页开关与 Android 13+ 通知权限申请，点击进入对话空间。
- **存储空间页补全**：类型构成可下钻到大文件并预设筛选；趋势页给出预计写满日期与日均增长依据；概览新增按真实数据生成的「建议操作」卡；库卡片增加健康徽标、剩余空间与索引最近扫描时间；补齐各页签骨架与空态。
- **验证**：服务端分享接口与 vpath 附件用例、Web 140 例 Vitest 与构建、Android 单测与 `assembleDebug` 通过；内嵌 UI 与 Android 1.8.33 更新产物已生成。
- **版本**：服务端 **1.15.0**、Web **1.8.0**、Android **1.8.33（versionCode 42）**。

## 未发布（M40，2026-11-30，服务端 1.14.0 / Web 1.7.0 / Android 1.8.32）

- **对话空间 P1（服务端 / Web / Android）**：消息正文与附件名搜索；引用回复（快照发送者与摘要，原消息删除后仍可见）；发送失败重试（沿用 clientId，服务端幂等）；音视频附件站内播放（Web 走带 token 的流地址以支持 Range，Android 复用 PlayerActivity）。
- **SSE 实时推送**：新增 `GET /api/space/events?after=<seq>`，按账号隔离广播 message / delete，支持心跳与断线补齐；Web 与 Android 优先使用 SSE，连接不可用时回退 10 秒轮询。
- **搜索增强**：PDF 正文纳入内容索引（纯 Go 解析，≤32MB、10 秒软超时，`.pdf` 自动进入既有 FTS/LIKE 检索）；`/api/search` 支持 `sort=name|mtime|size` 与 `order`；Web 增加名称搜索排序、最近搜索与「仅 PDF」筛选。
- **验证**：新增引用 / 搜索 / SSE broker / PDF 抽取用例；`go test ./...`、`go vet ./...`、Web 108 例 Vitest 与构建、Android 单测与 `assembleDebug` 通过。
- **版本**：服务端 **1.14.0**、Web **1.7.0**、Android **1.8.32（versionCode 41）**；内嵌 UI 已重建并生成 Android 更新产物。

## 未发布（M39.1，2026-11-30，服务端 1.13.1 / Web 1.6.1）

- **备份健康检查**：最近一次失败、启用但未设置目标目录、或超过 2 倍间隔（不少于 48 小时）没有成功备份时，生成 warn 告警并保留到恢复；不再只看「最近一次结果」。
- **完成通知**：每次成功备份后在告警中心生成一条 info 通知（约 1 小时后自动恢复），Web「设置 → 异地备份」新增健康状态与最近成功时间，便于确认调度是否正常。
- 服务端升至 **1.13.1**、Web 升至 **1.6.1**，内嵌 UI 已重建；Android 保持 1.8.31（versionCode 40）。

## 未发布（M39，2026-11-30，服务端 1.13.0 / Web 1.6.0 / Android 1.8.31）

- **自动异地备份（服务端 + Web）**：服务端按设定间隔把应用状态（配置、账号、会话、分享、审计、保险箱配置、索引、对话空间等，不含媒体与保险箱实际文件）打包成单个 `linnas-backup-时间戳.lnbak` 归档，可直接写入本机 / 外置盘目录或 SMB 共享（UNC）。SQLite 使用 `VACUUM INTO` 生成一致快照，不会把写入中的数据库直接拷走。
- **可选加密与保留策略**：可设置归档加密口令，使用 AES-256-GCM 分块加密（PBKDF2-SHA256 派生密钥）；不设口令则不加密。按「保留份数」（默认 7，可调 1–60）自动删除最旧归档，目标目录不可写或共享离线时不会产生半成品文件。
- **失败可观测**：备份失败会记录失败原因并进入总览告警；启用但未设置目标目录也会提示。Web「设置 → 异地备份」展示最近结果、归档数量 / 占用与下次计划，可「立即备份」并轮询结果。
- **恢复演练与离线恢复**：「恢复演练」会在不覆盖在线数据的前提下解密归档并逐个校验大小与 SHA-256；完整恢复用 `linNasPro-server.exe -restore-backup <归档> [-restore-dest <目录>] [-restore-password <口令>]` 解压到新目录，校验通过后才落盘。备份范围与限制见 [DATA_BACKUP.md](DATA_BACKUP.md)。
- **提示**：备份归档包含访问口令与账号数据，建议设置加密口令并把备份放在与数据盘不同的物理磁盘；未加密归档等同明文备份。
- **版本**：服务端升至 **1.13.0**，Web 升至 **1.6.0**，内嵌 UI 已重建；Android 保持 1.8.31（versionCode 40）。

## 未发布（M38，2026-11-30，服务端 1.12.6 / Web 1.5.1 / Android 1.8.31）

- **对话数据纳入备份 / 恢复**：应用状态备份现在包含 `space.db`、SQLite WAL/SHM 与 `space/files/` 下的全部对话附件；备份恢复自测覆盖嵌套附件和校验和篡改拒绝。媒体文件与保险箱实际文件仍需按原说明单独备份。
- **按设备未读角标（服务端 + Web + Android）**：每个账号、每台设备分别保存最后已读位置；新增 `GET /api/space/status` 与 `POST /api/space/read`，未读数不会因为在一台手机或浏览器上查看而影响另一台设备。发送设备自动标记自己发出的消息为已读。Web 侧栏 / 移动抽屉和 Android 设置入口显示未读角标，前台定时刷新；Android 锁屏 / 后台系统通知仍留待后续。
- **容量配额与保留策略**：默认每账号对话附件配额 10240 MiB、单文件上限 5120 MiB，保留期默认 0 天（不自动删除历史）。管理员可在 Web「设置 → 对话空间」调整；上传初始化、分块写入和完成阶段都会执行限制，未知大小文件也不能绕过。
- **用量查看与确认清理（Web + Android）**：可查看当前账号消息数、附件占用和生效策略，并永久清理当前账号的对话内容；从客户端手动执行保留期清理或全部清理时，均只影响当前账号，全部清理需明确确认，且不会进入普通回收站。Web 入口位于「设置 → 对话空间」，Android 入口位于对话页「管理」。
- **版本与更新**：服务端保持 1.12.6、Web 保持 1.5.1；Android 升至 **1.8.31（versionCode 40）**，已生成 `release/linNasPro-1.8.31-debug.apk`、SHA-256 与 `release/android-version.json`，App 内可检查到更新。

## 未发布（2026-11-30，服务端 1.12.6 / Web 1.5.1 / Android 1.8.30）

- **Web 登录持久化（服务端 + Web）**：会话闲置锁定默认值由 30 分钟放宽到 7 天（10080 分钟），旧配置里从未改过的 30 分钟会在启动时自动迁移并写回；早上打开网页不再需要重新登录。上限同步放宽到 7 天，可在设置里自行调小。
- **保险箱解锁不再反复要密码（Android + 服务端）**：解锁后只要 App 进程还活着、没有退出登录、没有升级，就一直保持解锁；服务端会话改为 24 小时并在每次请求时滑动续期。仅在手动锁定、退出登录、App 升级或进程重启后重新解锁。
- **保险箱操作不再被锁定挡住（Android）**：导入、上传、移入保险箱在锁定状态下会用已保存的密码静默解锁；没有保存密码时才弹一次密码框，解锁成功后自动继续原操作。
- **保险箱导入加速（服务端）**：导入改为「先快速搬入、后台自动加密」，大目录不必等待逐个加密完成即可使用；后台任务按 10 分钟巡检，解锁后也会自动补加密。
- **保险箱导入不再带入外层文件夹（服务端）**：只导入所选文件/文件夹本身；文件直接进入目标目录，文件夹保留自己的名字，不再复制它在存储库里的父目录链。
- **保险箱自动加密（服务端 + Android）**：去掉 Android「加密现有文件」按钮，历史明文文件与导入的文件都由服务端自动改写为加密容器。
- **保险箱多选与文件夹导入（Android）**：长按条目进入多选，可批量删除、导出到存储库、打包下载、下载到本机、移动到其它文件夹；导入时可勾选多个文件，长按文件夹或选「当前文件夹」整体导入。
- **移入保险箱可选目标目录（Android）**：文件页多选「移入保险箱」时会先弹出保险箱目录选择器，可直接进入子目录再确认。
- **保险箱导入/导出任务持久化（服务端 + Android）**：导入导出改为后台任务并落盘（`vault_tasks.json`），记录总数/已完成/当前文件；页面重进或服务重启后继续显示进度并续跑。
- **传输进度更详细（Android）**：上传/下载/保险箱进度显示为「5.0 MB / 100.0 MB · 42%」（下载另带速度）；上传任务记录持久化，进程被杀后重新打开仍能看到未完成任务并继续续传。
- **对话空间按设备命名显示（服务端 + Web + Android）**：消息来源名称改为优先取设备管理里的别名，其次取客户端上报名；在设备管理里改名后，对话空间的历史消息与来源标签立即显示新名称，无需重新发送。
- **Android 对话左固定位修复**：Android 客户端此前未解析消息里的设备字段，导致所有消息都显示「其他」并靠左；现已正确解析设备 ID / 名称 / 平台，自己发出的消息回到右侧，对端消息在左侧。
- **对话空间来源端（Web + Android + 服务端）**：每条消息记录发送端设备 ID、名称与平台（PC / Android / iOS）；自己的消息靠右、对端消息靠左，气泡下方显示来源标签（如「PC · Chrome · Windows」「Android · RMX5010」），一眼看出消息来自电脑还是手机。旧库自动补列，旧消息按对端显示。
- **对话空间样式（Web + Android）**：重新设计气泡与配色，自己用主题色、对端用中性色并保留尖角；附件卡片、来源标签、时间与删除按钮重新排布；Web 增加聊天区底色与触屏适配。
- **设备归并（服务端）**：设备记录改为按 IP 归并；带 `X-Device-Id` 的请求会吸收同 IP 的旧记录。同一台手机上的 App、浏览器、播放器、下载器、缩略图不再各算一台设备。
- **设备标识补齐（Android）**：下载（OkHttp）、系统下载器、ExoPlayer 播放/转码、Coil 缩略图全部携带 `X-Device-Id` / 设备名，设备管理不再出现「未知设备」等重复条目。
- **设备页在线状态（Android）**：设备列表用「● 在线」绿点加文字显示在线状态，离线显示最近活跃时间。
- **上传限速即时生效（Android）**：上传循环每片重新读取设置，开启/调整限速对正在进行的上传立即生效；多个文件并行时共享同一个总速率，不会出现「4 路 × 设定值」超速。
- **说明**：上传/下载默认仍不限速，8 MB/s 左右通常是 WiFi 频段或机械硬盘的物理上限，不是软件限速。
- **保险箱下载保存到下载目录（Android）**：保险箱里的单文件下载、批量下载、打包下载与「⋯ → 下载」现在保存到设置里选择的下载文件夹；未选择时保存到系统「下载/LinNasPro」。此前保存在应用私有目录，文件管理器里找不到。
- **保险箱删除提示（Android）**：删除确认框明确说明保险箱内容为永久删除、不会进入回收站。
- **保险箱长文件名加密修复（服务端）**：容器头部区由 512 字节放宽到 2048 字节。此前较长的中文 / 日文文件名会因「容器头过大」无法自动加密，导入后的文件一直停在明文状态并在每轮巡检时反复失败；旧容器仍可正常读取，改名时头部放不下会退回整文件重写。重启并解锁保险箱后，遗留的明文文件会自动补加密，无需重新导入。
- **保险箱中断残片防护（服务端）**：扩展名是 `.lvault` 但头部 magic 无效的文件属于旧版导入 / 加密被中断的截断残片（头部含密钥、从未写入，无法解密），自动加密现在只记录日志并保留原文件，不再把它误当明文二次加密成「合法但全是垃圾」的容器。
- **版本**：服务端 1.12.6；Web 1.5.1；Android 1.8.30（versionCode 39）。



- **ZIP 预览与安全解压（Web + 服务端）**：文件浏览的 `.zip` 行菜单新增「预览 / 解压」，可只读浏览归档内目录、文件名与大小并逐级进入；勾选文件或整个目录后解压到指定存储库目录，支持「解压到子文件夹」与同名文件自动改名 / 跳过 / 覆盖三种策略。
- **解压安全边界**：拒绝绝对路径、盘符、`..` 路径穿越与 Windows 设备名条目；跳过符号链接、加密条目与不支持的压缩算法；限制单次最多 20000 项、解压总量 20 GiB，并对超过 64 MiB 的条目检查压缩比（>200 跳过），写入时再次累计校验。每个文件先写 `.part` 再改名，失败 / 取消只清理半成品，任务失败时尝试移除本次创建的空子文件夹。
- **后台任务**：解压作为后台任务执行，弹窗内显示进度（文件数 / 字节数 / 当前文件），可取消；任务结束后自动刷新文件列表并展示被跳过的危险条目原因。当前仅支持 ZIP，TAR / GZIP 待后续评估。
- **对话空间（首期，Web + Android + 服务端）**：同一账号的浏览器与手机共享一个私人收件箱，可互发文字、图片与任意文件；消息持久化到独立 `space.db`，离线设备按 `seq` 游标补齐，附件保存在服务端 `space/files`，不混入普通存储目录。附件上传复用分块协议（16 MiB/片、断点续传、进度显示），可下载、可显式保存到指定存储库目录。单条文字 ≤4000 字、附件 ≤20 个；账号隔离复用登录身份，局域网开放模式归入 guest；未发送的孤立附件 24 小时后自动清理。
- **传输页速度位置（Android）**：上传 / 缓存 / 下载卡片的速度改到卡片左下角独立显示，不再挤在「上传中 42%」后面。
- **上传并发（Android）**：文件之间并行上传由 3 路提升到 4 路，并放宽 OkHttp 对同一服务器的并发连接上限（每主机 8 条），多文件上传更快；单文件分片仍串行以保证断点续传。
- **多选上传（Android）**：文件选择器改用系统文档选择器（ACTION_OPEN_DOCUMENT），支持一次勾选多个文件；部分文件管理器此前只允许单选。
- **备份目录与重复备份（服务端 + Android）**：备份目录、已备份指纹与扫描游标改为按账号保存在服务端（`backup_prefs.json`），重装 / 清数据后自动恢复，不再退回默认目录；上传前还会比对目标目录中同名同大小文件，即使本机记录丢失也不会重复备份。
- **设备管理去重（服务端 + Android）**：Android 新增稳定的 `X-Device-Id`（ANDROID_ID 摘要），服务端优先按设备 ID 归并；没有该头的旧客户端会把 App 版本号从 UA 中剔除后再归并，并把旧 ID 的别名 / 禁止状态迁移过来。升级 App、IP 或 UA 变化都不再新增一条设备。
- **传输不限速 + 可选上传限速（Android）**：上传、下载默认都不设速率上限；设置页新增「传输 → 上传限速」，可开关并填写具体 KB/s，仅在开启时按设定速率平滑发送，关闭即恢复满速。
- **保险箱导入多选（Android）**：从手机导入改用系统文档多选；从存储库导入改为在目录浏览器里逐个勾选文件，再点「导入所选」一次移入多个。
- **批量选择（Android）**：长按任一文件即进入多选模式，之后单击文件勾选/取消，底部操作条提供全选、操作与取消；「更多」菜单不再提供「批量选择…」。批量操作新增「移入保险箱」。

## 服务端 1.12.2 / Android 1.8.24（2026-11-29）

- **传输性能**：上传分片由 8 MiB 提升到 16 MiB（Android 读取服务端 `chunkSize`，旧版仍兼容，5 GB 文件往返次数减半）；服务端分片落盘使用 256 KiB 复用缓冲，Android 整次上传复用同一块内存缓冲减少 GC；Android 离线下载改为 2 路并行、读写缓冲 1 MiB；单个 ≥64 MiB 且无历史进度的文件再按 3 段 Range 并行下载（随机写同一 `.part`，失败/取消自动清理半成品）。
- **转码格式拖动**：avi/rmvb/flv 等需要转码的格式改为逻辑时间轴：续播或拖动超出已缓冲范围时，客户端带 `?t=` 让服务端从目标位置重新起转；进度条时长取 `/api/info` 的真实时长，进度、续播、跨设备同步都按完整视频时间记录，不再只能从头顺序播放。
- **转码加速**：启动时后台探测硬件编码器（NVENC → QSV → AMF），用 1 秒测试画面实际编码验证后再启用，全部不可用自动回退 libx264；转码前用 ffprobe 读取 `pix_fmt`，10/12-bit 与 4:2:2/4:4:4 源自动改用软件编码；`LINNAS_TRANSCODE_ENCODER=libx264` 可强制软件编码。探测结果与像素格式判断均按文件缓存。
- **播放性能**：ExoPlayer 接入 512 MB LRU 磁盘缓存（缓存键剔除 token，重新登录后仍命中）；开启解码器回退，硬解失败自动尝试其它解码器；缓冲参数改为 15s/45s，HTTP 连接/读取超时放宽到 15s/30s；跨设备续播改为播放器创建后再 seek，修复首次进入时远程进度可能不生效的问题。
- **Android 对齐服务端（P0）**：设置页「设备管理」升级为独立页面，支持查看别名 / 平台 / 在线状态，管理员可改名、禁止 / 解禁、踢下线与清空记录；非管理员只读，不再显示点击后才 403 的按钮。新增**告警中心**（未读数、生效中 / 已恢复、单条点击标记已读、全部已读）。新增**存储分析**只读页（占用概览、磁盘健康、大文件 Top、重复扫描进度与结果、巡检状态与历史、自动整理规则与作业），入口在「维护与索引」右上角。
- **Android 对齐服务端（P1）**：更多菜单新增「内容搜索（正文）」，命中文件展示片段并可直接打开；「收藏与最近」弹窗新增服务端同步的**继续观看**（按账号保存进度，显示已看时长 / 总时长）；维护页索引卡新增正文索引统计（完成 / 队列 / 跳过 / 失败）。
- **性能收尾（优化清单剩余项）**：上传会话常驻 `.part` 文件句柄，分片间不再反复 open/seek/close（出错与清理时关闭）；Android 上传队列改为文件之间最多 3 路并行（单文件分片仍串行以保证续传）。离线多段下载加入分段重试与完成位图，结束后校验总长度。转码 seek 片段也写入磁盘缓存，重复拖动到同一起点直接命中。播放出错自动兜底：原地重试 → 本地缓存转在线 → 强制转码，仍失败才报错。SQLite 补充存储分析索引（`size`、`(lib_id,size)`、`(lib_id,mod_time)`）。Web 文件浏览长列表按 200 项分批渲染、滚动到底自动追加，低配设备不再一次性创建上千行。Android 缩略图加载中 / 失败时显示类型占位图标。
- **版本**：服务端 1.12.2；Android 1.8.24（versionCode 33）；Web 1.5.0 不变。

## Web 1.5.0 / 服务端 1.12.1（2026-11-29）

- **存储空间页改版**：7 个页签共用统一工具栏（存储库筛选 / 刷新 / 导出 CSV），筛选与排序偏好写入 localStorage，下次进入沿用上次选择；加载中改为骨架屏，空态统一。
- **概览**：存储库卡片改为「名称 / 路径 + 使用率条 + 已用 / 总量 + 文件数 + 运行状态」，浏览 / 设置 / 移除收进 `···` 菜单，添加库卡片与库卡片同高；磁盘健康摘要最多展示 2 块盘。
- **趋势**：支持容量 / 文件数切换，每个存储库独立配色与图例，鼠标悬停可查看该点日期与数值。
- **大文件**：支持最小大小、文件类型、存储库筛选与按大小 / 时间 / 名称排序，显示筛选后的总量与占已用比例；新增勾选批量「移入回收站」（二次确认弹窗），并支持分页。
- **重复文件**：扫描支持最小大小与排除目录；扫描中显示进度百分比；每组可标记「保留」并一键勾选其余，批量清理前确认可节省空间，列表显示修改时间与完整路径。
- **巡检 / 自动整理**：巡检结果可定位到文件浏览或直接下载，并列出最近巡检历史（方式 / 库 / 变化 / 耗时）；自动整理的规则支持「试运行」快速查看命中数，规则可一键全部启用 / 停用，作业列表分页并可逐条撤销（需确认）；表格在窄屏自动转为卡片。
- **服务端 1.12.1（兼容增强）**：`/api/storage/large` 新增 `kind / minSizeMB / sort / order / offset` 参数并返回筛选后的 `total / totalSize`；重复扫描请求支持 `exclude` 目录前缀，排除目录不参与比对。
- **存储空间页修复**：磁盘健康此前传 `?lib=added` 被当成库 ID 返回 404，导致页签空白（服务端兼容 `added` 别名，前端改用 `libs`）；重复文件组字段与接口不一致（前端读 `count/items`，服务端返回 `files`），列表不显示文件、数量为空，现按接口结构渲染并补充文件名 / 路径 / 所属库 / 定位；巡检启动把参数放在 JSON 体而服务端只读查询串，点击无反应，服务端改为同时接受两种形式，并新增「首次建立签名基线」提示与基线计数；自动整理读取作业时用错键（`jobs` → `items`）导致页签打不开，保存 / 启停 / 执行 / 删除规则改用单条 POST/PUT/DELETE 与 `ruleId` 参数。
- **存储空间页二次修复**：磁盘健康摘要不再只显示前 2 块磁盘，改为全部展示并自动换行；重复文件行尾的「所属库 · 修改时间」改为省略号截断、操作按钮列加宽并右对齐，解决文字与按钮重叠。
- **概览 / 趋势补全**：概览新增空间构成（按类型的文件数占比）、运行概况（回收站 / 分享 / 设备 / 未读告警）、最近活动与告警列表；趋势新增当前容量、区间变化、近 7 天变化、快照点数统计与各存储库占用表（最新占用 / 文件数 / 变化 / 占比）。
- **版本**：Web 1.5.0；服务端 1.12.1；Android 1.8.23（versionCode 32）不变。

## 服务端 1.12.0 / Web 1.4.4 / Android 1.8.23（2026-11-29）

- **稳定性（C1）**：HTTP 服务增加 120s `IdleTimeout`，退出统一走 30s 优雅关闭；`linnas.log` 改为 10MB×3 自动轮转；新增全局 `recoverPanic`（记录堆栈并返回 500 JSON）；上传会话 24h 未活动自动回收、孤立 `*.part` 超过 7 天清理；维护任务增加 `wal_checkpoint(TRUNCATE)` + `PRAGMA optimize`。
- **传输性能（C2）**：`/ui/` 改为自定义处理器（内容哈希 ETag、`If-None-Match` 304、gzip、`Vary`、`nosniff`、显式 MIME、assets 长缓存 / index 不缓存）；缩略图生成加调度器（并发 2、同 key 单飞、失败缓存 5 分钟）；内容抽取 / 索引 / 对账 / 巡检接入后台 IO 限流（并发 2）。
- **安全与可观测（C3）**：所有响应的 `X-Request-ID` 与单行 JSON 访问日志；统一安全响应头（nosniff / SAMEORIGIN / Referrer-Policy / Permissions-Policy）；登录锁定持久化到 `lockouts.json`；`/api/health` 增加 `checks{index,ffmpeg,content,io}` 细分状态。
- **治理（C4）**：新增 `routes.go` 声明式路由表（126 条，含 public/user/admin 分类），`withToken` 白名单改为引用 `publicPaths`；`route_test.go` 校验路由唯一性、分类与鉴权白名单一致性，防止新增接口漏守卫。
- **修复**：Web 播放器浮窗仍不可见（`.pl__wrap--float` 的 `inset:auto !important` 覆盖内联 `left/top`，退回文档流静态位置）——改为非 important 的 `inset/right/bottom: auto`；音乐歌曲收藏图标由五角星改为心形（♥/♡）；App 内更新失败（服务端 exe 位于 `release/` 时 `releaseDir` 只找 `release/release`，`/api/app/version` 404）——新增 exe 同级目录候选并按是否含版本清单/APK 选取；保险箱面包屑识别不到箱内文件夹（路径拼接缺少分隔符，一级文件夹被拼成 `/va`）——统一 `/v/...` 虚拟路径与相对根路径互转。
- **Android（D）**：release 开启 `isShrinkResources`；Coil 增加 64MiB 磁盘图片缓存；主文件列表新增「移入保险箱」（确认后导入，未解锁时提示先解锁）。
- **Web 体验（1.4.4）**：选中多个文件后可整批拖到文件夹（此前只移动被拖动的那一个）；合集与播放器「选集」按名称**自然排序**（01/02/10 不再乱序跳集）；合集详情新增「从存储库添加」，直接勾选文件 / 文件夹加入；文件与文件夹行菜单新增**分享**，分享页新建链接也支持**单选文件**；手机连接页右列热点 / 提示卡片与左列按行等高对齐。
- **设备页（1.4.4）**：新增总数 / 在线 / 今日活跃 / 已禁止统计卡，支持搜索与在线 / App / 浏览器 / 已禁止筛选；管理员可重命名设备、禁止 / 解禁、踢下线（吊销该 IP 会话）；别名与黑名单持久化到 `devices.json`，重启不丢，被禁止设备调用接口直接 403。
- **版本**：服务端 1.12.0、Web 1.4.4、Android 1.8.23（versionCode 32）。

## 服务端 1.11.0 / Web 1.4.0 / Android 1.8.22（2026-11-29）

- **Web 键盘与多选（阶段 B1）**：新增 `useHotkeys` 组合式函数统一注册窗口快捷键。文件浏览支持 ↑↓ 移动光标、Home / End、PgUp / PgDn 翻页、Shift 扩选、空格预览、`u/n/r/v`、`Alt+←`；保险箱支持 ↑↓ / Enter / 空格 / Delete / Backspace / `u/n/m/l/e/d`；播放器新增 `j/l/k/f/p/n/b/[`/`]`；顶栏 `?` 打开快捷键帮助；所有对话框 Enter 确认 / Esc 取消；Ctrl / Shift 单击多选。新增 `lib/hotkeys.ts` 与 6 个键位映射单测。
- **Web / 服务端全文搜索（阶段 B2）**：`content` 表新增 `content_fts` 外部内容 FTS5 索引（trigram 分词 + 增删改触发器）；查询 ≥3 字符走 `MATCH`，<3 字符回退 `LIKE`；老库启动时自动 rebuild，结果与排序语义不变。
- **会话安全（阶段 B3）**：`sessions.json` 只落盘 token 的 SHA-256，内存以哈希为键；旧版明文 token 文件启动时自动迁移。
- **媒体库分批渲染（阶段 B4）**：媒体库网格每帧最多渲染 80 项，超过 200 项时卡片启用 `content-visibility:auto`，大库滚动更顺滑。
- **修复**：新建 / 空合集把空条目序列化成 `null` 导致合集页整页空白（服务端始终输出 `[]`，前端再做兼容）；文件 / 文件夹「加入合集」无反应；播放器浮窗不可见（持久化的位置 / 尺寸越界，加载、切换浮窗与窗口尺寸变化时夹紧到可视区）；保险箱面包屑跳转（统一去除首尾斜杠）；音乐播放器歌曲可**自选目标歌单**（新增选择器，支持新建歌单并加入）。
- **Android 修复**：画中画被拖到「取消」后不再后台继续播放；打开另一个视频时切换到新片，而不是继续播画中画里的旧片；新建 / 编辑用户的角色改为**分段选择器**，无需手动输入。
- **说明**：保险箱解锁会话（VMK）按安全设计只保存在服务端内存，服务端重启后需重新解锁；普通退出 / 重新登录不影响。
- **版本**：服务端 1.11.0、Web 1.4.0、Android 1.8.22（versionCode 31）。

## 服务端 1.10.0 / Web 1.3.0 / Android 1.8.21（2026-11-29）

- **媒体库「合集」**：可把任意文件 / 文件夹加入命名合集，在合集页集中连续观看；合集**按账号保存、多设备同步**（`DataDir/collections.json`，多用户隔离），任意登录角色（含只读 viewer）可管理自己的合集；解析合集媒体时**绕过「不在媒体库展示」**——合集是显式选择，优先级高于隐藏。服务端新增 `/api/collections` 系列（CRUD + 条目增删 + 媒体解析）；Web 新增合集页（卡片列表 / 详情 / 类型切换 / 播放全部 / 条目管理）与「加入合集」选择器；Android 新增 `CollectionsActivity`（设置页入口 + 文件顶栏「合集…」快捷入口），文件行「更多」与批量操作均可加入合集。
- **「不在媒体库展示」全端 UI**：存储库里可把文件 / 文件夹设为不在媒体库展示（服务端 `MediaHide` 早已支持，此前缺 UI）。隐藏后仍可在文件浏览 / 搜索中访问，只是不进媒体库。Web 浏览页行菜单可切换、列表与网格均显示 eye-off 徽标；Android 文件行「更多」菜单与批量操作可切换（仅管理员），列表与网格行角显示隐藏徽标。
- **Web 搜索界面优化**：文件名结果新增**列表 / 网格切换**（记忆在 `search.viewMode`），网格卡片与列表行均带**缩略图**与播放 / 收藏浮层；命中隐藏文件时仍能搜到（与服务端语义一致）。
- **Web 播放器浮窗**：播放器不再只有全屏——新增可**拖动、可缩放**的浮窗模式（记忆位置与尺寸），双击浮窗恢复全屏；同时保留浏览器原生画中画。
- **Android 画中画（小窗）增强**：PiP 改用**真实视频宽高比**构建参数（夹紧到系统允许区间），Android 12+ 开启自动进入与无缝缩放；按**返回键**播放中优先收进画中画小窗（可拖动 / 缩放）而非直接退出；离开页面（Home 键）时自动进入小窗继续播放。
- **Android 弹窗可滚动修复**：保险箱导入 / 信息等长列表弹窗此前内层 `ScrollView` 被外层 `Sheet` 拦截触摸、无法滑动，已改用 `NestedScrollView`，文件再多也能滚动。
- **版本**：服务端 1.10.0、Web 1.3.0、Android 1.8.21（versionCode 30）。

## 服务端 1.9.1 / Web 1.2.1 / Android 1.8.20（2026-11-29）

- **保险箱无缝衔接旧数据**：启动时自动探测「配置目录 / 各库根 / 库上一级（盘符根）/ DataDir」里的 `.linNasVault`，按**数据量**（而不是容器个数）接管真正装着旧数据的目录并写回配置，盘符根上的测试小容器不会再顶掉库内几 GB 的保险箱。
- **旧版密钥自动接管**：换到 LinNasPro 后数据目录变化会生成新口令配置，同一口令也解不开旧容器；现在解锁时若当前密钥解不开保险箱内的 `.lvault`，会在本机数据目录 / 各磁盘浅层自动寻找旧版 `vault.json`，用刚输入的口令逐个验证，能解开容器就接管（原配置备份为 `vault.json.bak`），旧保险箱用原密码即可直接打开。
- **存储库不再收录系统数据**：浏览、搜索、索引、打包下载统一隐藏 `.linNasVault`、`$RECYCLE.BIN`、`System Volume Information`、`Recovery`、`pagefile.sys`、`hiberfil.sys`、`swapfile.sys`、`desktop.ini`、`Thumbs.db` 等系统条目。
- **保险箱文件操作**：服务端新增 `POST /api/vault/rename|move|copy|info` 与 `GET /api/vault/zip`；重命名/移动/复制保持加密落盘，目录改名会自动重算内部容器 token，旧 v1 容器顺带补写加密显示名。
- **Web 保险箱**：文件点击改为站内播放 / 看图（复用 `PlayerModal`、`ImageViewer`，不再新开页面）；行菜单新增打开、普通下载、打包下载、重命名、移动到、复制到、详情、删除；支持把行拖到文件夹完成移动；存储库文件菜单新增「移入保险箱」。
- **Android 保险箱**：点击图片 / 视频改为查看；菜单新增普通下载、打包 ZIP 下载、重命名、移动、复制、详情、删除；支持长按拖动条目到文件夹；普通文件菜单新增「移入保险箱」。
- **保险箱缩略图修复**：加密视频改为通过临时回环 HTTP（支持 Range）喂给 ffmpeg，手机录像 `moov` 位于文件末尾时也能正常抽帧；仍然不在磁盘落明文。
- **版本**：服务端 1.9.1、Web 1.2.1、Android 1.8.20（versionCode 29）。

## 服务端 1.9.0 / Web 1.2.0 / Android 1.8.19（2026-11-29）

- **保险箱静态加密（阶段 A）**：保险箱文件改为 `.lvault` 容器落盘——AES-256-GCM、64KB 分块、512 字节头、AAD 绑定块索引；主密钥 VMK 随机生成并由 PBKDF2 派生的 KEK 包裹（信封加密），每个文件独立 CEK；磁盘文件名改为确定性 token，真实文件名加密存于容器头。改密码只重新包裹 VMK，不重写文件。
- **保险箱迁移**：新增 `POST /api/vault/migrate`，先 dry-run 统计旧明文 / 旧容器数量，再逐文件「写新容器 → 校验 → 删旧文件」；Web 保险箱页新增「加密」按钮，Android 保险箱页新增「加密现有文件」入口。旧明文文件在迁移前保持可读。
- **保险箱缩略图保密**：保险箱缩略图改为解密到内存后即时返回，不再写入 `thumbs/`；普通缩略图缓存改为按源文件哈希分目录，删除/移动/导入时清理，启动时清理旧版平铺缓存与 30 天未访问缓存。
- **文件夹搜索**：`GET /api/search` 新增 `type=file|dir|all`（默认 `file`）；Web 搜索页新增「文件夹」范围，「全部」同时返回文件与文件夹，目录行点击直接进入该文件夹。
- **修复大文件上传**：Android 对无法读取大小的 `content://` URI 改用 chunked 上传（`contentLength = -1`），修复 5GB 视频上传被 OkHttp 中止、服务端收不到文件的问题；同时保留页内进度显示。
- **版本**：服务端 1.9.0、Web 1.2.0、Android 1.8.19（versionCode 28）。

## Android 1.8.18（2026-11-29）

- **Android 1.8.18（versionCode 27）**：上传进度条不再每秒被重建/重置，选完文件自动切到「传输」页，上传记录即时可见。
- **保险箱**：图片 / 视频显示缩略图（`GET /api/vault/thumb`，`vt` 会话鉴权）；上传 / 下载改为页内进度条，且不再出现在普通传输页与操作日志中。
- **更新检查保证**：每次 Android 改动都会递增 `versionCode` 并运行 `release.ps1 -AndroidOnly` 产出 APK 与 `release/android-version.json`，App 内「检查更新」始终能发现新版本。

## 未发布（Web 管理端体验迭代，2026-11-29）

- **界面大小切换**：设置 → 常规新增「界面大小：紧凑 / 标准 / 大」，只影响当前浏览器并立即生效（`linnas_ui_size`），字号、按钮高度、侧栏与间距同步缩放。
- **总览美化**：新增品牌氛围区（运行状态、版本 / 存储库 / 在线设备胶囊 + 环形容量仪表）；KPI 改为带彩色图标章的 4×2 卡片，悬停上浮；卡片标题增加主题色竖条。
- **缩略图统一方块**：文件浏览与回收站列表的缩略图由 160px 长条改为 40/44px 正方形；回收站网格保持 1:1 方块。
- **媒体库分组**：折叠时固定保留一行文件预览（5 个文件 + 末尾「展开全部」磁贴），不再换行；折叠开关固定在组头最右侧。
- **Web 播放器选集**：新增右侧选集抽屉，范围取当前文件夹；媒体库未分组时取整个媒体库，分组时取该文件夹；支持缩略图、当前集高亮与点击切换。
- **音乐播放器**：左播放器卡改为垂直居中；新增自定义歌单（新建 / 删除 / 收藏、行内「＋加入歌单」、歌单内移除、歌单播放），数据保存在本机浏览器。
- **迷你播放器**：默认停靠右下角，支持拖动并记忆位置；补齐上一首 / 下一首。
- **隐私保险箱**：新增列表 / 网格切换（记忆在 `linnas_vault_view`），图片 / 视频显示方块缩略图；服务端新增 `GET /api/vault/thumb`（需解锁会话 `vt`）。
- **手机连接 / 远程访问**：两页改为双栏卡片布局；远程访问新增「开机自启」「托盘运行」「服务端口」可视化开关/输入（写入配置，托盘与端口重启后生效，自启立即生效）。
- **Android 播放页**：竖屏详情区按内容高度收缩，去掉选集上方大片空白；进度条左右留出 10dp，起始/结尾滑块不再被裁切。
- **修复添加服务器目录**：目录选择器把盘符对象误当字符串渲染（出现 JSON / `[object Object]`），现正确显示盘符、磁盘类型与可用空间，点击可进入。
- **修复下拉框样式**：存储空间、分享、搜索、用户管理等页面的下拉框外层重复描边/背景导致双重边框，现已统一为组件原生样式。
- **总览容量概览**：三段顺序调整为「非存储库占用 → 存储库占用 → 可用」；磁盘健康直接显示剩余可用空间。
- **存储趋势**：修复面积图首尾数值标签被裁切、总览趋势图过于扁平的问题。
- **存储空间重设计**：概览页新增顶部横幅图片与存储库卡片（容量进度、可用空间、文件数）；支持添加存储库（选择服务器目录 + 自定义库名）、重命名库显示名、移除存储库（仅取消注册，不删文件）。
- **音乐播放器**：升级为大唱片封面、居中曲目信息、格式/大小标签、大号主播放键与上一首/下一首、音量分区，右侧歌单布局同步拉通。
- **手机连接页**：右列补充连接提示卡片，修正左右栏高度失衡与右下空白。
- **Android 1.8.17（versionCode 26）**：发布新版本并提供 `release/android-version.json` 版本清单，App 内检查更新可正常发现新版本。
- **服务端 1.8.7**：构建改为 `-H windowsgui`，双击 exe 不再弹出 cmd 黑窗口；`release.ps1` 同时会自动生成 Android 版本清单。

## 未发布（与上游 LinNAS 共存隔离，2026-11-28）

> **破坏性变更**：默认端口、局域网发现标识与数据目录全部改值，目的是让 LinNasPro 能与上游 [LinNAS](https://github.com/LinTianzun/LinNAS) **同机、同网段并存**。完整规范与验收清单见 [docs/COEXISTENCE.md](docs/COEXISTENCE.md)。

- **端口**：HTTP 默认 `52700 → 52780`，局域网发现 UDP `52701 → 52781`（`server/config.go`、`server/pair.go`）。已部署实例的 `config.json` 里保存了端口，**升级后端口不变**；只有全新安装才用新默认值。
- **局域网发现**：mDNS 服务类型 `_linnas._tcp. → _linnaspro._tcp.`，探测魔数 `LINNAS_DISCOVER → LINNASPRO_DISCOVER`（服务端仍宽容应答旧魔数，但广播只用新魔数）。Android 端 `Discovery.kt` / `MdnsDiscovery.kt` 同步改值，**服务端与 App 需成对升级**，否则自动发现失效（手动输入 IP 仍可用）。
- **数据目录**：默认 `linnas-data/ → linnaspro-data/`，环境变量新增 `LINNASPRO_DATA`（优先），`LINNAS_DATA` 保留兜底；若 `linnaspro-data/` 不存在而旧 `linnas-data/` 存在则**自动沿用旧目录**，升级不会「数据丢失」。`scripts/linnas-state.ps1` 增加 `Resolve-LinnasDataDir`，备份 / 恢复脚本与 `server/datadir.go` 使用同一套解析规则。
- **图标**：托盘图标与 Android 启动图标重绘为**琥珀 `#F5A524` + 深墨 `#0B1220`** 的「双盘位机架」造型（六边形 / 圆角方块），与上游的蓝色圆形对勾图标一眼可分。托盘图标新增可复现生成器 `server/tools/genicons`（纯标准库，多尺寸 PNG 压缩 ICO）。
- **脚本修正**：`server/*.bat` 里被品牌改名误伤的 `LinNasProPro-server.exe` / `start-LinNasProPro.bat` / `LinNasProPro-autostart.vbs` 统一改回正确名字（此前一键启动会直接报「找不到 exe」，`.bat` 安装的自启项也与服务端自愈逻辑看的文件名不一致）；防火墙放行脚本**不再删除** `linNas` 规则——`netsh` 规则名不区分大小写，会误删上游 LinNAS 的规则。
- **测试**：新增 `server/coexistence_test.go`（断言端口 / 魔数 / mDNS 类型 / 数据目录名都不得等于上游值）与 `server/datadir_test.go`（环境变量优先级、全新安装、旧目录沿用、两者并存时优先新目录）。

## 未发布（Wave 0 重构止血，2026-11-28）

- **备份 / 恢复**：应用状态清单改为单一来源 `scripts/linnas-state.ps1`，备份范围补齐会话、告警、巡检历史、播放进度、自动整理规则 / 作业 / 日志与运行日志；备份格式升到 v2，恢复脚本兼容 v1 旧备份。
- **安全**：审计日志不再记录 `token` 等凭据参数；`X-Forwarded-For` 仅信任来自本机的代理；全局访问口令改为常量时间比较；非管理员角色的 API 访问改为白名单默认拒绝（新增未登记接口不再自动放行），`user` 角色不再能修改媒体库展示隐藏设置。
- **Web 管理端**：媒体库与全局搜索的下载直链改用带鉴权的 `rawDownloadUrl()`；修复流地址在已有查询串时重复拼 `?` 导致多用户模式下 `token` 失效的问题；顺带修复播放器全屏与两处未使用声明的类型检查错误。
- **稳定性 / 文档**：`config.json` 改为临时文件 + fsync + rename 原子写并收紧为 0600；上传能力描述改为实际提供的「偏移校验 + 声明大小核对」；对齐 RELEASING / ROADMAP_BACKLOG 等文档的版本快照。
- **Web 管理端体验改造（对齐原版 + 13 项反馈）**：新增自研下拉框 `LnSelect`（浮层 / 外点关闭 / ESC / ↑↓Enter / 选中打勾）替换全部 11 处原生 `select`；总览改为 8 项 KPI + 12 列栅格，存储容量概览改为**每库三色堆叠条**（存储库占用 / 非存储库占用 / 可用，>90% 告警色）并新增增长趋势 sparkline（近 14 点 + 较上周）、磁盘健康摘要与「查看全部 → 操作日志」；告警改为**已读即消失**（前端按 `acked` 过滤，不影响 Android 端）；文件浏览列表模式补 160px 缩略图（网格 420px），工具栏重排为「类型筛选 → 排序 → 升降序 → 视图 → 全选」并新增**全选 / 半选**（含 Ctrl+A 与「已选 n/N」）；媒体库新增**按文件夹分组**（组头可折叠、收起显示 +N）、卡片 hover「打开所在文件夹」、音频卡单击直接播放；音乐页按原版重构为**双栏**（左播放器卡含三态循环 / 睡眠 / 音量，右播放列表含筛选 / 收藏 / 播放中高亮并自动滚动），新增模块级单例 `audioEngine` 让音频走内嵌卡而非全屏弹窗，`/music` 下隐藏迷你播放器；回收站重做为**列表 / 网格双视图**（选择记忆在 `linnas_trash_view`）；手机连接新增**移动热点卡**（不支持 / 运行中 / 未开三态，运行中给出 Wi-Fi 二维码与已连台数）；操作日志新增**分页器**（页码 / 跳页 / 每页 50·100·200）。
- **设备名称（跨端）**：`GET /api/devices` 新增 `name` 字段——`server/devices.go` 读取请求头 `X-Device-Name`（trim、截断 80 字符）随请求更新；Android 客户端 OkHttp 增加拦截器统一设置 `User-Agent: LinNasPro-Android/<版本> (<机型>; Android <版本>)`（新增 `DeviceUserAgent` 纯函数与 4 例 JVM 单测）；Web 设备管理按「上报名 > App UA > 浏览器 · 系统」优先级显示友好名称，原始 UA 保留在行 `title`。**需装新 APK 后生效**。顺带修复设备列表字段大小写不匹配导致显示空白的问题。

## Windows 服务端

| 版本 | 日期 | 主要变更 |
|---|---|---|
| 1.8.6 | 2026-11-28 | **品牌改名 LinNasPro**：产品名 LinNAS → LinNasPro——服务端默认显示名、托盘、配对页、分享页、WebDAV realm、热点默认 SSID 与密码前缀全部改新名；二进制与产物改名 `linNasPro-server.exe` / `linNasPro-<版本>-*.apk`（应用内更新扫描新前缀并兼容旧 `linnas-` 产物）；启动 / 停止 / 安装 / 卸载自启 / 防火墙放行 bat 全部改名，防火墙规则改名 `LinNasPro`（放行脚本自动删除旧 `linNas` 规则）；开机自启脚本改名 `linNasPro-autostart.vbs`，启动时自动迁移 / 清理改名前的 `linNas-autostart.vbs`（自愈逻辑同步把指向旧 exe 的目标改写为当前 exe）；内嵌 Web UI 与 `web/` 管理端品牌同步（`build:embed` 已刷新 `server/ui/dist`）；`module linNas` → `linNasPro`。**数据零迁移**：数据目录 `linnas-data`、`.linNasVault`/`.linNasTrash`、`linnas.log`、全部 `LINNAS_*` 环境变量、mDNS 类型 `_linnas._tcp.`、UDP 魔数 `LINNAS_DISCOVER`、配对 scheme `linnas://`、浏览器 localStorage 键均保持不变——存储库 / 索引 / 账号 / 分享 / 会话无缝沿用。**升级**：同机先退出旧实例再启动（端口占用已有弹窗指引），防火墙跑一次新放行脚本，确认后手动删旧 exe；删除过时的 `server/linNas-server.exe.sha256` 残留产物。新增 `autostartMigrateLegacy` 与 `TestAutostartMigrateLegacyAt`、`TestFindAPKAcceptsNewAndLegacyPrefix` 单测 |
| 1.8.5 | 2026-11-27 | **跨设备播放进度**：新增 `GET/POST /api/playback`、`GET /api/playback/recent`，按账号保存到 `DataDir/playback.json`（进度 <3s 或距结尾 <3s 自动清除；viewer 也可读写自己的进度）；Web 播放器与 Android 客户端在同一账号下互相续播（Web 每 10s / Android 每 15s 及暂停、结束时回写）；**分享链接增强**：创建时可设**下载次数上限**与**单次链接**（下载 1 次即失效），达到上限后链接自动失效并返回 403（`X-Downloads-Remaining` 告知剩余）；分享管理支持**勾选批量撤销**（`DELETE /api/shares?ids=a,b,c`）与**访问统计**（访问次数 / 最近访问 / IP / 下载次数与剩余），分享页显示剩余下载次数；**手机端侧边栏**：顶栏新增**汉堡菜单按钮**，窄屏（<900px）侧栏改为**左侧滑入抽屉**（半透明遮罩、点击条目/遮罩/ESC 自动收起、切到宽屏自动复位），宽屏仍常驻；新增 `server/playback_test.go`、`server/share_enhance_test.go` |
| 1.8.4 | 2026-11-27 | **开机自启修正与自愈**：启动文件夹脚本里写的是 `VBS` 内绝对路径，exe 改名（`linNasPro.exe` → `linNasPro-server.exe`）后重开机仍拉起**旧版 1.7.0**；现在服务启动时检测脚本指向并**自动改写为当前 exe**（`autostartHeal`，日志记录「原指向旧版本 X，已更新为 Y」），`GET /api/autostart` 新增 `target` / `stale` 便于排查；托盘/静默启动时端口被旧实例占用改为**弹窗提示**（含先退出旧 LinNasPro 的指引）而不是无声退出；新增 `server/autostart_test.go` |
| 1.8.3 | 2026-11-27 | **添加存储库支持自动创建路径**：`POST /api/libs` 对不存在的绝对路径改为 `os.MkdirAll` 自动创建（非绝对路径/文件路径仍拒绝）；新增 `POST /api/fs/mkdir` 按电脑绝对路径创建目录（自动补建缺失父目录、拒绝盘符根，仅管理员可用）；手机连接页热点**名称/密码输入框美化**（纵向布局、圆角输入框、聚焦高亮）；音乐播放器**睡眠倒计时徽标移到播放器右上角**（悬浮显示不挤压控制按钮） |
| 1.8.2 | 2026-11-27 | **播放器与登录体验**：音乐播放键左侧改为**三态播放模式**（列表播放 ⥁ / 单曲循环 ⥂ / 随机播放 ⤨，点击循环切换并记忆，移除右侧重复/随机按钮）；**睡眠定时显示剩余时间**（按钮旁 `🌙 mm:ss` 倒计时每秒刷新，菜单支持 15/30/45/60 分钟与**自定义 1–600 分钟**、关闭定时）；**侧栏存储库行高修复**（`.lib-list` 不再被 flex 压缩，行高 ≥40px，选中/悬停竖条贯穿整行，消除内部滚动条与裁切）；**登录会话持久化**（`sessions.json` 保存会话，服务重启后无需重新登录，停机时间不计入闲置超时；吊销/退出/删用户即时失效） |
| 1.8.1 | 2026-11-27 | **界面与体验改进**：存储空间「磁盘健康」增加容量进度条并改用**卷容量**（`GET /api/disks/health` 新增 `totalGB` / `freeGB`，修复同一物理盘上多个分区都显示整盘容量的问题）；**双击 exe 即可启动**（自动隐藏控制台窗口、自动打开浏览器、驻留托盘，`LINNAS_QUIET=1` 可强制安静启动，日志写入 `linnas-data/linnas.log`，从已有终端启动仍保留窗口）；图片预览新增**上一张 / 下一张**（同组图片播放列表 + 左右方向键，非视频时隐藏倍速/画中画）；音乐播放器**记住音量**（本机保存），新增均衡器律动、睡眠定时、静音、收藏筛选与扩展名徽标；新增**服务器自定义名称**（设置页可改，替代默认 LinNasPro/IP，作用于标题栏、品牌与扫码说明，`serverName` 存 `config.json`）；移除总览「规划中」占位卡（相关功能均已交付）；侧边栏存储库选中态改为左侧竖条，不再被圆角挤压 |
| 1.8.0 | 2026-11-27 | **总览页与侧栏分组重构**（新增 `GET /api/overview`：容量 / 内容 / 系统状态 / 近期活动 / 快捷入口 / 规划中，共六项 KPI 与五张卡片；侧栏按媒体 / 存储 / 设备与网络 / 分享与管理分组，主区全宽消除宽屏左侧死区；启动与登录后默认落地总览页）；**存储空间分析增强（批次 1）**：新增 `GET /api/storage/trend` 增长趋势（7/30/90 天 SVG 面积图，总览含迷你 sparkline 与「较上周」）、`GET /api/disks/health` 磁盘健康（Windows `Get-PhysicalDisk`/`Get-Volume`，5 分钟缓存，非 Windows 返回 supported:false）、空间告警阈值 `spaceWarnPercent`/`spaceCriticalPercent`（默认 10/3，设置页可改）与告警已读（`GET /api/alerts`、`POST /api/alerts/ack`，总览「全部已读」）；**存储空间分析增强（批次 2）**：新增**校验巡检**——`quick`（大小 + 首尾 64KB 抽样的 SHA-256）与 `deep`（全文件 SHA-256，约 20MB/s 限速）两种模式，单飞可取消、只报告不修改，`POST /api/storage/patrol/{start,cancel}`、`GET /api/storage/patrol/{status,last}`；存储空间页新增「巡检」页签（进度、取消、内容已变化 / 文件缺失 / 读取失败三组结果、上次巡检摘要）；**磁盘健康按存储库过滤**（`GET /api/disks/health?lib=`，只显示承载所选存储库的磁盘）；**内容搜索（批次 3）**：新增正文索引与内容搜索——`GET /api/search/content`（按文件聚合命中片段、前后 40 字并在前端高亮，`lib` 可按库过滤）与 `GET /api/content/status`（队列 / 运行 / 完成 / 跳过 / 失败统计）；支持 `.txt .md .log .csv .json .xml .html .htm .srt .ass .vtt` 直读与 `.docx .xlsx .pptx` 文本抽取（**PDF 暂未索引**），单文件 ≤2MB、文本截断 1MB、UTF-8 优先 / GB18030 兜底；索引扫描或对账完成后后台增量抽取（并发 2、300ms 软超时、可取消）；搜索页新增「文件名 / 内容 / 全部」范围切换、内容命中片段与索引状态提示；**磁盘健康默认只显示承载已添加存储库的磁盘**（`lib=all` 才返回全部磁盘，下拉可选「已添加的存储库 / 各库 / 全部磁盘」）；**自动整理（批次 4）**：新增整理规则（`GET/POST/PUT/DELETE /api/organize/rules`，按库内路径前缀 / 扩展名 / 名称包含 / 类型 / 大小 / 天数匹配，动作可指定目标目录并按扩展名 / 类型 / 年月分组），`POST /api/organize/preview` 只读预览命中文件与目标冲突（移动 / 复制前预览前 50 条），`POST /api/organize/run` 单飞执行（单次上限 5000，跨库 / 只读库 / 保险箱 / 回收站 / 排除目录自动跳过，同名目标自动加序号，逐条写入 `DataDir/organize/journal-<jobID>.jsonl` 并可 `POST /api/organize/undo` 整体撤销回搬，`GET /api/organize/jobs` 列最近 50 个作业）；存储空间页新增「自动整理」页签（规则列表 / 编辑抽屉 / 预览 / 执行确认 / 作业历史与撤销），全部接口仅管理员可用，不删除任何文件 |
| 1.7.0 | 2026-11-25 | 媒体索引**增量更新**（移动/复制/重命名/删除/上传/回收站/保险箱/WebDAV 后只更新受影响子树）与**定时自动对账**（`indexRefreshSeconds`，发现资源管理器等外部改动）；登录防爆破（连续失败锁定并返回 429）；活跃会话查看/吊销；回收站保留天数与转码缓存上限自动清理；文件夹 Zip 打包下载；网络唤醒（WoL）；在线音乐播放器；**存储空间分析**（概览 / 大文件 Top N / 重复文件候选，人工确认后移入回收站）；**媒体库排除**（标记路径不在媒体库展示，仍可浏览/搜索/访问）；媒体库自动加载全部（无需手动「加载更多」）、回收站缩略图、「不在媒体库展示」图标与徽标即时反馈 |
| 1.6.0 | 2026-11-25 | 新增 **WebDAV**（`/dav/<库ID>/`，继承账号/口令/只读）；上传并发加固（会话锁、偏移校验、冲突检测、失败回滚）；索引按库事务化替换（失败保留旧索引）；数据备份/恢复脚本（SHA-256 校验）；Go 测试 / `-race` / vet / 构建与 Android debug 构建接入 GitHub Actions |
| 1.5.0 | 2026-11-25 | **Tailscale 远程访问**入口（读取并展示可访问地址，管理 `tailscale serve`）；托盘后台运行与开机自启 |
| 1.4.0 | 2026-11-25 | 安全：多用户与角色（admin/user/viewer）、空闲自动锁定、分享链接（可设密码/有效期）、操作日志、登录会话 |
| 1.3.0 | 2026-11-24 | 文件/文件夹详情与 ffprobe 媒体信息；字幕列表与转 WebVTT；按（文件, 清晰度）缓存转码；可编辑路径；播放列表 / 倍速 / 画中画 / 全屏；媒体库按文件夹分组 |
| 1.2.0 | 2026-11-24 | 效率与传输：类型筛选 / 升降序、快捷键、底部状态栏与目录总大小、跨库拖拽、移动/复制/删除进度条 |
| 1.1.1 | 2026-11-24 | Web UI「手机连接」二维码弹窗；Android 扫码页锁竖屏 |
| 1.1.0 | 2026-11-24 | mDNS 广播 + UDP 52701 发现 + 二维码配对，连接免手输 IP |
| 1.0.0 / 0.9.x | 2026-11-24 | 播放体验包（旋转/手势/续播/字幕/画中画）；稳定性加固（崩溃落盘 `crash.txt` + `CrashActivity`） |
| 0.2.0 – 0.9.0 | 2026-11-24 | 服务端核心：文件 API + Range 206 流式播放、分块上传 + 断点续传、媒体库索引、缩略图、ffmpeg 按需转码、保险箱、回收站、开机自启、跨库浏览等（逐版本详见 PLAN.md） |

## Web 管理端

| 版本 | 日期 | 主要变更 |
|---|---|---|
| 1.1.0 | 2026-11-29 | **对齐原版 + 13 项体验改造**：新增自研下拉框 `LnSelect`（浮层 / 外点关闭 / ESC / ↑↓Enter / 选中打勾）替换全部 11 处原生 `select`；总览扩到 **8 项 KPI** 并改 12 列栅格，存储容量概览改为**每库三色堆叠条**（存储库占用 / 非存储库占用 / 可用，>90% 告警色），新增增长趋势 sparkline（近 14 点 + 较上周）、磁盘健康摘要与「查看全部 → 操作日志」，告警改为**已读即消失**；文件浏览列表模式补 160px 缩略图（网格 420px），工具栏重排为「类型筛选 → 排序 → 升降序 → 视图 → 全选」，新增**全选 / 半选**（含 Ctrl+A 与「已选 n/N」），类型筛选补「文件夹」「其他」；媒体库新增**按文件夹分组**（组头折叠、收起显示 +N）、卡片 hover「打开所在文件夹」、音频卡单击直接播放；音乐页重构为**双栏**（左播放器卡含三态循环 / 睡眠 / 音量与 eq 律动，右播放列表含筛选 / 收藏 / 播放中高亮并自动滚动），新增模块级单例 `audioEngine` 让音频走内嵌卡而非全屏弹窗、`/music` 下隐藏迷你播放器；回收站重做为**列表 / 网格双视图**（选择记忆在 `linnas_trash_view`）；手机连接新增**移动热点卡**（不支持 / 运行中 / 未开三态，运行中给出 Wi-Fi 二维码与已连台数）；操作日志新增**分页器**（页码 / 跳页 / 每页 50·100·200）；设备管理按「上报名 > App UA > 浏览器 · 系统」显示友好名称并修复字段大小写不匹配导致的空白。配套新增 `docs/WEB_MODERNIZATION_PLAN.md`。Vitest **42 例**通过（新增 `deviceName` 8 例）、`vue-tsc + Vite` 构建通过 |
| 1.0.0 | 2026-11-28 | **切换新版 UI（P5）**：Vue 3 重构版正式替换旧版内嵌 UI——`npm run build:embed` 产物输出到 `server/ui/dist`（Vite base=/ui/，修正资源路径），重新编译 exe 后生效；`/ui/` 缓存策略上线（assets 内容哈希 immutable 长缓存、index.html no-cache 即发即生效）；CI 新增 web-build 任务（Vitest 单测 + vue-tsc 类型检查 + Vite 构建 + 产物上传）；e2e 冒烟 `scripts/e2e/smoke.mjs` 适配新 UI（页面加载与路由守卫 / 健康信息 / 主题 token / 静态资源 4 场景）；旧版原生 JS UI 退役，源码保留在 git 历史。 |
| 0.5.0 | 2026-11-27 | **管理与分析全量(P4,14 视图全部到位)**:**总览仪表盘**(六项 KPI、存储库容量条、类型统计、近期活动、空间/索引告警与一键已读、快捷入口);**存储空间分析**(概览、增长趋势 SVG 面积图 7/30/90 天、磁盘健康表格、大文件 TopN + 移入回收站、重复文件扫描与分组展示、校验巡检 快速/深度 进度与结果、自动整理规则编辑器 + 预览 + 执行 + 整体撤销 + 作业历史);**设备管理**(平台识别/清空记录);**远程访问**(Tailscale 状态/HTTPS 分享开关/局域网地址复制);**手机连接**(配对二维码 + 地址复制);**操作日志**(动作筛选/关键词/加载更多);**系统设置**(服务器名称/访问口令/闲置锁定/回收站保留/转码缓存/索引对账间隔/告警阈值/网络唤醒主机管理/维护清理/系统信息,内嵌**用户管理**:创建/改角色/停用/删除/重置密码);**活跃会话**(查看/吊销)。至此新版 Web 管理端与旧版功能对齐,进入 P5 切换阶段。 |
| 0.4.0 | 2026-11-27 | **音乐 / 回收站 / 保险箱 / 分享（P3）**：**音乐页**（曲目列表、收藏筛选、三态循环 列表 / 单曲 / 随机、睡眠定时 15~90 分钟到点自动暂停、播放全部与双击播放）；**迷你播放器**（播放器可最小化为左下角悬浮条，继续播放并可展开回来）；**回收站**（按库筛选、图片 / 视频缩略图、恢复到原位置、彻底删除与清空均需确认）；**隐私保险箱**（首次创建密码 → 解锁 → 浏览 / 上传 / 新建文件夹 / 删除 / 导出回存储库 / 修改密码 / 手动上锁；会话令牌本地保存、过期自动要求重解锁）；**分享链接管理**（创建时可设访问密码 / 有效期 / 下载次数上限 / 单次链接、一键复制链接、访问与下载统计、单个撤销与勾选批量撤销）。 |
| 0.3.0 | 2026-11-27 | **媒体库与播放（P2）**：**媒体库**（视频 / 图片 / 音频三态、按库筛选、最新 / 名称 / 大小排序、分页加载、缩略图网格）；**视频播放器**（播放列表自动连播、断点续播——本地与服务端进度取较新、外挂字幕加载与循环切换、0.75~3× 倍速、画中画、全屏、键盘快捷键：空格 / ←→ / ↑↓ / M / N / P / Esc；老格式由服务端 `/api/stream` 按需转码）；**音频播放形态**（旋转唱片）；**图片浏览器**（全屏查看、← / → 切换、滚轮缩放、双击放大、拖拽平移、下载）；**全局搜索**（文件名 / 正文 / 全部三种范围 + 按库筛选，正文命中片段高亮与展开收起，Ctrl+K 全局唤起）；文件浏览与搜索结果中的媒体点击直接进播放器 / 看图。 |
| 0.2.0 | 2026-11-27 | **文件浏览全功能（P1）**：列表 / 网格双模式（网格图片与视频显示服务端缩略图）、面包屑导航、名称 / 大小 / 时间升降序与类型筛选、新建文件夹 / 重命名 / 删除（确认后进回收站）、移动 / 复制到目标目录（先选库再逐级浏览）、**条目拖拽到文件夹或面包屑即移动**、多选批量操作栏（移动 / 复制 / 打包下载 / 删除）、单文件下载与多选 / 整目录 **Zip 流式打包下载**、条目详情；**分块上传管理器**：5 MiB 分块、3 并发、暂停 / 恢复 / 取消、失败只重传当前块并指数退避、断点续传、上传中心面板与悬浮球；**整窗拖入上传**；服务器目录选择器与**添加存储库**（管理员）。旧版内嵌 UI 不受影响。 |
| 0.1.0 | 2026-11-27 | **重构启动（P0 地基）**：新版管理端以 Vue 3 + Vite + TypeScript 在 `web/` 全新开发，设计 token 与 Android 端同源（墨蓝 / 墨绿 / 琥珀 / 青瓷 / 云白 / 暖沙六主题 + 跟随系统，扁平无阴影、4px 间距节奏）；登录页支持多用户账号密码与单用户访问口令双模式；hash 路由骨架（14 视图）、应用壳（顶栏连接状态 / 用户菜单 / 主题菜单、分组侧栏、移动端抽屉、锁屏罩层）；API 客户端改走 `X-Token` 头（不再把令牌放进 URL）。开发期 `npm run dev` 经代理对接运行中的服务端，旧版内嵌 UI 不受任何影响；功能视图将在 P1~P4 逐个迁移，达到对齐后一次性切换。 |

## Android 客户端

| 版本（versionCode） | 日期 | 主要变更 |
|---|---|---|
| 1.8.16 (25) · 现代化进行中 | 2026-11-28 | **渐进式现代化（Phase A/B，不改变现有功能）**：Phase A 抽取纯 Kotlin 状态机并配 JVM 单测——连接流程 `ConnectionStateMachine`、文件 Tab 路径 `BrowsePathState`、媒体文件夹 `MediaFolderState`、传输行装配 `UploadRows`、设置页 `SettingsState`、底部 Tab `TabState`；Phase B 落地 Jetpack Compose——六主题显式映射 `LinNasComposeTheme`（可 JVM 单测）+ `LinNasTheme`（运行时解析当前 XML 主题属性），WolActivity 重写为首个 Compose 试点。A3a 引入首个 `ViewModel` + `StateFlow`（`MainViewModel`），底部 Tab 切换、页面可见性与上传按钮显隐统一由状态驱动（行为不变）。相关单测共新增 35 例（全工程 103 例）。 |
| 1.8.16 (25) | 2026-11-28 | **品牌改名 LinNasPro + 包名迁移**：桌面名、登录页、顶栏、设置、崩溃页等显示文案改 LinNasPro；包名 `com.linnas.app` → `com.linnaspro.app`（namespace / applicationId / 三处 source set 目录 / proguard keep 规则同步）——**需卸载重装一次**：重新登录、重新录入指纹，下载目录等本地设置重置（旧 `Download/linNas` 已下载文件不丢，新版本写入 `Download/linNasPro`）；主题族改名 `Theme.LinNasPro*`；更新包缓存改名 `linnaspro-update-*.apk`。**兼容不变**：SharedPreferences 键、生物识别 Keystore alias、mDNS 类型、UDP 魔数与配对 scheme 未变——旧版 App 仍可连接新服务端，建议先用旧 App 验证迁移再换装 |
| 1.8.15 (24) | 2026-11-27 | 选集独立滚动区完善：无选集（单集视频）时 episodeArea 收起，详情区拿回整屏空间；有选集时上下分栏，滑动选集只动下方列表，标题与简介保持不动 |
| 1.8.14 (23) | 2026-11-27 | 选集改为独立滚动区：选集列表从详情 ScrollView 中移出为同级 episodeArea（
v_episodes 0dp + weight=1 + 自身滚动），滑动选集只动选集列表，上方标题与简介不再跟着上移、不会被视频盖住 |
| 1.8.13 (22) | 2026-11-27 | 修复竖屏详情页选集列表只能显示前 5 集、划不动：超过 5 集时列表改为固定高度（最多占屏高 55%）并可自身滚动，打开时自动对齐正在播放的一集；
v_episodes 不再依赖外层 ScrollView 撑开 |
| 1.8.12 (21) | 2026-11-27 | 修复与体验：保险箱解锁后密码弹层自动关闭；指纹凭据与保险箱密码按服务器分开保存（换服务器先密码、换回原服务器指纹可用）；视频镜像翻转生效；媒体文件夹模式选集只取当前文件夹、切换类型回根目录；竖屏选集可滚动并高亮播放中 |
| 1.8.11 (20) | 2026-11-27 | 添加存储库增强：「手动输入路径」现会**在服务端自动创建不存在的目录**（含多级父目录）后再进入；新增**「新建文件夹」**入口，可在当前浏览位置下直接创建目录并刷新；对应服务端新增 `POST /api/fs/mkdir`（仅管理员） |
| 1.8.10 (19) | 2026-11-27 | 修复两个「装了新版仍未生效」的问题：①图库 GIF 只显示第一帧——`AnimatedImageDrawable` 需显式 `start()`，现设无限循环并启动；②添加存储库弹层内目录过多时整块被撑高于屏幕，导致底部「手动输入路径 / 添加为存储库」按钮被挤出屏幕，现限制内容区最高占屏 58%、超出内部滚动，按钮常驻可见 |
| 1.8.9 (18) | 2026-11-27 | 服务器信息改为「名称 + IP」同时展示（不再用名称替换 IP）：设置页「当前服务器」行主标题显示服务端自定义名称（无名称时退回地址），下方单独一行小字显示 `host:port`；登录页服务器栏允许两行、长名称不截断；局域网发现列表仍显示「名 · ip」，连接后名称自动带入。 |
| 1.8.8 (17) | 2026-11-27 | 支持服务端自定义显示名替代 IP 展示：新增 `LinNasProClient.serverName()` 读 `/api/health` 的 `name`，按 baseUrl 缓存，设置页「服务器」行与登录页服务器栏显示「自定义名 · host」（无名字退化为 host），局域网发现选中时一并缓存其广播名；图库支持 GIF 动图（原 Coil 只显示首帧，改为按文件名/URL 判定后取字节解码：Android 9+ 用 `ImageDecoder` 动画 Drawable，旧版本退回 `Movie` 逐帧绘制，缩放/双击/翻页/保存/分享不变）；添加存储库的「手动输入路径」兜底入口由裸 `AlertDialog` 改为统一 `Sheet`（回车即进入），该页弹层全部统一 |
| 1.8.7 (16) | 2026-11-27 | 修复应用内更新下载后装成上个版本：更新包按版本号命名（不再复用同名缓存）、打开安装器前用 `PackageManager.getPackageArchiveInfo` 校验包名与 `versionCode`（不符则删包提示「安装包版本不符」并可再次检查）、安装完成清理旧包、未知来源授权返回后自动继续安装；修复退出登录后指纹登录报「还没有保存登录信息」：本地用 Keystore 加密保存账号密码，退出只清 token 不清身份与凭据，指纹通过后先试旧会话、失效则用保存的账号密码换取新 token；新增应用内图片浏览器 `ImageActivity`（ViewPager2 左右切换、双指 1x–5x 缩放与双击放大、保存到下载目录/分享/详情），媒体页、文件页与离线缓存点图均改用内置浏览器；添加存储库改为单个弹层逐级浏览（面包屑 + 返回上级 + 「就选这个目录」，版本号丢弃过期回调整体重建列表，消除闪烁与「选完没后续」） |
| 1.8.6 (15) | 2026-11-27 | 登录页指纹入口不再因「升级前未保存过加密会话」而消失（开启生物识别即显示，未登录时为引导态）；修复指纹验证通过却退回登录页——进入前先 client.authMe() 校验会话，过期清会话提示重登、网络故障保留会话只提示重试；「切换服务器」改统一 Sheet，支持手动输入与局域网自动扫描（UDP 广播 + mDNS + 网段扫描）；保险箱去掉「启用指纹」勾选，密码解锁一次自动记住、之后进保险箱直接弹指纹（全局 5 分钟免密），仅修改保险箱密码或在设置里关闭生物识别时清除；修复设备管理设备图标不可见（半透明圆底 layer-list alpha 未生效导致与图标同色隐形），设备图标改实心镂空并按 Android / 桌面 / 命令行 / 未知区分 |
| 1.8.5 (14) | 2026-11-26 | 播放器「更多」重做 3×2 图标网格、横屏改右侧滑出、修复进度条遮挡、倍速/字幕/错误面板统一玻璃样式；青瓷与云白换序（旧选择自动迁移）；设备管理按平台区分 PC/Android；设置页图标去重；新增「生物识别」开关，保险箱支持指纹解锁与 5 分钟免密（新建后直接进入）；登录输入框去除自动填充黄色高亮；存储库管理显示容量；分段/勾选选中态重做 |
| 1.8.4 (13) | 2026-11-26 | 修复应用内更新下载后不拉起安装器（Android 16：补 REQUEST_INSTALL_PACKAGES、未知来源授权引导 + 一次性自动重试、安装包 PK 头校验），版本检查页新增「浏览器打开更新页」与下载直链复制；登录页美化（品牌区 + 圆角卡片 + 指纹主按钮 + 描边输入框），会话加密持久化 + 旧版迁移，App 重启/更新后不再重复登录、支持指纹一键进入/自动登录；播放器「更多」面板改玻璃渐变更透明；「月白」与「云白」过近，改「青瓷」浅绿灰；回收站/保险箱/分享/用户/会话/网络唤醒/存储库/操作日志/维护 全部弹窗统一 Sheet | 新增浅色主题「月白」（原「纯黑」）；播放页 B 站式重做——横屏右下角倍速/字幕/选集与分辨率标签、选集面板半透明且可关闭、三点菜单深色半透明三段式（图标行/定时关闭/自动连播·循环·镜像翻转）、竖屏简介可收起；二级弹窗统一重做（系统信息/设备管理/手动地址/改口令/添加存储库/详情/重命名/删除/目录选择）；传输页支持删除已下载与已缓存内容（含本地文件与 SAF 副本）；传输效率优化（共享连接池、256KB 缓冲、写盘缓冲） |
| 1.8.2 (11) | 2026-11-26 | 传输中心提速；播放器更多菜单与横屏右侧选集；二级页视觉重做 |
| 1.8.1 (10) | 2026-11-26 | 真机反馈修复与体验打磨：媒体双模式、横屏播放、主题色块、面包屑、底部菜单、缓存下载、备份去重 |
| 1.8.0 (9) | 2026-11-26 | 统一传输中心（下载 / ZIP 前台 `TransferService`，暂停·继续·重试·取消，SAF 自选下载目录）；文件多选与批量删除/移动/复制/打包/离线缓存；生物识别（保险箱指纹解锁、生物登录；API 28+ BiometricPrompt，Keystore AES/GCM）；版本检查（App / 服务端版本，`GET /api/app/version`、`GET /api/app/apk`）；收藏 / 最近访问 / 搜索历史与类型·大小·时间筛选；播放器 B 站式重做（竖屏详情 + 选集抽屉、横屏手势、倍速、字幕轨、睡眠定时）；媒体库按文件夹分组；设置页重排；`DESIGN.md` 设计规范与视觉打磨 |
| 1.7.0 (8) | 2026-11-26 | 对齐服务端 v1.7.0：活跃会话页、用户管理页、维护页、网络唤醒页、存储库管理页、Zip 打包下载、保险箱增强、登录 429 倒计时 |
| 1.5.0 (7) | 2026-11-25 | 播放器重做、设置页分区卡片、6 套主题、浅色模式；备份 / 下载位置可选 |
| 1.4.0 (6) | 2026-11-25 | 多用户登录、分享链接、回收站、离线缓存、画中画、操作日志、播放列表连播 |
| 1.3.0 | 2026-11-24 | 详情统计、可编辑路径、播放增强（播放列表 / 字幕 / 倍速 / 画中画） |
| 1.1.x | 2026-11-24 | mDNS / UDP / 扫码三路发现与配对（1.1.1 扫码页锁竖屏） |
| 1.0.0 / 0.9.x | 2026-11-24 | 播放体验包与崩溃加固（见服务端同名里程碑） |
| 0.2.0 – 0.9.0 | 2026-11-24 | 从核心连接 / 浏览 / 上传 / 播放，到主题 / 排序 / 磁盘、搜索 / 移动复制、保险箱、传输进度、加库与保险箱导入导出 |

> 未单独列出的中间小版本与逐项改动见 [PLAN.md](PLAN.md) 对应里程碑（M1–M13）。
## 服务端 2.0.4 / Web 2.5.65 / Android 2.4.91：触摸目标命中区扩大 · e2e 收尾修复（2026-12-19）

- **Web 2.5.65**：按 WEB_UI_AUDIT_2026-12-18 §三#6 扩大触摸目标命中区——`.combo__back/.combo__more/.combo__seg button/.combo__cat/.combo__recent/.crow__rm`、`.med__seg/.med__hoverctl/.med__imgtools/.med__sub-delay-btns/.med__rate-menu/.med__listnew/.mgroup__chip/.mcard__folder/.mcard__dl/.mcard__info/.mgroup__open/.med__barop`、`.media__back`、`.nowbar__btn` 等加 `::after{inset:-8px}`（或收紧）命中区，桌面 ≥36px / 移动 ≥44px，优先 persistent 筛选与视图切换按钮；新增 `storageHitArea.test.ts`（`hitSize` 36/44、`HIT_MOBILE_BREAKPOINT=900`）。修复 `combo-drill-rows.spec.ts` 两行溢出：l2 `.combo__cat`/`.combo__seg button` 高 30px、`::after` 改 `inset:-3px -8px`（垂直 3px 不再溢出）；e2e 用例与实现同步。
- **Android 2.4.91（versionCode 302）**：新增 `TouchTargetGuardTest.kt` + `touch-target-baseline.txt`（按 docs/ANDROID_UI_DESIGN.md:110 要求可点 ≥48dp / 图标 48 / 行 56）；e2e 收尾相关 UI 调整同步。
- **版本与发版**：服务端 **2.0.4**、Web **2.5.65**、Android **2.4.91（versionCode 302）**；`npm run build:embed` → `release.ps1 -ServerOnly` 产出 `release/linNasPro-server-2.0.4-windows-amd64.exe`（PE GUI）与 `.sha256`；`release.ps1 -AndroidOnly` 产出 `release/linNasPro-2.4.91-release.apk` 与 `android-version.json`。
- **测试**：`go test ./...` 全绿、`go vet ./...` 通过；Web Vitest **115 文件 / 845 例**、`npm run build` + `build:embed` 通过（vue-tsc）；Web e2e 全绿（combo-drill-rows 3 / media 组 16 / browse 21 / combo 20 / qa-independent-fixes 7 / overview+devices+pair+remote+search+settings+storage+tasks+vault 60 / 门禁组 90 / 收尾组 54 = 271+ 例）；Android `:app:testDebugUnitTest` 全绿。
## 服务端 2.0.3 / Web 2.5.64 / Android 2.4.90：PROJECT_REVIEW_2026-12-14 审查修复三端收口 · 画质增强 T08/T09 · 高级滤镜 · 媒体库播放器 · 字幕重叠归一化（2026-12-18）
