package com.linnaspro.app

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream

// ---------- 上传:C② 从 LinNasClient.kt 拆出 ----------

/**
 * 分块大小兜底:正常以服务端 /api/upload/init 返回的 chunkSize 为准(当前 16 MiB),
 * 只有老服务端不返回 / 返回非正数时才用这个值。
 *
 * 文件上传与「空间」附件上传共用这一份常量,避免两处各写一个数导致
 * 请求分片与续传 offset 约定不一致(续传 offset 由服务端已收字节决定,分片必须按同一档切)。
 */
internal const val UPLOAD_CHUNK_FALLBACK = 16L * 1024 * 1024

/**
 * 分块上传失败分流:服务端任务中心请求暂停时返回 409 + code=upload_paused,
 * 这里转成 LinNasProClient.UploadInterrupted(cancelled=false) 让 worker 优雅停止(保留 .part 进度、
 * 不计失败、不重试),等 resume 后从 offset 续传。非暂停错误返回 null,由调用方按原逻辑抛 ApiException。
 */
/**
 * 分片内的细粒度进度上报:把一次 16 MiB 的分片切成 [SLICE_BYTES] 小段写进 OkHttp 的 sink,
 * 每写一段回调一次累计字节(含本片之前已确认的 [baseSent])。
 *
 * 为什么要有它:服务端确认粒度是整片,不切段时进度条只会每 16 MiB 跳一次,
 * 大文件看起来「卡住不动」。这里只在传输层切片,HTTP 请求数、offset 续传协议完全不变。
 */
private const val SLICE_BYTES = 256 * 1024

/** 单片最多重试次数:按 1s/2s/4s/8s/16s/30s 退避,≈1 分钟内自愈。 */
internal const val UPLOAD_CHUNK_RETRY_MAX = 6

/** 可重试的 HTTP 失败(5xx / 408):与 4xx 的业务错误分开,后者重试也没用。 */
internal class RetryableUploadException(val code: Int, message: String) : IOException(message)

/** 第 attempt 次重试前的等待毫秒数;429 按服务端 Retry-After(夹在 1~60s)。 */
internal fun uploadRetryDelayMs(attempt: Int, e: Throwable): Long {
    if (e is LockoutException) return e.retryAfterSec.coerceIn(1, 60) * 1000L
    val shift = (attempt - 1).coerceIn(0, 5)
    return (1000L shl shift).coerceAtMost(30_000L)
}

/**
 * 这次失败值不值得重试:断网 / 超时 / 5xx / 429 值得;暂停取消、4xx 业务错误、
 * 需要改密码都不值得(重试只会再失败一次,或把「已暂停」变成「失败」)。
 */
internal fun isRetryableUploadFailure(e: Throwable): Boolean = when {
    e is LinNasProClient.UploadInterrupted -> false
    e is PasswordChangeRequiredException -> false
    e is LockoutException -> true
    e is RetryableUploadException -> true
    e is ApiException -> false
    e is IOException -> true
    else -> false
}

/** 把输入流跳到 [target] 字节处;不支持 skip 的 provider 退化为「读出来丢掉」。 */
private fun seekInput(input: InputStream, target: Long, buffer: ByteArray) {
    var skipped = 0L
    while (skipped < target) {
        val n = input.skip(target - skipped)
        if (n > 0) {
            skipped += n
            continue
        }
        val need = minOf(target - skipped, buffer.size.toLong()).toInt().coerceAtLeast(1)
        val m = input.read(buffer, 0, need)
        if (m <= 0) throw IOException("resume offset failed: local file shorter than the $target bytes the server already has")
        skipped += m
    }
}

/** 重试前向服务端核对已收字节:上一片可能已经落盘,只是响应丢了。 */
private fun LinNasProClient.resyncReceived(uploadId: String, fallback: Long): Long =
    runCatching {
        JSONObject(get("/api/upload/status", mapOf("id" to uploadId))).getLong("received")
    }.getOrDefault(fallback)

internal class SliceRequestBody(
    private val buffer: ByteArray,
    offset: Int,
    private val length: Int,
    private val baseSent: Long,
    private val onProgress: (Long) -> Unit,
) : RequestBody() {
    private val sliceOffset = offset

    override fun contentType() = "application/octet-stream".toMediaType()

    override fun contentLength(): Long = length.toLong()

    override fun writeTo(sink: okio.BufferedSink) {
        var off = 0
        var lastReported = 0L
        while (off < length) {
            val n = minOf(SLICE_BYTES, length - off)
            sink.write(buffer, sliceOffset + off, n)
            off += n
            val done = baseSent + off
            // 每段都报会让主线程每秒收上千次;按 1/4 段节流,肉眼已连续。
            if (done - lastReported >= (SLICE_BYTES / 4).toLong() || off == length) {
                lastReported = done
                onProgress(done)
            }
        }
    }
}

internal fun uploadPauseSignal(body: String, code: Int): LinNasProClient.UploadInterrupted? {
    if (code != 409) return null
    val tag = try { JSONObject(body).optString("code") } catch (_: Exception) { "" }
    return if (tag == "upload_paused") LinNasProClient.UploadInterrupted(cancelled = false) else null
}

/** 丢弃未完成的上传会话(取消上传时调用)。 */
internal fun LinNasProClient.abortUpload(uploadId: String) {
    post("/api/upload/abort", JSONObject().put("uploadId", uploadId).toString())
}

/** 从本地文件上传。 */
internal suspend fun LinNasProClient.upload(
    source: java.io.File,
    vpathDir: String,
    onProgress: (Long) -> Unit = {},
    control: LinNasProClient.UploadControl? = null,
): String = upload(source.length(), vpathDir, source.name, { java.io.FileInputStream(source) }, onProgress, control)

/** 从任意输入流上传(ContentResolver 等)。 */
internal suspend fun LinNasProClient.upload(
    streamFactory: () -> InputStream,
    size: Long,
    name: String,
    vpathDir: String,
    onProgress: (Long) -> Unit = {},
    control: LinNasProClient.UploadControl? = null,
    /** 每次分片前重新读取的限速(字节/秒);返回 0 表示不限速。 */
    rateLimit: (() -> Long)? = null,
    resumeUploadId: String? = null,
): String = upload(size, vpathDir, name, streamFactory, onProgress, control, rateLimit, resumeUploadId)

internal suspend fun LinNasProClient.upload(
    size: Long,
    vpathDir: String,
    name: String,
    openStream: () -> InputStream,
    onProgress: (Long) -> Unit,
    control: LinNasProClient.UploadControl? = null,
    rateLimit: (() -> Long)? = null,
    /** 续传凭据:上一次会话的 uploadId。带上它服务端会复用原会话与 .part,从已收字节继续。 */
    resumeUploadId: String? = null,
): String {
    val initBody = JSONObject()
        .put("vpath", vpathDir)
        .put("name", name)
        .put("size", size)
    if (!resumeUploadId.isNullOrBlank()) initBody.put("uploadId", resumeUploadId)
    val init = JSONObject(post("/api/upload/init", initBody.toString()))
    val uploadId = init.getString("uploadId")
    control?.uploadId = uploadId
    var sent = init.getLong("received")
    val chunkSize = init.getLong("chunkSize").takeIf { it > 0 } ?: UPLOAD_CHUNK_FALLBACK
    // 整个上传复用一块缓冲,避免每个分片都分配 ByteArray(大文件会频繁触发 GC)。
    val buffer = ByteArray(minOf(chunkSize, maxOf(size, 1L)).toInt().coerceAtLeast(1))

    var input: InputStream = openStream()
    try {
        seekInput(input, sent, buffer) // 续传:跳过服务端已确认的字节
        var failures = 0
        while (sent < size) {
            if (control != null && (control.paused || control.cancelled)) {
                throw LinNasProClient.UploadInterrupted(control.cancelled)
            }
            // 每片重新读取限速:设置页调整后,正在进行的上传也会立即按新速率发送。
            val rate = rateLimit?.invoke() ?: 0L
            // 限速时把 16MB 分片再切成小片发送,避免「一次性 burst 16MB 再长时间等待」。
            val piece = if (rate > 0) {
                minOf(chunkSize, maxOf(16L * 1024, minOf(256L * 1024, rate / 10)))
            } else chunkSize
            val chunkLen = minOf(piece, size - sent).toInt()
            val pacedFrom = sent
            val pacedAt = System.currentTimeMillis()
            var off = 0
            while (off < chunkLen) {
                val n = input.read(buffer, off, chunkLen - off)
                if (n <= 0) throw IOException("读取文件提前结束")
                off += n
            }
            // 逐片上报:每 256 KiB 回调一次,进度条不再按 16 MiB 跳。
            val body: RequestBody = SliceRequestBody(
                buffer = buffer,
                offset = 0,
                length = chunkLen,
                baseSent = sent,
                onProgress = onProgress,
            )
            val req = Request.Builder()
                .url(url("/api/upload/chunk", mapOf("id" to uploadId, "offset" to sent.toString())))
                .post(body).build()
            try {
                http.newCall(req).execute().use { resp ->
                    val text = resp.body?.string() ?: ""
                    if (!resp.isSuccessful) {
                        // 429 限流:与 get/post 一致转 LockoutException,让上层按 Retry-After 退避。
                        if (resp.code == 429) {
                            throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
                        }
                        // 401 会话失效:多用户模式给出可读提示,而非泛化 HTTP 401。
                        if (resp.code == 401) {
                            throw ApiException(
                                if (ServerConfig.multiUser) ERR_SESSION_EXPIRED else parseErr(text, 401)
                            )
                        }
                        // 任务中心远程暂停:优雅停止(非失败),等 resume 续传。
                        uploadPauseSignal(text, resp.code)?.let { throw it }
                        // 5xx / 408 视为暂时性故障,重试;其余 4xx 直接失败。
                        if (resp.code >= 500 || resp.code == 408) {
                            throw RetryableUploadException(resp.code, parseErr(text, resp.code))
                        }
                        throw ApiException(parseErr(text, resp.code))
                    }
                    sent = JSONObject(text).getLong("received")
                    onProgress(sent)
                }
                failures = 0
            } catch (e: Throwable) {
                // 断网 / 超时 / 5xx:退避后从服务端已收字节续传,而不是整份重来。
                if (!isRetryableUploadFailure(e) || ++failures > UPLOAD_CHUNK_RETRY_MAX) throw e
                delay(uploadRetryDelayMs(failures, e))
                sent = resyncReceived(uploadId, sent)
                runCatching { input.close() }
                input = openStream()
                seekInput(input, sent, buffer)
                continue
            }
            if (rate > 0) {
                val expectMs = (sent - pacedFrom) * 1000 / rate
                val elapsed = System.currentTimeMillis() - pacedAt
                if (expectMs > elapsed) delay(expectMs - elapsed) // 非阻塞让出:限速不再占死协程线程
            }
        }
    } finally {
        runCatching { input.close() }
    }
    if (control != null && control.cancelled) throw LinNasProClient.UploadInterrupted(true)
    val done = JSONObject(
        post("/api/upload/complete", JSONObject().put("uploadId", uploadId).toString())
    )
    return done.optString("vpath")
}

// ---- 对话空间:单账号收件箱 ----
