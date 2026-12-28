@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

// 对话空间聊天页:消息行内部的附件 / 链接卡片 / 头像、发送中与失败重试行、底部输入区。
// 从 SpaceChatScreen.kt 拆出(2026-12-21,纯重构),可组合项由 private 放宽为 internal 供同包聊天页调用。
package com.linnaspro.app.ui.space

import com.linnaspro.app.DownloadMime
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import com.linnaspro.app.R
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.SpaceAttachment
import com.linnaspro.app.clearReply
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.copyAttachmentLink
import com.linnaspro.app.copyToClipboard
import com.linnaspro.app.currentReplyPreviewFor
import com.linnaspro.app.downloadAttachment
import com.linnaspro.app.fmtSize
import com.linnaspro.app.openImageAttachment
import com.linnaspro.app.openSpaceUrl
import com.linnaspro.app.pickLibrary
import com.linnaspro.app.retryPending
import com.linnaspro.app.sendText
import com.linnaspro.app.showAttachmentActions
import com.linnaspro.app.spaceAttachmentUrl
import com.linnaspro.app.toggleBurnMode

@Composable
internal fun SpaceAvatar(name: String, mine: Boolean, avatarUrl: String = "") {
    val lin = LocalLinNasColors.current
    Box(
        Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(50))
            .then(
                if (mine) {
                    Modifier.background(Brush.linearGradient(listOf(lin.primary, LinNasAccents.blue)), RoundedCornerShape(50))
                } else {
                    Modifier.background(lin.surfaceHigh, RoundedCornerShape(50))
                },
            )
            .border(1.dp, if (mine) lin.primary else lin.outline, RoundedCornerShape(50)),
        contentAlignment = Alignment.Center,
    ) {
        if (avatarUrl.isNotBlank()) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(28.dp),
                factory = { ctx ->
                    android.widget.ImageView(ctx).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    }
                },
                update = { iv ->
                    if (iv.tag != avatarUrl) {
                        iv.tag = avatarUrl
                        iv.load(avatarUrl)
                    }
                },
            )
        } else {
            Text(
                name.take(1).ifBlank { "·" },
                style = LinNasType.overline.copy(color = if (mine) lin.onPrimary else lin.primary),
            )
        }
    }
}

@Composable
internal fun SpaceProtoAttachment(a: SpaceActivity, att: SpaceAttachment, mine: Boolean) {
    val lin = LocalLinNasColors.current
    if (att.mime.startsWith("image/")) {
        Column(
            Modifier
                .width(150.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(lin.surface)
                .border(1.dp, lin.outline, RoundedCornerShape(13.dp))
                .combinedClickable(
                    onClick = { a.openImageAttachment(att) },
                    onLongClick = { a.showAttachmentActions(att) },
                ),
        ) {
            AndroidView(
                factory = { ctx ->
                    android.widget.ImageView(ctx).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        contentDescription = att.name
                    }
                },
                update = { iv ->
                    val url = a.client.spaceAttachmentUrl(att)
                    if (iv.tag != url) {
                        iv.tag = url
                        iv.load(url)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(RoundedCornerShape(9.dp)),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                SpaceIconButton(R.drawable.ic_download, stringResource(R.string.ui_download_to_phone), { a.downloadAttachment(att) }, tint = lin.textDim, buttonSize = 28.dp)
                SpaceIconButton(R.drawable.ic_file, stringResource(R.string.ui_save_to_library), { a.pickLibrary(att) }, tint = lin.textDim, buttonSize = 28.dp)
                SpaceIconButton(R.drawable.ic_link, stringResource(R.string.space_action_copy_link), { a.copyAttachmentLink(att) }, tint = lin.textDim, buttonSize = 28.dp)
            }
        }
    } else {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (mine) lin.onPrimary.copy(alpha = 0.16f) else lin.surfaceHigh)
                .combinedClickable(
                    onClick = { a.showAttachmentActions(att) },
                    onLongClick = { a.showAttachmentActions(att) },
                )
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (att.mime.startsWith("video/")) R.drawable.ic_video else R.drawable.ic_file),
                contentDescription = null,
                tint = if (mine) lin.onPrimary else lin.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(att.name, style = LinNasType.overline.copy(color = if (mine) lin.onPrimary else lin.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(a.fmtSize(att.size), style = LinNasType.overline.copy(color = if (mine) lin.onPrimary.copy(alpha = 0.75f) else lin.textDim))
            }
        }
    }
}

@Composable
internal fun SpaceLinkCard(url: String) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(lin.surfaceHigh)
            .border(1.dp, lin.outline, RoundedCornerShape(9.dp))
            .clickable { openSpaceUrl(url) }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_link), contentDescription = null, tint = lin.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(url, style = LinNasType.overline.copy(color = lin.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                url.substringAfter("//").substringBefore("/").ifBlank { stringResource(R.string.space_search_filter_link) },
                style = LinNasType.overline.copy(color = lin.textDim),
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun SpacePendingRow(a: SpaceActivity, p: SpaceActivity.PendingSend) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { a.retryPending(p) },
        horizontalAlignment = Alignment.End,
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(lin.surfaceHigh)
                .border(1.dp, lin.outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            if (p.text.isNotBlank()) {
                Text(p.text, style = LinNasType.bodySmall.copy(color = lin.text))
            }
            val name = p.attachment?.name ?: p.name
            if (name.isNotBlank()) Text(name, style = LinNasType.overline.copy(color = lin.textDim))
        }
        Text(stringResource(R.string.space_status_failed_retry), style = LinNasType.overline.copy(color = lin.danger))
    }
}

@Composable
internal fun SpaceSendingRow(text: String) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Text(
            text,
            style = LinNasType.bodySmall.copy(color = lin.onPrimary),
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(lin.primary.copy(alpha = 0.6f))
                .padding(horizontal = 12.dp, vertical = 9.dp),
        )
        Text(stringResource(R.string.space_status_sending), style = LinNasType.overline.copy(color = lin.textDim))
    }
}

// ---- 输入区 ----

@Composable
internal fun SpaceProtoComposer(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // 进入会话不自动弹键盘:只登记焦点入口,用户点输入框或点「回复」时再请求焦点。
        a.composerFocus = focus
    }
    val mentionQuery = spaceMentionQuery(a.inputText)
    val candidates = if (mentionQuery != null) {
        spaceMentionCandidates(
            mentionQuery,
            a.conversations.firstOrNull { it.id == a.activeConv }?.members?.map { it.name }.orEmpty(),
            a.peers.filterNot { it.self }.map { it.name },
        )
    } else emptyList()

    Column(
        Modifier
            .fillMaxWidth()
            .background(lin.surface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        if (isSensitiveDraft(a.inputText)) {
            // 与 Web 一致:这里只做风险提示,不提供「转入保险箱」这类没有真实落地的入口
            // (旧实现只清空草稿并弹提示,既丢内容又误导用户以为已安全保存)。
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(lin.danger.copy(alpha = 0.10f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.space_composer_sensitive),
                    style = LinNasType.overline.copy(color = lin.danger),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.space_storage_pill, a.dropDir.ifBlank { "Chat/my_device" }),
                style = LinNasType.overline.copy(color = lin.textDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(12.dp))
                    .background(lin.surfaceHigh)
                    .clickable { a.copyToClipboard(a.dropDir) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (a.replyTarget != null) {
                Spacer(Modifier.width(6.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(lin.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        a.currentReplyPreviewFor(a.replyTarget!!).take(40),
                        style = LinNasType.overline.copy(color = lin.primary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SpaceIconButton(R.drawable.ic_close, stringResource(R.string.action_cancel), { a.clearReply() }, tint = lin.primary, buttonSize = 20.dp)
                }
            }
        }
        if (candidates.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                candidates.forEach { name ->
                    Text(
                        "@$name",
                        style = LinNasType.overline.copy(color = lin.primary),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(lin.primary.copy(alpha = 0.12f))
                            .clickable { a.inputText = spaceApplyMention(a.inputText, name) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(lin.surfaceHigh)
                .border(1.dp, lin.outline, RoundedCornerShape(22.dp))
                .padding(horizontal = 5.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            SpaceIconButton(
                R.drawable.ic_upload,
                stringResource(R.string.space_upload_attachment),
                { a.pickFiles.launch(arrayOf("*/*")) },
                tint = lin.primary,
                modifier = Modifier.size(34.dp),
            )
            SpaceIconButton(
                R.drawable.ic_archive,
                stringResource(R.string.space_pick_archive),
                { a.pickFiles.launch(DownloadMime.ARCHIVE_PICKER_MIMES) },
                tint = lin.primary,
                modifier = Modifier.size(34.dp),
            )
            SpaceIconButton(
                R.drawable.ic_eye_off,
                stringResource(R.string.space_composer_burn),
                { a.toggleBurnMode() },
                tint = if (a.burnMode) LinNasAccents.amber else lin.textDim,
                modifier = Modifier.size(34.dp),
            )
            BasicTextField(
                value = a.inputText,
                onValueChange = { a.inputText = it },
                maxLines = 4,
                textStyle = LinNasType.bodySmall.copy(color = lin.text),
                cursorBrush = SolidColor(lin.primary),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 34.dp, max = 88.dp)
                    .padding(horizontal = 4.dp)
                    .focusRequester(focus),
                decorationBox = { inner ->
                    Box(Modifier.padding(vertical = 6.dp)) {
                        inner()
                        if (a.inputText.isEmpty()) {
                            Text(
                                stringResource(R.string.space_composer_hint_proto),
                                style = LinNasType.bodySmall.copy(color = lin.textDim),
                                maxLines = 1,
                            )
                        }
                    }
                },
            )
            val canSend = a.inputText.isNotBlank() && !a.sending
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(50))
                    .then(
                        if (canSend) {
                            Modifier.background(Brush.linearGradient(listOf(lin.primary, LinNasAccents.blue)), RoundedCornerShape(50))
                        } else {
                            Modifier.background(lin.surfaceHigh, RoundedCornerShape(50))
                        },
                    )
                    .clickable(enabled = canSend) { a.sendText() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_send),
                    contentDescription = stringResource(R.string.ui_send),
                    tint = if (canSend) lin.onPrimary else lin.textDim,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}