package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** task-30:启动耗时纯函数的单测(判决阈值 / 裁剪 / JSON 容错)。 */
@RunWith(RobolectricTestRunner::class)
class StartupTraceTest {

    @Test
    fun coldVerdictBoundaries() {
        assertEquals(StartupVerdict.OK, startupVerdict(0, true))
        assertEquals(StartupVerdict.OK, startupVerdict(1199, true))
        assertEquals(StartupVerdict.WARN, startupVerdict(1200, true))
        assertEquals(StartupVerdict.WARN, startupVerdict(5000, true))
    }

    @Test
    fun warmVerdictBoundaries() {
        assertEquals(StartupVerdict.OK, startupVerdict(699, false))
        assertEquals(StartupVerdict.WARN, startupVerdict(700, false))
        // 冷启动阈值更宽松:699ms 在冷启动下也是 ok。
        assertEquals(StartupVerdict.OK, startupVerdict(699, true))
    }

    @Test
    fun appendKeepsOrderAndCaps() {
        val one = appendTrace(emptyList(), StartupTraceEntry(99, 99, false), max = 20)
        assertEquals(1, one.size)

        val base = (1..25).map { StartupTraceEntry(it.toLong(), it.toLong(), true) }
        val trimmed = appendTrace(base, StartupTraceEntry(100, 100, true))
        assertEquals(20, trimmed.size)
        assertEquals(100L, trimmed.last().ms)
        assertEquals(7L, trimmed.first().ms) // 1..25 + 100 共 26 条,保留后 20 条从 ms=7 起
    }

    @Test
    fun parseRoundTripAndTolerance() {
        val list = listOf(StartupTraceEntry(1, 100, true), StartupTraceEntry(2, 800, false))
        assertEquals(list, parseTraces(tracesToJson(list)))

        assertTrue(parseTraces(null).isEmpty())
        assertTrue(parseTraces("").isEmpty())
        assertTrue(parseTraces("not json").isEmpty())
        assertTrue(parseTraces("{}").isEmpty())
        // 毫秒为负的脏条目跳过
        assertTrue(parseTraces("[{\"ts\":1,\"ms\":-5,\"cold\":true}]").isEmpty())

        // 缺省字段:ts 默认 0、cold 默认 true
        val one = parseTraces("[{\"ms\":42}]")
        assertEquals(1, one.size)
        assertEquals(42L, one[0].ms)
        assertTrue(one[0].cold)
    }
}
