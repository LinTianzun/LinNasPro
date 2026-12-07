package com.linnaspro.app.ui.media

import android.widget.ImageView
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

/** 媒体页头部交互 —— 由 [MediaScreen] 抛给控制器,与 [MediaHeaderBar] 的五个回调一一对应。 */
sealed interface MediaHeaderAction {
    data class Type(val type: String) : MediaHeaderAction
    data class Mode(val mode: String) : MediaHeaderAction
    data class Lib(val lib: String) : MediaHeaderAction
    data class ViewMode(val viewMode: String) : MediaHeaderAction
    data object OpenOffline : MediaHeaderAction
}

/**
 * 媒体页内容状态(条目 / 目录 / 续播 / 分页 / 错误)。
 *
 * 头部状态([MediaHeaderState])不在这里重复:type/mode/lib/viewMode 仍然只有一份,
 * 由 [MediaHeaderBar] 和这里共同读取。
 */
@Stable
class MediaScreenState {
    /** 平铺模式 = 已载入的全部媒体;文件夹模式 = 当前目录的直属媒体。 */
    var entries by mutableStateOf(listOf<Entry>())

    /** 文件夹模式:当前目录的子目录。 */
    var folders by mutableStateOf(listOf<MediaFolderEntry>())

    /** 「继续观看」卡数据(仅视频 + 平铺时非空)。 */
    var watch by mutableStateOf(listOf<MediaWatchRow>())

    /** 首屏加载中(渲染静态骨架屏)。 */
    var loading by mutableStateOf(false)

    /** 正在加载下一页(列表底部转圈)。 */
    var loadingMore by mutableStateOf(false)

    /** 最近一次加载失败(错误态 + 重试)。 */
    var error by mutableStateOf(false)

    /** 是否还能继续加载下一页(触底加载的开关)。 */
    var canLoadMore by mutableStateOf(false)
}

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
    modifier: Modifier = Modifier,
) {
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
    ) {
        mediaGridItems(
            entries = state.entries,
            folders = if (header.mode == "folder") state.folders else emptyList(),
            mode = header.mode,
            viewMode = header.viewMode,
            watch = if (header.mode == "folder") emptyList() else state.watch,
            monthOf = if (header.mode == "folder") null else monthOf,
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
                )
            }
        }
    }
}

/** 剩余不足这么多条时就开始加载下一页,避免用户滑到底部时出现空白等待。 */
private const val LOAD_MORE_AHEAD = 6

/** 内容区底部留白:避开底部导航栏(与文件页的 104dp 一致)。 */
private val BOTTOM_PADDING = 104.dp

@Composable
private fun GridContent(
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
private fun ListContent(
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
private fun LazyGridLoadMore(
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
private fun LazyListLoadMore(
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

/** 平铺网格的月份标题(未知时间的组用 media_month_unknown)。 */
@Composable
private fun MonthHeaderRow(month: MediaMonthKey, count: Int) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (month.isKnown) {
                stringResource(R.string.media_month, month.year, month.month)
            } else {
                stringResource(R.string.media_month_unknown)
            },
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.media_group_count, count),
            color = colors.textDim,
            fontSize = 11.sp,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** 文件夹模式的分区标题(子目录 / 直属媒体)。 */
@Composable
private fun SectionHeaderRow(folders: Boolean, count: Int) {
    val colors = LocalLinNasColors.current
    Text(
        text = stringResource(
            if (folders) R.string.media_c_folders_count else R.string.media_c_media_count,
            count,
        ),
        color = colors.text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
    )
}

/** 网格里的媒体卡片:方形封面 + 文件名(最多两行)+ 视频播放徽标。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MediaCell(
    entry: Entry,
    thumbUrlOf: (String) -> String,
    onOpen: (Entry) -> Unit,
    onRowMore: (Entry) -> Unit,
) {
    val colors = LocalLinNasColors.current
    val vpath = entry.vpath
    val interaction = rememberPressSource()
    val view = LocalView.current
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            // P2:按下时封面轻缩,与文件页网格卡手感一致
            .linPressScale(interaction, pressedScale = 0.955f, pressedAlpha = 0.86f)
            // A-05:长按与文件页一致,直接给这个条目的动作单;单击仍是打开。
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    Haptics.tap(view)
                    onOpen(entry)
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onRowMore(entry)
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceHigh),
        ) {
            if (vpath != null) {
                MediaThumb(
                    url = thumbUrlOf(vpath),
                    contentDescription = entry.name,
                    placeholderRes = placeholderOf(entry),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (FileKinds.extOf(entry.name) in FileKinds.VIDEO) {
                Icon(
                    painter = painterResource(R.drawable.ic_play),
                    contentDescription = stringResource(R.string.action_play),
                    tint = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .size(14.dp),
                )
            }
        }
        // P3:4 列下每格约 84dp,文件名收成单行 11sp —— 两行会把行高撑成方块的两倍,
        // 照片墙的节奏被打断;完整名在点开后的查看器里可见。
        Text(
            text = entry.name,
            color = colors.textDim,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 4.dp),
        )
    }
}

/** 列表里的一行媒体:54dp 方形封面 + 名称 + 扩展名·大小。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MediaRow(
    entry: Entry,
    thumbUrlOf: (String) -> String,
    onOpen: (Entry) -> Unit,
    onRowMore: (Entry) -> Unit,
) {
    val colors = LocalLinNasColors.current
    val vpath = entry.vpath
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(linCardBackground(raised = true))
            .linPressScale(rememberPressSource(), pressedScale = 0.985f, pressedAlpha = 0.9f)
            // A-05:与文件页行一致,长按给动作单;行尾另有「⋯」,不用长按也能进。
            .combinedClickable(
                interactionSource = rememberPressSource(),
                indication = null,
                onClick = {
                    Haptics.tap(view)
                    onOpen(entry)
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onRowMore(entry)
                },
            )
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceHigh),
        ) {
            if (vpath != null) {
                MediaThumb(
                    url = thumbUrlOf(vpath),
                    contentDescription = entry.name,
                    placeholderRes = placeholderOf(entry),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = entry.name,
                color = colors.text,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = mediaListMeta(entry)
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    color = colors.textDim,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        // A-05:行尾「⋯」——不必长按也能进动作单(与文件页行的发现性一致)。
        IconButton(onClick = { Haptics.tap(view); onRowMore(entry) }) {
            Icon(
                painter = painterResource(R.drawable.ic_more),
                contentDescription = stringResource(R.string.action_more),
                tint = colors.textDim,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 文件夹模式的一行子目录。 */
@Composable
private fun FolderRow(entry: MediaFolderEntry, onOpenFolder: (MediaFolderEntry) -> Unit) {
    val view = LocalView.current
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(linCardBackground(raised = true))
            .linPressScale(rememberPressSource(), pressedScale = 0.985f, pressedAlpha = 0.9f)
            .clickable {
                Haptics.tap(view)
                onOpenFolder(entry)
            }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_folder),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = entry.name,
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.files_folder),
                color = colors.textDim,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** 文件夹模式的「上一级」返回条(头部已有路径文本,这里只放可点的返回动作)。 */
@Composable
private fun FolderUpBar(onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceHigh.copy(alpha = 0.6f))
            .clickable { onClick() }
            .asButton()
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_back),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.media_c_up),
            color = colors.primary,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/** 首屏骨架:两行 3 列的静态圆角块(不引入 shimmer 动画依赖)。 */
@Composable
private fun Skeleton() {
    val colors = LocalLinNasColors.current
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.media_loading),
            fontSize = LinNasType.CAPTION.sp,
            color = colors.textDim.copy(alpha = .8f),
            modifier = Modifier.padding(bottom = 2.dp),
        )
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(4) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .linShimmer(RoundedCornerShape(10.dp)),
                    )
                }
            }
        }
    }
}

/** 空态:插画图标 + 标题 + 提示 + 重试(服务端起晚了时用户可手动再试)。 */
@Composable
private fun EmptyState(onRetry: () -> Unit) {
    val colors = LocalLinNasColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyIllustration(EmptyKind.Media)
        Text(
            text = stringResource(R.string.media_empty_title),
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            text = stringResource(R.string.media_empty_hint),
            color = colors.textDim,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        TextButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) {
            Text(stringResource(R.string.search_retry), color = colors.primary, fontSize = 13.sp)
        }
    }
}

/** 错误态:加载失败 + 重试。 */
@Composable
private fun ErrorState(onRetry: () -> Unit) {
    val colors = LocalLinNasColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.media_c_load_failed),
            color = colors.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        TextButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) {
            Text(stringResource(R.string.search_retry), color = colors.primary, fontSize = 13.sp)
        }
    }
}

/** 底部「正在加载下一页」。 */
@Composable
private fun LoadingFooter() {
    val colors = LocalLinNasColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            color = colors.primary,
            strokeWidth = 2.dp,
        )
    }
}

/**
 * 缩略图:仓库里没有 coil-compose,沿用文件页 `ThumbImage` 的 AndroidView 写法
 * (构建脚本不在本次改动范围内,不新增依赖)。
 */
@Composable
private fun MediaThumb(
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
            view.load(url) {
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
private fun placeholderOf(entry: Entry): Int =
    if (FileKinds.extOf(entry.name) in FileKinds.VIDEO) R.drawable.ic_video else R.drawable.ic_image

/** 「继续观看」行 → 条目(打开时仍走 [MediaScreen] 的 onOpen,与网格项同一条路径)。 */
private fun watchRowEntry(row: MediaWatchRow): Entry = Entry(
    name = row.vpath.substringAfterLast('/'),
    isDir = false,
    size = 0L,
    modTime = 0L,
    vpath = row.vpath,
)