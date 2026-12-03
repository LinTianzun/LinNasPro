package com.linnaspro.app.ui.home

import com.linnaspro.app.data.Overview
import com.linnaspro.app.data.OverviewLib
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStateTest {

    private fun overview(
        totalMB: Double = 7000.0,
        freeMB: Double = 2000.0,
        libs: List<OverviewLib> = emptyList(),
    ) = Overview(
        version = "1.18.8",
        libs = libs,
        freeMB = freeMB,
        totalMB = totalMB,
        files = 132406,
        indexFiles = 132406,
        trash = 3,
        shares = 2,
        devices = 2,
        unreadAlerts = 1,
    )

    @Test fun greetingBuckets() {
        assertEquals(Greeting.Night, greetingFor(0))
        assertEquals(Greeting.Morning, greetingFor(5))
        assertEquals(Greeting.Morning, greetingFor(10))
        assertEquals(Greeting.Afternoon, greetingFor(11))
        assertEquals(Greeting.Evening, greetingFor(18))
        assertEquals(Greeting.Night, greetingFor(23))
    }

    @Test fun usedPercentAndWarn() {
        val s = homeStateOf(overview(totalMB = 1000.0, freeMB = 900.0), 20, 0, 0, 0)
        assertEquals(10, s.usedPercent)
        assertFalse(s.warn)
        assertFalse(s.critical)

        val warn = homeStateOf(overview(totalMB = 1000.0, freeMB = 100.0), 20, 0, 0, 0)
        assertEquals(90, warn.usedPercent)
        assertTrue(warn.warn)
        assertFalse(warn.critical)

        // 阈值是「可用空间」百分比(服务端口径):剩 2% 才进危险区
        val crit = homeStateOf(overview(totalMB = 1000.0, freeMB = 20.0), 20, 0, 0, 0)
        assertEquals(98, crit.usedPercent)
        assertTrue(crit.critical)
    }

    @Test fun zeroTotalDoesNotCrash() {
        val s = homeStateOf(overview(totalMB = 0.0, freeMB = 0.0), 9, 0, 0, 0)
        assertEquals(0, s.usedPercent)
        assertFalse(s.warn)
    }

    @Test fun libsAndFlags() {
        val s = homeStateOf(
            overview(libs = listOf(OverviewLib(id = 1, name = "H盘", freeMB = 50.0, totalMB = 100.0, readOnly = true))),
            20, 0, 0, 0,
        )
        assertEquals(1, s.libs.size)
        assertEquals(50, s.libs[0].usedPercent)
        assertTrue(s.libs[0].readOnly)
        assertTrue(s.hasTrash)
        assertEquals(1, s.unreadAlerts)
    }

    @Test fun scanLineOnlyWhenScanningAndValid() {
        assertEquals("scan:68", homeStateOf(overview().copy(indexScanning = true), 8, 0, 0, 0, scanPercent = 68).scanLine)
        assertEquals("", homeStateOf(overview(), 8, 0, 0, 0, scanPercent = -1).scanLine)
    }

    @Test fun watchPercent() {
        val rows = watchRowsOf(listOf(Triple("/lib0/a.mkv", 21.0, 50.0), Triple("/lib0/b.mkv", 0.0, 0.0), Triple("", 1.0, 2.0)))
        assertEquals(2, rows.size)
        assertEquals(42, rows[0].progressPercent)
        assertEquals(0, rows[1].progressPercent)
    }

    @Test fun recentRowsTakeThreeAndClassify() {
        val refs = listOf(
            com.linnaspro.app.FavoritesStore.Ref("/lib0/a.mkv", "a.mkv"),
            com.linnaspro.app.FavoritesStore.Ref("/lib0/p.jpg", "p.jpg"),
            com.linnaspro.app.FavoritesStore.Ref("/lib0/音乐", "音乐", isDir = true),
            com.linnaspro.app.FavoritesStore.Ref("/lib0/d.pdf", "d.pdf"),
        )
        val rows = homeRecentRowsFrom(refs)
        assertEquals(3, rows.size)
        assertEquals("video", rows[0].kind)
        assertEquals("MKV", rows[0].sub)
        assertEquals("image", rows[1].kind)
        assertEquals("folder", rows[2].kind)
        assertEquals("", rows[2].sub)
    }

    @Test fun backupRows() {
        val rows = backupRowsOf(listOf("Pixel 8" to "ok", "旧手机" to "fail"))
        assertTrue(rows[0].ok)
        assertTrue(rows[1].hasFailure)
    }
}
