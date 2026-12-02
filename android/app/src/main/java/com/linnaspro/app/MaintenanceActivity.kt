package com.linnaspro.app

import android.content.Intent
import android.widget.EditText
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** v1.7.0 维护与索引:回收站保留期 / 转码缓存上限设置、立即清理、重建媒体索引。 */
class MaintenanceActivity : ScreenScaffold() {

    private var settings: JSONObject? = null

    override fun title() = getString(R.string.maint_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.maint_storage_analysis)) { startActivity(Intent(this, StorageActivity::class.java)) }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        load()
    }

    private fun load() {
        clearContent()
        addLoading()
        lifecycleScope.launch {
            val info = try {
                withContext(Dispatchers.IO) { client.settingsInfo() }
            } catch (e: Exception) {
                clearContent()
                addEmptyState(getString(R.string.read_failed_title), e.message ?: getString(R.string.maint_read_failed_body))
                return@launch
            }
            settings = info
            val idx = try {
                withContext(Dispatchers.IO) { client.indexStatus() }
            } catch (_: Exception) {
                null
            }
            val contentStatus = try {
                withContext(Dispatchers.IO) { client.contentStatus() }
            } catch (_: Exception) {
                null
            }
            clearContent()

            // ---- 索引状态 ----
            addSectionHeader(getString(R.string.maint_section_index_status))
            addCard { card ->
                card.addView(
                    ScreenUi.cardHeader(
                        this@MaintenanceActivity,
                        R.drawable.ic_index,
                        getString(R.string.maint_media_index),
                        if (idx == null) getString(R.string.maint_disabled) else getString(R.string.maint_enabled_hint),
                    ),
                )
                if (idx == null) {
                    card.addView(
                        ScreenUi.text(this@MaintenanceActivity, getString(R.string.maint_index_disabled), R.dimen.text_sm, R.attr.lTextDim).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            )
                        },
                    )
                } else {
                    val stats = idx.optJSONObject("stats") ?: idx
                    val scanning = idx.optBoolean("scanning")
                    addKeyValue(card, getString(R.string.label_status), if (scanning) getString(R.string.maint_state_scanning) else getString(R.string.maint_state_idle))
                    addKeyValue(card, getString(R.string.maint_indexed_files), idx.optInt("fileCount").toString())
                    val last = idx.optLong("lastScan")
                    addKeyValue(card, getString(R.string.maint_last_scan), if (last > 0) formatTs(last) else getString(R.string.maint_none))
                    addKeyValue(
                        card,
                        getString(R.string.maint_media_kinds),
                        getString(R.string.maint_media_counts, stats.optInt("video"), stats.optInt("image"), stats.optInt("audio")),
                    )
                    val note = idx.optString("note")
                    if (note.isNotBlank()) {
                        card.addView(
                            ScreenUi.text(this@MaintenanceActivity, note, R.dimen.text_caption, R.attr.lTextDim).apply {
                                setPadding(0, dp(8), 0, 0)
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                )
                            },
                        )
                    }
                    // 正文索引:供「内容搜索」使用,展示完成/排队/跳过/失败统计。
                    if (contentStatus != null) {
                        addKeyValue(
                            card,
                            getString(R.string.maint_content_index),
                            if (!contentStatus.optBoolean("enabled")) getString(R.string.maint_not_enabled)
                            else getString(
                                R.string.maint_content_stats,
                                contentStatus.optLong("done"),
                                contentStatus.optInt("queued"),
                                contentStatus.optLong("skipped"),
                                contentStatus.optLong("failed"),
                            ),
                        )
                        val contentErr = contentStatus.optString("lastError")
                        if (contentErr.isNotBlank()) {
                            card.addView(
                                ScreenUi.text(this@MaintenanceActivity, getString(R.string.maint_last_error, contentErr), R.dimen.text_caption, R.attr.lDanger).apply {
                                    setPadding(0, dp(6), 0, 0)
                                },
                            )
                        }
                    }
                }
            }

            // ---- 清理 ----
            addSectionHeader(getString(R.string.maint_section_cleanup))
            addCard { card ->
                card.addView(
                    ScreenUi.cardHeader(
                        this@MaintenanceActivity,
                        R.drawable.ic_sweep,
                        getString(R.string.maint_trash_cache),
                        getString(R.string.maint_trash_cache_summary, info.optInt("trashRetentionDays"), info.optInt("transcodeCacheMB")),
                    ),
                )
                card.addView(
                    ScreenUi.tonalButton(this@MaintenanceActivity, getString(R.string.maint_clean_now)) { doCleanup() }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(44),
                        ).apply { topMargin = dp(12) }
                    },
                )
            }

            // ---- 设置 ----
            addSectionHeader(getString(R.string.maint_section_settings))
            addCard { card ->
                card.addView(
                    ScreenUi.cardHeader(
                        this@MaintenanceActivity,
                        R.drawable.ic_gear,
                        getString(R.string.maint_retention_cache),
                        getString(R.string.maint_take_effect),
                    ),
                )
                card.addView(
                    ScreenUi.tonalButton(this@MaintenanceActivity, getString(R.string.maint_edit_limits)) { showSettingsDialog() }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(44),
                        ).apply { topMargin = dp(12) }
                    },
                )
            }

            addSectionHeader(getString(R.string.maint_section_index))
            addCard { card ->
                card.addView(
                    ScreenUi.cardHeader(
                        this@MaintenanceActivity,
                        R.drawable.ic_index,
                        getString(R.string.maint_media_index),
                        getString(R.string.maint_rebuild_desc),
                    ),
                )
                card.addView(
                    ScreenUi.primaryButton(this@MaintenanceActivity, getString(R.string.maint_rebuild)) { doReindex() }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(44),
                        ).apply { topMargin = dp(12) }
                    },
                )
            }
        }
    }

    private fun showSettingsDialog() {
        val base = settings ?: run { toast(getString(R.string.maint_not_loaded)); return }
        val sheet = Sheet(this, getString(R.string.maint_settings_title))
        sheet.input(getString(R.string.maint_retention_hint), base.optInt("trashRetentionDays").toString())
        sheet.input(getString(R.string.maint_cache_hint), base.optInt("transcodeCacheMB").toString())
        sheet.primary(getString(R.string.action_save)) {
            val days = sheet.value(0).toIntOrNull()
            val cache = sheet.value(1).toIntOrNull()
            if (days == null || cache == null) {
                sheet.inputView(0)?.error = getString(R.string.maint_number_required)
                toast(getString(R.string.maint_number_required))
                return@primary
            }
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        client.settingsUpdate(
                            mapOf("trashRetentionDays" to days, "transcodeCacheMB" to cache),
                        )
                    }
                    sheet.dismiss()
                    toast(getString(R.string.state_saved))
                    load()
                } catch (e: Exception) { toast(getString(R.string.save_failed, e.message ?: "")) }
            }
        }
        sheet.tonal(getString(R.string.action_cancel)) { sheet.dismiss() }
        sheet.show()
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
                toast(getString(R.string.maint_cleanup_failed, e.message ?: ""))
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
                toast(getString(R.string.maint_reindex_failed, e.message ?: ""))
            }
        }
    }
}
