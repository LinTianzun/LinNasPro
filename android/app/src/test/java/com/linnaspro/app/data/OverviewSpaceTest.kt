package com.linnaspro.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * /api/overview 的 spaceWarnPercent / spaceCriticalPercent 是「可用空间」阈值
 * （见 server/overview.go 与 server/overview_test.go），客户端不能用「已用百分比」比较。
 */
class OverviewSpaceTest {

    private fun overview(total: Double, free: Double, warn: Int = 10, critical: Int = 3) =
        Overview(totalMB = total, freeMB = free, spaceWarnPercent = warn, spaceCriticalPercent = critical)

    @Test
    fun healthyWhenFreeIsPlenty() {
        val o = overview(total = 100.0, free = 98.0)
        assertFalse(o.inWarn)
        assertFalse(o.inCritical)
    }

    @Test
    fun warnWhenFreeDropsBelowWarnThreshold() {
        val o = overview(total = 100.0, free = 9.0)
        assertTrue(o.inWarn)
        assertFalse(o.inCritical)
    }

    @Test
    fun criticalOnlyWhenFreeDropsBelowCriticalThreshold() {
        val o = overview(total = 100.0, free = 2.0)
        assertTrue(o.inWarn)
        assertTrue(o.inCritical)
    }

    @Test
    fun fortyFivePercentUsedIsNotWarn() {
        // 45% 已用 = 55% 可用，远高于 10% 预警线：这是「hero 进度条变红」的回归用例。
        val o = overview(total = 200.0, free = 110.0)
        assertFalse(o.inWarn)
        assertFalse(o.inCritical)
    }

    @Test
    fun freePercentIsClamped() {
        assertTrue(overview(total = 0.0, free = 0.0).freePercent == 100)
        assertTrue(overview(total = 10.0, free = -5.0).freePercent == 0)
    }
}
