package com.linnaspro.app

import com.linnaspro.app.transfer.UploadRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 上传行装配单测:状态 → 文案/进度/按钮,与旧 renderUploads 的 when 逻辑一一对应。 */
class UploadRowsTest {

    private fun build(state: String, sent: Long, size: Long) =
        UploadRows.build("a.mp4", state, sent, size, SpeedMeter(), System.currentTimeMillis())

    @Test
    fun `进行中显示状态与百分比`() {
        val r = build("上传中", 50, 100)
        assertEquals("上传中 50% · 50 B / 100 B", r.stateText)
        assertEquals(50, r.pct)
        assertTrue(r.showBar)
        assertTrue(r.showAction)
    }

    @Test
    fun `进行中速度独立展示在左下角`() {
        val m = SpeedMeter()
        val t0 = System.currentTimeMillis()
        m.update(t0 - 1000, 0)
        m.update(t0, 1024 * 1024)
        val r = UploadRows.build("a.mp4", "上传中", 1024 * 1024, 1024 * 1024, m, t0)
        assertTrue(r.stateText.contains("100%"))
        assertFalse(r.stateText.contains("MB/s"))
        assertTrue(r.speedText.contains("MB/s"))
    }

    @Test
    fun `完成或失败时不再显示速度`() {
        assertTrue(build("完成", 100, 100).speedText.isEmpty())
        assertTrue(build("失败:网络中断", 30, 100).speedText.isEmpty())
    }

    @Test
    fun `完成时文案固定且隐藏进度条与按钮`() {
        val r = build("完成", 100, 100)
        assertEquals("已完成", r.stateText)
        assertEquals(100, r.pct)
        assertFalse(r.showBar)
        assertFalse(r.showAction)
    }

    @Test
    fun `失败态原文显示且按钮为重试`() {
        val r = build("失败:网络中断", 30, 100)
        assertEquals("失败:网络中断", r.stateText)
        assertEquals("重试", r.actionLabel)
        assertTrue(r.showAction)
    }

    @Test
    fun `排队中按钮为暂停`() {
        assertEquals("暂停", build("排队中", 0, 100).actionLabel)
    }

    @Test
    fun `上传中按钮为暂停`() {
        assertEquals("暂停", build("上传中", 10, 100).actionLabel)
    }

    @Test
    fun `已暂停按钮为继续`() {
        assertEquals("继续", build("已暂停", 10, 100).actionLabel)
    }

    @Test
    fun `已取消等其他状态按钮为取消`() {
        assertEquals("取消", build("已取消", 0, 100).actionLabel)
    }

    @Test
    fun `零大小任务进度为 0 不崩溃`() {
        val r = build("上传中", 0, 0)
        assertEquals(0, r.pct)
        assertEquals("上传中 0%", r.stateText)
    }
}
