package com.linnaspro.app.ui.doc

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.a11y.asButton
import com.linnaspro.app.ui.sheet.SheetDragHandle
import com.linnaspro.app.ui.sheet.SheetDragState
import com.linnaspro.app.ui.sheet.rememberSheetDragState
import com.linnaspro.app.ui.sheet.sheetDrag

/** 入口卡 / 书架 / 书架抽屉用色:完全跟随项目十套主题(深色与浅色主题都取自 LocalLinNasColors)。 */
@Immutable
data class NovelColors(
    val bg: Color,
    val card: Color,
    val alt: Color,
    val outline: Color,
    val text: Color,
    val dim: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val chipBg: Color,
)

@Composable
fun novelColors(): NovelColors = novelColorsFor(LocalLinNasColors.current)

/** 纯函数版入口卡 / 书架配色(便于 JVM 对比度单测,不依赖组合)。 */
fun novelColorsFor(lin: com.linnaspro.app.compose.LinNasColors): NovelColors =
    NovelColors(
        bg = lin.ink,
        card = lin.surface,
        alt = lin.surfaceHigh,
        outline = lin.outline,
        text = lin.text,
        dim = lin.textDim,
        accent = lin.primary,
        accentSoft = lerp(lin.surface, lin.primary, if (lin.isDark) 0.16f else 0.10f),
        onAccent = lin.onPrimary,
        chipBg = lin.surfaceHigh,
    )

/** 阅读器四套主题色(只在打开书籍后的阅读界面与阅读器抽屉内使用)。 */
@Immutable
data class NovelReaderColors(
    val bg: Color,
    val surface: Color,
    val text: Color,
    val sub: Color,
    val border: Color,
    val accent: Color,
    val soft: Color,
    val hit: Color,
    val hitCurrent: Color,
    val tts: Color,
    val onAccent: Color,
)

@Composable
fun readerColors(theme: NovelThemePref): NovelReaderColors {
    val onAccent = colorResource(R.color.novel_on_cover)
    return when (theme) {
        NovelThemePref.Paper -> NovelReaderColors(
            colorResource(R.color.novel_paper_bg), colorResource(R.color.novel_paper_surface),
            colorResource(R.color.novel_paper_text), colorResource(R.color.novel_paper_sub),
            colorResource(R.color.novel_paper_border), colorResource(R.color.novel_paper_accent),
            colorResource(R.color.novel_paper_soft), colorResource(R.color.novel_paper_hit),
            colorResource(R.color.novel_paper_hit_current), colorResource(R.color.novel_paper_tts), onAccent,
        )
        NovelThemePref.Sepia -> NovelReaderColors(
            colorResource(R.color.novel_sepia_bg), colorResource(R.color.novel_sepia_surface),
            colorResource(R.color.novel_sepia_text), colorResource(R.color.novel_sepia_sub),
            colorResource(R.color.novel_sepia_border), colorResource(R.color.novel_sepia_accent),
            colorResource(R.color.novel_sepia_soft), colorResource(R.color.novel_sepia_hit),
            colorResource(R.color.novel_sepia_hit_current), colorResource(R.color.novel_sepia_tts), onAccent,
        )
        NovelThemePref.Green -> NovelReaderColors(
            colorResource(R.color.novel_green_bg), colorResource(R.color.novel_green_surface),
            colorResource(R.color.novel_green_text), colorResource(R.color.novel_green_sub),
            colorResource(R.color.novel_green_border), colorResource(R.color.novel_green_accent),
            colorResource(R.color.novel_green_soft), colorResource(R.color.novel_green_hit),
            colorResource(R.color.novel_green_hit_current), colorResource(R.color.novel_green_tts), onAccent,
        )
        NovelThemePref.Night -> NovelReaderColors(
            colorResource(R.color.novel_night_bg), colorResource(R.color.novel_night_surface),
            colorResource(R.color.novel_night_text), colorResource(R.color.novel_night_sub),
            colorResource(R.color.novel_night_border), colorResource(R.color.novel_night_accent),
            colorResource(R.color.novel_night_soft), colorResource(R.color.novel_night_hit),
            colorResource(R.color.novel_night_hit_current), colorResource(R.color.novel_night_tts), onAccent,
        )
    }
}

/** 把阅读器主题色映射成抽屉 chrome 用的 [NovelColors](底部抽屉与阅读主题同色系)。 */
fun readerSheetColors(rc: NovelReaderColors): NovelColors = NovelColors(
    bg = rc.bg,
    card = rc.surface,
    alt = rc.soft,
    outline = rc.border,
    text = rc.text,
    dim = rc.sub,
    accent = rc.accent,
    accentSoft = rc.soft,
    onAccent = rc.onAccent,
    chipBg = rc.soft,
)

/** 六组封面渐变,按 vpath 哈希稳定取色。 */
@Composable
fun coverPair(seed: Int): Pair<Color, Color> {
    return when (((seed % 6) + 6) % 6) {
        0 -> colorResource(R.color.novel_cover_0a) to colorResource(R.color.novel_cover_0b)
        1 -> colorResource(R.color.novel_cover_1a) to colorResource(R.color.novel_cover_1b)
        2 -> colorResource(R.color.novel_cover_2a) to colorResource(R.color.novel_cover_2b)
        3 -> colorResource(R.color.novel_cover_3a) to colorResource(R.color.novel_cover_3b)
        4 -> colorResource(R.color.novel_cover_4a) to colorResource(R.color.novel_cover_4b)
        else -> colorResource(R.color.novel_cover_5a) to colorResource(R.color.novel_cover_5b)
    }
}

/** 渐变书籍封面:书名 + 格式小标签 + 左侧浅色高光,替代不存在的真实封面。 */
@Composable
fun NovelCover(
    title: String,
    format: String,
    seed: Int,
    modifier: Modifier = Modifier,
    radius: Dp = 12.dp,
    compact: Boolean = false,
) {
    val (a, b) = coverPair(seed)
    val onCover = colorResource(R.color.novel_on_cover)
    val shape = RoundedCornerShape(radius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(a, b))),
    ) {
        // 右侧半透明光斑,让纯渐变封面有层次
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = 18.dp, y = (-10).dp)
                .size(if (compact) 44.dp else 80.dp)
                .clip(CircleShape)
                .background(onCover.copy(alpha = 0.14f)),
        )
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 5.dp, top = 8.dp, bottom = 8.dp)
                .width(3.dp)
                .fillMaxHeight(0.62f)
                .clip(RoundedCornerShape(2.dp))
                .background(onCover.copy(alpha = 0.42f)),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (compact) 7.dp else 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = format.ifBlank { stringResource(R.string.novel_cover_tag) }.uppercase(),
                color = onCover.copy(alpha = 0.86f),
                fontSize = LinNasType.OVERLINE.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(onCover.copy(alpha = 0.18f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
            Text(
                text = title,
                color = onCover,
                fontSize = if (compact) LinNasType.CAPTION.sp else LinNasType.BODY_SMALL.sp,
                lineHeight = LinNasType.BODY_SMALL.sp * (if (compact) 1.2f else 1.38f),
                fontWeight = FontWeight.Bold,
                maxLines = if (compact) 3 else 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 仅保留私有占位,防止误用裸 sp。 */

@Composable
fun NovelCircleButton(
    iconRes: Int,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    container: Color,
    tint: Color,
    borderColor: Color? = null,
    iconSize: Dp = 19.dp,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    Box(
        modifier = modifier
            .size(size)
            .linPressScale(interaction, pressedScale = 0.9f)
            .clip(CircleShape)
            .background(container)
            .then(
                if (borderColor != null) Modifier.border(1.dp, borderColor, CircleShape) else Modifier,
            )
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            }
            .asButton(contentDescription),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** 胶囊筛选 / 分段按钮。 */
@Composable
fun NovelChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    colors: NovelColors,
    modifier: Modifier = Modifier,
    leadingIcon: Int? = null,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .linPressScale(interaction, pressedScale = 0.95f)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.chipBg)
            .then(if (selected) Modifier.border(1.dp, colors.accent, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                painter = painterResource(leadingIcon),
                contentDescription = null,
                tint = if (selected) colors.accent else colors.dim,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = text,
            color = if (selected) colors.accent else colors.dim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** 统一底部抽屉:圆角顶 30dp + 共享下拉拖柄 + 标题 + 圆形关闭按钮。 */
@Composable
fun NovelDrawer(
    title: String,
    onDismiss: () -> Unit,
    colors: NovelColors,
    backgroundColor: Color = colors.card,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val drag = rememberSheetDragState(onDismiss)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colorResource(R.color.scrim))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
            NovelDrawerPanel(
                title = title,
                onDismiss = onDismiss,
                colors = colors,
                backgroundColor = backgroundColor,
                trailing = trailing,
                drag = drag,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = NovelLogic.NOVEL_DRAWER_MAX_WIDTH_DP.dp),
                content = content,
            )
        }
    }
}

/**
 * 抽屉面板本体(不含 Dialog 壳):供 [NovelDrawer] 与截图 / 预览复用,
 * 宽屏(平板 / 折叠屏展开态)由外层 [modifier] 约束最大宽度并居中。
 */
@Composable
fun NovelDrawerPanel(
    title: String,
    onDismiss: () -> Unit,
    colors: NovelColors,
    backgroundColor: Color = colors.card,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    drag: SheetDragState = rememberSheetDragState(onDismiss),
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp
    val shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
    Column(
        modifier
            .fillMaxWidth()
            .sheetDrag(drag)
            .clip(shape)
            .background(backgroundColor)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 14.dp),
    ) {
        SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke(this)
            NovelCircleButton(
                iconRes = R.drawable.ic_close,
                contentDescription = stringResource(R.string.novel_drawer_close),
                onClick = onDismiss,
                size = 36.dp,
                container = colors.alt,
                tint = colors.dim,
                iconSize = 16.dp,
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightInMax(maxHeight),
            content = content,
        )
    }
}

@Composable
private fun Modifier.heightInMax(max: Dp): Modifier =
    this.then(Modifier.fillMaxWidth().heightIn(max = max))

/** 设置小标题。 */
@Composable
fun NovelFieldLabel(text: String, colors: NovelColors, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = colors.dim,
        fontSize = LinNasType.CAPTION.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier,
    )
}

/** 媒体「文档」页顶部的小说阅读空间入口卡。 */
@Composable
fun NovelEntryCard(
    bookCount: Int,
    booklistCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = novelColors()
    val interaction = rememberPressSource()
    val view = LocalView.current
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .linPressScale(interaction, pressedScale = 0.985f)
            .clip(shape)
            .background(Brush.linearGradient(listOf(colors.card, colors.accentSoft)))
            .border(1.dp, colors.accent.copy(alpha = 0.28f), shape)
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            }
            .asButton()
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(colors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_doc),
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.novel_entry_title),
                    color = colors.text,
                    fontSize = LinNasType.BODY.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.novel_entry_badge),
                    color = colors.accent,
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.accentSoft)
                        .border(1.dp, colors.accent.copy(alpha = 0.30f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            Text(
                text = stringResource(R.string.novel_entry_subtitle, bookCount, booklistCount),
                color = colors.dim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(colors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 轻量进度轨道。 */
@Composable
fun NovelProgressTrack(
    progress: Float,
    color: Color,
    track: Color,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
) {
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(track),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .clip(RoundedCornerShape(50))
                .background(color),
        )
    }
}

/** 带安全区顶部的页面容器(书架页统一用)。 */
@Composable
fun NovelPageScaffold(
    colors: NovelColors,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
        content = content,
    )
}