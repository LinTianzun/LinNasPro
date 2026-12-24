package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 操作日志筛选纯逻辑:状态 / 时间范围 / 关键词 / 排序。 */
class AuditFilterTest {

    private fun entry(
        time: Long,
        user: String = "alice",
        ip: String = "192.168.1.20",
        action: String = "查看目录",
        method: String = "GET",
        path: String = "/api/ls",
        target: String = "/docs",
        status: Int = 200,
    ) = AuditEntry(time, user, ip, action, method, path, target, status)

    private val now = 1_800_000_000L
    private val todayStart = 1_799_971_200L

    @Test
    fun statusFiltersSeparateFailuresLoginsFilesAndAdmin() {
        val fail = entry(now, status = 500)
        val login = entry(now, action = "login", path = "/api/auth/login")
        val upload = entry(now, path = "/api/upload/init")
        val admin = entry(now, path = "/api/settings/update")
        val list = listOf(fail, login, upload, admin)

        assertEquals(listOf(fail), auditFiltered(list, AuditFilterState(status = AuditStatusFilter.Fail), now, todayStart, "登录"))
        assertEquals(listOf(login), auditFiltered(list, AuditFilterState(status = AuditStatusFilter.Login), now, todayStart, "登录"))
        assertEquals(listOf(upload), auditFiltered(list, AuditFilterState(status = AuditStatusFilter.File), now, todayStart, "登录"))
        assertEquals(listOf(admin), auditFiltered(list, AuditFilterState(status = AuditStatusFilter.Admin), now, todayStart, "登录"))
    }

    @Test
    fun timeRangeKeepsTodayAndLastWeek() {
        val old = entry(now - 30L * 24 * 3600)
        val weekAgo = entry(now - 3L * 24 * 3600)
        val today = entry(todayStart + 10)
        val list = listOf(old, weekAgo, today)

        assertEquals(
            setOf(weekAgo, today),
            auditFiltered(list, AuditFilterState(time = AuditTimeRange.Week), now, todayStart, "登录").toSet(),
        )
        assertEquals(
            listOf(today),
            auditFiltered(list, AuditFilterState(time = AuditTimeRange.Today), now, todayStart, "登录"),
        )
    }

    @Test
    fun querySearchesAcrossFieldsCaseInsensitively() {
        val a = entry(now, user = "Bob", ip = "10.0.0.8", action = "Delete", path = "/api/trash/purge")
        val b = entry(now, user = "alice", path = "/api/ls")
        val list = listOf(a, b)

        assertEquals(
            listOf(a),
            auditFiltered(list, AuditFilterState(query = "  bob "), now, todayStart, "登录"),
        )
        assertEquals(
            listOf(a),
            auditFiltered(list, AuditFilterState(query = "10.0.0.8"), now, todayStart, "登录"),
        )
        assertEquals(
            listOf(a),
            auditFiltered(list, AuditFilterState(query = "purge"), now, todayStart, "登录"),
        )
        assertFalse(auditMatches(b, AuditFilterState(query = "bob"), now, todayStart, "登录"))
    }

    @Test
    fun sortOrdersByTimeLatestFirstOrEarliestFirst() {
        val a = entry(now - 30)
        val b = entry(now)
        val c = entry(now - 10)
        val list = listOf(a, b, c)

        assertEquals(listOf(b, c, a), auditFiltered(list, AuditFilterState(sort = AuditSort.Latest), now, todayStart, "登录"))
        assertEquals(listOf(a, c, b), auditFiltered(list, AuditFilterState(sort = AuditSort.Earliest), now, todayStart, "登录"))
    }

    @Test
    fun todayStartUsesLocalMidnight() {
        val zone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
        // 2026-12-23 10:30:00 +08:00
        val nowMs = 1_797_993_000_000L
        val start = auditTodayStartSec(nowMs, zone)
        // 2026-12-23 00:00:00 +08:00
        assertEquals(1_797_955_200L, start)
        assertTrue(auditMatches(entry(start), AuditFilterState(time = AuditTimeRange.Today), nowMs / 1000, start, "登录"))
        assertFalse(auditMatches(entry(start - 1), AuditFilterState(time = AuditTimeRange.Today), nowMs / 1000, start, "登录"))
    }
}