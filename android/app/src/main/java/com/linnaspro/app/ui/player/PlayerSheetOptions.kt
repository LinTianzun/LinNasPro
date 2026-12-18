package com.linnaspro.app.ui.player

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import java.util.Locale
import kotlin.collections.listOf


/** 「更多」面板第一段的六个入口。 */
enum class PlayerMoreAction {
    SPEED, SUBTITLE, QUALITY, FILTER, AUDIO, ASPECT, PIP, EXTERNAL, ROTATE, SETTINGS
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
    val textColor = if (dark) colors.text else colors.primary
    val borderColor = colors.outline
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
