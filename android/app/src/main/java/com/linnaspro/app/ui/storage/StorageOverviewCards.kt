package com.linnaspro.app.ui.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
import org.json.JSONArray
import org.json.JSONObject
@Composable
internal fun CardHead(title: String, sub: String) {
    val colors = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
        if (sub.isNotBlank()) {
            Text(sub, fontSize = 12.sp, color = colors.textDim, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
internal fun OverviewCard(summary: JSONObject?) {
    SubSection(stringResource(R.string.label_overview))
    SubCard {
        CardHead(stringResource(R.string.storage_card_title), stringResource(R.string.storage_card_sub))
        if (summary == null) {
            SubNote(stringResource(R.string.storage_index_off))
            return@SubCard
        }
        val colors = LocalLinNasColors.current
        val totalFiles = summary.optLong("totalFiles")
        val totalBytes = summary.optLong("totalBytes")
        val libs = summary.optJSONArray("libs") ?: JSONArray()
        // 两个汇总数字卡
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                stringResource(R.string.storage_total_files) to totalFiles.toString(),
                stringResource(R.string.storage_total_bytes) to FileFormat.size(totalBytes),
            ).forEach { (label, value) ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceHigh).padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(label, fontSize = LinNasType.CAPTION.sp, color = colors.textDim)
                    Spacer(Modifier.height(3.dp))
                    Text(value, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                }
            }
        }
        val maxBytes = (0 until libs.length())
            .map { libs.optJSONObject(it)?.optLong("bytes") ?: 0L }
            .maxOrNull()?.coerceAtLeast(1L) ?: 1L
        for (i in 0 until libs.length()) {
            val lib = libs.optJSONObject(i) ?: continue
            val bytes = lib.optLong("bytes").coerceAtLeast(0L)
            val files = lib.optLong("files")
            val share = if (totalBytes > 0) (bytes * 100.0 / totalBytes).toInt().coerceIn(0, 100) else 0
            val tint = LinNasAccents.palette[i % LinNasAccents.palette.size]
            val name = lib.optString("name").ifBlank { lib.optString("id") }
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(999.dp)).background(tint))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        name,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.storage_kind_value, FileFormat.size(bytes), share),
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                        .background(colors.text.copy(alpha = 0.08f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth((bytes.toFloat() / maxBytes).coerceIn(0f, 1f))
                            .fillMaxHeight().clip(RoundedCornerShape(999.dp)).background(tint),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.storage_lib_line, FileFormat.size(bytes), files),
                    fontSize = LinNasType.CAPTION.sp,
                    color = colors.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (libs.length() == 0) {
            Text(
                stringResource(R.string.storage_card_sub),
                fontSize = LinNasType.CAPTION.sp,
                color = colors.textDim,
            )
        }
    }
}

@Composable
internal fun DisksCard(resp: JSONObject?) {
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
        val colors = LocalLinNasColors.current
        for (i in 0 until disks.length()) {
            val d = disks.optJSONObject(i) ?: continue
            val health = d.optString("healthStatus").ifBlank { "Unknown" }
            val healthy = health.equals("Healthy", ignoreCase = true)
            val tint = if (healthy) LinNasAccents.green else LinNasAccents.amber
            val title = d.optString("drive").ifBlank { "-" } + " · " + d.optString("model").ifBlank { stringResource(R.string.storage_unknown_model) }
            val total = d.optLong("totalGB").coerceAtLeast(0L)
            val free = d.optLong("freeGB").coerceAtLeast(0L)
            val used = (total - free).coerceAtLeast(0L)
            val pct = if (total > 0) (used * 100.0 / total).toInt().coerceIn(0, 100) else 0
            val use = if (total > 0) stringResource(R.string.storage_used_gb, used, total) else ""
            Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp)).background(tint.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(health, fontSize = LinNasType.OVERLINE.sp, color = tint, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                        .background(colors.text.copy(alpha = 0.08f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(pct / 100f).fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (pct >= 90) colors.danger else colors.primary),
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    listOf(
                        d.optString("mediaType").ifBlank { stringResource(R.string.storage_unknown_media) },
                        pct.toString() + "%",
                        use,
                    ).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = LinNasType.CAPTION.sp,
                    color = colors.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun LargeCard(large: JSONObject?, onShowFile: (JSONObject) -> Unit) {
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
