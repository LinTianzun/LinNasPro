package com.linnaspro.app.ui.version

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.R
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 检查更新页(Compose)的渲染契约:状态 → 可见内容、按钮 → 回调。
 * 不碰网络与文件系统,下载/安装逻辑留在 Activity。
 */
@RunWith(RobolectricTestRunner::class)
class VersionScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun state() = VersionUiState().apply {
        localLine = "2.4.58 (269)"
        localCode = 269L
        serverLine = "1.18.69"
    }

    private fun ver(code: Long = 300L, name: String = "2.4.99") = ServerVer(
        code = code,
        name = name,
        url = "https://example.invalid/app.apk",
        notes = "- 第一条\n- 第二条",
    )

    @Test
    fun idleShowsBothVersionsAndCheckButton() {
        compose.setContentThemed {
            VersionScreen(
                ui = state(),
                apkDirectUrl = "",
                onCheck = {}, onShare = {}, onDownload = {}, onOpenWeb = {}, onCopyLink = {},
            )
        }
        compose.onNodeWithText(ctx.getString(R.string.vc_local_version)).assertIsDisplayed()
        compose.onNodeWithText("2.4.58 (269)").assertIsDisplayed()
        compose.onNodeWithText("1.18.69").assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.vc_check_update)).assertIsDisplayed()
    }

    @Test
    fun availableShowsPendingCardAndDownloadCallback() {
        var downloaded: ServerVer? = null
        val ui = state().apply {
            phase = VersionPhase.AVAILABLE
            remote = ver()
        }
        compose.setContentThemed {
            VersionScreen(
                ui = ui,
                apkDirectUrl = "",
                onCheck = {}, onShare = {},
                onDownload = { downloaded = it },
                onOpenWeb = {}, onCopyLink = {},
            )
        }
        compose.onAllNodesWithText(ctx.getString(R.string.vc_pending_badge)).assertCountEquals(1)
        compose.onAllNodesWithText("· 第一条").assertCountEquals(1)
        // 「下载并安装」在待装卡片与正式卡片各有一个,取第一个点(先滚到可见)。
        val btn = compose.onAllNodesWithText(ctx.getString(R.string.vc_download_install))[0]
        btn.performScrollTo().performClick()
        assertEquals(300L, downloaded?.code)
    }

    @Test
    fun upToDateShowsStatusLine() {
        val ui = state().apply {
            phase = VersionPhase.UP_TO_DATE
            statusLine = "已是最新版本"
        }
        compose.setContentThemed {
            VersionScreen(
                ui = ui,
                apkDirectUrl = "", onCheck = {}, onShare = {}, onDownload = {}, onOpenWeb = {}, onCopyLink = {},
            )
        }
        compose.onNodeWithText("已是最新版本").assertIsDisplayed()
    }

    @Test
    fun errorShowsErrorLine() {
        val ui = state().apply {
            phase = VersionPhase.ERROR
            errorLine = "无法连接服务器"
        }
        compose.setContentThemed {
            VersionScreen(
                ui = ui,
                apkDirectUrl = "", onCheck = {}, onShare = {}, onDownload = {}, onOpenWeb = {}, onCopyLink = {},
            )
        }
        compose.onNodeWithText("无法连接服务器").assertIsDisplayed()
    }

    @Test
    fun pointsOfPrefersNotesAndFallsBackToHistory() {
        assertEquals(listOf("第一条", "第二条"), pointsOf(ver()))
        val onlyHistory = ServerVer(
            code = 1, name = "1.0.1", url = "", notes = "",
            history = listOf("1.0.1" to listOf("来自历史")),
        )
        assertEquals(listOf("来自历史"), pointsOf(onlyHistory))
    }
}
