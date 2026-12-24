package com.linnaspro.app.ui.tabs

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.linnaspro.app.backupCommand
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.linnaspro.app.OfflineDownloader
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.OfflineStore
import com.linnaspro.app.R
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.SpeedMeter
import com.linnaspro.app.transfer.TransferService
import com.linnaspro.app.TransferStore
import com.linnaspro.app.UiPrefs
import com.linnaspro.app.upload.UploadService
import com.linnaspro.app.FileKinds
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.data.ServerTask
import com.linnaspro.app.ui.transfers.RowAction
import com.linnaspro.app.ui.transfers.TransferActions
import com.linnaspro.app.ui.transfers.TransferScreen
import com.linnaspro.app.ui.transfers.TransferScreenState
import com.linnaspro.app.ui.transfers.TransferSection
import com.linnaspro.app.ui.transfers.TransferStats
import com.linnaspro.app.ui.transfers.TransferUiData
import com.linnaspro.app.ui.transfers.UploadInput
import com.linnaspro.app.cancelTask
import com.linnaspro.app.parseTaskStreamFrame
import com.linnaspro.app.pauseTask
import com.linnaspro.app.removeTask
import com.linnaspro.app.resumeTask
import com.linnaspro.app.taskStream
import okhttp3.Call
import java.io.File

/**
 * Phase A3b:传输 Tab 的数据装配(上传 / 离线缓存 / 下载 / 服务端任务)与全部管理动作。
 *
 * v1.9.66 起整页改为 Jetpack Compose(见 `ui/transfers/TransferScreen`):本类不再碰任何
 * 行视图,只把任务数据映射成行模型(纯函数在 `ui/transfers/TransferUiData`)写进
 * [TransferScreenState],再把行内动作派发回各服务。保留的行为:
 *  - 每秒轮询的入口 [refresh](原 `poller` → `refreshTransfers`);
 *  - 行模型快照去重(值没变就不写 state,1Hz 刷新不会引发整页重组);
 *  - 下载入队、打开、删除(含 SAF / FileProvider / 私有目录三种删除路径)、离线缓存的播放 / 另存 / 移除。
 *
 * 只依赖 [TabHost] 提供的跨 Tab 能力(播放器、播放列表、切 Tab、下载目录选择、Toast)。
 */
class TransferTabController(
    private val host: TabHost,
    /** 宿主告知「传输 Tab 当前可见」;不可见时跳过渲染(与原 poller 的 currentTab 判断一致)。 */
    private val shouldRefresh: () -> Boolean = { true },
) {

    /** 整页 Compose 状态:控制器只写「映射好的行模型」,值不变不写 → 1Hz 轮询不引发重组。 */
    private val screenState = TransferScreenState()

    /** 行模型只带稳定 key(可比较、可去重),动作回调时再用 key 回查原始数据。 */
    private val offlineByKey = mutableMapOf<String, OfflineStore.Item>()
    private val downloadByKey = mutableMapOf<String, TransferStore.Item>()

    /** Compose 页的全部交互入口:行内动作按「分区 + 行 key + 语义动作」回派给本控制器。 */
    private val actions = TransferActions(
        onRowAction = { section, key, action -> onRowAction(section, key, action) },
        onOpenBackup = { openBackup() },
        onOpenBackupFromBanner = { openBackup() },
        onOpenDownloadDir = { host.showDownloadDirDialog() },
        onClearFinished = {
            UploadService.clearFinished()
            refresh()
        },
        onToggleFinishedTasks = {
            showFinishedTasks = !showFinishedTasks
            screenState.showFinished = showFinishedTasks
            renderServerTasksIfChanged()
        },
    )

    private var serverTasks: List<ServerTask> = emptyList()
    /** 是否把「已完成 / 失败 / 取消」的服务端任务也列出来(默认折叠,避免堆满整屏)。 */
    private var showFinishedTasks = false
    /** 列表内容快照(id+进度+状态+标题);只有真正变化才重算行模型。 */
    private var serverTaskSnapshot: String? = null
    /** SSE 订阅:Call 用于从别的线程关闭阻塞读,Job 跟随 host.scope(页面销毁即取消)。 */
    @Volatile
    private var streamCall: Call? = null
    private var streamJob: Job? = null
    /** 列表下拉去重:同一时刻只允许一个请求在飞,期间的帧只记一笔「稍后再拉」。 */
    private var taskFetching = false
    private var taskFetchPending = false

    private val uploadSpeeds = mutableMapOf<String, SpeedMeter>()
    /** 下载 / 离线任务最近一次非零速度,用于空闲、暂停与完成后的持续展示。 */
    private val downloadSpeeds = mutableMapOf<String, Long>()
    private val offlineSpeeds = mutableMapOf<String, Long>()

    // Phase A3c:每秒轮询收进本控制器(原 MainActivity.poller),随 onResume/onPause 启停。
    private val handler = Handler(Looper.getMainLooper())
    /** B4:轮询是否处于「该跑」的状态(仅在传输 Tab 可见时为 true)。 */
    private var polling = false
    private val poller = object : Runnable {
        override fun run() {
            if (!polling) return
            if (shouldRefresh()) refresh() else stopTaskStream()
            handler.postDelayed(this, 1000)
        }
    }

    private val ctx get() = host.context

    fun bind(root: View) {
        val compose = root.findViewById<ComposeView>(R.id.transfers_compose) ?: return
        screenState.backupSub = backupSubtitle()
        screenState.downloadDir = downloadDirName()
        // 与媒体页同一条收敛路径:XML 只剩一个容器,整页交给 Compose;页面销毁时释放组合。
        compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        compose.setContent {
            LinNasTheme {
                TransferScreen(
                    state = screenState,
                    actions = actions,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        bindCmdBanner()
    }

    /**
     * v6 #2:Web 端在任务中心暂停了本机备份后,传输页顶部显示提示条。
     * 数据取 GET /api/backup/command 的 control 字段(paused / resume / retry / none),
     * 请求失败时静默隐藏,不影响原有传输列表。
     */
    private fun bindCmdBanner() {
        host.launch {
            val control = runCatching {
                withContext(Dispatchers.IO) { host.repo.raw.backupCommand().control }
            }.getOrDefault("")
            screenState.cmdPaused = control == "paused"
        }
    }

    /** v1.9.32 传输页最上方「备份与恢复」入口卡:一行状态 + 点击进详情。 */
    private fun backupSubtitle(): String {
        val result = BackupConfig.lastResult(ctx)
        val count = BackupConfig.uploadedCount(ctx)
        return if (!BackupConfig.enabled(ctx) && count == 0) {
            ctx.getString(R.string.backup_entry_sub)
        } else {
            ctx.getString(R.string.backup_entry_sub_state, result, count)
        }
    }

    /** 下载保存位置(空串 = 还没选过,Compose 行只显示标题)。 */
    private fun downloadDirName(): String = UiPrefs.downloadTreeName(ctx)

    /** 下载目录选完 / 重置后由宿主调用,刷新 Compose 行里的目录名。 */
    fun refreshDownloadDir() {
        screenState.downloadDir = downloadDirName()
    }

    /** 备份入口:跳独立的「备份与恢复」页(提示条与入口卡同一落点)。 */
    private fun openBackup() {
        ctx.startActivity(Intent(ctx, com.linnaspro.app.ui.backup.BackupActivity::class.java))
    }

    /** 开始每秒轮询(在 onResume 调用;幂等,先移除旧回调)。 */
    fun startPolling() {
        polling = true
        handler.removeCallbacks(poller)
        handler.post(poller)
    }

    /** 停止每秒轮询(在 onPause 调用)。 */
    fun stopPolling() {
        polling = false
        handler.removeCallbacks(poller)
        stopTaskStream()
    }

    /** 上一轮 Room 取数是否还在路上;避免慢盘上请求叠加。 */
    private var dbRefreshing = false

    /** 每秒轮询入口(原 poller 只在本 Tab 可见时调用)。 */
    fun refresh() {
        // 上传任务在 UploadService.progress(内存 Map),直接渲染,不碰磁盘。
        renderUploads()
        // 离线 / 下载两段要查 Room。原来每秒在刷新回调里直接查库(OfflineStore.all /
        // TransferStore.all 内部都是 runBlocking),等于每秒在主线程上阻塞两次 SQLite;
        // 改为 IO 线程取数、回主线程装配行模型,并用 dbRefreshing 防重入(慢盘不叠加)。
        if (!dbRefreshing) {
            dbRefreshing = true
            host.launch {
                try {
                    val offs = withContext(Dispatchers.IO) { OfflineStore.all(ctx) }
                    val downloads = withContext(Dispatchers.IO) { TransferStore.all(ctx) }
                    renderOffline(offs)
                    renderDownloads(downloads)
                    // 行数刚变过,统计卡立即跟上,不用等下一次 1Hz 轮询。
                    updateStatusCard()
                } finally {
                    dbRefreshing = false
                }
            }
        }
        // v1.9.57:服务端任务段回来了,但数据源从 5s 轮询换成 SSE(/api/tasks/stream)
        ensureTaskStream()
        updateStatusCard()
    }

    /**
     * 拉一次完整任务列表(GET /api/tasks)。SSE 每帧都会触发,这里做「单飞 + 合并」:
     * 请求在飞时只记 pending,回来后立刻再拉一次,既跟上进度又不至于打爆服务端。
     * [force] 用于首帧 / 重连 / 控制接口返回后,跳过「Tab 可见」判定。
     */
    private fun fetchServerTasks(force: Boolean = false) {
        if (!force && !shouldRefresh()) return
        if (taskFetching) {
            taskFetchPending = true
            return
        }
        taskFetching = true
        host.launch {
            try {
                serverTasks = host.repo.serverTasks()
                renderServerTasksIfChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 服务端不可达时保留上次结果;断流重连(3s)时会再拉一次
            } finally {
                taskFetching = false
                if (taskFetchPending) {
                    taskFetchPending = false
                    fetchServerTasks(force = true)
                }
            }
        }
    }

    /**
     * 保证有且只有一条 SSE 订阅(GET /api/tasks/stream),由 [refresh] 每秒幂等调用。
     *
     * 生命周期:只在传输 Tab 可见([shouldRefresh])时连着;切走 / onPause / 页面销毁时
     * 由 [stopTaskStream] 取消 [Call],阻塞中的读流立刻返回,循环退出并随 host.scope 结束。
     *
     * 重试:服务端重启、网络切换、老服务端没有该接口都会断流,统一 3s 后重连
     * (服务端自己也下发 `retry: 3000`)。每次重连前先拉一次列表,所以就算 SSE 永远连不上,
     * 也会退化成「3s 轮询」而不是一片空白。
     */
    private fun ensureTaskStream() {
        if (!shouldRefresh()) return
        if (streamJob?.isActive == true) return
        val job = host.scope.launch {
            while (isActive && shouldRefresh()) {
                fetchServerTasks(force = true)
                try {
                    withContext(Dispatchers.IO) {
                        host.repo.raw.taskStream(onCall = { streamCall = it }) { frame ->
                            onTaskFrame(frame)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 断流 / 服务端不支持:走下面统一 3s 重试
                } finally {
                    streamCall = null
                }
                if (!isActive || !shouldRefresh()) break
                delay(3000)
            }
        }
        // 页面销毁(scope 取消)时协程会被取消,但阻塞中的 socket 读不会自己醒来:
        // 完成回调里补一次 cancel,免得 IO 线程卡到读超时(60s)。
        job.invokeOnCompletion {
            if (streamJob === job) {
                streamCall?.cancel()
                streamCall = null
                streamJob = null
            }
        }
        streamJob = job
    }

    /** 关闭 SSE 订阅(切走 / onPause / 销毁前):先取消 Call 让阻塞读立刻返回,再取消协程。 */
    private fun stopTaskStream() {
        streamCall?.cancel()
        streamCall = null
        streamJob?.cancel()
        streamJob = null
    }

    /**
     * SSE 帧:`remove` 本地删一行;`update` 若带任务快照(服务端 1.18.9+)就地替换该行,
     * 进度条每次推送都即时更新,不再每帧拉一次 `/api/tasks`。
     *
     * 老服务端(没有 `task` 字段)保持原来的 refetch 兜底,行为不变。
     */
    private fun onTaskFrame(frame: String) {
        val event = parseTaskStreamFrame(frame) ?: return
        host.scope.launch {
            val snapshot = event.task
            when {
                event.type == "remove" -> {
                    if (serverTasks.any { it.id == event.id }) {
                        serverTasks = serverTasks.filterNot { it.id == event.id }
                        renderServerTasksIfChanged()
                    }
                }
                snapshot != null -> {
                    val idx = serverTasks.indexOfFirst { it.id == snapshot.id }
                    serverTasks = if (idx >= 0) {
                        serverTasks.toMutableList().also { it[idx] = snapshot }
                    } else {
                        // 首次见到的任务(例如在别的客户端创建):插到最前,与 /api/tasks 的倒序一致。
                        listOf(snapshot) + serverTasks
                    }
                    renderServerTasksIfChanged()
                }
                else -> fetchServerTasks(force = true)
            }
        }
    }

    /** 内容快照变了才重算行模型(id+进度+状态+标题),否则每秒几十帧也只是空转比较。 */
    private fun renderServerTasksIfChanged() {
        val snap = serverTasks.joinToString("\n") {
            "${it.id}|${it.doneBytes}|${it.totalBytes}|${it.state}|${it.title}|${it.error}"
        } + "|all=" + showFinishedTasks
        if (snap == serverTaskSnapshot) return
        serverTaskSnapshot = snap
        val rows = TransferUiData.serverRows(serverTasks, includeFinished = showFinishedTasks)
        if (screenState.serverTasks != rows) screenState.serverTasks = rows
    }

    /**
     * 行内动作:先按服务端状态机本地乐观更新一行(点击立刻生效),再调接口。
     * 失败时 Toast 服务端提示(409「当前状态不可暂停」等)并强制重拉列表回滚。
     */
    private fun runTaskCommand(id: String, action: TaskAction) {
        val index = serverTasks.indexOfFirst { it.id == id }
        if (index >= 0) {
            val old = serverTasks[index]
            val next = when (action) {
                TaskAction.Pause -> old.copy(state = "paused")
                TaskAction.Resume -> old.copy(state = "pending")
                TaskAction.Cancel -> old.copy(state = "canceled")
                TaskAction.Remove -> null
            }
            serverTasks = if (next == null) {
                serverTasks.filterNot { it.id == id }
            } else {
                serverTasks.toMutableList().also { it[index] = next }
            }
            renderServerTasksIfChanged()
        }
        host.launch {
            val error = try {
                withContext(Dispatchers.IO) {
                    when (action) {
                        TaskAction.Pause -> host.repo.raw.pauseTask(id)
                        TaskAction.Resume -> host.repo.raw.resumeTask(id)
                        TaskAction.Cancel -> host.repo.raw.cancelTask(id)
                        TaskAction.Remove -> host.repo.raw.removeTask(id)
                    }
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            if (error == null) {
                val toast = when (action) {
                    TaskAction.Pause -> R.string.transfer_paused_toast
                    TaskAction.Resume -> R.string.transfer_resumed_toast
                    TaskAction.Cancel -> R.string.transfer_cancelled
                    TaskAction.Remove -> 0
                }
                if (toast != 0) host.toast(ctx.getString(toast))
            } else {
                host.toast(ErrorText.friendlyText(ctx, error, R.string.detail_failed))
            }
            serverTaskSnapshot = null
            fetchServerTasks(force = true)
        }
    }

    /**
     * 行内动作派发:Compose 只传「分区 + 行 key + 语义动作」,具体落到哪个服务由这里决定。
     *
     * 服务端任务走 [runTaskCommand](带乐观更新与 Toast);上传 / 离线 / 下载分别调各自的
     * service,并像迁移前一样在动作后立刻 [refresh],不让 UI 等下一次 1s 轮询。
     */
    private fun onRowAction(section: TransferSection, key: String, action: RowAction) {
        when (section) {
            TransferSection.SERVER -> onServerAction(key, action)
            TransferSection.UPLOAD -> onUploadAction(key, action)
            TransferSection.OFFLINE -> onOfflineAction(key, action)
            TransferSection.DOWNLOAD -> onDownloadAction(key, action)
        }
    }

    private fun onServerAction(id: String, action: RowAction) {
        val command = when (action) {
            RowAction.PAUSE -> TaskAction.Pause
            RowAction.RESUME -> TaskAction.Resume
            RowAction.CANCEL -> TaskAction.Cancel
            RowAction.CLEAR, RowAction.REMOVE -> TaskAction.Remove
            else -> return
        }
        runTaskCommand(id, command)
    }

    private fun onUploadAction(id: String, action: RowAction) {
        if (UploadService.progress[id] == null) return
        when (action) {
            RowAction.PAUSE -> UploadService.pause(ctx, id)
            RowAction.RESUME, RowAction.RETRY -> UploadService.resume(ctx, id)
            // 删除:先取消在途并清服务端 .part,再从进度表移除;
            // 早期实现只 remove map,任务还在后台继续传,用户以为删掉了。
            RowAction.CANCEL, RowAction.CLEAR, RowAction.REMOVE, RowAction.DELETE -> {
                UploadService.remove(ctx, id)
                uploadSpeeds.remove(id)
            }
            else -> return
        }
        refresh()
    }

    private fun onOfflineAction(key: String, action: RowAction) {
        val o = offlineByKey[key] ?: return
        when (action) {
            RowAction.OPEN -> playOffline(o)
            RowAction.RESUME, RowAction.RETRY -> host.launch {
                if (!OfflineDownloader.resume(ctx, o.vpath, o.name, o.size)) {
                    host.toast(ctx.getString(R.string.ui_couldn_t_resume_offline_caching))
                }
                refresh()
            }
            RowAction.PAUSE -> {
                OfflineDownloader.pause(ctx, o.vpath)
                refresh()
            }
            RowAction.SAVE_AS -> exportOffline(o)
            RowAction.REMOVE, RowAction.DELETE -> confirmRemoveOffline(o)
            else -> return
        }
    }

    private fun onDownloadAction(key: String, action: RowAction) {
        val d = downloadByKey[key] ?: return
        when (action) {
            RowAction.OPEN -> openTransferFile(d)
            RowAction.RESUME -> host.launch {
                TransferService.resume(ctx, d.id)
                refresh()
            }
            RowAction.PAUSE -> host.launch {
                TransferService.pause(ctx, d.id)
                refresh()
            }
            RowAction.DELETE -> confirmDeleteDownload(d)
            RowAction.CANCEL -> host.launch {
                // 未完成的下载:只取消任务并移除记录(本地仅有 .part 临时文件,不涉及用户文件)
                TransferService.cancel(ctx, d.id)
                withContext(Dispatchers.IO) { TransferStore.remove(ctx, d.id) }
                refresh()
            }
            else -> return
        }
    }

    /** 上次 IO 取到的离线缓存条目数(避免在刷新回调里再查一次 Room)。 */
    private var lastOfflineCount = 0

    /** 上次渲染的 TransferService 下载行数。统计卡与下方「下载」分区同源,不再读系统 DownloadManager。 */
    private var lastDownloadsCount = 0

    /** 四源概览:活动任务数 + 每源条目数(总览卡)。 */
    private fun updateStatusCard() {
        val uploads = UploadService.progress.values.count {
            it.state == UploadService.ST_RUNNING || it.state == UploadService.ST_QUEUED ||
                it.state == UploadService.ST_PAUSED
        }
        val offline = lastOfflineCount
        // A-04:统计卡原来取 Downloads.tasks(系统 DownloadManager 的 linnas_dl 记录),
        // 那批记录只有「对话空间附件」在用,和下方按 TransferStore 渲染的下载列表不是同一批数据,
        // 所以会出现「传了 3 个文件卡片显示 0」或「卡片 2 而列表为空」。统一以 TransferStore 为准。
        val downloads = lastDownloadsCount
        val stats = TransferStats(uploads = uploads, downloads = downloads, offline = offline)
        if (screenState.stats != stats) screenState.stats = stats
    }

    /** 行内动作:与服务端 POST /api/tasks/pause|resume|cancel 及 DELETE /api/tasks/remove 一一对应。 */
    private enum class TaskAction { Pause, Resume, Cancel, Remove }

    // ---------- 上传区 ----------

    private fun renderUploads() {
        val tasks = UploadService.progress.values.toList()
        // 状态→文案/进度/按钮仍由 Phase A2a 的纯函数装配(可单测),这里只转成行模型入参。
        val inputs = tasks.map { t ->
            UploadInput(
                id = t.id,
                state = t.state,
                row = com.linnaspro.app.transfer.UploadRows.build(
                    t.name, t.state, t.sent, t.size,
                    uploadSpeeds.getOrPut(t.id) { SpeedMeter() },
                    System.currentTimeMillis(),
                ),
            )
        }
        uploadSpeeds.keys.retainAll(tasks.mapTo(HashSet()) { it.id })
        val rows = TransferUiData.uploadRows(inputs)
        if (screenState.uploads != rows) screenState.uploads = rows
    }

    // ---------- 离线缓存区 ----------

    private fun renderOffline(offs: List<OfflineStore.Item>) {
        // 速度文案必须逐条先算出来:offlineSpeedText 会把最近一次速度记进 offlineSpeeds,
        // 漏掉它暂停中的速度文案会冻住。
        val speeds = offs.map { offlineSpeedText(it) }
        offlineSpeeds.keys.retainAll(offs.mapTo(HashSet()) { it.vpath })
        // 行模型只带稳定 key,动作回调时再用 key 回查原始数据;
        // 行模型相等(snapshot 语义)就不写 state,1Hz 轮询不会引发重组。
        offlineByKey.clear()
        offs.forEach { offlineByKey[it.vpath] = it }
        lastOfflineCount = offs.size
        val rows = TransferUiData.offlineRows(offs, speeds, UiPrefs.downloadTreeName(ctx))
        if (screenState.offline != rows) screenState.offline = rows
    }

    // ---------- 下载区 ----------

    private fun renderDownloads(downloads: List<TransferStore.Item>) {
        lastDownloadsCount = downloads.size
        // 速度文案(含完成项按耗时算出的平均速度)与目标目录名一起参与行模型比较。
        val speeds = downloads.map { downloadSpeedText(it) }
        downloadSpeeds.keys.retainAll(downloads.mapTo(HashSet()) { it.id })
        downloadByKey.clear()
        downloads.forEach { downloadByKey[it.id] = it }
        val rows = TransferUiData.downloadRows(downloads, speeds, UiPrefs.downloadTreeName(ctx))
        if (screenState.downloads != rows) screenState.downloads = rows
    }

    /**
     * 下载行速度文案:任务存在期间持续展示。
     * 进行中 / 排队 / 暂停显示最近一次速度(没有采样时退化为 0 KB/s);
     * 完成后显示按总耗时计算的平均速度。
     */
    private fun downloadSpeedText(d: TransferStore.Item): String {
        if (d.speedBps > 0) downloadSpeeds[d.id] = d.speedBps
        val last = downloadSpeeds[d.id] ?: 0L
        return when (d.state) {
            TransferStore.ST_CANCELLED, TransferStore.ST_FAILED -> ""
            TransferStore.ST_DONE -> {
                val elapsed = d.updatedAt - d.createdAt
                val avg = if (d.total > 0 && elapsed > 500) d.total * 1000 / elapsed else last
                if (avg > 0) ctx.getString(R.string.ui_average) + SpeedMeter.format(avg) else ""
            }
            else -> {
                val bps = if (d.speedBps > 0) d.speedBps else last
                if (bps > 0) SpeedMeter.format(bps) else "0 KB/s"
            }
        }
    }

    /** 离线缓存行速度文案:缓存中 / 暂停持续显示最近速度,完成或失败后隐藏。 */
    private fun offlineSpeedText(o: OfflineStore.Item): String {
        if (o.speedBps > 0) offlineSpeeds[o.vpath] = o.speedBps
        if (o.status == OfflineStore.ST_DONE || o.status == OfflineStore.ST_FAILED) return ""
        val bps = if (o.speedBps > 0) o.speedBps else offlineSpeeds[o.vpath] ?: 0L
        return if (bps > 0) SpeedMeter.format(bps) else "0 KB/s"
    }

    // ---------- 下载入队 / 打开 ----------

    /** v1.8.0 统一入队下载:走 TransferService(可暂停/续传/重试,保存到用户选的目录)。 */
    fun startDownload(url: String, name: String, kind: String) {
        val item = TransferStore.Item(
            id = java.util.UUID.randomUUID().toString(),
            title = name,
            url = url,
            fileName = name,
            kind = kind,
            treeUri = UiPrefs.downloadTreeUri(ctx),
        )
        host.launch {
            TransferService.enqueue(ctx, item)
            val dest = UiPrefs.downloadTreeName(ctx).ifBlank { ctx.getString(R.string.ui_app_private_folder) }
            host.toast("开始下载 $name → $dest")
            host.selectTab(3)
            refresh()
        }
    }

    /** v1.8.0 打开已完成的下载文件(content:// 走系统查看器,file:// 走 FileProvider)。 */
    private fun openTransferFile(item: TransferStore.Item) {
        val uri = item.localUri.ifBlank { host.toast(ctx.getString(R.string.ui_no_files_available)); return }
        val mime = item.mime.ifBlank { "application/octet-stream" }
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(uri), mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            host.toast(ErrorText.reason(ctx, e))
        }
    }

    // ---------- 离线缓存:播放 / 另存 / 开关 ----------

    /** 离线缓存完成:直接播放本机文件(图片走系统查看器)。 */
    private fun playOffline(o: OfflineStore.Item) {
        // B5 补漏:离线缓存项的存在性是 Room 查询,必须进协程。
        host.launch {
            val f = withContext(Dispatchers.IO) { OfflineStore.localFile(ctx, o.vpath, touch = true) }
            if (f == null) { host.toast(ctx.getString(R.string.ui_the_cached_file_no_longer_2)); return@launch }
            val ext = o.name.substringAfterLast('.', "").lowercase()
            if (ext in FileKinds.IMAGE) { host.openOfflineGallery(o); return@launch }
            val (pl, idx) = host.playlistFor(o.vpath)
            host.startPlayer("file://" + f.absolutePath, o.name, o.vpath, null, pl, idx)
        }
    }

    /** 把应用内离线缓存另存到用户选的下载目录(SAF),方便在「文件」里找到。 */
    private fun exportOffline(o: OfflineStore.Item) {
        // B5 补漏:同上,查库放到 IO。
        host.launch {
            val src = withContext(Dispatchers.IO) { OfflineStore.localFile(ctx, o.vpath) }
            if (src == null) { host.toast(ctx.getString(R.string.ui_the_cached_file_no_longer)); return@launch }
            val tree = UiPrefs.downloadTreeUri(ctx)
            if (tree.isBlank()) {
                host.toast(ctx.getString(R.string.ui_choose_the_download_folder_first))
                host.showDownloadDirDialog()
                return@launch
            }
            val ok = copyToDownloadTree(tree, src, o.name)
            val where = UiPrefs.downloadTreeName(ctx).ifBlank { "下载目录" }
            host.toast(if (ok) "已另存到「$where」" else ctx.getString(R.string.ui_save_as_failed_please_retry))
        }
    }

    private fun copyToDownloadTree(treeUri: String, src: File, name: String): Boolean {
        return try {
            val tree = Uri.parse(treeUri)
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree)
            )
            val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, mimeOf(name), name)
                ?: return false
            ctx.contentResolver.openOutputStream(doc)?.use { out ->
                src.inputStream().use { it.copyTo(out) }
            } ?: return false
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            in FileKinds.VIDEO -> "video/*"
            in FileKinds.AUDIO -> "audio/*"
            in FileKinds.IMAGE -> "image/*"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    /** P1:离线缓存开关(缓存到手机 / 移除缓存)。由文件 Tab 的「更多」菜单调用。 */
    fun toggleOffline(vp: String, e: com.linnaspro.app.Entry) {
        // B5:状态查询 / 删除都放 IO,主线程只负责弹面板。
        host.launch {
            val item = withContext(Dispatchers.IO) { OfflineStore.get(ctx, vp) }
            when (item?.status) {
                OfflineStore.ST_DONE -> {
                    host.sheets.show {
                        ConfirmSheet(
                            ConfirmSheetState(
                                title = "移除离线缓存",
                                subtitle = "删除本机缓存的「${e.name}」?服务器上的文件不受影响。",
                                confirmLabel = "删除",
                                cancelLabel = "取消",
                                destructive = true,
                                onConfirm = {
                                    host.launch {
                                        // 若之前另存到了下载目录,SAF 副本也一并删除
                                        item?.savedUri?.takeIf { it.isNotBlank() }?.let { deleteLocalUri(it) }
                                        withContext(Dispatchers.IO) { OfflineStore.remove(ctx, vp) }
                                        host.toast(ctx.getString(R.string.ui_offline_cache_removed))
                                    }
                                },
                            ),
                            onDismiss = { host.sheets.dismiss() },
                        )
                    }
                }
                OfflineStore.ST_DOWNLOADING, OfflineStore.ST_PAUSED -> {
                    host.toast(ctx.getString(R.string.ui_already_offline_downloading_manage_it))
                    host.selectTab(3)
                }
                else -> {
                    if (OfflineDownloader.start(ctx, vp, e.name, e.size)) {
                        host.toast("开始离线缓存:${e.name}")
                        host.selectTab(3)
                    } else {
                        host.toast(ctx.getString(R.string.ui_couldn_t_start_offline_caching))
                    }
                }
            }
        }
    }

    // ---------- 本地文件删除 ----------

    /**
     * 删除传输记录对应的本地文件。
     *  - SAF 下载(content:// 由系统文档提供)直接用 DocumentsContract.deleteDocument;
     *  - 本应用 FileProvider 的 content:// 不支持 deleteDocument,映射回私有目录里的真实文件再删;
     *  - file:// 或纯路径用 File(path).delete()。
     * 返回是否真的删掉了文件(记录本身由调用方移除)。
     */
    fun deleteLocalUri(localUri: String): Boolean {
        if (localUri.isBlank()) return false
        val uri = Uri.parse(localUri)
        if (uri.scheme == "content") {
            val byDoc = runCatching {
                DocumentsContract.deleteDocument(ctx.contentResolver, uri)
            }.getOrDefault(false)
            if (byDoc) return true
            return runCatching {
                val f = fileProviderToFile(uri)
                f != null && f.isFile && f.delete()
            }.getOrDefault(false)
        }
        val path = if (uri.scheme == "file") uri.path else localUri
        if (path.isNullOrBlank()) return false
        return runCatching { File(path).let { it.isFile && it.delete() } }.getOrDefault(false)
    }

    /** 把本应用 FileProvider 的 content:// 映射回私有目录文件(根名见 res/xml/file_paths.xml)。 */
    private fun fileProviderToFile(uri: Uri): File? {
        if (uri.authority != "${ctx.packageName}.fileprovider") return null
        val segs = uri.pathSegments
        if (segs.size < 2) return null
        val rel = segs.drop(1).joinToString("/")
        val base = when (segs[0]) {
            "downloads" -> File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "Download")
            "offline" -> File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "offline")
            // 根路径是 Download/(v1.9.92 起收窄),URI 里不再带 Download 段。
            "internal" -> File(ctx.filesDir, "Download")
            // v1.9.92 起 cacheDir 只暴露这两个子目录;旧记录可能仍是 "cache" 根。
            "share", "update" -> ctx.cacheDir
            "cache" -> ctx.cacheDir
            else -> return null
        }
        return File(base, rel)
    }

    /** 删除一条下载(记录 + 本地文件),二次确认。 */
    private fun confirmDeleteDownload(d: TransferStore.Item) {
        host.sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = "删除「${d.title}」?",
                    subtitle = ctx.getString(R.string.ui_the_download_record_and_the),
                    confirmLabel = "删除",
                    cancelLabel = "取消",
                    destructive = true,
                    onConfirm = {
                        host.launch {
                            if (d.state != TransferStore.ST_DONE) TransferService.cancel(ctx, d.id)
                            deleteLocalUri(d.localUri)
                            // 私有目录下载中断留下的 .part 残留一起清掉
                            if (d.treeUri.isBlank()) {
                                val part = TransferService.partFile(ctx, d.fileName.ifBlank { d.title })
                                if (part.exists()) part.delete()
                            }
                            withContext(Dispatchers.IO) { TransferStore.remove(ctx, d.id) }
                            refresh()
                            host.toast("已删除")
                        }
                    },
                ),
                onDismiss = { host.sheets.dismiss() },
            )
        }
    }

    /** 删除一条离线缓存(记录 + offline 目录文件 + 可选 SAF 副本),二次确认。 */
    private fun confirmRemoveOffline(o: OfflineStore.Item) {
        val done = o.status == OfflineStore.ST_DONE
        host.sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = if (done) "移除离线缓存" else ctx.getString(R.string.ui_cancel_offline_cache),
                    subtitle = "「${o.name}」的本机缓存文件将被删除,服务器文件不受影响",
                    confirmLabel = if (done) "移除" else ctx.getString(R.string.ui_cancel_download),
                    cancelLabel = "取消",
                    destructive = true,
                    onConfirm = {
                        host.launch {
                            if (!done) OfflineDownloader.cancel(ctx, o.vpath)  // 内部已取消任务并移除记录
                            if (o.savedUri.isNotBlank()) deleteLocalUri(o.savedUri)
                            withContext(Dispatchers.IO) { OfflineStore.remove(ctx, o.vpath) }  // 删 offline 目录文件 + .part + 记录
                            refresh()
                            host.toast(ctx.getString(R.string.ui_cache_removed))
                        }
                    },
                ),
                onDismiss = { host.sheets.dismiss() },
            )
        }
    }
}
