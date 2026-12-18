package com.linnaspro.app.ui.files

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.linnaspro.app.Entry
import com.linnaspro.app.ListRow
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
 * 文件列表/网格的 Compose UI 测试(JVM + Robolectric,无需真机)。
 * 覆盖:行渲染、目录/文件语义、点击与长按回调、网格与列表两种布局。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilesUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val movie = ListRow.FileRow(
        Entry(name = "电影.mp4", isDir = false, size = 2048L, modTime = 1_700_000_000_000L)
    )
    private val folder = ListRow.FileRow(
        Entry(name = "剧集", isDir = true, size = 0L, modTime = 0L)
    )

    private fun setList(
        state: FilesListState,
        onOpen: (ListRow) -> Unit = {},
        onLongPress: (ListRow) -> Unit = {},
    ) {
        compose.setContentThemed {
            FilesList(
                state = state,
                thumbUrlOf = { "" },
                onOpen = onOpen,
                onMore = { _, _ -> },
                onLongPress = onLongPress,
            )
        }
    }

    private fun state(): FilesListState = FilesListState().apply {
        basePath = "/lib0/movies"
        rows = listOf(movie, folder)
    }

    @Test
    fun listShowsFileNameAndDirectoryLabel() {
        setList(state())
        compose.onNodeWithText("电影.mp4").assertIsDisplayed()
        compose.onNodeWithText("剧集").assertIsDisplayed()
        // 目录行固定显示「文件夹」
        compose.onNodeWithText("文件夹").assertIsDisplayed()
    }

    @Test
    fun tappingRowOpensIt() {
        var opened: ListRow? = null
        setList(state(), onOpen = { opened = it })
        compose.onNodeWithText("电影.mp4").performClick()
        assertEquals(movie, opened)
    }

    @Test
    fun longPressStartsSelection() {
        var pressed: ListRow? = null
        setList(state(), onLongPress = { pressed = it })
        compose.onNodeWithText("剧集").performTouchInput { longClick() }
        assertEquals(folder, pressed)
    }

    @Test
    fun gridModeRendersCards() {
        setList(FilesListState().apply {
            basePath = "/lib0/movies"
            rows = listOf(movie, folder)
            gridMode = true
        })
        compose.onNodeWithText("电影.mp4").assertIsDisplayed()
        compose.onNodeWithText("剧集").assertIsDisplayed()
    }

    @Test
    fun resumeLabelReplacesSizeForPartiallyWatchedVideo() {
        setList(FilesListState().apply {
            basePath = "/lib0/movies"
            rows = listOf(movie)
            resumeLabels = mapOf("/lib0/movies/电影.mp4" to 12)
        })
        compose.onNodeWithText("继续观看 · 还剩约 12 分钟").assertIsDisplayed()
    }

    @Test
    fun failedUploadsCollapseIntoOneRetryBanner() {
        var retried = 0
        compose.setContentThemed {
            FilesList(
                state = state(),
                thumbUrlOf = { "" },
                onOpen = {},
                onMore = { _, _ -> },
                onLongPress = {},
                failedUploads = 2,
                onRetryFailedUploads = { retried++ },
            )
        }
        // 多个失败文件只合成一条「N 个文件上传失败 · 重试」,点击即批量重试
        compose.onNodeWithText("2 个文件上传失败", substring = true)
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, retried)
    }

    @Test
    fun noFailedUploadsHidesRetryBanner() {
        compose.setContentThemed {
            FilesList(
                state = state(),
                thumbUrlOf = { "" },
                onOpen = {},
                onMore = { _, _ -> },
                onLongPress = {},
            )
        }
        compose.onNodeWithText("个文件上传失败", substring = true).assertDoesNotExist()
    }

    @Test
    fun emptyStateRendersWithoutCrash() {
        // 回归:v1.8.80 空目录进入即崩(painterResource 不支持 layer-list),见 FilesHeader.kt FilesEmptyState
        compose.setContentThemed { FilesEmptyState() }
        compose.onNodeWithText("这里还没有文件").assertIsDisplayed()
    }

    @Test
    fun emptyListRendersNothingButDoesNotCrash() {
        setList(FilesListState())
        compose.onNodeWithText("电影.mp4").assertDoesNotExist()
        assertTrue(true)
    }

    @Test
    fun rootExtrasIncludeVaultBetweenCollectionsAndShares() {
        var chosen: FilesExtra? = null
        compose.setContentThemed {
            FilesList(
                state = FilesListState(),
                thumbUrlOf = { "" },
                onOpen = {},
                onMore = { _, _ -> },
                onLongPress = {},
                onExtra = { chosen = it },
            )
        }
        val favTop = compose.onNodeWithText("我的收藏与合集").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot.top
        val vaultTop = compose.onNodeWithText("保险箱").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot.top
        val sharesTop = compose.onNodeWithText("文件分享").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue(favTop < vaultTop && vaultTop < sharesTop)
        compose.onNodeWithText("保险箱").performClick()
        assertEquals(FilesExtra.Vault, chosen)
    }
}
