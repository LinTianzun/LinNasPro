package com.linnaspro.app.ui.compose
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 管理页顶栏动作:文字按钮。
 * 与 XML 时代 `ScreenUi.headerTextButton`(主色文字 + 无边框按压背景)保持同一视觉。
 */
data class ScreenHeaderAction(val label: String, val onClick: () -> Unit)

/**
 * `ScreenScaffold` 的 Compose 外壳(1.8.66,阶段 B①)。
 *
 * 结构:顶栏(返回 + 单行省略标题 + 右侧动作) + 1dp 分隔线 + 内容区。
 * 内容区仍是宿主,可放 Compose,也可用 `AndroidView` 塞旧 View —— 8 个管理页因此
 * 先统一到 Compose 外壳上,页面内容再按需逐页迁移,不必一次改完。
 */
@Composable
fun ScreenScaffoldHost(
    title: String,
    actions: List<ScreenHeaderAction>,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = LocalLinNasColors.current
    Column(Modifier.fillMaxSize().background(colors.ink)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onBack,
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                Text(stringResource(R.string.action_back), color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
            }
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            )
            actions.forEach { action ->
                TextButton(
                    onClick = action.onClick,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Text(action.label, color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(1.dp)
                .background(colors.outline),
        )
        Box(Modifier.fillMaxSize()) { content() }
    }
}
