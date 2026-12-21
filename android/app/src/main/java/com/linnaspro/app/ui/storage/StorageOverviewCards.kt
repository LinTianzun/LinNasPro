package com.linnaspro.app.ui.storage

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FileFormat
import com.linnaspro.app.R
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
