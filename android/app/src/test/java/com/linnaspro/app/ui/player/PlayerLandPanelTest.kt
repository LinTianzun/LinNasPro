package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段3b:横屏右侧面板 / 选集面板的状态机单测。
 * 只测纯逻辑(内容切换、回调索引、清空),不涉及组合与绘制。
 */
class PlayerLandPanelTest {

    @Test
    fun showMoreSwitchesContent() {
        val state = LandSheetState()
        assertEquals(LandContent.None, state.content)
        state.showMore()
        assertEquals(LandContent.More, state.content)
    }

    @Test
    fun showOptionsKeepsPayloadAndDispatchIndex() {
        val state = LandSheetState()
        var picked = -1
        state.showOptions("倍速", listOf("0.5x", "1.0x", "2.0x"), 1) { picked = it }

        val content = state.content as LandContent.Options
        assertEquals("倍速", content.title)
        assertEquals(listOf("0.5x", "1.0x", "2.0x"), content.options)
        assertEquals(1, content.selected)

        state.onPick(2)
        assertEquals(2, picked)
    }

    @Test
    fun showMessageKeepsActionsAndDispatchIndex() {
        val state = LandSheetState()
        var acted = -1
        state.showMessage("播放失败", "重试或换播放器", listOf("重试", "用其他播放器打开")) { acted = it }

        val content = state.content as LandContent.Message
        assertEquals("播放失败", content.title)
        assertEquals(2, content.actions.size)

        state.onAction(1)
        assertEquals(1, acted)
    }

    @Test
    fun clearResetsContent() {
        val state = LandSheetState()
        state.showOptions("字幕", listOf("关闭"), 0) {}
        state.clear()
        assertEquals(LandContent.None, state.content)
    }

    @Test
    fun episodesLoadAndDispatch() {
        val state = LandEpisodesState()
        val items = listOf("a" to "第 1 集", "b" to "第 2 集")
        var picked = -1
        state.load(items, 1) { picked = it }

        assertEquals(2, state.items.size)
        assertEquals(1, state.selected)
        state.onPick(0)
        assertEquals(0, picked)

        state.clear()
        assertTrue(state.items.isEmpty())
        assertEquals(-1, state.selected)
    }
}
