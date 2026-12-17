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
        val p = player ?: return
        // 评审 P2:换视频时清掉音轨覆盖,否则上一集选的音轨会串到本集。
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverrides().build()
        playbackKey = vp
        currentSubtitleUrl = sub
        transcodeMode = false
        transcodeBaseMs = 0L
        mediaDurationMs = 0L
        val qProfile = qualityStreamProfileId()
        val wantTranscode = force || forceTranscode || qualityProfileTranscode

        val direct = vp.startsWith("http://") || vp.startsWith("https://") || vp.startsWith("file://")
        // 保险箱条目用 `vault:相对路径` 作键:既能进选集/续播(键里不含会话串),又能解析成直链。
        val vaultKey = vp.startsWith(VAULT_PREFIX)
        var localSeek = startMs.coerceAtLeast(0L)
        currentMediaUrl = if (direct) {
            vp
        } else if (vaultKey) {
            vaultUrlFor(vp)
        } else {
            val ext = vp.substringAfterLast('.', "").lowercase()
            // B5 补漏:这里是 bind() 的主线程路径(onCreate 里同步调用),只能读内存索引。
            // 选了非原画档位必须走带 profile 的在线流,不能用本地缓存的原文件顶替。
            val local = if (ignoreLocal || (qProfile.isNotBlank() && qProfile != "original")) null else OfflineStore.localFileCached(context, vp).also {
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
        p.setMediaItem(buildMediaItem(currentMediaUrl, sub))
        p.prepare()
        if (localSeek > 0) p.seekTo(localSeek)
        p.playWhenReady = autoPlay
        updateProgress()
    }

    /**
     * 播放错误自动兜底:先原地重试一次;本地缓存失败改在线;直连失败改强制转码。
     * 返回 false 表示已无可用兜底,交给界面报错。
     */
internal fun PlayerController.tryPlaybackFallback(): Boolean {
        val vp = playbackKey
        if (vp.isBlank()) return false
        val pos = logicalPosition()
        when (playbackFallbacks) {
            0 -> {
                playbackFallbacks = 1
                toast("播放出错,正在重试…")
                prepareMedia(vp, pos, currentSubtitleUrl)
                return true
            }
            1 -> {
                playbackFallbacks = 2
                if (currentMediaUrl.startsWith("file://")) {
                    toast("本地缓存播放失败,改用在线播放")
                    prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = true)
                    return true
                }
                if (!transcodeMode && vp.startsWith("/")) {
                    forceTranscode = true
                    toast("直连播放失败,切换转码播放")
                    prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = true)
                    return true
                }
            }
        }
        return false
    }

    /** 转码流没有容器时长,异步从 /api/info 取真实时长供进度条使用。 */
internal fun PlayerController.loadMediaDuration(vp: String) {
        host.scope.launch {
            val info = withContext(Dispatchers.IO) { runCatching { client.info(vp) }.getOrNull() }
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
        currentMediaUrl = client.streamUrl(vp, tSec, forceTranscode = forceTranscode, profileId = qualityStreamProfileId())
        p.setMediaItem(buildMediaItem(currentMediaUrl, currentSubtitleUrl))
        p.prepare()
        val local = targetMs - transcodeBaseMs
        if (local > 0) p.seekTo(local)
        p.playWhenReady = wasPlaying
        transcodeReloading = false
        updateProgress()
    }
