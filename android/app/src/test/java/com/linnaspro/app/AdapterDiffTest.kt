package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AND-P-01:文件页行的 Diff 语义。
 *
 * 这里只测纯函数(不构造 RecyclerView),确保:
 * - 行的「身份」稳定 —— 排序、勾选、隐藏徽标变化都不能改变身份,否则列表动画会错位;
 * - 隐藏徽标参与「内容」比较 —— 否则切换媒体库隐藏后徽标不会更新。
 */
class AdapterDiffTest {

    private fun entry(name: String, vpath: String? = null, isDir: Boolean = false) =
        Entry(name = name, isDir = isDir, size = 1024, modTime = 1_700_000_000, vpath = vpath)

    private fun library() = Library(id = "lib1", name = "影音库", path = "D:/media")

    @Test
    fun libraryRowKeyUsesLibraryId() {
        assertEquals("lib:lib1", listRowKey(ListRow.Lib(library())))
        val other = ListRow.Lib(library().copy(name = "改了名字"))
        // 名字变了身份不变(库 id 才是身份),只是内容变了
        assertEquals(listRowKey(ListRow.Lib(library())), listRowKey(other))
        assertNotEquals(ListRow.Lib(library()), other)
    }

    @Test
    fun fileRowKeyPrefersVpath() {
        val row = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/movies/a.mp4"))
        assertEquals("file:/lib1/movies/a.mp4", listRowKey(row))
    }

    @Test
    fun fileRowKeyFallsBackToNameWhenVpathMissing() {
        // 目录列表里 vpath 为空,同一目录内名字唯一,用名字当身份
        val row = ListRow.FileRow(entry("a.mp4"))
        assertEquals("file:a.mp4", listRowKey(row))
    }

    @Test
    fun hiddenBadgeDoesNotChangeIdentity() {
        val shown = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4"), hidden = false)
        val hidden = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4"), hidden = true)
        // 身份相同:切换隐藏时应当是「同一行内容变化」,而不是删除 + 插入
        assertEquals(listRowKey(shown), listRowKey(hidden))
        assertTrue(FileListAdapter.listRowSameItem(shown, hidden))
        // 内容不同:必须触发重绑,否则徽标不刷新
        assertFalse(listRowSameContent(shown, hidden))
    }

    @Test
    fun decorateListRowsFoldsHiddenState() {
        val rows = listOf(
            ListRow.Lib(library()),
            ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4")),
            ListRow.FileRow(entry("b.mp4", vpath = "/lib1/b.mp4")),
        )
        val decorated = decorateListRows(rows) { e -> e.name == "b.mp4" }
        assertEquals(false, (decorated[1] as ListRow.FileRow).hidden)
        assertEquals(true, (decorated[2] as ListRow.FileRow).hidden)
        // 库行没有隐藏概念,原样保留
        assertSame(rows[0], decorated[0])
    }

    @Test
    fun decorateListRowsReturnsInputWhenNothingChanged() {
        val rows = listOf(ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4")))
        // 状态一致时返回原列表,避免每次提交都多一次分配
        assertSame(rows, decorateListRows(rows) { false })
    }

    @Test
    fun decorateListRowsWithoutCheckerIsIdentity() {
        val rows = listOf(ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4")))
        assertSame(rows, decorateListRows(rows, null))
    }

    @Test
    fun contentComparesEntryFields() {
        val a = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4"))
        val same = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4"))
        val bigger = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4").copy(size = 2048))
        assertTrue(listRowSameContent(a, same))
        assertFalse(listRowSameContent(a, bigger))
    }
}