package com.linnaspro.app.ui.media

import android.widget.ImageView
import com.linnaspro.app.ui.loadThumb
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.ui.a11y.asButton
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import com.linnaspro.app.Entry
import com.linnaspro.app.FileKinds
import com.linnaspro.app.R
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.EmptyIllustration
import com.linnaspro.app.ui.common.EmptyStateView
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.linShimmer
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.domain.MediaFolderState
import com.linnaspro.app.domain.MediaMonthGrouping
import com.linnaspro.app.domain.MediaMonthKey
import kotlinx.coroutines.flow.collect
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.ui.doc.NovelEntryCard

/** 媒体页头部交互 —— 由 [MediaScreen] 抛给控制器,与 [MediaHeaderBar] 的五个回调一一对应。 */
/**
 * 媒体 Tab 的全部内容区(头部 + 路径返回条 + 网格 / 列表),整体由 Compose 渲染。
 *
 * 迁移前这里是「Compose 头部 + RecyclerView + 两个适配器 + 两个 LayoutManager」;
 * 现在只剩一棵 Compose 树:条目序列由纯函数 [mediaGridItems] 算出,滚动 / 分页 /
 * 形态切换都在这里完成,控制器只管数据与事件。
 *
 * @param header 头部状态(类型 / 模式 / 库 / 形态 / 路径 / 计数,均只有一份)
 * @param state 内容状态(条目 / 目录 / 续播 / 分页 / 错误)
 * @param folderState 文件夹状态(读取当前路径,用于返回条与滚动复位)
 * @param thumbUrlOf vpath → 封面 URL(经仓库层 thumbUrl,UI 层不碰 client)
 * @param onHeader 头部交互
 * @param onOpen 点开一个媒体条目
 * @param onOpenFolder 进入子目录
 * @param onRowMore 长按 / 行尾「⋯」打开该条目的动作单(与文件页同一套动作表)
 * @param onLoadMore 触底加载下一页;错误 / 空态时同时充当「重试」
 * @param onBackPath 路径返回条:回到上一级目录
 */
@Composable
fun MediaScreen(
    header: MediaHeaderState,
    state: MediaScreenState,
    folderState: MediaFolderState,
    thumbUrlOf: (String) -> String,
    onHeader: (MediaHeaderAction) -> Unit,
    onOpen: (Entry) -> Unit,
    onOpenFolder: (MediaFolderEntry) -> Unit,
    onRowMore: (Entry) -> Unit,
    onLoadMore: () -> Unit,
    onBackPath: () -> Unit,
    onRemoveWatch: (MediaWatchRow) -> Unit,
    modifier: Modifier = Modifier,
    onOpenNovelShelf: (() -> Unit)? = null,
    novelBookCount: Int = 0,
    novelBooklistCount: Int = 0,
) {
    val showNovelEntry = header.type == "doc" && header.mode == "flat" && onOpenNovelShelf != null
    val monthOf = remember(header.type) {
        if (header.type == "video" || header.type == "image") {
            { ts: Long -> MediaMonthGrouping.monthOfSeconds(ts) }
        } else {
            null
        }
    }
    val items = remember(
        state.entries,
        state.folders,
        header.mode,
        header.viewMode,
        state.watch,
        monthOf,
        showNovelEntry,
    ) {
        mediaGridItems(
            entries = state.entries,
            folders = if (header.mode == "folder") state.folders else emptyList(),
            mode = header.mode,
            viewMode = header.viewMode,
            watch = if (header.mode == "folder") emptyList() else state.watch,
            monthOf = if (header.mode == "folder") null else monthOf,
            showNovelEntry = showNovelEntry,
        )
    }
    Column(modifier = modifier.fillMaxSize()) {
        // P5:内容第一项滚出视口后,头部收窄 + 毛玻璃底(网格/列表任一滚动即生效)
        var listTopGone by remember { mutableStateOf(false) }
        MediaHeaderBar(
            state = header,
            onType = { onHeader(MediaHeaderAction.Type(it)) },
            onMode = { onHeader(MediaHeaderAction.Mode(it)) },
            onLib = { onHeader(MediaHeaderAction.Lib(it)) },
            onViewMode = { onHeader(MediaHeaderAction.ViewMode(it)) },
            onSort = { onHeader(MediaHeaderAction.Sort(it)) },
            onOpenOffline = { onHeader(MediaHeaderAction.OpenOffline) },
            collapsed = listTopGone,
        )
        if (header.mode == "folder" && folderState.path.isNotEmpty()) {
            FolderUpBar(onClick = onBackPath)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(top = 10.dp),
        ) {
            when {
                state.loading && items.isEmpty() -> Skeleton()
                state.error && items.isEmpty() -> ErrorState(onRetry = onLoadMore)
                items.isEmpty() -> EmptyState(onRetry = onLoadMore)
                header.viewMode == "list" -> ListContent(
                    items = items,
                    header = header,
                    folderPath = folderState.path,
                    state = state,
                    thumbUrlOf = thumbUrlOf,
                    onOpen = onOpen,
                    onOpenFolder = onOpenFolder,
                    onRowMore = onRowMore,
                    onLoadMore = onLoadMore,
                    onTopVisibility = { listTopGone = it },
                    onRemoveWatch = onRemoveWatch,
                    novelBookCount = novelBookCount,
                    novelBooklistCount = novelBooklistCount,
                    onOpenNovelShelf = onOpenNovelShelf,
                )
                else -> GridContent(
                    items = items,
                    header = header,
                    folderPath = folderState.path,
                    state = state,
                    thumbUrlOf = thumbUrlOf,
                    onOpen = onOpen,
                    onOpenFolder = onOpenFolder,
                    onRowMore = onRowMore,
                    onLoadMore = onLoadMore,
                    onTopVisibility = { listTopGone = it },
                    onRemoveWatch = onRemoveWatch,
                    novelBookCount = novelBookCount,
                    novelBooklistCount = novelBooklistCount,
                    onOpenNovelShelf = onOpenNovelShelf,
                )
            }
        }
    }
}

/** 剩余不足这么多条时就开始加载下一页,避免用户滑到底部时出现空白等待。 */
private const val LOAD_MORE_AHEAD = 6

/** 内容区底部留白:避开底部导航栏(与文件页的 104dp 一致)。 */
internal val BOTTOM_PADDING = 104.dp

@Composable
internal fun GridContent(
    items: List<MediaGridItem>,
    header: MediaHeaderState,
    folderPath: String,
    state: MediaScreenState,
    thumbUrlOf: (String) -> String,
    onOpen: (Entry) -> Unit,
    onOpenFolder: (MediaFolderEntry) -> Unit,
    onRowMore: (Entry) -> Unit,
    onLoadMore: () -> Unit,
    onTopVisibility: (Boolean) -> Unit,
    onRemoveWatch: (MediaWatchRow) -> Unit,
    novelBookCount: Int = 0,
    novelBooklistCount: Int = 0,
    onOpenNovelShelf: (() -> Unit)? = null,
) {
    // 切类型 / 切模式 / 换库 / 进出目录都换一个新的滚动状态 —— 等价于迁移前的
    // scrollToPosition(0),但不用命令式地拿到 RecyclerView。
    val gridState = remember(header.type, header.mode, header.lib, folderPath) { LazyGridState() }
    LazyGridLoadMore(gridState, items.size, state.canLoadMore, onLoadMore)
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.firstVisibleItemIndex > 0 }.collect { onTopVisibility(it) }
    }
    // P3:4 列 —— 390dp 宽下每格约 84dp,首屏可见约 12 张(原 3 列 9 张),
    // 缩略图间距收到 4dp、行距 8dp,照片墙的密度更接近相册而不是"卡片列表"。
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = BOTTOM_PADDING),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEachIndexed { index, item ->
            when (item) {
                is MediaGridItem.Watch -> item(key = "watch", span = { GridItemSpan(maxLineSpan) }) {
                    MediaWatchCard(
                        rows = item.rows,
                        onOpen = { row -> onOpen(watchRowEntry(row)) },
                        onRemove = onRemoveWatch,
                    )
                }
                is MediaGridItem.NovelEntry -> item(key = "novel-entry", span = { GridItemSpan(maxLineSpan) }) {
                    NovelEntryCard(
                        bookCount = novelBookCount,
                        booklistCount = novelBooklistCount,
                        onClick = { onOpenNovelShelf?.invoke() },
                    )
                }
                is MediaGridItem.MonthHeader -> item(
                    key = "month-${item.month.year}-${item.month.month}",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    MonthHeaderRow(item.month, item.count)
                }
                is MediaGridItem.SectionHeader -> item(
                    key = "section-${item.folders}",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    SectionHeaderRow(item.folders, item.count)
                }
                is MediaGridItem.Folder -> item(
                    key = "dir-${item.entry.vpath}",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    FolderRow(item.entry, onOpenFolder)
                }
                is MediaGridItem.Media -> item(key = "media-${item.entry.vpath ?: index}") {
                    MediaCell(item.entry, thumbUrlOf, onOpen, onRowMore)
                }
            }
        }
        if (state.loadingMore) {
            item(key = "loading-more", span = { GridItemSpan(maxLineSpan) }) { LoadingFooter() }
        }
    }
}

@Composable
internal fun ListContent(
    items: List<MediaGridItem>,
    header: MediaHeaderState,
    folderPath: String,
    state: MediaScreenState,
    thumbUrlOf: (String) -> String,
    onOpen: (Entry) -> Unit,
    onOpenFolder: (MediaFolderEntry) -> Unit,
    onRowMore: (Entry) -> Unit,
    onLoadMore: () -> Unit,
    onTopVisibility: (Boolean) -> Unit,
    onRemoveWatch: (MediaWatchRow) -> Unit,
    novelBookCount: Int = 0,
    novelBooklistCount: Int = 0,
    onOpenNovelShelf: (() -> Unit)? = null,
) {
    val listState = remember(header.type, header.mode, header.lib, folderPath) { LazyListState() }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex > 0 }.collect { onTopVisibility(it) }
    }
    LazyListLoadMore(listState, items.size, state.canLoadMore, onLoadMore)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = BOTTOM_PADDING),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEachIndexed { index, item ->
            when (item) {
                is MediaGridItem.Watch -> item(key = "watch") {
                    MediaWatchCard(
                        rows = item.rows,
                        onOpen = { row -> onOpen(watchRowEntry(row)) },
                        onRemove = onRemoveWatch,
                    )
                }
                is MediaGridItem.NovelEntry -> item(key = "novel-entry") {
                    NovelEntryCard(
                        bookCount = novelBookCount,
                        booklistCount = novelBooklistCount,
                        onClick = { onOpenNovelShelf?.invoke() },
                    )
                }
                is MediaGridItem.MonthHeader -> item(key = "month-${item.month.year}-${item.month.month}") {
                    MonthHeaderRow(item.month, item.count)
                }
                is MediaGridItem.SectionHeader -> item(key = "section-${item.folders}") {
                    SectionHeaderRow(item.folders, item.count)
                }
                is MediaGridItem.Folder -> item(key = "dir-${item.entry.vpath}") {
                    FolderRow(item.entry, onOpenFolder)
                }
                is MediaGridItem.Media -> item(key = "media-${item.entry.vpath ?: index}") {
                    MediaRow(item.entry, thumbUrlOf, onOpen, onRowMore)
                }
            }
        }
        if (state.loadingMore) {
            item(key = "loading-more") { LoadingFooter() }
        }
    }
}

/** 网格触底加载:最后一条可见项进入「末尾 6 条」区间时请求下一页。 */
@Composable
internal fun LazyGridLoadMore(
    gridState: LazyGridState,
    itemCount: Int,
    canLoadMore: Boolean,
    onLoadMore: () -> Unit,
) {
    LaunchedEffect(gridState, itemCount, canLoadMore) {
        if (!canLoadMore || itemCount == 0) return@LaunchedEffect
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (last >= itemCount - 1 - LOAD_MORE_AHEAD) onLoadMore()
            }
    }
}

/** 列表触底加载(与网格同口径)。 */
@Composable
internal fun LazyListLoadMore(
    listState: LazyListState,
    itemCount: Int,
    canLoadMore: Boolean,
    onLoadMore: () -> Unit,
) {
    LaunchedEffect(listState, itemCount, canLoadMore) {
        if (!canLoadMore || itemCount == 0) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (last >= itemCount - 1 - LOAD_MORE_AHEAD) onLoadMore()
            }
    }
}


/**
 * 缩略图:仓库里没有 coil-compose,沿用文件页 `ThumbImage` 的 AndroidView 写法
 * (构建脚本不在本次改动范围内,不新增依赖)。
 */
@Composable
internal fun MediaThumb(
    url: String,
    contentDescription: String?,
    placeholderRes: Int,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                // 占位图标只占格子中间一小块,避免"图标比照片还大"的观感
                val pad = (ctx.resources.displayMetrics.density * 18).toInt()
                setPadding(pad, pad, pad, pad)
            }
        },
        update = { view ->
            view.contentDescription = contentDescription
            // P3:占位图按格宽缩放(此前按 drawable 原始尺寸绘制,4 列下图标比格子还大),
            // 并用 CENTER 居中,加载完成切 CENTER_CROP 铺满。
            view.loadThumb(url) {
                // B16 #21:网格缩略图不淡入,避免滚动时几十张图同时过场抢帧。
                placeholder(placeholderRes)
                error(placeholderRes)
                listener(
                    onSuccess = { _, _ -> view.scaleType = ImageView.ScaleType.CENTER_CROP },
                    onError = { _, _ -> view.scaleType = ImageView.ScaleType.CENTER },
                )
            }
            if (view.drawable == null) view.scaleType = ImageView.ScaleType.CENTER
        },
    )
}

/** 视频用胶片占位图,其余用图片占位图(迁移前适配器的口径)。 */
internal fun placeholderOf(entry: Entry): Int = when {
    FileKinds.extOf(entry.name) in FileKinds.VIDEO -> R.drawable.ic_video
    FileKinds.extOf(entry.name) in FileKinds.DOCUMENT -> R.drawable.ic_doc
    FileKinds.extOf(entry.name) in FileKinds.AUDIO -> R.drawable.ic_music
    else -> R.drawable.ic_image
}

/** 「继续观看」行 → 条目(打开时仍走 [MediaScreen] 的 onOpen,与网格项同一条路径)。 */
internal fun watchRowEntry(row: MediaWatchRow): Entry = Entry(
    name = row.vpath.substringAfterLast('/'),
    isDir = false,
    size = 0L,
    modTime = 0L,
    vpath = row.vpath,
)
