package com.linnaspro.app.snapshot

import android.content.Context
import android.view.ContextThemeWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.player.LocalPlayerPalette
import com.linnaspro.app.ui.player.PlayerDetailState
import com.linnaspro.app.ui.player.PlayerContentPane
import com.linnaspro.app.ui.player.rememberPlayerPalette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config

/**
 * 播放页双皮肤快照(2.4.24 起):深色主题=纯黑,浅色主题=跟随浅色主题的页面底色 + 白玻璃面板。
 *
 * 只画「页面底色 / 玻璃面板 / 文字」和竖屏内容区(纯 Compose,不含 AndroidView 视频面),
 * 叠在视频上的控制条恒为深色,不在快照范围内。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class PlayerThemeSnapshotTest {

    @get:Rule
    val compose = createComposeRule()

    /** 用当前 PlayerPalette 画一块「页面底 + 玻璃面板 + 三行文字」,直观看两套皮肤的差异。 */
    @Composable
    private fun PalettePreview() {
        val pal = LocalPlayerPalette.current
        Box(Modifier.fillMaxSize().background(pal.pageBg).padding(16.dp)) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(320.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.verticalGradient(pal.panelGradient))
                    .background(Brush.radialGradient(pal.panelGlow))
                    .border(1.dp, Brush.verticalGradient(pal.panelBorder), RoundedCornerShape(18.dp))
                    .padding(16.dp),
            ) {
                Column {
                    Text("选集 · 3 集", color = pal.glass.textStrong, fontSize = 16.sp)
                    Spacer(Modifier.height(10.dp))
                    for (i in 0..2) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(pal.glass.rowFill)
                                .border(1.dp, pal.glass.rowBorder, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                "  0${i + 1} 老友记",
                                color = if (i == 0) pal.glass.textStrong else pal.glass.textBody,
                                fontSize = 14.sp,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("定时关闭 · 30 分钟", color = pal.glass.textDim, fontSize = 12.sp)
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(1.dp))
        }
    }

    private fun sampleDetail() = PlayerDetailState().apply {
        title = "老友记 S01E01"
        meta = "视频 · 1.2 GB · 局域网 · 1080P"
        intro = "六位好友在曼哈顿的生活日常。本集为第一季第一集,时长约 22 分钟。"
        expanded = true
        positionMs = 8 * 60_000L
        durationMs = 22 * 60_000L
        showPip = true
    }

    @Test
    fun playerSurfacesFollowTheme() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        var themeKey by mutableStateOf("blue")
        compose.setContent {
            val themed = ContextThemeWrapper(app, ThemeStore.all.first { it.key == themeKey }.style)
            CompositionLocalProvider(LocalContext provides themed) {
                LinNasTheme {
                    CompositionLocalProvider(LocalPlayerPalette provides rememberPlayerPalette()) {
                        Box(Modifier.fillMaxSize().background(LocalLinNasColors.current.ink)) {
                            PalettePreview()
                        }
                    }
                }
            }
        }
        for (key in listOf("blue", "light", "mono", "warm", "lilac", "blush")) {
            themeKey = key
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("src/test/snapshots/player_palette_${key}.png")
        }
    }

    @Test
    fun playerContentPaneFollowsTheme() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        var themeKey by mutableStateOf("blue")
        compose.setContent {
            val themed = ContextThemeWrapper(app, ThemeStore.all.first { it.key == themeKey }.style)
            CompositionLocalProvider(LocalContext provides themed) {
                LinNasTheme {
                    CompositionLocalProvider(LocalPlayerPalette provides rememberPlayerPalette()) {
                        PlayerContentPane(
                            detail = sampleDetail(),
                            episodes = listOf("01 老友记" to "22:00", "02 老友记" to "21:40", "03 老友记" to "23:10"),
                            episodeIndex = 0,
                            episodeOrder = "asc",
                            thumbUrlOf = { "" },
                            onToggleOrder = {},
                            onToggleExpanded = {},
                            onSeekStart = {},
                            onSeekCommit = {},
                            onSpeed = {},
                            onSubtitle = {},
                            onPip = {},
                            onMore = {},
                            onPrev = {},
                            onNext = {},
                            onPick = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        for (key in listOf("blue", "light", "mono", "warm", "lilac", "blush")) {
            themeKey = key
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("src/test/snapshots/player_content_${key}.png")
        }
    }
}
