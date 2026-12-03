package com.linnaspro.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.linnaspro.app.share.ShareIntake
import java.util.Locale
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.media.MediaWatchCard
import com.linnaspro.app.ui.media.MediaWatchRow

/**
 * 媒体库网格卡片。
 *
 * v1.8.0 起支持「按文件夹分组」:分组标题占满一行(spanSize=2),其下为该文件夹的媒体卡片。
 * - [submit] 平铺列表; - [submitGrouped] 带分组标题。
 *
 * AND-P-01:`notifyDataSetChanged()` 改为 DiffUtil 增量更新,静默同步只重绑变化的卡片。
 */
class MediaGridAdapter(
    private val thumbUrlFor: (String) -> String,
    private val onOpen: (Entry) -> Unit,
    private val onOpenWatch: (String) -> Unit = {},
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed class Item {
        data class Header(val title: String, val count: Int = 0) : Item()
        data class Media(val entry: Entry) : Item()
        /** 媒体页顶部的「继续观看」卡(占满一行,左侧无分组标题)。 */
        data class Watch(val rows: List<MediaWatchRow>) : Item()
    }

    private var items: List<Item> = emptyList()

    /** v6.1:平铺模式的列表形态(一行一条,方形缩略 + 名称)。切换请走 [setListMode]。 */
    var listMode: Boolean = false
        private set

    fun submit(rows: List<Entry>) {
        submitItems(rows.map { Item.Media(it) })
    }

    /** 平铺模式:顶部「继续观看」卡 + 媒体网格(没有续播条目时等同于 [submit])。 */
    fun submitWithWatch(watch: List<MediaWatchRow>, rows: List<Entry>) {
        val next = ArrayList<Item>(rows.size + 1)
        if (watch.isNotEmpty()) next.add(Item.Watch(watch))
        rows.mapTo(next) { Item.Media(it) }
        submitItems(next)
    }

    /** groups: (文件夹标题, 该文件夹下的媒体列表)。 */
    fun submitGrouped(groups: List<Pair<String, List<Entry>>>) {
        val next = ArrayList<Item>()
        groups.forEach { (title, list) ->
            if (list.isEmpty()) return@forEach
            next.add(Item.Header(title, list.size))
            list.forEach { next.add(Item.Media(it)) }
        }
        submitItems(next)
    }

    /** 平铺模式:顶部「继续观看」卡 + 按月份分组(每组一个标题,占满整行)的媒体网格。 */
    fun submitWithWatchGroups(watch: List<MediaWatchRow>, groups: List<Pair<String, List<Entry>>>) {
        val next = ArrayList<Item>()
        if (watch.isNotEmpty()) next.add(Item.Watch(watch))
        groups.forEach { (title, list) ->
            if (list.isEmpty()) return@forEach
            next.add(Item.Header(title, list.size))
            list.forEach { next.add(Item.Media(it)) }
        }
        submitItems(next)
    }

    private fun submitItems(next: List<Item>) {
        val old = items
        if (old == next) return
        dispatchDiff(old, next, ::sameItem, ::sameContent) { items = it }
    }

    /**
     * E1:切「网格 / 列表」形态。
     *
     * 形态决定 [getItemViewType](行布局 item_media ↔ item_media_list),所以调用方原先只能用
     * notifyDataSetChanged() 整表刷。这里统一走 [dispatchDiff]:areItemsTheSame 一律返回
     * false → DiffUtil 产出「整段移除 + 整段插入」,ViewHolder 会按新 viewType 重建
     * (onCreateViewHolder 重跑,布局才对),同时保留 DiffUtil 的动画与滚动锚点语义。
     */
    fun setListMode(isList: Boolean) {
        if (listMode == isList) return
        listMode = isList
        val current = items
        if (current.isEmpty()) return
        dispatchDiff(current, current, { _, _ -> false }, { _, _ -> false }) { }
    }

    fun isHeader(position: Int): Boolean = items.getOrNull(position) is Item.Header

    /** 需要占满整行的条目(分组标题 / 继续观看卡)。 */
    fun isFullSpan(position: Int): Boolean =
        items.getOrNull(position).let { it is Item.Header || it is Item.Watch }

    class WatchVH(root: View) : RecyclerView.ViewHolder(root) {
        val compose: ComposeView = root.findViewById(R.id.media_watch_compose)
    }

    class HeaderVH(root: View) : RecyclerView.ViewHolder(root) {
        val title: TextView = root.findViewById(R.id.mgroup)
        val count: TextView = root.findViewById(R.id.mgcount)
    }

    class ListVH(root: View) : RecyclerView.ViewHolder(root) {
        val thumb: ImageView = root.findViewById(R.id.mthumb)
        val name: TextView = root.findViewById(R.id.mname)
        val size: TextView = root.findViewById(R.id.msize)
    }

    class VH(root: View) : RecyclerView.ViewHolder(root) {
        val thumb: ImageView = root.findViewById(R.id.mthumb)
        val name: TextView = root.findViewById(R.id.mname)
    }

    override fun getItemViewType(position: Int): Int = when (items.getOrNull(position)) {
        is Item.Header -> 0
        is Item.Watch -> 2
        else -> if (listMode) 3 else 1
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder = when (viewType) {
        0 -> HeaderVH(LayoutInflater.from(parent.context).inflate(R.layout.item_media_header, parent, false))
        2 -> WatchVH(LayoutInflater.from(parent.context).inflate(R.layout.item_media_watch, parent, false))
            .apply { compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow) }
        3 -> ListVH(LayoutInflater.from(parent.context).inflate(R.layout.item_media_list, parent, false))
        else -> VH(LayoutInflater.from(parent.context).inflate(R.layout.item_media, parent, false))
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val it = items[position]) {
            is Item.Header -> {
                val h = holder as HeaderVH
                h.title.text = it.title
                h.count.text = if (it.count > 0) {
                    h.count.context.getString(R.string.media_group_count, it.count)
                } else ""
            }
            is Item.Watch -> {
                val h = holder as WatchVH
                h.compose.setContent {
                    LinNasTheme {
                        MediaWatchCard(rows = it.rows, onOpen = { row -> onOpenWatch(row.vpath) })
                    }
                }
            }
            is Item.Media -> if (holder is ListVH) {
                val e = it.entry
                holder.name.text = e.name
                val ext = e.name.substringAfterLast('.', "").lowercase()
                holder.size.text = listOfNotNull(
                    ext.uppercase(Locale.US).takeIf { ext.isNotBlank() },
                    it.entry.size.takeIf { sz -> sz > 0 }?.let { sz -> ShareIntake.humanSize(sz) },
                ).joinToString(" · ")
                val vp = e.vpath ?: return
                val ph = if (ext in FileKinds.VIDEO) R.drawable.ic_video else R.drawable.ic_image
                holder.thumb.load(thumbUrlFor(vp)) {
                    crossfade(true)
                    placeholder(ph)
                    error(ph)
                }
                holder.itemView.setOnClickListener { onOpen(e) }
            } else {
                val h = holder as VH
                val e = it.entry
                h.name.text = e.name
                val vp = e.vpath ?: return
                val ext = e.name.substringAfterLast('.', "").lowercase()
                val ph = if (ext in FileKinds.VIDEO) R.drawable.ic_video else R.drawable.ic_image
                h.thumb.load(thumbUrlFor(vp)) {
                    crossfade(true)
                    placeholder(ph)
                    error(ph)
                }
                h.itemView.setOnClickListener { onOpen(e) }
            }
        }
    }

    private companion object {
        fun sameItem(a: Item, b: Item): Boolean = when {
            a is Item.Header && b is Item.Header -> a.title == b.title
            a is Item.Watch && b is Item.Watch -> a.rows.firstOrNull()?.vpath == b.rows.firstOrNull()?.vpath
            a is Item.Media && b is Item.Media -> a.entry.vpath == b.entry.vpath
            else -> false
        }

        fun sameContent(a: Item, b: Item): Boolean = a == b
    }
}