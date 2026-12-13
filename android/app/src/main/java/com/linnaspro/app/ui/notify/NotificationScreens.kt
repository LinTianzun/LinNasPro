package com.linnaspro.app.ui.notify

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubSection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 通知中心正文(Compose)。纯展示 + 回调,数据/网络/导航都在 NotificationCenterActivity。
 * 视觉与二级页口径一致:SubColumn 页边距 + SubCard 材质卡 + LinNasType 字号 + 主题色 token。
 */
@Composable
fun NotificationPage(
    items: List<NotifyItem>,
    unread: Int,
    loading: Boolean,
    error: String?,
    filter: NotifyFilter,
    onFilter: (NotifyFilter) -> Unit,
    onOpen: (NotifyItem) -> Unit,
    onAck: (NotifyItem) -> Unit,
) {
    val visible = notifyFiltered(items, filter)
    SubColumn {
        NotifyFilterRow(selected = filter, onSelect = onFilter)

        when {
            loading && items.isEmpty() -> SubLoading()
            error != null && items.isEmpty() -> SubEmpty(
                stringResource(R.string.read_failed_title),
                stringResource(R.string.notify_read_failed_body),
            )
            visible.isEmpty() -> SubEmpty(
                stringResource(R.string.notify_empty),
                stringResource(
                    if (filter == NotifyFilter.All) R.string.notify_empty_hint else R.string.notify_empty_filter,
                ),
            )
            else -> {
                SubSection(stringResource(R.string.notify_summary, items.size, unread))
                visible.forEach { NotifyRow(item = it, onOpen = onOpen, onAck = onAck) }
            }
        }
    }
}

/** 顶部筛选胶囊行:全部 / 未读 / 磁盘 / 索引 / 备份 / 上传。 */
@Composable
private fun NotifyFilterRow(selected: NotifyFilter, onSelect: (NotifyFilter) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        notifyFilters.forEach { f ->
            NotifyChip(label = filterLabel(f), selected = f == selected) { onSelect(f) }
        }
    }
}

@Composable
private fun filterLabel(filter: NotifyFilter): String = stringResource(
    when (filter) {
        NotifyFilter.All -> R.string.notify_filter_all
        NotifyFilter.Unread -> R.string.notify_filter_unread
        NotifyFilter.Disk -> R.string.notify_filter_disk
        NotifyFilter.Index -> R.string.notify_filter_index
        NotifyFilter.Backup -> R.string.notify_filter_backup
        NotifyFilter.Upload -> R.string.notify_filter_upload
    },
)

/** 单个胶囊:选中 = 主色 14% 底 + 主色 35% 描边;未选中 = surfaceHigh 底。 */
@Composable
private fun NotifyChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalLinNasColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) c.primary.copy(alpha = 0.14f) else c.surfaceHigh)
            .border(
                width = 1.dp,
                color = if (selected) c.primary.copy(alpha = 0.35f) else Color.Transparent,
                shape = RoundedCornerShape(999.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = if (selected) c.primary else c.textDim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 一条通知:类型图标 + 标题 + 2 行详情 + 相对时间 + 未读点;已恢复项置灰。 */
@Composable
private fun NotifyRow(item: NotifyItem, onOpen: (NotifyItem) -> Unit, onAck: (NotifyItem) -> Unit) {
    val c = LocalLinNasColors.current
    val unreadItem = notifyIsUnread(item)
    val accent = if (item.active) notifyTint(item.level) else c.textDim
    val titleColor = if (item.active) c.text else c.textDim

    SubCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(11.dp))
                .clickable { onOpen(item) }
                .padding(vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.verticalGradient(listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.10f))),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(notifyIcon(item.type)),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(17.dp),
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (unreadItem) {
                        Box(
                            Modifier
                                .padding(end = 5.dp)
                                .size(7.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(accent),
                        )
                    }
                    Text(
                        text = item.title,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Medium,
                        color = titleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!item.active) RecoveredTag()
                }
                if (item.detail.isNotBlank()) {
                    Text(
                        text = item.detail,
                        fontSize = LinNasType.CAPTION.sp,
                        color = c.textDim,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = relText(item.time),
                    fontSize = LinNasType.CAPTION.sp,
                    color = c.textDim,
                    maxLines = 1,
                )
                if (unreadItem) {
                    Text(
                        text = stringResource(R.string.notify_mark_read),
                        fontSize = LinNasType.CAPTION.sp,
                        color = c.primary,
                        maxLines = 1,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onAck(item) },
                    )
                }
            }
            if (notifyLinkTarget(item.link) != NotifyLinkTarget.None) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = c.textDim.copy(alpha = 0.55f),
                    modifier = Modifier.padding(start = 6.dp).size(14.dp),
                )
            }
        }
    }
}

/** 「已恢复」小标:仅 active=false 时出现。 */
@Composable
private fun RecoveredTag() {
    val c = LocalLinNasColors.current
    Text(
        text = stringResource(R.string.notify_state_recovered),
        fontSize = LinNasType.OVERLINE.sp,
        color = c.textDim,
        maxLines = 1,
        modifier = Modifier
            .padding(start = 6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(c.textDim.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** 通知类型 → 复用已有 drawable。 */
private fun notifyIcon(type: String): Int = when (type) {
    "disk" -> R.drawable.ic_server
    "index" -> R.drawable.ic_index
    "backup" -> R.drawable.ic_cloud
    "upload" -> R.drawable.ic_upload
    else -> R.drawable.ic_info
}

/** 等级 → 语义色:error/warn 用 danger,success 用 success,其余用主色。 */
@Composable
private fun notifyTint(level: String): Color {
    val c = LocalLinNasColors.current
    return when (level) {
        "error", "warn" -> c.danger
        "success" -> c.success
        else -> c.primary
    }
}

/** 渲染相对时间;超过一周回退到绝对时间(MM-dd HH:mm)。 */
@Composable
private fun relText(timeSec: Long): String {
    val now = System.currentTimeMillis() / 1000L
    val rel = notifyRelative(now, timeSec)
    return when (rel.unit) {
        NotifyRelUnit.Now -> stringResource(R.string.notify_time_now)
        NotifyRelUnit.Minutes -> stringResource(R.string.notify_time_minutes, rel.amount)
        NotifyRelUnit.Hours -> stringResource(R.string.notify_time_hours, rel.amount)
        NotifyRelUnit.Days -> stringResource(R.string.notify_time_days, rel.amount)
        NotifyRelUnit.Old -> SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            .format(Date(timeSec * 1000L))
    }
}
