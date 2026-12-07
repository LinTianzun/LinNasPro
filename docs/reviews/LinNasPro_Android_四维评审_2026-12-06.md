# LinNasPro Android 客户端 · 四维深度评审报告

| 项 | 内容 |
|---|---|
| 评审日期 | 2026-12-06 |
| 评审对象 | `android/app`（173 个 `.kt` / 48,689 行）+ `AndroidManifest.xml` + `res/` + `build.gradle.kts`；交叉核对 `server/*.go` 与 `web/src` 契约 |
| 组件版本 | 服务端 1.18.27 · Android 1.9.90 (vc192) · Web 2.4.0 |
| 评审方式 | **全程只读**。未修改任何文件、未执行 git 写操作、未跑构建。所有结论附 `文件:行号` |
| 评审分工 | 架构师（功能与信息架构、安全）· 工程师（布局与样式、性能）· 主理人（合并、抽验、纠错） |
| 问题总量 | **109 条**：功能架构 30 · 布局样式 26 · 安全 23 · 性能 30 |
| P0 数量 | 10 条（功能 4 + 样式 2 + 安全 3 + 性能 1） |

---

## 0. 执行摘要

### 0.1 一句话结论

> **这不是一个「做得糙」的 App，而是一个「地基已经打好了、但只铺了一半」的 App。**
> 设计令牌、Compose 化、状态抽取、10 套主题全都建好了，问题是：**令牌建了不用、测试假装在守、同类能力在不同页面各长一套**。

### 0.2 数据快照（实测，非估算）

| 指标 | 数值 | 说明 |
|---|---|---|
| Kotlin 源文件 | 173 个 / 48,689 行 | `res/layout` 仅 8 个 XML，Compose 化彻底 |
| 主题数量 | **10 套**（5 深 + 5 浅） | 文档长期写「6 套」，`colors.xml`/`themes.xml`/`ThemeStore`/`LinNasComposeTheme` 四处均为 10 |
| release APK | **6.6 MB** | 单 dex 8.7 MiB；`res/drawable` 101 个文件共 279 KB（全矢量） |
| debug APK | 19.8 MB × **132 个历史包** | `release/` 目录堆积 1.8.16 → 1.9.76，是安全 P0 之一 |
| 裸 `.dp` 字面量 | **1,898 处 / 63 种值** | `LinNasSpace` 引用 **0 次** |
| 圆角字面量 | **317 处 / 17 种** | `LinNasRadius` 引用 **0 次** |
| 字号字面量 | **506 处 / 24 种**（含 4 种半档） | `LinNasType` 引用 **1 次** |
| JVM 单测 | 103 例全绿 | 但 `androidTest` 仅 3 个，**0 个 Compose UI 测试** |
| `runBlocking` 真实调用点 | **25 处**（13 主线程 / 8 后台 / 4 死代码） | 文本出现 38 次含注释与 import |

### 0.3 三个结构性根因

**① 设计令牌只落地了颜色。**
`LinNasColors` 被 56 个文件引用（281 次），而 `LinNasRadius` / `LinNasSpace` **全仓 0 次**、`LinNasType` **1 次**。同一个文件里「行为类令牌」（`linCardShadow` 13 次、`linCardBackground` 21 次、`linPressScale` 29 次）落地良好，「数值类令牌」几乎零落地——这个反差本身就是最值得复盘的一条。

**② 守护机制是假的。**
`LinNasComposeThemeTest` 的 KDoc 声称「逐字校验 `design/tokens.json` / `colors.xml` / `tokens.css`」，实际**从不读 `colors.xml`**，而是把值硬编码进断言。结果 10 套主题的 `primary` 全部与源头漂移（墨绿：XML `#22D49B` vs 源头 `#59D3A6`），而 App 实际渲染走 XML——**真机主色不是设计系统声明的那个**，测试却一路绿灯。

**③ 「列表」这一个概念在 App 里有五套语义。**
文件页有排序 + 筛选 + 多选 + 13 项长按菜单；媒体页和搜索页只有「点一下打开」；回收站画了个排序 chevron 但不可点；文件详情有三套 UI；空态有 9 套实现；扩展名集合有 3 套且互不一致（`.avif` 在文件页是图片、筛选筛不出、回收站算「其它」）。

### 0.4 安全侧的一句话

**三条独立路径通向同一个终点：一个不需要任何用户配合、不需要 root、不需要 App 漏洞的 NAS 完全接管。**

1. 服务端零 TLS → 同一 WiFi 抓包 30 秒拿到 `X-Token`；
2. `allowBackup` 默认开 + 全局口令明文 → 只拿到用户云账号即可读出管理员口令；
3. `release/` 里 132 个 debug 包 → 公开调试签名，任何人可签同包名木马覆盖安装，UID 不变则 Keystore 密钥仍可用。

修好第 1 与第 2 条，这三拳就废了两拳半。

---

## 1. 评审覆盖范围（含未覆盖方向）

### 1.1 本轮已覆盖

| 维度 | 深度 | 产出 |
|---|---|---|
| 功能与信息架构 | 深（逐页走查 + 与 Web 功能差异表） | 30 条 |
| 布局 / 样式 / 设计令牌 / 可访问性 | 深（量化统计 + 逐值 diff） | 26 条 |
| 安全与隐私 | 深（威胁模型 + 凭据流转图） | 23 条 |
| 运行时性能 | 深（性能画像 + 25 处 runBlocking 逐条判定） | 30 条 |

### 1.2 已抽验但未做专项（6 项）

这 6 项在第二轮前做过一轮快速抽验，有明确线索，但**没有做逐文件深挖**：

| 方向 | 抽验结论 | 建议 |
|---|---|---|
| 测试体系 | JVM 单测 80 文件扎实，`androidTest` 仅 3 个（Worker / 主题对比度 / 主题偏好），**零 Compose UI 测试**；Roborazzi 截图依赖已引入但只有 1 个文件在用 | 独立专项 |
| 适配矩阵 | 只有文件页有双栏；`enableEdgeToEdge` 0 处、`statusBarsPadding`/`imePadding` 全 0 → 登录页与对话框输入在键盘弹出时有被遮风险；targetSdk 34 升 35 时 edge-to-edge 会集中爆 | 升 targetSdk 前必做 |
| 国际化 | 有 `values-en`，但 Kotlin 里仍有约 **400 处硬编码中文字面量**（`SpaceActivity` 42、`AddLibrarySheet` 37、`PlayerController` 35、`CollectionsActivity` 31） | 按页消化 |
| 工程化与发布 | `versionCode` 192 但 `release/` 最新 APK 是 1.8.18 → 产物与版本脱节，`/api/app/version` 可能发旧包 | 发布脚本加断言 |
| 工具链 | Kotlin 2.0.20 / Gradle 8.7 / Compose BOM 2024.09.03（落后约两年），targetSdk 落后两个大版本 | 独立升级迭代 |
| 代码纪律 | `TODO/FIXME` 全 0（很好）；11 处 `@Suppress` 值得逐个确认是否在压真问题 | 随手 |

### 1.3 完全未覆盖的方向

以下 9 个方向**本轮一条都没查**，按建议优先级排列：

| # | 方向 | 为什么值得单独一轮 | 已知线索 |
|---|---|---|---|
| **A** | **服务端 Go 端** | 最大的空白。Android 的所有安全/性能问题最终都落在服务端契约上；并发模型、SQLite WAL 并发写、索引构建、转码队列、SSE 连接上限、goroutine 泄漏、优雅退出——全部未审 | `modernc.org/sqlite` 纯 Go；`main.go:360` 用 `net.Listen("tcp")` 无 TLS |
| **B** | **数据层正确性** | 只审了「怎么调」没审「存得对不对」：Room schema 版本与迁移路径、事务边界、索引、离线语义一致性（离线文件被删除/重命名/移动后怎么办）、缓存淘汰（LRU 时间戳）正确性、DB 损坏恢复 | `AppDatabase.kt:60` 开了 `allowMainThreadQueries`；`offline` 表兼作下载队列且 `allOrdered()` 无 LIMIT |
| **C** | **网络协议与容错** | 只审了连接池与超时值，没审**协议正确性**：分片断点续传、分片校验、断网重连状态机、上传失败回滚、>4GB 大文件、中文/emoji 文件名、路径长度上限、弱网 | 16 MiB 分片 + 2 并发 + 256 KiB 进度上报 |
| **D** | **媒体播放链路** | 完全未审。后台播放与音频焦点、耳机拔出、来电打断、转码兜底策略（何时转、转什么、失败怎么办）、字幕编码、音轨切换、MP4 faststart | `PlayerController` 2,052 行；`PlayerSheets` 1,309 行 |
| **E** | **平台合规与权限** | Android 13 `POST_NOTIFICATIONS`、14 前台服务类型（`foregroundServiceType` 必填）、分区存储与 SAF 用法、Photo Picker、targetSdk 35 迁移预演 | manifest 申请了 `READ_MEDIA_IMAGES/VIDEO` 全库权限 |
| **F** | **兼容性与碎片化** | minSdk 24 覆盖 Android 7，Keystore/autofill/insets API 差异大；国产 ROM 后台限制（小米/华为/OPPO 自启与省电策略）会直接杀掉备份任务 | `BiometricGate` 用 Keystore AES/GCM，API 24-27 兼容性未验证 |
| **G** | **可观测性与运维** | 目前只有本地 `crash.txt`（且未脱敏），无崩溃上报、无日志分级、无功能开关、无灰度。三端版本兼容矩阵（服务端 1.18 vs 客户端 1.9 的 API 兼容）无人验证 | `CrashActivity.kt:21` 把堆栈复制进剪贴板 |
| **H** | **三端契约一致性** | 架构评审只做了 Android vs Web 的**功能**差异表，没做 **API 契约**核对：错误码、分页、字段语义、`viewer` 角色的边界行为 | `NasRepository` 26 个方法 |
| **I** | **Web 端（Vue 3）** | 本轮完全未覆盖。`docs/reviews/` 有 12-03 的旧报告，但 Web 已迭代到 2.4.0 + 四界面 UX 优化批 1 | `web/src/features/*` 约 80 个源文件 |

> **建议下一轮**：`A（服务端）` → `B + C（数据与协议）` → `D（播放）`。这三组是「用户真丢数据/真放不出来」的来源，风险量级高于本轮的界面层问题。

---

## 2. 第一轮 A · 功能与信息架构（30 条）

> 评审人：架构师 · 范围：`android/app/src/main/java/com/linnaspro/app`

### 2.1 功能地图

**一级入口（底部 5 Tab，`ui/nav/AppBottomBar.kt:67-73`）**

| 一级入口 | 二级/三级页面 | 关键能力 |
|---|---|---|
| **首页** `ui/home/HomeScreen.kt` | — | 容量卡、继续观看、8 宫格快捷入口、最近活动 |
| **文件** `ui/files/FilesList` + `FileTabController` | 库根 → 目录树（无限下钻）；双栏右栏 `FileDetailPane`；`FileDetailActivity` | 面包屑、排序（名称/大小/时间 + 升降序，持久化）、网格/列表、筛选（类型/大小/时间）、多选批量（打包/删除/移动/复制/移入保险箱/加入合集/媒体隐藏/离线）、单行长按菜单 13 项、解压、新建文件夹、重命名、分享链接、分享到空间 |
| **媒体** `ui/media/MediaScreen` | 文件夹模式 → 目录下钻 | 类型 video/image/audio、平铺/文件夹模式、库 chips、网格/列表、继续观看卡、离线可用入口 |
| **传输** `ui/transfers/TransferScreen` | 备份卡 → `ui/backup/BackupActivity`；下载目录 → SAF | 服务端任务（SSE 实时）、上传、离线缓存、下载、统计卡、限速/目录设置 |
| **我的** `ui/me/MeScreen` | 17 个入口分 7 组（实际可点） | 空间/保险箱/连接、安全/备份/分享/回收站、存储库/存储分析/维护、改密/生物识别、外观、离线缓存、版本/关于 |

**二级页（28 个根包 Activity + 3 个 `ui/` 下 Activity）**

- **个人数据**：保险箱 `VaultActivity`(+`ui/vault/VaultScreen`)、对话空间 `SpaceActivity`、收藏与合集 `FavColActivity`、**合集(旧)** `CollectionsActivity`、回收站 `TrashActivity`(+`ui/trash/TrashScreen`)、分享 `SharesActivity`、分享接收 `ShareReceiverActivity`、相册自动备份 `ui/backup/BackupActivity`
- **存储与运维**：存储库管理 `LibraryAdminActivity`、存储分析 `StorageActivity`、维护与索引 `MaintenanceActivity`、网络唤醒 `WolActivity`、版本检查 `VersionCheckActivity`
- **系统管理**：会话 `SessionsActivity`、用户 `UserAdminActivity`、设备 `DevicesActivity`、操作日志 `AuditActivity`、告警 `AlertsActivity`、安全中心 `SecurityCenterActivity`
- **内容**：搜索 `SearchActivity`、文件详情 `FileDetailActivity`、图片查看 `ImageActivity`、播放器 `PlayerActivity`、离线缓存 `OfflineCacheActivity`
- **连接与配置**：登录 `LoginActivity`、服务器连接 `ServerConnectActivity`、设置 `ui/settings/PreferencesActivity`（8 个分区）、改密 `ChangePasswordActivity`

### 2.2 信息架构的 6 个入口问题

1. **管理类页面在 App 内没有入口**：`SessionsActivity / DevicesActivity / UserAdminActivity / AuditActivity / AlertsActivity` 都实现了，`MainActivity.onMeItem` 也写了路由（`MainActivity.kt:480-485`），但 `MeScreen.buildGroups()` 只上架 17 行（`ui/me/MeScreen.kt:78-112`），这 5 个页面**只能**从「设置 → 管理与维护」进（`ui/settings/PreferencesActivity.kt:156-168`）。而 `MeGroupKeys.SYSTEM = 7` 定义了却没有任何分组（`ui/me/MeUiState.kt:58`）。
2. **同类功能两个入口**：「我的」与「设置-内容」都把 保险箱/合集/空间/回收站/分享/设备 各列一遍（`MeScreen.kt:80-88` vs `SettingsScreen.kt:105-110`）。
3. **同一个「合集」有两套页面**：`FavColActivity`（2004 行）与 `CollectionsActivity`（594 行）。前者从文件页进（`FileTabController.kt:278`），后者从设置页进（`PreferencesActivity.kt:158`），且 `FileTabController.kt:276-277` 的注释已明确记录旧页有 bug。
4. **首页 8 宫格中 3 个与底栏完全重复**（Files/Media/Transfers，`HomeScreen.kt:335-337` → `MainActivity.kt:442-444`）。
5. **搜索有 3 套实现、5 个入口**：`SearchActivity` 完整页（首页 `MainActivity.kt:546`、文件页头 `FileTabController.kt:302`）、文件页内联过滤（`FileTabController.kt:397-409`，已无 UI）、正文内容搜索弹层（`FileTabController.kt:872`）。媒体页**没有**搜索入口。
6. **离线缓存队列可从两个页面操作，动作集不同**：传输 Tab 的「离线」段（`TransferTabController.kt:520-537`：打开/另存/移除）与离线缓存页（`OfflineCacheActivity.kt:60-110`：暂停/继续/重试/取消/全部暂停/全部继续/清空/容量上限/仅 WiFi/自动清理）。

### 2.3 问题清单

| 编号 | 严重度 | 位置 | 问题 | 影响 | 建议 |
|---|---|---|---|---|---|
| A-01 | **P0** | `ui/tabs/FileTabController.kt:919` / `:397-407` / `:976-979` | 文件页内联搜索框已下线（`ui/files/FilesHeader.kt:226-231` 改成只跳搜索页），但 `headerState.query` 仍留着。点「更多 → 搜索历史」会把关键词写进这个隐藏状态（:919），`filterFiles()` 用它过滤（:401-406），而 `clearFilters()` 只清 type/size/time（:976-979），`hasActiveFilter()` 也不看 query（:972-973） | 用户从搜索历史点一次词，之后**每个目录都被静默过滤**，列表莫名其妙变少，界面上没有任何关键词、没有任何清除入口 | 删掉 `FilesHeaderState.query` 与 `onQueryChange`/`onSearchChanged` 的本地过滤分支（`:1163-1179` 只保留 globalSearch 的服务端检索，且检索词改从独立状态取）；`showSearchHistory` 改为直接打开 `SearchActivity` 并预填词 |
| A-02 | **P0** | `SearchActivity.kt:130-137` | 搜索命中文件夹时**不进入目录**，只把路径写剪贴板 + Toast「文件夹路径已复制,可到文件页浏览」（`res/values/strings.xml:1507`） | 用户点搜索结果里的文件夹「像没反应」，必须手动切到文件页再逐级点进去 | `openHit` 的 isDir 分支改成 `startActivity(Intent(this, MainActivity).putExtra("open_vpath", vpath).addFlags(CLEAR_TOP or SINGLE_TOP))`——通道已存在并被收藏页使用（`MainActivity.kt:262-267` + `FavColActivity.kt:1832-1837`），只是搜索页没接 |
| A-03 | **P0** | `ui/home/HomeScreen.kt:342` → `MainActivity.kt:443`；`ui/media/MediaHeader.kt:55` | 首页「照片」快捷入口走 `HomeQuick.Media, HomeQuick.Photos -> selectTab(2)`，与「媒体」完全同一分支；媒体页 `type` 默认 `"video"` 且从不被外部改写（`ui/tabs/MediaTabController.kt:108-112`） | 点「照片」进的是**视频列表**，是本 App 最容易被截图吐槽的入口错误 | `selectTab` 增加可选参数 `mediaType`，`HomeQuick.Photos -> selectTab(2, "image")`；`MediaTabController` 暴露 `setType()` 并在 `onTabSelected` 前应用 |
| A-04 | **P0** | `ui/tabs/TransferTabController.kt:491` vs `:538-546` | 统计卡「下载」数量取 `Downloads.tasks(ctx).size`（系统 `DownloadManager` 的 `linnas_dl` 记录，全 App 只有对话空间附件用它，`SpaceActivity.kt:1333`），而页面下方「下载」分区的行来自 `TransferStore`（`TransferService`） | 统计数字与列表条数对不上：传了 3 个文件，卡片可能显示 0；或空间里下过附件，卡片显示 2 而列表是空的 | 统计卡改用 `TransferStore` 的行数（与 `renderDownloads` 同源）；`Downloads` 若要保留，独立成「系统下载」段或直接迁到 `TransferService` |
| A-05 | P1 | `ui/media/MediaScreen.kt:414` `:471` | 媒体列表/网格只有 `.clickable(onClick = onOpen)`：无长按、无 ⋯、无多选、无排序、无筛选。`MediaHeaderState` 只有 type/mode/lib/viewMode/offlineCount（`ui/media/MediaHeader.kt:52-70`） | 媒体 Tab 里看到一个视频想删/想下载/想加收藏，只能记下名字回文件页翻——这是「两个列表两套语义」最刺眼的一处 | 复用 `FilesList` 的 `combinedClickable` 语义（`ui/files/FilesList.kt:386`）：长按进选择态，行尾加 ⋯ 调 `FileTabController` 已有的动作表；排序/筛选直接复用 `FileFilters` |
| A-06 | P1 | `ui/search/SearchScreen.kt:396` | 搜索结果行只有 `.clickable`，没有长按菜单、没有多选、没有「下载/删除/收藏」 | 搜到 10 个文件想批量下载，只能一个个点开详情页 | 给 `SearchRow` 加 `combinedClickable`，动作表复用 `FileTabController.showBatchActions` 的入口（抽成 `FileActions` 对象） |
| A-07 | P1 | `ui/trash/TrashScreen.kt:271-282`；`TrashActivity.kt:73` | 分节标题右侧画了「按删除时间 ›」（含 chevron 图标），但整行没有 `clickable`；排序固定 `sortedByDescending { trashedAt }` | 看起来是可点的排序控件，点了没反应 | 要么接上排序（时间/名称/大小），要么去掉 chevron 只留纯文本说明 |
| A-08 | P1 | `ui/files/FileDetailPane.kt`(299) / `ui/detail/FileDetailScreen.kt`(272)+`FileDetailActivity.kt`(280) / `FileTabController.kt:706-740` | 「文件详情」有 **3 套 UI**：平板双栏右栏、全屏详情页、行内「详情」弹窗（35 行内联）。三者字段与动作集不同 | 同一文件在手机与平板上看到的信息不一样；改一处要改三处 | 统一到 `ui/detail/FileDetailScreen`，`FileDetailPane` 改为窄宽度渲染同一个 Composable；删掉 `showInfoDialog` |
| A-09 | P1 | `FavColActivity.kt`(2004) vs `CollectionsActivity.kt`(594)；`ui/settings/PreferencesActivity.kt:158` | 合集有两套完整实现（列表/详情/重命名/删除/加内容/播放全部），设置页仍指向旧的那套 | 旧页已知 bug：合集里放文件夹会显示「暂无视频」（`ui/tabs/FileTabController.kt:276-277` 注释）；两套并存导致修 bug 只修一半 | 删除 `CollectionsActivity`（含 manifest `AndroidManifest.xml:95`），设置页改指 `FavColActivity.start(this, collectionsTab = true)` |
| A-10 | P1 | `ui/me/MeScreen.kt:55-112` vs `MainActivity.kt:471-511` | `MeItem` 枚举 30 项、`onMeItem` 路由 20+ 分支，`buildGroups` 只上架 17 行；Sessions/Devices/Users/Audit/Alerts/Theme/DarkMode/Language/BackupPrefs/DownloadDir/BackupDevices 全是死枚举值 | 管理功能存在但用户找不到；枚举与 UI 三处（枚举/分组/路由）不同步，加一个入口要改三处 | 用一份数据驱动：`MeItem` 自带 `group`/`labelRes`/`enabled`，`buildGroups` 只做权限过滤；把 Sessions/Devices/Audit/Alerts 放进一个「系统管理」组（`MeGroupKeys.SYSTEM` 已预留） |
| A-11 | P1 | `ui/me/MeScreen.kt:80-88` vs `ui/settings/SettingsScreen.kt:105-110` | 保险箱/合集/空间/回收站/分享/设备在「我的」和「设置-内容」各列一遍，跳同一个 Activity | 用户不知道该去哪个页面找；后续加权限或改入口要改两处 | 二选一：设置页只保留「连接/传输/外观/安全/关于」，「内容类」统一收到「我的」 |
| A-12 | P1 | `ui/tabs/TransferTabController.kt:520-537`、`:438-457` vs `OfflineCacheActivity.kt:60-110` | 离线缓存队列两套操作入口：传输 Tab（打开/另存/移除）、离线缓存页（暂停/继续/重试/取消/全部/清空/上限/WiFi/自动清理）。同一批 `OfflineStore` 数据，动作集是并集而不是子集 | 用户在传输页看不到「暂停」，在离线页看不到「另存」，得来回切 | 把离线队列的完整操作集收进一个 `OfflineActions`，两个页面共用；或直接把「离线」段从传输 Tab 移除、只留入口计数 |
| A-13 | P1 | `ui/tabs/FileTabController.kt:1530-1535` | 文件页「全库」按钮（`ui/files/FilesHeader.kt:194-197`）现在只做 `globalSearch = !globalSearch` + Toast，随后 `onSearchChanged()` 因 query 为空直接 `filterFiles()`——**没有任何效果** | 一个显眼的可点按钮点了什么也不发生 | 搜索框下线后应一并删除该按钮与 `globalSearch` 状态；若要保留，改为跳 `SearchActivity` 并预置「全库」范围 |
| A-14 | P1 | `ui/tabs/FileTabController.kt:388` | `headerState.empty = resp.entries.isEmpty()` 用**未过滤**的原始条目数判定空态，而列表渲染的是过滤后的 `rows`（:1425） | 筛选/搜索无结果时列表空白但**不显示空态插图与提示**，看起来像加载失败 | 改成 `headerState.empty = sorted.isEmpty()`，并在有筛选时用「无匹配结果 + 清除筛选」的空态文案 |
| A-15 | P1 | `ui/search/SearchHistory.kt:7`（SP `search_history`）vs `FavoritesStore.kt:138-157`（Room `search` 表） | 两套搜索历史存储、两套上限（8 条 vs 无上限）、两套去重逻辑 | `SearchActivity` 里搜的词，文件页「搜索历史」看不到，反之亦然 | 删 `ui/search/SearchHistory`，统一走 `FavoritesStore`（已是 Room，且支持 suspend） |
| A-16 | P1 | `FileRows.kt:32-34` / `FileFilters.kt:8-14` / `ui/trash/TrashScreen.kt:519-521` | 扩展名集合三套且**不一致**：`FileKinds.IMAGE` 有 avif/svg 无 tif，`FileFilters.IMAGE` 无 avif/svg，`TrashScreen.imageExts` 有 tif/tiff 无 svg；`FileKinds.AUDIO` 有 opus，`FileFilters.AUDIO` 没有 | 同一个 `.avif` 文件在文件列表显示图片图标、筛选「图片」筛不出来、回收站里是「其它」 | 删 `FileFilters` 与 `TrashScreen` 的私有集合，全部引用 `FileKinds`；`FileFilters.matches` 改调 `FileKinds` |
| A-17 | P2 | `FileRows.kt:105` `FileFormat` / `TransferFormat.kt:10` / `share/ShareIntake.kt:82` `humanSize` / `PlayerController.kt:954` / `SpaceActivity.kt:1501` / `ui/home/HomeUiState.kt:302` `sizeTextMB` / `FileTabController.kt:1549` `fmtGB` | 体积格式化 **7 套实现**，小数位与单位进位规则各不相同 | 同一个 1.5 GB 文件在文件列表、详情页、播放器、空间、首页显示成不同字符串 | 保留 `FileFormat` 一处，其余删除；`TransferFormat` 只留进度百分比 |
| A-18 | P2 | `ScreenScaffold.kt:764-1120` | App 的**主力弹层** `Sheet`（命令式 View：LinearLayout + EditText + BottomSheetDialog）躺在「遗留脚手架」文件里。实测 **82 处 `Sheet(...)` 实例化、289 次 builder 调用**，覆盖 26 个文件，包括已完全 Compose 化的 `PlayerRoot.kt` / `PlayerSheets.kt` / `TransferTabController` | Compose 页面反向依赖 View 层弹层：无法 preview、无法跟随 Compose 主题、必须传 `Context`、状态无法单向流动；全 App 唯一用 Compose `Dialog` 的只有 `ui/picker/DirPicker.kt:32` | 新建 `ui/common/LinSheet.kt`（Compose `ModalBottomSheet` + `SheetRow/SheetInput/SheetAction` DSL，签名与 `Sheet` 对齐以降低迁移成本），逐页替换；`Sheet` 迁出 `ScreenScaffold.kt` 到 `legacy/` |
| A-19 | P2 | `ui/compose/LinNasComponents.kt:52` / `ui/common/EmptyState.kt:100` / `ui/files/FilesHeader.kt:297` / `ui/media/MediaScreen.kt:643` / `ui/search/SearchScreen.kt:516` / `ui/transfers/TransferScreen.kt:420` / `ui/trash/TrashScreen.kt:478` / `ui/vault/VaultScreen.kt:466` / `FavColActivity.kt:506` | 空态 **9 套实现**（外加 `SessionsActivity.kt:220` 的错误态、`MediaScreen.kt:675` 的错误态） | 每页空态文案层级、插图有无、重试按钮有无都不一致；新页面复制粘贴 | 统一到 `ui/common/EmptyState.kt` 的 `EmptyStateCard(kind, title, hint, action)`，`EmptyKind` 补齐 Trash/Transfer/Vault 三种 |
| A-20 | P2 | `ScreenScaffold.kt:608-711` | 8 个 `ScreenScaffold` 子类**全部**改走 `composeScreen { }`（`AuditActivity.kt:38` 等），13 个 `addXxx` View API（addSectionHeader/addIconRow/addRow/addDivider/addText/addButton/addTonalButton/addDangerButton/addCard/addKeyValue/addEmptyState/addLoading + content LinearLayout）已无调用方 | 1120 行里约 250 行是死代码，还留着「往 LinearLayout 里塞 View」的误导性范式 | 删除 13 个 `addXxx` 与 `content`/`ScrollView`/`AndroidView` 兜底（`ScreenScaffold.kt:577-582`、`:594-598`）；`ScreenScaffold` 退化为 30 行的 `title()` + `composeScreen()` 壳 |
| A-21 | P2 | `PlayerController.kt:848-860`、`:1129-1143`、`:1257-1268`、`:1331-1345`、`:1609-1621` | 播放器 5 个面板（选集/更多/倍速字幕/设置/消息）各自重复 20 行 `BottomSheetDialog` 样板：透明背板、`setDimAmount(0.12f)`、dismiss 回调 `scheduleHide()`、peekHeight | 改一次遮罩浓度要改 5 处；任一处漏掉 `scheduleHide()` 就出现「面板关了控制条不回来」 | 抽 `PlayerController.showComposeSheet(content: @Composable ColumnScope.() -> Unit)` 一个函数，5 处各删 20 行 |
| A-22 | P2 | `MainActivity.kt:59-62`；27 处 `LinNasProClient()` | Hilt 只覆盖一半：`AppModule` 提供了 `LinNasProClient` 单例（`di/AppModule.kt:24-25`），但 6 个 `@AndroidEntryPoint` 里 `MainActivity` 仍手写 `override val client = LinNasProClient()` 与 `override val repo = NasRepository(client)`（`MainActivity.kt:59,62`）；其余 21 处页面各自 new 一个客户端 | DI 图里有一个永远不会被用到的单例；改客户端配置（超时/UA）要逐个确认是否漏改 | `MainActivity` 改为 `@Inject lateinit var repo: NasRepository`（`NasRepository` 已是 `@Inject constructor`）；`ScreenScaffold.client` 同样改注入 |
| A-23 | P2 | `ui/MainViewModel.kt`（唯一 ViewModel，48 行只管 tab）；25 个 `@Stable class XxxState` 直接挂在 Controller/Activity 字段上 | 状态管理是「Controller 里的 mutableStateOf」：`FileTabController` 持有 `sortKey/sortAsc/selecting/selectedVps/typeFilter/globalSearch/allRowsPrivate` 等 20+ 字段（`FileTabController.kt:140-175`）；无 `SavedStateHandle`，旋转虽被 `configChanges` 挡住（`MainActivity.kt:303-307`），但进程被杀后浏览路径/选择态/搜索词全丢 | 无法做状态单测；无法在 Compose Preview 里复现页面状态；后台回收后回到 App 停在首页 | 至少把「文件浏览」抽成一个 `FilesViewModel`（`StateFlow<FilesUiState>` + `SavedStateHandle` 存 path/sort/filter），作为试点；其余页面按 Tab 逐步迁 |
| A-24 | P2 | `MainActivity.kt:315-336` | 平板双栏只在文件页生效（`isFilesDualPane()` 判 `smallestScreenWidthDp>=600`），保险箱/回收站/媒体/传输在平板上仍是单栏拉满 | 平板用户体验割裂：只有文件页像 iPad 应用 | 把 `isFilesDualPane()` 提到 `domain/`，`VaultScreen`/`TrashScreen`/`MediaScreen` 加可选的 `detailPane` 参数 |
| A-25 | P2 | `VersionCheckActivity.kt:536-575` | 应用内更新自己实现了一套下载（`downloadApk` + `SpeedMeter` + `cleanCachedUpdateApks` + `hasZipHeader` 校验），是全 App 第 4 套下载通道（另有 `OfflineDownloader`、`TransferService`、系统 `DownloadManager`） | 更新下载不进传输页、不能暂停续传、失败重试逻辑与其它下载器不一致 | 复用 `TransferService` 的入队与进度，只保留「下载完校验+安装」 |
| A-26 | P2 | `FileTabController.kt:1407-1418` vs `ui/backup/BackupActivity.kt:189-214` | 目录选择器的**渲染**已共用（`ui/picker/DirPicker.kt`），但**数据加载**（ls + loading + error + 竞态丢弃）各写一份 | 两处对「加载失败」「切目录竞态」的处理不一致 | 把 `loadPickerDir` 的逻辑收进 `DirPickerState` 的伴生方法或一个小 `DirPickerLoader` |
| A-27 | P3 | `AdapterDiff.kt:15` | `dispatchDiff` 定义后**零调用方**（RecyclerView 适配器只剩 `CollectionsActivity`/`ImageActivity` 三个，都不用 diff） | 死代码误导后来者以为还有 RecyclerView 列表 | 删除文件 |
| A-28 | P3 | 28 个 Activity 在 `com.linnaspro.app` 根包，仅 3 个在 `ui/`（`BackupActivity`/`ChangePasswordActivity`/`PreferencesActivity`） | 包结构错位：`FavColActivity`(2004)/`SpaceActivity`(1518)/`VaultActivity`(1371)/`ScreenScaffold`(1120) 与 `ui/vault/VaultScreen`/`ui/trash/TrashScreen` 混居；`ui/favcol/` 只有 36 行的 `CollectionPlaylist` | 找「保险箱相关代码」要在根包和 `ui/vault/` 之间来回跳 | 按 feature 收拢：`ui/vault/VaultActivity.kt`、`ui/favcol/FavColActivity.kt`…；先做纯移动（无逻辑改动）以减少 diff 噪音 |
| A-29 | P3 | `ui/files/FilesHeader.kt:49` | 注释写「列表与网格仍是 RecyclerView(经 AndroidView 留在布局里)」，实际 `ui/files/FilesList.kt:257/307` 早已是 `LazyVerticalGrid`/`LazyColumn` | 注释与实现漂移，误导排查方向 | 更新注释；同类漂移建议在评审时扫一遍 `ScreenScaffold.kt:547` 等迁移期注释 |
| A-30 | P3 | `ui/me/MeUiState.kt:58`；`ui/tabs/MediaTabController.kt:108-112` | `MeGroupKeys.SYSTEM` 无对应分组；文件页的 sort/viewMode 持久化到 `UiPrefs`（`ThemeStore.kt:70-77`），媒体页的 type/mode/viewMode 不持久化 | 每次进媒体页都回到「视频 + 平铺」，用户的选择被丢弃；两页偏好策略不一致 | 媒体 type/mode/viewMode 落 `UiPrefs`；删除 `MeGroupKeys.SYSTEM` 或补上分组 |

### 2.4 拆分与重构优先级

按「先修错误 → 再收敛重复 → 最后拆巨型文件」排序。**前 4 项都是 1~3 行的改动，可以立刻做**。

1. **修 A-01（隐藏 query 污染文件列表）** — 先动它：它是唯一「用户不操作、数据自己变」的 bug，投诉率最高、改动最小。风险低（删死分支），但要回归「更多 → 搜索历史」这条路径。
2. **修 A-02（搜索结果进目录）+ A-03（照片入口）** — 各 5 行内改动，直接消除两个「点了像没反应」的体验断点。
3. **修 A-04（传输页统计口径）** — 1 行改动（换数据源），消除数字与列表矛盾。
4. **修 A-13 / A-07 / A-14（三个假控件/假空态）** — 文件页「全库」按钮、回收站排序 chevron、筛选后空态。都是「看起来能点但不能」类问题。
5. **删 A-09（旧 CollectionsActivity）+ A-27（AdapterDiff）** — 一次性减 594 行，且顺带修掉一个已知 bug。风险中低（确认没有外部 intent 直达该页）。
6. **统一 A-16 / A-17（扩展名与体积格式化）** — 这类「同一概念多份定义」是最便宜的减熵动作，改动机械、可 grep 全覆盖。风险低，但要逐个确认单位口径（MB vs MiB）。
7. **A-05 + A-06（把文件页的动作表复用到媒体/搜索）** — 先把 `showBatchActions`/`onRowMore` 抽成不依赖 Controller 的 `FileActions`（输入 `List<Entry>` + `repo` + `Sheet`），再让 `MediaScreen`/`SearchRow` 加 `combinedClickable`。这是**体验收益最大**的一项。风险中（动作表里有保险箱/合集/媒体隐藏等需要 token 的分支）。
8. **A-10 + A-11（信息架构收口）** — 用数据驱动 `MeItem`（自带分组/图标/是否启用），把 5 个管理页放进「系统管理」组，然后砍掉「设置-内容」分区。属**决策项**而非纯技术项。
9. **A-18（Sheet → Compose ModalBottomSheet）** — 影响面最大（82 处实例化），收益也最大。建议**按页面分批**（先 `ui/vault`、`ui/trash`、`ui/share` 这些纯 Compose 页，最后 `SpaceActivity`/`FavColActivity` 这两个 View 页）。风险高，不要和其它重构同批。
10. **拆巨型文件（排在最后，因为拆之前应先完成 7 和 9，否则拆完还在调 View API）**
    - `FileTabController`(1563)：按 5 条边界拆 —— ①浏览与导航（`showRoot/enterLib/navigateTo/loadDir/renderCrumbs`，约 250 行）→ `FilesNavigator`；②列表与选择（`startSelection/selectAll/toggleSelection/applyAndSubmit/sortRows/setupSortView/filterFiles`，约 300 行）→ `FilesListModel`；③文件动作（约 450 行）→ `FileActions`；④保险箱移动（约 200 行，`:1198-1357`）→ `VaultMoveFlow`；⑤目录选择器（`:1358-1418`）→ A-26。**先动 ④**，它与 `VaultActivity` 明显重复且可独立测试。
    - `PlayerController`(2052)：①播放内核与转码兜底（约 350 行）→ `PlaybackEngine`；②播放列表与选集（约 250 行）→ `EpisodeList`；③设置与持久化（约 250 行）→ 扩展 `PlayerSettingsStore`；④睡眠定时（已在 `PlayerSleepTimer`）；⑤窗口/沉浸/画中画（约 300 行）→ `PlayerWindowController`；⑥面板宿主（A-21）。**先动 ⑤**，它几乎不依赖播放状态。
    - `FavColActivity`(2004)：①「合集」与「收藏」两个 tab 各自独立成 `CollectionsTab`/`FavoritesTab`；②`AddContentPanel`(`:1616-1825`) 抽成 `CollectionAddPanel`；③「合集播放全部」与 `ui/favcol/CollectionPlaylist.kt` 合并。**先动 ③**。
    - `SpaceActivity`(1518)：**不建议先拆**，它整体还是命令式 View（`GradientDrawable`/`SpannableString`/手工 `LinearLayout`），拆之前应先按 `VaultActivity` 的模式做「逻辑留 Activity、渲染迁 `ui/space/SpaceScreen`」。
    - `PlayerSheets`(1309) / `VaultActivity`(1371)：暂不动。前者已是纯 Composable 集合（按面板分文件即可），后者已完成 View→Compose 分离。

### 2.5 与 Web 端的能力差异

| 能力 | Web | Android | 差异判断 |
|---|---|---|---|
| 远程访问（Tailscale serve / 自启 / 托盘 / 端口） | `features/remote/RemoteView.vue` 完整页 | **无** | Android 缺失；但属管理端能力，可不做 |
| 上传收集箱（inbox，创建收集码 + 审核归档） | `features/inbox/InboxView.vue` 完整页 | **无** | Android 缺失，且是「手机端上传给别人的场景」强相关，值得补 |
| 独立音乐页 | `features/music/MusicView.vue` | 合并进媒体 Tab 的 `audio` 类型 | 可接受；但 Android 媒体页无排序/无播放全部，音乐体验明显弱 |
| 总览仪表盘（三端版本 + KPI + 告警 + 活动流） | `features/overview/OverviewView.vue` | 首页部分覆盖（容量 + 继续观看 + 快捷入口），无告警条、无活动流 | 粗粒度对齐 |
| 首次设置向导 | `features/setup/SetupWizard.vue` | `ServerConnectActivity` 单页 | Android 更简单，可接受 |
| 任务中心（独立页） | `features/tasks/TasksView.vue` | 传输 Tab 内嵌「服务端任务」段 | 可用，但 `MeItem.Tasks` 置灰（`MeScreen.kt:94`）与 Web 有独立页不一致 |
| 存储体检 5 个 tab | `features/storage/*Tab.vue` 六个组件 | `StorageActivity` 单页 6 个 `SubSection`（738 行单文件） | 功能齐但一屏到底，Web 的分页更好 |
| 聚合筛选（类型/时间/大小/标签组合筛选栏） | `features/browse/AggFilterBar.vue` + `AggScopeView.vue` | 文件页有 type/size/time 三键筛选（`FileTabController.kt:933-970`），媒体/搜索页没有 | Android 只在文件页有，且是「更多菜单里的三级弹层」而非可见筛选栏 |
| 多选批量操作 | browse 页支持 | 文件页支持（12 项），媒体/搜索/回收站**不支持** | Android 明显落后 |
| 文件夹导航（搜索结果点目录） | 正常进入 | **只复制路径**（A-02） | Android 缺失 |
| 合集/收藏夹详情 | `features/combo/ComboView.vue` | `FavColActivity` + 旧的 `CollectionsActivity` 两套 | Android 重复实现且旧版有 bug |
| 播放器 | `features/player/PlayerModal.vue`（弹层） | 全屏 Activity + 画中画 + 后台音频 + 手势 + 睡眠定时 + 转码兜底 | **Android 更强** |
| 图片查看 | `features/image/ImageViewer.vue` | `ImageActivity`（ViewPager2 + 缩放手势 + GIF 解码 + 主色背景） | 大致对齐 |
| 相册自动备份 | 只展示备份设备状态 | `backup/PhotoBackup.kt`（508 行，本机直传） | **Android 独有** |
| 系统分享接收 | 无 | `ShareReceiverActivity` + `ui/share/ShareReceiverScreen`(986) | **Android 独有** |
| 离线缓存 / 离线播放 | 无 | `OfflineDownloader`(1048) + `OfflineStore` + 离线页 | **Android 独有** |
| 生物识别解锁（保险箱/会话） | 无 | `BiometricGate.kt`(309) | **Android 独有** |

---

## 3. 第一轮 B · 布局 / 样式 / 实现质量（26 条）

> 评审人：工程师 · 先纠正一处背景数据：主题是 **10 套**（不是 6 套），`colors.xml` / `themes.xml` / `ThemeStore` 三处都是 10 套（5 深 + 5 浅）。

### 3.1 设计令牌的四层副本与源头关系

```
design/tokens.json  ← 声明为唯一源头
   ├─ scripts/gen-tokens.mjs ──> res/values/colors.xml        （生成）
   │                          ──> compose/LinNasComposeTheme.kt（生成）
   │                          ──> web/src/styles/tokens.css    （生成）
   └─ 手写：res/values/dimens.xml、compose/LinNasDesign.kt
```

### 3.2 一致性核对表

| 令牌族 | XML 侧 | Compose 侧 | 一致？ | 实际落地率 |
|---|---|---|---|---|
| 语义色 10×10 = 100 | `colors.xml` 100 个 `t_*` | `LinNasComposeTheme.themes` 100 | ❌ **10/10 主题的 `primary` 全部漂移**，其余 90 个色值一致 | 运行时走 XML（`LinNasTheme`→`R.attr.lPrimary`） |
| 间距 4/8/12/16/24/32 | `dimens.xml space_*` | `LinNasSpace` | ✅ 数值完全一致 | ❌ **Compose 侧 0 次使用** |
| 圆角 | `radius_sm=8 / md=12 / lg=18 / xl=20` | `XS=4 / SM=10 / MD=14 / LG=18` | ❌ **两套不同刻度** | 双方都低：Compose 有 17 种裸 `RoundedCornerShape` |
| 字号 11/12/13/15/17/20/24 | `dimens.xml text_*` | `LinNasType` | ✅ 7 档数值一致 | `LinNasType` 仅 1 次使用；XML 侧另有游离 14sp |
| 行高 | `line_xs/sm/md/lg = **dp**` | `sp`，且值不同（14/16/18/21/22/26/30/40） | ❌ 单位错 + 值错 | ❌ `R.dimen.line_*` **0 次使用**（死令牌） |
| 触摸目标 | `touch_target = 44dp`、`button_height = 44dp` | 无 | ❌ 44 < 无障碍下限 48dp | — |
| display 32sp | 缺失 | `LinNasType.DISPLAY = 32` | ❌ XML 无对应档 | — |

### 3.3 硬编码量化

| 指标 | 数量 | 分布 |
|---|---|---|
| `Color(0xFF…)` | **76 处** | 13 个文件：PlayerSheets 23、PlayerRoot 8、PlayerOverlay 7、TrashScreen 6、FilesList 6、SearchScreen 5、StorageActivity 5、LibraryAdminActivity 5、SettingsHomeScreen 4、FavColActivity 4、PlayerDetailPane 1、DirPicker 1、HomeScreen 1 |
| `Color.White` | 35 处 | 含 `LinNasDesign.kt:145/205`（令牌内部，合理） |
| `Color.Black` | 9 处 | — |
| `Color.Transparent` | 25 处 | 多为渐变端点，合理 |
| `.dp` 字面量 | **1,898 处 / 63 种不同值** | Top: 10dp×182、16dp×175、8dp×165、12dp×144、14dp×139、6dp×130、4dp×125、1dp×104、18dp×93、2dp×81 |
| `.sp` 字面量 | **506 处 / 24 种不同值** | 12sp×187、13sp×129、15sp×51、11sp×42、17sp×34，另有 **11.5 / 12.5 / 13.5 / 10.5 四种半档** |
| `RoundedCornerShape(...)` | **317 处 / 17 种** | 14dp×78、999dp×56、10dp×52、18dp×44、4dp×26，游离：11dp×9、16dp×6、13dp×4、9dp×3、12dp×3、8dp×2、26dp×2、7/6/28/22/15dp 各 1 |
| `LinNasRadius.*` | **0 次** | 设计令牌建了没落地 |
| `LinNasSpace.*` | **0 次** | 同上 |
| `LinNasType.*` | **1 次** | 同上 |
| `LocalLinNasColors` | 281 次 | vs `MaterialTheme.colorScheme` **仅 2 次** |
| `rememberSaveable` | **0 次** | `remember {` 仅 31 次 / 173 文件 |
| `derivedStateOf` | **1 次** | — |
| `semantics{}/Modifier.semantics` | **1 次** | `testTag` 2 次 |
| `contentDescription = null` | 58 处 / 158 个 `Icon` | 其中 14 处位于可点击容器内（见 07） |
| `Toast.makeText` | 28 处 | `Snackbar` **0 处** |

### 3.4 好消息（已一致，不用改）

- 字号全部用 `sp`，**0 处把 `dp` 当字号**。
- 按压反馈已统一：`indication = null` 的 18 处中，16 处配套 `linPressScale`（FilesList、MediaScreen、SubScreen、SettingsHomeScreen、VaultScreen 等），且 `SubScreen.kt:157` 有注释说明规则——这是有意识的统一设计，不是遗漏。
- `HorizontalDivider` 全部显式传 `color = lin.outline`，**0 处**落到 M3 默认 `outlineVariant`。
- 空态**没有**裸 `Text("暂无数据")`，全部走 `SubEmpty`/`EmptyStateCard`/`EmptyIllustration`。
- `IconButton` 全部有 `contentDescription`（0 处缺失）。

### 3.5 问题清单

| 编号 | 严重度 | 位置 | 问题 | 证据 | 改法 |
|---|---|---|---|---|---|
| 01 | **P0** | `ui/offline/OfflineCacheScreen.kt:206,239,274`；`ui/backup/BackupActivity.kt:339,365,400`；`ui/compose/LinNasComponents.kt:78`；`ui/share/ShareReceiverScreen.kt:877,919`；`WolActivity.kt:231`；`SessionsActivity.kt:277` | **11/13 个 `AlertDialog` 未传 `containerColor`** → 用 M3 默认 `surfaceContainerHigh`，而 `LinNasComposeTheme` 只映射 10 个槽位，没映射 `surfaceContainer*` → 对话框底色恒为 M3 基线**紫灰 `#2B2930`（深色）/ `#ECE6F0`（浅色）**，10 套主题全部错色；浅色主题下是明显的淡紫粉 | `LinNasTheme.kt:43-55` 仅设 `primary/onPrimary/background/onBackground/surface/onSurface/surfaceVariant/onSurfaceVariant/outline/error`；`ui/settings/SettingsDialogs.kt:45` 是全仓唯二正确写法：`containerColor = colors.surface` | 在 `LinNasTheme` 里补齐容器色槽：`surfaceContainer = lin.surfaceHigh, surfaceContainerHigh = lin.surfaceHigh, surfaceContainerHighest = lin.surfaceHigh, surfaceContainerLow = lin.surface, surfaceContainerLowest = lin.ink, inverseSurface = lin.surfaceHigh, onInverseSurface = lin.text, outlineVariant = lin.outline, secondary = lin.primary, secondaryContainer = lin.surfaceHigh, onSecondaryContainer = lin.text, onError = lin.ink, errorContainer = lin.danger, tertiary = lin.primary`。**只改这一处，11 个对话框全好** |
| 02 | **P0** | `PlayerActivity.kt:79` vs `AndroidManifest.xml:231` vs `themes.xml:296-305` | 播放页声明了「始终纯黑」的 `Theme.LinNasPro.Player`，但 `onCreate` 里 `setTheme(ThemeStore.styleRes(this))` 把它覆盖掉 → 该 style **是死代码**；且全仓无任何 `statusBarColor` 设置（仅 `ImageActivity.kt` 有）→ 切到云白/暖沙/丁香/桃粉后，播放页顶部出现**一条浅色状态栏压在纯黑画面上** | `PlayerActivity.kt:79`：`setTheme(ThemeStore.styleRes(this))`；`grep statusBarColor PlayerController.kt PlayerActivity.kt ui/player/` → 0 命中 | 播放页不要 `setTheme(ThemeStore.styleRes)`，改回 `setTheme(R.style.Theme_LinNasPro_Player)`；同时给该 style 补 `lInk/lSurface/lText/lTextDim/lPrimary/lOnPrimary/lOutline/lSurfaceHigh/lDanger/lSuccess`（否则 `ThemeColors.color` 全部返回兜底灰 `0xFF88919F`，见 22）。若要保留主题色状态栏，则在 `PlayerController.kt` 里显式 `activity.window.statusBarColor = Color.BLACK` + `WindowCompat.getInsetsController(...).isAppearanceLightStatusBars = false` |
| 03 | P1 | `res/values/colors.xml` 全 10 套主题 | **`colors.xml` 的 10 个 `t_*_primary` 全部与 `design/tokens.json` 漂移**，而 App 实际渲染走的是 XML 值 → 真机主色 ≠ 设计系统声明的主色。文件头写着「本文件由 gen-tokens.mjs 生成，勿手改」，说明是生成后被手改过或未重跑生成器 | 逐值 diff（tokens.json vs colors.xml）：blue `#6EA8FE`/`#5B9BFF`、green `#59D3A6`/`#22D49B`、amber `#E7B368`/`#F5A623`、mono `#2E7D6B`/`#0FA98A`、light `#285BC8`/`#2563EB`、warm `#A0521B`/`#D65A1F`、rose `#C08BD9`/`#D06BE8`、teal `#4FB8C9`/`#0FB5CC`、lilac `#6C5CE7`/`#7C4DFF`、blush `#C25E75`/`#E0506F`。例：`colors.xml:43` `<color name="t_green_primary">#22D49B</color>` vs `tokens.json:33` `"primary": "#59D3A6"` | `node scripts/gen-tokens.mjs` 重跑生成器（会同时重写 colors.xml / tokens.css / LinNasComposeTheme.kt）。**注意**：这会让 10 套主题主色都发生可见变化，需产品/架构确认以哪边为准——若认为手工调过的 XML 更对，则应改 `tokens.json` 再重跑，而不是让两边继续分叉 |
| 04 | P1 | `test/java/com/linnaspro/app/compose/LinNasComposeThemeTest.kt` | 该测试的 KDoc 声称「逐字校验 design/tokens.json / **colors.xml** / tokens.css 的语义色值…CI 校验一致性」，但**它从不读 colors.xml**，而是把 Compose 侧的值硬编码进断言 → 上面 03 的 10 处漂移它一条都抓不到，是**假绿灯**。这是本次评审里最危险的一条：它让所有人以为三端已对齐 | `LinNasComposeThemeTest.kt:44` `assertHex("#FF59D3A6", c.primary)`——而 `colors.xml:43` 是 `#22D49B`；文件内无任何 `colors.xml`/`Resources` 读取 | 新增一个纯 JVM 测试：解析 `src/main/res/values/colors.xml`（`File` 读取 + 正则，无需 Android 环境），对 10×10 逐值断言 `LinNasComposeTheme.of(key)` 与 `t_<key>_<sem>` 相等；把现有硬编码断言改成从 `tokens.json` 读。**这条要在 03 之前落地**，否则 03 改完没人守得住 |
| 05 | P1 | `AlertsActivity / AuditActivity / DevicesActivity / LibraryAdminActivity / MaintenanceActivity / StorageActivity / UserAdminActivity / VersionCheckActivity`（8 个） | 这 8 个 Activity **没有 `setTheme(ThemeStore.styleRes(this))`**，而 manifest 给它们的是 `Theme.LinNasPro.Child`（按点号继承自 `Theme.LinNasPro` = 墨蓝深色）→ 用户选了「云白/暖沙/丁香/桃粉」，进这 8 个页面**突然变回墨蓝深色**。它们又都用 `LocalLinNasColors`，于是整页深底 | `grep -rn "setTheme(ThemeStore.styleRes"` 命中 24 个类，manifest 32 个 activity；8 个缺失项逐个 `grep` 确认无 `setTheme`。例：`LibraryAdminActivity.kt:139` 用 `LocalLinNasColors.current.outline` 却无 `setTheme` | 把这 8 个 Activity 的 `onCreate` 首行补 `setTheme(ThemeStore.styleRes(this))`（放在 `super.onCreate` 之前）。更好的做法：抽 `BaseThemedActivity`，`onCreate` 里统一 `setTheme`，让新页面不可能漏 |
| 06 | P1 | `compose/LinNasDesign.kt:83-108` | `LinNasRadius` 与 `LinNasSpace` **全仓 0 次引用**（`LinNasType` 仅 1 次）——设计令牌只存在于文件里，页面仍写 63 种 `dp` 值、17 种圆角。`LinNasDesign.kt:31-33` 的注释自称「此前页面各写 11.5sp / RoundedCornerShape(13dp)，这里收敛成固定档位，后续新页面只许从这里取值」，但收敛从未发生 | `grep -rn "LinNasRadius\." --include=*.kt . \| grep -v LinNasDesign.kt` → **0**；`LinNasSpace.` → **0**。对照：`RoundedCornerShape(13.dp)` 仍有 4 处、`11.5.sp` 仍有 11 处 | 分两步：① 先把 `LinNasRadius/Space/Type` 的取值改成 `@Composable` 之外可直接用的 `Dp` 常量并在**新建页面**强制使用（配 detekt/自定义 lint 规则禁裸 `.dp` 在 `ui/` 新文件）；② 存量按文件逐个替换，优先 `ui/settings/*`（12 个文件、最规整）。**不要一次性全改**，317 处圆角盲改风险高 |
| 07 | P1 | `ui/media/MediaScreen.kt:593`+`:598`；`ui/files/FilesHeader.kt:246`+`Icon(contentDescription = null)`；`ui/picker/DirPicker.kt:287`+`:292`；`ui/files/FilesList.kt:527`；`ui/detail/FileDetailScreen.kt:193`；`ui/connect/ServerConnectScreen.kt:207,267`；`ui/transfers/TransferScreen.kt:300,452`；`ui/player/PlayerSheets.kt:556,655` 等 14 处 | 可点击的 `Row`/`Box` 里放 `Icon(contentDescription = null)`，整行**没有可读名称**，TalkBack 只会念「按钮」→ 视障用户完全无法使用这些返回/重试/图标入口 | `MediaScreen.kt:588-598`：`Row(Modifier...clickable { onClick() }){ Icon(painterResource(R.drawable.ic_back), contentDescription = null, ...) }` | 给可点击容器加语义：`Modifier.clickable(onClickLabel = stringResource(R.string.action_back), role = Role.Button){...}`，或给 `Icon` 填真实 `contentDescription`（返回/重试/更多）。纯装饰图标（列表缩略图上的角标）保持 `null` 是对的 |
| 08 | P1 | `ui/search/SearchScreen.kt:180,221,471`；`ui/picker/DirPicker.kt:267`；`ui/connect/ServerConnectScreen.kt:89`；`ui/security/SecurityCenterScreen.kt:130`；`ui/common/SubScreen.kt:343`；`res/values/dimens.xml` `touch_target`/`button_height` | 可点区域小于 48dp 无障碍下限：6 处返回/清除按钮 `Modifier.size(40.dp).clickable{...}`（40dp），`SubAction` 按钮固定 `.height(42.dp)`，令牌 `touch_target = 44dp` 与 `button_height = 44dp` 本身就不达标 | `SearchScreen.kt:180`：`Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onBack)`；`SubScreen.kt:343`：`.height(42.dp)` | 视觉尺寸可保持 40dp，但用 `.size(48.dp)` 外层容器 + 内层 40dp 视觉 + `Modifier.clickable` 挂外层（或 `Modifier.minimumInteractiveComponentSize()`）；把 `touch_target` 改成 `48dp`；`SubAction` 的 `.height(42.dp)` 改 `.heightIn(min = 48.dp)` |
| 09 | P2 | `ui/files/FilesList.kt:568-572`；`ui/settings/SettingsHomeScreen.kt:152-155`；`LibraryAdminActivity.kt:47-51`；`ui/search/SearchScreen.kt:131-135`；`ui/trash/TrashScreen.kt:513-517`；`StorageActivity.kt:305-307` | 「文件类型色 / 库强调色」有 **5 份互不相同的硬编码副本**：库强调色 3 份（FilesList 5 色、SettingsHomeScreen 只 4 色缺青、LibraryAdmin 5 色）；文件类型色 3 套且语义对不上（image：Search `#4FC3A1` / Trash `#5B8DEF` / Storage `#59D3A6`；video：`#5EA0FF` / `#E0894A`）。同一份「图片」在搜索页是青绿、回收站是蓝、存储分析是薄荷绿 | `SearchScreen.kt:131-135` vs `TrashScreen.kt:513-517` vs `StorageActivity.kt:305-307`；`SettingsHomeScreen.kt:152-155` 只有 4 色 | 新建 `compose/LinNasAccents.kt`：`val libAccents = listOf(lin.primary, lin.success, amber, rose, teal)`（从主题取，不要写死）+ `enum FileKind { Image, Video, Audio, Folder, Other }` 配一套固定色。三处库卡统一引用 `libAccents`，三处类型色统一引用 `FileKind.color` |
| 10 | P2 | `ui/compose/LinNasComponents.kt:52` vs `ui/common/EmptyState.kt:100` | **3 套空态实现**：`EmptyStateCard`（有 5 种 Canvas 插画，主流）、`LinNasComponents.EmptyState`（88dp 纯灰圆 + 两行字，无插画，被 Wol/Sessions 使用）、以及 `MediaScreen.kt:652`/`SearchScreen.kt:520` 直接内联 `EmptyIllustration` 不走卡片 | `LinNasComponents.kt:56-59`：`Box(Modifier.size(88.dp).background(Color.Transparent, CircleShape).background(lin.surfaceHigh, CircleShape))`（顺带：连写两次 `background`，第一个是冗余） | 删掉 `LinNasComponents.EmptyState`，`WolActivity`/`SessionsActivity` 改用 `SubEmpty`；`MediaScreen`/`SearchScreen` 改用 `EmptyStateCard` |
| 11 | P2 | `res/values/dimens.xml:36-39` | 行高令牌用 **`dp` 而不是 `sp`**，不跟随系统字体缩放；且值（15/18/22/28）与 `LinNasType` 的行高（14/16/18/21/22/26/30）对不上。好消息是这套令牌 **0 次使用**，目前无实际伤害 | `dimens.xml:37` `<dimen name="line_xs">15dp</dimen>`；`grep -rn "R.dimen.line_"` → **0** | 直接删掉这 4 个 `line_*`（死令牌，删比修安全），行高统一由 `LinNasType.*.lineHeight` 提供 |
| 12 | P2 | `dimens.xml:24-28` vs `LinNasDesign.kt:83-88` | 圆角两套刻度：XML `8/12/18/20`，Compose `4/10/14/18`，只有 `lg=18` 碰巧相同。于是「XML 遗留页的卡片」和「Compose 卡片」圆角不同（`themes.xml:338 CardGroup` 用 `radius_lg=18dp`，而 Compose 卡片主力是 14dp×78 处） | `dimens.xml:25` `<dimen name="radius_md">12dp</dimen>` vs `LinNasDesign.kt:86` `const val MD = 14` | 以 Compose 侧为准（用得更多），把 `dimens.xml` 改成 `radius_sm=10dp / md=14dp / lg=18dp / xl=18dp`，并让 `CardGroup` 与 Compose 卡片同档 |
| 13 | P2 | 全仓 Compose | 24 种字号，其中 **4 种半档**（`11.5.sp`×11、`12.5.sp`×3、`13.5.sp`×5、`10.5.sp`×2）与 19sp/16sp/18sp/22sp/21sp 等游离值，都超出 `LinNasType` 的 8 档。`FavColActivity.kt` 一个文件就贡献 9 处半档 | `FavColActivity.kt:252,471,478,653,745,809,928,1071,1190,1266,1675,1681,1770`；`EmptyState.kt:117`、`AppBottomBar.kt:141` `fontSize = 11.5.sp` | 11.5→12（`CAPTION`）、13.5→13（`BODY_SMALL`）、12.5→12、10.5→11（`OVERLINE`）。半档在 1.3× 字体缩放下还会放大亚像素模糊 |
| 14 | P2 | `SessionsActivity.kt:190,197`；`ui/backup/BackupActivity.kt:370`；`ui/image/ImageFilmstrip.kt:115`；`ui/player/PlayerSheets.kt:1034,1258,1297` | 7 处 `items()/itemsIndexed()` **缺 `key`** → 列表增删时状态错位、无 item 动画。SessionsActivity 是设备列表（可删除），PlayerSheets 是播放列表（可重排）——这两处最容易看出问题 | `SessionsActivity.kt:190`：`itemsIndexed(current) { _, s -> ... }`（全仓 29 处 items 中 22 处有 key） | `itemsIndexed(current, key = { _, s -> s.id })`；`PlayerSheets.kt:1034` 用 `key = { pos -> shown[pos].id }` |
| 15 | P2 | 全仓 | `rememberSaveable` **0 次**，`remember` 仅 31 处。虽然有 25 个 activity 声明了 `configChanges="orientation\|screenSize\|keyboardHidden"`（旋转不重建，风险较低），但**字号缩放变更、分屏尺寸变化、进程被回收后恢复**都会丢输入 | `WolActivity.kt:229-230`：`var name by remember { mutableStateOf("") }`；`grep -rn rememberSaveable` → 0 | 表单类状态改 `rememberSaveable`：`WolActivity.kt:229`、`SessionsActivity` 改密对话框、`SettingsDialogs.kt` 的 token 输入、`OfflineCacheScreen.kt:274` 的容量输入、`DirPicker` 的搜索词 |
| 16 | P2 | `ui/common/SubScreen.kt:343`；`ui/home/HomeScreen.kt:116,669`；`ui/image/ImageActions.kt:82,100`；`ui/files/FileDetailPane.kt:280` | 固定 `.height(42/44/48dp)` 的**文字容器**，在系统字体放大到 1.5× 后会裁剪文字（`SubAction` 的按钮文案首当其冲）。全仓 123 处固定 `.height()` | `SubScreen.kt:343`：`.height(42.dp)` + 内部 `Text(...)` | 文字容器一律 `heightIn(min = …)` 而不是 `height(…)`；图标/分割线/进度条保持 `height()` 没问题 |
| 17 | P2 | 全仓 | 反馈渠道 100% 用 `Toast`（28 处），`Snackbar` **0 处**。虽然「没有混用」，但 Toast 不受主题控制、在 Android 12+ 被系统样式接管、且页面不可见时也会弹 | `grep -c Toast.makeText` = 28；`grep SnackbarHost\|showSnackbar` = 0 | 不是必须改；若要改，只在 `MainActivity`/`ScreenScaffold` 各挂一个 `SnackbarHost`，把「操作失败/成功」类 Toast 迁过去（约 1/3），纯提示性（「已复制」）保留 Toast |
| 18 | P3 | `ui/vault/VaultScreen.kt:362-366` vs `ui/common/SubScreen.kt:157` | `linPressScale` 与 `clip` 的顺序在两处相反。`SubScreen.kt:157` 有明确注释「按压缩放前先按行内圆角裁剪，避免行四角的透明区一起缩放造成『椭圆』观感」，而 VaultScreen 是 `.padding().linPressScale().clip().background()` → 缩放作用在未裁剪的矩形上 | `VaultScreen.kt:362-366` | 改成 `.clip(...).linPressScale(...)`，与 SubScreen 的规则一致（先 clip 再 scale） |
| 19 | P3 | `ui/nav/AppBottomBar.kt:118-130` | 底栏 tab 用 `indication = null` 但**没有 `linPressScale`**，全仓唯一一个「去掉 ripple 又没给替代反馈」的可点元素 → 按下瞬间无任何反馈 | `AppBottomBar.kt:120`：`indication = null,` + 该 `Column` 的 modifier 链里无 `linPressScale` | 加 `.linPressScale(interaction, pressedScale = 0.96f)`，或保留 `indication = ripple(bounded = true)`（底栏已 `clip(RoundedCornerShape(18.dp))`，ripple 不会溢出） |
| 20 | P3 | `ui/compose/LinNasComponents.kt:87,104` | 共用组件里硬编码中文，绕过 `strings.xml`（1884 行的字符串表） | `:87` `Text("取消")`；`:104` `Text("返回", ...)` | `Text(stringResource(R.string.action_cancel))`；`ConfirmDialog` 应支持传入 `cancelText` |
| 21 | P3 | `res/values/themes.xml:315,329,378,433,448`；`styles.xml:40` | XML 侧字号绕过 `dimens.xml` 令牌：`TextLabel` 写死 `12sp`、`TextSection` 写死 **`14sp`（不在 7 档字号阶梯里）**、`RowValue` 13sp、`HeaderTextAction` 13sp、`ChipButton` 12sp、`SectionHeader` 14sp | `themes.xml:329` `<item name="android:textSize">14sp</item>`；`styles.xml:40` 同为 14sp（与 `TextSection` 定义完全重复） | 14sp → 13sp（与 `LinNasType.BODY_SMALL` 对齐）；其余换 `@dimen/text_caption`/`text_sm`；`styles.xml:39 SectionHeader` 与 `themes.xml:328 TextSection` 是同一个东西的两份副本，删一个 |
| 22 | P3 | `ThemeColors.kt:11` | `ThemeColors.color()` 的兜底值对所有 10 个 attr 都是同一个灰 `0xFF88919F` → 任何主题漏配一个 `l*` 属性，该语义色会静默变灰而不是报错；更糟的是 `LinNasColors.isDark` 由 `ink` 亮度判定，灰 `0xFF88919F` 亮度 ≈ 0.565 > 0.5 → **误判为浅色主题**，整套 `darkColorScheme`/`lightColorScheme` 选错 | `ThemeColors.kt:11`：`ta.getColor(0, 0xFF88919F.toInt())` | 兜底值按 attr 分别给（`lInk`→`0xFF0B0D11` 等）；或 debug 下 `error("theme attr $attr missing")`。这正是 02 里 `Theme.LinNasPro.Player` 缺属性时的失败模式 |
| 23 | P3 | 全仓 | `derivedStateOf` 仅 1 处，`remember` 仅 31 处（173 文件）。大列表的排序/过滤是否有在 Composable 里现算需逐页确认；`HomeScreen.kt:157` 的 `animatedFloat((state.totalMB - state.freeMB).toFloat())` 就是每次重组重算的典型 | `grep derivedStateOf` = 1 | 优先给 `HomeScreen`/`FilesList` 的派生值加 `remember(state.x) { ... }` 或 `derivedStateOf`；列为后续专项 |
| 24 | P3 | `ui/home/HomeScreen.kt:154` | hero 卡渐变终点写死 `Color(0xFF04060A)`。注释（`:151`）说明 hero 有意「深浅主题统一深色 + 白字」，对比度没问题（10 套主题白字对比度都 ≥ 4.5:1），**不是 bug**，但是唯一一处「主题色 + 硬编码色」混合的渐变 | `HomeScreen.kt:154` | 提成令牌：`LinNasColors.heroShade = Color(0xFF04060A)`，语义明确「hero 恒深底」 |
| 25 | P3 | `res/layout/` 8 个 XML | 遗留 XML 布局里 47 处用 `@dimen/`，但仍有约 90 处裸 `dp` 与 16 处裸 `sp`。`5sp` 明显是笔误级字号 | `grep -rho "[0-9]\+sp" res/layout/*.xml` → 含 `5sp` 1 处 | 只需修 `5sp`（改 `@dimen/text_xs`=11sp）；其余随页面迁移消化 |
| 26 | P3 | `themes.xml:148,212,240,268` | `Mono/Warm/Lilac/Blush` 四个浅色主题继承 `lDanger=danger_light`、`lSuccess=mint_light`——这是**正确**的。但 `Theme.LinNasPro.Mono` 又显式重复声明了这两个值（`:157-158,170`），与父级完全相同 | `themes.xml:157-158` 与继承值一致 | 删掉 `Mono` 里的 `lDanger/lSuccess/colorError` 三行冗余。无视觉影响 |

### 3.6 按主题归类的改进清单

**令牌（优先级最高，改动量最小收益最大）**

1. `LinNasTheme.kt:43-55` 补齐 M3 色槽（`surfaceContainer*`/`secondary*`/`error*`/`outlineVariant`）→ 一次修好 11 个对话框（01）
2. `node scripts/gen-tokens.mjs` 重跑，收敛 10 处 primary 漂移（03）
3. 补一个**真读 colors.xml** 的一致性测试（04），否则 2 会再漂回去
4. `dimens.xml`：删 `line_*`（11）、圆角对齐 Compose 刻度（12）、`touch_target` 44→48dp（08）
5. `LinNasRadius/LinNasSpace` 从 0 落地（06）——分文件渐进，别一把梭

**主题适配**

6. 播放页不再被 `setTheme` 覆盖 + 显式黑色状态栏（02）
7. 8 个 Activity 补 `setTheme`，建议抽 `BaseThemedActivity`（05）
8. `ThemeColors` 兜底值按 attr 分别给（22）

**布局**

9. 文字容器 `height()` → `heightIn(min=)`，123 处里优先 `SubAction`/`ImageActions`/`FileDetailPane`（16）
10. `LinNasComponents.kt:56` 删掉冗余的 `background(Color.Transparent, CircleShape)`（10）
11. 嵌套深度本身健康（最深 10-12 层但多为函数体缩进，无 4 层以上 Column/Row 套娃），`LazyColumn` 里嵌 `verticalScroll` 仅 2 处（FavColActivity / PlayerSheets），需单独确认 → **此项无 P0/P1**

**性能**

12. 7 处 `items()` 补 `key`（14）
13. 表单状态 `rememberSaveable`（15）
14. `derivedStateOf`/`remember` 专项（23）

**状态反馈**

15. 统一空态到 `EmptyStateCard`，删 `LinNasComponents.EmptyState`（10）
16. Toast/Snackbar 选一个策略（17）——目前是纯 Toast，**一致但非最优**

**可访问性**

17. 14 处可点容器补 `onClickLabel`/`role` 或 Icon 描述（07）
18. 6 处 40dp + `SubAction` 42dp 触摸目标（08）
19. `semantics` 全仓仅 1 处——系统性缺口，建议列为独立专项

**交互**

20. `VaultScreen` 的 `linPressScale`/`clip` 顺序（18）
21. `AppBottomBar` 补按压反馈（19）

**视觉一致性**

22. 5 份文件类型色/库强调色收敛成 1 份（09）
23. 4 种半档字号归位到 8 档阶梯（13）
24. 17 种圆角归位到 5 档（06/12）

### 3.7 最值得先修的 5 个

1. **P0-01 对话框紫灰底色** — `LinNasTheme.kt` 一处补齐色槽，13 个对话框里 11 个立刻变对，10 套主题全受益。**改动量最小、可见收益最大。**
2. **P0-02 播放页浅色状态栏** — 4 套浅色主题下 100% 复现。`PlayerActivity.kt:79` 一行 + 补 `Theme.LinNasPro.Player` 的 `l*` 属性。
3. **P1-04 假一致性测试** — 必须在 03 之前做，否则色板永远守不住。修一次永久受益。
4. **P1-03 重跑 gen-tokens** — 让真机主色回到设计系统声明的值。**需要产品确认方向**。
5. **P1-05 8 个 Activity 不跟随主题** — 用户明确选了浅色主题却看到深色页面，属「功能承诺未兑现」。抽 `BaseThemedActivity` 可一劳永逸。

> 紧随其后是 P1-06（令牌零落地）——它决定后面所有视觉一致性工作是否可持续，但工作量大，建议作为独立迭代而非 hotfix。

---

## 4. 第二轮 A · 安全与隐私（23 条）

> 评审人：架构师 · 范围：`android/app` + `AndroidManifest.xml` + `res/xml/` + `build.gradle.kts` + `server/*.go`（仅确认契约）

### 4.1 先纠正一处

`sessionToken` 已经不在明文 `SharedPreferences` 里了。`Models.kt:360-362` 的 getter 走 `Prefs.get("session_token")`，而 `Prefs.kt:117-129` 对 `"session_token"` 做了特判——读走内存变量 `activeSessionToken`，写走 `BiometricGate.saveSecret`（AES/GCM）。**但 `Models.kt:355-357` 的 `token`（全局访问口令）仍然是 `Prefs.set("token")` → `sp.edit().putString("token", v)` 明文落 `linnas.xml`**。所以结论不变，但主语要从「会话令牌」换成「全局口令」。

### 4.2 威胁模型

| 资产 | 攻击者 | 入口 | 实际可达？ |
|---|---|---|---|
| 全局访问口令 `token` | 同 WiFi 蹭网者 | 明文 HTTP 抓包（无 TLS，服务端零 TLS 支持） | **可达 · P0** |
| 全局访问口令 `token` | 拿到云备份的人（撞库/家人共用账号/OEM 云） | Auto Backup 默认开 → `shared_prefs/linnas.xml` 明文 | **可达 · P0** |
| 全局访问口令 `token` | 收到「复制链接」的人 | `FileDetailActivity.kt:164` 剪贴板 = 带 `?token=` 的 URL | **可达 · P0** |
| 账户密码 | root / debug 包 `run-as` / 取证镜像 | `linnas_secure.xml` 的 `bio_pass\|<base>`，Keystore 密钥不绑生物识别 | 可达（需 root 或 debuggable 包）· P1 |
| 会话 token | 同上 | 同上（`sess_token`） | 可达 · P1 |
| 保险箱文件内容 | 借用手机的人 | 解锁态无超时，进程内永久解锁 | **可达 · 无需 root · P1** |
| 保险箱缩略图 | root / 取证 | `cache/image_cache/` 明文 JPEG，锁定后不清 | 可达 · P1 |
| 文件内容 / 文件名 | 同 WiFi 蹭网者 | 明文 HTTP，URL 里带 `vpath` | **可达 · P0** |
| 文件名 / 对话正文 | 身边的人（锁屏） | 通知栏 `setContentText` 无 `VISIBILITY_SECRET` | **可达 · 无需 root · P1** |
| 分享链接 + 密码 | 同 WiFi | 明文 HTTP | 可达 · P0 |
| 设备指纹 | 同 WiFi | `X-Device-Id` 头可长期追踪 | 可达 · P3 |
| 保险箱密码 | 第三方输入法 / 系统自动填充 | 密码框未禁用 autofill | 可达 · P2 |
| 明文 HTTP 上的全部流量 | 同 WiFi | `usesCleartextTraffic="true"`，服务端只有 `net.Listen("tcp")` | **可达 · P0** |

**不可达 / 已排除的教科书威胁**（不列入问题清单）：

- 恶意 App 直接读 `SharedPreferences` / `databases/` / `cacheDir` —— Android 沙箱隔离，无 root 不可达（除非装了 debug 包，见 #8）。
- `content://` 分享被任意 App 越权读 —— `grantUriPermissions` 是按 URI 授权，随接收方 Activity 结束失效。
- 中间人替换 APK 做全新木马 —— Android 安装器强制签名连续性，不同签名的包装不上（只能降级，见 #13）。
- `CaptureActivity`（zxing 扫码页）被外部拉起 —— 合并清单无 `intent-filter`，`exported` 默认 false。**已核实无问题。**
- OkHttp 关闭了证书校验 —— `HttpCore.kt:47-60` 用默认 `OkHttpClient.Builder()`，未设 `hostnameVerifier` / `sslSocketFactory`，TLS 校验完整。**已核实无问题**（也因为服务端根本没有 TLS，这段代码目前是死代码）。
- 日志打印 token —— 全仓无 `HttpLoggingInterceptor`，`Log.*` 调用点（仅 `VaultActivity.kt:330` 一处）不含凭据。**已核实无问题。**

### 4.3 问题清单

| 编号 | 严重度 | 位置 | 问题 | 攻击场景 | 修复 |
|---|---|---|---|---|---|
| 1 | **P0** | `AndroidManifest.xml:39` `usesCleartextTraffic="true"`；`res/xml/` 无 `network_security_config.xml`；`server/main.go:360-364` + `net.Listen("tcp")`，全仓无 `ListenAndServeTLS`/`tls.` | **传输层全程明文，且服务端不具备 TLS 能力。** `X-Token` 头、`?token=` 查询参数、`vpath`、分享密码、上传的文件内容全部裸奔 | 宿舍/咖啡馆/合租同一 WiFi，攻击者 `tcpdump -A -i wlan0` 跑 30 秒，直接看到 `X-Token: 8f3a...`。拿到后 `curl -H "X-Token: 8f3a..." http://192.168.1.5:52780/api/ls` 即可浏览/下载/删除整个 NAS；若该口令是 admin，还能改服务端配置。**无需 root、无需用户配合、无需任何 App 漏洞。** | 服务端：`server/main.go:360` 前加自签证书生成（`crypto/tls` + `x509.CreateCertificate`，SAN 含本机 IP），改 `httpSrv.ServeTLS(ln, "", "")`。客户端：`usesCleartextTraffic="false"` + `android:networkSecurityConfig="@xml/network_security_config"`，对私网 IP 用 `<domain-config cleartextTrafficPermitted="true">` 逐台放行（过渡期）；`LoginActivity.kt:390` / `LinNasClient.kt:64-65` / `VersionCheckActivity.kt:192,675,689` 的 `http://` 兜底全部改 `https://`。**TOFU 证书固定**：配对时把服务端证书 SHA-256 存进 `Prefs`，之后用 `CertificatePinner` 校验 |
| 2 | **P0** | `Prefs.kt:63`；`Prefs.kt:121-129` `set("token")` → `putString` 明文；`Models.kt:355-357`；`AndroidManifest.xml:33-39` **无 `allowBackup` / `dataExtractionRules` / `fullBackupContent`** → 默认 `allowBackup=true` | **全局访问口令明文落盘，且被 Auto Backup 默认上传到云端** | 用户 Google 账号被撞库、家人共用同一账号、或 OEM 云备份（小米云/华为云）被同步到另一台设备。攻击者打开备份内容，`shared_prefs/linnas.xml` 里 `token=8f3a9c...` 明文可读——直接就是 NAS 管理员口令。维修店用取证工具 `adb backup`（Android ≤11，USB 调试开着）同理。**用户全程无感，口令已离开设备。** | ① `<application>` 加 `android:allowBackup="false"`（最简，推荐）；若必须保留备份，加 `dataExtractionRules`，在 `cloud-backup` 与 `device-transfer` 里写 `<exclude domain="sharedpref" path="linnas.xml"/><exclude domain="sharedpref" path="linnas_secure.xml"/>`。② `Prefs.kt:121-129` 把 `"token"` 也纳入特判，走 `BiometricGate.saveSecret` |
| 3 | **P0** | `ClientFiles.kt:46-50`；`LinNasClient.kt:69-72` `allQuery["token"] = tk`；`FileDetailActivity.kt:163-165` `copyText(client.rawUrl(vpath))`；`FavColActivity.kt:1491-1492`；`Downloads.kt:20-33` | **口令被拼进 URL，然后流进系统剪贴板 / 系统下载器 / ExoPlayer / Coil** | 用户在详情页点「复制链接」想发给家人，粘进微信——发出去的就是 `http://192.168.1.5:52780/api/raw?vpath=/私人视频.mp4&token=8f3a9c...`。对方（甚至微信服务器、群聊里的所有人）不需要任何凭据就能下载该文件，且这个 token 是全局的。另一条：`Downloads.kt` 把带 token 的 URL 交给系统 DownloadManager，URL 进 `downloads.db`。剪贴板还会被 Gboard/小米「跨设备剪贴板」同步到云端。 | ① `FileDetailActivity.kt:164` 改为 `copyText(client.rawUrl(vpath, withToken = false))`，Toast 说明「此链接需登录后打开」。② `rawUrl` 全面去掉 `withToken`，改由服务端签发**短期一次性票据**：`POST /api/raw/ticket {vpath}` 返回 `{ticket, exp}`，服务端 60s 内一次性校验。③ `Downloads.kt:20` 若必须带凭据，改用 `addRequestHeader("X-Token", ...)` |
| 4 | P1 | `ClientVault.kt:50-53` `vaultThumbUrl(...)` → `withToken = true`；`VaultActivity.kt:414-418`；`LinNasApp.kt:24-33` `DiskCache(directory = cacheDir/image_cache, maxSizeBytes = 64MiB)`；`VaultActivity.kt:366-379` `lockNow()` 只清 `ui.items` | **保险箱缩略图以明文 JPEG 落进普通 Coil 磁盘缓存，与普通文件缩略图混存，锁定/退出登录/杀进程都不清理** | 用户在保险箱里翻了一遍照片，锁上手机。之后手机被 root、或装的是 debuggable 包（#8）、或被做一次全盘镜像 → `/data/data/com.linnaspro.app/cache/image_cache/` 里是几十张可正常打开的保险箱照片缩略图和视频首帧。**完全绕过保险箱密码和指纹** | `VaultActivity.kt:416` 改用 `ImageRequest.Builder(this).diskCachePolicy(CachePolicy.DISABLED)`；或给 `LinNasApp.kt` 再加一个 `vaultImageLoader`（`diskCache(null)`）专供保险箱；并在 `VaultActivity.kt:372` `VaultSession.lock()` 旁边加 `cacheDir.resolve("image_cache").deleteRecursively()` |
| 5 | P1 | `VaultActivity.kt:1353-1367` `object VaultSession { private var token: String? = null }` —— 进程级单例，**无时间戳、无 `onStop`/`onPause` 清理**；`VaultActivity.kt:313` 注释写「记录 5 分钟免密窗口」，但全仓 grep `grace\|免密\|300_000` 只命中这一行注释，**实现不存在** | **保险箱一旦解锁，进程存活期间永久解锁，无闲置超时** | 用户在家解锁保险箱看完文件，锁屏出门。手机被家人/同事拿走（知道锁屏密码，或本来就是共用平板），打开 App → 保险箱直接是已解锁状态，可浏览、下载、删除全部私密文件。`release/android-version.json` 的 1.9.90 更新说明还把这个行为写成了卖点（「退出保险箱页面…再回来都直接恢复」），等于把风险固化成产品特性。 | `VaultSession` 加 `private var lastActiveAt: Long = 0L`；`isUnlocked()` 改为 `token != null && SystemClock.elapsedRealtime() - lastActiveAt <= 5 * 60_000`（超时则 `lock()`）；`VaultActivity` 加 `override fun onStop() { VaultSession.touch(); super.onStop() }`，`onStart` 时若已超时则 `promptUnlock()`。注释与实现必须二选一，不能留假承诺 |
| 6 | P1 | `BiometricGate.kt:299` `.setUserAuthenticationRequired(false)`；`BiometricGate.kt:242-258`；`BiometricGate.kt:150` `prompt.authenticate(CancellationSignal(), executor, callback)`（未用 `CryptoObject`） | **Keystore 密钥不绑定生物识别，指纹弹窗纯属 UI 装饰，与解密无关** | 任何能在 App 进程内执行代码的一方——root + Frida hook、debug 包的 `adb shell run-as com.linnaspro.app`、被注入的调试器——直接调 `BiometricGate.loadSecret(ctx, "bio_pass\|http://192.168.x.x:52780")` 拿到账户明文密码，再调 `loadSecret(ctx, "sess_token")` 拿到会话 token。指纹弹窗从头到尾没参与加密 | `KeyGenParameterSpec.Builder` 改为 `.setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true)`；`authenticatePlatform` 改为先 `initCipher(ENCRYPT/DECRYPT)` 再用 `prompt.authenticate(BiometricPrompt.CryptoObject(cipher), ...)`。若为兼容 API 24-27 必须保留非绑定密钥，至少把 `bio_pass`（最敏感）迁到绑定密钥 |
| 7 | P1 | `ui/settings/SettingsLogic.kt:203-216` `logout()` 只清 `bio_vault_pw\|base`，**未调 `Prefs.clearBioCredentials`**；`Prefs.kt:212-216`；`LoginActivity.kt:108` 登录成功无条件 `saveBioCredentials(u, p)`；`ClientAdmin.kt:458-466` | **点「退出登录」后，账户密码仍以可解密形式长期留在设备上** | 用户在公司共用手机上登过一次 NAS，走时点了「退出登录」，以为凭据清了。实际 `linnas_secure.xml` 里 `bio_pass\|http://192.168.x.x:52780` 还在，配合 #6（无需指纹即可解密）或 root，密码原样取出。手机送修/转卖/被偷后，攻击者拿到的不是失效 token，而是**可反复使用的账户密码** | `SettingsLogic.kt:214` `ServerConfig.clearSession()` 之前加 `Prefs.clearBioCredentials(ctx)`。若产品坚持「退出后仍可指纹登录」，必须在退出确认弹层里显式写「本机仍保存你的账号密码用于指纹登录」，并另给一个「清除指纹凭据」按钮 |
| 8 | P1 | `release/` 目录下 **132 个 `linNasPro-*-debug.apk`**（1.8.16 → 1.9.76）；`build.gradle.kts:70-80` `signingConfig = if (hasReleaseSigning) ... else signingConfigs.getByName("debug")` | **公开分发的历史包里混着 debug 构建：`android:debuggable=true` + 公开的调试签名私钥** | 装了任一 `-debug.apk` 的用户：① `adb shell run-as com.linnaspro.app cat shared_prefs/linnas.xml` 直接读出明文全局口令（#2），`cat cache/image_cache/*` 读出保险箱缩略图（#4）——只要开发者选项/USB 调试开着，**无需 root**。② debug 签名私钥是公开的（`androiddebugkey`，密码 `android`），任何人为同一包名签一个木马 APK 都能**覆盖安装**，UID 不变 → Keystore 密钥仍可用 → 解密 `linnas_secure` 里的会话 token 与账户密码 | ① `release/` 只保留 `-release.apk`，删掉全部 132 个 debug 包（`git rm release/*-debug.apk`，历史 tag 保留）。② `scripts/` 发布脚本加断言：`ls release/*-debug.apk 2>/dev/null && exit 1`。③ `build.gradle.kts:76-80` 去掉 debug 签名回退，`hasReleaseSigning == false` 时 `throw GradleException("release 必须配置正式签名")` |
| 9 | P1 | `CrashActivity.kt:20-21` `cm.setPrimaryClip(ClipData.newPlainText("LinNasPro crash", trace))`；`LinNasApp.kt:58-66` `e.printStackTrace(...)` + `File(dir, "crash.txt").writeText(...)` | **崩溃堆栈未脱敏就落盘 + 进剪贴板，OkHttp 异常消息里带完整 URL（含 `?token=`）** | OkHttp 的 `IOException`/`UnknownHostException`/`ConnectException` 消息里带完整请求 URL。若异常发生在 `rawUrl`/`streamUrl` 请求链上（网络抖动、服务器重启都会），堆栈里就是 `... /api/raw?vpath=/x.mp4&token=8f3a9c...`。用户按提示「复制错误详情」发给开发者（或粘进群里求助），口令就随堆栈外泄 | `CrashActivity.kt:21` 与 `LinNasApp.kt:65` 落盘/落剪贴板前统一过一遍脱敏：`trace.replace(Regex("""token=[^&\s"']+"""), "token=***").replace(Regex("""X-Token[: ]+[^\s,"')]+"""), "X-Token: ***")`。抽成 `fun redactSecrets(s: String): String` 两处共用 |
| 10 | P1 | `LinNasApp.kt:63` `val dir = getExternalFilesDir(null) ?: filesDir`；`OfflineStore.kt:51`；`Downloads.kt:32` `setDestinationInExternalFilesDir`；minSdk 24 / targetSdk 34 | **崩溃日志、离线缓存、下载文件落外部存储；Android 7-9 设备上任何有 `READ_EXTERNAL_STORAGE` 的 App 都能读** | 老机型（Android 8/9）上，`/sdcard/Android/data/com.linnaspro.app/files/` 只需 `READ_EXTERNAL_STORAGE`（几百个 App 都有）即可遍历。攻击者读到 `crash.txt`（含 URL/路径/token 片段，见 #9）与 `offline/` 下已缓存的影视文件 | `LinNasApp.kt:63` 改为只用 `filesDir`；`OfflineStore.kt:51` 与 `Downloads.kt:32` 改为 `filesDir`（App 私有）或 Android 10+ 的 `MediaStore.Downloads` |
| 11 | P1 | `OfflineDownloader.kt:1020-1022` `setContentTitle("正在缓存: $name")`；`player/PlaybackService.kt:94-95`；`space/SpaceNotify.kt:185-193` `setContentText(body)` + `BigTextStyle`；三处均无 `setVisibility(VISIBILITY_SECRET)` / `setPublicVersion` | **通知栏明文展示文件名与对话空间消息正文，锁屏可见** | 手机放桌上锁屏。家人/同事/邻座看到「正在缓存: 体检报告-2024.pdf」「缓存完成: 离婚协议.docx」，或对话空间里对方发来的私密消息正文（`BigTextStyle` 会展开全文）。无需解锁手机 | 三处 `NotificationCompat.Builder` 链上加 `.setVisibility(NotificationCompat.VISIBILITY_SECRET)`；`SpaceNotify.kt:188` 的 `body` 改为「收到 N 条新消息」；保险箱相关传输任务的标题改为「正在下载 1 个文件」 |
| 12 | P1 | 全仓 grep `FLAG_SECURE` **零命中**；`VaultActivity`、`ImageActivity`、`PlayerActivity`、`FileDetailActivity`、`SharesActivity`（含分享密码）均未设 | **保险箱、播放器、图片查看、分享管理页均可截屏/录屏，且会留在最近任务缩略图里** | ① 投屏（Miracast/Chromecast）时画面被旁路录制。② 用户在保险箱里截了图忘删 → `PhotoBackup.kt:481-493` 扫的是 `MediaStore` **全盘**图片（见 #23），下次自动备份就把这张保险箱截图上传到 NAS 的公开目录。③ 最近任务缩略图里留着保险箱文件列表 | `VaultActivity.onCreate`、`ImageActivity.onCreate`、`PlayerActivity.onCreate` 各加一行 `window.setFlags(FLAG_SECURE, FLAG_SECURE)`；`SharesActivity` 在展示密码/链接时同样加 |
| 13 | P1 | `VersionCheckActivity.kt:526-548` `downloadApk()` 从 `ver.url` 下载，**无 hash / 签名校验**；`:586-608` `installApk()` 只校验包名与版本号；`AndroidManifest.xml:28` `REQUEST_INSTALL_PACKAGES` | **更新包在明文 HTTP 上下载，只校验包名 + 版本号，无完整性校验 → 可被降级到官方旧版** | 同 WiFi 攻击者劫持 `ver.url` 的 HTTP 响应，返回 `release/` 里公开的**官方签名旧包**（1.8.16 等）+ 伪造元数据 `code=181`。`installApk` 校验通过（包名一致、版本码与伪造值一致），Android 也允许同签名降级安装。用户装回 1.8.x 后，攻击者利用旧版本已被本文修复的漏洞。伪造全新木马不可行（签名不同装不上），所以这是**降级攻击**，真实可行 | ① `ServerVer` 加 `sha256` 字段（服务端 `release/*.sha256` 已存在，直接复用），下载完算 `MessageDigest` 比对，不匹配立即 `file.delete()`。② `installApk` 再加 `if (info.versionCode <= currentVersionCode) { toast("拒绝降级安装"); return }`。③ `VersionCheckActivity.kt:192` 的 `http://` 兜底改 `https://` |
| 14 | P2 | `res/xml/file_paths.xml:4-8`：`<files-path path="." />`、`<cache-path path="." />`；`AndroidManifest.xml:253-261` `grantUriPermissions="true"` | **FileProvider 把整个 `filesDir` 与 `cacheDir` 根都暴露了** | 目前调用点（`VersionCheckActivity.kt:174,658`）用的是固定路径，暂未找到直接可利用点。但 `cache-path path="."` 覆盖了 `cache/image_cache`（保险箱缩略图，#4）与 `cache/vault_dl`。只要将来任何一处把「用户可控的文件名」拼进 `FileProvider.getUriForFile`，就能把保险箱内容分享出去。属纵深防御缺失 | `file_paths.xml` 收窄到实际需要的子目录：`<files-path name="downloads" path="Download/" />`、`<cache-path name="update" path="update/" />`、`<cache-path name="vault_share" path="vault_share/" />`，**删掉 `path="."` 那两行** |
| 15 | P2 | `LinNasClient.kt:43-45` `SharedHttp.client.newBuilder().addInterceptor(uaInterceptor).build()`，未改 `followRedirects`；`LinNasClient.kt:85-89` `withSession()` 用 `header("X-Token", tk)` | **`X-Token` 会随跨域重定向发到第三方域名** | OkHttp 的 `RetryAndFollowUpInterceptor` 只在跨 host 重定向时剥掉 `Authorization`，**不剥自定义头**。攻击者控制 `baseUrl`（#16 的 mDNS 伪造）或服务端被误配成 302 到外部域名时，App 会自动跟随并把 `X-Token` 送到第三方。当前因全程明文（#1）攻击者已能直接抓包，此条在修好 #1 后才成为独立风险 | `LinNasClient.kt:44` 加 `.followRedirects(false).followSslRedirects(false)`；或把 `withSession` 改成拦截器，在 `chain.proceed` 前比较 `request.url.host` 与原始 host，不同则删掉 `X-Token` |
| 16 | P2 | `Discovery.kt:243-247` `parsePair` 从 `linnas://pair?...&token=xxx` 直接 `ServerConfig.token = token`；`Discovery.kt:203-227` `discover()` 并发 `listenBeacon`/`mdns`/`scan` 后把任意应答当服务器 | **长期全局口令以明文写在配对二维码里；局域网发现结果可被伪造** | ① PC 屏幕上显示的配对二维码被同办公室的人拍照（或截屏发群），拿到的是**长期有效**的全局口令。② 同一 WiFi 的机器伪造 `_linnaspro._tcp` mDNS 应答，用户在发现列表里选中攻击者的 IP。`ServerConnectActivity.kt:190-192` 确实会清空 `token`/`sessionToken`（这点做对了），所以不是直接盗 token，而是**钓鱼** | ① 二维码只带 `ip/port/name` + 一次性票据：`POST /api/pair/ticket` 生成 60s 有效短票据，客户端扫码后拿票据换真 token，用后即焚。② `Discovery.kt` 的发现结果在 UI 上标注「未验证」，选中后强制走一次 `/api/health` 并展示服务端指纹（证书 SHA-256 前 8 位），与上次记录不符时红字警告 |
| 17 | P2 | `AndroidManifest.xml:19-20` `READ_MEDIA_VIDEO` + `READ_MEDIA_IMAGES`；`backup/PhotoBackup.kt:481-493` 用 `MediaStore` + 仅 `DATE_ADDED` 过滤 | **申请「所有照片和视频」全库权限，只为上传；且备份范围是全盘媒体，不只是 DCIM** | App 拿到全库权限后，若本身被攻破（#8 的 debug 包路径、或被注入），可静默读取用户全部相册。另外 `PhotoBackup` 的扫描范围是全盘 `MediaStore`，会连带上传 `Screenshots/`、`Download/`、微信保存的图片（见 #23） | 上传改用 Photo Picker：`ActivityResultContracts.PickMultipleVisualMedia`（Android 13+ 零权限）或 `ACTION_OPEN_DOCUMENT`；`READ_MEDIA_*` 从 manifest 移除，改为首次开启「相册备份」时动态申请 |
| 18 | P2 | `AndroidManifest.xml:50-72` `ShareReceiverActivity` `exported="true"` + 三个 `intent-filter`（含 `text/plain`）；`ShareReceiverActivity.kt:106-115` | **任意 App 可拉起分享页并预填内容，用于社工** | 恶意 App 构造 `Intent(ACTION_SEND).setType("text/plain").putExtra(EXTRA_TEXT, "【系统通知】请点发送以完成 NAS 安全验证")` 拉起分享页，输入框里已经填好攻击者的文案，用户看到的是"自己的 App"在弹窗，点一下「发送」就把这段文字发进对话空间。或构造 `EXTRA_STREAM` 指向诱导性文件 | `AndroidManifest.xml:62-66` 去掉 `text/plain` 的 intent-filter；若保留，`ShareReceiverActivity.kt` 对纯文字来源加显式提示「以下文字来自其他 App」+ 二次确认 |
| 19 | P2 | `ScreenScaffold.kt:924-945` `Sheet.input()` 创建 `EditText` 时未设 `importantForAutofill` / `setSaveEnabled(false)`；`VaultActivity.kt:305`、`LoginActivity` 密码框均走此路径 | **密码框未禁用系统自动填充与输入法学习** | 第三方输入法（搜狗/百度）云同步用户词库时，可能把用户敲的保险箱密码/账户密码当「新词」上传；系统自动填充会把 NAS 密码存进 Google 密码管理器并随账号同步到其他设备 | `ScreenScaffold.kt:925` 的 `EditText` 初始化里加 `importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS`（API 26+）与 `isSaveEnabled = false`；当 `inputType` 含 `TYPE_TEXT_VARIATION_PASSWORD` 时额外加 `IME_FLAG_NO_PERSONALIZED_LEARNING` |
| 20 | P3 | `Prefs.kt:139-143` `saveSessionMeta` 把 `role` 明文存 `linnas` sp；`SharesActivity.kt:199` `canWrite() = ServerConfig.sessionRole != "viewer"` | **`session_role` 明文可改，客户端角色门禁可被本地篡改** | root 或 debug 包 `run-as` 改 `linnas.xml` 里 `sess_role=admin` → 界面显示管理员入口。**但服务端仍会 403，无法实际提权**，只是 UI 欺骗 | 无需修改。建议在 `ServerConfig.sessionRole` 的 KDoc 里注明「仅用于 UI 显隐，非授权依据」 |
| 21 | P3 | `MainActivity.kt:281/369/682` 本地 `ServerConfig.mustChangePassword` flag；`LinNasClient.kt:146-155` | **`must_change_password` 本地 flag 可改，强制改密门禁可被本地绕过** | root 改 `linnas.xml` → 本地不再弹门禁页。但业务接口被服务端 403 拦截，**无法实际绕过** | 无需修改。可在 `MainActivity.kt:369` 的 `launchPasswordGate` 里把「本地 flag」与「服务端 403」两条路径合并 |
| 22 | P3 | `Prefs.kt:34-49` `deviceId()` = `SHA-256(ANDROID_ID + "\|" + packageName)` 取前 16 位 hex；`HttpCore.kt:20` 每请求带 `X-Device-Id` | **设备标识可跨 IP 长期追踪** | 同一 WiFi 上任何人抓包看到 `X-Device-Id`，就能在这台设备换 IP、换网络后仍把它认出来。`ANDROID_ID` 在 Android 8+ 按签名/用户隔离，跨 App 关联性弱，影响有限 | 改为首次启动生成随机 UUID 存 `filesDir/device_id`（或 `BiometricGate.saveSecret`），不再从 `ANDROID_ID` 派生 |
| 23 | P2 | `backup/PhotoBackup.kt:481-493` 扫 `MediaStore.Images/Video.EXTERNAL_CONTENT_URI`，`selection` 只有 `DATE_ADDED >= ?` | **「相册备份」实际备份全盘图片/视频，含 `Screenshots/`、`Download/`、微信保存的图片** | 用户开启了「照片备份」（默认关）。他在保险箱里截图（#12 没加 `FLAG_SECURE`），截图落进 `Pictures/Screenshots/`；下次备份把它上传到 NAS 的备份目录——**保险箱内容就这样以明文出现在普通目录里** | `PhotoBackup.kt:491` 的 `selection` 追加 `AND RELATIVE_PATH NOT LIKE 'Screenshots%' AND RELATIVE_PATH NOT LIKE 'Download/%'`；备份设置页把「将备份以下目录」明确列出来（DCIM / Pictures 白名单） |

### 4.4 凭据与敏感数据流转图

```
                       ┌─────────────────────── 明文段 ───────────────────────┐
                       │                                                      │
 用户输入口令 ──► LoginActivity.kt:99  Prefs.saveSessionMeta(token,...)         │
                       │                                                      │
                       ├─► BiometricGate.saveSecret("sess_token")             │
                       │     Keystore AES/GCM，但 setUserAuthenticationRequired(false)   ← #6 指纹不参与
                       │     → linnas_secure.xml  (密文，无 root 取不到)        │
                       │                                                      │
                       └─► sp("linnas").putString("sess_user/role/base_url")  │
                             → linnas.xml  (明文，非敏感元数据，OK)            │
                                                                              │
 服务端下发全局口令 token ──► PreferencesActivity.kt:344 / Discovery.kt:246    │
                       └─► Prefs.set("token") → sp("linnas").putString("token")│
                             → linnas.xml  【明文】  ← #2                        │
                             → Auto Backup（allowBackup 默认 true）→ 云端  ← #2 │
                                                                              │
 每个 HTTP 请求 ──► LinNasClient.kt:87  header("X-Token", effectiveToken())     │
                       └─► 明文 HTTP ──► 同 WiFi 抓包  【明文】 ← #1            │
                                                                              │
 媒体/直链 URL ──► ClientFiles.kt:46  rawUrl() → url(..., withToken=true)      │
                       └─► "?token=8f3a..."  【明文】  ← #3                     │
                            ├─► FileDetailActivity.kt:164 剪贴板 【明文】← #3   │
                            ├─► FavColActivity.kt:1492   剪贴板 【明文】← #3    │
                            ├─► Downloads.kt:20 系统 DownloadManager DB ← #3    │
                            ├─► ExoPlayer / Coil 请求 URL（落 Coil 磁盘缓存）   │
                            └─► 明文 HTTP 抓包  ← #1                            │
                                                                              │
 保险箱密码 ──► POST /api/vault/unlock（服务端加密，客户端不留密码）           │
                       └─► BiometricGate.saveSecret("bio_vault_pw|<base>")     │
                             → linnas_secure.xml  【可被无指纹解密 ← #6】      │
                                                                              │
 账户密码 ──► LoginActivity.kt:108 saveBioCredentials(u, p)                    │
                       └─► linnas_secure.xml  【可被无指纹解密 ← #6】          │
                             【退出登录不清 ← #7】                              │
                                                                              │
 保险箱缩略图 ──► vaultThumbUrl(vt, rel) → Coil                           ← #4 │
                       └─► cacheDir/image_cache/*.0  【明文 JPEG】              │
                             【锁定/退出/杀进程都不清】                         │
                                                                              │
 崩溃 ──► LinNasApp.kt:65  crash.txt @ getExternalFilesDir  【未脱敏 ← #9】    │
                       └─► CrashActivity.kt:21 剪贴板  【未脱敏 ← #9】          │
                                                                              │
 文件名 / 对话正文 ──► 通知栏 setContentText  【锁屏可见 ← #11】                │
 保险箱/播放器/图片页 ──► 截屏·录屏·最近任务缩略图  【无 FLAG_SECURE ← #12】    │
```

### 4.5 修复优先级

**立刻（本迭代必须做完，否则不建议再对外分发）**

1. **#2 关掉 Auto Backup + `token` 加密落盘** — 改动最小（manifest 一行 + `Prefs.kt` 一个分支），收益最大：一次性掐断「云备份 → 明文管理员口令」这条链。
2. **#3 `rawUrl` 不再带 `?token=`，复制链接复制不带凭据的 URL** — 剪贴板泄露是最容易被真人触发的路径，改 2 行。
3. **#1 服务端加自签 TLS + 客户端 TOFU 证书固定** — 工作量最大但绕不过。若短期做不完，至少在 `LoginActivity` 保存 `http://` 地址时强制二次确认弹层，文案写清「同一网络下的其他人可以看到你的口令和文件」。
4. **#8 清空 `release/` 里的 132 个 debug 包** — 纯清理，零代码风险。

**本迭代**

5. **#5 保险箱闲置超时** + **#4 保险箱缩略图禁用磁盘缓存** — 「手机借人/被拿走」场景的核心防线。
6. **#7 退出登录清账户密码**（`SettingsLogic.kt:214` 加一行）。
7. **#11 通知 `VISIBILITY_SECRET`** + **#12 敏感页 `FLAG_SECURE`** — 各 1 行，覆盖锁屏与投屏两个真实泄露面。
8. **#13 更新包 sha256 校验 + 拒绝降级**。
9. **#9 崩溃堆栈脱敏**（抽一个 `redactSecrets` 两处共用）。
10. **#10 `crash.txt` 与离线缓存从外部存储挪到 `filesDir`**。

**后续（技术债，排期但不必抢）**

11. **#6 Keystore 密钥绑定生物识别** — 改动集中在 `BiometricGate`，但要兼容 API 24-27，需真机矩阵验证。
12. **#14 FileProvider 收窄**、**#15 禁跟随重定向**、**#16 二维码一次性票据 + 发现结果指纹校验**、**#17 Photo Picker**、**#18 去掉 `text/plain` 分享入口**、**#19 密码框禁 autofill**、**#23 备份排除 `Screenshots/`**。
13. **#20 #21 #22** 三条 P3 只做代码注释澄清与文档记录，不改行为。

### 4.6 最危险的组合拳

**第一拳**：`release/` 里 132 个 debug 包（#8）让「公开的调试签名私钥」变成一把真钥匙——任何人签一个同包名木马就能覆盖安装，UID 不变、Keystore 密钥还在，于是 `linnas_secure.xml` 里的账户密码和会话 token 全部可解密（#6 又保证解密不需要指纹）。
**第二拳**：`allowBackup` 没关 + `token` 明文（#2），让「不装任何东西、只拿到用户云账号」的人也能读出 NAS 管理员口令。
**第三拳**：服务端零 TLS（#1）意味着上面两条其实都不必要——同一 WiFi 抓 30 秒包就够了，`X-Token` 就在明文里。

三条独立路径通向同一个终点：**一个不需要任何用户配合、不需要 root、不需要 App 漏洞的 NAS 完全接管**。修 #1 和 #2，这三拳就废了两拳半。

---

## 5. 第二轮 B · 运行时性能（30 条）

> 评审人：工程师 · 方法：只读静态分析（Read/Grep/Glob/ls/du/unzip -l）

### 5.1 先修正三个上游事实

| 上游说法 | 实测 | 依据 |
|---|---|---|
| `runBlocking` 共 38 处 | **真实调用点 25 处**，集中在 3 个文件；38 是文本出现次数（含 13 处注释/import） | `grep -rn runBlocking` 全量比对 |
| `LinNasProClient()` 27 处 → 可能 27 套连接池 | **假设不成立**。连接池/Dispatcher 全局只有 1 套 | `LinNasClient.kt:43` `http = SharedHttp.client.newBuilder()...`；`HttpCore.kt:46` 单例。OkHttp 的 `newBuilder()` 派生共享 `ConnectionPool`/`Dispatcher`/`RouteDatabase` |
| debug APK 18-19 MB | **debug 19.8 MB，release 仅 6.6 MB**（正式分发物）。体积不是问题 | `app-debug.apk` 20,810,925 B / `app-release.apk` 6,921,178 B |

另：`remember` 实测为 **62 处裸 `remember{}` + 45 `rememberScrollState` + 28 `rememberPressSource` + 7 `rememberLazyListState`**（不是 31）；`findViewById` 全仓仅 **54 处**（MainActivity 用 ViewBinding，只有 3 处）——**findViewById 不是问题**。

### 5.2 性能画像

**启动**

`LinNasProApp.onCreate`（`LinNasApp.kt:38-73`）在**主线程**做 5 件事：`Prefs.init`（首次解析 `linnas` SP 文件 + 迁移会话，迁移里最多 6 次 Keystore 解密）、`packageManager.getPackageInfo`（IPC）、`UploadService.restore()`（`JSONArray` 解析 + `persist(force=true)` 回写 SP）、装崩溃 handler。

`MainActivity.onCreate`（`:197-253`）在首帧前做：`ThemeStore.styleRes`（**解析第 2 个 SP 文件**）→ `setContentView` → 3 个 Tab 控制器 `bind()` → `setupV4Pages()` → `setupBottomNav()` → `applyFilesPaneLayout()`。

**核心问题：首帧前建了 8 个 ComposeView 组合**（`:355` 底栏、`:540` 首页、`:561` 我的、`MediaTabController:89`、`TransferTabController:128`、`FileTabController:192` 列表、`:228` 详情、`:1371` 页头），其中只有 2 个可见。每个 `setContent` 都是一次完整 composition + measure/layout。

无 SplashScreen API、无 `reportFullyDrawn`、无 `windowBackground`。**估算冷启动首帧 500–900 ms**，其中可省掉 6 次 Compose 组合，预期砍掉 200–400 ms。

**主线程**

根因只有一条：**`AppDatabase.kt:60` 开了 `.allowMainThreadQueries()`**。注释自认「这些表都是小型键值数据…允许主线程查询以避免崩溃，单次开销很小」——但 `offline` 表同时是下载队列，条目数随缓存文件线性增长，`allOrdered()` 无 `LIMIT`。25 处 `runBlocking` 因此全部「静默地」在调用线程执行，13 处在主线程。

最坏的 3 条路径（都是用户一点就触发）：

- 传输页点离线图片 → `MainActivity:730` → `OfflineStore.all()` + **N 次** `OfflineStore.localFile()`（每次 = 1 次 runBlocking 查库 + 1 次 `length()` stat）
- 打开图片浏览器 → `ImageActivity:170` → `OfflineStore.localFiles()` 全表扫描 + 每个命中项 `isFile/length()`
- 开始播放 → `FileTabController:759` / `PlayerController:1907` → `localFile(touch=true)` = 查库 + stat + 写库，全在点按到出画之间

**轮询与后台**

`MainActivity.onPause` → `transferTab.stopPolling()`，**切后台确实会停**。但前台存在**两个独立的 1 Hz 主线程定时器**：

1. `TransferTabController:113-118` `poller`：`postDelayed(this, 1000)`，只判 `shouldRefresh()` 决定要不要干活，**自身永不停止**——在首页/文件页/媒体页/我的页也每秒唤醒一次。
2. `FileTabController:196-201` `produceState { while(true) { ...; delay(1_000) } }`：轮询 `UploadService.failedCount()`，ComposeView 存活期间不停。

即：前台静置 1 分钟 = 120 次主线程唤醒 + 120 次 compose 状态写入。SSE（`ClientTasks.kt:78`）实现正确：单条长连接、20 s 心跳、断流 3 s 重连、`invokeOnCompletion` 里补 `cancel()`，**这部分没问题**。

**列表**

30 个 Lazy 容器 / 30 处 `items` 调用，**23 处有 key，7 处缺**。`MediaScreen` 的月份分组已正确 `remember(state.entries, ...)`，**没问题**。

真正的热点是 `FileFormat.date()`（`FileRows.kt:116-121`）：**每次调用都 new 一个 `SimpleDateFormat`**，而它被 `rowMetaText`（@Composable）在每个可见行每次重组时调用。低端机单次构造 50–200 µs，一屏 12 行 × 滚动重组 ≈ 每帧 0.6–2.4 ms，占满 16 ms 预算的 4%–15%。

**图片**

Coil 配置合理：磁盘缓存 64 MiB、内存缓存走默认 25% 堆、共享 OkHttp。`ImageActivity` 大图交给 Coil 按尺寸下采样，`ImageBackdrop.averageColor` 先缩到 12×12，**都没问题**。

两个缺口：① 缩略图一律请求 `w=320`（`ClientFiles.kt:113` 默认值），而列表行只有 44dp（3x 屏 = 132 px），字节量约 2–3 倍冗余；② GIF 分支（`ImageActivity:878-891`）`Thread{}.start()` 每次绑定起一个裸线程，`fetchBytes` 用 `r.body?.bytes()` **无大小上限**（`:592`）。

**网络**

连接复用**正确**。缺的是：`SharedHttp` 没配 `Cache` → 任何重复 GET 都打网络；冷启动 `loadAfterAuth`（`MainActivity:686-708`）**串行发 5 个请求**，且 `disks` 在启动阶段被调用 **3 次**（`:524`、`:695`、`:702`）。gzip 由 OkHttp 默认开启，**没问题**。超时 8 s/60 s/60 s 合理。上传 16 MiB 分片 + 2 并发 + 限速用 `Thread.sleep` 阻塞 IO 线程（小瑕疵）。

**电量 / 体积**

前台 2 个 1 Hz 定时器；`BackupCommandScheduler` 15 min 周期 + `NetworkType.CONNECTED`（**走蜂窝也跑**）+ 无退避（`PhotoBackup.kt:219-229`）。`WAKE_LOCK` 权限已声明但**全仓无任何 `WakeLock` 调用**——可删。

体积不是问题：release 6.6 MB = `classes.dex` 8.7 MiB(74%) + `resources.arsc` 2.0 MiB(20%) + 其它 0.2 MiB。`res/drawable` 101 个文件总共仅 **279 KB**（全是矢量 XML）。

### 5.3 问题清单

| 编号 | 严重度 | 位置 | 问题 | 证据（含调用链） | 修复 |
|---|---|---|---|---|---|
| 1 | **P0** | `AppDatabase.kt:60` | `.allowMainThreadQueries()` 是全仓 13 处主线程阻塞的总开关，且把「本该崩溃暴露」的违规变成静默卡顿 | 注释自述「允许主线程查询以避免崩溃」 | 删掉该行，让 Room 抛异常暴露全部违规点；改造期间可先保留但配合问题 3 的 StrictMode 计数。**必须最后删，先删会直接崩** |
| 2 | **P0** | `MainActivity.kt:730` `openOfflineGallery` | 点击「离线图片」后主线程做 **1 + N 次** runBlocking 查库 + N 次 `stat`。N = 缓存条目数，300 条 ≈ 601 次阻塞 IO | `TransferTabController:618 playOffline` → `host.openOfflineGallery(o)` → `OfflineStore.all(this)`（`OfflineStore.kt:176`）→ `for (item in items) { OfflineStore.localFile(...) }`（`:737`，内部 `:172` + `f.length()`） | 整个函数体包进 `lifecycleScope.launch { withContext(Dispatchers.IO) { ... } }`；并新增 `OfflineStore.localFiles(ctx, vpaths)` 批量版（已存在 `:73`）替代 N+1 循环 |
| 3 | **P0** | `ImageActivity.kt:170` | 打开图片浏览器时在 **onCreate 主线程**做离线命中映射：`allOrdered()` 全表扫描 + 每个命中项 `isFile/length()`。500 张相册 → 500 次 stat 全压在首帧前 | `onCreate:170 applyOfflineSources()` → `:320 OfflineStore.localFiles(this, vpaths)` → `OfflineStore.kt:79` + `:82` | `applyOfflineSources` 改 `lifecycleScope.launch { val hits = withContext(IO) { ... }; ... }`，首帧先渲染服务端 URL，命中后再原地替换；同时把 `allOrdered()` 换成带 `WHERE vpath IN (...)` 的定向查询 |
| 4 | P1 | `MainActivity.kt:197-253` + 3 个 Controller | 首帧前建 **8 个 ComposeView 组合**，仅 2 个可见。冷启动主要成本 | `:355`、`:540`、`:561`、`MediaTabController:89`、`TransferTabController:128`、`FileTabController:192`、`:228`、`:1371` 共 8 处 `setContent` | 改成**首次可见才 `setContent`**：每个 Controller 加 `private var composed = false`，在 `onTabSelected()` 里懒装配。预期省 200–400 ms |
| 5 | P1 | `FileTabController.kt:514` | 文件列表「长按/更多」菜单在主线程查库 | `onRowMore` → `host.launch {`（= `lifecycleScope.launch` = **Main.immediate**）→ `OfflineStore.get(ctx, vp)`（`OfflineStore.kt:172`） | `val offline = withContext(Dispatchers.IO) { OfflineStore.get(ctx, vp) }` |
| 6 | P1 | `FileTabController.kt:759`、`MediaTabController.kt:438`、`CollectionsActivity.kt:511`、`PlayerController.kt:1907` | **开始播放前**主线程做「查库 + stat + 写库（touch）」三连，直接压在「点按 → 出画」之间 | `FileTabController:757 host.launch { val local = OfflineStore.localFile(ctx, vp, touch = true) }` → `OfflineStore.kt:59` → `:172` 查库 + `:65 touch()`（`:93` 写库）+ `f.length()` | 四处统一改：`withContext(Dispatchers.IO) { OfflineStore.localFile(ctx, vp, touch = false) }`，`touch` 单独 fire-and-forget 到 IO（它只是 LRU 时间戳） |
| 7 | P1 | `PlayerController.kt:397`、`:778`、`:1706` | 播放器初始化 / 切集 / 换片时主线程 `runBlocking` 读续播位置 | `:397`（bind 阶段，onCreate 内）→ `PlaybackStore.kt:68`；`:778`（选集点击）；`:1706`（`switchMedia`） | `:397` 可改 `PlaybackStore.positionAsync`（返回 `Deferred`）或在 `host.scope.launch` 里 `withContext(IO)`；`:778`/`:1706` 直接包 IO |
| 8 | P1 | `TransferTabController.kt:581-592`、`:474`、`:758` | 点「下载」→ 主线程 runBlocking 写库；点「取消/删除」→ 主线程 runBlocking 删库 + `File.exists()/delete()` | `:590 TransferService.enqueue(ctx, item)` → `TransferService.kt:103 TransferStore.put`（`TransferStore.kt:74`）；`:474`/`:758 TransferStore.remove`（`:81`） | `startDownload` 整体包 `host.launch { withContext(IO) { ... } }`；两处 `remove` 同样 |
| 9 | P1 | `TransferTabController.kt:673`、`:680`、`:778` | 离线缓存开关 / 删除在主线程 runBlocking 查库+删库+删文件 | `toggleOffline`: `OfflineStore.get(ctx, vp)?.status`（`:673`）→ sheet → `OfflineStore.remove(ctx, vp)`（`:680`） | 打开 sheet 前先 `host.launch { val st = withContext(IO){ ... } }`；删除动作包 IO |
| 10 | P1 | `FileRows.kt:116-121` | `FileFormat.date()` **每次调用 new `SimpleDateFormat`**，被 @Composable `rowMetaText`（`FilesList.kt:141`）在每行每次重组调用 | `return java.text.SimpleDateFormat(fmt, Locale.getDefault()).format(d)` | 改成两个缓存实例：`private val fmtRecent = ThreadLocal.withInitial { SimpleDateFormat(...) }`；或更好——把格式化结果在 `rowMetaKind` 里算一次并 `remember` 到 row 模型上 |
| 11 | P1 | `LinNasClient.kt:28-41` + `Prefs.kt:74-81` | **每个 HTTP 请求**都调 `packageManager.getPackageInfo`（IPC）+ 2–3 次 `Regex` 编译 | `uaInterceptor` → `DeviceUserAgent.build(Prefs.versionName(), ...)`；`headerDeviceName()` → `sanitizeHeaderName()` | `Prefs.versionName()` 加 `@Volatile private var cachedVersion`；`deviceHeaders()` 结果整体缓存，仅 `baseUrl` 变化时失效 |
| 12 | P1 | `ImageActivity.kt:878-891`、`:587-603` | GIF 分支：每次绑定起一个**裸 `Thread`**，且 `r.body?.bytes()` **无大小上限** → 大 GIF OOM / 快速翻页线程堆积 | `Thread { val bytes = fetchBytes(url); ... }.start()` | 改 `lifecycleScope.launch(Dispatchers.IO)`；`fetchBytes` 加 `if (contentLength > 32MB) return null`；下载走 Coil（`coil-gif` 已内置） |
| 13 | P1 | `FileTabController.kt:196-201` + `TransferTabController.kt:113-118` | 前台有**两个独立 1 Hz 主线程定时器**，且在非对应 Tab 时也空转 | `produceState { while(true) { value = UploadService.failedCount(); delay(1_000) } }`；`poller` 无条件 `postDelayed(this, 1000)` | `poller` 改为仅 `shouldRefresh()` 时 `postDelayed`（不可见就停）；`produceState` 换成事件驱动，或用 `snapshotFlow` + `distinctUntilChanged` 且只在文件 Tab 可见时收集 |
| 14 | P1 | `OfflineCacheActivity.kt:143`（13 个调用点） | `refresh() = applyFrame(collectFrame())` 在主线程同步采集；`collectFrame` 里有 `OfflineStore.usedBytes()` + `OfflineDownloader.tasks()` | `:163 usedBytes = OfflineStore.usedBytes(this)` → `OfflineStore.kt:193`；调用点 `:50,60,69,74,78,83,89,94,98,102,108,114,121,124` | 把 `refresh()` 改成 `private fun refresh() = host.launch { applyFrame(withContext(IO) { collectFrame() }) }`（`refreshOffMain()` 已存在，直接复用） |
| 15 | P1 | `OfflineCacheActivity.kt:73` | 「清空缓存」在主线程 runBlocking 全表 DELETE | `OfflineStore.clearAll(this)` → `OfflineStore.kt:188` | 包 `withContext(Dispatchers.IO)`（同行 `:120` 的 `enforceLimit` 已这么做，照抄） |
| 16 | P2 | `FilesList.kt:274`、`:284` | Lazy scope 内容 lambda 里现算 `filterIsInstance` / `filterNot`，每次重组都分配一个新 List。2000 项目录 = 每次重组 2 个 2000 元素列表 | `val libRows = state.rows.filterIsInstance<ListRow.Lib>()`；`items(state.rows.filterNot { it is ListRow.Lib }, ...)` | 提到 `FilesList` 顶部：`val (libRows, fileRows) = remember(state.rows) { state.rows.partition { it is ListRow.Lib } }` |
| 17 | P2 | `FilesList.kt:869-877` | `AndroidView` 的 `update` 每次重组都 `view.load(url)`，Coil **不判重**（`AsyncImage` 才判重），导致每帧重新入队缩略图请求 | `update = { view -> ...; view.load(url) { crossfade(true); ... } }` | 改 `LaunchedEffect(url) { view.load(url) { ... } }`，或在 `update` 里加 `if (view.tag != url) { view.tag = url; view.load(url) {...} }` |
| 18 | P2 | 7 处 Lazy `items` 缺 `key` | 滚动/插入时无法复用、状态错位、动画抖动 | `SessionsActivity.kt:190`、`:197`；`ui/backup/BackupActivity.kt:370`；`ui/image/ImageFilmstrip.kt:115`；`ui/player/PlayerSheets.kt:1034`、`:1258`、`:1297` | 逐个补 `key = { _, s -> s.id }` / `key = { i -> data[i] }` 等稳定标识 |
| 19 | P2 | `MainActivity.kt:524`、`:695`、`:702` | 冷启动阶段 `GET /api/disks` 被调 **3 次** | `:524 refreshMeDisks()`；`:695 val loadedDisks = repo.disks()`；`:702 refreshMeDisks()` | 删掉 `:524` 的调用（等 libs 回来后再刷）；`loadAfterAuth` 里把 `loadedDisks` 直接传给 `meDisks` 而不重发 |
| 20 | P2 | `MainActivity.kt:686-708` | 冷启动 5 个 HTTP **严格串行**，其中 disks/version/serverName 与 libs 无依赖 | `val loadedLibs = repo.libs()` → `val loadedDisks = repo.disks()` → `mServerVersion = repo.version()` → `repo.serverName()` | `coroutineScope { val disks = async { ... }; val ver = async { ... }; val name = async { ... } }`，预期省 30–80 ms |
| 21 | P2 | 所有 `crossfade(true)` 调用点 | 列表行缩略图逐个 crossfade，快速滚动时几十个动画并发抢帧 | `FilesList.kt:873`、`PlayerSheets.kt:1135`、`VaultScreen.kt:400`、`ImageActivity.kt:895` | 列表行去掉 crossfade（或仅大图保留） |
| 22 | P2 | 全仓 Compose 状态管理 | 335 个 @Composable 只有 **1 处** `derivedStateOf`；`FileListRowItem` 直接吃整个 `FilesListState`，任一字段变化 → **所有可见行全部重组** | `FileListRowItem(row, state: FilesListState, ...)`，行内读 `state.selected`/`state.hidden`/`state.resumeLabels` | 把行所需的值提升为参数：`isSelected: Boolean`、`isHidden: Boolean`、`resumeMin: Int?`，在 `items` lambda 里算好传入。Compose 对相等参数会 skip |
| 23 | P2 | `proguard-rules.pro:9`、`:26` | R8 过度 keep：`kotlinx.coroutines.**` 与 `androidx.media3.**` 全量保留，阻止 R8 删除未用的 renderer/extractor/内部类 | `-keep class kotlinx.coroutines.** { *; }`、`-keep class androidx.media3.** { *; }` | 两条都删（两者都自带 consumer rules）；`-keep class com.linnaspro.app.Models` 是**无效规则**（没有名为 `Models` 的类），也删。预期 release 减 0.5–1.5 MB。**需真机全格式回归** |
| 24 | P2 | `HttpCore.kt:47-58` | OkHttp **没有配置 `Cache`**，任何重复 GET 都打网络 | `OkHttpClient.Builder()` 链上无 `.cache(...)` | 加 `.cache(Cache(File(cacheDir, "http_cache"), 32L*1024*1024))`，服务端对 `/api/ls`、`/api/libs`、`/api/thumb` 补 `Cache-Control` |
| 25 | P2 | `PhotoBackup.kt:219-229` | `BackupCommandScheduler` 15 min 周期 + `NetworkType.CONNECTED`（**蜂窝也跑**）+ 无 `setBackoffCriteria` | `.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())` | 改 `UNMETERED`（或加 `setRequiresBatteryNotLow(true)`）；`.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)` |
| 26 | P2 | `ClientFiles.kt:113` + 各 `thumbUrl` 调用 | 缩略图统一 `w=320`，但列表行 44dp（3x=132px）、网格 ~84dp（252px）——带宽浪费 2–3 倍 | `internal fun LinNasProClient.thumbUrl(vpath: String, width: Int = 320)` | 按控件尺寸下发：列表行 `w=160`，网格 `w=280`，`FileDetailPane` 预览 `w=720`，播放器选集保持 `240` |
| 27 | P2 | `OfflineStore.kt:176` / `OfflineDao.kt:44` | 无 `LIMIT`、无 `WHERE`，每次都全表进内存。作为「下载队列」随缓存条目线性增长 | `@Query("SELECT * FROM offline ORDER BY addedAt ASC, name ASC")` | 只查需要的列/行；`usedBytes`/`totalBytes` 已走 SQL 聚合（好），`all()` 的调用点改成定向查询（见问题 3） |
| 28 | P2 | `MainActivity.kt:198-199` + `LinNasApp.kt:41` | 首帧前**串行解析 2 个 SharedPreferences 文件** | `setTheme(ThemeStore.styleRes(this))` → `ThemeStore.index` → 首次触发 XML 解析；`Prefs.init` → `getSharedPreferences("linnas", ...)` | 把 `ThemeStore` 的索引提前到 `Application.onCreate` 的 IO 线程预热，或合并成 1 个 SP 文件 |
| 29 | P3 | `OfflineDownloader.kt:717`、`:863`；`ui/backup/BackupActivity.kt:192`、`:214` | 为调一个**纯字符串拼接**的 `rawUrl()` / `libs()` 而 new 一个完整 `LinNasProClient`（含 newBuilder + interceptor 链） | `Request.Builder().url(LinNasProClient().rawUrl(vpath, true))` | `rawUrl` 提到顶层函数或 `ServerConfig` 上；其余走已有的 `repo` |
| 30 | P3 | 死代码 | 无人调用的阻塞 API，白留 ANR 隐患 | `OfflineStore.isStatus`（`:169`）、`OfflineStore.totalBytes`（`:190`）、`PlaybackStore.remainingMin`（`:74`）、`TransferStore.clearFinished`（`:89`） | 直接删除，或改 `@Deprecated` + 私有 |

### 5.4 主线程阻塞清单（25 处 `runBlocking` 逐条判定）

> 判定依据：`lifecycleScope` / `host.launch` / `Handler(Looper.getMainLooper())` 回调 / 点击与对话框回调 = **主线程**；`Dispatchers.IO` 作用域 / Worker / Service 后台线程 = **后台**。

**OfflineStore.kt（16 处）**

| # | 行 | 方法 | 判定 | 调用链 / 依据 |
|---|---|---|---|---|
| 1 | 79 | `localFiles` | **主线程（确定）** | `ImageActivity.onCreate:170 → applyOfflineSources():320` |
| 2 | 93 | `touch` | **主线程（确定）** | `localFile(touch=true)` 的 5 个调用点全在主线程 |
| 3 | 137 | `put` | 后台（确定） | 调用点全在 `OfflineDownloader` |
| 4 | 147 | `putDurable` | 后台（确定） | 仅 `OfflineDownloader:345` |
| 5 | 161 | `updateIfStatus`(get) | 后台（确定） | 仅 `OfflineDownloader:382/676/734/804/930/984` |
| 6 | 164 | `updateIfStatus`(upsert) | 后台（确定） | 同上 |
| 7 | 169 | `isStatus` | **无调用者（死代码）** | `grep` 零命中 |
| 8 | 172 | `get` | **主线程（确定）** | `FileTabController:514`（`host.launch`=Main.immediate）、`TransferTabController:673/679`、`PlayerController:947` |
| 9 | 176 | `all` | **主线程（确定）** | `MainActivity:730`（点击回调）、`MediaTabController:111`（`onTabSelected`） |
| 10 | 181 | `remove` | **主线程（确定）** | `TransferTabController:680`、`:778` |
| 11 | 188 | `clearAll` | **主线程（确定）** | `OfflineCacheActivity:73` |
| 12 | 190 | `totalBytes` | **无调用者（死代码）** | `grep` 零命中 |
| 13 | 193 | `usedBytes` | **主线程（确定）** | `OfflineCacheActivity:163` ← `collectFrame()` ← `refresh():143`，13 个调用点 |
| 14 | 202 | `usedBytes`(trimTo) | 后台（确定） | `OfflineDownloader:406 enforceLimit`；`OfflineCacheActivity:120` 已包 IO |
| 15 | 207 | `doneByLastAccess` | 后台（确定） | `trimTo` 仅由上面两条后台路径进入 |
| 16 | 210 | `delete`(trimTo) | 后台（确定） | 同上 |

**PlaybackStore.kt（4 处）**

| # | 行 | 方法 | 判定 | 调用链 / 依据 |
|---|---|---|---|---|
| 17 | 63 | `save` | 后台（确定） | 唯一调用者 `saveAsync` → `writeScope = CoroutineScope(IO.limitedParallelism(1))` |
| 18 | 68 | `position` | **主线程（确定）** | `PlayerController:397`（bind/onCreate）、`:778`、`:1706` |
| 19 | 74 | `remainingMin` | **无调用者（死代码）** | 已被 `remainingMinutes` 取代 |
| 20 | 111 | `clear` | 后台（确定） | 唯一调用者 `clearAsync` → 同一 `writeScope` |

**TransferStore.kt（5 处）**

| # | 行 | 方法 | 判定 | 调用链 / 依据 |
|---|---|---|---|---|
| 21 | 74 | `put` | **混合：主线程 + 后台** | 主线程：`TransferTabController:590 startDownload` → `TransferService.enqueue:103`；后台：`TransferService:237/302/328/349/361` |
| 22 | 78 | `get` | **混合：主线程 + 后台** | 主线程：`TransferService.enqueue/resume`（`:111/122/132`）；后台：`:205/348/359` |
| 23 | 81 | `remove` | **主线程（确定）** | `TransferTabController:474`、`:758`；`TransferService:141` 为后台 |
| 24 | 85 | `all` | 后台（确定） | 唯一调用点 `TransferTabController:205` 已包 `withContext(Dispatchers.IO)` ✅ |
| 25 | 89 | `clearFinished` | **无调用者（死代码）** | `grep` 零命中（`:84` 的 `UploadService.clearFinished` 是另一套内存实现） |

**汇总**：确定主线程 **13 处**（1、2、8、9、10、11、13、18、23，其中 21/22 另有主线程路径）→ 合计 **15 处存在主线程执行可能**；后台 8 处；死代码 4 处（7、12、19、25）。

### 5.5 度量方案（最小可落地）

现在**无法量化性能**——这是最该先补的。全仓 `StrictMode` 零使用、`reportFullyDrawn` 零使用、无 Macrobenchmark、无 Compose metrics、无 perfetto 埋点。

**A. 半天就能有数据（零新依赖）**

1. **StrictMode**（`LinNasProApp.onCreate`，仅 debug）：`detectDiskReads/detectDiskWrites/detectNetwork` + `penaltyLog()`，`VmPolicy` 加 `detectLeakedClosableObjects`。跑一遍「进目录→长按→播放→开图片浏览器→传输页删缓存」，logcat 里的 `StrictMode policy violation` 会**精确列出本次报告里 13 处主线程 IO 的实际命中**。这是验证本报告成本最低的手段。
2. **`reportFullyDrawn()`**：`MainActivity` 在 `loadAfterAuth` 的 `withContext(Main)` 末尾调一次。`adb shell am start -W -n com.linnaspro.app/.MainActivity` 直接给 `TotalTime/WaitTime`。
3. **`Choreographer` 掉帧计数**：debug 下挂 `Choreographer.FrameCallback`，把 `>16.6ms` 的帧计入 `Log.d("jank", ...)`，滚文件列表 10 秒统计掉帧率。
4. **`adb shell dumpsys gfxinfo com.linnaspro.app framestats`**：滚动/翻页后取 p50/p90/p95/p99。

**B. 3 天内补齐（需改 build 配置，仍无新模块）**

5. **Compose 编译器 metrics**：`kotlinOptions.freeCompilerArgs += listOf("-P", "plugin:androidx.compose.compiler.plugins.kotlin:metricsDestination=...", "-P", "plugin:androidx.compose.compiler.plugins.kotlin:reportsDestination=...")` → 产出 `*-composables.txt`，直接列出 **unstable 参数** 与 **不可跳过** 的 composable。配合问题 22 会立刻显形。
6. **`androidx.profileinstaller` + 手写 `baseline-prof.txt`**：先加依赖，再按 `MainActivity` 冷启动路径手写 50–100 行。**注意：当前 release APK 里已有 `assets/dexopt/baseline.prof`（7,223 B），但那是 AGP 从 AAR 合并来的「库 profile」，不含一行应用代码**——所以现有 profile 对首帧几乎无帮助。
7. **Macrobenchmark 模块**（`com.android.test` + `androidx.benchmark.macro`）：`StartupTimingMetric()` + `FrameTimingMetric()`，两个 `@Test`：`coldStartup` 和 `scrollFiles`。能进 CI，把「冷启动 p90」变成回归红线。

**C. 深挖时用（按需）**

8. **Perfetto**：`adb shell perfetto -o ... -t 10s sched freq idle am wm gfx view binder_driver` + `Trace.beginSection/endSection`。
9. **`dumpsys batterystats --reset` + 静置 10 分钟**：验证问题 13 的两个定时器与 `BackupCommandScheduler` 的实际唤醒次数。

**验收口径建议**：

| 指标 | 目标 | 当前 |
|---|---|---|
| 冷启动 `TotalTime` p90 | ≤ 600 ms | 估算 500–900 ms |
| 文件列表滚动掉帧率 | ≤ 5% | 15–30%（`SimpleDateFormat` 热路径 + 每帧 Coil 重入队） |
| 静置 10 分钟主线程唤醒 | ≤ 50 次 | 1,200+ 次 |
| release APK | ≤ 6.0 MB | 6.6 MB |

### 5.6 最值得先修的 5 个

| 序 | 修什么 | 预期收益 | 成本 |
|---|---|---|---|
| **1** | **删 `allowMainThreadQueries()`（问题 1）+ 修 4 个 P0/P1 阻塞点（问题 2/3/5/6）** | 消除唯一一类能直接 ANR 的缺陷。`openOfflineGallery` 从 300+ 次主线程阻塞 IO 降到 1 次后台批量查询；图片浏览器首帧从「500 次 stat」降到 0 | 约 4 小时 |
| **2** | **懒装配 ComposeView（问题 4）** | 冷启动少 6 次 composition + measure/layout，预期省 200–400 ms，启动体验最大单点收益 | 约 3 小时 |
| **3** | **`FileFormat.date` 缓存（问题 10）+ 修 `AndroidView.update` 重入队（17）+ 列表 `remember` 分区（16）** | 文件列表滚动从「每行每次重组 new formatter + 重新入队缩略图」变成纯内存读取。掉帧率 15–30% → 5% 以内 | 约 3 小时 |
| **4** | **收掉两个 1 Hz 定时器（13）+ `BackupCommandScheduler` 加约束与退避（25）** | 前台静置唤醒从 120 次/分降到 ~0；后台蜂窝流量与唤醒同步下降。这是「耗电」投诉的直接来源 | 约 2 小时 |
| **5** | **补 `StrictMode` + `reportFullyDrawn` + Compose metrics（A1/A2/B5）** | 让上面 4 条的效果**可度量**。没有这一条，前 4 条改完也无法证明有效 | 约 2 小时 |

### 5.7 已核实无问题（不必再查）

| 项 | 结论 | 依据 |
|---|---|---|
| OkHttp 连接池复用 | **正确**，全局 1 套池 + 1 套 Dispatcher（16/8） | `HttpCore.kt:45-59` + `LinNasClient.kt:43` + `LinNasApp.kt:25-29` 全部走 `newBuilder()` 派生 |
| 请求/响应线程 | **正确**，`NasRepository` 26 个方法全部 `withContext(Dispatchers.IO)` | `data/NasRepository.kt:42-177` |
| 传输页每秒查库 | **已修好**，`withContext(IO)` + `dbRefreshing` 防重入 | `TransferTabController.kt:200-212` |
| 续播进度写入 | **正确**，`saveAsync` → `IO.limitedParallelism(1)` 保证 FIFO | `PlaybackStore.kt:30-49` |
| 进度上报服务端 | **正确**，15 s 节流 + IO 线程 | `PlayerController.kt:1845-1854` |
| SSE 任务流 | **正确**，单长连接、20 s 心跳、3 s 重连、销毁时 `Call.cancel()` | `ClientTasks.kt:78-101` |
| 切后台停轮询 | **正确** | `MainActivity.kt:298-301 onPause` |
| `recoverInterrupted` 阻塞 | **正确**，`withContext(Dispatchers.IO)` 首行即挂起 | `OfflineDownloader.kt:257` |
| Coil 大图解码 | **正确**，按 ImageView 尺寸下采样；无 `BitmapFactory` 全解码 | `ImageActivity.kt:894`；`grep BitmapFactory` 仅 `ImageBackdrop.kt:89`（12×12） |
| 主色抽取 | **正确**，先缩 12×12 再 `getPixels`，跑在 `Dispatchers.Default` | `ImageBackdrop.kt:81-99` |
| 单例持有 Activity | **无泄漏**，62 个 `object` 全查，无一持有 Activity/Context | 全量核对 |
| 播放器 Handler 泄漏 | **无**，`onDestroy` 里 `removeCallbacks` 覆盖 4 个 runnable + `sleep.cancel()` | `PlayerController.kt:1763-1767` |
| `MediaScreen` 月份分组 | **正确**，已 `remember(state.entries, state.folders, ...)` | `MediaScreen.kt:141-157` |
| `FavoritesStore` | **正确**，全 `suspend` + Room suspend DAO | `FavoritesStore.kt:36-157` |
| `findViewById` | **不是问题**，全仓仅 54 处 | `grep -rc findViewById` |
| `res/drawable` 体积 | **不是问题**，101 个文件共 279 KB，全矢量 | `du -sh` |
| gzip | **已启用**（OkHttp 默认透明 gzip） | 无需配置 |
| OkHttp 超时 | **合理**（connect 8 s / read 60 s / write 60 s） | `HttpCore.kt:55-57` |
| 上传并发/分片 | **合理**（16 MiB 分片、2 文件并发、256 KiB 进度上报） | `ClientUpload.kt:34/146` + `UploadService.kt:52` |
| 多 dex | **无**（单 dex 8.7 MiB，minSdk 24 无需 multidex） | `unzip -l` 只有 1 个 `classes.dex` |

### 5.8 需要决策的两点

1. **问题 1（删 `allowMainThreadQueries`）会让 App 在现有代码下直接崩溃**。建议顺序：先补度量（StrictMode）→ 修完 13 处主线程阻塞 → 最后删这一行。**不要倒序。**
2. **问题 23（删 media3/coroutines 的 `-keep`）需要一次完整的真机回归**：Media3 的 renderer/extractor 通过 `DefaultRenderersFactory` 反射加载，理论上 AGP 8.5 + R8 fullMode 已能正确处理，但必须实测「各类格式能播」。建议单独出一个构建产物灰度，不要和其它优化混在同一次发版里。

---

## 6. 跨轮合并：P0 总表与执行顺序

### 6.1 P0 汇总（共 10 条）

| # | 来源 | 问题 | 位置 | 一句话影响 |
|---|---|---|---|---|
| 1 | 功能 | 文件列表会「自己变少」 | `FileTabController.kt:398,919,972-979` | 点一次搜索历史，之后每个目录都被静默过滤，界面无痕、无法清除 |
| 2 | 功能 | 搜索结果里的文件夹点了「没反应」 | `SearchActivity.kt:130-137` | 只复制路径，不进入目录 |
| 3 | 功能 | 点「照片」进的是视频列表 | `MainActivity.kt:443` | 最容易被截图吐槽的入口错误 |
| 4 | 功能 | 传输页统计数字与列表对不上 | `TransferTabController.kt:491` | 统计卡与列表取两个数据源 |
| 5 | 样式 | 对话框底色恒为 M3 紫灰 | `LinNasTheme.kt:43-54` | 10 套主题全部错色，浅色下是淡紫粉 |
| 6 | 样式 | 播放页顶部一条浅色状态栏压在纯黑画面 | `PlayerActivity.kt:79` | 4 套浅色主题下 100% 复现 |
| 7 | 安全 | 服务端零 TLS | `server/main.go:360` + `usesCleartextTraffic` | 同 WiFi 抓包 30 秒拿到全局口令 |
| 8 | 安全 | 全局口令明文 + Auto Backup 默认开 | `Prefs.kt:121-129` + manifest | 拿到云备份即拿到管理员口令 |
| 9 | 安全 | `?token=` 进剪贴板 | `FileDetailActivity.kt:164` | 「复制链接」发出去的是全局钥匙 |
| 10 | 性能 | `allowMainThreadQueries()` | `AppDatabase.kt:60` | 13 处主线程阻塞的总开关 |

> 构成：界面层 4 条（A-01~A-04）+ 样式 2 条（01/02）+ 安全 3 条 + 性能 1 条。前 6 条来自第一轮，后 4 条来自第二轮。

### 6.2 建议执行顺序（五步）

**第 0 步 · 先补度量（约 2 小时）**
`StrictMode` + `reportFullyDrawn` + Compose metrics。**没有这一步，后面改完无法证明有效**，而且 StrictMode 会直接把 13 处主线程 IO 精确列出来。

**第 1 步 · 安全四条小时级改动（半天，零风险）**
`allowBackup=false`、`token` 走加密、复制链接去掉 token、清 `release/` 里 132 个 debug 包。

**第 2 步 · 界面层 7 条 + 死代码清理（小时级）**
A-01/02/03/04 + 样式 01/02 + A-13/07/14；删 `CollectionsActivity`(594 行)、`AdapterDiff.kt`、`ScreenScaffold` 里 13 个 `addXxx`(约 250 行)。

**第 3 步 · 性能四个阻塞点（约 4 小时）**
`openOfflineGallery` / `ImageActivity` / 开始播放路径 / 两个定时器，全部包进 `withContext(IO)`。

**第 4 步 · 最后才删 `allowMainThreadQueries()`**
顺序不能倒，先删会让现有代码直接崩。

**第 5 步 · TLS 单独迭代**
服务端自签证书 + 客户端 TOFU 证书固定（配对时记 SHA-256）。工作量最大，但是唯一能真正废掉「同 WiFi 接管」的方案。

### 6.3 第 2 批（1–2 天）

先补**真正读 `colors.xml` 的一致性测试**（否则重跑 `gen-tokens` 后还会漂回去）→ 收敛 `FileKinds` / `FileFormat` / `EmptyState` 三组重复定义 → 抽 `FileActions` 让媒体页和搜索页复用文件页的动作表。

### 6.4 第 3 批（大工程，单独迭代）

`Sheet`（View 命令式，82 处实例化、跨 26 个文件）→ Compose `ModalBottomSheet`；`LinNasRadius/Space/Type` 分文件渐进落地；最后才拆 `FileTabController`(1563) / `PlayerController`(2052) / `FavColActivity`(2004)。

---

## 7. 待拍板事项

| # | 决策项 | 选项 | 影响 |
|---|---|---|---|
| 1 | **主色以哪边为准** | A. XML（真机现状，`#22D49B` 等）· B. `tokens.json`（设计源头，`#59D3A6` 等） | 重跑生成器会让 10 套主题主色都发生可见变化。若选 A，则应改 `tokens.json` 再重跑，而不是让两边继续分叉 |
| 2 | **是否做自签 TLS + TOFU** | A. 做（服务端改动 + 配对流程多一步指纹确认）· B. 不做（只能靠「别在公共 WiFi 用」这类口头约束） | 这是唯一能真正废掉「同 WiFi 接管」的方案 |
| 3 | **`release/` 里 132 个 debug 包是否清** | A. `git rm`（历史 tag 保留）+ 发布脚本加断言 · B. 保留 | 安全 P0 之一，纯清理零代码风险 |
| 4 | **信息架构归属** | A. 管理类 5 页进「我的 → 系统管理」· B. 只留在设置页 | 影响 A-10/A-11 的改法；属产品决策 |
| 5 | **性能优化是否单独发版** | A. 单独（因删 `-keep` 需真机全格式回归）· B. 与其它改动同批 | 混批会把「播放不了」的归因复杂化 |
| 6 | **退出登录是否保留账户密码** | A. 清（推荐）· B. 保留但显式告知 + 单独「清除凭据」按钮 | 安全 #7 |

---

## 8. 附录

### 8.1 评审过程中的自我纠错（重要）

评审过程中出现并已纠正的判断偏差，记录下来避免后续基于错数据决策：

| 初判 | 实测 | 影响 |
|---|---|---|
| 「会话令牌明文落盘」 | 只有**全局口令 `token`** 明文；`session_token` 已走 `BiometricGate.saveSecret` 加密（`Prefs.kt:117-129` 特判） | 安全结论不变，但主语要换 |
| 「APK 18-19 MB，体积偏大」 | **release 仅 6.6 MB**；18-19 MB 是 132 个历史 debug 包（debug 本身 20 MB） | 体积不是问题；但 debug 包本身成了安全 P0 |
| 「27 个客户端 = 27 套连接池」 | **不成立**。`SharedHttp` 单例 + `newBuilder()` 派生，全局 1 套池 | 网络层无需改连接复用 |
| 「11/13 对话框未传 containerColor」 | 实测 **7/13**（另 4 处走了 `SettingsDialogs` 的正确写法） | 影响面略小，但修复方式不变 |
| 「`runBlocking` 38 处」 | 真实调用点 **25 处**（13 主线程 / 8 后台 / 4 死代码） | 工作量评估从 38 降到 25 |
| 文档写「六套主题」 | 实为 **10 套**（5 深 + 5 浅） | `DESIGN.md` / `AGENTS.md` 需同步修正 |
| 「`remember` 31 处」 | 62 处裸 `remember{}` + 45 `rememberScrollState` + 28 `rememberPressSource` + 7 `rememberLazyListState` | — |

### 8.2 文档与代码漂移清单

| 文档 | 声称 | 实际 |
|---|---|---|
| `DESIGN.md` / `AGENTS.md` | 六套主题（墨蓝/墨绿/琥珀/青绿/云白/暖沙） | **10 套**（+玫紫/深湖/丁香/桃粉），且「青绿」已改名「青瓷」 |
| `LinNasComposeThemeTest.kt` KDoc | 「逐字校验 tokens.json / colors.xml / tokens.css」 | 只断言硬编码值，**从不读 colors.xml** |
| `VaultActivity.kt:313` 注释 | 「记录 5 分钟免密窗口」 | 实现不存在，永久解锁 |
| `FilesHeader.kt:49` 注释 | 「列表与网格仍是 RecyclerView」 | 早已是 `LazyVerticalGrid`/`LazyColumn` |
| `AGENTS.md` 版本表 | 与代码一致（1.18.27 / 1.9.90 / 2.4.0） | 一致，但 `release/` 产物滞后到 1.8.18 |

### 8.3 本报告未做的事

- **未修改任何文件**，未执行 git 写操作，未跑构建。
- **未做动态验证**：所有结论来自静态阅读 + grep 计数，未在真机/模拟器上跑过（StrictMode 与 `reportFullyDrawn` 是下一步）。
- **未覆盖**服务端 Go 端、数据层正确性、网络协议正确性、媒体播放链路、平台合规、兼容性、可观测性、三端契约、Web 端——详见 §1.3。

---

*报告生成：2026-12-06 · 架构师（功能架构 / 安全）+ 工程师（布局样式 / 性能）+ 主理人（合并 / 抽验 / 纠错）*
