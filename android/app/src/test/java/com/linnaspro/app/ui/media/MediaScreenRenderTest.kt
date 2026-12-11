package com.linnaspro.app.ui.media

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.Entry
import com.linnaspro.app.domain.MediaFolderState
import com.linnaspro.app.R
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 媒体页(Compose)的渲染契约:空态与有条目两种状态都要出得来。 */
@RunWith(RobolectricTestRunner::class)
class MediaScreenRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun render(state: MediaScreenState, header: MediaHeaderState = MediaHeaderState()) {
        compose.setContentThemed {
            MediaScreen(
                header = header,
                state = state,
                folderState = MediaFolderState(),
                thumbUrlOf = { "" },
                onHeader = {}, onOpen = {}, onOpenFolder = {}, onRowMore = {},
                onLoadMore = {}, onBackPath = {}, onRemoveWatch = {},
            )
        }
    }

    private fun has(text: String) =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun emptyStateShowsPlaceholder() {
        render(MediaScreenState())
        assertTrue("空态标题应出现", has(ctx.getString(R.string.media_empty_title)))
    }

    @Test
    fun entryNameIsRendered() {
        render(MediaScreenState().apply {
            entries = listOf(Entry(name = "trip.mp4", isDir = false, size = 1024L, modTime = 1_700_000_000_000L, vpath = "/lib1/media/trip.mp4"))
        })
        assertTrue("媒体条目名应出现", has("trip.mp4"))
    }
}
