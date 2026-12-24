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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.delay
import com.linnaspro.app.Entry
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.share.ShareIntake

@Composable
private fun SheetActionRow(
    iconRes: Int,
    label: String,
    colors: NovelColors,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    val tint = if (destructive) lin.danger else colors.text
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.alt)
            .clickable {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (destructive) lin.danger else colors.accent,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = tint,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun WideButton(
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
            .height(46.dp)
            .linPressScale(interaction, pressedScale = 0.98f)
            .clip(shape)
            .background(if (enabled) bg else bg.copy(alpha = 0.45f))
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun BookMiniRow(book: NovelBook, colors: NovelColors) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.alt.copy(alpha = 0.7f))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        NovelCover(
            title = book.title,
            format = book.format,
            seed = book.coverSeed,
            compact = true,
            radius = 8.dp,
            modifier = Modifier
                .width(38.dp)
                .height(52.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = book.title,
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    book.format.ifBlank { null },
                    if (book.size > 0) ShareIntake.humanSize(book.size) else null,
                    stringResource(R.string.novel_progress_pct, book.pct),
                ).joinToString(" · "),
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 书籍动作单。 */
@Composable
fun NovelBookActionSheet(
    book: NovelBook,
    hasBookmark: Boolean,
    inBooklist: Boolean,
    colors: NovelColors,
    onDismiss: () -> Unit,
    onAddToList: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleBookmark: () -> Unit,
    onToggleFinished: () -> Unit,
    onReset: () -> Unit,
    onRemoveFromList: (() -> Unit)?,
    onRemoveShelf: () -> Unit,
) {
    NovelDrawer(
        title = stringResource(R.string.novel_book_action),
        onDismiss = onDismiss,
        colors = colors,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BookMiniRow(book, colors)
            SheetActionRow(R.drawable.ic_bookmark, stringResource(R.string.novel_add_to_booklist), colors, onAddToList)
            SheetActionRow(
                iconRes = R.drawable.ic_star,
                label = stringResource(if (book.pinned) R.string.novel_action_unpin else R.string.novel_action_pin),
                colors = colors,
                onClick = onTogglePin,
            )
            SheetActionRow(
                iconRes = R.drawable.ic_bookmark,
                label = stringResource(if (hasBookmark) R.string.novel_action_unbookmark else R.string.novel_action_bookmark),
                colors = colors,
                onClick = onToggleBookmark,
            )
            SheetActionRow(
                iconRes = R.drawable.ic_sheet_check,
                label = stringResource(if (book.done) R.string.novel_action_unfinish else R.string.novel_action_finish),
                colors = colors,
                onClick = onToggleFinished,
            )
            SheetActionRow(
                iconRes = R.drawable.ic_refresh,
                label = stringResource(R.string.novel_action_reset),
                colors = colors,
                onClick = onReset,
            )
            if (inBooklist && onRemoveFromList != null) {
                SheetActionRow(
                    iconRes = R.drawable.ic_trash_bin,
                    label = stringResource(R.string.novel_booklist_remove),
                    colors = colors,
                    onClick = onRemoveFromList,
                    destructive = true,
                )
            }
            SheetActionRow(
                iconRes = R.drawable.ic_close,
                label = stringResource(R.string.novel_action_remove_shelf),
                colors = colors,
                onClick = onRemoveShelf,
                destructive = true,
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** 添加到书单:直接点按切换加入 / 移出,底部可新建并加入。 */
@Composable
fun NovelAddToBooklistSheet(
    book: NovelBook,
    booklists: List<DocBookList>,
    descs: Map<String, String>,
    colors: NovelColors,
    onDismiss: () -> Unit,
    onToggle: (String) -> Unit,
    onNewList: () -> Unit,
) {
    val view = LocalView.current
    NovelDrawer(
        title = stringResource(R.string.novel_add_to_booklist),
        onDismiss = onDismiss,
        colors = colors,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BookMiniRow(book, colors)
            if (booklists.isEmpty()) {
                Text(
                    text = stringResource(R.string.novel_booklist_empty),
                    color = colors.dim,
                    fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(vertical = 14.dp),
                )
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(booklists, key = { it.id }) { list ->
                        val index = booklists.indexOf(list)
                        val checked = DocBookLists.contains(list, book.vpath)
                        val (a, b) = coverPair(index + list.name.hashCode())
                        val shape = RoundedCornerShape(14.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(if (checked) colors.accentSoft else colors.alt)
                                .then(
                                    if (checked) Modifier.border(1.dp, colors.accent, shape) else Modifier,
                                )
                                .clickable {
                                    Haptics.tap(view)
                                    onToggle(list.id)
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(a, b))),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = list.name.take(1).ifEmpty { stringResource(R.string.novel_booklist_default_icon) },
                                    color = colorResource(R.color.novel_on_cover),
                                    fontSize = LinNasType.CAPTION.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = list.name,
                                    color = colors.text,
                                    fontSize = LinNasType.BODY_SMALL.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = descs[list.id]?.takeIf { it.isNotBlank() }
                                        ?: stringResource(R.string.novel_booklist_default_desc),
                                    color = colors.dim,
                                    fontSize = LinNasType.OVERLINE.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = stringResource(R.string.novel_booklist_count, list.items.size),
                                color = colors.dim,
                                fontSize = LinNasType.OVERLINE.sp,
                            )
                            CheckDot(checked = checked, colors = colors)
                        }
                    }
                }
            }
            WideButton(
                text = stringResource(R.string.novel_add_to_booklist_new),
                bg = colors.accentSoft,
                fg = colors.accent,
                borderColor = colors.accent.copy(alpha = 0.4f),
                onClick = onNewList,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun CheckDot(checked: Boolean, colors: NovelColors, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(if (checked) colors.accent else colors.card)
            .border(1.dp, if (checked) colors.accent else colors.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                painter = painterResource(R.drawable.ic_sheet_check),
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

/** 书单创建 / 编辑:名称 + 描述 + 勾选书籍。 */
@Composable
fun NovelBooklistEditorSheet(
    existing: DocBookList?,
    initialPicked: Set<String>,
    books: List<NovelBook>,
    initialDesc: String,
    colors: NovelColors,
    onDismiss: () -> Unit,
    onSave: (name: String, desc: String, picked: Set<String>) -> Boolean,
) {
    val key = existing?.id ?: "new"
    var name by remember(key) { mutableStateOf(existing?.name.orEmpty()) }
    var desc by remember(key) { mutableStateOf(initialDesc) }
    var picked by remember(key) { mutableStateOf(initialPicked) }
    var invalid by remember(key) { mutableStateOf(false) }
    val view = LocalView.current
    val nameFocus = remember(key) { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    if (existing == null) {
        LaunchedEffect(key) {
            // 新建书单直接聚焦名称框并弹键盘。
            delay(160)
            runCatching { nameFocus.requestFocus() }
            keyboard?.show()
        }
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.accent,
        unfocusedBorderColor = colors.outline,
        focusedTextColor = colors.text,
        unfocusedTextColor = colors.text,
        cursorColor = colors.accent,
        focusedContainerColor = colors.card,
        unfocusedContainerColor = colors.card,
        focusedPlaceholderColor = colors.dim,
        unfocusedPlaceholderColor = colors.dim,
    )
    NovelDrawer(
        title = stringResource(if (existing == null) R.string.novel_new_booklist else R.string.novel_booklist_edit_title),
        onDismiss = onDismiss,
        colors = colors,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NovelFieldLabel(stringResource(R.string.novel_booklist_name_hint), colors)
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it.take(DocBookLists.NAME_MAX)
                    invalid = false
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(nameFocus),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { keyboard?.hide() }),
                shape = RoundedCornerShape(14.dp),
                placeholder = {
                    Text(
                        text = stringResource(R.string.novel_booklist_name_hint),
                        fontSize = LinNasType.BODY_SMALL.sp,
                        color = colors.dim,
                    )
                },
                textStyle = TextStyle(color = colors.text, fontSize = LinNasType.BODY_SMALL.sp),
                colors = fieldColors,
                isError = invalid,
            )
            NovelFieldLabel(stringResource(R.string.novel_booklist_desc_hint), colors)
            OutlinedTextField(
                value = desc,
                onValueChange = { desc = it.take(60) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                placeholder = {
                    Text(
                        text = stringResource(R.string.novel_booklist_default_desc),
                        fontSize = LinNasType.BODY_SMALL.sp,
                        color = colors.dim,
                    )
                },
                textStyle = TextStyle(color = colors.text, fontSize = LinNasType.BODY_SMALL.sp),
                colors = fieldColors,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                NovelFieldLabel(stringResource(R.string.novel_booklist_pick), colors, Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.novel_booklist_picked, picked.size),
                    color = colors.accent,
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (books.isEmpty()) {
                Text(
                    text = stringResource(R.string.novel_empty_shelf_title),
                    color = colors.dim,
                    fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        // 键盘弹出 / 小屏时列表先收缩,保证底部保存按钮始终可达。
                        .weight(1f, fill = false)
                        .heightIn(max = 252.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(books, key = { it.vpath }) { book ->
                        val on = book.vpath in picked
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (on) colors.accentSoft else colors.alt.copy(alpha = 0.7f))
                                .clickable {
                                    Haptics.tap(view)
                                    picked = if (on) picked - book.vpath else picked + book.vpath
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            NovelCover(
                                title = book.title,
                                format = book.format,
                                seed = book.coverSeed,
                                compact = true,
                                radius = 7.dp,
                                modifier = Modifier
                                    .width(32.dp)
                                    .height(42.dp),
                            )
                            Text(
                                text = book.title,
                                color = colors.text,
                                fontSize = LinNasType.BODY_SMALL.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            CheckDot(checked = on, colors = colors)
                        }
                    }
                }
            }
            if (invalid) {
                Text(
                    text = stringResource(R.string.novel_booklist_invalid),
                    color = LocalLinNasColors.current.danger,
                    fontSize = LinNasType.CAPTION.sp,
                )
            }
            WideButton(
                text = stringResource(if (existing == null) R.string.novel_booklist_create else R.string.novel_booklist_save),
                bg = colors.accent,
                fg = colors.onAccent,
                onClick = {
                    val ok = name.trim().isNotEmpty() && onSave(name.trim(), desc.trim(), picked)
                    invalid = !ok
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )
        }
    }
}

/** 删除书单二次确认。 */
@Composable
fun NovelDeleteBooklistSheet(
    name: String,
    colors: NovelColors,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    NovelDrawer(
        title = stringResource(R.string.novel_booklist_delete),
        onDismiss = onDismiss,
        colors = colors,
    ) {
        Text(
            text = stringResource(R.string.novel_booklist_delete_confirm, name),
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WideButton(
                text = stringResource(R.string.novel_booklist_cancel),
                bg = colors.alt,
                fg = colors.text,
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            WideButton(
                text = stringResource(R.string.novel_booklist_delete),
                bg = lin.danger,
                fg = colors.onAccent,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 导入说明:Android 端直接从媒体库文档目录同步,不做假导入。 */
@Composable
fun NovelImportSheet(
    colors: NovelColors,
    removedEntries: List<Entry>,
    onAddBack: (String) -> Unit,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
) {
    NovelDrawer(
        title = stringResource(R.string.novel_import),
        onDismiss = onDismiss,
        colors = colors,
    ) {
        Text(
            text = stringResource(R.string.novel_import_hint),
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            lineHeight = LinNasType.BODY_SMALL.sp * 1.6f,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        if (removedEntries.isNotEmpty()) {
            // 移出书架后的书还能从这里重新加回,补上闭环。
            Text(
                text = stringResource(R.string.novel_removed_section, removedEntries.size),
                color = colors.dim,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
            )
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 188.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(removedEntries, key = { it.vpath ?: it.name }) { e ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.alt.copy(alpha = 0.7f))
                            .border(1.dp, colors.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = NovelLogic.titleOf(e.name),
                                color = colors.text,
                                fontSize = LinNasType.CAPTION.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = e.name,
                                color = colors.dim,
                                fontSize = LinNasType.OVERLINE.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(colors.accentSoft)
                                .clickable { e.vpath?.let(onAddBack) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.novel_action_add_shelf),
                                color = colors.accent,
                                fontSize = LinNasType.OVERLINE.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WideButton(
                text = stringResource(R.string.novel_got_it),
                bg = colors.alt,
                fg = colors.text,
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            WideButton(
                text = stringResource(R.string.novel_refresh),
                bg = colors.accent,
                fg = colors.onAccent,
                onClick = onRefresh,
                modifier = Modifier.weight(1f),
            )
        }
    }
}