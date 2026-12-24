package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AuditCsvTest {

    @Test
    fun escapesCommasQuotesAndNewlines() {
        assertEquals("plain", csvCell("plain"))
        assertEquals("\"a,b\"", csvCell("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", csvCell("say \"hi\""))
        assertEquals("line1 line2", csvCell("line1\nline2"))
        assertEquals("a b", csvCell("a\r\nb"))
    }

    @Test
    fun buildsHeaderAndRowsWithCrlf() {
        val csv = auditCsv(
            headers = listOf("Time", "User"),
            rows = listOf(listOf("2026-12-23", "alice,admin"), listOf("2026-12-24", "bob")),
        )
        assertEquals("Time,User\r\n2026-12-23,\"alice,admin\"\r\n2026-12-24,bob", csv)
    }

    @Test
    fun mapsEntriesWithBlankFallbacks() {
        val entries = listOf(
            AuditEntry(time = 1700000000, user = "", ip = "", action = "login", method = "POST", path = "/api/login", target = "", status = 200),
            AuditEntry(time = 0, user = "admin", ip = "10.0.0.2", action = "delete", method = "", path = "", target = "/lib1/a.txt", status = 403),
        )
        val rows = auditCsvRows(entries, dateFormat = { "T$it" }, blank = "—")
        assertEquals(listOf("T1700000000", "—", "—", "login", "POST /api/login", "—", "200"), rows[0])
        assertEquals(listOf("—", "admin", "10.0.0.2", "delete", "—", "/lib1/a.txt", "403"), rows[1])
    }
}