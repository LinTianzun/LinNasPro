package com.linnaspro.app

import android.content.ClipData
import android.view.DragEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

/** 文件页列表的一行:存储库 或 文件/目录。 */
sealed class ListRow {
    data class Lib(val lib: Library) : ListRow()
    data class FileRow(val e: Entry) : ListRow()
}

class FileListAdapter(
    private val thumbUrlFor: (String) -> String,
    private val onOpen: (ListRow) -> Unit,
    private val onMore: (ListRow, View) -> Unit,
    private val resumeLabelFor: (String) -> String? = { null },
    /** 返回该行可拖动的 vpath(null = 不可拖);用于长按拖到文件夹。 */
    private val dragVpathFor: ((ListRow) -> String?)? = null,
    /** 拖放落到文件夹行:参数为 (被拖动 vpath, 目标文件夹 vpath)。 */
    private val onDropToFolder: ((String, String) -> Unit)? = null,
    /** 仅文件/目录行:返回 true 时显示「已在媒体库隐藏」徽标(M27 MediaHide)。 */
    private val hiddenFor: ((Entry) -> Boolean)? = null,
    /** 是否处于长按多选模式。 */
    private val selectingFor: () -> Boolean = { false },
    /** 该行是否已被选中。 */
    private val selectedFor: (ListRow) -> Boolean = { false },
    /** 长按回调:用于进入多选模式;为 null 时保留旧的拖拽行为。 */
    private val onLongPress: ((ListRow, View) -> Unit)? = null,
) : RecyclerView.Adapter<FileListAdapter.VH>() {

    private val items = mutableListOf<ListRow>()
    private var basePath: String = ""

    fun submit(rows: List<ListRow>, basePath: String = "") {
        items.clear()
        items.addAll(rows)
        this.basePath = basePath
        notifyDataSetChanged()
    }

    class VH(root: View) : RecyclerView.ViewHolder(root) {
        val icon: ImageView = root.findViewById(R.id.ficon)
        val thumb: ImageView = root.findViewById(R.id.fthumb)
        val name: TextView = root.findViewById(R.id.fname)
        val meta: TextView = root.findViewById(R.id.fmeta)
        val more: ImageButton = root.findViewById(R.id.fmore)
        val hide: ImageView = root.findViewById(R.id.fhide)
        val check: ImageView = root.findViewById(R.id.fcheck)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_file, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val row = items[position]
        val ctx = h.itemView.context
        val selecting = selectingFor()
        val checked = selecting && row is ListRow.FileRow && selectedFor(row)
        // 复位可能残留的拖放高亮背景;多选模式下选中的行高亮
        if (checked) h.itemView.background = ScreenUi.checkedRowBackground(ctx)
        else h.itemView.setBackgroundResource(R.drawable.bg_card)
        h.thumb.visibility = View.GONE
        h.hide.visibility = View.GONE
        h.check.visibility = if (selecting && row is ListRow.FileRow) View.VISIBLE else View.GONE
        h.check.alpha = if (checked) 1f else 0.35f
        h.icon.visibility = View.VISIBLE
        h.icon.imageTintList = ThemeColors.csl(ctx, R.attr.lPrimary)

        when (row) {
            is ListRow.Lib -> {
                h.icon.setImageResource(R.drawable.ic_cloud)
                h.name.text = row.lib.name
                h.meta.text = row.lib.path + if (row.lib.readOnly) "  ·  只读" else ""
                h.more.visibility = View.GONE
            }
            is ListRow.FileRow -> {
                val e = row.e
                val ext = e.name.substringAfterLast('.', "").lowercase()
                h.more.visibility = View.VISIBLE
                h.name.text = e.name
                h.hide.visibility = if (hiddenFor?.invoke(e) == true) View.VISIBLE else View.GONE
                if (e.isDir) {
                    h.icon.setImageResource(R.drawable.ic_folder)
                    h.meta.text = "文件夹"
                } else {
                    val (iconRes, tint) = when (ext) {
                        in VIDEO -> R.drawable.ic_video to R.attr.lPrimary
                        in IMAGE -> R.drawable.ic_image to R.attr.lPrimary
                        in AUDIO -> R.drawable.ic_music to R.attr.lPrimary
                        else -> R.drawable.ic_file to R.attr.lTextDim
                    }
                    h.icon.setImageResource(iconRes)
                    h.icon.imageTintList = ThemeColors.csl(ctx, tint)
                    val resume = resumeLabelFor(e.vpath ?: "")
                    h.meta.text = if (resume != null) resume
                    else fmtSize(e.size) + if (e.modTime > 0) "  ·  " + fmtDate(e.modTime) else ""

                    val fullVpath = e.vpath ?: if (basePath.isNotEmpty()) "$basePath/${e.name}" else ""
                    if ((ext in VIDEO || ext in IMAGE) && fullVpath.isNotEmpty()) {
                        h.icon.visibility = View.GONE
                        h.thumb.visibility = View.VISIBLE
                        val ph = if (ext in VIDEO) R.drawable.ic_video else R.drawable.ic_image
                        h.thumb.load(thumbUrlFor(fullVpath)) {
                            crossfade(true)
                            // 服务端抽帧期间显示类型图标,避免大片空白。
                            placeholder(ph)
                            error(ph)
                        }
                    }
                }
            }
        }
        h.itemView.setOnClickListener { onOpen(row) }
        h.more.setOnClickListener { onMore(row, it) }
        h.more.visibility = if (selecting || row !is ListRow.FileRow) View.GONE else View.VISIBLE

        if (onLongPress != null) {
            // 长按进入多选:之后单击行即勾选/取消
            h.itemView.isLongClickable = true
            h.itemView.setOnLongClickListener { v -> onLongPress.invoke(row, v); true }
        } else {
            // 兼容旧的拖拽行为:长按开始拖动(拖到文件夹行即移动)
            val dragVp = dragVpathFor?.invoke(row)
            if (!dragVp.isNullOrBlank() && onDropToFolder != null) {
                h.itemView.isLongClickable = true
                h.itemView.setOnLongClickListener { v ->
                    val data = ClipData.newPlainText(DRAG_LABEL, dragVp)
                    v.startDragAndDrop(data, View.DragShadowBuilder(v), dragVp, 0)
                    true
                }
            } else {
                h.itemView.isLongClickable = false
                h.itemView.setOnLongClickListener(null)
            }
        }

        // 文件夹行作为拖放落点
        if (row is ListRow.FileRow && row.e.isDir && onDropToFolder != null) {
            val target = row.e.vpath ?: if (basePath.isNotEmpty()) "$basePath/${row.e.name}" else ""
            val normalBg = h.itemView.background
            h.itemView.setOnDragListener { v, ev ->
                when (ev.action) {
                    DragEvent.ACTION_DRAG_STARTED ->
                        ev.clipDescription?.label == DRAG_LABEL
                    DragEvent.ACTION_DRAG_ENTERED -> {
                        v.background = ScreenUi.checkedRowBackground(ctx)
                        true
                    }
                    DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                        v.background = normalBg
                        true
                    }
                    DragEvent.ACTION_DROP -> {
                        v.background = normalBg
                        val src = ev.clipData?.getItemAt(0)?.text?.toString().orEmpty()
                        if (src.isNotBlank() && target.isNotBlank() && src != target) {
                            onDropToFolder(src, target)
                        }
                        true
                    }
                    else -> true
                }
            }
        } else {
            h.itemView.setOnDragListener(null)
        }
    }

    companion object {
        /** 拖放 ClipData 标签:只接收文件列表发起的拖动。 */
        const val DRAG_LABEL = "linnas-vpath"

        val VIDEO = setOf("mp4", "mkv", "mov", "avi", "webm", "m4v", "3gp", "ts", "m2ts", "rmvb", "flv", "wmv", "mpg", "mpeg", "vob", "ogv", "asf")
        val IMAGE = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic")
        val AUDIO = setOf("mp3", "flac", "wav", "aac", "ogg", "m4a", "wma")

        fun fmtSize(n: Long): String {
            if (n <= 0) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            var v = n.toDouble(); var i = 0
            while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
            return if (i == 0) "$n B" else String.format("%.1f %s", v, units[i])
        }

        fun fmtDate(ts: Long): String {
            val now = System.currentTimeMillis() / 1000
            val d = java.util.Date(ts * 1000)
            val fmt = if (now - ts < 7 * 86400) "MM-dd HH:mm" else "yyyy-MM-dd"
            return java.text.SimpleDateFormat(fmt, java.util.Locale.getDefault()).format(d)
        }
    }
}
