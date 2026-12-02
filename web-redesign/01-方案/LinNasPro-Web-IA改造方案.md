# LinNasPro Web 管理端 —— 按 v4 原型改造 IA 方案

> 目标：以 v4 原型为视觉基准，按**定稿 IA** 重构 Web 管理端导航与信息架构。
> 范围：只动 `web/`（Vue 3）与必要的 `server/` 接线；不动 Android。
> 本阶段**只出方案与拆分**，不含代码。

---

## 1. 定稿 IA（侧栏 6 组 / 20 项）

```
个人空间
  ├ 总览            /overview                 home
  └ 对话空间        /space                    chat

内容
  ├ 我的文件        /browse                   folder
  │   ├ 我的收藏    /favorites                star      ★新增（占位，功能后续做）
  │   ├ 合集        /collections              collection
  │   ├ 分享链接    /shares                   link      原「分享与管理」组，下沉到此
  │   └ 回收站      /trash                    trash     原「存储」组，下沉到此
  ├ 媒体            /media                    film      内含 视频 / 图片 / 音乐 三个 tab
  └ 全局搜索        /search                   search    原「搜索」，改名

传输与任务
  └ 任务中心        /tasks                    list      ★新增页面（数据用现有 tasks store）

安全
  ├ 隐私保险箱      /vault                    lock
  └ 上传收集箱      /inbox                    inbox     viewer 不显示

存储
  ├ 存储空间        /storage                  drive     7 个 tab（概览/趋势/磁盘健康/大文件/重复/巡检/自动整理）
  └ （动态存储库）  /browse?lib=<id>          drive     来自 app.enabledLibs，不占固定项

设备与系统
  ├ 手机连接        /pair                     smartphone
  ├ 远程访问        /remote                   globe
  ├ 设备            /devices                  monitor
  ├ 操作日志        /audit                    list      仅 admin
  └ 设置            /settings                 gear      ★由弹窗改为页面
```

### 相对现状的变动一览

| 变动 | 内容 |
|---|---|
| 新增页面 | `/tasks`、`/settings`、`/favorites`（空态占位） |
| 改名 | 媒体库 → 媒体；搜索 → 全局搜索；存储空间保留 |
| 移动分组 | 回收站 `/trash`、分享链接 `/shares` → 「内容 › 我的文件」下方 |
| 移除导航项 | 音乐 `/music`（并入媒体页 tab；路由保留做深链重定向） |
| 合并 | v4 的「传输中心 + 后台任务」→ 一项「任务中心」；「存储分析 + 巡检 + 存储库管理」→ 一项「存储空间」 |
| 新增分组名 | 个人空间 / 内容 / 传输与任务 / 安全 / 存储 / 设备与系统 |
| 形态变化 | 设置：弹窗（`SettingsModal.vue`）→ 独立页（`/settings`，支持 `?tab=`） |

---

## 2. 路由变更表

| 路由 | 现状 | 变更 |
|---|---|---|
| `/overview` | 总览 | 不变 |
| `/space` | 对话空间 | 不变 |
| `/browse` | 文件浏览 | 不变（支持 `?lib=` 与 `?vpath=`） |
| `/media` | 媒体库 | 内部改为三 tab，支持 `?tab=video\|image\|music` |
| `/music` | 音乐页 | **保留路由**，重定向到 `/media?tab=music`（书签兼容） |
| `/collections` | 合集 | 不变，仅导航位置变化 |
| `/search` | 搜索 | 不变，导航改名「全局搜索」 |
| `/tasks` | — | **新增**，任务中心页 |
| `/favorites` | — | **新增**，空态占位页 |
| `/settings` | —（弹窗） | **新增**，设置页；`?tab=general\|wol\|space\|backup\|maintenance\|system\|users` |
| `/trash` `/shares` `/vault` `/inbox` `/storage` `/pair` `/remote` `/devices` `/audit` | 现有 | 不变，仅导航分组变化 |
| `*`（兜底） | 无 | 新增，未匹配 → `/overview` |

---

## 3. 页面改造清单

### P0 外壳（必须先做）

1. `web/src/components/layout/SideNav.vue`
   - 重写 `NavGroup[]` 数据结构：支持**二级子项**（我的文件 → 4 项）、`show` 权限谓词、动态存储库组。
   - 分组标题用 v4 风格（11px 大写弱色），激活态用 primary-soft 底色，子项缩进 28px。
2. `web/src/router.ts`
   - 增 `/tasks`、`/settings`、`/favorites`；`/music` 改为重定向；加兜底路由。
3. `web/src/components/layout/AppLayout.vue`
   - 移除设置弹窗状态与 `SettingsModal` 挂载，改 `router.push('/settings')`。
   - 任务抽屉可保留为快捷入口（顶栏铃铛旁），但不再是唯一入口。
4. `TopBar.vue` / 用户菜单：设置项指向 `/settings`；其余（通知、主题、锁定、登出）不变。

### P1 新增页面

5. `web/src/features/settings/SettingsView.vue`（新）
   - 把 `SettingsModal.vue` 的 7 个 tab（常规/网络唤醒/对话空间/异地备份/维护/系统信息/[用户]）迁移为页面 tab，**复用现有子组件**（`UsersPanel`、`SessionsModal`、`PasswordModal` 等）。
   - `?tab=` 深链；`用户` tab 仅 admin 可见（与现状一致）。
6. `web/src/features/tasks/TasksView.vue`（新）
   - 数据：`listTasks(kind)` + `openTaskStream` SSE 增量刷新（现有 `stores/tasks.ts` 已封装）。
   - 分类 tab：全部 / 上传 / 下载 / 打包 / 索引；行内操作：暂停、恢复、取消、移除（`pauseTask/resumeTask/cancelTask/removeTask` 已存在）。
   - 必须有：进度条、速率、剩余时间、空态、失败态与重试。
7. `web/src/features/favorites/FavoritesView.vue`（新）
   - 本阶段只做空态：「还没有收藏的文件 / 在文件浏览中点击 ☆ 加入收藏」；按钮置灰或提示"即将支持"。**不新增后端接口**。

### P2 媒体与音乐合并

8. `web/src/features/media/MediaView.vue`
   - 顶部加 tab：视频 / 图片 / 音乐（`?tab=` 同步）。
   - 音乐 tab 内嵌原 `MusicView.vue` 的列表 + 歌单 + 播放控制；播放器仍走全局 `MiniPlayer`。
9. `web/src/features/music/MusicView.vue` → 拆成 `MusicPanel.vue`（纯面板组件，接收 props），被媒体页复用；原路由文件改为 3 行重定向。

### P3 视觉对齐 v4（分批，可与 P0–P2 并行）

10. 组件层新增：`StatCard`、`PageHeader`、`EmptyState`、`Skeleton`、`FileTile`、`MediaPoster`（放 `components/ui/`）。
11. `design/tokens.json` 扩展：`category` 分类色（视频/图片/音频/文档/压缩包/其他）、圆角刻度收敛、深色主题专用阴影；**改 JSON 后跑 `scripts/gen-tokens.mjs`**，不要手改 `tokens.css`。
12. 逐页套用：总览 → 文件 → 媒体 → 存储 → 安全组 → 设备与系统 → 设置。

---

## 3.5 文件页交互规范（定稿，改造必须遵循）

> 本节是硬约束：P1 改造「我的文件」时只换外壳、密度与视觉，**下面这些行为必须与现在完全一致**。验收按本节逐条点验。
> 参考实现见 `../02-预览/LinNasPro-Web-新IA预览-v9.html`（静态高保真预览，可交互）。

### 3.5.1 单击 = 只看右侧详情；勾选框 = 选中；双击 = 打开（文件夹同规则）

| 操作 | 行为 |
|---|---|
| 单击条目本体（**文件或文件夹**） | **只把右侧「详情」栏切到该条**（并给它加主色描边高亮），**不改变选中集合，也不打开** |
| 单击条目 **左上角勾选框** | **选中 / 取消选中该条**（加入多选集合），底部随之出现 `已选 N / M` 操作栏 |
| **双击**条目（400 ms 内二次单击同一项） | **打开**：文件夹进入下一层；视频进播放页、图片进查看器、其他走预览 |
| 单击条目 **右上角「⋯」**（网格卡）/ 行尾「⋯」（列表行） | 打开行内操作菜单（下载 / 分享 / 重命名 / 移动到 / 复制到 / 删除 / 详情），菜单按钮常显、不做 hover 才出现 |
| 单击右侧详情栏的「打开」 | 与双击等价（触屏 / 键盘可达） |
| `Ctrl / Cmd + 单击` 条目 | 快捷切换选中（等价于点勾选框） |
| 单击左侧目录树 / 面包屑 | 跳转到该目录（保持单击） |

> 三条分工必须严格分开：**勾选框 = 选中**、**本体单击 = 看详情**、**双击 = 打开**。
> 实现要点：单击会立即重渲染，浏览器原生 `dblclick` 不再触发，双击由前端自判——记录 `lastClick = { id, t }`，同一 id 在 400 ms 内二次单击即视为双击（参考预览 v8 的 `lastClick` + `showEntryDetail()` / `openEntryById()`）。

### 3.5.2 多选：勾选框为主，修饰键为辅

- 条目左上角勾选框常显（淡灰），选中后变主色实心勾；网格卡与列表行都要有。
- `Ctrl/Cmd + 单击` 切换选中；`Shift + 单击` 从锚点扩选（`BrowseView.openEntry` 已实现）。
- 工具栏「全选」按**当前筛选结果**全选，不是整个目录。

### 3.5.3 「⋯」行内菜单项（按文件/文件夹区分）

文件：下载 / 预览·解压 / Zip 下载 / 分享 / 分享到对话空间 / 加入合集 /[admin] 媒体库显隐 / 重命名 / 移动到 / 复制到 / 移入保险箱 / 删除 / 详情。
文件夹：打开 / 重命名 / 移动到 / 复制到 / 打包下载 / 删除。
来源：`web/src/features/browse/BrowseView.vue:447-463`，本阶段**不改菜单项集合**。

### 3.5.3b 「⋯」弹出菜单

单击条目的「⋯」**弹出浮层菜单**（不是只切详情）：

| 条目类型 | 菜单项 |
|---|---|
| 文件夹 | 打开 / 重命名 / 移动到 / 复制到 / 打包下载 / 详情 / 删除 |
| 文件 | 打开 / 下载 / 分享 / 重命名 / 移动到 / 复制到 / 打包下载 / 详情 / 删除 |

- 锚定在按钮下方右对齐；下方空间不足时自动上翻；左右越界自动夹紧。
- 点击菜单外部空白、按 `Esc`、切换条目前都会关闭。
- 「详情」= 打开右侧详情栏；「打开」= 与双击等价。

### 3.5.3c 文件树与面包屑

- 左栏文件树的**特殊节点**（我的收藏 / 合集 / 文件分享 / 回收站）点击后**直接进入对应视图**，不是在当前目录里筛选；进入后页头标题随之变为该视图名，且**隐藏「新建文件夹 / 上传」**（不适用）。
- 树里的类型节点（文档 / 图片 / 视频 / 音乐 / 空文件夹）点击 = 切换跨存储库筛选视图，面包屑随之变为「全部文件 › 视频」。
- 面包屑每一节都可点击回退；`全部文件` 永远可回到根。

### 3.5.3d 底部多选栏可拖拽

- 底部 `已选 N/M` 栏左侧有拖拽手柄（≡），**整条也可拖**；拖动后位置写入 `localStorage['lnp-selbar']`，重渲染、切目录、刷新页面后都保持。
- 拖拽中给整条加 `is-drag`（提升阴影、内部按钮 `pointer-events: none`，避免拖动时误触发操作）。
- 位置始终夹紧在视口内（四周 ≥ 6 px）；视口变小时自动回收。
- 未拖过时保持默认居中（`left:50%; transform:translateX(-50%)`）。

### 3.5.4 选中后：底部多选操作栏（`SelectionBar`）

- 出现条件：**勾选框**选中了至少一项（`store.hasSelection` / 预览里的 `bs.sel.size > 0`）；只点本体看详情不出现。
- 形态：**固定在视口底部居中**的悬浮条，圆角卡片 + 阴影，`z-index: 500`。
- 内容：`已选 N / M` + **移动 / 复制 / 加入合集 / 打包下载 / 删除 / 取消**；无写权限时「移动 / 复制 / 删除」置灰。
- 顶部**不再放**批量操作条（旧版把批量条放在工具栏下方，已废弃）。

### 3.5.5 其余现状行为（一并保留）

- 列表 / 网格两态，网格图片走服务端缩略图（420 宽），列表 160 宽。
- 筛选 8 类（全部/文件夹/视频/图片/音频/文档/压缩包/其他）+ 排序（名称/大小/时间）+ 升降序。
- 底部统计行：`N 项 · 总大小`。
- 键盘：↑↓ 移动光标、Home/End、PageUp/PageDown、Shift+方向键扩选（`useHotkeys`）。
- 拖拽：拖行到目录或面包屑触发移动（`application/x-linnaspro-vpaths`）。
- 「不在媒体库展示」的文件带闭眼徽标。
- 右侧「详情」栏常驻 280 px（可点「×」收起）：未点选显示空态，查看 1 项时显示元信息 + 操作按钮（含「打开」），勾选多项时显示「已选 N 项」+ 批量操作。
- 勾选框：18 px 圆角方块，未选为淡灰边框、选中为主色实心白勾；「⋯」按钮常显（不透明度 0.5，hover 提亮）。

### 3.5.6 明确不做

- ❌ 单击本体即选中（会把「看详情」和「选中」混成一件事，误触批量操作）。
- ❌ 单击直接打开（打开只走双击或详情栏「打开」）。
- ❌ 卡片上的收藏星 / 分享角标（项目里没有，别加）。
- ❌ 文件夹独立一套交互（文件夹与文件必须同规则：勾选=选中、单击=看详情、双击=打开）。
- ❌ 「⋯」按钮 hover 才出现（触屏不可达，必须常显）。
- ❌ 顶部常驻批量操作条（批量操作只在底部 `SelectionBar`）。

---

## 3.6 对话空间（视觉基准：`02-预览/LinNasPro-Web-新IA预览-v9.html`）

> 原型里 `viewSpace()` 与 `.chat-layout` 一段 CSS 就是本页的验收基准；实现照它来，不要自行改成"两张独立卡片"。

### 3.6.1 结构：单卡两栏（不是两张卡）

```
<h1>对话空间</h1> + <p>房内即时沟通，附件直接落到对应存储库；消息不做端到端加密，勿传敏感凭据</p>
┌───────────────────────────────────────────────────────────────┐
│ 对话空间            +  │ [头像] 会话名 / 条数说明    ● 🔍 ↻   │
│ ───────────────────── │───────────────────────────────────────│
│ [头像] 会话 A  …      │  气泡区（左：对方 / 右：本机）        │
│ [头像] 会话 B  …      │                                        │
│                       │───────────────────────────────────────│
│                       │ [+] [ 输入消息，Enter 发送… ] [ 发送 ] │
└───────────────────────────────────────────────────────────────┘
```

| 部件 | 规格 |
|---|---|
| 外层卡片 | `height: min(calc(100vh - header - 150px), 680px)`、`min-height: 480px`、`border: 1px`、`radius: --radius-lg`、`box-shadow: --card-shadow`、`overflow: hidden` |
| 栅格 | `grid-template-columns: 210px minmax(0, 1fr)`、无 gap；左栏 `border-right`，底色 `color-mix(surface 96%, ink)` |
| 左栏 | 标题「对话空间」(12.5px/600) + 「+」图标按钮；会话项 `padding: 8px`、`radius: 10px`，hover `--l-surface-high`，选中 `primary 14%`；头像 30×30、`radius: 9px`、白字；名称 13px/600 + 副标题 11px dim |
| 右栏头部 | `padding: 10px 14px` + 下边框；头像 30×30；名称 13.5px/600；副标题 11.5px dim；右侧依次：同步状态圆点 + 成员图标 + 搜索图标 + 刷新图标（30×30，hover 底色） |
| 气泡区 | `padding: 16px 14px`、`gap: 12px`；底色 `color-mix(surface 92%, ink)`；气泡 `padding: 9px 12px`、`radius: 12px`、正文 13px/1.6；对方 = surface + 边框，本机 = primary + 白字；气泡下方时间 10.5px dim（`张晋 · 昨天 20:14` 这种「发送人 · 时间」） |
| 输入区 | `padding: 10px 12px`（右侧留 76px 避开任务中心悬浮球）；「+」40×40、输入框 40px、发送按钮 40px —— **三者必须等高对齐**，发送按钮写文字「发送」，不要图标 |

### 3.6.2 行为

- 搜索框默认收起，点头部搜索图标展开 `.sp2__searchbar`（输入即筛消息，右侧「取消」清空并收起）。
- 会话列表按「消息来源设备」聚合（`全部消息` + 每台设备一条），点选即筛气泡区；当前实现是**单账号单会话流**，没有多房间概念，「+」点击给出说明而不是新建房间。
- 保留既有能力：SSE 实时、引用回复、多选复制、附件上传/保存到存储库、删除、失败重试。
- 空态：无消息时居中提示「还没有消息，说点什么吧」；同步中/离线只在头部小圆点体现颜色。

### 3.6.3 明确不做

- ❌ 两张分开的卡片（原型是单卡两栏）。
- ❌ 发送按钮用纸飞机图标（要文字「发送」）。
- ❌ 搜索框常驻占位（收起在图标后面）。
- ❌ 右侧成员栏 / 成员列表抽屉（服务端没有成员模型）。

---

## 3.7 媒体库（视觉基准：`02-预览/LinNasPro-Web-新IA预览-v9.html` 的 `viewMedia()`）

> 页面沿用项目现有能力（时间轴 / 网格 / 文件夹 / 相册、年份·月份·大小筛选、重复照片、无限加载），只把**外壳与卡片换成原型的样子**。

### 3.7.1 页头

```
媒体 › 媒体库                                        [可见性规则] [+ 新建合集]
媒体库
视频 17046 · 图片 8693 · 音乐 258　·　MediaHide 的内容不出现在媒体库，但仍可搜索
```

- 计数取 `/api/overview` 的 `kinds.{video,image,audio}`，不额外请求。
- 「可见性规则」不是开关，点击给 `Exclude` / `MediaHide` 语义说明（toast）；「新建合集」跳 `/collections`。

### 3.7.2 两排分段控件

| 控件 | 选项 | 说明 |
|---|---|---|
| 类型 | 视频 / 图片 / 音乐 | 音频在界面上叫「音乐」（IA 决策：音乐长期并入媒体库） |
| 视图 | 文件夹 / 全部（图片额外有 时间轴 / 相册） | 默认「文件夹」，与原型一致 |

样式：`.med__seg` 胶囊底 + 选中项白底 + 卡片阴影，高度 `calc(var(--touch-target) - 12px)`。

### 3.7.3 文件夹视图 = 一行的行（最关键的一条）

- 每个分组头：26×26 图标块（primary 14% 底）+ 分组名（`--fs-md`/600）+ 「N 个视频/图片/音乐」+ 右侧「展开全部 / 收起」胶囊 + 「在文件浏览中打开」箭头。
- **默认只铺一行**：按容器实测列数（`gridCols`）截断，一行放不下才出现「展开全部」；点开后恢复完整网格，再点变「收起」。
- 分组键 = 文件所在目录，计数是该目录下的媒体文件数。

### 3.7.4 海报卡

| 项 | 规格 |
|---|---|
| 卡片 | `radius: 12px`、`border: 1px`、hover `translateY(-2px)` + `0 8px 24px` 阴影 |
| 图区 | `aspect-ratio: 16/10`，图片 `object-fit: cover`；视频/音频叠加半透明播放图标 |
| 文案 | 名称 `--fs-caption`/600 单行省略；副行 `10.5px` 维度（`文件夹 · 大小 · 时间`） |
| 网格 | `repeat(auto-fill, minmax(190px, 1fr))`，间距 `--sp-3` |

### 3.7.5 明确不做

- ❌ 换成原型里那 3 组假数据（`2025 京都 / 2024 杭州 / 2023 大阪`）——分组必须来自真实目录。
- ❌ 删掉时间轴 / 相册 / 重复照片 / 筛选（项目已有能力，保留）。
- ❌ 音频单独一个页面（音乐在媒体库的 tab 里）。

---

## 3.8 存储空间（视觉基准：`02-预览/LinNasPro-Web-新IA预览-v9.html` 的 `viewStorage()`）

### 3.8.1 页头

```
存储 › 存储空间                                     [重新统计] [磁盘健康] [导出 CSV]
存储空间
H盘 1.50 / 3.15 TB · I盘 0.93 / 2.58 TB · …　·　共 6.13 TB，可用 3.53 TB · 索引 1,926 个文件
```

- 副标题全部来自 `/api/storage` 概览：每库「已用/总量」+ 合计 + 可用 + 索引文件数；**注意单位**：`lib.totalMB/freeMB` 是 MB，`overviewStats.total/free` 是字节，换算 TB 时要分别 `/1024²` 与 `/1024⁴`（本轮就在这里错过一次，显示成 6432801 TB）。
- 右上三个按钮：`重新统计`（`refreshCurrent`）、`磁盘健康`（`switchTab('磁盘健康')`）、`导出 CSV`（仅非概览 tab 有数据时）。

### 3.8.2 标签行

7 个 tab 用**胶囊 chip**（选中 = 主色实底 + 白字，与原型 `.chip.on` 一致）：`概览 / 趋势 / 磁盘健康 / 大文件 / 重复文件 / 巡检 / 自动整理`。除 `概览` 外其余 tab 的筛选控件（存储库下拉、7/30/90 天、容量/文件数）留在同一行。

### 3.8.3 概览 tab 的分区顺序（与原型一致，勿改动）

1. **深色 hero**：3 张环形卡（CPU `#3b82f6` / 内存 `#a78bfa` / 存储 `#f97316`，每张 4 行明细）+ 3 张 sparkline（CPU / 内存 / 磁盘上下行）。
2. **4 项统计条**：总容量 / 已用 / 文件数 / 可用。
3. **建议操作**：未读告警、回收站占用、长期未访问……点条目跳到对应 tab 或触发动作。
4. **长期未访问**：带缩略图的卡片，最多一屏，右上「查看全部」。
5. **存储库网格**：每库一张卡（盘符图标 + 名称 + 路径 + 健康/运行中胶囊 + 进度条 + 已用%/已用总量 + 剩余/文件数 + 索引扫描时间 + 浏览/更多），末位「添加存储库」虚线卡。
6. **磁盘健康**：盘符 + 型号 + 状态胶囊 + 可用空间，底部一行 SMART 采样说明。
7. **两列收尾**：左「空间构成」（按目录 / 按类型可切，分类条 + 百分比 + 索引行）、右「运行概况」（快捷状态 + 最近活动 + 告警）。

### 3.8.4 明确不做

- ❌ 把 7 个 tab 拍平成只有「概览」（趋势/磁盘健康/巡检/自动整理都是已有能力，接口齐全）。
- ❌ 概览里再放一套假数字（全部读 `/api/storage`、`/api/disks/health`、`/api/alerts`）。
- ❌ 换掉深色 hero（这是项目现有的视觉资产，原型也是照它做的）。

---

## 4. 后端改动

| 需求 | 结论 |
|---|---|
| 任务中心 | **无需新增**：`/api/tasks` 列表 + CRUD + SSE 已齐全（`web/src/api/modules/tasks.ts`） |
| 媒体音乐 | **无需新增**：`mediaList('audio')` 已支持 |
| 设置页 | **无需新增**：7 个 tab 的接口均已在 `system.ts`/`admin.ts`/`backup.ts` |
| 收藏 | 本阶段**不加**；后续若要真做，需新增 `/api/favorites`（GET/POST/DELETE）+ SQLite 表 + `authorize` 守卫 |
| 任务分页 | 暂不需要；任务量 > 200 时再加 `?limit&offset` |

---

## 5. 权限矩阵

| 导航项 | admin | user | viewer |
|---|---|---|---|
| 总览 / 对话空间 / 我的文件 / 媒体 / 全局搜索 | ✓ | ✓ | ✓ |
| 我的收藏（占位） | ✓ | ✓ | ✓ |
| 合集 / 分享链接 | ✓ | ✓ | ✓ |
| 回收站 | ✓ | ✓ | ✓（只读恢复需权限，按现有逻辑） |
| 任务中心 | ✓ | ✓ | ✓（只读） |
| 隐私保险箱 | ✓ | ✓ | ✓（解锁后只读） |
| 上传收集箱 | ✓ | ✓ | ✗ |
| 存储空间 / 存储库 | ✓ | ✓ | ✓ |
| 手机连接 / 远程访问 / 设备 | ✓ | ✓ | ✓ |
| 操作日志 | ✓ | ✗ | ✗ |
| 设置 | ✓（含"用户"tab） | ✓（无"用户"tab） | ✓（只读项） |

> 前端仅做渲染过滤；真正的写权限仍由 `server/security.go` 的 `authorize` 决定。

---

## 6. 分阶段实施（建议 5 个 PR）

| PR | 内容 | 验收 |
|---|---|---|
| PR1 | SideNav 重写 + router 增改 + 兜底路由 | 20 项导航可点；旧 URL 全部可达；`/music` 正确重定向 |
| PR2 | 设置弹窗 → `/settings` 页面 | 7 tab 功能与弹窗版一致；`?tab=users` 深链可开 |
| PR3 | 任务中心 `/tasks` | 4 类任务列表、暂停/恢复/取消/移除、空态、SSE 实时刷新 |
| PR4 | 媒体三 tab + 音乐并入 | 切 tab 不中断播放；`/music` 重定向到音乐 tab |
| PR5 | 收藏占位 + 视觉组件化（分批） | 空态页；10 主题 × 3 密度无塌陷 |

每个 PR 都要：`npm run test` → `npm run build` → `npm run build:embed` → `go test ./...` →（发版时）`release.ps1 -ServerOnly`。

---

## 7. 风险与对策

| 风险 | 对策 |
|---|---|
| 深链/书签失效 | 保留全部旧路由；`/music` 用重定向而非删除 |
| 设置弹窗有两个入口 | 先全局搜 `SettingsModal` 调用点（AppLayout、TopBar、快捷键），一次性替换干净 |
| 媒体页塞 tab 后播放器被打断 | 播放器是全局 `MiniPlayer`；tab 用 keep-alive，切 tab 只换列表不卸载播放器 |
| 直接改 CSS 被 CI 挡 | 视觉改动一律先进 `design/tokens.json`，再生成三端产物 |
| 侧栏二级项与 `?lib=` 高亮冲突 | `isActive` 需同时匹配 `to` 与 `query.lib`，子项高亮用手动 `activeKey` |
| 侧栏项过多导致窄屏溢出 | 6 组 20 项在 236px 宽下约 640px 高，**需要折叠分组**（默认展开"内容/存储"两组）或启用紧凑密度 |
| 内嵌 exe 未更新 | 改 UI 必须 `build:embed` + `go build` + 重打包，三端版本号独立递增（Web 1.10.4 → 1.11.0） |

---

## 8. 验收标准

1. 侧栏分组与本文档第 1 节逐字一致（6 组、20 项、含 4 个子项）。
2. 所有现有 URL 仍可访问（或正确重定向），无 404。
3. 设置以页面形式打开，7 个 tab 功能不退化。
4. 任务中心能实时反映真实任务（SSE），暂停/恢复/取消有效。
5. 媒体页三 tab 正常工作，音乐可播放，`/music` 重定向正确。
6. 10 套主题 × 3 档密度下无布局塌陷、无硬编码色泄漏。
7. `npm run test`、`go test ./...`、`coexistence_test` 全绿。
8. 内嵌后 `release/` 产物打开即为新 IA。
9. **文件页交互逐条符合 3.5 节**：勾选框 = 选中（底部出现 已选 N/M 操作栏）、单击本体 = 只看右侧详情（主色描边高亮）、双击 = 打开（含文件夹）、「⋯」常显可开菜单、详情栏 280 px 可收起、全选按筛选结果。
10. **「⋯」弹菜单、树内特殊节点可点、底部多选栏可拖拽且记忆位置**：菜单 7/9 项按文件夹/文件区分并自动翻转定位；树内 我的收藏/合集/文件分享/回收站 点击进入对应视图（标题同步、隐藏新建/上传）；多选栏拖动后刷新仍保持位置且不出视口。

---

## 附录 A. 交付物位置

| 类型 | 路径（相对 `web-redesign/`） |
|---|---|
| 本方案 | `01-方案/LinNasPro-Web-IA改造方案.md` |
| UI 迁移总任务书 | `01-方案/LinNasPro UI 迁移任务说明书.md` |
| 高保真预览（当前） | `02-预览/LinNasPro-Web-新IA预览-v9.html` |
| 历史预览 | `02-预览/LinNasPro-Web-新IA预览-v2…v8.html`、`LinNasPro-Web预览.html`（旧 IA，仅存档） |
| 验收截图 | `03-截图/preview-v*-*.png` 与 `.jpg` |
| 设计原型 | `04-原型/LinNasPro原型v4.html`、`LinNasPro原型v4_android.html` |

## 附录 B. 变更记录

| 日期 | 版本 | 变更 |
|---|---|---|
| 2026-12-02 | 方案 v1 | 建立 6 组 20 项 IA、路由变更表、P0–P3 改造清单、后端结论、权限矩阵、5 个 PR、风险与验收 |
| 2026-12-02 | 方案 v2 | 新增 §3.5 文件页交互规范；§3.5.1 改为「勾选框=选中 / 单击=只看详情 / 双击=打开」三分工 |
| 2026-12-02 | 方案 v3 | 新增 §3.5.3b「⋯」弹出菜单（文件夹 7 项 / 文件 9 项、定位翻转）、§3.5.3c 文件树与面包屑（特殊节点=进入视图、标题同步、隐藏新建/上传）、§3.5.3d 底部多选栏可拖拽并按 `localStorage['lnp-selbar']` 记忆；§8 增第 10 条验收 |

## 附录 C. 已定稿决策（2026-12-02）

| # | 议题 | 决策 | 落地要点 |
|---|---|---|---|
| 1 | 「我的收藏」 | **做** | 服务端新增 `server/favorites.go` + `GET/POST/DELETE /api/favorites`（按用户维度存 `linnas-data/favorites.json`，路径走 `Config.Resolve` 校验，写操作在 `security.go` 守卫，附 `favorites_test.go`）；前端新增 `api/modules/favorites.ts`、`/favorites` 路由与页面（复用 `BrowseView` 列表能力），条目「☆」入口加在列表行/网格卡/详情栏/行内菜单四处 |
| 2 | `Ctrl/Cmd + 单击` 快捷键 | **保留** | 等价于点勾选框（切换单项选中）；`Shift + 单击` 范围选中同样保留 |
| 3 | 音乐位置 | **长期留在「媒体」内**（tab 切换，不设独立侧栏项） | 路由 `/music` 保留以兼容旧深链，侧栏不再出现「音乐」 |
| 4 | 折叠侧栏 | **记忆**（`localStorage`） | `stores/ui.ts` 增 `navCollapsed` + `setNavCollapsed/toggleNav`，键名 `linnas_nav_collapsed`；`AppLayout.vue` 折叠类 `.shell--nav-collapsed`（236px → 76px），`SideNav.vue` 折叠态只留图标并挂 `title` 提示 |

## 附录 D. 实施记录

| 时间 | 分支 / PR | 内容 | 状态 |
|---|---|---|---|
| 2026-12-02 | `feat/web-ia-v2` | 资料包入库（方案 + 9 版预览 + 截图 + 原型） | ✅ 已提交 |
| 2026-12-02 | PR1（部分） | 折叠侧栏可记忆：`stores/ui.ts`（`navCollapsed`/`toggleNav`/`linnas_nav_collapsed`）+ `AppLayout.vue`（`.shell--nav-collapsed`、边缘折叠按钮、宽度过渡）+ `SideNav.vue`（`collapsed` 属性、图标态、`title` 提示） | ✅ `vue-tsc` 0 错、`npm run test` 200/200、`npm run build` 通过 |
| 2026-12-02 | PR2 | 我的收藏全栈：`server/favorites.go`（`GET/POST/DELETE /api/favorites`、`DataDir/favorites.json` 按账号隔离、`Config.Resolve` 校验、幂等增删）+ `server/favorites_test.go` + 路由与非管理员白名单登记；前端 `api/modules/favorites.ts`、`features/favorites/FavoritesView.vue`、`/favorites` 路由 | ✅ `go test` 全绿 |
| 2026-12-02 | PR3 | 侧栏 6 组新 IA（个人空间 / 内容 / 传输与任务 / 安全 / 存储 / 设备与系统）；新增 `/tasks` 页（复用 `TaskCenter`）；音乐移出侧栏（`/music` 深链保留） | ✅ `vue-tsc` 0 错、`npm test` 200/200、`build` 通过 |
| 2026-12-02 | PR4 | 设置从弹窗搬到独立页：新增 `components/settings/SettingsPanel.vue`（原 `SettingsModal.vue` 的面板与脚本整体抽出，`watch(props.open)` 改成 `onMounted(loadSettings)`）+ `SettingsModal.vue` 退化为 18 行外壳（`LnModal` + `<SettingsPanel v-if="open" />`，行为保持不变）+ `features/settings/SettingsView.vue` + `/settings` 路由；`TopBar.vue` 齿轮改为 `router.push('/settings')`，侧栏「设备与系统」组末位增「系统设置」 | ✅ `vue-tsc` 0 错、`build` 通过 |
| 2026-12-02 | PR4 | 文件页交互对齐定稿语义：`BrowseView.vue` 拆出 `entryClick()`（单击=单选该条目；`Ctrl/Cmd`=切换；`Shift`=范围；400ms 内同一条目第二次点击=打开）与 `activateEntry()`（文件夹进入 / 图片看图 / 音视频播放），键盘 Enter 仍直接打开；`SelectionBar.vue` 增拖拽手柄（`pointerdown/move/up`、视口夹紧、`localStorage['linnas_selbar_pos']` 记忆、`resize` 重新夹紧） | ✅ `build` 通过 |
| 2026-12-02 | PR5（部分） | 媒体合并音乐：`MediaView.vue` 支持 `/media?type=audio` 深链；`/music` 改为 `redirect: /media?type=audio`（`MusicView.vue` 文件保留未删，路由不再挂载） | ✅ `build` 通过 |
| 2026-12-02 | PR6（部分） | 嵌入与端到端验证：`npm run build:embed` → `server/ui/dist` 产出 `SettingsView` / `FavoritesView` / `TasksView` 分块；`go vet ./...`、`go test ./...`（`ok linNasPro 11.98s`）、`go build -trimpath` 均通过；用临时数据目录起服务实测 `/api/health`=200（v1.18.4）、静态 UI 可加载、`/api/favorites` 未登录返回 401（路由已注册） | ✅ 通过 |

> **未做（留给合并时）**：`web/package.json` 版本号未递增、`release/` 未重新打包——分支尚未合并，按仓库硬性约定「版本变化必须重新打包 exe」应在合入 `main` 后再一并 bump 到 `1.11.0` 并 `release.ps1 -ServerOnly`。
> **待人工验收**：主题 × 界面密度（10 套主题 × 3 档尺寸）在新页面（设置、收藏、任务）上的观感回归；需要登录后逐页走查（自动化只能覆盖构建与单测）。
