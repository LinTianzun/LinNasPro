package com.linnaspro.app.ui.tabs

import com.linnaspro.app.ui.errtext.ErrorText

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

    internal fun FileTabController.showBatchActions(picked: List<Entry>) {
        val vps = picked.map { vpathOf(it) }
        val items = mutableListOf<ActionItem>()
        items += ActionItem(ctx.getString(R.string.batch_zip), iconRes = R.drawable.ic_download) { batchZip(picked) }
        if (host.canWrite()) {
            items += ActionItem(ctx.getString(R.string.action_delete), destructive = true, iconRes = R.drawable.ic_trash_bin) { confirmBatchDelete(picked) }
            items += ActionItem(ctx.getString(R.string.batch_move), iconRes = R.drawable.ic_folder) { showDirPicker { dest -> batchTransfer(vps, dest, move = true) } }
            items += ActionItem(ctx.getString(R.string.batch_copy), iconRes = R.drawable.ic_folder) { showDirPicker { dest -> batchTransfer(vps, dest, move = false) } }
            if (!host.currentLibReadOnly() && picked.any { !it.isDir }) {
                items += ActionItem(ctx.getString(R.string.action_move_to_vault), iconRes = R.drawable.ic_lock) { confirmBatchVault(picked.filter { !it.isDir }) }
            }
        }
        // M27:加入合集
        items += ActionItem(ctx.getString(R.string.ft_add_to_collection_plain), iconRes = R.drawable.ic_folder_add) { CollectionPicker.show(host.sheets, host.scope, ctx, host.client, vps) }
        // M27:批量媒体库排除(仅管理员)
        if (ServerConfig.sessionRole == "admin") {
            items += ActionItem(ctx.getString(R.string.ft_hide_media), iconRes = R.drawable.ic_folder) { batchMediaHide(vps, hidden = true) }
            items += ActionItem(ctx.getString(R.string.ft_restore_media), iconRes = R.drawable.ic_folder) { batchMediaHide(vps, hidden = false) }
        }
        items += ActionItem(ctx.getString(R.string.batch_offline), iconRes = R.drawable.ic_download) { batchOffline(picked) }
        // V6:单选时长按菜单也能进「文件详情」页(与行内 ⋯ → 详情一致)。
        if (picked.size == 1) {
            val single = picked[0]
            items += ActionItem(ctx.getString(R.string.action_detail), iconRes = R.drawable.ic_info) {
                exitSelection()
                FileDetailActivity.start(ctx, vps[0], single.name, single.size)
            }
        }
        actionSheet = ActionSheetState(
            title = ctx.getString(R.string.files_selected_count, picked.size),
            items = items,
        )
        installOverlayHost()
    }

    /** C6:批量打包下载——服务端流式打 ZIP,客户端走下载通道(服务端没有「打包到目录」接口)。 */
    internal fun FileTabController.batchZip(picked: List<Entry>) {
        if (picked.isEmpty()) return
        val vps = picked.map { vpathOf(it) }
        val zipName = pathState.zipName(picked.size, picked[0].name)
        host.startDownload(host.repo.zipUrl(vps, zipName), zipName, TransferStore.KIND_ZIP)
        exitSelection()
    }

    internal fun FileTabController.confirmBatchDelete(picked: List<Entry>) {
        if (!host.canWrite()) { host.toast(ctx.getString(R.string.ft_readonly_no_delete)); return }
        confirmSheet = ConfirmSheetState(
            title = ctx.getString(R.string.ft_batch_delete_title, picked.size),
            subtitle = ctx.getString(R.string.ft_batch_delete_sub),
            confirmLabel = ctx.getString(R.string.action_delete),
            cancelLabel = ctx.getString(R.string.action_cancel),
            destructive = true,
            onConfirm = {
            host.launch {
                var ok = 0
                var fail = 0
                for (e in picked) {
                    try {
                        host.repo.delete(vpathOf(e))
                        ok++
                    } catch (_: Exception) {
                        fail++
                    }
                }
                host.toast(ctx.getString(R.string.batch_done_count, ctx.getString(R.string.action_delete), ok))
                if (fail > 0) host.toast(ctx.getString(R.string.batch_failed_count, fail))
                exitSelection()
                loadDir()
            }
            },
        )
        installOverlayHost()
    }

    internal fun FileTabController.batchTransfer(vps: List<String>, dest: String, move: Boolean) {
        host.launch {
            try {
                if (move) host.repo.move(vps, dest) else host.repo.copy(vps, dest)
                val verb = ctx.getString(if (move) R.string.vault_move_verb else R.string.vault_copy_verb)
                host.toast(ctx.getString(R.string.batch_done_count, verb, vps.size))
                exitSelection()
                loadDir()
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.ft_batch_failed, ErrorText.reason(ctx, e)))
            }
        }
    }

    internal fun FileTabController.batchOffline(picked: List<Entry>) {
        val files = picked.filter { !it.isDir }
        if (files.isEmpty()) { host.toast(ctx.getString(R.string.ft_only_files_offline)); return }
        host.launch {
            var started = 0
            for (e in files) {
                if (OfflineDownloader.start(ctx, vpathOf(e), e.name, e.size)) started++
            }
            host.toast(ctx.getString(R.string.ft_added_offline_n, started))
            exitSelection()
            host.selectTab(3)
            host.refreshTransfers()
        }
    }

    internal fun FileTabController.mkdirDialog() {
        if (pathState.atRoot) { host.toast(ctx.getString(R.string.ft_enter_library_first)); return }
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.vault_new_folder),
            subtitle = pathState.path,
            hint = ctx.getString(R.string.vault_folder_name),
            emptyError = ctx.getString(R.string.vault_name_empty),
            confirmLabel = ctx.getString(R.string.action_create),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { name -> inputSheet = null; doMkdir(name) },
        )
        installOverlayHost()
    }

    internal fun FileTabController.doMkdir(name: String) {
        host.launch {
            try {
                host.repo.mkdir(pathState.childPath(name))
                loadDir()
            } catch (e: Exception) { host.toast(ctx.getString(R.string.vault_failed_generic, ErrorText.reason(ctx, e))) }
        }
    }

    internal fun FileTabController.renameDialog(vp: String, oldName: String) {
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.action_rename),
            subtitle = ctx.getString(R.string.vault_rename_hint),
            hint = ctx.getString(R.string.vault_new_name),
            initial = oldName,
            emptyError = ctx.getString(R.string.vault_name_empty),
            confirmLabel = ctx.getString(R.string.action_ok),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { name -> inputSheet = null; doRename(vp, name) },
        )
        installOverlayHost()
    }

    internal fun FileTabController.doRename(vp: String, name: String) {
        host.launch {
            try {
                host.repo.rename(vp, name)
                loadDir()
            } catch (e: Exception) { host.toast(ctx.getString(R.string.vault_failed_generic, ErrorText.reason(ctx, e))) }
        }
    }

    internal fun FileTabController.deleteConfirm(vp: String, e: Entry) {
        confirmSheet = ConfirmSheetState(
            title = ctx.getString(R.string.ft_delete_title, e.name),
            subtitle = ctx.getString(R.string.ft_delete_sub),
            confirmLabel = ctx.getString(R.string.action_delete),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = {
                host.launch {
                    try {
                        host.repo.delete(vp)
                        loadDir(); host.toast(ctx.getString(R.string.state_deleted))
                    } catch (ex: Exception) { host.toast(ctx.getString(R.string.vault_failed_generic, ErrorText.reason(ctx, ex))) }
                }
            },
        )
        installOverlayHost()
    }

    internal fun FileTabController.enqueueUpload(uri: Uri) {
        val name = queryName(uri) ?: "file_${System.currentTimeMillis()}"
        val size = querySize(uri)
        UploadService.startUpload(ctx, uri, name, size, pathState.path)
        host.toast(ctx.getString(R.string.ft_queued_upload, name))
        host.refreshTransfers()
    }

    internal fun FileTabController.queryName(uri: Uri): String? = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    }

    internal fun FileTabController.querySize(uri: Uri): Long = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.SIZE)
        if (i >= 0 && c.moveToFirst()) c.getLong(i) else 0L
    } ?: 0L

    internal fun FileTabController.transferEntry(vp: String, dest: String, move: Boolean) {
        if (dest == pathState.path.trimEnd('/')) { host.toast(ctx.getString(R.string.ft_already_here)); return }
        host.launch {
            try {
                if (move) host.repo.move(listOf(vp), dest) else host.repo.copy(listOf(vp), dest)
                host.toast(if (move) ctx.getString(R.string.ft_moved) else ctx.getString(R.string.ft_copied))
                loadDir()
            } catch (e: Exception) { host.toast(ctx.getString(R.string.vault_failed_generic, ErrorText.reason(ctx, e))) }
        }
    }

    internal fun FileTabController.downloadZip(vp: String, e: Entry) {
        val base = (if (e.isDir) e.name else e.name.substringBeforeLast('.')).ifBlank { ctx.getString(R.string.action_download) }
        val zipName = "$base.zip"
        host.startDownload(host.repo.zipUrl(listOf(vp), zipName), zipName, TransferStore.KIND_ZIP)
    }

    /** 去掉归档扩展名作为解压子文件夹名,并替换 Windows 非法字符。 */
    internal fun FileTabController.archiveFolderName(name: String): String {
        val lower = name.lowercase()
        val cut = when {
            lower.endsWith(".tar.gz") -> name.length - 7
            lower.endsWith(".tgz") || lower.endsWith(".zip") || lower.endsWith(".tar") -> name.length - 4
            lower.endsWith(".gz") -> name.length - 3
            else -> name.length
        }
        val base = name.substring(0, cut)
            .replace(Regex("[<>:\"/\\\\|?*\\u0000-\\u001f]"), "_")
            .trim()
            .trimEnd('.', ' ')
        return base.ifBlank { ctx.getString(R.string.ft_extract_result) }.take(100)
    }

    /** 归档解压到指定目录下的同名子文件夹,后台任务轮询进度。 */
    internal fun FileTabController.extractArchive(vp: String, e: Entry, dest: String) {
        val subdir = archiveFolderName(e.name)
        host.launch {
            val id = try {
                host.repo.archiveExtract(vp, dest, subdir)
            } catch (ex: Exception) {
                host.toast(ctx.getString(R.string.ft_extract_failed, ErrorText.friendlyText(ctx, ex, R.string.vc_unknown)))
                return@launch
            }
            host.toast(ctx.getString(R.string.ft_extract_started, subdir))
            var lastReport = 0L
            while (true) {
                kotlinx.coroutines.delay(800)
                val st = try {
                    host.repo.archiveExtractStatus(id)
                } catch (ex: Exception) {
                    host.toast(ctx.getString(R.string.ft_extract_status_failed, ErrorText.friendlyText(ctx, ex, R.string.vc_unknown)))
                    return@launch
                }
                when (st.state) {
                    "running" -> {
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 5000) {
                            lastReport = now
                            host.toast(ctx.getString(R.string.ft_extracting, st.done, st.total))
                        }
                    }
                    "done" -> {
                        host.toast(ctx.getString(R.string.ft_extract_done, st.done))
                        loadDir()
                        return@launch
                    }
                    "canceled" -> {
                        host.toast(ctx.getString(R.string.ft_extract_cancelled))
                        return@launch
                    }
                    else -> {
                        host.toast(st.error.ifBlank { ctx.getString(R.string.ft_extract_failed_plain) })
                        return@launch
                    }
                }
            }
        }
    }

    /** P1:/api/info 详情弹窗(文件夹给递归统计,媒体给 ffprobe 技术信息),改为分组 Sheet。 */
    internal fun FileTabController.showInfoDialog(vp: String, e: Entry) {
        host.launch {
            val info = try {
                host.repo.info(vp)
            } catch (ex: Exception) {
                host.toast(ctx.getString(R.string.ft_info_read_failed, ErrorText.reason(ctx, ex)))
                return@launch
            }
            val fileRows = mutableListOf(
                InfoRow(ctx.getString(R.string.label_path), info.path, mono = true),
                InfoRow(
                    ctx.getString(R.string.label_kind),
                    if (info.isDir) ctx.getString(R.string.files_folder)
                    else info.kind.ifBlank { info.ext.ifBlank { ctx.getString(R.string.label_file) } },
                ),
            )
            if (!info.isDir) fileRows += InfoRow(ctx.getString(R.string.label_size), FileFormat.size(info.size))
            fileRows += InfoRow(ctx.getString(R.string.label_modified), FileFormat.date(info.modTime))
            if (info.isDir) {
                fileRows += InfoRow(ctx.getString(R.string.label_contains), ctx.getString(R.string.ft_contains_value, info.files, info.dirs))
                fileRows += InfoRow(ctx.getString(R.string.ft_total_size), FileFormat.size(info.totalBytes))
            }
            val sections = mutableListOf(InfoSection(ctx.getString(R.string.label_file), fileRows))
            // 仅当存在媒体技术信息时才显示「媒体」分组,避免给普通文件塞空行
            val hasMedia = (info.width > 0 && info.height > 0) || info.duration > 0 || info.fps > 0 ||
                info.bitRate > 0 || info.videoCodec.isNotBlank() || info.audioCodec.isNotBlank()
            if (hasMedia) {
                val mediaRows = mutableListOf<InfoRow>()
                if (info.width > 0 && info.height > 0) mediaRows += InfoRow(ctx.getString(R.string.ft_resolution), "${info.width}×${info.height}")
                if (info.duration > 0) mediaRows += InfoRow(ctx.getString(R.string.ft_duration), fmtDuration(info.duration.toLong()))
                if (info.fps > 0) mediaRows += InfoRow(ctx.getString(R.string.ft_frame_rate), String.format(Locale.US, "%.2f", info.fps) + " fps")
                if (info.bitRate > 0) mediaRows += InfoRow(ctx.getString(R.string.ft_bitrate), "${info.bitRate / 1000} kbps")
                if (info.videoCodec.isNotBlank()) mediaRows += InfoRow(ctx.getString(R.string.ft_video_codec), info.videoCodec)
                if (info.audioCodec.isNotBlank()) mediaRows += InfoRow(ctx.getString(R.string.ft_audio_codec), info.audioCodec)
                sections += InfoSection(ctx.getString(R.string.ft_section_media), mediaRows)
            }
            infoSheet = InfoSheetState(
                title = info.name.ifBlank { e.name },
                subtitle = if (info.isDir) ctx.getString(R.string.vault_folder_details) else ctx.getString(R.string.vault_file_details),
                sections = sections,
                closeLabel = ctx.getString(R.string.action_close),
            )
            installOverlayHost()
        }
    }

    internal fun FileTabController.fmtDuration(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** 把文件作为链接分享到对话空间;失败时展示服务端返回的可读消息。 */
    internal fun FileTabController.shareToSpace(vp: String) {
        if (!spaceSharing.add(vp)) return
        host.launch {
            try {
                host.repo.shareSpaceFile(vp, clientId = UUID.randomUUID().toString())
                host.toast(ctx.getString(R.string.ft_shared_to_space))
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.vc_share_failed, ErrorText.friendlyText(ctx, e, R.string.vc_unknown)))
            } finally {
                spaceSharing.remove(vp)
            }
        }
    }

    /** vp 形如 /libId/rel/path;服务端 MediaHide 存相对库根路径(正斜杠),精确或目录前缀命中。 */
    internal fun FileTabController.isMediaHidden(vp: String): Boolean {
        val libId = vp.trimStart('/').substringBefore('/')
        val lib = host.libs.firstOrNull { it.id == libId } ?: return false
        if (lib.mediaHide.isEmpty()) return false
        val rel = "/" + vp.trimStart('/').substringAfter('/', "")
        return lib.mediaHide.any { h ->
            val hh = if (h.startsWith('/')) h else "/$h"
            hh == rel || rel.startsWith("$hh/")
        }
    }

    /** 切换单条目的媒体库排除;成功后刷新库配置并重载当前目录以更新徽标。 */
    internal fun FileTabController.toggleMediaHide(vp: String, hidden: Boolean) {
        host.launch {
            val ok = runCatching { host.repo.mediaHide(vp, hidden) }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                if (ok) {
                    host.toast(if (hidden) ctx.getString(R.string.ft_media_hidden_ok) else ctx.getString(R.string.ft_media_restored_ok))
                    refreshLibs { if (!pathState.atRoot) loadDir() else showRoot() }
                } else {
                    host.toast(ctx.getString(R.string.ft_need_admin))
                }
            }
        }
    }

    /** 批量切换媒体库排除。 */
    internal fun FileTabController.batchMediaHide(vps: List<String>, hidden: Boolean) {
        host.launch {
            var ok = 0
            var fail = 0
            for (vp in vps) {
                if (withContext(Dispatchers.IO) { runCatching { host.repo.mediaHide(vp, hidden) }.getOrDefault(false) }) ok++ else fail++
            }
            withContext(Dispatchers.Main) {
                host.toast(if (fail > 0) ctx.getString(R.string.ft_batch_ok_failed, ok, fail) else ctx.getString(R.string.ft_batch_ok, ok))
                exitSelection()
                refreshLibs { if (!pathState.atRoot) loadDir() else showRoot() }
            }
        }
    }

    /** 仅刷新库配置(不重连),用于 media-hide 等改动后更新本地缓存与徽标。 */
    internal fun FileTabController.refreshLibs(onDone: (() -> Unit)? = null) {
        host.launch {
            val loaded = host.fetchLibs()
            withContext(Dispatchers.Main) {
                loaded?.let { /* 宿主已更新 libs */ }
                onDone?.invoke()
            }
        }
    }
