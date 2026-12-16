package com.linnaspro.app

import com.linnaspro.app.TrashItem
import com.linnaspro.app.ui.trash.TrashSort
import com.linnaspro.app.ui.trash.trashSorted
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B8「交互收敛」的护栏。
 *
 * 分两层:
 *  - 真逻辑:回收站排序是纯函数,直接断言排序结果;
 *  - 源码护栏:媒体页长按 / 搜索长按 / 空态判据 / 排序表头点击这些是 UI 协作行为,
 *    单测拿不到 Compose 运行时,只能钉住关键 API 仍在原位,防止后续重构悄悄退回去。
 */
class InteractionTest {

    private fun item(id: String, name: String, size: Long, trashedAt: Long) = TrashItem(
        id = id,
        name = name,
        origPath = "/lib1/$name",
        libId = "1",
        size = size,
        modTime = trashedAt,
        isDir = false,
        trashedAt = trashedAt,
    )

    private val samples = listOf(
        item("a", "banana.mkv", 300, 100),
        item("b", "Apple.jpg", 100, 300),
        item("c", "cherry.zip", 200, 200),
    )

    @Test
    fun trash_sorts_by_time_desc_by_default() {
        val got = trashSorted(samples, TrashSort.TIME).map { it.name }
        assertEquals(listOf("Apple.jpg", "cherry.zip", "banana.mkv"), got)
    }

    @Test
    fun trash_sorts_by_name_case_insensitive() {
        val got = trashSorted(samples, TrashSort.NAME).map { it.name }
        assertEquals(listOf("Apple.jpg", "banana.mkv", "cherry.zip"), got)
    }

    @Test
    fun trash_sorts_by_size_desc() {
        val got = trashSorted(samples, TrashSort.SIZE).map { it.name }
        assertEquals(listOf("banana.mkv", "cherry.zip", "Apple.jpg"), got)
    }

    @Test
    fun trash_sort_cycles() {
        assertEquals(TrashSort.NAME, TrashSort.TIME.next())
        assertEquals(TrashSort.SIZE, TrashSort.NAME.next())
        assertEquals(TrashSort.TIME, TrashSort.SIZE.next())
    }

    // ---- 源码护栏 ----

    private fun mainDir(): File {
        val candidates = listOf(
            "src/main/java/com/linnaspro/app",
            "app/src/main/java/com/linnaspro/app",
            "../app/src/main/java/com/linnaspro/app",
        )
        for (c in candidates) {
            val f = File(c)
            if (f.isDirectory) return f
        }
        error("can't locate src/main sources from " + File(".").absolutePath)
    }

    private fun read(relative: String): String {
        val f = File(mainDir(), relative)
        assertTrue("missing source: $relative", f.isFile)
        return f.readText()
    }

    @Test
    fun entry_action_channel_exists() {
        assertTrue(read("ui/tabs/TabHost.kt").contains("fun showEntryActions("))
        assertTrue(read("MainActivity.kt").contains("fileTab.showRowActionsFor("))
        assertTrue((read("ui/tabs/FileTabController.kt") + read("ui/tabs/FileTabBatchOps.kt") + read("ui/tabs/FileTabSortView.kt") + read("ui/tabs/FileTabDirPicker.kt") + read("ui/tabs/FileTabVaultTransfer.kt")).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","").contains("fun showRowActionsFor(e: Entry)"))
    }

    @Test
    fun media_rows_offer_long_press_and_more_button() {
        val media = read("ui/media/MediaScreenRows.kt")
        assertTrue(media.contains("onLongClick"))
        assertTrue(media.contains("R.drawable.ic_more"))
        assertTrue(read("ui/tabs/MediaTabController.kt").contains("host.showEntryActions("))
    }

    @Test
    fun search_rows_offer_long_press() {
        val search = read("ui/search/SearchScreen.kt")
        assertTrue(search.contains("combinedClickable"))
        assertTrue(search.contains("onRowMore"))
        assertTrue(read("SearchActivity.kt").contains("showHitActions("))
    }

    @Test
    fun files_empty_state_distinguishes_filtered() {
        assertTrue((read("ui/tabs/FileTabController.kt") + read("ui/tabs/FileTabBatchOps.kt") + read("ui/tabs/FileTabSortView.kt") + read("ui/tabs/FileTabDirPicker.kt") + read("ui/tabs/FileTabVaultTransfer.kt")).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","").contains("headerState.filtered"))
        val header = read("ui/files/FilesHeader.kt")
        assertTrue(header.contains("files_empty_filtered_title"))
        assertTrue(header.contains("ui_clear_filters"))
    }

    @Test
    fun trash_header_is_clickable_and_resorts_locally() {
        val trash = read("ui/trash/TrashScreen.kt")
        assertTrue(trash.contains("clickable(onClick = onClick)"))
        assertTrue(trash.contains("trash_sort_size"))
        assertTrue(read("TrashActivity.kt").contains("rebuildRows()"))
    }
}
