package com.linnaspro.app.ui.space

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType.Companion.Unspecified
import com.linnaspro.app.R
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 对话空间根路由:默认三 Tab 会话首页,点会话进入原型风格聊天页。
 * 旧的输入框 [SpaceTextField] 仍供表单类弹层复用。
 */
@Composable
internal fun SpaceScreen(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Box(
        Modifier
            .fillMaxSize()
            .background(lin.ink)
            .imePadding(),
    ) {
        when (a.route) {
            SpaceScreenRoute.HOME -> SpaceHomeScreen(a)
            SpaceScreenRoute.CHAT -> SpaceChatScreen(a)
        }
    }
    if (a.filesOpen) {
        SpaceFilesSheet(a, onDismiss = { a.filesOpen = false })
    }
}

/** 共用输入框:surface 底 + outline 边,聚焦描边变主色;空值时叠 hint。 */
@Composable
internal fun SpaceTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    keyboardType: KeyboardType = Unspecified,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    imeAction: ImeAction = ImeAction.Default,
) {
    val lin = LocalLinNasColors.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(LinNasRadius.SM.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        maxLines = maxLines,
        textStyle = LinNasType.body.copy(color = lin.text),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction,
        ),
        keyboardActions = keyboardActions,
        cursorBrush = SolidColor(lin.primary),
        decorationBox = { inner ->
            Box(
                Modifier
                    .background(lin.surface, shape)
                    .border(1.dp, if (focused) lin.primary else lin.outline, shape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                inner()
                if (value.isEmpty()) {
                    Text(
                        hint,
                        style = LinNasType.body.copy(color = lin.textDim),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        modifier = modifier.onFocusChanged { focused = it.isFocused },
    )
}
