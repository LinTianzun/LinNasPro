package com.linnaspro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.player.FilterKind
import com.linnaspro.app.player.FilterPreset
import com.linnaspro.app.player.filterPresetsFor
import com.linnaspro.app.player.formatFilterValue
import com.linnaspro.app.player.matchesFilterPreset
import com.linnaspro.app.player.snapFilterSliderValue
import com.linnaspro.app.ui.sheet.SheetDragState

/**
 * 播放器滤镜(T08)竖屏底部弹层:与清晰度卡片同一套玻璃容器 / 标题 / 共享拖拽把手。
 */
@Composable
internal fun FilterSheet(
    ui: PlayerUiState,
    bottomInsetPx: Int = 0,
    drag: SheetDragState? = null,
    onPickPreset: (String) -> Unit,
    onValue: (FilterKind, Double) -> Unit,
    onApply: () -> Unit,
    onReset: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    PlayerSheetCard(bottomInsetPx, drag = drag) {
        SheetHeader(stringResource(R.string.player_filter_title), onClose)
        FilterSections(
            ui = ui,
            onPickPreset = onPickPreset,
            onValue = onValue,
            onApply = onApply,
            onReset = onReset,
            onClear = onClear,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 竖屏玻璃卡与横屏右侧面板共用的滤镜内容:预设行 + 9 条滑杆 + 重置 / 应用。
 * 高度上限与清晰度面板一致(屏高 62%),内容超出时在面板内滚动。
 */
@Composable
internal fun FilterSections(
    ui: PlayerUiState,
    onPickPreset: (String) -> Unit,
    onValue: (FilterKind, Double) -> Unit,
    onApply: () -> Unit,
    onReset: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.62f
    val enabled = !ui.filterApplying
    val activeProfile = ui.qualityProfiles.firstOrNull { it.id == ui.qualityProfileId }
    val filterActive = activeProfile != null && activeProfile.filters.isNotEmpty()
    Column(
        modifier
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 8.dp),
    ) {
        if (ui.filterError.isNotBlank()) {
            Text(
                text = ui.filterError,
                color = LocalLinNasColors.current.danger,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        Text(
            text = stringResource(R.string.player_filter_presets),
            color = TextDim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 6.dp),
        )
        // 优先服务端下发的滤镜预设(管理端增改预设两端同步),未下发时回退本地内置预设。
        val presets = filterPresetsFor(ui.qualityProfiles)
        presets.chunked(3).forEach { row ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEach { preset ->
                    FilterPresetChip(
                        preset = preset,
                        selected = matchesFilterPreset(ui.filterParams, preset),
                        enabled = enabled,
                        onClick = { onPickPreset(preset.id) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.player_filter_adjust),
            color = TextDim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
        )
        FilterKind.ordered.forEach { kind ->
            FilterSliderRow(
                kind = kind,
                value = ui.filterParams[kind] ?: kind.neutral,
                enabled = enabled,
                onValue = onValue,
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterActionButton(
                label = stringResource(R.string.player_filter_clear),
                primary = false,
                enabled = enabled && filterActive,
                onClick = onClear,
                modifier = Modifier.weight(1f),
            )
            FilterActionButton(
                label = stringResource(R.string.player_filter_reset),
                primary = false,
                enabled = enabled,
                onClick = onReset,
                modifier = Modifier.weight(1f),
            )
            FilterActionButton(
                label = stringResource(
                    if (ui.filterApplying) R.string.player_filter_applying else R.string.player_filter_apply,
                ),
                primary = true,
                enabled = enabled,
                onClick = onApply,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun FilterPresetChip(
    preset: FilterPreset,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val colors = LocalLinNasColors.current
    Box(
        modifier
            .height(34.dp)
            .clip(shape)
            .background(if (selected) colors.primary else OptionFill)
            .then(if (selected) Modifier else Modifier.border(1.dp, OptionBorder, shape))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (preset.nameRes != 0) stringResource(preset.nameRes) else preset.label,
            color = if (selected) colors.onPrimary else TextStrong,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

@Composable
private fun FilterSliderRow(
    kind: FilterKind,
    value: Double,
    enabled: Boolean,
    onValue: (FilterKind, Double) -> Unit,
) {
    val colors = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(kind.labelRes),
                color = TextStrong,
                fontSize = LinNasType.BODY_SMALL.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatFilterValue(kind, value),
                color = TextDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { raw -> onValue(kind, snapFilterSliderValue(kind, raw.toDouble())) },
            enabled = enabled,
            valueRange = kind.min.toFloat()..kind.max.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = colors.primary,
                activeTrackColor = colors.primary,
                inactiveTrackColor = OptionBorder,
                disabledThumbColor = colors.outline,
                disabledActiveTrackColor = colors.outline,
                disabledInactiveTrackColor = OptionBorder,
            ),
            modifier = Modifier.fillMaxWidth().height(30.dp),
        )
    }
}

@Composable
private fun FilterActionButton(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val colors = LocalLinNasColors.current
    Box(
        modifier
            .height(42.dp)
            .clip(shape)
            .background(if (primary) colors.primary else OptionFill)
            .then(if (primary) Modifier else Modifier.border(1.dp, OptionBorder, shape))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (primary) colors.onPrimary else TextStrong,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
