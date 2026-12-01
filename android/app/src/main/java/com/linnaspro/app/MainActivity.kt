package com.linnaspro.app

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.backup.PhotoBackupScheduler
import com.linnaspro.app.data.NasRepository
import com.linnaspro.app.space.SpaceNotifyConfig
import com.linnaspro.app.space.SpaceNotifyPermission
import com.linnaspro.app.space.SpaceNotifyScheduler
import com.linnaspro.app.domain.ConnEffect
import com.linnaspro.app.domain.ConnEvent
import com.linnaspro.app.domain.BrowsePathState
import com.linnaspro.app.domain.ConnectionStateMachine
import com.linnaspro.app.domain.SettingsState
import com.linnaspro.app.domain.Tab
import com.linnaspro.app.ui.MainViewModel
import com.linnaspro.app.ui.tabs.MediaTabController
import com.linnaspro.app.ui.tabs.TransferTabController
import com.linnaspro.app.ui.tabs.TabHost
import com.linnaspro.app.transfer.TransferService
import com.linnaspro.app.upload.UploadService
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity(), TabHost {

    // Phase A3b:跨 Tab 共享能力由 TabHost 暴露,各 Tab 控制器只依赖接口。
    override val context: android.content.Context get() = this
    override val client = LinNasProClient()

    // Phase A 渐进式现代化:仓库层 + 连接状态机(连接流程唯一事实源,见 domain/ConnectionStateMachine)
    private val repo = NasRepository(client)
    private val connMachine = ConnectionStateMachine()
    // Phase A3a:4 Tab 状态交给 ViewModel(纯判定在 domain/TabState,可 JVM 单测)
    private val mainVm: MainViewModel by viewModels()

    /** 兼容旧调用点:ViewModel 的 Tab 枚举 → R.id(旧 currentTab 语义)。 */
    private val currentTab: Int
        get() = when (mainVm.currentTab) {
            Tab.Files -> R.id.tab_files
            Tab.Media -> R.id.tab_media
            Tab.Transfers -> R.id.tab_transfers
            Tab.Settings -> R.id.tab_settings
        }

    /** 扫电脑上的配对二维码,免手输地址。*/
    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) return@registerForActivityResult
        val s = Discovery.parsePair(contents)
        if (s == null) {
            toast("二维码内容无法识别")
            return@registerForActivityResult
        }
        ServerConfig.baseUrl = s.baseUrl
        toast("已连接 ${s.ip}:${s.port}")
        connectAndLoad()
    }

    private fun startQrScan() {
        val opts = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("对准电脑 LinNasPro 配对页上的二维码")
            setBeepEnabled(false)
            // 扫码页锁定竖屏(与 manifest 覆盖 zxing 的 sensorLandscape 呼应)
            setOrientationLocked(true)
        }
        try {
            scanLauncher.launch(opts)
        } catch (e: Exception) {
            toast("无法打开相机:${e.message}")
        }
    }

    private lateinit var fileAdapter: FileListAdapter
    // Phase A3b:媒体 Tab 的视图绑定 / 加载 / 交互已搬到 ui/tabs/MediaTabController
    private lateinit var mediaTab: MediaTabController
    // Phase A3b:传输 Tab 的三段列表渲染与管理已搬到 ui/tabs/TransferTabController
    private lateinit var transferTab: TransferTabController

    private var libs: List<Library> = emptyList()
    // Phase A2c:文件 Tab 路径/面包屑/返回键收进纯状态类(可单测)
    private val pathState = BrowsePathState()
    private var allRows: List<ListRow> = emptyList()
    private var serverVersion = ""

    // 长按多选:长按任一文件进入选择模式,之后单击行勾选/取消。
    private var selecting = false
    private val selectedVps = linkedSetOf<String>()
    // 正在分享到对话空间的 vpath:防重复点击(每次调用另生成幂等 clientId)
    private val spaceSharing = mutableSetOf<String>()
    private lateinit var batchBar: View
    private lateinit var batchCount: TextView
    private lateinit var fabUpload: View

    // 视图
    private lateinit var connDot: View
    private lateinit var connText: TextView
    private lateinit var crumbsBar: LinearLayout
    private lateinit var fileList: RecyclerView
    private lateinit var fileGrid: RecyclerView
    private lateinit var filesEmpty: View
    private lateinit var diskInfo: TextView
    private lateinit var gridAdapter: FileGridAdapter
    private var disksList: List<DiskInfo> = emptyList()
    private var viewMode = "list"
    private var sortKey = "name"
    private var sortAsc = true
    // v1.8.0 文件列表筛选(类型/大小/时间)
    private var typeFilter = "all"   // all/dir/video/image/audio/archive/other
    private var sizeFilter = "all"   // all/lt10m/b10_100m/b100m_1g/gt1g
    private var timeFilter = "all"   // all/today/7d/30d
    private var globalSearch = false
    private var searchSeq = 0
    private lateinit var searchInput: TextInputEditText
    private lateinit var swBackup: MaterialSwitch
    private lateinit var swWifi: MaterialSwitch
    private lateinit var etBackupDir: TextInputEditText
    private lateinit var backupStatus: TextView
    private lateinit var setServer: TextView
    private lateinit var setServerAddr: TextView
    private lateinit var setToken: TextView
    private lateinit var setServerVersion: TextView
    private lateinit var setAppVersion: TextView
    private lateinit var setDownloadDir: TextView
    private lateinit var spaceBadge: TextView
    private var lastSpaceStatusAt = -10000L
    private var spaceStatusRunning = false

    private val handler = Handler(Looper.getMainLooper())
    // v1.8.1 传输页:复用行视图(此前每秒重建整页 → 进度条反复从 0 动画,看起来在闪烁)

    private val poller = object : Runnable {
        override fun run() {
            if (currentTab == R.id.tab_transfers) transferTab.refresh()
            if (SystemClock.elapsedRealtime() - lastSpaceStatusAt >= 10000) refreshSpaceUnread()
            handler.postDelayed(this, 1000)
        }
    }

    // 用 ACTION_OPEN_DOCUMENT 多选:部分文件管理器对 GET_CONTENT 只允许单选,
    // 这里统一走系统文档选择器,长按/勾选即可一次选多个文件。
    private val pickFile =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            if (pathState.atRoot) { toast("先进入一个存储库"); return@registerForActivityResult }
            for (u in uris) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        u, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                enqueueUpload(u)
            }
            // 选完文件直接切到「传输」页,让上传记录/进度立即可见。
            selectTab(2)
            transferTab.refresh()
        }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    /** v1.8.0:用户用系统文件夹选择器挑一个可见的下载目录(SAF),长期保存权限。 */
    private val downloadTreeLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                contentResolver.takePersistableUriPermission(uri, flags)
                UiPrefs.setDownloadTree(this, uri.toString())
                val name = queryTreeName(uri)
                UiPrefs.setDownloadTreeName(this, name)
                setDownloadDir.text = name
                toast("下载将保存到「$name」")
            } catch (e: Exception) {
                toast("无法使用该文件夹:${e.message ?: "权限被拒绝"}")
            }
        }

    private fun queryTreeName(uri: Uri): String = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        } ?: uri.lastPathSegment ?: "已选文件夹"
    } catch (_: Exception) {
        uri.lastPathSegment ?: "已选文件夹"
    }

    private val loginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            // 登录成功,继续加载主流程
            connectAndLoad(silent = true)
        } else {
            // 跳过登录:用访问口令继续,口令无效时由各请求报错提示
            loadAfterAuth()
        }
    }

    override fun canWrite(): Boolean = ServerConfig.sessionRole != "viewer"

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        lifecycleScope.launch {
            try {
                OfflineDownloader.recoverInterrupted(this@MainActivity)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("检查离线下载状态失败:${e.message ?: "未知错误"}")
            }
        }
        setContentView(R.layout.activity_main)
        viewMode = UiPrefs.viewMode(this)
        sortKey = UiPrefs.sortKey(this)
        sortAsc = UiPrefs.sortAsc(this)

        connDot = findViewById(R.id.connDot)
        connText = findViewById(R.id.connText)
        crumbsBar = findViewById(R.id.crumbs)
        fileList = findViewById(R.id.fileList)
        fileGrid = findViewById(R.id.fileGrid)
        diskInfo = findViewById(R.id.diskInfo)
        filesEmpty = findViewById(R.id.filesEmpty)
        searchInput = findViewById(R.id.searchInput)
        swBackup = findViewById(R.id.swBackup)
        swWifi = findViewById(R.id.swWifi)
        etBackupDir = findViewById(R.id.etBackupDir)
        backupStatus = findViewById(R.id.backupStatus)
        setServer = findViewById(R.id.setServer)
        setServerAddr = findViewById(R.id.setServerAddr)
        setToken = findViewById(R.id.setToken)
        setServerVersion = findViewById(R.id.setServerVersion)
        setAppVersion = findViewById(R.id.setAppVersion)
        setDownloadDir = findViewById(R.id.setDownloadDir)

        fileAdapter = FileListAdapter(
            { vp -> client.thumbUrl(vp) },
            ::onRowOpen,
            ::onRowMore,
            resumeLabelFor = { vpath ->
                val min = PlaybackStore.remainingMin(this, vpath)
                if (min > 0) "继续观看 · 还剩约 $min 分钟" else null
            },
            hiddenFor = { e -> isMediaHidden(vpathOf(e)) },
            selectingFor = { selecting },
            selectedFor = { row -> row is ListRow.FileRow && vpathOf(row.e) in selectedVps },
            onLongPress = { row, _ -> startSelection(row) },
        )
        fileList.layoutManager = LinearLayoutManager(this)
        fileList.adapter = fileAdapter

        gridAdapter = FileGridAdapter(
            { vp -> client.thumbUrl(vp) }, ::onRowOpen, ::onRowMore,
            hiddenFor = { e -> isMediaHidden(vpathOf(e)) },
            selectingFor = { selecting },
            selectedFor = { row -> row is ListRow.FileRow && vpathOf(row.e) in selectedVps },
            onLongPress = { row, _ -> startSelection(row) },
        )
        fileGrid.layoutManager = GridLayoutManager(this, 2)
        fileGrid.adapter = gridAdapter

        batchBar = findViewById(R.id.batchBar)
        batchCount = findViewById(R.id.batchCount)
        findViewById<View>(R.id.btnBatchCancel).setOnClickListener { exitSelection() }
        findViewById<View>(R.id.btnBatchAll).setOnClickListener {
            selectedVps.clear()
            selectedVps.addAll(allRows.filterIsInstance<ListRow.FileRow>().map { vpathOf(it.e) })
            renderSelection()
        }
        findViewById<View>(R.id.btnBatchMore).setOnClickListener {
            val picked = selectedEntries()
            if (picked.isEmpty()) toast("请先选择文件") else showBatchActions(picked)
        }

        // Phase A3b:媒体 / 传输 Tab 的视图绑定与交互搬进各自 Controller
        val tabRoot = findViewById<View>(android.R.id.content)
        mediaTab = MediaTabController(this).also { it.bind(tabRoot) }
        transferTab = TransferTabController(this).also { it.bind(tabRoot) }

        findViewById<View>(R.id.btnRefresh).setOnClickListener { connectAndLoad(silent = true) }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showTopMenu(it) }
        fabUpload = findViewById(R.id.fabUpload)
        fabUpload.setOnClickListener {
            if (pathState.atRoot) toast("先进入一个存储库") else pickFile.launch(arrayOf("*/*"))
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = onSearchChanged()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        setupBottomNav()
        setupBackup()
        setupSettings()
        setupSortView()
        setupTheme()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBack() }
        })

        findViewById<View>(R.id.btnClearFinished).setOnClickListener {
            UploadService.clearFinished()
            transferTab.refresh()
        }

        if (ServerConfig.baseUrl.isBlank()) {
            showDiscoveryDialog()
        } else {
            connectAndLoad(silent = true)
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(poller)
        // 默认密码未修改:先弹强制改密,其它接口会被服务端 403 拦截。
        if (ServerConfig.mustChangePassword) ensureDefaultPasswordChanged()
        // M7:多用户会话闲置超时失效后,回到页面时校验并重新登录(Phase A:改走仓库层)
        if (ServerConfig.multiUser && ServerConfig.sessionToken.isNotBlank()) {
            lifecycleScope.launch {
                val me = repo.authMe()
                if (me == null || me.username.isBlank()) {
                    ServerConfig.clearSession()
                    bindSettings()
                    launchLogin()
                } else if (me.mustChangePassword) {
                    ensureDefaultPasswordChanged()
                } else if (me.username != ServerConfig.sessionUser || me.role != ServerConfig.sessionRole) {
                    ServerConfig.sessionUser = me.username
                    ServerConfig.sessionRole = me.role
                    bindSettings()
                }
            }
        }
    }
    override fun onPause() { super.onPause(); handler.removeCallbacks(poller) }

    /** 前台每 10 秒刷新设置页对话入口角标;旧服务端或离线时静默保留现状。 */
    private fun refreshSpaceUnread() {
        if (ServerConfig.baseUrl.isBlank() || spaceStatusRunning || !::spaceBadge.isInitialized) return
        lastSpaceStatusAt = SystemClock.elapsedRealtime()
        spaceStatusRunning = true
        lifecycleScope.launch {
            try {
                val status = withContext(Dispatchers.IO) { client.spaceStatus() }
                val badge = spaceUnreadBadge(status.unread)
                spaceBadge.text = badge
                spaceBadge.visibility = if (badge.isEmpty()) View.GONE else View.VISIBLE
            } catch (_: Exception) {
                // 未读只是辅助提示,不能影响文件与设置主页。
            } finally {
                spaceStatusRunning = false
            }
        }
    }

    // ---------- 导航 ----------

    private fun setupBottomNav() {
        val nav = findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val csl = ColorStateList(states, intArrayOf(ThemeColors.primary(this), ThemeColors.textDim(this)))
        nav.itemIconTintList = csl
        nav.itemTextColor = csl
        nav.setOnItemSelectedListener { item ->
            // Phase A3a:可见性 / FAB 判定走 MainViewModel→TabState(纯逻辑可单测),行为 1:1。
            val tab = Tab.fromId(item.itemId, R.id.tab_files, R.id.tab_media, R.id.tab_transfers, R.id.tab_settings)
            val v = mainVm.select(tab, canWrite())
            UiPrefs.setLastTab(this, item.itemId)
            // P3:页面切换 200ms ease-out 淡入 + 轻微上移(替代硬切,A10)。
            animatePageIn(findViewById<View>(R.id.pageFiles), v.showFiles)
            animatePageIn(findViewById<View>(R.id.pageMedia), v.showMedia)
            animatePageIn(findViewById<View>(R.id.pageTransfers), v.showTransfers)
            animatePageIn(findViewById<View>(R.id.pageSettings), v.showSettings)
            findViewById<View>(R.id.fabUpload).visibility = if (v.showFab) View.VISIBLE else View.GONE
            when (tab) {
                Tab.Media -> mediaTab.onTabSelected()
                Tab.Transfers -> { transferTab.refresh(); updateBackupStatus() }
                Tab.Settings -> { bindSettings(); SpaceNotifyPermission.requestIfNeeded(this) }
                Tab.Files -> Unit
            }
            true
        }
        restoreTab()
    }

    /** P3:页面切换动效。可见时 200ms ease-out 淡入 + 12dp 上移;不可见直接 GONE。 */
    private fun animatePageIn(page: View, show: Boolean) {
        if (!show) {
            page.visibility = View.GONE
            page.alpha = 1f
            page.translationY = 0f
            return
        }
        page.visibility = View.VISIBLE
        page.alpha = 0f
        page.translationY = dp(12).toFloat()
        page.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(200)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    /** 主题切换会 recreate 重建 Activity:恢复上次所在的 tab,而不是回到文件页。 */
    private fun restoreTab() {
        val id = UiPrefs.lastTab(this)
        if (id == R.id.tab_files) return
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav)
            .selectedItemId = id
    }

    /** 切到底部导航 tab:0 文件 / 1 媒体 / 2 传输 / 3 设置。 */
    override fun selectTab(index: Int) {
        exitSelection()
        val id = intArrayOf(R.id.tab_files, R.id.tab_media, R.id.tab_transfers, R.id.tab_settings)[index]
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav)
            .selectedItemId = id
    }

    private fun handleBack() {
        if (selecting) { exitSelection(); return }
        // 媒体页文件夹模式:先在目录树里返回上一级
        if (currentTab == R.id.tab_media && mediaTab.folderBack()) return
        // 设置页二级页:手势/系统返回先回设置首页,而不是退到其它 Tab
        if (currentTab == R.id.tab_settings) {
            val sp = UiPrefs.settingsPage(this).coerceIn(0, 4)
            if (sp > 0) { showSettingsPageForBack(0); return }
            // 已回到设置首页,继续走默认返回(切到文件页)
        }
        if (currentTab != R.id.tab_files) {
            (findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav))
                .selectedItemId = R.id.tab_files
            return
        }
        when (val b = pathState.back()) {
            is BrowsePathState.BackResult.ExitApp -> moveTaskToBack(true)
            is BrowsePathState.BackResult.GoUp -> navigateTo(b.vpath)
            BrowsePathState.BackResult.GoRoot -> showRoot()
        }
    }

    /** 供系统返回手势调用:回到设置首页(不跳 Tab)。复用 showSettingsPage(0) 的可见性逻辑。 */
    private fun showSettingsPageForBack(page: Int) {
        val visible = when (page) {
            1 -> setOf(R.id.settingsPageConnection)
            2 -> setOf(R.id.settingsPageContent)
            3 -> setOf(R.id.settingsPageAdmin)
            4 -> setOf(R.id.settingsPageAppearance)
            else -> setOf(R.id.tvSettingsHome, R.id.cardSettingsHome, R.id.tvSecAbout, R.id.cardAbout)
        }
        val ids = listOf(
            R.id.tvSettingsHome, R.id.cardSettingsHome,
            R.id.settingsPageConnection, R.id.settingsPageContent,
            R.id.settingsPageAdmin, R.id.settingsPageAppearance,
            R.id.tvSecAbout, R.id.cardAbout,
        )
        ids.forEach { id ->
            val v = findViewById<View>(id)
            if (id in visible) animatePageIn(v, true) else v.visibility = View.GONE
        }
        UiPrefs.setSettingsPage(this, page)
        findViewById<View>(R.id.btnSettingsBack).visibility = if (page == 0) View.GONE else View.VISIBLE
        findViewById<View>(R.id.pageSettings).scrollTo(0, 0)
    }

    // ---------- 连接 ----------

    private fun setConnState(state: String) {
        val (color, label) = when (state) {
            "online" -> R.color.mint to "已连接"
            "connecting" -> R.color.amber to "连接中"
            else -> R.color.danger to "未连接"
        }
        connDot.backgroundTintList = ContextCompat.getColorStateList(this, color)
        connText.text = label
    }

    /** 执行连接状态机产出的副作用(点灯/弹窗/跳登录/清会话/toast)。 */
    private fun List<ConnEffect>.executeConnEffects() {
        for (fx in this) when (fx) {
            is ConnEffect.SetLed -> setConnState(
                when (fx.status) {
                    ConnectionStateMachine.ConnStatus.Online -> "online"
                    ConnectionStateMachine.ConnStatus.Connecting -> "connecting"
                    ConnectionStateMachine.ConnStatus.Offline -> "offline"
                }
            )
            is ConnEffect.ShowDiscovery -> showDiscoveryDialog()
            is ConnEffect.ShowLogin -> launchLogin()
            is ConnEffect.ClearSession -> { ServerConfig.clearSession(); bindSettings() }
            is ConnEffect.Toast -> toast(fx.msg)
        }
    }

    private fun connectAndLoad(silent: Boolean = false) {
        if (ServerConfig.baseUrl.isBlank()) { showDiscoveryDialog(); return }
        connMachine.on(ConnEvent.ProbeStarted).executeConnEffects()
        lifecycleScope.launch {
            val ok = repo.health()
            connMachine.on(ConnEvent.HealthResult(ok, libs.isEmpty(), silent)).executeConnEffects()
            if (!ok) return@launch
            // M7 多用户:探测 /api/auth/status,未登录则跳登录页
            val auth = repo.authStatus()
            val multiUser = auth?.optBoolean("multiUser") == true
            ServerConfig.multiUser = multiUser
            connMachine.on(ConnEvent.AuthStatusResult(multiUser, ServerConfig.sessionToken.isNotBlank())).executeConnEffects()
            if (multiUser && ServerConfig.sessionToken.isBlank()) return@launch
            loadAfterAuth(silent)
        }
    }

    private fun launchLogin() {
        loginLauncher.launch(Intent(this, LoginActivity::class.java))
    }

    private fun loadAfterAuth(silent: Boolean = true) {
        if (!ensureDefaultPasswordChanged()) return
        lifecycleScope.launch {
            val loadedLibs = try { repo.libs() }
            catch (e: PasswordChangeRequiredException) {
                withContext(Dispatchers.Main) { ensureDefaultPasswordChanged() }
                return@launch
            } catch (e: Exception) {
                connMachine.on(ConnEvent.LibsResult(false, ServerConfig.multiUser, e.message)).executeConnEffects()
                return@launch
            }
            val loadedDisks = repo.call { client.disks() }
            serverVersion = repo.call { client.version() }
            // 服务端自定义显示名(如「客厅NAS」):缓存后用于替代 IP 展示。
            val remoteName = repo.call { client.serverName() }
            if (remoteName.isNotBlank()) Prefs.setServerName(ServerConfig.baseUrl, remoteName)
            withContext(Dispatchers.Main) {
                libs = loadedLibs
                disksList = loadedDisks
                connMachine.on(ConnEvent.LibsResult(true, ServerConfig.multiUser)).executeConnEffects()
                bindSettings()
                if (pathState.atRoot) showRoot() else loadDir()
                updateDiskInfo()
            }
        }
    }

    private fun showRoot() {
        exitSelection()
        pathState.showRoot()
        allRows = libs.map { ListRow.Lib(it) }
        renderCrumbs()
        applyAndSubmit(allRows)
    }

    private fun enterLib(lib: Library) {
        exitSelection()
        pathState.enterLib(lib)
        loadDir()
    }

    private fun navigateTo(vpath: String) {
        exitSelection()
        pathState.navigateTo(vpath)
        if (pathState.atRoot) showRoot() else loadDir()
    }

    private fun loadDir() {
        val path = pathState.path
        if (path.isEmpty()) { showRoot(); return }
        lifecycleScope.launch {
            try {
                val resp = withContext(Dispatchers.IO) { client.ls(path) }
                withContext(Dispatchers.Main) {
                    allRows = resp.entries.map { ListRow.FileRow(it) }
                    filterFiles()
                    filesEmpty.visibility = if (resp.entries.isEmpty()) View.VISIBLE else View.GONE
                    renderCrumbs()
                }
            } catch (e: Exception) {
                toast("加载失败: ${e.message}")
            }
        }
    }

    private fun filterFiles() {
        val raw = searchInput.text?.toString()?.trim().orEmpty()
        val q = raw.lowercase()
        if (q.length >= 2) FavoritesStore.addSearch(this, raw)
        val byQuery = if (q.isEmpty()) allRows else allRows.filter {
            when (it) {
                is ListRow.Lib -> it.lib.name.lowercase().contains(q)
                is ListRow.FileRow -> it.e.name.lowercase().contains(q)
            }
        }
        applyAndSubmit(byQuery.filter { rowMatchesFilters(it) })
        runCatching {
            findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSort)
                .text = sortLabelText()
        }
    }

        /** v1.8.0 类型 / 大小 / 时间筛选(委托 FileFilters 纯函数,便于单测)。 */
    private fun rowMatchesFilters(row: ListRow): Boolean {
        if (row !is ListRow.FileRow) return true
        return FileFilters.matches(row.e, typeFilter, sizeFilter, timeFilter, System.currentTimeMillis())
    }

    private fun hasActiveFilter(): Boolean =
        typeFilter != "all" || sizeFilter != "all" || timeFilter != "all"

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
            val label = libs.firstOrNull { parent == "/" + it.id }?.name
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
                val sep = TextView(this).apply {
                    text = "/"
                    setTextColor(ThemeColors.outline(this@MainActivity))
                    textSize = 12f
                    setPadding(dp(2), 0, dp(2), 0)
                }
                crumbsBar.addView(sep)
            }
            crumbsBar.addView(chip(label, i == crumbs.size - 1) { navigateTo(vp) })
        }
    }

    private fun chip(label: String, active: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(
                if (active) ThemeColors.primary(this@MainActivity)
                else ThemeColors.textDim(this@MainActivity)
            )
            textSize = 13f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(150)
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_pill)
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
                FavoritesStore.touchRecent(this, FavoritesStore.Ref(vpNow, e.name, e.isDir))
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

    private fun exitSelection() {
        if (!selecting && selectedVps.isEmpty()) return
        selecting = false
        selectedVps.clear()
        renderSelection()
    }

    private fun renderSelection() {
        if (::batchBar.isInitialized) {
            batchBar.visibility = if (selecting) View.VISIBLE else View.GONE
            batchCount.text = "已选 ${selectedVps.size} 项"
        }
        if (::fabUpload.isInitialized) {
            fabUpload.visibility = if (selecting) View.GONE else View.VISIBLE
        }
        if (::fileAdapter.isInitialized) fileAdapter.notifyDataSetChanged()
        if (::gridAdapter.isInitialized) gridAdapter.notifyDataSetChanged()
    }

    /** 当前目录中真正被选中的条目(目录切换后自动忽略不存在的)。 */
    private fun selectedEntries(): List<Entry> =
        allRows.filterIsInstance<ListRow.FileRow>().map { it.e }
            .filter { vpathOf(it) in selectedVps }

    private fun onRowMore(row: ListRow, anchor: View) {
        if (row !is ListRow.FileRow) return
        val e = row.e
        val vp = e.vpath ?: pathState.childPath(e.name)
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val playable = !e.isDir && (ext in FileListAdapter.VIDEO || ext in FileListAdapter.AUDIO)
        val offline = OfflineStore.get(this, vp)
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (canWrite()) {
            actions += "重命名" to { renameDialog(vp, e.name) }
            actions += "删除" to { deleteConfirm(vp, e) }
            actions += "移动到…" to { showDirPicker { dest -> transferEntry(vp, dest, move = true) } }
            actions += "复制到…" to { showDirPicker { dest -> transferEntry(vp, dest, move = false) } }
            if (!e.isDir && !currentLibReadOnly()) actions += "移入保险箱" to { moveToVault(vp) }
            actions += "分享链接…" to {
                startActivity(Intent(this, SharesActivity::class.java).apply {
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
        if (playable) {
            when (offline?.status) {
                OfflineStore.ST_DONE -> actions += "移除离线缓存" to { transferTab.toggleOffline(vp, e) }
                OfflineStore.ST_DOWNLOADING, OfflineStore.ST_PAUSED ->
                    actions += "离线下载中…" to { transferTab.toggleOffline(vp, e) }
                else -> actions += "缓存到手机" to { transferTab.toggleOffline(vp, e) }
            }
        }
        // M27:加入合集(任意登录角色,含 viewer;合集是自己的数据)
        actions += "加入合集…" to { CollectionPicker.show(lifecycleScope, this, client, listOf(vp)) }
        // M27:媒体库排除(仅管理员;属于系统级写,与服务端 /api/libs/media-hide 守卫一致)
        if (ServerConfig.sessionRole == "admin") {
            val hidden = isMediaHidden(vp)
            actions += (if (hidden) "恢复媒体库展示" else "不在媒体库展示") to {
                toggleMediaHide(vp, hidden = !hidden)
            }
        }
        val fav = FavoritesStore.isFavorite(this, vp)
        actions += (if (fav) "取消收藏" else "收藏") to {
            val nowFav = FavoritesStore.toggleFavorite(this, FavoritesStore.Ref(vp, e.name, e.isDir))
            toast(if (nowFav) "已收藏" else "已取消收藏")
        }
        showActionSheet(e.name, actions)
    }

    /** 把文件作为链接分享到对话空间;失败时展示服务端返回的可读消息。 */
    private fun shareToSpace(vp: String) {
        if (!spaceSharing.add(vp)) return
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    client.shareSpaceFile(vp, clientId = UUID.randomUUID().toString())
                }
                toast("已分享到对话空间")
            } catch (e: Exception) {
                toast("分享失败：${e.message ?: "未知错误"}")
            } finally {
                spaceSharing.remove(vp)
            }
        }
    }

    // ---------- M27 媒体库排除(MediaHide) ----------

    /** vp 形如 /libId/rel/path;服务端 MediaHide 存相对库根路径(正斜杠),精确或目录前缀命中。 */
    private fun isMediaHidden(vp: String): Boolean {
        val libId = vp.trimStart('/').substringBefore('/')
        val lib = libs.firstOrNull { it.id == libId } ?: return false
        if (lib.mediaHide.isEmpty()) return false
        val rel = "/" + vp.trimStart('/').substringAfter('/', "")
        return lib.mediaHide.any { h ->
            val hh = if (h.startsWith('/')) h else "/$h"
            hh == rel || rel.startsWith("$hh/")
        }
    }

    /** 切换单条目的媒体库排除;成功后刷新库配置并重载当前目录以更新徽标。 */
    private fun toggleMediaHide(vp: String, hidden: Boolean) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { client.mediaHide(vp, hidden) }.getOrDefault(false) }
            withContext(Dispatchers.Main) {
                if (ok) {
                    toast(if (hidden) "已不在媒体库展示" else "已恢复媒体库展示")
                    refreshLibs { if (!pathState.atRoot) loadDir() else showRoot() }
                } else {
                    toast("操作失败(需管理员权限)")
                }
            }
        }
    }

    /** 批量切换媒体库排除。 */
    private fun batchMediaHide(vps: List<String>, hidden: Boolean) {
        lifecycleScope.launch {
            var ok = 0
            var fail = 0
            for (vp in vps) {
                if (withContext(Dispatchers.IO) { runCatching { client.mediaHide(vp, hidden) }.getOrDefault(false) }) ok++ else fail++
            }
            withContext(Dispatchers.Main) {
                toast("已处理 $ok 项${if (fail > 0) ",失败 $fail 项" else ""}")
                exitSelection()
                refreshLibs { if (!pathState.atRoot) loadDir() else showRoot() }
            }
        }
    }

    /** 仅刷新库配置(不重连),用于 media-hide 等改动后更新本地缓存与徽标。 */
    private fun refreshLibs(onDone: (() -> Unit)? = null) {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { repo.libs() }.getOrNull() }
            withContext(Dispatchers.Main) {
                loaded?.let { libs = it }
                onDone?.invoke()
            }
        }
    }

    private fun downloadZip(vp: String, e: Entry) {
        val base = (if (e.isDir) e.name else e.name.substringBeforeLast('.')).ifBlank { "下载" }
        val zipName = "$base.zip"
        transferTab.startDownload(client.zipUrl(listOf(vp), zipName), zipName, TransferStore.KIND_ZIP)
    }

    /** P1:/api/info 详情弹窗(文件夹给递归统计,媒体给 ffprobe 技术信息),改为分组 Sheet。 */
    private fun showInfoDialog(vp: String, e: Entry) {
        lifecycleScope.launch {
            val info = try {
                withContext(Dispatchers.IO) { client.info(vp) }
            } catch (ex: Exception) {
                toast("读取详情失败:${ex.message}")
                return@launch
            }
            val sheet = Sheet(this@MainActivity, info.name.ifBlank { e.name }, if (info.isDir) "文件夹详情" else "文件详情")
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
                ext in FileListAdapter.VIDEO || ext in FileListAdapter.AUDIO -> lifecycleScope.launch {
                    // 已离线缓存则直接播本地文件;字幕走服务端 /api/subtitle。
                    val local = OfflineStore.localFile(this@MainActivity, vp)
                    val sub = withContext(Dispatchers.IO) { findSubtitle(vp) }
                    val url = local?.let { "file://" + it.absolutePath } ?: client.rawUrl(vp)
                    val (pl, idx) = playlistFor(vp)
                    startPlayer(url, e.name, vp, sub, pl, idx)
                }
                ext in transcode -> {
                    val (pl, idx) = playlistFor(vp)
                    startPlayer(client.streamUrl(vp), e.name, vp, null, pl, idx)
                }
                ext in FileListAdapter.IMAGE ->
                    openImageGallery(vp, allRows.mapNotNull { (it as? ListRow.FileRow)?.e })
                else -> {
                    transferTab.startDownload(client.rawUrl(vp, true), e.name, TransferStore.KIND_DOWNLOAD)
                }
            }
        } catch (_: Exception) {
            toast("没有可用的打开方式")
        }
    }

    /** 把一组图片交给应用内浏览器(左右滑动切换),currentVp 用于定位起始页。 */
    private fun openImageGallery(currentVp: String, rows: List<Entry>) {
        val imgs = rows.filter {
            !it.isDir && it.name.substringAfterLast('.', "").lowercase() in FileListAdapter.IMAGE
        }
        if (imgs.isEmpty()) { toast("没有可浏览的图片"); return }
        val vpaths = ArrayList<String>()
        val names = ArrayList<String>()
        val urls = ArrayList<String>()
        for (e in imgs) {
            val vp = e.vpath ?: pathState.childPath(e.name)
            vpaths.add(vp)
            names.add(e.name)
            urls.add(client.rawUrl(vp))
        }
        ImageActivity.start(this, vpaths, names, urls, vpaths.indexOf(currentVp).coerceAtLeast(0))
    }

    /** 浏览已缓存的图片(本地 file://,无网也能看)。 */
    override fun openOfflineGallery(cur: OfflineStore.Item) {
        val items = OfflineStore.all(this).filter {
            it.name.substringAfterLast('.', "").lowercase() in FileListAdapter.IMAGE
        }
        val vpaths = ArrayList<String>()
        val names = ArrayList<String>()
        val urls = ArrayList<String>()
        for (item in items) {
            val f = OfflineStore.localFile(this, item.vpath) ?: continue
            vpaths.add(item.vpath)
            names.add(item.name)
            urls.add("file://" + f.absolutePath)
        }
        if (vpaths.isEmpty()) { toast("没有可浏览的缓存图片"); return }
        ImageActivity.start(this, vpaths, names, urls, vpaths.indexOf(cur.vpath).coerceAtLeast(0))
    }

    /** P2:从当前浏览上下文(目录列表/全局搜索/媒体页)构建可播放列表,返回 (JSON 数组, 当前下标)。 */
    override fun playlistFor(currentVp: String): Pair<String, Int> {
        val rows: List<Entry> = when {
            currentTab != R.id.tab_media -> allRows.mapNotNull { (it as? ListRow.FileRow)?.e }
            // 文件夹模式:选集只在本目录内(和用户看到的列表一致),不再跨目录串台
            mediaTab.mode == "folder" -> mediaTab.filesInFolder()
            // 全部模式:一个视频/音乐类型下的全部条目
            else -> mediaTab.allEntries
        }
        val playable = rows.filter { it ->
            val x = it.name.substringAfterLast('.', "").lowercase()
            !it.isDir && (x in FileListAdapter.VIDEO || x in FileListAdapter.AUDIO)
        }
        val vps = playable.map { it.vpath ?: pathState.childPath(it.name) }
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

    /** P1:用服务端 /api/subtitle 找同目录字幕(优先中文),返回可播放的 VTT 地址。 */
    override fun findSubtitle(vpath: String): String? {
        val tracks = try {
            client.subtitles(vpath)
        } catch (_: Exception) {
            return null
        }
        if (tracks.isEmpty()) return null
        val pick = tracks.firstOrNull { it.lang.startsWith("zh") } ?: tracks.first()
        return client.absoluteUrl(pick.url)
    }

    override fun startPlayer(url: String, title: String, vpath: String, subtitle: String?,
                             playlist: String, playIndex: Int) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, url)
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_VPATH, vpath)
            subtitle?.let { putExtra(PlayerActivity.EXTRA_SUB, it) }
            putExtra(PlayerActivity.EXTRA_PLAYLIST, playlist)
            putExtra(PlayerActivity.EXTRA_PLAY_INDEX, playIndex)
        })
    }

    private fun showTopMenu(anchor: View) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        // 上传 / 设置页没有文件列表,不展示新建文件夹与筛选类操作。
        val browseMenu = currentTab == R.id.tab_files || currentTab == R.id.tab_media
        if (browseMenu && canWrite()) actions += "新建文件夹" to { mkdirDialog() }
        actions += "重新扫描服务器" to { connectAndLoad(silent = true) }
        actions += "连接其他服务器" to { showDiscoveryDialog() }
        actions += "合集…" to { CollectionsActivity.start(this) }
        actions += "收藏与最近…" to { showFavoritesAndRecents() }
        actions += "内容搜索(正文)…" to { showContentSearch() }
        actions += "搜索历史…" to { showSearchHistory() }
        if (browseMenu) {
            actions += "按类型筛选…" to { chooseTypeFilter() }
            actions += "按大小筛选…" to { chooseSizeFilter() }
            actions += "按时间筛选…" to { chooseTimeFilter() }
            if (hasActiveFilter()) actions += "清除筛选" to {
                typeFilter = "all"; sizeFilter = "all"; timeFilter = "all"
                filterFiles(); toast("已清除筛选")
            }
        }
        showActionSheet("更多", actions)
    }

    // ---------- 收藏 / 最近 / 搜索历史 / 筛选 ----------

    private fun showFavoritesAndRecents() {
        // 只展示普通存储库(/libN/...)的数据:保险箱的收藏/最近由保险箱页面单独维护,
        // 这里再做一次路径过滤,避免历史版本残留数据混入普通界面。
        val favs = FavoritesStore.favorites(this).filter { it.vpath.startsWith("/lib") }
        val recents = FavoritesStore.recents(this).filter { it.vpath.startsWith("/lib") }
        if (favs.isEmpty() && recents.isEmpty()) { toast("还没有收藏或最近访问"); return }
        lifecycleScope.launch {
            // 服务端「最近播放」按账号保存,换设备也能接着看;失败则只展示本地记录。
            val played = withContext(Dispatchers.IO) {
                runCatching { client.playbackRecent(20) }.getOrDefault(emptyList())
            }.filter { it.vpath.startsWith("/lib") }
            val sheet = Sheet(this@MainActivity, "收藏与最近")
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
                    FavoritesStore.clearRecents(this@MainActivity); toast("已清空最近访问")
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
    private fun showContentSearch() {
        val sheet = Sheet(this, "内容搜索", "在已索引的文本文件中搜索正文,需服务端开启内容索引")
        sheet.input("关键词(至少 2 个字符)", "")
        sheet.primary("搜索") {
            val q = sheet.value().trim()
            if (q.length < 2) { toast("请输入至少 2 个字符"); return@primary }
            sheet.dismiss()
            runContentSearch(q)
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun runContentSearch(q: String) {
        lifecycleScope.launch {
            val hits = try {
                withContext(Dispatchers.IO) { client.searchContent(q) }
            } catch (e: Exception) {
                toast("搜索失败: ${e.message}")
                return@launch
            }
            val res = Sheet(this@MainActivity, "内容搜索:$q", "命中 ${hits.size} 个文件")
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

    private fun showSearchHistory() {
        val hist = FavoritesStore.searchHistory(this)
        if (hist.isEmpty()) { toast("暂无搜索历史"); return }
        val sheet = Sheet(this, "搜索历史")
        hist.forEach { q ->
            sheet.row(R.drawable.ic_history, q, onClick = {
                searchInput.setText(q)
                searchInput.setSelection(searchInput.text?.length ?: 0)
            })
        }
        sheet.danger("清空") {
            FavoritesStore.clearSearch(this); toast("已清空搜索历史")
        }
        sheet.tonal("关闭") { sheet.dismiss() }
        sheet.show()
    }

    private fun chooseTypeFilter() {
        val keys = arrayOf("all", "dir", "video", "image", "audio", "archive", "other")
        val names = arrayOf("全部", "仅文件夹", "视频", "图片", "音乐", "压缩包", "其他")
        val sheet = Sheet(this, "按类型筛选")
        keys.forEachIndexed { i, k ->
            sheet.row(0, names[i], checked = typeFilter == k, onClick = {
                typeFilter = k; filterFiles()
            })
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun chooseSizeFilter() {
        val keys = arrayOf("all", "lt10m", "b10_100m", "b100m_1g", "gt1g")
        val names = arrayOf("全部", "小于 10MB", "10–100MB", "100MB–1GB", "大于 1GB")
        val sheet = Sheet(this, "按大小筛选")
        keys.forEachIndexed { i, k ->
            sheet.row(0, names[i], checked = sizeFilter == k, onClick = {
                sizeFilter = k; filterFiles()
            })
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun chooseTimeFilter() {
        val keys = arrayOf("all", "today", "7d", "30d")
        val names = arrayOf("全部", "今天", "近 7 天", "近 30 天")
        val sheet = Sheet(this, "按时间筛选")
        keys.forEachIndexed { i, k ->
            sheet.row(0, names[i], checked = timeFilter == k, onClick = {
                timeFilter = k; filterFiles()
            })
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    // ---------- v1.8.0 多选 + 批量操作 ----------

    /** 当前目录可选条目(文件与文件夹)。 */
    private fun currentEntries(): List<Entry> =
        allRows.mapNotNull { (it as? ListRow.FileRow)?.e }

    private fun vpathOf(e: Entry): String = e.vpath ?: pathState.childPath(e.name)

    private fun showBatchActions(picked: List<Entry>) {
        val vps = picked.map { vpathOf(it) }
        val sheet = Sheet(this, "已选 ${picked.size} 项")
        sheet.row(R.drawable.ic_download, "打包下载(ZIP)") {
            val zipName = pathState.zipName(picked.size, picked[0].name)
            transferTab.startDownload(client.zipUrl(vps, zipName), zipName, TransferStore.KIND_ZIP)
        }
        if (canWrite()) {
            sheet.row(R.drawable.ic_trash_bin, "删除", destructive = true) { confirmBatchDelete(picked) }
            sheet.row(R.drawable.ic_folder, "移动到…") { showDirPicker { dest -> batchTransfer(vps, dest, move = true) } }
            sheet.row(R.drawable.ic_folder, "复制到…") { showDirPicker { dest -> batchTransfer(vps, dest, move = false) } }
            if (!currentLibReadOnly() && picked.any { !it.isDir }) {
                sheet.row(R.drawable.ic_lock, "移入保险箱") { confirmBatchVault(picked.filter { !it.isDir }) }
            }
        }
        // M27:加入合集
        sheet.row(R.drawable.ic_folder_add, "加入合集") { CollectionPicker.show(lifecycleScope, this, client, vps) }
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
        if (!canWrite()) { toast("只读账号无法删除"); return }
        val sheet = Sheet(this, "批量删除 ${picked.size} 项?", "可到回收站找回(若服务端启用了回收站)")
        sheet.danger("删除") {
            sheet.dismiss()
            lifecycleScope.launch {
                var ok = 0
                var fail = 0
                for (e in picked) {
                    try {
                        withContext(Dispatchers.IO) { client.delete(vpathOf(e)) }
                        ok++
                    } catch (_: Exception) {
                        fail++
                    }
                }
                toast("已删除 $ok 项${if (fail > 0) ",失败 $fail 项" else ""}")
                exitSelection()
                loadDir()
            }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun batchTransfer(vps: List<String>, dest: String, move: Boolean) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (move) client.move(vps, dest) else client.copy(vps, dest)
                }
                toast("已${if (move) "移动" else "复制"} ${vps.size} 项")
                exitSelection()
                loadDir()
            } catch (e: Exception) {
                toast("批量操作失败:${e.message}")
            }
        }
    }

    private fun batchOffline(picked: List<Entry>) {
        val files = picked.filter { !it.isDir }
        if (files.isEmpty()) { toast("只有文件可以离线缓存"); return }
        lifecycleScope.launch {
            var started = 0
            for (e in files) {
                if (OfflineDownloader.start(this@MainActivity, vpathOf(e), e.name, e.size)) started++
            }
            toast("已加入离线缓存 $started 项")
            exitSelection()
            selectTab(2)
            transferTab.refresh()
        }
    }

    private fun mkdirDialog() {
        if (pathState.atRoot) { toast("先进入一个存储库"); return }
        val sheet = Sheet(this, "新建文件夹", pathState.path)
        sheet.input("文件夹名称")
        sheet.primary("创建") { doMkdir(sheet) }
        sheet.onEnter { doMkdir(sheet) }
        sheet.show()
    }

    private fun doMkdir(sheet: Sheet) {
        val name = sheet.value()
        if (name.isBlank()) { sheet.inputView(0)?.error = "名称不能为空"; return }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.mkdir(pathState.childPath(name)) }
                sheet.dismiss()
                loadDir()
            } catch (e: Exception) { toast("失败: ${e.message}") }
        }
    }

    private fun renameDialog(vp: String, oldName: String) {
        val sheet = Sheet(this, "重命名", "输入新的名称")
        sheet.input("新名称", oldName)
        sheet.primary("确定") { doRename(sheet, vp) }
        sheet.onEnter { doRename(sheet, vp) }
        sheet.show()
    }

    private fun doRename(sheet: Sheet, vp: String) {
        val name = sheet.value()
        if (name.isBlank()) { sheet.inputView(0)?.error = "名称不能为空"; return }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.rename(vp, name) }
                sheet.dismiss()
                loadDir()
            } catch (e: Exception) { toast("失败: ${e.message}") }
        }
    }

    private fun deleteConfirm(vp: String, e: Entry) {
        val sheet = Sheet(this, "删除 ${e.name}?", "将移入回收站,可恢复")
        sheet.danger("删除") {
            sheet.dismiss()
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.delete(vp) }
                    loadDir(); toast("已删除")
                } catch (ex: Exception) { toast("失败: ${ex.message}") }
            }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    // ---------- 备份 ----------

    private fun setupBackup() {
        swBackup.isChecked = BackupConfig.enabled(this)
        swWifi.isChecked = BackupConfig.wifiOnly(this)
        etBackupDir.setText(BackupConfig.targetDir(this))
        updateBackupStatus()
        // 从服务端恢复备份目录/指纹:即使本地数据被清(重装、换机),目录也不会退回默认值。
        lifecycleScope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { client.backupPrefs() }.getOrNull() } ?: return@launch
            if (p.dir.isNotBlank()) {
                val d = BackupConfig.normalizeDir(p.dir)
                BackupConfig.setTargetDir(this@MainActivity, d)
                etBackupDir.setText(d)
            }
            if (p.keys.isNotEmpty()) BackupConfig.mergeUploaded(this@MainActivity, p.keys)
            if (p.lastTs > BackupConfig.lastTs(this@MainActivity)) {
                BackupConfig.setLastTs(this@MainActivity, p.lastTs)
            }
            updateBackupStatus()
        }
        // 备份目标目录:可直接在媒体库里选文件夹(也仍可手输)
        findViewById<View>(R.id.btnBackupDir).setOnClickListener {
            showDirPicker { dir -> etBackupDir.setText(dir) }
        }
        setDownloadDir.text = UiPrefs.downloadTreeName(this).ifBlank { "下载目录" }
        findViewById<View>(R.id.btnDownloadDir).setOnClickListener { showDownloadDirDialog() }
        findViewById<View>(R.id.btnSaveBackup).setOnClickListener { saveBackup(swBackup.isChecked) }
        findViewById<View>(R.id.btnBackupNow).setOnClickListener {
            swBackup.isChecked = true
            saveBackup(true)
            ensureMediaPermission()
            PhotoBackupScheduler.runNow(this)
            toast("已加入备份任务,后台执行")
        }
        if (BackupConfig.enabled(this)) PhotoBackupScheduler.schedule(this)
    }

    private fun saveBackup(enable: Boolean) {
        val dir = BackupConfig.normalizeDir(
            etBackupDir.text?.toString()?.trim().orEmpty().ifBlank { "/lib1/手机备份" },
        )
        etBackupDir.setText(dir)
        BackupConfig.setTargetDir(this, dir)
        BackupConfig.setWifiOnly(this, swWifi.isChecked)
        BackupConfig.setEnabled(this, enable)
        // 同步到服务端(按账号),重装 App 后仍能恢复同一个备份目录。
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { client.backupSave(dir = dir) } }
        }
        if (enable) { ensureMediaPermission(); PhotoBackupScheduler.schedule(this); toast("已开启自动备份 → $dir") }
        else { PhotoBackupScheduler.cancel(this); toast("已关闭自动备份") }
        updateBackupStatus()
    }

    private fun updateBackupStatus() {
        // 摘要一行,避免长串占 2~3 行(A6);详情点按查看。
        backupStatus.text = "上次 ${BackupConfig.lastResult(this)}  ·  累计 ${BackupConfig.uploadedCount(this)} 张  详情 ›"
        backupStatus.setOnClickListener { showBackupRecords() }
    }

    /** v1.8.0:展示已备份文件清单,回答「备份了哪些 / 会不会重复」。 */
    private fun showBackupRecords() {
        val names = BackupConfig.uploadedNames(this)
        if (names.isEmpty()) {
            toast("还没有已备份记录")
            return
        }
        val shown = names.takeLast(50).reversed()
        val sheet = Sheet(this, "已备份文件", "共 ${names.size} 个")
        sheet.text("已记录 ${names.size} 个已备份文件(按名称去重)。\n重复的同名同大小文件不会再次上传;更换备份目录会重置记录。")
        if (names.size > shown.size) sheet.text("仅显示最近 ${shown.size} 个:")
        shown.forEach { n -> sheet.text("· $n") }
        sheet.danger("清空记录") {
            sheet.dismiss()
            BackupConfig.clearUploaded(this)
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { runCatching { client.backupSave(clearKeys = true) } }
            }
            updateBackupStatus()
            toast("已清空备份记录")
        }
        sheet.tonal("关闭") { sheet.dismiss() }
        sheet.show()
    }

    /** v1.8.0 下载保存位置:用系统文件夹选择器(SAF)让用户直接选手机里的目录。 */
    override fun showDownloadDirDialog() {
        val current = UiPrefs.downloadTreeName(this).ifBlank { "未选择(保存到应用私有目录)" }
        val sheet = Sheet(this, "下载保存位置", "当前:$current")
        sheet.text("选择一个手机里可见的文件夹,下载与打包的文件会保存到那里,完成后可在「传输」页直接打开或分享。")
        sheet.primary("选择文件夹") {
            sheet.dismiss()
            downloadTreeLauncher.launch(null)
        }
        sheet.tonal("清除") {
            UiPrefs.setDownloadTree(this, "")
            UiPrefs.setDownloadTreeName(this, "")
            setDownloadDir.text = "下载目录"
            sheet.dismiss()
            toast("已改回应用私有目录(仅本应用可见)")
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun ensureMediaPermission() {
        val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(
            android.Manifest.permission.READ_MEDIA_IMAGES,
            android.Manifest.permission.READ_MEDIA_VIDEO,
        ) else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        permLauncher.launch(perms)
    }

    // ---------- 传输 ----------

    private fun enqueueUpload(uri: Uri) {
        val name = queryName(uri) ?: "file_${System.currentTimeMillis()}"
        val size = querySize(uri)
        UploadService.startUpload(this, uri, name, size, pathState.path)
        toast("已加入上传队列: $name")
        transferTab.refresh()
    }

    private fun queryName(uri: Uri): String? = contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    }

    private fun querySize(uri: Uri): Long = contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.SIZE)
        if (i >= 0 && c.moveToFirst()) c.getLong(i) else 0L
    } ?: 0L

    // ---------- 设置 ----------

    private fun setupSettings() {
        findViewById<View>(R.id.btnScan).setOnClickListener { showDiscoveryDialog() }
        findViewById<View>(R.id.btnManual).setOnClickListener { showManualDialog() }
        findViewById<View>(R.id.btnChangeToken).setOnClickListener { showTokenDialog() }
        findViewById<View>(R.id.btnSysInfo).setOnClickListener { showSysInfo() }
        findViewById<View>(R.id.btnDevices).setOnClickListener {
            startActivity(Intent(this, DevicesActivity::class.java))
        }
        findViewById<View>(R.id.btnVault).setOnClickListener {
            startActivity(Intent(this, VaultActivity::class.java))
        }
        findViewById<View>(R.id.btnCollections).setOnClickListener {
            CollectionsActivity.start(this)
        }
        findViewById<View>(R.id.btnSpace).setOnClickListener {
            SpaceActivity.start(this)
        }
        spaceBadge = findViewById(R.id.spaceBadge)
        spaceBadge.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(ThemeColors.color(this@MainActivity, R.attr.lDanger))
        }
        findViewById<View>(R.id.btnTrash).setOnClickListener {
            startActivity(Intent(this, TrashActivity::class.java))
        }
        findViewById<View>(R.id.btnShares).setOnClickListener {
            startActivity(Intent(this, SharesActivity::class.java))
        }
        findViewById<View>(R.id.btnLogin).setOnClickListener { launchLogin() }
        findViewById<View>(R.id.btnLogout).setOnClickListener { doLogout() }
        // P2:操作日志页(仅管理员可见)
        findViewById<View>(R.id.btnAudit).setOnClickListener {
            startActivity(Intent(this, AuditActivity::class.java))
        }
        // v1.7.0:活跃会话 / 用户管理 / 网络唤醒 / 维护与索引 / 存储库管理
        findViewById<View>(R.id.btnSessions).setOnClickListener {
            startActivity(Intent(this, SessionsActivity::class.java))
        }
        findViewById<View>(R.id.btnUsers).setOnClickListener {
            startActivity(Intent(this, UserAdminActivity::class.java))
        }
        findViewById<View>(R.id.btnWol).setOnClickListener {
            startActivity(Intent(this, WolActivity::class.java))
        }
        findViewById<View>(R.id.btnMaintenance).setOnClickListener {
            startActivity(Intent(this, MaintenanceActivity::class.java))
        }
        findViewById<View>(R.id.btnLibAdmin).setOnClickListener {
            startActivity(Intent(this, LibraryAdminActivity::class.java))
        }
        // v1.8.0 版本检查 / 更新
        findViewById<View>(R.id.btnVersionCheck).setOnClickListener {
            startActivity(Intent(this, VersionCheckActivity::class.java))
        }
        // v1.8.5 生物识别总开关:只切开关,不校验硬件——没指纹的设备由 authenticate 的降级路径兜底。
        val swBio = findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.swSettingsBio)
        swBio.isChecked = BiometricGate.isEnabled(this)
        swBio.setOnCheckedChangeListener { _, checked ->
            BiometricGate.setEnabled(this, checked)
            toast(if (checked) "已开启指纹登录与保险箱解锁" else "已关闭指纹登录与保险箱解锁")
        }
        // 整行可点:点击开关以外的区域也能切换,扩大触控面积。
        // 开关本身是 CompoundButton,会自行消费点击,不会冒泡到父行,因此不会双重触发。
        findViewById<View>(R.id.rowSettingsBio).setOnClickListener {
            swBio.isChecked = !swBio.isChecked
        }
        // 对话空间通知设置已移到「对话空间 → 管理」里;这里只负责确保已开启时调度生效。
        if (SpaceNotifyConfig.enabled(this)) SpaceNotifyScheduler.schedule(this)
        // 设置页按类别拆二级页:首页只放分类入口,低频项进入各自页面。
        val settingsPages = listOf(
            R.id.tvSettingsHome, R.id.cardSettingsHome,
            R.id.settingsPageConnection, R.id.settingsPageContent,
            R.id.settingsPageAdmin, R.id.settingsPageAppearance,
            R.id.tvSecAbout, R.id.cardAbout,
        ).associateWith { findViewById<View>(it) }
        val settingsScroll = findViewById<View>(R.id.pageSettings)
        fun showSettingsPage(page: Int) {
            val visible = when (page) {
                1 -> setOf(R.id.settingsPageConnection)
                2 -> setOf(R.id.settingsPageContent)
                3 -> setOf(R.id.settingsPageAdmin)
                4 -> setOf(R.id.settingsPageAppearance)
                else -> setOf(R.id.tvSettingsHome, R.id.cardSettingsHome, R.id.tvSecAbout, R.id.cardAbout)
            }
            UiPrefs.setSettingsPage(this, page)
            // P3:二级页切换同样 200ms ease-out 淡入(替代硬切,A10)。
            settingsPages.forEach { (id, v) -> if (id in visible) animatePageIn(v, true) else v.visibility = View.GONE }
            findViewById<View>(R.id.btnSettingsBack).visibility = if (page == 0) View.GONE else View.VISIBLE
            settingsScroll.scrollTo(0, 0)
        }
        findViewById<View>(R.id.btnCatConnection).setOnClickListener { showSettingsPage(1) }
        findViewById<View>(R.id.btnCatContent).setOnClickListener { showSettingsPage(2) }
        findViewById<View>(R.id.btnCatAdmin).setOnClickListener { showSettingsPage(3) }
        findViewById<View>(R.id.btnCatAppearance).setOnClickListener { showSettingsPage(4) }
        findViewById<View>(R.id.btnSettingsBack).setOnClickListener { showSettingsPage(0) }
        // 主题切换 recreate 后恢复所在二级页,而不是跳回首页。
        showSettingsPage(UiPrefs.settingsPage(this).coerceIn(0, 4))

        // 上传限速:默认关闭 = 不限速;开启后按设置的 KB/s 限速。
        val swLimit = findViewById<MaterialSwitch>(R.id.swUploadLimit)
        val limitWrap = findViewById<View>(R.id.uploadLimitWrap)
        val etLimit = findViewById<TextInputEditText>(R.id.etUploadLimit)
        val limitHint = findViewById<TextView>(R.id.uploadLimitHint)
        fun renderLimitUi() {
            val on = swLimit.isChecked
            limitWrap.visibility = if (on) View.VISIBLE else View.GONE
            limitHint.text = if (on) "已开启:多文件同时上传时共享该速率,立即生效" else "关闭时不限速"
        }
        swLimit.isChecked = Prefs.getBool(UploadService.PREF_LIMIT_ON, false)
        val savedKbps = Prefs.get(UploadService.PREF_LIMIT_KBPS, "1024").toLongOrNull() ?: 1024
        etLimit.setText(if (savedKbps > 0) savedKbps.toString() else "1024")
        renderLimitUi()
        swLimit.setOnCheckedChangeListener { _, checked ->
            Prefs.setBool(UploadService.PREF_LIMIT_ON, checked)
            if (checked && (etLimit.text?.toString()?.toLongOrNull() ?: 0L) <= 0) {
                etLimit.setText("1024")
            }
            renderLimitUi()
        }
        findViewById<View>(R.id.btnSaveUploadLimit).setOnClickListener {
            val kbps = etLimit.text?.toString()?.trim()?.toLongOrNull() ?: 0
            if (kbps !in 1..1_048_576) {
                toast("请输入 1–1048576 之间的 KB/s")
                return@setOnClickListener
            }
            Prefs.set(UploadService.PREF_LIMIT_KBPS, kbps.toString())
            Prefs.setBool(UploadService.PREF_LIMIT_ON, true)
            swLimit.isChecked = true
            toast("已保存:${kbps} KB/s(正在上传的任务立即生效)")
        }
    }

    private var forcedPwSheet: Sheet? = null

    /**
     * 默认管理员仍使用 admin/admin 时,服务端只放行查询会话 / 退出登录 / 改密。
     * 这里弹出强制改密弹层;成功后解除标记并重新加载主流程。返回是否可以继续。
     */
    private fun ensureDefaultPasswordChanged(): Boolean {
        if (!ServerConfig.mustChangePassword) return true
        if (forcedPwSheet?.isShowing() == true) return false
        val sheet = Sheet(this, "必须修改默认密码", "当前账号仍在使用默认密码，修改后才能继续使用")
        val pwType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        sheet.input("当前密码", inputType = pwType)
        sheet.input("新密码（至少 4 位）", inputType = pwType)
        sheet.input("确认新密码", inputType = pwType)
        sheet.primary("修改并继续") {
            val old = sheet.inputView(0)?.text?.toString().orEmpty()
            val nw = sheet.inputView(1)?.text?.toString().orEmpty()
            val cf = sheet.inputView(2)?.text?.toString().orEmpty()
            if (old.isBlank() || nw.length < 4) {
                sheet.inputView(1)?.error = "请填写当前密码,新密码至少 4 位"
                return@primary
            }
            if (nw != cf) {
                sheet.inputView(2)?.error = "两次输入的新密码不一致"
                return@primary
            }
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.changeMyPassword(old, nw) }
                    sheet.dismiss()
                    toast("密码已修改")
                    connectAndLoad(silent = true)
                } catch (e: Exception) {
                    toast("修改失败: ${e.message}")
                }
            }
        }
        sheet.tonal("退出登录") {
            sheet.dismiss()
            lifecycleScope.launch {
                try { withContext(Dispatchers.IO) { client.logout() } } catch (_: Exception) { }
                // 与 doLogout 一致:退出即锁保险箱并清掉自动保存的保险箱密码。
                val base = ServerConfig.baseUrl
                VaultSession.lock()
                if (base.isNotBlank()) {
                    BiometricGate.clearSecret(this@MainActivity, "bio_vault_pw|${base.trimEnd('/')}")
                }
                ServerConfig.clearSession()
                SpaceNotifyConfig.reset(this@MainActivity)
                bindSettings()
                launchLogin()
            }
        }
        sheet.onDismiss { if (forcedPwSheet === sheet) forcedPwSheet = null }
        forcedPwSheet = sheet
        sheet.show()
        return false
    }

    private fun doLogout() {
        lifecycleScope.launch {
            try { withContext(Dispatchers.IO) { client.logout() } } catch (_: Exception) { }
            // 退出登录等于「重新开始」:保险箱会话与自动保存的保险箱密码一并清掉,
            // 否则下一个登录到同一台服务器的人可以直接进保险箱。
            val base = ServerConfig.baseUrl
            VaultSession.lock()
            if (base.isNotBlank()) {
                BiometricGate.clearSecret(this@MainActivity, "bio_vault_pw|${base.trimEnd('/')}")
            }
            ServerConfig.clearSession()
            SpaceNotifyConfig.reset(this@MainActivity)
            bindSettings()
            toast("已退出登录")
        }
    }

    /** 逐级浏览电脑目录,选中后回调完整路径。 */
    private fun showPcDirPicker(onPick: (String) -> Unit) {
        var current = ""
        val sheet = Sheet(this, "浏览电脑目录", "逐级进入目标目录")
        val list = sheet.customArea()
        fun render() {
            list.removeAllViews()
            list.addView(TextView(this).apply {
                text = "当前: " + current.ifEmpty { "电脑(选择磁盘)" }
                setTextColor(ThemeColors.textDim(this@MainActivity)); textSize = 12f
                setPadding(dp(4), 0, dp(4), dp(8))
            })
            val path = current
            fun addRow(label: String, target: String) {
                list.addView(ScreenUi.row(this, R.drawable.ic_folder, label, onClick = {
                    current = target
                    render()
                }))
            }
            if (path.isNotEmpty()) {
                val parent = if (path.count { it == '\\' } <= 1) "" else path.substringBeforeLast('\\')
                addRow(".. 返回上一级", parent)
            }
            lifecycleScope.launch {
                val o = try { withContext(Dispatchers.IO) { client.fsDirs(path) } } catch (e: Exception) {
                    toast("读取失败: ${e.message}"); return@launch
                }
                if (!sheet.isShowing() || current != path) return@launch
                if (path.isEmpty()) {
                    val drives = o.optJSONArray("drives")
                    if (drives != null) for (i in 0 until drives.length()) {
                        val el = drives.opt(i)
                        if (el is org.json.JSONObject) {
                            val letter = el.optString("letter").ifBlank { el.optString("name") }
                            val free = el.optLong("freeMB", 0L)
                            addRow("磁盘 " + letter.trimEnd('\\') + if (free > 0) " · 剩余 " + fmtGB(free) else "", letter)
                        } else {
                            val s = drives.optString(i)
                            addRow("磁盘 $s", s)
                        }
                    }
                } else {
                    val dirs = o.optJSONArray("dirs")
                    if (dirs != null) for (i in 0 until dirs.length()) {
                        val d = dirs.optJSONObject(i) ?: continue
                        addRow(d.optString("name") + "  /", d.optString("path"))
                    }
                }
            }
        }
        sheet.primary("选择此目录") {
            if (current.isEmpty()) toast("先进入一个目录") else { sheet.dismiss(); onPick(current) }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
        render()
    }

    private fun showTokenDialog() {
        val sheet = Sheet(this, "修改访问口令", "至少 4 位;两项都留空 = 取消口令")
        sheet.input("新口令", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        sheet.input("确认口令", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        sheet.primary("保存") { doSaveToken(sheet) }
        sheet.onEnter { doSaveToken(sheet) }
        sheet.show()
    }

    private fun doSaveToken(sheet: Sheet) {
        val a = sheet.value(0)
        val b = sheet.value(1)
        // Phase A2d:校验口径走 SettingsState,与「留空=不设口令」的旧行为一致。
        when (val check = SettingsState.validateToken(a, b)) {
            is SettingsState.TokenCheck.Error -> {
                if (check.message == "口令至少 4 位") sheet.inputView(0)?.error = check.message
                else sheet.inputView(1)?.error = check.message
                return
            }
            is SettingsState.TokenCheck.Ok -> Unit
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.updateToken(a) }
                ServerConfig.token = a
                sheet.dismiss()
                bindSettings()
                toast(if (a.isEmpty()) "已取消口令" else "口令已更新")
            } catch (e: Exception) { toast("失败: ${e.message}") }
        }
    }

    private fun showSysInfo() {
        lifecycleScope.launch {
            try {
                val o = withContext(Dispatchers.IO) { client.settingsInfo() }
                val idx = o.optJSONObject("index")
                val sheet = Sheet(this@MainActivity, "系统信息", "服务端运行状态")
                sheet.section("应用")
                sheet.keyValue("版本", o.optString("version"))
                sheet.keyValue("口令", if (o.optBoolean("tokenSet")) "已设置" else "未设置")
                sheet.keyValue("保险箱", if (o.optBoolean("vaultExists")) "已创建" else "未创建")
                sheet.section("设备")
                sheet.keyValue("多用户", if (o.optBoolean("multiUser")) "已开启(${o.optInt("userCount")} 个用户)" else "未开启")
                sheet.keyValue("空闲锁屏", "${o.optInt("idleLockMinutes")} 分钟")
                sheet.section("网络")
                sheet.keyValue("端口", o.optInt("port").toString())
                sheet.keyValue("ffmpeg", if (o.optBoolean("ffmpeg")) "可用" else "未安装")
                sheet.section("存储")
                sheet.keyValue("存储库", "${o.optInt("libCount")} 个")
                sheet.keyValue("回收站保留", "${o.optInt("trashRetentionDays")} 天")
                sheet.keyValue("转码缓存上限", "${o.optInt("transcodeCacheMB")} MB")
                if (idx != null) {
                    sheet.keyValue("索引扫描中", if (idx.optBoolean("scanning")) "是" else "否")
                    val stats = idx.optJSONObject("stats")
                    if (stats != null) {
                        sheet.keyValue(
                            "媒体统计",
                            "视频 ${stats.optInt("video")} · 图片 ${stats.optInt("image")} · 音乐 ${stats.optInt("audio")}",
                        )
                    }
                }
                sheet.tonal("关闭") { sheet.dismiss() }
                sheet.show()
            } catch (e: Exception) { toast("读取失败: ${e.message}") }
        }
    }

    private fun bindSettings() {
        // Phase A2d:文案与可见性判定走 SettingsState(纯 Kotlin,可 JVM 单测),视图层只负责写 TextView。
        val appVer = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: Exception) { null }
        val v = SettingsState.view(
            serverName = Prefs.serverNameFor(ServerConfig.baseUrl),
            host = ServerConfig.host(),
            token = ServerConfig.token,
            serverVersion = serverVersion,
            appVersion = appVer,
            sessionUser = ServerConfig.sessionUser,
            role = ServerConfig.sessionRole,
            multiUser = ServerConfig.multiUser,
        )
        setServer.text = v.serverTitle
        setServerAddr.text = v.serverSubtitle
        setServerAddr.visibility = if (v.serverSubtitle.isBlank()) View.GONE else View.VISIBLE
        setToken.text = v.tokenLabel
        setServerVersion.text = v.serverVersionLabel
        setAppVersion.text = v.appVersionLabel
        val lb = findViewById<View>(R.id.btnLogin)
        val lo = findViewById<View>(R.id.btnLogout)
        lb.visibility = if (v.loggedIn) View.GONE else View.VISIBLE
        lo.visibility = if (v.loggedIn) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.setLoginUser).text = v.loginUserLabel
        // P2:操作日志仅管理员可见;v1.7.0:用户管理 / 维护与索引 / 存储库管理 同样仅管理员可见
        // (会话与网络唤醒所有人可用)。
        val adminVisible = if (v.canAdmin) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnAudit).visibility = adminVisible
        findViewById<View>(R.id.btnUsers).visibility = adminVisible
        findViewById<View>(R.id.btnMaintenance).visibility = adminVisible
        findViewById<View>(R.id.btnLibAdmin).visibility = adminVisible
    }

    // ---------- 发现 / 手动连接 ----------

    private fun showDiscoveryDialog() {
        val sheet = Sheet(this, "发现服务器", "自动搜索同一 WiFi 下的电脑")
        val status = ScreenUi.note(this, "正在自动搜索(广播 + mDNS + 网段扫描)…")
        val list = sheet.customArea()
        list.addView(status)
        sheet.tonal("手动输入") { sheet.dismiss(); showManualDialog() }
        sheet.tonal("扫码配对") { sheet.dismiss(); startQrScan() }
        sheet.show()

        val shown = HashSet<String>()
        lifecycleScope.launch {
            val servers = Discovery.discover { s ->
                runOnUiThread {
                    if (!shown.add("${s.ip}:${s.port}")) return@runOnUiThread
                    status.text = "找到 ${shown.size} 台服务器,点一下连接"
                    val row = layoutInflater.inflate(R.layout.item_server, list, false)
                    row.findViewById<TextView>(R.id.srvName).text = s.name + " · " + s.ip
                    row.findViewById<TextView>(R.id.srvMeta).text =
                        (if (s.version.isNotBlank()) "v${s.version}  ·  " else "") + "点击连接"
                    row.setOnClickListener {
                        if (s.name.isNotBlank()) Prefs.setServerName(s.baseUrl, s.name)
                        ServerConfig.baseUrl = s.baseUrl
                        sheet.dismiss()
                        connectAndLoad()
                    }
                    list.addView(row)
                }
            }
            if (servers.isEmpty()) {
                runOnUiThread {
                    status.text = "没找到服务器。确认电脑端已启动、手机连的是同一个 WiFi;也可点「扫码配对」扫电脑上的二维码。"
                }
            }
        }
    }

    private fun showManualDialog() {
        val sheet = Sheet(this, "手动连接", "输入电脑上 LinNasPro 服务的地址")
        sheet.input("http://192.168.x.x:52780", ServerConfig.baseUrl.ifBlank { "http://" })
        sheet.input(
            "口令(没有可留空)", ServerConfig.token,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        // 输入公网地址时提示 HTTP 明文风险(仅提示,不阻断连接)。
        val warn = publicAddressWarning(this)
        sheet.customArea().addView(warn)
        bindPublicAddressHint(sheet.inputView(0), warn)
        sheet.primary("连接") {
            val addr = sheet.value(0)
            if (!addr.startsWith("http://") && !addr.startsWith("https://")) {
                sheet.inputView(0)?.error = "地址需以 http:// 或 https:// 开头"
                return@primary
            }
            ServerConfig.baseUrl = addr
            ServerConfig.token = sheet.value(1)
            sheet.dismiss()
            connectAndLoad()
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    // ---------- 搜索(当前目录 / 全库) ----------

    private fun onSearchChanged() {
        val q = searchInput.text?.toString()?.trim().orEmpty()
        if (!globalSearch || q.isEmpty()) {
            filterFiles()
            return
        }
        val seq = ++searchSeq
        handler.postDelayed({
            if (seq != searchSeq) return@postDelayed
            lifecycleScope.launch {
                val hits = try { withContext(Dispatchers.IO) { client.search(q, 200) } } catch (_: Exception) { emptyList() }
                if (seq != searchSeq) return@launch
                allRows = hits.map { ListRow.FileRow(it) }
                applyAndSubmit(allRows)
            }
        }, 320)
    }

    // ---------- 移动 / 复制 + 目录选择 ----------

    private fun transferEntry(vp: String, dest: String, move: Boolean) {
        if (dest == pathState.path.trimEnd('/')) { toast("已经在这个目录了"); return }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (move) client.move(listOf(vp), dest) else client.copy(listOf(vp), dest)
                }
                toast(if (move) "已移动" else "已复制")
                loadDir()
            } catch (e: Exception) { toast("失败: ${e.message}") }
        }
    }

    /** 当前所在存储库是否只读(根目录或未知库按可写处理)。 */
    private fun currentLibReadOnly(): Boolean {
        if (pathState.atRoot) return false
        val libId = pathState.path.trimStart('/').substringBefore('/')
        return libs.firstOrNull { it.id == libId }?.readOnly == true
    }

    /**
     * 「移入保险箱」:先选保险箱内的目标文件夹,再确认导入。
     * 保险箱处于锁定状态时会用已保存的密码静默解锁,没有保存才弹密码框。
     */
    private fun moveToVault(vp: String) = startVaultMove(listOf(vp))

    private fun confirmBatchVault(files: List<Entry>) {
        if (files.isEmpty()) return
        startVaultMove(files.map { vpathOf(it) })
    }

    private fun startVaultMove(vps: List<String>) {
        if (vps.isEmpty()) return
        withVaultToken { token ->
            showVaultTargetPicker(token) { dest ->
                val sheet = Sheet(
                    this, "移入保险箱",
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
        val saved = BiometricGate.loadSecret(this, VaultSession.passwordKey())
        if (!saved.isNullOrBlank()) {
            lifecycleScope.launch {
                val tok = try {
                    withContext(Dispatchers.IO) { client.vaultUnlock(saved) }
                } catch (_: Exception) { "" }
                if (tok.isNotBlank()) {
                    VaultSession.unlock(this@MainActivity, tok)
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
        val sheet = Sheet(this, "解锁保险箱", "输入保险箱密码以继续操作。")
        sheet.input(
            "保险箱密码",
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        sheet.primary("解锁") {
            val pw = sheet.inputView(0)?.text?.toString().orEmpty()
            if (pw.isBlank()) { sheet.inputView(0)?.error = "请输入密码"; return@primary }
            lifecycleScope.launch {
                val tok = try {
                    withContext(Dispatchers.IO) { client.vaultUnlock(pw) }
                } catch (e: Exception) {
                    toast("解锁失败: ${e.message}")
                    return@launch
                }
                if (tok.isBlank()) { toast("密码不正确"); return@launch }
                VaultSession.unlock(this@MainActivity, tok)
                if (BiometricGate.isEnabled(this@MainActivity)) {
                    BiometricGate.saveSecret(this@MainActivity, VaultSession.passwordKey(), pw)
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
        val sheet = Sheet(this, "选择保险箱文件夹", "移入后文件会加密保存在这里")
        val area = sheet.customArea()
        val crumb = TextView(this).apply {
            setTextColor(ThemeColors.textDim(this@MainActivity)); textSize = 12f
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = androidx.core.widget.NestedScrollView(this).apply { addView(box) }
        area.addView(crumb)
        area.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)))

        fun row(label: String, onClick: () -> Unit) {
            val tv = TextView(this).apply {
                text = label
                setTextColor(ThemeColors.text(this@MainActivity))
                textSize = 14f
                setPadding(dp(8), dp(14), dp(8), dp(14))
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
            lifecycleScope.launch {
                val entries = try { withContext(Dispatchers.IO) { client.vaultList(token, path) } } catch (_: Exception) { emptyList() }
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
        lifecycleScope.launch {
            try {
                val resp = withContext(Dispatchers.IO) { client.vaultImportAsync(token, vps, dest) }
                val taskId = resp.optString("taskId")
                val count = resp.optInt("count", vps.size)
                toast("已加入保险箱导入队列($count 项),后台加密中")
                exitSelection()
                loadDir()
                if (taskId.isNotBlank()) pollVaultTask(token, taskId)
            } catch (e: Exception) {
                toast("移入失败: ${e.message}")
            }
        }
    }

    /** 轮询后台任务,完成/失败时给一条结果提示(导入/加密在服务端继续,不随页面退出中断)。 */
    private suspend fun pollVaultTask(token: String, taskId: String) {
        while (true) {
            val t = try { withContext(Dispatchers.IO) { client.vaultTask(token, taskId) } } catch (_: Exception) { return }
            val state = t.optString("state")
            if (state == "done" || state == "failed") {
                val fail = t.optJSONArray("errors")?.length() ?: 0
                toast(if (fail > 0) "保险箱导入完成,其中 $fail 项失败" else "保险箱导入完成")
                loadDir()
                return
            }
            kotlinx.coroutines.delay(800)
        }
    }

    private fun showDirPicker(onPick: (String) -> Unit) {
        var current = if (pathState.atRoot) "" else pathState.path.trimEnd('/')
        val sheet = Sheet(this, "选择目标文件夹", "移动 / 复制到指定目录")
        val list = sheet.customArea()
        fun render() {
            list.removeAllViews()
            list.addView(TextView(this).apply {
                text = "当前: " + current.ifEmpty { "存储库" }
                setTextColor(ThemeColors.textDim(this@MainActivity)); textSize = 12f
                setPadding(dp(4), 0, dp(4), dp(8))
            })
            val path = current
            fun addRow(label: String, target: String, icon: Int) {
                list.addView(ScreenUi.row(this, icon, label, onClick = {
                    current = target
                    render()
                }))
            }
            if (path.isEmpty()) {
                libs.forEach { lib -> addRow(lib.name, "/" + lib.id, R.drawable.ic_library) }
                return
            }
            addRow(".. 上一级", if (path.count { it == '/' } <= 1) "" else path.substringBeforeLast('/'), R.drawable.ic_folder)
            lifecycleScope.launch {
                val entries = try { withContext(Dispatchers.IO) { client.ls(path).entries } } catch (_: Exception) { emptyList() }
                if (!sheet.isShowing() || current != path) return@launch
                entries.filter { it.isDir }.forEach { e ->
                    addRow(e.name + " /", path.trimEnd('/') + "/" + e.name, R.drawable.ic_folder)
                }
            }
        }
        sheet.primary("选择此目录") {
            if (current.isEmpty()) toast("先进入一个库") else { sheet.dismiss(); onPick(current) }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
        render()
    }

    // ---------- 排序 / 视图 / 主题 / 磁盘 ----------

    /** 排序后同时喂给列表与网格适配器,并按 viewMode 切换显示。 */
    private fun applyAndSubmit(rows: List<ListRow>) {
        val sorted = sortRows(rows)
        fileAdapter.submit(sorted, pathState.path)
        gridAdapter.submit(sorted, pathState.path)
        fileList.visibility = if (viewMode == "grid") View.GONE else View.VISIBLE
        fileGrid.visibility = if (viewMode == "grid") View.VISIBLE else View.GONE
        filesEmpty.visibility = if (sorted.isEmpty()) View.VISIBLE else View.GONE
        updateDiskInfo()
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
        val btnSort = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSort)
        btnSort.text = sortLabelText()
        btnSort.setOnClickListener {
            val popup = PopupMenu(this, btnSort)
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
                UiPrefs.setSortKey(this, sortKey)
                UiPrefs.setSortAsc(this, sortAsc)
                btnSort.text = sortLabelText()
                filterFiles()
                true
            }
            popup.show()
        }
        val btnView = findViewById<android.widget.ImageButton>(R.id.btnView)
        btnView.setImageResource(if (viewMode == "grid") R.drawable.ic_list else R.drawable.ic_grid)
        btnView.setOnClickListener {
            viewMode = if (viewMode == "grid") "list" else "grid"
            UiPrefs.setViewMode(this, viewMode)
            btnView.setImageResource(if (viewMode == "grid") R.drawable.ic_list else R.drawable.ic_grid)
            applyAndSubmit(allRows)
        }
        val btnGlobal = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnGlobal)
        btnGlobal.setOnClickListener {
            globalSearch = !globalSearch
            btnGlobal.setTextColor(if (globalSearch) ThemeColors.primary(this) else ThemeColors.textDim(this))
            toast(if (globalSearch) "全库搜索" else "当前目录搜索")
            onSearchChanged()
        }
    }

    /** 主题色块:10 套配色(5 深 + 5 浅),每行内部可左右滑动,选中项描边加粗。 */
    private fun setupTheme() {
        val grid = findViewById<LinearLayout>(R.id.themeGrid)
        grid.removeAllViews()
        val cur = ThemeStore.index(this)
        val all = ThemeStore.all
        // 每个色块固定宽度,不再被屏幕宽度压缩;整行放进 HorizontalScrollView,
        // 窄屏下左右滑动浏览,避免 5 个色块挤在一起。
        val cellW = dp(84)
        var start = 0
        while (start < all.size) {
            val rowL = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                // 首尾各留 2dp,避免色块贴卡片边缘;两行之间留 10dp 间距。
                setPadding(dp(2), if (start > 0) dp(10) else 0, dp(2), 0)
            }
            val rowEnd = minOf(start + 5, all.size)
            for (k in start until rowEnd) {
                rowL.addView(
                    themeCell(k, all[k], k == cur),
                    LinearLayout.LayoutParams(cellW, ViewGroup.LayoutParams.WRAP_CONTENT)
                )
            }
            val hsv = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(rowL, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ))
            }
            grid.addView(
                hsv,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            // 当前选中的主题落在这一行时,布局完成后自动滚到可见(尽量居中)。
            if (cur in start until rowEnd) {
                val idxInRow = cur - start
                hsv.post {
                    val visible = hsv.width
                    val target = idxInRow * cellW - (visible - cellW) / 2
                    hsv.scrollTo(target.coerceAtLeast(0), 0)
                }
            }
            start += 5
        }
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    private fun themeCell(index: Int, t: ThemeStore.T, selected: Boolean): View {
        val ripple = theme.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let {
            val d = it.getDrawable(0); it.recycle(); d
        }
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            isSelected = selected
            clipChildren = false
            clipToPadding = false
            contentDescription = if (selected) "主题：${t.label}，已选择" else "主题：${t.label}"
            setPadding(dp(4), dp(6), dp(4), dp(6))
            background = ripple
        }
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(ContextCompat.getColor(this@MainActivity, t.swatch))
            setStroke(
                dp(if (selected) 2 else 1),
                if (selected) ThemeColors.primary(this@MainActivity)
                else ThemeColors.outline(this@MainActivity)
            )
        }
        val accent = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(ContextCompat.getColor(this@MainActivity, t.primary))
        }
        val swatch = View(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = LayerDrawable(arrayOf(base, accent)).apply {
                // 底部主题色条:各套主题一眼可辨(原来只有近黑的底色)
                setLayerInset(1, dp(10), dp(28), dp(10), dp(8))
            }
        }
        // 选中态:右上角 primary 圆形对勾角标,替代"仅描边加粗"的弱辨识(A7)
        val swatchWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            addView(swatch, FrameLayout.LayoutParams(dp(72), dp(46)))
            if (selected) {
                val badge = FrameLayout(this@MainActivity).apply {
                    background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_theme_check)
                    val icon = ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_sheet_check)
                        imageTintList = ColorStateList.valueOf(
                            ContextCompat.getColor(this@MainActivity, android.R.color.white)
                        )
                    }
                    addView(icon, FrameLayout.LayoutParams(dp(14), dp(14)).apply {
                        gravity = Gravity.CENTER
                    })
                }
                addView(badge, FrameLayout.LayoutParams(dp(20), dp(20)).apply {
                    gravity = Gravity.TOP or Gravity.END
                    topMargin = dp(-4)
                    rightMargin = dp(-4)
                })
            }
        }
        cell.addView(swatchWrap, LinearLayout.LayoutParams(dp(72), dp(46)))
        cell.addView(TextView(this).apply {
            text = t.label
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
            setTextColor(
                if (selected) ThemeColors.primary(this@MainActivity)
                else ThemeColors.textDim(this@MainActivity)
            )
        })
        cell.setOnClickListener {
            if (index != ThemeStore.index(this)) {
                ThemeStore.setIndex(this, index)
                recreate()
            }
        }
        return cell
    }

    private fun updateDiskInfo() {
        val text = if (!pathState.atRoot) {
            val libId = pathState.path.trimStart('/').substringBefore('/')
            val d = disksList.firstOrNull { it.id == libId }
            if (d != null) "${d.name} · 剩余 ${fmtGB(d.freeMB)}" else ""
        } else {
            val total = disksList.sumOf { it.freeMB }
            if (disksList.isEmpty()) "" else "共剩余 ${fmtGB(total)}"
        }
        diskInfo.text = text
    }

    private fun fmtGB(mb: Long): String {
        if (mb <= 0) return "0 GB"
        val tb = mb / 1024.0 / 1024.0
        return if (tb >= 1) String.format("%.1f TB", tb) else String.format("%.0f GB", mb / 1024.0)
    }

    // ---------- 小工具 ----------

    /** 统一的「更多」动作面板:改用 Sheet 视觉(拖动条 + 圆角卡片行),替代默认 PopupMenu 的突兀样式。 */
    private fun showActionSheet(title: String?, actions: List<Pair<String, () -> Unit>>) {
        val sheet = Sheet(this, title ?: "操作")
        for ((label, action) in actions) {
            val destructive = label.startsWith("删除") || label.startsWith("清空") || label.contains("移除")
            sheet.row(0, label, destructive = destructive, onClick = action)
        }
        sheet.show()
    }

    // ---------- TabHost:跨 Tab 共享能力(Phase A3b) ----------

    override fun launch(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
        lifecycleScope.launch { block() }
    }

    override fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
