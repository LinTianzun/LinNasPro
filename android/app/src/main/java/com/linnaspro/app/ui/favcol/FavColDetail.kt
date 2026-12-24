package com.linnaspro.app.ui.favcol

import androidx.compose.runtime.mutableFloatStateOf

import androidx.compose.runtime.mutableIntStateOf

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.Collection
import com.linnaspro.app.CollectionEntry
import com.linnaspro.app.CollectionEntryRow
import com.linnaspro.app.FavColActivity
import com.linnaspro.app.GridTile
import com.linnaspro.app.R
import com.linnaspro.app.collectionItemActions
import com.linnaspro.app.collectionReorder
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.entryThumb
import com.linnaspro.app.isImage
import com.linnaspro.app.isPlayable
import com.linnaspro.app.openEntry
import com.linnaspro.app.openInFilePage
import com.linnaspro.app.toast
import com.linnaspro.app.ui.collections.VisibleBox
import com.linnaspro.app.ui.collections.moveItem
import com.linnaspro.app.ui.collections.targetIndexAtPointer
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateCard
import com.linnaspro.app.ui.common.SubLoading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- 合集详情(页内) ----------

private fun nodeEntry(n: CollectionRowNode) = CollectionEntry(n.vpath, n.name, n.isDir, n.addedAt)

@Composable
internal fun FavColActivity.CollectionDetail(col: Collection) {
    // 根层按 Web 端 rankEntries 分组:文件夹在前并紧跟其内部文件,根文件随后,其余媒体兜底。
    val dir = ui.colPath
    if (dir != null) {
        CollectionDirContent(col, dir)
        return
    }
    val nodes = collectionDisplayOrder(col.entries, ui.colMedia) { hit(it) }

    if (nodes.isEmpty()) {
        if (ui.query.isNotBlank()) {
            NoMatchCard()
        } else if (ui.colMediaLoading) {
            Box(Modifier.fillMaxSize()) { SubLoading() }
        } else {
            EmptyStateCard(
                EmptyKind.Media,
                stringResource(R.string.favcol_detail_empty),
                stringResource(R.string.favcol_detail_empty_hint),
            )
        }
        return
    }

    if (ui.grid) {
        CollectionDetailGrid(col, nodes)
        return
    }
    CollectionDetailList(col, nodes)
}

@Composable
private fun FavColActivity.CollectionDetailGrid(col: Collection, nodes: List<CollectionRowNode>) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        gridItemsIndexed(nodes, key = { i, n -> "g:" + i + ":" + n.vpath }) { _, n ->
            val e = nodeEntry(n)
            val isEntry = n.ownerVpath.isNotEmpty() && n.ownerVpath == n.vpath
            GridTile(
                title = n.name,
                subtitle = null,
                thumbUrl = entryThumb(e),
                iconRes = if (n.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                playable = !n.isDir && isPlayable(n.name),
                onClick = { openEntry(e) },
                onMore = if (isEntry && !n.isDir) ({ collectionItemActions(col, e) }) else null,
            )
        }
    }
}

@Composable
private fun FavColActivity.CollectionDetailList(
    col: Collection,
    nodes: List<CollectionRowNode>,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val baseBlocks = remember(nodes) { collectionBlocks(nodes) }
    var working by remember(baseBlocks) { mutableStateOf(baseBlocks) }
    var draggingOwner by remember { mutableStateOf<String?>(null) }
    var draggingIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var pointerY by remember { mutableFloatStateOf(0f) }

    fun resetDrag() {
        draggingOwner = null
        draggingIndex = -1
        dragOffsetY = 0f
    }

    fun drop() {
        val owner = draggingOwner ?: return resetDrag()
        val vpaths = entryOrderFromBlocks(working, col.entries)
        resetDrag()
        applyReorder(col, vpaths)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(
            working,
            key = { _, b -> blockKey(b) },
        ) { _, block ->
            val canDrag = block.reorderable
            val isDragging = canDrag && draggingOwner == block.ownerVpath
            val placement = if (isDragging) Modifier else Modifier.animateItem()
            val drag = if (canDrag) {
                Modifier
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragging) dragOffsetY else 0f }
                    .pointerInput(block.ownerVpath, col.entries) {
                        val key = blockKey(block)
                        detectDragGesturesAfterLongPress(
                            onDragStart = { pos ->
                                val box = listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.key == key }
                                val idx = working.indexOfFirst { it.ownerVpath == block.ownerVpath && it.reorderable }
                                if (box != null && idx >= 0) {
                                    draggingOwner = block.ownerVpath
                                    draggingIndex = idx
                                    dragOffsetY = 0f
                                    pointerY = box.offset.toFloat() + pos.y
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            },
                            onDrag = { change, amount ->
                                if (draggingIndex >= 0) {
                                    change.consume()
                                    dragOffsetY += amount.y
                                    pointerY += amount.y
                                    val info = listState.layoutInfo
                                    val edge = 72.dp.toPx()
                                    val top = info.viewportStartOffset.toFloat()
                                    val bottom = info.viewportEndOffset.toFloat()
                                    if (pointerY < top + edge) scope.launch { listState.scrollBy(-18f) }
                                    else if (pointerY > bottom - edge) scope.launch { listState.scrollBy(18f) }
                                    // LazyListItemInfo.offset/size 是主轴上的 Int(列表不同于网格的 IntOffset/IntSize)。
                                    val boxes = info.visibleItemsInfo.map {
                                        VisibleBox(it.index, 0, it.offset, 0, it.size)
                                    }
                                    val target = targetIndexAtPointer(boxes, 0f, pointerY, draggingIndex)
                                    if (target != draggingIndex && target in working.indices) {
                                        val cur = info.visibleItemsInfo.firstOrNull { it.index == draggingIndex }
                                        val tgt = info.visibleItemsInfo.firstOrNull { it.index == target }
                                        if (cur != null && tgt != null) {
                                            dragOffsetY += (cur.offset - tgt.offset).toFloat()
                                            working = moveItem(working, draggingIndex, target)
                                            draggingIndex = target
                                        }
                                    }
                                }
                            },
                            onDragEnd = { drop() },
                            onDragCancel = { resetDrag() },
                        )
                    }
            } else {
                Modifier
            }
            CollectionBlockView(col, block, drag.then(placement))
        }
    }
}

@Composable
private fun FavColActivity.CollectionBlockView(
    col: Collection,
    block: CollectionBlock,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        val header = block.header
        if (block.label != null) {
            Text(
                block.label,
                style = LinNasType.caption,
                color = LocalLinNasColors.current.textDim,
                modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
            )
        }
        if (header != null) {
            val e = nodeEntry(header)
            val isEntry = header.ownerVpath.isNotEmpty() && header.ownerVpath == header.vpath
            CollectionEntryRow(
                e,
                onClick = { openEntry(e) },
                onMore = if (isEntry && !header.isDir) ({ collectionItemActions(col, e) }) else null,
            )
        }
        for (child in block.children) {
            val e = nodeEntry(child)
            val isEntry = child.ownerVpath.isNotEmpty() && child.ownerVpath == child.vpath
            CollectionEntryRow(
                e,
                onClick = { openEntry(e) },
                onMore = if (isEntry && !child.isDir) ({ collectionItemActions(col, e) }) else null,
            )
        }
    }
}

/**
 * 拖拽落库:先把条目顺序乐观写回 openCol(展示立刻变),再调 collectionReorder;
 * 成功用服务端返回的合集覆盖,失败回滚并提示。
 */
private fun FavColActivity.applyReorder(col: Collection, vpaths: List<String>) {
    val newEntries = reorderedEntries(col.entries, vpaths)
    if (newEntries.map { it.vpath } == col.entries.map { it.vpath }) return
    val before = ui.openCol
    if (before?.id == col.id) ui.openCol = before.copy(entries = newEntries)
    lifecycleScope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching { client.collectionReorder(col.id, vpaths) }
        }
        result.onSuccess { updated ->
            if (ui.openCol?.id == col.id) ui.openCol = updated
        }.onFailure {
            if (before != null && before.id == col.id) ui.openCol = before
            toast(getString(R.string.favcol_reorder_failed))
        }
    }
}

/** 合集内部目录:直接按磁盘真实内容列出,目录在前;点目录继续下钻,点文件打开。 */
@Composable
private fun FavColActivity.CollectionDirContent(col: Collection, dir: String) {
    val dirs = ui.colDir.filter { it.isDir && hit(it.name) }
    val files = ui.colDir.filter { !it.isDir && hit(it.name) }
    if (ui.colDir.isNotEmpty() && dirs.isEmpty() && files.isEmpty()) {
        NoMatchCard()
        return
    }
    if (ui.colDirLoading && ui.colDir.isEmpty()) {
        Box(Modifier.fillMaxSize()) { SubLoading() }
        return
    }
    if (dirs.isEmpty() && files.isEmpty()) {
        EmptyStateCard(
            EmptyKind.Files,
            stringResource(R.string.favcol_folder_empty),
            stringResource(R.string.favcol_subdir_empty_hint),
            actionLabel = stringResource(R.string.favcol_open_in_files),
            onAction = { openInFilePage(dir) },
        )
        return
    }
    val rows = dirs + files
    if (ui.grid) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            gridItems(rows, key = { "cd:" + it.vpath }) { e ->
                GridTile(
                    title = e.name,
                    subtitle = null,
                    thumbUrl = entryThumb(e),
                    iconRes = if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                    playable = !e.isDir && isPlayable(e.name),
                    onClick = { openEntry(e) },
                    onMore = if (e.isDir) null else ({ collectionItemActions(col, e) }),
                )
            }
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(rows, key = { _, e -> "cd:" + e.vpath }) { _, e ->
            CollectionEntryRow(
                e,
                onClick = { openEntry(e) },
                onMore = if (e.isDir) null else ({ collectionItemActions(col, e) }),
            )
        }
    }
}