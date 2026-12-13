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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView

/**
 * 上传收集箱列表页:页头 + 收集箱卡片列表 + 空态。
 *
 * 只负责版式;拉取/删除/复制/二维码/待审核等动作由 `InboxActivity` 注入。
 */

@Composable
internal fun InboxScreen(
    state: InboxUiState,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onCopy: (InboxCard) -> Unit,
    onQr: (InboxCard) -> Unit,
    onPending: (InboxCard) -> Unit,
    onDelete: (InboxCard) -> Unit,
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
            state.empty -> EmptyStateView(
                kind = EmptyKind.Generic,
                title = stringResource(R.string.inbox_empty_title),
                hint = stringResource(R.string.inbox_empty_hint),
                actionLabel = stringResource(R.string.inbox_new),
                onAction = onCreate,
                modifier = Modifier.fillMaxSize(),
                centerVertically = true,
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.cards, key = { it.id }) { card ->
                    InboxCardView(card, onCopy, onQr, onPending, onDelete)
                }
            }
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

@Composable
internal fun InboxCardView(
    card: InboxCard,
    onCopy: (InboxCard) -> Unit,
    onQr: (InboxCard) -> Unit,
    onPending: (InboxCard) -> Unit,
    onDelete: (InboxCard) -> Unit,
) {
    val lin = LocalLinNasColors.current
    val pendingLabel = if (card.pendingCount > 0) {
        stringResource(R.string.inbox_pending, card.pendingCount, card.pendingSize)
    } else {
        stringResource(R.string.inbox_action_pending)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(lin.surface)
            .border(1.dp, lin.outline.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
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
                Text(
                    text = card.title,
                    color = lin.text,
                    fontSize = LinNasType.SUBTITLE.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.inbox_target) + " · " + card.target,
                    color = lin.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (card.hasPassword) {
                Icon(
                    painter = painterResource(R.drawable.ic_lock),
                    contentDescription = stringResource(R.string.inbox_has_password),
                    tint = lin.textDim,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = card.expiry + " · " + card.summary,
            color = if (card.expired) lin.danger else lin.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InboxTextAction(stringResource(R.string.inbox_action_copy), lin.primary) { onCopy(card) }
            InboxTextAction(stringResource(R.string.inbox_action_qr), lin.primary) { onQr(card) }
            InboxTextAction(pendingLabel, lin.primary) { onPending(card) }
            Spacer(Modifier.weight(1f))
            InboxTextAction(stringResource(R.string.inbox_action_delete), lin.danger) { onDelete(card) }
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
