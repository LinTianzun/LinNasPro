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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
        // A-P2-6:窗口宽度 × 字体缩放 → 网格规格(纯函数)。折叠屏 / 多窗口会得到更多列,
        // 200% 大字体得到更少但更宽的列,避免卡片被拉成整屏宽的巨卡或文字被挤爆。
        val configuration = LocalConfiguration.current
        val density = LocalDensity.current
        val gridSpec = GridSpec.of(
            containerWidthDp = configuration.screenWidthDp,
            fontScale = density.fontScale,
            isMultiWindow = configuration.screenWidthDp >= 600,
        )
        val gridState = remember { LazyGridState() }
        if (onTopVisibility != null) {
            LaunchedEffect(gridState) {
                snapshotFlow { gridState.firstVisibleItemIndex > 0 }.collect { onTopVisibility(it) }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(gridSpec.columns),
            state = gridState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 104.dp),
            horizontalArrangement = Arrangement.spacedBy(gridSpec.spacing),
            verticalArrangement = Arrangement.spacedBy(gridSpec.spacing),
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
/** 存储库 id 对应的磁盘信息(缺省 = 离线/未知)。 */
internal fun libDiskOf(libId: String, disks: Map<String, DiskInfo>): DiskInfo? = disks[libId]

/** 已用空间占比(0..1);无磁盘信息或总量为 0 时为 null。 */
internal fun libUsedFraction(disk: DiskInfo?): Float? {
    if (disk == null || disk.totalMB <= 0) return null
    return ((disk.totalMB - disk.freeMB).toFloat() / disk.totalMB.toFloat()).coerceIn(0f, 1f)
}
/** 行标题(文件名 / 库名),文字与无障碍描述共用同一口径。 */
internal fun rowDisplayName(row: ListRow): String = when (row) {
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
