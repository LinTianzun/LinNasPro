package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 选集正序 / 倒序的纯逻辑:显示顺序只重排下标,播放与续播仍用原始下标。
 */
class PlayerEpisodeOrderTest {

    @Test
    fun ascendingKeepsOriginalOrder() {
        assertEquals(listOf(0, 1, 2, 3), orderedEpisodeIndexes(4, EPISODE_ORDER_ASC))
    }

    @Test
    fun descendingReversesOrder() {
        assertEquals(listOf(3, 2, 1, 0), orderedEpisodeIndexes(4, EPISODE_ORDER_DESC))
    }

    @Test
    fun unknownOrderFallsBackToAscending() {
        assertEquals(listOf(0, 1, 2), orderedEpisodeIndexes(3, "shuffle"))
    }

    @Test
    fun emptyListStaysEmpty() {
        assertEquals(emptyList<Int>(), orderedEpisodeIndexes(0, EPISODE_ORDER_DESC))
    }

    @Test
    fun toggleFlipsBetweenAscAndDesc() {
        assertEquals(EPISODE_ORDER_DESC, nextEpisodeOrder(EPISODE_ORDER_ASC))
        assertEquals(EPISODE_ORDER_ASC, nextEpisodeOrder(EPISODE_ORDER_DESC))
        assertEquals(EPISODE_ORDER_DESC, nextEpisodeOrder("shuffle"))
    }

    @Test
    fun displayPositionMapsBackToOriginalIndex() {
        // 选中第 2 集:正序显示位置 2,倒序显示位置 1 —— 点选仍要回到原始下标
        val asc = orderedEpisodeIndexes(5, EPISODE_ORDER_ASC)
        val desc = orderedEpisodeIndexes(5, EPISODE_ORDER_DESC)
        assertEquals(2, asc.indexOf(2))
        assertEquals(2, asc[2])
        assertEquals(2, desc.indexOf(2))
        assertEquals(2, desc[2])
        assertEquals(4, desc.first())
    }
}
