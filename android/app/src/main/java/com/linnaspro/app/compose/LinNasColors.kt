package com.linnaspro.app.compose

import androidx.compose.ui.graphics.Color

/**
 * LinNasPro 设计 token 的 Compose 色板 —— 与 Android 端 DESIGN.md 语义层同名同义:
 * ink=页面底色 surface=卡片底 surface-high=次级表面 outline=描边
 * text/text-dim=主/辅文本 primary/on-primary=强调色 danger/success=危险/成功
 *
 * 纯数据 + 纯工厂,不依赖 Android Context:JVM 单测直接验证映射;
 * Compose 侧由 [LinNasTheme] 用 ThemeColors 解析当前主题属性后喂入。
 */
data class LinNasColors(
    val ink: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val outline: Color,
    val text: Color,
    val textDim: Color,
    val primary: Color,
    val onPrimary: Color,
    val danger: Color,
    val success: Color,
) {
    /** 页面是否为深色(按 ink 亮度判定,与六主题的深/浅划分一致)。 */
    val isDark: Boolean get() = luminance(ink) < 0.5f

    companion object {
        /** ARGB Int → Compose Color 的纯映射工厂(单测入口)。 */
        fun of(
            ink: Int,
            surface: Int,
            surfaceHigh: Int,
            outline: Int,
            text: Int,
            textDim: Int,
            primary: Int,
            onPrimary: Int,
            danger: Int,
            success: Int,
        ): LinNasColors = LinNasColors(
            ink = Color(ink),
            surface = Color(surface),
            surfaceHigh = Color(surfaceHigh),
            outline = Color(outline),
            text = Color(text),
            textDim = Color(textDim),
            primary = Color(primary),
            onPrimary = Color(onPrimary),
            danger = Color(danger),
            success = Color(success),
        )

        /** sRGB 相对亮度(0 黑 ~ 1 白),供深浅判定;WCAG 简化式。 */
        fun luminance(c: Color): Float = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
    }
}
