package com.linnaspro.app

import com.linnaspro.app.ui.favcol.collectionPlayIndex
import com.linnaspro.app.ui.favcol.collectionPlayables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 合集播放选集的范围 = 合集里的全部视频(含文件夹内展开出来的)。
 * 这几条断言对应真机反馈:「我的合集里播放也有选集」。
 */
class CollectionPlaylistTest {

    private val playable: (String) -> Boolean = {
        it.substringAfterLast('.', "").lowercase() in setOf("mp4", "mkv", "avi", "mp3")
    }

    private fun entry(vpath: String, name: String, dir: Boolean = false) =
        CollectionEntry(vpath, name, dir, 0)

    private fun media(vpath: String, name: String) = Entry(name, false, 0, 0, vpath)

    @Test
    fun rootFilesAndExpandedMediaAreBothSelectable() {
        val items = collectionPlayables(
            entries = listOf(
                entry("/lib1/合集/a.mp4", "a.mp4"),
                entry("/lib1/合集/第一季", "第一季", dir = true),
                entry("/lib1/合集/封面.jpg", "封面.jpg"),
            ),
            media = listOf(
                media("/lib1/合集/第一季/e01.mp4", "e01.mp4"),
                media("/lib1/合集/第一季/e02.mp4", "e02.mp4"),
            ),
            playable = playable,
        )
        assertEquals(
            listOf(
                "/lib1/合集/a.mp4",
                "/lib1/合集/第一季/e01.mp4",
                "/lib1/合集/第一季/e02.mp4",
            ),
            items.map { it.vpath },
        )
    }

    @Test
    fun duplicatesBetweenEntriesAndMediaCollapse() {
        val items = collectionPlayables(
            entries = listOf(entry("/lib1/合集/a.mp4", "a.mp4")),
            media = listOf(media("/lib1/合集/a.mp4", "a.mp4")),
            playable = playable,
        )
        assertEquals(1, items.size)
        assertEquals("a.mp4", items[0].name)
    }

    @Test
    fun folderEntriesThemselvesAreNotPlayable() {
        val items = collectionPlayables(
            entries = listOf(entry("/lib1/合集/第一季", "第一季", dir = true)),
            media = emptyList(),
            playable = playable,
        )
        assertTrue(items.isEmpty())
    }

    @Test
    fun currentItemIndexPointsIntoWholeCollection() {
        val items = collectionPlayables(
            entries = emptyList(),
            media = listOf(
                media("/lib1/合集/第一季/e01.mp4", "e01.mp4"),
                media("/lib1/合集/第一季/e02.mp4", "e02.mp4"),
                media("/lib1/合集/第一季/e03.mp4", "e03.mp4"),
            ),
            playable = playable,
        )
        assertEquals(1, collectionPlayIndex(items, "/lib1/合集/第一季/e02.mp4"))
        // 单条没有选集。
        assertEquals(-1, collectionPlayIndex(items.take(1), "/lib1/合集/第一季/e01.mp4"))
        // 当前项不在合集里也不给下标(不传 manifest,播放器按单曲处理)。
        assertEquals(-1, collectionPlayIndex(items, "/lib1/别的/x.mp4"))
    }
}