package com.linnaspro.app.ui.backup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 「在存储库里选路径」的备份目录选择器。
 *
 * 数据加载在 `BackupActivity`(IO 线程调 `/api/libs` 与 `/api/ls`),本文件只做渲染:
 * 无路径时列出存储库,选中库后逐级浏览子目录,底部「选择此目录」确认。
 * 保存的始终是虚拟路径(`/libId/相对子路径`),与服务端 `/api/backup/prefs`、
 * `BackupConfig.targetDir` 的旧值格式完全一致;物理路径只作展示。
 */
data class BackupDirPickerState(
    /** 当前浏览位置:空串表示「存储库列表」,否则是 `/libId/...` 虚拟路径。 */
    val path: String = "",
    val libs: List<Library> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

/** 库根虚拟路径。 */
internal fun libraryVirtualPath(lib: Library): String = "/" + lib.id

/** 子目录虚拟路径(父路径去尾斜杠后拼一段)。 */
internal fun childVirtualPath(parent: String, name: String): String =
    parent.trimEnd('/') + "/" + name

/** 上一级:库根再往上回到「存储库列表」。 */
internal fun parentVirtualPath(path: String): String = path.substringBeforeLast('/', "")

/**
 * 虚拟路径 → 服务端物理路径;库不存在时返回空串。
 * 盘符路径按反斜杠拼接(Windows 服务端),其余按正斜杠。
 */
internal fun physicalDirForVirtual(libs: List<Library>, vpath: String): String {
    val v = vpath.trim()
    if (!v.startsWith("/")) return ""
    val lib = libs.firstOrNull { l ->
        l.id.isNotBlank() && (v == libraryVirtualPath(l) || v.startsWith(libraryVirtualPath(l) + "/"))
    } ?: return ""
    val base = lib.path.trim()
    if (base.isBlank()) return ""
    val relative = v.removePrefix(libraryVirtualPath(lib)).trim('/')
    if (relative.isBlank()) return base
    val windowsStyle = base.contains('\\') && !base.contains('/')
    val sep = if (windowsStyle) '\\' else '/'
    val rest = if (windowsStyle) relative.replace('/', '\\') else relative
    return base.trimEnd('/', '\\') + sep + rest
}

@Composable
fun BackupDirPickerDialog(
    state: BackupDirPickerState,
    onOpenLib: (Library) -> Unit,
    onEnter: (String) -> Unit,
    onUp: () -> Unit,
    onConfirm: (String) -> Unit,
    onManual: () -> Unit,
    onDismiss: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    val shape = RoundedCornerShape(20.dp)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.84f)
                    .clip(shape)
                    .background(lin.ink)
                    .border(1.dp, lin.outline.copy(alpha = 0.7f), shape)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                PickerHeader(path = state.path, onDismiss = onDismiss)
                PickerPathLine(path = state.path)
                Box(Modifier.fillMaxWidth().height(1.dp).background(lin.outline.copy(alpha = 0.5f)))
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    if (state.path.isBlank()) {
                        item(key = "libs-label") {
                            Text(
                                text = stringResource(R.string.backup_pick_libs),
                                color = lin.textDim,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(start = 2.dp, top = 12.dp, bottom = 6.dp),
                            )
                        }
                        val libs = state.libs.filter { it.enabled }
                        items(libs, key = { it.id }) { lib ->
                            LibraryRow(lib = lib, onClick = { onOpenLib(lib) })
                        }
                        if (libs.isEmpty() && !state.loading) {
                            item(key = "no-lib") {
                                PickerNotes(
                                    primary = state.error ?: stringResource(R.string.backup_pick_no_lib),
                                    secondary = null,
                                )
                            }
                        }
                    } else {
                        item(key = "up") {
                            UpRow(onClick = onUp)
                        }
                        val dirs = state.entries.filter { it.isDir }
                        items(dirs, key = { it.name }) { dir ->
                            DirRow(
                                name = dir.name,
                                onClick = { onEnter(childVirtualPath(state.path, dir.name)) },
                            )
                        }
                        if (dirs.isEmpty() && !state.loading) {
                            item(key = "empty") {
                                PickerNotes(
                                    primary = state.error ?: stringResource(R.string.backup_pick_empty),
                                    secondary = null,
                                )
                            }
                        }
                    }
                    if (state.loading) {
                        item(key = "loading") {
                            PickerNotes(primary = stringResource(R.string.backup_pick_loading), secondary = null)
                        }
                    }
                }
                val physical = physicalDirForVirtual(state.libs, state.path)
                if (physical.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.backup_physical_path, physical),
                        color = lin.textDim,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onManual) {
                        Text(stringResource(R.string.backup_pick_manual), color = lin.textDim, fontSize = 12.sp)
                    }
                    Box(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.backup_cancel), color = lin.textDim, fontSize = 12.sp)
                    }
                    val confirmShape = RoundedCornerShape(10.dp)
                    Text(
                        text = stringResource(R.string.backup_pick_pick),
                        color = if (state.path.isBlank()) lin.textDim else lin.onPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clip(confirmShape)
                            .background(if (state.path.isBlank()) lin.surfaceHigh else lin.primary)
                            .clickable(enabled = state.path.isNotBlank()) { onConfirm(state.path) }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerHeader(path: String, onDismiss: () -> Unit) {
    val lin = LocalLinNasColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.backup_pick_title),
                color = lin.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (path.isBlank()) stringResource(
                    R.string.backup_pick_libs
                ) else path,
                color = lin.textDim,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(999.dp)).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.action_close),
                tint = lin.textDim,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 当前路径提示:库根显示 `存储库`,子目录显示完整虚拟路径。 */
@Composable
private fun PickerPathLine(path: String) {
    if (path.isBlank()) return
    val lin = LocalLinNasColors.current
    Text(
        text = stringResource(R.string.backup_will_backup_to, path),
        color = lin.textDim,
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
    )
}

@Composable
private fun LibraryRow(lib: Library, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(lin.surface)
            .clickable(enabled = !lib.readOnly, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_library),
            contentDescription = null,
            tint = lin.primary,
            modifier = Modifier.size(18.dp),
        )
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = lib.name.ifBlank { lib.id },
                color = if (lib.readOnly) lin.textDim else lin.text,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = lib.path,
                color = lin.textDim,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (lib.readOnly) {
            Text(
                text = stringResource(R.string.backup_pick_read_only),
                color = lin.textDim,
                fontSize = 10.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = lin.textDim.copy(alpha = 0.8f),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun UpRow(onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_back),
            contentDescription = null,
            tint = lin.textDim,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.backup_pick_up),
            color = lin.textDim,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun DirRow(name: String, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 5.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(lin.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_folder),
            contentDescription = null,
            tint = Color(0xFF41A98C),
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = name,
            color = lin.text,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 10.dp),
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = null,
            tint = lin.textDim.copy(alpha = 0.8f),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun PickerNotes(primary: String, secondary: String?) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(primary, color = lin.textDim, fontSize = 12.sp)
        if (secondary != null) {
            Text(
                text = secondary,
                color = lin.textDim.copy(alpha = 0.85f),
                fontSize = 10.5.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
