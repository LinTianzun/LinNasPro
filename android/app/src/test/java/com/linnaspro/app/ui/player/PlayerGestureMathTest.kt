package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C③:播放器手势纯计算的边界用例(音量/亮度钳制、进度钳制、模式判定)。 */
class PlayerGestureMathTest {

    @Test
    fun portraitVerticalMovementIsIgnored() {
        assertTrue(portraitVerticalIgnored(dx = 4f, dy = 40f, landscape = false))
        assertFalse(portraitVerticalIgnored(dx = 40f, dy = 10f, landscape = false))
        assertFalse(portraitVerticalIgnored(dx = 4f, dy = 40f, landscape = true))
        assertFalse(portraitVerticalIgnored(dx = 2f, dy = 20f, landscape = false))
    }

    @Test
    fun horizontalDragWinsOverVertical() {
        assertEquals(3, gestureModeFor(dx = 40f, dy = 39f, downX = 10f, videoWidth = 100))
        assertEquals(3, gestureModeFor(dx = 13f, dy = 0f, downX = 10f, videoWidth = 100))
    }

    @Test
    fun verticalDragUsesScreenHalf() {
        assertEquals(2, gestureModeFor(dx = 2f, dy = 30f, downX = 10f, videoWidth = 100))
        assertEquals(1, gestureModeFor(dx = 2f, dy = 30f, downX = 80f, videoWidth = 100))
        assertEquals(0, gestureModeFor(dx = 5f, dy = 10f, downX = 80f, videoWidth = 100))
        assertEquals(0, gestureModeFor(dx = 12f, dy = 12f, downX = 80f, videoWidth = 100))
    }

    @Test
    fun volumeRaisesUpwardsAndClamps() {
        // 向上滑 100px、区域高 1000px、最大音量 15、灵敏度 1.0 → 约 +1 格
        assertEquals(8, volumeTarget(start = 7, dy = -100f, areaH = 1000f, max = 15, sens = 1f))
        assertEquals(15, volumeTarget(start = 14, dy = -900f, areaH = 1000f, max = 15, sens = 1f))
        assertEquals(0, volumeTarget(start = 1, dy = 900f, areaH = 1000f, max = 15, sens = 1f))
    }

    @Test
    fun brightnessClamps() {
        assertEquals(1f, brightnessTarget(start = 0.9f, dy = -900f, areaH = 1000f, sens = 1f), 0.0001f)
        assertEquals(0.01f, brightnessTarget(start = 0.2f, dy = 900f, areaH = 1000f, sens = 1f), 0.0001f)
        assertEquals(0.5f, brightnessTarget(start = 0.5f, dy = 0f, areaH = 1000f, sens = 1f), 0.0001f)
    }

    @Test
    fun seekTargetClampsToMedia() {
        assertEquals(60_000L, seekTargetFor(startMs = 30_000L, dx = 50f, areaW = 100f, total = 60_000L))
        // 越过结尾时钳制在总时长
        assertEquals(60_000L, seekTargetFor(startMs = 60_000L, dx = 50f, areaW = 100f, total = 60_000L))
        assertEquals(0L, seekTargetFor(startMs = 5_000L, dx = -50f, areaW = 100f, total = 60_000L))
        assertEquals(60_000L, seekTargetFor(startMs = 59_000L, dx = 500f, areaW = 100f, total = 60_000L))
    }

    @Test
    fun seekHintShowsSignedOffset() {
        assertEquals("→ 1:30  (+12 秒)", seekHintFor(targetMs = 90_000L, deltaMs = 12_000L, timeText = "1:30"))
        assertEquals("→ 0:40  (-5 秒)", seekHintFor(targetMs = 40_000L, deltaMs = -5_000L, timeText = "0:40"))
        assertEquals("→ 0:40  (+0 秒)", seekHintFor(targetMs = 40_000L, deltaMs = 400L, timeText = "0:40"))
    }
}
