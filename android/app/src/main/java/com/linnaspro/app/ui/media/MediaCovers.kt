package com.linnaspro.app.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FileKinds
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 音乐卡封面:按路径哈希稳定取强调色(蓝/绿/琥珀/紫/青),渐变底 + 黑胶唱片 +
 * 音符 + 声波竖线 + 左下格式徽标,不再用一张通用音符占位图。
 */
@Composable
internal fun MusicCover(name: String, vpath: String, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    val accents = listOf(LinNasAccents.blue, LinNasAccents.green, LinNasAccents.amber, LinNasAccents.lilac, LinNasAccents.teal)
    var hash = 0
    for (ch in vpath) hash = (hash * 31 + ch.code) and 0x7fffffff
    val base = accents[hash % accents.size]
    val second = accents[(hash / 7 + 2) % accents.size]
    Box(
        modifier = modifier
            .background(Brush.linearGradient(listOf(base, second), start = androidx.compose.ui.geometry.Offset.Zero, end = androidx.compose.ui.geometry.Offset(1000f, 1000f))),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.58f)
                .aspectRatio(1f)
                .clip(CircleShape)
                .background(colors.ink.copy(alpha = 0.42f))
                .border(1.dp, colors.onPrimary.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.42f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(colors.onPrimary.copy(alpha = 0.9f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_music), null, tint = colors.ink, modifier = Modifier.size(14.dp))
            }
        }
        // 声波竖线(左下)
        Row(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 7.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            val bars = listOf(0.35f, 0.6f, 0.85f, 0.5f, 0.7f, 0.4f, 0.9f)
            bars.forEach { b ->
                Box(
                    Modifier
                        .size(width = 2.dp, height = (22 * b).dp)
                        .background(colors.onPrimary.copy(alpha = 0.75f)),
                )
            }
        }
        Text(
            text = FileKinds.extOf(name).uppercase().ifEmpty { "AUDIO" },
            color = colors.onPrimary,
            fontSize = LinNasType.OVERLINE.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.ink.copy(alpha = 0.32f))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** 文档卡封面:纸张缩略图 + 标题 + 横线 + 右上格式徽标(对齐 Web 端 doc-sheet)。 */
@Composable
internal fun DocCover(name: String, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    val badge = FileKinds.extOf(name).uppercase().ifEmpty { "DOC" }
    Box(
        modifier = modifier.background(colors.surfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.62f)
                .fillMaxSize(0.84f)
                .padding(top = 6.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(colors.surface)
                .border(1.dp, colors.outline.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                .padding(horizontal = 5.dp, vertical = 5.dp),
        ) {
            Text(
                text = badge,
                color = colors.primary,
                fontSize = LinNasType.OVERLINE.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.align(Alignment.End),
            )
            Text(
                text = name.substringBeforeLast('.'),
                color = colors.text,
                fontSize = LinNasType.OVERLINE.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp, bottom = 4.dp),
            )
            listOf(0.92f, 0.75f, 0.88f, 0.6f).forEach { w ->
                Box(
                    Modifier
                        .padding(bottom = 3.dp)
                        .fillMaxWidth(w)
                        .height(2.dp)
                        .background(colors.outline.copy(alpha = 0.35f)),
                )
            }
        }
    }
}

/** 文件行/网格的统一封面分派:音频 → 音乐封面,文档 → 纸张封面,其余走缩略图。 */
@Composable
internal fun MediaCover(entry: com.linnaspro.app.Entry, thumbUrlOf: (String) -> String, modifier: Modifier = Modifier) {
    val ext = FileKinds.extOf(entry.name)
    val vpath = entry.vpath
    when {
        ext in FileKinds.AUDIO -> MusicCover(entry.name, vpath ?: entry.name, modifier)
        ext in FileKinds.DOCUMENT -> DocCover(entry.name, modifier)
        vpath != null -> MediaThumb(
            url = thumbUrlOf(vpath),
            contentDescription = entry.name,
            placeholderRes = placeholderOf(entry),
            modifier = modifier,
        )
        else -> Box(modifier.background(LocalLinNasColors.current.surfaceHigh))
    }
}