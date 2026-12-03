package com.linnaspro.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.domain.SettingsState
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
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
 * 只做查看与「触发只读扫描」;删除、执行整理等破坏性操作仍走 Web 管理端。
 * v6:整页改为 Compose 渲染,卡片/间距与主界面一致。
 */
class StorageActivity : ScreenScaffold() {

    private var dupScanning = false
    private val page = mutableStateOf<StoragePage?>(null)

    private val canOrganize: Boolean
        get() = SettingsState.canAdmin(ServerConfig.multiUser, ServerConfig.sessionRole)

    private class StoragePage(
        val summary: JSONObject?,
        val disks: JSONObject?,
        val large: JSONObject?,
        val dup: JSONObject?,
        val patrol: JSONObject?,
        val history: JSONObject?,
        val rules: JSONObject?,
        val jobs: JSONObject?,
    )

    override fun title() = getString(R.string.storage_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        composeScreen { StorageBody() }
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            if (page.value == null) page.value = null
            val summary = fetch { client.storageSummary() }
            val disks = fetch { client.disksHealth() }
            val large = fetch { client.storageLarge(20, 100) }
            val dup = fetch { client.duplicateStatus() }
            val patrol = fetch { client.patrolStatus() }
            val history = fetch { client.patrolLast(10) }
            val rules = if (canOrganize) fetch { client.organizeRules() } else null
            val jobs = if (canOrganize) fetch { client.organizeJobs() } else null
            page.value = StoragePage(summary, disks, large, dup, patrol, history, rules, jobs)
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

    // ---------- Compose ----------

    @Composable
    private fun StorageBody() {
        SubColumn {
            val data = page.value
            if (data == null) {
                SubLoading()
            } else {
                OverviewCard(data.summary)
                DisksCard(data.disks)
                LargeCard(data.large)
                DupCard(data.dup)
                PatrolCard(data.patrol, data.history)
                if (canOrganize) {
                    RulesCard(data.rules)
                    JobsCard(data.jobs)
                }
            }
        }
    }

    @Composable
    private fun CardHead(title: String, sub: String) {
        val colors = LocalLinNasColors.current
        Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
            if (sub.isNotBlank()) {
                Text(sub, fontSize = 11.sp, color = colors.textDim, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }

    @Composable
    private fun OverviewCard(summary: JSONObject?) {
        SubSection(stringResource(R.string.label_overview))
        SubCard {
            CardHead(stringResource(R.string.storage_card_title), stringResource(R.string.storage_card_sub))
            if (summary == null) {
                SubNote(stringResource(R.string.storage_index_off))
                return@SubCard
            }
            SubKV(stringResource(R.string.storage_total_files), summary.optLong("totalFiles").toString())
            SubKV(stringResource(R.string.storage_total_bytes), FileFormat.size(summary.optLong("totalBytes")))
            val libs = summary.optJSONArray("libs") ?: JSONArray()
            for (i in 0 until libs.length()) {
                val lib = libs.optJSONObject(i) ?: continue
                SubKV(
                    lib.optString("name").ifBlank { lib.optString("id") },
                    stringResource(
                        R.string.storage_lib_line,
                        FileFormat.size(lib.optLong("bytes")),
                        lib.optLong("files"),
                    ),
                )
            }
        }
    }

    @Composable
    private fun DisksCard(resp: JSONObject?) {
        SubSection(stringResource(R.string.storage_section_disks))
        SubCard {
            CardHead(stringResource(R.string.storage_disks_title), stringResource(R.string.storage_disks_sub))
            if (resp == null) {
                SubNote(stringResource(R.string.storage_read_denied))
                return@SubCard
            }
            if (!resp.optBoolean("supported")) {
                SubNote(resp.optString("reason").ifBlank { stringResource(R.string.storage_disks_unsupported) })
                return@SubCard
            }
            val note = resp.optString("note")
            if (note.isNotBlank()) SubNote(note)
            val disks = resp.optJSONArray("disks") ?: JSONArray()
            if (disks.length() == 0) {
                SubNote(stringResource(R.string.storage_disks_empty))
                return@SubCard
            }
            for (i in 0 until disks.length()) {
                val d = disks.optJSONObject(i) ?: continue
                val health = d.optString("healthStatus").ifBlank { "Unknown" }
                val title = d.optString("drive").ifBlank { "-" } + " · " + d.optString("model").ifBlank { stringResource(R.string.storage_unknown_model) }
                val total = d.optLong("totalGB")
                val used = total - d.optLong("freeGB")
                val use = if (total > 0) stringResource(R.string.storage_used_gb, used, total) else ""
                SubKV(
                    title,
                    d.optString("mediaType").ifBlank { stringResource(R.string.storage_unknown_media) } + " · " + health + use,
                )
            }
        }
    }

    @Composable
    private fun LargeCard(large: JSONObject?) {
        val items = large?.optJSONArray("items") ?: JSONArray()
        val total = large?.optInt("total") ?: 0
        val totalSize = large?.optLong("totalSize") ?: 0
        SubSection(stringResource(R.string.storage_section_large))
        SubCard {
            CardHead(
                stringResource(R.string.storage_large_title, items.length()),
                if (total > 0) stringResource(R.string.storage_large_sub, total, FileFormat.size(totalSize))
                else stringResource(R.string.storage_large_sub_only),
            )
            if (items.length() == 0) {
                SubNote(stringResource(R.string.storage_large_empty))
                return@SubCard
            }
            for (i in 0 until items.length()) {
                val f = items.optJSONObject(i) ?: continue
                SubKV(
                    f.optString("name").ifBlank { f.optString("path") },
                    FileFormat.size(f.optLong("size")),
                    onClick = { showPath(f) },
                )
            }
        }
    }

    @Composable
    private fun DupCard(dup: JSONObject?) {
        val scanning = dup?.optBoolean("scanning") ?: false
        dupScanning = scanning
        val progress = dup?.optJSONObject("progress")
        val done = progress?.optInt("done") ?: 0
        val total = progress?.optInt("total") ?: 0
        val groups = dup?.optJSONArray("groups") ?: JSONArray()
        val wasted = dup?.optLong("wastedBytes") ?: 0
        val scannedAt = dup?.optLong("scannedAt") ?: 0

        SubSection(stringResource(R.string.storage_section_dup))
        SubCard {
            CardHead(
                stringResource(R.string.storage_dup_title),
                when {
                    dup == null -> stringResource(R.string.storage_index_off)
                    scanning -> stringResource(R.string.storage_scanning_progress, done, total)
                    scannedAt > 0 -> stringResource(R.string.storage_last_scan) + formatTs(scannedAt)
                    else -> stringResource(R.string.storage_never_scanned)
                },
            )
            if (dup != null) {
                SubKV(stringResource(R.string.storage_dup_groups), groups.length().toString())
                SubKV(stringResource(R.string.storage_reclaimable), FileFormat.size(wasted))
                val minSize = dup.optLong("minSize")
                if (minSize > 0) SubKV(stringResource(R.string.storage_min_size), FileFormat.size(minSize))
            }
            SubAction(
                text = stringResource(if (scanning) R.string.storage_scanning else R.string.storage_start_scan),
                primary = true,
                enabled = !dupScanning,
            ) { if (!dupScanning) startDupScan() }
            if (groups.length() > 0) {
                SubAction(stringResource(R.string.storage_view_dup_groups)) { showDupGroups(groups) }
            }
        }
    }

    @Composable
    private fun PatrolCard(patrol: JSONObject?, history: JSONObject?) {
        SubSection(stringResource(R.string.storage_section_patrol))
        SubCard {
            CardHead(stringResource(R.string.storage_patrol_title), stringResource(R.string.storage_patrol_sub))
            if (patrol == null) {
                SubNote(stringResource(R.string.storage_patrol_off))
            } else {
                val running = patrol.optBoolean("running")
                val done = patrol.optInt("done")
                val total = patrol.optInt("total")
                SubKV(
                    stringResource(R.string.label_status),
                    if (running) stringResource(R.string.storage_patrol_running, done, total)
                    else stringResource(R.string.storage_patrol_idle),
                )
                if (running && patrol.optString("current").isNotBlank()) {
                    SubKV(stringResource(R.string.storage_patrol_current), patrol.optString("current"))
                }
                SubKV(stringResource(R.string.storage_patrol_baseline), patrol.optInt("baseline").toString())
                SubKV(stringResource(R.string.storage_patrol_changed), (patrol.optJSONArray("changed")?.length() ?: 0).toString())
                SubKV(stringResource(R.string.storage_patrol_missing), (patrol.optJSONArray("missing")?.length() ?: 0).toString())
                SubKV(stringResource(R.string.storage_patrol_failed), (patrol.optJSONArray("failed")?.length() ?: 0).toString())
                val lastError = patrol.optString("lastError")
                if (lastError.isNotBlank()) SubNote(stringResource(R.string.storage_patrol_last_error, lastError))
            }
            val items = history?.optJSONArray("items") ?: JSONArray()
            if (items.length() > 0) {
                SubNote(stringResource(R.string.storage_patrol_recent))
                for (i in 0 until items.length()) {
                    val h = items.optJSONObject(i) ?: continue
                    val mode = if (h.optString("mode") == "deep") stringResource(R.string.storage_patrol_deep)
                    else stringResource(R.string.storage_patrol_quick)
                    SubKV(
                        "$mode · ${formatTs(h.optLong("finishedAt"))}",
                        stringResource(
                            R.string.storage_patrol_row,
                            h.optInt("total"),
                            h.optInt("changed"),
                            h.optInt("missing"),
                            h.optLong("durationSec"),
                        ),
                    )
                }
            }
        }
    }

    @Composable
    private fun RulesCard(rules: JSONObject?) {
        SubSection(stringResource(R.string.storage_section_organize))
        SubCard {
            CardHead(stringResource(R.string.storage_rules_title), stringResource(R.string.storage_rules_sub))
            val arr = rules?.optJSONArray("rules") ?: JSONArray()
            if (arr.length() == 0) {
                SubNote(stringResource(R.string.storage_rules_empty))
                return@SubCard
            }
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val action = r.optJSONObject("action")
                val target = action?.optString("moveTo").orEmpty()
                SubKV(
                    r.optString("name").ifBlank { r.optString("id") },
                    (if (r.optBoolean("enabled")) stringResource(R.string.state_enabled)
                    else stringResource(R.string.state_disabled)) +
                        (if (target.isNotBlank()) " · → $target" else ""),
                )
            }
        }
    }

    @Composable
    private fun JobsCard(jobs: JSONObject?) {
        SubCard {
            CardHead(stringResource(R.string.storage_jobs_title), stringResource(R.string.storage_jobs_sub))
            val arr = jobs?.optJSONArray("items") ?: JSONArray()
            if (arr.length() == 0) {
                SubNote(stringResource(R.string.storage_jobs_empty))
                return@SubCard
            }
            val limit = minOf(arr.length(), 10)
            for (i in 0 until limit) {
                val j = arr.optJSONObject(i) ?: continue
                val kind = if (j.optString("kind") == "undo") stringResource(R.string.storage_job_undo)
                else stringResource(R.string.storage_job_organize)
                SubKV(
                    "$kind · ${j.optString("ruleName").ifBlank { j.optString("ruleId") }}",
                    stringResource(R.string.storage_job_row, j.optInt("moved"), j.optInt("failed")) +
                        formatTs(j.optLong("finishedAt")),
                )
            }
        }
    }

    // ---------- 交互 ----------

    private fun showPath(f: JSONObject) {
        val sheet = Sheet(this, f.optString("name").ifBlank { getString(R.string.storage_file_detail) })
        sheet.keyValue(getString(R.string.label_path), f.optString("path"), mono = true)
        sheet.keyValue(getString(R.string.label_size), FileFormat.size(f.optLong("size")))
        sheet.keyValue(getString(R.string.label_modified), formatTs(f.optLong("modTime")))
        sheet.keyValue(getString(R.string.label_kind), f.optString("kind").ifBlank { "-" })
        sheet.tonal(getString(R.string.action_close)) { sheet.dismiss() }
        sheet.show()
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
                repeat(60) { i ->
                    delay(2000)
                    val st = fetch { client.duplicateStatus() } ?: return@repeat
                    if (!st.optBoolean("scanning")) {
                        toast(getString(R.string.storage_scan_done))
                        load()
                        return@launch
                    }
                    if (i % 5 == 0) load()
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
}
