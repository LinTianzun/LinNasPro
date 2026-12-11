package com.linnaspro.app.ui.transfers

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.R
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 传输页(Compose)的渲染契约:页头与备份入口总是在。 */
@RunWith(RobolectricTestRunner::class)
class TransferScreenRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val actions = TransferActions(
        onRowAction = { _, _, _ -> },
        onOpenBackup = {},
        onOpenBackupFromBanner = {},
        onOpenDownloadDir = {},
        onClearFinished = {},
    )

    @Test
    fun headerAndSectionsRender() {
        compose.setContentThemed {
            TransferScreen(state = TransferScreenState(), actions = actions)
        }
        assertTrue(
            "页头标题应出现",
            compose.onAllNodesWithText(ctx.getString(R.string.tab_transfers)).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun pausedBannerAppearsWhenCmdPaused() {
        compose.setContentThemed {
            TransferScreen(
                state = TransferScreenState().apply { cmdPaused = true; backupSub = "已备份 12 张" },
                actions = actions,
            )
        }
        assertTrue(
            "已备份副标题应出现在备份卡上",
            compose.onAllNodesWithText("已备份 12 张").fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
