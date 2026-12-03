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
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.share.ShareIntake
import com.linnaspro.app.ui.media.MediaWatchCard
import com.linnaspro.app.ui.media.MediaWatchRow
import java.util.Locale

/**
 * v1.8.0 媒体库「文件夹模式」适配器:像文件页一样按目录浏览。
 * - 目录行:文件夹图标 + 名称,整行(满 span);
 * - 文件:网格态 1 格(方形封面 + 文件名),列表态整行(54dp 方形缩略 + 名称/大小);
 * - 根目录顶部插「继续观看」卡(与平铺模式一致)。
 *
 * AND-P-01:`notifyDataSetChanged()` 改为 DiffUtil 增量更新,进目录/翻页只重绑变化的行。
 */
class MediaFolderAdapter(
    private val thumbUrlFor: (String) -> String,
    private val onOpenFolder: (Entry) -> Unit,
    private val onOpenFile: (Entry) -> Unit,
    private val onOpenWatch: (String) -> Unit = {},
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed class Item {
        data class Watch(val rows: List<MediaWatchRow>) : Item()
        data class Header(val title: String) : Item()
        data class Dir(val entry: Entry, val count: Int) : Item()
        data class Media(val entry: Entry) : Item()
    }

    private var items: List<Item> = emptyList()

    /** 列表态:文件行改整行卡片(目录/标题/继续观看始终满行)。切换请走 [setListMode]。 */
    var listMode: Boolean = false
        private set

    /** 提交当前目录内容:继续观看(可选) + 目录在前、文件在后。 */
    fun submit(entries: List<Entry>, watch: List<MediaWatchRow> = emptyList()) {
        val dirs = entries.filter { it.isDir }
        val files = entries.filter { !it.isDir }
        val next = ArrayList<Item>(dirs.size + files.size + 4)
        if (watch.isNotEmpty()) next.add(Item.Watch(watch))
        if (dirs.isNotEmpty()) {
            next.add(Item.Header("文件夹(${dirs.size})"))
            dirs.forEach { next.add(Item.Dir(it, 0)) }
        }
        if (files.isNotEmpty()) {
            next.add(Item.Header("媒体(${files.size})"))
            files.forEach { next.add(Item.Media(it)) }
        }
        val old = items
        if (old == next) return
        dispatchDiff(old, next, ::sameItem, ::sameContent) { items = it }
    }

    /**
     * E1:切「网格 / 列表」形态。形态决定 [getItemViewType](item_media ↔ item_media_list),
     * 故调用方原先只能用 notifyDataSetChanged();这里统一走 [dispatchDiff] 且
     * areItemsTheSame 一律 false(整段移除+插入),ViewHolder 才会按新 viewType 重建。
     */
    fun setListMode(isList: Boolean) {
        if (listMode == isList) return
        listMode = isList
        val current = items
        if (current.isEmpty()) return
        dispatchDiff(current, current, { _, _ -> false }, { _, _ -> false }) { }
    }

    /** 网格 SpanSizeLookup 用:标题/目录/继续观看占满一行,媒体项仅在列表态满行。 */
    fun isFullSpan(position: Int): Boolean = when (val it = items.getOrNull(position)) {
        is Item.Watch, is Item.Header, is Item.Dir -> true
        is Item.Media -> listMode
        null -> true
    }

    class WatchVH(root: View) : RecyclerView.ViewHolder(root) {
        val compose: ComposeView = root.findViewById(R.id.media_watch_compose)
    }

    class HeaderVH(root: View) : RecyclerView.ViewHolder(root) {
        val title: TextView = root.findViewById(R.id.mgroup)
    }

    class DirVH(root: View) : RecyclerView.ViewHolder(root) {
        val icon: ImageView = root.findViewById(R.id.mfolderIcon)
        val name: TextView = root.findViewById(R.id.mfolderName)
        val meta: TextView = root.findViewById(R.id.mfolderMeta)
    }

    class ListVH(root: View) : RecyclerView.ViewHolder(root) {
        val thumb: ImageView = root.findViewById(R.id.mthumb)
        val name: TextView = root.findViewById(R.id.mname)
        val size: TextView = root.findViewById(R.id.msize)
    }

    class MediaVH(root: View) : RecyclerView.ViewHolder(root) {
        val thumb: ImageView = root.findViewById(R.id.mthumb)
        val name: TextView = root.findViewById(R.id.mname)
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is Item.Watch -> 4
        is Item.Header -> 0
        is Item.Dir -> 1
        is Item.Media -> if (listMode) 3 else 2
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            4 -> WatchVH(
                LayoutInflater.from(parent.context).inflate(R.layout.item_media_watch, parent, false)
            ).apply { compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow) }
            0 -> HeaderVH(
                LayoutInflater.from(parent.context).inflate(R.layout.item_media_header, parent, false)
            )
            1 -> DirVH(
                LayoutInflater.from(parent.context).inflate(R.layout.item_media_folder, parent, false)
            )
            3 -> ListVH(
                LayoutInflater.from(parent.context).inflate(R.layout.item_media_list, parent, false)
            )
            else -> MediaVH(
                LayoutInflater.from(parent.context).inflate(R.layout.item_media, parent, false)
            )
        }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val it = items[position]) {
            is Item.Watch -> {
                val h = holder as WatchVH
                h.compose.setContent {
                    LinNasTheme { MediaWatchCard(rows = it.rows, onOpen = { row -> onOpenWatch(row.vpath) }) }
                }
            }
            is Item.Header -> (holder as HeaderVH).title.text = it.title
            is Item.Dir -> {
                val h = holder as DirVH
                val dir = it.entry
                h.name.text = dir.name
                h.meta.text = holder.itemView.context.getString(R.string.files_folder)
                h.itemView.setOnClickListener { onOpenFolder(dir) }
            }
            is Item.Media -> {
                val e = it.entry
                val vp = e.vpath ?: return
                val ext = e.name.substringAfterLast('.', "").lowercase()
                val ph = if (ext in FileKinds.VIDEO) R.drawable.ic_video else R.drawable.ic_image
                if (holder is ListVH) {
                    holder.name.text = e.name
                    holder.size.text = listOfNotNull(
                        ext.uppercase(Locale.US).takeIf { ext.isNotBlank() },
                        e.size.takeIf { sz -> sz > 0 }?.let { sz -> ShareIntake.humanSize(sz) },
                    ).joinToString(" · ")
                    holder.thumb.load(thumbUrlFor(vp)) {
                        crossfade(true)
                        placeholder(ph)
                        error(ph)
                    }
                } else {
                    val h = holder as MediaVH
                    h.name.text = e.name
                    h.thumb.load(thumbUrlFor(vp)) {
                        crossfade(true)
                        placeholder(ph)
                        error(ph)
                    }
                }
                holder.itemView.setOnClickListener { onOpenFile(e) }
            }
        }
    }

    private companion object {
        fun sameItem(a: Item, b: Item): Boolean = when {
            a is Item.Watch && b is Item.Watch -> a.rows.firstOrNull()?.vpath == b.rows.firstOrNull()?.vpath
            a is Item.Header && b is Item.Header -> a.title == b.title
            a is Item.Dir && b is Item.Dir -> a.entry.vpath == b.entry.vpath
            a is Item.Media && b is Item.Media -> a.entry.vpath == b.entry.vpath
            else -> false
        }

        fun sameContent(a: Item, b: Item): Boolean = a == b
    }
}
