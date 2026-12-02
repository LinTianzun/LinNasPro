package com.linnaspro.app.ui.files

import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import android.text.format.Formatter
import com.linnaspro.app.DiskInfo
import com.linnaspro.app.Entry
import com.linnaspro.app.FileFormat
import com.linnaspro.app.FileKinds
import com.linnaspro.app.Haptics
import com.linnaspro.app.ListRow
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import androidx.compose.ui.res.stringResource

/**
 * Phase B③-5b:文件页的列表 / 网格由 Compose 渲染(替换 FileListAdapter / FileGridAdapter)。
 *
 * 行内容、缩略图规则、隐藏徽标、多选勾选、续播标签与旧适配器 1:1;缩略图仍走 Coil
 * (用 AndroidView 包 ImageView,避免引入 coil-compose 依赖)。
 */

/** 文件列表的可观察状态。 */
@Stable
class FilesListState {
    var rows: List<ListRow> by mutableStateOf(emptyList())
    var gridMode by mutableStateOf(false)
    var selecting by mutableStateOf(false)
    var selected: Set<String> by mutableStateOf(emptySet())
    var hidden: Set<String> by mutableStateOf(emptySet())
    var resumeLabels: Map<String, Int> by mutableStateOf(emptyMap())
    var basePath: String = ""
    /** 存储库容量(来自 /api/disks,按存储库 id 关联;缺失视为离线)。 */
    var libDisks: Map<String, DiskInfo> by mutableStateOf(emptyMap())
    /** 当前所在存储库是否只读(根视图为 false)。 */
    var readOnly: Boolean by mutableStateOf(false)
}

/** 行的稳定 key(用于 Compose 列表复用)。 */
internal fun rowKey(row: ListRow, basePath: String): String = when (row) {
    is ListRow.Lib -> "lib:${row.lib.id}"
    is ListRow.FileRow -> row.e.vpath ?: if (basePath.isNotEmpty()) "$basePath/${row.e.name}" else row.e.name
}

/** 行的虚拟路径(目录列表里 Entry.vpath 为空,需要用 basePath 拼)。 */
internal fun rowVpath(e: Entry, basePath: String): String =
    e.vpath ?: if (basePath.isNotEmpty()) "$basePath/${e.name}" else e.name

/** 副标题的语义类型(文案由 UI 层按当前语言拼)。 */
internal sealed interface RowMeta {
    data class Lib(val path: String, val readOnly: Boolean) : RowMeta
    data class Resume(val minutes: Int) : RowMeta
    object Folder : RowMeta
    data class Plain(val text: String) : RowMeta
}

/** 行的副标题类型:目录固定「文件夹」,文件优先续播,否则「大小 · 日期」。 */
internal fun rowMetaKind(row: ListRow, resumeLabels: Map<String, Int>, basePath: String): RowMeta = when (row) {
    is ListRow.Lib -> RowMeta.Lib(row.lib.path, row.lib.readOnly)
    is ListRow.FileRow -> {
        val e = row.e
        if (e.isDir) {
            RowMeta.Folder
        } else {
            val resume = resumeLabels[rowVpath(e, basePath)]?.takeIf { it > 0 }
            if (resume != null) {
                RowMeta.Resume(resume)
            } else {
                RowMeta.Plain(
                    FileFormat.size(e.size) + if (e.modTime > 0) "  ·  " + FileFormat.date(e.modTime) else "",
                )
            }
        }
    }
}

/** 副标题文案(Compose 侧按当前语言渲染)。 */
@Composable
private fun rowMetaText(row: ListRow, resumeLabels: Map<String, Int>, basePath: String): String =
    when (val meta = rowMetaKind(row, resumeLabels, basePath)) {
        is RowMeta.Lib -> meta.path + if (meta.readOnly) "  ·  " + stringResource(R.string.files_read_only) else meta.path
        is RowMeta.Resume -> stringResource(R.string.files_resume_meta, meta.minutes)
        RowMeta.Folder -> stringResource(R.string.files_folder)
        is RowMeta.Plain -> meta.text
    }

/** 图标与着色:视频/图片/音频用主色,其他用次级色;目录用文件夹图标。 */
internal fun rowIcon(row: ListRow): Pair<Int, Boolean> = when (row) {
    is ListRow.Lib -> R.drawable.ic_cloud to true
    is ListRow.FileRow -> {
        val e = row.e
        val ext = e.name.substringAfterLast('.', "").lowercase()
        when {
            e.isDir -> R.drawable.ic_folder to true
            ext in FileKinds.VIDEO -> R.drawable.ic_video to true
            ext in FileKinds.IMAGE -> R.drawable.ic_image to true
            ext in FileKinds.AUDIO -> R.drawable.ic_music to true
            else -> R.drawable.ic_file to false
        }
    }
}

/** 是否已有可用的封面(视频 / 图片且有 vpath)。 */
internal fun rowThumb(x: ListRow, basePath: String): String? {
    if (x !is ListRow.FileRow) return null
    val e = x.e
    if (e.isDir) return null
    val ext = e.name.substringAfterLast('.', "").lowercase()
    if (ext !in FileKinds.VIDEO && ext !in FileKinds.IMAGE) return null
    val vp = e.vpath ?: if (basePath.isNotEmpty()) "$basePath/${e.name}" else ""
    return vp.ifEmpty { null }
}

@Composable
fun FilesList(
    state: FilesListState,
    thumbUrlOf: (String) -> String,
    onOpen: (ListRow) -> Unit,
    onMore: (ListRow, View) -> Unit,
    onLongPress: (ListRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.gridMode) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 104.dp),
        ) {
            if (state.readOnly && !state.selecting) {
                item(key = "readonly-banner") { ReadOnlyBanner() }
            }
            items(state.rows, key = { rowKey(it, state.basePath) }) { row ->
                if (row is ListRow.Lib) {
                    LibCard(row = row, state = state, onOpen = onOpen, onMore = onMore, onLongPress = onLongPress)
                    return@items
                }
                FileGridCard(
                    row = row,
                    state = state,
                    thumbUrlOf = thumbUrlOf,
                    onOpen = onOpen,
                    onMore = onMore,
                    onLongPress = onLongPress,
                )
            }
        }
    } else {
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 104.dp),
        ) {
            if (state.readOnly && !state.selecting) {
                item(key = "readonly-banner") { ReadOnlyBanner() }
            }
            items(state.rows, key = { rowKey(it, state.basePath) }) { row ->
                if (row is ListRow.Lib) {
                    LibCard(row = row, state = state, onOpen = onOpen, onMore = onMore, onLongPress = onLongPress)
                    return@items
                }
                FileListRowItem(
                    row = row,
                    state = state,
                    thumbUrlOf = thumbUrlOf,
                    onOpen = onOpen,
                    onMore = onMore,
                    onLongPress = onLongPress,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileListRowItem(
    row: ListRow,
    state: FilesListState,
    thumbUrlOf: (String) -> String,
    onOpen: (ListRow) -> Unit,
    onMore: (ListRow, View) -> Unit,
    onLongPress: (ListRow) -> Unit,
) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    val key = rowKey(row, state.basePath)
    val checked = state.selecting && row is ListRow.FileRow && key in state.selected
    val showCheck = state.selecting && row is ListRow.FileRow
    val hidden = row is ListRow.FileRow && key in state.hidden
    val thumb = rowThumb(row, state.basePath)
    val (iconRes, primaryTint) = rowIcon(row)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 0.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (checked) colors.primary.copy(alpha = 0.14f) else colors.surface)
            .combinedClickable(
                onClick = {
                    if (state.selecting) Haptics.selection(view)
                    onOpen(row)
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onLongPress(row)
                },
            )
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                ThumbImage(url = thumbUrlOf(thumb), modifier = Modifier.fillMaxSize())
            } else {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = if (primaryTint) colors.primary else colors.textDim,
                    modifier = Modifier.size(24.dp),
                )
            }
            if (hidden) {
                BadgeIcon(R.drawable.ic_eye_off, Modifier.align(Alignment.TopEnd).padding(2.dp))
            }
            if (showCheck) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(2.dp)
                        .size(18.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.primary.copy(alpha = if (checked) 1f else 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sheet_check),
                        contentDescription = stringResource(R.string.action_selected),
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            val name = when (row) {
                is ListRow.Lib -> row.lib.name
                is ListRow.FileRow -> row.e.name
            }
            Text(
                text = name,
                color = colors.text,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = rowMetaText(row, state.resumeLabels, state.basePath),
                color = colors.textDim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        if (!state.selecting && row is ListRow.FileRow) {
            Icon(
                painter = painterResource(R.drawable.ic_more),
                contentDescription = stringResource(R.string.action_more),
                tint = colors.textDim,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onMore(row, view) }
                    .padding(12.dp),
            )
        }
    }
}

@Composable
private fun ReadOnlyBanner() {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.primary.copy(alpha = 0.10f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_eye_off),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.files_read_only_banner),
            color = colors.primary,
            fontSize = 11.sp,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** 存储库 id 对应的磁盘信息(缺省 = 离线/未知)。 */
internal fun libDiskOf(libId: String, disks: Map<String, DiskInfo>): DiskInfo? = disks[libId]

/** 已用空间占比(0..1);无磁盘信息或总量为 0 时为 null。 */
internal fun libUsedFraction(disk: DiskInfo?): Float? {
    if (disk == null || disk.totalMB <= 0) return null
    return ((disk.totalMB - disk.freeMB).toFloat() / disk.totalMB.toFloat()).coerceIn(0f, 1f)
}

/** 根视图的「库卡」:容量细条 + 可用空间 + 只读/离线 chip(v4 预览 §文件库卡)。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibCard(
    row: ListRow.Lib,
    state: FilesListState,
    onOpen: (ListRow) -> Unit,
    onMore: (ListRow, View) -> Unit,
    onLongPress: (ListRow) -> Unit,
) {
    val colors = LocalLinNasColors.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val lib = row.lib
    val disk = libDiskOf(lib.id, state.libDisks)
    val offline = state.libDisks.isNotEmpty() && disk == null
    val usedPercent = libUsedFraction(disk)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .border(1.dp, colors.outline.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = { onOpen(row) },
                onLongClick = { Haptics.longPress(view); onLongPress(row) },
            )
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(colors.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_cloud),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = lib.name,
                        color = colors.text,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (lib.readOnly) {
                        Spacer(Modifier.width(6.dp))
                        LibChip(stringResource(R.string.files_read_only), colors.primary)
                    }
                    if (offline) {
                        Spacer(Modifier.width(6.dp))
                        LibChip(stringResource(R.string.files_lib_offline), colors.textDim)
                    }
                }
                Text(
                    text = lib.path,
                    color = colors.textDim,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
                if (disk != null && usedPercent != null) {
                    Box(
                        Modifier.fillMaxWidth().padding(top = 8.dp).height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(colors.surfaceHigh),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(usedPercent).height(4.dp)
                                .background(colors.primary),
                        )
                    }
                    Text(
                        text = stringResource(
                            R.string.files_lib_free,
                            Formatter.formatShortFileSize(ctx, disk.freeMB * 1024L * 1024L),
                            Formatter.formatShortFileSize(ctx, disk.totalMB * 1024L * 1024L),
                        ),
                        color = colors.textDim,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                }
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = colors.textDim,
                modifier = Modifier.padding(start = 4.dp).size(18.dp),
            )
        }
    }
}

@Composable
private fun LibChip(text: String, tint: Color) {
    Text(
        text = text,
        color = tint,
        fontSize = 10.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridCard(
    row: ListRow,
    state: FilesListState,
    thumbUrlOf: (String) -> String,
    onOpen: (ListRow) -> Unit,
    onMore: (ListRow, View) -> Unit,
    onLongPress: (ListRow) -> Unit,
) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    val key = rowKey(row, state.basePath)
    val checked = state.selecting && row is ListRow.FileRow && key in state.selected
    val showCheck = state.selecting && row is ListRow.FileRow
    val hidden = row is ListRow.FileRow && key in state.hidden
    val thumb = rowThumb(row, state.basePath)

    Column(
        modifier = Modifier
            .padding(8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (checked) colors.primary.copy(alpha = 0.14f) else colors.surface)
            .border(1.dp, colors.outline, RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = {
                    if (state.selecting) Haptics.selection(view)
                    onOpen(row)
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onLongPress(row)
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(128.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                ThumbImage(url = thumbUrlOf(thumb), modifier = Modifier.fillMaxSize())
            } else {
                val (iconRes, primaryTint) = rowIcon(row)
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = if (primaryTint) colors.primary else colors.textDim,
                    modifier = Modifier.size(34.dp),
                )
            }
            if (hidden) {
                BadgeIcon(R.drawable.ic_eye_off, Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
            if (showCheck) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.primary.copy(alpha = if (checked) 1f else 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sheet_check),
                        contentDescription = stringResource(R.string.action_selected),
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        val name = when (row) {
            is ListRow.Lib -> row.lib.name
            is ListRow.FileRow -> row.e.name
        }
        Text(
            text = name,
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
        )
    }
}

@Composable
private fun BadgeIcon(iconRes: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(16.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xCC000000)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = stringResource(R.string.files_hidden_badge),
            tint = Color.White,
            modifier = Modifier.size(12.dp),
        )
    }
}

/** Coil 缩略图(AndroidView 包 ImageView,避免新增 coil-compose 依赖)。 */
@Composable
private fun ThumbImage(url: String, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
        },
        update = { view ->
            view.load(url) {
                crossfade(true)
                placeholder(R.drawable.ic_image)
                error(R.drawable.ic_image)
            }
        },
    )
}

/** 供单测使用的排序后行键列表(与 Compose key 一致)。 */
internal fun rowKeys(rows: List<ListRow>, basePath: String): List<String> = rows.map { rowKey(it, basePath) }

