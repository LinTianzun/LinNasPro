package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 小窗被关掉后是否该停播。
 *
 * 判定只看三件事:已经不在画中画、页面不再处于前台、页面也没在结束过程中。
 * 三条同时成立说明用户关掉了小窗却没回到页面 —— 此时继续出声就是「关了还在响」。
 */
class PipDismissPolicyTest {

    @Test
    fun stopsWhenPipWindowClosedAndPageNotVisible() {
        assertTrue(shouldPauseAfterPipDismiss(inPip = false, pageResumed = false, finishing = false))
    }

    @Test
    fun keepsPlayingWhenRestoredToFullscreen() {
        assertFalse(shouldPauseAfterPipDismiss(inPip = false, pageResumed = true, finishing = false))
    }

    @Test
    fun keepsPlayingWhileStillInPip() {
        assertFalse(shouldPauseAfterPipDismiss(inPip = true, pageResumed = false, finishing = false))
    }

    @Test
    fun doesNothingWhilePageIsFinishing() {
        assertFalse(shouldPauseAfterPipDismiss(inPip = false, pageResumed = false, finishing = true))
    }
}
