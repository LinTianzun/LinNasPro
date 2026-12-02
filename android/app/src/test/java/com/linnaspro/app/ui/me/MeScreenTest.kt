package com.linnaspro.app.ui.me

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「我的」静态结构的纯数据单测:分组、权限过滤、置灰项。 */
class MeScreenTest {

    @Test
    fun adminSeesAllEightGroups() {
        val groups = buildGroups(isAdmin = true)
        assertEquals(8, groups.size)
        val items = groups.flatMap { it.rows }.map { it.item }
        assertTrue(items.contains(MeItem.Users))
        assertTrue(items.contains(MeItem.LibraryAdmin))
    }

    @Test
    fun removedForNonAdmin() {
        val items = buildGroups(isAdmin = false).flatMap { it.rows }.map { it.item }
        assertFalse(items.contains(MeItem.Users))
        assertFalse(items.contains(MeItem.LibraryAdmin))
        // 其余入口不受影响,不能因为权限过滤而丢功能
        assertTrue(items.contains(MeItem.Vault))
        assertTrue(items.contains(MeItem.Backup))
        assertTrue(items.contains(MeItem.Theme))
    }

    @Test
    fun placeholdersAreGreyedOutNotRemoved() {
        val rows = buildGroups(isAdmin = true).flatMap { it.rows }
        val disabled = rows.filter { !it.enabled }.map { it.item }.toSet()
        assertEquals(setOf(MeItem.Tasks, MeItem.Biometric, MeItem.NewDeviceAlert, MeItem.DarkMode, MeItem.Help), disabled)
        // 置灰项仍在列表里(只显示「即将到来」),功能入口不消失
        assertTrue(rows.any { it.item == MeItem.Tasks })
    }

    @Test
    fun everyGroupHasRows() {
        assertTrue(buildGroups(isAdmin = true).all { it.rows.isNotEmpty() })
    }
}
