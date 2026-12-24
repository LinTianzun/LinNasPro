package com.linnaspro.app.ui.collections

import androidx.compose.runtime.mutableIntStateOf

import android.widget.ImageView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import com.linnaspro.app.Collection
import com.linnaspro.app.Entry
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView
import com.linnaspro.app.ui.loadThumb

/**
 * C1:合集页整页 Compose 化（替换 `CollectionsActivity` 里手搭的 LinearLayout + RecyclerView）。
 *
 * 设计要点与旧版一致，但改由主题 token 驱动：
 * - 顶栏「返回 / 标题 / 动作」，标题只占一行、过长省略（大字号下不顶掉动作按钮）；
 * - 列表页 2 列卡片（封面 + 名称 + 「N 项 · 更新于 …」）；
 * - 详情页「类型分段条 + 播放全部 + 计数 + 2 列媒体网格」；
 * - 空态 / 加载态统一走 `EmptyStateView` 与主题色，不再各页手搓。
 *
 * 数据与动作全部留在 Activity：这里只收状态、回调。
 */

/** 顶栏：返回 · 标题 · 右侧动作。标题单行省略，动作按钮限宽避免大字号挤压。 */
@Composable
fun CollectionsHeader(
    title: String,
    actionLabel: String,
    onBack: () -> Unit,
    onAction: (() -> Unit)?,
) {
    val c = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderButton(stringResource(R.string.action_back), c.text, c.primary, onBack)
        Text(
            text = title,
            style = LinNasType.title,
            color = c.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
        )
        if (onAction != null) {
            HeaderButton(actionLabel, c.primary, c.primary, onAction)
        }
    }
}

@Composable
private fun HeaderButton(label: String, color: androidx.compose.ui.graphics.Color, accent: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    if (label.isEmpty()) return
    Box(
        modifier = Modifier
            .widthIn(max = 160.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = LinNasType.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 合集列表：2 列卡片。 */
@Composable
fun CollectionsListScreen(
    collections: List<Collection>,
    loading: Boolean,
    updatedLabel: (Long) -> String,
    thumbUrl: (String) -> String,
    onOpen: (Collection) -> Unit,
    onLongPress: (Collection) -> Unit,
) {
    val c = LocalLinNasColors.current
    Box(Modifier.fillMaxSize().background(c.ink)) {
        when {
            loading -> Loading()
            collections.isEmpty() -> EmptyStateView(
                kind = EmptyKind.Media,
                title = stringResource(R.string.ui_no_collections_yet),
                hint = stringResource(R.string.ui_in_files_pick_videos_images),
                modifier = Modifier.align(Alignment.TopCenter),
                verticalPadding = 40.dp,
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                items(collections, key = { it.id }) { col ->
                    CollectionCard(
                        col = col,
                        meta = stringResource(
                            R.string.ui_collection_meta_fmt,
                            col.entries.size,
                            updatedLabel(col.updatedAt),
                        ),
                        thumbUrl = thumbUrl,
                        onClick = { onOpen(col) },
                        onLongClick = { onLongPress(col) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CollectionCard(
    col: Collection,
    meta: String,
    thumbUrl: (String) -> String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val c = LocalLinNasColors.current
    // 封面优先用合集显式 cover(对齐 Web),缺省回退到首个可作封面的文件条目。
    val coverPath = col.cover.ifBlank { col.entries.firstOrNull { !it.isDir }?.vpath ?: "" }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(linCardBackground())
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.surfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            if (coverPath.isNotBlank()) {
                CoilThumb(url = thumbUrl(coverPath), modifier = Modifier.fillMaxSize(), placeholder = R.drawable.ic_folder)
            } else {
                AndroidView(
                    modifier = Modifier.height(48.dp).widthIn(max = 48.dp),
                    factory = { ctx ->
                        ImageView(ctx).apply {
                            setImageResource(R.drawable.ic_folder)
                            setColorFilter(c.primary.value.toInt())
                        }
                    },
                )
            }
        }
        Text(
            text = col.name,
            style = LinNasType.body,
            fontWeight = FontWeight.Bold,
            color = c.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            text = meta,
            style = LinNasType.overline,
            color = c.textDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 合集详情：类型分段条 + 播放全部 + 计数 + 媒体网格。 */
@Composable
fun CollectionDetailScreen(
    media: List<Entry>,
    currentType: String,
    loading: Boolean,
    typeLabel: (String) -> String,
    thumbUrl: (String) -> String,
    onTypeChange: (String) -> Unit,
    onPlayAll: () -> Unit,
    onOpen: (Entry) -> Unit,
    onReorder: (List<String>) -> Unit = {},
    coverPath: String = "",
) {
    val c = LocalLinNasColors.current
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var working by remember(media) { mutableStateOf(media) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var draggingIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    fun keyOf(e: Entry): String = e.vpath ?: e.name
    Column(Modifier.fillMaxSize().background(c.ink)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (coverPath.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(c.surfaceHigh),
                ) {
                    CoilThumb(url = thumbUrl(coverPath), modifier = Modifier.fillMaxSize(), placeholder = R.drawable.ic_folder)
                }
                Spacer(Modifier.width(8.dp))
            }
            Box(Modifier.weight(1f)) {
                TypeSegmentBar(currentType = currentType, onTypeChange = onTypeChange)
            }
            HeaderButton(stringResource(R.string.ui_play_all), c.primary, c.primary, onPlayAll)
        }

        Text(
            text = stringResource(R.string.ui_collection_count_fmt, media.size, typeLabel(currentType)),
            style = LinNasType.overline,
            color = c.textDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
        )

        when {
            loading -> Loading()
            media.isEmpty() -> EmptyStateView(
                kind = EmptyKind.Media,
                title = stringResource(R.string.ui_no_media_kind_fmt, typeLabel(currentType)),
                hint = stringResource(R.string.ui_add_media_kind_hint_fmt, typeLabel(currentType)),
                modifier = Modifier.fillMaxWidth(),
                verticalPadding = 40.dp,
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(working, key = { keyOf(it) }) { entry ->
                    val key = keyOf(entry)
                    val isDragging = key == draggingKey
                    // 被拖的条目跟随手指(自己平移),其它条目用 animateItem 平滑让位。
                    val placement = if (isDragging) Modifier else Modifier.animateItem()
                    MediaCell(
                        entry = entry,
                        thumbUrl = thumbUrl,
                        onClick = { onOpen(entry) },
                        clickEnabled = draggingKey == null,
                        isDragging = isDragging,
                        dragTranslation = if (isDragging) dragOffset else Offset.Zero,
                        modifier = placement
                            .zIndex(if (isDragging) 1f else 0f)
                            .pointerInput(key, media) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { pos ->
                                        val box = gridState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == key }
                                            ?: return@detectDragGesturesAfterLongPress
                                        val idx = working.indexOfFirst { keyOf(it) == key }
                                        if (idx < 0) return@detectDragGesturesAfterLongPress
                                        draggingKey = key
                                        draggingIndex = idx
                                        dragOffset = Offset.Zero
                                        pointer = Offset(box.offset.x.toFloat(), box.offset.y.toFloat()) + pos
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { change, amount ->
                                        if (draggingIndex < 0) return@detectDragGesturesAfterLongPress
                                        change.consume()
                                        dragOffset += amount
                                        pointer += amount
                                        val info = gridState.layoutInfo
                                        val edge = 72.dp.toPx()
                                        val top = info.viewportStartOffset.toFloat()
                                        val bottom = info.viewportEndOffset.toFloat()
                                        if (pointer.y < top + edge) scope.launch { gridState.scrollBy(-18f) }
                                        else if (pointer.y > bottom - edge) scope.launch { gridState.scrollBy(18f) }
                                        val boxes = info.visibleItemsInfo.map {
                                            VisibleBox(it.index, it.offset.x, it.offset.y, it.size.width, it.size.height)
                                        }
                                        val target = targetIndexAtPointer(boxes, pointer.x, pointer.y, draggingIndex)
                                        if (target != draggingIndex && target in working.indices) {
                                            val cur = info.visibleItemsInfo.firstOrNull { it.index == draggingIndex }
                                            val tgt = info.visibleItemsInfo.firstOrNull { it.index == target }
                                            if (cur != null && tgt != null) {
                                                // 换位后修正自身平移量,视觉上保持跟手不跳。
                                                dragOffset += Offset(cur.offset.x.toFloat(), cur.offset.y.toFloat()) -
                                                    Offset(tgt.offset.x.toFloat(), tgt.offset.y.toFloat())
                                                working = moveItem(working, draggingIndex, target)
                                                draggingIndex = target
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        if (draggingIndex >= 0) onReorder(working.map { keyOf(it) })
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
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaCell(
    entry: Entry,
    thumbUrl: (String) -> String,
    onClick: () -> Unit,
    clickEnabled: Boolean = true,
    isDragging: Boolean = false,
    dragTranslation: Offset = Offset.Zero,
    modifier: Modifier = Modifier,
) {
    val c = LocalLinNasColors.current
    val scale by animateFloatAsState(if (isDragging) 1.06f else 1f, label = "mediaCellScale")
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = if (isDragging) dragTranslation.x else 0f
                translationY = if (isDragging) dragTranslation.y else 0f
                shadowElevation = if (isDragging) 10.dp.toPx() else 0f
                shape = RoundedCornerShape(10.dp)
                clip = false
            }
            .then(
                if (isDragging) Modifier.border(2.dp, c.primary, RoundedCornerShape(10.dp)) else Modifier,
            )
            .clickable(enabled = clickEnabled, onClick = onClick)
            .padding(horizontal = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.surfaceHigh),
        ) {
            CoilThumb(
                url = entry.vpath?.let(thumbUrl) ?: "",
                modifier = Modifier.fillMaxSize(),
                placeholder = if (isVideo(entry.name)) R.drawable.ic_video else R.drawable.ic_image,
            )
        }
        Text(
            text = entry.name,
            style = LinNasType.overline,
            color = c.textDim,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 3.dp, end = 3.dp, top = 4.dp),
        )
    }
}

private fun isVideo(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in setOf("mp4", "mkv", "mov", "avi", "webm", "ts", "m4v", "flv", "wmv", "rmvb", "mpg", "mpeg")
}

/** 三段式类型切换（视频 / 图片 / 音乐）。 */
@Composable
private fun TypeSegmentBar(currentType: String, onTypeChange: (String) -> Unit) {
    val c = LocalLinNasColors.current
    val options = listOf(
        "video" to stringResource(R.string.kind_video),
        "image" to stringResource(R.string.kind_image),
        "audio" to stringResource(R.string.kind_audio),
    )
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(c.surfaceHigh)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (key, label) ->
            val on = key == currentType
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) c.primary else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { if (!on) onTypeChange(key) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = LinNasType.caption,
                    color = if (on) c.onPrimary else c.textDim,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Loading() {
    val c = LocalLinNasColors.current
    Box(Modifier.fillMaxSize().padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
        CircularProgressIndicator(color = c.primary, strokeWidth = 2.dp, modifier = Modifier.height(28.dp))
    }
}

/** Coil 缩略图：AndroidView 包 ImageView，走统一的 loadThumb（按控件尺寸 + INEXACT 解码）。 */
@Composable
private fun CoilThumb(
    url: String,
    modifier: Modifier = Modifier,
    placeholder: Int = R.drawable.ic_image,
    bottomPadding: Dp = 0.dp,
) {
    AndroidView(
        modifier = modifier.padding(bottom = bottomPadding),
        factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        update = { view ->
            if (view.tag != url) {
                view.tag = url
                view.loadThumb(url) {
                    placeholder(placeholder)
                    error(placeholder)
                }
            }
        },
    )
}