package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 缩略图解码尺寸的纯逻辑(Coil 封装配套)。
 *
 * 之前各处直接 `load(url)`,目标尺寸沿用原图:同屏几十张大图一起整张解码,
 * 内存峰值与 GC 抖动都上去了。这里钉住「按控件尺寸取、未测量回退、上下限夹紧」三条口径。
 */
@RunWith(RobolectricTestRunner::class)
class ThumbRequestSizeTest {

    @Test
    fun usesMeasuredSizeWhenViewIsLaidOut() {
        assertEquals(320 to 180, com.linnaspro.app.ui.thumbRequestSize(320, 180))
    }

    @Test
    fun fallsBackWhenNotMeasured() {
        assertEquals(256 to 256, com.linnaspro.app.ui.thumbRequestSize(0, 0))
        assertEquals(256 to 96, com.linnaspro.app.ui.thumbRequestSize(0, 96))
    }

    @Test
    fun clampsToSaneBounds() {
        // 4K 屏上的超大控件不该把整张原图解进内存
        assertEquals(1024 to 1024, com.linnaspro.app.ui.thumbRequestSize(3840, 2160))
        // 1px 的极端布局值也不能请求 0 尺寸
        assertEquals(64 to 64, com.linnaspro.app.ui.thumbRequestSize(1, 1))
    }

    @Test
    fun customFallbackIsHonoured() {
        assertEquals(512 to 512, com.linnaspro.app.ui.thumbRequestSize(0, 0, 512))
    }
}
