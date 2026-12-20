package com.linnaspro.app.upload

import com.linnaspro.app.ui.errtext.ErrorText

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.Prefs
import com.linnaspro.app.R
import kotlinx.coroutines.*
import com.linnaspro.app.abortUpload
import com.linnaspro.app.isRetryableUploadFailure
import com.linnaspro.app.upload
import com.linnaspro.app.uploadRetryDelayMs

/**
 * 前台服务:上传队列,支持单任务暂停 / 继续 / 取消 / 重试。
 * 文件之间最多 UPLOAD_CONCURRENCY 个并行(单文件内分片仍按顺序,便于服务端续传),
 * 避免一串小文件把整体时间拖长;某个文件失败只影响它自己,可在文件页一键批量重试。
 * 通过 startUpload(context, uri, displayName, size, vpathDir) 入队。
 */
class UploadService : Service() {

    companion object {
        const val CHANNEL_ID = "upload"
        const val NOTIF_ID = 100

        const val ST_QUEUED = "排队中"
        const val ST_RUNNING = "上传中"
        const val ST_DONE = "完成"
        const val ST_PAUSED = "已暂停"
        const val ST_CANCELLED = "已取消"

        /**
         * 失败态前缀(后面拼原因,如「失败: timeout」):持久化后重启时,
         * 「继续」与「批量重试」仍能认出这些任务。
         */
        const val ST_FAILED = "失败"

        /** 兜底并行数(真值定义在纯逻辑 [UploadQueuePolicy.DEFAULT_UPLOAD_CONCURRENCY])。 */
        const val UPLOAD_CONCURRENCY_FALLBACK = UploadQueuePolicy.DEFAULT_UPLOAD_CONCURRENCY

        /** 服务端 maxUploads 的本地缓存键(设置页加载/保存时写入)。 */
        const val PREF_MAX_UPLOADS = "max_uploads"

        /** 当前并行上传数:读服务端设置缓存,缺省 3 路。 */
        fun concurrency(): Int = UploadQueuePolicy.clampConcurrency(Prefs.get(PREF_MAX_UPLOADS, ""))

        /** 设置页「上传限速」的两个偏好键。 */
        const val PREF_LIMIT_ON = "upload_limit_enabled"
        const val PREF_LIMIT_KBPS = "upload_limit_kbps"

        /** 当前上传限速(字节/秒);0 = 不限速(默认)。 */
        fun limitBytesPerSec(): Long {
            if (!Prefs.getBool(PREF_LIMIT_ON, false)) return 0
            val kbps = Prefs.get(PREF_LIMIT_KBPS, "0").toLongOrNull() ?: 0
            return if (kbps > 0) kbps * 1024 else 0
        }

        /** 正在上传的文件数:多个文件并行时用于分摊总速率。 */
        fun activeUploads(): Int = progress.values.count { it.state == ST_RUNNING }

        internal val queue = java.util.concurrent.ConcurrentLinkedQueue<Task>()
        val progress = java.util.concurrent.ConcurrentHashMap<String, Task>()

        /** 上传任务列表的持久化键:进程被杀/重启后仍能在「传输」页看到并继续。 */
        internal const val PREF_TASKS = "upload_tasks_v1"
        @Volatile private var lastPersist = 0L

        class Task(
            val uri: Uri,
            val name: String,
            /** -1 表示分享 URI 拿不到大小,真正上传前由 uploadTask 解析/兜底。 */
            @Volatile var size: Long,
            val dir: String,
            /**
             * 稳定任务 ID:作为队列/进度表主键与暂停/继续/取消除的主键。
             * 不能再用文件名:同名文件(相册里大量 IMG_0001.jpg)会互相覆盖,
             * 导致暂停/取消操作作用到另一个任务上。
             */
            val id: String = java.util.UUID.randomUUID().toString(),
        ) {
            @Volatile var sent: Long = 0
            @Volatile var state: String = ST_QUEUED
            @Volatile var ctrl: LinNasProClient.UploadControl? = null
            /** 服务端上传会话 ID:失败重试 / 重启续传时要复用,避免另起会话从头传。 */
            @Volatile var uploadId: String = ""
        }

        /** 把当前任务快照写入本地(默认 1 秒节流,状态变化时强制写)。 */
        private fun persist(force: Boolean = false) {
            // 所有状态变更都会走这里(节流前后都通知),失败数订阅者据此刷新。
            notifyFailedCount()
            val now = System.currentTimeMillis()
            if (!force && now - lastPersist < 1000) return
            lastPersist = now
            val arr = org.json.JSONArray()
            progress.values.forEach { t ->
                arr.put(
                    org.json.JSONObject()
                        .put("id", t.id)
                        .put("uri", t.uri.toString())
                        .put("name", t.name)
                        .put("size", t.size)
                        .put("dir", t.dir)
                        .put("sent", t.sent)
                        .put("state", t.state)
                        .put("uploadId", t.uploadId)
                        .put("updatedAt", now)
                )
            }
            Prefs.set(PREF_TASKS, arr.toString())
        }

        /**
         * App 启动时恢复上次未完成的上传:正在上传 / 排队中的恢复为「已暂停」,
         * 用户可在传输页点「继续」从服务端已收字节续传;完成和已取消的丢弃。
         */
        fun restore() {
            if (progress.isNotEmpty()) return
            val raw = Prefs.get(PREF_TASKS, "")
            if (raw.isBlank()) return
            runCatching {
                val arr = org.json.JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val state = o.optString("state")
                    if (state == ST_DONE || state == ST_CANCELLED) continue
                    val t = Task(
                        Uri.parse(o.optString("uri")),
                        o.optString("name"),
                        o.optLong("size"),
                        o.optString("dir"),
                        // 旧版本没有 id:生成一个并回写,保证后续继续/取消仍然指向同一任务。
                        id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    )
                    t.sent = o.optLong("sent")
                    t.uploadId = o.optString("uploadId")
                    t.state = if (state == ST_RUNNING || state == ST_QUEUED) ST_PAUSED else state
                    progress[t.id] = t
                }
                // 兼容旧数据:把补出来的 id 写回本地,避免每次启动都重新生成。
                persist(force = true)
            }
        }

        fun startUpload(ctx: Context, uri: Uri, name: String, size: Long, dir: String) {
            val task = Task(uri, name, size, dir)
            queue.add(task)
            progress[task.id] = task
            persist(force = true)
            kick(ctx)
        }

        /**
         * 测试专用入队:与 [startUpload] 相同但**不 kick 服务**——状态机单测要的是
         * 确定性(worker 异步跑上传会污染断言),网络上传本身由 UploadQueuePolicy 与
         * ClientUpload 的单测覆盖。生产代码不调用。
         */
        internal fun startForTests(uri: Uri, name: String, size: Long, dir: String): String {
            val task = Task(uri, name, size, dir)
            queue.add(task)
            progress[task.id] = task
            return task.id
        }

        /** 暂停:进行中的在当前分块后停下(保留服务端 .part,可续传);排队中的直接移出队列。 */
        fun pause(ctx: Context, id: String) {
            val t = progress[id] ?: return
            if (t.state == ST_DONE || t.state == ST_CANCELLED || t.state == ST_PAUSED) return
            val wasQueued = queue.remove(t)
            t.state = ST_PAUSED
            if (!wasQueued) t.ctrl?.paused = true
            persist(force = true)
        }

        /** 继续 / 重试:重新入队;upload() 按服务端已收字节续传。返回是否真的重新入队。 */
        fun resume(ctx: Context, id: String): Boolean {
            val t = progress[id] ?: return false
            if (t.state != ST_PAUSED && !isFailed(t.state)) return false
            t.ctrl?.paused = false
            t.ctrl = null
            t.state = ST_QUEUED
            queue.add(t)
            persist(force = true)
            kick(ctx)
            return true
        }

        /** 取消:中断当前分块并删除服务端未完成分片。 */
        fun cancel(ctx: Context, id: String) {
            val t = progress[id] ?: return
            if (t.state == ST_DONE || t.state == ST_CANCELLED) return
            queue.remove(t)
            t.state = ST_CANCELLED
            t.ctrl?.cancelled = true
            persist(force = true)
        }

        /**
         * 删除一条上传任务(传输页行内「删除」):取消在途协程并清掉服务端 .part,
         * 同时移除本地记录。只从 map 里 remove 会让正在跑的协程继续传完,所以必须先置取消。
         */
        fun remove(ctx: Context, id: String) {
            val t = progress[id] ?: return
            queue.remove(t)
            t.ctrl?.cancelled = true
            t.state = ST_CANCELLED
            val uploadId = t.uploadId
            progress.remove(id)
            persist(force = true)
            // 服务端 .part 清理:abort 是幂等的(会话已不在则 404),后台做不阻塞 UI。
            if (uploadId.isNotBlank()) {
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching { LinNasProClient().abortUpload(uploadId) }
                }
            }
        }

        /** 清掉已完成/已取消的记录。 */
        fun clearFinished() {
            progress.entries.removeAll { it.value.state == ST_DONE || it.value.state == ST_CANCELLED }
            queue.removeAll { it.state == ST_DONE || it.state == ST_CANCELLED }
            persist(force = true)
        }

        /** 失败任务数:文件页「N 个文件上传失败 · 重试」聚合条据此显示。 */
        fun failedCount(): Int = UploadQueuePolicy.failedCount(progress.values.map { it.state }, ST_FAILED)

        // B4:文件页「N 个文件上传失败」聚合条原来靠 1Hz 轮询;改成状态变更时推送,
        // 组合销毁即退订。回调统一切到主线程,调用方可以直接写 Compose 状态。
        private val failedListeners = java.util.concurrent.CopyOnWriteArraySet<(Int) -> Unit>()
        private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

        fun observeFailedCount(listener: (Int) -> Unit): () -> Unit {
            failedListeners.add(listener)
            listener(failedCount())
            return { failedListeners.remove(listener) }
        }

        private fun notifyFailedCount() {
            if (failedListeners.isEmpty()) return
            val n = failedCount()
            failedListeners.forEach { cb -> mainHandler.post { cb(n) } }
        }

        /** 是否有任务处于失败态。 */
        fun isFailed(state: String): Boolean = UploadQueuePolicy.isFailed(state, ST_FAILED)

        /**
         * 测试钩子:清空进程内队列与进度表(单测之间状态隔离)。
         * 生产代码不调用——companion 的 queue/progress 是进程级静态,
         * 不清会让同一 JVM 里的后续用例互相污染。
         */
        internal fun resetQueueForTests() {
            queue.clear()
            progress.clear()
            lastPersist = 0L
        }

        /** 批量重试所有失败任务(各自独立入队,互不阻塞);返回重新入队的条数。 */
        fun retryFailed(ctx: Context): Int {
            var n = 0
            progress.values.forEach { t ->
                if (isFailed(t.state) && resume(ctx, t.id)) n++
            }
            return n
        }

        private fun kick(ctx: Context) {
            val intent = Intent(ctx, UploadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running = false

    /**
     * 调度互斥锁:让「入队 → 启动」与「队列空 → 退出」互斥,
     * 避免新任务恰好落在旧调度循环退出的窗口里而永久滞留。
     */
    private val schedulerLock = Any()

    /** 最近一次 onStartCommand 的 startId,用于安全停止(有新启动时不停止)。 */
    @Volatile private var lastStartId = 0

    /** 正在上传的文件数;调度循环据此判断「队列空但仍有任务在跑」。 */
    private val active = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * 队列跑空退出时是否把通知留在通知栏:让用户看到「已上传 / 失败」结果,
     * 而不是服务一停通知就消失。
     */
    @Volatile private var keepNotificationOnStop = false

    /**
     * 测试专用:手动驱动一次真实调度循环(runQueue),供端到端用例配合
     * [testClientFactory] 的 Fake 客户端断言「上传失败 → 任务 FAILED → UI 反馈」。
     * 生产代码不调用;单测在 [UploadServiceStateMachineTest] 已用 startForTests +
     * 状态断言,此处仅补充需要真跑网络层的行为。必须是类成员(非 companion),
     * 因为 runQueue 是实例方法,companion 没有 this 无法调用。
     */
    internal fun runQueueForTests() {
        running = true
        scope.launch { runQueue() }
    }


    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.upload_notif_channel),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        // 必须先 startForeground:Android 8+ 的 startForegroundService 要求 5 秒内
        // 展示通知,否则进程会被判 ANR 级违规。Android 13+ 未授权通知时系统静默不展示,
        // 服务本身照常运行(见 canNotify),不会抛异常。
        startForeground(
            NOTIF_ID,
            buildNotification(
                getString(R.string.upload_notif_title),
                null,
                0,
                indeterminate = true,
                ongoing = true,
            ),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        synchronized(schedulerLock) {
            if (!running) {
                running = true
                scope.launch { runQueue() }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        // minSdk 24:两个 flag 自 API 24 起可用,无需再分支。
        stopForeground(
            if (keepNotificationOnStop) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE
        )
        super.onDestroy()
    }

    /**
     * 测试注入点:让「上传失败 → 任务 FAILED → UI 反馈」的端到端断言可以替换真实网络层。
     * 生产代码从不赋值,行为不变;仅在 src/test 里设置,返回一个 [LinNasProClient]
     * 工厂供调度循环使用。
     */
    internal var testClientFactory: (() -> LinNasProClient)? = null

    private suspend fun runQueue() = supervisorScope {
        val client = testClientFactory?.invoke() ?: LinNasProClient()
        while (true) {
            // 并发上限每轮重新读取:设置页保存 maxUploads 后立即生效 —— 调高马上多起排队任务,
            // 调低则不再开新任务(已在传的让它跑完,避免半片回滚)。不缓存 Semaphore。
            val limit = concurrency()
            if (active.get() < limit) {
                val task = queue.poll()
                if (task != null) {
                    // 拿到槽前用户点了暂停/取消:直接让位,不要把它改回「上传中」。
                    if (task.state == ST_CANCELLED || task.state == ST_PAUSED) continue
                    active.incrementAndGet()
                    launch {
                        try {
                            uploadTask(client, task)
                        } finally {
                            active.decrementAndGet()
                        }
                    }
                    continue
                }
            }
            // 队列空且没有在跑的任务:退出(与新入队的启动判定共用调度锁)。
            if (active.get() == 0) {
                val stopId = synchronized(schedulerLock) {
                    if (queue.isEmpty() && active.get() == 0) {
                        running = false
                        lastStartId
                    } else -1
                }
                if (stopId >= 0) {
                    // 退出前保留最终状态通知,用户可下拉看到结果并划掉。
                    keepNotificationOnStop = true
                    stopSelf(stopId)
                    break
                }
            }
            delay(100)
        }
    }

    /** 上传一个文件(单文件内分片串行,交给 client.upload 处理续传)。 */
    private suspend fun uploadTask(client: LinNasProClient, task: Task) {
        // 取消或暂停都不该开始:暂停的任务留在队列外,等用户点「继续」再重新入队。
        if (task.state == ST_CANCELLED || task.state == ST_PAUSED) return
        task.state = ST_RUNNING
        val ctrl = LinNasProClient.UploadControl()
        task.ctrl = ctrl
        updateNotification(task)
        var temp: java.io.File? = null
        try {
            // 分享进来的 URI 常拿不到 SIZE(-1):先问文件描述符,仍未知就落到缓存,
            // 否则 init 会因负长度被服务端拒绝;缓存文件在本任务结束后删除。
            if (task.size <= 0) task.size = resolveSize(task.uri)
            val factory: () -> java.io.InputStream
            if (task.size > 0) {
                factory = {
                    contentResolver.openInputStream(task.uri)
                        ?: throw java.io.IOException("无法打开文件")
                }
            } else {
                val f = java.io.File(
                    cacheDir,
                    "upload-${System.currentTimeMillis()}-${task.name.replace('/', '_')}",
                )
                temp = f
                contentResolver.openInputStream(task.uri)?.use { input ->
                    f.outputStream().use { input.copyTo(it) }
                } ?: throw java.io.IOException("无法打开文件")
                task.size = f.length()
                factory = { java.io.FileInputStream(f) }
            }
            // 整任务级别再兜一层:分片内已有「退避 + 续传」,这里覆盖 init/complete 阶段的
            // 瞬时失败(如服务端刚重启)。每次重试都带上 task.uploadId,服务端复用原 .part。
            var attempt = 0
            while (true) {
                try {
                    client.upload(factory, task.size, task.name, task.dir, { sent ->
                        task.sent = sent
                        persist() // 1 秒节流,避免频繁写盘
                        updateNotification(task)
                    }, ctrl, rateLimit = {
                        // 多个文件并行时共享同一个总速率,避免「多路 × 设定值」实际超速。
                        val total = limitBytesPerSec()
                        if (total <= 0) 0L else maxOf(1L, total / maxOf(1, activeUploads()))
                    }, resumeUploadId = task.uploadId.ifBlank { null })
                    break
                } catch (e: Exception) {
                    // 记下本次会话 ID:重试与「App 重启后继续」都靠它接回同一个 .part。
                    ctrl.uploadId?.let { task.uploadId = it }
                    if (task.state == ST_CANCELLED || !isRetryableUploadFailure(e) || ++attempt > 2) throw e
                    task.sent = task.sent.coerceAtLeast(0)
                    persist(force = true)
                    delay(uploadRetryDelayMs(attempt, e))
                }
            }
            task.sent = task.size
            task.state = ST_DONE
        } catch (e: LinNasProClient.UploadInterrupted) {
            if (e.cancelled) {
                ctrl.uploadId?.let { id -> runCatching { client.abortUpload(id) } }
                task.state = ST_CANCELLED
            } else {
                task.state = ST_PAUSED
            }
        } catch (e: Exception) {
            // 无论异常发生在分块 / init / complete,都记下会话 ID:重试必须接回原 .part。
            ctrl.uploadId?.let { task.uploadId = it }
            if (task.state == ST_CANCELLED) {
                ctrl.uploadId?.let { id -> runCatching { client.abortUpload(id) } }
            } else {
                // 只标记这一个任务失败:其余文件继续跑,文件页可批量重试。
                task.state = "$ST_FAILED: ${ErrorText.reason(this, e)}"
            }
        }
        task.ctrl = null
        temp?.delete()
        persist(force = true)
        updateNotification(task)
    }

    /** 优先 OpenableColumns.SIZE,其次文件描述符长度;都拿不到返回 -1。 */
    private fun resolveSize(uri: Uri): Long {
        val fromProvider = runCatching {
            contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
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

    /**
     * 通知是否真的能展示:Android 13+ 未授予 POST_NOTIFICATIONS、或用户关掉本应用通知时
     * 只做前台服务,不发进度通知(静默降级,不弹错也不崩)。
     */
    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            NotificationManagerCompat.from(this).areNotificationsEnabled()
        }.getOrDefault(false)
    }

    /** 进度条用的总进度:按已解析到的大小加权;大小全未知时返回不确定进度。 */
    private fun aggregateProgress(): Pair<Int, Boolean> {
        val known = progress.values.filter {
            (it.state == ST_RUNNING || it.state == ST_QUEUED) && it.size > 0
        }
        if (known.isEmpty()) return 0 to true
        val total = known.sumOf { it.size }
        if (total <= 0) return 0 to true
        val sent = known.sumOf { it.sent }
        return (((sent * 100) / total).toInt().coerceIn(0, 100)) to false
    }

    /**
     * @param showProgress 是否显示进度条:只有「上传进行中」才显示;
     *   完成 / 失败 / 暂停 / 取消的终态通知不显示进度条(否则会留一条 0% 的条,误导成未完成)。
     */
    private fun buildNotification(
        title: String,
        text: String?,
        pct: Int,
        indeterminate: Boolean,
        ongoing: Boolean,
        showProgress: Boolean = true,
    ): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (text != null) builder.setContentText(text)
        if (showProgress) builder.setProgress(100, pct, indeterminate)
        return builder.build()
    }

    /**
     * 上传通知:队列里还有排队 / 上传中的任务时给聚合进度(多文件并发时提示并发数),
     * 全部结束后显示最后一个任务的结果并 setOngoing(false)。
     *
     * SuppressLint MissingPermission:开头就用 [canNotify] 拦了未授权场景,但 lint 看不穿
     * 自定义守卫,故对 notify() 所在方法精确抑制。
     */
    @SuppressLint("MissingPermission")
    private fun updateNotification(task: Task) {
        if (!canNotify()) return
        val live = progress.values.filter { it.state == ST_RUNNING || it.state == ST_QUEUED }
        val title: String
        val text: String?
        var pct = 0
        var indeterminate = false
        var ongoing = live.isNotEmpty()
        if (ongoing) {
            val (p, unknown) = aggregateProgress()
            pct = p
            indeterminate = unknown
            title = getString(R.string.upload_notif_title)
            text = if (live.size > 1) {
                getString(R.string.upload_concurrency_hint, live.size)
            } else {
                getString(R.string.upload_notif_progress, live.first().name, pct)
            }
        } else {
            val failed = isFailed(task.state)
            ongoing = false
            title = when {
                task.state == ST_DONE -> getString(R.string.upload_notif_done, task.name)
                failed -> getString(R.string.upload_notif_failed, task.name)
                task.state == ST_PAUSED -> getString(R.string.upload_notif_paused, task.name)
                task.state == ST_CANCELLED -> getString(R.string.upload_notif_cancelled, task.name)
                else -> getString(R.string.upload_notif_title)
            }
            // 失败原因来自异常信息,属于运行时数据而非界面文案,直接作为副标题展示。
            text = if (failed) {
                task.state.removePrefix(ST_FAILED).trim().removePrefix(":").trim().ifBlank { null }
            } else null
        }
        runCatching {
            NotificationManagerCompat.from(this).notify(
                NOTIF_ID,
                buildNotification(title, text, pct, indeterminate, ongoing, showProgress = ongoing),
            )
        }
    }
}
