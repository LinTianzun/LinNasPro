package com.linnaspro.app.ui.settings

import com.linnaspro.app.R
import com.linnaspro.app.ui.settings.SettingsLogic.PasswordProblem
import com.linnaspro.app.ui.settings.SettingsLogic.TokenProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 旧 `SettingsTabController` 中可单测的规则:密码/口令校验、限速、语言映射、系统信息分组。 */
class SettingsLogicTest {

    @Test
    fun `password rule needs old password and four chars`() {
        assertEquals(PasswordProblem.OLD_OR_SHORT, SettingsLogic.passwordProblem("", "1234", "1234"))
        assertEquals(PasswordProblem.OLD_OR_SHORT, SettingsLogic.passwordProblem("  ", "1234", "1234"))
        assertEquals(PasswordProblem.OLD_OR_SHORT, SettingsLogic.passwordProblem("old", "123", "123"))
        assertEquals(PasswordProblem.MISMATCH, SettingsLogic.passwordProblem("old", "1234", "12345"))
        assertEquals(PasswordProblem.NONE, SettingsLogic.passwordProblem("old", "1234", "1234"))
    }

    @Test
    fun `token validation distinguishes clear from invalid`() {
        assertEquals(TokenProblem.CLEAR, SettingsLogic.tokenProblem("", ""))
        assertEquals(TokenProblem.TOO_SHORT, SettingsLogic.tokenProblem("abc", "abc"))
        assertEquals(TokenProblem.MISMATCH, SettingsLogic.tokenProblem("abcd", "abce"))
        assertEquals(TokenProblem.OK, SettingsLogic.tokenProblem("abcd", "abcd"))
        assertEquals(4, SettingsLogic.MIN_TOKEN_LEN)
    }

    @Test
    fun `limit parse accepts only one to ten-four-eight-five-seven-six`() {
        assertEquals(1L, SettingsLogic.parseLimitKbps("1"))
        assertEquals(512L, SettingsLogic.parseLimitKbps(" 512 "))
        assertEquals(1_048_576L, SettingsLogic.parseLimitKbps("1048576"))
        assertNull(SettingsLogic.parseLimitKbps("0"))
        assertNull(SettingsLogic.parseLimitKbps("-5"))
        assertNull(SettingsLogic.parseLimitKbps("1048577"))
        assertNull(SettingsLogic.parseLimitKbps("abc"))
        assertEquals(1_048_576L, SettingsLogic.UPLOAD_LIMIT_MAX_KBPS)
    }

    @Test
    fun `limit toggle backfills default when text is invalid`() {
        assertEquals("1024", SettingsLogic.limitTextOnToggle(true, ""))
        assertEquals("1024", SettingsLogic.limitTextOnToggle(true, "0"))
        assertEquals("1024", SettingsLogic.limitTextOnToggle(true, "abc"))
        assertEquals("2048", SettingsLogic.limitTextOnToggle(true, "2048"))
        assertEquals("abc", SettingsLogic.limitTextOnToggle(false, "abc"))
        assertEquals("1024", SettingsLogic.UPLOAD_LIMIT_DEFAULT_KBPS.toString())
    }

    @Test
    fun `hint follows switch state`() {
        assertEquals(R.string.settings_upload_limit_hint_off, SettingsLogic.uploadLimitHintRes(false))
        assertEquals(R.string.settings_upload_limit_hint_on, SettingsLogic.uploadLimitHintRes(true))
    }

    @Test
    fun `language keys map to locale tags and back`() {
        assertEquals(listOf("", "zh-CN", "en"), SettingsLogic.LANGUAGE_KEYS)
        assertEquals("", SettingsLogic.localeTagFor(""))
        assertEquals("zh-CN", SettingsLogic.localeTagFor("zh-CN"))
        assertEquals("en", SettingsLogic.localeTagFor("en"))
        assertEquals("", SettingsLogic.localeTagFor("fr"))
        assertEquals("zh-CN", SettingsLogic.languageKeyFor("zh-Hans-CN"))
        assertEquals("zh-CN", SettingsLogic.languageKeyFor("zh-CN"))
        assertEquals("en", SettingsLogic.languageKeyFor("en-US"))
        assertEquals("", SettingsLogic.languageKeyFor("fr-FR"))
        assertEquals("", SettingsLogic.languageKeyFor(""))
    }

    @Test
    fun `sysinfo groups follow legacy sections and skip index when absent`() {
        val groups = SettingsLogic.sysInfoGroups(SettingsLogic.SysInfoValues())
        assertEquals(4, groups.size)
        assertEquals(R.string.settings_sysinfo_app, groups[0].titleRes)
        assertEquals(R.string.settings_sysinfo_device, groups[1].titleRes)
        assertEquals(R.string.settings_sysinfo_network, groups[2].titleRes)
        assertEquals(R.string.settings_sysinfo_storage, groups[3].titleRes)
        assertTrue(groups.none { it.titleRes == R.string.settings_sysinfo_index })
        assertEquals(3, groups[0].rows.size)
        assertEquals(2, groups[1].rows.size)

        val withIndex = SettingsLogic.sysInfoGroups(
            SettingsLogic.SysInfoValues(indexScanning = false, videoCount = 3, imageCount = 4, audioCount = 5),
        )
        assertEquals(5, withIndex.size)
        assertEquals(R.string.settings_sysinfo_index, withIndex[4].titleRes)
        assertEquals(R.string.settings_sysinfo_no, withIndex[4].rows[0].valueRes)
        assertEquals(listOf<Any>(3, 4, 5), withIndex[4].rows[1].args)
    }
}
