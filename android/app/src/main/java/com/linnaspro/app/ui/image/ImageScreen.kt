package com.linnaspro.app.ui.image

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.viewpager2.widget.ViewPager2
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 图片查看器顶部栏（C1-b 整页 Compose 化里的 chrome）。
 *
 * 压在图片上，所以文字与图标固定白色，不跟主题明暗走（浅色主题下仍然可读）；
 * 收藏态用主题 accent（`LinNasColors.primary`）区分，不写死色值。
 */
@Composable
fun ImageTopBar(
    name: String,
    indexText: String,
    canSave: Boolean,
    favorite: Boolean,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onInfo: () -> Unit,
    onFav: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalLinNasColors.current
    Column(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent),
                ),
            )
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    painterResource(R.drawable.ic_iv_back),
                    contentDescription = stringResource(R.string.action_back),
                    tint = Color.White,
                )
            }
            Column(Modifier.weight(1f).padding(start = 2.dp)) {
                Text(
                    text = name,
                    color = Color.White,
                    style = LinNasType.subtitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = indexText,
                    color = Color.White.copy(alpha = 0.72f),
                    style = LinNasType.caption,
                    maxLines = 1,
                )
            }
            IconButton(onClick = onSave, enabled = canSave) {
                Icon(
                    painterResource(R.drawable.ic_iv_save),
                    contentDescription = stringResource(R.string.action_save),
                    tint = Color.White.copy(alpha = if (canSave) 1f else 0.35f),
                )
            }
            IconButton(onClick = onInfo) {
                Icon(
                    painterResource(R.drawable.ic_iv_info),
                    contentDescription = stringResource(R.string.action_detail),
                    tint = Color.White,
                )
            }
            IconButton(onClick = onFav) {
                Icon(
                    painterResource(R.drawable.ic_star),
                    contentDescription = stringResource(
                        if (favorite) R.string.image_fav_added else R.string.image_fav_add,
                    ),
                    tint = if (favorite) c.primary else Color.White,
                )
            }
        }
    }
}

/** 底部区域：缩略图胶片条 + 信息/动作卡，整体压一层「透明 → 底部深色」的遮罩。 */
@Composable
fun ImageBottomPanel(
    stripData: List<Any>,
    selected: Int,
    onPick: (Int) -> Unit,
    state: ImageActionsState,
    onFav: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                ),
            )
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ImageFilmstrip(data = stripData, selected = selected, onPick = onPick)
        ImageActionsCard(state = state, onFav = onFav, onShare = onShare)
    }
}

/** 把 Activity 建好的 ViewPager2 挂进 Compose（页面本身仍是自绘缩放 ImageView + GIF Movie）。 */
@Composable
fun ImagePageHost(pager: ViewPager2, modifier: Modifier = Modifier) {
    AndroidView(factory = { pager }, modifier = modifier)
}
