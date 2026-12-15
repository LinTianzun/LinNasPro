package com.linnaspro.app.ui.vault

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.collections.VisibleBox
import com.linnaspro.app.ui.collections.moveItem
import com.linnaspro.app.ui.collections.targetIndexAtPointer
import kotlinx.coroutines.launch

/**
 * 保险箱「我的系列」两个页面(列表 + 系列详情)。
 * 和 [VaultScreen] 一样只负责「怎么画」,数据与动作全来自 [VaultActivity]。
 */

/** 系列列表:封面网格 + 「新建系列」卡片。 */
@Composable
fun VaultSeriesList(
    items: List<VaultSeriesItem>,
    onCreate: () -> Unit,
    onOpen: (VaultSeriesItem) -> Unit,
    onMore: (VaultSeriesItem) -> Unit,
    modifier: Modifier = Modifier,
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    grid: Boolean = true,
    onToggleGrid: () -> Unit = {},
) {
    val colors = LocalLinNasColors.current
    val q = query.trim()
    val shown = if (q.isEmpty()) items else items.filter { it.name.contains(q, ignoreCase = true) }
    Column(modifier.fillMaxSize()) {
        if (items.isNotEmpty()) {
            VaultSeriesToolbar(query, onQueryChange, grid, onToggleGrid)
        }
        Box(Modifier.weight(1f)) {
            when {
                items.isEmpty() -> SeriesEmpty(
                    icon = R.drawable.ic_star,
                    title = stringResource(R.string.vault_series_empty),
                    hint = stringResource(R.string.vault_series_empty_hint),
                    actionLabel = stringResource(R.string.vault_series_create),
                    onAction = onCreate,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 72.dp),
                )
                shown.isEmpty() -> SeriesEmpty(
                    icon = R.drawable.ic_search,
                    title = stringResource(R.string.vault_series_no_match),
                    hint = stringResource(R.string.vault_series_no_match_hint),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 72.dp),
                )
                grid -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "@new") { SeriesNewTile(onCreate) }
                    items(shown, key = { it.id }) { s ->
                        SeriesTile(s, onOpen = { onOpen(s) }, onMore = { onMore(s) })
                    }
                }
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "@new") { VaultSeriesNewListRow(onCreate) }
                    items(shown, key = { it.id }) { s ->
                        VaultSeriesListRow(s, onOpen = { onOpen(s) }, onMore = { onMore(s) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesNewTile(onCreate: () -> Unit) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    val interaction = rememberPressSource()
    Column(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .linPressScale(interaction)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, colors.text.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
            .clickableNoHaptics(view, onCreate)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_folder_add), null,
            tint = colors.textDim,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.vault_series_create),
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun SeriesTile(s: VaultSeriesItem, onOpen: () -> Unit, onMore: () -> Unit) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    val interaction = rememberPressSource()
    Column(
        Modifier
            .fillMaxWidth()
            .linPressScale(interaction)
            .clip(RoundedCornerShape(14.dp))
            .background(linCardBackground(raised = true))
            .border(1.dp, colors.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickableNoHaptics(view, onOpen),
    ) {
        Box(Modifier.fillMaxWidth()) {
            SeriesCover(
                s,
                size = 112.dp,
                radius = 10.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp),
            )
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(R.string.vault_series_count, s.count),
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickableNoNesting(view) { onMore() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_more), null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Text(
            text = s.name,
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
        )
    }
}

private fun OrderedVaultItem.matchesSeriesQuery(q: String): Boolean =
    item.name.contains(q, ignoreCase = true) || children.any { it.matchesSeriesQuery(q) }

/**
 * 系列详情:条目列表。可长按拖拽重排(与「我的合集」一致的手感),
 * 文件夹条目把它下面的文件展开显示——先文件夹 A 的文件,再文件夹 B 的,依次展开。
 * 长按走多选,点「⋯」走单条菜单(取消收录 / 上移 / 下移)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultSeriesDetail(
    items: List<OrderedVaultItem>,
    moreLabel: String,
    moveUpLabel: String,
    moveDownLabel: String,
    onOpen: (OrderedVaultItem) -> Unit,
    onLongPress: (OrderedVaultItem) -> Unit,
    onMore: (OrderedVaultItem) -> Unit,
    onToggleSelect: (String) -> Unit = {},
    selecting: Boolean = false,
    selected: Set<String> = emptySet(),
    onReorder: (List<OrderedVaultItem>) -> Unit = {},
    modifier: Modifier = Modifier,
    query: String = "",
    grid: Boolean = false,
) {
    if (items.isEmpty()) {
        SeriesEmpty(
            icon = R.drawable.ic_star,
            title = stringResource(R.string.vault_series_detail_empty),
            hint = stringResource(R.string.vault_series_howto),
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    val q = query.trim()
    val filtered = if (q.isEmpty()) items else items.filter { it.matchesSeriesQuery(q) }
    if (filtered.isEmpty()) {
        SeriesEmpty(
            icon = R.drawable.ic_search,
            title = stringResource(R.string.vault_series_no_match),
            hint = stringResource(R.string.vault_series_no_match_hint),
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    if (grid) {
        VaultSeriesDetailGrid(
            items = filtered,
            selecting = selecting,
            selected = selected,
            onToggleSelect = onToggleSelect,
            onOpen = onOpen,
            onMore = onMore,
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    // working = 当前显示顺序(拖拽过程中会变);items 变化(切系列 / 刷新)时重置。
    var working by remember(items, q) { mutableStateOf(filtered) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var draggingIndex by remember { mutableStateOf(-1) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        items(working, key = { it.item.rel }) { o ->
            val key = o.item.rel
            val isDragging = key == draggingKey
            // 被拖的条目跟随手指(自己平移),其它条目用 animateItem 平滑让位。
            val placement = if (isDragging) Modifier else Modifier.animateItem()
            val dragModifier = if (o.draggable && !selecting && q.isEmpty()) {
                Modifier
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer {
                        translationX = if (isDragging) dragOffset.x else 0f
                        translationY = if (isDragging) dragOffset.y else 0f
                        shadowElevation = if (isDragging) 8.dp.toPx() else 0f
                    }
                    .pointerInput(key, items) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { pos ->
                                val box = listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.key == key }
                                val idx = if (box != null) working.indexOfFirst { it.item.rel == key } else -1
                                if (box != null && idx >= 0) {
                                    draggingKey = key
                                    draggingIndex = idx
                                    dragOffset = Offset.Zero
                                    pointer = Offset(pos.x, box.offset.toFloat() + pos.y)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                if (draggingIndex >= 0) {
                                    dragOffset += amount
                                    pointer += amount
                                    val info = listState.layoutInfo
                                    val edge = 72.dp.toPx()
                                    val top = info.viewportStartOffset.toFloat()
                                    val bottom = info.viewportEndOffset.toFloat()
                                    if (pointer.y < top + edge) scope.launch { listState.scrollBy(-18f) }
                                    else if (pointer.y > bottom - edge) scope.launch { listState.scrollBy(18f) }
                                    // LazyListItemInfo.offset/size 是主轴上的 Int(不像网格是 IntOffset/IntSize);
                                    // 列宽不参与落点比较,逐行按垂直居中取最近即可。
                                    val boxes = info.visibleItemsInfo.map {
                                        VisibleBox(it.index, 0, it.offset, 0, it.size)
                                    }
                                    val target = targetIndexAtPointer(boxes, pointer.x, pointer.y, draggingIndex)
                                    if (target != draggingIndex && target in working.indices) {
                                        val cur = info.visibleItemsInfo.firstOrNull { it.index == draggingIndex }
                                        val tgt = info.visibleItemsInfo.firstOrNull { it.index == target }
                                        if (cur != null && tgt != null) {
                                            // 换位后修正自身平移量,视觉上保持跟手不跳。
                                            dragOffset += Offset(0f, (cur.offset - tgt.offset).toFloat())
                                            working = moveItem(working, draggingIndex, target)
                                            draggingIndex = target
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                if (draggingIndex >= 0) onReorder(working)
                                draggingKey = null
                                draggingIndex = -1
                                dragOffset = Offset.Zero
                            },
                            onDragCancel = {
                                draggingKey = null
                                draggingIndex = -1
                                dragOffset = Offset.Zero
                            },
                        )
                    }
            } else Modifier
            Column(placement.then(dragModifier).fillMaxWidth()) {
                // 递归展开:文件夹逐层缩进,只有根条目参与拖拽重排。
                SeriesRowTree(
                    o,
                    depth = 0,
                    selecting = selecting,
                    selected = selected,
                    onToggleSelect = onToggleSelect,
                    moreLabel = moreLabel,
                    moveUpLabel = moveUpLabel,
                    moveDownLabel = moveDownLabel,
                    onOpen = onOpen,
                    onLongPress = onLongPress,
                    onMore = onMore,
                )
            }
        }
    }
}

/** 递归渲染一行及它的子项(子项靠 depth 递增缩进,只有根行可拖)。 */
@Composable
private fun SeriesRowTree(
    o: OrderedVaultItem,
    depth: Int,
    selecting: Boolean,
    selected: Set<String>,
    onToggleSelect: (String) -> Unit,
    moreLabel: String,
    moveUpLabel: String,
    moveDownLabel: String,
    onOpen: (OrderedVaultItem) -> Unit,
    onLongPress: (OrderedVaultItem) -> Unit,
    onMore: (OrderedVaultItem) -> Unit,
) {
    SeriesEntryRow(
        o, moreLabel, moveUpLabel, moveDownLabel, onOpen, onLongPress, onMore,
        depth = depth,
        selecting = selecting,
        selected = o.item.rel in selected,
        onToggleSelect = onToggleSelect,
    )
    o.children.forEach { child ->
        SeriesRowTree(
            child, depth + 1, selecting, selected, onToggleSelect,
            moreLabel, moveUpLabel, moveDownLabel, onOpen, onLongPress, onMore,
        )
    }
}

/** 条目行:序号/勾选框 + 名称/副标题 + 上移/下移/更多;[depth]>0 为展开的子项(缩进、无序号与按钮)。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SeriesEntryRow(
    o: OrderedVaultItem,
    moreLabel: String,
    moveUpLabel: String,
    moveDownLabel: String,
    onOpen: (OrderedVaultItem) -> Unit,
    onLongPress: (OrderedVaultItem) -> Unit,
    onMore: (OrderedVaultItem) -> Unit,
    depth: Int = 0,
    selecting: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (String) -> Unit = {},
) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    val isChild = depth > 0
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    Haptics.tap(view)
                    if (selecting) onToggleSelect(o.item.rel) else onOpen(o)
                },
                // 长按留给「拖拽重排」;选择模式下拖拽已关闭,点按/勾选框负责多选。
                onLongClick = null,
            )
            .padding(
                start = (16 + depth * 18).dp,
                end = 16.dp,
                top = if (isChild) 4.dp else 10.dp,
                bottom = if (isChild) 4.dp else 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggleSelect(o.item.rel) },
                modifier = Modifier.padding(end = 6.dp),
            )
        } else if (!isChild) {
            Text(
                text = o.order.toString(),
                color = colors.textDim.copy(alpha = 0.7f),
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                modifier = Modifier.padding(end = 10.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = o.item.name,
                color = if (isChild) colors.textDim else colors.text,
                fontSize = if (isChild) LinNasType.CAPTION.sp else LinNasType.BODY.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (o.item.meta.isNotBlank()) {
                Text(
                    text = o.item.meta,
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!selecting && !isChild) {
            SeriesOrderButton(R.drawable.ic_sort_up, moveUpLabel, o.canUp, o.moveUp)
            SeriesOrderButton(R.drawable.ic_sort_down, moveDownLabel, o.canDown, o.moveDown)
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickableNoNesting(null) { onMore(o) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_more), contentDescription = moreLabel, tint = colors.textDim, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SeriesOrderButton(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .alpha(if (enabled) 1f else 0.28f)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = colors.textDim, modifier = Modifier.size(16.dp))
    }
}

/** 保险箱 / 系列两页共用的空状态。 */
@Composable
fun SeriesEmpty(
    icon: Int,
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    Column(
        modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(icon), null,
            tint = colors.textDim,
            modifier = Modifier
                .size(48.dp)
                .alpha(0.4f),
        )
        Text(
            text = title,
            color = colors.text,
            fontSize = LinNasType.SUBTITLE.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            text = hint,
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                color = LinNasAccents.teal,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(top = 14.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        Haptics.tap(view)
                        onAction()
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

/** 点按带触感;view 为 null 时由调用方自己处理触感(用于嵌在长按 Clickable 里的「⋯」)。 */
@Composable
private fun Modifier.clickableNoHaptics(view: android.view.View, onClick: () -> Unit): Modifier =
    this.clickable {
        Haptics.tap(view)
        onClick()
    }

@Composable
private fun Modifier.clickableNoNesting(view: android.view.View?, onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)
