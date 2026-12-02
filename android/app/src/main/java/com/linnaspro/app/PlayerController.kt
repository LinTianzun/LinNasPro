package com.linnaspro.app

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.core.view.WindowCompat
import androidx.core.widget.NestedScrollView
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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.player.BackgroundPlaybackControls
import com.linnaspro.app.player.PlaybackService
import com.linnaspro.app.ui.player.PlayerBottomBar
import com.linnaspro.app.ui.player.PlayerMoreAction
import com.linnaspro.app.ui.player.PlayerMoreSheet
import com.linnaspro.app.ui.player.PlayerOptionSheet
import com.linnaspro.app.ui.player.PlayerTopBar
import com.linnaspro.app.ui.player.PlayerUiState
import com.linnaspro.app.ui.player.playerTitle
import com.linnaspro.app.ui.player.sleepCustomLabel
import com.linnaspro.app.ui.player.sleepSegmentIndex
import com.linnaspro.app.ui.player.speedLabel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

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
    }

    // ---------- 播放器与视图 ----------

    private var player: ExoPlayer? = null

    /**
     * 播放器布局根视图(C1b 阶段0)。由宿主 inflate 后传入 [bind],
     * 控制器所有 findViewById 走这棵子树而非 Activity decorView,
     * 使 Compose `setContent` + `AndroidView` 宿主与原 `setContentView` 行为一致。
     */
    private lateinit var rootView: View

    private lateinit var view: PlayerView
    private lateinit var hintView: TextView
    private lateinit var videoContainer: View
    private lateinit var contentScroll: View
    private lateinit var episodeArea: View
    private lateinit var portraitVideoOverlay: View
    private lateinit var overlay: View
    private lateinit var btnPlay: ImageButton
    private lateinit var btnPortraitPlay: ImageButton
    private lateinit var seekBar: SeekBar
    private lateinit var tvPosP: TextView
    private lateinit var tvDurP: TextView
    private lateinit var audioManager: AudioManager
    private lateinit var landEpisodePanel: View
    private lateinit var landEpisodeScrim: View
    private lateinit var rvLandEpisodes: RecyclerView
    // 横屏右侧「更多/二级面板」容器(与选集面板同款玻璃样式,两者互斥)
    private lateinit var playerMorePanel: View
    private lateinit var playerMoreScrim: View
    private lateinit var playerMoreTitle: TextView
    private lateinit var playerMoreBody: ViewGroup
    private lateinit var detailBody: View
    private lateinit var tvDetailToggle: TextView
    private lateinit var imgDetailChevron: ImageView
    private var longPressSpeed = 1f
    private var longPressing = false

    /** C1b:Compose 覆盖层状态(阶段1 只有顶栏标题)。 */
    private val uiState = PlayerUiState()

    /** linnas_ui:更多面板的开关/分段与竖屏详情折叠状态都存在这里。 */
    private val uiPrefs by lazy { context.getSharedPreferences("linnas_ui", Context.MODE_PRIVATE) }
    private var autoNext = true              // 自动连播(播完自动下一集)
    private var loopMode = "none"            // 循环播放:single | list | none
    private var mirror = false               // 镜像翻转
    private var bgAudio = false              // 后台播放(切后台/锁屏继续出声)
    private var landEpisodesOpen = false     // 横屏选集面板是否打开(打开时暂停控制层自动隐藏)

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
    /** fitContentHeight 的宽度未就绪重试计数。 */
    private var contentFitRetries = 0
    private var introLoading = false

    // ---------- 睡眠定时 ----------
    private var sleepMinutes = 0       // 0 = 关
    private var sleepEndsAt = 0L       // 定时时刻(毫秒)
    private var sleepAtEnd = false     // 播完本集

    // ---------- 字幕轨 ----------
    private val subTracks = mutableListOf<SubtitleTrack>()
    private var subsLoaded = false

    // ---------- 播放列表 ----------
    private val client = LinNasProClient()
    private var playlist = emptyList<Pair<String, String>>() // (vpath, name)
    private var playIdx = -1

    // ---------- 更多 / 二级面板 ----------
    // 横屏右侧面板(与选集面板互斥):更多、倍速、字幕、播放错误都复用这块玻璃浮层
    private var landSheetOpen = false                   // 横屏右侧面板是否打开(打开时暂停控制层自动隐藏)
    private var moreSheet: BottomSheetDialog? = null    // 竖屏「更多」弹窗(内容较复杂,单独持有以便关闭)
    private var sheetPanel: BottomSheetDialog? = null   // 竖屏二级面板(倍速/字幕/播放错误)

    private val handler = Handler(Looper.getMainLooper())

    // ---------- 进度与界面刷新 ----------

    private var lastServerSave = 0L

    private var lastSeekPreview: Long? = null

    // ---------- 绑定 ----------

    /** 绑定视图与交互。替代原 onCreate 的播放器段落;由宿主 inflate 根视图后调用。 */
    fun bind(root: View, savedInstanceState: Bundle?): Boolean {
        rootView = root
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

        // 视图绑定
        view = rootView.findViewById(R.id.player_view)
        videoContainer = rootView.findViewById(R.id.videoContainer)
        contentScroll = rootView.findViewById(R.id.contentScroll)
        episodeArea = rootView.findViewById(R.id.episodeArea)
        portraitVideoOverlay = rootView.findViewById(R.id.portraitVideoOverlay)
        overlay = rootView.findViewById(R.id.playerOverlay)

        // C1b 阶段1:顶栏改由 Compose 渲染,控制器通过 uiState 驱动(标题/点击回调)
        rootView.findViewById<ComposeView>(R.id.player_top_bar).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme {
                    PlayerTopBar(
                        title = uiState.title,
                        onBack = { activity.finish() },
                        onMore = { showMorePanel() },
                        onExitFullscreen = { exitFullscreen() },
                    )
                }
            }
        }
        hintView = rootView.findViewById(R.id.gestureHint)
        btnPlay = rootView.findViewById(R.id.btn_play)
        btnPortraitPlay = rootView.findViewById(R.id.btn_portrait_play)
        seekBar = rootView.findViewById(R.id.player_seek)
        tvPosP = rootView.findViewById(R.id.tv_pos_p)
        tvDurP = rootView.findViewById(R.id.tv_dur_p)
        // 底栏(C1b 阶段2):进度条 / 时间 / 清晰度 / 画面比例 / 字幕 / 倍速 / 选集交给 Compose
        rootView.findViewById<ComposeView>(R.id.player_bottom_bar).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LinNasTheme {
                    PlayerBottomBar(
                        ui = uiState,
                        onSeekStart = {
                            userSeeking = true
                            handler.removeCallbacks(hideControlsRunnable)
                        },
                        onSeekCommit = { fraction ->
                            userSeeking = false
                            seekToLogical((fraction * uiState.durationMs).toLong())
                            scheduleHide()
                        },
                        onAspect = { cycleResize() },
                        onSubtitle = { showSubtitlePanel() },
                        onSpeed = { showSpeedPanel() },
                        onEpisodes = { showEpisodeSheet() },
                        onBarTap = { toggleControls() },
                    )
                }
            }
        }
        landEpisodePanel = rootView.findViewById(R.id.landEpisodePanel)
        landEpisodeScrim = rootView.findViewById(R.id.landEpisodeScrim)
        rvLandEpisodes = rootView.findViewById(R.id.rv_land_episodes)
        rvLandEpisodes.layoutManager = LinearLayoutManager(context)
        // 选集面板必须能关:关闭按钮 + 点面板外 scrim 都收起(原来只绑了按钮,面板一开容易退不出去)
        rootView.findViewById<View>(R.id.landEpisodeClose).setOnClickListener { toggleLandEpisodes(false) }
        landEpisodeScrim.setOnClickListener { toggleLandEpisodes(false) }
        // 横屏右侧「更多/二级面板」:关闭按钮 + 点面板外 scrim 都能收起
        playerMorePanel = rootView.findViewById(R.id.playerMorePanel)
        playerMoreScrim = rootView.findViewById(R.id.playerMoreScrim)
        playerMoreTitle = rootView.findViewById(R.id.playerMoreTitle)
        playerMoreBody = rootView.findViewById(R.id.playerMoreBody)
        playerMoreScrim.setOnClickListener { closeLandSheet() }
        rootView.findViewById<View>(R.id.playerMoreClose).setOnClickListener { closeLandSheet() }
        // 竖屏「简介」折叠条
        detailBody = rootView.findViewById(R.id.detailBody)
        tvDetailToggle = rootView.findViewById(R.id.tv_detail_toggle)
        imgDetailChevron = rootView.findViewById(R.id.img_detail_chevron)
        rootView.findViewById<View>(R.id.detailToggleRow).setOnClickListener {
            applyDetailCollapsed(detailBody.visibility != View.GONE, true)
        }
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // 标题
        rootView.findViewById<TextView>(R.id.tv_detail_title).text = title
        rootView.findViewById<TextView>(R.id.tv_detail_meta).text = "离线优先 · 自动连播 · 画中画"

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
            startPosition = PlaybackStore.position(context, playbackKey)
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

        p.addListener(object : Player.Listener {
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
                    PlaybackStore.clear(context, playbackKey)
                    saveProgressToServer(0, logicalDuration(), true)
                    when {
                        // 「播完本集」睡眠优先,触发后不再连播
                        sleepAtEnd -> {
                            sleepAtEnd = false
                            uiPrefs.edit().putInt("player_sleep", 0).apply()
                            p.pause()
                            host.toast("本集播放完毕，睡眠定时已触发")
                            showControls()
                        }
                        // 单集循环:从头再播
                        loopMode == "single" -> {
                            seekToLogical(0)
                            p.play()
                        }
                        // 列表循环:整张播放列表循环
                        loopMode == "list" -> {
                            if (playlist.size > 1) {
                                loadListIndex((playIdx.coerceAtLeast(0) + 1) % playlist.size)
                            } else {
                                seekToLogical(0)
                                p.play()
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
        })

        setupButtons(p)
        setupGestures()
        setupSeekBar(seekBar)

        // 初始布局:竖屏 16:9 / 横屏全屏
        updateVideoSize()
        loadIntro()
        updateSpeedButton()
        restoreUiPrefs()
        showControls()
        return true
    }

    // ---------- 配置与布局 ----------

    /** 宿主在 onConfigurationChanged 时调用:旋屏不重建,这里重排视频区。 */
    fun onConfigurationChanged(newConfig: Configuration) {
        updateVideoSize()
    }

    /** 竖屏视频区按 16:9 定高(不超过 235dp);横屏全屏沉浸并显示控制层。 */
    private fun updateVideoSize() {
        // 竖屏内容置于系统栏之下,横屏全屏沉浸
        WindowCompat.setDecorFitsSystemWindows(activity.window, !isLandscape())
        val params = videoContainer.layoutParams
        // 两个右侧浮层都是 videoContainer 的子视图:切回竖屏前必须先收起,
        // 否则它们会盖在只有 235dp 高的竖屏视频区上(控制层/面板残留)
        if (landEpisodesOpen) toggleLandEpisodes(false)
        if (landSheetOpen) closeLandSheet()
        if (isLandscape()) {
            params.height = ViewGroup.LayoutParams.MATCH_PARENT
            contentScroll.visibility = View.GONE
            episodeArea.visibility = View.GONE
            overlay.visibility = View.VISIBLE
            portraitVideoOverlay.visibility = View.GONE
            applyImmersion(false)
        } else {
            val w = context.resources.displayMetrics.widthPixels
            // 16:9 但封顶 235dp:控制层(顶栏 + 中央按钮 + 底部进度行/按钮行)定高约 240dp,
            // 视频区再高也不会更宽松;窄屏(如 360dp 宽)的 9/16 只有约 202dp,给个下限免得进度行被裁
            params.height = minOf(host.dp(235), (w * 9 / 16.0).toInt()).coerceAtLeast(host.dp(160))
            contentScroll.visibility = View.VISIBLE
            episodeArea.visibility = View.VISIBLE
            overlay.visibility = View.GONE
            portraitVideoOverlay.visibility = View.VISIBLE
            applyImmersion(true)
        }
        videoContainer.layoutParams = params
        // 手势区高度补进 bottomBar,否则横屏进度条会被系统手势条压住
        applyBottomBarInsets()
        // 竖屏重排详情区高度(选集为空时恢复占满)
        contentScroll.post { fitContentHeight() }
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
        overlay.post {
            val insets = overlay.rootWindowInsets ?: return@post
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

    private fun showControls() {
        if (!isLandscape()) return
        overlay.visibility = View.VISIBLE
        applyImmersion(false)
        scheduleHide()
    }

    private fun hideControls() {
        if (!isLandscape()) return
        // 选集面板还开着时不隐藏控制层(否则找不到关闭入口)
        if (landEpisodesOpen || landSheetOpen) return
        overlay.visibility = View.GONE
    }

    private fun scheduleHide() {
        if (!isLandscape()) return
        // 面板打开期间暂停自动隐藏,关闭后再恢复
        if (landEpisodesOpen || landSheetOpen) return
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
        if (overlay.visibility == View.VISIBLE) hideControls() else showControls()
    }

    // ---------- 后台播放(前台服务 + 通知) ----------

    /**
     * 「后台播放」开关:开启后切后台/锁屏时不停播,由 [PlaybackService] 把进程提升为前台
     * 并显示一条可暂停/关闭的通知;关闭时立即收掉服务。
     */
    private fun applyBackgroundAudio(on: Boolean) {
        bgAudio = on
        uiPrefs.edit().putBoolean("player_bg_audio", on).apply()
        uiState.backgroundAudio = on
        if (on) syncMoreState()
        if (::playerMoreBody.isInitialized) {
            playerMoreBody.findViewById<MaterialSwitch>(R.id.sw_bgaudio)?.isChecked = on
        }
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
        val playing = player?.isPlaying == true
        btnPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnPlay.contentDescription = if (playing) "暂停" else "播放"
        btnPortraitPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnPortraitPlay.contentDescription = if (playing) "暂停" else "播放"
    }

    private fun updateProgress() {
        val p = player ?: return
        val dur = logicalDuration()
        val pos = logicalPosition()
        val max = dur.toInt().coerceAtLeast(1)
        // 竖屏自己的 SeekBar 仍走 XML;横屏底栏由 Compose 读 uiState
        seekBar.max = max
        if (!userSeeking) seekBar.progress = pos.toInt().coerceIn(0, max)
        uiState.positionMs = pos
        uiState.durationMs = dur
        tvPosP.text = fmtTime(pos)
        tvDurP.text = fmtTime(dur)
    }

    private fun setupSeekBar(sb: SeekBar) {
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seek: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    tvPosP.text = fmtTime(progress.toLong())
                }
            }

            override fun onStartTrackingTouch(seek: SeekBar) {
                userSeeking = true
                handler.removeCallbacks(hideControlsRunnable)
            }

            override fun onStopTrackingTouch(seek: SeekBar) {
                userSeeking = false
                seekToLogical(seek.progress.toLong())
                scheduleHide()
            }
        })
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

    private fun parsePlaylist(json: String?): List<Pair<String, String>> {
        if (json.isNullOrBlank() || json == "[]") return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val vp = o.optString("vpath")
                if (vp.isBlank()) null else vp to o.optString("name", vp)
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun setupPlaylistButtons() {
        val hasList = playlist.size > 1
        rootView.findViewById<View>(R.id.btn_prev).visibility = if (hasList) View.VISIBLE else View.GONE
        rootView.findViewById<View>(R.id.btn_next).visibility = if (hasList) View.VISIBLE else View.GONE
        // 选集按钮:横屏才显示(竖屏用下方内容区的选集列表),且需要多集
        updateEpisodeButtonVisibility()
        rootView.findViewById<View>(R.id.btn_prev_p).visibility = if (hasList) View.VISIBLE else View.GONE
        rootView.findViewById<View>(R.id.btn_next_p).visibility = if (hasList) View.VISIBLE else View.GONE

        rootView.findViewById<View>(R.id.btn_prev).setOnClickListener { loadListIndex(playIdx - 1) }
        rootView.findViewById<View>(R.id.btn_next).setOnClickListener { loadListIndex(playIdx + 1) }
        rootView.findViewById<View>(R.id.btn_prev_p).setOnClickListener { loadListIndex(playIdx - 1) }
        rootView.findViewById<View>(R.id.btn_next_p).setOnClickListener { loadListIndex(playIdx + 1) }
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
        sleepAtEnd = false
        uiPrefs.edit().putInt("player_sleep", if (sleepMinutes > 0) sleepMinutes else 0).apply()
        updateTitleWithIndex(name)
        refreshEpisodes()
        loadIntro()
        val resume = PlaybackStore.position(context, vp)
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
        val tracks = try { client.subtitles(vp) } catch (_: Exception) { return null }
        if (tracks.isEmpty()) return null
        val pick = tracks.firstOrNull { it.lang.startsWith("zh") } ?: tracks.first()
        return try { client.absoluteUrl(pick.url) } catch (_: Exception) { null }
    }

    private fun updateTitleWithIndex(name: String) {
        // playIdx < 0(单文件、未定位到列表项)时不显示 n/N 前缀,避免出现「0/72」
        uiState.title = if (playIdx >= 0) playerTitle(name, playIdx, playlist.size) else name
        rootView.findViewById<TextView>(R.id.tv_detail_title).text = name
    }

    // ---------- 选集列表 ----------

    private fun refreshEpisodes() {
        val header = rootView.findViewById<TextView>(R.id.tv_episode_header)
        header.text = if (playlist.isEmpty()) "选集" else "选集(${playlist.size})"
        val rv = rootView.findViewById<RecyclerView>(R.id.rv_episodes)
        rv.visibility = if (playlist.isEmpty()) View.GONE else View.VISIBLE
        rv.layoutManager = LinearLayoutManager(context)
        rv.adapter = EpisodeAdapter(playlist, playIdx) { i -> loadListIndex(i) }
        // 选集列表已在布局里放进独立的 episodeArea(自身滚动),
        // 滚动它只动选集列表,不会带动上方简介/标题。
        rv.isNestedScrollingEnabled = true
        applyEpisodeAreaVisibility()
        contentScroll.post { fitContentHeight() }
        // 打开就对齐到「正在播放」的那一集,长列表不用自己找
        if (playIdx in playlist.indices) rv.post { rv.scrollToPosition(playIdx) }
    }

    /**
     * 竖屏:详情区按内容收缩,把剩余高度留给选集,避免选集上方一大片空白。
     * 详情内容超过可用高度 62% 时才让 ScrollView 自身滚动。
     *
     * 高度一律按「简介收起」量:简介展开只让内容在 ScrollView 内部滚动,
     * 不改变上下两块的分界 —— 展开/收起时选集区不位移、不闪动(设计上互不影响)。
     */
    private fun fitContentHeight() {
        if (isLandscape()) return
        val scroll = contentScroll as? androidx.core.widget.NestedScrollView ?: return
        val child = scroll.getChildAt(0) ?: return
        val lp = scroll.layoutParams as? LinearLayout.LayoutParams ?: return
        // 没有选集:详情区占满剩余空间
        if (playlist.isEmpty()) {
            lp.height = 0
            lp.weight = 1f
            scroll.layoutParams = lp
            return
        }
        val parentH = (scroll.parent as? View)?.height ?: return
        if (scroll.width == 0 || parentH == 0) {
            // bind 早期还没量到宽度:等一次布局再量(有限重试,避免无谓的 post 循环)
            if (contentFitRetries < 8) {
                contentFitRetries++
                scroll.post { fitContentHeight() }
            }
            return
        }
        contentFitRetries = 0
        val detailWasVisible = detailBody.visibility != View.GONE
        if (detailWasVisible) detailBody.visibility = View.GONE
        child.measure(
            View.MeasureSpec.makeMeasureSpec(scroll.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val need = child.measuredHeight + scroll.paddingTop + scroll.paddingBottom
        if (detailWasVisible) detailBody.visibility = View.VISIBLE
        val maxH = (parentH * 0.62f).toInt()
        lp.weight = 0f
        lp.height = need.coerceAtMost(maxH).coerceAtLeast(host.dp(150))
        scroll.layoutParams = lp
    }

    /** 竖屏且有多集时才占位;没有选集或横屏时整块收起,把空间还给详情区。 */
    private fun applyEpisodeAreaVisibility() {
        episodeArea.visibility =
            if (!isLandscape() && playlist.isNotEmpty()) View.VISIBLE else View.GONE
    }

    /** 选集:横屏从右侧滑出面板;竖屏用底部弹层。 */
    private fun showEpisodeSheet() {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            toggleLandEpisodes(true)
            return
        }
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_player_sheet, null)
        content.findViewById<TextView>(R.id.sheet_title).text = "选集(${playlist.size})"
        val rv = content.findViewById<RecyclerView>(R.id.rv_sheet_episodes)
        // 竖屏弹层高度按屏幕算:列表本身可滚,但整块不能超过屏幕的 62%,
        // 否则底部抽屉的拖拽手势会抢走列表的滑动(表现为「只能看到前 5 集、滑不动」)。
        val maxH = (context.resources.displayMetrics.heightPixels * 0.62f).toInt()
        rv.layoutParams = rv.layoutParams.apply {
            height = (maxH - host.dp(96)).coerceAtLeast(host.dp(180))
        }
        rv.isNestedScrollingEnabled = true
        rv.layoutManager = LinearLayoutManager(context)
        rv.adapter = EpisodeAdapter(playlist, playIdx) { i -> loadListIndex(i) }

        val sheet = BottomSheetDialog(activity)
        sheet.setContentView(content)
        sheet.setOnDismissListener { if (player?.isPlaying == true) scheduleHide() }
        sheet.show()
        // 弹层直接展开到位,列表吃满可用高度;peekHeight 同步调高避免抽屉停在半屏。
        sheet.behavior.peekHeight = maxH
        sheet.behavior.skipCollapsed = true
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        if (playIdx in playlist.indices) rv.post { rv.scrollToPosition(playIdx) }
    }

    /**
     * v1.9:横屏右侧选集面板的显示/隐藏。
     * 打开:面板宽 min(300dp, 屏宽*42%)、铺一层可点关闭的 scrim、暂停控制层自动隐藏;
     * 关闭:面板滑出后 GONE,scrim 同时消失,恢复自动隐藏。
     */
    private fun toggleLandEpisodes(show: Boolean) {
        if (show) {
            // 与右侧「更多/二级面板」互斥:先收起它再开选集,两块浮层不会叠
            if (landSheetOpen) closeLandSheet(animate = false)
            landEpisodesOpen = true
            val panelW = minOf(host.dp(300), (context.resources.displayMetrics.widthPixels * 0.42f).toInt())
                .coerceAtLeast(host.dp(160))
            val lp = landEpisodePanel.layoutParams
            lp.width = panelW
            landEpisodePanel.layoutParams = lp
            rootView.findViewById<TextView>(R.id.landEpisodeTitle).text = "选集(${playlist.size})"
            rvLandEpisodes.adapter = EpisodeAdapter(playlist, playIdx, onDark = true) { i ->
                // 选完某一集自动收起面板
                toggleLandEpisodes(false)
                loadListIndex(i)
            }
            if (playIdx in playlist.indices) {
                rvLandEpisodes.post { rvLandEpisodes.scrollToPosition(playIdx) }
            }
            landEpisodeScrim.visibility = View.VISIBLE
            landEpisodePanel.visibility = View.VISIBLE
            if (UiMotion.enabled(host.context)) {
                landEpisodePanel.translationX = (panelW + host.dp(20)).toFloat()
                landEpisodePanel.animate().translationX(0f).setDuration(180).start()
            } else {
                // AND-UX-02:关闭动画时直接贴右显示
                landEpisodePanel.translationX = 0f
            }
            // 面板开着时暂停自动隐藏,并保证控制层可见(关闭按钮在面板里)
            handler.removeCallbacks(hideControlsRunnable)
            overlay.visibility = View.VISIBLE
        } else {
            landEpisodesOpen = false
            landEpisodeScrim.visibility = View.GONE
            val w = if (landEpisodePanel.width > 0) landEpisodePanel.width else host.dp(300)
            if (UiMotion.enabled(host.context)) {
                landEpisodePanel.animate().translationX((w + host.dp(20)).toFloat()).setDuration(160)
                    .withEndAction { landEpisodePanel.visibility = View.GONE }
                    .start()
            } else {
                landEpisodePanel.visibility = View.GONE
                landEpisodePanel.translationX = 0f
            }
            if (player?.isPlaying == true) scheduleHide()
        }
    }

    /** 选集按钮仅横屏且有多集时显示(竖屏隐藏在下方内容区)。 */
    private fun updateEpisodeButtonVisibility() {
        uiState.showEpisodes = playlist.size > 1 && isLandscape()
    }

    private inner class EpisodeAdapter(
        private val items: List<Pair<String, String>>,
        private val selected: Int,
        private val onDark: Boolean = false,   // 横屏半透明深色面板固定白字
        private val onPick: (Int) -> Unit,
    ) : RecyclerView.Adapter<EpisodeAdapter.VH>() {

        inner class VH(val root: View) : RecyclerView.ViewHolder(root) {
            val index: TextView = root.findViewById(R.id.ep_index)
            val name: TextView = root.findViewById(R.id.ep_name)
            val badge: TextView = root.findViewById(R.id.ep_badge)
            val thumb: ImageView = root.findViewById(R.id.ep_thumb)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false))

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val ctx = holder.itemView.context
            val cur = position == selected
            holder.index.text = (position + 1).toString()
            holder.name.text = items[position].second
            holder.badge.visibility = if (cur) View.VISIBLE else View.GONE
            // 「播放中」这一行额外加粗,长列表里一眼能定位当前集
            holder.name.setTypeface(null, if (cur) Typeface.BOLD else Typeface.NORMAL)
            // 选集封面缩略图(服务端 ffmpeg 抽帧)
            val vp = items[position].first
            holder.thumb.load(client.thumbUrl(vp, 240)) {
                crossfade(true)
                placeholder(R.drawable.bg_player_action)
                error(R.drawable.bg_player_action)
            }
            if (onDark) {
                // 半透明深色面板固定白字,不随浅色主题变成黑字
                holder.name.setTextColor(if (cur) Color.parseColor("#FFFFFF") else Color.parseColor("#E6FFFFFF"))
                holder.index.setTextColor(if (cur) Color.parseColor("#FFFFFF") else Color.parseColor("#80FFFFFF"))
                holder.badge.setTextColor(Color.parseColor("#F2F2F7"))
            } else {
                holder.name.setTextColor(
                    if (cur) ThemeColors.color(ctx, R.attr.lPrimary) else ThemeColors.text(ctx)
                )
                holder.index.setTextColor(
                    if (cur) ThemeColors.color(ctx, R.attr.lPrimary) else ThemeColors.textDim(ctx)
                )
            }
            holder.root.setOnClickListener { onPick(position) }
        }
    }

    // ---------- 简介 ----------

    private fun loadIntro() {
        if (introLoading) return
        introLoading = true
        host.scope.launch {
            val info = withContext(Dispatchers.IO) {
                try { client.info(playbackKey) } catch (_: Exception) { null }
            }
            introLoading = false
            val tv = rootView.findViewById<TextView>(R.id.tv_intro) ?: return@launch
            tv.text = buildIntroText(info)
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
            lines.add("时长：${fmtTime((info.duration * 1000).toLong())}")
        }
        if (!info?.videoCodec.isNullOrBlank()) {
            val audio = info.audioCodec
            lines.add("编码：${info.videoCodec}${if (audio.isNotBlank()) " / $audio" else ""}")
        }
        lines.add("服务器：${serverLabel()}")
        return lines.joinToString("\n")
    }

    /** /api/info 失败时用离线登记表里的大小兜底。 */
    private fun introSizeFallback(): Long =
        try { OfflineStore.get(context, playbackKey)?.size ?: 0L } catch (_: Exception) { 0L }

    private fun serverLabel(): String {
        val base = ServerConfig.baseUrl.trim()
        return base.ifBlank { "未连接" }
    }

    private fun fmtSize(bytes: Long): String {
        val v = bytes.toDouble()
        return when {
            v >= (1L shl 30) -> String.format(Locale.US, "%.2f GB", v / (1L shl 30))
            v >= (1L shl 20) -> String.format(Locale.US, "%.1f MB", v / (1L shl 20))
            v >= (1L shl 10) -> String.format(Locale.US, "%.1f KB", v / (1L shl 10))
            else -> "$bytes B"
        }
    }

    // ---------- 面板 ----------

    private fun updateSpeedButton() {
        uiState.speed = speedLabel(speeds[speedIdx])
    }

    /** 倍速面板:0.5 / 0.75 / 1.0 / 1.25 / 1.5 / 2.0,玻璃面板选中态列表(替代 AlertDialog 单选)。 */
    private fun showSpeedPanel() {
        handler.removeCallbacks(hideControlsRunnable)
        val labels = speeds.map { speedLabel(it) }
        showOptionSheet("倍速播放", labels, speedIdx) { i ->
            speedIdx = i
            player?.setPlaybackSpeed(speeds[i])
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
        showOptionSheet("字幕", labels, checked) { index ->
            if (index == 0) {
                applySubtitle(null)
            } else {
                val track = subTracks.getOrNull(index - 1)
                val url = try { track?.let { client.absoluteUrl(it.url) } } catch (_: Exception) { null }
                applySubtitle(url)
            }
            dismissPlayerSheets()
        }
    }

    private fun applySubtitle(sub: String?) {
        val p = player ?: return
        currentSubtitleUrl = sub
        val pos = p.currentPosition.coerceAtLeast(0)
        p.setMediaItem(buildMediaItem(currentMediaUrl, sub), pos)
        p.prepare()
        p.playWhenReady = p.isPlaying
    }

    /** 应用定时关闭(分钟;0=关闭,-1=播完本集)。状态写 linnas_ui,下次进页面沿用。 */
    private fun applySleepOption(minutes: Int) {
        handler.removeCallbacks(sleepRunnable)
        sleepAtEnd = minutes == -1
        sleepMinutes = if (minutes == -1) 0 else minutes
        sleepEndsAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L
        uiPrefs.edit().putInt("player_sleep", if (sleepAtEnd) -1 else sleepMinutes).apply()
        if (sleepMinutes > 0) {
            handler.postDelayed(sleepRunnable, minOf(sleepEndsAt - System.currentTimeMillis(), 15_000L))
            host.toast("${sleepMinutes} 分钟后自动暂停")
        } else if (sleepAtEnd) {
            host.toast("本集播放完毕后暂停")
        } else {
            host.toast("已关闭睡眠定时")
        }
        syncMoreState()
    }

    /** 定时关闭状态 → 「更多」面板的选中段(-1 表示「播完本集」,此时没有段被选中)。 */
    private fun sleepSegIndex(): Int = sleepSegmentIndex(sleepAtEnd, sleepMinutes)

    /** 把「更多」面板的状态(定时/连播/循环/镜像)同步给 Compose 侧。 */
    private fun syncMoreState() {
        val seg = sleepSegIndex()
        uiState.sleepSeg = seg
        uiState.sleepCustomLabel = sleepCustomLabel(seg, sleepMinutes)
        uiState.autoNext = autoNext
        uiState.loopMode = loopMode
        uiState.mirror = mirror
        uiState.backgroundAudio = bgAudio
    }

    /**
     * 「更多」面板入口:横竖屏共用同一份内容(buildMoreContent),只是承载容器不同。
     * 竖屏 = 底部 BottomSheetDialog;横屏 = 右侧滑出的 playerMorePanel(与选集面板同款)。
     */
    private fun showMorePanel() {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            openLandSheet("更多") { body -> attachMoreContent(body) }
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
                    PlayerMoreSheet(
                        ui = uiState,
                        bottomInsetPx = navPx.value,
                        onAction = { action ->
                            // 竖屏先收起弹窗再开二级面板,避免叠两层
                            dismissPlayerSheets()
                            when (action) {
                                PlayerMoreAction.SPEED -> showSpeedPanel()
                                PlayerMoreAction.SUBTITLE -> showSubtitlePanel()
                                PlayerMoreAction.ASPECT -> cycleResize()
                                PlayerMoreAction.PIP -> enterPictureInPictureIfPossible()
                                PlayerMoreAction.EXTERNAL -> openExternalPlayer()
                                PlayerMoreAction.ROTATE -> toggleRotationLock()
                            }
                        },
                        onSleepSeg = { index ->
                            val preset = SLEEP_PRESETS[index]
                            if (preset == -2) {
                                showCustomSleepPicker(activity.window.decorView)
                            } else {
                                applySleepOption(preset)
                            }
                            syncMoreState()
                        },
                        onAutoNext = { on ->
                            autoNext = on
                            uiPrefs.edit().putBoolean("player_autonext", on).apply()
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
            // 压暗程度调低:面板本身已半透明,再叠默认 0.32 遮罩会显得像不透明的实心灰块
            window?.setDimAmount(0.12f)
            setOnDismissListener { moreSheet = null; if (player?.isPlaying == true) scheduleHide() }
        }
        moreSheet?.show()
    }

    /** 横屏右侧面板承载「更多」:容器已有玻璃背景,清掉弹层自己的玻璃底/外边距,并隐藏底部把手。 */
    private fun attachMoreContent(body: ViewGroup) {
        val content = buildMoreContent()
        body.addView(content)
        content.background = null
        content.layoutParams = android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        content.findViewById<View>(R.id.more_handle)?.visibility = View.GONE
    }

    /**
     * 构建「更多」面板内容(横竖屏共用):
     * 图标入口(3 列 × 2 行)+ 定时关闭分段 + 开关行;状态全部真实生效并写 linnas_ui。
     */
    private fun buildMoreContent(): View {
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_player_more, null)

        // ---- 第一段:图标入口(3 列 × 2 行;每格 minWidth 64dp、高 64dp、相邻水平间距 12dp) ----
        val grid = content.findViewById<LinearLayout>(R.id.more_grid)
        val entries = listOf(
            Triple(R.drawable.ic_player_speed, "倍速播放") { showSpeedPanel() },
            Triple(R.drawable.ic_player_subtitle, "字幕") { showSubtitlePanel() },
            Triple(R.drawable.ic_player_aspect, "画面比例") { cycleResize() },
            Triple(R.drawable.ic_player_pip, "画中画") { enterPictureInPictureIfPossible() },
            Triple(R.drawable.ic_player_external, "外部播放器") { openExternalPlayer() },
            Triple(R.drawable.ic_rotate, "锁定横屏") { toggleRotationLock() },
        )
        entries.chunked(3).forEach { rowItems ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                // 每行顶部/底部各 4dp:图标行整块与把手、与下一段都留出呼吸空间
                setPadding(0, host.dp(4), 0, host.dp(4))
            }
            rowItems.forEach { (iconRes, label, action) ->
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, host.dp(64))
                // 左右各 6dp:相邻两格之间恰好 12dp 水平间距
                lp.marginStart = host.dp(6)
                lp.marginEnd = host.dp(6)
                row.addView(moreCell(iconRes, label) {
                    // 竖屏先收起弹窗再开二级面板,避免叠两层;横屏 openLandSheet 原地换内容,不闪
                    if (!isLandscape()) dismissPlayerSheets()
                    action()
                }, lp)
            }
            grid.addView(row)
        }

        // ---- 第二段:定时关闭分段 ----
        val sleepIds = listOf(
            R.id.seg_sleep_off, R.id.seg_sleep_15, R.id.seg_sleep_30, R.id.seg_sleep_60, R.id.seg_sleep_custom,
        )
        sleepIds.forEachIndexed { i, id ->
            content.findViewById<TextView>(id).setOnClickListener {
                val preset = SLEEP_PRESETS[i]
                if (preset == -2) {
                    showCustomSleepPicker(content)
                } else {
                    applySleepOption(preset)
                    updateSleepSegment(content)
                }
            }
        }
        updateSleepSegment(content)

        // ---- 第三段:自动连播 ----
        val swAuto = content.findViewById<MaterialSwitch>(R.id.sw_autonext)
        swAuto.isChecked = autoNext
        swAuto.setOnCheckedChangeListener { _, checked ->
            autoNext = checked
            uiPrefs.edit().putBoolean("player_autonext", checked).apply()
        }
        content.findViewById<View>(R.id.more_row_autonext).setOnClickListener { swAuto.toggle() }

        // ---- 第四段:后台播放(切后台/锁屏继续放声音) ----
        val swBgAudio = content.findViewById<MaterialSwitch>(R.id.sw_bgaudio)
        swBgAudio.isChecked = bgAudio
        swBgAudio.setOnCheckedChangeListener { _, checked -> applyBackgroundAudio(checked) }
        content.findViewById<View>(R.id.more_row_bgaudio).setOnClickListener { swBgAudio.toggle() }

        // ---- 第五段:循环播放 ----
        val loopIds = listOf(
            R.id.seg_loop_single to "single",
            R.id.seg_loop_list to "list",
            R.id.seg_loop_none to "none",
        )
        loopIds.forEach { (id, mode) ->
            content.findViewById<TextView>(id).setOnClickListener {
                loopMode = mode
                uiPrefs.edit().putString("player_loop", mode).apply()
                updateLoopSegment(content)
            }
        }
        updateLoopSegment(content)

        // ---- 第六段:镜像翻转 ----
        val swMirror = content.findViewById<MaterialSwitch>(R.id.sw_mirror)
        swMirror.isChecked = mirror
        swMirror.setOnCheckedChangeListener { _, checked -> applyMirror(checked) }
        content.findViewById<View>(R.id.more_row_mirror).setOnClickListener { swMirror.toggle() }

        return content
    }

    /**
     * 通用玻璃面板构建器(替代原 AlertDialog 单选/提示弹窗):
     * build 往容器里追加行;竖屏装进底部玻璃弹层(panel_player_sheet),横屏装进右侧滑出的
     * playerMorePanel,保证倍速/字幕/播放失败这些二三级界面与「更多」的圆角、半透明、间距一致。
     */
    private fun showPlayerSheet(title: String, build: (LinearLayout) -> Unit) {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            openLandSheet(title) { body ->
                // 条目多/小屏时允许滚动,避免内容被面板高度裁掉
                val scroll = NestedScrollView(context)
                scroll.isVerticalScrollBarEnabled = false
                scroll.clipToPadding = false
                val list = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, host.dp(4), 0, host.dp(12))
                }
                build(list)
                scroll.addView(list, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                body.addView(scroll)
            }
        } else {
            // 竖屏弹窗不叠层:先把已开的收起
            moreSheet?.dismiss()
            moreSheet = null
            sheetPanel?.dismiss()
            sheetPanel = null
            val content = LayoutInflater.from(context).inflate(R.layout.panel_player_sheet, null)
            content.findViewById<TextView>(R.id.panel_sheet_title).text = title
            val body = content.findViewById<LinearLayout>(R.id.panel_sheet_body)
            build(body)
            content.findViewById<View>(R.id.panel_sheet_close).setOnClickListener {
                sheetPanel?.dismiss()
            }
            padForNavIfNeeded(content)
            sheetPanel = BottomSheetDialog(activity).apply {
                setContentView(content)
                // 与「更多」同一套做法:去掉默认白色背板,只留内容自带的深色玻璃圆角
                findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                    ?.setBackgroundColor(Color.TRANSPARENT)
                window?.setDimAmount(0.12f)
                setOnDismissListener { sheetPanel = null; if (player?.isPlaying == true) scheduleHide() }
            }
            sheetPanel?.show()
        }
    }

    /**
     * 打开横屏右侧面板(「更多」/倍速/字幕/播放错误共用):
     * 与选集面板互斥;width = min(340dp, 屏宽 44%),首次打开从右侧滑入 180ms。
     * 若面板已经开着(如「更多」→「倍速」),只原地换内容,不再滑一次,避免闪。
     */
    private fun openLandSheet(title: String, build: (ViewGroup) -> Unit) {
        // 互斥:选集面板开着就先收起,两块浮层不会叠在一起
        if (landEpisodesOpen) toggleLandEpisodes(false)
        val wasOpen = landSheetOpen
        landSheetOpen = true
        val panelW = minOf(host.dp(340), (context.resources.displayMetrics.widthPixels * 0.44f).toInt())
            .coerceAtLeast(host.dp(200))
        val lp = playerMorePanel.layoutParams
        lp.width = panelW
        playerMorePanel.layoutParams = lp
        playerMoreTitle.text = title
        playerMoreBody.removeAllViews()
        build(playerMoreBody)
        playerMoreScrim.visibility = View.VISIBLE
        playerMorePanel.visibility = View.VISIBLE
        if (wasOpen) {
            // 已经是打开状态:内容已换,保持贴右不动
            playerMorePanel.translationX = 0f
        } else {
            playerMorePanel.translationX = (panelW + host.dp(20)).toFloat()
            if (UiMotion.enabled(host.context)) {
                playerMorePanel.animate().translationX(0f).setDuration(180).start()
            } else {
                playerMorePanel.translationX = 0f
            }
        }
        // 面板开着时暂停控制层自动隐藏,并保证控制层可见(关闭入口在面板里)
        handler.removeCallbacks(hideControlsRunnable)
        overlay.visibility = View.VISIBLE
    }

    /** 关闭横屏右侧面板:滑出后 GONE 并清空内容(下次打开重建,状态总是最新的)。 */
    private fun closeLandSheet(animate: Boolean = true) {
        if (!landSheetOpen) return
        landSheetOpen = false
        playerMoreScrim.visibility = View.GONE
        playerMorePanel.animate().cancel()
        if (!animate || !UiMotion.enabled(host.context)) {
            playerMorePanel.visibility = View.GONE
            playerMoreBody.removeAllViews()
            if (player?.isPlaying == true) scheduleHide()
            return
        }
        val w = if (playerMorePanel.width > 0) playerMorePanel.width else host.dp(340)
        playerMorePanel.animate().translationX((w + host.dp(20)).toFloat()).setDuration(160)
            .withEndAction {
                playerMorePanel.visibility = View.GONE
                playerMoreBody.removeAllViews()
            }
            .start()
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
    private fun showOptionSheet(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
        handler.removeCallbacks(hideControlsRunnable)
        if (isLandscape()) {
            openLandSheet(title) { body ->
                val scroll = NestedScrollView(context)
                scroll.isVerticalScrollBarEnabled = false
                scroll.clipToPadding = false
                val list = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, host.dp(4), 0, host.dp(12))
                }
                options.forEachIndexed { i, label ->
                    list.addView(optionRow(label, i == selected) {
                        onPick(i)
                        dismissPlayerSheets()
                    }, optionRowParams())
                }
                scroll.addView(list, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                body.addView(scroll)
            }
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
                    PlayerOptionSheet(
                        title = title,
                        options = options,
                        selected = selected,
                        bottomInsetPx = navPx.value,
                        onPick = { i -> onPick(i) },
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
            window?.setDimAmount(0.12f)
            setOnDismissListener { sheetPanel = null; if (player?.isPlaying == true) scheduleHide() }
        }
        sheetPanel?.show()
    }

    /** 玻璃面板里的单选行:选中 = 白字加粗 + #22FFFFFF 圆角底,未选 = 60% 白。 */
    private fun optionRow(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            setPadding(host.dp(16), 0, host.dp(16), 0)
            isClickable = true
            isFocusable = true
            setTextColor(Color.parseColor(if (selected) "#FFFFFF" else "#99FFFFFF"))
            setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            background = ContextCompat.getDrawable(
                context,
                if (selected) R.drawable.bg_player_option_on else R.drawable.bg_ripple,
            )
            setOnClickListener { onClick() }
        }

    /** 单选行的布局参数:48dp 高、左右 12dp、行间 4dp(配合容器 4dp 上内边距 = 8dp 间距)。 */
    private fun optionRowParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(48)).apply {
            marginStart = host.dp(12)
            marginEnd = host.dp(12)
            topMargin = host.dp(4)
        }

    /** 玻璃面板里的操作按钮(重试 / 其他播放器):半透明白底、白字、44dp 高。 */
    private fun sheetButton(label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FFFFFF"))
            setTypeface(null, Typeface.BOLD)
            isClickable = true
            isFocusable = true
            background = ContextCompat.getDrawable(context, R.drawable.bg_player_button)
            setOnClickListener { onClick() }
        }

    /** 定时关闭选中态:选中段白字加粗 + 底部 2dp 下划线(bg_player_seg_on),未选 60% 白。 */
    private fun updateSleepSegment(root: View) {
        val ids = listOf(
            R.id.seg_sleep_off, R.id.seg_sleep_15, R.id.seg_sleep_30, R.id.seg_sleep_60, R.id.seg_sleep_custom,
        )
        val checked = when {
            sleepAtEnd -> -1
            sleepMinutes == 0 -> 0
            sleepMinutes == 15 -> 1
            sleepMinutes == 30 -> 2
            sleepMinutes == 60 -> 3
            sleepMinutes > 0 -> 4
            else -> 0
        }
        ids.forEachIndexed { i, id ->
            // 传入的 root 可能不是这份 XML(Compose 弹层只用来刷新 uiState),找不到就跳过
            val tv = root.findViewById<TextView>(id) ?: return@forEachIndexed
            val on = i == checked
            tv.setBackgroundResource(if (on) R.drawable.bg_player_seg_on else R.drawable.bg_player_seg)
            tv.setTextColor(if (on) Color.parseColor("#F2F2F7") else Color.parseColor("#99FFFFFF"))
            tv.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
        // 自定义段显示已选时长(h:mm),否则回到「自定义」
        root.findViewById<TextView>(R.id.seg_sleep_custom)?.text =
            if (checked == 4) String.format(Locale.US, "%d:%02d", sleepMinutes / 60, sleepMinutes % 60) else "自定义"
    }

    /** 循环播放三段文本:选中项白色加粗,未选 60% 白。 */
    private fun updateLoopSegment(root: View) {
        val pairs = listOf(
            R.id.seg_loop_single to "single",
            R.id.seg_loop_list to "list",
            R.id.seg_loop_none to "none",
        )
        pairs.forEach { (id, mode) ->
            val tv = root.findViewById<TextView>(id) ?: return@forEach
            val on = loopMode == mode
            tv.setTextColor(if (on) Color.parseColor("#FFFFFF") else Color.parseColor("#99FFFFFF"))
            tv.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    /** 自定义定时:系统时间选择器(24h),得到 h:mm 后换算成分钟。 */
    private fun showCustomSleepPicker(root: View) {
        val base = if (sleepMinutes in 1..1439) sleepMinutes else 0
        android.app.TimePickerDialog(context, { _, hour, minute ->
            applySleepOption(hour * 60 + minute)
            syncMoreState()
            updateSleepSegment(root)
        }, base / 60, base % 60, true).show()
    }

    /** 「更多」面板里的一格:图标 26dp + 12sp 单行文案,最小宽 64dp,图标与文字间距 6dp。 */
    private fun moreCell(iconRes: Int, label: String, action: () -> Unit): View {
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            // 3 列布局里每格至少 64dp,4~5 个字的入口(「外部播放器」)也放得开
            minimumWidth = host.dp(64)
            background = ContextCompat.getDrawable(context, R.drawable.bg_ripple)
            setOnClickListener { action() }
        }
        cell.addView(ImageView(context).apply {
            setImageResource(iconRes)
            setColorFilter(Color.parseColor("#E6FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(host.dp(26), host.dp(26))
        })
        cell.addView(TextView(context).apply {
            text = label
            textSize = 12f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#E6FFFFFF"))
            // 图标与文字垂直间距 6dp
            setPadding(0, host.dp(6), 0, 0)
        })
        return cell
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
        autoNext = uiPrefs.getBoolean("player_autonext", true)
        loopMode = uiPrefs.getString("player_loop", "none") ?: "none"
        applyMirror(uiPrefs.getBoolean("player_mirror", false))
        applyBackgroundAudio(uiPrefs.getBoolean("player_bg_audio", false))
        // 定时关闭:恢复上次选择并继续计时(状态真实生效)
        val savedSleep = uiPrefs.getInt("player_sleep", 0)
        when {
            savedSleep == -1 -> sleepAtEnd = true
            savedSleep > 0 -> {
                sleepMinutes = savedSleep
                sleepEndsAt = System.currentTimeMillis() + savedSleep * 60_000L
                handler.postDelayed(sleepRunnable, minOf(sleepEndsAt - System.currentTimeMillis(), 15_000L))
            }
        }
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

    /** 竖屏「简介」折叠:收起 meta + 简介区,150ms 过渡,状态持久化。 */
    private fun applyDetailCollapsed(collapsed: Boolean, animate: Boolean) {
        uiPrefs.edit().putBoolean("player_detail_collapsed", collapsed).apply()
        tvDetailToggle.text = if (collapsed) "简介 · 展开" else "简介 · 收起"
        // AND-UX-02:系统关闭动画时立即切终态(chevron 直接旋转到位)
        val motion = animate && UiMotion.enabled(host.context)
        imgDetailChevron.animate().rotation(if (collapsed) 90f else -90f)
            .setDuration(if (motion) 150 else 0).start()
        detailBody.animate().cancel()
        if (collapsed) {
            if (motion) {
                detailBody.animate().alpha(0f).setDuration(150).withEndAction {
                    detailBody.visibility = View.GONE
                    detailBody.alpha = 1f
                }.start()
            } else {
                detailBody.visibility = View.GONE
                detailBody.alpha = 1f
            }
        } else {
            detailBody.visibility = View.VISIBLE
            if (motion) {
                detailBody.alpha = 0f
                detailBody.animate().alpha(1f).setDuration(150).start()
            } else {
                detailBody.alpha = 1f
            }
        }
    }

    // ---------- 按钮 ----------

    private fun setupButtons(p: ExoPlayer) {
        rootView.findViewById<View>(R.id.btn_back_portrait).setOnClickListener { activity.finish() }
        // v1.8.0 横屏播放:竖屏点全屏 → 横屏沉浸;横屏点退出 → 回竖屏
        rootView.findViewById<View>(R.id.btn_fullscreen).setOnClickListener { enterFullscreen() }
        btnPlay.setOnClickListener { togglePlay() }
        btnPortraitPlay.setOnClickListener { togglePlay() }
        rootView.findViewById<MaterialButton>(R.id.btn_seek_back).setOnClickListener {
            seekBy(p, -10_000)
            showHint("快退 10 秒")
        }
        rootView.findViewById<MaterialButton>(R.id.btn_seek_fwd).setOnClickListener {
            seekBy(p, 10_000)
            showHint("快进 10 秒")
        }

        // 底栏(画面比例 / 字幕 / 倍速 / 选集)由 Compose PlayerBottomBar 渲染,见 bind()

        // 顶栏(返回 / 更多 / 退出全屏)由 Compose PlayerTopBar 渲染,见 bind()

        // 竖屏操作行
        rootView.findViewById<View>(R.id.act_speed).setOnClickListener { showSpeedPanel() }
        rootView.findViewById<View>(R.id.act_subtitle).setOnClickListener { showSubtitlePanel() }
        rootView.findViewById<View>(R.id.act_pip).setOnClickListener { enterPictureInPictureIfPossible() }
        rootView.findViewById<View>(R.id.act_more).setOnClickListener { showMorePanel() }
    }

    private fun supportsPip(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** 按真实视频宽高比构建 PiP 参数(夹紧到系统允许区间),SDK31+ 开启自动进入与无缝缩放。 */
    private fun pipParams(): PictureInPictureParams {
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
            b.setAutoEnterEnabled(true)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun enterPictureInPictureIfPossible() {
        if (!supportsPip()) { host.toast("当前设备不支持画中画"); return }
        if (host.isInPipMode()) {
            // 已在画中画:结束页面即关闭小窗(兼容性最好)
            try { activity.finish() } catch (_: Exception) { }
            return
        }
        try {
            host.enterPip(pipParams())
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

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        var downX = 0f
        var downY = 0f
        var startVol = 0
        var startBright = 0f
        var mode = 0 // 0 未判定 1 音量 2 亮度 3 水平拖动

        val gesture = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { downX = e.x; downY = e.y; mode = 0; return true }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isLandscape()) toggleControls() else togglePlay()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                togglePlay()
                return true
            }

            /** v1.8.1:长按视频临时 2 倍速,松手恢复原倍速。 */
            override fun onLongPress(e: MotionEvent) {
                val p = player ?: return
                if (longPressing) return
                longPressing = true
                longPressSpeed = p.playbackParameters.speed
                p.setPlaybackSpeed(2f)
                showHint("2.0x 倍速播放")
            }
        })

        videoContainer.setOnTouchListener { _, ev ->
            gesture.onTouchEvent(ev)
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y
                    startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    startBright = currentBrightness()
                    mode = 0
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    // v1.8.1:竖屏也支持左右滑动调进度(左右滑动优先于上下滑动)
                    if (!isLandscape() && abs(dx) <= abs(dy) && abs(dy) > 24) {
                        return@setOnTouchListener true
                    }
                    if (mode == 0) {
                        val half = videoContainer.width / 2f
                        if (abs(dx) > 12 && abs(dx) >= abs(dy)) {
                            mode = 3
                        } else if (abs(dy) > 24 && abs(dy) > abs(dx)) {
                            mode = if (downX < half) 2 else 1 // 左半亮度,右半音量
                        }
                    }
                    when (mode) {
                        1 -> { // 音量
                            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            val delta = (-dy / videoContainer.height * max).toInt()
                            val nv = (startVol + delta).coerceIn(0, max)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nv, 0)
                            showHint("音量 $nv / $max")
                        }
                        2 -> { // 亮度
                            val delta = (-dy / videoContainer.height * 1.0f)
                            val nb = (startBright + delta).coerceIn(0.01f, 1f)
                            setBrightness(nb)
                            showHint("亮度 ${(nb * 100).toInt()}%")
                        }
                        3 -> { // 水平拖动进度(松手生效)
                            val total = logicalDuration().coerceAtLeast(1)
                            val deltaMs = (dx / videoContainer.width * total).toLong()
                            val target = (logicalPosition() + deltaMs).coerceIn(0, total)
                            val deltaSec = deltaMs / 1000
                            // v1.8.1:提示同时给出目标时间与偏移量,滑动时一目了然
                            showHint("→ ${fmtTime(target)}  (${if (deltaSec >= 0) "+" else ""}$deltaSec 秒)")
                            lastSeekPreview = target
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (longPressing) {
                        longPressing = false
                        player?.setPlaybackSpeed(longPressSpeed)
                    }
                    if (mode == 3 && lastSeekPreview != null) {
                        seekToLogical(lastSeekPreview!!)
                        updateProgress()
                        lastSeekPreview = null
                    }
                    mode = 0
                    hintView.postDelayed({ hintView.visibility = View.GONE }, 700)
                    true
                }
            }
            true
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
        hintView.text = text
        hintView.visibility = View.VISIBLE
        hintView.removeCallbacks(hideHint)
        hintView.postDelayed(hideHint, 900)
    }

    private val hideHint = Runnable { hintView.visibility = View.GONE }

    private fun fmtTime(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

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
            PlaybackStore.save(context, playbackKey, logicalPosition(), logicalDuration())
        }
        dismissPlayerSheets()
        showPlayerSheet("播放失败") { body ->
            body.addView(TextView(context).apply {
                text = "${error.errorCodeName}。可重试，或改用其他播放器打开。"
                textSize = 13f
                setTextColor(Color.parseColor("#B3FFFFFF"))
                setLineSpacing(host.dp(3).toFloat(), 1f)
                setPadding(host.dp(16), host.dp(4), host.dp(16), host.dp(12))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            val buttons = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(host.dp(12), 0, host.dp(12), 0)
            }
            buttons.addView(sheetButton("重试") {
                dismissPlayerSheets()
                retryPlayback()
            }, LinearLayout.LayoutParams(0, host.dp(44), 1f).apply { marginEnd = host.dp(8) })
            // 「用其他播放器打开」会切走 App,先收起面板,回来时不会还挂着一个错误弹层
            buttons.addView(sheetButton("用其他播放器打开") {
                dismissPlayerSheets()
                openExternalPlayer()
            }, LinearLayout.LayoutParams(0, host.dp(44), 1f))
            body.addView(buttons, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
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

    /** 宿主在 onUserLeaveHint 时调用:离开时若有前台播放,自动进画中画小窗。 */
    fun onUserLeaveHint() {
        val p = player ?: return
        if (supportsPip() && p.isPlaying && p.playbackState != Player.STATE_ENDED) {
            shouldRestorePlay = false
            try { host.enterPip(pipParams()) } catch (_: Exception) { }
        }
    }

    /** 宿主在 onPictureInPictureModeChanged 时调用。 */
    fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        if (isInPictureInPictureMode) {
            hideControls()
            overlay.visibility = View.GONE
        } else {
            updateVideoSize()
            showControls()
            if (shouldRestorePlay) player?.play()
            // 用户把画中画拖到「取消」时不会回到前台:稍后确认仍未恢复就停播并结束,避免后台一直响
            handler.postDelayed(pipCloseCheck, 400)
        }
    }

    /** 画中画被「拖到取消」兜底:回调顺序因厂商而异,延迟确认后若仍未回前台就停播并结束。 */
    private val pipCloseCheck = Runnable {
        if (activity.isFinishing || activity.isDestroyed) return@Runnable
        if (!host.isInPipMode() && !host.isActive()) {
            player?.pause()
            host.finishAndRemoveTask()
        }
    }

    /** 宿主在 onNewIntent 时调用(单实例复用:先存旧进度,再切到新视频)。 */
    fun onNewIntent(intent: Intent) {
        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank() || url == currentMediaUrl) return
        // 单实例复用:先把旧进度存好,再把播放器切到新视频(修复"点新视频仍播画中画旧片")
        player?.let { _ ->
            PlaybackStore.save(context, playbackKey, logicalPosition(), logicalDuration())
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
        if (startPosition <= 0) startPosition = PlaybackStore.position(context, vpath)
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
        // 回到前台:后台播放的保活服务与通知都可以收掉了
        stopBackgroundPlayback()
        if (player != null) {
            handler.post(uiRunnable)
            handler.postDelayed(saveProgressRunnable, 5000)
            if (!host.isInPipMode()) showControls()
        }
    }

    /** 宿主在 onStop 时调用。 */
    fun onStop() {
        handler.removeCallbacks(uiRunnable)
        handler.removeCallbacks(hideControlsRunnable)
        handler.removeCallbacks(sleepRunnable)
        if (!host.isInPipMode()) {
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
        player?.let { _ -> PlaybackStore.save(context, playbackKey, logicalPosition(), logicalDuration()); saveProgressToServer(logicalPosition(), logicalDuration(), true) }
    }

    /** 宿主在 onDestroy 时调用。 */
    fun onDestroy() {
        // 面板都挂在 Activity 上,销毁前必须收掉,否则会泄漏窗口/动画
        moreSheet?.dismiss()
        moreSheet = null
        sheetPanel?.dismiss()
        sheetPanel = null
        // onDestroy 可能在 onCreate 中途异常时被调用,lateinit 视图要先判初始化
        if (::playerMorePanel.isInitialized) playerMorePanel.animate().cancel()
        handler.removeCallbacks(saveProgressRunnable)
        handler.removeCallbacks(uiRunnable)
        handler.removeCallbacks(hideControlsRunnable)
        handler.removeCallbacks(sleepRunnable)
        handler.removeCallbacks(pipCloseCheck)
        player?.let { _ -> PlaybackStore.save(context, playbackKey, logicalPosition(), logicalDuration()); saveProgressToServer(logicalPosition(), logicalDuration(), true) }
        stopBackgroundPlayback()
        player?.release()
        player = null
    }

    // ---------- 返回键 ----------

    /** 返回键统一处理:面板开着先关面板,再退全屏/页面,画中画收小窗。 */
    fun handleBack(): Boolean {
        return when {
            landSheetOpen -> { closeLandSheet(); true }
            landEpisodesOpen -> { toggleLandEpisodes(false); true }
            isLandscape() -> { exitFullscreen(); true }
            host.isInPipMode() -> { activity.finish(); true }
            // 竖屏返回:播放中优先收进画中画小窗(可拖动/缩放),而非直接退出
            supportsPip() && player?.isPlaying == true -> {
                shouldRestorePlay = false
                enterPictureInPictureIfPossible()
                true
            }
            else -> { activity.finish(); true }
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
    private fun prepareMedia(
        vp: String,
        startMs: Long,
        sub: String?,
        ignoreLocal: Boolean = false,
        force: Boolean = false,
    ) {
        val p = player ?: return
        playbackKey = vp
        currentSubtitleUrl = sub
        transcodeMode = false
        transcodeBaseMs = 0L
        mediaDurationMs = 0L
        val wantTranscode = force || forceTranscode

        val direct = vp.startsWith("http://") || vp.startsWith("https://") || vp.startsWith("file://")
        var localSeek = startMs.coerceAtLeast(0L)
        currentMediaUrl = if (direct) {
            vp
        } else {
            val ext = vp.substringAfterLast('.', "").lowercase()
            val local = if (ignoreLocal) null else OfflineStore.localFile(context, vp)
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
                PlaybackStore.save(context, playbackKey, logicalPosition(), logicalDuration())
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
        if (landEpisodesOpen || landSheetOpen) return@Runnable
        if (landSheetOpen) return@Runnable
        if (player?.isPlaying == true) hideControls()
    }

    // 睡眠定时检查
    private val sleepRunnable = object : Runnable {
        override fun run() {
            val remain = sleepEndsAt - System.currentTimeMillis()
            if (remain > 0L) {
                // 剩余时间只在「更多」弹窗打开时由分段控件展示,这里只需继续轮询
                handler.postDelayed(this, minOf(remain, 15_000L))
            } else {
                sleepEndsAt = 0L
                sleepMinutes = 0
                // 计时结束即取消,不再持久化,避免下次进页面又莫名暂停
                uiPrefs.edit().putInt("player_sleep", 0).apply()
                player?.pause()
                toast("睡眠定时已到，已暂停")
                showControls()
            }
        }
    }

    // deviceHeaders():同包顶层函数(LinNasClient.kt)读取共享设备身份头,直接调用,无需私有包装。
}

/**
 * 切后台时是否保持播放:仅当「后台播放」开启、播放器仍要播、且不在画中画时。
 * 画中画有自己的保活路径(onStop 里单独处理),抽成纯函数便于单测。
 */
internal fun bgShouldKeepPlaying(bgAudio: Boolean, inPip: Boolean, playWhenReady: Boolean): Boolean =
    bgAudio && !inPip && playWhenReady
