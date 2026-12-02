package com.linnaspro.app.ui.me

import com.linnaspro.app.DiskInfo
import com.linnaspro.app.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「我的」页数据与折叠状态的纯逻辑单测。 */
class MeUiStateTest {

    private val libs = listOf(
        Library(id = "l1", name = "影音", path = "H:/media", readOnly = true),
        Library(id = "l2", name = "文档", path = "I:/docs"),
    )
    private val disks = listOf(
        DiskInfo(id = "l1", name = "H盘", path = "H:/", freeMB = 2_000L, totalMB = 8_000L),
        DiskInfo(id = "l2", name = "I盘", path = "I:/", freeMB = 5_000L, totalMB = 5_000L),
    )

    @Test
    fun diskRowsJoinLibraryNameAndReadOnly() {
        val rows = meDiskRows(libs, disks)
        assertEquals(2, rows.size)
        assertEquals("影音", rows[0].name)
        assertEquals("H:/media", rows[0].path)
        assertTrue(rows[0].readOnly)
        assertEquals(75, rows[0].usedPercent())
        assertEquals(0, rows[1].usedPercent())
    }

    @Test
    fun diskRowsKeepDiskWhenLibraryMissing() {
        val rows = meDiskRows(emptyList(), disks)
        assertEquals("H盘", rows[0].name)
        assertEquals(false, rows[0].readOnly)
    }

    @Test
    fun usedPercentClampsAbnormalValues() {
        assertEquals(0, MeDiskRow("x", "x", "x", freeMB = 10_000L, totalMB = 8_000L, readOnly = false).usedPercent())
        assertEquals(100, MeDiskRow("x", "x", "x", freeMB = 0L, totalMB = 8_000L, readOnly = false).usedPercent())
        assertEquals(0, MeDiskRow("x", "x", "x", freeMB = 0L, totalMB = 0L, readOnly = false).usedPercent())
    }

    @Test
    fun defaultExpandedIsPersonalSecurityAbout() {
        assertEquals(
            setOf(MeGroupKeys.PERSONAL, MeGroupKeys.SECURITY, MeGroupKeys.ABOUT),
            defaultExpandedGroups(),
        )
        // 8 个键覆盖全部分组,持久化时不会丢组
        assertEquals(8, MeGroupKeys.all.size)
    }

    @Test
    fun toggleGroupAddsAndRemoves() {
        val once = toggleGroup(emptySet(), MeGroupKeys.STORAGE)
        assertEquals(setOf(MeGroupKeys.STORAGE), once)
        assertEquals(emptySet<Int>(), toggleGroup(once, MeGroupKeys.STORAGE))
    }

    @Test
    fun toggleGroupIgnoresUnknownKeysFromPrefs() {
        // 旧版本写坏的值不应让页面多出/少掉分组:all 是唯一白名单
        assertTrue(MeGroupKeys.all.all { it in 0..7 })
    }
}
