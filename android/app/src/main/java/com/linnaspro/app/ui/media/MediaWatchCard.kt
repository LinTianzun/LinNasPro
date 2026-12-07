package com.linnaspro.app.ui.media
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    }
}
