@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.linnaspro.app.ui.space

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.R
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.SpaceMessage
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.fetchAllFilesPaged
import com.linnaspro.app.isPlayable
import com.linnaspro.app.openExternally
import com.linnaspro.app.playAttachment
import com.linnaspro.app.showAttachmentActions
import com.linnaspro.app.spaceAttachmentThumbUrl
import com.linnaspro.app.spaceAttachmentUrl
import com.linnaspro.app.ui.loadThumb
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 文件弹层状态:加载中 / 全量消息。 */
internal data class SpaceFilesUiState(
    val loading: Boolean = true,
    val messages: List<SpaceMessage> = emptyList(),
)

/**
 * 「文件」聚合弹层:把会话内所有附件按 图片/视频/文档/其他 分组列出,
 * 点行预览/播放,「更多」进入下载/保存。数据来自分页消息接口(向前翻页取全量)。
 */
@Composable
internal fun SpaceFilesSheet(
    activity: SpaceActivity,
    onDismiss: () -> Unit,
) {
    var state by remember { mutableStateOf(SpaceFilesUiState()) }
    LaunchedEffect(Unit) {
        val loaded = try {
            withContext(Dispatchers.IO) { activity.fetchAllFilesPaged() }
        } catch (e: Exception) {
            activity.toast(activity.getString(R.string.space_files_load_failed))
            emptyList()
        }
        state = SpaceFilesUiState(loading = false, messages = loaded)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        SpaceFilesPanel(state = state, activity = activity, onDismiss = onDismiss)
    }
}

@Composable
private fun SpaceFilesPanel(
    state: SpaceFilesUiState,
    activity: SpaceActivity,
    onDismiss: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    val groups = groupSpaceFiles(collectSpaceFileEntries(state.messages))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(LinNasRadius.LG.dp))
            .background(lin.surface)
            .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.space_files_title) +
                    if (state.loading) "" else " (" + groups.sumOf { it.items.size } + ")",
                style = LinNasType.title.copy(color = lin.text),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.space_files_close),
                tint = lin.textDim,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                    .clickable { onDismiss() }
                    .padding(8.dp),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .height(460.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            when {
                state.loading -> Text(
                    stringResource(R.string.space_files_loading),
                    style = LinNasType.caption.copy(color = lin.textDim),
                )
                groups.isEmpty() -> Text(
                    stringResource(R.string.space_files_empty),
                    style = LinNasType.caption.copy(color = lin.textDim),
                )
                else -> groups.forEach { group ->
                    Text(
                        text = spaceFileGroupLabel(group.kind) + " · " + group.items.size,
                        style = LinNasType.caption.copy(color = lin.text, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                    )
                    group.items.forEach { entry -> SpaceFileRow(activity, entry) }
                }
            }
        }
    }
}

@Composable
private fun spaceFileGroupLabel(kind: SpaceFileKind): String = stringResource(
    when (kind) {
        SpaceFileKind.IMAGE -> R.string.space_files_group_image
        SpaceFileKind.VIDEO -> R.string.space_files_group_video
        SpaceFileKind.DOC -> R.string.space_files_group_doc
        SpaceFileKind.OTHER -> R.string.space_files_group_other
    },
)

/** 构建一行:缩略图 + 名称/大小/时间/发送者,点行预览,点「更多」进入下载/保存。 */
@Composable
private fun SpaceFileRow(
    activity: SpaceActivity,
    entry: SpaceFileEntry,
) {
    val lin = LocalLinNasColors.current
    val a = entry.attachment
    val kind = fileKindOf(a.name, a.mime)
    val thumbUrl = if (kind == SpaceFileKind.IMAGE) {
        activity.client.spaceAttachmentUrl(a)
    } else {
        activity.client.spaceAttachmentThumbUrl(a)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinNasRadius.SM.dp))
            .combinedClickable(
                onClick = { if (activity.isPlayable(a)) activity.playAttachment(a) else activity.openExternally(a) },
                onLongClick = { activity.showAttachmentActions(a) },
            )
            .padding(vertical = 6.dp),
    ) {
        Box(Modifier.size(44.dp)) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        contentDescription = a.name
                    }
                },
                update = { iv ->
                    iv.loadThumb(thumbUrl) {
                        placeholder(R.drawable.ic_file)
                        error(R.drawable.ic_file)
                    }
                },
                modifier = Modifier.size(44.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                a.name,
                style = LinNasType.caption.copy(color = lin.text),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatFileSize(a.size) + " · " + spaceFileTimeFmt.format(Date(entry.created * 1000)),
                style = LinNasType.overline.copy(color = lin.textDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val who = listOf(entry.sender, entry.deviceName).filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { stringResource(R.string.space_files_unknown_sender) }
            Text(
                who,
                style = LinNasType.overline.copy(color = lin.textDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_more),
            contentDescription = stringResource(R.string.ui_attachment_actions),
            tint = lin.textDim,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .clickable { activity.showAttachmentActions(a) }
                .padding(8.dp),
        )
    }
}

private val spaceFileTimeFmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
