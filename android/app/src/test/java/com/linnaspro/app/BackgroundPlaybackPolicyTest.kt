package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 切后台是否继续播:开关打开 + 不在画中画 + 播放器仍要播,三者同时满足才不暂停。 */
class BackgroundPlaybackPolicyTest {

    @Test
    fun keepsPlayingWhenEnabledAndPlaying() {
        assertTrue(bgShouldKeepPlaying(bgAudio = true, inPip = false, playWhenReady = true))
    }

    @Test
    fun pausesWhenSwitchOff() {
        assertFalse(bgShouldKeepPlaying(bgAudio = false, inPip = false, playWhenReady = true))
    }

    @Test
    fun pictureInPictureHandledElsewhere() {
        assertFalse(bgShouldKeepPlaying(bgAudio = true, inPip = true, playWhenReady = true))
    }

    @Test
    fun pausedPlayerStaysPaused() {
        assertFalse(bgShouldKeepPlaying(bgAudio = true, inPip = false, playWhenReady = false))
    }
}
