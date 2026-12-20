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

    internal fun FileTabController.showDirPicker(onPick: (String) -> Unit) {
        dirPickerOnPick = onPick
        val start = if (pathState.atRoot) "" else pathState.path.trimEnd('/')
        dirPicker = DirPickerState(path = start, libs = host.libs, loading = start.isNotEmpty())
        installOverlayHost()
        if (start.isNotEmpty()) loadPickerDir(start)
    }

    /** 浮层宿主:activity 根部的 ComposeView,与当前 Tab 无关,保证任意页面都能弹目录选择。 */
    internal fun FileTabController.installOverlayHost() {
        pickerHost?.let { return }
        val view = activity.findViewById<ComposeView>(R.id.app_overlay_compose) ?: return
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            LinNasTheme {
                actionSheet?.let { sheet ->
                    ActionSheet(sheet) { actionSheet = null }
                }
                inputSheet?.let { sheet ->
                    InputSheet(sheet) { inputSheet = null }
                }
                confirmSheet?.let { sheet ->
                    ConfirmSheet(sheet) { confirmSheet = null }
                }
                choiceSheet?.let { sheet ->
                    ChoiceSheet(sheet) { choiceSheet = null }
                }
                infoSheet?.let { sheet ->
                    InfoSheet(sheet) { infoSheet = null }
                }
                listSheet?.let { sheet ->
                    ListSheet(sheet) { listSheet = null }
                }
                dirPicker?.let { state ->
                    DirPickerDialog(
                        state = state,
                        title = stringResource(R.string.batch_pick_target),
                        confirmLabel = stringResource(R.string.ft_pick_this_dir),
                        onOpenLib = { lib -> openPickerPath(libraryVirtualPath(lib)) },
                        onEnter = { path -> openPickerPath(path) },
                        onUp = { openPickerPath(parentVirtualPath(state.path)) },
                        onConfirm = { path ->
                            dirPicker = null
                            dirPickerOnPick?.invoke(path)
                        },
                        onDismiss = { dirPicker = null },
                    )
                }
            }
        }
        pickerHost = view
    }

    /** 目录选择器:切到某个虚拟路径(空串 = 存储库列表)并加载其子目录。 */
    internal fun FileTabController.openPickerPath(path: String) {
        val target = path.trimEnd('/')
        val before = dirPicker ?: return
        dirPicker = before.copy(
            path = target,
            entries = emptyList(),
            loading = target.isNotEmpty(),
            error = null,
        )
        if (target.isNotEmpty()) loadPickerDir(target)
    }

    /** 拉取目录子项;结果过期(用户已切走)时丢弃。 */
    internal fun FileTabController.loadPickerDir(path: String) {
        host.launch {
            val entries = try {
                host.repo.ls(path).entries
            } catch (e: Exception) {
                if (dirPicker?.path == path) dirPicker = dirPicker?.copy(loading = false, error = ErrorText.reason(ctx, e))
                return@launch
            }
            if (dirPicker?.path != path) return@launch
            dirPicker = dirPicker?.copy(entries = entries, loading = false, error = null)
        }
    }

    /** 排序后同时喂给列表与网格适配器,并按 viewMode 切换显示。 */
    internal fun FileTabController.applyAndSubmit(rows: List<ListRow>) {
        val sorted = sortRows(rows)
        listState.rows = sorted
        // D1:换目录 / 筛选后,右栏若还展示着列表里已不存在的文件就清空选中
        val detailVp = listState.detailVpath
        if (detailVp != null && sorted.none { row -> row is ListRow.FileRow && vpathOf(row.e).ifEmpty { row.e.name } == detailVp }) {
            clearDetail()
        }
        listState.basePath = pathState.path
        listState.gridMode = viewMode == "grid"
        listState.hidden = sorted.filterIsInstance<ListRow.FileRow>()
            .filter { isMediaHidden(vpathOf(it.e)) }
            .map { vpathOf(it.e) }
            .toSet()
        headerState.gridMode = viewMode == "grid"
        headerState.empty = sorted.isEmpty()
        headerState.crumbs = pathState.crumbs.toList()
        val libsNow = sorted.filterIsInstance<ListRow.Lib>().map { it.lib }
        if (libsNow.isNotEmpty()) {
            headerState.libCount = libsNow.size
            headerState.writableCount = libsNow.count { !it.readOnly }
        }
        updateDiskInfo()
        prefetchResumeLabels(sorted)
    }

    internal fun FileTabController.prefetchResumeLabels(rows: List<ListRow>) {
        val vps = rows.filterIsInstance<ListRow.FileRow>().map { vpathOf(it.e) }
        val gen = ++resumeGen
        if (vps.isEmpty()) {
            resumeLabels = emptyMap()
            listState.resumeLabels = emptyMap()
            return
        }
        host.launch {
            val labels = withContext(Dispatchers.IO) {
                runCatching { PlaybackStore.remainingMinutes(ctx, vps) }.getOrDefault(emptyMap())
            }
            if (gen != resumeGen) return@launch
            resumeLabels = labels
            listState.resumeLabels = labels
        }
    }
