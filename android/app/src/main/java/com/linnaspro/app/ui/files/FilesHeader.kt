package com.linnaspro.app.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.annotation.StringRes
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import android.content.res.Resources
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * Phase B③-5a:文件 Tab 顶部区(面包屑 / 全库 / 排序 / 视图切换 / 搜索框)、空状态与多选操作条。
 *
 * 列表与网格仍是 RecyclerView(经 AndroidView 留在布局里),这里只接管它上方的控件与两处浮层,
 * 视觉与交互与旧 XML 1:1。
 */

/** 文件 Tab 顶部区的可观察状态。 */
@Stable
class FilesHeaderState {
    /** 面包屑:(标签, 虚拟路径);空列表表示「存储库」根。 */
    var crumbs by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var sortLabel by mutableStateOf("")
    var gridMode by mutableStateOf(false)
    var empty by mutableStateOf(false)
    /** 列表为空是因为筛选把结果滤空了(A-14):空态改说「没有匹配的文件」并给出清除筛选。 */
    var filtered by mutableStateOf(false)
    /** 根视图:存储库总数与可写数量(用于页头副标题)。 */
    var libCount by mutableStateOf(0)
    var writableCount by mutableStateOf(0)
    var selectionCount by mutableStateOf(0)
}

/** 排序按钮文案:"名称 ↑"、"大小 ↓ ·筛"(有筛选时追加)。 */
@StringRes
internal fun sortKeyRes(key: String): Int = when (key) {
    "size" -> R.string.files_sort_size
    "mtime" -> R.string.files_sort_time
    else -> R.string.files_sort_name
}

/** 升/降序箭头(纯符号,不进词条)。 */
internal fun sortArrow(asc: Boolean): String = if (asc) " ↑" else " ↓"

/** 排序按钮文案(控制器等非 Compose 处使用)。 */
internal fun sortLabel(res: Resources, key: String, asc: Boolean, filtered: Boolean): String {
    val base = res.getString(sortKeyRes(key)) + sortArrow(asc)
    return if (filtered) base + res.getString(R.string.files_sort_filtered) else base
}

/** 面包屑列表:为空时回落为单个「存储库」根。 */
internal fun crumbPairs(crumbs: List<Pair<String, String>>): List<Pair<String, String>> =
    if (crumbs.isEmpty()) listOf("" to "") else crumbs

@Composable
fun FilesHeaderBar(
    state: FilesHeaderState,
    onCrumb: (String) -> Unit,
    onSortClick: () -> Unit,
    onViewToggle: () -> Unit,
    onOpenSearch: () -> Unit,
    onMore: () -> Unit = {},
    onSelectAll: () -> Unit = {},
    onCancelSelection: () -> Unit = {},
    modifier: Modifier = Modifier,
    collapsed: Boolean = false,
) {
    val colors = LocalLinNasColors.current
    val trail = crumbPairs(state.crumbs)
    Column(modifier = modifier.fillMaxWidth()) {
        // C6:选择态顶栏——替代面包屑/全库/排序/搜索一整套浏览控件(已选 N / 全选 / 取消)。
        if (state.selectionCount > 0) {
            SelectionToolbar(
                count = state.selectionCount,
                onSelectAll = onSelectAll,
                onCancel = onCancelSelection,
            )
            return@Column
        }

        // 设计稿 v6:根视图顶部「文件」标题 + 库数副标题(进入子目录后面包屑接管)
        if (state.crumbs.size <= 1) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
                    .background(
                        if (collapsed) {
                            colors.surface.copy(alpha = 0.88f)
                        } else {
                            Color.Transparent
                        },
                    )
                    .padding(top = 2.dp, bottom = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.tab_files),
                        color = colors.text,
                        fontSize = if (collapsed) 17.sp else 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (!collapsed && state.libCount > 0) {
                        Text(
                            text = stringResource(R.string.files_root_sub, state.libCount, state.writableCount),
                            color = colors.textDim,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(start = 10.dp, bottom = 1.dp),
                        )
                    }
                }
            }
        }
        // 根视图只显示标题,进入子目录后才出现面包屑
        if (state.crumbs.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                trail.forEachIndexed { index, (label, vpath) ->
                    if (index > 0) {
                        Text(
                            text = "/",
                            color = colors.outline,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    val active = index == trail.lastIndex
                    Text(
                        text = label.ifEmpty { stringResource(R.string.files_root) },
                        color = if (active) colors.primary else colors.textDim,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 150.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.surfaceHigh)
                            .clickable { onCrumb(vpath) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeaderTextButton(
                text = state.sortLabel.ifEmpty { stringResource(sortKeyRes("name")) + sortArrow(true) },
                active = false,
                onClick = onSortClick,
                iconRes = R.drawable.ic_sort,
            )
            Spacer(modifier = Modifier.weight(1f))
            Icon(
                painter = painterResource(if (state.gridMode) R.drawable.ic_list else R.drawable.ic_grid),
                contentDescription = stringResource(R.string.files_toggle_view),
                tint = colors.textDim,
                // 点击区 40dp(原 32dp 过小),内边距同步放大保持图标视觉尺寸
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onViewToggle() }
                    .padding(12.dp),
            )
            IconButton(onClick = onMore, modifier = Modifier.size(40.dp)) {
                Icon(
                    painterResource(R.drawable.ic_more),
                    contentDescription = stringResource(R.string.action_more),
                    tint = colors.textDim,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // v6.1:搜索改成「入口」——点一下进入专门的搜索页(设计稿的独立 Search 屏),
        // 文件页不再就地过滤,避免两套搜索行为不一致。
        SearchEntry(
            hint = stringResource(R.string.search_hint),
            onClick = onOpenSearch,
        )
    }
}

@Composable
private fun HeaderTextButton(
    text: String,
    active: Boolean,
    onClick: () -> Unit,
    iconRes: Int? = null,
) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = colors.textDim,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = text,
            color = if (active) colors.primary else colors.textDim,
            fontSize = 13.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun SearchEntry(
    hint: String,
    onClick: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.outline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_search),
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = hint, color = colors.textDim, fontSize = 15.sp, maxLines = 1)
    }
}

/** 目录为空时的插画 + 两行文案。 */
@Composable
fun FilesEmptyState(
    modifier: Modifier = Modifier,
    filtered: Boolean = false,
    onClearFilters: (() -> Unit)? = null,
) {
    val colors = LocalLinNasColors.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(108.dp)) {
            // 同心圆直接用 Compose 画:bg_empty 是 layer-list,Compose 的 painterResource 只支持矢量/位图,
            // 直接引用会在「空目录」时抛 IllegalArgumentException 把页面打崩(v1.8.80 真机复现)。
            Box(
                Modifier
                    .size(84.dp)
                    .background(colors.surfaceHigh.copy(alpha = 0.45f), CircleShape),
            )
            Box(
                Modifier
                    .size(58.dp)
                    .background(colors.surfaceHigh.copy(alpha = 0.7f), CircleShape),
            )
            Box(
                Modifier
                    .size(40.dp)
                    .background(colors.outline, CircleShape),
            )
            Icon(
                painter = painterResource(R.drawable.ic_folder),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            text = stringResource(
                if (filtered) R.string.files_empty_filtered_title else R.string.files_empty_title,
            ),
            color = colors.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            text = stringResource(
                if (filtered) R.string.files_empty_filtered_hint else R.string.files_empty_hint,
            ),
            color = colors.textDim,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 6.dp),
        )
        // A-14:筛选把结果滤空时给一个直接出口,不用用户去「更多 → 筛选」里逐个关。
        if (filtered && onClearFilters != null) {
            Text(
                text = stringResource(R.string.ui_clear_filters),
                color = colors.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onClearFilters() }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}

/** C6:选择态顶栏(已选 N / 全选 / 取消),与原浏览头部互斥显示。 */
@Composable
private fun SelectionToolbar(count: Int, onSelectAll: () -> Unit, onCancel: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.batch_selected, count),
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        HeaderTextButton(text = stringResource(R.string.batch_select_all), active = false, onClick = onSelectAll)
        HeaderTextButton(text = stringResource(R.string.action_cancel), active = false, onClick = onCancel)
    }
}

/** 长按多选后的底部操作条(浮在列表上):已选数量 + 「操作」入口(全选/取消在顶栏)。 */
@Composable
fun FilesBatchBar(
    count: Int,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .border(1.dp, colors.outline, RoundedCornerShape(18.dp))
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.files_selected_count, count),
            color = colors.text,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        BatchAction(stringResource(R.string.action_batch_operations), colors.primary, onMore)
    }
}

@Composable
private fun BatchAction(text: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        text = text,
        color = color,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
