package com.linnaspro.app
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

    private class StoragePage(
        val summary: JSONObject?,
        val disks: JSONObject?,
        val large: JSONObject?,
        val dup: JSONObject?,
        val patrol: JSONObject?,
        val history: JSONObject?,
        val rules: JSONObject?,
        val jobs: JSONObject?,
        val trend: JSONObject?,
        val kinds: JSONObject?,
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
            val trend = fetch { client.storageTrend(30) }
            val kinds = fetch { client.storageBreakdown("kind", 8) }
            page.value = StoragePage(summary, disks, large, dup, patrol, history, rules, jobs, trend, kinds)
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
                DonutCard(data.disks, data.summary)
                TrendCard(data.trend)
                KindCard(data.kinds)
                CleanupCard(data.dup, data.large)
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

    /** 设计稿式存储分析:环形用量图 + 图例(媒体 / 其它 / 可用)。 */
    @Composable
    private fun DonutCard(disksResp: JSONObject?, summary: JSONObject?) {
        SubSection(stringResource(R.string.storage_analysis_section))
        SubCard {
            CardHead(stringResource(R.string.storage_analysis_title), stringResource(R.string.storage_analysis_sub))
            val colors = LocalLinNasColors.current
            var totalGB = 0L
            var freeGB = 0L
            val arr = disksResp?.optJSONArray("disks")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    totalGB += d.optLong("totalGB")
                    freeGB += d.optLong("freeGB")
                }
            }
            if (totalGB <= 0) {
                SubNote(stringResource(R.string.storage_unknown_model))
                return@SubCard
            }
            val usedGB = (totalGB - freeGB).coerceAtLeast(0)
            val mediaBytes = summary?.optLong("totalBytes") ?: 0L
            val mediaGB = mediaBytes / 1024.0 / 1024.0 / 1024.0
            val otherGB = (usedGB - mediaGB).coerceAtLeast(0.0)
            val usedPct = (usedGB * 100.0 / totalGB).coerceIn(0.0, 100.0)
            // 非令牌色统一走 LinNasAccents(值来自 tokens.json 的 androidComponentColors)
            val otherTint = LinNasAccents.amber
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(104.dp)) {
                        val stroke = size.minDimension * 0.13f
                        val inset = stroke / 2
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(
                            color = colors.text.copy(alpha = 0.09f),
                            startAngle = 0f, sweepAngle = 360f, useCenter = false,
                            topLeft = Offset(inset, inset), size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                        var start = -90f
                        val mediaSweep = (mediaGB / totalGB * 360.0).toFloat().coerceIn(0f, 360f)
                        val otherSweep = (otherGB / totalGB * 360.0).toFloat().coerceIn(0f, 360f - mediaSweep)
                        if (mediaSweep > 0f) {
                            drawArc(
                                brush = Brush.sweepGradient(listOf(colors.primary, colors.primary.copy(alpha = 0.65f), colors.primary)),
                                startAngle = start, sweepAngle = mediaSweep, useCenter = false,
                                topLeft = Offset(inset, inset), size = arcSize,
                                style = Stroke(width = stroke, cap = StrokeCap.Round),
                            )
                        }
                        start += mediaSweep
                        if (otherSweep > 0f) {
                            drawArc(
                                color = otherTint,
                                startAngle = start, sweepAngle = otherSweep, useCenter = false,
                                topLeft = Offset(inset, inset), size = arcSize,
                                style = Stroke(width = stroke, cap = StrokeCap.Round),
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            String.format(java.util.Locale.US, "%.0f%%", usedPct),
                            fontSize = 20.sp, fontWeight = FontWeight.Bold, color = colors.text,
                        )
                        Text(stringResource(R.string.storage_analysis_used), fontSize = 12.sp, color = colors.textDim)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    LegendRow(colors.primary, stringResource(R.string.storage_analysis_media), FileFormat.size(mediaBytes))
                    LegendRow(otherTint, stringResource(R.string.storage_analysis_other), formatGB(otherGB))
                    LegendRow(colors.text.copy(alpha = 0.22f), stringResource(R.string.storage_analysis_free), formatGB(freeGB.toDouble()))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.storage_analysis_total, formatGB(totalGB.toDouble())),
                fontSize = 12.sp, color = colors.textDim,
            )
        }
    }

    /** 近 30 天体积趋势(v6「近 30 天增长」):取最近 14 个采样画柱状图。 */
    @Composable
    private fun TrendCard(trend: JSONObject?) {
        val colors = LocalLinNasColors.current
        SubCard {
            val totalObj = trend?.optJSONObject("total")
            val delta = totalObj?.optLong("weekDeltaBytes") ?: 0L
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.storage_trend_title),
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.text,
                    )
                    Text(
                        stringResource(R.string.storage_trend_sub),
                        fontSize = 12.sp, color = colors.textDim, modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Text(
                    text = (if (delta >= 0) "+" else "-") + FileFormat.size(kotlin.math.abs(delta)),
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.primary,
                )
            }
            val points = totalObj?.optJSONArray("points")
            if (points == null || points.length() < 2) {
                SubNote(stringResource(R.string.storage_trend_empty))
                return@SubCard
            }
            val values = ArrayList<Long>(points.length())
            for (i in 0 until points.length()) {
                values.add(points.optJSONObject(i)?.optLong("bytes") ?: 0L)
            }
            val tail = values.takeLast(14).map { it.coerceAtLeast(0L) }
            val max = (tail.maxOrNull() ?: 0L).coerceAtLeast(1L)
            val min = tail.minOrNull() ?: 0L
            val span = (max - min).coerceAtLeast(1L)
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().height(76.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tail.forEach { v ->
                    val frac = (((v - min).toFloat() / span) * 0.78f + 0.22f).coerceIn(0.15f, 1f)
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(frac)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(
                                Brush.verticalGradient(
                                    listOf(colors.primary, colors.primary.copy(alpha = 0.32f)),
                                ),
                            ),
                    )
                }
            }
            Text(
                stringResource(R.string.storage_trend_axis),
                fontSize = 12.sp, color = colors.textDim, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }

    /** 按类型占比(v6「按类型」):视频 / 图片 / 音频 / 其他,体积来自 /api/storage/breakdown。 */
    @Composable
    private fun KindCard(kinds: JSONObject?) {
        val colors = LocalLinNasColors.current
        val items = kinds?.optJSONArray("items") ?: JSONArray()
        if (items.length() == 0) return
        SubSection(stringResource(R.string.storage_kind_section))
        SubCard {
            val totalBytes = kinds?.optLong("totalBytes") ?: 0L
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val key = item.optString("key")
                val name = item.optString("name").ifBlank { key }
                val bytes = item.optLong("bytes")
                val pct = if (totalBytes > 0) (bytes * 100.0 / totalBytes).toInt().coerceIn(0, 100) else 0
                val tint = when (key) {
                    "video" -> colors.primary
                    "image" -> LinNasAccents.green
                    "audio" -> LinNasAccents.lilac
                    else -> LinNasAccents.amber
                }
                val icon = when (key) {
                    "video" -> R.drawable.ic_video
                    "image" -> R.drawable.ic_image
                    "audio" -> R.drawable.ic_music
                    else -> R.drawable.ic_file
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name, fontSize = 13.sp, color = colors.text, modifier = Modifier.weight(1f))
                            Text(
                                stringResource(R.string.storage_kind_value, FileFormat.size(bytes), pct),
                                fontSize = 12.sp, color = colors.textDim,
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Box(
                            Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp))
                                .background(colors.text.copy(alpha = 0.08f)),
                        ) {
                            Box(
                                Modifier.fillMaxWidth(pct / 100f).fillMaxHeight()
                                    .clip(RoundedCornerShape(999.dp)).background(tint),
                            )
                        }
                    }
                }
            }
        }
    }

    /** 可清理(v6):重复文件 / 大文件 Top / 回收站 三个快捷入口。 */
    @Composable
    private fun CleanupCard(dup: JSONObject?, large: JSONObject?) {
        SubSection(stringResource(R.string.storage_cleanup_section))
        SubCard {
            val wasted = dup?.optLong("wastedBytes") ?: 0L
            val groups = dup?.optJSONArray("groups")?.length() ?: 0
            val dupSub = when {
                dup?.optBoolean("scanning") == true -> stringResource(R.string.storage_cleanup_scanning)
                groups > 0 -> stringResource(R.string.storage_cleanup_dup_sub, groups, FileFormat.size(wasted))
                else -> stringResource(R.string.storage_cleanup_dup_none)
            }
            CleanupRow(
                icon = R.drawable.ic_sweep,
                title = stringResource(R.string.storage_cleanup_dup),
                sub = dupSub,
                badge = if (groups > 0) groups.toString() else null,
                onClick = { startDupScan() },
            )
            val items = large?.optJSONArray("items") ?: JSONArray()
            val first = items.optJSONObject(0)
            val largeSub = if (first != null) {
                stringResource(
                    R.string.storage_cleanup_large_sub,
                    first.optString("name").ifBlank { first.optString("path") },
                    FileFormat.size(first.optLong("size")),
                )
            } else {
                stringResource(R.string.storage_cleanup_large_none)
            }
            CleanupRow(
                icon = R.drawable.ic_file,
                title = stringResource(R.string.storage_cleanup_large),
                sub = largeSub,
                badge = null,
                onClick = {},
            )
            CleanupRow(
                icon = R.drawable.ic_trash_bin,
                title = stringResource(R.string.storage_cleanup_trash),
                sub = stringResource(R.string.storage_cleanup_trash_sub),
                badge = null,
                onClick = { startActivity(android.content.Intent(this@StorageActivity, TrashActivity::class.java)) },
            )
        }
    }

    @Composable
    private fun CleanupRow(
        icon: Int,
        title: String,
        sub: String,
        badge: String?,
        onClick: () -> Unit,
    ) {
        val colors = LocalLinNasColors.current
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { onClick() }
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(colors.surfaceHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), contentDescription = null, tint = colors.textDim, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, color = colors.text)
                Text(sub, fontSize = 12.sp, color = colors.textDim, modifier = Modifier.padding(top = 2.dp))
            }
            if (badge != null) {
                Text(badge, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.primary)
            } else {
                Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = colors.textDim, modifier = Modifier.size(14.dp))
            }
        }
    }

    @Composable
    private fun LegendRow(tint: androidx.compose.ui.graphics.Color, label: String, value: String) {
        val colors = LocalLinNasColors.current
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(RoundedCornerShape(999.dp)).background(tint))
            Spacer(Modifier.width(7.dp))
            Text(label, fontSize = 12.sp, color = colors.textDim, modifier = Modifier.weight(1f))
            Text(value, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.text)
        }
    }

    /** A-17:体积文案只有一份实现 —— 见 [com.linnaspro.app.FileFormat.sizeMB]。 */
    private fun formatGB(gb: Double): String = com.linnaspro.app.FileFormat.sizeMB(gb * 1024.0)

    @Composable
    private fun CardHead(title: String, sub: String) {
        val colors = LocalLinNasColors.current
        Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
            if (sub.isNotBlank()) {
                Text(sub, fontSize = 12.sp, color = colors.textDim, modifier = Modifier.padding(top = 2.dp))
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
                toast(getString(R.string.storage_scan_start_failed, e.message ?: ""))
            }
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
            )
        }.toMutableList()
        if (groups.length() > limit) {
            rows += ListSheetRow(title = getString(R.string.storage_dup_limit, limit), onClick = {})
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
