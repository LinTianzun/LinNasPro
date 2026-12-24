package com.linnaspro.app.ui.player

import androidx.compose.runtime.mutableIntStateOf
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.linnaspro.app.ui.sheet.SheetDragHandle
import com.linnaspro.app.ui.sheet.SheetDragState
import com.linnaspro.app.ui.sheet.sheetDrag
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.linnaspro.app.R
import android.widget.ImageView
import coil.load
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.player.FilterKind
import com.linnaspro.app.player.QualitySections
import java.util.Locale
sealed interface LandContent {
    /** 面板已收起(内容同时清空,下次打开重建)。 */
    object None : LandContent
    /** 「更多」:与竖屏卡片同一份内容。 */
    object More : LandContent
    /** 二级单选(倍速 / 字幕)。 */
    data class Options(val title: String, val options: List<String>, val selected: Int, val emptyHint: String? = null) : LandContent
    /** 提示(播放失败):标题 + 说明 + 按钮文案。 */
    data class Message(val title: String, val message: String, val actions: List<String>) : LandContent
    /** 播放设置:数值直接读 [PlayerUiState],点分段回写到控制器。 */
    object Settings : LandContent
    /** 画质档位(T04):内容与竖屏清晰度卡片共用 [QualitySections]。 */
    object Quality : LandContent
    /** 滤镜(T08):内容与竖屏滤镜卡片共用 [FilterSections]。 */
    object Filters : LandContent
}

/** 横屏「更多 / 二级面板」的内容状态;控制器只写这里,Compose 负责渲染。 */
@Stable
class LandSheetState {
    var content by mutableStateOf<LandContent>(LandContent.None)
        internal set
    /** 单选面板的回调(索引)。 */
    var onPick by mutableStateOf<(Int) -> Unit>({})
        internal set
    /** 提示面板的按钮回调(索引)。 */
    var onAction by mutableStateOf<(Int) -> Unit>({})
        internal set
    /** 播放设置回调:(分组 0 步长 / 1 灵敏度 / 2 字幕字号 / 3 字幕背景, 分段下标)。 */
    var onSetting by mutableStateOf<(Int, Int) -> Unit>({ _, _ -> })
        internal set

    fun showMore() {
        content = LandContent.More
    }

    fun showOptions(title: String, options: List<String>, selected: Int, emptyHint: String? = null, onPick: (Int) -> Unit) {
        this.onPick = onPick
        content = LandContent.Options(title, options, selected, emptyHint)
    }

    fun showMessage(title: String, message: String, actions: List<String>, onAction: (Int) -> Unit) {
        this.onAction = onAction
        content = LandContent.Message(title, message, actions)
    }

    fun showSettings(onSetting: (Int, Int) -> Unit) {
        this.onSetting = onSetting
        content = LandContent.Settings
    }

    fun showQuality() {
        content = LandContent.Quality
    }

    fun showFilters() {
        content = LandContent.Filters
    }

    fun clear() {
        content = LandContent.None
    }
}

/** 横屏选集面板的内容状态(列表 + 当前集 + 点击回调)。 */
@Stable
class LandEpisodesState {
    var items by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set
    var selected by mutableIntStateOf(-1)
        private set
    var onPick by mutableStateOf<(Int) -> Unit>({})
        internal set

    fun load(items: List<Pair<String, String>>, selected: Int, onPick: (Int) -> Unit) {
        this.items = items
        this.selected = selected
        this.onPick = onPick
    }

    fun clear() {
        items = emptyList()
        selected = -1
    }
}

/** 横屏右侧「更多 / 二级面板」内容:标题行 + 对应内容,尺寸随面板变。 */
@Composable
fun PlayerLandSheet(
    state: LandSheetState,
    ui: PlayerUiState,
    onClose: () -> Unit,
    onAction: (PlayerMoreAction) -> Unit,
    onSleepSeg: (Int) -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onBackground: (Boolean) -> Unit,
    onLoop: (String) -> Unit,
    onMirror: (Boolean) -> Unit,
    onSetting: (Int, Int) -> Unit,
    onQualityPick: (String) -> Unit = {},
    onQualityRetry: () -> Unit = {},
    onFilterPreset: (String) -> Unit = {},
    onFilterValue: (FilterKind, Double) -> Unit = { _, _ -> },
    onFilterApply: () -> Unit = {},
    onFilterReset: () -> Unit = {},
    onFilterClear: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        when (val c = state.content) {
            is LandContent.None -> Unit
            is LandContent.More -> {
                LandHeader(stringResource(R.string.player_more), onClose)
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 12.dp),
                ) {
                    PlayerMoreSections(ui, onAction, onSleepSeg, onAutoNext, onBackground, onLoop, onMirror)
                }
            }
            is LandContent.Options -> {
                LandHeader(c.title, onClose)
                if (c.emptyHint != null && c.options.size <= 1) {
                    Box(Modifier.fillMaxSize().padding(vertical = 18.dp)) {
                        EmptyStateView(
                            kind = EmptyKind.Media,
                            title = c.emptyHint,
                            hint = stringResource(R.string.player_no_subtitle_hint),
                        )
                    }
                } else {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 4.dp, bottom = 12.dp),
                    ) {
                        c.options.forEachIndexed { i, label ->
                            OptionRow(label = label, selected = i == c.selected) { state.onPick(i) }
                        }
                    }
                }
            }
            is LandContent.Message -> {
                LandHeader(c.title, onClose)
                Column(Modifier.fillMaxSize()) {
                    PlayerMessageSections(
                        message = c.message,
                        actions = c.actions.mapIndexed { i, label -> label to { state.onAction(i) } },
                    )
                }
            }
            is LandContent.Settings -> {
                LandHeader(stringResource(R.string.player_settings_title), onClose)
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 12.dp),
                ) {
                    PlayerSettingsSections(
                        seekStepSec = ui.seekStepSec,
                        gestureSens = ui.gestureSens,
                        brightSens = ui.brightSens,
                        longPressIdx = ui.longPressIdx,
                        subtitleScale = ui.subtitleScale,
                        subtitleBg = ui.subtitleBg,
                        onSeekStep = { onSetting(0, it) },
                        onGestureSens = { onSetting(1, it) },
                        onBrightSens = { onSetting(4, it) },
                        onLongPressIdx = { onSetting(5, it) },
                        onSubtitleScale = { onSetting(2, it) },
                        onSubtitleBg = { onSetting(3, it) },
                    )
                }
            }
            is LandContent.Quality -> {
                LandHeader(stringResource(R.string.player_quality_title), onClose)
                QualitySections(
                    ui = ui,
                    onPick = onQualityPick,
                    onRetry = onQualityRetry,
                )
            }
            is LandContent.Filters -> {
                LandHeader(stringResource(R.string.player_filter_title), onClose)
                FilterSections(
                    ui = ui,
                    onPickPreset = onFilterPreset,
                    onValue = onFilterValue,
                    onReset = onFilterReset,
                    onClear = onFilterClear,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 横屏右侧选集面板:标题行 + 可滚动列表(打开时自动滚到当前集)。 */
@Composable
fun PlayerLandEpisodes(
    state: LandEpisodesState,
    title: String,
    order: String,
    thumbUrlOf: (String) -> String,
    onToggleOrder: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
) {
    val listState = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    val orderIdx = remember(state.items, order) { orderedEpisodeIndexes(state.items.size, order) }
    val shown = remember(state.items, query, order) {
        val hits = searchEpisodes(state.items, query).toSet()
        orderIdx.filter { it in hits }
    }
    LaunchedEffect(state.items, state.selected, order) {
        val pos = shown.indexOf(state.selected)
        if (pos >= 0) listState.scrollToItem(pos)
    }
    Column(modifier.fillMaxSize()) {
        LandHeader(title, onClose, trailing = { EpisodeOrderChip(order, onToggleOrder, dark = LocalPlayerPalette.current.dark) })
        EpisodeSearchField(query = query, onQuery = { query = it }, dark = LocalPlayerPalette.current.dark)
        if (shown.isEmpty()) {
            EmptyStateView(
                kind = EmptyKind.Media,
                title = stringResource(R.string.player_no_match),
                hint = stringResource(R.string.player_no_match_hint),
                verticalPadding = 18.dp,
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(shown.size, key = { pos -> shown[pos] }) { pos ->
                val index = shown[pos]
                PlayerEpisodeRow(
                    index = index,
                    item = state.items[index],
                    selected = index == state.selected,
                    thumbUrlOf = thumbUrlOf,
                    onClick = { state.onPick(index) },
                )
            }
        }
    }
}

/** 面板标题行:15sp 加粗白字 + 36dp 关闭按钮(与 XML 版 panelMoreTitle 同尺寸)。 */
@Composable
internal fun LandHeader(
    title: String,
    onClose: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = TextStrong,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
        Box(
            Modifier
                // 关闭按钮点击区补到 40dp(原 36dp)
                .size(40.dp)
                .clip(RoundedCornerShape(percent = 50))
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.player_close_panel),
                tint = TextStrong,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** 选集行:序号 28dp + 封面 72×42dp + 名称两行 + 「播放中」标记,行高至少 56dp。 */
@Composable
internal fun PlayerEpisodeRow(
    index: Int,
    item: Pair<String, String>,
    selected: Boolean,
    thumbUrlOf: (String) -> String,
    onClick: () -> Unit,
) {
    // 文字色跟随主题(TextBody/TextDim 取自 playerGlass,深色播放器为白字、浅色主题为深色字):
    // 浅色横屏面板原沿用深色浮层的白字,序号与「播放中」在浅底上看不清。
    val colors = LocalLinNasColors.current
    val nameColor = if (selected) colors.primary else TextBody
    val indexColor = if (selected) colors.primary else TextDim
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = (index + 1).toString(),
            color = indexColor,
            fontSize = LinNasType.BODY_SMALL.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(28.dp),
        )
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundResource(R.drawable.bg_player_action)
                }
            },
            update = { view ->
                // 服务端 ffmpeg 抽帧;失败时留深色底,不闪白
                view.loadThumb(thumbUrlOf(item.first))
            },
            modifier = Modifier
                .padding(start = 8.dp)
                .size(width = 72.dp, height = 42.dp)
                .clip(RoundedCornerShape(10.dp)),
        )
        Text(
            text = item.second,
            color = nameColor,
            fontSize = LinNasType.BODY.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        if (selected) {
            Text(
                text = stringResource(R.string.player_now_playing),
                color = colors.primary,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}
/**
 * 竖屏选集底部抽屉(阶段3c):与横屏面板共用 [PlayerEpisodeRow],但底色跟随主题、
 * 顶部 20dp 圆角,对应原 `dialog_player_sheet.xml` + EpisodeAdapter 的视觉。
 *
 * 列表整体高度受屏幕 62% 约束并自行滚动,避免长列表把抽屉顶出屏幕。
 */
@Composable
fun PlayerEpisodesSheet(
    title: String,
    items: List<Pair<String, String>>,
    selected: Int,
    order: String,
    thumbUrlOf: (String) -> String,
    onPick: (Int) -> Unit,
    onToggleOrder: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
    bottomInsetPx: Int = 0,
    drag: SheetDragState? = null,
) {
    val colors = LocalLinNasColors.current
    val inset = with(LocalDensity.current) { bottomInsetPx.toDp() }
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val listState = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    val orderIdx = remember(items, order) { orderedEpisodeIndexes(items.size, order) }
    val shown = remember(items, query, order) {
        val hits = searchEpisodes(items, query).toSet()
        orderIdx.filter { it in hits }
    }
    LaunchedEffect(items, selected, order) {
        val pos = shown.indexOf(selected)
        if (pos >= 0) listState.scrollToItem(pos)
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(if (drag != null) Modifier.sheetDrag(drag) else Modifier)
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(colors.surface)
            .padding(bottom = 12.dp + inset),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (drag != null) {
            SheetDragHandle(drag)
        } else {
            Box(
                Modifier
                    .padding(top = 10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(colors.outline),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, top = 14.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            EpisodeOrderChip(order, onToggleOrder, modifier = Modifier.padding(end = 4.dp))
            Box(
                modifier = Modifier
                    // 关闭按钮点击区补到 40dp(原 36dp)
                    .size(40.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClick = onClose)
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.player_close),
                    tint = colors.text,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        EpisodeSearchField(query = query, onQuery = { query = it }, dark = false)
        if (shown.isEmpty()) {
            EmptyStateView(
                kind = EmptyKind.Media,
                title = stringResource(R.string.player_no_match),
                hint = stringResource(R.string.player_no_match_hint),
                verticalPadding = 18.dp,
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.heightIn(max = screenH * 0.52f),
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            items(shown.size, key = { pos -> shown[pos] }) { pos ->
                val index = shown[pos]
                PlayerEpisodeRow(
                    index = index,
                    item = items[index],
                    selected = index == selected,
                    thumbUrlOf = thumbUrlOf,
                    onClick = { onPick(index) },
                )
            }
        }
    }
}

/**
 * 竖屏详情页的选集列表(阶段3c):吃满父容器(原 `rv_episodes`,0dp + weight=1),
 * 自身滚动、打开时定位到正在播放的一集。
 */
@Composable
fun PlayerEpisodeList(
    items: List<Pair<String, String>>,
    selected: Int,
    order: String,
    thumbUrlOf: (String) -> String,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val orderIdx = remember(items, order) { orderedEpisodeIndexes(items.size, order) }
    LaunchedEffect(items, selected, order) {
        val pos = orderIdx.indexOf(selected)
        if (pos >= 0) listState.scrollToItem(pos)
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        items(orderIdx.size, key = { pos -> orderIdx[pos] }) { pos ->
            val index = orderIdx[pos]
            PlayerEpisodeRow(
                index = index,
                item = items[index],
                selected = index == selected,
                thumbUrlOf = thumbUrlOf,
                onClick = { onPick(index) },
            )
        }
    }
}