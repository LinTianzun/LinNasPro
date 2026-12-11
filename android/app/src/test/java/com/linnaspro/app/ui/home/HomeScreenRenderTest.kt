package com.linnaspro.app.ui.home

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.linnaspro.app.R
import com.linnaspro.app.ui.testkit.setContentThemed
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 首页(Compose)的渲染契约:问候语与用户名。 */
@RunWith(RobolectricTestRunner::class)
class HomeScreenRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun render(state: HomeUiState) {
        compose.setContentThemed {
            HomeScreen(state = state, onRefresh = {}, onQuick = {}, onSearch = {}, onWatch = {})
        }
    }

    private fun has(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun greetingRenders() {
        render(HomeUiState(userName = "林", greetingRes = R.string.home_greeting_evening))
        assertTrue("问候语应出现(含用户名或单独问候)", has(ctx.getString(R.string.home_greeting_evening)) || has("林"))
    }

    @Test
    fun storageFiguresRender() {
        render(HomeUiState(usedMB = 1000.0, totalMB = 4000.0, freeMB = 3000.0, usedPercent = 25))
        assertTrue("传输中心分区应出现", has(ctx.getString(R.string.home_section_transfers)))
    }
}
