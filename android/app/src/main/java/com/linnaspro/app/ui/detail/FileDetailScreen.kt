package com.linnaspro.app.ui.detail
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * V6 文件详情页(设计稿:96dp 大图标 + 名称 + 元信息 + 8 操作宫格 + 信息卡)。
 * 本屏只做展示与回调,所有副作用(重命名 / 移动 / 删除 / 播放 …)由 FileDetailActivity 执行。
 */
enum class DetailAction { Open, Download, Share, Favorite, Rename, Move, CopyPath, Delete }

@Stable
class FileDetailState {
    var name by mutableStateOf("")
    var vpath by mutableStateOf("")
    /** 形如「MP4 视频 · 2.6 GB」。 */
    var kindLine by mutableStateOf("")
    /** 分辨率 / 时长 / 修改时间等,一行一项。 */
    var metaLines by mutableStateOf(listOf<String>())
    var libName by mutableStateOf("")
    var readOnly by mutableStateOf(false)
    var favorite by mutableStateOf(false)
    var playable by mutableStateOf(false)
    var image by mutableStateOf(false)
    var loading by mutableStateOf(true)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileDetailScreen(
    state: FileDetailState,
    onBack: () -> Unit,
    onAction: (DetailAction) -> Unit,
) {
    val colors = LocalLinNasColors.current
    val gradA = lerp(colors.primary, Color.White, 0.10f)
    val gradB = lerp(colors.primary, colors.surfaceHigh, 0.62f)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.ink)
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                // 返回按钮点击区补到 40dp
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_back),
                    contentDescription = stringResource(R.string.action_back),
                    tint = colors.text,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.detail_title),
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(18.dp))
                .border(1.dp, colors.surfaceHigh, RoundedCornerShape(18.dp))
                .padding(15.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(gradA, gradB)), RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(
                            when {
                                state.image -> R.drawable.ic_image
                                state.playable -> R.drawable.ic_video
                                else -> R.drawable.ic_file
                            }
                        ),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(38.dp),
                    )
                }
                Spacer(modifier = Modifier.width(13.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.name.ifEmpty { "—" },
                        color = colors.text,
                        fontSize = LinNasType.SUBTITLE.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    state.metaLines.forEach { line ->
                        Text(
                            text = line,
                            color = colors.textDim,
                            fontSize = LinNasType.CAPTION.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            // 设计稿:8 个操作固定 4 列 × 2 行(等宽 weight,避免窄屏被挤成 3 行)
            val tiles = buildList {
                if (state.playable || state.image) add(DetailAction.Open to (if (state.playable) R.string.detail_play else R.string.detail_open))
                add(DetailAction.Download to R.string.detail_download)
                add(DetailAction.Share to R.string.detail_share)
                add(DetailAction.Favorite to if (state.favorite) R.string.detail_unfavorite else R.string.detail_favorite)
                if (!state.readOnly) add(DetailAction.Rename to R.string.detail_rename)
                if (!state.readOnly) add(DetailAction.Move to R.string.detail_move)
                add(DetailAction.CopyPath to R.string.detail_copy_path)
                if (!state.readOnly) add(DetailAction.Delete to R.string.detail_delete)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tiles.chunked(4).forEach { chunk ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        chunk.forEach { (action, label) ->
                            val danger = action == DetailAction.Delete
                            val icon = when (action) {
                                DetailAction.Open -> if (state.playable) R.drawable.ic_play else R.drawable.ic_image
                                DetailAction.Download -> R.drawable.ic_download
                                DetailAction.Share -> R.drawable.ic_iv_share
                                DetailAction.Favorite -> R.drawable.ic_star
                                DetailAction.Rename -> R.drawable.ic_edit
                                DetailAction.Move -> R.drawable.ic_folder
                                DetailAction.CopyPath -> R.drawable.ic_link
                                DetailAction.Delete -> R.drawable.ic_trash_bin
                            }
                            val tint = if (danger) colors.danger else colors.text
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surfaceHigh.copy(alpha = 0.55f))
                                    .clickable { onAction(action) }
                                    .padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Icon(
                                    painter = painterResource(icon),
                                    contentDescription = null,
                                    tint = tint,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(label),
                                    color = if (danger) colors.danger else colors.textDim,
                                    fontSize = LinNasType.CAPTION.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                        repeat(4 - chunk.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.detail_info),
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(18.dp))
                .border(1.dp, colors.surfaceHigh, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            InfoRow(stringResource(R.string.detail_location), state.libName.ifEmpty { "—" }, colors.textDim, colors.text)
            InfoRow(stringResource(R.string.detail_vpath), state.vpath, colors.textDim, colors.text)
        }

        if (state.readOnly) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.detail_readonly_note),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                lineHeight = 17.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, colors.surfaceHigh, RoundedCornerShape(14.dp))
                    .padding(12.dp),
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, labelColor: Color, valueColor: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = labelColor, fontSize = LinNasType.CAPTION.sp)
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = value,
            color = valueColor,
            fontSize = LinNasType.CAPTION.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(2f),
        )
    }
}
