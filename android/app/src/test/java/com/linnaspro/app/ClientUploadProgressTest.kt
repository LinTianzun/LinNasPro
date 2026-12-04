package com.linnaspro.app

import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分片内细粒度进度:一次 16 MiB 的 chunk 必须按 256 KiB 段回调,
 * 否则上传进度条只会在整片确认后跳一次。
 */
class ClientUploadProgressTest {

    @Test
    fun `按段回调且单调递增到全片`() {
        val length = 1024 * 1024 // 1 MiB → 4 段
        val data = ByteArray(length) { it.toByte() }
        val reports = mutableListOf<Long>()
        val body = SliceRequestBody(data, 0, length, baseSent = 500L) { reports += it }
        val sink = Buffer()
        body.writeTo(sink)

        assertEquals(length.toLong(), body.contentLength())
        assertEquals(length.toLong(), sink.size)
        assertTrue("应分段回调,实际 ${reports.size} 次", reports.size > 1)
        assertEquals(500L + length, reports.last())
        assertEquals(reports.sorted(), reports)
    }

    @Test
    fun `零长度分片不回调负值也不抛异常`() {
        val reports = mutableListOf<Long>()
        val body = SliceRequestBody(ByteArray(1), 0, 0, baseSent = 7L) { reports += it }
        body.writeTo(Buffer())
        assertTrue(reports.all { it >= 7L })
    }
}
