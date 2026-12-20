package com.linnaspro.app.ui.tabs

import com.linnaspro.app.ui.errtext.ErrorText

import com.linnaspro.app.vaultParentPath
import com.linnaspro.app.SearchActivity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import com.linnaspro.app.BiometricGate
import com.linnaspro.app.CollectionPicker
import com.linnaspro.app.Entry
import com.linnaspro.app.FavoritesStore
import com.linnaspro.app.ServerFavorites
import com.linnaspro.app.FileFilters
import com.linnaspro.app.ImageActivity
import com.linnaspro.app.Library
import com.linnaspro.app.ListRow
import com.linnaspro.app.OfflineDownloader
import com.linnaspro.app.OfflineStore
import com.linnaspro.app.PlaybackStore
import com.linnaspro.app.R
import com.linnaspro.app.FileDetailActivity
import com.linnaspro.app.ScreenUi
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.CollectionsActivity
import com.linnaspro.app.SharesActivity
import com.linnaspro.app.ui.files.FilesExtra
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ChoiceOption
import com.linnaspro.app.ui.sheet.ChoiceSheet
import com.linnaspro.app.ui.sheet.ChoiceSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetSection
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.isDestructiveAction
import com.linnaspro.app.ThemeColors
import com.linnaspro.app.TransferStore
import com.linnaspro.app.UiPrefs
import com.linnaspro.app.VaultSession
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.domain.BrowsePathState
import com.linnaspro.app.ui.files.FilesBatchBar
import com.linnaspro.app.ui.files.FilesEmptyState
import com.linnaspro.app.ui.files.FilesHeaderBar
import com.linnaspro.app.ui.files.FilesHeaderState
import com.linnaspro.app.ui.files.FilesList
import com.linnaspro.app.ui.files.FilesListState
import com.linnaspro.app.ui.files.FileDetailPane
import com.linnaspro.app.ui.files.FileDetailPaneState
import com.linnaspro.app.ui.files.sortLabel
import com.linnaspro.app.ui.picker.DirPickerDialog
import com.linnaspro.app.ui.picker.DirPickerState
import com.linnaspro.app.ui.picker.libraryVirtualPath
import com.linnaspro.app.ui.picker.parentVirtualPath
import com.linnaspro.app.upload.UploadService
import com.linnaspro.app.FileFormat
import com.linnaspro.app.FileKinds
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import com.linnaspro.app.ThumbWidth
import kotlinx.coroutines.withContext
import com.linnaspro.app.vaultImportAsync
import com.linnaspro.app.vaultList
import com.linnaspro.app.vaultTask
import com.linnaspro.app.vaultUnlock
import com.linnaspro.app.archiveExtract
import com.linnaspro.app.archiveExtractStatus
import com.linnaspro.app.copy
import com.linnaspro.app.delete
import com.linnaspro.app.info
import com.linnaspro.app.ls
import com.linnaspro.app.mediaHide
import com.linnaspro.app.mkdir
import com.linnaspro.app.move
import com.linnaspro.app.playbackRecent
import com.linnaspro.app.rawUrl
import com.linnaspro.app.rename
import com.linnaspro.app.search
import com.linnaspro.app.searchContent
import com.linnaspro.app.streamUrl
import com.linnaspro.app.thumbUrl
import com.linnaspro.app.zipUrl
import java.util.Locale

    internal fun FileTabController.moveToVault(vp: String) = startVaultMove(listOf(vp))

    internal fun FileTabController.confirmBatchVault(files: List<Entry>) {
        if (files.isEmpty()) return
        startVaultMove(files.map { vpathOf(it) })
    }

    internal fun FileTabController.startVaultMove(vps: List<String>) {
        if (vps.isEmpty()) return
        withVaultToken { token ->
            showVaultTargetPicker(token) { dest ->
                host.sheets.show {
                    ConfirmSheet(
                        ConfirmSheetState(
                            title = ctx.getString(R.string.action_move_to_vault),
                            subtitle = ctx.getString(
                                R.string.ft_vault_move_sub,
                                vps.size,
                                dest.ifBlank { ctx.getString(R.string.ft_root_dir) },
                            ),
                            confirmLabel = ctx.getString(R.string.ft_confirm_move_in),
                            cancelLabel = ctx.getString(R.string.action_cancel),
                            destructive = false,
                            onConfirm = { importToVault(token, vps, dest) },
                        ),
                        onDismiss = { host.sheets.dismiss() },
                    )
                }
            }
        }
    }

    /** 有 token 就直接用;否则用保存的密码静默解锁;再不行才弹密码框。 */
    internal fun FileTabController.withVaultToken(action: (String) -> Unit) {
        val cur = VaultSession.token()
        if (!cur.isNullOrBlank()) { action(cur); return }
        val saved = BiometricGate.loadSecret(ctx, VaultSession.passwordKey())
        if (!saved.isNullOrBlank()) {
            host.launch {
                val tok = try {
                    host.repo.vaultUnlock(saved)
                } catch (_: Exception) { "" }
                if (tok.isNotBlank()) {
                    VaultSession.unlock(ctx, tok)
                    action(tok)
                } else {
                    askVaultPassword(action)
                }
            }
            return
        }
        askVaultPassword(action)
    }

    internal fun FileTabController.askVaultPassword(action: (String) -> Unit) {
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.vault_unlock),
            subtitle = ctx.getString(R.string.ft_unlock_vault_sub),
            hint = ctx.getString(R.string.vault_password_label),
            password = true,
            emptyError = ctx.getString(R.string.ft_enter_password),
            confirmLabel = ctx.getString(R.string.action_unlock),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { pw ->
                inputSheet = null
                host.launch {
                    val tok = try {
                        host.repo.vaultUnlock(pw)
                    } catch (e: Exception) {
                        host.toast(ctx.getString(R.string.vault_unlock_failed, ErrorText.reason(ctx, e)))
                        return@launch
                    }
                    if (tok.isBlank()) { host.toast(ctx.getString(R.string.ft_wrong_password)); return@launch }
                    VaultSession.unlock(ctx, tok)
                    if (BiometricGate.isEnabled(ctx)) {
                        BiometricGate.saveSecret(ctx, VaultSession.passwordKey(), pw)
                    }
                    action(tok)
                }
            },
        )
        installOverlayHost()
    }

    /** 保险箱内目录选择器(只列文件夹),返回相对保险箱根的路径。A-18 第五批:改用 Compose 单选弹层。 */
    internal fun FileTabController.showVaultTargetPicker(token: String, onPick: (String) -> Unit) {
        fun load(path: String) {
            host.launch {
                val entries = try { host.repo.vaultList(token, path) } catch (_: Exception) { emptyList() }
                val here = path.ifEmpty { ctx.getString(R.string.vault_root) }
                val options = mutableListOf<com.linnaspro.app.ui.sheet.ChoiceOption>()
                options += com.linnaspro.app.ui.sheet.ChoiceOption(
                    ctx.getString(R.string.ft_import_here) + " · " + here,
                    checked = false,
                ) {
                    choiceSheet = null
                    onPick(path)
                }
                if (path.isNotEmpty()) {
                    options += com.linnaspro.app.ui.sheet.ChoiceOption(ctx.getString(R.string.vault_up_one), checked = false) {
                        // `lib:<id>` 库根的上一级是合并根(""),不能把 lib:<id> 当文件夹。
                        load(vaultParentPath(path))
                    }
                }
                entries.filter { it.isDir }.forEach { e ->
                    // 根层多根条目直接用服务端下发的 path(`lib:<id>/...`),不要自己拼名字。
                    val child = e.path.ifBlank { if (path.isBlank()) e.name else path.trimEnd('/') + "/" + e.name }
                    options += com.linnaspro.app.ui.sheet.ChoiceOption("\uD83D\uDCC1 " + e.name, checked = false) { load(child) }
                }
                choiceSheet = ChoiceSheetState(
                    title = ctx.getString(R.string.ft_pick_vault_dir),
                    options = options,
                    closeLabel = ctx.getString(R.string.action_cancel),
                )
                installOverlayHost()
            }
        }
        load("")
    }

    internal fun FileTabController.importToVault(token: String, vps: List<String>, dest: String) {
        host.launch {
            try {
                val resp = host.repo.vaultImportAsync(token, vps, dest)
                val taskId = resp.optString("taskId")
                val count = resp.optInt("count", vps.size)
                host.toast(ctx.getString(R.string.ft_vault_queued, count))
                exitSelection()
                loadDir()
                if (taskId.isNotBlank()) pollVaultTask(token, taskId)
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.ft_vault_move_failed, ErrorText.reason(ctx, e)))
            }
        }
    }
