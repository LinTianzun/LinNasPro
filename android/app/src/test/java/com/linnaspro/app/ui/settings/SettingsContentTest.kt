package com.linnaspro.app.ui.settings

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
        assertFalse(adminRowsFor(false).contains("操作日志"))
        assertFalse(adminRowsFor(false).contains("用户管理"))
        assertFalse(adminRowsFor(false).contains("维护与索引"))
        assertFalse(adminRowsFor(false).contains("存储库管理"))
        assertTrue(adminRowsFor(false).contains("会话管理"))
        assertEquals(3, adminRowsFor(false).size)
        assertEquals(7, adminRowsFor(true).size)
        assertEquals(SETTINGS_ADMIN_ROWS_ALL, adminRowsFor(true))
    }

    @Test
    fun `rows keep migrated xml order`() {
        assertEquals(
            listOf("设备管理", "保险箱", "合集", "对话空间", "回收站", "分享管理"),
            SETTINGS_CONTENT_ROWS,
        )
        assertEquals("操作日志", SETTINGS_ADMIN_ROWS_ALL.first())
        assertEquals("版本检查 / 更新", SETTINGS_ADMIN_ROWS_ALL.last())
    }
}
