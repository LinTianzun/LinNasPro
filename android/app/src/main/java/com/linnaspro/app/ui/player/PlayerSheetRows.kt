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
@Composable
internal fun SheetHeader(title: String, onClose: () -> Unit) {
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
internal fun EpisodeSearchField(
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
internal fun RowScope.MoreCell(iconRes: Int, label: String, onClick: () -> Unit) {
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

/** 宽卡片入口:图标 + 标题 + 当前值副文案,用于「画面」这类带状态的独立选项。 */
@Composable
internal fun RowScope.MoreStateCard(
    iconRes: Int,
    title: String,
    value: String,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    val colors = LocalLinNasColors.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .weight(1f)
            .height(60.dp)
            .clip(shape)
            .background(if (active) colors.primary.copy(alpha = 0.14f) else OptionFill)
            .border(1.dp, if (active) colors.primary.copy(alpha = 0.55f) else OptionBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (active) colors.primary else IconStrong,
            modifier = Modifier.size(22.dp),
        )
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(
                text = title,
                color = TextStrong,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                // 浅色主题下 primary 叠在 14% 强调底上对比度不足(约 4.0:1);选中值改用正文色,
                // 仍由图标 / 描边 / 加粗标题表达选中态。
                color = if (active) TextBody else TextDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** 分段标题:14sp、60% 白,左右 16dp、与上一段留 20dp。 */
@Composable
internal fun SectionTitle(text: String) {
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
internal fun SegmentRow(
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
internal fun SwitchRow(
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
internal fun LoopRow(mode: String, onLoop: (String) -> Unit) {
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
internal fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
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
internal fun SettingHint(text: String) {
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
