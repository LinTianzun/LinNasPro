@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.linnaspro.app

import com.linnaspro.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 保险箱视频转码桥(Android 侧):异步导出临时源 + 进度气泡 + 失败自动重试一次。
 *
 * 从 PlayerProgressTranscode.kt 拆出(第 N 批,行数预算):导出任务的生命周期
 * (建任务 / 轮询 / 取消 / 重试)与进度文案的纯函数集中在这里,PlayerProgressTranscode
 * 只保留媒体装载与兜底决策。
 */

/** 速率格式化:>=1024 自动升 KB/s、MB/s,便于气泡一眼看懂导出速度。 */
internal fun formatVaultSpeed(bps: Long): String {
    if (bps <= 0L) return ""
    val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s")
    var v = bps.toDouble()
    var i = 0
    while (v >= 1024.0 && i < units.lastIndex) {
        v /= 1024.0
        i++
    }
    return if (i == 0) "$bps B/s" else String.format(Locale.US, "%.1f %s", v, units[i])
}

/** 预计剩余时间格式化为 m:ss(超过 1 小时显示 h:mm:ss)。 */
internal fun formatVaultEta(seconds: Int): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

/** 进度副文案的结构化素材:排队位次 / 速率 / 预计剩余,文案拼接交给 UI 层资源。 */
internal data class VaultExportInfo(
    val queuePosition: Int = 0,
    val speed: String = "",
    val eta: String = "",
)

/** 从任务视图提取副文案素材(纯逻辑,不含本地化文案)。 */
internal fun vaultExportInfo(job: VaultTempJob): VaultExportInfo = VaultExportInfo(
    queuePosition = if (job.state == "pending" && job.queuePosition > 0) job.queuePosition else 0,
    speed = formatVaultSpeed(job.speedBps),
    eta = formatVaultEta(job.etaSeconds),
)

/** 气泡副文案:排队位次 / 导出速率 / 预计剩余;无可用信息时返回空串。 */
internal fun vaultExportNote(context: android.content.Context, job: VaultTempJob): String {
    val info = vaultExportInfo(job)
    val parts = mutableListOf<String>()
    if (info.queuePosition > 0) {
        parts += context.getString(R.string.ui_playback_vault_export_queue, info.queuePosition)
    }
    if (info.speed.isNotEmpty()) parts += info.speed
    if (info.eta.isNotEmpty()) {
        parts += context.getString(R.string.ui_playback_vault_export_eta, info.eta)
    }
    return parts.joinToString(" · ")
}

/** 导出失败后是否值得自动再试一次(仅服务端明确 failed;取消/权限错误不重试)。 */
internal fun shouldRetryVaultExport(state: String): Boolean = state == "failed"

/**
 * cancelVaultExportJob 取消在途的保险箱异步导出:清掉本地任务号与进度展示,
 * 并尽力通知服务端停止解密、删除残片明文。切集 / 换片 / 退出 / 销毁时调用。
 */
internal fun PlayerController.cancelVaultExportJob() {
    val id = vaultExportJobId
    vaultExportJobId = ""
    uiState.vaultExportPercent = -1
    uiState.vaultExportNote = ""
    if (id.isBlank()) return
    val vt = VaultSession.token().orEmpty()
    if (vt.isBlank()) return
    host.scope.launch {
        withContext(Dispatchers.IO) { runCatching { client.vaultTempCancel(vt, id) } }
    }
}

/** cancelVaultExport 用户主动取消当前导出(轻触进度气泡):作废轮询并取消服务端任务。 */
internal fun PlayerController.cancelVaultExport() {
    vaultExportGen++
    cancelVaultExportJob()
    toast(host.context.getString(R.string.ui_playback_vault_export_cancelled))
}

private sealed interface VaultExportOutcome {
    data class Done(val url: String) : VaultExportOutcome
    data class Retry(val delayMs: Long = 300L) : VaultExportOutcome
    object GiveUp : VaultExportOutcome
    object Stale : VaultExportOutcome
}

/**
 * startVaultTranscode 保险箱视频的转码桥入口(异步任务 + 进度 + 可取消 + 失败重试一次):
 * 先在 IO 线程 POST /api/vault/temp?async=1 建任务,再轮询 /api/vault/temp/status
 * 把进度写进 uiState.vaultExportPercent(浮层气泡可轻触取消),完成拿到一次性临时源
 * (/api/temp?sid=...)后交给 /api/stream?vpath=<临时源>&force=1 走普通转码流水线。
 * 服务端任务明确失败(或轮询连续超时)时自动重试一次;取消 / 权限错误 / 未解锁不重试,
 * 最终失败退回保险箱直链,保留原错误提示。
 *
 * 切集 / 换片 / 退出时通过 vaultExportGen + vaultExportJobId 作废本地轮询并通知服务端取消。
 */
internal fun PlayerController.startVaultTranscode(
    vp: String,
    startMs: Long,
    sub: String?,
    autoPlay: Boolean = true,
) {
    vaultExportGen++
    val gen = vaultExportGen
    cancelVaultExportJob()
    vaultTempVPath = ""
    transcodeMode = false
    transcodeBaseMs = 0L
    mediaDurationMs = 0L
    playbackKey = vp
    currentMediaUrl = ""
    uiState.vaultExportPercent = 0
    uiState.vaultExportNote = ""
    val vt = VaultSession.token().orEmpty()
    // 首条提示告诉用户为什么还没起播;后续百分比由中央气泡实时更新。
    toast(host.context.getString(R.string.ui_playback_vault_preparing))
    host.scope.launch {
        val rel = vp.removePrefix(VAULT_PREFIX)
        var temp = ""
        if (vt.isNotBlank()) {
            var attempt = 0
            while (attempt < 2 && temp.isBlank()) {
                if (gen != vaultExportGen || playbackKey != vp) {
                    if (vaultExportJobId.isNotBlank()) cancelVaultExportJob()
                    return@launch
                }
                val outcome = try {
                    awaitVaultExportAttempt(vp, vt, rel, gen)
                } catch (_: Exception) {
                    VaultExportOutcome.GiveUp
                }
                when (outcome) {
                    is VaultExportOutcome.Done -> temp = outcome.url
                    is VaultExportOutcome.Stale -> return@launch
                    is VaultExportOutcome.Retry -> {
                        attempt++
                        if (attempt < 2) {
                            vaultExportJobId = ""
                            uiState.vaultExportPercent = 0
                            uiState.vaultExportNote = ""
                            delay(outcome.delayMs)
                        } else {
                            break
                        }
                    }
                    VaultExportOutcome.GiveUp -> break
                }
            }
        }
        if (gen != vaultExportGen || playbackKey != vp) {
            if (vaultExportJobId.isNotBlank()) cancelVaultExportJob()
            return@launch
        }
        vaultExportJobId = ""
        uiState.vaultExportPercent = -1
        uiState.vaultExportNote = ""
        if (temp.isNotBlank()) {
            prepareVaultTranscode(vp, temp, startMs, sub, autoPlay)
        } else {
            // 导出不可用 / 被取消:退回保险箱直链,保留原有错误提示。
            prepareMediaEx(vaultUrlFor(vp), startMs, sub, ignoreLocal = true, autoPlay = autoPlay, preserveKey = vp)
        }
    }
}

private suspend fun PlayerController.awaitVaultExportAttempt(
    vp: String,
    vt: String,
    rel: String,
    gen: Int,
): VaultExportOutcome {
    val started = withContext(Dispatchers.IO) { client.vaultTempStart(vt, rel) }
    if (gen != vaultExportGen || playbackKey != vp) {
        if (started.id.isNotBlank()) cancelRemoteVaultExport(vt, started.id)
        return VaultExportOutcome.Stale
    }
    if (started.isDone) {
        return if (started.url.isNotBlank()) VaultExportOutcome.Done(started.url) else VaultExportOutcome.GiveUp
    }
    if (shouldRetryVaultExport(started.state)) {
        uiState.vaultExportPercent = 0
        uiState.vaultExportNote = ""
        return VaultExportOutcome.Retry()
    }
    if (!started.isActive || started.id.isBlank()) {
        return VaultExportOutcome.GiveUp
    }
    val jobId = started.id
    vaultExportJobId = jobId
    uiState.vaultExportPercent = started.percent
    uiState.vaultExportNote = vaultExportNote(host.context, started)
    var pollFailures = 0
    while (true) {
        if (gen != vaultExportGen || playbackKey != vp) {
            cancelRemoteVaultExport(vt, jobId)
            return VaultExportOutcome.Stale
        }
        delay(500L)
        val st = withContext(Dispatchers.IO) {
            runCatching { client.vaultTempStatus(vt, jobId) }.getOrNull()
        }
        if (gen != vaultExportGen || playbackKey != vp) {
            cancelRemoteVaultExport(vt, jobId)
            return VaultExportOutcome.Stale
        }
        if (st == null) {
            // 偶发抖动重试;连续 6 次(约 3 秒)查不到进度则按失败处理(自动再试一次)。
            pollFailures++
            if (pollFailures >= 6) {
                vaultExportJobId = ""
                uiState.vaultExportPercent = -1
                uiState.vaultExportNote = ""
                return VaultExportOutcome.Retry()
            }
            continue
        }
        pollFailures = 0
        if (st.isDone) {
            vaultExportJobId = ""
            return if (st.url.isNotBlank()) VaultExportOutcome.Done(st.url) else VaultExportOutcome.GiveUp
        }
        if (shouldRetryVaultExport(st.state)) {
            vaultExportJobId = ""
            uiState.vaultExportPercent = -1
            uiState.vaultExportNote = ""
            return VaultExportOutcome.Retry()
        }
        if (st.isFailed) {
            vaultExportJobId = ""
            return VaultExportOutcome.GiveUp
        }
        uiState.vaultExportPercent = st.percent
        uiState.vaultExportNote = vaultExportNote(host.context, st)
    }
}

/** 在 IO 线程通知服务端取消任务;若仍是当前跟踪的任务号则一并清掉。 */
private suspend fun PlayerController.cancelRemoteVaultExport(vt: String, jobId: String) {
    if (jobId.isBlank()) return
    if (vaultExportJobId == jobId) {
        vaultExportJobId = ""
        uiState.vaultExportPercent = -1
        uiState.vaultExportNote = ""
    }
    withContext(Dispatchers.IO) { runCatching { client.vaultTempCancel(vt, jobId) } }
}