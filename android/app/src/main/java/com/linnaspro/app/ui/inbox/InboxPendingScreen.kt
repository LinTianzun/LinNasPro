package com.linnaspro.app.ui.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.InboxPendingFile
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView

/**
 * 待审核文件视图:多选(全选只作用于可见行)、归档到目标目录、丢弃。
 *
 * 动作经回调交给 `InboxActivity`;本文件只渲染与选择态展示。
 */

@Composable
internal fun InboxPendingScreen(
    state: InboxUiState,
    onBack: () -> Unit,
    onToggle: (String) -> Unit,
    onToggleAll: () -> Unit,
    onArchive: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    val inbox = state.pendingInbox ?: return
    val pending = inbox.pending
    val visible = pending.map { it.name }
    val allSelected = visible.isNotEmpty() && visible.all { it in state.pendingSelected }
    Column(modifier.fillMaxSize().background(lin.ink)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.action_back),
                color = lin.primary,
                fontSize = LinNasType.BODY.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 160.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    text = stringResource(R.string.inbox_pending_title, inbox.name.ifBlank { inbox.targetVpath }),
                    color = lin.text,
                    fontSize = LinNasType.TITLE.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.inbox_pending_selected, state.pendingSelected.size),
                    color = lin.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(lin.outline.copy(alpha = 0.4f)))
        if (pending.isEmpty()) {
            EmptyStateView(
                kind = EmptyKind.Generic,
                title = stringResource(R.string.inbox_no_pending),
                modifier = Modifier.fillMaxSize(),
                centerVertically = true,
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleAll)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CheckMark(allSelected)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(if (allSelected) R.string.inbox_action_clear_selection else R.string.inbox_action_select_all),
                    color = lin.primary,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(pending, key = { it.name }) { file ->
                    PendingFileRow(file, file.name in state.pendingSelected) { onToggle(file.name) }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InboxActionButton(
                    text = stringResource(R.string.inbox_action_archive),
                    iconRes = R.drawable.ic_archive,
                    enabled = state.pendingSelected.isNotEmpty() && !state.busy,
                    background = lin.primary,
                    foreground = lin.onPrimary,
                    modifier = Modifier.weight(1f),
                    onClick = onArchive,
                )
                InboxActionButton(
                    text = stringResource(R.string.inbox_action_discard),
                    iconRes = R.drawable.ic_trash_bin,
                    enabled = state.pendingSelected.isNotEmpty() && !state.busy,
                    background = lin.danger,
                    foreground = lin.onPrimary,
                    modifier = Modifier.weight(1f),
                    onClick = onDiscard,
                )
            }
        }
    }
}

@Composable
private fun PendingFileRow(file: InboxPendingFile, selected: Boolean, onToggle: () -> Unit) {
    val lin = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(lin.surface)
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckMark(selected)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.name,
                color = lin.text,
                fontSize = LinNasType.BODY.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = inboxSizeText(file.size),
                color = lin.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CheckMark(selected: Boolean) {
    val lin = LocalLinNasColors.current
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) lin.primary else lin.surfaceHigh)
            .border(1.dp, if (selected) lin.primary else lin.outline, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                painter = painterResource(R.drawable.ic_sheet_check),
                contentDescription = null,
                tint = lin.onPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun InboxActionButton(
    text: String,
    iconRes: Int,
    enabled: Boolean,
    background: Color,
    foreground: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = foreground,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            color = foreground,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
