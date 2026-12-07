package com.linnaspro.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasType

/** 空态插画主题：按页面语义给不同图形，避免所有空态长一个样。 */
enum class EmptyKind { Files, Media, Search, Transfers, Trash, Generic }

/**
 * 空态插画：两块半透明色块 + 一条主色线稿，纯 Canvas 绘制（无需图片资源，
 * 深浅主题自动跟随主色与描边色）。
 */
@Composable
fun EmptyIllustration(kind: EmptyKind, modifier: Modifier = Modifier) {
    val c = LocalLinNasColors.current
    val accent = c.primary
    val faint = c.outline.copy(alpha = .45f)
    Canvas(modifier.size(width = 104.dp, height = 76.dp)) {
        val w = size.width
        val h = size.height
        // 背景色块：后块倾斜一点，做出「一叠」的层次
        drawRoundRect(
            color = faint.copy(alpha = .28f),
            topLeft = Offset(w * .12f, h * .10f),
            size = Size(w * .72f, h * .74f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f, 12f),
        )
        drawRoundRect(
            color = accent.copy(alpha = .10f),
            topLeft = Offset(w * .05f, h * .20f),
            size = Size(w * .74f, h * .70f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(14f, 14f),
        )
        val stroke = Stroke(width = 3.2f)
        when (kind) {
            EmptyKind.Files -> {
                repeat(3) { i ->
                    val y = h * (.30f + i * .16f)
                    drawLine(accent.copy(alpha = .85f - i * .18f), Offset(w * .20f, y), Offset(w * (.58f - i * .06f), y), strokeWidth = 3.2f)
                }
            }
            EmptyKind.Media -> {
                drawRoundRect(
                    color = accent.copy(alpha = .85f),
                    topLeft = Offset(w * .18f, h * .28f),
                    size = Size(w * .42f, h * .40f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                    style = stroke,
                )
                drawCircle(accent.copy(alpha = .85f), radius = 5.5f, center = Offset(w * .28f, h * .38f))
                val p = Path().apply {
                    moveTo(w * .20f, h * .64f); lineTo(w * .34f, h * .47f); lineTo(w * .46f, h * .64f); close()
                }
                drawPath(p, accent.copy(alpha = .85f))
            }
            EmptyKind.Search -> {
                drawCircle(accent.copy(alpha = .85f), radius = w * .15f, center = Offset(w * .30f, h * .40f), style = stroke)
                drawLine(accent.copy(alpha = .85f), Offset(w * .41f, h * .53f), Offset(w * .53f, h * .68f), strokeWidth = 3.6f)
            }
            EmptyKind.Transfers -> {
                drawLine(accent.copy(alpha = .85f), Offset(w * .22f, h * .40f), Offset(w * .52f, h * .40f), strokeWidth = 3.4f)
                drawLine(accent.copy(alpha = .85f), Offset(w * .46f, h * .32f), Offset(w * .54f, h * .40f), strokeWidth = 3.4f)
                drawLine(accent.copy(alpha = .85f), Offset(w * .52f, h * .60f), Offset(w * .22f, h * .60f), strokeWidth = 3.4f)
                drawLine(accent.copy(alpha = .85f), Offset(w * .28f, h * .52f), Offset(w * .20f, h * .60f), strokeWidth = 3.4f)
            }
            EmptyKind.Trash -> {
                // 回收站:桶身 + 桶盖提手 + 两条竖纹
                drawRoundRect(
                    color = accent.copy(alpha = .85f),
                    topLeft = Offset(w * .24f, h * .26f),
                    size = Size(w * .34f, h * .46f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f),
                    style = stroke,
                )
                drawLine(accent.copy(alpha = .85f), Offset(w * .17f, h * .24f), Offset(w * .65f, h * .24f), strokeWidth = 3.4f)
                drawLine(accent.copy(alpha = .85f), Offset(w * .36f, h * .17f), Offset(w * .46f, h * .17f), strokeWidth = 3.4f)
                drawLine(accent.copy(alpha = .55f), Offset(w * .34f, h * .36f), Offset(w * .34f, h * .62f), strokeWidth = 2.4f)
                drawLine(accent.copy(alpha = .55f), Offset(w * .48f, h * .36f), Offset(w * .48f, h * .62f), strokeWidth = 2.4f)
            }
            EmptyKind.Generic -> {
                drawCircle(accent.copy(alpha = .80f), radius = w * .13f, center = Offset(w * .34f, h * .46f), style = stroke)
                drawCircle(accent.copy(alpha = .45f), radius = 3.5f, center = Offset(w * .56f, h * .34f))
            }
        }
    }
}

/** 空态主体:插画 + 标题 + 说明 + 可选主行动。页面空态与卡片空态共用这一份排版,只换插画与文案。 */
@Composable
private fun EmptyStateBody(
    kind: EmptyKind,
    title: String,
    hint: String = "",
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    titleSize: TextUnit = 13.sp,
) {
    val c = LocalLinNasColors.current
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EmptyIllustration(kind)
        Text(
            title,
            fontSize = titleSize,
            fontWeight = FontWeight.Medium,
            color = c.text,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (hint.isNotEmpty()) {
            Text(hint, fontSize = LinNasType.CAPTION.sp, color = c.textDim, textAlign = TextAlign.Center)
        }
        if (actionLabel != null && onAction != null) {
            // 背景画在 Box 上并给最小高度:画在 Text 上时文字高度依赖字体度量,某些渲染路径下会被压扁。
            Box(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .heightIn(min = 34.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(c.primary)
                    .clickable { onAction() }
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(actionLabel, fontSize = LinNasType.CAPTION.sp, fontWeight = FontWeight.SemiBold, color = c.onPrimary, maxLines = 1)
            }
        }
    }
}

/**
 * 页面级空态(不带卡片底):铺在列表或整页中间用。
 * 四套旧空态(文件/媒体/回收站/通用)统一走这里,避免同一份「插画+标题+提示」排版各写一遍。
 */
@Composable
fun EmptyStateView(
    kind: EmptyKind,
    title: String,
    hint: String = "",
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    verticalPadding: Dp = 0.dp,
    centerVertically: Boolean = false,
) {
    Column(
        modifier = if (centerVertically) {
            modifier.fillMaxSize().padding(24.dp)
        } else {
            modifier.padding(horizontal = 24.dp, vertical = verticalPadding)
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (centerVertically) Arrangement.Center else Arrangement.Top,
    ) {
        EmptyStateBody(kind, title, hint, actionLabel, onAction, titleSize = 15.sp)
    }
}

/** 带插画、标题、说明与可选主行动的卡片式空态。 */
@Composable
fun EmptyStateCard(
    kind: EmptyKind,
    title: String,
    hint: String = "",
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    SubCard {
        Box(Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
            EmptyStateBody(kind, title, hint, actionLabel, onAction)
        }
    }
}

/** 空态色块（供页面内联小空态复用）。 */
@Composable
fun EmptyDot(color: Color, size: Int = 8) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(999.dp)).background(color))
}
