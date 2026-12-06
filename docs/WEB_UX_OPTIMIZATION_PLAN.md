# Web 管理端四界面 UX 优化美化方案（收藏 / 合集 / 图片播放 / 视频播放）

> 制定日期：2026-12-06 ｜ 基线：Web **2.3.9**（`web/package.json`）、服务端 **1.18.26**、Android **1.9.89**
> 状态：**方案评审稿，尚未改代码**。产出方式：产品经理诊断（PRD）→ 架构师技术可行性核验 → 主理人汇编；**2026-12-06 二次修订**：用户拍板 Q2——收藏/合集/分享/回收站继续保持「我的文件」主界面的 scope 视图，不拆独立路由，架构师已据此重做技术路径（见第 12 章）。第四章列出 3 处经核验修正的 PM 事实错误，请优先阅读。
> 本文与既有文档的关系：不是重复，而是补齐四块空白。[UI_POLISH_PLAN.md](UI_POLISH_PLAN.md) 是全局视觉微调、[WEB_PREMIUM_PLAN.md](WEB_PREMIUM_PLAN.md) 是"高级感"质感升级、[WEB_DESIGN_EVALUATION.md](WEB_DESIGN_EVALUATION.md) 是全局设计评估、[WEB_MODERNIZATION_PLAN.md](WEB_MODERNIZATION_PLAN.md) 是结构层重构——**本文是这四个具体界面的功能 + 视觉专项方案**，与波次 2「拆上帝组件」强耦合，实现顺序须对齐。
> 硬约束：① **四个范围（收藏/合集/分享/回收站）必须继续在「我的文件」主界面内用 scope 切换显示，不拆独立路由页**（用户 2026-12-06 拍板，见第 12 章）；② 不引入 UI 框架、不改服务端数据契约/协议（除非 Q3 用户拍板）；③ 六套主题零漂移；④ 保留既有交互习惯（断点续播 / 拖拽归类 / 双击下钻除非 Q1 同意改 / scope 深链与双高亮）。

---

## 0. 一句话结论

**方向可行，且 P0 大头（封面、EXIF 信息、详情页失效角标）现成可用、零服务端改动；真正的障碍是两个上帝组件仍在膨胀**——23 条需求中约 10 条落在 `BrowseView.vue`（4036 行）与 `PlayerModal.vue`（914 行）。**用户已拍板 Q2：四个范围保持 `/browse?scope=` 统一主界面，不拆独立路由**——代价从"路由收敛净减 160 行"转移到"页内组件化替换"，净行数由减转增约 **+300~+380 行**（如实披露）。前置动作改为：用 `ComboView` 已有的 `embedded` 模式替换 BrowseView 里的 favDrill/collDrill（约 250 行重复下钻），并抽 `AggScopeView` 等子组件隔离回归面，再叠加封面与批量能力。

---

## 1. 范围与目标

覆盖四个界面：①我的收藏 ②我的合集 ③图片播放（ImageViewer） ④视频播放（PlayerModal）。

**一句话产品目标**：在保留既有操作语义的前提下，把收藏/合集从"无封面的纯文字聚合"变成"有封面、能筛选、能批量、可发现"的内容管家，把图片/视频播放器从"按钮堆叠的只读视图"变成"手势完备、信息清晰、控制分层"的沉浸播放器。

**用户故事（8 条）**：

1. 作为 NAS 用户，我希望在收藏/合集里看到真实封面和来源库名，以便一眼认出跨库聚合的内容。
2. 作为拥有几百个收藏的用户，我希望按类型筛选、搜索名称并批量取消收藏/归类，以便快速整理。
3. 作为新手用户，我希望页面明确解释"收藏 / 收藏夹 / 合集"的区别，以便不再混淆三者。
4. 作为手机用户，我希望收藏夹单击即可打开（无需双击），且能通过菜单归入收藏夹。
5. 作为看图用户，我希望底部有缩略图胶片条、能自动播放、能旋转/适应窗口。
6. 作为手机看图用户，我希望能双指缩放、左右滑动切图。
7. 作为看剧用户，我希望进度条能悬停预览、字幕/倍速/选集入口语义清晰。
8. 作为重度用户，我希望有快捷键帮助入口和统一的倍速步进。

---

## 2. 现状问题诊断

按界面分组，严重程度排序；`[设计]` / `[功能]` 标注问题性质。**带 ✅ 标记的条目经架构师核验确认，带 ⚠️ 标记的条目是 PM 原稿有误、已修正**（详见第四章）。

### 2.1 我的收藏（BrowseView.vue 内 `scope=favorites` 视图）

| # | 问题 | 性质 | 严重度 | 证据 |
|---|---|---|---|---|
| F1 | 收藏列表数据缺 `size/missing/thumb`，失效条目在列表页无任何提示，用户点开才发现打不开 | 功能 | 高 | `FavoriteItem` favorites.ts:4-9；服务端 `favoriteItem` favorites.go:28-33；⚠️ 列表页需服务端补字段，详情页另有现成 `FolderEntryMeta`（见 §4.1） |
| F2 | 卡片缩略图是纯色图标占位，项目已有 `thumbUrl()` 却未用于收藏聚合 | 设计 | 高 | `.aggcard__thumb` BrowseView.vue:3773-3775；`thumbUrl` files.ts:144 |
| F3 | 无批量操作：聚合页 `show-select-all=false` / `show-filters=false`，触屏无归类替代路径 | 功能 | 高 | BrowseView.vue:2312/2314；`onFavDragStart` 1393 |
| F4 | "单击选中 / 双击下钻"与合集、ComboView 的"单击打开"三套语义并存，触屏双击几乎不可用 | 设计 | 中 | BrowseView.vue:369、2655；ComboView.vue:294 |
| F5 | 选中态用 `box-shadow: 0 0 0 2px` 描边，违反"扁平无阴影"；悬浮操作默认 `opacity:0`，触屏无法发现 | 设计 | 中 | BrowseView.vue:3772、3860、3753-3760 |
| F6 | "收藏 / 收藏夹 / 合集"三概念无解释；`FavFolderBar.vue` 全项目零引用，与页内收藏夹区功能重复 | 设计 | 中 | ✅ Grep 零匹配；`PlaceholderView.vue` 同为死代码，建议一并清理 |

### 2.2 我的合集（ BrowseView.vue 内 `scope=collections` + 独立 `ComboView.vue`）

| # | 问题 | 性质 | 严重度 | 证据 |
|---|---|---|---|---|
| C1 | 合集卡片无封面，媒体集合却显示胶片图标占位 | 功能/设计 | 高 | `.aggcard__thumb` BrowseView.vue:3773 |
| C2 | BrowseView 内嵌下钻（collDrill）无筛选/搜索/批量/失效计数/空态 CTA | 功能 | 高 | BrowseView.vue:2443-2558；⚠️ 独立 ComboView **已全部具备**（见 §4.2） |
| C3 | `CollectionEntry` 无 `missing`，首页卡片看不出哪些合集含失效条目 | 功能 | 中 | collection.ts:5-10；⚠️ 详情页已有 `missing`（collection.ts:71） |
| C4 | 下钻在 BrowseView 与独立 ComboView 两套实现并存，交互与视觉不统一 | 设计 | 中 | BrowseView.vue:2443-2558 / ComboView.vue embedded 模式 |
| C5 | BrowseView 内嵌版空态只有文字，无"去文件浏览选择"CTA | 功能 | 低 | BrowseView.vue:2673-2681；⚠️ ComboView 空态已有（273-278） |

### 2.3 图片播放（ImageViewer.vue，281 行）

| # | 问题 | 性质 | 严重度 | 证据 |
|---|---|---|---|---|
| I1 | 只监听 mouse 事件，**移动端无触摸手势**：双指缩放 / 滑动切图 / 拖拽平移均不可用 | 功能 | 高 | onWheel 71、onDown/Move/Up 85-99、mousemove/mouseup 115-124、154 |
| I2 | 无缩略图胶片条 / 导航条，图片数可能很大却无法快速定位；无幻灯片自动播放 | 功能 | 高 | ✅ `viewer.list/index/next/prev` stores/player.ts:168-201 已具备，仅缺 UI |
| I3 | 无旋转 / 适应窗口 / 缩放比例显示；`onWheel` 只改 scale 不改 tx/ty，放大不以指针为中心 | 功能 | 中 | ImageViewer.vue:71-76 |
| I4 | 顶栏 4 按钮挤左上，无标题/信息区分；渐变遮罩与按钮层级随意 | 设计 | 中 | ImageViewer.vue:139-151、194-206 |
| I5 | 底部提示窄屏 `display:none`，手机端无操作说明；不展示图片尺寸/大小/拍摄时间 | 设计 | 中 | ImageViewer.vue:274-277；✅ EXIF 已现成（见 §4.3） |

### 2.4 视频播放（PlayerModal.vue，914 行）

| # | 问题 | 性质 | 严重度 | 证据 |
|---|---|---|---|---|
| V1 | 底栏控件无分组、信息过载；顶栏同样拥挤 | 设计 | 高 | ✅ 顶栏 9 节点（5 按钮）504-524、底栏 12 交互点（10 按钮 + 2 range）562-604（PM 原稿 8/11 计数已修正） |
| V2 | 循环图标用 emoji，字幕用 `info` 图标语义弱；组件自身还有 `box-shadow` | 设计 | 中 | emoji 18-23、510；字幕 587-589；box-shadow 796、886 |
| V3 | 快捷键丰富却无帮助入口，用户无从发现 | 功能 | 中 | `onKey` 377-449（空格/P/N/J/K/L/F/B/[/] 等 20+） |
| V4 | 原生 `<input type=range>` 无悬停时间预览 / 缓冲指示 | 功能 | 中 | 567-575 |
| V5 | 倍速两套体系：`SPEEDS` 预设与 `[`/`]` 步进不一致——后者会产出 0.5/1.75/2.25/2.75 等**菜单外的值** | 功能 | 中 | SPEEDS 56 vs 431-436；✅ 架构师确认为真 bug |
| V6 | 音视频共用组件，模板多处 `v-if="isVideo"`；选集抽屉与倍速菜单两套浮层样式；无窄屏控制栏适配 | 设计 | 中 | 528、535、582、610；610-635 / 638-649；全文件无 `.pl__bar` 的 `@media` |

---

## 3. 优化方案（目标态）

### 3.1 我的收藏（保持 BrowseView scope 视图，除非 Q2 用户拍板拆页）

```
┌ 我的收藏 · 跨库聚合              [新建收藏夹] ┐
│ [全部][图片][视频][文档]  🔍搜索  排序▾ 网格/列表│ ← 开启筛选
├ 收藏夹（12）  [拖入或右键归类] ──────────────┤
│ ┌封面拼贴┐ ┌封面拼贴┐                         │
│ │家庭照片│ │学习资料│                          │
│ │38 项   │ │12项·2失效│                        │
│ 散落的收藏（9） [全选][批量加入收藏夹][取消收藏]│
│ ┌封面┐ ┌封面┐ ┌封面┐                          │
└───────────────────────────────────────┘
```

- **美化**：封面用 `thumbUrl(vpath,320)` 生成真实缩略图（图片/视频直接取，文件夹取子项拼贴，文档回退类型图标）；失效项整卡灰阶 + "已失效"角标（列表页角标见 Q3）；选中态改 `outline/border-color`（去阴影）；`.aggcard__more` 常驻或 `@media(hover:none)` 常显；页首加可折叠"收藏=星标 · 收藏夹=分组 · 合集=媒体列表"说明。
- **功能**：开启聚合页类型筛选；加搜索框本地过滤 `aggRows`；散落收藏区加勾选 + 批量"加入收藏夹/取消收藏"；收藏夹卡片加"重命名/删除/打开"更多菜单；单击直接打开（Q1 待确认）。
- **兼容**：所有入口、`?scope=favorites`、拖拽归类、FavFolderPickModal 保留。

### 3.2 我的合集（首页增强 + 复用既有 ComboView）

- **美化**：与收藏复用同一套封面卡片与状态样式；合集封面取前 4 个媒体条目拼贴；含失效条目的卡片显示计数角标。
- **功能**：首页开启筛选与搜索；双击合集/收藏夹时**在 `/browse?scope=` 主界面内渲染 `<ComboView embedded :kindProp :idProp :nameProp @back @changed>`**（用户拍板不拆页，见第 12 章），替换 BrowseView 里的简化下钻；详情底部加"批量移除失效项"（复用 `ComboView.removeSelected` + 已算好的 `missingCount`）；空态加 CTA 跳文件浏览。
- **兼容**：不改 `collection.ts` 契约；`/combo` 独立路由与 `embedded` 双模式都保留，但独立路由不再是迁移目标，仅作深链兼容。

### 3.3 图片播放（ImageViewer.vue）

```
┌ ← 名称.jpg              [↻旋转][适应][⛶][下载][✕] ┐
│            [ 图片舞台：缩放/平移 ]                │
│ 1920×1080 · 2.4MB · 2024-05-01                  │
├ [胶片条 ▣ ▣ ▣ ▣ ▼ ▣ ▣]  12/48  [▶幻灯片]        ┤
└──────────────────────────────────────────────┘
```

- **美化**：顶栏分左右两区（左标题+计数，右操作组），加深渐变遮罩、提高按钮对比；底部信息分"文件信息 | 操作提示 | 计数"三段，窄屏只隐藏提示、保留信息与计数。
- **功能**：① 触摸手势（touchstart/move/end 双指缩放、单指平移、左右滑动切图），复用现有 `scale/tx/ty/prev/next`，`{passive:false}` 且仅在 `viewer.open` 时绑定；② 缩略图胶片条（复用 `thumbUrl` + `viewer.list`，滚动定位当前项）；③ 幻灯片自动播放（定时 `next`，末张停止可暂停）；④ 旋转 90° 与"适应窗口"；⑤ 缩放以指针/触点为中心（补偿 `tx/ty`）。
- **信息**：EXIF 零依赖可用——`server/exif.go` 已解析 JPEG/TIFF（Camera/Lens/ISO/FNumber/Exposure/FocalLength/Orientation），`files.ts:34-59` `InfoResult` 已暴露，`info()`(114) 直接可取。Orientation 自动旋转需给 `InfoResult` 加 1 字段（小改）。

### 3.4 视频播放（PlayerModal.vue）

- **美化**：底栏改两段——主行 `[播放] 时间/进度/时间 [音量▾]`，右侧"更多"收纳 `[选集][字幕][倍速][画中画][浮窗][全屏]`（倍速/字幕保留一级，见 Q5）；顶栏精简为 `[图标] 标题·目录 计数 [循环][⋯][−][✕]`。循环改 SVG 三态（`repeat`/`repeat-1`/`shuffle`），字幕改 `cc`，快捷键改 `help`。**必须在 `icons.ts` 注册新 path**，`LnIcon.vue` 对未知 name 渲染空 SVG。
- **功能**：① 快捷键帮助浮层（`?` 或更多菜单打开，列出全部 20+ 快捷键，Esc 关闭）——把 `onKey` 硬编码抽成 `lib/hotkeys.ts` 常量数组，**同一份数据驱动绑定与帮助渲染**；② 进度条悬停时间预览（只显示时间文字为纯前端；显示时间画面需服务端 seek 截图，属 Q3 范畴）；③ 倍速统一到 `SPEEDS` 预设（`[`/`]` 改为在数组内上下移动并夹取边界，修复 V5 真 bug）；④ 字幕按钮改 `cc` + 点击弹选择菜单列全部轨道（而非循环）；⑤ 加 `@media(max-width:720px)` 控制栏适配。
- **浮层互斥**：把 `rateOpen`/`epOpen`(42-44) 统一为 `menuOpen: 'rate'|'ep'|'sub'|'more'|'help'|null` 状态机，否则多浮层同时显示。
- **兼容**：断点续播、浮窗拖拽缩放、PiP、选集抽屉、迷你播放器命令令牌全部保留，仅改控件排布与入口，不改播放行为。

---

## 4. 关键事实核验（架构师对 PRD 的修正）

> 三者都是"看起来要动服务端、实际有现成能力"或"看起来没做、实际已做"的反直觉结论，直接影响工作量与排期。

### 4.1 列表页失效角标 ≠ 详情页失效角标（⚠️ 修正 F1/C3）

`FavoriteItem`(favorites.ts:4-9)、`CollectionEntry`(collection.ts:5-10) 与服务端均只有 `vpath/name/isDir/addedAt`，**无** `size/missing/thumb`——PM 对。但**详情页已有现成结构**：`FolderEntryMeta`(favorites.ts:58-68) 与 `collectionEntries()` 内联类型(collection.ts:63-72) 含 `missing?/size/modTime/kind/lib`，服务端 `entryMeta()`(entrymeta.go:25-66) 已做 Resolve/保险箱/排除/回收站/os.Stat 判定。

⇒ **详情页失效角标纯前端可得、零服务端改动**；**列表页角标**要服务端给列表接口补字段（或前端 N 次 `/api/info`，5000 条上限不可行）。默认方案只做详情页角标，列表页角标列为 Q3 待确认。

### 4.2 独立 ComboView 已具备筛选/搜索/批量/失效计数/空态 CTA（⚠️ 修正 C2/C5）

PM 称"合集无筛选/搜索/批量/失效计数/空态 CTA"——**独立 `ComboView.vue` 已全部实现**：筛选(55、67-71、247)、全选+批量移除(110-113、178-191)、`missingCount`(73) + `.crow--missing`(284、297)、空态(273-278)、单击打开(122-142)。PM 看的应是 BrowseView 内的简化版 `collDrill`(2443-2558)。

⇒ R10/R11/R12 大半是**复用既有能力、只补封面**，不是从零造。这也是 Q2「收敛到独立路由」收益大的原因。

### 4.3 EXIF 已现成，零新依赖、零服务端改动（⚠️ 修正 I5）

`server/exif.go` 已完整解析 JPEG/TIFF（含 Camera/Lens/ISO/FNumber/Exposure/FocalLength/Orientation），`files.ts:52-59` `InfoResult` 已暴露，`info()`(114) 直接可取。只有"按 Orientation 自动旋转"需加 1 字段（小改）。

### 4.4 其他核验通过项

- ✅ `thumbUrl(vpath, w=320)` files.ts:144 签名属实；但服务端 `media.go:100-104` 对目录直接 404、`media.go:134` 只认 image/video（其余 415）、`media.go:148` 无 ffmpeg 返回 503 ⇒ **文件夹不能直接取缩略图、文档必须回退图标、前端必须 `onerror` 回退**。有利证据：`PlayerModal.vue:628` 已用 `thumbUrl(it.path,160)`，链路已验证。
- ✅ `FavFolderBar.vue` 零引用（死代码）；`PlaceholderView.vue` 同为死代码。
- ✅ BrowseView.vue:2312/2314 开关位置准确，但**不是改 true 就行**：聚合视图选中态是单个 `aggRow`(545-547) 而非多选 Set，R03/R05 需给聚合行接独立筛选/多选数据源。
- ✅ PlayerModal 行号基本准确：顶栏 9 节点（5 按钮）非 8、底栏 12 交互点非 11；双倍速 `[/]` 会产出菜单外的值是真 bug。

---

## 5. 决策清单（2026-12-06 用户已全部拍板）

> 本章原为"待确认问题"，用户已对全部 6 项作出决定。下表保留原问题与推荐供追溯，**「用户决定」列为准**。

| # | 问题 | 技术代价 | 架构师推荐 | **用户决定（2026-12-06）** |
|---|---|---|---|---|
| **Q1** | 收藏夹单击语义：当前"单击选中/双击下钻"，是否改为"单击打开"？ | S | 折中：单击直接打开，"选中看详情"移到 more/右键 | **保持双击下钻**（不改既有习惯）；给收藏夹卡片加显式"打开"按钮兜底触屏 |
| **Q2** | 收藏/合集保持 BrowseView scope 视图，还是拆独立路由页？ | M | 收敛到独立路由 | **四范围常驻「我的文件」主界面，不拆路由**；改为 embedded 下钻替换 + 组件化（见第 12 章）。净增约 +300~380 行 |
| **Q3** | 列表页失效角标 + 进度条悬停画面预览，是否允许服务端配合？ | M | 默认不做 | **授权服务端配合**：列表接口补 `missing`/`size` 字段 + 新增 seek 截图接口。⚠️ 服务端改动排到批 1/批 3，批 0 只在前端预留可选字段，不动服务端 |
| **Q4** | 文件夹封面拼贴取前 4 子项，是否接受额外请求？ | M（被低估） | 接受但必须限流 | **采纳推荐**：IntersectionObserver 视口内懒加载 + ETag 缓存 + 失败回退 |
| **Q5** | 视频"更多菜单"收纳后，选集/倍速/字幕从一键变两步，是否接受？ | S | 接受但保留倍速/字幕一级 | **采纳推荐**：倍速/字幕保留一级，其余收进更多；多浮层统一 `menuOpen` 状态机 |
| **Q6** | 是否接受 `LnIcon` 新增 cc/rotate/gauge/help 等 SVG path？ | S | 接受 | **采纳推荐**：仅在 `icons.ts` 注册新 path，不引入第三方图标库 |

**决策对排期的影响**：Q1 使 R06 复杂度降低（保持双击、只加按钮）；Q3 使 R02 列表页角标与 R20 画面预览从"不做"变为批 1/批 3 的明确任务，且引入服务端改动（`favorites.go`/`collections.go` 列表接口 + seek 截图接口），需额外走 `go build` 与 `go test` 验证；Q2 的代价见第 12 章。

---

## 6. 需求池（23 条）

| 编号 | 界面 | 需求 | 类型 | 优先级 | 复杂度 | 验收标准 |
|---|---|---|---|---|---|---|
| R01 | 收藏 | 聚合卡片接入 `thumbUrl` 真实封面（图片/视频缩略图，文件夹前 4 子项拼贴） | 设计 | P0 | M | 打开"我的收藏"显示真实缩略图，失败回退图标，无空白 |
| R02 | 收藏 | 失效条目视觉降级与"已失效"角标（**详情页纯前端；列表页见 Q3**） | 设计 | P0 | M | 已删除文件收藏项灰阶+角标；点击提示"已不存在" |
| R03 | 收藏 | 开启聚合页类型筛选 | 功能 | P0 | L | 聚合工具栏出现类型筛选，选"视频"后仅显示视频类收藏 |
| R04 | 收藏 | 聚合页搜索框 | 功能 | P1 | M | 输入关键词实时过滤名称/路径，清空恢复 |
| R05 | 收藏 | 散落收藏批量操作（加入收藏夹/取消收藏） | 功能 | P0 | L | 勾选≥2 项后批量按钮可用，执行后列表与计数刷新 |
| R06 | 收藏 | 收藏夹单击直接打开 | 功能 | P1 | S | 单击收藏夹进入下钻，触屏可完成；返回可用（Q1） |
| R07 | 收藏/合集 | 选中态去阴影改边框/outline | 设计 | P1 | S | 选中卡片无 box-shadow，仅描边；六主题一致 |
| R08 | 收藏/合集 | 悬浮操作常驻或触屏常显 | 设计 | P2 | S | 触屏设备下卡片"更多"按钮可见可点 |
| R09 | 收藏 | 概念说明 tip（收藏/收藏夹/合集） | 设计 | P2 | S | 页首可折叠说明，首次进入默认展示 |
| R10 | 合集 | 合集封面拼贴 + 失效计数角标（**复用 ComboView 既有能力**） | 设计 | P0 | L | 合集卡片显示媒体拼贴封面，含失效项显示"N 项失效" |
| R11 | 合集 | 详情页"批量移除失效项"（**ComboView 已有批量移除，接上即可**） | 功能 | P1 | L | 条目列表顶部出现该按钮，二次确认后移除并刷新 |
| R12 | 合集 | 空态 CTA 跳转文件浏览（**ComboView 已有空态，补 CTA**） | 功能 | P2 | S | 空合集页点击 CTA 进入 /browse 并提示如何加入 |
| R13 | 图片 | 触摸手势：双指缩放/平移/滑动切图 | 功能 | P0 | L | 真机完成三种手势，0.2~6x，与鼠标事件不冲突 |
| R14 | 图片 | 缩略图胶片条 | 功能 | P0 | L | 底部可滚动缩略图条，当前项高亮并自动滚到可见区 |
| R15 | 图片 | 幻灯片自动播放 | 功能 | P1 | M | 点击后每 3s 切下一张，末张停止并可暂停 |
| R16 | 图片 | 旋转与适应窗口按钮 | 功能 | P1 | M | 旋转 90° 累加，适应窗口还原 scale/tx/ty |
| R17 | 图片 | 顶栏分区 + 底部信息三段 + 窄屏适配 | 设计 | P1 | M | 宽屏显示尺寸/大小/时间，窄屏保留信息与计数 |
| R18 | 视频 | 底栏分组与"更多"收纳菜单 | 设计 | P0 | L | 主行仅播放/进度/音量，其余收进更多；顶栏≤5 元素 |
| R19 | 视频 | 快捷键帮助浮层（共用 `hotkeys.ts` 数据源） | 功能 | P1 | M | `?` 或更多菜单打开，列出全部快捷键，Esc 关闭 |
| R20 | 视频 | 进度条悬停时间预览（**默认只显示时间文字**） | 功能 | P1 | L | 鼠标悬停显示对应时间 tooltip，点击跳转正常 |
| R21 | 视频 | 倍速统一到 `SPEEDS` 预设（**修复真 bug**） | 功能 | P2 | S | `[`/`]` 在预设数组内移动并夹取边界，与菜单显示一致 |
| R22 | 视频 | 字幕改 cc + 选择菜单 + 窄屏控制栏适配 | 设计/功能 | P1 | M | 字幕可列全部轨道；≤720px 控件不溢出 |
| R23 | 收藏/合集/视频 | emoji 循环图标改内联 SVG 三态 | 设计 | P2 | S | 顶栏循环按钮为 SVG，与全站图标一致 |

P0 8 条 / P1 10 条 / P2 5 条。**复杂度**：S 6 条 / M 8 条 / L 9 条。

---

## 7. 改动地图

| 文件 | 类型 | 改动点 | 行数变化 |
|---|---|---|---|
| `BrowseView.vue` | 修改/瘦身 | 封面 R01、筛选搜索批量 R03-05、去阴影 R07；删 favDrill/collDrill 下钻模板（约 250 行）改渲染 embedded ComboView，保留 scope 编排/路由 watch/拖拽桥接 | −160 ~ +40（删下钻模板、留编排，无路由红利） |
| `ComboView.vue` | 修改 | embedded 替换页内下钻（能力现成）+ 封面拼贴、空态 CTA、失效批量移除接入 | +30 ~ +50 |
| **5 个新组件/composable**（见 §12.3） | 新增 | `AggScopeView` / `AggCard` / `useCover` / `useAggSelection` / `AggFilterBar` | **约 +420 行** |
| `ImageViewer.vue` | 大改 | 触摸手势、胶片条、幻灯片、旋转、信息三段 | +150 ~ +220 |
| `PlayerModal.vue` | 大改/瘦身 | 底栏分组、更多菜单、帮助浮层、进度条、字幕菜单、倍速统一 | 先 −300（拆引擎）再 +100 |
| `aggRows.ts` | 修改 | 增加 kind/missing/size 过滤与折叠函数 | +30 |
| `FileToolbar.vue` | 小改 | 聚合视图筛选/全选数据源接入 | +20 |
| `icons.ts` / `LnIcon.vue` | 小改 | 4~6 个新 SVG path（须注册） | +8 |
| `favorites.ts` / `collection.ts` | 小改 | 列表接口可选补 `missing/size`（**仅 Q3 拍板后**） | +6 |
| ~~`routes.go` / `entrymeta.go`~~ | ~~视情况~~ | **本方案不碰服务端**（Q2 已定不拆页、列表角标默认不做） | — |
| `FavFolderBar.vue` / `PlaceholderView.vue` | 删除 | 死代码清理 | −N |

**纯 UI 层**（风险低）：R01 文件封面、R06-09、R12、R13-23 全部。
**需动数据/store/API**：R02 列表页角标、R03-05 聚合数据源、R10 文件夹拼贴（仅请求编排，不改契约）。
**净行数**：约 **+300~+380 行**（原 Q2 路由方案是净减 160 行）——这是"四个范围保持在主界面"的真实代价。复杂度由 S6/M8/L9 变为 **S6/M9/L9**（新增批 0 前置一项 M），23 条需求本身的 S/M/L 不变。

---

## 8. 实现顺序与批次

**批 0（新前置，替代 Q2 路由收敛）**：组件化地基 + embedded 下钻替换。**这是没有路由红利后最关键的一步**——先做替换再做美化，否则美化全落在 4036 行文件里。按 [WEB_MODERNIZATION_PLAN.md](WEB_MODERNIZATION_PLAN.md) 波次 2 抽本方案所需组件（见 §12.3），完整拆分留到波次 2。验收 = 四 scope 深链、侧栏与 ScopeRail 双高亮、拖文件到收藏/回收站落点、下钻与返回、Ctrl+A。

1. **批 1（零服务端、可独立验收）**：R01/R10 文件级封面（依赖 thumbUrl 核验）→ R07/R08/R21/R23 → R02 详情页角标（依赖 `entries` 现成字段）。
2. **批 2**：R03/R04/R05（依赖聚合数据源改造，在 `AggScopeView` 内做，trash 与 `trashSel` 合并）→ R11 → R13（依赖 `viewer.list`）→ R14（依赖 R13）→ R15/R16/R17 → R18/R22。
3. **批 3（需权衡/外部依赖）**：R06、R09、R12、R19、R20（若显示时间**画面**需服务端截图，默认只做文字）、R10 文件夹拼贴。

**每批都跑同一套 scope 回归清单**（见 §12.5）；批 1 完成后即可看到"封面 + 去阴影 + 倍速修复 + 角标"的直观改善。

---

## 9. 组件化建议（避免 BrowseView 继续膨胀）

**收藏/合集（R01-R09）**：从 BrowseView 抽 `browse/AggScopeView.vue`（四 scope 共用外壳）、`browse/AggCard.vue`（封面+角标+更多，统一 `aggcard`/`favDrill`/`collDrill` 三处重复）、`browse/useAggSelection.ts`（多选 Set 替代单 `aggRow`，**须与 `trashSel` 合并或明确并存，否则回收站两套全选**）、`browse/useCover.ts`（`thumbUrl` 生成 + `IntersectionObserver` 懒加载 + `onerror` 回退）、`browse/AggFilterBar.vue`；与 W2a 的 `useSelection` / `BrowseToolbar` 对齐而非另起炉灶。详见 §12.3。

**播放器**：`PlayerModal` 的"更多菜单/帮助浮层"**不直接写进 914 行文件**——按 W2b 先抽 `lib/videoEngine.ts`（与 `audioEngine` 对称），再做 `player/PlayerMoreMenu.vue`、`player/ShortcutHelp.vue`；快捷键表抽 `lib/hotkeys.ts` 常量数组，同一份数据同时驱动 `onKey` 绑定与帮助浮层渲染（一次改造解决 R19 且消除 377-449 硬编码）；进度条独立为 `player/SeekBar.vue`。

---

## 10. 测试与验收

- **Vitest 纯函数**：`aggRows` 新增过滤/折叠；`useCover` 的 URL 生成与回退；`hotkeys` 键位映射；`SPEEDS` 统一后 `[`/`]` 边界夹取（**专门覆盖 0.5/3 边界**）。
- **@vue/test-utils**（项目目前 0 组件测试，W1b 要求引入）：`AggCard`（封面失败回退、选中边框无阴影）、`PlayerMoreMenu`（菜单互斥）、`ShortcutHelp`（键盘可达）、`SeekBar`（hover 状态）。
- **真机/浏览器手测**：R13 双指缩放/平移/滑动切图（Android Chrome，`{passive:false}` 且仅 `viewer.open` 绑定）、R14 胶片条、R15 幻灯片、R16 旋转、R18/R22 窄屏控制栏、R20 悬停预览、**六主题零漂移**、断点续播（本地+服务端取较新）。
- **回归重点**：scope 深链与双高亮、拖拽投放（`onFavDragStart` 1392-1399 与 ScopeRail 落点 MIME 不一致，见 §12.5）、Ctrl+A 与输入框冲突、双击下钻 vs 单击选中语义、ComboView embedded 与路由双模式、播放器续播/选集/字幕/PiP/全屏。
- **构建流程**：交付前 `npm run test` → `vue-tsc` → `npm run build:embed` → `go build`（AGENTS.md:74、WEB_MODERNIZATION_PLAN §3.3），**否则 `/ui/` 还是旧产物**。

---

## 11. 风险与硬约束

1. **巨型文件回归面**：R01-R09、R12 部分在 4036 行 `BrowseView.vue` 内改（模板 2220-2690、CSS 3738-3877、逻辑 339-460/1336-1420）；因用户拍板不拆页，风险靠 **embedded 下钻替换 + 四 scope 联动回归**降低（见第 12 章），净增约 +300~380 行。
2. **触摸事件冲突**：`wheel` 已 `e.preventDefault()`；`touch` 需 `{passive:false}` 且仅在 `viewer.open` 时绑定，避免与页面滚动冲突。
3. **封面请求放大**：文件夹拼贴需 `IntersectionObserver` 限流，禁用全量请求；单卡 4 张图 + `onerror` 回退。
4. **不改数据契约**：默认方案不新增服务端字段（列表页角标、EXIF 尺寸字段均列为待确认）；`collection.ts`/`favorites.ts` 契约保持。
5. **交互习惯**：R06 单击打开（Q1）、R18/R22 控件收纳与图标语义、R03 筛选入口出现——均需用户确认后再动。
6. **死代码清理**：`FavFolderBar.vue`、`PlaceholderView.vue` 零引用，可随本方案一并删除（与 W1d 对齐；注意 `FavFolderBar.vue:27` 读 `text/linnas-vpaths`，删除前先确认无隐含依赖）。

---

## 12. 二次修订：四范围常驻「我的文件」主界面（2026-12-06，用户拍板 Q2）

### 12.1 用户决策与现状

用户明确："我的收藏、我的合集、文件分享、回收站，都是希望在**我的文件**这个主界面来显示的。"—— Q2 由"待确认 + 架构师建议拆独立路由"改为**已拍板：四范围常驻 `/browse?scope=` 主界面，不拆独立路由页**。

现状核验（这项决策与现有实现一致，不是新需求）：
- `SideNav.vue:116-137` 的 `content` 组：`{ to:'/browse', label:'我的文件', scope:'' }` 为主项，四个 `child:true` 子项分别 `to:'/browse?scope=favorites|collections|shares|trash'`（130-134）；`isActiveItem()`(172-180) 靠 `item.scope` 与 `routeQuery().scope` 判高亮。
- `ScopeRail.vue:158-195` 同套四个 scope 按钮，收藏与回收站还是拖拽投放目标（`@drop="onDrop('favorites'|'trash')"`）。

### 12.2 作废与保留（相对初版）

| 章节 | 原内容 | 修订后 |
|---|---|---|
| §0 | Q2 作批 1 前置、净减 160 行 | embedded 下钻替换作批 0 前置，净增 +300~380 行 |
| §3.2 | 合集收敛到 `/combo` 独立路由 | 主界面内渲染 `<ComboView embedded>`；独立路由仅作深链兼容 |
| §5 Q2 | 待确认 + 推荐拆页 | 用户已拍板常驻主界面；技术动作转为 embedded 替换 |
| §7 | 删 favDrill/collDrill 改路由、服务端 +15 | 删下钻模板改 embedded ComboView；**不碰服务端** |
| §8 | 批 1 前置 = Q2 路由收敛 | 批 0 前置 = 组件化地基 + embedded 替换 |
| §9 | 4 个组件 | 新增 `AggScopeView`，共 5 个（见 §12.3） |
| §11 | Q2 收敛降风险 | embedded 替换 + 四 scope 联动回归 |
| 其余 | 全部保留 | thumbUrl 目录 404/文档 415、详情页 missing 现成列表页缺、ComboView 能力现成、EXIF 零依赖、倍速真 bug、Q1/Q3/Q4/Q5/Q6 |

### 12.3 核心解法：不拆页，但 BrowseView 不再膨胀

**判断**：BrowseView 的膨胀点不在 scope 切换本身——`aggScope`(340-343)、`loadAgg`(434-542)、`watch`(888-892) 合计不到 120 行且已抽 `aggRows.ts`——而在**下钻视图**：favDrill 模板(2399-2440)、collDrill 模板(2443-2558)、目录展开(629-640)、`openCollDrillEntry`(608-627) 约 250 行，是唯一成块可搬的逻辑。拆页时被搬去路由，现在搬去**已有的 embedded 组件**。

| 文件 | 职责 | 行数 |
|---|---|---|
| `features/browse/AggScopeView.vue`（新） | 四 scope 共性外壳：标题/计数、类型筛选、搜索、网格列表、多选工具栏、空态（复用 `aggRows.ts:34-45` 的 `AggScope`/`AGG_EMPTY`）；props `{scope,rows,loading,counts}`，emit `select/open/filter/mode` | ~180 |
| `features/browse/AggCard.vue`（新） | 封面+失效角标+更多菜单，收编 `aggcard`(2620)、`favDrill`(2407)、`collDrill`(2457) 三处重复 | ~80 |
| `features/browse/useCover.ts`（新） | `thumbUrl` + `IntersectionObserver` 限流 + `onerror` 回退（落实 Q4 被低估项） | ~60 |
| `features/browse/useAggSelection.ts`（新） | 多选 Set 替代单 `aggRow`(545-547)；须与 `trashSel`(838/883/2584) 合并或明确并存 | ~50 |
| `features/browse/AggFilterBar.vue`（新） | 类型筛选/搜索/排序/视图切换 | ~50 |
| `features/combo/ComboView.vue`（改） | embedded 已具备（28-38、149-155），补封面拼贴、批量移除失效项、空态 CTA | +30~50 |

**数据流**：`route.query.scope` → `aggScope`(340-343) → `watch`(888-892, immediate) → `loadAgg()`(434-542) 调 favoritesList/trashList/collectionsList/sharesList 归一为 `AggRow[]` → `aggSorted`(423) → `<AggScopeView>` → emit 回写 store/API。下钻：`openAggRow`(565-583) / `openFavFolder`(1371-1391) 设 drill ref → 渲染 embedded ComboView → `@back` 清 ref → `@changed` 调 `loadAgg()`+`scheduleCounts()`。

**必须留在 BrowseView**：`onRailSelect`(303-337) 与 ScopeRail drop 的桥接（ScopeRail.vue:97-102/168/190）；`aggScope`/`scopeActive`(261-266) 的路由派生与 `watch`(888-892)（搬走会丢 `route.query` 响应）；`openAggMedia`(549-562) 播放器编排；拖拽归类的 `onFavDragStart`(1393-1399)。

### 12.4 四个 scope 的一致性（用户特意点名分享/回收站）

- **能复用**：`aggRows.ts:34` 已定义统一 `AggScope` 联合类型、`:37-45` 四 scope 空态文案；`loadAgg` 归一为同一 `AggRow`（key/name/isDir/size/time/lib/path）。外壳（筛选/搜索/全选/空态/卡片栅格/选中边框/更多常显）可 100% 共用——但只能是"共用外壳 + scope 专属 slot"，不能做通吃组件。
- **不能复用**：卡片内容语义的数据契约不同——favorites/collections 只有 vpath/name/isDir/addedAt，无 missing/size/thumb；trash 有 size/trashedAt/libId/origPath；shares 有 url/expired/disabled/visits/downloads/remaining 等十余专属字段（loadAgg:502-532）。
- **必须同步美化**：封面/选中边框/更多常显三项同步，否则"两个新两个旧"更割裂。但**封面策略分流**：收藏/合集全开拼贴（Q4 限流）；**分享的 vpath 可能已失效、回收站的 origPath 可能已清空，只做状态色+图标回退，不强行拼贴**，避免 404 请求放大且视觉仍是空框。

### 12.5 scope 回归清单（每批必跑）

1. **深链**：直接访问并刷新 `?scope=favorites|collections|shares|trash`；`watch`(888-892) 必须留在 BrowseView。
2. **双高亮**：`SideNav.isActiveItem`(172-180) 与 `ScopeRail.isOn`(74-76) 是两套同源不同实现，切换后两处都要亮对。
3. **拖拽投放（新约束下被低估点）**：ScopeRail 收件只认 `application/x-linnaspro-vpaths`(82/85)，FileEntry(49) 与 BrowseView(1670) 有设；但 `onFavDragStart`(1397) 只设 `text/linnas-vpaths`——**从收藏聚合卡拖到左栏收藏/回收站落点会被 `hasInternalDrag` 拒绝**。原方案拆页时落点本就随下钻重写，现在必须保留并逐条回归。
4. **返回语义**：drill 靠 ref + "返回收藏夹/合集"按钮(2401/2445/2453)，不是 `router.back`；scope 切换用 `router.replace`(321/330/335) 不进历史栈——不要顺手改 push。
5. **Ctrl+A 与输入框**：Ctrl/Cmd+单击是 `toggleSelect`(1899-1902)；新增筛选/搜索框后冲突面扩大，全局全选须加输入框聚焦守卫。
6. **双击 vs 单击**：`onAggCardClick`(545) 只选中、`openAggRow`(565) 双击进入；若 Q1 改单击打开，favDrill/collDrill 触发时机同步调整。
7. **Q4 封面请求放大**：四 scope 同屏共用 AggCard，必须 `IntersectionObserver` 只加载视口内卡片，复用 ETag 缓存(media.go:176-179)。

---

## 13. 批 0 实施记录（2026-12-06）

**状态：已完成，QA ROUTE: NoOne。** 工程师实现 → QA 两轮验证（第 1 轮发现 P2 行为回归 → 工程师修复 → 第 2 轮通过）。

### 13.1 交付内容

| 文件 | 变更 | 说明 |
|---|---|---|
| `features/browse/AggScopeView.vue`（新） | +197 | 四 scope 共用外壳 + `#card`/`#head`/`#actions`/`#empty` 等 slot；首期只接入 collections 作样板 |
| `features/browse/AggCard.vue`（新） | +233 | 封面 + 失效角标 + 更多菜单；选中态 `border-color + outline` 零阴影；`@media(hover:none)` 更多常显 |
| `features/browse/useCover.ts`（新） | +117 | `thumbUrl` + IntersectionObserver 懒加载 + onerror 永久回退；目录/非图视频零请求；`collage` 为批 1 预留 |
| `features/browse/useAggSelection.ts`（新） | +65 | Set 多选 composable；与 `trashSel` **合并**（`trashSel = aggSel.selected`）避免回收站两套全选 |
| `features/browse/AggFilterBar.vue`（新） | +189 | 类型/搜索/排序/视图/全选；批 0 默认不渲染，留批 2 开启 |
| `BrowseView.vue` | −208（4036→3828） | 删 favDrill/collDrill/collDrillFolder 下钻模板，改页内 `<ComboView embedded>`；保留 scope 编排/路由 watch/拖拽桥接 |
| `ComboView.vue` | +160（496→656） | embedded 契约 + 目录栈页内展开（P2 修复）：`goDir()` 按 `props.embedded` 分支，主界面内保持 `scope` 不 push |
| `aggRows.ts` / `agg.ts` | +43 / 字段 | `AggRowLike` 加 `kind?/missing?/path?`；新增 `aggRowKind/filterAggRows/collapseMissing` 纯函数 |
| `e2e/combo.spec.ts` | 测试 | 3 例陈旧用例单击→双击（对齐 Q1）；新增 1 例 P2 回归（页内展开 + scope/高亮保持） |
| 测试 | +8~ | `useAggSelection.test.ts`、`useCover.test.ts`、`aggRows.test.ts` 增例 |

### 13.2 验证结果

- 单测：**48 文件 / 342 用例全绿**（两轮一致）；`vue-tsc -b` 对批 0 文件零错误；`vite build` 通过。
- e2e（aggregate + combo）：第 1 轮 22 pass/8 fail → 第 2 轮 **26 pass/5 fail**；5 个剩余失败经 `git worktree` 对比确认为 HEAD 基线存量（陈旧选择器），批 0 零回归。
- P2 修复证据：新增 e2e 实证——`scope=collections` 双击合集点目录后 URL 仍含 `scope=collections`、`scope-collections` 高亮不丢、可逐级 `dirUp/dirRoot` 进出。

### 13.3 行为变化（已确认保留）

- `onFavDragStart` 除旧 MIME 外补写 `application/x-linnaspro-vpaths`，修复收藏卡拖到左栏收藏/回收站被 `hasInternalDrag` 拒绝的既有问题（保留旧 MIME 向后兼容）。
- Q1 落地：双击下钻不变，收藏夹卡片加显式「打开」按钮（`data-testid="favfolder-open"`）兜底触屏。

### 13.4 遗留 / 下批

- **批 2 待迁移**：其余三 scope（favorites/shares/trash）仍用 BrowseView 旧模板，待批 2 逐个迁到 AggScopeView 后删除 `.aggcard` 旧样式副本。
- **P3 类型隐患**：`AggFilterBar.FilterKind` 窄于 `aggRows.AggFilterKind`（后者含 folder/archive/other），经 `string` 中转未触发 vue-tsc，批 2 接筛选时统一。
- **Ctrl+A 守卫**：批 0 的 AggFilterBar 未渲染，搜索框与全局全选冲突面尚未出现，批 2 实机验证。
- **并发说明**：验证期间工作区有另一条 Vault 工作流并发编辑 `VaultView.vue`，导致当时全量 `vue-tsc` 报 60 错误、`vite build` 失败——**全部且仅有 VaultView.vue**，批 0 文件零错误；非本批问题，提交前须等该工作流落定。

### 13.5 提交与批 1 启动（2026-12-06）

- **批 0 已单独提交**：`96b1285e feat(web): 四界面 UX 优化批 0 - 组件化地基 + embedded 下钻替换`。提交前确认全量 `vue-tsc -b` 零错误（Vault 工作流已落定），精确暂存 14 个文件（7 新 + 7 改），未夹带并发工作流的版本文档 / server / server/ui/dist 产物。
- **批 1 已启动**（用户拍板范围）：R01/R10 文件级真实封面 → R07/R08 去阴影与触屏常显 → R21 倍速 bug 修复（抽纯函数 + 单测）→ R02 详情角标 + **Q3 授权的服务端列表补 `missing`/`size`**（favorites.go / collections.go，走 Resolve + os.Stat，omitempty 向后兼容）。批 3 的 seek 截图接口与文件夹拼贴仍不做。
- **红线**：工程师不得碰 `server/ui/dist/`（另一路 build:embed 在改）、不得碰其他并发文件；UI 产物由主理人最后统一 `npm run build:embed` → `go build` 生成。

### 13.6 批 1 完成与提交（2026-12-06）

- **批 1 已提交**：`53c0feb2 feat(web+server): 四界面 UX 优化批 1 - 真实封面/去阴影/倍速修复/失效角标`。精确暂存 16 文件（2 新 + 10 改 + 2 删 + 文档），未夹带并发改动。
- **实现要点**：新增 `playerRate.ts`（SPEEDS/stepRate/clampRate 单一数据源，修复 `[/]` 产出菜单外倍速的真 bug）；AggCard 启用真实缩略图 + 失效角标/灰阶（合集用 `missingCount` 不整卡灰阶）；favorites 散落条目迁入 AggScopeView；服务端 `favoriteItemView`/`collectionEntryView` 用 `listItemMeta()`（走 entryMeta→Resolve+os.Stat）在 GET 列表补 `missing/size`，落盘与写操作响应不变；清空两个死组件。
- **验证**：web 49 文件 / 350 单测全绿、vue-tsc 零错误、vite build 通过；go build + `go test ./... -count=1` 全绿（含 4 个新增/补充契约用例）；QA 独立验证 ROUTE: NoOne，补了 2 个「写操作响应不暴露 view 字段」契约断言。
- **遗留（非本批）**：`MusicView.vue` 顶栏仍有 3 个循环 emoji（不在批 1 允许文件清单）；列表 enrich 每条目一次 `os.Stat`（5000 上限内为本地 syscall，如变慢可加短 TTL 缓存）；批 3 的 seek 截图接口与文件夹拼贴仍未做。
- **UI 产物**：批 1 未产出 `server/ui/dist`，线上实例（52780）仍是旧 UI；需在所有并发工作流落定后统一 `npm run build:embed` → `go build` → 重启验证。

### 13.7 批 2 启动（2026-12-06）

用户指令「继续批 2」。本批是最大一批，分三组独立验收：
- **A 组 · 聚合 scope**：shares/trash 迁入 `AggScopeView + #card slot`（favorites/collections 已在批 1 迁入），迁完删除 BrowseView 旧 `.aggcard`/`.sharecard`/`.trash` 模板与 CSS 副本；开启聚合筛选/搜索/批量（R03/R04/R05，复用 `favFoldersAdd(id, vpaths)` + `favoritesRemove` + `filterAggRows` + 已与 trashSel 合并的 `useAggSelection`）；修复 `AggFilterBar.FilterKind` 与 `aggRows.AggFilterKind` 的类型漂移（P3）；Ctrl+A 输入框守卫实机验证。
- **B 组 · 图片播放器**（R13-R17）：touch 手势（双指缩放以中点为锚/单指平移/滑动切图，`{passive:false}`）、`thumbUrl` 胶片条 + 当前项 scrollIntoView、3s 幻灯片、旋转 + 适应窗口、指针中心缩放、EXIF 信息三段 + 窄屏适配。
- **C 组 · 视频播放器**（R18/R22）：底栏主行只留播放/进度/音量，其余收进更多（倍速/字幕保留一级，Q5）；`rateOpen`/`epOpen` 收敛为 `menuOpen` 状态机保证浮层互斥；字幕 icon 改 cc + 全轨道选择菜单；≤720px 适配。
- **红线**：不碰 `server/ui/dist/`（另一路 build:embed 在改）、不碰服务端与其他并发文件、不引新依赖、扁平无阴影、四 scope 行为 1:1。

### 13.8 批 2 完成与提交（2026-12-06）

- 三组全部落地，共 8 新文件（ShareCard/TrashRow/aggBatch/imageGestures/playerMenu + 3 个单测）+ 7 修改文件：
  - **A 聚合**：shares/trash 迁入 AggScopeView，旧模板/CSS 副本删净；筛选/搜索/批量（R03/R04/R05）接入，FilterKind 类型漂移消除；R05 复用 FavFolderPickModal + favoritesRemove。
  - **B 图片**（R13-R17）：触摸三手势（以中点为锚缩放/平移/滑动切图）、thumbUrl 胶片条 + scrollIntoView、3s 幻灯片、旋转/适应窗口、EXIF 信息三段 + 窄屏。
  - **C 视频**（R18/R22）：`menuOpen` 浮层互斥状态机、底栏分层（倍速/字幕保留一级）、字幕 cc + 全轨道菜单、≤720px 适配。
- **P0 回归与修复（重要教训）**：QA e2e 抓到四 scope 卡片全空白——`aggSel` 是 composable 返回的普通对象，其 `.selected` 是嵌套 Ref，Vue 模板**不会对普通对象的嵌套 ref 自动解包**，4 处 `:selected="aggSel.selected"` 传入 Ref 导致 AggScopeView 调 `.has()` 抛错。改用顶层 ref `trashSel` 后修复，e2e 3/15 → 18/18。**单测（365 例）与 vue-tsc 均无法捕获此模板层运行时错误，e2e 是关键防线**——后续涉及模板传参（尤其 composable 返回值）的改动必须跑 e2e。
- **验证**：web 52 文件 / 365 单测全绿、vue-tsc 零错误、vite build 通过；e2e aggregate 18/18；QA 两轮验证，第 1 轮 ROUTE: Engineer（P0），修复后第 2 轮 ROUTE: NoOne。
- **QA 自修**：`web/e2e/aggregate.spec.ts` 陈旧选择器 `.agg__grid` → `.agscope__grid`（批 1 起陈旧，测试代码 ROUTE: QA）。
- **遗留**：真机触摸三手势/幻灯片/旋转/窄屏需手工验收（无浏览器手势单测）；UI 产物仍未更新（server/ui/dist 由主理人统一 build:embed → go build）。

### 13.9 批 3 完成、版本升级与构建落地（2026-12-06）

批 3（收尾批）三块全部落地，QA 验证后统一升版与构建：
- **R20 悬停预览**：服务端新增 `GET /api/video/frame?vpath=&t=&w=`（复用 ffmpeg `-ss` 前置快搜 + thumb 缓存/ETag 链路，缓存键含 t 隔离时间点，无 ffmpeg 503、失败短缓存 5 分钟）；前端 `seekPreview.ts` 纯函数 + PlayerModal 150ms 防抖 tooltip + 请求序号防旧帧覆盖，失败静默降级为时间文字。
- **R10 文件夹拼贴**：`useCover` 纳入文件夹子项拼贴（2×2 grid），IntersectionObserver 视口内懒加载 + 模块级 `loadedFolders` Set 一次性加载；合集用现有 `collEntries` 零额外 ls，分享/回收站仍零请求。
- **R23**：MusicView 三态 emoji 改 `repeat`/`repeat-1`/`shuffle` SVG。
- 改动：服务端 `media.go`/`routes.go`/`api.go`（白名单）+ `video_frame_test.go`；前端 `seekPreview.ts`+test、`files.ts`、`PlayerModal.vue`、`useCover.ts`+test、`AggCard.vue`、`MusicView.vue`。
- **版本升级（用户拍板）**：Web 2.4.0 → **2.5.0**；服务端原计划 1.18.27 → 1.18.28，但期间并发工作流已先提交服务端 **1.18.29**（`75a2f026` 保险箱导入查重修复），故本批文档统一对齐到 **1.18.29**。Android 本批无改动不升（1.9.90）。已同步 README / PLAN / CHANGELOG / RELEASING / AGENTS / ARCHITECTURE / DEVELOPMENT_STATUS / web/README 的版本声明。
- **构建落地**：`npm run build:embed` → `go build` → 重启 52780 实例 → curl 验证新 UI 生效。
