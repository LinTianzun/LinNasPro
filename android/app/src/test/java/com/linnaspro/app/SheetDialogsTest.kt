package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = functionBody(source, "fun mkdirDialog()")
        assertTrue("mkdirDialog 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("mkdirDialog 没走 InputSheetState", body.contains("InputSheetState("))
    }

    @Test
    fun `重命名不再实例化View层弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = functionBody(source, "private fun renameDialog(")
        assertTrue("renameDialog 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("renameDialog 没走 InputSheetState", body.contains("InputSheetState("))
        assertTrue("重命名应带初始值", body.contains("initial = oldName"))
    }

    @Test
    fun `删除确认不再实例化View层弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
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
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = functionBody(source, "private fun showInfoDialog(")
        assertTrue("showInfoDialog 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("showInfoDialog 没走 InfoSheetState", body.contains("InfoSheetState("))
        assertTrue("详情应保留媒体分组", body.contains("InfoSection("))
    }

    @Test
    fun `三个筛选弹层改走单选弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        listOf("fun chooseTypeFilter()", "fun chooseSizeFilter()", "fun chooseTimeFilter()").forEach { sig ->
            val body = functionBody(source, sig)
            assertTrue("$sig 仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
            assertTrue("$sig 没走 ChoiceSheetState", body.contains("ChoiceSheetState("))
            assertTrue("$sig 缺 ChoiceOption", body.contains("ChoiceOption("))
        }
    }

    @Test
    fun `空名称校验仍然存在`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        assertEqualsCount(2, Regex("emptyError = ctx\\.getString\\(R\\.string\\.vault_name_empty\\)").findAll(source).count())
    }

    private fun assertEqualsCount(expected: Int, actual: Int) {
        assertTrue("期望 $expected 处空名称校验,实际 $actual 处", expected == actual)
    }

    /** A-18 第四批:批量操作弹层改 Compose 动作单,并保留每行图标。 */
    @Test
    fun `批量操作走Compose动作单并带图标`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = functionBody(source, "private fun showBatchActions(")
        assertTrue("批量操作仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("批量操作没走 ActionSheetState", body.contains("actionSheet = ActionSheetState("))
        assertTrue("批量操作的动作丢了图标", body.contains("iconRes = R.drawable.ic_"))
    }

    /** A-18 第四批:内容搜索的关键词输入框必须走 Compose 输入弹层。 */
    @Test
    fun `内容搜索走Compose输入弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = functionBody(source, "fun showContentSearch()")
        assertTrue("内容搜索仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("内容搜索没走 InputSheetState", body.contains("InputSheetState("))
        assertTrue("内容搜索丢了「至少两个字符」校验", body.contains("R.string.ft_need_two_chars"))
    }

    /** A-18 第五批:批量删除的二次确认改 Compose 确认弹层。 */
    @Test
    fun `批量删除确认走Compose确认弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = functionBody(source, "private fun confirmBatchDelete(")
        assertTrue("批量删除确认仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("批量删除确认没走 ConfirmSheetState", body.contains("confirmSheet = ConfirmSheetState("))
        assertTrue("批量删除确认丢了危险色", body.contains("destructive = true"))
    }

    /** A-18 第五批:保险箱解锁必须是密码输入弹层(掩码 + 密码键盘)。 */
    @Test
    fun `保险箱解锁走密码输入弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = functionBody(source, "private fun askVaultPassword(")
        assertTrue("保险箱解锁仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("保险箱解锁没走 InputSheetState", body.contains("InputSheetState("))
        assertTrue("保险箱解锁没开密码模式", body.contains("password = true"))
        val dialogs = mainFile("ui/sheet/SheetDialogs.kt").readText()
        assertTrue("InputSheetState 没有 password 字段", dialogs.contains("val password: Boolean = false,"))
        assertTrue("InputSheet 没用密码掩码", dialogs.contains("PasswordVisualTransformation()"))
    }

    /** A-18 第五批:保险箱目录选择改用 Compose 单选弹层,不再自建 View 滚动列表。 */
    @Test
    fun `保险箱目录选择走Compose单选弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = functionBody(source, "private fun showVaultTargetPicker(")
        assertTrue("目录选择仍在用 Sheet(ctx", !body.contains("Sheet(ctx"))
        assertTrue("目录选择没走 ChoiceSheetState", body.contains("choiceSheet = ChoiceSheetState("))
        assertTrue("目录选择自建了 View 滚动列表", !body.contains("NestedScrollView("))
        assertTrue("目录选择丢了「导入到此」入口", body.contains("R.string.ft_import_here"))
        assertTrue("目录选择丢了返回上一级", body.contains("R.string.vault_up_one"))
    }

    /** A-18 第五批:FileTabController 里 View 体系弹层只剩三处已知项。 */
    @Test
    fun `文件页已没有View层弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val count = Regex("Sheet\\(ctx").findAll(source).count()
        assertEquals("FileTabController 里仍有 $count 处 View 层 Sheet(ctx,A-18 第六批应已全部换成 Compose", 0, count)
    }

    fun `收藏与最近搜索历史走Compose列表弹层`() {
        val source = (mainFile("ui/tabs/FileTabController.kt").readText() + mainFile("ui/tabs/FileTabBatchOps.kt").readText() + mainFile("ui/tabs/FileTabSortView.kt").readText() + mainFile("ui/tabs/FileTabDirPicker.kt").readText() + mainFile("ui/tabs/FileTabVaultTransfer.kt").readText() + mainFile("ui/tabs/FileTabFavorites.kt").readText()).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        assertTrue("收藏与最近应改用 ListSheetState", source.contains("listSheet = ListSheetState("))
        assertTrue("搜索历史应改用 ListSheetState", source.contains("R.string.ft_search_history"))
        assertTrue("内容搜索结果应改用 ListSheetState", source.contains("R.string.ft_search_result_title"))
        assertFalse("不应再用 sheet.section 拼 View 弹层", source.contains("sheet.section("))
        assertFalse("不应再用 sheet.row(", source.contains("sheet.row("))
        assertFalse("不应再用 sheet.show(", source.contains("sheet.show("))
    }

    fun `列表弹层支持分组与清空动作`() {
        val source = mainFile("ui/sheet/SheetDialogs.kt").readText()
        assertTrue("应声明 ListSheetState", source.contains("data class ListSheetState("))
        assertTrue("应声明 ListSheetRow", source.contains("data class ListSheetRow("))
        assertTrue("应声明分组标题", source.contains("data class ListSheetSection("))
        assertTrue("清空动作应以危险色渲染", source.contains("Text(state.clearLabel, color = lin.danger)"))
        assertTrue("列表弹层应可滚动并限高", source.contains("heightIn(max = maxListHeight)"))
    }

    /**
     * 输入弹层确认后必须自动关闭(用户反馈「Android 里一些弹窗完成了之后不会自动消失」)。
     *
     * 根因:`InputSheet` 的确认按钮 / IME Done 原来只调 `state.onConfirm(v)`,不调 `onDismiss()`;
     * 而 ConfirmSheet / ChoiceSheet / ListSheet 都是「先 onDismiss() 再回调」。调用方没自己
     * dismiss 的实例就永远关不掉。这里钉住组件层的自动关闭,并保留「校验不过就留在原地」。
     */
    @Test
    fun `输入弹层确认后自动关闭`() {
        val source = mainFile("ui/sheet/SheetDialogs.kt").readText()
        assertTrue("InputSheet 缺少确认后的自动关闭(onDismiss)", source.contains("onDismiss()"))
        assertTrue(
            "InputSheet 应把「校验 → 关闭 → 回调」收敛到一个 confirm",
            source.contains("val confirm: () -> Unit = {"),
        )
        // 顺序很关键:先关闭弹层,再回调业务(否则回调里再弹层会被立刻关掉)。
        val dismissAt = source.indexOf("onDismiss()\n                state.onConfirm(v)")
        assertTrue("InputSheet 必须先关闭弹层再回调 onConfirm", dismissAt >= 0)
        assertTrue("InputSheetState 缺少额外校验钩子 validate", source.contains("val validate: ((String) -> String?)? = null"))
    }

    /** 确认按钮与输入法 Done 必须走同一个 confirm 入口,避免两条路径行为不一致。 */
    @Test
    fun `输入弹层的确认按钮与输入法Done走同一入口`() {
        val source = mainFile("ui/sheet/SheetDialogs.kt").readText()
        val doneCalls = Regex("onDone\\s*=\\s*\\{\\s*confirm\\(\\)\\s*\\}").findAll(source).count()
        assertTrue("输入法的 Done 没有走 confirm()", doneCalls >= 1)
        val btnCalls = Regex("onClick\\s*=\\s*\\{\\s*confirm\\(\\)\\s*\\}").findAll(source).count()
        assertTrue("确认按钮没有走 confirm()", btnCalls >= 1)
    }

    /**
     * 列表弹层的纯信息行必须**不可点**(Android UI 审核 P3-13)。
     *
     * 根因:重复文件分组这类信息行过去用 `onClick = {}` 表达「没有动作」,但 `ListSheet`
     * 给每一行都挂了 `.clickable`——于是按压有水波纹、点了什么也不发生,用户以为是坏掉。
     * 现在 `ListSheetRow.enabled = false` 表示纯信息行:组件不挂 `.clickable`、标题降为次级色。
     */
    @Test
    fun `列表弹层支持不可点的信息行`() {
        val source = mainFile("ui/sheet/SheetDialogs.kt").readText()
        assertTrue("ListSheetRow 应支持 enabled 开关", source.contains("val enabled: Boolean = true"))
        assertTrue(
            "不可点行不应挂 .clickable(否则又是死点击)",
            source.contains("val clickModifier = if (row.enabled)"),
        )
        assertTrue("不可点行标题应降为次级色", source.contains("if (row.enabled) lin.text else lin.textDim"))
        // 调用点:存储页重复文件分组与「仅显示前 N 组」提示都是纯信息行。
        val storage = mainFile("StorageActivity.kt").readText()
        val infoRows = Regex("enabled\\s*=\\s*false").findAll(storage).count()
        assertTrue("存储页重复文件分组行应标为不可点(实际 $infoRows 处)", infoRows >= 2)
    }
}
