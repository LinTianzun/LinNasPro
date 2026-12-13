package com.linnaspro.app.ui

import com.linnaspro.app.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** task-30:缩略图预热候选纯函数的单测(仅图片 / 去重 / 保序 / 上限)。 */
class ThumbPrefetchTest {

    private fun e(name: String, dir: Boolean = false, vp: String? = null) =
        Entry(name = name, isDir = dir, size = 0L, modTime = 0L, vpath = vp)

    @Test
    fun picksOnlyImagesInOrderAndDedups() {
        val items = listOf(
            e("a.txt"),
            e("b.jpg"),
            e("c.png"),
            e("b.jpg"), // 同名重复,丢弃
            e("folder", dir = true), // 目录不取
            e("d.mp4"), // 视频不取
            e("e.JPEG", vp = "/x/e.JPEG"), // 大小写扩展名也算图片
        )
        val picks = prefetchCandidates(items)
        assertEquals(listOf("b.jpg", "c.png", "e.JPEG"), picks.map { it.name })
    }

    @Test
    fun capsAtMax() {
        val items = (1..30).map { e("img$it.jpg") }
        assertEquals(12, prefetchCandidates(items).size)
        assertEquals(5, prefetchCandidates(items, 5).size)
        assertTrue(prefetchCandidates(items, 0).isEmpty())
    }

    @Test
    fun dedupUsesVpathWhenPresent() {
        val items = listOf(
            e("a.jpg", vp = "/p/a.jpg"),
            e("a.jpg", vp = "/q/a.jpg"), // 不同 vpath,保留
            e("a.jpg", vp = "/p/a.jpg"), // 同 vpath,丢弃
        )
        assertEquals(2, prefetchCandidates(items).size)
    }
}
