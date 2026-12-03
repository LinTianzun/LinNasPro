package com.linnaspro.app.ui.tabs

import android.view.View
import android.widget.TextView
import androidx.compose.ui.platform.ComposeView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButtonToggleGroup
import com.linnaspro.app.Entry
import com.linnaspro.app.ImageActivity
import com.linnaspro.app.MediaFolderAdapter
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.media.MediaHeaderBar
import com.linnaspro.app.ui.media.MediaLibRow
import com.linnaspro.app.ui.media.MediaHeaderState
import com.linnaspro.app.ui.media.offlineMediaCount
import com.linnaspro.app.MediaGridAdapter
import com.linnaspro.app.OfflineStore
import com.linnaspro.app.R
import com.linnaspro.app.domain.MediaFolderState
import com.linnaspro.app.domain.MediaMonthGrouping
import com.linnaspro.app.domain.MediaMonthKey
import com.linnaspro.app.FileKinds
import com.linnaspro.app.PlaybackRecent
import com.linnaspro.app.media
import com.linnaspro.app.playbackRecent
import com.linnaspro.app.ui.media.MediaWatchRow
import com.linnaspro.app.rawUrl
import com.linnaspro.app.streamUrl
import com.linnaspro.app.thumbUrl

/**
 * Phase A3b:媒体 Tab 的视图绑定、数据加载与交互。
 *
 * 从 MainActivity 原样搬出(行为 1:1),只把跨 Tab 能力改为走 [TabHost]:
 * HTTP 客户端、协程作用域、播放器入口、播放列表推导、字幕查找。
 *
 * 目录推导与路径栈仍在纯状态类 [MediaFolderState](Phase A2b,有 JVM 单测),
 * 本类只负责"状态 → 视图"这一段。
 */
class MediaTabController(
    private val host: TabHost,
) {

    private lateinit var grid: RecyclerView
    private lateinit var empty: View
    private lateinit var pathText: TextView
    private lateinit var flatManager: GridLayoutManager
    private lateinit var adapter: MediaGridAdapter
    private lateinit var folderAdapter: MediaFolderAdapter
    private lateinit var folderManager: GridLayoutManager

    /** flat=全部平铺 / folder=文件夹浏览 */
    var mode: String = "flat"
        private set

    /** video / image / audio */
    var type: String = "video"
        private set

    /** 当前媒体列表(P2:播放列表来源) */
    var allEntries: List<Entry> = emptyList()
        private set

    /** P6:媒体头部 Compose 状态的桥接(类型/模式/路径/离线计数)。 */
    private val header = MediaHeaderState()

    private val folder = MediaFolderState()

    /** 绑定视图与交互。替代原 onCreate 里的媒体段落(:276-325)。 */
    fun bind(root: View) {
        grid = root.findViewById(R.id.mediaGrid)
        empty = root.findViewById(R.id.mediaEmpty)
        pathText = root.findViewById(R.id.mediaPath)

        adapter = MediaGridAdapter(
            { vp -> host.repo.thumbUrl(vp) },
            ::openEntry,
            onOpenWatch = { vp ->
                openEntry(Entry(vp.substringAfterLast('/'), false, 0L, 0L, vpath = vp))
            },
        )
        folderAdapter = MediaFolderAdapter(
            { vp -> host.repo.thumbUrl(vp) },
            ::openFolder,
            ::openEntry,
            onOpenWatch = { vp ->
                openEntry(Entry(vp.substringAfterLast('/'), false, 0L, 0L, vpath = vp))
            },
        )
        flatManager = GridLayoutManager(host.context, 3).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    // 必须在返回前按「当前」spanCount 收敛:改 spanCount 后若不收敛/不清缓存,
                    // GridLayoutManager 会按旧缓存要 3 个 span 而抛 IllegalArgumentException。
                    val span = flatManager.spanCount
                    return if (adapter.isFullSpan(position)) span else 1
                }
            }
        }
        folderManager = GridLayoutManager(host.context, 3).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    val span = folderManager.spanCount
                    return if (folderAdapter.isFullSpan(position)) span else 1
                }
            }
        }
        grid.layoutManager = flatManager
        grid.adapter = adapter

        // P6:旧 XML 分段按钮保留视图但隐藏,头部改由 Compose 渲染(MediaHeader.kt)。
        root.findViewById<View>(R.id.mediaToggle)?.visibility = View.GONE
        root.findViewById<View>(R.id.mediaModeToggle)?.visibility = View.GONE

        root.findViewById<ComposeView>(R.id.media_header_compose).setContent {
            LinNasTheme {
                MediaHeaderBar(
                    state = header,
                    onType = { next ->
                        if (next == type) return@MediaHeaderBar
                        type = next
                        header.type = next
                        // 切成图片/音乐/视频后目录树完全不同,留在旧目录会显示空白,
                        // 所以类型切换时回到文件夹模式的根目录(平铺模式本来就无路径)。
                        folder.resetPath()
                        header.path = ""
                        load(type)
                        probeLibs()
                        // 换类型后回到顶部:否则继承旧滚动位置,顶部「继续观看」卡看起来像消失。
                        grid.scrollToPosition(0)
                    },
                    onMode = { next ->
                        if (next == mode) return@MediaHeaderBar
                        mode = next
                        header.mode = next
                        if (mode == "flat") {
                            folder.resetPath()
                            header.path = ""
                            grid.layoutManager = flatManager
                            grid.adapter = adapter
                            setSpan(flatManager, if (header.viewMode == "list") 1 else 3)
                            adapter.listMode = header.viewMode == "list"
                            load(type)
                            grid.scrollToPosition(0)
                        } else {
                            header.lib = ""
                            grid.layoutManager = folderManager
                            grid.adapter = folderAdapter
                            setSpan(folderManager, if (header.viewMode == "list") 1 else 3)
                            folderAdapter.listMode = header.viewMode == "list"
                            folderAdapter.notifyDataSetChanged()
                            if (folder.entries.isEmpty()) load(type) else renderFolder()
                            grid.scrollToPosition(0)
                        }
                    },
                    onLib = { id ->
                        if (id == header.lib) return@MediaHeaderBar
                        header.lib = id
                        folder.resetPath()
                        header.path = ""
                        // 换库等于换数据集:必须绕过 60s 缓存。
                        load(type, force = true)
                        grid.scrollToPosition(0)
                    },
                    onViewMode = { next ->
                        if (next == header.viewMode) return@MediaHeaderBar
                        header.viewMode = next
                        val isList = next == "list"
                        adapter.listMode = isList
                        folderAdapter.listMode = isList
                        setSpan(flatManager, if (isList) 1 else 3)
                        setSpan(folderManager, if (isList) 1 else 3)
                        adapter.notifyDataSetChanged()
                        folderAdapter.notifyDataSetChanged()
                    },
                    onOpenOffline = { host.selectTab(3) },
                )
            }
        }
    }

    /** 进入媒体 Tab 时加载(替代原 setupBottomNav 的 `Tab.Media -> loadMedia(mediaType)`)。 */
    fun onTabSelected() {
        loadLibs()
        load(type)
        header.offlineCount = offlineMediaCount(OfflineStore.all(host.context))
    }

    private var loadSeq = 0
    /** 各类型最近一次加载结果:在视频 / 图片 / 音频之间来回切换时先复用,避免每次全量重拉。 */
    private val cached = HashMap<String, List<Entry>>()
    private val cachedAt = HashMap<String, Long>()
    /** v6 #3:库 chips 是否已拉取过(每个媒体 Tab 实例只拉一次)。 */
    private var libsLoaded = false

    private companion object {
        const val CACHE_MS = 60_000L
        /** 单次拉取条数:300 比 100 减少请求次数,首屏仍然很快。 */
        const val PAGE_SIZE = 300
        const val MAX_ENTRIES = 1200
    }

    /** 缓存键:类型 + 当前媒体库(chips 换库后不能复用其他库的结果)。 */
    private fun cacheKey(t: String): String = if (header.lib.isEmpty()) t else "$t|${header.lib}"

    /** 拉取媒体库列表喂给 chips;失败静默(只剩「全部」)。 */
    private fun loadLibs() {
        if (libsLoaded) return
        libsLoaded = true
        host.launch {
            val libs = runCatching { host.repo.libs() }.getOrDefault(emptyList())
            header.libs = libs.map { MediaLibRow(it.id, it.name) }
            probeLibs()
        }
    }

    /**
     * 逐库探空(每库只取 1 条):当前类型下没有任何条目的库在 chips 里置灰。
     * 服务端只有全局 kind 计数、没有「每库每类型」统计,故用探空近似,请求数 = 库数。
     */
    private fun probeLibs() {
        val ids = header.libs.map { it.id }
        if (ids.isEmpty()) return
        val t = type
        host.launch {
            val empty = mutableSetOf<String>()
            for (id in ids) {
                val got = runCatching { host.repo.media(t, 0, 1, id) }.getOrDefault(emptyList())
                if (got.isEmpty()) empty += id
            }
            if (t == type) header.libEmpty = empty
        }
    }

    fun load(type: String = this.type, force: Boolean = false) {
        this.type = type
        refreshWatch()
        val seq = ++loadSeq
        val key = cacheKey(type)
        val cachedList = cached[key]
        val fresh = System.currentTimeMillis() - (cachedAt[key] ?: 0L) < CACHE_MS
        if (!force && cachedList != null && fresh) {
            applyEntries(cachedList, seq)
            return
        }
        empty.visibility = View.GONE
        host.launch {
            val all = mutableListOf<Entry>()
            var off = 0
            try {
                while (all.size < MAX_ENTRIES) {
                    val page = host.repo.media(type, off, PAGE_SIZE, header.lib.ifEmpty { null })
                    if (seq != loadSeq) return@launch
                    if (page.isEmpty()) break
                    all += page
                    off += page.size
                    // 第一页立即渲染,剩余分页继续补齐:切到图片时不再长时间白屏。
                    applyEntries(all.toList(), seq)
                    if (page.size < PAGE_SIZE) break
                }
                if (seq == loadSeq) {
                    cached[key] = all.toList()
                    cachedAt[key] = System.currentTimeMillis()
                }
            } catch (_: Exception) {
            }
            if (seq == loadSeq) {
                empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    /** 把一批媒体条目应用到当前视图;序号变化(用户已切换类型 / 条件)时丢弃旧响应。 */
    private fun applyEntries(list: List<Entry>, seq: Int) {
        header.count = list.size
        if (seq != loadSeq) return
        allEntries = list
        folder.setEntries(list)
        if (mode == "flat") {
            submitFlat(list)
        } else {
            renderFolder()
        }
        empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    /**
     * D1:平铺模式提交 —— 「照片 / 视频」按月分组(组标题占满一行),音频保持平铺。
     * 分组只影响显示,不改 [allEntries](播放列表 / 继续观看仍按原始顺序推导)。
     */
    private fun submitFlat(list: List<Entry> = allEntries) {
        val watch = if (type == "video") watchRows() else emptyList()
        if (type == "video" || type == "image") {
            adapter.submitWithWatchGroups(watch, monthGroups(list))
        } else {
            adapter.submitWithWatch(watch, list)
        }
    }

    /** 分组标题走资源(zh:「YYYY 年 M 月」;en:「YYYY/M」)。 */
    private fun monthGroups(list: List<Entry>): List<Pair<String, List<Entry>>> =
        MediaMonthGrouping.group(list).map { (key, items) -> monthTitle(key) to items }

    private fun monthTitle(key: MediaMonthKey): String =
        if (key.isKnown) {
            host.context.getString(R.string.media_month, key.year, key.month)
        } else {
            host.context.getString(R.string.media_month_unknown)
        }

    /**
     * 媒体页「继续观看」的条目:/api/playback/recent 里只保留视频,
     * 60 秒内复用上一次结果(切类型时不重复请求)。
     */
    private var watchCache: List<PlaybackRecent> = emptyList()
    private var watchCachedAt = 0L
    private var watchLoading = false

    private fun watchRows(): List<MediaWatchRow> = watchCache
        .filter { it.duration > 0 && it.position > 0 }
        .filter { FileKinds.extOf(it.vpath) in FileKinds.VIDEO }
        .take(2)
        .map { p ->
            val pct = (p.position / p.duration * 100).toInt().coerceIn(1, 99)
            val minutes = ((p.duration - p.position) / 60).toInt().coerceAtLeast(1)
            MediaWatchRow(
                title = p.vpath.substringAfterLast('/').substringBeforeLast('.'),
                meta = host.context.getString(R.string.media_watch_meta, pct, minutes),
                vpath = p.vpath,
            )
        }

    private fun refreshWatch() {
        if (watchLoading) return
        if (System.currentTimeMillis() - watchCachedAt < 60_000L) return
        watchLoading = true
        host.launch {
            watchCache = runCatching { host.repo.playbackRecent(20) }.getOrDefault(emptyList())
            watchCachedAt = System.currentTimeMillis()
            watchLoading = false
            if (type == this@MediaTabController.type) {
                if (mode == "flat") {
                    submitFlat()
                } else if (folder.path.isEmpty()) {
                    renderFolder()
                }
            }
        }
    }

    /** 改列数并清 span 缓存:否则切换到列表态(1 列)时 GridLayoutManager 仍按 3 列要求 span 而崩溃。 */
    private fun setSpan(lm: GridLayoutManager, count: Int) {
        if (lm.spanCount == count) return
        lm.spanCount = count
        lm.spanSizeLookup.invalidateSpanIndexCache()
        lm.spanSizeLookup.invalidateSpanGroupIndexCache()
    }

    /** 当前目录下的直属文件(与 renderFolder 的列表口径一致,供播放列表推导用)。 */
    fun filesInFolder(): List<Entry> = folder.currentFiles()

    /** 文件夹模式返回上一级;非文件夹模式不消费返回键。 */
    fun folderBack(): Boolean {
        if (mode != "folder") return false
        folder.back()   // 旧语义:文件夹模式下返回键一律被吞(根目录停留原地)
        renderFolder()
        return true
    }

    /**
     * v1.8.0 文件夹模式:像文件页一样按目录浏览媒体。
     * 服务端 /api/media 只返回文件,目录树由 vpath 推导:
     * 当前目录的下一层目录 = 父路径命中当前前缀且再无更深层级的那些目录。
     */
    private fun renderFolder() {
        pathText.text = if (folder.path.isEmpty()) "全部媒体(根)" else folder.path
        header.path = folder.path
        // Phase A2b:目录推导逻辑在 MediaFolderState.listCurrent(纯函数,可单测)
        val page = folder.listCurrent()
        folderAdapter.submit(
            page.dirs + page.files,
            emptyList(),
        )
        empty.visibility = if (page.isEmpty) View.VISIBLE else View.GONE
    }

    /** 文件夹模式点目录:进入该目录。 */
    private fun openFolder(e: Entry) {
        val vp = e.vpath ?: return
        folder.enter(vp)
        renderFolder()
    }

    private fun openEntry(e: Entry) {
        val vp = e.vpath ?: return
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val transcode = setOf("avi", "rmvb", "rm", "flv", "wmv", "mpg", "mpeg", "vob", "asf", "ogv")
        val (pl, idx) = host.playlistFor(vp)
        when {
            ext in transcode -> host.startPlayer(host.repo.streamUrl(vp), e.name, vp, null, pl, idx)
            ext in FileKinds.IMAGE -> {
                // 用应用内图片浏览器打开:从媒体页列表筛出所有图片,支持左右滑动
                val imgs = allEntries.filter { en ->
                    !en.isDir && en.name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE
                }.let { if (it.isEmpty()) listOf(e) else it }
                val vpaths = ArrayList<String>()
                val names = ArrayList<String>()
                val urls = ArrayList<String>()
                var start = 0
                imgs.forEachIndexed { i, en ->
                    val ivp = en.vpath ?: ""
                    vpaths.add(ivp)
                    names.add(en.name)
                    urls.add(host.repo.rawUrl(ivp))
                    if (ivp == vp) start = i
                }
                ImageActivity.start(
                    ctx = host.context,
                    vpaths = vpaths,
                    names = names,
                    urls = urls,
                    startIndex = start,
                )
            }
            else -> host.launch {
                val local = OfflineStore.localFile(host.context, vp, touch = true)
                val sub = host.findSubtitle(vp)
                val url = local?.let { "file://" + it.absolutePath } ?: host.repo.rawUrl(vp)
                host.startPlayer(url, e.name, vp, sub, pl, idx)
            }
        }
    }
}
