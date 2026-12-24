package com.linnaspro.app

import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.ui.favcol.clearCollectionCover
import com.linnaspro.app.ui.favcol.openCoverPicker
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateCard
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
import coil.load
import com.linnaspro.app.compose.LinNasTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.linnaspro.app.compose.LinNasType

    internal fun FavColActivity.folderMenu(f: FavFolder) {
        showActionSheet(
            f.name,
            listOf(
                getString(R.string.action_rename) to { renameFolderDialog(f) },
                getString(R.string.action_delete) to { deleteFolderConfirm(f) },
            ),
        )
    }

    internal fun FavColActivity.collectionMenu(col: Collection) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += getString(R.string.action_rename) to { renameCollectionDialog(col) }
        actions += getString(R.string.favcol_action_set_cover) to { openCoverPicker(col) }
        actions += getString(R.string.favcol_action_upload_cover) to { openCoverPicker(col) }
        if (col.cover.isNotBlank()) {
            actions += getString(R.string.favcol_action_clear_cover) to { clearCollectionCover(col) }
        }
        actions += getString(R.string.favcol_action_add_content) to {
            openCollection(col)
            ui.adding = true
        }
        actions += getString(R.string.action_delete) to { deleteCollectionConfirm(col) }
        showActionSheet(col.name, actions)
    }

    internal fun FavColActivity.promptRename(initial: String, onOk: (String) -> Unit) {
        sheets.show {
            InputSheet(
                InputSheetState(
                    title = getString(R.string.action_rename),
                    hint = getString(R.string.action_rename),
                    initial = initial,
                    confirmLabel = getString(R.string.action_confirm),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { name ->
                        sheets.dismiss()
                        if (name != initial) onOk(name)
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.renameFolderDialog(f: FavFolder) = promptRename(f.name) { name ->
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.favFolderRename(f.id, name) }.isSuccess
            }
            if (ok) load() else toast(getString(R.string.favcol_rename_failed))
        }
    }

    internal fun FavColActivity.renameCollectionDialog(col: Collection) = promptRename(col.name) { name ->
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionRename(col.id, name) }.isSuccess
            }
            if (ok) load(keepOpen = col.id) else toast(getString(R.string.favcol_rename_failed))
        }
    }

    internal fun FavColActivity.deleteFolderConfirm(f: FavFolder) {
        sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = getString(R.string.favcol_delete_folder),
                    subtitle = getString(R.string.favcol_delete_folder_hint, f.name, f.count),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = {
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.favFolderDelete(f.id) }.isSuccess
                            }
                            if (ok) {
                                if (ui.openFolder?.id == f.id) ui.openFolder = null
                                load()
                            } else {
                                toast(getString(R.string.favcol_delete_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.deleteCollectionConfirm(col: Collection) {
        sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = getString(R.string.favcol_delete_col),
                    subtitle = getString(R.string.favcol_delete_col_hint, col.name, col.entries.size),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = {
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.collectionDelete(col.id) }.isSuccess
                            }
                            if (ok) {
                                if (ui.openCol?.id == col.id) {
                                    ui.openCol = null
                                    ui.colPath = null
                                    ui.colDir = emptyList()
                                }
                                load()
                            } else {
                                toast(getString(R.string.favcol_delete_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.favoriteActions(ref: FavoritesStore.Ref, fromFolder: FavFolder?) {
        val actions = arrayListOf<Pair<String, () -> Unit>>()
        actions += getString(R.string.favcol_action_detail) to {
            FileDetailActivity.start(this, ref.vpath, ref.name, 0)
        }
        actions += getString(R.string.favcol_action_move) to {
            moveToFolderDialog(ref, fromFolder)
        }
        actions += getString(R.string.favcol_action_copy_link) to { copyLink(ref.vpath) }
        if (fromFolder != null) {
            actions += getString(R.string.favcol_action_remove_folder) to {
                val f = fromFolder
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { client.favFolderRemove(f.id, listOf(ref.vpath)) }.isSuccess
                    }
                    if (ok) {
                        ServerFavorites.invalidate()
                        loadFolder(f)
                        load()
                        toast(getString(R.string.favcol_removed))
                    } else {
                        toast(getString(R.string.favcol_failed))
                    }
                }
            }
        } else {
            actions += getString(R.string.favcol_action_unfav) to { unfavorite(ref) }
        }
        showActionSheet(ref.name, actions)
    }

    internal fun FavColActivity.folderItemActions(f: FavFolder, item: FavoriteItem) {
        favoriteActions(FavoritesStore.Ref(item.vpath, item.name, item.isDir), f)
    }

    internal fun FavColActivity.collectionItemActions(col: Collection, e: CollectionEntry) {
        showActionSheet(
            e.name,
            listOf(
                getString(R.string.favcol_action_detail) to {
                    FileDetailActivity.start(this, e.vpath, e.name, 0)
                },
                getString(R.string.favcol_action_move) to { moveToCollectionDialog(col, e, copy = false) },
                getString(R.string.favcol_action_copy_to) to { moveToCollectionDialog(col, e, copy = true) },
                getString(R.string.favcol_action_remove_col) to { removeFromCollection(col, e) },
            ),
        )
    }

    internal fun FavColActivity.showActionSheet(title: String, actions: List<Pair<String, () -> Unit>>) {
        val deleteWord = getString(R.string.action_delete)
        val items = actions.map { (label, action) ->
            ActionItem(label = label, destructive = label == deleteWord, onClick = action)
        }
        sheets.show {
            ActionSheet(ActionSheetState(title = title, items = items), onDismiss = { sheets.dismiss() })
        }
    }

    internal fun FavColActivity.moveToFolderDialog(ref: FavoritesStore.Ref, fromFolder: FavFolder?) {
        val targets = ui.folders.filter { fromFolder == null || it.id != fromFolder.id }
        if (targets.isEmpty()) {
            toast(getString(R.string.favcol_no_folder))
            return
        }
        sheets.show {
            ListSheet(
                ListSheetState(
                    title = getString(R.string.favcol_move_pick),
                    rows = targets.map { target ->
                        ListSheetRow(
                            title = target.name,
                            iconRes = R.drawable.ic_folder,
                            onClick = {
                                lifecycleScope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            client.favFolderAdd(target.id, listOf(ref.vpath))
                                            if (fromFolder != null) client.favFolderRemove(fromFolder.id, listOf(ref.vpath))
                                        }.isSuccess
                                    }
                                    if (ok) {
                                        ServerFavorites.invalidate()
                                        load()
                                        fromFolder?.let { loadFolder(it) }
                                        toast(getString(R.string.favcol_moved))
                                    } else {
                                        toast(getString(R.string.favcol_failed))
                                    }
                                }
                            },
                        )
                    },
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.moveToCollectionDialog(col: Collection, e: CollectionEntry, copy: Boolean) {
        val targets = ui.collections.filter { it.id != col.id }
        if (targets.isEmpty()) {
            toast(getString(R.string.favcol_no_other_col))
            return
        }
        sheets.show {
            ListSheet(
                ListSheetState(
                    title = getString(if (copy) R.string.favcol_copy_pick else R.string.favcol_move_pick),
                    rows = targets.map { target ->
                        ListSheetRow(
                            title = target.name,
                            iconRes = R.drawable.ic_folder,
                            onClick = {
                                lifecycleScope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            client.collectionAddEntries(target.id, listOf(e.vpath))
                                            if (!copy) client.collectionRemoveEntries(col.id, listOf(e.vpath))
                                        }.isSuccess
                                    }
                                    if (ok) {
                                        load(keepOpen = col.id)
                                        toast(getString(if (copy) R.string.favcol_copied_to else R.string.favcol_moved))
                                    } else {
                                        toast(getString(R.string.favcol_failed))
                                    }
                                }
                            },
                        )
                    },
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.removeFromCollection(col: Collection, e: CollectionEntry) {
        sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = getString(R.string.favcol_action_remove_col),
                    subtitle = getString(R.string.favcol_remove_col_hint, e.name),
                    confirmLabel = getString(R.string.action_confirm),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = {
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.collectionRemoveEntries(col.id, listOf(e.vpath)) }.isSuccess
                            }
                            if (ok) {
                                load(keepOpen = col.id)
                                toast(getString(R.string.favcol_removed))
                            } else {
                                toast(getString(R.string.favcol_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.newFolderDialog() {
        sheets.show {
            InputSheet(
                InputSheetState(
                    title = getString(R.string.favcol_folder_new),
                    hint = getString(R.string.favcol_folder_name),
                    confirmLabel = getString(R.string.action_confirm),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { name ->
                        sheets.dismiss()
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.favFolderCreate(name) }.isSuccess
                            }
                            if (ok) load() else toast(getString(R.string.favcol_create_failed))
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.favoriteMenu(ref: FavoritesStore.Ref) {
        sheets.show {
            ActionSheet(
                ActionSheetState(
                    title = ref.name,
                    items = listOf(
                        ActionItem(getString(R.string.favcol_move_to), iconRes = R.drawable.ic_folder) {
                            pickFolderFor(ref)
                        },
                        ActionItem(getString(R.string.favcol_remove_fav), destructive = true) {
                            unfavorite(ref)
                        },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.pickFolderFor(ref: FavoritesStore.Ref) {
        if (ui.folders.isEmpty()) {
            newFolderDialog()
            return
        }
        sheets.show {
            ListSheet(
                ListSheetState(
                    title = getString(R.string.favcol_move_to),
                    rows = ui.folders.map { f ->
                        ListSheetRow(
                            title = f.name,
                            iconRes = R.drawable.ic_folder,
                            onClick = {
                                lifecycleScope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching { client.favFolderAdd(f.id, listOf(ref.vpath)) }.isSuccess
                                    }
                                    if (ok) {
                                        ui.folders = withContext(Dispatchers.IO) {
                                            runCatching { client.favFolders() }.getOrDefault(ui.folders)
                                        }
                                        toast(getString(R.string.favcol_move_done, f.name))
                                    } else {
                                        toast(getString(R.string.favcol_add_failed))
                                    }
                                }
                            },
                        )
                    },
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun FavColActivity.unfavorite(ref: FavoritesStore.Ref) {
        val act = this
        act.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ServerFavorites.toggle(act, act.client, ref) }.getOrNull() != null
            }
            if (ok)
                load()
            else
                toast(getString(R.string.favcol_add_failed))
        }
    }
