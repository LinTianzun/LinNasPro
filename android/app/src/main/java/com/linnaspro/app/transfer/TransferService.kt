package com.linnaspro.app.transfer

import com.linnaspro.app.ui.errtext.ErrorText

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.linnaspro.app.DownloadMime
import com.linnaspro.app.SpeedMeter
import com.linnaspro.app.Prefs
import com.linnaspro.app.TlsTrust
import com.linnaspro.app.TransferStore
import com.linnaspro.app.upload.UploadQueuePolicy
import com.linnaspro.app.UiPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * 统一下载 / 打包下载前台服务(v1.8.0)。
 *
 * 为什么不再用系统 DownloadManager:它可以下载,但把文件写进应用私有目录,
 * 手机「文件」里根本看不到,下载完也没有"打开"入口 —— 用户感受就是"进度跑完然后卡住/失败"。
 * 这里改为:
 *  - 保存位置由用户在设置里用 SAF(系统文件夹选择器)指定,存到用户能看到的地方;
 *  - 自己实现队列与进度,支持暂停 / 继续(断点续传)、取消、重试,并记录失败原因;
 *  - 完成后在传输页提供「打开 / 分享」。
 */
/**
 * 全局共享的下载 HTTP 客户端。
 *
 * 为什么共享:TransferService 与离线缓存 Worker 之前各自 new OkHttpClient,
 * 每建一次就新建一套连接池与线程池,每个任务都要重新握一次 TCP/TLS;
 * 共享单例后连接可复用(同一 NAS 主机长连接),4 路并发上限也避免突发连接把 NAS 打满。
 */
object TransferHttp {
    /** 读写缓冲 1MB:千兆局域网下更少系统调用,单任务仅多占约 1MB 内存。 */
    const val BUFFER_SIZE = 1024 * 1024

    val client: OkHttpClient = TlsTrust.configure(OkHttpClient.Builder())
        // 下载/打包也带上与主客户端一致的设备身份,避免设备管理里多出一条「未知设备」。
        .addInterceptor(com.linnaspro.app.deviceIdentityInterceptor())
        .addInterceptor(com.linnaspro.app.serverTokenInterceptor())
        // 跨主机重定向时把凭据头剥掉:放在补头之后,才能连刚加上的设备标识一起摘掉。
        .addInterceptor(com.linnaspro.app.crossHostCredentialStripInterceptor())
        // 重定向的每一跳都要再剥一次(应用级拦截器只跑一遍)。
        .addNetworkInterceptor(com.linnaspro.app.crossHostCredentialStripNetworkInterceptor())
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        // 局域网偶发丢包时自动重试连接,避免整条下载直接失败
        .retryOnConnectionFailure(true)
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .dispatcher(Dispatcher().apply {
            maxRequests = 4
            maxRequestsPerHost = 4
        })
        .build()
}

class TransferService : Service() {

    companion object {
        const val CHANNEL_ID = "download"
        const val NOTIF_ID = 210

        /** 兜底同时下载数(服务端 maxDownloads 缺省 3,未同步过设置时用它)。 */
        const val MAX_PARALLEL_DOWNLOADS = 3

        /** 服务端 maxDownloads 的本地缓存键(设置页加载/保存时写入)。 */
        const val PREF_MAX_DOWNLOADS = "max_downloads"

        /** 当前下载并发数:读服务端设置缓存,实时生效(设置页保存后立即改变调度)。 */
        fun downloadConcurrency(): Int =
            UploadQueuePolicy.clampConcurrency(Prefs.get(PREF_MAX_DOWNLOADS, ""), MAX_PARALLEL_DOWNLOADS)

        private val queue = ConcurrentLinkedQueue<String>()
        private val cancelled = ConcurrentHashMap.newKeySet<String>()
        private val paused = ConcurrentHashMap.newKeySet<String>()

        /**
         * 未完成下载的临时文件位置(应用私有目录)。传输页删除任务时用它清理 .part 残留;
         * 只计算路径,不创建目录。
         */
        fun partFile(ctx: Context, fileName: String): File {
            val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
            return File(File(base, "Download/linNasPro"), fileName + ".part")
        }

        // B5:以下四个状态变更都要读写 Room(B5 起不允许主线程查询),统一 suspend + IO,
        // 调用方(TransferTabController)在协程里调用。
        suspend fun enqueue(ctx: Context, item: TransferStore.Item) = withContext(Dispatchers.IO) {
            TransferStore.put(ctx, item)
            cancelled.remove(item.id)
            paused.remove(item.id)
            queue.add(item.id)
            kick(ctx)
        }

        suspend fun resume(ctx: Context, id: String) = withContext(Dispatchers.IO) {
            val item = TransferStore.get(ctx, id) ?: return@withContext
            // 放宽到 ST_QUEUED / ST_RUNNING:进程被杀后 DB 里残留的这两个状态也允许「继续」。
            if (!canResume(item.state)) return@withContext
            cancelled.remove(id)
            paused.remove(id)
            TransferStore.put(ctx, item.copy(state = TransferStore.ST_QUEUED, error = ""))
            if (!queue.contains(id)) queue.add(id)
            kick(ctx)
        }

        /**
         * P1-9:进程被杀 / 重启后重建下载队列。队列只在内存(ConcurrentLinkedQueue)里,进程死亡即丢,
         * 但 TransferStore 里 ST_RUNNING / ST_QUEUED 的记录还在 —— 不重建就永远卡在「排队中」。
         * 启动时扫一遍,把这两类改回 ST_QUEUED 重新入队并 kick 服务。返回重建的任务数。
         */
        suspend fun restore(ctx: Context): Int = withContext(Dispatchers.IO) {
            val pending = restorePlan(TransferStore.all(ctx))
            for (item in pending) {
                TransferStore.put(ctx, item.copy(state = TransferStore.ST_QUEUED, error = ""))
                cancelled.remove(item.id)
                paused.remove(item.id)
                if (!queue.contains(item.id)) queue.add(item.id)
            }
            if (pending.isNotEmpty()) kick(ctx)
            pending.size
        }

        /** P1-9 纯判定:启动重建时哪些记录要重新入队 —— 进程被杀时残留的 ST_RUNNING / ST_QUEUED。 */
        internal fun restorePlan(items: List<TransferStore.Item>): List<TransferStore.Item> =
            items.filter { it.state == TransferStore.ST_RUNNING || it.state == TransferStore.ST_QUEUED }

        /** P1-9 纯判定:「继续」接受哪些状态(含进程被杀后残留的 ST_QUEUED / ST_RUNNING)。 */
        internal fun canResume(state: String): Boolean =
            state == TransferStore.ST_PAUSED || state == TransferStore.ST_FAILED ||
                state == TransferStore.ST_QUEUED || state == TransferStore.ST_RUNNING

        suspend fun pause(ctx: Context, id: String) = withContext(Dispatchers.IO) {
            paused.add(id)
            val item = TransferStore.get(ctx, id) ?: return@withContext
            if (item.state == TransferStore.ST_QUEUED) {
                queue.remove(id)
                TransferStore.put(ctx, item.copy(state = TransferStore.ST_PAUSED))
            }
        }

        suspend fun cancel(ctx: Context, id: String) = withContext(Dispatchers.IO) {
            cancelled.add(id)
            queue.remove(id)
            val item = TransferStore.get(ctx, id) ?: return@withContext
            if (item.state != TransferStore.ST_DONE) {
                TransferStore.put(ctx, item.copy(state = TransferStore.ST_CANCELLED, error = ""))
            }
        }

        suspend fun remove(ctx: Context, id: String) = withContext(Dispatchers.IO) {
            cancel(ctx, id)
            paused.remove(id)
            TransferStore.remove(ctx, id)
        }

        private fun kick(ctx: Context) {
            val intent = Intent(ctx, TransferService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent)
            else ctx.startService(intent)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // 复用全局单例客户端(见文件顶部 TransferHttp),不再每个 Service 实例新建
    private val http = TransferHttp.client

    /**
     * 调度互斥锁:让「入队 → 启动」与「队列取空 → 退出」互斥,
     * 避免新任务恰好落在最后一个 worker 退出、running 尚未复位的窗口里而滞留。
     */
    private val schedulerLock = Any()

    /** 本 Service 实例是否已有调度循环在跑(实例级,服务重建后可重新启动)。 */
    @Volatile private var running = false

    /** 正在下载的文件数:上限每轮重读设置,不用固定 worker 数。 */
    private val active = java.util.concurrent.atomic.AtomicInteger(0)

    /** 最近一次 onStartCommand 的 startId,用于安全停止(有新启动时不停止)。 */
    @Volatile private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "下载", NotificationManager.IMPORTANCE_LOW),
            )
            startForeground(NOTIF_ID, notify("下载服务运行中", 0, true))
        }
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
        // minSdk 24:STOP_FOREGROUND_REMOVE 自 API 24 起可用,无需再分支。
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private suspend fun runQueue() = coroutineScope {
        while (true) {
            // 并发上限每轮重新读取:设置页改 maxDownloads 后立即生效,不再固定 2 个 worker。
            val limit = downloadConcurrency()
            if (active.get() < limit) {
                val id = queue.poll()
                if (id != null) {
                    val item = TransferStore.get(applicationContext, id)
                    if (item == null || item.state != TransferStore.ST_QUEUED || cancelled.contains(id)) continue
                    active.incrementAndGet()
                    launch(Dispatchers.IO) {
                        try {
                            runCatching { downloadOne(item) }
                        } finally {
                            cancelled.remove(id)
                            paused.remove(id)
                            active.decrementAndGet()
                        }
                    }
                    continue
                }
            }
            // 队列空且没有在跑的任务:退出(退出判定与入队启动共用调度锁)。
            if (active.get() == 0) {
                val stopId = synchronized(schedulerLock) {
                    if (queue.isEmpty() && active.get() == 0) {
                        running = false
                        lastStartId
                    } else -1
                }
                if (stopId >= 0) {
                    stopSelf(stopId)
                    break
                }
            }
            delay(100)
        }
    }

    private suspend fun downloadOne(item: TransferStore.Item) {
        val id = item.id
        val treeUri = item.treeUri.ifBlank { UiPrefs.downloadTreeUri(this) }
        val fileName = safeName(item.fileName.ifBlank { "下载" })
        val mime = item.mime.ifBlank { guessMime(fileName) }
        var targetName = fileName
        var fellBackToPrivate = false

        TransferStore.put(this, item.copy(
            state = TransferStore.ST_RUNNING, error = "", done = 0,
            total = item.total, speedBps = 0, updatedAt = System.currentTimeMillis(),
        ))
        updateNotify(item.title, 0, true)
        val speed = SpeedMeter()

        // 私有目录下载支持断点续传;SAF 目标每次从头写(系统文档接口不支持在已有文件里定位)。
        var part: File? = null
        var startAt = 0L
        val reqB = Request.Builder().url(item.url)
        if (treeUri.isBlank()) {
            val dir = privateDir()
            part = File(dir, fileName + ".part")
            if (part.exists()) startAt = part.length()
            if (startAt > 0) reqB.header("Range", "bytes=$startAt-")
        }

        var outputUri: Uri? = null
        var out: OutputStream? = null
        try {
            http.newCall(reqB.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val text = resp.body?.string().orEmpty()
                    throw IOException(httpError(resp.code, text))
                }
                val body = resp.body ?: throw IOException("服务器返回空响应")
                val contentLength = body.contentLength()
                // 评审 P2:服务端没按 Range 返回(200)时要从头写,所以先把 startAt 归零再算 total,
                // 否则 total 被算成「旧偏移 + 全长」,进度条永远到不了 100%。
                if (resp.code != 206 && startAt > 0) startAt = 0
                val total = if (contentLength > 0) startAt + contentLength else item.total
                val from = if (resp.code == 206) startAt else 0L
                val expected = if (contentLength > 0) contentLength else -1L

                val opened: OutputStream
                if (treeUri.isNotBlank()) {
                    // SAF 目录可能已失去授权、不可写或不接受 APK/ZIP 的 MIME:先尝试
                    // 原 MIME + 通用 octet-stream;仍失败就回退到应用私有目录，
                    // 不能让整次下载在刚拿到响应头时直接失败。
                    val openedTree = openTreeOutput(treeUri, mime, fileName)
                    if (openedTree != null) {
                        outputUri = openedTree.first
                        opened = openedTree.second
                    } else {
                        fellBackToPrivate = true
                        val target = uniquePrivateTarget(fileName)
                        targetName = target.name
                        part = File(target.parentFile, target.name + ".part")
                        if (part!!.exists()) part!!.delete()
                        startAt = 0
                        opened = FileOutputStream(part!!, false)
                    }
                } else {
                    opened = FileOutputStream(part!!, startAt > 0)
                }
                out = opened
                // 用 BufferedOutputStream 包裹:SAF 的 openOutputStream 往往是未缓冲的小写入,包一层显著减少系统调用
                val sink = opened.buffered(TransferHttp.BUFFER_SIZE)

                var received = 0L
                var lastUi = 0L
                val buf = ByteArray(TransferHttp.BUFFER_SIZE)
                val input: InputStream = body.byteStream()
                while (true) {
                    if (cancelled.contains(id)) throw Cancelled()
                    if (paused.contains(id)) throw Interrupted()
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    sink.write(buf, 0, n)
                    received += n
                    val now = System.currentTimeMillis()
                    if (now - lastUi >= 400) {
                        lastUi = now
                        val doneNow = from + received
                        val bps = speed.update(now, doneNow)
                        TransferStore.put(this, TransferStore.get(this, id)?.copy(
                            state = TransferStore.ST_RUNNING, done = doneNow,
                            total = if (total > 0) total else 0,
                            speedBps = bps, updatedAt = now,
                        ) ?: item)
                        updateNotify(item.title, percent(doneNow, total), total <= 0)
                    }
                }
                if (expected > 0 && received != expected) throw IOException("下载不完整($received/$expected 字节),可重试")
                sink.flush()
                runCatching { (opened as? FileOutputStream)?.fd?.sync() }
                out = null
                runCatching { opened.close() }

                val finalUri: String
                if (treeUri.isBlank() || fellBackToPrivate) {
                    val target = if (fellBackToPrivate) File(privateDir(), targetName) else File(privateDir(), fileName)
                    if (target.exists()) target.delete()
                    if (!part!!.renameTo(target)) throw IOException("无法保存下载文件")
                    finalUri = FileProvider.getUriForFile(
                        this, "$packageName.fileprovider", target,
                    ).toString()
                } else {
                    finalUri = outputUri.toString()
                }
                val finalSize = if (total > 0) total else received + from
                TransferStore.put(this, TransferStore.Item(
                    id = id, title = item.title, url = item.url,
                    fileName = if (fellBackToPrivate) targetName else fileName, kind = item.kind,
                    treeUri = if (fellBackToPrivate) "" else item.treeUri, total = finalSize, done = finalSize,
                    state = TransferStore.ST_DONE, localUri = finalUri, mime = mime,
                    createdAt = item.createdAt, speedBps = 0,
                    updatedAt = System.currentTimeMillis(),
                ))
                if (fellBackToPrivate) {
                    updateNotify("所选目录不可写，已保存到应用私有目录", 100, false)
                } else {
                    updateNotify("已下载 ${item.title}", 100, false)
                }
            }
        } catch (e: Cancelled) {
            out?.let { runCatching { it.close() } }
            part?.delete()
            outputUri?.let { runCatching { DocumentsContract.deleteDocument(contentResolver, it) } }
            // 状态已由 cancel() 置为 cancelled,这里不再覆盖
        } catch (e: Interrupted) {
            out?.let { runCatching { it.close() } }
            val saved = if (treeUri.isBlank() || fellBackToPrivate) (part?.length() ?: 0L) else 0L
            if (treeUri.isNotBlank() && !fellBackToPrivate) {
                outputUri?.let { runCatching { DocumentsContract.deleteDocument(contentResolver, it) } }
            }
            TransferStore.get(this, id)?.let {
                TransferStore.put(this, it.copy(
                    state = TransferStore.ST_PAUSED, done = saved,
                    // 已回退到私有目录时清掉失效树，续传直接复用 .part 断点。
                    treeUri = if (fellBackToPrivate) "" else it.treeUri,
                    fileName = if (fellBackToPrivate) targetName else it.fileName,
                ))
            }
            updateNotify("已暂停 ${item.title}", 0, false)
        } catch (e: Exception) {
            out?.let { runCatching { it.close() } }
            if (treeUri.isNotBlank() && !fellBackToPrivate) {
                outputUri?.let { runCatching { DocumentsContract.deleteDocument(contentResolver, it) } }
            }
            val msg = ErrorText.reason(this, e)
            val saved = if (treeUri.isBlank() || fellBackToPrivate) (part?.length() ?: 0L) else 0L
            TransferStore.get(this, id)?.let {
                if (it.state != TransferStore.ST_CANCELLED) {
                    TransferStore.put(this, it.copy(
                        state = TransferStore.ST_FAILED, error = msg, done = saved,
                    ))
                }
            }
            updateNotify("下载失败 ${item.title}:$msg", 0, false)
        }
    }

    private class Cancelled : IOException("已取消")
    private class Interrupted : IOException("已暂停")

    private fun percent(done: Long, total: Long): Int =
        if (total > 0) ((done.toDouble() / total) * 100).toInt().coerceIn(0, 100) else 0

    private fun safeName(name: String): String =
        name.replace('/', '_').replace('\\', '_').replace(":", "_").ifBlank { "下载" }.take(180)

    private fun privateDir(): File {
        val base = getExternalFilesDir(null) ?: filesDir
        return File(base, "Download/linNasPro").apply {
            if (!exists() && !mkdirs()) throw IOException("无法创建下载目录")
        }
    }

    private fun guessMime(name: String): String = DownloadMime.of(name)

    /** 私有目录里找一个不重名的目标文件（回退保存时避免覆盖已有下载）。 */
    private fun uniquePrivateTarget(name: String): File {
        val dir = privateDir()
        val first = File(dir, name)
        if (!first.exists()) return first
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1..999) {
            val f = File(dir, "$stem ($i)$ext")
            if (!f.exists()) return f
        }
        return File(dir, "$stem-${System.currentTimeMillis()}$ext")
    }

    private fun httpError(code: Int, body: String): String {
        val serverMsg = try {
            JSONObject(body).optString("error")
        } catch (_: Exception) {
            ""
        }
        return when {
            serverMsg.isNotBlank() -> serverMsg
            code == 401 -> "登录已失效,请重新登录"
            code == 403 -> "没有权限下载该内容"
            code == 404 -> "文件不存在(可能已被移动或删除)"
            else -> "HTTP $code"
        }
    }

    /**
     * 在 SAF 树目录里创建并打开文件；返回 (文档 Uri, 输出流)。
     * 先按目标 MIME 创建，失败再用 application/octet-stream 重试；两者都不行返回 null，
     * 由调用方回退到应用私有目录。创建成功但打开失败时会删掉空文档，避免残留 0 字节文件。
     */
    private fun openTreeOutput(treeUri: String, mime: String, fileName: String): Pair<Uri, OutputStream>? {
        val parent = try {
            val tree = Uri.parse(treeUri)
            val docId = DocumentsContract.getTreeDocumentId(tree)
            DocumentsContract.buildDocumentUriUsingTree(tree, docId)
        } catch (_: Exception) {
            return null
        }
        val mimes = listOf(mime, "application/octet-stream").filter { it.isNotBlank() }.distinct()
        for (m in mimes) {
            val uri = try {
                DocumentsContract.createDocument(contentResolver, parent, m, fileName)
            } catch (_: Exception) {
                null
            } ?: continue
            val os = try {
                contentResolver.openOutputStream(uri)
            } catch (_: Exception) {
                null
            }
            if (os != null) return uri to os
            runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
        }
        return null
    }

    // ---- 通知 ----

    private fun notify(title: String, pct: Int, indeterminate: Boolean): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setOngoing(indeterminate || pct < 100)
            .setOnlyAlertOnce(true)
        if (indeterminate) b.setProgress(0, 0, true) else b.setProgress(100, pct, false)
        return b.build()
    }

    private fun updateNotify(title: String, pct: Int, indeterminate: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        runCatching { nm.notify(NOTIF_ID, notify(title, pct, indeterminate)) }
    }
}
