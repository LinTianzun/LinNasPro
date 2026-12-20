package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.share.ShareFile
import com.linnaspro.app.share.ShareIntake
import com.linnaspro.app.share.SharePayload
import com.linnaspro.app.ui.share.SharePhase
import com.linnaspro.app.ui.share.ShareReceiverActions
import com.linnaspro.app.ui.share.ShareReceiverData
import com.linnaspro.app.ui.share.ShareReceiverScreen
import com.linnaspro.app.ui.share.ShareReceiverState
import com.linnaspro.app.ui.share.ShareTarget
import com.linnaspro.app.ui.share.ShareTargetLogic
import com.linnaspro.app.ui.transfers.RowText
import com.linnaspro.app.upload.UploadService
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 系统分享入口:相册 / 文件管理器 / 其他 App 把文件或文字「分享到 LinNasPro」。
 *
 * 只做「分享进来」,不改动 App 向外分享的行为。历史实现是透明窗口 + `Sheet`
 * 底部弹层 + `AlertDialog` 进度(页面由代码拼 View,没有 XML 布局);现在渲染换成
 * 整页 Compose(见 [ShareReceiverScreen]),本类只保留数据与 IO:
 *
 *  - intent 解析(`EXTRA_STREAM` / `EXTRA_TEXT` / ClipData 归并)与 ContentResolver 查询;
 *  - 纯文字 → 直接发到对话空间;
 *  - 文件   → 发到对话空间(分块上传后合并为一条消息),或加入后台上传队列;
 *  - 未连接 / 未登录 → 提示并跳转登录页,不静默失败;
 *  - 上传中可取消:停止分块循环并放弃正在上传的会话。
 *
 * 状态全部写进 [ShareReceiverState],行为与原实现逐条对齐(见 README / 提交说明)。
 */
class ShareReceiverActivity : ComponentActivity() {

    companion object {
        private const val STATE_DISPATCHED = "share_dispatched"
    }

    private val client = LinNasProClient()
    private lateinit var state: ShareReceiverState
    private var dispatched = false
    private var workJob: Job? = null
    private var inFlight: LinNasProClient.UploadControl? = null

    /** 当次拉到的库列表(选择器回库列表层时不必重新请求)。 */
    private var cachedLibs: List<Library> = emptyList()

    /** 库列表是否已成功拉过一次;false 时回库列表层要重新请求。 */
    private var libsLoaded = false

    /** 用户点了取消:后台任务收尾时不再弹错误、也不再覆盖已经回到的待发送态。 */
    @Volatile
    private var cancelRequested = false

    private val actions = ShareReceiverActions(
        close = { exitPage() },
        openLogin = {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        },
        selectTarget = { target ->
            state.selectTarget(target)
            if (target == ShareTarget.STORAGE) resolveDirIfNeeded()
        },
        openTargetPicker = {
            state.openPicker()
            loadPickerLibs()
        },
        closeTargetPicker = { state.closePicker() },
        pickerEnter = { vpath -> loadPickerDir(vpath) },
        pickerUp = { upPickerDir() },
        pickerRetry = { retryPicker() },
        pickerConfirm = { confirmPickerDir() },
        removeFile = { uri -> state.removeFile(uri) },
        start = { beginDispatch() },
        cancelWork = { requestCancel() },
        retry = { beginDispatch() },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)

        // 进程重建时不再重复解析 / 入队:动作一旦派发过就直接结束。
        dispatched = savedInstanceState?.getBoolean(STATE_DISPATCHED) == true
        if (dispatched) {
            finish()
            return
        }

        val payload = parsePayload(intent)
        if (payload.isEmpty) {
            toast(getString(R.string.ui_nothing_to_share))
            finish()
            return
        }
        state = ShareReceiverState(
            initialFiles = ShareReceiverData.fileRows(payload.files),
            text = payload.text,
            // 评审安全 #18:文字只能由别的 App 分享进来,一律标注来源。
            textFromOtherApp = payload.text.isNotBlank(),
        )
        if (!connected()) state.requireLogin()
        setContent {
            LinNasTheme {
                ShareReceiverScreen(state = state, actions = actions)
            }
        }
        // 系统返回键与顶栏返回一致:上传中先确认;选择器里先退回接收页。
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (state.pickerVisible) state.closePicker() else exitPage()
            }
        })
        // 目标目录只影响「上传到存储库」,提前解析好供目标卡展示。
        if (connected()) resolveDirIfNeeded()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_DISPATCHED, dispatched)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        // 与旧实现一致:页面销毁即停止上传协程(不额外保留后台会话)。
        workJob?.cancel()
        workJob = null
        inFlight?.cancelled = true
        inFlight = null
        super.onDestroy()
    }

    /** 顶栏返回 / 系统返回:上传中先弹确认,其余情况直接结束页面。 */
    private fun exitPage() {
        if (state.phase == SharePhase.WORKING) state.askCancel() else finish()
    }

    /** 多用户模式必须有会话;单用户模式只要求已填服务器地址。 */
    private fun connected(): Boolean =
        ServerConfig.baseUrl.isNotBlank() &&
            (!ServerConfig.multiUser || ServerConfig.sessionToken.isNotBlank())

    // ---- 目标目录 ----

    /**
     * 解析本次的保存目录,优先级:
     * 1. 用户上次手选的目录(`Prefs`,键 `share_target_dir`),且仍在可写库内、`ls` 成功;
     * 2. 自动回落 [ShareTargetLogic.fallbackDir]:最近上传目录 → 第一个可写库根;
     * 3. 无可用目录 → 空串(UI 显示「自动选择」并提示原因)。
     *
     * 注意:[LinNasProClient.libs] 内部吞异常返回空列表,拉库失败与「没有库」在这里
     * 无法区分;两者都走回落,目标卡的解析失败提示由 [resolveDirIfNeeded] 覆盖。
     */
    private suspend fun resolveTarget(): ShareTargetLogic.ResolvedTarget {
        val libs = client.libs()
        cachedLibs = libs
        libsLoaded = true
        val recents = FavoritesStore.recents(this).filter { it.isDir }.map { it.vpath }
        val fallback = ShareTargetLogic.fallbackDir(recents, libs)
        val remembered = Prefs.get(ShareTargetLogic.PREF_KEY_SHARE_TARGET_DIR, "")
        val usable = ShareTargetLogic.isWritableTarget(remembered, libs) && dirExists(remembered)
        return ShareTargetLogic.ResolvedTarget(
            dir = ShareTargetLogic.chooseInitialDir(remembered, usable, fallback),
            libs = libs,
        )
    }

    /** 目录有效性:列表接口成功即视为可用(不存在 / 无权限会抛异常)。 */
    private fun dirExists(vpath: String): Boolean {
        val path = ShareTargetLogic.normalizeVpath(vpath)
        if (path.isEmpty()) return false
        return runCatching { client.ls(path) }.isSuccess
    }

    /** 解析目标目录(失败时留空并记录原因,不静默吞异常)。 */
    private fun resolveDirIfNeeded() {
        if (state.dir.isNotBlank() || state.dirLoading) return
        if (!connected()) {
            state.applyDir("")
            state.applyDirError(RowText.Res(R.string.share_target_dir_failed))
            return
        }
        state.markDirLoading()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { resolveTarget() } }
            result.fold(
                onSuccess = { resolved ->
                    state.applyLibs(resolved.libs)
                    state.applyDir(resolved.dir)
                    state.applyDirError(
                        if (resolved.dir.isBlank()) {
                            RowText.Res(R.string.ui_no_writable_library_check_the)
                        } else {
                            null
                        },
                    )
                },
                onFailure = {
                    state.applyDir("")
                    state.applyDirError(RowText.Res(R.string.share_target_dir_failed))
                },
            )
        }
    }

    // ---- 选择保存位置 ----

    /**
     * 打开选择器后先拉可写库。
     *
     * [LinNasProClient.libs] 内部把网络异常吞成空列表,所以未配置服务器 / 未登录
     * 这类必然失败在这里提前拦成错误态,避免与「真的没有可写库」混在一起。
     */
    private fun loadPickerLibs() {
        state.beginPickerLoad("")
        if (!connected()) {
            state.pickerFailed(RowText.Res(R.string.share_target_pick_libs_failed))
            return
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.libs() } }
            result.fold(
                onSuccess = { libs ->
                    cachedLibs = libs
                    libsLoaded = true
                    state.applyLibs(libs)
                    state.applyPickerLibs(ShareTargetLogic.writableLibs(libs))
                },
                onFailure = {
                    state.pickerFailed(RowText.Res(R.string.share_target_pick_libs_failed))
                },
            )
        }
    }

    /** 逐级浏览:传入完整虚拟路径(库根或更深),只列文件夹。 */
    private fun loadPickerDir(vpath: String) {
        val path = ShareTargetLogic.normalizeVpath(vpath)
        if (path.isEmpty()) {
            showPickerLibs()
            return
        }
        state.beginPickerLoad(path)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.ls(path) } }
            result.fold(
                onSuccess = { resp ->
                    // 过滤文件与排序在 state 里统一做,这里只交原始条目。
                    state.applyPickerFolders(resp.entries)
                },
                onFailure = {
                    state.pickerFailed(RowText.Res(R.string.share_target_pick_failed))
                },
            )
        }
    }

    /** 回上一级:库根再上一级回到库列表(用缓存,不重复请求)。 */
    private fun upPickerDir() {
        val parent = ShareTargetLogic.parentVpath(state.pickerPath)
        if (parent.isEmpty()) {
            showPickerLibs()
        } else {
            loadPickerDir(parent)
        }
    }

    /**
     * 展示已缓存的库列表层:只有本次还没成功拉过库才重新请求,
     * 已经拉到「零个可写库」时直接展示空态,避免在上一级里反复打转。
     */
    private fun showPickerLibs() {
        if (libsLoaded) {
            state.applyPickerLibs(ShareTargetLogic.writableLibs(cachedLibs))
        } else {
            loadPickerLibs()
        }
    }

    /** 重试当前层:库列表层重拉库,目录层重列目录。 */
    private fun retryPicker() {
        if (state.pickerAtLibs) loadPickerLibs() else loadPickerDir(state.pickerPath)
    }

    /**
     * 确认当前目录:写本地偏好 + 更新目标卡;目录在上传时直接使用,不再自动覆盖。
     *
     * 校验在进入页面 / 浏览时已经做过(库可写 + `ls` 成功);这里只拒绝空路径。
     */
    private fun confirmPickerDir() {
        val dir = ShareTargetLogic.normalizeVpath(state.pickerPath)
        if (!ShareTargetLogic.canUseDir(dir)) return
        Prefs.set(ShareTargetLogic.PREF_KEY_SHARE_TARGET_DIR, dir)
        state.applyDir(dir)
        state.applyDirError(null)
        state.closePicker()
    }

    // ---- 派发 ----

    /** 底部主按钮 / 重试:按当前目标开始一次发送。 */
    private fun beginDispatch() {
        // 重试时 phase 已是 ERROR,可以再次进入;重复点击由 WORKING 挡住。
        if (state.phase == SharePhase.WORKING) return
        val files = state.shareFiles()
        val text = state.text
        val target = state.target
        dispatched = true
        cancelRequested = false
        when (target) {
            ShareTarget.SPACE -> if (files.isEmpty()) sendTextOnly(text) else startSpaceSend(text, files)
            ShareTarget.STORAGE -> startStorageUpload(files)
        }
    }

    // ---- 对话空间 ----

    private fun startSpaceSend(text: String, files: List<ShareFile>) {
        state.beginWorking()
        val total = files.size
        workJob = lifecycleScope.launch {
            var control: LinNasProClient.UploadControl? = null
            inFlight = null
            val ids = mutableListOf<String>()
            var completed = 0L
            var knownTotal = 0L
            try {
                files.forEachIndexed { idx, item ->
                    val prepared = withContext(Dispatchers.IO) { prepare(item) }
                    knownTotal += prepared.size
                    val label = ShareReceiverData.progressLabel(idx + 1, total, prepared.name)
                    runOnUiThread {
                        state.progress(
                            label,
                            ShareReceiverData.fraction(completed, 0, knownTotal),
                            ShareReceiverData.bytesText(completed, 0, knownTotal),
                        )
                    }
                    val ctrl = LinNasProClient.UploadControl()
                    control = ctrl
                    inFlight = ctrl
                    try {
                        val att = withContext(Dispatchers.IO) {
                            client.spaceUpload(
                                streamFactory = prepared.open,
                                size = prepared.size,
                                name = prepared.name,
                                mime = item.mime,
                                onProgress = { sent ->
                                    runOnUiThread {
                                        state.progress(
                                            label,
                                            ShareReceiverData.fraction(completed, sent, knownTotal),
                                            ShareReceiverData.bytesText(completed, sent, knownTotal),
                                        )
                                    }
                                },
                                control = ctrl,
                            )
                        }
                        ids += att.id
                        completed += prepared.size
                        inFlight = null
                    } finally {
                        prepared.cleanup()
                    }
                }
                val clientId = UUID.randomUUID().toString()
                withContext(Dispatchers.IO) { client.spaceSend(text, ids, clientId) }
                if (cancelRequested) return@launch
                workJob = null
                toast(getString(R.string.ui_sent_to_the_space))
                finish()
            } catch (e: Exception) {
                if (cancelRequested) return@launch
                workJob = null
                // 正在上传的分块会话可以放弃;已完成但未随消息发送的附件目前
                // 没有单独的删除接口,只能留给服务端按对话空间保留期清理。
                val uploadId = control?.uploadId
                if (uploadId != null) {
                    withContext(Dispatchers.IO) { runCatching { client.abortUpload(uploadId) } }
                }
                state.fail(getString(R.string.share_send_failed, readable(e)))
            }
        }
    }

    private fun sendTextOnly(text: String) {
        state.beginWorking()
        workJob = lifecycleScope.launch {
            try {
                val clientId = UUID.randomUUID().toString()
                withContext(Dispatchers.IO) { client.spaceSend(text, emptyList(), clientId) }
                if (cancelRequested) return@launch
                workJob = null
                toast(getString(R.string.ui_sent_to_the_space))
                finish()
            } catch (e: Exception) {
                if (cancelRequested) return@launch
                workJob = null
                state.fail(getString(R.string.share_send_failed, readable(e)))
            }
        }
    }

    /** 未知大小必须先落到缓存才能分块上传;已知大小全程流式读取。 */
    private fun prepare(item: ShareFile): Prepared {
        val uri = Uri.parse(item.uri)
        if (item.size > 0) {
            return Prepared(item.name, item.size, {
                contentResolver.openInputStream(uri) ?: throw IOException(getString(R.string.ui_couldn_t_read_the_file))
            }, {})
        }
        val tmp = File(cacheDir, "share-${System.currentTimeMillis()}-${item.name.replace('/', '_')}")
        try {
            val input = contentResolver.openInputStream(uri) ?: throw IOException(getString(R.string.ui_couldn_t_read_the_file))
            input.use { source -> tmp.outputStream().use { source.copyTo(it) } }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
        return Prepared(item.name, tmp.length(), { tmp.inputStream() }, { tmp.delete() })
    }

    private class Prepared(
        val name: String,
        val size: Long,
        val open: () -> InputStream,
        val cleanup: () -> Unit,
    )

    // ---- 存储库上传队列 ----

    private fun startStorageUpload(files: List<ShareFile>) {
        state.beginWorking()
        workJob = lifecycleScope.launch {
            try {
                // 用户选过目录就直接用,只有还没解析出来才回落到自动选择。
                val dir = state.dir.ifBlank {
                    withContext(Dispatchers.IO) { runCatching { resolveTarget().dir }.getOrDefault("") }
                }
                if (dir.isBlank()) {
                    if (cancelRequested) return@launch
                    workJob = null
                    state.fail(getString(R.string.ui_no_writable_library_check_the))
                    return@launch
                }
                state.applyDir(dir)
                files.forEach { f ->
                    val uri = Uri.parse(f.uri)
                    // 评审 P2:系统分享给的 URI 授权默认只在本进程有效,上传却在后台服务里跑;
                    // 不持久化就会在服务里 SecurityException(前台看起来"已加入队列"但必失败)。
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                    UploadService.startUpload(
                        this@ShareReceiverActivity, uri, f.name, f.size, dir,
                    )
                }
                if (cancelRequested) return@launch
                workJob = null
                toast(getString(R.string.ui_added_to_the_upload_queue))
                finish()
            } catch (e: Exception) {
                if (cancelRequested) return@launch
                workJob = null
                state.fail(getString(R.string.share_queue_failed, readable(e)))
            }
        }
    }

    // ---- 取消 ----

    /** 取消进行中的上传:停分块循环 + 回到待发送态 + 放弃服务端会话。 */
    private fun requestCancel() {
        if (cancelRequested) return
        cancelRequested = true
        val control = inFlight
        inFlight = null
        control?.cancelled = true
        val job = workJob
        workJob = null
        job?.cancel()
        state.backToReady()
        val uploadId = control?.uploadId
        if (!uploadId.isNullOrBlank()) {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { runCatching { client.abortUpload(uploadId) } }
            }
        }
    }

    // ---- intent 解析 ----

    @Suppress("DEPRECATION")
    private fun parsePayload(intent: Intent?): SharePayload {
        if (intent == null) return SharePayload("", emptyList())
        val extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val clipText = intent.clipData?.let { clip ->
            (0 until clip.itemCount).firstNotNullOfOrNull { i ->
                clip.getItemAt(i)?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }
        }.orEmpty()
        val text = extraText.ifBlank { clipText }

        val streams = when (val raw = intent.extras?.get(Intent.EXTRA_STREAM)) {
            null -> emptyList()
            is Uri -> listOf(raw.toString())
            is Iterable<*> -> raw.mapNotNull { (it as? Uri)?.toString() }
            is Array<*> -> raw.mapNotNull { (it as? Uri)?.toString() }
            else -> emptyList()
        }
        val clipUris = intent.clipData?.let { clip ->
            (0 until clip.itemCount).mapNotNull { clip.getItemAt(it)?.uri?.toString() }
        }.orEmpty()
        val fallbackMime = intent.type?.trim()?.takeIf { it.isNotEmpty() && it != "*/*" }
        val files = ShareIntake.mergeUris(streams, clipUris).mapNotNull { raw ->
            runCatching {
                val uri = Uri.parse(raw)
                val mime = runCatching { contentResolver.getType(uri) }.getOrNull()
                    ?: fallbackMime ?: "application/octet-stream"
                ShareFile(
                    uri = raw,
                    name = ShareIntake.fallbackName(queryDisplayName(uri), raw),
                    size = querySize(uri),
                    mime = mime,
                )
            }.getOrNull()
        }
        return SharePayload(text, files)
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && !c.isNull(i)) c.getString(i) else null
            } else null
        }
    }.getOrNull()

    /** 查询不到时返回 -1(未知),交给上传服务 / 缓存兜底。 */
    private fun querySize(uri: Uri): Long {
        val fromProvider = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.SIZE)
                    if (i >= 0 && !c.isNull(i)) c.getLong(i) else -1L
                } else -1L
            } ?: -1L
        }.getOrDefault(-1L)
        if (fromProvider > 0) return fromProvider
        return runCatching {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0) afd.length else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    // ---- 小工具 ----

    private fun readable(e: Exception): String =
        ErrorText.reason(this, e)

    private fun toast(msg: String) = Snack.show(msg)
}