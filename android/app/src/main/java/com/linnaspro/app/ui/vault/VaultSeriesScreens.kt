package com.linnaspro.app.ui.vault

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource

/**
 * 保险箱「我的系列」两个页面(列表 + 系列详情)。
 * 和 [VaultScreen] 一样只负责「怎么画」,数据与动作全来自 [VaultActivity]。
 */

/** 系列列表:封面网格 + 「新建系列」卡片。 */
@Composable
fun VaultSeriesList(
    items: List<VaultSeriesItem>,
    onCreate: () -> Unit,
    onOpen: (VaultSeriesItem) -> Unit,
    onMore: (VaultSeriesItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Box(modifier.fillMaxSize()) {
        if (items.isEmpty()) {
            SeriesEmpty(
                icon = R.drawable.ic_star,
                title = stringResource(R.string.vault_series_empty),
                hint = stringResource(R.string.vault_series_empty_hint),
                actionLabel = stringResource(R.string.vault_series_create),
                onAction = onCreate,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 72.dp),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "@new") { SeriesNewTile(onCreate) }
                items(items, key = { it.id }) { s ->
                    SeriesTile(s, onOpen = { onOpen(s) }, onMore = { onMore(s) })
                }
            }
        }
    }
}

@Composable
private fun SeriesNewTile(onCreate: () -> Unit) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    val interaction = rememberPressSource()
    Column(
        Modifier
            .fillMaxWidth()
            .linPressScale(interaction)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, colors.text.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
            .clickableNoHaptics(view, onCreate)
            .padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(R.drawable.ic_folder_add), null,
            tint = colors.textDim,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.vault_series_create),
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun SeriesTile(s: VaultSeriesItem, onOpen: () -> Unit, onMore: () -> Unit) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    val interaction = rememberPressSource()
    Column(
        Modifier
            .fillMaxWidth()
            .linPressScale(interaction)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.text.copy(alpha = 0.05f))
            .border(1.dp, colors.text.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
            .clickableNoHaptics(view, onOpen),
    ) {
        Box(Modifier.fillMaxWidth()) {
            SeriesCover(
                s,
                size = 112.dp,
                radius = 18.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp),
            )
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(R.string.vault_series_count, s.count),
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickableNoNesting(view) { onMore() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_more), null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Text(
            text = s.name,
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
        )
    }
}

/**
 * 系列详情:条目列表(可按系列内顺序上移下移)。
 * 长按走多选,点「⋯」走单条菜单(取消收录 / 上移 / 下移)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultSeriesDetail(
    items: List<OrderedVaultItem>,
    moreLabel: String,
    moveUpLabel: String,
    moveDownLabel: String,
    onOpen: (OrderedVaultItem) -> Unit,
    onLongPress: (OrderedVaultItem) -> Unit,
    onMore: (OrderedVaultItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    if (items.isEmpty()) {
        SeriesEmpty(
            icon = R.drawable.ic_star,
            title = stringResource(R.string.vault_series_detail_empty),
            hint = stringResource(R.string.vault_series_howto),
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        items(items, key = { it.item.rel }) { o ->
            val item = o.item
            val view = LocalView.current
            Row(
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {
                            Haptics.tap(view)
                            onOpen(o)
                        },
                        onLongClick = { onLongPress(o) },
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = o.order.toString(),
                    color = colors.textDim.copy(alpha = 0.7f),
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    modifier = Modifier.padding(end = 10.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        color = colors.text,
                        fontSize = LinNasType.BODY.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.meta.isNotBlank()) {
                        Text(
                            text = item.meta,
                            color = colors.textDim,
                            fontSize = LinNasType.CAPTION.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                SeriesOrderButton(R.drawable.ic_sort_up, moveUpLabel, o.canUp, o.moveUp)
                SeriesOrderButton(R.drawable.ic_sort_down, moveDownLabel, o.canDown, o.moveDown)
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickableNoNesting(null) { onMore(o) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_more), contentDescription = moreLabel, tint = colors.textDim, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun SeriesOrderButton(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .alpha(if (enabled) 1f else 0.28f)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = colors.textDim, modifier = Modifier.size(16.dp))
    }
}

/** 保险箱 / 系列两页共用的空状态。 */
@Composable
fun SeriesEmpty(
    icon: Int,
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    Column(
        modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(icon), null,
            tint = colors.textDim,
            modifier = Modifier
                .size(48.dp)
                .alpha(0.4f),
        )
        Text(
            text = title,
            color = colors.text,
            fontSize = LinNasType.SUBTITLE.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            text = hint,
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                color = LinNasAccents.teal,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(top = 14.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        Haptics.tap(view)
                        onAction()
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

/** 点按带触感;view 为 null 时由调用方自己处理触感(用于嵌在长按 Clickable 里的「⋯」)。 */
@Composable
private fun Modifier.clickableNoHaptics(view: android.view.View, onClick: () -> Unit): Modifier =
    this.clickable {
        Haptics.tap(view)
        onClick()
    }

@Composable
private fun Modifier.clickableNoNesting(view: android.view.View?, onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)
