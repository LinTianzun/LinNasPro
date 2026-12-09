// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import android.content.Context
import com.linnaspro.app.ui.loadThumb
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.linnaspro.app.ui.common.SquareImageView
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * M27 合集页:按账号保存的「媒体收藏集」列表与详情。
 *
 * - 无 EXTRA_ID:合集列表(卡片网格,长按可重命名/删除,右上「新建」)。
 * - 有 EXTRA_ID:合集详情(类型切换 视频/图片/音乐 + 播放全部 + 媒体网格 + 管理条目)。
 *
 * 数据走服务端 /api/collections,按账号隔离、多设备同步;合集解析媒体时绕过
 * MediaHide(合集是显式选择)。
 */
class CollectionsActivity : AppCompatActivity() {

    private val client = LinNasProClient()

    /** null = 列表模式;非空 = 该合集详情。 */
    private var currentId: String? = null
    private var currentType = "video"
    private var collections: List<Collection> = emptyList()
    private var mediaList: List<Entry> = emptyList()
    private var currentCollection: Collection? = null
    private val sheets = SheetHost(this)

    private lateinit var titleView: TextView
    private lateinit var actionView: TextView
    private lateinit var contentFrame: FrameLayout

    /**
     * 合集详情媒体网格:媒体页整体迁 Compose 后不再共用旧媒体网格适配器,
     * 这里保留一个仅本页使用的轻量 2 列网格(方图 + 名称), 与旧视觉一致。
     */
    private inner class CollectionMediaAdapter(
        private val items: List<Entry>,
        private val onClick: (Entry) -> Unit,
    ) : RecyclerView.Adapter<CollectionMediaAdapter.Holder>() {

        inner class Holder(
            cell: LinearLayout,
            val thumb: SquareImageView,
            val name: TextView,
        ) : RecyclerView.ViewHolder(cell)

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), 0, dp(2), dp(10))
            }
            val thumb = SquareImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(ThemeColors.color(ctx, R.attr.lSurfaceHigh))
            }
            val name = TextView(ctx).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(ThemeColors.color(ctx, R.attr.lTextDim))
                setPadding(dp(3), dp(4), dp(3), 0)
            }
            cell.addView(thumb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            cell.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return Holder(cell, thumb, name)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = items[position]
            holder.name.text = entry.name
            val ext = FileKinds.extOf(entry.name)
            val ph = if (ext in FileKinds.VIDEO) R.drawable.ic_video else R.drawable.ic_image
            holder.thumb.loadThumb(client.thumbUrl(entry.vpath ?: "")) {
                // B16 #21:列表缩略图不淡入。
                placeholder(ph)
                error(ph)
            }
            holder.itemView.setOnClickListener { onClick(entry) }
        }
    }

    companion object {
        const val EXTRA_ID = "collection_id"
        fun start(ctx: Context, id: String? = null) {
            ctx.startActivity(Intent(ctx, CollectionsActivity::class.java).apply {
                if (!id.isNullOrBlank()) putExtra(EXTRA_ID, id)
            })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        currentId = intent.getStringExtra(EXTRA_ID)?.takeIf { it.isNotBlank() }
        buildRoot()
        if (currentId != null) loadDetail() else loadList()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Snack.show(msg)

    private fun buildRoot() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ThemeColors.color(this@CollectionsActivity, R.attr.lInk))
        }
        // 顶栏
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        bar.addView(
            ScreenUi.headerTextButton(this, "返回") { onBackPressedDispatcher.onBackPressed() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        titleView = ScreenUi.text(this, "合集", R.dimen.text_lg, R.attr.lText, bold = true,
            maxLines = 1, ellipsize = true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        bar.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actionView = ScreenUi.headerTextButton(this, "") { onHeaderAction() }
        bar.addView(actionView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(
            View(this).apply { setBackgroundResource(R.drawable.bg_divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { setMargins(dp(16), 0, dp(16), 0) },
        )
        contentFrame = FrameLayout(this)
        root.addView(contentFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentId != null) {
                    currentId = null
                    loadList()
                } else {
                    finish()
                }
            }
        })
    }

    private fun onHeaderAction() {
        if (currentId == null) showCreateSheet() else showManageEntries()
    }

    // ---------- 列表 ----------

    private fun loadList() {
        titleView.text = "合集"
        actionView.text = "新建"
        contentFrame.removeAllViews()
        contentFrame.addView(loadingView())
        lifecycleScope.launch {
            val cols = withContext(Dispatchers.IO) {
                runCatching { client.collectionsList() }.getOrDefault(emptyList())
            }
            withContext(Dispatchers.Main) {
                collections = cols
                contentFrame.removeAllViews()
                if (cols.isEmpty()) {
                    contentFrame.addView(ScreenUi.emptyState(this@CollectionsActivity, getString(R.string.ui_no_collections_yet),
                        getString(R.string.ui_in_files_pick_videos_images)))
                } else {
                    contentFrame.addView(buildListGrid(cols))
                }
            }
        }
    }

    private fun buildListGrid(cols: List<Collection>): View {
        val rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@CollectionsActivity, 2)
            clipToPadding = false
            setPadding(dp(12), dp(8), dp(12), dp(24))
        }
        rv.adapter = CollectionCardAdapter(cols)
        return rv
    }

    private inner class CollectionCardAdapter(private val cols: List<Collection>) :
        RecyclerView.Adapter<CollectionCardAdapter.VH>() {

        inner class VH(val card: LinearLayout, val cover: ImageView, val name: TextView, val meta: TextView) :
            RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val card = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(dp(8), dp(8), dp(8), dp(10))
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(6), dp(6), dp(6), dp(6))
                }
            }
            val cover = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundResource(R.drawable.bg_card)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(110))
            }
            val name = TextView(parent.context).apply {
                setTextColor(ThemeColors.color(parent.context, R.attr.lText))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(6), 0, 0)
            }
            val meta = TextView(parent.context).apply {
                setTextColor(ThemeColors.color(parent.context, R.attr.lTextDim))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            card.addView(cover)
            card.addView(name)
            card.addView(meta)
            return VH(card, cover, name, meta)
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val c = cols[position]
            h.name.text = c.name
            h.meta.text = "${c.entries.size} 项 · 更新于 ${fmtTs(c.updatedAt)}"
            val first = c.entries.firstOrNull { !it.isDir }?.vpath
            if (first != null) {
                h.cover.scaleType = ImageView.ScaleType.CENTER_CROP
                h.cover.loadThumb(client.thumbUrl(first)) {
                    error(R.drawable.ic_folder)
                    placeholder(R.drawable.ic_folder)
                }
                h.cover.imageTintList = null
            } else {
                h.cover.scaleType = ImageView.ScaleType.CENTER
                h.cover.setImageResource(R.drawable.ic_folder)
                h.cover.imageTintList = ThemeColors.csl(this@CollectionsActivity, R.attr.lPrimary)
            }
            h.card.setOnClickListener { openDetail(c.id) }
            h.card.setOnLongClickListener { v -> Haptics.longPress(v); showCollectionActions(c); true }
        }

        override fun getItemCount() = cols.size
    }

    private fun openDetail(id: String) {
        currentId = id
        loadDetail()
    }

    private fun showCollectionActions(c: Collection) {
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = c.name,
                    subtitle = "${c.entries.size} 项",
                    items = listOf(
                        ActionItem("重命名", iconRes = R.drawable.ic_folder_add) { showRenameSheet(c) },
                        ActionItem(
                            getString(R.string.ui_delete_collection),
                            destructive = true,
                            iconRes = R.drawable.ic_trash_bin,
                        ) { confirmDelete(c) },
                        ActionItem("取消") { sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun showCreateSheet() {
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(R.string.ui_new_collection),
                    hint = getString(R.string.ui_collection_name),
                    emptyError = "请输入名称",
                    confirmLabel = "创建",
                    cancelLabel = "取消",
                    onConfirm = { name -> doCreate(name) },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun doCreate(name: String) {
        sheets.dismiss()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { client.collectionCreate(name) }.getOrNull() }
            withContext(Dispatchers.Main) {
                if (ok != null) { toast("已创建「$name」"); loadList() } else toast(getString(R.string.ui_creation_failed))
            }
        }
    }

    private fun showRenameSheet(c: Collection) {
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(R.string.ui_rename_collection),
                    subtitle = c.name,
                    hint = getString(R.string.ui_collection_name),
                    initial = c.name,
                    emptyError = "请输入名称",
                    confirmLabel = "保存",
                    cancelLabel = "取消",
                    onConfirm = { name -> doRename(name, c) },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun doRename(name: String, c: Collection) {
        sheets.dismiss()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionRename(c.id, name) }.isSuccess
            }
            withContext(Dispatchers.Main) {
                toast(if (ok) getString(R.string.ui_renamed) else getString(R.string.ui_rename_failed))
                loadList()
            }
        }
    }

    private fun confirmDelete(c: Collection) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = "删除「${c.name}」?",
                    subtitle = getString(R.string.ui_only_the_collection_itself_is),
                    confirmLabel = "删除",
                    cancelLabel = "取消",
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) { runCatching { client.collectionDelete(c.id) }.isSuccess }
                            withContext(Dispatchers.Main) {
                                toast(if (ok) "已删除" else getString(R.string.ui_delete_failed))
                                loadList()
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    // ---------- 详情 ----------

    private fun loadDetail() {
        val id = currentId ?: return
        actionView.text = "管理"
        contentFrame.removeAllViews()
        contentFrame.addView(loadingView())
        lifecycleScope.launch {
            val cols = withContext(Dispatchers.IO) { runCatching { client.collectionsList() }.getOrDefault(emptyList()) }
            val col = cols.firstOrNull { it.id == id }
            val media = if (col != null) withContext(Dispatchers.IO) {
                runCatching { client.collectionMedia(id, currentType, 0, 500) }.getOrDefault(emptyList())
            } else emptyList()
            withContext(Dispatchers.Main) {
                if (col == null) { toast(getString(R.string.ui_collection_not_found)); currentId = null; loadList(); return@withContext }
                currentCollection = col
                mediaList = media
                titleView.text = col.name
                contentFrame.removeAllViews()
                contentFrame.addView(buildDetail(col, media))
            }
        }
    }

    private fun buildDetail(col: Collection, media: List<Entry>): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // 类型切换 + 播放全部
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        head.addView(buildTypeBar(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val playAll = ScreenUi.headerTextButton(this, getString(R.string.ui_play_all)) { playAll() }
        head.addView(playAll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        wrap.addView(head)

        val count = TextView(this).apply {
            text = "共 ${media.size} 个${typeLabel(currentType)}"
            setTextColor(ThemeColors.color(this@CollectionsActivity, R.attr.lTextDim))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(14), 0, dp(14), dp(4))
        }
        wrap.addView(count)

        if (media.isEmpty()) {
            wrap.addView(ScreenUi.emptyState(this, "暂无${typeLabel(currentType)}",
                "在文件里把${typeLabel(currentType)}加入这个合集,或切换其它类型看看"))
        } else {
            val rv = RecyclerView(this).apply {
                layoutManager = GridLayoutManager(this@CollectionsActivity, 2)
                clipToPadding = false
                setPadding(dp(8), dp(4), dp(8), dp(24))
            }
            rv.adapter = CollectionMediaAdapter(media) { entry -> openEntry(entry) }
            wrap.addView(rv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        return wrap
    }

    private fun buildTypeBar(): View {
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(ThemeColors.color(this@CollectionsActivity, R.attr.lSurfaceHigh))
            }
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val options = listOf("视频" to "video", "图片" to "image", "音乐" to "audio")
        val cells = mutableListOf<TextView>()
        fun paint() {
            cells.forEachIndexed { i, tv ->
                val on = options[i].second == currentType
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    if (on) setColor(ThemeColors.color(this@CollectionsActivity, R.attr.lPrimary))
                }
                tv.setTextColor(ThemeColors.color(this@CollectionsActivity, if (on) R.attr.lOnPrimary else R.attr.lTextDim))
                tv.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        options.forEachIndexed { i, (label, key) ->
            val tv = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), 0, dp(4), 0)
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                    if (i > 0) marginStart = dp(4)
                }
                setOnClickListener {
                    if (currentType != key) { currentType = key; loadDetail() }
                }
            }
            cells.add(tv)
            track.addView(tv)
        }
        paint()
        return track
    }

    private fun showManageEntries() {
        val col = currentCollection ?: return
        sheets.show {
            ListSheet(
                state = ListSheetState(
                    title = "${col.name} · 条目",
                    subtitle = "${col.entries.size} 项",
                    rows = col.entries.map { e ->
                        ListSheetRow(
                            title = e.name,
                            subtitle = if (e.isDir) "文件夹" else "文件",
                            iconRes = if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                            onClick = { removeEntry(col, e) },
                        )
                    },
                    emptyText = getString(R.string.ui_the_collection_is_empty_in),
                    closeLabel = getString(R.string.ui_done),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun removeEntry(col: Collection, e: CollectionEntry) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionRemoveEntries(col.id, listOf(e.vpath)) }.isSuccess
            }
            if (!ok) {
                toast(getString(R.string.ui_remove_failed))
                return@launch
            }
            toast("已移除「${e.name}」")
            loadDetail()
            // 连续移除:重新拉一次合集,用最新条目把面板接着打开
            val cols = withContext(Dispatchers.IO) { runCatching { client.collectionsList() }.getOrDefault(emptyList()) }
            val fresh = cols.firstOrNull { it.id == col.id }
            if (fresh != null) {
                currentCollection = fresh
                showManageEntries()
            }
        }
    }

    // ---------- 播放 ----------

    private fun openEntry(e: Entry) {
        val vp = e.vpath ?: return
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val transcode = setOf("avi", "rmvb", "rm", "flv", "wmv", "mpg", "mpeg", "vob", "asf", "ogv")
        val (pl, idx) = buildPlaylist(vp)
        when {
            ext in transcode -> startPlayer(client.streamUrl(vp), e.name, vp, null, pl, idx)
            ext in FileKinds.IMAGE -> {
                val imgs = mediaList.filter {
                    !it.isDir && it.name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE
                }.ifEmpty { listOf(e) }
                val vpaths = ArrayList<String>()
                val names = ArrayList<String>()
                val urls = ArrayList<String>()
                var start = 0
                imgs.forEachIndexed { i, en ->
                    val ivp = en.vpath ?: ""
                    vpaths.add(ivp); names.add(en.name); urls.add(client.rawUrl(ivp))
                    if (ivp == vp) start = i
                }
                ImageActivity.start(this, vpaths, names, urls, start)
            }
            else -> lifecycleScope.launch {
                val local = withContext(Dispatchers.IO) {
                    OfflineStore.localFile(this@CollectionsActivity, vp, touch = true)
                }
                val sub = withContext(Dispatchers.IO) { findSubtitle(vp) }
                val url = local?.let { "file://" + it.absolutePath } ?: client.rawUrl(vp)
                startPlayer(url, e.name, vp, sub, pl, idx)
            }
        }
    }

    private fun findSubtitle(vpath: String): String? {
        val tracks = try { client.subtitles(vpath) } catch (_: Exception) { return null }
        if (tracks.isEmpty()) return null
        val pick = tracks.firstOrNull { it.lang.startsWith("zh") } ?: tracks.first()
        return client.absoluteUrl(pick.url)
    }

    private fun playAll() {
        val first = mediaList.firstOrNull { e ->
            val x = e.name.substringAfterLast('.', "").lowercase()
            x in FileKinds.VIDEO || x in FileKinds.AUDIO
        }
        if (first == null) { toast(getString(R.string.ui_no_playable_files_of_the)); return }
        openEntry(first)
    }

    private fun buildPlaylist(currentVp: String): Pair<String, Int> {
        val playable = mediaList.filter { e ->
            val x = e.name.substringAfterLast('.', "").lowercase()
            x in FileKinds.VIDEO || x in FileKinds.AUDIO
        }
        val vps = playable.map { it.vpath ?: "" }
        val idx = vps.indexOf(currentVp)
        if (idx < 0 || playable.size < 2) return "[]" to -1
        val arr = StringBuilder("[")
        for (i in playable.indices) {
            if (i > 0) arr.append(',')
            arr.append("{\"name\":\"").append(jsonEscape(playable[i].name))
                .append("\",\"vpath\":\"").append(jsonEscape(vps[i])).append("\"}")
        }
        arr.append(']')
        return arr.toString() to idx
    }

    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun startPlayer(url: String, title: String, vpath: String, subtitle: String?,
                            playlist: String, playIndex: Int) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            // 已有播放页(例如正在画中画)时复用同一个实例:清掉其上方的页面并走 onNewIntent,
            // 否则 singleTop 会新建第二个播放器,旧的小窗会一直挂着。
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PlayerActivity.EXTRA_URL, url)
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_VPATH, vpath)
            subtitle?.let { putExtra(PlayerActivity.EXTRA_SUB, it) }
            putExtra(PlayerActivity.EXTRA_PLAYLIST, playlist)
            putExtra(PlayerActivity.EXTRA_PLAY_INDEX, playIndex)
        })
    }

    // ---------- 杂项 ----------

    private fun loadingView(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(40), 0, 0)
        addView(ScreenUi.text(this@CollectionsActivity, "加载中…", R.dimen.text_sm, R.attr.lTextDim).apply {
            gravity = Gravity.CENTER
        })
    }

    private fun typeLabel(t: String) = when (t) {
        "image" -> "图片"
        "audio" -> "音乐"
        else -> "视频"
    }

    private fun fmtTs(ms: Long): String {
        if (ms <= 0) return "-"
        val now = System.currentTimeMillis()
        val d = java.util.Date(ms)
        val fmt = if (now - ms < 7L * 86400_000) "MM-dd HH:mm" else "yyyy-MM-dd"
        return java.text.SimpleDateFormat(fmt, java.util.Locale.getDefault()).format(d)
    }
}
