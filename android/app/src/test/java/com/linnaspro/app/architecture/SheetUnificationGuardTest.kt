package com.linnaspro.app.architecture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B1 / B5：弹层手势与目录选择器统一。
 *
 * - B1：播放器 5 个底部弹层过去用 Material `BottomSheetDialog` 自带拖拽，与全应用共享的
 *   Compose `SheetDrag` 手感不一致（阻尼、阈值、回弹都不同）。现在 Material 拖拽必须关掉
 *   （`isDraggable = false`），下拉一律走 `rememberSheetDragState` / `SheetDragHandle`。
 * - B5：空间附件「保存到」的目录浏览曾每进一层重开一张 ActionSheet（没有面包屑/回根），
 *   现在与保险箱/存储库共用 `DirBrowserSheet`。
 */
class SheetUnificationGuardTest {

    private fun src(rel: String): String {
        val f = File("src/main/java/com/linnaspro/app/$rel")
        assertTrue("找不到 $rel", f.isFile)
        return f.readText()
    }

    @Test
    fun playerBottomSheetsUseSharedDrag() {
        // B1 后弹层代码拆到 ui/player/PlayerSheetsController.kt：两文件合并计数
        val text = src("PlayerController.kt") + "\n" + src("ui/player/PlayerSheetsController.kt") +
            "\n" + src("PlayerGestureAndError.kt")
        val sheets = Regex("BottomSheetDialog\\(activity\\)").findAll(text).count()
        assertEquals("播放器竖屏弹层应为 5 个（选集/更多/设置/选项/消息）", 5, sheets)
        val noDrag = Regex("BottomSheetDialog\\(activity\\)").findAll(text).count()
        val draggableOff = Regex("isDraggable = false").findAll(text).count()
        assertEquals(
            "每个 BottomSheetDialog 都必须关掉 Material 自带拖拽（isDraggable = false）",
            noDrag, draggableOff,
        )
        val dragStates = Regex("rememberSheetDragState \\{").findAll(text).count()
        assertEquals("每个弹层都要挂共享 SheetDrag", sheets, dragStates)
    }

    @Test
    fun sheetCardAcceptsDragAndRendersSharedHandle() {
        val text = src("ui/player/PlayerSheets.kt")
        assertTrue("PlayerSheetCard 必须接受 drag 参数", text.contains("drag: SheetDragState? = null"))
        assertTrue("面板必须跟随共享拖拽位移", text.contains("Modifier.sheetDrag(drag)"))
        assertTrue("拖柄必须用共享 SheetDragHandle", text.contains("SheetDragHandle(drag)"))
    }

    @Test
    fun spaceSaveDirUsesDirBrowserSheet() {
        val text = (src("SpaceActivity.kt") + src("SpaceMessageList.kt") + src("SpaceComposeSend.kt") + src("SpaceSelectSearch.kt") + src("SpaceAttachmentOps.kt"))
        assertTrue("空间附件保存目录必须走 DirBrowserSheet", text.contains("DirBrowserSheet("))
        assertTrue("必须使用 DirBrowserState 描述选择器", text.contains("DirBrowserState("))
        assertTrue("必须提供面包屑文案", text.contains("crumbText ="))
        assertTrue("必须提供回上级入口", text.contains("upEntry ="))
    }
}
