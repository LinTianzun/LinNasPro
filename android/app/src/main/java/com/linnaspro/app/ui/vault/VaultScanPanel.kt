package com.linnaspro.app.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FileFormat
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/** 保险箱体检:重复文件 / 损坏文件扫描结果面板(数据来自服务端后台扫描)。 */
@Composable
internal fun VaultScanPanel(
    ui: VaultUiState,
    onClose: () -> Unit,
    onRescan: () -> Unit,
    onDedupe: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalLinNasColors.current
    val dupMode = ui.scanMode == 1
    val title = stringResource(if (dupMode) R.string.vault_scan_dupes else R.string.vault_scan_integrity)
    val pct = if (ui.scanTotal > 0) (ui.scanScanned * 100 / ui.scanTotal).coerceIn(0, 100) else 0
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (dupMode) R.drawable.ic_archive else R.drawable.ic_sheet_check),
                    null,
                    tint = c.primary,
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = c.text, fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.vault_scan_intro), color = c.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.vault_scan_close), color = c.textDim, fontSize = LinNasType.BODY_SMALL.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (ui.scanRunning) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.surface)
                    .border(1.dp, c.outline.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                    .padding(14.dp),
            ) {
                Text(
                    stringResource(R.string.vault_scan_progress, ui.scanScanned, ui.scanTotal),
                    color = c.text,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(c.surfaceHigh),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(pct / 100f)
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(c.primary),
                    )
                }
                if (ui.scanCurrent.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.vault_scan_now, ui.scanCurrent),
                        color = c.textDim,
                        fontSize = LinNasType.CAPTION.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            return@Column
        }
        if (ui.scanError.isNotBlank()) {
            Text(ui.scanError, color = c.danger, fontSize = LinNasType.BODY_SMALL.sp, modifier = Modifier.padding(bottom = 8.dp))
        }
        if (!ui.scanDone) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRescan, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.vault_scan_start), color = c.primary, fontSize = LinNasType.BODY.sp)
            }
            return@Column
        }
        if (dupMode) {
            DupResultList(ui, c, onRescan, onDedupe)
        } else {
            DamagedResultList(ui, c, onRescan)
        }
    }
}

@Composable
private fun DupResultList(
    ui: VaultUiState,
    c: com.linnaspro.app.compose.LinNasColors,
    onRescan: () -> Unit,
    onDedupe: (List<String>) -> Unit,
) {
    val waste = ui.dupGroups.sumOf { it.waste }
    if (ui.dupGroups.isEmpty()) {
        EmptyScanResult(stringResource(R.string.vault_scan_dup_empty, ui.scanFiles), c, onRescan)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(
            stringResource(R.string.vault_scan_dup_summary, ui.dupGroups.size, FileFormat.size(waste)),
            color = c.textDim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRescan) {
            Text(stringResource(R.string.vault_scan_rescan), color = c.primary, fontSize = LinNasType.CAPTION.sp)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(ui.dupGroups, key = { it.hash + it.size }) { g ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.surface)
                    .border(1.dp, c.outline.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${FileFormat.size(g.size)} × ${g.files.size}",
                            color = c.text,
                            fontSize = LinNasType.BODY_SMALL.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            FileFormat.size(g.waste),
                            color = c.primary,
                            fontSize = LinNasType.CAPTION.sp,
                        )
                    }
                    if (g.files.size > 1) {
                        TextButton(onClick = { onDedupe(g.files.drop(1).map { it.path }) }) {
                            Text(stringResource(R.string.vault_scan_dedupe), color = c.danger, fontSize = LinNasType.CAPTION.sp)
                        }
                    }
                }
                g.files.forEachIndexed { i, f ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            stringResource(if (i == 0) R.string.vault_scan_keep else R.string.vault_scan_copy),
                            color = if (i == 0) c.success else c.textDim,
                            fontSize = LinNasType.CAPTION.sp,
                            modifier = Modifier.width(34.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(f.name, color = c.text, fontSize = LinNasType.BODY_SMALL.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (f.path != f.name) {
                                Text(f.path, color = c.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DamagedResultList(
    ui: VaultUiState,
    c: com.linnaspro.app.compose.LinNasColors,
    onRescan: () -> Unit,
) {
    if (ui.damagedFiles.isEmpty()) {
        EmptyScanResult(stringResource(R.string.vault_scan_damaged_empty, ui.scanFiles), c, onRescan)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(
            stringResource(R.string.vault_scan_damaged_summary, ui.damagedFiles.size),
            color = c.danger,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRescan) {
            Text(stringResource(R.string.vault_scan_rescan), color = c.primary, fontSize = LinNasType.CAPTION.sp)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ui.damagedFiles, key = { it.path }) { f ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.surface)
                    .border(1.dp, c.danger.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.name, color = c.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(FileFormat.size(f.size), color = c.textDim, fontSize = LinNasType.CAPTION.sp)
                }
                if (f.path != f.name) {
                    Text(f.path, color = c.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
                Text(f.reason, color = c.danger, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun EmptyScanResult(text: String, c: com.linnaspro.app.compose.LinNasColors, onRescan: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(R.drawable.ic_sheet_check), null, tint = c.success, modifier = Modifier.size(34.dp))
        Text(text, color = c.textDim, fontSize = LinNasType.BODY_SMALL.sp, modifier = Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onRescan, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.vault_scan_rescan), color = c.primary, fontSize = LinNasType.BODY_SMALL.sp)
        }
    }
}