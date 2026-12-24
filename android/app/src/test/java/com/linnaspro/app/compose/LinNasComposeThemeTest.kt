package com.linnaspro.app.compose

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 十主题显式映射单测(Phase B):校验深浅划分与关键色值,并**直接读 res/values/colors.xml**
 * 逐值比对 Compose 色板(B3 起由「硬编码自证」改为真漂移校验)。
 *
 * 三端产物都由 design/tokens.json 生成:CI 另有 `node scripts/gen-tokens.mjs && git diff --exit-code`
 * 挡住 tokens.json 与产物漂移;这里再从 JVM 侧挡住「产物与 Compose 表」漂移,两层互不替代。
 * 纯 JVM,不依赖 Android Context。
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
        assertHex("#FF286C5C", c.primary)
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
        assertHex("#FF6050E2", lilac.primary)
        assertHex("#FFC62828", lilac.danger)
        assertFalse(lilac.isDark)
        // 桃粉(浅色)
        val blush = LinNasComposeTheme.of("blush")
        assertHex("#FFFAF1F3", blush.ink)
        assertHex("#FFA93D55", blush.primary)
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

    // ---------- colors.xml 真漂移校验(2026-12-07 B3) ----------

    private fun colorsXmlFile(): File {
        val rel = "src/main/res/values/colors.xml"
        return listOf(File(rel), File("app/$rel"), File("../app/$rel"))
            .firstOrNull { it.isFile }
            ?: error("colors.xml not found (cwd=${File(".").absolutePath})")
    }

    /** 解析 colors.xml 的 `<color name="x">#RRGGBB</color>`(本文件是生成产物,格式稳定)。 */
    private fun readColorsXml(): Map<String, String> {
        val re = Regex("<color name=\"([^\"]+)\">\\s*(#[0-9A-Fa-f]+)\\s*</color>")
        return re.findAll(colorsXmlFile().readText()).associate {
            it.groupValues[1] to it.groupValues[2].uppercase()
        }
    }

    /** XML 是 #RRGGBB,Compose hex() 是 #AARRGGBB;统一成 RRGGBB 再比。 */
    private fun assertXmlColor(xml: Map<String, String>, name: String, color: androidx.compose.ui.graphics.Color) {
        val actual = xml[name] ?: throw AssertionError("colors.xml 缺少 $name")
        val expected = with(LinNasComposeTheme) { color.hex() }.removePrefix("#").takeLast(6)
        assertEquals("colors.xml 的 $name 与 Compose 色板漂移", expected, actual.removePrefix("#").takeLast(6))
    }

    @Test
    fun `colorsXml的t_star与Compose色板逐值一致`() {
        val xml = readColorsXml()
        LinNasComposeTheme.keys.forEach { key ->
            val c = LinNasComposeTheme.of(key)
            assertXmlColor(xml, "t_${key}_ink", c.ink)
            assertXmlColor(xml, "t_${key}_surface", c.surface)
            assertXmlColor(xml, "t_${key}_surface_high", c.surfaceHigh)
            assertXmlColor(xml, "t_${key}_outline", c.outline)
            assertXmlColor(xml, "t_${key}_text", c.text)
            assertXmlColor(xml, "t_${key}_text_dim", c.textDim)
            assertXmlColor(xml, "t_${key}_primary", c.primary)
            assertXmlColor(xml, "t_${key}_on_primary", c.onPrimary)
            assertXmlColor(xml, "t_${key}_danger", c.danger)
            assertXmlColor(xml, "t_${key}_success", c.success)
        }
    }

    @Test
    fun `colorsXml的主题集合与Compose色板一致`() {
        val xmlKeys = readColorsXml().keys
            .filter { it.startsWith("t_") }
            .map { it.removePrefix("t_").substringBefore("_") }
            .toSet()
        assertEquals("colors.xml 的主题 key 与 LinNasComposeTheme 不一致", LinNasComposeTheme.keys.toSet(), xmlKeys)
    }

    @Test
    fun `colorsXml组件专用色仍在`() {
        // 组件专用色(非主题化)由 tokens.json 的 androidComponentColors 生成;space_input_stroke 与
        // bg_space_input.xml 已随 lint 清理一并删除,这里改守仍在使用的遮罩与小说封面组件色。
        val xml = readColorsXml()
        assertTrue("colors.xml 缺少 scrim", xml.containsKey("scrim"))
        assertTrue("colors.xml 缺少 novel_on_cover", xml.containsKey("novel_on_cover"))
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
