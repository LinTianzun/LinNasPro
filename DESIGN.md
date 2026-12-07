# LinNasPro 设计系统（Design System）

> 本文件是 `com.linnaspro.app`（Kotlin 原生 Android，模块 `android/app`）的视觉规范。
> 所有界面统一走这套 tokens，目的是解决“很多界面样式简陋、各自为政”的问题。
>
> **界面主体：XML 布局 + 代码动态生成视图**
> （`LayoutInflater` / `View` 构造 / `LinearLayout.addView`）。规范以
> **`res/values/` 资源（dimens / styles / drawable / attrs）** 为落点，
> 新增页面默认按下面的“页面骨架”套用。
>
> **Compose 试点（2026-11-28 起）**：渐进式现代化已引入 Jetpack Compose，WolActivity 为首个试点页。
> Compose 侧的主题由 `compose/LinNasTheme.kt`（运行时从当前 XML 主题属性解析）与
> `compose/LinNasComposeTheme.kt`（10 主题显式映射表，可 JVM 单测）提供，语义色与本文
> 及 `colors.xml` **同源**。Compose 页面使用 `MaterialTheme` / `Modifier`，但色值仍以
> 本文件的 10 个语义 token 为准，不另起一套色板。

---

## 1. 设计 Tokens

### 1.1 颜色（语义层，跨主题不变）

颜色分三层：**语义属性（attr，主题感知）** → **主题色板（`colors.xml`）** → **语义色**。
布局里只允许引用 attr 或语义色，**不要写死色值**。

| Token | 含义 | 定义 |
| --- | --- | --- |
| `?attr/lInk` | 页面底色（最深） | 各主题 ink |
| `?attr/lSurface` | 卡片 / 表面底色 | 各主题 surface |
| `?attr/lSurfaceHigh` | 次级表面（图标底、缩略图占位） | 各主题 surface_high |
| `?attr/lOutline` | 描边 / 分隔线 / 进度轨道 | 各主题 outline |
| `?attr/lText` | 主文本 | 各主题 text |
| `?attr/lTextDim` | 次级 / 辅助文本 | 各主题 text_dim |
| `?attr/lPrimary` | 主题强调色（按钮、图标、进度） | 各主题 primary |
| `?attr/lOnPrimary` | 主强调色上的文字 / 图标 | 各主题 on_primary |
| `?attr/lDanger` | 危险操作（删除、清空、错误标题） | 深色=`danger`，浅色=`danger_light` |
| `?attr/lSuccess` | 成功态 | 深色=`mint`，浅色=`mint_light` |
| `@color/mint` / `@color/amber` | 品牌点缀色（如服务器图标） | `colors.xml` |

主题由 `ThemeStore` 切换，共 **10 套**：
深色 5 套——墨蓝 / 墨绿 / 琥珀 / 玫紫 / 深湖；浅色 5 套——云白 / 青瓷 / 暖沙 / 丁香 / 桃粉。
10 套主题的色值全部来自 `design/tokens.json`（`scripts/gen-tokens.mjs` 生成 `colors.xml` / `tokens.css` / `LinNasComposeTheme.kt`，CI 校验无漂移）；`ThemeStore.kt` 的主题顺序与 `tokens.json` 的 `themeStoreOrder` 保持一致，新增主题只改 tokens.json + 跑脚本，不手改产物。
`attrs.xml` 的 11 个属性（`lInk/lSurface/lSurfaceHigh/lOutline/lText/lTextDim/lPrimary/lOnPrimary/lDanger/lSuccess/lIsLight`）是 Kotlin 侧 `ThemeColors.color()` 读取的依据，**名称不可改动**。

**Material3 色槽映射（B3 起）**：`LinNasTheme` 在 `darkColorScheme(...)` / `lightColorScheme(...)` 之上再 `copy()` 一次，把 `surfaceContainer` / `surfaceContainerHigh` / `surfaceContainerHighest` / `surfaceContainerLow` / `surfaceContainerLowest` / `inverseSurface` / `inverseOnSurface` / `outlineVariant` / `secondary*` / `tertiary*` / `errorContainer` / `onError` 全部对齐到本表——M3 默认容器色是紫灰色，不对齐就会让所有 `AlertDialog`、底部弹层出现紫灰底（评审「样式 01」）。
非主题化组件色（如对话空间输入框描边 `space_input_stroke`）归在 `tokens.json` 的 `androidComponentColors`，同样由 `scripts/gen-tokens.mjs` 生成，**不要手改 `colors.xml`**（重跑脚本会覆盖）。

### 1.7 固定强调色与遮罩（`androidComponentColors`）

有些颜色**不该跟着主题变**：存储库图例、文件类型、设置分类、弹层背后的遮罩。它们也放在
`design/tokens.json` 的 `androidComponentColors` 里，生成到 `colors.xml`，Compose 侧统一从
`compose/LinNasAccents.kt` 取，**任何界面代码都不要再写 `Color(0xFF......)`**
（`ColorTokenGuardTest` 是只减不增的棘轮，基线在 `android/app/src/test/resources/color-baseline.txt`）。

| 资源 | 值 | 用途 |
| --- | --- | --- |
| `accent_blue` | `#6EA8FE` | 图例 / 分类第一色（视频、图片砖） |
| `accent_green` | `#59D3A6` | 第二色（图片、成功类） |
| `accent_amber` | `#F2C879` | 第三色（其它、目录、警示点缀） |
| `accent_lilac` | `#C08BD9` | 第四色（音频） |
| `accent_teal` | `#4FB8C9` | 第五色（轮换收尾） |
| `warn_on_dark` / `warn_on_light` | `#E3B04B` / `#B07514` | `LinNasColors` 没有 warn 字段，琥珀警示按深浅主题各一支 |
| `scrim` | `#66000000` | 弹层、播放按钮底盘 |
| `scrim_strong` | `#CC000000` | 缩略图角标这类需要更高对比的遮罩 |

Compose 用法：`LinNasAccents.blue / palette / warn / scrim / scrimStrong`；XML 用法：`@color/accent_blue`。

> 对比度要求：深色主题 `lText`/`lTextDim` 相对 `lInk` 必须满足正文/辅助文本的可读对比；
> 浅色主题（云白 / 青瓷 / 暖沙 / 丁香 / 桃粉）同理。新增主题时沿用这一约束。

### 1.2 字号与行高（`res/values/dimens.xml`）

统一通过 `@dimen/text_*` 引用，禁止在布局里写裸 `sp`。

| Token | 字号 | 用途 |
| --- | --- | --- |
| `@dimen/text_2xl` | 24sp | 页面大标题（`TextTitle`） |
| `@dimen/text_xl` | 20sp | 分区大标题 / 顶栏标题（`TextHeading`、`HeaderTitle`） |
| `@dimen/text_lg` | 17sp | 子页主标题（`TextSubheading`） |
| `@dimen/text_md` | 15sp | 正文 / 行标题（`TextItem`、`RowTitle`） |
| `@dimen/text_sm` | 13sp | 次要正文 / 说明（`TextCaption`、`EmptyHint`） |
| `@dimen/text_caption` | 12sp | 辅助（`TextMeta`、进度条按钮、卡片状态） |
| `@dimen/text_xs` | 11sp | 极小标签（`TextOverline`、错误堆栈） |

行高：`line_xs` 15dp / `line_sm` 18dp / `line_md` 22dp / `line_lg` 28dp；行内额外间距用 `android:lineSpacingExtra`。

### 1.3 间距（`res/values/dimens.xml`）

节奏为 4dp 的倍数，页面与组件统一使用：

`space_1` 4dp · `space_2` 8dp · `space_3` 12dp · `space_4` 16dp · `space_6` 24dp · `space_8` 32dp

推荐用法：卡片内边距 `card_padding`（16dp）；行之间 `space_2`~`space_3`；区块之间 `space_6`~`space_8`；
页边距统一 16dp（`card_padding`）；标题与正文之间 4~8dp。

### 1.4 圆角（`res/values/dimens.xml`）

| Token | 圆角 | 用途 |
| --- | --- | --- |
| `radius_sm` | 8dp | 小元素 / 标签 |
| `radius_md` | 12dp | 行卡片、图标底、按钮、网格卡（推荐主用） |
| `radius_lg` | 16dp | 大卡片容器（`bg_card`、`CardGroup`） |
| `radius_xl` | 20dp | 大面积容器 / 弹层 |
| `radius_pill` | 999dp | 胶囊、进度条轨道 |

### 1.5 组件尺寸（`res/values/dimens.xml`）

图标：`icon_xs` 16dp / `icon_sm` 18dp / `icon_md` 22dp / `icon_lg` 24dp。
图标底：`tile_sm` 34dp / `tile_md` 42dp / `tile_lg` 44dp。
行最小高度 `row_min_height` 64dp；顶栏 `header_height` 56dp；按钮 `button_height` 44dp；
可点击区域最小 `touch_target` 44dp；描边 `stroke_hairline` 1dp。

> **待定项**：`button_height` / `touch_target` 的 44dp 低于 Material 建议的 48dp 最小触控目标
> （见第四轮性能与产品体验审查报告 AND-UX-03）。它是全站密度基准，改动会影响所有页面视觉稿，
> 需设计确认后再统一调整，或采用「视觉 44dp + 周边 padding 补足 48dp 点击区」的折中方案。
> 在此之前**不要**单独把某一页的按钮改大，避免出现两种密度。

### 1.6 层级与动效建议

- **层级**：一律扁平化——`cardElevation=0dp`，用 `lSurface`/`lSurfaceHigh` 的明度差 + `lOutline` 1dp 描边
  区分层级，不做投影。深色下更干净，浅色下避免灰影发脏。
- **动效**：不引入新依赖。按压反馈统一用 `<ripple>`（`bg_ripple.xml` / `bg_button_*.xml`，
  颜色取 `?android:attr/colorControlHighlight`，mask 圆角跟随组件）。
  建议过渡时长 150~250ms、缓动 `ease-out`；主题切换用 `ThemeStore` 的 `recreate()`，
  动画交给系统默认即可，不要自建属性动画框架。
- **减少动态效果**：所有非必要过渡必须经 `UiMotion.enabled(ctx)` 判定；`ANIMATOR_DURATION_SCALE == 0`
  （开发者选项或无障碍里的「移除动画」）时直接切终态，不要播放过渡。时长可直接用
  `UiMotion.duration(ctx, 180L)`，关闭时返回 0。
- **触觉反馈**：统一走 `Haptics`（`android/app/src/main/java/com/linnaspro/app/Haptics.kt`），
  不要直接调 `performHapticFeedback`，也不要自建 `Vibrator` 逻辑（`performHapticFeedback`
  本身遵守系统触觉总开关）。

| 场景 | 调用 |
|---|---|
| 长按呼出操作菜单 / 进入多选 | `Haptics.longPress(view)`（`LONG_PRESS`） |
| 多选态下切换某项选中 | `Haptics.selection(view)`（`CLOCK_TICK`） |
| 需要强化的轻操作（少用） | `Haptics.tap(view)`（`VIRTUAL_KEY`） |
| 上传/下载完成等异步事件 | 不加触觉；在任务中心面板可见时统一提示 |

**约束**：不要全操作滥用触觉；普通浏览、普通点击不震动。新增过渡动画时禁止裸
`animate().setDuration(n).start()`，必须先过 `UiMotion` 判定。

---

## 2. 通用 Drawable（全部为 shape / layer-list，无位图）

命名统一 `bg_*`（背景类）/ `ic_*`（图标类）。`ic_launcher*` 为启动图标，**不得改动**。

| 资源 | 类型 | 用途 |
| --- | --- | --- |
| `bg_card.xml` | shape | 圆角卡片底：`lSurface` + `radius_lg` + 1dp `lOutline`，主题感知 |
| `bg_icon_circle.xml` | shape(oval) | 圆形图标底，`lSurfaceHigh` |
| `bg_tile.xml` | shape | 方形图标底，`lSurfaceHigh` + `radius_md` |
| `bg_pill.xml` | shape | 胶囊 / 面包屑底，`radius_pill` |
| `bg_ripple.xml` | ripple | 圆角按下涟漪（透明底，可作 `foreground`） |
| `bg_button_primary.xml` | ripple | 主要按钮底：`lPrimary` 填充 + 涟漪 |
| `bg_button_tonal.xml` | ripple | 次级按钮底：`lSurfaceHigh` + `lOutline` 描边 + 涟漪 |
| `bg_selected.xml` | shape | 选中态高亮：`lSurfaceHigh` + `lPrimary` 描边 |
| `bg_divider.xml` | shape | 1dp 分隔线，`lOutline`（配合 `@style/Divider`） |
| `bg_dot.xml` | shape(oval) | 分区标题前的小圆点（8dp，`lPrimary`） |
| `bg_empty.xml` | layer-list | 空状态同心圆占位（纯矢量，无位图） |

---

## 3. 组件与样式（`res/values/themes.xml` + `res/values/styles.xml`）

### 3.1 既有样式（保留名称，仅增强，勿改名/删除）

`TextTitle`、`TextLabel`、`TextItem`、`TextMeta`、`TextSection`、`CardGroup`、
`RowItem`、`RowIcon`、`RowTitle`、`RowValue`、`RowDivider`、`RowChevron`、
`PageHeader`、`HeaderIconButton`、`HeaderTitle`、`HeaderTextAction`、`ChipButton`、
`EmptyTitle`、`EmptyHint`。Kotlin 与 `activity_main.xml` / `activity_vault.xml` 有引用，**改名即编译失败**。

### 3.2 新增样式（`styles.xml`）

排版：`TextDisplay`（24sp 大标题）、`TextHeading`（20sp）、`TextSubheading`（17sp）、
`TextBody`（15sp）、`TextCaption`（13sp）、`TextOverline`（11sp）、`SectionHeader`（14sp 分区标题）。
容器/组件：`CardContainer`（`bg_card` + `card_padding` + 底部间距）、`Divider`（1dp 分隔线）、
`IconCircle`（42dp 圆形图标底）、`BtnPrimary`（主按钮）、`BtnTonal`（次级按钮）。

### 3.3 组件使用示例

**圆角行（文件 / 服务器 / 分享条目）** —— `bg_card` 打底 + `bg_ripple` 做按压：

```xml
<LinearLayout
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:orientation="horizontal"
    android:gravity="center_vertical"
    android:background="@drawable/bg_card"
    android:foreground="@drawable/bg_ripple"
    android:paddingStart="@dimen/card_padding"
    android:paddingEnd="@dimen/card_padding"
    android:layout_marginBottom="@dimen/space_3">
    <!-- 圆形图标底 -->
    <ImageView style="@style/IconCircle"
        android:src="@drawable/ic_wifi" android:tint="@color/mint"
        android:contentDescription="服务器" />
    <!-- 标题 + 辅助文本 -->
    <TextView android:id="@+id/srvName" style="@style/TextItem" ... />
    <TextView android:id="@+id/srvMeta" style="@style/TextMeta" ... />
</LinearLayout>
```

**媒体网格卡** —— 用 `MaterialCardView` + `radius_md`：

```xml
<com.google.android.material.card.MaterialCardView
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:layout_margin="@dimen/space_2"
    app:cardBackgroundColor="?attr/lSurface"
    app:cardCornerRadius="@dimen/radius_md"
    app:strokeColor="?attr/lOutline"
    app:strokeWidth="@dimen/stroke_hairline">
    ...
</com.google.android.material.card.MaterialCardView>
```

**子页顶栏** —— 返回/操作用文字按钮，标题用 `text_lg`，下接一条分隔线：

```xml
<LinearLayout ... android:paddingStart="@dimen/space_2" android:paddingEnd="@dimen/space_2"
    android:paddingTop="@dimen/space_1" android:paddingBottom="@dimen/space_1">
    <Button android:id="@+id/btnXxxBack" android:text="返回"
        android:textColor="?attr/lPrimary" android:textSize="@dimen/text_sm"
        android:background="?attr/selectableItemBackgroundBorderless" ... />
    <TextView android:layout_weight="1" android:text="标题"
        android:textSize="@dimen/text_lg" android:textStyle="bold"
        android:textColor="?attr/lText" ... />
    <Button android:id="@+id/btnXxxAction" android:text="操作" ... />
</LinearLayout>
<View style="@style/Divider"
    android:layout_marginStart="@dimen/card_padding"
    android:layout_marginEnd="@dimen/card_padding" />
```

**空状态** —— `bg_empty` 作插图占位，配 `EmptyTitle` / `EmptyHint`：

```xml
<ImageView android:src="@drawable/bg_empty" android:contentDescription="暂无数据" ... />
<TextView style="@style/EmptyTitle" android:text="还没有内容" />
<TextView style="@style/EmptyHint" android:text="做点什么来填充这里" />
```

### 3.4 弹层（Bottom Sheet）组件清单

T1 起弹层全部是 Compose 实现（`ui/sheet/`），宿主是 `SheetHost`。**新代码不要再用
`BottomSheetDialog` / `AlertDialog` / `android.app.Dialog` / `ScreenScaffold` 的 View 版 `Sheet`**
（后者已无人构造，仅待删除）。

| 场景 | 组件 | 关键点 |
| --- | --- | --- |
| 单行输入（新建、重命名、密码） | `InputSheet` + `InputSheetState` | `emptyError` 做空值校验；**确认回调不会自动关闭**，要自己 `sheets.dismiss()`；成功后保留面板就写 `onConfirm` 里先校验再关 |
| 多字段表单（服务器地址、维护设置、用户编辑） | `FormSheet` + `FormSheetState` | `fields` 支持 `required` / `requiredError` / `numeric` / `password`；`segments` 做角色这类分段选择；`validate` 返回错误文案可做跨字段校验；`extra` 放开关行等自定义内容；`texts` 放固定提示 |
| 动作菜单（更多、长按） | `ActionSheet` + `ActionItem` | `destructive = true` 标红、`iconRes` 加图标、`subtitle` 加副标题；**点击先 `onDismiss` 再执行 `onClick`**；纯展示项必须写 `onClick = {}` |
| 危险确认（删除、清空、移出） | `ConfirmSheet` + `ConfirmSheetState` | `destructive` 默认 true；`subtitle` 必须写清后果（条目数、是否影响源文件） |
| 只读详情（EXIF、告警、文件信息） | `InfoSheet` + `InfoSection` / `InfoRow` | 路径、ID 这类用 `mono = true` 等宽显示 |
| 列表选择（收藏夹、合集、扫描结果） | `ListSheet` + `ListSheetRow` | `ListSheetRow.onClick` **没有默认值**；`emptyText` 处理空列表；`clearLabel` / `onClear` 只给「清空记录」这类次要动作 |
| 单选（时间 / 类型 / 大小筛选） | `ChoiceSheet` + `ChoiceOption` | 选项的 `onPick` 在 `onDismiss` 之后执行 |
| 逐级浏览目录 | `DirBrowserSheet`（保险箱移动 / 导出）、`FsDirPickerSheet`（添加存储库） | 前者支持多选与长按加选，后者支持「就选这个目录」与自动命名 |
| 页面骨架 / 空状态 / 提示条 | `ScreenScaffold`、`EmptyStateCard`、`SubCard` / `SubRow` / `SubAction` / `SubNote` | 与弹层同一套 token |

宿主要求：每个 Activity 只挂一个 `private val sheets = SheetHost(this)`；页面控制器通过
`TabHost.sheets` 拿宿主（控制器拿不到 Activity）；`object` 形式的小工具（如 `CollectionPicker`）
由调用方把 `SheetHost` 传进来，自己不要新建。

手势要求（2.4.14 起）：所有面板都支持下拉关闭——`PanelColumn(drag = drag)` 里的 `drag` 由
`rememberSheetDragState(onDismiss)` 提供，顶部横条用 `SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))`。
**手势只挂在拖柄上**（`SheetDrag.kt` 的 `detectVerticalDragGestures` + `change.consume()`），面板靠
`Modifier.sheetDrag(drag)` 跟随位移，这样不会和内部 `LazyColumn` / `verticalScroll` 抢事件；
阈值统一是 `SheetDismissDragDp = 96`，未过阈值松手用 `animateTo(0f)` 回弹。新增面板照着这套接线，
`SheetDragTest` 会挡住「只画不拖的死把手」。

---

## 4. 页面骨架规范

所有新页面遵循统一骨架（自上而下）：

1. **根容器**：`LinearLayout`（vertical），`android:background="?attr/lInk"`，
   若整页留白则用 `android:padding="@dimen/space_6"`，否则内部逐块加边距。
2. **顶栏**：高度约 `header_height`（56dp），左右各留 `space_2`；
   左侧返回（文字按钮 / `HeaderIconButton`）、中间标题（`text_lg` 加粗、单行省略）、
   右侧主操作（文字按钮或 `MaterialButton`）。顶栏与正文之间放一条 `@style/Divider`。
3. **说明区**：`text_caption` + `lTextDim`，`paddingStart/End = card_padding`，
   与顶栏之间 `space_3`，与列表之间 `space_2`。
4. **内容区**：`ScrollView`（`layout_weight="1"`、`scrollbars="none"`）包列表容器；
   列表容器 `paddingStart/End = card_padding`，底部留 `space_4`。
5. **行 / 卡片**：列表项用 `bg_card` + 圆角图标底 + 文本；间距用 `space_2`~`space_3`；
   可点击行叠加 `bg_ripple` 做按压反馈。
6. **底部操作**：主操作 `@style/BtnPrimary`，次操作 `@style/BtnTonal`，用 `space_3` 分隔。

---

## 5. 落地步骤（新页面怎么套用）

1. 在 `res/layout/` 新建 XML 布局，引用上面的 tokens（`@dimen/*`、`@style/*`、`@drawable/bg_*`）。
2. 只写视觉属性，`android:id` 与既有命名保持一致，避免与 Kotlin 的 `findViewById` 冲突。
3. 颜色一律用 `?attr/l*`，**不要写死 `#RRGGBB`**（崩溃页等已从硬编码改为语义属性）。
4. 需要新图标时用 vector（`res/drawable/ic_*.xml`），不要引入位图。
5. 需要新尺寸/样式时**只新增 token 或样式**，不改动既有 `@style` / `attr` 名称。
6. 代码动态生成的视图（如 `MainActivity` 里的行、面包屑 chip）同样读取
   `ThemeColors.color(ctx, R.attr.lPrimary)` 等，确保与 XML 同源。

> 校验：改动后由 Lead 统一执行构建（本设计任务不运行 Gradle）。所有 XML 需标签闭合、
> 属性合法、引用资源存在；`android:id` 集合不变、主题 attr 未删。
