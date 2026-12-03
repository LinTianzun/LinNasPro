package com.linnaspro.app.ui.tabs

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
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.linnaspro.app.OfflineDownloader
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.OfflineStore
import com.linnaspro.app.R
import com.linnaspro.app.ThemeColors
import com.linnaspro.app.Sheet
import com.linnaspro.app.SpeedMeter
import com.linnaspro.app.transfer.TransferService
import com.linnaspro.app.Haptics
import com.linnaspro.app.TransferStore
import com.linnaspro.app.UiPrefs
import com.linnaspro.app.upload.UploadService
import com.linnaspro.app.FileKinds
import com.linnaspro.app.Downloads
import com.linnaspro.app.data.ServerTask
import com.linnaspro.app.cancelTask
import com.linnaspro.app.parseTaskStreamFrame
import com.linnaspro.app.pauseTask
import com.linnaspro.app.removeTask
import com.linnaspro.app.resumeTask
import com.linnaspro.app.taskStream
import okhttp3.Call
import java.io.File

/**
 * Phase A3b:传输 Tab 的视图绑定、三段列表渲染(上传 / 离线缓存 / 下载)与全部管理动作。
 *
 * 从 MainActivity 原样搬出(行为 1:1),包含:
 *  - 每秒轮询的入口 [refresh](原 `poller` → `refreshTransfers`),行视图缓存避免闪烁;
 *  - 上传 / 离线 / 下载三段渲染(纯计算仍复用 `transfer/UploadRows` 与 `SpeedMeter`);
 *  - 下载入队、打开、删除(含 SAF / FileProvider / 私有目录三种删除路径)、离线缓存的播放 / 另存 / 移除。
 *
 * 只依赖 [TabHost] 提供的跨 Tab 能力(播放器、播放列表、切 Tab、下载目录选择、Toast)。
 */
class TransferTabController(
    private val host: TabHost,
    /** 宿主告知「传输 Tab 当前可见」;不可见时跳过渲染(与原 poller 的 currentTab 判断一致)。 */
    private val shouldRefresh: () -> Boolean = { true },
) {

    private lateinit var transferList: LinearLayout
    private lateinit var transferEmpty: View
    private lateinit var downloadList: LinearLayout
    private lateinit var downloadEmpty: View
    private lateinit var offlineList: LinearLayout
    private lateinit var offlineEmpty: View
    private lateinit var serverTaskList: LinearLayout
    private lateinit var uploadHeading: android.widget.TextView
    private lateinit var offlineHeading: android.widget.TextView
    private lateinit var downloadsHeading: android.widget.TextView
    private lateinit var serverHeading: android.widget.TextView
    private lateinit var serverTaskEmpty: View
    private lateinit var statUpload: android.widget.TextView
    private lateinit var statDownload: android.widget.TextView
    private lateinit var statOffline: android.widget.TextView

    /** 服务端任务列表行缓存(按任务 id 复用,避免每帧重建 → 进度条不重播)。 */
    private val serverTaskViews = mutableMapOf<String, View>()
    private var serverTasks: List<ServerTask> = emptyList()
    /** 列表内容快照(id+进度+状态+标题);只有真正变化才重建行视图。 */
    private var serverTaskSnapshot: String? = null
    /** SSE 订阅:Call 用于从别的线程关闭阻塞读,Job 跟随 host.scope(页面销毁即取消)。 */
    @Volatile
    private var streamCall: Call? = null
    private var streamJob: Job? = null
    /** 列表下拉去重:同一时刻只允许一个请求在飞,期间的帧只记一笔「稍后再拉」。 */
    private var taskFetching = false
    private var taskFetchPending = false

    // v1.8.1 传输页:复用行视图(此前每秒重建整页 → 进度条反复从 0 动画,看起来在闪烁)
    private val uploadViews = mutableMapOf<String, View>()
    private val offlineViews = mutableMapOf<String, View>()
    private val downloadViews = mutableMapOf<String, View>()
    private val uploadSpeeds = mutableMapOf<String, SpeedMeter>()
    /** 下载 / 离线任务最近一次非零速度,用于空闲、暂停与完成后的持续展示。 */
    private val downloadSpeeds = mutableMapOf<String, Long>()
    private val offlineSpeeds = mutableMapOf<String, Long>()

    // E1：离线 / 下载区上次渲染用的快照；1s 轮询命中原快照就直接跳过整表重建。
    // 用整条任务数据参与比较（两边都是 data class），避免手写的字段白名单漏字段。
    private var offlineSnap: OfflineSnap? = null
    private var downloadSnap: DownloadSnap? = null

    private data class OfflineSnap(
        val items: List<OfflineStore.Item>,
        val speeds: List<String>,
        val treeName: String,
    )

    private data class DownloadSnap(
        val items: List<TransferStore.Item>,
        val speeds: List<String>,
        val treeName: String,
    )

    // Phase A3c:每秒轮询收进本控制器(原 MainActivity.poller),随 onResume/onPause 启停。
    private val handler = Handler(Looper.getMainLooper())
    private val poller = object : Runnable {
        override fun run() {
            if (shouldRefresh()) refresh() else stopTaskStream()
            handler.postDelayed(this, 1000)
        }
    }

    private val ctx get() = host.context

    fun bind(root: View) {
        transferList = root.findViewById(R.id.transferList)
        transferEmpty = root.findViewById(R.id.transferEmpty)
        downloadList = root.findViewById(R.id.downloadList)
        downloadEmpty = root.findViewById(R.id.downloadEmpty)
        offlineList = root.findViewById(R.id.offlineList)
        offlineEmpty = root.findViewById(R.id.offlineEmpty)
        serverTaskList = root.findViewById(R.id.serverTasksList)
        uploadHeading = root.findViewById(R.id.uploadHeading)
        offlineHeading = root.findViewById(R.id.offlineHeading)
        downloadsHeading = root.findViewById(R.id.downloadsHeading)
        serverHeading = root.findViewById(R.id.serverTasksTitle)
        serverTaskEmpty = root.findViewById(R.id.serverTasksEmpty)
        statUpload = root.findViewById(R.id.transfersStatUpload)
        statDownload = root.findViewById(R.id.transfersStatDownload)
        statOffline = root.findViewById(R.id.transfersStatOffline)
        bindBackupCard(root)
        bindCmdBanner(root)
    }

    /** v1.9.32 传输页最上方「备份与恢复」入口卡:一行状态 + 点击进详情。 */
    /**
     * v6 #2:Web 端在任务中心暂停了本机备份后,传输页顶部显示提示条。
     * 数据取 GET /api/backup/command 的 control 字段(paused / resume / retry / none),
     * 请求失败时静默隐藏,不影响原有传输列表。
     */
    private fun bindCmdBanner(root: View) {
        val banner = root.findViewById<View>(R.id.transfersCmdBanner) ?: return
        banner.setOnClickListener {
            ctx.startActivity(Intent(ctx, com.linnaspro.app.ui.backup.BackupActivity::class.java))
        }
        host.launch {
            val control = runCatching {
                withContext(Dispatchers.IO) { host.repo.raw.backupCommand().control }
            }.getOrDefault("")
            banner.visibility = if (control == "paused") View.VISIBLE else View.GONE
        }
    }

    /** 按行类型给图标砖换图标与着色,失败时静默(不影响主流程)。 */
    private fun bindIcon(v: android.view.View, iconRes: Int, colorAttr: Int) {
        val img = v.findViewById<android.widget.ImageView>(R.id.ticon) ?: return
        img.setImageResource(iconRes)
        val ta = v.context.obtainStyledAttributes(intArrayOf(colorAttr))
        val color = ta.getColor(0, 0)
        ta.recycle()
        img.imageTintList = android.content.res.ColorStateList.valueOf(color)
    }

    private fun bindBackupCard(root: View) {
        val card = root.findViewById<View>(R.id.transfersBackupCard) ?: return
        val sub = root.findViewById<TextView>(R.id.transfersBackupSub)
        card.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            it.context.startActivity(
                Intent(it.context, com.linnaspro.app.ui.backup.BackupActivity::class.java),
            )
        }
        val result = BackupConfig.lastResult(ctx)
        val count = BackupConfig.uploadedCount(ctx)
        sub.text = if (!BackupConfig.enabled(ctx) && count == 0) {
            ctx.getString(R.string.backup_entry_sub)
        } else {
            ctx.getString(R.string.backup_entry_sub_state, result, count)
        }
    }

    /** 开始每秒轮询(在 onResume 调用;幂等,先移除旧回调)。 */
    fun startPolling() {
        handler.removeCallbacks(poller)
        handler.post(poller)
    }

    /** 停止每秒轮询(在 onPause 调用)。 */
    fun stopPolling() {
        handler.removeCallbacks(poller)
        stopTaskStream()
    }

    /** 每秒轮询入口(原 poller 只在本 Tab 可见时调用)。 */
    /** 分节标题带上数量(设计稿「进行中 · 4」),空时只显示标题。 */
    private fun setHeading(v: android.widget.TextView, base: Int, count: Int) {
        val title = ctx.getString(base)
        v.text = if (count > 0) ctx.getString(R.string.transfer_section_count, title, count) else title
    }

    fun refresh() {
        renderUploads()
        renderOffline()
        renderDownloads()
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
     * SSE 帧只带 `{"type":"update"|"remove","id":"tk..."}` + 任务 id(没有完整列表):
     * remove 本地删一行,update 拉一次列表。
     */
    private fun onTaskFrame(frame: String) {
        val event = parseTaskStreamFrame(frame) ?: return
        host.scope.launch {
            if (event.type == "remove") {
                if (serverTasks.any { it.id == event.id }) {
                    serverTasks = serverTasks.filterNot { it.id == event.id }
                    renderServerTasksIfChanged()
                }
            } else {
                fetchServerTasks(force = true)
            }
        }
    }

    /** 内容快照变了才重建行视图(id+进度+状态+标题),否则每秒几十帧也只是空转比较。 */
    private fun renderServerTasksIfChanged() {
        val snap = serverTasks.joinToString("\n") {
            "${it.id}|${it.doneBytes}|${it.totalBytes}|${it.state}|${it.title}|${it.error}"
        }
        if (snap == serverTaskSnapshot) return
        serverTaskSnapshot = snap
        renderServerTasks()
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
                host.toast(error.message?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.detail_failed))
            }
            serverTaskSnapshot = null
            fetchServerTasks(force = true)
        }
    }

    /** 按状态挂行内动作:进行中→暂停、暂停→继续、排队/失败→取消;终态沿用「清除」(移除任务)。 */
    private fun bindTaskRowActions(v: View, t: ServerTask) {
        val action = v.findViewById<android.widget.ImageButton>(R.id.btnTaskAction)
        val clear = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tclear)
        action.visibility = View.GONE
        clear.visibility = View.GONE
        when (t.state) {
            "running" -> bindTaskAction(action, R.drawable.ic_pause, R.string.transfer_pause) {
                runTaskCommand(t.id, TaskAction.Pause)
            }
            "paused" -> bindTaskAction(action, R.drawable.ic_play, R.string.transfer_resume) {
                runTaskCommand(t.id, TaskAction.Resume)
            }
            "pending", "failed" -> bindTaskAction(action, R.drawable.ic_close, R.string.transfer_cancel) {
                runTaskCommand(t.id, TaskAction.Cancel)
            }
            else -> {
                clear.text = ctx.getString(R.string.action_clear)
                clear.visibility = View.VISIBLE
                clear.setOnClickListener { runTaskCommand(t.id, TaskAction.Remove) }
            }
        }
    }

    private fun bindTaskAction(
        btn: android.widget.ImageButton,
        iconRes: Int,
        descRes: Int,
        onClick: () -> Unit,
    ) {
        btn.setImageResource(iconRes)
        btn.contentDescription = ctx.getString(descRes)
        btn.visibility = View.VISIBLE
        btn.setOnClickListener { onClick() }
    }

    /** 四源概览:活动任务数 + 每源条目数(总览卡)。 */
    private fun updateStatusCard() {
        val uploads = UploadService.progress.values.count {
            it.state == UploadService.ST_RUNNING || it.state == UploadService.ST_QUEUED ||
                it.state == UploadService.ST_PAUSED
        }
        val offline = OfflineStore.all(ctx).size
        val downloads = Downloads.tasks(ctx).size
        statUpload.text = uploads.toString()
        statDownload.text = downloads.toString()
        statOffline.text = offline.toString()
    }

    /** 行内动作:与服务端 POST /api/tasks/pause|resume|cancel 及 DELETE /api/tasks/remove 一一对应。 */
    private enum class TaskAction { Pause, Resume, Cancel, Remove }

    private fun renderServerTasks() {
        serverHeading.visibility = View.VISIBLE
        serverTaskList.visibility = View.VISIBLE
        serverTaskEmpty.visibility = if (serverTasks.isEmpty()) View.VISIBLE else View.GONE
        setHeading(serverHeading, R.string.transfer_server_tasks, serverTasks.size)
        val alive = serverTasks.mapTo(HashSet()) { it.id }
        for (k in serverTaskViews.keys.filter { it !in alive }) {
            serverTaskViews.remove(k)?.let { serverTaskList.removeView(it) }
        }
        val inflater = android.view.LayoutInflater.from(ctx)
        serverTasks.forEachIndexed { index, t ->
            var v = serverTaskViews[t.id]
            if (v == null) {
                v = inflater.inflate(R.layout.item_transfer, serverTaskList, false)
                serverTaskViews[t.id] = v
                serverTaskList.addView(v, index)
            }
            bindIcon(v, R.drawable.ic_transfer, R.attr.lPrimary)
            v.findViewById<android.widget.TextView>(R.id.tname).text = t.title.ifBlank { t.kind }
            val stateLabel = ctx.getString(
                when (t.state) {
                    "pending" -> R.string.transfer_state_pending
                    "running" -> R.string.transfer_state_running
                    "paused" -> R.string.transfer_state_paused
                    "done" -> R.string.transfer_state_done
                    "failed" -> R.string.transfer_state_failed
                    "canceled" -> R.string.transfer_cancelled
                    else -> R.string.transfer_state_running
                },
            )
            v.findViewById<android.widget.TextView>(R.id.tstate).text =
                if (t.error.isBlank()) stateLabel else "$stateLabel · ${t.error}"
            val speed = v.findViewById<android.widget.TextView>(R.id.tspeed)
            if (t.speedBps > 0) {
                speed.text = SpeedMeter.format(t.speedBps)
                speed.visibility = View.VISIBLE
            } else {
                speed.visibility = View.GONE
            }
            val bar = v.findViewById<LinearProgressIndicator>(R.id.tprog)
            bar.max = 100
            bar.setProgressCompat((t.progress * 100).toInt(), false)
            bar.visibility = if (t.state == "running" || t.state == "paused") View.VISIBLE else View.GONE
            v.findViewById<View>(R.id.tact).visibility = View.GONE
            v.findViewById<View>(R.id.tmore).visibility = View.GONE
            bindTaskRowActions(v, t)
        }
    }

    // ---------- 上传区 ----------

    private fun renderUploads() {
        val tasks = UploadService.progress.values.toList()
        setHeading(uploadHeading, R.string.transfer_upload_queue, tasks.size)
        transferEmpty.visibility = if (tasks.isEmpty()) View.VISIBLE else View.GONE
        val inflater = android.view.LayoutInflater.from(ctx)
        // 复用已有行视图:不要每次轮询都 removeAllViews,否则进度条每秒从 0 重播,看起来像没进度。
        val alive = tasks.mapTo(HashSet()) { it.id }
        val stale = uploadViews.keys.filter { it !in alive }
        for (k in stale) {
            uploadViews.remove(k)?.let { transferList.removeView(it) }
            uploadSpeeds.remove(k)
        }
        for (t in tasks) {
            // Phase A2a:状态→文案/进度/按钮的计算交给纯函数装配(可单测),视图只渲染模型
            val row = com.linnaspro.app.transfer.UploadRows.build(
                t.name, t.state, t.sent, t.size,
                uploadSpeeds.getOrPut(t.id) { SpeedMeter() },
                System.currentTimeMillis(),
            )
            var v = uploadViews[t.id]
            val isNew = v == null
            if (v == null) {
                v = inflater.inflate(R.layout.item_transfer, transferList, false)
                uploadViews[t.id] = v
                transferList.addView(v)
            }
            bindIcon(v, R.drawable.ic_download, R.attr.lPrimary)
            v.findViewById<TextView>(R.id.tname).text = row.name
            v.findViewById<TextView>(R.id.tstate).text = row.stateText
            val speed = v.findViewById<TextView>(R.id.tspeed)
            speed.text = row.speedText
            speed.visibility = if (row.speedText.isBlank()) View.GONE else View.VISIBLE
            val bar = v.findViewById<LinearProgressIndicator>(R.id.tprog)
            bar.max = 100
            if (isNew) {
                bar.setProgressCompat(row.pct, false)
            } else if (bar.progress != row.pct) {
                bar.setProgressCompat(row.pct, true)
            }
            bar.visibility = if (row.showBar) View.VISIBLE else View.GONE
            val btn = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tact)
            btn.visibility = if (row.showAction) View.VISIBLE else View.GONE
            btn.text = row.actionLabel
            btn.setOnClickListener {
                when {
                    t.state == UploadService.ST_RUNNING || t.state == UploadService.ST_QUEUED ->
                        UploadService.pause(ctx, t.id)
                    t.state == UploadService.ST_PAUSED ||
                        t.state.startsWith(UploadService.ST_FAILED) ->
                        UploadService.resume(ctx, t.id)
                    else -> UploadService.cancel(ctx, t.id)
                }
                refresh()
            }
            val clear = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tclear)
            clear.visibility = if (row.showAction) View.GONE else View.VISIBLE
            clear.setOnClickListener {
                UploadService.progress.remove(t.id)
                uploadSpeeds.remove(t.id)
                refresh()
            }
            v.findViewById<View>(R.id.tmore).visibility = View.GONE
        }
    }

    // ---------- 离线缓存区 ----------

    private fun renderOffline() {
        val offs = OfflineStore.all(ctx)
        // E1：行内容只由「任务快照 + 速度文案 + 另存目录名」决定，所以每秒轮询命中同一份
        // 快照时直接提前返回——空闲 / 暂停 / 已完成时不再每秒 removeAllViews() 后重新 inflate
        // 整个列表、不再重建点击回调闭包（快照相同 ⇒ 闭包捕获的 o 字段也相同，语义等价）。
        // 速度文案必须逐条先算出来并入快照：offlineSpeedText 会把最近一次速度记进
        // offlineSpeeds，漏掉它暂停中的速度文案会冻住。
        val speeds = offs.map { offlineSpeedText(it) }
        offlineSpeeds.keys.retainAll(offs.mapTo(HashSet()) { it.vpath })
        val snap = OfflineSnap(offs, speeds, UiPrefs.downloadTreeName(ctx))
        if (snap == offlineSnap) return
        offlineSnap = snap
        offlineList.removeAllViews()
        offlineViews.clear()
        setHeading(offlineHeading, R.string.offline_title, offs.size)
        offlineEmpty.visibility = if (offs.isEmpty()) View.VISIBLE else View.GONE
        val inflater = android.view.LayoutInflater.from(ctx)
        for ((o, offSpeed) in offs.zip(speeds)) {
            val v = inflater.inflate(R.layout.item_transfer, offlineList, false)
            offlineViews[o.vpath] = v
            val pct = o.percent
            bindIcon(v, R.drawable.ic_download, R.attr.lTextDim)
            v.findViewById<TextView>(R.id.tname).text = o.name
            val stateView = v.findViewById<TextView>(R.id.tstate)
            stateView.text = when (o.status) {
                OfflineStore.ST_QUEUED -> ctx.getString(R.string.offline_status_queued)
                OfflineStore.ST_DOWNLOADING -> "缓存中 $pct%"
                OfflineStore.ST_PAUSED -> "已暂停 $pct%"
                OfflineStore.ST_DONE -> if (o.savedUri.isNotBlank())
                    "已缓存 · 已保存到「${UiPrefs.downloadTreeName(ctx).ifBlank { "下载目录" }}」"
                else ctx.getString(R.string.ui_cached_playable_only_in_this)
                else -> "失败: ${o.msg}"
            }
            // 状态文字按语义着色:缓存中/暂停=主色,完成=成功,失败=危险
            stateView.setTextColor(
                when (o.status) {
                    OfflineStore.ST_DONE -> ThemeColors.color(ctx, R.attr.lSuccess)
                    OfflineStore.ST_FAILED -> ThemeColors.color(ctx, R.attr.lDanger)
                    else -> ThemeColors.primary(ctx)
                },
            )
            val ospeed = v.findViewById<TextView>(R.id.tspeed)
            ospeed.text = offSpeed
            ospeed.visibility = if (offSpeed.isBlank()) View.GONE else View.VISIBLE
            val bar = v.findViewById<LinearProgressIndicator>(R.id.tprog)
            bar.max = 100
            // 完成后满格进度条会让人以为还在下载 —— 直接隐藏
            bar.visibility = if (o.status == OfflineStore.ST_DONE) View.GONE else View.VISIBLE
            if (bar.visibility == View.VISIBLE) {
                if (bar.progress != pct) bar.setProgressCompat(pct, true)
            }
            val btn = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tact)
            btn.visibility = View.VISIBLE
            btn.text = when (o.status) {
                OfflineStore.ST_DONE -> ctx.getString(R.string.ui_open)
                OfflineStore.ST_PAUSED -> ctx.getString(R.string.ui_continue)
                OfflineStore.ST_FAILED -> "重试"
                else -> "暂停"
            }
            btn.setOnClickListener {
                when (o.status) {
                    OfflineStore.ST_DONE -> playOffline(o)
                    OfflineStore.ST_PAUSED, OfflineStore.ST_FAILED -> host.launch {
                        if (!OfflineDownloader.resume(ctx, o.vpath, o.name, o.size)) {
                            host.toast(ctx.getString(R.string.ui_couldn_t_resume_offline_caching))
                        }
                        refresh()
                    }
                    else -> {
                        OfflineDownloader.pause(ctx, o.vpath)
                        refresh()
                    }
                }
            }
            val more = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tmore)
            more.visibility = if (o.status == OfflineStore.ST_DONE && o.savedUri.isBlank()) View.VISIBLE else View.GONE
            more.text = "另存"
            more.setOnClickListener { exportOffline(o) }
            val clear = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tclear)
            clear.visibility = View.VISIBLE
            clear.text = if (o.status == OfflineStore.ST_DONE) "移除" else "取消"
            clear.setOnClickListener { confirmRemoveOffline(o) }
            // 长按卡片删除离线缓存(与「移除」一致)
            v.setOnLongClickListener { vv -> Haptics.longPress(vv); confirmRemoveOffline(o); true }
            offlineList.addView(v)
        }
    }

    // ---------- 下载区 ----------

    private fun renderDownloads() {
        val downloads = TransferStore.all(ctx)
        // E1：同 renderOffline——快照不变就跳过整表重建。
        // 速度文案（含完成项按耗时算出的平均速度）与另存目录名都进快照。
        val speeds = downloads.map { downloadSpeedText(it) }
        downloadSpeeds.keys.retainAll(downloads.mapTo(HashSet()) { it.id })
        val snap = DownloadSnap(downloads, speeds, UiPrefs.downloadTreeName(ctx))
        if (snap == downloadSnap) return
        downloadSnap = snap
        downloadList.removeAllViews()
        downloadViews.clear()
        setHeading(downloadsHeading, R.string.transfer_downloads, downloads.size)
        downloadEmpty.visibility = if (downloads.isEmpty()) View.VISIBLE else View.GONE
        val inflater = android.view.LayoutInflater.from(ctx)
        for ((d, dlSpeed) in downloads.zip(speeds)) {
            val v = inflater.inflate(R.layout.item_transfer, downloadList, false)
            downloadViews[d.id] = v
            bindIcon(v, if (d.kind == "upload") R.drawable.ic_upload else R.drawable.ic_download, R.attr.lPrimary)
            v.findViewById<TextView>(R.id.tname).text = d.title
            val stateText = when (d.state) {
                TransferStore.ST_DONE -> ctx.getString(R.string.ui_saved) + (
                    if (d.localUri.startsWith("content:"))
                        UiPrefs.downloadTreeName(ctx).ifBlank { ctx.getString(R.string.ui_selected_folder) }
                    else ctx.getString(R.string.ui_app_private_folder)
                ) + " · " + d.fileName
                TransferStore.ST_FAILED -> "失败:${d.error}"
                TransferStore.ST_CANCELLED -> ctx.getString(R.string.ui_cancelled)
                TransferStore.ST_PAUSED -> "已暂停 ${d.percent}%" + bytesDetail(d.done, d.total)
                TransferStore.ST_QUEUED -> ctx.getString(R.string.ui_queued)
                else -> "${d.percent}%" + bytesDetail(d.done, d.total)
            }
            v.findViewById<TextView>(R.id.tstate).text = stateText
            val dspeed = v.findViewById<TextView>(R.id.tspeed)
            dspeed.text = dlSpeed
            dspeed.visibility = if (dlSpeed.isBlank()) View.GONE else View.VISIBLE
            val bar = v.findViewById<LinearProgressIndicator>(R.id.tprog)
            bar.max = 100
            val pct = if (d.total > 0 && d.state != TransferStore.ST_DONE) d.percent else 100
            bar.visibility = if (d.state == TransferStore.ST_DONE) View.GONE else View.VISIBLE
            if (bar.visibility == View.VISIBLE && bar.progress != pct) bar.setProgressCompat(pct, true)
            val btn = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tact)
            when (d.state) {
                TransferStore.ST_DONE -> {
                    btn.visibility = View.VISIBLE
                    btn.text = ctx.getString(R.string.ui_open)
                    btn.setOnClickListener { openTransferFile(d) }
                }
                TransferStore.ST_PAUSED, TransferStore.ST_FAILED -> {
                    btn.visibility = View.VISIBLE
                    btn.text = ctx.getString(R.string.ui_continue)
                    btn.setOnClickListener { TransferService.resume(ctx, d.id); refresh() }
                }
                TransferStore.ST_CANCELLED -> btn.visibility = View.GONE
                else -> {
                    btn.visibility = View.VISIBLE
                    btn.text = "暂停"
                    btn.setOnClickListener { TransferService.pause(ctx, d.id); refresh() }
                }
            }
            val clear = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tclear)
            clear.visibility = View.VISIBLE
            clear.text = if (d.state == TransferStore.ST_DONE) "删除" else "取消"
            clear.setOnClickListener {
                if (d.state == TransferStore.ST_DONE) {
                    confirmDeleteDownload(d)
                } else {
                    // 未完成的下载:只取消任务并移除记录(本地仅有 .part 临时文件,不涉及用户文件)
                    TransferService.cancel(ctx, d.id)
                    TransferStore.remove(ctx, d.id)
                    refresh()
                }
            }
            // 长按整张卡片也能删除(与「删除」按钮一致)
            v.setOnLongClickListener { vv -> Haptics.longPress(vv); confirmDeleteDownload(d); true }
            v.findViewById<View>(R.id.tmore).visibility = View.GONE
            downloadList.addView(v)
        }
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

    /** 详细进度后缀:` · 5.0 MB / 100.0 MB`(总大小未知时为空)。 */
    private fun bytesDetail(done: Long, total: Long): String =
        if (total > 0) " · ${com.linnaspro.app.TransferFormat.size(done)} / ${com.linnaspro.app.TransferFormat.size(total)}" else ""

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
        TransferService.enqueue(ctx, item)
        val dest = UiPrefs.downloadTreeName(ctx).ifBlank { ctx.getString(R.string.ui_app_private_folder) }
        host.toast("开始下载 $name → $dest")
        host.selectTab(3)
        refresh()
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
            host.toast("没有可用的打开方式:${e.message}")
        }
    }

    // ---------- 离线缓存:播放 / 另存 / 开关 ----------

    /** 离线缓存完成:直接播放本机文件(图片走系统查看器)。 */
    private fun playOffline(o: OfflineStore.Item) {
        val f = OfflineStore.localFile(ctx, o.vpath, touch = true)
        if (f == null) { host.toast(ctx.getString(R.string.ui_the_cached_file_no_longer_2)); return }
        val ext = o.name.substringAfterLast('.', "").lowercase()
        if (ext in FileKinds.IMAGE) { host.openOfflineGallery(o); return }
        val (pl, idx) = host.playlistFor(o.vpath)
        host.startPlayer("file://" + f.absolutePath, o.name, o.vpath, null, pl, idx)
    }

    /** 把应用内离线缓存另存到用户选的下载目录(SAF),方便在「文件」里找到。 */
    private fun exportOffline(o: OfflineStore.Item) {
        val src = OfflineStore.localFile(ctx, o.vpath)
        if (src == null) { host.toast(ctx.getString(R.string.ui_the_cached_file_no_longer)); return }
        val tree = UiPrefs.downloadTreeUri(ctx)
        if (tree.isBlank()) {
            host.toast(ctx.getString(R.string.ui_choose_the_download_folder_first))
            host.showDownloadDirDialog()
            return
        }
        host.launch {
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
        when (OfflineStore.get(ctx, vp)?.status) {
            OfflineStore.ST_DONE -> {
                val sheet = Sheet(ctx, "移除离线缓存", "删除本机缓存的「${e.name}」?服务器上的文件不受影响。")
                sheet.danger("删除") {
                    sheet.dismiss()
                    // 若之前另存到了下载目录,SAF 副本也一并删除
                    OfflineStore.get(ctx, vp)?.savedUri?.takeIf { it.isNotBlank() }?.let { deleteLocalUri(it) }
                    OfflineStore.remove(ctx, vp)
                    host.toast(ctx.getString(R.string.ui_offline_cache_removed))
                }
                sheet.tonal("取消") { sheet.dismiss() }
                sheet.show()
            }
            OfflineStore.ST_DOWNLOADING, OfflineStore.ST_PAUSED -> {
                host.toast(ctx.getString(R.string.ui_already_offline_downloading_manage_it))
                host.selectTab(3)
            }
            else -> {
                host.launch {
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
            "internal" -> ctx.filesDir
            "cache" -> ctx.cacheDir
            else -> return null
        }
        return File(base, rel)
    }

    /** 删除一条下载(记录 + 本地文件),二次确认。 */
    private fun confirmDeleteDownload(d: TransferStore.Item) {
        val sheet = Sheet(ctx, "删除「${d.title}」?", ctx.getString(R.string.ui_the_download_record_and_the))
        sheet.danger("删除") {
            sheet.dismiss()
            if (d.state != TransferStore.ST_DONE) TransferService.cancel(ctx, d.id)
            deleteLocalUri(d.localUri)
            // 私有目录下载中断留下的 .part 残留一起清掉
            if (d.treeUri.isBlank()) {
                val part = TransferService.partFile(ctx, d.fileName.ifBlank { d.title })
                if (part.exists()) part.delete()
            }
            TransferStore.remove(ctx, d.id)
            refresh()
            host.toast("已删除")
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    /** 删除一条离线缓存(记录 + offline 目录文件 + 可选 SAF 副本),二次确认。 */
    private fun confirmRemoveOffline(o: OfflineStore.Item) {
        val done = o.status == OfflineStore.ST_DONE
        val sheet = Sheet(
            ctx,
            if (done) "移除离线缓存" else ctx.getString(R.string.ui_cancel_offline_cache),
            "「${o.name}」的本机缓存文件将被删除,服务器文件不受影响",
        )
        sheet.danger(if (done) "移除" else ctx.getString(R.string.ui_cancel_download)) {
            sheet.dismiss()
            if (!done) OfflineDownloader.cancel(ctx, o.vpath)  // 内部已取消任务并移除记录
            if (o.savedUri.isNotBlank()) deleteLocalUri(o.savedUri)
            OfflineStore.remove(ctx, o.vpath)                   // 删 offline 目录文件 + .part + 记录
            refresh()
            host.toast(ctx.getString(R.string.ui_cache_removed))
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }
}
