package com.linnaspro.app.ui.share

import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.ShareDaily
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubStats

/** 分享行视图模型。 */
data class ShareRowView(
    val id: String,
    val title: String,
    val subtitle: String,
    val trailing: String,
    val expired: Boolean,
    val disabled: Boolean = false,
    val hasPassword: Boolean = false,
    val oneTime: Boolean = false,
    val allowDownload: Boolean = true,
    val hasBrand: Boolean = false,
    val visits: Long = 0,
    val downloads: Long = 0,
)

/** 分享状态筛选定义:全部 / 有效 / 已过期 / 已停用 / 有密码 / 单次。 */
internal data class ShareFilterDef(val key: String, @androidx.annotation.StringRes val labelRes: Int)

internal val SHARE_FILTERS = listOf(
    ShareFilterDef("", R.string.share_filter_all),
    ShareFilterDef("active", R.string.share_filter_active),
    ShareFilterDef("expired", R.string.share_filter_expired),
    ShareFilterDef("disabled", R.string.share_filter_disabled),
    ShareFilterDef("password", R.string.share_filter_password),
    ShareFilterDef("onetime", R.string.share_filter_onetime),
)

/** 单条分享是否命中状态筛选(纯函数,便于单测)。 */
internal fun shareMatchesFilter(row: ShareRowView, filter: String): Boolean = when (filter) {
    "active" -> !row.expired && !row.disabled
    "expired" -> row.expired
    "disabled" -> row.disabled
    "password" -> row.hasPassword
    "onetime" -> row.oneTime
    else -> true
}

/** 当前筛选下可见的分享行。 */
internal fun visibleShares(rows: List<ShareRowView>, filter: String): List<ShareRowView> =
    if (filter.isEmpty()) rows else rows.filter { shareMatchesFilter(it, filter) }

@Stable
class SharesScreenState {
    var rows by mutableStateOf<List<ShareRowView>>(emptyList())
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    /** 状态筛选键(空串 = 全部),与 SHARE_FILTERS 对应。 */
    var filter by mutableStateOf("")
    /** 批量选择模式:开启后点行是勾选,底部出现「复制链接 / 撤销所选」。 */
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())
    /** 分享详情弹层里的每日统计曲线。 */
    var statsId by mutableStateOf("")
    var statsLoading by mutableStateOf(false)
    var statsDaily by mutableStateOf<List<ShareDaily>>(emptyList())
}

/** 分享管理页内容(v6 卡片式):概览 + 状态筛选胶囊 + 批量操作条 + 分享卡片列表。 */
@Composable
fun SharesScreen(
    state: SharesScreenState,
    onOpen: (String) -> Unit,
    onMore: (String) -> Unit,
    onFilter: (String) -> Unit = {},
    onToggleSelecting: () -> Unit = {},
    onToggleSelect: (String) -> Unit = {},
    onBatchCopy: () -> Unit = {},
    onBatchRevoke: () -> Unit = {},
) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    val valid = state.rows.count { !it.expired && !it.disabled }
    val expired = state.rows.count { it.expired }
    val visible = visibleShares(state.rows, state.filter)
    val selCount = state.selected.size
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            state.error != null -> {
                Text(state.error!!, fontSize = LinNasType.CAPTION.sp, color = lin.danger, modifier = Modifier.padding(8.dp))
            }
            state.loading -> {
                repeat(4) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .background(lin.surfaceHigh.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
                    )
                }
            }
            state.rows.isEmpty() -> {
                Column(
                    Modifier.fillMaxWidth().padding(top = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_link), null,
                        tint = lin.textDim.copy(alpha = 0.4f), modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        ctx.getString(R.string.ui_no_share_links_yet),
                        fontSize = LinNasType.BODY_SMALL.sp, color = lin.textDim,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        ctx.getString(R.string.ui_tap_new_at_the_top),
                        fontSize = LinNasType.CAPTION.sp, color = lin.textDim.copy(alpha = 0.7f),
                    )
                }
            }
            else -> {
                SubStats(
                    listOf(
                        ctx.getString(R.string.shares_stat_valid) to valid.toString(),
                        ctx.getString(R.string.shares_stat_expired) to expired.toString(),
                        ctx.getString(R.string.shares_stat_total) to state.rows.size.toString(),
                    ),
                )
                // 状态筛选胶囊:横向滚动,选中为主题色实心,与整体胶囊语言一致。
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SHARE_FILTERS.forEach { f ->
                        val on = state.filter == f.key
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (on) lin.primary else lin.surfaceHigh)
                                .border(1.dp, if (on) lin.primary else lin.outline.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                                .clickable { onFilter(f.key) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                stringResource(f.labelRes),
                                fontSize = LinNasType.CAPTION.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (on) lin.onPrimary else lin.textDim,
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SubSection(ctx.getString(R.string.shares_title))
                    Spacer(Modifier.weight(1f))
                    Text(
                        stringResource(if (state.selecting) R.string.share_filter_multi_cancel else R.string.share_filter_multi_on),
                        fontSize = LinNasType.CAPTION.sp,
                        fontWeight = FontWeight.Medium,
                        color = lin.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onToggleSelecting() }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
                if (state.selecting) {
                    SubCard {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(lin.surfaceHigh)
                                    .clickable(enabled = selCount > 0) { onBatchCopy() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(R.string.share_batch_copy_fmt, selCount),
                                    fontSize = LinNasType.CAPTION.sp,
                                    color = if (selCount > 0) lin.text else lin.textDim.copy(alpha = 0.5f),
                                )
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(lin.danger.copy(alpha = if (selCount > 0) 0.16f else 0.06f))
                                    .clickable(enabled = selCount > 0) { onBatchRevoke() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(R.string.share_batch_revoke_fmt, selCount),
                                    fontSize = LinNasType.CAPTION.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selCount > 0) lin.danger else lin.danger.copy(alpha = 0.45f),
                                )
                            }
                        }
                    }
                }
                SubCard {
                    if (visible.isEmpty()) {
                        Text(
                            stringResource(R.string.share_filter_empty),
                            fontSize = LinNasType.BODY_SMALL.sp,
                            color = lin.textDim,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        )
                    }
                    visible.forEachIndexed { index, row ->
                        val checked = row.id in state.selected
                        val title = if (state.selecting) (if (checked) "☑ " else "☐ ") + row.title else row.title
                        val tint = when {
                            row.expired || row.disabled -> lin.danger
                            checked -> lin.primary
                            else -> lin.primary
                        }
                        SubRow(
                            iconRes = if (row.hasBrand) R.drawable.ic_image else R.drawable.ic_link,
                            title = title,
                            subtitle = row.subtitle,
                            trailing = row.trailing,
                            tint = tint,
                            dotColor = if (checked) lin.primary else null,
                            onClick = { if (state.selecting) onToggleSelect(row.id) else onOpen(row.id) },
                            onLongClick = { if (state.selecting) onToggleSelect(row.id) else onMore(row.id) },
                        )
                        if (index < visible.lastIndex) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(lin.outline.copy(alpha = 0.6f)))
                        }
                    }
                }
            }
        }
    }
}