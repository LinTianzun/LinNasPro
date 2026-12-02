package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段4:PlayerUiState 作为唯一状态根之后,默认值与各子状态互不影响是行为前提,
 * 这里锁住它们,避免以后往 state 里加字段时悄悄改变首帧表现。
 */
class PlayerUiStateTest {

    @Test
    fun `默认状态 —— 控制层可见、面板全关、选集为空`() {
        val ui = PlayerUiState()
        assertTrue("首帧控制层应当是可见的(与 XML 默认 VISIBLE 一致)", ui.showControls)
        assertFalse(ui.landSheetOpen)
        assertFalse(ui.landEpisodesOpen)
        assertTrue(ui.landSheet.content is LandContent.None)
        assertTrue(ui.landEpisodes.items.isEmpty())
        assertTrue(ui.episodes.isEmpty())
        assertEquals(-1, ui.episodeIndex)
        assertEquals(0, ui.bottomInsetPx)
    }

    @Test
    fun `控制层可见性可独立切换,不影响面板标记`() {
        val ui = PlayerUiState()
        ui.showControls = false
        assertFalse(ui.showControls)
        assertFalse(ui.landSheetOpen)
        ui.showControls = true
        assertTrue(ui.showControls)
    }

    @Test
    fun `横屏面板状态挂在 state 上,内容机与开关标记同步`() {
        val ui = PlayerUiState()
        ui.landSheetOpen = true
        ui.landSheet.showMore()
        assertTrue(ui.landSheet.content is LandContent.More)

        ui.landSheet.showOptions("倍速", listOf("1.0x", "2.0x"), 1) { }
        val options = ui.landSheet.content as LandContent.Options
        assertEquals("倍速", options.title)
        assertEquals(1, options.selected)

        ui.landSheet.clear()
        assertTrue(ui.landSheet.content is LandContent.None)
        ui.landSheetOpen = false
        assertFalse(ui.landSheetOpen)
    }

    @Test
    fun `竖屏详情页选集列表用同一 state 承载数据`() {
        val ui = PlayerUiState()
        val items = listOf("/a/1.mp4" to "第 1 集", "/a/2.mp4" to "第 2 集")
        ui.episodes = items
        ui.episodeIndex = 1
        assertEquals(2, ui.episodes.size)
        assertEquals("第 2 集", ui.episodes[1].second)
        assertEquals(1, ui.episodeIndex)
        // 与横屏面板的 landEpisodes 相互独立
        assertTrue(ui.landEpisodes.items.isEmpty())
    }
}
