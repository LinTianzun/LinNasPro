package com.linnaspro.app.ui.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 通知中心纯逻辑单测:排序、未读计数、筛选、link 映射、相对时间。 */
class NotificationLogicTest {

    private fun item(
        id: String,
        type: String = "disk",
        level: String = "info",
        time: Long = 1000L,
        link: String = "",
        acked: Boolean = false,
        active: Boolean = true,
    ) = NotifyItem(id, type, level, "t-$id", "d-$id", time, link, acked, active)

    // ---------- 排序 ----------
    @Test
    fun sortActiveFirstThenTimeDescThenId() {
        val a = item("a", time = 100, active = true)
        val b = item("b", time = 300, active = true)
        val c = item("c", time = 999, active = false) // 已恢复,即便更新也沉底
        val d = item("d", time = 300, active = true) // 与 b 同时间,id 更大

        val sorted = notifySort(listOf(a, c, b, d))
        assertEquals(listOf("b", "d", "a", "c"), sorted.map { it.id })
    }

    // ---------- 未读口径 ----------
    @Test
    fun unreadCountsWarnErrorAndActiveButNotAcked() {
        val items = listOf(
            item("1", level = "info", active = true),   // 未读(活跃)
            item("2", level = "info", active = false),  // 已读(恢复且非 warn/error)
            item("3", level = "warn", active = false),  // 未读(warn 即使已恢复)
            item("4", level = "error", active = true),  // 未读
            item("5", level = "warn", active = true, acked = true), // 已 ack
        )
        assertEquals(3, notifyUnreadCount(items))
    }

    @Test
    fun isUnreadRespectsAcked() {
        assertTrue(notifyIsUnread(item("x", level = "info", active = true)))
        assertFalse(notifyIsUnread(item("x", level = "info", active = false)))
        assertFalse(notifyIsUnread(item("x", level = "warn", active = true, acked = true)))
    }

    // ---------- 筛选 ----------
    @Test
    fun filterTypeMappingCoversSources() {
        assertEquals("disk", notifyFilterType(NotifyFilter.Disk))
        assertEquals("index", notifyFilterType(NotifyFilter.Index))
        assertEquals("backup", notifyFilterType(NotifyFilter.Backup))
        assertEquals("upload", notifyFilterType(NotifyFilter.Upload))
        assertNull(notifyFilterType(NotifyFilter.All))
        assertNull(notifyFilterType(NotifyFilter.Unread))
        assertEquals(6, notifyFilters.size)
    }

    @Test
    fun filteredByTypeAndUnread() {
        val items = listOf(
            item("d1", type = "disk", active = true),
            item("d2", type = "disk", active = false),
            item("i1", type = "index", level = "error", active = false),
            item("u1", type = "upload", active = true, acked = true),
        )
        assertEquals(listOf("d1", "d2"), notifyFiltered(items, NotifyFilter.Disk).map { it.id })
        assertEquals(listOf("i1"), notifyFiltered(items, NotifyFilter.Index).map { it.id })
        assertEquals(listOf("u1"), notifyFiltered(items, NotifyFilter.Upload).map { it.id })
        // 未读:只保留未 ack 且(活跃或 warn/error)
        assertEquals(listOf("d1", "i1"), notifyFiltered(items, NotifyFilter.Unread).map { it.id })
        assertEquals(4, notifyFiltered(items, NotifyFilter.All).size)
    }

    // ---------- link 映射 ----------
    @Test
    fun linkMappingKnownAndUnknown() {
        assertEquals(NotifyLinkTarget.Storage, notifyLinkTarget("/storage"))
        assertEquals(NotifyLinkTarget.Storage, notifyLinkTarget("/storage/"))
        assertEquals(NotifyLinkTarget.Storage, notifyLinkTarget("/storage?tab=backup"))
        assertEquals(NotifyLinkTarget.Settings, notifyLinkTarget("/settings"))
        assertEquals(NotifyLinkTarget.Devices, notifyLinkTarget("/devices"))
        assertEquals(NotifyLinkTarget.Search, notifyLinkTarget("/search?q=x"))
        assertEquals(NotifyLinkTarget.Browse, notifyLinkTarget("/browse"))
        assertEquals(NotifyLinkTarget.None, notifyLinkTarget(""))
        assertEquals(NotifyLinkTarget.None, notifyLinkTarget("/"))
        assertEquals(NotifyLinkTarget.None, notifyLinkTarget("/unknown"))
    }

    // ---------- 相对时间 ----------
    @Test
    fun relativeTimeBuckets() {
        val now = 1_000_000L
        assertEquals(NotifyRelUnit.Now, notifyRelative(now, now - 10).unit)
        assertEquals(NotifyRelUnit.Minutes, notifyRelative(now, now - 120).unit)
        assertEquals(2L, notifyRelative(now, now - 120).amount)
        assertEquals(NotifyRelUnit.Hours, notifyRelative(now, now - 2 * 3600).unit)
        assertEquals(2L, notifyRelative(now, now - 2 * 3600).amount)
        assertEquals(NotifyRelUnit.Days, notifyRelative(now, now - 3 * 86_400).unit)
        assertEquals(3L, notifyRelative(now, now - 3 * 86_400).amount)
        assertEquals(NotifyRelUnit.Old, notifyRelative(now, now - 8 * 86_400).unit)
        assertEquals(NotifyRelUnit.Old, notifyRelative(now, 0L).unit)
    }
}
