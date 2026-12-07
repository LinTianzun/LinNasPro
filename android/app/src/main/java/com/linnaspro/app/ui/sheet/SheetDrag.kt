package com.linnaspro.app.ui.sheet

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.linnaspro.app.compose.LocalLinNasColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 下拉关闭的判定距离:拖动超过这个距离再松手就收起弹层,否则弹回原位。 */
internal const val SheetDismissDragDp = 96

/**
 * 弹层下拉关闭的共享状态(B4 起的统一手势)。
 *
 * 各个弹层组件自己 `rememberSheetDragState(onDismiss)` 拿到一份,面板本体用 [sheetDrag] 跟着手指下移,
 * 手势只挂在 [SheetDragHandle] 那条拖柄上——这样列表 / 输入框 / 表格区的滚动不会被抢走。
 */
class SheetDragState internal constructor(private val onDismiss: () -> Unit) {
    internal val offsetY = Animatable(0f)
    internal fun dismiss() = onDismiss()
}

@Composable
fun rememberSheetDragState(onDismiss: () -> Unit): SheetDragState =
    remember(onDismiss) { SheetDragState(onDismiss) }

/** 让弹层面板跟着手指下移。 */
internal fun Modifier.sheetDrag(state: SheetDragState): Modifier =
    offset { IntOffset(0, state.offsetY.value.roundToInt()) }

/**
 * 可下拉关闭的拖柄:24dp 高的透明热区里画 4dp 圆条。
 * 手感对齐 Material 的 BottomSheetDialog(拖动跟随、松手回弹或关闭)。
 */
@Composable
internal fun SheetDragHandle(state: SheetDragState, modifier: Modifier = Modifier) {
    val lin = LocalLinNasColors.current
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { SheetDismissDragDp.dp.toPx() }
    Box(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .pointerInput(state) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (state.offsetY.value > threshold) {
                            state.dismiss()
                        } else {
                            scope.launch { state.offsetY.animateTo(0f) }
                        }
                    },
                    onDragCancel = { scope.launch { state.offsetY.animateTo(0f) } },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        scope.launch { state.offsetY.snapTo((state.offsetY.value + dy).coerceAtLeast(0f)) }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 36.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(lin.outline),
        )
    }
}
