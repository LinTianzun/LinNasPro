package com.linnaspro.app.ui.files

import org.junit.Assert.assertEquals
import org.junit.Test

/** Phase B③-5a:文件 Tab 顶部区的排序文案与面包屑回落。 */
class FilesHeaderTest {

    @Test
    fun `sort label shows key and direction`() {
        assertEquals("名称 ↑", sortLabel("name", asc = true, filtered = false))
        assertEquals("大小 ↓", sortLabel("size", asc = false, filtered = false))
        assertEquals("时间 ↑", sortLabel("mtime", asc = true, filtered = false))
    }

    @Test
    fun `sort label appends filter mark`() {
        assertEquals("名称 ↑ ·筛", sortLabel("name", asc = true, filtered = true))
        assertEquals("大小 ↓ ·筛", sortLabel("size", asc = false, filtered = true))
    }

    @Test
    fun `unknown sort key falls back to name`() {
        assertEquals("名称 ↓", sortLabel("whatever", asc = false, filtered = false))
    }

    @Test
    fun `empty crumbs fall back to root chip`() {
        assertEquals(listOf("存储库" to ""), crumbPairs(emptyList()))
    }

    @Test
    fun `crumbs are passed through unchanged`() {
        val crumbs = listOf("存储库" to "", "视频库" to "/lib1", "电影" to "/lib1/电影")
        assertEquals(crumbs, crumbPairs(crumbs))
    }
}
