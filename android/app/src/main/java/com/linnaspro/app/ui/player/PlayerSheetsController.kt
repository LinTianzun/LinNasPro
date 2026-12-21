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

import com.linnaspro.app.player.QualitySheet

import com.linnaspro.app.player.loadQualityProfiles

import com.linnaspro.app.player.pickQualityProfile

import com.linnaspro.app.ui.player.FilterSheet

import com.linnaspro.app.player.applyFilterPreset
import com.linnaspro.app.player.clearPlayerFilters

import com.linnaspro.app.player.applyPlayerFilter

import com.linnaspro.app.player.resetPlayerFilters

import com.linnaspro.app.player.setFilterValue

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
 * 播放器弹层/面板（从 PlayerController.kt 拆出，第 1 批）。
 *
 * 这些函数原本是 PlayerController 的私有成员，与播放内核（进度、转码、手势、生命周期）
 * 混在同一个 2200 行文件里。它们只做一件事：把「选集 / 倍速 / 字幕 / 音轨 / 更多 / 设置 /
 * 通用选项 / 睡眠定时」这些面板装出来并接回调，与播放器状态机正交，因此整体搬到这里，
 * 以扩展函数形式挂回 PlayerController（同模块可访问其 internal 成员），
 * PlayerController.kt 只留播放内核与编排。
 *
 * 行为零变化：函数体逐字搬迁，唯一区别是可见性与接收者。
 */

    /** 选集:横屏从右侧滑出面板;竖屏用底部弹层。 */
internal fun PlayerController.showEpisodeSheet() {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            toggleLandEpisodes(true)
            return
        }
        // 阶段3c:内容改 Compose 渲染(与横屏面板共用 PlayerEpisodeRow),
        // 抽屉高度上限由列表自身 heightIn 控制,不再手调 RecyclerView 高度。
        val navPx = mutableStateOf(0)
        val episodes = playlist
        val current = playIdx
        val content = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            installHostOwners()
            setContent {
                LinNasTheme {
                    val sheetDrag = rememberSheetDragState { if (moreSheet != null) moreSheet?.dismiss() else sheetPanel?.dismiss() }
                    PlayerEpisodesSheet(
                        drag = sheetDrag,
                        title = "选集(${episodes.size})",
                        items = episodes,
                        selected = current,
                        order = uiState.episodeOrder,
                        thumbUrlOf = { vp -> thumbUrlFor(vp) },
                        onPick = { i -> sheetPanel?.dismiss(); loadListIndex(i) },
                        onToggleOrder = { toggleEpisodeOrder() },
                        onClose = { sheetPanel?.dismiss() },
                        bottomInsetPx = navPx.value,
                    )
                }
            }
        }
        content.post { navPx.value = navBottomPx(content) }
        sheetPanel = BottomSheetDialog(activity).apply {
            setContentView(content)
            // 与「更多」/「倍速」同款:去掉系统白背板,只留内容自带的圆角底
            findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
            // 手势统一:下拉交给 Compose 的共享 SheetDrag,关掉 Material 自带拖拽
            behavior.isDraggable = false
            setOnDismissListener { sheetPanel = null; if (player?.isPlaying == true) scheduleHide() }
        }
        val sheet = sheetPanel!!
        sheet.show()
        // 弹层直接展开到位;peekHeight 按屏幕 62% 给足,避免抽屉停在半屏。
        val maxH = (context.resources.displayMetrics.heightPixels * 0.62f).toInt()
        sheet.behavior.peekHeight = maxH
        sheet.behavior.skipCollapsed = true
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    /**
     * v1.9:横屏右侧选集面板的显示/隐藏。
     * 打开:面板宽 min(300dp, 屏宽*42%)、铺一层可点关闭的 scrim、暂停控制层自动隐藏;
     * 关闭:面板滑出后 GONE,scrim 同时消失,恢复自动隐藏。
     */
internal fun PlayerController.toggleLandEpisodes(show: Boolean) {
        if (show) {
            // 与右侧「更多/二级面板」互斥:先收起它再开选集,两块浮层不会叠
            if (uiState.landSheetOpen) closeLandSheet(animate = false)
            uiState.landEpisodesOpen = true
            // 列表交给 Compose:装载当前播放列表,并自动定位到正在播的一集
            uiState.landEpisodes.load(playlist, playIdx) { i ->
                // 选完某一集自动收起面板
                toggleLandEpisodes(false)
                loadListIndex(i)
            }
            // 面板开着时暂停自动隐藏,并保证控制层可见(关闭按钮在面板里)
            handler.removeCallbacks(hideControlsRunnable)
            setControlsShown(true)
        } else {
            uiState.landEpisodesOpen = false
            if (player?.isPlaying == true) scheduleHide()
        }
    }

    /** 选集按钮仅横屏且有多集时显示(竖屏隐藏在下方内容区)。 */
internal fun PlayerController.updateEpisodeButtonVisibility() {
        uiState.showEpisodes = playlist.size > 1 && isLandscape()
    }

    /** 倍速面板:0.5 / 0.75 / 1.0 / 1.25 / 1.5 / 2.0,玻璃面板选中态列表(替代 AlertDialog 单选)。 */
internal fun PlayerController.showSpeedPanel() {
        handler.removeCallbacks(hideControlsRunnable)
        val labels = speeds.map { speedLabel(it) }
        showOptionSheet("倍速播放", labels, speedIdx) { i ->
            speedIdx = i
            player?.setPlaybackSpeed(speeds[i])
            persistSpeed(speeds[i])
            updateSpeedButton()
            dismissPlayerSheets()
        }
    }

    /** 字幕面板:关闭 + 各字幕轨,玻璃面板列表并显示当前选中。 */
internal fun PlayerController.showSubtitlePanel() {
        handler.removeCallbacks(hideControlsRunnable)
        if (!subsLoaded) {
            subsLoaded = true
            host.scope.launch {
                val tracks = withContext(Dispatchers.IO) {
                    fetchSubtitleTracks()
                }
                subTracks.clear()
                subTracks.addAll(tracks)
                showSubtitlePanel()
            }
            return
        }
        var checked = 0
        if (currentSubtitleUrl != null) {
            val pos = subTracks.indexOfFirst { track ->
                try { absoluteUrlOf(track.url) == currentSubtitleUrl } catch (_: Exception) { false }
            }
            if (pos >= 0) checked = pos + 1
        }
        val labels = listOf("关闭") + subTracks.map { track ->
            track.label.ifBlank { track.name }.ifBlank { track.lang }
        }
        showOptionSheet(
            title = activity.getString(R.string.player_subtitle),
            options = labels,
            selected = checked,
            emptyHint = activity.getString(R.string.player_no_subtitle_track),
            onPick = { index ->
            if (index == 0) {
                // 主动关闭 = 记住「关」,后续集/视频也不再自动挂字幕。
                uiPrefs.edit().putString(PlayerController.PREF_SUBTITLE, "off").apply()
                applySubtitle(null)
            } else {
                val track = subTracks.getOrNull(index - 1)
                val url = try { track?.let { absoluteUrlOf(it.url) } } catch (_: Exception) { null }
                track?.let { uiPrefs.edit().putString(PlayerController.PREF_SUBTITLE, subtitleKey(it)).apply() }
                applySubtitle(url)
            }
            dismissPlayerSheets()
        },
        )
    }

    /** 音轨面板(评审 P2):多音轨视频可以切音轨;只对当前播放项生效,换集自动清除。 */
internal fun PlayerController.showAudioTrackPanel() {
        handler.removeCallbacks(hideControlsRunnable)
        val p = player ?: return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val labels = mutableListOf<String>()
        val overrides = mutableListOf<androidx.media3.common.TrackSelectionOverride>()
        for (g in groups) {
            for (i in 0 until g.length) {
                labels.add(audioTrackLabel(g.getTrackFormat(i), labels.size + 1))
                overrides.add(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, i))
            }
        }
        when {
            labels.isEmpty() -> { host.toast(activity.getString(R.string.player_no_audio_track)); return }
            labels.size == 1 -> { host.toast(activity.getString(R.string.player_single_audio_track)); return }
        }
        val current = p.trackSelectionParameters.overrides.values.firstOrNull()
            ?.trackIndices?.firstOrNull() ?: 0
        showOptionSheet(activity.getString(R.string.player_audio), labels, current) { index ->
            overrides.getOrNull(index)?.let { override ->
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setOverrideForType(override)
                    .build()
            }
            dismissPlayerSheets()
        }
    }

    /** 音轨显示名:优先容器里的语言/标题,退化到「音轨 N」。 */
internal fun PlayerController.audioTrackLabel(format: androidx.media3.common.Format, ordinal: Int): String {
        val name = format.label?.takeIf { it.isNotBlank() }
            ?: format.language?.takeIf { it.isNotBlank() && it != "und" }
        val channels = if (format.channelCount > 0) " · ${format.channelCount}ch" else ""
        return (name ?: activity.getString(R.string.player_audio_track_ordinal, ordinal)) + channels
    }

    /** 把「更多」面板的状态(定时/连播/循环/镜像)同步给 Compose 侧。 */
internal fun PlayerController.syncMoreState() {
        val seg = sleep.segIndex
        uiState.sleepSeg = seg
        uiState.sleepCustomLabel = sleepCustomLabel(activity.getString(R.string.player_sleep_custom), seg, sleep.minutes)
        uiState.autoNext = autoNext
        uiState.loopMode = loopMode
        uiState.mirror = mirror
        uiState.backgroundAudio = bgAudio
    }

    /**
     * 「更多」面板入口:横竖屏共用同一份 Compose 内容(PlayerMoreSections),只是承载容器不同。
     * 竖屏 = 底部 BottomSheetDialog 里的玻璃卡;横屏 = 右侧滑出的 playerMorePanel(与选集面板同款)。
     */
internal fun PlayerController.showMorePanel() {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            // 面板可能已经开着(「更多」→「倍速」),原地换内容,不重复滑入
            uiState.landSheet.showMore()
            openLandSheet()
        } else {
            // 竖屏弹窗不叠层:先把已开的收起再开
            moreSheet?.dismiss()
            moreSheet = null
            sheetPanel?.dismiss()
            sheetPanel = null
            showPortraitMoreSheet()
        }
    }

    /**
     * 竖屏「更多」:内容由 Compose [PlayerMoreSheet] 渲染,
     * BottomSheetDialog 只当容器用(透明背板 + 0.12 压暗,与改造前一致)。
     */
internal fun PlayerController.showPortraitMoreSheet() {
        syncMoreState()
        val navPx = mutableStateOf(0)
        val content = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            installHostOwners()
            setContent {
                LinNasTheme {
                    val sheetDrag = rememberSheetDragState { if (moreSheet != null) moreSheet?.dismiss() else sheetPanel?.dismiss() }
                    PlayerMoreSheet(
                        drag = sheetDrag,
                        ui = uiState,
                        bottomInsetPx = navPx.value,
                        onAction = { action -> onMoreAction(action) },
                        onSleepSeg = { index ->
                            val preset = PlayerController.SLEEP_PRESETS[index]
                            if (preset == -2) {
                                showCustomSleepPicker()
                            } else {
                                sleep.apply(preset)
                            }
                            syncMoreState()
                        },
                        onAutoNext = { on ->
                            autoNext = on
                            uiPrefs.edit().putBoolean(PlayerController.PREF_AUTOPLAY_NEXT, on).apply()
                            syncMoreState()
                        },
                        onBackground = { on -> applyBackgroundAudio(on) },
                        onLoop = { mode ->
                            loopMode = mode
                            uiPrefs.edit().putString("player_loop", mode).apply()
                            syncMoreState()
                        },
                        onMirror = { on -> applyMirror(on) },
                    )
                }
            }
        }
        content.post { navPx.value = navBottomPx(content) }
        moreSheet = BottomSheetDialog(activity).apply {
            setContentView(content)
            // 去掉 BottomSheet 默认白色圆角背板,改用内容自带的深色半透明圆角
            findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
            // 手势统一:下拉交给 Compose 的共享 SheetDrag,关掉 Material 自带拖拽
            behavior.isDraggable = false
            // 压暗程度调低:面板本身已半透明,再叠默认 0.32 遮罩会显得像不透明的实心灰块
            window?.setDimAmount(0.12f)
            setOnDismissListener { moreSheet = null; if (player?.isPlaying == true) scheduleHide() }
        }
        moreSheet?.show()
    }

    /** 「更多」六个入口的统一分发:竖屏先收起弹窗再开二级面板,横屏原地换内容。 */
internal fun PlayerController.onMoreAction(action: PlayerMoreAction) {
        // 竖屏先收起弹窗再开二级面板,避免叠两层
        if (!isLandscape()) dismissPlayerSheets()
        when (action) {
            PlayerMoreAction.SPEED -> showSpeedPanel()
            PlayerMoreAction.SUBTITLE -> showSubtitlePanel()
            PlayerMoreAction.QUALITY -> showQualitySheet()
            PlayerMoreAction.FILTER -> showFilterSheet()
            PlayerMoreAction.AUDIO -> showAudioTrackPanel()
            PlayerMoreAction.ASPECT -> cycleResize()
            PlayerMoreAction.PIP -> enterPictureInPictureIfPossible()
            PlayerMoreAction.EXTERNAL -> openExternalPlayer()
            PlayerMoreAction.ROTATE -> toggleRotationLock()
            PlayerMoreAction.SETTINGS -> showSettingsSheet()
        }
    }

    /**
     * 打开横屏右侧面板(「更多」/倍速/字幕/播放错误共用):
     * 与选集面板互斥;width = min(340dp, 屏宽 44%),首次打开从右侧滑入 180ms。
     * 若面板已经开着(如「更多」→「倍速」),只原地换内容,不再滑一次,避免闪。
     */
internal fun PlayerController.openLandSheet() {
        // 互斥:选集面板开着就先收起,两块浮层不会叠在一起
        if (uiState.landEpisodesOpen) toggleLandEpisodes(false)
        uiState.landSheetOpen = true
        // 面板开着时暂停控制层自动隐藏,并保证控制层可见(关闭入口在面板里)
        handler.removeCallbacks(hideControlsRunnable)
        setControlsShown(true)
    }

    /** 关闭横屏右侧面板(滑出动画在 Compose 侧,内容下次打开时重建)。 */
internal fun PlayerController.closeLandSheet(animate: Boolean = true) {
        if (!uiState.landSheetOpen) return
        uiState.landSheetOpen = false
        if (player?.isPlaying == true) scheduleHide()
    }

    /** 收起当前打开的任意玻璃面板(竖屏 BottomSheet / 横屏右侧面板)。 */
internal fun PlayerController.dismissPlayerSheets() {
        moreSheet?.dismiss()
        moreSheet = null
        sheetPanel?.dismiss()
        sheetPanel = null
        closeLandSheet(animate = true)
    }

    /**
     * 底部弹层内容预留系统手势区高度:否则最后一行开关会贴着导航条/手势条,
     * 既难点也容易被手势条挡住(和 bottomBar 是同一个原因)。
     */
internal fun PlayerController.padForNavIfNeeded(v: View) {
        v.post {
            val nav = navBottomPx(v)
            if (nav > v.paddingBottom) {
                v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, nav)
            }
        }
    }

    /**
     * 弹层里的 ComposeView 不在 Activity 的 View 树上,默认找不到 Lifecycle / SavedStateRegistry
     * 宿主,组合时会直接抛异常;这里显式补上(宿主就是当前 Activity)。
     */
internal fun ComposeView.installHostOwners() {
        // 播放页宿主是 PlayerActivity(ComponentActivity),三种 owner 它都实现了
        val owner = context as? ComponentActivity ?: return
        setViewTreeLifecycleOwner(owner)
        setViewTreeViewModelStoreOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
    }

    /** 取窗口底部导航 / 手势区高度(px);拿不到 insets 时返回 0。 */
internal fun PlayerController.navBottomPx(v: View): Int {
        val insets = v.rootWindowInsets ?: return 0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        } else {
            @Suppress("DEPRECATION") insets.stableInsetBottom
        }
    }

    /** 竖屏玻璃卡 / 横屏右侧面板共用的设置入口。 */
internal fun PlayerController.showSettingsSheet() {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            uiState.landSheet.showSettings { group, value -> applyPlayerSetting(group, value) }
            openLandSheet()
            return
        }
        showPortraitSettingsOrQuality(quality = false)
    }

    /** 竖屏玻璃卡 / 横屏右侧面板共用的清晰度档位入口(T04)。 */
internal fun PlayerController.showQualitySheet() {
        handler.removeCallbacks(hideControlsRunnable)
        uiState.qualitySwitchError = ""
        if (isLandscape()) {
            uiState.landSheet.showQuality()
            openLandSheet()
            return
        }
        showPortraitSettingsOrQuality(quality = true)
    }

    /** 竖屏玻璃卡 / 横屏右侧面板共用的滤镜入口(T08)。 */
internal fun PlayerController.showFilterSheet() {
        handler.removeCallbacks(hideControlsRunnable)
        uiState.filterError = ""
        if (isLandscape()) {
            uiState.landSheet.showFilters()
            openLandSheet()
            return
        }
        showPortraitSettingsOrQuality(filter = true)
    }

    /**
     * 竖屏「设置 / 清晰度 / 滤镜」共用同一个玻璃卡容器(队列里始终只有一个底部弹层,
     * 也复用共享的 rememberSheetDragState),内容按 [quality] / [filter] 三选一。
     */
    private fun PlayerController.showPortraitSettingsOrQuality(
        quality: Boolean = false,
        filter: Boolean = false,
    ) {
        // 与倍速 / 字幕面板同一套做法:先收起已开的弹层,再挂 Compose 内容
        moreSheet?.dismiss()
        moreSheet = null
        sheetPanel?.dismiss()
        sheetPanel = null
        val navPx = mutableStateOf(0)
        val content = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            installHostOwners()
            setContent {
                LinNasTheme {
                    val sheetDrag = rememberSheetDragState { if (moreSheet != null) moreSheet?.dismiss() else sheetPanel?.dismiss() }
                    if (filter) {
                        FilterSheet(
                            ui = uiState,
                            bottomInsetPx = navPx.value,
                            drag = sheetDrag,
                            onPickPreset = { id -> applyFilterPreset(id) },
                            onValue = { kind, value -> setFilterValue(kind, value) },
                            onApply = { applyPlayerFilter() },
                            onReset = { resetPlayerFilters() },
                            onClear = { clearPlayerFilters() },
                            onClose = { sheetPanel?.dismiss() },
                        )
                    } else if (quality) {
                        QualitySheet(
                            ui = uiState,
                            bottomInsetPx = navPx.value,
                            drag = sheetDrag,
                            onPick = { id -> pickQualityProfile(id) },
                            onRetry = { loadQualityProfiles() },
                            onClose = { sheetPanel?.dismiss() },
                        )
                    } else {
                        PlayerSettingsSheet(
                            drag = sheetDrag,
                            seekStepSec = settings.seekStepSec,
                            gestureSens = settings.gestureSens,
                            brightSens = settings.brightSens,
                            longPressIdx = settings.longPressIdx,
                            subtitleScale = settings.subtitleScale,
                            subtitleBg = settings.subtitleBg,
                            onSeekStep = { applyPlayerSetting(0, it) },
                            onGestureSens = { applyPlayerSetting(1, it) },
                            onBrightSens = { applyPlayerSetting(4, it) },
                            onLongPressIdx = { applyPlayerSetting(5, it) },
                            onSubtitleScale = { applyPlayerSetting(2, it) },
                            onSubtitleBg = { applyPlayerSetting(3, it) },
                            onClose = { sheetPanel?.dismiss() },
                            bottomInsetPx = navPx.value,
                        )
                    }
                }
            }
        }
        content.post { navPx.value = navBottomPx(content) }
        sheetPanel = BottomSheetDialog(activity).apply {
            setContentView(content)
            findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
            // 手势统一:下拉交给 Compose 的共享 SheetDrag,关掉 Material 自带拖拽
            behavior.isDraggable = false
            window?.setDimAmount(0.12f)
            setOnDismissListener { sheetPanel = null; if (player?.isPlaying == true) scheduleHide() }
        }
        sheetPanel?.show()
    }

    /**
     * 播放设置回写:group 0 快进步长 / 1 手势灵敏度 / 2 字幕字号,value 为分段下标。
     * 三个值都落 uiPrefs,下次进播放页自动恢复。
     */
internal fun PlayerController.applyPlayerSetting(group: Int, value: Int) {
        when (group) {
            0 -> {
                val sec = settings.setSeekStep(
                    SEEK_STEP_SECONDS[clampSettingIndex(value, SEEK_STEP_SECONDS.size, PlayerSettingsStore.DEFAULT_INDEX)],
                    persist = true,
                )
                uiState.seekStepSec = sec
            }
            1 -> {
                val index = settings.setGestureSens(value, persist = true)
                uiState.gestureSens = index
            }
            2 -> {
                val index = settings.setSubtitleScale(value, persist = true)
                uiState.subtitleScale = index
                applySubtitleStyle()
            }
            4 -> {
                val index = settings.setBrightSens(value, persist = true)
                uiState.brightSens = index
            }
            5 -> {
                val index = settings.setLongPressIdx(value, persist = true)
                uiState.longPressIdx = index
            }
            else -> {
                val index = settings.setSubtitleBg(value, persist = true)
                uiState.subtitleBg = index
                applySubtitleStyle()
            }
        }
    }

    /**
     * 字幕样式只作用于 PlayerView 的 subtitleView,内嵌 / 外部字幕轨一起生效:
     * 字号走 fractionalTextSize,底色 / 描边走 CaptionStyleCompat(0 无底 / 1 半透明 / 2 实底)。
     */
internal fun PlayerController.applySubtitleStyle() {
        if (!isViewReady()) return
        val sv = view.subtitleView ?: return
        sv.setFractionalTextSize(settings.subtitleFraction)
        val bg = when (settings.subtitleBg) {
            0 -> Color.TRANSPARENT
            2 -> 0xE6000000.toInt()
            else -> 0x99000000.toInt()
        }
        sv.setStyle(
            CaptionStyleCompat(
                Color.WHITE,
                bg,
                Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                Color.BLACK,
                null,
            ),
        )
    }

internal fun PlayerController.showOptionSheet(title: String, options: List<String>, selected: Int, emptyHint: String? = null, onPick: (Int) -> Unit) {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            uiState.landSheet.showOptions(title, options, selected, onPick = { i ->
                onPick(i)
                dismissPlayerSheets()
            }, emptyHint = emptyHint)
            openLandSheet()
            return
        }
        // 竖屏弹层不叠层:先把已开的收起
        moreSheet?.dismiss()
        moreSheet = null
        sheetPanel?.dismiss()
        sheetPanel = null
        val navPx = mutableStateOf(0)
        val content = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            installHostOwners()
            setContent {
                LinNasTheme {
                    val sheetDrag = rememberSheetDragState { if (moreSheet != null) moreSheet?.dismiss() else sheetPanel?.dismiss() }
                    PlayerOptionSheet(
                        drag = sheetDrag,
                        title = title,
                        options = options,
                        selected = selected,
                        bottomInsetPx = navPx.value,
                        onPick = { i -> onPick(i) },
                        emptyHint = emptyHint,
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

    /** 自定义定时:系统时间选择器(24h),得到 h:mm 后换算成分钟。 */
internal fun PlayerController.showCustomSleepPicker() {
        val base = if (sleep.minutes in 1..1439) sleep.minutes else 0
        android.app.TimePickerDialog(context, { _, hour, minute ->
            sleep.apply(hour * 60 + minute)
            syncMoreState()
        }, base / 60, base % 60, true).show()
    }
