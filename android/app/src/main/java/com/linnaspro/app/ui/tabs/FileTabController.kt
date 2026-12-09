package com.linnaspro.app.ui.tabs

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
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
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
import java.util.Locale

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
    private val host: TabHost,
) {

    private val activity get() = host.context as android.app.Activity
    private val ctx get() = host.context

    // ---------- 文件 Tab 状态(原 MainActivity 字段,行为 1:1) ----------

    /** 路径栈 / 面包屑(纯状态类,可单测)。 */
    val pathState = BrowsePathState()

    /** 当前行列表(宿主 playlistFor 读取)。 */
    val allRows: List<ListRow> get() = allRowsPrivate
    private var allRowsPrivate: List<ListRow> = emptyList()

    // 长按多选:长按任一文件进入选择模式,之后单击行勾选/取消。
    private var selecting = false
    private val selectedVps = linkedSetOf<String>()
    // 正在分享到对话空间的 vpath:防重复点击(每次调用另生成幂等 clientId)
    private val spaceSharing = mutableSetOf<String>()

    // 视图
    private lateinit var diskInfo: TextView
    private lateinit var headerCompose: ComposeView
    private lateinit var listCompose: ComposeView
    /** D1:大屏双栏的右栏详情容器(小屏该栏 GONE,状态仍可安全写入)。 */
    private lateinit var detailCompose: ComposeView

    /** D1:右栏详情状态(选中文件 / 空态)。 */
    val detailState = FileDetailPaneState()

    /** D1:当前是否处于「左列表 + 右详情」双栏,由宿主按屏幕尺寸设置。 */
    private var dualPane = false

    /** 文件列表 / 网格的状态(Compose 渲染,见 ui/files/FilesList.kt)。 */
    private val listState = FilesListState()

    /** 文件 Tab 顶部区(面包屑/全库/排序/视图/搜索)、空状态与多选条的状态。 */
    private val headerState = FilesHeaderState()

    private var viewMode = "list"
    private var sortKey = "name"
    private var sortAsc = true
    // v1.8.0 文件列表筛选(类型/大小/时间)
    private var typeFilter = "all"   // all/dir/video/image/audio/archive/other
    private var sizeFilter = "all"   // all/lt10m/b10_100m/b100m_1g/gt1g
    private var timeFilter = "all"   // all/today/7d/30d

    /** 上传 FAB(宿主持有其点击回调,控制器只改可见性)。 */
    var fabUpload: View? = null

    private val handler = Handler(Looper.getMainLooper())

    // C6:通用目录选择对话框(批量移动/复制、行内移动/复制/解压、设置页备份目录共用)。
    // 状态留在控制器里,渲染由 activity 根部的浮层 ComposeView 负责——切 Tab 也能弹。
    private var dirPicker by mutableStateOf<DirPickerState?>(null)
    /** A-18 第一批:Compose 版动作单状态(与 dirPicker 共用 activity 根部的浮层宿主)。 */
    private var actionSheet by mutableStateOf<ActionSheetState?>(null)
    private var inputSheet by mutableStateOf<InputSheetState?>(null)
    private var confirmSheet by mutableStateOf<ConfirmSheetState?>(null)
    private var choiceSheet by mutableStateOf<ChoiceSheetState?>(null)
    private var infoSheet by mutableStateOf<InfoSheetState?>(null)
    private var listSheet by mutableStateOf<ListSheetState?>(null)
    private var dirPickerOnPick: ((String) -> Unit)? = null
    private var pickerHost: ComposeView? = null

    /** AND-P-04:当前目录的「剩余分钟」预取结果(vpath → 分钟);适配器只读这里。 */
    private var resumeLabels: Map<String, Int> = emptyMap()

    /** 预取序号:目录快速切换时丢弃过期的预取结果。 */
    private var resumeGen = 0

    /** 目录列表请求代号:每次 loadDir/showRoot 自增,回来的响应代号不等于当前值就丢弃。
     *  评审 P1:以前快速切目录时,先发出的旧响应可能后到并覆盖新目录内容(甚至让 header 路径与列表不一致)。 */
    private var dirGen = 0

    /** 是否在存储库根目录(宿主 FAB / 上传判定用)。 */
    val atRoot: Boolean get() = pathState.atRoot

    /** 绑定视图与交互。替代原 onCreate 里的文件段落。 */
    fun bind(root: View) {
        diskInfo = root.findViewById(R.id.diskInfo)
        headerCompose = root.findViewById(R.id.files_header_compose)
        listCompose = root.findViewById(R.id.files_list_compose)
        detailCompose = root.findViewById(R.id.files_detail_compose)
        installHeaderChrome(root)
        installFilesList()
        // 评审 #4 残余:右栏详情只在双栏(平板 / 大屏)才可见,单栏手机上首帧不组合它,
        // 由 setDualPane(true) / selectForDetail() 触发 ensureDetailPane()。
        setupSortView()
        installOverlayHost()
    }

    /** 文件列表 / 网格:Compose 渲染,状态驱动(Phase B③-5b)。 */
    private fun installFilesList() {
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
    private var detailPaneInstalled = false

    /** 按需装配右栏详情(单栏手机上永远不装配,省掉首帧一次整套组合)。 */
    private fun ensureDetailPane() {
        if (detailPaneInstalled) return
        detailPaneInstalled = true
        installDetailPane()
    }

    private fun installDetailPane() {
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
    private fun selectForDetail(e: Entry, vp: String) {
        ensureDetailPane()
        detailState.show(e, vp)
        listState.detailVpath = vp
    }

    private fun clearDetail() {
        detailState.clear()
        listState.detailVpath = null
    }

    /** 文件页根视图的三个跨库入口(设计稿放在库卡下方)。 */
    /** 「我的收藏与合集」合并入口:跳专门的二级页(1.9.76 反馈,顶部两栏切换)。 */
    private fun showFavoritesAndCollections() {
        com.linnaspro.app.FavColActivity.start(host.context)
    }

    private fun openExtra(extra: FilesExtra) {
        when (extra) {
            FilesExtra.FavoriteCollections -> showFavoritesAndCollections()
            FilesExtra.Favorites -> showFavoritesAndRecents()
            // 合集统一走 FavCol 页的合集 tab(旧的 CollectionsActivity 只按视频类型展开,
            // 合集里放文件夹时会显示「暂无视频」,看起来像没有内容)。
            FilesExtra.Collections -> com.linnaspro.app.FavColActivity.start(host.context, collectionsTab = true)
            FilesExtra.Shares ->
                host.context.startActivity(android.content.Intent(host.context, SharesActivity::class.java))
            FilesExtra.Trash ->
                host.context.startActivity(android.content.Intent(host.context, com.linnaspro.app.TrashActivity::class.java))
        }
    }

    /** 顶部工具条(面包屑/排序/视图/搜索)与空状态、多选条:一次装配,状态驱动。 */
    /** P5:内容第一项滚出视口后为 true,头部收窄 + 毛玻璃底。 */
    private val headerCollapsed = androidx.compose.runtime.mutableStateOf(false)

    private fun installHeaderChrome(root: View) {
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

    private var pendingRestore: String? = null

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
    private fun applyPendingRestore() {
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
                withContext(Dispatchers.Main) {
                    // 用户已切到别的目录/回到根:这份响应过期,直接丢弃。
                    if (gen != dirGen) return@withContext
                    allRowsPrivate = resp.entries.map { ListRow.FileRow(it) }
                    filterFiles()
                    renderCrumbs()
                }
            } catch (e: Exception) {
                if (gen == dirGen) host.toast(ctx.getString(R.string.ft_load_failed, e.message ?: ""))
            }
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
    private fun rowMatchesFilters(row: ListRow): Boolean {
        if (row !is ListRow.FileRow) return true
        return FileFilters.matches(row.e, typeFilter, sizeFilter, timeFilter, System.currentTimeMillis())
    }

    private fun sortLabelText(): String = sortLabel(ctx.resources, sortKey, sortAsc, hasActiveFilter())

    /** v1.8.0:媒体库按父文件夹分组(库根用库名,子目录用目录名)。 */
    private fun groupByFolder(entries: List<Entry>): List<Pair<String, List<Entry>>> {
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

    private fun renderCrumbs() {
        headerState.crumbs = pathState.crumbs.toList()
    }

    private fun onRowOpen(row: ListRow) {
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

    private fun startSelection(row: ListRow) {
        val e = (row as? ListRow.FileRow)?.e ?: return
        selecting = true
        selectedVps.clear()
        selectedVps.add(vpathOf(e))
        renderSelection()
    }

    /** C6:顶栏「全选」——只选当前**列表里看得见**的行。
     *  评审 P1:以前取的是 `allRowsPrivate`(未过滤全集),开着类型/大小/时间筛选时会把看不见的文件也选上,
     *  接着「删除」就把用户没看到的文件一起删了。`listState.rows` 才是筛选 + 排序后真正渲染的行。 */
    private fun selectAllFiles() {
        selectedVps.clear()
        selectedVps.addAll(listState.rows.filterIsInstance<ListRow.FileRow>().map { vpathOf(it.e) })
        // 当前目录没有可选行(例如存储库根)时退出选择态,避免顶栏与底部操作条同时消失。
        if (selectedVps.isEmpty()) exitSelection() else renderSelection()
    }

    private fun toggleSelection(vp: String) {
        if (!selectedVps.remove(vp)) selectedVps.add(vp)
        renderSelection()
    }

    fun exitSelection() {
        if (!selecting && selectedVps.isEmpty()) return
        selecting = false
        selectedVps.clear()
        renderSelection()
    }

    private fun renderSelection() {
        headerState.selectionCount = if (selecting) selectedVps.size else 0
        fabUpload?.visibility = if (selecting) View.GONE else View.VISIBLE
        // Compose 版本只改状态,勾选/徽标由重组刷新,不会重发缩略图请求。
        listState.selecting = selecting
        listState.selected = selectedVps.toSet()
    }

    /** 当前目录中真正被选中的条目(目录切换后自动忽略不存在的)。 */
    private fun selectedEntries(): List<Entry> =
        allRowsPrivate.filterIsInstance<ListRow.FileRow>().map { it.e }
            .filter { vpathOf(it) in selectedVps }

    private fun onRowMore(row: ListRow, anchor: View) {
        if (row !is ListRow.FileRow) return
        showRowActionsFor(row.e)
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
            // 归档解压(ZIP / TAR / TAR.GZ / TGZ / GZ):需要写权限与可写目标目录。
            if (!e.isDir && host.canWrite() && FileFilters.isExtractableArchive(e.name)) {
                actions += ctx.getString(R.string.ft_extract_to) to { showDirPicker { dest -> extractArchive(vp, e, dest) } }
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

    /** 把文件作为链接分享到对话空间;失败时展示服务端返回的可读消息。 */
    private fun shareToSpace(vp: String) {
        if (!spaceSharing.add(vp)) return
        host.launch {
            try {
                host.repo.shareSpaceFile(vp, clientId = UUID.randomUUID().toString())
                host.toast(ctx.getString(R.string.ft_shared_to_space))
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.vc_share_failed, e.message ?: ctx.getString(R.string.vc_unknown)))
            } finally {
                spaceSharing.remove(vp)
            }
        }
    }

    // ---------- M27 媒体库排除(MediaHide) ----------

    /** vp 形如 /libId/rel/path;服务端 MediaHide 存相对库根路径(正斜杠),精确或目录前缀命中。 */
    private fun isMediaHidden(vp: String): Boolean {
        val libId = vp.trimStart('/').substringBefore('/')
        val lib = host.libs.firstOrNull { it.id == libId } ?: return false
        if (lib.mediaHide.isEmpty()) return false
        val rel = "/" + vp.trimStart('/').substringAfter('/', "")
        return lib.mediaHide.any { h ->
            val hh = if (h.startsWith('/')) h else "/$h"
            hh == rel || rel.startsWith("$hh/")
        }
    }

    /** 切换单条目的媒体库排除;成功后刷新库配置并重载当前目录以更新徽标。 */
    private fun toggleMediaHide(vp: String, hidden: Boolean) {
        host.launch {
            val ok = runCatching { host.repo.mediaHide(vp, hidden) }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                if (ok) {
                    host.toast(if (hidden) ctx.getString(R.string.ft_media_hidden_ok) else ctx.getString(R.string.ft_media_restored_ok))
                    refreshLibs { if (!pathState.atRoot) loadDir() else showRoot() }
                } else {
                    host.toast(ctx.getString(R.string.ft_need_admin))
                }
            }
        }
    }

    /** 批量切换媒体库排除。 */
    private fun batchMediaHide(vps: List<String>, hidden: Boolean) {
        host.launch {
            var ok = 0
            var fail = 0
            for (vp in vps) {
                if (withContext(Dispatchers.IO) { runCatching { host.repo.mediaHide(vp, hidden) }.getOrDefault(false) }) ok++ else fail++
            }
            withContext(Dispatchers.Main) {
                host.toast(if (fail > 0) ctx.getString(R.string.ft_batch_ok_failed, ok, fail) else ctx.getString(R.string.ft_batch_ok, ok))
                exitSelection()
                refreshLibs { if (!pathState.atRoot) loadDir() else showRoot() }
            }
        }
    }

    /** 仅刷新库配置(不重连),用于 media-hide 等改动后更新本地缓存与徽标。 */
    private fun refreshLibs(onDone: (() -> Unit)? = null) {
        host.launch {
            val loaded = host.fetchLibs()
            withContext(Dispatchers.Main) {
                loaded?.let { /* 宿主已更新 libs */ }
                onDone?.invoke()
            }
        }
    }

    private fun downloadZip(vp: String, e: Entry) {
        val base = (if (e.isDir) e.name else e.name.substringBeforeLast('.')).ifBlank { ctx.getString(R.string.action_download) }
        val zipName = "$base.zip"
        host.startDownload(host.repo.zipUrl(listOf(vp), zipName), zipName, TransferStore.KIND_ZIP)
    }

    /** 去掉归档扩展名作为解压子文件夹名,并替换 Windows 非法字符。 */
    private fun archiveFolderName(name: String): String {
        val lower = name.lowercase()
        val cut = when {
            lower.endsWith(".tar.gz") -> name.length - 7
            lower.endsWith(".tgz") || lower.endsWith(".zip") || lower.endsWith(".tar") -> name.length - 4
            lower.endsWith(".gz") -> name.length - 3
            else -> name.length
        }
        val base = name.substring(0, cut)
            .replace(Regex("[<>:\"/\\\\|?*\\u0000-\\u001f]"), "_")
            .trim()
            .trimEnd('.', ' ')
        return base.ifBlank { ctx.getString(R.string.ft_extract_result) }.take(100)
    }

    /** 归档解压到指定目录下的同名子文件夹,后台任务轮询进度。 */
    private fun extractArchive(vp: String, e: Entry, dest: String) {
        val subdir = archiveFolderName(e.name)
        host.launch {
            val id = try {
                host.repo.archiveExtract(vp, dest, subdir)
            } catch (ex: Exception) {
                host.toast(ctx.getString(R.string.ft_extract_failed, ex.message ?: ctx.getString(R.string.vc_unknown)))
                return@launch
            }
            host.toast(ctx.getString(R.string.ft_extract_started, subdir))
            var lastReport = 0L
            while (true) {
                kotlinx.coroutines.delay(800)
                val st = try {
                    host.repo.archiveExtractStatus(id)
                } catch (ex: Exception) {
                    host.toast(ctx.getString(R.string.ft_extract_status_failed, ex.message ?: ctx.getString(R.string.vc_unknown)))
                    return@launch
                }
                when (st.state) {
                    "running" -> {
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 5000) {
                            lastReport = now
                            host.toast(ctx.getString(R.string.ft_extracting, st.done, st.total))
                        }
                    }
                    "done" -> {
                        host.toast(ctx.getString(R.string.ft_extract_done, st.done))
                        loadDir()
                        return@launch
                    }
                    "canceled" -> {
                        host.toast(ctx.getString(R.string.ft_extract_cancelled))
                        return@launch
                    }
                    else -> {
                        host.toast(st.error.ifBlank { ctx.getString(R.string.ft_extract_failed_plain) })
                        return@launch
                    }
                }
            }
        }
    }

    /** P1:/api/info 详情弹窗(文件夹给递归统计,媒体给 ffprobe 技术信息),改为分组 Sheet。 */
    private fun showInfoDialog(vp: String, e: Entry) {
        host.launch {
            val info = try {
                host.repo.info(vp)
            } catch (ex: Exception) {
                host.toast(ctx.getString(R.string.ft_info_read_failed, ex.message ?: ""))
                return@launch
            }
            val fileRows = mutableListOf(
                InfoRow(ctx.getString(R.string.label_path), info.path, mono = true),
                InfoRow(
                    ctx.getString(R.string.label_kind),
                    if (info.isDir) ctx.getString(R.string.files_folder)
                    else info.kind.ifBlank { info.ext.ifBlank { ctx.getString(R.string.label_file) } },
                ),
            )
            if (!info.isDir) fileRows += InfoRow(ctx.getString(R.string.label_size), FileFormat.size(info.size))
            fileRows += InfoRow(ctx.getString(R.string.label_modified), FileFormat.date(info.modTime))
            if (info.isDir) {
                fileRows += InfoRow(ctx.getString(R.string.label_contains), ctx.getString(R.string.ft_contains_value, info.files, info.dirs))
                fileRows += InfoRow(ctx.getString(R.string.ft_total_size), FileFormat.size(info.totalBytes))
            }
            val sections = mutableListOf(InfoSection(ctx.getString(R.string.label_file), fileRows))
            // 仅当存在媒体技术信息时才显示「媒体」分组,避免给普通文件塞空行
            val hasMedia = (info.width > 0 && info.height > 0) || info.duration > 0 || info.fps > 0 ||
                info.bitRate > 0 || info.videoCodec.isNotBlank() || info.audioCodec.isNotBlank()
            if (hasMedia) {
                val mediaRows = mutableListOf<InfoRow>()
                if (info.width > 0 && info.height > 0) mediaRows += InfoRow(ctx.getString(R.string.ft_resolution), "${info.width}×${info.height}")
                if (info.duration > 0) mediaRows += InfoRow(ctx.getString(R.string.ft_duration), fmtDuration(info.duration.toLong()))
                if (info.fps > 0) mediaRows += InfoRow(ctx.getString(R.string.ft_frame_rate), String.format(Locale.US, "%.2f", info.fps) + " fps")
                if (info.bitRate > 0) mediaRows += InfoRow(ctx.getString(R.string.ft_bitrate), "${info.bitRate / 1000} kbps")
                if (info.videoCodec.isNotBlank()) mediaRows += InfoRow(ctx.getString(R.string.ft_video_codec), info.videoCodec)
                if (info.audioCodec.isNotBlank()) mediaRows += InfoRow(ctx.getString(R.string.ft_audio_codec), info.audioCodec)
                sections += InfoSection(ctx.getString(R.string.ft_section_media), mediaRows)
            }
            infoSheet = InfoSheetState(
                title = info.name.ifBlank { e.name },
                subtitle = if (info.isDir) ctx.getString(R.string.vault_folder_details) else ctx.getString(R.string.vault_file_details),
                sections = sections,
                closeLabel = ctx.getString(R.string.action_close),
            )
            installOverlayHost()
        }
    }

    private fun fmtDuration(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun openFile(e: Entry) = openFileAt(e, e.vpath ?: pathState.childPath(e.name))

    /** 按已解析好的完整 vpath 打开(双栏详情栏的「预览」走这里,避免路径二次推导出错)。 */
    private fun openFileAt(e: Entry, vpath: String) {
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
    private fun openImageGallery(currentVp: String, rows: List<Entry>) {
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

    /** 秒级时间戳 → MM-dd HH:mm,用于「继续观看」最后播放时间。 */
    private fun fmtRecentTime(sec: Long): String =
        if (sec <= 0) "-" else java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(sec * 1000))

    /** 秒 → mm:ss / h:mm:ss,用于「继续观看」进度。 */
    private fun fmtClock(sec: Double): String {
        val total = sec.toLong().coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
    }

    /** 内容搜索:在服务端已索引的文本文件正文里搜关键词(需服务端内容索引开启)。 */
    fun showContentSearch() {
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.ft_content_search),
            subtitle = ctx.getString(R.string.ft_content_search_sub),
            hint = ctx.getString(R.string.ft_keyword_hint),
            confirmLabel = ctx.getString(R.string.action_search),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { raw ->
                val q = raw.trim()
                if (q.length < 2) {
                    host.toast(ctx.getString(R.string.ft_need_two_chars))
                } else {
                    inputSheet = null
                    runContentSearch(q)
                }
            },
        )
        installOverlayHost()
    }

    private fun runContentSearch(q: String) {
        host.launch {
            val hits = try {
                host.repo.searchContent(q)
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.ft_search_failed, e.message ?: ""))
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

    fun chooseTypeFilter() {
        val keys = arrayOf("all", "dir", "video", "image", "audio", "archive", "other")
        val names = arrayOf(ctx.getString(R.string.media_all), ctx.getString(R.string.ft_filter_dirs_only), ctx.getString(R.string.media_video), ctx.getString(R.string.media_image), ctx.getString(R.string.media_music), ctx.getString(R.string.ft_filter_archives), ctx.getString(R.string.ft_filter_other))
        choiceSheet = ChoiceSheetState(
            title = ctx.getString(R.string.ft_filter_by_kind),
            options = keys.mapIndexed { i, k ->
                ChoiceOption(names[i], checked = typeFilter == k) { typeFilter = k; filterFiles() }
            },
            closeLabel = ctx.getString(R.string.action_cancel),
        )
        installOverlayHost()
    }

    fun chooseSizeFilter() {
        val keys = arrayOf("all", "lt10m", "b10_100m", "b100m_1g", "gt1g")
        val names = arrayOf(ctx.getString(R.string.media_all), ctx.getString(R.string.ft_size_small), ctx.getString(R.string.ft_size_medium), ctx.getString(R.string.ft_size_large), ctx.getString(R.string.ft_size_huge))
        choiceSheet = ChoiceSheetState(
            title = ctx.getString(R.string.ft_filter_by_size),
            options = keys.mapIndexed { i, k ->
                ChoiceOption(names[i], checked = sizeFilter == k) { sizeFilter = k; filterFiles() }
            },
            closeLabel = ctx.getString(R.string.action_cancel),
        )
        installOverlayHost()
    }

    fun chooseTimeFilter() {
        val keys = arrayOf("all", "today", "7d", "30d")
        val names = arrayOf(ctx.getString(R.string.media_all), ctx.getString(R.string.audit_today), ctx.getString(R.string.ft_time_week), ctx.getString(R.string.ft_time_month))
        choiceSheet = ChoiceSheetState(
            title = ctx.getString(R.string.ft_filter_by_time),
            options = keys.mapIndexed { i, k ->
                ChoiceOption(names[i], checked = timeFilter == k) { timeFilter = k; filterFiles() }
            },
            closeLabel = ctx.getString(R.string.action_cancel),
        )
        installOverlayHost()
    }

    fun hasActiveFilter(): Boolean =
        typeFilter != "all" || sizeFilter != "all" || timeFilter != "all"

    /** 清除类型/大小/时间筛选并刷新。 */
    fun clearFilters() {
        typeFilter = "all"; sizeFilter = "all"; timeFilter = "all"
        filterFiles()
    }

    // ---------- v1.8.0 多选 + 批量操作 ----------

    /** 当前目录可选条目(文件与文件夹)。 */
    private fun currentEntries(): List<Entry> =
        allRowsPrivate.mapNotNull { (it as? ListRow.FileRow)?.e }

    private fun vpathOf(e: Entry): String = e.vpath ?: pathState.childPath(e.name)

    private fun showBatchActions(picked: List<Entry>) {
        val vps = picked.map { vpathOf(it) }
        val items = mutableListOf<ActionItem>()
        items += ActionItem(ctx.getString(R.string.batch_zip), iconRes = R.drawable.ic_download) { batchZip(picked) }
        if (host.canWrite()) {
            items += ActionItem(ctx.getString(R.string.action_delete), destructive = true, iconRes = R.drawable.ic_trash_bin) { confirmBatchDelete(picked) }
            items += ActionItem(ctx.getString(R.string.batch_move), iconRes = R.drawable.ic_folder) { showDirPicker { dest -> batchTransfer(vps, dest, move = true) } }
            items += ActionItem(ctx.getString(R.string.batch_copy), iconRes = R.drawable.ic_folder) { showDirPicker { dest -> batchTransfer(vps, dest, move = false) } }
            if (!host.currentLibReadOnly() && picked.any { !it.isDir }) {
                items += ActionItem(ctx.getString(R.string.action_move_to_vault), iconRes = R.drawable.ic_lock) { confirmBatchVault(picked.filter { !it.isDir }) }
            }
        }
        // M27:加入合集
        items += ActionItem(ctx.getString(R.string.ft_add_to_collection_plain), iconRes = R.drawable.ic_folder_add) { CollectionPicker.show(host.sheets, host.scope, ctx, host.client, vps) }
        // M27:批量媒体库排除(仅管理员)
        if (ServerConfig.sessionRole == "admin") {
            items += ActionItem(ctx.getString(R.string.ft_hide_media), iconRes = R.drawable.ic_folder) { batchMediaHide(vps, hidden = true) }
            items += ActionItem(ctx.getString(R.string.ft_restore_media), iconRes = R.drawable.ic_folder) { batchMediaHide(vps, hidden = false) }
        }
        items += ActionItem(ctx.getString(R.string.batch_offline), iconRes = R.drawable.ic_download) { batchOffline(picked) }
        // V6:单选时长按菜单也能进「文件详情」页(与行内 ⋯ → 详情一致)。
        if (picked.size == 1) {
            val single = picked[0]
            items += ActionItem(ctx.getString(R.string.action_detail), iconRes = R.drawable.ic_info) {
                exitSelection()
                FileDetailActivity.start(ctx, vps[0], single.name, single.size)
            }
        }
        actionSheet = ActionSheetState(
            title = ctx.getString(R.string.files_selected_count, picked.size),
            items = items,
        )
        installOverlayHost()
    }

    /** C6:批量打包下载——服务端流式打 ZIP,客户端走下载通道(服务端没有「打包到目录」接口)。 */
    private fun batchZip(picked: List<Entry>) {
        if (picked.isEmpty()) return
        val vps = picked.map { vpathOf(it) }
        val zipName = pathState.zipName(picked.size, picked[0].name)
        host.startDownload(host.repo.zipUrl(vps, zipName), zipName, TransferStore.KIND_ZIP)
        exitSelection()
    }

    private fun confirmBatchDelete(picked: List<Entry>) {
        if (!host.canWrite()) { host.toast(ctx.getString(R.string.ft_readonly_no_delete)); return }
        confirmSheet = ConfirmSheetState(
            title = ctx.getString(R.string.ft_batch_delete_title, picked.size),
            subtitle = ctx.getString(R.string.ft_batch_delete_sub),
            confirmLabel = ctx.getString(R.string.action_delete),
            cancelLabel = ctx.getString(R.string.action_cancel),
            destructive = true,
            onConfirm = {
            host.launch {
                var ok = 0
                var fail = 0
                for (e in picked) {
                    try {
                        host.repo.delete(vpathOf(e))
                        ok++
                    } catch (_: Exception) {
                        fail++
                    }
                }
                host.toast(ctx.getString(R.string.batch_done_count, ctx.getString(R.string.action_delete), ok))
                if (fail > 0) host.toast(ctx.getString(R.string.batch_failed_count, fail))
                exitSelection()
                loadDir()
            }
            },
        )
        installOverlayHost()
    }

    private fun batchTransfer(vps: List<String>, dest: String, move: Boolean) {
        host.launch {
            try {
                if (move) host.repo.move(vps, dest) else host.repo.copy(vps, dest)
                val verb = ctx.getString(if (move) R.string.vault_move_verb else R.string.vault_copy_verb)
                host.toast(ctx.getString(R.string.batch_done_count, verb, vps.size))
                exitSelection()
                loadDir()
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.ft_batch_failed, e.message ?: ""))
            }
        }
    }

    private fun batchOffline(picked: List<Entry>) {
        val files = picked.filter { !it.isDir }
        if (files.isEmpty()) { host.toast(ctx.getString(R.string.ft_only_files_offline)); return }
        host.launch {
            var started = 0
            for (e in files) {
                if (OfflineDownloader.start(ctx, vpathOf(e), e.name, e.size)) started++
            }
            host.toast(ctx.getString(R.string.ft_added_offline_n, started))
            exitSelection()
            host.selectTab(3)
            host.refreshTransfers()
        }
    }

    fun mkdirDialog() {
        if (pathState.atRoot) { host.toast(ctx.getString(R.string.ft_enter_library_first)); return }
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.vault_new_folder),
            subtitle = pathState.path,
            hint = ctx.getString(R.string.vault_folder_name),
            emptyError = ctx.getString(R.string.vault_name_empty),
            confirmLabel = ctx.getString(R.string.action_create),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { name -> inputSheet = null; doMkdir(name) },
        )
        installOverlayHost()
    }

    private fun doMkdir(name: String) {
        host.launch {
            try {
                host.repo.mkdir(pathState.childPath(name))
                loadDir()
            } catch (e: Exception) { host.toast(ctx.getString(R.string.vault_failed_generic, e.message ?: "")) }
        }
    }

    private fun renameDialog(vp: String, oldName: String) {
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.action_rename),
            subtitle = ctx.getString(R.string.vault_rename_hint),
            hint = ctx.getString(R.string.vault_new_name),
            initial = oldName,
            emptyError = ctx.getString(R.string.vault_name_empty),
            confirmLabel = ctx.getString(R.string.action_ok),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { name -> inputSheet = null; doRename(vp, name) },
        )
        installOverlayHost()
    }

    private fun doRename(vp: String, name: String) {
        host.launch {
            try {
                host.repo.rename(vp, name)
                loadDir()
            } catch (e: Exception) { host.toast(ctx.getString(R.string.vault_failed_generic, e.message ?: "")) }
        }
    }

    private fun deleteConfirm(vp: String, e: Entry) {
        confirmSheet = ConfirmSheetState(
            title = ctx.getString(R.string.ft_delete_title, e.name),
            subtitle = ctx.getString(R.string.ft_delete_sub),
            confirmLabel = ctx.getString(R.string.action_delete),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = {
                host.launch {
                    try {
                        host.repo.delete(vp)
                        loadDir(); host.toast(ctx.getString(R.string.state_deleted))
                    } catch (ex: Exception) { host.toast(ctx.getString(R.string.vault_failed_generic, ex.message ?: "")) }
                }
            },
        )
        installOverlayHost()
    }

    // ---------- 上传入队(宿主 FAB 上传回调走这里) ----------

    fun enqueueUpload(uri: Uri) {
        val name = queryName(uri) ?: "file_${System.currentTimeMillis()}"
        val size = querySize(uri)
        UploadService.startUpload(ctx, uri, name, size, pathState.path)
        host.toast(ctx.getString(R.string.ft_queued_upload, name))
        host.refreshTransfers()
    }

    private fun queryName(uri: Uri): String? = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    }

    private fun querySize(uri: Uri): Long = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.SIZE)
        if (i >= 0 && c.moveToFirst()) c.getLong(i) else 0L
    } ?: 0L

    // ---------- 移动 / 复制 + 目录选择 ----------

    private fun transferEntry(vp: String, dest: String, move: Boolean) {
        if (dest == pathState.path.trimEnd('/')) { host.toast(ctx.getString(R.string.ft_already_here)); return }
        host.launch {
            try {
                if (move) host.repo.move(listOf(vp), dest) else host.repo.copy(listOf(vp), dest)
                host.toast(if (move) ctx.getString(R.string.ft_moved) else ctx.getString(R.string.ft_copied))
                loadDir()
            } catch (e: Exception) { host.toast(ctx.getString(R.string.vault_failed_generic, e.message ?: "")) }
        }
    }

    /**
     * 「移入保险箱」:先选保险箱内的目标文件夹,再确认导入。
     * 保险箱处于锁定状态时会用已保存的密码静默解锁,没有保存才弹密码框。
     */
    fun moveToVault(vp: String) = startVaultMove(listOf(vp))

    private fun confirmBatchVault(files: List<Entry>) {
        if (files.isEmpty()) return
        startVaultMove(files.map { vpathOf(it) })
    }

    private fun startVaultMove(vps: List<String>) {
        if (vps.isEmpty()) return
        withVaultToken { token ->
            showVaultTargetPicker(token) { dest ->
                host.sheets.show {
                    ConfirmSheet(
                        ConfirmSheetState(
                            title = ctx.getString(R.string.action_move_to_vault),
                            subtitle = ctx.getString(
                                R.string.ft_vault_move_sub,
                                vps.size,
                                dest.ifBlank { ctx.getString(R.string.ft_root_dir) },
                            ),
                            confirmLabel = ctx.getString(R.string.ft_confirm_move_in),
                            cancelLabel = ctx.getString(R.string.action_cancel),
                            destructive = false,
                            onConfirm = { importToVault(token, vps, dest) },
                        ),
                        onDismiss = { host.sheets.dismiss() },
                    )
                }
            }
        }
    }

    /** 有 token 就直接用;否则用保存的密码静默解锁;再不行才弹密码框。 */
    private fun withVaultToken(action: (String) -> Unit) {
        val cur = VaultSession.token()
        if (!cur.isNullOrBlank()) { action(cur); return }
        val saved = BiometricGate.loadSecret(ctx, VaultSession.passwordKey())
        if (!saved.isNullOrBlank()) {
            host.launch {
                val tok = try {
                    host.repo.vaultUnlock(saved)
                } catch (_: Exception) { "" }
                if (tok.isNotBlank()) {
                    VaultSession.unlock(ctx, tok)
                    action(tok)
                } else {
                    askVaultPassword(action)
                }
            }
            return
        }
        askVaultPassword(action)
    }

    private fun askVaultPassword(action: (String) -> Unit) {
        inputSheet = InputSheetState(
            title = ctx.getString(R.string.vault_unlock),
            subtitle = ctx.getString(R.string.ft_unlock_vault_sub),
            hint = ctx.getString(R.string.vault_password_label),
            password = true,
            emptyError = ctx.getString(R.string.ft_enter_password),
            confirmLabel = ctx.getString(R.string.action_unlock),
            cancelLabel = ctx.getString(R.string.action_cancel),
            onConfirm = { pw ->
                inputSheet = null
                host.launch {
                    val tok = try {
                        host.repo.vaultUnlock(pw)
                    } catch (e: Exception) {
                        host.toast(ctx.getString(R.string.vault_unlock_failed, e.message ?: ""))
                        return@launch
                    }
                    if (tok.isBlank()) { host.toast(ctx.getString(R.string.ft_wrong_password)); return@launch }
                    VaultSession.unlock(ctx, tok)
                    if (BiometricGate.isEnabled(ctx)) {
                        BiometricGate.saveSecret(ctx, VaultSession.passwordKey(), pw)
                    }
                    action(tok)
                }
            },
        )
        installOverlayHost()
    }

    /** 保险箱内目录选择器(只列文件夹),返回相对保险箱根的路径。A-18 第五批:改用 Compose 单选弹层。 */
    private fun showVaultTargetPicker(token: String, onPick: (String) -> Unit) {
        fun load(path: String) {
            host.launch {
                val entries = try { host.repo.vaultList(token, path) } catch (_: Exception) { emptyList() }
                val here = path.ifEmpty { ctx.getString(R.string.vault_root) }
                val options = mutableListOf<com.linnaspro.app.ui.sheet.ChoiceOption>()
                options += com.linnaspro.app.ui.sheet.ChoiceOption(
                    ctx.getString(R.string.ft_import_here) + " · " + here,
                    checked = false,
                ) {
                    choiceSheet = null
                    onPick(path)
                }
                if (path.isNotEmpty()) {
                    options += com.linnaspro.app.ui.sheet.ChoiceOption(ctx.getString(R.string.vault_up_one), checked = false) {
                        load(if (path.count { it == '/' } <= 0) "" else path.substringBeforeLast('/'))
                    }
                }
                entries.filter { it.isDir }.forEach { e ->
                    val child = if (path.isBlank()) e.name else path.trimEnd('/') + "/" + e.name
                    options += com.linnaspro.app.ui.sheet.ChoiceOption("\uD83D\uDCC1 " + e.name, checked = false) { load(child) }
                }
                choiceSheet = ChoiceSheetState(
                    title = ctx.getString(R.string.ft_pick_vault_dir),
                    options = options,
                    closeLabel = ctx.getString(R.string.action_cancel),
                )
                installOverlayHost()
            }
        }
        load("")
    }

    private fun importToVault(token: String, vps: List<String>, dest: String) {
        host.launch {
            try {
                val resp = host.repo.vaultImportAsync(token, vps, dest)
                val taskId = resp.optString("taskId")
                val count = resp.optInt("count", vps.size)
                host.toast(ctx.getString(R.string.ft_vault_queued, count))
                exitSelection()
                loadDir()
                if (taskId.isNotBlank()) pollVaultTask(token, taskId)
            } catch (e: Exception) {
                host.toast(ctx.getString(R.string.ft_vault_move_failed, e.message ?: ""))
            }
        }
    }

    /** 轮询后台任务,完成/失败时给一条结果提示(导入/加密在服务端继续,不随页面退出中断)。 */
    private suspend fun pollVaultTask(token: String, taskId: String) {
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
    fun showDirPicker(onPick: (String) -> Unit) {
        dirPickerOnPick = onPick
        val start = if (pathState.atRoot) "" else pathState.path.trimEnd('/')
        dirPicker = DirPickerState(path = start, libs = host.libs, loading = start.isNotEmpty())
        installOverlayHost()
        if (start.isNotEmpty()) loadPickerDir(start)
    }

    /** 浮层宿主:activity 根部的 ComposeView,与当前 Tab 无关,保证任意页面都能弹目录选择。 */
    private fun installOverlayHost() {
        pickerHost?.let { return }
        val view = activity.findViewById<ComposeView>(R.id.app_overlay_compose) ?: return
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            LinNasTheme {
                actionSheet?.let { sheet ->
                    ActionSheet(sheet) { actionSheet = null }
                }
                inputSheet?.let { sheet ->
                    InputSheet(sheet) { inputSheet = null }
                }
                confirmSheet?.let { sheet ->
                    ConfirmSheet(sheet) { confirmSheet = null }
                }
                choiceSheet?.let { sheet ->
                    ChoiceSheet(sheet) { choiceSheet = null }
                }
                infoSheet?.let { sheet ->
                    InfoSheet(sheet) { infoSheet = null }
                }
                listSheet?.let { sheet ->
                    ListSheet(sheet) { listSheet = null }
                }
                dirPicker?.let { state ->
                    DirPickerDialog(
                        state = state,
                        title = stringResource(R.string.batch_pick_target),
                        confirmLabel = stringResource(R.string.ft_pick_this_dir),
                        onOpenLib = { lib -> openPickerPath(libraryVirtualPath(lib)) },
                        onEnter = { path -> openPickerPath(path) },
                        onUp = { openPickerPath(parentVirtualPath(state.path)) },
                        onConfirm = { path ->
                            dirPicker = null
                            dirPickerOnPick?.invoke(path)
                        },
                        onDismiss = { dirPicker = null },
                    )
                }
            }
        }
        pickerHost = view
    }

    /** 目录选择器:切到某个虚拟路径(空串 = 存储库列表)并加载其子目录。 */
    private fun openPickerPath(path: String) {
        val target = path.trimEnd('/')
        val before = dirPicker ?: return
        dirPicker = before.copy(
            path = target,
            entries = emptyList(),
            loading = target.isNotEmpty(),
            error = null,
        )
        if (target.isNotEmpty()) loadPickerDir(target)
    }

    /** 拉取目录子项;结果过期(用户已切走)时丢弃。 */
    private fun loadPickerDir(path: String) {
        host.launch {
            val entries = try {
                host.repo.ls(path).entries
            } catch (e: Exception) {
                if (dirPicker?.path == path) dirPicker = dirPicker?.copy(loading = false, error = e.message)
                return@launch
            }
            if (dirPicker?.path != path) return@launch
            dirPicker = dirPicker?.copy(entries = entries, loading = false, error = null)
        }
    }

    // ---------- 排序 / 视图 / 磁盘 ----------

    /** 排序后同时喂给列表与网格适配器,并按 viewMode 切换显示。 */
    private fun applyAndSubmit(rows: List<ListRow>) {
        val sorted = sortRows(rows)
        listState.rows = sorted
        // D1:换目录 / 筛选后,右栏若还展示着列表里已不存在的文件就清空选中
        val detailVp = listState.detailVpath
        if (detailVp != null && sorted.none { row -> row is ListRow.FileRow && vpathOf(row.e).ifEmpty { row.e.name } == detailVp }) {
            clearDetail()
        }
        listState.basePath = pathState.path
        listState.gridMode = viewMode == "grid"
        listState.hidden = sorted.filterIsInstance<ListRow.FileRow>()
            .filter { isMediaHidden(vpathOf(it.e)) }
            .map { vpathOf(it.e) }
            .toSet()
        headerState.gridMode = viewMode == "grid"
        headerState.empty = sorted.isEmpty()
        headerState.crumbs = pathState.crumbs.toList()
        val libsNow = sorted.filterIsInstance<ListRow.Lib>().map { it.lib }
        if (libsNow.isNotEmpty()) {
            headerState.libCount = libsNow.size
            headerState.writableCount = libsNow.count { !it.readOnly }
        }
        updateDiskInfo()
        prefetchResumeLabels(sorted)
    }

    /**
     * AND-P-04:进入目录后一次性预取「继续观看」剩余分钟。
     *
     * 原实现是适配器每绑定一行就调 [PlaybackStore.remainingMin](内部 runBlocking 查库),
     * 滚动时主线程逐行 IO。改为后台一次批量查询,回到主线程刷新标签。
     */
    private fun prefetchResumeLabels(rows: List<ListRow>) {
        val vps = rows.filterIsInstance<ListRow.FileRow>().map { vpathOf(it.e) }
        val gen = ++resumeGen
        if (vps.isEmpty()) {
            resumeLabels = emptyMap()
            listState.resumeLabels = emptyMap()
            return
        }
        host.launch {
            val labels = withContext(Dispatchers.IO) {
                runCatching { PlaybackStore.remainingMinutes(ctx, vps) }.getOrDefault(emptyMap())
            }
            if (gen != resumeGen) return@launch
            resumeLabels = labels
            listState.resumeLabels = labels
        }
    }

    private fun sortRows(rows: List<ListRow>): List<ListRow> {
        val cmp = Comparator<ListRow> { a, b ->
            val aDir = a is ListRow.Lib || (a as? ListRow.FileRow)?.e?.isDir == true
            val bDir = b is ListRow.Lib || (b as? ListRow.FileRow)?.e?.isDir == true
            if (aDir != bDir) return@Comparator if (aDir) -1 else 1
            val an = when (a) { is ListRow.Lib -> a.lib.name; is ListRow.FileRow -> a.e.name }
            val bn = when (b) { is ListRow.Lib -> b.lib.name; is ListRow.FileRow -> b.e.name }
            val base = when (sortKey) {
                "size" -> ((a as? ListRow.FileRow)?.e?.size ?: 0L)
                    .compareTo((b as? ListRow.FileRow)?.e?.size ?: 0L)
                "mtime" -> ((a as? ListRow.FileRow)?.e?.modTime ?: 0L)
                    .compareTo((b as? ListRow.FileRow)?.e?.modTime ?: 0L)
                else -> an.lowercase().compareTo(bn.lowercase())
            }
            if (sortAsc) base else -base
        }
        return rows.sortedWith(cmp)
    }

    private fun setupSortView() {
        headerState.sortLabel = sortLabelText()
        headerState.gridMode = viewMode == "grid"
    }

    /**
     * 排序菜单:改走 Compose [ChoiceSheet](B2)。
     *
     * 原实现是 `PopupMenu(ctx, headerCompose)` —— View 层系统菜单,在 Compose 页面上是最后一块
     * 「风格不属于本应用」的浮层:圆角、字号、深浅主题都不跟令牌走,大字体下还会被系统截断。
     */
    private fun showSortPopup() {
        val close = ctx.getString(R.string.action_cancel)
        val desc = sortAsc
        choiceSheet = ChoiceSheetState(
            title = ctx.getString(R.string.files_sort_by),
            closeLabel = close,
            options = listOf(
                ChoiceOption(ctx.getString(R.string.ft_sort_by_name), sortKey == "name") {
                    applySort("name", sortAsc)
                },
                ChoiceOption(ctx.getString(R.string.ft_sort_by_size), sortKey == "size") {
                    applySort("size", sortAsc)
                },
                ChoiceOption(ctx.getString(R.string.ft_sort_by_time), sortKey == "mtime") {
                    applySort("mtime", sortAsc)
                },
                ChoiceOption(
                    ctx.getString(if (desc) R.string.ft_sort_to_desc else R.string.ft_sort_to_asc),
                    false,
                ) { applySort(sortKey, !sortAsc) },
            ),
        )
        installOverlayHost()
    }

    private fun applySort(key: String, asc: Boolean) {
        sortKey = key
        sortAsc = asc
        UiPrefs.setSortKey(ctx, sortKey)
        UiPrefs.setSortAsc(ctx, sortAsc)
        headerState.sortLabel = sortLabelText()
        filterFiles()
    }

    /** 列表 / 网格切换。 */
    private fun toggleViewMode() {
        viewMode = if (viewMode == "grid") "list" else "grid"
        UiPrefs.setViewMode(ctx, viewMode)
        headerState.gridMode = viewMode == "grid"
        applyAndSubmit(allRowsPrivate)
    }

    fun updateDiskInfo() {
        val text = if (!pathState.atRoot) {
            val libId = pathState.path.trimStart('/').substringBefore('/')
            val d = host.disks.firstOrNull { it.id == libId }
            if (d != null) ctx.getString(R.string.ft_disk_free, d.name, fmtGB(d.freeMB)) else ""
        } else {
            val total = host.disks.sumOf { it.freeMB }
            if (host.disks.isEmpty()) "" else ctx.getString(R.string.ft_total_free, fmtGB(total))
        }
        diskInfo.text = text
    }

    /** A-17:顺带修掉这里的判据 —— 原来 mb(GB)>=1024 就进 TB 分支,1.5GB 的盘会显示 `0.0 TB`。 */
    private fun fmtGB(mb: Long): String = FileFormat.sizeMB(mb)

    // ---------- 小工具 ----------

    /** 统一的「更多」动作面板:改用 Sheet 视觉(拖动条 + 圆角卡片行),替代默认 PopupMenu 的突兀样式。 */
    /**
     * A-18 第一批:动作单改用 Compose 版 [ActionSheet],与文件页 / 媒体页的 Compose 列表同层,
     * 不再从 Compose 界面反向 new 一个 View 层 BottomSheetDialog。
     */
    /** v2.4.37:上传入口先选来源——系统照片选择器(免存储权限)或文档选择器(任意文件)。 */
    internal fun showUploadChooser(onPhotos: () -> Unit, onFiles: () -> Unit) {
        showActionSheet(
            ctx.getString(R.string.upload_choose_source),
            listOf(
                ctx.getString(R.string.upload_from_photos) to onPhotos,
                ctx.getString(R.string.upload_from_files) to onFiles,
            ),
        )
    }

    private fun showActionSheet(title: String?, actions: List<Pair<String, () -> Unit>>) {
        val deleteWord = ctx.getString(R.string.action_delete)
        val clearWord = ctx.getString(R.string.action_clear)
        val removeWord = ctx.getString(R.string.ft_remove_word)
        actionSheet = ActionSheetState(
            title = title ?: ctx.getString(R.string.action_batch_operations),
            items = actions.map { (label, action) ->
                ActionItem(
                    label = label,
                    destructive = isDestructiveAction(label, deleteWord, clearWord, removeWord),
                    onClick = action,
                )
            },
        )
        installOverlayHost()
    }
}
