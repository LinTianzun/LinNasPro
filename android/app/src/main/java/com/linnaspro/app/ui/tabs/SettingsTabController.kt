package com.linnaspro.app.ui.tabs

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.materialswitch.MaterialSwitch
import com.linnaspro.app.UiMotion
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.BiometricGate
import com.linnaspro.app.CollectionsActivity
import com.linnaspro.app.DevicesActivity
import com.linnaspro.app.Discovery
import com.linnaspro.app.LibraryAdminActivity
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.MaintenanceActivity
import com.linnaspro.app.backup.BackupCommandScheduler
import com.linnaspro.app.backup.PhotoBackupScheduler
import com.linnaspro.app.Prefs
import com.linnaspro.app.R
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.domain.SettingsState
import com.linnaspro.app.Sheet
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.ThemeColors
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.settings.SettingsHomeScreen
import com.linnaspro.app.ui.settings.SettingsHomeState
import com.linnaspro.app.UiPrefs
import com.linnaspro.app.VaultActivity
import com.linnaspro.app.WolActivity
import com.linnaspro.app.bindPublicAddressHint
import com.linnaspro.app.publicAddressWarning
import com.linnaspro.app.space.SpaceNotifyConfig
import com.linnaspro.app.space.SpaceNotifyPermission
import com.linnaspro.app.space.SpaceNotifyScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.linnaspro.app.ScreenUi
import com.linnaspro.app.upload.UploadService

/**
 * Phase A3b:设置 Tab 的视图绑定、渲染与交互。
 *
 * 从 MainActivity 原样搬出(行为 1:1),只把跨 Tab 能力改为走 [TabHost]:
 * HTTP 客户端、协程作用域、目录选择器、保险箱移动、传输刷新、只读判定、
 * 存储库/磁盘/服务端版本等共享状态。
 *
 * 本类只负责「设置页」这一段的 UI 逻辑;文件页的共享辅助(目录选择器、
 * 保险箱移动、磁盘摘要)仍由宿主经 [TabHost] 暴露,不在此重复。
 */
class SettingsTabController(
    private val host: TabHost,
) {

    private val activity get() = host.context as android.app.Activity

    private lateinit var swBio: MaterialSwitch
    private lateinit var spaceBadge: TextView

    /** 设置首页(分类卡片 + 关于)由 Compose 渲染,文案随登录/版本状态刷新。 */
    private val homeState = SettingsHomeState()

    /** 绑定设置页视图与交互。替代原 onCreate 里的 setupSettings + setupBackup + setupTheme。 */
    fun bind(root: View) {
        setupSettings()
        setupBackup()
        setupTheme()
    }

    /** 进入设置 Tab 时调用。替代原 setupBottomNav 的 `Tab.Settings -> bindSettings + SpaceNotifyPermission`。 */
    fun onTabSelected() {
        bindSettings()
        SpaceNotifyPermission.requestIfNeeded(activity)
    }

    /** 设置页「对话空间」入口角标:刷新未读数(宿主每 10 秒轮询)。 */
    fun setSpaceUnread(unread: Long) {
        if (!::spaceBadge.isInitialized) return
        val badge = com.linnaspro.app.spaceUnreadBadge(unread)
        spaceBadge.text = badge
        spaceBadge.visibility = if (badge.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun setupSettings() {
        val c = host.context
        activity.findViewById<View>(R.id.btnScan).setOnClickListener { showDiscoveryDialog() }
        activity.findViewById<View>(R.id.btnManual).setOnClickListener { showManualDialog() }
        activity.findViewById<View>(R.id.btnChangeToken).setOnClickListener { showTokenDialog() }
        activity.findViewById<View>(R.id.btnSysInfo).setOnClickListener { showSysInfo() }
        activity.findViewById<View>(R.id.btnDevices).setOnClickListener {
            activity.startActivity(Intent(c, DevicesActivity::class.java))
        }
        activity.findViewById<View>(R.id.btnVault).setOnClickListener {
            activity.startActivity(Intent(c, VaultActivity::class.java))
        }
        activity.findViewById<View>(R.id.btnCollections).setOnClickListener {
            CollectionsActivity.start(c)
        }
        activity.findViewById<View>(R.id.btnSpace).setOnClickListener {
            SpaceActivity.start(c)
        }
        spaceBadge = activity.findViewById(R.id.spaceBadge)
        spaceBadge.background = GradientDrawable().apply {
            cornerRadius = host.dp(12).toFloat()
            setColor(ThemeColors.color(c, R.attr.lDanger))
        }
        setSpaceUnread(0)
        activity.findViewById<View>(R.id.btnTrash).setOnClickListener {
            activity.startActivity(Intent(c, com.linnaspro.app.TrashActivity::class.java))
        }
        activity.findViewById<View>(R.id.btnShares).setOnClickListener {
            activity.startActivity(Intent(c, com.linnaspro.app.SharesActivity::class.java))
        }
        activity.findViewById<View>(R.id.btnLogin).setOnClickListener { launchLogin() }
        activity.findViewById<View>(R.id.btnLogout).setOnClickListener { doLogout() }
        // P2:操作日志页(仅管理员可见)
        activity.findViewById<View>(R.id.btnAudit).setOnClickListener {
            activity.startActivity(Intent(c, com.linnaspro.app.AuditActivity::class.java))
        }
        // v1.7.0:活跃会话 / 用户管理 / 网络唤醒 / 维护与索引 / 存储库管理
        activity.findViewById<View>(R.id.btnSessions).setOnClickListener {
            activity.startActivity(Intent(c, com.linnaspro.app.SessionsActivity::class.java))
        }
        activity.findViewById<View>(R.id.btnUsers).setOnClickListener {
            activity.startActivity(Intent(c, com.linnaspro.app.UserAdminActivity::class.java))
        }
        activity.findViewById<View>(R.id.btnWol).setOnClickListener {
            activity.startActivity(Intent(c, WolActivity::class.java))
        }
        activity.findViewById<View>(R.id.btnMaintenance).setOnClickListener {
            activity.startActivity(Intent(c, MaintenanceActivity::class.java))
        }
        activity.findViewById<View>(R.id.btnLibAdmin).setOnClickListener {
            activity.startActivity(Intent(c, LibraryAdminActivity::class.java))
        }
        // v1.8.0 版本检查 / 更新
        activity.findViewById<View>(R.id.btnVersionCheck).setOnClickListener {
            activity.startActivity(Intent(c, com.linnaspro.app.VersionCheckActivity::class.java))
        }
        // v1.8.5 生物识别总开关:只切开关,不校验硬件——没指纹的设备由 authenticate 的降级路径兜底。
        swBio = activity.findViewById(R.id.swSettingsBio)
        swBio.isChecked = BiometricGate.isEnabled(c)
        swBio.setOnCheckedChangeListener { _, checked ->
            BiometricGate.setEnabled(c, checked)
            host.toast(if (checked) "已开启指纹登录与保险箱解锁" else "已关闭指纹登录与保险箱解锁")
        }
        // 整行可点:点击开关以外的区域也能切换,扩大触控面积。
        activity.findViewById<View>(R.id.rowSettingsBio).setOnClickListener {
            swBio.isChecked = !swBio.isChecked
        }
        // 对话空间通知设置已移到「对话空间 → 管理」里;这里只负责确保已开启时调度生效。
        if (SpaceNotifyConfig.enabled(c)) SpaceNotifyScheduler.schedule(c)

        // 设置页按类别拆二级页:首页只放分类入口,低频项进入各自页面。
        // Phase B③-1:首页「设置项」+「关于」改由 Compose 渲染(ui/settings/SettingsHomeScreen.kt)。
        activity.findViewById<ComposeView>(R.id.settings_home_compose).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme { SettingsHomeScreen(homeState, onCategory = { showSettingsPage(it) }) }
            }
        }
        activity.findViewById<View>(R.id.btnSettingsBack).setOnClickListener { showSettingsPage(0) }
        // 主题切换 recreate 后恢复所在二级页,而不是跳回首页。
        showSettingsPage(UiPrefs.settingsPage(c).coerceIn(0, 4))
    }

    /** 设置页二级页切换(0=首页,1-4=各分类页)。供系统返回手势回首页。 */
    fun showSettingsPage(page: Int) {
        val c = host.context
        val visible = when (page) {
            1 -> setOf(R.id.settingsPageConnection)
            2 -> setOf(R.id.settingsPageContent)
            3 -> setOf(R.id.settingsPageAdmin)
            4 -> setOf(R.id.settingsPageAppearance)
            else -> setOf(R.id.settings_home_compose)
        }
        val ids = listOf(
            R.id.settings_home_compose,
            R.id.settingsPageConnection, R.id.settingsPageContent,
            R.id.settingsPageAdmin, R.id.settingsPageAppearance,
        )
        ids.forEach { id ->
            val v = activity.findViewById<View>(id)
            if (id in visible) {
                v.visibility = View.VISIBLE
                if (!UiMotion.enabled(activity)) {
                    // AND-UX-02:关闭动画时直接显示终态
                    v.alpha = 1f
                    v.translationY = 0f
                } else {
                    v.alpha = 0f
                    v.translationY = host.dp(12).toFloat()
                    v.animate().alpha(1f).translationY(0f).setDuration(200)
                        .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
                }
            } else {
                v.visibility = View.GONE
            }
        }
        UiPrefs.setSettingsPage(c, page)
        activity.findViewById<View>(R.id.btnSettingsBack).visibility =
            if (page == 0) View.GONE else View.VISIBLE
        activity.findViewById<View>(R.id.pageSettings).scrollTo(0, 0)

        // 上传限速:默认关闭 = 不限速;开启后按设置的 KB/s 限速。
        val swLimit = activity.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.swUploadLimit)
        val limitWrap = activity.findViewById<View>(R.id.uploadLimitWrap)
        val etLimit = activity.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etUploadLimit)
        val limitHint = activity.findViewById<TextView>(R.id.uploadLimitHint)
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
        activity.findViewById<View>(R.id.btnSaveUploadLimit).setOnClickListener {
            val kbps = etLimit.text?.toString()?.trim()?.toLongOrNull() ?: 0
            if (kbps !in 1..1_048_576) {
                host.toast("请输入 1–1048576 之间的 KB/s")
                return@setOnClickListener
            }
            Prefs.set(UploadService.PREF_LIMIT_KBPS, kbps.toString())
            Prefs.setBool(UploadService.PREF_LIMIT_ON, true)
            swLimit.isChecked = true
            host.toast("已保存:${kbps} KB/s(正在上传的任务立即生效)")
        }
    }

    private var forcedPwSheet: Sheet? = null

    /**
     * 默认管理员仍使用 admin/admin 时,服务端只放行查询会话 / 退出登录 / 改密。
     * 这里弹出强制改密弹层;成功后解除标记并重新加载主流程。返回是否可以继续。
     */
    fun ensureDefaultPasswordChanged(): Boolean {
        if (!ServerConfig.mustChangePassword) return true
        if (forcedPwSheet?.isShowing() == true) return false
        val c = host.context
        val sheet = Sheet(c, "必须修改默认密码", "当前账号仍在使用默认密码，修改后才能继续使用")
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
            host.launch {
                try {
                    withContext(Dispatchers.IO) { host.client.changeMyPassword(old, nw) }
                    sheet.dismiss()
                    host.toast("密码已修改")
                    reconnect()
                } catch (e: Exception) {
                    host.toast("修改失败: ${e.message}")
                }
            }
        }
        sheet.tonal("退出登录") {
            sheet.dismiss()
            doLogout()
        }
        sheet.onDismiss { if (forcedPwSheet === sheet) forcedPwSheet = null }
        forcedPwSheet = sheet
        sheet.show()
        return false
    }

    private fun doLogout() {
        val c = host.context
        host.launch {
            try { withContext(Dispatchers.IO) { host.client.logout() } } catch (_: Exception) { }
            // 退出登录等于「重新开始」:保险箱会话与自动保存的保险箱密码一并清掉,
            // 否则下一个登录到同一台服务器的人可以直接进保险箱。
            val base = ServerConfig.baseUrl
            com.linnaspro.app.VaultSession.lock()
            if (base.isNotBlank()) {
                BiometricGate.clearSecret(c, "bio_vault_pw|${base.trimEnd('/')}")
            }
            ServerConfig.clearSession()
            SpaceNotifyConfig.reset(c)
            bindSettings()
            host.toast("已退出登录")
        }
    }

    private fun launchLogin() {
        (host.context as android.app.Activity).startActivity(
            Intent(host.context, com.linnaspro.app.LoginActivity::class.java),
        )
    }

    /** 默认密码改完后重新加载主流程(由宿主实现:connectAndLoad)。 */
    private fun reconnect() {
        // 宿主持有连接流程;通过 onReconnect 回调触发,避免把连接状态机耦合进设置页。
        onReconnect?.invoke()
    }

    /** 默认密码修改成功后的重新连接回调(宿主注入 connectAndLoad)。 */
    var onReconnect: (() -> Unit)? = null

    private fun showTokenDialog() {
        val sheet = Sheet(host.context, "修改访问口令", "至少 4 位;两项都留空 = 取消口令")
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
        host.launch {
            try {
                withContext(Dispatchers.IO) { host.client.updateToken(a) }
                ServerConfig.token = a
                sheet.dismiss()
                bindSettings()
                host.toast(if (a.isEmpty()) "已取消口令" else "口令已更新")
            } catch (e: Exception) { host.toast("失败: ${e.message}") }
        }
    }

    private fun showSysInfo() {
        host.launch {
            try {
                val o = withContext(Dispatchers.IO) { host.client.settingsInfo() }
                val idx = o.optJSONObject("index")
                val sheet = Sheet(host.context, "系统信息", "服务端运行状态")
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
            } catch (e: Exception) { host.toast("读取失败: ${e.message}") }
        }
    }

    /** 绑定设置页服务端信息(登录状态 / 版本 / 地址 / 权限)。 */
    fun bindSettings() {
        val c = host.context
        // Phase A2d:文案与可见性判定走 SettingsState(纯 Kotlin,可 JVM 单测),视图层只负责写 TextView。
        val appVer = try {
            c.packageManager.getPackageInfo(c.packageName, 0).versionName
        } catch (_: Exception) { null }
        val v = SettingsState.view(
            serverName = Prefs.serverNameFor(ServerConfig.baseUrl),
            host = ServerConfig.host(),
            token = ServerConfig.token,
            serverVersion = host.serverVersion,
            appVersion = appVer,
            sessionUser = ServerConfig.sessionUser,
            role = ServerConfig.sessionRole,
            multiUser = ServerConfig.multiUser,
        )
        c.findView<TextView>(R.id.setServer).text = v.serverTitle
        c.findView<TextView>(R.id.setServerAddr).text = v.serverSubtitle
        c.findView<TextView>(R.id.setServerAddr).visibility =
            if (v.serverSubtitle.isBlank()) View.GONE else View.VISIBLE
        c.findView<TextView>(R.id.setToken).text = v.tokenLabel
        homeState.serverVersionLabel = v.serverVersionLabel
        homeState.appVersionLabel = v.appVersionLabel
        val lb = c.findView<View>(R.id.btnLogin)
        val lo = c.findView<View>(R.id.btnLogout)
        lb.visibility = if (v.loggedIn) View.GONE else View.VISIBLE
        lo.visibility = if (v.loggedIn) View.VISIBLE else View.GONE
        c.findView<TextView>(R.id.setLoginUser).text = v.loginUserLabel
        // P2:操作日志仅管理员可见;v1.7.0:用户管理 / 维护与索引 / 存储库管理 同样仅管理员可见
        val adminVisible = if (v.canAdmin) View.VISIBLE else View.GONE
        c.findView<View>(R.id.btnAudit).visibility = adminVisible
        c.findView<View>(R.id.btnUsers).visibility = adminVisible
        c.findView<View>(R.id.btnMaintenance).visibility = adminVisible
        c.findView<View>(R.id.btnLibAdmin).visibility = adminVisible
    }

    // ---------- 发现 / 手动连接 ----------

    fun showDiscoveryDialog() {
        val c = host.context
        val sheet = Sheet(c, "发现服务器", "自动搜索同一 WiFi 下的电脑")
        val status = ScreenUi.note(c, "正在自动搜索(广播 + mDNS + 网段扫描)…")
        val list = sheet.customArea()
        list.addView(status)
        sheet.tonal("手动输入") { sheet.dismiss(); showManualDialog() }
        sheet.tonal("扫码配对") { sheet.dismiss(); startQrScan() }
        sheet.show()

        val shown = HashSet<String>()
        host.launch {
            val servers = Discovery.discover { s ->
                (host.context as android.app.Activity).runOnUiThread {
                    if (!shown.add("${s.ip}:${s.port}")) return@runOnUiThread
                    status.text = "找到 ${shown.size} 台服务器,点一下连接"
                    val row = (host.context as android.app.Activity).layoutInflater.inflate(
                        com.linnaspro.app.R.layout.item_server, list, false,
                    )
                    row.findViewById<TextView>(com.linnaspro.app.R.id.srvName).text = s.name + " · " + s.ip
                    row.findViewById<TextView>(com.linnaspro.app.R.id.srvMeta).text =
                        (if (s.version.isNotBlank()) "v${s.version}  ·  " else "") + "点击连接"
                    row.setOnClickListener {
                        if (s.name.isNotBlank()) Prefs.setServerName(s.baseUrl, s.name)
                        ServerConfig.baseUrl = s.baseUrl
                        sheet.dismiss()
                        onConnect?.invoke()
                    }
                    list.addView(row)
                }
            }
            if (servers.isEmpty()) {
                (host.context as android.app.Activity).runOnUiThread {
                    status.text = "没找到服务器。确认电脑端已启动、手机连的是同一个 WiFi;也可点「扫码配对」扫电脑上的二维码。"
                }
            }
        }
    }

    /** 发现服务器后选中并连接(宿主注入 connectAndLoad)。 */
    var onConnect: (() -> Unit)? = null

    private fun startQrScan() {
        val opts = com.journeyapps.barcodescanner.ScanOptions().apply {
            setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
            setPrompt("对准电脑 LinNasPro 配对页上的二维码")
            setBeepEnabled(false)
            setOrientationLocked(true)
        }
        try {
            scanLauncher?.launch(opts)
        } catch (e: Exception) {
            host.toast("无法打开相机:${e.message}")
        }
    }

    /** 扫码启动器(宿主注入,来自 MainActivity 的 registerForActivityResult)。 */
    var scanLauncher: androidx.activity.result.ActivityResultLauncher<com.journeyapps.barcodescanner.ScanOptions>? = null

    private fun showManualDialog() {
        val c = host.context
        val sheet = Sheet(c, "手动连接", "输入电脑上 LinNasPro 服务的地址")
        sheet.input("http://192.168.x.x:52780", ServerConfig.baseUrl.ifBlank { "http://" })
        sheet.input(
            "口令(没有可留空)", ServerConfig.token,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val warn = publicAddressWarning(c)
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
            onConnect?.invoke()
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    // ---------- 备份 ----------

    private fun setupBackup() {
        val c = host.context
        val swBackup = c.findView<com.google.android.material.materialswitch.MaterialSwitch>(R.id.swBackup)
        val swWifi = c.findView<com.google.android.material.materialswitch.MaterialSwitch>(R.id.swWifi)
        val etBackupDir = c.findView<com.google.android.material.textfield.TextInputEditText>(R.id.etBackupDir)
        val backupStatus = c.findView<TextView>(R.id.backupStatus)
        swBackup.isChecked = BackupConfig.enabled(c)
        swWifi.isChecked = BackupConfig.wifiOnly(c)
        etBackupDir.setText(BackupConfig.targetDir(c))
        updateBackupStatus()
        // 从服务端恢复备份目录/指纹:即使本地数据被清(重装、换机),目录也不会退回默认值。
        host.launch {
            val p = withContext(Dispatchers.IO) { runCatching { host.client.backupPrefs() }.getOrNull() } ?: return@launch
            if (p.dir.isNotBlank()) {
                val d = BackupConfig.normalizeDir(p.dir)
                BackupConfig.setTargetDir(c, d)
                etBackupDir.setText(d)
            }
            if (p.keys.isNotEmpty()) BackupConfig.mergeUploaded(c, p.keys)
            if (p.lastTs > BackupConfig.lastTs(c)) {
                BackupConfig.setLastTs(c, p.lastTs)
            }
            updateBackupStatus()
        }
        // 备份目标目录:可直接在媒体库里选文件夹(也仍可手输)
        c.findView<View>(R.id.btnBackupDir).setOnClickListener {
            host.showDirPicker { dir -> etBackupDir.setText(dir) }
        }
        val setDownloadDir = c.findView<TextView>(R.id.setDownloadDir)
        setDownloadDir.text = UiPrefs.downloadTreeName(c).ifBlank { "下载目录" }
        c.findView<View>(R.id.btnDownloadDir).setOnClickListener { host.showDownloadDirDialog() }
        c.findView<View>(R.id.btnSaveBackup).setOnClickListener { saveBackup(swBackup.isChecked) }
        c.findView<View>(R.id.btnBackupNow).setOnClickListener {
            swBackup.isChecked = true
            saveBackup(true)
            ensureMediaPermission()
            PhotoBackupScheduler.runNow(c)
            host.toast("已加入备份任务,后台执行")
        }
        if (BackupConfig.enabled(c)) {
            PhotoBackupScheduler.schedule(c)
            BackupCommandScheduler.schedule(c)
        }
    }

    private fun saveBackup(enable: Boolean) {
        val c = host.context
        val etBackupDir = c.findView<com.google.android.material.textfield.TextInputEditText>(R.id.etBackupDir)
        val swWifi = c.findView<com.google.android.material.materialswitch.MaterialSwitch>(R.id.swWifi)
        val dir = BackupConfig.normalizeDir(
            etBackupDir.text?.toString()?.trim().orEmpty().ifBlank { "/lib1/手机备份" },
        )
        etBackupDir.setText(dir)
        BackupConfig.setTargetDir(c, dir)
        BackupConfig.setWifiOnly(c, swWifi.isChecked)
        BackupConfig.setEnabled(c, enable)
        host.launch {
            withContext(Dispatchers.IO) {
                runCatching { host.client.backupSave(dir = dir) }
                // 开关/目录变化也上报一次状态,Web 设备页能立刻看到「已关闭 / 新目录」。
                runCatching {
                    host.client.backupReport(
                        enabled = enable,
                        wifiOnly = BackupConfig.wifiOnly(c),
                        dir = dir,
                        result = BackupConfig.lastResult(c),
                        keys = BackupConfig.uploadedKeyCount(c),
                        lastTs = BackupConfig.lastTs(c),
                    )
                }
            }
        }
        if (enable) {
            ensureMediaPermission()
            PhotoBackupScheduler.schedule(c)
            BackupCommandScheduler.schedule(c)
            host.toast("已开启自动备份 → $dir")
        } else {
            PhotoBackupScheduler.cancel(c)
            BackupCommandScheduler.cancel(c)
            host.toast("已关闭自动备份")
        }
        updateBackupStatus()
    }

    fun updateBackupStatus() {
        val c = host.context
        val backupStatus = c.findView<TextView>(R.id.backupStatus)
        backupStatus.text = "上次 ${BackupConfig.lastResult(c)}  ·  累计 ${BackupConfig.uploadedCount(c)} 张  详情 ›"
        backupStatus.setOnClickListener { showBackupRecords() }
    }

    /** v1.8.0:展示已备份文件清单,回答「备份了哪些 / 会不会重复」;v1.8.48 起附带多设备状态。 */
    private fun showBackupRecords() {
        val c = host.context
        val names = BackupConfig.uploadedNames(c)
        host.launch {
            val devices = withContext(Dispatchers.IO) {
                runCatching { host.client.backupDevices() }.getOrDefault(emptyList())
            }
            renderBackupRecords(c, names, devices)
        }
    }

    private fun renderBackupRecords(
        c: android.content.Context,
        names: List<String>,
        devices: List<LinNasProClient.BackupDevice>,
    ) {
        if (names.isEmpty() && devices.isEmpty()) {
            host.toast("还没有已备份记录")
            return
        }
        val shown = names.takeLast(50).reversed()
        val sheet = Sheet(c, "已备份文件", if (names.isEmpty()) "本机暂无记录" else "共 ${names.size} 个")
        if (devices.isNotEmpty()) {
            sheet.text("多设备备份(此账号)")
            val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
            devices.forEach { d ->
                val state = if (d.enabled) "已开启" else "已关闭"
                val whenText = if (d.ranAt > 0) fmt.format(java.util.Date(d.ranAt * 1000)) else "尚未运行"
                sheet.text("· ${d.name.ifBlank { d.id.take(8) }} · $state · $whenText")
                if (d.result.isNotBlank()) sheet.text("  ${d.result}")
            }
        }
        if (names.isNotEmpty()) {
            sheet.text("已记录 ${names.size} 个已备份文件(按名称去重)。\n重复的同名同大小文件不会再次上传;更换备份目录会重置记录。")
            if (names.size > shown.size) sheet.text("仅显示最近 ${shown.size} 个:")
            shown.forEach { n -> sheet.text("· $n") }
            sheet.danger("清空记录") {
                sheet.dismiss()
                BackupConfig.clearUploaded(c)
                host.launch {
                    withContext(Dispatchers.IO) { runCatching { host.client.backupSave(clearKeys = true) } }
                }
                updateBackupStatus()
                host.toast("已清空备份记录")
            }
        }
        sheet.tonal("关闭") { sheet.dismiss() }
        sheet.show()
    }

    private fun ensureMediaPermission() {
        val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(
            android.Manifest.permission.READ_MEDIA_IMAGES,
            android.Manifest.permission.READ_MEDIA_VIDEO,
        ) else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        permLauncher?.launch(perms)
    }

    /** 权限启动器(宿主注入)。 */
    var permLauncher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null

    // ---------- 主题 ----------

    /** 主题色块:10 套配色(5 深 + 5 浅),每行内部可左右滑动,选中项描边加粗。 */
    private fun setupTheme() {
        val c = host.context
        val grid = c.findView<LinearLayout>(R.id.themeGrid)
        grid.removeAllViews()
        val cur = ThemeStore.index(c)
        val all = ThemeStore.all
        val cellW = host.dp(84)
        var start = 0
        while (start < all.size) {
            val rowL = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(host.dp(2), if (start > 0) host.dp(10) else 0, host.dp(2), 0)
            }
            val rowEnd = minOf(start + 5, all.size)
            for (k in start until rowEnd) {
                rowL.addView(
                    themeCell(k, all[k], k == cur),
                    LinearLayout.LayoutParams(cellW, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
            val hsv = HorizontalScrollView(c).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(rowL, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ))
            }
            grid.addView(
                hsv,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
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

    @android.annotation.SuppressLint("UseCompatLoadingForDrawables")
    private fun themeCell(index: Int, t: ThemeStore.T, selected: Boolean): View {
        val c = host.context
        val ripple = (host.context as android.app.Activity).theme
            .obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let {
                val d = it.getDrawable(0); it.recycle(); d
            }
        val cell = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            isSelected = selected
            clipChildren = false
            clipToPadding = false
            contentDescription = if (selected) "主题：${t.label}，已选择" else "主题：${t.label}"
            setPadding(host.dp(4), host.dp(6), host.dp(4), host.dp(6))
            background = ripple
        }
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = host.dp(14).toFloat()
            setColor(ContextCompat.getColor(c, t.swatch))
            setStroke(
                host.dp(if (selected) 2 else 1),
                if (selected) ThemeColors.primary(c) else ThemeColors.outline(c),
            )
        }
        val accent = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = host.dp(14).toFloat()
            setColor(ContextCompat.getColor(c, t.primary))
        }
        val swatch = View(c).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = android.graphics.drawable.LayerDrawable(arrayOf(base, accent)).apply {
                setLayerInset(1, host.dp(10), host.dp(28), host.dp(10), host.dp(8))
            }
        }
        val swatchWrap = FrameLayout(c).apply {
            clipChildren = false
            clipToPadding = false
            addView(swatch, FrameLayout.LayoutParams(host.dp(72), host.dp(46)))
            if (selected) {
                val badge = FrameLayout(c).apply {
                    background = ContextCompat.getDrawable(c, R.drawable.bg_theme_check)
                    val icon = ImageView(c).apply {
                        setImageResource(R.drawable.ic_sheet_check)
                        imageTintList = android.content.res.ColorStateList.valueOf(
                            ContextCompat.getColor(c, android.R.color.white),
                        )
                    }
                    addView(icon, FrameLayout.LayoutParams(host.dp(14), host.dp(14)).apply {
                        gravity = Gravity.CENTER
                    })
                }
                addView(badge, FrameLayout.LayoutParams(host.dp(20), host.dp(20)).apply {
                    gravity = Gravity.TOP or Gravity.END
                    topMargin = host.dp(-4)
                    rightMargin = host.dp(-4)
                })
            }
        }
        cell.addView(swatchWrap, LinearLayout.LayoutParams(host.dp(72), host.dp(46)))
        cell.addView(TextView(c).apply {
            text = t.label
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, host.dp(6), 0, 0)
            setTextColor(if (selected) ThemeColors.primary(c) else ThemeColors.textDim(c))
        })
        cell.setOnClickListener {
            if (index != ThemeStore.index(c)) {
                ThemeStore.setIndex(c, index)
                (host.context as android.app.Activity).recreate()
            }
        }
        return cell
    }

    /** 逐级浏览电脑目录,选中后回调完整路径。 */
    fun showPcDirPicker(onPick: (String) -> Unit) {
        val c = host.context
        var current = ""
        val sheet = Sheet(c, "浏览电脑目录", "逐级进入目标目录")
        val list = sheet.customArea()
        fun render() {
            list.removeAllViews()
            list.addView(TextView(c).apply {
                text = "当前: " + current.ifEmpty { "电脑(选择磁盘)" }
                setTextColor(ThemeColors.textDim(c)); textSize = 12f
                setPadding(host.dp(4), 0, host.dp(4), host.dp(8))
            })
            val path = current
            fun addRow(label: String, target: String) {
                list.addView(ScreenUi.row(c, R.drawable.ic_folder, label, onClick = {
                    current = target
                    render()
                }))
            }
            if (path.isNotEmpty()) {
                val parent = if (path.count { it == '\\' } <= 1) "" else path.substringBeforeLast('\\')
                addRow(".. 返回上一级", parent)
            }
            host.launch {
                val o = try { withContext(Dispatchers.IO) { host.client.fsDirs(path) } } catch (e: Exception) {
                    host.toast("读取失败: ${e.message}"); return@launch
                }
                if (!sheet.isShowing() || current != path) return@launch
                if (path.isEmpty()) {
                    val drives = o.optJSONArray("drives")
                    if (drives != null) for (i in 0 until drives.length()) {
                        val el = drives.opt(i)
                        if (el is org.json.JSONObject) {
                            val letter = el.optString("letter").ifBlank { el.optString("name") }
                            val free = el.optLong("freeMB", 0L)
                            addRow(
                                "磁盘 " + letter.trimEnd('\\') + if (free > 0) " · 剩余 " + fmtGB(free) else "",
                                letter,
                            )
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
            if (current.isEmpty()) host.toast("先进入一个目录") else { sheet.dismiss(); onPick(current) }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
        render()
    }

}

/** 磁盘剩余空间友好显示:MB → TB/GB。 */
fun fmtGB(mb: Long): String {
    if (mb <= 0) return "0 GB"
    val tb = mb / 1024.0 / 1024.0
    return if (tb >= 1) String.format("%.1f TB", tb) else String.format("%.0f GB", mb / 1024.0)
}

/** 便捷:在 Activity 上 findViewById,避免 controller 里到处强转。 */
private fun <T : View> android.content.Context.findView(id: Int): T = (this as android.app.Activity).findViewById(id)
