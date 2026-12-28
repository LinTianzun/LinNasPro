> **已完成（2026-12-29，服务端 2.0.83 发版）：保险箱导入导出健壮性与大量文件性能加固** —— 单文件 / 目录导出先写隐藏临时文件（目录）并核对字节数、Sync 后原子改名，失败或崩溃不留下半截正式文件、不误删已有同名目标；导出显示名清洗路径分隔符与非法结尾，同目录同名冲突自动改名；导入导出全局互斥，同名目录导入仅在目标为源目录子集（复制中断半成品）时续写且冲突旧文件先改名保留，否则使用 `目录 (1)` 不合并用户已有目录；大任务逐项完成改为 2 秒节流落盘（>200 项），后台导出复校只读与目标目录，暂停状态加锁消除竞态，同批导入即时更新去重表。新增 `server/vault_transfer_safety_test.go`，全量 `go vet` / `go test ./...` 通过；Web 2.5.137 / Android 2.4.162 不变。

> **已完成（2026-12-29，服务端 2.0.82 / Web 2.5.137 / Android 2.4.162 vc373 发版）：对话空间支持压缩包与 APK + 修复 Android APK / 打包下载失败 + 忽略 LinNasProMax 目录** —— Android `DownloadMime` 统一 MIME 映射（APK/ZIP/RAR/7Z 等）；`TransferService` 在 SAF 创建文档失败时按通用 MIME 重试并回退应用私有目录，修复点击 APK 下载与批量打包下载立即失败；对话空间附件下载改走 `TransferService`，输入区新增压缩包 / 安装包快捷入口；Web 明确提示支持压缩包与 APK；服务端在列表 / 索引 / 打包 / 读写 / 上传 / 删除 / 下载票据中忽略 `.linNasMaxTrash` 与 `.linNasSpace`。新增服务端与 Android 单测，全量验证通过。

> **已完成（2026-12-25，服务端 2.0.81 发版）：服务端全面核对（安全守卫 / 并发取消 / 持久化 / 性能细节）** —— 补齐 `/api/ls` 回收站目录、`/api/media/doc` 与 EPUB 图片、收藏新增、合集封面、公开分享目录与回退封面、外置工具激活的隐藏路径守卫；修复 ZIP 打包并发闸门失效与取消通道重复关闭 panic；文档 / 播放进度增加延迟落盘定时器避免丢尾；用户 / 会话 / 分享 / 收集箱 / 保险箱 / 设备 / 设置 / 告警等元数据统一原子写盘；回收站支持接近系统上限的超长文件名往返；修正多处目录缓存失效与边界条件。新增三组回归测试，`go vet` 与全量测试通过；Web 2.5.136 / Android 2.4.161 不变。

> **已完成（2026-12-25，Android 2.4.161 vc372 发版）：Android 逐页核对修复与异常反馈打磨** —— 通知中心补齐 `/search`、`/browse`、`/settings` 深链跳转（分别到搜索页、文件页、系统设置页）并对刷新加令牌防旧响应覆盖；`ServerFavorites.toggle` 失败返回 `null`，文件详情 / 图片查看器 / 搜索结果 / 文件页菜单 / 收藏夹取消收藏统一提示失败，不再伪装成功；图片查看器快速翻页时 EXIF、库信息、收藏态与详情弹层按当前页校验防止串图，收藏态改读服务端并兼容离线回退；合集与收藏夹列表 / 详情、封面选择、加入合集选择器读取失败不再伪装成空态，保留已有数据并提示加载失败，切换请求加令牌防串页；文件详情收藏态对齐服务端。全量验证：Android 1323 项单测、`lintDebug` 通过；版本递增并发布 2.4.161 APK。

> **已完成（2026-12-24，服务端 2.0.80 / Web 2.5.136 / Android 2.4.160 vc371 发版）：全项目逐页核对与细节修复** —— Web 修复 4 处体验问题：反馈通道未就绪文案去掉过时的 Token 配置提示；小说阅读器目录倒序偏好持久化（`linnas.doc.tocDesc.v1`），切书不再重置；书单管理切换 / 新建书单时清空候选搜索词，避免上一书单搜索残留过滤新书单候选，搜索框补 `type=search` 与 `aria-label`；上传收集箱入库接口返回 `errors` 全部失败时给出失败数量提示，撤销入库后条目消失自动关闭详情弹窗。修正回收站 E2E 夹具「今天」在凌晨跨午夜落到昨天的问题；本轮无 Android 代码改动。全量验证：Web lint / 142 文件 1096 项 / build、Go vet / 全量测试、Android 单测 / lintDebug、Playwright 330 项全部通过；版本递增并发布 2.0.80。

> **已完成（2026-12-24，服务端 2.0.79 / Web 2.5.135 / Android 2.4.160 vc371 发版）：更新失败重试 + 触控目标与大字号适配 + 大库索引基准** —— Android 检查更新错误态新增重试按钮；反馈分类胶囊与后台间隔胶囊最小高度提升至 48dp，间隔选项改 `FlowRow` 自动换行；服务端新增 `index_bench_test.go` 覆盖 5000 文件全量 staging 与单文件增量更新基准；同时核对 Android 历史更新日志、Web GitHub Release 链接与 CI 的 Roborazzi / lint / Playwright / secrets 发布门禁均已就绪。

> **已完成（2026-12-24，服务端 2.0.78 / Web 2.5.135 / Android 2.4.159 vc370 发版）：反馈历史 + Web 流式落盘 + lint 基线清理** —— 服务端 `feedback_history.json` 与 `GET /api/feedback/history`，Web / Android 反馈页新增「我的反馈」（#编号 · 分类 · 平台 · 日期，点击打开 Issue，提交后自动刷新）；Web `pickUpdateFileSink` + `ServerUpdateDownloadSession` 流式写入端（File System Access API，边收边写盘，SHA-256 通过后 commit，失败/取消 abort，暂停续传沿用写入端，200/416 重置写入位置，不支持时回退 Blob）；Android 清理 227 条未使用字符串资源与 `vc_resume_expired`，`lint-baseline.xml` 407 → 182，`LintGateTest` 上限同步下调。

> **已完成（2026-12-24，Android 2.4.158 vc369 发版）：修复反馈入口报错** —— `FeedbackActivity` 此前未写入 `AndroidManifest.xml`，从「我的 → 反馈与建议」进入会触发 `ActivityNotFoundException`；现补充清单注册（`Theme.LinNasPro.Child`、`adjustResize`、`configChanges`），并在 `FeedbackAndTicketGuardTest` 新增「反馈页必须在清单中注册」守卫；服务端 2.0.77 / Web 2.5.134 不变。

> **已完成（2026-12-24，服务端 2.0.77 / Web 2.5.134 / Android 2.4.157 vc368 发版）：更新体验增强（二批）** —— Android 更新包断点续传（`.part` + Range 206 追加 / 200 重下 / 416 清分片重下，暂停 / 继续 / 取消，页面销毁保留断点；抽出 `UpdateDownloader.kt` 与 `UpdateDownloadController.kt`，修复下载速度未调用 `SpeedMeter.update` 一直显示 `—`）；Android 后台更新检查设置（总开关 / 6·12·24·72 小时 / 仅 Wi-Fi / 通知开关，`UpdateSettingsStore` 持久化、Worker 按配置重排，修复 `Prefs.init` 晚于 `schedule`）；Web 更新历史与上次结果（最多 20 条持久化记录，检查 / 下载 / 应用 / 回滚 / 清理含失败原因，`ok=false` 按失败处理）与下载内存优化（`lib/sha256.ts` 增量摘要 + 分块 Blob 直接拼装，去掉整包合并拷贝）。

> **已完成（2026-12-24，服务端 2.0.76 / Web 2.5.133 / Android 2.4.156 vc367 发版）：更新签名默认生效 + 升级失败自动回滚 + 灰度分批发布 + Android EPUB 内嵌图片 + CI 门禁 + 修复更新助手不执行** —— 更新助手脚本改为 UTF-8 with BOM 写入（无 BOM 时 Windows PowerShell 5.1 按 ANSI 解码、中文字节吞换行导致语法错误静默退出，这是 apply 后 exe 未替换的根因；另加 `CREATE_NO_WINDOW | CREATE_NEW_PROCESS_GROUP` 进程创建参数、`Replace-File` 重试与异常拉起）；发布脚本从签名私钥推导公钥并内置进 exe（`updateBuiltinPubkey`，环境变量可覆盖），`signupdate -pubkey` 仅供脚本取公钥；更新助手重启后轮询 `/api/health` 与期望版本号 45 秒，失败自动恢复 `.bak` 并写入自动回滚标记；GitHub Release 正文 `<!-- rollout: N -->` 控制正式通道灰度比例（稳定分桶、`beta` 全量、`LINNAS_UPDATE_ROLLOUT_FORCE=1` 强制）；Android EPUB 请求 `assets=1`，滚动与横竖分页模式渲染 `[[img:id]]` 为自适应图片块（`LinNasProClient.getBytes` 带 `X-Token` + `BitmapFactory` 解码 + LRU 缓存，主题化占位/失败态），听书跳过图片段；`ci.yml` 补 `-H windowsgui` 与 `:app:lintDebug`，`release.yml` 支持签名/反馈 secrets 注入并清理临时私钥；完成隔离实例真实自更新回归（GitHub 源经本地模拟 API：版本检测 → 验签 apply → 2.0.76 健康检查 → 回滚 → 2.0.75 旧版健康检查）。

> **已完成（2026-12-24，服务端 2.0.74 / Web 2.5.133 / Android 2.4.155 vc366 发版）：更新体验增强、更新安全治理、GitHub 权限引导与 Android lint 清理** —— 服务端新增抢先通道 `channel=beta`、Ed25519 可选验签（`LINNAS_UPDATE_PUBKEY` / `LINNAS_UPDATE_SIGNING_KEY`）、单段 Range 下载代理、管理员接口 `POST /api/app/server/apply|rollback|cleanup`（PowerShell 助手：退出托盘 → 备份 `.bak` → 替换 exe → 原参数重启；回滚恢复上一版本；每个 release 目录保留最新 2 个版本）；Web 新增可暂停/继续/取消的断点续传下载会话（Range 206 / 服务端忽略 Range 自动重下 / 断线重试 2 次 / SHA-256 合并校验）、应用到服务端并重启、回滚、清理旧包、抢先版、签名展示、权限引导与后台更新检查 + 顶栏徽标；Android 新增 APK 签名证书 SHA-256 核对（不一致拦截删除）、WorkManager 每 12 小时后台检查 + 单版本去重通知（打开检查更新页清除）、权限引导与仓库设置入口；修复 Web 暂停被当作取消清空断点、清理成功提示被刷新清空两处问题；Android 清掉剩余 6 条 `PluralsCandidate` 误报、转换 21 处 primitive state 并重算 `lint-baseline.xml`（414 → 407，`LintGateTest.BASELINE_CEILING` 下调到 407）。Go / Web / Android 全量验证与发版通过；发版包签名保持可选，未配置公钥时为 unsigned（SHA-256 + TLS）。

> **已完成（2026-12-24，服务端 2.0.73 / Web 2.5.132 / Android 2.4.154 vc365 发版）：检查更新（本地优先 + GitHub Release 回退）** —— 服务端新增 `/api/app/server-version`、`/api/app/server`，`/api/app/version` 与 `/api/app/apk` 本地 `release/` 优先、缺失或较旧时回退 GitHub Release 并代理下载资产（元数据缓存 10 分钟、失败 45 秒，带 Token 遇 401/403/404 自动匿名重试，错误中文降级且不回显 Token/响应正文）；Web「系统设置 → 系统信息」新增检查更新面板（来源徽章、更新日志、流式下载进度与取消、浏览器本地 SHA-256 校验通过才保存）；Android 检查更新展示本地 / GitHub 来源、手动检查绕缓存、GitHub 回退缺 `versionCode` 时按语义版本名比较并保留防降级校验；中英文文案同步。Go 全量测试与 vet、Web Vitest 140 文件 1084 项 / ESLint / `build:embed` / Playwright settings 12 项、Android 全量单测与 lintDebug 通过，服务端 2.0.73 与 Android 2.4.154 APK 已产出。注意：私有仓库 + 现有反馈 Token 无 Contents 读权限时 GitHub 回退会给出提示，需要增权或公开仓库（或配置 `LINNAS_UPDATE_TOKEN`）。

> **已完成（2026-12-24，服务端 2.0.72 / Web 2.5.131 / Android 2.4.153 vc364 发版）：反馈通道开箱即用（发布包内置配置）+ 只读仓库展示 + README Android 截图** —— `release.ps1 -ServerOnly` 自动从本机运行期 `config.json`（或 `LINNAS_FEEDBACK_BUILD_CONFIG` / `LINNAS_FEEDBACK_REPO`+`LINNAS_FEEDBACK_TOKEN`）读取反馈仓库与 Token，经 `-ldflags -X` 注入服务端 exe（Token 做 XOR+hex 混淆，源码/普通构建不含配置，不在脚本或日志打印）；运行期优先级环境变量 > config.json > 发布包内置，安装发布包后登录即可反馈。服务端对已生效的仓库与 Token 均拒绝接口改写/清空（409）；Web「系统设置 → 反馈与建议」只读显示仓库与通道状态，删除 Token 输入框、清除按钮与保存配置按钮，管理员下方直接提交反馈；Android 反馈页就绪卡展示当前仓库并同步中英文未就绪文案。README 新增 Android 客户端图集与反馈功能说明并整体润色。Go/Web/Android 测试、lint、构建与发布通过。

> **已完成（2026-12-24，服务端 2.0.71 / Web 2.5.130 / Android 2.4.152 vc363 发版）：用户反馈细节修复（固定仓库 + 提交按钮可点）** —— Web 设置页 GitHub 仓库保存后置灰锁死，Token 为环境变量时输入框与清除按钮禁用；服务端 `POST /api/settings` 在反馈仓库已生效时拒绝改写（409，含清空），更换需改 `config.json` 或 `LINNAS_FEEDBACK_REPO`；Web `FeedbackForm` 与 Android `FeedbackScreen` 不再用字数校验禁用提交按钮，通道就绪即可点击并在点击后给出具体校验提示（Web 底部实时提示缺少的字数，输入后清除旧错误条）；补 Playwright 可点校验 / 仓库置灰断言与 Go 409 回归测试，三端测试与构建通过。

> **已完成（2026-12-24，服务端 2.0.70 / Web 2.5.129 / Android 2.4.151 vc362 发版）：用户反馈 → GitHub Issues（双端入口 + 服务端代理）** —— 服务端新增 `feedback.go`：`GET /api/feedback/status` 与 `POST /api/feedback` 校验分类 / 标题 / 描述 / 联系方式 / 诊断信息，按账号限流（15 秒 1 条、每小时 10 条），经 GitHub REST API 创建 `[用户反馈][分类]` Issue；仓库与 Token 支持环境变量 `LINNAS_FEEDBACK_REPO` / `LINNAS_FEEDBACK_TOKEN` 优先于 config，仓库规范化接受 `owner/repo` / URL / `.git` / SSH，Token 不回显且错误信息不泄露响应体；settings 支持管理员配置、留空保持与清除（非法仓库预校验不部分写入）；所有登录角色（含 viewer）可提交。Web 顶栏图标与用户菜单新增「反馈与建议」弹窗（自动附带诊断信息、成功展示 Issue 链接），系统设置新增独立「反馈与建议」页（管理员配置 + 所有角色提交，接入保存条与 Ctrl+S）；Android「我的 → 关于」新增反馈入口与 Compose 页面（主题化分类胶囊、字数计数、诊断开关、成功 Issue 链接与再写一条）。Go 全量测试与 vet、Web lint + 139 文件 1081 单测 + `build:embed` + feedback e2e、Android 全量单测与 lintDebug 通过，服务端 exe 与 Android release APK 已产出。

> **已完成（2026-12-24，服务端 2.0.69 / Web 2.5.128 / Android 2.4.150 vc361 发版）：书单管理 / 导出导入 / EPUB 内嵌图片 + Android lint 告警清理** —— Web `DocShelfModal` 新增内嵌「管理书单」（新建 / 重命名 / 删除 / 加移出文档，候选来自全量文档）与底栏导出 JSON / Markdown / 导入合并（`docExport.ts` + `docSavedSync.applyImportedSaved`）；Android 新增 `DocSavedExport.kt` 与书架顶栏导出按钮（JSON + Markdown 经 FileProvider 系统分享）；服务端 `doc_epub_images.go` 支持 EPUB `<img>` 占位与 `GET /api/media/doc/asset`（ETag 304、类型 / 大小 / 张数限制、拒绝 SVG / 外链 / 穿越），`assets=1` 可选输出，Web `DocReader` 渲染 `<figure>` 且听书跳过图片；Android 清理 142 个未用资源 + 162 条 `PluralsCandidate`（本轮 97 + 旧基线 65）并把 37 处 `mutableStateOf` 改为 primitive state，`lint-baseline.xml` 486 → 414 并同步下调 `LintGateTest` 上限。

> **已完成（2026-12-24，服务端 2.0.68 / Web 2.5.127 / Android 2.4.149 vc360 发版）：全项目核对——Web 小说书架跨设备闭环 + Android lint 门禁修复 + 细节修正** —— Web `DocShelfModal` 打开时改为分页拉取全量文档（上限 5000，与 Android 书架一致，不再只看到媒体库当前页）并按 `at` LWW 合并 `/api/doc/progress` 云端进度（最多保留 200 条、离线静默回退），跨设备「继续阅读 / 在读统计 / 书单过滤」打开书架即生效，新增 101 本分页 + Android 进度合并 e2e 门禁；Android 修复 `:app:lintDebug` 的 7 个 Error（`DocReaderActivity.dispatchKeyEvent` 受限 API 显式抑制、`LiveVideoFilters` 两处 `@OptIn(UnstableApi::class)`、`novel_zone_tap_desc` / `settings_throttle_playback_hint` 增加 `formatted="false"` 消除 StringFormatInvalid/Count），lint 0 errors / 300 warnings；`SpaceFilesModel.formatFileSize` 改 `Locale.US` 与 Web 口径一致；Web `doc-reader.spec.ts` 听书桩 `onend` 等待 120→800ms 消除全量并行 e2e 偶发假红。Go vet + 全量测试、Web lint + 1075 单测 + build:embed、Android 全量单测 + lintDebug 通过，`verifyRoborazzi` 未改界面无需重录。

> **已完成（2026-12-24，服务端 2.0.67 / Web 2.5.126 / Android 2.4.148 vc359 发版）：视频播放手感 + 小说阅读体验增强（目录搜索/正倒序、外观扩展、听书进阶）** —— Web 视频舞台新增长按 2× 临时倍速（吞掉误触 click）、`J/L` ±10 秒与 `< / >` 调倍速，快捷键与长按逻辑抽到 `useMediaVideoBoost.ts`（`MediaView.vue` 1495 行守住守卫），新增真实 `webm` 夹具与 e2e；Web 阅读器目录支持搜索与正序/倒序、外观新增段距/版心并持久化（`docToc.ts` / `docAppearance.ts` + 单测）、听书新增上一段/下一段与定时关闭；Android 目录 `NovelLogic.tocRows` 支持搜索/倒序并在 `NovelTocSheet` 接入搜索框、计数与排序胶囊；Android 外观四子面板扩展字号/行距/页边距快捷档、字距、首行缩进、两端对齐、阅读常亮、主题预览卡与恢复默认；Android 听书新增语速预设、15/30/60 分钟定时关闭倒计时与朗读自动跟随（新偏好同步 `NovelStore` 读写与中英文案）。全量单测 / e2e / 构建与发版通过。

> **已完成（2026-12-24，服务端 2.0.66 / Web 2.5.125 / Android 2.4.147 vc358 发版）：十套主题对比度审计 + P2 阅读体验 / 性能 / 平板适配 / 格式评估** —— 浅色主题主色 mono `#286C5C` / lilac `#6050E2` / blush `#A93D55` 统一收口到 `design/tokens.json` 并重生成三端 token，64 个 `novel_*` 颜色迁入生成器（保留 Web 移动端命中区 `@media` 块），同步 Web `ui.ts` / `TopBar.vue` 与服务端分享页主题色；Android 小说入口卡徽章、`NovelDrawerPanel`、播放器 `MoreStateCard` 对比度修复，`ContrastTest` 新增浅色小说 / 播放器配对守卫，新增 23 张浅色主题 Roborazzi 截图基线（共 71 张 Windows 基线）；Web 新增 `docReadAssist.ts`（浏览器 `speechSynthesis` 听书：分段 / 句切分 / 暂停继续 / 变速变声 / 跨页跨章高亮续读，自动滚动按像素/秒推进并支持手动暂停）与 14 例单测 + e2e；超大文档分页改为 Worker 只回传 `refs` + `chapterParas`、主线程惰性生成页正文，页长 1200–12000 字 / 目标 1200 页 / 硬上限 2000 页（超出标记 `truncated` 并提示）；Android 书架按宽度 3–6 列、平板横屏横排自动双页、正文 / 控件 / 抽屉宽屏限宽居中；新增 `docs/DOC_FORMATS_EVALUATION_2026-12-24.md` 评估 EPUB 内嵌图 / MOBI / AZW3 / 书单导出。全量验证与发版构建通过。
> **已完成（2026-12-24，服务端 2.0.65 / Web 2.5.124 / Android 2.4.146 vc357 发版）：书签与书单跨设备同步 + Web e2e 门禁** —— 服务端新增 `GET/POST /api/doc/saved`（`doc_saved.json` 原子持久化 + 延迟落盘定时器；书签条目 `at` / 书单整单 `updatedAt` 的 LWW + 删除墓碑 + 上限与路径校验）；Web `DocReader` / `DocShelfModal` 接入 `docSavedSync`（打开合并 / 600ms 防抖回推 / 墓碑 / 离线静默降级，修复删空后旧键复活）；Android `NovelSavedSync` + `NovelStore` 墓碑与 `updatedAt`、`DocReaderActivity` / `NovelShelfActivity` 自动同步、按 `pct` 跳转 Web 书签；Web 补齐 `doc-saved-sync` e2e 与 CI 门禁，加 `noCache` 修复目录 / 合集 / 文档拉取被 1.2 秒缓存挡住的刷新与同步，复制前强制刷新 overview 空间校验，修复音乐切视频被异步 `popstate` 关掉新播放器；更新过时 QA e2e 断言，全量 Playwright 通过。Go vet + test、Web lint / 单测 / 构建内嵌、Android 全量单测与 release 构建全部通过。
> **已完成（2026-12-24，服务端 2.0.64 / Web 2.5.123 / Android 2.4.145 vc356 发版）：Android 小说入口 / 书架跟随十套主题 + P3 工程收尾** —— `novelColors()` 改由 `LocalLinNasColors` 派生，媒体文档页小说入口卡、书架页、书单与底部抽屉随 `ThemeStore` 十套深浅主题切换（封面插画渐变与打开书籍后的四套阅读主题保持不变）；Web 新增 `docPaging.ts` 纯函数与 `docPaging.worker.ts`，分章 / 分页 / 段落预计算移入 Worker，切文档与卸载终止旧任务、不支持或失败回退主线程同步分页，云端续读在分页就绪后恢复，补 6 例单测；Windows Roborazzi 基线重录 43 张并通过 `:app:verifyRoborazziDebug`（Linux 基线待 Linux / CI 重录）；历史未提交改动按版本归档并打 tag。Android 全量单测与 release、Web lint + 135 文件 1040 单测 + 构建与内嵌、Go vet + 全量测试全部通过。
> **已完成（2026-12-24，服务端 2.0.63 / Web 2.5.122 / Android 2.4.144 vc355 发版）：Android 阅读器 P2 细节、性能与工程清理** —— 横排分页接入双页布局（按屏翻页、同章右页不重复标题、跳转/进度/书签按实际页映射、奇偶页与末页单页兼容）；滚动模式章首「上一章」入口并与列表下标偏移对齐；分页长按按落点段落加书签（窗口边界 + 按列过滤左右页与邻页）；听书接入 TTS `onRangeStart` 记录实际朗读字符位置，暂停原字符续播、±15 秒按字符偏移×语速跨段跨章跳转；新增 `DocPageCache`（LRU 2，按 vpath/大小/修改时间/字数/章节数失效）缓存章节/分页/页起始段落；同步说明改为已支持跨设备同步；媒体文档页小说入口藏书数与书架分页拉取全部文档（上限 5000）；Web lint 清零。Android 全量单测与 release、Web 全量单测与构建、Go 全量测试与 vet 全部通过。剩余 P3：Roborazzi Linux 截图基线重录。
> **已完成（2026-12-24，服务端 2.0.62 / Web 2.5.121 / Android 2.4.143 vc354 发版）：跨设备阅读进度同步 + Web 小说阅读空间与多书签** —— 服务端新增账号级 `GET/POST /api/doc/progress`（`doc_progress.json` 原子持久化、按 `at` last-write-wins、路径 / pct / mode / platform 校验、每账号 1000 条）；Web 文档阅读器并行拉取并合并云端进度、900ms 合并回写、Android 章内页号按 pct 换算全文页码；媒体库文档工具栏新增「小说阅读空间」独立书架弹窗（继续阅读卡、统计、搜索 / 筛选 / 排序、书单筛选、进度网格）；书签升级为多书签 v3（同文档多页、固定锚点、兼容迁移 v2 / v1、侧栏跳页 / 跨文档定位）；Android 新增阅读进度同步接口、`NovelStore` last-write-wins 合并与重置 / Pct 占位语义、`NovelLogic.pageForPercent` 与 Pct 恢复、阅读器 / 书架自动同步；补齐 Go / Web / Android 回归单测。下一轮 P2：Android 双页设置接入新分页器、听书精确时段、分页长按书签落点、滚动模式章首「上一章」、大书分页缓存。

> **已完成（2026-12-24，服务端 2.0.61 / Web 2.5.120 / Android 2.4.142 vc353 发版）：全项目核对与文档阅读修复** —— Web 修复书单详情点某本「移出」误删当前打开文档（改为按行路径移出）、续读页码按阅读进度/书签/书单时间戳取最新（旧数据兼容原优先级）、切换文档前立即落盘旧进度避免 400ms 防抖窗口丢数据；Android 修复旧版书签迁移后删除会“复活”、重置阅读进度被旧版时间戳顶回「继续阅读」、「最近加入」改按入库时间、书单「读全部」用完整藏书且进入书单清空搜索词、阅读加载失败走统一错误文案层、顶部续读胶囊改真实本机保存状态、操作抽屉跨设备同步改说明文案、替换弃用 `LocalLifecycleOwner`；新增 Web 与 Android 回归单测；服务端重新嵌入 Web UI。审计报告见 `docs/PROJECT_AUDIT_2026-12-24.md`。
> **已完成（2026-12-23，服务端 2.0.57 / Web 2.5.117 发版）：Web 媒体库视频播放器视觉重做** —— 对照 6 张参考图重做视频播放界面：顶栏居中片名 + 右侧图标操作、深色影院舞台 + 左上标签/片名/副信息 + 中央播放暂停钮、底部白色控制台与重排后的单行控制条（新增后退/前进 10 秒、队列开关）；右侧播放列表可收起并铺满舞台，列表保持 32px 单行紧凑行；清晰度 / 滤镜改为锚定控制条上方的浮层（单列档位列表 / 4 列缩略图预设 + 双列滑块 + 完成按钮），全屏走纯舞台 + 黑色渐变压条，画中画改为页内右下角深色悬浮小窗（含播放/上下集/进度/全屏/关闭）。顺手修复浮层打开时 Esc 误退出播放器、画质/滤镜入口互相切换被透明遮罩拦截两个问题。Web 单测 1029 例与构建通过，播放器相关 e2e 全部通过，1440 / 390 截图核对无溢出。
> **已完成（2026-12-23，服务端 2.0.60 发版）：TXT 小说卷名与章节目录智能解析** —— 新增 `doc_txt_parser.go` 复用 `parseDocChapters` 管线：支持卷章同行、独立卷名、`☆、`/`【书名】`/`正文 ` 前缀、中英文数字与常见笔误、卷结束标记、每章重复卷名与卷尾 `prologue/后记/过场` 拆分；正文引用与连续重复标题不误识别；章节扩展 `kind/volume/volumeIndex/number/startLine/endLine/confidence/anomalies`，响应新增 `warnings` 与摘要日志（不记录正文）。`帝尊.txt` 识别 6 卷 / 1642 条目录；多来源样例、《呢喃诗章》《不死者之王》兼容性与 Go 全量测试通过。
> **已完成（2026-12-24，Android 2.4.141 vc352 发版）：小说阅读空间 bug 修复与体验打磨** —— 进度新增 `mode` 并按模式换算（修复滚动/分页互切错位、兼容旧数据）；分页点按/进度条/目录跳转统一 `applyPage` 同步章节与段落下标；目录按版本计算并自动定位当前章；抽屉遮罩换统一 scrim（修夜间发白）；主题改 2×2 颜色预览卡并修复跟随系统时点选无效；查找自动聚焦弹键盘；听书显示朗读段落号 + 按压/震动反馈；滚动模式章尾新增下一章/全书完；抽屉打开时音量键交还系统；分页内容按版本重置滚动位置；书架忽略书单内全局筛选、真实计数、读全部优先续读、移出书架清理书单引用并在导入抽屉支持一键加回；触摸目标与空态/编辑键盘适配优化。单测 1267 项通过，已发 `release/linNasPro-2.4.141-release.apk`。
>
> **已完成（2026-12-24，Android 2.4.140 vc351 发版）：Android 小说阅读空间（书架 + 阅读器 + 底部抽屉）** —— 按参考 HTML 与 9 张移动端设计图，在媒体「文档」页新增「小说阅读空间」入口卡（`onResume` 刷新藏书 / 书单数量），接入 `NovelShelfActivity`：搜索、真实统计（藏书 / 已读 / 时长 / 书签）、继续阅读、书单横条与书单详情（新建 / 重命名 / 删除 / 加入 / 移出）、筛选排序、三列网格 / 列表、书籍动作单；新建阅读器 `NovelReaderScreen` + `NovelReaderSheets` + `NovelTts`：顶栏 / 续读胶囊 / 悬浮进度条 / 6 项 dock、滚动与横竖分页三模式、四主题联动系统栏、分区点按、长按书签、音量键翻页、自动滚动、听书（系统 TTS 段落朗读 / 语速 / 间隔 / 仅中文 / 高亮 / 错误收敛）、目录 / 书签 / 外观 / 操作 / 查找六类抽屉、进度与偏好持久化；`ON_PAUSE` 落盘并暂停 TTS / 自动滚动、`ON_RESUME` 重计时；`DocPager` 拆章保留卷章元数据；段落书签条改 `drawBehind` 减少长列表测量卡顿；`NovelLogicTest` 10 例与 `DocBookListsTest` 新用例通过，Android 全量单测（含各守卫）通过。已发 `release/linNasPro-2.4.140-release.apk`。
>
> **已完成（2026-12-23，服务端 2.0.59 / Web 2.5.119 / Android 2.4.139 vc350 发版）：整体核对后的收尾修复与双端阅读搜索对齐** —— Web `DocReader` 宽屏默认展开目录、目录展开时快捷键仍可用、修复分页 Shift+Space 双向抵消、小说模式搜索命中自动展开章节并定位、删除书单改用统一确认框；`SettingsView` 未保存草稿切换 / 离开路由 / 关闭页面先确认放弃；服务端 EPUB 字数按完整章节累计不再受正文截断影响；Android `DocReaderScreen` 搜索新增「下一处」循环跳转命中页 / 章节。Go 全量测试、Web 1029 例单测与构建、Android 全量单测（含守卫）全部通过。

> **已完成（2026-12-23，服务端 2.0.58 / Web 2.5.118 / Android 2.4.138 vc349 发版）：文档阅读目录识别 + Web 滚动流畅度 + Android 阅读报错修复** —— 服务端识别卷 / 部 / 全角空格 / 冒号 / 无空格 / 英文标题并输出 `level`，EPUB 解析 NCX / nav 目录标签，超大章节按 24000 字拆分、目录上限 5000；Web `DocReader` 预计算分页段落与章节下标、rAF 节流滚动、IntersectionObserver 跟踪当前页 / 章、目录按索引跳转与同名高亮、长目录 / 正文分批挂载 + `content-visibility:auto`、键盘翻页；Android 修复 `loading=true` 时 `scrollToItem` 死等导致的转圈 / 卡死，分页 / 搜索 / 目录映射移出主线程，OOM 与错误文案 / 重试 / 超时 / 卷项与当前章高亮 / 当前文档兜底对齐 Web。验证：Go 全量测试、Web 1029 例单测与构建、Android 1253 例单测 0 失败。

> **已完成（2026-12-23，服务端 2.0.56 / Web 2.5.116 / Android 2.4.137 vc348 发版）：文档阅读器修复与书单闭环** —— 服务端纯文本阅读通道扩到 64MB（修复 8MB / 29.8MB TXT 报 `too-large`）并识别中文章节标题、超大文本只下发 chapters；Web 文档阅读器改为「左侧目录 + 底部进度 + 分页页码/页缩略条 + 右侧文档信息」三栏，新增多书单弹窗（创建 / 加入 / 移出 / 删除）与旧书单迁移；Android 对齐目录侧栏、进度页码、分页缩略条与 `DocBookLists` 多书单（含 4 例单测）。Go 全量测试、Web 1029 例单测与构建、Android 1250 例单测与守卫全部通过。
>
> **已完成（2026-12-23，Android 2.4.136 vc347 发版）：Android 告警中心 + 安全中心打磨** —— 告警统计卡标签修正为「告警总数 / 生效中 / 未读」（未读数按当前列表统计）；新增「全部 / 未读 / 生效中 / 已恢复」状态筛选胶囊与筛选空态；未读告警点击也可打开详情弹层并后台补 ack 刷新，失败提示原因；失败态补重试（无数据整块重试、有数据内联提示 + 重试）；安全中心改为每次 `onResume` 刷新会话/设备/未读告警摘要。新增 `AlertFilter.kt` + 3 例单测，全量单测 1246 例 0 失败，已发 `release/linNasPro-2.4.136-release.apk`（versionCode 347）。
>
> **已完成（2026-12-23，Android 2.4.135 vc346 发版）：Android 媒体库排序 + 收藏夹交互 + 任务中心文案修复** —— 媒体库头部新增「最新 / 名称 / 大小」排序（默认最新，`/api/media` 透传 `sort`，缓存键纳入排序口径）；收藏夹详情长按改为先弹动作单，避免误触直接移出收藏夹，并补搜索无匹配空态；传输页服务端任务展开已结束后按钮切换为「收起已结束」。`MediaSortTest` 2 例，全量单测 1243 例 0 失败，已发 `release/linNasPro-2.4.135-release.apk`（versionCode 346）。
>
> **已完成（2026-12-23，Android 2.4.134 vc345 发版）：Android 全局搜索对齐 Web 搜索 v2** —— 新增「全部 / 文件名 / 文件夹 / 内容」范围筛选；接入 `/api/search/content` 正文搜索（支持库筛选与命中片段），与文件名检索并行、分别容错并保底结果 + 内联重试；结果区新增「正文内容」分组（最多两段高亮片段、路径/大小，点击进详情）、总数合并两类命中；空查询页新增热门搜索词条（照片/文档/视频/音乐/PDF）。纯逻辑 `SearchScope.kt` + 6 例单测，`SearchScreenTest` 扩到 6 例。Android 全量单测 1241 例 0 失败，已发 `release/linNasPro-2.4.134-release.apk`（versionCode 345）。
>
> **已完成（2026-12-23，Android 2.4.133 vc344 发版）：Android 文件分享策略编辑 + 操作日志 CSV 导出 + 入口修复** —— 分享「更多」菜单新增「编辑分享」，可改有效期 / 设置或清除访问密码 / 是否允许下载 / 下载次数上限与单次链接（`SharePolicyLogic.kt` + 7 例单测），详情与列表补齐策略展示；操作日志顶栏新增按当前筛选导出 CSV（UTF-8 BOM、转义、FileProvider 分享，`AuditCsv.kt` + 3 例单测）；个人中心「系统设置」快捷入口改为进入设置首页。Android 全量单测 1233 例 0 失败，已发 `release/linNasPro-2.4.133-release.apk`（versionCode 344）。
>
> **已完成（2026-12-23，Android 2.4.132 vc343 发版）：Android 端对齐 Web 设备管理/操作日志/个人中心 + 手感与 bug 修复** —— 个人中心重做渐变资料横幅（圆形头像环、角色/头像/待改密标签、登录名复制）、内联显示名编辑卡、头像来源卡（复用共享 HTTP 客户端）、账号信息/快捷入口/两列自助操作卡片网格，补可重试错误态；设备管理新增带数量的「全部/在线/离线/已禁止」筛选胶囊、在线优先+最近活跃排序、未读告警入口，修复在线设备 trailing 与圆点重复显示；操作日志筛选改页面内联胶囊并新增搜索、全部/今天/近 7 天与最新/最早排序，纯逻辑 `AuditFilter.kt` + `AuditFilterTest` 5 例；Android 全量单测（含守卫）与打包通过，`SheetMigrationTest` 同步更新为内联筛选断言。已发 `release/linNasPro-2.4.132-release.apk`（versionCode 343）。
>
> **已完成（2026-12-23，服务端 2.0.55 / Web 2.5.115 / Android 2.4.131 vc342 发版）：上传收集箱双端重做** —— Web 对照参考图改为四统计卡 + 新卡片网格 + 虚线新建卡 + 统一「收件与审核」面板（搜索/状态筛选/批量全部入库/行内入库拒绝撤销定位/收件详情/编辑收集箱/二维码）；服务端新增 update/restore/qr/view/file/download、审核历史与上传者留言、免审核自动归档与暂停收集；Android 对齐卡片、审核面板、编辑/详情/撤销/定位等能力。验证：Go 全量测试、Web 133 文件 1023 单测与 `build:embed`、Android 1218 单测与守卫全部通过。
>> **已完成（2026-12-23，服务端 2.0.51 / Web 2.5.111 / Android 2.4.130 vc341 发版）：存储空间趋势图表重做、宽屏铺满与 Android 对齐** —— Web 新增自适应 `TrendChart.vue`（多序列平滑面积图、渐变填充、虚线网格、纵轴容量刻度、图例显隐、悬停十字准线与浮层），趋势卡头改为「容量趋势 + 区间变化 KPI」；概览长期未访问扩到 12 张并随屏宽逐级隐藏铺满整行；存储库网格改 `auto-fit` 撑满整行；空间构成新增多色调色板（目录逐项取色、子级浅化、补充文档/压缩包配色）。Android 新增 `StorageCharts.kt`，趋势对齐多库平滑面积图与图例，空间构成新增多色堆叠比例条与独立配色行，概览改双汇总卡 + 每库进度条/占比，磁盘健康改状态胶囊 + 使用率进度条。验证：Web 构建、Vitest 14 文件 88 例、Playwright 存储 5 例全过；Android 存储单测与守卫通过。 —— 概览：长期未访问缩略图网格进一步缩小（1:1 密度自适应 8 张）、存储库卡片重构（容量进度条 + 可用百分比低量提醒 + 剩余/文件占用两列迷你指标 + 标签胶囊 + 索引状态圆点与操作区）、空间构成新增顶部堆叠比例条与子级缩进指示。7 个页签共享 `storageTabs.css`（统计卡主题色竖条与悬停、工具栏卡片化、胶囊半透明描边、键盘焦点与减弱动效）；趋势新增 CSV 导出与用量进度条；磁盘健康新增健康计数/重新读取/内联错误重试；大文件新增「定位」按钮；重复文件新增统计卡与「保留最早」；清理建议新增类型筛选胶囊、筛选空态、清理进度条与清理中禁止关闭；巡检新增异常摘要条与「复制清单」；自动整理新增执行进度条、作业结果胶囊与预览冲突摘要。验证：Web 构建、Vitest 14 文件 88 例、Playwright 存储 5 例全过。
>
> **已完成（2026-12-23，服务端 2.0.49 / Web 2.5.109 / Android 2.4.129 vc340 发版）：保险箱重复扫描删除后自动刷新 + 存储空间概览优化** —— 服务端删除保险箱文件后作废旧重复/损坏扫描结果；Web 体检面板删除后自动重新拉取并重扫、Android 删除完成后重新打开扫描刷新；Web 存储页驾驶舱顶栏（实时状态 / 更新时间 / 快捷入口）、汇总卡图标与悬停、建议操作箭头、页头容量摘要、「重新统计」强制刷新、索引「立即扫描」、清理进度条与页签图标；趋势图拆为 `StorageHeroCharts.vue`。验证：`go vet` + `go test ./...` 全过；Web 构建、Vitest 88 例、Playwright 9 例全过；Android `testDebugUnitTest` 全量通过。

> **已完成（2026-12-23，服务端 2.0.48 / Web 2.5.108 / Android 2.4.128 vc339 发版）：隐私保险箱解锁页视觉、切页性能、重复/损坏扫描、目录递归搜索与系列搜索** —— 服务端重复扫描改为单次读头 + 两阶段并发哈希（首尾 64KB 采样先筛、再完整 SHA-256），新增 `/api/vault/integrity` 与 `/api/vault/integrity/scan` 损坏文件扫描（并发全量校验加密容器头/布局/GCM/明文长度与旧明文可读性），`/api/vault/flat` 支持 `path` 递归子树搜索；Web 解锁页改渐变 + 点阵 + 光环 + 毛玻璃卡片，`refreshStatus` 1.5s 合并、减少挂载时多余请求，体检面板扩为重复/损坏双 Tab，目录搜索走服务端递归并补空态，系列根支持搜索过滤与空态；Android 对齐解锁页视觉、体检双扫描面板、递归目录搜索、任务同步限流。验证：`go vet` + `go test ./...` 全过；Web 构建、Vitest 护栏与保险箱单测 56 例、Playwright 保险箱 30 例全过；Android `testDebugUnitTest` 全量通过。

> **已完成（2026-12-23，服务端 2.0.47 / Web 2.5.107 / Android 2.4.127 vc338 发版）：隐私保险箱完整性复核与性能优化** —— 修复并发上传/导入同名文件共用确定性 token 路径互相截断（`reserveVaultDisplay` 原子预约）；修复同名文件删除重传后继续复用旧转码明文（复用键加入磁盘路径/大小/mtime，锁定保险箱清理该登录态临时明文与导出任务）；ZIP 打包前预检容器可解性与编码长度、写中途出错即中止；改显示名后校验短写并刷盘；`vaultEntryInfo` 单次打开读头；`blockOffset` O(n²)→O(1)、每容器复用 AES-GCM AEAD；`ReadAt` 补齐 EOF 契约。Android 下载/打包下载改 `.part` + 长度校验 + fsync 后改名、上传核对服务端写入长度，补子目录搜索无结果 UI 用例。新增 `vault_integrity_test.go`。验证：服务端 `go vet` + `go test ./...` 全过；Android `testDebugUnitTest` 全量通过。

> **已完成（2026-12-23，服务端 2.0.46 / Web 2.5.107 / Android 2.4.126 vc337 发版）：隐私保险箱搜索 / 排序 / 根总览体验完善与全站固定栏定位修复** —— Web 保险箱新增排序菜单（名称 / 修改时间 / 大小 + 升降序，偏好持久化、目录优先、不改系列手工顺序）、搜索清空按钮，修复搜索后键盘导航仍选中隐藏条目；工具栏改弹性换行 + 容器查询，修复 1440 宽下按钮溢出盖住面包屑；修复页面入场动画残留 transform 导致全站 fixed 多选批量条以页面容器为包含块、位置与底部留白偏移的 bug；根总览卡片显示已用百分比。Android 对齐保险箱搜索（输入即过滤 / 清空 / 目录置顶）、排序（三项 + 升降序持久化 / 自然数字排序）、根总览百分比与不可用根禁点击。验证：Web `vue-tsc`、Vitest 132 文件 / 1019 例、Playwright 保险箱 30 例、Android `testDebugUnitTest` 全量全过。

> **已完成（2026-12-23，服务端 2.0.45 / Web 2.5.106 发版）：收藏夹移入 / 收藏播放返回样式 / 分享完整编辑 / hover 裁切修复** —— 收藏夹内条目可单条或批量移入其它收藏夹（服务端 `POST /api/favfolders/entries/move` + 选择器排除当前收藏夹、支持新建目标并失败回滚）；收藏/合集内媒体双击改为当前页全屏浮层并先收起详情栏，返回不再丢样式；文件分享新增完整「编辑分享」弹窗（分享码 / 有效期 / 公开或密码 / 允许下载 / 次数上限 / 单次链接），保存后重新判定停用状态，卡片操作行 7 键不溢出；聚合网格 `content-visibility` 单元格与媒体库 `media__row` 留出 hover 上浮头寸，修复卡片顶部描边被裁；顺带修复合集类型筛选只剩展平文件时被空态覆盖、合集取消选择按钮与按需挂载弹窗索引错位。验证：`go test ./...`、Web `vue-tsc`、Vitest 131 文件 / 1016 例、Playwright 收藏合集与聚合分享 44 例全过。

> **已完成（2026-12-23，服务端 2.0.44 / Web 2.5.105 发版）：任务中心修复与体验补齐** —— 展开大量已结束任务时头部/类型 Tab/搜索/状态胶囊/任务行不再被 flex 压扁（仅列表内部滚动）；保险箱投影任务（移入/导出/移动/复制）完成或失败后可在任务中心移除（服务端删除 vault_tasks.json 记录并广播 SSE），支持暂停/继续，失败不再显示无效重试/取消；移除与清除已结束先本地摘除并确保列表刷新（clearFinished 用 allSettled）；备份任务标题优先取设备管理别名 / 设备上报名，改别名后立即同步。新增服务端单测与 2 条任务增强 E2E，任务相关 11 例全绿。

> **已完成（2026-12-23，服务端 2.0.43 / Web 2.5.104 发版）：任务中心视觉二次打磨** —— 类型 Tab 改宽屏等分分段控制器、状态胶囊与搜索/排序高度统一；进行中/暂停保留进度，失败改浅红错误提示条不再显示满格红条，已完成/取消改单行紧凑行并隐藏满格绿条、总量不再重复「大小/大小」；分组可折叠且「已结束」超过 20 条默认收起；统计卡改左右 KPI 布局、动作卡改纵向卡片 + 右上箭头。新增已结束折叠 E2E，Web 全量单测 / 任务相关 E2E 全绿。
> **已完成（2026-12-23，服务端 2.0.42 / Web 2.5.103 发版）：任务中心界面 v2** —— Web 任务页升级主题 Hero 卡（总进度条 + 定位进行中任务）与可点击统计卡（进行中口径修正为 running/pending，不再混入已暂停）；任务面板新增类型 Tab 数量角标、搜索（名称/类型/错误）、状态筛选胶囊、排序（进行中优先/最新优先/按名称，偏好持久化）、按状态分组、空态区分、骨架屏、内联错误条与重试；操作统一错误兜底 + loading 防重复点击，「清除已结束」同时清理服务端与本地任务；修复定位进行中任务选择器与 Hero 被 flex 压缩裁切；新增 `tasks-enhancements.spec.ts` 3 例并修正 upload 严格选择器。验证：`vue-tsc`、Vitest 131 文件 / 1016 例、Playwright 任务/上传/布局 18 例全绿。
> **已完成（2026-12-23，服务端 2.0.41 / Web 2.5.102 发版）：全局搜索 v2 + 反复切页卡顿治愈** —— Web 搜索页重做为搜索工作台：Hero 卡 + 统计胶囊、`/` 聚焦、420ms 自动搜索、类型/PDF 筛选胶囊、`↑↓` 选择 + `Enter` 打开、清空同步重置、内容片段只计算一次、文档命中走文件预览、偏好走 `safeStorage`；修复排序切换写反重复请求、空查询残留结果、旧响应覆盖新结果。页面卡顿/加载不出来：移除阻塞式路由 `mode="out-in"` 过渡改纯 CSS 入场；API 客户端新增 GET 1.2s 缓存 + 并发合并 + 写请求失效 + `signal` 不缓存与监听清理。验证：`vue-tsc`、Vitest 131 文件/1016 例、Playwright 搜索/性能 17 例、媒体库 27 例全绿。
> **已完成（2026-12-22，服务端 2.0.40 / Web 2.5.101 / Android 2.4.125 vc336 发版）：媒体库与播放/查看器继续美化 + 文档书签持久化 / 书单 / 双页** —— Web 图片「播放」改「查看」（眼睛图标与卡片悬停提示），视频暂停中央新增大播放按钮，播放条/观看卡/选中行/音乐卡主题描边；视频清晰度与滤镜弹层重做为毛玻璃遮罩 + 主题圆角卡片，支持 Esc 与移动端底部抽屉。Web `DocReader.vue` 书签升级 v2（路径+名称+页码+百分比，兼容旧数据），新增书单与每篇进度持久化、自动续读、右侧三 tab、批外打开，移除打印入口与打印样式；Android 新增 `DocReaderStore.kt` 持久化书签/书单/进度，`DocReaderScreen` 接入续读、三 tab 与分页双页模式并补齐中英文案。验证：Web `vue-tsc`、Vitest 130 文件/1008 例、媒体库 e2e 27/27、Android `testDebugUnitTest` 全绿。
> **已完成（2026-12-22，服务端 2.0.39 / Web 2.5.100 / Android 2.4.124 vc335 发版）：媒体库按参考设计稿升级（Web + Android 对齐）** —— 服务端新增 `/api/media/doc` 文档正文/EPUB 拆章读取与 `type=doc`、`ext` 筛选、counts 文档计数；Web 新增文档类型段 + `DocReader.vue`（竖屏滚动/小说/分页、字号行距衬线底色、搜索高亮、目录、书签、打印、同批文档）与统一 `MediaCard.vue`（音乐渐变黑胶缩略图、文档纸张卡）；视频/图片/音乐/文档播放态撑满内容区、内部滚动不触发外层页面滚动，图片工具栏浮动、舞台高度达标；移除手动「加载更多」改自动补载并修复文档换库后打不开的问题。Android 对齐文档类型、`DocReaderActivity` 三模式阅读器与 `MusicCover`/`DocCover` 封面；Web 媒体库 e2e 27/27、Vitest 1008 例、go test、Android 单测全绿。

> **已完成（2026-12-22，服务端 2.0.38 / Web 2.5.99 / Android 2.4.123 vc334 发版）：回收站界面视觉、手感与功能优化（双端对齐）** —— Web 抽出 `TrashScopeView.vue`：策略概览卡（保留期 + 项数/占用/到期提醒 + 紧迫度分段条）、库/时间筛选保留选项 + 筛选空态清除 CTA、表头排序（名称/大小/删除时间）与窄容器两行布局 + 排序下拉、网格结构化卡片、恢复主操作主题化、按库清空（请求带 lib）；Android 对齐概览统计卡与紧迫度条、按库/时间筛选胶囊、排序胶囊、筛选空态，并修复保留期 0（不自动清理）被回退成 30 天的问题。新增 `trash-redesign.spec.ts`、`TrashScreenTest` 扩充；Web Vitest 全量、Android 全量单测通过。

> **已完成（2026-12-22，Android 2.4.122 vc333 热修，服务端 2.0.37 / Web 2.5.98）**：修复 Android App 连接服务器失败——恢复加密会话时旧 baseUrl 覆盖连接页新地址，PC 换 IP 后登录页误报「无法连接」；现按地址绑定会话、不一致时重新登录并写回新地址。

> **已完成（2026-12-22，服务端 2.0.37 / Web 2.5.98 / Android 2.4.121 vc332 发版）**：① 收藏列表小图修复（拼贴网格单格重置、合集首图跨度重置）；② 对话空间设备去重（服务端 canonical ID 归一 + 成员弹窗同名同平台合并 + 设备平台图标/成员头像，Android 同步）；③ 视频分享封面首帧抽帧回退；④ 合集根视图统一卡片 + 分组头；⑤ Web 消息行按账号头像与平台图标展示。测试：go test、Web Vitest 130 文件 1003 例、Android testDebugUnitTest 全绿。

> **已完成（2026-12-21，服务端 2.0.17 / Web 2.5.78 / Android 2.4.105 vc316 发版）：视频播放体验第二批**：① 保险箱导出异步任务化（进度 / 取消 / 2 并发限制 / 任务复用 / 终态清理，旧同步接口兼容），Web 与 Android 播放器显示实时导出进度并支持取消（切集 / 关窗 / 退出 / 轻触气泡均通知服务端取消）；② Android 局域网默认原画（`isLanServerUrl`，不再把记忆的转码档自动套到每个视频，首次提示可手动切换，手动选转码档提示可能较慢可切回原画）；③ Android 画质转码流失败自动降档回原画并保进度续播（不改写已保存偏好）；④ 并发压力测试（6 任务并发峰值 ≤2、全部完成无泄漏）。详见 `CHANGELOG.md` 与 `docs/PROJECT_REVIEW_2026-12-21.md`。

> **已完成（2026-12-21，服务端 2.0.16 / Web 2.5.77 / Android 2.4.104 vc315 发版）：审查报告剩余 P2 + P3 收口**：服务端 P2-6 空间批量接口 IN 化并限 500 条、P2-7 backup/exists 走统一写守卫；Android P2-1 统一错误文案层 `ErrorText.reason` + `ErrorTextGuardTest` 护栏、P2-2 置灰入口收口（告警中心 / 新增 HelpActivity / 移除 Tasks）、P2-3 触控基线清零、P2-4 登录页 imePadding + adjustResize + `P2FlowsTest` 7 例、P2-8 `InternalNav` 收紧 `open_vpath` + HTTP 明文警示；Web P3 图片懒加载、SpaceView 纯逻辑抽 `spaceModel.ts`、图表 XML 转义回归；文档口径同步（`PROJECT_REVIEW_2026-12-21.md`、`DEVELOPMENT_STATUS.md`、`ROADMAP_BACKLOG.md`、`BASELINE_PROFILE.md`）。
> **已完成（2026-12-21，服务端 2.0.15 / Web 2.5.76 / Android 2.4.103 vc314 发版）：对话空间 9 项修复 + 两项 P1**：服务端写路径统一回收站守卫（P1-1）与提交/发版可追溯（P1-2）；保险箱视频播放走异步导出临时源 + 转码桥并支持 `/api/temp?sid=` 复用与淘汰；归档合集上服务端按账号同步（Web/Android 共用、JSON 导入导出互认）；Web 收藏/归档共用关键词筛选；Android 会话筛选与「我的设备/单聊/群聊」分组、附件三图标拆为下载/保存/复制链接、合并记录/引用树真实查看器与合并转发真实转发、移除假的「转入保险箱」入口、进入会话不自动弹键盘、预测性返回覆盖首页 Tab。详见 `CHANGELOG.md`。

> **已完成（2026-12-21，服务端 2.0.14 / Web 2.5.75 / Android 2.4.102 vc313 发版）：对话空间双端对齐修复**：Web 近期文件长名悬停完整文件名、图片保存按钮并入附件操作行（复制右侧）；Android 去首页主题切换、右侧头像贴边、上传与图片按钮合并为上传、返回手势逐层回退 + 预测性返回与转场、收藏/归档对齐 Web（全量加载/失败重试/导出格式/删除撤销/元信息）、会话文件入口与会话菜单补齐、折叠系统消息开关生效。Web Vitest 124 文件 956 例、Android 单测与 lint 全绿。

> **已完成（2026-12-20，Android 2.4.101 vc312 发版）：Android 对话空间按新原型重做**：打开对话空间先进入「会话 / 收藏 / 归档」三 Tab 首页，点会话卡片进入独立聊天页；聊天页按原型补齐搜索筛选与命中跳转、置顶条、多选条、消息卡片与输入区敏感提示 / 落盘 pill / 回复预览 / @ 联想 / 阅后即焚；收藏走服务端全历史，归档按会话本机持久化；会话更多、聊天更多、落盘信息、成员、归档查看器、引用树与合并转发面板按原型重做，成员在线状态接真实 peers。保险箱 / 阅后即焚 / 合并转发 / 引用树高级语义本期先做 UI + 提示。`:app:testDebugUnitTest` 1140 例全绿，`:app:assembleRelease` 通过。
>
> **已完成（2026-12-20，服务端 2.0.13 / Web 2.5.74 / Android 2.4.100 vc311 发版）：对话空间待闭环项收尾 + 监控缓存 + 视觉细节**：按 attachment id 真删除落盘副本（映射表 + 回收/恢复接口，避免同名误删）；收藏面板/导出走服务端 `starred=1` 覆盖全历史；成员弹窗读取全部 peers 账号识别其他账号真实在线；@提及输入联想 + 通知语义；删除消息后侧栏预览即时刷新；总览与存储空间系统监控共用采样缓存（重进页面恢复曲线）；侧栏选中条与摘要行视觉优化。Web Vitest 124 文件 956 例、对话空间 e2e 24 项、`go test ./...` / `go vet ./...` 全绿；全量 e2e 294 通过 / 2 项媒体断言失败（并行会话改动）。
> **已完成（2026-12-20，服务端 2.0.12 / Web 2.5.73 / Android 2.4.99 vc310 发版）：保险箱视频跨端播放修复（转码桥）**：根因是 `/api/vault/raw` 只回解密原始字节，浏览器/ExoPlayer 解不了的容器（HEVC/AVI/WMV/RMVB/盘点多帧 MKV）必然失败，而普通文件有 `/api/stream` 转码兜底，保险箱这条路绕过了它。服务端新增 `POST /api/vault/temp?vt=&path=`（`vault_temp.go`：解锁与越界校验、解密落临时区、返回一次性 `/api/temp?sid=` 地址），`/api/stream?force=1` 收该地址后按普通文件转码/直出。Web 新增 `vaultTranscodeUrl()` 与 `playVaultVideos()`（导出失败退回 `vault/raw` 直链、连点只认最后一次），Android `ClientVault.vaultTempUrl/vaultTranscodeUrl` + `PlayerProgressTranscode.prepareMediaEx` 识别 `vault:` 路径改走转码会话、`tryPlaybackFallback` 同步兜底。测试：`vault_temp_test.go`、`vaultVideoTranscode.test.ts`、`VaultTranscodeFallbackTest`、Robolectric `VaultTranscodeUrlParseTest`；go test/vet、Web Vitest 122 文件 948 例 + build、Android 1133 例全绿，重新打包 exe（GUI Subsystem=2）与 APK。

> **已完成（2026-12-20，外置工具框架 P0：E01 数据层+预设库 / E02 能力标签与适用性闸门 / E03 schema+REST API / E04 Web 预设库与播放器入口，本轮不加版本号）**：服务端新增 `tools.go`（`ToolEntry`/`PublicTool`/注册表，`tools.json` 在数据目录、原子落盘、缺 `source` 按 user、损坏回退空表）、`tools_presets.go`+`assets/tool-presets.json`（六条预设 duckling-ls/mobile-smooth/mpv/potplayer/vlc/magpie，`//go:embed`，校验禁 exec 后端与拦截标签）、`tools_capabilities.go`（10 个能力标签，`CapOfflineFileProcess`/`CapNewRuntimeDep`/`CapNeedsElevation`/`CapWritesRegistry` 四个拦截）、`tools_schema.go`、`tools_api.go`（`/api/tools/available|activate` 走登录态，其余 `/api/tools*` 走 admin）、`tools_ticket.go`（B 类 60 秒只读票据 `ttok`，绑 toolID/vpath/revision/exp，`/api/stream?ttok=` 兑换）。A 类抓屏可用性由服务端按「请求是否来自本机」下发 `localCapture`（supported/unknown），客户端如实显示而不是猜。审计新增 `/api/tools` 动作并把 `ttok` 纳入脱敏键。Web 新增 `api/modules/tools.ts`、`stores/tools.ts`、`lib/toolsSchema.ts`、`lib/toolsCapabilities.ts`、设置页 `ToolsSettings`/`ToolsPresets`/`ToolsDynamicForm`/`ToolsCapBadge`（`settingsNav` 存储分组、adminOnly），播放器「更多 → 外置工具」子页 `ExternalTools.vue`（A 类指引+独立窗口+本地抓帧、B 类深链、C 类转码流），入口在没在播时置灰并说明原因。前后端字段形状已逐一联调（`launch` 为模板字符串、`transcode` 回 `profileId/profileLabel`、`guide` 回 `guide/hotkeys/popout`）。`scripts/linnas-state.ps1` 备份清单补 `tools.json`/`profiles.json`（此前新建的外置工具与画质档位不会被备份）。测试：Go 新增 `tools_test.go`/`tools_api_test.go`/`tools_capabilities_test.go`/`tools_schema_test.go`/`tools_presets_test.go`/`tools_presets_api_test.go`（含 `TestToolsLocalCaptureContract`），`go test ./...` 全绿、`go vet` 干净；Web Vitest **121 文件 / 945 例**全绿，`vue-tsc` 通过。Android 本轮无改动（现状不唤起外部播放器，与设计稿一致）。
> **已完成（2026-12-20，服务端 2.0.11 / Web 2.5.72 / Android 2.4.98 vc309 发版）：对话空间新设计功能补齐 + 6 项体验修复**：多会话独立隔离（归档 / 隐藏落盘记录 / 落盘目录按会话持久化，SSE 同步刷新会话预览/时间/未读）；收藏与归档迷你面板（折叠 / 取消收藏 / 导出 / 重命名 / 删除撤销）；附件与抽屉 / 存储库联动、图片卡片删除落盘文件；搜索类型筛选 + 关键词高亮 + 上下跳转 + 无结果空态（服务端扩展引用/路径/OCR 命中）；消息生命周期 发送中→已落盘→已同步设备 + 失败重试 + `isComposing` 防误发；成员与在线设备弹窗、@提及、系统消息折叠、本机偏好重置；在线设备 SSE + 15s 定时刷新；修复更多按钮常驻、清空当前消息红色、消息两侧留白过大、进入会话定位最新（Web 多帧贴底 + Android 补滚）；服务端 `searchConv` 扩展与 `space_search_test.go`。Web Vitest 119 文件 885 例、e2e 289 项、`go test ./...` / `go vet ./...`、Android `:app:testDebugUnitTest` 全绿，重新打包 exe/apk。
> **已完成（2026-12-20，服务端 2.0.10 / Web 2.5.71 / Android 2.4.97 vc308 发版）：对话空间设计稿对齐二轮 + 落盘目录选择器 + 响应式流式布局**：Web 会话侧栏按设计稿重做（新建按钮主色带图标、两栏头同高下边框对齐、分组计数/时间标签/在线绿点/完整「更多」菜单含置顶/标未读/重命名/导出/清空/退出/删除且点外部或 Esc 即关）；聊天头补在线台数 pill、带图标+文字的操作按钮（≤1600 收起文字留图标）；发送键收紧为 32px 紧凑按钮并带图标；多选 checkbox 让位不再被裁、工具条 `fit-content` 居中；消息间距加大到 30px 避免 hover 操作条遮挡；消息左右分栏修正、进入默认定位最新消息；抽屉开合记忆 localStorage 并作为窄屏浮层+遮罩；在线设备去重与绿点；落盘目录改目录选择器（浏览/进入/新建/恢复默认）替代手输；多视口 1024/1440/1920/2560 流式适配（消息最大阅读宽度、短列表贴底）。Android 对齐：对方气泡尖角改到左侧、进入会话强制定位最新消息、发送键加图标并收紧、落盘目录改 `DirBrowserSheet` 目录选择器（复用组件新增可选新建子目录）；服务端 `/api/space/peers` 设备补 `online` 字段、新增落盘目录浏览/新建 API（`GET /api/space/drop-dir/list`、`POST /api/space/drop-dir/mkdir`）及回归测试。Web Vitest 118 文件 880 例、e2e `space-redesign.spec.ts` 13 项、`go test ./...` / `go vet ./...`、Android `:app:testDebugUnitTest` 全绿，重新打包 exe/apk（GUI Subsystem=2）。
>
> **已完成（2026-12-19，服务端 2.0.9 / Web 2.5.70 / Android 2.4.96 vc307 发版）：对话空间视觉精致化 + 附件落盘/搜索增强**：Web 会话侧栏顶部对齐、会话计数与筛选、日期分隔 pill、多选按钮常驻且工具条不遮挡、输入区圆角卡、落盘路径可编辑、默认定位最新会话、消息左右分栏 clientId 兜底；Android 对齐 Web 设计语言（顶栏头像、相册多选、站内看图、图片不溢出、默认最新会话、落盘目录可编辑）；服务端附件落盘目录真实可配置（`space_drop_dirs`，DataDir/space/drop 下、Windows 可见但不进 Nas 索引）+ 可选 tesseract OCR 搜索（`ocr_text`，并发限 2，未装静默降级）。Web Vitest 118 文件 873 例、e2e 281 项、go test/vet、Android 1126 例全绿，重新打包 exe/apk（GUI Subsystem=2）。
>
> **已完成（2026-12-19，服务端 2.0.8 / Web 2.5.69 / Android 2.4.95 vc306 发版）：对话空间交互态持久化到服务端 + 三端对齐**：`space.db` schema V2（消息新增 starred/pinned/recalled/deleted/reactions/deleted_at，新表 space_conv_flags），新增 star/pin/reaction/recall/soft-delete/restore/conv-flags 与单消息定点查询 API（`space_interactions.go`）；表情按设备去重且幂等、每会话仅一条置顶、撤回限本人 2 分钟、删除/撤回 5 分钟内可撤销、软删除不进列表与搜索。Web 真实态接入（派生函数 + SSE 定点刷新 + toast 撤销 + 归档按钮 + 会话置顶/标未读），Android 数据模型/API/消息行/操作面板/会话管理全面对齐，补 `SpaceInteractionsTest.kt` 与中英字符串。三端版本递增并重新打包 exe/apk（PE GUI Subsystem=2 校验通过）；Web Vitest 118 文件 865 例、`npm run build`、`e2e` 280 项、go test/vet、Android 1127 例全绿。

> **已完成（2026-12-19，服务端 2.0.7 / Web 2.5.68 / Android 2.4.94 vc305 发版）：对话空间按新设计稿一期改造 + 重新打包**：Web 对话空间改为三栏骨架（会话列表 / 聊天主区 / 右侧空间与落盘信息抽屉），消息行按设计重做（左右气泡、设备标签、引用块、链接卡、附件/图片/音视频、表情回应 pill、悬浮操作条、多选 checkbox、thread badge），新增置顶条、多选工具条、详情抽屉、合并记录/引用树查看器；纯前端功能含表情回应、收藏、只看收藏、置顶、引用树/合并记录、slash 命令、拖拽/粘贴上传、导出 MD、回到底部（不动后端，配色映射十主题 token）。新增 `useSpaceReactions.ts` / `spaceTree.ts` 及单测，`SpaceView.vue` 抽 CSS 到 `spaceView.css`（1219 行，低于 1800 守卫），新增 `e2e/space-redesign.spec.ts` 8 项。三端版本递增并重新打包 exe/apk（PE GUI Subsystem=2 校验通过）；Web Vitest 118 文件 862 例、`npm run build`、`e2e` 279 项、go test/vet、Android 1121 例全绿。

> **已完成（2026-12-19，服务端 2.0.6 / Web 2.5.67 / Android 2.4.93 vc304 发版）：总览页系统监控/继续观看改版 + 传输并发与断点续传修复**：服务端 `playback.go` 先过滤隐藏媒体再截断，隐藏项不再占用播放历史配额（Web 继续观看只剩 1 条的真因）；上传新增 `completedUpload` 完成记录，`complete` 响应丢失后同一 `uploadId` 重试幂等，避免整文件重传与 `(1)` 副本。Web 总览新增系统监控卡（真实 CPU/内存/网络指标 + 折线趋势 + 5 秒 `overviewFresh()` 轮询），继续观看对齐 Android 口径（取 20、只留视频、按更新时间取 3、回前台刷新），KPI 语义色、呼吸小点、悬停统一、最近活动内滚动、左右列 `subgrid` 逐排对齐、媒体与内容统计第六卡；上传引擎改为运行时动态并发、设置保存即推送。Android 上传/下载调度改为每轮读取并发上限（调高立即生效、调低不再开新任务），失败重试复用 `uploadId` 续传 `.part`，上传行新增常驻删除按钮（取消在途 + 清理服务端分片 + 移除本地记录）。`npm run build:embed` → `release.ps1` 产出 `release/linNasPro-server-2.0.6-windows-amd64.exe`（PE GUI Subsystem=2）+ `.sha256` 与 `release/linNasPro-2.4.93-release.apk` + `android-version.json`；`go test ./...`/`go vet`、Web Vitest 116 文件 852 例、`npm run build`、`e2e/overview.spec.ts`、Android `:app:testDebugUnitTest` 1121 例全绿。

> **已完成（2026-12-19，服务端 2.0.5 / Web 2.5.66 / Android 2.4.92 vc303 发版）：第5批 God 文件拆分 + 版本号递增并重新构建 exe/apk**：BrowseView/MediaView/VaultView 各抽 1~2 个组合式函数（useBrowseAggOps/useMediaDeepLink/useMediaGroups/useVaultTransfer），纯重构不改行为，三个视图行数 3735/2599/3975 → 3308/2316/3610，均远低于 SplitGuard 上限；web build(vue-tsc+vite) 通过、Vitest 115 文件 / 845 例全绿、go test ./... 全绿、go vet 通过。三端版本递增（2.0.5 / 2.5.66 / 2.4.92 vc303）并重新打包 exe + APK（PE GUI Subsystem=2 校验通过）。npm run build:embed 刷新 server/ui/dist。release.ps1 -ServerOnly 产出 release/linNasPro-server-2.0.5-windows-amd64.exe(+sha256)，release.ps1 -AndroidOnly 产出 release/linNasPro-2.4.92-release.apk(+sha256) 与 android-version.json。

> **已完成（2026-12-18，服务端 2.0.3 / Web 2.5.64 / Android 2.4.90 vc301，同版合并发版）：视频画质增强 T08/T09 剩余部分 + 高级滤镜 + Web 媒体库播放器画质/滤镜 + Android 播放器滤镜 + 字幕重叠归一化**：服务端滤镜白名单新增 `hue`/`vignette`，`profiles.json` v3 新增 `preset-cool/sunset/dream/noir/vintage` 5 个高级预设档；`subtitle.go` 新增 `normalizeVTT`（整数毫秒时间轴，同轨重叠 cue 合并多行 / 部分重叠切开），`/api/subtitle/content` 全部输出归一化 VTT，修复 Android/Web 默认双语字幕同轨重叠。Web：档位记忆（`safeStorage` + `linnas.quality.lastProfile`）、弱网仅建议（`networkQuality.ts` + `NetworkSuggestBanner.vue`）、深链 `?profile=`（`applyDeepLinkProfile`）、媒体库内联播放器接入画质/滤镜（`useMediaQuality.ts`、`MediaQualityControl.vue`、`useMediaFilters.ts`）、`FilterPanel` 新增色相/暗角与高级预设。Android：`player/QualityFilters.kt`（12 预设 + 区间 + `/api/quality/filters/apply`）、`ui/player/PlayerFilters.kt` 滤镜面板接入竖/横屏播放器、`QualityMenu` 深链与弱网建议、`PlayerController` 滤镜应用流程（≤1150 行）。新增 `QualityFiltersTest` 24 例、`quality.test.ts`、`networkQuality.test.ts`、`safeStorageGuard.test.ts`；go test 全绿、Web Vitest 108 文件 / 815 例、Android `:app:testDebugUnitTest` 全绿（含守卫）；2.0.3 exe 已按最终 UI 重建（PE GUI）。
> **已完成（2026-12-18，服务端 2.0.3 / Web 2.5.64 / Android 2.4.90 vc301 发版）：PROJECT_REVIEW_2026-12-14 审查修复三端收口**：服务端安全域拆分（`security.go` 只留 HTTP 处理器，鉴权/会话/审计/分享四域下放 `auth_store.go`/`session.go`/`audit.go`/`shares.go`）+ 索引域拆分（`index.go` 入口，`index_scan.go`/`index_update.go`/`index_reconcile.go`）；Web 三批修复（N2-W-1 同步失败提示清除、SearchView 命中区 token、SpaceView `matchMedia` 守卫等）+ 组合式拆分防回抄棘轮；Android 折叠屏/大字体网格自适应（`GridSpec.kt`）、作用域缓存键隔离、Windows 尺寸与 lint 修复。三端版本递增（2.0.3 / 2.5.64 / 2.4.90 vc301）并重新打包 exe + APK。`go test ./...` 全绿、`go vet` 通过；Web Vitest 108 文件 / 815 例、`npm run build` 通过；Android 单测全绿 + Roborazzi 48/48 双目录。
> **已完成（2026-12-18，服务端 2.0.1 / Web 2.5.62 / Android 2.4.88 vc299 发版）：视频画质增强 P0 审查收口**：服务端 `quality_transcode_params.go` 滤镜映射与 Web 预览对齐（brightness `(v-1)*0.5`、grayscale `eq=saturation=1-v`、blur `gblur=sigma=v*0.5`、scale `force_divisible_by=2`）、brightness/contrast 取值域改 0–2.0、`qualityMappingVersion=m2` 进 `profileSig`；`profiles.json` 损坏恢复后立即落盘重写；`quality-usage.log` 写入串行化 + 10MB 轮转；停用默认档位时 `defaultProfile` 回落 `original`；Web 设置页禁用已停用档位、direct 模式禁用并清空滤镜、修 `PlayerModal` CSS 语法；Android 新增 `qualityProfileNeedsPipeline` 判定、显式携带 `original` 覆盖默认档、换集重置档位、切档保 `playWhenReady`、档位加载去重与 playBackKey 校验；三端版本递增（2.0.1 / 2.5.62 / 2.4.88 vc299）并重新打包 exe + APK。`go test ./...` 全绿、`go vet ./...` 通过；Web Vitest 104 文件 / 773 例；Android 单测 0 失败。
> **已完成（2026-12-18，服务端 2.0.0 发版）：服务端 2.0 门 2 视频画质增强 P0 落地 + 版本全表对齐**：① 门 2 服务端 T02/T03——`server/quality_profile.go`（统一档位模型、`profiles.json` 原子落盘、5 条种子、`tools.json` 旧 preset 防御式迁移、admin 闸门/脱敏/revision、参数与滤镜 clamp 校验、`quality-usage.log`）+ `server/quality_profile_api.go`（`/api/quality/profiles*`、`/settings`、`/available`、`/activate`、`/superres/status|generate`；AI 超分按 Q8 返回 `superres_disabled`）+ `server/quality_transcode_params.go`（白名单滤镜→ffmpeg `-vf`、缩放/码率/传统锐化、`profileSig`；缓存 key 原画/nil 沿用旧 v3，套档位升 v4 含 `p=<sig>` 不串档）+ `transcode.go`/`media.go`/`routes.go`/`api.go`/`audit.go` 接线（`/api/stream?profile=`、`X-Quality-Profile`、原画仍 `handleRaw` 零 ffmpeg）；新增 `quality_profile_test.go`、`quality_transcode_params_test.go`。② 门 2 Web/Android T04/T05——Web `quality.ts`/`qualityFilters.ts`/`stores/quality.ts`/`QualityMenu.vue`/`FilterPanel.vue`/`QualitySettings.vue` + `PlayerModal.vue` 切档保位置与失败回退、`settingsNav` 画质分区（Vitest 104 文件 773 例全绿）；Android `player/QualityModels.kt`/`QualityMenu.kt` + `ClientFiles.streamUrl(profileId)` + 竖/横屏 sheet（`:app:testDebugUnitTest` 971 例 0 失败，守卫全过）。③ 版本对齐：`server/config.go` 2.0.0，同步 README/ARCHITECTURE/FEATURE_ROADMAP/AGENTS/RELEASING/DEVELOPMENT_STATUS/SERVER_2_0_GATE，`npm run build:embed` + `release.ps1 -ServerOnly` 产出 `release/linNasPro-server-2.0.0-windows-amd64.exe`。`go test ./...` 全绿、`go vet` 通过。剩余：门 1.3.3 Android 真机计数。
> **已完成（2026-12-18，服务端 2.0 门槛 1.1/1.2/1.3.1/1.3.2；无版本号变化）**：门 1.1 配对码会话硬化（`AdoptSession` 生成随机会话令牌、只存 sha256、配对码作 24h 哈希别名 + 过期 `pair_code_session_expired`/`X-Session-Upgrade`/`X-Session-Token`、吊销与迁移全覆盖，`session.go`/`auth_store.go`/`api.go` + `session_adopted_test.go`）；门 1.2 匿名面限流（分享 `(id, ip)` 60/min、上传控制 60/min、429+`Retry-After`、票据下载限流不烧票）+ 空间删除审计（`rate_limit.go`/`security.go`/`share_ticket.go`/`audit.go` + `gate12_ratelimit_audit_test.go`）；门 1.3 性能门禁（`perf_gate_test.go` + CI `perf-gate` job，2 万档 search P95 28.164ms / overview 1.025ms，24.5 万档实测回填 `PERF_BASELINE_2026-12.md`）。`go test ./...` 全绿、`go vet` 通过。
> **已完成（2026-12-17，工作区未提交，无版本号变化）：Web ComboView 拆出 useComboFlat / useComboDrag / useComboMorePop 组合式**：`ComboView.vue` 1674→1444 行，合集「展平所有文件」（`flatFiles`/`loadFlat`/`fetchFlatFromMedia`/`fetchFlatFromLs`/`dedupeFlat`/`retryFlat`，新增 `invalidateFlat`/`clearFlat`）搬入 `web/src/features/combo/useComboFlat.ts`（244 行），拖拽排序（`canReorder`/`onRowDrag*`/`onRowDrop`，`collectionReorder`+FLIP）搬入 `web/src/features/combo/useComboDrag.ts`（84 行），「⋯」更多菜单（`moreOpen`/`toggleMore`/`runMore` 与 document 监听）搬入 `web/src/features/combo/useComboMorePop.ts`（78 行，模板 ref `moreBtn`/`morePop` 留主文件）；`ComboKind` 下沉 `comboTypes.ts`；+ `comboViewSplitGuard.test.ts` 9 例防回抄（ComboView ≤1470 行）；vue-tsc -b 干净、Web Vitest 100 文件 / 743 例全绿。至此被 d7d02e06 回滚的六个 Web 拆分全部重做完成。
> **已完成（2026-12-17，工作区未提交，无版本号变化）：Web SpaceView 拆出 useSpaceSearch / useSpaceFiles / useSpaceBatch 组合式**：`SpaceView.vue` 2027→1774 行，消息搜索与定位高亮（`searchQ`/`searchHits`/`jumpToSeq`/`openSearchHit`/`runSearch`/`flashSeq`/`msgEls`）搬入 `web/src/features/space/useSpaceSearch.ts`（139 行），会话内「文件」聚合视图与附件保存（`filesOpen`/`filesGroups`/`openFiles`/`previewFile`/`beginSave`/`onSaveDir`/`thumbFailed`）搬入 `web/src/features/space/useSpaceFiles.ts`（112 行），多选与批量动作（`selectMode`/`selectedSeqs`/`enterSelect`/`copySelected`/`batchDownloadSelected`/`submitForward`/`confirmBatchDelete`/`forward*`/`batch*`）搬入 `web/src/features/space/useSpaceBatch.ts`（203 行）；删消息时搜索命中的清理统一走 `dropSearchHits(seqs)`；+ `spaceViewSplitGuard.test.ts` 6 例防回抄（SpaceView ≤1800 行）；vue-tsc -b 干净、Web Vitest 99 文件 / 734 例全绿。
> **已完成（2026-12-17，工作区未提交，无版本号变化）：Web StorageOverviewTab 拆出 useStorageOverviewBreakdown / useStorageOverviewStale 组合式**：`StorageOverviewTab.vue` 2215→2090 行，「空间构成(按目录 / 按类型 + 二级下钻)」的 `KIND_META` / `breakRows` / `breakRest` / `loadBreakdown` / `toggleDir` / `onBreakRow` 搬入 `web/src/features/storage/useStorageOverviewBreakdown.ts`（151 行），「长期未访问(>1 年未修改)预览」的 `STALE_DAYS` / `stalePreview` / `staleItems` / `loadStalePreview` / `staleThumb` / `openStale` / `gotoStaleList` 搬入 `web/src/features/storage/useStorageOverviewStale.ts`（96 行），跳转 / 下钻经 deps 回调交回父组件；+ `storageOverviewTabSplitGuard.test.ts` 5 例防回抄（StorageOverviewTab ≤2095 行）；vue-tsc -b 干净、Web Vitest 98 文件 / 728 例全绿。
> **已完成（2026-12-17，工作区未提交，无版本号变化）：Web MediaView 拆出 useMediaDupInfo 组合式**：`MediaView.vue` 2599→2549 行，重复照片 / 媒体信息弹窗的 `dup*` / `info*` state、`openDuplicates` / `pollDup` / `showInfo` 与 `disposeDupInfo` 搬入 `web/src/features/media/useMediaDupInfo.ts`（78 行，`useMediaDupInfo({ lib })`）+ `mediaViewSplitGuard.test.ts` 4 例防回抄（MediaView ≤2550 行）；vue-tsc -b 干净、Web Vitest 97 文件 / 723 例全绿。
> **已完成（2026-12-17，工作区未提交，无版本号变化）：Web BrowseView 拆出 useBrowseTypeView 组合式**：`BrowseView.vue` 3735→3594 行，跨库「按类型」视图的 loadType / onMainScrollWithTypeLoad / openTypeScope / 键盘导航 / scope watch 搬入 `web/src/features/browse/useBrowseTypeView.ts`（202 行）+ `browseViewSplitGuard.test.ts` 4 例防回抄（BrowseView ≤3650 行）；vue-tsc -b 干净、Web Vitest 96 文件 / 719 例全绿。
> **已完成（2026-12-17，工作区未提交，无版本号变化）：Web VaultView 拆出 useVaultFlat 组合式**：`VaultView.vue` 3975→3841 行，平铺清单 state / `loadFlat` / `walkVault` / `kindCounts` / `dirCount` / `relDir` / `onFlatScroll` / `inSeries` / `vaultQuery` / `sel` / `KIND_TABS` 搬入 `web/src/features/vault/useVaultFlat.ts`（183 行，`useVaultFlat({ vault, scope, flatError })`）+ `vaultViewSplitGuard.test.ts` 4 例防回抄（VaultView ≤3900 行）；vue-tsc -b 干净、Web Vitest 95 文件 / 715 例全绿。
> **已完成（2026-12-17，工作区未提交，无版本号变化）：Web 存储空间卡片圆环修复 + 服务端 index 域二级拆分**：`StorageOverviewTab.vue:1405-1417` 修 `var(--ring, rgb(255 255 255 / 14%))` 多括号并补 `--ring` 默认值（圆环回归），`LnToastHost.vue:99` 同修；`server/index_store.go` 1309→371 行拆出 `index_scan.go`（385）/`index_update.go`（274）/`index_reconcile.go`（224），新增 `server/index_split_test.go` 防回抄棘轮（7 文件行数上限）并登记 `split_guard_test.go` / `index.go` 注释地图 / AGENTS.md；go test ./... 全绿、go vet 通过、Web Vitest 94 文件 / 711 例全绿。
> **已发（2026-12-17，服务端 1.19.0 / Android 2.4.87（versionCode 298） / Web 2.5.61）：12-17 三批收口合并发版**：本轮合并二轮深度审查待修项 9 条、P1-10 截图基线 + 服务端 P2 三项、Windows 测试偶发失败 + N-W-7 + Android 三小 P2 三批收口，并更新三端版本号。
> **已完成（2026-12-17，Windows 测试偶发失败 + N-W-7 + Android 三小 P2 收口）**：`server/config_write_race_test.go` 的 `raceTestServer` 加 `t.Cleanup(func() { _ = s.audit.Close() })` 关异步审计句柄（Windows TempDir cleanup unlinkat 竞态）；Web N-W-7 `aggNav.ts` 新增深链自动翻页预算（连续 2 页零增长 / 20 次即停）+ `BrowseView.vue` watcher 接入；Android A-P2-5 `Discovery.discover` 首命中 400ms 聚合窗（`aggregateWindowMs`，`fullWindow` 可回旧 3 秒）、A-P2-7 `HomeTabController` 六路 `async` 并发 + `HomeUiState` 判等、A-P2-8 `LinNasAccents.onHero` 令牌 + `heroGradientColors` + 守卫正则与对比度断言。go test 全绿、Web Vitest 711 例、Android 1033 例全绿。

> **已完成（2026-12-17，P1-10 Linux 截图基线 + 服务端 P2 三项 S-P2-2/S-P2-6/S-P2-8，已发 1.19.0）**：`android/app/src/test/snapshots-linux/` 入库 47 张（与 Windows 同名同数）+ `ScreenshotBaselineGuardTest` 双目录守卫 + CI 删自动录制 fallback（缺基线 hard fail）；`server/api.go` 分页 `limit > len(ents)-off` clamp、`server/settings.go` 非 admin vaultRoots[].dir 置空 + `server/overview.go` libs[].path 置空、`server/trash.go` 默认恢复补 withinRoot+Resolve 复核；新增/扩 5 组测试。本机无 Linux 环境，snapshots-linux 系 Windows 同名基线复制，待 ubuntu runner 实跑。

> **已完成（2026-12-17，二轮深度审查待修项收口，已发 1.19.0）**：二轮 §四·补 9 条待修项全部修复——Android N2-A-1 SharedHttp 补挂网络级跨主机剥头（`HttpCore.kt:64-65`）、N2-A-2 离线缓存页 9 个回调改 `withContext(Dispatchers.IO)` + retry 包 IO、N2-A-3 探测前清 token、N2-A-4 剥头清单补 `X-Vault-Token`/`X-Series-User`、N2-A-5 护栏覆盖 15/15；服务端 N2-S-4 `hideForeignShareDetail` 再删 `lastVisitIp`/`lastVisitUa`；Web N2-W-1 SpaceView pull 清 `loadError`、N2-W-2 `waitForZipUrl` 兜底重新 load、N2-W-3 VaultView `loadFlat` 代次守卫。新增 4 个测试文件；go test ./... 全绿、Web Vitest 707 例、Android 1029 例全绿。

> **已完成（2026-12-16，服务端 1.18.99 / Android 2.4.86 / vc297：索引库 SQLITE_BUSY 串行化 · 弹窗确认自动关闭收口 · 空间页 Compose 化 · 保险箱「我的系列」入口与合集对齐 · 系列接口带解锁令牌）**：`server/index.go` 新增 `Index.writeMu` + `withWrite()`，全部 index.db 写路径（快照/扫描 meta/对账差异段/增量/换库/清库/回填）持锁互斥且互不嵌套，busy_timeout 5s→30s，新增 `index_write_lock_test.go` 并发写者用例（嵌套持锁由死锁暴露）；Android `FormAction.autoDismiss = true`（校验通过先关弹层再回调）+ `InputSheetState.validate` 前置校验，16 处调用点清点收口、「复制链接/二维码」显式豁免，`SessionsActivity` 改密先关再异步、`BackupActivity` 删 DeviceNameDialog 死代码并补 `backup_dir_invalid` toast；`SpaceActivity` 512→190 行纯状态宿主 + 新 `ui/space/SpaceScreen.kt` / `SpaceFilesSheet.kt`，`SpaceMessageList` 改 LazyColumn + `buildSpaceRows` 按日分组，`SpaceFiles.kt` 裸 Dialog 清零，i18n 基线净减 43 处；保险箱总览存储库卡下新增「我的系列」入口行，系列列表页加计数副标题/新建 pill/合集同款空态卡/chevron，顶栏标题修空白；`FormSheet.kt` 10 个系列接口带 `X-Vault-Token`（此前全部 401）+ 15 处调用点未解锁先提示，新增 `VaultSeriesTokenGuardTest`。go test 全绿、Android 1022 例全绿。已发 `release/linNasPro-server-1.18.99-windows-amd64.exe`（18,114,560 字节，subsystem=2，sha256 `08c3aa01d84cbe29994cea2ed6b5e30a62050a85e0410afc1caf906ca642065d`）与 `release/linNasPro-2.4.86-release.apk`（7,795,203 字节，versionCode 297，sha256 `e6bb9d302f004426b6b1fb53e9ddbf06c4df7e6b8d0fa61c86a549cc2746a44c`）。
> **已完成（2026-12-16，Web 2.5.60 内改进：N-19 错误态推广收口）**：`LnErrorState` 从 4 个文件推广到 12 个视图文件（`VaultView` / `MediaView` / `StorageOverviewTab` / `SearchView` / `MusicView` / `RemoteView` / `ProfileView` / `PairView`，聚合范围经 `AggStatePane`）；`VaultView` 错误态三态收口（整块错误态+按范围重试 / 已有内容时内联错误条保留列表 / 平铺清单部分目录失败提示「清单可能不完整」），文案归一进 `web/src/features/vault/vaultErrorState.ts` 纯函数；`StorageOverviewTab` 加 `loadError`（首载失败整块态、刷新失败内联条）。新增 `vaultErrorState.test.ts` 9 例（含模板结构护栏）；Web Vitest 88 文件 / 682 例全绿、`vue-tsc` 干净。
> **已完成（2026-12-16，Android 2.4.85 / vc296：A-P1-3 播放器跨主机重定向剥 X-Token · A-P1-4 离线下载通知权限守卫）**：`PlayerController` 的播放数据源 `DefaultHttpDataSource.Factory` → `OkHttpDataSource.Factory(PlayerHttp.client)`，新增 `PlayerHttp.kt`（应用级 `crossHostCredentialStripInterceptor()` + 网络级 `crossHostCredentialStripNetworkInterceptor()` + `serverTokenInterceptor()` + `TlsTrust.configure`），`HttpCore.kt` 新增 `crossHostCredentialStripNetworkInterceptor()`（重定向每一跳都跑），`TransferHttp` 同挂两道，`build.gradle.kts` 增 `androidx.media3:media3-datasource-okhttp:1.4.1`；`OfflineDownloader.updateNotification` 加 `canNotify(applicationContext)` 早退 + `SecurityException` 静默 catch，新增 `NotifyPermission.kt` 的 `canNotify(ctx)`；顺带 `VaultListCore.showChangePassword()` 非管理员早退（`vault_change_password_admin_only`）。Android 全量单测 1011 例 0 失败；已发 `release/linNasPro-2.4.85-release.apk`（versionCode 296）。
> **已完成（2026-12-16，服务端安全模块拆分，纯重构无行为变化）**：`security.go` 2382 行按领域拆为 `auth_store.go`（649，鉴权存储+用户 CRUD+暴力破解）/ `session.go`（281，会话管理）/ `audit.go`（222，审计日志）/ `shares.go`（312，分享数据层），`security.go` 809 只留 HTTP 处理器；新增 `security_split_test.go` 防回抄棘轮并登记 AGENTS.md；`go build` + 全量单测通过。
> **已完成（2026-12-15，服务端 1.18.98 / Web 2.5.60 / Android 2.4.84：用户报告 5 项——对话空间图片绝对化 · 文件页保险箱入口 · 保险箱系列对齐我的合集 · 登录/崩溃旧页 Compose 化 · 保险箱迁移进度条）**：`ClientSpace.spaceAttachmentUrl/ThumbUrl/DownloadAttachmentTo` 统一 `absoluteUrl`（Coil 把相对 `/api/...` 当本地文件）+ `SpaceSelectSearch` 链接绝对化 + `SpaceAttachmentUrlTest` 6 例；文件页 `FilesExtra.Vault` 入口；新 `ui/vault/VaultSeriesLayout.kt` + 系列搜索/3 列网格/列表切换/播放全部/添加内容；`LoginActivity`/`CrashActivity` 改 Compose 并删旧 layout 与 i18n 行；服务端 `POST /api/vault/move|copy` 支持 `async:true`（`vault_task` 扩 move|copy），Android `vaultMoveAsync/vaultCopyAsync` + Web `vaultExportAsync/vaultMoveAsync/vaultCopyAsync` 接异步进度。go test 全绿、Web Vitest 657~658 例（静态计数口径；CI 运行时以 npm run test 输出为准）、Android 1009 例。已发 `release/linNasPro-server-1.18.98-windows-amd64.exe`（18,103,296 字节，sha256 `13853c3eefb98adaf65d34a8c0c252cc1e3c244adeb83aeff17d007d26863ee2`）与 `release/linNasPro-2.4.84-release.apk`（versionCode 295）。
> **已完成（2026-12-15，服务端 1.18.97 / Web 2.5.59：W-01 回收站时间窗 `from` 冻结）**：`useAggScope.ts` 的 `currentAggQuery()` 每次调用现算 `from`（`trashTimeSince()` 含 `Date.now()` 秒级变化）且 `aggQueryKey()` 纳入 key → 选中「近 7 天 / 30 天」后跨秒的响应被 `current()` 守卫丢弃、缓存跨秒必不命中。修：`trashFilter.ts` 新增 `filterTrashRowsSince()`，`useAggScope.ts` 新增 `trashSince` ref（`watch(trashTime, ..., { immediate: true })` 冻结），`currentAggQuery().from` 与 `aggViewRows` 同读该值。新增 `useAggScope.trashSince.test.ts` 3 例 + `trashFilter.test.ts` 用例 + e2e「回收站时间窗 from 冻结」。Web Vitest 657~658 例（静态计数口径；CI 运行时以 npm run test 输出为准）/ 86 文件全绿。已发 `release/linNasPro-server-1.18.97-windows-amd64.exe`（18,102,272 字节，subsystem=2，sha256 `130a02c33c663753765cf2839f59bc8a77c1b1f5b7191f901af169fecc36670a`）。
> **已完成（2026-12-15，Android 2.4.83 / vc294：主线程网络调用迁仓库层 suspend）**：A-P1-1 `MainActivity.refreshMeDisks()` 的 `client.profile()` 跑在 Dispatchers.Main → 新增 `NasRepository.profile() = io { client.profile() }`；A-P1-2 `findSubtitle()` 经 `repo.raw.subtitles` 逃逸仓库层 → 新增 `NasRepository.subtitles()`，`MainActivity.findSubtitle` / `TabHost.findSubtitle` 改 suspend；P1-8 `WolActivity` 四处 `repo.raw.wol*` 主线程 → `NasRepository.wolList/wolAdd/wolDelete/wolSend = io {...}`。守卫 `DataAccessGuardTest` 正则扩 `(?:client|repo\.raw)\.` 并覆盖 profile/authMe/wol*，扫描目标加 `WolActivity.kt`；新增 `MainThreadNetworkGuardTest` 3 例；Android 全量单测 997 例 0 失败。已发 `release/linNasPro-2.4.83-release.apk`（versionCode 294）。
> **已完成（2026-12-15，Android 2.4.82 / vc293：P1-9 进程被杀后下载队列重建）**：下载状态在 Room、待办队列只在 `TransferService` 的内存 `ConcurrentLinkedQueue`——进程被杀重启后 `runQueue()` 面对空队列立刻 `stopSelf()`，`ST_RUNNING`/`ST_QUEUED` 的下载永不重新入队；`resume()` 只接受 ST_PAUSED/ST_FAILED 也被直接 return。修：`TransferService.restore(ctx)` 启动时扫 `TransferStore.all(ctx)` 把 ST_RUNNING/ST_QUEUED 改回 ST_QUEUED 并去重入队 + kick，`LinNasApp.onCreate` 起 `transfer-restore` 线程调用；`resume()` 放宽接受 ST_QUEUED/ST_RUNNING；判定抽纯函数 `restorePlan`/`canResume`。新增 `TransferRestoreTest` 3 例 + `P2RegressionTest` 源码守卫；Android 全量单测 993 例 0 失败。已发 `release/linNasPro-2.4.82-release.apk`（versionCode 293）。
> **已完成（2026-12-15，服务端 1.18.96：P1-2 读取类接口统一守卫）**：`server/media.go` 的 `handleThumb` / `handleVideoFrame` / `handleStream`（转码分支）与 `server/subtitle.go` 的 `handleSubtitleList` / `handleSubtitleContent` 只查 `inVault`，缺 `excluded` + `inTrash`；`info.go` 的 `handleInfo`、`size.go` 的 `handleSize` 有 `inVault` + `excluded` 但缺 `inTrash`。修：`server/api.go` 新增 `resolveReadable(vp) (*Library, string, int, string)`（Resolve → inVault → excluded → inTrash 三守卫），7 个 handler 全改走它。新增 `server/readable_guard_test.go`（4+2 分层断言）。已发 `release/linNasPro-server-1.18.96-windows-amd64.exe`（18,091,520 字节，subsystem=2，sha256 `1ebd33c52e910496e3cdd534d335b6766d1781748e15aa647151cf1eee06486d`）。
> **已完成（2026-12-15，服务端 1.18.95：P1-1 分享页 XSS 收口 + P1-3 shareAbs 真实路径复核）**：`server/security.go` 的 `esc()` 只替换 `[&<>"]` 不转义单引号，`renderDir` 把 `?p=` 直接拼进 `onclick="load('…')"` 的 JS 字符串字面量（`up` 完全未转义）→ 修：`esc()` 补 `'`→`&#39;`、上一级与目录项全改 `data-open` 事件委托、`handleSharePage` 下发一次性 nonce 的 CSP（`sharePageCSP`，`<script nonce="__NONCE__">`）。P1-3：`shareAbs` 目录分支用 `realPathInRoot(abs, full)` 复核真实路径仍在分享根内并按其再判 `excluded`/`inTrash`/`inVault`，非目录分支补 `s.inVault(abs)`。新增 `server/share_page_xss_test.go`、`server/share_abs_guard_test.go`。已发 `release/linNasPro-server-1.18.95-windows-amd64.exe`（18,093,056 字节，subsystem=2，sha256 `1e3aaf19064e59d148fb2f3f1e8c9b5f0c8ccf4c5d6a8a19850c3b9e4b5bf636`）。
> **已完成（2026-12-15，服务端 1.18.94：P0-3 孤立 `.part` 清理收口——活跃上传白名单 · 回收站/保险箱子树跳过 · 不再硬删改走回收站）**：`cleanOrphanParts`（`server/housekeeping.go`）每 6 小时遍历所有存储库根目录，扩展名 `.part` 且 mtime 早于 7 天就 `os.Remove` 硬删，不核对是否活跃 uploadSession、也不排除 `.linNasTrash` / `.linNasVault`。修：`server/upload.go` 新增 `uploadSessionStore.activePartPaths()`（RLock 快照，`DestAbs+".part"` 小写归一化）做活跃上传白名单；目录回调 `withinRoot` 命中 `trashDirForLib(lib)` 或 `vaultDirsAll()` 任一目录即 `filepath.SkipDir` 整棵跳过回收站 / 保险箱；命中文件改 `s.moveToTrash(&lib, path)` 进回收站（可恢复）并写审计（User=system，Action=清理孤立临时文件，不再硬删），遍历改 `for i := range s.cfg.Libraries { lib := s.cfg.Libraries[i] }`。`server/housekeeping_test.go` 新增 `TestCleanOrphanPartsSkipsActiveUploadParts`、`TestCleanOrphanPartsSkipsTrashAndVault`，旧测试补「进回收站而非硬删」断言。go vet + go test ./... 全绿。已发 `release/linNasPro-server-1.18.94-windows-amd64.exe`（18,091,008 字节，subsystem=2，sha256 `5f4b6f3d7de114e5e743b5db9ffc3391083aa016f1270d96537fb7eb1b86f467`）。本轮无用户可见功能变化。
> **已完成（2026-12-15，Android 2.4.81 / vc292：离线缓存长度校验——截断的本地缓存不再被当成有效缓存）**：2.4.80 装上后仍「播放失败」且日志里 `/api/info` 后无任何 `/api/raw`、`/api/stream` 请求——`OfflineStore.localFileCached`（主线程热路径）只判 `isFile` 不核对长度，被截断/损坏的离线缓存直接当 `file://` 交给 ExoPlayer，Media3 Matroska 提取器报 `ERROR_CODE_PARSING_CONTAINER_MALFORMED`。现在命中 `doneIndex` 后比 `f.length() != size` → 视为无缓存返回 null（回落服务端地址）并异步删坏文件；`localFilesCached` 同路。新增 `OfflineStoreCachedTest` 4 例；Android 全量单测 989 例 0 失败。已发 `release/linNasPro-2.4.81-release.apk`（versionCode 292）。
> **已完成（2026-12-15，服务端 1.18.93 / Android 2.4.80 / Web 2.5.58：五处用户报告问题修复——AV1/mkv 转码黑屏、Web 宽屏两侧大片空白、播放失败弹层正文不可见、离线横幅误报常驻、新建会话设备不显示别名）**：② `server/transcode.go` 老实现 `-map 0:v? + -map 0:s?` 一旦映射任何流就关闭 ffmpeg 自动流选择，而 `0:v` 把 mkv 里排最前面的 attached_pic 封面当主视频，产出**只有字幕没有画面**的 mp4 且退出码 0 还被提升进缓存，秒开永远黑屏；新增 `probeSourceStreams()`（ffprobe 读真实视频轨像素格式——排除 attached_pic——+ 有无音视频 + 各字幕轨编码，按路径/大小/mtime 缓存）、`transcodeMapArgs()` 改 `-map 0:V:0?`（大写 V 排除封面）+ `-map 0:a?` 带全部音轨（Android 切多音轨不丢）+ 只映射文本字幕（`textSubtitleCodec` 挡 PGS/DVD/DVB 位图字幕，mov_text 编不了它们）、`transcodeOutputHasVideo()` 缓存前校验产物含视频轨（ffmpeg 非零退出或无视频一律删 `.part` 不进缓存）、转码缓存键 v2→v3 整体失效旧坏缓存；新增 `transcode_map_test.go` + `transcode_intact_test.go`。④ `--page-max-fluid`/`pageMaxFluid` 从 `clamp(1120px, 84vw, 1600px)` 改 `clamp(1280px, 96vw, 2560px)`（1600 上限让 2K/4K 两侧各空两三百像素，只有 >2560 才留上限），`layout.spec.ts` 断言同步。① `PlayerSheets.kt` `PlayerMessageSections` 正文从写死 `Color(0xB3FFFFFF)` 改走 `TextBody` token（浅色主题下白玻璃上半透明白完全看不见）。③ `NetworkStatus.kt` `recordSuccess()` 复位 `online = true`（任意请求有响应 = 链路通；此前只清失败计数，系统回调误报 onLost 后横幅永久挂着），新增 `NetworkStatusRecoveryTest`。⑤ `server/space_conversations.go` 新增 `applyPeerAliases()`，`handleSpacePeers` 输出前对所有设备套别名（别名 > 设备管理最新客户端名 > 原值，与 `applySpaceAliases` 同源），新增 `TestSpacePeersUsesDeviceAlias`。go test 全绿、Web Vitest 84 文件/655 例全绿 + layout e2e 6 例、Android 全量 985 例 0 失败。
> **已完成（2026-12-15，服务端 1.18.92 / Android 2.4.79 / Web 2.5.57：P0 配置并发写收口——SaveConfig 随机临时名 + 启动清理残件、五处裸写 handler 补锁、并发回归用例）**：审查报告 P0-2 + 复审新增 N-S-2 的整改。`server/config_store.go` 的 `SaveConfig()` 从固定名 `config.json.tmp` 改 `os.CreateTemp(c.DataDir, "config.json-*.tmp")`（两个并发保存者不再互踩同一个 tmp）+ Chmod(0600) + Sync + rename；新增 `startupCleanupConfigTmp`（启动清理残件，跳过 1 分钟内新建）；`handleSettingsUpdate` / `handleWolAdd` / `handleWolDelete` / `handleLibUpdate` / `handleMediaHide` / `handleVaultSetup` 五类写 handler 全部补 `cfgMu` 持锁（vault setup 的 SaveConfig 失败从吞错改 500）；新增 `server/config_write_race_test.go` 3 例（五类写 handler 并发 + 裸 SaveConfig 后 config.json 完整且无撕裂值、双 Server 同 DataDir 并发保存产物必是某一方完整内容、并发 vault setup + lib update 库列表不丢）。go vet exit 0、3 例全过。本轮无用户可见功能变化，Android / Web 无功能改动。

> **已完成（2026-12-14，服务端 1.18.91 / Android 2.4.79 / Web 2.5.57：跨平台构建修复——Windows 专有符号隔离到平台文件、新增源文本护栏挡住回退、CI 先产出 Linux 二进制）**：`GOOS=linux go build` 之前**编译失败**——`syscall.NewLazyDLL` / `syscall.UTF16PtrFromString` / `syscall.SysProcAttr{HideWindow:...}` 三处 Windows 专有符号没有 build tag（Windows 用户不受影响，但服务端因此**无法交叉编译、无法在 Linux 上跑单测**）。平台差异落到平台文件：新增 `win32_windows.go`、`disks_windows.go`（GetDiskFreeSpaceExW）/ `disks_unix.go`（unix.Statfs）/ `disks_other.go`、`fsops_windows.go`（GetLogicalDrives + GetDriveTypeW）/ `fsops_other.go`、`realpath_other.go`（EvalSymlinks，保留 errors.Is(err, os.ErrNotExist) 语义——`resolveRealPath` 依赖它），既有 `realpath_windows.go` 补显式 `//go:build windows` tag；`disks.go`/`fsops.go` 去 Windows 化，`hotspot.go` 统一走 `hiddenProcAttr()`。**新增源文本护栏 `server/platform_guard_test.go`（2 例）**：Windows 专有符号必须带 `//go:build windows` 约束或 `_windows.go` 后缀（否则报「Linux 构建会因此编译失败」），平台桩文件符号必须齐全（diskUsage / logicalDrives / finalPath+isReparsePath+isLinkOrReparse / modkernel32 / tlsTrustSupported+tlsTrustInstall+tlsTrustStoreName / hiddenProcAttr / hideVaultPath）。**CI `go-race` job 前置 Linux 构建步骤**（race 之前先 `go build`）。验证：Linux/Darwin/Windows 三平台交叉编译 + `go vet` + `go test -c` 全部 exit 0，Windows `go test ./...` 全绿（37.5s），护栏做过**反向验证**（临时探针文件如期触发失败并报出文件名与符号，随后删除）。本轮无用户可见功能变化，Android / Web 无功能改动。

> **已完成（2026-12-14，服务端 1.18.90 / Android 2.4.79 / Web 2.5.57：浏览器 HTTPS 证书信任引导——一键下载证书、管理员一键装进本机信任库、按浏览器所在平台给手动步骤）**：新增 `GET /api/server/tls/cert`（**公开**，下发 PEM，`Content-Disposition: attachment; filename="linnaspro-server.crt"`，免登录是因为浏览器已经把页面拦了、用户得先拿得到证书；证书与私钥无关）；新增 `POST /api/server/tls/trust`（**仅管理员**，Windows 走 `certutil -user -addstore Root`，写当前用户的受信任根证书库，返回 `{ok,supported,store,output,message,steps}`，certutil 失败时 exit 0 的坑靠带出原始输出解决；非 Windows 回退人工步骤）；平台差异隔离到 `tls_trust_windows.go` / `tls_trust_other.go`（Linux go-race job 不受影响）；Web 设置页 HTTPS/TLS 视图新增「证书信任引导」卡（下载证书 + 信任到本机 + 三态结果呈现）；新增 `web/src/lib/tlsGuide.ts`（`detectPlatform` 先排 Android/iOS 再排桌面，`trustSteps` 给五套平台中文步骤）——**服务端 steps 描述的是「跑服务端那台电脑」，浏览器常在手机或另一台 PC 上，所以优先用浏览器本地平台的步骤**；`docs/TLS.md` §六 重写为「浏览器访问（信任引导）」。go vet + go test 全绿（新增 `tls_trust_test.go` 9 例）、Web Vitest **655 例/84 文件** + lint 干净，路由棘轮与三端路径契约均通过。

> **已完成（2026-12-14，服务端 1.18.89 / Android 2.4.79 / Web 2.5.56：P1 样式批量——字号/阴影/圆角/命中区归并 token、断点收敛三档、补样式棘轮护栏）**：写死 `font-size: Npx` 90 处全部改 `var(--fs-*)`（新增 `fs-micro`），写死阴影色 82 处全部改 `var(--sh-*)`（新增 `webStatic.shadow` 几何型 + `webStatic.themeShadow` 主题型两组令牌，**阴影色固定暗色 `#0B1220` 不随主题 ink 走**，themeShadow 用「几何 + 主题色 + 固定 alpha」而非 `color-mix()` 以兼容旧浏览器），并修掉 7 处把 `--l-ink` 当阴影色用的错误（浅色主题下等于阴影不可见）；离格圆角 112 处归并 92 处到 `--radius-*`（新增 `radius-xs`），刻意保留 ≤5px 的语义小圆角（进度条/圆点/EQ 条/搜索 mark/徽标/主题条）；35 个从未定义的幽灵 token 全部映射到既有语义 token（审计复核未定义变量剩 0）；9 个离格视口断点收敛到 **720 / 900 / 1200** 三档（唯一例外 `VaultView.vue` 的 `min-width:1440px`，容器查询 `559px` 因容器宽 ≠ 视口宽保留）；约 40 处写死命中区改三档 `--touch-target` / `--icon-hit` / `--icon-hit-sm`（新增 `icon-hit` 40px、`icon-hit-sm` 32px、`btn-h-sm` 36px），紧凑内联小按钮与纯布局尺寸不动；修 N-37「`LnBtn--sm` 写死 36px 不跟随档位」；宽屏上限 `pageMax` 固定 1280px 改 `--page-max-fluid: clamp(1120px, 84vw, 1600px)`；新增 `web/src/styleTokenGuard.test.ts` 7 例棘轮（字号/阴影/圆角/未定义变量/命中区存量/断点档位/容器断点白名单）。go test 全绿、Web Vitest **638 例/83 文件** + `vue-tsc` + `npm run build`、e2e 全量 257 passed / 8 failed（8 例经 `git stash` 在干净基线复现同样失败，属既有失败）。

> **已完成（2026-12-14，服务端 1.18.88 / Android 2.4.79 / Web 2.5.55：P0 安全收口——账号失效即拒、设备门禁改白名单、配对码限时、全局口令有寿命、上传水位不再静默放行、单文件上限接上默认值、向导跳过不吞错）**：`userDisabled` 改 fail-closed（账号被删即拒 + 删会话落盘）；设备门禁从「默认放行 + 例外」改为「默认拒绝 + 白名单」（`deviceGateExemptPatterns` 分段匹配，`route_test.go` 加棘轮）；配对码升级会话打 `Adopted` 标记并加 24h 硬寿命（`adoptedSessionTTL`），`/api/pair/claim` 核实签发者身份，失效即 401；全局口令新增 `TokenSetAt` + 90 天上限（`globalTokenMaxAge`），HTTP 与 WebDAV 两条入口超期 401 `global_token_expired`，老配置按升级时刻打戳；上传磁盘水位探测失败改 503 不再放行；`MaxFileMB` 新装默认 10 GB、老配置按 0 解释，Web 设置页新增「全局单文件上限(MB)」；Web 向导跳过错误分流并可见。go test 全绿、Web 631 例、e2e 改动范围 27 例全绿。

> **已完成（2026-12-14，服务端 1.18.87 / Android 2.4.79 / Web 2.5.54：Android 通知中心与首启向导、服务端通知全类型已读、冷启动/首帧埋点与首屏缩略图预取、弹层对比度修复）**：`DataDir/notifications.json` 持久已读（≤500、原子写）+ `POST /api/notifications/ack` + `GET /api/notifications?type=&unread=1&limit=`（unread 覆盖全类型、active 优先）；Android 新增通知中心（筛选/已读/link 跳转/已恢复置灰）与 4 步首启向导（可跳过、Prefs 记忆、可重看）；`StartupTrace` 冷启动埋点（20 条、1200/700ms 阈值、安全中心诊断）、`PlaybackStats` 首帧分档、`ThumbPrefetch` 首屏 12 张预热；`ui/theme/Contrast.kt` + `ContrastTest` 8 例，弹层正文 textDim→text（5.06–6.85 → 13.25–15.75）。go test 全绿、Android 981 例。

> **已完成（2026-12-13，服务端 1.18.86 / Android 2.4.78 / Web 2.5.54：性能与可靠性——目录统计走索引、概览增量、宽查询批量 stat、配对协程回收、备份自动演练、空间附件缩略图与文件视图、压缩包重复归档与按需解压、离线提示与缓存）**：目录统计改走索引聚合（2 万文件 warm 3.4×），概览热态≈0ms，宽查询批量 stat 3.3×且顺序不变；`startDiscovery` 用 WaitGroup 回收协程；`BackupDrillDays` 定期演练 + 失败/成功告警；`GET /api/space/attachment/thumb` 图片/视频缩略图 + 双端会话「文件」聚合视图；`archiveFingerprint` + 清理建议 `duparc` + zip `entries` 白名单按需解压；Web/Android 离线横幅与目录缓存回退。go test 全绿、Web 612 例、Android 949 例。
> **已完成（2026-12-13，服务端 1.18.85 / Android 2.4.77 / Web 2.5.53：修对话空间打不开、设备级会话、转发/批量删除/打包下载、ZIP 校验重试、清理一键闭环）**：修老库升级 `no such column: conv_id`（先补列再建索引，新增迁移回归用例）；设备成员键 `dev:<account>:<device>` 支持「同账号设备↔设备」会话；`messages/forward`、`messages/delete {seqs}`、`attachments/zip` 三接口 + 双端多选工具条；打包任务写 `sha256/entries/bytes/size` 并默认校验、解压失败可重试（≤3 次，Web 弹层与任务中心展示）；Web/Android 清理建议支持勾选、全选反选、二次确认后逐项进回收站。go test、Web 578 例、Android 937 例全绿。
> **已完成（2026-12-13，服务端 1.18.84 / Android 2.4.76 / Web 2.5.52：对话空间会话与群聊、附件签名审计、存储清理建议）**：`space_conversations/space_members/space_downloads/space_meta` + `space_messages.conv_id`，旧消息归 `self:<account>`「我的设备」；会话 CRUD/peers/成员校验 403/`unreadByConv`/附件 HMAC 签名 30 分钟 + 下载审计 + 60 条/60s 限流；Web 与 Android 双端会话侧栏、建群选设备、批量下载、复制图片本身；服务端 `GET /api/storage/suggestions`（重复 Top10 / 大文件 Top10 / 730 天未动 Top10）+ Web「清理建议」页签 + Android 建议卡。BL-013 跨设备播放进度复验无缺口。go test、Web 538 例、Android 925 例全绿。
> **已完成（2026-12-13，服务端 1.18.83 / Android 2.4.75 / Web 2.5.51：Android 上传收集箱、分享访问明细）**：Android 补齐「上传收集箱」——列表/新建（目标目录、有效期、文件数、单文件上限、扩展名、可选密码）/链接与二维码/删除/待审核多选归档或丢弃（二次确认），拆出 `ui/inbox/*` 与 `InboxCreate/InboxActions`，新增 `InboxSplitGuardTest` 等 9 例；服务端 `Share.recent` 50 条访问明细（visit/download × ok/password-fail/expired/blocked，UA 截断 120 字节），`/api/shares` 对非管理员非创建者抹明细，新增 `GET /api/shares/access?id=`；Web「访问统计」弹窗展示最近访问明细（`lib/shareAccess.ts` + 5 例）。Android 909 例、Web 520 例 + e2e 42 例、go test 全绿。
> **已完成（2026-12-13，服务端 1.18.82 / Android 2.4.74 / Web 2.5.50：合集筛选下可拖拽、保险箱根层详情补全、系列多选与递归播放）**：Android 合集去掉「有筛选就禁拖」，改按可见块拖、`entryOrderFromBlocks` 只重排可见条目（隐藏条目原位保留）；Web `VaultRootDetail` 补名称/绝对路径/文件数/已占用/容量/百分比/可写性/不可用原因，服务端 `/api/vault/roots` 下发 `dir`+`writable`；Android 系列详情加「选择/完成」批量移除（二次确认，已有 remove 接口）与递归播放/递归展开（≤5 层、仅音视频、文件夹不入队）。Android 899 例、Web 516 例 + e2e 13 例、go test 全绿。
> **已完成（2026-12-13，Android 2.4.73 / vc284：修进合集崩溃）**：两段式合集详情里文件夹块与文件分组块共用 `ownerVpath` 导致 LazyColumn key 重复崩溃；改用 `blockKey()`（`dir:`/`file:`/`grp:`/`leftover`）唯一 key，网格 key 改「序号+路径」，补 `blockKeys_areUniquePerBlock`，Android 全量单测绿。
> **已完成（2026-12-13，服务端 1.18.81 / Android 2.4.72 / Web 2.5.49：保险箱根层单击详情、合集两段式排列、系统信息全部保险箱目录）**：Web 保险箱最外层存储库卡改为「单击=选中并在右侧显示该库保险箱详情（状态/已占用/文件数/百分比/根目录绝对路径）、双击=进入、触摸单击即进入、↑↓+Enter+空格」，与内部条目同语义；Android 合集详情改为两段式——上段平铺全部文件夹、下段按「文件夹1文件→文件夹2文件→根文件」排列并带文件夹小标题，拖拽仍按文件夹/根文件条目落库；设置页「保险箱目录」改为逐个列出所有根（默认主根 + 各存储库 `.linNasVault` 实际路径），复制诊断信息同步。Web 509 例绿、Android 全量绿、e2e vault 12 例过。
> **已完成（2026-12-13，服务端 1.18.80 / Android 2.4.71 vc282 / Web 2.5.48：合集与收藏对齐 Web、封面本地上传、保险箱单击详情/双击打开、系列拖拽排序）**：Android 上一轮误改了没人进入的旧页，本轮改真正在用的 `FavColActivity` 体系——卡片显示封面缩略图（封面优先，退回首个图片/视频条目）、详情按条目手动顺序且每个文件夹后紧跟内部文件、「更多」升级为完整管理（改名、设置封面、**从手机本地图片上传封面到该库 `合集封面/`**、清除封面、添加内容、移除条目二次确认）、合集内长按拖拽排序；Web 保险箱改为单击选中并在右侧显示详情、双击才打开（触摸端单击即开）；Android 保险箱系列支持长按拖拽排序并按系列顺序逐条展开（文件夹 A 的文件 → B → …）。
> **已完成（2026-12-13，Android 2.4.70 / vc281：保险箱默认根修复、合集排序与管理对齐 Web）**：修 Android「默认保险箱 → 读取失败/路径无效」（`VaultRoot.entryPath` 主根被 libId 误判成库根；改为主根恒空串，`vaultBack` 主根回总览，`vaultRawUrl` 参数统一 `path`）；合集新增 `cover` 字段并显示封面；合集内排序改为与 Web 同语义（rank + 组内自然序，文件夹分组、组内手动序）；合集管理补齐改名/设置封面/添加内容/移除条目/拖拽排序，拆出 `CollectionsManage.kt` 守住 520 行护栏。Android 全量 880 例绿（新增 CollectionReorderTest 15、CollectionCoverParseTest 3 等）。
>
> **已完成（2026-12-13，服务端 1.18.79 / Android 2.4.69 / Web 2.5.47：保险箱面包屑、跨库移动、根层列表切换）**：双端面包屑 `保险箱 › 库名 › 子目录…` 可点；`/api/vault/move|copy` 支持跨存储库（EXDEV 复制删源、目录重新加密命名、只读 403 / 库失效 400）；移动/重命名自动改写保险箱系列路径；Web 存储库总览支持列表/网格且系列内文件跟随视图；Android 修「该存储库不可用」误报、弹窗对比度全局修复（`LocalContentColor` + `alertDialogTheme`）；新增 Go 10 例、Android 3 例、Web e2e 断言。
> **已完成（2026-12-13，服务端 1.18.78 / Android 2.4.68 / Web 2.5.46：保险箱根层总览、容量口径修正）**：`GET /api/vault/roots` 与 Web/Android 存储库总览（「保险箱已占用 X / 共 Y」、导入默认源库根、旧路径回落）；服务端容量统一按 `1 << 20`（修掉全站偏小 4.9%）；合集/分享/回收站勾选改悬停显现；侧栏收起气泡字号收紧；合集拖拽 FLIP 260ms + 抬起态；Android 弹窗对比度；新增 Go 2 例 + Android 5 例 + `vault-roots.spec.ts`。
> **已完成（2026-12-13，服务端 1.18.77 / Android 2.4.67 / Web 2.5.45：勾选只悬停显现、保险箱 B 档、多根加固）**：勾选框改裸对勾并默认隐藏、悬停/选中才显现（修掉选中后的白边）；保险箱票据 20 分钟滑动 + 绑定登录会话 + Web 15 分钟闲置自动上锁 + `vault-audit.log`；多根修复 6 项（delete 拦任何根、只读根拒写、导出源失效即失败、导入同名同大小去重、库 ID 不复用、库列表加锁）；Android 对齐 `lib/libName`、`vaultParentPath`、库不可用提示；新增 `vault_hardening_test.go` 5 例、`vault_ticket_test.go` 3 例、`VaultMultiRootTest` 6 例。
> **已完成（2026-12-12，服务端 1.18.76 / Web 2.5.44：勾选常显、封面缩略图、保险箱多根）**：勾选框默认 75% 常显并修正网格选中同色不可见（主色实底 + 白对勾）；`LibraryPickModal` 加 `imagesOnly` 缩略图网格；保险箱改为「每库一个 `<库根>/.linNasVault` 根、共用一把钥匙」，首页汇总多根并标注来源存储库、面包屑显示库名，导入默认落源库根，退出/重进对全部根生效；新增 `server/vault_roots_test.go` 5 例。
> **已完成（2026-12-12，服务端 1.18.75 / Web 2.5.43：选中态与拖拽手感）**：全站选中改「2px 主色内描边 + 12% 主色底 + 名称主色」，`:not(--selected):hover` 排除避免与悬停混淆；修掉文件网格选中后的外圈白缝（焦点环改 offset:-2px）；侧栏收起悬浮标题 11→15px 加粗并移除原生 title；合集拖拽加 FLIP 让位动画（`combo/flip.ts`）。
> **已完成（2026-12-12，服务端 1.18.74 / Android 2.4.66 / Web 2.5.42：合集管理弹窗与桌面式拖拽）**：「合集管理」改弹窗（改名 / 封面 / 增删 / 拖拽排序）；封面可从存储库选或上传（落 `合集封面/`，只记引用不入条目），合集卡片显示封面；合集内容拖拽实时让位；文件浏览选中态加强（主色底 + 内描边 + 名称主色）；侧栏收起悬停改居中图标块；页头与详情标题放大；Android 合集详情长按拖拽排序（`CollectionReorder.kt`）。服务端 `collections.go` 增 `cover` 字段与局部更新校验 + `TestCollectionCoverAndPartialUpdate`。
> **已完成（2026-12-12，服务端 1.18.73 / Android 2.4.65 / Web 2.5.41：Web 视觉动效升级）**：登录页 mesh 极光 + 网格 + 鼠标 spotlight + 呼吸灯；`LnBtn` 扫光与 1px 下沉；全局复选框勾选弹出动画；骨架屏光带；卡片（`LnCard` 支持 `selected`）渐变描边；媒体卡 3D 微倾斜；`LnSpinner` 新增 ring/dots/orbit/bars 四态。改动集中在 `web/src/styles/effects.css` 与 6 个 UI 组件，全部 `prefers-reduced-motion` 兜底。
> **已完成（2026-12-12，服务端 1.18.72 / Android 2.4.65 / Web 2.5.40：合集可用性第二轮）**：合集条目拖拽排序（`POST /api/collections/entries/reorder` + `index.MediaUnderPathsOrdered`，展平区随顺序变）；「合集管理」进入下钻不再无效；统计改为“文件夹数 · 全部文件数”；移除二次确认；单击文件只推详情、勾选才选中、文件夹行整行可点；面包屑可点；Android 上传并行数改读服务端 `maxUploads`（1–16、缺省 3）；保险箱多选导入逐文件隔离失败。Web 新增 `comboOrder.test.ts` 6 例、Android 新增 `VaultMultiUploadGuardTest` 2 例。 
> **已完成（2026-12-12，服务端 1.18.71 / Android 2.4.64 / Web 2.5.39：合集空态与回收站可用性）**：空合集可进入（带「添加内容」CTA）；「加入合集」弹窗即时加载已有合集；回收站统一「彻底删除」文案并把库/时间筛选换成 LnSelect；Android 退出保险箱不再误报「导入失败」（重抛 CancellationException）；Compose 弹窗统一走 `LinAlertDialog` 主题化包装。
> **已完成（2026-12-12，服务端 1.18.70 / Android 2.4.63 / Web 2.5.38：传输限速与并发）**：服务端 `throttle.go`（令牌桶限速 + 动态并发闸门 + 播放活动计数），`/api/settings` 新增 maxUploads/maxDownloads/uploadLimitKBps/downloadLimitKBps/throttleDuringPlayback；播放中限速压到 30%（未设限速 2MB/s 兜底），播放流不限速也不占名额；Web「传输与限速」卡 + Android「服务器传输策略」卡共用同一份配置。
> **已完成（2026-12-11，Web 2.5.37 / 服务端 1.18.69：收藏/合集下钻工具条左右分组）**：按参考截图把 `.combo__bar-l2` 拆成左组 `.combo__filters`（分类胶囊 + 目录工具，flex:1 占满剩余、内部横滚）与右组 `.combo__ops-right`（搜索/批量态/视图/全选/最近/⋯，flex:0 贴右），复用上级页 FileToolbar 范式，只在 embedded 横排、独立页竖排兜底；补左右锚定 E2E 断言，定向 32 例全绿；产物 `release/linNasPro-server-1.18.69-windows-amd64.exe`（17,541,120 字节，subsystem=2，sha256 `23fda464…8de7`）。
> **已完成（2026-12-11，Web 2.5.36 / 服务端 1.18.68：按截图再对齐 + 系列空列表竞态）**：①保险箱批量条从 inline 全宽平条改回「我的文件」同款 fixed 悬浮胶囊（圆角/阴影/可拖动），仍浮在统计行上方，`:offset-bottom=95` 实测 gap 8px；`.vault__foot` 只剩统计行，前一轮的容器查询降级不再需要；②「我的系列」列表改网格封面卡片（对齐「我的合集」的 `AggCard` 节奏），点进系列的内容区加「系列内所有文件 N 项」平铺区（`/vault` 递归 ls，深度 5 / 2000 项 / 并发 4，请求序号防竞态）；③下钻工具条第二行控件顺序改为 胶囊 → 搜索 → 视图 → 全选 → 最近 → ⋯，容器操作收进 `combo-more` 菜单（Teleport 到 body 避免被 overflow 裁），`@recent="toggleRecent"` 接回 BrowseView 原有 recent 弹层；④修「重复进入系列后文件夹为空」——`useSeriesEntries.ts` 把 `watch(seriesDrill)` 改为 watch 路径字符串、`drillSeq` 防竞态、`vt` 未就绪等待重试 5s 超时给错误态、`clearDrill()` 同步清状态，`enter()` push 后显式加载，补 3 条复现用例（含快速连点）；产物 `release/linNasPro-server-1.18.68-windows-amd64.exe`（17,541,120 字节，subsystem=2，sha256 `4615fb73…89d3d8f`）。
> **已完成（2026-12-11，Web 2.5.35 / 服务端 1.18.67：保险箱批量条与系列、下钻工具条、媒体库播放态）**：①保险箱批量条从悬浮改到统计行上方，`SelectionBar` 加 `inline` 模式（static、单行 34px、无拖动），`.vault__foot` 用容器查询在 559px 以下收按钮文字为图标——因为详情栏开/关改的是容器宽度而非视口宽度；「我的文件」悬浮条不动；②`goSeg()` 补退 scope，修系列内面包屑无效；系列卡片加 `series-toggle-select` 勾选框 + 独立 `seriesSel` + 一次确认的批量删系列；`pickRow` 单击只设 `sel` 不再弹批量条，只有勾选/Ctrl/Shift 才选；③`ComboView` 下钻工具条拆两行（`.combo__bar-l1` 面包屑 + `.combo__bar-l2` 工具），第 2 行 nowrap 横向滚动，645px 下 scrollWidth 871/clientWidth 645、行高 42px；④媒体库 `closePlayers()` 补 `deps.playInline.value = false`，一处修复「切类型界面叠加」与「音乐返回无效」；播放按钮播放态再点退出；`pickView` 统一 `closePlayers(false)` 清历史记录；产物 `release/linNasPro-server-1.18.67-windows-amd64.exe`（17,531,904 字节，subsystem=2，sha256 `9dd6bff2…05887b4`）。
> **已完成（2026-12-11，Android 2.4.62：图片查看器回归三段式版式）**：大图区改为顶栏与底栏之间的 `weight(1f)`，不再整屏；`ImageComposeGuardTest` 加版式断言。
>
> **已完成（2026-12-11，Android 2.4.61：图片查看器大图适屏 + 截图策略收窄）**：`ZoomableImageView.onLayout` 兜底适屏；`FLAG_SECURE` 仅保险箱来源；835 例 0 失败。
>
> **已完成（2026-12-11，Android 2.4.60：三屏渲染测试 + Baseline Profile 骨架）**：新增 `MediaScreenRenderTest`/`TransferScreenRenderTest`/`HomeScreenRenderTest` 各 2 例；`docs/BASELINE_PROFILE.md` + `tools/baselineprofile-template/`（未接入构建，等真机）；833 例 0 失败。
>
> **已完成（2026-12-11，Android 2.4.59：存储分析页 composable 拆出 Activity）**：`StorageActivity.kt` 773 → 206 行，15 张卡片与 `StoragePage` 移入 `ui/storage/StorageScreen.kt`（回调参数化：onOpenTrash/onShowFile/onScanDup/onShowDupGroups）；`StorageScreenTest` 2 例 + `StorageScreenSplitGuardTest` 2 例；827 例 0 失败。
>
> **已完成（2026-12-11，Android 2.4.58：检查更新页 composable 拆出 Activity）**：`VersionCheckActivity.kt` 787 → 583 行，正文/待装日志/要点解析移入 `ui/version/VersionScreen.kt`，状态抽成 `VersionUiState`；新增 `VersionScreenTest` 5 例 + `VersionScreenSplitGuardTest` 3 例；831 例 0 失败。
>
> **已完成（2026-12-11，Android 2.4.57：C1 第二页 图片查看器 Compose 化）**：删除 `activity_image.xml` 与 findViewById 顶栏/底栏，改由 `ui/image/ImageScreen.kt` 的 `ImageTopBar`/`ImageBottomPanel`/`ImagePageHost` 承载，保存/详情/收藏收进顶栏、非网络图自动置灰；pager 与自绘缩放/GIF 原样保留并经 `AndroidView` 挂载；新增 `ImageScreenTest` 4 例 + `ImageComposeGuardTest` 4 例；815 例 0 失败。
> **已完成（2026-12-11，Android 2.4.55：Compose 测试底座 B3 前置）**：①新增 `ui/testkit/ComposeTestKit.kt`——`LinNasTestTheme`/`setContentThemed`（真实主题 + 主题底色）、`MainDispatcherRule`（Main 换测试调度器并复位）、`Fixtures`（固定 mtime/尺寸）；②`ComposeTestKitTest` 5 例自检（含独立 `MainDispatcherRuleTest`：Main 上 `launch` 必须排队、推进后才执行）；③`TrashScreenTest` 首个改用底座；④ANDROID_TESTING.md 增章节；800 例 0 失败、截图比对与 lint 通过。
> **已完成（2026-12-11，Android 2.4.54：截图回归基线 B1）**：①`me.png` 确实漂移（账号与安全 3→4 行），重录后连跑两次 verify 通过；②基线按 OS 分目录（Windows `snapshots/`、CI `snapshots-linux/`），因为像素比对受字体栅格化影响；③CI verify 步骤改 `continue-on-error`，失败时自动录制 + 上传 `roborazzi-linux-baselines` artifact + `::error::` 明确提示；④新增 `ScreenshotBaselineGuardTest`（基线≥40/分目录/CI 真跑 verify）；⑤ANDROID_TESTING.md 增截图回归章节；794 例 0 失败、lint 通过。
> **已完成（2026-12-11，Android 2.4.53：A 组质量小修）**：①扫码 claim 失败按 HTTP 状态分流——`ApiException` 增 `val code: Int = 0`，`apiFailure`/401 传真实码，`MainActivity` 5xx→`ui_server_error`、403→`ui_no_permission`、其余→码失效，两条文案中英双份；②删 `LinNasClient.kt` 连写 4 遍的 KDoc；③`TypographyGuardTest` 扫描根 `ui/`→`app/`（排除 `compose/LinNasDesign.kt`），基线 425→**86**（实测：ui/ 8 + ui/ 外 57 等），棘轮恢复有效；④新增 `PairErrorMessageGuardTest` 3 例；⑤791 例 0 失败、lint 通过，APK sha256 `7adcef5c…2353e1a9e`。
> **已完成（2026-12-11，Android 2.4.52：保险箱页控制器拆分为五文件）**：①`VaultActivity.kt` 1593→438 行，拆出 `VaultLockPrompt.kt`（9 个解锁/密码/生物识别）、`VaultListCore.kt`（12 个列表/批量/进度/新建/改密）、`VaultOpeners.kt`（10 个打开/播放/收藏夹/菜单/详情）、`VaultTransferOps.kt`（22 个打包/批量/下载/导入/任务轮询），全部以 `internal fun VaultActivity.xxx()` 挂回；②`watchVaultTask` 保持 suspend、`TAG` 改 `VaultActivity.TAG`；③新增 `VaultSplitGuardTest`（≤520 行），4 个旧护栏改合并读取；④回归 788 例 0 失败、lint 通过，APK sha256 `ad2bba0a…6a8fa14ac`。
> **已完成（2026-12-11，Android 2.4.51：空间页控制器拆分为五文件）**：①`SpaceActivity.kt` 1606→494 行，拆出 `SpaceMessageList.kt`（19 个渲染/气泡/附件行）、`SpaceComposeSend.kt`（12 个发送/上传重试/SSE/拉取）、`SpaceSelectSearch.kt`（21 个多选/搜索/消息动作）、`SpaceAttachmentOps.kt`（11 个播放/保存/清理），全部以 `internal fun SpaceActivity.xxx()` 挂回；②嵌套 `PendingSend`/`Prepared` 保持嵌套、外部文件限定引用，`lateinit` 探测改走 `selBarReady()`/`boxReady()`；③新增 `SpaceSplitGuardTest`，`SheetMigrationTest`/`TokenUrlTest`/`SheetUnificationGuardTest` 改合并读取，i18n 基线按新文件重分配；④回归 785 例 0 失败、lintDebug 通过。
> **已完成（2026-12-11，Android 2.4.50：文件页控制器拆分为五文件）**：①`ui/tabs/FileTabController.kt` 1737→985 行，按职责拆出 `FileTabBatchOps.kt`（24 个批量/新建/上传/压缩/媒体隐藏）、`FileTabSortView.kt`（14 个排序/视图/磁盘/上传来源/筛选）、`FileTabDirPicker.kt`（6 个目录选择浮层）、`FileTabVaultTransfer.kt`（7 个移入保险箱），全部以 `internal fun FileTabController.xxx()` 挂回、调用点零改动；②新增 `FileTabSplitGuardTest`（主文件 ≤1050 行 + 关键函数在位 + 不得复制回主文件），并把 9 个读取该文件的旧护栏改为合并读取五文件、断言文本不变；③回归 782 例 0 失败、lintDebug 0 error，产物 APK sha256 `4e85aa95…6309948b8`。
> **已完成（2026-12-11，Android 2.4.49：FavColActivity 拆分为五文件）**：①`FavColActivity.kt` 2066→842 行，按职责拆出 `FavColCards.kt`（16 个卡片/行组件）/`FavColDialogs.kt`（18 个整理动作与 Compose 弹层）/`FavColAddPanel.kt`（添加内容面板）/`FavColActions.kt`（14 个打开与合集导航），全部以 `internal fun FavColActivity.xxx()` 扩展函数挂回；②只放宽 `ui`/`sheets`/`client`/`load`/`loadFolder`/`openFolder` 六个成员与 `UiState` 为 internal；③顺带清掉拆分积累的 lint 债务（三文件补 `@file:OptIn(UnstableApi)`，60 errors → 0）；④护栏：`SheetMigrationTest`/`FeedbackAndTicketGuardTest` 改合并读取，新增 `FavColSplitGuardTest`；回归 779 例 0 失败、lintDebug 通过。
> **已完成（2026-12-11，服务端 1.18.66 / Android 2.4.48：上传自动重试 + 断点续传；播放器拆分批四）**：①服务端 `POST /api/upload/init` 支持可选 `uploadId` 续传，`reserve()` 对「同账号+同目录同名+同大小且 .part 仍在」的活跃会话直接复用（不再产生「名字 (1)」新会话）；②客户端分片失败退避重试（1/2/4/8/16/30s，≤6 次），每次重试先 `/api/upload/status` 核对已收字节再 `seekInput` 续传，429 按 Retry-After，暂停/取消/4xx 不重试；③`UploadService` 持久化 `uploadId` 并整任务重试 2 次；④播放页再拆 `PlayerPlaylistFlow.kt`（播放列表/选集推进）与 `PlayerMediaInfo.kt`（简介/清晰度/倍速），主文件 1272→1105 行；⑤护栏 `UploadRetryPolicyTest` 4 例 + `UploadResumeGuardTest` 2 例 + 服务端 3 例，`PlayerControllerSplitGuardTest` 阈值 1500→1150；产物 exe sha256 `e6dde15e…c297f183`、APK sha256 `f878f195…c4d8fc1c`。

> **已完成（2026-12-11，Web 2.5.34 / 服务端 1.18.65：聚合范围顶部两行 + 保险箱统计行贴底）**：①「我的收藏 / 我的合集 / 文件分享 / 回收站」顶部改两行——第 1 行范围路径 `全部存储库 › 我的收藏`（`browse__head-l1--agg`，图标随 `aggInfo.ic` 切换，未套 `Breadcrumb` 组件以免引入 `/libId` 路径语义），第 2 行工具条 `browse__head-l2--agg`（类型胶囊 + 搜索 + 排序 + 升降序 + 视图 + 全选 + 右端「最近」），与「我的文件」逐控件对齐；②保险箱 `.vault__body` 由块级流改 `display:flex; flex-direction:column`（子块 `flex:0 0 auto`、`.vault__stats` 加 `flex:0 0 auto`），`margin-top:auto` 生效后统计行贴内容区底部，修掉上边框压文件的观感问题；③E2E 补断言（路径行 y 严格小于工具条行 y、`recent-btn` 与 `.ftb__filters` 同 y、统计行距最后一张卡片 > 120px）；产物 `release/linNasPro-server-1.18.65-windows-amd64.exe`（17,522,176 字节，subsystem=2，sha256 `9c58ad92…79469f`）。
> **已完成（2026-12-11，Android 2.4.47：PlayerController 拆分第三批）**：①手势装配 / 长按倍速 / 亮度桥接 / 快进快退 / 播放错误面板 / 重试 / 外部播放器共 9 个函数约 130 行搬到 `PlayerGestureAndError.kt`，仍以扩展函数挂回，主文件 1419→1272 行；②只放宽 6 个成员可见性（`videoW`/`videoH`/`audioManager`/`showControls`/`toggleControls`/`togglePlay`）；③护栏 `GestureTuningGuardTest`、`SheetUnificationGuardTest` 改三文件合并计数，i18n 基线 20→13 + 新文件 6，`PlayerControllerSplitGuardTest` 增第三批断言；回归 0 失败、lint 通过。
> **已完成（2026-12-11，Android 2.4.46：PlayerController 拆分第二批）**：①再搬 21 个函数约 296 行进两个新文件——进度/转码/媒体准备 → `PlayerProgressTranscode.kt`（10 个），全屏/旋转/画面比例/画中画 → `PlayerWindowController.kt`（11 个），仍以扩展函数挂回，主文件 1716→1419 行；②两个文件放根包 `com.linnaspro.app`（直接调 `client.*`，按 DataAccessGuard 不属 ui 层）；③护栏更新（P2 / DbThreading 合并读取、i18n 基线 33→20 + 新文件 3/10、新增 `PlayerControllerSplitGuardTest` 锁 ≤1500 行与关键函数）；回归 0 失败、lint 通过。
> **已完成（2026-12-11，Web 2.5.33 / 服务端 1.18.64：保险箱交互与浏览体验收尾）**：①保险箱底部进度行压缩到 26px、侧栏「我的系列」改「我的合集」同层级单入口（不再展开具体系列）、顶部工具条两列 grid 单行、系列分类 chip 从 `</style>` 后移回 scoped style 改分段胶囊 + 数量徽标；②保险箱多选复用「我的文件」底部悬浮条 `SelectionBar.vue`（移动/复制/导出/打包/加入系列/删除），勾选框可点，普通点选与 Ctrl/Shift 多选逻辑保留，删原 `.vault__batch`；③聚合工具条 `nowrap` 横向滚动、按类型页滚动自动追加下一页，`KindBrowser` 加载更多按钮加 `data-testid="type-load-more"`；④E2E 断言同步（`aggregate` / `vault-batch` / `vault-series-layout`）；产物 `release/linNasPro-server-1.18.64-windows-amd64.exe`（subsystem=2，sha256 `4470f056…64bcb`）。
>
> **已完成（2026-12-10，Android 2.4.45：PlayerController 拆分第一批）**：①22 个弹层函数（选集/倍速/字幕/音轨/更多/设置/通用选项/睡眠定时，约 430 行）搬到 `ui/player/PlayerSheetsController.kt`，以扩展函数挂回 `PlayerController`，主文件 2204→1716 行，仅留播放内核；②42 个共用成员 private→internal，companion 常量同步；③ui 层不直连 client——字幕列表/绝对 URL 由主类 `fetchSubtitleTracks()`/`absoluteUrlOf()` 代转；④护栏更新（SheetUnification 合并两文件计数、FeedbackAndTicket/P2 断言合并、i18n 基线 36→33 + 新文件 3）。回归：771 例 0 失败、lintDebug 通过。
> **已完成（2026-12-10，Web 2.5.32 / 服务端 1.18.63：隐私保险箱改造收尾）**：①P0/P1 落地——导入进度移入内容区底部统计行、页头会话倒计时与旧文件检测、重复副本批量删除二次确认、非目录范围键盘导航与 Backspace 返回语义、两行工具条与三栏宽屏节奏；②P2 功能闭环——Ctrl/Shift/⌘ 多选与批量移动/复制/导出/打包/加入系列/删除，`GET /api/vault/flat` 服务端分页/筛选/统计替代前端 2000 项递归，系列播放全部/图片幻灯片与左栏快捷系列；③P3 性能——弹窗按需挂载、重复扫描接 `PollBackoff`、失败缩略图 LRU 上限；④回归：`go test ./...`、`vue-tsc -b`、`npm run test -- --run`（69 文件 488 例）、保险箱 e2e 17 例全绿，新增 `vault_flat_test.go` 与 `useVaultSelection.test.ts`；产物 `release/linNasPro-server-1.18.63-windows-amd64.exe`（subsystem=2，sha256 `b091323e…befeb`）。
>
> **已完成（2026-12-10，Android 2.4.44：继续观看滑移除 + 播放器空态）**：①媒体页「继续观看」卡片左右滑露出移除背景，松手即删除服务端播放进度（复用 `POST /api/playback` position=0 删除分支，本地立即消失 + toast）；②播放器字幕/音轨二级面板无可选项时渲染统一 `EmptyStateView` 空态（附「字幕放视频同目录自动识别」提示），选集面板搜索无结果同样换插画空态，横屏面板同步；③新增护栏 `WatchSwipeGuardTest` 4 例（滑除走服务端分支 / 禁硬编码色 / 空态与双语文案）。回归：Android 全量 771 例 0 失败。

> **已完成（2026-12-10，Web 2.5.31 / 服务端 1.18.62 / Android 2.4.43：个人中心细节修复 + 本地相册上传）**：①Web 顶栏「个人中心」菜单项用 `:deep()` 压过 LnBtn 的 `justify-content:center`，改为与其他项左对齐；②设置页用户管理补上卡片底色/描边/圆角（此前是唯一没套 `SettingsSection` 的视图）；③Android「我的」顶部卡改显示真实头像（无头像回退首字母），`MeResp` 补头像/显示名字段并将相对路径拼成带 token 绝对直链，单用户模式走 `/api/auth/profile` 补取；④Android 个人中心「无效选项」根因是 `SubRow` 无条件渲染 chevron，改为仅可点行显示箭头，并修显示名编辑草稿为空；⑤双端加本地相册上传（Web file input + Android `PickVisualMedia`），共用 1:1 裁剪 → 上传链路。回归：Go/Vue/Vitest 484/e2e 242/Android 全量通过。
>
> **已完成（2026-12-10，Web 2.5.30 / 服务端 1.18.61 / Android 2.4.42：个人中心 + 用户管理）**：①服务端新增 `/api/auth/profile`（GET/POST）与 `/api/auth/avatar`（GET/POST/DELETE），头像是端上选图裁 256×256 后上传，落 `DataDir/avatars/{id}.jpg` + 版本号破缓存；②修用户管理真 bug——`handleUsersUpdate` 不接 `disabled`（Web 停用按钮空操作），补 `SetDisabled` + 停用吊销会话 + 最后 admin 不得降权 + 禁自停用/自删 + 重置密码强制改密；③Web 新路由 `/#/profile`，头像从存储库按类型选取、裁剪上传、显示名编辑，顶栏头像接入，用户管理列表对齐；④Android `ProfileActivity` + `DirBrowserSheet` 图片模式 + 裁剪上传，我的页入口与用户管理对齐；⑤双语文案与审计。回归：Go/Vue/Vitest/e2e/Android 全量通过。
>
> **已完成（2026-12-10，Web 2.5.29 / 服务端 1.18.60：目录静默同步两处真缺陷）**：①`store.refresh({silent:true})` 不再把翻过页的 entries 砍回首页 2000（按已加载条数取首页，服务端仍限页时保留尾部），选中按合并后的列表清理，不再静默丢后几页的选中；②silent 失败只记 `syncError` + 页头轻提示「同步失败，仍显示上次列表」与重试按钮，不再 `exists=false` 触发整页 LnErrorState，非静默刷新行为不变；③轮询 4s→10s，失败 8/16/32s 退避，后台不请求、回前台立即刷；④`invalidateOverview()` 只在非 silent 刷新时调用，避免轮询把 5s TTL 一直打掉。回归：Vitest 484 例、e2e 237 例全绿。
>
> **已完成（2026-12-10，Android 2.4.41 / vc252：B. Android 体验收尾四项）**：①B1 播放器 5 个竖屏弹层关掉 Material 拖拽（`isDraggable = false`），下拉统一走共享 `SheetDrag`；②B2 文件页排序从 View `PopupMenu` 改 `ChoiceSheet`（带勾选，新增 `files_sort_by` 文案）；③B5 空间附件保存目录改 `DirBrowserSheet`（面包屑/回上级/当前目录保存），不再层层重开 ActionSheet；④B6 5 处 `LinNasType.TITLE` 标题补 `maxLines=1`+Ellipsis、`HeaderTextButton` 加省略与 160dp 限宽；新增 `SheetUnificationGuardTest` 3 例 + `LargeFontGuardTest` 4 例，Android 全套 126 suite / 767 例 0 失败。
> **已完成（2026-12-09，Android 2.4.40 / vc251：质量基线 A3+B3+B4 / 服务端分享票据 C3）**：①A3 `LintGateTest` 3 例把 lint 锁成真门禁（`abortOnError`+CI 调 `:app:lintDebug`+基线 487 只减不增）；②B3 `rememberSaveable` 3→7 处（播放器两个搜索框、保险箱菜单、两个目录选择面板的路径/名称），`RememberSaveableGuardTest` 2 例；③B4 `ThemeColors` 兜底色改取 `?android:attr/textColorSecondary`，`ThemeFallbackGuardTest` 2 例；④C3 服务端新增 `share_ticket.go`：分享下载改为 60 秒一次性票据（`POST`-less：`/api/share/{id}/ticket` 签发、`/api/sl/{ticket}` 兑换即焚、扣次数、支持 Range），`/api/share/{id}/raw?dl=1` 一律 403，11 例新测 + 2 例改写；服务端 1.18.55 exe 已出包并从干净工作树冒烟验证票据端点；Android 全套 760 例 0 失败。
> **已完成（2026-12-09，Android 2.4.39 / vc250：手势自定义档位 + 配对票据复核）**：①`PlayerSettingsStore` 增 `brightSens`（`player_brightness_sens`）与 `longPressIdx`（`player_longpress_speed`），`brightFactor`/`longPressFactor` 分别取值；②`PlayerGestureController` 增加 `brightSensitivity` 回调，亮度改用独立系数，音量保持 `sensFactor`；③`startLongPressSpeed()` 改读 `settings.longPressFactor`（原来写死 `2f`），提示随之显示实际倍率；④设置面板增「亮度灵敏度」「长按临时倍速」两段（`PlayerSettingsSections` 扩参，竖屏玻璃卡与横屏右侧面板同步），`applyPlayerSetting` 新增 group 4 / 5；⑤新增 `GestureTuningGuardTest` 4 例、`PlayerSettingsStoreTest` +2 例，753 例 0 失败。另复核「配对二维码一次性票据」：`paircode.go` 120 秒 TTL + `Take` 单次消费 + claim 换会话，10 例 Go 单测已在位，**无需新增代码**；残留的只是 ≤2.4.27 老客户端的兼容升级路径，记录待大版本移除。

> **已完成（2026-12-09，Android 2.4.38 / vc249 + 服务端接口：一次性直链 / 字幕样式 / 提示收口）**：①评审安全 #16 落地——`server/dlticket.go` 新增内存票据表（`issue` 顺带清过期、`redeem` 兑换即删），`POST /api/downloads/ticket` 校验 `cfg.Resolve` + 保险箱/排除/回收站后签发 60 秒票据，`GET /api/dl/{ticket}` 走 `publicAPI` 免 token 链、兑换后再次校验并 `ServeContent` 支持 Range；Android `ClientFiles.downloadTicketUrl()` 签发后复制绝对 URL，`FileDetailActivity`/`FavColActivity` 的「复制直链」改走它、失败才退回 `rawUrl`。②字幕样式：`PlayerSettingsStore` 增 `player_subtitle_bg`（0/1/2），`PlayerUiState.subtitleBg`、`PlayerSettingsSections` 第四段、`applyPlayerSetting(3, …)`，`applySubtitleStyle()` 同时 `setFractionalTextSize` + `CaptionStyleCompat`（白字/描边/底色）。③`FeedbackAndTicketGuardTest` 4 例钉住「直链走票据 / 字幕背景持久化 / 不得 Toast / 空态单一实现」，服务端 `dlticket_test.go` 6 例。Android 747 例 0 失败，`go test ./...` 通过；服务端未升版本、未出 exe（工作树里有并行会话的服务端改动），接口随下次服务端发版生效。

> **已完成（2026-12-09，Android 2.4.37 / vc248：上传改走系统照片选择器）**：①`MainActivity` 新增 `pickVisual`（`ActivityResultContracts.PickMultipleVisualMedia(100)`，`PickVisualMedia.ImageAndVideo`），FAB 改为先弹 `FileTabController.showUploadChooser`——「照片和视频」走 Photo Picker（免存储权限，13 以下由 AndroidX 退化文档选择器）、「其他文件」仍走 SAF 多选；选中即 `enqueueUpload` 并切传输页。②`BackupActivity.ensureMediaPermission` 改 `RequestMultiplePermissions`：33+ 申请 `READ_MEDIA_IMAGES/VIDEO`，34+ 再加 `READ_MEDIA_VISUAL_USER_SELECTED`（部分授权也能备份），仅在开启备份 / 立即备份时触发；清单补 `READ_MEDIA_VISUAL_USER_SELECTED`。③新增 `PhotoPickerGuardTest` 4 例（上传必须走 Photo Picker、`MainActivity` 不得出现 `READ_MEDIA_*`、只有 `BackupActivity` 能申请全库权限、清单声明带 `maxSdkVersion=32`）。全套单测 743 例 0 失败；产物 `release/linNasPro-2.4.37-release.apk`（sha256 `128c3e34…73a1`）。

> **已完成（2026-12-09，Android 2.4.36 / vc247：缩略图收口 / 保险箱系列连播 / 进程恢复）**：①新增 `ui/Thumbs.kt` 把缩略图解码统一到控件尺寸（`thumbRequestSize` 未测量回退 256、夹 64..1024，`loadThumb` 走 `INEXACT`），8 处加载点改道，`ImageLoader` 显式 `memoryCache(maxSizePercent(0.25))`——此前按原图解码，几十张同屏内存峰值高。②`seriesQueueOf()` 按系列内顺序组音视频队列，`openSeriesEntry` 分派到 `startSeriesPlayer`（`EXTRA_PLAYLIST`/`EXTRA_PLAY_INDEX`，播完自动下一条）与 `openSeriesImages`（整组看图）——此前只按同目录兄弟文件组队列，跨目录系列播完即停。③进程被杀后回到原处：文件页 `MainActivity.onSaveInstanceState` 存 `file_vpath` + `FileTabController.restorePath`（libs 到位后重建库与逐级面包屑再 `loadDir()`），保险箱存 `STATE_VAULT_PATH`；只记路径不记密码。护栏：`ThumbLoaderGuardTest` 2 例、`ThumbRequestSizeTest` 4 例、`VaultSeriesLogicTest` 系列队列 2 例；全套单测通过，产物 `release/linNasPro-2.4.36-release.apk`（sha256 `89843378…72d08`）。

> **已完成（2026-12-10，分享卡两态重做 + 下钻分隔线，Web 2.5.28 / 服务端 1.18.59）**：①`.browse__comboslot` 补 `border-bottom` + `--l-surface` 底色（上一批挪位置时漏搬样式）。②分享列表改两行式 flex：名称 + 图标操作在第一行，来源/状态/字段在第二行——此前 grid 定义 5 列但有 6 个子项，操作列落进隐式列、五个文字按钮竖成一摞，名称被压成「家…」。③分享网格改「勾选+状态标」顶部行 + 图标 + 名称 + 元信息 + 分隔线 + 操作，撤销不再挂红框。④testid 与 `.sharecard__check` / `.sharecard__status` 钩子全保留，三套相关 e2e 61 例原样通过。回归：全量 e2e **236 例全绿**。
> **已完成（2026-12-10，全模块审查后第四批：规模性能，Web 2.5.27 / 服务端 1.18.58）**：①类型页虚拟滚动——复用 `virtualWindow`（阈值 120），只渲染可视区 ± overscan + 等高占位，`measureTypeRows()` 量行高与列数，`ensureTypeRendered()` 让键盘 `End` 先滚再定位；缩略图请求量随之被限流。②列表态缩略图按显示尺寸取图（列表 96px / 网格 320px，此前一律 320px）。③10 个常驻弹窗改「首次打开才挂载」（`lazySeen` + `flush:'sync'` 的 watcher），关闭动画仍走 `LnModal` 的 Transition。④抽 `useComboDrill`：下钻改为从 `?drill=` 派生的 computed，消掉 scope watch / drill watch 的声明顺序依赖，8 例单测。⑤抽 `useBrowseBatch`：批量进度与失败重试状态机，6 例单测。⑥顺带修网格行高测量漏洞（切视图不重新测量导致 `itemH` 停在 54px、滚动条撒谎）。⑦修下钻标题层级：页头常驻「我的收藏 / 我的合集」，容器名降为 `h2` 回到工具条那一格。回归：Vitest **68 文件 478 例**、`vue-tsc -b`、全量 e2e **236 例全绿**。
> **已完成（2026-12-09，全模块审查后第三批：操作闭环，Web 2.5.26 / 服务端 1.18.56）**：把「能点但走不闭环」的五条补上，另修四处下钻/选中态。①目录内搜索：工具条新增「在本目录内搜索…」，关键词存 `store.keyword` 且**不持久化**（`open`/`enter`/`goUp`/`jump` 四处换目录清空），`viewEntries` 先类型后关键词过滤、缓存键含 keyword；空态分「只搜索 / 类型+搜索 / 只有类型」三种说法并给「清除搜索」。②类型页键盘导航：`typeNavEnabled` 与文件列表、聚合范围三套互斥，↑↓ 落位（未选中正向取首项、反向取末项）、Home/End、Enter 打开，弹窗/播放器/查看器打开时让位。③批量失败逐项重试：`runPerItem` 收集 `failedPaths`，有失败时进度条不收起并挂 `batch-retry`（只重跑失败项）/`batch-dismiss`。④移动/复制撤销：成功走 `toastAction`，移动按原目录搬回、复制删副本（进回收站）。⑤下钻写入路由栈：`?drill=kind:id`（`aggNav.drillParam/parseDrillParam/drillQuery`）承载状态，刷新保持、后退退出、可分享；界面仍页内展开不换 path；自己 push 的走 `back()`、深链进来的摘参数；容器名不入 URL，由已加载行回填。⑥下钻标题行不再消失（收藏夹/合集各一条）：页头保留、`browse__pagehead--combo` 只把 Teleport 槽换进标题行，`ComboView` 工具条重排为「标题行 + 工具行」。⑦全部文件网格选中态去掉「小方块」：`outline` 2px→1px（2px + offset -1px 会有一线落在圆角外）。⑧根范围视图切换贴右：抽 `ViewSeg.vue`，按 `recent-btn` 之后最后一项渲染，裸 button 回到 309 基线。回归：Vitest 66 文件 **464 例**、`vue-tsc -b`、全量 e2e **235 例全绿**；新增 `batch3-loop.spec.ts` 4 条门禁、改写 2 条下钻用例、`aggNav.test.ts` +4 例。**后续批次**：④规模性能（类型页虚拟滚动与缩略图限流、弹窗按需挂载、BrowseView 再拆 composable）。
> **已完成（2026-12-09，全模块审查后第二批：内容语法统一，Web 2.5.25 / 服务端 1.18.54）**：把「同一件事在不同地方三种写法」收干净。①左栏库项右侧从「已用容量」改成文件数，与全部文件/按类型/收藏/合集/分享/回收站同一口径，容量进 `title` 与详情面板；`driveOf()` 只对 Windows 路径返回盘符，Linux/macOS 路径不再被拼成「本地 · 名称」，盘符改成独立小标。②库页三套自造状态标（`.pill` / `.pill--off` / `.pill--kind` / `.libcard__badge`）与文件条目的 `fe__hide` / `feg__hide` 全部改走 `AggStatusTag`（离线 warn、只读 neutral、介质类型 info、隐藏 neutral），`mediaType=Unspecified` 不再渲染空壳。③扁平化收口：`LibraryGrid` / `FileEntry` 的悬停与选中态 4 处 `box-shadow` 换成描边 + 底色 + `outline`，工具条视图切换去投影改内描边，文件卡图标区的 `radial-gradient` + `soft-light` 换成单层 `color-mix` 淡染。④窄列优先保库名：名称列 `1.8fr`、容量列 160→124px，列表行容量文案去掉「已用 / 共」（`aria-label` 保留完整说法），状态标 `flex: none` 不被压成「离…」。⑤服务端代码未动，因 UI 内嵌重出包。回归：Vitest 66 文件 460 例、`go test ./...`、`vue-tsc -b`、全量 e2e **231 例全绿**；新增 2 条门禁（左栏计数口径与盘符标、库页 `data-status` 在列表/网格一致）。**后续批次**：③操作闭环（目录内搜索、类型页键盘、批量失败逐项重试、移动/复制撤销、下钻进路由栈）；④规模性能（类型页虚拟滚动与缩略图限流、弹窗按需挂载、BrowseView 再拆 composable）。**裸 button 棘轮**当前正好顶在基线 309，本批未新增也未下调，需单独一轮做迁移。
>
> **已完成（2026-12-09，全模块审查后第一批：目录深链 + 详情面板，Web 2.5.24 / 服务端 1.18.53）**：先纠正范围——「我的文件」是整个模块（左栏范围 / 文件浏览主区 / 跨库类型页 / 四聚合范围 / 详情与多选 / 操作层，约 1.1 万行），四范围只是其中一块。①`browseRoute.ts` 管 `?lib=&path=`：URL → store 支持同库 path 变化（前进/后退/手改地址），store → URL 进目录用 push 留历史、显式跳转用 replace 不重复；聚合/类型页/合集下钻不接管，其它 query 保留。②`DetailPanel` 空态真正渲染已算好的文件夹数/文件数/合计，全 0 时不渲染；图片/视频与类型行出真实缩略图，失败回退图标。③服务端代码未动，因 UI 内嵌重出包。回归：Vitest 66 文件 460 例、`go test ./...`、`vue-tsc -b`、全量 e2e **229 例全绿**；新增 3 条深链、2 条详情门禁。**后续批次**：②内容语法统一（类型页/库页接状态标与空态、工具条去阴影、左栏计数口径、降裸 button）；③操作闭环（目录内搜索、类型页键盘、批量失败逐项重试、移动/复制撤销、下钻进路由栈）；④规模性能（类型页虚拟滚动与缩略图限流、弹窗按需挂载、BrowseView 再拆 composable）。
>
> **已完成（2026-12-09，「我的文件」第一批：筛选下沉 + 三态统一，Web 2.5.23 / 服务端 1.18.52）**：①`server/aggregate_filter.go` 给四个聚合列表加 `q/kind/lib/from/to`，先过滤再分页；`writePageJSON` 在「显式分页或显式筛选」时下发元信息，老契约不变；回收站只在筛选需要时读 `.meta`，只算当前页。②前端 `currentAggQuery()`/`aggQueryKey()` 把筛选纳入缓存键与 `aggLoadSeq`，关键词 220ms 防抖、下拉即时，深链翻页在筛选态下不再空转，分页条文案同步。③`AggStatePane.vue` 统一四范围加载骨架 / 失败重试 / 空态；已有数据时失败改成内联错误条并保留列表（错误期间跳过没生效的筛选，避免误报空态）。④`AggStatusTag.vue` 统一失效角标 / 分享状态 / 回收站剩余时间为「图标 + 文案 + 语义色 + data-status」，剩余列随图标宽度调宽。⑤`AggScopeView` 统一密度：缩略图卡 180→132px、信息卡 260→220px，`min(列宽,100%)` 防窄屏溢出，分享列宽从 `BrowseView` 的 `:deep` 收回归属组件。回归：Vitest 65 文件 456 例、`go test ./...`、`vue-tsc -b`、全量 e2e **224 例全绿**；新增 2 条一致性门禁。
>
> **已完成（2026-12-09，「我的文件」D 组服务端分页，Web 2.5.22 / 服务端 1.18.51）**：①`server/pagination.go` 统一解析可选 `limit/offset`（上限 500，不传即全量），四个聚合列表接口 `favorites/collections/shares/trash` 接入；分页元信息只在显式分页时下发，老调用契约不变。②收藏/合集先切片再 enrich，分享只构造当前页 DTO，回收站 `listTrashPaged` 用 `.meta` mtime 排序、只 read 当前页 meta，避免为排序读全库。③Web 侧 50 条一页，`agg-load-more` 独立分页条 + 缓存保留已加载页 + 按 key 去重 + 深链自动翻页；筛选仅对已加载部分生效并在界面明示。④兼容旧 mock 的裸数组与 `{items}` 两种响应，放宽相关 e2e mock 的查询串匹配；e2e 旧「聚合不显示分页条」门禁改为断言 `load-more`/`agg-load-more` 都不出现（小数据时不分页）。回归：Vitest 65 文件 454 例、`go test ./...`、`vue-tsc -b`、全量 e2e **221 例全绿**；新增 6 例 Go 单测、3 例前端单测、2 条聚合分页 e2e。
>
> **已完成（2026-12-09，「我的文件」四范围第三批，Web 2.5.21 / 服务端 1.18.50）**：①回收站筛选——`trashFilter.ts` 按库 + 删除时间（今天/7d/30d）过滤，切 scope 复位、6 例单测。②恢复位置——单条与批量共用恢复弹窗（回原位置 / 指定目录），目录选择器走 `pickMode='restore'`；服务端 `handleTrashRestore` 接可选 `dest`，复用 `cfg.Resolve` 校验跨库/保险箱/排除/只读，`trash_restore_dest_test.go` 2 例。③卡片语法——`ShareCard` 网格改为缩略图区 + 标题 + 状态标 + 一行元信息（字段移入统计弹窗，保留全部 testid）；收藏夹段加可折叠小节头 `favfolder-section`。④访问明细——服务端 `RecordVisitUA` 记截断 120 字符的 UA，分享统计加「访问设备」；详情面板「打开/管理」置顶（原本就是 `aggOpenLabel` 先渲染，本批用 e2e 钉死）。**刻意没做 7 天趋势曲线**：服务端没有按天访问日志，不造假数据。回归：Vitest 64 文件 451 例、聚合 e2e 36 例全绿。同日修正媒体模块两条 e2e 的过期假设（胶片条 mock 补 `offset/limit` 切片；文件夹「加载更多」保持收起、展开后可见新项，不再要求自动展开），**全量 e2e 219 例全绿**。

> **已完成（2026-12-09，「我的文件」四范围第二批，服务端 1.18.50 / Web 2.5.20）**：①聚合键盘与深链——复用 `useHotkeys` 但作用域互斥（`navEnabled` 加 `!aggScope && !typeKind`，聚合侧 `aggNavEnabled`），↑↓ 光标同步详情/滚动/`?id=` 深链、Home/End、Enter、Ctrl+A、Delete 按范围映射（`aggNav.ts`）；四张卡加 `data-agg-key` 供定位与 e2e。②空态/紧迫度/二维码——四个 scope 空态注入 `agg-empty-cta`；`remainTier` 分级配色（不自动清理时一律 calm）；服务端新增 `GET /api/shares/qr?id=`（`security.go` + `share_qr_test.go`），分享码不进日志，前端 `shareQrUrl` + 弹窗。③封面治理——`coverLimiter.ts` 并发 4 + 首屏预算 12（切 scope 重置、缓存命中不占额），`useCover` 接入，`qa` e2e 钉死 30 张卡 ≤12 次 ls。回归：Vitest 63 文件 445 例、`go test ./...`、`vue-tsc -b` 全绿；裸 `<button>` 棘轮 313 → 309（分享列表 5 个按钮改 LnBtn）。全量 e2e 212 例有 2 例媒体模块失败（胶片条 60 vs 120 / 文件夹加载更多），与本批无交集。

> **已完成（2026-12-10，转码带字幕，服务端 1.18.57）**：mkv 等容器内嵌软字幕在转码路径（无法直接流式播放时）被 ffmpeg 丢掉——`streamVideo`（server/transcode.go:305）加 `-map 0:s? -c:s mov_text`，内嵌字幕随转码进入 mp4，下载/外部播放器（VLC）可直接显示；无字幕轨不受影响（`?` 可选映射）；转码缓存键 v1→v2（旧无字幕缓存自然失效）。浏览器页内播放仍走 `/api/subtitle` WebVTT 轨（Chrome 不渲染 mp4 内嵌字幕，两条路互补）。回归：`transcode_subtitle_test.go`（mkv 内嵌 srt → 转码产物 ffprobe 验 mov_text）。验证：`go test ./...` 全绿。注：会话时长（`idleLockMinutes`/`sessionMaxDays`）此前已可配，无需改动。
> **已完成（2026-12-09，可靠性三连，服务端 1.18.50 / Web 2.5.19）**：①超大目录「继续加载」（`stores/browse.ts` `loadMore`）与媒体页「加载更多」（`MediaView.vue`）加在飞守卫——连点/IntersectionObserver 重叠只发起一次翻页请求；`loadMore` 先等 refresh 落地再按新 entries 翻页（避免旧 offset 重复页），服务端重名条目按 name 去重兜底。②文件页/设备页/保险箱三处「重命名」防重入（Enter 与按钮连点只发一次请求，此前并发两次会打到旧路径 404）。③备份进度（2s）与保险箱重复扫描（800ms）轮询加 `document.hidden` 守卫，页面切走暂停、回来立刻补一次（app store 与 BrowseView/DevicesView/SpaceView 此前已完备）。回归：`stores/browse.test.ts` 三例（并发只发一次请求 / 重名去重 / refresh 在飞时序），Vitest 432 例全绿。
> **已完成（2026-12-09，服务端 1.18.49 / Web 2.5.18 / Android 2.4.32 — 安全加固 + 媒体与保险箱补齐）**：①公开接口链（`publicAPI`）+ WebDAV 前置限流 + query token 只认 GET/HEAD + 禁用账号会话即时失效；②`/api/counts` 下发回收站 `trashRetentionDays`/`trashMaxMB`，回收站页不再写死 30 天，老配置缺键按不限制解释；③媒体库图片文件夹视图「收起失败」修复（无网格时按行宽实测列数 + 去掉「加载更多自动展开」）；④页内视频断点续播/外挂字幕/进度条悬停预览（`useVideoExtras`）、图片缩放平移双击放大预取（`useImageStage`）、音乐同目录封面；⑤多选条动作类型抽 `selBar.ts`、回收站文案抽 `trashPolicy.ts`；⑥保险箱系列封面/排序与重复文件扫描（解锁态逐容器解密）；⑦Android 扫码配对收尾 `ScannedPairing` + `TlsTrust` 一次性信任管理器（二维码指纹先校验后切址）。回归：`go vet`/`go test ./...` 全绿、Vitest 429 例全绿、Android 全量单测通过。
> **已完成（2026-12-09，内嵌软字幕支持，服务端 1.18.48 / Web 2.5.17）**：mkv/mp4 等容器内嵌软字幕此前既不列出（`/api/subtitle` 只扫同目录外部文件）转码时也丢（`streamVideo` 无 `-c:s`）。①`subtitle.go` 增 `probeEmbeddedSubs`（ffprobe `-select_streams s` 探测，结果按文件身份缓存）与 `serveEmbeddedSub`（ffmpeg `-map 0:s:N -c:s srt` 抽取 → `srtToVTT`，结果缓存到数据目录 `subtitle-cache/`）；②Web `media.ts` `subtitleList()` 带 `embedded=1`（Android 暂不传：直接播原文件、内嵌字幕原生渲染，避免与 VTT 轨叠加重复）。回归：`subtitle_test.go` 两例全链路 + 无内嵌轨不凭空多出轨道 + 非法序号 400。验证：`go test ./...` 全绿。

> **已完成（2026-12-09，单文件上限 + 上传背压，服务端 1.18.47 / Web 2.5.16）**：①`Config.MaxFileMB`（`maxFileMB`，默认 0 不限）双闸——init 按声明大小拦（400）、complete 按 `.part` 实际落盘大小复核（413，兜住声明后改小与未声明绕过）；设置页 GET/PUT 读写、clamp 0–100 TB；对话空间附件仍走 `spaceMaxFileMB`。②Web `uploader.ts` pending 队列有界（100），满员新文件直接标错提示稍后再试，上传中不占 pending 名额；`uploader.test.ts` 增背压用例。验证：`go test ./...` 全绿、Vitest 全绿（含新例）。

> **已完成（2026-12-09，磁盘 IO 并发闸，服务端 1.18.46）**：①`ioSlots` 信号量（`server/ioslots.go`）限制同时在飞的磁盘密集操作——上传分块写（`upload.go` 的 `io.CopyBuffer` 段）与转码全程（`transcode.go` `cmd.Start` → `cmd.Wait`），默认 4、`LINNAS_IO_SLOTS` 可调（上限 32）；机械硬盘上并行上传叠加转码不再互相打断磁头。②测试端口字面量清理：`backup_test.go` / `config_store_test.go` / `pair_discovery_test.go` / `paircode_test.go` / `settings_test.go` 的 `52780` / `52700` 改为 `18080` / `18000`（测试不引用这两个端口；共存参照常量保留）。验证：`ioslots_test.go` 3 例（默认值 / 环境变量解析 / 满员阻塞与放行），`go test ./...` 全绿。

> **已完成（2026-12-09，Web 2.5.14：保险箱布局撑满 + 重复扫描进详情栏）**：按反馈「页面两边空了很大一片 / 解锁后页面也不在中间 / 重复文件扫描位置放在详情里面靠下方的区域」改造。①`VaultView.vue` 的 `.vault` 改 `width:100%; max-width:min(2400px,100%)`（2560 下实测 268→2528，占满可用区）；②右侧详情列改为 `.vault__aside`（`grid-column:3; grid-row:1/-1`，flex column；`VaultDetail` `flex:1` 可滚，`.vault__dupes` `flex:none` 在底部，含 `data-testid="vault-dupes-open"` 入口按钮与 `<VaultDupScan compact>`）；③`VaultDupScan.vue` 新增 `compact?: boolean`，紧凑样式写在 `<style scoped>` 内（网格化 `.vdup__g-hd` / `.vdup__f`、摘要文本包 `<span>` 避免 grid 拆行、`max-height:38vh`）；④新增 `web/e2e/vault-dupes-layout.spec.ts` 4 例（入口位置、展开内容、768/1366/2560 溢出 ≤1px），Vitest 428 例 + Playwright 全量全绿，裸 `<button>` 仍 313 基线不动（新按钮用 `LnBtn`）。踩坑记录：紧凑 CSS 首次误写在 `</style>` 之后导致整段不生效（页面表现为「换了写法没反应」），排查靠 `getComputedStyle` 看 `display` 是否被覆盖。

> **已完成（2026-12-09，服务端性能收口 1.18.44）**：①`cachedFinalRoot` 缓存库根解析（键小写化、失败不缓存）；②`cachedDirEntries` 目录列表 5 分钟 TTL 缓存 + 单飞（`dirCacheInflight`），写路径失效；③`zipGenGate` zip 打包并发门禁（4 上限、满即拒）；④`transcodeBufPool` 256KiB 缓冲池化 + 转码单飞等待上限（修复超时分支持锁重入自死锁）。测试：`store_cache_test.go` / `zip_concurrency_test.go` / `transcode_singleflight_test.go`，`go test ./...` 全绿。

> **已完成（2026-12-08，「我的文件」四范围一致性收口第一批，服务端 1.18.43 / Web 2.5.13）**：①回收站保留天数改为读设置——`/api/counts` 增 `trashRetentionDays` / `trashMaxMB`（`counts.go` + `TestHandleCountsCarriesTrashPolicy`），`BrowseView` 删掉写死的 `TRASH_KEEP_DAYS = 30`，逻辑抽到 `trashPolicy.ts`（`remainText` / `trashPolicyText` / `remainHeader`，9 例单测），0 时显示「长期保留」且列头改「保留」，回收站顶部加策略条并给管理员设置页入口。②四范围多选统一——`SelectionBar` 增 `actions` 注入（类型在 `selBar.ts`），放开 `!aggScope`；`ShareCard` 补勾选框与 `toggle-select`（此前是唯一不能多选的），合集/分享补批量删除与撤销、回收站补批量永久删除；页头只留「新建」类与「清空回收站」，勾选后不再挤动标题。③切 scope 缓存——`loadAgg` 改 `fetchAggRows` + `Map<scope,{rows,at}>` 5 分钟 TTL，命中直接出、过期后台静默刷新，`aggInflight` 合并开页时的并发重复请求，写操作后 `aggCache.delete` + `force` 防脏读。④网格节奏与长列表兜底——收藏夹卡 150 / 收藏合集 160 / 分享 300 三套列宽收敛为 180（缩略图卡）与 260（信息卡）两档；网格卡片加 `content-visibility:auto` + `contain-intrinsic-size:232px`，**列表模式刻意不启用**（密集交互行启用后滚动点击会点偏，实测 `trash-purge` 被详情栏拦截）。验证：Vitest 61 文件 428 例、Playwright 全量 197 例全绿，`vue-tsc -b` 无错；裸 `<button>` 棘轮 317 → 313。

> **已完成（2026-12-08，媒体库三播放界面 P1 + P2，Web 2.5.12）**：P1 四项——①队列键盘导航：视频态与图片态都支持 `N` / `P` / `Home` / `End`（视频另加 `[` `]` 调字幕偏移），按钮 `title` 同步标出快捷键；②播放偏好一次记全：`media.videoPrefs` 由 4 字段扩到 7 字段（新增 `subOff` / `subLabel` / `subDelay`），字幕开关、上次选的轨、时间偏移随片源沿用，`vidPickTrack()` 显式选轨也写偏好（默认轨点第 1 条时下标不变、watcher 不触发这一坑）；③图片预取按网络降级：`useImageStage.ts` 导出 `preloadRadius()`，`saveData` / `2g` 及以下 0 张、`3g` 1 张、其余 2 张；④浏览器后退先退出播放态：`pushPlayerHistory()` 压入 `mediaPlayer` state，`popstate` 里 `closePlayers(false)`，关闭按钮主动 `history.back()` 不残留记录。P2 三项——①合并 `year` / `month` 双 watcher 为单 watcher（改年份只发一次列表请求，月份不在新选项里先纠正）；②新增三条硬门禁：真实帧率（400 项滚动 800ms，rAF 采样均帧 <40ms / p95 <80ms / 帧数 >20）、断点横向溢出（375 / 768 / 1440 下 `scrollWidth - clientWidth` ≤1）、主题对比度（深色 + `cloud` 浅色，正文 ≥4.5、辅助 ≥3）；③工程债：`.combo__tbtn` `min-height: 32px`（原 23px，与同排控件不齐，`qa-verify.spec.ts` 断言同步）、`--l-border` / `--l-green` 补别名、`--page-max-fluid` 上限 1613 → 1600。验证：Vitest 60 文件 419 例、Playwright 全量 191 例全绿，`vue-tsc -b` 无错。

> **已完成（2026-12-08，媒体库三播放界面 P0 收尾，Web 2.5.12）**：①关闭还原滚动——`MediaView.vue` 的 `rememberPlayerScroll` / `restorePlayerScroll` 记录并还原 `.shell__main` 容器位置（不是 window），`resetPlayerScroll` 打开时容器与文档一起归位，两帧补齐应对列表异步撑高；②音乐真实封面——`MusicView.vue` 按曲目目录查同目录 `cover` / `folder` / `front` / `album` / `poster` / `artwork` 图，按目录缓存、失败回退黑胶，封面随唱片旋转；③字幕时间偏移——`useVideoExtras.ts` 新增 `subtitleDelay` / `delayLabel` / `adjustDelay` / `resetDelay`，基于原始 cue 时间重算、±10s 夹取，`MediaView` 字幕菜单加 −0.5s/复位/+0.5s 与 `[` `]`；④图片胶片条——`scrollActiveThumb()` 在 `imgIndex` 变化/打开时把激活小图平滑滚到可视区。验证：Vitest 60 文件 418 例、Playwright 186 例全绿（当轮数字），`vue-tsc -b` 无错。

> **已完成（2026-12-08，Web 2.5.12 / Android 2.4.31 / 服务端 1.18.42 — 系列按实际使用反馈补齐）**：①系列里加入文件夹后点开为空：`VaultView.vue` 的 `seriesRawEntries` 不再依赖扁平清单（清单未加载时按路径合成条目），并把系列里以 `/` 结尾的记录展开成其中的文件；`seriesRecordPath` 让文件夹加入系列时带结尾 `/`，`seriesRemoveKey` 保证移出展开出来的文件只删这一条；服务端 `normalizeSeriesPath` 明确允许结尾 `/`（文件夹）并拒绝 `.` / `..` 段，补 `TestNormalizeSeriesPathFolder` / `TestSeriesAddFolderRecord`。②系列面板新增「添加文件」：`pickerRows` + `series-add-browser` 弹窗逐级浏览保险箱、勾选文件或整个文件夹批量加入。③封面来源三分：从系列里选 / 从保险箱里选（`pickerRows` 只留图片、可进子目录）/ 从电脑选（`vaultUpload` 上传后设为封面），新增 `vaultInfo` 接口封装。④Android `AddLibrarySheet.kt` 去掉「手动输入路径」与 `submitManual`，路径只能点选，新增 `isDriveRoot` 防误选磁盘根。验证：`vue-tsc -b` 无错、Vitest 60 文件 417 + 新增 7 例全绿、Go 系列相关单测与 `go vet` 全绿、Android 全量单测 115 文件 0 失败。
> **已完成（2026-12-08，媒体库三播放界面完善方案 P2 / P3，Web 2.5.11）**：P2 质感统一——视频 / 图片辉光与音乐卡同款 9s 呼吸动画、视频舞台 1px 银幕描边（`outline` 负偏移，不占布局、不破坏扁平无阴影）、控制按钮 `:active` 缩放 + `:focus-visible` 焦点环；`prefers-reduced-motion` 由 `base.css` 全局兜底。P3 长队列——`.med__listrow` 固定 32px 行高 + `content-visibility:auto` / `contain-intrinsic-size:32px`，60 行 DOM 全保留，避免数百项队列一次性布局 / 绘制；补 `color-mix` 静态回退过旧 WebView 门禁。验证：Vitest 60 文件 417 例全绿（首轮发现 css-compat 门禁 1 红，补静态回退后复跑全绿）、Playwright 全量 183 例全绿（新增 `media-playback-enhancements.spec.ts` 3 例）；`vue-tsc` 仅剩并行会话 `VaultView.vue` 未提交改动的类型错误，媒体相关文件零错误。因类型门禁被 VaultView 阻塞、且清空产物目录触发批量删除保护，改用 `npx vite build --outDir ../server/ui/dist --emptyOutDir=false` 产出 UI（旧的哈希文件保留但不被引用），再用 `release.ps1 -ServerOnly -Overwrite` 重打包 1.18.41 exe（subsystem=2，sha256=91c8fe4c…）。

> **已完成（2026-12-08，界面逐条调整 + 保险箱系列完整化，Android 2.4.30 / versionCode 241）**：①合集内容列表 / 网格恢复真实缩略图（Web `AggCard.vue` 的 `coverAllowed` 只留收藏、`useCover.ts` 同步；Android `FavColActivity` 的 `CollectionRow` 去掉固定图标、`CollectionGridTile` 不再传 `thumbUrl`，合集卡不再请求封面）；②保险箱「导入」在子目录里直接写入子目录（`startVaultImport` 用 `vaultPath` 作目标）；③Android 新增「我的系列」：工具栏入口（`VaultTopBar` 的 `ic_list`）、两列系列卡（封面 / 计数 / 新建卡）、系列详情（序号 + 上移下移 + ⋯ 菜单）、批量「加入系列」与「移出系列」（`VaultActivity.showBatchActions` 按 `seriesMode` 分支）、封面选色（`SERIES_COLORS` 与 Web 端一致）、重命名 / 删除；新增 `ClientVaultSeries.kt`、`VaultSeriesLogic.kt`、`ui/vault/VaultSeriesScreens.kt`、`ui/vault/SeriesCover.kt` 与 32 条 `vault_series_*` 文案；测试 `VaultSeriesLogicTest`（8 例）+ `VaultSeriesScreenTest`（6 例），Android 全量单测通过。

> **已完成（2026-12-08，8 项 S 级安全 / 正确性整改，服务端 1.18.40 / Android 2.4.29）**：两轮全维度审查定级为 S 的问题全部修复：公开接口限流绕过（新增 `publicAPI()` 链并豁免分享/收集箱设备门禁）、回收站升级默认值迁移错误（缺键→0、新装→10240）、WebDAV 非恒定时间比较 + query token 写方法 + 无限流、写操作 `?token=` 兜底收紧到 GET/HEAD、禁用用户旧会话失效（`userDisabled()` + `authorize()` 纵深校验）、Android 扫码配对会话写错字段（`ScannedPairing.saveClaimedSession()` 全套字段）、主线程阻塞网络（`withContext(IO)`）、HTTPS 指纹被丢弃（`applyFingerprint()` pin + 一次性 trust manager）+ claim 阶段剥旧 token（`ClaimCredentialStripInterceptor`）。claim 响应新增 `mustChangePassword`/`multiUser` 两个字段（老客户端忽略）。新增 `public_rate_limit_test.go`/`disabled_session_test.go`/`ScannedPairingTest.kt`，并修掉 S1 引入的设备门禁回归（分享链接被拉黑设备 403）。回归：server 592 测试函数全绿、Android 713 例 0 失败、web `vue-tsc` 无错。

> **已完成（2026-12-08，扫码配对接入一次性配对码 `/api/pair/claim`，2.4.28 / versionCode 239）**
> - 服务端早已提供「二维码只带 120 秒配对码 + `POST /api/pair/claim` 换正式会话」，
>   但 Android 端一直只认二维码里的 `token` 并**直接当长期凭据存进 `ServerConfig.token`**，claim 从未被调用。
> - 现在 `Discovery.parsePair` 只把码放进 `Server.pairCode`（`code` 优先、`token` 兜底），
>   `MainActivity.applyScannedServer` 先 `LinNasProClient.claimPair` 换会话再保存 token；失败提示刷新二维码，
>   绝不把失效码当凭据。权限继承二维码签发者（admin / user / viewer），TLS 二维码按 https 连接。
> - `PairClaimTest`（8 例）锁住解析与 claim 语义；Android 单测 706 例 0 失败。

> **已完成（2026-12-08，保险箱解锁会话按用户反馈放宽，2.4.27 / versionCode 238）**
> - 用户反馈「解锁不要频繁，退出软件/登出/升级再验证」：撤掉 P2 加的 `VaultActivity.onStop()` 退后台自锁与
>   `suppressAutoLock`；解锁态仍只存进程内存（`VaultSession`），进程被杀即失效。
> - 重新验证时机收敛为：手动「锁定」（`lockNow`）、修改密码、退出登录（`SettingsLogic.logout`）、
>   App 升级（`LinNasApp` 版本号变化）、进程重启。
> - `P2RegressionTest` 改为断言「不得退后台自锁 + 会话保持 + 手动锁/登出/升级仍会锁」；登出与升级路径已确认在位。
> - 验证：111 suite / 698 例 0 失败；lint 0 error / 78 warning。

> **已完成（2026-12-08，P2 与审查遗留项，2.4.26 / versionCode 237）**
> - **分享 URI 授权持久化**：`ShareReceiverActivity.startStorageUpload()` 入队前 `takePersistableUriPermission`，
>   后台 `UploadService` 不再因授权只在当前进程有效而 `SecurityException`。
> - **清空离线缓存真删文件**：`OfflineStore.clearAll()` 先 `fileFor/partFor(...).delete()` 再清表（并清 `.part` 残留）。
> - **进度到不了 100%**：`TransferService` 把「非 206 则 startAt 归零」提到算 `total` 之前。
> - **重启自动续传**：`OfflineDownloader.recoverInterrupted()` 把残留 `DOWNLOADING` 改回 `QUEUED` 交给 `pump`。
> - **翻页失败可重试**：`MediaTabController` 新增 `pageRetryAt`（5s 退避），翻页失败不再把 `canLoadMore` 关死。
> - **字幕记忆**：`PREF_SUBTITLE`（空=默认中文轨 / `off`=关闭 / 轨标识），`findSubFor` 按偏好挑轨。
> - **音轨切换**：更多面板新增 `PlayerMoreAction.AUDIO`（新图标 `ic_player_audio`），`showAudioTrackPanel()` 用
>   `TrackSelectionOverride` 覆盖，`prepareMedia` 每次 `clearOverrides()` 复位。
> - **按 Home 进画中画**：`PlayerActivity.onUserLeaveHint()` → `controller.onUserLeaveHintEnterPip()`（仅播放中）。
> - **截屏防护**：`VaultActivity` / `ImageActivity` / `SharesActivity` 加 `FLAG_SECURE`；`VaultActivity.onStop()`
>   退后台自动 `lockNow()`，起子页面时用 `suppressAutoLock` 抑制误锁。
> - **护栏**：新增 `P2RegressionTest`（9 例）并登记 `AGENTS.md`。
> - **验证**：111 suite / 697 例 0 失败；lint 0 error / 78 warning；47 张基线未变；产物 2.4.26。

> **已完成（2026-12-08，四路审查 P1 清零，2.4.25 / versionCode 236）**
> 依据同日 4 路只读审查（files / player / vault / data）给出的 10 条 P1：
> - **相册备份静默失败**：`PhotoBackup.queryNewMedia()` 的 `RELATIVE_PATH` 是 API 29+ 列，minSdk 24 上抛
>   `IllegalArgumentException` 被 `catch(_: Exception)` 吞掉 → 整机备份「成功但 0 张」。改为 29+ 用 `RELATIVE_PATH`、
>   24–28 用 `MediaColumns.DATA`（`@Suppress DEPRECATION`），查询异常记 `lastQueryError` 并让上层 `setLastResult`
>   + `reportBackup(state = "failed")` + `Result.retry()`；提示文案进 `R.string.backup_query_failed`。
> - **失败照片永久跳过**：上传失败分支仍 `lastTs = maxOf(...)`。新增 `stalled` 冻结位，失败时只 `failed++` 不动水位线
>   （重复上传由服务端 `isUploaded` 指纹挡住）。
> - **筛选态全选误删**：`selectAllFiles()` 由未过滤全集改为 `listState.rows`（真正渲染的筛选结果）。
> - **切目录竞态**：`loadDir()` 加 `dirGen` 代号，响应应用前 `if (gen != dirGen) return@withContext`，`showRoot()` 也 `dirGen++`。
> - **暂停落空**：`UploadService` 拿到并发槽后重新检查 `ST_PAUSED/ST_CANCELLED` 并 `slots.release(); continue`，`uploadTask` 入口同守卫。
> - **续传错位写坏文件**：`ClientUpload` 的 `skip` 返回 ≤0 时不再 `break`，退化为按需 `read` 丢弃补齐，不足则 `IOException`。
> - **换字幕暂停视频**：`applySubtitle` 先存 `wasPlaying` 再 `setMediaItem/prepare`，之后按 `wasPlaying` 恢复。
> - **睡眠定时切后台失效**：`PlayerSleepTimer.resumeTicking()`（`cancel()` 保留 `endsAt`），`PlayerController.onStart` 里重挂。
> - **锁定后任务仍在写明文**：`VaultActivity.lockNow()` 先 `lifecycleScope.coroutineContext.cancelChildren()`，再清
>   `vaultEntries`、删 `cacheDir/vault_dl`，服务端 `vaultLock` 异步化。
> - **保险箱吞异常**：`ClientVault.vaultList()` 不再 `catch(_: Exception) { emptyList() }`，让 401 上抛给
>   `VaultActivity.loadList()` 的会话失效兜底。
> - **护栏**：新增 `P1RegressionTest`（10 例源码护栏）并登记 `AGENTS.md`。
> - **验证**：110 suite / 688 例 0 失败；lint 0 error / 78 warning；47 张视觉基线未变；产物 2.4.25。

> **已完成（2026-12-08，播放页双皮肤，2.4.24 / versionCode 235）**
> - **新增 `ui/player/PlayerPalette.kt`**：`PlayerPalette` / `PlayerGlass` 数据类 + `LocalPlayerPalette`，核心是纯函数
>   `playerPaletteFor(lin: LinNasColors)`；深色分支**逐值等于历史值**（pageBg 纯黑、面板 `0xE61C2028…0xD90E1015`、
>   玻璃卡片 `0x9E171A20…`），浅色分支全部由主题语义色派生（pageBg=`ink`、卡片=`surface`、文字=`text`、强调=`primary`）。
> - **`PlayerSheets.kt`**：15 个硬编码色改名加 `…Dark` 后缀并新增同名 `@Composable get()` 访问器，60 处使用点一行未改；
>   `PlayerRoot.kt` 的页面底 / scrim / 面板渐变 / 柔光 / 边框改取 `LocalPlayerPalette`，`PlayerDetailPane.kt` 的写死色改 `colors.outline`。
> - **`PlayerActivity.onCreate`**：`super.onCreate` 之前按 `ThemeStore.isDark(this)` 选 `Theme.LinNasPro.Player`（深色=纯黑）
>   或当前主题（浅色主题及其派生都是 `Theme.Material3.Light.NoActionBar`，可直接作 activity 主题）。
> - **设计取舍**：叠在视频画面上的控制条（顶/底栏渐变、按钮、进度条、提示气泡）**不跟随主题**——视频本身是黑的，
>   浅色玻璃压上去看不清；只有页面底 / 横屏玻璃面板 / 卡片 / 文字跟随。
> - **测试**：`PlayerPaletteTest`（2 例，逐值锁深色、验证浅色全部由语义色派生）、`PlayerThemeSnapshotTest`（2 例 / 4 张快照，
>   需 `@GraphicsMode(NATIVE)`，否则 Robolectric 走 legacy 图形模式拍出绿底节点图）。
> - **验证**：109 suite / 678 例 0 失败；lint 0 error / 78 warning；47 张视觉基线比对通过；产物 2.4.24。

> **已完成（2026-12-07，评审安全剩余 P2 纵深项，2.4.23 / versionCode 234）**
> - **#15 跨主机重定向剥凭据**：`HttpCore.kt` 新增 `crossHostCredentialStripInterceptor()`，按 `baseUrl` 的 host:port
>   判定，目标不一致就删 `X-Token` / `Authorization` / `X-Device-Id` / `X-Device-Name`——OkHttp 只自动剥
>   `Authorization`，自定义头会跟着 302 跑到第三方域名；注册顺序在 `serverTokenInterceptor()` 之前。
> - **#16 发现结果标「未验证」+ 二次确认**：`ConnectServer.verified`（广播/扫描结果 `verified = false`）、
>   `ServerConnectState.pendingUnverified`、列表徽标、`ConfirmDialog` 说明「可能被伪装」；手动输入与历史记录视为已验证。
> - **#18 分享入口收口**：manifest 删掉冗余 `text/plain` SEND 过滤器；`ShareReceiverState.textFromOtherApp` 驱动
>   `danger` 色「以上文字来自其他 App」提示。
> - **#22 设备标识随机化**：`Prefs.deviceId()` 改首次启动随机 16 位 hex 并持久化到 `device_id`，删掉
>   `SHA-256(ANDROID_ID|包名)` 派生，去掉跨网络可追踪性。
> - **#20 / #21**：`sessionRole` / `mustChangePassword` 的 KDoc 明确「本地值只影响 UI 显隐，授权在服务端 403」。
> - **未做**：#17 Photo Picker（上传入口改造 + `READ_MEDIA_*` 转运行时申请，需真机权限回归，单排）；
>   #16 的二维码一次性票据（需服务端 `POST /api/pair/ticket`，与 TLS 同批）。
> - 护栏新增 `SecurityHardeningTest`（5 例）。验证：107 suite / 674 例 0 失败；lint 0 Error / 78 Warning；43 张快照未变；
>   产物 `release/linNasPro-2.4.23-release.apk`。

> **已完成（2026-12-07，2.4.22 / vc233：密钥按用途拆分 + 弹窗/输入/备份收尾）**
> - 评审 #6 口径改为「只有保险箱密码要求设备已解锁」：`BiometricGate` 拆成
>   `ALIAS_VAULT = "linnas_secure_vault_v2"`（`setUnlockedDeviceRequired(true)`，API 28+）与
>   `ALIAS_GENERAL = "linnas_secure_general_v2"`（会话令牌、指纹账号密码，不约束），
>   迁移来源 `KEY_ALIAS_LEGACY = "linnas_bio_key"` / `KEY_ALIAS_UNLOCK_V1 = "linnas_secure_key_v2"`，
>   `migrate()` 在锁屏时直接返回、全部重存成功才删旧别名；`hasSecret()` 免解密判断不变。
> - 残留 AppCompat `AlertDialog` 清零：新增 `ui/compose/ComposeDialogs.show()`（透明 ComposeView 挂
>   `android.R.id.content`）与 `InfoDialog`，`MainActivity.showAboutDialog()` 与
>   `PreferencesActivity.confirmRetrust()` 迁移；实际只有这两处（`WolActivity` / `SessionsActivity` 本就是 Compose）。
> - `ScreenScaffold.kt` 的 View 版 `Sheet` 体系（764–1120 行，含 `SheetScrollView`）删除，文件 1120 → 733 行，
>   连带删掉 `FileTabController.kt` 里唯一悬空 import。
> - 评审 #19：`LoginActivity` 密码框 `importantForAutofill = NO_EXCLUDE_DESCENDANTS`（API 26+ 守卫）、
>   `isSaveEnabled = false`、`IME_FLAG_NO_PERSONALIZED_LEARNING`。
> - 评审 #23：`PhotoBackup.queryNewMedia()` 的 MediaStore selection 追加
>   `RELATIVE_PATH NOT LIKE 'Screenshots%' AND NOT LIKE 'Download%'`。
> - 护栏 `DialogsAndInputGuardTest`（4 例）与改写的 `BiometricKeyHardeningTest`（6 例）；`AGENTS.md` 已登记。
> - 验证：106 suite / 669 例 0 失败，lint 0 Error，43 张视觉基线未变；产物
>   `release/linNasPro-2.4.22-release.apk`。

# LinNasPro — 本地云盘/NAS 方案与版本路线图

> **已完成（2026-12-07，审计 T-19 排版令牌批，2.4.19 / vc230）**
> - Compose `ui/` 下 44 个屏的 396 处裸 `fontSize = N.sp` 字面量全部收敛到 `LinNasType` 八档令牌
>   （10/11→OVERLINE、12→CAPTION、13→BODY_SMALL、14/15→BODY、17→SUBTITLE、20→TITLE、24→HEADLINE），
>   `lineHeight`/`letterSpacing` 保持原值；`fontSize` 离格字面量清零。
> - 新增 `TypographyGuardTest` 棘轮（裸 sp 只减不增，基线 425；`LinNasTypeScaleIsReferenced` 守令牌表存在），
>   `AGENTS.md` 护栏清单登记。

> **已完成（2026-12-07，2.4.21 / vc232：迁移失败不丢口令）**
> - 2.4.20 的密钥要求「设备已解锁」，若进程在**锁屏状态**下被 WorkManager / 开机广播拉起，
>   `saveSecret` 加密必然失败并返回 false；原 `migrateLegacyAccessToken` 无条件 `remove("token")`，
>   会「删了明文、没存下密文」→ 下次冷启动口令丢失被迫重登。
> - 修法：只在 `saveSecret(...) == true` 时删除明文键，否则保留等下次（通常已解锁）再迁移；
>   内存副本照旧设置，本次运行不受影响。护栏 `BiometricKeyHardeningTest.legacyPlaintextIsKeptWhenEncryptionFails`。

> **已完成（2026-12-07，评审安全 #6 敏感串密钥绑定「设备已解锁」，2.4.20 / vc231）**
> - 低风险收口方案（用户拍板 A 案）：不做 per-use CryptoObject（那会让每个 HTTP 请求都卡在指纹弹窗上），
>   而是给 Keystore 密钥加 `setUnlockedDeviceRequired(true)`（API 28+）：**设备锁屏时该密钥不可用**，
>   root / ADB 拿到 `linnas_secure` 密文也解不开；解锁后行为完全不变。
> - 密钥别名升级为 `linnas_secure_key_v2`；旧别名 `linnas_bio_key` 仅用于迁移，
>   `BiometricGate.migrate()` 在 App 启动的后台线程把全部密文用新密钥重存，成功后 `deleteEntry` 删掉旧密钥。
> - 兼容链：`loadSecret` 先试新密钥，失败再试旧密钥并顺手重存 → 未迁移完成时也不会丢会话；
>   设备没有安全锁屏导致生成失败时，自动回退为不带该约束的密钥，功能不中断。
> - 顺手：`hasSecret()` 取代主线程 `loadSecret` 做存在性判断（`Prefs.hasBioCredentials`、`VaultActivity.bioUnlockAvailable`）。
> - 护栏：`BiometricKeyHardeningTest` 4 例（约束存在、旧密钥迁移并删除、禁止 per-use 认证、存在性检查不解密）。

> **已完成（2026-12-07，评审安全 #13 更新包完整性校验，2.4.18 / vc229）**
> - 服务端：`appVersionInfo` 增加 `Sha256`（`json:"sha256,omitempty"`），`handleAppVersion` 回填；
>   `scripts/release.ps1` 生成清单时用 `Get-FileHash` 写入 `sha256`（缺失时留空，客户端按"无法校验"处理）。
> - 客户端：新增 `UpdateIntegrity`（字节 / 流式 SHA-256、大小写不敏感比对）；`VersionCheckActivity` 下载完成即比对，
>   不一致删包并提示；`installApk` 增加降级拦截（`expected.code <= localCode` 直接拒绝）；新增两条中英文案。
> - 护栏：`UpdateIntegrityTest` 5 例（已知向量、流式一致、比对语义、清单/脚本/客户端链路源码断言），`AGENTS.md` 登记。
> - 注：服务端本次只改 `app_update.go`，`Version` 未升、未重打 exe（`server/` 有并行会话的在飞改动），
>   该字段随下一次服务端发版生效；客户端对缺字段的旧服务端保持兼容。

> **已完成（2026-12-07，评审 #4 懒装配残余，2.4.16 / vc227）**
> - 现状核对：首页 / 媒体 / 传输 / 我的四页早在 B16 #4 就改成 `ensureTabBound(tab)` 按 Tab 懒装配；
>   本轮补的是文件页残留——`FileTabController.bind()` 原本无条件 `installDetailPane()`，而右栏详情在
>   单栏手机上 `visibility = GONE`，等于首帧白组合一整套详情树。
> - 改法：`bind()` 不再装配详情栏；新增 `detailPaneInstalled` 标志 + `ensureDetailPane()`，由
>   `setDualPane(true)`（平板 / 大屏）与 `selectForDetail()` 触发。`setDualPane(false)` 保持 `clearDetail()`。
> - 新增 `android/app/src/test/java/com/linnaspro/app/architecture/LazyComposeTest.kt` 三例：
>   四页懒装配（并禁止 `onCreate` 直接组合）、详情栏只在双栏装配、传输轮询只在前台；`AGENTS.md` 护栏清单登记。

> **已完成（2026-12-07，T1 设计系统收口第十四批，2.4.14 / vc225）**
> - 新增 `ui/sheet/SheetDrag.kt`：`SheetDragState` / `rememberSheetDragState` / `Modifier.sheetDrag` /
>   `SheetDragHandle`（24dp 热区 + 36×4dp 圆条），阈值 `SheetDismissDragDp = 96`，松手未过阈值用 `animateTo(0f)` 回弹。
> - `PanelColumn` 增加 `drag: SheetDragState? = null` 形参；`ActionSheet` / `ChoiceSheet` / `ConfirmSheet` / `InputSheet` /
>   `InfoSheet` / `ListSheet` / `FormPanel` / `DirBrowserSheet` / `FsDirPickerPanel` 九个面板全部接上手势。
> - 手势只挂在拖柄上（`detectVerticalDragGestures` + `change.consume()`），面板靠 `offset` 跟随位移，不与内部
>   `LazyColumn` / `verticalScroll` 抢事件。
> - 新增 `SheetDragTest` 护栏：九个面板必须调 `rememberSheetDragState(onDismiss)`、不得再出现只画不拖的 `PanelHandle()`、
>   阈值只许定义在 `SheetDrag.kt`。

> **已完成（2026-12-07，T1 设计系统收口第十三批，2.4.13 / vc224）**
> - 非令牌色归口：`design/tokens.json` 的 `androidComponentColors` 新增 `accentBlue/accentGreen/accentAmber/accentLilac/accentTeal`
>   （存储库图例、文件类型、设置分类共用的五色）、`warnOnDark/warnOnLight`、`scrim/scrimStrong`；`scripts/gen-tokens.mjs` 照常生成 `colors.xml`。
> - 新增 `compose/LinNasAccents.kt`（`blue/green/amber/lilac/teal/palette/warn/scrim/scrimStrong`），
>   迁移 `LibraryAdminActivity`、`ui/files/FilesList`、`ui/settings/SettingsHomeScreen`、`StorageActivity`、
>   `ui/search/SearchScreen`、`ui/trash/TrashScreen`、`ui/picker/DirPicker`、`FavColActivity` 的全部硬编码色；
>   全仓 `Color(0x......)` 由 76 处降到 45 处，剩下全是播放器刻意固定的深色界面。
> - 新增棘轮护栏 `ColorTokenGuardTest` + `color-baseline.txt`：新代码写死颜色直接失败，基线只许下调。
> - `DESIGN.md` 补 §1.7 固定强调色与遮罩、§3.4 弹层组件清单；`AGENTS.md` 护栏清单登记新测试。

> **已完成（2026-12-07，T1 第十二批：收藏夹页对话框统一，2.4.12 / vc223）**：`FavColActivity` 里 9 处系统 `AlertDialog` 全部换成 Compose 弹层 —— 重命名收藏夹 / 合集（`InputSheet`）、删除收藏夹 / 合集确认（`ConfirmSheet`）、新建收藏夹 / 新建合集（`InputSheet`）、把收藏条目移入收藏夹（`ListSheet`）、收藏条目长按动作单（`ActionSheet`）、合集条目移动 / 复制到其它合集（`ListSheet`）。该文件已无 `AlertDialog.Builder`，与其它页面同一套面板与手感。`SheetMigrationTest` 23 → 24 例（新增收藏页对话框护栏）。**没有迁移 `PlayerController` 的「更多 / 选集」两个 `BottomSheetDialog`**：这两块内容早已是 Compose，外层 `BottomSheetDialog` 提供的是拖拽下拉关闭与 `peekHeight`/`STATE_EXPANDED` 手势，换成通用弹层只会丢手势、视觉收益接近零，留作后续「弹层手势统一」专项。

> **已完成（2026-12-07，T1 设计系统一致性第十一批，2.4.11 / vc222）**：把最后 8 个文件里的 11 处 View 版 `Sheet` 全部换成 Compose 弹层 —— `SearchActivity`(搜索结果动作单)、`LoginActivity`(切换服务器:地址表单 + 扫描结果列表,扫描改为「扫完列成一张单、点一台回填地址」两步)、`MaintenanceActivity`(维护设置:两个数字字段 + 跨字段校验)、`AlertsActivity`(告警详情 → `InfoSheet`)、`CollectionPicker`(加入合集:列表弹层 + 新建合集输入弹层,宿主由文件页通过 `SheetHost` 传入)、`ui/tabs/FileTabController`(移动进保险箱 → `ConfirmSheet`)、`ImageActivity`(图片详情 EXIF → `InfoSheet`)、`FavColActivity`(收藏夹/合集整理动作单,原为系统 `AlertDialog` 列表)。至此**全仓业务代码不再有 View 版 `Sheet` 构造**（只剩 `ScreenScaffold.kt` 里的类定义与 `ui/sheet/` 内部自用）。`SheetMigrationTest` 20 → 23 例，新增「全仓不再有 View 版弹层构造」全量扫描护栏。`:app:testDebugUnitTest` **622 例 0 失败**、lint 0 error、43 张视觉基线未变。


> **合并说明（2026-12-05）**：本分支与 `main` 合并。`main` 侧的 Android 1.9.x（Compose 化、i18n 第四期、SSE 任务帧等 104 个提交）已合入代码，`main` 侧 Android 1.9.x 的逐条用户可见变更见 `main` 上原有 CHANGELOG 条目，本次合并只在顶部记录整合本身。
> **项目渊源**：LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**。原版确定 Go 服务端 + Kotlin 原生客户端的技术路线；本仓库在其上持续完善服务端能力、以 Vue 3 重写 Web 管理端，并对 Android 做渐进式现代化（分层 / 状态机 / Compose 试点）。仓库保留原版历史提交，原版仓库见上链接。

> **已完成（2026-12-07，T1 第九批，2.4.9 / vc220）**：View 版弹层继续 Compose 化，共 12 处。① 新增 `ui/sheet/FsDirPickerSheet.kt`（`FsDirRow` / `FsDirAction` / `FsDirPickerState` / `@Composable FsDirPickerSheet`）：逐级浏览、`pick = true` 的「✓ 就选这个目录」行、按目录自动填名称（用户改过就不再覆盖）、`emptyPathHint` 就地报错、`extraActions` 挂「手动输入路径 / 新建文件夹」、`emptyText` 兜底空目录。② `AddLibrarySheet.kt` 由 `customArea()` + 手拼 `LinearLayout`/`TextWatcher` 全量改为该面板，保留了 `parentOf`/`autoNameOf`/`fallbackName`/`loadRows`/`createFolder`/`submitManual` 的原语义（含「读取失败 / 路径不存在或不可读」的原错误文案与根目录磁盘剩余空间展示）；注意 Kotlin 局部函数不能前向引用，重开选择器走 `var openPicker: (String) -> Unit = {}`。③ `UserAdminActivity` 新建 / 编辑（角色分段 + 密码留空不改）/ 删除确认 → `FormSheet` ×2 + `ConfirmSheet`。④ `MainActivity` 的「功能已禁用」提示、下载保存位置、`showActionSheet`（主页「更多」）→ `FormSheet` ×2 + `ActionSheet`。⑤ `TabHost` 接口新增 `val sheets: SheetHost`（控制器拿不到 Activity，只能从宿主接口取），`TransferTabController` 三处 `Sheet(ctx, …)`（内联离线确认 / 删除下载 / 移除离线缓存）→ `ConfirmSheet`。`Sheet(this` / `Sheet(ctx` 均归零；`SheetMigrationTest` 14 → 17 例。验证：`616 例 0 失败`、lint 0 error（73 Warning + 3 Information）、43 张基线未变。

> **已完成（2026-12-07，T1 第十批，2.4.10 / vc221）**：四页共 8 处 View 弹层迁 Compose。① `LibraryAdminActivity`：`showEdit` → `FormSheet`（显示名 / 服务器路径两个必填 `FormField`，只读用 `segments` 两段选择，`enabled` 放 `extra` 里复用 `ui/space/SwitchRow`），`confirmDelete` → `ConfirmSheet`。② `StorageActivity`：`showPath` → `InfoSheet`（路径 mono），`showDupGroups` → `ListSheet`（每组一行，副标题是前三个文件名；超过 30 组时追加一行「仅显示前 %d 组」）。③ `VersionCheckActivity`：版本不符提示与「允许安装未知来源」引导 → `FormSheet`（`texts` 放正文，主动作里先 `sheets.dismiss()` 再 `checkUpdate()` / 拉起设置页）。④ `AuditActivity`：`showDetail` → `InfoSheet`（请求字段 mono），`showFilter` → `ChoiceSheet`（`ChoiceOption` 自带 `onDismiss` + `onPick`，点一下即筛选）。四页 `Sheet(` 全部归零；`SheetMigrationTest` 17 → 20 例。验证：`619 例 0 失败`、lint 0 error、43 张基线未变。坑：`ListSheetRow.onClick` 没有默认值，构造时必须显式传 `onClick = {}`。

> **已完成（2026-12-06，保险箱重复文件清理 + 导入查重升级为全局）**：用户发现同一文件导入保险箱两次、不在同一个目录（根目录与 sub/ 各一份，内容完全相同——明文大小 1156 字节、磁盘创建时间精确到同一秒）。处理：① 只读扫描 `H:\.linNasVault` 列出全部条目（4 个），确认重复对与两个唯一条目；② 删除前先整目录备份到 `release/vault-backup-20261206-2309`（4 文件），用户确认后经接口语义删除 `sub/d76ffc1f….lvault`（根目录保留）；③ 查重根因修复：`vaultExistingMap` 原来只扫目标目录，同一文件导入到不同目录仍会重复——改为 `filepath.WalkDir` 递归扫描整个保险箱收集「显示名→明文大小」，任意目录已存在同名同大小即跳过并计数，附 `TestVaultExistingMapScansWholeVault`。验证：`go test ./...` 全绿；服务端 1.18.29 exe 重建（SHA256 05ed5d2f…）并重启，health ok。
>
> **已完成（2026-12-07，保险箱重启重复目录 + 侧栏统计修复）**：用户报告导入文件夹后系统重启、保险箱出现 `a (1)`（真实数据里 `SP\五条恋 (6)` 即同源重复导入 6 次的痕迹），以及 web 保险箱侧边「按类型」统计全为 0。根因：跨盘复制中断留下半成品目录，续跑时 vaultUniqueDirName 又建新目录；解锁后 flat 清单因 scope 是 dir 而从未扫描。修复：续跑直接续写同一目录（server/vault_transfer.go），解锁后无条件后台扫全量清单（web/VaultView.vue）。`go test ./...` 全绿；服务端 1.18.30 / Web 2.5.1，exe 已重建重启。
> **已完成（2026-12-07，保险箱目录重命名瞬时锁兜底）**：用户把 `SP\五条恋 (6)` 改回 `五条恋` 时服务端连续报「重命名失败」（vault_ops.go:273）。诊断：目录里刚导入完几个 GB 的视频，杀毒 / 搜索索引持有打开句柄，Windows `os.Rename` 瞬时报 Access denied——实测 PowerShell 直接重命名同样先失败、等 20 秒重试即成功（目录实际已改名成功）。修复：新增 `renameVaultDirWithRetry`（只对「被其他进程占用 / 访问被拒」重试 6 次 × 400ms，永久错误立即返回）+ `TestRenameVaultDirRetry*`；服务端 1.18.31，exe 已重建重启。
>
> **已完成（2026-12-07，A-18 第五批，2.2.0 / vc206）**：把 `FileTabController` 里最后三个「能被用户看见的」View 弹层换成 Compose —— 批量删除确认 → `ConfirmSheetState`、保险箱解锁 → `InputSheetState`（新增 `password = true`：`PasswordVisualTransformation` + `KeyboardType.Password`）、保险箱目录选择 → `ChoiceSheetState`（「导入到此 · 当前目录」置顶 + 返回上一级 + 子文件夹逐层进入，每层重新构建选项）。`FileTabController` 的 `Sheet(ctx` 从 6 处降到 3 处（收藏最近、内容搜索结果、搜索历史）。`SheetDialogsTest` 557→561 例。验证 `:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（561 例、lint 0 error），`recordRoborazziDebug` 41 张基线未变（弹层不在快照范围）。
>
> **已完成（2026-12-07，2.2.2 / vc208，A-18 第六批收官）**：`FileTabController` 最后三处 View 层弹层（收藏/最近/继续观看、内容搜索结果、搜索历史）全部换成 Compose。新增 `ListSheetState` / `ListSheetRow` / `ListSheetSection` + `@Composable fun ListSheet`（面板壳复用 `PanelColumn`/`PanelHandle`，支持分组标题、图标、副标题、右值、空态文案、危险色「清空」动作、列表高度上限 60% 屏高）。`ScreenScaffold.Sheet` 在 `FileTabController` 内已 0 处引用（`Regex("Sheet\\(ctx")` 计数 0，由 `SheetDialogsTest` 护栏守着）。验证：`:app:testDebugUnitTest :app:lintDebug` 563 例全绿、lint 0 error（`SheetDialogsTest` 扩到 14 例）；`:app:verifyRoborazziDebug` 41 张基线未变（弹层不在快照范围）。
>
> **已完成（2026-12-07，2.2.1 / vc207 热修）**：2.2.0 上线后点视频闪退。堆栈 `PlayerActivity.onCreate` → `runBlocking` → `IllegalStateException: Cannot access database on the main thread`。根因是 B5 摘掉「允许主线程查库」后漏了一处：`PlayerController` 的 `bind()` 是 `onCreate` 里同步调用的主线程路径，里面 `OfflineStore.localFile(context, vp, touch = true)` 会 `runBlocking` 查 Room + 写 `lastAccess`。修法：该路径改读内存索引 `OfflineStore.localFileCached`，并用新增的 `OfflineStore.touchAsync` 把 `lastAccess` 写到后台协程；同时修掉 `TransferTabController.playOffline` / `exportOffline` 两处点击回调里同样的同步查库。`DbThreadingTest` 563 例全绿（新增「播放页不在主线程查离线表」「传输Tab离线播放与另存不在主线程查库」两条护栏），lint 0 error。
>
> > **已完成（2026-12-07，B15 无障碍 07/08 + 启动图标，2.3.0 / vc209）**：① 触控热区：`dimens.xml` 的 `button_height` / `touch_target` 44dp → **48dp**，`SubScreen` 的 `SubAction` 由固定 42dp 改 `heightIn(min = 48.dp)`，6 处 40dp 圆钮（搜索返回 / 清空查询 / 删历史、目录选择关闭、安全中心返回、`ServerConnectActivity` 返回）放大到 48dp，`ServerConnectScreen` 两个 `.height(44.dp)` 主按钮改 `heightIn(min = 48.dp)` —— 全部只加热区、不动视觉。② 语义：新增 `ui/a11y/A11y.kt` 的 `Modifier.asButton(label, buttonRole)`（`semantics { role = Role.Button; contentDescription }`），挂到搜索结果返回、安全中心返回、目录选择关闭、媒体页「上一级」4 处。核对结论：评审说的「14 处 `contentDescription = null` 可点行」实际大多有 `Text` 会被 TalkBack 合并，真正缺的是热区与 role，所以按「尺寸 + 语义」做。③ 启动图标：按用户立绘生成 `mipmap-{m,h,xh,xxh,xxxh}dpi` 的 `ic_launcher.png` / `ic_launcher_round.png` / `ic_launcher_foreground.png`（48/72/96/144/192 与 108/162/216/324/432），取四角均值把 `ic_bg` 定为 `#95B2D4` 写进 `design/tokens.json` 并重跑生成器（`colors.xml` 只变 `ic_bg` 一行、`tokens.css` 与 `LinNasComposeTheme.kt` 无 diff），manifest 改指 `@mipmap/ic_launcher` + 新增 `android:roundIcon`，`mipmap-anydpi-v26` 的自适应图标改「`@color/ic_bg` 背景 + `@mipmap/ic_launcher_foreground` 前景」，删掉 `ic_launcher_vec.xml` / `ic_fg.xml`，`docs/COEXISTENCE.md` 的图标章节同步。护栏：新增 `A11yTest` 7 例（令牌 ≥48dp、`SubAction` 用 `heightIn(min = 48.dp)`、无 `size(40.dp)` 紧邻 `.clickable`、`.asButton(` ≥4 处、五个密度图标成套、manifest 指向 mipmap 且不再引用旧矢量图、自适应图标引用前景与背景色）。验证：`:app:testDebugUnitTest :app:lintDebug` **570 例 0 失败**、lint 0 error；`recordRoborazziDebug` 只 4 张 `share_receiver*.png` 变（`SubAction` 变高），其余 37 张逐像素不变。

>

> **已完成（2026-12-08，Web 2.5.8 用户反馈五项修复，服务端 1.18.38）**：①「全部文件」页工具栏的网格/列表切换此前只对文件列表生效，存储库卡片（`LibraryGrid`）恒为网格——`LibraryGrid` 新增 `mode` prop，列表模式下库行改为横排（图标 + 名称/用量 + 文件数/占比），与文件行视觉一致。②媒体库侧栏自动滚动此前用 `scrollIntoView({block:'nearest'})`，会连带滚动所有可滚动祖先（含 window），打开图片/视频或切换卡片时整页被拽走——改为只滚 `.med__side` 宿主，且宿主内容不满一屏时绝不触发。③音乐页进入时带 `?path=` 此前会直接开播——改为只高亮定位曲目（新增 `previewPath`，播放时才清空）。④「我的收藏」空态误报：收藏全部在收藏夹里时散落区 0 行，标题仍显示「没有匹配的内容」——收藏范围改用专属文案（「收藏都在收藏夹里」+ 指向收藏夹卡片的提示），只有筛选/搜索无结果才提示换条件。⑤「我的合集」列表行勾选框绝对定位压住 34px 缩略图——列表模式改为行内首列（`position:static; order:-1`）。验证：`vue-tsc --noEmit` 无错、Vitest 55 文件 380 例全绿；产物 `release/linNasPro-server-1.18.38-windows-amd64.exe`（含新 dist，subsystem=2 已校验）。
>
> **已完成（2026-12-08，Web 2.5.11：媒体库三播放界面能力对齐 —— 完善方案首期）**：按「界面 / 布局 / 功能 / 性能 + 高级感」整体方案落地首期（P0 共享层 + P1 能力对齐）。① 新增 `web/src/features/media/useVideoExtras.ts`（断点续播 + 外挂字幕 + 进度悬停预览编排）与 `useImageStage.ts`（指针锚点缩放 + 拖拽平移 + 双击 + 相邻预取），均不挂组件生命周期、由调用方显式驱动，便于复用与单测；② 页内视频接入字幕（控制栏 CC + B/C 循环 + `<track>`）、续播（本地/服务端取较新、10s 节流、关闭/卸载 flush）、悬停预览（150ms 防抖 + 序号防错 + 失败降级）；③ 页内图片接入滚轮/双指缩放、拖拽平移、双击放大、相邻预取、加载淡入；④ 控制栏间距/按钮收紧，字幕加入后 9 控件仍单行；⑤ 编排复用既有纯函数层（playerKit / seekPreview / imageGestures），固定大舞台契约不变。验证：`vue-tsc -b` media 相关无错、Vitest 59 文件 410 例全绿、媒体相关 e2e 32 例 + 新增能力门禁 2 例全过。
>
> **已完成（2026-12-08，Web 2.5.11 / Android 2.4.30 / 服务端 1.18.41）**：按反馈重做列表与保险箱系列。①「全部文件」存储库列表改为一行式（名称+路径 / 按比例着色的占用进度条 / 文件数与占比 / 进入箭头），窄屏逐级收起；②分享列表改为「链接 + 名称与目标 + 状态标签 + 有效期/下载/访问 + 操作」，复制/改口令/统计/撤销不再挤在一起；③我的合集（Web 与 Android）列表与网格不再为每行请求封面缩略图；④保险箱「导入」加密的目标就是当前所在目录；⑤保险箱「我的系列」双端完整化：工具栏新建、加入/移出系列、系列内浏览与直接播放、封面（媒体缩略图或纯色）、拖拽排序、置顶、系列内搜索。验证：`vue-tsc -b` 无错、Vitest 410 例全绿、Go 单测全绿；已重打包 1.18.41 并替换 E:\linNas 服务端（/api/health=1.18.41），Android 2.4.30 release 签名包与更新清单已产出。顺带修复 `release/android-version.json` 被整体忽略、导致 App 内「检查更新」永远拿不到新版本的问题（清单改为随仓库提交）。

> **已完成（2026-12-08，Web 2.5.10 / 服务端 1.18.39 重打包：媒体库图片查看「先缩小再放大」修复）**：打开图片后画面在 ~0.5s 内从 592px 跳到 649px 再跳 633→633——hero 卡片 `min-height:min(78vh,720px)` 只约束下界，实际高度被左侧观看卡里异步落定的内容（图片信息行、列表行重排）二次撑高到 960px，舞台随之变高、图片被 contain 重算，观感即「先缩小再放大」。修复：图片查看器 hero 加 `med__hero--img` 修饰类，固定 `height:min(78vh,720px)`（列表过长仍在 `.med__side` 内滚动，不牵动画面）；≤900px 单列保持 `height:auto`（舞台自带 vh 高度）。浏览器实测：hero 全程 720、stage 409、img 393 恒定无跳变；`vue-tsc --noEmit` 无错、Vitest 380 例全绿。
> **已完成（2026-12-08，Web 2.5.9 / 服务端 1.18.39：回收站容量淘汰真 bug 修复 + HTTPS/TLS 管理界面）**：①复审发现 `cleanTrashBySize` 的淘汰循环 `i < len(all)-1` 使「最新一项超上限」场景下一条都不淘汰（total 永远降不到 maxBytes 以下），容量上限形同虚设且静默——循环改为照常淘汰全部旧条目，淘汰完仍超限时保留最新一项并打日志（`trash.go`；`trash_capacity_test.go` 增 `TestCleanTrashBySizeEvictsOldEvenWhenNewestOversized`）。②设置页新增「访问 → HTTPS/TLS」视图（`settingsNav.ts` 加 tls 项、`SettingsPanel.vue` 加 `view === 'tls'` 分支 + `serverTls()` API（`admin.ts` 新增 `ServerTls` 接口））：显示启用状态/端口/主机/证书到期/SHA-256 指纹，指纹一键复制，供 App 端 TOFU 核对。验证：`go test` 全绿（新增用例）、`vue-tsc --noEmit` 无错、Vitest 380 例全绿（settingsNav 计数 13→14 项同步更新）。随后热修媒体库抖动：打开图片/视频/内联音乐时浏览区随 v-if 卸载、文档高度骤减致 scrollY 被钳制跳变——`watch(vidOpen)`/`watch(imgOpen)`/`openMusicInline` 三处 nextTick 内 `window.scrollTo({top:0})` 显式归位；重打包 1.18.39（-Overwrite）并重启，浏览器确认服务端已出 post-fix bundle（index-ASPAPa7A.js）。
> **已完成（2026-12-07，T1 设计系统一致性第八批：合集页与文件详情页弹层 Compose 化，Android 2.4.8 / vc219）**：`CollectionsActivity` 5 处与 `FileDetailActivity` 4 处 View 弹层全部迁到 Compose —— 合集动作单 / 新建合集 / 重命名合集 / 删除合集确认 / 合集条目管理（`ActionSheet` / `InputSheet` / `ConfirmSheet` / `ListSheet`，条目管理点一行移除后重拉合集并把面板接着打开，保留「连续移除」体验）；文件详情的分享动作单（分享链接 / 复制直链，「取消」动作在 `ActionSheet` 内自带关闭）/ 重命名（`InputSheet`，空名就地报错）/ 移动到（`ActionSheet`，目标列表已排除当前所在库，`subtitle` 显示库路径）/ 删除确认。两页均改用 `private val sheets = SheetHost(this)`，`Sheet(this` **5 → 0**、`= Sheet(` **4 → 0**。`SheetMigrationTest` 12 → 14 例（新增「合集页没有View弹层了」「文件详情页没有View弹层了」）。验证：`:app:compileDebugKotlin` 通过；`:app:testDebugUnitTest :app:lintDebug` **613 例 0 失败**、lint 0 error（73 warning / 3 info）；`:app:verifyRoborazziDebug` 43 张基线未变（弹层不在快照范围）。
> **已完成（2026-12-07，T1 设计系统一致性第七批：对话空间弹层 Compose 化，Android 2.4.7 / vc218）**：`SpaceActivity` 的 7 处 View 弹层全部迁到 Compose —— 长按消息动作单（`ActionSheet`，回复带原文摘要副标题）、附件动作单、保存到存储库（存储库列表 → `ActionSheet`）、逐层选文件夹（`ActionSheet` 每层重建选项，含「保存到当前文件夹」「上一级」）、空间管理（`FormSheet`：容量摘要 + 附加内容里的通知开关 + 危险动作「清空这个账号的空间」）、清空空间与删除消息确认（`ConfirmSheet`）。新增 `ui/space/SpaceNotifySwitchRow.kt` 的 `SwitchRow(title, subtitle, checked, onCheckedChange)` 通用开关行，替掉原来手工拼的 `LinearLayout + MaterialSwitch`。`Sheet(this` 7 → **0**；`SheetMigrationTest` 10 → 12 例。验证：`:app:compileDebugKotlin` 通过；`:app:testDebugUnitTest :app:lintDebug` **611 例 0 失败**、lint 0 error；`:app:verifyRoborazziDebug` 43 张基线未变。
>
> **已完成（2026-12-07，T1 设计系统一致性第六批：目录选择器 Compose 化，Android 2.4.6 / vc217）**：新增 `ui/sheet/DirBrowserSheet.kt`（`DirEntry` / `DirBrowserState` / `DirBrowserSheet`），把 `VaultActivity` 最后两处 View 弹层 `showVaultDirPicker`（移动到 / 复制到）与 `pickLibrary`（导出到存储库 / 导入文件）迁完 —— `VaultActivity` 的 `Sheet(this` 由 2 处降到 **0 处**，全页弹层均为 Compose。组件能力：`crumbText` 面包屑、`rootEntry` 固定根目录行、`upEntry` 按当前路径算上一级、`currentFolderEntry` 多选时「导入当前文件夹」、`loader` 按层取条目（失败回落空列表）、`multiSelect` 下文件点击勾选 / 目录点击进入且长按整体加入（`combinedClickable`）、`pickedCountText` 计数提示、`onPrimary` 返回非空文案即就地报错不关面板。导航状态（当前路径、勾选集）由组件内部持有，调用方只拿最终路径与勾选列表。验证：`:app:compileDebugKotlin` 通过；`:app:testDebugUnitTest :app:lintDebug` **609 例 0 失败**、lint 0 error；`:app:verifyRoborazziDebug` 43 张基线未变。`SheetMigrationTest` 由 9 例扩到 10 例（保险箱页 0 处 `Sheet(this`、不得 `customArea()`、两个目录选择器必须用 `DirBrowserSheet`；新增目录选择器能力护栏）。

> **已完成（2026-12-07，T1 设计系统一致性第五批：保险箱页弹层 Compose 化，Android 2.4.5 / vc216）**：评审 A-18 的第五批，主战场是 `VaultActivity` 的 13 处 View 弹层。① 组件增强：`ActionItem` 加 `subtitle`、`ActionSheetState` 加 `subtitle`（原 `sheet.row(icon, title, subtitle)` 的副标题得以保留）、`FormAction` 加 `iconRes`（指纹解锁一类「带图标的动作行」）、`FormSheetState` 加 `errorText` 与 `validate(values, segment) -> String?`（跨字段校验，如「两次密码不一致」「新密码至少 4 位」，错误显示在面板内而不是只弹 toast）。② 迁移 11 处：`promptSetup`（创建保险箱 = 2 个密码输入 + 一致性校验）、`showPasswordSheet`（指纹动作 + 密码输入 + 错误回填）、`showChangePassword`（当前密码/新密码 + 规则校验）、`showMkdir`、`renameEntry`（`InputSheet`，预填原名、同名即跳过）、`showBatchActions`（5 个带图标与副标题的动作）、`showEntryMenu`（视图/下载/收藏/打包/重命名/移动/复制/详情/导出/删除）、`showVaultFavorites`（`ListSheet`，收藏与最近两段 + 清空最近）、`showVaultInfo`（`InfoSheet`）、`confirmBatchDelete`、`confirmDelete`（`ConfirmSheet`，危险样式）。`VaultActivity` 的 `Sheet(this` 由 13 处降到 2 处（`showVaultDirPicker`、`pickLibrary` 两个手工目录浏览器留待下一批用 `DirBrowserSheet` 处理）。③ 新增 `private val sheets = SheetHost(this)` 统一宿主，弹层状态全部走 `sheets.show { } / sheets.dismiss()`。④ `SheetMigrationTest` 由 6 例扩到 9 例（保险箱页只允许剩 2 处 `Sheet(this` 且不得再出现 `sheet.row(` / `sheet.danger(`、必须同时用到六种 Compose 弹层、`ActionItem.subtitle` / `FormSheetState.errorText` / `FormSheetState.validate` / `FormAction.iconRes` 必须存在）。验证：`:app:compileDebugKotlin` 通过；`:app:testDebugUnitTest :app:lintDebug` **608 例 0 失败**、lint 0 error；`:app:verifyRoborazziDebug` 43 张基线逐像素未变（弹层在独立 `Dialog` 窗口，快照不涉及）。

> **已完成（2026-12-07，T1 设计系统一致性第四批：View 弹层继续 Compose 化，Android 2.4.4 / vc215）**：评审 A-18（`Sheet` 反向依赖 View 层）的第四批，也是「让二级页弹层统一」的关键一步。① 新增 `ui/sheet/SheetHost.kt`——给 View 版页面挂一个 **1dp** 的 Compose 弹层宿主（叠加在 `android.R.id.content` 最上层，`DisposeOnViewTreeLifecycleDestroyed` 释放；真正的弹层由 `Dialog` 在独立窗口绘制，所以宿主不占位、不挡点击），首次 `show()` 才创建。② 新增 `ui/sheet/FormSheet.kt`——通用表单弹层 `FormSheetState(title, subtitle, texts, info, fields, segments, selectedSegment, actions, extra)` + `FormActionStyle(Primary/Tonal/Danger)` + `FormField(required/requiredError/numeric/password)`，覆盖「键值信息 + 多行输入 + 分段选择 + 二维码等附加内容 + 多个动作」这类混合场景；`FormPanel` 与 `FormSheet` 分离，`PanelColumn`/`PanelHandle` 改为 `internal` 复用。必填项留空时就地报错并停在弹层里；动作回调拿到全部输入值与分段下标。③ 迁移 11 处弹层：`TrashActivity`（行操作动作单、彻底删除确认、清空回收站确认）、`DevicesActivity`（设备详情 = 信息 + 别名输入 + 保存/拉黑/踢下线/关闭；拉黑 / 踢下线 / 清空三处确认）、`SharesActivity`（行操作动作单、分享链接面板含 Compose `Image` 渲染的二维码、新建分享 = 3 个输入 + 分段选择 + 创建/取消、取消分享确认）。三页共 11 处 View 弹层归零，全仓 `Sheet(` 实例化由 69 处降到 58 处。④ 新增 `SheetMigrationTest` 6 例护栏（三页不得再出现 `Sheet(this` / `sheet.row(` / `sheet.danger(`、三页必须挂 `SheetHost` 且走 `sheets.show`、宿主必须 1dp 且用 `DisposeOnViewTreeLifecycleDestroyed`、`FormSheet` 必须有必填校验与三种动作样式、状态必须支持 info/texts/fields/segments/extra 且分段下标回传、分享二维码必须用 `asImageBitmap()` 且不得再 `customArea()`）。验证：`:app:compileDebugKotlin` 通过；`:app:testDebugUnitTest :app:lintDebug` **605 例 0 失败**、lint 0 error；`:app:verifyRoborazziDebug` 43 张基线逐像素未变（弹层不在快照范围，页面布局零改动）。

> **已完成（2026-12-07，T1 设计系统一致性第三批：空态统一 / 主题兜底告警 / 输入框可保存，Android 2.4.4 / vc215）**：评审布局样式 #10（空态 3 套）、#22（`ThemeColors` 兜底灰）、#15（`rememberSaveable` 0 次）。① 空态统一：`ui/common/EmptyState.kt` 抽出 `EmptyStateBody`（插画 + 标题 + 说明 + 主行动胶囊，胶囊背景画在 `Box` 上并给 `heightIn(min = 34.dp)`，避免文字高度依赖字体度量被压扁）与新的 `EmptyStateView(kind, title, hint, actionLabel, onAction, modifier, verticalPadding, centerVertically)`，`EmptyKind` 新增 `Trash`（Canvas 画桶身 / 桶盖 / 竖纹），四套旧空态全部改为委托——`LinNasComponents.EmptyState`（会话 / 唤醒页）→ `Generic`、`MediaScreen.EmptyState` → `Media` + 重试、`TrashScreen.EmptyState` → `Trash`、`FilesEmptyState`（含筛选无结果的 `Search` 分支与「清空筛选」动作）；`EmptyStateCard` 改用同一份 `EmptyStateBody`。② 主题兜底：`ThemeColors.color` 先判 `hasValue(0)`，缺失时 debug 打一行日志（英文字面量，避免触发 i18n 护栏）再回落 `0xFF88919F`；复核确认评审「兜底灰导致 `isDark` 误判」已不成立——`LinNasColors.isDark` 取自 `luminance(ink)`，新增护栏钉住这一点。③ `SheetDialogs.InputSheet` 的输入文本改 `rememberSaveable(state)`。新增 `EmptyStateTest` 6 例（插画只有一处定义、四套都委托 `EmptyStateView`、`Trash` 分支存在、`ThemeColors` 必须判 `hasValue` 且留日志、输入框必须 `rememberSaveable`、`isDark` 必须由 `luminance(ink)` 推导）与两张空态快照（`empty_states.png` 文件 / 筛选、`empty_states_2.png` 回收站 / 媒体）。验证：`:app:testDebugUnitTest :app:lintDebug :app:verifyRoborazziDebug` **599 例 0 失败**、lint 0 error、43 张基线（41 + 2 新增）全部通过。
> **已完成（2026-12-07，审计 T-03：回收站字节容量上限，服务端 1.18.38 / Web 2.5.7）**：原来只有 `TrashRetentionDays`（默认 30 天），删一个大目录就能立刻撑满盘，保留期帮不上忙。新增 `Config.TrashMaxMB`（新装默认 **10240 MB**，`0` = 不限制；老配置里没有该键 → 保持 0，**避免升级时突然清空回收站**）；`trash.go` 新增 `cleanTrashBySize`：按 `TrashedAt` 最旧优先淘汰，**永远保留最新一项**（否则「删除」等于永久删除，与回收站语义相反），单条本身超上限也保留并在日志里体现；目录条目用 `pathSize` 递归统计（`trashItem.Size` 对目录只是 4 KB，不递归等于没设上限）；`housekeeping.go` 每轮先按天清理、再按字节淘汰，各自打一行日志。设置侧：`/api/settings` 增 `trashMaxMB`（读写，负数归 0、上限 100 TB）与 `trashUsedBytes`（只读，来自 `trashUsage`），Web 设置页在「回收站」段新增「容量上限(MB)」输入并显示「当前占用 / 上限」。验证：`go vet` 干净、`go test ./...` 全绿（19.6s，新增 `trash_capacity_test.go` 5 例）、`vue-tsc --noEmit` 无错、Vitest 53 文件 375 例全绿。
> **已完成（2026-12-07，审计 T-04：配对链路去全局令牌，服务端 1.18.37 / Web 2.5.6）**：复核发现原实现把 `cfg.Token`（等价永久 admin）同时暴露在三处——**UDP 广播每 3 秒一次**、公开的 `GET /api/pair`、公开的 `/pair` 页（明文打印），同网段任何设备都能直接拿到全站控制权。改法：新增 `server/paircode.go` 配对码池（`randHex(16)`、TTL 120 秒、命中即删的单次使用、池上限 16、绑定签发者 `userID/username/role`）；`PairInfoFor` 重构成 `pairInfo(ip, code, expiresIn)` 骨架，公开调用传 `code=""` → payload 与 `linnas://pair` URI **完全无凭据**；新增 `PairInfoForConnect`（仅已登录签发）、`GET /api/pair/qr/connect`（`accessUser`，带码二维码只能登录后拿）、`POST /api/pair/claim`（公开，`Take` 掉码后用 `auth.NewSession` 发**全新** token，与码无关，真正的单次使用）；`withToken` 增加一条分支：凭据既不是全局令牌也不是会话时试 `pairCodes.Take` → `auth.AdoptSession`（**沿用原字符串**，否则 2.4.x 及更早的 App 扫完码立刻 401），升级后是普通会话——出现在「活跃会话」里、可单独吊销、受闲置锁定与 `sessionMaxDays` 约束。公开 `/pair` 页去掉令牌段落并说明「要扫码直连请用已登录的管理端」；Web `PairView` / `SetupWizard` 的二维码改用 `/api/pair/qr/connect`，配对页加「2 分钟有效 / 刷新二维码」（`qrNonce` 驱动重新请求）。**残留风险**：老 App 把码当 token 长期用，码在被使用后不再按 120 秒过期（已转为会话），要真正「用一次就失效」需 Android 改读 `code=` 并调 claim，留待下一轮 Android 批次（需递增 `versionCode` 并发 APK）。验证：`go vet` 干净、`go test ./...` 全绿（19.2s，新增 `paircode_test.go` 11 例）、`vue-tsc --noEmit` 无错、Vitest 53 文件 375 例全绿；产物 `release/linNasPro-server-1.18.37-windows-amd64.exe`。
> **已完成（2026-12-07，审计首批整改：服务端 1.18.36 / Web 2.5.5）**：按 [docs/PROJECT_AUDIT_2026-12-07.md](docs/PROJECT_AUDIT_2026-12-07.md) 的 S 级清单落地。**T-05 媒体直链去 token**：服务端新增 `mediaCookieName = "linnas_media"`，登录下发（`Path=/api/`、`HttpOnly`、`SameSite=Strict`、`Secure` 随 TLS）、登出清除；`withToken` 只在 **GET/HEAD** 读 Cookie（写方法仍必须 `X-Token`，守住 CSRF），`?token=` 保留兼容外部播放器与旧书签，老浏览器首次带 `X-Token` 请求时补发 Cookie（升级不用重新登录）。Web 侧 `streamUrl()` 不再拼 token、删除 `withToken()`，`PairView` / `SetupWizard` / `PlayerModal` 同步去包裹。**T-01 在线备份一致性**：服务端新增 `-snapshot-data <数据目录> <输出目录>`（`snapshot.go`，复用 `backup.go` 的 `VACUUM INTO`，非 SQLite 文件按文件头跳过），`backup-data.ps1` 增 `-SnapshotExe` / `-Force`——服务运行中默认拒绝裸复制，快照优先并跳过已被快照覆盖的 `-wal/-shm`，manifest 记 `snapshotMethod`；实机在线快照：主库 4KB + WAL 309KB → 168KB 单文件。**T-29 会话绝对寿命**：`Config.SessionMaxDays`（默认 30、`0` = 不限制）+ `authStore.maxAge` + `expiredLocked()` 同时约束 `Get()` 与 `Sessions()`，`Created == 0` 的老会话不追溯判死。**T-30** `mdns.go` 抽出 `collectIPv4Addrs()`，无 IPv4 时首次告警、恢复记一条。**T-33** `scripts/linnas-state.ps1` / `backup-keystore.ps1` 补 UTF-8 BOM——无 BOM 时 PS 5.1 按 GBK 解码，中文注释会吞掉下一行，`$script:LinnasDataDirName` 被并入注释导致默认数据目录解析成 `server/`，不传 `-DataDir` 的备份产出空目录（恢复即清空数据）；`AGENTS.md` 已写入该硬性约定。验证：`go vet` 干净、`go test ./...` 全绿（19.4s，新增 `media_cookie_test.go` 7 例 + `snapshot_test.go` + 会话/ mDNS 用例）、`vue-tsc --noEmit` 无错、Vitest 53 文件 375 例全绿、`test-backup-restore.ps1` 通过；产物 `release/linNasPro-server-1.18.36-windows-amd64.exe`（subsystem=2 已校验）。
> **已完成（2026-12-07，T1 设计系统一致性第二批：轻提示统一 Snackbar，Android 2.4.2 / vc213）**：评审布局样式 #17（28 处 Toast 无 Snackbar）。新增 `Snack.kt`：`object Snack` 用 `Application.ActivityLifecycleCallbacks` 跟踪当前可见 Activity（`WeakReference`，Paused/Destroyed 清空），`show(msg, actionLabel?, onAction?)` 两个重载；提示条用 `MaterialShapeDrawable` 取 12dp 圆角 + `lSurfaceHigh` 底 + `lOutline` 1dp 描边 + `lText` 字 + `lPrimary` 动作色，四周边距 16dp，因此跟随十套主题、也不会盖住底部导航；拿不到 Activity（后台 Service / Activity 正在结束）时自动退回系统 `Toast`，保证提示不丢。迁移 24 个文件共 24 处调用为 `Snack.show(<msg>)`（`LoginActivity`、`MainActivity`、`ServerConnectActivity`、`SpaceActivity`、`VaultActivity`、`TrashActivity`、`WolActivity`、`FavColActivity`、`CollectionsActivity`、`CollectionPicker`、`ShareReceiverActivity`、`SharesActivity`、`SessionsActivity`、`SecurityCenterActivity`、`OfflineCacheActivity`、`PlayerActivity`、`ImageActivity`、`FileDetailActivity`、`AddLibrarySheet`、`ScreenScaffold`、`ui/settings/PreferencesActivity`、`ui/settings/ChangePasswordActivity`、`ui/backup/BackupActivity`），并删掉不再使用的 `android.widget.Toast` import。新增 `SnackTest` 4 例（`src/main` 除 `Snack.kt` 外不得出现 `Toast.makeText`、`Snack.kt` 里回退只剩 1 处且必须判 `isFinishing/isDestroyed`、`LinNasApp` 必须调 `Snack.attach(this)`、`Snack.show` 调用点 ≥ 20）。验证：`:app:testDebugUnitTest :app:lintDebug` **591 例 0 失败**、lint 0 error；`verifyRoborazziDebug` 41 张基线逐像素未变（提示条不在快照范围内）。
> **已完成（2026-12-07，T1 设计系统一致性第一批：字号阶梯 / 列表 key / 令牌落地，Android 2.4.1 / vc212）**：评审布局样式 #06 / #13 / #14 / #24 的第一批。① 字号：全仓 21 处 `10.5 / 11.5 / 12.5 / 13.5 sp` 半档统一到 `compose/LinNasDesign.kt` 的 `LinNasType`（11 / 12 / 13），涉及 `FavColActivity`、`VersionCheckActivity`、`VaultScreen`、`AppBottomBar`、`MediaScreen`、`EmptyStateCard`；② 列表：`ActionSheet`（`key = { it.label }`）、`PlayerSheets` 两处选集 + 一处排序（`key = { pos -> shown[pos] }`）、`BackupActivity` 备份记录（`key = { i -> i.toString() + ":" + names[i] }`）补齐稳定 key；③ 令牌落地（像素不变）：`LinNasRadius` 增 `ROW = 12` / `SHEET = 24`，`LinNasSpace` 增 `sheetHorizontal = 20.dp` / `sheetVertical = 18.dp` / `rowVertical = 14.dp`（均取既有弹层实测值），`ActionSheet` 与 `SheetDialogs` 的面板内边距、行圆角、行内边距改用令牌；④ 首页 hero 底部压暗色 `Color(0xFF04060A)` 收进新令牌 `LinNasScrim.hero` 并注明「非主题化」——它压在白色标题与统计数字下面，跟随主题会在浅色主题下把对比度洗掉，所以是「收进令牌」而不是「改成主题色」（先试过 `lin.ink`，截图对比确认浅色主题下白字明显发灰，已回退）。新增 `DesignSystemTest` 5 例（禁半档字号、列表 items 必须带 key、令牌使用次数下限、弹层必须走令牌、hero 必须走令牌且不得出现裸色值）。验证：`:app:testDebugUnitTest :app:lintDebug` **587 例 0 失败**、lint 0 error；`verifyRoborazziDebug` 41 张基线逐像素未变。
> **已完成（2026-12-07，T2 安全收口：HTTP → HTTPS，服务端 1.18.35 / Android 2.4.0 / vc211）**：评审安全 #1（明文 HTTP）。**服务端**：新增 `server/tls.go`——`DefaultTLSPort = DefaultPort + 2 = 52782`（避开 HTTP 52780、UDP 发现 52781 与上游 52700/52701，满足 `server/coexistence_test.go` 硬约束）；`ensureTLSMaterial()` 在 `<数据目录>/tls/` 生成 ECDSA P-256 自签证书（10 年、`IsCA`），剩余不足 30 天、文件损坏或当前局域网 IP 不在证书覆盖范围（DHCP 换址）时自动重签；`Config` 新增 `tlsEnabled` / `tlsPort`，`scheme()` / `publicPort()` 供配对与日志使用；`main.go` 在 HTTP 之外另起 TLS 监听（失败只记日志不致命，关闭流程一并 shutdown）；新增公开接口 `GET /api/server/tls`（`publicPaths` 放行，配对前就要展示指纹）返回 `enabled/port/scheme/hosts/fingerprint/fingerprintColon/notAfter`；`pair.go` 的配对信息带上 scheme / tlsPort / 指纹。新增 `server/tls_test.go` 6 例（生成与持久化、IP 变化重签、冒号指纹、端口不撞车、scheme 与 publicPort、公开接口），`go test ./...` 全绿（13.5s）。**客户端**：新增 `TlsTrust.kt`（TOFU 固定——`fingerprint()` 取叶子证书 DER 的 SHA-256 大写十六进制、`colonForm()`、`pin/pinned/forget`、`verifyOrPin()` 首次记录、不一致抛 `SSLPeerUnverifiedException`、`trustManager/socketFactory/configure()` 注入 OkHttp、`applyProcessDefaults()` 改 `HttpsURLConnection` 默认信任链以覆盖 ExoPlayer）与 `TlsBootstrap.kt`（`info()` 读 `/api/server/tls`、`preferred()` 探测后把 `http://host:port` 升级为 `https://host:tlsPort`，`/api/health` 通过才切换、失败回落原地址）；四处 OkHttp 客户端（`HttpCore`、`Discovery`、`VersionCheckActivity`、`transfer/TransferService`）统一走 `TlsTrust.configure`；`ServerConnectActivity` 连接前调 `TlsBootstrap.preferred()` 并在首次固定指纹时提示「已加密连接」；设置 →「连接与账号」→「服务器与安全」新增指纹行与「重新信任证书」（`TlsTrust.forget()`，带中间人风险说明的确认框）。新增 `TlsTest.kt` 7 例（指纹口径、冒号形态、四个客户端都装校验、进程默认信任链、不一致必须抛异常、连接流程会升级、设置页可重新信任）。**取舍**：系统 `DownloadManager` 是独立进程注入不了信任链，App 下载本就统一走 `TransferService`；mDNS 仍只广播 HTTP，靠连接时的探测自动升级；浏览器直链下载的一次性票据（安全 #16）仍待办。验证：`go test ./...` 全绿、`:app:testDebugUnitTest :app:lintDebug` **582 例 0 失败**、lint 0 error、41 张快照逐像素未变。文档：新增 `docs/TLS.md`（端口 / 开关 / 证书 / 客户端行为 / 指纹核对 / 浏览器与 Tailscale / 已知取舍），`docs/COEXISTENCE.md` 补 TLS 端口行。

> **已完成（2026-12-07，B16 首帧懒装配 + 去列表 crossfade，2.3.1 / vc210）**：评审 #4 与 #21。① #4：`MainActivity` 原来在 `onCreate` 里把 5 个页面的 `ComposeView` 全 `setContent` 一遍（媒体 / 传输两个 Tab 的 `bind()` 也在 `onCreate` 直接调，首页 / 我的页在 `setupV4Pages()` 里组合），首帧要为看不见的页面付组合与首帧代价。改为：构造 Controller 照旧、页面数据（`State` 对象）照旧初始化，但组合树推迟——新增 `ensureTabBound(tab)`，`selectTabFor()` 一进来先按 Tab 懒装配，`setupV4Pages()` 只准备数据，首页 / 我的页的 `setContent` 抽成 `composeHome()` / `composeMe()` 供首次进入时调用。文件页是主页面仍 eager bind（`⋯` 动作表 `installOverlayHost()` 依赖它）。② #21：去掉 7 处滚动列表缩略图的 `crossfade(true)`（`ui/files/FilesList.kt`、`ui/media/MediaScreen.kt`、`ui/image/ImageFilmstrip.kt`、`ui/player/PlayerSheets.kt`、`ui/vault/VaultScreen.kt`、`CollectionsActivity.kt` 两处、`SpaceActivity.kt`），单张大图（`ui/files/FileDetailPane.kt`、`ImageActivity.kt`）仍保留淡入。护栏：新增 `PerfLazyTest` 5 例（切 Tab 才装配 / onCreate 不再 eager bind 媒体与传输页 / `setupV4Pages` 不含 `setContent` / 7 个列表文件不含 `crossfade(` / 两处大图仍含 `crossfade(`）。验证：`:app:testDebugUnitTest :app:lintDebug` **575 例 0 失败**、lint 0 error；`recordRoborazziDebug` 41 张基线逐像素未变。

当前组件版本（2026-12-07）：Windows 服务端 **1.18.34**；Android 客户端 **2.3.1**（`versionCode` 210）；Web 管理端 **2.5.1（未发布）**（Vue 3 重构版,P0~P5 全部交付,已切换为内嵌 UI,四界面 UX 优化批 0~3 完成；后续重构规划见 [docs/WEB_MODERNIZATION_PLAN.md](docs/WEB_MODERNIZATION_PLAN.md) 与 [docs/WEB_UX_OPTIMIZATION_PLAN.md](docs/WEB_UX_OPTIMIZATION_PLAN.md)）。发布流程见根目录 [RELEASING.md](RELEASING.md)。

> **已完成（2026-12-07，Android 四维评审合并 + B0 度量与守门，1.9.91 / vc193）**：把 `docs/reviews/LinNasPro_Android_四维评审_2026-12-06.md` 的 109 条按「可同时验收 / 可独立回滚」重切成 B0–B8 并落进 [docs/ANDROID_QUALITY_BACKLOG.md](docs/ANDROID_QUALITY_BACKLOG.md)（唯一排期表，含对原报告 6 处按实况修正：A-01 比报告更重、132 个 debug 包源于 `release.ps1` 默认 `assembleDebug`、`?token=` 要同时改 ExoPlayer/Coil/DownloadManager、FileProvider 降 P2、播放通知 `VISIBILITY_PUBLIC` 是有意、上传分块已双端 16 MiB 对齐）。B0 落地四项基础设施：① 调试版 StrictMode（主线程磁盘 / 网络 + 可泄漏 Closeable，`penaltyLog`，release 零开销）；② `MainActivity` `reportFullyDrawn()` 冷启动口径；③ Roborazzi 基线 11 → 41 张（10 主题 × 首页 / 文件 / 设置，`ContextThemeWrapper` 切 XML 样式 + 单次 `setContent` 用 `mutableStateOf` 驱动，旧 11 张逐像素未变）；④ Room `exportSchema = true` + `ksp room.schemaLocation`，schema 快照入库并挂到 androidTest assets。另外 `release.ps1` 默认改出 **release 签名包**（debug 包改显式 `-DebugBuild`，与 `-ServerOnly` / `-AllowDebugSigning` 互斥），AGENTS / RELEASING 口径同步改 `-release.apk`。验证：`:app:testDebugUnitTest` 全绿（含 i18n 守卫）、`:app:recordRoborazziDebug` 出 41 张基线；B1 安全 → B2 可见性事故 → B3 主题（以 `design/tokens.json` 为准重生成 `colors.xml`）继续。

> **已完成（2026-12-07，A-18 第三批：Compose 版详情 / 单选弹层，Android 2.0.0 / vc204）**：`ui/sheet/SheetDialogs.kt` 追加 `ChoiceOption` / `ChoiceSheetState` / `ChoiceSheet`（单选列表，选中项主色加粗 + 圆点）与 `InfoRow` / `InfoSection` / `InfoSheetState` / `InfoSheet`（分组键值详情，路径等宽、内容区 `verticalScroll` 上限 420dp），并抽出 `PanelColumn` / `PanelHandle` 两个私有壳复用面板圆角与把手；`FileTabController` 的 `showInfoDialog` 从 View 层 `Sheet` 的 `section` / `keyValue` 改为构造 `InfoSection` 列表，`chooseTypeFilter` / `chooseSizeFilter` / `chooseTimeFilter` 三处改走 `ChoiceSheetState`（键与名称数组原样保留，`checked` 由当前筛选项决定）。`SheetDialogsTest` 补 3 例（详情与单选弹层已定义、`showInfoDialog` 不得再 `Sheet(ctx`、三个筛选必须走 `ChoiceSheetState`）。验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（554 例全绿、lint 0 error）。Android 版本号自此进入 2.x。
>
> **已完成（2026-12-07，更新包下载 401 修复 + A-18 第四批，2.1.0 / vc205）**：① 修 2.0.0 内测反馈的「检查更新能查到新版本、下载却报 HTTP 401」——B7 把令牌从 URL 挪到 `X-Token` 头时，`VersionCheckActivity.downloadApk` 这条路径漏加请求头，而 `/api/app/apk` 走 `accessUser` 守卫（`api.go:306` 只认 `X-Token` 头或 `?token=`）；现在补 `header("X-Token", token)` 并把 401 映射为「登录状态已失效」文案，另加 `TokenUrlTest.更新包下载走XToken请求头` 护栏。注意：**「复制直链到浏览器」这条路径没有（也不该有）令牌**，浏览器打开仍是 401，属 B7 的既有取舍，后续靠服务端一次性下载票据（安全 #16）解决。② A-18 第四批：`ActionItem` 增加可选 `iconRes`（`ActionSheet` 行内渲染 20dp 图标），`FileTabController.showBatchActions` 从 View 层 `Sheet` 改成 `ActionSheetState` 并保留全部条件分支与图标；`showContentSearch` 改为 `InputSheetState`（保留「至少两个字符」校验）。`SheetDialogsTest` 7 → 9 例。验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（557 例全绿、lint 0 error），41 张快照基线未变。
>
> **已完成（2026-12-07，A-18 第二批：Compose 版输入框与确认框，1.10.1 / vc203）**：新增 `ui/sheet/SheetDialogs.kt`（`InputSheetState` / `ConfirmSheetState` 两个数据类 + `InputSheet` / `ConfirmSheet` 两个 composable，`OutlinedTextField` 走 `LocalLinNasColors` 语义色，面板圆角 24dp、危险动作取 `lin.danger`、空值错误就地显示、键盘 Done 直接提交），并挂到同一个浮层宿主 `R.id.app_overlay_compose`；`FileTabController` 的 `mkdirDialog` / `renameDialog` / `deleteConfirm` 三处从 View 层 `Sheet`（`input` + `primary` + `onEnter` / `danger` + `tonal`）改为状态驱动，`doMkdir` / `doRename` 由接收 `Sheet` 改为接收 `String`。新增 `SheetDialogsTest` 5 例（两个 composable 已定义、三处弹层不得再 `Sheet(ctx`、必须走新状态类、`emptyError` 仍在两处）。验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（551 例全绿、lint 0 error）。
>
> **已完成（2026-12-07，B10 / A-18 第一批：Compose 版动作单，1.10.0 / vc202）**：新增 `ui/sheet/ActionSheet.kt`（`ActionItem` / `ActionSheetState` / `isDestructiveAction` 纯函数 + `ActionSheet` composable，底部对话框、行高 52dp、面板圆角 24dp、危险动作取 `lin.danger`），挂在 activity 根部的浮层宿主 `R.id.app_overlay_compose` 上（原先只放目录选择器），并把 `FileTabController.showActionSheet` 从 View 层 `Sheet` 换成 `ActionSheetState` + `installOverlayHost()`；因为媒体页长按与文件页共用同一动作表，这一处同时覆盖了文件页、媒体页与批量操作三个入口。其余 148 处 `Sheet` 保持不动（A-18 后续批次）。新增 `ActionSheetTest` 8 例（危险动作判定 4 例 + 数据类 2 例 + 两条源码契约：动作单不得再 `new Sheet(ctx`、必须复用浮层宿主）。验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（546 例全绿、lint 0 error）；`:app:recordRoborazziDebug` 后 41 张基线逐像素未变（动作单不在快照范围内）。

> **已完成（2026-12-07，B9 单项收尾：A-16 / A-17 / 样式 05，1.9.99 / vc201）**：① 样式 05 —— 新增 `BaseThemedActivity`（`onCreate` 首行 `setTheme(ThemeStore.styleRes(this))`），`ScreenScaffold` 改继承它并删掉自己的 `setTheme`；实测这 8 个页面本来就走 `ScreenScaffold.onCreate`（评审按文件 grep 漏了基类），所以是"结构上钉死 + 加护栏"而非修活 bug。② A-16 —— 删掉 `FileFilters` 自带的 `VIDEO/IMAGE/AUDIO/ARCHIVE` 四套集合与 `TrashScreen` 的 `imageExts/videoExts/audioExts`，分类一律引用 `FileKinds`；`FileKinds.IMAGE` 补 `tif/tiff` 防止回收站回退。③ A-17 —— 体积文案收敛到 `FileFormat.size(n)` 与新增的 `FileFormat.sizeMB(mb)`：`TransferFormat.size`、`ShareIntake.humanSize`、`PlayerController.fmtSize`、`SpaceActivity.fmtSize`、`HomeUiState.sizeTextMB`、`FileTabController.fmtGB`、`LibraryAdminActivity.formatBytes`、`AddLibrarySheet.formatMb`、`StorageActivity.formatGB` 全部改为委托；顺带修掉 `FileTabController.fmtGB` 把「GB 数 ≥ 1024」当 TB 的判据 bug（1.5GB 盘显示 `0.0 TB`）。新增 `SizeThemeConsistencyTest` 5 例（进位取值、三入口同串、全仓无本地格式化实现、扩展名单一来源、每个 Activity 有主题入口）。验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（538 例全绿、lint 0 error）；`:app:recordRoborazziDebug` 后 `files.png` / `settings.png` / `trash.png` 三张基线更新（体积小数位与首页容量口径变化），已目视核对首页 `537 GB / 2.1 TB`、文件行 `2.2 GB · 11-09 06:13`。

> **已完成（2026-12-07，B8 交互收敛，1.9.98 / vc200）**：① A-05 媒体页动作入口：`TabHost` 新增 `fun showEntryActions(e: Entry)`，`MainActivity` 转给 `FileTabController.showRowActionsFor(e)`（原 `onRowMore(row, anchor)` 的动作表整体复用，入口从 `row.e` 改为参数 `e`），`MediaScreen` / `GridContent` / `ListContent` / `MediaCell` / `MediaRow` 逐层透传 `onRowMore`，行尾加 `⋯`（`ic_more`），长按与按钮都走同一动作单。② A-06 搜索长按：`SearchScreen` / `SearchResultList` / `SearchRow` 加 `onRowMore`（`combinedClickable`），`SearchActivity.showHitActions()` 用老 `Sheet` 给「打开 / 打开所在目录 / 收藏（按当前收藏态切换文案）/ 详情」，写操作仍回文件页。③ A-07 回收站真排序：`TrashSort{TIME,NAME,SIZE}` + 纯函数 `trashSorted(items, sort)`，`SectionHeader` 整行可点、`TrashActivity.rebuildRows()` 只重排本地缓存不发请求。④ A-14 筛选空态：`FilesHeaderState.filtered` 与 `FilesEmptyState(filtered, onClearFilters)`，`filterFiles()` 先算过滤结果再 `applyAndSubmit(rows)`，删掉 `headerState.empty = resp.entries.isEmpty()` 这条用未过滤条目数覆盖的赋值。验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（533 例全绿、lint 0 error）；`:app:recordRoborazziDebug` 后 `files.png` / `settings.png` / `trash.png` 三张基线更新（回收站表头多了可点排序），目视核对第 1/2 行表头与提示卡正常。
> **已完成（2026-12-07，B7 会话 token 移出 URL，1.9.97 / vc199）**：把 `?token=` 从所有直链里去掉，改由 `X-Token` 请求头携带。① 新增 `HttpCore.serverTokenInterceptor()`：仅当目标 URL 的 `host:port` 与服务端一致且尚未带 `X-Token` 时附加令牌（避免发给第三方域名），挂到 `SharedHttp.client`（Coil 图片 / 看图页 / 主客户端派生谱系）与 `TransferService.TransferHttp`（下载 / 打包）。② 构造器去掉令牌：`ClientFiles.rawUrl/streamUrl/thumbUrl/zipUrl`、`ClientSpace.spaceAttachmentUrl`（新增 `withToken` 参数，仅 ACTION_VIEW 外部应用用 true）、`ClientVault.vaultRawUrl/vaultThumbUrl/vaultUpload/vaultZip/vaultDownload`、`ClientUpload` 与 `ClientSpace` 的分块上传、`ClientFiles.absoluteUrl`（字幕）。③ 三个拿不到拦截器的组件显式加头：`PlayerController` 的 `DefaultHttpDataSource` 增加 `"X-Token" to client.effectiveToken()`；`Downloads.enqueue` 给 `DownloadManager` 加 `X-Token` 请求头；`VersionCheckActivity.fetchVersion()` 不再拼 `?token=`。④ 新增 `TokenUrlTest` 6 例源码护栏：直链构造器不得再出现 `withToken = true`、外部打开例外只有 1 处、播放器 / 下载器必须有 `X-Token`、两个客户端谱系都挂拦截器、拦截器必须做主机比对与重复头短路、更新检查不得拼 `?token=`。验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（524 例全绿、lint 0 error）、`:app:verifyRoborazziDebug` 通过（41 张基线逐像素未变）。
> **已完成（2026-12-07，B5 删主线程查库总开关，1.9.96 / vc198）**：`AppDatabase` 去掉 `.allowMainThreadQueries()`（此前是 13 处主线程阻塞的总开关），并把热路径改成读内存 / 走 IO：① `OfflineStore` 新增 `doneIndex` 内存索引（`primeIndex` 在 `LinNasApp` 启动线程里预热，`put/putDurable/updateIfStatus/remove/clearAll/trimTo` 增量维护）+ `localFileCached/localFilesCached/cachedSize` 只读接口；`PlaybackStore` 新增 `resumeCache` + `primeCache` + `positionCached`，`save/clear` 同步维护。② 主线程调用点逐个改：`PlayerController` 三处 `PlaybackStore.position` → `positionCached`，`introSizeFallback` → `OfflineStore.cachedSize`；`MainActivity.openOfflineGallery` 全表 + N 次 stat 移入 `withContext(Dispatchers.IO)`；`ImageActivity.applyOfflineSources` 改 `localFilesCached`；`CollectionsActivity` / `FileTabController` / `MediaTabController` 的 `localFile` 与 `OfflineStore.get/all` 包 IO；`OfflineCacheActivity.refresh()` 改 `lifecycleScope.launch { refreshOffMain() }`、清空缓存包 IO；`TransferService` 的 `enqueue/resume/pause/cancel/remove` 改 `suspend` + `withContext(Dispatchers.IO)`，`TransferTabController` 对应包 `host.launch`，`toggleOffline` / `confirmDeleteDownload` / `confirmRemoveOffline` 的查库与删库全部移出主线程。③ 新增 `DbThreadingTest` 9 例源码护栏：全仓不得再出现该开关、内存索引接口必须存在、播放器与三个 Tab 不得同步查库、传输服务状态变更必须是 `suspend`。验证：`:app:testDebugUnitTest :app:lintDebug` BUILD SUCCESSFUL（2m4s，518+9 例全绿、lint 0 error）。产物 `release/linNasPro-1.9.96-release.apk`。

> **已完成（2026-12-07，B4 性能四连，1.9.95 / vc197）**：按评审第 5 章做「不改视觉、可被单测守住」的四类：① 列表 / 网格缩略图按实际显示尺寸请求（新增 `ThumbWidth`：列表 160 / 网格 280 / 详情 720，此前一律 320）并把 `FilesList` 的行分区改 `remember(state.rows)`、`Thumb` 的 `AndroidView.update` 按 URL 打标签跳过重复 `load()`（Coil 的 `ImageView.load` 不判重，原来每帧重新入队）；② `FileFormat.date` 改为 `ThreadLocal<SimpleDateFormat>` 复用（此前每行每帧 new 一个）；③ 两个 1Hz 主线程定时器收敛：`TransferTabController` 加 `polling` 标志、只在传输 Tab 可见时轮询（`MainActivity.onResume` / `selectTabFor` 控制），文件页失败上传数从 `produceState { delay(1_000) }` 改为 `UploadService.observeFailedCount` 推送 + `awaitDispose` 退订；④ 冷启动把 `disks/version/serverName` 改 `async` 并发并把 `refreshMeDisks()` 换成复用已取到的 `meDiskRows(loadedLibs, loadedDisks)`（`/api/disks` 3 次 → 1 次）；另修 `ImageActivity` 的 GIF 裸 `Thread` → `lifecycleScope.launch(Dispatchers.IO)` + `holder.zoom.tag` 防错位 + 32MB 字节上限（`readLimited`），`PhotoBackup` 改 `UNMETERED` + `setRequiresBatteryNotLow(true)` + `setBackoffCriteria(EXPONENTIAL, 30s)`，`Prefs.versionName()` 与 `HttpCore.deviceHeaders()` 加进程内缓存（此前每个 HTTP 请求一次 `getPackageInfo` IPC）。验证：`:app:testDebugUnitTest` 全绿（含新增 `PerfBudgetTest` 11 例：日期格式 / 缩略图宽度行为 + 9 条源码护栏）、`:app:lintDebug` 通过、`:app:recordRoborazziDebug` 通过（`files.png` / `settings.png` 重录）。**未做**：评审 #4（首帧前 8 个 ComposeView 懒装配）与 #21（去掉 `crossfade(true)`），留作后续观察项。产物 `release/linNasPro-1.9.95-release.apk`。

> **已完成（2026-12-07，B3 主题与对话框，1.9.94 / vc196）**：① 评审「样式 03」的 10 个 `t_*_primary` 漂移按 D1 决定以 `design/tokens.json` 为准重生成（blue `#5B9BFF→#6EA8FE`、green `#22D49B→#59D3A6`、amber `#F5A623→#E7B368`、mono `#0FA98A→#2E7D6B`、light `#2563EB→#285BC8`、warm `#D65A1F→#A0521B`、rose `#D06BE8→#C08BD9`、teal `#0FB5CC→#4FB8C9`、lilac `#7C4DFF→#6C5CE7`、blush `#E0506F→#C25E75`），并把原先手写的 `space_input_stroke` 归口到 `tokens.json` 的 `androidComponentColors`（否则重跑生成器会删掉它导致编译失败）；② 评审「样式 01」：`LinNasTheme` 在 `darkColorScheme/lightColorScheme` 之上 `copy()` 把 `surfaceContainer*` / `inverseSurface` / `outlineVariant` / `secondary*` / `tertiary*` / `errorContainer` 等 M3 槽位对齐到本主题的 `lSurfaceHigh` / `lSurface` / `lText`，一次性消掉所有 `AlertDialog` 的紫灰底；③ 评审「样式 02」：`PlayerActivity` 不再 `setTheme(ThemeStore.styleRes(...))`，固定清单里的 `Theme.LinNasPro.Player`（纯黑），并给该主题补齐 11 个 `l*` 语义色属性；④ `LinNasComposeThemeTest` 由「硬编码自证」改为**真漂移校验**：解析 `res/values/colors.xml` 与 Compose 色板逐值比对（10 主题 × 10 色）+ 主题集合一致 + 组件专用色仍在，配合 `node scripts/gen-tokens.mjs && git diff --exit-code` 形成两层护栏。验证：`:app:testDebugUnitTest` 全绿、`:app:lintDebug` 通过、41 张快照重录并目视抽查（10 套主题的首页 / 文件 / 设置主色全部更新，深浅不变）。产物 `release/linNasPro-1.9.94-release.apk`。

> **已完成（2026-12-07，B2 可见性事故，1.9.93 / vc195）**：修掉四条「用户不操作、界面自己变」的可见性事故——① A-01 搜索词幽灵过滤：文件页只剩「搜索入口」后，`FilesHeaderState.query` 却仍被搜索历史写入并被 `filterFiles()` 无条件采用，点一次历史词后每个目录都静默少文件且无清除入口；现已删除该状态、`onQueryChange` / `onSearchChanged` 本地过滤分支、`toggleGlobalSearch` 与头部失效的「全库」按钮（顺带删 6 个词条，中英同步），`filterFiles()` 只做类型 / 大小 / 时间筛选，「更多 → 搜索历史」改为 `SearchActivity.start(ctx, q)` 预填。② A-02 搜索结果里的文件夹改为直接进目录：`SearchActivity.openHit` 的 isDir 分支走 `open_vpath` + `CLEAR_TOP|SINGLE_TOP`（与收藏页同一通道），删掉剪贴板 + Toast 实现。③ A-03 首页「照片」拆出独立分支：`mediaTab.setType("image")` 后再 `selectTab(2)`；`MediaTabController` 新增 `pendingType` / `setType()` 并在 `onTabSelected()` 里一次性消费，避免预加载时页头未就绪。④ A-04 传输页统计卡改与列表同源：`updateStatusCard()` 读 `renderDownloads` 记录的 `lastDownloadsCount`，不再用系统 DownloadManager 的 `linnas_dl` 记录，IO 取数回调里补刷一次。回归网：新增 `VisibilityTest`（5 条源码断言钉住四个事故点）；页面改动导致 `files.png` 与 10 张 `theme_*_files.png` 重录。验证：`:app:testDebugUnitTest` 全绿、`:app:lintDebug` 通过、release 打包成功，产物 `release/linNasPro-1.9.93-release.apk`。

> **已完成（2026-12-07，B1 安全第一批，1.9.92 / vc194）**：按 BACKLOG 的 B1 项落地八处安全整改——① 退出登录清掉生物识别保存的账号密码（`SettingsLogic.logout()` 先 `Prefs.clearBioCredentials` 再 `clearSession`）与保险箱密码；② `AndroidManifest` 加 `allowBackup="false"`（原先默认开启，`linnas.xml` 会随云备份走）；③ 全局访问口令 `token` 从明文 SharedPreferences 迁移进 `BiometricGate`（Keystore）加密存储，`Prefs` 增加 `access_token` 键与一次性迁移，内存缓存保证拦截器同步读取；④ `file_paths.xml` 收窄（删掉 `files-path "."` / `cache-path "."`），分享 / 另存 / 安装更新改落 `cache/share`、`cache/update`，`TransferTabController.fileProviderToFile` 同步映射；⑤ 新增 `SecurityRedact`，崩溃堆栈里的 `?token=` / `?vt=` / `X-Token:` / `Cookie:` 统一打码，`crash.txt` 从外部存储移到 `filesDir`；⑥ 下载与对话空间通知改 `VISIBILITY_SECRET`（播放通知维持有意的 `VISIBILITY_PUBLIC`）；⑦ 保险箱缩略图 `diskCachePolicy(DISABLED)`，不再进 64 MiB 图片缓存；⑧ 新增 `SecurityTest`（脱敏 + 清单 / FileProvider 护栏）。评审安全 #5（保险箱闲置超时）按用户决定不做。验证：`:app:testDebugUnitTest` 全绿、`:app:lintDebug` 通过、release 打包成功，产物 `release/linNasPro-1.9.92-release.apk`。

> **已完成（2026-12-06，Web 体验修复第六批：保险箱导入异步进度条 / 按类型过滤 / 视图切换 / 收藏夹样式 / 合集分区与目录展开）**：用户六项反馈落地——① Web「移入保险箱」改异步任务（`vaultImportAsync` body `async:true` + `startImportPoll` 轮询 `/api/vault/tasks`），保险箱解锁界面底部固定进度条（`.vault__importbar`：标签 + 轨道 + done/total，完成满格变绿，进行中实时更新）；② 保险箱侧边「按类型」：`displayEntries` 按 `fileKind` 过滤 flat 列表（目录 scope 不受影响）；③ 我的收藏 / 我的合集视图切换：收藏夹主页卡片网格 + 下钻层 + 合集卡片全部跟随 `store.mode`（此前收藏夹恒卡片、下钻恒行）；④ 收藏夹卡片样式统一（缩略图盒 + 名称 + 元信息左对齐 + hover 主色描边，与合集 / 文件卡片一致）；⑤ 合集下钻改「文件夹区在上 + 文件区在下」分区（`collDirEntries` / `collFileEntries` computed），点文件夹页内展开目录内容（修复「目录读取失败」——旧实现聚合时把目录条目丢了，只剩文件）；⑥ 修复 css-compat 单测两处 color-mix 缺静态回退。验证：Web Vitest 46 文件 332 例 + `vue-tsc` 全绿；服务端 1.18.26 exe 重建（含本批 UI）并重启，浏览器实测合集下钻分区（文件夹区 1 卡 + 文件区 1 卡）、点文件夹页内展开 500 项无「目录读取失败」、视图切换生效、收藏夹卡片样式统一。
> **已完成（2026-12-06，Web 体验修复第五批：播放查看界面与媒体库互斥 / 下钻文件浏览模式 / TDZ 修复）**：用户复测三项落地——① 「视频播放界面 / 图片显示界面点进去还有图片视频、和媒体库视图重合」：媒体库视图闸门 `!playInline` 改为 `!playingNow`，点开播放器 / 查看器后**替换**整个媒体库视图（互斥），参照音乐播放界面重做左右分栏（左观看卡：视频暗色影院底 / 图片棋盘底 + 曲目信息标签 + 进度 + 上一部 / 播放暂停 / 下一部 + x/N；右列表卡：全部 + 文件夹 chips + 新建播单 + 行点击跳转）；② 「我的收藏 / 我的合集要在当前页面的文件浏览模式」：收藏夹下钻与合集下钻（含目录展开层）由 aggcard 卡片网格改为文件浏览模式列表行（`.drill__list` / `.drill__row`：图标 + 名称 + 副标题 + 大小 + 时间，hover 高亮、当前项主色底），所有操作页内完成；③ 「我的收藏」页 TDZ 崩溃：收藏夹列表 `favFolders` 声明从 1351 行提前到 420 行（`loadAgg` → `reloadFavFolders` 在聚合视图 immediate watch 里于 setup 期触发），并删除组合弹窗遗留的 `comboOpen` 状态与 watch；空态 LnEmptyState 加 `v-else-if="!favDrill && !collDrill && !collDrillFolder && !(aggScope === 'favorites' && favFolders.length)"`，有收藏夹 / 合集时不再误显示「还没有收藏」。浏览器实测：收藏夹双击下钻（2 项列表行 + 返回栏）、合集双击下钻（2 项列表行 + 返回栏 + 详情面板合集管理）、无 console 错误。验证：Web Vitest 46 文件 332 例 + `vue-tsc` 全绿；服务端 1.18.25 exe 重建（含本批 UI）并重启。
> **已完成（2026-12-06，Web 体验修复第四批：媒体库工具栏精简 / 播放界面左右分栏化 / 收藏合集页内下钻）**：用户八项反馈落地——① 媒体库右上角「新建合集」按钮去除（合集入口保留在「我的合集」页）；② 进入播放 / 查看界面后「视图」分段与右侧「全部存储库 / 全部大小 / 最新」三个筛选下拉自动隐藏（`template v-if="!playingNow"` 包裹）；③ 播放按钮选中态时点「类型」即在三个播放界面切换（`pickType` 播放态切类型=切播放界面，播放器先关再切）；④ 视频 / 图片播放界面参考音乐播放界面改左右分栏（`.med__split` grid）：左观看（视频舞台 + 上一部 / 下一部；图片舞台 + 底部 `.med__thumbstrip` 小图条），右侧列表（「全部」+ 文件夹名 chips 切换列表、新建播单 `plNewOpen` 走 `collectionCreate` + `collectionAddEntries`、曲目行点击跳转高亮）；⑤ 图片查看界面下方加一行小图（点击跳 `imgIndex`）；⑥ 我的收藏进入后先展示收藏夹（文件夹样式卡片 `favfoldercard`，单击选中、双击 `openFavFolder` 下钻），散落收藏收在下方小节，空态文案分层；⑦ 我的合集双击在当前界面进入下一层（`collDrill` 页内下钻，不再弹窗），下一层按子目录 + 文件聚合；⑧ 「还没有收藏 / 还没有合集」文案随数据出现而消失。验证：Web Vitest 46 文件 332 例 + `vue-tsc` 全绿；服务端 1.18.25 exe 重建（含本批 UI）并重启，浏览器实测媒体库分栏播放器 / 查看器、类型切换、收藏夹主页 / 空态、合集空态均生效。
> **已完成（2026-12-06，Web 体验修复第三批：交互规则统一 / 页内播放选中态 / 播放查看界面影院化）**：用户复测四项落地——① 「我的收藏」「我的合集」统一单击=选中看详情、双击=进入（合集不再单击直接弹内容，删除 `openCollectionCombo` 单击路径）；② 合集弹窗内展开目录只填 `collFolder`（`filesApi.ls` 拉子项），不触发 `locateAggRow` 侧栏跳转，媒体原地打开、文档才跳目录；③ 媒体库点播放后「播放」按钮呈选中态（`playingNow` computed），切换类型 / 视图先关闭页内播放器 / 查看器再切（`pickType`/`pickView` 补 `vidOpen`/`imgOpen` 复位，深链 `watch` 同步）；④ 视频播放界面改暗色影院底 + 画面投影、图片查看界面改棋盘底衬 + 轻投影，顶栏统一「返回 + 文件名 + x/N 胶囊」，上一部 / 下一部分段胶囊导航。浏览器实测：视频页内 readyState 4 + 播放按钮选中态，切类型后播放器关闭且「图片」chip 选中；图片查看器加载 864x1900 + 计数 1/60 + 播放按钮选中态。验证：Web Vitest 46 文件 332 例 + `vue-tsc` 全绿；服务端 1.18.25 exe 重建（含本批 UI）并重启。

> **已完成（2026-12-06，Web 体验修复第二批：侧边栏整行 / 合集目录页内展开 / 页内播放查看 / 图片抖动真因 / 设备名与运行状态）**：用户复测五项反馈落地——① 设置侧边栏选中效果与侧栏宽度不一致：真因是导航项 `button` 在 flex 列里宽度塌成内容宽（实测 98px），补 `width: 100%` 后满行（浏览器实测 214px 与列表同宽）；② 「我的合集」点文件夹仍跳「我的文件」：合集条目改为 `collEntries`（含目录标记），点目录在弹窗内 `filesApi.ls` 拉子项页内展开（可逐级、返回合集），媒体原地打开、文档仍跳目录；③ 媒体库点播放 / 查看仍全屏：新增页内视频播放器（`vidOpen`，video controls + 上一部 / 下一部 + x/N）与页内图片查看器（`imgOpen`，上一张 / 下一张），浏览器实测两者均页内打开、视频 readyState 4；④ 图片尺寸抖动真因：虚拟网格 `content-visibility: auto` 用 260px 估算离屏卡高，滚入视口真实高度不同造成跳变，移除该规则（分帧渲染保留）；⑤ 首页照片备份「设备未运行」误报：判定此前只看 `lastTs`（旧值），改为 `max(ranAt, lastTs)`，设备名优先设备管理别名。验证：Web Vitest 46 文件 332 例 + `vue-tsc` 全绿；服务端 1.18.25 exe 重建（含本批 UI）并重启，浏览器实测侧边栏整行 / 页内视频 / 页内图片均生效。

> **已完成（2026-12-06，Web/服务端体验修复：照片备份设备合并 + 别名 / 合集原地播放 / 播放器与查看器增强）**：用户反馈四项——①「我的合集」点合集内文件仍跳「我的文件」目录（应原地播放）；②照片备份设备重复出现且显示机型名而非设置别名；③媒体库点图片尺寸抖动、下方图未加载；④需要专门的视频播放 / 图片查看界面。落地：服务端 `handleBackupDevices` 改输出合并视图（同机型多上报 ID 合并为一条、计数累加、别名按设备注册表换算带入，`deviceRegistryID` 与 `devices.go` 展示 ID 算法对齐）；Web 备份区块显示优先别名；BrowseView 合集弹窗点媒体走查看器 / 播放器原地打开（文档仍跳目录定位）；MediaView 删除重复 `aspect-ratio: 4/3` 规则统一 1/1 + 占位底色；ImageViewer 加相邻图预加载 / 加载 spinner / 淡入 / 底部计数；PlayerModal 标题栏加所在目录副标题、选集抽屉更名播放列表。设置侧边栏「选中只有文字」核实为旧 exe 误会（`SettingsNav.vue` 自 2026-12-04 起已是整行主色实心胶囊，UI 内嵌在 exe，重建即生效）。新增 `backup_devices_test.go` 合并 + 别名用例；验证：Go 全量 `go test ./...` + `go vet`、Web Vitest 46 文件 332 例 + `vue-tsc` 全绿；服务端 exe 已重建（含 Web 修复）。

> **已完成（2026-12-05，审查修复第一批：Android 错误分流 / ANR / 服务端 P2 / Web P2）**：按《项目审查 2026-12-05》（`docs/PROJECT_REVIEW_2026-12-05.md`）落地无争议项。Android：`del()` 与上传分片失败分支补齐 401/429 分流（此前静默失败 / 连打限流），收藏 / 最近 / 搜索历史 15+ 处主线程 `runBlocking` Room 访问全部改 `suspend`（文件页、保险箱、看图、详情、分享接收、首页），消除 ANR 风险；`ERR_SESSION_EXPIRED` 单一来源满足 i18n 守卫。服务端：共享收件箱每 IP 滑动窗口限流（60 次 / 10 分钟）；上传 complete 前重校验目标目录（并发删除返回 409）；自动整理目录名补 `TrimSpace`（纯空白此前绕过校验落到根）；SSE 任务帧在任务已终态清理后不再广播幽灵 `update`；保险箱会话续期落盘 30 秒节流（不再每请求重写 DPAPI 文件）。Web：分享码输入补 `maxlength="32"`；总览延迟刷新定时器卸载时取消；命令面板过滤 / 键盘循环位移与数字滚动缓动抽出纯函数并补单测。新增 `organize_rule_test.go`、`space_pure_test.go`、`commandPalette.test.ts`、`countUp.test.ts` 与收件箱限流 / 上传目录 / 任务广播 / 会话节流用例。验证：Android `testDebugUnitTest` 全绿（含 i18n 守卫）、Web Vitest 44 文件 317 例 + `vue-tsc` 全绿、Go `go vet` + 全量 `go test ./...` 全绿；Android 1.9.72（vc174）已出包。

> **已完成（2026-12-06，审查修复收尾：工程卫生）**：七处状态落盘静默吞错全部改为结构化日志（自动整理作业状态 / 巡检历史 / 回收站元数据 / 账户锁定状态 / 备份偏好 / 任务状态 / 保险箱任务——此前写盘或 rename 失败即无声丢弃，现在失败进 `linnas.log`）；`hidden.go` 包注释补收藏夹刻意不区分 MediaHide 的口径注记；CI 新增 `vuln-scan` job（`govulncheck` + `npm audit --omit=dev`）；`scripts/check-coexistence.ps1` 发布自检脚本落地（静态隔离核对 + Go 共存单测 + 可选 `-ProbePorts`），COEXISTENCE.md §9 相应项关闭。验证：Go 全量 `go test ./...` + `go vet` 全绿，自检脚本实跑通过。
> **已完成（2026-12-06，服务端性能优化第二批：分享计数合并落盘 / Zip 并行预读）**：分享 `RecordVisit` / `ConsumeDownload` 此前每次调用都整份重写 `shares.json`，分享页每进一个目录、每个 Range 续传请求都会触发，全局锁被磁盘 IO 拖住；改按 `shareSaveInterval`（2s）窗口合并落盘，内存配额判定仍即时生效，管理员增删改与退出仍立即写，**链接失效（单次用尽 / 次数用尽 → `Disabled`）强制立即持久化**（安全状态跃迁不能等窗口），`main.go` 退出补 `shares.Close()` 兜底。Zip 打包拆成「先收集条目（只取元数据）→ 再写入」，写入阶段用窗口令牌限流的 worker 池并行预读正文，让磁盘读与 Deflate / 网络发送重叠；令牌在**消费方写完后**归还（worker 写完就还会让内存无界），已派发未写出条目恒 ≤ 窗口（4）、内存上限 ≈ 4×8MiB，超 8MiB 仍流式读，流式拷贝缓冲改 `sync.Pool` 复用 256KiB。新增 `share_flush_test.go`（4 例：flush 三分支 + 访问统计窗口合并 + 单次链接立即落盘 + 普通计数被窗口挡掉）与 `zip_prefetch_test.go`（3 例：40 条目内容/顺序、超上限大文件流式、Store/Deflate 策略保持）。验证：`go vet` + 全量 `go test ./...` 全绿，zip/share 用例 `-count=5` 重复通过（`-race` 需 cgo，本项目纯 Go 构建不适用）。审计日志异步批刷已由 `1cc54b7` 完成，本批不再重复。

> **已完成（2026-12-06，审查修复第三批：退出写库异步化 / BrowseView 拆分第一步 / release.ps1 -Overwrite 修复）**：`PlayerController` 的 `onStop` / `onDestroy` / 播放失败 / 切视频四处主线程 `runBlocking` Room 写库全部改 `PlaybackStore.saveAsync` / `clearAsync`（既有串行 FIFO 队列，落库顺序不乱、退出页不再卡主线程）；`BrowseView.vue`（3760 行）的虚拟滚动窗口与键盘导航光标数学抽到 `browseMath.ts` 并补 12 例单测（`virtualWindow` / `nextCursorIndex` / `cursorRange`），视图侧只喂响应式状态、行为不变；`release.ps1` 的 `Move-Item -Force`（PS 5.1 目标已存在即报错）改 `Copy-Item -Force` + 删源，`-Overwrite` 重出同版本包不再失败，顺带恢复 write 工具丢掉的 UTF-8 BOM。Android 1.9.76（vc178）已出包并验证脚本可用。验证：Android 单测全绿、Web Vitest 46 文件 332 例 + `vue-tsc` 全绿。


> **已完成（2026-12-05，全站高级感改造 A→B→C，Web 2.3.7 / 服务端 1.18.25）**：按《Web 高级感美化方案》（`docs/WEB_PREMIUM_PLAN.md`）分五层落地。L0 设计系统——新增 34px 展示字号与 24px 页面标题、四级字重、三级纵深（`--sh-1/2/3`：深色内高光 / 浅色外阴影）、28/40px 间距，硬编码紫蓝（侧栏 logo、存储条、头像焦点环、太空头像渐变）改为主题派生，10 套主题不再串色；补齐缺失的 `--page-max-fluid` 使宽屏按视口放宽（此前一直回落 1280）。L1 全局壳——新增完整版命令面板 `CommandPalette.vue`，Ctrl+K / 顶栏入口一次搜「文件 + 设置项 + 动作」（文件防抖搜索、设置直达分组、11 个常用动作，方向键 / Enter / Esc），顶栏假搜索框改为真触发，路由切换加淡入上移。L2 组件——按钮 hover 抬升 + 阴影 + primary 内高光、按压回落，卡片 hover 可抬升，空态插画主题化，toast 进度条，骨架屏微光，均尊重减少动效。L3 页面——总览 hero 改纯 CSS 细网格纹理 + 34px 大标题 + 二级纵深，存储深色驾驶舱加网格并跟随主题主色，媒体库/文件库缩略图统一 4:3、间距加大、hover 抬升。L4 动效——KPI 数字滚动 `LnCountUp`、星标弹跳、页面入场。验证：`vue-tsc`/ESLint 干净，Vitest 42 文件 300 例、Playwright 115 例全绿；浅色/墨蓝/移动端/命令面板/存储驾驶舱截图核对；`gen-tokens.mjs` 改动后 Android 产物无漂移。Android 端本分支未动。

> **已完成（2026-12-04，流式内容宽度 / 媒体库播放语义 / 合集与收藏夹 / 三态收口，Web 2.3.5 / 服务端 1.18.21）**：主内容宽度改为 `clamp(1120px, 84vw, 2160px)`（large 档 `clamp(1280px, 88vw, 2280px)`），窄屏仍 1280、2K/4K 按视口放宽——上一轮把上限钉成 1280 后，宽屏两侧反而空出一大条；媒体库「播放」改为**按当前类型进入对应界面**（视频→播放器、图片→图片查看器、音乐→页内音乐播放界面）且**不再与类型互斥**（左侧「视频/图片/音乐」保持选中，播放按钮仅在音乐页内展开时高亮），深链切类型时自动退出播放界面；「我的合集」内嵌页去掉第二套列表/网格切换、「新建合集」改用主色按钮，新增「添加内容」弹窗（左侧存储库、右侧目录浏览、勾选文件/文件夹加入，已在合集的置灰）；「我的收藏」顶部收藏夹改为**文件夹式方块卡**（图标 + 名称 + 项数），收藏卡可直接**拖到文件夹上归档**（`text/linnas-vpaths` 拖拽协议，悬停高亮）；系统设置左栏选中态改为主色实心胶囊 + 白字 + 轻投影；保险箱解锁卡真正垂直居中；三态收口第二批——存储库空列表、设备上报、保险箱系列、任务中心、音乐歌单、隐藏规则、对话搜索无结果全部改用 `LnEmptyState`；`BrowseView` 再拆出 `aggRows.ts`（聚合排序/空态文案，含 6 例单测）与 `useRecentDirs.ts`（最近访问状态机）。验证：新增 `combo.spec.ts` 3 例（按类型播放、合集内添加内容、收藏夹拖拽）与 `layout.spec.ts` 宽度断言改写；Vitest 42 文件 300 例、Playwright 115 例、`vue-tsc`/ESLint 干净、Go 全绿；真机探针 1920 内容 1613px 左右留白 36/36、视频开播放器 / 图片开查看器 / 音乐页内展开、设置导航实心选中、保险箱居中、合集添加 0→2 项、收藏拖拽 toast 与项数更新。

> **已完成（2026-12-04，按《Web 设计评估》修复尺度 / 三态 / 移动端，Web 2.3.4 / 服务端 1.18.20）**：`AppLayout` 的 `.shell__main` 首次真正使用 `--page-max`（内容最大 1280px 居中，1920 下不再拉到 1620px）；页头主标题统一 24px/700/-0.01em 并给 10 个页面补 ≤720 降级（此前五种字号、部分 760 字重）；「我的文件」删除与页头重复的存储库容量条并修掉右栏 0 值统计（同一容量出现三次且数字矛盾）、内头 85→76px、右栏未选中改为「未选择文件」；聚合范围空态/加载态改用新组件 `LnSkeleton` + `LnEmptyState`（按范围文案），概览三处裸文字空态、存储概览/整理、上传收集箱一并统一，活动标题过滤 `/api/...`；媒体库类型/视图两组加轴标签与窄屏横向滚动；移动端——对话空间隐藏任务悬浮球（不再压发送按钮）、设置分节只折叠首张之后、我的文件窄屏加「详情」抽屉入口；登录按钮文案「登 录」→「登录」+ 字距样式；抽屉/侧栏补可访问名称、输入框焦点光环、全站焦点环去重。验证：新增 `web/e2e/layout.spec.ts` 5 例与设置页移动端 1 例，Vitest 41 文件 294 例、Playwright 111 例、`vue-tsc`/ESLint 干净、Go 全绿；探针实测 1920 内容宽 1280、标题 24px、1100 下有详情入口、430 下设置首节展开、`/space` 无 `.tcfab`。

> **已完成（2026-12-04，媒体库隐藏参与查重 / 收藏与合集就地观看 / 媒体库「播放」互斥 + Web 设计评估，Web 2.3.3 / 服务端 1.18.19）**：重复文件扫描不再把「仅媒体库隐藏」的路径排除在外（`server/analysis.go` 去掉 `req.Exclude` 合并与 `hiddenFilesClause`，新增 `dup_media_hide_test.go` 断言隐藏目录 3 份同内容文件被扫成 1 组），「完全隐藏」仍完全不参与；收藏与合集里的视频/音乐/图片改为**当前页就地播放/查看**（`BrowseView.openAggMedia`、`ComboView.open` 走播放器 store，不再跳 `/music` 或回所在库），文件夹仍定位、其它类型仍下载；媒体库的「播放」从视图段移到类型段末尾并成为**互斥选项**（选中后类型与视图都不再高亮、视图按钮禁用，点任一类型/视图即退出播放界面）；新增 `docs/WEB_DESIGN_EVALUATION.md`（20 页逐页评分 + 三档实测尺寸 + 三态分裂/移动端硬伤 + 30 条带行号改进清单 + 3 批落地顺序）。验证：`server/dup_media_hide_test.go`、`web/e2e/aggregate.spec.ts` 2 例、`web/e2e/combo.spec.ts` 媒体库互斥例；真机验证（替身实例）收藏双击就地播放 URL 不变、合集原地展开、媒体库播放互斥与退出、隔离实例上隐藏目录的查重命中；Vitest 41 文件 294 例、Playwright 105 例、`vue-tsc`/ESLint、Go `go vet` + 全量 `go test ./...` 全绿。

> **已完成（2026-12-04，设置页「存储库与隐藏规则」可视化编辑，Web 2.3.2 / 服务端 1.18.18）**：系统设置 →「存储库与索引」下沉一层，每个存储库一张规则卡，把「完全隐藏（既不显示也不索引）」与「仅媒体库隐藏（仍索引、仍可搜索，只是不进媒体库）」做成标签式编辑——输入相对路径回车/点「添加」、标签 × 移除、「从目录选择」在目录树里挑（自动换算相对库根），校验盘符 / UNC 绝对路径、`..` 越界、超长与重复并给中文提示；按库「保存规则 / 放弃修改」并显示未保存状态，保存时整体回传名称、路径、只读与启用状态（避免只读被重置），保存后索引随排除规则自动重建，非管理员只读。服务端 `POST /api/libs/update` 新增 `mediaHide` 字段并复用 `setMediaHide`（归一 / 去重 / 祖先覆盖后代），排除规则清洗同时收紧。验证：新增 `server/lib_rules_test.go` 3 例、`web/src/components/settings/libRules.test.ts` 12 例、`web/e2e/settings.spec.ts` 3 例；Vitest 41 文件 294 例、Playwright 102 例、`vue-tsc`/ESLint、Go 全绿。

> **已完成（2026-12-04，音乐页内播放 / 收藏夹与合集原地打开 / 顶栏与设置页重做 / 无黑窗启动 / 保险箱免重登，Web 2.3.1 / 服务端 1.18.17）**：①媒体库「播放」不再跳转，点开就在当前页文件区换成播放界面（左黑胶卡 + 右播放列表 + 返回媒体库），侧栏移除独立「音乐」入口；②「我的收藏」右上角新增「新建收藏夹」，收藏夹与合集都改为在当前页内联展开（`ComboView` 增加 `embedded` 模式），分享/回收站/收藏/合集的视图切换都在同一页完成；③文件分享列表模式修为单行紧凑排布；④顶栏右侧主题/帮助/通知/设置/头像分三组、18px 竖线分隔、图标统一 34×34 命中区，并补回此前缺失的浮层定位样式；⑤系统设置页视觉重做（分节卡、字段行三行节奏、自绘开关、分组导航、毛玻璃保存条、危险卡徽标、移动端让位任务球）；⑥服务端 release 版以 `-H windowsgui` 构建，双击/托盘启动不再弹 CMD 黑窗，日志统一落 `linnas.log`，调试用 `-console`/`LINNAS_CONSOLE=1` 回接终端；⑦保险箱解锁会话落盘（DPAPI 包裹文件密钥，24h 滑动续期，锁定/改密即失效），服务重启后无需重新解锁。验证：Vitest 40 文件 282 例、Playwright 全量、`vue-tsc`/ESLint、Go `go vet`+全量测试全绿；新增 `server/vault_session_persist_test.go` 9 例与 `web/e2e/combo.spec.ts` 页内用例。
> **已完成（2026-12-04，音乐独立播放页 / 合集与收藏夹打开页 / 分享与回收站视图切换，Web 2.3.0 / 服务端 1.18.16）**：①音乐从「媒体库底部浮条」升级为独立播放页 `/#/music`——媒体库类型段新增「播放」入口，进入后左黑胶卡（均衡器/进度/循环/上下曲/音量/睡眠定时）+ 右播放列表（筛选、存储库、全部/收藏/歌单、加入歌单与收藏），带 `?path=` 时自动定位播放；②文件分享与回收站支持列表/网格切换（分享不再被硬编码排除、回收站表格只在列表模式渲染）；③合集卡片单击进入独立合集页 `/#/combo?kind=collection&id=…`：计数与失效标记、筛选、列表/网格、重命名、删除、全选与移出，条目单击按类型分流；④新增「收藏夹」：多选栏「加入收藏夹」可新建分组并加入，「我的收藏」顶部出现分组条，打开后与合集页同一套交互；服务端新增 `GET/POST /api/favfolders*` 六个接口与 `pathEntryMeta` 条目契约（`server/favfolders.go`、`server/entrymeta.go`）。验证：Playwright 全量 92+4 例、Web Vitest 40 文件 282 例、`vue-tsc`/ESLint/Go 全绿；发布 `release/linNasPro-server-1.18.16-windows-amd64.exe` 并重启实例。

> **已完成（2026-12-04，侧边栏联动 / 分享卡片 / 回收站表格 / 按类型网格 / 音乐内嵌播放器，Web 2.2.3 / 服务端 1.18.15）**：①「我的文件」左栏在收藏 / 合集 / 分享 / 回收站范围正确点亮（此前恒高亮「全部文件」）；②合集卡片单击即打开内容（此前要双击，且首击会挤动卡片导致双击失效），空合集有提示；③文件分享按设计稿改为卡片——标题带图标、状态徽标（公开/口令/一次性/已失效）、路径行、内联「链接 / 有效期 / 下载 / 访问」键值行与底部「复制 / 改码 / 统计 / 撤销」，分享与回收站不再受列表/网格切换影响；④回收站改为表格（名称·大小·原位置·删除时间·剩余保留天数）+ 逐条/全选与「恢复选中项」，与「清空回收站」并列；⑤按类型（视频/图片/音乐）列表与网格重做：非目录条目带真实缩略图（视频抽帧 + 播放蒙层 + 类型角标），网格 16:10 封面卡、列表紧凑行；⑥媒体库「音乐」新增「播放全部 · N 首」与分组播放，底部内嵌播放条（封面/曲名/可拖进度/循环/上一首·播放暂停·下一首/关闭），原独立音乐页播放界面并入媒体库；⑦图片加载优化：首批 100→60 张、网格缩略图宽 320→240、非首屏懒加载与低优先级，服务端缩略图并发上限 2→4；⑧核对操作日志「目标」链路（服务端 `X-Audit-Target` 回填 + 前端 body 推导）无误，空行均为旧版本历史记录。验证：Playwright 全量 92 例、Web Vitest 40 文件 282 例、`vue-tsc`/ESLint 干净、Go `vet` 与相关测试通过；发布 `release/linNasPro-server-1.18.15-windows-amd64.exe` 并重启实例。

> **已完成（2026-12-04，界面细节与交互打磨 / Web 2.2.2 / 服务端 1.18.14）**：顶栏主题下拉由原生控件改为两列网格预览面板（选中打勾 + 跟随系统，Esc / 外点关闭）；总览「快捷入口」与「最近活动」换位，活动行改为图标底板 + 等宽目标胶囊 + 相对时间；文件分享范围标题与「新建分享」按钮补齐，分享码可编辑（服务端 `Share.Code` + `POST /api/shares/update`，`/s/<码>` 与老 `/s/<id>` 同时有效）；修掉聚合视图与按类型视图误显示「继续加载」；收藏增删后左栏计数即时刷新；按清单完成 8 项交互打磨（勾选框延迟浮现、卡片 hover 只变描边阴影、统一主色焦点环、存储页小标题层级、宽表格行主色条、网格非目录卡光晕、保险箱点阵底、transition 只走颜色/边框/阴影）。验证：Web Vitest 39 文件 269 例、Playwright 全量通过，`vue-tsc` / ESLint 干净，Go 全量测试通过；发布 `release/linNasPro-server-1.18.14-windows-amd64.exe` 并重启实例。

> **已完成（2026-12-03，第九轮反馈收尾 / Web 2.2.1 / 服务端 1.18.13）**：上一轮交付时 52780 实例仍在运行旧内嵌产物（`index-BFBih80W.js`，早于全局搜索改版、任务中心速度、审计目标列与设置页重做），本轮先换新构建，再补两处真实缺口——总览「继续观看」不再误用并不存在的 `found` 字段（改「已播进度 > 0」并按最近播放倒序取 3 条，行内显示剩余时间与已看百分比，点击跳目录续播），总览第二屏左右换位（左「存储摘要 → 快捷入口」，右「继续观看 → 媒体统计 → 最近活动」）；任务中心按参考图重排为「名称行 → 通栏进度条 → 信息行（进度·大小·速度·剩余）+ 常显文字按钮」三段式，完成绿条、失败红条；版本升到 Web 2.2.1 / 服务端 1.18.13 并重新 `build:embed` → `go build` → `release.ps1 -ServerOnly` 出包重启。验证：Web vitest 269 例、Playwright 全量通过，`/api/health` 报 1.18.13、`/ui/` 引新哈希。

> **已完成（2026-12-04，服务端性能优化：仪表盘 / 备份去重 / 空间分析）**：只读性能审查后落地三处热路径优化，行为口径不变、仅降无效 I/O 与 CPU——回收站计数改用 `trashUsage()`（只读目录项，不再每条目读 `.meta`，`server/counts.go`）；相册备份去重 `FindBackupMatches` 由逐项 DB 往返改 `VALUES` 批量判存（N 次→1 次，`server/index.go`）；空间分析 `breakdownByDir` 聚合下推 SQL `GROUP BY (lib_id, 顶层目录)`，不再整表拉到 Go 逐行前缀解析（`server/breakdown.go`）。踩坑记录：modernc SQLite 不支持 `(VALUES …) AS v(a,b)` 子查询列别名（改用默认列名 `column1/column2`）；SQLite `substr` 按**字符**计数而 Go `len` 是**字节**，中文下钻层级必须用 `utf8.RuneCountInString` 算偏移。验证：Go `go vet` + 全量 `go test ./...` 通过，新增 2 例单测（批量判存重复项、中文下钻分组）。

> **已完成（2026-12-03，**我的文件参考图视觉还原** / Web 2.0.0 / 服务端 1.18.8）**：`BrowseView` 对齐页头、真实容量摘要、三栏布局与底部统计；`LibraryGrid` / `ScopeRail` / `FileEntry` 统一卡片、导航和详情选中态，完成 1180 / 900 px 响应式与深色适配。新建/上传复用目录选择器并支持全部文件与类型视图指定目标；修复聚合/类型视图残留多选和旧 `scope`。52802 独立实例完成桌面、窄屏、深浅主题、读写与只读验收；Web 28 个测试文件 200 项全绿，类型检查与构建通过。

> **已完成（2026-12-03，**IA v2 收尾：#4 组件拆分 / #5 聚合闭环 / #10 效率增强 / #9 大目录性能** / Web 2.0.0 / 服务端 1.18.8）**：`BrowseView.vue` 拆出 `FileToolbar` / `FileList` / `FileGrid` / `DetailPanel` 四个组件与 `useBrowseSelection`，详情四态收敛为单一状态源（74c03c3 / 7f0b3fd）；收藏与回收站「定位到所在库」（切库+选中+高亮，跨库同步路由与面包屑），合集 / 分享 / 回收站补复制链接·访问统计·撤销·恢复·彻底删除·清空（98fa803）；删除撤销（5 秒）、批量进度（436e9df）、列表列头排序与 `Ctrl+L` 路径跳转（b6fccb9）、上传同名冲突三选一（590cc43）、最近访问下拉（d62b9c0）、文件拖到左栏库 / 收藏 / 回收站（3bbc169）；`/api/ls` 全量返回前提下改为虚拟滚动（>120 项窗口化、网格按列对齐、≤120 全量），并移除挂在 window 滚动上因而永不触发的「加载更多」（c91b502）；服务端缩略图改 `private, max-age=604800` + 强 `ETag`/`Last-Modified` 条件请求（304 零字节），顺带修掉 ffmpeg 缺失时已生成缩略图仍 503（2608d49，Go 单测 5 例）。验证：Web Vitest **248 例 / 36 文件**、Playwright E2E **51 例**、Go `vet` + 全量测试通过。

> **已完成（2026-12-03，全站审查 A / B / C 三批 / Web 2.2.0 / 服务端 1.18.11）**：按 [docs/WEB_REVIEW_2026-12-03.md](docs/WEB_REVIEW_2026-12-03.md) 执行——**A 批（纯前端）**页头拆两行、窄屏类型筛选收进浮层、详情空态改范围摘要与统计口径（`文件夹 X · 文件 Y · 大小`）、多选栏按统计行高度动态上移、类型筛选空态、图片 `decoding="async"` / 缩略图懒加载 / 首屏主图优先、存储页进程指标与采样骨架（4a0cd97 之后的 9a3a236）；**B 批（前后端）**新增 `GET /api/counts` 一条聚合 SQL 取代 9 个计数请求（`server/counts.go`、`server/counts_test.go`）、写操作后 300ms 去抖 + 序号去重、SSE 在线时停用未读轮询、通知 30s→60s、页面隐藏暂停健康检查、总览 hero 读实例名与 Android 版本来源标注（6ef0741）；**C 批（结构性）**面包屑同级下拉（`Breadcrumb.vue` 的 `listDirs` + `crumb-menu`）、移动/复制前只读拦截与剩余空间预判、`/api/ls` 服务端分页（`total/offset/limit`，>2000 项按页加载 + 「已加载 X / Y 项」提示，`server/ls_paging_test.go`）、保险箱「我的系列」服务端化（`server/vault_series.go` 按账号落盘 `vault_series.json` + 6 个接口 + 本机 localStorage 自动迁移 + 5 例 Go 单测）、`StorageView` 拆成 7 个页签组件（3107 → 442 行，样式按 class 机械分发、计算样式指纹零差异）、删除收藏/合集/分享/回收站 4 个旧独立页面与路由。验证：Web Vitest **259 例 / 37 文件**、Playwright E2E **70 例**、Go 全量 + `vue-tsc` + ESLint 通过。

> **已完成（2026-12-03，**实机反馈修复：我的文件布局 / 窄屏详情抽屉 / 隐私保险箱** / Web 2.1.1 / 服务端 1.18.10）**：用户实机反馈 9 条逐条处理——主区撑满可用高度（`AppLayout` 的 `.shell__main` 改 flex 列 + `.browse__wrap` 去固定高度），窄屏 ≤1180px 的详情面板从「无条件底部固定块」改为按需抽屉（遮罩 + 避开左栏 + 收窄预览框），修掉「左栏点不动 / 双击进目录没内容」的真实成因（de5582f）；隐私保险箱默认目录浏览、左栏重排并加 `vault-scope-*` 测试锚点、网格对齐我的文件（160px 列 / 16:10 / 卡片按钮规格）、面板撑满高度（dded8d4）；新增 `VaultDetail.vue` 右侧详情面板（打开 / 下载 / 压缩 / 重命名 / 移动 / 复制 / 导出 / 删除，窄屏抽屉，复用行菜单逻辑，f2b81d2）；「我的系列」从「全部文件平铺」改为用户自建合集（新建 / 重命名 / 删除 / 加入 / 移出、`localStorage` 存储、行菜单与详情面板双入口，1491dde）。验证：Web Vitest **257 例 / 37 文件**、Playwright E2E **57 例**、`vue-tsc` 与 ESLint 通过；窄屏 1161×641 实测双击进目录、视图切换、左栏快捷均正常。

> **已完成（2026-12-03，**i18n 第四期 c-3/c-4:Activity 与控制器文案资源化** / 1.8.92）**：24 个文件 269 处文案迁移，词条 1059 条，基线 625 处 / 48 文件。

> **已完成（2026-12-03，**i18n 第四期 c-2:文件 Tab 文案资源化** / 1.8.91）**：`FileTabController` 197 处文案资源化，页面提示、批量与保险箱流程全部可翻译。

> **已完成（2026-12-03，**i18n 第四期 c-1** / 1.8.90）**：10 个布局文件 67 处文案资源化(登录/主壳/崩溃/图片/分享/密码框/媒体卡/服务器/传输项),新增中英词条各 48 条(总计 668),`res/layout/` 下中文字面量清零;下一步 i18n-4c-2(文件 Tab 控制器 197 处)。

> **已完成（2026-12-03，**i18n 第四期 b-3** / 1.8.89）**：存储分析与版本检查两页词条化(145 处),新增中英词条各 127 条(总计 620),硬编码基线 1176 → **1031 处 / 52 文件**;i18n 第四期 b(8 个管理页)收口,下一步 i18n-4c(各 Tab 页 + XML 布局)。

> **已完成（2026-12-03，**i18n 第四期 b-2** / 1.8.88）**：设备管理与维护与索引两页词条化(共 114 处),新增中英词条各 85 条(总计 493),硬编码基线 1290 → **1176 处 / 54 文件**;剩存储分析(81)与版本检查(64)两页留作 b-3。

> **已完成（2026-12-03，**i18n 第四期 b-1** / 1.8.87）**：告警中心、操作日志、存储库管理、用户管理四个管理页中文字面量全部词条化(共 138 处),新增中英词条各 105 条(总计 408),硬编码基线 1427 → **1290 处 / 56 文件**;剩余 4 个管理页(设备/维护/存储分析/版本检查,约 259 处)留作 i18n-4b-2。

> **已完成（2026-12-03，**设置页语言切换** / 1.8.86）**：「设置 → 传输与外观」新增「语言」分区(跟随系统 / 简体中文 / English),基于 `AppCompatDelegate.setApplicationLocales` 与 `autoStoreLocales`,切换后全局立即重建生效并持久化;新增中英词条各 6 条(总计 303);单测 289 → 291。

> **已完成（2026-12-03，**i18n 第四期 a:保险箱与图片查看** / 1.8.85）**：保险箱(`VaultActivity` 162 处 + `VaultScreen` 18 处)与图片查看(`ImageActivity` 17 处)的中文字面量全部词条化,新增中英词条各 168 条(总计 297),`getString(..., args)` 承接带参文案(上传进度、批量删除确认、多处「已保存到「X」」);硬编码基线 1658 → **1427 处 / 59 文件**;新增 `VaultScreenUiTest` 2 例,单测 287 → 289。

> **已完成（2026-12-03，**i18n 第三期:文件页与纯函数文案** / 1.8.84）**：`sortLabel` / `crumbPairs` / `rowMeta` / `trashHint` / `detailToggleLabel` / `episodeHeaderText` 这批「函数产出文案」全部改成资源驱动(`@StringRes` 词条 + `Resources` 参数,或语义类型 `RowMeta` + Compose 侧拼装),文件页顶部区 12 处硬编码改 `stringResource`;词条 104 → 129,硬编码基线 1686 → **1658 处 / 61 文件**;单测 285 → 287。

> **已完成（2026-12-03，**选集正序/倒序 + i18n 第二期** / 1.8.83）**：三处选集列表(竖屏详情区、竖屏抽屉、横屏面板)的标题行新增「正序 / 倒序」切换(`EpisodeOrderChip`),顺序只影响展示、当前集自动定位,偏好键 `player_episode_order`;纯逻辑抽成 `orderedEpisodeIndexes` / `nextEpisodeOrder` 并补 6 例单测。i18n-2 把播放器弹层与设置五页共 114 处硬编码抽成词条(新增 83 条中英),列表型文案改为资源 ID、设置行清单改为 `List<Int>`,硬编码基线 1800 → **1686 处 / 65 文件**。单测 279 → 285。
>
> **已完成（2026-12-03，**i18n 专项启动 + 退出不再自动小窗 + 保险箱选集** / 1.8.82）**：新建 `values/` + `values-en/` 双语资源与 `xml/locales_config.xml`(Android 13+ 应用内语言入口),首批抽取播放器外壳/详情区/文件行/回收站 17 处文案;新增 `I18nGuardTest` 两道闸(硬编码中文不得超基线、词条必须有英文),硬编码基线 1800 处 / 70 文件落盘,后续每期只降不升(分期见 [docs/INTERNATIONALIZATION.md](docs/INTERNATIONALIZATION.md))。同时修掉两处体验问题:退出播放页不再自动进画中画(只由用户主动点开);保险箱视频按同目录组装选集,播放键改 `vault:相对路径` 伪键(不含会话串,可持久化续播)。单测 276 → 279。

> **已完成（2026-12-02，**修复空目录闪退** / 1.8.81）**：空状态插图 `bg_empty` 是 `layer-list`,Compose `painterResource` 不支持 → 进入空目录必崩;
改为 Compose 绘制同心圆,并补「空状态 UI 测试」+「painterResource 资源类型静态守卫」,单测 274 → 276。

> **已完成（2026-12-02，C⑥ Compose UI 测试基建 / 1.8.80）**：接入 Robolectric 4.14.1 + `compose-ui-test`,界面测试落在 JVM 上无需设备;首批 12 例(FilesUiTest 6 / PlayerSheetsUiTest 5 / 基础设施自检 1)覆盖文件列表与播放器弹层;**单测总数 262 → 274 全绿**;Robolectric 的 `android-all`(160 MB)默认走阿里云镜像下载(可用 `-ProbolectricRepo=` 覆盖)。

> **已完成（2026-12-02，C⑤ Android Lint 基线 / 1.8.79）**：`:app:lintDebug` 从「14 处 error 阻塞」修到 **0 error / 192 warning**(原 222),修掉的告警含 DefaultLocale / UseCompatLoadingForDrawables / ObsoleteSdkInt / ClickableViewAccessibility / ManifestOrder 等;剩余告警集中在 i18n(HardcodedText 73、SetTextI18n 28)与未用资源(70),作为后续专项基线;262 例单测全绿。

> **已完成（2026-12-02，C④ 页面数据访问收口 / 1.8.78）**：界面层 45 处 `client.*` 直调全部改走 `NasRepository`(文件/保险箱/账号/备份/概览/URL 拼装五组方法),页面里重复的 `withContext(Dispatchers.IO)` 一并下放到仓库;新增 `DataAccessGuardTest` 源码守卫,262 例单测全绿。

> **已完成（2026-12-02，C③ 播放器控制器拆分 / 1.8.77）**：`PlayerController.kt` 2075 → 1950 行,手势、手势换算、睡眠定时、播放设置分别落到 `PlayerGestureController` / `PlayerGestureMath` / `PlayerSleepTimer` / `PlayerSettingsStore`;行为 1:1,261 例单测全绿。
> **已完成（2026-12-02，C①/C② 工程化 / 1.8.76）**：`LinNasClient.kt` 从 2024 行拆成 10 个文件(`Prefs` / `ApiTypes` / `HttpCore` / `ClientFiles` / `ClientMedia` / `ClientAdmin` / `ClientVault` / `ClientSpace` / `ClientUpload`),主文件剩 265 行;按域以扩展函数实现,调用点只补 import,行为 1:1。247 例单测全绿。
> **已完成（2026-12-02，B③-6 收尾 / 1.8.75）**：新增 `FileRows.kt` 把文件行数据与展示工具(`FileKinds` / `FileFormat`) 从适配器里抽出，删除 `FileListAdapter` / `FileGridAdapter` 与 `item_file.xml`；回收站改为全 Compose(`ui/trash/TrashScreen.kt`)，删 `activity_trash.xml`；清理 11 个无引用 drawable。247 例单测全绿。
> **已完成（2026-12-02，B③-5b 文件列表 / 网格 Compose 化 / 1.8.74）**：新增 `ui/files/FilesList.kt`，`activity_main.xml` 的 `RecyclerView#fileList` / `#fileGrid` 换成单个 `ComposeView#files_list_compose`；`FileTabController` 删两套适配器与两个 RecyclerView 字段，改为 `FilesListState` 状态驱动；长按多选 / 续播标签 / 隐藏徽标 1:1，`FileGridAdapter.kt` 已删；243 例单测全绿。
> **已完成（2026-12-02，B③-5a 文件 Tab 顶部区 Compose 化 / 1.8.73）**：新增 `ui/files/FilesHeader.kt`,`activity_main.xml` 文件页的面包屑/工具行/搜索框/空状态/多选条(约 200 行)换成三个 ComposeView;列表与网格仍是 RecyclerView;`FileTabController` 去掉三个 View 字段与手搓 chip,改状态驱动 + 两个新动作方法;235 例单测全绿。
>
> **已完成（2026-12-02，B③-4「传输与外观」页 Compose 化 / 1.8.72）**：新增 `ui/settings/SettingsAppearanceScreen.kt`,`activity_main.xml` 的 `settingsPageAppearance`(约 170 行)换成 `ComposeView#settings_appearance_compose`;配色网格改 Compose 每行 5 格并自动滚到当前主题;`SettingsTabController` 删掉 `themeCell` 与 6 处限速绑定,改状态 + 4 个动作方法;230 例单测全绿。
>
> **已完成（2026-12-02，B③-3「内容与服务」「管理与维护」页 Compose 化 / 1.8.71）**：新增 `ui/settings/SettingsContentScreen.kt`,`activity_main.xml` 两页(约 340 行)换成 `ComposeView#settings_content_compose` / `#settings_admin_compose`;`SettingsTabController` 去掉 `spaceBadge` 与 13 处视图绑定,管理员行由 `SettingsAdminState.canAdmin` 驱动;225 例单测全绿。
>
> **已完成（2026-12-02，B③-2「连接与账号」页 Compose 化 / 1.8.70）**：新增 `ui/settings/SettingsConnectionScreen.kt`,`activity_main.xml` 的 `settingsPageConnection` 三张卡(约 290 行)换成 `ComposeView#settings_connection_compose`;`SettingsTabController` 去掉 `swBio` 与 12 处视图绑定,改状态 + Compose 回调;221 例单测全绿。
>
> **已完成（2026-12-02，B③-1 设置首页 Compose 化 / 1.8.69）**：新增 `ui/settings/SettingsHomeScreen.kt`,`activity_main.xml` 的 4 张分类卡 + 关于卡(约 250 行)换成 `ComposeView#settings_home_compose`;`SettingsTabController` 分类监听改 Compose 回调、版本文案改状态驱动;217 例单测全绿。

> **已完成（2026-12-02，画中画行为修复 / 1.8.68）**：关掉系统的 autoEnter(退出播放页不再凭空弹小窗),进小窗统一走 `onUserLeaveHint` 并加 `leavingPage` 守卫;`pipCloseCheck` 改用 `Lifecycle.State.RESUMED` 判断「是否回到前台」,小窗被关掉后未回前台立即停播,后台播放开着则转交 `DetachedPlayer`。212 例单测全绿。

> **已完成（2026-12-02，画中画小窗叠影修复 + 保险箱 Compose 化 / 1.8.67）**：播放页启动 Intent 补 `CLEAR_TOP|SINGLE_TOP`，`PlayerActivity` 加进程级实例表，新的播放页会把仍在 PiP 的旧实例收掉；新增 `ui/vault/VaultScreen.kt`，保险箱整页（顶栏/锁定态/列表/空态/进度/多选条/底部三键）改 Compose，`VaultActivity` 只保留业务逻辑，`activity_vault.xml` 已删除。208 例单测全绿，产出 1.8.67 APK。

> **已完成（2026-12-02，Android 播放页退出修复 + ScreenScaffold 收口 / 1.8.66）**：`launchMode` 由 `singleTask` 改 `singleTop`，播放页退出回到上一页；后台播放改为把 ExoPlayer 转交 `DetachedPlayer` + `PlaybackService`，退出页面不再整个 App 退到桌面；新增 `ScreenScaffoldHost`，8 个管理页外壳统一到 Compose，内容区 API 不变。204 例单测全绿，产出 1.8.66 APK。

> **已完成（2026-12-02，Android 播放器打磨：选集搜索 + 播放设置 / 1.8.65）**：选集抽屉与横屏面板加搜索框（`searchEpisodes` 纯函数返回原下标，8 例单测）；「更多」第 7 个入口「播放设置」提供快进步长 5/10/15/30 秒、手势灵敏度低/中/高、字幕字号小/中/大，三项持久化到 `uiPrefs`，横屏 −N/+N 按钮与手势系数随之变化；竖屏与横屏共用同一份设置内容。202 例单测全绿，产出 1.8.65 APK。

> **已完成（2026-12-02，Android C1b 阶段5b 真机修复：简介折叠 + 后台播放退出 / 1.8.64）**：`toggleExpanded` 参数传反（`applyDetailCollapsed(!detailState.expanded)` → 改成 `applyDetailCollapsed(detailState.expanded, true)`），简介点击恢复翻转；新增 `exitPlayerPage()`：开启后台播放且正在播时左上角退出改为 `moveTaskToBack(true)`（保活前台服务与通知，音频不断），否则照旧 `finish()`；竖屏返回键页面出口复用同一入口。194 例单测全绿，产出 1.8.64 APK。

> **已完成（2026-12-02，Android C1b 阶段5b：播放页整页 Compose，`activity_player.xml` 删除 / 1.8.63）**：视频层与横屏控制层外壳搬进 Compose —— 新建 `ui/player/PlayerRoot.kt`（`PlayerRoot` + `PlayerActions` + `PortraitRoot` / `LandscapeRoot` / `PortraitChrome` / `LandControls` / `LandPanel` / `VideoSurface` / `HintLayer`），竖屏视频区高度 `min(235dp, 屏宽×9/16)` 下限 160dp，横屏控制层 `AnimatedVisibility` 淡入淡出，两个右侧面板 `AnimatedVisibility` + `slideInHorizontally/slideOutHorizontally`（180/160ms）+ scrim，宽度 `min(340dp/300dp, 屏宽×0.44/0.42)`；手势经 `pointerInteropFilter` 回传 MotionEvent 给控制器的 `GestureDetector`（音量/亮度/进度拖动 1:1）；`PlayerUiState` 加 `playing` / `hint` / `showPrevNext` / `pip`，控制器删掉 13 个 View 字段与 `setupButtons()`，`bind(root, bundle)` → `bind(bundle)`，`PlayerActivity` 缩到 143 行。唯一保留的 XML 是最小 `view_player_surface.xml`（Media3 `PlayerView` 的 `surface_type=texture_view` 只有 XML 属性，1.4.1 无 `setSurfaceType` API）。单测 194 例全绿，产出 1.8.63 APK。**C1 PlayerActivity Compose 化 0–5b 全部收官。**

> **已完成（2026-12-02，Android C1b 阶段5a：竖屏详情区 + 选集整块 Compose 化 / 1.8.62）**：`activity_player.xml` 的 `contentScroll` 与 `episodeArea` 两段 XML 整块删除，换成一个 `ComposeView#player_detail_compose` + 新增 `ui/player/PlayerDetailPane.kt`（`PlayerDetailState` / `PlayerContentPane` / `DetailItems` / `ActionCell` / `EpisodeHeaderRow`）。详情区高度按「收起态」量一次冻结（150dp~62% 屏高），简介展开只在内部滚动、选集区不位移；进度条复用 `PlayerScrubber`（新增主题色参数与拖动中的内部比例）；控制器删掉 8 个 View 字段与 `fitContentHeight` / `applyEpisodeAreaVisibility` / `setupSeekBar` 三个方法。`PlayerDetailPaneTest` 3 例，单测 191 → 194 全绿，产出 1.8.62 APK。下一版删掉最后的视频层 XML。
> **已完成（2026-12-02，Android C1b 阶段3c + 阶段4：竖屏选集全 Compose 化与状态收拢 / 1.8.61）**：竖屏选集的两条路径都搬进 Compose——底部抽屉换 `PlayerEpisodesSheet`（去掉 `dialog_player_sheet.xml` + `EpisodeAdapter` + 手调 `peekHeight`，列表自滚动并按屏幕 56% 限高），详情页 `rv_episodes` 换 `ComposeView#episodes_compose` + `PlayerEpisodeList`；三处列表共用 `PlayerEpisodeRow`（`onDark` 参数切换固定白字 / 主题色）。删掉 `EpisodeAdapter`、四个播放器布局与 10 个失去引用的 drawable。阶段4 把 `landSheet` / `landEpisodes` / 两个面板开关 / `showControls` / 竖屏选集数据全部挂到 `PlayerUiState`，新增 `setControlsShown()` 作为控制层可见性唯一写入口（7 处直接赋值收敛为 1 处），为阶段5 删 XML 铺路。新增 `PlayerUiStateTest` 4 例，单测 187 → 191 全绿，产出 1.8.61 APK。
> **已完成（2026-12-02，Android C1b 阶段3b：横屏右侧面板与选集列表 Compose 化 / 1.8.60）**：横屏 `playerMorePanel` / `landEpisodePanel` 的外壳（玻璃底、宽度、滑入滑出、scrim、互斥）不动，只把内层换成 `ComposeView#player_more_compose` / `#land_episodes_compose`。`PlayerSheets.kt` 把「更多」内容抽成 `ColumnScope.PlayerMoreSections` 供竖屏卡片与横屏面板共用，新增 `LandSheetState`（`None/More/Options/Message` 状态机）与 `LandEpisodesState`、`PlayerLandSheet`、`PlayerLandEpisodes`（`LazyColumn` 自动定位当前集）、`PlayerMessageSheet`；横屏选集缩略图走 `AndroidView(ImageView)` + Coil，未新增依赖。控制器 `openLandSheet()` 去 builder，四个入口改为「先写状态再开面板」，新增 `onMoreAction` 统一分发六个入口并删掉竖屏/横屏两份重复 `when`；删除失去调用点的 XML 构建器（`PlayerController` 净减 144 行）。新增 `PlayerLandPanelTest` 5 例，单测 182 → 187 全绿，`release.ps1 -AndroidOnly` 产出 1.8.60 APK。
> **已完成（2026-12-02，Android 播放器后台播放 / 1.8.59）**：真机诉求「后台播放」——原来 `PlayerController.onStop()` 一律 `player?.pause()`，一旦按 Home / 锁屏就断声。① 开关：`player_bg_audio` 偏好 + `PlayerUiState.backgroundAudio`，竖屏「更多」Compose 面板在「自动连播」下方加 `SwitchRow`，横屏 XML 面板同步加 `more_row_bgaudio`（两者共用一个 `applyBackgroundAudio(on)`，避免双源漂移）。② 保活：新增 `player/PlaybackService`（前台 `mediaPlayback` 服务，`NotificationCompat` 常驻通知含「暂停/继续」「关闭」，contentIntent 回到任务栈顶即播放页；通知刷新由 ExoPlayer `onIsPlayingChanged` 驱动），`AndroidManifest` 补 `FOREGROUND_SERVICE_MEDIA_PLAYBACK` / `WAKE_LOCK` 与 service 声明，播放器补 `setWakeMode(C.WAKE_MODE_NETWORK)`。③ 生命周期：`onStop` 按纯函数 `bgShouldKeepPlaying(bgAudio, inPip, playWhenReady)` 决定「启服务继续」还是「照旧暂停」，`onStart` 停服务、`onDestroy` 兜底。**未把 ExoPlayer 搬进 Service**——音频继续只需进程存活 + 通知可交互，搬迁会推翻 C1a 的控制器架构，违反「行为 1:1、每小步可回退」。新增 `BackgroundPlaybackPolicyTest` 4 例；单测 178 → 182 例全绿，`release.ps1 -AndroidOnly` 产出 1.8.59 APK 与 `android-version.json`。

> **已完成（2026-12-02，第四轮收尾二：端到端 HTTP 基准 + 总览聚合覆盖索引）**：① 新增 `server/api_e2e_bench_test.go`——用真实存储库（每目录 200 个文件，混合 jpg/mp4/txt）+ 生产同款 `scanLib` 建索引 + `httptest.NewServer` 真实 HTTP 往返，基准 `/api/list`、`/api/media`（含深翻页）、`/api/search`（窄/宽两种选择度）、`/api/overview`，报 P50/P95 与响应体积（`-benchtime=50x`，直调函数的微基准无法回答「一次真实请求多快」）。实测：`/api/list` 200 条目 1.51→1.54 ms（2 千→2 万文件，与规模无关）、`/api/media` 首屏 3.52→3.60 ms（同上）、深翻页 offset 5000 → 5.57 ms、`/api/search` 窄查询 0.52→1.03 ms / 宽查询（`IMG_0`，命中上限 500 条、每条 `Lstat`）15.7→34.9 ms、`/api/overview` 1.04→9.05 ms。② 由该基准发现 GO-P-18：`overview.go` 的 `overviewLibCounts` / `overviewKindCounts` 两个 `GROUP BY` 都是全表扫描（`idx_files_lib_size` 不含 `is_dir`、`idx_files_kind` 最左列是 `lib_id` 用不上），而首页仪表盘会周期性轮询该接口。修法：`index.go` 新增迁移 V4 `indexSchemaV4`——`idx_files_lib_nodir(lib_id, size) WHERE is_dir = 0`（部分索引覆盖「各库文件数与字节」三列）+ `idx_files_kind_only(kind)`（覆盖「各类型条目数」，该查询含目录行故不加 `is_dir` 过滤），查询语句一行未改。实测 `/api/overview` 2 万文件 P50 **9.05 → 4.92 ms（1.84×）**、P95 11.96 → 5.71 ms。新增 `server/overview_index_test.go` 用 `EXPLAIN QUERY PLAN` 断言两条聚合都命中对应索引**且带 `COVERING`**（防止以后删索引/改 SQL 不自查）。**遗留**：修复后仍随文件数增长（1.02 → 4.92 ms），index-only scan 仍是 O(n)，要完全摊平需增量维护聚合计数（结构性改动，未做）；宽查询 34.9 ms 的根因是 500 条命中逐条 `Lstat` 校验（GO-P-06 已把单条从 ~222 µs 降到 ~60 µs），进一步优化需放宽校验策略，属正确性与性能的权衡，未做。报告新增 §17.1「本轮端到端 HTTP 基准」（含环境、方法、数据规模、采样口径与未覆盖项声明）与 GO-P-17 / GO-P-18 两个条目。

> **已完成（2026-12-02，第四轮收尾：任务进度推送节流 + 速率真实计算）**：实现第四轮的过程中自查发现的 GO-P-17——`server/tasks.go` 的 `updateProgress` 注释写着「节流广播」但实际每次调用都直接 `m.publish()`，而它的调用点是「上传每 16 MiB 一次」「多选打包下载**每个条目**一次」「照片备份每次进度一次」，大目录打包会刷出成千上万帧 SSE；同时 `Task.SpeedBps` 字段被 Web 任务中心展示（`TaskCenter.vue` 的 `fmtSpeed(t.speedBps || 0)`）但服务端唯一的写入函数 `updateSpeed` 全仓无调用点，界面速率恒为 0 B/s。① 新增 `taskProgressPublishInterval = 400ms` 与 `publishThrottled`：窗口内首次立即广播，被压下的那一次登记 `pending` 并用 `time.AfterFunc` 在窗口结束时**补发一次**，因此不会出现「进度停在旧值」；节流状态用独立的 `pubMu`/`lastPub`/`pending` 保护，避免广播时长时间持有任务锁。② 新增 `sampleSpeedLocked`：采样间隔 < 200 ms 直接跳过（防分块极小时的速率尖峰），间隔足够时按 `(done-prev)/elapsed` 估算并做 `0.6*旧 + 0.4*新` 平滑；`setState` 进入终态时把 `SpeedBps` 置 0 并回收采样，`remove` / `pruneLocked` 一并清理节流状态与采样，避免 map 随任务累积无限增长。③ 删除死代码 `updateSpeed`。**API 契约未变**（`speedBps` 本就在响应里，只是从恒 0 变为真实值）。新增 3 条单测：`TestTaskProgressPublishThrottled`（200 次连续回调 → 窗口内 ≤1 帧 + 尾补 1 帧，且内存进度为 200）、`TestTaskProgressReportsSpeed`（250 ms 两次采样后速率在合理量级）、`TestTaskTerminalResetsSpeed`（终态归零且采样/节流状态被回收）。实测：同一任务连续 200 次进度回调，SSE 帧数 **200 → 2**，稳态上限 2.5 帧/秒/任务。`go vet ./...` 与 `go test ./...` 全绿。

> **已完成（2026-12-02，第四轮优化阶段 D-2：统一任务中心展示层汇总）**：按审查报告 §7「只统一展示与入口、不动底层执行引擎」的原则，把原先只在各自页面里看进度的长任务汇总到任务中心。① 新增 `web/src/stores/localTasks.ts` 作为「本地长任务登记簿」：`LocalTaskKind = 'zip' | 'organize' | 'backup' | 'vault' | 'other'`，`LocalTask { id, kind, title, detail?, state: 'running' | 'done' | 'failed', percent?, startedAt }`；`upsert()` 同 id 就地更新并保留 `startedAt`，另有 `remove()` / `clearFinished()` / `ordered`（按 startedAt 倒序）/ `runningCount`。② `components/taskcenter/TaskCenter.vue` 标签页增加「其他」（`key: 'local'`），新增 `serverRows` / `localRows` / `visibleCount` / `activeAll`（悬浮球角标 = 服务端在跑 + 本地在跑）；本地任务行**只读**（不提供启停，控制仍留在原页面），无确定进度时用 `.tctask__fill--indet` 显示不确定态；「清除已完成」同时清两侧。③ `stores/tasks.ts` 的 `TaskFilter` 扩展为 `'all' | TaskKind | 'local'`，该标签下服务端列表返回空。④ 生产者接线全部复用它们**已有的**轮询回调，未新增任何定时器：`features/browse/ZipPreviewModal.vue`（`poll()` 里按 `bytesDone/bytesTotal` 或 `done/total` 登记「解压压缩包」，终态或弹窗卸载即撤销）、`features/storage/StorageView.vue`（`loadOrg()` 登记「自动整理」，`pollPatrol()` / `startPatrol()` / `cancelPatrol()` 按 `PatrolStatus` 登记「快速巡检 / 深度校验巡检」）、`components/settings/SettingsModal.vue`（`refreshBackupStatus()` 按 `BackupStatus.running` 登记「存储备份」，弹窗卸载即撤销）。⑤ 新增 `web/src/stores/localTasks.test.ts`（4 用例）。`npx vitest run` → 28 文件 / 200 测试全绿；`npm run build`（`vue-tsc -b && vite build`）通过。**未接入**保险箱导入/导出——`/api/vault/*` 无统一状态端点，进度是前端估算，需先由服务端暴露状态接口。Web 版本仍为未发布的 1.10.4，本次改动随该版本一起发。

> **已完成（2026-12-02，第四轮性能优化阶段 E：Android 次级性能）**：① AND-P-04（列表面板绑定期阻塞 Room 查询）：`data/PlaybackDao.kt` 新增 `getMany(vpaths: List<String>)` 批量查询；`PlaybackStore` 新增 `remainingMinutes(ctx, keys: List<String>)`（按 500 分块规避 SQLite 999 绑定变量上限，只保留 > 0 的条目），并把单条换算抽成 `internal fun remainingMinutesOf(e)` 纯函数；`FileTabController` 新增 `resumeLabels: Map<String, Int>` 与 `resumeGen` 序号，在 `applyAndSubmit` 后于 `host.launch` + `Dispatchers.IO` 一次性预取，回主线程后若序号未过期则替换 map 并 `refreshVisuals()`（走 `PAYLOAD_VISUALS` 局部绑定，只改 meta 文案、不重发缩略图）；目录快速切换时旧结果按序号丢弃。适配器 `resumeLabelFor` 改为纯内存读，**绑定期零 IO**，适配器签名未变。**踩坑记录**：本包内 `data class Collection`（`Models.kt:26`）会遮蔽 `kotlin.collections.Collection`，`Collection<String>` 会报 `No type arguments expected`，故签名用 `List<String>`。新增 `PlaybackStoreBatchTest`（2 用例 6 断言：向上取整与不可续播边界）。② AND-P-03（OkHttp 连接池碎片）：`LinNasClient.kt` 新增 `object SharedHttp`（`by lazy` 构建，Dispatcher 16/8、超时 8/60/60）作为全应用唯一连接池来源；`LinNasProClient.http`、`LinNasApp` 的 Coil `okHttpClient`、`ImageActivity.httpClient` 全部改为基于 `SharedHttp.client`（前两者用 `newBuilder()` 派生以保留各自拦截器，连接池与调度器共用），3 套连接池合并为 1 套。**未改** `transfer/TransferService`（自带 `ConnectionPool(8, 5min)` 与独立生命周期语义，改动属更大范围重构）。`gradlew :app:testDebugUnitTest`（160 个单测全绿）+ `:app:assembleDebug` 通过。**未做**实机帧率与握手复用测量（属需实机验证项）。Android 1.8.54（versionCode 63）。

> **已完成（2026-12-02，第四轮性能优化阶段 E：Go 次级性能）**：按审查报告路线图处理 Go 侧次级项。① GO-P-09（回收站单条定位）：新增 `Server.findTrashItem(lib, id)`，直接读该 id 的 `.meta`，失败才退化为一次 `ReadDir` 前缀匹配；`handleTrashThumb` / `handleTrashRestore` / `handleTrashDelete` 改用它，`handleTrashEmpty` 从「库循环里各自 `listTrash(lib.ID)`」改为一次 `listTrash("")` 后按 `it.LibID` 取库。实测回收站 500 项：`listTrash`+线性查找 28.26 ms → `findTrashItem` 93.8 µs（301×，meta 读 500→1）。**顺带修正既有缺陷**：`listTrash` 在 meta 缺失/损坏时的回退分支把 `it.Name` 设为目录项全名（含 `<id>__` 前缀），而清空与按龄清理都按 `id+"__"+Name` 拼路径，导致拼出 `<id>__<id>__<原名>` 而静默删不掉、文件永久残留；现改为去掉前缀的原始文件名。② GO-P-11（重复扫描限流）：`analysis.go` 的 `groupDuplicates` 把 `sampleHashOfFile` 包进 `withBGIO`，与 content/patrol 口径一致（调用方 `go s.runDupScan(...)` 不持槽位，无自锁）。③ GO-P-12（媒体名称排序）：迁移清单提为包级 `indexMigrations`，新增 V3 `indexSchemaV3` 建 `idx_files_kind_name_nocase ON files(kind, name COLLATE NOCASE)`——选 `(kind, name)` 而非 `(lib_id, kind, name)` 是为兼顾「不传 lib 的跨库浏览」（那时最左列无等值约束就无法供序）。10 万张图片实测：名称升序首屏 60.69 ms → 0.404 ms（150×），深分页 offset 50000 仍 331 ms（OFFSET 固有代价，需 keyset 分页，已单列建议）。新增 `media_sort_test.go` 用 `EXPLAIN QUERY PLAN` 断言 4 种组合都不出现 `TEMP B-TREE` 且确实命中新索引。④ GO-P-13（缩略图失败缓存）：新增 `thumbFailureMax = 4096` 与 `pruneThumbFailuresLocked`（先删过期项，仍超则按时间丢最早一半），在 `generateThumbOnce` 写失败缓存后调用。⑤ GO-P-16（大 JSON 响应压缩）：新增 `writeJSONGzip(w, r, status, v)`（阈值 `jsonGzipMinBytes = 2 KiB`，输出字节与 `writeJSON` 完全一致、同样带结尾换行，始终设 `Vary: Accept-Encoding`，压缩失败自动退回明文），只接在 `handleList` / `handleSearch` / `handleMedia` 三个「一次性返回大 JSON」的 handler 上——**刻意不用全局中间件**，因为 SSE 与长轮询需要逐条 flush，压缩会引入缓冲。gzip writer 与 buffer 走 `sync.Pool`（未池化时每次多分配约 1 MB）。实测 1000 条目录项：157,945 B → 8,869 B（17.8×），服务端耗时 0.41 ms → 0.93 ms。**评估后不改**：GO-P-10（`/api/size` 的两个客户端封装 `web/src/api/modules/files.ts dirSize()` 与 `android/.../LinNasClient.kt dirBytes()` 全仓无调用点，等真实入口出现再做）；GO-P-14（collections 写只由用户显式 CRUD 触发，节流会把「已保存」变成「稍后保存」，崩溃丢改动风险大于收益）；GO-P-15（cleanOrphanParts 整树遍历不能简单塞进 `withBGIO`——2 槽短操作闸门被数分钟遍历占用会饿死内容索引与巡检；白名单方案属跨模块改动，需大库实测后再定）。新增单测 `trash_find_test.go`（含走真实 handler 的多库清空）、`trash_usage_test.go` 既有、`thumbsched_test.go` 追加 2 例、`media_sort_test.go`、`media_query_bench_test.go`、`api_gzip_test.go`。`go vet ./...` 与 `go test ./...` 全绿；`schema_migrations_test.go` 改为按 `len(indexMigrations)` 断言，避免每次加迁移都要改测试。

> **已完成（2026-12-01，第四轮性能优化阶段 D：Android 交互反馈规范）**：按审查报告路线图完成交互无障碍两项——① AND-UX-01 触觉反馈：新增 `android/app/src/main/java/com/linnaspro/app/Haptics.kt`（`longPress` / `selection` / `tap` 三档，统一走 `View.performHapticFeedback`，天然遵循系统触觉总开关），接入 `FileListAdapter`（多选 + 拖拽两条长按分支）、`FileGridAdapter`（`onLongPress` 与 `onMore`）、`ScreenScaffold`（通用卡片长按，一处覆盖所有详情页卡片）、`CollectionsActivity`、`TransferTabController`（移除离线任务 / 删除下载）；多选态切换选中项用 `selection`，**普通浏览与普通点击不震**。② AND-UX-02 减少动效：同一文件新增 `object UiMotion { enabled(ctx) / enabledForScale(scale) / duration(ctx, ms) }`，以 `Settings.Global.ANIMATOR_DURATION_SCALE` 判定（取不到按 1f 兜底），接入 `MainActivity.animatePageIn`、`SettingsTabController` 分页入场、`LoginActivity.highlightSwitchServer`、`ImageActivity.animateBar`、`PlayerController`（横屏选集开/关、更多面板开/关、竖屏简介折叠连 chevron 旋转）共 6 文件 8 处，关闭动画时直接切终态。新增 `UiMotionTest`（3 用例，测纯函数 `enabledForScale`）。规范同步写入 [DESIGN.md](DESIGN.md) §1.6。**AND-UX-03（44dp 触控目标改 48dp）本轮不改**：`button_height`/`touch_target` 是全站密度基准，改动会整体改变视觉稿，需设计确认；且 44dp 高工具栏行内的次级按钮无法用 `TouchDelegate` 越过父容器边界补足，需逐页判断，已在 DESIGN.md §1.5 记为待定项。**WEB-UX-01（上传入口与任务中心割裂）复核确认已由统一任务中心改动解决**（`web/src/features/upload/` 已移除，悬浮球为唯一入口，上传任务真源在服务端 tasks store，`setLocalTaskDriver` 按 taskId 驱动本地协程），本轮仅回写报告。`gradlew :app:testDebugUnitTest` 与 `:app:assembleDebug` 通过。Android 1.8.53（versionCode 62）。

> **已完成（2026-12-01，第四轮性能优化阶段 C：Android 列表与备份约束）**：按审查报告路线图完成 Android 侧两项——① 四个列表适配器（`FileListAdapter` / `FileGridAdapter` / `MediaGridAdapter` / `MediaFolderAdapter`）与 `FileTabController.renderSelection()` 去掉裸 `notifyDataSetChanged`，改用 `DiffUtil.calculateDiff` + `dispatchUpdatesTo` 增量刷新（新增 `AdapterDiff.kt` 统一差分与行身份规则）；目录切换仍整表刷新（每行缩略图 URL 都变），行内容完全相同时走 `PAYLOAD_VISUALS` 局部绑定只刷新绑定期文案、**不重发 Coil 请求**；媒体库「已隐藏」状态折进 `ListRow.FileRow.hidden` 并参与内容比较（否则切换隐藏后徽标不刷新）、不参与身份比较（否则动画错位），状态未变时返回原列表实例避免多余分配。② 相册自动备份的 `Constraints` 抽出纯函数 `PhotoBackupScheduler.constraintsFor(wifiOnly)` 并追加 `setRequiresBatteryNotLow(true)`，不要求充电以免备份被无限推迟。新增 `AdapterDiffTest`（8 用例）与 `PhotoBackupConstraintsTest`（4 用例）；`gradlew :app:testDebugUnitTest` 与 `:app:assembleDebug` 通过。**未做**实机帧率对比（报告 §17 方法已给出，属需实机测试项）；另登记新遗留 AND-P-04（`FileListAdapter.metaTextFor` → `PlaybackStore.remainingMin` 每绑定一行一次阻塞式 Room 查询）。Android 1.8.52（versionCode 61）。
>
> **已完成（2026-12-01，第四轮性能优化阶段 B：Web 确定性问题）**：按 [docs/reviews/LinNasPro 第四轮性能与产品体验审查报告.md](docs/reviews/LinNasPro%20第四轮性能与产品体验审查报告.md) 路线图完成 Web 侧三项——① 任务中心 SSE 事件改为增量合并（`web/src/stores/tasks.ts`）：单条 `update` 走 `GET /api/tasks/{id}` 就地替换、250 ms 窗口（`SSE_COALESCE_MS`）内突发事件合并为一次全量快照、`remove` 零请求本地剔除、目标任务返回 404 时本地条目自动消失，`stopStream` 清理未结算事件；实测「250 ms 内 50 条事件」由 50 次全量列表请求降为 1 次；② 音乐页 1 秒定时器抽为可停的 `web/src/lib/ticker.ts` 并在 `onUnmounted` 停止，反复进出页面不再累积定时器（此前 20 次进出 = 20 个常驻定时器）；③ 文件列表 `v-for` 内 `indexOf` 改为序号比较（`web/src/features/browse/BrowseView.vue` 列表/网格两处），模板内 `reduce` 求和提为 `computed`，2000 行单次渲染 0.543 ms → 0.0008 ms（781×，绝对值虽小但消除随「加载更多」增长的 O(n²) 悬崖）。新增 `web/src/lib/ticker.test.ts`（4 用例）与 `tasks.test.ts` 的 SSE 增量合并 5 用例；回归 `npx vitest run` 27 文件 / 196 测试通过、`npm run build`（vue-tsc + vite）通过。服务端接口与 SSE 协议未改变。
>
> **已完成（2026-12-01，第四轮性能优化阶段 A）**：按 [docs/reviews/LinNasPro 第四轮性能与产品体验审查报告.md](docs/reviews/LinNasPro%20第四轮性能与产品体验审查报告.md) 路线图实施服务端请求热路径优化——① 文件名搜索新增 FTS5 `trigram` external-content 索引（`server/name_fts.go`），在 `files` 的 5 个写入点显式批量同步、启动期按版本标记 + 行数比对自愈重建、短词回退 LIKE，10 万行实测 17–24 ms → 60–63 µs（289–381×）；② `filterHits` 引入请求级路径校验器（`server/api_index.go`），库根真实路径与目录真实路径按请求缓存、符号链接回退完整 `Config.Resolve`，500 条命中 111 ms → 12 ms（9.2×，每条命中不同目录的最坏情况仍有 1.7–1.9×）；③ `/api/overview` 回收站统计改用轻量 `os.ReadDir` 计数（`server/trash.go` `trashUsage`），500 项 26 ms → 0.41 ms（63×）；④ 内嵌 Web UI 静态资源启动期一次性预计算 Content-Type / ETag / gzip 并缓存（`server/ui_handler.go`），单请求 694 µs → 2.4 µs（289×），`-ui-dir` / `LINNAS_UI_DIR` 开发模式仍实时读盘；⑤ 播放进度落盘改为 2 秒合并写入并在正常关闭路径 flush（`server/playback.go`、`server/main.go`）。API 契约、`Config.Resolve` 的安全语义与数据库结构均未改变；全部改动附带 Go 单测与优化前后基准。
> **已完成（2026-12-01，统一任务中心 M65）**：把上传 / 下载 / 照片备份三类任务收拢到服务端统一任务中心——单一真源、落盘持久化、SSE 实时推送，统一支持暂停 / 恢复 / 取消 / 移除。Web 右下角新增任务中心面板；上传跨端暂停（一个分块内优雅停止、保留进度）、下载改为服务端打包 + 断点续传、照片备份实时张数进度 + Web 远程暂停 / 重试（Android 15min 命令检查兜底）。服务端 1.18.4 / Web 1.10.4 / Android 1.8.52（versionCode 61）。

> **已完成（2026-12-01，媒体库文件夹收起覆盖视频 / 音频 M63）**：文件夹收起阈值由「超过两行」改为「超过一行」，视频 / 音频中正好两行的文件夹也能收起，只有一行及以内仍不显示按钮；图片、视频、音频共用按实际列数计算的同一套逻辑。服务端 1.18.2 / Web 1.10.2。

> **已完成（2026-12-01，清理反馈 / 备份回传 / 媒体体验修复 M62）**：重复文件「一键勾选 → 清理选中」现在在删除成功时同步从服务端重复扫描结果中剔除路径（含目录前缀），清理弹窗显示 `正在清理 X/Y`，完成后提示剩余组数，页面立即变化；相册备份的存在性判断把回收站纳入（同名同大小即视为已备份），被清理的重复照片不会被重新上传，备份指纹上限提升到 10 万；媒体库「文件夹」视图按实测列数判断行数，只有超过两行才显示收起按钮，收起预览保持一行，按钮名字改为「文件夹」；Android 媒体库切换类型改为首屏 300 条渐进渲染 + 60 秒类型缓存，切到图片不再长时间白屏。服务端 1.18.1 / Web 1.10.1 / Android 1.8.49（versionCode 58）。

> **已完成（2026-12-01，照片备份状态与多设备管理 M61）**：Android 相册备份每次运行（含「无新增」「失败重试」）把本设备状态上报服务端：备份开关、目标目录、仅 Wi-Fi、最近结果与上传 / 跳过 / 失败 / 已记录数量；服务端按账号 + `X-Device-Id` 归并保存（`backup_prefs.json` 的 `devices`，上限 32 台、最久未运行淘汰），新增 `POST /api/backup/report`、`GET /api/backup/devices`、`POST /api/backup/devices/delete`。Web 设备页新增「照片备份」面板：逐台显示健康度（正常 / 有失败 / 已停滞 / 已关闭 / 待运行）、最近运行时间、结果与数量，可移除失效设备记录（不影响已上传照片）。Android 设置页「已备份文件」详情同时列出此账号下各设备的最近状态。服务端 1.18.0 / Web 1.10.0 / Android 1.8.48（versionCode 57）。

> **已完成（2026-12-01，照片时间轴与相册分类 M60）**：Web 媒体库图片默认时间轴（EXIF 拍摄时间优先，缺失回退修改时间；按月 / 日分组、滚动自动加载），新增年份 / 月份 / 大小筛选；媒体库根目录一级文件夹自动成为「相册」卡片（封面 + 张数），点开按时间轴浏览；卡片新增媒体信息（分辨率 / 时长 / 编码 / 帧率 / EXIF 相机参数）；新增「重复照片」识别（大小 + 抽样哈希，仅提示不自动删除）。服务端索引新增 `taken_time` 并自动迁移、后台回填，`/api/media` 支持日期 / 相册前缀 / 大小筛选与 `takenTime`，新增 `/api/media/stats`，`/api/info` 返回 EXIF，重复扫描支持 `kind`。服务端 1.17.0 / Web 1.9.0，Android 不变（1.8.47 / 56）。

> **已完成（2026-12-01，传输速度常驻与文件列表自动同步 M59）**：Android 传输页的下载 / 离线任务在排队、暂停、进行中均持续显示速度，完成后显示平均速度；Web 文件浏览页在可见时每 4 秒静默同步当前目录，本页上传完成立即刷新，跨设备修改无需手动刷新。服务端 1.16.7 / Web 1.8.12 / Android 1.8.47（versionCode 56）。

> **已完成（2026-12-01，归档预览 / 解压支持 TAR / GZIP M58）**：ZIP 预览与安全解压扩展到 **TAR / TAR.GZ / TGZ / GZ**——服务端抽出统一 `archiveWalker`（`archive.go`），预览与解压共用路径穿越、符号链接 / 硬链接 / 设备文件、加密条目、条目数与总大小、压缩比等安全校验；`.gz` 按单文件解压并去掉扩展名。Web 文件菜单对全部支持的归档显示「预览 / 解压」，Android 文件菜单新增「解压到…」（选择目标目录 → 后台任务轮询进度）。服务端 1.16.6 / Web 1.8.11 / Android 1.8.46（versionCode 55）。

> **已完成（2026-12-01，存储空间长期未访问 + 目录两级下钻 M55）**：`GET /api/storage/large` 新增 `olderThanDays`（索引无访问时间，以修改时间近似），概览新增「长期未访问」卡片，带图片/视频缩略图，超过一年未修改的文件按时间倒序展示并可「查看全部」跳大文件；「建议操作」新增对应条目。`GET /api/storage/breakdown` 新增 `path` 参数，空间构成可在页面内展开顶层目录的子目录（第二级），子级按父目录体积计算占比，目录行仍可点击直达浏览页。服务端 1.16.2 / Web 1.8.7，Android 不变（1.8.45 / 54）。

> **已完成（2026-12-01，存储空间「空间构成」下钻 M54）**：新增 `GET /api/storage/breakdown?group=dir|kind&lib=&limit=`，按顶层目录或文件类型聚合索引体积（库根散文件归入「根目录文件」，多库时带库名前缀），返回体积降序 Top N 与分组总数；Web 存储空间概览的「空间构成」卡片支持「按目录 / 按类型」切换，显示体积与占比，点击目录直达文件浏览对应路径、点击类型沿用大文件筛选。服务端 1.16.1 / Web 1.8.6，Android 不变（1.8.45 / 54）。

> **已完成（2026-12-01，默认管理员强制改密 M53）**：服务端对 `MustChangePassword`（仅默认 admin/admin 会设置）在改密前只放行查询会话、退出登录、修改自己的密码，其余接口返回 `403 password_change_required`；改密成功即解除。Web 设置向导页也会先弹改密；Android 1.8.44 在登录 / 会话校验 / 收到该 403 时弹强制改密弹层，改密后自动继续。普通账号、已改密账号与全局口令模式不受影响，不修改任何账号密码或标记。服务端 1.15.7 / Android 1.8.44（versionCode 53）。

> **已完成（2026-12-01，部署安全边界 M52）**：README 与 `server/README.md` 增加「部署与安全边界」说明（服务仅提供 HTTP 明文，仅限可信局域网 / Tailscale，公网需 HTTPS 反向代理，不要关闭证书校验）；服务端启动日志增加明文 HTTP 安全提示；Android 手动输入服务器地址时，若主机为公网 IP / 公网域名，弹层以警示色提示 HTTP 明文风险（仅提示、不阻断连接，新增 `NetworkSafety` 纯逻辑与单测）。Android 1.8.43（versionCode 52），更新产物已生成。

> **已完成（2026-12-01，Android 配色横滑优化 M51）**：设置 → 外观 → 配色方案，深色 / 浅色各 5 套改为每一行内部可左右滑动（`HorizontalScrollView`），色块固定宽度不再被屏幕压缩，窄屏下滑动浏览避免挤在一起；当前选中主题进页自动滚到可见。Android 1.8.42（versionCode 51），更新产物已生成。

> **已完成（2026-12-01，权限收口与 Web 质量 M50）**：`POST /api/reindex`、`POST /api/index/refresh`、`POST /api/system/open` 收紧为仅管理员；`GET /api/settings` 对 user / viewer 把 `dataDir` / `vaultDir` / `backupTarget` 置空（字段保留，响应结构不变）；内嵌 Web UI 的 HTML 增加 CSP（`script-src 'self'` 等），降低 XSS 执行面；Web 轮询增加在途请求控制、页面隐藏中止、可见 / 网络恢复立即刷新与离开取消；新增长期契约测试扫描 Web / Android 的 `/api/...` 调用并核对服务端路由，修正 5 MiB / 16 MiB 分块常量的文档说明。服务端 1.15.6 / Web 1.8.5，Android 不变（1.8.41 / 50）。

> **已完成（2026-11-30，Android 传输可靠性 M49）**：普通 JSON API 不再把 Token 拼进 URL，只走 `X-Token`（媒体/直链/上传分块等由 ExoPlayer、Coil、DownloadManager 消费的地址仍保留 `?token=`）；上传任务改用 UUID 主键，同名文件不再互相覆盖，旧 `upload_tasks_v1` 数据自动补 ID 并回写；上传/下载队列的「入队启动」与「队列取空退出」改为同一把锁内判定，并用 `stopSelf(startId)` 安全停止，消除结束阶段新任务滞留竞态。Android 1.8.41（versionCode 50），更新产物已生成。

> **已完成（2026-11-30，服务端索引与数据库升级）**：全量索引扫描改为 staging 表承接（遍历期间每 2000 行一个短事务，结束后短事务切换正式索引），失败仍保留旧索引；`index.db` 与 `space.db` 新增 `schema_migrations` 版本化迁移，旧库首次启动自动登记基线 v1，真实升级前 `VACUUM INTO` 备份、升级后 `PRAGMA quick_check(1)` 检查。新增旧库升级、迁移失败回滚与 staging 清理测试。

> **已完成（2026-11-30，界面美化第三批 M48）**：按实机反馈修正——浅色配色「鼠尾草」替换为「桃粉」（6→10 套不变）；主题网格重建后恢复到原二级页、选中项对勾角标不再被裁剪；「关于」移回设置主界面、「传输」与「外观」合并回「传输与外观」一页；设置二级页系统返回手势先回设置首页；Web 媒体库小文件夹不再显示展开/收起。服务端 1.15.5 / Web 1.8.4 / Android 1.8.40（versionCode 49），exe 与 Android 更新产物已生成。

> **已完成（2026-11-30，界面美化第二批 M47）**：Android 页面切换动效（Tab 与设置二级页统一 200ms ease-out 淡入 + 上移）、设置页 IA 收敛（原「传输与外观」拆成「传输」+「外观与关于」两页，关于并入外观页）。服务端 1.15.4 / Web 1.8.3 / Android 1.8.39（versionCode 48），exe 与 Android 更新产物已生成。

> **已完成（2026-11-30，安全收紧）**：`GET /api/fs/dirs` 由「任意登录用户」收紧为「仅管理员」（路由声明与 `nonAdminReadPaths` 同步调整，`authorize_test.go` 增加 admin/user/viewer 三角色断言）。该接口仅供添加/编辑存储库的目录选择器使用，Web/Android 调用点均在管理员流程；普通用户文件浏览仍走 `/api/ls`。接口路径与响应结构不变。

> **已完成（2026-11-30，文件系统边界与复制可靠性）**：`Config.Resolve` 在词法边界后统一做真实路径复核（新增 `realpath_windows.go`，句柄级解析 symlink / junction），所有文件 API 共享同一套库内外判定；`fsops.go` 跨盘移动/复制改为隐藏临时目标 + 计数/字节校验 + 原子改名，失败清理，源删除失败单独报告；`copyTree` 与回收站跨盘路径拒绝链接。返回的虚拟路径与 API 结构不变。

> **已完成（2026-11-30，上传归属与空间推送）**：上传会话新增创建者归属键，`status/chunk/complete/abort` 仅创建者可操作，跨账号持有 `uploadId` 按 404 处理（对话空间附件同样适用）；对话空间 SSE 调整为「先订阅、后读最新序号」，消除消息丢失窗口并跳过重复事件。API 结构与调用方式不变。

> 下文保留早期技术决策与里程碑记录；历史版本号描述当时状态，不代表当前版本。

> **已完成（2026-11-29，Android 对齐服务端）**：上传分片 16 MiB（服务端 + 客户端）已部署；Android 完成 P0（独立设备管理页：改名 / 禁止 / 踢下线；告警中心：列表 / 单条 / 全部已读；存储分析只读页：概览 / 磁盘健康 / 大文件 / 重复扫描 / 巡检历史 / 自动整理规则与作业）与 P1（正文搜索、服务端「继续观看」、维护页正文索引统计）。性能清单剩余项已补齐：上传 `.part` 句柄常驻 + 文件间 3 路上传并行、多段下载分段重试与完成位图、转码 seek 落盘缓存、播放错误自动兜底、SQLite 存储分析索引、Web 长列表分批渲染、缩略图占位。已随服务端 1.12.2 / Android 1.8.24（versionCode 33）发布，后续修复见 M32–M37。

> **已完成（2026-11-29，ZIP 预览与安全解压）**：服务端新增 `GET /api/zip/list`（只读逐级预览归档目录 / 文件名 / 大小）与 `POST /api/zip/extract`（后台解压任务，`GET /api/zip/extract/status` 查进度、`POST /api/zip/extract/cancel` 取消）。安全边界：拒绝绝对路径 / 盘符 / `..` 穿越 / Windows 设备名，跳过符号链接、加密与非 Store/Deflate 条目；单次 ≤20000 项、≤20 GiB，超过 64 MiB 的条目压缩比 >200 跳过，写入时累计校验；文件先写 `.part` 再改名，失败 / 取消清理半成品。Web 文件浏览 `.zip` 行菜单新增「预览 / 解压」弹窗（目录浏览、条目勾选、目标目录选择、子文件夹与同名策略、进度 / 取消）。交付时补 `zip_extract_test.go` 与 `web/src/lib/zipPreview.test.ts`，未单独升版本号。

> **已完成（2026-11-29 首期，2026-11-30 迭代）**：同一账号的 Web 与 Android 共享一个私人收件箱（单会话），支持文字、图片与任意文件互发。服务端新增 `GET/POST /api/space/messages`、`POST /api/space/messages/delete`、`GET /api/space/attachment`、`POST /api/space/attachments/save`、`POST /api/space/upload/init`（分块仍走 `/api/upload/chunk|complete`）。消息与附件元数据存独立 `DataDir/space.db`，附件文件存 `DataDir/space/files`，不进入普通存储库与索引；按账号隔离（未登录开放模式归入 guest），按 `seq` 游标增量同步，未发送的孤立附件 24 小时后清理。Web 新增「对话空间」页（气泡列表、3 秒轮询补齐、分块上传进度、图片预览、下载 / 保存到存储库、删除消息）；Android 新增对话空间页与设置入口，前台 3 秒轮询、文件选择与分块上传、附件下载 / 保存到存储库。后续已补来源端设备标识、设备归并与按设备别名显示（M34/M35）。

> **进行中（2026-11-29）**：Web 管理端体验迭代——界面大小切换（紧凑 / 标准 / 大）、总览氛围区与容量环形仪表、缩略图统一方块、媒体库折叠单行预览、Web 播放器选集抽屉、音乐自定义歌单、迷你播放器右下拖动与上一首/下一首、隐私保险箱列表/网格与缩略图、手机连接 / 远程访问双栏布局、开机自启 / 托盘 / 端口可视化配置；Android 播放页修复选集上方空白与进度条裁切。存储空间页面重设计只记入 [docs/FEATURE_ROADMAP.md](docs/FEATURE_ROADMAP.md)，暂不实施。本轮不升版本号。

> **进行中（2026-11-28）**：按 [docs/REFACTOR_OPPORTUNITIES.md](docs/REFACTOR_OPPORTUNITIES.md) 执行「Wave 0 重构止血」——备份状态清单化、审计脱敏、XFF 信任收紧、权限默认拒绝、Web 下载鉴权修正、配置原子写与文档口径对齐均已完成；配置字段运行期锁顺延到 Wave 1/S2。本轮不升版本号。

> 决策已确认(2026-11-24):
> - PC 服务端:**Go**
> - Android:**Kotlin 原生**(Media3/ExoPlayer)
> - 相册自动备份:**二期**
> - 片源:**混合格式**(MP4/MKV 为主 + AVI/RMVB 等老格式)→ ffmpeg 按需转码为**必选组件**

- **2026-12-09 · Web 2.5.15 / 服务端 1.18.45**：保险箱「我的系列」修 7 条使用反馈——解锁后自动拉系列元数据（原来只在挂载时拉，解锁后恒为空）、系列内文件夹可移出（规范化路径四写法匹配）、删除后目录/扁平/系列三份数据一起刷新并从记录摘除、`.vault` 撑满超宽屏；折叠侧栏新增存储容量迷你环与 Teleport 悬浮提示（品牌/导航/添加目录/迷你环全部即时完整显示）。新增 `e2e/vault-series-layout.spec.ts` 4 例。

## 一、目标

- PC(Windows)插两块外置机械硬盘(H盘 / I盘),跑一个**服务端程序**
- Android 手机回家连同一 WiFi:**像本地云盘一样上传 / 浏览 / 下载**,并能**在线观看视频**
- PC 端有管理界面
- 全程局域网直连,不依赖公网、不依赖云服务

## 二、总体架构

```
[Android App]         [任意浏览器(PC/手机)]
      |  HTTP REST           |
      +----------+  +--------+
                 |  |
          [PC 服务端 linNasPro-server]
                 |
   [H盘]  [I盘]  [SQLite 索引]  [缩略图缓存]
```

- 一切通信走 HTTP(REST + 少量 WebSocket)
- 手机 App 与浏览器共用同一套服务端 API
- 数据不落第三方,盘上文件保持原样(不打包、不改名)

## 三、技术选型(推荐)

| 部分 | 选型 | 理由 |
|---|---|---|
| PC 服务端 | **Go** | 编译成单个 exe,双击即用,无运行时依赖;标准库 `net/http` 原生支持 Range 请求(视频拖动进度条的命脉);将来可原样搬到真 NAS / 树莓派 |
| Web UI(PC 管理端) | Vue 3 + Vite,构建产物嵌入 exe | 一套 UI,PC 浏览器和手机浏览器都能用;M1 阶段手机直接用浏览器就能体验全部功能 |
| Android 端 | **Kotlin + Media3/ExoPlayer + OkHttp/Retrofit** | 视频硬解最稳、格式支持最广;上传走 OkHttp 分块 |
| 数据 | SQLite | 零配置,单文件,够用 |
| 转码(可选) | ffmpeg | 仅对不兼容格式按需转码 |

备选:
- PC 端 Python(FastAPI):开发最快,但分发要装环境,不适合"家用双击即用"
- Android 用 Flutter:UI 一套代码,但播放器/后台上传要写平台通道,坑多;不推荐一期用

## 四、功能模块

### PC 服务端
1. **存储池管理**:把 `H:\`、`I:\` 注册为存储库(每个库可设 可读可写 / 只读),路径映射
2. **文件 API**:目录列表、上传(分块 + 断点续传)、下载、Range 流式播放
3. **媒体库**:后台扫描建 SQLite 索引;图片缩略图;视频用 ffmpeg 抽帧生成封面
4. **局域网发现**:mDNS 广播 + 首次配对二维码(扫码免输 IP)
5. **鉴权**:配对 token,防局域网蹭网
6. **Web 管理界面**:库管理、文件管理、上传、设置

### Android 端
1. **发现/连接**:mDNS 自动发现或扫码配对
2. **文件浏览**:目录树 + 缩略图网格
3. **上传**:系统文件选择 / 相册多选;后台上传队列、断点续传
4. **播放**:ExoPlayer 在线播放——拖进度、倍速、外挂 srt 字幕
5. (二期)相册自动后台备份

## 五、关键设计点

- **视频拖动进度条** = HTTP `Range: bytes=...` → 服务端必须返回 `206 Partial Content`,这是播放体验的核心
- **格式兼容策略**:
  - MP4(H.264 + AAC):全设备直放
  - MKV / H.265(HEVC):大多数手机硬解可直放
  - AVI / FLV / RMVB 等老格式:点播时 ffmpeg 按需转码(或提示不支持)
- **大文件上传**:16MB 分块,失败只重传该块
- **机械盘够用**:单盘顺序读 100MB/s+,支持 3~4 人同时看 1080p 无压力
- **PC 不能睡眠**:手机访问时 PC 得醒着 → 电源计划设"接通电源时不睡眠"(二期可做 Wake-on-LAN 唤醒)
- **Windows 防火墙**:首次运行提示放行端口(默认 52780)

## 六、里程碑

| 阶段 | 内容 | 效果 |
|---|---|---|
| **M1** ✅ 2026-11-24 | Go 服务端:文件 API + Range 播放 + Web UI(嵌入 exe) | 手机浏览器打开即能传、能看 —— 核心体验最快落地 |
| **M2** ✅ 2026-11-24 | Android 端:连接/浏览/上传/观看(APK 已构建) | 像云盘一样用 |
| **M3** ✅ 2026-11-24 | 播放器集成 ✅、缩略图 ✅、ffmpeg 按需转码 ✅、媒体库索引(SQLite)✅ | 完整影院体验 |
| **M4** ✅ 2026-11-24 | 相册自动备份 ✅；Tailscale 远程访问 ✅；WebDAV 挂载 ✅（服务端 v1.6.0） | 进阶 |

### M1 完成情况(2026-11-24)
- Go 1.27.4 服务端,单文件 `server/linNasPro-server.exe`(UI 已嵌入)
- 存储库注册(H:\ I:\ 等,可只读)、虚拟路径防穿越
- Range→206 流式播放(字节级校验通过)、分块上传 5MB + 断点续传(偏移与声明大小一致)
- Web UI:深色手机友好,添加库/浏览/上传/改名/删除/播放器区
- 详见 server/README.md

### M1.1 体验增强(2026-11-24,v0.2.0)
- **一键启动**:`server/启动LinNasPro.bat` 双击即启动服务并自动开浏览器(已在运行则仅开页面);`停止LinNasPro.bat` 一键停止;exe 自身也支持启动后自动开浏览器(`-no-browser` 可关)
- **UI 重做**:深墨绿+琥珀电源灯主题、桌面端侧栏布局、移动端单列
- **功能补齐**:当前目录搜索、按名称/大小/时间排序、列表/网格切换、拖拽上传、上传队列面板(进度/速度)、视频/音频/图片页内灯箱播放

### M1.2 文件管理与隐私(2026-11-24,v0.5.0)
- **目录选择器**:添加/编辑存储库时可浏览服务器盘符与目录,无需手写路径;已有存储库可重新「设置」(改名/换路径/只读)
- **文件操作**:多选后「移动到…」「复制/剪切→粘贴」;支持把文件/文件夹拖到文件夹或面包屑上移动
- **网格缩略图**:图片 / 视频缩略图接入网格与列表(ffmpeg)
- **隐私保险箱**:服务端隐藏目录 + 密码门禁(非加密),解锁后可上传/下载/预览/导出/删除
- **主题与设置**:深/浅/跟随系统主题;系统设置(版本/端口/数据目录/ffmpeg 状态、索引统计与重建、访问口令、保险箱管理)

### M1.3 媒体/搜索/设备/保险箱增强(2026-11-24,v0.6.0)
- **媒体库**:侧栏入口,视频/图片/音乐分类网格(缩略图墙,200 项/页,可加载更多)
- **全局搜索**:跨库文件名搜索(走 SQLite 索引),结果可预览/定位
- **设备管理**:记录并展示访问过的设备(UA 识别浏览器/系统、IP、次数、首次/最近),可清空
- **保险箱**:内部视频/音频/图片可直接播放(Range 拖动);支持整文件夹批量导入 + 文件浏览多选「存入保险箱」
- **拖拽修复**:文件/文件夹可直接拖到同目录文件夹或面包屑上完成移动(改用自维护拖拽状态)

### M1.4 稳定性与体验(2026-11-24,v0.9.0)
- **开机自启**:`安装开机自启.bat` 在启动文件夹写 `linNasPro-autostart.vbs`,登录后静默起服务(最小化、不弹浏览器);`卸载开机自启.bat` 取消;已实测
- **存储库排除子目录**:Library 增加 `Exclude []string`;浏览/索引/缩略图/raw 均隐藏并 403;库改动后自动重建索引
- **回收站**:删除改为移动到 `<库>\.linNasTrash`(带 `.meta/<id>.json` 记录原位置),侧栏「回收站」支持恢复/彻底删除/清空,跨盘走复制后删除
- **上传队列增强**:多文件排队 + 最多 3 并发;单任务暂停/继续(断点续传)、取消(清理 `.part`)、失败自动重试(≤3 次指数退避)后可手动重试/移除;`.part` 不再出现在目录与索引
- 新增接口:`POST /api/upload/abort`;`GET /api/trash`、`POST /api/trash/restore|delete|empty`

### M1.5 效率与传输(2026-11-24,v1.2.0)
- **A1 排序/筛选**:工具栏加类型筛选(全部/仅文件夹/视频/图片/音乐/压缩包/其他)+ 升降序切换(文件夹恒在前),选择持久化 localStorage
- **A2 快捷键**:Del/Backspace 删除、F2 改名、Ctrl+C/X/V、Ctrl+A 全选、Enter 打开、Esc 取消(输入框/弹窗/播放器内不拦截)
- **A3 底部状态栏**:共 N 项(文件夹/文件数)+ 文件合计大小 + 已选统计;「计算本目录总大小」按钮调用新接口 `GET /api/size?vpath=`(递归统计,跳过保险箱/回收站/排除目录)
- **B1 跨库拖拽**:可拖到侧栏其它存储库/面包屑/目录行;Ctrl+拖拽=复制,否则=移动;dragVPaths 延迟 400ms 清理并在 drop 时直接读取,避免浏览器清空 dataTransfer 导致丢失
- **B2 操作进度条**:移动/复制/批量删除走 runBatch 逐项队列,面板显示 i/N 与进度条(大目录不确定进度),可随时取消
- 临时测试库 lib3/lib4 与 _abtest/_abdest 已清理

### M2 完成情况(2026-11-24,v0.2.0)
- 构建环境:Android 命令行 SDK(D:\android-sdk,platform 34 + build-tools 34)、Gradle 8.7(D:\gradle-8.7)、JDK 21
- APK:`release/linNasPro-0.2.0-debug.apk`(com.linnaspro.app,minSdk 24 / target 34,8.9MB,debug 签名)
- 功能:连接(地址+口令)、存储库/目录浏览、面包屑、多选上传(前台服务队列、5MB 分块断点续传、通知进度)、系统播放器在线看片(拖进度)、新建文件夹
- 服务端首启自动注册 `H:\`、`I:\`(实际测试:H盘 3.3TB/I盘 2.7TB 已自动识别,真实视频 SSE.mp4 走 206 分段正常)
- 详细说明:`android/README.md`

### M3 完成情况(2026-11-24,v0.3.0)
- **服务端 media.go**:`GET /api/thumb`(ffmpeg 抽帧/缩放,JPEG 落盘缓存)、`GET /api/stream`(native 格式转发 raw 支持 Range 拖动;AVI/RMVB/FLV/WMV/MPG/VOB 等走 ffmpeg 边转边发 frag-mp4,`&t=秒` 指定起始)。实测:视频缩略图 200/7.9KB、图片缩略图 200/8.8KB、183MB mp4 转码首包 ftyp 正确、native 直出 200+Accept-Ranges
- **Android**:新增 `PlayerActivity`(ExoPlayer 内置播放页,倍速 0.75~2x、保持亮屏;原生格式走 raw 可拖动、老格式走 stream);列表新增图片/视频缩略图(Coil 加载 /api/thumb);APK `release/linNasPro-0.3.0-debug.apk`(9.4MB)
- 未做:媒体库索引(SQLite)、字幕、mDNS 自动发现

### M3.1 媒体库索引完成(2026-11-24,v0.4.0)
- **服务端 index.go**:SQLite(modernc 纯 Go 驱动,无 CGO/单 exe 不受影响)。表 `files(lib_id,path,parent,name,is_dir,size,mod_time,kind)` + 索引 `linnas-data/index.db`(WAL 模式)。启动后后台全量扫描(6 小时内不重扫,结果存 meta)。
- **新接口**:`GET /api/search?q=` 文件名搜索、`GET /api/media?type=video|image|audio&sort=&offset=&limit=` 媒体库分页、`GET /api/index/status`、`POST /api/reindex`。
- **实测**:244,998 个文件全量扫描 1 分 15 秒(video 16959 / image 6917 / audio 174 / 目录 39897);搜索与分页正常。
- **Android v0.4.0**:新增「媒体库」页(视频/图片/音乐聚合,点视频直进播放器);APK `release/linNasPro-0.4.0-debug.apk`(9.4MB)。

### M4 完成情况(2026-11-24,v0.5.0)
- **相册自动备份(Android)**:`backup/PhotoBackup.kt` 用 WorkManager 每 6 小时(可限 WiFi)增量扫描 MediaStore 新照片/视频,分块上传到指定目录(默认 `/lib1/手机备份`),按 DATE_ADDED 逐条前移断点、失败自动重试;主界面「备份」按钮配置(启用/目录/仅WiFi/立即备份/状态),Android 13+ 自动申请媒体权限。
- APK:`release/linNasPro-0.5.0-debug.apk`(9.8MB)。
- M4 原待办现已完成：Tailscale 远程访问在服务端 v1.5.0 提供，WebDAV 在 v1.6.0 提供。

### M4.1 App 界面重构 + 局域网自动发现(2026-11-24,v0.6.0)
- **界面重做**:底部 4 tab(文件/媒体/传输/设置)+ 顶部连接状态胶囊 + 搜索框 + 面包屑 chip;深墨蓝(#0B0D11)配冷蓝主色(#6EA8FE),薄荷/琥珀/红作状态色;18 个手绘描边矢量图标(统一 1.7 描边,替换原 emoji);缩略图列表、媒体两列网格、空状态与加载态。
- **局域网自动发现**(解决"要手输 IP"):`Discovery.kt` 并发扫描本机 /24 网段 52700 端口(250ms 超时、64 并发),命中 `/api/health` 即列出;首次打开 App 自动弹「发现服务器」,点一下连接并记住;保留「手动输入」兜底。
- APK:`release/linNasPro-0.6.0-debug.apk`(9.9MB);设计预览:`shots/redesign-4screens.png`。

### M4.2 主题 / 排序 / 磁盘(v0.7.0)
- **主题系统**:自定义主题属性(lInk/lSurface/lSurfaceHigh/lOutline/lText/lTextDim/lPrimary/lOnPrimary),4 套主题 `Theme.LinNasPro`(墨蓝)/`.Green`/`.Amber`/`.Mono`,布局与形状全部改用 `?attr/` 引用 → 设置页切换即时生效(recreate)。
- **文件页**:列表/网格双视图切换;按 名称/大小/时间 排序 + 升降序(目录恒在前),偏好持久化。
- **顶部磁盘剩余**:接入 `/api/disks`,进库显示「H盘 · 剩余 1.8 TB」,根目录显示「共剩余 3.5 TB」。
- APK:`release/linNasPro-0.7.0-debug.apk`(9.8MB);主题预览:`shots/theme-4screens.png`。

### M4.3 功能对齐 PC 端 + 传输进度(v0.8.0)
- **全局搜索**:文件页「全库」开关,调 `/api/search` 全库搜(300ms 防抖)。
- **移动 / 复制**:行菜单「移动到…/复制到…」+ 目录选择弹窗,调 `/api/move`、`/api/copy`。
- **设置页服务器区**:改访问口令(`/api/settings` POST)、系统信息(GET)、设备管理(`/api/devices` + `/clear`)、保险箱入口。
- **保险箱**:`VaultActivity`(status/setup/unlock/lock/ls/upload/raw/delete),密码解锁后浏览、上传、播放、下载、删除。
- **传输进度**:上传改为实时回调(逐块上报百分比,通知栏 + 传输页);下载用系统 DownloadManager(通知栏 + 传输页进度)。
- APK:`release/linNasPro-0.8.0-debug.apk`(9.96MB)。

### M4.4 修闪退 + 播放优化 + 加库/保险箱导入导出(v0.9.0)
- **闪退加固**:主题里 `android:statusBarColor`/`textColorPrimary` 不再引用自定义主题属性;`bg_tile/bg_pill/bg_card` 改用固定颜色(排除 drawable 主题属性导致的 inflate 崩溃);新增 `LinNasProApp`(全局 UncaughtExceptionHandler → 落盘 `crash.txt` + 打开 `CrashActivity` 显示可复制堆栈)。
- **播放优化**:±10s 快进/快退、画面比例(适应/裁剪/拉伸)、倍速、解码错误提示、拔耳机自动暂停、保持亮屏。
- **手机端添加存储库**:设置 → 服务器 → 添加存储库,浏览电脑盘符/目录(`/api/fs/dirs`)→ 命名 → `POST /api/libs`。
- **保险箱导入/导出**:导入(从存储库选文件移入)、导出(条目「⋯」→ 导出到存储库…),接口 `/api/vault/import|export`。
- APK:`release/linNasPro-0.9.0-debug.apk`(9.9MB)。

### M4.5 闪退定位 + 播放体验包(v0.9.1 / v1.0.0)
- **闪退根因(由用户堆栈定位)**:主题中 Material 颜色属性写成字面色值(`#E9EDF5`)而非 `@color` 引用 → `resolveAttribute` 得到 resourceId=0 → `NavigationBarMenuView.createDefaultColorStateList` 取 0 号资源 → `Resources$NotFoundException: Resource ID #0x0` → BottomNavigationView inflate 失败 → 启动闪退。修复:为 4 套主题各建 8 个颜色资源(`t_blue/green/amber/mono_*`),主题内全部改 `@color` 引用;底部导航补 `itemIconTint`。
- **播放体验包(v1.0.0)**:
  - 横竖屏:顶部「旋转」按钮锁横屏/恢复自动旋转,全屏黑底 + 隐藏系统栏氛围。
  - 手势:双击左/右 ±10s、上下滑音量/亮度、水平拖动进度、长按 2.0x、单击显隐控件。
  - 续播记忆:`PlaybackStore.kt`(SharedPreferences,按 vpath 记录 position/duration;>10s 且距结尾 >30s 才记录),文件行副标题显示「继续观看 · 还剩约 x 分钟」。
  - 字幕:同目录同名 `.srt/.ass/.ssa/.vtt` 自动挂载(MediaItem.SubtitleConfiguration)。
- APK:`release/linNasPro-1.0.0-debug.apk`(9.9MB)。

### M5 零配置连接:mDNS 广播 + 二维码配对(2026-11-24,v1.1.0)
目标(用户原话):「做 ②:mDNS 服务端广播 + 二维码配对,让「连接」彻底不用手输 IP(App 打开自动弹服务器列表 → 或扫电脑上的二维码)」。
- **服务端**:
  - `mdns.go` 广播 `_linnas._tcp.`(A/PTR/SRV/TXT,TTL 120;组播 224.0.0.251:5353 + 各网卡子网广播,30s 一次)。
  - `pair.go`:UDP **52701** 局域网发现(每 3s 广播配对 JSON;收到 `LINNAS_DISCOVER` 时按「同网段优先」单播应答)、`GET /api/pair`(JSON)、`GET /api/pair/qr`(PNG 二维码,size 128~1024)、`GET /pair`(深色配对页:大二维码 + 三步提示 + 三个可达地址,推荐地址带标签)。
  - 配对 URI `linnas://pair?ip=&port=&name=LinNasPro[&token=]`,设了口令会带上 `token`,App 扫码后自动鉴权。
  - 主地址选择用 rank:192.168.* > 10.* > 172.16-31 > 其它,避免误选 VPN 网卡。
  - 说明:Windows 上 5353 常被系统 DNS Client 占用(mDNS 只能单向广播),故叠加 UDP 52701 与网段扫描三路并行,广播在 Windows 上可靠。
- **Android(v1.1.0,versionCode 2)**:
  - `Discovery.kt` 重写:`listenBeacon()`(UDP 52701 广播探测+收包)、`mdns()`(委托 `MdnsDiscovery`)、`scan()`(原 /24 扫描)三路并行去重合并;`parsePair()` 支持 `linnas://pair?...`、`http(s)://host:port`、裸 `ip[:port]`。
  - 新增 `MdnsDiscovery.kt`:NsdManager 发现 `_linnas._tcp.` 并 resolveService 拿 host/port。
  - `MainActivity`:发现弹窗加「扫码配对」按钮(ZXing `ScanContract`),扫到配对二维码直接连;自动发现列表点选即连(不再硬编码 52700)。
  - 新增依赖 `com.journeyapps:zxing-android-embedded:4.3.0`,清单加 `CAMERA` 权限。
- 实测:`/api/pair` 主地址正确为 192.168.10.2;`/pair` 配对页截图 `shots/pair-page.png`;`/api/pair/qr?size=320` 返回合法 PNG;UDP `LINNAS_DISCOVER` 收到 JSON 回包。
- APK:`release/linNasPro-1.1.0-debug.apk`(10.7MB)。

## 七、已确认决策

1. PC 端语言:**Go** ✅
2. Android 端:**Kotlin 原生** ✅
3. 相册自动备份:**二期** ✅
4. 视频格式:**混合都有** → ffmpeg 按需转码列入必选组件 ✅

### ffmpeg 转码子方案(因混合格式而必选)
- 服务端启动时探测 ffmpeg 是否可用;没有则仅提示"该格式不支持在线播放"
- 点播 AVI/RMVB/FLV 等老格式时:`ffmpeg -i 输入 -c:v libx264 -preset veryfast -c:a aac -f mp4 -movflags frag_keyframe+empty_moov pipe:1` 边转边流(无需落盘等待转完)
- 转码会话按 (文件, 清晰度) 缓存,热门片可转码后缓存到临时目录复用

## M5.1 PC 端二维码入口 + 扫码竖屏(2026-11-24,v1.1.1)
- Web UI(server/ui/dist/index.html + pp.js)侧栏「更多」新增 #btn-pair「手机连接」,点击弹出 #dlg-pair:内含 /api/pair/qr?size=320&ip= 二维码与 info.urls 地址列表。UI 由 //go:embed ui 内嵌,改后必须重新 go build 才生效。
- Android v1.1.1:扫码 Activity 锁定竖屏(manifest 覆盖 + setOrientationLocked(true))。

### M6 详情统计 / 可编辑路径 / 播放增强(2026-11-24,v1.3.0)
- **server/info.go**:GET /api/info?vpath= —— 文件/文件夹详情;目录 filepath.WalkDir 递归统计(跳过 vault/trash/excluded);媒体文件 ffprobe(-show_format -show_streams)解析分辨率/时长/帧率/编码/码率;findFFprobe() 定位 ffprobe.exe。
- **server/subtitle.go**:GET /api/subtitle?vpath=(同目录同名或 <stem>.<lang>.srt 字幕列表)、GET /api/subtitle/content?vpath=(srt/sub→WebVTT,ass/ssa→ffmpeg -f webvtt,去 BOM/CRLF/索引行)。
- **server/transcode.go**:streamVideo 转码结果按 sha1(abs|mtime|size|v1) 缓存到 DataDir/transcode/<key>.mp4,二次请求 http.ServeContent 命中(支持 Range 拖动);&t= 时禁缓存。
- **前端**:可编辑路径(#btn-editpath/#in-path + resolveUserPath,支持虚拟路径与 Windows 绝对路径映射);详情弹窗 #dlg-info(infoRow/fmtDur/showInfo);播放器重写——播放列表(buildPlaylist/playItem/renderPlaylist)、字幕(track 用 trackEl.track.mode 切换)、倍速/画中画/全屏/上一下一;媒体库按文件夹分组 #media-group;文件与媒体行加“详情”按钮。
- **实测**:字幕 clip1.srt→WebVTT 显示“你好,这是第一行字幕”(track mode=showing, activeCues=1);播放列表 2 项自动连播(1/2→2/2);转码缓存首播 502ms→二次 22ms(23×);媒体分组 /lib1/anime、/lib2、/lib3;详情 1920×1080 / 23:41 / 23.98fps / h264 / aac / 1610kbps;可编辑路径 H:\NAS\anime→/lib1/anime。go vet 干净、go build OK、health 1.3.0。

### M7 安全:多用户 / 自动锁定 / 分享链接 / 操作日志(2026-11-25,v1.4.0)
- **server/security.go**:User/UsersDoc/Session/authStore —— hashPassword(pbkdf2 风格 120000 轮 + 每用户 salt,常量时间比较);CreateUser/SetPassword/SetRole/DeleteUser(禁删最后管理员)/List(脱敏)/Login(token=randHex 24)/Get(闲置超 idle 即失效=自动锁定)/Logout/CheckUserPassword/MultiUser/UserCount;AuditEntry+auditLog(DataDir/audit.log,上限 5000,启动读入,追加写,仅 POST/DELETE 记录,含 IP 与状态码);Share+shareStore(DataDir/shares.json,过期即失效);公开处理器 handleShareInfo / handleShareRaw(支持 Range/206、?dl=1) / handleSharePage(内嵌深色单页,可浏览目录、内联播放、密码校验)。
- **api.go**:Server 增加 auth/audit/shares;中间件链改为 withToken → auditLog → recordDevice → logRequests;withToken 重写 —— 放行 health/auth/status/auth/login,无用户且无全局口令时开放访问,接受全局口令(视为 admin)或会话 token,401「未登录或登录已过期」;新增 authorize(sess,r) 角色守卫(admin 全通;user 禁 /api/users*、/api/audit*、改 settings、改 libs、devices/clear;viewer 禁一切写操作,除 /api/auth* 与保险箱解锁/上锁);分享相关路由挂在 mux 上免鉴权。
- **config.go**:新增 IdleLockMinutes(默认 30);settings GET 增 idleLockMinutes/multiUser/userCount,POST 可改 1–1440 分钟并同步 s.auth.idle。
- **前端**:顶栏账号菜单(#btn-user/#usermenu:当前身份、改密码、锁定、退出);登录框 #dlg-login 与锁屏 #lockscreen;api() 的 401 分流 —— 多用户时按是否有会话决定弹锁屏或登录框,单用户口令模式沿用 askToken;用户管理 #dlg-users(新建/改角色/改密码/删除);操作日志 #view-audit;分享管理 #view-shares + 文件行“分享链接”按钮 + #dlg-share/#dlg-share-done;系统设置“安全与账号”组;角色感知 UI(updateRoleUI/isAdmin/canWrite,只读用户隐藏上传/新建/改名/删除/设置等)。
- **实测**:admin 登录显示“管理员”;只读用户 GET /api/ls 200、POST /api/mkdir 403、GET /api/users 403、界面只剩“下载/详情”;会话失效自动弹锁屏,密码解锁成功;分享页免登录可看文件,密码分享先校验密码;目录分享返回 entries;操作日志显示登录/用户管理/分享记录。go vet 干净、go build OK、health 1.4.0。
- **数据文件**:linnas-data/users.json、shares.json、audit.log(删除 users.json 并重启可回到免登录模式)。

### M8 远程访问与版本发布整理(2026-11-25)
- **Windows 服务端 v1.5.0**:Web UI 增加远程访问入口；读取本机 Tailscale 状态、展示可访问地址，并可管理 Tailscale Serve；支持以托盘模式后台运行和开机自启。
- **Android 客户端 v1.4.0 (versionCode 6)**:包含多用户登录、分享链接、回收站、离线缓存与播放器画中画(P0/P1),以及操作日志页、播放列表连播、跨库搜索结果打开子目录字幕上下文修复(P2)等能力。
- **Android 客户端 v1.5.0 (versionCode 7)**:体验改版——上传改为 56dp 普通 FAB;播放器重做为市面主流样式(顶部渐变条返回/标题/列表,中部播放键与快进快退,底部进度条+时间+倍速/画面/旋转,控制层 3.5s 自动隐藏、点击视频切换,保留手势与画中画);设置页改为分区卡片+图标行布局;主题扩为 6 套(墨蓝/墨绿/琥珀/纯黑 + 云白/暖沙两套浅色),修复切换主题跳回文件页;相册备份可选媒体库内目标文件夹、下载保存位置可选;保险箱改为顶栏+锁定态/空状态+底部动作条的界面。
- 服务端与 Android 客户端采用**独立版本号**；版本、构建产物命名和校验步骤以根目录 [RELEASING.md](RELEASING.md) 为准。
- 截至 v1.5.0，WebDAV 仍在待办；后续在 v1.6.0 完成。

### M9 WebDAV、可靠性与自动化检查（2026-11-25，服务端 v1.6.0）
- **WebDAV**：按 `/dav/<库ID>/` 提供标准文件访问，继承现有账号/访问口令与存储库只读设置；viewer 只读。保险箱、回收站、排除目录、未完成上传文件及库外符号链接不可访问；删除进入回收站。
- **上传并发**：上传会话表与每会话操作加锁，阻止重复偏移写入及 init 时同名目标冲突；分块大小受限，写入失败会回滚临时文件。
- **索引**：每个存储库在单一 SQLite 事务中替换索引；目录遍历、文件元信息或数据库写入失败会回滚并保留旧索引；离线库报告部分失败且不推进完整扫描时间。
- **备份恢复**：提供数据目录备份/恢复脚本，校验 SHA-256，恢复前保留当前数据目录；媒体文件和保险箱内容需另行备份。说明见 [DATA_BACKUP.md](DATA_BACKUP.md)。
- **自动化检查**：Go 测试、竞态检测、vet、Windows 构建和 Android debug 构建接入 GitHub Actions。

### M10 Android 体验与端到端验收（2026-11-26 真机基本回归通过，Android 版本暂不变更）
- **离线下载**：改用唯一 WorkManager 任务，支持进程重启后恢复；校验 Range 起点、Content-Range、响应体长度和最终文件大小；对不支持 Range 的 200 响应从头覆盖临时文件，完成后原子改名。下载错误可重试，并检查已知文件大小所需的可用空间。
- **播放器**：增加 Media3 音频焦点处理、后台回前台的控制层恢复、播放错误重试和外部播放器入口；续播位置校验拆为可单测策略。
- **主题与无障碍**：主题选择器添加已选状态和读屏名称；播放器进度控件增加描述；浅色主题强调色调整，并新增六套主题的对比度自动检查（正文/次级文字/强调色至少 4.5:1）。
- **自动化验收**：新增下载协议单元测试、API 34 模拟器下载/续传集成测试及主题对比度与偏好测试；CI 增加 Android 单元测试和模拟器任务。真机连接真实服务端的流程见 [ANDROID_TESTING.md](ANDROID_TESTING.md)。
- **验证状态**：本地 Gradle 8.7 下载因环境无法解析 `services.gradle.org` 而未能完成构建/测试；需以 CI 模拟器结果和真实设备验收通过作为发布门槛。后续已在本地改用镜像 Gradle 8.7 完成 `:app:assembleDebug` 构建（见 M12）。2026-11-26 用户已在真机完成基本回归（单设备），未发现阻断问题；完整 Android 7 / 14 多机型矩阵列为可选补测。

### M11 索引增量更新、安全加固与多媒体增强（2026-11-25，服务端 v1.7.0）
- **索引增量更新**：新增 `Index.UpdatePaths(changes...)`，移动/复制/重命名/删除/上传/回收站恢复/保险箱导入导出/WebDAV 写入后只更新受影响子树，不再触发全库重扫（24.5 万文件全量约 75 秒）；增删库改为按库重建/清行；全量扫描进行中的增量请求自动丢弃（全量会重建）。扫描时跳过系统目录（`$RECYCLE.BIN`、`System Volume Information` 等）避免权限报错。
- **登录防爆破**：按「用户名+IP」计失败次数，连续 5 次失败锁定 30 秒起、指数退避封顶 15 分钟，锁定期间返回 `429` 与剩余秒数并记入审计日志；登录成功清零。
- **活跃会话管理**：新增 `GET /api/auth/sessions`（返回会话 ID 前 6 位、账号、角色、IP、最近活动，标记当前会话）与 `POST /api/auth/revoke`（按 ID 前缀吊销，非管理员只能吊销本人会话）；Web UI 账号菜单新增「活跃会话」面板。
- **回收站自动清理 / 转码缓存上限**：配置项 `trashRetentionDays`（默认 30，0 关闭）与 `transcodeCacheMB`（默认 2048，0 不限）；新增 `POST /api/maintenance/cleanup` 手动清理，服务启动后与每 6 小时自动执行 housekeeping（含过期保险箱会话清理）。设置页「存储与维护」可改阈值并「立即清理」。
- **文件夹 Zip 打包下载**：`GET /api/zip?vpaths=a,b&name=x.zip` 服务端 `archive/zip` 流式打包（媒体/压缩包按存储直出，其余压缩），跳过保险箱/回收站/排除目录/`.part`；浏览页工具栏与多选栏新增「打包下载」。
- **网络唤醒（Wake-on-LAN）**：`GET/POST/DELETE /api/wol` 管理主机（名称+MAC），`POST /api/wol/send` 发送 102 字节 magic packet（默认 `255.255.255.255:9`）；设置页新增「网络唤醒」分组。
- **在线音乐播放器**：Web UI「音乐」视图，渐变背景 + 旋转唱片 + 自绘进度条 + 播放列表，支持上一/下一、自动连播、拖动进度、当前曲高亮。
- **索引定时自动对账**：配置项 `indexRefreshSeconds`（默认 120 秒，0 关闭）驱动 `Index.ReconcileAll` 周期对账，发现资源管理器等外部移动/删除/重命名；启动后延迟 30 秒首次执行，全量扫描进行中自动跳过。
- **存储空间分析**：`GET /api/storage/summary`、`GET /api/storage/large` 与重复文件 `GET /api/storage/duplicates`、`POST /api/storage/duplicates/scan`——库占用概览、大文件 Top N、重复文件候选（按大小分组 + 抽样 SHA-256，后台异步单飞、结果缓存）；删除复用 `POST /api/delete` 移入回收站，必须人工确认。
- **媒体库排除（不在媒体库展示）**：`POST /api/libs/media-hide` 增删路径，`Library.MediaHide` 记录相对库根、正斜杠的路径；这些路径仍索引、仍可在文件浏览/搜索访问，只是不出现在媒体库（视频/图片/音乐）。
- **发布后修补（2026-11-26）**：媒体库自动分页（每页 500，进入页面自动拉完剩余页，不再需要手动点「加载更多」）；回收站新增 `GET /api/trash/thumb`，网格与列表显示图片/视频缩略图；「不在媒体库展示」按钮改用睁眼/闭眼图标并即时显示「已隐藏」徽标。
- **测试**：新增索引增量、登录防爆破/会话、维护清理、Zip、WoL、存储空间分析、媒体库排除单元测试；`go vet`/`go test`/竞态检测全绿。

### M12 Android 端对齐服务端 v1.7.0（2026-11-26，Android v1.7.0）
- **活跃会话管理**：新增「活跃会话」页，列出在线会话（账号、角色、当前会话标记、ID 前缀、IP、最近活动），可吊销指定会话（非管理员仅限本人）；顶栏「改密码」修改本人登录密码（至少 4 位）。
- **用户管理**（管理员）：新增「用户管理」页，列出服务端用户，支持新建（用户名/密码/角色）、编辑角色或重置密码、删除。
- **维护与存储设置**：新增「维护」页，展示回收站保留天数、转码缓存上限与媒体索引状态（扫描中/已索引文件数/上次扫描/视频·图片·音乐统计）；可修改保留天数与缓存上限、立即清理（回收站+转码缓存，显示清理项与释放空间）、重建媒体索引。
- **网络唤醒（WoL）**：新增「网络唤醒」页，管理唤醒主机（名称+MAC），点按发送 magic packet，长按删除，顶栏添加主机。
- **存储库管理**：新增「存储库」页，编辑存储库名称/路径/只读/启用，删除存储库（说明为 App 侧移除）。
- **Zip 打包下载**：文件操作菜单新增「打包下载(ZIP)」，对文件或文件夹调用 `GET /api/zip` 打包下载。
- **保险箱增强**：新增修改保险箱密码（改后需重新解锁）、当前目录新建文件夹、子目录浏览与「返回上级」。
- **登录防爆破提示**：服务端返回 `429` 时读取 `Retry-After`，登录页显示剩余秒数倒计时，结束后允许重试。
- **设置页**：系统信息补充多用户（用户数）、空闲锁屏、回收站保留、转码缓存上限、保险箱是否已初始化；服务器管理卡片新增会话/用户/网络唤醒/维护/存储库五个入口（用户管理与维护/存储库仅管理员可见）。
- **版本**：Android `versionCode` 8 / `versionName` 1.7.0；产物 `release/linNasPro-1.7.0-debug.apk`（附 SHA-256）。
- **验证**：本地镜像 Gradle 8.7 + JDK 21 执行 `:app:compileDebugKotlin` 与 `:app:assembleDebug` 均 BUILD SUCCESSFUL（仅原有 Mdns/OfflineDownloader 弃用告警）。

### M13 Android v1.8.0 体验升级（2026-11-26，Android v1.8.0）
- **统一传输中心**：新增前台 `TransferService` + `TransferStore`，把「下载 / ZIP 打包下载」统一入队；支持暂停 / 继续（断点续传）、失败重试与失败原因展示、取消；下载目录改用 SAF（`ACTION_OPEN_DOCUMENT_TREE`）由用户在手机上自选，修复离线缓存与 ZIP 打包下载卡死/失败问题。
- **文件多选 + 批量操作**：文件页支持多选，批量删除 / 移动 / 复制 / 打包下载(ZIP) / 离线缓存。
- **生物识别**：新增 `BiometricGate`（API 28+ 平台 `BiometricPrompt`、24-27 `FingerprintManager`、无硬件时降级锁屏凭据；敏感串用 Android Keystore AES/GCM 加密存储）。保险箱指纹解锁与生物识别登录；Manifest 补 `USE_BIOMETRIC` / `USE_FINGERPRINT`。
- **版本检查**：新增 `VersionCheckActivity`，展示本机 App 版本与服务端版本，并可「检查更新」；服务端新增 `GET /api/app/version`、`GET /api/app/apk`（来源 `release/android-version.json` 与 APK，带防路径穿越）。
- **收藏 / 最近访问 / 搜索历史 + 筛选**：新增 `FavoritesStore`（收藏、最近访问 30 条、搜索历史 12 条，本机 SharedPreferences）；文件操作菜单可收藏/取消收藏，顶部菜单可查看「收藏与最近」「搜索历史」；文件页新增按类型 / 大小 / 时间筛选（`FileFilters` 纯函数），排序按钮显示当前筛选状态。
- **播放器 B 站式重做**：竖屏详情 + 选集抽屉；横屏全屏手势（左/右双击快退快进、上下滑音量/亮度、水平拖动进度、长按倍速）；倍速面板（0.5–2.0）、字幕轨切换、睡眠定时（10/20/30/60 分钟或播完本集）。
- **媒体库按文件夹分组**：`MediaGridAdapter` 支持分组标题（`item_media_header`），媒体按父文件夹分组显示（库根用库名）。
- **设置页重排**：按「连接 / 账号 / 服务器管理 / 外观 / 关于」分组收敛，新增版本检查入口与 App/服务端版本展示。
- **全局视觉打磨**：新增 `DESIGN.md` 设计规范（颜色/字号/间距/圆角/组件样式/页面骨架，纯 XML + 代码动态视图，无 Compose）；补充 `dimens.xml` / `styles.xml` 与一批 `bg_*`、`ic_player_*` drawable，统一卡片/按钮/播放器控件外观。
- **版本**：Android `versionCode` 9 / `versionName` 1.8.0；产物 `release/linNasPro-1.8.0-debug.apk`（附 SHA-256）。
- **验证**：本地镜像 Gradle 8.7 + JDK 21 执行 `:app:compileDebugKotlin`、`:app:testDebugUnitTest`、`:app:assembleDebug` 均 BUILD SUCCESSFUL；Android 单测 11 个通过（新增 `FileFiltersTest` 3 个），Go 侧新增 `app_update_test.go` 并通过 `go test ./...`。

### M13.1 Android v1.8.1 真机反馈修复与体验打磨（2026-11-26，Android v1.8.1）
- **媒体库双模式**：媒体页新增「全部 / 文件夹」切换。全部模式平铺展示所有媒体；文件夹模式像文件页一样按目录浏览（目录树由媒体路径推导），点文件夹进入，返回键逐级返回。
- **横屏播放**：竖屏视频右上角新增「全屏」按钮，点击切横屏沉浸（隐藏系统栏、显示 B 站式控制层）；横屏顶栏新增「退出全屏」按钮；返回键在横屏时先回竖屏。
- **设置页主题色块**：色块改为「主题底色 + 主色条」双色预览，6 套主题一眼可辨（此前深色主题都显示为近黑方块）。
- **面包屑导航**：改用主题色（浅色主题不再发白看不清），长路径自动省略（maxWidth + 省略号）。
- **三点菜单**：文件页/媒体页的 ⋯ 菜单改为圆角底部动作面板（BottomSheetDialog），替代默认 PopupMenu。
- **离线缓存与下载**：缓存完成后隐藏满格进度条，显示「已缓存 · 仅本应用可播」；新增「打开」直接播放与「另存」到下载目录（SAF）；下载完成显示保存目录与文件名。
- **添加存储库**：修复磁盘列表显示裸 JSON 的问题，改为「磁盘 C: · 剩余 x」。
- **相册备份去重**：改为逐文件指纹（名称|大小|创建时间）记录，已备份文件跳过不再重复上传；查询用 `DATE_ADDED >=` 避免同秒遗漏；设置页显示「已记录 N 个」，点备份状态可查看已备份清单 / 清空记录。
- **版本**：Android `versionCode` 10 / `versionName` 1.8.1；产物 `release/linNasPro-1.8.1-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（11 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.2 Android v1.8.2 传输中心提速与播放器/二级页体验升级（2026-11-26，Android v1.8.2）
- **传输速度显示**：新增 `SpeedMeter`（滑动窗口估算瞬时速度），上传 / 离线缓存 / 下载三区都显示「百分比 · 1.2 MB/s」；新增 `SpeedMeterTest` 单测。
- **修复进度条闪烁**：传输页此前每秒重建整页并重播进度动画，完成后仍显示满格进度条。现在进度条只在数值真正变化时更新、完成后隐藏，完成项显示「已保存 · 目录 · 文件名」。
- **缓存等同下载**：离线缓存完成后自动把成品复制一份到用户在「下载保存位置」里选的目录（SAF），传输页显示「已缓存 · 已保存到「下载目录」」，应用内副本仍保留用于离线播放。
- **应用内更新**：版本检查页支持直接下载更新包（带进度与速度），下载完成后调起系统安装器，不再跳转浏览器。
- **横屏右侧选集**：横屏点「选集」从右侧滑出 300dp 面板（竖屏仍是底部弹层），选集条目增加封面缩略图（服务端 ffmpeg 抽帧）。
- **播放器更多菜单**：右上角三点改为图标网格面板（倍速 / 字幕 / 画中画 / 定时 / 画面比例 / 锁定横屏 / 外部播放器），画中画与睡眠定时从底部按钮行移入该面板，底部不再拥挤。
- **长按加速**：长按视频临时 2.0 倍速，松手恢复原倍速；长按时不再误触发单击暂停。
- **滑动进度优化**：竖屏也支持左右滑动调进度，提示同时给出目标时间与偏移秒数（如 `→ 12:34  (+35 秒)`）。
- **二级页视觉重做**：`ScreenScaffold` 统一顶栏（返回 + 标题 + 动作 + 分隔线）、卡片行、分组小标题、空状态与加载态；会话管理 / 用户管理 / 维护与索引 / 网络唤醒 / 存储库管理 / 操作日志 / 分享管理 / 版本检查统一风格，新增 `ScreenUi` 辅助与 `screen_dimens.xml`。
- **版本**：Android `versionCode` 11 / `versionName` 1.8.2；产物 `release/linNasPro-1.8.2-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.3 Android v1.8.3 浅色主题、播放页与二级弹窗重做（2026-11-26，Android v1.8.3）
- **浅色主题「月白」**：原第 4 套主题「纯黑」改为浅色「月白」（ink `#F1F3F7` / surface `#FFFFFF` / 主色 `#3D6BA6`），`Theme.LinNasPro.Mono` 改继承 `Theme.LinNasPro.Light` 并补 `windowLightStatusBar`；六套主题变为「3 深 + 3 浅」。`DESIGN.md` 同步。
- **播放器按 B 站风格重做**：横屏底部第二行改为「左侧分辨率标签（4K/1080P/720P/自动）+ 右侧紧凑文字按钮 画面比例 › 字幕 › 倍速 › 选集」，选集按钮仅横屏且多集时出现。
- **选集面板**：背景改为 90% 半透明圆角面板（`bg_player_panel`，不再纯色），四边留白；支持四种关闭方式——右上关闭按钮、点击面板外的半透明遮罩、选中某一集、返回键；面板打开期间暂停控制层自动隐藏；宽度随屏幕自适应（屏宽 42%，上限 300dp）。
- **三点「更多」弹窗**：重写为深色半透明三段式且不占满屏——①六个图标入口（倍速 / 字幕 / 画面比例 / 画中画 / 外部播放器 / 锁定横屏）②「定时关闭」分段（不开启 / 15:00 / 30:00 / 60:00 / 自定义）③开关行（自动连播、循环播放 单集/列表/不循环、镜像翻转）；状态写入 `linnas_ui` 并真实生效（播完按 定时 → 单集循环 → 列表循环 → 自动连播 顺序处理）。镜像翻转通过 `PlayerView.scaleX = -1f` 实现。
- **竖屏详情可收起**：标题下新增「简介 · 展开/收起」折叠条，默认收起；进度行、操作行与选集区始终可见；折叠状态跨页面记忆（`player_detail_collapsed`）。
- **二级弹窗统一重做**：新增主题化底部弹窗组件 `Sheet`（拖动条 / 标题 / 滚动区 / 底部按钮，语义色取色，支持列表行、勾选、输入、分段、键值、危险操作），替换原先的裸 `AlertDialog`：系统信息、设备管理、手动输入地址、改访问口令、添加存储库、文件详情、重命名、新建文件夹、删除确认、目录选择，以及收藏/历史/筛选/批量/备份记录/下载目录/发现服务器等。
- **传输页删除**：已下载与已缓存条目支持「删除 / 移除」（`tclear` 按钮与长按卡片），会同时删除本机文件（`content://` 走 `DocumentsContract.deleteDocument`，FileProvider 的 `content://` 与 `file://` 回退到真实路径删除）与 SAF 副本，并二次确认；服务器文件不受影响。
- **传输效率**：新增全局共享 `TransferHttp` 客户端（连接池 8 / 5 分钟），`Dispatcher` 并发上限 4/域、统一连接 10s·读写 60s 超时、开启失败重连；读缓冲统一 256KB，写盘改 `BufferedOutputStream`（保留 `fd.sync()`）；私有目录下载保留 Range 断点续传。
- **版本**：Android `versionCode` 12 / `versionName` 1.8.3；产物 `release/linNasPro-1.8.3-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.4 Android v1.8.4 更新安装修复、登录持久化与弹窗收尾（2026-11-26，Android v1.8.4）
- **应用内更新修复（Android 16）**：补 `REQUEST_INSTALL_PACKAGES` 权限；安装前用 `PackageManager.canRequestPackageInstalls()` 校验，未授权时弹 Sheet 引导到「安装未知应用」设置页，返回后经 `ActivityResultLauncher` 只自动重试一次；安装 Intent 一次性 `setDataAndType` + `FLAG_GRANT_READ_URI_PERMISSION`（去掉 `FLAG_ACTIVITY_NEW_TASK`）；安装前校验文件存在、大小 > 1MB、头 2 字节为 `PK`，坏包直接删除并提示重下。
- **网页更新入口**：版本检查页新增「在浏览器中打开更新页」（`ServerConfig.baseUrl`）、更新包下载直链展示（`<baseUrl>/api/app/apk`）与「复制下载直链」。
- **登录页美化**：品牌区（72dp 圆底图标 + LinNasPro + 副标题）+ 圆角卡片（服务器地址行 + 指纹主按钮 + 描边用户名/密码输入框 + 自动登录复选框 + 全宽登录按钮 + 错误提示）+ 底部「跳过登录，只用访问口令进入」，全部用主题语义色。
- **指纹登录不再重复登录**：会话持久化到加密存储（`sess_token` 用 Android Keystore AES/GCM，`sess_user/role/base_url` 明文元数据），`Prefs.init` 时执行 `SessionRestore.tryRestore`，进程重启/App 更新后自动恢复；旧版明文 `session_token` 与旧 `bio_session_*` 键自动迁移；登录成功即保存（复选框语义改为「下次自动登录，不再询问指纹」）；有会话但未开自动登录时，进登录页会自动弹一次指纹。
- **播放器「更多」面板更透明**：新增 `bg_player_more` 纵向渐变半透明（顶部约 62% → 底部约 78%）+ 18dp 圆角，BottomSheet 遮罩由默认 0.32 降到 0.12，面板不再显成实心灰块。
- **主题**：「月白」与「云白」过近，第 4 套改为浅绿灰「青瓷」（ink `#E8F1ED` / 主色 `#2E7D6B`），内部 key 仍为 `mono` 以免破坏已存偏好。
- **剩余二级页弹窗收尾**：`TrashActivity` / `VaultActivity` / `SharesActivity` / `UserAdminActivity` / `SessionsActivity` / `WolActivity` / `LibraryAdminActivity` / `AuditActivity` / `MaintenanceActivity` 共 26 处裸 `AlertDialog` / `PopupMenu` 全部改为 `Sheet`（确认类用危险色按钮、表单类用 `input` + 内联校验、动作菜单用 `row` 列表、多行详情用 `keyValue`）；全仓 `setMessage(` 仅剩 `PlayerActivity.showErrorDialog` 的播放错误提示。
- **版本**：Android `versionCode` 13 / `versionName` 1.8.4；产物 `release/linNasPro-1.8.4-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`（强制全量重编）、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。
### M13.5 Android v1.8.5 播放器面板重做、生物识别开关与选中态修复（2026-11-26，Android v1.8.5）
- **播放器「更多」重排**：图标入口由「一行六个挤在一起」改为 3 列 × 2 行网格（图标 26dp / 文字 12sp 单行 / 单元最小宽 64dp / 间距 12dp / 行高 64dp），分段与开关行统一 56dp 行高。
- **横屏从右侧滑出**：横屏点「更多」不再是底部弹层，改为与选集面板同款的右侧浮层（340dp、`bg_player_panel` 半透明圆角、180ms 滑入、遮罩点击关闭、返回键先关面板），竖屏仍是底部弹出；「更多」与「选集」互斥，打开一个自动关另一个。
- **修复进度条被遮挡**：横屏此前未给系统手势区留白，竖屏 `videoContainer` 固定 210dp 装不下四行控制层。现在底部两行包进 `bottomBar` 并按 `WindowInsets` 动态补手势区高度；竖屏视频区改为 `min(235dp, 屏宽*9/16)`，第二行按钮压缩到 40dp。
- **三级面板统一**：倍速、字幕、播放错误等改为同一套玻璃面板（新增 `showPlayerSheet()` 构建器、`panel_player_sheet.xml`、`bg_player_option_on.xml`、`bg_player_button.xml`），`PlayerActivity` 内 `AlertDialog` 归零。
- **主题顺序**：青瓷与云白位置交换（云白在前），并加一次性迁移 `theme_order_v2`，旧索引 3↔4 互换，已选主题不会跳变。
- **设备管理**：按 UA 判定平台（Android / 桌面电脑 / 未知），分别用手机、显示器、通用图标并显示平台名。
- **设置页图标去重**：手动输入地址、网络唤醒、改访问口令、会话管理、维护与索引、添加存储库、局域网扫描、版本检查等各自独立图标（新增 10 个 `ic_*`），同一页不再出现重复图标。
- **生物识别开关**：设置页新增「生物识别」行（`swSettingsBio`），可整体开启/关闭指纹登录与保险箱解锁（`BiometricGate.isEnabled/setEnabled`，键 `bio_enabled`）。
- **保险箱免密**：新增 `VaultSession`（5 分钟超时，`SystemClock.elapsedRealtime`），解锁后退出页面不再要求密码；App 整体进后台超过 5 分钟或进程结束才重新验证；新建保险箱后直接进入已解锁态；指纹可用时优先指纹解锁。
- **登录页**：指纹按钮按 `isEnabled && canUse && 有已保存会话` 显示；去除系统 Autofill 的黄色高亮（`importantForAutofill="no"` + 透明底色 + 选区用主色）。
- **存储库管理**：显示容量「已用 X · 共 Y」（取自 `GET /api/disks` 与库所在卷匹配，卷级口径；无数据时显示「容量未知」）。
- **选中态修复**：`Sheet.segmented` 改为「主色实底 + 白色加粗文字」的分段控件（槽底 `lSurfaceHigh`），勾选行加 1dp 主色描边；六套主题对比度均 ≥4.5:1。
- **版本**：Android `versionCode` 14 / `versionName` 1.8.5；产物 `release/linNasPro-1.8.5-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.6 Android v1.8.6 指纹登录修复、保险箱免勾选与设备图标修复（2026-11-27，Android v1.8.6）
用户反馈（m01530）：保险箱指纹解锁还要自己勾选；登录界面没有指纹解锁、指纹通过后也没直接登录进去；登录页「切换服务器」二级页未改造；设备管理里已连接设备图标依旧不可见。
- **指纹入口始终可见**：`setupBioEntry` 改为「设置里开启 + 硬件可用」就无条件显示指纹按钮，不再要求 `Prefs.sessionMeta() != null`。根因：加密会话是 v1.8.4 才引入的，之前登录过的老用户升级后没有加密会话，旧逻辑把按钮 `GONE` 掉，看起来像指纹功能丢了。无会话时按钮为引导态并显示提示「首次使用请先用账号密码登录一次」。
- **修复「验证通过却进不去」**：新增 `enterWithSession()` 作为指纹/会话进入的唯一出口——先写回 `ServerConfig`，再 `client.authMe()` 向服务端校验，通过才 `setResult(RESULT_OK)+finish()`。旧版把可能已过期的 token 直接带回主界面，主界面第一发请求 401 又弹回登录页。过期（`ApiException` / `username` 为空）→ `Prefs.clearSessionMeta()+clearSession()` 并提示「登录已过期,请重新输入密码」；纯网络异常**不清会话**（只提示重试），避免临时离线让用户永久丢失指纹登录。
- **切换服务器改为 Sheet**：新增 `showSwitchServerSheet()` 替换裸 `AlertDialog`——URI 键盘输入框（缺协议自动补 `http://`，`ServerConfig.baseUrl` setter 即持久化）、回车提交、`ic_scan`「扫描局域网」行动态列出 `Discovery.discover`（UDP 广播 + mDNS + 网段扫描）发现的服务器（点击回填不关弹层）、`scanning` 防重入与 `sheet.isShowing()` 守卫迟到回调。布局新增 `tvBioHint` 引导副标题，原有 12 个 id 全保留。
- **保险箱去掉指纹勾选**：删除 `activity_vault.xml` 的 `cbVaultBio`/`btnVaultBio` 与 `VaultActivity` 的 `cbVaultBioListener/refreshBio/doBioUnlock`；`promptUnlock()` 改为 `if (bioAvailable()) bioUnlockThenFallBack() else showPasswordSheet()`；密码解锁成功后只要 `bioAvailable()` 就无条件 `BiometricGate.saveSecret(KEY_VAULT_PW, pw)`（保存失败只影响下次指纹入口，不影响本次解锁）。`lockNow()` 不再清密钥；仅「修改保险箱密码」与 `onResume` 检测到设置里关闭生物识别时才 `clearSecret`。
- **设备图标不可见的真因**：`bg_sheet_tile.xml` 的 layer-list `<item android:alpha="0.12">` 在真机上不生效，圆底被渲染成**不透明 `lPrimary` 实心圆**，行图标又被 tint 成同一 `lPrimary` → 同色隐形（真机像素采样：圆盘中心 `#2E7D6B` = `t_mono_primary`）。修复：`ScreenUi.iconTile` 改用 `GradientDrawable` 把 12% alpha 直接乘进 ARGB 生成圆底（`tileTintBackground`），图标加 `imageTintList` + `setColorFilter(SRC_IN)` 双保险（`tintGlyph`），图标尺寸限制为 `min(icon_lg, tileSize-8dp)`；`Sheet.iconTile` 图标 20→24dp、`tileSizeDp=34`。该修复同时覆盖所有用 `Sheet.row` 的弹窗。
- **设备图标重做**：`ic_device_phone` / `ic_device_desktop` 改为实心形状 + `fillType="evenOdd"` 镂空（纯描边在 24dp 下会发虚），新建 `ic_device_unknown`（加粗问号 + 实心圆点）。`devicePlatform()`：空 UA → 未知设备；`python|curl|wget|go-http|libwww|java/` → 「命令行/脚本」；去掉易误判的 `pc` 子串；`okhttp` 保留在 Android 侧（本 App 自身 UA 就是 okhttp，归脚本会把本机标错）。
- **版本**：Android `versionCode` 15 / `versionName` 1.8.6；产物 `release/linNasPro-1.8.6-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin --rerun-tasks`（全量重编，仅既有 deprecation 警告）、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.7 Android v1.8.7 更新包版本核对、指纹登录可用与应用内图片浏览（2026-11-27，Android v1.8.7）
用户反馈（m01654）：应用内更新下载完却装成上个版本的包；退出登录后点指纹登录报「还没有保存登录信息」；媒体页点图片不能浏览（只能外部打开）；添加存储库选完磁盘没有后续且列表闪烁。
- **更新包装成旧版**：`VersionCheckActivity.downloadApk()` 原固定写 `cacheDir/linnaspro-update.apk`（跨版本同名，安装器可能复用同一 content URI 的旧包），`installApk()` 也从不校验包内版本。改为按版本命名 `linnaspro-update-<code>-<name>.apk`，并新增 `readApkInfo()`（`PackageManager.getPackageArchiveInfo`）在打开安装器前校验包名与 `versionCode == expected.code`（服务端未给 code 时退化为比 `versionName`）；不符则删包 + `Sheet("安装包版本不符")` + 「再次检查」。安装返回后 `cleanCachedUpdateApks()` 清理旧包；未知来源授权弹窗改走 `installPermissionLauncher`，授权返回自动继续安装。
- **退出登录后指纹登录失效**：根因是 `LinNasProClient.logout()` 的 `finally` 里 `Prefs.clearSession(); Prefs.clearSessionMeta()` 把身份信息全删，且从未保存过账号密码。新增 `Prefs.saveBioCredentials/loadBioCredentials/hasBioCredentials/clearBioCredentials`（用 `BiometricGate.saveSecret` 加密存 `bio_user`/`bio_pass`）与 `clearSessionToken()`（只清 token，保留身份与指纹凭据）；`logout()` 只 `clearSessionToken()`。密码登录成功且生物识别开启时保存凭据；`doBioAuth()` 指纹通过后先用 `enterWithSession(silent=true)` 试旧 token，失败再用保存的账号密码 `login()` 换新 token 进入；401 清凭据提示重登，网络异常不清凭据。
- **应用内图片浏览**：新增 `ImageActivity`（`ViewPager2` + 自绘 `ZoomableImageView`：双指 1x–5x、双击 2.5x/复原、放大时不拦截横向滑动），Coil 加载、点击切换顶/底栏、顶栏显示文件名与 `i / n`，支持保存到下载目录（SAF）、分享（FileProvider）、详情（`Sheet.keyValue`）；`AndroidManifest.xml` 注册（`exported=false`、`Theme.LinNasPro`）。`MainActivity` 新增 `openImageGallery()`/`openOfflineGallery()`，媒体页点图、文件页点图、离线缓存点图都进应用内浏览，不再依赖外部查看器打不开 http。
- **添加存储库逐级浏览**：`showAddLibrary()` 重做为单个 `Sheet`——顶部面包屑 + 目录行容器，`reload()` 用 `seq` 版本号 + `isShowing()` 三重校验丢弃过期回调，整体重建行容器（不再逐行异步 addView，消除闪烁）；空路径列磁盘、非空先「.. 返回上一级」再列子目录，末尾固定「✓ 就选这个目录」；名称随目录自动填（盘符根填「C盘」）；选中即 `client.addLibrary()` 并 `connectAndLoad(silent=true)`。
- **版本**：Android `versionCode` 16 / `versionName` 1.8.7；产物 `release/linNasPro-1.8.7-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`（仅 VersionCheckActivity 两处 `versionCode` deprecation 警告）、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.8 Android v1.8.8 服务器自定义名展示、GIF 动图与手动路径弹层统一（2026-11-27，Android v1.8.8）
配合服务端 1.8.1 新增「服务器自定义显示名」（`server/config.go` 的 `ServerName` + `Config.DisplayName()`，`GET /api/health` 已回传 `name`），手机端把名称接到各处展示，并补齐两处遗留。
- **名称替代 IP 展示**：`LinNasProClient` 新增 `serverName()`（读 `/api/health` 的 `name`）与 `Prefs.setServerName(baseUrl,name)/serverNameFor(baseUrl)`（按 baseUrl 绑定缓存，换地址自动失效，明文非敏感）；`ServerConfig.host()` 与 `ServerConfig.displayLabel()`（优先「自定义名 · host」，无名字退化为 host）。`MainActivity.loadAfterAuth()` 拉取并缓存名称，`bindSettings()` 的设置页「服务器」行与 `LoginActivity` 登录页服务器栏都改用 `displayLabel()`；局域网发现选中服务器时顺便缓存其广播名。
- **图库支持 GIF 动图**：`ImageActivity` 原先交给 Coil，动图只显示首帧。新增 `isGifUrl()` 判定 + `fetchBytes()`（http 走含 token 的 URL，本地读文件）+ `decodeAnimated()`：API 28+ 用 `ImageDecoder` 解成 `AnimatedImageDrawable`，旧版本退回 `android.graphics.Movie` 的 `MovieDrawable` 逐帧绘制；缩放/双击/翻页/保存/分享逻辑不变。
- **添加存储库「手动输入路径」统一弹层**：`MainActivity.showAddLibrary()` 里该兜底入口原为裸 `AlertDialog` + 独立输入框，改为 `Sheet` + `input()` + `onEnter`（回车即进入），与其余弹层一致；至此该页面弹层全部走 `Sheet`。
- **版本**：Android `versionCode` 17 / `versionName` 1.8.8；产物 `release/linNasPro-1.8.8-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.10 Android v1.8.10 GIF 动图与添加存储库弹层修复（2026-11-27，Android v1.8.10）
真机反馈两个「装了新版还是没有」的问题，均定位为真实缺陷：
- **GIF 仍只显示第一帧**：`ImageActivity.decodeAnimated()` 用 `ImageDecoder` 拿到的 `AnimatedImageDrawable` **不会自动播放**，必须显式 `start()`；之前只 `setImageDrawable`，所以停在首帧。现在判定为 `AnimatedImageDrawable` 时设 `repeatCount = REPEAT_INFINITE` 并 `start()`；API 28 以下的 `Movie` 兜底路径不变。
- **「手动输入路径」看不到**：`ScreenScaffold.Sheet` 的内容区是 `WRAP_CONTENT` 的 `NestedScrollView`，且 `show()` 直接 `STATE_EXPANDED`；「添加存储库」的目录列表一多，弹层被撑得比屏幕还高，底部按钮区（手动输入路径 / 添加为存储库）被挤出屏幕。新增私有 `SheetScrollView`（`NestedScrollView` 子类，`onMeasure` 用 `AT_MOST` 把高度限制在屏幕 58%，超出则内部滚动），保证底部按钮始终可见。
- **版本**：Android `versionCode` 19 / `versionName` 1.8.10；产物 `release/linNasPro-1.8.10-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.15 Android v1.8.15 无选集时收起选集区（2026-11-27，Android v1.8.15）

M13.14 把选集挪成独立滚动区后，episodeArea 恒占 layout_weight=1，单集视频也会空出半屏。

- 修复：E:\LinNasPro\android\app\src\main\java\com\linnas\app\PlayerActivity.kt 新增 private fun applyEpisodeAreaVisibility() —— episodeArea.visibility = if (!isLandscape() && playlist.isNotEmpty()) View.VISIBLE else View.GONE，并在 
efreshEpisodes() 末尾调用。
- 效果：单集/无选集 → 详情区独占整屏；多集 → 上下分栏，滑动选集只动下方列表。
- 验证：:app:testDebugUnitTest 15/15、:app:assembleDebug BUILD SUCCESSFUL；产物 `release/linNasPro-1.8.15-debug.apk`。
### M13.14 Android v1.8.14 选集改为独立滚动区（2026-11-27，Android v1.8.14）

上一版把选集列表改成固定高度后能滑了，但它是详情 ScrollView 的一部分：往下滑选集时整页跟着动，标题与简介被顶到视频下面遮住。

- 根因：
v_episodes 与标题/简介同处 contentScroll（ScrollView，:505）内，滚动方向必然共享。
- 修复：E:\LinNasPro\android\app\src\main\res\layout\activity_player.xml 把选集段落（	v_episode_header/tn_prev_p/tn_next_p + 
v_episodes）移出 contentScroll，改为其兄弟 LinearLayout android:id="@+id/episodeArea"（layout_height=0dp + layout_weight=1）；
v_episodes 改 0dp + weight=1 + 
estedScrollingEnabled=true，自己滚自己的。contentScroll 只保留标题/简介/进度/操作。
- E:\LinNasPro\android\app\src\main\java\com\linnas\app\PlayerActivity.kt：新增 private lateinit var episodeArea: View 并在 onCreate 绑定；
efreshEpisodes() 去掉动态设高度的逻辑（布局已定高）；updateVideoSize() 横屏把 episodeArea 一起 GONE，竖屏 VISIBLE。
- 验证：:app:testDebugUnitTest 15/15、:app:assembleDebug BUILD SUCCESSFUL；产物 `release/linNasPro-1.8.14-debug.apk`。
### M13.13 Android v1.8.13 竖屏详情页选集列表可滚动（2026-11-27，Android v1.8.13）

v1.8.12 只修了竖屏的**底部弹层**选集，用户实际用的是详情页里的**内联**选集列表，仍然只能看到前 5 集：

- 根因：
v_episodes 在 contentScroll（普通 ScrollView + illViewport）里是 layout_height=wrap_content，被测量成可见几行；同时它的 
estedScrollingEnabled=false 又拒绝自己滚动，于是第 6 集之后完全够不到。
- 修复：
efreshEpisodes() 里超过 5 集时给列表设固定高度 min(屏高*0.55, dp(68)*集数) 并开启自身滚动（isNestedScrollingEnabled = true），5 集以内仍用 wrap_content；打开时 scrollToPosition(playIdx) 对齐正在播放的一集。
- 验证：:app:testDebugUnitTest 15/15、:app:assembleDebug BUILD SUCCESSFUL；产物 `release/linNasPro-1.8.13-debug.apk`。
### M13.12 Android v1.8.12 保险箱/指纹与播放器选集修复（2026-11-27，Android v1.8.12）

修复一组真机反馈：

- **保险箱**：解锁成功后密码输入弹层自动关闭（之前停留在已解锁页面）；指纹解锁用的保险箱密码与指纹登录凭据都**按服务器地址分开保存**——换过服务器后不再互相覆盖，新服务器首次进入以密码输入为主、输入一次后才启用指纹，换回原服务器指纹仍然可用。
- **媒体**：文件夹模式切到图片/音乐/视频时回到根目录（避免留在旧目录显示空白）；文件夹模式下选集只取**当前文件夹**的视频（不再跨目录串台）；全部模式选集仍为整个类型。
- **播放器**：镜像翻转生效（PlayerView 改 	exture_view，scaleX=-1 真正翻转画面）；竖屏选集弹层可滚动（高度按屏高 62% 封顶、skipCollapsed 展开到位），打开即滚动到正在播放的一集，播放中的条目加粗显示。

构建：:app:testDebugUnitTest 15/15、:app:assembleDebug BUILD SUCCESSFUL；产物 `release/linNasPro-1.8.12-debug.apk`。
### M13.11 添加存储库路径自动创建与新建文件夹（2026-11-27，服务端 1.8.3 + Android 1.8.11）
用户反馈「手动输入路径」只是跳转，服务端并不会创建目录；且希望能在添加存储库界面直接新建文件夹。本轮：
- **服务端**：`POST /api/libs`（`handleAddLib`）对不存在的绝对路径改为 `os.MkdirAll` 自动创建（非绝对路径/文件路径仍 400）；新增 `POST /api/fs/mkdir`（`handleFsMkdir`，`fsops.go`）按电脑绝对路径创建目录（MkdirAll 补建父目录、拒绝盘符根），仅管理员（`authorize` 拦截）；新增 `fsops_mkdir_test.go`，`go test ./...`/`go vet ./...` 全绿。
- **Android**：`LinNasProClient.fsMkdir(path)`；「添加存储库」的「手动输入路径」改为**先在服务端创建目录再进入**（标题与副文案注明「不存在时会自动创建」，主按钮「创建并进入」，校验绝对路径）；新增**「新建文件夹」**入口，在当前浏览位置下按名称创建目录（校验非法字符），成功后刷新列表。
- **版本**：服务端 `const Version = "1.8.3"`（`server/config.go`），产物 `server/linNasPro-server.exe` 13,674,496B（SHA-256 `d5a18beb…467c2c0`）；Android `versionCode` 20 / `versionName` 1.8.11，产物 `release/linNasPro-1.8.11-debug.apk` 11,142,985B（SHA-256 `79914d7d…ac37b`）。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M13.9 Android v1.8.9 服务器名称与 IP 同时展示（2026-11-27，Android v1.8.9）
v1.8.8 只把「名 · host」拼成一行，用户反馈希望**名称和 IP 都要看得见**，不是用名称替换 IP。本版改为两行结构：
- **设置页「当前服务器」行**：`activity_main.xml` 新增 `setServerAddr`（次级色小字，默认 gone）；`MainActivity.bindSettings()` 里 `setServer` 显示自定义名（无名称时退回 host，都没有显示「未连接」），`setServerAddr` 单独显示 `ServerConfig.host()`（含端口），名称为空时自动隐藏该行。
- **登录页服务器栏**：`activity_login.xml` 的 `tvServer` 由 `maxLines=1` 放宽到 2，`ServerConfig.displayLabel()` 的「名 · 地址」在长名称下不被截断。
- 局域网发现列表继续显示「名 · ip」，点击连接时缓存该名称，随后设置页与登录页自动带出。
- **版本**：Android `versionCode` 18 / `versionName` 1.8.9；产物 `release/linNasPro-1.8.9-debug.apk`（附 SHA-256）。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（15 个单测）、`:app:assembleDebug` 均 BUILD SUCCESSFUL。

### M14 Web UI 总览页与侧栏分组重构（2026-11-26，服务端 1.7.0）
- **问题**：主区 `.app` 限制 `max-width:1180px` 并居中，宽屏（1586px）左侧约 200px 死区；侧栏入口全塞在「更多」里，层级混乱。
- **布局**：`.app` 改为全宽（`width:100%; max-width:none; margin:0`），侧栏固定 236px 且可纵向滚动 → 左侧死区消失；主区内容自适应。
- **侧栏分组**：新增「总览」入口；存储库标题可点击回到文件浏览；入口按 `媒体`（媒体库 / 音乐）、`存储`（存储空间 / 回收站 / 隐私保险箱）、`设备与网络`（手机连接 / 远程访问 / 设备）、`分享与管理`（分享链接 / 操作日志）四组归位，低频项仍按角色隐藏。
- **总览仪表盘**（`<section id="view-overview">`）：顶部 KPI（总容量 / 已用 / 可用 / 文件总数 / 索引文件 / 存储库）；「存储容量概览」按库显示使用条与合计；「媒体与内容统计」视频 / 图片 / 音乐 / 其他 / 文件夹计数 + 系统状态（版本、索引状态、上次索引、自动对账间隔、活跃设备、分享链接、回收站）；「快捷入口」上传 / 扫描重复文件 / 回收站 / 分享管理 / 隐私保险箱；「近期活动」读审计日志（管理员全量、普通用户仅本人）；「规划中」两张路线图卡片（内容搜索 / 自动整理、存储空间分析增强）。
- **后端**：新增 `server/overview.go` 与 `GET /api/overview`（库容量、全库统计、媒体类型计数、索引 / 回收站 / 分享 / 设备、近期活动、告警）；子查询失败只降级对应字段，不返回 500；`server/overview_test.go` 覆盖字段、索引缺失降级、非管理员过滤与告警判定。
- **告警**：可用空间 <10% / <3% 为 warn，索引未启用 / 尚未首次扫描 / 超过 `max(10min, refreshSeconds×3)` 未更新为 info，最多 5 条。
- **兼容**：`GET /api/overview` 对所有已登录角色放行；Android 客户端不受影响；版本仍为 1.7.0。
- **验证**：`go build` / `go vet` / `go test -count=1` 全绿；`node --check app.js` 通过；Playwright 1586×1102 实测无左侧死区、六项 KPI、五张卡片、两张规划卡、侧栏四组与「总览」高亮；800px 宽单列且无横向溢出。

### M15 存储空间分析增强（两批均已实现，2026-11-26）
总览页「规划中」第二张卡片的落地计划。目标：在已有概览 / 大文件 / 重复候选之上补齐**增长趋势、校验巡检、磁盘健康与空间告警**，全部复用现有 `files` 索引与 `analysis.go` 模式（后台异步 + 状态轮询），不引入第三方依赖，删除动作一律只进回收站且需人工确认。

**批次 1：趋势快照 + 磁盘健康 + 空间告警**（✅ 已完成并部署 2026-11-26）

> 状态：批次 1 已实现、测试并部署到本机 52700（服务端版本仍为 1.7.0）；新增 `server/trend.go`、`server/disk_health.go`、`server/alerts.go` 及单测 `trend_test.go` / `disk_health_test.go` / `alerts_test.go`。批次 2（校验巡检）随后完成（见下）。
- 快照表：`storage_snapshots(ts INTEGER, lib_id TEXT, bytes INTEGER, files INTEGER)`，`PRIMARY KEY(lib_id, ts)` + `CREATE INDEX idx_snap_lib ON storage_snapshots(lib_id, ts)`；在 `ScanAll` / `ReconcileAll` 完成后调用 `Index.Snapshot()`，同一小时最多一条（按 `ts/3600` 去重），保留 400 天，超出由 housekeeping 清理。
- `GET /api/storage/trend?days=30&lib=` → `{days, libs:[{libId,name,points:[{t,bytes,files,delta}]}], total:{points:[...], weekDeltaBytes}}`；无快照时返回空数组而非 500。
- `GET /api/disks/health`：Windows 侧执行 `Get-PhysicalDisk` + `Get-Volume`（`exec.Command("powershell", "-NoProfile", "-Command", ...)`），把结果缓存 5 分钟，返回 `[{drive, model, mediaType, healthStatus, operationalStatus, sizeGB, temperature?}]`；非 Windows 或命令失败返回 `{supported:false, reason}`，不影响其它接口。
- 空间告警：`Config` 新增 `spaceWarnPercent`（默认 10）、`spaceCriticalPercent`（默认 3），settings 可改（clamp 1–50 / 1–20）；`overview.go` 的 `buildOverviewAlerts` 改读这两个配置；新增 `alerts.json` 记录触发/恢复时间与已读状态，`GET /api/alerts`、`POST /api/alerts/ack`（按 id 集合标记已读）。总览告警条显示未读数并提供「全部已读」。
- UI：存储空间页新增「趋势」tab（7 / 30 / 90 天切换，SVG 面积图 + 每库合计与本周变化）；总览「存储容量概览」卡片底部加迷你 sparkline 与「较上周 +X GB」；设置页「存储与维护」增加两个阈值输入；告警条加「已读」。

**批次 2：校验巡检（integrity patrol）**（✅ 已完成并部署 2026-11-26）

> 状态：批次 2 已实现、测试并部署到本机 52700（服务端版本仍为 1.7.0）；新增 `server/patrol.go` 与 `server/patrol_test.go`，`index.go` 增加 `file_sig` 表；签名带 `quick:` / `deep:` 前缀，切换模式不会误报「内容已变化」。同时 `GET /api/disks/health` 支持 `?lib=` 按存储库过滤磁盘。
- 新表：`file_sig(lib_id TEXT, path TEXT, size INTEGER, mod_time INTEGER, sig TEXT, sig_at INTEGER, PRIMARY KEY(lib_id, path))`。
- `server/patrol.go`：`patrolState{running, mode, startedAt, done, total, changed[], missing[], failed[], cancel}`；quick 模式 = 抽样哈希（大小 + 首尾各 64KB 的 SHA-256，与 `file_sig` 中上次签名比对），deep 模式 = 全文件 SHA-256 并限速（约 20MB/s，令牌桶）；两者都单飞、可取消、进度可轮询。
- API：`POST /api/storage/patrol/start?mode=quick|deep&lib=`、`GET /api/storage/patrol/status`、`POST /api/storage/patrol/cancel`、`GET /api/storage/patrol/last`（最近 20 次摘要，落 `patrol.json`）。
- 语义边界：巡检**只报告不修改**——「内容变更」提示可能是外部编辑，「文件缺失」仅提示可用「重新扫描索引」刷新，绝不自动删除。
- UI：存储空间页新增「巡检」tab：开始（快/深）、进度、取消、结果三组（内容变更 / 文件缺失 / 读取失败）每条可跳转到所在目录；「上次巡检」时间与耗时。
- 验收：≥1GB 目录 quick 模式在分钟级完成且可取消；人为改动一个文件内容后 quick 巡检能报出该文件；deep 模式 CPU/IO 不占满（限速生效）。

### M16 内容搜索与自动整理（批次 3、批次 4 均已交付）
总览页「规划中」第一张卡片的落地计划。两项能力共用「后台抽取/执行 + 预览 + 记录 + 可撤销」的骨架，故合并为一个大里程碑、分两批交付。

**批次 3：正文索引与内容搜索**（✅ 已完成并部署 2026-11-26）

> 状态：批次 3 已实现、测试并部署到本机 52700（服务端版本仍为 1.7.0）。新增 `server/content.go` 与 `server/content_test.go`；`index.go` 增加 `content` / `content_meta` 表与扫描/对账完成后的异步回调；`GET /api/search/content`、`GET /api/content/status`；文本编码 UTF-8 优先、失败按 GB18030 兜底（`golang.org/x/text`，兼容 GBK 文档），PDF 未索引。UI 搜索页新增「文件名 / 内容 / 全部」范围切换、内容片段高亮与索引状态提示。同时磁盘健康默认范围改为只显示承载已添加存储库的磁盘（`lib=all` 才返回全部，`lib=<库ID>` 仍按库过滤）。
- 支持类型（v1，仅标准库）：`.txt .md .log .csv .json .xml .html .htm .srt .ass .vtt` 直读；`.docx .xlsx .pptx` 用 `archive/zip` + `encoding/xml` 抽取 `word/document.xml`、`xl/sharedStrings.xml`、`ppt/slides/*.xml` 的文本；PDF 暂不支持（标准库无解析器，需引依赖 → 留作 v2 选项，UI 明确标注「PDF 未索引」）。
- 限制：单文件 ≤ 2MB、抽取文本截断至 1MB 入库；跳过保险箱、回收站、`MediaHide` 无关（照常索引）与二进制内容；编码按 UTF-8 优先、失败按 GB18030 兜底。
- 表：`content(lib_id TEXT, path TEXT, mtime INTEGER, size INTEGER, text TEXT, indexed_at INTEGER, PRIMARY KEY(lib_id, path))`；`content_meta(k,v)` 存最近一次抽取批次信息。
- 抽取 worker：索引扫描/对账完成后按 (mtime,size) 差异增量入队；并发 2、单文件 300ms 软超时、可取消；`GET /api/content/status`（queued/running/done/skipped/failed、最近完成时间）。
- 检索：`GET /api/search/content?q=&lib=&limit=50` → `{hits:[{libId,path,name,size,modTime,snippets:[{text,start,len}]}], total, truncated}`；SQL 用 `LIKE '%q%'`（少量文档足够），命中片段取前后 40 字并在前端高亮。
- UI：顶部搜索框加范围切换「文件名 / 内容 / 全部」；内容命中按文件聚合展示片段，点击定位到文件浏览并高亮该文件；无结果时提示「仅索引文本类文档，PDF 未支持」。
- 验收：放 20 个 txt/md/docx/xlsx 后索引完成，搜词能命中 docx 段落；对 5 万文件库不出现长时间卡顿（抽取可暂停/取消）。

**批次 4：自动整理规则（预览 → 执行 → 记录 → 撤销）**（✅ 已完成并部署 2026-11-27）

> 状态：批次 4 已实现、测试并部署到本机 52700（服务端版本已随 M16 完成升至 1.8.0）。新增 `server/organize.go` 与 `server/organize_test.go`；`api.go` 注册 10 条 `/api/organize/*` 路由并在 `authorize` 中限定管理端（非 GET 一律拒绝非 admin），`Server` 增加 `organize *organizeManager`。存储：规则 `DataDir/organize.json`，作业 `DataDir/organize/jobs.json`（保留最近 50），日志 `DataDir/organize/journal-<jobID>.jsonl`。UI 存储空间页新增「自动整理」页签（规则列表 / 编辑对话框 / 预览前 50 条 / 执行确认 / 进度 / 作业历史与撤销）。真实环境端到端验收：6 个测试文件按扩展名规则预览=执行数，执行后索引即时可见新路径，撤销后完全回原位（详见下方验收记录）。
- 规则模型：`organizeRule{id, name, enabled, libId, match{matchPathPrefix, exts[], nameContains, kind, minSizeMB, maxSizeMB, olderThanDays}, action{moveTo, groupBy:"ext|kind|year-month|none"}}`，存 `organize.json`；`GET/POST/PUT/DELETE /api/organize/rules`（admin only）。
- 预览：`POST /api/organize/preview` 只读计算计划 → `{items:[{from,to,reason}], skipped:[{from,reason}], conflicts, totalBytes}`，绝不落盘。
- 执行：`POST /api/organize/run` 逐条移动，目标同名自动加 ` (1)`、跨库/只读库/保险箱/回收站/排除目录一律跳过，单次上限 5000 个文件；每步写 `organize/journal-<jobID>.jsonl`（from/to/ts/ok/err），完成后调 `Index.UpdatePaths` 增量刷新索引。
- 撤销：`POST /api/organize/undo`（按 jobID 倒序回搬；目标被占用则跳过并逐条报告）；`GET /api/organize/jobs` 列最近 50 个作业（时间、规则名、移动数、失败数、是否可撤销）。
- 调度：v1 仅手动触发（避免夜间批量搬动数据），规则里预留 `intervalHours` 字段但默认 0、UI 置灰标注「v2 支持定时」。
- UI：新增「自动整理」页（侧栏「存储」组）：规则列表 + 编辑抽屉（匹配条件 / 目标目录 / 分组方式 + 「预览前 50 条」）、执行前确认弹窗（影响文件数、预计移动字节、跳过原因统计）、作业记录表（含「撤销」按钮与结果明细）。
- 安全：全部接口 admin only；执行不删除任何文件；撤销失败项逐条列出而不是静默忽略。
- 验收：造 200 个散落文件 + 一条「按扩展名归类」规则，预览与实际执行数量一致；执行后索引即时可见新路径；撤销后文件与索引完全回到原位；中途取消不产生半移动文件（每条移动本身原子）。
- 验收记录（2026-11-27，本机 52700 真实数据）：用 `I:\NAS\.orgtest` 下 6 个 txt + 1 个 jpg 建规则「lib2 / 前缀 `.orgtest` / 扩展名 `.txt` → `归档`」，预览返回 6 条且与执行数一致（jpg 不在规则内，正确留原地）；执行后 6 个文件落到 `I:\NAS\归档\` 且 `/api/search` 立即返回新路径；撤销后 6 个文件与索引全部回原位；作业表记 6 移动 0 失败，撤销后整理作业不再提供「撤销」。测试数据、规则与作业日志已清理。

**依赖与顺序**：批次 1 → 批次 2（复用 housekeeping 与后台任务骨架）→ 批次 3（抽取 worker 与批次 2 的限速/进度骨架同构）→ 批次 4（复用 `UpdatePaths` 与回收站/保险箱边界判断）。每批独立可发布、独立补测试与文档，全部完成后版本升 1.8.0（已完成：2026-11-27 服务端由 1.7.0 升到 **1.8.0**，`server/config.go` 的 `const Version`，并同步 README / PLAN / RELEASING / CHANGELOG）。

### M17 界面与体验改进（2026-11-27，服务端 1.8.1）
> 状态：已实现、测试并部署到本机 52700。用户反馈 8 项，逐项落地。
- **磁盘健康容量**：`GET /api/disks/health` 在物理磁盘信息外追加 `Win32_LogicalDisk`（DriveType=3）卷容量，条目新增 `totalGB` / `freeGB`（`attachVolumes` 按盘符大小写不敏感映射，1<<30 取整），修复同一 6TB 物理盘上 H:/I: 都显示 5589 GB 的问题；UI 磁盘健康卡改为「型号 · 介质 · 健康」+ 容量进度条（可用占比）+「已用 X% · 可用 A / B」。
- **双击启动**：无命令行参数且非从已有终端启动（或 `LINNAS_QUIET=1`）时，隐藏控制台窗口、自动打开浏览器并驻留托盘；日志改写入 `<DataDir>/linnas.log`（UTF-8）；`launchedFromTerminal()`（`GetConsoleProcessList`）避免把用户终端一起隐藏；mDNS 实例名改用 `cfg.DisplayName()`。
- **图片上一张 / 下一张**：`buildPlaylist` 图片单独成组（`kind==="image"`），左右按钮与 `ArrowLeft/ArrowRight` 在同组图片间切换；非视频隐藏倍速与画中画。
- **音乐音量记忆**：`linnas_music_vol` 存本机（首次默认 70%），`applyMusicVolume()` 统一应用到音频元素、滑块与百分比，进入播放器即恢复。
- **音乐播放器增强**：均衡器律动（7 条，播放时 `.on`）、睡眠定时（0/15/30/60 分钟，到点暂停）、静音、收藏筛选（`linnas_music_favs`）、列表扩展名徽标。
- **服务器自定义名称**：`Config.ServerName`（`serverName`）+ `Config.DisplayName()`（空回退 LinNasPro）；`/api/health` 返回 `name`，`/api/settings` 可读写（trim + 40 字上限，仅管理员）；UI 应用到标题、品牌、锁屏与扫码说明。
- **移除总览「规划中」占位卡**（M14–M16 功能均已交付）。
- **侧边栏选中态**：`.lib-item.active` 改用左侧 3px 竖条（`::before`），不再被圆角挤压。
- **验证**：`go test ./...` / `go vet` / `go build` 全绿；`node --check app.js` 通过；隔离实例（独立 DataDir 与端口）实测磁盘健康容量、服务器改名、图片上一张/下一张与左右键、音乐音量恢复 35%、设置页服务器名称保存、总览无占位卡、侧栏选中竖条；`LINNAS_QUIET=1` 启动验证控制台隐藏且写入 `linnas.log`；已构建并部署到本机 52700。

### M18 播放器与登录体验改进（2026-11-27，服务端 1.8.2）
> 状态：已实现、测试并部署到本机 52700。用户 4 项反馈，逐项落地。
- **三态播放模式**：`#music-mode` 单键循环 `列表播放(all) → 单曲循环(one) → 随机播放(shuffle)`，图标 ⥁/⥂/⤨，状态存 `localStorage:linnas_music_mode`；移除原 `#music-repeat` 按钮与 `music-shuffle` 引用；`musicStep` / `ended` / `syncMusicToggles` 统一按 `musicState.mode` 判断。
- **睡眠定时可视化**：`#music-sleep-left` 显示 `🌙 mm:ss` 剩余并每秒刷新；菜单 15/30/45/60/自定义/关闭，自定义校验 1–600 分钟，到点暂停并 toast。
- **侧栏行高修复**：根因是 `.sidebar` flex 列下 `.lib-list` 被 `flex-shrink` 压缩且自身 `overflow:auto`；改为 `flex:0 0 auto; overflow:visible`，`.lib-item{min-height:40px}`，选中/悬停竖条 `top:6px;bottom:6px` 贯穿整行。
- **登录会话持久化**：`authStore` 增加 `sessions.json`（`loadSessions` / `saveSessionsLocked`，0600，60s 限流落盘），Login/Logout/Revoke/DeleteUser/闲置清理时同步；重启后恢复会话（跳过已删/禁用用户），停机时间不计入闲置超时；新增 `server/security_session_test.go`。
- **验证**：`go test -count=1 ./...` ok、`go vet` 干净、`node --check app.js` 通过；隔离实例实测三态循环、睡眠倒计时与自定义校验、侧栏无裁剪；已重建部署 52700（`/api/health` = 1.8.2）。
- **部署后小修（同日，随 1.8.3 发布）**：睡眠倒计时徽标从控制按钮行移到播放器右上角（.music-box 相对定位 + .music-sleep-left 绝对定位 top:12px/right:14px，悬浮显示不挤压按钮）；手机连接页热点名称/密码输入框改纵向卡片式（圆角 10px、聚焦 accent 光圈）。
`node --check` 通过，已重建部署 52700。

### M19 开机自启指向旧版本修复（2026-11-27，服务端 1.8.4）
> 状态：已修复、测试并部署到本机 52700。用户反馈「开机自启动后，托盘里打开的还是 1.7.0 版本」。
- **根因**：启动文件夹 `%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\linNasPro-autostart.vbs` 里写的是绝对路径 `"E:\LinNasPro\server\linNasPro.exe" -tray`（1.7.0 时代的文件名），后续构建产物改名为 `linNasPro-server.exe` 后脚本从未更新 → 每次登录都拉起旧 exe；旧 exe 又占住 52700，新版启动时绑定失败且（托盘模式）没有控制台可看，用户只看到托盘里还是旧版本。
- **修复**：`server/autostart.go` 拆出纯函数 `autostartScript` / `autostartExeFromScript` / `autostartTargetAt` / `autostartSetAt`，新增 `samePath`、`autostartStaleTarget`、`autostartHeal`；`main.go` 启动时若已启用自启且脚本指向别处，就用当前 exe 重写并记日志「开机自启原指向旧版本 X，已更新为 Y」。
- **可观测**：`GET /api/autostart` 增加 `target`（脚本当前指向）与 `stale`（是否指向别的 exe）；`POST /api/autostart` 也回 `target`。
- **端口占用**：`net.Listen` 失败且处于托盘 / 静默启动时改为弹窗提示「已有一个 LinNasPro 在运行（可能是升级前的旧版本），请先在托盘退出或结束旧进程」，不再无声退出。
- **测试**：新增 `server/autostart_test.go`——`TestAutostartScriptRoundTrip`、`TestAutostartExeFromScriptLegacy`（解析旧版 `linNasPro.exe` 脚本）、`TestAutostartExeFromScriptInvalid`、`TestSamePath`、`TestAutostartSetAtAndTarget`（开启 / 改写 / 关闭）、`TestAutostartSetAtRejectsEmpty`。
- **验证**：把启动脚本改回旧路径后启动新 exe → 脚本被改写为 `linNasPro-server.exe`、日志出现自愈记录、`/api/autostart` 返回 `stale:false`；本机旧 `linNasPro.exe` 已改名 `linNasPro.exe.old-1.7.0.bak`，52700 现由 `linNasPro-server.exe` 提供服务（`/api/health` = 1.8.4）；`go test ./...` / `go vet` / `node --check` 全绿。

### M22 跨设备播放进度与分享链接增强（2026-11-27，服务端 1.8.5）
> 状态：已实现、测试通过；版本由 1.8.4 升至 **1.8.5**。

**跨设备播放进度（BL-013）**
- **服务端**：新增 `server/playback.go`——`playbackStore` 按账号保存到 `DataDir/playback.json`（`.tmp` 写入后 `os.Rename` 原子替换）；`playbackUserKey` 按 `UserID`（多用户）或 `guest`（开放模式）隔离；每账号上限 1000 条，进度 <3 秒或距结尾 <3 秒自动删除；`GET /api/playback?vpath=`、`POST /api/playback`、`GET /api/playback/recent?limit=`；`authorize` 放行 `/api/playback*`（viewer 也可读写自己的进度）。
- **Web**：`openPreviewSrc` 打开时取「服务端 / 本地 localStorage 中较新且可续播」的位置；播放中每 10s 回写，`pause`、关闭播放器时强制回写，`ended` 上报 0 清除；仅同步 `/libN/...` 虚拟路径。
- **Android**：`LinNasProClient.getPlayback/putPlayback`（秒 ↔ 毫秒换算）；`PlayerActivity` 启动时远端恢复（远端更大才 seek）、播放中每 15s、暂停 / `onStop` / `onDestroy` / 播放失败时同步，播完上报 0。
- **测试**：`server/playback_test.go`（账号隔离、持久化、边界删除、validPath、handlers）。

**分享链接增强（BL-017）**
- **数据模型**：`Share` 新增 `MaxDownloads`（0=不限）/ `OneTime` / `Disabled` / `DisabledReason` 与统计字段 `Downloads` / `LastDownloadAt` / `Visits` / `LastVisitAt` / `LastVisitIP`。
- **shareStore**：新增 `GetState`（ok / missing / expired / disabled，`Get` 对非 ok 返回 nil）、`RecordVisit(id, ip)`、`ConsumeDownload(id) (ok, remaining)`（`dl=1` 下载前校验并计数；单次链接或达到上限后 `Disabled=true`，reason「单次链接已使用」/「下载次数已达上限」）。
- **接口**：`handleShareInfo` / `handleShareRaw` 按 GetState 区分 404（过期/不存在）与 403（已失效，附原因）；`handleSharesDelete` 支持 `?ids=a,b,c` 批量撤销（权限沿用 admin 或创建者，返回 `{ok, deleted, denied}`）；`List()` 返回统计字段；`X-Downloads-Remaining` 响应头。
- **UI**：创建对话框加「下载次数上限」「单次链接」；管理列表行内显示「单次链接 / 可下载 N/M 次」「访问 N 次 · 最近 …」「已失效」徽标与勾选框，「撤销所选」批量操作；分享页显示剩余下载次数。
- **测试**：`server/share_enhance_test.go` 7 个单测（下载上限、单次、统计、批量撤销、raw 403、过期、splitIDs）；隔离实例端到端实测：2 次下载后第 3 次 403，列表显示 disabled:true / downloads:2 / remaining:0 / visits:1。
- **验证**：`go test ./...` / `go vet` / `node --check` 全绿；版本升 1.8.5 并同步 README / RELEASING / CHANGELOG / AGENTS / ARCHITECTURE / DEVELOPMENT_STATUS / TASK_HISTORY / ROADMAP_BACKLOG。

### M20 手机端侧边栏（2026-11-27，服务端 1.8.5）
> 状态：已实现、浏览器实测通过并部署到本机 52700。用户反馈「手机登录网页看不见侧边栏」。
- **根因**：`server/ui/dist/style.css:122-132` `.sidebar { display: none; … }` 默认隐藏，只有 `@media (min-width: 900px) { .sidebar { display: flex } }`（style.css:579-584）显示 → 手机（<900px）完全没有导航入口。
- **实现**：
  - `server/ui/dist/index.html:14` 顶栏新增汉堡按钮 `<button class="btn icon-btn nav-toggle" id="btn-nav" title="菜单" aria-label="打开菜单" aria-expanded="false" aria-controls="sidebar">`；`index.html:40` 加 `<div class="nav-mask" id="nav-mask" hidden></div>`。
  - `server/ui/dist/style.css`：`.nav-toggle`/`.nav-mask` 默认 `display:none`；`@media (max-width: 899px)` 内侧栏改为 `position:fixed` 抽屉（`width:min(84vw,300px)`、`transform:translateX(-102%)`、`.sidebar.open { transform:none }`），遮罩 `position:fixed; inset:56px 0 0; background:rgba(0,0,0,.48)` + `backdrop-filter:blur(2px)` + `body.nav-open { overflow:hidden }`。
  - `server/ui/dist/app.js`（`showTrash()` 之后）：`NAV_MOBILE_MAX=899`、`navIsMobile()`、`navSetOpen(open)`、`navClose()`、`navToggle()`；`#btn-nav` 切换、`#nav-mask` 点击收起、`#sidebar` 委托点击任一条目后自动收起、Escape 关闭、`resize` 到宽屏自动复位。
- **实测**：390×844 移动视口下——点 `#btn-nav` 抽屉打开（transform→none、遮罩显示、body 锁滚动、按钮图标变 ×）；点侧栏条目 / 遮罩 / 按 ESC 均自动收起；切到 1440×900 宽屏——汉堡按钮隐藏、侧栏恢复 sticky 常驻、抽屉状态清空。截图 `shots/v1.8.5-mobile-sidebar.png`。
- **部署**：`go build` 后停旧实例换包，`/api/health`=1.8.5，线上 `/ui/*` 校验 `nav-toggle`/`sidebar.open`/`btn-nav`/`navSetOpen` 全部命中。
### M23 品牌改名 LinNasPro(2026-11-28,服务端 1.8.6 / Android 1.8.16)

- **改名范围**(用户确认:品牌+产物名一起改;数据目录与环境变量不动;Android 包名同步改):
  - 服务端:默认显示名/托盘/配对页/分享页/WebDAV realm/热点默认 SSID 与密码前缀改 LinNasPro;二进制 `linNas-server.exe` → `linNasPro-server.exe`(ci.yml/release.yml/release.ps1 同步);APK 产物 `linNas-<ver>-*.apk` → `linNasPro-<ver>-*.apk`,`app_update.go` 扫描新前缀并兼容旧 `linnas-`;自启脚本改名 `linNasPro-autostart.vbs` 并新增 `autostartMigrateLegacy` 启动时自动迁移/清理改名前的 `linNas-autostart.vbs`(单测覆盖);启动/停止/安装/卸载自启/防火墙放行 bat 全部改名,防火墙规则 `linNas` → `LinNasPro`(放行脚本顺带删除旧规则名);`module linNas` → `module linNasPro`;`assets/linnas.ico` → `linNasPro.ico`。
  - Android:桌面名/登录页/顶栏/设置/崩溃页等全部文案改 LinNasPro;包名 `com.linnas.app` → `com.linnaspro.app`(main/test/androidTest 三处目录 + namespace/applicationId + proguard keep 规则 + settings.gradle rootProject);类 `LinNasApp`/`LinNasClient` → `LinNasProApp`/`LinNasProClient`,主题族 `Theme.LinNas*` → `Theme.LinNasPro*`;versionCode 24 → 25;下载目录 `Download/linNas` → `Download/linNasPro`;更新包缓存 `linnas-update-*` → `linnaspro-update-*`。
  - Web 管理端:标题/侧栏/登录页/健康兜底名同步;拖拽 MIME `application/x-linnas-vpaths` → `application/x-linnaspro-vpaths`;`npm run build:embed` 已把新品牌产物输出到 `server/ui/dist`。
  - 文档:全部 .md 与 shots 预览页按「品牌/产物名/包名」映射替换;`docs/screenshots/linnas-icon.png` 改名 `linNasPro-icon.png`。
- **兼容不变(零迁移)**:数据目录 `linnas-data`、`.linNasTrash`/`.linNasVault`、`linnas.log`、备份前缀 `linNas-data-*`、全部 `LINNAS_*` 环境变量、mDNS 服务类型 `_linnas._tcp.`、UDP 魔数 `LINNAS_DISCOVER`、配对 scheme `linnas://`、Android SharedPreferences(`linnas`/`linnas_ui`/… )与生物识别 Keystore alias(`linnas_bio_key`/`linnas_cred_*`)、三端 localStorage 键(`linnas_token`/`linnas_pos:` 等)、签名 keystore(`linnas-release.jks`/`keyAlias=linnas`)——存储库路径/索引/账号/分享/会话/主题偏好全部无缝沿用。
- **迁移说明**:同机升级先退出旧实例再启动新 exe(端口 52700 占用已有弹窗指引);旧自启脚本由启动迁移逻辑接管;防火墙跑一次新放行脚本即自动清理旧规则;Android 需卸载重装一次(旧 App 可先连新服务端验证再迁移);确认新服务正常后手动删除旧 exe。并行体验/副实例设 `LINNAS_NO_AUTOSTART=1` 跳过自启迁移与自愈,防止副实例改写正式实例的自启脚本。
- **实测**:`go test ./...`(含新增 autostart 迁移与 findAPK 新旧前缀用例)、`go vet ./...`、`go build` 全绿;Web 端 Vitest 29 单测 + `npm run build`(vue-tsc)通过;`gradlew :app:testDebugUnitTest :app:assembleDebug` 全绿。

### M24 存储空间重设计、播放器与移动端发布(2026-11-29,服务端 1.8.7 / Android 1.8.17)

- **修复**：目录选择器盘符对象渲染为 JSON/`[object Object]`(改 `FsDrive` 类型并按 `letter/freeMB` 渲染)；下拉框外层重复描边(存储/分享/搜索/用户管理)；总览容量三段顺序改为非存储库→存储库→可用，磁盘健康直接显示可用空间；存储趋势标签裁切与总览趋势图过扁。
- **存储空间重设计**：概览页改为「顶部横幅图片 + 存储库卡片」；支持选择服务器目录添加存储库、自定义显示库名(不改磁盘名)、移除存储库(仅取消注册)；容量进度与可用空间、文件数一目了然。
- **音乐播放器**：大唱片封面 + 居中曲目信息 + 格式/大小标签 + 大号播放键/上一首/下一首 + 音量区；右侧歌单同步拉通。
- **手机连接页**：右列新增连接提示卡片，消除右下空白与左右高度失衡。
- **发布链路**：Android 1.8.17(versionCode 26)；`release.ps1` 构建后自动写 `release/android-version.json`，服务端 `/api/app/version` 据此返回新版本；服务端构建加 `-H windowsgui`，双击 exe 不再出现 cmd 黑窗口。
- **Android 1.8.18（versionCode 27）**：上传记录与进度条修复；保险箱缩略图、页内上传/下载进度条，保险箱传输不再进入普通传输页/审计日志；每次 Android 更新递增 `versionCode` 并用 `release.ps1 -AndroidOnly` 发布 APK 与版本清单，确保 App 内「检查更新」可发现新版本。

### M25 保险箱静态加密、文件夹搜索与大文件上传修复(2026-11-29,服务端 1.9.0 / Android 1.8.19 / Web 1.2.0)

- **保险箱静态加密(阶段 A,对齐上游 1.9.0)**：新增 `.lvault` 容器(AES-256-GCM / 64KB 分块 / 512B 头 / AAD 块索引)、信封密钥(PBKDF2 KEK 包裹随机 VMK,每文件 CEK)、磁盘 token 文件名与加密显示名；上传/导入流式加密,下载/播放/缩略图按需解密并支持 Range。
- **迁移**：`POST /api/vault/migrate` 支持 dry-run 与逐文件迁移(写新容器→校验→删旧);Web/Android 均加入口;旧明文文件可读可迁移。
- **缩略图保密**：保险箱缩略图只在内存解密,不再落盘;普通缩略图改为按源文件哈希分目录,删除/移动/导入时清理,启动清理旧版平铺缓存与 30 天未访问缓存。
- **文件夹搜索**：`/api/search?type=file|dir|all`;Web 新增「文件夹」范围,「全部」文件+文件夹、目录优先,点击目录直接跳转。
- **大文件上传**：Android 对未知大小的 `content://` URI 使用 chunked 上传,修复 5GB 视频上传中止且不可见的问题。
- **实测**：`go test ./...`、`go vet ./...`、`npm run test`(42 用例)、`npm run build:embed`、`go build`、Android `:app:testDebugUnitTest :app:assembleDebug` 全绿。

### M26 保险箱旧数据接管、系统文件过滤与全端文件操作(2026-11-29,服务端 1.9.1 / Android 1.8.20 / Web 1.2.1)

- **旧保险箱自动接管**：启动时探测配置值、各库根、库上一级(盘符根)、DataDir 附近的 `.linNasVault`,按**数据量**选择真正装着旧数据的目录并写回配置(盘符根上的测试小容器不会再顶掉库内真实保险箱);解锁时若当前密钥解不开容器,在本机数据目录与各磁盘浅层寻找旧版 `vault.json`,用输入口令验证并接管(原配置备份 `vault.json.bak`),旧数据用原密码即可打开。
- **系统条目过滤**：浏览、索引、搜索、打包下载统一隐藏 `.linNasVault`、`$RECYCLE.BIN`、`System Volume Information`、`Recovery`、`pagefile.sys` 等系统文件与目录。
- **保险箱文件操作**：服务端新增 rename / move / copy / info / zip;目录改名自动重算内部 token,旧 v1 容器补写加密显示名,全程加密落盘。
- **Web 保险箱**：点击站内播放 / 看图(复用播放器与看图组件);菜单支持普通下载、打包下载、重命名、移动、复制、详情、删除;行拖拽到文件夹移动;存储库菜单新增「移入保险箱」。
- **Android 保险箱**：点击查看、普通下载 / ZIP 下载、重命名 / 移动 / 复制 / 详情 / 删除、长按拖拽到文件夹;普通文件菜单新增「移入保险箱」。
- **缩略图修复**：加密视频通过临时回环 HTTP(Range)喂给 ffmpeg,`moov` 在末尾也能抽帧,仍不落明文。
- **实测**：Go 单测(含新增系统过滤 / 旧目录接管 / 保险箱操作 / moov 末尾视频缩略图)、`npm run test`、`npm run build:embed`、Android gradle 构建。

### M27 合集 / 媒体库排除 UI / 搜索与播放器小窗优化(2026-11-29,服务端 1.10.0 / Web 1.3.0 / Android 1.8.21)

- **媒体库「合集」**：把任意文件 / 文件夹加入命名合集集中观看;按账号保存到 `DataDir/collections.json`,多设备同步、多用户隔离,任意登录角色(含 viewer)可管理自己的合集;解析合集媒体时绕过 MediaHide(显式选择优先)。服务端新增 `collections.go`(store + CRUD + 条目增删 + `collectionMedia`)与 `index.MediaUnderPaths`,路由 `/api/collections*`,权限守卫对齐 playback;新增 `collections_test.go`。Web 新增合集页(卡片列表 / 详情 / 类型切换 / 播放全部 / 条目管理)、`CollectionPickModal` 选择器、Pinia store 与路由侧栏;Android 新增 `CollectionsActivity`、`CollectionPicker`,入口在设置页与文件顶栏,行「更多」与批量操作均可加入合集。
- **「不在媒体库展示」全端 UI**：服务端 `MediaHide` 早已支持,补 Web / Android UI。Web BrowseView 行菜单切换 + 列表 / 网格 eye-off 徽标;Android 行「更多」与批量切换(仅管理员,与服务端权限一致)+ 列表 / 网格 eye-off 徽标,新增 `ic_eye_off` / `bg_badge`。
- **Web 搜索优化**：文件名结果列表 / 网格切换(`search.viewMode` 持久化)+ 缩略图展示,新增 `lib/searchView.ts` + 单测。
- **Web 播放器浮窗**：`player` store 新增 `floating` / `floatRect`,`PlayerModal` 支持拖动、缩放、记忆位置尺寸,双击恢复全屏;保留浏览器原生 PiP。
- **Android 画中画增强**：`PlayerActivity` 用真实视频宽高比构建 PiP 参数(夹紧到系统允许区间),Android 12+ 开启自动进入 / 无缝缩放;返回键播放中优先收进画中画小窗;Home 键自动进入小窗。
- **Android 弹窗滚动修复**：保险箱导入 / 信息等长列表弹窗内层 `ScrollView` 被外层 `Sheet` 拦截触摸,改用 `NestedScrollView` 修复不可滚动。
- **实测**：`go test ./...` / `go vet`、Vitest(含新增 mediaHide / searchView 用例)、`npm run build:embed`、`go build`、Android `:app:testDebugUnitTest :app:assembleDebug` 全绿。

### M28 阶段 B（P1）Web 交互 + 全文搜索 + 会话安全(2026-11-29,服务端 1.11.0 / Web 1.4.0 / Android 1.8.22)

- **B1 键盘与多选**：新增 `web/src/lib/hotkeys.ts`（`parseHotkey` / `matchesHotkey` / `isTypingTarget` / `createHotkeyDispatcher` / `useHotkeys`，符号键不强制 Shift，输入框内默认不拦截）；文件浏览改用光标 + 锚点，支持 ↑↓ / Home / End / PgUp / PgDn、Shift 扩选、空格预览、`u/n/r/v`、`Alt+←`，Ctrl / Shift 单击多选；保险箱支持 ↑↓ / Enter / 空格 / Delete / Backspace / `u/n/m/l/e/d` 与 `.is-cursor` 高亮；播放器新增 `j/l/k/f/p/n/b/[/]`；顶栏新增 `?` 快捷键帮助弹窗（含全部键位说明）；`LnModal` 统一 Enter 触发底栏主按钮、Esc 关闭；补 `hotkeys.test.ts` 6 例。
- **B2 FTS5**：新增 `server/content_fts.go`（`content_fts` 外部内容表 `content_rowid` + trigram 分词 + ai/ad/au 触发器，`initContentFTS` 幂等并在老库按 `user_version` / docsize 自动 rebuild）；`SearchContent` ≥3 字符走 `MATCH`、<3 字符回退 `LIKE`，JSON / 排序 / 限制语义不变；新增 `content_fts_test.go`。
- **B3 会话 token 哈希**：`sessions.json` 只落盘 SHA-256（`tokenHash`），内存以哈希为键；`Session.Token` 标 `json:"-"` 仅登录瞬时使用；旧明文格式由 `Session.UnmarshalJSON` 兼容并在启动时自动迁移。补 `TestSessionFileStoresHashOnly`。
- **B4 媒体分批渲染**：`MediaView` 每帧最多渲染 80 项（rAF 递增），`hits > 200` 时卡片启用 `content-visibility:auto` + `contain-intrinsic-size`。
- **回归修复**：`collections.go` 空合集的 `entries` 由 `null` 改为 `[]`（前端同时兜底），修复新建合集后整页空白与「加入合集」无反应；播放器浮窗持久化 rect 越界导致不可见——`player` store 新增 `clampFloatRect`，加载 / 切换浮窗 / 窗口 resize 时夹紧；保险箱面包屑 `goSeg` 统一去首尾斜杠；音乐页歌曲 `＋` 改为打开「加入歌单」选择器（可新建歌单并加入）；Android `PlayerActivity` 画中画关闭兜底（`pipCloseCheck`）与 `onNewIntent` → `switchMedia`，修复取消小窗后后台续播、新视频仍播旧片；Android 新建 / 编辑用户角色改为分段选择器。
- **实测**：`go vet ./...`、`go test -count=1 ./...`、`npm run test`（61 例）、`npm run build:embed`、`go build`、Android `:app:testDebugUnitTest :app:assembleDebug` 全绿，`release.ps1 -AndroidOnly` 产出 1.8.22 APK。

### M29 阶段 C（P2）服务端加固 + 阶段 D Android 小项(2026-11-29,服务端 1.12.0 / Web 1.4.4 / Android 1.8.23)

- **C1 稳定性**：`http.Server` 增加 `IdleTimeout: 120s`，托盘/普通退出统一 `shutdownHTTP`（30s `Shutdown`，超时 `Close`）；新增 `logrotate.go`（10MB×3）；`recoverPanic` 覆盖全部路由；`uploadSessionStore.cleanupIdle` 清理 24h 会话，`cleanOrphanParts` 清理 7 天前孤立 `.part`；`checkpointIndex` 执行 `wal_checkpoint(TRUNCATE)` + `PRAGMA optimize`。
- **C2 传输性能**：`ui_handler.go`（内容哈希 ETag / 304 / gzip / `Vary` / `nosniff` / 显式 MIME / assets immutable / index no-cache / SPA 回退）；`thumbsched.go`（并发 2、同 key 单飞、失败缓存 5 分钟）；`iolimit.go` 接入内容抽取、全量/增量索引、对账、巡检逐条目。
- **C3 安全与可观测**：`X-Request-ID` + 单行 JSON 访问日志（time/requestId/method/path/status/durMs/ip/user）；安全响应头；`lockouts.json` 持久化登录锁定并在启动恢复；`handleHealth` 增加 `checks{index,ffmpeg,content,io}`（`index.Ping`、`findFFmpeg`、写临时文件）。
- **C4 治理**：`routes.go` 的 `apiRoutes`（126 条，`accessPublic/accessUser/accessAdmin`）由 `api.go` 循环注册；`withToken` 使用 `publicPaths`；`route_test.go` 校验唯一性与白名单一致性。
- **阶段 D Android**：release `isShrinkResources`；`LinNasProApp` 提供 Coil `ImageLoader`（64MiB 磁盘缓存）；主列表文件菜单「移入保险箱」（确认 + 未解锁提示）；版本 1.8.23 / vc32。
- **修复**：播放器浮窗 `.pl__wrap--float` 的 `inset:auto !important` 覆盖内联 `left/top`，改为非 important 并显式 `right/bottom:auto`；音乐收藏图标 ★/☆ → ♥/♡；`app_update.go` 的 `releaseDir` 增加 exe 同级目录候选（按是否含 `android-version.json`/APK 选取），修复 exe 位于 `release/` 时 App 内更新 404；保险箱面包屑识别不到箱内文件夹（`/v${path}` 把一级文件夹 `a` 拼成 `/va`）——新增 `web/src/lib/vaultPath.ts` 统一 `/v/...` 与相对路径互转，附 6 例 Vitest。
- **Web 1.4.4 体验**：浏览页多选拖拽改为整批移动；新增 `lib/naturalSort.ts`（数字自然序）并用于合集媒体列表与播放器「选集」；合集详情加「从存储库添加」（新组件 `LibraryPickModal`，可勾选文件 / 文件夹）；文件 / 文件夹行菜单加「分享」并复用新组件 `ShareCreateModal`，分享页新建改用同一选择器（支持单选文件）；手机连接页用 subgrid 让右列热点 / 提示卡片与左列按行等高。
- **设备页（Web 1.4.4）**：`devices.go` 增加设备元数据持久化（`DataDir/devices.json`，别名 / 黑名单，重启不丢）、`/api/devices/update`、`/api/devices/kick`（按 IP 吊销会话），`recordDevice` 对被禁止设备直接 403；`DevicesView` 新增统计卡、搜索与在线 / App / 浏览器 / 已禁止筛选、改名 / 禁止 / 踢下线操作，30 秒静默刷新在线状态。
- **实测**：`go vet ./...`、`go test -count=1 ./...` 全绿（新增 logrotate / lockout / housekeeping / api hardening / ui handler / thumb scheduler / io limit / routes 测试）；`npm run build:embed`；Android 单测 + `assembleDebug` + `release.ps1 -AndroidOnly` 产出 1.8.23 APK。

### M30 存储空间页完善(2026-11-29,Web 1.5.0;服务端 1.12.1 兼容增强)

- **统一交互**：7 个页签共用工具栏（存储库筛选 / 刷新 / 导出 CSV）；筛选、趋势周期与指标、大文件与重复扫描参数写入 `localStorage`，重新进入沿用上次选择；加载态改骨架屏，空态统一。
- **概览**：库卡展示名称 / 路径、使用率条、已用 / 总量、文件数、运行 / 只读状态，浏览 / 设置 / 移除收进 `···` 菜单；添加库卡片与库卡同高；磁盘健康摘要最多 2 行。
- **趋势**：新增 `charts.ts:multiAreaChart` 多序列面积图（按库分色、图例、悬停显示日期与数值、容量 / 文件数切换），补 4 例 Vitest。
- **大文件**：服务端 `handleStorageLarge` 支持 `kind / minSizeMB / sort=size|time|name / order / offset`，响应增加筛选后的 `total / totalSize`；前端支持筛选、排序、分页、勾选批量「移入回收站」（二次确认弹窗）；
- **重复文件**：扫描请求支持 `exclude` 目录前缀（SQL `path NOT LIKE` 过滤），前端支持最小大小 / 排除目录、进度百分比、组内标记「保留」、一键勾选其余与批量清理确认；显示修改时间与完整路径。
- **巡检 / 自动整理**：巡检结果支持定位到文件浏览或下载，并展示最近巡检历史；自动整理支持规则「试运行」命中数、全部规则启用 / 停用、作业分页与逐条撤销确认；表格在 <760px 自动转卡片。
- **验证**：Vitest 78 例、`npm run build`、`go test ./...`、`npm run build:embed`、`go build` 全绿。
- **传输性能(同日)**：服务端上传分片 5 MiB → 8 MiB（`chunkSize`,旧客户端仍兼容），分片落盘使用 256 KiB 复用缓冲；Android 上传后备分片同步为 8 MiB；离线下载队列改为 2 路并行、读写缓冲 256 KiB → 1 MiB；≥64 MiB 且无历史进度的单文件按 3 段 Range 并行下载（定位写同一 `.part`,失败/取消清理半成品）。`go test ./...`、`:app:testDebugUnitTest`（105 例）与 `:app:assembleDebug` 通过。
- **转码拖动(同日)**：转码流改为「逻辑时间 = 起转点 + 播放器位置」；超出缓冲的 seek 用 `?t=` 重新起转，`/api/info` 提供真实时长，进度条/续播/跨设备进度均按完整时间轴。`:app:assembleDebug` 通过。
- **转码加速(同日)**：服务端启动后异步探测 `h264_nvenc` / `h264_qsv` / `h264_amf`（各用 testsrc 实际编码 3 帧验证），选中后替代 libx264；转码前用 ffprobe 检查 `pix_fmt`，仅 8-bit 4:2:0 使用硬件编码，10/12-bit 或 4:2:2/4:4:4 自动回退；管道输出改 256 KiB 缓冲；`LINNAS_TRANSCODE_ENCODER` 可强制指定。新增 `transcode_test.go`。
- **播放性能(同日)**：Android 播放器接入 512 MB LRU 磁盘缓存（`CacheDataSource` + `SimpleCache`,缓存键剔除 token）、`setEnableDecoderFallback(true)`、`DefaultLoadControl` 15s/45s、HTTP 超时 15s/30s；跨设备续播 seek 移到播放器创建之后。`:app:testDebugUnitTest`（105 例）与 `:app:assembleDebug` 通过。
- **修复补丁(同日)**：磁盘健康 `?lib=added` 404（服务端兼容别名，前端改传 `libs`）；重复文件前端按服务端 `files` 字段渲染并补文件名 / 路径 / 所属库 / 定位；巡检启动同时接受查询串与 JSON 体，状态与历史增加 `baseline` 基线计数；自动整理作业键改为 `items`，规则保存 / 启停 / 执行 / 删除改用单条 POST/PUT/DELETE 与 `ruleId`；概览补空间构成 / 运行概况 / 最近活动 / 告警，趋势补统计卡与各库占用表。新增 `patrol_test.go:TestPatrolStartAcceptsJSONBody`。

### M31 传输/播放性能收尾与 Android 对齐服务端(2026-11-29,服务端 1.12.2 / Android 1.8.24)

- **上传**：分片 8 MiB → 16 MiB（客户端读取服务端 `chunkSize`，旧版兼容）；会话常驻 `.part` 文件句柄，分片间不再反复 open/seek/close，落盘使用 256 KiB `sync.Pool` 缓冲；Android 队列在文件之间最多 3 路并行（单文件分片仍串行以支持续传）。
- **下载**：离线多段下载加入分段重试（最多 2 次、间隔 600ms）与完成位图，结束后校验总长度，失败删除半成品。
- **转码 / 播放**：转码 seek 片段也写入磁盘缓存；播放器三级兜底（原地重试 → 本地缓存转在线 → 强制转码）；ExoPlayer 开启解码器回退与 512 MB LRU 磁盘缓存。
- **索引 / Web**：SQLite 补 `size`、`(lib_id,size)`、`(lib_id,mod_time)` 索引；文件浏览长列表按 200 项分批渲染、滚动到底自动追加。
- **Android 对齐**：独立设备管理页（改名 / 禁止 / 踢下线 / 清空记录）、告警中心、存储分析只读页、正文内容搜索、服务端同步「继续观看」、维护页正文索引统计、缩略图类型占位。
- **验证**：`go vet ./...`、`go test ./...`；`npm run test`（78 例）、`npm run build`、`npm run build:embed`；`:app:testDebugUnitTest`（105 例）、`:app:assembleDebug`；`release.ps1 -AndroidOnly` 产出 1.8.24 APK 与 `android-version.json`。

### M32 上传/备份/设备管理修复(2026-11-29,服务端 1.12.3 / Android 1.8.25)

- **传输页**：上传 / 缓存 / 下载卡片的速度改为左下角独立文案，状态行只保留「上传中 42%」；Android 文件间并行上传 3 → 4 路，OkHttp 每主机连接上限放宽到 8。
- **多选上传**：`GetMultipleContents` 改为 `OpenMultipleDocuments`（ACTION_OPEN_DOCUMENT），一次可选多个文件，并尝试持久化读取权限。
- **备份偏好**：新增 `GET/POST /api/backup/prefs` 与 `DataDir/backup_prefs.json`，按账号保存备份目录、指纹集合与 MediaStore 游标；Android 启动、Worker 与保存设置时双向同步，重装后目录不退回默认、指纹不丢。上传前再按目标目录同名同大小文件兜底去重。
- **设备去重**：Android 请求带 `X-Device-Id`（ANDROID_ID + 包名 SHA-256 前 16 位）与 `X-Device-Name`；服务端优先按设备 ID 归并，旧客户端则用去掉 App 版本号的规范 UA，并把旧 ID 的别名 / 禁止状态迁到新 ID。
- **验证**：`go vet ./...`、`go test ./...`；`:app:testDebugUnitTest`、`:app:assembleDebug`；`release.ps1` 产出服务端 1.12.3 与 Android 1.8.25 APK / `android-version.json`。

### M33 传输限速与批量选择(2026-11-30,Android 1.8.26)

- **传输不限速 + 可选上传限速**：上传、下载默认都不设速率上限；设置页新增「传输 → 上传限速」，开关 + 具体 KB/s，开启后 `UploadService.limitBytesPerSec()` 生效，`LinNasClient.upload` 按累计发送量把 16 MiB 分片再切成按速率计算的小片并 sleep 补齐，关闭即恢复满速。
- **保险箱导入多选**：手机侧 `OpenMultipleDocuments`；存储库侧目录浏览器内逐个勾选，点「导入所选」一次 `client.vaultImport(token, vps, vaultPath)` 移入多个。
- **长按批量选择**：长按文件进入选择模式，单击勾选/取消，底部 `batchBar` 提供已选数、全选、操作、取消；「更多 → 批量选择…」移除；批量操作新增「移入保险箱」。
- **验证**：`:app:testDebugUnitTest`、`:app:assembleDebug`；`release.ps1 -AndroidOnly` 产出 1.8.26 APK 与 `android-version.json`；服务端 1.12.3 不变。

### M34 对话空间来源端与设备归并(2026-11-30,服务端 1.12.4 / Web 1.5.1 / Android 1.8.27)

- **对话空间来源端**：`space_messages` 新增 `device_id / device_name / platform`(旧库自动 `ALTER TABLE`)，发送时由 `X-Device-Id / X-Device-Name` 与 UA 推导来源端；Web / Android 按本机设备 ID 判断左右分栏，气泡下方显示「PC · Chrome · Windows」「Android · RMX5010」来源标签。
- **对话空间样式**：Web 重写气泡分组(自己主题色靠右、对端中性色靠左、尖角、来源胶囊、聊天区底色)；Android 对应改造气泡圆角、文字对比色、来源胶囊与附件配色。
- **设备归并**：`deviceIdentity` 无 `X-Device-Id` 时改为按 IP 归并；新增 `resolveLocked` 把无 ID 请求并入同 IP 唯一一条已上报记录，并在 ID 出现时吸收 IP 记录及其别名/禁止状态。同一手机上的 App / 浏览器 / 播放器 / 下载器 / 缩略图不再各算一台。
- **Android 设备身份补齐**：`TransferHttp`、系统 `DownloadManager`、ExoPlayer `DefaultHttpDataSource`、Coil 图片加载器统一携带 `X-Device-Id / X-Device-Name / User-Agent`。
- **设备页在线状态**：Android 设备列表用「● 在线」绿点加文字展示，离线显示最近活跃时间。
- **上传限速即时生效**：上传循环每片通过 `rateLimit` 回调重读设置；并行文件按活跃任务数分摊总速率；PhotoBackup 同样受该限速约束。
- **验证**：`go vet ./...`、`go test ./...`；`npm run test`、`npm run build`；`:app:testDebugUnitTest`、`:app:assembleDebug`；`release.ps1` 产出服务端 1.12.4 与 Android 1.8.27 APK / `android-version.json`。

### M35 对话空间按设备命名 + Android 左右分栏修复(2026-11-30,服务端 1.12.5 / Android 1.8.28)

- **来源名称取设备别名**：`deviceRegistry.displayNameFor(did)` 按「别名 > 上报名」返回展示名；`applySpaceAliases` 在 `GET /api/space/messages` 与发送响应里覆盖消息的来源名称。设备管理改名后，历史消息与来源标签立即显示新名称。
- **Android 解析修复**：`LinNasClient.toSpaceMessage()` 补上 `deviceId / deviceName / platform`，本机消息按 `Prefs.deviceId()` 正确靠右，对端消息靠左；来源标签不再一律显示「其他」。
- **验证**：`go vet ./...`、`go test ./...`(新增 `TestDeviceRegistryDisplayNameFor`)；`:app:testDebugUnitTest`、`:app:assembleDebug`；`release.ps1 -AndroidOnly` 产出 1.8.28 APK 与 `android-version.json`。

### M36 Web 登录持久化 + 保险箱导入/多选/自动加密 + 进度持久化(2026-11-30,服务端 1.12.6 / Android 1.8.29)

- **Web 登录持久化**：`config_store.go` 默认 `IdleLockMinutes` 改为 10080(7 天)，加载时把旧默认 30 自动迁移并写回；`security.go` 缺省回退与 `settings.go` 上限同步调整；Web `auth.ts` / `SettingsModal.vue` 默认值改为 10080。
- **保险箱会话**：`vaultSessionTTL` 2h → 24h，`vaultAuthed` / `vaultKeyForToken` 滑动续期；Android `VaultSession` 去掉 5 分钟窗口，改为「进程存活 + 未登出 + 未升级」即保持解锁；`LinNasApp` 检测 versionCode 变化后清会话，`doLogout` 清会话与已存密码。
- **锁定态不挡操作**：`VaultActivity.withVaultToken` 与 `MainActivity.withVaultToken` 用 `BiometricGate` 保存的密码静默解锁，失败/未保存才弹一次密码框，成功后继续原动作。
- **导入语义/速度**：`handleVaultImport` 去掉父目录链(`relDir`)，支持目录与多选；Android 走 `async=true`，服务端 `vault_task.go` 后台队列先 `vaultMovePlainIntoVault` 快速搬入(同盘 rename、跨盘带进度复制)，随后 `vaultAutoEncryptPass` 自动改写为 `.lvault`；删除 Android「加密现有文件」入口与 `vaultMigrate` 客户端调用。
- **任务持久化**：新增 `vaultTaskManager`(DataDir/vault_tasks.json)，导入/导出任务记录条目、字节进度、状态与错误，服务重启后 running 回落 pending 续跑；新增 `GET /api/vault/tasks`、`GET /api/vault/task?id=`；Android `watchVaultTask` 轮询显示进度，重进页面 `syncActiveVaultTasks` 继续显示。
- **保险箱多选**：Android 长按进入多选(移除长按拖拽)，批量删除/导出/打包下载/下载/移动；导入支持长按文件夹或「当前文件夹」整体导入；文件页「移入保险箱」先选保险箱目录(`showVaultTargetPicker`)。
- **进度展示与持久化**：新增 `TransferFormat` 统一「5.0 MB / 100.0 MB · 42%」文案；下载列表追加已传/总量；`UploadService` 任务落盘(`upload_tasks_v1`)并在启动时恢复为「已暂停」，可继续续传。
- **验证**：`go vet ./...`、`go test ./...`(新增 `TestLoadConfigMigratesLegacyIdleLock`、`TestVaultImportAsyncMovesThenEncrypts`、`TestVaultAutoEncryptPlaintext`、`TestVaultSessionSlidingRenewal`)；`npm run test`、`npm run build`；`:app:testDebugUnitTest`、`:app:assembleDebug`；`release.ps1 -Overwrite` 产出服务端 1.12.6 与 Android 1.8.29 APK / `android-version.json`。

### M45 通知中心 + 首次启动向导 + 正文索引自愈(2026-11-30,服务端 1.15.3 / Web 1.8.2 / Android 1.8.37)

- **通知中心**:新增 `GET /api/notifications`,聚合 alerts(磁盘/空间)、正文索引错误与队列、异地备份健康、进行中的上传会话;Web 顶栏铃铛面板按级别排序、可全部已读、点击跳转。
- **首次启动向导**:`authStore.EnsureDefaultAdmin` 在无用户且无全局口令时创建 admin/admin 并带 `mustChangePassword`;登录/`/api/auth/me` 回传标记,Web 自动弹改密并引导 `/setup` 三步(选库 / 设账号 / 连手机);新增 `GET /api/setup/status`(公开)与 `POST /api/setup/complete`(管理员),`DataDir/setup.json` 记录完成状态。
- **正文索引修复**:`Index.execFTSWrite` 对 `malformed` 走 `repairContentFTS`(按 content 重建)后重试,`SQLITE_BUSY` 退避重试;`SearchContent` 同样自愈;抽取文本统一 `ToValidUTF8`,片段匹配改 ASCII 折叠避免越界。
- **Android 隔离**:`FavoritesStore` 增加 `vault` 作用域(`favorites_vault` / `recent_vault`);保险箱新增「收藏与最近」入口与 ⋮ 收藏;普通界面过滤非 `/libN` 数据。
- 验证:Go 新增默认管理员/向导/通知/索引自愈用例,Android `FavoritesScopeTest`;三端测试与构建通过,产物已生成。

### M44 Android 设置重构与体验优化(2026-11-30,服务端 1.15.2 / Android 1.8.36)

- **设置页二级页**:首页只保留 4 个分类入口(连接与账号 / 内容与服务 / 管理与维护 / 传输与外观)与「关于」,各分类展开为独立页面,顶部「← 返回设置」;首屏不再堆满低频入口。
- **入口归位**:对话空间后台通知移入「对话空间 → 管理」;「添加存储库」移入「存储库管理」右上角;存储库每行显示已用/总量与容量进度条。
- **操作日志**:改为概览卡(记录数 / 失败数 / 涉及用户 / 最近一条)+ 按日期分组 + 全部/失败/登录/文件/管理筛选,点击查看详情。
- **更多菜单**:上传 / 设置页右上角不再显示新建文件夹与类型 / 大小 / 时间筛选。
- **不弹 cmd**:补齐 ffprobe 探测与视频保险箱缩略图子进程的 `HideWindow`,服务端 exe 仍按 Windows GUI 子系统构建。

### M43 相册备份去重 + 重复文件清理改进(2026-11-30,服务端 1.15.1 / Web 1.8.1 / Android 1.8.35)

- **备份去重**:新增 `POST /api/backup/exists {dir, items:[{name,size}]}`,由索引查询备份目录(含任意子目录)中同名同大小的文件;Android `PhotoBackupWorker` 在根层未命中时批量调用(每批 ≤200),命中即跳过,解决照片整理进子目录后被重复备份。
- **重复文件保留规则**:Web 默认保留路径更长(层级更深)的文件(`lib/dupSelection.ts`),例如保留 `t/backup/other/1.jpg`;新增「一键勾选 / 取消全选」,清理失败时提示首个错误原因。
- **删除健壮性**:`/api/delete` 对已不存在的文件视为成功(幂等);`moveToTrash` 在 Windows 短暂占用时重试;避免陈旧扫描结果导致批量清理中断。
- 验证:新增 `TestFindBackupMatchesSearchesSubdirs` 与 `dupSelection.test.ts`(5 例);`go test ./...`、`go vet ./...`、Web Vitest 145 例与构建、Android 单测与 `assembleDebug` 通过;生成服务端 exe 与 Android 1.8.35(vc44)更新产物。

### M42 Android 系统分享面板接入(2026-11-30,Android 1.8.34)

- 新增 exported `ShareReceiverActivity`,声明 `ACTION_SEND` / `ACTION_SEND_MULTIPLE`(`*/*`、`text/plain`),解析 `EXTRA_STREAM` / `ClipData` / `EXTRA_TEXT`,兼容单文件、多文件、图文混发与纯文字。
- 文件目标:「发送到对话空间」走分块上传后合并为一条消息;「上传到存储库」复用 `UploadService` 入队到最近目录(否则首个可写库根)。纯文字只发对话空间;未登录提示跳转登录。
- 未知大小文件先查文件描述符,仍未知则落缓存后上传,结束清理;`Sheet` 增加 `onDismiss`,返回键 / 点外部也能结束分享页。
- 验证:新增 `ShareIntakeTest`(9 项),Android 单测与 `assembleDebug` 通过;`release.ps1 -AndroidOnly` 产出 1.8.34(vc43)APK、SHA-256 与 `android-version.json`。

### M41 文件分享、后台通知与存储页补全(2026-11-30,服务端 1.15.0 / Web 1.8.0 / Android 1.8.33)

- **分享到对话空间**:新增 `POST /api/space/share {vpath}` 与 `space_attachments.vpath`;存储库文件以链接形式发送,不复制、不占配额,保险箱 / 回收站拒绝;删除消息不删源文件。Web 行菜单与 Android 长按菜单接入。
- **Android 后台通知**:WorkManager 15 分钟周期检查未读,按已通知游标增量拉取、过滤本机消息、聚合通知;设置开关 + Android 13 权限;首次绑定从当前已读位置开始,避免历史消息轰炸。
- **存储空间页**:类型下钻(预设大文件筛选)、容量增长预测与预计写满日期、建议操作卡、库健康徽标 / 剩余空间 / 索引时间,以及各页签骨架与空态。
- **验证**:服务端全量测试与 vet、Web 140 例 Vitest、`npm run build` / `build:embed`、Android 单测与 `assembleDebug`、`release.ps1 -AndroidOnly` 均通过。

### M40 对话空间 P1 与搜索增强(2026-11-30,服务端 1.14.0 / Web 1.7.0 / Android 1.8.32)

- **对话空间**：`space_messages` 增加 `reply_to` / `reply_sender` / `reply_text`，发送时可引用同账号消息（跨账号或不存在返回 400）；`GET /api/space/messages?q=` 按正文与附件名搜索，最多 100 条；新增 SSE `GET /api/space/events`，按账号广播 message / delete 并支持 catchup；Web / Android 优先 SSE、断线回退 10 秒轮询；两端补齐消息搜索、引用回复、失败重试与音视频站内播放。
- **搜索增强**：`content.go` 接入纯 Go PDF 解析（`github.com/ledongthuc/pdf`），PDF 单独放宽到 32MB / 10 秒超时，进入既有 FTS/LIKE 内容索引；`/api/search` 支持 `sort` / `order`（先取 500 条再排序截断）；Web 增加名称排序、最近搜索与「仅 PDF」筛选。
- **兼容**：消息接口新增字段均为可选；SSE 不可用时轮询行为保持；旧客户端无需改动即可继续收发。
- **验证**：`go test ./...`、`go vet ./...`、Web 108 例 Vitest、`npm run build` / `build:embed`、Android 单测与 `assembleDebug`、`release.ps1 -AndroidOnly` 均通过。

### M39.1 备份健康检查与完成通知(2026-11-30,服务端 1.13.1 / Web 1.6.1)

- **健康检查**：`backupAlerts` 增加 stale 判定——启用且有目标时,最近成功超过 `max(2 × 间隔, 48h)` 生成 warn 告警;最近一次失败仍优先生成失败告警并附带最近尝试时间。
- **完成通知**：成功 1 小时内生成 info 告警(告警中心可读),之后自动恢复;状态接口新增 `health`、`lastSuccessAt`、`staleAfterHours`,Web 设置展示健康状态与最近成功时间。
- **验证**：`backup_test.go` 覆盖失败 / 成功通知 / stale 三种告警;Go 全量测试、Web 95 例与构建通过,内嵌 UI 已重建。

### M39 自动异地备份(2026-11-30,服务端 1.13.0 / Web 1.6.0)

- **备份引擎**：`server/backup.go` 按状态清单收集应用数据，SQLite 经 `VACUUM INTO` 生成一致快照，打成 tar.gz 后按固定头 + 分块 AES-256-GCM 写入目标目录；无口令时写未加密归档。归档先写 `.part` 再原子改名，失败清理半成品。
- **调度与轮换**：服务端每 5 分钟检查一次，启用且到达间隔（默认 24 小时）时自动执行；失败后 30 分钟再试。按保留份数（默认 7）删除最旧归档，历史记录写入 `backup_history.json`。
- **告警与接口**：新增 `GET /api/system/backup/status`、`POST /api/system/backup/run`、`POST /api/system/backup/verify`（仅管理员）；失败或缺少目标目录进入总览告警。Web 设置新增「异地备份」页签，支持目标目录（绝对路径 / UNC）、间隔、保留份数、加密口令、立即备份与恢复演练。
- **离线恢复**：`-restore-backup` 命令解密并校验归档后解压到新目录（不会覆盖运行中的数据目录），校验失败自动清理。
- **验证**：新增 `backup_test.go` 覆盖加解密往返、错误口令、保留轮换、目标目录校验、告警与恢复；`go test ./... -count=1`、`go vet ./...`、Web 95 例 Vitest、`npm run build` / `build:embed` 通过，`go build` 已内嵌新 UI。范围与安全说明见 [DATA_BACKUP.md](DATA_BACKUP.md)。

### M38 对话空间备份、按设备未读与容量治理(2026-11-30,服务端 1.12.6 / Web 1.5.1 / Android 1.8.31)

- **备份恢复**：`scripts/linnas-state.ps1` 状态清单补入 `space.db`、`space.db-wal`、`space.db-shm` 与 `space/files/**`；备份 / 恢复自测覆盖数据库、WAL/SHM 和嵌套附件，`DATA_BACKUP.md` 同步说明。媒体文件与保险箱实际文件仍需单独备份。
- **按设备未读**：`space.db` 持久化每个账号、每台设备的最后已读 `seq`；新增 `GET /api/space/status`（最新游标 / 已读游标 / 未读数 / 消息数 / 附件占用与策略）和 `POST /api/space/read`。已读游标单调递增且夹紧到当前最新消息，发送消息时发送设备在同一事务内自动已读。Web 侧栏与移动抽屉显示 99+ 角标、前台每 10 秒刷新；Android 设置入口显示角标，复用现有前台轮询并按 10 秒节流。
- **配额与上传防线**：新增 `spaceQuotaMB`（默认 10240 MiB / 账号）、`spaceMaxFileMB`（默认 5120 MiB / 文件）与 `spaceRetentionDays`（默认 0，不自动删除历史）。初始化、每个分块写入与完成阶段都检查限制；并发上传预留声明大小，未知大小上传按已接收字节计入，不能绕过配额。
- **清理与设置**：新增 `POST /api/space/cleanup`，可仅执行保留期清理，或经确认永久清空当前账号的消息、附件及未关联上传；清理不进普通回收站，账号之间互不影响。后台保留期任务可覆盖所有账号。Web 设置新增「对话空间」页签，展示占用并允许管理员调整策略；Android 对话页新增「管理」，展示用量 / 策略并在二次确认后清理。
- **兼容与验证**：原有消息与附件 API 保持可用，服务端 1.12.6、Web 1.5.1 不升版；Android 升至 1.8.31（versionCode 40）。备份恢复脚本、`go test ./... -count=1`、`go vet ./...`、Web 95 例 Vitest、`npm run build` / `build:embed`、Android 单测与 `assembleDebug` 均通过；`go build` 已内嵌新 UI，`release.ps1 -AndroidOnly` 产出 1.8.31 APK、SHA-256 与 `android-version.json`。

### M37.1 保险箱长文件名加密修复(2026-11-30,服务端 1.12.6)

- **原因**：`.lvault` 头部区固定 512 字节(可用 496)，而显示名以 hex 密文存进 header(长度约为名字节数的两倍)，较长的中文/日文文件名会超出上限；`writeEncryptedStreamNamed` 在写完整个文件、回填头部时才报「容器头过大」，`vaultAutoEncryptPass` 每轮重试都失败，导入后的文件一直停在明文。
- **修复**：`lvaultHeaderReserve` 512 → 2048；`writeLvaultHeaderFixed` 增加 reserve 参数，旧 512 容器原地改名时按读到的 `dataStart` 写回，放不下则退回整文件重写；加密前按最坏 PlainSize 预检头部大小，避免为超长名字白跑一次全量加密。新增 `TestVaultLongDisplayNameContainer`、`TestVaultRenameFallbackWhenHeaderTooLarge`。
- **已有数据**：重启并解锁保险箱后，自动加密会把遗留的明文文件改写为容器，无需重新导入；旧容器保持可读。
- **残片防护**：`scanVaultMigration` 对扩展名为 `.lvault` 但 magic 无效的截断容器直接跳过并记日志。旧版导入被中断时头部(含包裹密钥)从未写入，这类残片若被当明文重加密，会得到一个显示名为 `token.lvault`、内容无法解密的垃圾容器，还会删掉唯一残片；实际案例中 `SP/movies/sp/jr` 就因此出现了一个 2.6 GB 假容器，源 mp4 仍在 `I:\NAS\movies\sp\jr`。新增 `TestVaultMigrationSkipsTruncatedContainer`。

### M37 保险箱下载保存到用户下载目录(2026-11-30,Android 1.8.30)

- **下载位置修复**：新增 `DownloadSaver`，保险箱的单文件下载、批量下载、打包下载与「⋯ → 下载」统一保存到「设置里选的下载文件夹(SAF)」；未选择时保存到系统「下载/LinNasPro」(Android 10+ 走 MediaStore，Android 9 及以下有存储权限时写公共下载目录、否则退回 App 外部下载目录并在提示里写明位置)。
- **原因**：此前保险箱下载写入 `getExternalFilesDir/Download`(App 私有目录)，文件管理器看不到，用户不知道文件去了哪儿。
- **删除文案**：保险箱单个/批量删除确认框明确「保险箱内容直接永久删除，不会进入回收站」(服务端 `handleVaultDelete` 走 `os.RemoveAll`)。
- **验证**：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`；`release.ps1 -AndroidOnly` 产出 1.8.30 APK(vc39)与 `android-version.json`。
> **已完成（2026-12-19，服务端 2.0.4 / Web 2.5.65 / Android 2.4.91 vc302 发版）：触摸目标命中区扩大 + e2e 收尾修复**：按 WEB_UI_AUDIT_2026-12-18 §三#6 扩大 Web 触摸目标命中区（`.combo__back/.combo__more/.combo__seg button`、`.med__seg/.med__hoverctl/.med__imgtools/.med__sub-delay-btns/.med__rate-menu/.med__listnew/.mgroup__chip/.mcard__folder/.mcard__dl/.mcard__info/.mgroup__open/.med__barop/.media__back/.nowbar__btn` 等 `::after{inset:-8px}` 命中区，桌面≥36px / 移动≥44px，优先 persistent 筛选与视图切换按钮）；新增 Web `storageHitArea.test.ts`（hitSize 36/44 桌面/移动）与 Android `TouchTargetGuardTest.kt` + `touch-target-baseline.txt`；修复 `combo-drill-rows.spec.ts` 两行溢出（l2 `.combo__cat`/`.combo__seg button` 高 30px，`::after` 改 `inset:-3px -8px` 垂直不再溢出）与 e2e 用例同步。Web e2e 全绿（combo-drill-rows 3 / media 组 16 / browse 21 / combo 20 / qa-independent-fixes 7 / overview+devices+pair+remote+search+settings+storage+tasks+vault 60 / 门禁组 90 / 收尾组 54 = 271+ 例）、Vitest 115 文件 / 845 例全绿、`npm run build` + `build:embed` 通过；`go test ./...` 全绿、`go vet` 通过；2.0.4 exe 按最终 UI 重建（PE GUI Subsystem=2）。三端版本递增（2.0.4 / 2.5.65 / 2.4.91 vc302）并重新打包 exe + APK。
> **已完成（2026-12-18，服务端 2.0.3 / Web 2.5.64 / Android 2.4.90 vc301，同版合并发版）：视频画质增强 T08/T09 剩余部分 + 高级滤镜 + Web 媒体库播放器画质/滤镜 + Android 播放器滤镜 + 字幕重叠归一化**：服务端滤镜白名单新增 `hue`/`vignette`，`profiles.json` v3 新增 `preset-cool/sunset/dream/noir/vintage` 5 个高级预设档；`subtitle.go` 新增 `normalizeVTT`（整数毫秒时间轴，同轨重叠 cue 合并多行 / 部分重叠切开），`/api/subtitle/content` 全部输出归一化 VTT，修复 Android/Web 默认双语字幕同轨重叠。Web：档位记忆（`safeStorage` + `linnas.quality.lastProfile`）、弱网仅建议（`networkQuality.ts` + `NetworkSuggestBanner.vue`）、深链 `?profile=`（`applyDeepLinkProfile`）、媒体库内联播放器接入画质/滤镜（`useMediaQuality.ts`、`MediaQualityControl.vue`、`useMediaFilters.ts`）、`FilterPanel` 新增色相/暗角与高级预设。Android：`player/QualityFilters.kt`（12 预设 + 区间 + `/api/quality/filters/apply`）、`ui/player/PlayerFilters.kt` 滤镜面板接入竖/横屏播放器、`QualityMenu` 深链与弱网建议、`PlayerController` 滤镜应用流程（≤1150 行）。新增 `QualityFiltersTest` 24 例、`quality.test.ts`、`networkQuality.test.ts`、`safeStorageGuard.test.ts`；go test 全绿、Web Vitest 108 文件 / 815 例、Android `:app:testDebugUnitTest` 全绿（含守卫）；2.0.3 exe 已按最终 UI 重建（PE GUI）。
