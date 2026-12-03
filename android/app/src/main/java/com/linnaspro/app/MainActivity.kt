// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.lifecycleScope
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.linnaspro.app.data.NasRepository
import com.linnaspro.app.databinding.ActivityMainBinding
import com.linnaspro.app.domain.ConnEffect
import com.linnaspro.app.domain.ConnEvent
import com.linnaspro.app.domain.BrowsePathState
import com.linnaspro.app.domain.ConnectionStateMachine
import com.linnaspro.app.domain.Tab
import com.linnaspro.app.ui.home.HomeQuick
import com.linnaspro.app.ui.home.HomeScreen
import com.linnaspro.app.ui.home.HomeTabController
import com.linnaspro.app.ui.home.HomeUiState
import com.linnaspro.app.ui.MainViewModel
import com.linnaspro.app.ui.tabs.FileTabController
import com.linnaspro.app.ui.tabs.MediaTabController
import com.linnaspro.app.ui.tabs.SettingsTabController
import com.linnaspro.app.ui.tabs.TransferTabController
import com.linnaspro.app.ui.tabs.TabHost
import com.linnaspro.app.upload.UploadService
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Phase C3:Hilt 注入 —— MainActivity 作为入口页,注入 MainViewModel(经 @HiltViewModel)。 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity(), TabHost {

    // Phase A3b:跨 Tab 共享能力由 TabHost 暴露,各 Tab 控制器只依赖接口。
    override val context: android.content.Context get() = this
    override val client = LinNasProClient()

    // Phase A 渐进式现代化:仓库层 + 连接状态机(连接流程唯一事实源,见 domain/ConnectionStateMachine)
    override val repo = NasRepository(client)
    private val connMachine = ConnectionStateMachine()
    // Phase A3a:4 Tab 状态交给 ViewModel(纯判定在 domain/TabState,可 JVM 单测)
    private val mainVm: MainViewModel by viewModels()

    /** 兼容旧调用点:ViewModel 的 Tab 枚举 → R.id(旧 currentTab 语义)。 */
    private val currentTab: Int
        get() = when (mainVm.currentTab) {
            Tab.Home -> R.id.tab_home
            Tab.Files -> R.id.tab_files
            Tab.Media -> R.id.tab_media
            Tab.Transfers -> R.id.tab_transfers
            Tab.Me -> R.id.tab_me
        }

    /** 扫电脑上的配对二维码,免手输地址。*/
    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) return@registerForActivityResult
        val s = Discovery.parsePair(contents)
        if (s == null) {
            toast(getString(R.string.ui_couldn_t_recognize_the_qr))
            return@registerForActivityResult
        }
        ServerConfig.baseUrl = s.baseUrl
        toast("已连接 ${s.ip}:${s.port}")
        connectAndLoad()
    }

    private fun startQrScan() {
        val opts = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt(getString(R.string.ui_aim_at_the_qr_code))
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

    // Phase A3b:媒体 Tab 的视图绑定 / 加载 / 交互已搬到 ui/tabs/MediaTabController
    private lateinit var mediaTab: MediaTabController
    // Phase A3b:传输 Tab 的三段列表渲染与管理已搬到 ui/tabs/TransferTabController
    private lateinit var transferTab: TransferTabController
    // Phase A3b:设置 Tab 的视图绑定 / 渲染 / 交互已搬到 ui/tabs/SettingsTabController
    private lateinit var settingsTab: SettingsTabController
    // Phase A3b:文件 Tab 的视图绑定 / 加载 / 交互已搬到 ui/tabs/FileTabController
    private lateinit var fileTab: FileTabController
    // Phase A3c:ViewBinding 绑定宿主视图,替换散落的 findViewById
    private lateinit var binding: ActivityMainBinding

    /** v6:底部导航当前 Tab(Compose 底栏的数据源,与 mainVm.currentTab 同步)。 */
    private var bottomTab by mutableStateOf(Tab.Home)

    private var mLibs: List<Library> = emptyList()
    /** 当前 Activity 实际应用的主题索引;从设置页返回时若已变化则重建,避免「要退出重进才生效」。 */
    private var appliedThemeIndex: Int = -1
    private var mServerVersion = ""
    private var disksList: List<DiskInfo> = emptyList()

    // 上传 FAB(文件 Tab 控制器通过 fabUpload 引用控制可见性,点击回调留在宿主)
    private val fabUpload: View get() = binding.fabUpload

    private var lastSpaceStatusAt = -10000L
    private var spaceStatusRunning = false

    // Phase A3c:每秒传输轮询已收进 TransferTabController(startPolling/stopPolling)。
    // 这里保留 10 秒一次的设置页「对话空间」未读角标轮询(独立于传输页)。
    private val badgeHandler = Handler(Looper.getMainLooper())
    private val badgePoller = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() - lastSpaceStatusAt >= 10000) refreshSpaceUnread()
            badgeHandler.postDelayed(this, 1000)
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
            selectTab(3)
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
                binding.setDownloadDir.text = name
                toast("下载将保存到「$name」")
            } catch (e: Exception) {
                toast("无法使用该文件夹:${e.message ?: "权限被拒绝"}")
            }
        }

    private fun queryTreeName(uri: Uri): String = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        } ?: uri.lastPathSegment ?: getString(R.string.ui_folder_selected)
    } catch (_: Exception) {
        uri.lastPathSegment ?: getString(R.string.ui_folder_selected)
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
        appliedThemeIndex = ThemeStore.index(this)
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
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Phase A3b:媒体 / 传输 / 设置 / 文件 Tab 的视图绑定与交互搬进各自 Controller
        val tabRoot = binding.root
        mediaTab = MediaTabController(this).also { it.bind(tabRoot) }
        transferTab = TransferTabController(this) { currentTab == R.id.tab_transfers }.also { it.bind(tabRoot) }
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

        // v4 外壳:全局顶栏下线(原型每个页面自带 header)。顶栏视图仍保留但隐藏,
        // 连接状态改由首页状态卡展示;原 ⋯ 菜单搬到文件页页头「更多」。
        binding.topBar.visibility = android.view.View.GONE
        binding.btnRefresh.setOnClickListener { connectAndLoad(silent = true) }
        binding.btnMenu.setOnClickListener { showTopMenu(it) }
        fileTab.fabUpload = fabUpload
        fabUpload.setOnClickListener {
            if (fileTab.atRoot) toast("先进入一个存储库") else pickFile.launch(arrayOf("*/*"))
        }

        setupV4Pages()
        setupBottomNav()
        // D1:文件页形态(小屏单栏 / 平板大屏双栏)
        applyFilesPaneLayout()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { handleBack() }
        })

        binding.btnClearFinished.setOnClickListener {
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
        // 主题即时生效:设置页(新版 PreferencesActivity / 旧设置页)落盘新主题后,回到本页时
        // 比对一次持久化索引,与当前实例实际应用的不一致就重建,不需要退出 App。
        if (applyThemeIfChanged()) return
        transferTab.startPolling()
        badgeHandler.post(badgePoller)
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
    override fun onPause() {
        super.onPause()
        transferTab.stopPolling()
        badgeHandler.removeCallbacks(badgePoller)
    }

    /** manifest 声明了 configChanges,旋转 / 分屏不会重建 Activity,双栏形态需手动重算。 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::fileTab.isInitialized && ::binding.isInitialized) applyFilesPaneLayout()
    }

    /**
     * D1:文件页形态判定 —— 平板 / 大屏走「左列表 + 右详情」双栏。
     *
     * 判据只看屏幕配置(smallestScreenWidthDp 不随旋转变化;screenWidthDp 覆盖横屏平板),
     * 不绑定设备型号;两者都不满足时与旧版完全一致(左栏占满、右栏 GONE)。
     */
    private fun isFilesDualPane(): Boolean {
        val cfg = resources.configuration
        return cfg.smallestScreenWidthDp >= 600 || cfg.screenWidthDp >= 720
    }

    /** D1:按屏幕尺寸切换左右栏宽度与右栏可见性(纯运行时布局参数,不新建 Activity)。 */
    private fun applyFilesPaneLayout() {
        val dual = isFilesDualPane()
        val left = binding.filesPaneList
        val lp = (left.layoutParams as? LinearLayout.LayoutParams) ?: return
        if (dual) {
            // 左栏上限 380dp;屏幕偏窄时按 45% 收缩,保证右栏至少占一半左右
            val screenW = resources.configuration.screenWidthDp
            lp.width = dp(minOf(380, (screenW * 0.45f).toInt()).coerceAtLeast(240))
        } else {
            lp.width = LinearLayout.LayoutParams.MATCH_PARENT
        }
        lp.weight = 0f
        left.layoutParams = lp
        binding.filesPaneDetail.visibility = if (dual) View.VISIBLE else View.GONE
        fileTab.setDualPane(dual)
    }

    /**
     * 主题变化 → 重建本 Activity(返回 true 表示已安排重建)。
     *
     * 基准值 [appliedThemeIndex] 在 onCreate 里落定;设置页只负责把新索引写进 [ThemeStore],
     * 回到这里比对不一致就 recreate。先更新基准值再重建,避免同一索引反复重建。
     */
    private fun applyThemeIfChanged(): Boolean {
        val current = ThemeStore.index(this)
        if (current == appliedThemeIndex) return false
        appliedThemeIndex = current
        recreate()
        return true
    }

    /** 前台每 10 秒刷新设置页对话入口角标;旧服务端或离线时静默保留现状。 */
    private fun refreshSpaceUnread() {
        if (ServerConfig.baseUrl.isBlank() || spaceStatusRunning) return
        lastSpaceStatusAt = SystemClock.elapsedRealtime()
        spaceStatusRunning = true
        lifecycleScope.launch {
            try {
                val status = repo.spaceStatus()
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
        binding.bottomNavCompose.setContent {
            com.linnaspro.app.compose.LinNasTheme {
                com.linnaspro.app.ui.nav.AppBottomBar(
                    current = bottomTab,
                    onSelect = { tab -> selectTabFor(tab) },
                )
            }
        }
        restoreTab()
    }

    /** 统一的 Tab 切换入口:更新底栏状态 + 应用 TabViewState 的视图副作用。 */
    private fun selectTabFor(tab: Tab) {
        bottomTab = tab
        // Phase A3a:可见性 / FAB 判定走 MainViewModel→TabState(纯逻辑可单测),行为 1:1。
        val v = mainVm.select(tab, canWrite())
        UiPrefs.setLastTab(this, tab)
        animatePageIn(binding.pageHome, v.showHome)
        animatePageIn(binding.pageFiles, v.showFiles)
        animatePageIn(binding.pageMedia, v.showMedia)
        animatePageIn(binding.pageTransfers, v.showTransfers)
        animatePageIn(binding.pageMe, v.showMe)
        // 「我的」接管设置入口后,旧 settings 页只作二级路由宿主,默认隐藏
        binding.pageSettings.visibility = View.GONE
        binding.bottomNavCompose.visibility = View.VISIBLE
        binding.fabUpload.visibility = if (v.showFab) View.VISIBLE else View.GONE
        when (tab) {
            Tab.Media -> mediaTab.onTabSelected()
            Tab.Transfers -> {
                transferTab.refresh()
                settingsTab.updateBackupStatus()
            }
            Tab.Home -> homeTab.refresh()
            Tab.Me -> refreshMeDisks()
            Tab.Files -> Unit
        }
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
        if (!UiMotion.enabled(this)) {
            // AND-UX-02:系统关闭动画时直接到终态,不播过渡
            page.alpha = 1f
            page.translationY = 0f
            return
        }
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
        selectTabFor(UiPrefs.lastTab(this))
    }

    /** v4 P1:首页/我的先挂 Compose 占位,随后由 HomeScreen/MeScreen 接管整页。 */
    /** v4 P1:首页状态(Compose 直接读)与装载器。 */
    private val homeState = androidx.compose.runtime.mutableStateOf(HomeUiState())
    private lateinit var homeTab: HomeTabController

    /** 首页快捷入口:仅做导航,不改各页行为。 */
    private fun onHomeQuick(q: HomeQuick) {
        when (q) {
            HomeQuick.Files -> selectTab(1)
            HomeQuick.Media, HomeQuick.Photos -> selectTab(2)
            HomeQuick.Transfers -> selectTab(3)
            HomeQuick.Vault -> startActivity(Intent(this, VaultActivity::class.java))
            HomeQuick.Space -> startActivity(Intent(this, SpaceActivity::class.java))
            HomeQuick.Devices -> startActivity(Intent(this, DevicesActivity::class.java))
            // 备份与恢复页在 P4 落地,先提示且不改变任何既有入口
            HomeQuick.Backup -> toast(getString(R.string.home_soon))
        }
    }

    /** 「我的」页展示用的服务器/容量数据(由概览刷新时更新)。 */
    private val meVersion = androidx.compose.runtime.mutableStateOf("")
    private val meUsed = androidx.compose.runtime.mutableStateOf("")
    private val meTotal = androidx.compose.runtime.mutableStateOf("")
    private val meUsedPercent = androidx.compose.runtime.mutableStateOf(0)
    private val meConnected = androidx.compose.runtime.mutableStateOf(false)
    private val meFree = androidx.compose.runtime.mutableStateOf("")
    private val meDisks = androidx.compose.runtime.mutableStateOf<List<com.linnaspro.app.ui.me.MeDiskRow>>(emptyList())
    private val meExpanded = androidx.compose.runtime.mutableStateOf(com.linnaspro.app.ui.me.defaultExpandedGroups())

    /** 「我的」入口路由:只做导航,不改既有页面行为;未实现的入口明确提示。 */
    /** 置灰项点按:说明「暂不支持」的原因,不误导成已可用。 */
    private fun showMeDisabledHint(item: com.linnaspro.app.ui.me.MeItem) {
        val sheet = Sheet(this, getString(R.string.me_disabled_title))
        sheet.text(getString(R.string.me_disabled_body))
        sheet.tonal(getString(R.string.me_pw_cancel)) { sheet.dismiss() }
        sheet.show()
    }

    private fun onMeItem(item: com.linnaspro.app.ui.me.MeItem) {
        when (item) {
            com.linnaspro.app.ui.me.MeItem.Space -> startActivity(Intent(this, SpaceActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Vault -> startActivity(Intent(this, VaultActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Trash -> startActivity(Intent(this, TrashActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Shares -> startActivity(Intent(this, SharesActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.LibraryAdmin -> startActivity(Intent(this, LibraryAdminActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Storage -> startActivity(Intent(this, StorageActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Maintenance -> startActivity(Intent(this, MaintenanceActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Sessions -> startActivity(Intent(this, SessionsActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Devices -> startActivity(Intent(this, DevicesActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.VersionCheck -> startActivity(Intent(this, VersionCheckActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Security -> SecurityCenterActivity.start(this)
            com.linnaspro.app.ui.me.MeItem.Alerts -> startActivity(Intent(this, AlertsActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Audit -> startActivity(Intent(this, AuditActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Users -> startActivity(Intent(this, UserAdminActivity::class.java))
            com.linnaspro.app.ui.me.MeItem.Biometric ->
                com.linnaspro.app.ui.settings.PreferencesActivity.start(
                    this, com.linnaspro.app.ui.settings.PreferencesActivity.SECTION_SECURITY,
                )
            com.linnaspro.app.ui.me.MeItem.Appearance, com.linnaspro.app.ui.me.MeItem.Theme, com.linnaspro.app.ui.me.MeItem.Language ->
                com.linnaspro.app.ui.settings.PreferencesActivity.start(
                    this, com.linnaspro.app.ui.settings.PreferencesActivity.SECTION_APPEARANCE,
                )
            com.linnaspro.app.ui.me.MeItem.Backup -> startActivity(
                Intent(this, com.linnaspro.app.ui.backup.BackupActivity::class.java),
            )
            com.linnaspro.app.ui.me.MeItem.BackupPrefs, com.linnaspro.app.ui.me.MeItem.DownloadDir ->
                com.linnaspro.app.ui.settings.PreferencesActivity.start(
                    this, com.linnaspro.app.ui.settings.PreferencesActivity.SECTION_TRANSFER,
                )
            com.linnaspro.app.ui.me.MeItem.BackupDevices -> startActivity(
                Intent(this, com.linnaspro.app.ui.backup.BackupActivity::class.java),
            )
            com.linnaspro.app.ui.me.MeItem.OfflineCache -> OfflineCacheActivity.start(this)
            com.linnaspro.app.ui.me.MeItem.About -> AboutActivity.start(this)
            com.linnaspro.app.ui.me.MeItem.Connection -> ServerConnectActivity.start(this)
            com.linnaspro.app.ui.me.MeItem.Password -> settingsTab.changePasswordFlow()
            else -> toast(getString(R.string.me_soon))
        }
    }

    /** 打开设置(全屏覆盖层):隐藏底部导航与 FAB,避免出现两层导航的割裂感。 */
    private fun openSettings(page: Int) {
        binding.pageSettings.visibility = android.view.View.VISIBLE
        binding.bottomNavCompose.visibility = android.view.View.GONE
        binding.fabUpload.visibility = android.view.View.GONE
        settingsTab.showSettingsPage(page)
    }

    /** 关闭设置覆盖层,回到当前 Tab。 */
    private fun closeSettings() {
        binding.pageSettings.visibility = android.view.View.GONE
        binding.bottomNavCompose.visibility = android.view.View.VISIBLE
        val tab = mainVm.currentTab
        binding.fabUpload.visibility =
            if (com.linnaspro.app.domain.TabViewState.of(tab, canWrite()).showFab) android.view.View.VISIBLE else android.view.View.GONE
    }

    /** 我的页存储卡数据:库来自 mLibs(可能晚于启动才加载),磁盘容量来自 /api/disks。 */
    private fun refreshMeDisks() {
        lifecycleScope.launch {
            val disks = runCatching { repo.disks() }.getOrDefault(emptyList())
            meDisks.value = com.linnaspro.app.ui.me.meDiskRows(mLibs, disks)
        }
    }

    private fun setupV4Pages() {
        meExpanded.value = com.linnaspro.app.ui.me.MeGroupsPrefs.expanded(this)
        refreshMeDisks()
        homeTab = HomeTabController(
            ctx = this,
            scope = lifecycleScope,
            repo = repo,
            onState = { homeState.value = it },
            onOverview = { ov ->
                meVersion.value = ov.version
                meUsed.value = com.linnaspro.app.ui.home.sizeTextMB(ov.totalMB - ov.freeMB)
                meTotal.value = com.linnaspro.app.ui.home.sizeTextMB(ov.totalMB)
                meUsedPercent.value = ov.usedPercent
                meFree.value = com.linnaspro.app.ui.home.sizeTextMB(ov.freeMB)
            },
            onError = { toast(it) },
        )
        binding.pageHome.findViewById<androidx.compose.ui.platform.ComposeView>(R.id.home_compose)
            .setContent {
                com.linnaspro.app.compose.LinNasTheme {
                    HomeScreen(
                        state = homeState.value,
                        onRefresh = { homeTab.refresh() },
                        onQuick = ::onHomeQuick,
                        onSearch = { SearchActivity.start(this@MainActivity) },
                        onWatch = { row ->
                            startActivity(Intent(this@MainActivity, PlayerActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(PlayerActivity.EXTRA_URL, repo.streamUrl(row.vpath))
                                putExtra(PlayerActivity.EXTRA_TITLE, row.vpath.substringAfterLast('/'))
                                putExtra(PlayerActivity.EXTRA_VPATH, row.vpath)
                                // 秒 → 毫秒;播放器自身也会从 PlaybackStore 续播,这里显式传更稳。
                                putExtra(PlayerActivity.EXTRA_START, row.positionSec * 1000L)
                            })
                        },
                    )
                }
            }
        binding.pageMe.findViewById<androidx.compose.ui.platform.ComposeView>(R.id.me_compose)
            .setContent {
                com.linnaspro.app.compose.LinNasTheme {
                    com.linnaspro.app.ui.me.MeScreen(
                        profile = com.linnaspro.app.ui.me.MeProfile(
                            userName = ServerConfig.sessionUser,
                            roleAdmin = ServerConfig.sessionRole == "admin",
                            serverName = Prefs.get("server_name", ""),
                            serverVersion = meVersion.value,
                            connected = meConnected.value,
                            usedText = meUsed.value,
                            freeText = meFree.value,
                            totalText = meTotal.value,
                            usedPercent = meUsedPercent.value,
                        ),
                        disks = meDisks.value,
                        expanded = meExpanded.value,
                        onToggleGroup = { key ->
                            val next = com.linnaspro.app.ui.me.toggleGroup(meExpanded.value, key)
                            meExpanded.value = next
                            com.linnaspro.app.ui.me.MeGroupsPrefs.save(this, next)
                        },
                        onOpen = ::onMeItem,
                        onDisabled = ::showMeDisabledHint,
                        onLogout = { settingsTab.logout() },
                    )
                }
            }
    }

    /** 「关于」:应用/服务端版本与仓库说明(纯弹窗,不新增页面)。 */
    private fun showAboutDialog() {
        val pkg = packageManager.getPackageInfo(packageName, 0)
        val text = getString(
            R.string.about_body,
            pkg.versionName ?: "",
            PackageInfoCompat.getLongVersionCode(pkg).toString(),
            meVersion.value.ifBlank { "—" },
        )
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.about_title)
            .setMessage(text)
            .setPositiveButton(R.string.action_close, null)
            .show()
    }

    /** 切到底部导航 tab:0 首页 / 1 文件 / 2 媒体 / 3 传输 / 4 我的。 */
    override fun selectTab(index: Int) {
        fileTab.exitSelection()
        selectTabFor(Tab.inOrder.getOrElse(index) { Tab.Home })
    }

    private fun handleBack() {
        // 媒体页文件夹模式:先在目录树里返回上一级
        if (currentTab == R.id.tab_media && mediaTab.folderBack()) return
        // 设置二级页(从「我的」进入):系统返回先回设置首页,再回「我的」
        if (binding.pageSettings.visibility == View.VISIBLE) {
            val sp = UiPrefs.settingsPage(this).coerceIn(0, 4)
            if (sp > 0) { settingsTab.showSettingsPage(0); return }
            closeSettings()
            selectTabFor(Tab.Me)
            return
        }
        if (currentTab != R.id.tab_files) {
            selectTabFor(Tab.Files)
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
            "online" -> R.color.mint to getString(R.string.ui_connected)
            "connecting" -> R.color.amber to getString(R.string.ui_connecting)
            else -> R.color.danger to "未连接"
        }
        binding.connDot.backgroundTintList = ContextCompat.getColorStateList(this, color)
        binding.connText.text = label
        meConnected.value = state == "online"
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
            val loadedDisks = repo.disks()
            mServerVersion = repo.version()
            // 服务端自定义显示名(如「客厅NAS」):缓存后用于替代 IP 展示。
            val remoteName = repo.serverName()
            if (remoteName.isNotBlank()) Prefs.setServerName(ServerConfig.baseUrl, remoteName)
            withContext(Dispatchers.Main) {
                mLibs = loadedLibs
                refreshMeDisks()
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
            it.name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE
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
        if (vpaths.isEmpty()) { toast(getString(R.string.ui_no_cached_images_to_browse)); return }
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
            !it.isDir && (x in FileKinds.VIDEO || x in FileKinds.AUDIO)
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
            repo.raw.subtitles(vpath)
        } catch (_: Exception) {
            return null
        }
        if (tracks.isEmpty()) return null
        val pick = tracks.firstOrNull { it.lang.startsWith("zh") } ?: tracks.first()
        return repo.absoluteUrl(pick.url)
    }

    override fun startPlayer(url: String, title: String, vpath: String, subtitle: String?,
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

    private fun showTopMenu(anchor: View) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        // 上传 / 设置页没有文件列表,不展示新建文件夹与筛选类操作。
        val browseMenu = currentTab == R.id.tab_files || currentTab == R.id.tab_media
        if (browseMenu && canWrite()) actions += "新建文件夹" to { fileTab.mkdirDialog() }
        actions += getString(R.string.ui_scan_for_servers_again) to { connectAndLoad(silent = true) }
        actions += getString(R.string.ui_connect_to_another_server) to { settingsTab.showDiscoveryDialog() }
        actions += getString(R.string.ui_favorites_and_recent) to { fileTab.showFavoritesAndRecents() }
        actions += getString(R.string.ui_search_file_contents) to { fileTab.showContentSearch() }
        actions += getString(R.string.ui_search_history) to { fileTab.showSearchHistory() }
        if (browseMenu) {
            actions += getString(R.string.ui_filter_by_type) to { fileTab.chooseTypeFilter() }
            actions += getString(R.string.ui_filter_by_size) to { fileTab.chooseSizeFilter() }
            actions += getString(R.string.ui_filter_by_time) to { fileTab.chooseTimeFilter() }
            if (fileTab.hasActiveFilter()) actions += getString(R.string.ui_clear_filters) to {
                fileTab.clearFilters(); toast(getString(R.string.ui_filters_cleared))
            }
        }
        showActionSheet("更多", actions)
    }

    override fun showOverflowMenu() {
        showTopMenu(binding.pageFiles)
    }

    /** v1.8.0 下载保存位置:用系统文件夹选择器(SAF)让用户直接选手机里的目录。 */
    override fun showDownloadDirDialog() {
        val current = UiPrefs.downloadTreeName(this).ifBlank { getString(R.string.ui_not_selected_saved_to_the) }
        val sheet = Sheet(this, "下载保存位置", "当前:$current")
        sheet.text(getString(R.string.ui_pick_a_folder_visible_on))
        sheet.primary(getString(R.string.ui_choose_folder)) {
            sheet.dismiss()
            downloadTreeLauncher.launch(null)
        }
        sheet.tonal("清除") {
            UiPrefs.setDownloadTree(this, "")
            UiPrefs.setDownloadTreeName(this, "")
            binding.setDownloadDir.text = "下载目录"
            sheet.dismiss()
            toast(getString(R.string.ui_switched_back_to_the_app))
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
