package com.linnaspro.app.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.domain.Tab
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 回归测试:1.9.60 曾因「heightIn(min) + 子项 fillMaxHeight」把底栏撑到整屏。
 * 这里在整屏宿主里渲染底栏,断言其高度在 56–88dp 之间(即不会被撑开)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w393dp-h851dp-xxhdpi")
class AppBottomBarTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun barHeightStaysCompactInFullScreenHost() {
        compose.setContent {
            LinNasTheme {
                Box(Modifier.fillMaxSize()) {
                    AppBottomBar(current = Tab.Home, onSelect = {})
                }
            }
        }
        val heightDp = compose.onNodeWithTag(bottomBarTag).fetchSemanticsNode().size.height /
            compose.density.density
        assertTrue("底栏高度异常:$heightDp dp", heightDp in 56f..88f)
    }
}
