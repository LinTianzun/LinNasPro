package com.linnaspro.app.ui.player

import androidx.compose.ui.graphics.Color
import com.linnaspro.app.compose.LinNasColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放页配色(2.4.24 起的两套皮肤)纯逻辑单测:
 * 深色主题必须**逐值**保持历史纯黑观感;浅色主题必须完全由当前主题语义色派生。
 */
class PlayerPaletteTest {

    private fun palette(
        ink: Long,
        surface: Long,
        surfaceHigh: Long,
        outline: Long,
        text: Long,
        textDim: Long,
        primary: Long,
    ): LinNasColors = LinNasColors.of(
        ink = ink.toInt(),
        surface = surface.toInt(),
        surfaceHigh = surfaceHigh.toInt(),
        outline = outline.toInt(),
        text = text.toInt(),
        textDim = textDim.toInt(),
        primary = primary.toInt(),
        onPrimary = 0xFF071021.toInt(),
        danger = 0xFFFF7A7A.toInt(),
        success = 0xFF79E2B6.toInt(),
    )

    private val dark = palette(
        0xFF0B0D11, 0xFF14181F, 0xFF1C222C, 0xFF2A323E, 0xFFE9EDF5, 0xFF98A2B3, 0xFF6EA8FE,
    )

    private val light = palette(
        0xFFF5F6F8, 0xFFFFFFFF, 0xFFEDF0F4, 0xFFD5DBE4, 0xFF12161C, 0xFF5B6472, 0xFF285BC8,
    )

    @Test
    fun 深色主题逐值保持历史纯黑观感() {
        val p = playerPaletteFor(dark)
        assertTrue("深色主题应标记 dark", p.dark)
        assertEquals("深色页面底必须纯黑", Color.Black, p.pageBg)
        assertEquals(Color(0x4D000000), p.scrim)
        assertEquals(Color(0xE61C2028), p.panelTop)
        assertEquals(Color(0xE012141A), p.panelMid)
        assertEquals(Color(0xD90E1015), p.panelBottom)
        assertEquals(Color(0x9E171A20), p.glass.cardTop)
        assertEquals(Color(0xC7171A20), p.glass.cardBottom)
        assertEquals(Color(0xFFFFFFFF), p.glass.textStrong)
        assertEquals(Color(0x99FFFFFF), p.glass.textDim)
    }

    @Test
    fun 浅色主题完全由语义色派生() {
        val p = playerPaletteFor(light)
        assertFalse("浅色主题不应标记 dark", p.dark)
        assertEquals("浅色页面底应取主题 ink", light.ink, p.pageBg)
        assertEquals(light.text, p.glass.textStrong)
        assertEquals(light.textDim, p.glass.textDim)
        assertEquals(light.primary, p.glass.segmentUnderline)
        assertEquals("面板底色应取自 surface", light.surface.copy(alpha = 0.97f), p.panelTop)
        assertTrue("浅色卡片应为高不透明白玻璃", p.glass.cardTop.alpha > 0.9f)
        assertTrue("浅色卡片文字应比底色更暗", p.glass.textStrong.luminanceForTest() < 0.5f)
    }

    /** 极简亮度近似,只用于断言「浅色主题下文字是深色」。 */
    private fun Color.luminanceForTest(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
}
