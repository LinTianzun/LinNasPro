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
internal val SERIES_COLORS = listOf("primary", "mint", "amber", "rose", "violet", "sky", "slate")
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

internal suspend fun VaultActivity.prefetchQueueChildren(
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
