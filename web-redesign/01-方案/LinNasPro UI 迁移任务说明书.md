# LinNasPro UI 迁移任务说明书

> 版本：**v1.1**（2026-12-02，按项目实际逐条核对修订）
> 适用对象：负责本次 UI 升级的人类 / AI Agent
> 状态：**参考文档 · 当前未开工**。本文档停在「阶段 0 清单」之前——先对齐视觉与信息架构，再决定实现批次。
> 上一版：v1.0。v1.0 中 16 处结论与项目实际不符，本版逐条修正，修订清单见 §0.2。

---

## 0. 本版定调与修订记录

### 0.1 三条定调（用户 2026-12-02 确认）

1. **不新增色板。** 项目已有单一来源 `design/tokens.json`（10 套主题）经 `scripts/gen-tokens.mjs` 生成三端令牌，CI 用 `git diff --exit-code` 挡漂移。原型只贡献**布局、密度、层级、交互形态**；所有颜色一律走现有语义 token。v1.0 附录 A 的浅色色板（`#f5f7fb` / `#4f6ef7`）**作废**。
2. **可以改服务端。** `server/*.go` 不再是禁区。但只允许「只加不破」：不改既有 API 路径 / 请求参数 / 响应结构，不改数据库 schema。需要新增聚合接口或字段时，先在阶段 0 清单里列出来等批准。
3. **当前不动工。** 本轮交付的是「准确的说明文档 + 可演示的视觉参考」，不是代码改动。

### 0.2 v1.0 → v1.1 修订清单

| # | v1.0 的说法 | 项目实际 | 本版处理 |
|---|---|---|---|
| 1 | 页面在 `web/src/views/` | 无 `views/` 目录；页面在 `web/src/features/`（22 个域目录） | §1.3 给真实目录树 |
| 2 | 状态管理在 `web/src/store/` | 实际是 `web/src/stores/`（11 个 Pinia） | 同上 |
| 3 | 路由在 `web/src/router/` | 单文件 `web/src/router.ts`，17 条 hash 懒加载路由 | §1.3 / §4.2 |
| 4 | 阶段 1 新增 `tokens.css` / `theme.css` | `web/src/styles/tokens.css` **已存在**且是生成物（禁止手改）；无 `theme.css` | §7 阶段 1 重写为「改 `design/tokens.json` 后重新生成」 |
| 5 | 附录 A 定义新色板 | 项目 10 套主题 + `DESIGN.md` 硬约束（11 个 attr 名不可改） | 附录 A 替换为「现有令牌对照表」 |
| 6 | 阶段 2「逐个重写通用组件」 | `web/src/components/ui/` 已有 14 个 `Ln*` 组件 | §7 阶段 2 改为「调整既有组件样式」 |
| 7 | 新增 `web/src/utils/pickFileColor.ts` | 无 `utils/`；纯函数集中在 `web/src/lib/`（`format.ts` 已有 `fileKind()` / `fileIcon()`） | 附录 B 改为「扩展 `lib/format.ts`」 |
| 8 | Android 改 `item_list.xml` / `item_card.xml` / `view_progress.xml` | 这些文件不存在；`res/layout` 只有 19 个 XML，多数列表页是 Kotlin 代码 `addView` 构建 | §1.4 / §7 阶段 3 按真实结构重写 |
| 9 | B 类：文件类型分布环形图「后端无按类型聚合接口」 | `GET /api/storage/breakdown?group=kind` **已实现**（video/image/audio/other 四类） | 改判 **A 类**（前端接入）；要 6 类分桶才需改 server |
| 10 | 原型「继续观看」项目无 | `GET /api/playback/recent` 已有，Android 在用，**Web 无 UI** | 改判 **A 类**（后端就绪） |
| 11 | C 类：WebDAV「原入口 系统设置 → WebDAV 分组」 | Web 与 Android **都没有 WebDAV UI**，只有服务端 `/dav/` | 修正为「两端均无前端入口」 |
| 12 | C 类：Tailscale「归位到 系统设置 → 网络」 | 实际已在 `features/remote/RemoteView.vue` 与 `features/pair/PairView.vue` | 修正真实入口 |
| 13 | Android 版本 1.8.51 / code 60 | 实为 **1.8.54 / versionCode 63** | §1.1 |
| 14 | 「4 套 Android 主题」「Web 深浅色两套」 | **10 套**主题（5 深 5 浅），三端同源 | §1.2 / §10 |
| 15 | 禁区：`server/*.go` 只读 | 允许改（只加不破） | §3 |
| 16 | 系统设置是「页面」 | 实际是 `components/settings/SettingsModal.vue` **弹窗**（7 个页签） | §4.2 / 附录 C |

> 顺带发现（不属于本文档范围，供参考）：`AGENTS.md` 的版本表（1.18.3 / 1.10.3 / 1.8.50）也已滞后于实际，建议同步更新。

---

## 一、项目现状（2026-12-02 实测）

### 1.1 三端构成与版本

| 组件 | 技术栈 | 目录 | 当前版本 | 版本号位置 |
|---|---|---|---|---|
| 服务端 | Go 1.27，单 exe，内嵌 Web UI | `server/` | **1.18.4** | `server/config.go` 的 `const Version` |
| Web 管理端 | Vue 3 + Vite + TypeScript | `web/`，产物落 `server/ui/dist` | **1.10.4** | `web/package.json` 的 `version` |
| Android | Kotlin + 混合 UI（XML + 代码生成 View + Compose 试点） | `android/app/` | **1.8.54 / versionCode 63** | `android/app/build.gradle.kts` |

### 1.2 基础信息

- 服务端端口：52700（与上游 LinNAS 并存的硬约束，见 `docs/COEXISTENCE.md`，不得改动）
- 通信：纯 HTTP，仅可信局域网 / Tailscale
- 角色：`admin`（管理员）/ `user`（普通用户）/ `viewer`（只读）
- 数据目录：`server/linnas-data/`（可用 `LINNAS_DATA` 覆盖），含 `config.json`、`users.json`、`shares.json`、`audit.log`、`index.db`（WAL）、`thumbs/`、`transcode/`
- 设计令牌单一来源：`design/tokens.json`

  → `node scripts/gen-tokens.mjs` 生成三端产物：
  `android/.../res/values/colors.xml`、`web/src/styles/tokens.css`、`android/.../compose/LinNasComposeTheme.kt`

  → **产物禁止手改**，改色必须改 `design/tokens.json` 后重新生成（CI 会校验零漂移）

- 主题：**10 套**（`blue` 墨蓝 / `green` 墨绿 / `amber` 琥珀 / `rose` 玫紫 / `teal` 深湖 为深色；`light` 云白 / `mono`(celadon) 青瓷 / `warm`(sand) 暖沙 / `lilac` 丁香 / `blush` 桃粉 为浅色）。Web 端通过 `[data-theme]` 切换，Android 端通过 `ThemeStore`。

### 1.3 Web 实际结构（与 v1.0 假设差异最大）

```
web/src/
├── App.vue  main.ts  router.ts  vite-env.d.ts
├── api/
│   ├── client.ts
│   └── modules/   17 个文件 / 15 个接口模块（auth files media storage backup shares space system
│                  admin tasks trash upload vault collection inbox；另含 files.test / tasks.test）
├── components/
│   ├── ui/            14 个自研组件：LnBtn LnCard LnChip LnDrawer LnEmptyState LnField
│   │                  LnIcon LnInput LnMenu LnModal LnPagination LnSelect LnSpinner LnToastHost
│   ├── layout/        AppLayout / SideNav / TopBar / NotificationBell / LockOverlay
│   ├── settings/      SettingsModal / UsersPanel / SessionsModal / PasswordModal
│   ├── player/        MiniPlayer
│   └── taskcenter/    TaskCenter
├── features/          22 个域目录（页面级组件）
│   overview browse media music collection vault trash storage devices shares inbox audit
│   space search remote pair setup login image player placeholder
├── lib/               纯函数 + 单测（format / charts / icons / storageHealth / photoBackup / ...）
├── stores/            11 个 Pinia（app auth browse ui upload tasks toast vault player music collection）
└── styles/            tokens.css（生成物）  base.css
```

- 路由（`web/src/router.ts`，17 条 + login）：`/overview` `/setup` `/space` `/browse` `/vault` `/media` `/collections` `/music` `/search` `/devices` `/trash` `/storage` `/audit` `/shares` `/inbox` `/remote` `/pair`；`/home` → `/browse`，`/` → `/overview`，未知路径重定向（无 404 页）。
- 侧栏 6 组（`components/layout/SideNav.vue`）：无标题（总览 / 对话空间）、存储库（动态库列表）、媒体（媒体库 / 合集 / 音乐）、存储（存储空间 / 回收站 / 隐私保险箱）、设备与网络（手机连接 / 远程访问 / 设备）、分享与管理（分享链接 / 上传收集箱 / 操作日志）。
- 全局设置是**弹窗**（`SettingsModal.vue`），页签：常规 / 网络唤醒 / 对话空间 / 异地备份 / 维护 / 系统信息 / 用户（管理员）。
- 单元测试：185 例 / 26 文件（Vitest）。

### 1.4 Android 实际结构

- 入口 `MainActivity.kt`（634 行）+ 5 个 Tab 控制器（`ui/tabs/`）：
  `FileTabController` 1316 行 / `SettingsTabController` 871 / `TransferTabController` 546 / `MediaTabController` 242 / `TabHost` 107
- 二级页两种实现方式：
  1. **XML 布局**（`res/layout` 共 19 个文件）——`activity_main` `activity_login` `activity_player` `activity_vault` `activity_trash` `activity_shares` `activity_image` `activity_crash` + `item_file` `item_media` `item_media_folder` `item_media_header` `item_episode` `item_server` `item_transfer` `dialog_password` `dialog_player_more` `dialog_player_sheet` `panel_player_sheet`
  2. **Kotlin 代码生成视图**——`ScreenScaffold.kt`（1107 行，既是二级页基类 `abstract class ScreenScaffold : AppCompatActivity()`，也提供 `ScreenUi` 视觉构件对象，注释即「纯代码生成视图，无 Compose」）、`SpaceActivity`（1436）、`VaultActivity`（1350）等
- 独立 Activity 21 个：Main / Login / Player / Image / Vault / Trash / Shares / Sessions / Wol / Storage / Collections / Devices / UserAdmin / Audit / Alerts / Maintenance / LibraryAdmin / VersionCheck / Space / ShareReceiver / Crash
- 其他：`data/`（Room，`AppDatabase` 6 实体）、`di/AppModule`（Hilt）、`domain/`（状态机）、`transfer/`（Service）、`compose/`（Compose 试点，WolActivity 为首个试点页）
- 主题资源：`res/values/themes.xml` 30 个 `<style>`，`colors.xml` 为 `t_*` 生成色组

> **对 v1.0 的直接影响**：Android 侧「重写 XML 布局」只覆盖 8 个页面；列表项、卡片、空状态、进度条等大多在 Kotlin 里构建，改这些应改 `ScreenScaffold.kt` 里的 `ScreenUi` 构件与 `dimens` / `attrs`，而不是新建不存在的 XML。

### 1.5 已实现能力（本次不得删除）

v1.0 §1.3 的能力清单**仍然准确**，此处不再重复，仅补充三条 v1.0 漏写 / 写错的：

- **跨设备播放进度**：服务端 `GET /api/playback`、`POST /api/playback`、`GET /api/playback/recent`（`server/playback.go`）——Android 已接入，**Web 尚未接入**。
- **服务运行时信息**：`server/overview.go` 的 `System` 块含 `uptimeSec`、CPU、内存、goroutine（总览页尚未展示运行时长）。
- **告警中心**：`server/alerts.go`，`GET /api/alerts` + `POST /api/alerts/ack`（含未读数）。

---

## 二、任务定义

### 2.1 要做的

把 Web 管理端与 Android 客户端的**视觉与信息架构**对齐参考原型（`LinNasPro原型v4.html`），保留全部现有业务逻辑与数据流。

具体包括：
- 复用现有 10 套主题令牌，不新增色板；只按原型调整**布局骨架、间距密度、层级关系、组件外观**
- 调整既有通用组件（`web/src/components/ui/*`、Android `ScreenUi`）的样式细节
- 逐页替换 template / 布局，保留 script / Kotlin 逻辑与数据绑定
- 补齐原型中的新交互形态（右键菜单、多选工具条、右侧详情 Drawer、命令面板等）

### 2.2 绝对不做

- ❌ 不改既有 API 路径、请求参数、响应结构（新增接口需先报批，见 §3）
- ❌ 不改数据库 schema、索引结构、表名、字段名
- ❌ 不新增 npm / gradle 依赖
- ❌ 不改包名（`com.linnaspro.app`）
- ❌ 不迁移 Android 到 Compose（Compose 仅限既有试点页的延续）
- ❌ 不重写路由、状态管理（Pinia / ViewModel / Repository）
- ❌ 不删除任何现有页面、按钮、功能入口
- ❌ 不手改生成物：`web/src/styles/tokens.css`、`android/.../res/values/colors.xml`、`compose/LinNasComposeTheme.kt`
- ❌ 不修改 `package.json` / `build.gradle` / `go.mod`
- ❌ 不修改任何 `console.log`（除非明确要求）
- ❌ 不重构任何"看起来不优雅"的现有函数

---

## 三、可改动范围

### 3.1 可直接修改

```
web/src/styles/base.css              # 基础样式、布局工具类
web/src/components/**                # 组件样式与 template（ui/layout/settings/player/taskcenter）
web/src/features/**                  # 页面 template + style（保留 script 逻辑）
web/src/lib/**                       # 纯函数（如新增 pickFileColor；需带 *.test.ts）
web/src/App.vue                      # 仅 template / style

android/app/src/main/res/values/     # dimens.xml / strings.xml / styles.xml（colors.xml 是生成物除外）
android/app/src/main/res/layout/     # 已有 19 个 XML 的改写
android/app/src/main/res/drawable/   # 图标与背景（新增，不删旧）
android/app/src/main/java/.../ui/    # Tab 控制器
android/app/src/main/java/.../ScreenScaffold.kt   # 代码生成的通用视觉构件（ScreenUi）
android/app/src/main/java/.../*Activity.kt        # 各二级页的 UI 绑定代码
```

### 3.2 需先报批（阶段 0 清单里列出并等确认）

- **服务端改动**（允许，但必须说明范围）：新增聚合接口、给既有接口加可选字段（不破坏旧字段语义）、给 `breakdown` 增加 kind 分桶等
- `design/tokens.json`（若确需新增令牌槽位；当前判断：**不需要**）
- `web/src/App.vue` 的 template 结构
- `web/src/api/**`（仅在新增接口的调用封装时，且不得改动既有函数签名）
- `android/app/src/main/AndroidManifest.xml`
- `vite.config.ts` / 任何 `.gradle` 文件
- `server/ui/dist/`（构建产物；由 `npm run build:embed` 覆盖，禁止手改）

### 3.3 构建与发版流程（每轮必走）

```powershell
# Web：改完必须重新生成嵌入产物，否则 exe 里的 UI 不变
cd web
npm run test                 # Vitest
npm run build:embed          # 产物输出到 server/ui/dist

# 服务端
cd server
go test ./...
go vet ./...
go build -trimpath -ldflags "-s -w" -o linNasPro-server.exe .

# Android：每次改动必须递增 versionCode，并让 App 内能检查到更新
cd android
.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug

# 发版产物
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -AndroidOnly
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -ServerOnly
```

开发期免重建可用 `-ui-dir <目录>` 或 `LINNAS_UI_DIR` 直接读磁盘目录。

---

## 四、页面分类与处理策略

这是本次任务最关键的规则：每次改动前先分类，再按对应策略执行。

### 4.1 三类页面定义

| 分类 | 定义 | 处理方式 |
|---|---|---|
| **A 类** | 原型有，项目也有（含"后端有、前端无"） | 保留现有逻辑与数据绑定，只替换视觉层 / 信息架构 |
| **B 类** | 原型有，项目确实没有（后端也没能力） | 只做视觉壳子，交互禁用或 Toast，标 `TODO(B-class)` |
| **C 类** | 项目有，原型没有 | 不删除不隐藏，归位到合理位置，列清单 + 验收路径 |

### 4.2 A 类真实清单（Web）

| 页面 | 文件 | 原型位置 |
|---|---|---|
| 总览 | `features/overview/OverviewView.vue` | home |
| 文件浏览 | `features/browse/BrowseView.vue` + `browse/` 子组件 | files（三栏） |
| 媒体库 | `features/media/MediaView.vue` | media |
| 音乐 | `features/music/MusicView.vue` + `components/player/MiniPlayer.vue` | media 内播放器 |
| 合集 | `features/collection/CollectionView.vue` | 无（C 类） |
| 隐私保险箱 | `features/vault/VaultView.vue` | vault |
| 回收站 | `features/trash/TrashView.vue` | 无（C 类） |
| 存储空间 | `features/storage/StorageView.vue`（7 页签：概览 / 趋势 / 磁盘健康 / 大文件 / 重复文件 / 巡检 / 自动整理） | storage + inspect（原型拆两页，项目合为一页） |
| 设备 | `features/devices/DevicesView.vue` | system 的设备区 |
| 分享链接 | `features/shares/SharesView.vue` + `ShareCreateModal.vue` | 无（C 类） |
| 上传收集箱 | `features/inbox/InboxView.vue` | 无（C 类） |
| 操作日志 | `features/audit/AuditView.vue` | system 内提及 |
| 对话空间 | `features/space/SpaceView.vue`（SSE 实时、附件、未读） | chat |
| 搜索 | `features/search/` | search |
| 手机连接 / 远程访问 / 配对 | `features/pair/PairView.vue`、`features/remote/RemoteView.vue` | 无（C 类） |
| 全局设置 | `components/settings/SettingsModal.vue`（7 页签弹窗） | settings（原型是页面） |
| 用户管理 | `components/settings/UsersPanel.vue` | system 的 users |
| 播放器 / 图片查看 | `features/player/`、`features/image/` | 原型无独立页 |
| 传输 / 任务中心 | `components/taskcenter/TaskCenter.vue`（面板，无独立路由） | transfer |

**A 类规则**：保留 script 逻辑、store 绑定、数据来源；只改 template 的 class / 结构 / style。禁止把原型里的示例数字（"244,998"、"6,917"）写进组件。

### 4.3 B 类重新判定（v1.0 的判断大面积偏保守）

| 原型元素 | 项目实际 | 判定 |
|---|---|---|
| 首页「文件类型分布环形图」 | `GET /api/storage/breakdown?group=kind` 已返回四类体积 | **A 类**（前端接入）；若要"文档 / 压缩包"分桶 → 改 server（已获准） |
| 首页「继续观看」 | `GET /api/playback/recent` 已有，Android 在用 | **A 类**（Web 接入即可） |
| 「NAS 服务端 · 运行中 12 天」KPI | `/api/overview` 已含 `uptimeSec` | **A 类** |
| 「照片备份 3/4 台正常」KPI | `/api/backup/devices`、`/api/backup/report` 已有 | **A 类** |
| 「PDF 首页缩略图」 | 服务端不生成 PDF 缩略图（仅正文抽取） | **B 类（真缺口）** |
| 「智能分类」tab | 无分类模型、无接口 | B 类 |
| 「实时协作光标」 | 对话空间是单账号收件箱，无多人协作 | B 类 |
| 「设备地图」 | 只有 IP / UA，无地理定位 | B 类 |
| 「文件夹收起阈值滑块」 | M63 起固定为「超过一行收起」 | B 类 |
| 「后台任务」独立页 | 已有 `components/taskcenter/TaskCenter.vue` 面板（无独立路由） | **A 类**（并入总览或保留面板） |
| 「存储库管理」独立页 | 库在侧栏动态列表 + 设置内「存储库」相关能力 | **A 类**（并入设置 / 侧栏） |

**B 类清单格式**（交付报告里必须包含）：

```
B 类待实现清单（原型有，项目无）

1. PDF 首页缩略图
   - 原型位置：文件卡片封面
   - 项目现状：服务端无 PDF 渲染能力，缩略图接口不支持 pdf
   - 当前实现：沿用文件类型图标占位
   - 接入需要：服务端引入 PDF 渲染（依赖 + 沙箱）→ 缩略图生成分支 → 前端无需改
   - TODO 标记位置：<实际文件:行>
```

**B 类禁止**：自造 API、写假本地状态充数、`setTimeout` 模拟异步、用假数据做出"看起来能用"的效果。

### 4.4 C 类真实清单（实测入口）

v1.0 的 C 类清单里有若干**入口本身就是虚构的**（如「系统设置 → WebDAV 分组」）。以下是 2026-12-02 实测位置：

| 功能 | 原型位置 | 现在真实入口 |
|---|---|---|
| WebDAV 挂载 | 原型无 | **两端均无前端入口**（仅服务端 `/dav/`）；如要展示需新增 UI |
| Tailscale 管理 | 原型无 | `features/remote/RemoteView.vue`、`features/pair/PairView.vue` |
| WoL 网络唤醒 | 原型无 | `components/settings/SettingsModal.vue` 的「网络唤醒」页签（Android 另有 `WolActivity`） |
| 活跃会话吊销 | 原型无 | `components/settings/SessionsModal.vue`（顶栏账号菜单进入） |
| 操作审计日志 | 原型仅提及 | `features/audit/AuditView.vue`（独立路由 `/audit`，admin 可见） |
| 分享次数上限 / 单次链接 | 原型有分享入口 | `features/shares/SharesView.vue` 内 |
| 回收站 | 原型无 | `features/trash/TrashView.vue`（独立路由 `/trash`） |
| 合集 / 收藏 | 原型无 | `features/collection/CollectionView.vue`（`/collections`） |
| 上传收集箱 | 原型无 | `features/inbox/InboxView.vue`（`/inbox`） |
| 手机连接 / 配对 | 原型无 | `features/pair/PairView.vue`（`/pair`） |
| 索引状态 / staging 切换 | 原型无 | 无前端页面（`/api/index/status`、`/api/index/refresh` 仅有接口） |
| 客户端版本检查 | 原型无 | Web：设置「系统信息」；Android：`VersionCheckActivity` + `/api/app/version` |
| 服务器自定义显示名 | 原型无 | 设置「常规」页签（`ServerName`） |
| 内容搜索（正文索引） | 原型只有全局搜索 | `features/search/` 内（`/api/search/content`） |
| 自动整理 | 原型无 | `features/storage/StorageView.vue` 的「自动整理」页签 |
| 备份恢复演练 | 原型只有备份页 | 设置「异地备份」页签 + `features/storage/StorageView.vue` |
| 照片备份多设备 | 原型有设备健康度 | `features/devices/DevicesView.vue` + `components/taskcenter/TaskCenter.vue` |
| 登录防爆破（429） | 原型无 | `features/login/LoginView.vue` 错误区 |
| 用户角色管理 | 原型有角色切换 | `components/settings/UsersPanel.vue` |

**C 类规则**：不删除、不隐藏、不用 `v-if="false"`；归位后必须在报告里写出**确切点击路径**，用户会按路径逐一验收。

---

## 五、B 类处理详解

### 5.1 判定顺序

```
1. 项目里有对应 API 吗？          有 → A 类
2. 有对应 store / 数据字段吗？     有 → A 类
3. 只在原型里有、后端也没能力？     → B 类，TODO 注释写清「接入需要什么」
4. 纯视觉装饰？                    → 可用真实数据近似（如计数占比），不得伪造接口调用
```

### 5.2 视觉占位规范

- store 里有相关数据 → 用真实数据算近似值
- 完全没有 → 用静态占位，但注释必须写明「当前为静态占位」
- 绝不伪造看起来像真的假接口调用

### 5.3 B 类入口交互

- 页面核心功能入口 → `disabled` + `title="此功能暂未实现"`
- 次要入口 → 点击 `toast('此功能暂未实现', 'info')`

---

## 六、C 类处理详解

### 6.1 归位决策树

```
项目功能在原型里找不到位置
  ├─ 原型有相近页面？ → 并入该页作为新分组 / 卡片 / 按钮
  ├─ 原型有相近设置组？ → 并入该组
  ├─ 是管理员级功能？ → 设置弹窗新增分组（注意：是弹窗页签，不是新页面）
  └─ 兜底：TopBar 用户菜单 / 通知铃
```

### 6.2 一致性要求

并入时必须使用现有 `Ln*` 组件与 token 变量，禁止把旧样式原样搬过来、禁止写裸十六进制色值。

### 6.3 验收路径要求

```
示例：
操作日志  总览 → 侧栏「分享与管理」→ 操作日志（admin 可见）
网络唤醒  侧栏 → 顶栏头像 → 设置 → 网络唤醒
活跃会话  顶栏头像 → 活跃会话 → 按 ID 前缀吊销
内容搜索  侧栏 → 搜索 → 切换「文件名 / 内容」范围
```

实际入口与报告不符视为不合格。

---

## 七、执行顺序

> 当前状态：**未开工**。以下为开工后的顺序，阶段之间仍要停下来确认。

### 阶段 0：出清单（不动代码）

四份清单：

1. **文件改动清单**：`路径 | 改动类型（改样式/改结构/新增组件） | 预估行数 | 依赖`
   - 例：`web/src/features/overview/OverviewView.vue | 改结构+样式 | 220 | tokens 无改动`
2. **页面分类表**：`页面 | A/B/C | 涉及 C 类功能 | 涉及 B 类占位`
3. **B 类清单**（按 §4.3 格式；预计只剩 3~5 条）
4. **C 类归位清单**（按 §4.4 的真实入口填写验收路径）

### 阶段 1：视觉基线（不新增令牌）

- **Web**：只改 `styles/base.css` 与组件样式；若确需新令牌（如 `--card-shadow` 已有、`--radius-*` 已有），先核对 `design/tokens.json` 是否已含，**不得新增颜色**
- **Android**：只改 `res/values/dimens.xml`（间距/尺寸）与 `ScreenUi` 构件；`colors.xml` 是生成物不动
- **交付物**：原型视觉要素 → 现有 token 的映射表（每个原型色值映射到哪个 `--l-*` / attr）

### 阶段 2：通用组件对齐

- **Web**：调整既有 14 个 `Ln*` 组件的样式（不新建平行组件）；必要时补 `LnSkeleton` 一类缺失件需报批
- **Android**：调整 `ScreenScaffold.kt` 的 `ScreenUi`（卡片 / 行 / 徽章 / 空状态 / 进度条 / 底部弹层）
- 每完成 3 个组件出一个可对比页面（Web 可用既有路由，Android 用既有 Activity，不新建预览壳）

### 阶段 3：页面逐个迁移（一次一个）

**Web 顺序**（均为真实路径）：
1. `features/overview/OverviewView.vue`（KPI 行 / 等高栅格 / 继续观看 / 类型分布）
2. `features/browse/BrowseView.vue`（三栏 / 右侧详情 Drawer / 右键菜单 / 多选工具条）
3. `features/media/MediaView.vue` + `features/music/MusicView.vue` + `components/player/MiniPlayer.vue`
4. `features/storage/StorageView.vue`（7 页签视觉统一）
5. `features/vault/` `features/trash/` `features/collection/` `features/shares/` `features/inbox/` `features/audit/` `features/devices/`
6. `features/pair/` `features/remote/`
7. `components/settings/SettingsModal.vue` + `UsersPanel.vue`
8. `features/space/SpaceView.vue`
9. `features/search/`
10. `features/login/` `features/setup/`（收尾）

**Android 顺序**：
1. `MainActivity` + `ui/tabs/FileTabController.kt`（首页 / 文件）
2. `ui/tabs/MediaTabController.kt`（媒体 + 播放器入口）
3. `ui/tabs/TransferTabController.kt`（传输）
4. `ui/tabs/SettingsTabController.kt`（我的 / 设置）
5. 二级页逐个：先 8 个 XML 页面，再 `ScreenScaffold` 代码生成页（`SpaceActivity` / `VaultActivity` 等）

每改完一页输出「页面交付报告」（§8），确认后继续。

### 阶段 4：收尾

1. 全量回归：所有 A 类页面按钮逐一点击
2. 主题检查：**10 套主题**逐个切换（5 深 5 浅），确认无硬编码色漏出
3. 响应式：Web 1440 / 1280 / 1024 / 768 四档；Android 小屏 + 大屏各一
4. 构建：`npm run test` → `npm run build:embed` → `go test ./... && go build` → `gradlew assembleDebug`
5. 发版：递增 `versionCode` → `release.ps1 -AndroidOnly`；服务端/web 版本变化 → `release.ps1 -ServerOnly`
6. 最终报告：改动清单 + B 类 + C 类验收路径 + 遗留 TODO

---

## 八、页面交付格式

```
【页面】Web - 总览
【分类】A 类
【改动文件】
  - web/src/features/overview/OverviewView.vue（template + style，script 未动）
【数据来源核对】
  - 存储：useAppStore().libs / /api/storage/summary ✅
  - 运行时长：/api/overview 的 system.uptimeSec ✅
  - 继续观看：/api/playback/recent ✅
  - 类型分布：/api/storage/breakdown?group=kind ✅
  - 未引入 mock 数字 ✅
【B 类标记】
  - 无（本页 B 类为零）
【C 类归位】
  - 无
【验收路径】
  打开 /#/overview → KPI 行四项 → 点「继续观看」应进入播放器 → 切到 viewer 角色确认入口隐藏
【构建状态】npm run test / build:embed 通过
【遗留问题】无
```

---

## 九、问题处理流程

### 9.1 必须停下来问

- 原型组件在项目里找不到数据源
- 现有功能不知归到原型哪个位置
- 改动会牵扯 API 契约 / schema
- 原型与项目对同一概念命名冲突（如"设备"指代不同）
- 发现现有代码有 bug（先报告，不自己修）
- 原型设计在响应式下会崩（三栏挤压等）

### 9.2 可自行决定

- CSS 类名风格（BEM / scoped）
- 布局用 flex 还是 grid
- 图标复用 `lib/icons.ts` 的既有图标名
- 组件内部实现细节

### 9.3 绝对不要做

- 顺手重构看起来不优雅的现有函数
- 因原型用了某库就引入新依赖
- 注释里写"此处逻辑可能有 bug"
- 删 `console.log`
- 改 `package.json` / `build.gradle` / `go.mod`
- 把 `.vue` 改成 JSX / TSX
- 迁移 Android 到 Compose
- 把原型的内联 `style` 直接复制进 `.vue`

---

## 十、验收标准（每页必过）

### 功能完整性
- [ ] 该页所有按钮行为与改前一致
- [ ] A 类功能全部可用
- [ ] C 类功能按归位清单路径可点击到达
- [ ] B 类入口已标 `TODO(B-class)`
- [ ] admin / user / viewer 三种角色显示符合预期

### 数据真实性
- [ ] 数据来自真实 API / store；`grep` 原型示例数字（"244,998"、"6,917"）在该页文件 0 命中
- [ ] 无 `setTimeout` 假异步、无写死假列表

### 视觉与主题
- [ ] 切换任意主题（10 套）无硬编码颜色漏出：`grep '#[0-9a-fA-F]\{6\}' <该文件>` 结果 0 或仅出现在主题元数据里
- [ ] 768px 下布局正确降级（文件页变 Drawer、总览两栏变单栏）
- [ ] 空数据显示引导卡片；加载中显示骨架（若已有骨架组件）

### 工程
- [ ] 构建全绿；Web 改动后跑过 `build:embed`
- [ ] Android 改动递增了 `versionCode`
- [ ] 交付报告已按格式输出

---

## 十一、原型使用方式

原型 `LinNasPro原型v4.html` 是**视觉与交互参考**，不是代码模板；且它是**浅色单主题**稿，而项目是 10 套主题。

### 11.1 可以借鉴

- 布局结构（侧栏宽度、三栏比例、等高栅格、Drawer 断点）
- 信息密度与留白节奏、卡片层级
- 交互形态（右键菜单、多选工具条、命令面板、Toast / Modal 层级）
- 组件外观（徽章配色逻辑、进度条粗细、卡片圆角）

### 11.2 不可照搬

- 颜色一律映射到现有 token（原型 `--primary:#4f6ef7` → 项目 `var(--l-primary)`），**不新增色板**
- 内联 `style="..."` 必须转 class 或变量
- 硬编码示例数据必须改成 store / API
- `onclick="toast('...')"` 改为真实调用或标 B 类
- 原型单页 `max-width` 限制不适用（项目是全宽布局）
- 原型里的多角色段（`ROLE_ALLOW`）映射到项目 `admin/user/viewer`，而**项目没有"member"角色**

### 11.3 推荐工作方式

1. 浏览器打开原型，DevTools 量取布局尺寸与间距
2. 尺寸类数值进 `dimens.xml` / CSS 变量，颜色对上现有 token
3. 在 Vue / Android 中用变量重写
4. 每改一屏，与原型的同屏截图并排对比

---

## 十二、当前状态与下一步

- 当前：**未开工**；本轮只做文档校准与视觉参考对齐。
- 若目标只是"演示效果"：直接打开 `LinNasPro原型v4.html`（顶部可切换 Web / Android 两套稿），配本文档 §附录 C 的页面映射表讲解即可，无需改代码。
- 若要开工：先出 §7 阶段 0 的四份清单，批准后再动第一行代码。

---

## 附录 A：现有设计令牌对照（替代 v1.0 的色板定义）

### A.1 颜色语义槽（Web 变量 ↔ Android attr）

| Web 变量 | Android attr | 含义 |
|---|---|---|
| `--l-ink` | `?attr/lInk` | 页面底色（最深） |
| `--l-surface` | `?attr/lSurface` | 卡片 / 表面 |
| `--l-surface-high` | `?attr/lSurfaceHigh` | 次级表面（图标底、缩略图占位） |
| `--l-outline` | `?attr/lOutline` | 描边 / 分隔线 / 进度轨道 |
| `--l-text` | `?attr/lText` | 主文本 |
| `--l-text-dim` | `?attr/lTextDim` | 次级文本 |
| `--l-primary` | `?attr/lPrimary` | 强调色 |
| `--l-on-primary` | `?attr/lOnPrimary` | 强调色上的文字 |
| `--l-danger` | `?attr/lDanger` | 危险 / 错误 |
| `--l-success` | `?attr/lSuccess` | 成功态 |
| `--l-mint` / `--l-amber` | `@color/mint` / `@color/amber` | 品牌点缀（跨主题不变） |

> 颜色只允许引用上表变量或 attr；**禁止裸十六进制**（主题元数据 `stores/ui.ts` 的 swatch 除外）。

### A.2 10 套主题（`design/tokens.json` 的 `themes`）

| key（`webKey`） | 名称 | 明暗 | primary 示例 |
|---|---|---|---|
| `blue`（—） | 墨蓝 | 深 | `#6EA8FE` |
| `green`（green） | 墨绿 | 深 | `#59D3A6` |
| `amber`（amber） | 琥珀 | 深 | `#E7B368` |
| `rose`（rose） | 玫紫 | 深 | `#C08BD9` |
| `teal`（teal） | 深湖 | 深 | `#4FB8C9` |
| `light`（cloud） | 云白 | 浅 | 见 `tokens.json` |
| `mono`（celadon） | 青瓷 | 浅 | `#2E7D6B` |
| `warm`（sand） | 暖沙 | 浅 | `#A0521B` |
| `lilac`（lilac） | 丁香 | 浅 | 见 `tokens.json` |
| `blush`（blush） | 桃粉 | 浅 | 见 `tokens.json` |

### A.3 字号 / 间距 / 圆角 / 尺寸（Web CSS 变量）

| 类别 | 变量 |
|---|---|
| 字号 | `--fs-xs` `--fs-sm` `--fs-md` `--fs-lg` `--fs-xl` `--fs-2xl` `--fs-caption` |
| 间距 | `--sp-1` `--sp-2` `--sp-3` `--sp-4` `--sp-5` `--sp-6` `--sp-8` |
| 圆角 | `--radius-sm` `--radius-md` `--radius-lg` `--radius-xl` `--radius-pill` |
| 结构 | `--sidebar-w` `--header-h` `--btn-h` `--touch-target` `--page-max` `--stroke` |
| 动效 | `--dur` `--dur-fast` `--dur-slow` `--ease` |
| 阴影 | `--card-shadow` |

Android 对应资源：`res/values/dimens.xml` 的 `text_*` / `space_*` / `radius_*` / `icon_*` / `header_height` / `row_min_height` / `button_height` / `touch_target`。

---

## 附录 B：文件类型 → 颜色映射（复用现有实现）

现状：`web/src/lib/format.ts` 已提供

```ts
export function fileKind(name: string): FileKind      // 归类
export function fileIcon(name: string, isDir: boolean): string   // 图标名（lib/icons.ts）
```

图表配色现状：`web/src/lib/charts.ts` 的系列颜色接受 `color` 参数，默认 `var(--l-primary)`。

**做法**：在 `lib/format.ts` 旁新增纯函数 `pickFileColor(kind)`，返回值必须是 **CSS 变量字符串**，不返回十六进制：

| 类型 | 建议映射 | 说明 |
|---|---|---|
| 图片 | `var(--l-primary)` | 主题强调色 |
| 视频 | `var(--l-mint)` | 品牌辅助色 |
| 音频 | `var(--l-amber)` | 品牌辅助色 |
| 文档 | `var(--l-success)` | 语义成功色 |
| 压缩包 | `var(--l-warning)`（若无则用 `--l-amber`） | 需先确认变量是否存在 |
| 其他 | `var(--l-text-dim)` | 次级文本色 |

要求：
- 全项目唯一映射，卡片 / 图表 / 徽章都从这里取
- 不允许返回裸色值（否则切主题会漏色）
- 若确需第 4~6 种语义色而现有槽位不够，**先报批**是否扩展 `design/tokens.json`（当前判断：用现有槽位即可）

---

## 附录 C：原型 ↔ 项目 页面映射（演示用）

| 原型页（`id`） | 项目落点 | 差距 | 演示建议 |
|---|---|---|---|
| `page-home` 首页 | `features/overview/OverviewView.vue` | 项目有 hero + 存储概览 + 媒体统计 + 磁盘健康 + 快捷入口 + 近期活动；原型多了 KPI 行、继续观看、类型分布 | 讲"KPI 行 + 继续观看"两处即可，数据后端全有 |
| `page-files` 文件 | `features/browse/BrowseView.vue` | 项目是网格 + 面包屑 + 多选条；原型是三栏 + 右侧详情 Drawer + 右键菜单 | 最大改造点，演示时讲信息密度 |
| `page-media` 媒体 | `features/media/MediaView.vue` + `features/music/MusicView.vue` | 项目已拆独立音乐页与 MiniPlayer；原型合并在媒体页 | 讲"合并 vs 拆分"的取舍 |
| `page-chat` 对话 | `features/space/SpaceView.vue` | 项目是单账号收件箱（SSE）；原型是协作对话形态 | 强调语义差异，避免误改 |
| `page-transfer` 传输 | `components/taskcenter/TaskCenter.vue`（由 `components/layout/AppLayout.vue` 承载，**无独立路由**） | 项目没有独立"传输页"，是随时可开的面板 | 讲"面板 vs 页面"的形态差异 |
| `page-photo-backup` 相册备份 | `features/devices/DevicesView.vue` + 设置内备份 | 项目无独立页 | 可作 C 类归位示例 |
| `page-vault` 保险箱 | `features/vault/VaultView.vue` | 功能齐 | 视觉对齐 |
| `page-backup` 备份 | 设置「异地备份」页签 | 项目在设置弹窗内 | 讲"弹窗 vs 页面" |
| `page-storage` 存储分析 | `features/storage/StorageView.vue` | 项目一页 7 页签；原型拆两页 | 不建议拆，与"减少层级"目标相反 |
| `page-inspect` 巡检 | 同上（巡检页签） | 同上 | 同上 |
| `page-system` 用户与设备 | `features/devices/` + `settings/UsersPanel.vue` | 项目拆两处 | C 类归位示例 |
| `page-settings` 设置 | `components/settings/SettingsModal.vue`（7 页签） | 原型 4 分组页；项目弹窗页签 | 形态差异需先确认 |
| `page-search` 搜索 | `features/search/` | 齐 | 视觉对齐 |
| `page-libraries` 存储库 | 侧栏动态库列表 + 设置 | 项目无独立管理页 | 需决定是否新增页 |
| `page-tasks` 后台任务 | `components/taskcenter/TaskCenter.vue` | 无独立路由 | 需决定是否新增页 |
| 手机稿（切换按钮） | `MainActivity` 5 Tab（首页/文件/媒体/传输/我的） | 结构与原型基本同构 | 讲 5 Tab 与二级页的进出层级 |

> 原型顶部 `switch-btn` 可切换「Web 管理端 / Android 客户端」两套稿，演示时可直观对照两端。

---

## 附录 D：待确认决策

1. **设置形态**：维持弹窗（现状）还是改成原型那样的整页？——改成整页会新增路由，属于结构改动，需批准。
2. **存储分析是否拆页**：原型拆「存储分析 / 存储巡检」两页，项目一页 7 页签；建议**不拆**（与减少层级的目标一致）。
3. **是否新增两个独立页**：`存储库管理`、`后台任务`——原型有，项目当前分别散在侧栏与面板里。
4. **服务端改造范围**：类型分布要做到 6 类（文档 / 压缩包）需要改 `breakdown` 的 kind 分桶；继续观看、运行时长、备份健康度**无需改服务端**。
5. **是否顺带更新 `AGENTS.md` 的版本表**（1.18.3 / 1.10.3 / 1.8.50 → 实际值）。

---

**文档结束**

有疑问请在阶段 0 清单时提出，不要带着疑问动手。
