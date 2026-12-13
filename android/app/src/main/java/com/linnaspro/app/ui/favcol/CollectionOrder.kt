package com.linnaspro.app.ui.favcol

import com.linnaspro.app.CollectionEntry
import com.linnaspro.app.Entry
import com.linnaspro.app.ui.collections.naturalCompare

/**
 * 合集详情的排序 / 封面兜底 / 拖拽落库翻译(纯逻辑,无 Compose / Android 依赖,便于 JVM 单测)。
 *
 * 目标对齐 Web 端 `comboOrder.ts` 的 rankEntries / sortGrouped:
 * - 文件夹条目在前,每个文件夹条目下紧跟它内部的媒体文件(按 vpath 前缀按自然序);
 * - 未归入任何文件夹的根文件排在文件夹之后;
 * - colMedia 里其余没被任何条目覆盖的文件兜底追加在最后,保持自然序。
 */

/** 上传封面统一落到该目录(与 Web `coverUpload.ts` 一致:每个库下 `合集封面/`)。用转义避免源码硬编码中文。 */
internal const val FAVCOL_COVER_DIR = "\u5408\u96c6\u5c01\u9762"

/**
 * 详情列表的一行投影。`depth` 0 = 顶层条目 / 兜底文件,1 = 文件夹内部文件;
 * `ownerVpath` 记录这一行属于哪个顶层条目(文件夹头与它的内部文件同值),拖拽按块整体移动。
 * 兜底文件 `ownerVpath` 为空串,不参与拖拽落库。
 */
data class CollectionRowNode(
    val vpath: String,
    val name: String,
    val isDir: Boolean,
    val depth: Int,
    val ownerVpath: String,
    val addedAt: Long = 0L,
)

private fun norm(vpath: String): String = vpath.trimEnd('/')

/** [vpath] 是否在 [dirVpath] 目录之下(严格子孙,不含目录自身)。 */
private fun isUnder(vpath: String, dirVpath: String): Boolean {
    val dir = norm(dirVpath)
    val p = norm(vpath)
    return p != dir && p.startsWith("$dir/")
}

private fun nodeOf(e: CollectionEntry, depth: Int, owner: String) =
    CollectionRowNode(e.vpath, e.name, e.isDir, depth, owner, e.addedAt)

private fun nodeOfMedia(m: Entry, depth: Int, owner: String) =
    CollectionRowNode(m.vpath ?: m.name, m.name, false, depth, owner)

/**
 * 按 Web 端语义把 [entries] + [media] 展开成显示顺序。
 * [match] 供搜索过滤(空查询时恒 true),过滤不影响分组结构:文件夹名命中则列出其全部内部文件。
 */
fun collectionDisplayOrder(
    entries: List<CollectionEntry>,
    media: List<Entry>,
    match: (String) -> Boolean = { true },
): List<CollectionRowNode> {
    // 媒体按 vpath 去重,保持首次出现顺序(调用方已 LinkedHashMap 去重,这里再兜一层)。
    val mediaByVpath = LinkedHashMap<String, Entry>()
    for (m in media) {
        val vp = m.vpath
        if (!vp.isNullOrEmpty() && !mediaByVpath.containsKey(vp)) mediaByVpath[vp] = m
    }

    val folders = entries.filter { it.isDir }.distinctBy { norm(it.vpath) }
    val rootFiles = entries.filter { !it.isDir }

    val out = ArrayList<CollectionRowNode>()
    val usedMedia = HashSet<String>()

    // 1) 文件夹条目 + 紧跟其内部文件。
    for (folder in folders) {
        val children = mediaByVpath.values
            .filter { isUnder(it.vpath ?: "", folder.vpath) }
            .sortedWith { a, b -> naturalCompare(a.vpath ?: a.name, b.vpath ?: b.name) }
        val folderHit = match(folder.name)
        val visibleChildren = if (folderHit) children else children.filter { match(it.name) }
        if (!folderHit && visibleChildren.isEmpty()) continue
        out += nodeOf(folder, depth = 0, owner = folder.vpath)
        for (child in visibleChildren) {
            usedMedia += norm(child.vpath ?: child.name)
            out += nodeOfMedia(child, depth = 1, owner = folder.vpath)
        }
    }

    // 2) 未归入文件夹的根文件条目。
    for (file in rootFiles) {
        if (!match(file.name)) continue
        out += nodeOf(file, depth = 0, owner = file.vpath)
    }

    // 3) colMedia 里其余文件兜底追加(排除已作条目出现 / 已被文件夹收录的),自然序。
    val entryKeys = entries.map { norm(it.vpath) }.toHashSet()
    val leftovers = mediaByVpath.values
        .filter { m ->
            val vp = m.vpath ?: return@filter false
            val key = norm(vp)
            key !in entryKeys && key !in usedMedia && match(m.name)
        }
        .sortedWith { a, b -> naturalCompare(a.vpath ?: a.name, b.vpath ?: b.name) }
    for (m in leftovers) {
        out += nodeOfMedia(m, depth = 0, owner = "")
    }

    return out
}

/**
 * 把显示行切成「拖拽块」:文件夹头 + 其内部文件为一个块、根文件各自一块、
 * 兜底文件合并成一个不可拖拽的块。这样拖动文件夹时内部文件跟着一起走。
 */
data class CollectionBlock(
    val ownerVpath: String,
    val isDir: Boolean,
    val reorderable: Boolean,
    val header: CollectionRowNode?,
    val children: List<CollectionRowNode>,
)

fun collectionBlocks(nodes: List<CollectionRowNode>): List<CollectionBlock> {
    val out = ArrayList<CollectionBlock>()
    var i = 0
    while (i < nodes.size) {
        val n = nodes[i]
        when {
            n.ownerVpath.isEmpty() -> {
                val group = ArrayList<CollectionRowNode>()
                while (i < nodes.size && nodes[i].ownerVpath.isEmpty()) {
                    group += nodes[i]; i++
                }
                out += CollectionBlock("", false, false, null, group)
            }
            n.isDir -> {
                val children = ArrayList<CollectionRowNode>()
                val header = n
                i++
                while (i < nodes.size && nodes[i].depth > 0 &&
                    norm(nodes[i].ownerVpath) == norm(header.ownerVpath)
                ) {
                    children += nodes[i]; i++
                }
                out += CollectionBlock(header.ownerVpath, true, true, header, children)
            }
            else -> {
                out += CollectionBlock(n.ownerVpath, false, true, n, emptyList())
                i++
            }
        }
    }
    return out
}

/**
 * 把「拖拽后的块顺序」翻译成合集条目 vpath 列表(供 collectionReorder)。
 * 只取可拖拽块(对应真实条目);未出现在块里的条目按原顺序追加到末尾,避免丢条目。
 */
fun entryOrderFromBlocks(blocks: List<CollectionBlock>, entries: List<CollectionEntry>): List<String> {
    val known = entries.map { norm(it.vpath) }.toHashSet()
    val out = ArrayList<String>()
    val seen = HashSet<String>()
    for (b in blocks) {
        if (!b.reorderable) continue
        val key = norm(b.ownerVpath)
        if (key.isNotEmpty() && key in known && seen.add(key)) out += b.ownerVpath
    }
    for (e in entries) {
        if (seen.add(norm(e.vpath))) out += e.vpath
    }
    return out
}

/**
 * 按 [vpaths] 顺序重排 [entries];不在列表里的条目按原顺序补到末尾,保证不丢。
 * 用于拖拽落库前的乐观更新(只影响组内手动序,展示时仍按「文件夹优先」重新分组)。
 */
fun reorderedEntries(entries: List<CollectionEntry>, vpaths: List<String>): List<CollectionEntry> {
    val byKey = entries.associateBy { norm(it.vpath) }
    val out = ArrayList<CollectionEntry>(entries.size)
    val seen = HashSet<String>()
    for (vp in vpaths) {
        val key = norm(vp)
        val e = byKey[key] ?: continue
        if (seen.add(key)) out += e
    }
    for (e in entries) {
        if (seen.add(norm(e.vpath))) out += e
    }
    return out
}

/**
 * 合集封面兜底优先级:服务端 `cover` 非空直接用 → 首个非目录且是图片/视频的条目 vpath → null(用图标占位)。
 */
fun collectionCoverVpath(
    cover: String,
    entries: List<CollectionEntry>,
    isMedia: (String) -> Boolean,
): String? {
    if (cover.isNotBlank()) return cover
    return entries.firstOrNull { !it.isDir && it.vpath.isNotBlank() && isMedia(it.name) }?.vpath
}

/** 收藏夹卡片封面兜底:首个非目录、是图片/视频的条目 vpath,没有则 null。 */
fun folderCoverVpath(entries: List<CollectionEntry>, isMedia: (String) -> Boolean): String? =
    entries.firstOrNull { !it.isDir && it.vpath.isNotBlank() && isMedia(it.name) }?.vpath
