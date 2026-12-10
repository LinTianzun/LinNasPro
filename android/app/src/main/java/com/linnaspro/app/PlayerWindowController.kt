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
import androidx.media3.datasource.DefaultHttpDataSource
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
 * 全屏 / 旋转 / 画面比例 / 画中画（从 PlayerController.kt 拆出，第 2 批）。
 */
    /** 画中画(评审 P2):按 Home 离开时自动进小窗,而不是把播放丢到后台。 */
internal fun PlayerController.onUserLeaveHintEnterPip() {
        if (!host.supportsPip() || host.isInPipMode()) return
        val p = player ?: return
        if (!p.isPlaying) return
        enterPictureInPictureIfPossible()
    }

    /** 进入横屏全屏(B 站式):切横屏、隐藏系统栏、显示控制层。 */
internal fun PlayerController.enterFullscreen() {
        locked = true
        host.requestOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        showHint("横屏播放")
    }

    /** 退出横屏回竖屏详情页。 */
internal fun PlayerController.exitFullscreen() {
        locked = false
        host.requestOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
    }

    /** 锁定/恢复横屏(沿用 v1.5 的旋转锁定能力)。 */
internal fun PlayerController.toggleRotationLock() {
        locked = !locked
        host.requestOrientation(if (locked) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        })
        showHint(if (locked) "已锁定横屏" else "已恢复自动旋转")
    }

internal fun PlayerController.cycleResize() {
        resizeIdx = (resizeIdx + 1) % resizeModes.size
        view.resizeMode = resizeModes[resizeIdx]
        val label = when (resizeIdx) { 0 -> "适应"; 1 -> "裁剪"; else -> "拉伸" }
        uiState.aspect = label
        showHint("画面:$label")
    }

    /** 恢复更多面板的开关/分段与竖屏「简介」折叠状态(linnas_ui)。 */
internal fun PlayerController.restoreUiPrefs() {
        // 自动连播:新键 player_autoplay_next;旧键 player_autonext 只在首次升级时兼容读取
        autoNext = if (uiPrefs.contains(PlayerController.PREF_AUTOPLAY_NEXT)) {
            uiPrefs.getBoolean(PlayerController.PREF_AUTOPLAY_NEXT, true)
        } else {
            uiPrefs.getBoolean(PlayerController.PREF_AUTOPLAY_NEXT_LEGACY, true)
        }
        // 选集顺序:正序 / 倒序(默认正序),只影响展示
        uiState.episodeOrder = uiPrefs.getString("player_episode_order", EPISODE_ORDER_ASC)
            ?: EPISODE_ORDER_ASC
        loopMode = uiPrefs.getString("player_loop", "none") ?: "none"
        applyMirror(uiPrefs.getBoolean("player_mirror", false))
        // 后台播放:新键 player_background;旧键 player_bg_audio 兼容读取后由 applyBackgroundAudio 迁到新键
        applyBackgroundAudio(
            if (uiPrefs.contains(PlayerController.PREF_BACKGROUND)) {
                uiPrefs.getBoolean(PlayerController.PREF_BACKGROUND, false)
            } else {
                uiPrefs.getBoolean(PlayerController.PREF_BACKGROUND_LEGACY, false)
            },
        )
        // 播放设置:步长 / 灵敏度 / 字幕字号 / 字幕背景(默认 10 秒 / 中 / 中 / 半透明)
        settings.load()
        uiState.seekStepSec = settings.seekStepSec
        uiState.gestureSens = settings.gestureSens
        uiState.brightSens = settings.brightSens
        uiState.longPressIdx = settings.longPressIdx
        uiState.subtitleScale = settings.subtitleScale
        uiState.subtitleBg = settings.subtitleBg
        applySubtitleStyle()
        // 倍速:恢复上次选择(顶栏 chip 与面板共用 player_speed)
        restoreSpeed()
        // 定时关闭:恢复上次选择并继续计时(状态真实生效)
        sleep.restore(uiPrefs.getInt("player_sleep", 0))
        // 竖屏简介默认收起(B 站默认折叠),用户展开后记住
        applyDetailCollapsed(uiPrefs.getBoolean("player_detail_collapsed", true), false)
        syncMoreState()
    }

    /** 镜像翻转:只翻 PlayerView 画面本身(scaleX = -1),字幕层以外的 UI 不动。 */
internal fun PlayerController.applyMirror(on: Boolean) {
        mirror = on
        view.scaleX = if (on) -1f else 1f
        uiPrefs.edit().putBoolean("player_mirror", on).apply()
        uiState.mirror = on
    }

    /** 竖屏「简介」折叠:收起 meta + 简介区,状态持久化(展开/收起不改变详情区冻结高度)。 */
internal fun PlayerController.applyDetailCollapsed(collapsed: Boolean, animate: Boolean) {
        uiPrefs.edit().putBoolean("player_detail_collapsed", collapsed).apply()
        detailState.expanded = !collapsed
    }

internal fun PlayerController.supportsPip(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /**
     * 按真实视频宽高比构建 PiP 参数(夹紧到系统允许区间),SDK31+ 开启自动进入与无缝缩放。
     * API 26 以下没有 PictureInPictureParams.Builder,lint 看不到 `supportsPip()` 里的版本判断,
     * 所以在入口处再显式守一次(同时让调用点必须处理 null)。
     */
internal fun PlayerController.pipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val b = PictureInPictureParams.Builder()
        runCatching {
            val vf = player?.videoFormat
            if (vf != null && vf.width > 0 && vf.height > 0) {
                val ratio = vf.width.toDouble() / vf.height
                val (w, h) = when {
                    ratio < 0.5 -> 1 to 2
                    ratio > 2.35 -> 47 to 20
                    else -> vf.width to vf.height
                }
                b.setAspectRatio(android.util.Rational(w, h))
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // 不用系统自动进入:autoEnter 在「退出播放页」时也会把小窗弹出来(退出后无端出现小窗),
            // 进小窗统一由 onUserLeaveHint 显式触发(按 Home / 切走时才会调用)。
            b.setAutoEnterEnabled(false)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

internal fun PlayerController.enterPictureInPictureIfPossible() {
        if (!supportsPip()) { host.toast("当前设备不支持画中画"); return }
        if (host.isInPipMode()) {
            // 已在画中画:结束页面即关闭小窗(兼容性最好)
            leavingPage = true
            try { activity.finish() } catch (_: Exception) { }
            return
        }
        val params = pipParams() ?: run {
            host.toast("当前设备不支持画中画")
            return
        }
        try {
            host.enterPip(params)
        } catch (_: Exception) {
            host.toast("当前场景无法进入画中画")
        }
    }
