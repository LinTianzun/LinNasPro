package com.linnaspro.app

import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateCard
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
import coil.load
import com.linnaspro.app.compose.LinNasTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.ui.favcol.collectionCoverVpath
import com.linnaspro.app.ui.favcol.folderCoverVpath

    @Composable
    internal fun FavColActivity.CollectionRow(col: Collection, onClick: () -> Unit, onMore: (() -> Unit)? = null) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 合集封面:服务端埋的 cover 优先,否则取首个图片/视频条目的缩略图,再没有才用图标砖。
            val coverVp = collectionCoverVpath(col.cover, col.entries) { isImage(it) || isPlayable(it) }
            if (coverVp != null) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(lin.surfaceHigh)) {
                    Thumb(client.thumbUrl(coverVp), Modifier.fillMaxSize())
                }
            } else {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(lin.primary, lin.primary.copy(alpha = 0.55f)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_grid), null, tint = lin.onPrimary, modifier = Modifier.size(17.dp))
                }
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    col.name, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    color = lin.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        R.string.favcol_col_meta,
                        col.entries.size,
                        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(col.updatedAt)),
                    ),
                    fontSize = 11.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (onMore != null) MoreButton(onMore)
            Icon(painterResource(R.drawable.ic_chevron), null, tint = lin.textDim.copy(alpha = .8f), modifier = Modifier.size(15.dp))
        }
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    internal fun FavColActivity.FavoriteRow(
        ref: FavoritesStore.Ref,
        onClick: () -> Unit,
        onLong: () -> Unit = {},
        onMore: (() -> Unit)? = null,
    ) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        val thumbUrl = if (!ref.isDir && (isImage(ref.name) || isPlayable(ref.name))) {
            client.thumbUrl(ref.vpath)
        } else {
            null
        }
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = {
                        Haptics.tap(view)
                        onClick()
                    },
                    onLongClick = {
                        Haptics.tap(view)
                        onLong()
                    },
                )
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(11.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbUrl != null) {
                    Thumb(thumbUrl, Modifier.fillMaxSize())
                    if (isPlayable(ref.name)) {
                        Box(
                            Modifier.align(Alignment.Center).size(18.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(LinNasAccents.scrim),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_play), null,
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(9.dp),
                            )
                        }
                    }
                } else {
                    Icon(
                        painterResource(if (ref.isDir) R.drawable.ic_folder else R.drawable.ic_doc),
                        null, tint = lin.primary, modifier = Modifier.size(17.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    ref.name, fontSize = 13.sp, color = lin.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    ref.vpath.substringBefore('/', "").ifBlank { "/" } + " · " +
                        ref.vpath.substringAfter('/', "").substringBeforeLast('/'),
                    fontSize = LinNasType.OVERLINE.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (onMore != null) {
                MoreButton(onMore)
            }
        }
    }

    @Composable
    internal fun FavColActivity.FolderRow(f: FavFolder, onClick: () -> Unit, onMore: (() -> Unit)? = null) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val folderCoverVp = folderCoverVpath(
                f.entries.map { CollectionEntry(it.vpath, it.name, it.isDir, it.addedAt) },
            ) { isImage(it) || isPlayable(it) }
            if (folderCoverVp != null) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(lin.surfaceHigh)) {
                    Thumb(client.thumbUrl(folderCoverVp), Modifier.fillMaxSize())
                }
            } else {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                        .background(lin.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_folder), null,
                        tint = lin.primary, modifier = Modifier.size(17.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    f.name, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    color = lin.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.favcol_folder_sub, f.count),
                    fontSize = 11.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (onMore != null) MoreButton(onMore)
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                tint = lin.textDim.copy(alpha = .8f), modifier = Modifier.size(15.dp),
            )
        }
    }

    @Composable
    internal fun FavColActivity.MoreButton(onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    Haptics.tap(view)
                    onClick()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_more), null,
                tint = lin.textDim, modifier = Modifier.size(16.dp),
            )
        }
    }

    @Composable
    internal fun FavColActivity.MiniMoreButton(onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Box(
            Modifier.size(26.dp).clip(RoundedCornerShape(9.dp))
                .background(lin.ink.copy(alpha = 0.42f))
                .clickable {
                    Haptics.tap(view)
                    onClick()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_more), null,
                tint = lin.text.copy(alpha = 0.92f), modifier = Modifier.size(14.dp),
            )
        }
    }

    @Composable
    internal fun FavColActivity.GridTile(
        title: String,
        subtitle: String?,
        thumbUrl: String?,
        iconRes: Int,
        playable: Boolean = false,
        onClick: () -> Unit,
        onMore: (() -> Unit)? = null,
    ) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Column(
            Modifier
                .linPressScale(interaction, pressedScale = 0.97f, pressedAlpha = 0.88f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(6.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(lin.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbUrl != null) {
                    Thumb(thumbUrl, Modifier.fillMaxSize())
                } else {
                    Icon(
                        painterResource(iconRes), null,
                        tint = lin.primary, modifier = Modifier.size(24.dp),
                    )
                }
                if (playable) {
                    Box(
                        Modifier.size(24.dp).clip(RoundedCornerShape(999.dp))
                            .background(LinNasAccents.scrim),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_play), null,
                            tint = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
                if (onMore != null) {
                    Box(Modifier.align(Alignment.TopEnd)) { MiniMoreButton(onMore) }
                }
            }
            Text(
                title,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.Medium,
                color = lin.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 3.dp, end = 3.dp, top = 7.dp),
            )
            Text(
                subtitle ?: " ",
                fontSize = 10.sp,
                color = lin.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 3.dp, end = 3.dp, top = 1.dp, bottom = 1.dp),
            )
        }
    }

    @Composable
    internal fun FavColActivity.CollectionGridTile(col: Collection, onClick: () -> Unit) {
        val coverVp = collectionCoverVpath(col.cover, col.entries) { isImage(it) || isPlayable(it) }
        GridTile(
            title = col.name,
            subtitle = stringResource(R.string.favcol_folder_sub, col.entries.size),
            thumbUrl = coverVp?.let { client.thumbUrl(it) },
            iconRes = R.drawable.ic_grid,
            onClick = onClick,
            onMore = { collectionMenu(col) },
        )
    }

    @Composable
    internal fun FavColActivity.FolderGridTile(f: FavFolder, onClick: () -> Unit) {
        val coverVp = folderCoverVpath(
            f.entries.map { CollectionEntry(it.vpath, it.name, it.isDir, it.addedAt) },
        ) { isImage(it) || isPlayable(it) }
        GridTile(
            title = f.name,
            subtitle = stringResource(R.string.favcol_folder_sub, f.count),
            thumbUrl = coverVp?.let { client.thumbUrl(it) },
            iconRes = R.drawable.ic_folder,
            onClick = onClick,
            onMore = { folderMenu(f) },
        )
    }

    @Composable
    internal fun FavColActivity.FavGridTile(
        ref: FavoritesStore.Ref,
        onClick: () -> Unit,
        onMore: (() -> Unit)? = null,
    ) {
        GridTile(
            title = ref.name,
            subtitle = null,
            thumbUrl = if (!ref.isDir && (isImage(ref.name) || isPlayable(ref.name))) {
                client.thumbUrl(ref.vpath)
            } else {
                null
            },
            iconRes = if (ref.isDir) R.drawable.ic_folder else R.drawable.ic_file,
            playable = isPlayable(ref.name),
            onClick = onClick,
            onMore = onMore,
        )
    }

    @Composable
    internal fun FavColActivity.CollectionFolderRow(name: String, count: Int, onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_folder), null,
                    tint = lin.primary, modifier = Modifier.size(17.dp),
                )
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    name, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    color = lin.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.favcol_folder_sub, count),
                    fontSize = 11.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                tint = lin.textDim.copy(alpha = .8f), modifier = Modifier.size(15.dp),
            )
        }
    }

    @Composable
    internal fun FavColActivity.CollectionEntryRow(
        e: CollectionEntry,
        onClick: () -> Unit,
        onMore: (() -> Unit)? = null,
        modifier: Modifier = Modifier,
    ) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        val media = !e.isDir && (isImage(e.name) || isPlayable(e.name))
        Row(
            modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(11.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (media) {
                    Thumb(client.thumbUrl(e.vpath), Modifier.fillMaxSize())
                    if (isPlayable(e.name)) {
                        Box(
                            Modifier.align(Alignment.Center).size(18.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(LinNasAccents.scrim),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_play), null,
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(9.dp),
                            )
                        }
                    }
                } else {
                    Icon(
                        painterResource(if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                        null, tint = lin.primary, modifier = Modifier.size(17.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    e.name, fontSize = 13.sp, color = lin.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    e.vpath.substringBefore('/', "").ifBlank { "/" } + " · " +
                        e.vpath.substringAfter('/', "").substringBeforeLast('/'),
                    fontSize = LinNasType.OVERLINE.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (onMore != null) MoreButton(onMore)
        }
    }

    @Composable
    internal fun FavColActivity.Thumb(url: String, modifier: Modifier) {
        AndroidView(
            factory = { ctx ->
                android.widget.ImageView(ctx).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0x22FFFFFF)
                }
            },
            update = { iv -> iv.loadThumb(url) },
            modifier = modifier,
        )
    }

    @Composable
    internal fun FavColActivity.HeaderPill(label: String, onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Box(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(lin.primary.copy(alpha = 0.14f))
                .clickable {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Text(
                label,
                fontSize = 12.sp, fontWeight = FontWeight.Medium, color = lin.primary,
                maxLines = 1,
            )
        }
    }

    internal fun FavColActivity.entryThumb(e: CollectionEntry): String? =
        if (!e.isDir && (isImage(e.name) || isPlayable(e.name))) client.thumbUrl(e.vpath) else null

    internal fun FavColActivity.isImage(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE

    internal fun FavColActivity.isPlayable(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in FileKinds.VIDEO || ext in FileKinds.AUDIO
    }
