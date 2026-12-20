@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.linnaspro.app.ui.space

import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import coil.load
import com.linnaspro.app.R
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.SpaceAttachment
import com.linnaspro.app.SpaceMessage
import com.linnaspro.app.archiveSelectedMessages
import com.linnaspro.app.clearReply
import com.linnaspro.app.closeSearch
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.copySelected
import com.linnaspro.app.copyToClipboard
import com.linnaspro.app.currentReplyPreviewFor
import com.linnaspro.app.deleteSelected
import com.linnaspro.app.destroyBurnMessage
import com.linnaspro.app.exitSelect
import com.linnaspro.app.exportSelectedMessages
import com.linnaspro.app.fmtSize
import com.linnaspro.app.moveDraftToVault
import com.linnaspro.app.fmtTime
import com.linnaspro.app.highlightMatches
import com.linnaspro.app.isMine
import com.linnaspro.app.locateMessage
import com.linnaspro.app.openImageAttachment
import com.linnaspro.app.openSearch
import com.linnaspro.app.openSpaceUrl
import com.linnaspro.app.pinMessage
import com.linnaspro.app.reactMessage
import com.linnaspro.app.retryPending
import com.linnaspro.app.revealMessage
import com.linnaspro.app.scheduleSearch
import com.linnaspro.app.scrollToSeq
import com.linnaspro.app.sendText
import com.linnaspro.app.senderName
import com.linnaspro.app.spaceAttachmentUrl
import com.linnaspro.app.showAttachmentActions
import com.linnaspro.app.showProtoChatMoreSheet
import com.linnaspro.app.showProtoMergeForwardSheet
import com.linnaspro.app.showProtoMessageActions
import com.linnaspro.app.showProtoThreadSheet
import com.linnaspro.app.sourceText
import com.linnaspro.app.startReply
import com.linnaspro.app.summaryOf
import com.linnaspro.app.toggleBurnMode
import com.linnaspro.app.toggleSelect
import com.linnaspro.app.toggleSelectAllVisible
import com.linnaspro.app.backToSpaceHome
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 原型聊天页:顶栏 / 搜索 / 置顶 / 多选 / 消息 / 输入区。 */
@Composable
internal fun SpaceChatScreen(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    val searchActive = a.searchMode && (a.searchInput.isNotBlank() || a.searchFilter != SpaceSearchFilter.ALL)
    val pool = remember(a.messages, a.searchResults, a.searchMode) {
        if (a.searchMode && a.searchResults.isNotEmpty()) {
            (a.messages + a.searchResults).distinctBy { it.seq }.sortedBy { it.seq }
        } else a.messages
    }
    val matches = remember(pool, a.searchInput, a.searchFilter) {
        pool.filter { spaceSearchMatch(it, a.searchInput, a.searchFilter) }
    }
    LaunchedEffect(matches.size) {
        a.currentMatchIndex = if (matches.isEmpty()) -1 else a.currentMatchIndex.coerceIn(0, matches.lastIndex)
    }

    Column(Modifier.fillMaxSize().background(lin.ink)) {
        SpaceChatTopBar(a)
        if (a.searchMode) SpaceProtoSearchBar(a, matches)
        val pinned = a.messages.firstOrNull { it.pinned }
        if (pinned != null && !searchActive) SpacePinnedBar(a, pinned)
        if (a.selecting) SpaceMultiBar(a)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            SpaceProtoMessageList(a, pool, matches, searchActive)
        }
        if (a.uploadName.isNotBlank()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(
                    a.uploadLabel.ifBlank { stringResource(R.string.space_uploading, a.uploadName) },
                    style = LinNasType.overline.copy(color = lin.textDim),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { a.uploadRatio.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = lin.primary,
                    trackColor = lin.surfaceHigh,
                )
            }
        }
        SpaceProtoComposer(a)
    }
}

@Composable
private fun SpaceChatTopBar(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    val online = conversationOnlineCount(
        a.conversations.firstOrNull { it.id == a.activeConv } ?: a.conversations.firstOrNull { it.isSelf }
            ?: a.conversations.firstOrNull { true }
            ?: SpaceConversation("", SpaceConversation.SELF, ""),
        a.peers,
    )
    val subtitle = when {
        a.convKind == SpaceConversation.GROUP -> stringResource(R.string.space_member_count, a.conversations.firstOrNull { it.id == a.activeConv }?.members?.size ?: 0)
        online > 0 -> stringResource(R.string.space_online_count, online)
        a.dropDir.isNotBlank() -> a.dropDir
        else -> stringResource(R.string.space_home_subtitle)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(lin.surface)
            .border(1.dp, lin.outline.copy(alpha = 0.45f))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpaceIconButton(R.drawable.ic_back, stringResource(R.string.action_back), { a.backToSpaceHome() })
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    a.convTitleText.ifBlank { stringResource(R.string.space_self_devices) },
                    style = LinNasType.bodySmall.copy(color = lin.text),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (online > 0) {
                    Spacer(Modifier.width(4.dp))
                    SpaceBadge(stringResource(R.string.space_members_online), lin.success.copy(alpha = 0.18f), lin.success)
                }
            }
            Text(
                subtitle,
                style = LinNasType.overline.copy(color = lin.textDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SpaceIconButton(R.drawable.ic_search, stringResource(R.string.space_action_search), { a.openSearch() })
        SpaceIconButton(
            R.drawable.ic_sheet_check,
            stringResource(R.string.ui_multi_select_copy),
            {
                if (a.selecting) a.exitSelect() else {
                    a.selecting = true
                    a.selectedSeqs = emptySet()
                }
            },
            tint = if (a.selecting) lin.primary else lin.textDim,
        )
        SpaceIconButton(R.drawable.ic_more, stringResource(R.string.ui_attachment_actions), { showProtoChatMoreSheet(a) })
    }
}

@Composable
private fun SpaceProtoSearchBar(a: SpaceActivity, matches: List<SpaceMessage>) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(lin.surface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(lin.surfaceHigh)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_search),
                contentDescription = null,
                tint = lin.textDim,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(6.dp))
            BasicTextField(
                value = a.searchInput,
                onValueChange = { a.searchInput = it; a.scheduleSearch() },
                singleLine = true,
                textStyle = LinNasType.bodySmall.copy(color = lin.text),
                cursorBrush = SolidColor(lin.primary),
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                decorationBox = { inner ->
                    Box {
                        inner()
                        if (a.searchInput.isEmpty()) {
                            Text(
                                stringResource(R.string.space_search_hint),
                                style = LinNasType.bodySmall.copy(color = lin.textDim),
                                maxLines = 1,
                            )
                        }
                    }
                },
            )
            if (a.searchInput.isNotBlank()) {
                Text(
                    "${if (matches.isEmpty()) 0 else a.currentMatchIndex + 1}/${matches.size}",
                    style = LinNasType.overline.copy(color = lin.textDim),
                    maxLines = 1,
                )
                SpaceIconButton(
                    R.drawable.ic_sort_up,
                    stringResource(R.string.space_search_previous),
                    {
                        if (matches.isEmpty()) return@SpaceIconButton
                        a.currentMatchIndex = (a.currentMatchIndex - 1 + matches.size) % matches.size
                        a.lifecycleScope.launch { a.locateMessage(matches[a.currentMatchIndex]) }
                    },
                    tint = lin.textDim,
                    buttonSize = 24.dp,
                )
                SpaceIconButton(
                    R.drawable.ic_sort_down,
                    stringResource(R.string.space_search_next),
                    {
                        if (matches.isEmpty()) return@SpaceIconButton
                        a.currentMatchIndex = (a.currentMatchIndex + 1) % matches.size
                        a.lifecycleScope.launch { a.locateMessage(matches[a.currentMatchIndex]) }
                    },
                    tint = lin.textDim,
                    buttonSize = 24.dp,
                )
            }
            SpaceIconButton(R.drawable.ic_close, stringResource(R.string.action_cancel), { a.closeSearch() }, tint = lin.textDim, modifier = Modifier.size(24.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            SpaceSearchFilter.entries.forEach { filter ->
                val active = a.searchFilter == filter
                Text(
                    stringResource(
                        when (filter) {
                            SpaceSearchFilter.ALL -> R.string.space_search_filter_all
                            SpaceSearchFilter.TEXT -> R.string.space_search_filter_text
                            SpaceSearchFilter.IMAGE -> R.string.space_search_filter_image
                            SpaceSearchFilter.LINK -> R.string.space_search_filter_link
                            SpaceSearchFilter.STARRED -> R.string.space_search_filter_starred
                        },
                    ),
                    style = LinNasType.overline.copy(color = if (active) lin.onPrimary else lin.textDim),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) lin.primary else lin.surfaceHigh)
                        .clickable { a.searchFilter = filter }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun SpacePinnedBar(a: SpaceActivity, m: SpaceMessage) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(LinNasAccents.warn.copy(alpha = 0.14f))
            .clickable { a.scrollToSeq(m.seq) }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_upload), contentDescription = null, tint = LinNasAccents.amber, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            stringResource(R.string.space_reply_quote, a.senderName(m), a.summaryOf(m).take(40)),
            style = LinNasType.overline.copy(color = lin.text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        SpaceIconButton(R.drawable.ic_close, stringResource(R.string.space_unpin), { a.pinMessage(m, false) }, tint = lin.textDim, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun SpaceMultiBar(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(LinNasAccents.scrimStrong)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            stringResource(R.string.space_selected_count, a.selectedSeqs.size),
            style = LinNasType.overline.copy(color = LinNasAccents.blue),
        )
        MultiAction(stringResource(R.string.space_multi_select_all)) { a.toggleSelectAllVisible() }
        MultiAction(stringResource(R.string.space_action_copy)) { a.copySelected() }
        MultiAction(stringResource(R.string.space_multi_merge_forward)) { showProtoMergeForwardSheet(a) }
        MultiAction(stringResource(R.string.space_multi_archive)) { a.archiveSelectedMessages() }
        MultiAction(stringResource(R.string.space_action_export)) { a.exportSelectedMessages() }
        MultiAction(stringResource(R.string.action_delete), danger = true, enabled = a.selectedSeqs.isNotEmpty()) { a.deleteSelected() }
        MultiAction(stringResource(R.string.action_cancel)) { a.exitSelect() }
    }
}

@Composable
private fun MultiAction(label: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Text(
        label,
        style = LinNasType.overline.copy(color = LinNasAccents.onHero.copy(alpha = if (enabled) 1f else 0.4f)),
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (danger) lin.danger else LinNasAccents.onHero.copy(alpha = 0.14f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    )
}

// ---- 消息列表 ----

internal sealed interface SpaceProtoRow {
    data class Day(val daySec: Long) : SpaceProtoRow
    data class Msg(val m: SpaceMessage) : SpaceProtoRow
    data class Pend(val p: SpaceActivity.PendingSend, val idx: Int) : SpaceProtoRow
    data object Sending : SpaceProtoRow
}

internal fun buildProtoRows(
    messages: List<SpaceMessage>,
    pending: List<SpaceActivity.PendingSend>,
    sending: String,
): List<SpaceProtoRow> {
    val out = ArrayList<SpaceProtoRow>()
    var lastDay = -1L
    messages.forEach { m ->
        val day = m.created / 86_400L
        if (day != lastDay) {
            lastDay = day
            out.add(SpaceProtoRow.Day(m.created))
        }
        out.add(SpaceProtoRow.Msg(m))
    }
    pending.forEachIndexed { i, p -> out.add(SpaceProtoRow.Pend(p, i)) }
    if (sending.isNotBlank()) out.add(SpaceProtoRow.Sending)
    return out
}

@Composable
private fun SpaceProtoMessageList(
    a: SpaceActivity,
    pool: List<SpaceMessage>,
    matches: List<SpaceMessage>,
    searchActive: Boolean,
) {
    val lin = LocalLinNasColors.current
    val rows = remember(a.messages, a.pending, a.sendingPreview, pool, matches, searchActive) {
        val base = buildProtoRows(a.messages, a.pending, a.sendingPreview)
        if (!searchActive) base
        else {
            val visible = matches.map { it.seq }.toSet()
            base.mapNotNull { row ->
                when (row) {
                    is SpaceProtoRow.Day -> null
                    is SpaceProtoRow.Msg -> row.takeIf { it.m.seq in visible }
                    else -> null
                }
            }
        }
    }
    if (searchActive && rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.space_search_no_result), style = LinNasType.bodySmall.copy(color = lin.textDim))
        }
        return
    }
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.ui_no_messages_yet), style = LinNasType.subtitle.copy(color = lin.text))
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.ui_type_below_or_tap_the), style = LinNasType.overline.copy(color = lin.textDim))
            }
        }
        return
    }
    var scrolledConv by remember { mutableStateOf("") }
    val lastKey = when (val last = rows.lastOrNull()) {
        is SpaceProtoRow.Msg -> "m${last.m.seq}"
        is SpaceProtoRow.Day -> "d${last.daySec}"
        is SpaceProtoRow.Pend -> "p${last.idx}"
        SpaceProtoRow.Sending -> "sending"
        null -> ""
    }
    LaunchedEffect(a.activeConv, rows.size, lastKey) {
        if (rows.isEmpty()) return@LaunchedEffect
        val switched = scrolledConv != a.activeConv
        val info = a.listState.layoutInfo
        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
        val nearBottom = info.visibleItemsInfo.isEmpty() || lastVisible >= info.totalItemsCount - 3
        if (switched || nearBottom) {
            val target = rows.lastIndex
            a.listState.scrollToItem(target)
            delay(40)
            if (a.listState.firstVisibleItemIndex < target - 2) a.listState.scrollToItem(target)
            delay(120)
            if (a.listState.firstVisibleItemIndex < target - 2) a.listState.scrollToItem(target)
            scrolledConv = a.activeConv
        }
    }
    LazyColumn(
        state = a.listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(items = rows, key = { row ->
            when (row) {
                is SpaceProtoRow.Day -> "d${row.daySec}"
                is SpaceProtoRow.Msg -> "m${row.m.seq}"
                is SpaceProtoRow.Pend -> "p${row.idx}"
                SpaceProtoRow.Sending -> "sending"
            }
        }) { row ->
            when (row) {
                is SpaceProtoRow.Day -> SpaceDayDivider(row.daySec)
                is SpaceProtoRow.Msg -> SpaceProtoMessageRow(a, row.m, searchActive)
                is SpaceProtoRow.Pend -> SpacePendingRow(a, row.p)
                SpaceProtoRow.Sending -> SpaceSendingRow(a.sendingPreview)
            }
        }
    }
}

@Composable
private fun SpaceDayDivider(sec: Long) {
    val lin = LocalLinNasColors.current
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            aDayLabel(sec),
            style = LinNasType.overline.copy(color = lin.textDim),
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(lin.surfaceHigh)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun aDayLabel(sec: Long): String {
    val ctx = LocalContext.current
    return remember(sec) {
        val pattern = ctx.getString(R.string.space_day_format)
        java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(java.util.Date(sec * 1000))
    }
}

@Composable
private fun SpaceProtoMessageRow(a: SpaceActivity, m: SpaceMessage, searching: Boolean) {
    val lin = LocalLinNasColors.current
    val mine = a.isMine(m)
    val selected = a.selecting && m.seq in a.selectedSeqs
    val shape = RoundedCornerShape(14.dp)
    val rowModifier = Modifier
        .fillMaxWidth(0.88f)
        .then(if (selected) Modifier.background(lin.primary.copy(alpha = 0.14f), shape) else Modifier)
        .combinedClickable(
            onClick = {
                if (a.selecting) a.toggleSelect(m.seq)
                else if (a.burnSeqs.contains(m.seq)) a.destroyBurnMessage(m)
            },
            onLongClick = { if (!a.selecting) showProtoMessageActions(a, m) },
        )
        .padding(vertical = 2.dp)

    Row(
        rowModifier,
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (a.selecting) {
            Box(
                Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(50))
                    .border(2.dp, if (selected) lin.primary else lin.outline, RoundedCornerShape(50))
                    .background(if (selected) lin.primary else lin.surface)
                    .clickable { a.toggleSelect(m.seq) },
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Text("✓", style = LinNasType.overline.copy(color = lin.onPrimary))
            }
            Spacer(Modifier.width(4.dp))
        }
        if (!mine) {
            SpaceAvatar(a.senderName(m), mine = false)
            Spacer(Modifier.width(6.dp))
        }
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Column(
                Modifier
                    .clip(RoundedCornerShape(topStart = 15.dp, topEnd = 15.dp, bottomStart = if (mine) 15.dp else 4.dp, bottomEnd = if (mine) 4.dp else 15.dp))
                    .background(if (mine) lin.primary else lin.surface)
                    .border(1.dp, if (mine) lin.primary else lin.outline, RoundedCornerShape(15.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            ) {
                if (a.burnSeqs.contains(m.seq)) {
                    Text(
                        stringResource(R.string.space_burn_badge),
                        style = LinNasType.overline.copy(color = LinNasAccents.amber),
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                if (m.replyTo > 0) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (mine) lin.onPrimary.copy(alpha = 0.18f) else lin.surfaceHigh)
                            .clickable { a.scrollToSeq(m.replyTo) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(stringResource(R.string.space_reply_prefix, m.replySender), style = LinNasType.overline.copy(color = if (mine) lin.onPrimary else lin.primary))
                        Text(
                            m.replyText.ifBlank { stringResource(R.string.ui_attachment) },
                            style = LinNasType.overline.copy(color = if (mine) lin.onPrimary else lin.textDim),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (m.text.isNotBlank()) {
                    Text(
                        highlightMatches(a.summaryOf(m), if (searching) a.searchQuery else "", LinNasAccents.amber),
                        style = LinNasType.bodySmall.copy(color = if (mine) lin.onPrimary else lin.text),
                    )
                }
                m.attachments.forEach { att ->
                    Spacer(Modifier.height(6.dp))
                    SpaceProtoAttachment(a, att, mine)
                }
                spaceFirstUrl(m.text)?.let { url ->
                    Spacer(Modifier.height(6.dp))
                    SpaceLinkCard(url)
                }
            }
            if (m.reactions.isNotEmpty()) {
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    m.reactions.forEach { r ->
                        val reacted = r.devices.contains(com.linnaspro.app.Prefs.deviceId())
                        Text(
                            "${r.emoji} ${r.devices.size}",
                            style = LinNasType.overline.copy(color = if (reacted) lin.primary else lin.textDim),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (reacted) lin.primary.copy(alpha = 0.16f) else lin.surfaceHigh)
                                .clickable { a.reactMessage(m, r.emoji, !reacted) }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Row(
                Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
            ) {
                if (m.starred) {
                    Text(stringResource(R.string.space_star_tag), style = LinNasType.overline.copy(color = LinNasAccents.amber))
                    Spacer(Modifier.width(4.dp))
                }
                if (m.pinned) {
                    Text(stringResource(R.string.space_pin_tag), style = LinNasType.overline.copy(color = lin.primary))
                    Spacer(Modifier.width(4.dp))
                }
                Text(a.senderName(m), style = LinNasType.overline.copy(color = lin.textDim), maxLines = 1)
                if (m.deviceName.isNotBlank()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        m.platform.ifBlank { m.deviceName },
                        style = LinNasType.overline.copy(color = if (mine) lin.primary else lin.success),
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(a.fmtTime(m.created), style = LinNasType.overline.copy(color = lin.textDim))
                if (mine) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(if (m.attachments.isNotEmpty()) R.string.space_status_saved else R.string.space_status_synced),
                        style = LinNasType.overline.copy(color = lin.success),
                    )
                }
                if (m.replyTo > 0) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(R.string.space_thread_badge),
                        style = LinNasType.overline.copy(color = lin.primary),
                        modifier = Modifier.clickable { showProtoThreadSheet(a, m) },
                    )
                }
            }
        }
        if (mine) {
            Spacer(Modifier.width(6.dp))
            SpaceAvatar(a.senderName(m), mine = true)
        }
    }
}

@Composable
private fun SpaceAvatar(name: String, mine: Boolean) {
    val lin = LocalLinNasColors.current
    Box(
        Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(50))
            .then(
                if (mine) {
                    Modifier.background(Brush.linearGradient(listOf(lin.primary, LinNasAccents.blue)), RoundedCornerShape(50))
                } else {
                    Modifier.background(lin.surfaceHigh, RoundedCornerShape(50))
                },
            )
            .border(1.dp, if (mine) lin.primary else lin.outline, RoundedCornerShape(50)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.take(1).ifBlank { "·" },
            style = LinNasType.overline.copy(color = if (mine) lin.onPrimary else lin.primary),
        )
    }
}

@Composable
private fun SpaceProtoAttachment(a: SpaceActivity, att: SpaceAttachment, mine: Boolean) {
    val lin = LocalLinNasColors.current
    if (att.mime.startsWith("image/")) {
        Column(
            Modifier
                .width(150.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(lin.surface)
                .border(1.dp, lin.outline, RoundedCornerShape(13.dp))
                .combinedClickable(
                    onClick = { a.openImageAttachment(att) },
                    onLongClick = { a.showAttachmentActions(att) },
                ),
        ) {
            AndroidView(
                factory = { ctx ->
                    android.widget.ImageView(ctx).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        contentDescription = att.name
                    }
                },
                update = { iv ->
                    val url = a.client.spaceAttachmentUrl(att)
                    if (iv.tag != url) {
                        iv.tag = url
                        iv.load(url)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(RoundedCornerShape(9.dp)),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                SpaceIconButton(R.drawable.ic_download, stringResource(R.string.ui_download_to_phone), { a.showAttachmentActions(att) }, tint = lin.textDim, buttonSize = 28.dp)
                SpaceIconButton(R.drawable.ic_file, stringResource(R.string.ui_save_to_library), { a.showAttachmentActions(att) }, tint = lin.textDim, buttonSize = 28.dp)
                SpaceIconButton(R.drawable.ic_link, stringResource(R.string.space_action_copy), { a.copyToClipboard(att.name) }, tint = lin.textDim, buttonSize = 28.dp)
            }
        }
    } else {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (mine) lin.onPrimary.copy(alpha = 0.16f) else lin.surfaceHigh)
                .combinedClickable(
                    onClick = { a.showAttachmentActions(att) },
                    onLongClick = { a.showAttachmentActions(att) },
                )
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (att.mime.startsWith("video/")) R.drawable.ic_video else R.drawable.ic_file),
                contentDescription = null,
                tint = if (mine) lin.onPrimary else lin.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(att.name, style = LinNasType.overline.copy(color = if (mine) lin.onPrimary else lin.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(a.fmtSize(att.size), style = LinNasType.overline.copy(color = if (mine) lin.onPrimary.copy(alpha = 0.75f) else lin.textDim))
            }
        }
    }
}

@Composable
private fun SpaceLinkCard(url: String) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(lin.surfaceHigh)
            .border(1.dp, lin.outline, RoundedCornerShape(9.dp))
            .clickable { openSpaceUrl(url) }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_link), contentDescription = null, tint = lin.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(url, style = LinNasType.overline.copy(color = lin.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                url.substringAfter("//").substringBefore("/").ifBlank { stringResource(R.string.space_search_filter_link) },
                style = LinNasType.overline.copy(color = lin.textDim),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SpacePendingRow(a: SpaceActivity, p: SpaceActivity.PendingSend) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth(0.88f)
            .clickable { a.retryPending(p) },
        horizontalAlignment = Alignment.End,
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(lin.surfaceHigh)
                .border(1.dp, lin.outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            if (p.text.isNotBlank()) {
                Text(p.text, style = LinNasType.bodySmall.copy(color = lin.text))
            }
            val name = p.attachment?.name ?: p.name
            if (name.isNotBlank()) Text(name, style = LinNasType.overline.copy(color = lin.textDim))
        }
        Text(stringResource(R.string.space_status_failed_retry), style = LinNasType.overline.copy(color = lin.danger))
    }
}

@Composable
private fun SpaceSendingRow(text: String) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth(0.88f), horizontalAlignment = Alignment.End) {
        Text(
            text,
            style = LinNasType.bodySmall.copy(color = lin.onPrimary),
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(lin.primary.copy(alpha = 0.6f))
                .padding(horizontal = 12.dp, vertical = 9.dp),
        )
        Text(stringResource(R.string.space_status_sending), style = LinNasType.overline.copy(color = lin.textDim))
    }
}

// ---- 输入区 ----

@Composable
private fun SpaceProtoComposer(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        a.composerFocus = focus
        focus.requestFocus()
    }
    val mentionQuery = spaceMentionQuery(a.inputText)
    val candidates = if (mentionQuery != null) {
        spaceMentionCandidates(
            mentionQuery,
            a.conversations.firstOrNull { it.id == a.activeConv }?.members?.map { it.name }.orEmpty(),
            a.peers.filterNot { it.self }.map { it.name },
        )
    } else emptyList()

    Column(
        Modifier
            .fillMaxWidth()
            .background(lin.surface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        if (isSensitiveDraft(a.inputText)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(lin.danger.copy(alpha = 0.10f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.space_composer_sensitive),
                    style = LinNasType.overline.copy(color = lin.danger),
                    modifier = Modifier.weight(1f),
                )
                SpaceTextButton(stringResource(R.string.space_composer_to_vault), { a.moveDraftToVault() }, color = lin.danger)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.space_storage_pill, a.dropDir.ifBlank { "Chat/my_device" }),
                style = LinNasType.overline.copy(color = lin.textDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(12.dp))
                    .background(lin.surfaceHigh)
                    .clickable { a.copyToClipboard(a.dropDir) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (a.replyTarget != null) {
                Spacer(Modifier.width(6.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(lin.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        a.currentReplyPreviewFor(a.replyTarget!!).take(40),
                        style = LinNasType.overline.copy(color = lin.primary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SpaceIconButton(R.drawable.ic_close, stringResource(R.string.action_cancel), { a.clearReply() }, tint = lin.primary, buttonSize = 20.dp)
                }
            }
        }
        if (candidates.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                candidates.forEach { name ->
                    Text(
                        "@$name",
                        style = LinNasType.overline.copy(color = lin.primary),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(lin.primary.copy(alpha = 0.12f))
                            .clickable { a.inputText = spaceApplyMention(a.inputText, name) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(lin.surfaceHigh)
                .border(1.dp, lin.outline, RoundedCornerShape(22.dp))
                .padding(horizontal = 5.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            SpaceIconButton(
                R.drawable.ic_upload,
                stringResource(R.string.space_upload_attachment),
                { a.pickFiles.launch(arrayOf("*/*")) },
                tint = lin.primary,
                modifier = Modifier.size(34.dp),
            )
            SpaceIconButton(
                R.drawable.ic_image,
                stringResource(R.string.space_pick_images),
                { a.pickVisual.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                tint = lin.primary,
                modifier = Modifier.size(34.dp),
            )
            SpaceIconButton(
                R.drawable.ic_eye_off,
                stringResource(R.string.space_composer_burn),
                { a.toggleBurnMode() },
                tint = if (a.burnMode) LinNasAccents.amber else lin.textDim,
                modifier = Modifier.size(34.dp),
            )
            BasicTextField(
                value = a.inputText,
                onValueChange = { a.inputText = it },
                maxLines = 4,
                textStyle = LinNasType.bodySmall.copy(color = lin.text),
                cursorBrush = SolidColor(lin.primary),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 34.dp, max = 88.dp)
                    .padding(horizontal = 4.dp)
                    .focusRequester(focus),
                decorationBox = { inner ->
                    Box(Modifier.padding(vertical = 6.dp)) {
                        inner()
                        if (a.inputText.isEmpty()) {
                            Text(
                                stringResource(R.string.space_composer_hint_proto),
                                style = LinNasType.bodySmall.copy(color = lin.textDim),
                                maxLines = 1,
                            )
                        }
                    }
                },
            )
            val canSend = a.inputText.isNotBlank() && !a.sending
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(50))
                    .then(
                        if (canSend) {
                            Modifier.background(Brush.linearGradient(listOf(lin.primary, LinNasAccents.blue)), RoundedCornerShape(50))
                        } else {
                            Modifier.background(lin.surfaceHigh, RoundedCornerShape(50))
                        },
                    )
                    .clickable(enabled = canSend) { a.sendText() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_send),
                    contentDescription = stringResource(R.string.ui_send),
                    tint = if (canSend) lin.onPrimary else lin.textDim,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
