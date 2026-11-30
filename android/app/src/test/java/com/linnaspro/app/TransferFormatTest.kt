package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** 传输进度文案的纯逻辑单测:`5.0 MB / 100.0 MB · 42%`。 */
class TransferFormatTest {

    @Test
    fun `小于 1KB 用字节显示`() {
        assertEquals("0 B", TransferFormat.size(0))
        assertEquals("999 B", TransferFormat.size(999))
    }

    @Test
    fun `按 KB MB GB 保留一位小数`() {
        assertEquals("5.0 KB", TransferFormat.size(5 * 1024L))
        assertEquals("5.0 MB", TransferFormat.size(5L * 1024 * 1024))
        assertEquals("1.5 GB", TransferFormat.size((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun `详细进度包含已传与总量`() {
        assertEquals(
            "5.0 MB / 100.0 MB · 5%",
            TransferFormat.progress(5L * 1024 * 1024, 100L * 1024 * 1024),
        )
    }

    @Test
    fun `未知总量时只显示已完成`() {
        assertEquals("2.0 KB", TransferFormat.progress(2048, 0))
    }

    @Test
    fun `带速度的进度`() {
        val text = TransferFormat.progressWithSpeed(
            5L * 1024 * 1024, 100L * 1024 * 1024, 12L * 1024 * 1024,
        )
        assertEquals("5.0 MB / 100.0 MB · 5% · 12.0 MB/s", text)
    }

    @Test
    fun `没有速度时不追加`() {
        assertEquals(
            "1.0 KB / 2.0 KB · 50%",
            TransferFormat.progressWithSpeed(1024, 2048, 0),
        )
    }
}
