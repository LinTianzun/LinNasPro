package com.linnaspro.app.ui.search

import com.linnaspro.app.SearchHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** C4 搜索页结果分组单测:文件 / 文件夹 / 媒体,组内保持原顺序,空组不出现。 */
class SearchGroupingTest {

    private fun hit(name: String, kind: String) = SearchHit(
        name = name,
        vpath = "/lib1/" + name,
        size = 0L,
        modTime = 0L,
        kind = kind,
    )

    @Test
    fun groupsByKind() {
        val rows = searchListRows(
            listOf(
                hit("a.mp4", "video"),
                hit("b.txt", "other"),
                hit("c", "dir"),
                hit("d.jpg", "image"),
                hit("e.mp3", "audio"),
            ),
        )
        val headers = rows.filterIsInstance<SearchListRow.Header>()
        assertEquals(listOf(SearchGroup.Files, SearchGroup.Dirs, SearchGroup.Media), headers.map { it.group })
        assertEquals(listOf(1, 1, 3), headers.map { it.count })
        // 组顺序:文件 → 文件夹 → 媒体;组内保持服务端返回顺序。
        assertEquals(
            listOf("b.txt", "c", "a.mp4", "d.jpg", "e.mp3"),
            rows.filterIsInstance<SearchListRow.Hit>().map { it.hit.name },
        )
    }

    @Test
    fun emptyGroupsAreOmitted() {
        val rows = searchListRows(listOf(hit("a.jpg", "image"), hit("b.jpg", "image")))
        assertEquals(1, rows.count { it is SearchListRow.Header })
        val header = rows.filterIsInstance<SearchListRow.Header>().single()
        assertEquals(SearchGroup.Media, header.group)
        assertEquals(2, header.count)
    }

    @Test
    fun unknownKindFallsIntoFiles() {
        assertEquals(SearchGroup.Files, searchGroupOf(""))
        assertEquals(SearchGroup.Files, searchGroupOf("other"))
        assertEquals(SearchGroup.Files, searchGroupOf("pdf"))
        assertEquals(SearchGroup.Dirs, searchGroupOf("dir"))
        assertEquals(SearchGroup.Media, searchGroupOf("video"))
    }

    @Test
    fun emptyHitsProduceNoRows() {
        assertTrue(searchListRows(emptyList()).isEmpty())
    }
}
