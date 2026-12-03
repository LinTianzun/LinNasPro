package com.linnaspro.app.domain

import com.linnaspro.app.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * D1:媒体库「照片 / 视频」平铺模式的按月时间线分组(纯逻辑单测)。
 *
 * 组间最新月份在前、组内按修改时间倒序、无时间的条目落到末尾未知组。
 */
class MediaMonthGroupingTest {

    private fun file(name: String, ts: Long) = Entry(name, false, 1L, ts)

    // 三个不同月份的秒级时间戳(具体日期不重要,分组用注入映射,避免依赖设备时区)
    private val nov = 1_700_000_000L
    private val dec = 1_703_000_000L
    private val jan = 1_705_000_000L

    private val novLater = 1_700_000_900L
    private val noTime = 0L

    private val monthByTs = mapOf(
        nov to MediaMonthKey(2023, 11),
        novLater to MediaMonthKey(2023, 11),
        dec to MediaMonthKey(2023, 12),
        jan to MediaMonthKey(2024, 1),
        noTime to MediaMonthKey(0, 0),
    )

    private fun monthOf(ts: Long): MediaMonthKey = monthByTs.getValue(ts)

    @Test
    fun `groups are ordered newest month first`() {
        val groups = MediaMonthGrouping.group(
            listOf(file("a.jpg", nov), file("b.jpg", jan), file("c.jpg", dec)),
            { ts -> monthOf(ts) },
        )
        assertEquals(3, groups.size)
        assertEquals(listOf(MediaMonthKey(2024, 1), MediaMonthKey(2023, 12), MediaMonthKey(2023, 11)), groups.map { it.first })
    }

    @Test
    fun `entries inside a month are ordered newest first`() {
        val groups = MediaMonthGrouping.group(listOf(file("old.jpg", nov), file("new.jpg", novLater)), { ts -> monthOf(ts) })
        assertEquals(1, groups.size)
        assertEquals(listOf("new.jpg", "old.jpg"), groups.single().second.map { it.name })
    }

    @Test
    fun `entries without modification time go to the last unknown group`() {
        val groups = MediaMonthGrouping.group(listOf(file("x.jpg", noTime), file("y.jpg", jan)), { ts -> monthOf(ts) })
        assertEquals(2, groups.size)
        assertEquals(MediaMonthKey(2024, 1), groups[0].first)
        assertEquals(MediaMonthKey(0, 0), groups[1].first)
        assertTrue(!groups[1].first.isKnown)
        assertEquals(listOf("x.jpg"), groups[1].second.map { it.name })
    }

    @Test
    fun `empty input yields no groups`() {
        assertTrue(MediaMonthGrouping.group(emptyList(), { ts -> monthOf(ts) }).isEmpty())
    }

    @Test
    fun `unknown month key is not marked known`() {
        assertTrue(!MediaMonthKey(0, 0).isKnown)
        assertTrue(MediaMonthKey(2024, 1).isKnown)
    }

    @Test
    fun `monthOf reads seconds and keeps local month`() {
        // 1_700_000_000s = 2023-11-14 22:13:20 UTC,任何时区都落在 2023 年 11 月
        assertEquals(MediaMonthKey(2023, 11), MediaMonthGrouping.monthOfSeconds(1_700_000_000L))
        assertEquals(MediaMonthKey(0, 0), MediaMonthGrouping.monthOfSeconds(0L))
        assertEquals(MediaMonthKey(0, 0), MediaMonthGrouping.monthOfSeconds(-5L))
    }

    @Test
    fun `monthOf uses millisecond conversion not raw seconds`() {
        val cal = Calendar.getInstance().apply { timeInMillis = 1_700_000_000L * 1000L }
        assertEquals(
            MediaMonthKey(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1),
            MediaMonthGrouping.monthOfSeconds(1_700_000_000L),
        )
    }
}