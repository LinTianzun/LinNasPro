package com.linnaspro.app.ui.compose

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.compose.LocalLinNasColors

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
        Text(text, color = lin.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

/** 空状态:圆形占位 + 标题 + 提示(原 Wol/Sessions 私有 EmptyState)。 */
@Composable
fun EmptyState(title: String, hint: String) {
    val lin = LocalLinNasColors.current
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(88.dp).background(Color.Transparent, CircleShape)
                    .background(lin.surfaceHigh, CircleShape),
            )
            Spacer(Modifier.height(12.dp))
            Text(title, color = lin.text, fontSize = 15.sp)
            Text(hint, color = lin.textDim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 32.dp))
        }
    }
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = if (destructive) lin.danger else lin.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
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
            TextButton(onClick = onBack) { Text("返回", color = lin.primary, fontSize = 13.sp) }
            Text(
                title,
                modifier = Modifier.weight(1f),
                color = lin.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            actions.forEach { (label, onClick) ->
                TextButton(onClick = onClick) { Text(label, color = lin.primary, fontSize = 13.sp) }
            }
        }
        HorizontalDivider(color = lin.outline, modifier = Modifier.padding(horizontal = 16.dp))
    }
}
