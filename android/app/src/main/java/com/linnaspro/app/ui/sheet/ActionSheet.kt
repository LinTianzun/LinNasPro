package com.linnaspro.app.ui.sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasSpace

/**
 * A-18 第一批:Compose 版动作单。
 *
 * 与 `ScreenScaffold.Sheet`(View 层 BottomSheetDialog)视觉一致,但整块用 Compose 写:
 * Compose 界面不必再反向依赖 View 层的弹层实现,行高/圆角/语义色直接读 DESIGN.md 令牌。
 */
data class ActionItem(
    val label: String,
    val destructive: Boolean = false,
    /** 可选图标;批量操作这类动作多、需要快速辨认的场景才给(旧 Sheet 版每行都有图标)。 */
    val iconRes: Int? = null,
    /** 可选的第二行说明文字(旧 View 版 Sheet.row 的 subtitle)。 */
    val subtitle: String? = null,
    val onClick: () -> Unit,
)

/** 一次动作单的完整描述:标题(可空) + 动作列表。 */
data class ActionSheetState(
    val title: String?,
    val items: List<ActionItem>,
    val subtitle: String? = null,
)

/**
 * 危险动作判定:与旧 `Sheet` 版 `showActionSheet` 的规则保持一致。
 * 抽成纯函数,单测可直接验证,不必启动 Compose。
 */
fun isDestructiveAction(
    label: String,
    deleteWord: String,
    clearWord: String,
    removeWord: String,
): Boolean = label.startsWith(deleteWord) || label.startsWith(clearWord) || label.contains(removeWord)

/**
 * 底部动作单。行不可滚动超过屏幕 58%,与旧 Sheet 的 `SheetScrollView` 上限一致。
 */
@Composable
fun ActionSheet(state: ActionSheetState, onDismiss: () -> Unit) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.58f).dp
    val panelShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .clip(panelShape)
                    .background(lin.surface)
                    .border(1.dp, lin.outline.copy(alpha = 0.6f), panelShape)
                    .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            ) {
                // 拖拽把手:与 View 版 Sheet 的 handle 同一尺寸与位置
                Box(
                    Modifier
                        .padding(top = 10.dp)
                        .align(Alignment.CenterHorizontally)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(lin.outline),
                )
                if (!state.title.isNullOrBlank()) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = lin.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                }
                if (!state.subtitle.isNullOrBlank()) {
                    Text(
                        text = state.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = lin.textDim,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.padding(top = 12.dp))
                LazyColumn(
                    modifier = Modifier.heightIn(max = maxListHeight),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.items, key = { it.label }) { item ->
                        val rowShape = RoundedCornerShape(LinNasRadius.ROW.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(lin.surfaceHigh)
                                .clickable {
                                    Haptics.tap(view)
                                    onDismiss()
                                    item.onClick()
                                }
                                .padding(horizontal = LinNasSpace.rowInner, vertical = LinNasSpace.rowVertical),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item.iconRes?.let { res ->
                                Icon(
                                    painter = painterResource(res),
                                    contentDescription = null,
                                    tint = if (item.destructive) lin.danger else lin.textDim,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (item.destructive) lin.danger else lin.text,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                item.subtitle?.let { sub ->
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = lin.textDim,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.width(1.dp)) }
                }
            }
        }
    }
}
