package com.linnaspro.app.ui.doc

import com.linnaspro.app.DocChapterData
import com.linnaspro.app.DocReadData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocBookListsTest {
    private val doc = DocSaved("/lib1/a.txt", "a.txt", page = 1, pct = 0, size = 10)

    @Test
    fun createListRejectsEmptyDuplicateAndTooLongName() {
        assertNull(DocBookLists.create(emptyList(), "   ", 1))
        val made = DocBookLists.create(emptyList(), "推理小说", 100)
        assertNotNull(made)
        assertEquals("推理小说", made!!.second.name)
        assertNull(DocBookLists.create(made.first, "推理小说", 101))
        val long = DocBookLists.create(made.first, "书".repeat(40), 102)
        assertEquals(DocBookLists.NAME_MAX, long!!.second.name.length)
    }

    @Test
    fun addAndRemoveDocumentInSelectedList() {
        val lists = listOf(
            DocBookList("l1", "A"),
            DocBookList("l2", "B"),
        )
        var next = DocBookLists.add(lists, "l1", doc)
        next = DocBookLists.add(next, "l1", doc.copy(page = 8, pct = 30))
        assertEquals(1, next[0].items.size)
        assertEquals(8, next[0].items[0].page)
        assertTrue(next[1].items.isEmpty())
        assertEquals(1, DocBookLists.containing(next, doc.vpath).size)

        next = DocBookLists.remove(next, "l1", doc.vpath)
        assertTrue(next[0].items.isEmpty())
        assertEquals(1, DocBookLists.delete(next, "l2").size)
    }

    @Test
    fun syncProgressUpdatesEveryContainingList() {
        val lists = listOf(
            DocBookList("l1", "A", items = listOf(doc)),
            DocBookList("l2", "B", items = listOf(doc)),
            DocBookList("l3", "C"),
        )
        val next = DocBookLists.syncProgress(lists, doc.vpath, 9, 66)
        assertEquals(9, next[0].items[0].page)
        assertEquals(66, next[1].items[0].pct)
        assertTrue(next[2].items.isEmpty())
    }

    @Test
    fun renameTrimsValidatesDuplicateAndNotFound() {
        val lists = listOf(
            DocBookList("l1", "旧名字"),
            DocBookList("l2", "已有书单"),
        )
        val renamed = DocBookLists.rename(lists, "l1", "  新名字  ")
        assertNotNull(renamed)
        assertEquals("新名字", renamed!![0].name)
        assertEquals("已有书单", renamed[1].name)
        assertNull(DocBookLists.rename(lists, "l1", "   "))
        assertNull(DocBookLists.rename(lists, "l1", "已有书单"))
        assertNull(DocBookLists.rename(lists, "missing", "任意"))
        val long = DocBookLists.rename(lists, "l1", "书".repeat(40))
        assertEquals(DocBookLists.NAME_MAX, long!![0].name.length)
    }

    @Test
    fun largeTextFromChaptersIsPagedWithBoundedPageLength() {
        val big = "段落".repeat(20000) // 40k chars
        val d = DocReadData(
            name = "big.txt", format = "TXT", size = 1, modTime = 1, supported = true,
            reason = "", text = "", chapters = listOf(DocChapterData("第一章", big)), words = 0,
        )
        val pages = DocPager.pages(d)
        assertTrue(pages.size > 2)
        pages.forEach { assertTrue(it.text.length <= DocPager.MAX_CHARS_PER_PAGE + 8) }
        assertEquals(1, pages.first().page)
        assertEquals(pages.size, pages.last().page)
    }
}