package com.linnaspro.app.ui.offline

import android.content.Context
import android.content.res.Resources
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.R
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * E2:离线缓存页的容量条 / 下载设置开关 / 空态。
 *
 * 约定:断言文案一律取自 `R.string.*`(测试内不新增中文字面量)。
 * 页面主体是 `SubColumn`(verticalScroll),所以断言前先 `performScrollTo()`,
 * 避免因设备高度不同把「没滚到」当成「没显示」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineCacheScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val res: Resources
        get() = ApplicationProvider.getApplicationContext<Context>().resources

    private fun render(state: OfflineCacheState) {
        compose.setContentThemed {
            OfflineCacheScreen(
                state = state,
                onBack = {},
                onPickDir = {},
                onDelete = {},
                onClearAll = {},
                onPause = {},
                onResume = {},
                onRetry = {},
                onCancel = {},
                onPauseAll = {},
                onResumeAll = {},
                onSaveLimit = {},
                onWifiOnlyChange = {},
                onAutoCleanChange = {},
            )
        }
    }

    private fun assertShown(text: String) {
        compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun capacityMeterShowsUsedBytesAndLimit() {
        render(
            OfflineCacheState().apply {
                usedBytes = 512L * 1024 * 1024
                limitMb = 2048
            }
        )

        assertShown(res.getString(R.string.offline_capacity_title))
        // 容量条数值 = "512.0 MB / 2.0 GB"(与页面内 formatSize 同源:1024 进制、保留 1 位)
        assertShown(res.getString(R.string.offline_capacity_used, "512.0 MB", "2.0 GB"))
    }

    @Test
    fun capacityMeterFallsBackToUnlimitedWhenLimitIsZero() {
        render(
            OfflineCacheState().apply {
                usedBytes = 0L
                limitMb = 0
            }
        )

        assertShown(
            res.getString(
                R.string.offline_capacity_used,
                "0 B",
                res.getString(R.string.offline_limit_unlimited),
            )
        )
    }

    @Test
    fun downloadSettingsRenderTwoSwitchesWithState() {
        render(
            OfflineCacheState().apply {
                wifiOnly = true
                autoClean = false
            }
        )

        assertShown(res.getString(R.string.offline_wifi_only))
        assertShown(res.getString(R.string.offline_auto_clean))

        val switches = compose.onAllNodes(isToggleable())
        switches.assertCountEquals(2)
        switches[0].assertIsOn()
        switches[1].assertIsOff()
    }

    @Test
    fun emptyCacheShowsEmptyStateAndSettingsStillVisible() {
        render(OfflineCacheState())

        assertShown(res.getString(R.string.offline_empty))
        assertShown(res.getString(R.string.offline_empty_hint))
        // 空态只影响队列区,下载设置照常可用
        assertShown(res.getString(R.string.offline_section_settings))
    }
}
