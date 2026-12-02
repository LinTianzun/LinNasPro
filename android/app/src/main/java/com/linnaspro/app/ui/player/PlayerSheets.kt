package com.linnaspro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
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
    SPEED, SUBTITLE, ASPECT, PIP, EXTERNAL, ROTATE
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
internal fun sleepCustomLabel(segIndex: Int, sleepMinutes: Int): String =
    if (segIndex == 4) String.format(Locale.US, "%d:%02d", sleepMinutes / 60, sleepMinutes % 60) else "自定义"

/** 倍速文案:1.0x / 0.75x(与控制器 updateSpeedButton 同口径)。 */
internal fun speedLabel(speed: Float): String =
    String.format(Locale.US, "%.2fx", speed).replace(".00", ".0")

private val CardTop = Color(0x9E171A20)
private val CardBottom = Color(0xC7171A20)
private val CardBorder = Color(0x2EFFFFFF)
private val RowFill = Color(0x1FFFFFFF)
private val RowBorder = Color(0x0AFFFFFF)
private val OptionFill = Color(0x33FFFFFF)
private val OptionBorder = Color(0x22FFFFFF)
private val SegmentFill = Color(0x1FFFFFFF)
private val SegmentUnderline = Color(0xFFF2F2F7)
private val TextStrong = Color(0xFFFFFFFF)
private val TextBody = Color(0xE6FFFFFF)
private val TextDim = Color(0x99FFFFFF)
private val TextSection = Color(0xB3FFFFFF)
private val IconBody = Color(0xB3FFFFFF)
private val IconStrong = Color(0xE6FFFFFF)

/**
 * 玻璃卡片外壳:圆角 18dp、半透明竖向渐变、1dp 细边、顶部把手;
 * [bottomInsetPx] 是系统手势区高度,叠到底部外边距上,避免最后一行被手势条压住。
 */
@Composable
fun PlayerSheetCard(
    bottomInsetPx: Int = 0,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val inset = with(LocalDensity.current) { bottomInsetPx.toDp() }
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 8.dp + inset)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(listOf(CardTop, CardBottom)))
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .padding(bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .padding(top = 10.dp)
                .width(36.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(LocalLinNasColors.current.outline),
        )
        content()
    }
}

/** 「更多」面板:六个入口 + 定时关闭分段 + 自动连播 / 循环播放 / 镜像翻转三行。 */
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
) {
    PlayerSheetCard(bottomInsetPx, modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, top = 4.dp),
        ) {
            val entries = listOf(
                Triple(R.drawable.ic_player_speed, "倍速播放", PlayerMoreAction.SPEED),
                Triple(R.drawable.ic_player_subtitle, "字幕", PlayerMoreAction.SUBTITLE),
                Triple(R.drawable.ic_player_aspect, "画面比例", PlayerMoreAction.ASPECT),
                Triple(R.drawable.ic_player_pip, "画中画", PlayerMoreAction.PIP),
                Triple(R.drawable.ic_player_external, "外部播放器", PlayerMoreAction.EXTERNAL),
                Triple(R.drawable.ic_rotate, "锁定横屏", PlayerMoreAction.ROTATE),
            )
            entries.chunked(3).forEach { row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    row.forEach { (icon, label, action) ->
                        MoreCell(icon, label) { onAction(action) }
                    }
                    // 每行固定三格,补齐空格让图标列对齐(当前 6 个入口正好两整行)
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        SectionTitle("定时关闭")
        // 索引与控制器里 SLEEP_PRESETS 一一对应:0/15/30/60 分钟与「自定义」
        val sleepLabels = listOf("不开启", "15:00", "30:00", "60:00", ui.sleepCustomLabel)
        SegmentRow(
            options = sleepLabels,
            selected = ui.sleepSeg,
            onSelect = onSleepSeg,
        )

        SwitchRow(
            iconRes = R.drawable.ic_skip_next,
            label = "自动连播",
            checked = ui.autoNext,
            onChecked = onAutoNext,
        )
        SwitchRow(
            iconRes = R.drawable.ic_player_background,
            label = "后台播放",
            checked = ui.backgroundAudio,
            onChecked = onBackground,
        )
        LoopRow(mode = ui.loopMode, onLoop = onLoop)
        SwitchRow(
            iconRes = R.drawable.ic_player_mirror,
            label = "镜像翻转",
            checked = ui.mirror,
            onChecked = onMirror,
        )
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
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PlayerSheetCard(bottomInsetPx, modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = TextStrong,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "关闭面板",
                    tint = TextStrong,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        // 字幕轨可能很多:超过屏幕 62% 就在面板里滚动,不硬撑高
        val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.62f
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

/** 图标入口一格:26dp 图标 + 12sp 文案,最小宽 64dp、高 64dp、相邻 12dp。 */
@Composable
private fun RowScope.MoreCell(iconRes: Int, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .weight(1f)
            .padding(horizontal = 6.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(12.dp))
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
            fontSize = 12.sp,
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
        fontSize = 14.sp,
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
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) SegmentFill else Color.Transparent)
                    .then(
                        if (on) {
                            Modifier.drawBehind {
                                val y = size.height - 1.dp.toPx()
                                drawLine(
                                    color = SegmentUnderline,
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
                    fontSize = 13.sp,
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
            .clip(RoundedCornerShape(12.dp))
            .background(RowFill)
            .border(1.dp, RowBorder, RoundedCornerShape(12.dp))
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
            fontSize = 14.sp,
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
            .clip(RoundedCornerShape(12.dp))
            .background(RowFill)
            .border(1.dp, RowBorder, RoundedCornerShape(12.dp))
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
            text = "循环播放",
            color = TextBody,
            fontSize = 14.sp,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        listOf("single" to "单集循环", "list" to "列表循环", "none" to "不循环").forEach { (value, label) ->
            val on = mode == value
            Text(
                text = label,
                color = if (on) TextStrong else TextDim,
                fontSize = 13.sp,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onLoop(value) }
                    .padding(6.dp),
            )
        }
    }
}

/** 单选行:48dp、选中 20% 白底 + 细边 + 白字加粗,未选 60% 白 + 点按涟漪。 */
@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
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
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}
