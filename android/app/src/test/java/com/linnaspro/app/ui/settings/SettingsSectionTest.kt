package com.linnaspro.app.ui.settings

import com.linnaspro.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置页分区枚举:旧 key 兼容、管理员可见性、首页分类映射。 */
class SettingsSectionTest {

    @Test
    fun `legacy section keys keep working`() {
        assertEquals(SettingsSection.APPEARANCE, SettingsSection.fromKey("appearance"))
        assertEquals(SettingsSection.TRANSFER, SettingsSection.fromKey("transfer"))
        assertEquals(SettingsSection.SECURITY, SettingsSection.fromKey("security"))
        assertEquals(SettingsSection.CONNECT, SettingsSection.fromKey("connect"))
    }

    @Test
    fun `unknown or empty key falls back to appearance`() {
        assertEquals(SettingsSection.APPEARANCE, SettingsSection.fromKey(null))
        assertEquals(SettingsSection.APPEARANCE, SettingsSection.fromKey(""))
        assertEquals(SettingsSection.APPEARANCE, SettingsSection.fromKey("nope"))
    }

    @Test
    fun `admin section hidden for non admin users`() {
        val all = SettingsSection.values().toList()
        assertEquals(8, all.size)
        assertEquals(all, SettingsSection.forUser(true))
        val normal = SettingsSection.forUser(false)
        assertEquals(7, normal.size)
        assertFalse(normal.contains(SettingsSection.ADMIN))
        assertTrue(normal.contains(SettingsSection.HOME))
        assertTrue(normal.contains(SettingsSection.ABOUT))
    }

    @Test
    fun `home category pages map to sections`() {
        assertEquals(SettingsSection.CONNECT, SettingsSection.fromCategoryPage(1))
        assertEquals(SettingsSection.CONTENT, SettingsSection.fromCategoryPage(2))
        assertEquals(SettingsSection.ADMIN, SettingsSection.fromCategoryPage(3))
        assertEquals(SettingsSection.APPEARANCE, SettingsSection.fromCategoryPage(4))
        assertEquals(SettingsSection.APPEARANCE, SettingsSection.fromCategoryPage(0))
        assertEquals(SettingsSection.APPEARANCE, SettingsSection.fromCategoryPage(99))
    }

    @Test
    fun `every section has a label resource`() {
        SettingsSection.values().forEach { section ->
            assertTrue(section.key.isNotBlank())
            assertTrue(section.titleRes != 0)
        }
        assertEquals(R.string.settings_nav_home, SettingsSection.HOME.titleRes)
        assertEquals(R.string.settings_about, SettingsSection.ABOUT.titleRes)
    }
}
