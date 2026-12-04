package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * C5:顶栏「当前倍速」chip 的循环序列。
 *
 * 循环只走 1.0 → 1.25 → 1.5 → 2.0 → 1.0;面板里的 0.5 / 0.75 仍可选,
 * 但不是循环档位,点 chip 时回到 1.0。
 */
class PlayerSpeedCycleTest {

    @Test
    fun `cycle steps up through the four presets`() {
        assertEquals(1.25f, nextCycleSpeed(1.0f), 0f)
        assertEquals(1.5f, nextCycleSpeed(1.25f), 0f)
        assertEquals(2.0f, nextCycleSpeed(1.5f), 0f)
    }

    @Test
    fun `cycle wraps from 2x back to 1x`() {
        assertEquals(1.0f, nextCycleSpeed(2.0f), 0f)
    }

    @Test
    fun `panel-only speeds jump to 1x`() {
        assertEquals(1.0f, nextCycleSpeed(0.5f), 0f)
        assertEquals(1.0f, nextCycleSpeed(0.75f), 0f)
    }

    @Test
    fun `cycle sequence itself is the documented four values`() {
        assertEquals(listOf(1.0f, 1.25f, 1.5f, 2.0f), SPEED_CYCLE)
    }
}