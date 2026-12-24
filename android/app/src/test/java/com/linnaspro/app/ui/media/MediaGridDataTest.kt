package com.linnaspro.app.ui.media

import com.linnaspro.app.Entry
import com.linnaspro.app.domain.MediaMonthKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 媒体页列表结构(纯逻辑)测试:
 * 平铺模式的「月份分组 → 继续观看卡」与文件夹模式的分区标题、列表形态无分组标题等。
 */
class MediaGridDataTest {

    private fun file(name: String, ts: Long = 0L) = Entry(name, false, 1L, ts)

    private fun months(vararg pairs: Pair<Long, MediaMonthKey>): (Long) -> MediaMonthKey {
        val map = pairs.toMap()
        return { ts -> map[ts] ?: MediaMonthKey(0, 0) }
    }

    private fun kinds(items: List<MediaGridItem>): List<String> = items.map {
        when (it) {
            is MediaGridItem.MonthHeader -> "month:${it.month.year}-${it.month.month}"
            is MediaGridItem.SectionHeader -> if (it.folders) "folders:${it.count}" else "media:${it.count}"
            is MediaGridItem.Watch -> "watch:${it.rows.size}"
            is MediaGridItem.NovelEntry -> "novel"
            is MediaGridItem.Folder -> "dir:${it.entry.name}"
            is MediaGridItem.Media -> "file:${it.entry.name}"
        }
    }

    @Test
    fun `groups are ordered newest month first`() {
        val entries = listOf(
            file("old.mp4", 100L),
            file("new-a.mp4", 300L),
            file("new-b.mp4", 200L),
        )
        val items = mediaGridItems(
            entries = entries,
            viewMode = "grid",
            monthOf = months(
                100L to MediaMonthKey(2023, 7),
                200L to MediaMonthKey(2024, 1),
                300L to MediaMonthKey(2024, 1),
            ),
        )
        assertEquals(
            listOf("month:2024-1", "file:new-a.mp4", "file:new-b.mp4", "month:2023-7", "file:old.mp4"),
            kinds(items),
        )
    }

    @Test
    fun `unknown month sinks to the end`() {
        val entries = listOf(file("no-time.mp4", 0L), file("dated.mp4", 500L))
        val items = mediaGridItems(
            entries = entries,
            viewMode = "grid",
            monthOf = months(500L to MediaMonthKey(2024, 3)),
        )
        assertEquals(
            listOf("month:2024-3", "file:dated.mp4", "month:0-0", "file:no-time.mp4"),
            kinds(items),
        )
    }

    @Test
    fun `folder mode shows folders section first and never a watch card`() {
        val folders = listOf(MediaFolderEntry("movies", "/lib1/movies"), MediaFolderEntry("tv", "/lib1/tv"))
        val items = mediaGridItems(
            entries = listOf(file("a.mp4")),
            folders = folders,
            mode = "folder",
            viewMode = "grid",
            watch = listOf(MediaWatchRow("resume-me", "12%", "/lib1/resume-me.mp4")),
            monthOf = { MediaMonthKey(2024, 1) },
        )
        assertEquals(listOf("folders:2", "dir:movies", "dir:tv", "media:1", "file:a.mp4"), kinds(items))
    }

    @Test
    fun `empty folder gives media section only`() {
        val items = mediaGridItems(
            entries = listOf(file("a.mp4")),
            folders = emptyList(),
            mode = "folder",
            viewMode = "grid",
        )
        assertEquals(listOf("media:1", "file:a.mp4"), kinds(items))
    }

    @Test
    fun `list mode has no month headers`() {
        val items = mediaGridItems(
            entries = listOf(file("a.mp4", 100L)),
            viewMode = "list",
            monthOf = months(100L to MediaMonthKey(2024, 1)),
        )
        assertEquals(listOf("file:a.mp4"), kinds(items))
    }

    @Test
    fun `watch card leads the flat grid and is dropped without month grouping`() {
        val watch = listOf(MediaWatchRow("resume", "40%", "/lib1/resume.mp4"))
        val grid = mediaGridItems(
            entries = listOf(file("a.mp4", 100L)),
            viewMode = "grid",
            watch = watch,
            monthOf = months(100L to MediaMonthKey(2024, 1)),
        )
        assertEquals("watch:1", kinds(grid).first())

        // 音频不给 monthOf(控制器口径),因此没有月份标题;续播卡也不传给音频。
        val audio = mediaGridItems(entries = listOf(file("a.mp3", 100L)), viewMode = "grid")
        assertEquals(listOf("file:a.mp3"), kinds(audio))
    }

    @Test
    fun `novel entry leads flat doc grid and list, not folder mode`() {
        val entries = listOf(file("a.txt"))
        val grid = mediaGridItems(entries = entries, showNovelEntry = true)
        assertEquals("novel", kinds(grid).first())
        assertEquals(listOf("novel", "file:a.txt"), kinds(grid))

        val list = mediaGridItems(entries = entries, viewMode = "list", showNovelEntry = true)
        assertEquals(listOf("novel", "file:a.txt"), kinds(list))

        // 书单书架即便为空也要显示入口卡(由入口进入书架查看空态)
        assertEquals(listOf("novel"), kinds(mediaGridItems(emptyList(), showNovelEntry = true)))

        val folder = mediaGridItems(entries = entries, mode = "folder", showNovelEntry = true)
        assertEquals(listOf("media:1", "file:a.txt"), kinds(folder))
    }

    @Test
    fun `empty input produces empty list`() {
        assertTrue(mediaGridItems(emptyList(), mode = "flat", viewMode = "grid").isEmpty())
        assertTrue(mediaGridItems(emptyList(), mode = "folder", viewMode = "list").isEmpty())
    }

    @Test
    fun `list meta joins extension and human size`() {
        assertEquals("MP4 · 2.0 MB", mediaListMeta(Entry("clip.mp4", false, 2L * 1024 * 1024, 0L)))
        assertEquals("FLAC", mediaListMeta(Entry("song.flac", false, 0L, 0L)))
        assertEquals("", mediaListMeta(Entry("noext", false, 0L, 0L)))
    }
}