# LinNasPro Web 管理端 · 现状梳理与优化清单

> 梳理对象：分支 `feat/web-ia-v2`（相对 `main` 39 个提交）
> 梳理方式：只读代码 + 只读运行态，未重启任何实例、未改任何业务代码
> 梳理时间：2026-12-03
> 相关文档：[IA 改造方案](./LinNasPro-Web-IA改造方案.md)、[我的文件重构计划](./我的文件-重构计划.md)

---

## 1. 分支现状

| 维度 | 现状 |
|---|---|
| 分支 | `feat/web-ia-v2`（HEAD 含「我的文件五区布局」系列提交） |
| 提交/改动量 | 相对 `main`：39 个提交，292 个文件，+52,588 / −7,631 |
| 前端规模 | `web/src`：63 个 `.vue` + 87 个 `.ts`；15 个 `ui/` 基础组件；15 个 store |
| 路由 | 25 条（21 条懒加载 `component: () => import`），含 5 条旧地址重定向 + 404 兜底 |
| 构建 | Vite + `vue-tsc -b`，产物 `server/ui/dist` → `//go:embed all:ui` 打进单 exe |
| 单测 | Vitest 28 文件 / 200 用例（含 `app/tasks/localTasks` 与 `lib/*` 纯逻辑） |
| 最大 chunk | `BrowseView` 76 KB、`AppLayout` 44 KB、其余视图 8–40 KB |

**规模最大的 5 个文件（也是重构重点）**

| 文件 | 行数 | 备注 |
|---|---|---|
| `web/src/features/storage/StorageView.vue` | 3,048 | 7 个 tab 全在一个 SFC |
| `web/src/features/browse/BrowseView.vue` | 2,046 | **8 个 `<style>` 块**，多轮补丁叠加 |
| `web/src/features/space/SpaceView.vue` | 1,475 | SSE + 附件 + 搜索 + 会话列表 |
| `web/src/features/vault/VaultView.vue` | 1,287 | 三态（未初始化/已锁/已解锁）+ 系列视图 |
| `web/src/features/overview/OverviewView.vue` | 1,168 | hero + 4 KPI + 两栏 |

---

## 2. 信息架构（当前可用的完整导航）

外层侧栏 6 组 20 项（无「音乐」独立入口，`/music` 重定向到 `/media?type=audio`）：

| 分组 | 条目 | 备注 |
|---|---|---|
| 个人空间 | 总览 `/overview`、对话空间 `/space` | 对话空间有未读徽标 |
| 内容 | 我的文件 `/browse`（下挂 我的收藏 / 我的合集 / 文件分享 / 回收站 四个二级项）、媒体库 `/media`、全局搜索 `/search` | 收藏/合集/分享/回收站已做成 `/browse?scope=…` 页内视图，旧地址仍可直达 |
| 任务 | 任务中心 `/tasks` | 4 张动作卡 + 内嵌任务抽屉 |
| 安全 | 隐私保险箱 `/vault`、上传收集箱 `/inbox` | viewer 不可见收集箱 |
| 存储 | 存储空间 `/storage` | 7 个 tab |
| 设备与系统 | 手机连接 `/pair`、远程访问 `/remote`、设备 `/devices`、操作日志 `/audit`（admin）、系统设置 `/settings` | 侧栏底部常驻存储用量四格 |

**我的文件（五区，本分支最后一轮重点）**

```
┌ 页头：我的文件 + 副标题（范围 · 条目数 · 已用）           ┐
├ 190px 范围栏 │ 头部两行（当前位置 / 工具条） │ 280px 详情 ┤
│  范围        │ 内容区（列表 or 网格，独立滚动）│ 预览/名称  │
│  按类型      │                                │ 4 行信息   │
│  收藏/合集…  │ 底部统计行（N 项 · 总大小）    │ 操作按钮组 │
└──────────────┴────────────────────────────────┴───────────┘
```

---

## 3. 页面完成度矩阵

| 页面 | 布局 | 视觉 | 交互 | 主要缺口 |
|---|---|---|---|---|
| 总览 | ✅ | ✅ | 🟡 | 「继续观看」无真实续播数据时占位；照片备份卡片缺设备级操作 |
| 我的文件 | ✅ | ✅ | 🟡 | 全部文件范围无筛选/排序；详情面板 5 个状态并存；批量操作无撤销 |
| 对话空间 | ✅ | ✅ | 🟡 | 多房间未做（服务端单会话流）；附件预览跳转 |
| 媒体库 | ✅ | ✅ | ✅ | 「隐藏项」提示只在设置里 |
| 存储空间 | ✅ | ✅ | 🟡 | 7 个 tab 全在一个组件；趋势图无时间缩放 |
| 隐私保险箱 | ✅ | ✅ | 🟡 | 行首类型色块与播放进度未做；右栏详情未做 |
| 全局搜索 | ✅ | ✅ | ✅ | 正文命中依赖后端索引质量 |
| 我的收藏/合集/分享/回收站 | ✅ | ✅ | 🟡 | 聚合视图里除「打开」外的操作需先定位到库 |
| 任务中心 | ✅ | ✅ | ✅ | — |
| 设置（8 页签） | ✅ | ✅ | 🟡 | 「维护」动作无并发保护；改动未落 dirty 提示 |
| 设备/远程/连接/收集箱/日志 | ✅ | ✅ | ✅ | 见第 6 节细节 |

---

## 4. 设计系统落地情况

**已建立**
- `design/tokens.json` 为唯一真源 → 生成 `web/src/styles/tokens.css`、Android `colors.xml`、Compose 主题（CI 校验 diff）。
- 10 套主题（5 深 / 5 浅）× 3 档界面尺寸（`data-ui-size=compact|normal|large`）× 明暗跟随系统。
- 刻度：`--fs-*` 7 阶（11/12/13/15/17/20/24）、`--sp-*` 8 阶（4→32）、`--radius-*` 5 档（8/12/16/20/pill）、`--dur/--ease`、`--header-h/--sidebar-w/--touch-target`。
- 布局骨架：`height:100vh/dvh` + 侧栏优先 + 主区独立滚动，宽屏不再居中留白。

**尚未收敛（量化）**

| 问题 | 数量 | 影响 |
|---|---|---|
| `.vue` 内硬编码 hex 色值 | 137 处 | 切换 10 套主题时不跟随变色的隐患（主要是渐变、图表、状态色） |
| 硬编码 `px` | Browse 103 / Storage 145 / Overview 114 / Space 128 | 三档尺寸下个别元素不缩放 |
| `!important` | 3 处 | 说明有特异性冲突未解 |
| 响应式断点 | 320 / 720 / 760 / 899 / 900 / 980 / 1080 / 1180 共 8 种 | 无法预测断点行为，建议收敛为 1280 / 1080 / 900 / 720 四档 |
| 主题语义色遗漏 | `--l-warning` 不存在（用 `--l-amber` 替代） | 语义槽不完整 |

---

## 5. 结构与技术债（可优化的地方）

### P0 · 该做，收益最大

1. **拆 `BrowseView.vue`（2,046 行 + 8 个 `<style>` 块）**
   建议拆成：`FileToolbar.vue`（筛选/排序/视图/全选）、`FileList.vue` / `FileGrid.vue`（列表与网格两种渲染）、`DetailPanel.vue`（右栏三态：条目/库/空）、`TargetPicker.vue`（新建/上传选库）、`useBrowseSelection.ts`（选择与光标状态）。
   现在的问题是**同一条 CSS 规则在 3–4 个块里重复出现**（`.browse__head`、`.browse__filters` 各出现 3 次），改一处要翻全文件。
2. **拆 `StorageView.vue`（3,048 行）**：7 个 tab 拆成 `storage/tabs/*.vue`，共享 `useStorageData.ts`。
3. **断点统一**：先在 `base.css` 定义 4 档断点变量（CSS 自定义媒体查询做不到，就统一写死 1280/1080/900/720 并加注释）。
4. **硬编码色值清理**：把图表/渐变用的 hex 提到 `tokens.css` 的 `--c-*`（或 `--l-*` 派生），至少让深色主题不自发亮。

### P1 · 该做，手感相关

5. **我的文件「全部文件」缺工具条能力**：当前第二行只显示「选择存储库后可筛选与排序」。应支持：全部文件范围下的**按类型筛选**（复用 `/api/files/by-kind`）、按时间/大小排序（前端排序根目录条目即可）。
6. **详情面板状态收敛**：现在 `detailEntry / detailLib / typeRow / aggRow / （空态）` 5 个布尔并排，容易同时命中。建议改成单一 `detail: { kind: 'entry'|'lib'|'type'|'agg'|'none', payload }`。
7. **错误态缺失**：接口失败只有 toast，页面没有「重试」块。建议 `LnEmptyState` 增加 `tone="error" + retry` 变体。
8. **重复请求**：`overview()` 在 `SideNav`、`OverviewView`、`BrowseView`、`StorageView`、`MediaView` 各自拉一次；`/api/ls` 与 `/api/index/status` 也有重复。建议 `stores/app.ts` 加 60s TTL 缓存 + 失效钩子。
9. **收藏/回收站聚合视图只能「打开」**：跨库操作要先定位，建议行内提供「定位到所在库」并让后续操作在该库上下文执行。

### P2 · 可做，体验加分

10. **列表虚拟化**：`/api/ls` 全量返回，几千条文件夹会一次性渲染（实测 3,000 行已明显掉帧）。加 `v-virtual-scroll` 或后端 `limit/offset`。
11. **缩略图懒加载与缓存头**：`loading="lazy"` 已有 19 处，但 `/api/thumb?w=` 需确认 `ETag/Cache-Control`，否则每次翻页重新解码。
12. **空文件夹与新增目录**：左栏「按类型」已确认不做空文件夹；若后续要做需后端提供 `is_dir AND child_count=0`。

---

## 6. 手感 / 交互优化方向（重点）

### 6.1 键盘

现有：`ctrl+a` 全选、`Ctrl+K` 聚焦搜索、`↑/↓/Home/End` 移动光标、`Shift+↑/↓` 扩选、`Enter` 打开、`Esc` 关闭浮层。

缺口与建议：

| 场景 | 现状 | 建议 |
|---|---|---|
| 删除 | 无法键删 | `Delete` → 弹确认；`Shift+Delete` 直接进回收站 |
| 重命名 | 无 | `F2` 或 `Ctrl+R` |
| 新建文件夹 | 无 | `Ctrl+Shift+N` |
| 复制路径 | 无 | `Ctrl+Shift+C` |
| 快捷键帮助 | 顶栏 `info` 按钮占位 | 弹层列出全部快捷键（与 `lib/hotkeys.ts` 单一来源） |
| 焦点返回 | 关浮层后焦点丢失 | 关闭时把焦点还给触发元素 |

### 6.2 鼠标

- **单击/双击语义**已按要求落地（单击 = 选中并显示详情，双击 = 打开），但**单击不应清空多选**——当前单击另一个条目会 `clearSelection()`，建议保留多选、只移动「当前项」。
- **Shift 连选**只在键盘方向键里生效，鼠标 `Shift+Click` 尚未接入。
- **右键菜单**已有（`rowMenu`），但只在列表行；网格卡片建议同样支持。
- **框选（drag-select）**：网格视图空白处拖动多选，建议下阶段做。
- **表头/工具条排序**：`名称 ▾` 已能切换排序，但缺少「点击列头排序」（列表视图加列头行）。

### 6.3 拖拽

- 库内拖文件到文件夹：已实现。
- **拖到左栏**（拖到「回收站」「我的收藏」「别的存储库」）目前无投放目标高亮与处理，建议做成：拖入左栏条目时高亮 + 悬停 800ms 自动展开/切换。
- 从系统拖入上传：已实现（整窗 `dragenter/drop`），但缺少「拖入全屏遮罩」提示层。

### 6.4 反馈与状态

| 场景 | 现状 | 建议 |
|---|---|---|
| 加载 | `LnSpinner` + 骨架屏 30 处 | 列表/网格首屏用骨架卡片（已有 `skeleton` 基建） |
| 批量操作 | toast 结果 | 加进度条（上传已有，删除/移动没有） |
| 撤销 | 无 | 删除后 toast 带「撤销」按钮（5 秒内调回收站恢复） |
| 破坏性确认 | `confirm()` 原生弹窗 | 换成 `LnModal` 统一视觉 |
| 失败重试 | 无 | 错误块 + 重试；网络断开时顶栏降级提示 |

### 6.5 动效

- 详情面板开合目前是**瞬变**，建议 `transform/opacity` 150–200ms（用已有 `--dur-fast/--dur`）。
- 左栏选中态建议加 120ms 背景过渡（已有 `--ease`）。
- 列表项插入/删除建议 `FLIP` 或 CSS `transition` 少量即可，避免「跳一下」。
- **`prefers-reduced-motion` 只在 1 个文件里处理过**，需要在 `base.css` 统一置零动效。

### 6.6 触控与移动端

- 侧栏在 ≤1080px 收起、我的文件在 ≤1180px 变单列——可用，但**触控目标不达标**：chip 24px、icon 按钮 30px，低于 44px 建议值。
- 移动端建议：底部 Tab（总览/文件/传输/我的）替代侧栏抽屉；文件行高 ≥ 56px；长按呼出菜单。

### 6.7 可访问性（当前基线偏低）

| 指标 | 现状 | 建议 |
|---|---|---|
| `aria-label` | 10 处 / 63 个 `.vue` | icon-only 按钮统一加 `aria-label`（现在只有 `title`） |
| `focus-visible` | 3 处 | 全局 `.focus-ring` 工具类，键盘可见焦点环 |
| 对比度 | 浅色系 primary 最低 4.08（blush），其余 4.5–18.15 | blush 主题把 primary 压深一档 |
| 语义结构 | 页面标题已用 `h1`，区域未用 `landmark` | 主区加 `<main>`，侧栏 `<nav>`，详情 `<aside aria-label>`（部分已有） |

---

## 7. 性能

| 项 | 现状 | 建议 |
|---|---|---|
| 首屏 | 21 条路由懒加载，`AppLayout` 44 KB | 已良好；可再拆 `TopBar`/`SideNav` 的图标注册表 |
| 数据请求 | 同一接口多处重复拉取 | pinia + TTL 缓存（见 5.8） |
| 大目录 | `/api/ls` 全量返回、前端全量渲染 | 虚拟滚动或后端分页 |
| 图片 | 19 处 `loading="lazy"` | 补 `decoding="async"`、缩略图缓存头 |
| SSE | 任务/对话空间各一条 | 已做断线重连（`retry` 字段）；建议合并为单通道 |

---

## 8. 明确不做（避免反复讨论）

1. 不恢复「音乐」独立路由/侧栏项（`/music` 只保留重定向）。
2. 不做「空文件夹」「+ 新增目录」左栏项（类型视图只按扩展名聚合）。
3. 不在「我的文件」里重复放 favicon 式的收藏星/分享角标（保持卡片干净）。
4. 不把 10 套主题做成图形化主题编辑器（只保留主题卡选择）。
5. 不改端口/发现标识/数据目录（见 `docs/COEXISTENCE.md`）。
6. 不动用户正在运行的实例（本分支验证一律用独立数据目录 + 独立端口）。

---

## 9. 建议推进顺序（三档工作量）

**小（0.5 天 / 体验瑕疵）**
- 详情面板状态收敛为单对象；单击不清空多选；撤销删除 toast；`LnModal` 替换原生 `confirm`；断点注释统一；`aria-label` 补齐 icon 按钮。

**中（1–2 天 / 结构治理）**
- 拆 `BrowseView`（工具条 / 列表 / 网格 / 详情四个子组件 + selection composable）。
- 「全部文件」补筛选与排序（复用 `/api/files/by-kind` 与前端排序）。
- 左栏拖拽投放（回收站/收藏/其他库）与投放高亮。
- `overview()` 等热接口加缓存，去掉重复请求。

**大（3 天+ / 性能与移动端）**
- 列表虚拟化 + `/api/ls` 分页（需服务端配合，注意 `authorize` 与 `Resolve` 不绕开）。
- 移动端布局（底部 Tab、触控目标 ≥44px、长按菜单）。
- 拆 `StorageView` 七个 tab + 统一图表组件（趋势/磁盘健康/空间构成共用一套 SVG 基元）。

---

## 10. 附：本次梳理引用的关键位置

- 路由表：`web/src/router.ts`
- 外壳：`web/src/components/layout/{AppLayout,TopBar,SideNav}.vue`
- 我的文件：`web/src/features/browse/{BrowseView,ScopeRail,LibraryGrid,FileEntry,SelectionBar,Breadcrumb}.vue`、`web/src/stores/browse.ts`
- 设计令牌：`design/tokens.json` → `web/src/styles/tokens.css`、`web/src/styles/base.css`
- 快捷键：`web/src/lib/hotkeys.ts`
- 状态：`web/src/stores/{app,auth,browse,upload,tasks,ui,toast,player}.ts`
- 服务端接口：`server/routes.go`、`server/files_kind.go`、`server/index.go`