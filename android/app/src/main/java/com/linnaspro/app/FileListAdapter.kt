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

    /**
     * @param hidden 已从媒体库隐藏(M27 MediaHide)。提交时由适配器折进来,使隐藏
     *   状态参与 DiffUtil 的内容比较——否则切换隐藏后列表内容「看起来没变」,
     *   徽标会一直停在旧状态。
     */
    data class FileRow(val e: Entry, val hidden: Boolean = false) : ListRow()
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

    private var items: List<ListRow> = emptyList()
    private var basePath: String = ""

    /**
     * 提交新一屏行(AND-P-01:由 `notifyDataSetChanged()` 改为 DiffUtil 增量更新)。
     *
     * 三种情况分开处理:
     * 1. 目录没变且内容完全一致 —— 只做轻量视觉刷新,让「继续观看 · 还剩约 N 分钟」
     *    这类绑定期才知道的状态跟上,不动缩略图;
     * 2. 目录变了 —— 每行的缩略图 URL 都变了,整表重绑(等价旧行为);
     * 3. 其余 —— 交给 DiffUtil 只重绑真正变化的行。
     */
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
        dispatchDiff(old, decorated, ::listRowSameItem, ::listRowSameContent) { items = it }
    }

    /** 只重刷可见行的视觉状态(勾选、徽标、续播标签),不重新请求缩略图。 */
    fun refreshVisuals() {
        if (items.isEmpty()) return
        notifyItemRangeChanged(0, items.size, PAYLOAD_VISUALS)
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
        bind(h, items[position], full = true)
    }

    override fun onBindViewHolder(h: VH, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) bind(h, items[position], full = true)
        else bind(h, items[position], full = false)
    }

    /**
     * @param full true = 完整绑定(含缩略图请求);false = 只刷新视觉状态,
     *   保留已加载的缩略图,避免选中/取消选中时整屏图片重新请求。
     */
    private fun bind(h: VH, row: ListRow, full: Boolean) {
        val ctx = h.itemView.context
        bindChrome(h, row)
        if (full) {
            bindContent(h, row, ctx)
        } else if (row is ListRow.FileRow && !row.e.isDir) {
            // 轻量刷新也要让「继续观看」标签跟上,否则从播放器返回后标签是旧的
            h.meta.text = metaTextFor(row.e)
        }
        h.itemView.setOnClickListener { v ->
            // AND-UX-01:多选态下每次点击都在改选择集,给一次轻「滴答」;普通点击进目录/预览不加,
            // 避免连续浏览时被震动打断。
            if (selectingFor()) Haptics.selection(v)
            onOpen(row)
        }
        h.more.setOnClickListener { onMore(row, it) }
        bindLongPress(h, row)
        bindDropTarget(h, row)
    }

    /** 勾选态 / 徽标 / 更多按钮 / 行背景:与缩略图无关,轻量刷新也会走这里。 */
    private fun bindChrome(h: VH, row: ListRow) {
        val ctx = h.itemView.context
        val selecting = selectingFor()
        val checked = selecting && row is ListRow.FileRow && selectedFor(row)
        if (checked) h.itemView.background = ScreenUi.checkedRowBackground(ctx)
        else h.itemView.setBackgroundResource(R.drawable.bg_card)
        h.hide.visibility = if (row is ListRow.FileRow && row.hidden) View.VISIBLE else View.GONE
        h.check.visibility = if (selecting && row is ListRow.FileRow) View.VISIBLE else View.GONE
        h.check.alpha = if (checked) 1f else 0.35f
        h.more.visibility = if (selecting || row !is ListRow.FileRow) View.GONE else View.VISIBLE
    }

    /** 图标 / 缩略图 / 名称 / 元信息。只有完整绑定才会调用。 */
    private fun bindContent(h: VH, row: ListRow, ctx: android.content.Context) {
        h.thumb.visibility = View.GONE
        h.icon.visibility = View.VISIBLE
        h.icon.imageTintList = ThemeColors.csl(ctx, R.attr.lPrimary)
        when (row) {
            is ListRow.Lib -> {
                h.icon.setImageResource(R.drawable.ic_cloud)
                h.name.text = row.lib.name
                h.meta.text = row.lib.path + if (row.lib.readOnly) "  ·  只读" else ""
            }
            is ListRow.FileRow -> {
                val e = row.e
                h.name.text = e.name
                h.meta.text = metaTextFor(e)
                val ext = e.name.substringAfterLast('.', "").lowercase()
                if (e.isDir) {
                    h.icon.setImageResource(R.drawable.ic_folder)
                } else {
                    val (iconRes, tint) = when (ext) {
                        in VIDEO -> R.drawable.ic_video to R.attr.lPrimary
                        in IMAGE -> R.drawable.ic_image to R.attr.lPrimary
                        in AUDIO -> R.drawable.ic_music to R.attr.lPrimary
                        else -> R.drawable.ic_file to R.attr.lTextDim
                    }
                    h.icon.setImageResource(iconRes)
                    h.icon.imageTintList = ThemeColors.csl(ctx, tint)

                    val fullVpath = fullVpathFor(e)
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
    }

    /** 行右侧的文字:预览进度优先,否则「大小 · 日期」;目录为固定文案。 */
    private fun metaTextFor(e: Entry): CharSequence {
        if (e.isDir) return "文件夹"
        val resume = resumeLabelFor(e.vpath ?: "")
        if (resume != null) return resume
        return fmtSize(e.size) + if (e.modTime > 0) "  ·  " + fmtDate(e.modTime) else ""
    }

    private fun fullVpathFor(e: Entry): String =
        e.vpath ?: if (basePath.isNotEmpty()) "$basePath/${e.name}" else ""

    private fun bindLongPress(h: VH, row: ListRow) {
        if (onLongPress != null) {
            // 长按进入多选:之后单击行即勾选/取消
            h.itemView.isLongClickable = true
            h.itemView.setOnLongClickListener { v ->
                Haptics.longPress(v)
                onLongPress.invoke(row, v)
                true
            }
        } else {
            // 兼容旧的拖拽行为:长按开始拖动(拖到文件夹行即移动)
            val dragVp = dragVpathFor?.invoke(row)
            if (!dragVp.isNullOrBlank() && onDropToFolder != null) {
                h.itemView.isLongClickable = true
                h.itemView.setOnLongClickListener { v ->
                    Haptics.longPress(v)
                    val data = ClipData.newPlainText(DRAG_LABEL, dragVp)
                    v.startDragAndDrop(data, View.DragShadowBuilder(v), dragVp, 0)
                    true
                }
            } else {
                h.itemView.isLongClickable = false
                h.itemView.setOnLongClickListener(null)
            }
        }
    }

    /** 文件夹行作为拖放落点。 */
    private fun bindDropTarget(h: VH, row: ListRow) {
        if (row is ListRow.FileRow && row.e.isDir && onDropToFolder != null) {
            val target = fullVpathFor(row.e)
            // 绑定时的背景即「常态背景」(bindChrome 刚设过),拖动高亮结束后恢复它
            val normalBg = h.itemView.background
            val ctx = h.itemView.context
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

        /** DiffUtil:同一行的身份(库 / 条目),不包含隐藏徽标以免动画错位。 */
        internal fun listRowSameItem(a: ListRow, b: ListRow): Boolean = listRowKey(a) == listRowKey(b)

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