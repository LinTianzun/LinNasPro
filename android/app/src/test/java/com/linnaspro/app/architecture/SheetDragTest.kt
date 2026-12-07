package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 弹层手势护栏(2.4.14 起):
 *
 * 1. 所有 Compose 弹层面板都必须接上统一的「下拉关闭」手势([SheetDragHandle] + [rememberSheetDragState]);
 * 2. 不允许再出现「只画一个不可拖的 36x4 死把手」的旧写法(`PanelHandle()` 单独摆在一个 Box 里);
 * 3. 拖拽阈值集中定义在 `SheetDrag.kt`,不允许各弹层自己写魔法数字。
 */
class SheetDragTest {

    private fun sheetDir(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            for (candidate in listOf("app/src/main", "android/app/src/main")) {
                val d = File(dir, "$candidate/java/com/linnaspro/app/ui/sheet")
                if (d.isDirectory) return d
            }
            dir = dir.parentFile ?: return null
        }
        return null
    }

    private fun src(dir: File, name: String): String = File(dir, name).readText()

    @Test
    fun 所有弹层都接了下拉关闭手势() {
        val dir = sheetDir() ?: return
        val components = mapOf(
            "ActionSheet.kt" to "fun ActionSheet(",
            "SheetDialogs.kt" to "fun ChoiceSheet(",
            "FormSheet.kt" to "fun FormPanel(",
            "DirBrowserSheet.kt" to "fun DirBrowserSheet(",
            "FsDirPickerSheet.kt" to "fun FsDirPickerPanel(",
        )
        components.forEach { (file, header) ->
            val text = src(dir, file)
            assertTrue("$file 缺少 $header", text.contains(header))
            assertTrue("$file 的弹层没有接 rememberSheetDragState", text.contains("rememberSheetDragState(onDismiss)"))
            assertTrue("$file 的弹层没有用 SheetDragHandle", text.contains("SheetDragHandle("))
        }
        // SheetDialogs.kt 里有三个面板(ChoiceSheet / InputSheet / ConfirmSheet / InfoSheet / ListSheet),逐个点名
        val dialogs = src(dir, "SheetDialogs.kt")
        listOf("fun InputSheet(", "fun ConfirmSheet(", "fun InfoSheet(", "fun ListSheet(", "fun ChoiceSheet(").forEach {
            assertTrue("SheetDialogs.kt 缺少 $it", dialogs.contains(it))
        }
        assertTrue("ActionSheet.kt 的拖柄仍是死把手", !src(dir, "ActionSheet.kt").contains("PanelHandle()"))
        assertTrue("PanelColumn 必须支持 drag 参数", dialogs.contains("drag: SheetDragState? = null"))
    }

    @Test
    fun 拖拽阈值与手势实现集中在SheetDrag() {
        val dir = sheetDir() ?: return
        val text = src(dir, "SheetDrag.kt")
        assertTrue("阈值常量缺失", text.contains("SheetDismissDragDp = 96"))
        assertTrue("没有用竖向拖拽检测", text.contains("detectVerticalDragGestures"))
        assertTrue("拖拽时没有消费事件(会和滚动抢手势)", text.contains("change.consume()"))
        assertTrue("松手没有回弹", text.contains("animateTo(0f)"))
        // 除 SheetDrag.kt 之外,不允许别处出现 96f 之类的阈值
        File(dir.path).listFiles()?.filter { it.name.endsWith(".kt") && it.name != "SheetDrag.kt" }?.forEach {
            assertTrue("${it.name} 里出现了自己写的拖拽阈值", !it.readText().contains("SheetDismissDragDp"))
        }
    }
}
