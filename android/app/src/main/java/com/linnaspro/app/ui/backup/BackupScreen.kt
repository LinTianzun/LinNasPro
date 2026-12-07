package com.linnaspro.app.ui.backup
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.data.ServerBackupStatus
import com.linnaspro.app.ui.compose.ScreenTopBar

/** 备份页的展示状态。 */
data class BackupUiState(
    val enabled: Boolean = false,
    val wifiOnly: Boolean = false,
    val dir: String = "",
    /** 由库列表换算出的服务端物理路径(仅展示,可能为空)。 */
    val physicalDir: String = "",
    /** 物理路径是否已按需查过(区分「还没查」与「查了但没匹配到」)。 */
    val physicalLoaded: Boolean = false,
    /** 本机在备份记录里的设备名(已按 BackupConfig 回落机型名)。 */
    val deviceName: String = "",
    val lastResult: String = "",
    val uploadedCount: Int = 0,
    val server: ServerBackupStatus? = null,
    val isAdmin: Boolean = false,
    val loading: Boolean = false,
)

/** 备份与恢复页:A 区本机相册备份,B 区服务器异地备份(仅管理员)。 */
@Composable
fun BackupScreen(
    state: BackupUiState,
    onBack: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleWifi: (Boolean) -> Unit,
    onEditDir: () -> Unit,
    onEditDeviceName: () -> Unit,
    onRunNow: () -> Unit,
    onRecords: () -> Unit,
    onServerRun: () -> Unit,
    onServerVerify: () -> Unit,
    onRefresh: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxSize().background(lin.ink)) {
        ScreenTopBar(
            title = stringResource(R.string.backup_title),
            onBack = onBack,
            actions = listOf(stringResource(R.string.action_refresh) to onRefresh),
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            // ---- A 区:本机相册备份 ----
            BackupCard {
                Text(
                    stringResource(R.string.backup_local), color = lin.text, fontSize = LinNasType.BODY.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.backup_local_sub), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
                ToggleRow(
                    title = stringResource(R.string.backup_auto),
                    checked = state.enabled,
                    onChecked = onToggleEnabled,
                )
                ToggleRow(
                    title = stringResource(R.string.backup_wifi),
                    checked = state.wifiOnly,
                    onChecked = onToggleWifi,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onEditDeviceName() }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.backup_device_name), color = lin.text, fontSize = LinNasType.BODY_SMALL.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        state.deviceName, color = lin.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp),
                    )
                    Text("›", color = lin.textDim, fontSize = LinNasType.SUBTITLE.sp)
                }
                Text(
                    stringResource(R.string.backup_device_name_hint),
                    color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(start = 10.dp, top = 2.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onEditDir() }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.backup_dir), color = lin.text, fontSize = LinNasType.BODY_SMALL.sp)
                        Text(
                            if (state.dir.isBlank()) stringResource(R.string.backup_dir_hint)
                            else stringResource(R.string.backup_will_backup_to, state.dir),
                            color = lin.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                        )
                        if (state.physicalLoaded) {
                            Text(
                                stringResource(R.string.backup_physical_path, state.physicalDir.ifBlank { "—" }),
                                color = lin.textDim.copy(alpha = 0.8f), fontSize = LinNasType.CAPTION.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp),
                            )
                        }
                    }
                    Text(stringResource(R.string.backup_pick_change), color = lin.primary, fontSize = LinNasType.CAPTION.sp)
                    Text("›", color = lin.textDim, fontSize = LinNasType.SUBTITLE.sp)
                }
                Text(
                    stringResource(R.string.backup_last, state.lastResult, state.uploadedCount),
                    color = lin.textDim, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.padding(top = 10.dp),
                )
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton(stringResource(R.string.backup_run_now), onRunNow, Modifier.weight(1f))
                    ActionButton(stringResource(R.string.backup_records), onRecords, Modifier.weight(1f))
                }
            }

            // ---- B 区:服务器异地备份(仅管理员) ----
            val status = state.server
            val health = serverBackupHealthOf(status)
            if (state.isAdmin) {
                BackupCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.backup_server), color = lin.text, fontSize = LinNasType.BODY.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                        )
                        HealthChip(health)
                    }
                    Text(
                        stringResource(R.string.backup_server_sub), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (status == null) {
                        Text(
                            stringResource(R.string.backup_offline_hint), color = lin.danger, fontSize = LinNasType.OVERLINE.sp,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else {
                        KeyValue(stringResource(R.string.backup_target), status.target.ifBlank { stringResource(R.string.backup_unset) })
                        KeyValue(stringResource(R.string.backup_interval), "${status.intervalHours}")
                        KeyValue(stringResource(R.string.backup_keep), "${status.keep}")
                        KeyValue(stringResource(R.string.backup_archives), "${status.archiveCount}")
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton(
                                stringResource(R.string.backup_server_run), onServerRun, Modifier.weight(1f),
                                enabled = canRunServerBackup(status),
                            )
                            ActionButton(
                                stringResource(R.string.backup_server_verify), onServerVerify, Modifier.weight(1f),
                                enabled = status.archiveCount > 0,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        if (!state.isAdmin) {
            Text(
                stringResource(R.string.backup_admin_hint),
                color = LocalLinNasColors.current.textDim, fontSize = LinNasType.CAPTION.sp, lineHeight = 16.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(LocalLinNasColors.current.surface)
                    .border(
                        1.dp,
                        LocalLinNasColors.current.outline.copy(alpha = .6f),
                        RoundedCornerShape(14.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun BackupCard(content: @Composable ColumnScope.() -> Unit) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .clip(RoundedCornerShape(18.dp)).background(lin.surface).padding(15.dp),
    ) { content() }
}


@Composable
private fun ToggleRow(title: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun KeyValue(label: String, value: String) {
    val lin = LocalLinNasColors.current
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = lin.textDim, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.weight(1f))
        Text(
            value.ifBlank { "—" }, color = lin.text, fontSize = LinNasType.CAPTION.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val lin = LocalLinNasColors.current
    Text(
        label,
        color = if (enabled) lin.onPrimary else lin.textDim,
        fontSize = LinNasType.CAPTION.sp,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) lin.primary else lin.surfaceHigh)
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 9.dp, horizontal = 10.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun HealthChip(health: ServerBackupHealth) {
    val lin = LocalLinNasColors.current
    val (labelRes, tint) = when (health) {
        ServerBackupHealth.Offline -> R.string.backup_health_offline to lin.textDim
        ServerBackupHealth.Disabled -> R.string.backup_health_disabled to lin.textDim
        ServerBackupHealth.Unconfigured -> R.string.backup_health_unconfigured to lin.primary
        ServerBackupHealth.Running -> R.string.backup_health_running to lin.primary
        ServerBackupHealth.Ok -> R.string.backup_health_ok to lin.success
        ServerBackupHealth.Failed -> R.string.backup_health_failed to lin.danger
        ServerBackupHealth.Stale -> R.string.backup_health_stale to lin.danger
    }
    Text(
        stringResource(labelRes), color = tint, fontSize = LinNasType.OVERLINE.sp,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(tint.copy(alpha = .14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
