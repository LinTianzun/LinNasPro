package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T1 第三批护栏：空态统一、主题属性兜底、输入框可保存、暗色判定来源。
 *
 * 这些都属于「代码结构约定」，用源码断言比截图更稳（截图只能证明某一屏长什么样）。
 */
class EmptyStateTest {

    private fun mainDir(): File {
        val candidates = listOf("src/main/java/com/linnaspro/app", "app/src/main/java/com/linnaspro/app", "../app/src/main/java/com/linnaspro/app")
        for (c in candidates) {
            val f = File(c)
            if (f.isDirectory) return f
        }
        error("src/main not found from ${File(".").absolutePath}")
    }

    private fun mainFile(relative: String): File {
        val f = File(mainDir(), relative)
        assertTrue("missing source file: $relative", f.isFile)
        return f
    }

    private fun kotlinSources(): List<File> =
        mainDir().walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()

    @Test
    fun `空态插画只有一个实现`() {
        val hits = kotlinSources().filter { it.readText().contains("fun EmptyIllustration(") }
        assertEquals("EmptyIllustration 只允许在 ui/common/EmptyState.kt 里定义一次", listOf("EmptyState.kt"), hits.map { it.name })
    }

    @Test
    fun `四套页面空态都委托EmptyStateView`() {
        val delegates = listOf(
            "ui/compose/LinNasComponents.kt",
            "ui/media/MediaScreenStates.kt",
            "ui/trash/TrashScreen.kt",
            "ui/files/FilesHeader.kt",
        )
        for (rel in delegates) {
            val src = mainFile(rel).readText()
            assertTrue("$rel 应该委托 EmptyStateView", src.contains("EmptyStateView("))
            assertFalse("$rel 不应再自己画插画", src.contains("EmptyIllustration("))
        }
    }

    @Test
    fun `回收站有独立插画分支`() {
        val src = mainFile("ui/common/EmptyState.kt").readText()
        assertTrue(src.contains("EmptyKind.Trash ->"))
        assertTrue(src.contains("EmptyStateView("))
    }

    @Test
    fun `主题属性缺失时不静默兜底`() {
        val src = mainFile("ThemeColors.kt").readText()
        assertTrue("必须显式判断属性是否存在", src.contains("hasValue(0)"))
        assertTrue("缺失时 debug 下要留日志", src.contains("BuildConfig.DEBUG") && src.contains("Log.w("))
    }

    @Test
    fun `输入弹层文本可保存`() {
        val src = mainFile("ui/sheet/SheetDialogs.kt").readText()
        assertTrue(src.contains("rememberSaveable(state)"))
    }

    @Test
    fun `暗色判定来自主题底色`() {
        val src = mainFile("compose/LinNasColors.kt").readText()
        assertTrue("isDark 必须由 ink 的亮度推导，不能走 ThemeColors 兜底色", src.contains("luminance(ink)"))
    }
}
