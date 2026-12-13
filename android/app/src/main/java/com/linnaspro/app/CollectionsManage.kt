package com.linnaspro.app

import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 合集管理能力(对齐 Web CollectionManageDialog):改名 / 设置封面 / 添加内容 / 管理条目(移除)。
 *
 * 从 [CollectionsActivity] 拆出(CollectionsComposeGuardTest 限定主文件 ≤520 行,「拆出去的部分要能独立演进」)。
 * 详情页右上「管理」按钮打开 [showManageMenu],列表长按仍走 Activity 内的 showCollectionActions。
 * 这里全部是 CollectionsActivity 的扩展函数,复用其 client / sheets / toast / loadDetail / loadList 等 internal 成员。
 */

/** 合集管理入口:一次性列出改名 / 设置封面 / 添加内容 / 管理条目(移除)。 */
internal fun CollectionsActivity.showManageMenu() {
    val col = currentCollection ?: return
    sheets.show {
        ActionSheet(
            state = ActionSheetState(
                title = col.name,
                subtitle = getString(R.string.ui_collection_items_fmt, col.entries.size),
                items = listOf(
                    ActionItem(getString(R.string.ui_rename_collection), iconRes = R.drawable.ic_folder_add) { showRenameSheet(col) },
                    ActionItem(getString(R.string.ui_set_cover), iconRes = R.drawable.ic_image) { showCoverPicker(col) },
                    ActionItem(getString(R.string.ui_add_content), iconRes = R.drawable.ic_folder) { addContent(col) },
                    ActionItem(getString(R.string.ui_manage_entries), iconRes = R.drawable.ic_trash_bin) { showManageEntries() },
                    ActionItem(getString(R.string.action_cancel)) { sheets.dismiss() },
                ),
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

// ---------- 封面 ----------

/** 封面操作单:从存储库挑一张图片,或清除当前封面。 */
internal fun CollectionsActivity.showCoverPicker(c: Collection) {
    sheets.show {
        ActionSheet(
            state = ActionSheetState(
                title = getString(R.string.ui_set_cover),
                subtitle = c.name,
                items = buildList {
                    add(ActionItem(getString(R.string.ui_cover_from_library), iconRes = R.drawable.ic_image) { showCoverBrowse(c) })
                    if (c.cover.isNotBlank()) {
                        add(ActionItem(getString(R.string.ui_clear_cover), destructive = true) { doUpdateCover(c, "") })
                    }
                    add(ActionItem(getString(R.string.action_cancel)) { sheets.dismiss() })
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

/** 目录浏览器:只列出图片,单选一张作为封面。 */
internal fun CollectionsActivity.showCoverBrowse(c: Collection) {
    sheets.show {
        DirBrowserSheet(
            state = DirBrowserState(
                title = getString(R.string.ui_cover_from_library),
                primaryLabel = getString(R.string.ui_choose),
                cancelLabel = getString(R.string.action_cancel),
                crumbText = { path -> if (path.isBlank()) getString(R.string.ui_libraries) else path },
                loader = { path ->
                    if (path.isBlank()) {
                        withContext(Dispatchers.IO) { runCatching { client.libs() }.getOrDefault(emptyList()) }
                            .map { DirEntry(label = it.name, path = "/" + it.id, isDir = true) }
                    } else {
                        withContext(Dispatchers.IO) { runCatching { client.ls(path) }.getOrNull() }
                            ?.entries.orEmpty()
                            .filter { it.isDir || FileKinds.extOf(it.name) in FileKinds.IMAGE }
                            .map { e ->
                                val vp = e.vpath ?: (path.trimEnd('/') + "/" + e.name)
                                DirEntry(label = e.name, path = vp, isDir = e.isDir, pickOnClick = !e.isDir)
                            }
                    }
                },
                onPrimary = { _, picked ->
                    val cover = picked.firstOrNull()
                    if (cover.isNullOrBlank()) {
                        getString(R.string.ui_pick_an_image)
                    } else {
                        doUpdateCover(c, cover)
                        null
                    }
                },
                multiSelect = false,
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun CollectionsActivity.doUpdateCover(c: Collection, cover: String) {
    sheets.dismiss()
    lifecycleScope.launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching { client.collectionUpdate(c.id, cover = cover) }.getOrNull()
        }
        withContext(Dispatchers.Main) {
            if (ok != null) {
                toast(if (cover.isBlank()) getString(R.string.ui_cover_cleared) else getString(R.string.ui_cover_set))
                if (currentId != null && currentId == c.id) loadDetail() else loadList()
            } else {
                toast(getString(R.string.ui_cover_failed))
            }
        }
    }
}

// ---------- 添加内容 ----------

/** 目录浏览器:从存储库挑文件(点选)或文件夹(长按整个加入),追加进合集。 */
internal fun CollectionsActivity.addContent(c: Collection) {
    val existing = c.entries.map { it.vpath }.toSet()
    sheets.show {
        DirBrowserSheet(
            state = DirBrowserState(
                title = getString(R.string.ui_add_content),
                primaryLabel = getString(R.string.ui_add),
                cancelLabel = getString(R.string.action_cancel),
                crumbText = { path -> if (path.isBlank()) getString(R.string.ui_libraries) else path },
                loader = { path ->
                    if (path.isBlank()) {
                        withContext(Dispatchers.IO) { runCatching { client.libs() }.getOrDefault(emptyList()) }
                            .map { DirEntry(label = it.name, path = "/" + it.id, isDir = true) }
                    } else {
                        withContext(Dispatchers.IO) { runCatching { client.ls(path) }.getOrNull() }
                            ?.entries.orEmpty()
                            .map { e ->
                                val vp = e.vpath ?: (path.trimEnd('/') + "/" + e.name)
                                DirEntry(
                                    label = e.name,
                                    path = vp,
                                    isDir = e.isDir,
                                    pickOnClick = !e.isDir,
                                    longPick = e.isDir,
                                )
                            }
                    }
                },
                onPrimary = { _, picked ->
                    val fresh = picked.filter { it.isNotBlank() && it !in existing }
                    if (fresh.isEmpty()) {
                        getString(R.string.ui_pick_content_first)
                    } else {
                        doAddEntries(c, fresh)
                        null
                    }
                },
                multiSelect = true,
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun CollectionsActivity.doAddEntries(c: Collection, vpaths: List<String>) {
    sheets.dismiss()
    lifecycleScope.launch {
        val updated = withContext(Dispatchers.IO) {
            runCatching { client.collectionAddEntries(c.id, vpaths) }.getOrNull()
        }
        withContext(Dispatchers.Main) {
            if (updated != null) {
                toast(getString(R.string.ui_added_n_fmt, vpaths.size))
                if (currentId != null && currentId == c.id) loadDetail() else loadList()
            } else {
                toast(getString(R.string.ui_add_failed))
            }
        }
    }
}

// ---------- 移除条目 ----------

internal fun CollectionsActivity.showManageEntries() {
    val col = currentCollection ?: return
    sheets.show {
        ListSheet(
            state = ListSheetState(
                title = getString(R.string.ui_manage_entries_title_fmt, col.name),
                subtitle = getString(R.string.ui_collection_items_fmt, col.entries.size),
                rows = col.entries.map { e ->
                    ListSheetRow(
                        title = e.name,
                        subtitle = if (e.isDir) getString(R.string.ui_collection_entry_folder) else getString(R.string.ui_collection_entry_file),
                        iconRes = if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                        onClick = { confirmRemoveEntry(col, e) },
                    )
                },
                emptyText = getString(R.string.ui_the_collection_is_empty_in),
                closeLabel = getString(R.string.ui_done),
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun CollectionsActivity.confirmRemoveEntry(col: Collection, e: CollectionEntry) {
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.ui_remove_entry_title_fmt, e.name),
                subtitle = getString(R.string.ui_remove_entry_hint),
                confirmLabel = getString(R.string.ui_remove),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
                onConfirm = { doRemoveEntry(col, e) },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun CollectionsActivity.doRemoveEntry(col: Collection, e: CollectionEntry) {
    sheets.dismiss()
    lifecycleScope.launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching { client.collectionRemoveEntries(col.id, listOf(e.vpath)) }.isSuccess
        }
        if (!ok) {
            toast(getString(R.string.ui_remove_failed))
            return@launch
        }
        toast(getString(R.string.ui_removed_fmt, e.name))
        loadDetail()
        // 连续移除:重新拉一次合集,用最新条目把面板接着打开
        val cols = withContext(Dispatchers.IO) { runCatching { client.collectionsList() }.getOrDefault(emptyList()) }
        val fresh = cols.firstOrNull { it.id == col.id }
        if (fresh != null) {
            currentCollection = fresh
            showManageEntries()
        }
    }
}
