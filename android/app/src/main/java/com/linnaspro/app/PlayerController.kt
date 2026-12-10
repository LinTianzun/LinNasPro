// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import com.linnaspro.app.ui.sheet.rememberSheetDragState
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.core.view.WindowCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.CaptionStyleCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.player.PlayerSettingsStore
import com.linnaspro.app.ui.player.PlayerSleepTimer
import com.linnaspro.app.ui.player.PlayerGestureController
import com.linnaspro.app.ui.player.PlayerContentPane
import com.linnaspro.app.ui.player.PlayerDetailState
import com.linnaspro.app.player.BackgroundPlaybackControls
import com.linnaspro.app.player.DetachedPlayer
import com.linnaspro.app.player.PlaybackService
import com.linnaspro.app.ui.player.EPISODE_ORDER_ASC
import com.linnaspro.app.ui.player.PlayerActions
import com.linnaspro.app.ui.player.nextEpisodeOrder
import com.linnaspro.app.ui.player.PlayerBottomBar
import com.linnaspro.app.ui.player.PlayerEpisodeList
import com.linnaspro.app.ui.player.PlayerEpisodesSheet
import com.linnaspro.app.ui.player.PlayerLandEpisodes
import com.linnaspro.app.ui.player.PlayerLandSheet
import com.linnaspro.app.ui.player.PlayerMessageSheet
import com.linnaspro.app.ui.player.PlayerMoreAction
import com.linnaspro.app.ui.player.PlayerMoreSheet
import com.linnaspro.app.ui.player.PlayerOptionSheet
import com.linnaspro.app.ui.player.GESTURE_SENS_FACTORS
import com.linnaspro.app.ui.player.GESTURE_SENS_OPTIONS
import com.linnaspro.app.ui.player.LocalPlayerPalette
import com.linnaspro.app.ui.player.PlayerRoot
import com.linnaspro.app.ui.player.rememberPlayerPalette
import com.linnaspro.app.ui.player.PlayerSettingsSheet
import com.linnaspro.app.ui.player.SEEK_STEP_SECONDS
import com.linnaspro.app.ui.player.SUBTITLE_SCALE_FRACTIONS
import com.linnaspro.app.ui.player.SUBTITLE_SCALE_OPTIONS
import com.linnaspro.app.ui.player.clampSettingIndex
import com.linnaspro.app.ui.player.PlayerTopBar
import com.linnaspro.app.ui.player.PlayerUiState
import com.linnaspro.app.ui.player.playerTitle
import com.linnaspro.app.ui.player.sleepCustomLabel
import com.linnaspro.app.ui.player.sleepSegmentIndex
import com.linnaspro.app.ui.player.nextCycleSpeed
import com.linnaspro.app.ui.player.speedLabel
import com.linnaspro.app.ui.player.brightnessTarget
import com.linnaspro.app.ui.player.formatClock
import com.linnaspro.app.ui.player.gestureModeFor
import com.linnaspro.app.ui.player.portraitVerticalIgnored
import com.linnaspro.app.ui.player.seekHintFor
import com.linnaspro.app.ui.player.seekTargetFor
import com.linnaspro.app.ui.player.volumeTarget
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 播放器磁盘缓存(512MB):复用已缓冲片段,局域网切集/回退少走网络。
 * 原为 PlayerActivity 顶层私有对象,随 C1a 抽取迁至控制器侧(行为 1:1)。
 */
private object VideoCacheStore {
    private const val MAX_BYTES = 512L * 1024 * 1024

    @Volatile
    private var cache: androidx.media3.datasource.cache.SimpleCache? = null

    @Synchronized
    fun get(context: Context): androidx.media3.datasource.cache.SimpleCache {
        cache?.let { return it }
        val dir = java.io.File(context.cacheDir, "media_cache")
        val c = androidx.media3.datasource.cache.SimpleCache(
            dir,
            androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            androidx.media3.database.StandaloneDatabaseProvider(context),
        )
        cache = c
        return c
    }

    fun keyFactory(): androidx.media3.datasource.cache.CacheKeyFactory =
        androidx.media3.datasource.cache.CacheKeyFactory { spec ->
            // 同一 URL 但带不同 ?t=(转码起点)必须视为不同条目,否则转码跳转会串片。
            spec.uri.toString()
        }
}

/**
 * Phase C1a:播放器控制器 —— 从 [PlayerActivity] 原样搬出(行为 1:1)。
 *
 * 持有 ExoPlayer、播放状态、进度轮询、手势、倍速 / 字幕 / 选集 / 更多面板、
 * 画中画、睡眠定时、转码时间轴映射与播放失败兜底;绑定现有 `activity_player.xml`。
 *
 * Activity 侧能力经 [PlayerHost] 注入(窗口 / 方向 / 生命周期 / Toast / dp / 画中画 /
 * 外部播放器 / finish),本类不直接持有 Activity;[PlayerActivity] 退化为薄壳。
 */
@UnstableApi
class PlayerController(private val host: PlayerHost) {

    private val context get() = host.context
    private val activity get() = host.activity

    // ---------- 常量(原 companion) ----------

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_START = "start"
        const val EXTRA_VPATH = "vpath"
        const val EXTRA_SUB = "subtitle"
        const val EXTRA_PLAYLIST = "playlist"    // JSON: [{"name":..,"vpath":..}]
        const val EXTRA_PLAY_INDEX = "playIndex" // 当前项下标

        /** 需服务端转码才能播的旧格式。 */
        private val TRANS_CODE = setOf("avi", "rmvb", "rm", "flv", "wmv", "mpg", "mpeg", "vob", "asf", "ogv")

        private const val HIDE_DELAY = 3000L

        /** 「定时关闭」分段预设(分钟);最后一项 -2 代表「自定义」。 */
        private val SLEEP_PRESETS = listOf(0, 15, 30, 60, -2)

        /** linnas_ui 开关键(1.9.59 统一命名,规格见 C5):倍速 / 自动连播 / 后台播放。 */
        private const val PREF_SPEED = "player_speed"

        /** 字幕选择(评审 P2):空=跟随默认中文轨,off=关闭,其余为轨标识,跨集/跨视频记住。 */
        private const val PREF_SUBTITLE = "player_subtitle"
        private const val PREF_AUTOPLAY_NEXT = "player_autoplay_next"
        private const val PREF_BACKGROUND = "player_background"

        /** 旧键:只在读取时兜底迁移(老版本写入的是这两个名字)。 */
        private const val PREF_AUTOPLAY_NEXT_LEGACY = "player_autonext"
        private const val PREF_BACKGROUND_LEGACY = "player_bg_audio"

        /**
         * 解析 EXTRA_PLAYLIST JSON:[{"name":..,"vpath":..}]。
         * 纯逻辑放 companion(internal):单测直接覆盖,历史上「坏 JSON 崩播放页」
         * 就出在这里,实例方法测不到。
         */
        internal fun parsePlaylist(json: String?): List<Pair<String, String>> {
            if (json.isNullOrBlank() || json == "[]") return emptyList()
            return try {
                val arr = JSONArray(json)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    // vpath 必须是非空字符串:null / 空白 / 缺键一律跳过,
                    // 不能把 "null" 字面量当成路径混进播放列表。
                    val raw = o.opt("vpath")
                    val vp = if (raw == null || raw == JSONObject.NULL) "" else raw.toString()
                    if (vp.isBlank()) null else vp to o.optString("name", vp)
                }
            } catch (_: Exception) { emptyList() }
        }
    }

    // ---------- 播放器与视图 ----------

    private var player: ExoPlayer? = null

    /**
     * 播放器布局根视图(C1b 阶段0)。由宿主 inflate 后传入 [bind],
     * 控制器所有 findViewById 走这棵子树而非 Activity decorView,
     * 使 Compose `setContent` + `AndroidView` 宿主与原 `setContentView` 行为一致。
     */
    /** 视频渲染面(C1b 阶段5b):由控制器 inflate,交给 Compose 的 AndroidView 挂载。 */
    private lateinit var view: PlayerView
    private lateinit var audioManager: AudioManager
    /** 视频区当前尺寸(Compose 布局回调),手势据此换算音量/亮度/进度步长。 */
    private var videoW = 0
    private var videoH = 0
    /** 播放页回调集合(Compose 只依赖它,控制器负责实现)。 */
    private lateinit var actions: PlayerActions
    /** C③:视频区手势(单击/双击/长按 + 音量/亮度/进度拖动),纯计算在 PlayerGestureMath.kt。 */
    private lateinit var gestures: PlayerGestureController
    private var longPressSpeed = 1f
    private var longPressing = false

    /** C1b:Compose 覆盖层状态(阶段1 只有顶栏标题)。 */
    private val uiState = PlayerUiState()
    /** 竖屏详情区状态(阶段5:详情/选集整块 Compose,控制器只写状态)。 */
    private val detailState = PlayerDetailState()

    /** linnas_ui:更多面板的开关/分段与竖屏详情折叠状态都存在这里。 */
    private val uiPrefs by lazy { context.getSharedPreferences("linnas_ui", Context.MODE_PRIVATE) }
    private var autoNext = true              // 自动连播(播完自动下一集)
    private var loopMode = "none"            // 循环播放:single | list | none
    private var mirror = false               // 镜像翻转
    private var bgAudio = false              // 后台播放(切后台/锁屏继续出声)
    // 播放设置(C③:持久化与钳制在 PlayerSettingsStore)
    private val settings = PlayerSettingsStore(uiPrefs)

    /** 播放器已转交后台持有者(退出播放页但音频继续),销毁时不再释放。 */
    private var transferred = false

    /** 正在主动结束播放页(退出 / 返回)。此时系统仍可能回调 onUserLeaveHint,不能再进画中画。 */
    private var leavingPage = false
    private val appContext by lazy { context.applicationContext }

    private val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    private var speedIdx = speeds.indexOf(1.0f).coerceAtLeast(0)
    private val resizeModes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL,
    )
    private var resizeIdx = 0

    private var playbackKey = ""
    private var brightness = -1f
    private var startPosition = 0L
    // 转码流时间轴:服务端从 ?t= 起点重新转码,播放器内部从 0 开始,
    // 逻辑时间 = transcodeBaseMs + 播放器位置。
    private var transcodeMode = false
    private var transcodeBaseMs = 0L
    private var mediaDurationMs = 0L
    private var transcodeReloading = false
    private var subtitleUrl: String? = null
    private var currentMediaUrl = ""
    private var currentSubtitleUrl: String? = null
    // 播放失败自动兜底:0=正常 1=已重试直连 2=已切转码;切集/换片时重置。
    private var playbackFallbacks = 0
    private var forceTranscode = false
    private var locked = false
    private var shouldRestorePlay = true
    private var userSeeking = false
    private var introLoading = false

    // ---------- 睡眠定时(C③:计时与状态机在 PlayerSleepTimer) ----------
    private val sleep: PlayerSleepTimer by lazy {
        PlayerSleepTimer(
            handler = handler,
            prefs = uiPrefs,
            now = { System.currentTimeMillis() },
            onPause = { player?.pause() },
            onToast = { msg -> host.toast(msg) },
            onShowControls = { showControls() },
            onStateChanged = { syncMoreState() },
        )
    }

    // ---------- 字幕轨 ----------
    private val subTracks = mutableListOf<SubtitleTrack>()
    private var subsLoaded = false

    // ---------- 播放列表 ----------
    private val client = LinNasProClient()
    private var playlist = emptyList<Pair<String, String>>() // (vpath, name)
    private var playIdx = -1

    // ---------- 更多 / 二级面板 ----------
    // 横屏右侧面板(与选集面板互斥):更多、倍速、字幕、播放错误都复用这块玻璃浮层
    private var moreSheet: BottomSheetDialog? = null    // 竖屏「更多」弹窗(内容较复杂,单独持有以便关闭)
    private var sheetPanel: BottomSheetDialog? = null   // 竖屏二级面板(倍速/字幕/播放错误)

    private val handler = Handler(Looper.getMainLooper())

    // ---------- 进度与界面刷新 ----------

    private var lastServerSave = 0L


    // ---------- 绑定 ----------

    /** 装配播放页(C1b 阶段5b):创建 PlayerView、交给 Compose 渲染、绑定交互。 */
    /** 播放器事件监听:抽成字段,便于把播放器转交后台持有者时摘除,避免回调打到已销毁的页面。 */
    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (!tryPlaybackFallback()) showPlaybackError(error)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePlayIcon()
            if (isPlaying) scheduleHide() else showControls()
            PlaybackService.refresh(context)
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                PlaybackStore.clearAsync(context, playbackKey)
                saveProgressToServer(0, logicalDuration(), true)
                when {
                    // 「播完本集」睡眠优先,触发后不再连播
                    sleep.fireAtEnd() -> {
                        player?.pause()
                        host.toast("本集播放完毕，睡眠定时已触发")
                        showControls()
                    }
                    // 单集循环:从头再播
                    loopMode == "single" -> {
                        seekToLogical(0)
                        player?.play()
                    }
                    // 列表循环:整张播放列表循环
                    loopMode == "list" -> {
                        if (playlist.size > 1) {
                            loadListIndex((playIdx.coerceAtLeast(0) + 1) % playlist.size)
                        } else {
                            seekToLogical(0)
                            player?.play()
                        }
                    }
                    // 自动连播:播到列表末尾为止;关闭则停在当前集
                    autoNext && playIdx >= 0 && playIdx < playlist.size - 1 -> loadListIndex(playIdx + 1)
                    else -> showControls()
                }
            }
            updatePlayIcon()
            updateProgress()
        }
    }
    fun bind(savedInstanceState: Bundle?): Boolean {
        // 上一次「退出播放页但继续播放」留下的播放器在这里回收:新页面接管播放,
        // 否则会有两路声音同时出声。
        if (DetachedPlayer.isHolding) {
            runCatching { DetachedPlayer.release() }
            runCatching { PlaybackService.stop(appContext) }
        }
        val url = activity.intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) return false
        val title = activity.intent.getStringExtra(EXTRA_TITLE) ?: ""
        val vpath = activity.intent.getStringExtra(EXTRA_VPATH) ?: url
        playbackKey = vpath
        playbackFallbacks = 0
        forceTranscode = false
        subtitleUrl = activity.intent.getStringExtra(EXTRA_SUB)
        currentMediaUrl = url
        currentSubtitleUrl = subtitleUrl

        // 视图装配(C1b 阶段5b):PlayerView 从最小 XML inflate(surface_type 只有 XML 属性),
        // 其余 UI 全由 Compose 渲染,activity_player.xml 已删除。
        // 传 null 作 root:该 PlayerView 由 AndroidView 挂载,不能提前挂到别的父容器上。
        @Suppress("InflateParams")
        val surface = android.view.LayoutInflater.from(context)
            .inflate(R.layout.view_player_surface, null, false) as PlayerView
        view = surface
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        actions = buildActions()
        (activity as? ComponentActivity)?.setContent {
            LinNasTheme {
                // 播放页配色:C 位来自 PlayerPalette(深色=纯黑玻璃 / 浅色=跟随浅色主题)
                CompositionLocalProvider(LocalPlayerPalette provides rememberPlayerPalette()) {
                    PlayerRoot(
                        ui = uiState,
                        detail = detailState,
                        videoView = view,
                        thumbUrlOf = { vp -> thumbUrlFor(vp) },
                        onVideoTouch = { ev -> gestures.onTouch(ev) },
                        onVideoSized = { w, h -> videoW = w; videoH = h },
                        actions = actions,
                    )
                }
            }
        }
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // 标题(顶栏标题 + 详情区标题同源)
        detailState.title = title
        detailState.showPip = supportsPip()

        // 播放列表
        playlist = parsePlaylist(activity.intent.getStringExtra(EXTRA_PLAYLIST))
        playIdx = activity.intent.getIntExtra(EXTRA_PLAY_INDEX, -1)
        setupPlaylistButtons()
        refreshEpisodes()
        // 首帧就要有标题:bind 阶段 playlist/playIdx 已就绪(此前只有切集才会更新顶栏标题)
        updateTitleWithIndex(title)

        // 续播:优先用传入起点,否则用本地记录
        startPosition = activity.intent.getLongExtra(EXTRA_START, 0L)
        if (startPosition <= 0) {
            // B5:只读内存缓存(启动时后台预热),主线程不查库。
            startPosition = PlaybackStore.positionCached(playbackKey)
        }

        // 构建播放器:开启解码器回退,并通过 512MB 磁盘缓存复用已缓冲片段。
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        // 局域网读盘/转码偶有抖动,放宽连接与读取超时,避免误判为网络错误。
        val devHeaders = deviceHeaders()
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(devHeaders["User-Agent"] ?: "LinNasPro-Android")
            // 播放/转码请求也带设备身份,避免设备管理里多出一条无主设备。
            .setDefaultRequestProperties(
                mapOf(
                    "X-Device-Id" to (devHeaders["X-Device-Id"] ?: ""),
                    "X-Device-Name" to (devHeaders["X-Device-Name"] ?: "Android"),
                    // B7:播放/字幕请求用请求头带令牌,媒体 URL 里不再出现 ?token=。
                    "X-Token" to client.effectiveToken(),
                ),
            )
        val cacheDataSource = CacheDataSource.Factory()
            .setCache(VideoCacheStore.get(context))
            .setCacheKeyFactory(VideoCacheStore.keyFactory())
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(context, httpFactory))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val p = ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheDataSource))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 45_000, 2_000, 4_000)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build(),
            )
            .build()
        player = p
        view.player = p
        p.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        p.setHandleAudioBecomingNoisy(true)
        // 锁屏继续播放:持网络唤醒锁(配合「后台播放」开关)
        p.setWakeMode(C.WAKE_MODE_NETWORK)
        prepareMedia(vpath, startPosition, subtitleUrl)

        // 本地没有进度时再拉服务端跨设备进度;此时播放器已创建,seek 不会丢失。
        if (startPosition <= 0 && playbackKey.startsWith("/")) {
            host.scope.launch {
                val remote = withContext(Dispatchers.IO) {
                    runCatching { client.getPlayback(playbackKey) }.getOrNull()
                }
                if (remote != null && remote.positionMs > 0 && host.isActive()) {
                    seekToLogical(remote.positionMs)
                }
            }
        }

        p.addListener(playerListener)

        gestures = buildGestureController()

        // 初始布局:竖屏 16:9 / 横屏全屏
        updateVideoSize()
        loadIntro()
        updateSpeedButton()
        restoreUiPrefs()
        showControls()
        return true
    }

    /** 播放页回调集合:Compose 侧所有入口最终都落到这里(便于一处审查行为)。 */
    private fun buildActions(): PlayerActions = PlayerActions(
        thumbUrlOf = { vp -> thumbUrlFor(vp) },
        back = { exitPlayerPage() },
        more = { showMorePanel() },
        enterFullscreen = { enterFullscreen() },
        exitFullscreen = { exitFullscreen() },
        togglePlay = { togglePlay() },
        seekBack = {
            player?.let { seekBy(it, -(settings.seekStepSec * 1000L)) }
            showHint("快退 ${settings.seekStepSec} 秒")
        },
        seekFwd = {
            player?.let { seekBy(it, settings.seekStepSec * 1000L) }
            showHint("快进 ${settings.seekStepSec} 秒")
        },
        prev = { loadListIndex(playIdx - 1) },
        next = { loadListIndex(playIdx + 1) },
        tap = { toggleControls() },
        seekStart = {
            userSeeking = true
            handler.removeCallbacks(hideControlsRunnable)
        },
        seekCommit = { fraction ->
            userSeeking = false
            seekToLogical((fraction * uiState.durationMs).toLong())
            scheduleHide()
        },
        speed = { showSpeedPanel() },
        cycleSpeed = { cycleSpeed() },
        subtitle = { showSubtitlePanel() },
        aspect = { cycleResize() },
        pip = { enterPictureInPictureIfPossible() },
        episodes = { showEpisodeSheet() },
        moreAction = { action -> onMoreAction(action) },
        sleepSeg = { index ->
            val preset = SLEEP_PRESETS[index]
            if (preset == -2) showCustomSleepPicker() else sleep.apply(preset)
        },
        autoNext = { on ->
            autoNext = on
            uiPrefs.edit().putBoolean(PREF_AUTOPLAY_NEXT, on).apply()
            syncMoreState()
        },
        background = { on -> applyBackgroundAudio(on) },
        loop = { mode ->
            loopMode = mode
            uiPrefs.edit().putString("player_loop", mode).apply()
            syncMoreState()
        },
        mirror = { on -> applyMirror(on) },
        setting = { group, value -> applyPlayerSetting(group, value) },
        pickEpisode = { i -> loadListIndex(i) },
        toggleEpisodeOrder = { toggleEpisodeOrder() },
        closeLandSheet = { closeLandSheet() },
        closeLandEpisodes = { toggleLandEpisodes(false) },
        toggleExpanded = { applyDetailCollapsed(detailState.expanded, true) },
    )

    /** 选集正序 / 倒序:只改展示顺序,播放下标与续播键都不变。 */
    private fun toggleEpisodeOrder() {
        uiState.episodeOrder = nextEpisodeOrder(uiState.episodeOrder)
        uiPrefs.edit().putString("player_episode_order", uiState.episodeOrder).apply()
    }

    // ---------- 配置与布局 ----------

    /** 宿主在 onConfigurationChanged 时调用:旋屏不重建,这里重排视频区。 */
    fun onConfigurationChanged(newConfig: Configuration) {
        updateVideoSize()
    }

    /** 竖屏/横屏切换(阶段5b):尺寸由 Compose 按屏宽算,这里只处理系统栏、浮层与 inset。 */
    private fun updateVideoSize() {
        // 竖屏内容置于系统栏之下,横屏全屏沉浸
        WindowCompat.setDecorFitsSystemWindows(activity.window, !isLandscape())
        uiState.pip = host.isInPipMode()
        // 两个右侧浮层只在横屏有意义:切回竖屏前先收起,避免面板残留在另一套布局里
        if (uiState.landEpisodesOpen) toggleLandEpisodes(false)
        if (uiState.landSheetOpen) closeLandSheet()
        if (isLandscape()) {
            setControlsShown(true)
            applyImmersion(false)
        } else {
            setControlsShown(false)
            applyImmersion(true)
        }
        // 手势区高度补进横屏底栏,否则进度条会被系统手势条压住
        applyBottomBarInsets()
        // 选集按钮只在横屏且有多集时出现(竖屏藏在下方内容区)
        updateEpisodeButtonVisibility()
    }

    /**
     * 把手势/导航区高度交给 Compose 底栏。
     * 横屏全屏用了 decorFitsSystemWindows=false,布局会延伸到手势条下面,
     * 底栏固定 8dp 的 paddingBottom 不够,进度条/按钮会被系统手势条压住;
     * 这里按真实 WindowInsets 写进 [PlayerUiState.bottomInsetPx],由 `PlayerBottomBar`
     * 叠到 paddingBottom 上(保留 8dp 视觉留白),旋转/进入横屏都会重算。
     */
    private fun applyBottomBarInsets() {
        val decor = activity.window.decorView
        decor.post {
            val insets = decor.rootWindowInsets ?: return@post
            val nav = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(
                    WindowInsets.Type.navigationBars() or WindowInsets.Type.mandatorySystemGestures()
                ).bottom
            } else {
                @Suppress("DEPRECATION") insets.stableInsetBottom
            }
            uiState.bottomInsetPx = nav
        }
    }

    private fun isLandscape(): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // ---------- 控制层显隐 ----------

    /**
     * 控制层可见性的唯一写入口(阶段4):先写状态再落到 View。
     * 之后整块控制层搬进 Compose 时只需读 [PlayerUiState.showControls]。
     */
    private fun setControlsShown(shown: Boolean) {
        uiState.showControls = shown
    }

    private fun showControls() {
        if (!isLandscape()) return
        setControlsShown(true)
        applyImmersion(false)
        scheduleHide()
    }

    private fun hideControls() {
        if (!isLandscape()) return
        // 选集面板还开着时不隐藏控制层(否则找不到关闭入口)
        if (uiState.landEpisodesOpen || uiState.landSheetOpen) return
        setControlsShown(false)
    }

    private fun scheduleHide() {
        if (!isLandscape()) return
        // 面板打开期间暂停自动隐藏,关闭后再恢复
        if (uiState.landEpisodesOpen || uiState.landSheetOpen) return
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, HIDE_DELAY)
    }

    /** 全屏时隐藏系统栏;竖屏恢复显示。 */
    private fun applyImmersion(showBars: Boolean) {
        if (isLandscape()) setSystemBarsVisible(showBars)
    }

    /** 控制层隐藏时全屏沉浸(隐藏状态栏/导航栏),显示时恢复。 */
    private fun setSystemBarsVisible(visible: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val c = activity.window.insetsController ?: return
            if (visible) {
                c.show(WindowInsets.Type.systemBars())
            } else {
                c.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            activity.window.decorView.systemUiVisibility = if (visible) {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            } else {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            }
        }
    }

    private fun toggleControls() {
        if (!isLandscape()) return
        if (uiState.showControls) hideControls() else showControls()
    }

    // ---------- 后台播放(前台服务 + 通知) ----------

    /**
     * 「后台播放」开关:开启后切后台/锁屏时不停播,由 [PlaybackService] 把进程提升为前台
     * 并显示一条可暂停/关闭的通知;关闭时立即收掉服务。
     */
    private fun applyBackgroundAudio(on: Boolean) {
        bgAudio = on
        uiPrefs.edit().putBoolean(PREF_BACKGROUND, on).apply()
        uiState.backgroundAudio = on
        if (on) syncMoreState()
        if (!on) stopBackgroundPlayback()
    }

    /** Activity 进入 onPause:此刻应用仍可见,是启动 mediaPlayback 前台服务最稳妥的时机。 */
    fun onPause() {
        if (bgShouldKeepPlaying(bgAudio, host.isInPipMode(), player?.playWhenReady == true)) {
            startBackgroundPlayback()
        }
    }

    private fun startBackgroundPlayback() {
        PlaybackService.controls = BackgroundPlaybackControls(
            title = { uiState.title.ifBlank { "正在播放" } },
            isPlaying = { player?.isPlaying == true },
            onToggle = { togglePlay() },
            onStop = { bgStopPlayback() },
        )
        runCatching { PlaybackService.start(context) }
    }

    private fun stopBackgroundPlayback() {
        runCatching { PlaybackService.stop(context) }
    }

    private fun bgStopPlayback() {
        player?.pause()
        updatePlayIcon()
        stopBackgroundPlayback()
    }

    private fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        updatePlayIcon()
        if (isLandscape()) showControls()
    }

    private fun updatePlayIcon() {
        uiState.playing = player?.isPlaying == true
    }

    private fun updateProgress() {
        val p = player ?: return
        val dur = logicalDuration()
        val pos = logicalPosition()
        uiState.positionMs = pos
        uiState.durationMs = dur
        // 竖屏详情区的进度条同样读状态;拖动期间不覆盖,免得指针被拉回
        detailState.positionMs = pos
        detailState.durationMs = dur
    }

    // ---------- 媒体装载 ----------

    private fun buildMediaItem(url: String, sub: String?): MediaItem {
        val builder = MediaItem.Builder().setUri(url)
        sub?.let {
            try {
                builder.setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(it))
                            // 服务端 /api/subtitle/content 统一输出 WebVTT;file:// 本地字幕按扩展名判断
                            .setMimeType(
                                if (it.startsWith("file:")) when (it.substringAfterLast('.', "").lowercase()) {
                                    "vtt" -> "text/vtt"
                                    "ass", "ssa" -> "text/x-ssa"
                                    else -> "application/x-subrip"
                                } else "text/vtt"
                            )
                            .setLanguage("zh")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                    )
                )
            } catch (_: Exception) { }
        }
        return builder.build()
    }

    // ---------- 播放列表 ----------

    private fun setupPlaylistButtons() {
        // 上一集/下一集只在多集时出现(横屏中央控制行)
        uiState.showPrevNext = playlist.size > 1
        updateEpisodeButtonVisibility()
    }

    /** 切到播放列表第 i 集:本地缓存/转码/原流 + 服务端字幕 + 每集独立续播。 */
    private fun loadListIndex(i: Int) {
        if (i < 0 || i >= playlist.size) return
        val (vp, name) = playlist[i]
        playIdx = i
        playbackKey = vp
        playbackFallbacks = 0
        forceTranscode = false
        // 切集后"播完本集"睡眠作废
        sleep.onEpisodeChanged()
        updateTitleWithIndex(name)
        refreshEpisodes()
        loadIntro()
        // B5:续播位置从内存缓存取,避免切集时主线程查库。
        val resume = PlaybackStore.positionCached(vp)
        host.scope.launch {
            val sub = withContext(Dispatchers.IO) { findSubFor(vp) }
            subTracks.clear()
            prepareMedia(vp, resume, sub)
            host.scope.launch {
                val remote = withContext(Dispatchers.IO) {
                    runCatching { client.getPlayback(vp) }.getOrNull()
                }
                if (remote != null && remote.positionMs > resume) seekToLogical(remote.positionMs)
            }
            showControls()
        }
    }

    private fun findSubFor(vp: String): String? {
        if (vp.startsWith(VAULT_PREFIX)) return null
        val tracks = try { client.subtitles(vp) } catch (_: Exception) { return null }
        if (tracks.isEmpty()) return null
        // 评审 P2:字幕开关 / 语言选择以前每集都回到默认,用户每集都要重选一次。
        val pref = uiPrefs.getString(PREF_SUBTITLE, "") ?: ""
        if (pref == "off") return null
        val pick = (if (pref.isNotBlank()) tracks.firstOrNull { subtitleKey(it) == pref } else null)
            ?: tracks.firstOrNull { it.lang.startsWith("zh") } ?: tracks.first()
        return try { client.absoluteUrl(pick.url) } catch (_: Exception) { null }
    }

    /** 字幕轨的稳定标识(语言 + 名称 + 标签),用于跨集记住用户的选择。 */
    private fun subtitleKey(t: SubtitleTrack): String = "${t.lang}|${t.name}|${t.label}"

    private fun updateTitleWithIndex(name: String) {
        // playIdx < 0(单文件、未定位到列表项)时不显示 n/N 前缀,避免出现「0/72」
        uiState.title = if (playIdx >= 0) playerTitle(name, playIdx, playlist.size) else name
        detailState.title = name
    }

    // ---------- 选集列表 ----------

    private fun refreshEpisodes() {
        // 列表与标题都由 Compose 渲染:只更新状态,滚动定位交给列表自己
        uiState.episodes = playlist
        uiState.episodeIndex = playIdx
    }

    /** 选集:横屏从右侧滑出面板;竖屏用底部弹层。 */
    private fun showEpisodeSheet() {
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
    private fun toggleLandEpisodes(show: Boolean) {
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
    private fun updateEpisodeButtonVisibility() {
        uiState.showEpisodes = playlist.size > 1 && isLandscape()
    }

    // ---------- 简介 ----------

    private fun loadIntro() {
        if (introLoading) return
        if (playbackKey.startsWith(VAULT_PREFIX)) {
            detailState.intro = ""
            updateQualityLabel(null)
            return
        }
        introLoading = true
        host.scope.launch {
            val info = withContext(Dispatchers.IO) {
                try { client.info(playbackKey) } catch (_: Exception) { null }
            }
            introLoading = false
            detailState.intro = buildIntroText(info)
            // 横屏左下角清晰度标签(用 /api/info 的分辨率估算)
            updateQualityLabel(info)
        }
    }

    /** 用视频分辨率估算清晰度标签(4K/1080P/720P…),拿不到就显示"自动"。 */
    private fun updateQualityLabel(info: FileInfo?) {
        val h = info?.height ?: 0
        uiState.quality = when {
            h >= 2000 -> "4K"
            h >= 1000 -> "1080P"
            h >= 700 -> "720P"
            h > 0 -> "${h}P"
            else -> "自动"
        }
    }

    private fun buildIntroText(info: FileInfo?): String {
        val lines = mutableListOf<String>()
        lines.add("路径：${(info?.path ?: "").ifBlank { playbackKey }}")
        val size = if (info != null && info.size > 0) info.size else introSizeFallback()
        lines.add("大小：${if (size > 0) fmtSize(size) else "未知"}")
        if (info != null && info.width > 0 && info.height > 0) {
            lines.add("分辨率：${info.width}×${info.height}")
        }
        if (info != null && info.duration > 0) {
            lines.add("时长：${formatClock((info.duration * 1000).toLong())}")
        }
        if (!info?.videoCodec.isNullOrBlank()) {
            val audio = info.audioCodec
            lines.add("编码：${info.videoCodec}${if (audio.isNotBlank()) " / $audio" else ""}")
        }
        lines.add("服务器：${serverLabel()}")
        return lines.joinToString("\n")
    }

    /** /api/info 失败时用离线登记表里的大小兜底。 */
    private fun introSizeFallback(): Long = OfflineStore.cachedSize(playbackKey)

    private fun serverLabel(): String {
        val base = ServerConfig.baseUrl.trim()
        return base.ifBlank { "未连接" }
    }

    /** A-17:体积文案只有一份实现 —— 见 [FileFormat.size]。 */
    private fun fmtSize(bytes: Long): String = FileFormat.size(bytes)

    // ---------- 面板 ----------

    private fun updateSpeedButton() {
        uiState.speed = speedLabel(speeds[speedIdx])
    }

    /** 倍速持久化:面板选中与顶栏循环都写入 player_speed,下次进播放页恢复。 */
    private fun persistSpeed(speed: Float) {
        uiPrefs.edit().putFloat(PREF_SPEED, speed).apply()
    }

    /** 恢复倍速(默认 1.0x;面板可选 0.5~2.0,非法值回退 1.0x)并立即应用到播放器。 */
    private fun restoreSpeed() {
        val saved = uiPrefs.getFloat(PREF_SPEED, 1f)
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - saved) < 0.001f }
        speedIdx = if (idx >= 0) idx else speeds.indexOf(1f).coerceAtLeast(0)
        player?.setPlaybackSpeed(speeds[speedIdx])
        updateSpeedButton()
    }

    /** 顶栏「当前倍速」chip:1.0 → 1.25 → 1.5 → 2.0 → 1.0(循环外的倍速回到 1.0)。 */
    private fun cycleSpeed() {
        val p = player ?: return
        val next = nextCycleSpeed(p.playbackParameters.speed)
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - next) < 0.001f }
        if (idx >= 0) speedIdx = idx
        p.setPlaybackSpeed(next)
        persistSpeed(next)
        updateSpeedButton()
        toast(activity.getString(R.string.player_speed_toast, speedLabel(next)))
    }

    /** 倍速面板:0.5 / 0.75 / 1.0 / 1.25 / 1.5 / 2.0,玻璃面板选中态列表(替代 AlertDialog 单选)。 */
    private fun showSpeedPanel() {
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
    private fun showSubtitlePanel() {
        handler.removeCallbacks(hideControlsRunnable)
        if (!subsLoaded) {
            subsLoaded = true
            host.scope.launch {
                val tracks = withContext(Dispatchers.IO) {
                    try { client.subtitles(playbackKey) } catch (_: Exception) { emptyList() }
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
                try { client.absoluteUrl(track.url) == currentSubtitleUrl } catch (_: Exception) { false }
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
                uiPrefs.edit().putString(PREF_SUBTITLE, "off").apply()
                applySubtitle(null)
            } else {
                val track = subTracks.getOrNull(index - 1)
                val url = try { track?.let { client.absoluteUrl(it.url) } } catch (_: Exception) { null }
                track?.let { uiPrefs.edit().putString(PREF_SUBTITLE, subtitleKey(it)).apply() }
                applySubtitle(url)
            }
            dismissPlayerSheets()
        },
        )
    }

    /** 音轨面板(评审 P2):多音轨视频可以切音轨;只对当前播放项生效,换集自动清除。 */
    private fun showAudioTrackPanel() {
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
    private fun audioTrackLabel(format: androidx.media3.common.Format, ordinal: Int): String {
        val name = format.label?.takeIf { it.isNotBlank() }
            ?: format.language?.takeIf { it.isNotBlank() && it != "und" }
        val channels = if (format.channelCount > 0) " · ${format.channelCount}ch" else ""
        return (name ?: activity.getString(R.string.player_audio_track_ordinal, ordinal)) + channels
    }

    /** 画中画(评审 P2):按 Home 离开时自动进小窗,而不是把播放丢到后台。 */
    fun onUserLeaveHintEnterPip() {
        if (!host.supportsPip() || host.isInPipMode()) return
        val p = player ?: return
        if (!p.isPlaying) return
        enterPictureInPictureIfPossible()
    }

    private fun applySubtitle(sub: String?) {
        val p = player ?: return
        currentSubtitleUrl = sub
        val pos = p.currentPosition.coerceAtLeast(0)
        // 评审 P1:prepare() 之后 isPlaying 恒为 false,以前直接读它会让「换字幕」把正在播的视频暂停。
        // 必须先记住播放意图,再重建 MediaItem。
        val wasPlaying = p.isPlaying
        p.setMediaItem(buildMediaItem(currentMediaUrl, sub), pos)
        p.prepare()
        p.playWhenReady = wasPlaying
    }

    /** 把「更多」面板的状态(定时/连播/循环/镜像)同步给 Compose 侧。 */
    private fun syncMoreState() {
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
    private fun showMorePanel() {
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
    private fun showPortraitMoreSheet() {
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
                            val preset = SLEEP_PRESETS[index]
                            if (preset == -2) {
                                showCustomSleepPicker()
                            } else {
                                sleep.apply(preset)
                            }
                            syncMoreState()
                        },
                        onAutoNext = { on ->
                            autoNext = on
                            uiPrefs.edit().putBoolean(PREF_AUTOPLAY_NEXT, on).apply()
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
    private fun onMoreAction(action: PlayerMoreAction) {
        // 竖屏先收起弹窗再开二级面板,避免叠两层
        if (!isLandscape()) dismissPlayerSheets()
        when (action) {
            PlayerMoreAction.SPEED -> showSpeedPanel()
            PlayerMoreAction.SUBTITLE -> showSubtitlePanel()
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
    private fun openLandSheet() {
        // 互斥:选集面板开着就先收起,两块浮层不会叠在一起
        if (uiState.landEpisodesOpen) toggleLandEpisodes(false)
        uiState.landSheetOpen = true
        // 面板开着时暂停控制层自动隐藏,并保证控制层可见(关闭入口在面板里)
        handler.removeCallbacks(hideControlsRunnable)
        setControlsShown(true)
    }

    /** 关闭横屏右侧面板(滑出动画在 Compose 侧,内容下次打开时重建)。 */
    private fun closeLandSheet(animate: Boolean = true) {
        if (!uiState.landSheetOpen) return
        uiState.landSheetOpen = false
        if (player?.isPlaying == true) scheduleHide()
    }

    /** 收起当前打开的任意玻璃面板(竖屏 BottomSheet / 横屏右侧面板)。 */
    private fun dismissPlayerSheets() {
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
    private fun padForNavIfNeeded(v: View) {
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
    private fun ComposeView.installHostOwners() {
        // 播放页宿主是 PlayerActivity(ComponentActivity),三种 owner 它都实现了
        val owner = activity as? ComponentActivity ?: return
        setViewTreeLifecycleOwner(owner)
        setViewTreeViewModelStoreOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
    }

    /** 取窗口底部导航 / 手势区高度(px);拿不到 insets 时返回 0。 */
    private fun navBottomPx(v: View): Int {
        val insets = v.rootWindowInsets ?: return 0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        } else {
            @Suppress("DEPRECATION") insets.stableInsetBottom
        }
    }

    /** 二级单选面板(倍速 / 字幕):竖屏 Compose 玻璃弹层,横屏仍走右侧面板 + XML 行。 */
    // ---------- 播放设置(1.8.65) ----------

    /** 竖屏玻璃卡 / 横屏右侧面板共用的设置入口。 */
    private fun showSettingsSheet() {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            uiState.landSheet.showSettings { group, value -> applyPlayerSetting(group, value) }
            openLandSheet()
            return
        }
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
    private fun applyPlayerSetting(group: Int, value: Int) {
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
    private fun applySubtitleStyle() {
        if (!::view.isInitialized) return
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

    private fun showOptionSheet(title: String, options: List<String>, selected: Int, emptyHint: String? = null, onPick: (Int) -> Unit) {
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
    private fun showCustomSleepPicker() {
        val base = if (sleep.minutes in 1..1439) sleep.minutes else 0
        android.app.TimePickerDialog(context, { _, hour, minute ->
            sleep.apply(hour * 60 + minute)
            syncMoreState()
        }, base / 60, base % 60, true).show()
    }

    /** 进入横屏全屏(B 站式):切横屏、隐藏系统栏、显示控制层。 */
    private fun enterFullscreen() {
        locked = true
        host.requestOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        showHint("横屏播放")
    }

    /** 退出横屏回竖屏详情页。 */
    private fun exitFullscreen() {
        locked = false
        host.requestOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
    }

    /** 锁定/恢复横屏(沿用 v1.5 的旋转锁定能力)。 */
    private fun toggleRotationLock() {
        locked = !locked
        host.requestOrientation(if (locked) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        })
        showHint(if (locked) "已锁定横屏" else "已恢复自动旋转")
    }

    private fun cycleResize() {
        resizeIdx = (resizeIdx + 1) % resizeModes.size
        view.resizeMode = resizeModes[resizeIdx]
        val label = when (resizeIdx) { 0 -> "适应"; 1 -> "裁剪"; else -> "拉伸" }
        uiState.aspect = label
        showHint("画面:$label")
    }

    // ---------- 更多面板开关的持久化与竖屏详情折叠 ----------

    /** 恢复更多面板的开关/分段与竖屏「简介」折叠状态(linnas_ui)。 */
    private fun restoreUiPrefs() {
        // 自动连播:新键 player_autoplay_next;旧键 player_autonext 只在首次升级时兼容读取
        autoNext = if (uiPrefs.contains(PREF_AUTOPLAY_NEXT)) {
            uiPrefs.getBoolean(PREF_AUTOPLAY_NEXT, true)
        } else {
            uiPrefs.getBoolean(PREF_AUTOPLAY_NEXT_LEGACY, true)
        }
        // 选集顺序:正序 / 倒序(默认正序),只影响展示
        uiState.episodeOrder = uiPrefs.getString("player_episode_order", EPISODE_ORDER_ASC)
            ?: EPISODE_ORDER_ASC
        loopMode = uiPrefs.getString("player_loop", "none") ?: "none"
        applyMirror(uiPrefs.getBoolean("player_mirror", false))
        // 后台播放:新键 player_background;旧键 player_bg_audio 兼容读取后由 applyBackgroundAudio 迁到新键
        applyBackgroundAudio(
            if (uiPrefs.contains(PREF_BACKGROUND)) {
                uiPrefs.getBoolean(PREF_BACKGROUND, false)
            } else {
                uiPrefs.getBoolean(PREF_BACKGROUND_LEGACY, false)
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
    private fun applyMirror(on: Boolean) {
        mirror = on
        view.scaleX = if (on) -1f else 1f
        uiPrefs.edit().putBoolean("player_mirror", on).apply()
        uiState.mirror = on
    }

    /** 竖屏「简介」折叠:收起 meta + 简介区,状态持久化(展开/收起不改变详情区冻结高度)。 */
    private fun applyDetailCollapsed(collapsed: Boolean, animate: Boolean) {
        uiPrefs.edit().putBoolean("player_detail_collapsed", collapsed).apply()
        detailState.expanded = !collapsed
    }

    // ---------- 按钮 ----------

    private fun supportsPip(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /**
     * 按真实视频宽高比构建 PiP 参数(夹紧到系统允许区间),SDK31+ 开启自动进入与无缝缩放。
     * API 26 以下没有 PictureInPictureParams.Builder,lint 看不到 `supportsPip()` 里的版本判断,
     * 所以在入口处再显式守一次(同时让调用点必须处理 null)。
     */
    private fun pipParams(): PictureInPictureParams? {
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

    private fun enterPictureInPictureIfPossible() {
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

    private fun seekBy(p: ExoPlayer, delta: Long) {
        val dur = logicalDuration()
        val target = (logicalPosition() + delta).coerceAtLeast(0L)
        seekToLogical(if (dur > 0) target.coerceAtMost(dur) else target)
        updateProgress()
        scheduleHide()
    }

    // ---------- 手势 ----------

    /** C③:手势控制器只通过回调触碰播放器,识别与换算逻辑在 PlayerGestureController/PlayerGestureMath。 */
    private fun buildGestureController(): PlayerGestureController =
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
    private fun startLongPressSpeed() {
        val p = player ?: return
        if (longPressing) return
        longPressing = true
        longPressSpeed = p.playbackParameters.speed
        val boost = settings.longPressFactor
        p.setPlaybackSpeed(boost)
        showHint("%.1fx 倍速播放".format(boost))
    }

    private fun endLongPressSpeed() {
        if (longPressing) {
            longPressing = false
            player?.setPlaybackSpeed(longPressSpeed)
        }
    }

    private fun currentBrightness(): Float {
        val lp = activity.window.attributes
        return if (lp.screenBrightness >= 0f) lp.screenBrightness else 0.5f
    }

    private fun setBrightness(v: Float) {
        val lp = activity.window.attributes
        lp.screenBrightness = v
        activity.window.attributes = lp
    }

    private fun showHint(text: String) {
        uiState.hint = text
        handler.removeCallbacks(hideHint)
        handler.postDelayed(hideHint, 900)
    }

    private val hideHint = Runnable { uiState.hint = null }


    private fun toast(msg: String) = host.toast(msg)

    // ---------- 播放错误与外部打开 ----------

    /**
     * 播放失败提示:改用玻璃面板(标题 + 说明 + 「重试 / 用其他播放器打开」),
     * 和倍速/字幕/更多同一套样式;横屏时同样从右侧滑出,不再弹系统 AlertDialog。
     */
    private fun showPlaybackError(error: PlaybackException) {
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
        val navPx = mutableStateOf(0)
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

    private fun retryPlayback() {
        val p = player ?: return
        val url = currentMediaUrl
        if (url.isBlank()) return
        val position = p.currentPosition.coerceAtLeast(0)
        p.setMediaItem(buildMediaItem(url, currentSubtitleUrl), position)
        p.prepare()
        p.playWhenReady = true
        showControls()
    }

    private fun openExternalPlayer() {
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

    // ---------- 画中画 ----------

    // 画中画只由用户主动点「画中画」开启(1.8.82):此前离开播放页会自动进小窗,
    // 在「退出去继续听」与「直接切到别处」两种习惯下都很打扰,已按反馈移除自动进入。

    /** 宿主在 onPictureInPictureModeChanged 时调用。 */
    fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        uiState.pip = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            hideControls()
            setControlsShown(false)
        } else {
            updateVideoSize()
            showControls()
            if (shouldRestorePlay) player?.play()
            // 用户把画中画拖到「取消」时不会回到前台:稍后确认仍未恢复就停播并结束,避免后台一直响
            handler.postDelayed(pipCloseCheck, 400)
        }
    }

    /** 画中画被「拖到取消 / 点关闭」兜底:回调顺序因厂商而异,延迟确认后若仍未回前台就不再后台出声。 */
    private val pipCloseCheck = Runnable {
        if (shouldPauseAfterPipDismiss(
                inPip = host.isInPipMode(),
                pageResumed = isPageResumed(),
                finishing = activity.isFinishing || activity.isDestroyed,
            ).not()
        ) return@Runnable
        val p = player
        if (p != null && bgAudio && p.playWhenReady) {
            // 开了后台播放:转交进程级持有者,页面可以安全结束
            transferToBackground(p)
        } else {
            p?.pause()
            updatePlayIcon()
        }
        host.finishAndRemoveTask()
    }

    /** 页面是否仍在前台(RESUMED)。用于区分「小窗被关掉」与「小窗还原回全屏」。 */
    private fun isPageResumed(): Boolean =
        (activity as? androidx.lifecycle.LifecycleOwner)
            ?.lifecycle?.currentState
            ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true

    /** 宿主在 onNewIntent 时调用(单实例复用:先存旧进度,再切到新视频)。 */
    fun onNewIntent(intent: Intent) {
        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank() || url == currentMediaUrl) return
        // 单实例复用:先把旧进度存好,再把播放器切到新视频(修复"点新视频仍播画中画旧片")
        player?.let { _ ->
            PlaybackStore.saveAsync(context, playbackKey, logicalPosition(), logicalDuration())
            saveProgressToServer(logicalPosition(), logicalDuration(), true)
        }
        switchMedia(intent, url)
    }

    private fun switchMedia(intent: Intent, url: String) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        val vpath = intent.getStringExtra(EXTRA_VPATH) ?: url
        subtitleUrl = intent.getStringExtra(EXTRA_SUB)
        playlist = parsePlaylist(intent.getStringExtra(EXTRA_PLAYLIST))
        playIdx = intent.getIntExtra(EXTRA_PLAY_INDEX, -1)
        startPosition = intent.getLongExtra(EXTRA_START, 0L)
        if (startPosition <= 0) startPosition = PlaybackStore.positionCached(vpath)
        updateTitleWithIndex(title)
        prepareMedia(vpath, startPosition, subtitleUrl)
        refreshEpisodes()
        updateVideoSize()
        updateSpeedButton()
        showControls()
    }

    // ---------- 生命周期 ----------

    /** 宿主在 onStart 时调用。 */
    fun onStart() {
        leavingPage = false
        // 回到前台:后台播放的保活服务与通知都可以收掉了
        stopBackgroundPlayback()
        if (player != null) {
            handler.post(uiRunnable)
            handler.postDelayed(saveProgressRunnable, 5000)
            // 评审 P1:onStop 摘掉了睡眠定时器的 tick,回前台必须重挂,否则「切后台再回来」定时永久失效。
            sleep.resumeTicking()
            if (!host.isInPipMode()) showControls()
        }
    }

    /** 宿主在 onStop 时调用。 */
    fun onStop() {
        handler.removeCallbacks(uiRunnable)
        handler.removeCallbacks(hideControlsRunnable)
        sleep.cancel()
        if (transferred) {
            // 播放器已转交后台持有者并已在通知里挂着,这里不要再动服务控制器,
            // 否则会把通知的「关闭」绑回即将销毁的页面。
        } else if (!host.isInPipMode()) {
            handler.removeCallbacks(saveProgressRunnable)
            if (bgShouldKeepPlaying(bgAudio, false, player?.playWhenReady == true)) {
                // 后台播放:不暂停,交给前台服务保活并继续写进度
                startBackgroundPlayback()
                handler.postDelayed(saveProgressRunnable, 5000)
            } else {
                player?.pause()
            }
        } else {
            handler.removeCallbacks(saveProgressRunnable)
            handler.postDelayed(saveProgressRunnable, 5000)
            // 画中画仍在则继续播;若小窗已被关闭,这个检查会暂停并结束页面
            handler.postDelayed(pipCloseCheck, 800)
        }
        player?.let { _ -> PlaybackStore.saveAsync(context, playbackKey, logicalPosition(), logicalDuration()); saveProgressToServer(logicalPosition(), logicalDuration(), true) }
    }

    /** 宿主在 onDestroy 时调用。 */
    fun onDestroy() {
        // 面板都挂在 Activity 上,销毁前必须收掉,否则会泄漏窗口/动画
        moreSheet?.dismiss()
        moreSheet = null
        sheetPanel?.dismiss()
        sheetPanel = null
        // 右侧面板的滑出动画在 Compose 侧,窗口销毁时随组合一起释放
        handler.removeCallbacks(saveProgressRunnable)
        handler.removeCallbacks(uiRunnable)
        handler.removeCallbacks(hideControlsRunnable)
        sleep.cancel()
        handler.removeCallbacks(pipCloseCheck)
        player?.let { _ -> PlaybackStore.saveAsync(context, playbackKey, logicalPosition(), logicalDuration()); saveProgressToServer(logicalPosition(), logicalDuration(), true) }
        if (transferred) {
            // 播放器已交给 DetachedPlayer + 前台服务,页面销毁不能停掉它
            player = null
        } else {
            stopBackgroundPlayback()
            player?.release()
            player = null
        }
    }

    // ---------- 返回键 ----------

    /**
     * 左上角「退出」(竖屏) / 返回键落到页面出口时调用。
     * 后台播放开着且正在播时不销毁播放器,改为把任务退到后台继续出声
     * (通知栏可暂停/继续/关闭,点通知回到播放页);否则正常结束播放页。
     */
    private fun exitPlayerPage() {
        leavingPage = true
        val p = player
        if (p != null && bgShouldKeepPlaying(bgAudio, host.isInPipMode(), p.playWhenReady)) {
            transferToBackground(p)
        }
        try { activity.finish() } catch (_: Exception) { }
    }

    /**
     * 「后台播放」开着时退出播放页:把播放器从视图上摘下来、交给进程级持有者,
     * 由前台服务维持播放;页面照常 finish 回到上一页,不再把整个 Task 推到后台。
     */
    private fun transferToBackground(p: Player) {
        if (transferred) return
        transferred = true
        runCatching {
            DetachedPlayer.title = uiState.title
            view.player = null
            p.removeListener(playerListener)
            saveProgressToServer(logicalPosition(), logicalDuration(), true)
            DetachedPlayer.hold(p)
            val ctx = appContext
            PlaybackService.controls = BackgroundPlaybackControls(
                title = { DetachedPlayer.title.ifBlank { "正在播放" } },
                isPlaying = { DetachedPlayer.peek()?.isPlaying == true },
                onToggle = {
                    DetachedPlayer.peek()?.let { if (it.isPlaying) it.pause() else it.play() }
                    PlaybackService.refresh(ctx)
                },
                onStop = {
                    runCatching { DetachedPlayer.release() }
                    runCatching { PlaybackService.stop(ctx) }
                },
            )
            PlaybackService.start(ctx)
        }
    }

    /** 返回键统一处理:面板开着先关面板,再退全屏/页面,画中画收小窗。 */
    fun handleBack(): Boolean {
        return when {
            uiState.landSheetOpen -> { closeLandSheet(); true }
            uiState.landEpisodesOpen -> { toggleLandEpisodes(false); true }
            isLandscape() -> { exitFullscreen(); true }
            host.isInPipMode() -> { activity.finish(); true }
            // 竖屏返回:播放中优先收进画中画小窗(可拖动/缩放),而非直接退出
            supportsPip() && player?.isPlaying == true -> {
                shouldRestorePlay = false
                enterPictureInPictureIfPossible()
                true
            }
            else -> { exitPlayerPage(); true }
        }
    }

    // ---------- 进度与转码 ----------

    /** 把进度同步到服务端（跨设备续播）；仅同步虚拟路径，离线/本地播放跳过。 */
    private fun saveProgressToServer(position: Long, duration: Long, force: Boolean = false) {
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
    private fun logicalPosition(): Long {
        val p = player ?: return 0L
        return (if (transcodeMode) transcodeBaseMs else 0L) + p.currentPosition.coerceAtLeast(0L)
    }

    private fun logicalDuration(): Long {
        val p = player ?: return 0L
        return if (transcodeMode && mediaDurationMs > 0) mediaDurationMs else p.duration.coerceAtLeast(0L)
    }

    /**
     * 统一装载媒体。转码格式把续播/跳转起点拼进 ?t=,让服务端从该处起转,
     * 客户端再按 transcodeBaseMs 把内部位置映射回完整时间轴。
     */
    /** 选集缩略图:保险箱条目走服务端保险箱缩略图接口,其余走普通缩略图。 */
    private fun thumbUrlFor(vp: String): String {
        if (!vp.startsWith(VAULT_PREFIX)) return client.thumbUrl(vp, 240)
        val vt = VaultSession.token()
        return if (vt.isNullOrBlank()) "" else client.vaultThumbUrl(vt, vp.removePrefix(VAULT_PREFIX), 240)
    }

    /** 保险箱条目的播放直链(键为 `vault:相对路径`)。 */
    private fun vaultUrlFor(vp: String): String =
        client.vaultRawUrl(VaultSession.token().orEmpty(), vp.removePrefix(VAULT_PREFIX))

    private fun prepareMedia(
        vp: String,
        startMs: Long,
        sub: String?,
        ignoreLocal: Boolean = false,
        force: Boolean = false,
    ) {
        val p = player ?: return
        // 评审 P2:换视频时清掉音轨覆盖,否则上一集选的音轨会串到本集。
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverrides().build()
        playbackKey = vp
        currentSubtitleUrl = sub
        transcodeMode = false
        transcodeBaseMs = 0L
        mediaDurationMs = 0L
        val wantTranscode = force || forceTranscode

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
            val local = if (ignoreLocal) null else OfflineStore.localFileCached(context, vp).also {
                if (it != null) OfflineStore.touchAsync(context, vp)
            }
            when {
                local != null -> "file://" + local.absolutePath
                ext in TRANS_CODE || wantTranscode -> {
                    transcodeMode = true
                    val tSec = if (startMs > 1000) startMs / 1000 else 0L
                    transcodeBaseMs = tSec * 1000
                    localSeek = startMs - transcodeBaseMs
                    loadMediaDuration(vp)
                    client.streamUrl(vp, tSec, forceTranscode = wantTranscode)
                }
                else -> client.rawUrl(vp)
            }
        }
        p.setMediaItem(buildMediaItem(currentMediaUrl, sub))
        p.prepare()
        if (localSeek > 0) p.seekTo(localSeek)
        p.playWhenReady = true
        updateProgress()
    }

    /**
     * 播放错误自动兜底:先原地重试一次;本地缓存失败改在线;直连失败改强制转码。
     * 返回 false 表示已无可用兜底,交给界面报错。
     */
    private fun tryPlaybackFallback(): Boolean {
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
    private fun loadMediaDuration(vp: String) {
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
    private fun seekToLogical(targetMs: Long) {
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

    private fun reloadTranscode(targetMs: Long) {
        if (transcodeReloading) return
        val p = player ?: return
        val vp = playbackKey
        if (vp.isBlank()) return
        transcodeReloading = true
        val wasPlaying = p.isPlaying
        val tSec = targetMs / 1000
        transcodeBaseMs = tSec * 1000
        currentMediaUrl = client.streamUrl(vp, tSec, forceTranscode = forceTranscode)
        p.setMediaItem(buildMediaItem(currentMediaUrl, currentSubtitleUrl))
        p.prepare()
        val local = targetMs - transcodeBaseMs
        if (local > 0) p.seekTo(local)
        p.playWhenReady = wasPlaying
        transcodeReloading = false
        updateProgress()
    }

    private val saveProgressRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (p.isPlaying) {
                // 走异步写入:原来这里是 runBlocking 写 Room,等于每 5 秒在主线程
                // 阻塞一次 SQLite,正好压在进度条动画与手势响应上。
                PlaybackStore.saveAsync(context, playbackKey, logicalPosition(), logicalDuration())
                saveProgressToServer(logicalPosition(), logicalDuration())
            }
            handler.postDelayed(this, 5000)
        }
    }

    private val uiRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    // 选集面板打开期间不自动隐藏控制层(否则面板关不掉)
    private val hideControlsRunnable = Runnable {
        if (uiState.landEpisodesOpen || uiState.landSheetOpen) return@Runnable
        if (uiState.landSheetOpen) return@Runnable
        if (player?.isPlaying == true) hideControls()
    }

    // deviceHeaders():同包顶层函数(LinNasClient.kt)读取共享设备身份头,直接调用,无需私有包装。
}

/**
 * 切后台时是否保持播放:仅当「后台播放」开启、播放器仍要播、且不在画中画时。
 * 画中画有自己的保活路径(onStop 里单独处理),抽成纯函数便于单测。
 */
/** 小窗被关掉(而非还原为全屏)后是否该停播:不在小窗、页面不再前台、且没有正在结束。 */
/** 保险箱条目的播放键前缀:后面拼保险箱内相对路径(不含会话串,可安全持久化)。 */
internal const val VAULT_PREFIX = "vault:"

internal fun shouldPauseAfterPipDismiss(inPip: Boolean, pageResumed: Boolean, finishing: Boolean): Boolean =
    !inPip && !pageResumed && !finishing

internal fun bgShouldKeepPlaying(bgAudio: Boolean, inPip: Boolean, playWhenReady: Boolean): Boolean =
    bgAudio && !inPip && playWhenReady
