package com.linnaspro.app.ui.version

import android.content.Context
import android.os.SystemClock
import com.linnaspro.app.ApiException
import com.linnaspro.app.R
import com.linnaspro.app.SpeedMeter
import com.linnaspro.app.UpdateIntegrity
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 应用内更新包下载器：支持 **断点续传**（暂停/失败后保留 `.part`，下次带 `Range` 续传）。
 *
 * 服务端 `/api/app/apk` 本地文件走 `http.ServeContent`、GitHub 代理透传单段 Range，
 * 因此返回 206 时追加到已有 `.part`；若服务端忽略 Range 返回 200，则从头覆盖重下。
 * 纯下载逻辑独立于 Activity，便于单测覆盖续传决策与 Content-Range 解析。
 */
internal class DownloadCancelledException : Exception("download cancelled")

internal enum class ResumePlan { FRESH, APPEND, RESTART }

/** 根据已有分片大小与服务端响应码决定如何落盘。 */
internal fun planResume(partBytes: Long, serverStatus: Int): ResumePlan = when {
    partBytes <= 0 -> ResumePlan.FRESH
    serverStatus == 206 -> ResumePlan.APPEND
    serverStatus == 200 -> ResumePlan.RESTART
    else -> ResumePlan.FRESH
}

/** 解析 `Content-Range: bytes 100-199/1000` 的总长度；无法解析返回 0。 */
internal fun parseContentRangeTotal(header: String?): Long {
    val raw = header?.trim().orEmpty()
    if (raw.isEmpty()) return 0
    val slash = raw.lastIndexOf('/')
    if (slash < 0 || slash == raw.lastIndex) return 0
    val tail = raw.substring(slash + 1).trim()
    if (tail == "*") return 0
    return tail.toLongOrNull()?.takeIf { it > 0 } ?: 0L
}

internal fun partFileFor(finalFile: File): File = File(finalFile.parentFile, finalFile.name + ".part")

internal fun resumeBytes(part: File): Long = if (part.isFile && part.length() > 0) part.length() else 0L

internal fun updateApkFile(dir: File, ver: ServerVer): File =
    File(dir, "linnaspro-update-${ver.code}-${safeVerName(ver.name)}.apk")

internal fun safeVerName(name: String): String {
    val s = name.replace(Regex("[^A-Za-z0-9.]"), "_")
    return s.ifBlank { "ver" }
}

/**
 * 下载更新包到 [dir]，完成后返回校验过的最终 APK 文件。
 * @param onCall 下载开始时回调当前 [Call]，调用方据此暂停/取消。
 * @param onProgress pct(0–100，未知总长时为 0)、total、是否从断点续传。
 */
internal fun downloadApkResumable(
    ctx: Context,
    http: OkHttpClient,
    ver: ServerVer,
    dir: File,
    token: String,
    speed: SpeedMeter,
    onCall: (Call) -> Unit,
    onProgress: (Int, Long, Boolean) -> Unit,
): File {
    val out = updateApkFile(dir, ver)
    val part = partFileFor(out)
    cleanUpdateDir(dir, keepFinal = out, keepPart = part)
    if (out.exists()) out.delete()

    try {
        fetchToPart(ctx, http, ver, out, part, token, speed, allowRange = true, onCall = onCall, onProgress = onProgress)
    } catch (e: ResumeExpiredException) {
        // 断点超出服务端文件范围（例如更新包被替换）：清掉分片后从头重下一次。
        part.delete()
        fetchToPart(ctx, http, ver, out, part, token, speed, allowRange = false, onCall = onCall, onProgress = onProgress)
    }
    if (!part.exists() || !part.renameTo(out)) {
        part.copyTo(out, overwrite = true)
        part.delete()
    }
    if (ver.sha256.isNotBlank()) {
        val actual = UpdateIntegrity.sha256Hex(out)
        if (!UpdateIntegrity.matches(ver.sha256, actual)) {
            out.delete()
            throw IllegalStateException(ctx.getString(R.string.vc_apk_hash_mismatch))
        }
    }
    return out
}

private class ResumeExpiredException : Exception("range not satisfiable")

private fun fetchToPart(
    ctx: Context,
    http: OkHttpClient,
    ver: ServerVer,
    out: File,
    part: File,
    token: String,
    speed: SpeedMeter,
    allowRange: Boolean,
    onCall: (Call) -> Unit,
    onProgress: (Int, Long, Boolean) -> Unit,
): File {
    val existing = if (allowRange) resumeBytes(part) else 0L
    val builder = Request.Builder().url(ver.url).get().apply {
        if (token.isNotBlank()) header("X-Token", token)
        if (existing > 0) header("Range", "bytes=$existing-")
    }
    val call = http.newCall(builder.build())
    onCall(call)
    try {
        call.execute().use { resp ->
            if (resp.code == 416 && existing > 0) throw ResumeExpiredException()
            if (resp.code == 401) throw ApiException(ctx.getString(R.string.vc_session_expired))
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException(ctx.getString(R.string.vc_empty_response))
            val plan = planResume(existing, resp.code)
            val startBytes = if (plan == ResumePlan.APPEND) existing else 0L
            if (plan == ResumePlan.RESTART && part.exists()) part.delete()
            val resumed = plan == ResumePlan.APPEND && startBytes > 0
            val crTotal = if (resp.code == 206) parseContentRangeTotal(resp.header("Content-Range")) else 0L
            val contentLen = body.contentLength()
            val total = when {
                crTotal > 0 -> crTotal
                contentLen > 0 -> startBytes + contentLen
                else -> 0L
            }
            var received = startBytes
            if (startBytes > 0) {
                speed.update(SystemClock.elapsedRealtime(), received)
                onProgress(if (total > 0) ((received * 100) / total).toInt() else 0, total, true)
            } else {
                onProgress(0, total, false)
            }
            var lastPct = -1
            var lastEmit = SystemClock.elapsedRealtime()
            val buf = ByteArray(128 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(part, plan == ResumePlan.APPEND).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        received += n
                        val now = SystemClock.elapsedRealtime()
                        speed.update(now, received)
                        val pct = if (total > 0) ((received * 100) / total).toInt() else 0
                        // 百分比变化立即回报；长进度内最多每 250ms 刷新一次速度，避免每 128KB 触发重组。
                        if (pct != lastPct || now - lastEmit >= 250) {
                            lastPct = pct
                            lastEmit = now
                            onProgress(pct, total, resumed)
                        }
                    }
                }
            }
            if (total > 0 && received != total) {
                throw IllegalStateException(ctx.getString(R.string.vc_incomplete))
            }
            return out
        }
    } catch (e: IOException) {
        if (call.isCanceled()) throw DownloadCancelledException()
        throw e
    }
}

/** 清理历史更新包与分片（保留本次目标与其 `.part`）。 */
internal fun cleanUpdateDir(dir: File, keepFinal: File, keepPart: File) {
    try {
        dir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            val name = f.name
            if (!name.startsWith("linnaspro-update")) return@forEach
            if (f.absolutePath == keepFinal.absolutePath || f.absolutePath == keepPart.absolutePath) return@forEach
            if (f.length() > 0) f.delete()
        }
    } catch (_: Exception) {
    }
}