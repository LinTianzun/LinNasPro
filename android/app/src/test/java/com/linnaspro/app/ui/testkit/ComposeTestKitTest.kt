package com.linnaspro.app.ui.testkit

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LocalLinNasColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 测试底座自检（2.4.55）：确保 [LinNasTestTheme] / [Fixtures] 真的能用，
 * 而不是「看起来封装了、实际取到 fallback 颜色」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeTestKitTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun 主题真的解析出配色而不是兜底() {
        var primary: Color? = null
        var ink: Color? = null
        compose.setContentThemed {
            primary = LocalLinNasColors.current.primary
            ink = LocalLinNasColors.current.ink
            Probe()
        }
        compose.onNodeWithText("probe").assertIsDisplayed()
        assertNotEquals("primary 不应是 Unspecified（说明主题属性没解析出来）", Color.Unspecified, primary)
        assertNotEquals("ink 不应是 Unspecified", Color.Unspecified, ink)
    }

    @Test
    fun 主题可按key切换() {
        val keys = ThemeStore.all.map { it.key }
        assertTrue("至少要有两个主题才能验证切换", keys.size >= 2)
        val inks = mutableMapOf<String, Color>()
        var key by mutableStateOf(keys.first())
        compose.setContent {
            LinNasTestTheme(key) {
                val cur = key
                val c = LocalLinNasColors.current.ink
                SideEffect { inks[cur] = c }
            }
        }
        for (k in keys.take(3)) {
            compose.runOnIdle { key = k }
            compose.waitForIdle()
        }
        assertTrue("切换后应至少取到两种不同底色，实际 ${inks.values.distinct().size} 种", inks.values.distinct().size >= 2)
    }

    @Test
    fun 固定数据是稳定的() {
        val a = Fixtures.file()
        val b = Fixtures.file()
        assertEquals(a.e.name, b.e.name)
        assertEquals(2048L, a.e.size)
        assertTrue(Fixtures.dir().e.isDir)
        assertEquals(2, Fixtures.rows().size)
    }

    @Composable
    private fun Probe() {
        Column { Text("probe") }
    }
}

/**
 * `MainDispatcherRule` 的自检单独放一个类：`createComposeRule()` 自己会接管 Main，
 * 混在一个类里断言会互相干扰（这也是写这个底座要解决的问题之一）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MainDispatcherRuleTest {

    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun 主调度器被换成测试调度器() = runTest {
        var ran = false
        launch(Dispatchers.Main) { ran = true }
        assertTrue("Main 若还是真实调度器,launch 会立刻执行", !ran)
        testScheduler.advanceUntilIdle()
        assertTrue("推进测试调度器后应当执行", ran)
    }

    @Test
    fun 测试调度器可推进() = runTest(main.dispatcher) {
        var ran = false
        launch { ran = true }
        testScheduler.advanceUntilIdle()
        assertTrue(ran)
    }
}
