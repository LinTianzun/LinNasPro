package com.linnaspro.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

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
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed class Item {
        data class Header(val title: String, val count: Int = 0) : Item()
        data class Media(val entry: Entry) : Item()
    }

    private var items: List<Item> = emptyList()

    fun submit(rows: List<Entry>) {
        submitItems(rows.map { Item.Media(it) })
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

    private fun submitItems(next: List<Item>) {
        val old = items
        if (old == next) return
        dispatchDiff(old, next, ::sameItem, ::sameContent) { items = it }
    }

    fun isHeader(position: Int): Boolean = items.getOrNull(position) is Item.Header

    class HeaderVH(root: View) : RecyclerView.ViewHolder(root) {
        val title: TextView = root.findViewById(R.id.mgroup)
        val count: TextView = root.findViewById(R.id.mgcount)
    }

    class VH(root: View) : RecyclerView.ViewHolder(root) {
        val thumb: ImageView = root.findViewById(R.id.mthumb)
        val name: TextView = root.findViewById(R.id.mname)

        init {
            // 方形缩略区:卡片宽度固定后把封面高度设为同宽(设计稿 1:1),避免长图/视频封面留白。
            root.addOnLayoutChangeListener { v, _, _, right, _, _, _, _, _ ->
                val w = right - v.paddingLeft - v.paddingRight
                if (w > 0 && thumb.layoutParams.height != w) {
                    thumb.layoutParams = thumb.layoutParams.apply { height = w }
                }
            }
        }
    }

    override fun getItemViewType(position: Int): Int = if (isHeader(position)) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        if (viewType == 0) {
            HeaderVH(LayoutInflater.from(parent.context).inflate(R.layout.item_media_header, parent, false))
        } else {
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_media, parent, false))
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
            is Item.Media -> {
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
            a is Item.Media && b is Item.Media -> a.entry.vpath == b.entry.vpath
            else -> false
        }

        fun sameContent(a: Item, b: Item): Boolean = a == b
    }
}