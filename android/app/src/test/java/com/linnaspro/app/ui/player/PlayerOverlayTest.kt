package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 播放器覆盖层纯逻辑单测。
 *
 * 阶段1:[playerTitle] 与 XML 时代 `updateTitleWithIndex` 的拼接口径必须完全一致,
 * [middleEllipsis] 负责在没有 XML `ellipsize="middle"` 的情况下做中间省略。
 * 阶段2:[formatClock] 与控制器原 `fmtTime` 的口径必须完全一致。
 */
class PlayerOverlayTest {

    // ---------- playerTitle ----------

    @Test
    fun `single item keeps name untouched`() {
        assertEquals("电影.mkv", playerTitle("电影.mkv", 0, 1))
        assertEquals("电影.mkv", playerTitle("电影.mkv", 3, 1))
    }

    @Test
    fun `playlist prepends one-based index`() {
        assertEquals("1/3 · A.mkv", playerTitle("A.mkv", 0, 3))
        assertEquals("3/3 · C.mkv", playerTitle("C.mkv", 2, 3))
    }

    @Test
    fun `out of range index still renders`() {
        // 防御:索引越界时不崩溃,照常拼接(与旧实现一致)
        assertEquals("5/3 · A.mkv", playerTitle("A.mkv", 4, 3))
    }

    // ---------- middleEllipsis ----------

    @Test
    fun `fits exactly returns original`() {
        assertEquals("abcdef", middleEllipsis("abcdef", 6))
        assertEquals("abcdef", middleEllipsis("abcdef", 9))
    }

    @Test
    fun `truncates keeping head and tail`() {
        // kept=4 → head 2 / tail 2
        assertEquals("ab…ef", middleEllipsis("abcdef", 4))
        // kept=5 → head 3 / tail 2
        assertEquals("abc…ef", middleEllipsis("abcdef", 5))
    }

    @Test
    fun `degenerate budget`() {
        assertEquals("…", middleEllipsis("abcdef", 0))
        assertEquals("…", middleEllipsis("abcdef", -1))
        // kept=1 → head 1 / tail 0
        assertEquals("a…", middleEllipsis("abcdef", 1))
        // kept=2 → head 1 / tail 1
        assertEquals("a…f", middleEllipsis("abcdef", 2))
    }

    @Test
    fun `empty text is safe`() {
        assertEquals("", middleEllipsis("", 0))
        assertEquals("", middleEllipsis("", 4))
    }

    @Test
    fun `never exceeds budget`() {
        val text = "第01集_漫长的文件名_测试.mp4"
        for (kept in 1 until text.length) {
            val out = middleEllipsis(text, kept)
            // 输出字符数 = 保留数 + 省略号
            assertEquals(kept + 1, out.length)
            // 省略号固定在 head 之后:head 长度 = (kept + 1) / 2
            assertEquals('…', out[(kept + 1) / 2])
        }
    }

    // ---------- formatClock(阶段2 底栏时间轴) ----------

    @Test
    fun `clock keeps m ss under one hour`() {
        assertEquals("0:00", formatClock(0))
        assertEquals("0:09", formatClock(9_500))
        assertEquals("1:05", formatClock(65_000))
        assertEquals("59:59", formatClock(3_599_000))
    }

    @Test
    fun `clock switches to h mm ss from one hour`() {
        assertEquals("1:00:00", formatClock(3_600_000))
        assertEquals("1:01:01", formatClock(3_661_000))
        assertEquals("6:39:59", formatClock(23_999_000))
    }

    @Test
    fun `clock clamps negative to zero`() {
        assertEquals("0:00", formatClock(-1))
    }

    @Test
    fun `clock pads minutes and seconds`() {
        assertEquals("10:00", formatClock(600_000))
        assertEquals("1:00:09", formatClock(3_609_000))
    }
}
