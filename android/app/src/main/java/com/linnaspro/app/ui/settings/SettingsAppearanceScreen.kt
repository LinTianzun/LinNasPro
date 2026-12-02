package com.linnaspro.app.ui.settings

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LocalLinNasColors
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource

/** 设置 →「传输与外观」二级页的状态(上传限速 + 当前配色)。 */
@Stable
class SettingsAppearanceState {
    var limitOn by mutableStateOf(false)
    var limitText by mutableStateOf("1024")
    var themeIndex by mutableIntStateOf(0)
    /** 应用语言标签:空串表示跟随系统。 */
    var languageTag by mutableStateOf("")
}

/** 限速提示词条(文案在 strings.xml,测试只断言词条)。 */
@StringRes
internal fun uploadLimitHintRes(on: Boolean): Int =
    if (on) R.string.settings_upload_limit_hint_on else R.string.settings_upload_limit_hint_off

/** 限速值校验:1–1048576 KB/s,非法返回 null。 */
internal fun parseUploadLimitKbps(text: String): Long? {
    val kbps = text.trim().toLongOrNull() ?: return null
    return if (kbps in 1..1_048_576L) kbps else null
}

/** 应用语言候选:空串 = 跟随系统。 */
internal val LANGUAGE_TAGS = listOf("", "zh-CN", "en")

/** 语言选项文案。 */
@StringRes
internal fun languageLabelRes(tag: String): Int = when (tag) {
    "zh-CN" -> R.string.lang_zh
    "en" -> R.string.lang_en
    else -> R.string.lang_system
}

/** 把 AppCompat 返回的语言列表归一成候选标签(只认中/英,其余按跟随系统显示)。 */
internal fun normalizeLanguageTag(tags: String): String {
    val first = tags.split(',').firstOrNull()?.trim()?.lowercase().orEmpty()
    return when {
        first.startsWith("zh") -> "zh-CN"
        first.startsWith("en") -> "en"
        else -> ""
    }
}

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
    onLimitToggle: (Boolean) -> Unit,
    onLimitText: (String) -> Unit,
    onSaveLimit: () -> Unit,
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
                        Text(stringResource(R.string.settings_language), fontSize = 15.sp, color = colors.text)
                        Text(
                            stringResource(R.string.settings_language_sub),
                            fontSize = 12.sp,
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

        SettingsSectionTitle(stringResource(R.string.settings_section_transfer), Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsIconTile(R.drawable.ic_upload)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(stringResource(R.string.settings_upload_limit), fontSize = 15.sp, color = colors.text)
                        Text(
                            stringResource(uploadLimitHintRes(state.limitOn)),
                            fontSize = 12.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Switch(checked = state.limitOn, onCheckedChange = onLimitToggle)
                }
                if (state.limitOn) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = state.limitText,
                            onValueChange = onLimitText,
                            singleLine = true,
                            label = { Text(stringResource(R.string.settings_upload_limit_value), fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onSaveLimit, modifier = Modifier.padding(start = 8.dp)) {
                            Text(stringResource(R.string.settings_save), fontSize = 13.sp, color = colors.primary)
                        }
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
                        Text(stringResource(R.string.settings_theme), fontSize = 15.sp, color = colors.text)
                        Text(
                            stringResource(R.string.settings_theme_sub),
                            fontSize = 12.sp,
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
            fontSize = 14.sp,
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
                    .background(swatch)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) colors.primary else colors.outline,
                        shape = RoundedCornerShape(14.dp),
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 10.dp, end = 10.dp, bottom = 8.dp)
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(accent),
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
            text = theme.label,
            fontSize = 14.sp,
            color = if (selected) colors.primary else colors.textDim,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
