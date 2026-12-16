package com.linnaspro.app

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

/**
 * 保险箱「我的系列」的业务逻辑(从 [VaultActivity] 拆出的独立文件)。
 *
 * 和 Web 端同一套语义:系列按账号保存(所以请求带 `X-Series-User`),条目是保险箱相对路径,
 * 顺序由用户决定(整表重排),封面 = 系列里第一张图片/视频,可被用户选的纯色覆盖。
 */

/** 调色板名(与 Web 端 SERIES_COLORS 一致,服务端只当字符串存)。 */
internal val SERIES_COLORS = listOf("primary", "mint", "amber", "rose", "violet", "sky", "slate")

// ---------- 视图切换 ----------

/** 顶栏「我的系列」:目录页 → 系列列表;系列列表/详情 → 回目录。 */
internal fun VaultActivity.toggleSeriesView() {
    when (ui.seriesMode) {
        0 -> goSeriesList()
        else -> goVaultRoot()
    }
}

internal fun VaultActivity.goVaultRoot() {
    ui.seriesMode = 0
    ui.seriesDrill = ""
    ui.seriesSelecting = false
    ui.selection = emptySet()
    exitVaultSelection()
    loadList()
}

internal fun VaultActivity.goSeriesList() {
    ui.seriesMode = 1
    ui.seriesId = ""
    ui.seriesName = ""
    ui.seriesDrill = ""
    ui.seriesSelecting = false
    ui.selection = emptySet()
    ui.seriesItems = emptyList()
    applyVaultSelectionBar()
    loadSeries()
}

/** 系列接口归属的账号:多用户模式下用当前登录名,单用户模式用固定占位。 */
internal fun VaultActivity.seriesUser(): String =
    ServerConfig.sessionUser.ifBlank { "default" }

/**
 * 合并到系列末尾:已有条目保持原顺序,新条目追加在后面,重复的只留一份。
 * 和服务端 `vault_series.go` 的 merge 语义一致,单测可脱离 Android 直接验证。
 */
internal fun mergeSeriesPaths(existing: List<String>, adding: List<String>): List<String> =
    (existing + adding).map { seriesRel(it) }.filter { it.isNotBlank() }.distinct()

// ---------- 顺序展开 / 拖拽重排(纯函数,便于 JVM 单测) ----------

/** 系列条目展开计划:一个系列条目(文件夹或文件)一行;文件夹条目带上它展开出来的子项(相对路径)。 */
internal data class SeriesEntryPlan(val rel: String, val isDir: Boolean, val childRels: List<String>)

/**
 * 把「已按 Order 排好的系列条目」展开成有序计划(纯函数)。
 * 文件夹条目展开成它的子项 → 顺序即「先文件夹 A 的文件,再文件夹 B 的,依次」;非文件夹条目没有子项。
 * 单测钉住这个口径,展厅示顺序改动前先看它。
 */
internal fun planSeriesEntries(
    entries: List<Pair<String, Boolean>>,
    childrenOf: (String) -> List<String> = { emptyList() },
): List<SeriesEntryPlan> =
    entries.map { (rel, isDir) ->
        SeriesEntryPlan(rel = rel, isDir = isDir, childRels = if (isDir) childrenOf(rel) else emptyList())
    }

/** 系列详情 / 播放队列递归展开的最大层数(系列根条目算第 1 层)。 */
internal const val SERIES_MAX_DEPTH = 5

/** 递归展开后的一行:文件/目录 + 它的子项(≤[SERIES_MAX_DEPTH] 层)。 */
internal data class SeriesRowPlan(
    val rel: String,
    val isDir: Boolean,
    val children: List<SeriesRowPlan> = emptyList(),
)

/**
 * 递归展开计划(纯函数):目录按 [childrenOf] 逐层展开,到 [maxDepth] 层停止。
 * 与只展开一层的 [planSeriesEntries] 并存——老的递归单测还钉着那个口径。
 */
internal fun planSeriesRows(
    entries: List<Pair<String, Boolean>>,
    childrenOf: (String) -> List<Pair<String, Boolean>> = { emptyList() },
    depth: Int = 1,
    maxDepth: Int = SERIES_MAX_DEPTH,
): List<SeriesRowPlan> = entries.map { (rel, isDir) ->
    SeriesRowPlan(
        rel = rel,
        isDir = isDir,
        children = if (isDir && depth < maxDepth) {
            planSeriesRows(childrenOf(rel), childrenOf, depth + 1, maxDepth)
        } else {
            emptyList()
        },
    )
}

/** 把一项从 from 移到 to(纯函数);越界或原地不动原样返回。 */
internal fun <T> moveEntry(list: List<T>, from: Int, to: Int): List<T> {
    if (from == to || from !in list.indices || to !in list.indices) return list
    val out = list.toMutableList()
    out.add(to, out.removeAt(from))
    return out
}

/**
 * 拖拽后的系列条目顺序 → 服务端 reorder 的 paths(纯函数)。
 * 目录条目保留结尾 `/`(服务端靠它区分文件夹),文件条目不加;都补前导 `/`。
 */
internal fun seriesReorderPaths(entries: List<Pair<String, Boolean>>): List<String> =
    entries.map { (rel, isDir) -> "/" + seriesRel(rel).trimEnd('/') + if (isDir) "/" else "" }

/** 落库结果收敛:成功后用新顺序,失败回滚到拖拽前(纯函数,配合 toast 提示)。 */
internal fun <T> reorderOutcomeOrRollback(previous: List<T>, optimistic: List<T>, success: Boolean): List<T> =
    if (success) optimistic else previous

// ---------- 数据加载 ----------

internal fun VaultActivity.loadSeries(after: (List<VaultSeries>) -> Unit = {}) {
    val token = vt ?: return
    val user = seriesUser()
    lifecycleScope.launch {
        val list = try {
            withContext(Dispatchers.IO) { client.vaultSeriesList(user, token) }
        } catch (e: Exception) {
            toast(getString(R.string.vault_series_load_failed, e.message ?: ""))
            emptyList()
        }
        ui.seriesLoaded = true
        ui.seriesList = decorateSeries(token, list)
        after(list)
    }
}

/**
 * 给每个系列算出封面:取系列里第一张「图片/视频」的保险箱缩略图。
 * 不看 isDir 标记——服务端对不存在的条目不会给类型,按扩展名判断已经足够,
 * 目的只是让封面尽量有意义,猜错最多是不显示封面图。
 */
internal fun VaultActivity.decorateSeries(token: String, list: List<VaultSeries>): List<VaultSeriesItem> = list.map { s ->
    val coverPath = s.paths.firstOrNull { p ->
        val ext = p.substringAfterLast('.', "").lowercase()
        ext in FileKinds.VIDEO || ext in FileKinds.IMAGE
    }
    VaultSeriesItem(
        id = s.id,
        name = s.name,
        count = s.paths.size,
        coverUrl = coverPath?.let { client.vaultThumbUrl(token, it) },
        color = s.color,
    )
}

/** 打开系列:按系列里的顺序把条目映射成保险箱路径,已不存在/已删的条目只是从视图里省掉。 */
internal fun VaultActivity.openSeries(s: VaultSeriesItem) {
    val token = vt ?: return
    val user = seriesUser()
    ui.seriesSelecting = false
    ui.selection = emptySet()
    applyVaultSelectionBar()
    ui.seriesMode = 2
    ui.seriesId = s.id
    ui.seriesName = s.name
    lifecycleScope.launch {
        val all = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(user, token) } }
            .getOrDefault(emptyList())
            .firstOrNull { it.id == s.id }
        if (all == null) {
            toast(getString(R.string.vault_series_load_failed, ""))
            goSeriesList()
            return@launch
        }
        ui.seriesName = all.name
        ui.seriesDrill = ""
        ui.seriesItems = buildSeriesRows(token, all)
    }
}

/**
 * 系列条目 → 行。
 *
 * `isDir` 只由路径结尾的 `/` 判定:系列里存的是「相对保险箱根的路径」,不依赖列目录结果。
 * 以前只列根目录再按路径匹配,大库里子目录中的路径根本不在根清单里,于是文件夹被当成文件、
 * 点开一片空白——这就是「Android 保险箱里看不了系列里的文件」的根因。
 */
private suspend fun VaultActivity.buildSeriesRows(token: String, s: VaultSeries): List<OrderedVaultItem> {
    val byPath = enrichEntries(token, s.paths)
    val entries = s.paths.map { p ->
        val rel = seriesRel(p)
        rel to seriesRowIsDir(p, byPath[rel]?.isDir)
    }
    // 逐层列目录(≤ SERIES_MAX_DEPTH 层),每个目录只列一次,缓存后交给纯函数递归展开。
    val childCache = HashMap<String, List<VaultEntry>>()
    prefetchSeriesChildren(token, entries, 1, SERIES_MAX_DEPTH, childCache)
    val entryByRel = HashMap<String, VaultEntry>(byPath)
    childCache.values.forEach { list ->
        list.forEach { e -> entryByRel[seriesRel(e.path.ifBlank { e.name })] = e }
    }
    val plans = planSeriesRows(entries, childrenOf = { rel ->
        childCache[rel].orEmpty().map { seriesRel(it.path.ifBlank { it.name }) to it.isDir }
    })
    val total = plans.size
    return plans.mapIndexed { idx, plan ->
        OrderedVaultItem(
            item = seriesRowItem(token, plan.rel, plan.isDir, entryByRel[plan.rel]),
            order = idx + 1,
            canUp = idx > 0,
            canDown = idx < total - 1,
            moveUp = { moveSeriesEntry(s, s.paths[idx], -1) },
            moveDown = { moveSeriesEntry(s, s.paths[idx], 1) },
            draggable = true,
            children = plan.children.map { seriesChildRow(token, it, entryByRel) },
        )
    }
}

/** 预取目录树:每个目录只列一次,失败按空处理(不影响其它分支)。 */
private suspend fun VaultActivity.prefetchSeriesChildren(
    token: String,
    entries: List<Pair<String, Boolean>>,
    depth: Int,
    maxDepth: Int,
    cache: MutableMap<String, List<VaultEntry>>,
) {
    if (depth >= maxDepth) return
    for ((rel, isDir) in entries) {
        if (!isDir) continue
        val kids = listSeriesChildren(token, rel)
        if (kids.isEmpty()) continue
        cache[rel] = kids
        prefetchSeriesChildren(
            token,
            kids.map { seriesRel(it.path.ifBlank { it.name }) to it.isDir },
            depth + 1,
            maxDepth,
            cache,
        )
    }
}

/** 系列行 → VaultItem:名字/大小/缩略图尽量取自真实条目,取不到就按路径兜底。 */
private fun VaultActivity.seriesRowItem(token: String, rel: String, isDir: Boolean, e: VaultEntry?): VaultItem =
    VaultItem(
        rel = rel,
        name = e?.name ?: rel.substringAfterLast('/'),
        meta = if (isDir) "" else e?.let { FileFormat.size(it.size) } ?: "",
        isDir = isDir,
        thumbUrl = if (isDir) null else e?.let { thumbFor(token, rel, it) },
    )

/** 递归把子项计划转成行(缩进、不可拖拽、无上移/下移)。 */
private fun VaultActivity.seriesChildRow(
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
private suspend fun VaultActivity.listSeriesChildren(token: String, rel: String): List<VaultEntry> =
    runCatching { withContext(Dispatchers.IO) { client.vaultList(token, rel) } }.getOrDefault(emptyList())

/**
 * 系列行是不是目录:paths 里目录一律以 `/` 结尾(Web 端 `vaultSeriesPick` 同口径),
 * 服务器查到的真实条目再兜一层底。纯函数,便于单测钉住口径。
 */
internal fun seriesRowIsDir(path: String, entryIsDir: Boolean? = null): Boolean =
    path.endsWith("/") || entryIsDir == true

/** 按路径的父目录批量取真实条目(大小 / 缩略图 / 真实 isDir),每个目录只列一次。 */
private suspend fun VaultActivity.enrichEntries(token: String, paths: List<String>): Map<String, VaultEntry> {
    val dirs = paths.map { vaultParentPath(seriesRel(it)) }.distinct()
    val out = HashMap<String, VaultEntry>()
    for (d in dirs) {
        val list = runCatching { withContext(Dispatchers.IO) { client.vaultList(token, d) } }
            .getOrDefault(emptyList())
        for (e in list) out[seriesRel(e.path.ifBlank { e.name })] = e
    }
    return out
}

private fun VaultActivity.thumbFor(token: String, rel: String, e: VaultEntry): String? {
    val ext = e.name.substringAfterLast('.', "").lowercase()
    return if (ext in FileKinds.VIDEO || ext in FileKinds.IMAGE) client.vaultThumbUrl(token, rel) else null
}

/** 系列内某个目录的行列表:第一行是「..」返回上级。 */
private suspend fun VaultActivity.drillRows(token: String, dir: String): List<OrderedVaultItem> {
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

private fun VaultActivity.orderedRow(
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

/** 重新取当前系列(from 为 null 用缓存列表里的同名项),让详情列表跟上服务端顺序。 */
private fun VaultActivity.refreshSeries(seriesId: String) {
    val token = vt ?: return
    lifecycleScope.launch {
        val list = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(seriesUser(), token) } }
            .getOrDefault(emptyList())
        ui.seriesList = decorateSeries(token, list)
        val s = list.firstOrNull { it.id == seriesId } ?: run { goSeriesList(); return@launch }
        if (ui.seriesDrill.isNotBlank()) {
            ui.seriesItems = drillRows(token, ui.seriesDrill)
        } else {
            ui.seriesItems = buildSeriesRows(token, s)
        }
    }
}

// ---------- 新建 / 改名 / 删除 ----------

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
                            toast(getString(R.string.vault_series_op_failed, e.message ?: ""))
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
                            toast(getString(R.string.vault_series_op_failed, e.message ?: ""))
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
                            toast(getString(R.string.vault_series_op_failed, e.message ?: ""))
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
            toast(getString(R.string.vault_series_op_failed, e.message ?: ""))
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
                                        toast(getString(R.string.vault_series_op_failed, e.message ?: ""))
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

private fun VaultActivity.addToSeries(s: VaultSeries, rels: List<String>) {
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
            toast(getString(R.string.vault_series_op_failed, e.message ?: ""))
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

private fun VaultActivity.seriesDirEntries(token: String, rel: String, depth: Int): List<String> {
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
            toast(getString(R.string.vault_series_op_failed, e.message ?: ""))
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
            toast(getString(R.string.vault_series_op_failed, e.message ?: ""))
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
internal fun seriesQueueOf(items: List<VaultItem>): List<Pair<String, String>> =
    items.filter { !it.isDir }
        .filter {
            val x = it.name.substringAfterLast('.', "").lowercase()
            x in FileKinds.VIDEO || x in FileKinds.AUDIO
        }
        .map { it.rel to it.name }

/**
 * 递归收集可播放项(纯函数):目录用 [childrenOf] 展开(≤[maxDepth] 层),文件夹自身不入队;
 * 只保留视频/音频,顺序即「先 A 的文件、再 B 的,逐层」。
 */
internal fun seriesQueueFlat(
    entries: List<Triple<String, String, Boolean>>,
    childrenOf: (String) -> List<Triple<String, String, Boolean>> = { emptyList() },
    depth: Int = 1,
    maxDepth: Int = SERIES_MAX_DEPTH,
): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    for ((rel, name, isDir) in entries) {
        if (isDir) {
            if (depth < maxDepth) out += seriesQueueFlat(childrenOf(rel), childrenOf, depth + 1, maxDepth)
        } else {
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext in FileKinds.VIDEO || ext in FileKinds.AUDIO) out += rel to name
        }
    }
    return out
}

/** 系列播放队列(递归列目录版):≤ SERIES_MAX_DEPTH 层,文件夹自身不入队;列目录失败降级为只取根条目。 */
internal suspend fun VaultActivity.seriesQueueDeep(token: String): List<Pair<String, String>> {
    val roots = ui.seriesItems.map { Triple(it.item.rel, it.item.name, it.item.isDir) }
    val cache = HashMap<String, List<Triple<String, String, Boolean>>>()
    prefetchQueueChildren(token, roots, 1, cache)
    return seriesQueueFlat(roots, childrenOf = { rel -> cache[rel].orEmpty() })
}

private suspend fun VaultActivity.prefetchQueueChildren(
    token: String,
    entries: List<Triple<String, String, Boolean>>,
    depth: Int,
    cache: MutableMap<String, List<Triple<String, String, Boolean>>>,
) {
    if (depth >= SERIES_MAX_DEPTH) return
    for ((rel, _, isDir) in entries) {
        if (!isDir) continue
        val kids = runCatching { withContext(Dispatchers.IO) { client.vaultList(token, rel) } }
            .getOrDefault(emptyList())
        if (kids.isEmpty()) continue
        val triples = kids.map { Triple(seriesRel(it.path.ifBlank { it.name }), it.name, it.isDir) }
        cache[rel] = triples
        prefetchQueueChildren(token, triples, depth + 1, cache)
    }
}

/** 系列内跳到任意一层(面包屑用);空串回系列根。 */
internal fun VaultActivity.seriesDrillTo(dir: String) {
    val token = vt ?: return
    ui.seriesDrill = dir
    ui.selection = emptySet()
    lifecycleScope.launch {
        ui.seriesItems = if (dir.isBlank()) {
            val all = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(seriesUser(), token) } }
                .getOrDefault(emptyList()).firstOrNull { it.id == ui.seriesId }
            if (all == null) emptyList() else buildSeriesRows(token, all)
        } else {
            drillRows(token, dir)
        }
    }
}

/** 系列内返回上一级;到系列根就恢复系列条目列表。 */
internal fun VaultActivity.seriesDrillUp() {
    val cur = ui.seriesDrill
    if (cur.isBlank()) return
    // 与浏览一致:`lib:<id>` 库根再上一级是系列根(""),不能停在 lib:<id> 原地打转。
    val parent = vaultParentPath(cur)
    if (parent.isBlank()) {
        ui.seriesDrill = ""
        val token = vt ?: return
        lifecycleScope.launch {
            val all = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(seriesUser(), token) } }
                .getOrDefault(emptyList()).firstOrNull { it.id == ui.seriesId } ?: return@launch
            ui.seriesItems = buildSeriesRows(token, all)
        }
    } else {
        enterSeriesDir(parent)
    }
}

/**
 * 系列详情顶部的「播放全部」:按系列内顺序取第一条可播放音视频,
 * 交给与单点一样的 [startSeriesPlayer](同一套递归连播队列)。
 */
internal fun VaultActivity.playAllInSeries() {
    val token = vt ?: return
    lifecycleScope.launch {
        val queue = seriesQueueDeep(token)
        val first = queue.firstOrNull()
        if (first == null) {
            toast(getString(R.string.vault_series_no_playable))
            return@launch
        }
        startSeriesPlayer(first.first)
    }
}

/** 系列详情顶部的「添加内容」:回到保险箱根目录,按既有「批量操作 → 加入系列」流程选文件。 */
internal fun VaultActivity.beginSeriesAddContent() {
    if (vt == null) { toast(getString(R.string.vault_please_unlock)); return }
    goVaultRoot()
    toast(getString(R.string.vault_series_add_content_hint))
}

/**
 * `VaultActivity.sheets` 是页面私有字段(SheetMigrationTest 守住 `private val`),
 * 系列代码借这里的窄口子拿到同一个弹层宿主,显示/关闭照旧走 `sheets.show { … }` / `sheets.dismiss()`。
 */
internal fun VaultActivity.seriesSheets(): com.linnaspro.app.ui.sheet.SheetHost = seriesSheetHost()
