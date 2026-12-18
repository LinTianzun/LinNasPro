package com.linnaspro.app.ui.settings
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LocalLinNasColors
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource

/**
 * 设置 →「外观」分区的状态(配色 + 语言)。
 *
 * 上传限速已迁到「传输」分区([SettingsTransferScreen]),状态与校验规则在 [SettingsLogic]。
 */
@Stable
class SettingsAppearanceState {
    var themeIndex by mutableIntStateOf(0)
    /** 应用语言标签:空串表示跟随系统。 */
    var languageTag by mutableStateOf("")
}

/** 应用语言候选:空串 = 跟随系统(与 [SettingsLogic.LANGUAGE_KEYS] 同源)。 */
internal val LANGUAGE_TAGS = SettingsLogic.LANGUAGE_KEYS

/** 语言选项文案。 */
@StringRes
internal fun languageLabelRes(tag: String): Int = when (tag) {
    "zh-CN" -> R.string.lang_zh
    "en" -> R.string.lang_en
    else -> R.string.lang_system
}

/** 把 AppCompat 返回的语言列表归一成候选标签(只认中/英,其余按跟随系统显示)。 */
internal fun normalizeLanguageTag(tags: String): String = SettingsLogic.languageKeyFor(tags)

/** 主题色块每行 5 个(与原实现一致)。 */
internal const val THEME_GRID_COLUMNS = 5

/** 按每行 5 个切分主题下标,供横向滚动的多行网格使用。 */
internal fun themeGridRows(total: Int): List<IntRange> {
    if (total <= 0) return emptyList()
    return (0 until total step THEME_GRID_COLUMNS).map { it until minOf(it + THEME_GRID_COLUMNS, total) }
}

@Composable
fun SettingsAppearanceScreen(
    state: SettingsAppearanceState,
    onPickTheme: (Int) -> Unit,
    onPickLanguage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(stringResource(R.string.settings_section_language), Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsIconTile(R.drawable.ic_globe)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(stringResource(R.string.settings_language), fontSize = LinNasType.BODY.sp, color = colors.text)
                        Text(
                            stringResource(R.string.settings_language_sub),
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Column(Modifier.padding(top = 10.dp)) {
                    LANGUAGE_TAGS.forEachIndexed { index, tag ->
                        if (index > 0) SettingsRowDivider(inset = 8.dp)
                        LanguageRow(tag = tag, selected = tag == state.languageTag) { onPickLanguage(tag) }
                    }
                }
            }
        }

        SettingsSectionTitle(stringResource(R.string.settings_section_appearance), Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsIconTile(R.drawable.ic_theme)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(stringResource(R.string.settings_theme), fontSize = LinNasType.BODY.sp, color = colors.text)
                        Text(
                            stringResource(R.string.settings_theme_sub),
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                ThemeGrid(
                    themes = ThemeStore.all,
                    selected = state.themeIndex,
                    onPick = onPickTheme,
                    modifier = Modifier.padding(top = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun LanguageRow(tag: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(languageLabelRes(tag)),
            fontSize = LinNasType.BODY.sp,
            color = if (selected) colors.primary else colors.text,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                painter = painterResource(R.drawable.ic_sheet_check),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ThemeGrid(
    themes: List<ThemeStore.T>,
    selected: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        themeGridRows(themes.size).forEachIndexed { rowIndex, range ->
            val scroll = rememberScrollState()
            LaunchedEffect(selected, themes.size) {
                if (selected in range) {
                    val cell = 84
                    val target = (selected - range.first) * cell - (scroll.maxValue - cell) / 2
                    scroll.animateScrollTo(target.coerceAtLeast(0))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scroll)
                    .padding(top = if (rowIndex > 0) 10.dp else 0.dp),
            ) {
                range.forEach { index ->
                    ThemeCell(
                        theme = themes[index],
                        selected = index == selected,
                        onClick = { onPick(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeCell(theme: ThemeStore.T, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    val swatch = colorResource(theme.swatch)
    val accent = colorResource(theme.primary)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(84.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        Box(Modifier.size(width = 72.dp, height = 46.dp)) {
            Box(
                modifier = Modifier
                    .size(width = 72.dp, height = 46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                colorResource(theme.surfaceHigh),
                                colorResource(theme.surface),
                            ),
                        ),
                    )
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) colors.primary else colors.outline,
                        shape = RoundedCornerShape(14.dp),
                    ),
            ) {
                // 迷你预览:顶栏条 + 两行列表 + 底部主色条,让主题差异一眼可辨
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 7.dp)
                        .size(width = 52.dp, height = 7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(accent),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 10.dp)
                        .size(width = 30.dp, height = 4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colorResource(theme.text).copy(alpha = 0.55f)),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 10.dp, top = 9.dp)
                        .size(width = 42.dp, height = 4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colorResource(theme.text).copy(alpha = 0.35f)),
                )
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(colors.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sheet_check),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        Text(
            text = stringResource(theme.labelRes),
            fontSize = LinNasType.BODY.sp,
            color = if (selected) colors.primary else colors.textDim,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
