package com.linnaspro.app

import com.linnaspro.app.data.PlaybackEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AND-P-04:批量预取「继续观看」剩余分钟数的纯计算部分。
 *
 * 真实查库路径(Room)需要 Android 运行时,故这里只覆盖 [PlaybackStore.remainingMinutesOf]
 * 的分支:大于 10 秒且距结尾超过 30 秒才可续播,分钟数向上取整。
 */
class PlaybackStoreBatchTest {

    private fun entity(vpath: String, positionMs: Long, durationMs: Long) =
        PlaybackEntity(vpath = vpath, positionMs = positionMs, durationMs = durationMs, timestampMs = 0L)

    @Test
    fun remainingMinutesRoundsUpToNextMinute() {
        // 剩余 90 秒 → 2 分钟(向上取整,避免显示「还剩 1 分钟」但其实还有 1:30)
        assertEquals(2, PlaybackStore.remainingMinutesOf(entity("/lib1/a.mp4", 10_000L, 100_000L)))
        // 剩余正好 30 秒(可续播下限) → 1 分钟
        assertEquals(1, PlaybackStore.remainingMinutesOf(entity("/lib1/b.mp4", 70_000L, 100_000L)))
        // 剩余 61 秒 → 2 分钟
        assertEquals(2, PlaybackStore.remainingMinutesOf(entity("/lib1/c.mp4", 39_000L, 100_000L)))
    }

    @Test
    fun shortOrFinishedProgressHasNoResumeLabel() {
        // 进度不足 10 秒
        assertEquals(0, PlaybackStore.remainingMinutesOf(entity("/lib1/d.mp4", 5_000L, 100_000L)))
        // 距结尾不足 30 秒(等同看完)
        assertEquals(0, PlaybackStore.remainingMinutesOf(entity("/lib1/e.mp4", 90_000L, 100_000L)))
        // 已播完 / 时长非法
        assertEquals(0, PlaybackStore.remainingMinutesOf(entity("/lib1/f.mp4", 100_000L, 100_000L)))
        assertEquals(0, PlaybackStore.remainingMinutesOf(entity("/lib1/g.mp4", 10_000L, 0L)))
    }
}