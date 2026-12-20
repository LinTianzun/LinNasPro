package com.linnaspro.app.ui.space

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/** 原型图标按钮:34dp 圆形点击区 + 主题色描边反馈。 */
@Composable
internal fun SpaceIconButton(
    iconRes: Int,
    description: String,
    onClick: () -> Unit,
    tint: Color = LocalLinNasColors.current.textDim,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    buttonSize: Dp = 34.dp,
) {
    Box(
        modifier
            .size(buttonSize)
            .clip(RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = description,
            tint = if (enabled) tint else LocalLinNasColors.current.textDim.copy(alpha = 0.4f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 原型文字按钮:用于顶栏/工具条,限制宽度避免长文案挤爆。 */
@Composable
internal fun SpaceTextButton(
    text: String,
    onClick: () -> Unit,
    color: Color = LocalLinNasColors.current.primary,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Text(
        text,
        style = LinNasType.caption.copy(color = if (enabled) color else color.copy(alpha = 0.45f)),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(LinNasRadius.XS.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

/** 小徽标:未读、在线、状态等,颜色由调用方给。 */
@Composable
internal fun SpaceBadge(
    text: String,
    background: Color,
    foreground: Color = LocalLinNasColors.current.onPrimary,
) {
    Text(
        text,
        style = LinNasType.overline.copy(color = foreground),
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(background)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

/**
 * 原型底部面板:遮罩 + 顶部圆角 + 可滚动内容。
 * 通过 SheetHost 显示,仍属于 App 内弹层,不会新建 Activity。
 */
@Composable
internal fun SpaceBottomSheet(
    title: String,
    subtitle: String = "",
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val lin = LocalLinNasColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(LinNasAccents.scrim)
                    .clickable(onClick = onDismiss),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = LinNasRadius.SHEET.dp, topEnd = LinNasRadius.SHEET.dp))
                    .background(lin.surface),
            ) {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .size(36.dp, 4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(lin.outline)
                        .align(Alignment.CenterHorizontally),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = LinNasType.subtitle.copy(color = lin.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle.isNotBlank()) {
                            Text(subtitle, style = LinNasType.overline.copy(color = lin.textDim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    SpaceIconButton(R.drawable.ic_close, stringResource(R.string.action_close), onDismiss)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    content = content,
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

/** 面板里的一行动作:图标 + 文案 + 可选右侧说明。 */
@Composable
internal fun SpaceSheetAction(
    label: String,
    iconRes: Int,
    onClick: () -> Unit,
    trailing: String = "",
    destructive: Boolean = false,
) {
    val lin = LocalLinNasColors.current
    val fg = if (destructive) lin.danger else lin.text
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinNasRadius.SM.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, style = LinNasType.bodySmall.copy(color = fg), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (trailing.isNotBlank()) {
            Text(trailing, style = LinNasType.overline.copy(color = lin.textDim), maxLines = 1)
        }
    }
}

/** 面板里的分组卡:标题 + 右侧动作 + 内容。 */
@Composable
internal fun SpaceSheetSection(
    title: String,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinNasRadius.MD.dp))
            .background(lin.surfaceHigh)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = LinNasType.caption.copy(color = lin.textDim), modifier = Modifier.weight(1f))
            trailing?.invoke()
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}
