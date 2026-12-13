package com.linnaspro.app.ui.space

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 弹层里的一行「标题 + 说明 + 开关」。
 *
 * 原来这段是 View 版 `LinearLayout` + `MaterialSwitch` 手工拼出来的;
 * 迁到 Compose 后由调用方(对话空间的「空间管理」)放在 `FormSheetState.extra` 里。
 * 文案全部由调用方传入,组件本身不含固定中文。
 */
@Composable
fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val lin = LocalLinNasColors.current
    var on by remember(checked) { mutableStateOf(checked) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = lin.text, fontSize = LinNasType.BODY.sp)
            subtitle?.let {
                Text(it, color = lin.textDim, fontSize = LinNasType.CAPTION.sp)
            }
        }
        Switch(
            checked = on,
            onCheckedChange = {
                on = it
                onCheckedChange(it)
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = lin.onPrimary,
                checkedTrackColor = lin.primary,
                checkedBorderColor = lin.primary,
                uncheckedThumbColor = lin.textDim,
                uncheckedTrackColor = lin.surfaceHigh,
                uncheckedBorderColor = lin.outline,
            ),
        )
    }
}

/** 弹层里分组的小标题(如「账号」「我的设备」),文案由调用方传入,组件不含固定中文。 */
@Composable
fun SheetGroupLabel(text: String) {
    val lin = LocalLinNasColors.current
    Text(
        text,
        color = lin.textDim,
        fontSize = LinNasType.CAPTION.sp,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
    )
}
