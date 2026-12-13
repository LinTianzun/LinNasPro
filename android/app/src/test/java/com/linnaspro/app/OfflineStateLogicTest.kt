package com.linnaspro.app

import com.linnaspro.app.ui.AgeUnit
import com.linnaspro.app.ui.OFFLINE_FAILURE_THRESHOLD
import com.linnaspro.app.ui.OfflineState
import com.linnaspro.app.ui.bannerTextRes
import com.linnaspro.app.ui.cacheAge
import com.linnaspro.app.ui.cacheAgeTextRes
import com.linnaspro.app.ui.computeOfflineState
import com.linnaspro.app.ui.isNetworkLevelFailure
import com.linnaspro.app.ui.shouldUseCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** `ui/OfflineState.kt` 的纯逻辑单测(三态判定 / 缓存退化 / 时间文案档位)。 */
class OfflineStateLogicTest {

    @Test
    fun offline_whenNetworkDown_regardlessOfFailures() {
        assertEquals(OfflineState.OFFLINE, computeOfflineState(online = false, consecutiveFailures = 0))
        assertEquals(OfflineState.OFFLINE, computeOfflineState(online = false, consecutiveFailures = 99))
    }

    @Test
    fun online_whenNetworkUp_andFailuresBelowThreshold() {
        assertEquals(OfflineState.ONLINE, computeOfflineState(online = true, consecutiveFailures = 0))
        assertEquals(
            OfflineState.ONLINE,
            computeOfflineState(online = true, consecutiveFailures = OFFLINE_FAILURE_THRESHOLD - 1),
        )
    }

    @Test
    fun degraded_whenNetworkUp_butFailuresReachThreshold() {
        assertEquals(
            OfflineState.DEGRADED,
            computeOfflineState(online = true, consecutiveFailures = OFFLINE_FAILURE_THRESHOLD),
        )
        // 自定义阈值
        assertEquals(
            OfflineState.DEGRADED,
            computeOfflineState(online = true, consecutiveFailures = 3, threshold = 3),
        )
        // 非法阈值回退默认
        assertEquals(
            OfflineState.ONLINE,
            computeOfflineState(online = true, consecutiveFailures = 1, threshold = 0),
        )
    }

    @Test
    fun shouldUseCache_onlyForNetworkLevelFailures() {
        assertTrue(shouldUseCache(0))
        assertTrue(shouldUseCache(-1))
        assertTrue(isNetworkLevelFailure(0))
        for (code in listOf(401, 403, 404, 500, 502)) {
            assertFalse(shouldUseCache(code))
            assertFalse(isNetworkLevelFailure(code))
        }
    }

    @Test
    fun cacheAge_bucketsByDuration() {
        val base = 1_700_000_000_000L
        assertEquals(AgeUnit.JUST_NOW, cacheAge(base, base + 30_000L).unit)
        assertEquals(AgeUnit.MINUTES, cacheAge(base, base + 5 * 60_000L).unit)
        assertEquals(5, cacheAge(base, base + 5 * 60_000L).count)
        assertEquals(AgeUnit.HOURS, cacheAge(base, base + 3 * 3_600_000L).unit)
        assertEquals(3, cacheAge(base, base + 3 * 3_600_000L).count)
        assertEquals(AgeUnit.DAYS, cacheAge(base, base + 2 * 86_400_000L).unit)
        assertEquals(2, cacheAge(base, base + 2 * 86_400_000L).count)
    }

    @Test
    fun cacheAge_futureTimestampTreatedAsJustNow() {
        val base = 1_700_000_000_000L
        assertEquals(AgeUnit.JUST_NOW, cacheAge(base + 10_000L, base).unit)
    }

    @Test
    fun textResources_mapToExpectedStrings() {
        assertEquals(R.string.offline_just_now, cacheAgeTextRes(cacheAge(0L, 0L)))
        assertEquals(R.string.offline_age_minutes, cacheAgeTextRes(cacheAge(0L, 5 * 60_000L)))
        assertEquals(R.string.offline_age_hours, cacheAgeTextRes(cacheAge(0L, 3 * 3_600_000L)))
        assertEquals(R.string.offline_age_days, cacheAgeTextRes(cacheAge(0L, 2 * 86_400_000L)))
        assertEquals(0, bannerTextRes(OfflineState.ONLINE))
        assertEquals(R.string.offline_banner_offline, bannerTextRes(OfflineState.OFFLINE))
        assertEquals(R.string.offline_banner_degraded, bannerTextRes(OfflineState.DEGRADED))
    }
}
