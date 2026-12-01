package com.linnaspro.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

/** 文件页的「网格」视图(卡片式),复用 item_media 布局。 */
class FileGridAdapter(
    private val thumbUrlFor: (String) -> String,
    private val onOpen: (ListRow) -> Unit,
    private val onMore: (ListRow, View) -> Unit,
    /** 仅文件/目录行:返回 true 时显示「已在媒体库隐藏」徽标(M27 MediaHide)。 */
    private val hiddenFor: ((Entry) -> Boolean)? = null,
    private val selectingFor: () -> Boolean = { false },
    private val selectedFor: (ListRow) -> Boolean = { false },
    private val onLongPress: ((ListRow, View) -> Unit)? = null,
) : RecyclerView.Adapter<FileGridAdapter.VH>() {

    private var items: List<ListRow> = emptyList()
    private var basePath: String = ""

    /** 提交新一屏(AND-P-01:DiffUtil 增量更新,不再整表 `notifyDataSetChanged()`)。 */
    fun submit(rows: List<ListRow>, basePath: String = "") {
        val decorated = decorateListRows(rows, hiddenFor)
        val old = items
        val pathChanged = basePath != this.basePath
        this.basePath = basePath
        if (pathChanged) {
            items = decorated
            notifyDataSetChanged()
            return
        }
        if (old == decorated) {
            if (old.isNotEmpty()) notifyItemRangeChanged(0, old.size, PAYLOAD_VISUALS)
            return
        }
        dispatchDiff(old, decorated, FileListAdapter::listRowSameItem, ::listRowSameContent) {
            items = it
        }
    }

    /** 只重刷可见行的勾选 / 徽标状态,不重新请求缩略图。 */
    fun refreshVisuals() {
        if (items.isEmpty()) return
        notifyItemRangeChanged(0, items.size, PAYLOAD_VISUALS)
    }

    class VH(root: View) : RecyclerView.ViewHolder(root) {
        val thumb: ImageView = root.findViewById(R.id.mthumb)
        val name: TextView = root.findViewById(R.id.mname)
        val hide: ImageView = root.findViewById(R.id.mhide)
        val check: ImageView = root.findViewById(R.id.mcheck)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_media, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        bind(h, items[position], full = true)
    }

    override fun onBindViewHolder(h: VH, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) bind(h, items[position], full = true)
        else bind(h, items[position], full = false)
    }

    private fun bind(h: VH, row: ListRow, full: Boolean) {
        val ctx = h.itemView.context
        val selecting = selectingFor()
        val checked = selecting && row is ListRow.FileRow && selectedFor(row)
        h.hide.visibility = if (row is ListRow.FileRow && row.hidden) View.VISIBLE else View.GONE
        h.check.visibility = if (selecting && row is ListRow.FileRow) View.VISIBLE else View.GONE
        h.check.alpha = if (checked) 1f else 0.35f
        if (full) bindContent(h, row, ctx)
        h.itemView.setOnClickListener { v ->
            // AND-UX-01:多选态下的勾选/取消给一次轻「滴答」(与列表视图一致)
            if (selectingFor()) Haptics.selection(v)
            onOpen(row)
        }
        if (onLongPress != null) {
            h.itemView.setOnLongClickListener { v ->
                Haptics.longPress(v)
                onLongPress.invoke(row, v)
                true
            }
        } else {
            h.itemView.setOnLongClickListener { v ->
                Haptics.longPress(v)
                onMore(row, v)
                true
            }
        }
    }

    private fun bindContent(h: VH, row: ListRow, ctx: android.content.Context) {
        h.thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        h.thumb.imageTintList = null
        when (row) {
            is ListRow.Lib -> {
                h.name.text = row.lib.name
                h.thumb.setImageResource(R.drawable.ic_cloud)
                h.thumb.scaleType = ImageView.ScaleType.CENTER
                h.thumb.imageTintList = ThemeColors.csl(ctx, R.attr.lPrimary)
                h.thumb.setBackgroundColor(ThemeColors.color(ctx, R.attr.lSurfaceHigh))
            }
            is ListRow.FileRow -> {
                val e = row.e
                h.name.text = e.name
                val ext = e.name.substringAfterLast('.', "").lowercase()
                val fullVpath = e.vpath ?: if (basePath.isNotEmpty()) "$basePath/${e.name}" else ""
                if (!e.isDir && (ext in FileListAdapter.VIDEO || ext in FileListAdapter.IMAGE) && fullVpath.isNotEmpty()) {
                    val ph = if (ext in FileListAdapter.VIDEO) R.drawable.ic_video else R.drawable.ic_image
                    h.thumb.load(thumbUrlFor(fullVpath)) {
                        crossfade(true)
                        placeholder(ph)
                        error(ph)
                    }
                } else {
                    val (icon, tint) = when {
                        e.isDir -> R.drawable.ic_folder to R.attr.lPrimary
                        ext in FileListAdapter.VIDEO -> R.drawable.ic_video to R.attr.lPrimary
                        ext in FileListAdapter.IMAGE -> R.drawable.ic_image to R.attr.lPrimary
                        ext in FileListAdapter.AUDIO -> R.drawable.ic_music to R.attr.lPrimary
                        else -> R.drawable.ic_file to R.attr.lTextDim
                    }
                    h.thumb.scaleType = ImageView.ScaleType.CENTER
                    h.thumb.setBackgroundColor(ThemeColors.color(ctx, R.attr.lSurfaceHigh))
                    h.thumb.setImageResource(icon)
                    h.thumb.imageTintList = ThemeColors.csl(ctx, tint)
                }
            }
        }
    }
}