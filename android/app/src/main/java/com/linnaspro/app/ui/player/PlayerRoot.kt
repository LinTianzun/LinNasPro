package com.linnaspro.app.ui.player
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

import android.content.res.Configuration
import android.view.MotionEvent
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.linnaspro.app.R
import com.linnaspro.app.player.FilterKind
import androidx.compose.ui.res.stringResource

/**
 * 播放页根布局(C1b 阶段5b)。
 *
 * 阶段0 起 Compose 就是宿主根,但内部一直挂着一棵 `activity_player.xml`;
 * 阶段5b 把这棵 XML 的最后一层(视频区、竖屏浮层、横屏控制层、右侧面板)也搬进 Compose,
 * 只把 `#player_view`(media3 PlayerView)以 [AndroidView] 挂回来 —— 播放器控件由控制器持有,
 * 其余 UI 全部由状态驱动,`activity_player.xml` 因此删除。
 *
 * 竖屏 = 定高视频区 + 下方详情/选集([PlayerContentPane]);
 * 横屏 = 全屏视频 + 可显隐的控制层 + 右侧滑出的选集/更多面板。
 */
@Composable
fun PlayerRoot(
    ui: PlayerUiState,
    detail: PlayerDetailState,
    videoView: View,
    thumbUrlOf: (String) -> String,
    onVideoTouch: (MotionEvent) -> Boolean,
    onVideoSized: (Int, Int) -> Unit,
    actions: PlayerActions,
) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // 深色主题=纯黑;浅色主题=跟随浅色主题的页面底色(视频区仍是黑的)
    val pal = rememberPlayerPalette()
    Box(Modifier.fillMaxSize().background(pal.pageBg)) {
        if (landscape) {
            LandscapeRoot(ui, videoView, onVideoTouch, onVideoSized, actions)
        } else {
            PortraitRoot(ui, detail, videoView, thumbUrlOf, onVideoTouch, onVideoSized, actions)
        }
    }
}

// ---------- 竖屏 ----------

@Composable
private fun PortraitRoot(
    ui: PlayerUiState,
    detail: PlayerDetailState,
    videoView: View,
    thumbUrlOf: (String) -> String,
    onVideoTouch: (MotionEvent) -> Boolean,
    onVideoSized: (Int, Int) -> Unit,
    actions: PlayerActions,
) {
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 与原 updateVideoSize() 一致:16:9 但封顶 235dp,窄屏给 160dp 下限
            val videoHeight = minOf(235.dp, maxWidth * 9f / 16f).coerceAtLeast(160.dp)
            Box(Modifier.fillMaxWidth().height(videoHeight)) {
                VideoSurface(videoView, Modifier.fillMaxSize(), onVideoTouch, onVideoSized)
                if (!ui.pip) PortraitChrome(ui, actions)
                HintLayer(ui, actions.cancelVaultExport)
            }
        }
        PlayerContentPane(
            detail = detail,
            episodes = ui.episodes,
            episodeIndex = ui.episodeIndex,
            episodeOrder = ui.episodeOrder,
            thumbUrlOf = thumbUrlOf,
            onToggleOrder = actions.toggleEpisodeOrder,
            onToggleExpanded = actions.toggleExpanded,
            onSeekStart = actions.seekStart,
            onSeekCommit = actions.seekCommit,
            onSpeed = actions.speed,
            onSubtitle = actions.subtitle,
            onQuality = actions.quality,
            onFilter = actions.filter,
            onPip = actions.pip,
            onMore = actions.more,
            onPrev = actions.prev,
            onNext = actions.next,
            onPick = actions.pickEpisode,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 竖屏视频上的返回 / 中央播放 / 全屏(原 `portraitVideoOverlay`,画中画时隐藏)。 */
@Composable
private fun BoxScope.PortraitChrome(ui: PlayerUiState, actions: PlayerActions) {
    CircleIconButton(
        iconRes = R.drawable.ic_back,
        contentDescription = stringResource(R.string.action_back),
        size = 40.dp,
        padding = 9.dp,
        onClick = actions.back,
        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
    )
    CircleIconButton(
        iconRes = if (ui.playing) R.drawable.ic_pause else R.drawable.ic_play,
        contentDescription = stringResource(if (ui.playing) R.string.action_pause else R.string.action_play),
        size = 60.dp,
        padding = 16.dp,
        onClick = actions.togglePlay,
        modifier = Modifier.align(Alignment.Center),
    )
    // 当前倍速 chip + 全屏:竖屏视频区右上角,与横屏顶栏同款循环倍速入口
    Row(
        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerChip(
            text = stringResource(R.string.player_speed) + " " + ui.speed,
            onClick = actions.cycleSpeed,
            modifier = Modifier.padding(end = 4.dp),
            fill = Color(0x66000000),
        )
        CircleIconButton(
            iconRes = R.drawable.ic_player_fullscreen,
            contentDescription = stringResource(R.string.player_fullscreen_landscape),
            size = 40.dp,
            padding = 9.dp,
            onClick = actions.enterFullscreen,
        )
    }
}

// ---------- 横屏 ----------

@Composable
private fun LandscapeRoot(
    ui: PlayerUiState,
    videoView: View,
    onVideoTouch: (MotionEvent) -> Boolean,
    onVideoSized: (Int, Int) -> Unit,
    actions: PlayerActions,
) {
    Box(Modifier.fillMaxSize()) {
        VideoSurface(videoView, Modifier.fillMaxSize(), onVideoTouch, onVideoSized)
        AnimatedVisibility(
            visible = ui.showControls,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.matchParentSize(),
        ) {
            LandControls(ui, actions)
        }
        HintLayer(ui, actions.cancelVaultExport)
        // 右侧面板:选集(宽 42%,上限 300dp)与「更多」(宽 44%,上限 340dp),两者互斥
        LandPanel(ui.landEpisodesOpen, 0.42f, 300.dp, 160.dp, actions.closeLandEpisodes) {
            PlayerLandEpisodes(
                state = ui.landEpisodes,
                title = episodeHeaderText(ui.landEpisodes.items.size),
                order = ui.episodeOrder,
                thumbUrlOf = actions.thumbUrlOf,
                onToggleOrder = actions.toggleEpisodeOrder,
                onClose = actions.closeLandEpisodes,
            )
        }
        LandPanel(ui.landSheetOpen, 0.44f, 340.dp, 200.dp, actions.closeLandSheet) {
            PlayerLandSheet(
                state = ui.landSheet,
                ui = ui,
                onClose = actions.closeLandSheet,
                onAction = actions.moreAction,
                onSleepSeg = actions.sleepSeg,
                onAutoNext = actions.autoNext,
                onBackground = actions.background,
                onLoop = actions.loop,
                onMirror = actions.mirror,
                onSetting = actions.setting,
                onQualityPick = actions.pickQuality,
                onQualityRetry = actions.retryQuality,
                onFilterPreset = actions.pickFilterPreset,
                onFilterValue = actions.setFilter,
                onFilterApply = actions.applyFilter,
                onFilterReset = actions.resetFilter,
                onFilterClear = actions.clearFilter,
            )
        }
    }
}

/** 横屏控制层:顶栏 + 中央(上一集 / -10s / 播放 / +10s / 下一集)+ 底栏。 */
@Composable
private fun LandControls(ui: PlayerUiState, actions: PlayerActions) {
    Box(Modifier.fillMaxSize()) {
        PlayerTopBar(
            title = ui.title,
            speed = ui.speed,
            onSpeed = actions.cycleSpeed,
            onBack = actions.exitFullscreen,
            onMore = actions.more,
            onExitFullscreen = actions.exitFullscreen,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (ui.showPrevNext) {
                CircleIconButton(
                    iconRes = R.drawable.ic_skip_prev,
                    contentDescription = stringResource(R.string.action_prev_episode),
                    size = 48.dp,
                    padding = 12.dp,
                    onClick = actions.prev,
                    circle = false,
                )
            }
            SeekChip(
                text = "-${ui.seekStepSec}s",
                onClick = actions.seekBack,
                modifier = Modifier.padding(start = if (ui.showPrevNext) 10.dp else 0.dp),
            )
            CircleIconButton(
                iconRes = if (ui.playing) R.drawable.ic_pause else R.drawable.ic_play,
                contentDescription = stringResource(if (ui.playing) R.string.action_pause else R.string.action_play),
                size = 64.dp,
                padding = 14.dp,
                onClick = actions.togglePlay,
                circle = false,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            SeekChip(text = "+${ui.seekStepSec}s", onClick = actions.seekFwd)
            if (ui.showPrevNext) {
                CircleIconButton(
                    iconRes = R.drawable.ic_skip_next,
                    contentDescription = stringResource(R.string.action_next_episode),
                    size = 48.dp,
                    padding = 12.dp,
                    onClick = actions.next,
                    circle = false,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
        PlayerBottomBar(
            ui = ui,
            onSeekStart = actions.seekStart,
            onSeekCommit = actions.seekCommit,
            onQuality = actions.quality,
            onFilter = actions.filter,
            onAspect = actions.aspect,
            onSubtitle = actions.subtitle,
            onSpeed = actions.speed,
            onEpisodes = actions.episodes,
            onBarTap = actions.tap,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/** 横屏右侧玻璃面板:scrim 淡入 + 面板从右侧滑入(180ms 进 / 160ms 出),与原 View 动画一致。 */
@Composable
private fun BoxScope.LandPanel(
    visible: Boolean,
    widthFraction: Float,
    maxWidthDp: Dp,
    minWidthDp: Dp,
    onScrim: () -> Unit,
    content: @Composable () -> Unit,
) {
    val pal = LocalPlayerPalette.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(160)),
        modifier = Modifier.matchParentSize(),
    ) {
        val bar = remember { MutableInteractionSource() }
        Box(
            Modifier
                .fillMaxSize()
                .background(pal.scrim)
                .clickable(interactionSource = bar, indication = null, onClick = onScrim),
        )
    }
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(tween(180)) { width -> width },
        exit = slideOutHorizontally(tween(160)) { width -> width },
        modifier = Modifier.align(Alignment.CenterEnd),
    ) {
        BoxWithConstraints(Modifier.fillMaxHeight()) {
            val panelWidth = minOf(maxWidthDp, maxWidth * widthFraction).coerceAtLeast(minWidthDp)
            val bar = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .padding(10.dp)
                    .width(panelWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(18.dp))
                    // 玻璃面板:半透明深色竖向渐变 + 左上柔光,替代原纯色底
                    .background(
                        Brush.verticalGradient(pal.panelGradient),
                    )
                    .background(
                        Brush.radialGradient(
                            colors = pal.panelGlow,
                            center = Offset(0f, 0f),
                            radius = 900f,
                        ),
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(pal.panelBorder),
                        RoundedCornerShape(18.dp),
                    )
                    // 面板自身吃掉点击,避免误触到背后的 scrim
                    .clickable(interactionSource = bar, indication = null) {},
            ) {
                content()
            }
        }
    }
}

// ---------- 公共部件 ----------

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun VideoSurface(
    videoView: View,
    modifier: Modifier,
    onVideoTouch: (MotionEvent) -> Boolean,
    onVideoSized: (Int, Int) -> Unit,
) {
    AndroidView(
        factory = { videoView },
        modifier = modifier
            .onSizeChanged { onVideoSized(it.width, it.height) }
            // 复用原 videoContainer 上的 GestureDetector + 音量/亮度/进度拖动逻辑
            .pointerInteropFilter { event -> onVideoTouch(event) },
    )
}

/**
 * 手势提示气泡(原 `gestureHint`):半透明胶囊 + 13sp 白字。
 * 保险箱临时源导出进行中时优先显示导出进度,轻触气泡可取消导出(避免大文件一直白等)。
 */
@Composable
private fun BoxScope.HintLayer(ui: PlayerUiState, onCancelVaultExport: () -> Unit) {
    val exportPercent = ui.vaultExportPercent
    val exporting = exportPercent >= 0
    val text = if (exporting) {
        if (ui.vaultExportNote.isNotBlank()) {
            stringResource(R.string.ui_playback_vault_export_progress_detail, exportPercent, ui.vaultExportNote)
        } else {
            stringResource(R.string.ui_playback_vault_export_progress, exportPercent)
        }
    } else {
        ui.hint
    } ?: return
    Box(
        modifier = Modifier
            .align(Alignment.Center)
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xB3000000))
            .then(if (exporting) Modifier.clickable(onClick = onCancelVaultExport) else Modifier)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(text = text, color = Color.White, fontSize = LinNasType.BODY_SMALL.sp)
    }
}

/** 视频区圆形半透明底图标按钮(原 `bg_player_circle` + ImageButton)。 */
@Composable
private fun CircleIconButton(
    iconRes: Int,
    contentDescription: String,
    size: Dp,
    padding: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    circle: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (circle) Color(0x66000000) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = ripple(bounded = false), onClickLabel = contentDescription, onClick = onClick)
            .padding(padding),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painter = painterResource(iconRes), contentDescription = contentDescription, tint = Color.White)
    }
}

/** 横屏 -10s / +10s 胶囊按钮(原 Material `ChipButton`)。 */
@Composable
private fun SeekChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x1FFFFFFF))
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = Color.White, fontSize = LinNasType.BODY_SMALL.sp)
    }
}

/**
 * 播放页回调集合。
 *
 * 播放器有二十多个入口,逐个做成 Composable 参数会让签名难以维护;
 * 收成一个 [Stable] 容器后,Compose 侧只依赖这一份接口,控制器只负责实现。
 */
@Stable
class PlayerActions(
    val thumbUrlOf: (String) -> String,
    val back: () -> Unit,
    val more: () -> Unit,
    val enterFullscreen: () -> Unit,
    val exitFullscreen: () -> Unit,
    val togglePlay: () -> Unit,
    val seekBack: () -> Unit,
    val seekFwd: () -> Unit,
    val prev: () -> Unit,
    val next: () -> Unit,
    val tap: () -> Unit,
    val seekStart: () -> Unit,
    val seekCommit: (Float) -> Unit,
    val speed: () -> Unit,
    /** 顶栏倍速 chip:在 1.0 / 1.25 / 1.5 / 2.0 间循环。 */
    val cycleSpeed: () -> Unit,
    val subtitle: () -> Unit,
    /** 清晰度档位(T04):打开清晰度选择面板。 */
    val quality: () -> Unit,
    val pickQuality: (String) -> Unit,
    val retryQuality: () -> Unit,
    /** 取消在途的保险箱异步导出任务(轻触进度气泡)。 */
    val cancelVaultExport: () -> Unit,
    /** 滤镜(T08):打开面板 / 选预设 / 拖滑杆 / 应用 / 重置。 */
    val filter: () -> Unit,
    val pickFilterPreset: (String) -> Unit,
    val setFilter: (FilterKind, Double) -> Unit,
    val applyFilter: () -> Unit,
    val resetFilter: () -> Unit,
    val clearFilter: () -> Unit,
    val aspect: () -> Unit,
    val pip: () -> Unit,
    val episodes: () -> Unit,
    val moreAction: (PlayerMoreAction) -> Unit,
    val sleepSeg: (Int) -> Unit,
    val autoNext: (Boolean) -> Unit,
    val background: (Boolean) -> Unit,
    val loop: (String) -> Unit,
    val mirror: (Boolean) -> Unit,
    /** 播放设置回调:(分组 0 步长 / 1 灵敏度 / 2 字幕, 分段下标)。 */
    val setting: (Int, Int) -> Unit,
    val pickEpisode: (Int) -> Unit,
    /** 选集正序 / 倒序切换。 */
    val toggleEpisodeOrder: () -> Unit,
    val closeLandSheet: () -> Unit,
    val closeLandEpisodes: () -> Unit,
    val toggleExpanded: () -> Unit,
)

/**
 * 播放页配色:深色主题=纯黑玻璃(历史观感不变),浅色主题=跟随当前浅色主题的白玻璃。
 *
 * 只决定「页面底色 / 横屏面板 / 卡片」;叠在视频画面上的控制条仍走 PlayerOverlay 里的深色,
 * 保证白色图标在浅色主题下也看得清。
 */
@Composable
fun rememberPlayerPalette(): PlayerPalette {
    val lin = LocalLinNasColors.current
    return remember(lin) { playerPaletteFor(lin) }
}

/** 纯函数:给定主题语义色返回播放页配色(便于单测,不依赖组合)。 */
internal fun playerPaletteFor(lin: com.linnaspro.app.compose.LinNasColors): PlayerPalette =
    run {
        if (lin.isDark) {
            PlayerPalette(
                dark = true,
                pageBg = Color.Black,
                scrim = Color(0x4D000000),
                panelTop = Color(0xE61C2028),
                panelMid = Color(0xE012141A),
                panelBottom = Color(0xD90E1015),
                panelGlowStrong = Color(0x26FFFFFF),
                panelGlowWeak = Color(0x0AFFFFFF),
                panelBorderStrong = Color(0x33FFFFFF),
                panelBorderMid = Color(0x14FFFFFF),
                panelBorderWeak = Color(0x0DFFFFFF),
                glass = darkPlayerGlass(),
            )
        } else {
            PlayerPalette(
                dark = false,
                pageBg = lin.ink,
                scrim = Color.Black.copy(alpha = 0.22f),
                panelTop = lin.surface.copy(alpha = 0.97f),
                panelMid = lin.surfaceHigh.copy(alpha = 0.94f),
                panelBottom = lin.ink.copy(alpha = 0.95f),
                panelGlowStrong = lin.surface.copy(alpha = 0.55f),
                panelGlowWeak = lin.surface.copy(alpha = 0.22f),
                panelBorderStrong = lin.outline.copy(alpha = 0.45f),
                panelBorderMid = lin.outline.copy(alpha = 0.22f),
                panelBorderWeak = lin.outline.copy(alpha = 0.10f),
                glass = lightPlayerGlass(lin),
            )
        }
    }
