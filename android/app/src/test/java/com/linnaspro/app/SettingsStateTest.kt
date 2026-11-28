package com.linnaspro.app

import com.linnaspro.app.domain.SettingsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置 Tab 纯状态单测(Phase A2d):文案、可见性判定、口令校验,口径与旧 bindSettings/doSaveToken 一致。 */
class SettingsStateTest {

    @Test
    fun `角色标签映射`() {
        assertEquals("管理员", SettingsState.roleLabel("admin"))
        assertEquals("用户", SettingsState.roleLabel("user"))
        assertEquals("只读", SettingsState.roleLabel("viewer"))
        assertEquals("未登录", SettingsState.roleLabel(""))
        assertEquals("未登录", SettingsState.roleLabel("other"))
    }

    @Test
    fun `管理员判定_口令模式恒为管理员`() {
        assertTrue(SettingsState.canAdmin(multiUser = false, role = ""))
        assertTrue(SettingsState.canAdmin(multiUser = false, role = "viewer"))
    }

    @Test
    fun `管理员判定_多用户模式仅admin`() {
        assertTrue(SettingsState.canAdmin(multiUser = true, role = "admin"))
        assertFalse(SettingsState.canAdmin(multiUser = true, role = "user"))
        assertFalse(SettingsState.canAdmin(multiUser = true, role = "viewer"))
        assertFalse(SettingsState.canAdmin(multiUser = true, role = ""))
    }

    @Test
    fun `服务器标题优先自定义名_副标题显示地址`() {
        assertEquals("客厅 NAS", SettingsState.serverTitle(" 客厅 NAS ", "192.168.1.5:52700"))
        assertEquals("192.168.1.5:52700", SettingsState.serverSubtitle(" 客厅 NAS ", "192.168.1.5:52700"))
    }

    @Test
    fun `无自定义名时标题为地址且副标题隐藏`() {
        assertEquals("192.168.1.5:52700", SettingsState.serverTitle("", "192.168.1.5:52700"))
        assertEquals("", SettingsState.serverSubtitle("", "192.168.1.5:52700"))
    }

    @Test
    fun `未连接时标题兜底`() {
        assertEquals("未连接", SettingsState.serverTitle("", ""))
        assertEquals("", SettingsState.serverSubtitle("", ""))
    }

    @Test
    fun `口令与版本标签`() {
        assertEquals("无口令", SettingsState.tokenLabel(""))
        assertEquals("无口令", SettingsState.tokenLabel("   "))
        assertEquals("口令已设置", SettingsState.tokenLabel("abcd"))
        assertEquals("", SettingsState.serverVersionLabel(""))
        assertEquals("服务端 v1.8.6", SettingsState.serverVersionLabel("1.8.6"))
        assertEquals("LinNasPro App v1.8.16", SettingsState.appVersionLabel("1.8.16"))
        assertEquals("LinNasPro App v", SettingsState.appVersionLabel(null))
    }

    @Test
    fun `登录态文案`() {
        assertEquals("已登录:小明(管理员)", SettingsState.loginUserLabel(true, "小明", "admin"))
        assertEquals("已登录:小红(只读)", SettingsState.loginUserLabel(true, "小红", "viewer"))
        assertEquals("未登录(口令访问)", SettingsState.loginUserLabel(false, "", ""))
        // 登录标记优先:即使账号为空也按已登录渲染(与旧实现一致)
        assertEquals("已登录:(未登录)", SettingsState.loginUserLabel(true, "", ""))
    }

    @Test
    fun `口令校验_两项留空可清空`() {
        val r = SettingsState.validateToken("", "")
        assertTrue(r is SettingsState.TokenCheck.Ok)
        assertTrue((r as SettingsState.TokenCheck.Ok).clear)
    }

    @Test
    fun `口令校验_长度不足`() {
        val r = SettingsState.validateToken("abc", "abc")
        assertTrue(r is SettingsState.TokenCheck.Error)
        assertEquals("口令至少 4 位", (r as SettingsState.TokenCheck.Error).message)
    }

    @Test
    fun `口令校验_两次不一致`() {
        val r = SettingsState.validateToken("abcd", "abce")
        assertTrue(r is SettingsState.TokenCheck.Error)
        assertEquals("两次输入不一致", (r as SettingsState.TokenCheck.Error).message)
    }

    @Test
    fun `口令校验_合法口令`() {
        val r = SettingsState.validateToken("abcd", "abcd")
        assertTrue(r is SettingsState.TokenCheck.Ok)
        assertFalse((r as SettingsState.TokenCheck.Ok).clear)
    }

    @Test
    fun `口令校验_确认框有值但首项空仍判长度不足`() {
        val r = SettingsState.validateToken("", "abcd")
        assertTrue(r is SettingsState.TokenCheck.Error)
        assertEquals("口令至少 4 位", (r as SettingsState.TokenCheck.Error).message)
    }

    @Test
    fun `view 聚合口径与单项一致`() {
        val v = SettingsState.view(
            serverName = "客厅 NAS", host = "192.168.1.5:52700", token = "abcd",
            serverVersion = "1.8.6", appVersion = "1.8.16", sessionUser = "小明",
            role = "admin", multiUser = true,
        )
        assertEquals("客厅 NAS", v.serverTitle)
        assertEquals("192.168.1.5:52700", v.serverSubtitle)
        assertEquals("口令已设置", v.tokenLabel)
        assertEquals("服务端 v1.8.6", v.serverVersionLabel)
        assertEquals("LinNasPro App v1.8.16", v.appVersionLabel)
        assertTrue(v.loggedIn)
        assertEquals("已登录:小明(管理员)", v.loginUserLabel)
        assertTrue(v.canAdmin)
    }

    @Test
    fun `view_未登录只读用户不可见管理入口`() {
        val v = SettingsState.view(
            serverName = "", host = "", token = "", serverVersion = "", appVersion = null,
            sessionUser = "", role = "viewer", multiUser = true,
        )
        assertEquals("未连接", v.serverTitle)
        assertEquals("无口令", v.tokenLabel)
        assertEquals("未登录(口令访问)", v.loginUserLabel)
        assertFalse(v.loggedIn)
        assertFalse(v.canAdmin)
    }
}
