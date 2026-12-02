package com.linnaspro.app.ui.settings

import com.linnaspro.app.R

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase B③-3:「内容与服务」「管理与维护」两个二级页的行约定与角色过滤。 */
class SettingsContentTest {

    @Test
    fun `content state starts without badge`() {
        val s = SettingsContentState()
        assertEquals("", s.spaceBadge)
        s.spaceBadge = "3"
        assertEquals("3", s.spaceBadge)
    }

    @Test
    fun `badge label follows unread rules`() {
        assertEquals("", contentBadgeLabel(0))
        assertEquals("", contentBadgeLabel(-1))
        assertEquals("1", contentBadgeLabel(1))
        assertEquals("99", contentBadgeLabel(99))
        assertEquals("99+", contentBadgeLabel(100))
    }

    @Test
    fun `admin rows hide admin-only entries for normal users`() {
        assertFalse(adminRowsFor(false).contains(R.string.settings_audit))
        assertFalse(adminRowsFor(false).contains(R.string.settings_users))
        assertFalse(adminRowsFor(false).contains(R.string.settings_maintenance))
        assertFalse(adminRowsFor(false).contains(R.string.settings_libraries))
        assertTrue(adminRowsFor(false).contains(R.string.settings_sessions))
        assertEquals(3, adminRowsFor(false).size)
        assertEquals(7, adminRowsFor(true).size)
        assertEquals(SETTINGS_ADMIN_ROWS_ALL, adminRowsFor(true))
    }

    @Test
    fun `rows keep migrated xml order`() {
        assertEquals(
            listOf(
                R.string.settings_devices,
                R.string.settings_vault,
                R.string.settings_collections,
                R.string.settings_space,
                R.string.settings_recycle,
                R.string.settings_shares,
            ),
            SETTINGS_CONTENT_ROWS,
        )
        assertEquals(R.string.settings_audit, SETTINGS_ADMIN_ROWS_ALL.first())
        assertEquals(R.string.settings_version_check, SETTINGS_ADMIN_ROWS_ALL.last())
    }
}
