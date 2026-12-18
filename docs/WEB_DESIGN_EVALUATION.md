# Web 管理端设计评估（LinNasPro Web v2.3.2）

> 评估对象：`web/`（Vue 3 + Vite + TS，构建产物内嵌进 Go 服务端 `/ui/`）
> 评估方式：**只读取证** —— 源码抽样精读 + 临时服务端实例真实运行截图（1440×900 / 430×860 / 1920×1080 三轮）+ axe 自动无障碍扫描 + 页面度量脚本
> 样本数据：1 个示例存储库，25 个文件（视频 1 / 图片 5 / 文档 18）/ 8 个目录，磁盘 97.2 GB / 211 GB（46%）
> 局限：只验证了默认浅色主题与默认界面密度（`[data-ui-size]` 的 compact/large 与 10 套主题未逐页截图）；无真实大目录（千级文件）滚动数据；截图集中在 20 条路由的代表态，未覆盖所有弹窗/抽屉。
> 行号说明：本文行号取自 `2026-12-04 14:33` 前后的读取；期间 `BrowseView.vue` / `MediaView.vue` 存在**并行功能改动**（双击预览等，非样式），若行号漂移请以选择器名称为准。

---

## 一、总体结论

1. **骨架是稳的，问题不在结构而在“同一套骨架被写了好几遍”。** `AppLayout.vue` 只有一套 236px 侧栏 + 56px 顶栏 + 内容区实现，20 个页面在 1440/430/1920 三档宽度下**全部无横向溢出**；但“页面头”存在三套写法（`LnPageHead` 82 行组件 / 各页手写 `h1` / 带图标 chip 的 `settings-page__title`），“卡片”同样三套（`LnCard` / `base.css` 的 `.pgcard` / 各页自绘 `.browse__wrap`、`.stv__hero`），直接导致标题 20/24px、字重 650/700/760、圆角 9/14/16px 的漂移（见 §三·A/B）。

2. **视觉节奏被“离格值”打散，且最该生效的栅格令牌没人用。** 页面级字号直方图最多出现 **11 档**（`overview`：24/23/20/15/14/13/12/11.5/11/10.5/10px），而 `tokens.css` 只有 7 档；`--page-max:1280` 在 `web/src` 里**只有定义、零引用**，实测 1920×1080 下内容区宽 **1620px**、hero 宽 1620px（1440 下为 1141px），即宽屏上内容随窗口无限拉宽（见 §三·E）。
> **2026-12-14 更新**：宽屏内容宽度已改为**有意 fluid** —— `--page-max-fluid: clamp(1280px, 96vw, 2560px)`（`tokens.css:101`），`AppLayout.vue:253-258` 有注释说明旧 1600px 上限会在 2K/4K 屏两侧各留两三百像素空白，故放宽让正文几乎铺满可用宽度（行宽由各页栅格/换行控制）。`layout.spec.ts:19-21` e2e 已钉住「1920 下内容 >1280 且 ≤1921、2560 下两侧留白 ≤40px」。**因此 W-08 属文档基线未更新而非代码缺陷**：本段「实测 1620px」为旧版基线，现行为以 `--page-max-fluid` 为准。

3. **组件一致性是最大欠债，且集中在“三态”上。** `LnEmptyState` 有 21 个文件在用，但至少 6 处仍是裸文字空态（收藏/合集/分享/回收站的空态与加载态是**同一行 13px 灰字**，`BrowseView.vue:2521`）；骨架屏只在 `storage/` 7 个 tab 里存在，其余 17 个文件用 `LnSpinner`，另有纯文字「加载中…」；`LnErrorState` **只有 2 个文件使用**（`overview`、`browse`）。按钮层面 297 个原生 `<button>` vs 198 个 `<LnBtn>`，顶栏按钮 34×34 低于 `--touch-target:44`（见 §三·C/F）。

4. **响应式只做到“放得下”，没做到“还顺手”。** ≤1180 详情栏改成浮层抽屉、≤900 隐藏左 rail 与右详情栏、≤720 收标题——取舍方向正确；但 ①≤900 右详情栏**直接消失且无替代入口**；②≤430 全局 FAB 压住「发送」按钮与列表底部（`TaskCenter.vue:381-399`）；③移动端「我的文件」在内容前叠了 **254px** 页面 chrome（104 页头 + 65 容量条 + 85 内头）且三处重复同一存储信息；④移动端「系统设置」因为 `SettingsSection.vue:25` 在 `innerWidth<=900` 时把所有分节默认折叠，首屏近乎空白（见 §二/§三·D）。

5. **可用性底线在，但无障碍是“点状正确、系统缺失”。** axe 在默认主题下 **0 条颜色对比违规**，`role="status"`（保存条）、`aria-expanded`（设置分节/主题弹层）、`role="menuitemradio"` 等用法是对的；但 `LnDrawer.vue:37` 是 `<aside role="dialog" aria-modal="true">` **既无 aria-label 又占 aside landmark**，一次引出 `aria-dialog-name`(serious)、`landmark-unique`、`landmark-no-duplicate-banner` 三条违规；另有 11 处 `outline:none`（仅 4 处补了替代焦点环）、大量 <44px 命中区（见 §三·F）。

---

## 二、逐页评估表

优先级口径：**P0** 影响可用/明显错位，当批必须修；**P1** 影响观感与一致性，一个迭代内修；**P2** 打磨项。

| 页面（路由） | 现状（取证） | 问题 | 建议 | 优先级 |
|---|---|---|---|---|
| 登录 `/login` | 居中 380px 卡片（radius 16 / padding 24 / gap 8），品牌块 + 副标题「局域网本地云盘」+ 两输入 + 全宽主按钮 + 页脚 `已连接 v1.18.18`；主按钮字面为「登 录」（用空格代替字距） | 无错误态/锁定态展示位；无「首次使用请修改默认口令」提示；按钮文案用空格做排版，读屏与 `getByRole('button', {name:'登录'})` 都匹配不到 | 文案回归「登录」，视觉间距用 `letter-spacing:.35em` 实现；卡片上方增加一条 `role="alert"` 错误槽；`/api/setup/status` 返回 `defaultAdmin:true` 时显示改密提示 | P1 |
| 首次设置 `/setup` | 独立向导页（不在 `AppLayout` 内） | 与登录页共用品牌块但间距/卡片宽度来源不同 | 与登录页共用同一 `AuthShell` 包装 | P2 |
| 总览 `/overview` | 页头 60px + 蓝色渐变 hero 187px（移动 325px，含环形 46%）+ 4 张 KPI（数字 28px）+ 2×2 卡片；右下 52px 蓝色 FAB | ①「最近活动」把接口路径 `/api/auth/login` 当活动标题显示；②空态是自制 `.ovempty`（`OverviewView.vue:444/466/497`）；③hero 背景双层 + 硬编码深色 fallback（`:601-626`，62 字 color-mix 链）；④FAB 遮挡末张卡右侧内容；⑤刷新为纯图标无文字 | 活动文案映射为「管理员登录 Web」（后端 `target` 字段转人类可读）；`.ovempty` → `LnEmptyState` compact；hero 抽 `--ov-hero-bg` 单值；FAB 与内容区留 ≥72px 安全边距 | P1 |
| 我的文件 `/browse` | 一张三栏卡：左 190px rail + 中间内容 + 右 280px 详情；页头 60px + 容量条 36px + 内头 **85px**；内头两行 = 面包屑/操作行 + 排序/视图行 | ①同一信息三处重复：副标题「25 项 · 已用 97.2 GB」+ 容量条 + 右栏「文件夹 1 / 文件 0 / 合计 0 B」（**与 25 项自相矛盾**）；②内头 85px 吃掉首屏；③`.browse__wrap` 用 **14px** 离格圆角（`BrowseView.vue:3497`）；④左 rail 的「我的收藏/我的合集/文件分享/回收站」与全局侧栏二级入口**完全重复**；⑤移动端 254px 页面 chrome | 内头压到 **76px**（`BrowseView.vue:3216`/`:3218`：l1 `min-height:42→38`、l2 `padding:4px 12px 8px→2px 12px 6px`）；删容量条、并把「25 项/97.2GB」只留在副标题；右栏无选中时显示「未选择」而不是 0 值统计；rail 与侧栏二选一（建议保留侧栏，rail 折成移动端「筛选」抽屉里的类型段）；半径改 `var(--radius-lg)` | **P0** |
| 收藏 / 合集 / 分享 / 回收站 `/browse?scope=…` | 复用三栏壳；h1 24px；右栏统计全 0；空态为居中 **13px 灰字**「这个范围还没有内容」；工具栏「名称」下拉 + 排序箭头 + 视图切换 | ①空态与**加载态同一行文字**（`BrowseView.vue:2521` `aggLoading ? '加载中…' : …`），首屏看起来像“空 + 卡住”；②页头主按钮仍是「新建收藏夹」，与 scope 不对应；③四页共用一页头说明文案「跨存储库聚合」，回收站尤其不贴切；④右栏统计的 0 与大标题不对应 | 空态换 `LnEmptyState` + 按 scope 给标题/说明/CTA；加载态换骨架（复用 storage 的骨架样式）；页头 CTA 随 scope 切换（收藏→新建收藏夹、合集→新建合集、分享→新建分享、回收站→清空） | **P0** |
| 媒体库 `/media` | 唯一有面包屑「媒体 › 媒体库」；工具栏两组同款 `.med__seg`：类型（视频/图片/音乐）+「播放」｜ 视图（时间轴/全部/文件夹/相册）；卡片 220×190；分组头「家庭 2 个图片」整条浅底行 | ①两条**正交轴**用同一视觉、无分组标签，出现「图片」与「文件夹」同时高亮却看不出是两个维度；②`<720px` 只改写底部 `.nowbar__txt/meta`（`:885`），工具栏不换行策略靠 `flex-wrap`；③移动端 39 个 <40px 命中区 | 在两组之间的 `.med__seg-split` 前加 12px 间距 + 8px 小标签（「类型」「视图」），或把视图切换改为单个下拉；≤720 让 `.med__bar` 横向滚动（`overflow-x:auto; flex-wrap:nowrap`） | P1 |
| 音乐 `/music` | `.music-head__title` 24px 但 **font-weight:760**；有独立 hero（`:508` 720 断点单列） | 字重离格（760，其它页 700/650）；**不在侧栏导航里**（上一轮按用户要求从侧栏移除、改由媒体库「播放」进入，属刻意设计，不建议加回） | 字重回 700；入口保持「媒体库 → 播放」 | P1 |
| 合集 `/combo` | `.combo__head` 50px；`.crow__check` 只在 `hover:none` 时显示 | 与 `/browse?scope=collections` **功能重叠**（两套合集 UI），入口也重复；无搜索/排序 | 二选一：保留 `combo` 作为合集详情页，`/browse?scope=collections` 只做列表；统一页头高度 | P2 |
| 全局搜索 `/search` | 搜索框 36px、`outline:none`（`:483`）；结果分组卡片 | 与顶栏搜索（`Ctrl K`）职责重叠但样式/交互不同；空关键词时页面几乎空白 | 明确「顶栏=快速跳转，页面=深度筛选」；空关键词给热门/最近搜索 | P2 |
| 任务中心 `/tasks` | 独立路由 + 全局 FAB 两个入口 | 同一功能双入口，FAB 与页面重复 | FAB 仅在“有进行中任务”时出现 | P1 |
| 隐私保险箱 `/vault` | 无 `h1`（锁定态为独立卡片）；解锁后为列表 | 锁定态与解锁态页面头缺失，`document.title` 有但页面内无标题；39.7KB JS + 19.9KB CSS 单页 | 锁定态补 `LnPageHead`（标题+说明），解锁后标题带「已解锁」chip | P2 |
| 上传收集箱 `/inbox` | 面包屑「安全 › 上传收集箱」+ `h1` 24px + 「共 0 个收集箱」+ 右上 CTA；大卡内 `LnEmptyState`（虚线圆 + 标题 + 2 行说明） | 空态里无 CTA（CTA 只在页头），空态说明占两行显得稀 | `LnEmptyState` 的 actions 槽放「新建收集箱」，说明压到一行 | P2 |
| 存储空间 `/storage` | 页头 + **7 个 pill tab**（概览/趋势/磁盘健康/大文件/重复文件/巡检/自动整理）；hero 是浅色主题里唯一深底卡（290px，移动 **799px** ≈整屏），含 3 个环形仪表 + 3 条「采样中，约 10 秒后出图」空进度条 | ①tab 与内容无视觉连接（无下划线/无面包屑联动）；②「采样中」+ 空进度条在首访时像坏图；③移动端 hero 吃掉整屏，KPI 与建议全在折叠线以下；④7 个 tab 是「概览+6 个工具」，可合并 | tab 改下划线式并同步页面副标题；采样中改骨架条（`StorageOverviewTab` 已有骨架样式可复用）；≤720 hero 改为「环形 + 关键数字」两行紧凑版（目标 ≤260px）；tab 收敛为 概览 / 大文件 / 重复 / 健康巡检 / 自动整理（趋势并入概览） | P1 |
| 对话空间 `/space` | 固定高双栏（会话 225px + 消息区 + 输入条）；`h1` **20px**（`SpaceView.vue:880-886`）；空态用 `LnEmptyState` ✓ | ①标题 20px 与其它页 24px 不一致；②破例没有面包屑且页面高度用另一套 `100dvh` 计算；③≤430 输入条被 FAB 压住、「输入消息,Enter 发送,Shift + Enter 换行」**折两行被裁**；④中文/英文逗号混用 | 标题统一 24px；输入条 ≤720 只保留「输入消息…」+ 发送；FAB 在 `/space` 隐藏（`hideTaskFab` 已有机制）；统一用中文全角标点 | P1 |
| 系统设置 `/settings` | 面包屑「⚙ 系统设置 / 通用」+ `h1` **20px / 650 / -0.012em** + 30px 圆角 9px 图标 chip + 副标题 + 底部细线；主体 3 级导航（全局侧栏 → 设置 nav 236px（复用 `--sidebar-w`）→ 分节折叠卡）；激活态用**左侧色条** | ①标题字号/字重/字距三处离格；②图标 chip 9px 半径；③3 级导航 + 分节折叠 = 同一屏两种“折叠”心智；④移动端所有分节默认折叠（`SettingsSection.vue:25`）→ 首屏只剩 3 行；⑤激活态与侧栏胶囊激活态不一致 | 标题回 `--fs-2xl`/700/-0.01em，chip 半径回 8px；移动端改为「nav 折叠 + 第一张分节默认展开」；激活态统一为填充胶囊（与侧栏一致） | **P0** |
| 手机连接 `/pair` · 远程访问 `/remote` · 设备 `/devices` · 操作日志 `/audit` | 均为「面包屑 + h1 24 + 卡片」的中规中矩页；`/audit` 为表格 | 4 页共用同一套页头却各写一遍；`/devices`、`/audit` 仅管理员可见，侧栏无可见性提示 | 统一 `LnPageHead`；管理员专属项在侧栏加 `仅管理员` 说明或分组标注 | P2 |

### 四个重点页面细读

- **我的文件**：三栏卡本身是这套 UI 最成熟的部分（`grid-template-columns:190px minmax(0,1fr) 280px`，虚滚动占位 `.browse__pad`、`.browse__more` 都在）。问题全在“卡外”：页头 + 容量条 + 内头三层纵向堆叠（60+36+85=181px，1440 下首屏只剩 ~600px 列表），且三层都在讲同一件事（存储库容量/项数）。**减法优先于加法**：容量条整块删除（信息进副标题），内头压到 76px，右栏未选中不显示统计。
- **存储空间**：信息设计最有想法（环形仪表 + KPI + 建议操作 + 存储库卡），但首访态最差：3 条「采样中，约 10 秒后出图」的空条 + 深底 hero 在浅色主题里过于跳；且 7 tab 的 tab 条与内容之间没有任何视觉连接。建议把 hero 深色底改为 `--l-surface-high` + 主色细边（保留环形），采样态换骨架条。
- **系统设置**：三栏信息架构（侧栏 → 设置 nav → 分节卡）比同级产品更清晰，分节卡里「标题 + 说明 + 分隔线 + 字段」的节奏也对。真正的坑是移动端：nav 折叠 + 分节全折叠叠加，首屏只有「搜索设置」「基础信息」「服务器名称」三行，用户会以为页面坏了。
- **对话空间**：唯一“一屏应用”型页面，双栏 + 底部输入条是正确选择；破例没有页头副标题也可以接受，但标题 20px、FAB 遮挡发送按钮两条必须修。

---

## 三、跨页面共性问题

### A. 页面头三套写法，标题/字重/字距三处漂移
- 组件版：`components/ui/LnPageHead.vue`（`h1.pgh__h1 { font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -.01em }`，`≤720px` 降 `--fs-xl`）。
- 手写版：`BrowseView.vue:3463-3496`、`MediaView.vue:489-540`、`SearchView`、`TasksView` 等各写一遍 `.xxx__pagehead`。
- 变体版：`SettingsView.vue:141-163`（`--fs-xl` / `650` / `-0.012em` / 30px 半径 9px 图标 chip）、`SpaceView.vue:880-886`（`--fs-xl`）、`MusicView`（`font-weight:760`）。
- 后果：同一产品里“页面标题”实测出现 **24/700、24/760、20/700、20/650、17/650** 五种；`≤720px` 时有的页降 20px（browse）、有的仍 24px（overview/media/storage）。
- 建议：`LnPageHead` 增 `size?: 'page' | 'section' | 'compact'`，全站删除手写 h1，仅保留两种字号（24 / 17），字重 700，字距 `-0.01em`。

### B. 卡片三套实现，圆角/描边/阴影不一致
- `LnCard.vue`（20 行）与 `styles/base.css` 的 `.pgcard` 功能等价（`surface + radius-lg + outline + padding sp-4`），实际采用率都很低（`<LnCard>` 8 个文件、`.pg`/`.pgcard` 各 3 个文件），绝大多数页面自绘卡片。
- 圆角实测：`12px`（tokens `--radius-md`）、`14px`（`BrowseView.vue:3497`）、`16px`（`--radius-lg`）、`9px`（`SettingsView.vue:159`）、`20px`（`--radius-xl`，登录卡）、`999px`（pill）。
- 深色主题 `--card-shadow: none`，浅色 `0 1px 3px` —— 但 `BrowseView`、`StorageOverviewTab` 又在局部写死 `box-shadow`，深色下会出现“别人没阴影、它有”。
- 建议：全站卡片只保留 `LnCard` 一种，允许 `padding="none"` 变体；14px/9px 两处改 token；禁止页面级 `box-shadow`（改由 `--card-shadow` 统一）。

### C. 空态 / 加载态 / 错误态三分裂
| 形态 | 现状 | 证据 |
|---|---|---|
| 空态 | `LnEmptyState` 21 文件 ✓，但 6+ 处裸文字 | `BrowseView.vue:2521`（收藏/合集/分享/回收站）、`:2917`（合集详情）、`OverviewView.vue:444/466/497`、`StorageOverviewTab.vue:914/1169`、`StorageTidyTab.vue:405/435`、`InboxView.vue:325` |
| 加载态 | 骨架屏只在 storage 7 个 tab；其余 17 个文件用 `LnSpinner`；另有纯文字「加载中…」 | `StorageOverviewTab/BigFiles/Dup/Health/Patrol/Tidy/Trend` vs `BrowseView.vue:2521`、`Breadcrumb.vue:180` |
| 错误态 | `LnErrorState` 仅 2 个文件使用 | `OverviewView.vue`、`BrowseView.vue`；其余页面请求失败多表现为空列表 |
- 建议：抽 `LnAsyncState`（`state: 'loading' | 'empty' | 'error' | 'ready'`）或至少在 `AGENTS.md` 里写死规矩：**空态必须 `LnEmptyState`、加载必须骨架或 `LnSpinner`、错误必须 `LnErrorState`**。

### D. 响应式断点 9 种，且 `900` 与 JS 的 `899` 差 1px
- 全 `web/src` 断点分布：`720px` 14 处、`900px` 11 处、`760px` 8 处、`1180px` 7 处、`980px` 4 处、`899px` 2 处、`1080px` 2 处、`520px` 1 处、`1200px` 1 处；**`430px` 0 处**。
- JS 侧：`AppLayout.vue:46` `MOBILE_MAX = 899`；CSS 侧媒体查询写 `900` —— 899/900 之间这一像素两种状态并存。
- 移动端取舍的具体缺口：≤900 `browse__detail` 消失无替代（可参考已实现的 `.browse__rail--open` 抽屉模式补一个“详情”入口）；≤430 无专门规则，导致 FAB 遮挡输入条（`mob-15-space.png` 可见「发送」被 FAB 压住）、输入框占位折行被裁。
- 建议：断点收敛为 **1180 / 900 / 720 / 430** 四档；JS 常量同步为 `900`；`430` 档专治“顶栏 7 个控件 + FAB + 输入条”。

### E. 颜色：289 处硬编码，语义色各有 4~5 个版本
- `web/src` 内 6 位硬编码色值 **289 处**；高频：`#e5534b`(11)、`#FFFFFF`(10)、`#8b5cf6`(10)、`#22c55e`(8)、`#b45309`(7)、`#f59e0b`(6)、`#79E2B6`(6)、`#f97316`(5)、`#a78bfa`(5)、`#FF7A7A`(5)、`#C62828`(5)、`#7c3aed`(5)、`#4f6ef7`(5)、`#3b82f6`(5)、`#1B7D5A`(5)、`#ec4899`(4)、`#e5484d`(4)、`#6ea8fe`(4)、`#2ea36b`(4)、`#2a323e`(4)、`#dc2626`(3)。
- 即：**“危险红”5 种**（`#e5534b`/`#e5484d`/`#dc2626`/`#FF7A7A`/`#C62828`）、“紫”4 种、“绿”4 种；品牌蓝两种（token `#6EA8FE` vs 代码 `#4f6ef7`，见 `SideNav.vue:34` `SEG_COLORS` 与 `:288` 渐变、`BrowseView.vue:3421` 文件类型色）。
- 建议：在 `design/tokens.json`（`scripts/gen-tokens.mjs` 的源）新增 `--l-info/--l-success/--l-warning/--l-purple` 与 `--file-image/--file-video/--file-audio/--file-doc/--file-archive`，按“文件类型色 / 状态色 / 装饰色”三类分批替换 289 处。

### F. 可用性与无障碍：命中区、焦点、landmark
- **命中区**：`--touch-target:44` 但顶栏 `.topbar__btn` / `.theme-btn` / `.bell__btn` 均 **34×34**，`.sidenav__item` **40px**（`min-height: calc(var(--touch-target) - 4px)`），`LnBtn--sm` 34px；实测 <40px 按钮：browse 移动端 13 个、media 39 个、storage 25 个。`LnBtn` 默认 44px、sm 34px 是少数达标的。
- **焦点**：全局 `:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px }` 在 `base.css` **定义两次**（47-51 与 113-116，后者无 `outline-offset`）；随后 11 处 `outline:none` 覆盖，只有 4 处补了替代环（`LnSelect.vue:183`、`SettingsNav.vue:145`、`popover.css:59`、`TopBar` 的 theme-btn），`LnInput.vue:79` 只剩“边框变主色”1px 提示，最弱。
- **landmark**：`LnDrawer.vue:37` `<aside role="dialog" aria-modal="true">` 无 `aria-label`；`AppLayout.vue:94` 的 `<aside class="shell__sidebar">`、`SettingsNav.vue:42` 的 `<aside class="settings-nav">`、`BrowseView` 的详情栏同为无标签 `aside` → axe 报 `landmark-unique`；移动端 drawer 再叠一个 banner → `landmark-no-duplicate-banner`；`role="dialog"` 无名 → `aria-dialog-name`(serious)。
- 建议：`LnDrawer` 改 `<div role="dialog" :aria-label="title">`（或 `aria-labelledby` 指向标题）；侧栏/设置 nav/详情栏各给 `aria-label`；`44px` 命中区改为“移动端 ≥44、桌面 ≥36”，并把 34px 顶栏按钮在 `≤720` 提到 40px。

### G. 性能观感
- 产物：`server/ui/dist/assets` 共 **1.06 MB**（57 个 js 731,830 B + css 336,133 B），服务端已开 `Content-Encoding: gzip`（`index-*.js` 141,533 B → 56,775 B）与 `Cache-Control: immutable`，首包可接受；**但 CSS 体积达 JS 的 46%**（`BrowseView` 单页 53 KB CSS、`StorageView` 47 KB、`AppLayout` 34 KB），说明页面级 scoped 样式过重（`BrowseView.vue` 单文件 3832 行）。
- 首屏观感：storage 有骨架屏 ✓，其余页 spinner/文字，无“内容骨架”；媒体卡片已用 `loading="lazy"`（media 6 处、FileEntry 2 处，全站 17 处），但卡片容器无固定 `aspect-ratio` 时的占位靠 `.med__card` 高度锁死，滚动时无明显跳动。
- 动效：`--dur 200ms` 统一、有 `prefers-reduced-motion` 兜底（2 处），克制 ✓；但 `hover` 生效于触摸设备的地方未做 `hover:none` 收口（仅 3 处）。
- FAB：`TaskCenter.vue:381-399` 固定 `right/bottom: var(--sp-4)`、52×52，在 `/space`、`/browse` 移动端均产生遮挡，且 `z-index:610` 高于详情抽屉（620 之下、但高于内容）——建议移动端改为顶栏图标或“有任务时才出现”。

---

## 四、视觉与交互改进清单（可落地）

> 行号为当前 `web/src` 中位置；P0 项建议一个 PR 一个主题。

| # | 文件:行 | 改法 | 预期收益 | 优先级 |
|---|---|---|---|---|
| 1 | `components/layout/AppLayout.vue` `.shell__main:114` 附近 | 加 `.shell__main > * { width:100%; max-width: var(--page-max); margin-inline:auto }`（宽屏 1920 下内容从 1620 → ≤1280） | 宽屏可读性/行长，`--page-max` 令牌真正生效 | **P0** |
> **2026-12-14 更新**：该条已由后续实现**有意放宽**取代 —— `.shell__main > *` 现为 `max-width: var(--page-max-fluid)`（clamp 1280–2560），见 §一·2 更新说明与 `layout.spec.ts`。此条作为「≤1280 目标」的旧基线作废；如需严格行长控制应另行讨论，当前行为以 fluid 为准。
| 2 | `BrowseView.vue:3216/3218` | `.browse__head` 85 → **76px**：l1 `min-height:42→38`，l2 `padding:4px 12px 8px → 2px 12px 6px` | 首屏多出 9px 列表空间，头部更紧凑 | **P0** |
| 3 | `BrowseView.vue:2521` | 裸文字空态/加载态 → `LnEmptyState` + 骨架 | 收敛第一处“看起来坏了”的空页 | **P0** |
| 4 | `BrowseView.vue:3497`（radius 在 `:3507`）/ `:3581-3582` | `border-radius:14px → var(--radius-lg)`；删除重复的 `box-shadow` 声明 | 圆角归位、去重 | P1 |
| 5 | `BrowseView.vue:3463` + 页头副标题（`.browse__strip` 在 `:3484`） | 删除 `.browse__strip` 整块（容量信息并入副标题「全部文件 · 25 项 · 已用 97.2 GB」） | 移动端页面 chrome 254 → **218px**，且消除重复信息 | **P0** |
| 6 | `BrowseView.vue` 右详情栏 | 未选中时显示「未选择文件」+ 提示，而非「文件夹 1 / 文件 0 / 合计 0 B」 | 消除与大标题「25 项」的矛盾 | **P0** |
| 7 | `BrowseView.vue:3565` `≤1180` 段 | 详情浮层 `left: calc(170px + var(--sp-3))` 改为 `left: var(--sp-3)`（桌面窄屏不该按 rail 宽偏移） | 浮层不再“半个屏幕” | P1 |
| 8 | `OverviewView.vue:601-626` | 双层 background + 硬编码深色 fallback → 单一 `--ov-hero-bg`（`color-mix(in srgb, var(--l-primary) 30%, var(--l-ink))`） | 主题切换更稳，代码从 12 行降到 2 行 | P1 |
| 9 | `OverviewView.vue:444/466/497` | `.ovempty` → `LnEmptyState`（`variant="compact"`） | 空态统一 | P1 |
| 10 | `MediaView.vue:489-540` `.med__bar` | 两组 seg 之间加 12px 间距 + 8px 轴标签（「类型」「视图」）；≤720 改 `overflow-x:auto; flex-wrap:nowrap` | 消除“两个维度同一视觉”的误读 | P1 |
| 11 | `SettingsView.vue:146-148` | `--fs-xl → --fs-2xl`、`650 → 700`、`-0.012em → -0.01em` | 设置页标题与全站一致 | **P0** |
| 12 | `SettingsView.vue:156-159` | 图标 chip `border-radius:9px → 8px`（`--radius-sm`） | 半径归位 | P2 |
| 13 | `components/settings/SettingsSection.vue:25` | 删除 `innerWidth<=900` 时全部折叠；改为“仅第 2 张之后折叠”或首次访问展开首张 | 移动端设置页不再“空白” | **P0** |
| 14 | `components/ui/LnDrawer.vue:37` | `<aside role="dialog" aria-modal="true">` → `<div role="dialog" :aria-label="title || '导航'">`；遮罩 `aria-hidden="true"` | 修掉 axe `aria-dialog-name`(serious) 与 landmark 重复 | **P0** |
| 15 | `AppLayout.vue:94`、`SettingsNav.vue:42`、`BrowseView` 详情栏 | 三个 `aside` 各加 `aria-label`（导航/设置导航/文件详情） | 修掉 `landmark-unique` | P1 |
| 16 | `TopBar.vue` `.topbar__btn` / `.theme-btn` / `bell__btn` | 34×34 → 40×40（`≤720` 再降到 36×36 保持一行 7 个控件）；`:focus-visible` 恢复全局 `outline`（`:340` 例外保留但补齐 3px 环） | 命中区 + 键盘可见 | P1 |
| 17 | `TopBar.vue` | 删除未使用的 `.topbar__brand/.led/.name/.seg` 等 ~60 行死 CSS；主题按钮加 `aria-label="主题：跟随系统"` | 减 CSS、修读屏 | P2 |
| 18 | `SideNav.vue` | ①`groups` 计算属性里没有 `libs` 组，但模板仍保留 `v-if="g.key==='libs'"` 的「添加存储库」按钮与 `onAddLib` 系列（**死代码**）——该入口本身未丢失（`StorageOverviewTab` 的库里卡片与空态都有「添加存储库」），建议删死代码或把它接回侧栏；②`/music`、`/combo` 是用户在近几轮明确要求**不要**放进侧栏的（音乐并入媒体库、合集从「我的文件 → 我的合集」进入），不要加；③注释里承诺的“左侧竖条”激活态并未实现，改注释或补实现 | 减少死代码、避免误改回用户已否决的入口 | P2 |
| 19 | `SideNav.vue:34`、`:288` | `SEG_COLORS` 与品牌渐变 `#4f6ef7/#8b5cf6` → `var(--l-primary)` / 新增 `--l-accent` | 品牌色一致 | P1 |
| 20 | `components/taskcenter/TaskCenter.vue:381-399` | FAB 在 `/space`、`≤720` 的 browse 隐藏（复用 `hideTaskFab`），或 `bottom: calc(var(--sp-4) + 64px)` 避开输入条 | 不再遮挡「发送」/列表底部 | **P0** |
| 21 | `SpaceView.vue:880-886` + 输入条 | 标题 20 → 24px；`≤720` 输入条只留「输入消息…」、发送按钮固定 72px 宽 | 标题一致 + 不再折行被裁 | P1 |
| 22 | 全站断点 | 收敛为 `1180 / 900 / 720 / 430`；`AppLayout.vue:46` `MOBILE_MAX` 899 → 900 | 消除 1px 双状态、减少 9 种断点维护成本 | P1 |
| 23 | `components/ui/LnInput.vue:79` | `:focus { outline:none; border-color }` → `:focus-visible { box-shadow: 0 0 0 3px color-mix(in srgb, var(--l-primary) 14%, transparent) }` | 输入框键盘焦点可见 | P1 |
| 24 | `styles/base.css:47-51` / `:113-116` | 两处重复的 `:focus-visible` 合并为一处 | 去重、避免覆盖歧义 | P2 |
| 25 | `design/tokens.json` → `scripts/gen-tokens.mjs` | 新增语义色与文件类型色，替换 289 处硬编码（先替换红/绿/紫三组） | 主题一致、深色不再“脏色” | P2 |
| 26 | `components/ui/LnPageHead.vue` + 各页手写 h1 | 全站改用 `LnPageHead`（新增 `size` 变体），删除 `BrowseView`/`MediaView`/`SearchView`/`TasksView`/`MusicView`/`ComboView` 的自绘页头 | 标题字号/字重/间距一次归位 | P1 |
| 27 | `LnCard.vue` vs `base.css` `.pgcard` | 合一：`.pgcard` 变成 `LnCard` 的别名类，删 `base.css` 中重复定义 | 卡片只有一种来源 | P2 |
| 28 | `BrowseView.vue`（3832 行） | 抽出 `browse.css`（或 `styles/browse/*.css`）并把表格/卡片/详情三块拆子组件 | 单页 CSS 53KB → 预计 30KB 以内，可维护性提升 | P2 |
| 29 | `StorageOverviewTab.vue` hero | 深色 hero → `--l-surface-high` + 主色 1px 边；「采样中」换骨架条 | 浅色主题下不再“一块黑” | P1 |
| 30 | `InboxView.vue:325` 等 6 处 | 裸空态统一改 `LnEmptyState`，CTA 进 `actions` 槽 | 三态收口 | P2 |

---

## 五、建议的落地顺序（3 个批次）

### 批次 1：可用性硬伤与一致性底座（P0，约 1~2 天）
1. `AppLayout` 内容最大宽度（清单 #1）——一行 CSS，收益最大。
2. 移动端遮挡与缺失：FAB 遮挡（#20）、设置页全折叠（#13）、browse 详情无入口。
3. 无障碍底线：`LnDrawer` 改名（#14）、三个 `aside` 加标签（#15）、焦点环恢复（#16/#23）。
4. 我的文件减法：#2/#5/#6（内头 76px、删容量条、右栏未选中态）。
5. 聚合视图空态/加载态（#3）、设置页标题（#11）、侧栏丢失的「添加存储库」入口（#18）。
> 验收：1920 下内容 ≤1280；移动端设置页有内容；`/space` 发送按钮不被遮挡；axe 在 browse/overview/settings/space 的 1440 与 430 下 0 违规。

### 批次 2：组件与视觉统一（P1，约 3~5 天）
1. `LnPageHead` 全站替换（#26），收敛标题为 24/17 两档、700 字重。
2. 卡片合一（#27）+ 圆角/阴影 token 化（#4/#12）。
3. 三态规矩落地：`LnEmptyState` 全量替换（#9/#30），storage 骨架样式下沉为共享 `LnSkeleton`。
4. 断点收敛（#22）+ 顶栏命中区（#16）+ 媒体工具栏分组（#10）+ 存储页 hero/tab（#29）。
5. 品牌色与侧栏配色归位（#19）；侧栏死代码清理（#18）。

### 批次 3：打磨与治理（P2，约 1 周，可与批次 2 并行部分）
1. 语义色/文件类型色 token 化，分批替换 289 处硬编码（#25）；深色主题回归一轮截图。
2. `BrowseView.vue` 拆文件（#28）+ 死代码清理（#17/#24）。
3. 信息架构微调：`/music`、`/combo` 入口与去重（§二）、browse scope 与侧栏二级入口去重、settings 分组命名统一。
4. 性能观感：媒体/列表图统一 `loading="lazy" + decoding="async"` + 固定 `aspect-ratio`；`hover:none` 全量收口。
5. 补一份 `docs/WEB_UI_GUIDELINES.md`：页头/卡片/三态/命中区/断点/颜色的六条硬规矩，防止回退。

---

## 附录 A：取证产物

截图（36 张，`E:/tmp/design-audit/`，桌面 24 / 移动 9 / 宽屏 3），Playwright + Edge，未提交与仓库）：

| 分组 | 文件 | 视口 |
|---|---|---|
| 桌面 | `desk-00-login`、`desk-01-overview(-full)`、`desk-02-browse(-full)`、`desk-03-favorites`、`04-collections`、`05-shares`、`06-trash`、`07-media`、`08-music`、`09-combo`、`10-search`、`11-tasks`、`12-vault`、`13-inbox`、`14-storage(-full)`、`15-space`、`16-settings`、`17-devices`、`18-audit`、`19-remote`、`20-pair` | 1440×900 |
| 移动 | `mob-00-login`、`mob-01-overview`、`mob-02-browse`、`mob-07-media`、`mob-13-inbox`、`mob-14-storage`、`mob-15-space`、`mob-16-settings`、`mob-90-drawer` | 430×860（dsf 2） |
| 宽屏 | `wide-01-overview`、`wide-02-browse`、`wide-14-storage` | 1920×1080 |

结构化度量：`E:/tmp/design-audit/report.json`（选择器尺寸/字号直方图/命中区清单/溢出检测/DOM 节点数 + axe 结果）。

## 附录 B：本次核对的源码

`web/src/router.ts`、`web/src/styles/tokens.css`、`web/src/styles/base.css`、`web/src/styles/popover.css`、`web/src/components/layout/AppLayout.vue`、`SideNav.vue`、`TopBar.vue`、`web/src/components/ui/` 下 `LnBtn/LnCard/LnChip/LnDrawer/LnEmptyState/LnErrorState/LnPageHead/LnSpinner`、`web/src/components/settings/SettingsSection.vue`、`web/src/features/settings/SettingsView.vue`、`SettingsNav.vue`、`settingsNav.ts`、`web/src/features/browse/BrowseView.vue`、`web/src/features/overview/OverviewView.vue`、`web/src/features/media/MediaView.vue`、`web/src/features/space/SpaceView.vue`、`web/src/features/music/MusicView.vue`、`web/src/features/combo/ComboView.vue`、`web/src/features/vault/VaultView.vue`、`web/src/components/browse/Breadcrumb.vue`、`web/src/components/taskcenter/TaskCenter.vue`、`web/src/features/storage/StorageOverviewTab.vue`、`StorageTidyTab.vue`、`web/src/features/inbox/InboxView.vue`、`web/src/features/search/SearchView.vue`；以及 `server/ui/dist/assets` 产物体积、服务端静态资源响应头。

> 说明：本次只做读取与评估，未改动 `web/src`、`server/` 任何文件，未提交 git。
---

## 修复进度（2026-12-04，Web 2.3.4 / 服务端 1.18.20）

按本报告的清单做了一轮集中修复，**不只改文档**：代码已改、测试与真机探针均已验证。

**已修复**

- #1 内容宽度：`AppLayout.vue` 的 `.shell__main > *` 加 `width:100%; max-width: var(--page-max); margin-inline:auto` —— `--page-max` 从「零引用」变为唯一尺度来源（1920 下内容宽 1280、居中）。
- #2 内头高度：`.browse__head-l1` 42→38px、`.browse__head-l2` padding 4/8→2/6（85→76px）。
- #3 聚合范围三态：新增 `LnSkeleton`（骨架屏）与 `LnEmptyState`（按范围给出标题与提示），替换 `BrowseView` 的一行灰字。
- #4 圆角与重复阴影：14px → `var(--radius-lg)`；删掉重复的 `box-shadow`。
- #5 容量条重复：删除 `.browse__strip` 及 `libCapacity()`，容量只保留在页头副标题。
- #6 右栏未选中态：`DetailPanel` 改为「未选择文件 + 一句说明 + 位置」，不再展示 0 值统计（与页头数字矛盾）。
- #7 详情抽屉左边界：≤1180 改 `left: var(--sp-3)`，不再按侧栏宽度硬算。
- #9 概览空态：三处裸 `.ovempty` 换 `LnEmptyState compact`；活动标题过滤 `/api/...`。
- #10 媒体库双轴：类型/视图两组各加轴标签，≤720 横向滚动不换行。
- #11 / #12 设置页标题与图标底板：20/650 → 24/700/-0.01em；底板圆角 9 → 8。
- #13 设置分节折叠：窄屏只折叠首张之后，首张保持展开。
- #14 抽屉可访问名：`LnDrawer` 面板改 `role="dialog"` + `aria-label`（不再是无名 aside）。
- #15 侧栏分组导航补 `aria-label`。
- #20 悬浮球：`hideTaskFab` 覆盖 `/space`，对话空间输入条右侧 76px 让位改回 12px。
- #21 对话空间标题 20 → 24/700，≤720 紧凑内边距。
- #22 断点：`MOBILE_MAX` 899 → 900，与 CSS 一致。
- #23 输入框焦点：补主色光晕（静态回退 + `color-mix`）。
- #24 焦点环：`base.css` 两处 `:focus-visible` 合并为一处。
- 页级：登录按钮「登 录」→「登录」+ 字距样式（e2e 11 处选择器同步）；存储概览/整理/收集箱空态统一；我的文件窄屏新增「详情」入口；10 个页面补 ≤720 标题降级。

**部分修复**

- #26 页头组件：**未抽** `LnPageHead` 组件，改为逐页统一字号与字距（抽组件会牵动 11 个页面的模板，留作后续）。
- #18 「添加存储库」入口：核实后**不是不可达**（`StorageOverviewTab` 有入口），只把 `SideNav.vue` 里的死分支标记为待删。

**未做（结构性，见附录 B 的 3 批顺序）**

- `BrowseView.vue` 进一步拆分（详情/选择栏/快捷操作各归其位）、`StorageView` 各 tab 的卡片语义化、`tokens.css` 与 `base.css` 的冗余清理、`LnCard`/`LnPageHead` 抽公共组件。

**验证方式**：`web/e2e/layout.spec.ts`（5 例：内容宽度、标题字号、轴标签与窄屏滚动、详情抽屉、悬浮球）+ 设置页移动端 1 例；Vitest 41 文件 294 例、Playwright 111 例全绿；探针实例实拍 1920/1100/430 三档。
