# LinNasPro 界面布局与设计评估（Android vs Web）

> 评估日期：2026-11-30　评估范围：`android/`（Kotlin + XML + Compose 试点）与 `web/`（Vue 3 + Vite）
> 结论先行：**Web 端整体已接近成品水平；Android 端「设计系统完备，但执行细节粗糙、观感平平」，是本次美化的主战场。**

---

## 1. 评估维度与方法

按 6 个维度逐项评估，对照项目自有的 `DESIGN.md` 设计系统（语义 token / 间距 4dp 节奏 / 圆角 / 字号 / 扁平无阴影），
并以真实截图（`shots/`）+ 源码结构为证据，不打分、只给「达成 / 部分达成 / 缺失」与具体问题。

| 维度 | Web（Vue3） | Android（Kotlin/XML） |
|---|---|---|
| 设计 token 统一 | ✅ 完整（`tokens.css` 与 Android 同源） | ✅ 完整（`dimens.xml`/`attrs.xml`/`colors.xml`） |
| 视觉层级与节奏 | ✅ 好 | ⚠️ 一般 |
| 组件一致性 | ✅ 好 | ⚠️ 部分 |
| 排版与字号 | ✅ 好 | ⚠️ 一般 |
| 色彩与主题 | ✅ 好 | ⚠️ 一般（深色 OK，浅色偏平） |
| 动效与反馈 | ✅ 基本达标 | ⚠️ 偏弱 |

---

## 2. Web 端评估

### 2.1 做得好的地方
- **设计 token 完整且与 Android 同源**：`web/src/styles/tokens.css` 的 `--fs-*` / `--sp-*` / `--radius-*` / `--header-h` / `--btn-h`
  与 Android `dimens.xml` 逐项对应，色值逐字取自 `colors.xml` 六主题，跨端一致性极好。
- **组件库齐整**：`LnCard / LnBtn / LnChip / LnInput / LnSelect / LnModal / LnEmptyState / LnPagination` 等一整套，职责单一、样式收敛。
- **布局骨架专业**：`AppLayout`（顶栏 + 常驻侧栏 + 移动端抽屉）+ `TopBar` + `SideNav`，桌面端 236px 侧栏、主区自适应，无死区。
- **页面质量高**：总览（hero 氛围区 + 环形容量仪表 + 8 KPI + 12 列栅格 + sparkline）、存储空间（分页 + 大文件列表 + 磁盘健康进度条）
  层级清晰、信息密度合理、视觉节奏统一（见 `shots/v1.8.1-storage-health.png` 与 `shots/v1.8.5-mobile-sidebar.png`）。
- **细节到位**：`:focus-visible` 主题色描边、细滚动条、`prefers-reduced-motion` 适配、`color-mix` 语义色派生、动效 150–250ms ease-out。

### 2.2 可再打磨的点（次要）
1. **浅色主题下卡片投影缺失导致层次偏平**：`LnCard` 用「surface 底 + 1px outline 描边」无投影，符合 DESIGN.md「扁平」约定，但浅色下
   大面积纯白卡对纯白页面背景（`--l-surface:#FFF` on `--l-ink:#F4F6FA`）区分度偏低，可加极淡的 `box-shadow` 或加深 outline 一档。
2. **侧栏分组过多、导航项 20+**：分组标签（存储库/媒体/存储/设备与网络/分享与管理）间距偏大，长列表滚动时视觉略散，
   可微调分组间距与当前项高亮（左侧橙色竖条）强度。
3. **部分图标为 emoji 或线性混用**：`LnIcon` 图标集较统一，但个别视图（如「手机连接 / 远程访问」卡片）的图标风格与侧栏不完全一致。
4. **hero 区装饰（径向渐变 + 点阵）**：有辨识度，但与「扁平、克制」的整体语言略冲突，可评估是否保留。

**结论**：Web 端无需大改，属于「微调」级别。建议仅做 1–2 项（浅色卡片对比、侧栏节奏），其余保持。

---

## 3. Android 端评估

### 3.1 做得好的地方
- **设计系统完备**：`dimens.xml`（间距 4dp 节奏 / 圆角 / 字号 / 组件尺寸）、`attrs.xml`（11 个语义 attr）、`colors.xml`（6 主题）、
  `styles.xml`（`TextDisplay→TextOverline` 排版阶梯、`CardContainer/BtnPrimary/BtnTonal/IconCircle`）、`bg_*` 全套矢量 drawable。
- **主题体系成熟**：6 套主题（墨蓝/墨绿/琥珀 深色 + 青瓷/云白/暖沙 浅色），`ThemeStore` 运行时切换，`windowLightStatusBar` 正确适配，
  状态栏/导航栏颜色与主题同步（`themes.xml`）。
- **页面骨架统一**：`activity_main.xml`（顶栏 + 面包屑 + 排序/视图切换 + 搜索 + 列表/网格 + FAB）与 `item_file / item_server / item_media`
  行卡遵循 DESIGN.md 第 4 节骨架。
- **Compose 试点**：`WolActivity` + `LinNasTheme/LinNasComposeTheme` 与 XML 同源，方向正确。
- **扁平无阴影 + 涟漪按压**：`bg_card`（surface + radius_lg + 1px outline）+ `bg_ripple`，符合约定。

### 3.2 存在的问题（按严重度排序，均从截图与源码核对）

**A. 主页信息密度与留白失衡（最关键）**
- 顶栏「LinNasPro」大标题 + 连接胶囊 + 刷新/更多按钮挤在一条，下方紧贴面包屑与「全库/名称」行，缺少区块间隔，
  首屏显得「堆叠、局促」（见 `shots/theme-4screens.png` 第 1 屏）。
- 列表行高 `row_min_height=64dp` + 每行 `bg_card` + 底部 `space_2`，行与行之间只有 8dp，卡片视觉连续感弱、像「一排排按钮」而非内容列表。

**B. 媒体网格卡片观感粗糙（最直观）**
- `item_media.xml`：封面固定 128dp + 方形 2 列，**封面缺图时露出整块 `lSurfaceHigh` 灰底 + 中央一个 18dp 小播放图标**，
  大量留白、视觉空洞（见 `shots/redesign-4screens.png` 第 2 屏：每张卡一大片灰 + 居中小三角）。
- 卡片圆角 `radius_md`(12dp) + 无内边距贴边 + 标题仅 13sp，信息层级弱；卡片间距 `space_2`(8dp) 偏挤。
- 网格用 `GridLayoutManager(this, 2)` 固定 2 列，窄屏/宽屏不响应式，大屏手机（>400dp）卡片过宽。

**C. 主题切换后浅色主题对比不足**
- 浅色（云白/暖沙）下 `bg_card` 用 `lSurface`(纯白) + `lOutline`(极浅) 描边，**卡片与页面底色几乎同色**，层次消失（可对照
  `v1.8.5-mobile-sidebar.png` 侧栏背景与卡片的微弱区分）。

**D. 图标与品牌点缀不统一**
- 主页文件行图标用 `lPrimary` 统一蓝色调，但服务器行用 `@color/mint`、连接点用 `@color/amber`，品牌色分散（mint/amber 是点缀色，
  不应承担语义表达）；文件夹图标（`ic_folder`）为填充式、文件图标为线性，风格混搭。

**E. 顶栏/操作区元素不对齐**
- `activity_main.xml` 顶栏用 `paddingStart=20dp`、`paddingEnd=8dp`（非 4dp 节奏），与正文 `card_padding=16dp` 不对齐；
  刷新/更多按钮 40dp + 内边距，触达目标 40dp < `touch_target=44dp`。

**F. 动效与反馈单一**
- 按压用系统 `ripple`，但无过渡（无 elevation/scale 反馈）、无页面切换动画、无列表项进入动效，交互「硬切」。
  DESIGN.md 建议 150–250ms ease-out，实际几乎未应用。

### 3.3 严重度汇总

| 问题 | 严重度 | 影响面 |
|---|---|---|
| A 主页留白/节奏失衡 | 🔴 高 | 首屏（文件页） |
| B 媒体网格卡空洞 | 🔴 高 | 媒体库网格 |
| C 浅色主题对比不足 | 🟠 中 | 全部浅色主题 |
| D 图标/品牌色分散 | 🟠 中 | 文件行、服务器行 |
| E 顶栏不对齐/触达不足 | 🟡 低 | 全局顶栏 |
| F 动效单一 | 🟡 低 | 全局交互 |

**结论**：Android 端**设计系统是对的，执行是糙的**。核心矛盾不是「没有规范」，而是「规范没在关键屏幕上显出来」——
尤其主页节奏与媒体网格卡这两处最高频、最影响第一印象的界面。

---

## 4. 后续美化方案（按优先级）

> 原则：**不推翻既有 token / 主题 / 命名**（DESIGN.md 硬约束），只在现有系统上做「执行层」打磨；
> 不改行为逻辑，纯视觉。每次改动后跑 `gradlew :app:assembleDebug` 校验资源引用。

### P0 — 媒体网格卡重做（观感提升最大，改动局部）
1. **封面占位**：缺图时不再整块灰底 + 居中小图标，改为「16:10 缩略图 + 左下角叠加媒体类型角标（video/image/audio 小图标 + 半透明 scrim）」，
   或按内容比例 `centerCrop` 撑满并加 1px 描边，消除空洞。
2. **网格响应式**：`GridLayoutManager` 列数按屏宽计算（`<360dp:2列 / 360–480dp:3列 / >480dp:4列`），卡宽更协调。
3. **卡片内边距**：标题区加 `padding 12/12/12`，封面与标题间距 `space_2`，圆角统一 `radius_md`。
4. **卡片间距**：`space_2`→`space_3`(12dp)，行距略增，网格更透气。

### P1 — 主页（文件页）节奏优化
1. **顶栏重排**：标题区左对齐 `card_padding=16dp`；连接胶囊 + 刷新 + 更多右对齐，间距 `space_2`；去掉 `paddingStart=20dp` 的偏移。
2. **区块间隔**：顶栏 ↔ 面包屑 ↔ 工具行 ↔ 搜索框之间统一 `space_3`(12dp)~`space_4`(16dp)，消除堆叠感。
3. **搜索框**：`OutlinedBox.Dense` 高度略增至 `48dp`，`startIcon` 距左 12dp，圆角统一 `radius_md`。
4. **列表行**：行间距 `space_2`→`space_3`，行卡内垂直 padding 同步；次要文字与标题行距 `space_1`→`space_2`。

### P1 — 浅色主题对比修复
1. `bg_card.xml` 在浅色主题下 outline 加深一档（如 `t_light_outline #DCE1EA → #CDD6E3`），或叠加极淡投影 `elevation=1dp`（仅浅色）。
2. 浅色主题 `lSurfaceHigh` 与 `lSurface` 明度差拉大，保证图标底 / 缩略图占位可见。

### P2 — 图标与品牌色收敛
1. 服务器行 `ic_wifi` 的 `@color/mint` 改为 `?attr/lPrimary`（主题强调色），mint/amber 只留作「在线/警示」语义点缀。
2. 统一文件夹图标为填充式、文件图标为线性（或反向），一套风格；`ic_*` 补 `contentDescription`。
3. 触达目标：顶栏图标按钮 40dp→`touch_target`(44dp)，`fmore` 保持 `tile_md`(42dp) 或提升。

### P2 — 动效与反馈（可选，低风险）
1. 列表项 `RecyclerView` 进入加 150ms fade+translateY(8dp) 淡入（`itemAnimator` 或自定义，不引依赖）。
2. 卡片按压改 `scale 0.98 + ripple`（`StateListAnimator` 或 `MaterialCardView` `rippleColor`），反馈更「有响应」。
3. 页面切换 / FAB 展开加 200ms ease-out 过渡（`ViewPropertyAnimator`，不引框架）。

### P3 — Web 端微调（可选）
1. 浅色卡片加极淡 `box-shadow: 0 1px 3px rgba(0,0,0,.04)` 或加深 outline 一档，提升与背景区分。
2. 侧栏分组间距 / 当前项高亮微调，长列表更稳。

---

## 5. 建议落地顺序

| 批次 | 内容 | 风险 | 验证 |
|---|---|---|---|
| 1 | P0 媒体网格卡 | 低（仅 `item_media.xml` + `MediaGridAdapter` 列数） | `assembleDebug` + 截图对比 |
| 2 | P1 主页节奏 + 浅色对比 | 低 | 同上 |
| 3 | P2 图标/品牌色 + 触达 | 低 | 同上 |
| 4 | P2 动效（可选） | 低 | 同上 |

> 全部改动遵循 DESIGN.md：不动既有 `@style`/`attr` 名称、不写死色值、图标用矢量、间距走 4dp 节奏。
> Android 每次改动后需按 AGENTS.md **递增 `versionCode`** 并跑 `release.ps1 -AndroidOnly` 产出可检查更新的 APK。
