package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.offline.OfflineCacheRow
import com.linnaspro.app.ui.offline.OfflineCacheScreen
import com.linnaspro.app.ui.offline.OfflineCacheState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Merged page: offline cache list + "download location" picker (no longer jumps to the transfers tab). */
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
                state.dirName = UiPrefs.downloadTreeName(this)
                Toast.makeText(this, getString(R.string.prefs_saved_to, state.dirName), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.prefs_dir_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        load()
        setContent {
            LinNasTheme {
                OfflineCacheScreen(
                    state = state,
                    onBack = { finish() },
                    onPickDir = { downloadTreeLauncher.launch(null) },
                    onDelete = { row ->
                        OfflineStore.remove(this, row.vpath)
                        load()
                    },
                    onClearAll = {
                        OfflineStore.clearAll(this)
                        load()
                    },
                )
            }
        }
    }

    private fun load() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                runCatching { OfflineStore.all(this@OfflineCacheActivity) }.getOrDefault(emptyList())
            }
            state.dirName = UiPrefs.downloadTreeName(this@OfflineCacheActivity)
                .ifBlank { getString(R.string.download_dir_default) }
            state.filesCount = items.size
            state.activeCount = items.count { it.status == OfflineStore.ST_DOWNLOADING }
            val doneBytes = items.filter { it.status == OfflineStore.ST_DONE }.sumOf { it.size }
            state.sizeText = android.text.format.Formatter.formatShortFileSize(this@OfflineCacheActivity, doneBytes)
            state.files = items.map { item ->
                val statusText = when (item.status) {
                    OfflineStore.ST_DONE -> getString(R.string.offline_status_done)
                    OfflineStore.ST_DOWNLOADING -> getString(R.string.offline_status_downloading)
                    OfflineStore.ST_PAUSED -> getString(R.string.offline_status_paused)
                    else -> getString(R.string.offline_status_failed)
                }
                val size = android.text.format.Formatter.formatShortFileSize(
                    this@OfflineCacheActivity,
                    if (item.size > 0) item.size else item.bytes,
                )
                val percent = item.percent
                OfflineCacheRow(
                    vpath = item.vpath,
                    title = item.name.ifBlank { item.vpath.substringAfterLast('/') },
                    subtitle = "$size · " + statusText,
                    trailing = if (item.status == OfflineStore.ST_DONE) "" else "$percent%",
                    progress = if (item.status == OfflineStore.ST_DONE) null else percent / 100f,
                    failed = item.status != OfflineStore.ST_DONE && item.status != OfflineStore.ST_DOWNLOADING &&
                        item.status != OfflineStore.ST_PAUSED,
                )
            }
        }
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
