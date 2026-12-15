package com.linnaspro.app.ui.player
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.linnaspro.app.ui.sheet.SheetDragHandle
import com.linnaspro.app.ui.sheet.SheetDragState
import com.linnaspro.app.ui.sheet.sheetDrag
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.linnaspro.app.R
import android.widget.ImageView
import coil.load
import com.linnaspro.app.compose.LocalLinNasColors
import java.util.Locale

/**
 * C1b 阶段3:「更多」/「倍速」/「字幕」等播放器浮层的 Compose 版本。
 *
 * 播放器浮层恒处在深色视频之上,所以这里用的是固定的白色系文案与玻璃底
 * (与 [[dialog_player_more]] / [[panel_player_sheet]] 的取色一致),不随系统主题变色;
 * 只有把手沿用主题的 outline。
 */

/** 「更多」面板第一段的六个入口。 */
enum class PlayerMoreAction {
    SPEED, SUBTITLE, AUDIO, ASPECT, PIP, EXTERNAL, ROTATE, SETTINGS
}

/** 播放设置:快进 / 快退步长候选(秒),与 uiPrefs 的 `player_seek_step` 同源。 */
internal val SEEK_STEP_SECONDS = listOf(5, 10, 15, 30)

/** 快进步长分段文案(与 [SEEK_STEP_SECONDS] 下标一一对应)。 */
/** 步长取值(语言无关,供测试锁定秒数)。 */
internal fun seekStepOptions(): List<String> = SEEK_STEP_SECONDS.map { it.toString() }

/** 步长选项的本地化文案(「5 秒」/「5 s」)。 */
@Composable
internal fun seekStepLabels(): List<String> {
    val format = stringResource(R.string.player_seconds_format)
    return SEEK_STEP_SECONDS.map { String.format(Locale.US, format, it) }
}

/** 步长(秒)→ 分段下标;不在候选里时回落到 10 秒那档。 */
internal fun seekStepIndex(sec: Int): Int = SEEK_STEP_SECONDS.indexOf(sec).takeIf { it >= 0 } ?: 1

/** 手势灵敏度档位文案与倍率(音量 / 亮度每像素的换算系数)。 */
internal val GESTURE_SENS_OPTIONS = listOf("low", "mid", "high")

/** 手势灵敏度选项文案(低 / 中 / 高)。 */
@Composable
internal fun gestureSensLabels(): List<String> = listOf(
    stringResource(R.string.player_sens_low),
    stringResource(R.string.player_sens_mid),
    stringResource(R.string.player_sens_high),
)
internal val GESTURE_SENS_FACTORS = listOf(0.6f, 1f, 1.6f)

/** 长按临时倍速档位(倍率)。1.0x 不算「加速」,所以从 1.5x 起。 */
internal val LONG_PRESS_SPEED_FACTORS = listOf(1.5f, 2f, 3f, 4f)

/** 长按倍速选项文案(1.5x / 2x / 3x / 4x 直接是数字,不走 i18n)。 */
internal fun longPressSpeedLabels(): List<String> = LONG_PRESS_SPEED_FACTORS.map { "${it}x".replace(".0x", "x") }

/** 字幕字号档位文案与相对字号(PlayerView.subtitleView 的 fractionalTextSize)。 */
internal val SUBTITLE_SCALE_OPTIONS = listOf("small", "mid", "large")

/** 字幕字号选项文案(小 / 中 / 大)。 */
@Composable
internal fun subtitleScaleLabels(): List<String> = listOf(
    stringResource(R.string.player_subsize_small),
    stringResource(R.string.player_subsize_mid),
    stringResource(R.string.player_subsize_large),
)
internal val SUBTITLE_SCALE_FRACTIONS = listOf(0.036f, 0.046f, 0.058f)

/** 字幕背景档位:无底 / 半透明 / 实底。 */
internal val SUBTITLE_BG_OPTIONS = listOf("none", "translucent", "solid")

/** 字幕背景选项文案。 */
@Composable
internal fun subtitleBgLabels(): List<String> = listOf(
    stringResource(R.string.player_subtitle_bg_none),
    stringResource(R.string.player_subtitle_bg_translucent),
    stringResource(R.string.player_subtitle_bg_solid),
)

/** 档位索引容错:越界统一回落到默认档(默认档再按范围夹紧)。 */
internal fun clampSettingIndex(index: Int, size: Int, fallback: Int = 0): Int =
    if (index in 0 until size) index else fallback.coerceIn(0, (size - 1).coerceAtLeast(0))

/**
 * 选集搜索:不区分大小写,命中文件路径或显示名都算;
 * 返回**原列表下标**,保证点选后仍能 loadListIndex 到正确的一集。
 */
internal fun searchEpisodes(items: List<Pair<String, String>>, query: String): List<Int> {
    val q = query.trim()
    if (q.isEmpty()) return items.indices.toList()
    return items.indices.filter { i ->
        val (path, name) = items[i]
        name.contains(q, ignoreCase = true) || path.contains(q, ignoreCase = true)
    }
}


/**
 * 选集排序:asc 正序(默认)/ desc 倒序。
 */
internal const val EPISODE_ORDER_ASC = "asc"
internal const val EPISODE_ORDER_DESC = "desc"

/**
 * 选集列表的显示顺序:返回**原始下标**序列,倒序时从最后一集排到第一集。
 * 播放逻辑始终用原始下标,排序只影响展示与自动定位。
 */
internal fun orderedEpisodeIndexes(count: Int, order: String): List<Int> =
    if (order == EPISODE_ORDER_DESC) (count - 1 downTo 0).toList() else (0 until count).toList()

/** 顺序切换:正序 ↔ 倒序。 */
internal fun nextEpisodeOrder(order: String): String =
    if (order == EPISODE_ORDER_DESC) EPISODE_ORDER_ASC else EPISODE_ORDER_DESC

/** 顺序文案资源:正序 / 倒序。 */
internal fun episodeOrderLabelRes(order: String): Int =
    if (order == EPISODE_ORDER_DESC) R.string.player_episode_order_desc else R.string.player_episode_order_asc

/** 选集顺序切换胶囊:显示当前顺序,点按切换;深色浮层用白字。 */
@Composable
internal fun EpisodeOrderChip(
    order: String,
    onToggle: () -> Unit,
    dark: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    val textColor = if (dark) Color(0xE6FFFFFF) else colors.primary
    val borderColor = if (dark) Color(0x33FFFFFF) else colors.outline
    Text(
        text = stringResource(episodeOrderLabelRes(order)),
        color = textColor,
        fontSize = LinNasType.BODY_SMALL.sp,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/**
 * 定时关闭状态 → 分段选中索引:0 不开启 / 1 15 分钟 / 2 30 分钟 / 3 60 分钟 / 4 自定义;
 * -1 表示「播完本集」,此时没有段被选中。
 */
internal fun sleepSegmentIndex(sleepAtEnd: Boolean, sleepMinutes: Int): Int = when {
    sleepAtEnd -> -1
    sleepMinutes == 0 -> 0
    sleepMinutes == 15 -> 1
    sleepMinutes == 30 -> 2
    sleepMinutes == 60 -> 3
    sleepMinutes > 0 -> 4
    else -> 0
}

/** 「自定义」段文案:选中时显示已选时长 h:mm,否则回到默认文案。 */
internal fun sleepCustomLabel(custom: String, segIndex: Int, sleepMinutes: Int): String =
    if (segIndex == 4) String.format(Locale.US, "%d:%02d", sleepMinutes / 60, sleepMinutes % 60) else custom

/** 倍速文案:1.0x / 0.75x(与控制器 updateSpeedButton 同口径)。 */
internal fun speedLabel(speed: Float): String =
    String.format(Locale.US, "%.2fx", speed).replace(".00", ".0")

/** 顶栏倍速 chip 的循环序列:1.0 → 1.25 → 1.5 → 2.0 → 1.0(0.5 / 0.75 仍可由面板选,不进循环)。 */
internal val SPEED_CYCLE: List<Float> = listOf(1.0f, 1.25f, 1.5f, 2.0f)

/** 循环倍速的下一档:非循环值(如 0.5 / 0.75)回到 1.0。 */
internal fun nextCycleSpeed(current: Float): Float =
    SPEED_CYCLE.firstOrNull { it > current + 0.001f } ?: SPEED_CYCLE.first()

private val CardTopDark = Color(0x9E171A20)
private val CardBottomDark = Color(0xC7171A20)
private val CardBorderDark = Color(0x2EFFFFFF)
private val RowFillDark = Color(0x1FFFFFFF)
private val RowBorderDark = Color(0x0AFFFFFF)
private val OptionFillDark = Color(0x33FFFFFF)
private val OptionBorderDark = Color(0x22FFFFFF)
private val SegmentFillDark = Color(0x1FFFFFFF)
private val SegmentUnderlineDark = Color(0xFFF2F2F7)
private val TextStrongDark = Color(0xFFFFFFFF)
private val TextBodyDark = Color(0xE6FFFFFF)
private val TextDimDark = Color(0x99FFFFFF)
private val TextSectionDark = Color(0xB3FFFFFF)
private val IconBodyDark = Color(0xB3FFFFFF)
private val IconStrongDark = Color(0xE6FFFFFF)

/** 深色主题(黑玻璃)卡片配色:历史值原样保留,由 [PlayerGlass] 承载以便浅色主题另出一套。 */
internal fun darkPlayerGlass(): PlayerGlass = PlayerGlass(
    cardTop = CardTopDark,
    cardBottom = CardBottomDark,
    cardBorder = CardBorderDark,
    rowFill = RowFillDark,
    rowBorder = RowBorderDark,
    optionFill = OptionFillDark,
    optionBorder = OptionBorderDark,
    segmentFill = SegmentFillDark,
    segmentUnderline = SegmentUnderlineDark,
    textStrong = TextStrongDark,
    textBody = TextBodyDark,
    textDim = TextDimDark,
    textSection = TextSectionDark,
    iconBody = IconBodyDark,
    iconStrong = IconStrongDark,
)

// 原引用名保持不变:取值改为跟随播放页配色(深色=上面的黑玻璃,浅色=白玻璃)
private val CardTop: Color @Composable get() = playerGlass().cardTop
private val CardBottom: Color @Composable get() = playerGlass().cardBottom
private val CardBorder: Color @Composable get() = playerGlass().cardBorder
private val RowFill: Color @Composable get() = playerGlass().rowFill
private val RowBorder: Color @Composable get() = playerGlass().rowBorder
private val OptionFill: Color @Composable get() = playerGlass().optionFill
private val OptionBorder: Color @Composable get() = playerGlass().optionBorder
private val SegmentFill: Color @Composable get() = playerGlass().segmentFill
private val SegmentUnderline: Color @Composable get() = playerGlass().segmentUnderline
private val TextStrong: Color @Composable get() = playerGlass().textStrong
private val TextBody: Color @Composable get() = playerGlass().textBody
private val TextDim: Color @Composable get() = playerGlass().textDim
private val TextSection: Color @Composable get() = playerGlass().textSection
private val IconBody: Color @Composable get() = playerGlass().iconBody
private val IconStrong: Color @Composable get() = playerGlass().iconStrong

/**
 * 玻璃卡片外壳:圆角 18dp、半透明竖向渐变、1dp 细边、顶部把手;
 * [bottomInsetPx] 是系统手势区高度,叠到底部外边距上,避免最后一行被手势条压住。
 */
@Composable
fun PlayerSheetCard(
    bottomInsetPx: Int = 0,
    modifier: Modifier = Modifier,
    drag: SheetDragState? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val inset = with(LocalDensity.current) { bottomInsetPx.toDp() }
    Column(
        modifier
            .fillMaxWidth()
            .then(if (drag != null) Modifier.sheetDrag(drag) else Modifier)
            .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 8.dp + inset)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(listOf(CardTop, CardBottom)))
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .padding(bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (drag != null) {
            SheetDragHandle(drag)
        } else {
            Box(
                Modifier
                    .padding(top = 10.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(LocalLinNasColors.current.outline),
            )
        }
        content()
    }
}

/** 「更多」面板:六个入口 + 定时关闭分段 + 自动连播 / 后台播放 / 循环播放 / 镜像翻转。 */
@Composable
fun PlayerMoreSheet(
    ui: PlayerUiState,
    bottomInsetPx: Int = 0,
    onAction: (PlayerMoreAction) -> Unit,
    onSleepSeg: (Int) -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onBackground: (Boolean) -> Unit,
    onLoop: (String) -> Unit,
    onMirror: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    drag: SheetDragState? = null,
) {
    PlayerSheetCard(bottomInsetPx, modifier, drag) {
        PlayerMoreSections(ui, onAction, onSleepSeg, onAutoNext, onBackground, onLoop, onMirror)
    }
}

/**
 * 「更多」内容本体:竖屏玻璃卡片与横屏右侧面板共用同一份,
 * 两处的入口格 / 分段 / 开关行尺寸与取色因此天然一致,不存在双源漂移。
 */
@Composable
internal fun ColumnScope.PlayerMoreSections(
    ui: PlayerUiState,
    onAction: (PlayerMoreAction) -> Unit,
    onSleepSeg: (Int) -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onBackground: (Boolean) -> Unit,
    onLoop: (String) -> Unit,
    onMirror: (Boolean) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 4.dp),
    ) {
        val entries = listOf(
            Triple(R.drawable.ic_player_speed, stringResource(R.string.player_more_speed), PlayerMoreAction.SPEED),
            Triple(R.drawable.ic_player_subtitle, stringResource(R.string.player_subtitle), PlayerMoreAction.SUBTITLE),
            Triple(R.drawable.ic_player_audio, stringResource(R.string.player_audio), PlayerMoreAction.AUDIO),
            Triple(R.drawable.ic_player_aspect, stringResource(R.string.player_aspect), PlayerMoreAction.ASPECT),
            Triple(R.drawable.ic_player_pip, stringResource(R.string.player_pip), PlayerMoreAction.PIP),
            Triple(R.drawable.ic_player_external, stringResource(R.string.player_external), PlayerMoreAction.EXTERNAL),
            Triple(R.drawable.ic_rotate, stringResource(R.string.player_rotate_lock), PlayerMoreAction.ROTATE),
            Triple(R.drawable.ic_player_settings, stringResource(R.string.player_settings_title), PlayerMoreAction.SETTINGS),
        )
        entries.chunked(4).forEach { row ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                row.forEach { (icon, label, action) ->
                    MoreCell(icon, label) { onAction(action) }
                }
                // 每行固定四格,补齐空格让图标列对齐(7 个入口 = 4 + 3)
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }

    SectionTitle(stringResource(R.string.player_sleep_timer))
    // 索引与控制器里 SLEEP_PRESETS 一一对应:0/15/30/60 分钟与「自定义」
    val sleepLabels = listOf(
        stringResource(R.string.player_sleep_off),
        stringResource(R.string.player_sleep_15),
        stringResource(R.string.player_sleep_30),
        stringResource(R.string.player_sleep_60),
        ui.sleepCustomLabel,
    )
    SegmentRow(
        options = sleepLabels,
        selected = ui.sleepSeg,
        onSelect = onSleepSeg,
    )

    SwitchRow(
        iconRes = R.drawable.ic_skip_next,
        label = stringResource(R.string.player_autoplay_next),
        checked = ui.autoNext,
        onChecked = onAutoNext,
    )
    SwitchRow(
        iconRes = R.drawable.ic_player_background,
        label = stringResource(R.string.player_background),
        checked = ui.backgroundAudio,
        onChecked = onBackground,
    )
    LoopRow(mode = ui.loopMode, onLoop = onLoop)
    SwitchRow(
        iconRes = R.drawable.ic_player_mirror,
        label = stringResource(R.string.player_mirror),
        checked = ui.mirror,
        onChecked = onMirror,
    )
}

/** 播放失败一类提示:标题 + 说明 + 一组并排按钮(竖屏玻璃卡片版)。 */
@Composable
fun PlayerMessageSheet(
    title: String,
    message: String,
    actions: List<Pair<String, () -> Unit>>,
    bottomInsetPx: Int = 0,
    modifier: Modifier = Modifier,
    drag: SheetDragState? = null,
    onClose: () -> Unit,
) {
    PlayerSheetCard(bottomInsetPx, modifier, drag) {
        SheetHeader(title, onClose)
        PlayerMessageSections(message, actions)
    }
}

/** 提示内容本体(说明文字 + 并排按钮),竖屏卡片与横屏右侧面板共用。 */
@Composable
internal fun ColumnScope.PlayerMessageSections(
    message: String,
    actions: List<Pair<String, () -> Unit>>,
) {
    Text(
        text = message,
        // 正文必须跟随播放页配色(浅色主题下写死半透明白=在白玻璃上完全看不见)
        color = TextBody,
        fontSize = LinNasType.BODY_SMALL.sp,
        lineHeight = 19.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 12.dp),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        actions.forEach { (label, action) ->
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(RowFill)
                    .border(1.dp, RowBorder, RoundedCornerShape(14.dp))
                    .clickable(onClick = action),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = TextStrong,
                    fontSize = LinNasType.BODY.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 卡片顶部行:标题 16sp 加粗 + 36dp 关闭按钮(竖屏弹层 / 二级面板共用)。 */
@Composable
private fun SheetHeader(title: String, onClose: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = TextStrong,
            fontSize = LinNasType.SUBTITLE.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                // 关闭按钮点击区补到 40dp(原 36dp)
                .size(40.dp)
                .clip(RoundedCornerShape(percent = 50))
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.player_close_panel),
                tint = TextStrong,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** 二级单选面板(倍速 / 字幕):标题行 + 若干 48dp 单选行。 */
@Composable
fun PlayerOptionSheet(
    title: String,
    options: List<String>,
    selected: Int,
    bottomInsetPx: Int = 0,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    drag: SheetDragState? = null,
    /** 非空时:选项列表为空(或只有一条占位)就渲染空态,不渲染孤零零的行。 */
    emptyHint: String? = null,
    onClose: () -> Unit,
) {
    PlayerSheetCard(bottomInsetPx, modifier, drag) {
        SheetHeader(title, onClose)
        // 字幕轨可能很多:超过屏幕 62% 就在面板里滚动,不硬撑高
        val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.62f
        if (emptyHint != null && options.size <= 1) {
            Box(Modifier.fillMaxWidth().heightIn(max = maxHeight).padding(vertical = 18.dp)) {
                EmptyStateView(
                    kind = EmptyKind.Media,
                    title = emptyHint,
                    hint = stringResource(R.string.player_no_subtitle_hint),
                    verticalPadding = 0.dp,
                )
            }
            return@PlayerSheetCard
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp, bottom = 8.dp),
        ) {
            options.forEachIndexed { i, label ->
                OptionRow(label = label, selected = i == selected) { onPick(i) }
            }
        }
    }
}

/**
 * 选集搜索框:玻璃卡内(深色)与主题抽屉(浅色)共用一套样式,
 * 命中即过滤列表,点 × 清空。空查询时行为与原来完全一致。
 */
@Composable
private fun EpisodeSearchField(
    query: String,
    onQuery: (String) -> Unit,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    val textColor = if (dark) TextStrong else colors.text
    val hintColor = if (dark) TextDim else colors.textDim
    val fill = if (dark) Color(0x1FFFFFFF) else colors.surfaceHigh
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 4.dp)
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(fill)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_search),
            contentDescription = null,
            tint = hintColor,
            modifier = Modifier.size(16.dp),
        )
        Box(
            Modifier
                .weight(1f)
                .padding(start = 8.dp),
        ) {
            if (query.isEmpty()) {
                Text(text = stringResource(R.string.player_search_episode), color = hintColor, fontSize = LinNasType.BODY_SMALL.sp, maxLines = 1)
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(color = textColor, fontSize = LinNasType.BODY_SMALL.sp),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                // 清空按钮点击区补到 40dp(原 20dp,仅图标大小)
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .clickable { onQuery("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.action_clear_search),
                    tint = hintColor,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** 图标入口一格:26dp 图标 + 12sp 文案,最小宽 64dp、高 64dp、相邻 12dp。 */
@Composable
private fun RowScope.MoreCell(iconRes: Int, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .weight(1f)
            .padding(horizontal = 8.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = IconStrong,
            modifier = Modifier.size(26.dp),
        )
        Text(
            text = label,
            color = IconStrong,
            fontSize = LinNasType.CAPTION.sp,
            maxLines = 1,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** 分段标题:14sp、60% 白,左右 16dp、与上一段留 20dp。 */
@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = TextSection,
        fontSize = LinNasType.BODY.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 20.dp, end = 16.dp),
    )
}

/** 分段行:等宽 40dp,选中 = 30% 白底 + 底部 2dp 下划线 + 白字加粗。 */
@Composable
private fun SegmentRow(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    // 非 Composable 作用域(drawBehind)里不能调 @Composable 取值器,先取出来
    val underline = SegmentUnderline
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 10.dp, end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) SegmentFill else Color.Transparent)
                    .then(
                        if (on) {
                            Modifier.drawBehind {
                                val y = size.height - 1.dp.toPx()
                                drawLine(
                                    color = underline,
                                    start = Offset(8.dp.toPx(), y),
                                    end = Offset(size.width - 8.dp.toPx(), y),
                                    strokeWidth = 2.dp.toPx(),
                                )
                            }
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (on) SegmentUnderline else TextDim,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

/** 开关行:图标 + 文案 + 右侧 MaterialSwitch,整行可点。 */
@Composable
private fun SwitchRow(
    iconRes: Int,
    label: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 8.dp, end = 12.dp)
            .height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(RowFill)
            .border(1.dp, RowBorder, RoundedCornerShape(14.dp))
            .clickable { onChecked(!checked) }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = IconBody,
            modifier = Modifier.size(24.dp),
        )
        Text(
            text = label,
            color = TextBody,
            fontSize = LinNasType.BODY.sp,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = { onChecked(it) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = LocalLinNasColors.current.primary,
                checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = SegmentUnderline,
                uncheckedTrackColor = Color(0x33FFFFFF),
                uncheckedBorderColor = Color(0x1FFFFFFF),
            ),
        )
    }
}

/** 循环播放行:同一行内放三档文字分段(单集 / 列表 / 不循环)。 */
@Composable
private fun LoopRow(mode: String, onLoop: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 8.dp, end = 12.dp)
            .height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(RowFill)
            .border(1.dp, RowBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_player_loop),
            contentDescription = null,
            tint = IconBody,
            modifier = Modifier.size(24.dp),
        )
        Text(
            text = stringResource(R.string.player_loop),
            color = TextBody,
            fontSize = LinNasType.BODY.sp,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        listOf(
            "single" to stringResource(R.string.player_loop_single),
            "list" to stringResource(R.string.player_loop_list),
            "none" to stringResource(R.string.player_loop_none),
        ).forEach { (value, label) ->
            val on = mode == value
            Text(
                text = label,
                color = if (on) TextStrong else TextDim,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onLoop(value) }
                    .padding(6.dp),
            )
        }
    }
}

/** 单选行:48dp、选中 20% 白底 + 细边 + 白字加粗,未选 60% 白 + 点按涟漪。 */
@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 4.dp, end = 12.dp)
            .height(48.dp)
            .clip(shape)
            .background(if (selected) OptionFill else Color.Transparent)
            .then(if (selected) Modifier.border(1.dp, OptionBorder, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label,
            color = if (selected) TextStrong else TextDim,
            fontSize = LinNasType.BODY.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

// ---------------- 横屏右侧面板(阶段 3b) ----------------

/**
 * 横屏右侧面板当前内容。面板外壳(玻璃底 / 宽度 / 滑入滑出)仍是 XML 的
 * [playerMorePanel] / [landEpisodePanel],这里只描述里面装什么。
 */
/**
 * 播放设置内容本体:快进步长 / 手势灵敏度 / 字幕字号三组分段,
 * 竖屏玻璃卡与横屏右侧面板共用同一份,避免两处漂移。
 */
@Composable
internal fun ColumnScope.PlayerSettingsSections(
    seekStepSec: Int,
    gestureSens: Int,
    brightSens: Int,
    longPressIdx: Int,
    subtitleScale: Int,
    subtitleBg: Int,
    onSeekStep: (Int) -> Unit,
    onGestureSens: (Int) -> Unit,
    onBrightSens: (Int) -> Unit,
    onLongPressIdx: (Int) -> Unit,
    onSubtitleScale: (Int) -> Unit,
    onSubtitleBg: (Int) -> Unit,
) {
    SectionTitle(stringResource(R.string.player_settings_seek_step))
    SegmentRow(
        options = seekStepLabels(),
        selected = seekStepIndex(seekStepSec),
        onSelect = onSeekStep,
    )
    SettingHint(stringResource(R.string.player_settings_seek_hint))

    SectionTitle(stringResource(R.string.player_settings_sensitivity))
    SegmentRow(
        options = gestureSensLabels(),
        selected = clampSettingIndex(gestureSens, GESTURE_SENS_OPTIONS.size, 1),
        onSelect = onGestureSens,
    )
    SettingHint(stringResource(R.string.player_settings_sens_hint))

    SectionTitle(stringResource(R.string.player_settings_bright_sens))
    SegmentRow(
        options = gestureSensLabels(),
        selected = clampSettingIndex(brightSens, GESTURE_SENS_OPTIONS.size, 1),
        onSelect = onBrightSens,
    )
    SettingHint(stringResource(R.string.player_settings_bright_hint))

    SectionTitle(stringResource(R.string.player_settings_longpress))
    SegmentRow(
        options = longPressSpeedLabels(),
        selected = clampSettingIndex(longPressIdx, LONG_PRESS_SPEED_FACTORS.size, 1),
        onSelect = onLongPressIdx,
    )
    SettingHint(stringResource(R.string.player_settings_longpress_hint))

    SectionTitle(stringResource(R.string.player_settings_subtitle_size))
    SegmentRow(
        options = subtitleScaleLabels(),
        selected = clampSettingIndex(subtitleScale, SUBTITLE_SCALE_OPTIONS.size, 1),
        onSelect = onSubtitleScale,
    )
    SettingHint(stringResource(R.string.player_settings_subsize_hint))

    SectionTitle(stringResource(R.string.player_settings_subtitle_bg))
    SegmentRow(
        options = subtitleBgLabels(),
        selected = clampSettingIndex(subtitleBg, SUBTITLE_BG_OPTIONS.size, 1),
        onSelect = onSubtitleBg,
    )
    SettingHint(stringResource(R.string.player_settings_subbg_hint))
}

/** 设置项下面的一行灰色说明。 */
@Composable
private fun SettingHint(text: String) {
    Text(
        text = text,
        color = TextDim,
        fontSize = LinNasType.CAPTION.sp,
        modifier = Modifier.padding(start = 16.dp, top = 6.dp, end = 16.dp),
    )
}

/** 竖屏播放设置卡片(与「更多」同一套玻璃外观)。 */
@Composable
fun PlayerSettingsSheet(
    seekStepSec: Int,
    gestureSens: Int,
    brightSens: Int,
    longPressIdx: Int,
    subtitleScale: Int,
    subtitleBg: Int,
    onSeekStep: (Int) -> Unit,
    onGestureSens: (Int) -> Unit,
    onBrightSens: (Int) -> Unit,
    onLongPressIdx: (Int) -> Unit,
    onSubtitleScale: (Int) -> Unit,
    onSubtitleBg: (Int) -> Unit,
    modifier: Modifier = Modifier,
    drag: SheetDragState? = null,
    onClose: () -> Unit,
    bottomInsetPx: Int = 0,
) {
    PlayerSheetCard(bottomInsetPx, modifier, drag) {
        SheetHeader(stringResource(R.string.player_settings_title), onClose)
        Column(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
        ) {
            PlayerSettingsSections(
                seekStepSec = seekStepSec,
                gestureSens = gestureSens,
                brightSens = brightSens,
                longPressIdx = longPressIdx,
                subtitleScale = subtitleScale,
                subtitleBg = subtitleBg,
                onSeekStep = onSeekStep,
                onGestureSens = onGestureSens,
                onBrightSens = onBrightSens,
                onLongPressIdx = onLongPressIdx,
                onSubtitleScale = onSubtitleScale,
                onSubtitleBg = onSubtitleBg,
            )
        }
    }
}

sealed interface LandContent {
    /** 面板已收起(内容同时清空,下次打开重建)。 */
    object None : LandContent
    /** 「更多」:与竖屏卡片同一份内容。 */
    object More : LandContent
    /** 二级单选(倍速 / 字幕)。 */
    data class Options(val title: String, val options: List<String>, val selected: Int, val emptyHint: String? = null) : LandContent
    /** 提示(播放失败):标题 + 说明 + 按钮文案。 */
    data class Message(val title: String, val message: String, val actions: List<String>) : LandContent
    /** 播放设置:数值直接读 [PlayerUiState],点分段回写到控制器。 */
    object Settings : LandContent
}

/** 横屏「更多 / 二级面板」的内容状态;控制器只写这里,Compose 负责渲染。 */
@Stable
class LandSheetState {
    var content by mutableStateOf<LandContent>(LandContent.None)
        internal set
    /** 单选面板的回调(索引)。 */
    var onPick by mutableStateOf<(Int) -> Unit>({})
        internal set
    /** 提示面板的按钮回调(索引)。 */
    var onAction by mutableStateOf<(Int) -> Unit>({})
        internal set
    /** 播放设置回调:(分组 0 步长 / 1 灵敏度 / 2 字幕字号 / 3 字幕背景, 分段下标)。 */
    var onSetting by mutableStateOf<(Int, Int) -> Unit>({ _, _ -> })
        internal set

    fun showMore() {
        content = LandContent.More
    }

    fun showOptions(title: String, options: List<String>, selected: Int, emptyHint: String? = null, onPick: (Int) -> Unit) {
        this.onPick = onPick
        content = LandContent.Options(title, options, selected, emptyHint)
    }

    fun showMessage(title: String, message: String, actions: List<String>, onAction: (Int) -> Unit) {
        this.onAction = onAction
        content = LandContent.Message(title, message, actions)
    }

    fun showSettings(onSetting: (Int, Int) -> Unit) {
        this.onSetting = onSetting
        content = LandContent.Settings
    }

    fun clear() {
        content = LandContent.None
    }
}

/** 横屏选集面板的内容状态(列表 + 当前集 + 点击回调)。 */
@Stable
class LandEpisodesState {
    var items by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set
    var selected by mutableStateOf(-1)
        private set
    var onPick by mutableStateOf<(Int) -> Unit>({})
        internal set

    fun load(items: List<Pair<String, String>>, selected: Int, onPick: (Int) -> Unit) {
        this.items = items
        this.selected = selected
        this.onPick = onPick
    }

    fun clear() {
        items = emptyList()
        selected = -1
    }
}

/** 横屏右侧「更多 / 二级面板」内容:标题行 + 对应内容,尺寸随面板变。 */
@Composable
fun PlayerLandSheet(
    state: LandSheetState,
    ui: PlayerUiState,
    onClose: () -> Unit,
    onAction: (PlayerMoreAction) -> Unit,
    onSleepSeg: (Int) -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onBackground: (Boolean) -> Unit,
    onLoop: (String) -> Unit,
    onMirror: (Boolean) -> Unit,
    onSetting: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        when (val c = state.content) {
            is LandContent.None -> Unit
            is LandContent.More -> {
                LandHeader(stringResource(R.string.player_more), onClose)
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 12.dp),
                ) {
                    PlayerMoreSections(ui, onAction, onSleepSeg, onAutoNext, onBackground, onLoop, onMirror)
                }
            }
            is LandContent.Options -> {
                LandHeader(c.title, onClose)
                if (c.emptyHint != null && c.options.size <= 1) {
                    Box(Modifier.fillMaxSize().padding(vertical = 18.dp)) {
                        EmptyStateView(
                            kind = EmptyKind.Media,
                            title = c.emptyHint,
                            hint = stringResource(R.string.player_no_subtitle_hint),
                        )
                    }
                } else {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 4.dp, bottom = 12.dp),
                    ) {
                        c.options.forEachIndexed { i, label ->
                            OptionRow(label = label, selected = i == c.selected) { state.onPick(i) }
                        }
                    }
                }
            }
            is LandContent.Message -> {
                LandHeader(c.title, onClose)
                Column(Modifier.fillMaxSize()) {
                    PlayerMessageSections(
                        message = c.message,
                        actions = c.actions.mapIndexed { i, label -> label to { state.onAction(i) } },
                    )
                }
            }
            is LandContent.Settings -> {
                LandHeader(stringResource(R.string.player_settings_title), onClose)
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 12.dp),
                ) {
                    PlayerSettingsSections(
                        seekStepSec = ui.seekStepSec,
                        gestureSens = ui.gestureSens,
                        brightSens = ui.brightSens,
                        longPressIdx = ui.longPressIdx,
                        subtitleScale = ui.subtitleScale,
                        subtitleBg = ui.subtitleBg,
                        onSeekStep = { onSetting(0, it) },
                        onGestureSens = { onSetting(1, it) },
                        onBrightSens = { onSetting(4, it) },
                        onLongPressIdx = { onSetting(5, it) },
                        onSubtitleScale = { onSetting(2, it) },
                        onSubtitleBg = { onSetting(3, it) },
                    )
                }
            }
        }
    }
}

/** 横屏右侧选集面板:标题行 + 可滚动列表(打开时自动滚到当前集)。 */
@Composable
fun PlayerLandEpisodes(
    state: LandEpisodesState,
    title: String,
    order: String,
    thumbUrlOf: (String) -> String,
    onToggleOrder: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
) {
    val listState = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    val orderIdx = remember(state.items, order) { orderedEpisodeIndexes(state.items.size, order) }
    val shown = remember(state.items, query, order) {
        val hits = searchEpisodes(state.items, query).toSet()
        orderIdx.filter { it in hits }
    }
    LaunchedEffect(state.items, state.selected, order) {
        val pos = shown.indexOf(state.selected)
        if (pos >= 0) listState.scrollToItem(pos)
    }
    Column(modifier.fillMaxSize()) {
        LandHeader(title, onClose, trailing = { EpisodeOrderChip(order, onToggleOrder, dark = LocalPlayerPalette.current.dark) })
        EpisodeSearchField(query = query, onQuery = { query = it }, dark = LocalPlayerPalette.current.dark)
        if (shown.isEmpty()) {
            EmptyStateView(
                kind = EmptyKind.Media,
                title = stringResource(R.string.player_no_match),
                hint = stringResource(R.string.player_no_match_hint),
                verticalPadding = 18.dp,
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(shown.size, key = { pos -> shown[pos] }) { pos ->
                val index = shown[pos]
                PlayerEpisodeRow(
                    index = index,
                    item = state.items[index],
                    selected = index == state.selected,
                    thumbUrlOf = thumbUrlOf,
                    onClick = { state.onPick(index) },
                )
            }
        }
    }
}

/** 面板标题行:15sp 加粗白字 + 36dp 关闭按钮(与 XML 版 panelMoreTitle 同尺寸)。 */
@Composable
private fun LandHeader(
    title: String,
    onClose: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = TextStrong,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
        Box(
            Modifier
                // 关闭按钮点击区补到 40dp(原 36dp)
                .size(40.dp)
                .clip(RoundedCornerShape(percent = 50))
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.player_close_panel),
                tint = TextStrong,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** 选集行:序号 28dp + 封面 72×42dp + 名称两行 + 「播放中」标记,行高至少 56dp。 */
@Composable
private fun PlayerEpisodeRow(
    index: Int,
    item: Pair<String, String>,
    selected: Boolean,
    thumbUrlOf: (String) -> String,
    onClick: () -> Unit,
    onDark: Boolean = true,
) {
    // 横屏浮层恒为深色底,固定白字;竖屏底部抽屉跟随主题色
    val colors = LocalLinNasColors.current
    val nameColor = if (onDark) {
        if (selected) TextStrong else TextBody
    } else {
        if (selected) colors.primary else colors.text
    }
    val indexColor = if (onDark) {
        if (selected) TextStrong else Color(0x80FFFFFF)
    } else {
        if (selected) colors.primary else colors.textDim
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = (index + 1).toString(),
            color = indexColor,
            fontSize = LinNasType.BODY_SMALL.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(28.dp),
        )
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundResource(R.drawable.bg_player_action)
                }
            },
            update = { view ->
                // 服务端 ffmpeg 抽帧;失败时留深色底,不闪白
                view.loadThumb(thumbUrlOf(item.first))
            },
            modifier = Modifier
                .padding(start = 8.dp)
                .size(width = 72.dp, height = 42.dp)
                .clip(RoundedCornerShape(10.dp)),
        )
        Text(
            text = item.second,
            color = nameColor,
            fontSize = LinNasType.BODY.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        if (selected) {
            Text(
                text = stringResource(R.string.player_now_playing),
                color = if (onDark) Color(0xFFF2F2F7) else colors.primary,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}
/**
 * 竖屏选集底部抽屉(阶段3c):与横屏面板共用 [PlayerEpisodeRow],但底色跟随主题、
 * 顶部 20dp 圆角,对应原 `dialog_player_sheet.xml` + EpisodeAdapter 的视觉。
 *
 * 列表整体高度受屏幕 62% 约束并自行滚动,避免长列表把抽屉顶出屏幕。
 */
@Composable
fun PlayerEpisodesSheet(
    title: String,
    items: List<Pair<String, String>>,
    selected: Int,
    order: String,
    thumbUrlOf: (String) -> String,
    onPick: (Int) -> Unit,
    onToggleOrder: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
    bottomInsetPx: Int = 0,
    drag: SheetDragState? = null,
) {
    val colors = LocalLinNasColors.current
    val inset = with(LocalDensity.current) { bottomInsetPx.toDp() }
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val listState = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    val orderIdx = remember(items, order) { orderedEpisodeIndexes(items.size, order) }
    val shown = remember(items, query, order) {
        val hits = searchEpisodes(items, query).toSet()
        orderIdx.filter { it in hits }
    }
    LaunchedEffect(items, selected, order) {
        val pos = shown.indexOf(selected)
        if (pos >= 0) listState.scrollToItem(pos)
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(if (drag != null) Modifier.sheetDrag(drag) else Modifier)
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(colors.surface)
            .padding(bottom = 12.dp + inset),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (drag != null) {
            SheetDragHandle(drag)
        } else {
            Box(
                Modifier
                    .padding(top = 10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(colors.outline),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, top = 14.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            EpisodeOrderChip(order, onToggleOrder, modifier = Modifier.padding(end = 4.dp))
            Box(
                modifier = Modifier
                    // 关闭按钮点击区补到 40dp(原 36dp)
                    .size(40.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClick = onClose)
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.player_close),
                    tint = colors.text,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        EpisodeSearchField(query = query, onQuery = { query = it }, dark = false)
        if (shown.isEmpty()) {
            EmptyStateView(
                kind = EmptyKind.Media,
                title = stringResource(R.string.player_no_match),
                hint = stringResource(R.string.player_no_match_hint),
                verticalPadding = 18.dp,
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.heightIn(max = screenH * 0.52f),
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            items(shown.size, key = { pos -> shown[pos] }) { pos ->
                val index = shown[pos]
                PlayerEpisodeRow(
                    index = index,
                    item = items[index],
                    selected = index == selected,
                    thumbUrlOf = thumbUrlOf,
                    onClick = { onPick(index) },
                    onDark = false,
                )
            }
        }
    }
}

/**
 * 竖屏详情页的选集列表(阶段3c):吃满父容器(原 `rv_episodes`,0dp + weight=1),
 * 自身滚动、打开时定位到正在播放的一集。
 */
@Composable
fun PlayerEpisodeList(
    items: List<Pair<String, String>>,
    selected: Int,
    order: String,
    thumbUrlOf: (String) -> String,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val orderIdx = remember(items, order) { orderedEpisodeIndexes(items.size, order) }
    LaunchedEffect(items, selected, order) {
        val pos = orderIdx.indexOf(selected)
        if (pos >= 0) listState.scrollToItem(pos)
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        items(orderIdx.size, key = { pos -> orderIdx[pos] }) { pos ->
            val index = orderIdx[pos]
            PlayerEpisodeRow(
                index = index,
                item = items[index],
                selected = index == selected,
                thumbUrlOf = thumbUrlOf,
                onClick = { onPick(index) },
                onDark = false,
            )
        }
    }
}
