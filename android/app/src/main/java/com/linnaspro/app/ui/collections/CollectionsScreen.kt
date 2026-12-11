package com.linnaspro.app.ui.collections

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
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
    val firstImage = col.entries.firstOrNull { !it.isDir }?.vpath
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
            if (firstImage != null) {
                CoilThumb(url = thumbUrl(firstImage), modifier = Modifier.fillMaxSize(), placeholder = R.drawable.ic_folder)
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
) {
    val c = LocalLinNasColors.current
    Column(Modifier.fillMaxSize().background(c.ink)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(media, key = { it.vpath ?: it.name }) { entry ->
                    MediaCell(
                        entry = entry,
                        thumbUrl = thumbUrl,
                        onClick = { onOpen(entry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaCell(entry: Entry, thumbUrl: (String) -> String, onClick: () -> Unit) {
    val c = LocalLinNasColors.current
    Column(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .clickable(onClick = onClick),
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
