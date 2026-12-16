package com.linnaspro.app.ui.media
import android.widget.ImageView
import com.linnaspro.app.ui.loadThumb
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.ui.a11y.asButton
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import com.linnaspro.app.Entry
import com.linnaspro.app.FileKinds
import com.linnaspro.app.R
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.EmptyIllustration
import com.linnaspro.app.ui.common.EmptyStateView
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.linShimmer
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.domain.MediaFolderState
import com.linnaspro.app.domain.MediaMonthGrouping
import com.linnaspro.app.domain.MediaMonthKey
import kotlinx.coroutines.flow.collect
import com.linnaspro.app.compose.LinNasType
/** 首屏骨架:两行 3 列的静态圆角块(不引入 shimmer 动画依赖)。 */
@Composable
internal fun Skeleton() {
    val colors = LocalLinNasColors.current
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.media_loading),
            fontSize = LinNasType.CAPTION.sp,
            color = colors.textDim.copy(alpha = .8f),
            modifier = Modifier.padding(bottom = 2.dp),
        )
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(4) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .linShimmer(RoundedCornerShape(10.dp)),
                    )
                }
            }
        }
    }
}

/** 空态:统一走 `EmptyStateView`(插画 + 标题 + 提示 + 重试,服务端起晚了用户可手动再试)。 */
@Composable
internal fun EmptyState(onRetry: () -> Unit) {
    EmptyStateView(
        kind = EmptyKind.Media,
        title = stringResource(R.string.media_empty_title),
        hint = stringResource(R.string.media_empty_hint),
        actionLabel = stringResource(R.string.search_retry),
        onAction = onRetry,
        modifier = Modifier.fillMaxSize(),
        centerVertically = true,
    )
}

/** 错误态:加载失败 + 重试。 */
@Composable
internal fun ErrorState(onRetry: () -> Unit) {
    val colors = LocalLinNasColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.media_c_load_failed),
            color = colors.text,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
        )
        TextButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) {
            Text(stringResource(R.string.search_retry), color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
        }
    }
}

/** 底部「正在加载下一页」。 */
@Composable
internal fun LoadingFooter() {
    val colors = LocalLinNasColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            color = colors.primary,
            strokeWidth = 2.dp,
        )
    }
}
