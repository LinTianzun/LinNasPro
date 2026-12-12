package com.linnaspro.app.ui.settings
import com.linnaspro.app.ui.compose.LinAlertDialog
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 「修改访问口令」对话框:旧 `SettingsTabController.showTokenDialog/doSaveToken` 的 Compose 版本。
 *
 * 校验走 [SettingsLogic.tokenProblem]:两项都留空 = 取消口令(与旧实现一致)。
 * 保存动作(网络 + 写 `ServerConfig.token`)留给调用方,这里只负责输入与错误提示。
 */
@Composable
fun TokenDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val colors = LocalLinNasColors.current
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    LinAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text(stringResource(R.string.settings_token_change), fontSize = LinNasType.SUBTITLE.sp, color = colors.text) },
        text = {
            Column {
                Text(stringResource(R.string.settings_token_sub), fontSize = LinNasType.CAPTION.sp, color = colors.textDim)
                OutlinedTextField(
                    value = first,
                    onValueChange = { first = it; errorRes = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.settings_token_label), fontSize = LinNasType.CAPTION.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                )
                OutlinedTextField(
                    value = second,
                    onValueChange = { second = it; errorRes = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.settings_token_confirm), fontSize = LinNasType.CAPTION.sp) },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                errorRes?.let {
                    Text(
                        stringResource(it),
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.danger,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (SettingsLogic.tokenProblem(first, second)) {
                    SettingsLogic.TokenProblem.CLEAR -> onSave("")
                    SettingsLogic.TokenProblem.OK -> onSave(first)
                    SettingsLogic.TokenProblem.TOO_SHORT -> errorRes = R.string.settings_token_short
                    SettingsLogic.TokenProblem.MISMATCH -> errorRes = R.string.settings_token_mismatch
                }
            }) {
                Text(stringResource(R.string.action_save), color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = colors.textDim, fontSize = LinNasType.BODY_SMALL.sp)
            }
        },
    )
}

/**
 * 「系统信息」弹层:旧 `SettingsTabController.showSysInfo()` 的 Compose 版本。
 *
 * 分节与文案由 [SettingsLogic.sysInfoGroups] 产出(纯函数,已单测),这里只负责渲染。
 */
@Composable
fun SysInfoDialog(groups: List<SettingsLogic.SysInfoGroup>, onDismiss: () -> Unit) {
    val colors = LocalLinNasColors.current
    LinAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = {
            Column {
                Text(stringResource(R.string.settings_sysinfo), fontSize = LinNasType.SUBTITLE.sp, color = colors.text)
                Text(
                    stringResource(R.string.settings_sysinfo_sub),
                    fontSize = LinNasType.CAPTION.sp,
                    color = colors.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                groups.forEachIndexed { index, group ->
                    Text(
                        stringResource(group.titleRes),
                        fontSize = LinNasType.CAPTION.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textDim,
                        modifier = Modifier.padding(top = if (index == 0) 2.dp else 12.dp, bottom = 2.dp),
                    )
                    group.rows.forEach { row ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Text(
                                stringResource(row.labelRes),
                                fontSize = LinNasType.BODY_SMALL.sp,
                                color = colors.textDim,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                row.raw ?: row.valueRes?.let { stringResource(it, *row.args.toTypedArray()) }.orEmpty(),
                                fontSize = LinNasType.BODY_SMALL.sp,
                                color = colors.text,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close), color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
            }
        },
    )
}
