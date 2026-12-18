package com.linnaspro.app.ui.compose
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView

/**
 * B3 组件沉淀 —— 跨 Compose 页面共享的 UI 组件库。
 *
 * 由 WolActivity / SessionsActivity 中逐字相同的私有实现收敛而来(行为 1:1):
 * 颜色统一改读 [LocalLinNasColors],去掉原先透传的 `lin: LinNasColors` 参数。
 * 新页面优先复用这些组件,不再各写一份私有实现。
 */

/** 区块小标题:圆点 + 粗体文本(原 Wol/Sessions 私有 SectionHeader)。 */
@Composable
fun SectionHeader(text: String) {
    val lin = LocalLinNasColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    ) {
        Box(Modifier.size(8.dp).background(lin.primary, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, color = lin.text, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.Bold)
    }
}

/** 空状态:统一走 `EmptyStateView`(插画 + 标题 + 提示),不再是各页面自己画的圆占位。 */
@Composable
fun EmptyState(title: String, hint: String) {
    EmptyStateView(
        kind = EmptyKind.Generic,
        title = title,
        hint = hint,
        modifier = Modifier.fillMaxSize(),
        centerVertically = true,
    )
}

/** 确认对话框(原 Wol/Sessions 私有 ConfirmDialog)。destructive=true 时确认按钮用 danger 色。 */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmText: String,
    destructive: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    LinAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = lin.text) },
        // 正文用主文字色（正文 >=4.5），仅真正的次要提示才用 lin.textDim。
        text = { Text(text, color = lin.text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = if (destructive) lin.danger else lin.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel), color = lin.primary) } },
    )
}

/** 页面顶栏:56dp 高 + 返回 + 标题 + 右侧动作文字按钮(由 Wol/Sessions 内联顶栏参数化而来)。 */
@Composable
fun ScreenTopBar(
    title: String,
    onBack: () -> Unit,
    actions: List<Pair<String, () -> Unit>> = emptyList(),
) {
    val lin = LocalLinNasColors.current
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.action_back), color = lin.primary, fontSize = LinNasType.BODY_SMALL.sp) }
            Text(
                title,
                modifier = Modifier.weight(1f),
                color = lin.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
            )
            actions.forEach { (label, onClick) ->
                TextButton(onClick = onClick) { Text(label, color = lin.primary, fontSize = LinNasType.BODY_SMALL.sp) }
            }
        }
        HorizontalDivider(color = lin.outline, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

/** 只有「知道/关闭」一个按钮的提示框(关于页、只读说明等),替代 AppCompat `AlertDialog`。 */
@Composable
fun InfoDialog(
    title: String,
    text: String,
    closeText: String,
    onDismiss: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    LinAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = lin.text) },
        // 正文用主文字色（正文 >=4.5），仅真正的次要提示才用 lin.textDim。
        text = { Text(text, color = lin.text) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(closeText, color = lin.primary) }
        },
    )
}

/**
 * 统一主题化的确认/提示弹窗。
 *
 * 直接用 Material3 `AlertDialog` 时,容器色与文字色取的是 MaterialTheme 的默认 ColorScheme
 * (并非本 App 的十套主题色),在深色主题下会出现「浅底白字」看不清。这里把容器、标题、正文、
 * 图标色一次性绑到 [LocalLinNasColors],各页面不再各写一份 containerColor/textContentColor。
 */
@Composable
fun LinAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    containerColor: Color? = null,
) {
    val c = LocalLinNasColors.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        containerColor = containerColor ?: c.surfaceHigh,
        titleContentColor = c.text,
        // 正文用主文字色 c.text（而非次要色 c.textDim）：弹窗正文是用户要读的主体，
        // 用次要灰在深色主题下会「发灰、看不清」（用户两次投诉的核心）。
        // 次要说明文字请用 c.textDim（>=3.0 达标），正文一律 c.text（>=4.5）。
        textContentColor = c.text,
        iconContentColor = c.primary,
        shape = RoundedCornerShape(20.dp),
    )
}
