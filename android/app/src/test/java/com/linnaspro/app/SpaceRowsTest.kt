package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 消息列表 Compose 化的纯逻辑测试:行模型与「按日分组」构建器。
 * 气泡左右判定 isMine() 依赖 Activity 状态,不在此覆盖。
 */
class SpaceRowsTest {

    private fun msg(seq: Long, created: Long) = SpaceMessage(
        seq = seq,
        kind = "message",
        text = "t$seq",
        sender = "",
        clientId = "c$seq",
        created = created,
    )

    @Test
    fun dayDividerInsertsOncePerDay() {
        // 同一天的两条消息只插一个日期分隔,分隔在首条之前。
        val rows = buildSpaceRows(
            listOf(msg(1, 86400), msg(2, 90000)),
            emptyList(),
        )
        assertEquals(listOf("day", "msg", "msg"), rows.map { it.rowType })
        assertEquals(86400L, (rows[0] as SpaceRow.Day).daySec)
        assertEquals("m1", (rows[1] as SpaceRow.Msg).let { "m${it.m.seq}" })
    }

    @Test
    fun differentDaysGetSeparateDividers() {
        val rows = buildSpaceRows(
            listOf(msg(1, 0), msg(2, 86400), msg(3, 86400), msg(4, 172800)),
            emptyList(),
        )
        assertEquals(listOf("day", "msg", "day", "msg", "msg", "day", "msg"), rows.map { it.rowType })
    }

    @Test
    fun emptyListYieldsEmptyRows() {
        assertEquals(emptyList<SpaceRow>(), buildSpaceRows(emptyList(), emptyList()))
    }

    @Test
    fun rowKeysAreUniqueAndStable() {
        val rows = buildSpaceRows(
            listOf(msg(1, 0), msg(2, 86400)),
            emptyList(),
        )
        assertEquals(setOf("d0", "m1", "d1", "m2"), rows.map { it.rowKey }.toSet())
    }

    @Test
    fun messagesOrderPreserved() {
        val input = listOf(msg(5, 172800), msg(3, 86400), msg(4, 86401))
        val rows = buildSpaceRows(input, emptyList()).filterIsInstance<SpaceRow.Msg>()
        assertEquals(listOf(5L, 3L, 4L), rows.map { it.m.seq })
    }
}
