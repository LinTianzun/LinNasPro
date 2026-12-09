package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B4：主题色的兜底值不能再写死。
 *
 * [com.linnaspro.app.ThemeColors] 的兜底色曾写死 `0xFF88919F`——十套主题明暗差很大,
 * 写死的中性灰在浅色主题上是"深灰字压浅底"的可读性事故。现在它必须向平台要
 * `?android:attr/textColorSecondary`,跟随主题明暗。
 */
class ThemeFallbackGuardTest {

    private fun src(): File {
        val f = File("src/main/java/com/linnaspro/app/ThemeColors.kt")
        assertTrue("找不到 ThemeColors.kt：${f.absolutePath}", f.exists())
        return f
    }

    @Test
    fun noHardcodedArgbFallback() {
        val text = src().readText()
        val literals = Regex("0x[Ff][Ff][0-9A-Fa-f]{6}").findAll(text).map { it.value }.toList()
        assertTrue(
            "ThemeColors.kt 不得再出现写死的 ARGB 字面量（找到 $literals）；兜底色必须来自主题。",
            literals.isEmpty(),
        )
    }

    @Test
    fun fallbackComesFromPlatformThemeAttribute() {
        val text = src().readText()
        assertTrue(
            "兜底色必须取自 android.R.attr.textColorSecondary，才能跟随主题明暗",
            text.contains("android.R.attr.textColorSecondary"),
        )
    }
}
