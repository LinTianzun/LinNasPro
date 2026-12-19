package com.linnaspro.app.ui.transfers

import com.linnaspro.app.OfflineStore
import com.linnaspro.app.R
import com.linnaspro.app.SpeedMeter
import com.linnaspro.app.TransferStore
import com.linnaspro.app.data.ServerTask
import com.linnaspro.app.transfer.UploadRows
import com.linnaspro.app.upload.UploadService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 传输页纯映射层单测:状态 → 文案、状态 → 进度 / 按钮语义、目录名回退、排序。
 *
 * 断言的是「资源 id + 格式化参数」而不是渲染后的字符串,所以不需要 Android 资源环境;
 * 这些规则与迁移前 `TransferTabController` 的渲染分支逐条对齐(文案、隐藏条件、按钮语义都不变)。
 */
class TransferUiDataTest {

    // ------------------------------------------------------------ 服务端任务

    private fun serverTask(
        state: String,
        title: String = "backup",
        kind: String = "upload",
        done: Long = 0L,
        total: Long = 0L,
        speed: Long = 0L,
        error: String = "",
    ) = ServerTask(
        id = "t1",
        kind = kind,
        state = state,
        title = title,
        totalBytes = total,
        doneBytes = done,
        speedBps = speed,
        error = error,
    )

    @Test
    fun serverRows_runningShowsPauseAndHalfProgress() {
        val row = TransferUiData.serverRows(
            listOf(serverTask(state = "running", done = 5, total = 10, speed = 1024)),
        ).single()

        assertEquals("t1", row.key)
        assertEquals(RowIcon.TRANSFER, row.icon)
        assertEquals(RowTone.PRIMARY, row.iconTone)
        assertEquals(RowTone.DIM, row.stateTone)
        assertEquals(RowText.Res(R.string.transfer_state_running), row.state)
        assertEquals(50, row.progress)
        assertTrue(row.showProgress)
        assertEquals(RowAction.PAUSE, row.action)
        assertEquals(RowText.Res(R.string.offline_action_pause), row.actionText)
        assertNull(row.clear)
        assertTrue("有速度时应显示速度", row.speedText.isNotBlank())
    }

    @Test
    fun serverRows_finishedKeepsOnlyClear() {
        val row = TransferUiData.serverRows(
            listOf(serverTask(state = "done", title = "", kind = "backup")),
            includeFinished = true,
        ).single()

        // 标题为空时回退到任务类型(迁移前的 t.title.ifBlank { t.kind })
        assertEquals("backup", row.title)
        assertNull("终态不再有主按钮", row.action)
        assertNull(row.actionText)
        assertEquals(RowAction.CLEAR, row.clear)
        assertEquals(RowText.Res(R.string.action_clear), row.clearText)
        assertEquals(100, row.progress)
        assertFalse(row.showProgress)
        assertEquals("", row.speedText)
    }

    @Test
    fun serverRows_errorIsAppendedToStateLabel() {
        val row = TransferUiData.serverRows(
            listOf(serverTask(state = "failed", error = "disk full")),
            includeFinished = true,
        ).single()

        // 迁移前是 "$stateLabel · ${t.error}":现在保持同一形状(res id + 两段参数)
        assertEquals(
            RowText.Res(
                R.string.transfer_c_state_error,
                listOf<Any>(RowText.Res(R.string.transfer_state_failed), "disk full"),
            ),
            row.state,
        )
        assertEquals(RowAction.CANCEL, row.action)
        assertEquals(RowText.Res(R.string.action_cancel), row.actionText)
        assertNull(row.clear)
    }

    // ------------------------------------------------------------ 上传队列

    /** 走真实的 `UploadRows.build`:按钮文案(暂停 / 继续 / 重试)随上游一起被验证。 */
    private fun uploadInput(state: String, sent: Long = 4200L, size: Long = 10_000L) = UploadInput(
        id = "u1",
        state = state,
        row = UploadRows.build("movie-4k.mkv", state, sent, size, SpeedMeter(), 1_000L),
    )

    @Test
    fun uploadRows_actionFollowsUploadState() {
        fun actionOf(state: String) = TransferUiData.uploadRows(listOf(uploadInput(state)))
            .single().let { it.action to it.actionText }

        assertEquals(RowAction.PAUSE to RowText.Lit("暂停"), actionOf(UploadService.ST_RUNNING))
        assertEquals(RowAction.PAUSE to RowText.Lit("暂停"), actionOf(UploadService.ST_QUEUED))
        assertEquals(RowAction.RESUME to RowText.Lit("继续"), actionOf(UploadService.ST_PAUSED))
        assertEquals(
            RowAction.RESUME to RowText.Lit("重试"),
            actionOf(UploadService.ST_FAILED + ": 网络中断"),
        )
    }

    @Test
    fun uploadRows_everyUnfinishedRowHasDelete() {
        fun rowOf(state: String) = TransferUiData.uploadRows(listOf(uploadInput(state))).single()
        for (state in listOf(
            UploadService.ST_RUNNING,
            UploadService.ST_QUEUED,
            UploadService.ST_PAUSED,
            UploadService.ST_FAILED + ": 网络中断",
            UploadService.ST_CANCELLED,
        )) {
            val row = rowOf(state)
            assertEquals("上传行要有删除按钮: $state", RowAction.DELETE, row.clear)
            assertEquals(RowText.Res(R.string.action_delete), row.clearText)
        }
        // 已取消不再显示「取消」主按钮,只留删除
        assertNull(rowOf(UploadService.ST_CANCELLED).action)
    }

    @Test
    fun uploadRows_doneRowKeepsOnlyClear() {
        val row = TransferUiData.uploadRows(
            listOf(uploadInput(state = UploadService.ST_DONE)),
        ).single()

        assertEquals("u1", row.key)
        assertEquals("movie-4k.mkv", row.title)
        assertEquals(RowIcon.DOWNLOAD, row.icon)
        assertEquals(RowTone.PRIMARY, row.iconTone)
        assertEquals(RowTone.DIM, row.stateTone)
        // 完成态由 UploadRows 给出「已完成」+ pct 100 / 无进度条 / 无主按钮
        assertEquals(RowText.Lit("已完成"), row.state)
        assertEquals(100, row.progress)
        assertFalse(row.showProgress)
        assertNull(row.action)
        assertNull(row.actionText)
        assertEquals(RowAction.CLEAR, row.clear)
        assertEquals(RowText.Res(R.string.action_clear), row.clearText)
    }

    // ------------------------------------------------------------ 离线缓存

    private fun offline(
        status: String,
        bytes: Long = 0L,
        size: Long = 1000L,
        msg: String = "",
        savedUri: String = "",
    ) = OfflineStore.Item(
        vpath = "/lib1/a.mp4",
        name = "a.mp4",
        size = size,
        bytes = bytes,
        status = status,
        msg = msg,
        savedUri = savedUri,
    )

    @Test
    fun offlineRows_doneOpensAndCanSaveAs() {
        val row = TransferUiData.offlineRows(
            listOf(offline(OfflineStore.ST_DONE, bytes = 1000L)),
            speeds = listOf("0 KB/s"),
            treeName = "",
        ).single()

        assertEquals("/lib1/a.mp4", row.key)
        assertEquals(RowText.Res(R.string.ui_cached_playable_only_in_this), row.state)
        assertEquals(RowTone.SUCCESS, row.stateTone)
        // 离线段图标是灰的(迁移前 lTextDim),状态文字才按语义着色
        assertEquals(RowTone.DIM, row.iconTone)
        assertFalse("完成态隐藏进度条", row.showProgress)
        assertEquals(100, row.progress)
        assertEquals(RowAction.OPEN, row.action)
        assertEquals(RowText.Res(R.string.ui_open), row.actionText)
        assertEquals("完成且还没另存过 → 显示「另存」", RowAction.SAVE_AS, row.secondary)
        assertEquals(RowText.Res(R.string.transfer_save_as), row.secondaryText)
        assertEquals(RowAction.REMOVE, row.clear)
        assertEquals(RowText.Res(R.string.transfer_c_remove), row.clearText)
        assertEquals(RowAction.REMOVE, row.longPress)
    }

    @Test
    fun offlineRows_savedDoneUsesFolderNameAndHidesSaveAs() {
        val row = TransferUiData.offlineRows(
            listOf(offline(OfflineStore.ST_DONE, bytes = 1000L, savedUri = "content://tree/1")),
            speeds = listOf(""),
            treeName = "Download",
        ).single()

        assertEquals(
            RowText.Res(R.string.transfer_c_cached_saved, listOf<Any>(RowText.Lit("Download"))),
            row.state,
        )
        assertNull("已经另存过就不再显示「另存」", row.secondary)
        assertNull(row.secondaryText)
        assertEquals(RowText.Res(R.string.transfer_c_remove), row.clearText)
    }

    @Test
    fun offlineRows_blankTreeNameFallsBackToDefaultDir() {
        val row = TransferUiData.offlineRows(
            listOf(offline(OfflineStore.ST_DONE, bytes = 1000L, savedUri = "content://tree/1")),
            speeds = listOf(""),
            treeName = "",
        ).single()

        assertEquals(
            RowText.Res(
                R.string.transfer_c_cached_saved,
                listOf<Any>(RowText.Res(R.string.download_dir_default)),
            ),
            row.state,
        )
    }

    @Test
    fun offlineRows_progressingAndFailedStates() {
        val rows = TransferUiData.offlineRows(
            listOf(
                offline(OfflineStore.ST_DOWNLOADING, bytes = 300L),
                offline(OfflineStore.ST_FAILED, msg = "timeout"),
            ),
            speeds = listOf("2.0 MB/s", ""),
            treeName = "",
        )

        val downloading = rows[0]
        assertEquals(RowText.Res(R.string.transfer_c_caching, listOf<Any>(30)), downloading.state)
        assertEquals(RowTone.PRIMARY, downloading.stateTone)
        assertEquals(30, downloading.progress)
        assertTrue(downloading.showProgress)
        assertEquals(RowAction.PAUSE, downloading.action)
        assertEquals(RowText.Res(R.string.offline_action_pause), downloading.actionText)
        assertEquals("2.0 MB/s", downloading.speedText)
        assertEquals(RowText.Res(R.string.action_cancel), downloading.clearText)

        val failed = rows[1]
        assertEquals(RowText.Res(R.string.transfer_c_failed, listOf<Any>("timeout")), failed.state)
        assertEquals(RowTone.DANGER, failed.stateTone)
        assertEquals(RowAction.RETRY, failed.action)
        assertEquals(RowText.Res(R.string.offline_action_retry), failed.actionText)
        assertEquals("", failed.speedText)
    }

    // ------------------------------------------------------------ 下载

    private fun download(
        state: String,
        total: Long = 0L,
        done: Long = 0L,
        error: String = "",
        localUri: String = "",
        kind: String = TransferStore.KIND_DOWNLOAD,
        fileName: String = "a.mkv",
    ) = TransferStore.Item(
        id = "d1",
        title = "a.mkv",
        fileName = fileName,
        kind = kind,
        total = total,
        done = done,
        state = state,
        error = error,
        localUri = localUri,
        createdAt = 0L,
    )

    @Test
    fun downloadRows_doneShowsSavedFolderAndDelete() {
        val row = TransferUiData.downloadRows(
            listOf(
                download(
                    TransferStore.ST_DONE,
                    localUri = "content://tree/1",
                    fileName = "movie.mkv",
                ),
            ),
            speeds = listOf(""),
            treeName = "Download",
        ).single()

        assertEquals(
            RowText.Join(
                listOf(
                    RowText.Res(R.string.ui_saved),
                    RowText.Lit("Download"),
                    RowText.Lit(" · movie.mkv"),
                ),
            ),
            row.state,
        )
        assertEquals(RowIcon.DOWNLOAD, row.icon)
        assertEquals(100, row.progress)
        assertFalse(row.showProgress)
        assertEquals(RowAction.OPEN, row.action)
        assertEquals(RowText.Res(R.string.ui_open), row.actionText)
        assertEquals(RowAction.DELETE, row.clear)
        assertEquals(RowText.Res(R.string.transfer_c_delete), row.clearText)
        assertEquals(RowAction.DELETE, row.longPress)
    }

    @Test
    fun downloadRows_privateFileFallsBackToAppFolder() {
        val row = TransferUiData.downloadRows(
            listOf(download(TransferStore.ST_DONE, localUri = "file:///data/app/a.mkv")),
            speeds = listOf(""),
            treeName = "Download",
        ).single()

        assertEquals(
            RowText.Join(
                listOf(
                    RowText.Res(R.string.ui_saved),
                    RowText.Res(R.string.ui_app_private_folder),
                    RowText.Lit(" · a.mkv"),
                ),
            ),
            row.state,
        )
    }

    @Test
    fun downloadRows_activeStatesKeepProgressAndDetail() {
        val detail = TransferUiData.bytesDetail(1_000_000L, 2_000_000L)
        val rows = TransferUiData.downloadRows(
            listOf(
                download(TransferStore.ST_PAUSED, total = 2_000_000L, done = 1_000_000L),
                download(TransferStore.ST_RUNNING, total = 2_000_000L, done = 1_000_000L),
                download(TransferStore.ST_QUEUED),
                download(TransferStore.ST_CANCELLED, total = 2_000_000L, done = 1_000_000L),
                download(TransferStore.ST_FAILED, error = "503"),
            ),
            speeds = listOf("", "", "", "", ""),
            treeName = "",
        )

        val paused = rows[0]
        assertEquals(
            RowText.Join(
                listOf(
                    RowText.Res(R.string.transfer_c_paused_pct, listOf<Any>(50)),
                    RowText.Lit(detail),
                ),
            ),
            paused.state,
        )
        assertEquals(50, paused.progress)
        assertTrue(paused.showProgress)
        assertEquals(RowAction.RESUME, paused.action)
        assertEquals(RowText.Res(R.string.ui_continue), paused.actionText)
        assertEquals(RowAction.CANCEL, paused.clear)

        // 进行中:百分比是字面串(和迁移前的 "${d.percent}%" 一致)
        assertEquals(
            RowText.Join(listOf(RowText.Lit("50%"), RowText.Lit(detail))),
            rows[1].state,
        )
        assertEquals(RowAction.PAUSE, rows[1].action)
        assertEquals(RowText.Res(R.string.offline_action_pause), rows[1].actionText)

        assertEquals(RowText.Res(R.string.ui_queued), rows[2].state)
        assertEquals(RowAction.PAUSE, rows[2].action)

        assertEquals(RowText.Res(R.string.ui_cancelled), rows[3].state)
        assertNull("已取消的任务没有主按钮", rows[3].action)

        assertEquals(RowText.Res(R.string.transfer_c_failed_tight, listOf<Any>("503")), rows[4].state)
        assertEquals(RowAction.RESUME, rows[4].action)
    }

    @Test
    fun downloadRows_uploadKindUsesUploadIcon() {
        val row = TransferUiData.downloadRows(
            listOf(download(TransferStore.ST_QUEUED, kind = "upload")),
            speeds = listOf(""),
            treeName = "",
        ).single()

        assertEquals(RowIcon.UPLOAD, row.icon)
    }

    // ------------------------------------------------------------ 通用

    @Test
    fun bytesDetail_hidesWhenTotalUnknown() {
        assertEquals("", TransferUiData.bytesDetail(1024L, 0L))

        val detail = TransferUiData.bytesDetail(1024L * 1024, 4L * 1024 * 1024)
        assertTrue(detail.startsWith(" · "))
        assertTrue(detail.contains(" / "))
    }

    @Test
    fun rowsKeepControllerOrder() {
        val tasks = listOf(
            serverTask(state = "running").copy(id = "a"),
            serverTask(state = "done").copy(id = "b"),
            serverTask(state = "paused").copy(id = "c"),
        )

        // 默认折叠终态(1.9.71):done 的 b 不占版面;展开时保持控制器顺序
        assertEquals(listOf("a", "c"), TransferUiData.serverRows(tasks).map { it.key })
        assertEquals(
            listOf("a", "b", "c"),
            TransferUiData.serverRows(tasks, includeFinished = true).map { it.key },
        )
    }

    @Test
    fun rowKeysAreStableAcrossCalls() {
        // 行模型是「快照」:同一份数据两次映射必须完全相等,否则 1Hz 轮询会不停写 state 引发重组
        val items = listOf(offline(OfflineStore.ST_DOWNLOADING, bytes = 300L))
        val first = TransferUiData.offlineRows(items, listOf("1.0 MB/s"), "Download")
        val second = TransferUiData.offlineRows(items, listOf("1.0 MB/s"), "Download")

        assertEquals(first, second)
    }
}
