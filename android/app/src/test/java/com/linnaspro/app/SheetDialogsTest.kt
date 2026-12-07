package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A-18 第二批护栏:输入框 / 确认框必须走 Compose 实现,不再在 Compose 页面里
 * 反向实例化 View 体系的 `ScreenScaffold.Sheet`。
 */
class SheetDialogsTest {

    private fun mainFile(relative: String): File {
        val candidates = listOf(
            File("src/main/java/com/linnaspro/app/$relative"),
            File("app/src/main/java/com/linnaspro/app/$relative"),
            File("../app/src/main/java/com/linnaspro/app/$relative"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("找不到源文件 $relative,试过 ${candidates.joinToString { it.path }}")
    }

    /** 截取某个 Kotlin 函数体(从签名行到下一个同缩进的 `}`),用于局部断言。 */
    private fun functionBody(source: String, signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("源码里找不到 $signature", start >= 0)
        val end = source.indexOf("\n    }", start)
        assertTrue("$signature 的函数体没有正确闭合", end > start)
        return source.substring(start, end)
    }

    @Test
    fun `Compose输入框与确认框已定义`() {
        val source = mainFile("ui/sheet/SheetDialogs.kt").readText()
        listOf(
            "data class InputSheetState(",
            "data class ConfirmSheetState(",
            "fun InputSheet(",
            "fun ConfirmSheet(",
        ).forEach { assertTrue("SheetDialogs.kt 缺少 $it", source.contains(it)) }
    }

    @Test
    fun `新建文件夹不再实例化View层弹层`() {
        val source = mainFile("ui/tabs/FileTabController.kt").readText()
        val body = functionBody(source, "fun mkdirDialog()")
        assertTrue("mkdirDialog 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("mkdirDialog 没走 InputSheetState", body.contains("InputSheetState("))
    }

    @Test
    fun `重命名不再实例化View层弹层`() {
        val source = mainFile("ui/tabs/FileTabController.kt").readText()
        val body = functionBody(source, "private fun renameDialog(")
        assertTrue("renameDialog 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("renameDialog 没走 InputSheetState", body.contains("InputSheetState("))
        assertTrue("重命名应带初始值", body.contains("initial = oldName"))
    }

    @Test
    fun `删除确认不再实例化View层弹层`() {
        val source = mainFile("ui/tabs/FileTabController.kt").readText()
        val body = functionBody(source, "private fun deleteConfirm(")
        assertTrue("deleteConfirm 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("deleteConfirm 没走 ConfirmSheetState", body.contains("ConfirmSheetState("))
    }

    @Test
    fun `Compose详情与单选弹层已定义`() {
        val source = mainFile("ui/sheet/SheetDialogs.kt").readText()
        listOf(
            "data class ChoiceOption(",
            "data class ChoiceSheetState(",
            "data class InfoRow(",
            "data class InfoSection(",
            "data class InfoSheetState(",
            "fun ChoiceSheet(",
            "fun InfoSheet(",
        ).forEach { assertTrue("SheetDialogs.kt 缺少 $it", source.contains(it)) }
    }

    @Test
    fun `文件详情不再实例化View层弹层`() {
        val source = mainFile("ui/tabs/FileTabController.kt").readText()
        val body = functionBody(source, "private fun showInfoDialog(")
        assertTrue("showInfoDialog 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("showInfoDialog 没走 InfoSheetState", body.contains("InfoSheetState("))
        assertTrue("详情应保留媒体分组", body.contains("InfoSection("))
    }

    @Test
    fun `三个筛选弹层改走单选弹层`() {
        val source = mainFile("ui/tabs/FileTabController.kt").readText()
        listOf("fun chooseTypeFilter()", "fun chooseSizeFilter()", "fun chooseTimeFilter()").forEach { sig ->
            val body = functionBody(source, sig)
            assertTrue("$sig 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
            assertTrue("$sig 没走 ChoiceSheetState", body.contains("ChoiceSheetState("))
            assertTrue("$sig 缺 ChoiceOption", body.contains("ChoiceOption("))
        }
    }

    @Test
    fun `空名称校验仍然存在`() {
        val source = mainFile("ui/tabs/FileTabController.kt").readText()
        assertEqualsCount(2, Regex("emptyError = ctx\\.getString\\(R\\.string\\.vault_name_empty\\)").findAll(source).count())
    }

    private fun assertEqualsCount(expected: Int, actual: Int) {
        assertTrue("期望 $expected 处空名称校验,实际 $actual 处", expected == actual)
    }

    /** A-18 第四批:批量操作弹层改 Compose 动作单,并保留每行图标。 */
    @Test
    fun `批量操作走Compose动作单并带图标`() {
        val source = mainFile("ui/tabs/FileTabController.kt").readText()
        val body = functionBody(source, "private fun showBatchActions(")
        assertTrue("批量操作仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("批量操作没走 ActionSheetState", body.contains("actionSheet = ActionSheetState("))
        assertTrue("批量操作的动作丢了图标", body.contains("iconRes = R.drawable.ic_"))
    }

    /** A-18 第四批:内容搜索的关键词输入框必须走 Compose 输入弹层。 */
    @Test
    fun `内容搜索走Compose输入弹层`() {
        val source = mainFile("ui/tabs/FileTabController.kt").readText()
        val body = functionBody(source, "fun showContentSearch()")
        assertTrue("内容搜索仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("内容搜索没走 InputSheetState", body.contains("InputSheetState("))
        assertTrue("内容搜索丢了「至少两个字符」校验", body.contains("R.string.ft_need_two_chars"))
    }
}
