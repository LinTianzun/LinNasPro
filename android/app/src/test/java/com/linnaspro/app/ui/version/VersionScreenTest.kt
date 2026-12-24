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

    @Test
    fun remoteNewerPrefersVersionCodeAndFallsBackToName() {
        // 双方都有 versionCode：以 code 为准，避免旧清单 versionCode=0 被误判为最新。
        assertEquals(true, isRemoteNewer("2.4.153", 364, ServerVer(code = 365, name = "2.4.154", url = "", notes = "")))
        assertEquals(false, isRemoteNewer("2.4.153", 364, ServerVer(code = 364, name = "2.4.153", url = "", notes = "")))
        // GitHub 回退缺 versionCode 时按版本名比较（v 前缀/多段数字）。
        assertEquals(true, isRemoteNewer("2.4.153", 364, ServerVer(code = 0, name = "2.4.154", url = "", notes = "")))
        assertEquals(true, isRemoteNewer("2.4.9", 364, ServerVer(code = 0, name = "2.4.10", url = "", notes = "")))
        assertEquals(false, isRemoteNewer("2.4.154", 365, ServerVer(code = 0, name = "2.4.153", url = "", notes = "")))
        assertEquals(false, isRemoteNewer("2.4.154", 365, ServerVer(code = 0, name = "2.4.154", url = "", notes = "")))
        // 只有远端有 code：视为有更新。
        assertEquals(true, isRemoteNewer("", 0, ServerVer(code = 1, name = "1.0.1", url = "", notes = "")))
    }

    @Test
    fun channelLineShowsGitHubSourceWhenServerFallsBack() {
        val ui = state().apply {
            channelLine = ctx.getString(R.string.vc_channel_github)
        }
        compose.setContentThemed {
            VersionScreen(
                ui = ui,
                apkDirectUrl = "", onCheck = {}, onShare = {}, onDownload = {}, onOpenWeb = {}, onCopyLink = {},
            )
        }
        compose.onNodeWithText(ctx.getString(R.string.vc_channel_github)).assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.vc_channel_local)).assertDoesNotExist()
    }

    @Test
    fun pausedShowsResumeAndCancelCallbacks() {
        var resumed = 0
        var canceled = 0
        val ui = state().apply {
            phase = VersionPhase.PAUSED
            progress = 0.4f
            statusLine = "已暂停，已保存 3.2 MB"
        }
        compose.setContentThemed {
            VersionScreen(
                ui = ui,
                apkDirectUrl = "", onCheck = {}, onShare = {}, onDownload = {}, onOpenWeb = {}, onCopyLink = {},
                onResumeDownload = { resumed++ },
                onCancelDownload = { canceled++ },
            )
        }
        compose.onNodeWithText("已暂停，已保存 3.2 MB").assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.vc_resume_download)).performScrollTo().performClick()
        compose.onNodeWithText(ctx.getString(R.string.vc_cancel_download)).performScrollTo().performClick()
        assertEquals(1, resumed)
        assertEquals(1, canceled)
    }

    @Test
    fun downloadingShowsPauseAndCancelCallbacks() {
        var paused = 0
        var canceled = 0
        val ui = state().apply {
            phase = VersionPhase.DOWNLOADING
            progress = 0.2f
            statusLine = "已下载 20%"
        }
        compose.setContentThemed {
            VersionScreen(
                ui = ui,
                apkDirectUrl = "", onCheck = {}, onShare = {}, onDownload = {}, onOpenWeb = {}, onCopyLink = {},
                onPauseDownload = { paused++ },
                onCancelDownload = { canceled++ },
            )
        }
        compose.onNodeWithText(ctx.getString(R.string.vc_pause_download)).performScrollTo().performClick()
        compose.onNodeWithText(ctx.getString(R.string.vc_cancel_download)).performScrollTo().performClick()
        assertEquals(1, paused)
        assertEquals(1, canceled)
    }

    @Test
    fun backgroundSettingsCallbacksFire() {
        var enabled: Boolean? = null
        var interval: Int? = null
        var notify: Boolean? = null
        val ui = state().apply {
            bgEnabled = true
            bgIntervalHours = 12
            bgNotify = true
        }
        compose.setContentThemed {
            VersionScreen(
                ui = ui,
                apkDirectUrl = "", onCheck = {}, onShare = {}, onDownload = {}, onOpenWeb = {}, onCopyLink = {},
                onBgEnabledChange = { enabled = it },
                onBgIntervalChange = { interval = it },
                onBgNotifyChange = { notify = it },
            )
        }
        compose.onNodeWithText(ctx.getString(R.string.vc_bg_interval)).performScrollTo()
        compose.onNodeWithText(ctx.getString(R.string.vc_bg_hours, 24)).performScrollTo().performClick()
        assertEquals(24, interval)
        compose.onNodeWithText(ctx.getString(R.string.vc_bg_notify)).performScrollTo().performClick()
        assertEquals(false, notify)
        compose.onNodeWithText(ctx.getString(R.string.vc_bg_check)).performScrollTo().performClick()
        assertEquals(false, enabled)
    }
}
