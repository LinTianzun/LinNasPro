package com.linnaspro.app.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 六主题显式映射单测(Phase B):逐字校验 colors.xml / DESIGN.md 的语义色值与深浅划分,
 * 保证 Compose 色板与 XML 主题不漂移。纯 JVM,不依赖 Android Context。
 */
class LinNasComposeThemeTest {

    private fun assertHex(expected: String, actual: androidx.compose.ui.graphics.Color) =
        assertEquals(expected, with(LinNasComposeTheme) { actual.hex() })

    @Test
    fun `六主题齐全且顺序与ThemeStore一致`() {
        assertEquals(6, LinNasComposeTheme.themes.size)
        assertEquals(
            listOf("blue", "green", "amber", "light", "mono", "warm"),
            LinNasComposeTheme.keys,
        )
        LinNasComposeTheme.keys.forEach { assertTrue(LinNasComposeTheme.themes.containsKey(it)) }
    }

    @Test
    fun `墨蓝主题色值`() {
        val c = LinNasComposeTheme.of("blue")
        assertHex("#FF0B0D11", c.ink)
        assertHex("#FF14181F", c.surface)
        assertHex("#FF6EA8FE", c.primary)
        assertHex("#FF071021", c.onPrimary)
        assertHex("#FFFF7A7A", c.danger)
        assertHex("#FF79E2B6", c.success)
        assertTrue(c.isDark)
    }

    @Test
    fun `墨绿主题色值`() {
        val c = LinNasComposeTheme.of("green")
        assertHex("#FF06100C", c.ink)
        assertHex("#FF59D3A6", c.primary)
        assertHex("#FF04140D", c.onPrimary)
        assertTrue(c.isDark)
    }

    @Test
    fun `琥珀主题色值`() {
        val c = LinNasComposeTheme.of("amber")
        assertHex("#FF100D08", c.ink)
        assertHex("#FFE7B368", c.primary)
        assertHex("#FF1A1206", c.onPrimary)
        assertTrue(c.isDark)
    }

    @Test
    fun `青瓷主题色值_浅色与浅色danger`() {
        val c = LinNasComposeTheme.of("mono")
        assertHex("#FFE8F1ED", c.ink)
        assertHex("#FFFFFFFF", c.surface)
        assertHex("#FF2E7D6B", c.primary)
        assertHex("#FFC62828", c.danger)
        assertHex("#FF1B7D5A", c.success)
        assertFalse(c.isDark)
    }

    @Test
    fun `云白主题色值`() {
        val c = LinNasComposeTheme.of("light")
        assertHex("#FFF4F6FA", c.ink)
        assertHex("#FF285BC8", c.primary)
        assertFalse(c.isDark)
    }

    @Test
    fun `暖沙主题色值`() {
        val c = LinNasComposeTheme.of("warm")
        assertHex("#FFFAF6F1", c.ink)
        assertHex("#FFA0521B", c.primary)
        assertFalse(c.isDark)
    }

    @Test
    fun `深浅划分与ThemeStore的dark标志一致`() {
        LinNasComposeTheme.keys.forEach { key ->
            val isDarkTheme = LinNasComposeTheme.darkKeys.contains(key)
            assertEquals("主题 $key 深浅划分", isDarkTheme, LinNasComposeTheme.of(key).isDark)
        }
    }

    @Test
    fun `未知key回退墨蓝`() {
        assertEquals(LinNasComposeTheme.of("blue"), LinNasComposeTheme.of("not-exist"))
        assertEquals(LinNasComposeTheme.of("blue"), LinNasComposeTheme.of(""))
    }

    @Test
    fun `每个主题十个语义色齐全且alpha为不透明`() {
        LinNasComposeTheme.keys.forEach { key ->
            val c = LinNasComposeTheme.of(key)
            listOf(c.ink, c.surface, c.surfaceHigh, c.outline, c.text, c.textDim,
                c.primary, c.onPrimary, c.danger, c.success).forEach { color ->
                assertEquals(1.0f, color.alpha, 0.001f)
            }
        }
    }
}
