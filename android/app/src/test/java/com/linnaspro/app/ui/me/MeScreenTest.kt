package com.linnaspro.app.ui.me

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「我的」静态结构的纯数据单测:分组、权限过滤、置灰项。 */
class MeScreenTest {

    @Test
    fun adminSeesAccountAndSecurityGroups() {
        // 1.9.48 起移除「系统」分组(用户管理已在安全中心),管理员得 7 组。
        val groups = buildGroups(isAdmin = true)
        assertEquals(7, groups.size)
        val items = groups.flatMap { it.rows }.map { it.item }
        assertTrue(items.contains(MeItem.Security))
        assertTrue(items.contains(MeItem.LibraryAdmin))
        assertTrue(items.contains(MeItem.Profile))
    }

    @Test
    fun removedForNonAdmin() {
        val items = buildGroups(isAdmin = false).flatMap { it.rows }.map { it.item }
        assertFalse(items.contains(MeItem.LibraryAdmin))
        assertTrue(items.contains(MeItem.Security))
        // 其余入口不受影响,不能因为权限过滤而丢功能
        assertTrue(items.contains(MeItem.Vault))
        assertTrue(items.contains(MeItem.Backup))
        assertTrue(items.contains(MeItem.Appearance))
        // 个人中心对所有登录角色开放,不受 adminOnly 过滤影响
        assertTrue(items.contains(MeItem.Profile))
    }

    @Test
    fun noGreyedPlaceholdersAndDeadTasksEntryRemoved() {
        // P2-2：新设备提醒复用告警中心、帮助改为静态帮助页；后台任务入口暂未实现，从列表移除。
        val rows = buildGroups(isAdmin = true).flatMap { it.rows }
        val disabled = rows.filter { !it.enabled }.map { it.item }.toSet()
        assertTrue("不应再保留置灰占位入口: $disabled", disabled.isEmpty())
        val items = rows.map { it.item }
        assertTrue(items.contains(MeItem.NewDeviceAlert))
        assertTrue(items.contains(MeItem.Help))
        assertTrue(items.contains(MeItem.Feedback))
        assertFalse("未实现的后台任务入口不应出现在成品列表中", items.contains(MeItem.Tasks))
    }

    @Test
    fun everyGroupHasRows() {
        assertTrue(buildGroups(isAdmin = true).all { it.rows.isNotEmpty() })
    }
}
