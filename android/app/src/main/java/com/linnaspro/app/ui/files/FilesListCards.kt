@file:OptIn(ExperimentalFoundationApi::class)
package com.linnaspro.app.ui.files
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.compose.LinNasAccents
import android.view.View
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linCardShadow
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import android.text.format.Formatter
import com.linnaspro.app.DiskInfo
import com.linnaspro.app.Entry
import com.linnaspro.app.FileFormat
import com.linnaspro.app.FileKinds
import com.linnaspro.app.FileVisual
import com.linnaspro.app.Haptics
import com.linnaspro.app.ListRow
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import androidx.compose.ui.res.stringResource
/** 库卡下方的四行卡:我的收藏与合集 / 保险箱 / 文件分享 / 回收站。 */
@Composable
internal fun RootExtrasCard(onExtra: (FilesExtra) -> Unit) {
    val colors = LocalLinNasColors.current
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .linCardShadow(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .border(1.dp, colors.outline.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
    ) {
        ExtraRow(R.drawable.ic_star, colors.primary, stringResource(R.string.files_quick_favcol),
            stringResource(R.string.files_quick_favcol_meta), last = false) { onExtra(FilesExtra.FavoriteCollections) }
        ExtraRow(R.drawable.ic_lock, colors.primary, stringResource(R.string.files_quick_vault),
            stringResource(R.string.files_quick_vault_meta), last = false) { onExtra(FilesExtra.Vault) }
        ExtraRow(R.drawable.ic_link, colors.text, stringResource(R.string.files_quick_shares),
            stringResource(R.string.files_quick_shares_meta), last = false) { onExtra(FilesExtra.Shares) }
        ExtraRow(R.drawable.ic_trash_bin, colors.danger, stringResource(R.string.files_quick_trash),
            stringResource(R.string.files_quick_trash_meta), last = true) { onExtra(FilesExtra.Trash) }
    }
}
@Composable
internal fun ExtraRow(
    icon: Int,
    tint: Color,
    title: String,
    meta: String,
    last: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(title, color = colors.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(
                    meta, color = colors.textDim, fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp),
                )
            }
            Icon(
                painterResource(R.drawable.ic_chevron), null, tint = colors.textDim,
                modifier = Modifier.size(15.dp),
            )
        }
        if (!last) {
            Box(Modifier.fillMaxWidth().padding(start = 52.dp).height(1.dp).background(colors.outline.copy(alpha = 0.35f)))
        }
    }
}
@Composable
internal fun ReadOnlyBanner() {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.primary.copy(alpha = 0.10f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_eye_off),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.files_read_only_banner),
            color = colors.primary,
            fontSize = LinNasType.OVERLINE.sp,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
/**
 * 上传失败聚合条:列表顶部单独一条,把多个失败文件合并成「N 个文件上传失败 · 重试」,
 * 点击重试全部(单条失败的重试仍在传输页);与只读条同一视觉规格,配色改用错误色。
 */
@Composable
internal fun UploadFailedBanner(count: Int, onRetry: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.danger.copy(alpha = 0.10f))
            .clickable(onClick = onRetry)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_refresh),
            contentDescription = null,
            tint = colors.danger,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.upload_failed_batch, count),
            color = colors.danger,
            fontSize = LinNasType.OVERLINE.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        Text(
            text = "· " + stringResource(R.string.upload_retry_failed),
            color = colors.danger,
            fontSize = LinNasType.OVERLINE.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
@Composable
internal fun LibCard(
    row: ListRow.Lib,
    state: FilesListState,
    onOpen: (ListRow) -> Unit,
    onMore: (ListRow, View) -> Unit,
    onLongPress: (ListRow) -> Unit,
) {
    val colors = LocalLinNasColors.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val interaction = rememberPressSource()
    val lib = row.lib
    val disk = libDiskOf(lib.id, state.libDisks)
    val offline = state.libDisks.isNotEmpty() && disk == null
    val usedPercent = libUsedFraction(disk)
    val accentIdx = state.rows.filterIsInstance<ListRow.Lib>().indexOfFirst { it.lib.id == lib.id }
    val libAccents = LinNasAccents.palette
    val accent = libAccents[if (accentIdx < 0) 0 else accentIdx % libAccents.size]

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 3.dp)
            .linCardShadow(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
            .background(linCardBackground(raised = true))
            .border(1.dp, colors.outline.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .linPressScale(interaction, pressedScale = 0.965f, pressedAlpha = 0.88f)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    Haptics.tap(view)
                    onOpen(row)
                },
                onLongClick = { Haptics.longPress(view); onLongPress(row) },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_library),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = lib.name,
                color = colors.text,
                fontSize = LinNasType.BODY.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (disk != null && disk.totalMB > 0) {
                    stringResource(
                        R.string.files_lib_meta,
                        Formatter.formatShortFileSize(ctx, (disk.totalMB - disk.freeMB) * 1024L * 1024L),
                        Formatter.formatShortFileSize(ctx, disk.totalMB * 1024L * 1024L),
                        Formatter.formatShortFileSize(ctx, disk.freeMB * 1024L * 1024L),
                    )
                } else {
                    lib.path
                },
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
            if (disk != null && usedPercent != null) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.text.copy(alpha = 0.09f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(usedPercent).height(3.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (usedPercent > 0.9f) colors.danger else accent),
                    )
                }
            }
        }
        val (label, tint) = when {
            offline -> stringResource(R.string.files_lib_offline) to colors.textDim
            lib.readOnly -> stringResource(R.string.files_read_only) to colors.danger
            else -> stringResource(R.string.files_lib_writable) to colors.success
        }
        // 右侧状态组与箭头同基线并排,长库名时 Column(weight=1) 先省略,状态组不换行。
        Row(
            modifier = Modifier.padding(start = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibChip(label, tint)
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = colors.textDim,
                modifier = Modifier.padding(start = 5.dp).size(15.dp),
            )
        }
    }
}
@Composable
internal fun LibChip(text: String, tint: Color) {
    Text(
        text = text,
        color = tint,
        fontSize = LinNasType.OVERLINE.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
