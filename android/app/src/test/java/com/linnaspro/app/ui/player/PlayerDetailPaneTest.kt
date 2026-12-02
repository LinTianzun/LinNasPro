package com.linnaspro.app.ui.player

import com.linnaspro.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 阶段5:详情区从 XML 搬到 Compose 后,纯逻辑(文案/默认状态)单测。 */
class PlayerDetailPaneTest {

    @Test
    fun toggleLabelFollowsExpandedState() {
        assertEquals(R.string.player_detail_expand, detailToggleRes(false))
        assertEquals(R.string.player_detail_collapse, detailToggleRes(true))
    }

    @Test
    fun episodeHeaderHidesZeroAndNegativeCounts() {
        assertEquals(R.string.player_episodes, episodeHeaderRes(0))
        assertEquals(R.string.player_episodes, episodeHeaderRes(-3))
        assertEquals(R.string.player_episodes_count, episodeHeaderRes(72))
    }

    @Test
    fun detailStateStartsCollapsedAndEmpty() {
        val s = PlayerDetailState()
        assertEquals("", s.title)
        assertEquals("", s.intro)
        assertEquals("", s.meta)
        assertFalse(s.expanded)
        assertFalse(s.showPip)
        assertEquals(0L, s.positionMs)
        assertEquals(0L, s.durationMs)
    }
}
