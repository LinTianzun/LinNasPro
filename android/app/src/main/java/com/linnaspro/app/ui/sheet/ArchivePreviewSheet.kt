package com.linnaspro.app.ui.sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.ArchiveEntry
import com.linnaspro.app.ArchiveListing
import com.linnaspro.app.FileFormat
import com.linnaspro.app.LinNasProApp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.ui.errtext.ErrorText

/**
 * 压缩包内容预览弹层:对齐 Web 的压缩包预览,只读列出归档条目,不落盘、不解密。
 * 目录可进入 / 返回上一级;文件显示未压缩大小;不安全 / 加密 / 符号链接 / 不支持条目给出标记。
 */
data class ArchivePreviewState(
    val vpath: String,
    val title: String,
    /** 按归档内目录加载当前页;dir 为空串表示根目录。 */
    val load: suspend (dir: String) -> ArchiveListing,
)

@Composable
fun ArchivePreviewSheet(state: ArchivePreviewState, onDismiss: () -> Unit) {
    val drag = rememberSheetDragState(onDismiss)
    val lin = LocalLinNasColors.current
    var dir by rememberSaveable { mutableStateOf("") }
    var listing by remember { mutableStateOf<ArchiveListing?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(dir) {
        loading = true
        error = null
        listing = try {
            state.load(dir)
        } catch (e: Exception) {
            val app = LinNasProApp.instance
            error = if (app != null) ErrorText.reason(app, e) else e.message.orEmpty()
            null
        }
        loading = false
    }

    val loadingText = stringResource(R.string.archive_preview_loading)
    val emptyText = stringResource(R.string.archive_preview_empty)
    val truncatedText = stringResource(R.string.archive_preview_truncated)
    val rootText = stringResource(R.string.archive_preview_root)
    val upText = stringResource(R.string.archive_preview_up)
    val unsafeText = stringResource(R.string.archive_preview_unsafe)
    val encryptedText = stringResource(R.string.archive_preview_encrypted)
    val symlinkText = stringResource(R.string.archive_preview_symlink)
    val unsupportedText = stringResource(R.string.archive_preview_unsupported)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            PanelColumn(drag = drag) {
                SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = state.title.ifBlank { listing?.name.orEmpty() },
                            color = lin.text,
                            fontWeight = FontWeight.Bold,
                            fontSize = LinNasType.SUBTITLE.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val summary = listing?.let {
                            stringResource(
                                R.string.archive_preview_summary,
                                it.files,
                                FileFormat.size(it.totalSize),
                            )
                        }.orEmpty()
                        if (summary.isNotBlank()) {
                            Text(summary, color = lin.textDim, fontSize = LinNasType.CAPTION.sp)
                        }
                    }
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.action_close),
                            tint = lin.textDim,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .then(if (dir.isNotBlank()) Modifier.clickable {
                            dir = dir.substringBeforeLast('/', "")
                        } else Modifier)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (dir.isNotBlank()) {
                        Icon(
                            painter = painterResource(R.drawable.ic_back),
                            contentDescription = upText,
                            tint = lin.textDim,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = if (dir.isBlank()) rootText else "$upText  /$dir",
                        color = lin.textDim,
                        fontSize = LinNasType.CAPTION.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .then(
                            if (loading || !error.isNullOrBlank()) Modifier
                            else Modifier.verticalScroll(rememberScrollState()),
                        ),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val err = error
                    val cur = listing
                    when {
                        loading -> Text(
                            loadingText,
                            color = lin.textDim,
                            fontSize = LinNasType.CAPTION.sp,
                            modifier = Modifier.padding(8.dp),
                        )
                        !err.isNullOrBlank() -> Text(
                            err,
                            color = lin.danger,
                            fontSize = LinNasType.CAPTION.sp,
                            modifier = Modifier.padding(8.dp),
                        )
                        cur == null || cur.entries.isEmpty() -> Text(
                            emptyText,
                            color = lin.textDim,
                            fontSize = LinNasType.CAPTION.sp,
                            modifier = Modifier.padding(8.dp),
                        )
                        else -> cur.entries.forEach { entry ->
                            ArchiveEntryRow(
                                entry = entry,
                                unsafeText = unsafeText,
                                encryptedText = encryptedText,
                                symlinkText = symlinkText,
                                unsupportedText = unsupportedText,
                                onEnter = { dir = entry.name.trimEnd('/') },
                            )
                        }
                    }
                }

                if (listing?.truncated == true && !loading) {
                    Text(truncatedText, color = lin.textDim, fontSize = LinNasType.CAPTION.sp)
                }
            }
        }
    }
}

@Composable
private fun ArchiveEntryRow(
    entry: ArchiveEntry,
    unsafeText: String,
    encryptedText: String,
    symlinkText: String,
    unsupportedText: String,
    onEnter: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    val canEnter = entry.isDir && !entry.unsafe
    val parts = ArrayList<String>(2)
    if (!entry.isDir && entry.size > 0) parts += FileFormat.size(entry.size)
    if (entry.unsafe) parts += unsafeText
    if (entry.encrypted) parts += encryptedText
    if (entry.symlink) parts += symlinkText
    if (entry.unsupported) parts += unsupportedText
    val meta = parts.joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(if (canEnter) Modifier.clickable { onEnter() } else Modifier)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = painterResource(if (entry.isDir) R.drawable.ic_folder else R.drawable.ic_file),
            contentDescription = null,
            tint = lin.textDim,
            modifier = Modifier.size(18.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.rel,
                color = if (entry.unsafe) lin.textDim else lin.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotBlank()) {
                Text(meta, color = lin.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (canEnter) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = lin.textDim,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}