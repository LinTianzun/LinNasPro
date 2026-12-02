package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** C③:睡眠定时的纯计算(轮询间隔),状态机本身走 PlayerSleepTimer。 */
class PlayerSleepTimerTest {

    @Test
    fun remainingLessThanTickIsUsedAsIs() {
        assertEquals(5_000L, sleepDelayUntil(endsAt = 105_000L, now = 100_000L))
    }

    @Test
    fun longRemainingIsCappedByTick() {
        assertEquals(SLEEP_TICK_MS, sleepDelayUntil(endsAt = 3_600_000L, now = 0L))
    }

    @Test
    fun expiredTimerSchedulesImmediately() {
        assertEquals(0L, sleepDelayUntil(endsAt = 100_000L, now = 100_500L))
    }
}
