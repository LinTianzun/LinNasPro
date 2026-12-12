package com.linnaspro.app.ui.collections

/**
 * 合集条目拖拽排序的纯逻辑(无 Compose / Android 依赖,便于 JVM 单测)。
 *
 * 三件事:
 * - [moveItem]:把一项从 from 移到 to;
 * - [targetIndexAtPointer]:按指针位置(由拖动位移累积得到)在可见项里求落点索引;
 * - [entryOrderForMediaOrder]:把「拖动后的媒体文件顺序」映射回「合集条目顺序」,
 *   文件条目按自身位置、目录条目取其下第一个媒体文件的位置(与 Web 端 rankEntries 同义)。
 */

/** 视口内一个可见项的位置与尺寸(对应 LazyListState / LazyGridState 的 visibleItemsInfo)。 */
data class VisibleBox(
    val index: Int,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

/** 合集条目的最小投影:只关心 vpath 与是否目录。 */
data class EntryRef(val vpath: String, val isDir: Boolean)

/**
 * 把 [list] 中 [from] 位置的一项移到 [to] 位置;越界或原地不动时原样返回。
 * 与 Web 端 comboOrder.moveItem 语义一致。
 */
fun <T> moveItem(list: List<T>, from: Int, to: Int): List<T> {
    if (from == to || from < 0 || to < 0 || from >= list.size || to >= list.size) return list
    val out = list.toMutableList()
    val item = out.removeAt(from)
    out.add(to, item)
    return out
}

/**
 * 取所有可见项里「中心点离指针最近」的那一项索引;可见项为空时返回 [fallback]。
 * 指针坐标是视口坐标(拖动起始点 + 累计位移),两列网格也能正确落到左 / 右列。
 */
fun targetIndexAtPointer(visible: List<VisibleBox>, pointerX: Float, pointerY: Float, fallback: Int): Int {
    if (visible.isEmpty()) return fallback
    var best = fallback
    var bestDist = Float.MAX_VALUE
    for (box in visible) {
        val cx = box.x + box.width / 2f
        val cy = box.y + box.height / 2f
        val dx = cx - pointerX
        val dy = cy - pointerY
        val dist = dx * dx + dy * dy
        if (dist < bestDist) {
            bestDist = dist
            best = box.index
        }
    }
    return best
}

/**
 * 把「媒体文件的新顺序」映射成「合集条目的新顺序」:
 * - 文件条目:取其自身在 [mediaOrder] 里的位置;
 * - 目录条目:取其下第一个媒体文件的位置(按目录前缀匹配);
 * - 媒体顺序里没出现的条目:排到末尾,并保持原有相对顺序。
 */
fun entryOrderForMediaOrder(entries: List<EntryRef>, mediaOrder: List<String>): List<String> {
    val posOf = HashMap<String, Int>(mediaOrder.size)
    mediaOrder.forEachIndexed { i, p -> if (!posOf.containsKey(p)) posOf[p] = i }
    fun anchor(e: EntryRef): Int {
        if (!e.isDir) return posOf[e.vpath] ?: Int.MAX_VALUE
        val dir = e.vpath.trimEnd('/')
        var best = Int.MAX_VALUE
        for ((i, p) in mediaOrder.withIndex()) {
            if (p == dir || p.startsWith("$dir/")) {
                if (i < best) best = i
            }
        }
        return best
    }
    return entries
        .mapIndexed { idx, e -> Triple(e.vpath, anchor(e), idx) }
        .sortedWith(compareBy({ it.second }, { it.third }))
        .map { it.first }
}
