package com.linnaspro.app

import com.linnaspro.app.OfflineDownloader.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-24:OfflineDownloader 状态映射单测。
 *
 * `stateOf` 把持久化的 status 字符串映射成 UI 状态枚举,`stateRank` 决定传输页排序
 * (运行中置顶)。两处都是纯逻辑,此前零覆盖:status 字符串与服务端不同步时,
 * 离线下载列表会静默显示错误状态。internal 化后单测直接钉住映射与排序。
 */
class OfflineStateTest {

    @Test
    fun `stateOf 映射服务端 status 字符串`() {
        assertEquals(State.QUEUED, OfflineDownloader.stateOf(OfflineStore.ST_QUEUED))
        assertEquals(State.RUNNING, OfflineDownloader.stateOf(OfflineStore.ST_DOWNLOADING))
        assertEquals(State.PAUSED, OfflineDownloader.stateOf(OfflineStore.ST_PAUSED))
        assertEquals(State.DONE, OfflineDownloader.stateOf(OfflineStore.ST_DONE))
    }

    @Test
    fun `stateOf 未知或空 status 归为失败而不是崩溃`() {
        assertEquals(State.FAILED, OfflineDownloader.stateOf(""))
        assertEquals(State.FAILED, OfflineDownloader.stateOf("whatever"))
        assertEquals(State.FAILED, OfflineDownloader.stateOf("done "))
    }

    @Test
    fun `stateRank 运行中置顶,完成沉底`() {
        val rank = { s: State -> OfflineDownloader.stateRank(s) }
        assertEquals(0, rank(State.RUNNING))
        assertEquals(1, rank(State.QUEUED))
        assertEquals(2, rank(State.PAUSED))
        assertEquals(3, rank(State.FAILED))
        assertEquals(4, rank(State.DONE))
        // 排序语义:运行中 > 排队 > 暂停 > 失败 > 完成
        assertTrue(rank(State.RUNNING) < rank(State.DONE))
        assertTrue(rank(State.QUEUED) < rank(State.PAUSED))
        assertTrue(rank(State.PAUSED) < rank(State.FAILED))
    }
}
