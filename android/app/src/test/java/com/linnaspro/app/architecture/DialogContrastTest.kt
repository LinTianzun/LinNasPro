package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 弹窗文字对比度护栏(第 109 轮「弹窗还是看不清字」)。
 *
 * 根因:Dialog / Sheet 是独立窗口,Material3 的 `LocalContentColor` 在这些组合里会退回
 * 默认纯黑;若页面又是深色主题(深底 + 黑字)就几乎不可读。这里锁三件事,防止回退:
 * 1. `LinNasTheme` 必须在主题根显式提供 `LocalContentColor = lin.text`,让所有未写色的
 *    正文自动跟随主题(而不是默认黑);
 * 2. 原生 `android:alertDialogTheme` 必须配置,并显式设置正文/次要文字/背景色;
 * 3. `ui/sheet`、`ui/compose` 里的弹层源码不得把文字色写死成 `Color.Black` / `0xFF000000`
 *    这类与深色底冲突的值(颜色只走 `LinNasColors.text` / `textDim` / 主题属性)。
 */
class DialogContrastTest {

    private val javaRoot = File("src/main/java/com/linnaspro/app")

    private fun read(path: String): String {
        val f = File(path)
        assertTrue("找不到文件:$path", f.isFile)
        return f.readText()
    }

    @Test
    fun themeProvidesThemedContentColor() {
        val src = read("src/main/java/com/linnaspro/app/compose/LinNasTheme.kt")
        assertTrue(
            "LinNasTheme 必须提供 LocalContentColor = lin.text,否则弹层正文在深色主题下会退回黑字",
            Regex("LocalContentColor\\s+provides\\s+lin\\.text").containsMatchIn(src),
        )
    }

    @Test
    fun nativeAlertDialogThemeConfigured() {
        val themes = read("src/main/res/values/themes.xml")
        val count = Regex("android:alertDialogTheme").findAll(themes).count()
        assertTrue(
            "深色与浅色基础主题都要设置 android:alertDialogTheme(当前 $count 处)",
            count >= 2,
        )
        val styles = read("src/main/res/values/styles.xml")
        for (required in listOf(
            "Theme.LinNasPro.Dialog.Alert",
            "android:textColorPrimary",
            "android:textColorSecondary",
            "android:colorBackground",
            "colorSurface",
        )) {
            assertTrue("styles.xml 的弹窗主题缺少 $required", styles.contains(required))
        }
    }

    @Test
    fun dialogAndSheetTextAvoidsHardcodedBlack() {
        val dirs = listOf(
            File(javaRoot, "ui/sheet"),
            File(javaRoot, "ui/compose"),
        )
        val banned = listOf("Color.Black", "Color(0xFF000000")
        val offenders = mutableListOf<String>()
        dirs.filter { it.isDirectory }.forEach { dir ->
            dir.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
                // 只看代码行,注释里描述历史实现不算
                f.readLines().forEachIndexed { i, line ->
                    if (line.trimStart().startsWith("//") || line.trimStart().startsWith("*")) return@forEachIndexed
                    if (banned.any { line.contains(it) }) offenders += "${f.name}:${i + 1} :: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "弹层(ui/sheet、ui/compose)不得把文字色写死成纯黑,改用 LinNasColors.text/textDim —— $offenders",
            offenders.isEmpty(),
        )
    }
}
