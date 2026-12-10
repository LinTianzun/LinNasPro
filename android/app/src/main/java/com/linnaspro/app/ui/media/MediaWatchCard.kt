package com.linnaspro.app.ui.media
import com.linnaspro.app.compose.LinNasType

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/** 媒体页「继续观看」的一行数据（标题 / 进度·时长 / 虚拟路径）。 */
data class MediaWatchRow(val title: String, val meta: String, val vpath: String)

/**
 * 媒体页顶部「继续观看」卡(设计稿 v5 媒体画板:2 个 16:9 封面 + 标题 + 进度)。
 * 数据来自 /api/playback/recent,只保留视频条目;没有数据时不渲染(由适配器决定)。
 */
@Composable
fun MediaWatchCard(
    rows: List<MediaWatchRow>,
    onOpen: (MediaWatchRow) -> Unit,
    modifier: Modifier = Modifier,
    onRemove: ((MediaWatchRow) -> Unit)? = null,
) {
    val lin = LocalLinNasColors.current
    if (rows.isEmpty()) return
    Column(
        modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.verticalGradient(
                    listOf(lerp(lin.surface, lin.surfaceHigh, .9f), lin.surface),
                ),
            )
            .border(1.dp, lin.outline.copy(alpha = .55f), RoundedCornerShape(18.dp))
            .padding(13.dp),
    ) {
        Text(
            stringResource(R.string.media_continue_watch),
            color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Bold,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            rows.take(2).forEach { row ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { onOpen(row) },
                ) {
                    WatchCell(row, onOpen, onRemove)
                }
            }
        }
    }
}

/**
 * 单个继续观看卡:左滑(或右滑)露出红色「移除」,松手超过 56dp 即回调 onRemove。
 * 滑动只作用于卡片层,点击打开不受影响。
 */
@Composable
private fun WatchCell(
    row: MediaWatchRow,
    onOpen: (MediaWatchRow) -> Unit,
    onRemove: ((MediaWatchRow) -> Unit)?,
) {
    val lin = LocalLinNasColors.current
    var dragX by remember(row.vpath) { mutableFloatStateOf(0f) }
    val reveal by animateFloatAsState(
        targetValue = if (dragX == 0f) 0f else dragX,
        animationSpec = tween(durationMillis = 120),
        label = "watchReveal",
    )
    val threshold = 56.dp.value
    Box(Modifier.fillMaxSize()) {
        // 背景:两侧各留一块红色移除区,滑动时渐显
        if (onRemove != null && reveal != 0f) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer { alpha = (abs(reveal) / threshold).coerceIn(0f, 1f) }
                    .clip(RoundedCornerShape(14.dp))
                    .background(lin.danger.copy(alpha = .92f)),
                contentAlignment = if (reveal < 0) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(R.drawable.ic_trash_bin), null,
                        tint = Color.White, modifier = Modifier.size(16.dp),
                    )
                    Text(
                        stringResource(R.string.ui_remove), color = Color.White,
                        fontSize = LinNasType.CAPTION.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
        Column(
            Modifier.graphicsLayer { translationX = reveal }
                .pointerInput(onRemove, row.vpath) {
                    if (onRemove == null) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (abs(dragX) >= threshold) {
                                val removed = row
                                dragX = 0f
                                onRemove?.invoke(removed)
                            } else {
                                dragX = 0f
                            }
                        },
                        onDragCancel = { dragX = 0f },
                    ) { change, amount ->
                        change.consume()
                        dragX = (dragX + amount).coerceIn(-120f, 120f)
                    }
                },
        ) {
                    Box(
                        Modifier.fillMaxWidth().height(74.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        lerp(lin.primary, Color.Black, .55f),
                                        lerp(lin.primary, lin.surfaceHigh, .35f),
                                    ),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(30.dp).clip(RoundedCornerShape(999.dp))
                                .background(Color.Black.copy(alpha = .28f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_play), null,
                                tint = Color.White.copy(alpha = .92f), modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                    Text(
                        row.title, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        row.meta, color = lin.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
