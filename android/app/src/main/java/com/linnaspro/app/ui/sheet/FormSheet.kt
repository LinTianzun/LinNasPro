package com.linnaspro.app.ui.sheet

import androidx.compose.runtime.mutableIntStateOf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasType

/** 表单/信息弹层里按钮的三种样式。 */
enum class FormActionStyle { Primary, Tonal, Danger }

/** 表单里的一行输入。`required` 为真时留空会就地报错、不触发动作。 */
data class FormField(
    val hint: String,
    val initial: String = "",
    val numeric: Boolean = false,
    val password: Boolean = false,
    val required: Boolean = false,
    val requiredError: String? = null,
)

/** 表单底部动作。回调拿到当前所有输入值与分段选择下标。 */
data class FormAction(
    val label: String,
    val style: FormActionStyle = FormActionStyle.Tonal,
    /** 可选图标,用于「用指纹解锁」这类带图标入口。 */
    val iconRes: Int? = null,
    /**
     * 确认类动作默认「先关闭弹层再执行回调」(与 InputSheet/ConfirmSheet 一致):
     * 异步结果失败由调用方 toast 反馈,不再依赖各调用点自己 dismiss。
     * 需要「点了留在弹层」的动作(如复制链接、查看二维码)显式传 false。
     */
    val autoDismiss: Boolean = true,
    val onClick: (values: List<String>, segment: Int) -> Unit,
)

/**
 * 通用弹层:标题/副标题 + 纯文本行 + 键值信息 + 输入框 + 分段选择 + 任意附加内容 + 动作按钮。
 * 用来接替 View 版 `Sheet` 里「信息 + 输入 + 若干动作」这类混合场景。
 */
data class FormSheetState(
    val title: String,
    val subtitle: String? = null,
    val texts: List<String> = emptyList(),
    val info: List<InfoRow> = emptyList(),
    val fields: List<FormField> = emptyList(),
    val segments: List<String> = emptyList(),
    val selectedSegment: Int = 0,
    val actions: List<FormAction> = emptyList(),
    val extra: (@Composable () -> Unit)? = null,
    /** 常驻错误提示(例如密码不对);非空时显示在动作按钮上方。 */
    val errorText: String? = null,
    /** 跨字段校验:返回非空则把该文案当错误显示,并拦下这次点击。 */
    val validate: ((values: List<String>, segment: Int) -> String?)? = null,
)

@Composable
fun FormSheet(state: FormSheetState, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            FormPanel(state, onDismiss)
        }
    }
}

@Composable
fun FormPanel(state: FormSheetState, onDismiss: () -> Unit) {
    val drag = rememberSheetDragState(onDismiss)
    val lin = LocalLinNasColors.current
    val values = remember(state) {
        mutableStateListOf<String>().apply { addAll(state.fields.map { it.initial }) }
    }
    val errors = remember(state) {
        mutableStateListOf<String?>().apply { addAll(state.fields.map { null }) }
    }
    var segment by remember(state) { mutableIntStateOf(state.selectedSegment) }
    var formError by remember(state) { mutableStateOf<String?>(null) }

    PanelColumn(drag = drag) {
        SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
        Text(state.title, color = lin.text, fontWeight = FontWeight.Bold, fontSize = LinNasType.SUBTITLE.sp)
        if (!state.subtitle.isNullOrBlank()) {
            Text(state.subtitle, color = lin.textDim, fontSize = LinNasType.CAPTION.sp)
        }
        val body = @Composable {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.texts.forEach { t ->
                    Text(t, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontFamily = FontFamily.Monospace)
                }
                state.info.forEach { row ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(row.label, color = lin.textDim, fontSize = LinNasType.BODY_SMALL.sp, modifier = Modifier.weight(1f))
                        Text(
                            row.value,
                            color = lin.text,
                            fontSize = LinNasType.BODY_SMALL.sp,
                            fontFamily = if (row.mono) FontFamily.Monospace else FontFamily.Default,
                        )
                    }
                }
                state.fields.forEachIndexed { i, f ->
                    OutlinedTextField(
                        value = values[i],
                        onValueChange = {
                            values[i] = it
                            if (errors[i] != null) errors[i] = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        isError = errors[i] != null,
                        placeholder = { Text(f.hint, fontSize = LinNasType.BODY_SMALL.sp) },
                        visualTransformation = if (f.password) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = when {
                                f.password -> KeyboardType.Password
                                f.numeric -> KeyboardType.Number
                                else -> KeyboardType.Text
                            },
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = lin.primary,
                            unfocusedBorderColor = lin.outline,
                            focusedTextColor = lin.text,
                            unfocusedTextColor = lin.text,
                            cursorColor = lin.primary,
                            focusedPlaceholderColor = lin.textDim,
                            unfocusedPlaceholderColor = lin.textDim,
                            errorBorderColor = lin.danger,
                        ),
                    )
                    errors[i]?.let { msg ->
                        Text(msg, color = lin.danger, fontSize = LinNasType.CAPTION.sp)
                    }
                }
                if (state.segments.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.segments.forEachIndexed { i, label ->
                            val on = i == segment
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (on) lin.primary else lin.surfaceHigh)
                                    .clickable { segment = i }
                                    .padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    fontSize = LinNasType.CAPTION.sp,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (on) lin.onPrimary else lin.textDim,
                                )
                            }
                        }
                    }
                }
                state.extra?.invoke()
            }
        }
        // 内容多时(例如带二维码)允许滚动,避免长表单把按钮挤出屏幕
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { body() }
        val shownError = formError ?: state.errorText
        if (!shownError.isNullOrBlank()) {
            Text(shownError, color = lin.danger, fontSize = LinNasType.CAPTION.sp)
        }
        state.actions.forEach { action ->
            val bg = when (action.style) {
                FormActionStyle.Primary -> lin.primary
                FormActionStyle.Danger -> lin.danger.copy(alpha = 0.14f)
                FormActionStyle.Tonal -> lin.surfaceHigh
            }
            val fg = when (action.style) {
                FormActionStyle.Primary -> lin.onPrimary
                FormActionStyle.Danger -> lin.danger
                FormActionStyle.Tonal -> lin.text
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .clickable {
                        // 必填项留空:就地报错并停在弹层里,交给用户继续输入
                        var blocked = false
                        state.fields.forEachIndexed { i, f ->
                            if (f.required && values[i].isBlank()) {
                                errors[i] = f.requiredError ?: f.hint
                                blocked = true
                            }
                        }
                        if (!blocked) {
                            val msg = state.validate?.invoke(values.toList(), segment)
                            if (msg.isNullOrBlank()) {
                                if (action.autoDismiss) onDismiss()
                                action.onClick(values.toList(), segment)
                            } else {
                                formError = msg
                            }
                        }
                    }
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    action.iconRes?.let { res ->
                        Icon(painterResource(res), contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
                    }
                    Text(action.label, color = fg, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 供需要「关闭」动作的调用方复用。 */
@Composable
fun closeAction(label: String, onDismiss: () -> Unit): FormAction =
    FormAction(label = label, style = FormActionStyle.Tonal) { _, _ -> onDismiss() }