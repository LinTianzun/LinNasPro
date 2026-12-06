package com.linnaspro.app.ui.favcol

import com.linnaspro.app.CollectionEntry
import com.linnaspro.app.Entry

/**
 * 合集的「播放全部 / 选集」范围。
 *
 * 合集里既能直接放文件,也常放**文件夹**(合集根层条目是目录,目录里的视频不在
 * 条目列表里)。所以选集必须把「根层文件」与「打开合集时展开出来的媒体」合并:
 * - 去重键用 vpath(同一文件既在根层又被展开时只留一条);
 * - 只保留可播放的(调用方传入 `playable` 判定,通常是 FileKinds.VIDEO/AUDIO);
 * - 按 vpath 自然序排序,播放器的上一集/下一集才稳定、与文件夹里的顺序一致。
 */
internal fun collectionPlayables(
    entries: List<CollectionEntry>,
    media: List<Entry>,
    playable: (String) -> Boolean,
): List<CollectionEntry> {
    val out = LinkedHashMap<String, CollectionEntry>()
    entries.forEach { e ->
        if (!e.isDir && e.vpath.isNotEmpty() && playable(e.name)) out[e.vpath] = e
    }
    media.forEach { m ->
        val vp = m.vpath.orEmpty()
        if (vp.isNotEmpty() && vp !in out && playable(m.name)) {
            out[vp] = CollectionEntry(vp, m.name, false, 0)
        }
    }
    return out.values.sortedBy { it.vpath.lowercase() }
}

/** 选集下标:当前播放项在 [collectionPlayables] 里的位置;小于 2 条时视为没有选集。 */
internal fun collectionPlayIndex(items: List<CollectionEntry>, currentVpath: String): Int {
    if (items.size < 2) return -1
    return items.indexOfFirst { it.vpath == currentVpath }
}