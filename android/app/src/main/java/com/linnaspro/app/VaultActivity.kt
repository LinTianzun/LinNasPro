// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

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
    internal var resumedFromSession = false
    /** 需要 token 但当前锁定时暂存的动作:静默解锁/手动解锁成功后继续执行。 */
    internal var pendingTokenAction: ((String) -> Unit)? = null
    /** 多选中的保险箱相对路径(长按进入多选)。 */
    internal val vaultSelected = linkedSetOf<String>()
    /** 页面展示状态(B②:视图改由 Compose 渲染,见 ui/vault/VaultScreen.kt)。 */
    internal val ui = VaultUiState()
    /** rel → 服务端条目:列表行回调里需要原始 VaultEntry 才能走打开 / 菜单。 */
    internal val vaultEntries = mutableMapOf<String, VaultEntry>()
    /** 目录递归搜索的请求代号(丢弃过期响应)。 */
    internal var vaultSearchSeq = 0
    /** 保险箱体检轮询代号(关闭面板 / 重新扫描时作废旧循环)。 */
    internal var vaultScanGen = 0
    /** 体检任务列表最近一次同步时间戳(频繁切换目录时复用,避免每次都打接口)。 */
    internal var vaultTasksSyncedAt = 0L

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val token = vt ?: return@registerForActivityResult
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            var ok = 0
            try {
                for ((i, uri) in uris.withIndex()) {
                    val name = queryName(uri) ?: "vault_${System.currentTimeMillis()}_$i"
                    val size = querySize(uri)
                    try {
                        showProgress(getString(R.string.vault_upload_progress, i + 1, uris.size, name), 0, size)
                        withContext(Dispatchers.IO) {
                            client.vaultUpload(
                                token, name,
                                { contentResolver.openInputStream(uri)!! }, size, vaultPath,
                            ) { sent -> showProgress(getString(R.string.vault_upload_progress, i + 1, uris.size, name), sent, size) }
                        }
                        ok++
                    } catch (e: Exception) {
                        // 单个文件失败不再拖垮整批:记下原因继续下一个。
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        toast(getString(R.string.vault_upload_failed, "$name: ${ErrorText.reason(applicationContext, e)}"))
                    } finally {
                        hideProgress()
                    }
                }
                if (ok > 0) toast(getString(R.string.vault_uploaded_count, ok))
            } finally {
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
                    onUpload = {
                        if (ui.overview) toast(getString(R.string.vault_pick_store_first))
                        else withVaultToken { pickFile.launch(arrayOf("*/*")) }
                    },
                    onImport = {
                        if (ui.overview) toast(getString(R.string.vault_pick_store_first))
                        else withVaultToken { pickLibraryFiles { vps -> importPaths(vps) } }
                    },
                    onExport = {
                        toast(getString(R.string.vault_batch_hint))
                    },
                    onOpen = { item ->
                        if (item.up) {
                            vaultPath = vaultParentPath(vaultPath)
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
                    onCancelSelection = { if (ui.seriesMode == 2) exitSeriesSelection() else exitVaultSelection() },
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
                    onSeriesEntryReorder = { items -> reorderSeriesEntries(items) },
                    onSeriesDrillTo = { d -> seriesDrillTo(d) },
                    onSeriesToggleSelecting = { toggleSeriesSelection() },
                    onSeriesToggleSelect = { rel -> toggleVaultSelection(rel) },
                    onOpenRoot = { root -> openVaultRoot(root) },
                    onOverview = { goOverview() },
                    onSearchQuery = { q -> searchVaultRecursive(q) },
                    onOpenScan = { mode -> openVaultScan(mode) },
                    onCloseScan = { closeVaultScan() },
                    onScanDedupe = { paths -> vt?.let { confirmBatchDelete(it, paths) { if (ui.scanMode == 1) openVaultScan(1) } } },
                )
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = vaultBack()
        })
        // 进程被系统杀掉后从最近任务回来:回到上次所在的子目录(解锁后 loadList 直接用 vaultPath)。
        vaultPath = savedInstanceState?.getString(STATE_VAULT_PATH) ?: ""
        // 首次进入:最外层是「存储库总览」(除非从最近任务恢复到某个子目录)。
        ui.overview = vaultPath.isBlank()
        enter()
    }

    /**
     * 返回:在子目录里先退一层,已在根目录时直接退出页面。
     * 退出不再锁定保险箱——解锁状态跟进程会话走,只有退出 App / 重新登录才需重新验证;
     * 想立刻锁上,用顶栏的锁定按钮。
     */
    private fun vaultBack() {
        when {
            ui.scanMode != 0 -> closeVaultScan()
            ui.seriesMode == 2 -> if (ui.seriesDrill.isNotBlank()) seriesDrillUp() else goSeriesList()
            ui.seriesMode == 1 -> goVaultRoot()
            // 总览是最外层:再返回就退出页面。
            ui.overview -> finish()
            vaultPath.isNotEmpty() -> {
                val parent = vaultParentPath(vaultPath)
                // 从「库根」(lib:<id>)再往上 = 回到存储库总览;从子目录退到库根仍是库根。
                if (parent.isEmpty() && vaultPath.startsWith("lib:")) {
                    goOverview()
                } else {
                    vaultPath = parent
                    loadList()
                }
            }
            // 主根(默认保险箱)进的是「汇总根层」:再返回到存储库总览,而不是直接退出页面。
            // 与库根 lib:<id> 的返回保持一致(上一分支),避免两处根层返回行为不一致。
            // 真正退出页面由总览状态下的一次返回完成(见上面的 ui.overview 分支)。
            else -> goOverview()
        }
    }

    /** 从总览进入某个存储库(或主根)的保险箱目录。 */
    private fun openVaultRoot(root: VaultRoot) {
        ui.overview = false
        ui.rootName = if (root.isMain) "" else root.libName
        vaultPath = root.entryPath
        // 清掉上一层遗留的选中项,再按新路径加载(exitVaultSelection 内部会 loadList)。
        exitVaultSelection()
    }

    /** 回到「存储库总览」:从库根面包屑或返回键触发。 */
    private fun goOverview() {
        ui.overview = true
        ui.rootName = ""
        vaultPath = ""
        ui.items = emptyList()
        ui.roots = emptyList()
        exitVaultSelection()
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

    internal fun showLocked() {
        ui.unlocked = false
        ui.hint = ""
        // 锁上后系列视图一并收起:重新解锁回保险箱目录,而不是停在上次的系列里。
        ui.seriesMode = 0
        ui.seriesList = emptyList()
        ui.seriesItems = emptyList()
    }

    internal fun showUnlocked() {
        ui.unlocked = true
    }

    // ---- v1.8.0 指纹快速解锁实现见文件末尾「生物识别快速解锁」小节 ----

    private fun enter() {
        lifecycleScope.launch {
            val st = try { withContext(Dispatchers.IO) { client.vaultStatus() } } catch (e: Exception) {
                toast(getString(R.string.vault_connect_failed, ErrorText.reason(applicationContext, e))); finish(); return@launch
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

    internal val sheets = SheetHost(this)

    /** 系列代码在同包的 `VaultSeriesLogic.kt` 里需要弹同一层弹层宿主,这里只读地透出。 */
    internal fun seriesSheetHost(): SheetHost = sheets


    /**
     * 保险箱操作(导入 / 上传)不因「当前是否解锁」被挡住:
     * 已解锁直接用;有保存的密码就静默解锁;都没有才弹密码框,成功后继续原动作。
     */

    /** 解锁入口:设置里开着生物识别就优先自动弹指纹;首次还没有已保存密码时自动回退到密码输入。 */

    /** 生物识别既要在设置里开启,也要设备真能用;两者缺一都走密码。 */

    /** 指纹解锁的前提:开关开启 + 设备可用 + 已自动保存过密码。 */

    /** 密码解锁 Sheet:生物识别可用时额外给一行「用指纹解锁」,方便取消/失败后重试。 */

    /** 用密码换 token 并进入已解锁状态;成功后记录 5 分钟免密窗口。 */

    /**
     * 指纹验证成功后用已保存的密码解锁;验证框被关掉(取消/超时/锁定)才回退到密码 Sheet。
     * 单次识别失败不会关闭系统弹窗,用户可在弹窗内重试,此时不弹密码 Sheet 打断。
     */



    /** 重新进入页面时同步服务端仍在跑的导入/导出任务,继续显示进度(中断后可继续)。 */

    /** 多选状态切换;只改状态,不重新请求目录。 */

    /** 把选中集合同步给 Compose(B② 之前是逐个改行视图的勾选样式)。 */

    /** 目录刷新后剔除不存在的选中项。 */


    /** 多选后的批量操作:删除 / 导出 / 打包下载 / 移动 / 下载到本机。 */

    /** 保险箱内上传/下载进度:只在本页展示。 */



    /** 在保险箱内新建文件夹(当前目录下)。 */

    /** 修改保险箱密码(成功后所有保险箱会话失效,需重新解锁)。 */

    /**
     * 点击保险箱条目:图片进应用内看图,音视频进播放器,其他文件直接弹详情。
     * 不再「一点击就下载」——下载改为操作菜单里的显式动作。
     */

    /** 系列里可连播的条目(按系列内顺序):(相对路径, 文件名)。 */

    /**
     * 系列里的视频/音频:按「系列内顺序」组播放队列,播完自动下一条。
     * 以前只把同一目录的兄弟文件组队列,系列里跨目录的条目播完就停,系列等于不能连看。
     */

    /** 系列里的图片:整组一起交给看图页,顺序与系列一致。 */

    /** 保险箱内视频的播放键:`vault:相对路径`(不含会话串,可安全写进续播记录)。 */


    /** 保险箱自己的「收藏与最近」:只读取保险箱作用域的数据,与普通界面完全隔离。 */

    /** 保险箱条目的「⋯」菜单(视觉与其它 Sheet 一致)。 */

    /** 保险箱内单个文件/文件夹打包下载(服务端解密后打包,存到用户选定的下载目录)。 */

    /** 重命名:输入框预填当前名称,成功后刷新列表。 */

    /** 更多信息:名称/路径/类型/大小(目录给文件数)/修改时间/加密状态。 */

    /** 批量导出到存储库(解密移出)。 */

    /** 批量下载:逐个解密后保存到 App 里选定的下载文件夹(未选则存到系统「下载/LinNasPro」)。 */

    /** 批量打包下载:zip 同样保存到用户选定的下载目录。 */


    /** 保险箱内文件夹选择器:列出子文件夹,支持选根目录,确认后移动/复制。 */

    /** 路径 [path] 是否位于目录 [parent] 之下(用于阻止把文件夹移动到自身子目录)。 */

    /** 统一处理 move/copy 的 {ok,count,errors} 响应。 */

    /**
     * 保险箱内下载:页内进度条 + 保存到用户选择的下载文件夹
     * (设置里没选过时存到系统「下载/LinNasPro」,不再落到 App 私有目录)。
     */



    // ---------- 导入 / 导出 ----------


    /** 导入走服务端后台队列:立即返回 taskId,轮询进度;中断后服务端会继续。 */

    /** 轮询保险箱后台任务并展示详细进度;进程被杀后服务端仍会继续,重进页面会重新同步。 */



    /** 存储库文件选择:库 → 目录 → 勾选多个文件。 */

    /** 存储库目录选择:库 → 目录。 */



    /**
     * 查询文件大小;查询不到时返回 -1(未知),而不是 0。
     *
     * 很多 Provider(尤其是相册/网盘类选择器)不提供 OpenableColumns.SIZE 列。
     * 以前返回 0 会让上传按长度 0 声明,OkHttp 发现实际写入字节与声明不符而中止,
     * 服务端收不到完整文件、半成品被清理,用户就「上传成功却看不到文件」。
     * 现在再尝试 AssetFileDescriptor.length;仍未知返回 -1,由上传走 chunked。
     */

    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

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
        internal const val TAG = "VaultActivity"
    }

    /**
     * 指纹解锁用的保险箱密码按「服务器地址」分开存。
     *
     * 之前只有一个全局键：连过另一台服务端并解锁后，同一串密文被另一台服务的密码覆盖，
     * 换回原服务器时指纹解锁必然失败。分键存储后，每台服务端各自记住自己的密码；
     * 新服务器首次进入时没有对应密文 → 自然回退到密码输入，输入一次后才会启用指纹。
     */
    internal fun vaultPwKey(): String = VaultSession.passwordKey()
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
