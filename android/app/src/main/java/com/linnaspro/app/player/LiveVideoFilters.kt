package com.linnaspro.app.player

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GaussianBlur
import androidx.media3.effect.RgbMatrix
import com.linnaspro.app.PlayerController
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Android 播放器本地实时滤镜:
 * 用 Media3 的 VideoEffects(GPU)直接在解码输出上做色彩矩阵 / 模糊,不再请求服务端烧录、
 * 不再重新拉流,所以点预设 / 拖滑杆都是即时生效,不会黑屏一下。
 *
 * 矩阵与 Web / 服务端滤镜语义对齐:
 * - brightness / contrast / saturate 为倍率(1 = 不变)
 * - grayscale / sepia / vignette 为 0..1 混合量(vignette 为纯空间效果,本地预览暂不处理)
 * - hue 为角度(-180..180)
 * - sharpen 用轻微对比度增强近似(本地预览无卷积锐化)
 * - blur 走 GaussianBlur(sigma = 0.5 * v,与服务端 gblur 映射一致)
 */
@OptIn(UnstableApi::class)
private class LiveRgbMatrix(private val matrix: FloatArray) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = matrix
    override fun isNoOp(width: Int, height: Int): Boolean = false
}

/** 参数是否偏离中性(有任意可生效的本地滤镜)。 */
internal fun hasActiveFilterParams(params: Map<FilterKind, Double>?): Boolean {
    if (params.isNullOrEmpty()) return false
    return FilterKind.ordered.any { kind ->
        val v = params[kind] ?: kind.neutral
        abs(v - kind.neutral) > 1e-6
    }
}

private fun identity4(): FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 1f, 0f,
    0f, 0f, 0f, 1f,
)

/** 列主序 4x4 矩阵乘法:result = a * b(先应用 b 再应用 a)。 */
private fun mul4(a: FloatArray, b: FloatArray): FloatArray {
    val out = FloatArray(16)
    for (col in 0..3) {
        for (row in 0..3) {
            var sum = 0f
            for (k in 0..3) sum += a[k * 4 + row] * b[col * 4 + k]
            out[col * 4 + row] = sum
        }
    }
    return out
}

private fun diagColor(r: Float, g: Float, b: Float, offsetR: Float = 0f, offsetG: Float = 0f, offsetB: Float = 0f): FloatArray =
    floatArrayOf(
        r, 0f, 0f, 0f,
        0f, g, 0f, 0f,
        0f, 0f, b, 0f,
        offsetR, offsetG, offsetB, 1f,
    )

/** 行主序 3x3 转列主序 4x4(alpha 保持 1)。 */
private fun from3x3(
    r0: Float, r1: Float, r2: Float,
    g0: Float, g1: Float, g2: Float,
    b0: Float, b1: Float, b2: Float,
): FloatArray = floatArrayOf(
    r0, g0, b0, 0f,
    r1, g1, b1, 0f,
    r2, g2, b2, 0f,
    0f, 0f, 0f, 1f,
)

private fun saturationMatrix(s: Float): FloatArray {
    val wr = 0.2126f
    val wg = 0.7152f
    val wb = 0.0722f
    val inv = 1f - s
    return from3x3(
        wr * inv + s, wg * inv, wb * inv,
        wr * inv, wg * inv + s, wb * inv,
        wr * inv, wg * inv, wb * inv + s,
    )
}

private fun sepiaMatrix(amount: Float): FloatArray {
    val a = amount.coerceIn(0f, 1f)
    fun blend(orig: Float, sep: Float): Float = orig * (1f - a) + sep * a
    return from3x3(
        blend(1f, 0.393f), blend(0f, 0.769f), blend(0f, 0.189f),
        blend(0f, 0.349f), blend(1f, 0.686f), blend(0f, 0.168f),
        blend(0f, 0.272f), blend(0f, 0.534f), blend(1f, 0.131f),
    )
}

private fun hueMatrix(degrees: Float): FloatArray {
    val rad = Math.toRadians(degrees.toDouble())
    val c = cos(rad).toFloat()
    val s = sin(rad).toFloat()
    val lr = 0.213f
    val lg = 0.715f
    val lb = 0.072f
    return from3x3(
        lr + c * (1f - lr) + s * -lr, lg + c * -lg + s * -lg, lb + c * -lb + s * (1f - lb),
        lr + c * -lr + s * 0.143f, lg + c * (1f - lg) + s * 0.140f, lb + c * -lb + s * -0.283f,
        lr + c * -lr + s * -(1f - lr), lg + c * -lg + s * lg, lb + c * (1f - lb) + s * lb,
    )
}

/**
 * 把当前滤镜参数合成一个 4x4 色彩矩阵;仅当有可生效的色彩参数时返回矩阵,
 * 纯 blur / vignette 返回 null(由 [liveVideoEffects] 单独处理或忽略)。
 */
internal fun buildLiveFilterMatrix(params: Map<FilterKind, Double>?): FloatArray? {
    if (params.isNullOrEmpty()) return null
    fun v(kind: FilterKind): Float = (params[kind] ?: kind.neutral).toFloat().coerceIn(kind.min.toFloat(), kind.max.toFloat())
    var m = identity4()
    var touched = false

    val brightness = v(FilterKind.BRIGHTNESS)
    if (abs(brightness - 1f) > 1e-6f) {
        m = mul4(diagColor(brightness, brightness, brightness), m)
        touched = true
    }
    val contrast = v(FilterKind.CONTRAST)
    if (abs(contrast - 1f) > 1e-6f) {
        val off = 0.5f * (1f - contrast)
        m = mul4(diagColor(contrast, contrast, contrast, off, off, off), m)
        touched = true
    }
    val saturate = v(FilterKind.SATURATE)
    if (abs(saturate - 1f) > 1e-6f) {
        m = mul4(saturationMatrix(saturate), m)
        touched = true
    }
    val grayscale = v(FilterKind.GRAYSCALE)
    if (grayscale > 1e-6f) {
        m = mul4(saturationMatrix((1f - grayscale).coerceIn(0f, 1f)), m)
        touched = true
    }
    val sepia = v(FilterKind.SEPIA)
    if (sepia > 1e-6f) {
        m = mul4(sepiaMatrix(sepia), m)
        touched = true
    }
    val hue = v(FilterKind.HUE)
    if (abs(hue) > 1e-6f) {
        m = mul4(hueMatrix(hue), m)
        touched = true
    }
    val sharpen = v(FilterKind.SHARPEN)
    if (sharpen > 1e-6f) {
        // 本地预览用轻微对比度增强近似锐化,避免额外卷积着色器。
        val boost = 1f + sharpen * 0.12f
        m = mul4(diagColor(boost, boost, boost, 0.5f * (1f - boost), 0.5f * (1f - boost), 0.5f * (1f - boost)), m)
        touched = true
    }
    return if (touched) m else null
}

/** 构造可直接交给 ExoPlayer.setVideoEffects 的本地效果列表。 */
@OptIn(UnstableApi::class)
internal fun liveVideoEffects(params: Map<FilterKind, Double>?): List<Effect> {
    if (params.isNullOrEmpty()) return emptyList()
    val out = ArrayList<Effect>(2)
    val blurValue = (params[FilterKind.BLUR] ?: FilterKind.BLUR.neutral).toFloat()
    if (blurValue > 1e-6f) {
        val sigma = (blurValue * 0.5f).coerceIn(0.1f, 10f)
        out += GaussianBlur(sigma, sigma)
    }
    buildLiveFilterMatrix(params)?.let { out += LiveRgbMatrix(it) }
    return out
}

private val filterApplyHandler by lazy { Handler(Looper.getMainLooper()) }
private val pendingFilterApply = HashMap<PlayerController, Runnable>()

/**
 * 立即/合并刷新当前滤镜参数到播放器(不重新 prepare、不换流)。
 * 滑杆拖动会高频回调:这里按约 20fps 合并刷新,避免每条 valueChange 都重建 GPU 效果链;
 * 点预设 / 恢复原画传 immediate = true 立刻生效。
 * 在播放器未就绪时静默跳过,等下一次参数变化 / 起播后再应用。
 */
@OptIn(UnstableApi::class)
internal fun PlayerController.applyLiveVideoEffects(immediate: Boolean = false) {
    pendingFilterApply.remove(this)?.let { filterApplyHandler.removeCallbacks(it) }
    val run = Runnable {
        pendingFilterApply.remove(this)
        val p = player ?: return@Runnable
        runCatching { p.setVideoEffects(liveVideoEffects(uiState.filterParams)) }
    }
    if (immediate) {
        run.run()
    } else {
        pendingFilterApply[this] = run
        filterApplyHandler.postDelayed(run, 48L)
    }
}