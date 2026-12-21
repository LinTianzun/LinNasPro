package com.linnaspro.app.ui.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import org.json.JSONObject
/** 卡内轻量文字按钮(主色),用于「选择 / 完成 / 全选 / 反选」。 */
@Composable
internal fun SuggestTextAction(text: String, onClick: () -> Unit) {
    Text(
        text,
        fontSize = LinNasType.BODY_SMALL.sp,
        fontWeight = FontWeight.Medium,
        color = LocalLinNasColors.current.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            // 触控命中区 ≥48dp
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

private fun suggestKindIcon(kind: String): Int = when (kind) {
    SUGGEST_KIND_DUPLICATE -> R.drawable.ic_sweep
    SUGGEST_KIND_STALE -> R.drawable.ic_history
    else -> R.drawable.ic_file
}

@Composable
private fun suggestKindTint(kind: String): Color = when (kind) {
    SUGGEST_KIND_DUPLICATE -> LinNasAccents.amber
    SUGGEST_KIND_STALE -> LinNasAccents.lilac
    else -> LocalLinNasColors.current.primary
}

/**
 * 单条建议：单条模式点整行展开/收起 paths(最多 5 条)，行尾「清理」触发二次确认；
 * 多选模式左侧换成勾选框，点整行切换勾选、不展开。
 */
@Composable
internal fun SuggestRow(
    item: StorageSuggestion,
    selecting: Boolean,
    checked: Boolean,
    onToggle: () -> Unit,
    onShowFile: (JSONObject) -> Unit,
    onClean: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    val expanded = remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { if (selecting) onToggle() else expanded.value = !expanded.value }
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = { onToggle() },
                    colors = CheckboxDefaults.colors(checkedColor = colors.primary),
                    modifier = Modifier.size(32.dp),
                )
                Spacer(Modifier.width(6.dp))
            } else {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surfaceHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(suggestKindIcon(item.kind)),
                        contentDescription = null,
                        tint = suggestKindTint(item.kind),
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.text,
                    maxLines = 2,
                )
                Text(
                    stringResource(
                        R.string.storage_suggest_row_meta,
                        suggestBytesText(item.bytes),
                        item.count,
                    ),
                    fontSize = LinNasType.CAPTION.sp,
                    color = colors.textDim,
                )
                if (item.detail.isNotBlank()) {
                    Text(
                        item.detail,
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!selecting) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(colors.danger.copy(alpha = 0.14f))
                        .clickable { onClean() }
                        // 触控命中区 ≥48dp
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        stringResource(R.string.storage_suggest_clean),
                        fontSize = LinNasType.CAPTION.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.danger,
                    )
                }
            }
        }
        if (!selecting && expanded.value) {
            val shown = item.paths.take(5)
            shown.forEach { path ->
                Text(
                    path,
                    fontSize = LinNasType.CAPTION.sp,
                    color = colors.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            onShowFile(
                                JSONObject()
                                    .put("path", path)
                                    .put("name", path.trimEnd('/').substringAfterLast('/')),
                            )
                        }
                        .padding(start = 40.dp, top = 6.dp, bottom = 6.dp),
                )
            }
            if (item.paths.size > shown.size) {
                Text(
                    stringResource(R.string.storage_suggest_more_paths, item.paths.size - shown.size),
                    fontSize = LinNasType.CAPTION.sp,
                    color = colors.textDim,
                    modifier = Modifier.padding(start = 40.dp, top = 2.dp, bottom = 6.dp),
                )
            }
        }
    }
}
