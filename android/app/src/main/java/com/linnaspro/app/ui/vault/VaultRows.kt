package com.linnaspro.app.ui.vault
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.Haptics
import androidx.compose.ui.res.stringResource
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
internal fun VaultHeroHeader(count: Int) {
    val colors = LocalLinNasColors.current
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp)
            .clip(shape)
            .background(colors.text.copy(alpha = 0.045f))
            .border(1.dp, colors.text.copy(alpha = 0.10f), shape)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(colors.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_lock), null, tint = colors.primary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.vault_title),
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(R.string.vault_hero_unlocked, count),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VaultRow(
    item: VaultItem,
    selected: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onMore: () -> Unit,
    onToggle: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    val interaction = rememberPressSource()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 3.dp)
            .linPressScale(interaction)
            .clip(RoundedCornerShape(14.dp))
            .background(linCardBackground())
            .border(
                width = if (selected) 1.5.dp else 0.dp,
                color = colors.primary,
                shape = RoundedCornerShape(14.dp),
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onOpen,
                onLongClick = onLongPress,
            )
            .heightIn(min = 64.dp)
            .padding(start = 14.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            if (item.up) {
                Icon(painterResource(R.drawable.ic_folder), null, tint = colors.textDim, modifier = Modifier.size(24.dp))
            } else if (item.thumbUrl != null) {
                AndroidView(
                    factory = { ctx ->
                        ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            clipToOutline = true
                        }
                    },
                    update = { view ->
                        view.loadThumb(item.thumbUrl) {
                            // 保险箱缩略图不落磁盘缓存:否则明文 JPEG 会留在 cache/image_cache,
                            // 锁定手机后仍可被 root / 取证镜像读出,绕过保险箱密码。
                            diskCachePolicy(CachePolicy.DISABLED)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape),
                )
            } else {
                Icon(
                    painterResource(if (item.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
            if (selected && !item.up) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-4).dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.primary)
                        .border(1.5.dp, colors.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✓", color = colors.onPrimary, fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(
                text = item.name,
                color = colors.text,
                fontSize = LinNasType.BODY.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 合并根层给多根条目加一个库名小标签(仅当服务端下发了 libName)。
            val libTag = item.libName
            if (libTag != null && libTag.isNotBlank()) {
                Text(
                    text = libTag,
                    color = colors.primary,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = 3.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            if (item.meta.isNotBlank()) {
                Text(
                    text = item.meta,
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (!item.up) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickableNoRipple { if (selected) onToggle() else onMore() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more), tint = colors.textDim, modifier = Modifier.size(20.dp))
            }
        }
    }
}

