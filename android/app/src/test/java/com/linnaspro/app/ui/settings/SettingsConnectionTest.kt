package com.linnaspro.app.ui.settings

import com.linnaspro.app.R

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase B③-2:「连接与账号」二级页的状态与行内容约定。 */
class SettingsConnectionTest {

    @Test
    fun `initial state is disconnected guest`() {
        val s = SettingsConnectionState()
        assertEquals("", s.serverTitle)
        assertEquals("", s.serverSubtitle)
        assertEquals("", s.tokenLabel)
        assertEquals("", s.loginUserLabel)
        assertFalse(s.loggedIn)
        assertFalse(s.bioEnabled)
    }

    @Test
    fun `snapshot reflects server subtitle and token`() {
        val s = SettingsConnectionState()
        s.serverTitle = "书房 NAS"
        s.serverSubtitle = "192.168.1.9:52780"
        s.tokenLabel = "口令已保存"
        s.loginUserLabel = "lin · admin"
        s.loggedIn = true
        assertEquals(
            listOf("书房 NAS", "192.168.1.9:52780", "口令已保存", "lin · admin", "logged"),
            s.snapshot(),
        )
    }

    @Test
    fun `guest snapshot marks guest`() {
        val s = SettingsConnectionState()
        s.serverTitle = "未连接"
        assertEquals("guest", s.snapshot().last())
    }

    @Test
    fun `row list keeps original xml order`() {
        assertEquals(
            listOf(
                R.string.settings_scan_lan,
                R.string.settings_manual_address,
                R.string.settings_change_token,
                R.string.settings_biometric,
                R.string.settings_sysinfo,
            ),
            SETTINGS_CONNECTION_ROWS,
        )
        assertTrue(
            SETTINGS_CONNECTION_ROWS.indexOf(R.string.settings_biometric) <
                SETTINGS_CONNECTION_ROWS.indexOf(R.string.settings_sysinfo),
        )
    }
}
