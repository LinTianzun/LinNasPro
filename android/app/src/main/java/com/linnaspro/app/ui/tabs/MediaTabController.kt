package com.linnaspro.app.ui.tabs

import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.linnaspro.app.DocReaderActivity
import com.linnaspro.app.Entry
import com.linnaspro.app.FileKinds
import com.linnaspro.app.ImageActivity
import com.linnaspro.app.NovelShelfActivity
import com.linnaspro.app.OfflineStore
import com.linnaspro.app.PlaybackRecent
import com.linnaspro.app.ThumbWidth
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.domain.MediaFolderState
import com.linnaspro.app.ui.doc.NovelStore
import com.linnaspro.app.ui.media.MediaFolderEntry
import com.linnaspro.app.ui.media.MediaHeaderAction
import com.linnaspro.app.ui.media.MediaHeaderState
import com.linnaspro.app.ui.media.MediaLibRow
import com.linnaspro.app.ui.media.MediaScreen
import com.linnaspro.app.ui.media.MediaScreenState
import com.linnaspro.app.ui.media.MediaWatchRow
import com.linnaspro.app.ui.media.offlineMediaCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Phase A3b:媒体 Tab 的数据与交互控制器。
 *
 * 媒体页整个内容区已迁到 Compose([MediaScreen]):这里只剩「数据 + 事件」——
 * 分页加载、60 秒缓存、库 chips 探空、续播拉取、目录推导([MediaFolderState])、
 * 打开播放器 / 图片浏览器。RecyclerView、两个适配器与两个 LayoutManager 已删除。
 *
 * 分页口径(与迁移前的差异,有意为之):迁移前进入页面会一次性把最多
 * [MAX_ENTRIES] 条全部拉完;现在首屏只取 [PAGE_SIZE] 条,滚动到接近底部再取下一页。
 * 因此 [allEntries] 只包含**已加载**的条目 —— 播放列表与图片浏览器左右滑动的
 * 范围也随之是已加载部分(继续往下滚即可补全)。
 */
class MediaTabController(
    private val host: TabHost,
) {

    /** flat=全部平铺 / folder=文件夹浏览 */
    var mode: String = "flat"
        private set

    /** video / image / audio */
    var type: String = "video"
        private set

    /** 当前媒体列表(P2:播放列表来源;分页加载,见类注释)。 */
    var allEntries: List<Entry> = emptyList()
        private set

    /** 头部状态(类型 / 模式 / 路径 / 离线计数 / 库 / 形态),与 [MediaScreen] 共用同一份。 */
    private val header = MediaHeaderState()

    /** 文件夹模式的路径栈与目录推导(纯状态类,有 JVM 单测)。 */
    private val folder = MediaFolderState()

    /** 内容状态(条目 / 目录 / 续播 / 分页 / 错误)。 */
    private val screen = MediaScreenState()

    private var loadSeq = 0
    private var nextOffset = 0
    private var pageLoading = false

    /** 翻页失败后的退避到期时间(评审 P2:以前失败一次就永久关掉 canLoadMore)。 */
    private var pageRetryAt = 0L
    private var prefetching = false

    /** 各类型(按库区分)最近一次加载结果:视频 / 图片 / 音频之间切换时先复用。 */
    private val cached = HashMap<String, List<Entry>>()
    private val cachedAt = HashMap<String, Long>()

    /** v6 #3:库 chips 是否已拉取过(每个媒体 Tab 实例只拉一次)。 */
    private var libsLoaded = false

    private companion object {
        const val CACHE_MS = 60_000L

        /** 翻页失败后的重试退避(毫秒)。 */
        const val PAGE_RETRY_BACKOFF_MS = 5_000L

        /** 单次拉取条数:300 比 100 减少请求次数,首屏仍然很快。 */
        const val PAGE_SIZE = 300
        const val MAX_ENTRIES = 1200

        /** 续播数据(/api/playback/recent)的复用窗口。 */
        const val WATCH_MS = 60_000L
    }

    /** 绑定视图与交互:接管 pageMedia 里唯一的 ComposeView(头部 + 内容)。 */
    fun bind(root: View) {
        val compose = root.findViewById<ComposeView>(R.id.media_compose) ?: return
        compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        val novelStore = NovelStore(host.context)
        compose.setContent {
            LinNasTheme {
                // 从小说书架 / 阅读器返回后刷新入口卡上的藏书与书单数量。
                val lifecycleOwner = LocalLifecycleOwner.current
                var novelTick by remember { mutableIntStateOf(0) }
                DisposableEffect(lifecycleOwner) {
                    val obs = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) novelTick += 1
                    }
                    lifecycleOwner.lifecycle.addObserver(obs)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
                }
                val novelFlags = remember(novelTick) { novelStore.loadShelfFlags() }
                val novelBooklistCount = remember(novelTick) { novelStore.loadBookLists().size }
                // 文档列表是分页加载的(已加载上限 1200),入口藏书数改为后台分页统计全部文档。
                val novelDocTotal by produceState(
                    initialValue = -1,
                    novelTick,
                    header.type,
                    novelFlags,
                ) {
                    value = if (header.type == "doc") {
                        withContext(Dispatchers.IO) {
                            try {
                                host.repo.allDocs()
                                    .count { e -> e.vpath != null && e.vpath !in novelFlags.removed }
                            } catch (_: Exception) {
                                -1
                            }
                        }
                    } else {
                        -1
                    }
                }
                MediaScreen(
                    header = header,
                    state = screen,
                    folderState = folder,
                    thumbUrlOf = { vp -> host.repo.thumbUrl(vp, ThumbWidth.GRID) },
                    onHeader = ::onHeader,
                    onOpen = ::openEntry,
                    onRowMore = { e -> host.showEntryActions(e) },
                    onOpenFolder = { entry -> openFolder(entry.vpath) },
                    onLoadMore = ::onLoadMore,
                    onBackPath = { folderBack() },
                    onRemoveWatch = ::removeWatch,
                    onOpenNovelShelf = { NovelShelfActivity.start(host.context) },
                    novelBookCount = if (novelDocTotal >= 0) novelDocTotal else screen.entries.count { e ->
                        val vp = e.vpath
                        vp != null && vp !in novelFlags.removed
                    },
                    novelBooklistCount = novelBooklistCount,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    /** 下次进入媒体页时要落到的类型("video" / "image" / "audio");首页「照片」快捷入口用。 */
    private var pendingType: String? = null

    /**
     * 预置进页类型:只记下来,等 [onTabSelected] 真正加载时生效。
     *
     * 不在这里直接 load:首页点「照片」时媒体页还没切出来,先加载会因为页头和库列表未就绪而白跑一次。
     */
    fun setType(t: String) {
        pendingType = t
    }

    /** 进入媒体 Tab 时加载(替代原 setupBottomNav 的 `Tab.Media -> loadMedia(mediaType)`)。 */
    fun onTabSelected() {
        loadLibs()
        val next = pendingType
        pendingType = null
        load(next ?: type)
        // B5:离线数量要扫库,放 IO 线程算完再回填,不阻塞切 Tab。
        host.launch {
            header.offlineCount = withContext(Dispatchers.IO) {
                offlineMediaCount(OfflineStore.all(host.context))
            }
        }
    }

    // ---------------- 头部交互 ----------------

    private fun onHeader(action: MediaHeaderAction) {
        when (action) {
            is MediaHeaderAction.Type -> {
                if (action.type == type) return
                type = action.type
                header.type = action.type
                // 切成图片 / 音乐 / 视频后目录树完全不同,留在旧目录会显示空白,
                // 所以类型切换时回到文件夹模式的根目录(平铺模式本来就无路径)。
                folder.resetPath()
                header.path = ""
                load(type)
                probeLibs()
            }
            is MediaHeaderAction.Mode -> {
                if (action.mode == mode) return
                mode = action.mode
                header.mode = action.mode
                if (mode == "flat") {
                    folder.resetPath()
                    header.path = ""
                    load(type)
                } else {
                    header.lib = ""
                    // 已载入的条目可直接推导目录,省一次首屏请求。
                    if (folder.entries.isEmpty()) load(type) else renderFolder()
                }
            }
            is MediaHeaderAction.Lib -> {
                if (action.lib == header.lib) return
                header.lib = action.lib
                folder.resetPath()
                header.path = ""
                // 换库等于换数据集:必须绕过 60s 缓存。
                load(type, force = true)
            }
            is MediaHeaderAction.ViewMode -> {
                if (action.viewMode == header.viewMode) return
                header.viewMode = action.viewMode
            }
            is MediaHeaderAction.Sort -> {
                if (action.sort == header.sort) return
                header.sort = action.sort
                folder.resetPath()
                header.path = ""
                // 排序口径变化 = 换数据集顺序;缓存键带排序,未命中会重新拉第一页。
                load(type)
            }
            MediaHeaderAction.OpenOffline -> host.selectTab(3)
        }
    }

    // ---------------- 数据加载 ----------------

    /** 缓存键:类型 + 媒体库 + 排序(chips 换库 / 换排序后不能复用旧顺序的结果)。 */
    private fun cacheKey(t: String): String = "$t|${header.lib}|${header.sort.param}"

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

    /**
     * 加载第一页(或复用 60 秒内的缓存)。
     *
     * 分页状态:首屏一页 → [onLoadMore] 追加;切换类型 / 换库 / 切平铺都会重开分页。
     */
    fun load(type: String = this.type, force: Boolean = false) {
        this.type = type
        header.type = type
        header.path = folder.path
        refreshWatch()
        val seq = ++loadSeq
        val key = cacheKey(type)
        val cachedList = cached[key]
        val fresh = System.currentTimeMillis() - (cachedAt[key] ?: 0L) < CACHE_MS
        if (!force && cachedList != null && fresh) {
            resetPager(cachedList.size)
            applyEntries(cachedList, seq)
            return
        }
        // 重新从第一页开始:清空旧内容,首屏由骨架屏过渡。
        allEntries = emptyList()
        resetPager(0)
        screen.entries = emptyList()
        screen.folders = emptyList()
        screen.watch = emptyList()
        screen.error = false
        screen.loading = true
        pageLoading = false
        fetchPage(seq)
    }

    /** 触底加载下一页;错误 / 空态时同一个入口充当「重试」。 */
    private fun onLoadMore() {
        if (pageLoading || prefetching || screen.loadingMore) return
        if (screen.error) {
            load(type, force = true)
            return
        }
        if (!screen.canLoadMore) {
            if (screen.entries.isEmpty() && screen.folders.isEmpty()) load(type, force = true)
            return
        }
        fetchPage(loadSeq)
    }

    /** 分页游标复位:[loaded] 为本次已就绪的条目数(缓存命中时可能 > 0)。 */
    private fun resetPager(loaded: Int) {
        nextOffset = loaded
        pageLoading = false
        screen.loading = false
        screen.loadingMore = false
        screen.canLoadMore = loaded in 1 until MAX_ENTRIES
    }

    /** 取下一页:首屏静默渲染骨架屏,翻页时显示底部转圈。 */
    private fun fetchPage(seq: Int) {
        if (pageLoading) return
        if (System.currentTimeMillis() < pageRetryAt) return
        pageLoading = true
        if (nextOffset > 0) screen.loadingMore = true
        host.launch {
            val page = try {
                host.repo.media(type, nextOffset, PAGE_SIZE, header.lib.ifEmpty { null }, header.sort.param)
            } catch (_: Exception) {
                if (seq == loadSeq) {
                    pageLoading = false
                    screen.loading = false
                    screen.loadingMore = false
                    if (nextOffset == 0) {
                        // 第一页失败进错误态,给整页重试入口。
                        screen.canLoadMore = false
                        screen.error = true
                    } else {
                        // 评审 P2:翻页失败以前把 canLoadMore 关死,列表就永久停在半截;
                        // 现在保留可继续加载,只做 5 秒退避,避免触底时每帧重试。
                        pageRetryAt = System.currentTimeMillis() + PAGE_RETRY_BACKOFF_MS
                        screen.canLoadMore = true
                    }
                }
                return@launch
            }
            if (seq != loadSeq) return@launch
            pageLoading = false
            screen.loading = false
            screen.loadingMore = false
            screen.error = false
            nextOffset += page.size
            val merged = allEntries + page
            screen.canLoadMore = page.size >= PAGE_SIZE && merged.size < MAX_ENTRIES
            val key = cacheKey(type)
            cached[key] = merged
            cachedAt[key] = System.currentTimeMillis()
            applyEntries(merged, seq)
            // 首屏就绪后静默预取剩余分页,让播放列表 / 图片左右滑仍能覆盖全量(上限 MAX_ENTRIES)。
            if (nextOffset == PAGE_SIZE) maybePrefetch(seq)
        }
    }

    /**
     * 后台静默拉完剩余分页:不显示转圈、不阻塞交互,仅把 [allEntries] 补全到 MAX_ENTRIES。
     * 用户切换类型 / 库后 [loadSeq] 变化,循环立即退出。
     */
    private fun maybePrefetch(seq: Int) {
        if (prefetching || !screen.canLoadMore) return
        prefetching = true
        host.launch {
            var more = true
            try {
                while (more && seq == loadSeq && nextOffset < MAX_ENTRIES) {
                    val page = try {
                        host.repo.media(type, nextOffset, PAGE_SIZE, header.lib.ifEmpty { null }, header.sort.param)
                    } catch (_: Exception) {
                        break
                    }
                    if (seq != loadSeq || page.isEmpty()) break
                    nextOffset += page.size
                    more = page.size >= PAGE_SIZE
                    val seen = allEntries.mapTo(HashSet()) { it.vpath }
                    val merged = allEntries + page.filter { seen.add(it.vpath) }
                    val key = cacheKey(type)
                    cached[key] = merged
                    cachedAt[key] = System.currentTimeMillis()
                    applyEntries(merged, seq)
                }
            } finally {
                prefetching = false
                if (seq == loadSeq) screen.canLoadMore = more && nextOffset in 1 until MAX_ENTRIES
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
            screen.folders = emptyList()
            screen.entries = list
            // 「继续观看」只属于视频平铺;数据来自 /api/playback/recent。
            screen.watch = if (type == "video") watchRows() else emptyList()
        } else {
            renderFolder()
        }
    }

    // ---------------- 文件夹模式 ----------------

    /** 当前目录下的直属文件(与 renderFolder 的列表口径一致,供播放列表推导用)。 */
    fun filesInFolder(): List<Entry> = folder.currentFiles()

    /** 文件夹模式返回上一级;非文件夹模式不消费返回键。 */
    fun folderBack(): Boolean {
        if (mode != "folder") return false
        folder.back() // 旧语义:文件夹模式下返回键一律被吞(根目录停留原地)
        renderFolder()
        return true
    }

    /**
     * 文件夹模式:**头部路径文本由 MediaScreen 渲染**;这里只把路径与目录内容写进状态。
     * 目录推导在 [MediaFolderState.listCurrent](纯函数,可单测)。
     */
    private fun renderFolder() {
        header.path = folder.path
        val page = folder.listCurrent()
        screen.entries = page.files
        screen.folders = page.dirs.mapNotNull { dir ->
            dir.vpath?.let { vp -> MediaFolderEntry(dir.name, vp) }
        }
        screen.watch = emptyList()
    }

    /** 文件夹模式点目录:进入该目录。 */
    private fun openFolder(vpath: String) {
        if (vpath.isEmpty()) return
        folder.enter(vpath)
        renderFolder()
    }

    // ---------------- 续播 ----------------

    private var watchCache: List<PlaybackRecent> = emptyList()
    private var watchCachedAt = 0L
    private var watchLoading = false

    /**
     * 媒体页「继续观看」的条目:/api/playback/recent 里只保留视频,
     * 60 秒内复用上一次结果(切类型时不重复请求)。
     */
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
        if (System.currentTimeMillis() - watchCachedAt < WATCH_MS) return
        watchLoading = true
        val t = type
        host.launch {
            watchCache = runCatching { host.repo.playbackRecent(20) }.getOrDefault(emptyList())
            watchCachedAt = System.currentTimeMillis()
            watchLoading = false
            if (t != type) return@launch
            if (mode == "flat" && type == "video") screen.watch = watchRows()
        }
    }

    /**
     * 继续观看卡片左滑移除:先本地剔除(立即消失),再异步通知服务端删除记录
     * (POST /api/playback position=0 命中服务端 playbackMinSeconds 删除分支)。
     */
    fun removeWatch(row: MediaWatchRow) {
        watchCache = watchCache.filterNot { it.vpath == row.vpath }
        if (mode == "flat" && type == "video") screen.watch = watchRows()
        host.launch {
            runCatching { host.repo.playbackRemove(row.vpath) }
            host.toast(host.context.getString(R.string.watch_removed))
        }
    }

    // ---------------- 打开条目 ----------------

    private fun openEntry(e: Entry) {
        val vp = e.vpath ?: return
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val transcode = setOf("avi", "rmvb", "rm", "flv", "wmv", "mpg", "mpeg", "vob", "asf", "ogv")
        val (pl, idx) = host.playlistFor(vp)
        when {
            ext in FileKinds.DOCUMENT -> {
                // 文档打开内置阅读器:仅带同目录同格式的兄弟文档,避免把几百项塞进列表。
                val docs = allEntries.filter { en ->
                    !en.isDir && en.vpath != null && FileKinds.extOf(en.name) == ext
                }.let { if (it.any { en -> en.vpath == vp }) it else listOf(e) + it }.ifEmpty { listOf(e) }
                DocReaderActivity.start(
                    host.context,
                    docs.mapNotNull { it.vpath },
                    docs.map { it.name },
                    docs.indexOfFirst { it.vpath == vp }.coerceAtLeast(0),
                )
            }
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
                val local = withContext(Dispatchers.IO) {
                    OfflineStore.localFile(host.context, vp, touch = true)
                }
                val sub = host.findSubtitle(vp)
                val url = local?.let { "file://" + it.absolutePath } ?: host.repo.rawUrl(vp)
                host.startPlayer(url, e.name, vp, sub, pl, idx)
            }
        }
    }
}