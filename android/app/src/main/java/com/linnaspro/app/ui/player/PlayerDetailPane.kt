package com.linnaspro.app.ui.player
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.annotation.StringRes
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 竖屏详情区的状态(C1b 阶段5)。
 *
 * 原先这块由 `activity_player.xml` 的 `contentScroll` + `episodeArea` 两段 XML 承载,
 * 控制器要拿 15 个 View 引用逐个 setText/setVisibility;现在只写状态,由 Compose 渲染。
 */
@Stable
class PlayerDetailState {
    /** 文件名(不带 n/N 前缀,与 1.8.60 的 tv_detail_title 一致)。 */
    var title by mutableStateOf("")
    /** 概要行:路径/大小/服务器。 */
    var meta by mutableStateOf("")
    /** 简介正文(buildIntroText 的结果)。 */
    var intro by mutableStateOf("")
    /** 简介是否展开;收起时详情区只留标题 + 折叠条 + 进度 + 操作行。 */
    var expanded by mutableStateOf(false)
    var positionMs by androidx.compose.runtime.mutableLongStateOf(0L)
    var durationMs by androidx.compose.runtime.mutableLongStateOf(0L)
    /** 设备支持画中画时才显示「画中画」卡(对应原 act_pip 的 visibility)。 */
    var showPip by mutableStateOf(false)
}

/** 概要行默认文案的词条(离线优先 / 自动连播 / 画中画)。 */
@StringRes
internal val DETAIL_META_RES = R.string.player_meta_line

/** 折叠条词条(展开 = 可点收起)。 */
@StringRes
internal fun detailToggleRes(expanded: Boolean): Int =
    if (expanded) R.string.player_detail_collapse else R.string.player_detail_expand

/** 选集标题词条:多集时带总数。 */
@StringRes
internal fun episodeHeaderRes(count: Int): Int =
    if (count <= 0) R.string.player_episodes else R.string.player_episodes_count

/** 选集标题文案(Compose 侧按当前语言渲染)。 */
@Composable
internal fun episodeHeaderText(count: Int): String =
    if (count <= 0) stringResource(R.string.player_episodes) else stringResource(R.string.player_episodes_count, count)

/**
 * 竖屏下方内容区:详情 + 选集两块。
 *
 * 高度规则与 1.8.57 起的行为一致(用户明确要求):**详情区高度按「收起态」量一次后冻结**,
 * 简介展开只让详情区内部滚动,选集区不位移、不闪动;详情区最高占 62%,最低 150dp。
 */
@Composable
fun PlayerContentPane(
    detail: PlayerDetailState,
    episodes: List<Pair<String, String>>,
    episodeIndex: Int,
    episodeOrder: String,
    thumbUrlOf: (String) -> String,
    onToggleOrder: () -> Unit,
    onToggleExpanded: () -> Unit,
    onSeekStart: () -> Unit,
    onSeekCommit: (Float) -> Unit,
    onSpeed: () -> Unit,
    onSubtitle: () -> Unit,
    onQuality: () -> Unit = {},
    onFilter: () -> Unit = {},
    onPip: () -> Unit,
    onMore: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    val hasEpisodes = episodes.isNotEmpty()
    BoxWithConstraints(modifier.fillMaxSize().background(colors.ink)) {
        val density = LocalDensity.current
        val minDetailPx = with(density) { 150.dp.roundToPx() }
        val maxDetailPx = with(density) { (maxHeight * 0.62f).roundToPx() }.coerceAtLeast(minDetailPx)
        var frozenPx by remember { mutableIntStateOf(0) }
        val scroll = rememberScrollState()

        Column(Modifier.fillMaxSize()) {
            val detailHeight = when {
                !hasEpisodes -> Modifier.weight(1f)
                frozenPx > 0 -> Modifier.height(with(density) { frozenPx.toDp() })
                else -> Modifier.heightIn(max = with(density) { maxDetailPx.toDp() })
            }
            Column(
                modifier = detailHeight
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        // 只在有选集时冻结(无选集时详情区占满,量到的是整屏高度,不能当分界)
                        if (hasEpisodes && frozenPx == 0) {
                            frozenPx = size.height.coerceIn(minDetailPx, maxDetailPx)
                        }
                    }
                    .verticalScroll(scroll)
                    .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 24.dp),
            ) {
                DetailItems(detail, onToggleExpanded, onSeekStart, onSeekCommit, onSpeed, onSubtitle, onQuality, onFilter, onPip, onMore)
            }
            if (hasEpisodes) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 24.dp),
                ) {
                    EpisodeHeaderRow(
                        count = episodes.size,
                        hasList = episodes.size > 1,
                        order = episodeOrder,
                        onToggleOrder = onToggleOrder,
                        onPrev = onPrev,
                        onNext = onNext,
                    )
                    PlayerEpisodeList(
                        items = episodes,
                        selected = episodeIndex,
                        order = episodeOrder,
                        thumbUrlOf = thumbUrlOf,
                        onPick = onPick,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailItems(
    detail: PlayerDetailState,
    onToggleExpanded: () -> Unit,
    onSeekStart: () -> Unit,
    onSeekCommit: (Float) -> Unit,
    onSpeed: () -> Unit,
    onSubtitle: () -> Unit,
    onQuality: () -> Unit,
    onFilter: () -> Unit,
    onPip: () -> Unit,
    onMore: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    Text(
        text = detail.title,
        color = colors.text,
        fontSize = LinNasType.SUBTITLE.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    // 折叠条:原 bg_player_row = 极淡白底(#0AFFFFFF)+ 圆角 12dp,保持同一观感
    Row(
        modifier = Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.outline.copy(alpha = 0.06f))
            .clickable(onClick = onToggleExpanded)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(detailToggleRes(detail.expanded)),
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.weight(1f),
        )
        Image(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = stringResource(R.string.player_intro_toggle),
            colorFilter = ColorFilter.tint(colors.textDim),
            modifier = Modifier
                .size(16.dp)
                .rotate(if (detail.expanded) -90f else 90f),
        )
    }
    if (detail.expanded) {
        Text(
            text = detail.meta.ifEmpty { stringResource(R.string.player_meta_line) },
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.padding(top = 6.dp),
        )
        Box(
            Modifier
                .padding(top = 12.dp)
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.outline),
        )
        Text(
            text = stringResource(R.string.player_intro),
            color = colors.text,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            text = detail.intro,
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    // 进度:12sp 时间 + 主题色进度条(横屏底栏是白字深底,这里跟随主题)
    Row(
        modifier = Modifier
            .padding(top = 14.dp)
            .fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatClock(detail.positionMs),
            color = colors.text,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.width(54.dp),
        )
        PlayerScrubber(
            fraction = if (detail.durationMs > 0) detail.positionMs.toFloat() / detail.durationMs else 0f,
            enabled = detail.durationMs > 0,
            onScrubStart = onSeekStart,
            onScrubChange = {},
            onScrubEnd = onSeekCommit,
            trackColor = colors.outline,
            playedColor = colors.primary,
            thumbColor = colors.primary,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
                .height(20.dp),
        )
        Text(
            text = formatClock(detail.durationMs),
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.width(54.dp),
            textAlign = TextAlign.End,
        )
    }
    // 操作行:倍速 / 字幕 / 画中画 / 更多(画中画仅设备支持时出现)
    Row(
        modifier = Modifier
            .padding(top = 16.dp)
            .fillMaxWidth(),
    ) {
        ActionCell(R.drawable.ic_player_speed, stringResource(R.string.player_speed), Modifier.weight(1f), onSpeed)
        ActionCell(R.drawable.ic_player_quality, stringResource(R.string.player_quality_title), Modifier.weight(1f).padding(start = 8.dp), onQuality)
        ActionCell(R.drawable.ic_player_filter, stringResource(R.string.player_filter_title), Modifier.weight(1f).padding(start = 8.dp), onFilter)
        ActionCell(R.drawable.ic_player_subtitle, stringResource(R.string.player_subtitle), Modifier.weight(1f).padding(start = 8.dp), onSubtitle)
        if (detail.showPip) {
            ActionCell(
                R.drawable.ic_player_pip,
                stringResource(R.string.player_pip),
                Modifier.weight(1f).padding(start = 8.dp),
                onPip,
                contentDescription = stringResource(R.string.player_pip_desc),
            )
        }
        ActionCell(R.drawable.ic_more, stringResource(R.string.player_more), Modifier.weight(1f).padding(start = 8.dp), onMore)
    }
}

@Composable
private fun ActionCell(iconRes: Int, label: String, modifier: Modifier, onClick: () -> Unit, contentDescription: String = label) {
    val colors = LocalLinNasColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceHigh)
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            colorFilter = ColorFilter.tint(colors.primary),
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun EpisodeHeaderRow(
    count: Int,
    hasList: Boolean,
    order: String,
    onToggleOrder: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .padding(top = 8.dp)
            .fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = episodeHeaderText(count),
            color = colors.text,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (hasList) {
            EpisodeOrderChip(order, onToggleOrder, modifier = Modifier.padding(end = 6.dp))
            EpisodeChip(stringResource(R.string.action_prev_episode), onPrev)
            EpisodeChip(stringResource(R.string.action_next_episode), onNext, Modifier.padding(start = 6.dp))
        }
    }
}

/** 原 `MaterialButton style="@style/ChipButton"`:描边胶囊 + 主色文字。 */
@Composable
private fun EpisodeChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    Text(
        text = text,
        color = colors.primary,
        fontSize = LinNasType.BODY_SMALL.sp,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
