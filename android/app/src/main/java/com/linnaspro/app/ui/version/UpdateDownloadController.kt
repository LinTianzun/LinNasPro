package com.linnaspro.app.ui.version

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import com.linnaspro.app.R
import com.linnaspro.app.SpeedMeter
import com.linnaspro.app.ui.errtext.ErrorText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File

/**
 * 检查更新页的下载控制器：暂停 / 继续（断点续传）/ 取消，以及下载完成后的回调。
 * 把协程、OkHttp Call 与 Compose 状态收在一处，VersionCheckActivity 只负责挂载与安装。
 */
internal class UpdateDownloadController(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val http: OkHttpClient,
    private val ui: VersionUiState,
    private val updateDir: () -> File,
    private val token: () -> String,
    private val localName: () -> String,
    private val localCode: () -> Long,
    private val onDownloaded: (File, ServerVer) -> Unit,
) {
    private var call: Call? = null
    private var paused = false
    private var canceled = false
    private var activeVer: ServerVer? = null
    private val main = Handler(Looper.getMainLooper())

    fun start(ver: ServerVer) {
        if (ui.phase == VersionPhase.DOWNLOADING) return
        activeVer = ver
        paused = false
        canceled = false
        val part = partFileFor(updateApkFile(updateDir(), ver))
        val resuming = part.isFile && part.length() > 0
        ui.phase = VersionPhase.DOWNLOADING
        ui.progress = null
        ui.errorLine = ""
        ui.statusLine = ctx.getString(if (resuming) R.string.vc_resuming_download else R.string.vc_prepare_download)
        scope.launch {
            val speed = SpeedMeter()
            try {
                val file = withContext(Dispatchers.IO) {
                    downloadApkResumable(
                        ctx, http, ver, updateDir(), token(), speed,
                        onCall = { call = it },
                        onProgress = { p, _, resumed ->
                            val speedText = SpeedMeter.format(speed.latest())
                            val text = when {
                                resumed && p == 0 -> ctx.getString(R.string.vc_resuming_download)
                                p > 0 -> ctx.getString(R.string.vc_downloaded_pct, p, speedText)
                                else -> ctx.getString(R.string.vc_downloaded, speedText)
                            }
                            main.post {
                                if (ui.phase == VersionPhase.DOWNLOADING) {
                                    ui.progress = if (p > 0) p / 100f else null
                                    ui.statusLine = text
                                }
                            }
                        },
                    )
                }
                call = null
                ui.statusLine = ctx.getString(R.string.vc_download_done, file.name, file.length() / 1024 / 1024)
                onDownloaded(file, ver)
            } catch (e: DownloadCancelledException) {
                call = null
                when {
                    canceled -> afterCancel()
                    paused -> afterPause()
                }
            } catch (e: Exception) {
                call = null
                if (canceled) return@launch
                val msg = ctx.getString(R.string.vc_download_failed, ErrorText.friendlyText(ctx, e, R.string.vc_unknown))
                ui.statusLine = msg
                ui.errorLine = msg
                ui.phase = VersionPhase.ERROR
            }
        }
    }

    fun pause() {
        if (ui.phase != VersionPhase.DOWNLOADING) return
        paused = true
        ui.phase = VersionPhase.PAUSED
        ui.statusLine = pausedBytesText()
        call?.cancel()
    }

    fun resume() {
        val ver = activeVer ?: return
        if (ui.phase != VersionPhase.PAUSED) return
        start(ver)
    }

    fun cancel() {
        if (ui.phase != VersionPhase.DOWNLOADING && ui.phase != VersionPhase.PAUSED) return
        canceled = true
        paused = false
        val c = call
        if (c != null) {
            c.cancel()
        } else {
            // 已暂停（无在飞请求）：直接清理分片并回到可下载状态。
            activeVer?.let { cleanParts(it) }
            afterCancel()
        }
    }

    private fun afterPause() {
        ui.statusLine = pausedBytesText()
        ui.phase = VersionPhase.PAUSED
    }

    private fun afterCancel() {
        activeVer?.let { cleanParts(it) }
        ui.progress = null
        ui.statusLine = ctx.getString(R.string.vc_download_canceled)
        val newer = ui.remote?.let { isRemoteNewer(localName(), localCode(), it) } == true
        ui.phase = if (newer) VersionPhase.AVAILABLE else VersionPhase.IDLE
    }

    private fun pausedBytesText(): String {
        val bytes = activeVer?.let { partFileFor(updateApkFile(updateDir(), it)).length() } ?: 0L
        return ctx.getString(R.string.vc_paused_bytes, Formatter.formatShortFileSize(ctx, bytes))
    }

    fun cleanParts(ver: ServerVer) {
        runCatching { partFileFor(updateApkFile(updateDir(), ver)).delete() }
    }

    /** 页面销毁：中止在飞请求（保留 `.part`，下次进入仍可续传）。 */
    fun detach() {
        call?.cancel()
    }
}