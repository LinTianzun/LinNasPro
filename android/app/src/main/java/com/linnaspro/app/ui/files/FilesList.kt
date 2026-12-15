package com.linnaspro.app.ui.files
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.compose.LinNasAccents

import android.view.View
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linCardShadow
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import android.text.format.Formatter
import com.linnaspro.app.DiskInfo
import com.linnaspro.app.Entry
import com.linnaspro.app.FileFormat
import com.linnaspro.app.FileKinds
import com.linnaspro.app.FileVisual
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
    var basePath: String by mutableStateOf("")
    /** 根视图（未进入任何存储库）才展示跨库入口卡。 */
    val atRoot: Boolean get() = basePath.isEmpty()
    /** 存储库容量(来自 /api/disks,按存储库 id 关联;缺失视为离线)。 */
    var libDisks: Map<String, DiskInfo> by mutableStateOf(emptyMap())
    /** 当前所在存储库是否只读(根视图为 false)。 */
    var readOnly: Boolean by mutableStateOf(false)
    /** D1:大屏双栏时右栏详情选中的文件 vpath,左栏据此高亮;小屏恒为 null。 */
    var detailVpath: String? by mutableStateOf(null)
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
        // 统一口径:FileKinds.iconOf 覆盖视频/图片/音频/文档/压缩包/安装包,不再一律空白文件。
        FileKinds.iconOf(e.name, e.isDir) to FileKinds.emphasized(e.name, e.isDir)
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

/** 文件页根视图的跨库入口(设计稿:库卡下方的「我的收藏与合集 / 保险箱 / 文件分享 / 回收站」)。 */
enum class FilesExtra { FavoriteCollections, Favorites, Collections, Vault, Shares, Trash }

/** 库卡下方的四行卡:我的收藏与合集 / 保险箱 / 文件分享 / 回收站。 */
@Composable
private fun RootExtrasCard(onExtra: (FilesExtra) -> Unit) {
    val colors = LocalLinNasColors.current
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .linCardShadow(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .border(1.dp, colors.outline.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
    ) {
        ExtraRow(R.drawable.ic_star, colors.primary, stringResource(R.string.files_quick_favcol),
            stringResource(R.string.files_quick_favcol_meta), last = false) { onExtra(FilesExtra.FavoriteCollections) }
        ExtraRow(R.drawable.ic_lock, colors.primary, stringResource(R.string.files_quick_vault),
            stringResource(R.string.files_quick_vault_meta), last = false) { onExtra(FilesExtra.Vault) }
        ExtraRow(R.drawable.ic_link, colors.text, stringResource(R.string.files_quick_shares),
            stringResource(R.string.files_quick_shares_meta), last = false) { onExtra(FilesExtra.Shares) }
        ExtraRow(R.drawable.ic_trash_bin, colors.danger, stringResource(R.string.files_quick_trash),
            stringResource(R.string.files_quick_trash_meta), last = true) { onExtra(FilesExtra.Trash) }
    }
}

@Composable
private fun ExtraRow(
    icon: Int,
    tint: Color,
    title: String,
    meta: String,
    last: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(title, color = colors.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(
                    meta, color = colors.textDim, fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp),
                )
            }
            Icon(
                painterResource(R.drawable.ic_chevron), null, tint = colors.textDim,
                modifier = Modifier.size(15.dp),
            )
        }
        if (!last) {
            Box(Modifier.fillMaxWidth().padding(start = 52.dp).height(1.dp).background(colors.outline.copy(alpha = 0.35f)))
        }
    }
}

@Composable
fun FilesList(
    state: FilesListState,
    thumbUrlOf: (String) -> String,
    onOpen: (ListRow) -> Unit,
    onMore: (ListRow, View) -> Unit,
    onLongPress: (ListRow) -> Unit,
    modifier: Modifier = Modifier,
    onExtra: ((FilesExtra) -> Unit)? = null,
    /** 上传失败的文件数:> 0 时列表顶部显示「N 个文件上传失败 · 重试」聚合条。 */
    failedUploads: Int = 0,
    onRetryFailedUploads: (() -> Unit)? = null,
    onTopVisibility: ((Boolean) -> Unit)? = null,
) {
    val showExtras = onExtra != null && state.basePath.isEmpty() && !state.selecting
    val retryFailed = onRetryFailedUploads
    // B4:行分区只算一次 —— 原来在 Lazy scope 的 lambda 里现算,每次重组都要分配两个新 List
    // (2000 项的目录 = 每次重组 2 个 2000 元素列表)。
    val (libRows, fileRows) = remember(state.rows) { state.rows.partition { it is ListRow.Lib } }
    if (state.gridMode) {
        // P3:间距交给网格(8dp),卡片只留 4dp 外沿 —— 原来"卡 8dp + 页面 16dp"造成边缘 24dp 的大空白,
        // 两列格子被压窄,首屏能看到的文件更少。
        val gridState = remember { LazyGridState() }
        if (onTopVisibility != null) {
            LaunchedEffect(gridState) {
                snapshotFlow { gridState.firstVisibleItemIndex > 0 }.collect { onTopVisibility(it) }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 104.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (retryFailed != null && failedUploads > 0) {
                item(key = "upload-failed-banner", span = { GridItemSpan(maxLineSpan) }) {
                    UploadFailedBanner(count = failedUploads, onRetry = retryFailed)
                }
            }
            if (state.readOnly && !state.selecting) {
                item(key = "readonly-banner") { ReadOnlyBanner() }
            }
            // 存储库在网格模式下仍按整行展示(它有自己的三行信息结构,不能塞进两列格子)
            if (libRows.isNotEmpty()) {
                item(key = "libs", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        libRows.forEach { row ->
                            LibCard(row = row as ListRow.Lib, state = state, onOpen = onOpen, onMore = onMore, onLongPress = onLongPress)
                        }
                    }
                }
            }
            items(fileRows, key = { rowKey(it, state.basePath) }) { row ->
                FileGridCard(
                    row = row,
                    state = state,
                    thumbUrlOf = thumbUrlOf,
                    onOpen = onOpen,
                    onMore = onMore,
                    onLongPress = onLongPress,
                )
            }
            if (showExtras) {
                item(key = "root-extras", span = { GridItemSpan(maxLineSpan) }) {
                    RootExtrasCard(onExtra = onExtra!!)
                }
            }
        }
    } else {
        val listState = remember { LazyListState() }
        if (onTopVisibility != null) {
            LaunchedEffect(listState) {
                snapshotFlow { listState.firstVisibleItemIndex > 0 }.collect { onTopVisibility(it) }
            }
        }
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 104.dp),
        ) {
            if (retryFailed != null && failedUploads > 0) {
                item(key = "upload-failed-banner") {
                    UploadFailedBanner(count = failedUploads, onRetry = retryFailed)
                }
            }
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
            if (showExtras) {
                item(key = "root-extras") { RootExtrasCard(onExtra = onExtra!!) }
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
    val interaction = rememberPressSource()
    val key = rowKey(row, state.basePath)
    val checked = state.selecting && row is ListRow.FileRow && key in state.selected
    val showCheck = state.selecting && row is ListRow.FileRow
    val hidden = row is ListRow.FileRow && key in state.hidden
    // D1 双栏:右栏正在展示的文件在左栏高亮(多选态下让位给勾选底色)
    val detailSelected = !state.selecting && state.detailVpath != null && state.detailVpath == key
    val thumb = rowThumb(row, state.basePath)
    val (iconRes, primaryTint) = rowIcon(row)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 0.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            // P2:底色抬一档(比页面底更亮);选中/详情态在其上叠主色蒙层
            .background(Brush.verticalGradient(listOf(colors.surfaceHigh.copy(alpha = 0.55f), colors.surface)))
            .background(
                when {
                    checked -> colors.primary.copy(alpha = 0.14f)
                    detailSelected -> colors.primary.copy(alpha = 0.08f)
                    else -> Color.Transparent
                },
            )
            .then(
                if (detailSelected) {
                    Modifier.border(1.dp, colors.primary.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                } else {
                    Modifier
                },
            )
            // P2:按下时整行轻微缩放+压暗,替代会溢出圆角的 ripple
            .linPressScale(interaction, pressedScale = 0.99f, pressedAlpha = 0.88f)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    if (state.selecting) Haptics.selection(view) else Haptics.tap(view)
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
                ThumbImage(
                    url = thumbUrlOf(thumb),
                    contentDescription = rowDisplayName(row),
                    modifier = Modifier.fillMaxSize(),
                    placeholder = thumbPlaceholder(row),
                )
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
                fontSize = LinNasType.BODY.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = rowMetaText(row, state.resumeLabels, state.basePath),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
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
            fontSize = LinNasType.OVERLINE.sp,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * 上传失败聚合条:列表顶部单独一条,把多个失败文件合并成「N 个文件上传失败 · 重试」,
 * 点击重试全部(单条失败的重试仍在传输页);与只读条同一视觉规格,配色改用错误色。
 */
@Composable
private fun UploadFailedBanner(count: Int, onRetry: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.danger.copy(alpha = 0.10f))
            .clickable(onClick = onRetry)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_refresh),
            contentDescription = null,
            tint = colors.danger,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.upload_failed_batch, count),
            color = colors.danger,
            fontSize = LinNasType.OVERLINE.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        Text(
            text = "· " + stringResource(R.string.upload_retry_failed),
            color = colors.danger,
            fontSize = LinNasType.OVERLINE.sp,
            fontWeight = FontWeight.Medium,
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

/**
 * 根视图的「库卡」:紧凑三行(名称 / 容量·可用 / 细条)——对齐 v5 设计稿的文件页。
 * 右侧是读写 / 只读 / 离线状态 pill,不再用大图标 + 大留白。
 */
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
    val interaction = rememberPressSource()
    val lib = row.lib
    val disk = libDiskOf(lib.id, state.libDisks)
    val offline = state.libDisks.isNotEmpty() && disk == null
    val usedPercent = libUsedFraction(disk)
    val accentIdx = state.rows.filterIsInstance<ListRow.Lib>().indexOfFirst { it.lib.id == lib.id }
    val libAccents = LinNasAccents.palette
    val accent = libAccents[if (accentIdx < 0) 0 else accentIdx % libAccents.size]

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 3.dp)
            .linCardShadow(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
            .background(linCardBackground(raised = true))
            .border(1.dp, colors.outline.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .linPressScale(interaction, pressedScale = 0.965f, pressedAlpha = 0.88f)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    Haptics.tap(view)
                    onOpen(row)
                },
                onLongClick = { Haptics.longPress(view); onLongPress(row) },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_library),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = lib.name,
                color = colors.text,
                fontSize = LinNasType.BODY.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (disk != null && disk.totalMB > 0) {
                    stringResource(
                        R.string.files_lib_meta,
                        Formatter.formatShortFileSize(ctx, (disk.totalMB - disk.freeMB) * 1024L * 1024L),
                        Formatter.formatShortFileSize(ctx, disk.totalMB * 1024L * 1024L),
                        Formatter.formatShortFileSize(ctx, disk.freeMB * 1024L * 1024L),
                    )
                } else {
                    lib.path
                },
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
            if (disk != null && usedPercent != null) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.text.copy(alpha = 0.09f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(usedPercent).height(3.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (usedPercent > 0.9f) colors.danger else accent),
                    )
                }
            }
        }
        val (label, tint) = when {
            offline -> stringResource(R.string.files_lib_offline) to colors.textDim
            lib.readOnly -> stringResource(R.string.files_read_only) to colors.danger
            else -> stringResource(R.string.files_lib_writable) to colors.success
        }
        // 右侧状态组与箭头同基线并排,长库名时 Column(weight=1) 先省略,状态组不换行。
        Row(
            modifier = Modifier.padding(start = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibChip(label, tint)
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = colors.textDim,
                modifier = Modifier.padding(start = 5.dp).size(15.dp),
            )
        }
    }
}

@Composable
private fun LibChip(text: String, tint: Color) {
    Text(
        text = text,
        color = tint,
        fontSize = LinNasType.OVERLINE.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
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
    val interaction = rememberPressSource()
    val key = rowKey(row, state.basePath)
    val checked = state.selecting && row is ListRow.FileRow && key in state.selected
    val showCheck = state.selecting && row is ListRow.FileRow
    val hidden = row is ListRow.FileRow && key in state.hidden
    val detailSelected = !state.selecting && state.detailVpath != null && state.detailVpath == key
    val thumb = rowThumb(row, state.basePath)

    Column(
        modifier = Modifier
            .padding(4.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(14.dp))
            // P2:底色抬一档(比页面底更亮);选中/详情态在其上叠主色蒙层
            .background(Brush.verticalGradient(listOf(colors.surfaceHigh.copy(alpha = 0.55f), colors.surface)))
            .background(
                when {
                    checked -> colors.primary.copy(alpha = 0.14f)
                    detailSelected -> colors.primary.copy(alpha = 0.10f)
                    else -> Color.Transparent
                },
            )
            .border(
                1.dp,
                if (detailSelected) colors.primary.copy(alpha = 0.5f) else colors.outline,
                RoundedCornerShape(14.dp),
            )
            // P2:按下时整行轻微缩放+压暗,替代会溢出圆角的 ripple
            .linPressScale(interaction, pressedScale = 0.99f, pressedAlpha = 0.88f)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    if (state.selecting) Haptics.selection(view) else Haptics.tap(view)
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
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                ThumbImage(
                    url = thumbUrlOf(thumb),
                    contentDescription = rowDisplayName(row),
                    modifier = Modifier.fillMaxSize(),
                    placeholder = thumbPlaceholder(row),
                )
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
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 8.dp),
        )
    }
}

@Composable
private fun BadgeIcon(iconRes: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(16.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(LinNasAccents.scrimStrong),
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

/** 行标题(文件名 / 库名),文字与无障碍描述共用同一口径。 */
private fun rowDisplayName(row: ListRow): String = when (row) {
    is ListRow.Lib -> row.lib.name
    is ListRow.FileRow -> row.e.name
}

/** 缩略图加载中的占位:视频用播放图标、图片用图片图标,避免一律显示"图片"图标。 */
@DrawableRes
internal fun thumbPlaceholder(row: ListRow): Int {
    val e = (row as? ListRow.FileRow)?.e ?: return R.drawable.ic_file
    return when (FileKinds.visualOf(e.name, e.isDir)) {
        FileVisual.Video -> R.drawable.ic_video
        FileVisual.Image -> R.drawable.ic_image
        else -> R.drawable.ic_file
    }
}

/** Coil 缩略图(AndroidView 包 ImageView,避免新增 coil-compose 依赖)。 */
@Composable
private fun ThumbImage(
    url: String,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    @DrawableRes placeholder: Int = R.drawable.ic_image,
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
        },
        update = { view ->
            // 缩略图本身没有可见文字:给屏幕阅读器一个名字(文件/库名)。
            view.contentDescription = contentDescription
            // B4:`AndroidView.update` 每次重组都会执行,而 `ImageView.load()` 不判重(只有
            // AsyncImage 才判重),导致每帧重新入队一次缩略图请求。按 URL 打标签跳过重复请求。
            if (view.tag != url) {
                view.tag = url
                view.loadThumb(url) {
                    // B16 #21:列表缩略图不再 crossfade —— 快速滚动时几十张图同时淡入会抢帧。
                    placeholder(placeholder)
                    error(placeholder)
                }
            }
        },
    )
}

/** 供单测使用的排序后行键列表(与 Compose key 一致)。 */
internal fun rowKeys(rows: List<ListRow>, basePath: String): List<String> = rows.map { rowKey(it, basePath) }
