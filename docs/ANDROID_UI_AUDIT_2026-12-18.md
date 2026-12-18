# Android 端逐页 UI/UX 审核（2026-12-18）

> 审核基线：HEAD `ec7392a9`（服务端 1.19.0 / Web 2.5.64 / Android 2.4.90-vc301）。
> 方法：**Roborazzi/Robolectric 快照（48 张）+ 逐页源码对照 + 设计/验收文档 + 架构护栏测试**。本机无 `adb` / 模拟器，未跑 Gradle，本次为**只读审核**，未改动任何 Android 源码。
> 快照覆盖：18 张场景/页面（home、files、media、transfer、me、settings、trash、share_receiver ×4 态、player_palette/content ×2、empty_states ×2、files_large_font）+ 30 张（10 主题 × home/files/settings）。
> 口径：**只记录能由源码/快照证实的真实问题**；由快照样本数据造成的假象单独列出，不计入缺陷；无快照页面只给源码级结论并标注「需真机/补快照复核」。

---

## 一、总体结论

1. **主骨架与视觉体系稳。** 5 个一级 Tab（Home / Files / Media / Transfers / Me）在 10 套主题下均无溢出、无硬编码色扩散，卡片层级、1dp 描边、扁平化、大字体保护（`LargeFontGuardTest`）整体执行到位；`empty_states`、`share_receiver` 四态、`player` 深浅两套皮肤观感已接近成品级。
2. **真问题集中在「英文环境」与「细节尺寸」两类。** 最直观的一条在 `settings.png` 就能看到：整页英文，左上角返回键仍是「返回」，10 个主题名全是中文（墨蓝/墨绿/…）。根因是共享顶栏/对话框组件与 `ThemeStore` 的硬编码中文，`i18n-baseline` 的存量豁免把它们放过了。
3. **一处明确的功能闭环缺口 + 一处视觉破损。** 存储页「清理建议 → 大文件」行可点但 `onClick = {}`（点了没反应）；播放器详情 5 个操作单元等权 `weight(1f)`，英文 `Picture in picture` 折成两行把卡片顶高，同排高度不齐。
4. **快照覆盖缺口大。** 48 张只覆盖 9 个页面/组件，二级页（Vault、Space、Backup、Storage、Wol、Sessions、Shares、Collections、FileDetail、Search、Inbox、Login、Onboard 等 20+ 页）**零快照**，本次只能给源码级结论。

---

## 二、逐页审核表

优先级：**P0** 不可用/错位；**P1** 明显影响观感或语言一致性，一个迭代内修；**P2** 打磨/规范项。

### 2.1 一级页面（有快照）

| 页面 | 布局/样式（证据） | 区块功能闭环 | 结论 |
|---|---|---|---|
| 首页 Home | `home.png` + 10 主题：hero 渐变、快捷格、四段卡片层次清晰 | 搜索/刷新/快捷入口/观看进度均接线；**但 hero 右上角按角色二选一：管理员显示角色徽标、非管理员才显示刷新按钮**（`HomeScreenCards.kt:150-166`），无下拉刷新 | ⚠️ 管理员失去就地刷新入口（P2）；40dp 图标按钮（P2） |
| 文件 Files | `files.png` / `files_large_font.png` / 10 主题：面包屑、排序条、搜索框、列表行规整 | 排序/视图切换/更多/搜索齐全 | ⚠️ 2.0 字号下搜索占位被硬裁、无省略号（P2）；40dp 图标按钮（P2） |
| 媒体 Media | `media.png`：继续观看卡、分组、行尾更多清晰 | 类型/分组/播放入口齐全 | ✅ 好（`IMG_0142` 标题缺扩展名/时长为样本假象，见 §四） |
| 传输 Transfers | `transfer.png`：上传/下载分区、进度、空态正常 | 列表/操作齐全（代码层 `TransferTabController`） | ✅ 好（无快照覆盖全部子态） |
| 我的 Me | `me.png`：profile 卡 + 存储条 + 7 组折叠入口 + 退出 | 28 个入口全部在 `MainActivity.onMeItem` 有路由；**Tasks / NewDeviceAlert / Help 3 项 `enabled=false`**（`MeScreen.kt:100/106/118`），点击提示「即将到来」 | ⚠️ 3 个未接功能（记录为缺口，非 bug）；行高 44dp（P2） |
| 设置 Settings | `settings.png` / `theme_light_settings.png`：分区胶囊 + 卡片分组清晰 | 分区切换/语言/主题/连接/内容/管理齐全 | ❌ 英文界面混入中文「返回」与 10 个中文主题名（P1）；第 5 个分区胶囊被右缘裁切（P2）；胶囊高约 32dp（P2） |
| 回收站 Trash | `trash.png`：提示卡、计数行、两个动作按钮 | 恢复/清空/行内更多齐全 | ⚠️ 空态仍渲染两个大按钮（仅 0.45 alpha 压暗，P2）；快照样本 `empty` 默认 false 导致基线展示为可用态（§四） |
| 分享接收 ShareReceiver | 4 张快照：待发送/发送中/失败/选目录，布局稳定 | 目标选择/文件移除/目录更换/取消确认齐全 | ✅ 布局好；目标行与文件行 44dp（P2）；底部裁切为正常滚动视口（§四） |
| 播放器 Player | `player_palette_*` / `player_content_*`：影院深色皮肤、进度条、选集、操作行 | 倍速/画质/字幕/画中画/更多/选集/排序齐全 | ❌ 英文 `Picture in picture` 折行导致操作卡高度不齐（P1）；深浅两套皮肤一致 |
| 空态 EmptyStates | `empty_states.png` / `empty_states_2.png` | 统一 `EmptyStateView`，图标+标题+副标题+动作 | ✅ 好 |

### 2.2 二级/三级页面（无快照，源码审核）

| 页面 | 结论 |
|---|---|
| 登录 Login | 结构干净（logo/服务器/指纹/输入/自动登录/登录/跳过）；跳过链接与「切换服务器」点击区仅 6dp padding（P2）；未设 `adjustResize`/`imePadding`，键盘遮挡需真机验证 |
| 首启引导 Onboard | 4 步（存储库→账号→连接手机→完成）+ 跳过；失败直接把 `e.message` 展示（P2） |
| 存储 Storage | 信息架构完整（环图/趋势/类型/清理/建议/总览/磁盘/大文件/重复/巡检/规则/任务）；**清理建议「大文件」行 `onClick = {}` 死点击**（P2）；无快照 |
| 备份 Backup | A 区本机相册备份 + B 区服务端备份（仅管理员）；`ScreenTopBar` 硬编码「返回」（P1） |
| 对话空间 Space | 顶栏/搜索/消息/上传条/多选/引用/输入区齐全，`imePadding()` 已处理；结构好 |
| 保险箱 Vault | 锁定态/空态/多选/系列钻取/上传进度齐全；多处 40–44dp 图标（P2）；无快照 |
| 安全中心 SecurityCenter | 三统计 + 聚合行，设计合理 |
| 会话 Sessions | 列表/吊销/当前标记齐全；角色名与 toast 硬编码中文（P3，见 §3.3） |
| 设备 Devices / 告警 Alerts / 审计 Audit / 维护 Maintenance / 用户 UserAdmin / 库管理 LibraryAdmin | 列表 + 空态 + 错误态齐全；失败 toast 直接拼 `e.message`（P2） |
| 网络唤醒 Wol | 整页 Compose 但文案几乎全硬编码中文（`WolActivity.kt` 25 处，含顶栏「网络唤醒/添加/刷新」、对话框「取消/删除」）——英文环境整页中文（P1 同类） |
| 分享管理 Shares / 合集 Collections / 收藏 FavCol / 文件详情 FileDetail | 列表/空态/操作齐全；`SharesActivity`/`CollectionsActivity` 仍有较多硬编码中文（P3） |
| 图片查看 Image | 深色查看器 + 系统栏适配（`setDecorFitsSystemWindows(false)` + `navigationBarsPadding`）；固定黑白属场景需要 |
| 离线缓存 OfflineCache | 容量/设置/队列/批量操作齐全；`ScreenTopBar` 硬编码「返回」 |
| 通知中心 / 收件箱 / 搜索 | 筛选/空态/错误态齐全；搜索 ActionSheet 的「取消」行不是死点击（§四） |
| 个人资料 / 修改密码 / 偏好设置 / 关于 / 版本检查 / 服务器连接 / 崩溃 / 播放器弹层 | 结构完整；偏好设置分区深链正常；播放器弹层固定深色属设计例外 |

---

## 三、确认的真实问题（按优先级）

### P1 — 一个迭代内修

**1. 英文环境混入中文：共享顶栏/对话框 + 主题名（有截图实证）**
- 证据：`settings.png` 整页英文，但左上角返回键显示「返回」，Appearance 卡片 10 个主题名显示「墨蓝/墨绿/琥珀/玫紫/云白/青瓷/暖沙/丁香」。
- 位置：
  - `android/app/src/main/java/com/linnaspro/app/ui/compose/LinNasComponents.kt:87`（`Text("取消")`）、`:104`（`Text("返回")`）
  - `android/app/src/main/java/com/linnaspro/app/ui/compose/ScreenScaffoldHost.kt:58`（`Text("返回")`）
  - `android/app/src/main/java/com/linnaspro/app/WolActivity.kt:248`（`Text("取消")`）
  - `android/app/src/main/java/com/linnaspro/app/ThemeStore.kt:26-35`（10 个 `label` 中文）；`ui/settings/SettingsAppearanceScreen.kt:277` 直接 `theme.label`
- 影响面：`ScreenTopBar` 被 9 个页面复用（Settings / Backup / OfflineCache / ChangePassword / ShareReceiver / ShareTargetPicker / Wol / Sessions / LinNasComponents），`LinAlertDialog` 的取消键影响所有确认弹窗。
- 根因：`i18n-baseline.txt` 对上述文件做了存量豁免（`LinNasComponents 2`、`ScreenScaffoldHost 1`、`ThemeStore 10`、`WolActivity 25`），护栏不会报。
- 建议：新增 `action_back` / `action_cancel` / `theme_<key>` 词条到 `values/strings.xml` 与 `values-en/strings.xml`，组件改 `stringResource`，`ThemeStore` 的 `label` 换成 `labelRes`；同步把 `i18n-baseline.txt` 对应行调小。顺手把 `PlayerOverlay.kt` 的 `contentDescription`（"返回/更多/退出全屏"）一并迁走（TalkBack 英文环境会读中文）。

**2. 播放器详情操作行等权导致英文标签折行、卡片高度不齐（有截图实证）**
- 证据：`player_content_blue.png` / `player_content_light.png`，`Picture in picture` 折成两行，该卡片明显高于同排 Speed/Quality/Subtitles/More。
- 位置：`ui/player/PlayerDetailPane.kt:286-303`（5 个 `ActionCell` 全部 `Modifier.weight(1f)`）、`:307-329`（`Text` 无 `maxLines` / `overflow`）。
- 原因：412dp 下 5 等分每格约 68dp，`CAPTION` 字号容不下长英文；`LargeFontGuardTest` 只约束 `TITLE.sp`，`CAPTION.sp` 的按钮文本没有护栏。
- 建议：`ActionCell` 文本加 `maxLines = 1` + `TextOverflow.Ellipsis`，并把 `player_pip` 的英文改成短标签（如 `PiP`，长文案放 `contentDescription`）；或 5 格改为「图标 + 短词」并让每格 `heightIn(min = 64.dp)` 对齐。补一条护栏：`ActionCell` 这类等权操作格的 `Text` 必须 `maxLines=1 + Ellipsis`。

### P2 — 打磨 / 规范项

**3. 触控目标普遍低于设计文档要求的 48dp**
- 依据：`docs/ANDROID_UI_DESIGN.md:110`「触控 ≥48dp；行高 56dp、图标按钮 48dp」，`:310`、`:342` 复核项同样要求 48dp。
- 现状：源码中显式 40/42/44dp 的点击区/图标按钮共 **53 处**（`grep` 统计），典型：
  - 设置分区胶囊 `SettingsScreen.kt:259-293`：`padding(vertical = 7.dp)` + `BODY_SMALL` 文本，实际高约 32dp；
  - 回收站底部按钮 `TrashScreen.kt:479/496` `.height(44.dp)`；
  - 通用子页行 `ui/common/SubScreen.kt:153/302` `.heightIn(min = 44.dp)`；
  - 分享接收目标行/文件行 `ShareReceiverScreen.kt:268/312` `.heightIn(min = 44.dp)`；
  - 首页搜索/刷新 `HomeScreenCards.kt:143/159`、文件页头 `FilesHeader.kt:207/212` 的 `IconButton(... size(40.dp))`（显式 size 会压缩 Material3 的默认最小交互区）；
  - 登录页「跳过」`LoginScreen.kt:224-226`（仅 `padding(vertical = 6.dp)`）、「切换服务器」`:156`（`padding(horizontal = 8.dp, vertical = 6.dp)`）。
- 建议：可点容器统一 `heightIn(min = 48.dp)` 或 `minimumInteractiveComponentSize()`；胶囊用外层 48dp 命中区 + 内层视觉高度。补 `TouchTargetGuardTest`：扫描 `.clickable` 邻近的 `size/height/heightIn` 小于 48 的显式声明，白名单只减不增。

**4. 回收站空态仍渲染两个操作按钮**
- 位置：`ui/trash/TrashScreen.kt:190-198`（`if (!state.readOnly) item("actions")` 不判空）、`:468-510`（`FooterActions`，禁用仅 `alpha = 0.45f`）。
- 现象：`Deleted · 0` 时「Restore all / Empty recycle bin」仍占据视觉中心；真实空态（`empty=true`）时只是整体压暗到 45%，仍像可点。
- 建议：`empty == true` 时不渲染 `FooterActions`，或把动作并进 `EmptyStateView` 的次要说明；同时修快照样本（见 §四）。

**5. 存储页「清理建议 → 大文件」行可点但无响应**
- 位置：`ui/storage/StorageScreen.kt:667-673` `CleanupRow(..., onClick = {})`，而 `CleanupRow` 自身 `.clickable { onClick() }`（`:685-698`），有按压/水波纹反馈却什么都不做；同卡片「重复文件」走 `onScanDup()`、「回收站」走 `onOpenTrash()`，下方 `LargeCard` 的每行才有 `onShowFile`。
- 建议：`onClick` 接到 `onShowFile(first)`，或滚动定位到 `LargeCard`；若不打算可点，则 `CleanupRow` 增加 `clickable: Boolean` 参数，信息行不挂 `.clickable`。

**6. 文件页搜索占位在大字体下被硬裁、无省略号**
- 位置：`ui/files/FilesHeader.kt:290` `Text(text = hint, ..., maxLines = 1)` 缺 `overflow = TextOverflow.Ellipsis`。
- 证据：`files_large_font.png`（fontScale 2.0）占位截断为 `Search files, folders or`，末尾无省略号。
- 建议：加 `overflow = TextOverflow.Ellipsis`；或大字体下改用短占位（`search_hint_short`）。

**7. 设置分区胶囊第 5 项被右缘裁掉、缺少可滚动提示**
- 位置：`ui/settings/SettingsScreen.kt:259-293` `horizontalScroll`；证据：`settings.png` 最右侧蓝色选中胶囊只露左半截。
- 建议：`Row` 两侧加渐隐遮罩（`Brush.horizontalGradient` 透明→背景），或窄屏下改为两行/下拉；至少让被裁项保留 1/3 宽度作为「还有更多」的提示。

**8. 用户可见文案直接拼原始异常 `e.message`**
- 典型：`OnboardActivity.kt:73`、`NotificationCenterActivity.kt:62`、`AlertsActivity.kt:55/130/165`、`DevicesActivity.kt:62/213/250/276`、`AuditActivity.kt:58`、`MaintenanceActivity.kt:56/211/239/251`、`LibraryAdminActivity.kt:84/298/323/390/418`、`LoginActivity.kt:187`、`MainActivity.kt:267/310`、`WolActivity.kt:100/120/153`。
- 现象：网络异常时用户会看到 `java.net.SocketTimeoutException: timeout` 之类原始串，和 Web 审核里 `StorageView` 错误条是同一类问题。
- 建议：统一走「友好文案 + 可选详情」；`e.message` 只进日志（`linnas.log`），不直接上屏。

**9. 首页 hero 右上角动作随角色二选一，管理员没有刷新入口**
- 位置：`ui/home/HomeScreenCards.kt:150-166`：`if (state.roleAdmin) 角色徽标 else IconButton(onRefresh)`；全 App 无下拉刷新（`grep PullRefresh` 无命中），`Tab.Home` 仅在切回该 Tab 时 `homeTab.refresh()`（`MainActivity.kt:599`）。
- 建议：角色徽标与刷新按钮并列（徽标缩成小 chip），管理员也保留刷新入口。

### P3 — 记录/后续

**10. 遗留硬编码中文存量仍大**：`i18n-baseline.txt` 实际登记 **50 个文件 / 446 处**（文件头注释仍写「462 处 / 41 个文件」，已漂移）。集中页：`AddLibrarySheet 42`、`CollectionsActivity 35`、`SessionsActivity 32`、`TransferTabController 32`、`WolActivity 25`、`MainActivity 19`、`TransferService 18`、`TrashActivity 16`、`SharesActivity 14`、`BiometricGate 13`、`SettingsState 12`。其中 `WolActivity` 整页顶栏与按钮都是中文，英文环境实际不可用。
**11. 主题选中对勾与角标用 `Color.White`**：`SettingsContentScreen.kt:135`（未读角标，`color-baseline` 豁免 1 处）、`SettingsAppearanceScreen.kt:270`（对勾图标），应改用 `colors.onPrimary`。
**12. 我的页 3 个置灰入口**（`Tasks` / `NewDeviceAlert` / `Help`）属功能缺口：`MeScreen.kt:100/106/118` `enabled=false`，点击走 `showMeDisabledHint` 提示「即将到来」，`onMeItem` 里对应 `else -> toast(me_soon)`。不算 bug，但文档/路线图应明确是否要做。
**13. 存储页重复文件分组行 `onClick = {}`**（`StorageActivity.kt:217/221`）：`ListSheet` 行默认挂 `.clickable`（`SheetDialogs.kt:465`），信息行也有水波纹。建议 `ListSheetRow` 支持不可点态。
**14. 登录页键盘/系统栏适配需真机确认**：`LoginActivity` 清单未设 `windowSoftInputMode="adjustResize"`（仅 ShareReceiver 设了，`AndroidManifest.xml:111`），`LoginScreen` 也无 `imePadding()`；页面可滚动，但默认 `adjustPan` 可能让底部「跳过」被键盘盖住。

---

## 四、快照/样本假象（排除项，勿计入缺陷）

1. **`trash.png` 两个按钮看起来可用**：快照用 `TrashUiState()` 默认值，`empty` 默认 `false`（`TrashScreen.kt:93`），而 `rows` 为空，于是 `enabled = !state.empty` 为真、按钮按 100% 不透明度渲染。**样本缺陷**：应显式 `empty = true` 并重录基线。空态仍渲染按钮本身是真问题（§3.4），两者分开。
2. **`settings.png` 语言行勾选「简体中文」但界面是英文**：`sampleSettingsState()` 的 locale/语言状态不一致（测试 JVM 默认英文 + 状态默认中文），属样本假象；深链与切换逻辑在 `PreferencesActivity` 中正常。
3. **`player_content_*` 中文剧名 + 英文操作词**：样本标题/简介为中文固定串、按钮取英文资源，不是线上混排 bug。
4. **`media.png` 标题 `IMG_0142` 无扩展名/时长**：样本 `MediaEntry` 数据不完整，非渲染问题。
5. **`share_receiver.png` 底部说明卡被裁一半**：`ReadyBody` 是「`Box(weight(1f))` 滚动区 + 下方 `ReadyFooter`」的并列结构，不是叠层遮挡；只是滚动视口在底部截断。且 App 除 `ImageActivity` 与播放器横屏外**未开启 edge-to-edge**（`setDecorFitsSystemWindows` 仅这两处调用），所以 `ShareReceiverScreen` 没有 `navigationBarsPadding` **不是缺陷**。
6. **选集缩略图为深色实心块**：样本无封面图，占位渲染，非 bug。
7. **`SearchActivity.kt:81` 取消项 `onClick = {}`**：`ActionSheet` 点击时先 `onDismiss()` 再 `item.onClick()`（`ui/sheet/ActionSheet.kt:130-135`），空回调即「只关闭」，是合法取消行，不是死点击。
8. **`empty_states` 大段留白**：空态快照按页面高度截取，属预期。

---

## 五、设计规范与护栏核对结果

| 护栏 | 现状 | 结论 |
|---|---|---|
| `I18nGuardTest` | 每文件中文硬编码 ≤ baseline；`strings.xml` 必须英文齐全（`values/strings.xml` 2254 条 + `values-en`） | 机制有效，但 **50 文件 / 446 处存量豁免** 直接放过 P1-1；建议把 `LinNasComponents` / `ScreenScaffoldHost` / `ThemeStore` / `WolActivity` 清零 |
| `ColorTokenGuardTest` | 22 文件 / 103 处（player 皮肤 + image + vault 封面等场景色） | 合理；`SettingsContentScreen` 的 `Color.White` 应改 `onPrimary` 后从 baseline 删除 |
| `TypographyGuardTest` | raw `.sp` 字面量基线 86，只减不增 | 正常 |
| `LargeFontGuardTest` | 只约束 `TITLE.sp`、`HeaderTextButton`、多选浮条、禁止 `PopupMenu` | 未覆盖 `CAPTION.sp` 等权操作格 → P1-2 漏网；建议扩展 |
| `ScreenshotBaselineGuardTest` | 快照按 OS 分流（Windows / Linux 字体栅格不同） | 正常 |
| 触控 ≥48dp | **无护栏** | 53 处低于 48dp 无人拦；建议新增 `TouchTargetGuardTest` |
| 快照覆盖 | 9 个页面/组件、48 张 | 二级页 20+ 零覆盖，回归只能靠人工 |

---

## 六、快照覆盖缺口与需真机验证项

**零快照页面**：Vault（锁定/解锁/空/多选/系列）、Space（空会话/消息/输入条/多选）、Backup、Storage（含清理建议/大文件/重复分组）、Maintenance、Audit、Devices、UserAdmin、Sessions、Wol、Alerts、NotificationCenter、Collections、Shares、FileDetail、ImageViewer、PlayerOverlay/Sheets/LandSheets、OfflineCache、Search、Inbox、Login、Onboard、Profile、About、VersionCheck、Preferences、Crash、LibraryAdmin、ServerConnect、FavCol、各 BottomSheet。

**必须真机/模拟器确认（本次无法验证）**：
- 登录页软键盘弹出后「跳过/登录」是否被遮（P3-14）；
- 10 套主题下真实对比度（尤其浅色 `textDim`、`SettingsContentScreen` 白字角标）；
- 触控 48dp 在真实手指命中下的体感（部分 `IconButton` 可能被 Material3 最小交互尺寸兜底，但显式 `size(40.dp)` 会压缩）；
- 大字体（1.3×/1.5×/2.0×）在 Vault/Space/Storage 等无快照页的换行与截断；
- 横屏 / 平板 / 折叠屏下的一级 Tab 与二级页。

---

## 七、逐页打磨建议（新增功能 / 新增卡片 / 样式修正）

原则同 Web 审核：**克制**。已有功能/卡片不重复加；新增必须有后端支撑或明确用户价值。

| 页面 | 新增功能 | 新增卡片 | 样式修正 |
|---|---|---|---|
| 首页 | — | — | 管理员也保留刷新；40dp 图标 → 48dp；hero 版本号与角色徽标层级微调 |
| 文件 | — | — | 搜索占位省略号；面包屑与排序条在 2.0 字号下复核 |
| 媒体 | — | — | 继续观看卡补时长/进度一致性（样本外需核对真实数据） |
| 传输 | — | — | 列表行与操作按钮触控 ≥48dp |
| 我的 | — | — | 3 个置灰入口要么做、要么从列表移除（避免长期占位）；分组 7 组与旧文档「8 组」口径统一 |
| 设置 | — | — | 返回/主题名 i18n；胶囊第 5 项可滚动提示；胶囊高 ≥48dp；`onPrimary` 替换 `Color.White` |
| 回收站 | — | — | 空态隐藏动作区；禁用态用更明确的「不可用」样式而非仅 0.45 alpha |
| 分享接收 | — | — | 目标行/文件行 48dp；移除按钮命中区放大 |
| 播放器 | — | — | PiP 短标签 + `maxLines=1`；操作格等高；`contentDescription` i18n |
| 存储 | — | — | 大文件清理行接动作；重复分组信息行不可点 |
| 登录 | 记住上次服务器（若未做） | — | 跳过/切换服务器命中区 48dp；`adjustResize` + `imePadding` |
| Wol / Sessions / Shares / Collections | — | — | 硬编码中文迁 `strings.xml`（Wol 优先级最高，整页中文） |
| 全局 | — | — | 统一错误文案层，`e.message` 不上屏 |

---

## 八、建议落地顺序

1. **批次 1（P1，语言与播放器）**：`LinNasComponents` / `ScreenScaffoldHost` / `WolActivity` / `ThemeStore` 迁 strings + 英文词条 + 收紧 `i18n-baseline`；`PlayerDetailPane.ActionCell` 加 `maxLines=1 + Ellipsis`、PiP 短标签；补对应护栏断言。
2. **批次 2（P2，闭环与规范）**：`StorageScreen.kt:672` 接动作；回收站空态隐藏动作区；首页管理员刷新入口；`FilesHeader` 占位省略号；设置胶囊裁切/高度；`TouchTargetGuardTest` + 53 处尺寸收敛（先改高频页：设置、回收站、分享接收、首页、文件页头）。
3. **批次 3（P2，健壮性与快照）**：错误文案层（去掉 `e.message` 上屏）；修 `trash` 样本 `empty=true`；补 `Vault / Space / Storage / Backup / Login / Search / Inbox / Wol / Sessions / Shares / Collections / Player sheets` 快照基线。
4. **批次 4（P3，存量）**：剩余硬编码中文清零（按 baseline 从大到小）；`Color.White` → `onPrimary`；`ListSheetRow` 不可点态；文档口径统一（我的页分组数、i18n baseline 头部注释）。
