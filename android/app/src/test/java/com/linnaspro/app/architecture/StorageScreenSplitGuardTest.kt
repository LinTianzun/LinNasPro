package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 存储分析页:界面必须在 Compose 屏里,Activity 只剩状态拉取与交互。
 */
class StorageScreenSplitGuardTest {

    private val root: File = File("src/main/java/com/linnaspro/app")

    private fun read(rel: String): String = File(root, rel).readText()

    @Test
    fun activityStaysThin() {
        val src = read("StorageActivity.kt")
        assertTrue("必须挂载 StorageScreen", src.contains("StorageScreen("))
        assertFalse("卡片 composable 不得抄回 Activity", src.contains("private fun DonutCard("))
        assertFalse("存储页快照类应移到 ui/storage", src.contains("private class StoragePage("))
        val lines = src.lines().size
        assertTrue("StorageActivity.kt 现为 $lines 行,超过 300 行上限", lines <= 300)
    }

    @Test
    fun screenFileCarriesCards() {
        val src = read("ui/storage/StorageScreen.kt")
        assertTrue("必须有 StorageScreen 入口", src.contains("internal fun StorageScreen("))
        assertTrue("页面快照类留在 Screen 文件", src.contains("internal class StoragePage("))
        listOf("DonutCard", "TrendCard", "KindCard", "CleanupCard", "DupCard", "PatrolCard", "RulesCard", "JobsCard")
            .forEach { assertTrue("$it 必须留在 Screen 文件", src.contains("private fun $it(")) }
    }
}
