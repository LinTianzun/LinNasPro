package com.linnaspro.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 数字滚动：首次组合从 0 缓动到目标值，输入变化时再滚一次。
 * 只用于「读出来的数」——纯装饰的大数字反而会显得慢。
 */
@Composable
fun animatedFloat(target: Float, durationMs: Int = 720): Float {
    val safe = if (target.isFinite()) target else 0f
    val state = remember { Animatable(0f) }
    LaunchedEffect(safe) {
        state.animateTo(safe, tween(durationMs, easing = FastOutSlowInEasing))
    }
    return state.value
}

/** 骨架屏微光：一段高光从左往右扫过（比转圈更能表达「内容正在长出来」）。 */
@Composable
fun Modifier.linShimmer(shape: Shape = RoundedCornerShape(8.dp)): Modifier {
    val base = LocalLinNasColors.current.surfaceHigh
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = -320f,
        targetValue = 980f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerX",
    )
    return this.clip(shape).background(
        Brush.linearGradient(
            colors = listOf(
                base.copy(alpha = .30f),
                base.copy(alpha = .85f),
                base.copy(alpha = .30f),
            ),
            start = Offset(x, 0f),
            end = Offset(x + 320f, 240f),
        ),
    )
}

/** 单块骨架。 */
@Composable
fun ShimmerBlock(width: Dp? = null, height: Dp = 12.dp, shape: Shape = RoundedCornerShape(6.dp)) {
    val base = Modifier.height(height).linShimmer(shape)
    Box(if (width == null) base.fillMaxWidth() else base.width(width))
}

/** 三行「缩略图 + 两行文字」骨架，列表类页面加载态统一用它。 */
@Composable
fun SkeletonRows(rows: Int = 3, thumb: Boolean = true) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        repeat(rows) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (thumb) {
                    Box(Modifier.size(38.dp).linShimmer(RoundedCornerShape(11.dp)))
                    Spacer8()
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    ShimmerBlock(width = 150.dp, height = 12.dp)
                    ShimmerBlock(width = 96.dp, height = 10.dp)
                }
            }
        }
    }
}

@Composable
private fun Spacer8() {
    Box(Modifier.width(12.dp))
}
