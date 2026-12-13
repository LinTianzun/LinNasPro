package com.linnaspro.app.ui.collections

import com.linnaspro.app.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 合集拖拽排序纯逻辑(位移 → 目标索引 / 移动 / 条目顺序映射)的单测。 */
class CollectionReorderTest {

    // ---------- moveItem ----------

    @Test
    fun moveItemMovesForward() {
        assertEquals(listOf("a", "c", "d", "b"), moveItem(listOf("a", "b", "c", "d"), 1, 3))
    }

    @Test
    fun moveItemMovesBackward() {
        assertEquals(listOf("d", "a", "b", "c"), moveItem(listOf("a", "b", "c", "d"), 3, 0))
    }

    @Test
    fun moveItemSameIndexReturnsSameInstance() {
        val src = listOf(1, 2, 3)
        assertSame(src, moveItem(src, 1, 1))
    }

    @Test
    fun moveItemOutOfBoundsReturnsSameInstance() {
        val src = listOf(1, 2, 3)
        assertSame(src, moveItem(src, -1, 2))
        assertSame(src, moveItem(src, 0, 5))
    }

    // ---------- targetIndexAtPointer ----------

    /** 2 列网格:每格 100x100,间距 0。索引 0/1 第一行,2/3 第二行。 */
    private fun twoColumnGrid() = listOf(
        VisibleBox(index = 0, x = 0, y = 0, width = 100, height = 100),
        VisibleBox(index = 1, x = 100, y = 0, width = 100, height = 100),
        VisibleBox(index = 2, x = 0, y = 100, width = 100, height = 100),
        VisibleBox(index = 3, x = 100, y = 100, width = 100, height = 100),
    )

    @Test
    fun targetPicksItemUnderPointer() {
        assertEquals(0, targetIndexAtPointer(twoColumnGrid(), 20f, 20f, fallback = 0))
        assertEquals(1, targetIndexAtPointer(twoColumnGrid(), 180f, 20f, fallback = 0))
        assertEquals(2, targetIndexAtPointer(twoColumnGrid(), 20f, 180f, fallback = 0))
        assertEquals(3, targetIndexAtPointer(twoColumnGrid(), 180f, 180f, fallback = 0))
    }

    @Test
    fun targetPicksNearestWhenBetweenCells() {
        // 落在第 0 格中心与第 1 格中心之间,略偏第一格中心。
        assertEquals(0, targetIndexAtPointer(twoColumnGrid(), 60f, 50f, fallback = 3))
        assertEquals(1, targetIndexAtPointer(twoColumnGrid(), 110f, 50f, fallback = 3))
    }

    @Test
    fun targetUsesFallbackForEmptyVisible() {
        assertEquals(7, targetIndexAtPointer(emptyList(), 10f, 10f, fallback = 7))
    }

    // ---------- entryOrderForMediaOrder ----------

    @Test
    fun entryOrderForFlatFilesMatchesMediaOrder() {
        val entries = listOf(
            EntryRef("/lib1/a.mp4", isDir = false),
            EntryRef("/lib1/b.mp4", isDir = false),
            EntryRef("/lib1/c.mp4", isDir = false),
        )
        val mediaOrder = listOf("/lib1/c.mp4", "/lib1/a.mp4", "/lib1/b.mp4")
        assertEquals(mediaOrder, entryOrderForMediaOrder(entries, mediaOrder))
    }

    @Test
    fun entryOrderKeepsFoldersGroupedByFirstChild() {
        // 条目:文件夹 A(含 a1/a2)、文件 x、文件夹 B(含 b1)。
        val entries = listOf(
            EntryRef("/lib1/A", isDir = true),
            EntryRef("/lib1/x.mp4", isDir = false),
            EntryRef("/lib1/B", isDir = true),
        )
        // 拖动后的媒体顺序:B/b1 先,B 应排到最前;然后 x;最后 A 的两个文件。
        val mediaOrder = listOf("/lib1/B/b1.mp4", "/lib1/x.mp4", "/lib1/A/a2.mp4", "/lib1/A/a1.mp4")
        assertEquals(
            listOf("/lib1/B", "/lib1/x.mp4", "/lib1/A"),
            entryOrderForMediaOrder(entries, mediaOrder),
        )
    }

    @Test
    fun entryOrderAppendsEntriesMissingFromMediaOrder() {
        val entries = listOf(
            EntryRef("/lib1/a.mp4", isDir = false),
            EntryRef("/lib1/other.jpg", isDir = false),
            EntryRef("/lib1/b.mp4", isDir = false),
        )
        // 媒体顺序只含视频 a/b(图片不在当前分类),图片条目保持相对位置排到末尾。
        val mediaOrder = listOf("/lib1/b.mp4", "/lib1/a.mp4")
        assertEquals(
            listOf("/lib1/b.mp4", "/lib1/a.mp4", "/lib1/other.jpg"),
            entryOrderForMediaOrder(entries, mediaOrder),
        )
    }

    // ---------- naturalCompare ----------

    @Test
    fun naturalCompareOrdersNumbersByValue() {
        assertTrue(naturalCompare("第2集.mp4", "第10集.mp4") < 0)
        assertTrue(naturalCompare("a10", "a2") > 0)
        assertEquals(0, naturalCompare("abc", "abc"))
        assertTrue(naturalCompare("a2b", "a2c") < 0)
    }

    // ---------- entryRankOf ----------

    @Test
    fun entryRankOfDirectFileUsesItsIndex() {
        val entries = listOf(
            EntryRef("/lib1/a.mp4", isDir = false),
            EntryRef("/lib1/b.mp4", isDir = false),
        )
        assertEquals(1, entryRankOf(entries, "/lib1/b.mp4"))
        assertEquals(Int.MAX_VALUE, entryRankOf(entries, "/lib1/missing.mp4"))
    }

    @Test
    fun entryRankOfFileInsideFolderUsesFolderIndex() {
        val entries = listOf(
            EntryRef("/lib1/A", isDir = true),
            EntryRef("/lib1/x.mp4", isDir = false),
        )
        assertEquals(0, entryRankOf(entries, "/lib1/A/a1.mp4"))
        assertEquals(1, entryRankOf(entries, "/lib1/x.mp4"))
    }

    // ---------- sortByEntryRank ----------

    private fun media(vpath: String) = Entry(
        name = vpath.substringAfterLast('/'),
        isDir = false, size = 0L, modTime = 0L, vpath = vpath,
    )

    @Test
    fun sortByEntryRankGroupsFoldersAtEntryPositionThenFiles() {
        val entries = listOf(
            EntryRef("/lib1/A", isDir = true),
            EntryRef("/lib1/x.mp4", isDir = false),
            EntryRef("/lib1/B", isDir = true),
        )
        // 服务端返回乱序(甚至跨类混合),排序后应:A 组(自然序)→ x → B 组。
        val items = listOf(
            media("/lib1/B/b1.mp4"),
            media("/lib1/x.mp4"),
            media("/lib1/A/a10.mp4"),
            media("/lib1/A/a2.mp4"),
        )
        val sorted = sortByEntryRank(entries, items, { it.vpath ?: it.name }, { it.name })
        assertEquals(
            listOf("/lib1/A/a2.mp4", "/lib1/A/a10.mp4", "/lib1/x.mp4", "/lib1/B/b1.mp4"),
            sorted.map { it.vpath },
        )
    }

    @Test
    fun sortByEntryRankKeepsDirectFileOrderAndAppendsUnknown() {
        val entries = listOf(
            EntryRef("/lib1/a.mp4", isDir = false),
            EntryRef("/lib1/b.mp4", isDir = false),
            EntryRef("/lib1/c.mp4", isDir = false),
        )
        val items = listOf(
            media("/lib1/c.mp4"),
            media("/lib1/zzz.mp4"), // 不在条目里 → 末尾
            media("/lib1/a.mp4"),
        )
        val sorted = sortByEntryRank(entries, items, { it.vpath ?: it.name }, { it.name })
        assertEquals(
            listOf("/lib1/a.mp4", "/lib1/c.mp4", "/lib1/zzz.mp4"),
            sorted.map { it.vpath },
        )
    }
}
