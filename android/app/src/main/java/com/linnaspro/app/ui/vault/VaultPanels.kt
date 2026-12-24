package com.linnaspro.app.ui.vault
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.Haptics
import androidx.compose.ui.res.stringResource
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import coil.request.CachePolicy
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.FileFormat
import com.linnaspro.app.VaultRoot
import com.linnaspro.app.VaultActivity
import com.linnaspro.app.playAllInSeries
import com.linnaspro.app.beginSeriesAddContent
@Composable
internal fun LockedPanel(onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    val mint = lerp(colors.primary, colors.success, 0.55f)
    Box(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        lerp(colors.primary, colors.ink, 0.84f),
                        colors.ink,
                        lerp(mint, colors.ink, 0.86f),
                    ),
                ),
            ),
    ) {
        // 点阵网格 + 右侧光环:与 Web 解锁页同一套语言,避免解锁背景只剩一条平渐变。
        Canvas(Modifier.fillMaxSize()) {
            val gap = 26.dp.toPx()
            val dot = colors.primary.copy(alpha = 0.16f)
            var y = gap / 2
            while (y < size.height) {
                var x = gap / 2
                while (x < size.width) {
                    drawCircle(dot, radius = 1.1.dp.toPx(), center = Offset(x, y))
                    x += gap
                }
                y += gap
            }
            val cx = size.width * 0.88f
            val cy = size.height * 0.14f
            val ring = size.minDimension * 0.55f
            drawCircle(colors.primary.copy(alpha = 0.16f), radius = ring, center = Offset(cx, cy), style = Stroke(1.2.dp.toPx()))
            drawCircle(colors.primary.copy(alpha = 0.08f), radius = ring * 0.72f, center = Offset(cx, cy), style = Stroke(1.dp.toPx()))
            drawCircle(mint.copy(alpha = 0.07f), radius = ring * 1.35f, center = Offset(size.width * 0.06f, size.height * 0.95f))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
        // 品牌化锁形徽章:主色渐变圆角砖 + 内高光,比灰图标更有存在感
        Box(
            Modifier
                .size(96.dp)
                .border(1.dp, colors.primary.copy(alpha = 0.22f), RoundedCornerShape(32.dp))
                .padding(7.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            lerp(colors.primary, Color.White, 0.22f),
                            colors.primary,
                            lerp(mint, colors.ink, 0.18f),
                        ),
                    ),
                )
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_lock),
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(40.dp),
            )
        }
        Text(
            text = stringResource(R.string.vault_locked_title),
            color = colors.text,
            fontSize = LinNasType.TITLE.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 18.dp),
        )
        Text(
            text = stringResource(R.string.vault_locked_hint),
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        Button(
            onClick = onUnlock,
            modifier = Modifier
                .padding(top = 22.dp)
                .heightIn(min = 48.dp)
                .widthIn(min = 180.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
        ) {
            Text(stringResource(R.string.vault_unlock), fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold)
        }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
/**
 * 保险箱首页的「门面」:解锁状态 + 条目数,用主色渐变 + 细描边做出一块有质感的头图。
 * 目录更深时不显示(面包屑已经说明了位置),避免每层都重复一块大卡。
 */
@Composable
internal fun EmptyPanel(modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_file),
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier
                .size(48.dp)
                .alpha(0.4f),
        )
        Text(
            text = stringResource(R.string.vault_empty),
            color = colors.text,
            fontSize = LinNasType.SUBTITLE.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            text = stringResource(R.string.vault_empty_hint),
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            lineHeight = 19.sp,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
internal fun ProgressPanel(label: String?, pct: Float?) {
    if (label == null) return
    val colors = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
    ) {
        Text(text = label, color = colors.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.outline.copy(alpha = 0.55f)),
        ) {
            val fraction = (pct ?: 0f).coerceIn(0f, 1f)
            if (fraction > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(
                                listOf(lerp(colors.primary, Color.White, 0.18f), colors.primary),
                            ),
                        ),
                )
            }
        }
    }
}

@Composable
internal fun SelectionBar(count: Int, onBatch: () -> Unit, onCancel: () -> Unit) {
    val colors = LocalLinNasColors.current
    val interaction = rememberPressSource()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(linCardBackground())
            .border(1.dp, colors.primary.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.vault_selected_count, count),
            color = colors.primary,
            fontWeight = FontWeight.SemiBold,
            fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = onBatch,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .linPressScale(interaction),
            shape = RoundedCornerShape(13.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
        ) {
            Text(stringResource(R.string.vault_batch), fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = onCancel, modifier = Modifier.padding(start = 2.dp)) {
            Text(stringResource(R.string.action_cancel), color = colors.textDim, fontSize = LinNasType.BODY_SMALL.sp)
        }
    }
}

/**
 * 保险箱最外层「存储库总览」:一张卡一个存储库(或主根「默认保险箱」)。
 * 卡上显示库名、`保险箱已占用 X / 共 Y`、文件数与已用进度条,点卡片进入该根的保险箱目录。
 */
