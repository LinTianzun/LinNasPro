package com.linnaspro.app.ui.tabs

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

    internal fun FileTabController.sortRows(rows: List<ListRow>): List<ListRow> {
        val cmp = Comparator<ListRow> { a, b ->
            val aDir = a is ListRow.Lib || (a as? ListRow.FileRow)?.e?.isDir == true
            val bDir = b is ListRow.Lib || (b as? ListRow.FileRow)?.e?.isDir == true
            if (aDir != bDir) return@Comparator if (aDir) -1 else 1
            val an = when (a) { is ListRow.Lib -> a.lib.name; is ListRow.FileRow -> a.e.name }
            val bn = when (b) { is ListRow.Lib -> b.lib.name; is ListRow.FileRow -> b.e.name }
            val base = when (sortKey) {
                "size" -> ((a as? ListRow.FileRow)?.e?.size ?: 0L)
                    .compareTo((b as? ListRow.FileRow)?.e?.size ?: 0L)
                "mtime" -> ((a as? ListRow.FileRow)?.e?.modTime ?: 0L)
                    .compareTo((b as? ListRow.FileRow)?.e?.modTime ?: 0L)
                else -> an.lowercase().compareTo(bn.lowercase())
            }
            if (sortAsc) base else -base
        }
        return rows.sortedWith(cmp)
    }

    internal fun FileTabController.setupSortView() {
        headerState.sortLabel = sortLabelText()
        headerState.gridMode = viewMode == "grid"
        headerState.typeFilter = typeFilter
    }

    internal fun FileTabController.showSortPopup() {
        val close = ctx.getString(R.string.action_cancel)
        val desc = sortAsc
        choiceSheet = ChoiceSheetState(
            title = ctx.getString(R.string.files_sort_by),
            closeLabel = close,
            options = listOf(
                ChoiceOption(ctx.getString(R.string.ft_sort_by_name), sortKey == "name") {
                    applySort("name", sortAsc)
                },
                ChoiceOption(ctx.getString(R.string.ft_sort_by_size), sortKey == "size") {
                    applySort("size", sortAsc)
                },
                ChoiceOption(ctx.getString(R.string.ft_sort_by_time), sortKey == "mtime") {
                    applySort("mtime", sortAsc)
                },
                ChoiceOption(
                    ctx.getString(if (desc) R.string.ft_sort_to_desc else R.string.ft_sort_to_asc),
                    false,
                ) { applySort(sortKey, !sortAsc) },
            ),
        )
        installOverlayHost()
    }

    internal fun FileTabController.applySort(key: String, asc: Boolean) {
        sortKey = key
        sortAsc = asc
        UiPrefs.setSortKey(ctx, sortKey)
        UiPrefs.setSortAsc(ctx, sortAsc)
        headerState.sortLabel = sortLabelText()
        headerState.typeFilter = typeFilter
        filterFiles()
    }

    /** 列表 / 网格切换。 */
    internal fun FileTabController.toggleViewMode() {
        viewMode = if (viewMode == "grid") "list" else "grid"
        UiPrefs.setViewMode(ctx, viewMode)
        headerState.gridMode = viewMode == "grid"
        applyAndSubmit(allRowsPrivate)
    }

    internal fun FileTabController.updateDiskInfo() {
        val text = if (!pathState.atRoot) {
            val libId = pathState.path.trimStart('/').substringBefore('/')
            val d = host.disks.firstOrNull { it.id == libId }
            if (d != null) ctx.getString(R.string.ft_disk_free, d.name, fmtGB(d.freeMB)) else ""
        } else {
            val total = host.disks.sumOf { it.freeMB }
            if (host.disks.isEmpty()) "" else ctx.getString(R.string.ft_total_free, fmtGB(total))
        }
        diskInfo.text = text
    }

    /** A-17:顺带修掉这里的判据 —— 原来 mb(GB)>=1024 就进 TB 分支,1.5GB 的盘会显示 `0.0 TB`。 */
    internal fun FileTabController.fmtGB(mb: Long): String = FileFormat.sizeMB(mb)

    /** v2.4.37:上传入口先选来源——系统照片选择器(免存储权限)或文档选择器(任意文件)。 */
    internal fun FileTabController.showUploadChooser(onPhotos: () -> Unit, onFiles: () -> Unit) {
        showActionSheet(
            ctx.getString(R.string.upload_choose_source),
            listOf(
                ctx.getString(R.string.upload_from_photos) to onPhotos,
                ctx.getString(R.string.upload_from_files) to onFiles,
            ),
        )
    }

    internal fun FileTabController.showActionSheet(title: String?, actions: List<Pair<String, () -> Unit>>) {
        val deleteWord = ctx.getString(R.string.action_delete)
        val clearWord = ctx.getString(R.string.action_clear)
        val removeWord = ctx.getString(R.string.ft_remove_word)
        actionSheet = ActionSheetState(
            title = title ?: ctx.getString(R.string.action_batch_operations),
            items = actions.map { (label, action) ->
                ActionItem(
                    label = label,
                    destructive = isDestructiveAction(label, deleteWord, clearWord, removeWord),
                    onClick = action,
                )
            },
        )
        installOverlayHost()
    }

    internal fun FileTabController.chooseTypeFilter() {
        val keys = arrayOf("all", "dir", "video", "image", "audio", "archive", "other")
        val names = arrayOf(ctx.getString(R.string.media_all), ctx.getString(R.string.ft_filter_dirs_only), ctx.getString(R.string.media_video), ctx.getString(R.string.media_image), ctx.getString(R.string.media_music), ctx.getString(R.string.ft_filter_archives), ctx.getString(R.string.ft_filter_other))
        choiceSheet = ChoiceSheetState(
            title = ctx.getString(R.string.ft_filter_by_kind),
            options = keys.mapIndexed { i, k ->
                ChoiceOption(names[i], checked = typeFilter == k) { typeFilter = k; filterFiles() }
            },
            closeLabel = ctx.getString(R.string.action_cancel),
        )
        installOverlayHost()
    }

    internal fun FileTabController.chooseSizeFilter() {
        val keys = arrayOf("all", "lt10m", "b10_100m", "b100m_1g", "gt1g")
        val names = arrayOf(ctx.getString(R.string.media_all), ctx.getString(R.string.ft_size_small), ctx.getString(R.string.ft_size_medium), ctx.getString(R.string.ft_size_large), ctx.getString(R.string.ft_size_huge))
        choiceSheet = ChoiceSheetState(
            title = ctx.getString(R.string.ft_filter_by_size),
            options = keys.mapIndexed { i, k ->
                ChoiceOption(names[i], checked = sizeFilter == k) { sizeFilter = k; filterFiles() }
            },
            closeLabel = ctx.getString(R.string.action_cancel),
        )
        installOverlayHost()
    }

    internal fun FileTabController.chooseTimeFilter() {
        val keys = arrayOf("all", "today", "7d", "30d")
        val names = arrayOf(ctx.getString(R.string.media_all), ctx.getString(R.string.audit_today), ctx.getString(R.string.ft_time_week), ctx.getString(R.string.ft_time_month))
        choiceSheet = ChoiceSheetState(
            title = ctx.getString(R.string.ft_filter_by_time),
            options = keys.mapIndexed { i, k ->
                ChoiceOption(names[i], checked = timeFilter == k) { timeFilter = k; filterFiles() }
            },
            closeLabel = ctx.getString(R.string.action_cancel),
        )
        installOverlayHost()
    }

    internal fun FileTabController.hasActiveFilter(): Boolean =
        typeFilter != "all" || sizeFilter != "all" || timeFilter != "all"

    /** 清除类型/大小/时间筛选并刷新。 */
    internal fun FileTabController.clearFilters() {
        typeFilter = "all"; sizeFilter = "all"; timeFilter = "all"
        filterFiles()
    }
