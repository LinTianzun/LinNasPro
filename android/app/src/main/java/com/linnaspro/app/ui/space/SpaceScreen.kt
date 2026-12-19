package com.linnaspro.app.ui.space

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.linnaspro.app.R
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.SpaceComposer
import com.linnaspro.app.bulkDownloadSelected
import com.linnaspro.app.clearReply
import com.linnaspro.app.closeSearch
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.copySelected
import com.linnaspro.app.currentReplyPreviewFor
import com.linnaspro.app.deleteSelected
import com.linnaspro.app.exitSelect
import com.linnaspro.app.forwardSelected
import com.linnaspro.app.openConversationSheet
import com.linnaspro.app.openSearch
import com.linnaspro.app.refreshFromUi
import com.linnaspro.app.render
import com.linnaspro.app.scheduleSearch
import com.linnaspro.app.showManage

/**
 * 对话空间整页骨架(Compose 迁移后):顶栏 / 搜索条 / 消息列表 / 上传进度 /
 * 多选操作条 / 引用条 / 输入区。全部状态来自 [SpaceActivity] 的 Compose 状态字段,
 * 数据与弹层逻辑仍在五个扩展文件里(SpaceMessageList / SpaceComposeSend /
 * SpaceSelectSearch / SpaceAttachmentOps / SpaceConversationFlows / SpaceFiles)。
 */
@Composable
internal fun SpaceScreen(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxSize()
            .background(lin.ink)
            .imePadding(),
    ) {
        SpaceTopBar(a)
        if (a.searchMode) {
            SpaceSearchBar(a)
        }
        HorizontalDivider(thickness = 1.dp, color = lin.outline)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            a.render(Modifier.fillMaxSize())
        }
        if (a.uploadName.isNotEmpty()) {
            SpaceUploadBar(a)
        }
        if (a.selecting) {
            SpaceSelectBar(a)
        }
        if (a.replyTarget != null) {
            SpaceReplyBar(a)
        }
        a.SpaceComposer()
    }
    if (a.filesOpen) {
        SpaceFilesSheet(a, onDismiss = { a.filesOpen = false })
    }
}

@Composable
private fun SpaceTopBar(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.action_back),
            style = LinNasType.bodySmall.copy(color = lin.primary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 160.dp)
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .clickable { a.finish() }
                .padding(horizontal = 8.dp, vertical = 10.dp),
        )
        // 会话头像:对齐 Web 三栏设计里的圆角首字母块,点击可切换会话。
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .background(lin.primary)
                .clickable { a.openConversationSheet() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                (a.convTitleText.ifBlank { stringResource(R.string.space_self_devices) }).take(1),
                style = LinNasType.bodySmall.copy(color = lin.onPrimary),
            )
        }
        Text(
            a.convTitleText.ifBlank { stringResource(R.string.space_self_devices) },
            style = LinNasType.title.copy(color = lin.text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp)
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .clickable { a.openConversationSheet() }
                .padding(vertical = 8.dp),
        )
        BarAction(stringResource(R.string.space_files_open)) { a.filesOpen = true }
        BarAction(stringResource(R.string.space_action_search)) { a.openSearch() }
        BarAction(stringResource(R.string.space_action_manage)) { a.showManage() }
        BarAction(stringResource(R.string.space_action_refresh)) { a.refreshFromUi() }
    }
}

/** 页头文字按钮:限宽 + 省略号,避免长文案把顶栏挤爆(LargeFont 约定)。 */
@Composable
private fun BarAction(text: String, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Text(
        text,
        style = LinNasType.bodySmall.copy(color = lin.primary),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = 160.dp)
            .clip(RoundedCornerShape(LinNasRadius.SM.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
    )
}

/** 搜索条:输入防抖查询逻辑在 [com.linnaspro.app.SpaceActivity.scheduleSearch]。 */
@Composable
private fun SpaceSearchBar(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpaceTextField(
            value = a.searchInput,
            onValueChange = { v ->
                a.searchInput = v
                a.scheduleSearch()
            },
            hint = stringResource(R.string.ui_search_messages_or_attachment_names),
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.action_cancel),
            style = LinNasType.bodySmall.copy(color = lin.primary),
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .clickable { a.closeSearch() }
                .padding(horizontal = 8.dp, vertical = 10.dp),
        )
    }
}

/** 上传进度行。 */
@Composable
private fun SpaceUploadBar(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            a.uploadLabel.ifBlank { stringResource(R.string.space_uploading, a.uploadName) },
            style = LinNasType.caption.copy(color = lin.textDim),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { a.uploadRatio.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = lin.primary,
            trackColor = lin.surfaceHigh,
        )
    }
}

/** 多选操作条:批量下载 / 转发 / 删除 / 复制 / 取消。 */
@Composable
private fun SpaceSelectBar(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.space_selected_count, a.selectedSeqs.size),
            style = LinNasType.bodySmall.copy(color = lin.text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
        )
        BarAction(stringResource(R.string.space_bulk_download)) { a.bulkDownloadSelected() }
        BarAction(stringResource(R.string.space_bulk_forward)) { a.forwardSelected() }
        BarAction(stringResource(R.string.space_bulk_delete)) { a.deleteSelected() }
        BarAction(stringResource(R.string.space_action_copy)) { a.copySelected() }
        BarAction(stringResource(R.string.action_cancel)) { a.exitSelect() }
    }
}

/** 共用输入框:surface 底 + outline 边,聚焦描边变主色;空值时叠 hint。 */
@Composable
internal fun SpaceTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Unspecified,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val lin = LocalLinNasColors.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(LinNasRadius.SM.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        maxLines = maxLines,
        textStyle = LinNasType.body.copy(color = lin.text),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        keyboardActions = keyboardActions,
        cursorBrush = SolidColor(lin.primary),
        decorationBox = { inner ->
            Box(
                Modifier
                    .background(lin.surface, shape)
                    .border(1.dp, if (focused) lin.primary else lin.outline, shape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                inner()
                if (value.isEmpty()) {
                    Text(
                        hint,
                        style = LinNasType.body.copy(color = lin.textDim),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        modifier = modifier.onFocusChanged { focused = it.isFocused },
    )
}

@Composable
private fun SpaceReplyBar(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    val target = a.replyTarget ?: return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            a.currentReplyPreviewFor(target),
            style = LinNasType.caption.copy(color = lin.textDim),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.action_cancel),
            style = LinNasType.bodySmall.copy(color = lin.primary),
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .clickable { a.clearReply() }
                .padding(horizontal = 8.dp, vertical = 8.dp),
        )
    }
}
