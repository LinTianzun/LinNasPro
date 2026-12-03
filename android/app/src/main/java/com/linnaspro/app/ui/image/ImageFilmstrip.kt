package com.linnaspro.app.ui.image

import android.widget.ImageView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/** 缩略图尺寸 / 圆角 / 间距,查看器规格集中放这里,便于和 DESIGN 对齐。 */
private val ThumbSize = 56.dp
private val ThumbRadius = 10.dp
private val ThumbSpacing = 7.dp
private val StripEdgePadding = 14.dp

/**
 * 首尾各留 3 张不做居中:把首尾项推到屏幕正中需要负向滚动,
 * 而 LazyRow 无法滚到内容之前/之后,会露出空白,所以这些位置只保证可见。
 */
private const val CenteringEdgeGuard = 3

/**
 * 图片查看器底部胶片条(Compose 实现)。
 *
 * 与 pager 双向联动:翻页时本组件会把当前缩略图滚动到屏幕中间;
 * 选中有 2dp 主色描边 + 轻微放大,未选中降低不透明度,上下加淡内阴影。
 *
 * @param data 与 pager 一一对应的图片地址(http/file/content 字符串或本地 File)
 * @param selected 当前页下标
 * @param onPick 点击某张缩略图时回调,由 Activity 切页
 */
@Composable
fun ImageFilmstrip(
    data: List<Any>,
    selected: Int,
    onPick: (Int) -> Unit,
) {
    val c = LocalLinNasColors.current
    val listState = rememberLazyListState()
    // 首次挂载直接定位(避免打开查看器时胶片条从 0 一路滑过去),之后才用动画。
    var centeredOnce by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val viewportPx = with(density) { maxWidth.toPx() }
        val thumbPx = with(density) { ThumbSize.toPx() }

        LaunchedEffect(selected, data.size, viewportPx) {
            if (data.isEmpty() || viewportPx <= 0f) return@LaunchedEffect
            val index = selected.coerceIn(0, data.lastIndex)
            val canCenter = index >= CenteringEdgeGuard && index <= data.lastIndex - CenteringEdgeGuard
            if (!canCenter) {
                // 首尾几张不居中「直接可见即可」:已经完全露出就不动它,避免无谓的跳动。
                val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                val fullyVisible = info != null && info.offset >= 0 &&
                    info.offset + info.size <= viewportPx
                if (fullyVisible) {
                    centeredOnce = true
                    return@LaunchedEffect
                }
            }
            // animateScrollToItem 的 scrollOffset:负值把该缩略图左缘推到「视口中心 - 半个图宽」。
            val offset = if (canCenter) -((viewportPx / 2f) - thumbPx / 2f).toInt() else 0
            if (!centeredOnce) {
                listState.scrollToItem(index, offset)
                centeredOnce = true
            } else {
                listState.animateScrollToItem(index, offset)
            }
        }

        Column(Modifier.fillMaxWidth()) {
            StripInnerShadow(top = true)
            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxWidth().height(74.dp),
                contentPadding = PaddingValues(
                    start = StripEdgePadding,
                    end = StripEdgePadding,
                    top = 6.dp,
                    bottom = 6.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(ThumbSpacing),
            ) {
                itemsIndexed(data) { index, item ->
                    FilmstripThumb(
                        item = item,
                        index = index,
                        isSelected = index == selected,
                        primary = c.primary,
                        surface = c.surfaceHigh,
                        onPick = { onPick(index) },
                    )
                }
            }
            StripInnerShadow(top = false)
        }
    }
}

/** 胶片条上下的淡内阴影(2dp 渐变),与深灰渐变背景衔接,不抢图片注意力。 */
@Composable
private fun StripInnerShadow(top: Boolean) {
    val colors = if (top) {
        listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)
    } else {
        listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(Brush.verticalGradient(colors)),
    )
}

@Composable
private fun FilmstripThumb(
    item: Any,
    index: Int,
    isSelected: Boolean,
    primary: Color,
    surface: Color,
    onPick: () -> Unit,
) {
    // 缩略图没有可见文字,补「第 N 张图片」无障碍描述 + 选中态语义。
    val desc = stringResource(R.string.a11y_image_n, index + 1)
    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.06f else 1f,
        label = "filmstripScale",
    )
    val alpha by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0.75f,
        label = "filmstripAlpha",
    )
    Box(
        modifier = Modifier
            .size(ThumbSize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clip(RoundedCornerShape(ThumbRadius))
            .background(surface.copy(alpha = 0.55f))
            .then(
                if (isSelected) {
                    Modifier.border(2.dp, primary, RoundedCornerShape(ThumbRadius))
                } else {
                    Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(ThumbRadius))
                },
            )
            .selectable(selected = isSelected, onClick = onPick),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxWidth().height(52.dp).align(Alignment.Center),
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = desc
                }
            },
            update = { view ->
                view.clipToOutline = true
                view.contentDescription = desc
                view.load(item) { crossfade(true) }
            },
        )
    }
}
