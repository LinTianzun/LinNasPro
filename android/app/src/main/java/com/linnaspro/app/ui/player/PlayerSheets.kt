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
 * (与 `dialog_player_more` / `panel_player_sheet` 的取色一致),不随系统主题变色;
 * 只有把手沿用主题的 outline。
 */

// 原引用名保持不变:取值改为跟随播放页配色(深色=上面的黑玻璃,浅色=白玻璃)
internal val CardTop: Color @Composable get() = playerGlass().cardTop
internal val CardBottom: Color @Composable get() = playerGlass().cardBottom
internal val CardBorder: Color @Composable get() = playerGlass().cardBorder
internal val RowFill: Color @Composable get() = playerGlass().rowFill
internal val RowBorder: Color @Composable get() = playerGlass().rowBorder
internal val OptionFill: Color @Composable get() = playerGlass().optionFill
internal val OptionBorder: Color @Composable get() = playerGlass().optionBorder
internal val SegmentFill: Color @Composable get() = playerGlass().segmentFill
internal val SegmentUnderline: Color @Composable get() = playerGlass().segmentUnderline
internal val TextStrong: Color @Composable get() = playerGlass().textStrong
internal val TextBody: Color @Composable get() = playerGlass().textBody
internal val TextDim: Color @Composable get() = playerGlass().textDim
internal val TextSection: Color @Composable get() = playerGlass().textSection
internal val IconBody: Color @Composable get() = playerGlass().iconBody
internal val IconStrong: Color @Composable get() = playerGlass().iconStrong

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
        // 清晰度与滤镜是「画面」类设置,单独成一组带当前值的卡片,不再和
        // 倍速/字幕/画中画等工具一起挤在四列图标格里。
        val filterActive = ui.qualityProfiles
            .firstOrNull { it.id == ui.qualityProfileId }
            ?.filters?.isNotEmpty() == true
        SectionTitle(stringResource(R.string.player_visual_section))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MoreStateCard(
                iconRes = R.drawable.ic_player_quality,
                title = stringResource(R.string.player_quality_title),
                value = ui.quality.ifBlank { stringResource(R.string.player_quality_original) },
                active = ui.qualityProfileId.isNotBlank() && ui.qualityProfileId != "original",
                onClick = { onAction(PlayerMoreAction.QUALITY) },
            )
            MoreStateCard(
                iconRes = R.drawable.ic_player_filter,
                title = stringResource(R.string.player_filter_title),
                value = stringResource(
                    if (filterActive) R.string.player_filter_status_on else R.string.player_filter_status_off,
                ),
                active = filterActive,
                onClick = { onAction(PlayerMoreAction.FILTER) },
            )
        }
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
                // 每行固定四格,补齐空格让图标列对齐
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
