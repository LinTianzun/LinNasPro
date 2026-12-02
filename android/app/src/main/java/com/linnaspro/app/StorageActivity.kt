package com.linnaspro.app

import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.domain.SettingsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 存储分析(只读):占用概览 / 大文件 Top / 重复文件扫描状态与结果 /
 * 校验巡检状态与历史 / 自动整理规则与作业(仅管理员可见)。
 *
 * 这里只做查看与「触发只读扫描」;删除、执行整理等破坏性操作仍走 Web 管理端。
 */
class StorageActivity : ScreenScaffold() {

    private var dupScanning = false

    private val canOrganize: Boolean
        get() = SettingsState.canAdmin(ServerConfig.multiUser, ServerConfig.sessionRole)

    override fun title() = getString(R.string.storage_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        load()
    }

    private fun load() {
        clearContent()
        addLoading()
        lifecycleScope.launch {
            val summary = fetch { client.storageSummary() }
            val disks = fetch { client.disksHealth() }
            val large = fetch { client.storageLarge(20, 100) }
            val dup = fetch { client.duplicateStatus() }
            val patrol = fetch { client.patrolStatus() }
            val history = fetch { client.patrolLast(10) }
            val rules = if (canOrganize) fetch { client.organizeRules() } else null
            val jobs = if (canOrganize) fetch { client.organizeJobs() } else null

            clearContent()
            renderSummary(summary)
            renderDisks(disks)
            renderLarge(large)
            renderDup(dup)
            renderPatrol(patrol, history)
            if (canOrganize) renderOrganize(rules, jobs)
        }
    }

    /** 单个接口失败不影响整页:返回 null 由各分区显示「读取失败」。 */
    private suspend fun fetch(block: suspend () -> JSONObject): JSONObject? =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (_: Exception) {
                null
            }
        }

    private fun renderSummary(summary: JSONObject?) {
        addSectionHeader(getString(R.string.label_overview))
        addCard { card ->
            card.addView(ScreenUi.cardHeader(this, R.drawable.ic_cloud, getString(R.string.storage_card_title), getString(R.string.storage_card_sub)))
            if (summary == null) {
                card.addView(ScreenUi.note(this, getString(R.string.storage_index_off)))
                return@addCard
            }
            addKeyValue(card, getString(R.string.storage_total_files), summary.optLong("totalFiles").toString())
            addKeyValue(card, getString(R.string.storage_total_bytes), FileFormat.size(summary.optLong("totalBytes")))
            val libs = summary.optJSONArray("libs") ?: JSONArray()
            for (i in 0 until libs.length()) {
                val lib = libs.optJSONObject(i) ?: continue
                addKeyValue(
                    card,
                    lib.optString("name").ifBlank { lib.optString("id") },
                    getString(R.string.storage_lib_line, FileFormat.size(lib.optLong("bytes")), lib.optLong("files")),
                )
            }
        }
    }

    private fun renderDisks(resp: JSONObject?) {
        addSectionHeader(getString(R.string.storage_section_disks))
        addCard { card ->
            card.addView(
                ScreenUi.cardHeader(
                    this,
                    R.drawable.ic_devices,
                    getString(R.string.storage_disks_title),
                    getString(R.string.storage_disks_sub),
                ),
            )
            if (resp == null) {
                card.addView(ScreenUi.note(this, getString(R.string.storage_read_denied)))
                return@addCard
            }
            if (!resp.optBoolean("supported")) {
                card.addView(ScreenUi.note(this, resp.optString("reason").ifBlank { getString(R.string.storage_disks_unsupported) }))
                return@addCard
            }
            val note = resp.optString("note")
            if (note.isNotBlank()) card.addView(ScreenUi.note(this, note))
            val disks = resp.optJSONArray("disks") ?: JSONArray()
            if (disks.length() == 0) {
                card.addView(ScreenUi.note(this, getString(R.string.storage_disks_empty)))
                return@addCard
            }
            for (i in 0 until disks.length()) {
                val d = disks.optJSONObject(i) ?: continue
                val health = d.optString("healthStatus").ifBlank { "Unknown" }
                val title = d.optString("drive").ifBlank { "-" } + " · " + d.optString("model").ifBlank { getString(R.string.storage_unknown_model) }
                val total = d.optLong("totalGB")
                val used = total - d.optLong("freeGB")
                val use = if (total > 0) getString(R.string.storage_used_gb, used, total) else ""
                addKeyValue(
                    card,
                    title,
                    d.optString("mediaType").ifBlank { getString(R.string.storage_unknown_media) } + " · " + health + use,
                )
            }
        }
    }

    private fun renderLarge(large: JSONObject?) {
        addSectionHeader(getString(R.string.storage_section_large))
        val items = large?.optJSONArray("items") ?: JSONArray()
        val total = large?.optInt("total") ?: 0
        val totalSize = large?.optLong("totalSize") ?: 0
        addCard { card ->
            card.addView(
                ScreenUi.cardHeader(
                    this,
                    R.drawable.ic_file,
                    getString(R.string.storage_large_title, items.length()),
                    if (total > 0) getString(R.string.storage_large_sub, total, FileFormat.size(totalSize)) else getString(R.string.storage_large_sub_only),
                ),
            )
            if (items.length() == 0) {
                card.addView(ScreenUi.note(this, getString(R.string.storage_large_empty)))
                return@addCard
            }
            for (i in 0 until items.length()) {
                val f = items.optJSONObject(i) ?: continue
                val row = ScreenUi.keyValue(
                    this,
                    f.optString("name").ifBlank { f.optString("path") },
                    FileFormat.size(f.optLong("size")),
                )
                row.isClickable = true
                row.foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(this, R.drawable.bg_ripple)
                row.setOnClickListener { showPath(f) }
                card.addView(row)
            }
        }
    }

    private fun showPath(f: JSONObject) {
        val sheet = Sheet(this, f.optString("name").ifBlank { getString(R.string.storage_file_detail) })
        sheet.keyValue(getString(R.string.label_path), f.optString("path"), mono = true)
        sheet.keyValue(getString(R.string.label_size), FileFormat.size(f.optLong("size")))
        sheet.keyValue(getString(R.string.label_modified), formatTs(f.optLong("modTime")))
        sheet.keyValue(getString(R.string.label_kind), f.optString("kind").ifBlank { "-" })
        sheet.tonal(getString(R.string.action_close)) { sheet.dismiss() }
        sheet.show()
    }

    private fun renderDup(dup: JSONObject?) {
        addSectionHeader(getString(R.string.storage_section_dup))
        val scanning = dup?.optBoolean("scanning") ?: false
        dupScanning = scanning
        val progress = dup?.optJSONObject("progress")
        val done = progress?.optInt("done") ?: 0
        val total = progress?.optInt("total") ?: 0
        val groups = dup?.optJSONArray("groups") ?: JSONArray()
        val wasted = dup?.optLong("wastedBytes") ?: 0
        val scannedAt = dup?.optLong("scannedAt") ?: 0

        addCard { card ->
            card.addView(
                ScreenUi.cardHeader(
                    this,
                    R.drawable.ic_scan,
                    getString(R.string.storage_dup_title),
                    when {
                        dup == null -> getString(R.string.storage_index_off)
                        scanning -> getString(R.string.storage_scanning_progress, done, total)
                        scannedAt > 0 -> getString(R.string.storage_last_scan) + formatTs(scannedAt)
                        else -> getString(R.string.storage_never_scanned)
                    },
                ),
            )
            if (dup != null) {
                addKeyValue(card, getString(R.string.storage_dup_groups), groups.length().toString())
                addKeyValue(card, getString(R.string.storage_reclaimable), FileFormat.size(wasted))
                val minSize = dup.optLong("minSize")
                if (minSize > 0) addKeyValue(card, getString(R.string.storage_min_size), FileFormat.size(minSize))
            }
            card.addView(
                ScreenUi.tonalButton(this, if (scanning) getString(R.string.storage_scanning) else getString(R.string.storage_start_scan)) {
                    if (!dupScanning) startDupScan()
                }.apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(44),
                    ).apply { topMargin = dp(12) }
                },
            )
            if (groups.length() > 0) {
                card.addView(
                    ScreenUi.tonalButton(this, getString(R.string.storage_view_dup_groups)) { showDupGroups(groups) }.apply {
                        layoutParams = android.widget.LinearLayout.LayoutParams(
                            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(44),
                        ).apply { topMargin = dp(8) }
                    },
                )
            }
        }
    }

    private fun startDupScan() {
        if (dupScanning) {
            toast(getString(R.string.storage_scan_busy))
            return
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.duplicateScan(1) }
                toast(getString(R.string.storage_scan_started))
                // 轮询到扫描结束(最多约 2 分钟),期间保持页面可操作。
                repeat(60) {
                    delay(2000)
                    val st = fetch { client.duplicateStatus() } ?: return@repeat
                    if (!st.optBoolean("scanning")) {
                        toast(getString(R.string.storage_scan_done))
                        load()
                        return@launch
                    }
                    if (it % 5 == 0) load()
                }
            } catch (e: Exception) {
                toast(getString(R.string.storage_scan_start_failed, e.message ?: ""))
            }
        }
    }

    private fun showDupGroups(groups: JSONArray) {
        val sheet = Sheet(this, getString(R.string.storage_dup_groups_title), getString(R.string.storage_dup_groups_sub, groups.length()))
        val limit = minOf(groups.length(), 30)
        for (i in 0 until limit) {
            val g = groups.optJSONObject(i) ?: continue
            val files = g.optJSONArray("files") ?: JSONArray()
            val names = (0 until minOf(files.length(), 3)).mapNotNull {
                files.optJSONObject(it)?.optString("name")
            }
            sheet.row(
                0,
                getString(R.string.storage_dup_row, files.length(), FileFormat.size(g.optLong("size"))),
                subtitle = names.joinToString(getString(R.string.list_separator)),
            )
        }
        if (groups.length() > limit) sheet.text(getString(R.string.storage_dup_limit, limit))
        sheet.tonal(getString(R.string.action_close)) { sheet.dismiss() }
        sheet.show()
    }

    private fun renderPatrol(patrol: JSONObject?, history: JSONObject?) {
        addSectionHeader(getString(R.string.storage_section_patrol))
        addCard { card ->
            card.addView(ScreenUi.cardHeader(this, R.drawable.ic_wrench, getString(R.string.storage_patrol_title), getString(R.string.storage_patrol_sub)))
            if (patrol == null) {
                card.addView(ScreenUi.note(this, getString(R.string.storage_patrol_off)))
            } else {
                val running = patrol.optBoolean("running")
                val done = patrol.optInt("done")
                val total = patrol.optInt("total")
                addKeyValue(card, getString(R.string.label_status), if (running) getString(R.string.storage_patrol_running, done, total) else getString(R.string.storage_patrol_idle))
                if (running && patrol.optString("current").isNotBlank()) {
                    addKeyValue(card, getString(R.string.storage_patrol_current), patrol.optString("current"))
                }
                addKeyValue(card, getString(R.string.storage_patrol_baseline), patrol.optInt("baseline").toString())
                addKeyValue(card, getString(R.string.storage_patrol_changed), (patrol.optJSONArray("changed")?.length() ?: 0).toString())
                addKeyValue(card, getString(R.string.storage_patrol_missing), (patrol.optJSONArray("missing")?.length() ?: 0).toString())
                addKeyValue(card, getString(R.string.storage_patrol_failed), (patrol.optJSONArray("failed")?.length() ?: 0).toString())
                val lastError = patrol.optString("lastError")
                if (lastError.isNotBlank()) card.addView(ScreenUi.note(this, getString(R.string.storage_patrol_last_error, lastError)))
            }

            val items = history?.optJSONArray("items") ?: JSONArray()
            if (items.length() > 0) {
                card.addView(ScreenUi.note(this, getString(R.string.storage_patrol_recent)))
                for (i in 0 until items.length()) {
                    val h = items.optJSONObject(i) ?: continue
                    val mode = if (h.optString("mode") == "deep") getString(R.string.storage_patrol_deep) else getString(R.string.storage_patrol_quick)
                    addKeyValue(
                        card,
                        "$mode · ${formatTs(h.optLong("finishedAt"))}",
                        getString(R.string.storage_patrol_row, h.optInt("total"), h.optInt("changed"), h.optInt("missing"), h.optLong("durationSec")),
                    )
                }
            }
        }
    }

    private fun renderOrganize(rules: JSONObject?, jobs: JSONObject?) {
        addSectionHeader(getString(R.string.storage_section_organize))
        addCard { card ->
            card.addView(ScreenUi.cardHeader(this, R.drawable.ic_folder, getString(R.string.storage_rules_title), getString(R.string.storage_rules_sub)))
            val arr = rules?.optJSONArray("rules") ?: JSONArray()
            if (arr.length() == 0) {
                card.addView(ScreenUi.note(this, getString(R.string.storage_rules_empty)))
            } else {
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i) ?: continue
                    val action = r.optJSONObject("action")
                    val target = action?.optString("moveTo").orEmpty()
                    addKeyValue(
                        card,
                        r.optString("name").ifBlank { r.optString("id") },
                        (if (r.optBoolean("enabled")) getString(R.string.state_enabled) else getString(R.string.state_disabled)) +
                            (if (target.isNotBlank()) " · → $target" else ""),
                    )
                }
            }
        }
        addCard { card ->
            card.addView(ScreenUi.cardHeader(this, R.drawable.ic_history, getString(R.string.storage_jobs_title), getString(R.string.storage_jobs_sub)))
            val arr = jobs?.optJSONArray("items") ?: JSONArray()
            if (arr.length() == 0) {
                card.addView(ScreenUi.note(this, getString(R.string.storage_jobs_empty)))
                return@addCard
            }
            val limit = minOf(arr.length(), 10)
            for (i in 0 until limit) {
                val j = arr.optJSONObject(i) ?: continue
                val kind = if (j.optString("kind") == "undo") getString(R.string.storage_job_undo) else getString(R.string.storage_job_organize)
                addKeyValue(
                    card,
                    "$kind · ${j.optString("ruleName").ifBlank { j.optString("ruleId") }}",
                    getString(R.string.storage_job_row, j.optInt("moved"), j.optInt("failed")) + formatTs(j.optLong("finishedAt")),
                )
            }
        }
    }
}
