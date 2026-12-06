package com.linnaspro.app.ui.image

import android.graphics.Bitmap

/**
 * 图片查看器背景底色:主题色 + 图片主色混合。
 *
 * 之前查看器固定用 `#101114 → #050506` 的纯黑渐变,深浅主题下都一样,用户反馈「死黑难看」。
 * 这里改成两层:
 *
 * 1. **主题层**:从当前主题的 surface 向 ink 压暗(浅色主题压得更狠——照片查看器不适合白底),
 *    保证 10 套主题各自的色调都能透出来,而不是清一色纯黑;
 * 2. **图片层**:取当前图片的平均色,先压暗到亮度 ≤ [MAX_TONE_LUMA] 再以 [TONE_RATIO] 混入,
 *    只做「余韵」——既有照片的色温,又始终留足顶栏 / 底栏图标与文字的对比度。
 *
 * 纯整数运算,方便单测覆盖。
 */
internal object ImageBackdrop {

    /** 图片主色混入比例。再高会盖过主题色,也会让白字对比度不稳。 */
    private const val TONE_RATIO = 0.40f

    /** 图片主色压暗后的目标亮度上限(0..1)。 */
    private const val MAX_TONE_LUMA = 0.34f

    /** 顶部底色再向纯黑回落的量,底部留给手势条。 */
    private const val BOTTOM_FALL = 0.55f

    fun blend(base: Int, over: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val br = (base shr 16) and 0xFF
        val bg = (base shr 8) and 0xFF
        val bb = base and 0xFF
        val or = (over shr 16) and 0xFF
        val og = (over shr 8) and 0xFF
        val ob = over and 0xFF
        val nr = (br + (or - br) * r).toInt().coerceIn(0, 255)
        val ng = (bg + (og - bg) * r).toInt().coerceIn(0, 255)
        val nb = (bb + (ob - bb) * r).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    /** 感知亮度(Rec.709 权重),0..1。 */
    fun luminance(color: Int): Float {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    /** 只压暗不压亮:把颜色乘到目标亮度,已经够暗就原样返回。 */
    fun dimTo(color: Int, target: Float): Int {
        val luma = luminance(color)
        if (luma <= target || luma <= 0.0001f) return color
        val k = target / luma
        val r = (((color shr 16) and 0xFF) * k).toInt().coerceIn(0, 255)
        val g = (((color shr 8) and 0xFF) * k).toInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * k).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * 两段底色(顶 → 底)。
     *
     * @param surface 当前主题 surface 色
     * @param ink 当前主题 ink(近黑)色
     * @param dominant 图片主色;`null` 表示还没解码出来,只用主题色
     * @param lightTheme 浅色主题需要更暗的底,否则白底上照片没有「舞台感」
     */
    fun stops(surface: Int, ink: Int, dominant: Int?, lightTheme: Boolean): IntArray {
        val toInk = if (lightTheme) 0.88f else 0.55f
        val base = blend(surface, ink, toInk)
        val top = if (dominant == null) {
            base
        } else {
            blend(base, dimTo(dominant, MAX_TONE_LUMA), TONE_RATIO)
        }
        val bottom = blend(top, 0xFF000000.toInt(), BOTTOM_FALL)
        return intArrayOf(top, bottom)
    }

    /**
     * 图片平均色:缩到 12×12 再平均,大图也只要几毫秒。
     * 全透明像素跳过;拿不到任何不透明像素时返回 0(调用方按「无主色」处理)。
     */
    fun averageColor(bitmap: Bitmap): Int {
        val side = 12
        val small = try {
            Bitmap.createScaledBitmap(bitmap, side, side, false)
        } catch (_: Throwable) {
            return 0
        }
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0L
        try {
            val px = IntArray(side * side)
            small.getPixels(px, 0, side, 0, 0, side, side)
            for (p in px) {
                if (((p ushr 24) and 0xFF) < 32) continue
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
                n++
            }
        } finally {
            if (small !== bitmap && !small.isRecycled) small.recycle()
        }
        if (n == 0L) return 0
        return (0xFF shl 24) or
            (((r / n).toInt() and 0xFF) shl 16) or
            (((g / n).toInt() and 0xFF) shl 8) or
            ((b / n).toInt() and 0xFF)
    }
}
