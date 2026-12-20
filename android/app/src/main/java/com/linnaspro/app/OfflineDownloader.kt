package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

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
    suspend fun retry(ctx: Context, vpath: String): Boolean = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        val item = OfflineStore.get(app, vpath) ?: return@withContext false
        if (item.status != OfflineStore.ST_FAILED) return@withContext false
        resume(ctx, vpath, item.name, item.size)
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
                msg = ErrorText.friendlyText(ctx, error, R.string.offline_queue_start_failed),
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
