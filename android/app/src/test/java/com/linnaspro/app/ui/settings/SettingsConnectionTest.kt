package com.linnaspro.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase B③-2:「连接与账号」二级页的状态与行内容约定。 */
class SettingsConnectionTest {

    @Test
    fun `initial state is disconnected guest`() {
        val s = SettingsConnectionState()
        assertEquals("未连接", s.serverTitle)
        assertEquals("", s.serverSubtitle)
        assertEquals("", s.tokenLabel)
        assertEquals("未登录(口令访问)", s.loginUserLabel)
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
            listOf("扫描局域网", "手动输入地址", "改访问口令", "生物识别", "系统信息"),
            SETTINGS_CONNECTION_ROWS,
        )
        assertTrue(SETTINGS_CONNECTION_ROWS.indexOf("生物识别") < SETTINGS_CONNECTION_ROWS.indexOf("系统信息"))
    }
}
