package com.linnaspro.app.ui.common
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linCardShadow
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.compose.linCardTopHighlight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.clickable

/**
 * v6 二级页正文字段(Compose)。
 *
 * 与 `ui.home` / `ui.me` 保持同一视觉口径:16dp 页边距、8dp 卡间距、
 * 18dp 圆角、顶部内高光的轻量材质卡、12% 主色图标砖。
 */

/** 页边距 + 竖向滚动 + 卡间距的正文容器。 */
@Composable
fun SubColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** 分组小标题(卡外)。 */
@Composable
fun SubSection(text: String) {
    val c = LocalLinNasColors.current
    Text(
        text = text,
        fontSize = LinNasType.CAPTION.sp,
        fontWeight = FontWeight.SemiBold,
        color = c.textDim,
        modifier = Modifier.padding(start = 2.dp, top = 6.dp, bottom = 2.dp),
    )
}

/** 圆角材质卡容器。 */
@Composable
fun SubCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalLinNasColors.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .linCardShadow(shape)
            .clip(shape)
            // P2:卡片底色相对页面抬一档(见 linCardBackground),不再靠描边区分层次
            .background(linCardBackground())
            .border(1.dp, c.outline.copy(alpha = 0.55f), shape),
    ) {
        Box(linCardTopHighlight())
        // 统一卡片内边距:此前 SubCard 无内边距,图标/文字/进度条会贴着卡片两侧。
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
            content()
        }
    }
}

/** 图标行:12% 渐变图标砖 + 标题 + 副标题 + 右侧值。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SubRow(
    iconRes: Int,
    title: String,
    subtitle: String = "",
    trailing: String = "",
    tint: Color? = null,
    progress: Float? = null,
    card: Boolean = true,
    /** 标题旁的状态圆点(如设备在线/封禁);null = 不显示。 */
    dotColor: Color? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val c = LocalLinNasColors.current
    val accent = tint ?: c.primary
    if (card) SubCard { SubRowBody(iconRes, title, subtitle, trailing, accent, progress, dotColor, onClick, onLongClick) }
    else SubRowBody(iconRes, title, subtitle, trailing, accent, progress, dotColor, onClick, onLongClick)
}

/** 行主体:单独抽出来,便于在既有卡片内复用(避免卡中卡)。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubRowBody(
    iconRes: Int,
    title: String,
    subtitle: String,
    trailing: String,
    accent: Color,
    progress: Float?,
    dotColor: Color? = null,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    val c = LocalLinNasColors.current
    val view = LocalView.current
    val interaction = rememberPressSource()
    run {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // 触控目标 ≥48dp(审核要求);1.3× 字号下双行标题 + 副标题仍要保证行高不重叠。
                .heightIn(min = 48.dp)
                // 按压缩放前先按行内圆角裁剪,避免行四角的透明区一起缩放造成"椭圆"观感
                .clip(RoundedCornerShape(11.dp))
                // P2:可点击行给按压反馈(缩放+压暗),不可点击行不加,避免"点了没反应"的错觉
                .then(
                    if (onClick != null || onLongClick != null) {
                        Modifier.linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                    } else {
                        Modifier
                    },
                )
                .combinedClickable(
                    enabled = onClick != null || onLongClick != null,
                    interactionSource = interaction,
                    indication = null,
                    onClick = {
                        Haptics.tap(view)
                        onClick?.invoke()
                    },
                    onLongClick = {
                        Haptics.longPress(view)
                        onLongClick?.invoke()
                    },
                )
                .padding(horizontal = 0.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.10f)))),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(17.dp),
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (dotColor != null) {
                        Box(
                            Modifier
                                .padding(end = 5.dp)
                                .size(7.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(dotColor),
                        )
                    }
                    Text(
                        title,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, fontSize = LinNasType.CAPTION.sp, color = c.textDim, maxLines = 2)
                }
                if (progress != null) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(accent.copy(alpha = 0.16f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress.coerceIn(0f, 1f))
                                .height(4.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.85f), accent))),
                        )
                    }
                }
            }
            if (trailing.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Text(trailing, fontSize = LinNasType.CAPTION.sp, color = c.textDim, maxLines = 1)
            }
            // 右箭头只在可点击时显示:只读信息行若也带箭头,用户点了没反应会以为功能坏了。
            if (onClick != null || onLongClick != null) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = c.textDim.copy(alpha = 0.55f),
                    modifier = Modifier.padding(start = 6.dp).size(14.dp),
                )
            }
        }
    }
}

/** 空态卡。 */
@Composable
fun SubEmpty(title: String, hint: String = "", kind: EmptyKind = EmptyKind.Generic) {
    EmptyStateCard(kind = kind, title = title, hint = hint)
}

/** 加载态卡。 */
@Composable
fun SubLoading() {
    SubCard { SkeletonRows(rows = 3) }
}

/** 两列统计卡(值 + 标签)。 */
@Composable
fun SubStats(items: List<Pair<String, String>>) {
    val c = LocalLinNasColors.current
    if (items.isEmpty()) return
    SubCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
            items.forEachIndexed { index, (value, label) ->
                if (index > 0) {
                    Spacer(
                        Modifier
                            .width(1.dp)
                            .height(30.dp)
                            .background(c.outline.copy(alpha = 0.6f)),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(value, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.Bold, color = c.text)
                    Text(label, fontSize = LinNasType.CAPTION.sp, color = c.textDim)
                }
            }
        }
    }
}

/** 只读键值行:左标题 + 右值,可点。 */
@Composable
fun SubKV(label: String, value: String, onClick: (() -> Unit)? = null) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = LinNasType.BODY_SMALL.sp,
            color = colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontSize = LinNasType.BODY_SMALL.sp,
            color = colors.textDim,
            textAlign = TextAlign.End,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

/** 卡片内说明文字。 */
@Composable
fun SubNote(text: String) {
    Text(
        text = text,
        fontSize = LinNasType.CAPTION.sp,
        lineHeight = 17.sp,
        color = LocalLinNasColors.current.textDim,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

/** 卡片内整宽操作按钮。 */
@Composable
fun SubAction(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    val bg = if (primary) colors.primary.copy(alpha = 0.18f) else colors.surfaceHigh
    val fg = if (primary) colors.primary else colors.text
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) fg else fg.copy(alpha = 0.45f),
        )
    }
}

/** 开关行:左标题 + 说明,右侧开关。 */
@Composable
fun SubSwitch(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val c = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = LinNasType.BODY_SMALL.sp, color = c.text, maxLines = 1)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, fontSize = LinNasType.CAPTION.sp, color = c.textDim, maxLines = 2)
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = c.primary),
        )
    }
}

/** 容量条:标签 + 数值 + 线性占比,可点。 */
@Composable
fun SubMeter(
    label: String,
    value: String,
    progress: Float,
    danger: Boolean = false,
    hint: String = "",
    onClick: (() -> Unit)? = null,
) {
    val c = LocalLinNasColors.current
    val accent = if (danger) c.danger else c.primary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = LinNasType.BODY_SMALL.sp, color = c.text, maxLines = 1, modifier = Modifier.weight(1f))
            Text(value, fontSize = LinNasType.CAPTION.sp, color = if (danger) c.danger else c.textDim, maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(accent.copy(alpha = 0.16f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.85f), accent))),
            )
        }
        if (hint.isNotEmpty()) {
            Text(hint, fontSize = LinNasType.CAPTION.sp, color = c.textDim, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
