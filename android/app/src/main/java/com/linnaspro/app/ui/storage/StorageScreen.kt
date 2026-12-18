package com.linnaspro.app.ui.storage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FileFormat
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.compose.ConfirmDialog
import org.json.JSONArray
import org.json.JSONObject

/** 存储页的整页快照(由 Activity 拉取后交给 Compose 渲染)。 */
internal class StoragePage(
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
    val suggestions: JSONObject? = null,
)

    // ---------- Compose ----------

    @Composable
    internal fun StorageScreen(
        page: StoragePage?,
        canOrganize: Boolean,
        scanning: Boolean,
        onOpenTrash: () -> Unit,
        onShowFile: (JSONObject) -> Unit,
        onScanDup: () -> Unit,
        onShowDupGroups: (JSONArray) -> Unit,
        onCleanSuggestion: (List<String>) -> Unit = {},
    ) {
        SubColumn {
            val data = page
            if (data == null) {
                SubLoading()
            } else {
                DonutCard(data.disks, data.summary)
                TrendCard(data.trend)
                KindCard(data.kinds)
                CleanupCard(data.dup, data.large, onShowFile, onScanDup, onOpenTrash)
                SuggestCard(data.suggestions, onShowFile, onCleanSuggestion)
                OverviewCard(data.summary)
                DisksCard(data.disks)
                LargeCard(data.large, onShowFile)
                DupCard(data.dup, onScanDup, onShowDupGroups)
                PatrolCard(data.patrol, data.history)
                if (canOrganize) {
                    RulesCard(data.rules)
                    JobsCard(data.jobs)
                }
            }
        }
    }

    /**
     * 一键清理建议:顶部标题 + 「选择」入口;单条模式点行展开 paths、行尾「清理」走二次确认;
     * 多选模式每条带勾选框、支持全选/反选、底部汇总「已选 N 项 · 可回收 X」并「清理选中」。
     */
    @Composable
    private fun SuggestCard(
        suggestions: JSONObject?,
        onShowFile: (JSONObject) -> Unit,
        onClean: (List<String>) -> Unit,
    ) {
        SubSection(stringResource(R.string.storage_suggest_section))
        SubCard {
            val colors = LocalLinNasColors.current
            val parsed = parseSuggestions(suggestions)
            val items = sortSuggestions(parsed.items)
            val selecting = remember { mutableStateOf(false) }
            val selected = remember { mutableStateOf<Set<String>>(emptySet()) }
            val pending = remember { mutableStateOf<SuggestSelection?>(null) }
            val selection = summarizeSelection(items, selected.value)

            // 顶部:标题(maxLines=1) + 可回收汇总 + 「选择 / 完成」入口
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.storage_suggest_title),
                        fontSize = LinNasType.BODY.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.storage_suggest_reclaim, suggestBytesText(parsed.totalReclaimBytes)),
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (items.isNotEmpty()) {
                    SuggestTextAction(
                        if (selecting.value) stringResource(R.string.storage_suggest_select_done)
                        else stringResource(R.string.storage_suggest_select),
                    ) {
                        selecting.value = !selecting.value
                        if (!selecting.value) selected.value = emptySet()
                    }
                }
            }
            if (suggestions == null) {
                SubNote(stringResource(R.string.storage_suggest_error))
                return@SubCard
            }
            if (parsed.isEmpty) {
                SubNote(stringResource(R.string.storage_suggest_empty))
                return@SubCard
            }

            // 多选工具条:全选 / 反选
            if (selecting.value) {
                Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    SuggestTextAction(stringResource(R.string.storage_suggest_select_all)) {
                        selected.value = toggleSelectAll(suggestIds(items), selected.value)
                    }
                    Spacer(Modifier.width(6.dp))
                    SuggestTextAction(stringResource(R.string.storage_suggest_invert)) {
                        selected.value = invertSelection(suggestIds(items), selected.value)
                    }
                }
            }

            items.forEach { item ->
                SuggestRow(
                    item = item,
                    selecting = selecting.value,
                    checked = item.id in selected.value,
                    onToggle = {
                        selected.value =
                            if (item.id in selected.value) selected.value - item.id
                            else selected.value + item.id
                    },
                    onShowFile = onShowFile,
                    onClean = { pending.value = summarizeSelection(items, setOf(item.id)) },
                )
                Spacer(Modifier.height(2.dp))
            }

            // 多选底部汇总 + 清理选中
            if (selecting.value) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                R.string.storage_suggest_selected_summary,
                                selection.selectedCount,
                                suggestBytesText(selection.reclaimBytes),
                            ),
                            fontSize = LinNasType.BODY_SMALL.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(R.string.storage_suggest_reclaim_note),
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    val enabled = !selection.isEmpty
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (enabled) colors.danger.copy(alpha = 0.14f) else colors.surfaceHigh)
                            .clickable(enabled = enabled) { pending.value = selection }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    ) {
                        Text(
                            stringResource(R.string.storage_suggest_clean_selected),
                            fontSize = LinNasType.BODY_SMALL.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (enabled) colors.danger else colors.textDim,
                        )
                    }
                }
            }

            pending.value?.let { target ->
                ConfirmDialog(
                    title = stringResource(R.string.storage_suggest_confirm_title),
                    text = stringResource(
                        R.string.storage_suggest_confirm_text,
                        target.fileCount,
                        suggestBytesText(target.totalBytes),
                    ),
                    confirmText = stringResource(R.string.storage_suggest_confirm_ok),
                    destructive = true,
                    onDismiss = { pending.value = null },
                    onConfirm = {
                        pending.value = null
                        selected.value = emptySet()
                        onClean(selectedPaths(items, target.selectedIds))
                    },
                )
            }
        }
    }

    /** 卡内轻量文字按钮(主色),用于「选择 / 完成 / 全选 / 反选」。 */
    @Composable
    private fun SuggestTextAction(text: String, onClick: () -> Unit) {
        Text(
            text,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Medium,
            color = LocalLinNasColors.current.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick)
                // 触控命中区 ≥48dp
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }

    private fun suggestKindIcon(kind: String): Int = when (kind) {
        SUGGEST_KIND_DUPLICATE -> R.drawable.ic_sweep
        SUGGEST_KIND_STALE -> R.drawable.ic_history
        else -> R.drawable.ic_file
    }

    @Composable
    private fun suggestKindTint(kind: String): Color = when (kind) {
        SUGGEST_KIND_DUPLICATE -> LinNasAccents.amber
        SUGGEST_KIND_STALE -> LinNasAccents.lilac
        else -> LocalLinNasColors.current.primary
    }

    /**
     * 单条建议：单条模式点整行展开/收起 paths(最多 5 条)，行尾「清理」触发二次确认；
     * 多选模式左侧换成勾选框，点整行切换勾选、不展开。
     */
    @Composable
    private fun SuggestRow(
        item: StorageSuggestion,
        selecting: Boolean,
        checked: Boolean,
        onToggle: () -> Unit,
        onShowFile: (JSONObject) -> Unit,
        onClean: () -> Unit,
    ) {
        val colors = LocalLinNasColors.current
        val expanded = remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { if (selecting) onToggle() else expanded.value = !expanded.value }
                    .padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onToggle() },
                        colors = CheckboxDefaults.colors(checkedColor = colors.primary),
                        modifier = Modifier.size(32.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                } else {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(suggestKindIcon(item.kind)),
                            contentDescription = null,
                            tint = suggestKindTint(item.kind),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.text,
                        maxLines = 2,
                    )
                    Text(
                        stringResource(
                            R.string.storage_suggest_row_meta,
                            suggestBytesText(item.bytes),
                            item.count,
                        ),
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                    )
                    if (item.detail.isNotBlank()) {
                        Text(
                            item.detail,
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!selecting) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(colors.danger.copy(alpha = 0.14f))
                            .clickable { onClean() }
                            // 触控命中区 ≥48dp
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            stringResource(R.string.storage_suggest_clean),
                            fontSize = LinNasType.CAPTION.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.danger,
                        )
                    }
                }
            }
            if (!selecting && expanded.value) {
                val shown = item.paths.take(5)
                shown.forEach { path ->
                    Text(
                        path,
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onShowFile(
                                    JSONObject()
                                        .put("path", path)
                                        .put("name", path.trimEnd('/').substringAfterLast('/')),
                                )
                            }
                            .padding(start = 40.dp, top = 6.dp, bottom = 6.dp),
                    )
                }
                if (item.paths.size > shown.size) {
                    Text(
                        stringResource(R.string.storage_suggest_more_paths, item.paths.size - shown.size),
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                        modifier = Modifier.padding(start = 40.dp, top = 2.dp, bottom = 6.dp),
                    )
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
    private fun CleanupCard(
        dup: JSONObject?,
        large: JSONObject?,
        onShowFile: (JSONObject) -> Unit,
        onScanDup: () -> Unit,
        onOpenTrash: () -> Unit,
    ) {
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
                onClick = { onScanDup() },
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
                onClick = { first?.let(onShowFile) },
            )
            CleanupRow(
                icon = R.drawable.ic_trash_bin,
                title = stringResource(R.string.storage_cleanup_trash),
                sub = stringResource(R.string.storage_cleanup_trash_sub),
                badge = null,
                onClick = { onOpenTrash() },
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
    private fun LargeCard(large: JSONObject?, onShowFile: (JSONObject) -> Unit) {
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
                    onClick = { onShowFile(f) },
                )
            }
        }
    }

    @Composable
    private fun DupCard(dup: JSONObject?, onScanDup: () -> Unit, onShowDupGroups: (JSONArray) -> Unit) {
        val scanning = dup?.optBoolean("scanning") ?: false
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
                enabled = !scanning,
            ) { if (!scanning) onScanDup() }
            if (groups.length() > 0) {
                SubAction(stringResource(R.string.storage_view_dup_groups)) { onShowDupGroups(groups) }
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

/** 时间戳(秒)→ "MM-dd HH:mm";0 返回 "-"。原为 ScreenScaffold 的 protected 成员,拆出后本地保留一份。 */
private fun formatTs(sec: Long): String =
    if (sec <= 0) "-" else java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(sec * 1000))
