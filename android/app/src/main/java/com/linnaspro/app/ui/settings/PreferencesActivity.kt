package com.linnaspro.app.ui.settings

import com.linnaspro.app.ui.errtext.ErrorText

import org.json.JSONObject

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.linnaspro.app.AboutActivity
import com.linnaspro.app.AuditActivity
import com.linnaspro.app.BiometricGate
import com.linnaspro.app.CollectionsActivity
import com.linnaspro.app.DevicesActivity
import com.linnaspro.app.Discovery
import com.linnaspro.app.LibraryAdminActivity
import com.linnaspro.app.LoginActivity
import com.linnaspro.app.MaintenanceActivity
import com.linnaspro.app.Prefs
import com.linnaspro.app.R
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.ServerConnectActivity
import com.linnaspro.app.SessionsActivity
import com.linnaspro.app.SharesActivity
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.StorageActivity
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.TlsTrust
import com.linnaspro.app.TrashActivity
import com.linnaspro.app.UiPrefs
import com.linnaspro.app.UserAdminActivity
import com.linnaspro.app.VaultActivity
import com.linnaspro.app.VersionCheckActivity
import com.linnaspro.app.WolActivity
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.transfer.TransferService
import com.linnaspro.app.data.NasRepository
import com.linnaspro.app.domain.SettingsState
import com.linnaspro.app.spaceUnreadBadge
import com.linnaspro.app.ui.backup.BackupActivity
import com.linnaspro.app.ui.settings.SettingsLogic.SysInfoGroup
import com.linnaspro.app.upload.UploadService
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.linnaspro.app.Snack

/**
 * App 唯一设置入口(整页 Compose)。
 *
 * 历史:设置原本是 `activity_main.xml` 里的 XML 页 `pageSettings`(5 个 ComposeView),
 * 由 `ui/tabs/SettingsTabController`(851 行)`findViewById` 驱动;整页迁到这里后,
 * 分区见 [SettingsSection],状态见 [SettingsUiState],纯逻辑见 [SettingsLogic]。
 *
 * 行为与原设置页/本页旧实现一致:
 * - 主题:`ThemeStore.setIndex` + `recreate`;
 * - 语言:`AppCompatDelegate.setApplicationLocales`(AppCompat 自行重建界面);
 * - 下载位置:SAF `OpenDocumentTree` + `takePersistableUriPermission`(同一套偏好 key);
 * - 生物识别:`BiometricGate` 是唯一状态源;
 * - 默认密码强制修改:交给 [ChangePasswordActivity] 的 `forced` 模式(调用方在 MainActivity)。
 */
@AndroidEntryPoint
class PreferencesActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_SECTION = "section"
        const val SECTION_APPEARANCE = "appearance"
        const val SECTION_TRANSFER = "transfer"
        /** 设置首页(分区导航入口),供「系统设置」等快捷入口使用。 */
        const val SECTION_HOME = "home"

        /** 「安全与登录」:生物识别开关 + 会话管理入口。 */
        const val SECTION_SECURITY = "security"

        /** 与旧 badgePoller 相同的 10 秒刷新节流。 */
        private const val SPACE_POLL_INTERVAL_MS = 10_000L

        fun start(ctx: Context, section: String) {
            ctx.startActivity(
                Intent(ctx, PreferencesActivity::class.java).putExtra(EXTRA_SECTION, section),
            )
        }
    }

    @Inject
    lateinit var repo: NasRepository

    private val state = SettingsUiState()
    private var tokenDialogVisible by mutableStateOf(false)
    private var sysInfoGroups by mutableStateOf<List<SysInfoGroup>?>(null)
    private var spaceJob: Job? = null

    /** 与旧设置页同一套 SAF 流程:持久权限 + 写 download_tree / download_tree_name。 */
    private val downloadTreeLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                contentResolver.takePersistableUriPermission(uri, flags)
                UiPrefs.setDownloadTree(this, uri.toString())
                val name = queryTreeName(uri)
                UiPrefs.setDownloadTreeName(this, name)
                state.downloadName = name
                toast(getString(R.string.prefs_saved_to, name))
            } catch (e: Exception) {
                toast(getString(R.string.prefs_dir_failed, ErrorText.reason(applicationContext, e)))
            }
        }

    /** 扫电脑上的配对二维码(旧「发现服务器」弹层的「扫码配对」)。 */
    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents.isNullOrBlank()) return@registerForActivityResult
        val server = Discovery.parsePair(contents)
        if (server == null) {
            toast(getString(R.string.ui_couldn_t_recognize_the_qr))
            return@registerForActivityResult
        }
        ServerConfig.baseUrl = server.baseUrl
        toast(getString(R.string.settings_qr_connected, server.ip, server.port))
        setResult(RESULT_OK)
        finish()
    }

    private fun queryTreeName(uri: Uri): String = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        } ?: uri.lastPathSegment ?: getString(R.string.download_dir_default)
    } catch (_: Exception) {
        uri.lastPathSegment ?: getString(R.string.download_dir_default)
    }

    /** 全部交互回调:纯事件 → Activity 行为。 */
    private val actions = SettingsActions(
        onBack = { finish() },
        onSection = { state.section = it },
        onHomeCategory = { state.section = SettingsSection.fromCategoryPage(it) },
        onScan = { ServerConnectActivity.start(this) },
        onManual = { ServerConnectActivity.start(this) },
        onQrPair = { startQrScan() },
        onLogin = { startActivity(Intent(this, LoginActivity::class.java)) },
        onLogout = { doLogout() },
        onChangeToken = { tokenDialogVisible = true },
        onSysInfo = { loadSysInfo() },
        onRetrust = { confirmRetrust() },
        onDevices = { startActivity(Intent(this, DevicesActivity::class.java)) },
        onVault = { startActivity(Intent(this, VaultActivity::class.java)) },
        onCollections = { startActivity(Intent(this, CollectionsActivity::class.java)) },
        onSpace = { startActivity(Intent(this, SpaceActivity::class.java)) },
        onTrash = { startActivity(Intent(this, TrashActivity::class.java)) },
        onShares = { startActivity(Intent(this, SharesActivity::class.java)) },
        onAudit = { startActivity(Intent(this, AuditActivity::class.java)) },
        onSessions = { startActivity(Intent(this, SessionsActivity::class.java)) },
        onUsers = { startActivity(Intent(this, UserAdminActivity::class.java)) },
        onWol = { startActivity(Intent(this, WolActivity::class.java)) },
        onMaintenance = { startActivity(Intent(this, MaintenanceActivity::class.java)) },
        onLibAdmin = { startActivity(Intent(this, LibraryAdminActivity::class.java)) },
        onVersionCheck = { startActivity(Intent(this, VersionCheckActivity::class.java)) },
        onTheme = { pickTheme(it) },
        onLanguage = { applyLanguage(it) },
        onLimitToggle = { applyUploadLimitToggle(it) },
        onLimitText = { state.uploadLimitText = it },
        onSaveLimit = { saveUploadLimit() },
        onSaveServerTransfer = { saveServerTransfer(it) },
        onPickDownloadDir = { downloadTreeLauncher.launch(null) },
        onOpenBackup = { startActivity(Intent(this, BackupActivity::class.java)) },
        onOpenBackupDevices = { startActivity(Intent(this, BackupActivity::class.java)) },
        onBio = { onBio(it) },
        onChangePassword = { ChangePasswordActivity.start(this) },
        onOpenAbout = { startActivity(Intent(this, AboutActivity::class.java)) },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        // 兼容旧 API:appearance / transfer / security;未知值按「外观」处理(旧默认行为)。
        state.section = SettingsSection.fromKey(intent.getStringExtra(EXTRA_SECTION))
        applyLocalState()
        setContent {
            LinNasTheme {
                SettingsScreen(state = state, actions = actions)
                if (tokenDialogVisible) {
                    TokenDialog(
                        onDismiss = { tokenDialogVisible = false },
                        onSave = { saveToken(it) },
                    )
                }
                sysInfoGroups?.let { groups ->
                    SysInfoDialog(groups = groups, onDismiss = { sysInfoGroups = null })
                }
            }
        }
        loadServerInfo()
    }

    override fun onStart() {
        super.onStart()
        startSpacePolling()
    }

    override fun onStop() {
        spaceJob?.cancel()
        spaceJob = null
        super.onStop()
    }

    /** 本地偏好与主题/语言/生物识别状态(不依赖网络,首帧即正确)。 */
    private fun applyLocalState() {
        state.appearance.themeIndex = ThemeStore.index(this)
        state.appearance.languageTag =
            normalizeLanguageTag(AppCompatDelegate.getApplicationLocales().toLanguageTags())
        state.downloadName = UiPrefs.downloadTreeName(this)
        state.uploadLimitOn = Prefs.getBool(UploadService.PREF_LIMIT_ON, false)
        state.uploadLimitText = Prefs.get(UploadService.PREF_LIMIT_KBPS, "1024").toLongOrNull()?.toString()
            ?: SettingsLogic.UPLOAD_LIMIT_DEFAULT_KBPS.toString()
        state.bioEnabled = BiometricGate.isEnabled(this)
        state.bioAvailable = BiometricGate.canUse(this)
        state.connection.bioEnabled = state.bioEnabled
        state.connection.tlsEnabled = TlsTrust.usingTls
        state.connection.tlsFingerprint = TlsTrust.pinned()?.let { TlsTrust.colonForm(it) }.orEmpty()
    }

    /** TLS(B6):重新信任当前服务器的自签证书。 */
    private fun confirmRetrust() {
        com.linnaspro.app.ui.compose.ComposeDialogs.show(this) { dismiss ->
            com.linnaspro.app.ui.compose.ConfirmDialog(
                title = getString(R.string.settings_tls_retrust),
                text = getString(R.string.settings_tls_retrust_message),
                confirmText = getString(R.string.settings_tls_retrust),
                onDismiss = dismiss,
                onConfirm = {
                    TlsTrust.forget()
                    state.connection.tlsFingerprint = ""
                    toast(getString(R.string.settings_tls_retrust_done))
                    dismiss()
                },
            )
        }
    }

    /** 服务器名 / 版本 / 账号 / 管理员权限(网络读取,失败时保持本地默认)。 */
    private fun loadServerInfo() {
        lifecycleScope.launch {
            val appVersion = try {
                packageManager.getPackageInfo(packageName, 0).versionName
            } catch (_: Exception) {
                null
            }
            val serverVersion = runCatching { withContext(Dispatchers.IO) { repo.version() } }.getOrNull().orEmpty()
            val serverName = runCatching { withContext(Dispatchers.IO) { repo.serverName() } }.getOrNull().orEmpty()
            if (serverName.isNotBlank() && ServerConfig.baseUrl.isNotBlank()) {
                Prefs.setServerName(ServerConfig.baseUrl, serverName)
            }
            runCatching { withContext(Dispatchers.IO) { repo.settingsInfo() } }.getOrNull()?.let { j ->
                val transfer = serverTransferValues(j)
                state.serverTransfer.apply(transfer)
                // 缓存并行上传/下载数:两个服务每轮调度都会重读,保存后立即生效。
                Prefs.set(UploadService.PREF_MAX_UPLOADS, transfer.maxUploads.toString())
                Prefs.set(TransferService.PREF_MAX_DOWNLOADS, transfer.maxDownloads.toString())
            }
            val name = Prefs.serverNameFor(ServerConfig.baseUrl)
            val view = SettingsState.view(
                serverName = name,
                host = ServerConfig.host(),
                token = ServerConfig.token,
                serverVersion = serverVersion,
                appVersion = appVersion,
                sessionUser = ServerConfig.sessionUser,
                role = ServerConfig.sessionRole,
                multiUser = ServerConfig.multiUser,
            )
            state.home.appVersionLabel = view.appVersionLabel
            state.home.serverVersionLabel = view.serverVersionLabel
            state.connection.serverTitle = view.serverTitle
            state.connection.serverSubtitle = view.serverSubtitle
            state.connection.tokenLabel = view.tokenLabel
            state.connection.loginUserLabel = view.loginUserLabel
            state.connection.loggedIn = view.loggedIn
            state.admin.canAdmin = view.canAdmin
            state.canAdmin = view.canAdmin
            state.serverHost = view.serverTitle
            state.accountLabel = view.loginUserLabel
            state.tokenSet = ServerConfig.token.isNotBlank()
        }
    }

    /** 未读数角标:旧 `MainActivity` 的 10 秒 badgePoller,现在只在本页打开时轮询。 */
    private fun startSpacePolling() {
        spaceJob?.cancel()
        spaceJob = lifecycleScope.launch {
            while (isActive) {
                runCatching { withContext(Dispatchers.IO) { repo.spaceStatus() } }
                    .getOrNull()
                    ?.let { state.content.spaceBadge = spaceUnreadBadge(it.unread) }
                delay(SPACE_POLL_INTERVAL_MS)
            }
        }
    }

    private fun pickTheme(index: Int) {
        if (index == ThemeStore.index(this)) return
        ThemeStore.setIndex(this, index)
        state.appearance.themeIndex = index
        recreate()
    }

    private fun applyLanguage(tag: String) {
        val list = if (tag.isBlank()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        AppCompatDelegate.setApplicationLocales(list)
        state.appearance.languageTag = tag
    }

    private fun applyUploadLimitToggle(on: Boolean) {
        Prefs.setBool(UploadService.PREF_LIMIT_ON, on)
        state.uploadLimitOn = on
        state.uploadLimitText = SettingsLogic.limitTextOnToggle(on, state.uploadLimitText)
    }

    private fun saveUploadLimit() {
        val kbps = SettingsLogic.parseLimitKbps(state.uploadLimitText)
        if (kbps == null) {
            toast(getString(R.string.settings_upload_invalid))
            return
        }
        Prefs.set(UploadService.PREF_LIMIT_KBPS, kbps.toString())
        Prefs.setBool(UploadService.PREF_LIMIT_ON, true)
        state.uploadLimitOn = true
        state.uploadLimitText = kbps.toString()
        toast(getString(R.string.settings_upload_saved, kbps.toString()))
    }

    private fun onBio(on: Boolean) {
        BiometricGate.setEnabled(this, on)
        state.bioEnabled = on
        state.connection.bioEnabled = on
    }

    private fun startQrScan() {
        val opts = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt(getString(R.string.ui_aim_at_the_qr_code))
            setBeepEnabled(false)
            setOrientationLocked(true)
        }
        try {
            scanLauncher.launch(opts)
        } catch (e: Exception) {
            toast(getString(R.string.settings_qr_open_failed, ErrorText.reason(applicationContext, e)))
        }
    }

    /** 保存访问口令(空串 = 取消口令),写 `ServerConfig.token` 并刷新展示。 */
    private fun saveToken(value: String) {
        tokenDialogVisible = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.updateToken(value) }
                ServerConfig.token = value
                state.tokenSet = value.isNotBlank()
                state.connection.tokenLabel = SettingsState.tokenLabel(value)
                toast(
                    getString(
                        if (value.isBlank()) R.string.settings_token_cleared else R.string.settings_token_updated,
                    ),
                )
            } catch (e: Exception) {
                toast(getString(R.string.settings_token_failed, ErrorText.reason(applicationContext, e)))
            }
        }
    }

    /** 系统信息弹层:旧 `SettingsTabController.showSysInfo()` 的等价数据来源。 */
    private fun loadSysInfo() {
        lifecycleScope.launch {
            try {
                val json = withContext(Dispatchers.IO) { repo.settingsInfo() }
                sysInfoGroups = SettingsLogic.sysInfoGroups(SettingsLogic.sysInfoValues(json))
            } catch (e: Exception) {
                toast(getString(R.string.settings_token_failed, ErrorText.reason(applicationContext, e)))
            }
        }
    }

    /** 服务端传输策略 → 值对象(缺字段按服务端默认 3/3/不限/播放降速)。 */
    private fun serverTransferValues(j: JSONObject) = SettingsLogic.ServerTransferValues(
        maxUploads = j.optInt("maxUploads", 3),
        maxDownloads = j.optInt("maxDownloads", 3),
        uploadLimitKBps = j.optInt("uploadLimitKBps", 0),
        downloadLimitKBps = j.optInt("downloadLimitKBps", 0),
        throttleDuringPlayback = j.optBoolean("throttleDuringPlayback", true),
    ).normalized()

    /** 保存服务端传输策略(双端同一份 config.json)。 */
    private fun saveServerTransfer(v: SettingsLogic.ServerTransferValues) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repo.settingsUpdate(
                        mapOf(
                            "maxUploads" to v.maxUploads,
                            "maxDownloads" to v.maxDownloads,
                            "uploadLimitKBps" to v.uploadLimitKBps,
                            "downloadLimitKBps" to v.downloadLimitKBps,
                            "throttleDuringPlayback" to v.throttleDuringPlayback,
                        ),
                    )
                }
                state.serverTransfer.apply(v)
                Prefs.set(UploadService.PREF_MAX_UPLOADS, v.maxUploads.toString())
                Prefs.set(TransferService.PREF_MAX_DOWNLOADS, v.maxDownloads.toString())
                toast(getString(R.string.settings_transfer_saved))
            } catch (e: Exception) {
                toast(getString(R.string.settings_token_failed, ErrorText.reason(applicationContext, e)))
            }
        }
    }

    private fun doLogout() {
        lifecycleScope.launch {
            SettingsLogic.logout(this@PreferencesActivity, repo)
            toast(getString(R.string.settings_logged_out))
            finish()
        }
    }

    private fun toast(message: String) {
        Snack.show(message)
    }

}

/** 「zh-Hans-CN」→「zh-CN」;空串表示跟随系统(保留旧函数名,行为与 [SettingsLogic.languageKeyFor] 一致)。 */
internal fun normaliseTag(tag: String): String = SettingsLogic.languageKeyFor(tag)
