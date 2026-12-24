package com.linnaspro.app.player

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.PlaybackException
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
 * - grayscale / sepia 为 0..1 混合量;vignette 由 PlayerView foreground 的径向渐变叠加层实时预览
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

/** 该播放异常是否更像视频解码/帧处理管线错误(本地 GPU 滤镜可能参与其中)。 */
internal fun PlaybackException.isLikelyVideoPipelineError(): Boolean =
    isLikelyVideoPipelineErrorName(errorCodeName)

/** 按错误码名判断是否属于解码 / 视频帧处理管线错误(纯函数,便于单测)。 */
internal fun isLikelyVideoPipelineErrorName(name: String): Boolean =
    name.contains("DECODER", ignoreCase = true) ||
        name.contains("DECODING", ignoreCase = true) ||
        name.contains("VIDEO_FRAME", ignoreCase = true) ||
        name.contains("CODEC", ignoreCase = true)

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
 * 纯 blur / vignette 返回 null(blur 由 GaussianBlur 处理,vignette 由叠层处理)。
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

/**
 * 暗角本地实时预览:画在 PlayerView foreground 上(不影响播放器内部的字幕/画面渲染面),
 * 中心透明、边缘按 vignette 值叠加最多 85% 的黑色径向渐变,滑杆拖动即时变化。
 */
internal class VignetteDrawable : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var amount: Float = 0f

    fun setAmount(value: Float) {
        val v = value.coerceIn(0f, 1f)
        if (v == amount) return
        amount = v
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        if (amount <= 1e-4f) return
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val radius = kotlin.math.hypot(b.width().toDouble(), b.height().toDouble()).toFloat() * 0.62f
        val edgeAlpha = (amount * 0.85f * 255f).toInt().coerceIn(0, 255)
        paint.shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(edgeAlpha, 0, 0, 0)),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(b, paint)
    }

    override fun setAlpha(alpha: Int) { /* 透明度由 amount 控制 */ }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

private val filterApplyHandler by lazy { Handler(Looper.getMainLooper()) }
private val pendingFilterApply = HashMap<PlayerController, Runnable>()

/**
 * 把当前滤镜参数同步到播放器,不重新 prepare、不换流。
 *
 * Media3(1.4.1)的 MediaCodecVideoRenderer 只在**该播放器实例第一次 onEnabled** 时看
 * `videoEffects != null` 来决定是否创建 VideoSink(GPU 效果管线),随后把 `hasSetVideoSink`
 * 永久置 true、再也不会创建。从未调用过 setVideoEffects → videoEffects 保持 null → 走直通输出,
 * 之后任何 `setVideoEffects(非空)` 都只会改字段(videoSink==null)而画面毫无变化。
 *
 * - 新播放器实例(此前未成功下发过):首次 prepare 前必须调用一次 `setVideoEffects(effects)`,
 *   即使当前没有滤镜(空列表)也要发,先把 videoSink 建起来,后续点预设/拖滑杆才有效。
 * - 同一播放器实例 force = false(换流/换集/切清晰度前的同步):渲染器会保留已设置的
 *   videoEffects,若效果状态一致则**不再重复调用 setVideoEffects**。切清晰度会重建解码器,
 *   此时再发一条效果更新消息会在流切换瞬间重建 GPU 管线,部分机型直接抛
 *   ExoPlaybackException(表现为开滤镜后切清晰度就播放报错)。
 * - 同一播放器实例 force = true(用户拖滑杆 / 点预设 / 恢复原画 / 出错恢复):参数确实变化,
 *   立即重建效果链。
 */
@OptIn(UnstableApi::class)
internal fun PlayerController.syncLiveVideoEffectsBeforePrepare(force: Boolean = false) {
    pendingFilterApply.remove(this)?.let { filterApplyHandler.removeCallbacks(it) }
    val vig = (uiState.filterParams[FilterKind.VIGNETTE] ?: FilterKind.VIGNETTE.neutral)
        .toFloat().coerceIn(0f, 1f)
    val v = runCatching { view }.getOrNull()
    if (v != null) {
        val fg = v.foreground as? VignetteDrawable
        fg?.setAmount(vig)
    }
    val p = player ?: return
    val effects = liveVideoEffects(uiState.filterParams)
    val initialized = liveEffectsPlayer === p
    if (!initialized) {
        // 首次下发(可以是空列表):建立 VideoSink 管线,否则后续实时滤镜永远不会生效。
        runCatching { p.setVideoEffects(effects) }
            .onSuccess {
                liveEffectsPlayer = p
                liveEffectsApplied = effects.isNotEmpty()
            }
            .onFailure {
                liveEffectsPlayer = null
                liveEffectsApplied = false
            }
        return
    }
    // 同一播放器实例:效果状态一致且不是强制刷新时不重复调用,避免换流瞬间重配管线报错。
    if (!force && liveEffectsApplied == effects.isNotEmpty()) return
    runCatching { p.setVideoEffects(effects) }
        .onSuccess { liveEffectsApplied = effects.isNotEmpty() }
        .onFailure {
            liveEffectsPlayer = null
            liveEffectsApplied = false
        }
}

/**
 * 播放器出错时关闭本地滤镜,便于兜底重试时走原生渲染管线恢复播放。
 * 返回是否原本存在生效中的滤镜。
 */
@OptIn(UnstableApi::class)
internal fun PlayerController.disableLocalFiltersForRecovery(): Boolean {
    if (!hasActiveFilterParams(uiState.filterParams)) return false
    uiState.filterParams = defaultFilterParams()
    uiState.filterError = ""
    syncLiveVideoEffectsBeforePrepare(force = true)
    return true
}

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
        syncLiveVideoEffectsBeforePrepare(force = true)
    }
    if (immediate) {
        run.run()
    } else {
        pendingFilterApply[this] = run
        filterApplyHandler.postDelayed(run, 48L)
    }
}