# LinNasPro Android「高级感」UI 评审与优化方案

> 评审对象：`android-ui-redesign` 分支（worktree `E:/project/LinNasPro/.agents/worktrees/android-ui-redesign`），Android 1.9.68 / versionCode 170。
> 评审日期：2026-12-05。范围：**样式 / 布局 / 实际操作体验**；对照 `DESIGN.md`、`web-redesign/05-android-设计稿/LinNasPro-android-design-v6.html`、`docs/WEB_PREMIUM_PLAN.md`。
> 状态：方案阶段（未改代码）。所有改动按层独立落地、独立验收。

---

## 0. 结论先行

Android 端**已经不是「简陋」**：10 套主题、54 个 Compose 文件、首页 Hero 卡（渐变 + 柔光 + 内描边 + 22sp 数字）已经具备质感雏形，底栏胶囊还有高度回归测试。

但距离用户要的「高级感」，当前有 5 个真实缺口：

| # | 缺口 | 一句话 |
|---|---|---|
| 1 | **主题承诺被硬编码色打破** | 切到墨绿/琥珀主题，首页宫格仍是蓝紫橙，"10 套主题"名不副实 |
| 2 | **设计语言分裂** | `DESIGN.md` 规定扁平无阴影，v6 稿用柔光/内高光/玻璃，代码两种混用——Hero 用力过猛、二级页只剩描边 |
| 3 | **字阶与圆角失控** | Compose 里 22 种裸 sp、20 种圆角；底栏标签仅 10sp，二级页正文 11.5~13.5sp，没有视觉锚点 |
| 4 | **动效绕过总闸** | `UiMotion` 只守住了 3 个 Activity，Compose 侧 12 处动画硬编码 tween，系统「移除动画」失效 |
| 5 | **截图基线过期** | `docs/screenshots/` 最新只到 v1.7；1.9.x 大量 UI 改动无实机图，评审只能以代码为准 |

**核心判断**：不是重做，而是**把已经存在的质感语言收敛成一套，并覆盖到全部页面**。

---

## 1. 现有资产（做得好的，必须保留）

| 资产 | 证据 |
|---|---|
| 语义 token 体系 | `attrs.xml` 11 个 attr、`colors.xml` 10 套主题、`design/tokens.json` 单一来源 + `gen-tokens.mjs` |
| 首页 Hero 卡 | `HomeScreen.kt:132-300`：16dp 主色光晕阴影 + 双色渐变 + 3 层柔光/压暗 + 1dp 内描边 + 22sp 容量数字 |
| 底栏胶囊 | `AppBottomBar.kt:47-107`：5 Tab、12% 主色选中态、180ms 颜色过渡、`heightIn(62,84dp)` + 回归测试防撑满 |
| 无障碍 | 大字号 / 触控 / TalkBack 已落实（v1.9.60），触觉统一走 `Haptics`（文件行长按/多选、传输页多选共 7 处） |
| 页面切换动效 | `MainActivity.kt:388-409`：200ms fade + 12dp 上移，且经 `UiMotion.enabled` 判定 |
| 半个「材质卡」语言 | `SubScreen.kt:81-103`：渐变底 + 1dp 描边 + 12% 主色图标砖，二级页已统一 |

---

## 2. 评审发现（样式 / 布局 / 操作体验，带代码证据）

### 2.1 样式 Style

| # | 问题 | 代码证据 | 后果 |
|---|---|---|---|
| S1 | **主题色硬编码** | `HomeScreen.kt:322-326` 宫格 16 个固定色；`:457-458` 蓝→紫、橙→橙红渐变；`MeScreen.kt:247` `primary` lerp 到 `#8B5CF6`；`ServerConnectScreen.kt:90` `primary`→`#8B5CF6`；`DirPicker.kt:371`/`TrashScreen.kt:516` 固定 `#41A98C`；`SearchScreen.kt:131`/`FilesList.kt:537` 固定 `#F2C879` | 换主题后紫蓝残留，与 Web 方案发现的问题同款；10 主题视觉承诺打折 |
| S2 | **字阶离散** | `ui/` 中 22 种裸 sp：`8/9.5/10/10.5/11/11.5/12/12.5/13/13.5/14/14.5/15/15.5/16/17/18/19/20/21/22`；`AppBottomBar.kt:97` 10sp、`SubScreen.kt:172/179` 13.5/11.5sp、`HomeScreen.kt:339` 11sp | 信息"缩"在一起，首屏缺主次；小字长文阅读疲劳 |
| S3 | **圆角离散** | `ui/` 中 20 种 `RoundedCornerShape`：2/3/4/5/6/7/8/9/10/11/12/13/14/15/16/18/20/22/999dp | 同一屏内外圆角不一致，系统感被稀释 |
| S4 | **设计语言分裂** | `DESIGN.md:95-96` 要求 `cardElevation=0` 无投影；v6 稿大量 `inset 0 1px` 内高光、柔光阴影、16px blur；代码里 `HeroCard` 16dp 阴影 + 三层叠光，`SubCard` 仅 1dp 描边，`activity_main.xml:189` 右栏 16dp 圆角而 Compose 18dp | 局部很用力、整体仍平；不是统一的高级，是"两块布拼在一起" |
| S5 | **动效绕过总闸** | `UiMotion`（`Haptics.kt:36-50`）在 `ui/` 引用数 **0**；但 `animate*AsState` 9 处、`PlayerRoot.kt:185/301/315` 3 处 `fadeIn/slideIn(tween)` 硬编码；底栏 `:76-80` 默认 tween | 开发者选项关动画后 Compose 仍播过渡，违反 DESIGN.md §1.6 硬约束 |
| S6 | **文档漂移** | `DESIGN.md:72` `radius_lg=16dp` vs `dimens.xml:19` 18dp；`v6-实现方案.md:318-325` 进度表停在 Stage 0 完成，而 1.9.x 已交付播放器/保险箱/15+ 屏重绘 | 后续 AI 按旧文档执行会返工 |

### 2.2 布局 Layout

| # | 问题 | 代码证据 | 后果 |
|---|---|---|---|
| L1 | **首页焦点被稀释** | `HomeScreen.kt:307-350`：8 宫格 4 列 × 76dp、11sp 标签、46dp 彩色渐变图标砖 + 16 种高饱和色 | 与 Hero 的主色光晕争夺注意力；首屏一上来"花"而不是"稳" |
| L2 | **没有 display 级字阶** | 全 App 最大字号 22sp（Hero 数字、文件页标题），二级页标题 17sp、分区 12sp | 标题与正文只差 3~5sp，首屏 3 秒看不出重点 |
| L3 | **文件页纵向节奏不规则** | `FilesHeaderBar`（`FilesHeader.kt:116-220`）：标题 22sp + 11.5sp 副标题（`padding 2/10dp`）、工具行 `2/8dp`、搜索入口另起一行 | 段落间距 2/8/10dp 混用，缺统一"组—块—项"节奏 |
| L4 | **卡片语言不统一** | `HomeCard` 18dp + 渐变无描边、`SubCard` 18dp + 渐变 + 描边、`activity_main.xml:179-198` 右栏 16dp + 描边、文件行 12dp | 同样是"卡"，四种规格，视觉不整齐 |
| L5 | **二级页密度偏紧** | `SubColumn` 16dp 页边距 + 8dp 卡间距，`SubRow` 标题 13.5sp / 副标题 11.5sp、行高仅 44dp | 与 Web Premium 采用的"页面 32 > 卡片 20 > 项 8"节奏相比偏挤 |

### 2.3 实际操作体验 Interaction

| # | 问题 | 代码证据 | 后果 / 建议 |
|---|---|---|---|
| I1 | **底栏标签偏小、选中态偏淡** | `AppBottomBar.kt:92-103`：标签 10sp / 图标 21dp、选中胶囊 `primary.copy(alpha=.12f)` | Material 导航标签建议 ≥12sp；建议标签 11~12sp、胶囊 16% + 2dp 主色底指示，保持 62~84dp 高度上限 |
| I2 | **普通点击缺"确认感"** | `Haptics` 只在长按/多选 7 处调用；普通按钮/开关/Tab 无触觉 | DESIGN.md 明确"普通点击不震动"——**不要加震动**，改用视觉按压反馈（按下缩放/颜色加深）补偿 |
| I3 | **搜索是"入口"不是输入框** | `FilesHeader.kt:214-219` 搜索改为跳转独立 Search 页；`activity_main.xml:13-100` 的顶栏已 `GONE`（`MainActivity.kt:226`） | 行为正确但需视觉明确：放大镜 + "搜索文件或内容" + 右箭头，避免用户以为能直接输入 |
| I4 | **长文件名截断无引导** | `FilesList.kt:422-428` 15sp 单行 ellipsize；旧截图大量 UUID 文件名只能看到前 1/3 | 保留单行（密度），但点 `ic_more` 进详情应作为明确出口；详情页已存在，需入口可发现 |
| I5 | **页面转场不统一** | `MainActivity.kt` 有 200ms fade+12dp 上移且守 UiMotion；Compose 内部面板（选集/更多/底栏）独立 tween 不守 | 手感"一半顺一半硬"；统一到同一套时长/曲线/总闸 |
| I6 | **基线缺失无法回归** | `docs/screenshots/` 最新 v17-01~04（约 1.7），1.9.x 改动无新图 | 本轮优化前后必须用真机截图重建基线，否则"高级感"无法验收 |

---

## 3. 优化方案：Android 高级感的五个来源

与 Web 方案同语言：**层次 / 焦点 / 节奏 / 手感 / 动势**。但落点遵循 Android 硬约束（语义 attr、不写死色值、不删 `android:id`、不动并存标识）。

### A0 · 设计系统底座（P0）

| 改动 | 具体做法 |
|---|---|
| 新增 Compose token 产物 | 在 `design/tokens.json` 增加 `typography` / `radius` / `accent` 语义层；扩展 `scripts/gen-tokens.mjs` 生成 `ui/compose/LnTokens.kt`（**生成文件，勿手改**），CI diff 校验 |
| 字阶收敛为 8 档 | 11 / 12 / 13 / 14 / 15 / 17 / 20 / **28**(display) sp；字重只用 400/500/600/700；底栏标签 ≥11sp |
| 圆角收敛为 5 档 | 8 / 12 / 16 / 20 / 999dp；把 `DESIGN.md` 的 `radius_lg=16` 改为 18 对齐代码（避免大规模改码） |
| 主题色归一 | 删除 `HomeScreen.kt` 16 色 palette、各处 `Color(0xFF8B5CF6/4F6EF7/F97316/41A98C/F2C879)`；改为 `tokens.json` 每主题生成 8 个 `accent_1..8`（由 primary 同源派生），或统一用 `lin.primary` + alpha 阶梯 |
| 统一深度语言 | 确立 **"克制的材质"**：深色主题用 `inset 0 1px` 内高光 + 描边提亮（**不加外阴影**，符合 DESIGN.md）；浅色主题允许 `0 1px 2px / 0 4px 12px` 两级极淡阴影；Hero / 玻璃面板是唯一允许主色光晕的例外 |
| 动效总闸 | 新增 `LocalMotionEnabled` + `LnAnim` 帮助函数，所有 `animate*AsState` / `AnimatedVisibility` 经 `UiMotion` 判定；关闭动画时直接给终态 |

### A1 · 首页与「我的」（P0，感知最强）

- Hero 卡保留结构，greeting 19→22sp、容量 22→24sp，把 display 28sp 留给"服务器名"或"总容量"其中一个唯一主角。
- 8 宫格从"16 种高饱和彩色块"改为**主题同源 accent**（每主题一套、饱和度降 15%、统一 46dp 图标砖），或收敛为单主色 + 12% 底；保留 4 列但标签 11→12sp。
- 分区标题 13.5→14sp SemiBold；卡片间距 8→12dp；"继续观看"补 4:3 缩略图 + 底部渐变 scrim（当前 `ThinBar` 4dp 太弱，撑不起内容）。
- `MeScreen` profile 卡把紫渐变改成 primary 同源；存储条同理；三枚 chip 保留但统一 11.5sp。

### A2 · 全局壳与导航（P0）

- 底栏标签 10→11.5sp、图标 21→22dp、选中胶囊 12%→16% 主色 + 2dp 底部指示条；**保持 62~84dp 高度与现有回归测试**。
- `ScreenTopBar`（`LinNasComponents.kt:92-118`）标题 17→20sp，"返回"文字改为 44dp 返回箭头图标（`HeaderIconButton` 已有样式）。
- 文件页工具行按屏宽自适应：≥360dp 单行；<360dp 把"全库/排序"收进 `ic_more`，避免旧截图那种两排堆叠。
- 搜索入口明确为按钮形态（放大镜 + 提示 + 右箭头），点击进独立搜索页。

### A3 · 基础组件（P1）

- `SubCard` 增加"内高光"层（`lerp(surface, white, .04f)` 顶部 1dp），与 Hero 材质语言统一；仍无外阴影。
- `SubRow` 标题 13.5→14sp、副标题 11.5→12sp、最小行高 44→48dp（触控目标不降级）。
- `SubAction` 加按压态：`graphicsLayer(scaleX/scaleY=.98f)` + 颜色加深，150ms ease-out；**不加触觉**。
- `EmptyState` 从"灰色圆占位"升级为"矢量插画 + 一句主行动按钮"，媒体/搜索/传输空态接入。

### A4 · 页面亮点（P1）

- **媒体页**：缩略图统一 4:3（消除黑边），缺图用类型插画而非 `lSurfaceHigh` 空块；长按浮出操作层。
- **传输页**：状态文案拆"一行摘要 + 可展开详情"；渐变任务行与分源着色保留（已是全 App 第二有质感区域）。
- **播放器 / 保险箱**：执行 `v6-实现方案.md` 未完成的 Stage 2/3 —— 竖屏"更多"聚合面板、选集搜索、保险箱顶栏四入口 + 底部操作条。
- **二级页**：统一 `SubColumn` 节奏（页面 16dp 边距 > 卡片 12dp 间距 > 项 8dp），长列表确认 `list_bottom_pad` 生效不被底栏遮挡。

### A5 · 动效与手感（P2）

| 动效 | 参数 |
|---|---|
| 页面入场 | fade + 8dp 上移，200ms `DecelerateInterpolator`（沿用 `MainActivity.kt` 现有曲线） |
| 列表交错 | 每项 +30ms，上限 300ms |
| 数字滚动 | count-up 400ms，仅首页 KPI 与统计数字 |
| toast / 面板 | 底部滑入 200ms，所有过渡经 `UiMotion` |
| 微交互 | 收藏星标弹跳、开关颜色过渡、Tab 胶囊位移；普通点击只用视觉反馈 |

---

## 4. 实施批次与验收

| 批次 | 范围 | 验收 |
|---|---|---|
| **A（P0）** | A0 + A1 + A2 | 10 主题 × 手机/平板抽样截图；`gradlew :app:testDebugUnitTest`；底栏高度回归测试；`gen-tokens.mjs` 后 `git diff` 为空 |
| **B（P1）** | A3 + A4 | 逐页截图对比；重点首页 Hero、媒体网格、二级页密度；TalkBack / 1.3× 字号不裁切 |
| **C（P2）** | A5 动效 | 录屏核对；系统动画缩放关闭时所有 Compose 动画直接到终态 |

每批完成后按 AGENTS.md 硬约束：**递增 `versionCode` → `release.ps1 -AndroidOnly` → 产出可检查更新的 APK**。
本轮必须同时**更新 `docs/screenshots/` 基线**（现有最新 v1.7，已无法代表 1.9.68）。

---

## 5. 风险控制

1. `colors.xml` / `LinNasComposeTheme.kt` / `tokens.css` 都是 `gen-tokens.mjs` 生成物——**只改 `design/tokens.json`**，CI 会校验 diff。
2. 不删、不改既有 `@style` / `attr` 名称；`android:id` 集合不变（Kotlin `findViewById` 依赖）。
3. 触控目标不降级：44dp 是底线，字号放大不能压缩命中区。
4. 不动 `ic_launcher*`、端口、mDNS 类型、发现魔数、数据目录（与上游 LinNAS 并存硬约束）。
5. 无障碍：所有新动画经 `UiMotion`；减少动态效果生效时画面立即到终态。
6. 文档同步：`v6-实现方案.md` §6 进度表需按真实提交回填；`DESIGN.md` 修正 `radius_lg` 漂移。

---

## 6. 待确认

1. 先做 A0 底座（一次收敛全局），还是先做 A1 首页快速出效果？
2. 8 宫格彩色：保留彩色但改为**主题同源 accent**，还是收敛为单主色 + alpha 阶梯？
3. 深度语言：是否允许深色主题加入极淡内高光（偏离"绝对扁平"，但更接近 v6 稿的高级感）？
4. 底栏标签 10→11.5sp 是否接受（高度仍在 84dp 上限内）？
