package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetState

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.storage.StoragePage
import com.linnaspro.app.ui.storage.StorageScreen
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
    /** Activity 级 Compose 弹层宿主。 */
    private val sheets = SheetHost(this)


    private var dupScanning = false
    private val page = mutableStateOf<StoragePage?>(null)

    private val canOrganize: Boolean
        get() = SettingsState.canAdmin(ServerConfig.multiUser, ServerConfig.sessionRole)

    override fun title() = getString(R.string.storage_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        composeScreen {
            StorageScreen(
                page = page.value,
                canOrganize = canOrganize,
                scanning = dupScanning,
                onOpenTrash = { startActivity(android.content.Intent(this, TrashActivity::class.java)) },
                onShowFile = { showPath(it) },
                onScanDup = { startDupScan() },
                onShowDupGroups = { showDupGroups(it) },
                onCleanSuggestion = { cleanSuggestion(it) },
            )
        }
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
            val trend = fetch { client.storageTrend(30) }
            val kinds = fetch { client.storageBreakdown("kind", 8) }
            val suggestions = fetch { client.storageSuggestions() }
            page.value = StoragePage(summary, disks, large, dup, patrol, history, rules, jobs, trend, kinds, suggestions)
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

    // ---------- 交互 ----------

    private fun showPath(f: JSONObject) {
        sheets.show {
            InfoSheet(
                InfoSheetState(
                    title = f.optString("name").ifBlank { getString(R.string.storage_file_detail) },
                    sections = listOf(
                        InfoSection(
                            label = getString(R.string.storage_file_detail),
                            rows = listOf(
                                InfoRow(getString(R.string.label_path), f.optString("path"), mono = true),
                                InfoRow(getString(R.string.label_size), FileFormat.size(f.optLong("size"))),
                                InfoRow(getString(R.string.label_modified), formatTs(f.optLong("modTime"))),
                                InfoRow(getString(R.string.label_kind), f.optString("kind").ifBlank { "-" }),
                            ),
                        ),
                    ),
                    closeLabel = getString(R.string.action_close),
                ),
                onDismiss = { sheets.dismiss() },
            )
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
                toast(getString(R.string.storage_scan_start_failed, ErrorText.reason(applicationContext, e)))
            }
        }
    }

    /** 一键清理建议:确认后逐条移入回收站(只发该建议的 paths),有失败则提示并刷新。 */
    private fun cleanSuggestion(paths: List<String>) {
        if (paths.isEmpty()) return
        lifecycleScope.launch {
            val failed = withContext(Dispatchers.IO) {
                var bad = 0
                for (p in paths) {
                    try {
                        client.delete(p)
                    } catch (_: Exception) {
                        bad++
                    }
                }
                bad
            }
            val done = paths.size - failed
            toast(
                if (failed == 0) {
                    getString(R.string.storage_suggest_cleaned, done)
                } else {
                    getString(R.string.storage_suggest_clean_partial, done, failed)
                },
            )
            load()
        }
    }

    private fun showDupGroups(groups: JSONArray) {
        val limit = minOf(groups.length(), 30)
        val rows = (0 until limit).mapNotNull { i ->
            val g = groups.optJSONObject(i) ?: return@mapNotNull null
            val files = g.optJSONArray("files") ?: JSONArray()
            val names = (0 until minOf(files.length(), 3)).mapNotNull {
                files.optJSONObject(it)?.optString("name")
            }
            ListSheetRow(
                title = getString(R.string.storage_dup_row, files.length(), FileFormat.size(g.optLong("size"))),
                subtitle = names.joinToString(getString(R.string.list_separator)),
                onClick = {},
                enabled = false,
            )
        }.toMutableList()
        if (groups.length() > limit) {
            rows += ListSheetRow(
                title = getString(R.string.storage_dup_limit, limit),
                onClick = {},
                enabled = false,
            )
        }
        sheets.show {
            ListSheet(
                ListSheetState(
                    title = getString(R.string.storage_dup_groups_title),
                    subtitle = getString(R.string.storage_dup_groups_sub, groups.length()),
                    rows = rows,
                    closeLabel = getString(R.string.action_close),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }
}
