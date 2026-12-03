package com.linnaspro.app.ui.backup

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.linnaspro.app.Library
import com.linnaspro.app.R
import com.linnaspro.app.ui.picker.DirPickerDialog
import com.linnaspro.app.ui.picker.DirPickerState
import com.linnaspro.app.ui.picker.physicalDirForVirtual

/**
 * 「在存储库里选路径」的备份目录选择器。
 *
 * 数据加载在 `BackupActivity`(IO 线程调 `/api/libs` 与 `/api/ls`),本文件只做备份语义的文案映射:
 * 渲染已抽到 [com.linnaspro.app.ui.picker.DirPickerDialog](C6),与文件页的移动 / 复制 / 解压
 * 目标目录共用同一份「库 → 逐级浏览」实现,不再各自维护一套。
 *
 * 保存的始终是虚拟路径(`/libId/相对子路径`),与服务端 `/api/backup/prefs`、
 * `BackupConfig.targetDir` 的旧值格式完全一致;物理路径只作展示。
 */
typealias BackupDirPickerState = DirPickerState

@Composable
fun BackupDirPickerDialog(
    state: BackupDirPickerState,
    onOpenLib: (Library) -> Unit,
    onEnter: (String) -> Unit,
    onUp: () -> Unit,
    onConfirm: (String) -> Unit,
    onManual: () -> Unit,
    onDismiss: () -> Unit,
) {
    DirPickerDialog(
        state = state,
        title = stringResource(R.string.backup_pick_title),
        confirmLabel = stringResource(R.string.backup_pick_pick),
        onOpenLib = onOpenLib,
        onEnter = onEnter,
        onUp = onUp,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        note = if (state.path.isBlank()) null else stringResource(R.string.backup_will_backup_to, state.path),
        physicalPath = physicalDirForVirtual(state.libs, state.path).ifBlank { null },
        extraLabel = stringResource(R.string.backup_pick_manual),
        onExtra = onManual,
        libsLabel = stringResource(R.string.backup_pick_libs),
        emptyNote = stringResource(R.string.backup_pick_empty),
        loadingNote = stringResource(R.string.backup_pick_loading),
    )
}
