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
internal fun VaultActivity.seriesRowItem(token: String, rel: String, isDir: Boolean, e: VaultEntry?): VaultItem =
    VaultItem(
        rel = rel,
        name = e?.name ?: rel.substringAfterLast('/'),
        meta = if (isDir) "" else e?.let { FileFormat.size(it.size) } ?: "",
        isDir = isDir,
        thumbUrl = if (isDir) null else e?.let { thumbFor(token, rel, it) },
    )

/** 递归把子项计划转成行(缩进、不可拖拽、无上移/下移)。 */
internal fun VaultActivity.seriesChildRow(
    token: String,
    plan: SeriesRowPlan,
    entryByRel: Map<String, VaultEntry>,
): OrderedVaultItem =
    OrderedVaultItem(
        item = seriesRowItem(token, plan.rel, plan.isDir, entryByRel[plan.rel]),
        order = 0,
        canUp = false,
        canDown = false,
        moveUp = {},
        moveDown = {},
        draggable = false,
        children = plan.children.map { seriesChildRow(token, it, entryByRel) },
    )

/** 列某个文件夹条目的直接子项;失败按空处理(不影响其它条目的展开)。 */
internal suspend fun VaultActivity.listSeriesChildren(token: String, rel: String): List<VaultEntry> =
    runCatching { withContext(Dispatchers.IO) { client.vaultList(token, rel) } }.getOrDefault(emptyList())

/**
 * 系列行是不是目录:paths 里目录一律以 `/` 结尾(Web 端 `vaultSeriesPick` 同口径),
 * 服务器查到的真实条目再兜一层底。纯函数,便于单测钉住口径。
 */
internal fun seriesRowIsDir(path: String, entryIsDir: Boolean? = null): Boolean =
    path.endsWith("/") || entryIsDir == true

/** 按路径的父目录批量取真实条目(大小 / 缩略图 / 真实 isDir),每个目录只列一次。 */
internal suspend fun VaultActivity.enrichEntries(token: String, paths: List<String>): Map<String, VaultEntry> {
    val dirs = paths.map { vaultParentPath(seriesRel(it)) }.distinct()
    val out = HashMap<String, VaultEntry>()
    for (d in dirs) {
        val list = runCatching { withContext(Dispatchers.IO) { client.vaultList(token, d) } }
            .getOrDefault(emptyList())
        for (e in list) out[seriesRel(e.path.ifBlank { e.name })] = e
    }
    return out
}

internal fun VaultActivity.thumbFor(token: String, rel: String, e: VaultEntry): String? {
    val ext = e.name.substringAfterLast('.', "").lowercase()
    return if (ext in FileKinds.VIDEO || ext in FileKinds.IMAGE) client.vaultThumbUrl(token, rel) else null
}

/** 系列内某个目录的行列表:第一行是「..」返回上级。 */
internal suspend fun VaultActivity.drillRows(token: String, dir: String): List<OrderedVaultItem> {
    val list = runCatching { withContext(Dispatchers.IO) { client.vaultList(token, dir) } }
        .getOrDefault(emptyList())
    val rows = ArrayList<OrderedVaultItem>(list.size + 1)
    rows += OrderedVaultItem(
        item = VaultItem(rel = "..", name = "..", meta = "", isDir = true, thumbUrl = null),
        order = 0, canUp = false, canDown = false, moveUp = {}, moveDown = {}, draggable = false,
    )
    list.forEachIndexed { i, e ->
        val rel = seriesRel(e.path.ifBlank { e.name })
        rows += OrderedVaultItem(
            item = VaultItem(
                rel = rel,
                name = e.name,
                meta = if (e.isDir) "" else FileFormat.size(e.size),
                isDir = e.isDir,
                thumbUrl = if (e.isDir) null else thumbFor(token, rel, e),
            ),
            order = i + 1, canUp = false, canDown = false, moveUp = {}, moveDown = {}, draggable = false,
        )
    }
    return rows
}

internal fun VaultActivity.orderedRow(
    token: String,
    e: VaultEntry,
    rel: String,
    idx: Int,
    total: Int,
    series: VaultSeries,
): OrderedVaultItem {
    val ext = e.name.substringAfterLast('.', "").lowercase()
    val thumb = if (!e.isDir && (ext in FileKinds.VIDEO || ext in FileKinds.IMAGE)) client.vaultThumbUrl(token, rel) else null
    val item = VaultItem(
        rel = rel,
        name = e.name,
        meta = if (e.isDir) "" else FileFormat.size(e.size),
        isDir = e.isDir,
        thumbUrl = thumb,
    )
    return OrderedVaultItem(
        item = item,
        order = idx + 1,
        canUp = idx > 0,
        canDown = idx < total - 1,
        moveUp = { moveSeriesEntry(series, rel, -1) },
        moveDown = { moveSeriesEntry(series, rel, 1) },
        draggable = false,
    )
}
internal fun VaultActivity.addToSeries(s: VaultSeries, rels: List<String>) {
    val user = seriesUser()
    val token = vt ?: return
    lifecycleScope.launch {
        try {
            // 文件夹占位:服务端只知道路径,不递归展开;展开后逐个添加,否则文件夹在系列里是一个「看不见」的条目。
            val files = mutateSelectedToFiles(token, rels)
            if (files.isEmpty()) {
                toast(getString(R.string.vault_series_target_none))
                return@launch
            }
            withContext(Dispatchers.IO) { client.vaultSeriesAdd(user, token, s.id, files) }
            toast(getString(R.string.vault_series_added, s.name, files.size))
            exitVaultSelection()
            loadSeries()
        } catch (e: Exception) {
            toast(getString(R.string.vault_series_op_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

/** 选中的路径 → 实际要收录的文件(目录递归展开,深度上限防止异常数据打转)。 */
internal suspend fun VaultActivity.mutateSelectedToFiles(token: String, rels: List<String>): List<String> {
    val out = LinkedHashSet<String>()
    for (rel in rels) {
        val e = vaultEntries[rel]
        if (e != null && !e.isDir) { out += seriesRel(rel); continue }
        withContext(Dispatchers.IO) { out += seriesDirEntries(token, rel, 0) }
    }
    return out.toList()
}

internal fun VaultActivity.seriesDirEntries(token: String, rel: String, depth: Int): List<String> {
    if (depth > 8) return emptyList()
    val entries = try { client.vaultList(token, rel) } catch (_: Exception) { return emptyList() }
    val out = ArrayList<String>()
    for (e in entries) {
        val child = if (rel.isBlank()) e.name else "$rel/${e.name}"
        if (e.isDir) out += seriesDirEntries(token, child, depth + 1) else out += seriesRel(child)
    }
    return out
}

/** 系列详情行的「⋯」。 */
internal fun VaultActivity.showSeriesEntryMenu(o: OrderedVaultItem) {
    val series = ui.seriesList.firstOrNull { it.id == ui.seriesId }
    val items = listOf(
        ActionItem(getString(R.string.vault_series_move_up), iconRes = R.drawable.ic_sort_up) { o.moveUp() },
        ActionItem(getString(R.string.vault_series_move_down), iconRes = R.drawable.ic_sort_down) { o.moveDown() },
        ActionItem(getString(R.string.vault_series_cover_set), iconRes = R.drawable.ic_image) {
            series?.let { setSeriesCover(it, "/" + seriesRel(o.item.rel), "") }
        },
        ActionItem(getString(R.string.vault_series_remove), destructive = true, iconRes = R.drawable.ic_close) {
            removeFromSeries(ui.seriesId, ui.seriesName, listOf(o.item.rel))
        },
    )
    seriesSheets().show {
        ActionSheet(
            state = ActionSheetState(title = o.item.name, items = items),
            onDismiss = { seriesSheets().dismiss() },
        )
    }
}

internal fun VaultActivity.moveSeriesEntry(series: VaultSeries, rel: String, delta: Int) {
    val token = vt ?: run { toast(getString(R.string.vault_please_unlock)); return }
    val user = seriesUser()
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.vaultSeriesMove(user, token, series.id, rel, delta) }
            refreshSeries(series.id)
        } catch (e: Exception) {
            toast(getString(R.string.vault_series_op_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

/**
 * 拖拽松手后的整表重排:先乐观更新本地顺序,再调 `vaultSeriesReorder` 落库;
 * 失败回滚到拖拽前并提示(复用「我的合集」同款提示串,与拖拽手感一致)。
 * [newItems] 是拖拽后的系列条目顺序(文件夹条目已带子项)。
 */
internal fun VaultActivity.reorderSeriesEntries(newItems: List<OrderedVaultItem>) {
    // 选择模式下拖拽已禁用,这里再兜一层,避免误触整表重排。
    if (ui.seriesSelecting) return
    val series = ui.seriesList.firstOrNull { it.id == ui.seriesId } ?: return
    if (newItems.size != ui.seriesItems.size) return
    val previous = ui.seriesItems
    ui.seriesItems = newItems
    val paths = seriesReorderPaths(newItems.map { it.item.rel to it.item.isDir })
    val token = vt ?: run { toast(getString(R.string.vault_please_unlock)); return }
    val user = seriesUser()
    lifecycleScope.launch {
        val ok = runCatching {
            withContext(Dispatchers.IO) { client.vaultSeriesReorder(user, token, series.id, paths) }
        }.isSuccess
        ui.seriesItems = reorderOutcomeOrRollback(previous, newItems, ok)
        if (ok) {
            refreshSeries(series.id)
        } else {
            toast(getString(R.string.ui_reorder_failed))
        }
    }
}


internal fun VaultActivity.removeFromSeries(seriesId: String, name: String, rels: List<String>) {
    val token = vt ?: run { toast(getString(R.string.vault_please_unlock)); return }
    val user = seriesUser()
    val targets = rels.map { seriesRel(it) }.filter { it.isNotBlank() }
    if (targets.isEmpty()) return
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.vaultSeriesRemove(user, token, seriesId, targets) }
            toast(getString(R.string.vault_series_removed, name, targets.size))
            exitSeriesSelection()
            refreshSeries(seriesId)
        } catch (e: Exception) {
            toast(getString(R.string.vault_series_op_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

/** 系列详情里的批量移除(多选后从 SelectionBar 进来)。 */
internal fun VaultActivity.batchRemoveFromSeries(rels: List<String>) {
    if (rels.isEmpty()) return
    removeFromSeries(ui.seriesId, ui.seriesName, rels)
}

/** 进入系列多选模式:清空旧选择,禁用拖拽。 */
internal fun VaultActivity.enterSeriesSelection() {
    ui.seriesSelecting = true
    vaultSelected.clear()
    applyVaultSelectionBar()
}

/** 退出系列多选模式:恢复拖拽;不清列表,避免误触目录重载。 */
internal fun VaultActivity.exitSeriesSelection() {
    vaultSelected.clear()
    applyVaultSelectionBar()
    ui.seriesSelecting = false
}

/** 顶栏「选择 / 完成」:切换系列多选模式。 */
internal fun VaultActivity.toggleSeriesSelection() {
    if (ui.seriesSelecting) exitSeriesSelection() else enterSeriesSelection()
}

/** 批量移除前的二次确认(危险操作统一走 ConfirmSheet,不用 AppCompat AlertDialog)。 */
internal fun VaultActivity.confirmBatchRemoveFromSeries(rels: List<String>) {
    if (rels.isEmpty()) return
    seriesSheets().show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.vault_series_remove),
                subtitle = getString(R.string.vault_series_remove_confirm, rels.size),
                confirmLabel = getString(R.string.vault_series_remove),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
                onConfirm = { batchRemoveFromSeries(rels) },
            ),
            onDismiss = { seriesSheets().dismiss() },
        )
    }
}

/** 在系列里打开条目:目录就进入保险箱对应目录;文件走保险箱原有的播放 / 预览。 */
internal fun VaultActivity.openSeriesEntry(o: OrderedVaultItem) {
    if (vaultSelected.isNotEmpty()) { toggleVaultSelection(o.item.rel); return }
    val rel = seriesRel(o.item.rel)
    if (rel == "..") {
        seriesDrillUp()
        return
    }
    if (o.item.isDir) {
        // 系列里的文件夹:在系列内部下钻,不跳出系列(以前会切到保险箱目录页,看起来就是"打不开")。
        enterSeriesDir(rel)
        return
    }
    val ext = o.item.name.substringAfterLast('.', "").lowercase()
    when {
        // 系列里点图:整组系列图片一起打开,左右滑就能连续看。
        ext in FileKinds.IMAGE -> openSeriesImages(rel)
        // 视频/音频:按系列内顺序组播放队列,播完自动下一条(这就是「系列连播」)。
        ext in FileKinds.VIDEO || ext in FileKinds.AUDIO -> startSeriesPlayer(rel)
        else -> {
            val e = vaultEntries[rel] ?: VaultEntry(o.item.name, 0, 0, false, "/$rel")
            openEntry(e, rel)
        }
    }
}

/** 进入系列内的一个目录(相对保险箱根),列真实子项。 */
internal fun VaultActivity.enterSeriesDir(rel: String) {
    val token = vt ?: return
    ui.seriesDrill = rel
    ui.selection = emptySet()
    lifecycleScope.launch {
        ui.seriesItems = drillRows(token, rel)
    }
}

/**
 * 系列播放队列:按系列内顺序保留可播放条目(视频/音频),文件名为显示名。
 * 纯函数,单测钉住「顺序不变、目录与非媒体剔除、路径原样」。
 */
