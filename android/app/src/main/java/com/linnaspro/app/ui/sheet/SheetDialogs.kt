package com.linnaspro.app.ui.sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 输入型弹层的状态(A-18 第二批)。
 *
 * 原来这类弹层由 `ScreenScaffold.Sheet`(View 体系)创建,Compose 页面里每次都要
 * 走一遍 `Sheet(ctx, …)` + `EditText`;这里改成数据驱动的 Compose 实现,调用方只
 * 负责给标题/提示/初始值和确认回调。
 */
data class InputSheetState(
    val title: String,
    val subtitle: String? = null,
    val hint: String,
    val initial: String = "",
    /** 输入框为空时的错误提示;为 null 表示不做空值校验。 */
    val emptyError: String? = null,
    val confirmLabel: String,
    val cancelLabel: String,
    /** 数字键盘(用不上就保持文本)。 */
    val numeric: Boolean = false,
    val onConfirm: (String) -> Unit,
)

/** 确认型弹层(危险操作的二次确认)。 */
data class ConfirmSheetState(
    val title: String,
    val subtitle: String? = null,
    val confirmLabel: String,
    val cancelLabel: String,
    val destructive: Boolean = true,
    val onConfirm: () -> Unit,
)

@Composable
fun InputSheet(state: InputSheetState, onDismiss: () -> Unit) {
    val lin = LocalLinNasColors.current
    var text by remember(state) { mutableStateOf(state.initial) }
    var error by remember(state) { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .background(lin.surface, RoundedCornerShape(24.dp))
                    .border(1.dp, lin.outline, RoundedCornerShape(24.dp))
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(36.dp)
                        .height(4.dp)
                        .background(lin.outline, RoundedCornerShape(2.dp)),
                )
                Text(state.title, color = lin.text, fontWeight = FontWeight.Bold)
                if (!state.subtitle.isNullOrBlank()) {
                    Text(state.subtitle, color = lin.textDim)
                }
                run {
                    OutlinedTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            error = null
                        },
                        singleLine = true,
                        isError = error != null,
                        placeholder = { Text(state.hint, color = lin.textDim) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (state.numeric) KeyboardType.Number else KeyboardType.Text,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                val v = text.trim()
                                if (v.isEmpty() && state.emptyError != null) error = state.emptyError else state.onConfirm(v)
                            },
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = lin.text,
                            unfocusedTextColor = lin.text,
                            focusedBorderColor = lin.primary,
                            unfocusedBorderColor = lin.outline,
                            focusedContainerColor = lin.surfaceHigh,
                            unfocusedContainerColor = lin.surfaceHigh,
                            errorBorderColor = lin.danger,
                            cursorColor = lin.primary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                error?.let { Text(it, color = lin.danger) }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text(state.cancelLabel, color = lin.textDim)
                    }
                    TextButton(
                        onClick = {
                            val v = text.trim()
                            if (v.isEmpty() && state.emptyError != null) error = state.emptyError else state.onConfirm(v)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(state.confirmLabel, color = lin.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmSheet(state: ConfirmSheetState, onDismiss: () -> Unit) {
    val lin = LocalLinNasColors.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .background(lin.surface, RoundedCornerShape(24.dp))
                    .border(1.dp, lin.outline, RoundedCornerShape(24.dp))
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(36.dp)
                        .height(4.dp)
                        .background(lin.outline, RoundedCornerShape(2.dp)),
                )
                Text(state.title, color = lin.text, fontWeight = FontWeight.Bold)
                if (!state.subtitle.isNullOrBlank()) {
                    Text(state.subtitle, color = lin.textDim)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text(state.cancelLabel, color = lin.textDim)
                    }
                    TextButton(
                        onClick = { onDismiss(); state.onConfirm() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            state.confirmLabel,
                            color = if (state.destructive) lin.danger else lin.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
