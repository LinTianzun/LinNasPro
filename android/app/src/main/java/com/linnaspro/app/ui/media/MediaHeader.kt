package com.linnaspro.app.ui.media
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FileKinds
import com.linnaspro.app.OfflineStore
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * P6:媒体 Tab 头部(类型 / 浏览模式 / 路径 / 离线计数)的 Compose 试点。
 *
 * 只接管头部的三行控件;下方网格仍是 RecyclerView(经 AndroidView 留在布局里),
 * 行为与旧 XML 一致:切类型回根目录、切模式只换列表适配器。
 */

/** 媒体库排序口径(对齐 Web:最新 / 名称 / 大小)。 */
enum class MediaSort(val param: String) {
    Taken("taken"),
    Name("name"),
    Size("size"),
}

/** 媒体头部的可观察状态。 */
@Stable
class MediaHeaderState {
    /** video / image / audio */
    var type by mutableStateOf("video")
    /** flat=全部平铺 / folder=文件夹浏览 */
    var mode by mutableStateOf("flat")
    /** 文件夹模式的当前路径(空串 = 全部媒体根)。 */
    var path by mutableStateOf("")
    /** 已离线(下载完成)的媒体条数,供「离线可用」提示用。 */
    var offlineCount by mutableIntStateOf(0)
    /** 当前类型已加载的条目数,用于副标题「照片 · 126 项」。 */
    var count by mutableIntStateOf(0)
    /** v6 #3:媒体库 chips;`lib` 为空串表示「全部」。 */
    var libs by mutableStateOf(listOf<MediaLibRow>())
    var lib by mutableStateOf("")
    /** 当前类型下没有任何媒体的库 id(置灰,近似「无媒体」)。 */
    var libEmpty by mutableStateOf(emptySet<String>())
    /** v6.1:平铺模式的展示形态 grid(网格)/ list(列表)。 */
    var viewMode by mutableStateOf("grid")
    /** 媒体排序:默认最新(taken,按拍摄/修改时间倒序)。 */
    var sort by mutableStateOf(MediaSort.Taken)
}

/** 媒体库 chips 的一行数据(id 对应服务端 Library.id)。 */
data class MediaLibRow(val id: String, val name: String)

/** 统计已下载完成、扩展名属于视频/图片/音频的离线条目数(纯函数,便于单测)。 */
internal fun offlineMediaCount(items: List<OfflineStore.Item>): Int = items.count { item ->
    item.status == OfflineStore.ST_DONE && FileKinds.extOf(item.name).let {
        it in FileKinds.VIDEO || it in FileKinds.IMAGE || it in FileKinds.AUDIO
    }
}

@Composable
fun MediaHeaderBar(
    state: MediaHeaderState,
    onType: (String) -> Unit,
    onMode: (String) -> Unit,
    onLib: (String) -> Unit,
    onViewMode: (String) -> Unit,
    onSort: (MediaSort) -> Unit,
    onOpenOffline: () -> Unit,
    modifier: Modifier = Modifier,
    collapsed: Boolean = false,
) {
    val colors = LocalLinNasColors.current
    // P5:滚动时头部收窄并铺半透明底(毛玻璃观感,API 31+ 才有真 blur,这里用 88% surface 模拟)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
            .background(
                if (collapsed) {
                    colors.surface.copy(alpha = 0.88f)
                } else {
                    Color.Transparent
                },
            ),
    ) {
        // 页头:标题 + 副标题(设计稿 v6 的 .hdr);收窄时只留单行小标题
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = if (collapsed) Alignment.CenterVertically else Alignment.Top,
        ) {
            Text(
                text = stringResource(R.string.tab_media),
                color = colors.text,
                fontSize = if (collapsed) 17.sp else 24.sp,
                fontWeight = FontWeight.Bold,
            )
            if (!collapsed) {
                Text(
                    text = stringResource(R.string.media_page_sub),
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(start = 10.dp, bottom = 1.dp)
                        .align(Alignment.Bottom),
                )
            }
        }
        Spacer(Modifier.height(if (collapsed) 8.dp else 12.dp))
        if (state.libs.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                LibChip(
                    label = stringResource(R.string.media_all),
                    selected = state.lib.isEmpty(),
                    enabled = true,
                    onClick = { onLib("") },
                )
                state.libs.forEach { lib ->
                    LibChip(
                        label = lib.name,
                        selected = state.lib == lib.id,
                        enabled = lib.id !in state.libEmpty,
                        onClick = { onLib(lib.id) },
                    )
                }
            }
        }
        SegmentRow(
            labels = listOf(
                "video" to stringResource(R.string.media_video),
                "image" to stringResource(R.string.media_image),
                "audio" to stringResource(R.string.media_music),
                "doc" to stringResource(R.string.media_doc),
            ),
            selected = state.type,
            onSelect = onType,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SegmentRow(
                labels = listOf(
                    "flat" to stringResource(R.string.media_all),
                    "folder" to stringResource(R.string.files_folder),
                ),
                selected = state.mode,
                onSelect = onMode,
                compact = true,
            )
            Spacer(modifier = Modifier.weight(1f))
            run {
                IconButton(
                    onClick = { onViewMode(if (state.viewMode == "grid") "list" else "grid") },
                    // 30dp 的点击区偏小,补到 40dp 无障碍下限
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(if (state.viewMode == "grid") R.drawable.ic_list else R.drawable.ic_grid),
                        contentDescription = stringResource(
                            if (state.viewMode == "grid") R.string.media_view_list else R.string.media_view_grid,
                        ),
                        tint = colors.textDim,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (state.offlineCount > 0) {
                Text(
                    text = stringResource(R.string.media_offline_count, state.offlineCount),
                    color = colors.primary,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.surfaceHigh)
                        .clickable { onOpenOffline() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        if (state.mode == "folder") {
            Text(
                text = state.path.ifEmpty { stringResource(R.string.media_root) },
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        // 排序:与 Web 一致的最新 / 名称 / 大小;紧凑分段条放在浏览模式行下方。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.media_sort_label),
                color = colors.textDim,
                fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier.padding(end = 8.dp),
            )
            SegmentRow(
                labels = listOf(
                    MediaSort.Taken.param to stringResource(R.string.media_sort_taken),
                    MediaSort.Name.param to stringResource(R.string.media_sort_name),
                    MediaSort.Size.param to stringResource(R.string.media_sort_size),
                ),
                selected = state.sort.param,
                onSelect = { key -> MediaSort.values().firstOrNull { it.param == key }?.let(onSort) },
                compact = true,
            )
        }
    }
}

/** 媒体库 chip:选中=主色 14% 底 + 主色 35% 描边;该库在当前类型下无媒体时置灰不可点。 */
@Composable
private fun LibChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) colors.primary.copy(alpha = 0.14f) else colors.surfaceHigh)
            .border(
                width = 1.dp,
                color = if (selected) colors.primary.copy(alpha = 0.35f) else Color.Transparent,
                shape = RoundedCornerShape(999.dp),
            )
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = if (selected) colors.primary else colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 胶囊分段控件:选中态主色 12% 底 + 主色字,未选中透明 + 次色字。 */
@Composable
private fun SegmentRow(
    labels: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    compact: Boolean = false,
) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.surfaceHigh)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        labels.forEach { (key, label) ->
            val active = key == selected
            Box(
                modifier = if (compact) {
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) colors.primary.copy(alpha = 0.12f) else colors.surfaceHigh.copy(alpha = 0f))
                        .clickable { onSelect(key) }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                } else {
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) colors.primary.copy(alpha = 0.12f) else colors.surfaceHigh.copy(alpha = 0f))
                        .clickable { onSelect(key) }
                        .padding(vertical = 8.dp)
                },
            ) {
                Text(
                    text = label,
                    color = if (active) colors.primary else colors.textDim,
                    fontSize = if (compact) 11.sp else 13.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}
