package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.offline.OfflineCacheRow
import com.linnaspro.app.ui.offline.OfflineCacheScreen
import com.linnaspro.app.ui.offline.OfflineCacheState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 二级页:离线缓存的容量、下载设置与下载队列。
 *
 * 队列状态来自 [OfflineDownloader.tasks],持久化落在 Room 的 offline 表里,
 * 所以杀进程/断电后重新进入本页仍能看到「排队/暂停/失败」的原样状态。
 */
class OfflineCacheActivity : ComponentActivity() {

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, OfflineCacheActivity::class.java))
        }
    }

    private val state = OfflineCacheState()

    private val downloadTreeLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                contentResolver.takePersistableUriPermission(uri, flags)
                UiPrefs.setDownloadTree(this, uri.toString())
                UiPrefs.setDownloadTreeName(this, queryTreeName(uri))
                refresh()
                Snack.show(getString(R.string.prefs_saved_to, state.dirName))
            } catch (e: Exception) {
                Snack.show(getString(R.string.prefs_dir_failed, ErrorText.reason(applicationContext, e)))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        refresh()
        setContent {
            LinNasTheme {
                OfflineCacheScreen(
                    state = state,
                    onBack = { finish() },
                    onPickDir = { downloadTreeLauncher.launch(null) },
                    onDelete = { row ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.cancel(this@OfflineCacheActivity, row.vpath) }
                            refresh()
                        }
                    },
                    onClearAll = {
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                OfflineDownloader.pauseAll(this@OfflineCacheActivity)
                                OfflineStore.clearAll(this@OfflineCacheActivity)
                            }
                            refresh()
                        }
                    },
                    onPause = { row ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.pause(this@OfflineCacheActivity, row.vpath) }
                            refresh()
                        }
                    },
                    onResume = { row ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.resume(this@OfflineCacheActivity, row.vpath) }
                            refresh()
                        }
                    },
                    onRetry = { row ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.retry(this@OfflineCacheActivity, row.vpath) }
                            refresh()
                        }
                    },
                    onCancel = { row ->
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.cancel(this@OfflineCacheActivity, row.vpath) }
                            refresh()
                        }
                    },
                    onPauseAll = {
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.pauseAll(this@OfflineCacheActivity) }
                            refresh()
                        }
                    },
                    onResumeAll = {
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.resumeAll(this@OfflineCacheActivity) }
                            refresh()
                        }
                    },
                    onSaveLimit = { mb ->
                        UiPrefs.setOfflineLimitMb(this, mb)
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.enforceLimit(this@OfflineCacheActivity) }
                            refresh()
                        }
                    },
                    onWifiOnlyChange = { enabled ->
                        UiPrefs.setOfflineWifiOnly(this, enabled)
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { OfflineDownloader.onNetworkPrefsChanged(this@OfflineCacheActivity) }
                            refresh()
                        }
                    },
                    onAutoCleanChange = { enabled ->
                        UiPrefs.setOfflineAutoClean(this, enabled)
                        if (enabled) {
                            lifecycleScope.launch {
                                withContext(Dispatchers.IO) { OfflineDownloader.enforceLimit(this@OfflineCacheActivity) }
                                refresh()
                            }
                        } else {
                            refresh()
                        }
                    },
                )
            }
        }
        // E1：轮询间隔 1s → 2s，且采集放 IO 线程、内容未变化时一帧不写状态。
        // 下载进度（0-100%）本来就不是逐帧动画，2s 完全够用；页面不可见时自动停，避免后台空转。
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    refreshOffMain()
                    delay(2000L)
                }
            }
        }
    }

    /** 把队列 + 容量 + 偏好汇总到 UI 状态里（B5 起采集统一放 IO，主线程只应用一帧）。 */
    private fun refresh() {
        lifecycleScope.launch { refreshOffMain() }
    }

    /**
     * E1：轮询专用刷新——采集（两次 Room 查询 + 偏好读取 + 行文案格式化）挪到 IO 线程，
     * 回主线程只做一次判等赋值，不再在主线程每秒跑 runBlocking Room 查询。
     */
    private suspend fun refreshOffMain() =
        applyFrame(withContext(Dispatchers.IO) { collectFrame() })

    /** 采集当前帧的全部展示数据；不读写 Compose 状态，可以放在线程池上跑。 */
    private fun collectFrame(): Frame {
        val tasks = OfflineDownloader.tasks(this)
        val doneBytes = tasks.filter { it.state == OfflineDownloader.State.DONE }.sumOf { it.size }
        return Frame(
            dirName = UiPrefs.downloadTreeName(this).ifBlank { getString(R.string.download_dir_default) },
            filesCount = tasks.size.toString(),
            activeCount = tasks.count {
                it.state == OfflineDownloader.State.RUNNING || it.state == OfflineDownloader.State.QUEUED
            }.toString(),
            sizeText = Formatter.formatShortFileSize(this, doneBytes),
            usedBytes = OfflineStore.usedBytes(this),
            limitMb = UiPrefs.offlineLimitMb(this),
            wifiOnly = UiPrefs.offlineWifiOnly(this),
            autoClean = UiPrefs.offlineAutoClean(this),
            files = tasks.map { task -> task.toRow() },
        )
    }

    /** 把一帧写进 UI 状态；逐字段判等，内容真变了才写（不写就不会触发整页重组）。 */
    private fun applyFrame(frame: Frame) {
        if (frame.files != state.files) state.files = frame.files
        if (frame.dirName != state.dirName) state.dirName = frame.dirName
        if (frame.filesCount != state.filesCount) state.filesCount = frame.filesCount
        if (frame.activeCount != state.activeCount) state.activeCount = frame.activeCount
        if (frame.sizeText != state.sizeText) state.sizeText = frame.sizeText
        if (frame.usedBytes != state.usedBytes) state.usedBytes = frame.usedBytes
        if (frame.limitMb != state.limitMb) state.limitMb = frame.limitMb
        if (frame.wifiOnly != state.wifiOnly) state.wifiOnly = frame.wifiOnly
        if (frame.autoClean != state.autoClean) state.autoClean = frame.autoClean
    }

    private data class Frame(
        val dirName: String,
        val filesCount: String,
        val activeCount: String,
        val sizeText: String,
        val usedBytes: Long,
        val limitMb: Int,
        val wifiOnly: Boolean,
        val autoClean: Boolean,
        val files: List<OfflineCacheRow>,
    )

    private fun OfflineDownloader.OfflineTask.toRow(): OfflineCacheRow {
        val task = this
        val statusText = when (task.state) {
            OfflineDownloader.State.QUEUED -> getString(R.string.offline_status_queued)
            OfflineDownloader.State.RUNNING -> getString(R.string.offline_status_downloading)
            OfflineDownloader.State.PAUSED -> getString(R.string.offline_status_paused)
            OfflineDownloader.State.DONE -> getString(R.string.offline_status_done)
            OfflineDownloader.State.FAILED -> getString(R.string.offline_status_failed)
        }
        val sizeText = Formatter.formatShortFileSize(this@OfflineCacheActivity, task.size.coerceAtLeast(0L))
        val subtitle = if (task.state == OfflineDownloader.State.FAILED && task.error.isNotBlank()) {
            "$sizeText · $statusText · ${task.error}"
        } else {
            "$sizeText · $statusText"
        }
        val percent = task.progress.coerceIn(0, 100)
        val running = task.state == OfflineDownloader.State.RUNNING
        val paused = task.state == OfflineDownloader.State.PAUSED
        return OfflineCacheRow(
            vpath = task.vpath,
            title = task.name.ifBlank { task.vpath.substringAfterLast('/') },
            subtitle = subtitle,
            trailing = if (running || paused) "$percent%" else "",
            progress = if (running) percent / 100f else null,
            state = task.state,
        )
    }

    private fun queryTreeName(uri: Uri): String = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        } ?: uri.lastPathSegment ?: getString(R.string.download_dir_default)
    } catch (_: Exception) {
        uri.lastPathSegment ?: getString(R.string.download_dir_default)
    }
}
