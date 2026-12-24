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
sealed interface MediaHeaderAction {
    data class Type(val type: String) : MediaHeaderAction
    data class Mode(val mode: String) : MediaHeaderAction
    data class Lib(val lib: String) : MediaHeaderAction
    data class ViewMode(val viewMode: String) : MediaHeaderAction
    data class Sort(val sort: MediaSort) : MediaHeaderAction
    data object OpenOffline : MediaHeaderAction
}

/**
 * 媒体页内容状态(条目 / 目录 / 续播 / 分页 / 错误)。
 *
 * 头部状态([MediaHeaderState])不在这里重复:type/mode/lib/viewMode 仍然只有一份,
 * 由 [MediaHeaderBar] 和这里共同读取。
 */
@Stable
class MediaScreenState {
    /** 平铺模式 = 已载入的全部媒体;文件夹模式 = 当前目录的直属媒体。 */
    var entries by mutableStateOf(listOf<Entry>())

    /** 文件夹模式:当前目录的子目录。 */
    var folders by mutableStateOf(listOf<MediaFolderEntry>())

    /** 「继续观看」卡数据(仅视频 + 平铺时非空)。 */
    var watch by mutableStateOf(listOf<MediaWatchRow>())

    /** 首屏加载中(渲染静态骨架屏)。 */
    var loading by mutableStateOf(false)

    /** 正在加载下一页(列表底部转圈)。 */
    var loadingMore by mutableStateOf(false)

    /** 最近一次加载失败(错误态 + 重试)。 */
    var error by mutableStateOf(false)

    /** 是否还能继续加载下一页(触底加载的开关)。 */
    var canLoadMore by mutableStateOf(false)
}
