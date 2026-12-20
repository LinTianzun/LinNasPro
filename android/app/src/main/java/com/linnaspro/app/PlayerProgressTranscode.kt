// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制(与 PlayerController.kt 一致)。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.player.BackgroundPlaybackControls
import com.linnaspro.app.player.DetachedPlayer
import com.linnaspro.app.player.PlaybackService
import com.linnaspro.app.player.applyQualitySelection
import com.linnaspro.app.player.qualityStreamProfileId
import com.linnaspro.app.ui.player.EPISODE_ORDER_ASC
import com.linnaspro.app.ui.player.GESTURE_SENS_FACTORS
import com.linnaspro.app.ui.player.GESTURE_SENS_OPTIONS
import com.linnaspro.app.ui.player.LocalPlayerPalette
import com.linnaspro.app.ui.player.PlayerActions
import com.linnaspro.app.ui.player.PlayerBottomBar
import com.linnaspro.app.ui.player.PlayerContentPane
import com.linnaspro.app.ui.player.PlayerDetailState
import com.linnaspro.app.ui.player.PlayerEpisodeList
import com.linnaspro.app.ui.player.PlayerEpisodesSheet
import com.linnaspro.app.ui.player.PlayerGestureController
import com.linnaspro.app.ui.player.PlayerLandEpisodes
import com.linnaspro.app.ui.player.PlayerLandSheet
import com.linnaspro.app.ui.player.PlayerMessageSheet
import com.linnaspro.app.ui.player.PlayerMoreAction
import com.linnaspro.app.ui.player.PlayerMoreSheet
import com.linnaspro.app.ui.player.PlayerOptionSheet
import com.linnaspro.app.ui.player.PlayerRoot
import com.linnaspro.app.ui.player.PlayerSettingsSheet
import com.linnaspro.app.ui.player.PlayerSettingsStore
import com.linnaspro.app.ui.player.PlayerSleepTimer
import com.linnaspro.app.ui.player.PlayerTopBar
import com.linnaspro.app.ui.player.PlayerUiState
import com.linnaspro.app.ui.player.SEEK_STEP_SECONDS
import com.linnaspro.app.ui.player.SUBTITLE_SCALE_FRACTIONS
import com.linnaspro.app.ui.player.SUBTITLE_SCALE_OPTIONS
import com.linnaspro.app.ui.player.brightnessTarget
import com.linnaspro.app.ui.player.clampSettingIndex
import com.linnaspro.app.ui.player.formatClock
import com.linnaspro.app.ui.player.gestureModeFor
import com.linnaspro.app.ui.player.nextCycleSpeed
import com.linnaspro.app.ui.player.nextEpisodeOrder
import com.linnaspro.app.ui.player.playerTitle
import com.linnaspro.app.ui.player.portraitVerticalIgnored
import com.linnaspro.app.ui.player.rememberPlayerPalette
import com.linnaspro.app.ui.player.seekHintFor
import com.linnaspro.app.ui.player.seekTargetFor
import com.linnaspro.app.ui.player.sleepCustomLabel
import com.linnaspro.app.ui.player.sleepSegmentIndex
import com.linnaspro.app.ui.player.speedLabel
import com.linnaspro.app.ui.player.volumeTarget
import com.linnaspro.app.ui.sheet.rememberSheetDragState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 播放进度、转码与媒体准备（从 PlayerController.kt 拆出，第 2 批）。
 */
    /** 把进度同步到服务端（跨设备续播）；仅同步虚拟路径，离线/本地播放跳过。 */
internal fun PlayerController.saveProgressToServer(position: Long, duration: Long, force: Boolean = false) {
        val vp = playbackKey
        if (!vp.startsWith("/") || duration <= 0) return
        val now = System.currentTimeMillis()
        if (!force && now - lastServerSave < 15_000) return
        lastServerSave = now
        host.scope.launch {
            withContext(Dispatchers.IO) { runCatching { client.putPlayback(vp, position, duration) } }
        }
    }

    /** 逻辑播放位置:转码流要加上服务端起转点。 */
internal fun PlayerController.logicalPosition(): Long {
        val p = player ?: return 0L
        return (if (transcodeMode) transcodeBaseMs else 0L) + p.currentPosition.coerceAtLeast(0L)
    }

internal fun PlayerController.logicalDuration(): Long {
        val p = player ?: return 0L
        return if (transcodeMode && mediaDurationMs > 0) mediaDurationMs else p.duration.coerceAtLeast(0L)
    }

    /**
     * 统一装载媒体。转码格式把续播/跳转起点拼进 ?t=,让服务端从该处起转,
     * 客户端再按 transcodeBaseMs 把内部位置映射回完整时间轴。
     */
    /** 选集缩略图:保险箱条目走服务端保险箱缩略图接口,其余走普通缩略图。 */
internal fun PlayerController.thumbUrlFor(vp: String): String {
        if (!vp.startsWith(VAULT_PREFIX)) return client.thumbUrl(vp, 240)
        val vt = VaultSession.token()
        return if (vt.isNullOrBlank()) "" else client.vaultThumbUrl(vt, vp.removePrefix(VAULT_PREFIX), 240)
    }

    /** 保险箱条目的播放直链(键为 `vault:相对路径`)。 */
internal fun PlayerController.vaultUrlFor(vp: String): String =
        client.vaultRawUrl(VaultSession.token().orEmpty(), vp.removePrefix(VAULT_PREFIX))

internal fun PlayerController.prepareMedia(
        vp: String,
        startMs: Long,
        sub: String?,
        ignoreLocal: Boolean = false,
        force: Boolean = false,
        autoPlay: Boolean = true,
    ) {
        prepareMediaEx(vp, startMs, sub, ignoreLocal, force, autoPlay)
    }

/** prepareMediaEx 与 prepareMedia 相同,另给两个兜底专用参数:
 *  - preserveKey:播放键(选集高亮 / 续播记忆 / 缩略图)保留原键,而媒体 URL 用 vp;
 *  - keepTranscodeSession:vp 已是按转码处理的地址(保险箱导出的 /api/stream?force=1)。
 */
internal fun PlayerController.prepareMediaEx(
        vp: String,
        startMs: Long,
        sub: String?,
        ignoreLocal: Boolean = false,
        force: Boolean = false,
        autoPlay: Boolean = true,
        preserveKey: String = "",
        keepTranscodeSession: Boolean = false,
    ) {
        val p = player ?: return
        // 评审 P2:换视频时清掉音轨覆盖,否则上一集选的音轨会串到本集。
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverrides().build()
        // 换片即作废还在路上的保险箱导出结果,避免旧临时源串到新视频上;
        // 同时通知服务端取消在途导出任务,不让它在后台白解密占临时区。
        vaultExportGen++
        cancelVaultExportJob()
        vaultTempVPath = ""
        playbackKey = vp
        currentSubtitleUrl = sub
        transcodeMode = false
        transcodeBaseMs = 0L
        mediaDurationMs = 0L
        val qProfile = qualityStreamProfileId()
        val wantTranscode = force || forceTranscode || qualityProfileTranscode

        // 保险箱视频:先走 /api/vault/raw 直链(按块解密 + Range,不落明文,秒开)。
        // 2.4.103 曾对所有保险箱视频一律先整文件解密导出临时源再转码:一个 5GB 的文件
        // 光导出就要 5 分钟,期间界面空白/超时,可直链播放的 H.264/MP4 也白白等满。
        // 现在直链失败(onPlayerError)才在 tryPlaybackFallback 里导出临时源转码,
        // 兼容 HEVC/MKV/AVI 等 ExoPlayer 解不了的容器。

        val direct = vp.startsWith("http://") || vp.startsWith("https://") || vp.startsWith("file://")
        // 保险箱条目用 `vault:相对路径` 作键:既能进选集/续播(键里不含会话串),又能解析成直链。
        val vaultKey = vp.startsWith(VAULT_PREFIX)
        // 保险箱导出的临时地址(/api/temp?sid=...)是一次性 URL:playbackKey 保留 `vault:` 键,
        // 这样选集高亮、续播记忆、缩略图都不依赖临时地址,而转码仍走普通文件那条流水线。
        if (keepTranscodeSession && direct && !vaultKey) {
            transcodeMode = true
            transcodeBaseMs = 0L
        }
        var localSeek = startMs.coerceAtLeast(0L)
        currentMediaUrl = if (direct) {
            vp
        } else if (vaultKey) {
            vaultUrlFor(vp)
        } else {
            val ext = vp.substringAfterLast('.', "").lowercase()
            // B5 补漏:这里是 bind() 的主线程路径(onCreate 里同步调用),只能读内存索引。
            // 选了非原画档位必须走带 profile 的在线流,不能用本地缓存的原文件顶替。
                // 保险箱条目没有离线本地缓存(缓存按普通虚拟路径落盘),不要去查。
            val local = if (ignoreLocal || vaultKey || (qProfile.isNotBlank() && qProfile != "original")) null else OfflineStore.localFileCached(context, vp).also {
                if (it != null) OfflineStore.touchAsync(context, vp)
            }
            when {
                local != null -> "file://" + local.absolutePath
                ext in PlayerController.TRANS_CODE || wantTranscode -> {
                    transcodeMode = true
                    val tSec = if (startMs > 1000) startMs / 1000 else 0L
                    transcodeBaseMs = tSec * 1000
                    localSeek = startMs - transcodeBaseMs
                    loadMediaDuration(vp)
                    client.streamUrl(vp, tSec, forceTranscode = wantTranscode, profileId = qProfile)
                }
                else -> if (qProfile.isNotBlank()) client.streamUrl(vp, profileId = qProfile) else client.rawUrl(vp)
            }
        }
        if (preserveKey.isNotBlank()) {
            playbackKey = preserveKey
        }
        if (keepTranscodeSession && direct && !vaultKey) {
            transcodeBaseMs = 0L
            localSeek = startMs.coerceAtLeast(0L)
            loadMediaDuration(preserveKey.ifBlank { vp })
        }
        p.setMediaItem(buildMediaItem(currentMediaUrl, sub))
        p.prepare()
        if (localSeek > 0) p.seekTo(localSeek)
        p.playWhenReady = autoPlay
        updateProgress()
    }

    /**
     * 播放错误自动兜底:先原地重试一次;本地缓存失败改在线;直连失败改强制转码;
     * 保险箱走异步导出临时源后强制转码。
     * 返回 false 表示已无可用兜底,交给界面报错。
     */
internal fun PlayerController.tryPlaybackFallback(): Boolean {
        val vp = playbackKey
        if (vp.isBlank()) return false
        val pos = logicalPosition()
        when (playbackFallbacks) {
            0 -> {
                playbackFallbacks = 1
                toast(host.context.getString(R.string.ui_playback_error_retrying))
                if (isVaultVpath(vp) && transcodeMode && vaultTempVPath.isNotBlank()) {
                    // 保险箱转码会话失败:用同一临时源从当前位置重新起转,不重复导出。
                    reloadTranscode(pos)
                } else {
                    prepareMedia(vp, pos, currentSubtitleUrl)
                }
                return true
            }
            1 -> {
                playbackFallbacks = 2
                if (isVaultVpath(vp) && !isVaultAudioKey(vp)) {
                    // 保险箱:后台导出临时源后走 /api/stream?force=1 转码;已有临时源则直接重来。
                    if (vaultTempVPath.isNotBlank()) {
                        prepareVaultTranscode(vp, vaultTempVPath, pos, currentSubtitleUrl)
                    } else {
                        startVaultTranscode(vp, pos, currentSubtitleUrl)
                    }
                    return true
                }
                if (currentMediaUrl.startsWith("file://")) {
                    toast(host.context.getString(R.string.ui_playback_local_cache_failed_online))
                    prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = true)
                    return true
                }
                if (!transcodeMode && vp.startsWith("/")) {
                    forceTranscode = true
                    prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = true)
                    return true
                }
                // 画质档位(清晰度/超分/烧录)的转码流失败:自动降档回原画再播一次,
                // 不把用户卡在「播放失败」上;不改写已保存偏好,下一集/下次仍按原设置。
                if (transcodeMode && vp.startsWith("/") && qualityProfileTranscode && qualityProfileId != "original") {
                    playbackFallbacks = 3
                    val wasPlaying = player?.playWhenReady ?: true
                    forceTranscode = false
                    applyQualitySelection("original", uiState.qualityProfiles)
                    toast(host.context.getString(R.string.ui_playback_downgraded_original))
                    prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = true, autoPlay = wasPlaying)
                    return true
                }
            }
        }
        return false
    }

    /** 转码流没有容器时长,异步从 /api/info 取真实时长供进度条使用。保险箱用临时源查询。 */
internal fun PlayerController.loadMediaDuration(vp: String) {
        host.scope.launch {
            val infoVp = if (isVaultVpath(vp)) vaultTempVPath else vp
            if (infoVp.isBlank()) return@launch
            val info = withContext(Dispatchers.IO) { runCatching { client.info(infoVp) }.getOrNull() }
            if (playbackKey != vp || transcodeReloading) return@launch
            val ms = ((info?.duration ?: 0.0) * 1000).toLong()
            if (ms > 0) {
                mediaDurationMs = ms
                updateProgress()
            }
        }
    }

    /** 按逻辑时间跳转;转码流超出已缓冲范围时带 ?t= 重新起转。 */
internal fun PlayerController.seekToLogical(targetMs: Long) {
        val p = player ?: return
        val total = logicalDuration()
        val target = if (total > 0) targetMs.coerceIn(0L, total) else targetMs.coerceAtLeast(0L)
        if (!transcodeMode) {
            p.seekTo(target)
            return
        }
        val local = target - transcodeBaseMs
        if (local >= 0 && local <= p.bufferedPosition) {
            p.seekTo(local)
            return
        }
        reloadTranscode(target)
    }

internal fun PlayerController.reloadTranscode(targetMs: Long) {
        if (transcodeReloading) return
        val p = player ?: return
        val vp = playbackKey
        if (vp.isBlank()) return
        transcodeReloading = true
        val wasPlaying = p.isPlaying
        val tSec = targetMs / 1000
        transcodeBaseMs = tSec * 1000
        val vaultSession = isVaultVpath(vp)
        // 保险箱转码会话的源是临时地址(/api/temp?sid=...),不能拿 vault: 键去拼 /api/stream
        // (服务端 Resolve 会 400 存储库不存在,此前拖进度条/重试就会报播放失败)。
        val srcVp = if (vaultSession && vaultTempVPath.isNotBlank()) vaultTempVPath else vp
        val profile = if (vaultSession) "" else qualityStreamProfileId()
        currentMediaUrl = client.streamUrl(srcVp, tSec, forceTranscode = forceTranscode || vaultSession, profileId = profile)
        p.setMediaItem(buildMediaItem(currentMediaUrl, currentSubtitleUrl))
        p.prepare()
        val local = targetMs - transcodeBaseMs
        if (local > 0) p.seekTo(local)
        p.playWhenReady = wasPlaying
        transcodeReloading = false
        updateProgress()
    }

/** 保险箱音频等原生容器直接走直链,不进转码桥。 */
internal fun isVaultAudioKey(vp: String): Boolean =
    vp.substringAfterLast('.', "").lowercase() in setOf(
        "mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "wma",
    )

/**
 * cancelVaultExportJob 取消在途的保险箱异步导出:清掉本地任务号与进度展示,
 * 并尽力通知服务端停止解密、删除残片明文。切集 / 换片 / 退出 / 销毁时调用。
 */
internal fun PlayerController.cancelVaultExportJob() {
    val id = vaultExportJobId
    vaultExportJobId = ""
    uiState.vaultExportPercent = -1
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

/**
 * startVaultTranscode 保险箱视频的转码桥入口(异步任务 + 进度 + 可取消):
 * 先在 IO 线程 POST /api/vault/temp?async=1 建任务,再轮询 /api/vault/temp/status
 * 把进度写进 uiState.vaultExportPercent(浮层气泡可轻触取消),完成拿到一次性临时源
 * (/api/temp?sid=...)后交给 /api/stream?vpath=<临时源>&force=1 走普通转码流水线。
 * 失败(未解锁 / 会话过期 / 501 / 413 / 网络错误 / 被取消)退回保险箱直链,保留原错误提示。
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
    val vt = VaultSession.token().orEmpty()
    // 首条提示告诉用户为什么还没起播;后续百分比由中央气泡实时更新。
    toast(host.context.getString(R.string.ui_playback_vault_preparing))
    host.scope.launch {
        val rel = vp.removePrefix(VAULT_PREFIX)
        var temp = ""
        if (vt.isNotBlank()) {
            try {
                val started = withContext(Dispatchers.IO) { client.vaultTempStart(vt, rel) }
                if (started.isDone) {
                    temp = started.url
                } else if (started.isActive && started.id.isNotBlank()) {
                    val jobId = started.id
                    vaultExportJobId = jobId
                    uiState.vaultExportPercent = started.percent
                    var pollFailures = 0
                    while (true) {
                        if (gen != vaultExportGen || playbackKey != vp) {
                            cancelRemoteVaultExport(vt, jobId)
                            return@launch
                        }
                        delay(500L)
                        val st = withContext(Dispatchers.IO) {
                            runCatching { client.vaultTempStatus(vt, jobId) }.getOrNull()
                        }
                        if (gen != vaultExportGen || playbackKey != vp) {
                            cancelRemoteVaultExport(vt, jobId)
                            return@launch
                        }
                        if (st == null) {
                            // 偶发抖动重试;连续 6 次(约 3 秒)查不到进度就放弃兜底。
                            pollFailures++
                            if (pollFailures >= 6) break
                            continue
                        }
                        pollFailures = 0
                        if (st.isDone) {
                            temp = st.url
                            break
                        }
                        if (st.isFailed) break
                        uiState.vaultExportPercent = st.percent
                    }
                }
            } catch (_: Exception) {
                temp = ""
            }
        }
        if (gen != vaultExportGen || playbackKey != vp) {
            if (vaultExportJobId.isNotBlank()) cancelVaultExportJob()
            return@launch
        }
        vaultExportJobId = ""
        uiState.vaultExportPercent = -1
        if (temp.isNotBlank()) {
            prepareVaultTranscode(vp, temp, startMs, sub, autoPlay)
        } else {
            // 导出不可用 / 被取消:退回保险箱直链,保留原有错误提示。
            prepareMediaEx(vaultUrlFor(vp), startMs, sub, ignoreLocal = true, autoPlay = autoPlay, preserveKey = vp)
        }
    }
}

/** 在 IO 线程通知服务端取消任务;若仍是当前跟踪的任务号则一并清掉。 */
private suspend fun PlayerController.cancelRemoteVaultExport(vt: String, jobId: String) {
    if (jobId.isBlank()) return
    if (vaultExportJobId == jobId) {
        vaultExportJobId = ""
        uiState.vaultExportPercent = -1
    }
    withContext(Dispatchers.IO) { runCatching { client.vaultTempCancel(vt, jobId) } }
}

/** prepareVaultTranscode 用已导出的临时源装载保险箱转码会话(调用方须在主线程)。 */
internal fun PlayerController.prepareVaultTranscode(
    vp: String,
    temp: String,
    startMs: Long,
    sub: String?,
    autoPlay: Boolean = true,
) {
    val p = player ?: return
    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverrides().build()
    vaultTempVPath = temp
    playbackKey = vp
    currentSubtitleUrl = sub
    transcodeMode = true
    transcodeBaseMs = 0L
    mediaDurationMs = 0L
    currentMediaUrl = client.streamUrl(temp, forceTranscode = true)
    loadMediaDuration(vp)
    p.setMediaItem(buildMediaItem(currentMediaUrl, sub))
    p.prepare()
    if (startMs > 0) p.seekTo(startMs)
    p.playWhenReady = autoPlay
    updateProgress()
}
