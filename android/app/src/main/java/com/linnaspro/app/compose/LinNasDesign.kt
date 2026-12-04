package com.linnaspro.app.compose

import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * LinNasPro 设计系统的排版/形状/间距三件套。
 *
 * 目的:此前页面各自写 `fontSize = 11.5.sp`、`RoundedCornerShape(13.dp)`、`padding(horizontal = 14.dp)`,
 * 全仓出现过 17 种字号、13 种圆角、8 种水平内边距,层级节奏对不齐 —— 这是「看着还行但不像成品」的主因。
 * 这里把三件事收敛成固定档位,后续新页面只许从 [LinNasType]/[LinNasRadius]/[LinNasSpace] 取值。
 *
 * 字号阶梯(8 级,配死行高 1.25~1.4):
 *  11 overline(角标/标签) · 12 caption(辅助) · 13 bodySmall(次要正文)
 *  15 body(正文) · 17 subtitle(小节标题) · 20 title(页面标题)
 *  24 headline(大标题) · 32 display(首页数字/空态)
 */
object LinNasType {
    const val DISPLAY = 32
    const val HEADLINE = 24
    const val TITLE = 20
    const val SUBTITLE = 17
    const val BODY = 15
    const val BODY_SMALL = 13
    const val CAPTION = 12
    const val OVERLINE = 11

    val display: TextStyle get() = TextStyle(fontSize = DISPLAY.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
    val headline: TextStyle get() = TextStyle(fontSize = HEADLINE.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
    val title: TextStyle get() = TextStyle(fontSize = TITLE.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
    val subtitle: TextStyle get() = TextStyle(fontSize = SUBTITLE.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val body: TextStyle get() = TextStyle(fontSize = BODY.sp, lineHeight = 21.sp)
    val bodySmall: TextStyle get() = TextStyle(fontSize = BODY_SMALL.sp, lineHeight = 18.sp)
    val caption: TextStyle get() = TextStyle(fontSize = CAPTION.sp, lineHeight = 16.sp)
    val overline: TextStyle get() = TextStyle(fontSize = OVERLINE.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)

    /** 喂给 MaterialTheme 的排版表:只覆盖项目真正用到的档位,其余保留 M3 默认。 */
    val material: Typography
        get() = Typography(
            displayLarge = display,
            displayMedium = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
            headlineLarge = headline,
            headlineMedium = title,
            headlineSmall = subtitle,
            titleLarge = title,
            titleMedium = TextStyle(fontSize = SUBTITLE.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
            titleSmall = TextStyle(fontSize = BODY.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
            bodyLarge = body,
            bodyMedium = bodySmall,
            bodySmall = caption,
            labelLarge = TextStyle(fontSize = BODY_SMALL.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
            labelMedium = TextStyle(fontSize = CAPTION.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
            labelSmall = overline,
        )
}

/**
 * 圆角档位:xs 只给小进度条/缩略图叠层,sm 列表行/输入框,md 小卡,lg 大卡/hero,pill 胶囊。
 * 原来 2/3/4/8/10/12/13/14/16/18/20 混用,统一到这 5 档。
 */
object LinNasRadius {
    const val XS = 4
    const val SM = 10
    const val MD = 14
    const val LG = 18
}

/**
 * 间距档位:页面左右 16、卡片内 16、行内 12、紧凑 8、微 4。
 * [pageHorizontal] 给整页 Column 用;[cardInner] 给卡片内容用;[rowInner] 给列表行用。
 */
object LinNasSpace {
    const val NONE = 0
    const val XS = 4
    const val SM = 8
    const val MD = 12
    const val LG = 16
    const val XL = 24
    const val XXL = 32

    val pageHorizontal = LG.dp
    val cardInner = LG.dp
    val rowInner = MD.dp
    val itemGap = SM.dp
    val sectionGap = MD.dp
}

/**
 * 高度档位:卡片"浮起"靠投影层次,不是靠描边。
 * 深色主题下纯黑投影不明显,所以配一层顶部 1dp 高光(见 [linCardTopHighlight])。
 */
object LinNasElevation {
    const val CARD_DARK_DP = 14
    const val CARD_LIGHT_DP = 6
    const val HERO_DARK_DP = 22
    const val HERO_LIGHT_DP = 12
}

/** 卡片投影:深色用更重的黑色双层投影,浅色用轻投影;必须画在 clip 之前。 */
@Composable
fun Modifier.linCardShadow(shape: Shape): Modifier {
    val dark = LocalLinNasColors.current.isDark
    return shadow(
        elevation = (if (dark) LinNasElevation.CARD_DARK_DP else LinNasElevation.CARD_LIGHT_DP).dp,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = if (dark) 0.55f else 0.12f),
        spotColor = Color.Black.copy(alpha = if (dark) 0.38f else 0.10f),
    )
}

/** 卡片顶部 1dp 高光:深色下模拟环境光,浅色下给白卡一点"纸感"边。 */
@Composable
fun linCardTopHighlight(): Modifier {
    val dark = LocalLinNasColors.current.isDark
    return Modifier
        .fillMaxWidth()
        .height(1.dp)
        .background(
            Brush.horizontalGradient(
                listOf(
                    Color.Transparent,
                    Color.White.copy(alpha = if (dark) 0.10f else 0.85f),
                    Color.Transparent,
                ),
            ),
        )
}

/** 统一的形状表,交给 MaterialTheme。 */
val LinNasShapes: Shapes
    get() = Shapes(
        extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(LinNasRadius.XS.dp),
        small = androidx.compose.foundation.shape.RoundedCornerShape(LinNasRadius.SM.dp),
        medium = androidx.compose.foundation.shape.RoundedCornerShape(LinNasRadius.MD.dp),
        large = androidx.compose.foundation.shape.RoundedCornerShape(LinNasRadius.LG.dp),
        extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
    )
