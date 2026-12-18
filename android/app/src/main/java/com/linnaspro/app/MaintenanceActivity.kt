package com.linnaspro.app
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Intent
import android.widget.EditText
import android.widget.LinearLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection

/** v1.7.0 维护与索引:回收站保留期 / 转码缓存上限设置、立即清理、重建媒体索引。 */
class MaintenanceActivity : ScreenScaffold() {

    private var settings: JSONObject? = null
    /** A-18:维护设置弹层走 Compose。 */
    private val sheets = SheetHost(this)
    private val loadingState = mutableStateOf(false)
    private val errorState = mutableStateOf<String?>(null)
    private val indexState = mutableStateOf<JSONObject?>(null)
    private val contentState = mutableStateOf<JSONObject?>(null)

    override fun title() = getString(R.string.maint_title)

    override fun onCreateScreen() {
        composeScreen { MaintBody() }
        addHeaderAction(getString(R.string.maint_storage_analysis)) { startActivity(Intent(this, StorageActivity::class.java)) }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        load()
    }

    private fun load() {
        loadingState.value = true
        errorState.value = null
        lifecycleScope.launch {
            val info = try {
                withContext(Dispatchers.IO) { client.settingsInfo() }
            } catch (e: Exception) {
                loadingState.value = false
                ErrorText.logError(e)
                errorState.value = ErrorText.friendlyText(this@MaintenanceActivity, e, R.string.maint_read_failed_body)
                return@launch
            }
            settings = info
            val idx = try {
                withContext(Dispatchers.IO) { client.indexStatus() }
            } catch (_: Exception) {
                null
            }
            val content = try {
                withContext(Dispatchers.IO) { client.contentStatus() }
            } catch (_: Exception) {
                null
            }
            indexState.value = idx
            contentState.value = content
            loadingState.value = false
        }
    }

    @Composable
    private fun MaintBody() {
        SubColumn {
            val err = errorState.value
            if (err != null) {
                SubCard {
                    SubNote(stringResource(R.string.read_failed_title))
                    SubNote(err)
                    SubAction(stringResource(R.string.action_refresh), primary = true) { load() }
                }
                return@SubColumn
            }
            if (loadingState.value) {
                SubCard { SubNote(stringResource(R.string.vc_loading)) }
                return@SubColumn
            }
            val info = settings
            val idx = indexState.value
            SubSection(stringResource(R.string.maint_section_index_status))
            SubCard {
                SubRow(
                card = false,
                    iconRes = R.drawable.ic_index,
                    title = stringResource(R.string.maint_media_index),
                    subtitle = stringResource(if (idx == null) R.string.maint_disabled else R.string.maint_enabled_hint),
                )
                if (idx == null) {
                    SubNote(stringResource(R.string.maint_index_disabled))
                } else {
                    val stats = idx.optJSONObject("stats") ?: idx
                    SubKV(stringResource(R.string.label_status), stringResource(if (idx.optBoolean("scanning")) R.string.maint_state_scanning else R.string.maint_state_idle))
                    SubKV(stringResource(R.string.maint_indexed_files), idx.optInt("fileCount").toString())
                    SubKV(stringResource(R.string.maint_last_scan), idx.optLong("lastScan").takeIf { it > 0 }?.let { formatTs(it) } ?: stringResource(R.string.maint_none))
                    SubKV(
                        stringResource(R.string.maint_media_kinds),
                        getString(R.string.maint_media_counts, stats.optInt("video"), stats.optInt("image"), stats.optInt("audio")),
                    )
                    idx.optString("note").takeIf { it.isNotBlank() }?.let { SubNote(it) }
                }
            }
            val content = contentState.value
            if (idx != null && content != null) {
                SubSection(stringResource(R.string.maint_content_index))
                SubCard {
                    if (!content.optBoolean("enabled")) {
                        SubNote(stringResource(R.string.maint_not_enabled))
                    } else {
                        SubKV(
                            stringResource(R.string.maint_content_index),
                            getString(
                                R.string.maint_content_stats,
                                content.optLong("done"),
                                content.optInt("queued"),
                                content.optLong("skipped"),
                                content.optLong("failed"),
                            ),
                        )
                        content.optString("lastError").takeIf { it.isNotBlank() }?.let {
                            SubNote(getString(R.string.maint_last_error, it))
                        }
                    }
                }
            }
            SubSection(stringResource(R.string.maint_section_cleanup))
            SubCard {
                SubRow(
                card = false,
                    iconRes = R.drawable.ic_sweep,
                    title = stringResource(R.string.maint_trash_cache),
                    subtitle = info?.let { getString(R.string.maint_trash_cache_summary, it.optInt("trashRetentionDays"), it.optInt("transcodeCacheMB")) }.orEmpty(),
                )
                SubAction(stringResource(R.string.maint_clean_now), primary = true) { doCleanup() }
            }
            SubSection(stringResource(R.string.maint_section_settings))
            SubCard {
                SubRow(
                card = false,
                    iconRes = R.drawable.ic_gear,
                    title = stringResource(R.string.maint_retention_cache),
                    subtitle = stringResource(R.string.maint_take_effect),
                )
                SubAction(stringResource(R.string.maint_edit_limits)) { showSettingsDialog() }
            }
            SubSection(stringResource(R.string.maint_section_index))
            SubCard {
                SubRow(
                card = false,
                    iconRes = R.drawable.ic_index,
                    title = stringResource(R.string.maint_media_index),
                    subtitle = stringResource(R.string.maint_rebuild_desc),
                )
                SubAction(stringResource(R.string.maint_rebuild), primary = true) { doReindex() }
            }
        }
    }

    private fun showSettingsDialog() {
        val base = settings ?: run { toast(getString(R.string.maint_not_loaded)); return }
        sheets.show {
            FormSheet(
                FormSheetState(
                    title = getString(R.string.maint_settings_title),
                    fields = listOf(
                        FormField(
                            hint = getString(R.string.maint_retention_hint),
                            initial = base.optInt("trashRetentionDays").toString(),
                            numeric = true,
                        ),
                        FormField(
                            hint = getString(R.string.maint_cache_hint),
                            initial = base.optInt("transcodeCacheMB").toString(),
                            numeric = true,
                        ),
                    ),
                    validate = { values, _ ->
                        if (values[0].toIntOrNull() == null || values[1].toIntOrNull() == null) {
                            getString(R.string.maint_number_required)
                        } else {
                            null
                        }
                    },
                    actions = listOf(
                        FormAction(getString(R.string.action_save), FormActionStyle.Primary) { values, _ ->
                            val days = values[0].toIntOrNull() ?: 0
                            val cache = values[1].toIntOrNull() ?: 0
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        client.settingsUpdate(
                                            mapOf("trashRetentionDays" to days, "transcodeCacheMB" to cache),
                                        )
                                    }
                                    toast(getString(R.string.state_saved))
                                    load()
                                } catch (e: Exception) {
                                    ErrorText.logError(e)
                                    toast(ErrorText.friendlyText(this@MaintenanceActivity, e, R.string.err_generic))
                                }
                            }
                        },
                        FormAction(getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ ->
                            sheets.dismiss()
                        },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun doCleanup() {
        lifecycleScope.launch {
            try {
                val r = withContext(Dispatchers.IO) { client.maintenanceCleanup() }
                toast(
                    getString(
                        R.string.maint_cleanup_done,
                        r.optInt("trashRemoved"),
                        r.optInt("transcodeRemoved"),
                        "%.1f".format(r.optDouble("freedMB")),
                    ),
                )
                load()
            } catch (e: Exception) {
                ErrorText.logError(e)
                toast(ErrorText.friendlyText(this@MaintenanceActivity, e, R.string.err_generic))
            }
        }
    }

    private fun doReindex() {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.reindex() }
                toast(getString(R.string.maint_reindex_started))
                load()
            } catch (e: Exception) {
                ErrorText.logError(e)
                toast(ErrorText.friendlyText(this@MaintenanceActivity, e, R.string.err_generic))
            }
        }
    }
}
