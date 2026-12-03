package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.widget.Toast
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
                Toast.makeText(this, getString(R.string.prefs_saved_to, state.dirName), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.prefs_dir_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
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
                        OfflineDownloader.cancel(this, row.vpath)
                        refresh()
                    },
                    onClearAll = {
                        OfflineDownloader.pauseAll(this)
                        OfflineStore.clearAll(this)
                        refresh()
                    },
                    onPause = { row ->
                        OfflineDownloader.pause(this, row.vpath)
                        refresh()
                    },
                    onResume = { row ->
                        lifecycleScope.launch {
                            OfflineDownloader.resume(this@OfflineCacheActivity, row.vpath)
                            refresh()
                        }
                    },
                    onRetry = { row ->
                        lifecycleScope.launch {
                            OfflineDownloader.retry(this@OfflineCacheActivity, row.vpath)
                            refresh()
                        }
                    },
                    onCancel = { row ->
                        OfflineDownloader.cancel(this, row.vpath)
                        refresh()
                    },
                    onPauseAll = {
                        OfflineDownloader.pauseAll(this)
                        refresh()
                    },
                    onResumeAll = {
                        OfflineDownloader.resumeAll(this)
                        refresh()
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
                        OfflineDownloader.onNetworkPrefsChanged(this)
                        refresh()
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
        // 下载进度每秒刷新一次;页面不可见时自动停,避免后台空转。
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    refresh()
                    delay(1000L)
                }
            }
        }
    }

    /** 把队列 + 容量 + 偏好汇总到 UI 状态里。 */
    private fun refresh() {
        val tasks = OfflineDownloader.tasks(this)
        state.dirName = UiPrefs.downloadTreeName(this).ifBlank { getString(R.string.download_dir_default) }
        state.filesCount = tasks.size.toString()
        state.activeCount = tasks.count {
            it.state == OfflineDownloader.State.RUNNING || it.state == OfflineDownloader.State.QUEUED
        }.toString()
        val doneBytes = tasks.filter { it.state == OfflineDownloader.State.DONE }.sumOf { it.size }
        state.sizeText = Formatter.formatShortFileSize(this, doneBytes)
        state.usedBytes = OfflineStore.usedBytes(this)
        state.limitMb = UiPrefs.offlineLimitMb(this)
        state.wifiOnly = UiPrefs.offlineWifiOnly(this)
        state.autoClean = UiPrefs.offlineAutoClean(this)
        state.files = tasks.map { task -> task.toRow() }
    }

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