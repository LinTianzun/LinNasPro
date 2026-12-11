package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 检查更新页:界面必须是 Compose,且 composable 不得再堆回 Activity。
 *
 * 挡两件事:
 * 1. 有人把 VersionBody / 卡片 / 待装日志的 composable 抄回 VersionCheckActivity.kt(页面再次膨胀);
 * 2. 有人把 VersionScreen 从 Compose 树里摘掉、退回 XML 或 View 拼装。
 */
class VersionScreenSplitGuardTest {

    private val root: File = File("src/main/java/com/linnaspro/app")

    private fun read(rel: String): String = File(root, rel).readText()

    @Test
    fun activityStaysThinAndRendersComposeScreen() {
        val src = read("VersionCheckActivity.kt")
        assertTrue("必须挂载 Compose 版的 VersionScreen", src.contains("VersionScreen("))
        assertFalse("正文 composable 不得抄回 Activity", src.contains("private fun VersionBody("))
        assertFalse("待装日志卡片不得抄回 Activity", src.contains("private fun PendingLogCard("))
        assertFalse("版本要点解析不得抄回 Activity", src.contains("private fun pointsOf("))
        val lines = src.lines().size
        assertTrue("VersionCheckActivity.kt 现为 $lines 行,超过 620 行上限", lines <= 620)
    }

    @Test
    fun screenFileCarriesTheComposables() {
        val src = read("ui/version/VersionScreen.kt")
        assertTrue("必须有 VersionScreen 入口", src.contains("internal fun VersionScreen("))
        assertTrue("页面状态必须独立成类", src.contains("internal class VersionUiState"))
        assertTrue("待装日志卡片留在 Screen 文件", src.contains("private fun PendingLogCard("))
        assertTrue("版本要点解析留在 Screen 文件", src.contains("internal fun pointsOf("))
    }

    @Test
    fun stateClassUsesComposeState() {
        val src = read("ui/version/VersionScreen.kt")
        assertTrue("状态字段必须用 mutableStateOf 驱动重组", src.contains("mutableStateOf"))
        assertFalse("状态类不得引用 Activity 生命周期", src.contains("lifecycleScope"))
    }
}
