package com.linnaspro.app

import com.linnaspro.app.ui.image.ImageBackdrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 图片查看器自适应背景:取色 / 压暗 / 渐变端点(纯整数运算,无需 Robolectric)。 */
class ImageBackdropTest {

    @Test
    fun luminanceUsesPerceivedWeights() {
        assertEquals(1f, ImageBackdrop.luminance(0xFFFFFF), 0.01f)
        assertEquals(0f, ImageBackdrop.luminance(0x000000), 0.01f)
        // 纯绿比纯蓝亮得多(0.7152 vs 0.0722)
        assertTrue(
            ImageBackdrop.luminance(0x00FF00) > ImageBackdrop.luminance(0x0000FF),
        )
    }

    @Test
    fun dimToNeverBrightens() {
        for (c in listOf(0xFFFFFF, 0x808080, 0x123456)) {
            val out = ImageBackdrop.dimTo(c, 0.3f)
            assertTrue(
                "dimTo 不应提亮: $c",
                ImageBackdrop.luminance(out) <= ImageBackdrop.luminance(c) + 0.001f,
            )
        }
    }

    @Test
    fun blendHitsBothEnds() {
        // blend 返回不透明色(alpha 置 0xFF),只比 RGB
        assertEquals(0x000000, ImageBackdrop.blend(0x000000, 0xFFFFFF, 0f) and 0xFFFFFF)
        assertEquals(0xFFFFFF, ImageBackdrop.blend(0x000000, 0xFFFFFF, 1f) and 0xFFFFFF)
        val mid = ImageBackdrop.blend(0x000000, 0xFFFFFF, 0.5f)
        val r = (mid shr 16) and 0xFF
        assertTrue("中间值 $mid", r in 0x7C..0x84)
    }

    @Test
    fun stopsDarkenFromTopToBottom() {
        val light = ImageBackdrop.stops(0xFFFFFF, 0x0E1014, null, lightTheme = true)
        assertEquals(2, light.size)
        // 顶部比底部亮:图片区上方余量、底栏处最暗
        assertTrue(ImageBackdrop.luminance(light[0]) >= ImageBackdrop.luminance(light[1]))
        // 浅色主题要压得够暗,才能托住白字
        assertTrue(ImageBackdrop.luminance(light[0]) < 0.35f)
    }

    @Test
    fun dominantTintKeepsContrast() {
        val plain = ImageBackdrop.stops(0x121418, 0x05060A, null, lightTheme = false)
        val tinted = ImageBackdrop.stops(0x121418, 0x05060A, 0xFF6EA8FE.toInt(), lightTheme = false)
        // 主色会改变底色,但整体仍是暗色(顶栏白字可读)
        assertTrue(plain[0] != tinted[0])
        assertTrue(ImageBackdrop.luminance(tinted[0]) < 0.30f)
    }
}
