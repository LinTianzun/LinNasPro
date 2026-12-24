package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T1 第四批:把「信息 + 输入 + 多个动作」这类弹层从 View 版 `Sheet` 迁到 Compose。
 *
 * 这些断言都是源码结构护栏:View 版 `Sheet` 是 Compose 反向依赖 View 层的债,
 * 每迁完一处就少一处;这里钉住已迁完的页面不许回退,同时钉住 Compose 侧的能力。
 */
class SheetMigrationTest {

    private fun mainDir(): File {
        val candidates = listOf("src/main/java/com/linnaspro/app", "app/src/main/java/com/linnaspro/app")
        candidates.map(::File).firstOrNull { it.isDirectory }?.let { return it }
        val up = File("../app/src/main/java/com/linnaspro/app")
        if (up.isDirectory) return up
        throw IllegalStateException("cannot locate src/main/java/com/linnaspro/app")
    }

    private fun src(relative: String): String = File(mainDir(), relative).readText()

    @Test
    fun 回收站与设备与分享页不再newView弹层() {
        for (name in listOf("TrashActivity.kt", "DevicesActivity.kt", "SharesActivity.kt")) {
            val text = src(name)
            assertFalse("$name 仍在使用 View 版 Sheet:行内出现 Sheet(this", text.contains("Sheet(this"))
            assertFalse("$name 仍在使用 View 版 Sheet:行内出现 sheet.row(", text.contains("sheet.row("))
            assertFalse("$name 仍在使用 View 版 Sheet:行内出现 sheet.danger(", text.contains("sheet.danger("))
        }
    }

    @Test
    fun 已迁移页面都挂了Compose弹层宿主() {
        for (name in listOf("TrashActivity.kt", "DevicesActivity.kt", "SharesActivity.kt")) {
            val text = src(name)
            assertTrue("$name 缺少 SheetHost 字段", Regex("(?:private|internal) val sheets = SheetHost\\(this\\)").containsMatchIn(text))
            assertTrue("$name 未通过 sheets.show 弹层", text.contains("sheets.show {"))
        }
    }

    @Test
    fun 弹层宿主不遮挡页面点击() {
        val text = src("ui/sheet/SheetHost.kt")
        // 宿主 View 只有 1dp:真正的弹层由 Dialog 在独立窗口里画,宿主不能铺满屏幕
        assertTrue("SheetHost 宿主尺寸应保持 1dp", text.contains("ViewGroup.LayoutParams(1, 1)"))
        assertTrue("SheetHost 应在销毁时释放组合", text.contains("DisposeOnViewTreeLifecycleDestroyed"))
    }

    @Test
    fun 表单弹层会拦住空的必填项() {
        val text = src("ui/sheet/FormSheet.kt")
        assertTrue("FormSheet 缺少必填校验", text.contains("if (f.required && values[i].isBlank())"))
        assertTrue("FormSheet 缺少就地报错", text.contains("errors[i] = f.requiredError ?: f.hint"))
        // 三种动作样式都要有,否则迁移时会把危险动作画成普通动作
        for (style in listOf("FormActionStyle.Primary", "FormActionStyle.Danger", "FormActionStyle.Tonal")) {
            assertTrue("FormSheet 缺少动作样式 $style", text.contains(style))
        }
    }

    @Test
    fun 表单弹层支持信息键值文本分段与附加内容() {
        val text = src("ui/sheet/FormSheet.kt")
        for (field in listOf("val info: List<InfoRow>", "val texts: List<String>", "val fields: List<FormField>", "val segments: List<String>", "val extra:")) {
            assertTrue("FormSheetState 缺少字段 $field", text.contains(field))
        }
        assertTrue("分段选择应回传给动作", text.contains("action.onClick(values.toList(), segment)"))
    }

    @Test
    fun 保险箱页没有View弹层了() {
        val text = (src("VaultActivity.kt") + src("VaultLockPrompt.kt") + src("VaultListCore.kt") + src("VaultOpeners.kt") + src("VaultTransferOps.kt")).replace("internal fun VaultActivity.","private fun ").replace("internal suspend fun VaultActivity.","private suspend fun ").replace("internal fun ","private fun ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal const val ","private const val ").replace("VaultActivity.","")
        val count = Regex("Sheet\\(this").findAll(text).count()
        assertTrue("VaultActivity 不应再有 View 版 Sheet,实际 $count 处", count == 0)
        assertFalse("VaultActivity 不应再用 sheet.row(", text.contains("sheet.row("))
        assertFalse("VaultActivity 不应再用 sheet.danger(", text.contains("sheet.danger("))
        assertFalse("VaultActivity 不应再手工拼弹层内容", text.contains("customArea()"))
        val browserCount = Regex("DirBrowserSheet\\(").findAll(text).count()
        assertTrue("两个目录选择器都应改用 DirBrowserSheet,实际 $browserCount", browserCount == 2)
    }

    @Test
    fun 目录选择器支持导航多选与长按加选() {
        val text = src("ui/sheet/DirBrowserSheet.kt")
        for (field in listOf("val multiSelect: Boolean", "val longPick: Boolean", "val pickOnClick: Boolean", "val upEntry:", "val currentFolderEntry:")) {
            assertTrue("DirBrowserState/DirEntry 缺少 $field", text.contains(field))
        }
        assertTrue("目录行需要长按选中", text.contains("combinedClickable("))
        assertTrue("主动作返回非空文案时应就地报错", text.contains("val msg = state.onPrimary(path, picked.toList())"))
    }

    @Test
    fun 保险箱页六种Compose弹层都在用() {
        val text = (src("VaultActivity.kt") + src("VaultLockPrompt.kt") + src("VaultListCore.kt") + src("VaultOpeners.kt") + src("VaultTransferOps.kt")).replace("internal fun VaultActivity.","private fun ").replace("internal suspend fun VaultActivity.","private suspend fun ").replace("internal fun ","private fun ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal const val ","private const val ").replace("VaultActivity.","")
        assertTrue("VaultActivity 缺少 SheetHost 字段", Regex("(?:private|internal) val sheets = SheetHost\\(this\\)").containsMatchIn(text))
        for (fn in listOf("ActionSheet(", "FormSheet(", "InputSheet(", "ListSheet(", "InfoSheet(", "ConfirmSheet(")) {
            assertTrue("VaultActivity 未使用 $fn", text.contains(fn))
        }
    }

    @Test
    fun 弹层支持副标题图标与跨字段校验() {
        val action = src("ui/sheet/ActionSheet.kt")
        assertTrue("ActionItem 缺 subtitle", action.contains("val subtitle: String? = null"))
        val form = src("ui/sheet/FormSheet.kt")
        assertTrue("FormSheetState 缺 errorText", form.contains("val errorText: String? = null"))
        assertTrue("FormSheetState 缺 validate", form.contains("val validate:"))
        assertTrue("FormAction 缺 iconRes", form.contains("val iconRes: Int? = null"))
    }

    @Test
    fun 二维码在Compose里渲染而不是塞View() {
        val text = src("SharesActivity.kt")
        assertTrue("分享二维码应改用 Compose Image", text.contains("asImageBitmap()"))
        assertFalse("分享二维码不应再往弹层里 addView", text.contains("customArea()"))
    }

    @Test
    fun 对话空间页没有View弹层了() {
        val text = (src("SpaceActivity.kt") + src("SpaceMessageList.kt") + src("SpaceComposeSend.kt") + src("SpaceSelectSearch.kt") + src("SpaceAttachmentOps.kt"))
        val count = Regex("Sheet\\(this").findAll(text).count()
        assertTrue("SpaceActivity 不应再有 View 版 Sheet,实际 $count 处", count == 0)
        assertFalse("SpaceActivity 不应再用 sheet.row(", text.contains("sheet.row("))
        assertFalse("SpaceActivity 不应再用 sheet.danger(", text.contains("sheet.danger("))
        assertFalse("SpaceActivity 不应再手工拼弹层内容", text.contains("customArea()"))
        assertTrue("SpaceActivity 缺少 SheetHost 字段", Regex("(?:private|internal) val sheets = SheetHost\\(this\\)").containsMatchIn(text))
        for (fn in listOf("ActionSheet(", "FormSheet(", "ConfirmSheet(")) {
            assertTrue("SpaceActivity 未使用 $fn", text.contains(fn))
        }
    }

    @Test
    fun 空间管理弹层用Compose开关行() {
        val space = (src("SpaceActivity.kt") + src("SpaceMessageList.kt") + src("SpaceComposeSend.kt") + src("SpaceSelectSearch.kt") + src("SpaceAttachmentOps.kt"))
        assertTrue("空间管理应改用 Compose 开关行", space.contains("SwitchRow("))
        assertFalse("通知开关不应再手工 addView(MaterialSwitch)", space.contains("notifySwitch"))
        val row = src("ui/space/SpaceNotifySwitchRow.kt")
        assertTrue("开关行组件缺 onCheckedChange", row.contains("onCheckedChange: (Boolean) -> Unit"))
        assertTrue("开关行组件不应写死中文文案", !row.contains("通知"))
    }

    @Test
    fun 合集页没有View弹层了() {
        // 合集管理逻辑已拆到 CollectionsManage.kt(CollectionsComposeGuardTest 行数上限),
        // 因此两处都要扫,确保整个合集页均无 View 版 Sheet。
        val text = src("CollectionsActivity.kt") + src("CollectionsManage.kt")
        val count = Regex("Sheet\\(this").findAll(text).count()
        assertTrue("CollectionsActivity 不应再有 View 版 Sheet,实际 $count 处", count == 0)
        assertFalse("CollectionsActivity 不应再用 sheet.row(", text.contains("sheet.row("))
        assertFalse("CollectionsActivity 不应再用 sheet.input(", text.contains("sheet.input("))
        assertTrue("CollectionsActivity 缺少 SheetHost 字段", Regex("(?:private|internal) val sheets = SheetHost\\(this\\)").containsMatchIn(src("CollectionsActivity.kt")))
        for (fn in listOf("ActionSheet(", "InputSheet(", "ConfirmSheet(", "ListSheet(")) {
            assertTrue("合集页未使用 $fn", text.contains(fn))
        }
        assertTrue("合集条目管理应保留连续移除", text.contains("showManageEntries()"))
    }

    @Test
    fun 文件详情页没有View弹层了() {
        val text = src("FileDetailActivity.kt")
        assertFalse("FileDetailActivity 不应再有 View 版 Sheet", text.contains("= Sheet("))
        assertTrue("FileDetailActivity 缺少 SheetHost 字段", Regex("(?:private|internal) val sheets = SheetHost\\(this\\)").containsMatchIn(text))
        for (fn in listOf("ActionSheet(", "InputSheet(", "ConfirmSheet(")) {
            assertTrue("FileDetailActivity 未使用 $fn", text.contains(fn))
        }
        assertTrue("移动目标应排除当前所在库", text.contains("libs.filter { ") && text.contains("libIdOf(vpath)}"))
    }

    @Test
    fun 用户管理与添加存储库没有View弹层了() {
        val user = src("UserAdminActivity.kt")
        assertFalse("UserAdminActivity 不应再有 View 版 Sheet", user.contains("Sheet(this"))
        assertTrue("UserAdminActivity 缺少 SheetHost 字段", user.contains("private val sheets = SheetHost(this)"))
        for (fn in listOf("FormSheet(", "ConfirmSheet(")) {
            assertTrue("UserAdminActivity 未使用 $fn", user.contains(fn))
        }
        val add = src("AddLibrarySheet.kt")
        assertFalse("AddLibrarySheet 不应再有 View 版 Sheet", add.contains("Sheet(this"))
        assertTrue("AddLibrarySheet 应换成 Compose 目录选择器", add.contains("FsDirPickerSheet("))
        assertTrue("AddLibrarySheet 的嵌套输入应走 InputSheet", add.contains("InputSheet("))
    }

    @Test
    fun 传输页与主页没有View弹层了() {
        val transfer = src("ui/tabs/TransferTabController.kt")
        assertFalse("TransferTabController 不应再有 View 版 Sheet", transfer.contains("Sheet(ctx"))
        assertTrue("TransferTabController 应复用宿主的弹层宿主", transfer.contains("host.sheets.show {"))
        assertTrue("TransferTabController 缺少 ConfirmSheet", transfer.contains("ConfirmSheet("))
        val main = src("MainActivity.kt") + src("MainActivityDialogs.kt")
        assertFalse("MainActivity 不应再有 View 版 Sheet", main.contains("Sheet(this"))
        for (fn in listOf("ActionSheet(", "FormSheet(")) {
            assertTrue("MainActivity 未使用 $fn", main.contains(fn))
        }
        assertTrue("TabHost 应向页面暴露 Compose 弹层宿主", src("ui/tabs/TabHost.kt").contains("val sheets: com.linnaspro.app.ui.sheet.SheetHost"))
    }

    @Test
    fun 目录选择弹层支持逐级浏览与自动命名() {
        val picker = src("ui/sheet/FsDirPickerSheet.kt")
        for (fn in listOf("data class FsDirRow", "data class FsDirAction", "data class FsDirPickerState", "fun FsDirPickerSheet(")) {
            assertTrue("目录选择弹层缺少 $fn", picker.contains(fn))
        }
        assertTrue("点「就选这个目录」应等同确认", picker.contains("if (row.pick)"))
        assertTrue("换目录应自动填名", picker.contains("val auto = state.autoName(path)"))
        assertTrue("未选目录时应就地报错", picker.contains("actionError = state.emptyPathHint"))
        assertFalse("目录选择弹层不应写死中文文案", picker.contains("选择磁盘"))
    }

    @Test
    fun 库管理与存储与更新与日志四页没有View弹层了() {
        val noViewSheet = Regex("(?<![A-Za-z])Sheet\\(")
        for (name in listOf("LibraryAdminActivity.kt", "StorageActivity.kt", "VersionCheckActivity.kt", "AuditActivity.kt")) {
            val text = src(name)
            assertFalse("$name 仍在 new View 版弹层", noViewSheet.containsMatchIn(text))
            assertTrue("$name 缺少 SheetHost 字段", Regex("(?:private|internal) val sheets = SheetHost\\(this\\)").containsMatchIn(text))
        }
    }

    @Test
    fun 库编辑弹层用表单与开关行() {
        val lib = src("LibraryAdminActivity.kt")
        assertTrue("库编辑应是表单弹层", lib.contains("FormSheet(") && lib.contains("FormField("))
        assertTrue("只读开关应走分段选择器", lib.contains("segments = listOf("))
        assertTrue("启用开关应复用通用开关行", lib.contains("SwitchRow("))
        assertTrue("删除库应走确认弹层", lib.contains("ConfirmSheet("))
    }

    @Test
    fun 存储与日志的只读内容用Compose面板() {
        val storage = src("StorageActivity.kt")
        assertTrue("文件详情应是信息弹层", storage.contains("InfoSheet(") && storage.contains("InfoRow("))
        assertTrue("重复文件组应是列表弹层", storage.contains("ListSheet(") && storage.contains("ListSheetRow("))
        val audit = src("AuditActivity.kt")
        assertTrue("日志详情应是信息弹层", audit.contains("InfoSheet("))
        assertTrue("日志筛选应为内联筛选胶囊与纯逻辑过滤", audit.contains("AuditFilterState") && audit.contains("StatusChipRow(") && audit.contains("FilterChip("))
    }

    @Test
    fun 第十一批七页与收藏页都没有View弹层了() {
        val noViewSheet = Regex("(?<![A-Za-z])Sheet\\(")
        for (name in listOf(
            "SearchActivity.kt", "LoginActivity.kt", "MaintenanceActivity.kt", "AlertsActivity.kt",
            "ImageActivity.kt", "FavColActivity.kt",
        )) {
            val text = src(name)
            assertFalse("$name 仍在 new View 版弹层", noViewSheet.containsMatchIn(text))
            assertTrue("$name 缺少 SheetHost 字段", Regex("(?:private|internal) val sheets = SheetHost\\(this\\)").containsMatchIn(text))
        }
        // CollectionPicker 是 object,宿主由调用方(文件页)传入,不自己持有字段
        assertFalse("CollectionPicker 仍在 new View 版弹层", noViewSheet.containsMatchIn(src("CollectionPicker.kt")))
        val fileTab = (src("ui/tabs/FileTabController.kt") + src("ui/tabs/FileTabBatchOps.kt") + src("ui/tabs/FileTabSortView.kt") + src("ui/tabs/FileTabDirPicker.kt") + src("ui/tabs/FileTabVaultTransfer.kt")).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        assertFalse("文件页仍在 new View 版弹层", noViewSheet.containsMatchIn(fileTab))
        assertTrue("保险箱移动应走确认弹层", fileTab.contains("ConfirmSheetState("))
    }

    @Test
    fun 全仓不再有View版弹层构造() {
        val noViewSheet = Regex("(?<![A-Za-z])Sheet\\(")
        val offenders = mutableListOf<String>()
        mainDir().walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
            val rel = f.relativeTo(mainDir()).path.replace('\\', '/')
            if (rel == "ScreenScaffold.kt") return@forEach   // Sheet 类本身的定义所在
            if (rel.startsWith("ui/sheet/")) return@forEach   // Compose 弹层实现内部
            if (noViewSheet.containsMatchIn(f.readText())) offenders += rel
        }
        assertTrue("还有页面在用 View 版 Sheet:$offenders", offenders.isEmpty())
    }

    @Test
    fun 加入合集与服务器切换用Compose弹层() {
        val picker = src("CollectionPicker.kt")
        assertTrue("加入合集应是列表弹层", picker.contains("ListSheet(") && picker.contains("ListSheetRow("))
        assertTrue("新建合集应是输入弹层", picker.contains("InputSheet(") && picker.contains("InputSheetState("))
        assertTrue("加入合集必须由 SheetHost 托管", picker.contains("sheets: SheetHost"))
        val login = src("LoginActivity.kt")
        assertTrue("服务器地址应是表单弹层", login.contains("FormSheet(") && login.contains("FormField("))
        assertTrue("扫描结果应是列表弹层", login.contains("ListSheet("))
        assertTrue("公网地址仍要提示", login.contains("isPubliclyReachable"))
    }
    @Test
    fun 收藏页对话框都换成Compose弹层() {
        val fav = src("FavColActivity.kt") + src("FavColDialogs.kt")
        // 注释里允许提到 AlertDialog,只禁止真正去 new 一个
        assertFalse("收藏页仍在用 AlertDialog.Builder", Regex("AlertDialog\\.Builder\\(").containsMatchIn(fav))
        for (marker in listOf(
            "InputSheet(", "InputSheetState(", "ConfirmSheet(", "ConfirmSheetState(",
            "ListSheet(", "ListSheetState(", "ActionSheet(", "ActionSheetState(",
        )) {
            assertTrue("收藏页缺少 " + marker, fav.contains(marker))
        }
        assertTrue("收藏页缺少弹层宿主", Regex("(?:private|internal) val sheets = SheetHost\\(this\\)").containsMatchIn(fav))
    }
}
