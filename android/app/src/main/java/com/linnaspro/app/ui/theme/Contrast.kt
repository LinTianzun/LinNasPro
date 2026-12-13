package com.linnaspro.app.ui.theme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * WCAG 2.1 对比度纯函数（JVM 可测，不依赖 Android / Compose）。
 *
 * 颜色统一用 ARGB `Int`（`0xAARRGGBB`）表示，方便直接喂入
 * [com.linnaspro.app.compose.LinNasColors] / `design/tokens.json` 里的色值。
 *
 * 阈值（WCAG AA）：
 *  - 正文（body）：>= 4.5 : 1
 *  - 辅助/大号文字（secondary / large）：>= 3.0 : 1
 *
 * 这里只算「不透明前景 vs 不透明背景」的静态对比度；若前景带 alpha，先用
 * [compositeOver] 把它合成到背景上再判定（见 [contrastVerdict]）。
 */
object Contrast {

    /** 正文最低对比度（WCAG AA normal text）。 */
    const val BODY_MIN: Double = 4.5

    /** 辅助文字 / 大号文字 / 非文本 UI 的最低对比度。 */
    const val AUX_MIN: Double = 3.0

    /** 单通道 sRGB 值（0..255）→ 线性分量（0..1）。 */
    private fun linearize(channel: Int): Double {
        val s = channel.coerceIn(0, 255) / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    /**
     * WCAG 相对亮度（0=纯黑 … 1=纯白）。忽略 alpha，只按 R/G/B 计算；
     * 传半透明色时请先 [compositeOver] 再调用。
     */
    fun relativeLuminance(argb: Int): Double {
        val r = linearize((argb ushr 16) and 0xFF)
        val g = linearize((argb ushr 8) and 0xFF)
        val b = linearize(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /**
     * 两色的对比度（1.0 ~ 21.0）。与顺序无关（内部取亮/暗两端）。
     * 纯黑对纯白 = 21:1，同色 = 1:1。
     */
    fun contrastRatio(fg: Int, bg: Int): Double {
        val f = relativeLuminance(fg)
        val b = relativeLuminance(bg)
        val hi = max(f, b)
        val lo = min(f, b)
        return (hi + 0.05) / (lo + 0.05)
    }

    /**
     * 按 `fg` 的 alpha 把前景合成到不透明背景 `bg` 上，返回不透明 ARGB。
     * 结果用于「半透明遮罩/次要文字叠在卡片上」的真实可读性判定。
     */
    fun compositeOver(fg: Int, bg: Int): Int {
        val fa = ((fg ushr 24) and 0xFF) / 255.0
        if (fa >= 1.0) return fg
        if (fa <= 0.0) return bg
        fun mix(fc: Int, bc: Int): Int = (fc * fa + bc * (1.0 - fa)).roundToInt().coerceIn(0, 255)
        val r = mix((fg ushr 16) and 0xFF, (bg ushr 16) and 0xFF)
        val g = mix((fg ushr 8) and 0xFF, (bg ushr 8) and 0xFF)
        val b = mix(fg and 0xFF, bg and 0xFF)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * 判定前景文字在给定背景上是否达标：
     *  - [isBody] = true → 正文阈值 [BODY_MIN]（4.5）
     *  - [isBody] = false → 辅助阈值 [AUX_MIN]（3.0）
     *
     * 前景若带 alpha，会先合成到背景，再按合成后的实色计算对比度。
     * 返回 "ok" / "low"。
     */
    fun contrastVerdict(fg: Int, bg: Int, isBody: Boolean): String {
        val effectiveFg = compositeOver(fg, bg)
        val ratio = contrastRatio(effectiveFg, bg)
        val threshold = if (isBody) BODY_MIN else AUX_MIN
        return if (ratio >= threshold) "ok" else "low"
    }
}
