package com.linnaspro.app.compose

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.linnaspro.app.R
import com.linnaspro.app.ThemeColors

/** 语义色组合局部:Compose 界面用 lin.lPrimary 等直接取 DESIGN.md 语义层。 */
val LocalLinNasColors = staticCompositionLocalOf {
    LinNasColors.of(0xFF0B0D11.toInt(), 0xFF14181F.toInt(), 0xFF1C222C.toInt(), 0xFF2A323E.toInt(),
        0xFFE9EDF5.toInt(), 0xFF98A2B3.toInt(), 0xFF6EA8FE.toInt(), 0xFF071021.toInt(),
        0xFFFF7A7A.toInt(), 0xFF79E2B6.toInt())
}

/**
 * LinNasPro Compose 主题 —— 颜色**运行时从当前 XML 主题属性解析**(ThemeColors 同源),
 * 十套主题(墨蓝/墨绿/琥珀/青瓷/云白/暖沙/玫瑰/青碧/丁香/桃粉)与 XML 页面自动保持一致,
 * 无需在 Compose 侧再维护一份色板。
 */
@Composable
fun LinNasTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val lin = remember(ctx) {
        LinNasColors.of(
            ink = ThemeColors.color(ctx, R.attr.lInk),
            surface = ThemeColors.color(ctx, R.attr.lSurface),
            surfaceHigh = ThemeColors.color(ctx, R.attr.lSurfaceHigh),
            outline = ThemeColors.color(ctx, R.attr.lOutline),
            text = ThemeColors.color(ctx, R.attr.lText),
            textDim = ThemeColors.color(ctx, R.attr.lTextDim),
            primary = ThemeColors.color(ctx, R.attr.lPrimary),
            onPrimary = ThemeColors.color(ctx, R.attr.lOnPrimary),
            danger = ThemeColors.color(ctx, R.attr.lDanger),
            success = ThemeColors.color(ctx, R.attr.lSuccess),
        )
    }
    val dark = lin.isDark
    val base = if (dark) darkColorScheme(
        primary = lin.primary, onPrimary = lin.onPrimary,
        background = lin.ink, onBackground = lin.text,
        surface = lin.surface, onSurface = lin.text,
        surfaceVariant = lin.surfaceHigh, onSurfaceVariant = lin.textDim,
        outline = lin.outline, error = lin.danger,
    ) else lightColorScheme(
        primary = lin.primary, onPrimary = lin.onPrimary,
        background = lin.ink, onBackground = lin.text,
        surface = lin.surface, onSurface = lin.text,
        surfaceVariant = lin.surfaceHigh, onSurfaceVariant = lin.textDim,
        outline = lin.outline, error = lin.danger,
    )
    // M3 的 surfaceContainer* / secondary* / inverse* / errorContainer 不传就用基线紫灰,
    // AlertDialog、BottomSheet、DatePicker 等自带容器的组件会整块错色(浅色主题下是淡紫粉)。
    // 这里一次补齐,所有对话框跟着主题走;新增组件不需要再各自传 containerColor。
    val scheme = base.copy(
        surfaceContainer = lin.surfaceHigh,
        surfaceContainerHigh = lin.surfaceHigh,
        surfaceContainerHighest = lin.surfaceHigh,
        surfaceContainerLow = lin.surface,
        surfaceContainerLowest = lin.ink,
        inverseSurface = lin.surfaceHigh,
        inverseOnSurface = lin.text,
        outlineVariant = lin.outline,
        secondary = lin.primary,
        onSecondary = lin.onPrimary,
        secondaryContainer = lin.surfaceHigh,
        onSecondaryContainer = lin.text,
        tertiary = lin.primary,
        onTertiary = lin.onPrimary,
        errorContainer = lin.danger,
        onError = lin.ink,
    )
    CompositionLocalProvider(
        LocalLinNasColors provides lin,
        // 弹层(Dialog / Sheet)是独立窗口,不在 Scaffold/Surface 之下,Material3 的
        // LocalContentColor 会退回默认纯黑——深色主题下正文黑字配深底,「看不清」。
        // 在主题根一次性钉死为 ink 上的前景色,所有未显式写色的 Text 自动跟随主题。
        LocalContentColor provides lin.text,
    ) {
        MaterialTheme(colorScheme = scheme, typography = LinNasType.material, shapes = LinNasShapes, content = content)
    }
}
