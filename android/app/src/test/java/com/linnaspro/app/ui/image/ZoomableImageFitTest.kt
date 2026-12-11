package com.linnaspro.app.ui.image

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.view.View
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.ImageActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 大图适屏回归(2026-12-11 用户反馈「大图在整个屏幕展示」):
 * drawable 在布局前设好时,post 里的 width 还是 0,矩阵会留成 1:1,4000px 原图按 1:1 绘制
 * 看起来就是铺满屏幕。ZoomableImageView 现在在 onLayout 里兜底 resetToFit。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ZoomableImageFitTest {

    private fun laidOut(w: Int, h: Int, iw: Int, ih: Int): ImageActivity.ZoomableImageView {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val v = ImageActivity.ZoomableImageView(ctx)
        // 先设图、后布局:复现真实时序(ViewPager2 先 bind 再 measure/layout)。
        v.setImageDrawable(BitmapDrawable(ctx.resources, Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888)))
        v.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        v.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idle()
        return v
    }

    private fun scaleOf(v: ImageView): Float {
        val m = FloatArray(9)
        v.imageMatrix.getValues(m)
        return m[Matrix.MSCALE_X]
    }

    @Test
    fun 大图进入即适屏不按原尺寸铺满() {
        val v = laidOut(1080, 2400, 4000, 3000)
        val drawnW = 4000 * scaleOf(v)
        val drawnH = 3000 * scaleOf(v)
        assertTrue("绘制尺寸必须落在视口内: ${drawnW}x$drawnH", drawnW <= 1080.5f && drawnH <= 2400.5f)
        // 宽高比不变;长边贴满(max(fit) 与 min(fit) 中取小,故 1080/4000 生效)
        assertEquals(1080f / 4000f, scaleOf(v), 0.001f)
    }

    @Test
    fun 小图等比放大到适屏宽度() {
        val v = laidOut(1080, 2400, 200, 100)
        val m = FloatArray(9)
        v.imageMatrix.getValues(m)
        // 适屏基准 = min(vw/dw, vh/dh) = 5.4,宽高比不变,左右留白为 0、上下居中。
        assertEquals(1080f / 200f, scaleOf(v), 0.001f)
        assertEquals(0f, m[Matrix.MTRANS_X], 0.5f)
        assertEquals((2400f - 100f * scaleOf(v)) / 2f, m[Matrix.MTRANS_Y], 0.5f)
    }
}
