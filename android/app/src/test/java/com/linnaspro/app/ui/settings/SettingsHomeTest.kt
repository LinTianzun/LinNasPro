package com.linnaspro.app.ui.settings

import com.linnaspro.app.R

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置首页分类入口:四个分类各对应一个二级页,文案与顺序固定。 */
class SettingsHomeTest {

    @Test
    fun categoriesMapToTheFourSubPages() {
        assertEquals(listOf(1, 2, 3, 4), SETTINGS_CATEGORIES.map { it.page })
    }

    @Test
    fun categoriesHaveTitleAndSubtitle() {
        SETTINGS_CATEGORIES.forEach { category ->
            assertTrue("title res", category.titleRes != 0)
            assertTrue("subtitle res", category.subtitleRes != 0)
        }
    }

    @Test
    fun categoriesKeepTitlesInOrder() {
        assertEquals(
            listOf(
                R.string.settings_cat_connection,
                R.string.settings_cat_content,
                R.string.settings_cat_admin,
                R.string.settings_cat_appearance,
            ),
            SETTINGS_CATEGORIES.map { it.titleRes },
        )
    }

    @Test
    fun homeStateStartsWithPlaceholders() {
        val state = SettingsHomeState()
        assertEquals("LinNasPro App", state.appVersionLabel)
        assertEquals("", state.serverVersionLabel)
    }

    @Test
    fun homeStateAcceptsServerVersion() {
        val state = SettingsHomeState()
        state.appVersionLabel = "1.8.69 (78)"
        state.serverVersionLabel = "服务端 1.18.6"
        assertEquals("1.8.69 (78)", state.appVersionLabel)
        assertEquals("服务端 1.18.6", state.serverVersionLabel)
    }
}
