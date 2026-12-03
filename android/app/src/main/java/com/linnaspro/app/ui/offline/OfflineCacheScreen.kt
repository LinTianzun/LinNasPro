package com.linnaspro.app.ui.offline

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubStats
import com.linnaspro.app.ui.compose.ScreenTopBar

/** One cached file row. */
data class OfflineCacheRow(
    val vpath: String,
    val title: String,
    val subtitle: String,
    val trailing: String,
    val progress: Float?,
    val failed: Boolean,
)

/** State for the merged cache + download-location page. */
@Stable
class OfflineCacheState {
    var files by mutableStateOf(listOf<OfflineCacheRow>())
    var filesCount by mutableStateOf(0)
    var activeCount by mutableStateOf(0)
    var sizeText by mutableStateOf("")
    var dirName by mutableStateOf("")
    var pendingDelete by mutableStateOf<OfflineCacheRow?>(null)
}

@Composable
fun OfflineCacheScreen(
    state: OfflineCacheState,
    onBack: () -> Unit,
    onPickDir: () -> Unit,
    onDelete: (OfflineCacheRow) -> Unit,
    onClearAll: () -> Unit,
) {
    val c = LocalLinNasColors.current
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(title = stringResource(R.string.offline_page_title), onBack = onBack)
        SubColumn {
            SubCard {
                SubStats(
                    listOf(
                        stringResource(R.string.offline_summary_files) to state.filesCount.toString(),
                        stringResource(R.string.offline_summary_size) to state.sizeText,
                        stringResource(R.string.offline_summary_active) to state.activeCount.toString(),
                    ),
                )
                SubKV(
                    label = stringResource(R.string.offline_download_dir),
                    value = state.dirName,
                    onClick = onPickDir,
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
                    SubRow(
                        iconRes = R.drawable.ic_download,
                        title = row.title,
                        subtitle = row.subtitle,
                        trailing = row.trailing,
                        tint = if (row.failed) c.danger else c.primary,
                        progress = row.progress,
                        onClick = { state.pendingDelete = row },
                    )
                }
                SubAction(text = stringResource(R.string.offline_clear_all)) { onClearAll() }
            }
            SubNote(stringResource(R.string.offline_note))
        }
    }
    state.pendingDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { state.pendingDelete = null },
            title = { Text(stringResource(R.string.offline_delete_title), color = c.text) },
            text = { Text(stringResource(R.string.offline_delete_hint, row.title), color = c.textDim) },
            confirmButton = {
                TextButton(onClick = { state.pendingDelete = null; onDelete(row) }) {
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
}
