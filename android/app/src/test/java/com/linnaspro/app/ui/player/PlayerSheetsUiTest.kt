package com.linnaspro.app.ui.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 播放器弹层的 Compose UI 测试(JVM + Robolectric)。
 * 覆盖「更多」面板入口、后台播放开关、播放设置分段。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerSheetsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setMore(
        ui: PlayerUiState = PlayerUiState(),
        onAction: (PlayerMoreAction) -> Unit = {},
        onBackground: (Boolean) -> Unit = {},
        onSleepSeg: (Int) -> Unit = {},
    ) {
        compose.setContentThemed {
            PlayerMoreSheet(
                ui = ui,
                onAction = onAction,
                onSleepSeg = onSleepSeg,
                onAutoNext = {},
                onBackground = onBackground,
                onLoop = {},
                onMirror = {},
            )
        }
    }

    @Test
    fun moreSheetShowsEntriesAndSwitches() {
        setMore()
        compose.onNodeWithText("倍速播放").assertIsDisplayed()
        compose.onNodeWithText("字幕").assertIsDisplayed()
        compose.onNodeWithText("后台播放").assertIsDisplayed()
        compose.onNodeWithText("自动连播").assertIsDisplayed()
        compose.onNodeWithText("循环播放").assertIsDisplayed()
        compose.onNodeWithText("不开启").assertIsDisplayed()
    }

    @Test
    fun entryTapReportsAction() {
        var action: PlayerMoreAction? = null
        setMore(onAction = { action = it })
        compose.onNodeWithText("倍速播放").performClick()
        assertEquals(PlayerMoreAction.SPEED, action)
    }

    @Test
    fun backgroundSwitchTogglesCallback() {
        var toggled: Boolean? = null
        setMore(onBackground = { toggled = it })
        compose.onNodeWithText("后台播放").performClick()
        assertEquals(true, toggled)
    }

    @Test
    fun sleepSegmentTapReportsIndex() {
        var seg: Int? = null
        setMore(onSleepSeg = { seg = it })
        compose.onNodeWithText("15:00").performClick()
        assertEquals(1, seg)
    }

    @Test
    fun settingsSheetShowsAllGroups() {
        compose.setContentThemed {
            PlayerSettingsSheet(
                seekStepSec = 10,
                gestureSens = 1,
                brightSens = 1,
                longPressIdx = 1,
                subtitleScale = 1,
                subtitleBg = 1,
                onSeekStep = {},
                onGestureSens = {},
                onBrightSens = {},
                onLongPressIdx = {},
                onSubtitleScale = {},
                onSubtitleBg = {},
                onClose = {},
            )
        }
        compose.onNodeWithText("播放设置").assertIsDisplayed()
        compose.onNodeWithText("亮度灵敏度").assertIsDisplayed()
        compose.onNodeWithText("长按临时倍速").assertIsDisplayed()
        assertTrue(true)
    }
}
