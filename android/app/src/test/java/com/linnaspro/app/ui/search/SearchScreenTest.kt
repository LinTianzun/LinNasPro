package com.linnaspro.app.ui.search

import android.content.Context
import android.content.res.Resources

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.ContentHit
import com.linnaspro.app.R
import com.linnaspro.app.SearchHit
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * E2:C4 搜索页三个关键态(空查询 / 有结果 / 错误)的 Compose 语义断言。
 *
 * 约定:断言文案一律取自 [Resources](即 `R.string.*`),测试代码里不新增中文字面量 ——
 * 词条改动时这里自动跟随,漏翻译由 architecture/I18nGuardTest 拦截。
 *
 * 这里用 `assertExists`(语义树里存在)而不是 `assertIsDisplayed`(必须在可视区内):
 * 搜索页各态的高度随字体缩放/设备高度变化,避免把「没滚到」误判成「没渲染」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val res: Resources
        get() = ApplicationProvider.getApplicationContext<Context>().resources

    private fun render(state: SearchScreenState) {
        compose.setContentThemed {
            SearchScreen(
                state = state,
                onBack = {},
                onQuery = {},
                onSubmit = {},
                onSort = {},
                onScope = {},
                onType = {},
                onLib = {},
                onOpen = {},
                onContentOpen = {},
                onRowMore = {},
                onClearHistory = {},
                onDeleteHistory = {},
            )
        }
    }

    @Test
    fun blankQueryShowsHistoryAndSearchTips() {
        render(
            SearchScreenState().apply {
                history = listOf("report.pdf", "holiday.mp4")
            }
        )

        compose.onNodeWithText(res.getString(R.string.search_history)).assertExists()
        compose.onNodeWithText(res.getString(R.string.search_tips_title)).assertExists()
        // 历史记录本身是可点的词条,渲染出来供用户复用
        compose.onNodeWithText("report.pdf").assertExists()
        compose.onNodeWithText("holiday.mp4").assertExists()
    }

    @Test
    fun blankQueryWithoutHistoryShowsEmptyHistoryHint() {
        render(SearchScreenState())

        compose.onNodeWithText(res.getString(R.string.search_history_empty)).assertExists()
    }

    @Test
    fun resultsRenderGroupHeaderWithCount() {
        render(
            SearchScreenState().apply {
                query = "clip"
                results = listOf(
                    SearchHit(
                        name = "clip-01.mp4",
                        vpath = "/lib1/videos/clip-01.mp4",
                        size = 1024L,
                        modTime = 0L,
                        kind = "video",
                    )
                )
            }
        )

        // 分组标题 = "媒体 · 1"(search_group_count),组内条目名同时可见
        val header = res.getString(
            R.string.search_group_count,
            res.getString(R.string.search_group_media),
            1,
        )
        compose.onNodeWithText(header).assertExists()
        compose.onNodeWithText(res.getString(R.string.search_result_count, 1)).assertExists()
        compose.onNodeWithText("clip-01.mp4").assertExists()
    }

    @Test
    fun contentHitsRenderOwnGroupAndSnippet() {
        render(
            SearchScreenState().apply {
                query = "manual"
                scope = SearchScope.All
                contentHits = listOf(
                    ContentHit(
                        vpath = "/lib1/docs/manual.pdf",
                        name = "manual.pdf",
                        size = 2048L,
                        snippets = listOf("manual guide quick start"),
                    )
                )
            }
        )

        val header = res.getString(
            R.string.search_group_count,
            res.getString(R.string.search_group_content),
            1,
        )
        compose.onNodeWithText(header).assertExists()
        compose.onNodeWithText("manual.pdf").assertExists()
        compose.onNodeWithText("manual guide quick start").assertExists()
    }

    @Test
    fun blankQueryShowsHotWords() {
        render(SearchScreenState())

        compose.onNodeWithText(res.getString(R.string.search_hot_title)).assertExists()
        val hot = res.getStringArray(R.array.search_hot_words)
        compose.onNodeWithText(hot.first()).assertExists()
    }

    @Test
    fun errorStateShowsRetryAction() {
        render(
            SearchScreenState().apply {
                query = "clip"
                error = "http-500"
            }
        )

        compose.onNodeWithText(res.getString(R.string.search_retry)).assertExists()
        // 原始错误信息透出给用户,便于反馈给服务端排查
        compose.onNodeWithText("http-500", substring = true).assertExists()
    }
}
