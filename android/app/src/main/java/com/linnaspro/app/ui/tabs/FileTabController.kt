package com.linnaspro.app.ui.tabs

import com.linnaspro.app.ui.errtext.ErrorText

import com.linnaspro.app.SearchActivity

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import com.linnaspro.app.BiometricGate
import com.linnaspro.app.CollectionPicker
import com.linnaspro.app.Entry
import com.linnaspro.app.FavoritesStore
import com.linnaspro.app.ServerFavorites
import com.linnaspro.app.FileFilters
import com.linnaspro.app.ImageActivity
import com.linnaspro.app.Library
import com.linnaspro.app.ListRow
import com.linnaspro.app.OfflineDownloader
import com.linnaspro.app.OfflineStore
import com.linnaspro.app.PlaybackStore
import com.linnaspro.app.R
import com.linnaspro.app.FileDetailActivity
import com.linnaspro.app.ScreenUi
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.CollectionsActivity
import com.linnaspro.app.SharesActivity
import com.linnaspro.app.ui.files.FilesExtra
import com.linnaspro.app.ApiException
import com.linnaspro.app.ui.offline.NetworkStatus
import com.linnaspro.app.ui.offline.OfflineBanner
import com.linnaspro.app.ui.shouldUseCache
import com.linnaspro.app.ui.prefetchCandidates
import com.linnaspro.app.ui.prefetchImage
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ArchivePreviewSheet
import com.linnaspro.app.ui.sheet.ArchivePreviewState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ChoiceOption
import com.linnaspro.app.ui.sheet.ChoiceSheet
import com.linnaspro.app.ui.sheet.ChoiceSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetSection
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.isDestructiveAction
import com.linnaspro.app.ThemeColors
import com.linnaspro.app.TransferStore
import com.linnaspro.app.UiPrefs
import com.linnaspro.app.VaultSession
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.domain.BrowsePathState
import com.linnaspro.app.ui.files.FilesBatchBar
import com.linnaspro.app.ui.files.FilesEmptyState
import com.linnaspro.app.ui.files.FilesHeaderBar
import com.linnaspro.app.ui.files.FilesHeaderState
import com.linnaspro.app.ui.files.FilesList
import com.linnaspro.app.ui.files.FilesListState
import com.linnaspro.app.ui.files.FileDetailPane
import com.linnaspro.app.ui.files.FileDetailPaneState
import com.linnaspro.app.ui.files.sortLabel
import com.linnaspro.app.ui.picker.DirPickerDialog
import com.linnaspro.app.ui.picker.DirPickerState
import com.linnaspro.app.ui.picker.libraryVirtualPath
import com.linnaspro.app.ui.picker.parentVirtualPath
import com.linnaspro.app.upload.UploadService
import com.linnaspro.app.FileFormat
import com.linnaspro.app.FileKinds
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import com.linnaspro.app.ThumbWidth
import kotlinx.coroutines.withContext
import com.linnaspro.app.vaultImportAsync
import com.linnaspro.app.vaultList
import com.linnaspro.app.vaultTask
import com.linnaspro.app.vaultUnlock
import com.linnaspro.app.archiveExtract
import com.linnaspro.app.archiveExtractStatus
import com.linnaspro.app.copy
import com.linnaspro.app.delete
import com.linnaspro.app.info
import com.linnaspro.app.ls
import com.linnaspro.app.mediaHide
import com.linnaspro.app.mkdir
import com.linnaspro.app.move
import com.linnaspro.app.playbackRecent
import com.linnaspro.app.rawUrl
import com.linnaspro.app.rename
import com.linnaspro.app.search
import com.linnaspro.app.searchContent
import com.linnaspro.app.streamUrl
import com.linnaspro.app.thumbUrl
import com.linnaspro.app.zipUrl

/**
 * Phase A3b:文件 Tab 的视图绑定、数据加载与全部交互。
 *
 * 从 MainActivity 原样搬出(行为 1:1),只把跨 Tab 能力改为走 [TabHost]:
 * HTTP 客户端、协程作用域、播放器入口、播放列表推导、字幕查找、Toast、dp、
 * 传输入队、目录选择、保险箱移动、切 Tab。
 *
 * 路径栈 / 面包屑 / 返回键仍由纯状态类 [BrowsePathState](Phase A2c)承担,
 * 本类只负责"状态 → 视图"这一段。
 */
class FileTabController(
    internal val host: TabHost,
) {

    internal val activity get() = host.context as android.app.Activity
    internal val ctx get() = host.context

    // ---------- 文件 Tab 状态(原 MainActivity 字段,行为 1:1) ----------

    /** 路径栈 / 面包屑(纯状态类,可单测)。 */
    val pathState = BrowsePathState()

    /** 当前行列表(宿主 playlistFor 读取)。 */
    val allRows: List<ListRow> get() = allRowsPrivate
    internal var allRowsPrivate: List<ListRow> = emptyList()
    // task-30:缩略图预热的目录标记,同目录只做一次;换目录 / 回根时自动重置。
    private var prefetchedDirPath: String? = null

    // 长按多选:长按任一文件进入选择模式,之后单击行勾选/取消。
    internal var selecting = false
    internal val selectedVps = linkedSetOf<String>()
    // 正在分享到对话空间的 vpath:防重复点击(每次调用另生成幂等 clientId)
    internal val spaceSharing = mutableSetOf<String>()

    // 视图
    internal lateinit var diskInfo: TextView
    internal lateinit var headerCompose: ComposeView
    internal lateinit var listCompose: ComposeView
    /** D1:大屏双栏的右栏详情容器(小屏该栏 GONE,状态仍可安全写入)。 */
    internal lateinit var detailCompose: ComposeView

    /** D1:右栏详情状态(选中文件 / 空态)。 */
    val detailState = FileDetailPaneState()

    /** D1:当前是否处于「左列表 + 右详情」双栏,由宿主按屏幕尺寸设置。 */
    internal var dualPane = false

    /** 文件列表 / 网格的状态(Compose 渲染,见 ui/files/FilesList.kt)。 */
    internal val listState = FilesListState()

    /** 文件 Tab 顶部区(面包屑/全库/排序/视图/搜索)、空状态与多选条的状态。 */
    internal val headerState = FilesHeaderState()

    /** 目录列表离线缓存(内存 LRU + 磁盘);断网/网络级失败时兜底展示最近一次成功结果。 */
    internal val dirCache = DirListCache(ctx)
    private var recoveryHooked = false

    internal var viewMode = "list"
    internal var sortKey = "name"
    internal var sortAsc = true
    // v1.8.0 文件列表筛选(类型/大小/时间)
    internal var typeFilter = "all"   // all/dir/video/image/audio/archive/other
    internal var sizeFilter = "all"   // all/lt10m/b10_100m/b100m_1g/gt1g
    internal var timeFilter = "all"   // all/today/7d/30d

    /** 上传 FAB(宿主持有其点击回调,控制器只改可见性)。 */
    var fabUpload: View? = null

    internal val handler = Handler(Looper.getMainLooper())

    // C6:通用目录选择对话框(批量移动/复制、行内移动/复制/解压、设置页备份目录共用)。
    // 状态留在控制器里,渲染由 activity 根部的浮层 ComposeView 负责——切 Tab 也能弹。
    internal var dirPicker by mutableStateOf<DirPickerState?>(null)
    /** A-18 第一批:Compose 版动作单状态(与 dirPicker 共用 activity 根部的浮层宿主)。 */
    internal var actionSheet by mutableStateOf<ActionSheetState?>(null)
    internal var inputSheet by mutableStateOf<InputSheetState?>(null)
    internal var confirmSheet by mutableStateOf<ConfirmSheetState?>(null)
    internal var choiceSheet by mutableStateOf<ChoiceSheetState?>(null)
    internal var infoSheet by mutableStateOf<InfoSheetState?>(null)
    internal var listSheet by mutableStateOf<ListSheetState?>(null)
    internal var dirPickerOnPick: ((String) -> Unit)? = null
    internal var pickerHost: ComposeView? = null

    /** AND-P-04:当前目录的「剩余分钟」预取结果(vpath → 分钟);适配器只读这里。 */
    internal var resumeLabels: Map<String, Int> = emptyMap()

    /** 预取序号:目录快速切换时丢弃过期的预取结果。 */
    internal var resumeGen = 0

    /** 目录列表请求代号:每次 loadDir/showRoot 自增,回来的响应代号不等于当前值就丢弃。
     *  评审 P1:以前快速切目录时,先发出的旧响应可能后到并覆盖新目录内容(甚至让 header 路径与列表不一致)。 */
    internal var dirGen = 0

    /** 是否在存储库根目录(宿主 FAB / 上传判定用)。 */
    val atRoot: Boolean get() = pathState.atRoot

    /** 绑定视图与交互。替代原 onCreate 里的文件段落。 */
    fun bind(root: View) {
        diskInfo = root.findViewById(R.id.diskInfo)
        headerCompose = root.findViewById(R.id.files_header_compose)
        listCompose = root.findViewById(R.id.files_list_compose)
        detailCompose = root.findViewById(R.id.files_detail_compose)
        installHeaderChrome(root)
        installOfflineBanner(root)
        installFilesList()
        // 评审 #4 残余:右栏详情只在双栏(平板 / 大屏)才可见,单栏手机上首帧不组合它,
        // 由 setDualPane(true) / selectForDetail() 触发 ensureDetailPane()。
        setupSortView()
        installOverlayHost()
    }

    /** 文件列表 / 网格:Compose 渲染,状态驱动(Phase B③-5b)。 */
    internal fun installFilesList() {
        listCompose.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme {
                    // 上传失败的聚合条:B4 起改为订阅 UploadService 的失败数变更(原来 1Hz 轮询),
                    // 组合销毁即退订,不再每秒唤醒主线程。
                    val failedUploads by produceState(initialValue = UploadService.failedCount()) {
                        val off = UploadService.observeFailedCount { n -> value = n }
                        awaitDispose { off() }
                    }
                    FilesList(
                        state = listState,
                        thumbUrlOf = { vp -> host.repo.thumbUrl(vp, ThumbWidth.forViewMode(headerState.gridMode)) },
                        onOpen = ::onRowOpen,
                        onMore = ::onRowMore,
                        onLongPress = { row -> startSelection(row) },
                        onExtra = ::openExtra,
                        failedUploads = failedUploads,
                        onRetryFailedUploads = {
                            UploadService.retryFailed(host.context)
                            host.refreshTransfers()
                        },
                        onTopVisibility = { headerCollapsed.value = it },
                    )
                }
            }
        }
    }

    /**
     * D1:右栏「文件详情」只装配一次(Compose 直接读 [detailState])。
     * 小屏该栏 GONE,但装配本身无可见开销,也避免切换尺寸时重复 setContent。
     */
    internal var detailPaneInstalled = false

    /** 按需装配右栏详情(单栏手机上永远不装配,省掉首帧一次整套组合)。 */
    internal fun ensureDetailPane() {
        if (detailPaneInstalled) return
        detailPaneInstalled = true
        installDetailPane()
    }

    internal fun installDetailPane() {
        detailCompose.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme {
                    FileDetailPane(
                        state = detailState,
                        thumbUrlOf = { vp -> host.repo.thumbUrl(vp, ThumbWidth.DETAIL) },
                        onOpen = { e, vp -> openFileAt(e, vp) },
                        onDownload = { e, vp ->
                            host.startDownload(host.repo.rawUrl(vp, true), e.name, TransferStore.KIND_DOWNLOAD)
                        },
                    )
                }
            }
        }
    }

    /**
     * D1:宿主按屏幕尺寸切换文件页形态(平板/大屏双栏)。
     *
     * 双栏:单击文件只在右栏展示详情,由详情栏的「预览 / 下载」决定动作;目录仍单击进入。
     * 单栏:保持原有行为(单击文件直接打开)。退出双栏时清掉选中态,避免残留高亮。
     */
    fun setDualPane(enabled: Boolean) {
        if (dualPane == enabled) return
        dualPane = enabled
        if (enabled) ensureDetailPane() else clearDetail()
    }

    /** 右栏展示某个文件,并让左栏对应行高亮。 */
    internal fun selectForDetail(e: Entry, vp: String) {
        ensureDetailPane()
        detailState.show(e, vp)
        listState.detailVpath = vp
    }

    internal fun clearDetail() {
        detailState.clear()
        listState.detailVpath = null
    }

    /** 文件页根视图的三个跨库入口(设计稿放在库卡下方)。 */
    /** 「我的收藏与合集」合并入口:跳专门的二级页(1.9.76 反馈,顶部两栏切换)。 */
    internal fun showFavoritesAndCollections() {
        com.linnaspro.app.FavColActivity.start(host.context)
    }

    internal fun openExtra(extra: FilesExtra) {
        when (extra) {
            FilesExtra.FavoriteCollections -> showFavoritesAndCollections()
            FilesExtra.Favorites -> showFavoritesAndRecents()
            // 合集统一走 FavCol 页的合集 tab(旧的 CollectionsActivity 只按视频类型展开,
            // 合集里放文件夹时会显示「暂无视频」,看起来像没有内容)。
            FilesExtra.Collections -> com.linnaspro.app.FavColActivity.start(host.context, collectionsTab = true)
            FilesExtra.Vault ->
                host.context.startActivity(android.content.Intent(host.context, com.linnaspro.app.VaultActivity::class.java))
            FilesExtra.Shares ->
                host.context.startActivity(android.content.Intent(host.context, SharesActivity::class.java))
            FilesExtra.Trash ->
                host.context.startActivity(android.content.Intent(host.context, com.linnaspro.app.TrashActivity::class.java))
        }
    }

    /** 顶部工具条(面包屑/排序/视图/搜索)与空状态、多选条:一次装配,状态驱动。 */
    /** P5:内容第一项滚出视口后为 true,头部收窄 + 毛玻璃底。 */
    internal val headerCollapsed = androidx.compose.runtime.mutableStateOf(false)

    internal fun installHeaderChrome(root: View) {
        headerCompose.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme {
                    FilesHeaderBar(
                        state = headerState,
                        onCrumb = { vpath -> navigateTo(vpath) },
                        onSortClick = { showSortPopup() },
                        onViewToggle = { toggleViewMode() },
                        onOpenSearch = { SearchActivity.start(host.context) },
                        onMore = { host.showOverflowMenu() },
                        onSelectAll = { selectAllFiles() },
                        onCancelSelection = { exitSelection() },
                        collapsed = headerCollapsed.value,
                    )
                }
            }
        }
        root.findViewById<ComposeView>(R.id.files_empty_compose).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme {
                    if (headerState.empty) FilesEmptyState(
                        Modifier.fillMaxSize(),
                        filtered = headerState.filtered,
                        onClearFilters = { clearFilters(); filterFiles() },
                    )
                }
            }
        }
        root.findViewById<ComposeView>(R.id.batch_bar_compose).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme {
                    if (headerState.selectionCount > 0) {
                        FilesBatchBar(
                            count = headerState.selectionCount,
                            onMore = {
                                val picked = selectedEntries()
                                if (picked.isEmpty()) host.toast(ctx.getString(R.string.ft_pick_first)) else showBatchActions(picked)
                            },
                        )
                    }
                }
            }
        }
    }

    /** 全局离线横幅 + 恢复后自动刷新当前目录。 */
    internal fun installOfflineBanner(root: View) {
        root.findViewById<ComposeView>(R.id.files_offline_compose).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme {
                    OfflineBanner()
                }
            }
        }
        if (!recoveryHooked) {
            recoveryHooked = true
            NetworkStatus.addRecoveryListener {
                if (pathState.path.isNotEmpty()) loadDir()
            }
        }
    }

    /** 恢复上次的视图偏好(主题切换 recreate 后调用)。 */
    fun restorePrefs() {
        viewMode = UiPrefs.viewMode(ctx)
        sortKey = UiPrefs.sortKey(ctx)
        sortAsc = UiPrefs.sortAsc(ctx)
    }

    /** 设置批量操作条引用(宿主在 onCreate 里注入,供渲染时切换可见性)。 */
    fun setBatchBar(bar: View, count: TextView) {
        // 原 onCreate 通过成员字段持有;这里改为直接由 bind 读取,见 bind。
    }

    // ---------- 浏览 ----------

    fun showRoot() {
        exitSelection()
        dirGen++ // 让在飞的目录请求失效,避免它回来把根列表覆盖掉
        pathState.showRoot()
        prefetchedDirPath = null
        allRowsPrivate = host.libs.map { ListRow.Lib(it) }
        renderCrumbs()
        applyAndSubmit(allRowsPrivate)
        if (listState.libDisks.isEmpty()) {
            host.launch {
                val disks = runCatching { host.repo.disks() }.getOrDefault(emptyList())
                listState.libDisks = disks.associateBy { it.id }
            }
        }
    }

    fun enterLib(lib: Library) {
        exitSelection()
        listState.readOnly = lib.readOnly
        pathState.enterLib(lib)
        loadDir()
    }

    fun navigateTo(vpath: String) {
        exitSelection()
        pathState.path.trimStart('/').substringBefore('/').let { libId ->
            listState.readOnly = host.libs.firstOrNull { it.id == libId }?.readOnly == true
        }
        pathState.navigateTo(vpath)
        if (pathState.atRoot) showRoot() else loadDir()
    }

    internal var pendingRestore: String? = null

    /**
     * 进程被杀后恢复目录:记下目标路径,**不发请求**。
     * 数据由宿主在连上服务器后统一拉(见 MainActivity.loadAfterAuth 的 atRoot 分支),
     * 否则 onCreate 阶段没有会话,请求必然失败并弹错误。
     * 面包屑要等 libs 到位才能拼出库名,所以这里只记,真正铺在 [applyPendingRestore]。
     */
    fun restorePath(vp: String?) {
        if (vp.isNullOrBlank()) return
        pendingRestore = vp
        applyPendingRestore()
    }

    /** 把待恢复路径展开成「库 + 逐级面包屑」;libs 还没到就留着,下次 loadDir 再试。 */
    internal fun applyPendingRestore() {
        val vp = pendingRestore ?: return
        val libId = vp.trimStart('/').substringBefore('/')
        val lib = host.libs.firstOrNull { it.id == libId } ?: return
        pendingRestore = null
        pathState.enterLib(lib)
        val rest = vp.trimStart('/').removePrefix(libId).trim('/')
        if (rest.isEmpty()) return
        var cur = "/$libId"
        for (seg in rest.split('/')) {
            if (seg.isEmpty()) continue
            cur = "$cur/$seg"
            pathState.enterChild(seg, cur)
        }
        listState.readOnly = lib.readOnly
    }

    fun loadDir() {
        applyPendingRestore()
        val path = pathState.path
        if (path.isEmpty()) { showRoot(); return }
        val gen = ++dirGen
        host.launch {
            try {
                val resp = host.repo.ls(path)
                // 最近一次成功结果写入离线缓存(进程重启后仍可离线查看)。
                dirCache.put(path, resp)
                withContext(Dispatchers.Main) {
                    // 用户已切到别的目录/回到根:这份响应过期,直接丢弃。
                    if (gen != dirGen) return@withContext
                    allRowsPrivate = resp.entries.map { ListRow.FileRow(it) }
                    filterFiles()
                    renderCrumbs()
                    prefetchThumbs(resp.entries, path)
                }
            } catch (e: Exception) {
                if (gen != dirGen) return@launch
                // 只对网络级失败(无 HTTP 状态码)退化到缓存;权限/404 等照常报错。
                val code = (e as? ApiException)?.code ?: 0
                val cached = if (shouldUseCache(code)) dirCache.get(path) else null
                if (cached != null) {
                    withContext(Dispatchers.Main) {
                        if (gen != dirGen) return@withContext
                        allRowsPrivate = cached.entries.map { ListRow.FileRow(it) }
                        filterFiles()
                        renderCrumbs()
                        NetworkStatus.markCacheServed(cached.at)
                    }
                    return@launch
                }
                host.toast(ctx.getString(R.string.ft_load_failed, ErrorText.reason(ctx, e)))
            }
        }
    }

    /**
     * task-30:目录首次加载成功后,预取前 12 个图片项的缩略图(96dp 解码尺寸)。
     * 同目录只做一次(幂等);换目录 / 回根时 [prefetchedDirPath] 变化会自动重来。
     */
    private fun prefetchThumbs(entries: List<Entry>, path: String) {
        if (prefetchedDirPath == path) return
        prefetchedDirPath = path
        val picks = prefetchCandidates(entries, 12)
        if (picks.isEmpty()) return
        for (e in picks) {
            val vp = e.vpath ?: pathState.childPath(e.name)
            prefetchImage(ctx, host.repo.thumbUrl(vp, 96), 96)
        }
    }

    /**
     * 应用当前的类型 / 大小 / 时间筛选后交给列表。
     *
     * 这里**不**做关键词过滤:文件页只有「搜索入口」,关键词检索在 SearchActivity 里完成;
     * 旧版把搜索历史写进一个没有输入框的隐藏 query 再在这里静默过滤,导致用户点一次历史词后
     * 每个目录都少文件且没有任何清除入口(A-01)。
     */
    fun filterFiles() {
        val rows = allRowsPrivate.filter { rowMatchesFilters(it) }
        applyAndSubmit(rows)
        // A-14:空态必须按「过滤后」的条数判定;否则筛选无结果时列表空白却不显示空态,像加载失败。
        headerState.filtered = rows.isEmpty() && allRowsPrivate.isNotEmpty()
        headerState.sortLabel = sortLabelText()
    }

    /** v1.8.0 类型 / 大小 / 时间筛选(委托 FileFilters 纯函数,便于单测)。 */
    internal fun rowMatchesFilters(row: ListRow): Boolean {
        if (row !is ListRow.FileRow) return true
        return FileFilters.matches(row.e, typeFilter, sizeFilter, timeFilter, System.currentTimeMillis())
    }

    internal fun sortLabelText(): String = sortLabel(ctx.resources, sortKey, sortAsc, hasActiveFilter())

    /** v1.8.0:媒体库按父文件夹分组(库根用库名,子目录用目录名)。 */
    internal fun groupByFolder(entries: List<Entry>): List<Pair<String, List<Entry>>> {
        val map = LinkedHashMap<String, MutableList<Entry>>()
        for (e in entries) {
            val vp = e.vpath ?: ""
            val parent = if (vp.isBlank()) "" else vp.substringBeforeLast('/', "")
            val label = host.libs.firstOrNull { parent == "/" + it.id }?.name
                ?: parent.substringAfterLast('/').ifBlank { ctx.getString(R.string.ft_root_dir) }
            map.getOrPut(label) { mutableListOf() }.add(e)
        }
        return map.map { it.key to (it.value as List<Entry>) }
    }

    internal fun renderCrumbs() {
        headerState.crumbs = pathState.crumbs.toList()
    }

    internal fun onRowOpen(row: ListRow) {
        // 多选模式:单击只切换勾选,不进入目录/打开文件。
        if (selecting) {
            if (row is ListRow.FileRow) toggleSelection(vpathOf(row.e))
            return
        }
        when (row) {
            is ListRow.Lib -> enterLib(row.lib)
            is ListRow.FileRow -> {
                val e = row.e
                val vpNow = e.vpath ?: pathState.childPath(e.name)
                host.launch { FavoritesStore.touchRecent(ctx, FavoritesStore.Ref(vpNow, e.name, e.isDir)) }
                if (e.isDir) {
                    val vp = e.vpath ?: pathState.childPath(e.name)
                    pathState.enterChild(e.name, vp)
                    loadDir()
                } else if (dualPane) {
                    // D1 双栏:单击文件先选中进右栏详情,再由详情栏的「预览 / 下载」决定动作
                    // 根目录下 childPath 返回空串,此时退回文件名(与 FilesList 行 key 的兜底一致)
                    selectForDetail(e, vpNow.ifEmpty { e.name })
                } else {
                    openFile(e)
                }
            }
        }
    }

    // ---------- 长按多选 ----------

    internal fun startSelection(row: ListRow) {
        val e = (row as? ListRow.FileRow)?.e ?: return
        selecting = true
        selectedVps.clear()
        selectedVps.add(vpathOf(e))
        renderSelection()
    }

    /** C6:顶栏「全选」——只选当前**列表里看得见**的行。
     *  评审 P1:以前取的是 `allRowsPrivate`(未过滤全集),开着类型/大小/时间筛选时会把看不见的文件也选上,
     *  接着「删除」就把用户没看到的文件一起删了。`listState.rows` 才是筛选 + 排序后真正渲染的行。 */
    internal fun selectAllFiles() {
        selectedVps.clear()
        selectedVps.addAll(listState.rows.filterIsInstance<ListRow.FileRow>().map { vpathOf(it.e) })
        // 当前目录没有可选行(例如存储库根)时退出选择态,避免顶栏与底部操作条同时消失。
        if (selectedVps.isEmpty()) exitSelection() else renderSelection()
    }

    internal fun toggleSelection(vp: String) {
        if (!selectedVps.remove(vp)) selectedVps.add(vp)
        renderSelection()
    }

    fun exitSelection() {
        if (!selecting && selectedVps.isEmpty()) return
        selecting = false
        selectedVps.clear()
        renderSelection()
    }

    internal fun renderSelection() {
        headerState.selectionCount = if (selecting) selectedVps.size else 0
        fabUpload?.visibility = if (selecting) View.GONE else View.VISIBLE
        // Compose 版本只改状态,勾选/徽标由重组刷新,不会重发缩略图请求。
        listState.selecting = selecting
        listState.selected = selectedVps.toSet()
    }

    /** 当前目录中真正被选中的条目(目录切换后自动忽略不存在的)。 */
    internal fun selectedEntries(): List<Entry> =
        allRowsPrivate.filterIsInstance<ListRow.FileRow>().map { it.e }
            .filter { vpathOf(it) in selectedVps }

    internal fun onRowMore(row: ListRow, anchor: View) {
        if (row !is ListRow.FileRow) return
        showRowActionsFor(row.e)
    }

    /** 打开压缩包内容预览(只读,不落盘;目录进入/返回由弹层内部处理)。 */
    internal fun openArchivePreview(vp: String, name: String) {
        host.sheets.show {
            ArchivePreviewSheet(
                state = ArchivePreviewState(
                    vpath = vp,
                    title = name,
                    load = { dir -> host.repo.archiveList(vp, dir) },
                ),
                onDismiss = { host.sheets.dismiss() },
            )
        }
    }

    /**
     * 打开一个条目的动作单。
     *
     * 文件页行内「⋯」、媒体页长按 / 行尾「⋯」(A-05)与搜索结果长按(A-06)共用这一套动作表,
     * 避免「两个列表两套语义」;调用方只需给出 [Entry](目录条目也带 vpath)。
     */
    fun showRowActionsFor(e: Entry) {
        // 收藏状态是 Room 查询,放协程里取,避免主线程同步 IO(ANR 风险);其余动作表构建都是纯内存。
        host.launch {
            val vp = e.vpath ?: pathState.childPath(e.name)
            val ext = e.name.substringAfterLast('.', "").lowercase()
            val playable = !e.isDir && (ext in FileKinds.VIDEO || ext in FileKinds.AUDIO)
                val offline = withContext(Dispatchers.IO) { OfflineStore.get(ctx, vp) }
            val actions = mutableListOf<Pair<String, () -> Unit>>()
            if (host.canWrite()) {
                actions += ctx.getString(R.string.action_rename) to { renameDialog(vp, e.name) }
                actions += ctx.getString(R.string.action_delete) to { deleteConfirm(vp, e) }
                actions += ctx.getString(R.string.vault_move_to) to { showDirPicker { dest -> transferEntry(vp, dest, move = true) } }
                actions += ctx.getString(R.string.vault_copy_to) to { showDirPicker { dest -> transferEntry(vp, dest, move = false) } }
                if (!e.isDir && !host.currentLibReadOnly()) actions += ctx.getString(R.string.action_move_to_vault) to { moveToVault(vp) }
                actions += ctx.getString(R.string.ft_share_link) to {
                    activity.startActivity(Intent(ctx, SharesActivity::class.java).apply {
                        putExtra(SharesActivity.EXTRA_INITIAL_VPATH, vp)
                    })
                }
            }
            // 仅文件:把存储库里的文件作为链接分享到对话空间(文件夹不显示)。
            if (!e.isDir) {
                actions += ctx.getString(R.string.ft_share_to_space) to { shareToSpace(vp) }
            }
            actions += ctx.getString(R.string.action_detail) to { FileDetailActivity.start(ctx, vp, e.name, e.size) }
            actions += ctx.getString(R.string.ft_download_zip) to { downloadZip(vp, e) }
            // 归档(ZIP / TAR / TAR.GZ / TGZ / GZ):内容预览只读即可用;解压需要写权限与可写目标目录。
            if (!e.isDir && FileFilters.isExtractableArchive(e.name)) {
                actions += ctx.getString(R.string.ft_archive_preview) to { openArchivePreview(vp, e.name) }
                if (host.canWrite()) {
                    actions += ctx.getString(R.string.ft_extract_to) to { showDirPicker { dest -> extractArchive(vp, e, dest) } }
                }
            }
            if (playable) {
                when (offline?.status) {
                    OfflineStore.ST_DONE -> actions += ctx.getString(R.string.ft_remove_offline) to { host.toggleOffline(vp, e) }
                    OfflineStore.ST_DOWNLOADING, OfflineStore.ST_PAUSED ->
                        actions += ctx.getString(R.string.ft_offline_downloading) to { host.toggleOffline(vp, e) }
                    else -> actions += ctx.getString(R.string.ft_cache_to_phone) to { host.toggleOffline(vp, e) }
                }
            }
            // M27:加入合集(任意登录角色,含 viewer;合集是自己的数据)
            actions += ctx.getString(R.string.ft_add_to_collection) to { CollectionPicker.show(host.sheets, host.scope, ctx, host.client, listOf(vp)) }
            // M27:媒体库排除(仅管理员;属于系统级写,与服务端 /api/libs/media-hide 守卫一致)
            if (ServerConfig.sessionRole == "admin") {
                val hidden = isMediaHidden(vp)
                actions += (if (hidden) ctx.getString(R.string.ft_restore_media) else ctx.getString(R.string.ft_hide_media)) to {
                    toggleMediaHide(vp, hidden = !hidden)
                }
            }
            val fav = ServerFavorites.isFavorite(ctx, host.client, vp)
            actions += (if (fav) ctx.getString(R.string.action_unfavorite) else ctx.getString(R.string.action_favorite)) to {
                host.launch {
                    val nowFav = ServerFavorites.toggle(ctx, host.client, FavoritesStore.Ref(vp, e.name, e.isDir))
                    host.toast(if (nowFav) ctx.getString(R.string.ft_favorited) else ctx.getString(R.string.vault_favorite_removed))
                }
            }
            showActionSheet(e.name, actions)
        }
    }


    // ---------- M27 媒体库排除(MediaHide) ----------










    internal fun openFile(e: Entry) = openFileAt(e, e.vpath ?: pathState.childPath(e.name))

    /** 按已解析好的完整 vpath 打开(双栏详情栏的「预览」走这里,避免路径二次推导出错)。 */
    internal fun openFileAt(e: Entry, vpath: String) {
        val vp = vpath   // P2:跨库搜索结果带绝对 vpath
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val transcode = setOf("avi", "rmvb", "rm", "flv", "wmv", "mpg", "mpeg", "vob", "asf", "ogv")
        try {
            when {
                ext in FileKinds.VIDEO || ext in FileKinds.AUDIO -> host.launch {
                    // 已离线缓存则直接播本地文件;字幕走服务端 /api/subtitle。
                val local = withContext(Dispatchers.IO) { OfflineStore.localFile(ctx, vp, touch = true) }
                    val sub = host.findSubtitle(vp)
                    val url = local?.let { "file://" + it.absolutePath } ?: host.repo.rawUrl(vp)
                    val (pl, idx) = host.playlistFor(vp)
                    host.startPlayer(url, e.name, vp, sub, pl, idx)
                }
                ext in transcode -> {
                    val (pl, idx) = host.playlistFor(vp)
                    host.startPlayer(host.repo.streamUrl(vp), e.name, vp, null, pl, idx)
                }
                ext in FileKinds.IMAGE ->
                    openImageGallery(vp, allRowsPrivate.mapNotNull { (it as? ListRow.FileRow)?.e })
                else -> {
                    host.startDownload(host.repo.rawUrl(vp, true), e.name, TransferStore.KIND_DOWNLOAD)
                }
            }
        } catch (_: Exception) {
            host.toast(ctx.getString(R.string.ft_no_app_to_open))
        }
    }

    /** 把一组图片交给应用内浏览器(左右滑动切换),currentVp 用于定位起始页。 */
    internal fun openImageGallery(currentVp: String, rows: List<Entry>) {
        val imgs = rows.filter {
            !it.isDir && it.name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE
        }
        if (imgs.isEmpty()) { host.toast(ctx.getString(R.string.ft_no_browsable_images)); return }
        val vpaths = ArrayList<String>()
        val names = ArrayList<String>()
        val urls = ArrayList<String>()
        for (e in imgs) {
            val vp = e.vpath ?: pathState.childPath(e.name)
            vpaths.add(vp)
            names.add(e.name)
            urls.add(host.repo.rawUrl(vp))
        }
        ImageActivity.start(ctx, vpaths, names, urls, vpaths.indexOf(currentVp).coerceAtLeast(0))
    }

    // ---------- 收藏 / 最近 / 搜索历史 / 筛选 ----------

    fun showFavoritesAndRecents() {
        // 只展示普通存储库(/libN/...)的数据:保险箱的收藏/最近由保险箱页面单独维护,
        // 这里再做一次路径过滤,避免历史版本残留数据混入普通界面。
        host.launch {
            val favs = ServerFavorites.list(ctx, host.client)
            val recentsRaw = FavoritesStore.recents(ctx).filter { it.vpath.startsWith("/lib") }
            if (favs.isEmpty() && recentsRaw.isEmpty()) { host.toast(ctx.getString(R.string.ft_no_favorites_recents)); return@launch }
            // 与首页一致:「不在媒体库展示」的文件不进「最近」「继续观看」
            val libs = withContext(Dispatchers.IO) {
                runCatching { host.repo.libs() }.getOrDefault(emptyList())
            }
            val recents = recentsRaw.filterNot { com.linnaspro.app.ui.home.isMediaHidden(libs, it.vpath) }
            // 服务端「最近播放」按账号保存,换设备也能接着看;失败则只展示本地记录。
            val played = withContext(Dispatchers.IO) {
                runCatching { host.repo.playbackRecent(20) }.getOrDefault(emptyList())
            }.filter { it.vpath.startsWith("/lib") }
                .filterNot { com.linnaspro.app.ui.home.isMediaHidden(libs, it.vpath) }
            fun open(r: FavoritesStore.Ref) {
                if (r.vpath.isNotBlank()) {
                    if (r.isDir) { pathState.clearCrumbs(); navigateTo(r.vpath) }
                    else openFile(Entry(r.name, false, 0L, 0L, r.vpath))
                }
            }
            val rows = mutableListOf<ListSheetRow>()
            val sections = mutableListOf<ListSheetSection>()
            if (favs.isNotEmpty()) {
                sections += ListSheetSection(ctx.getString(R.string.action_favorite))
                favs.forEach { r ->
                    rows += ListSheetRow(
                        title = r.name,
                        iconRes = R.drawable.ic_file,
                        onClick = { open(r) },
                    )
                }
            }
            if (recents.isNotEmpty()) {
                sections += ListSheetSection(ctx.getString(R.string.vault_recent))
                recents.forEach { r ->
                    rows += ListSheetRow(
                        title = r.name,
                        iconRes = R.drawable.ic_history,
                        onClick = { open(r) },
                    )
                }
            }
            if (played.isNotEmpty()) {
                sections += ListSheetSection(ctx.getString(R.string.ft_section_continue))
                played.forEach { p ->
                    val name = p.vpath.trimEnd('/').substringAfterLast('/').ifBlank { p.vpath }
                    val value = if (p.duration > 0) {
                        ctx.getString(R.string.ft_watched_progress, fmtClock(p.position), fmtClock(p.duration))
                    } else ctx.getString(R.string.ft_watched, fmtClock(p.position))
                    rows += ListSheetRow(
                        title = name,
                        subtitle = fmtRecentTime(p.updated),
                        value = value,
                        iconRes = R.drawable.ic_play,
                        onClick = { openFile(Entry(name, false, 0L, 0L, p.vpath)) },
                    )
                }
            }
            listSheet = ListSheetState(
                title = ctx.getString(R.string.vault_favorites_recent),
                sections = sections,
                rows = rows,
                closeLabel = ctx.getString(R.string.action_close),
                clearLabel = if (recents.isNotEmpty()) ctx.getString(R.string.vault_clear_recent) else null,
                onClear = if (recents.isNotEmpty()) {
                    {
                        host.launch {
                            FavoritesStore.clearRecents(ctx)
                            host.toast(ctx.getString(R.string.ft_recents_cleared))
                        }
                    }
                } else null,
            )
            installOverlayHost()
        }
    }

    /** 内容搜索:在服务端已索引的文本文件正文里搜关键词(需服务端内容索引开启)。 */
    fun showContentSearch() {
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.ft_content_search),
            subtitle = ctx.getString(R.string.ft_content_search_sub),
            hint = ctx.getString(R.string.ft_keyword_hint),
            // 关键词至少 2 个字:不满足就留在弹层里给提示,不要弹完就消失。
            validate = { q -> if (q.length < 2) ctx.getString(R.string.ft_need_two_chars) else null },
            confirmLabel = ctx.getString(R.string.action_search),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { raw ->
                val q = raw.trim()
                runContentSearch(q)
            },
        )
        installOverlayHost()
    }

    internal fun runContentSearch(q: String) {
        host.launch {
            val hits = try {
                host.repo.searchContent(q)
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.ft_search_failed, ErrorText.reason(ctx, e)))
                return@launch
            }
            listSheet = ListSheetState(
                title = ctx.getString(R.string.ft_search_result_title, q),
                subtitle = ctx.getString(R.string.ft_search_hits, hits.size),
                rows = hits.take(50).map { h ->
                    val snippet = h.snippets.firstOrNull()?.replace('\n', ' ')?.trim()
                    ListSheetRow(
                        title = h.name,
                        subtitle = snippet?.take(80) ?: h.vpath,
                        value = FileFormat.size(h.size),
                        iconRes = R.drawable.ic_file,
                        onClick = { openFile(Entry(h.name, false, h.size, 0L, h.vpath)) },
                    )
                },
                emptyText = if (hits.isEmpty()) ctx.getString(R.string.ft_search_no_hits) else null,
                closeLabel = ctx.getString(R.string.action_close),
            )
            installOverlayHost()
        }
    }

    fun showSearchHistory() {
        host.launch {
            val hist = FavoritesStore.searchHistory(ctx)
            if (hist.isEmpty()) { host.toast(ctx.getString(R.string.ft_no_search_history)); return@launch }
            listSheet = ListSheetState(
                title = ctx.getString(R.string.ft_search_history),
                rows = hist.map { q ->
                    // 历史词直接进搜索页并预填,不再写回一个隐形的本地过滤状态。
                    ListSheetRow(
                        title = q,
                        iconRes = R.drawable.ic_history,
                        onClick = { SearchActivity.start(ctx, q) },
                    )
                },
                closeLabel = ctx.getString(R.string.action_close),
                clearLabel = ctx.getString(R.string.action_clear),
                onClear = {
                    host.launch {
                        FavoritesStore.clearSearch(ctx)
                        host.toast(ctx.getString(R.string.ft_history_cleared))
                    }
                },
            )
            installOverlayHost()
        }
    }






    // ---------- v1.8.0 多选 + 批量操作 ----------

    /** 当前目录可选条目(文件与文件夹)。 */
    internal fun currentEntries(): List<Entry> =
        allRowsPrivate.mapNotNull { (it as? ListRow.FileRow)?.e }

    internal fun vpathOf(e: Entry): String = e.vpath ?: pathState.childPath(e.name)











    // ---------- 上传入队(宿主 FAB 上传回调走这里) ----------




    // ---------- 移动 / 复制 + 目录选择 ----------


    /**
     * 「移入保险箱」:先选保险箱内的目标文件夹,再确认导入。
     * 保险箱处于锁定状态时会用已保存的密码静默解锁,没有保存才弹密码框。
     */







    /** 轮询后台任务,完成/失败时给一条结果提示(导入/加密在服务端继续,不随页面退出中断)。 */
    internal suspend fun pollVaultTask(token: String, taskId: String) {
        while (true) {
            val t = try { host.repo.vaultTask(token, taskId) } catch (_: Exception) { return }
            val state = t.optString("state")
            if (state == "done" || state == "failed") {
                val fail = t.optJSONArray("errors")?.length() ?: 0
                host.toast(if (fail > 0) ctx.getString(R.string.ft_vault_import_failed_partial, fail) else ctx.getString(R.string.ft_vault_import_done))
                loadDir()
                return
            }
            kotlinx.coroutines.delay(800)
        }
    }

    /**
     * C6:通用目录选择对话框(跨 Tab:设置页备份目录、行内移动/复制/解压、批量移动/复制共用)。
     *
     * 数据(库列表 / 子目录)在这里异步加载,渲染交给 [DirPickerDialog]——与备份页的目录
     * 选择器是同一份实现。确认后回调虚拟路径(`/libId/...`),空串不会回调(确认键禁用)。
     */




    // ---------- 排序 / 视图 / 磁盘 ----------


    /**
     * AND-P-04:进入目录后一次性预取「继续观看」剩余分钟。
     *
     * 原实现是适配器每绑定一行就调 [PlaybackStore.remainingMin](内部 runBlocking 查库),
     * 滚动时主线程逐行 IO。改为后台一次批量查询,回到主线程刷新标签。
     */



    /**
     * 排序菜单:改走 Compose [ChoiceSheet](B2)。
     *
     * 原实现是 `PopupMenu(ctx, headerCompose)` —— View 层系统菜单,在 Compose 页面上是最后一块
     * 「风格不属于本应用」的浮层:圆角、字号、深浅主题都不跟令牌走,大字体下还会被系统截断。
     */





    // ---------- 小工具 ----------

    /** 统一的「更多」动作面板:改用 Sheet 视觉(拖动条 + 圆角卡片行),替代默认 PopupMenu 的突兀样式。 */
    /**
     * A-18 第一批:动作单改用 Compose 版 [ActionSheet],与文件页 / 媒体页的 Compose 列表同层,
     * 不再从 Compose 界面反向 new 一个 View 层 BottomSheetDialog。
     */

}
