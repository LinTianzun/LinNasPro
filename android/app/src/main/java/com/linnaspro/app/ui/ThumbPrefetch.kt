package com.linnaspro.app.ui

import android.content.Context
import coil.imageLoader
import coil.request.ImageRequest
import com.linnaspro.app.Entry
import com.linnaspro.app.FileKinds

/**
 * 文件页缩略图预热（task-30）。
 *
 * 目的：首次进入目录后，把前若干个**图片**项的缩略图提前拉进 Coil 缓存，
 * 滚动到它们时直接命中，避免边滚边等。只挑可出缩略图的图片项，去重且保序。
 *
 * [prefetchCandidates] 是纯函数（可单测）；[prefetchImage] 才真正入队 Coil。
 */
fun prefetchCandidates(items: List<Entry>, max: Int = 12): List<Entry> {
    if (max <= 0) return emptyList()
    val seen = HashSet<String>()
    val out = ArrayList<Entry>(minOf(max, items.size))
    for (e in items) {
        if (e.isDir) continue
        if (FileKinds.extOf(e.name) !in FileKinds.IMAGE) continue
        // 去重键优先用虚拟路径；缺失时退回文件名（同目录下文件名唯一）。
        val key = e.vpath ?: e.name
        if (!seen.add(key)) continue
        out.add(e)
        if (out.size >= max) break
    }
    return out
}

/**
 * 以 96dp 的解码尺寸向 Coil 预取一张缩略图。失败静默（网络/解码问题不该影响浏览）。
 * 用应用级单例 ImageLoader（[coil.imageLoader]），与列表里的 [com.linnaspro.app.ui.loadThumb] 同源缓存。
 */
fun prefetchImage(context: Context, url: String, dpSize: Int = 96) {
    if (url.isBlank()) return
    val px = (dpSize * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
    val request = ImageRequest.Builder(context)
        .data(url)
        .size(px, px)
        .crossfade(false)
        .build()
    runCatching { context.imageLoader.enqueue(request) }
}
