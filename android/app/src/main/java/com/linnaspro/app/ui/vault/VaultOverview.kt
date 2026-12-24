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
internal fun VaultOverview(
    roots: List<VaultRoot>,
    onOpenRoot: (VaultRoot) -> Unit,
    onOpenSeries: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    if (roots.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.vault_overview_empty),
                color = colors.textDim,
                fontSize = LinNasType.BODY.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(roots, key = { it.id.ifBlank { "main" } }) { root ->
            VaultRootCard(root = root, onClick = { onOpenRoot(root) })
        }
        // 存储库卡片下方:与文件页「我的收藏与合集 / 文件分享 / 回收站」同一形态的「我的系列」入口行。
        item(key = "series-entry") {
            VaultSeriesEntryRow(onClick = onOpenSeries)
        }
    }
}

@Composable
internal fun VaultRootCard(root: VaultRoot, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    // 主根显示「默认保险箱」;存储库根优先库名,再退回服务端给的名字。
    val title = if (root.isMain) {
        stringResource(R.string.vault_default_root)
    } else {
        root.libName.ifBlank { root.name.ifBlank { stringResource(R.string.vault_title) } }
    }
    val cardModifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .background(linCardBackground())
        .then(if (root.available) Modifier else Modifier.alpha(0.55f))
        // 不可用根的「查看」只是摆设,点击不应再发一次注定失败的 ls 请求。
        .clickableNoRipple { if (root.available) onClick() }
    Column(
        cardModifier.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_folder), null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!root.available) {
                Text(
                    stringResource(R.string.vault_root_unavailable),
                    color = colors.danger,
                    fontSize = LinNasType.CAPTION.sp,
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                tint = colors.textDim,
                modifier = Modifier.size(16.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(
                    R.string.vault_used_of_total,
                    FileFormat.size(root.usedBytes),
                    FileFormat.size(root.totalBytes),
                ),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (root.available && root.totalBytes > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.vault_root_pct, (root.usedFraction() * 100).toInt()),
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                )
            }
        }
        // 已用进度条(自绘,避免 M3 LinearProgressIndicator 默认色与主题不符)。
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(colors.surfaceHigh),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(root.usedFraction())
                    .fillMaxHeight()
                    .background(colors.primary),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.vault_file_count, root.files),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
            )
            if (root.available) {
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.vault_open_store),
                    color = colors.primary,
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

