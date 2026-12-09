// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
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
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.vault.OrderedVaultItem
import com.linnaspro.app.ui.vault.VaultItem
import com.linnaspro.app.ui.vault.VaultScreen
import com.linnaspro.app.ui.vault.VaultSeriesItem
import com.linnaspro.app.ui.vault.VaultUiState
import kotlinx.coroutines.withContext
import java.io.File

/** 保险箱:密码解锁后浏览/上传/播放/删除(AES 加密目录在服务端)。 */
class VaultActivity : AppCompatActivity() {

    internal val client = LinNasProClient()
    internal var vt: String? = null

    internal var vaultPath: String = ""   // 当前所在子目录(相对保险箱根,""=根)
    /** 本次进入页面是否用的是进程内保留的会话 token(服务端拒绝时用于退回解锁)。 */
    private var resumedFromSession = false
    /** 需要 token 但当前锁定时暂存的动作:静默解锁/手动解锁成功后继续执行。 */
    private var pendingTokenAction: ((String) -> Unit)? = null
    /** 多选中的保险箱相对路径(长按进入多选)。 */
    internal val vaultSelected = linkedSetOf<String>()
    /** 页面展示状态(B②:视图改由 Compose 渲染,见 ui/vault/VaultScreen.kt)。 */
    internal val ui = VaultUiState()
    /** rel → 服务端条目:列表行回调里需要原始 VaultEntry 才能走打开 / 菜单。 */
    internal val vaultEntries = mutableMapOf<String, VaultEntry>()

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val token = vt ?: return@registerForActivityResult
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            try {
                for ((i, uri) in uris.withIndex()) {
                    val name = queryName(uri) ?: "vault_${System.currentTimeMillis()}"
                    val size = querySize(uri)
                    showProgress(getString(R.string.vault_upload_progress, i + 1, uris.size, name), 0, size)
                    withContext(Dispatchers.IO) {
                        client.vaultUpload(
                            token, name,
                            { contentResolver.openInputStream(uri)!! }, size, vaultPath,
                        ) { sent -> showProgress(getString(R.string.vault_upload_progress, i + 1, uris.size, name), sent, size) }
                    }
                }
                toast(getString(R.string.vault_uploaded_count, uris.size))
            } catch (e: Exception) {
                toast(getString(R.string.vault_upload_failed, e.message ?: ""))
            } finally {
                hideProgress()
                loadList()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        // 评审 P1/P2:保险箱内容禁止截屏 / 录屏(FLAG_SECURE 也会挡住最近任务预览)。
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
        )
        Prefs.init(applicationContext)
        setContent {
            LinNasTheme {
                VaultScreen(
                    ui = ui,
                    onBack = { vaultBack() },
                    onLock = { lockNow() },
                    onUnlock = { promptUnlock() },
                    onFavorites = { if (vt == null) toast(getString(R.string.vault_please_unlock)) else showVaultFavorites() },
                    onCreateFolder = { if (vt == null) toast(getString(R.string.vault_please_unlock)) else showMkdir() },
                    onChangePassword = { if (vt == null) toast(getString(R.string.vault_please_unlock)) else showChangePassword() },
                    onUpload = { withVaultToken { pickFile.launch(arrayOf("*/*")) } },
                    onImport = { withVaultToken { pickLibraryFiles { vps -> importPaths(vps) } } },
                    onExport = {
                        toast(getString(R.string.vault_batch_hint))
                    },
                    onOpen = { item ->
                        if (item.up) {
                            vaultPath = if (vaultPath.contains('/')) vaultPath.substringBeforeLast('/') else ""
                            loadList()
                        } else {
                            val e = vaultEntries[item.rel]
                            if (e != null) {
                                when {
                                    vaultSelected.isNotEmpty() -> toggleVaultSelection(item.rel)
                                    e.isDir -> {
                                        lifecycleScope.launch {
                                            FavoritesStore.touchRecent(
                                                this@VaultActivity,
                                                FavoritesStore.Ref(item.rel, e.name, true),
                                                vault = true,
                                            )
                                        }
                                        vaultPath = item.rel
                                        loadList()
                                    }
                                    else -> openEntry(e, item.rel)
                                }
                            }
                        }
                    },
                    onMore = { item -> vaultEntries[item.rel]?.let { e -> showEntryMenu(e, item.rel) } },
                    onToggle = { item -> if (!item.up) toggleVaultSelection(item.rel) },
                    onCancelSelection = { exitVaultSelection() },
                    onBatchActions = { showBatchActions() },
                    path = vaultPath,
                    onNavigatePath = { target ->
                        if (target != vaultPath) {
                            vaultPath = target
                            loadList()
                        }
                    },
                    onOpenSeries = { toggleSeriesView() },
                    onCreateSeries = { promptCreateSeries() },
                    onSeriesOpen = { s -> openSeries(s) },
                    onSeriesMore = { s -> showSeriesMenu(s) },
                    onSeriesEntryOpen = { o -> openSeriesEntry(o) },
                    onSeriesEntryLongPress = { o -> o.item.rel.takeIf { it != ".." }?.let { toggleVaultSelection(it) } },
                    onSeriesEntryMore = { o -> showSeriesEntryMenu(o) },
                    onSeriesDrillTo = { d -> seriesDrillTo(d) },
                )
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = vaultBack()
        })
        // 进程被系统杀掉后从最近任务回来:回到上次所在的子目录(解锁后 loadList 直接用 vaultPath)。
        vaultPath = savedInstanceState?.getString(STATE_VAULT_PATH) ?: ""
        enter()
    }

    /**
     * 返回:在子目录里先退一层,已在根目录时直接退出页面。
     * 退出不再锁定保险箱——解锁状态跟进程会话走,只有退出 App / 重新登录才需重新验证;
     * 想立刻锁上,用顶栏的锁定按钮。
     */
    private fun vaultBack() {
        when {
            ui.seriesMode == 2 -> if (ui.seriesDrill.isNotBlank()) seriesDrillUp() else goSeriesList()
            ui.seriesMode == 1 -> goVaultRoot()
            vaultPath.isNotEmpty() -> {
                vaultPath = if (vaultPath.contains('/')) vaultPath.substringBeforeLast('/') else ""
                loadList()
            }
            // 根目录直接退出:不锁屏。保险箱的解锁状态跟着「这次登录的进程会话」走,
            // 只有退出 App / 重新登录才需要再验证;lockNow() 现在是顶栏的显式「锁定」按钮。
            else -> finish()
        }
    }

    // 评审 P2 曾加过「退到后台就自锁」,按用户 2026-12-08 反馈撤掉:
    // 解锁一次后在本进程内一直有效,不因切到后台/锁屏失效。
    // 重新验证的时机收敛为:手动「锁定」按钮(lockNow)、修改密码、退出登录(SettingsLogic.logout)、
    // App 升级(LinNasApp 版本号变化)或进程被系统杀掉——这些都是进程会话结束的时刻。

    override fun onResume() {
        super.onResume()
        // 设置里已关闭生物识别时,顺手清掉已保存的保险箱密码——
        // 关掉开关后残留的凭据不该继续留在磁盘上;正常退出/返回不动它。
        if (!BiometricGate.isEnabled(this)) {
            BiometricGate.clearSecret(this, vaultPwKey())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // 只记路径,不记密码:解锁状态跟着进程会话走(见 P2RegressionTest 的口径)。
        outState.putString(STATE_VAULT_PATH, vaultPath)
    }

    private fun showLocked() {
        ui.unlocked = false
        ui.hint = ""
        // 锁上后系列视图一并收起:重新解锁回保险箱目录,而不是停在上次的系列里。
        ui.seriesMode = 0
        ui.seriesList = emptyList()
        ui.seriesItems = emptyList()
    }

    private fun showUnlocked() {
        ui.unlocked = true
    }

    // ---- v1.8.0 指纹快速解锁实现见文件末尾「生物识别快速解锁」小节 ----

    private fun enter() {
        lifecycleScope.launch {
            val st = try { withContext(Dispatchers.IO) { client.vaultStatus() } } catch (e: Exception) {
                toast(getString(R.string.vault_connect_failed, e.message ?: "")); finish(); return@launch
            }
            val exists = st.optBoolean("exists")
            if (!exists) { promptSetup(); return@launch }
            // 进程内已解锁(没有登出 / 没有升级 / 进程还活着)就直接恢复,不再重复要密码。
            if (VaultSession.isUnlocked() && !VaultSession.token().isNullOrBlank()) {
                resumeFromSession()
            } else {
                promptUnlock()
            }
        }
    }

    /** 用进程内会话 token 直接进入已解锁状态(服务端 token 失效时 loadList 会退回解锁)。 */
    private fun resumeFromSession() {
        vt = VaultSession.token()
        resumedFromSession = true
        showUnlocked()
        loadList()
    }

    private val sheets = SheetHost(this)

    /** 系列代码在同包的 `VaultSeriesLogic.kt` 里需要弹同一层弹层宿主,这里只读地透出。 */
    internal fun seriesSheetHost(): SheetHost = sheets

    private fun promptSetup() {
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.vault_create_title),
                    subtitle = getString(R.string.vault_create_hint),
                    fields = listOf(
                        FormField(getString(R.string.label_password), password = true),
                        FormField(getString(R.string.label_password_again), password = true),
                    ),
                    validate = { values, _ ->
                        if (values[0].length < 4 || values[0] != values[1]) {
                            getString(R.string.vault_password_mismatch)
                        } else {
                            null
                        }
                    },
                    actions = listOf(
                        FormAction(getString(R.string.action_create), FormActionStyle.Primary) { values, _ ->
                            val a = values[0]
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) { client.vaultSetup(a) }
                                } catch (e: Exception) {
                                    toast(getString(R.string.vault_create_failed, e.message ?: ""))
                                    return@launch
                                }
                                // 创建成功后直接用刚设置的密码换 token 进入已解锁状态,
                                // 不再「创建完又让用户输一次刚设置的密码」。
                                sheets.dismiss()
                                val tok = try { withContext(Dispatchers.IO) { client.vaultUnlock(a) } } catch (_: Exception) { "" }
                                if (tok.isNotBlank()) {
                                    vt = tok
                                    VaultSession.unlock(this@VaultActivity, tok)
                                    ui.hint = getString(R.string.vault_unlocked_hint)
                                    showUnlocked()
                                    loadList()
                                    toast(getString(R.string.vault_created))
                                } else {
                                    // 极端情况(换 token 网络失败):保险箱已创建,退回手动解锁流程。
                                    toast(getString(R.string.vault_created_unlock))
                                    promptUnlock()
                                }
                            }
                        },
                        FormAction(getString(R.string.action_cancel)) { _, _ ->
                            sheets.dismiss()
                            finish()
                        },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /**
     * 保险箱操作(导入 / 上传)不因「当前是否解锁」被挡住:
     * 已解锁直接用;有保存的密码就静默解锁;都没有才弹密码框,成功后继续原动作。
     */
    private fun withVaultToken(action: (String) -> Unit) {
        val cur = vt
        if (!cur.isNullOrBlank()) { action(cur); return }
        val saved = BiometricGate.loadSecret(this, vaultPwKey())
        if (saved.isNullOrBlank()) {
            pendingTokenAction = action
            promptUnlock()
            return
        }
        lifecycleScope.launch {
            val tok = try {
                withContext(Dispatchers.IO) { client.vaultUnlock(saved) }
            } catch (_: Exception) { "" }
            if (tok.isNotBlank()) {
                vt = tok
                VaultSession.unlock(this@VaultActivity, tok)
                showUnlocked()
                loadList()
                action(tok)
            } else {
                pendingTokenAction = action
                promptUnlock()
            }
        }
    }

    /** 解锁入口:设置里开着生物识别就优先自动弹指纹;首次还没有已保存密码时自动回退到密码输入。 */
    private fun promptUnlock() {
        showLocked()
        if (bioAvailable()) {
            bioUnlockThenFallBack()
        } else {
            showPasswordSheet()
        }
    }

    /** 生物识别既要在设置里开启,也要设备真能用;两者缺一都走密码。 */
    private fun bioAvailable(): Boolean =
        BiometricGate.isEnabled(this) && BiometricGate.canUse(this)

    /** 指纹解锁的前提:开关开启 + 设备可用 + 已自动保存过密码。 */
    private fun bioUnlockAvailable(): Boolean =
        bioAvailable() && BiometricGate.hasSecret(this, vaultPwKey())

    /** 密码解锁 Sheet:生物识别可用时额外给一行「用指纹解锁」,方便取消/失败后重试。 */
    private fun showPasswordSheet(error: String? = null) {
        val bio = bioUnlockAvailable()
        val actions = mutableListOf<FormAction>()
        if (bio) {
            actions += FormAction(
                getString(R.string.vault_bio_unlock),
                FormActionStyle.Tonal,
                R.drawable.ic_login_fingerprint,
            ) { _, _ ->
                sheets.dismiss()
                bioUnlockThenFallBack()
            }
        }
        actions += FormAction(getString(R.string.action_unlock), FormActionStyle.Primary) { values, _ ->
            unlockWithPassword(values[0], viaBio = false, close = { sheets.dismiss() }) { msg ->
                // 密码不对:重开弹层并带上错误提示(旧实现是把错误挂在输入框上)
                toast(msg)
                showPasswordSheet(msg)
            }
        }
        actions += FormAction(getString(R.string.action_cancel)) { _, _ ->
            sheets.dismiss()
            finish()
        }
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.vault_unlock_title),
                    subtitle = if (bio) {
                        getString(R.string.vault_unlock_hint) + " · " + getString(R.string.vault_bio_unlock_hint)
                    } else {
                        getString(R.string.vault_unlock_hint)
                    },
                    fields = listOf(FormField(getString(R.string.vault_password_label), password = true)),
                    actions = actions,
                    errorText = error,
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 用密码换 token 并进入已解锁状态;成功后记录 5 分钟免密窗口。 */
    private fun unlockWithPassword(
        pw: String,
        viaBio: Boolean,
        close: (() -> Unit)? = null,
        onError: (String) -> Unit,
    ) {
        lifecycleScope.launch {
            try {
                val tok = withContext(Dispatchers.IO) { client.vaultUnlock(pw) }
                if (tok.isBlank()) { onError(getString(R.string.vault_wrong_password)); return@launch }
                vt = tok
                // 只要设置里开着生物识别就自动保存密码,下次进保险箱直接弹指纹,
                // 用户不必再勾选任何开关;保存失败只影响指纹入口,不影响本次解锁。
                if (bioAvailable() &&
                    !BiometricGate.saveSecret(this@VaultActivity, vaultPwKey(), pw)
                ) {
                    Log.w(TAG, "自动保存指纹解锁密码失败,下次进入仍需输入密码")
                }
                VaultSession.unlock(this@VaultActivity, tok)
                // 解锁成功后自动关闭密码输入弹层,避免停留在已解锁页面上。
                close?.invoke()
                ui.hint = getString(if (viaBio) R.string.vault_unlocked_bio_hint else R.string.vault_unlocked_hint)
                showUnlocked()
                loadList()
                pendingTokenAction?.let { act ->
                    pendingTokenAction = null
                    act(tok)
                }
            } catch (e: Exception) {
                onError(getString(if (viaBio) R.string.vault_bio_unlock_failed else R.string.vault_unlock_failed, e.message ?: ""))
            }
        }
    }

    /**
     * 指纹验证成功后用已保存的密码解锁;验证框被关掉(取消/超时/锁定)才回退到密码 Sheet。
     * 单次识别失败不会关闭系统弹窗,用户可在弹窗内重试,此时不弹密码 Sheet 打断。
     */
    private fun bioUnlockThenFallBack() {
        val saved = BiometricGate.loadSecret(this, vaultPwKey())
        if (saved.isNullOrBlank()) { showPasswordSheet(); return }
        BiometricGate.authenticate(
            this, getString(R.string.vault_bio_title), getString(R.string.vault_bio_hint),
            onSuccess = {
                unlockWithPassword(saved, viaBio = true) { msg -> toast(msg) }
            },
            onFail = { msg ->
                if (msg == BiometricGate.MSG_RETRY) toast(msg) else showPasswordSheet()
            },
        )
    }

    private fun lockNow() {
        val token = vt ?: return
        // 评审 P1:锁定前必须先掐掉本页所有在飞的保险箱任务(下载 / 导入 / 导出 / 批量)。
        // 它们的闭包里已经捕获了 vt,不取消就会在「已锁定」之后继续解密、继续往磁盘写明文。
        lifecycleScope.coroutineContext.cancelChildren()
        vt = null
        vaultPath = ""
        VaultSession.lock()
        vaultEntries.clear()
        ui.items = emptyList()
        ui.empty = false
        ui.selection = emptySet()
        // 临时明文目录(vault_dl:下载/导出中转)必须一起清掉,否则锁定后文件仍躺在缓存目录里。
        runCatching { File(cacheDir, "vault_dl").deleteRecursively() }
        // 手动锁定只清会话,不清已保存的指纹密码:重进保险箱仍可自动弹指纹。
        // 真正要清理的是「改密码」和「设置里关闭生物识别」两条路径。
        showLocked()
        promptUnlock()
        // 本地状态先落定,服务端会话作废走异步,失败也不影响本地已锁定。
        lifecycleScope.launch {
            try { withContext(Dispatchers.IO) { client.vaultLock(token) } } catch (_: Exception) { }
        }
    }

    internal fun loadList() {
        val token = vt ?: return
        lifecycleScope.launch {
            val entries = try {
                withContext(Dispatchers.IO) { client.vaultList(token, vaultPath) }
            } catch (e: Exception) {
                // 从免密会话恢复后首次拉取失败:多半是服务端已失效(改密码/重启),
                // 清掉会话退回解锁,而不是停在空列表反复报错。
                if (resumedFromSession) {
                    resumedFromSession = false
                    vt = null
                    VaultSession.lock()
                    toast(getString(R.string.vault_session_expired))
                    promptUnlock()
                } else {
                    toast(getString(R.string.vault_read_failed, e.message ?: ""))
                }
                return@launch
            }
            resumedFromSession = false
            vaultEntries.clear()
            // 面包屑 / 当前位置
            ui.hint = if (vaultPath.isBlank()) getString(R.string.vault_root_hint) else getString(R.string.vault_location, "/$vaultPath")
            val rows = ArrayList<VaultItem>(entries.size + 1)
            if (vaultPath.isNotBlank()) {
                rows += VaultItem(rel = "..", name = getString(R.string.vault_up_one), meta = "", isDir = true, up = true)
            }
            for (e in entries) {
                val rel = e.path.ifBlank { vaultJoin(vaultPath, e.name) }
                vaultEntries[rel] = e
                val ext = e.name.substringAfterLast('.', "").lowercase()
                // 图片 / 视频用服务端缩略图(经 vt 鉴权),失败时 Compose 侧仍显示图标底。
                val thumb = if (!e.isDir && (ext in FileKinds.VIDEO || ext in FileKinds.IMAGE)) {
                    client.vaultThumbUrl(token, rel)
                } else {
                    null
                }
                rows += VaultItem(
                    rel = rel,
                    name = e.name,
                    meta = if (e.isDir) "" else FileFormat.size(e.size) +
                        if (e.modTime > 0) "  ·  " + FileFormat.date(e.modTime) else "",
                    isDir = e.isDir,
                    thumbUrl = thumb,
                )
            }
            val isEmpty = entries.isEmpty() && vaultPath.isBlank()
            ui.items = rows
            ui.empty = isEmpty
            if (isEmpty) ui.hint = getString(R.string.vault_empty)
            // 目录已变:丢掉上一层遗留的选中项,避免批量操作作用到已经看不见的条目上。
            validateSelection()
            syncActiveVaultTasks(token)
        }
    }

    /** 重新进入页面时同步服务端仍在跑的导入/导出任务,继续显示进度(中断后可继续)。 */
    private fun syncActiveVaultTasks(token: String) {
        lifecycleScope.launch {
            val resp = try {
                withContext(Dispatchers.IO) { client.vaultTasks(token) }
            } catch (_: Exception) { return@launch }
            val arr = resp.optJSONArray("tasks") ?: return@launch
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val st = t.optString("state")
                if (st == "pending" || st == "running") {
                    watchVaultTask(token, t.optString("id"))
                    break
                }
            }
        }
    }

    /** 多选状态切换;只改状态,不重新请求目录。 */
    internal fun toggleVaultSelection(rel: String) {
        if (!vaultSelected.remove(rel)) vaultSelected.add(rel)
        applyVaultSelectionBar()
    }

    /** 把选中集合同步给 Compose(B② 之前是逐个改行视图的勾选样式)。 */
    internal fun applyVaultSelectionBar() {
        ui.selection = vaultSelected.toSet()
    }

    /** 目录刷新后剔除不存在的选中项。 */
    private fun validateSelection() {
        if (vaultSelected.retainAll(vaultEntries.keys)) applyVaultSelectionBar() else ui.selection = vaultSelected.toSet()
    }

    internal fun exitVaultSelection() {
        vaultSelected.clear()
        applyVaultSelectionBar()
        loadList()
    }

    /** 多选后的批量操作:删除 / 导出 / 打包下载 / 移动 / 下载到本机。 */
    private fun showBatchActions() {
        val token = vt ?: return
        val rels = vaultSelected.toList()
        if (rels.isEmpty()) return
        // 系列详情里的多选只需要「移出系列」,别的(导出/移动/删除)在目录页做更合适。
        if (ui.seriesMode == 2) {
            val items = listOf(
                ActionItem(getString(R.string.vault_series_remove), destructive = true, iconRes = R.drawable.ic_close) {
                    batchRemoveFromSeries(rels)
                },
            )
            sheets.show {
                ActionSheet(
                    state = ActionSheetState(
                        title = ui.seriesName,
                        items = items,
                        subtitle = getString(R.string.vault_selected_count, rels.size),
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
            return
        }
        val items = listOf(
            ActionItem(getString(R.string.vault_series_add_here), iconRes = R.drawable.ic_star, subtitle = getString(R.string.vault_series_hint)) {
                showAddToSeries(rels)
            },
            ActionItem(getString(R.string.vault_export_to_library), iconRes = R.drawable.ic_download, subtitle = getString(R.string.vault_export_to_library_hint)) {
                pickLibraryDir { dest -> batchExport(token, rels, dest) }
            },
            ActionItem(getString(R.string.vault_zip_download), iconRes = R.drawable.ic_download, subtitle = getString(R.string.vault_zip_download_hint)) {
                batchZip(token, rels)
            },
            ActionItem(getString(R.string.vault_move_to), iconRes = R.drawable.ic_folder, subtitle = getString(R.string.vault_move_to_hint)) {
                showVaultDirPicker(token, rels, move = true)
            },
            ActionItem(getString(R.string.vault_download_local), iconRes = R.drawable.ic_download, subtitle = getString(R.string.vault_download_local_hint)) {
                batchDownload(token, rels)
            },
            ActionItem(getString(R.string.action_delete), destructive = true, iconRes = R.drawable.ic_trash_bin, subtitle = getString(R.string.vault_delete_batch_hint)) {
                confirmBatchDelete(token, rels)
            },
        )
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = getString(R.string.vault_batch),
                    items = items,
                    subtitle = getString(R.string.vault_selected_count, rels.size),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 保险箱内上传/下载进度:只在本页展示。 */
    private fun showProgress(label: String, done: Long, total: Long) {
        runOnUiThread {
            val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
            ui.progressLabel =
                if (total > 0) "$label · ${TransferFormat.progress(done, total)}"
                else "$label · ${TransferFormat.size(done)}"
            ui.progressPct = if (total > 0) pct / 100f else null
        }
    }

    private fun hideProgress() {
        runOnUiThread {
            ui.progressLabel = null
            ui.progressPct = null
        }
    }

    internal fun vaultJoin(dir: String, name: String) =
        if (dir.isBlank()) name else dir.trimEnd('/') + "/" + name

    /** 在保险箱内新建文件夹(当前目录下)。 */
    private fun showMkdir() {
        val token = vt ?: return
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(R.string.vault_new_folder),
                    hint = getString(R.string.vault_folder_name),
                    emptyError = getString(R.string.vault_name_required),
                    confirmLabel = getString(R.string.action_create),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { nm ->
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.vaultMkdir(token, vaultJoin(vaultPath, nm)) }
                                toast(getString(R.string.vault_created_named, nm))
                                loadList()
                            } catch (e: Exception) { toast(getString(R.string.vault_create_failed, e.message ?: "")) }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 修改保险箱密码(成功后所有保险箱会话失效,需重新解锁)。 */
    private fun showChangePassword() {
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.vault_change_password),
                    fields = listOf(
                        FormField(getString(R.string.vault_current_password), password = true, required = true),
                        FormField(getString(R.string.vault_new_password), password = true, required = true),
                    ),
                    validate = { values, _ ->
                        if (values[0].isBlank() || values[1].length < 4) getString(R.string.vault_password_rule) else null
                    },
                    actions = listOf(
                        FormAction(getString(R.string.action_modify), FormActionStyle.Primary) { values, _ ->
                            val old = values[0]
                            val nw = values[1]
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) { client.vaultChangePassword(old, nw) }
                                    toast(getString(R.string.vault_password_changed))
                                    vt = null
                                    vaultPath = ""
                                    VaultSession.lock()
                                    ui.items = emptyList()
                                    ui.empty = false
                                    ui.selection = emptySet()
                                    // 旧密码已作废,清掉之前自动保存的指纹密码;下次解锁成功会重新自动保存。
                                    BiometricGate.clearSecret(this@VaultActivity, vaultPwKey())
                                    sheets.dismiss()
                                    showLocked()
                                    promptUnlock()
                                } catch (e: Exception) { toast(getString(R.string.vault_modify_failed, e.message ?: "")) }
                            }
                        },
                        FormAction(getString(R.string.action_cancel)) { _, _ -> sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /**
     * 点击保险箱条目:图片进应用内看图,音视频进播放器,其他文件直接弹详情。
     * 不再「一点击就下载」——下载改为操作菜单里的显式动作。
     */
    internal fun openEntry(e: VaultEntry, rel: String) {
        val token = vt ?: return
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val url = client.vaultRawUrl(token, rel)
        // 最近访问落库是 Room 写入,放协程里做,不阻塞点击后的跳转。
        lifecycleScope.launch {
            FavoritesStore.touchRecent(
                this@VaultActivity,
                FavoritesStore.Ref(rel, e.name, false),
                vault = true,
            )
        }
        when {
            ext in FileKinds.IMAGE -> ImageActivity.start(
                this,
                arrayListOf(rel),
                arrayListOf(e.name),
                arrayListOf(url),
                0,
            )
            ext in FileKinds.VIDEO -> startVaultPlayer(e, rel)
            ext in FileKinds.AUDIO ->
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra(PlayerActivity.EXTRA_URL, url)
                    putExtra(PlayerActivity.EXTRA_TITLE, e.name)
                    putExtra(PlayerActivity.EXTRA_VPATH, vaultKeyOf(rel))
                })
            else -> showVaultInfo(token, e, rel)
        }
    }

    /** 系列里可连播的条目(按系列内顺序):(相对路径, 文件名)。 */
    private fun seriesPlayable(): List<Pair<String, String>> =
        seriesQueueOf(ui.seriesItems.map { it.item })

    /**
     * 系列里的视频/音频:按「系列内顺序」组播放队列,播完自动下一条。
     * 以前只把同一目录的兄弟文件组队列,系列里跨目录的条目播完就停,系列等于不能连看。
     */
    internal fun startSeriesPlayer(rel: String) {
        val token = vt ?: return
        val queue = seriesPlayable()
        val idx = queue.indexOfFirst { it.first == rel }.coerceAtLeast(0)
        val target = queue.getOrNull(idx) ?: (rel to (ui.seriesItems.firstOrNull { it.item.rel == rel }?.item?.name ?: rel))
        val playlist = queue.joinToString(",", prefix = "[", postfix = "]") { (r, name) ->
            "{\"name\":\"" + jsonEsc(name) + "\",\"vpath\":\"" + jsonEsc(vaultKeyOf(r)) + "\"}"
        }
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PlayerActivity.EXTRA_URL, client.vaultRawUrl(token, target.first))
            putExtra(PlayerActivity.EXTRA_TITLE, target.second)
            putExtra(PlayerActivity.EXTRA_VPATH, vaultKeyOf(target.first))
            putExtra(PlayerActivity.EXTRA_PLAYLIST, playlist)
            putExtra(PlayerActivity.EXTRA_PLAY_INDEX, idx)
        })
    }

    /** 系列里的图片:整组一起交给看图页,顺序与系列一致。 */
    internal fun openSeriesImages(rel: String) {
        val token = vt ?: return
        val imgs = ui.seriesItems.map { it.item }
            .filter { !it.isDir && it.name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE }
            .ifEmpty { return }
        val rels = imgs.map { it.rel }
        val idx = rels.indexOf(rel).coerceAtLeast(0)
        ImageActivity.start(
            this,
            ArrayList(rels),
            ArrayList(imgs.map { it.name }),
            ArrayList(rels.map { client.vaultRawUrl(token, it) }),
            idx,
        )
    }

    /** 保险箱内视频的播放键:`vault:相对路径`(不含会话串,可安全写进续播记录)。 */
    private fun vaultKeyOf(rel: String): String = VAULT_PREFIX + rel

    /** 保险箱视频进播放页:同目录视频组成选集列表(URL 由播放页按 `vault:` 键现拼)。 */
    private fun startVaultPlayer(e: VaultEntry, rel: String) {
        val token = vt ?: return
        val dir = rel.substringBeforeLast('/', "")
        val siblings: List<Pair<String, VaultEntry>> = vaultEntries.entries
            .filter { (r, v) ->
                !v.isDir && r.substringBeforeLast('/', "") == dir &&
                    v.name.substringAfterLast('.', "").lowercase() in FileKinds.VIDEO
            }
            .sortedBy { it.value.name.lowercase() }
            .map { it.key to it.value }
            .ifEmpty { listOf(rel to e) }
        val index = siblings.indexOfFirst { it.first == rel }.coerceAtLeast(0)
        val playlist = siblings.joinToString(",", prefix = "[", postfix = "]") { (r, v) ->
            "{\"name\":\"" + jsonEsc(v.name) + "\",\"vpath\":\"" + jsonEsc(vaultKeyOf(r)) + "\"}"
        }
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PlayerActivity.EXTRA_URL, client.vaultRawUrl(token, rel))
            putExtra(PlayerActivity.EXTRA_TITLE, e.name)
            putExtra(PlayerActivity.EXTRA_VPATH, vaultKeyOf(rel))
            putExtra(PlayerActivity.EXTRA_PLAYLIST, playlist)
            putExtra(PlayerActivity.EXTRA_PLAY_INDEX, index)
        })
    }

    private fun jsonEsc(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"")

    /** 保险箱自己的「收藏与最近」:只读取保险箱作用域的数据,与普通界面完全隔离。 */
    private fun showVaultFavorites() {
        if (vt == null) { toast(getString(R.string.vault_please_unlock)); return }
        // 收藏 / 最近是 Room 查询,统一进协程(此前主线程 runBlocking)。
        lifecycleScope.launch {
            val favs = FavoritesStore.favorites(this@VaultActivity, vault = true)
            val recents = FavoritesStore.recents(this@VaultActivity, vault = true)
            if (favs.isEmpty() && recents.isEmpty()) {
                toast(getString(R.string.vault_no_favorites))
                return@launch
            }
            fun openRef(r: FavoritesStore.Ref) {
                if (r.vpath.isBlank()) return
                sheets.dismiss()
                lifecycleScope.launch {
                    FavoritesStore.touchRecent(this@VaultActivity, r, vault = true)
                }
                if (r.isDir) {
                    vaultPath = r.vpath
                    loadList()
                } else {
                    openEntry(VaultEntry(r.name, 0L, 0L, false, r.vpath), r.vpath)
                }
            }
            val sections = mutableListOf<ListSheetSection>()
            val rows = mutableListOf<ListSheetRow>()
            if (favs.isNotEmpty()) {
                sections += ListSheetSection(getString(R.string.action_favorite))
                favs.forEach { r ->
                    rows += ListSheetRow(r.name, iconRes = R.drawable.ic_star) { openRef(r) }
                }
            }
            if (recents.isNotEmpty()) {
                sections += ListSheetSection(getString(R.string.vault_recent))
                recents.forEach { r ->
                    rows += ListSheetRow(r.name, iconRes = R.drawable.ic_history) { openRef(r) }
                }
            }
            val clearable = recents.isNotEmpty()
            sheets.show {
                ListSheet(
                    state = ListSheetState(
                        title = getString(R.string.vault_favorites_title),
                        subtitle = getString(R.string.vault_favorites_hint),
                        sections = sections,
                        rows = rows,
                        closeLabel = getString(R.string.action_close),
                        clearLabel = if (clearable) getString(R.string.vault_clear_recent) else null,
                        onClear = if (clearable) {
                            {
                                lifecycleScope.launch {
                                    FavoritesStore.clearRecents(this@VaultActivity, vault = true)
                                    toast(getString(R.string.vault_recent_cleared))
                                }
                            }
                        } else {
                            null
                        },
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
        }
    }

    /** 保险箱条目的「⋯」菜单(视觉与其它 Sheet 一致)。 */
    private fun showEntryMenu(e: VaultEntry, rel: String) {
        val token = vt ?: return
        // 收藏状态是 Room 查询,先取再构建菜单(此前主线程 runBlocking)。
        lifecycleScope.launch {
            val fav = FavoritesStore.isFavorite(this@VaultActivity, rel, vault = true)
            val items = mutableListOf<ActionItem>()
            if (!e.isDir) {
                items += ActionItem(getString(R.string.action_view), iconRes = R.drawable.ic_file) { openEntry(e, rel) }
                items += ActionItem(getString(R.string.action_download), iconRes = R.drawable.ic_download) { downloadToLocal(token, e, rel) }
            }
            items += ActionItem(
                getString(if (fav) R.string.action_unfavorite else R.string.action_favorite),
                iconRes = R.drawable.ic_star,
            ) {
                lifecycleScope.launch {
                    val now = FavoritesStore.toggleFavorite(
                        this@VaultActivity,
                        FavoritesStore.Ref(rel, e.name, e.isDir),
                        vault = true,
                    )
                    toast(getString(if (now) R.string.vault_favorite_added else R.string.vault_favorite_removed))
                }
            }
            items += ActionItem(getString(R.string.vault_zip_download), iconRes = R.drawable.ic_download) { zipEntry(token, e, rel) }
            items += ActionItem(getString(R.string.action_rename), iconRes = R.drawable.ic_file) { renameEntry(token, e, rel) }
            items += ActionItem(getString(R.string.vault_move_to), iconRes = R.drawable.ic_folder) {
                showVaultDirPicker(token, listOf(rel), move = true)
            }
            items += ActionItem(getString(R.string.vault_copy_to), iconRes = R.drawable.ic_folder) {
                showVaultDirPicker(token, listOf(rel), move = false)
            }
            items += ActionItem(getString(R.string.vault_more_info), iconRes = R.drawable.ic_info) { showVaultInfo(token, e, rel) }
            if (!e.isDir) {
                items += ActionItem(getString(R.string.vault_export_to_library), iconRes = R.drawable.ic_upload) { exportEntry(e, rel) }
            }
            items += ActionItem(getString(R.string.action_delete), destructive = true, iconRes = R.drawable.ic_trash_bin) {
                confirmDelete(e, rel)
            }
            sheets.show {
                ActionSheet(
                    state = ActionSheetState(title = e.name, items = items),
                    onDismiss = { sheets.dismiss() },
                )
            }
        }
    }

    /** 保险箱内单个文件/文件夹打包下载(服务端解密后打包,存到用户选定的下载目录)。 */
    private fun zipEntry(token: String, e: VaultEntry, rel: String) {
        lifecycleScope.launch {
            val tmpDir = File(cacheDir, "vault_dl").apply { mkdirs() }
            val base = (if (e.isDir) e.name else e.name.substringBeforeLast('.')).ifBlank { getString(R.string.action_download) }
            val zipName = "$base.zip"
            val temp = File(tmpDir, zipName.replace('/', '_').replace('\\', '_'))
            showProgress(getString(R.string.vault_zip_named, e.name), 0, 0)
            try {
                withContext(Dispatchers.IO) {
                    client.vaultZip(token, listOf(rel), zipName, temp) { done, total ->
                        showProgress(getString(R.string.vault_zip_named, e.name), done, total)
                    }
                }
                val saved = withContext(Dispatchers.IO) { DownloadSaver.save(this@VaultActivity, temp, zipName) }
                if (saved == null) {
                    toast(getString(R.string.vault_zip_no_dir))
                } else {
                    toast(getString(R.string.saved_to_named, saved.label))
                    openSaved(saved)
                }
            } catch (ex: Exception) {
                toast(getString(R.string.vault_zip_failed, ex.message ?: ""))
            } finally {
                temp.delete()
                hideProgress()
            }
        }
    }

    /** 重命名:输入框预填当前名称,成功后刷新列表。 */
    private fun renameEntry(token: String, e: VaultEntry, rel: String) {
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(R.string.action_rename),
                    subtitle = getString(R.string.vault_rename_hint),
                    hint = getString(R.string.vault_new_name),
                    initial = e.name,
                    emptyError = getString(R.string.vault_name_empty),
                    confirmLabel = getString(R.string.action_ok),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { name ->
                        // 名字没变就什么都不做(弹层已自行关闭)。
                        if (name != e.name) {
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) { client.vaultRename(token, rel, name) }
                                    toast(getString(R.string.vault_renamed, name))
                                    loadList()
                                } catch (ex: Exception) {
                                    toast(getString(R.string.vault_rename_failed, ex.message ?: ""))
                                }
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 更多信息:名称/路径/类型/大小(目录给文件数)/修改时间/加密状态。 */
    private fun showVaultInfo(token: String, e: VaultEntry, rel: String) {
        lifecycleScope.launch {
            val info = try {
                withContext(Dispatchers.IO) { client.vaultInfo(token, rel) }
            } catch (ex: Exception) {
                toast(getString(R.string.vault_info_failed, ex.message ?: ""))
                return@launch
            }
            val name = info.optString("name").ifBlank { e.name }
            val isDir = info.optBoolean("isDir", e.isDir)
            val modTime = info.optLong("modTime", e.modTime)
            val rows = mutableListOf<InfoRow>()
            rows += InfoRow(getString(R.string.label_name), name)
            rows += InfoRow(getString(R.string.label_path), info.optString("path").ifBlank { rel }, mono = true)
            rows += InfoRow(
                getString(R.string.label_type),
                if (isDir) {
                    getString(R.string.files_folder)
                } else {
                    info.optString("kind").ifBlank {
                        e.name.substringAfterLast('.', "").ifBlank { getString(R.string.label_file) }
                    }
                },
            )
            if (!isDir) rows += InfoRow(getString(R.string.label_size), FileFormat.size(info.optLong("size", e.size)))
            if (modTime > 0) rows += InfoRow(getString(R.string.label_modified), FileFormat.date(modTime))
            if (isDir) rows += InfoRow(getString(R.string.label_contains), getString(R.string.vault_file_count, info.optInt("fileCount", 0)))
            rows += InfoRow(
                getString(R.string.label_storage),
                getString(if (info.optBoolean("encrypted")) R.string.vault_encrypted else R.string.vault_legacy_plain),
            )
            sheets.show {
                InfoSheet(
                    state = InfoSheetState(
                        title = name,
                        subtitle = getString(if (isDir) R.string.vault_folder_details else R.string.vault_file_details),
                        sections = listOf(InfoSection(getString(R.string.label_file), rows)),
                        closeLabel = getString(R.string.action_close),
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
        }
    }

    /** 批量导出到存储库(解密移出)。 */
    private fun batchExport(token: String, rels: List<String>, dest: String) {
        lifecycleScope.launch {
            showProgress(getString(R.string.vault_exporting_count, rels.size), 0, 0)
            try {
                val resp = withContext(Dispatchers.IO) { client.vaultExportAsync(token, rels, dest) }
                watchVaultTask(token, resp.optString("taskId"))
            } catch (ex: Exception) {
                hideProgress()
                toast(getString(R.string.vault_export_failed, ex.message ?: ""))
            }
        }
    }

    /** 批量下载:逐个解密后保存到 App 里选定的下载文件夹(未选则存到系统「下载/LinNasPro」)。 */
    private fun batchDownload(token: String, rels: List<String>) {
        lifecycleScope.launch {
            val tmpDir = File(cacheDir, "vault_dl").apply { mkdirs() }
            var ok = 0
            var where = ""
            for ((i, rel) in rels.withIndex()) {
                val name = rel.substringAfterLast('/')
                val tmp = File(tmpDir, name.replace('/', '_'))
                try {
                    withContext(Dispatchers.IO) {
                        client.vaultDownload(token, rel, tmp) { done, total ->
                            showProgress(getString(R.string.vault_download_progress, i + 1, rels.size, name), done, total)
                        }
                    }
                    val saved = withContext(Dispatchers.IO) { DownloadSaver.save(this@VaultActivity, tmp, name) }
                    if (saved != null) { ok++; where = saved.label }
                } catch (_: Exception) {
                    // 单个失败继续,最后统一提示
                } finally {
                    tmp.delete()
                }
            }
            hideProgress()
            vaultSelected.clear()
            applyVaultSelectionBar()
            toast(
                if (ok == 0) getString(R.string.vault_download_failed)
                else getString(R.string.vault_downloaded_to, ok, rels.size, where)
            )
            loadList()
        }
    }

    /** 批量打包下载:zip 同样保存到用户选定的下载目录。 */
    private fun batchZip(token: String, rels: List<String>) {
        lifecycleScope.launch {
            val tmpDir = File(cacheDir, "vault_dl").apply { mkdirs() }
            val zipName = getString(R.string.vault_zip_filename, System.currentTimeMillis())
            val temp = File(tmpDir, zipName)
            showProgress(getString(R.string.vault_zip_count, rels.size), 0, 0)
            try {
                withContext(Dispatchers.IO) {
                    client.vaultZip(token, rels, zipName, temp) { done, total ->
                        showProgress(getString(R.string.vault_zip_count, rels.size), done, total)
                    }
                }
                val saved = withContext(Dispatchers.IO) { DownloadSaver.save(this@VaultActivity, temp, zipName) }
                hideProgress()
                vaultSelected.clear()
                applyVaultSelectionBar()
                if (saved == null) {
                    toast(getString(R.string.vault_zip_no_dir))
                } else {
                    toast(getString(R.string.saved_to_named, saved.label))
                    openSaved(saved)
                }
            } catch (ex: Exception) {
                hideProgress()
                toast(getString(R.string.vault_zip_failed, ex.message ?: ""))
            } finally {
                temp.delete()
            }
        }
    }

    private fun confirmBatchDelete(token: String, rels: List<String>) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.action_delete),
                    subtitle = getString(R.string.vault_delete_selected_hint, rels.size),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.vaultDelete(token, rels) }
                                vaultSelected.clear()
                                applyVaultSelectionBar()
                                toast(getString(R.string.vault_deleted_count, rels.size))
                                loadList()
                            } catch (ex: Exception) { toast(getString(R.string.vault_delete_failed, ex.message ?: "")) }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 保险箱内文件夹选择器:列出子文件夹,支持选根目录,确认后移动/复制。 */
    private fun showVaultDirPicker(token: String, rels: List<String>, move: Boolean) {
        sheets.show {
            DirBrowserSheet(
                state = DirBrowserState(
                    title = getString(if (move) R.string.vault_move_to else R.string.vault_copy_to),
                    subtitle = getString(R.string.vault_pick_folder_hint),
                    primaryLabel = getString(if (move) R.string.vault_move_here else R.string.vault_copy_here),
                    cancelLabel = getString(R.string.action_cancel),
                    crumbText = { dir ->
                        getString(
                            R.string.vault_location,
                            if (dir.isBlank()) getString(R.string.vault_root) else "/$dir",
                        )
                    },
                    // 根目录永远可选:即使当前在深层目录也能一键回到根
                    rootEntry = DirEntry(label = getString(R.string.vault_root), path = ""),
                    upEntry = { dir ->
                        if (dir.isBlank()) null
                        else DirEntry(
                            label = getString(R.string.vault_up_level),
                            path = dir.substringBeforeLast('/', ""),
                        )
                    },
                    loader = { dir ->
                        val entries = try {
                            withContext(Dispatchers.IO) { client.vaultList(token, dir) }
                        } catch (_: Exception) {
                            emptyList()
                        }
                        entries.filter { it.isDir }
                            .map { d -> DirEntry(label = d.name + " /", path = vaultJoin(dir, d.name)) }
                    },
                    onPrimary = { target, _ ->
                        val bad = rels.any { target == it || isDescendantPath(target, it) }
                        if (move && bad) {
                            getString(R.string.vault_move_invalid)
                        } else {
                            sheets.dismiss()
                            lifecycleScope.launch {
                                try {
                                    val res = withContext(Dispatchers.IO) {
                                        if (move) client.vaultMove(token, rels, target)
                                        else client.vaultCopy(token, rels, target)
                                    }
                                    toastVaultResult(
                                        res,
                                        getString(if (move) R.string.vault_move_verb else R.string.vault_copy_verb),
                                    )
                                    vaultSelected.clear()
                                    applyVaultSelectionBar()
                                    loadList()
                                } catch (ex: Exception) {
                                    toast(getString(R.string.vault_op_failed, ex.message ?: ""))
                                }
                            }
                            null
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 路径 [path] 是否位于目录 [parent] 之下(用于阻止把文件夹移动到自身子目录)。 */
    private fun isDescendantPath(path: String, parent: String): Boolean {
        val p = parent.trimEnd('/')
        return p.isNotEmpty() && path.startsWith("$p/")
    }

    /** 统一处理 move/copy 的 {ok,count,errors} 响应。 */
    private fun toastVaultResult(res: org.json.JSONObject, verb: String) {
        val errors = res.optJSONArray("errors")
        val first = if (errors != null && errors.length() > 0) errors.optString(0) else ""
        if (first.isNotBlank()) toast(getString(R.string.vault_verb_failed, verb, first))
        else toast(getString(R.string.vault_verb_done, verb, res.optInt("count", 1)))
    }

    /**
     * 保险箱内下载:页内进度条 + 保存到用户选择的下载文件夹
     * (设置里没选过时存到系统「下载/LinNasPro」,不再落到 App 私有目录)。
     */
    private fun downloadToLocal(token: String, e: VaultEntry, rel: String) {
        lifecycleScope.launch {
            val tmpDir = File(cacheDir, "vault_dl").apply { mkdirs() }
            val safe = e.name.replace('/', '_').replace('\\', '_')
            val temp = File(tmpDir, safe)
            showProgress(getString(R.string.vault_download_named, e.name), 0, e.size)
            try {
                withContext(Dispatchers.IO) {
                    client.vaultDownload(token, rel, temp) { done, total ->
                        showProgress(getString(R.string.vault_download_named, e.name), done, if (total > 0) total else e.size)
                    }
                }
                val saved = withContext(Dispatchers.IO) { DownloadSaver.save(this@VaultActivity, temp, e.name) }
                if (saved == null) {
                    toast(getString(R.string.vault_download_no_dir))
                } else {
                    toast(getString(R.string.saved_to_named, saved.label))
                    openSaved(saved)
                }
            } catch (ex: Exception) {
                toast(getString(R.string.vault_download_failed) + ": " + (ex.message ?: ""))
            } finally {
                temp.delete()
                hideProgress()
            }
        }
    }

    private fun openSaved(saved: DownloadSaver.Saved) {
        try {
            val uri = saved.uri ?: FileProvider.getUriForFile(
                this, "$packageName.fileprovider", saved.file!!,
            )
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, saved.mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Exception) {
            // 打不开也没关系,文件已经在下载目录里
        }
    }

    private fun confirmDelete(e: VaultEntry, rel: String) {
        val token = vt ?: return
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.action_delete),
                    subtitle = getString(R.string.vault_delete_one_hint, e.name),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.vaultDelete(token, listOf(rel)) }
                                loadList()
                            } catch (ex: Exception) { toast(getString(R.string.vault_failed_generic, ex.message ?: "")) }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    // ---------- 导入 / 导出 ----------

    private fun importPaths(vpaths: List<String>) {
        if (vpaths.isEmpty()) return
        withVaultToken { token -> startVaultImport(token, vpaths) }
    }

    /** 导入走服务端后台队列:立即返回 taskId,轮询进度;中断后服务端会继续。 */
    private fun startVaultImport(token: String, vpaths: List<String>) {
        lifecycleScope.launch {
            try {
                val resp = withContext(Dispatchers.IO) {
                    client.vaultImportAsync(token, vpaths, vaultPath)
                }
                val taskId = resp.optString("taskId")
                if (taskId.isBlank()) {
                    // 服务端不支持异步(旧版本)时按同步结果提示
                    val count = resp.optInt("count", vpaths.size)
                    val fail = resp.optJSONArray("errors")?.length() ?: 0
                    toast(getString(if (fail > 0) R.string.vault_moved_partial else R.string.vault_moved_all, count))
                    loadList()
                } else {
                    watchVaultTask(token, taskId)
                }
            } catch (e: Exception) {
                hideProgress()
                toast(getString(R.string.vault_import_failed, e.message ?: ""))
            }
        }
    }

    /** 轮询保险箱后台任务并展示详细进度;进程被杀后服务端仍会继续,重进页面会重新同步。 */
    private suspend fun watchVaultTask(token: String, taskId: String) {
        if (taskId.isBlank()) { hideProgress(); return }
        while (true) {
            val t = try {
                withContext(Dispatchers.IO) { client.vaultTask(token, taskId) }
            } catch (_: Exception) {
                hideProgress()
                return
            }
            val state = t.optString("state")
            val total = t.optLong("totalBytes", 0)
            val done = t.optLong("doneBytes", 0)
            val kind = getString(if (t.optString("kind") == "export") R.string.action_export else R.string.action_import)
            val currentName = firstPendingTaskName(t)
            showProgress(
                if (currentName.isBlank()) getString(R.string.vault_task_running, kind) else getString(R.string.vault_task_running_named, kind, currentName),
                done, total,
            )
            if (state == "done" || state == "failed") {
                hideProgress()
                val errs = t.optJSONArray("errors")
                val fail = errs?.length() ?: 0
                toast(
                    when {
                        fail > 0 -> getString(R.string.vault_task_done_partial, kind, fail)
                        else -> getString(R.string.vault_task_done, kind)
                    }
                )
                loadList()
                return
            }
            kotlinx.coroutines.delay(600)
        }
    }

    private fun firstPendingTaskName(task: org.json.JSONObject): String {
        val items = task.optJSONArray("items") ?: return ""
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i) ?: continue
            if (!it.optBoolean("done")) return it.optString("name")
        }
        return ""
    }

    private fun exportEntry(e: VaultEntry, rel: String) {
        pickLibraryDir { dest ->
            val token = vt ?: return@pickLibraryDir
            lifecycleScope.launch {
                showProgress(getString(R.string.vault_exporting_named, e.name), 0, e.size)
                try {
                    val resp = withContext(Dispatchers.IO) { client.vaultExportAsync(token, listOf(rel), dest) }
                    val id = resp.optString("taskId")
                    if (id.isBlank()) {
                        hideProgress()
                        toast(getString(R.string.vault_exported_to, dest))
                        loadList()
                    } else {
                        watchVaultTask(token, id)
                    }
                } catch (ex: Exception) { hideProgress(); toast(getString(R.string.vault_export_failed, ex.message ?: "")) }
            }
        }
    }

    /** 存储库文件选择:库 → 目录 → 勾选多个文件。 */
    private fun pickLibraryFiles(onPick: (List<String>) -> Unit) =
        pickLibrary(selectDirs = false, onDir = null, onFiles = onPick)

    /** 存储库目录选择:库 → 目录。 */
    private fun pickLibraryDir(onPick: (String) -> Unit) =
        pickLibrary(selectDirs = true, onDir = onPick, onFiles = null)

    private fun pickLibrary(selectDirs: Boolean, onDir: ((String) -> Unit)?, onFiles: ((List<String>) -> Unit)?) {
        sheets.show {
            DirBrowserSheet(
                state = DirBrowserState(
                    title = getString(if (selectDirs) R.string.vault_pick_export_dir else R.string.vault_pick_import_files),
                    primaryLabel = getString(if (selectDirs) R.string.vault_pick_here else R.string.vault_import_selected),
                    cancelLabel = getString(R.string.action_cancel),
                    multiSelect = !selectDirs,
                    pickedNoneHint = if (selectDirs) null else getString(R.string.vault_picked_none_hint),
                    pickedCountText = if (selectDirs) null else ({ n -> getString(R.string.vault_picked_count, n) }),
                    crumbText = { vp ->
                        getString(R.string.vault_location, vp.ifEmpty { getString(R.string.files_root) })
                    },
                    upEntry = { vp ->
                        if (vp.isEmpty()) null
                        else DirEntry(
                            label = getString(R.string.vault_up_one),
                            path = if (vp.count { it == '/' } <= 1) "" else vp.substringBeforeLast('/'),
                        )
                    },
                    // 允许把「当前文件夹」作为一个整体导入(不展开、不带父目录链)
                    currentFolderEntry = if (selectDirs) null else ({ vp ->
                        if (vp.isEmpty()) null
                        else DirEntry(
                            label = getString(
                                R.string.vault_pick_current_folder,
                                vp.substringAfterLast('/').ifBlank { getString(R.string.vault_current_folder) },
                            ),
                            path = vp,
                            isDir = true,
                            pickOnClick = true,
                        )
                    }),
                    loader = { vp ->
                        if (vp.isEmpty()) {
                            val libs = try {
                                withContext(Dispatchers.IO) { client.libs() }
                            } catch (_: Exception) {
                                emptyList()
                            }
                            libs.map { l -> DirEntry(label = l.name, path = "/" + l.id) }
                        } else {
                            val resp = try {
                                withContext(Dispatchers.IO) { client.ls(vp) }
                            } catch (_: Exception) {
                                null
                            }
                            resp?.entries?.map { e ->
                                val child = vp.trimEnd('/') + "/" + e.name
                                DirEntry(
                                    label = e.name,
                                    path = child,
                                    isDir = e.isDir,
                                    // 多选模式:文件点击勾选;目录点击进入、长按整体加入
                                    pickOnClick = !e.isDir,
                                    longPick = e.isDir,
                                )
                            } ?: emptyList()
                        }
                    },
                    onPrimary = { vp, picked ->
                        if (selectDirs) {
                            if (vp.isNotEmpty()) {
                                sheets.dismiss()
                                onDir?.invoke(vp)
                                null
                            } else {
                                getString(R.string.vault_enter_dir_first)
                            }
                        } else {
                            if (picked.isEmpty()) {
                                getString(R.string.vault_pick_required)
                            } else {
                                sheets.dismiss()
                                onFiles?.invoke(picked)
                                null
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun queryName(uri: Uri): String? = contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    }

    /**
     * 查询文件大小;查询不到时返回 -1(未知),而不是 0。
     *
     * 很多 Provider(尤其是相册/网盘类选择器)不提供 OpenableColumns.SIZE 列。
     * 以前返回 0 会让上传按长度 0 声明,OkHttp 发现实际写入字节与声明不符而中止,
     * 服务端收不到完整文件、半成品被清理,用户就「上传成功却看不到文件」。
     * 现在再尝试 AssetFileDescriptor.length;仍未知返回 -1,由上传走 chunked。
     */
    private fun querySize(uri: Uri): Long {
        val fromProvider = contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (i >= 0 && c.moveToFirst()) c.getLong(i) else -1L
        } ?: -1L
        if (fromProvider > 0) return fromProvider
        val fromFd = try {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) {
            -1L
        }
        return if (fromFd > 0) fromFd else -1L
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    internal fun toast(msg: String) = Snack.show(msg)

    // ---------- 生物识别快速解锁 ----------

    // 不再有勾选开关与单独的「指纹解锁」按钮:设置里开着生物识别时,
    // 进保险箱(promptUnlock)自动弹指纹;密码解锁成功会自动保存密码,
    // 取消/失败时由密码输入框里的「用指纹解锁」一行作为重试入口。

    // 说明:退出页面时不再清已保存的保险箱密码、也不锁 VaultSession——
    // 用户诉求是「退出保险箱再进不要重输」。真正的重新验证由以下路径保证:
    // 手动「锁定」(lockNow)、修改密码、或 App 真正退到后台/进程结束后超时。

    companion object {
        /** 进程被杀后恢复上次所在子目录(不记密码)。 */
        internal const val STATE_VAULT_PATH = "vault_path"
        private const val TAG = "VaultActivity"
    }

    /**
     * 指纹解锁用的保险箱密码按「服务器地址」分开存。
     *
     * 之前只有一个全局键：连过另一台服务端并解锁后，同一串密文被另一台服务的密码覆盖，
     * 换回原服务器时指纹解锁必然失败。分键存储后，每台服务端各自记住自己的密码；
     * 新服务器首次进入时没有对应密文 → 自然回退到密码输入，输入一次后才会启用指纹。
     */
    private fun vaultPwKey(): String = VaultSession.passwordKey()
}

/**
 * 进程内保险箱解锁会话:解锁后只要 App 进程还活着(没退出后台被杀、没登出、没升级)
 * 就一直保持解锁,不再按分钟数重复要密码。
 *
 * 为什么放在内存里而不是持久化:保险箱 token 是访问加密目录的凭据,
 * 只应存在于当前进程;进程被杀即失效。真正让用户「重新验证」的时机是:
 * 手动锁定 / 修改密码 / 退出登录 / App 升级 / 进程重启。
 */
object VaultSession {
    private var token: String? = null

    fun isUnlocked(): Boolean = !token.isNullOrBlank()

    fun unlock(ctx: Context, tok: String? = null) {
        token = tok ?: token
    }

    fun token(): String? = token

    /** 立即失效(手动锁定、改密码、退出登录、App 升级、会话被服务端拒绝时调用)。 */
    fun lock() {
        token = null
    }

    /** 指纹/静默解锁用的保险箱密码键:按「服务器地址」分开存。 */
    fun passwordKey(): String = "bio_vault_pw|${ServerConfig.baseUrl.trimEnd('/')}"
}
