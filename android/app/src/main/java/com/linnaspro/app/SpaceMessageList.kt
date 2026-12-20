@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.linnaspro.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import kotlinx.coroutines.delay
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.ui.space.SpaceConversation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 消息列表(Compose):状态驱动渲染。行模型 [SpaceRow] 与构建器 [buildSpaceRows]
 * 是纯函数,配单测;气泡/附件/引用块等仍挂在 [SpaceActivity] 扩展上。
 *
 * 右侧气泡判定沿用 isMine():sentSeqs(本会话本机发出的 seq)→ 本机 deviceId →
 * 服务端设备 ID,逻辑在 SpaceSelectSearch.kt,迁移不改判定本身。
 */

/** 列表行模型:日期分隔 / 已入库消息 / 发送失败的本地待重试条目。 */
internal sealed interface SpaceRow {
    data class Day(val daySec: Long) : SpaceRow
    data class Msg(val m: SpaceMessage) : SpaceRow
    data class Pend(val p: SpaceActivity.PendingSend, val idx: Int) : SpaceRow
}

internal val SpaceRow.rowKey: String
    get() = when (this) {
        is SpaceRow.Day -> "d${daySec / 86_400L}"
        is SpaceRow.Msg -> "m${m.seq}"
        is SpaceRow.Pend -> "p$idx"
    }

internal val SpaceRow.rowType: String
    get() = when (this) {
        is SpaceRow.Day -> "day"
        is SpaceRow.Msg -> "msg"
        is SpaceRow.Pend -> "pending"
    }

/** 纯函数:把消息按日分组并追加待发送条目,顺序即列表顺序。 */
internal fun buildSpaceRows(
    messages: List<SpaceMessage>,
    pending: List<SpaceActivity.PendingSend>,
): List<SpaceRow> {
    val rows = ArrayList<SpaceRow>(messages.size + pending.size + 8)
    var lastDay = -1L
    for (m in messages) {
        val day = m.created / 86_400L
        if (day != lastDay) {
            lastDay = day
            rows.add(SpaceRow.Day(m.created))
        }
        rows.add(SpaceRow.Msg(m))
    }
    pending.forEachIndexed { i, p -> rows.add(SpaceRow.Pend(p, i)) }
    return rows
}

internal fun SpaceActivity.spaceRowIndex(seq: Long): Int =
    buildSpaceRows(messages, pending).indexOfFirst { it is SpaceRow.Msg && it.m.seq == seq }

@Composable
internal fun SpaceActivity.render(modifier: Modifier) {
    val lin = LocalLinNasColors.current
    // 消息被删除 / 重载后,清掉已不存在的选中项。
    LaunchedEffect(messages, activeConv) {
        if (selecting) {
            val alive = messages.mapTo(HashSet()) { it.seq }
            val kept = selectedSeqs.filter { it in alive }
            if (kept.size != selectedSeqs.size) {
                selectedSeqs = kept.toSet()
                if (kept.isEmpty()) selecting = false
            }
        }
    }
    if (searchMode) {
        renderSearchResults(modifier)
        return
    }
    if (messages.isEmpty() && pending.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.ui_no_messages_yet),
                    style = LinNasType.subtitle.copy(color = lin.text),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.ui_type_below_or_tap_the),
                    style = LinNasType.caption.copy(color = lin.textDim),
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }
    val rows = remember(messages, pending) { buildSpaceRows(messages, pending) }
    // 进入/切换会话一律定位到最新消息;同一会话里新消息到达时,只在用户本来就在底部附近才自动滚底,
    // 避免读历史时被打断。首帧 layoutInfo 为空时也要滚到底(否则会停在最老一条)。
    var scrolledConv by remember { mutableStateOf("") }
    // 除会话与条数外,再把「最后一行 key」纳入 key:切换会话后旧列表可能先以同样条数留在屏上,
    // 只看 rows.size 会漏掉新消息真正到达的那次重组,导致停在旧位置。
    val lastRowKey = rows.lastOrNull()?.rowKey ?: ""
    LaunchedEffect(activeConv, rows.size, lastRowKey) {
        if (rows.isEmpty()) return@LaunchedEffect
        val switched = scrolledConv != activeConv
        val info = listState.layoutInfo
        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
        val nearBottom = info.visibleItemsInfo.isEmpty() ||
            info.totalItemsCount == 0 ||
            lastVisible >= info.totalItemsCount - 3
        if (switched || nearBottom) {
            val target = rows.lastIndex
            listState.scrollToItem(target)
            // 首帧 layout 尚未测量新项时 scrollToItem 会被夹回顶部:等布局稳定后再补两次。
            delay(40)
            if (listState.firstVisibleItemIndex < target - 2) listState.scrollToItem(target)
            delay(120)
            if (listState.firstVisibleItemIndex < target - 2) listState.scrollToItem(target)
            scrolledConv = activeConv
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items = rows, key = { it.rowKey }, contentType = { it.rowType }) { row ->
            when (row) {
                is SpaceRow.Day -> dayDivider(row.daySec)
                is SpaceRow.Msg -> messageRow(row.m)
                is SpaceRow.Pend -> pendingRow(row.p)
            }
        }
    }
}

/** 日期分隔条:居中胶囊,浅色字。 */
@Composable
internal fun SpaceActivity.dayDivider(sec: Long) {
    val lin = LocalLinNasColors.current
    val pattern = stringResource(R.string.space_day_format)
    val label = remember(sec, pattern) {
        SimpleDateFormat(pattern, Locale.getDefault()).format(Date(sec * 1000))
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            label,
            style = LinNasType.overline.copy(color = lin.textDim),
            modifier = Modifier
                .background(lin.surfaceHigh, RoundedCornerShape(LinNasRadius.SM.dp))
                .padding(horizontal = 12.dp, vertical = 3.dp),
        )
    }
}

@Composable
internal fun SpaceActivity.messageRow(m: SpaceMessage) {
    val lin = LocalLinNasColors.current
    val mine = isMine(m)
    val selected = selecting && m.seq in selectedSeqs
    val click: () -> Unit = if (selecting) ({ toggleSelect(m.seq) }) else ({})
    val longClick: () -> Unit = if (selecting) ({ toggleSelect(m.seq) }) else ({ showMessageActions(m) })
    val base = Modifier
        .fillMaxWidth()
        .then(
            if (selected) {
                Modifier.background(
                    lin.primary.copy(alpha = 30f / 255f),
                    RoundedCornerShape(LinNasRadius.MD.dp),
                )
            } else {
                Modifier
            },
        )
        .combinedClickable(onClick = click, onLongClick = longClick)
        .padding(start = if (mine) 56.dp else 0.dp, end = if (mine) 0.dp else 56.dp)
    Column(base, horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        // 群聊里对端消息在气泡上方标出发送者名 + 设备名,避免同一条消息看不出是谁发的。
        if (convKind == SpaceConversation.GROUP && !mine) {
            val device = m.deviceName
            val senderLine = if (device.isNotBlank()) "${senderName(m)} · $device" else senderName(m)
            Text(
                senderLine,
                style = LinNasType.caption.copy(color = lin.textDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp),
            )
        }
        Column(
            bubbleBackground(mine).padding(horizontal = 13.dp, vertical = 9.dp),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        ) {
            if (m.replyTo > 0) {
                replyQuoteView(m)
            }
            if (m.text.isNotBlank()) {
                Text(
                    m.text,
                    style = LinNasType.body.copy(
                        color = if (mine) lin.onPrimary else lin.text,
                        lineHeight = LinNasType.body.lineHeight * 1.15f,
                    ),
                )
            }
            m.attachments.forEach { a -> attachmentView(a, mine) }
        }
        // 表情回应 pill(点击即切换本机回应)。
        if (m.reactions.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                m.reactions.forEach { r ->
                    val mineReacted = r.devices.contains(Prefs.deviceId())
                    Text(
                        "${r.emoji} ${r.devices.size}",
                        style = LinNasType.caption.copy(
                            color = if (mineReacted) lin.primary else lin.textDim,
                        ),
                        modifier = Modifier
                            .padding(end = 5.dp)
                            .clip(RoundedCornerShape(LinNasRadius.XS.dp))
                            .background(if (mineReacted) lin.primary.copy(alpha = 24f / 255f) else lin.surfaceHigh)
                            .clickable { reactMessage(m, r.emoji, !mineReacted) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            sourceChip(m, mine)
            if (m.pinned) {
                Text(stringResource(R.string.space_pinned), style = LinNasType.caption.copy(color = LinNasAccents.amber), modifier = Modifier.padding(start = 6.dp))
            }
            if (m.starred) {
                Text(stringResource(R.string.space_starred), style = LinNasType.caption.copy(color = LinNasAccents.amber), modifier = Modifier.padding(start = 6.dp))
            }
            if (m.recalled) {
                Text(stringResource(R.string.space_recalled), style = LinNasType.caption.copy(color = lin.textDim), modifier = Modifier.padding(start = 6.dp))
            }
            Text(
                fmtTime(m.created),
                style = LinNasType.caption.copy(color = lin.textDim),
                maxLines = 1,
                modifier = Modifier.padding(start = 6.dp),
            )
            if (!selecting) {
                Icon(
                    painterResource(R.drawable.ic_trash_bin),
                    contentDescription = stringResource(R.string.ui_delete_message),
                    tint = lin.textDim,
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .width(24.dp)
                        .height(24.dp)
                        .clip(RoundedCornerShape(LinNasRadius.XS.dp))
                        .clickable { confirmDelete(m) }
                        .padding(4.dp),
                )
            }
        }
    }
}

/** 气泡内引用块:展示回复目标快照,点击尽量滚到原消息。 */
@Composable
internal fun SpaceActivity.replyQuoteView(m: SpaceMessage) {
    val lin = LocalLinNasColors.current
    val mine = isMine(m)
    val originalMine = messages.firstOrNull { it.seq == m.replyTo }?.let { isMine(it) }
    val label = spaceReplySenderLabel(m.replySender, originalMine)
    val snippet = m.replyText.ifBlank { getString(R.string.ui_attachment) }
    val quote = stringResource(R.string.space_reply_quote, label, snippet)
    val tint = if (mine) lin.onPrimary else lin.primary
    Text(
        quote,
        style = LinNasType.caption.copy(color = if (mine) lin.onPrimary else lin.text),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .background(
                tint.copy(alpha = if (mine) 40f / 255f else 28f / 255f),
                RoundedCornerShape(LinNasRadius.SM.dp),
            )
            .clickable { scrollToSeq(m.replyTo) }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** 发送失败的本地条目:右侧中性气泡 + 「点击重试」。 */
@Composable
internal fun SpaceActivity.pendingRow(p: SpaceActivity.PendingSend) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 56.dp)
            .clickable { retryPending(p) },
        horizontalAlignment = Alignment.End,
    ) {
        Column(
            bubbleBackground(false).padding(horizontal = 13.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (p.replyPreview.isNotBlank()) {
                Text(
                    p.replyPreview,
                    style = LinNasType.caption.copy(color = lin.textDim),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (p.text.isNotBlank()) {
                Text(
                    p.text,
                    style = LinNasType.body.copy(
                        color = lin.text,
                        lineHeight = LinNasType.body.lineHeight * 1.15f,
                    ),
                )
            }
            val attachmentName = p.attachment?.name ?: p.name
            if (attachmentName.isNotBlank()) {
                Text(
                    attachmentName,
                    style = LinNasType.bodySmall.copy(color = lin.text),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            stringResource(R.string.ui_send_failed_tap_to_retry),
            style = LinNasType.caption.copy(color = lin.danger),
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** 来源端标签:PC / Android / iOS + 设备名,一眼看出消息来自哪一端。 */
@Composable
internal fun SpaceActivity.sourceChip(m: SpaceMessage, mine: Boolean) {
    val lin = LocalLinNasColors.current
    Text(
        sourceText(m),
        style = LinNasType.caption.copy(color = lin.textDim),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .background(
                if (mine) lin.primary.copy(alpha = 44f / 255f) else lin.surfaceHigh,
                RoundedCornerShape(LinNasRadius.SM.dp),
            )
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
internal fun SpaceActivity.attachmentView(a: SpaceAttachment, mine: Boolean) {
    val lin = LocalLinNasColors.current
    val fg = if (mine) lin.onPrimary else lin.text
    if (a.mime.startsWith("image/")) {
        // 图片卡片必须锁死在气泡内:固定高度 180dp + CENTER_CROP,
        // 旧实现 fillMaxWidth + aspectRatio(4/3) 遇到长截图会把高度撑破气泡背景板。
        // 点击查看原图走应用内 ImageActivity(缩放/保存),不再跳系统浏览器。
        AndroidView(
            factory = { ctx ->
                android.widget.ImageView(ctx).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    contentDescription = a.name
                }
            },
            update = { iv ->
                val url = client.spaceAttachmentUrl(a)
                if (iv.tag != url) {
                    iv.tag = url
                    iv.load(url)
                }
            },
            modifier = Modifier
                .padding(top = 6.dp)
                .widthIn(max = 210.dp)
                .height(180.dp)
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .combinedClickable(
                    onClick = { openImageAttachment(a) },
                    onLongClick = { showAttachmentActions(a) },
                ),
        )
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(top = 6.dp, bottom = 2.dp)
                .combinedClickable(
                    onClick = { if (isPlayable(a)) playAttachment(a) else showAttachmentActions(a) },
                    onLongClick = { showAttachmentActions(a) },
                ),
        ) {
            AndroidView(
                factory = { ctx ->
                    android.widget.ImageView(ctx).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        contentDescription = ""
                    }
                },
                update = { iv ->
                    // 非图片附件:用服务端首帧/文档缩略图,失败(404/网络)回落类型图标。
                    val url = client.spaceAttachmentThumbUrl(a)
                    if (iv.tag != url) {
                        iv.tag = url
                        iv.loadThumb(url) {
                            placeholder(R.drawable.ic_file)
                            error(R.drawable.ic_file)
                        }
                    }
                },
                modifier = Modifier.width(36.dp).height(36.dp),
            )
            Text(
                "${a.name}\n${fmtSize(a.size)}",
                style = LinNasType.bodySmall.copy(color = fg),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
            )
            Icon(
                painterResource(R.drawable.ic_more),
                contentDescription = stringResource(R.string.ui_attachment_actions),
                tint = fg,
                modifier = Modifier
                    .width(24.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(LinNasRadius.XS.dp))
                    .clickable { showAttachmentActions(a) },
            )
        }
    }
}

/** 本机消息用主题色气泡靠右,对端消息用中性气泡靠左,并在靠屏幕外侧的下角保留一个尖角。 */
@Composable
internal fun SpaceActivity.bubbleBackground(mine: Boolean): Modifier {
    val lin = LocalLinNasColors.current
    val r = LinNasRadius.LG.dp
    val small = LinNasRadius.XS.dp
    // 本机(靠右)尖角在右下;对端(靠左)尖角在左下——尖角永远朝屏幕外侧。
    val shape = RoundedCornerShape(
        topStart = r,
        topEnd = r,
        bottomEnd = if (mine) small else r,
        bottomStart = if (mine) r else small,
    )
    return if (mine) {
        val base = lin.primary
        Modifier.background(
            Brush.linearGradient(
                colors = listOf(
                    lerp(base, Color.White, 0.14f),
                    base,
                    lerp(base, Color.Black, 0.08f),
                ),
            ),
            shape,
        )
    } else {
        Modifier
            .background(lin.surface, shape)
            .border(1.dp, lerp(lin.outline, lin.ink, 0.35f), shape)
    }
}

/** 命中词主色高亮(纯函数,供单测)。 */
internal fun highlightMatches(text: String, keyword: String, color: Color): AnnotatedString {
    if (keyword.isBlank()) return AnnotatedString(text)
    val lower = text.lowercase(Locale.getDefault())
    val needle = keyword.lowercase(Locale.getDefault())
    if (needle.isEmpty()) return AnnotatedString(text)
    val builder = AnnotatedString.Builder(text)
    var i = lower.indexOf(needle)
    while (i >= 0) {
        builder.addStyle(SpanStyle(color = color), i, i + needle.length)
        i = lower.indexOf(needle, i + needle.length)
    }
    return builder.toAnnotatedString()
}

@Composable
internal fun SpaceActivity.renderSearchResults(modifier: Modifier) {
    val lin = LocalLinNasColors.current
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        if (searchResults.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().padding(top = 120.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(R.string.ui_no_matching_messages),
                        style = LinNasType.subtitle.copy(color = lin.text),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.ui_try_another_keyword_message_text),
                        style = LinNasType.caption.copy(color = lin.textDim),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            Text(
                stringResource(R.string.space_search_hit_count, searchResults.size),
                style = LinNasType.caption.copy(color = lin.textDim),
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            )
            searchResults.forEach { m ->
                searchResultRow(m)
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** 搜索结果行:发送者 + 时间 + 命中摘要(命中词主色高亮)。 */
@Composable
internal fun SpaceActivity.searchResultRow(m: SpaceMessage) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinNasRadius.ROW.dp))
            .background(lin.surface)
            .clickable { locateMessage(m) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                senderName(m),
                style = LinNasType.caption.copy(color = lin.primary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                sourceText(m),
                style = LinNasType.caption.copy(color = lin.textDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            Text(
                fmtTime(m.created),
                style = LinNasType.caption.copy(color = lin.textDim),
                maxLines = 1,
            )
        }
        val summary = spaceSearchSnippet(summaryOf(m), searchQuery)
        Text(
            highlightMatches(summary, searchQuery, lin.primary),
            style = LinNasType.bodySmall.copy(color = lin.text),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** 消息展示摘要:正文优先,纯附件消息列出附件名。 */
internal fun SpaceActivity.summaryOf(m: SpaceMessage): String =
    m.text.ifBlank { m.attachments.joinToString("、") { it.name } }

/** 引用条与气泡里的发送者展示名。 */
internal fun SpaceActivity.senderName(m: SpaceMessage): String =
    m.sender.ifBlank {
        if (isMine(m)) getString(R.string.ui_me) else m.deviceName.ifBlank { getString(R.string.ui_other_party) }
    }

/** A-17:体积文案只有一份实现 —— 见 [FileFormat.size]。 */
internal fun SpaceActivity.fmtSize(n: Long): String = FileFormat.size(n)

internal fun SpaceActivity.fmtTime(sec: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(sec * 1000))
