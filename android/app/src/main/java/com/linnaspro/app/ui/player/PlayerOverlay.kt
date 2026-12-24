package com.linnaspro.app.ui.player

import androidx.compose.runtime.mutableIntStateOf
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.player.FilterKind
import com.linnaspro.app.player.isFilterOnlyProfile
import com.linnaspro.app.player.PublicProfile
import com.linnaspro.app.player.defaultFilterParams

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import java.util.Locale

/**
 * 播放器 Compose 覆盖层(C1b)。
 *
 * 阶段1:把**顶栏**(返回 / 标题 / 更多 / 退出全屏)从 `activity_player.xml`
 * 换成 Compose 实现,`#player_view` 与其余控制层仍是 XML(经 `AndroidView` 宿主),
 * 行为与原 `ImageButton` / `TextView` 1:1 —— 44dp 热区、10dp 内边距、白色着色、
 * `bg_player_top` 顶部渐变、标题单行**中间省略**。
 *
 * 阶段2:把**底栏**(进度 / 时间 / 清晰度 / 画面比例 / 字幕 / 倍速 / 选集)换成
 * [PlayerBottomBar],与原 `bottomBar` 1:1 —— 同渐变背景、同内边距、同胶囊按钮,
 * 进度条改成自绘(拖动只改预览时间,松手才 seek)。
 *
 * 控制器通过 [PlayerUiState] 驱动 Compose,不再直接 `findViewById(...).text = ...`;
 * 后续阶段(底栏 / 弹层 / 选集列表)按同一模式逐步接入。
 */

/** 播放器 UI 状态。阶段1 只有标题;阶段2 增底栏(进度 / 清晰度 / 画面比例 / 倍速 / 选集)。 */
@Stable
class PlayerUiState {
    /** 顶栏标题(多集时带「序号/总数 · 」前缀)。 */
    var title by mutableStateOf("")

    /** 底栏:已播进度(毫秒)。 */
    var positionMs by androidx.compose.runtime.mutableLongStateOf(0L)

    /** 底栏:总时长(毫秒),转码流用的是逻辑时长。 */
    var durationMs by androidx.compose.runtime.mutableLongStateOf(0L)

    /** 底栏:清晰度文案(自动 / 720P / 1080P / 4K ...)。 */
    var quality by mutableStateOf("自动")

    /** 画质档位(T04):服务端下发的可选档位、默认档位、当前档位与切换状态。 */
    var qualityProfiles by mutableStateOf<List<PublicProfile>>(emptyList())
    var qualityDefaultProfile by mutableStateOf("")
    var qualityProfileId by mutableStateOf("")
    var qualityLoading by mutableStateOf(false)
    var qualityError by mutableStateOf("")
    var qualitySwitchingTo by mutableStateOf("")
    var qualitySwitchError by mutableStateOf("")
    /** 本次播放页会话是否已提示过「局域网默认原画」(只提示一次,避免每集都弹)。 */
    var qualityLanHintShown by mutableStateOf(false)

    /** 保险箱临时源异步导出进度(0-100);-1 表示当前没有导出任务,中央气泡显示取消提示。 */
    var vaultExportPercent by mutableStateOf(-1)
    /** 导出气泡副文案(排队位次 / 速率 / ETA);为空时气泡只显示百分比。 */
    var vaultExportNote by mutableStateOf("")

    /** 滤镜(T08):本地滑杆参数、应用状态 / 错误 / 请求代号,以及本集弱网提示是否已展示。 */
    var filterParams by mutableStateOf(defaultFilterParams())
    var filterApplying by mutableStateOf(false)
    var filterError by mutableStateOf("")
    var filterRequestId by androidx.compose.runtime.mutableIntStateOf(0)
    var lowDataHintShown by mutableStateOf(false)

    /** 底栏:画面比例文案(适应 / 裁剪 / 拉伸)。 */
    var aspect by mutableStateOf("适应")

    /** 底栏:倍速文案(1.0x / 1.25x ...)。 */
    var speed by mutableStateOf("1.0x")

    /** 底栏:是否显示「选集」(多集且横屏)。 */
    var showEpisodes by mutableStateOf(false)

    /** 底栏:需额外补齐的底部 inset(px),横屏全屏时让内容避开手势条。 */
    var bottomInsetPx by androidx.compose.runtime.mutableIntStateOf(0)

    /** 「更多」面板:定时关闭选中段(0 不开启 / 1 15 分钟 / 2 30 分钟 / 3 60 分钟 / 4 自定义;-1 = 均未选中,即播完本集)。 */
    var sleepSeg by androidx.compose.runtime.mutableIntStateOf(0)

    /** 「更多」面板:自动连播开关。 */
    var autoNext by mutableStateOf(true)

    /** 「更多」面板:循环播放(single / list / none)。 */
    var loopMode by mutableStateOf("none")

    /** 「更多」面板:镜像翻转开关。 */
    var mirror by mutableStateOf(false)

    /** 后台播放开关(切后台/锁屏继续放声音)。 */
    var backgroundAudio by mutableStateOf(false)

    /** 控制层(顶栏/底栏/进度)是否显示 —— 阶段4 之后的唯一可见性来源。 */
    var showControls by mutableStateOf(true)

    /** 横屏右侧面板是否打开(打开时暂停自动隐藏)。 */
    var landSheetOpen by mutableStateOf(false)

    /** 横屏选集面板是否打开。 */
    var landEpisodesOpen by mutableStateOf(false)

    /** 横屏右侧面板内容状态机(更多 / 倍速字幕 / 播放失败提示)。 */
    val landSheet = LandSheetState()

    /** 横屏选集面板数据。 */
    val landEpisodes = LandEpisodesState()

    /** 竖屏详情页选集列表(阶段3c:原 RecyclerView 改为 Compose 渲染)。 */
    var episodes by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var episodeIndex by mutableStateOf(-1)

    /** 选集显示顺序:asc 正序(默认)/ desc 倒序;只影响列表展示,播放下标不变。 */
    var episodeOrder by mutableStateOf(EPISODE_ORDER_ASC)

    /** 播放器当前是否在播(决定中央/竖屏播放键显示 ic_pause 还是 ic_play)。 */
    var playing by mutableStateOf(false)

    /** 手势提示气泡文案(音量 / 亮度 / 快进快退 / 倍速),null 表示不显示。 */
    var hint by mutableStateOf<String?>(null)

    /** 横屏中央控制行是否显示「上一集 / 下一集」(多集时才有意义)。 */
    var showPrevNext by mutableStateOf(false)

    /** 是否处于画中画:画中画里要隐藏竖屏浮层(返回 / 播放 / 全屏)。 */
    var pip by mutableStateOf(false)

    /** 「更多」面板:定时关闭「自定义」段的文案(未选中时就是「自定义」,选中后显示 h:mm)。 */
    var sleepCustomLabel by mutableStateOf("自定义")

    /** 播放设置:快进 / 快退步长(秒)。 */
    var seekStepSec by mutableStateOf(10)

    /** 播放设置:手势灵敏度档位(0 低 / 1 中 / 2 高)。 */
    var gestureSens by mutableIntStateOf(1)

    /** 播放设置:字幕字号档位(0 小 / 1 中 / 2 大)。 */
    var subtitleScale by mutableIntStateOf(1)

    /** 播放设置:字幕背景档位(0 无底 / 1 半透明 / 2 实底)。 */
    var subtitleBg by mutableIntStateOf(1)

    /** 播放设置:亮度手势灵敏度档位(0 低 / 1 中 / 2 高),与音量分开。 */
    var brightSens by mutableIntStateOf(1)

    /** 播放设置:长按临时倍速档位(0 1.5x / 1 2x / 2 3x / 3 4x)。 */
    var longPressIdx by mutableIntStateOf(1)
}

/**
 * 顶栏标题文案(与原 `updateTitleWithIndex` 1:1)。
 *
 * 播放列表多于 1 集时显示 `序号/总数 · 名称`,否则只显示名称。
 * 抽成纯函数以便单测,不再埋在控制器里。
 */
internal fun playerTitle(name: String, index: Int, total: Int): String =
    if (total > 1) "${index + 1}/$total · $name" else name

/**
 * 中间省略:保留首尾、中间用 `…` 代替,共保留 [kept] 个原字符(不含 `…`)。
 *
 * 对应 XML 的 `android:ellipsize="middle"` —— Compose 的 [androidx.compose.ui.text.style.TextOverflow]
 * 只支持尾部省略,所以按实测宽度二分出最长的中间省略串。
 */
internal fun middleEllipsis(text: String, kept: Int): String {
    if (kept >= text.length) return text
    if (kept < 1) return "…"
    val head = (kept + 1) / 2
    val tail = kept - head
    return if (tail <= 0) text.take(head) + "…" else text.take(head) + "…" + text.takeLast(tail)
}

/** 播放器顶栏:返回 / 标题 / 当前倍速 chip / 更多 / 退出全屏。 */
@Composable
fun PlayerTopBar(
    title: String,
    speed: String,
    onSpeed: () -> Unit,
    onBack: () -> Unit,
    onMore: () -> Unit,
    onExitFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)),
            )
            .padding(start = 6.dp, top = 6.dp, end = 6.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIconButton(R.drawable.ic_back, stringResource(R.string.action_back), onBack)
        MiddleEllipsisText(
            text = title,
            color = Color.White,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp),
        )
        // 当前倍速 chip:点一下在 1.0 / 1.25 / 1.5 / 2.0 间循环(控制器持久化到 player_speed)
        PlayerChip(
            text = stringResource(R.string.player_speed) + " " + speed,
            onClick = onSpeed,
            modifier = Modifier.padding(end = 6.dp),
        )
        PlayerIconButton(R.drawable.ic_more, stringResource(R.string.player_more), onMore)
        PlayerIconButton(R.drawable.ic_player_portrait, stringResource(R.string.player_exit_fullscreen), onExitFullscreen)
    }
}

/** 单行、中间省略的标题(替代 `TextView` + `ellipsize="middle"`)。 */
@Composable
private fun MiddleEllipsisText(text: String, color: Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = remember(color) { TextStyle(color = color, fontSize = LinNasType.BODY.sp) }
    BoxWithConstraints(modifier) {
        val maxWidth = constraints.maxWidth
        val shown = remember(text, maxWidth, measurer) {
            if (maxWidth == Constraints.Infinity || text.isEmpty()) {
                text
            } else {
                val full = measurer.measure(
                    text = AnnotatedString(text),
                    style = style,
                    maxLines = 1,
                    softWrap = false,
                    constraints = Constraints(maxWidth = maxWidth),
                )
                if (!full.didOverflowWidth) {
                    text
                } else {
                    // 二分:找放得下的最长「首…尾」串
                    var lo = 0
                    var hi = text.length - 1
                    while (lo < hi) {
                        val mid = (lo + hi + 1) / 2
                        val candidate = middleEllipsis(text, mid)
                        val fits = !measurer.measure(
                            text = AnnotatedString(candidate),
                            style = style,
                            maxLines = 1,
                            softWrap = false,
                            constraints = Constraints(maxWidth = maxWidth),
                        ).didOverflowWidth
                        if (fits) lo = mid else hi = mid - 1
                    }
                    middleEllipsis(text, lo)
                }
            }
        }
        Text(text = shown, color = color, fontSize = LinNasType.BODY.sp, maxLines = 1, softWrap = false)
    }
}

/** 44dp 无边界水波纹图标按钮(对应原 `ImageButton` + `selectableItemBackgroundBorderless`)。 */
@Composable
private fun PlayerIconButton(iconRes: Int, contentDesc: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = false),
                onClickLabel = contentDesc,
                onClick = onClick,
            )
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDesc,
            tint = Color.White,
        )
    }
}

/**
 * 时间轴文案(与原 `fmtTime` 1:1):不满 1 小时 `m:ss`,否则 `h:mm:ss`。
 */
internal fun formatClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

/**
 * 播放器底栏:进度 / 时间 / 清晰度 / 画面比例 / 字幕 / 倍速 / 选集。
 *
 * 与原 `bottomBar` 1:1:左右 14dp、顶部 10dp、底部 8dp(再叠底部 inset),
 * 背景是「底部深、向上透明」的渐变;进度条自绘(3dp 轨道 + 7dp 白点),
 * 拖动时只更新预览时间,松手才真正 seek([onSeekStart] / [onSeekCommit])。
 */
@Composable
fun PlayerBottomBar(
    ui: PlayerUiState,
    onSeekStart: () -> Unit,
    onSeekCommit: (Float) -> Unit,
    onQuality: () -> Unit = {},
    onFilter: () -> Unit = {},
    onAspect: () -> Unit,
    onSubtitle: () -> Unit,
    onSpeed: () -> Unit,
    onEpisodes: () -> Unit,
    onBarTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navPad = with(LocalDensity.current) { ui.bottomInsetPx.toDp() }
    // 当前档位是否带滤镜:底栏滤镜胶囊高亮,让用户一眼看出画面已烧录滤镜。
    val filterActive = ui.qualityProfiles
        .firstOrNull { it.id == ui.qualityProfileId }
        ?.filters?.isNotEmpty() == true
    // 拖动中的预览进度(0..1);null = 跟随播放进度
    var scrub by remember { mutableStateOf<Float?>(null) }
    val duration = ui.durationMs
    val shownMs = scrub?.let { (it * duration).toLong() } ?: ui.positionMs

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onBarTap,
            )
            .padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 8.dp + navPad),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatClock(shownMs),
                color = Color.White,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                modifier = Modifier.width(54.dp),
            )
            PlayerScrubber(
                fraction = if (duration > 0) shownMs.toFloat() / duration else 0f,
                enabled = duration > 0,
                onScrubStart = onSeekStart,
                onScrubChange = { f -> scrub = f },
                onScrubEnd = { f ->
                    scrub = null
                    onSeekCommit(f)
                },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            )
            Text(
                text = formatClock(duration),
                color = Color(0xB3FFFFFF),
                fontSize = LinNasType.CAPTION.sp,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(54.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerChip(
                text = ui.quality,
                onClick = onQuality,
                active = ui.qualityProfileId.isNotBlank() &&
                    ui.qualityProfileId != "original" &&
                    ui.qualityProfiles.none { it.id == ui.qualityProfileId && isFilterOnlyProfile(it) },
            )
            Spacer(Modifier.width(4.dp))
            PlayerChip(
                text = stringResource(
                    if (filterActive) R.string.player_filter_chip_on else R.string.player_filter_title,
                ),
                onClick = onFilter,
                active = filterActive,
            )
            Spacer(Modifier.weight(1f))
            PlayerChip(text = ui.aspect, onClick = onAspect)
            Spacer(Modifier.width(4.dp))
            PlayerChip(text = stringResource(R.string.player_subtitle), onClick = onSubtitle)
            Spacer(Modifier.width(4.dp))
            PlayerChip(text = ui.speed, onClick = onSpeed)
            if (ui.showEpisodes) {
                Spacer(Modifier.width(4.dp))
                PlayerChip(text = stringResource(R.string.player_episodes), onClick = onEpisodes)
            }
        }
    }
}

/**
 * 自绘进度条:3dp 轨道(未播 #59FFFFFF / 已播 #FFFFFF)+ 7dp 白点。
 *
 * 拖动与点击都换算成 0..1 的比例回调,由调用方决定「预览 / 真正 seek」的时机。
 */
@Composable
internal fun PlayerScrubber(
    fraction: Float,
    enabled: Boolean,
    onScrubStart: () -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    modifier: Modifier = Modifier,
    trackColor: Color = Color(0x59FFFFFF),
    playedColor: Color = Color.White,
    thumbColor: Color = Color.White,
) {
    val shown = fraction.coerceIn(0f, 1f)
    val latestShown = rememberUpdatedState(shown)
    // 拖动中的比例:只在本次手势内生效,松手后回到播放位置(否则拇指与松手 seek 都会落后一拍)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val drawn = dragFraction ?: shown
    var widthPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    fun fractionAt(x: Float): Float = if (widthPx <= 0) 0f else (x / widthPx).coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .height(20.dp)
            .fillMaxWidth()
            .onSizeChanged { widthPx = it.width }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val f = fractionAt(offset.x)
                        dragFraction = f
                        onScrubStart()
                        onScrubChange(f)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val f = fractionAt(change.position.x)
                        dragFraction = f
                        onScrubChange(f)
                    },
                    onDragEnd = {
                        val f = dragFraction ?: latestShown.value
                        dragFraction = null
                        onScrubEnd(f)
                    },
                    onDragCancel = {
                        val f = dragFraction ?: latestShown.value
                        dragFraction = null
                        onScrubEnd(f)
                    },
                )
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    onScrubStart()
                    onScrubEnd(fractionAt(offset.x))
                }
            },
    ) {
        val trackY = size.height / 2f
        val trackH = 3.dp.toPx()
        val radius = CornerRadius(trackH / 2f, trackH / 2f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, trackY - trackH / 2f),
            size = Size(size.width, trackH),
            cornerRadius = radius,
        )
        val playedW = size.width * drawn
        if (playedW > 0f) {
            drawRoundRect(
                color = playedColor,
                topLeft = Offset(0f, trackY - trackH / 2f),
                size = Size(playedW, trackH),
                cornerRadius = radius,
            )
        }
        drawCircle(color = thumbColor, radius = 7.dp.toPx(), center = Offset(playedW, trackY))
    }
}

/** 底栏胶囊按钮(对应原 `TextView` + `bg_player_chip` selector:按下 #66FFFFFF、圆角 8dp)。 */
@Composable
internal fun PlayerChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 常态底色:底栏/顶栏透明,竖屏压画面上时给一层半透明黑保证可读。 */
    fill: Color = Color.Transparent,
    /** 激活态(非原画清晰度 / 已应用滤镜):主色淡底 + 高亮文字。 */
    active: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colors = LocalLinNasColors.current
    val bg = when {
        pressed -> Color(0x66FFFFFF)
        active -> colors.primary.copy(alpha = 0.22f)
        else -> fill
    }
    Text(
        text = text,
        color = if (active) colors.primary else Color(0xE6FFFFFF),
        fontSize = LinNasType.CAPTION.sp,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}