package com.linnaspro.app.ui.trash

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FileFormat
import com.linnaspro.app.R
import com.linnaspro.app.TrashItem
import com.linnaspro.app.compose.LocalLinNasColors
import androidx.compose.ui.res.stringResource

/**
 * B③-6:回收站的列表与占位改由 Compose 渲染(替换 `activity_trash.xml` + `item_file.xml`)。
 * 行内容、恢复/删除入口、只读提示与旧实现 1:1;逻辑仍在 `TrashActivity`。
 */

/** 一行回收站条目的展示数据。 */
data class TrashRow(val item: TrashItem, val meta: String)

@Stable
class TrashUiState {
    var hint by mutableStateOf("")
    var rows by mutableStateOf<List<TrashRow>>(emptyList())
    var empty by mutableStateOf(false)
}

/** 副标题:大小 · 删除时间 · 所属库(库名可缺省)。 */
internal fun trashMetaLabel(size: Long, trashedAt: Long, libName: String?): String = buildString {
    append(FileFormat.size(size))
    if (trashedAt > 0) append("  ·  " + FileFormat.date(trashedAt))
    if (!libName.isNullOrBlank()) append("  ·  " + libName)
}

/** 提示行文案:空回收站与有条目两种(非 Compose 调用方用)。 */
internal fun trashHintText(res: Resources, count: Int): String =
    if (count <= 0) res.getString(R.string.trash_empty_hint) else res.getString(R.string.trash_count_hint, count)

@Composable
fun TrashScreen(
    state: TrashUiState,
    onBack: () -> Unit,
    onEmpty: () -> Unit,
    onRowMore: (TrashItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxSize().background(colors.ink)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.action_back), color = colors.primary, fontSize = 13.sp)
            }
            Text(
                text = stringResource(R.string.trash_title),
                color = colors.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            TextButton(onClick = onEmpty) {
                Text(stringResource(R.string.trash_empty_action), color = colors.danger, fontSize = 13.sp)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .size(width = 1.dp, height = 1.dp)
                .background(colors.outline),
        )
        Text(
            text = state.hint.ifEmpty { stringResource(R.string.trash_default_hint) },
            color = colors.textDim,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        )
        if (state.empty) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.trash_empty_hint), color = colors.textDim, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 24.dp,
                ),
            ) {
                items(state.rows, key = { it.item.id }) { row ->
                    TrashRowItem(row = row, onMore = onRowMore)
                }
            }
        }
    }
}

@Composable
private fun TrashRowItem(row: TrashRow, onMore: (TrashItem) -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .clickable { onMore(row.item) }
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(if (row.item.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = row.item.name,
                color = colors.text,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = row.meta,
                color = colors.textDim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_more),
            contentDescription = stringResource(R.string.action_more),
            tint = colors.textDim,
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable { onMore(row.item) }
                .padding(12.dp),
        )
    }
}