package com.linnaspro.app.ui.sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasSpace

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
    /**
     * 额外校验:返回非 null 的错误文案则**不关闭弹层**并显示该提示,返回 null 才算通过。
     * 空值校验之外的规则(太短 / 格式不对 / 名字已存在等)都走这里。
     */
    val validate: ((String) -> String?)? = null,
    val confirmLabel: String,
    val cancelLabel: String,
    /** 数字键盘(用不上就保持文本)。 */
    val numeric: Boolean = false,
    /** 密码输入:掩码显示 + 密码键盘(保险箱解锁等)。 */
    val password: Boolean = false,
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
    val drag = rememberSheetDragState(onDismiss)
    // 输入内容用 rememberSaveable:旋转屏幕 / 进程重建后不丢用户已经打好的字。
    var text by rememberSaveable(state) { mutableStateOf(state.initial) }
    var error by remember(state) { mutableStateOf<String?>(null) }

    // 确认:先过校验,再关闭弹层并回调(校验不过就留在原地,给出错误文案)。
    // 确认后自动关闭与 ConfirmSheet / ChoiceSheet / ListSheet 口径一致,调用方不必各自 dismiss。
    val confirm: () -> Unit = {
        val v = text.trim()
        if (v.isEmpty() && state.emptyError != null) {
            error = state.emptyError
        } else {
            val problem = state.validate?.invoke(v)
            if (problem != null) {
                error = problem
            } else {
                onDismiss()
                state.onConfirm(v)
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .sheetDrag(drag)
                    .padding(16.dp)
                    .background(lin.surface, RoundedCornerShape(24.dp))
                    .border(1.dp, lin.outline, RoundedCornerShape(24.dp))
                    .padding(horizontal = LinNasSpace.sheetHorizontal, vertical = LinNasSpace.sheetVertical),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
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
                        visualTransformation = if (state.password) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = when {
                                state.password -> KeyboardType.Password
                                state.numeric -> KeyboardType.Number
                                else -> KeyboardType.Text
                            },
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                confirm()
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
                        onClick = { confirm() },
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
    val drag = rememberSheetDragState(onDismiss)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .sheetDrag(drag)
                    .padding(16.dp)
                    .background(lin.surface, RoundedCornerShape(24.dp))
                    .border(1.dp, lin.outline, RoundedCornerShape(24.dp))
                    .padding(horizontal = LinNasSpace.sheetHorizontal, vertical = LinNasSpace.sheetVertical),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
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

/** 单选型弹层的选项:选中项右侧点亮一个小圆点,别无它物。 */
data class ChoiceOption(
    val label: String,
    val checked: Boolean,
    val onPick: () -> Unit,
)

/** 单选型弹层(类型 / 大小 / 时间筛选共用)。 */
data class ChoiceSheetState(
    val title: String,
    val options: List<ChoiceOption>,
    val closeLabel: String,
)

/**
 * 列表型弹层的一行:图标 + 标题 + 可选副标题 + 可选右值。
 *
 * `enabled = false` 表示**纯信息行**(只展示内容,没有动作)。这类行过去靠 `onClick = {}`
 * 表达,组件仍给整行挂了 `.clickable`,于是出现「按压有水波纹、点了什么也不发生」的
 * 死点击(Android UI 审核 P3-13)。现在由组件自己决定要不要挂点击:
 * - `enabled = true`(默认):行为旧一样,点击 → 触感 + 关闭弹层 + `onClick()`;
 * - `enabled = false`:不挂 `.clickable`、不响应点击,标题降为次级色以示不可操作。
 */
data class ListSheetRow(
    val title: String,
    val subtitle: String? = null,
    val value: String? = null,
    val iconRes: Int? = null,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

/** 列表型弹层的分组标题(收藏 / 最近 / 继续观看 这类多段列表用)。 */
data class ListSheetSection(val label: String)

/** 列表型弹层(收藏与最近 / 内容搜索结果 / 搜索历史共用)。 */
data class ListSheetState(
    val title: String,
    val subtitle: String? = null,
    val sections: List<ListSheetSection> = emptyList(),
    val rows: List<ListSheetRow>,
    val emptyText: String? = null,
    val closeLabel: String,
    val clearLabel: String? = null,
    val onClear: (() -> Unit)? = null,
)

/** 详情弹层的一行:左标签右值,`mono` 用于路径类等宽文本。 */
data class InfoRow(val label: String, val value: String, val mono: Boolean = false)

/** 详情弹层的分组。 */
data class InfoSection(val label: String, val rows: List<InfoRow>)

/** 详情弹层(文件 / 文件夹 / 媒体技术信息)。 */
data class InfoSheetState(
    val title: String,
    val subtitle: String? = null,
    val sections: List<InfoSection>,
    val closeLabel: String,
)

private val PanelShape = RoundedCornerShape(24.dp)

@Composable
internal fun PanelColumn(
    drag: SheetDragState? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (drag != null) Modifier.sheetDrag(drag) else Modifier)
            .padding(16.dp)
            .background(lin.surface, PanelShape)
            .border(1.dp, lin.outline, PanelShape)
            .padding(horizontal = LinNasSpace.sheetHorizontal, vertical = LinNasSpace.sheetVertical),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
internal fun PanelHandle() {
    val lin = LocalLinNasColors.current
    Box(
        Modifier
            .width(36.dp)
            .height(4.dp)
            .background(lin.outline, RoundedCornerShape(2.dp)),
    )
}

@Composable
fun ChoiceSheet(state: ChoiceSheetState, onDismiss: () -> Unit) {
    val lin = LocalLinNasColors.current
    val drag = rememberSheetDragState(onDismiss)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            PanelColumn(drag = drag) {
                SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
                Text(state.title, color = lin.text, fontWeight = FontWeight.Bold)
                state.options.forEach { option ->
                    val view = LocalView.current
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LinNasRadius.ROW.dp))
                            .background(if (option.checked) lin.surfaceHigh else Color.Transparent)
                            .clickable {
                                Haptics.tap(view)
                                onDismiss()
                                option.onPick()
                            }
                            .padding(horizontal = LinNasSpace.rowInner, vertical = LinNasSpace.rowInner),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            option.label,
                            color = if (option.checked) lin.primary else lin.text,
                            fontWeight = if (option.checked) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.weight(1f),
                        )
                        if (option.checked) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .background(lin.primary, RoundedCornerShape(4.dp)),
                            )
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(state.closeLabel, color = lin.textDim)
                }
            }
        }
    }
}

@Composable
fun InfoSheet(state: InfoSheetState, onDismiss: () -> Unit) {
    val lin = LocalLinNasColors.current
    val drag = rememberSheetDragState(onDismiss)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            PanelColumn(drag = drag) {
                SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
                Text(state.title, color = lin.text, fontWeight = FontWeight.Bold)
                if (!state.subtitle.isNullOrBlank()) {
                    Text(state.subtitle, color = lin.textDim)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.sections.forEach { section ->
                        Text(
                            section.label,
                            color = lin.textDim,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                        )
                        section.rows.forEach { row ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                Text(
                                    row.label,
                                    color = lin.textDim,
                                    modifier = Modifier.width(96.dp),
                                )
                                Text(
                                    row.value,
                                    color = lin.text,
                                    fontFamily = if (row.mono) FontFamily.Monospace else null,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(state.closeLabel, color = lin.primary)
                }
            }
        }
    }
}


/**
 * 列表型底部弹层。整块用 Compose 写,与 `ActionSheet` / `ChoiceSheet` 同一套面板壳。
 *
 * 原先是 `ScreenScaffold.Sheet`(View 层 BottomSheetDialog)手工 `row()` 拼的,
 * A-18 第六批一并换成 Compose:Compose 界面不再反向依赖 View 层弹层实现。
 */
@Composable
fun ListSheet(state: ListSheetState, onDismiss: () -> Unit) {
    val lin = LocalLinNasColors.current
    val drag = rememberSheetDragState(onDismiss)
    val view = LocalView.current
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            PanelColumn(drag = drag) {
                SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
                Text(state.title, color = lin.text, fontWeight = FontWeight.Bold)
                if (!state.subtitle.isNullOrBlank()) {
                    Text(state.subtitle, color = lin.textDim)
                }
                if (state.rows.isEmpty() && !state.emptyText.isNullOrBlank()) {
                    Text(
                        state.emptyText,
                        color = lin.textDim,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxListHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.sections.forEach { section ->
                        Text(
                            section.label,
                            color = lin.textDim,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                        )
                    }
                    state.rows.forEach { row ->
                        val rowShape = RoundedCornerShape(LinNasRadius.ROW.dp)
                        // 纯信息行(enabled = false)不挂 .clickable:否则会有按压水波纹却什么都不发生。
                        val clickModifier = if (row.enabled) {
                            Modifier.clickable {
                                Haptics.tap(view)
                                onDismiss()
                                row.onClick()
                            }
                        } else {
                            Modifier
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .then(clickModifier)
                                .padding(horizontal = LinNasSpace.rowInner, vertical = LinNasSpace.rowInner),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            row.iconRes?.let { res ->
                                Icon(
                                    painterResource(res),
                                    contentDescription = null,
                                    tint = lin.textDim,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(row.title, color = if (row.enabled) lin.text else lin.textDim)
                                row.subtitle?.let { Text(it, color = lin.textDim) }
                            }
                            row.value?.let {
                                Spacer(Modifier.width(8.dp))
                                Text(it, color = lin.textDim)
                            }
                        }
                    }
                }
                if (state.clearLabel != null && state.onClear != null) {
                    val clear = state.onClear
                    TextButton(
                        onClick = { onDismiss(); clear() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(state.clearLabel, color = lin.danger)
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(state.closeLabel, color = lin.textDim)
                }
            }
        }
    }
}
