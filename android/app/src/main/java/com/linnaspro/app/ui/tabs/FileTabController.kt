package com.linnaspro.app.ui.tabs

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.linnaspro.app.BiometricGate
import com.linnaspro.app.CollectionPicker
import com.linnaspro.app.CollectionsActivity
import com.linnaspro.app.Entry
import com.linnaspro.app.FavoritesStore
import com.linnaspro.app.FileFilters
import com.linnaspro.app.FileGridAdapter
import com.linnaspro.app.FileListAdapter
import com.linnaspro.app.ImageActivity
import com.linnaspro.app.Library
import com.linnaspro.app.ListRow
import com.linnaspro.app.OfflineDownloader
import com.linnaspro.app.OfflineStore
import com.linnaspro.app.PlayerActivity
import com.linnaspro.app.PlaybackStore
import com.linnaspro.app.R
import com.linnaspro.app.ScreenUi
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.SharesActivity
import com.linnaspro.app.Sheet
import com.linnaspro.app.ThemeColors
import com.linnaspro.app.TransferStore
import com.linnaspro.app.UiPrefs
import com.linnaspro.app.VaultSession
import com.linnaspro.app.domain.BrowsePathState
import com.linnaspro.app.upload.UploadService
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    private lateinit var crumbsBar: LinearLayout
    private lateinit var fileList: RecyclerView
    private lateinit var fileGrid: RecyclerView
    private lateinit var filesEmpty: View
    private lateinit var diskInfo: TextView
    private lateinit var fileAdapter: FileListAdapter
    private lateinit var gridAdapter: FileGridAdapter
    private lateinit var searchInput: com.google.android.material.textfield.TextInputEditText

    private var viewMode = "list"
    private var sortKey = "name"
    private var sortAsc = true
    // v1.8.0 文件列表筛选(类型/大小/时间)
    private var typeFilter = "all"   // all/dir/video/image/audio/archive/other
    private var sizeFilter = "all"   // all/lt10m/b10_100m/b100m_1g/gt1g
    private var timeFilter = "all"   // all/today/7d/30d
    private var globalSearch = false
    private var searchSeq = 0

    /** 上传 FAB(宿主持有其点击回调,控制器只改可见性)。 */
    var fabUpload: View? = null

    private val handler = Handler(Looper.getMainLooper())

    /** AND-P-04:当前目录的「剩余分钟」预取结果(vpath → 分钟);适配器只读这里。 */
    private var resumeLabels: Map<String, Int> = emptyMap()

    /** 预取序号:目录快速切换时丢弃过期的预取结果。 */
    private var resumeGen = 0

    /** 是否在存储库根目录(宿主 FAB / 上传判定用)。 */
    val atRoot: Boolean get() = pathState.atRoot

    /** 绑定视图与交互。替代原 onCreate 里的文件段落。 */
    fun bind(root: View) {
        crumbsBar = root.findViewById(R.id.crumbs)
        fileList = root.findViewById(R.id.fileList)
        fileGrid = root.findViewById(R.id.fileGrid)
        filesEmpty = root.findViewById(R.id.filesEmpty)
        diskInfo = root.findViewById(R.id.diskInfo)
        searchInput = root.findViewById(R.id.searchInput)

        fileAdapter = FileListAdapter(
            { vp -> host.client.thumbUrl(vp) },
            ::onRowOpen,
            ::onRowMore,
            resumeLabelFor = { vpath ->
                // AND-P-04:只读预取好的内存 map,不再每次绑定都 runBlocking 查库。
                resumeLabels[vpath]?.takeIf { it > 0 }?.let { "继续观看 · 还剩约 $it 分钟" }
            },
            hiddenFor = { e -> isMediaHidden(vpathOf(e)) },
            selectingFor = { selecting },
            selectedFor = { row -> row is ListRow.FileRow && vpathOf(row.e) in selectedVps },
            onLongPress = { row, _ -> startSelection(row) },
        )
        fileList.layoutManager = LinearLayoutManager(ctx)
        fileList.adapter = fileAdapter

        gridAdapter = FileGridAdapter(
            { vp -> host.client.thumbUrl(vp) }, ::onRowOpen, ::onRowMore,
            hiddenFor = { e -> isMediaHidden(vpathOf(e)) },
            selectingFor = { selecting },
            selectedFor = { row -> row is ListRow.FileRow && vpathOf(row.e) in selectedVps },
            onLongPress = { row, _ -> startSelection(row) },
        )
        fileGrid.layoutManager = GridLayoutManager(ctx, 2)
        fileGrid.adapter = gridAdapter

        root.findViewById<View>(R.id.btnBatchCancel).setOnClickListener { exitSelection() }
        root.findViewById<View>(R.id.btnBatchAll).setOnClickListener {
            selectedVps.clear()
            selectedVps.addAll(allRowsPrivate.filterIsInstance<ListRow.FileRow>().map { vpathOf(it.e) })
            renderSelection()
        }
        root.findViewById<View>(R.id.btnBatchMore).setOnClickListener {
            val picked = selectedEntries()
            if (picked.isEmpty()) host.toast("请先选择文件") else showBatchActions(picked)
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = onSearchChanged()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        setupSortView()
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
        pathState.showRoot()
        allRowsPrivate = host.libs.map { ListRow.Lib(it) }
        renderCrumbs()
        applyAndSubmit(allRowsPrivate)
    }

    fun enterLib(lib: Library) {
        exitSelection()
        pathState.enterLib(lib)
        loadDir()
    }

    fun navigateTo(vpath: String) {
        exitSelection()
        pathState.navigateTo(vpath)
        if (pathState.atRoot) showRoot() else loadDir()
    }

    fun loadDir() {
        val path = pathState.path
        if (path.isEmpty()) { showRoot(); return }
        host.launch {
            try {
                val resp = withContext(Dispatchers.IO) { host.client.ls(path) }
                withContext(Dispatchers.Main) {
                    allRowsPrivate = resp.entries.map { ListRow.FileRow(it) }
                    filterFiles()
                    filesEmpty.visibility = if (resp.entries.isEmpty()) View.VISIBLE else View.GONE
                    renderCrumbs()
                }
            } catch (e: Exception) {
                host.toast("加载失败: ${e.message}")
            }
        }
    }

    fun filterFiles() {
        val raw = searchInput.text?.toString()?.trim().orEmpty()
        val q = raw.lowercase()
        if (q.length >= 2) FavoritesStore.addSearch(ctx, raw)
        val byQuery = if (q.isEmpty()) allRowsPrivate else allRowsPrivate.filter {
            when (it) {
                is ListRow.Lib -> it.lib.name.lowercase().contains(q)
                is ListRow.FileRow -> it.e.name.lowercase().contains(q)
            }
        }
        applyAndSubmit(byQuery.filter { rowMatchesFilters(it) })
        runCatching {
            activity.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSort)
                .text = sortLabelText()
        }
    }

    /** v1.8.0 类型 / 大小 / 时间筛选(委托 FileFilters 纯函数,便于单测)。 */
    private fun rowMatchesFilters(row: ListRow): Boolean {
        if (row !is ListRow.FileRow) return true
        return FileFilters.matches(row.e, typeFilter, sizeFilter, timeFilter, System.currentTimeMillis())
    }

    private fun sortLabelText(): String {
        val k = when (sortKey) { "size" -> "大小"; "mtime" -> "时间"; else -> "名称" }
        val base = k + (if (sortAsc) " ↑" else " ↓")
        return if (hasActiveFilter()) "$base ·筛" else base
    }

    /** v1.8.0:媒体库按父文件夹分组(库根用库名,子目录用目录名)。 */
    private fun groupByFolder(entries: List<Entry>): List<Pair<String, List<Entry>>> {
        val map = LinkedHashMap<String, MutableList<Entry>>()
        for (e in entries) {
            val vp = e.vpath ?: ""
            val parent = if (vp.isBlank()) "" else vp.substringBeforeLast('/', "")
            val label = host.libs.firstOrNull { parent == "/" + it.id }?.name
                ?: parent.substringAfterLast('/').ifBlank { "根目录" }
            map.getOrPut(label) { mutableListOf() }.add(e)
        }
        return map.map { it.key to (it.value as List<Entry>) }
    }

    private fun renderCrumbs() {
        crumbsBar.removeAllViews()
        val crumbs = pathState.crumbs
        if (crumbs.isEmpty()) {
            crumbsBar.addView(chip("存储库", true) { showRoot() })
            return
        }
        crumbs.forEachIndexed { i, (label, vp) ->
            if (i > 0) {
                val sep = TextView(ctx).apply {
                    text = "/"
                    setTextColor(ThemeColors.outline(ctx))
                    textSize = 12f
                    setPadding(host.dp(2), 0, host.dp(2), 0)
                }
                crumbsBar.addView(sep)
            }
            crumbsBar.addView(chip(label, i == crumbs.size - 1) { navigateTo(vp) })
        }
    }

    private fun chip(label: String, active: Boolean, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            setTextColor(
                if (active) ThemeColors.primary(ctx)
                else ThemeColors.textDim(ctx)
            )
            textSize = 13f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = host.dp(150)
            setPadding(host.dp(11), host.dp(6), host.dp(11), host.dp(6))
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_pill)
            setOnClickListener { onClick() }
        }

    // ---------- 行操作 ----------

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
                FavoritesStore.touchRecent(ctx, FavoritesStore.Ref(vpNow, e.name, e.isDir))
                if (e.isDir) {
                    val vp = e.vpath ?: pathState.childPath(e.name)
                    pathState.enterChild(e.name, vp)
                    loadDir()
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
        val bar = activity.findViewById<View>(R.id.batchBar)
        val count = activity.findViewById<TextView>(R.id.batchCount)
        if (bar != null) {
            bar.visibility = if (selecting) View.VISIBLE else View.GONE
            count.text = "已选 ${selectedVps.size} 项"
        }
        fabUpload?.visibility = if (selecting) View.GONE else View.VISIBLE
        // AND-P-01:只重刷可见行的勾选/徽标,不再整表重绑(会把缩略图全部重新请求)
        if (::fileAdapter.isInitialized) fileAdapter.refreshVisuals()
        if (::gridAdapter.isInitialized) gridAdapter.refreshVisuals()
    }

    /** 当前目录中真正被选中的条目(目录切换后自动忽略不存在的)。 */
    private fun selectedEntries(): List<Entry> =
        allRowsPrivate.filterIsInstance<ListRow.FileRow>().map { it.e }
            .filter { vpathOf(it) in selectedVps }

    private fun onRowMore(row: ListRow, anchor: View) {
        if (row !is ListRow.FileRow) return
        val e = row.e
        val vp = e.vpath ?: pathState.childPath(e.name)
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val playable = !e.isDir && (ext in FileListAdapter.VIDEO || ext in FileListAdapter.AUDIO)
        val offline = OfflineStore.get(ctx, vp)
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (host.canWrite()) {
            actions += "重命名" to { renameDialog(vp, e.name) }
            actions += "删除" to { deleteConfirm(vp, e) }
            actions += "移动到…" to { showDirPicker { dest -> transferEntry(vp, dest, move = true) } }
            actions += "复制到…" to { showDirPicker { dest -> transferEntry(vp, dest, move = false) } }
            if (!e.isDir && !host.currentLibReadOnly()) actions += "移入保险箱" to { moveToVault(vp) }
            actions += "分享链接…" to {
                activity.startActivity(Intent(ctx, SharesActivity::class.java).apply {
                    putExtra(SharesActivity.EXTRA_INITIAL_VPATH, vp)
                })
            }
        }
        // 仅文件:把存储库里的文件作为链接分享到对话空间(文件夹不显示)。
        if (!e.isDir) {
            actions += "分享到对话空间" to { shareToSpace(vp) }
        }
        actions += "详情" to { showInfoDialog(vp, e) }
        actions += "打包下载(ZIP)" to { downloadZip(vp, e) }
        // 归档解压(ZIP / TAR / TAR.GZ / TGZ / GZ):需要写权限与可写目标目录。
        if (!e.isDir && host.canWrite() && FileFilters.isExtractableArchive(e.name)) {
            actions += "解压到…" to { showDirPicker { dest -> extractArchive(vp, e, dest) } }
        }
        if (playable) {
            when (offline?.status) {
                OfflineStore.ST_DONE -> actions += "移除离线缓存" to { host.toggleOffline(vp, e) }
                OfflineStore.ST_DOWNLOADING, OfflineStore.ST_PAUSED ->
                    actions += "离线下载中…" to { host.toggleOffline(vp, e) }
                else -> actions += "缓存到手机" to { host.toggleOffline(vp, e) }
            }
        }
        // M27:加入合集(任意登录角色,含 viewer;合集是自己的数据)
        actions += "加入合集…" to { CollectionPicker.show(host.scope, ctx, host.client, listOf(vp)) }
        // M27:媒体库排除(仅管理员;属于系统级写,与服务端 /api/libs/media-hide 守卫一致)
        if (ServerConfig.sessionRole == "admin") {
            val hidden = isMediaHidden(vp)
            actions += (if (hidden) "恢复媒体库展示" else "不在媒体库展示") to {
                toggleMediaHide(vp, hidden = !hidden)
            }
        }
        val fav = FavoritesStore.isFavorite(ctx, vp)
        actions += (if (fav) "取消收藏" else "收藏") to {
            val nowFav = FavoritesStore.toggleFavorite(ctx, FavoritesStore.Ref(vp, e.name, e.isDir))
            host.toast(if (nowFav) "已收藏" else "已取消收藏")
        }
        showActionSheet(e.name, actions)
    }

    /** 把文件作为链接分享到对话空间;失败时展示服务端返回的可读消息。 */
    private fun shareToSpace(vp: String) {
        if (!spaceSharing.add(vp)) return
        host.launch {
            try {
                withContext(Dispatchers.IO) {
                    host.client.shareSpaceFile(vp, clientId = UUID.randomUUID().toString())
                }
                host.toast("已分享到对话空间")
            } catch (e: Exception) {
                host.toast("分享失败：${e.message ?: "未知错误"}")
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
            val ok = withContext(Dispatchers.IO) { runCatching { host.client.mediaHide(vp, hidden) }.getOrDefault(false) }
            withContext(Dispatchers.Main) {
                if (ok) {
                    host.toast(if (hidden) "已不在媒体库展示" else "已恢复媒体库展示")
                    refreshLibs { if (!pathState.atRoot) loadDir() else showRoot() }
                } else {
                    host.toast("操作失败(需管理员权限)")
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
                if (withContext(Dispatchers.IO) { runCatching { host.client.mediaHide(vp, hidden) }.getOrDefault(false) }) ok++ else fail++
            }
            withContext(Dispatchers.Main) {
                host.toast("已处理 $ok 项${if (fail > 0) ",失败 $fail 项" else ""}")
                exitSelection()
                refreshLibs { if (!pathState.atRoot) loadDir() else showRoot() }
            }
        }
    }

    /** 仅刷新库配置(不重连),用于 media-hide 等改动后更新本地缓存与徽标。 */
    private fun refreshLibs(onDone: (() -> Unit)? = null) {
        host.launch {
            val loaded = withContext(Dispatchers.IO) { host.fetchLibs() }
            withContext(Dispatchers.Main) {
                loaded?.let { /* 宿主已更新 libs */ }
                onDone?.invoke()
            }
        }
    }

    private fun downloadZip(vp: String, e: Entry) {
        val base = (if (e.isDir) e.name else e.name.substringBeforeLast('.')).ifBlank { "下载" }
        val zipName = "$base.zip"
        host.startDownload(host.client.zipUrl(listOf(vp), zipName), zipName, TransferStore.KIND_ZIP)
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
        return base.ifBlank { "解压结果" }.take(100)
    }

    /** 归档解压到指定目录下的同名子文件夹,后台任务轮询进度。 */
    private fun extractArchive(vp: String, e: Entry, dest: String) {
        val subdir = archiveFolderName(e.name)
        host.launch {
            val id = try {
                withContext(Dispatchers.IO) { host.client.archiveExtract(vp, dest, subdir) }
            } catch (ex: Exception) {
                host.toast("解压失败：${ex.message ?: "未知错误"}")
                return@launch
            }
            host.toast("已开始解压到「$subdir」…")
            var lastReport = 0L
            while (true) {
                kotlinx.coroutines.delay(800)
                val st = try {
                    withContext(Dispatchers.IO) { host.client.archiveExtractStatus(id) }
                } catch (ex: Exception) {
                    host.toast("解压进度查询失败：${ex.message ?: "未知错误"}")
                    return@launch
                }
                when (st.state) {
                    "running" -> {
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 5000) {
                            lastReport = now
                            host.toast("正在解压：${st.done}/${st.total}")
                        }
                    }
                    "done" -> {
                        host.toast("解压完成：${st.done} 个文件")
                        loadDir()
                        return@launch
                    }
                    "canceled" -> {
                        host.toast("已取消解压")
                        return@launch
                    }
                    else -> {
                        host.toast(st.error.ifBlank { "解压失败" })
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
                withContext(Dispatchers.IO) { host.client.info(vp) }
            } catch (ex: Exception) {
                host.toast("读取详情失败:${ex.message}")
                return@launch
            }
            val sheet = Sheet(ctx, info.name.ifBlank { e.name }, if (info.isDir) "文件夹详情" else "文件详情")
            sheet.section("文件")
            sheet.keyValue("路径", info.path, mono = true)
            sheet.keyValue("类型", if (info.isDir) "文件夹" else info.kind.ifBlank { info.ext.ifBlank { "文件" } })
            if (!info.isDir) sheet.keyValue("大小", FileListAdapter.fmtSize(info.size))
            sheet.keyValue("修改时间", FileListAdapter.fmtDate(info.modTime))
            if (info.isDir) {
                sheet.keyValue("包含", "${info.files} 个文件 / ${info.dirs} 个文件夹")
                sheet.keyValue("总大小", FileListAdapter.fmtSize(info.totalBytes))
            }
            // 仅当存在媒体技术信息时才显示「媒体」分组,避免给普通文件塞空行
            val hasMedia = (info.width > 0 && info.height > 0) || info.duration > 0 || info.fps > 0 ||
                info.bitRate > 0 || info.videoCodec.isNotBlank() || info.audioCodec.isNotBlank()
            if (hasMedia) {
                sheet.section("媒体")
                if (info.width > 0 && info.height > 0) sheet.keyValue("分辨率", "${info.width}×${info.height}")
                if (info.duration > 0) sheet.keyValue("时长", fmtDuration(info.duration.toLong()))
                if (info.fps > 0) sheet.keyValue("帧率", String.format("%.2f", info.fps) + " fps")
                if (info.bitRate > 0) sheet.keyValue("码率", "${info.bitRate / 1000} kbps")
                if (info.videoCodec.isNotBlank()) sheet.keyValue("视频编码", info.videoCodec)
                if (info.audioCodec.isNotBlank()) sheet.keyValue("音频编码", info.audioCodec)
            }
            sheet.tonal("关闭") { sheet.dismiss() }
            sheet.show()
        }
    }

    private fun fmtDuration(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    private fun openFile(e: Entry) {
        val vp = e.vpath ?: pathState.childPath(e.name)   // P2:跨库搜索结果带绝对 vpath
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val transcode = setOf("avi", "rmvb", "rm", "flv", "wmv", "mpg", "mpeg", "vob", "asf", "ogv")
        try {
            when {
                ext in FileListAdapter.VIDEO || ext in FileListAdapter.AUDIO -> host.launch {
                    // 已离线缓存则直接播本地文件;字幕走服务端 /api/subtitle。
                    val local = OfflineStore.localFile(ctx, vp)
                    val sub = withContext(Dispatchers.IO) { host.findSubtitle(vp) }
                    val url = local?.let { "file://" + it.absolutePath } ?: host.client.rawUrl(vp)
                    val (pl, idx) = host.playlistFor(vp)
                    host.startPlayer(url, e.name, vp, sub, pl, idx)
                }
                ext in transcode -> {
                    val (pl, idx) = host.playlistFor(vp)
                    host.startPlayer(host.client.streamUrl(vp), e.name, vp, null, pl, idx)
                }
                ext in FileListAdapter.IMAGE ->
                    openImageGallery(vp, allRowsPrivate.mapNotNull { (it as? ListRow.FileRow)?.e })
                else -> {
                    host.startDownload(host.client.rawUrl(vp, true), e.name, TransferStore.KIND_DOWNLOAD)
                }
            }
        } catch (_: Exception) {
            host.toast("没有可用的打开方式")
        }
    }

    /** 把一组图片交给应用内浏览器(左右滑动切换),currentVp 用于定位起始页。 */
    private fun openImageGallery(currentVp: String, rows: List<Entry>) {
        val imgs = rows.filter {
            !it.isDir && it.name.substringAfterLast('.', "").lowercase() in FileListAdapter.IMAGE
        }
        if (imgs.isEmpty()) { host.toast("没有可浏览的图片"); return }
        val vpaths = ArrayList<String>()
        val names = ArrayList<String>()
        val urls = ArrayList<String>()
        for (e in imgs) {
            val vp = e.vpath ?: pathState.childPath(e.name)
            vpaths.add(vp)
            names.add(e.name)
            urls.add(host.client.rawUrl(vp))
        }
        ImageActivity.start(ctx, vpaths, names, urls, vpaths.indexOf(currentVp).coerceAtLeast(0))
    }

    // ---------- 收藏 / 最近 / 搜索历史 / 筛选 ----------

    fun showFavoritesAndRecents() {
        // 只展示普通存储库(/libN/...)的数据:保险箱的收藏/最近由保险箱页面单独维护,
        // 这里再做一次路径过滤,避免历史版本残留数据混入普通界面。
        val favs = FavoritesStore.favorites(ctx).filter { it.vpath.startsWith("/lib") }
        val recents = FavoritesStore.recents(ctx).filter { it.vpath.startsWith("/lib") }
        if (favs.isEmpty() && recents.isEmpty()) { host.toast("还没有收藏或最近访问"); return }
        host.launch {
            // 服务端「最近播放」按账号保存,换设备也能接着看;失败则只展示本地记录。
            val played = withContext(Dispatchers.IO) {
                runCatching { host.client.playbackRecent(20) }.getOrDefault(emptyList())
            }.filter { it.vpath.startsWith("/lib") }
            val sheet = Sheet(ctx, "收藏与最近")
            fun open(r: FavoritesStore.Ref) {
                if (r.vpath.isNotBlank()) {
                    if (r.isDir) { pathState.clearCrumbs(); navigateTo(r.vpath) }
                    else openFile(Entry(r.name, false, 0L, 0L, r.vpath))
                }
            }
            if (favs.isNotEmpty()) {
                sheet.section("收藏")
                favs.forEach { r -> sheet.row(R.drawable.ic_file, r.name, onClick = { open(r) }) }
            }
            if (recents.isNotEmpty()) {
                sheet.section("最近访问")
                recents.forEach { r -> sheet.row(R.drawable.ic_history, r.name, onClick = { open(r) }) }
            }
            if (played.isNotEmpty()) {
                sheet.section("继续观看")
                played.forEach { p ->
                    val name = p.vpath.trimEnd('/').substringAfterLast('/').ifBlank { p.vpath }
                    val value = if (p.duration > 0) {
                        "已看 ${fmtClock(p.position)} / ${fmtClock(p.duration)}"
                    } else "已看 ${fmtClock(p.position)}"
                    sheet.row(R.drawable.ic_play, name, subtitle = fmtRecentTime(p.updated), value = value) {
                        sheet.dismiss()
                        openFile(Entry(name, false, 0L, 0L, p.vpath))
                    }
                }
            }
            if (recents.isNotEmpty()) {
                sheet.danger("清空最近") {
                    FavoritesStore.clearRecents(ctx); host.toast("已清空最近访问")
                }
            }
            sheet.tonal("关闭") { sheet.dismiss() }
            sheet.show()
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
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    /** 内容搜索:在服务端已索引的文本文件正文里搜关键词(需服务端内容索引开启)。 */
    fun showContentSearch() {
        val sheet = Sheet(ctx, "内容搜索", "在已索引的文本文件中搜索正文,需服务端开启内容索引")
        sheet.input("关键词(至少 2 个字符)", "")
        sheet.primary("搜索") {
            val q = sheet.value().trim()
            if (q.length < 2) { host.toast("请输入至少 2 个字符"); return@primary }
            sheet.dismiss()
            runContentSearch(q)
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun runContentSearch(q: String) {
        host.launch {
            val hits = try {
                withContext(Dispatchers.IO) { host.client.searchContent(q) }
            } catch (e: Exception) {
                host.toast("搜索失败: ${e.message}")
                return@launch
            }
            val res = Sheet(ctx, "内容搜索:$q", "命中 ${hits.size} 个文件")
            if (hits.isEmpty()) res.text("没有找到包含该关键词的文件(可能内容索引未开启或尚未建完)")
            hits.take(50).forEach { h ->
                val snippet = h.snippets.firstOrNull()?.replace('\n', ' ')?.trim()
                res.row(
                    R.drawable.ic_file,
                    h.name,
                    subtitle = snippet?.take(80) ?: h.vpath,
                    value = FileListAdapter.fmtSize(h.size),
                ) {
                    res.dismiss()
                    openFile(Entry(h.name, false, h.size, 0L, h.vpath))
                }
            }
            res.tonal("关闭") { res.dismiss() }
            res.show()
        }
    }

    fun showSearchHistory() {
        val hist = FavoritesStore.searchHistory(ctx)
        if (hist.isEmpty()) { host.toast("暂无搜索历史"); return }
        val sheet = Sheet(ctx, "搜索历史")
        hist.forEach { q ->
            sheet.row(R.drawable.ic_history, q, onClick = {
                searchInput.setText(q)
                searchInput.setSelection(searchInput.text?.length ?: 0)
            })
        }
        sheet.danger("清空") {
            FavoritesStore.clearSearch(ctx); host.toast("已清空搜索历史")
        }
        sheet.tonal("关闭") { sheet.dismiss() }
        sheet.show()
    }

    fun chooseTypeFilter() {
        val keys = arrayOf("all", "dir", "video", "image", "audio", "archive", "other")
        val names = arrayOf("全部", "仅文件夹", "视频", "图片", "音乐", "压缩包", "其他")
        val sheet = Sheet(ctx, "按类型筛选")
        keys.forEachIndexed { i, k ->
            sheet.row(0, names[i], checked = typeFilter == k, onClick = {
                typeFilter = k; filterFiles()
            })
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    fun chooseSizeFilter() {
        val keys = arrayOf("all", "lt10m", "b10_100m", "b100m_1g", "gt1g")
        val names = arrayOf("全部", "小于 10MB", "10–100MB", "100MB–1GB", "大于 1GB")
        val sheet = Sheet(ctx, "按大小筛选")
        keys.forEachIndexed { i, k ->
            sheet.row(0, names[i], checked = sizeFilter == k, onClick = {
                sizeFilter = k; filterFiles()
            })
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    fun chooseTimeFilter() {
        val keys = arrayOf("all", "today", "7d", "30d")
        val names = arrayOf("全部", "今天", "近 7 天", "近 30 天")
        val sheet = Sheet(ctx, "按时间筛选")
        keys.forEachIndexed { i, k ->
            sheet.row(0, names[i], checked = timeFilter == k, onClick = {
                timeFilter = k; filterFiles()
            })
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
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
        val sheet = Sheet(ctx, "已选 ${picked.size} 项")
        sheet.row(R.drawable.ic_download, "打包下载(ZIP)") {
            val zipName = pathState.zipName(picked.size, picked[0].name)
            host.startDownload(host.client.zipUrl(vps, zipName), zipName, TransferStore.KIND_ZIP)
        }
        if (host.canWrite()) {
            sheet.row(R.drawable.ic_trash_bin, "删除", destructive = true) { confirmBatchDelete(picked) }
            sheet.row(R.drawable.ic_folder, "移动到…") { showDirPicker { dest -> batchTransfer(vps, dest, move = true) } }
            sheet.row(R.drawable.ic_folder, "复制到…") { showDirPicker { dest -> batchTransfer(vps, dest, move = false) } }
            if (!host.currentLibReadOnly() && picked.any { !it.isDir }) {
                sheet.row(R.drawable.ic_lock, "移入保险箱") { confirmBatchVault(picked.filter { !it.isDir }) }
            }
        }
        // M27:加入合集
        sheet.row(R.drawable.ic_folder_add, "加入合集") { CollectionPicker.show(host.scope, ctx, host.client, vps) }
        // M27:批量媒体库排除(仅管理员)
        if (ServerConfig.sessionRole == "admin") {
            sheet.row(R.drawable.ic_folder, "不在媒体库展示") { batchMediaHide(vps, hidden = true) }
            sheet.row(R.drawable.ic_folder, "恢复媒体库展示") { batchMediaHide(vps, hidden = false) }
        }
        sheet.row(R.drawable.ic_download, "加入离线缓存") { batchOffline(picked) }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun confirmBatchDelete(picked: List<Entry>) {
        if (!host.canWrite()) { host.toast("只读账号无法删除"); return }
        val sheet = Sheet(ctx, "批量删除 ${picked.size} 项?", "可到回收站找回(若服务端启用了回收站)")
        sheet.danger("删除") {
            sheet.dismiss()
            host.launch {
                var ok = 0
                var fail = 0
                for (e in picked) {
                    try {
                        withContext(Dispatchers.IO) { host.client.delete(vpathOf(e)) }
                        ok++
                    } catch (_: Exception) {
                        fail++
                    }
                }
                host.toast("已删除 $ok 项${if (fail > 0) ",失败 $fail 项" else ""}")
                exitSelection()
                loadDir()
            }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun batchTransfer(vps: List<String>, dest: String, move: Boolean) {
        host.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (move) host.client.move(vps, dest) else host.client.copy(vps, dest)
                }
                host.toast("已${if (move) "移动" else "复制"} ${vps.size} 项")
                exitSelection()
                loadDir()
            } catch (e: Exception) {
                host.toast("批量操作失败:${e.message}")
            }
        }
    }

    private fun batchOffline(picked: List<Entry>) {
        val files = picked.filter { !it.isDir }
        if (files.isEmpty()) { host.toast("只有文件可以离线缓存"); return }
        host.launch {
            var started = 0
            for (e in files) {
                if (OfflineDownloader.start(ctx, vpathOf(e), e.name, e.size)) started++
            }
            host.toast("已加入离线缓存 $started 项")
            exitSelection()
            host.selectTab(2)
            host.refreshTransfers()
        }
    }

    fun mkdirDialog() {
        if (pathState.atRoot) { host.toast("先进入一个存储库"); return }
        val sheet = Sheet(ctx, "新建文件夹", pathState.path)
        sheet.input("文件夹名称")
        sheet.primary("创建") { doMkdir(sheet) }
        sheet.onEnter { doMkdir(sheet) }
        sheet.show()
    }

    private fun doMkdir(sheet: Sheet) {
        val name = sheet.value()
        if (name.isBlank()) { sheet.inputView(0)?.error = "名称不能为空"; return }
        host.launch {
            try {
                withContext(Dispatchers.IO) { host.client.mkdir(pathState.childPath(name)) }
                sheet.dismiss()
                loadDir()
            } catch (e: Exception) { host.toast("失败: ${e.message}") }
        }
    }

    private fun renameDialog(vp: String, oldName: String) {
        val sheet = Sheet(ctx, "重命名", "输入新的名称")
        sheet.input("新名称", oldName)
        sheet.primary("确定") { doRename(sheet, vp) }
        sheet.onEnter { doRename(sheet, vp) }
        sheet.show()
    }

    private fun doRename(sheet: Sheet, vp: String) {
        val name = sheet.value()
        if (name.isBlank()) { sheet.inputView(0)?.error = "名称不能为空"; return }
        host.launch {
            try {
                withContext(Dispatchers.IO) { host.client.rename(vp, name) }
                sheet.dismiss()
                loadDir()
            } catch (e: Exception) { host.toast("失败: ${e.message}") }
        }
    }

    private fun deleteConfirm(vp: String, e: Entry) {
        val sheet = Sheet(ctx, "删除 ${e.name}?", "将移入回收站,可恢复")
        sheet.danger("删除") {
            sheet.dismiss()
            host.launch {
                try {
                    withContext(Dispatchers.IO) { host.client.delete(vp) }
                    loadDir(); host.toast("已删除")
                } catch (ex: Exception) { host.toast("失败: ${ex.message}") }
            }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    // ---------- 上传入队(宿主 FAB 上传回调走这里) ----------

    fun enqueueUpload(uri: Uri) {
        val name = queryName(uri) ?: "file_${System.currentTimeMillis()}"
        val size = querySize(uri)
        UploadService.startUpload(ctx, uri, name, size, pathState.path)
        host.toast("已加入上传队列: $name")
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

    // ---------- 搜索(当前目录 / 全库) ----------

    fun onSearchChanged() {
        val q = searchInput.text?.toString()?.trim().orEmpty()
        if (!globalSearch || q.isEmpty()) {
            filterFiles()
            return
        }
        val seq = ++searchSeq
        handler.postDelayed({
            if (seq != searchSeq) return@postDelayed
            host.launch {
                val hits = try { withContext(Dispatchers.IO) { host.client.search(q, 200) } } catch (_: Exception) { emptyList() }
                if (seq != searchSeq) return@launch
                allRowsPrivate = hits.map { ListRow.FileRow(it) }
                applyAndSubmit(allRowsPrivate)
            }
        }, 320)
    }

    // ---------- 移动 / 复制 + 目录选择 ----------

    private fun transferEntry(vp: String, dest: String, move: Boolean) {
        if (dest == pathState.path.trimEnd('/')) { host.toast("已经在这个目录了"); return }
        host.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (move) host.client.move(listOf(vp), dest) else host.client.copy(listOf(vp), dest)
                }
                host.toast(if (move) "已移动" else "已复制")
                loadDir()
            } catch (e: Exception) { host.toast("失败: ${e.message}") }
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
                val sheet = Sheet(
                    ctx, "移入保险箱",
                    "将 ${vps.size} 项移动到保险箱 ${dest.ifBlank { "根目录" }} 并加密,原位置文件会被删除。确认继续?",
                )
                sheet.primary("确认移入") {
                    sheet.dismiss()
                    importToVault(token, vps, dest)
                }
                sheet.tonal("取消") { sheet.dismiss() }
                sheet.show()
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
                    withContext(Dispatchers.IO) { host.client.vaultUnlock(saved) }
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
        val sheet = Sheet(ctx, "解锁保险箱", "输入保险箱密码以继续操作。")
        sheet.input(
            "保险箱密码",
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        sheet.primary("解锁") {
            val pw = sheet.inputView(0)?.text?.toString().orEmpty()
            if (pw.isBlank()) { sheet.inputView(0)?.error = "请输入密码"; return@primary }
            host.launch {
                val tok = try {
                    withContext(Dispatchers.IO) { host.client.vaultUnlock(pw) }
                } catch (e: Exception) {
                    host.toast("解锁失败: ${e.message}")
                    return@launch
                }
                if (tok.isBlank()) { host.toast("密码不正确"); return@launch }
                VaultSession.unlock(ctx, tok)
                if (BiometricGate.isEnabled(ctx)) {
                    BiometricGate.saveSecret(ctx, VaultSession.passwordKey(), pw)
                }
                sheet.dismiss()
                action(tok)
            }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    /** 保险箱内目录选择器(只列文件夹),返回相对保险箱根的路径。 */
    private fun showVaultTargetPicker(token: String, onPick: (String) -> Unit) {
        var current = ""
        val sheet = Sheet(ctx, "选择保险箱文件夹", "移入后文件会加密保存在这里")
        val area = sheet.customArea()
        val crumb = TextView(ctx).apply {
            setTextColor(ThemeColors.textDim(ctx)); textSize = 12f
        }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = NestedScrollView(ctx).apply { addView(box) }
        area.addView(crumb)
        area.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(320)))

        fun row(label: String, onClick: () -> Unit) {
            val tv = TextView(ctx).apply {
                text = label
                setTextColor(ThemeColors.text(ctx))
                textSize = 14f
                setPadding(host.dp(8), host.dp(14), host.dp(8), host.dp(14))
                setOnClickListener { onClick() }
            }
            box.addView(tv)
        }
        fun load(path: String) {
            current = path
            crumb.text = "位置: " + path.ifEmpty { "保险箱根目录" }
            box.removeAllViews()
            if (path.isNotEmpty()) {
                row(".. 返回上级") { load(if (path.count { it == '/' } <= 0) "" else path.substringBeforeLast('/')) }
            }
            host.launch {
                val entries = try { withContext(Dispatchers.IO) { host.client.vaultList(token, path) } } catch (_: Exception) { emptyList() }
                entries.filter { it.isDir }.forEach { e ->
                    val child = if (path.isBlank()) e.name else path.trimEnd('/') + "/" + e.name
                    row("📁 " + e.name) { load(child) }
                }
            }
        }
        sheet.primary("导入到这里") {
            sheet.dismiss()
            onPick(current)
        }
        sheet.tonal("取消") { sheet.dismiss() }
        load("")
        sheet.show()
    }

    private fun importToVault(token: String, vps: List<String>, dest: String) {
        host.launch {
            try {
                val resp = withContext(Dispatchers.IO) { host.client.vaultImportAsync(token, vps, dest) }
                val taskId = resp.optString("taskId")
                val count = resp.optInt("count", vps.size)
                host.toast("已加入保险箱导入队列($count 项),后台加密中")
                exitSelection()
                loadDir()
                if (taskId.isNotBlank()) pollVaultTask(token, taskId)
            } catch (e: Exception) {
                host.toast("移入失败: ${e.message}")
            }
        }
    }

    /** 轮询后台任务,完成/失败时给一条结果提示(导入/加密在服务端继续,不随页面退出中断)。 */
    private suspend fun pollVaultTask(token: String, taskId: String) {
        while (true) {
            val t = try { withContext(Dispatchers.IO) { host.client.vaultTask(token, taskId) } } catch (_: Exception) { return }
            val state = t.optString("state")
            if (state == "done" || state == "failed") {
                val fail = t.optJSONArray("errors")?.length() ?: 0
                host.toast(if (fail > 0) "保险箱导入完成,其中 $fail 项失败" else "保险箱导入完成")
                loadDir()
                return
            }
            kotlinx.coroutines.delay(800)
        }
    }

    /** 移动 / 复制目标目录选择器(跨 Tab:设置页也用它)。 */
    fun showDirPicker(onPick: (String) -> Unit) {
        var current = if (pathState.atRoot) "" else pathState.path.trimEnd('/')
        val sheet = Sheet(ctx, "选择目标文件夹", "移动 / 复制到指定目录")
        val list = sheet.customArea()
        fun render() {
            list.removeAllViews()
            list.addView(TextView(ctx).apply {
                text = "当前: " + current.ifEmpty { "存储库" }
                setTextColor(ThemeColors.textDim(ctx)); textSize = 12f
                setPadding(host.dp(4), 0, host.dp(4), host.dp(8))
            })
            val path = current
            fun addRow(label: String, target: String, icon: Int) {
                list.addView(ScreenUi.row(ctx, icon, label, onClick = {
                    current = target
                    render()
                }))
            }
            if (path.isEmpty()) {
                host.libs.forEach { lib -> addRow(lib.name, "/" + lib.id, R.drawable.ic_library) }
                return
            }
            addRow(".. 上一级", if (path.count { it == '/' } <= 1) "" else path.substringBeforeLast('/'), R.drawable.ic_folder)
            host.launch {
                val entries = try { withContext(Dispatchers.IO) { host.client.ls(path).entries } } catch (_: Exception) { emptyList() }
                if (!sheet.isShowing() || current != path) return@launch
                entries.filter { it.isDir }.forEach { e ->
                    addRow(e.name + " /", path.trimEnd('/') + "/" + e.name, R.drawable.ic_folder)
                }
            }
        }
        sheet.primary("选择此目录") {
            if (current.isEmpty()) host.toast("先进入一个库") else { sheet.dismiss(); onPick(current) }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
        render()
    }

    // ---------- 排序 / 视图 / 磁盘 ----------

    /** 排序后同时喂给列表与网格适配器,并按 viewMode 切换显示。 */
    private fun applyAndSubmit(rows: List<ListRow>) {
        val sorted = sortRows(rows)
        fileAdapter.submit(sorted, pathState.path)
        gridAdapter.submit(sorted, pathState.path)
        fileList.visibility = if (viewMode == "grid") View.GONE else View.VISIBLE
        fileGrid.visibility = if (viewMode == "grid") View.VISIBLE else View.GONE
        filesEmpty.visibility = if (sorted.isEmpty()) View.VISIBLE else View.GONE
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
            fileAdapter.refreshVisuals()
            gridAdapter.refreshVisuals()
            return
        }
        host.launch {
            val labels = withContext(Dispatchers.IO) {
                runCatching { PlaybackStore.remainingMinutes(ctx, vps) }.getOrDefault(emptyMap())
            }
            if (gen != resumeGen) return@launch
            resumeLabels = labels
            fileAdapter.refreshVisuals()
            gridAdapter.refreshVisuals()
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
        val btnSort = activity.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSort)
        btnSort.text = sortLabelText()
        btnSort.setOnClickListener {
            val popup = PopupMenu(ctx, btnSort)
            popup.menu.add(0, 1, 0, "按名称").isCheckable = true
            popup.menu.add(0, 2, 1, "按大小").isCheckable = true
            popup.menu.add(0, 3, 2, "按时间").isCheckable = true
            popup.menu.add(0, 4, 3, if (sortAsc) "改为降序" else "改为升序")
            popup.setOnMenuItemClickListener { mi ->
                when (mi.itemId) {
                    1 -> sortKey = "name"
                    2 -> sortKey = "size"
                    3 -> sortKey = "mtime"
                    4 -> sortAsc = !sortAsc
                }
                UiPrefs.setSortKey(ctx, sortKey)
                UiPrefs.setSortAsc(ctx, sortAsc)
                btnSort.text = sortLabelText()
                filterFiles()
                true
            }
            popup.show()
        }
        val btnView = activity.findViewById<android.widget.ImageButton>(R.id.btnView)
        btnView.setImageResource(if (viewMode == "grid") R.drawable.ic_list else R.drawable.ic_grid)
        btnView.setOnClickListener {
            viewMode = if (viewMode == "grid") "list" else "grid"
            UiPrefs.setViewMode(ctx, viewMode)
            btnView.setImageResource(if (viewMode == "grid") R.drawable.ic_list else R.drawable.ic_grid)
            applyAndSubmit(allRowsPrivate)
        }
        val btnGlobal = activity.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnGlobal)
        btnGlobal.setOnClickListener {
            globalSearch = !globalSearch
            btnGlobal.setTextColor(if (globalSearch) ThemeColors.primary(ctx) else ThemeColors.textDim(ctx))
            host.toast(if (globalSearch) "全库搜索" else "当前目录搜索")
            onSearchChanged()
        }
    }

    fun updateDiskInfo() {
        val text = if (!pathState.atRoot) {
            val libId = pathState.path.trimStart('/').substringBefore('/')
            val d = host.disks.firstOrNull { it.id == libId }
            if (d != null) "${d.name} · 剩余 ${fmtGB(d.freeMB)}" else ""
        } else {
            val total = host.disks.sumOf { it.freeMB }
            if (host.disks.isEmpty()) "" else "共剩余 ${fmtGB(total)}"
        }
        diskInfo.text = text
    }

    private fun fmtGB(mb: Long): String = if (mb >= 1024) String.format("%.1f TB", mb / 1024f / 1024f)
    else String.format("%.1f GB", mb / 1024f)

    // ---------- 小工具 ----------

    /** 统一的「更多」动作面板:改用 Sheet 视觉(拖动条 + 圆角卡片行),替代默认 PopupMenu 的突兀样式。 */
    private fun showActionSheet(title: String?, actions: List<Pair<String, () -> Unit>>) {
        val sheet = Sheet(ctx, title ?: "操作")
        for ((label, action) in actions) {
            val destructive = label.startsWith("删除") || label.startsWith("清空") || label.contains("移除")
            sheet.row(0, label, destructive = destructive, onClick = action)
        }
        sheet.show()
    }
}
