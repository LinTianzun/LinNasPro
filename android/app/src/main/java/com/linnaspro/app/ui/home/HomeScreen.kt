package com.linnaspro.app.ui.home

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/** 首页快捷入口。 */
enum class HomeQuick { Files, Media, Transfers, Vault, Space, Backup, Devices, Photos }

private fun mbToBytes(mb: Double): Long = (mb * 1024.0 * 1024.0).toLong()

@Composable
private fun HomeSection(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = lin.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action, color = lin.primary, fontSize = 11.sp,
                modifier = Modifier.clickable(enabled = onAction != null) { onAction?.invoke() },
            )
        }
    }
}

@Composable
private fun HomeCard(content: @Composable () -> Unit) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(lin.surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = { content() },
    )
}

@Composable
private fun StatCell(value: String, label: String, modifier: Modifier = Modifier) {
    val lin = LocalLinNasColors.current
    Column(modifier) {
        Text(value, color = lin.onPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(label, color = lin.onPrimary.copy(alpha = .72f), fontSize = 10.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickGrid(onQuick: (HomeQuick) -> Unit) {
    val lin = LocalLinNasColors.current
    val items = listOf(
        Triple(HomeQuick.Files, R.string.home_quick_files, R.drawable.ic_folder),
        Triple(HomeQuick.Media, R.string.home_quick_media, R.drawable.ic_play),
        Triple(HomeQuick.Transfers, R.string.home_quick_transfers, R.drawable.ic_transfer),
        Triple(HomeQuick.Vault, R.string.home_quick_vault, R.drawable.ic_lock),
        Triple(HomeQuick.Space, R.string.home_quick_space, R.drawable.ic_chat),
        Triple(HomeQuick.Backup, R.string.home_quick_backup, R.drawable.ic_cloud),
        Triple(HomeQuick.Devices, R.string.home_quick_devices, R.drawable.ic_devices),
        Triple(HomeQuick.Photos, R.string.home_quick_photos, R.drawable.ic_image),
    )
    FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = 4) {
        items.forEach { (q, label, icon) ->
            Column(
                Modifier.width(76.dp).padding(vertical = 6.dp).clickable { onQuick(q) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(lin.primary.copy(alpha = .12f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(painterResource(icon), null, tint = lin.primary, modifier = Modifier.size(19.dp)) }
                Text(stringResource(label), color = lin.text, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
            }
        }
    }
}

@Composable
fun HomeScreen(state: HomeUiState, onRefresh: () -> Unit, onQuick: (HomeQuick) -> Unit) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    val greetRes = when (state.greeting) {
        Greeting.Morning -> R.string.home_greeting_morning
        Greeting.Afternoon -> R.string.home_greeting_afternoon
        Greeting.Evening -> R.string.home_greeting_evening
        Greeting.Night -> R.string.home_greeting_night
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // 状态卡
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(lin.primary, lin.surfaceHigh)))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(lin.success))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (state.serverName.isBlank()) stringResource(R.string.home_server_fallback) else state.serverName,
                    color = lin.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (state.serverVersion.isNotBlank()) {
                    Text("v" + state.serverVersion, color = lin.onPrimary.copy(alpha = .7f), fontSize = 10.sp)
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_refresh), null,
                        tint = lin.onPrimary.copy(alpha = .85f), modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                stringResource(greetRes), color = lin.onPrimary, fontSize = 18.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                stringResource(
                    R.string.home_storage_summary,
                    Formatter.formatShortFileSize(ctx, mbToBytes(state.totalMB)),
                    Formatter.formatShortFileSize(ctx, mbToBytes(state.freeMB)),
                ),
                color = lin.onPrimary.copy(alpha = .78f), fontSize = 11.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
            Box(
                Modifier.fillMaxWidth().padding(top = 8.dp).height(4.dp)
                    .clip(RoundedCornerShape(2.dp)).background(lin.onPrimary.copy(alpha = .22f)),
            ) {
                Box(
                    Modifier.fillMaxWidth(state.usedPercent / 100f).height(4.dp)
                        .background(if (state.critical) lin.danger else lin.onPrimary),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                StatCell("${state.indexedFiles}", stringResource(R.string.home_stat_indexed), Modifier.weight(1f))
                StatCell("${state.activeTasks}", stringResource(R.string.home_stat_tasks), Modifier.weight(1f))
                StatCell("${state.backupsOk}/${state.backupsTotal}", stringResource(R.string.home_stat_backups), Modifier.weight(1f))
            }
        }

        HomeSection(stringResource(R.string.home_view_all))
        HomeCard { QuickGrid(onQuick) }

        HomeSection(stringResource(R.string.home_section_transfers))
        HomeCard {
            when {
                state.scanLine.startsWith("scan:") -> {
                    val pct = state.scanLine.removePrefix("scan:").toIntOrNull() ?: 0
                    Text(stringResource(R.string.home_scanning, pct), color = lin.text, fontSize = 12.sp)
                    Box(
                        Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp)
                            .clip(RoundedCornerShape(2.dp)).background(lin.surfaceHigh),
                    ) { Box(Modifier.fillMaxWidth(pct / 100f).height(4.dp).background(lin.primary)) }
                }
                state.activeTasks <= 0 -> Text(stringResource(R.string.home_no_tasks), color = lin.textDim, fontSize = 12.sp)
                else -> Text("${state.activeTasks}", color = lin.text, fontSize = 12.sp)
            }
        }

        if (state.watchTop.isNotEmpty()) {
            HomeSection(stringResource(R.string.home_section_watch))
            HomeCard {
                state.watchTop.forEach { w ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        Text(
                            w.vpath.substringAfterLast('/'), color = lin.text, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp)
                                .clip(RoundedCornerShape(2.dp)).background(lin.surfaceHigh),
                        ) { Box(Modifier.fillMaxWidth(w.progressPercent / 100f).height(3.dp).background(lin.primary)) }
                    }
                }
            }
        }

        if (state.backups.isNotEmpty()) {
            HomeSection(stringResource(R.string.home_section_backups))
            HomeCard {
                state.backups.forEach { b ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_cloud), null, tint = lin.textDim, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            b.deviceName, color = lin.text, fontSize = 12.sp,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(if (b.ok) R.string.home_backup_ok else R.string.home_backup_fail),
                            color = if (b.ok) lin.success else lin.danger, fontSize = 10.sp,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.home_retry), color = lin.primary, fontSize = 11.sp,
            modifier = Modifier.clickable { onRefresh() },
        )
        Spacer(Modifier.height(24.dp))
    }
}
