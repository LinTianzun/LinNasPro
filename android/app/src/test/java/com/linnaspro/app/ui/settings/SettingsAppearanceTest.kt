package com.linnaspro.app.ui.settings

import com.linnaspro.app.R

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase B③-4:「传输与外观」页的限速文案/校验与配色网格切分。 */
class SettingsAppearanceTest {

    @Test
    fun `hint follows switch state`() {
        assertEquals(R.string.settings_upload_limit_hint_off, uploadLimitHintRes(false))
        assertEquals(R.string.settings_upload_limit_hint_on, uploadLimitHintRes(true))
    }

    @Test
    fun `limit parse accepts 1 to 1048576`() {
        assertEquals(1L, parseUploadLimitKbps("1"))
        assertEquals(1024L, parseUploadLimitKbps("1024"))
        assertEquals(512L, parseUploadLimitKbps(" 512 "))
        assertEquals(1_048_576L, parseUploadLimitKbps("1048576"))
    }

    @Test
    fun `limit parse rejects out of range and garbage`() {
        assertNull(parseUploadLimitKbps("0"))
        assertNull(parseUploadLimitKbps("-5"))
        assertNull(parseUploadLimitKbps("1048577"))
        assertNull(parseUploadLimitKbps("abc"))
        assertNull(parseUploadLimitKbps(""))
    }

    @Test
    fun `theme grid splits into rows of five`() {
        assertEquals(5, THEME_GRID_COLUMNS)
        val rows = themeGridRows(10)
        assertEquals(2, rows.size)
        assertEquals(0..4, rows[0])
        assertEquals(5..9, rows[1])
        assertEquals(listOf(0..2), themeGridRows(3))
        assertTrue(themeGridRows(0).isEmpty())
    }

    @Test
    fun `appearance state defaults match saved defaults`() {
        val s = SettingsAppearanceState()
        assertEquals(false, s.limitOn)
        assertEquals("1024", s.limitText)
        assertEquals(0, s.themeIndex)
    }

    @Test
    fun `language tag normalizes to supported candidates`() {
        assertEquals("zh-CN", normalizeLanguageTag("zh-CN"))
        assertEquals("zh-CN", normalizeLanguageTag("zh-Hans-CN"))
        assertEquals("en", normalizeLanguageTag("en-US"))
        assertEquals("", normalizeLanguageTag("fr-FR"))
        assertEquals("", normalizeLanguageTag(""))
    }

    @Test
    fun `language label maps every candidate`() {
        assertEquals(R.string.lang_system, languageLabelRes(""))
        assertEquals(R.string.lang_zh, languageLabelRes("zh-CN"))
        assertEquals(R.string.lang_en, languageLabelRes("en"))
        assertEquals(R.string.lang_system, languageLabelRes("fr"))
        assertEquals(listOf("", "zh-CN", "en"), LANGUAGE_TAGS)
    }
}
