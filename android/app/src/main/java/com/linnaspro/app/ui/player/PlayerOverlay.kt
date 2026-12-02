package com.linnaspro.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R

/**
 * 播放器 Compose 覆盖层(C1b)。
 *
 * 阶段1:先把**顶栏**(返回 / 标题 / 更多 / 退出全屏)从 `activity_player.xml`
 * 换成 Compose 实现,`#player_view` 与其余控制层仍是 XML(经 `AndroidView` 宿主),
 * 行为与原 `ImageButton` / `TextView` 1:1 —— 44dp 热区、10dp 内边距、白色着色、
 * `bg_player_top` 顶部渐变、标题单行**中间省略**。
 *
 * 控制器通过 [PlayerUiState] 驱动 Compose,不再直接 `findViewById(...).text = ...`;
 * 后续阶段(底栏 / 弹层 / 选集列表)按同一模式逐步接入。
 */

/** 播放器 UI 状态。阶段1 只有标题;后续阶段把控制层显隐、播放态、进度等收拢进来。 */
@Stable
class PlayerUiState {
    /** 顶栏标题(多集时带「序号/总数 · 」前缀)。 */
    var title by mutableStateOf("")
}

/**
 * 顶栏标题文案(与原 `updateTitleWithIndex` 1:1)。
 *
 * 播放列表多于 1 集时显示 `序号/总数 · 名称`,否则只显示名称。
 * 抽成纯函数以便单测,不再埋在控制器里。
 */
internal fun playerTitle(name: String, index: Int, total: Int): String =
    if (total > 1) "${index + 1}/$total · $name" else name

/**
 * 中间省略:保留首尾、中间用 `…` 代替,共保留 [kept] 个原字符(不含 `…`)。
 *
 * 对应 XML 的 `android:ellipsize="middle"` —— Compose 的 [androidx.compose.ui.text.style.TextOverflow]
 * 只支持尾部省略,所以按实测宽度二分出最长的中间省略串。
 */
internal fun middleEllipsis(text: String, kept: Int): String {
    if (kept >= text.length) return text
    if (kept < 1) return "…"
    val head = (kept + 1) / 2
    val tail = kept - head
    return if (tail <= 0) text.take(head) + "…" else text.take(head) + "…" + text.takeLast(tail)
}

/** 播放器顶栏:返回 / 标题 / 更多 / 退出全屏。 */
@Composable
fun PlayerTopBar(
    title: String,
    onBack: () -> Unit,
    onMore: () -> Unit,
    onExitFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)),
            )
            .padding(start = 6.dp, top = 6.dp, end = 6.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIconButton(R.drawable.ic_back, "返回", onBack)
        MiddleEllipsisText(
            text = title,
            color = Color.White,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp),
        )
        PlayerIconButton(R.drawable.ic_more, "更多", onMore)
        PlayerIconButton(R.drawable.ic_player_portrait, "退出全屏", onExitFullscreen)
    }
}

/** 单行、中间省略的标题(替代 `TextView` + `ellipsize="middle"`)。 */
@Composable
private fun MiddleEllipsisText(text: String, color: Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = remember(color) { TextStyle(color = color, fontSize = 15.sp) }
    BoxWithConstraints(modifier) {
        val maxWidth = constraints.maxWidth
        val shown = remember(text, maxWidth, measurer) {
            if (maxWidth == Constraints.Infinity || text.isEmpty()) {
                text
            } else {
                val full = measurer.measure(
                    text = AnnotatedString(text),
                    style = style,
                    maxLines = 1,
                    softWrap = false,
                    constraints = Constraints(maxWidth = maxWidth),
                )
                if (!full.didOverflowWidth) {
                    text
                } else {
                    // 二分:找放得下的最长「首…尾」串
                    var lo = 0
                    var hi = text.length - 1
                    while (lo < hi) {
                        val mid = (lo + hi + 1) / 2
                        val candidate = middleEllipsis(text, mid)
                        val fits = !measurer.measure(
                            text = AnnotatedString(candidate),
                            style = style,
                            maxLines = 1,
                            softWrap = false,
                            constraints = Constraints(maxWidth = maxWidth),
                        ).didOverflowWidth
                        if (fits) lo = mid else hi = mid - 1
                    }
                    middleEllipsis(text, lo)
                }
            }
        }
        Text(text = shown, color = color, fontSize = 15.sp, maxLines = 1, softWrap = false)
    }
}

/** 44dp 无边界水波纹图标按钮(对应原 `ImageButton` + `selectableItemBackgroundBorderless`)。 */
@Composable
private fun PlayerIconButton(iconRes: Int, contentDesc: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = false),
                onClickLabel = contentDesc,
                onClick = onClick,
            )
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDesc,
            tint = Color.White,
        )
    }
}
