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
        // 换片即作废还在路上的保险箱导出结果,避免旧临时源串到新视频上。
        vaultExportGen++
        vaultTempVPath = ""
        playbackKey = vp
        currentSubtitleUrl = sub
        transcodeMode = false
        transcodeBaseMs = 0L
        mediaDurationMs = 0L
        val qProfile = qualityStreamProfileId()
        val wantTranscode = force || forceTranscode || qualityProfileTranscode

        // 保险箱视频:直链 /api/vault/raw 只发解密原生字节,HEVC/MKV/AVI 等容器 ExoPlayer
        // 解不了,必须先在后台线程导出一次性临时源,再交给 /api/stream?force=1 走转码。
        // 导出是网络 + 解密落盘,此前在 bind() 主线程同步调用抛 NetworkOnMainThreadException
        // 被吞成空串 → 转码桥从未生效 → 非原生容器全部「播放失败」。现在改为异步,
        // 成功走转码会话,失败(未解锁/过期/413/501)才退回保险箱直链。
        // 保险箱音频(native 容器)不需要转码桥,直接走直链。
        if (!ignoreLocal && isVaultVpath(vp) && !isVaultAudioKey(vp)) {
            startVaultTranscode(vp, startMs, sub, autoPlay)
            return
        }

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
 * startVaultTranscode 保险箱视频的转码桥入口(异步):
 * 在 IO 线程调 /api/vault/temp 把加密文件导出为一次性临时源(/api/temp?sid=...),
 * 成功则交给 /api/stream?vpath=<临时源>&force=1 走与普通文件相同的转码流水线;
 * 失败(未解锁 / 会话过期 / 服务端未启用 501 / 文件过大 413 / 网络错误)退回保险箱直链。
 *
 * 注意:必须异步。此前在 bind() 主线程同步导出会被 NetworkOnMainThreadException 直接打回,
 * 异常又被吞成空串,等于保险箱转码桥从未生效。
 */
internal fun PlayerController.startVaultTranscode(
    vp: String,
    startMs: Long,
    sub: String?,
    autoPlay: Boolean = true,
) {
    val gen = ++vaultExportGen
    vaultTempVPath = ""
    transcodeMode = false
    transcodeBaseMs = 0L
    mediaDurationMs = 0L
    playbackKey = vp
    currentMediaUrl = ""
    val vt = VaultSession.token().orEmpty()
    host.scope.launch {
        val temp = withContext(Dispatchers.IO) {
            if (vt.isBlank()) "" else client.vaultTempUrl(vt, vp.removePrefix(VAULT_PREFIX))
        }
        if (gen != vaultExportGen || playbackKey != vp) return@launch
        if (temp.isNotBlank()) {
            prepareVaultTranscode(vp, temp, startMs, sub, autoPlay)
        } else {
            // 导出不可用:退回保险箱直链,保留原有错误提示。
            prepareMediaEx(vaultUrlFor(vp), startMs, sub, ignoreLocal = true, autoPlay = autoPlay, preserveKey = vp)
        }
    }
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
