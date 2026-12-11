package com.linnaspro.app

import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.isDestructiveAction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A-18 第一批(Compose 版动作单)的护栏。
 *
 * 只验纯逻辑 + 源码契约:动作单的排版靠 Roborazzi 基线兜,这里保证「危险动作判定」不变,
 * 并且不会有人再把文件页动作单改回 View 层 `Sheet`。
 */
class ActionSheetTest {

    private val deleteWord = "删除"
    private val clearWord = "清空"
    private val removeWord = "移除"

    @Test
    fun `删除开头的动作算危险`() {
        assertTrue(isDestructiveAction("删除", deleteWord, clearWord, removeWord))
        assertTrue(isDestructiveAction("删除文件夹", deleteWord, clearWord, removeWord))
    }

    @Test
    fun `清空开头的动作算危险`() {
        assertTrue(isDestructiveAction("清空回收站", deleteWord, clearWord, removeWord))
    }

    @Test
    fun `含移除词的动作算危险`() {
        assertTrue(isDestructiveAction("从本机移除", deleteWord, clearWord, removeWord))
        assertTrue(isDestructiveAction("移除离线缓存", deleteWord, clearWord, removeWord))
    }

    @Test
    fun `普通动作不算危险`() {
        assertFalse(isDestructiveAction("重命名", deleteWord, clearWord, removeWord))
        assertFalse(isDestructiveAction("详情", deleteWord, clearWord, removeWord))
        assertFalse(isDestructiveAction("打包下载", deleteWord, clearWord, removeWord))
        // 「收藏」不含移除词;「取消收藏」含「取消」但不等于移除词
        assertFalse(isDestructiveAction("取消收藏", deleteWord, clearWord, removeWord))
    }

    @Test
    fun `动作单项默认不危险`() {
        val item = ActionItem(label = "详情") {}
        assertFalse(item.destructive)
        assertEquals("详情", item.label)
    }

    @Test
    fun `动作单状态保留标题与顺序`() {
        val state = ActionSheetState(
            title = "movie.mkv",
            items = listOf(ActionItem("重命名") {}, ActionItem("删除", destructive = true) {}),
        )
        assertEquals("movie.mkv", state.title)
        assertEquals(listOf("重命名", "删除"), state.items.map { it.label })
    }

    @Test
    fun `文件页动作单走Compose实现`() {
        val src = (mainFile("java/com/linnaspro/app/ui/tabs/FileTabController.kt").readText() + mainFile("java/com/linnaspro/app/ui/tabs/FileTabBatchOps.kt").readText() + mainFile("java/com/linnaspro/app/ui/tabs/FileTabSortView.kt").readText() + mainFile("java/com/linnaspro/app/ui/tabs/FileTabDirPicker.kt").readText() + mainFile("java/com/linnaspro/app/ui/tabs/FileTabVaultTransfer.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val start = src.indexOf("private fun showActionSheet(")
        assertTrue("showActionSheet 必须存在", start >= 0)
        val body = src.substring(start, src.indexOf("\n    }", start))
        assertFalse("动作单不得再 new View 层 Sheet", body.contains("Sheet(ctx"))
        assertTrue("动作单必须构建 ActionSheetState", body.contains("ActionSheetState("))
        assertTrue("动作单必须使用统一的危险动作判定", body.contains("isDestructiveAction("))
        assertTrue("动作单必须复用浮层宿主", body.contains("installOverlayHost()"))
    }

    @Test
    fun `Compose动作单文件存在且声明了data class`() {
        val src = mainFile("java/com/linnaspro/app/ui/sheet/ActionSheet.kt").readText()
        assertTrue(src.contains("data class ActionItem("))
        assertTrue(src.contains("data class ActionSheetState("))
        assertTrue(src.contains("fun ActionSheet(state: ActionSheetState, onDismiss: () -> Unit)"))
    }

    private fun mainFile(relative: String): File {
        val candidates = listOf(
            File("src/main/$relative"),
            File("app/src/main/$relative"),
            File("../app/src/main/$relative"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("找不到 $relative(当前目录 ${File(".").absolutePath})")
    }
}
