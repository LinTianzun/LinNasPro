package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 阶段5:详情区从 XML 搬到 Compose 后,纯逻辑(文案/默认状态)单测。 */
class PlayerDetailPaneTest {

    @Test
    fun toggleLabelFollowsExpandedState() {
        assertEquals("简介 · 展开", detailToggleLabel(false))
        assertEquals("简介 · 收起", detailToggleLabel(true))
    }

    @Test
    fun episodeHeaderHidesZeroAndNegativeCounts() {
        assertEquals("选集", episodeHeaderText(0))
        assertEquals("选集", episodeHeaderText(-3))
        assertEquals("选集(72)", episodeHeaderText(72))
    }

    @Test
    fun detailStateStartsCollapsedAndEmpty() {
        val s = PlayerDetailState()
        assertEquals("", s.title)
        assertEquals("", s.intro)
        assertEquals(DETAIL_META, s.meta)
        assertFalse(s.expanded)
        assertFalse(s.showPip)
        assertEquals(0L, s.positionMs)
        assertEquals(0L, s.durationMs)
    }
}
