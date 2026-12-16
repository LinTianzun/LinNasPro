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
/** 平铺网格的月份标题(未知时间的组用 media_month_unknown)。 */
@Composable
internal fun MonthHeaderRow(month: MediaMonthKey, count: Int) {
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
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.media_group_count, count),
            color = colors.textDim,
            fontSize = LinNasType.OVERLINE.sp,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** 文件夹模式的分区标题(子目录 / 直属媒体)。 */
@Composable
internal fun SectionHeaderRow(folders: Boolean, count: Int) {
    val colors = LocalLinNasColors.current
    Text(
        text = stringResource(
            if (folders) R.string.media_c_folders_count else R.string.media_c_media_count,
            count,
        ),
        color = colors.text,
        fontSize = LinNasType.BODY_SMALL.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
    )
}

/** 网格里的媒体卡片:方形封面 + 文件名(最多两行)+ 视频播放徽标。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun MediaCell(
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
            fontSize = LinNasType.OVERLINE.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 4.dp),
        )
    }
}

/** 列表里的一行媒体:54dp 方形封面 + 名称 + 扩展名·大小。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun MediaRow(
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
                fontSize = LinNasType.BODY_SMALL.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = mediaListMeta(entry)
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    color = colors.textDim,
                    fontSize = LinNasType.OVERLINE.sp,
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
internal fun FolderRow(entry: MediaFolderEntry, onOpenFolder: (MediaFolderEntry) -> Unit) {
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
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.files_folder),
                color = colors.textDim,
                fontSize = LinNasType.OVERLINE.sp,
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
internal fun FolderUpBar(onClick: () -> Unit) {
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
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}
