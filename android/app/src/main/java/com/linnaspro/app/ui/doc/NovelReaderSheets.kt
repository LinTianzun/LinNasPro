package com.linnaspro.app.ui.doc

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.DocParseWarning
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** 阅读器统一底部抽屉类型。 */
enum class ReaderDrawer { Toc, Bookmarks, Appearance, Operation, Search, Audio }

/** 外观抽屉的四个子面板。 */
enum class AppearanceSub { Font, Paragraph, Screen, Theme }

/** 查找结果片段高亮(和阅读正文里的关键词高亮共用同一套匹配口径)。 */
fun highlightSnippet(text: String, keyword: String, color: Color): AnnotatedString {
    val k = keyword.trim()
    if (k.isEmpty()) return AnnotatedString(text)
    val lower = text.lowercase(Locale.ROOT)
    val lk = k.lowercase(Locale.ROOT)
    if (lk.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var from = 0
        while (from < text.length) {
            val at = lower.indexOf(lk, from)
            if (at < 0) {
                append(text.substring(from))
                break
            }
            if (at > from) append(text.substring(from, at))
            val end = (at + k.length).coerceAtMost(text.length)
            withStyle(
                SpanStyle(
                    color = color,
                    fontWeight = FontWeight.Bold,
                    background = color.copy(alpha = 0.16f),
                ),
            ) {
                append(text.substring(at, end))
            }
            from = end
            if (from >= text.length) break
            if (k.isEmpty()) break
        }
    }
}

@Composable
private fun ReaderWideButton(
    text: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    borderColor: Color? = null,
    enabled: Boolean = true,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .height(44.dp)
            .linPressScale(interaction, pressedScale = 0.98f)
            .clip(shape)
            .background(if (enabled) bg else bg.copy(alpha = 0.45f))
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null) {
                if (enabled) Haptics.tap(view)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) fg else fg.copy(alpha = 0.55f),
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SegTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    colors: NovelColors,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(11.dp)
    val interaction = rememberPressSource()
    val view = LocalView.current
    Box(
        modifier = modifier
            .height(38.dp)
            .linPressScale(interaction, pressedScale = 0.97f)
            .clip(shape)
            .background(if (selected) colors.accentSoft else Color.Transparent)
            .then(if (selected) Modifier.border(1.dp, colors.accent.copy(alpha = 0.55f), shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.selection(view)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) colors.accent else colors.dim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    colors: NovelColors,
) {
    val view = LocalView.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = desc,
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                lineHeight = LinNasType.OVERLINE.sp * 1.45f,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                Haptics.selection(view)
                onChange(it)
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.dim,
                uncheckedTrackColor = colors.alt,
                uncheckedBorderColor = colors.outline,
            ),
        )
    }
}

@Composable
private fun StepSlider(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    colors: NovelColors,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueText,
                color = colors.accent,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.alt,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 目录抽屉:卷分组 + 章节 + 服务端解析提示数。 */
@Composable
fun NovelTocSheet(
    bookName: String,
    chapters: List<ReaderChapter>,
    version: Int,
    currentChapter: Int,
    warnings: List<DocParseWarning>,
    rc: NovelReaderColors,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
) {
    val colors = readerSheetColors(rc)
    val view = LocalView.current
    var query by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf(false) }
    // 只按加载版本/查询/排序重算,避免每次重组对整本大列表做 equals 比较。
    val rows = remember(version, query, desc) { NovelLogic.tocRows(chapters, query, desc) }
    val initialIndex = remember(version) {
        NovelLogic.tocRows(chapters).indexOfFirst { it is TocRow.Chapter && it.chapterIndex == currentChapter }
            .coerceAtLeast(0)
    }
    val tocState = rememberLazyListState(initialFirstVisibleItemIndex = (initialIndex - 1).coerceAtLeast(0))
    // 输入或切换排序后回到列表顶部;首次打开仍定位到当前章。
    LaunchedEffect(query, desc) {
        if (query.isNotEmpty() || desc) tocState.scrollToItem(0)
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = rc.accent,
        unfocusedBorderColor = rc.border,
        focusedTextColor = rc.text,
        unfocusedTextColor = rc.text,
        cursorColor = rc.accent,
        focusedContainerColor = rc.surface,
        unfocusedContainerColor = rc.surface,
        focusedPlaceholderColor = rc.sub,
        unfocusedPlaceholderColor = rc.sub,
    )
    NovelDrawer(
        title = stringResource(R.string.novel_toc_title, bookName),
        onDismiss = onDismiss,
        colors = colors,
        backgroundColor = rc.surface,
    ) {
        if (warnings.isNotEmpty()) {
            Text(
                text = stringResource(R.string.novel_warning_count, warnings.size),
                color = rc.accent,
                fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            placeholder = {
                Text(
                    text = stringResource(R.string.novel_toc_search_hint),
                    fontSize = LinNasType.BODY_SMALL.sp,
                    color = rc.sub,
                )
            },
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = null,
                    tint = rc.sub,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable {
                                Haptics.tap(view)
                                query = ""
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.novel_toc_clear),
                            tint = rc.sub,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            } else null,
            textStyle = TextStyle(color = rc.text, fontSize = LinNasType.BODY_SMALL.sp),
            colors = fieldColors,
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (query.isBlank()) {
                    stringResource(R.string.novel_toc_count, chapters.size)
                } else {
                    stringResource(R.string.novel_toc_match, NovelLogic.tocChapterCount(rows))
                },
                color = rc.sub,
                fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier.weight(1f),
            )
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(rc.soft)
                    .clickable {
                        Haptics.selection(view)
                        desc = !desc
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painter = painterResource(if (desc) R.drawable.ic_sort_down else R.drawable.ic_sort_up),
                    contentDescription = null,
                    tint = rc.accent,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(if (desc) R.string.novel_toc_order_desc else R.string.novel_toc_order_asc),
                    color = rc.accent,
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (rows.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (query.isBlank()) R.string.novel_toc_empty else R.string.novel_toc_no_match,
                    ),
                    color = colors.dim,
                    fontSize = LinNasType.CAPTION.sp,
                )
            }
        } else {
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                state = tocState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(
                    rows,
                    key = { idx, row ->
                        when (row) {
                            is TocRow.Volume -> "v-$idx"
                            is TocRow.Chapter -> "c-${row.chapterIndex}"
                        }
                    },
                ) { _, row ->
                    when (row) {
                        is TocRow.Volume -> Text(
                            text = row.title,
                            color = colors.accent,
                            fontSize = LinNasType.CAPTION.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
                        )
                        is TocRow.Chapter -> {
                            val on = row.chapterIndex == currentChapter
                            val shape = RoundedCornerShape(12.dp)
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(if (on) rc.soft else colors.alt.copy(alpha = 0.55f))
                                    .then(if (on) Modifier.border(1.dp, rc.accent, shape) else Modifier)
                                    .clickable { onPick(row.chapterIndex) }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    text = row.title,
                                    color = if (on) rc.accent else colors.text,
                                    fontSize = LinNasType.BODY_SMALL.sp,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 书签抽屉:本书多条记录 / 空态 / 删除 / 跳转。 */
@Composable
fun NovelBookmarksSheet(
    bookName: String,
    bookmarks: List<NovelBookmark>,
    rc: NovelReaderColors,
    onDismiss: () -> Unit,
    onAddCurrent: () -> Unit,
    onDelete: (NovelBookmark) -> Unit,
    onJump: (NovelBookmark) -> Unit,
) {
    val colors = readerSheetColors(rc)
    NovelDrawer(
        title = stringResource(R.string.novel_bookmarks_title),
        onDismiss = onDismiss,
        colors = colors,
        backgroundColor = rc.surface,
        trailing = {
            NovelCircleButton(
                iconRes = R.drawable.ic_plus,
                contentDescription = stringResource(R.string.novel_save_current_position),
                onClick = onAddCurrent,
                size = 36.dp,
                container = colors.accentSoft,
                tint = colors.accent,
                iconSize = 17.dp,
            )
        },
    ) {
        Text(
            text = stringResource(R.string.novel_bookmarks_count, bookmarks.size),
            color = colors.dim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        if (bookmarks.isEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(rc.soft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_bookmark),
                        contentDescription = null,
                        tint = rc.accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.novel_bookmarks_empty),
                    color = colors.dim,
                    fontSize = LinNasType.CAPTION.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = LinNasType.CAPTION.sp * 1.6f,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        } else {
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(bookmarks, key = { it.id }) { bm ->
                    val shape = RoundedCornerShape(14.dp)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(colors.alt.copy(alpha = 0.7f))
                            .border(1.dp, colors.outline.copy(alpha = 0.6f), shape)
                            .clickable { onJump(bm) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = bm.chapter.ifBlank { bookName },
                                color = colors.text,
                                fontSize = LinNasType.BODY_SMALL.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = bm.snippet.ifBlank {
                                    stringResource(R.string.novel_bookmark_at, bm.para + 1, bm.pct)
                                },
                                color = colors.dim,
                                fontSize = LinNasType.CAPTION.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable { onDelete(bm) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_trash_bin),
                                contentDescription = stringResource(R.string.novel_bookmark_delete),
                                tint = colors.dim,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 外观抽屉:主面板 2x2 大卡 + 字体/段落/屏幕/主题四个子面板。 */
@Composable
fun NovelAppearanceSheet(
    prefs: NovelReaderPrefs,
    sub: AppearanceSub?,
    rc: NovelReaderColors,
    onDismiss: () -> Unit,
    onSub: (AppearanceSub?) -> Unit,
    onPrefs: (NovelReaderPrefs) -> Unit,
) {
    val colors = readerSheetColors(rc)
    NovelDrawer(
        title = stringResource(R.string.novel_appearance_title),
        onDismiss = onDismiss,
        colors = colors,
        backgroundColor = rc.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (sub == null) {
                val weightLabel = stringResource(
                    if (prefs.bold) R.string.novel_font_bold else R.string.novel_font_regular,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppearanceCard(
                        icon = R.drawable.ic_doc,
                        title = stringResource(R.string.novel_appearance_font),
                        subtitle = stringResource(R.string.novel_appearance_font_sub, prefs.fontSize, weightLabel),
                        colors = colors,
                        onClick = { onSub(AppearanceSub.Font) },
                        modifier = Modifier.weight(1f),
                    )
                    AppearanceCard(
                        icon = R.drawable.ic_list,
                        title = stringResource(R.string.novel_appearance_paragraph),
                        subtitle = stringResource(R.string.novel_appearance_paragraph_sub, prefs.lineHeight),
                        colors = colors,
                        onClick = { onSub(AppearanceSub.Paragraph) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppearanceCard(
                        icon = R.drawable.ic_device_phone,
                        title = stringResource(R.string.novel_appearance_screen),
                        subtitle = stringResource(R.string.novel_appearance_screen_sub),
                        colors = colors,
                        onClick = { onSub(AppearanceSub.Screen) },
                        modifier = Modifier.weight(1f),
                    )
                    AppearanceCard(
                        icon = R.drawable.ic_theme,
                        title = stringResource(R.string.novel_appearance_theme),
                        subtitle = stringResource(R.string.novel_appearance_theme_sub),
                        colors = colors,
                        onClick = { onSub(AppearanceSub.Theme) },
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSub(null) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_back),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = stringResource(R.string.novel_appearance_back),
                        color = colors.accent,
                        fontSize = LinNasType.CAPTION.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                when (sub) {
                    AppearanceSub.Font -> FontPanel(prefs, colors, onPrefs)
                    AppearanceSub.Paragraph -> ParagraphPanel(prefs, colors, onPrefs)
                    AppearanceSub.Screen -> ScreenPanel(prefs, colors, onPrefs)
                    AppearanceSub.Theme -> ThemePanel(prefs, colors, onPrefs)
                }
            }
        }
    }
}

@Composable
private fun AppearanceCard(
    icon: Int,
    title: String,
    subtitle: String,
    colors: NovelColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .height(88.dp)
            .clip(shape)
            .background(colors.alt.copy(alpha = 0.65f))
            .border(1.dp, colors.outline.copy(alpha = 0.7f), shape)
            .clickable { onClick() }
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(16.dp),
            )
        }
        Column {
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FontPanel(prefs: NovelReaderPrefs, colors: NovelColors, onPrefs: (NovelReaderPrefs) -> Unit) {
    Text(
        text = stringResource(R.string.novel_font_size),
        color = colors.text,
        fontSize = LinNasType.BODY_SMALL.sp,
        fontWeight = FontWeight.Bold,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NovelCircleButton(
            iconRes = R.drawable.ic_minus,
            contentDescription = stringResource(R.string.doc_font_smaller),
            onClick = {
                onPrefs(prefs.copy(fontSize = (prefs.fontSize - 1).coerceAtLeast(NovelReaderPrefs.FONT_MIN)))
            },
            size = 34.dp,
            container = colors.alt,
            tint = colors.text,
            iconSize = 15.dp,
        )
        Slider(
            value = prefs.fontSize.toFloat(),
            onValueChange = {
                onPrefs(prefs.copy(fontSize = it.roundToInt().coerceIn(NovelReaderPrefs.FONT_MIN, NovelReaderPrefs.FONT_MAX)))
            },
            valueRange = NovelReaderPrefs.FONT_MIN.toFloat()..NovelReaderPrefs.FONT_MAX.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.alt,
            ),
            modifier = Modifier.weight(1f),
        )
        NovelCircleButton(
            iconRes = R.drawable.ic_plus,
            contentDescription = stringResource(R.string.doc_font_larger),
            onClick = {
                onPrefs(prefs.copy(fontSize = (prefs.fontSize + 1).coerceAtMost(NovelReaderPrefs.FONT_MAX)))
            },
            size = 34.dp,
            container = colors.alt,
            tint = colors.text,
            iconSize = 15.dp,
        )
        Text(
            text = stringResource(R.string.novel_value_pt, prefs.fontSize),
            color = colors.accent,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(46.dp),
            textAlign = TextAlign.End,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val sizeLabels = listOf(
            R.string.novel_preset_compact,
            R.string.novel_preset_standard,
            R.string.novel_preset_large,
            R.string.novel_preset_xlarge,
        )
        NovelReaderPrefs.FONT_PRESETS.forEachIndexed { idx, size ->
            NovelChip(
                text = stringResource(sizeLabels[idx]),
                selected = prefs.fontSize == size,
                onClick = { onPrefs(prefs.copy(fontSize = size)) },
                colors = colors,
            )
        }
    }
    NovelFieldLabel(stringResource(R.string.novel_letter_spacing), colors)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val letterOptions = listOf(
            R.string.novel_preset_compact to NovelReaderPrefs.LETTER_MIN,
            R.string.novel_preset_standard to 0.04f,
            R.string.novel_preset_loose to 0.08f,
        )
        letterOptions.forEach { (label, value) ->
            NovelChip(
                text = stringResource(label),
                selected = abs(prefs.letterSpacing - value) < 0.005f,
                onClick = { onPrefs(prefs.copy(letterSpacing = value)) },
                colors = colors,
            )
        }
    }
    NovelFieldLabel(stringResource(R.string.novel_font_weight), colors)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NovelChip(
            text = stringResource(R.string.novel_font_regular),
            selected = !prefs.bold,
            onClick = { onPrefs(prefs.copy(bold = false)) },
            colors = colors,
        )
        NovelChip(
            text = stringResource(R.string.novel_font_bold),
            selected = prefs.bold,
            onClick = { onPrefs(prefs.copy(bold = true)) },
            colors = colors,
        )
    }
    NovelFieldLabel(stringResource(R.string.novel_font_family), colors)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NovelChip(
            text = stringResource(R.string.novel_font_sans),
            selected = prefs.font == NovelFont.Sans,
            onClick = { onPrefs(prefs.copy(font = NovelFont.Sans)) },
            colors = colors,
        )
        NovelChip(
            text = stringResource(R.string.novel_font_serif),
            selected = prefs.font == NovelFont.Serif,
            onClick = { onPrefs(prefs.copy(font = NovelFont.Serif)) },
            colors = colors,
        )
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun ParagraphPanel(prefs: NovelReaderPrefs, colors: NovelColors, onPrefs: (NovelReaderPrefs) -> Unit) {
    NovelFieldLabel(stringResource(R.string.novel_line_height), colors)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val lineLabels = listOf(
            R.string.novel_preset_compact,
            R.string.novel_preset_standard,
            R.string.novel_preset_loose,
        )
        NovelReaderPrefs.LINE_PRESETS.forEachIndexed { idx, value ->
            NovelChip(
                text = stringResource(lineLabels[idx]),
                selected = abs(prefs.lineHeight - value) < 0.02f,
                onClick = { onPrefs(prefs.copy(lineHeight = value)) },
                colors = colors,
            )
        }
    }
    StepSlider(
        title = stringResource(R.string.novel_line_height),
        valueText = String.format(Locale.US, "%.2f", prefs.lineHeight),
        value = prefs.lineHeight,
        range = NovelReaderPrefs.LINE_MIN..NovelReaderPrefs.LINE_MAX,
        onChange = { raw ->
            val stepped = (Math.round(raw / NovelReaderPrefs.LINE_STEP) * NovelReaderPrefs.LINE_STEP)
            onPrefs(prefs.copy(lineHeight = stepped.coerceIn(NovelReaderPrefs.LINE_MIN, NovelReaderPrefs.LINE_MAX)))
        },
        colors = colors,
    )
    StepSlider(
        title = stringResource(R.string.novel_para_gap),
        valueText = stringResource(R.string.novel_value_px, prefs.paragraphGap),
        value = prefs.paragraphGap.toFloat(),
        range = NovelReaderPrefs.GAP_MIN.toFloat()..NovelReaderPrefs.GAP_MAX.toFloat(),
        onChange = { raw ->
            val stepped = (raw / NovelReaderPrefs.GAP_STEP).roundToInt() * NovelReaderPrefs.GAP_STEP
            onPrefs(prefs.copy(paragraphGap = stepped.coerceIn(NovelReaderPrefs.GAP_MIN, NovelReaderPrefs.GAP_MAX)))
        },
        colors = colors,
    )
    SwitchRow(
        title = stringResource(R.string.novel_para_indent),
        desc = stringResource(R.string.novel_para_indent_desc),
        checked = prefs.firstLineIndent,
        onChange = { onPrefs(prefs.copy(firstLineIndent = it)) },
        colors = colors,
    )
    SwitchRow(
        title = stringResource(R.string.novel_para_justify),
        desc = stringResource(R.string.novel_para_justify_desc),
        checked = prefs.justifyText,
        onChange = { onPrefs(prefs.copy(justifyText = it)) },
        colors = colors,
    )
}

@Composable
private fun ScreenPanel(prefs: NovelReaderPrefs, colors: NovelColors, onPrefs: (NovelReaderPrefs) -> Unit) {
    NovelFieldLabel(stringResource(R.string.novel_page_margin), colors)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val marginLabels = listOf(
            R.string.novel_preset_compact,
            R.string.novel_preset_standard,
            R.string.novel_preset_loose,
        )
        NovelReaderPrefs.MARGIN_PRESETS.forEachIndexed { idx, value ->
            NovelChip(
                text = stringResource(marginLabels[idx]),
                selected = prefs.pageMargin == value,
                onClick = { onPrefs(prefs.copy(pageMargin = value)) },
                colors = colors,
            )
        }
    }
    StepSlider(
        title = stringResource(R.string.novel_page_margin),
        valueText = stringResource(R.string.novel_value_px, prefs.pageMargin),
        value = prefs.pageMargin.toFloat(),
        range = NovelReaderPrefs.MARGIN_MIN.toFloat()..NovelReaderPrefs.MARGIN_MAX.toFloat(),
        onChange = { raw ->
            val stepped = (raw / NovelReaderPrefs.MARGIN_STEP).roundToInt() * NovelReaderPrefs.MARGIN_STEP
            onPrefs(prefs.copy(pageMargin = stepped.coerceIn(NovelReaderPrefs.MARGIN_MIN, NovelReaderPrefs.MARGIN_MAX)))
        },
        colors = colors,
    )
    SwitchRow(
        title = stringResource(R.string.novel_keep_screen_on),
        desc = stringResource(R.string.novel_keep_screen_on_desc),
        checked = prefs.keepScreenOn,
        onChange = { onPrefs(prefs.copy(keepScreenOn = it)) },
        colors = colors,
    )
    SwitchRow(
        title = stringResource(R.string.novel_show_status_info),
        desc = stringResource(R.string.novel_appearance_screen_sub),
        checked = prefs.showReadingInfo,
        onChange = { onPrefs(prefs.copy(showReadingInfo = it)) },
        colors = colors,
    )
}

@Composable
private fun ThemePanel(prefs: NovelReaderPrefs, colors: NovelColors, onPrefs: (NovelReaderPrefs) -> Unit) {
    NovelFieldLabel(stringResource(R.string.novel_appearance_theme), colors)
    val themes = listOf(
        NovelThemePref.Paper to R.string.novel_theme_paper,
        NovelThemePref.Sepia to R.string.novel_theme_sepia,
        NovelThemePref.Green to R.string.novel_theme_green,
        NovelThemePref.Night to R.string.novel_theme_night,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        themes.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (theme, res) ->
                    val tc = readerColors(theme)
                    val on = !prefs.themeFollowSystem && prefs.theme == theme
                    val shape = RoundedCornerShape(14.dp)
                    Row(
                        Modifier
                            .weight(1f)
                            .height(58.dp)
                            .clip(shape)
                            .background(if (on) colors.accentSoft else colors.alt.copy(alpha = 0.55f))
                            .border(if (on) 1.5.dp else 1.dp, if (on) colors.accent else colors.outline, shape)
                            .clickable {
                                // 手动选主题时自动关闭跟随系统,否则点了没有视觉反馈。
                                onPrefs(prefs.copy(theme = theme, themeFollowSystem = false))
                            }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(tc.bg)
                                .border(1.dp, tc.border, RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "Aa",
                                    color = tc.text,
                                    fontSize = LinNasType.OVERLINE.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Box(
                                    Modifier
                                        .width(14.dp)
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(1.dp))
                                        .background(tc.sub.copy(alpha = 0.7f)),
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = stringResource(res),
                                color = if (on) colors.accent else colors.text,
                                fontSize = LinNasType.CAPTION.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            if (on) {
                                Text(
                                    text = stringResource(R.string.novel_theme_selected),
                                    color = colors.accent,
                                    fontSize = LinNasType.OVERLINE.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    SwitchRow(
        title = stringResource(R.string.novel_theme_follow),
        desc = stringResource(R.string.novel_appearance_theme_sub),
        checked = prefs.themeFollowSystem,
        onChange = { onPrefs(prefs.copy(themeFollowSystem = it)) },
        colors = colors,
    )
    ReaderWideButton(
        text = stringResource(R.string.novel_appearance_reset),
        bg = colors.alt,
        fg = colors.text,
        borderColor = colors.outline,
        onClick = { onPrefs(NovelReaderPrefs()) },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 操作抽屉:阅读方式 / 同步说明 / 双页(横排) / 三个开关 / 自动滚动。 */
@Composable
fun NovelOperationSheet(
    prefs: NovelReaderPrefs,
    autoScrolling: Boolean,
    rc: NovelReaderColors,
    onDismiss: () -> Unit,
    onPrefs: (NovelReaderPrefs) -> Unit,
    onMode: (NovelReadMode) -> Unit,
    onToggleAuto: () -> Unit,
) {
    val colors = readerSheetColors(rc)
    NovelDrawer(
        title = stringResource(R.string.novel_operation_title),
        onDismiss = onDismiss,
        colors = colors,
        backgroundColor = rc.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NovelFieldLabel(stringResource(R.string.novel_read_mode), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val modes = listOf(
                    NovelReadMode.Scroll to R.string.novel_read_scroll,
                    NovelReadMode.Horizontal to R.string.novel_read_horizontal,
                    NovelReadMode.Vertical to R.string.novel_read_vertical,
                )
                modes.forEach { (mode, res) ->
                    val on = prefs.readMode == mode
                    val shape = RoundedCornerShape(50)
                    Box(
                        Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(shape)
                            .background(if (on) colors.accentSoft else colors.alt)
                            .then(if (on) Modifier.border(1.dp, colors.accent, shape) else Modifier)
                            .clickable { onMode(mode) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(res),
                            color = if (on) colors.accent else colors.dim,
                            fontSize = LinNasType.CAPTION.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            // 跨设备同步已接入,如实说明同步与离线兜底行为。
            Text(
                text = stringResource(R.string.novel_reader_sync_desc),
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                lineHeight = LinNasType.OVERLINE.sp * 1.5f,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.alt)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
            if (prefs.readMode == NovelReadMode.Horizontal) {
                SwitchRow(
                    title = stringResource(R.string.novel_double_page),
                    desc = stringResource(R.string.novel_double_page_desc),
                    checked = prefs.doublePage,
                    onChange = { onPrefs(prefs.copy(doublePage = it)) },
                    colors = colors,
                )
            }
            SwitchRow(
                title = stringResource(R.string.novel_chapter_anim),
                desc = stringResource(R.string.novel_chapter_anim_desc),
                checked = prefs.chapterAnim,
                onChange = { onPrefs(prefs.copy(chapterAnim = it)) },
                colors = colors,
            )
            SwitchRow(
                title = stringResource(R.string.novel_zone_tap),
                desc = stringResource(R.string.novel_zone_tap_desc),
                checked = prefs.zoneTap,
                onChange = { onPrefs(prefs.copy(zoneTap = it)) },
                colors = colors,
            )
            SwitchRow(
                title = stringResource(R.string.novel_volume_key),
                desc = stringResource(R.string.novel_volume_key_desc),
                checked = prefs.volumeKeyPage,
                onChange = { onPrefs(prefs.copy(volumeKeyPage = it)) },
                colors = colors,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.outline.copy(alpha = 0.7f)),
            )
            StepSlider(
                title = stringResource(R.string.novel_auto_scroll_speed),
                valueText = stringResource(R.string.novel_auto_scroll_value, prefs.autoScrollSpeed),
                value = prefs.autoScrollSpeed.toFloat(),
                range = NovelReaderPrefs.SPEED_MIN.toFloat()..NovelReaderPrefs.SPEED_MAX.toFloat(),
                onChange = { raw ->
                    val stepped = (raw / NovelReaderPrefs.SPEED_STEP).roundToInt() * NovelReaderPrefs.SPEED_STEP
                    onPrefs(
                        prefs.copy(
                            autoScrollSpeed = stepped.coerceIn(NovelReaderPrefs.SPEED_MIN, NovelReaderPrefs.SPEED_MAX),
                        ),
                    )
                },
                colors = colors,
            )
            ReaderWideButton(
                text = stringResource(if (autoScrolling) R.string.novel_auto_scroll_stop else R.string.novel_auto_scroll_start),
                bg = if (autoScrolling) colors.alt else colors.accent,
                fg = if (autoScrolling) colors.text else colors.onAccent,
                onClick = onToggleAuto,
                enabled = prefs.readMode == NovelReadMode.Scroll,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.novel_auto_scroll_desc),
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                lineHeight = LinNasType.OVERLINE.sp * 1.5f,
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** 查找抽屉:章内 / 整书分段 + 输入框 + 结果列表。 */
@Composable
fun NovelSearchSheet(
    scopeBook: Boolean,
    query: String,
    hits: List<NovelSearchHit>,
    currentChapter: Int,
    currentPara: Int,
    rc: NovelReaderColors,
    onDismiss: () -> Unit,
    onScope: (Boolean) -> Unit,
    onQuery: (String) -> Unit,
    onHit: (NovelSearchHit) -> Unit,
) {
    val colors = readerSheetColors(rc)
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        // 打开查找抽屉直接聚焦输入框并弹键盘,少一次点按。
        delay(160)
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = rc.accent,
        unfocusedBorderColor = rc.border,
        focusedTextColor = rc.text,
        unfocusedTextColor = rc.text,
        cursorColor = rc.accent,
        focusedContainerColor = rc.surface,
        unfocusedContainerColor = rc.surface,
        focusedPlaceholderColor = rc.sub,
        unfocusedPlaceholderColor = rc.sub,
    )
    NovelDrawer(
        title = stringResource(R.string.novel_search_title),
        onDismiss = onDismiss,
        colors = colors,
        backgroundColor = rc.surface,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(rc.soft)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SegTab(
                    text = stringResource(R.string.novel_search_chapter),
                    selected = !scopeBook,
                    onClick = { onScope(false) },
                    colors = colors,
                    modifier = Modifier.weight(1f),
                )
                SegTab(
                    text = stringResource(R.string.novel_search_book),
                    selected = scopeBook,
                    onClick = { onScope(true) },
                    colors = colors,
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                }),
                shape = RoundedCornerShape(14.dp),
                placeholder = {
                    Text(
                        text = stringResource(
                            if (scopeBook) R.string.novel_search_book_hint else R.string.novel_search_chapter_hint,
                        ),
                        fontSize = LinNasType.BODY_SMALL.sp,
                        color = rc.sub,
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        tint = rc.sub,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable { onQuery("") },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.novel_drawer_close),
                                tint = rc.sub,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                } else null,
                textStyle = TextStyle(color = rc.text, fontSize = LinNasType.BODY_SMALL.sp),
                colors = fieldColors,
            )
            Text(
                text = stringResource(
                    if (scopeBook) R.string.novel_search_book_desc else R.string.novel_search_chapter_desc,
                ),
                color = rc.sub,
                fontSize = LinNasType.OVERLINE.sp,
            )
            when {
                query.trim().isEmpty() -> Text(
                    text = stringResource(R.string.novel_search_empty),
                    color = rc.sub,
                    fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
                hits.isEmpty() -> Text(
                    text = stringResource(R.string.novel_search_no_result),
                    color = rc.sub,
                    fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
                else -> {
                    Text(
                        text = stringResource(R.string.novel_search_result_count, hits.size),
                        color = rc.accent,
                        fontSize = LinNasType.CAPTION.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    LazyColumn(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 330.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(hits) { idx, hit ->
                            val on = hit.chapterIndex == currentChapter && hit.paraIndex == currentPara
                            val shape = RoundedCornerShape(13.dp)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(if (on) rc.soft else colors.alt.copy(alpha = 0.6f))
                                    .then(if (on) Modifier.border(1.dp, rc.accent, shape) else Modifier)
                                    .clickable { onHit(hit) }
                                    .padding(horizontal = 11.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = hit.chapterTitle,
                                        color = rc.accent,
                                        fontSize = LinNasType.OVERLINE.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = stringResource(R.string.novel_search_para, hit.paraIndex + 1),
                                        color = rc.sub,
                                        fontSize = LinNasType.OVERLINE.sp,
                                    )
                                }
                                Text(
                                    text = highlightSnippet(hit.snippet, query, rc.accent),
                                    color = rc.text,
                                    fontSize = LinNasType.CAPTION.sp,
                                    lineHeight = LinNasType.CAPTION.sp * 1.5f,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 听书抽屉:系统 TTS 控制 + 语速 / 段落间隔 / 朗读语言。 */
@Composable
fun NovelAudioSheet(
    bookTitle: String,
    bookFormat: String,
    coverSeed: Int,
    currentChapter: Int,
    prefs: NovelReaderPrefs,
    ttsState: NovelTtsState,
    ttsChapter: Int,
    ttsPara: Int,
    ttsPlaying: Boolean,
    rc: NovelReaderColors,
    onDismiss: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBack15: () -> Unit,
    onForward15: () -> Unit,
    onPlayPause: () -> Unit,
    onStop: () -> Unit,
    onFromHere: () -> Unit,
    sleepMinutes: Int,
    sleepLeftMs: Long,
    onSleep: (Int) -> Unit,
    onPrefs: (NovelReaderPrefs) -> Unit,
) {
    val colors = readerSheetColors(rc)
    val sourceText = when (ttsState) {
        NovelTtsState.Ready -> stringResource(
            R.string.novel_audio_source,
            stringResource(if (prefs.audioZhOnly) R.string.novel_audio_zh_voice else R.string.novel_audio_auto_voice),
        )
        NovelTtsState.Initializing -> stringResource(R.string.novel_audio_not_ready)
        NovelTtsState.Unavailable -> stringResource(R.string.novel_audio_source_unavailable)
    }
    NovelDrawer(
        title = stringResource(R.string.novel_audio_title),
        onDismiss = onDismiss,
        colors = colors,
        backgroundColor = rc.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NovelCover(
                    title = bookTitle,
                    format = bookFormat,
                    seed = coverSeed,
                    radius = 12.dp,
                    modifier = Modifier
                        .width(72.dp)
                        .height(94.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = bookTitle,
                        color = colors.text,
                        fontSize = LinNasType.BODY.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.novel_audio_start_at,
                            (if (ttsChapter >= 0) ttsChapter else currentChapter) + 1,
                        ),
                        color = colors.dim,
                        fontSize = LinNasType.CAPTION.sp,
                        maxLines = 2,
                    )
                    Text(
                        text = sourceText,
                        color = if (ttsState == NovelTtsState.Unavailable) rc.accent else colors.accent,
                        fontSize = LinNasType.OVERLINE.sp,
                        lineHeight = LinNasType.OVERLINE.sp * 1.4f,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (ttsChapter >= 0 && ttsPara >= 0) {
                        Text(
                            text = stringResource(
                                if (ttsPlaying) R.string.novel_audio_playing_para else R.string.novel_audio_paused_para,
                                ttsPara + 1,
                            ),
                            color = if (ttsPlaying) colors.accent else colors.dim,
                            fontSize = LinNasType.OVERLINE.sp,
                            fontWeight = if (ttsPlaying) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AudioRoundButton(
                    iconRes = R.drawable.ic_skip_prev,
                    contentDescription = stringResource(R.string.novel_audio_prev_para),
                    colors = colors,
                    onClick = onPrev,
                )
                AudioTextButton(
                    text = "-15",
                    contentDescription = stringResource(R.string.novel_audio_back15),
                    colors = colors,
                    onClick = onBack15,
                )
                val playInteraction = rememberPressSource()
                val playView = LocalView.current
                val ready = ttsState == NovelTtsState.Ready
                Box(
                    Modifier
                        .size(60.dp)
                        .linPressScale(playInteraction, pressedScale = 0.92f)
                        .clip(CircleShape)
                        .background(if (ready) colors.accent else colors.accent.copy(alpha = 0.45f))
                        .clickable(enabled = ready, interactionSource = playInteraction, indication = null) {
                            Haptics.tap(playView)
                            onPlayPause()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(if (ttsPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = stringResource(
                            if (ttsPlaying) R.string.novel_audio_pause else R.string.novel_audio_play,
                        ),
                        tint = colors.onAccent,
                        modifier = Modifier.size(26.dp),
                    )
                }
                AudioTextButton(
                    text = "+15",
                    contentDescription = stringResource(R.string.novel_audio_forward15),
                    colors = colors,
                    onClick = onForward15,
                )
                AudioRoundButton(
                    iconRes = R.drawable.ic_skip_next,
                    contentDescription = stringResource(R.string.novel_audio_next_para),
                    colors = colors,
                    onClick = onNext,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ReaderWideButton(
                    text = stringResource(R.string.novel_audio_stop),
                    bg = colors.alt,
                    fg = colors.text,
                    onClick = onStop,
                    modifier = Modifier.weight(1f),
                )
                ReaderWideButton(
                    text = stringResource(R.string.novel_audio_from_here),
                    bg = colors.accentSoft,
                    fg = colors.accent,
                    borderColor = colors.accent.copy(alpha = 0.35f),
                    onClick = onFromHere,
                    modifier = Modifier.weight(1f),
                )
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.outline.copy(alpha = 0.7f)),
            )
            NovelFieldLabel(stringResource(R.string.novel_audio_lang), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NovelChip(
                    text = stringResource(R.string.novel_audio_lang_auto),
                    selected = !prefs.audioZhOnly,
                    onClick = { onPrefs(prefs.copy(audioZhOnly = false)) },
                    colors = colors,
                )
                NovelChip(
                    text = stringResource(R.string.novel_audio_lang_zh),
                    selected = prefs.audioZhOnly,
                    onClick = { onPrefs(prefs.copy(audioZhOnly = true)) },
                    colors = colors,
                )
            }
            Text(
                text = stringResource(R.string.novel_audio_lang_desc),
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                lineHeight = LinNasType.OVERLINE.sp * 1.5f,
            )
            StepSlider(
                title = stringResource(R.string.novel_audio_rate),
                valueText = String.format(Locale.US, "%.2f×", prefs.audioRate),
                value = prefs.audioRate,
                range = NovelReaderPrefs.RATE_MIN..NovelReaderPrefs.RATE_MAX,
                onChange = { raw ->
                    val stepped = Math.round(raw / NovelReaderPrefs.RATE_STEP) * NovelReaderPrefs.RATE_STEP
                    onPrefs(
                        prefs.copy(
                            audioRate = stepped.coerceIn(NovelReaderPrefs.RATE_MIN, NovelReaderPrefs.RATE_MAX),
                        ),
                    )
                },
                colors = colors,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { rate ->
                    NovelChip(
                        text = stringResource(R.string.novel_audio_rate_value, String.format(Locale.US, "%.2f", rate)),
                        selected = abs(prefs.audioRate - rate) < 0.03f,
                        onClick = { onPrefs(prefs.copy(audioRate = rate)) },
                        colors = colors,
                    )
                }
            }
            val gap = prefs.audioGap
            StepSlider(
                title = stringResource(R.string.novel_audio_gap),
                valueText = if (gap == 0) {
                    stringResource(R.string.novel_audio_gap_none)
                } else {
                    stringResource(R.string.novel_audio_gap_sec, String.format(Locale.US, "%.1f", gap * 0.5f))
                },
                value = gap.toFloat(),
                range = 0f..NovelReaderPrefs.AUDIO_GAP_MAX.toFloat(),
                onChange = { raw ->
                    onPrefs(prefs.copy(audioGap = raw.roundToInt().coerceIn(0, NovelReaderPrefs.AUDIO_GAP_MAX)))
                },
                colors = colors,
            )
            SwitchRow(
                title = stringResource(R.string.novel_audio_follow),
                desc = stringResource(R.string.novel_audio_follow_desc),
                checked = prefs.audioAutoFollow,
                onChange = { onPrefs(prefs.copy(audioAutoFollow = it)) },
                colors = colors,
            )
            NovelFieldLabel(stringResource(R.string.novel_audio_sleep), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 15, 30, 60).forEach { minutes ->
                    NovelChip(
                        text = if (minutes == 0) {
                            stringResource(R.string.novel_audio_sleep_off)
                        } else {
                            stringResource(R.string.novel_audio_sleep_min, minutes)
                        },
                        selected = sleepMinutes == minutes,
                        onClick = { onSleep(minutes) },
                        colors = colors,
                    )
                }
            }
            if (sleepLeftMs > 0L) {
                val leftText = String.format(
                    Locale.US,
                    "%02d:%02d",
                    (sleepLeftMs / 60000L).toInt(),
                    ((sleepLeftMs % 60000L) / 1000L).toInt(),
                )
                Text(
                    text = stringResource(R.string.novel_audio_sleep_left, leftText),
                    color = colors.accent,
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun AudioRoundButton(
    iconRes: Int,
    contentDescription: String,
    colors: NovelColors,
    onClick: () -> Unit,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    Box(
        Modifier
            .size(42.dp)
            .linPressScale(interaction, pressedScale = 0.9f)
            .clip(CircleShape)
            .background(colors.alt)
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = colors.text,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun AudioTextButton(
    text: String,
    contentDescription: String,
    colors: NovelColors,
    onClick: () -> Unit,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    Box(
        Modifier
            .size(42.dp)
            .linPressScale(interaction, pressedScale = 0.9f)
            .clip(CircleShape)
            .background(colors.alt)
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.text,
            fontSize = LinNasType.OVERLINE.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(2.dp),
        )
    }
}