package com.linnaspro.app.ui.share
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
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
)

@Stable
class SharesScreenState {
    var rows by mutableStateOf<List<ShareRowView>>(emptyList())
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
}

/** 分享管理页内容(v6 卡片式):概览 + 分享卡片列表。 */
@Composable
fun SharesScreen(
    state: SharesScreenState,
    onOpen: (String) -> Unit,
    onMore: (String) -> Unit,
) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    val valid = state.rows.count { !it.expired }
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
                        ctx.getString(R.string.shares_stat_expired) to (state.rows.size - valid).toString(),
                        ctx.getString(R.string.shares_stat_total) to state.rows.size.toString(),
                    ),
                )
                SubSection(ctx.getString(R.string.shares_title))
                SubCard {
                    state.rows.forEachIndexed { index, row ->
                        SubRow(
                            iconRes = R.drawable.ic_link,
                            title = row.title,
                            subtitle = row.subtitle,
                            trailing = row.trailing,
                            tint = if (row.expired) lin.danger else lin.primary,
                            onClick = { onOpen(row.id) },
                            onLongClick = { onMore(row.id) },
                        )
                        if (index < state.rows.lastIndex) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(lin.outline.copy(alpha = 0.6f)))
                        }
                    }
                }
            }
        }
    }
}
