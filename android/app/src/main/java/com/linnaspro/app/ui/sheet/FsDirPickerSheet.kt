package com.linnaspro.app.ui.sheet

import com.linnaspro.app.LinNasProApp

import com.linnaspro.app.ui.errtext.ErrorText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasType

/** 目录选择弹层里的一行。[pick] 为真表示点它等同于确认当前目录。 */
data class FsDirRow(
    val label: String,
    val path: String,
    val iconRes: Int? = null,
    val pick: Boolean = false,
)

/** 目录选择弹层底部的附加动作(例如「手动输入路径」「新建文件夹」)。 */
data class FsDirAction(
    val label: String,
    val style: FormActionStyle = FormActionStyle.Tonal,
    val onClick: (path: String, name: String) -> Unit,
)

/**
 * 目录选择弹层的状态:逐级浏览、可选「名称」输入、若干附加动作。
 * [load] 负责按路径取子项(返回的行里自己带上「上一级」和「就选这个目录」),弹层只做展示与导航。
 */
data class FsDirPickerState(
    val title: String,
    val subtitle: (path: String) -> String,
    val nameHint: String,
    val initialPath: String = "",
    val initialName: String = "",
    /** 路径变化且用户没手改过名称时,用它自动填名;返回空串表示保持原值。 */
    val autoName: (path: String) -> String = { "" },
    val load: suspend (path: String) -> List<FsDirRow>,
    val extraActions: List<FsDirAction> = emptyList(),
    val primaryLabel: String,
    val cancelLabel: String,
    /** 未选目录就点确认时的提示。 */
    val emptyPathHint: String? = null,
    val emptyText: String? = null,
    val onPrimary: (path: String, name: String) -> Unit,
)

@Composable
fun FsDirPickerSheet(state: FsDirPickerState, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            FsDirPickerPanel(state, onDismiss)
        }
    }
}

@Composable
fun FsDirPickerPanel(state: FsDirPickerState, onDismiss: () -> Unit) {
    val drag = rememberSheetDragState(onDismiss)
    val lin = LocalLinNasColors.current
    var path by rememberSaveable { mutableStateOf(state.initialPath) }
    var rows by remember { mutableStateOf<List<FsDirRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf(state.initialName) }
    var nameEdited by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(path) {
        loading = true
        error = null
        val loaded = try {
            state.load(path)
        } catch (e: Exception) {
            error = ErrorText.reason(LinNasProApp.instance ?: return@LaunchedEffect, e)
            emptyList()
        }
        rows = loaded
        loading = false
        if (!nameEdited) {
            val auto = state.autoName(path)
            if (auto.isNotBlank()) name = auto
        }
    }

    PanelColumn(drag = drag) {
        SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
        Text(state.title, color = lin.text, fontWeight = FontWeight.Bold, fontSize = LinNasType.SUBTITLE.sp)
        Text(state.subtitle(path), color = lin.textDim, fontSize = LinNasType.CAPTION.sp)

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            when {
                loading -> Text("…", color = lin.textDim, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.padding(8.dp))
                !error.isNullOrBlank() -> Text(
                    error!!,
                    color = lin.danger,
                    fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(8.dp),
                )
                rows.isEmpty() -> state.emptyText?.let {
                    Text(it, color = lin.textDim, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.padding(8.dp))
                }
                else -> rows.forEach { row ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                actionError = null
                                if (row.pick) {
                                    if (path.isBlank()) actionError = state.emptyPathHint
                                    else state.onPrimary(path, name)
                                } else {
                                    path = row.path
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        row.iconRes?.let {
                            Icon(painterResource(it), contentDescription = null, tint = lin.textDim, modifier = Modifier.size(18.dp))
                        }
                        Text(row.label, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                nameEdited = true
                actionError = null
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(state.nameHint, fontSize = LinNasType.BODY_SMALL.sp) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = lin.primary,
                unfocusedBorderColor = lin.outline,
                focusedTextColor = lin.text,
                unfocusedTextColor = lin.text,
                cursorColor = lin.primary,
                focusedPlaceholderColor = lin.textDim,
                unfocusedPlaceholderColor = lin.textDim,
            ),
        )

        actionError?.let { Text(it, color = lin.danger, fontSize = LinNasType.CAPTION.sp) }

        state.extraActions.forEach { action -> FsActionButton(action.label, action.style) { action.onClick(path, name) } }

        FsActionButton(state.primaryLabel, FormActionStyle.Primary) {
            actionError = null
            if (path.isBlank()) {
                actionError = state.emptyPathHint
            } else {
                state.onPrimary(path, name)
            }
        }
        FsActionButton(state.cancelLabel, FormActionStyle.Tonal) { onDismiss() }
    }
}

@Composable
private fun FsActionButton(label: String, style: FormActionStyle, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    val bg = when (style) {
        FormActionStyle.Primary -> lin.primary
        FormActionStyle.Danger -> lin.danger.copy(alpha = 0.14f)
        FormActionStyle.Tonal -> lin.surfaceHigh
    }
    val fg = when (style) {
        FormActionStyle.Primary -> lin.onPrimary
        FormActionStyle.Danger -> lin.danger
        FormActionStyle.Tonal -> lin.text
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable { onClick() }
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold)
    }
}
