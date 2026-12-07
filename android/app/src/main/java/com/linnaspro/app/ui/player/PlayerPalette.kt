package com.linnaspro.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 播放页面板（选集 / 更多 / 定时关闭等玻璃卡片）配色。
 *
 * 深色主题：半透明黑玻璃叠在影片上（历史配色，值不变）。
 * 浅色主题：半透明白玻璃跟随当前浅色主题的 surface / outline / text。
 */
@Immutable
data class PlayerGlass(
    val cardTop: Color,
    val cardBottom: Color,
    val cardBorder: Color,
    val rowFill: Color,
    val rowBorder: Color,
    val optionFill: Color,
    val optionBorder: Color,
    val segmentFill: Color,
    val segmentUnderline: Color,
    val textStrong: Color,
    val textBody: Color,
    val textDim: Color,
    val textSection: Color,
    val iconBody: Color,
    val iconStrong: Color,
)

/**
 * 播放页底色 + 横屏右侧面板配色。**只覆盖「界面底色 / 面板」**，
 * 叠在视频画面上的控制条（PlayerOverlay / 圆形按钮 / 手势气泡）始终保持深色，
 * 否则浅色玻璃压在黑画面上会看不清。
 */
@Immutable
data class PlayerPalette(
    val dark: Boolean,
    val pageBg: Color,
    val scrim: Color,
    val panelTop: Color,
    val panelMid: Color,
    val panelBottom: Color,
    val panelGlowStrong: Color,
    val panelGlowWeak: Color,
    val panelBorderStrong: Color,
    val panelBorderMid: Color,
    val panelBorderWeak: Color,
    val glass: PlayerGlass,
) {
    val panelGradient: List<Color> get() = listOf(panelTop, panelMid, panelBottom)
    val panelGlow: List<Color> get() = listOf(panelGlowStrong, panelGlowWeak, Color.Transparent)
    val panelBorder: List<Color> get() = listOf(panelBorderStrong, panelBorderMid, panelBorderWeak)
}

/** 兜底：全透明（仅在没有任何 Provider 时出现，正常路径由 [rememberPlayerPalette] 提供）。 */
private val EmptyGlass = PlayerGlass(
    cardTop = Color.Transparent,
    cardBottom = Color.Transparent,
    cardBorder = Color.Transparent,
    rowFill = Color.Transparent,
    rowBorder = Color.Transparent,
    optionFill = Color.Transparent,
    optionBorder = Color.Transparent,
    segmentFill = Color.Transparent,
    segmentUnderline = Color.Transparent,
    textStrong = Color.Transparent,
    textBody = Color.Transparent,
    textDim = Color.Transparent,
    textSection = Color.Transparent,
    iconBody = Color.Transparent,
    iconStrong = Color.Transparent,
)

val LocalPlayerPalette = staticCompositionLocalOf {
    PlayerPalette(
        dark = true,
        pageBg = Color.Black,
        scrim = Color.Black,
        panelTop = Color.Black,
        panelMid = Color.Black,
        panelBottom = Color.Black,
        panelGlowStrong = Color.Transparent,
        panelGlowWeak = Color.Transparent,
        panelBorderStrong = Color.Transparent,
        panelBorderMid = Color.Transparent,
        panelBorderWeak = Color.Transparent,
        glass = EmptyGlass,
    )
}

/** 浅色主题下的玻璃卡片：全部由当前主题的语义色派生，不再引入新的写死颜色。 */
internal fun lightPlayerGlass(lin: com.linnaspro.app.compose.LinNasColors): PlayerGlass = PlayerGlass(
    cardTop = lin.surface.copy(alpha = 0.97f),
    cardBottom = lin.surfaceHigh.copy(alpha = 0.95f),
    cardBorder = lin.outline.copy(alpha = 0.30f),
    rowFill = lin.surface.copy(alpha = 0.72f),
    rowBorder = lin.outline.copy(alpha = 0.24f),
    optionFill = lin.primary.copy(alpha = 0.12f),
    optionBorder = lin.primary.copy(alpha = 0.28f),
    segmentFill = lin.primary.copy(alpha = 0.10f),
    segmentUnderline = lin.primary,
    textStrong = lin.text,
    textBody = lin.text.copy(alpha = 0.86f),
    textDim = lin.textDim,
    textSection = lin.textDim,
    iconBody = lin.textDim,
    iconStrong = lin.text,
)

/** 玻璃卡片配色（供 PlayerSheets 的常量访问器使用）。 */
@Composable
internal fun playerGlass(): PlayerGlass {
    val lin = LocalLinNasColors.current
    return remember(lin) { if (lin.isDark) darkPlayerGlass() else lightPlayerGlass(lin) }
}
