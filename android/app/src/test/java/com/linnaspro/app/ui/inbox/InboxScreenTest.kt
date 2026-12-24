package com.linnaspro.app.ui.inbox

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.InboxItem
import com.linnaspro.app.InboxPendingFile
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 收集箱列表页 / 待审核视图的 Compose 版式与交互冒烟测试。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InboxScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private fun card(id: String = "i1", title: String = "家庭收集箱") = InboxCard(
        id = id,
        title = title,
        target = "/lib1/photo",
        expiry = resources.getString(com.linnaspro.app.R.string.inbox_forever),
        summary = resources.getString(com.linnaspro.app.R.string.inbox_summary, 3, 2),
        pendingCount = 2,
        pendingSize = "2.5 KB",
        expired = false,
        hasPassword = true,
    )

    private fun state(cards: List<InboxCard>, empty: Boolean = false) = InboxUiState().apply {
        loading = false
        error = null
        this.cards = cards
        this.empty = empty
    }

    @Test
    fun list_showsCardAndActions() {
        var copied = false
        compose.setContentThemed {
            InboxScreen(
                state = state(listOf(card())),
                onBack = {},
                onCreate = {},
                onCopy = { copied = true },
                onQr = {},
                onPending = {},
                onDelete = {},
            )
        }
        compose.onNodeWithText("上传收集箱").assertExists()
        compose.onNodeWithText("家庭收集箱").assertExists()
        compose.onNodeWithText("复制链接").assertExists()
        compose.onNodeWithText("显示二维码").assertExists()
        compose.onNodeWithText("删除").assertExists()
        compose.onNodeWithText("复制链接").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(copied)
    }

    @Test
    fun empty_showsEmptyState() {
        compose.setContentThemed {
            InboxScreen(
                state = state(emptyList(), empty = true),
                onBack = {},
                onCreate = {},
                onCopy = {},
                onQr = {},
                onPending = {},
                onDelete = {},
            )
        }
        compose.onNodeWithText("还没有收集箱").assertExists()
        // 「新建收集箱」在页头动作与空态按钮各出现一次,是两处节点
        compose.onAllNodesWithText("新建收集箱").assertCountEquals(2)
    }

    @Test
    fun pending_showsFilesAndActions() {
        val inbox = InboxItem(
            id = "i1",
            name = "收集箱A",
            targetVpath = "/lib1/movie",
            targetName = "电影",
            createdBy = "u",
            createdAt = 0,
            expiresAt = 0,
            maxFiles = 50,
            maxFileMb = 512,
            allowedExts = emptyList(),
            hasPassword = false,
            received = 3,
            lastUploadAt = 0,
            pending = listOf(
                InboxPendingFile("a.mp4", 2048, 0),
                InboxPendingFile("b.jpg", 512, 0),
            ),
            pendingBytes = 2560,
        )
        val st = state(emptyList()).apply { pendingInbox = inbox }
        var toggled: String? = null
        compose.setContentThemed {
            InboxPendingScreen(
                state = st,
                onBack = {},
                onToggle = { toggled = it },
                onToggleAll = {},
                onArchive = {},
                onDiscard = {},
            )
        }
        compose.onNodeWithText("a.mp4").assertExists()
        compose.onNodeWithText("b.jpg").assertExists()
        compose.onNodeWithText("归档").assertExists()
        compose.onNodeWithText("丢弃").assertExists()
        compose.onNodeWithText("全选").assertExists()
        compose.onNodeWithText("a.mp4").performClick()
        compose.waitForIdle()
        assertTrue(toggled == "a.mp4")
    }
}
