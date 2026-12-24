package com.linnaspro.app.ui.offline
import com.linnaspro.app.ui.compose.LinAlertDialog
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.OfflineDownloader
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubMeter
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubStats
import com.linnaspro.app.ui.common.SubSwitch
import com.linnaspro.app.ui.compose.ScreenTopBar

/** 离线队列的一行。 */
data class OfflineCacheRow(
    val vpath: String,
    val title: String,
    val subtitle: String,
    val trailing: String = "",
    val progress: Float? = null,
    val state: OfflineDownloader.State = OfflineDownloader.State.DONE,
)

/** 单行操作弹窗里的一个选项。 */
private data class RowAction(val label: String, val danger: Boolean, val run: () -> Unit)

/** 离线缓存页的可变状态(由 Activity 填充)。 */
@Stable
class OfflineCacheState {
    var files by mutableStateOf<List<OfflineCacheRow>>(emptyList())
    var filesCount by mutableStateOf("0")
    var activeCount by mutableStateOf("0")
    var sizeText by mutableStateOf("")
    var dirName by mutableStateOf("")

    /** 容量条:已用字节 / 上限 MB(0 表示不限)。 */
    var usedBytes by androidx.compose.runtime.mutableLongStateOf(0L)
    var limitMb by androidx.compose.runtime.mutableIntStateOf(0)

    /** 下载设置。 */
    var wifiOnly by mutableStateOf(true)
    var autoClean by mutableStateOf(true)

    /** 弹窗状态。 */
    var actionRow by mutableStateOf<OfflineCacheRow?>(null)
    var pendingDelete by mutableStateOf<OfflineCacheRow?>(null)
    var editingLimit by mutableStateOf(false)
    var limitInput by mutableStateOf("")
}

/** 离线缓存页:容量、下载设置、队列列表。 */
@Composable
fun OfflineCacheScreen(
    state: OfflineCacheState,
    onBack: () -> Unit,
    onPickDir: () -> Unit,
    onDelete: (OfflineCacheRow) -> Unit,
    onClearAll: () -> Unit,
    onPause: (OfflineCacheRow) -> Unit,
    onResume: (OfflineCacheRow) -> Unit,
    onRetry: (OfflineCacheRow) -> Unit,
    onCancel: (OfflineCacheRow) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onSaveLimit: (Int) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onAutoCleanChange: (Boolean) -> Unit,
) {
    val c = LocalLinNasColors.current
    val limitBytes = state.limitMb.coerceAtLeast(0) * 1024L * 1024L
    val limitLabel = if (state.limitMb <= 0) {
        stringResource(R.string.offline_limit_unlimited)
    } else {
        formatSize(limitBytes)
    }
    val usedLabel = formatSize(state.usedBytes)
    val progress = if (limitBytes <= 0L) 0f else state.usedBytes.toFloat() / limitBytes.toFloat()
    val overLimit = limitBytes > 0L && state.usedBytes > limitBytes

    Column {
        ScreenTopBar(title = stringResource(R.string.offline_page_title), onBack = onBack)
        SubColumn {
            SubCard {
                SubStats(
                    listOf(
                        state.filesCount to stringResource(R.string.offline_summary_files),
                        state.sizeText to stringResource(R.string.offline_summary_size),
                        state.activeCount to stringResource(R.string.offline_summary_active),
                    ),
                )
                SubMeter(
                    label = stringResource(R.string.offline_capacity_title),
                    value = stringResource(R.string.offline_capacity_used, usedLabel, limitLabel),
                    progress = progress,
                    danger = overLimit,
                    hint = stringResource(R.string.offline_limit_change_hint),
                    onClick = {
                        state.limitInput = if (state.limitMb > 0) state.limitMb.toString() else ""
                        state.editingLimit = true
                    },
                )
                SubKV(
                    label = stringResource(R.string.offline_download_dir),
                    value = state.dirName,
                    onClick = onPickDir,
                )
            }

            SubSection(stringResource(R.string.offline_section_settings))
            SubCard {
                SubSwitch(
                    title = stringResource(R.string.offline_wifi_only),
                    subtitle = stringResource(R.string.offline_wifi_only_sub),
                    checked = state.wifiOnly,
                    onCheckedChange = onWifiOnlyChange,
                )
                SubSwitch(
                    title = stringResource(R.string.offline_auto_clean),
                    subtitle = stringResource(R.string.offline_auto_clean_sub),
                    checked = state.autoClean,
                    onCheckedChange = onAutoCleanChange,
                )
            }

            SubSection(stringResource(R.string.offline_section_files))
            if (state.files.isEmpty()) {
                SubEmpty(
                    title = stringResource(R.string.offline_empty),
                    hint = stringResource(R.string.offline_empty_hint),
                )
            } else {
                state.files.forEach { row ->
                    val accent = when (row.state) {
                        OfflineDownloader.State.FAILED -> c.danger
                        OfflineDownloader.State.PAUSED -> c.textDim
                        else -> c.primary
                    }
                    SubRow(
                        iconRes = R.drawable.ic_download,
                        title = row.title,
                        subtitle = row.subtitle,
                        trailing = row.trailing,
                        tint = accent,
                        progress = row.progress,
                        onClick = { state.actionRow = row },
                    )
                }
                QueueActions(onPauseAll = onPauseAll, onResumeAll = onResumeAll)
                SubAction(text = stringResource(R.string.offline_clear_all), onClick = onClearAll)
            }
            SubNote(stringResource(R.string.offline_note))
        }
    }

    val action = state.actionRow
    if (action != null) {
        val options = ArrayList<RowAction>(3)
        when (action.state) {
            OfflineDownloader.State.DONE -> {
                options.add(RowAction(stringResource(R.string.action_delete), true) { onDelete(action) })
            }
            OfflineDownloader.State.FAILED -> {
                options.add(RowAction(stringResource(R.string.offline_action_retry), false) { onRetry(action) })
                options.add(RowAction(stringResource(R.string.action_delete), true) { onDelete(action) })
            }
            OfflineDownloader.State.RUNNING, OfflineDownloader.State.QUEUED -> {
                options.add(RowAction(stringResource(R.string.offline_action_pause), false) { onPause(action) })
                options.add(RowAction(stringResource(R.string.action_cancel), true) { onCancel(action) })
            }
            OfflineDownloader.State.PAUSED -> {
                options.add(RowAction(stringResource(R.string.offline_action_resume), false) { onResume(action) })
                options.add(RowAction(stringResource(R.string.action_delete), true) { onDelete(action) })
            }
        }
        LinAlertDialog(
            onDismissRequest = { state.actionRow = null },
            title = { Text(action.title, fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.SemiBold, color = c.text) },
            text = {
                Column {
                    options.forEach { option ->
                        Text(
                            text = option.label,
                            fontSize = LinNasType.BODY_SMALL.sp,
                            color = if (option.danger) c.danger else c.text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    state.actionRow = null
                                    option.run()
                                }
                                .padding(vertical = 11.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { state.actionRow = null }) {
                    Text(stringResource(R.string.action_cancel), color = c.textDim)
                }
            },
            containerColor = c.surface,
        )
    }

    val pending = state.pendingDelete
    if (pending != null) {
        LinAlertDialog(
            onDismissRequest = { state.pendingDelete = null },
            title = {
                Text(
                    stringResource(R.string.offline_delete_title),
                    fontSize = LinNasType.SUBTITLE.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.text,
                )
            },
            text = {
                Text(
                    stringResource(R.string.offline_delete_hint, pending.title),
                    fontSize = LinNasType.BODY_SMALL.sp,
                    color = c.textDim,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    state.pendingDelete = null
                    onDelete(pending)
                }) {
                    Text(stringResource(R.string.action_delete), color = c.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { state.pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel), color = c.textDim)
                }
            },
            containerColor = c.surface,
        )
    }

    if (state.editingLimit) {
        LinAlertDialog(
            onDismissRequest = { state.editingLimit = false },
            title = {
                Text(
                    stringResource(R.string.offline_limit_dialog_title),
                    fontSize = LinNasType.SUBTITLE.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.text,
                )
            },
            text = {
                Column {
                    OutlinedTextField(
                        value = state.limitInput,
                        onValueChange = { input -> state.limitInput = input.filter { it.isDigit() }.take(6) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(R.string.offline_limit_dialog_hint),
                        fontSize = LinNasType.CAPTION.sp,
                        color = c.textDim,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    state.editingLimit = false
                    onSaveLimit(state.limitInput.toIntOrNull() ?: 0)
                }) {
                    Text(stringResource(R.string.action_ok), color = c.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { state.editingLimit = false }) {
                    Text(stringResource(R.string.action_cancel), color = c.textDim)
                }
            },
            containerColor = c.surface,
        )
    }
}

/** 队列批量操作:「全部暂停」「全部继续」。 */
@Composable
private fun QueueActions(onPauseAll: () -> Unit, onResumeAll: () -> Unit) {
    val c = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onPauseAll)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                stringResource(R.string.offline_pause_all),
                fontSize = LinNasType.BODY_SMALL.sp,
                color = c.primary,
                fontWeight = FontWeight.Medium,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onResumeAll)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                stringResource(R.string.offline_resume_all),
                fontSize = LinNasType.BODY_SMALL.sp,
                color = c.primary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 字节数的紧凑展示(B/KB/MB/GB)。 */
private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0) {
        "${value.toLong()} ${units[index]}"
    } else {
        String.format(java.util.Locale.US, "%.1f %s", value, units[index])
    }
}