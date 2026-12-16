package com.linnaspro.app.ui.vault

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.linnaspro.app.Haptics
import com.linnaspro.app.Prefs
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.loadThumb

/**
 * 「我的系列」对齐「我的合集」的列表/详情布局零件:
 * 搜索框、列表/网格切换、列表行、详情网格瓦片、详情顶部 pill。
 */

internal const val VAULT_SERIES_GRID_PREF = "vault_series_grid"
internal const val VAULT_SERIES_DETAIL_GRID_PREF = "vault_series_detail_grid"

/** Prefs 在纯 Compose 单测里可能没初始化:失败就退回默认值,别让页面起不来。 */
internal fun vaultSeriesPrefBool(key: String, default: Boolean): Boolean =
    runCatching { Prefs.getBool(key, default) }.getOrDefault(default)

internal fun vaultSeriesPrefSet(key: String, value: Boolean) {
    runCatching { Prefs.setBool(key, value) }
}

@Composable
internal fun VaultSeriesSearchBox(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    Row(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(lin.surfaceHigh)
            .border(1.dp, lin.outline.copy(alpha = 0.55f), RoundedCornerShape(13.dp))
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_search), null,
            tint = lin.textDim, modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    stringResource(R.string.vault_series_search_hint),
                    fontSize = LinNasType.BODY_SMALL.sp,
                    color = lin.textDim.copy(alpha = 0.7f),
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = LinNasType.BODY_SMALL.sp, color = lin.text),
                cursorBrush = SolidColor(lin.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_close), null,
                    tint = lin.textDim, modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
internal fun VaultSeriesViewToggle(grid: Boolean, onToggle: () -> Unit) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    Box(
        Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable {
                Haptics.selection(view)
                onToggle()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (grid) R.drawable.ic_list else R.drawable.ic_grid),
            stringResource(
                if (grid) R.string.vault_series_view_list else R.string.vault_series_view_grid,
            ),
            tint = lin.textDim,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
internal fun VaultSeriesToolbar(
    query: String,
    onQueryChange: (String) -> Unit,
    grid: Boolean,
    onToggleGrid: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VaultSeriesSearchBox(query, onQueryChange, Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        VaultSeriesViewToggle(grid, onToggleGrid)
    }
}

/** 系列详情顶部的「播放全部」「添加内容」两枚 pill(与合集详情同款)。 */
@Composable
internal fun VaultSeriesDetailToolbar(
    query: String,
    onQueryChange: (String) -> Unit,
    grid: Boolean,
    onToggleGrid: () -> Unit,
    showPills: Boolean,
    onPlayAll: () -> Unit,
    onAddContent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        VaultSeriesToolbar(query, onQueryChange, grid, onToggleGrid)
        if (showPills) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VaultSeriesPill(stringResource(R.string.ui_play_all), onPlayAll)
                VaultSeriesPill(stringResource(R.string.favcol_add_content), onAddContent)
            }
        }
    }
}

@Composable
internal fun VaultSeriesPill(label: String, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(lin.primary.copy(alpha = 0.14f))
            .clickable {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.Medium,
            color = lin.primary,
            maxLines = 1,
        )
    }
}

/** 系列列表的列表行(网格模式之外的那一半),和「我的合集」的 CollectionRow 同一套骨架。 */
@Composable
internal fun VaultSeriesListRow(
    s: VaultSeriesItem,
    onOpen: () -> Unit,
    onMore: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    val interaction = rememberPressSource()
    Row(
        Modifier
            .fillMaxWidth()
            .linPressScale(interaction)
            .clip(RoundedCornerShape(14.dp))
            .background(linCardBackground(raised = true))
            .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable {
                Haptics.tap(view)
                onOpen()
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SeriesCover(s, size = 48.dp, radius = 12.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = s.name,
                color = lin.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.vault_series_count, s.count),
                color = lin.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
            )
        }
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable { onMore() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_more), null,
                tint = lin.textDim,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun VaultSeriesNewListRow(onCreate: () -> Unit) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, lin.text.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
            .clickable {
                Haptics.tap(view)
                onCreate()
            }
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_folder_add), null,
            tint = lin.textDim,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.vault_series_create),
            color = lin.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun flattenSeries(items: List<OrderedVaultItem>): List<OrderedVaultItem> {
    val out = ArrayList<OrderedVaultItem>()
    fun add(o: OrderedVaultItem) {
        out += o
        o.children.forEach(::add)
    }
    items.forEach(::add)
    return out
}

/** 系列详情网格视图:把文件夹子项像列表视图一样拍平,3 列瓦片(对齐合集详情的网格)。 */
@Composable
internal fun VaultSeriesDetailGrid(
    items: List<OrderedVaultItem>,
    selecting: Boolean,
    selected: Set<String>,
    onToggleSelect: (String) -> Unit,
    onOpen: (OrderedVaultItem) -> Unit,
    onMore: (OrderedVaultItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val flat = remember(items) { flattenSeries(items) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier,
    ) {
        items(flat, key = { it.item.rel }) { o ->
            VaultSeriesDetailTile(
                o = o,
                selecting = selecting,
                selected = o.item.rel in selected,
                onToggleSelect = onToggleSelect,
                onOpen = onOpen,
                onMore = onMore,
            )
        }
    }
}

@Composable
private fun VaultSeriesDetailTile(
    o: OrderedVaultItem,
    selecting: Boolean,
    selected: Boolean,
    onToggleSelect: (String) -> Unit,
    onOpen: (OrderedVaultItem) -> Unit,
    onMore: (OrderedVaultItem) -> Unit,
) {
    val lin = LocalLinNasColors.current
    val interaction = rememberPressSource()
    Column(
        Modifier
            .fillMaxWidth()
            .linPressScale(interaction)
            .clip(RoundedCornerShape(14.dp))
            .background(linCardBackground(raised = true))
            .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable { if (selecting) onToggleSelect(o.item.rel) else onOpen(o) }
            .padding(6.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(lin.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            if (o.item.thumbUrl != null) {
                AndroidView(
                    factory = { ctx ->
                        ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    },
                    update = { iv -> iv.loadThumb(o.item.thumbUrl) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Icon(
                    painterResource(if (o.item.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                    null,
                    tint = lin.textDim,
                    modifier = Modifier.size(24.dp),
                )
            }
            if (selecting) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onToggleSelect(o.item.rel) },
                    modifier = Modifier.align(Alignment.TopStart),
                )
            } else if (o.draggable) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(2.dp)
                        .size(26.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(lin.ink.copy(alpha = 0.42f))
                        .clickable { onMore(o) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_more), null,
                        tint = lin.textDim,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        Text(
            text = o.item.name,
            color = lin.text,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp, start = 2.dp, end = 2.dp),
        )
        if (o.item.meta.isNotBlank()) {
            Text(
                text = o.item.meta,
                color = lin.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 2.dp),
            )
        }
    }
}
