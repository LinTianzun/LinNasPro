package com.linnaspro.app.ui.vault

import androidx.compose.foundation.background
import com.linnaspro.app.ui.loadThumb
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.ImageView
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import coil.request.CachePolicy
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType

/**
 * 系列封面:和 Web 端 `SeriesCover.vue` 同一套规则。
 *
 * 依次尝试「系列内第一张图片/视频缩略图」→「纯色(用户选的调色板)」→「名称首字 + 按 id 派生的渐变」。
 * 缩略图是保险箱内文件,必须走带 vt 的 [VaultSeriesItem.coverUrl],不能拿普通缩略图地址。
 */
@Composable
fun SeriesCover(
    series: VaultSeriesItem,
    size: Dp,
    modifier: Modifier = Modifier,
    radius: Dp = 14.dp,
) {
    val palette = LinNasAccents.palette
    val tone = series.color
    val bg: Brush = when {
        tone.isNotBlank() -> {
            val c = paletteColor(tone, palette)
            Brush.linearGradient(listOf(c, c.copy(alpha = 0.72f)))
        }
        else -> {
            val a = palette[series.id.hashCode().let { if (it < 0) -it else it } % palette.size]
            Brush.linearGradient(listOf(a, a.copy(alpha = 0.6f)))
        }
    }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(radius))
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        val cover = series.coverUrl
        if (cover != null && tone.isBlank()) {
            AndroidView(
                modifier = Modifier.size(size),
                factory = { ctx ->
                    ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                },
                update = { view ->
                    view.loadThumb(cover) {
                        // 与 VaultRow 一致:保险箱缩略图不进磁盘缓存,锁定后不留下明文 JPEG。
                        diskCachePolicy(CachePolicy.DISABLED)
                    }
                },
            )
        } else {
            Text(
                text = series.initial,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = LinNasType.TITLE.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** 调色板名 → 颜色;未知名字退回主题色,保证永远画得出来。 */
@Composable
fun paletteColor(name: String, palette: List<Color>): Color = when (name) {
    "primary" -> palette[0]
    "mint" -> palette[1]
    "amber" -> palette[2]
    "violet" -> palette[3]
    "sky" -> palette[4]
    "rose" -> palette[2]
    "slate" -> palette[0].copy(alpha = 0.8f)
    else -> palette[0]
}

