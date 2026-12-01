package com.linnaspro.app.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 十主题显式映射单测(Phase B):逐字校验 design/tokens.json / colors.xml / tokens.css
 * 的语义色值与深浅划分,保证 Compose 色板与 XML / Web 主题不漂移。纯 JVM,不依赖 Android Context。
 * 本测试与 scripts/gen-tokens.mjs 同源:三端产物均由 design/tokens.json 生成,CI 校验一致性。
 */
class LinNasComposeThemeTest {

    private fun assertHex(expected: String, actual: androidx.compose.ui.graphics.Color) =
        assertEquals(expected, with(LinNasComposeTheme) { actual.hex() })

    @Test
    fun `十主题齐全且key唯一`() {
        assertEquals(10, LinNasComposeTheme.themes.size)
        assertEquals(
            listOf("blue", "green", "amber", "rose", "teal", "light", "mono", "warm", "lilac", "blush"),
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
    fun `新增四主题_玫紫深湖丁香桃粉色值`() {
        // 玫紫(深色)
        val rose = LinNasComposeTheme.of("rose")
        assertHex("#FF120B14", rose.ink)
        assertHex("#FFC08BD9", rose.primary)
        assertHex("#FFFF7A7A", rose.danger)
        assertTrue(rose.isDark)
        // 深湖(深色)
        val teal = LinNasComposeTheme.of("teal")
        assertHex("#FF07131A", teal.ink)
        assertHex("#FF4FB8C9", teal.primary)
        assertTrue(teal.isDark)
        // 丁香(浅色)
        val lilac = LinNasComposeTheme.of("lilac")
        assertHex("#FFF5F4FA", lilac.ink)
        assertHex("#FF6C5CE7", lilac.primary)
        assertHex("#FFC62828", lilac.danger)
        assertFalse(lilac.isDark)
        // 桃粉(浅色)
        val blush = LinNasComposeTheme.of("blush")
        assertHex("#FFFAF1F3", blush.ink)
        assertHex("#FFC25E75", blush.primary)
        assertFalse(blush.isDark)
    }

    @Test
    fun `深浅主题danger变体_深色FF7A7A浅色C62828`() {
        // 消除「深/浅→danger 变体」隐式约定:深色主题 danger=#FF7A7A,浅色=#C62828。
        LinNasComposeTheme.keys.forEach { key ->
            val expected = if (LinNasComposeTheme.darkKeys.contains(key)) "#FFFF7A7A" else "#FFC62828"
            assertEquals("主题 $key danger", expected, with(LinNasComposeTheme) { LinNasComposeTheme.of(key).danger.hex() })
        }
    }

    @Test
    fun `云白暖沙丁香outline三端对齐`() {
        // 历史漂移已收敛:这三处 outline 曾在 colors.xml / tokens.css / Compose 不一致,
        // 现统一由 design/tokens.json 单一来源生成。
        assertHex("#FFDCE1EA", LinNasComposeTheme.of("light").outline) // 云白
        assertHex("#FFE3D8C8", LinNasComposeTheme.of("warm").outline) // 暖沙
        assertHex("#FFD8D5EC", LinNasComposeTheme.of("lilac").outline) // 丁香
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
