package com.linnaspro.app

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import com.linnaspro.app.transfer.TransferHttp
import okhttp3.Request
import okhttp3.Response
import com.linnaspro.app.SpeedMeter
import com.linnaspro.app.UiPrefs
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 单文件分段下载:从 total 字节切成 parts 段连续区间,供多连接并行拉取。 */
internal fun splitDownloadRanges(total: Long, parts: Int): List<LongRange> {
    if (total <= 0 || parts <= 0) return emptyList()
    val n = minOf(parts.toLong(), total).toInt()
    val base = total / n
    var extra = total % n
    var start = 0L
    return (0 until n).map {
        val len = base + if (extra > 0) 1 else 0
        if (extra > 0) extra--
        val range = start..(start + len - 1)
        start += len
        range
    }
}

/**
 * 离线下载调度:串行队列,最多同时跑 [MAX_PARALLEL] 个任务。
 *
 * 队列状态就存在 OfflineStore(offline 表):status 就是队列项状态、addedAt 决定先来先下载、
 * taskId 指向正在跑的 Worker。因此进程被杀后队列不会丢,[recoverInterrupted] 只要把
 * RUNNING 复位成 PAUSED 即可,不需要额外的队列文件。
 *
 * 同一 vpath 只会有唯一 WorkManager 任务([workName]),避免重复缓存。
 */
object OfflineDownloader {
    private val scheduleLock = Any()

    /** 同时下载的最大文件数;其余保持排队。 */
    const val MAX_PARALLEL = 2

    /** 队列项状态(与 OfflineStore 的 status 字符串一一对应)。 */
    enum class State { QUEUED, RUNNING, PAUSED, DONE, FAILED }

    /** 队列项:UI 只读视图,progress 为 0..100 百分比。 */
    data class OfflineTask(
        val vpath: String,
        val name: String,
        val size: Long = 0L,
        val state: State = State.QUEUED,
        val progress: Int = 0,
        val error: String = "",
        val addedAt: Long = 0L,
    )

    /** WorkManager 任务标签:启动恢复时整批取消上一个进程残留的任务。 */
    private const val WORK_TAG = "offline-cache"

    /** 仅 Wi-Fi 提示通知:复用离线缓存频道,单独一个 id。 */
    private const val CHANNEL_ID = "offline_dl"
    private const val WIFI_NOTIFY_ID = 1997

    /** 本进程是否已做过启动恢复(Activity 重建时不再重复取消正在跑的 Worker)。 */
    private var recovered = false

    /** 因切到流量被自动暂停的 vpath;切回 Wi-Fi 只恢复这些,不动用户手动暂停的。 */
    private val autoPaused: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())

    private var monitor: ConnectivityManager.NetworkCallback? = null

    private val monitorExecutor by lazy { Executors.newSingleThreadExecutor() }

    /** 所有任务,按队列顺序排列:运行中 → 排队 → 暂停 → 失败 → 已完成。 */
    fun tasks(ctx: Context): List<OfflineTask> =
        runCatching { OfflineStore.all(ctx) }.getOrDefault(emptyList())
            .map { it.toTask() }
            .sortedBy { stateRank(it.state) }

    /**
     * 入队:已在队列里或已完成的任务会被跳过,返回真正新增的条数。
     * 同时只有 [MAX_PARALLEL] 个在跑,多出来的保持 QUEUED,等前面的结束自动开始。
     */
    suspend fun enqueue(ctx: Context, items: List<OfflineTask>): Int = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        var added = 0
        synchronized(scheduleLock) {
            for (task in items) {
                if (task.vpath.isBlank()) continue
                if (enqueueLocked(app, task.vpath, task.name, task.size)) added++
            }
            if (added > 0) pump(app)
        }
        added
    }

    /** 兼容旧调用:单个入队;返回 false 表示 vtpath 无效。 */
    suspend fun start(ctx: Context, vpath: String, name: String, size: Long): Boolean {
        if (vpath.isBlank()) return false
        enqueue(ctx, listOf(OfflineTask(vpath = vpath, name = name, size = size)))
        return OfflineStore.get(ctx.applicationContext, vpath) != null
    }

    fun pause(ctx: Context, vpath: String) {
        val app = ctx.applicationContext
        synchronized(scheduleLock) {
            autoPaused.remove(vpath)
            val item = OfflineStore.get(app, vpath)
            if (item != null && isActive(item.status)) {
                OfflineStore.put(app, item.copy(status = OfflineStore.ST_PAUSED, msg = "", taskId = ""))
                cancelWork(app, vpath)
            }
            pump(app)
        }
    }

    fun cancel(ctx: Context, vpath: String) {
        val app = ctx.applicationContext
        synchronized(scheduleLock) {
            autoPaused.remove(vpath)
            cancelWork(app, vpath)
            OfflineStore.remove(app, vpath)
            pump(app)
        }
    }

    suspend fun resume(ctx: Context, vpath: String, name: String, size: Long): Boolean =
        withContext(Dispatchers.IO) {
            val app = ctx.applicationContext
            synchronized(scheduleLock) {
                autoPaused.remove(vpath)
                val item = OfflineStore.get(app, vpath)
                if (item == null) {
                    enqueueLocked(app, vpath, name, size)
                } else if (item.status == OfflineStore.ST_PAUSED || item.status == OfflineStore.ST_FAILED) {
                    OfflineStore.put(app, item.copy(status = OfflineStore.ST_QUEUED, msg = "", taskId = ""))
                }
                pump(app)
                true
            }
        }

    /** 不带名字/大小的继续:记录还在时直接重新排队。 */
    suspend fun resume(ctx: Context, vpath: String): Boolean = resume(ctx, vpath, "", 0L)

    /** 失败重试:记录存在且处于失败状态时重新排队。 */
    suspend fun retry(ctx: Context, vpath: String): Boolean {
        val app = ctx.applicationContext
        val item = OfflineStore.get(app, vpath) ?: return false
        if (item.status != OfflineStore.ST_FAILED) return false
        return resume(ctx, vpath, item.name, item.size)
    }

    /** 全部暂停:排队中与下载中的都置为暂停。 */
    fun pauseAll(ctx: Context) {
        val app = ctx.applicationContext
        synchronized(scheduleLock) {
            autoPaused.clear()
            for (item in OfflineStore.all(app)) {
                if (!isActive(item.status)) continue
                OfflineStore.put(app, item.copy(status = OfflineStore.ST_PAUSED, msg = "", taskId = ""))
                cancelWork(app, item.vpath)
            }
            syncNetworkMonitor(app)
        }
    }

    /** 全部继续:暂停与失败的重新排队,按入队时间先后开跑。 */
    fun resumeAll(ctx: Context) {
        val app = ctx.applicationContext
        synchronized(scheduleLock) {
            autoPaused.clear()
            for (item in OfflineStore.all(app)) {
                if (item.status != OfflineStore.ST_PAUSED && item.status != OfflineStore.ST_FAILED) continue
                OfflineStore.put(app, item.copy(status = OfflineStore.ST_QUEUED, msg = "", taskId = ""))
            }
            pump(app)
        }
    }

    /** 按容量上限清理(自动清理关闭或上限为 0 时不动),返回删除条数。 */
    fun enforceLimit(ctx: Context): Int {
        val app = ctx.applicationContext
        return synchronized(scheduleLock) { enforceLimitLocked(app) }
    }

    /** 「仅 Wi-Fi」等网络偏好变更后立即重新评估队列(暂停/继续、注册监视器)。 */
    fun onNetworkPrefsChanged(ctx: Context) {
        val app = ctx.applicationContext
        if (!UiPrefs.offlineWifiOnly(app)) {
            synchronized(scheduleLock) {
                resumeAutoPausedLocked(app)
                pump(app)
            }
        }
        handleNetworkChange(app)
        syncNetworkMonitor(app)
    }

    /** Worker 结束(成功/失败/取消)后回调:清理超限容量并补位下一个队列项。 */
    internal fun onTaskFinished(ctx: Context) {
        val app = ctx.applicationContext
        synchronized(scheduleLock) {
            enforceLimitLocked(app)
            pump(app)
        }
    }

    /**
     * App 启动调用:取消上一个进程残留的 Worker,把 RUNNING 复位为 PAUSED,然后继续推进队列。
     * 只在进程内第一次调用时做复位,Activity 重建不会误伤正在跑的下载。
     */
    suspend fun recoverInterrupted(ctx: Context) = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        val firstLaunch = synchronized(scheduleLock) {
            if (recovered) {
                false
            } else {
                recovered = true
                true
            }
        }
        if (!firstLaunch) {
            synchronized(scheduleLock) { pump(app) }
            return@withContext
        }
        try {
            WorkManager.getInstance(app).cancelAllWorkByTag(WORK_TAG)
        } catch (_: Exception) {
            // WorkManager 尚未初始化:队列仍能从 Room 恢复,忽略即可。
        }
        synchronized(scheduleLock) {
            for (item in OfflineStore.all(app)) {
                if (item.status != OfflineStore.ST_DOWNLOADING) continue
                // 评审 P2:进程被杀时正在跑的条目以前一律复位成 PAUSED,用户得手动一个个点继续;
                // 这些不是用户主动暂停的,直接重新排队,交给下面的 pump 自动续传(带断点续传)。
                OfflineStore.put(app, item.copy(status = OfflineStore.ST_QUEUED, msg = "", taskId = ""))
            }
            enforceLimitLocked(app)
            pump(app)
            syncNetworkMonitor(app)
        }
    }

    // ---- 队列调度 ----

    private fun workName(vpath: String) = "offline-${OfflineStore.stableId(vpath)}"

    private fun isActive(status: String?): Boolean =
        status == OfflineStore.ST_QUEUED || status == OfflineStore.ST_DOWNLOADING

    /** 新增一个排队项;已在队列/已下载完成返回 false。 */
    private fun enqueueLocked(app: Context, vpath: String, name: String, size: Long): Boolean {
        if (vpath.isBlank()) return false
        val previous = OfflineStore.get(app, vpath)
        if (previous?.status == OfflineStore.ST_DONE && OfflineStore.localFile(app, vpath) != null) return false
        if (isActive(previous?.status)) return false
        val label = name.takeIf { it.isNotBlank() } ?: vpath.substringAfterLast('/')
        OfflineStore.put(
            app,
            OfflineStore.Item(
                vpath = vpath,
                name = label,
                size = size.takeIf { it > 0L } ?: (previous?.size ?: 0L),
                bytes = previous?.bytes ?: 0L,
                status = OfflineStore.ST_QUEUED,
                msg = "",
                taskId = "",
            ),
        )
        return true
    }

    /** 按「最多 2 个在跑」把排队项拉起来;网络不允许时整队暂停。 */
    private fun pump(app: Context) {
        synchronized(scheduleLock) {
            val all = OfflineStore.all(app)
            val slots = MAX_PARALLEL - all.count { it.status == OfflineStore.ST_DOWNLOADING }
            if (slots > 0) {
                if (!networkAllowed(app)) {
                    pauseForNetwork(app)
                } else {
                    var free = slots
                    for (item in all) {
                        if (free <= 0) break
                        if (item.status != OfflineStore.ST_QUEUED) continue
                        if (launchLocked(app, item)) free--
                    }
                }
            }
            syncNetworkMonitor(app)
        }
    }

    /** 把一个排队项交给 WorkManager 执行;失败时置为 FAILED 以便重试。 */
    private fun launchLocked(app: Context, item: OfflineStore.Item): Boolean {
        val taskId = UUID.randomUUID().toString()
        val running = item.copy(
            status = OfflineStore.ST_DOWNLOADING,
            msg = "",
            taskId = taskId,
        )
        if (!OfflineStore.putDurable(app, running)) {
            OfflineStore.put(
                app,
                running.copy(status = OfflineStore.ST_FAILED, msg = app.getString(R.string.offline_queue_start_failed)),
            )
            return false
        }
        val request = OneTimeWorkRequestBuilder<OfflineDownloadWorker>()
            .setInputData(
                Data.Builder()
                    .putString(OfflineDownloadWorker.KEY_VPATH, item.vpath)
                    .putString(OfflineDownloadWorker.KEY_NAME, item.name)
                    .putLong(OfflineDownloadWorker.KEY_SIZE, item.size)
                    .putString(OfflineDownloadWorker.KEY_TASK_ID, taskId)
                    .build(),
            )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .addTag(WORK_TAG)
            .build()
        return try {
            WorkManager.getInstance(app).enqueueUniqueWork(
                workName(item.vpath),
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request,
            )
            true
        } catch (e: Exception) {
            markScheduleFailure(app, running, taskId, e)
            false
        }
    }

    private fun markScheduleFailure(ctx: Context, item: OfflineStore.Item, taskId: String, error: Exception) {
        OfflineStore.updateIfStatus(
            ctx,
            item.copy(
                status = OfflineStore.ST_FAILED,
                msg = error.message ?: ctx.getString(R.string.offline_queue_start_failed),
            ),
            OfflineStore.ST_DOWNLOADING,
            taskId,
        )
    }

    private fun cancelWork(app: Context, vpath: String) {
        try {
            WorkManager.getInstance(app).cancelUniqueWork(workName(vpath))
        } catch (_: Exception) {
            // WorkManager 未初始化:该任务下次启动不会被拉起,忽略。
        }
    }

    private fun enforceLimitLocked(app: Context): Int {
        if (!UiPrefs.offlineAutoClean(app)) return 0
        val limitMb = UiPrefs.offlineLimitMb(app)
        if (limitMb <= 0) return 0
        return try {
            OfflineStore.trimTo(app, limitMb.toLong() * 1024L * 1024L)
        } catch (_: Exception) {
            0
        }
    }

    // ---- 仅 Wi-Fi ----

    /** 当前网络是否允许下载;拿不到网络信息时按「允许」处理,避免把下载卡死。 */
    private fun networkAllowed(app: Context): Boolean {
        if (!UiPrefs.offlineWifiOnly(app)) return true
        return isOnWifi(app)
    }

    private fun isOnWifi(app: Context): Boolean {
        return try {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            val caps = if (cm == null) null else cm.getNetworkCapabilities(cm.activeNetwork)
            caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } catch (_: Exception) {
            true
        }
    }

    private fun hasPendingWork(app: Context): Boolean {
        if (autoPaused.isNotEmpty()) return true
        return OfflineStore.all(app).any { isActive(it.status) }
    }

    /** 只在「仅 Wi-Fi + 还有待办任务」时注册回调,其余情况及时注销。 */
    private fun syncNetworkMonitor(app: Context) {
        if (UiPrefs.offlineWifiOnly(app) && hasPendingWork(app)) {
            registerMonitor(app)
        } else {
            unregisterMonitor(app)
        }
    }

    private fun registerMonitor(app: Context) {
        if (monitor != null) return
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkChanged(app)

            override fun onLost(network: Network) = onNetworkChanged(app)

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
                onNetworkChanged(app)
        }
        try {
            // API 26 才有「回调 + Handler」重载;24/25 只能用无参版本(回调在线程池里执行)。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                cm.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
            } else {
                cm.registerDefaultNetworkCallback(callback)
            }
            monitor = callback
        } catch (_: Exception) {
            monitor = null
        }
    }

    private fun unregisterMonitor(app: Context) {
        val callback = monitor ?: return
        monitor = null
        try {
            app.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
            // 已注销或系统回调已失效:忽略。
        }
    }

    private fun onNetworkChanged(app: Context) {
        try {
            monitorExecutor.execute { handleNetworkChange(app.applicationContext) }
        } catch (_: Exception) {
            // 线程池已关闭:忽略。
        }
    }

    private fun handleNetworkChange(app: Context) {
        try {
            if (networkAllowed(app)) {
                synchronized(scheduleLock) {
                    resumeAutoPausedLocked(app)
                    pump(app)
                }
            } else {
                synchronized(scheduleLock) {
                    pauseForNetwork(app)
                    syncNetworkMonitor(app)
                }
            }
        } catch (_: Exception) {
            // 系统网络回调线程里不抛出异常。
        }
    }

    /** 非 Wi-Fi:排队中/下载中的全部暂停,并提示一次。 */
    private fun pauseForNetwork(app: Context) {
        var paused = 0
        for (item in OfflineStore.all(app)) {
            if (!isActive(item.status)) continue
            autoPaused.add(item.vpath)
            OfflineStore.put(
                app,
                item.copy(
                    status = OfflineStore.ST_PAUSED,
                    msg = app.getString(R.string.offline_wifi_paused_title),
                    taskId = "",
                ),
            )
            cancelWork(app, item.vpath)
            paused++
        }
        if (paused > 0) notifyWifiPaused(app)
    }

    private fun resumeAutoPausedLocked(app: Context) {
        if (autoPaused.isEmpty()) return
        val pending = autoPaused.toList()
        autoPaused.clear()
        for (vpath in pending) {
            val item = OfflineStore.get(app, vpath) ?: continue
            if (item.status != OfflineStore.ST_PAUSED) continue
            OfflineStore.put(app, item.copy(status = OfflineStore.ST_QUEUED, msg = "", taskId = ""))
        }
    }

    /**
     * 一次性提示:仅 Wi-Fi 时下载已暂停(通知栏一条,可忽略)。
     *
     * SuppressLint MissingPermission:用户可能已经撤销通知权限,这里走「有权限就提示、
     * 没有就静默」的 best-effort 路径(整段 try/catch 兜住),所以精确抑制而非删提示。
     */
    @SuppressLint("MissingPermission")
    private fun notifyWifiPaused(app: Context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        app.getString(R.string.offline_title),
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
            val notification = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(app.getString(R.string.offline_wifi_paused_title))
                .setContentText(app.getString(R.string.offline_wifi_paused_text))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            NotificationManagerCompat.from(app).notify(WIFI_NOTIFY_ID, notification)
        } catch (_: Exception) {
            // 没有通知权限:暂停状态本身在列表里可见,静默失败。
        }
    }

    // ---- 状态映射(纯逻辑,internal 供本地单测覆盖)----

    internal fun stateOf(status: String): State = when (status) {
        OfflineStore.ST_QUEUED -> State.QUEUED
        OfflineStore.ST_DOWNLOADING -> State.RUNNING
        OfflineStore.ST_PAUSED -> State.PAUSED
        OfflineStore.ST_DONE -> State.DONE
        else -> State.FAILED
    }

    internal fun stateRank(state: State): Int = when (state) {
        State.RUNNING -> 0
        State.QUEUED -> 1
        State.PAUSED -> 2
        State.FAILED -> 3
        State.DONE -> 4
    }

    private fun OfflineStore.Item.toTask() = OfflineTask(
        vpath = vpath,
        name = name,
        size = size,
        state = stateOf(status),
        progress = percent,
        error = msg,
        addedAt = addedAt,
    )
}

class OfflineDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    companion object {
        const val KEY_VPATH = "vpath"
        const val KEY_NAME = "name"
        const val KEY_SIZE = "size"
        const val KEY_TASK_ID = "taskId"

        private const val CHANNEL_ID = "offline_dl"
        private const val NOTIFICATION_ID_BASE = 2000

        /** 单文件达到该大小且无历史进度时,用多连接分段下载。 */
        private const val PARALLEL_MIN_BYTES = 64L * 1024 * 1024

        /** 分段连接数;TransferHttp 每 host 上限 4,留一路给列表/缩略图。 */
        private const val PARALLEL_CONNECTIONS = 3
    }

    // 复用全局客户端(见 transfer/TransferService.kt 的 TransferHttp),避免每个缓存任务各建连接池
    private val http = TransferHttp.client

    /** v1.8.1 每个任务的速度计量器。 */
    private val speedMeters = java.util.concurrent.ConcurrentHashMap<String, SpeedMeter>()

    override suspend fun doWork(): Result {
        val vpath = inputData.getString(KEY_VPATH)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val name = inputData.getString(KEY_NAME)?.takeIf { it.isNotBlank() }
            ?: vpath.substringAfterLast('/')
        val taskId = inputData.getString(KEY_TASK_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val declaredSize = inputData.getLong(KEY_SIZE, 0).coerceAtLeast(0)
        val item = OfflineStore.get(applicationContext, vpath) ?: return Result.failure()
        if (item.taskId != taskId || item.status != OfflineStore.ST_DOWNLOADING) return Result.failure()
        val part = try {
            OfflineStore.partFor(applicationContext, vpath)
        } catch (e: IllegalStateException) {
            markFailed(item, 0, e, taskId)
            return Result.failure()
        } catch (e: SecurityException) {
            markFailed(item, 0, e, taskId)
            return Result.failure()
        }

        var wasCancelled = false
        return try {
            setForeground(foregroundInfo(name, 0))
            download(vpath, name, declaredSize, item, part, taskId)
            Result.success()
        } catch (e: CancellationException) {
            wasCancelled = true
            throw e
        } catch (e: IOException) {
            markFailed(item, part.length(), e, taskId)
            Result.failure()
        } catch (e: IllegalArgumentException) {
            markFailed(item, part.length(), e, taskId)
            Result.failure()
        } catch (e: IllegalStateException) {
            markFailed(item, part.length(), e, taskId)
            Result.failure()
        } catch (e: SecurityException) {
            markFailed(item, part.length(), e, taskId)
            Result.failure()
        } finally {
            if (!wasCancelled) {
                val current = OfflineStore.get(applicationContext, vpath)
                if (current == null) {
                    part.delete()
                } else if (current.status == OfflineStore.ST_DOWNLOADING && current.taskId == taskId) {
                    markFailed(current, part.length(), IOException("下载任务已中断"), taskId)
                }
            }
            // 一个任务结束(成功/失败/暂停):清理超限容量,并补位队列里下一个。
            OfflineDownloader.onTaskFinished(applicationContext)
        }
    }

    private fun markFailed(item: OfflineStore.Item, bytes: Long, error: Exception, taskId: String) {
        OfflineStore.updateIfStatus(
            applicationContext,
            item.copy(
                bytes = bytes.coerceAtLeast(0),
                status = OfflineStore.ST_FAILED,
                msg = error.message ?: "下载失败",
            ),
            OfflineStore.ST_DOWNLOADING,
            taskId,
        )
    }

    private suspend fun download(
        vpath: String,
        name: String,
        declaredSize: Long,
        oldItem: OfflineStore.Item,
        part: File,
        taskId: String,
    ) {
        val parent = part.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("无法创建离线缓存目录")
        }
        var existing = if (part.exists()) part.length() else 0L
        if (declaredSize > 0 && existing >= declaredSize) {
            if (!part.delete() && part.exists()) throw IOException("无法重置不完整的缓存文件")
            existing = 0
        }
        if (declaredSize > 0) {
            val availableBytes = StatFs(parent?.absolutePath ?: applicationContext.filesDir.absolutePath).availableBytes
            if (availableBytes < declaredSize - existing) throw IOException("手机存储空间不足")
        }

        // 大文件且没有历史进度:3 路 Range 并行拉取,写同一个稀疏文件的不同区间。
        if (existing == 0L && declaredSize >= PARALLEL_MIN_BYTES) {
            downloadRanges(vpath, name, declaredSize, oldItem, part, taskId)
            return
        }

        val request = Request.Builder()
            .url(LinNasProClient().rawUrl(vpath, true))
            .apply {
                if (existing > 0) header("Range", "bytes=$existing-")
            }
            .build()
        val call = http.newCall(request)
        call.awaitResponse().use { response ->
                val body = response.body ?: throw IOException("服务器返回空响应")
                if (response.code == 401) throw IOException("登录已失效，请重新登录后重试")
                val plan = planDownloadResponse(
                    statusCode = response.code,
                    contentRangeHeader = response.header("Content-Range"),
                    contentLength = body.contentLength(),
                    existingBytes = existing,
                    declaredSize = declaredSize,
                )
                val total = plan.totalBytes ?: declaredSize
                OfflineStore.updateIfStatus(
                    applicationContext,
                    oldItem.copy(
                        size = total,
                        bytes = plan.offset,
                        status = OfflineStore.ST_DOWNLOADING,
                        msg = "",
                    ),
                    OfflineStore.ST_DOWNLOADING,
                    taskId,
                )

                var received = 0L
                var lastUpdate = 0L
                // 用 BufferedOutputStream 包裹 FileOutputStream 避免小块写入;raw 句柄保留给 fd.sync()
                FileOutputStream(part, plan.append).use { raw ->
                    val output = raw.buffered(TransferHttp.BUFFER_SIZE)
                    val stream = body.byteStream()
                    val buffer = ByteArray(TransferHttp.BUFFER_SIZE)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = stream.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        if (plan.expectedBytes != null && received + count > plan.expectedBytes) {
                            throw IOException("服务器发送的数据超过声明范围")
                        }
                        output.write(buffer, 0, count)
                        received += count
                        val now = System.currentTimeMillis()
                        if (now - lastUpdate >= 400) {
                            lastUpdate = now
                            publishProgress(vpath, name, plan.offset + received, total, taskId)
                        }
                    }
                    output.flush()
                    raw.fd.sync()
                }

                if (plan.expectedBytes != null && received != plan.expectedBytes) {
                    throw IOException("下载数据不完整，可继续重试")
                }
                if (!plan.isFinalRange) {
                    throw IOException("服务器仅返回部分内容，可继续重试")
                }
                finishDownload(part, vpath, name, total, taskId)
        }
    }

    /**
     * 大文件多连接下载:按 [PARALLEL_CONNECTIONS] 切成连续区间,每个连接请求一个 Range,
     * 通过 FileChannel 的定位写并发落到同一个 .part 文件。
     * 只在「无历史进度」时启用;中途失败会删除半成品,重试从 0 开始。
     */
    private suspend fun downloadRanges(
        vpath: String,
        name: String,
        total: Long,
        oldItem: OfflineStore.Item,
        part: File,
        taskId: String,
    ) {
        val ranges = splitDownloadRanges(total, PARALLEL_CONNECTIONS)
        if (ranges.isEmpty()) throw IOException("文件大小无效，无法分段下载")
        val received = AtomicLong(0)
        val lastNotify = AtomicLong(0)
        // 每段已写入字节;重试时用它回滚该段已计入的进度,避免进度超过 100%。
        val rangeBytes = AtomicLongArray(ranges.size)
        // 完成位图:所有段都置 1 才算完整(配合总长度校验)。
        val completed = AtomicIntegerArray(ranges.size)
        OfflineStore.updateIfStatus(
            applicationContext,
            oldItem.copy(size = total, bytes = 0, status = OfflineStore.ST_DOWNLOADING, msg = ""),
            OfflineStore.ST_DOWNLOADING,
            taskId,
        )
        try {
            RandomAccessFile(part, "rw").use { raf ->
                raf.setLength(total)
                coroutineScope {
                    ranges.mapIndexed { index, range ->
                        async(Dispatchers.IO) {
                            var attempt = 0
                            while (true) {
                                try {
                                    downloadOneRange(
                                        vpath, total, range, raf, index,
                                        rangeBytes, received, lastNotify, name, taskId,
                                    )
                                    completed.set(index, 1)
                                    return@async
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: IOException) {
                                    attempt++
                                    received.addAndGet(-rangeBytes.getAndSet(index, 0))
                                    if (attempt >= 2) throw e
                                    delay(600)
                                }
                            }
                        }
                    }.awaitAll()
                }
            }
            if ((0 until ranges.size).any { completed.get(it) == 0 } || received.get() != total) {
                throw IOException("分段下载总长度校验失败: 预期 $total 字节,实际 ${received.get()} 字节")
            }
            finishDownload(part, vpath, name, total, taskId)
        } catch (e: Exception) {
            // 稀疏文件无法安全续传,失败/取消后删除半成品,下次从头分段下载。
            part.delete()
            throw e
        }
    }

    /** 下载单个连续区间;失败由调用方重试(重写同一区间是幂等的)。 */
    private suspend fun downloadOneRange(
        vpath: String,
        total: Long,
        range: LongRange,
        raf: RandomAccessFile,
        index: Int,
        rangeBytes: AtomicLongArray,
        received: AtomicLong,
        lastNotify: AtomicLong,
        name: String,
        taskId: String,
    ) {
        val req = Request.Builder()
            .url(LinNasProClient().rawUrl(vpath, true))
            .header("Range", "bytes=${range.first}-${range.last}")
            .build()
        http.newCall(req).awaitResponse().use { response ->
            if (response.code == 401) throw IOException("登录已失效，请重新登录后重试")
            if (response.code != 206) {
                throw IOException("服务器未返回分段内容(HTTP ${response.code})")
            }
            val body = response.body ?: throw IOException("服务器返回空响应")
            val contentRange = response.header("Content-Range").orEmpty()
            val rangeStart = contentRange
                .substringAfter("bytes", "")
                .trim()
                .substringBefore('-')
                .toLongOrNull()
            if (rangeStart != null && rangeStart != range.first) {
                throw IOException("服务器返回的分段范围不匹配")
            }
            val serverTotal = contentRange.substringAfter('/', "").toLongOrNull()
            if (serverTotal != null && serverTotal != total) {
                throw IOException("服务器文件大小已变化，请重新下载")
            }
            var pos = range.first
            val buffer = ByteArray(TransferHttp.BUFFER_SIZE)
            body.byteStream().use { input ->
                while (pos <= range.last) {
                    coroutineContext.ensureActive()
                    val want = minOf(buffer.size.toLong(), range.last - pos + 1).toInt()
                    val n = input.read(buffer, 0, want)
                    if (n < 0) break
                    if (n == 0) continue
                    val slice = ByteBuffer.wrap(buffer, 0, n)
                    var written = 0
                    while (slice.hasRemaining()) {
                        written += raf.channel.write(slice, pos + written)
                    }
                    pos += n
                    rangeBytes.set(index, pos - range.first)
                    val done = received.addAndGet(n.toLong())
                    val now = System.currentTimeMillis()
                    val prev = lastNotify.get()
                    if (now - prev >= 400 && lastNotify.compareAndSet(prev, now)) {
                        publishProgress(vpath, name, done, total, taskId)
                    }
                }
            }
            if (pos != range.last + 1) {
                throw IOException("分段下载不完整，可重试")
            }
        }
    }

    /** 校验大小、改名为正式缓存并写入完成状态。 */
    private suspend fun finishDownload(part: File, vpath: String, name: String, total: Long, taskId: String) {
        val finalSize = part.length()
        if (total > 0 && finalSize != total) {
            throw IOException("文件大小校验失败: 预期 $total 字节,实际 $finalSize 字节")
        }
        coroutineContext.ensureActive()
        val target = OfflineStore.fileFor(applicationContext, vpath)
        try {
            android.system.Os.rename(part.absolutePath, target.absolutePath)
        } catch (e: android.system.ErrnoException) {
            throw IOException("无法安全完成离线缓存: ${e.message}", e)
        }
        // v1.8.1:缓存等同下载 —— 若用户选了下载目录,把成品同步一份过去(可在「文件」里找到)
        val savedUri = copyToDownloadTree(target, name)
        val saved = OfflineStore.updateIfStatus(
            applicationContext,
            OfflineStore.Item(
                vpath = vpath,
                name = name,
                size = finalSize,
                bytes = finalSize,
                status = OfflineStore.ST_DONE,
                speedBps = 0,
                savedUri = savedUri,
                lastAccess = System.currentTimeMillis(),
            ),
            OfflineStore.ST_DOWNLOADING,
            taskId,
        )
        if (!saved) {
            target.delete()
            throw CancellationException("下载任务已取消")
        }
        updateNotification(name, 100, ongoing = false)
    }

    /**
     * 把缓存成品复制到用户设置的下载目录(SAF),返回 content:// 地址;失败返回空串。
     * 仍保留应用内副本用于离线播放。
     */
    private fun copyToDownloadTree(src: File, name: String): String {
        val tree = UiPrefs.downloadTreeUri(applicationContext)
        if (tree.isBlank()) return ""
        return try {
            val treeUri = android.net.Uri.parse(tree)
            val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri),
            )
            val mime = android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
            val doc = android.provider.DocumentsContract.createDocument(
                applicationContext.contentResolver, parent, mime, name,
            ) ?: return ""
            applicationContext.contentResolver.openOutputStream(doc)?.use { out ->
                src.inputStream().use { it.copyTo(out) }
            } ?: return ""
            doc.toString()
        } catch (_: Exception) {
            ""
        }
    }

    private fun publishProgress(vpath: String, name: String, bytes: Long, total: Long, taskId: String) {
        val current = OfflineStore.get(applicationContext, vpath) ?: return
        if (current.status != OfflineStore.ST_DOWNLOADING) return
        val now = System.currentTimeMillis()
        val bps = speedMeters.getOrPut(vpath) { SpeedMeter() }.update(now, bytes)
        OfflineStore.updateIfStatus(
            applicationContext,
            current.copy(size = total, bytes = bytes, msg = "", speedBps = bps),
            OfflineStore.ST_DOWNLOADING,
            taskId,
        )
        val percent = if (total > 0) ((bytes.toDouble() / total) * 100).toInt().coerceIn(0, 100) else 0
        updateNotification(name, percent, ongoing = true)
    }

    private fun foregroundInfo(name: String, percent: Int): ForegroundInfo {
        ensureNotificationChannel()
        val notification = buildNotification(name, percent, ongoing = true)
        val id = notificationId()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    private fun updateNotification(name: String, percent: Int, ongoing: Boolean) {
        // Android 13+ 没给 POST_NOTIFICATIONS 时直接跳过通知:
        // 通知只是进度展示,不能因为它不可用就把下载判成失败(见 canNotify)。
        if (!canNotify(applicationContext)) return
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        ensureNotificationChannel()
        try {
            manager.notify(notificationId(), buildNotification(name, percent, ongoing))
        } catch (_: SecurityException) {
            // 权限在通知发出前被撤销:静默跳过,不影响下载本身。
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "离线缓存", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun buildNotification(name: String, percent: Int, ongoing: Boolean) =
        NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (ongoing) "正在缓存: $name" else "缓存完成: $name")
            .setProgress(100, percent, false)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            // 文件名可能含「体检报告」「离婚协议」一类隐私信息:锁屏上不展示内容。
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()

    private fun notificationId(): Int =
        NOTIFICATION_ID_BASE + (inputData.getString(KEY_VPATH).orEmpty().hashCode() and 0x3fffffff)

    private suspend fun Call.awaitResponse(): Response =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) {
                        continuation.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }
}
