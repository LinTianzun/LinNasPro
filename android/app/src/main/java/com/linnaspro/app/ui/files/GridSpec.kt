package com.linnaspro.app.ui.files

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 文件页卡片网格的规格（列数 / 间距 / 卡片最小宽度）。
 *
 * 由纯函数 [of] 推导，避免把「窗口宽度 × 字体缩放 → 网格形状」的判定散落在可组合函数里。
 * 这样同一套判定可以在 JVM 单测里覆盖多组宽度与字体缩放，且折叠屏 / 多窗口 / 大字体
 * 的布局变化都能被固定成可回归的规格。
 */
data class GridSpec(
    val columns: Int,
    val spacing: Dp,
    val cardMinWidth: Dp,
) {
    companion object {
        /** 手机竖屏基准：2 列、8dp 间距（与 2.4.89 之前的行为一致）。 */
        private val Phone = GridSpec(columns = 2, spacing = 8.dp, cardMinWidth = 150.dp)

        /** 大字体阈值：Android 200% 字体缩放的判定线（系统档位常见 1.5 / 2.0）。 */
        const val LARGE_FONT_SCALE = 1.5f

        /**
         * 纯函数：根据可用宽度与字体缩放推导网格列数。
         *
         * 规则（针对「折叠屏 / 多窗口卡片太宽太密」）：
         * - 窄窗（手机竖屏，< 600dp）：保持 2 列，行为与旧版一致；
         * - 宽窗（折叠屏展开 / 多窗口 / 平板，≥ 600dp）：列数随宽度增加，让卡片维持
         *   合理宽度，而不是被拉成整屏宽的「巨卡」（反过密、反过宽）；
         * - 大字体（fontScale ≥ 1.5，200%）：每列最少宽度增大 → 列数减 1（至少 2），
         *   卡片相应变宽，放大后的文字不会被挤爆。
         *
         * [isMultiWindow] 用于让「宽窗」的判定在测试里可显式注入；生产代码里等价于
         * 窗口宽度 ≥ 600dp（折叠屏 / 多窗口 / 平板都表现为更宽的窗口）。
         */
        fun of(containerWidthDp: Int, fontScale: Float, isMultiWindow: Boolean): GridSpec {
            val safeScale = fontScale.coerceAtLeast(1f)
            val width = if (isMultiWindow) containerWidthDp.coerceAtLeast(600) else containerWidthDp
            val base = when {
                width < 600 -> GridSpec(columns = 2, spacing = 8.dp, cardMinWidth = 150.dp)
                width < 840 -> GridSpec(columns = 3, spacing = 10.dp, cardMinWidth = 180.dp)
                width < 1080 -> GridSpec(columns = 4, spacing = 12.dp, cardMinWidth = 200.dp)
                else -> GridSpec(columns = 5, spacing = 12.dp, cardMinWidth = 220.dp)
            }
            return if (safeScale >= LARGE_FONT_SCALE) {
                base.copy(columns = (base.columns - 1).coerceAtLeast(2))
            } else {
                base
            }
        }
    }
}
