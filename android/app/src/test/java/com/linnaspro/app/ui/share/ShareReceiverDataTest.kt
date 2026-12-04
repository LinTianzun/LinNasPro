package com.linnaspro.app.ui.share

import com.linnaspro.app.R
import com.linnaspro.app.share.ShareFile
import com.linnaspro.app.share.ShareIntake
import com.linnaspro.app.ui.transfers.RowText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分享接收页的纯规则:文件项映射、大小/概览文案、进度文案、状态机。
 *
 * 断言「资源 id + 格式化参数」而不是渲染后的中文,避免测试随文案漂移;
 * 真正的翻译由 `I18nGuardTest` 与两份 strings.xml 保证。
 */
class ShareReceiverDataTest {

    private fun file(
        name: String = "clip.mp4",
        size: Long = 1024L,
        mime: String = "video/mp4",
        uri: String = "content://media/1",
    ) = ShareFile(uri = uri, name = name, size = size, mime = mime)

    // ------------------------------------------------------------ 文件项映射

    @Test
    fun fileRowsMapKindSizeAndOrder() {
        val rows = ShareReceiverData.fileRows(
            listOf(
                file(uri = "content://1", name = "a.jpg", mime = "image/jpeg", size = 2048L),
                file(uri = "content://2", name = "b.mp4", mime = "video/mp4", size = 4096L),
                file(uri = "content://3", name = "c.mp3", mime = "audio/mpeg", size = -1L),
                file(uri = "content://4", name = "d.bin", mime = "application/pdf", size = 512L),
            ),
        )
        assertEquals(listOf("a.jpg", "b.mp4", "c.mp3", "d.bin"), rows.map { it.name })
        assertEquals(
            listOf(
                ShareFileKind.IMAGE,
                ShareFileKind.VIDEO,
                ShareFileKind.AUDIO,
                ShareFileKind.OTHER,
            ),
            rows.map { it.kind },
        )
        // 已知大小复用 humanSize;-1(未知)走资源词条
        assertEquals(RowText.Lit(ShareIntake.humanSize(2048L)), rows[0].sizeText)
        assertEquals(RowText.Res(R.string.share_size_unknown), rows[2].sizeText)
        assertEquals(-1L, rows[2].size)
        assertEquals("application/octet-stream", ShareReceiverData.fileRows(
            listOf(file(mime = "application/octet-stream")),
        ).single().mime)
    }

    @Test
    fun kindOfFallsBackToOther() {
        assertEquals(ShareFileKind.IMAGE, ShareReceiverData.kindOf("image/png"))
        assertEquals(ShareFileKind.AUDIO, ShareReceiverData.kindOf("audio/flac"))
        assertEquals(ShareFileKind.OTHER, ShareReceiverData.kindOf(""))
        assertEquals(ShareFileKind.OTHER, ShareReceiverData.kindOf("text/plain"))
    }

    // ------------------------------------------------------------ 大小 / 概览

    @Test
    fun totalTextHandlesKnownUnknownAndMixed() {
        assertEquals(
            RowText.Lit(ShareIntake.humanSize(3072L)),
            ShareReceiverData.totalText(listOf(1024L, 2048L)),
        )
        assertEquals(
            RowText.Res(R.string.share_size_unknown),
            ShareReceiverData.totalText(listOf(-1L, -1L)),
        )
        assertEquals(
            RowText.Join(
                listOf(
                    RowText.Lit(ShareIntake.humanSize(1024L)),
                    RowText.Lit(" "),
                    RowText.Res(R.string.share_size_partial),
                ),
            ),
            ShareReceiverData.totalText(listOf(1024L, -1L)),
        )
        assertEquals(RowText.Res(R.string.share_size_unknown), ShareReceiverData.totalText(emptyList()))
    }

    @Test
    fun overviewCombinesFilesAndText() {
        val filesOnly = ShareReceiverData.overview(2, listOf(1024L, 1024L), "")
        assertEquals(
            RowText.Join(
                listOf(
                    RowText.Res(R.string.share_overview_files, listOf<Any>(2)),
                    RowText.Lit(" · "),
                    RowText.Lit(ShareIntake.humanSize(2048L)),
                ),
            ),
            filesOnly,
        )
        val withText = ShareReceiverData.overview(1, listOf(1024L), "看看这个")
        assertTrue(withText is RowText.Join)
        val parts = (withText as RowText.Join).parts
        assertEquals(RowText.Res(R.string.ui_text), parts[parts.size - 2])
        // 资源结尾空格会被 aapt 裁掉,代码里补分隔空格
        assertEquals(
            RowText.Lit(" " + ShareIntake.snippet("看看这个", 30)),
            parts[parts.size - 1],
        )
        // 只有文字时也不该出现「0 个文件」
        val textOnly = ShareReceiverData.overview(0, emptyList(), "只发一句话")
        assertEquals(
            RowText.Join(
                listOf(
                    RowText.Res(R.string.ui_text),
                    RowText.Lit(" " + ShareIntake.snippet("只发一句话", 30)),
                ),
            ),
            textOnly,
        )
        assertEquals(
            RowText.Res(R.string.ui_nothing_to_share),
            ShareReceiverData.overview(0, emptyList(), ""),
        )
    }

    // ------------------------------------------------------------ 进度文案

    @Test
    fun progressLabelCarriesIndexTotalAndName() {
        assertEquals(
            RowText.Res(R.string.share_upload_progress, listOf<Any>(2, 3, "clip.mp4")),
            ShareReceiverData.progressLabel(index = 2, count = 3, name = "clip.mp4"),
        )
    }

    @Test
    fun bytesAndFractionNeedKnownTotal() {
        assertNull(ShareReceiverData.bytesText(0L, 0L, 0L))
        assertNull(ShareReceiverData.bytesText(0L, 0L, -1L))
        assertNull(ShareReceiverData.fraction(0L, 0L, 0L))
        assertEquals(
            RowText.Res(
                R.string.share_bytes_progress,
                listOf<Any>(
                    ShareIntake.humanSize(4_200_000L),
                    ShareIntake.humanSize(10_000_000L),
                ),
            ),
            ShareReceiverData.bytesText(3_000_000L, 1_200_000L, 10_000_000L),
        )
        assertEquals(0.42f, ShareReceiverData.fraction(3_000_000L, 1_200_000L, 10_000_000L)!!, 0.0001f)
        assertEquals(0f, ShareReceiverData.fraction(0L, 0L, 10L)!!, 0.0001f)
        // 超量(服务端返回的 sent 偶尔大于总量)要夹住,不能画到进度条外面
        assertEquals(1f, ShareReceiverData.fraction(9L, 9L, 10L)!!, 0.0001f)
    }

    // ------------------------------------------------------------ 选项文案

    @Test
    fun ctaAndTargetHintsFollowSelection() {
        assertEquals(RowText.Res(R.string.ui_send_to_space), ShareReceiverData.ctaText(ShareTarget.SPACE))
        assertEquals(RowText.Res(R.string.ui_upload_to_library), ShareReceiverData.ctaText(ShareTarget.STORAGE))

        assertEquals(
            RowText.Res(R.string.ui_send_to_the_space_of),
            ShareReceiverData.spaceHint(files = 0, text = "hi"),
        )
        assertEquals(
            RowText.Res(R.string.ui_upload_files_and_merge_them),
            ShareReceiverData.spaceHint(files = 2, text = ""),
        )
        assertEquals(
            RowText.Res(R.string.ui_upload_files_with_this_text),
            ShareReceiverData.spaceHint(files = 2, text = "hi"),
        )
        assertEquals(
            RowText.Res(R.string.ui_add_to_background_upload_queue),
            ShareReceiverData.storageHint(""),
        )
        assertEquals(
            RowText.Res(R.string.ui_upload_files_only_the_text),
            ShareReceiverData.storageHint("hi"),
        )
    }

    // ------------------------------------------------------------ 状态机

    private fun readyState() = ShareReceiverState(
        initialFiles = ShareReceiverData.fileRows(
            listOf(
                file(uri = "content://1", name = "a.jpg", mime = "image/jpeg", size = 1024L),
                file(uri = "content://2", name = "b.mp4", mime = "video/mp4", size = -1L),
            ),
        ),
        text = "",
    )

    @Test
    fun removingFilesUpdatesOverviewAndCanStart() {
        val state = readyState()
        assertEquals(2, state.files.size)
        assertTrue(state.canStart)
        state.removeFile("content://1")
        assertEquals(listOf("b.mp4"), state.files.map { it.name })
        assertEquals(1, state.shareFiles().size)
        state.removeFile("content://2")
        assertFalse(state.canStart)
        assertNotNull(state.overview) // 空列表也要有可渲染文案
        assertEquals(RowText.Res(R.string.ui_nothing_to_share), state.overview)
    }

    @Test
    fun progressIsOnlyAppliedWhileWorking() {
        val state = readyState()
        val initial = state.label
        state.progress(RowText.Lit("stray"), 0.5f, null)
        assertEquals(initial, state.label)
        assertNull(state.fraction)

        state.beginWorking(ShareReceiverData.progressLabel(1, 2, "a.jpg"))
        assertEquals(SharePhase.WORKING, state.phase)
        assertEquals(RowText.Res(R.string.share_upload_progress, listOf<Any>(1, 2, "a.jpg")), state.label)
        state.progress(RowText.Lit("half"), 0.5f, RowText.Lit("1 KB / 2 KB"))
        assertEquals(RowText.Lit("half"), state.label)
        assertEquals(0.5f, state.fraction!!, 0.0001f)
        assertEquals(RowText.Lit("1 KB / 2 KB"), state.bytes)
    }

    @Test
    fun failThenRetryReturnsToReadyForAnotherAttempt() {
        val state = readyState()
        state.selectTarget(ShareTarget.STORAGE)
        state.applyDir("/lib1/share")
        state.beginWorking()
        state.progress(RowText.Lit("uploading"), 0.3f, null)
        state.fail("connection reset")

        assertEquals(SharePhase.ERROR, state.phase)
        assertEquals("connection reset", state.error)
        // 重试回到待发送态,清掉上一次的进度,但保留目标与目录
        state.backToReady()
        assertEquals(SharePhase.READY, state.phase)
        assertEquals("", state.error)
        assertNull(state.fraction)
        assertNull(state.bytes)
        assertEquals(ShareTarget.STORAGE, state.target)
        assertEquals("/lib1/share", state.dir)
        assertTrue(state.canStart)
        // 目标选择只允许在待发送态改
        state.beginWorking()
        state.selectTarget(ShareTarget.SPACE)
        assertEquals(ShareTarget.STORAGE, state.target)
    }

    @Test
    fun backDuringUploadAsksBeforeCancelling() {
        val state = readyState()
        // 待发送态按返回不弹确认(直接结束页面)
        state.askCancel()
        assertFalse(state.confirmCancel)

        state.beginWorking()
        state.askCancel()
        assertTrue(state.confirmCancel)
        // 「继续上传」只关确认框,状态不变
        state.dismissCancel()
        assertFalse(state.confirmCancel)
        assertEquals(SharePhase.WORKING, state.phase)

        // 确认取消 → 回到待发送态,确认框不会残留
        state.askCancel()
        state.backToReady()
        assertEquals(SharePhase.READY, state.phase)
        assertFalse(state.confirmCancel)
    }

    @Test
    fun loginRequirementAndDirLoadingAreExposed() {
        val state = readyState()
        assertFalse(state.loginRequired)
        state.requireLogin()
        assertTrue(state.loginRequired)

        assertFalse(state.dirLoading)
        state.markDirLoading()
        assertTrue(state.dirLoading)
        state.applyDir("/lib2/inbox")
        assertEquals("/lib2/inbox", state.dir)
        assertFalse(state.dirLoading)
    }
}