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
import com.linnaspro.app.ui.tabs.FileTabController
import com.linnaspro.app.ui.tabs.MediaTabController
import com.linnaspro.app.ui.tabs.SettingsTabController
import com.linnaspro.app.ui.tabs.TransferTabController
import com.linnaspro.app.ui.tabs.TabHost
import com.linnaspro.app.ui.tabs.fmtGB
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
    // Phase A3b:设置 Tab 的视图绑定 / 渲染 / 交互已搬到 ui/tabs/SettingsTabController
    private lateinit var settingsTab: SettingsTabController
    // Phase A3b:文件 Tab 的视图绑定 / 加载 / 交互已搬到 ui/tabs/FileTabController
    private lateinit var fileTab: FileTabController

    private var mLibs: List<Library> = emptyList()
    private var mServerVersion = ""
    private var disksList: List<DiskInfo> = emptyList()

    // 上传 FAB(文件 Tab 控制器通过 fabUpload 引用控制可见性,点击回调留在宿主)
    private lateinit var fabUpload: View

    // 视图(连接状态 / 设置页)
    private lateinit var connDot: View
    private lateinit var connText: TextView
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
            if (fileTab.atRoot) { toast("先进入一个存储库"); return@registerForActivityResult }
            for (u in uris) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        u, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                fileTab.enqueueUpload(u)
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

        connDot = findViewById(R.id.connDot)
        connText = findViewById(R.id.connText)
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

        // Phase A3b:媒体 / 传输 / 设置 / 文件 Tab 的视图绑定与交互搬进各自 Controller
        val tabRoot = findViewById<View>(android.R.id.content)
        mediaTab = MediaTabController(this).also { it.bind(tabRoot) }
        transferTab = TransferTabController(this).also { it.bind(tabRoot) }
        settingsTab = SettingsTabController(this).also {
            it.onReconnect = { connectAndLoad() }
            it.onConnect = { connectAndLoad() }
            it.scanLauncher = scanLauncher
            it.permLauncher = permLauncher
            it.bind(tabRoot)
        }
        fileTab = FileTabController(this).also {
            it.restorePrefs()
            it.bind(tabRoot)
        }

        findViewById<View>(R.id.btnRefresh).setOnClickListener { connectAndLoad(silent = true) }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showTopMenu(it) }
        fabUpload = findViewById(R.id.fabUpload)
        fileTab.fabUpload = fabUpload
        fabUpload.setOnClickListener {
            if (fileTab.atRoot) toast("先进入一个存储库") else pickFile.launch(arrayOf("*/*"))
        }

        setupBottomNav()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBack() }
        })

        findViewById<View>(R.id.btnClearFinished).setOnClickListener {
            UploadService.clearFinished()
            transferTab.refresh()
        }

        if (ServerConfig.baseUrl.isBlank()) {
            settingsTab.showDiscoveryDialog()
        } else {
            connectAndLoad(silent = true)
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(poller)
        // 默认密码未修改:先弹强制改密,其它接口会被服务端 403 拦截。
        if (ServerConfig.mustChangePassword) settingsTab.ensureDefaultPasswordChanged()
        // M7:多用户会话闲置超时失效后,回到页面时校验并重新登录(Phase A:改走仓库层)
        if (ServerConfig.multiUser && ServerConfig.sessionToken.isNotBlank()) {
            lifecycleScope.launch {
                val me = repo.authMe()
                if (me == null || me.username.isBlank()) {
                    ServerConfig.clearSession()
                    settingsTab.bindSettings()
                    launchLogin()
                } else if (me.mustChangePassword) {
                    settingsTab.ensureDefaultPasswordChanged()
                } else if (me.username != ServerConfig.sessionUser || me.role != ServerConfig.sessionRole) {
                    ServerConfig.sessionUser = me.username
                    ServerConfig.sessionRole = me.role
                    settingsTab.bindSettings()
                }
            }
        }
    }
    override fun onPause() { super.onPause(); handler.removeCallbacks(poller) }

    /** 前台每 10 秒刷新设置页对话入口角标;旧服务端或离线时静默保留现状。 */
    private fun refreshSpaceUnread() {
        if (ServerConfig.baseUrl.isBlank() || spaceStatusRunning) return
        lastSpaceStatusAt = SystemClock.elapsedRealtime()
        spaceStatusRunning = true
        lifecycleScope.launch {
            try {
                val status = withContext(Dispatchers.IO) { client.spaceStatus() }
                settingsTab.setSpaceUnread(status.unread)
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
                Tab.Transfers -> { transferTab.refresh(); settingsTab.updateBackupStatus() }
                Tab.Settings -> settingsTab.onTabSelected()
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
        fileTab.exitSelection()
        val id = intArrayOf(R.id.tab_files, R.id.tab_media, R.id.tab_transfers, R.id.tab_settings)[index]
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav)
            .selectedItemId = id
    }

    private fun handleBack() {
        // 媒体页文件夹模式:先在目录树里返回上一级
        if (currentTab == R.id.tab_media && mediaTab.folderBack()) return
        // 设置页二级页:手势/系统返回先回设置首页,而不是退到其它 Tab
        if (currentTab == R.id.tab_settings) {
            val sp = UiPrefs.settingsPage(this).coerceIn(0, 4)
            if (sp > 0) { settingsTab.showSettingsPage(0); return }
            // 已回到设置首页,继续走默认返回(切到文件页)
        }
        if (currentTab != R.id.tab_files) {
            (findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNav))
                .selectedItemId = R.id.tab_files
            return
        }
        when (val b = fileTab.pathState.back()) {
            is BrowsePathState.BackResult.ExitApp -> moveTaskToBack(true)
            is BrowsePathState.BackResult.GoUp -> navigateTo(b.vpath)
            BrowsePathState.BackResult.GoRoot -> showRoot()
        }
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
            is ConnEffect.ShowDiscovery -> settingsTab.showDiscoveryDialog()
            is ConnEffect.ShowLogin -> launchLogin()
            is ConnEffect.ClearSession -> { ServerConfig.clearSession(); settingsTab.bindSettings() }
            is ConnEffect.Toast -> toast(fx.msg)
        }
    }

    private fun connectAndLoad(silent: Boolean = false) {
        if (ServerConfig.baseUrl.isBlank()) { settingsTab.showDiscoveryDialog(); return }
        connMachine.on(ConnEvent.ProbeStarted).executeConnEffects()
        lifecycleScope.launch {
            val ok = repo.health()
            connMachine.on(ConnEvent.HealthResult(ok, mLibs.isEmpty(), silent)).executeConnEffects()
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
        if (!settingsTab.ensureDefaultPasswordChanged()) return
        lifecycleScope.launch {
            val loadedLibs = try { repo.libs() }
            catch (e: PasswordChangeRequiredException) {
                withContext(Dispatchers.Main) { settingsTab.ensureDefaultPasswordChanged() }
                return@launch
            } catch (e: Exception) {
                connMachine.on(ConnEvent.LibsResult(false, ServerConfig.multiUser, e.message)).executeConnEffects()
                return@launch
            }
            val loadedDisks = repo.call { client.disks() }
            mServerVersion = repo.call { client.version() }
            // 服务端自定义显示名(如「客厅NAS」):缓存后用于替代 IP 展示。
            val remoteName = repo.call { client.serverName() }
            if (remoteName.isNotBlank()) Prefs.setServerName(ServerConfig.baseUrl, remoteName)
            withContext(Dispatchers.Main) {
                mLibs = loadedLibs
                disksList = loadedDisks
                connMachine.on(ConnEvent.LibsResult(true, ServerConfig.multiUser)).executeConnEffects()
                settingsTab.bindSettings()
                if (fileTab.atRoot) fileTab.showRoot() else fileTab.loadDir()
                fileTab.updateDiskInfo()
            }
        }
    }

    private fun showRoot() {
        fileTab.showRoot()
    }

    private fun enterLib(lib: Library) {
        fileTab.enterLib(lib)
    }

    private fun navigateTo(vpath: String) {
        fileTab.navigateTo(vpath)
    }

    private fun loadDir() {
        fileTab.loadDir()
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
            currentTab != R.id.tab_media -> fileTab.allRows.mapNotNull { (it as? ListRow.FileRow)?.e }
            // 文件夹模式:选集只在本目录内(和用户看到的列表一致),不再跨目录串台
            mediaTab.mode == "folder" -> mediaTab.filesInFolder()
            // 全部模式:一个视频/音乐类型下的全部条目
            else -> mediaTab.allEntries
        }
        val playable = rows.filter { it ->
            val x = it.name.substringAfterLast('.', "").lowercase()
            !it.isDir && (x in FileListAdapter.VIDEO || x in FileListAdapter.AUDIO)
        }
        val vps = playable.map { it.vpath ?: fileTab.pathState.childPath(it.name) }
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
        if (browseMenu && canWrite()) actions += "新建文件夹" to { fileTab.mkdirDialog() }
        actions += "重新扫描服务器" to { connectAndLoad(silent = true) }
        actions += "连接其他服务器" to { settingsTab.showDiscoveryDialog() }
        actions += "合集…" to { CollectionsActivity.start(this) }
        actions += "收藏与最近…" to { fileTab.showFavoritesAndRecents() }
        actions += "内容搜索(正文)…" to { fileTab.showContentSearch() }
        actions += "搜索历史…" to { fileTab.showSearchHistory() }
        if (browseMenu) {
            actions += "按类型筛选…" to { fileTab.chooseTypeFilter() }
            actions += "按大小筛选…" to { fileTab.chooseSizeFilter() }
            actions += "按时间筛选…" to { fileTab.chooseTimeFilter() }
            if (fileTab.hasActiveFilter()) actions += "清除筛选" to {
                fileTab.clearFilters(); toast("已清除筛选")
            }
        }
        showActionSheet("更多", actions)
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

    /** 当前所在存储库是否只读(根目录或未知库按可写处理)。 */
    private fun isCurrentLibReadOnly(): Boolean {
        if (fileTab.pathState.atRoot) return false
        val libId = fileTab.pathState.path.trimStart('/').substringBefore('/')
        return mLibs.firstOrNull { it.id == libId }?.readOnly == true
    }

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

    override val scope: kotlinx.coroutines.CoroutineScope get() = lifecycleScope

    override fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------- Phase A3b:跨 Tab 共享只读状态 / 能力,由宿主委托到对应 Controller ----------

    override val libs: List<Library> get() = mLibs
    override val disks: List<DiskInfo> get() = disksList
    override val serverVersion: String get() = mServerVersion
    override fun currentPath(): String = fileTab.pathState.path
    override fun currentLibReadOnly(): Boolean = isCurrentLibReadOnly()
    override fun showDirPicker(onPick: (String) -> Unit) = fileTab.showDirPicker(onPick)
    override fun vaultMove(vp: String) = fileTab.moveToVault(vp)
    override fun startDownload(url: String, name: String, kind: String) = transferTab.startDownload(url, name, kind)
    override fun toggleOffline(vp: String, e: Entry) = transferTab.toggleOffline(vp, e)
    override fun enqueueUpload(uri: Uri) = fileTab.enqueueUpload(uri)
    override fun refreshTransfers() = transferTab.refresh()

    override suspend fun fetchLibs(): List<Library>? = runCatching { repo.libs() }.getOrNull()
}
