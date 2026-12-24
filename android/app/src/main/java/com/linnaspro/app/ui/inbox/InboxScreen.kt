package com.linnaspro.app.ui.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.InboxItem
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView

/**
 * 上传收集箱列表页:页头 + 统计概览 + 收集箱卡片 + 新建卡片 + 统一「收件与审核」面板。
 *
 * 只负责版式;拉取 / 创建 / 删除 / 复制 / 二维码 / 编辑 / 审核等动作由 `InboxActivity` 注入。
 */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InboxScreen(
    state: InboxUiState,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onCopy: (InboxCard) -> Unit,
    onQr: (InboxCard) -> Unit,
    onPending: (InboxCard) -> Unit,
    onDelete: (InboxCard) -> Unit,
    onEdit: (InboxCard) -> Unit = {},
    onFilter: (InboxCard) -> Unit = {},
    onArchiveRow: (InboxReviewRow) -> Unit = {},
    onDiscardRow: (InboxReviewRow) -> Unit = {},
    onRestoreRow: (InboxReviewRow) -> Unit = {},
    onDetail: (InboxReviewRow) -> Unit = {},
    onLocate: (InboxReviewRow) -> Unit = {},
    onArchiveAll: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    Column(modifier.fillMaxSize().background(lin.ink)) {
        InboxHeader(
            title = stringResource(R.string.inbox_title),
            subtitle = if (state.empty) null else stringResource(R.string.inbox_hint_count, state.cards.size),
            actionText = stringResource(R.string.inbox_new),
            onBack = onBack,
            onAction = onCreate,
        )
        when {
            state.loading -> InboxNotice(stringResource(R.string.dir_picker_loading), lin.textDim)
            state.error != null -> InboxNotice(state.error.orEmpty(), lin.danger)
            state.empty -> Column(Modifier.fillMaxSize()) {
                InboxStats(state)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    EmptyStateView(
                        kind = EmptyKind.Generic,
                        title = stringResource(R.string.inbox_empty_title),
                        hint = stringResource(R.string.inbox_empty_hint),
                        actionLabel = stringResource(R.string.inbox_new),
                        onAction = onCreate,
                        modifier = Modifier.fillMaxSize(),
                        centerVertically = true,
                    )
                }
            }
            else -> InboxContent(
                state, onCopy, onQr, onPending, onDelete, onEdit, onFilter,
                onArchiveRow, onDiscardRow, onRestoreRow, onDetail, onLocate, onArchiveAll, onCreate,
            )
        }
    }
}

@Composable
private fun InboxHeader(
    title: String,
    subtitle: String?,
    actionText: String,
    onBack: () -> Unit,
    onAction: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InboxHeaderButton(stringResource(R.string.action_back), lin.primary, onBack)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(
                text = title,
                color = lin.text,
                fontSize = LinNasType.TITLE.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = lin.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        InboxHeaderButton(actionText, lin.primary, onAction)
    }
}

@Composable
private fun InboxHeaderButton(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text = text,
        color = color,
        fontSize = LinNasType.BODY.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = 160.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun InboxNotice(text: String, color: Color) {
    Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = color,
            fontSize = LinNasType.BODY_SMALL.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 四个统计概览(2×2):收集箱总数 / 正在收集中 / 待审核文件 / 已入库。 */
@Composable
private fun InboxStats(state: InboxUiState) {
    val lin = LocalLinNasColors.current
    val cards = state.cards
    val active = cards.count { !it.disabled && !it.expired }
    val inactive = cards.size - active
    val pendingCount = cards.sumOf { it.pendingCount }
    val pendingBytes = state.items.sumOf { it.pendingBytes }
    val archived = state.items.sumOf { it.records.count { r -> r.status == "archived" } }
    val rejected = state.items.sumOf { it.records.count { r -> r.status == "rejected" } }
    val received = cards.sumOf { it.received }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InboxStatTile(
                R.drawable.ic_upload, lin.primary,
                stringResource(R.string.inbox_stat_boxes),
                cards.size.toString(),
                stringResource(R.string.inbox_stat_boxes_sub, active),
                Modifier.weight(1f),
            )
            InboxStatTile(
                R.drawable.ic_sheet_check, LinNasAccents.green,
                stringResource(R.string.inbox_stat_active),
                active.toString(),
                if (inactive > 0) stringResource(R.string.inbox_stat_inactive_sub, inactive) else stringResource(R.string.inbox_stat_active_sub),
                Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InboxStatTile(
                R.drawable.ic_archive, LinNasAccents.amber,
                stringResource(R.string.inbox_stat_pending),
                pendingCount.toString(),
                if (pendingCount > 0) stringResource(R.string.inbox_stat_pending_sub, inboxSizeText(pendingBytes)) else stringResource(R.string.inbox_stat_pending_zero),
                Modifier.weight(1f),
            )
            InboxStatTile(
                R.drawable.ic_folder, LinNasAccents.blue,
                stringResource(R.string.inbox_stat_archived),
                archived.toString(),
                stringResource(
                    if (rejected > 0) R.string.inbox_stat_archived_sub_rej else R.string.inbox_stat_archived_sub,
                    received, rejected,
                ),
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun InboxStatTile(
    iconRes: Int,
    tint: Color,
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(lin.surface)
            .border(1.dp, lin.outline.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(iconRes), contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = lin.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                value, color = lin.text, fontSize = LinNasType.TITLE.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(sub, color = lin.textDim, fontSize = LinNasType.OVERLINE.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InboxContent(
    state: InboxUiState,
    onCopy: (InboxCard) -> Unit,
    onQr: (InboxCard) -> Unit,
    onPending: (InboxCard) -> Unit,
    onDelete: (InboxCard) -> Unit,
    onEdit: (InboxCard) -> Unit,
    onFilter: (InboxCard) -> Unit,
    onArchiveRow: (InboxReviewRow) -> Unit,
    onDiscardRow: (InboxReviewRow) -> Unit,
    onRestoreRow: (InboxReviewRow) -> Unit,
    onDetail: (InboxReviewRow) -> Unit,
    onLocate: (InboxReviewRow) -> Unit,
    onArchiveAll: (String) -> Unit,
    onCreate: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    val rows = inboxReviewRows(state.items)
    val counts = inboxReviewCounts(rows, state.filterInboxId)
    val filtered = inboxFilterReviewRows(rows, state.filterInboxId, state.reviewStatus, state.reviewQuery)
    val filterCard = state.cards.firstOrNull { it.id == state.filterInboxId }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "stats") { InboxStats(state) }
        if (filterCard != null) {
            item(key = "filter") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(lin.primary.copy(alpha = 0.12f))
                            .clickable { state.filterInboxId = "" }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.inbox_filter_only, filterCard.title) + "  ✕",
                            color = lin.primary,
                            fontSize = LinNasType.CAPTION.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        items(state.cards, key = { "card:${it.id}" }) { card ->
            InboxCardView(
                card = card,
                onCopy = onCopy,
                onQr = onQr,
                onPending = onPending,
                onDelete = onDelete,
                onEdit = onEdit,
                onFilter = onFilter,
                selected = state.filterInboxId == card.id,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        item(key = "add") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(lin.primary.copy(alpha = 0.05f))
                    .border(1.dp, lin.primary.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                    .clickable(onClick = onCreate)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(lin.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_folder_add), contentDescription = null, tint = lin.primary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.inbox_new), color = lin.text,
                        fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.inbox_add_hint), color = lin.textDim,
                        fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        item(key = "review-head") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.inbox_review_title), color = lin.text,
                        fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.SemiBold,
                    )
                    if (counts.pending > 0) {
                        Box(
                            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(LinNasAccents.amber.copy(alpha = 0.18f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                stringResource(R.string.inbox_review_pending_chip, counts.pending),
                                color = LinNasAccents.amber, fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (counts.pending > 0) {
                        InboxTextAction(stringResource(R.string.inbox_archive_all), lin.primary) { onArchiveAll(state.filterInboxId) }
                    }
                }
                // 搜索框
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(lin.surfaceHigh)
                        .border(1.dp, lin.outline.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = lin.textDim, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (state.reviewQuery.isEmpty()) {
                            Text(
                                stringResource(R.string.inbox_review_search_hint), color = lin.textDim,
                                fontSize = LinNasType.BODY_SMALL.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = state.reviewQuery,
                            onValueChange = { state.reviewQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = lin.text, fontSize = LinNasType.BODY_SMALL.sp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (state.reviewQuery.isNotEmpty()) {
                        Text(
                            "✕", color = lin.textDim, fontSize = LinNasType.BODY_SMALL.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { state.reviewQuery = "" }.padding(4.dp),
                        )
                    }
                }
                // 状态筛选
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InboxTabPill(stringResource(R.string.inbox_review_all), counts.all, state.reviewStatus == null) { state.reviewStatus = null }
                    InboxTabPill(stringResource(R.string.inbox_review_pending), counts.pending, state.reviewStatus == InboxReviewStatus.Pending) { state.reviewStatus = InboxReviewStatus.Pending }
                    InboxTabPill(stringResource(R.string.inbox_review_archived), counts.archived, state.reviewStatus == InboxReviewStatus.Archived) { state.reviewStatus = InboxReviewStatus.Archived }
                    InboxTabPill(stringResource(R.string.inbox_review_rejected), counts.rejected, state.reviewStatus == InboxReviewStatus.Rejected) { state.reviewStatus = InboxReviewStatus.Rejected }
                }
            }
        }
        if (filtered.isEmpty()) {
            item(key = "review-empty") {
                Text(
                    text = stringResource(if (rows.isEmpty()) R.string.inbox_review_empty else R.string.inbox_review_no_match),
                    color = lin.textDim,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
                )
            }
        } else {
            items(filtered, key = { "row:${it.key}" }) { row ->
                InboxReviewRowView(
                    row = row,
                    nowSec = state.nowSec,
                    onArchive = { onArchiveRow(row) },
                    onDiscard = { onDiscardRow(row) },
                    onRestore = { onRestoreRow(row) },
                    onDetail = { onDetail(row) },
                    onLocate = { onLocate(row) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        item(key = "review-tip") {
            Text(
                text = stringResource(R.string.inbox_review_tip),
                color = lin.textDim,
                fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun InboxTabPill(label: String, count: Int, active: Boolean, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) lin.primary.copy(alpha = 0.14f) else lin.surface)
            .border(1.dp, if (active) lin.primary else lin.outline.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (active) lin.primary else lin.textDim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = count.toString(),
            color = if (active) lin.primary else lin.textDim,
            fontSize = LinNasType.OVERLINE.sp,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InboxCardView(
    card: InboxCard,
    onCopy: (InboxCard) -> Unit,
    onQr: (InboxCard) -> Unit,
    onPending: (InboxCard) -> Unit,
    onDelete: (InboxCard) -> Unit,
    onEdit: (InboxCard) -> Unit = {},
    onFilter: (InboxCard) -> Unit = {},
    selected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    val pendingLabel = if (card.pendingCount > 0) {
        stringResource(R.string.inbox_pending, card.pendingCount, card.pendingSize)
    } else {
        stringResource(R.string.inbox_action_pending)
    }
    val stateText = when {
        card.disabled -> stringResource(R.string.inbox_state_off)
        card.expired -> stringResource(R.string.inbox_state_dead)
        else -> stringResource(R.string.inbox_state_active)
    }
    val stateColor = when {
        card.disabled -> lin.textDim
        card.expired -> lin.danger
        else -> LinNasAccents.green
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) lin.primary.copy(alpha = 0.05f) else lin.surface)
            .border(
                1.dp,
                if (selected) lin.primary else lin.outline.copy(alpha = 0.5f),
                RoundedCornerShape(16.dp),
            )
            .clickable { onFilter(card) }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_upload),
                    contentDescription = null,
                    tint = lin.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = card.title,
                        color = lin.text,
                        fontSize = LinNasType.SUBTITLE.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    InboxPill(stateText, stateColor)
                    if (card.pendingCount > 0 && !card.disabled) {
                        InboxPill(stringResource(R.string.inbox_review_pending_chip, card.pendingCount), LinNasAccents.amber)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_folder), contentDescription = null, tint = lin.textDim, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = card.target,
                        color = lin.textDim,
                        fontSize = LinNasType.CAPTION.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = card.description.ifBlank { stringResource(R.string.inbox_no_desc) },
            color = if (card.description.isBlank()) lin.textDim.copy(alpha = 0.6f) else lin.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        // 链接行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(lin.surfaceHigh)
                .clickable { onCopy(card) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_link), contentDescription = null, tint = lin.textDim, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = card.linkPath,
                color = lin.text,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.inbox_action_copy_short),
                color = lin.primary,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(8.dp))
        // 收集进度
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (card.maxFiles > 0) {
                        stringResource(R.string.inbox_progress_limited, card.received, card.maxFiles, card.maxFileMb)
                    } else {
                        stringResource(R.string.inbox_progress_unlimited, card.received, card.maxFileMb)
                    },
                    color = lin.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (card.maxFiles > 0) {
                    Spacer(Modifier.height(5.dp))
                    Box(
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                            .background(lin.text.copy(alpha = 0.08f)),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(card.progressPct / 100f).fillMaxHeight()
                                .clip(RoundedCornerShape(999.dp)).background(lin.primary),
                        )
                    }
                }
            }
            if (card.maxFiles > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = card.progressPct.toString() + "%",
                    color = lin.primary,
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InboxTag(R.drawable.ic_file, card.extText, lin.textDim)
            if (card.autoApprove) InboxTag(R.drawable.ic_sheet_check, stringResource(R.string.inbox_tag_auto), LinNasAccents.green)
            if (card.hasPassword) InboxTag(R.drawable.ic_lock, stringResource(R.string.inbox_has_password), lin.textDim)
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(lin.outline.copy(alpha = 0.4f)))
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = card.expiry,
                color = if (card.expired && !card.disabled) lin.danger else lin.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (card.pendingCount > 0) {
                Text(
                    text = card.summary,
                    color = lin.textDim,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InboxTextAction(stringResource(R.string.inbox_action_copy), lin.primary) { onCopy(card) }
            InboxTextAction(stringResource(R.string.inbox_action_qr), lin.primary) { onQr(card) }
            InboxTextAction(stringResource(R.string.inbox_action_edit), lin.primary) { onEdit(card) }
            InboxTextAction(pendingLabel, lin.primary) { onPending(card) }
            InboxTextAction(stringResource(R.string.inbox_action_delete), lin.danger) { onDelete(card) }
        }
    }
}

@Composable
private fun InboxPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text = text, color = color, fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun InboxTag(iconRes: Int, text: String, color: Color) {
    val lin = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(lin.surfaceHigh)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = color, modifier = Modifier.size(11.dp))
        Spacer(Modifier.width(4.dp))
        Text(text = text, color = color, fontSize = LinNasType.OVERLINE.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InboxReviewRowView(
    row: InboxReviewRow,
    nowSec: Long,
    onArchive: () -> Unit,
    onDiscard: () -> Unit,
    onRestore: () -> Unit,
    onDetail: () -> Unit,
    onLocate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    val kind = inboxKindOf(row.ext)
    val ctx = LocalContext.current
    val timeText = inboxReviewTime(row.time, nowSec, ctx.resources)
    val (iconRes, tint) = when (kind) {
        "image" -> R.drawable.ic_image to LinNasAccents.green
        "video" -> R.drawable.ic_video to lin.primary
        "audio" -> R.drawable.ic_music to LinNasAccents.lilac
        "doc" -> R.drawable.ic_file to LinNasAccents.teal
        "archive" -> R.drawable.ic_archive to LinNasAccents.amber
        else -> R.drawable.ic_file to lin.textDim
    }
    val statusText = when (row.status) {
        InboxReviewStatus.Pending -> stringResource(R.string.inbox_review_pending)
        InboxReviewStatus.Archived -> stringResource(R.string.inbox_review_archived)
        InboxReviewStatus.Rejected -> stringResource(R.string.inbox_review_rejected)
    }
    val statusColor = when (row.status) {
        InboxReviewStatus.Pending -> LinNasAccents.amber
        InboxReviewStatus.Archived -> LinNasAccents.green
        InboxReviewStatus.Rejected -> lin.danger
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(lin.surface)
            .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable(onClick = onDetail)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(iconRes), contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = row.name,
                        color = lin.text,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (row.ext.isNotBlank()) InboxTag(R.drawable.ic_file, row.ext.uppercase(), lin.textDim)
                }
                Text(
                    text = if (row.uploader.isBlank() && row.message.isBlank()) {
                        stringResource(R.string.inbox_anonymous)
                    } else {
                        buildString {
                            append(row.uploader.ifBlank { stringResource(R.string.inbox_anonymous) })
                            if (row.message.isNotBlank()) {
                                append(" · ")
                                append(row.message)
                            }
                        }
                    },
                    color = lin.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            InboxPill(statusText, statusColor)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_upload), contentDescription = null, tint = lin.textDim, modifier = Modifier.size(11.dp))
            Text(
                text = row.inboxName,
                color = lin.textDim,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = inboxSizeText(row.size) + " · " + timeText,
                color = lin.textDim,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            InboxTextAction(stringResource(R.string.inbox_action_detail), lin.primary, onDetail)
            when (row.status) {
                InboxReviewStatus.Pending -> {
                    InboxTextAction(stringResource(R.string.inbox_action_archive_short), lin.primary, onArchive)
                    InboxTextAction(stringResource(R.string.inbox_action_reject), lin.danger, onDiscard)
                }
                InboxReviewStatus.Archived -> {
                    if (row.storedVpath.isNotBlank()) {
                        InboxTextAction(stringResource(R.string.inbox_action_locate), lin.primary, onLocate)
                    }
                    InboxTextAction(stringResource(R.string.inbox_action_restore), lin.danger, onRestore)
                }
                InboxReviewStatus.Rejected -> Unit
            }
        }
    }
}

@Composable
private fun InboxTextAction(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text = text,
        color = color,
        fontSize = LinNasType.BODY_SMALL.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    )
}