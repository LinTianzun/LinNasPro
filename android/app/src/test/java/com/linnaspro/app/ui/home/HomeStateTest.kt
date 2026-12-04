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

    /** 首页只展示本机一行:另一台设备只计数,不逐行列出。 */
    private fun device(
        id: String,
        name: String,
        ranAt: Long,
        uploaded: Int = 0,
        failed: Int = 0,
        result: String = "",
    ) = com.linnaspro.app.BackupDevice(
        id = id,
        name = name,
        dir = "/lib1/手机相册",
        enabled = true,
        wifiOnly = false,
        result = result,
        uploaded = uploaded,
        skipped = 0,
        failed = failed,
        keys = 0,
        lastTs = ranAt,
        ranAt = ranAt,
    )

    @Test fun backupSummaryShowsOnlySelfAndCountsOtherDevices() {
        val devices = listOf(
            device("self-id", "Pixel 8", ranAt = 200, uploaded = 42),
            device("old-id", "旧手机", ranAt = 100, failed = 1),
        )
        val summary = backupSummaryOf(devices, selfId = "self-id", selfName = "Pixel 8")
        assertEquals("Pixel 8", summary.self?.deviceName)
        assertEquals(42, summary.self?.count)
        assertEquals(1, summary.others)
        assertEquals(2, summary.total)
        assertEquals(1, summary.okCount)
    }

    @Test fun backupSummaryMergesReinstalledDuplicates() {
        // 卸载重装后服务端会留下同名两条(X-Device-Id 变了):只取最新一条,也不再算「另有设备」。
        val devices = listOf(
            device("new-id", "Pixel 8", ranAt = 300, uploaded = 7),
            device("old-id", "Pixel 8", ranAt = 100, uploaded = 5),
        )
        val summary = backupSummaryOf(devices, selfId = "new-id", selfName = "Pixel 8")
        assertEquals(1, summary.total)
        assertEquals(0, summary.others)
        assertEquals(7, summary.self?.count)
    }

    @Test fun backupSummaryFallsBackToDeviceNameAndEmptyList() {
        // 拿不到本机 ID(如首启)时按备份设置里的本机命名匹配。
        val devices = listOf(device("some-id", "Pixel 8", ranAt = 300, uploaded = 3))
        val byName = backupSummaryOf(devices, selfId = "unknown-id", selfName = "Pixel 8")
        assertEquals(3, byName.self?.count)
        assertEquals(0, byName.others)

        val empty = backupSummaryOf(emptyList(), selfId = "x", selfName = "Pixel 8")
        assertEquals(null, empty.self)
        assertEquals(0, empty.total)
        assertEquals(0, empty.okCount)
    }

    @Test fun backupSummaryMergesSameIdRecordsKeepingLatest() {
        // 同 deviceId 出现多条(改名后旧记录残留等):只保留最近一次上报,不再多算一台。
        val devices = listOf(
            device("self-id", "Pixel 8", ranAt = 100, uploaded = 5),
            device("self-id", "Pixel 8 客厅版", ranAt = 300, uploaded = 9),
        )
        val summary = backupSummaryOf(devices, selfId = "self-id", selfName = "Pixel 8")
        assertEquals(1, summary.total)
        assertEquals(0, summary.others)
        assertEquals("Pixel 8 客厅版", summary.self?.deviceName)
        assertEquals(9, summary.self?.count)
    }

    @Test fun backupSummaryMergesSameNameDifferentIdsIntoOne() {
        // 同名不同 ID(卸载重装)合并成 1 台;本机是第三台时也不能被算进「另有设备」。
        val devices = listOf(
            device("self-id", "我的手机", ranAt = 50, uploaded = 1),
            device("old-id", "Pixel 8", ranAt = 100, uploaded = 5),
            device("new-id", "Pixel 8", ranAt = 300, uploaded = 8),
        )
        val summary = backupSummaryOf(devices, selfId = "self-id", selfName = "我的手机")
        assertEquals(2, summary.total)
        assertEquals(1, summary.others)
        assertEquals(1, summary.self?.count)
        assertEquals(2, summary.okCount)
    }

    @Test fun backupSummaryCountsTotalsAfterIdAndNameDedupe() {
        // 同 ID 去重(留最新)与同名合并不是同一件事:总数 / 正常数都要按合并后的设备算。
        val devices = listOf(
            device("self-id", "Pixel 8", ranAt = 100, uploaded = 3),
            device("dup-id", "旧手机", ranAt = 200, uploaded = 4),
            device("dup-id", "旧手机改名", ranAt = 400, failed = 2),
            device("other-id", "平板", ranAt = 300, uploaded = 2),
            device("other-id2", "平板", ranAt = 350, uploaded = 1),
        )
        val summary = backupSummaryOf(devices, selfId = "self-id", selfName = "Pixel 8")
        assertEquals(3, summary.total) // 本机 + 旧手机(最新一条) + 平板
        assertEquals(2, summary.others)
        assertEquals(2, summary.okCount) // 本机与平板正常;旧手机取到的最新一条是失败
    }
}
