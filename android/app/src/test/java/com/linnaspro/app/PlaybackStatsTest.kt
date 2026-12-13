package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** task-30:播放器首帧纯函数的单测(档位 / 类型判定 / 样本裁剪与解析)。 */
@RunWith(RobolectricTestRunner::class)
class PlaybackStatsTest {

    @Test
    fun bucketBoundaries() {
        assertEquals(FirstFrameBucket.FAST, firstFrameBucket(0))
        assertEquals(FirstFrameBucket.FAST, firstFrameBucket(499))
        assertEquals(FirstFrameBucket.OK, firstFrameBucket(500))
        assertEquals(FirstFrameBucket.OK, firstFrameBucket(1500))
        assertEquals(FirstFrameBucket.SLOW, firstFrameBucket(1501))
    }

    @Test
    fun playbackKindClassification() {
        assertEquals("local", playbackKindOf("file:///sdcard/a.mp4"))
        assertEquals("transcode", playbackKindOf("http://h/api/transcode?p=1"))
        assertEquals("vault", playbackKindOf("http://h/api/vault/raw?id=1"))
        assertEquals("unknown", playbackKindOf(""))
        assertEquals("direct", playbackKindOf("http://h/api/raw?p=1"))
    }

    @Test
    fun appendAndParseSamples() {
        val s = FirstFrameSample(1, 300, "direct", "/lib1/a.mp4")
        assertEquals(listOf(s), parseSamples(samplesToJson(listOf(s))))
        assertTrue(parseSamples("bad").isEmpty())
        assertTrue(parseSamples("").isEmpty())

        val grown = appendSample(
            (1..25).map { FirstFrameSample(it.toLong(), it.toLong(), "direct", "p") },
            FirstFrameSample(9, 9, "direct", "p"),
        )
        assertEquals(20, grown.size)
        assertEquals(9L, grown.last().ms)
    }
}
