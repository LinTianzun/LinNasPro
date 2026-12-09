package com.linnaspro.app.ui

import android.widget.ImageView
import coil.load
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale

/** 缩略图目标尺寸的默认边长(控件还没测量出来时用)。 */
internal const val DEFAULT_THUMB_PX = 256

/** 缩略图解码尺寸的上限,避免 4K 屏把原图整张解到内存里。 */
internal const val MAX_THUMB_PX = 1024

/** 下限:太小的目标会让小图糊成一片,不如直接按 64 解。 */
internal const val MIN_THUMB_PX = 64

/**
 * 按控件实测宽高算缩略图解码尺寸。
 *
 * - 控件已测量:用实测值,让 Coil 只解到屏幕真正需要的像素(此前是原图整张解码);
 * - 还没测量(width/height 为 0):回退到 [fallback](默认 256),不至于请求 0×0;
 * - 统一夹在 [MIN_THUMB_PX]..[MAX_THUMB_PX],防止异常布局给出天文数字。
 *
 * 纯函数,单测直接覆盖(`ThumbRequestSizeTest`)。
 */
internal fun thumbRequestSize(w: Int, h: Int, fallback: Int = DEFAULT_THUMB_PX): Pair<Int, Int> {
    val fw = if (w > 0) w else fallback
    val fh = if (h > 0) h else fallback
    return fw.coerceIn(MIN_THUMB_PX, MAX_THUMB_PX) to fh.coerceIn(MIN_THUMB_PX, MAX_THUMB_PX)
}

/**
 * 全 App 缩略图统一入口:按控件尺寸解码 + `INEXACT` 精度(允许复用略大/略小的缓存命中)。
 *
 * 之前各处直接 `ImageView.load(url)`,目标尺寸沿用原图 —— 50 张同屏时等于把 50 张原图
 * 一起解进内存,大图列表滚动时 GC 抖动明显。这里统一收口后,调用方仍然可以追加
 * `placeholder` / `error` / `diskCachePolicy` 等参数(最后一个 builder 生效)。
 */
fun ImageView.loadThumb(
    url: String?,
    fallbackPx: Int = DEFAULT_THUMB_PX,
    builder: ImageRequest.Builder.() -> Unit = {},
) {
    val (w, h) = thumbRequestSize(width, height, fallbackPx)
    load(url) {
        size(w, h)
        precision(Precision.INEXACT)
        scale(Scale.FILL)
        builder()
    }
}
