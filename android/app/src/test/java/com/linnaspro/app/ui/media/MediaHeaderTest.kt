package com.linnaspro.app.ui.media

import com.linnaspro.app.OfflineStore
import org.junit.Assert.assertEquals
import org.junit.Test

/** P6:媒体头部离线计数的纯函数口径(只算下载完成的音视频/图片)。 */
class MediaHeaderTest {

    private fun item(name: String, status: String) = OfflineStore.Item(
        vpath = "/lib1/$name",
        name = name,
        size = 100,
        bytes = 100,
        status = status,
    )

    @Test
    fun countsDoneMediaOnly() {
        val items = listOf(
            item("movie.mp4", OfflineStore.ST_DONE),
            item("photo.JPG", OfflineStore.ST_DONE),
            item("song.flac", OfflineStore.ST_DONE),
            item("doc.pdf", OfflineStore.ST_DONE),      // 非媒体
            item("pending.mkv", OfflineStore.ST_DOWNLOADING), // 未完成
            item("failed.png", OfflineStore.ST_FAILED),
        )
        assertEquals(3, offlineMediaCount(items))
    }

    @Test
    fun emptyListIsZero() {
        assertEquals(0, offlineMediaCount(emptyList()))
    }

    @Test
    fun noExtensionIgnored() {
        assertEquals(0, offlineMediaCount(listOf(item("README", OfflineStore.ST_DONE))))
    }
}
