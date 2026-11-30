# Web 管理端重构完善规划

> 制定日期：2026-11-29 ｜ 基线：Web **1.1.0**；**2026-11-30 复核：当前 1.5.1**（Vue 3.5 + Vite 7 + TypeScript 5.8，已切换为内嵌 UI）
> 本文是 Web 端后续重构的**独立规划文档**，与 [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md) 平级。当前状态见 [DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md)，跨端优化地图见 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md)（其 C1 跨端契约 / C2 设计令牌单一来源与本规划波次 3 重合）。

## 0. 一句话结论

功能已经追平并反超旧版（当前 19 个 features 视图），**欠账全部转移到结构层**。1.1.0 盘点：4 个「上帝组件」吃掉 2398 行（`BrowseView` 749 / `PlayerModal` 627 / `StorageView` 587 / `VaultView` 435），异步加载靠 **18 处手写 `loading`/`error` + 104 处 `try/catch`** 各写一遍，组件内 CSS 累计 **2606 行**（占全量 22%）；测试 **42 例全是 lib 纯函数，组件层 0 例**，且**没有 ESLint / Prettier 门禁**、无虚拟滚动、`aria`/`role` 仅 16 处。

> **2026-11-30 复核（1.5.1）**：结构欠账未改善且更大——`web/src` 17,727 行 / 52 个 `.vue`；头部组件为 `StorageView` 2019、`BrowseView` 1002、`VaultView` 873、`PlayerModal` 865 行（新增 `ZipPreviewModal` 604、`SpaceView` 571）；单测 95 例 / 15 文件，仍全部是 lib 纯函数；ESLint / Prettier / `@vue/test-utils` 仍未引入，波次 1 尚未开始；`PlaceholderView.vue` 仍无引用。下文 1.1 节表格保留 1.1.0 快照，行号仅供定位参考。

建议顺序：**先立工程护栏（lint + 组件测试 + 统一异步资源）→ 再拆 4 个上帝组件 → 最后做性能与可访问性**。前两波做完，代码规模会从「11.6k 行、单文件 749 行」收敛到「单文件 ≤ 300 行、可单测的组合式函数为主体」。

## 1. 现状盘点

### 1.1 规模与结构

| 维度 | 现状 | 证据 |
|---|---|---|
| 代码规模 | 11,661 行 / 85 文件（46 `.vue` + 39 `.ts`） | `find src -name '*.vue' -o -name '*.ts' \| xargs wc -l` |
| 组件库 | 14 个自研 `Ln*`（Btn / Card / Chip / Drawer / EmptyState / Field / Icon / Input / Menu / Modal / Pagination / Select / Spinner / ToastHost） | `src/components/ui/` |
| 状态层 | 9 个 Pinia store（app / auth / browse / music / player / toast / ui / upload / vault） | `src/stores/` |
| API 层 | `client.ts`（`api<T>()` + `ApiError` + `setAuthBridge`）+ 10 个领域 module | `src/api/` |
| 路由 | hash 模式、18 视图全部懒加载、`beforeEach` 走 `auth.ensureInit()` | `src/router.ts:11-54` |
| 单测 | **42 例 / 7 文件（1.1.0 快照）；2026-11-30 为 95 例 / 15 文件**，全部是 lib 纯函数（format 8、files 2、uploader 3、playerKit 11、charts 10、csv 3、deviceName 8、speedmeter 4、hotkeys 6、vaultPath 6、zipPreview、naturalSort 等） | `npm run test` |
| 质量门 | CI `web-build`：`npm ci` → Vitest → `vue-tsc -b && vite build` → 产物上传 | `.github/workflows/ci.yml` |
| e2e | `scripts/e2e/smoke.mjs`（417 行，零依赖 CDP 驱动本机 Chrome）4 场景：页面加载与路由守卫 / 健康信息 / 主题 token / 静态资源 | `scripts/e2e/` |
| 构建产物 | 入口 `index-*.js` 125.7 kB（gzip 48.96 kB）、`AppLayout` 45.6 kB、`BrowseView` 21.8 kB、`StorageView` 17.4 kB | `vite build` 输出 |

### 1.2 欠账清单（已核对到文件与行号）

| # | 问题 | 证据 | 影响 |
|---|---|---|---|
| 1 | **无 lint / 格式化门禁** | `web/package.json` 的 devDependencies 无 eslint / prettier / stylelint；CI 只跑测试与构建 | 风格漂移、`any` 与未用变量只能靠 `vue-tsc` 兜住一部分 |
| 2 | **组件层零测试** | 无 `@vue/test-utils`；`LnSelect`（178 行，含键盘导航与泛型）、`LnModal`、`LnPagination` 全无测试 | 1.1.0 新写的交互组件改动无回归保护 |
| 3 | **异步状态手写重复** | 18 处 `const loading = ref(...)` / `const err = ref(...)`；104 处 `try/catch`；22 个文件在 `onMounted` 里各写一遍 load | 加载态/错误态文案与重试行为不一致 |
| 4 | `BrowseView.vue` 749 行 | 同一文件内混了路由同步（L34-42）、工具栏与筛选（L43-63）、全选半选与 Ctrl+A（L64-87）、6 个弹窗状态（L88-99）、行菜单（L101-165）、拖拽（L166-169、L263+）、写操作（L181-242）、打开条目（L243-262） | 任何一处改动都要通读全文；无法单测 |
| 5 | `PlayerModal.vue` 627 行 | 换源与续播（L76-128）、进度保存（L129-159）、控制（L160-367）、模板（L368+）；音频已抽 `audioEngine`，**视频仍是内联 `<video>` 直操作** | 音视频两套逻辑不对称，视频侧难复用 |
| 6 | `StorageView.vue` 587 行 | `TABS = ['概览','趋势','磁盘健康','大文件','重复文件','巡检','自动整理']`（L25）7 个页签同文件，`loadTab`（L77）/`switchTab`（L97）共享一份大 state | 页签间数据互相牵连，切换易重复拉取 |
| 7 | `VaultView.vue` 435 行 | 解锁/初始化（L96-154）、操作（L155-243）、模板（L244+）与 `BrowseView` 的列表/网格/行操作高度相似但各写一遍 | 两处 UI 行为易分叉 |
| 8 | 组件内 CSS 2606 行 / 45 个 `<style scoped>` | 全量 11,661 行的 22% | 卡片/行/工具栏样式在多个视图重复定义 |
| 9 | 无虚拟滚动 | `grep virtual` = 0；大目录/媒体库靠 `slice()` 分页（20 处） | 千级目录一次渲染全部行，滚动卡顿 |
| 10 | 可访问性薄 | `aria-*` / `role=` 合计仅 16 处；`LnModal` / `LnDrawer` 只做 `body.overflow` 锁定（L28），无焦点陷阱 | 键盘与读屏体验缺失 |
| 11 | 死代码 | `features/placeholder/PlaceholderView.vue` 无任何引用（`router.ts` 已无占位路由） | 误读为「还有未完成视图」 |
| 12 | 轮询分散 | `setInterval` 5 处：`stores/app.ts`（健康探测）、`MusicView`、`PlayerModal`、`audioController` ×2 | 生命周期与清理规则不统一，`/music` 与播放器各跑一套 |

## 2. 三波路线图

```
波次 1 · 工程护栏（先立规矩）        波次 2 · 拆上帝组件              波次 3 · 性能与体验（可选）
W1a ESLint + Prettier + CI 门禁      W2a BrowseView  749 → 4 件       W3a 虚拟滚动（自研 useVirtualList）
W1b @vue/test-utils 组件测试基线      W2b PlayerModal 627 → 视频引擎   W3b 可访问性（焦点陷阱 / aria / 键盘）
W1c useAsync + 错误边界              W2c StorageView 587 → 7 pane     W3c 主题令牌单一来源（跨端 C2）
W1d 死代码与样式收敛                  W2d VaultView  435 → 复用文件列表 W3d 分包与预取（入口瘦身）
目标：lint 0 error、组件测试 ≥30 例   目标：单文件 ≤300 行            目标：千行列表 DOM <100 节点
```

### 波次 1：工程护栏（最高优先，成本最低）

先把「能自动发现的问题」交给工具，否则后两波的改动没有安全网。

- **W1a ESLint + Prettier + CI 门禁**
  - 引入 ESLint 9 flat config：`@eslint/js` + `typescript-eslint` + `eslint-plugin-vue`（`vue/vue3-recommended`）+ `eslint-config-prettier`；Prettier 统一 2 空格 / 无分号 / 单引号（与现有代码风格一致，避免一次性大 diff）。
  - `package.json` 增 `lint` / `lint:fix` / `format`；CI `web-build` 在测试前插入 `npm run lint`。
  - 首次接入用「规则分级」：`vue/multi-word-component-names` 等与现状冲突的规则先 `warn`，`no-unused-vars` / `no-explicit-any` 直接 `error`（`vue-tsc` 已能挡一部分，此处补齐运行时）。
  - **验收**：`npm run lint` 0 error；CI 绿灯；不产生超过 200 行的纯格式 diff。

- **W1b 组件测试基线（@vue/test-utils + jsdom）**
  - 引入 `@vue/test-utils`（jsdom 已在 devDependencies）。
  - 首批 10 个目标（都是 1.1.0 新写或高频复用的交互件）：`LnSelect`（外点关闭 / ESC / ↑↓Enter / 选中打勾 / disabled / 泛型数字值）、`LnModal`（ESC 关闭 / 遮罩点击 / 关闭时不触发）、`LnPagination`（页码省略窗口 / 跳页越界夹取 / 改每页重置页码）、`LnMenu`、`SelectionBar`（`已选 n/N`）、`FileEntry`（缩略图失败回退图标 / list 与 grid 宽度）、`LnInput`（enter 事件）、`LnDrawer`、`useAsync`（W1c 产出）、`deviceName` 已有。
  - 约定：组件测试只测**行为契约**（emit / 可见性 / 键盘），不测像素；每个测试文件 ≤ 80 行。
  - **验收**：组件测试 ≥ 30 例，总数从 42 → ≥ 80；`npm run test` 全绿。

- **W1c 统一异步资源 `useAsync` + 全局错误边界**
  - 新增 `src/lib/async.ts`：
    ```ts
    const { data, loading, error, reload } = useAsync(fn, {
      immediate: true,
      deps: [() => store.vpath],   // 依赖变化自动重跑并取消上一轮（AbortController）
      fallback: [] as LsEntry[],
    })
    ```
    统一处理：并发取消、错误转 `ApiError` 文案、`loading` 计数（避免嵌套请求闪烁）、`reload` 保留旧数据。
  - 替换范围：18 处 `loading`/`err` 手写点优先迁移 `OverviewView` / `StorageView` / `AuditView` / `TrashView` / `DevicesView` / `SharesView`。
  - 新增 `src/components/layout/AppErrorBoundary.vue` + `app.config.errorHandler`：捕获渲染期异常 → toast + 保留可点「重试」，不再白屏。
  - **验收**：新增 `async.test.ts`（取消 / 重试 / 依赖变化 / 错误分类 ≥ 6 例）；6 个视图迁移后 `smoke.mjs` 4 场景仍全过。

- **W1d 死代码与样式收敛**
  - 删除 `features/placeholder/PlaceholderView.vue`；`grep` 确认无引用后一并清理 `router.ts` 注释里「占位」相关表述。
  - 把重复 ≥3 次的样式块（卡片容器、工具条、行/网格项、空态）提到 `styles/base.css` 的语义类（`.ln-card` / `.ln-toolbar` / `.ln-row`），视图内只保留差异部分。
  - **验收**：组件内 CSS 从 2606 行降到 ≤ 1900 行；视觉走查六主题无差异。

### 波次 2：拆上帝组件（主体工作量）

原则：**只搬结构不改行为**，每拆一步先跑 `smoke.mjs`，拆完补对应组合式函数单测。

- **W2a `BrowseView` 749 → 4 件（+ composables）**
  - `browse/useBrowseRoute.ts`：路由 ↔ 库/路径双向同步（现 L34-42）。
  - `browse/useSelection.ts`：全选/半选/`indeterminate`/Ctrl+A/「已选 n/N」（现 L64-87），纯逻辑可单测。
  - `browse/BrowseToolbar.vue`：类型筛选 → 排序 → 升降序 → 视图 → 全选 ｜ 右侧新建/上传（现 L43-63 + 模板工具条）。
  - `browse/BrowseDialogs.vue`（或拆 4 个独立弹窗）：新建 / 重命名 / 删除确认 / 详情 + 目标目录选择（现 L88-99、L181-242）。
  - `browse/useRowMenu.ts` + `browse/useDragMove.ts`：行菜单项装配与内部拖拽移动（现 L101-169、L263+）。
  - **目标**：`BrowseView.vue` ≤ 300 行，只留编排与模板骨架。
  - **回归重点**：拖拽到文件夹/面包屑即移动、Ctrl+A 与输入框冲突（需排除 `INPUT`/`TEXTAREA`/`contentEditable`）、返回/面包屑跳转、批量 Zip 下载。

- **W2b `PlayerModal` 627 → 视频引擎 + 4 个 composable**
  - 新增 `lib/videoEngine.ts`，与 1.1.0 已落地的 `audioEngine.ts` **对称**：模块级单例持有 `<video>` 元素，暴露 `currentTime`/`duration`/`volume`/`muted`/`playing`/`rate` 响应式 + `load`/`play`/`pause`/`seek`/`setRate`/`setVolume`；`PlayerModal` 的模板只留一个挂载点。
  - `player/usePlaylist.ts`（连播推进与 `advance`）、`player/useSubtitle.ts`（外挂字幕加载 / 循环切换）、`player/useSleepTimer.ts`（睡眠定时，与音乐页共用）。
  - 进度回写（10s + 暂停 + 结束）收进 `lib/playbackSync.ts`，与 `playerKit.ts` 的本地进度、服务端 `/api/playback` 统一入口。
  - **目标**：`PlayerModal.vue` ≤ 250 行。
  - **回归重点**：断点续播（本地与服务端取较新）、字幕循环、倍速 0.75~3×、画中画、全屏、快捷键（空格/←→/↑↓/M/N/P/Esc）。

- **W2c `StorageView` 587 → 7 个 pane**
  - `storage/panes/{Overview,Trend,Disks,BigFiles,Duplicates,Patrol,Organize}Pane.vue`，每个 ≤ 150 行，只接收自己的数据与回调。
  - `storage/useStorageData.ts`：按页签缓存 + 失效标记（`disksHealth` 5 分钟缓存已在服务端，前端不重复拉）；`switchTab` 只触发未缓存页签的加载。
  - **回归重点**：巡检启动/取消与进度、自动整理预览 → 执行 → 撤销、大文件移入回收站。

- **W2d `VaultView` 435 → 复用文件列表**
  - 抽出 `components/files/FileListView.vue`（列表/网格 + 缩略图 + 行 hover 操作 + 多选），`BrowseView`、`VaultView`、`TrashView` 三处共用；数据源由 props 注入（`entries` / `mode` / `selectable` / `actions`）。
  - `vault/useVaultSession.ts`：创建密码 / 解锁 / 会话令牌本地保存与过期判定（现 L96-154）。
  - **目标**：`VaultView.vue` ≤ 200 行；回收站与浏览列表行为不再分叉。
  - **回归重点**：保险箱 5 分钟免密与会话过期、导出回存储库、上锁后列表清空。

### 波次 3：性能与体验（可选，按需）

- **W3a 虚拟滚动**：自研 `lib/useVirtualList.ts`（固定行高 + overscan，避免引入第三方）；应用于文件浏览列表、媒体库网格、重复文件结果。**验收**：1000 条数据首屏 DOM 节点 < 100，滚动 60fps。
- **W3b 可访问性**：`LnModal`/`LnDrawer` 补焦点陷阱与 `aria-modal`、`role="dialog"`；`LnSelect` 补 `role="listbox"`/`option` + `aria-expanded`/`aria-activedescendant`；文件行 `role="row"`、缩略图 `alt`；Tab 顺序与 Enter/Space 全覆盖。**验收**：`aria`/`role` 从 16 → ≥ 80 处；键盘可完成「浏览 → 多选 → 移动」全流程。
- **W3c 主题令牌单一来源（与 [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) C2 合并）**：`design/tokens.json` → 生成 `web/src/styles/tokens.css`、`android/.../colors.xml`、Compose 色板；CI 校验三端一致。**验收**：改一处令牌，三端产物同时更新且 CI 报差异。
- **W3d 分包与预取**：`AppLayout`（45.6 kB）内的 `PlayerModal`/`MiniPlayer` 改 `defineAsyncComponent`，首屏省约 15 kB；对 `/browse`、`/media` 做 `router` 预取（hover 侧栏时预加载 chunk）。**验收**：入口 gzip ≤ 45 kB，路由切换无可感空白。

## 3. 贯穿三波的硬约束

1. **行为 1:1，不回退**：1.1.0 刚交付的 13 项体验改造（三色容量条 / 全选半选 / 文件夹分组 / 音乐双栏 / 回收站双视图 / 热点卡 / 分页器等）只允许结构变化，功能与文案不得删减。
2. **测试伴随**：每个新 composable 配单测；每波结束 `npm run test` + `npm run build` 必过，`scripts/e2e/smoke.mjs` 4 场景必过。
3. **内嵌产物一致性**：改完必须 `npm run build:embed`（输出到 `server/ui/dist`）并**重新 `go build` + 重启**，否则 `/ui/` 仍是旧 exe 里内嵌的旧产物——1.1.0 之前就踩过「重启后还是旧版」的坑。
4. **六主题零漂移**：每波结束在墨蓝 / 墨绿 / 琥珀 / 青瓷 / 云白 / 暖沙 + 跟随系统下各走一遍关键页；新增颜色一律走 token，禁止硬编码色值。
5. **提交纪律**：中文提交，代码 + 单测 + 文档同步；一次一推（沿用仓库既有约定）。
6. **不做的事**：不引入 UI 框架（Element Plus / Naive UI 等）替换自研组件库；不改服务端接口；不引入 i18n（当前仅中文）；不为了「架构好看」重写已稳定的视图。

## 4. 建议落地顺序

| 波次 | 内容 | 目标 | 前置条件 |
|---|---|---|---|
| 波次 1 | W1a → W1b → W1c → W1d | lint 0 error、组件测试 ≥ 30 例、6 个视图迁到 `useAsync` | 本规划文档 |
| 波次 2 | W2a → W2c → W2b → W2d | 4 个上帝组件单文件 ≤ 300 行 | 波次 1 的护栏（尤其组件测试与 `smoke.mjs`） |
| 波次 3 | W3d → W3a → W3b → W3c | 入口 gzip ≤ 45 kB、千行列表 DOM < 100、a11y ≥ 80 处 | 波次 2 完成，且确有性能/可访问性诉求 |

顺序说明：波次 2 内部先做 `BrowseView`（最大且最常改）与 `StorageView`（页签天然可切），再做 `PlayerModal`（涉及播放回归，风险最高），最后 `VaultView`（依赖 W2a 抽出的 `FileListView`）。

每波验证环境：`LINNAS_NO_AUTOSTART=1` + 独立端口（如 52799）起副实例，避免影响正在运行的正式实例；验证完关闭。

## 5. 全局验收基线

| 指标 | 当前 | 波次 1 后 | 波次 2 后 | 波次 3 后 |
|---|---|---|---|---|
| 单测总数 | 42 | ≥ 80 | ≥ 95 | ≥ 110 |
| 组件测试 | 0 | ≥ 30 | ≥ 40 | ≥ 50 |
| 最大单文件 | 749（BrowseView） | 749 | ≤ 300 | ≤ 300 |
| ESLint error | 未接入 | 0 | 0 | 0 |
| 组件内 CSS 行数 | 2606 | ≤ 1900 | ≤ 1500 | ≤ 1400 |
| 入口 gzip | 48.96 kB | ~49 kB | ~49 kB | ≤ 45 kB |
| `aria`/`role` 处数 | 16 | 16 | ≥ 30 | ≥ 80 |

## 6. 相关文档

[DEVELOPMENT_STATUS.md](DEVELOPMENT_STATUS.md) · [ARCHITECTURE.md](ARCHITECTURE.md) · [DESIGN.md](../DESIGN.md) · [ANDROID_MODERNIZATION_PLAN.md](ANDROID_MODERNIZATION_PLAN.md) · [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) · [ROADMAP_BACKLOG.md](ROADMAP_BACKLOG.md) · [web/README.md](../web/README.md) · [CHANGELOG.md](../CHANGELOG.md)
