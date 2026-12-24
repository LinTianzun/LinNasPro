package com.linnaspro.app.ui.theme

import androidx.compose.ui.graphics.Color
import com.linnaspro.app.compose.LinNasComposeTheme
import com.linnaspro.app.compose.LinNasColors
import com.linnaspro.app.ui.doc.novelColorsFor
import com.linnaspro.app.ui.home.heroGradientColors
import com.linnaspro.app.ui.player.playerPaletteFor
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对比度核心函数单测 + 十主题「正文/辅助/弹层」配对的对比度护栏。
 *
 * 起因：用户两次投诉「弹框字看不清」。除了修个别组件，这里把对比度变成可执行的数字护栏——
 * 任何主题、任何弹层容器/正文配对的对比度低于阈值，单测直接红，防止再回退。
 *
 * 阈值：正文字号 >= 4.5，辅助文字 >= 3.0（WCAG AA）。
 */
class ContrastTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    /** Compose Color → ARGB Int（纯 Kotlin，避开 android.graphics，JVM 单测可用）。 */
    private fun Color.argb(): Int {
        fun c(v: Float): Int = (v * 255f).roundToInt().coerceIn(0, 255)
        return (c(alpha) shl 24) or (c(red) shl 16) or (c(green) shl 8) or c(blue)
    }

    // ---------------------------------------------------------------- 纯函数

    @Test
    fun `黑白对比度为21比1`() {
        val r = Contrast.contrastRatio(black, white)
        assertTrue("黑/白应约等于 21:1,实际 $r", abs(r - 21.0) < 0.05)
        // 与顺序无关
        assertEquals(r, Contrast.contrastRatio(white, black), 1e-9)
    }

    @Test
    fun `同色对比度为1比1`() {
        assertEquals(1.0, Contrast.contrastRatio(black, black), 1e-9)
        assertEquals(1.0, Contrast.contrastRatio(0xFF3A7BD5.toInt(), 0xFF3A7BD5.toInt()), 1e-9)
        assertEquals(1.0, Contrast.contrastRatio(white, white), 1e-9)
    }

    @Test
    fun `灰阶亮度单调且落在一比21之间`() {
        // 相对亮度：纯黑 0、纯白 1、中间灰在 (0,1)
        assertEquals(0.0, Contrast.relativeLuminance(black), 1e-9)
        assertEquals(1.0, Contrast.relativeLuminance(white), 1e-9)
        val midLum = Contrast.relativeLuminance(0xFF808080.toInt())
        assertTrue("中灰亮度应在 0~1 之间,实际 $midLum", midLum in 0.0..1.0)

        // 越深的灰，对白底的对比度越高（单调递增）
        var prev = 0.0
        for (v in listOf(0xF0, 0xC0, 0x90, 0x60, 0x30, 0x00)) {
            val g = 0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
            val ratio = Contrast.contrastRatio(g, white)
            assertTrue("灰 $v 对白底对比度应随变深递增", ratio > prev)
            prev = ratio
            assertTrue("灰阶对比度必须落在 (1,21) 内", ratio >= 1.0 && ratio <= 21.0)
        }
    }

    @Test
    fun `正文阈值4点5边界与辅助阈值3点0边界`() {
        var bodyBelow = false
        var bodyAbove = false
        var auxBelow = false
        var auxAbove = false
        for (v in 0..255) {
            val g = 0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
            val ratio = Contrast.contrastRatio(g, white)

            // 正文：ok 当且仅当 >= 4.5
            val bodyOk = Contrast.contrastVerdict(g, white, isBody = true) == "ok"
            assertEquals("正文判定应在 4.5 处翻转(gray=$v, ratio=$ratio)", ratio >= Contrast.BODY_MIN, bodyOk)
            if (ratio < Contrast.BODY_MIN) bodyBelow = true else if (ratio > Contrast.BODY_MIN) bodyAbove = true

            // 辅助：ok 当且仅当 >= 3.0
            val auxOk = Contrast.contrastVerdict(g, white, isBody = false) == "ok"
            assertEquals("辅助判定应在 3.0 处翻转(gray=$v, ratio=$ratio)", ratio >= Contrast.AUX_MIN, auxOk)
            if (ratio < Contrast.AUX_MIN) auxBelow = true else if (ratio > Contrast.AUX_MIN) auxAbove = true
        }
        assertTrue("应存在 <4.5 与 >4.5 的中点，才能验证边界", bodyBelow && bodyAbove)
        assertTrue("应存在 <3.0 与 >3.0 的中点，才能验证边界", auxBelow && auxAbove)

        // 恰好踩线的已知值：白底上 0x767676 ≈ 4.5:1
        val near = Contrast.contrastRatio(0xFF767676.toInt(), white)
        assertTrue("0x767676 对白底应在 4.5 附近(实际 $near)", near > 4.4 && near < 4.7)
    }

    @Test
    fun `半透明前景先合成再判定`() {
        // 50% 白叠黑 = 中灰 0x808080
        val over = Contrast.compositeOver(0x80FFFFFF.toInt(), black)
        assertEquals(0xFF, (over ushr 24) and 0xFF)
        assertEquals(0x80, (over ushr 16) and 0xFF)
        assertEquals(0x80, (over ushr 8) and 0xFF)
        assertEquals(0x80, over and 0xFF)

        // 判定等价于「合成后的实色 vs 背景」
        assertEquals(
            Contrast.contrastVerdict(0xFF808080.toInt(), black, isBody = true),
            Contrast.contrastVerdict(0x80FFFFFF.toInt(), black, isBody = true),
        )

        // 全不透明 / 全透明 边界
        assertEquals(0xFF123456.toInt(), Contrast.compositeOver(0xFF123456.toInt(), white))
        assertEquals(white, Contrast.compositeOver(0x00123456, white))
        // 50% 白压黑 = 中灰，对黑底已够正文（约 5.3:1）；更暗的 25% 白压黑应判 low
        assertTrue(
            "50% 白压黑(中灰)对黑应达到正文阈值",
            Contrast.contrastVerdict(0x80FFFFFF.toInt(), black, isBody = true) == "ok",
        )
        assertTrue(
            "25% 白压黑(暗灰)正文应判 'low'",
            Contrast.contrastVerdict(0x40FFFFFF.toInt(), black, isBody = true) == "low",
        )
    }

    // -------------------------------------------------------- 十主题对比度护栏

    /** 正文配对（阈值 4.5）：弹层/页面实际用的「背景 → 正文」。 */
    private fun bodyPairs(c: LinNasColors) = listOf(
        "surface/onSurface(正文)" to (c.surface.argb() to c.text.argb()),
        "surfaceHigh/onSurface(正文)" to (c.surfaceHigh.argb() to c.text.argb()),
        // 弹层实际容器多为 surfaceHigh，正文为 text —— 必须达标
        "primaryContainer/onPrimaryContainer(弹层容器/正文)" to (c.surfaceHigh.argb() to c.text.argb()),
    )

    /** 辅助配对（阈值 3.0）：次要文字 / onSurfaceVariant。 */
    private fun auxPairs(c: LinNasColors) = listOf(
        "surface/onSurfaceVariant(辅助)" to (c.surface.argb() to c.textDim.argb()),
        "surfaceHigh/onSurfaceVariant(辅助)" to (c.surfaceHigh.argb() to c.textDim.argb()),
    )

    private fun assertThemeContrast(keys: List<String>, label: String) {
        val failures = mutableListOf<String>()
        for (key in keys) {
            val c = LinNasComposeTheme.of(key)
            for ((name, pair) in bodyPairs(c)) {
                val (bg, fg) = pair
                val ratio = Contrast.contrastRatio(Contrast.compositeOver(fg, bg), bg)
                if (Contrast.contrastVerdict(fg, bg, isBody = true) != "ok") {
                    failures += "$label/$key $name 正文对比度 ${"%.2f".format(ratio)} < 4.5"
                }
            }
            for ((name, pair) in auxPairs(c)) {
                val (bg, fg) = pair
                val ratio = Contrast.contrastRatio(Contrast.compositeOver(fg, bg), bg)
                if (Contrast.contrastVerdict(fg, bg, isBody = false) != "ok") {
                    failures += "$label/$key $name 辅助对比度 ${"%.2f".format(ratio)} < 3.0"
                }
            }
            // 强调色上文字（按钮/大号标签）按辅助阈值 3.0 兜底
            val fgP = c.onPrimary.argb()
            val bgP = c.primary.argb()
            if (Contrast.contrastVerdict(fgP, bgP, isBody = false) != "ok") {
                failures += "$label/$key primary/onPrimary ${"%.2f".format(Contrast.contrastRatio(fgP, bgP))} < 3.0"
            }
        }
        assertTrue(failures.joinToString("\n", prefix = "主题对比度不达标:\n"), failures.isEmpty())
    }

    @Test
    fun `五套深色主题正文与辅助文字达标`() {
        assertThemeContrast(LinNasComposeTheme.keys.filter { it in LinNasComposeTheme.darkKeys }, "dark")
    }

    @Test
    fun `五套浅色主题正文与辅助文字达标`() {
        assertThemeContrast(LinNasComposeTheme.keys.filter { it !in LinNasComposeTheme.darkKeys }, "light")
    }

    // --------------------------------------- 结构护栏：弹层正文不得用次要文字色

    @Test
    fun `弹层正文使用主文字token`() {
        val root = File("src/main/java/com/linnaspro/app")
        val components = File(root, "ui/compose/LinNasComponents.kt")
        assertTrue("找不到 LinNasComponents.kt", components.isFile)
        val src = components.readText()
        // 统一弹窗的正文色必须绑定 c.text（不是 c.textDim），否则深色主题弹框正文发灰看不清
        assertTrue(
            "LinAlertDialog 的 textContentColor 必须用 c.text（不能用 c.textDim）",
            Regex("textContentColor\\s*=\\s*c\\.text\\b").containsMatchIn(src) &&
                !Regex("textContentColor\\s*=\\s*c\\.textDim").containsMatchIn(src),
        )
        // 确认/提示弹窗的正文同样必须走 lin.text
        val bodyTextCount = Regex("Text\\(text,\\s*color\\s*=\\s*lin\\.text\\)").findAll(src).count()
        assertTrue("ConfirmDialog/InfoDialog 正文应为 lin.text(找到 $bodyTextCount 处)", bodyTextCount >= 2)
        assertTrue("弹层正文不应再用 lin.textDim 作为正文色", !src.contains("Text(text, color = lin.textDim)"))
    }

    // -------------------------------------------- hero 渐变对比度护栏(A-P2-8)

    // --------------------------------------- 小说入口卡 / 书架 / 抽屉 / 播放器对比度(P1)

    @Test
    fun `五套浅色主题小说入口书架抽屉强调文字与按钮对比度达标`() {
        val failures = mutableListOf<String>()
        for (key in listOf("light", "mono", "warm", "lilac", "blush")) {
            val c = LinNasComposeTheme.of(key)
            val n = novelColorsFor(c)
            // 入口卡渐变 = card → accentSoft；书架 / 抽屉容器 = card / alt / bg
            val bodyPairs = listOf(
                "正文/card" to (n.card to n.text),
                "正文/alt" to (n.alt to n.text),
                "正文/bg" to (n.bg to n.text),
                "正文/accentSoft" to (n.accentSoft to n.text),
                "强调字/card" to (n.card to n.accent),
                "强调字/alt" to (n.alt to n.accent),
                "强调字/bg" to (n.bg to n.accent),
                "强调字/accentSoft(入口徽章/选中胶囊)" to (n.accentSoft to n.accent),
                "按钮字/强调底" to (n.accent to n.onAccent),
            )
            for ((name, pair) in bodyPairs) {
                val (bg, fg) = pair
                val ratio = Contrast.contrastRatio(fg.argb(), bg.argb())
                if (ratio < Contrast.BODY_MIN) failures += "$key $name ${"%.2f".format(ratio)} < 4.5"
            }
            val auxPairs = listOf(
                "辅助/card" to (n.card to n.dim),
                "辅助/alt" to (n.alt to n.dim),
                "辅助/bg" to (n.bg to n.dim),
            )
            for ((name, pair) in auxPairs) {
                val (bg, fg) = pair
                val ratio = Contrast.contrastRatio(fg.argb(), bg.argb())
                if (ratio < Contrast.BODY_MIN) failures += "$key $name ${"%.2f".format(ratio)} < 4.5"
            }
        }
        assertTrue(failures.joinToString("\n", prefix = "小说浅色主题对比度不达标:\n"), failures.isEmpty())
    }

    @Test
    fun `五套浅色主题播放器玻璃面板文字对比度达标`() {
        val failures = mutableListOf<String>()
        for (key in listOf("light", "mono", "warm", "lilac", "blush")) {
            val c = LinNasComposeTheme.of(key)
            val p = playerPaletteFor(c)
            // 浅色玻璃卡片底 = cardTop/cardBottom 叠在 panel 上（近似不透明 surface / surfaceHigh）
            val surfaces = listOf("cardTop" to c.surface, "cardBottom" to c.surfaceHigh)
            for ((surfaceName, bg) in surfaces) {
                for ((name, fg) in listOf(
                    "textStrong" to p.glass.textStrong,
                    "textBody" to p.glass.textBody,
                    "textDim" to p.glass.textDim,
                    "textSection" to p.glass.textSection,
                )) {
                    val ratio = Contrast.contrastVerdict(fg.argb(), bg.argb(), isBody = name != "textDim" && name != "textSection")
                    if (ratio != "ok") {
                        val actual = Contrast.contrastRatio(Contrast.compositeOver(fg.argb(), bg.argb()), bg.argb())
                        failures += "$key $name/$surfaceName ${"%.2f".format(actual)}"
                    }
                }
                // 面板选中项文字走主题 primary，必须对卡片底可读
                val ratio = Contrast.contrastRatio(c.primary.argb(), bg.argb())
                if (ratio < Contrast.BODY_MIN) failures += "$key primary/$surfaceName ${"%.2f".format(ratio)} < 4.5"
            }
            // 选项胶囊底 = primary 12% / 14% 叠在卡片底:正文与选中值(TextBody)需达标;
            // 强调色仅作图标 / 描边等非文本元素,按 3:1 检查。
            for ((surfaceName, bg) in surfaces) {
                val optionTint = Contrast.compositeOver(p.glass.optionFill.argb(), bg.argb())
                val activeTint = Contrast.compositeOver(c.primary.copy(alpha = 0.14f).argb(), bg.argb())
                for ((tintName, tint) in listOf("optionFill" to optionTint, "activeTint" to activeTint)) {
                    val bodyRatio = Contrast.contrastRatio(Contrast.compositeOver(p.glass.textBody.argb(), tint), tint)
                    if (bodyRatio < Contrast.BODY_MIN) failures += "$key textBody/$tintName($surfaceName) ${"%.2f".format(bodyRatio)} < 4.5"
                    val strongRatio = Contrast.contrastRatio(Contrast.compositeOver(p.glass.textStrong.argb(), tint), tint)
                    if (strongRatio < Contrast.BODY_MIN) failures += "$key textStrong/$tintName($surfaceName) ${"%.2f".format(strongRatio)} < 4.5"
                    val uiRatio = Contrast.contrastRatio(c.primary.argb(), tint)
                    if (uiRatio < Contrast.AUX_MIN) failures += "$key primary(icon)/$tintName($surfaceName) ${"%.2f".format(uiRatio)} < 3.0"
                }
            }
        }
        assertTrue(failures.joinToString("\n", prefix = "播放器浅色主题对比度不达标:\n"), failures.isEmpty())
    }

    @Test
    fun `hero 渐变两端上的白字对比度达标`() {
        val fg = 0xFFFFFFFF.toInt()
        val failures = mutableListOf<String>()
        for (key in LinNasComposeTheme.keys) {
            val c = LinNasComposeTheme.of(key)
            val stops = heroGradientColors(c)
            for ((i, bg) in stops.withIndex()) {
                val ratio = Contrast.contrastRatio(fg, bg.argb())
                if (ratio < Contrast.BODY_MIN) {
                    failures += "$key/${if (i == 0) "top" else "bottom"} ${"%.2f".format(ratio)} < ${Contrast.BODY_MIN}"
                }
            }
        }
        assertTrue(failures.joinToString("\n", prefix = "hero 渐变白字对比度不达标:\n"), failures.isEmpty())
    }
}
