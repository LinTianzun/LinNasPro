// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制(与 PlayerController.kt 一致)。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import androidx.compose.runtime.mutableIntStateOf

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
import com.linnaspro.app.player.syncLiveVideoEffectsBeforePrepare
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

// 播放器第三批拆分:手势装配、亮度桥接、播放错误面板与外部播放器。
// 全部是 PlayerController 的扩展——状态仍留在控制器里,这里只放"把触摸/手势事件翻译成对播放器的动作"。
// 放根包而非 ui/player:本文件直接使用 host、currentMediaUrl、uiState 等播放内核成员(DataAccessGuard 的分层要求)。

    internal fun PlayerController.seekBy(p: ExoPlayer, delta: Long) {
        val dur = logicalDuration()
        val target = (logicalPosition() + delta).coerceAtLeast(0L)
        seekToLogical(if (dur > 0) target.coerceAtMost(dur) else target)
        updateProgress()
        scheduleHide()
    }

    /** C③:手势控制器只通过回调触碰播放器,识别与换算逻辑在 PlayerGestureController/PlayerGestureMath。 */
    internal fun PlayerController.buildGestureController(): PlayerGestureController =
        PlayerGestureController(
            context = context,
            isLandscape = { isLandscape() },
            videoWidth = { videoW },
            videoHeight = { videoH },
            sensitivity = { settings.sensFactor },
            brightSensitivity = { settings.brightFactor },
            startVolume = { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) },
            maxVolume = { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) },
            setVolume = { nv -> audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nv, 0) },
            startBrightness = { currentBrightness() },
            setBrightness = { nb -> setBrightness(nb) },
            positionMs = { logicalPosition() },
            durationMs = { logicalDuration().coerceAtLeast(1) },
            onSeekCommit = { target -> seekToLogical(target); updateProgress() },
            onHint = { text -> showHint(text) },
            onSingleTap = { if (isLandscape()) toggleControls() else togglePlay() },
            onDoubleTap = { togglePlay() },
            onLongPressStart = { startLongPressSpeed() },
            onLongPressEnd = { endLongPressSpeed() },
            onTouchEnd = { handler.postDelayed({ uiState.hint = null }, 700) },
        )

    /** v1.8.1:长按视频临时加速,松手恢复原倍速。倍率取「长按倍速」档位(默认 2x)。 */
    internal fun PlayerController.startLongPressSpeed() {
        val p = player ?: return
        if (longPressing) return
        longPressing = true
        longPressSpeed = p.playbackParameters.speed
        val boost = settings.longPressFactor
        p.setPlaybackSpeed(boost)
        showHint("%.1fx 倍速播放".format(boost))
    }

    internal fun PlayerController.endLongPressSpeed() {
        if (longPressing) {
            longPressing = false
            player?.setPlaybackSpeed(longPressSpeed)
        }
    }

    internal fun PlayerController.currentBrightness(): Float {
        val lp = activity.window.attributes
        return if (lp.screenBrightness >= 0f) lp.screenBrightness else 0.5f
    }

    internal fun PlayerController.setBrightness(v: Float) {
        val lp = activity.window.attributes
        lp.screenBrightness = v
        activity.window.attributes = lp
    }

    // ---------- 播放错误与外部打开 ----------

    /**
     * 播放失败提示:改用玻璃面板(标题 + 说明 + 「重试 / 用其他播放器打开」),
     * 和倍速/字幕/更多同一套样式;横屏时同样从右侧滑出,不再弹系统 AlertDialog。
     */
    internal fun PlayerController.showPlaybackError(error: PlaybackException) {
        if (activity.isFinishing || activity.isDestroyed) return
        showControls()
        player?.let {
            PlaybackStore.saveAsync(context, playbackKey, logicalPosition(), logicalDuration())
        }
        handler.removeCallbacks(hideControlsRunnable)
        dismissPlayerSheets()
        val message = "${error.errorCodeName}。可重试，或改用其他播放器打开。"
        val labels = listOf("重试", "用其他播放器打开")
        if (isLandscape()) {
            uiState.landSheet.showMessage("播放失败", message, labels) { idx ->
                dismissPlayerSheets()
                if (idx == 0) retryPlayback() else openExternalPlayer()
            }
            openLandSheet()
            return
        }
        // 竖屏:与倍速/字幕同一套底部玻璃弹层
        val navPx = mutableIntStateOf(0)
        val content = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            installHostOwners()
            setContent {
                LinNasTheme {
                    val sheetDrag = rememberSheetDragState { if (moreSheet != null) moreSheet?.dismiss() else sheetPanel?.dismiss() }
                    PlayerMessageSheet(
                        drag = sheetDrag,
                        title = "播放失败",
                        message = message,
                        actions = labels.mapIndexed { idx, label ->
                            label to {
                                dismissPlayerSheets()
                                if (idx == 0) retryPlayback() else openExternalPlayer()
                            }
                        },
                        bottomInsetPx = navPx.value,
                        onClose = { sheetPanel?.dismiss() },
                    )
                }
            }
        }
        content.post { navPx.value = navBottomPx(content) }
        sheetPanel = BottomSheetDialog(activity).apply {
            setContentView(content)
            // 与「更多」同一套做法:去掉默认白色背板,只留内容自带的深色玻璃圆角
            findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
            // 手势统一:下拉交给 Compose 的共享 SheetDrag,关掉 Material 自带拖拽
            behavior.isDraggable = false
            window?.setDimAmount(0.12f)
            setOnDismissListener { sheetPanel = null; if (player?.isPlaying == true) scheduleHide() }
        }
        sheetPanel?.show()
    }

    internal fun PlayerController.retryPlayback() {
        val p = player ?: return
        val url = currentMediaUrl
        if (url.isBlank()) return
        val position = p.currentPosition.coerceAtLeast(0)
        syncLiveVideoEffectsBeforePrepare()
        p.setMediaItem(buildMediaItem(url, currentSubtitleUrl), position)
        p.prepare()
        p.playWhenReady = true
        showControls()
    }

    internal fun PlayerController.openExternalPlayer() {
        if (currentMediaUrl.isBlank()) return
        val uri = android.net.Uri.parse(currentMediaUrl)
        val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase()
        val mime = if (extension in setOf("mp3", "m4a", "aac", "flac", "wav", "ogg")) {
            "audio/*"
        } else {
            "video/*"
        }
        host.openExternal(currentMediaUrl, mime)
    }