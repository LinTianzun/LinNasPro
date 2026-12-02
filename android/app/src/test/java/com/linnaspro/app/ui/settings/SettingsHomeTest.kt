package com.linnaspro.app.ui.settings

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
            assertTrue("title blank", category.title.isNotBlank())
            assertTrue("subtitle blank", category.subtitle.isNotBlank())
        }
    }

    @Test
    fun categoriesKeepTitlesInOrder() {
        assertEquals(
            listOf("连接与账号", "内容与服务", "管理与维护", "传输与外观"),
            SETTINGS_CATEGORIES.map { it.title },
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
