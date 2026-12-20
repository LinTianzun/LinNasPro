package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.vault.OrderedVaultItem
import com.linnaspro.app.ui.vault.VaultItem
import com.linnaspro.app.ui.vault.VaultSeriesItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
internal fun VaultActivity.promptCreateSeries() {
    val token = vt ?: run { toast(getString(R.string.vault_please_unlock)); return }
    val user = seriesUser()
    seriesSheets().show {
        InputSheet(
            state = InputSheetState(
                title = getString(R.string.vault_series_create),
                hint = getString(R.string.vault_series_name),
                emptyError = getString(R.string.vault_name_required),
                confirmLabel = getString(R.string.action_create),
                cancelLabel = getString(R.string.action_cancel),
                onConfirm = { nm ->
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { client.vaultSeriesCreate(user, token, nm.trim()) }
                            toast(getString(R.string.vault_series_created, nm.trim()))
                            if (ui.seriesMode == 0) ui.seriesMode = 1
                            loadSeries()
                        } catch (e: Exception) {
                            toast(getString(R.string.vault_series_op_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                },
            ),
            onDismiss = { seriesSheets().dismiss() },
        )
    }
}

internal fun VaultActivity.promptRenameSeries(s: VaultSeriesItem) {
    val token = vt ?: run { toast(getString(R.string.vault_please_unlock)); return }
    val user = seriesUser()
    seriesSheets().show {
        InputSheet(
            state = InputSheetState(
                title = getString(R.string.vault_series_rename),
                hint = getString(R.string.vault_series_name),
                initial = s.name,
                emptyError = getString(R.string.vault_name_required),
                confirmLabel = getString(R.string.action_save),
                cancelLabel = getString(R.string.action_cancel),
                onConfirm = { nm ->
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { client.vaultSeriesRename(user, token, s.id, nm.trim()) }
                            toast(getString(R.string.vault_series_renamed, nm.trim()))
                            if (ui.seriesId == s.id) ui.seriesName = nm.trim()
                            loadSeries()
                        } catch (e: Exception) {
                            toast(getString(R.string.vault_series_op_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                },
            ),
            onDismiss = { seriesSheets().dismiss() },
        )
    }
}

internal fun VaultActivity.confirmDeleteSeries(s: VaultSeriesItem) {
    val token = vt ?: run { toast(getString(R.string.vault_please_unlock)); return }
    val user = seriesUser()
    seriesSheets().show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.vault_series_delete),
                subtitle = getString(R.string.vault_series_delete_confirm, s.name),
                confirmLabel = getString(R.string.action_delete),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
                onConfirm = {
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { client.vaultSeriesDelete(user, token, s.id) }
                            toast(getString(R.string.vault_series_deleted, s.name))
                            if (ui.seriesId == s.id) goSeriesList() else loadSeries()
                        } catch (e: Exception) {
                            toast(getString(R.string.vault_series_op_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                },
            ),
            onDismiss = { seriesSheets().dismiss() },
        )
    }
}

/** 系列卡「⋯」:命名 / 重命名 / 封面 / 删除。 */
internal fun VaultActivity.showSeriesMenu(s: VaultSeriesItem) {
    val items = listOf(
        ActionItem(getString(R.string.vault_series_open), iconRes = R.drawable.ic_folder) { openSeries(s) },
        ActionItem(getString(R.string.ui_play_all), iconRes = R.drawable.ic_play) { playAllInSeries() },
        ActionItem(getString(R.string.favcol_add_content), iconRes = R.drawable.ic_folder_add) { beginSeriesAddContent() },
        ActionItem(getString(R.string.vault_series_rename), iconRes = R.drawable.ic_edit) { promptRenameSeries(s) },
        ActionItem(getString(R.string.vault_series_cover_color), iconRes = R.drawable.ic_image) { showCoverColors(s) },
        ActionItem(getString(R.string.vault_series_cover_auto), iconRes = R.drawable.ic_refresh) { setSeriesCover(s, null, "") },
        ActionItem(getString(R.string.action_delete), destructive = true, iconRes = R.drawable.ic_trash_bin) { confirmDeleteSeries(s) },
    )
    seriesSheets().show {
        ActionSheet(
            state = ActionSheetState(title = s.name, subtitle = getString(R.string.vault_series_cover_hint), items = items),
            onDismiss = { seriesSheets().dismiss() },
        )
    }
}

/**
 * 封面选择:系列内任意一张媒体图 / 纯色调色板 / 恢复自动。
 * 选项要等系列条目拉下来才能列,所以先拉一次再弹层(目录页直接进来时 seriesItems 还是空的)。
 */
internal fun VaultActivity.showCoverColors(s: VaultSeriesItem) {
    val token = vt ?: return
    val user = seriesUser()
    lifecycleScope.launch {
        val full = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(user, token) } }
            .getOrDefault(emptyList())
            .firstOrNull { it.id == s.id } ?: return@launch
        val entries = try {
            withContext(Dispatchers.IO) { client.vaultList(token, "") }
        } catch (_: Exception) {
            emptyList()
        }
        val byPath = entries.associateBy { seriesRel(it.path.ifBlank { it.name }) }
        val media = full.paths.mapNotNull { p ->
            val ext = p.substringAfterLast('.', "").lowercase()
            if (ext in FileKinds.VIDEO || ext in FileKinds.IMAGE) byPath[p]?.let { p to it.name } else null
        }
        val rows = mutableListOf<ListSheetRow>()
        rows += ListSheetRow(
            title = getString(R.string.vault_series_cover_auto),
            iconRes = R.drawable.ic_refresh,
            onClick = { setSeriesCover(s, null, "") },
        )
        media.take(40).forEach { (p, name) ->
            rows += ListSheetRow(
                title = name,
                subtitle = if (full.cover == "/" + seriesRel(p)) "✓" else null,
                iconRes = R.drawable.ic_image,
                onClick = { setSeriesCover(s, "/" + seriesRel(p), "") },
            )
        }
        SERIES_COLORS.forEach { c ->
            rows += ListSheetRow(
                title = getString(R.string.vault_series_cover_color) + " · " + c,
                subtitle = if (full.color == c) "✓" else null,
                value = c,
                onClick = { setSeriesCover(s, null, c) },
            )
        }
        seriesSheets().show {
            ListSheet(
                ListSheetState(
                    title = getString(R.string.vault_series_cover_color),
                    subtitle = getString(R.string.vault_series_cover_hint),
                    rows = rows,
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { seriesSheets().dismiss() },
            )
        }
    }
}

internal fun VaultActivity.setSeriesCover(s: VaultSeriesItem, cover: String?, color: String) {
    val token = vt ?: run { toast(getString(R.string.vault_please_unlock)); return }
    val user = seriesUser()
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.vaultSeriesCover(user, token, s.id, cover ?: "", color) }
            loadSeries()
        } catch (e: Exception) {
            toast(getString(R.string.vault_series_op_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

// ---------- 加入 / 移除 / 排序 ----------

/** 批量操作里的「加入系列」:列出现有系列 + 新建。 */
internal fun VaultActivity.showAddToSeries(rels: List<String>) {
    if (rels.isEmpty()) { toast(getString(R.string.vault_series_need_file)); return }
    val token = vt ?: run { toast(getString(R.string.vault_please_unlock)); return }
    val user = seriesUser()
    loadSeries { list ->
        val rows = mutableListOf<ListSheetRow>()
        rows += ListSheetRow(
            title = getString(R.string.vault_series_create),
            iconRes = R.drawable.ic_folder_add,
            onClick = {
                seriesSheets().show {
                    InputSheet(
                        state = InputSheetState(
                            title = getString(R.string.vault_series_create),
                            hint = getString(R.string.vault_series_name),
                            emptyError = getString(R.string.vault_name_required),
                            confirmLabel = getString(R.string.action_create),
                            cancelLabel = getString(R.string.action_cancel),
                            onConfirm = { nm ->
                                lifecycleScope.launch {
                                    try {
                                        val s = withContext(Dispatchers.IO) { client.vaultSeriesCreate(user, token, nm.trim()) }
                                        addToSeries(s, rels)
                                    } catch (e: Exception) {
                                        toast(getString(R.string.vault_series_op_failed, ErrorText.reason(applicationContext, e)))
                                    }
                                }
                            },
                        ),
                        onDismiss = { seriesSheets().dismiss() },
                    )
                }
            },
        )
        list.forEach { s ->
            rows += ListSheetRow(
                title = s.name,
                subtitle = getString(R.string.vault_series_count, s.paths.size),
                iconRes = R.drawable.ic_star,
                onClick = { addToSeries(s, rels) },
            )
        }
        seriesSheets().show {
            ListSheet(
                ListSheetState(
                    title = getString(R.string.vault_series_add_here),
                    subtitle = getString(R.string.batch_selected, rels.size),
                    rows = rows,
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { seriesSheets().dismiss() },
            )
        }
    }
}
