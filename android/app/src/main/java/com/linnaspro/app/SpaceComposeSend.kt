package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.space.SpaceConversation
import com.linnaspro.app.ui.space.SpaceTextField
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 发送链路(文本 / 附件 / 重试)+ SSE 实时通道 + 前台同步。UI 为输入区 [SpaceComposer]。
 */
internal fun SpaceActivity.sendText() {
    if (selecting) exitSelect()
    val text = inputText.trim()
    if (text.isEmpty() || sending) return
    // 原型里的 /status /backup /share 只回本地提示,不写入消息表。
    if (handleSpaceSlash(text)) {
        inputText = ""
        clearReply()
        return
    }
    val replyTo = replyTarget?.seq ?: 0L
    val replyPreview = currentReplyPreview()
    val clientId = UUID.randomUUID().toString()
    sending = true
    sendingPreview = text
    lifecycleScope.launch {
        try {
            val m = withContext(Dispatchers.IO) {
                client.spaceSend(text, clientId = clientId, replyTo = replyTo, conv = activeConv)
            }
            sentSeqs.add(m.seq)
            if (burnMode) burnSeqs.add(m.seq)
            inputText = ""
            clearReply()
            merge(listOf(m))
            cursor = maxOf(cursor, m.seq)
            reportRead()
        } catch (e: Exception) {
            // 保留失败条目,点击可用同一 clientId 重试(服务端幂等)。
            pending = pending + SpaceActivity.PendingSend(text, clientId, replyTo, replyPreview)
            inputText = ""
            clearReply()
            toast(getString(R.string.ui_send_failed_kept_in_the))
        } finally {
            sending = false
            sendingPreview = ""
        }
    }
}

internal suspend fun SpaceActivity.uploadOne(uri: Uri) {
    val prepared = try {
        prepare(uri)
    } catch (e: Exception) {
        toast(getString(R.string.space_read_file_failed, ErrorText.reason(applicationContext, e)))
        return
    }
    val text = inputText.trim()
    val replyTo = replyTarget?.seq ?: 0L
    val replyPreview = currentReplyPreview()
    val clientId = UUID.randomUUID().toString()
    sendingPreview = text.ifBlank { prepared.name }
    showProgress(prepared.name, 0f)
    var att: SpaceAttachment? = null
    try {
        val uploaded = withContext(Dispatchers.IO) {
            client.spaceUpload(
                streamFactory = prepared.open,
                size = prepared.size,
                name = prepared.name,
                mime = prepared.mime,
                onProgress = { sent ->
                    val ratio = if (prepared.size > 0) sent.toFloat() / prepared.size else 1f
                    runOnUiThread { showProgress(prepared.name, ratio) }
                },
            )
        }
        att = uploaded
        val m = withContext(Dispatchers.IO) {
            client.spaceSend(text, listOf(uploaded.id), clientId, replyTo, conv = activeConv)
        }
        sentSeqs.add(m.seq)
        if (burnMode) burnSeqs.add(m.seq)
        inputText = ""
        clearReply()
        merge(listOf(m))
        cursor = maxOf(cursor, m.seq)
        reportRead()
    } catch (e: Exception) {
        pending = pending + SpaceActivity.PendingSend(
            text = text,
            clientId = clientId,
            replyTo = replyTo,
            replyPreview = replyPreview,
            attachment = att,
            sourceUri = if (att == null) uri else null,
            mime = prepared.mime,
            name = prepared.name,
        )
        inputText = ""
        clearReply()
        toast(getString(R.string.ui_send_failed_kept_in_the))
    } finally {
        prepared.cleanup()
        hideProgress()
        sendingPreview = ""
    }
}

/** 重试发送失败条目:附件已上传时直接重发,否则按原 URI 重新上传。 */
internal fun SpaceActivity.retryPending(p: SpaceActivity.PendingSend) {
    if (sending) return
    sending = true
    sendingPreview = p.text.ifBlank { p.name }
    lifecycleScope.launch {
        try {
            var att = p.attachment
            if (att == null && p.sourceUri != null) {
                val prepared = prepare(p.sourceUri)
                showProgress(prepared.name, 0f)
                try {
                    att = withContext(Dispatchers.IO) {
                        client.spaceUpload(
                            streamFactory = prepared.open,
                            size = prepared.size,
                            name = prepared.name,
                            mime = p.mime.ifBlank { prepared.mime },
                            onProgress = { sent ->
                                val ratio = if (prepared.size > 0) sent.toFloat() / prepared.size else 1f
                                runOnUiThread { showProgress(prepared.name, ratio) }
                            },
                        )
                    }
                    p.attachment = att
                } finally {
                    prepared.cleanup()
                }
            }
            val ids = listOfNotNull(att?.id?.takeIf { it.isNotBlank() })
            val m = withContext(Dispatchers.IO) {
                client.spaceSend(p.text, ids, p.clientId, p.replyTo, conv = activeConv)
            }
            sentSeqs.add(m.seq)
            pending = pending.filterNot { it === p }
            merge(listOf(m))
            cursor = maxOf(cursor, m.seq)
            reportRead()
        } catch (e: Exception) {
            toast(getString(R.string.space_retry_failed, ErrorText.reason(applicationContext, e)))
        } finally {
            hideProgress()
            sending = false
            sendingPreview = ""
        }
    }
}

/** SAF 的 SIZE 可能拿不到:此时先落到缓存文件,保证分块上传有明确总长度。 */
internal fun SpaceActivity.prepare(uri: Uri): SpaceActivity.Prepared {
    val name = queryName(uri)
    val mime = contentResolver.getType(uri) ?: "application/octet-stream"
    val known = querySize(uri)
    if (known != null) {
        return SpaceActivity.Prepared(name, known, mime, {
            contentResolver.openInputStream(uri) ?: throw IOException(getString(R.string.ui_couldn_t_read_the_file))
        }, {})
    }
    val tmp = java.io.File(cacheDir, "space-${System.currentTimeMillis()}-${name.replace('/', '_')}")
    contentResolver.openInputStream(uri)?.use { input ->
        tmp.outputStream().use { out -> input.copyTo(out) }
    } ?: throw IOException(getString(R.string.ui_couldn_t_read_the_file))
    return SpaceActivity.Prepared(name, tmp.length(), mime, { tmp.inputStream() }, { tmp.delete() })
}

internal fun SpaceActivity.queryName(uri: Uri): String {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && !c.isNull(i)) {
                val n = c.getString(i).trim()
                if (n.isNotEmpty()) return n
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: getString(R.string.ui_attachment_2)
}

internal fun SpaceActivity.querySize(uri: Uri): Long? {
    contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (i >= 0 && !c.isNull(i)) return c.getLong(i).coerceAtLeast(0)
        }
    }
    contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
        if (afd.length >= 0) return afd.length
    }
    return null
}

/** 首屏加载完成后建立 SSE;失败或断开时由前台轮询兜底。 */
internal fun SpaceActivity.startSse() {
    if (sse != null || isFinishing || isDestroyed) return
    // 多会话下仅自会话走 SSE(服务端事件流以会话为维度);其余会话靠前台轮询补齐。
    if (convKind != SpaceConversation.SELF) {
        sseActive = false
        return
    }
    val gen = ++sseGeneration
    sseActive = true
    sse = client.spaceSubscribe(
        after = cursor,
        onEvent = { type, seq ->
            runOnUiThread {
                if (gen != sseGeneration || isFinishing || isDestroyed) return@runOnUiThread
                when (type) {
                    "delete" -> {
                        if (messages.any { it.seq == seq }) {
                            messages = messages.filterNot { it.seq == seq }
                            if (replyTarget?.seq == seq) clearReply()
                        }
                    }
                    "message", "catchup" -> lifecycleScope.launch { pull() }
                }
            }
        },
        onClosed = {
            runOnUiThread {
                if (gen == sseGeneration) {
                    sse = null
                    sseActive = false
                }
            }
        },
    )
}

/** 关闭 SSE 订阅;递增代号让旧连接的回调失效。 */
internal fun SpaceActivity.closeRealtime() {
    sseGeneration++
    sse?.close()
    sse = null
    sseActive = false
}

internal suspend fun SpaceActivity.reportRead() {
    val seq = cursor
    if (seq <= 0 || seq <= reportedSeq) return
    try {
        withContext(Dispatchers.IO) { client.spaceMarkRead(seq, conv = activeConv) }
        reportedSeq = maxOf(reportedSeq, seq)
    } catch (_: Exception) {
        // 已读上报失败不影响收发,下一轮前台同步继续尝试。
    }
}

internal suspend fun SpaceActivity.loadLatest() {
    try {
        val r = withContext(Dispatchers.IO) { client.spaceMessages(limit = 50, conv = activeConv) }
        messages = r.messages
        cursor = maxOf(r.latest, r.messages.maxOfOrNull { it.seq } ?: 0L)
        loaded = true
        reportRead()
    } catch (e: Exception) {
        toast(getString(R.string.space_load_failed, ErrorText.reason(applicationContext, e)))
    }
}

internal suspend fun SpaceActivity.pull() {
    if (!loaded || sending || pulling) return
    pulling = true
    try {
        val r = withContext(Dispatchers.IO) { client.spaceMessages(after = cursor, limit = 50, conv = activeConv) }
        if (r.messages.isNotEmpty()) {
            merge(r.messages)
            cursor = maxOf(cursor, r.latest, r.messages.maxOf { it.seq })
        } else if (r.latest > cursor) {
            cursor = r.latest
        }
        reportRead()
    } catch (_: Exception) {
        // 网络暂时不可用:保留当前列表,下一轮轮询/推送继续补。
    } finally {
        pulling = false
    }
}

internal fun SpaceActivity.merge(incoming: List<SpaceMessage>) {
    if (incoming.isEmpty()) return
    val map = messages.associateBy { it.seq }.toMutableMap()
    incoming.forEach { map[it.seq] = it }
    messages = map.values.sortedBy { it.seq }
}

/** 顶栏「刷新」:立即补一轮前台拉取(SSE 正常时也能拉到遗漏)。 */
internal fun SpaceActivity.refreshFromUi() {
    lifecycleScope.launch { pull() }
}

/** 输入区:附件入口 + 文本框 + 发送键。 */
@Composable
internal fun SpaceActivity.SpaceComposer() {
    val lin = LocalLinNasColors.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // 进入会话不自动弹键盘:只登记焦点入口,需要时(如点「回复」)由调用方 requestFocus。
        composerFocus = focus
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Icon(
            painterResource(R.drawable.ic_upload),
            contentDescription = stringResource(R.string.space_upload_attachment),
            tint = lin.primary,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .clickable { pickFiles.launch(arrayOf("*/*")) }
                .padding(6.dp),
        )
        // 压缩包 / APK 快捷入口:部分 ROM 的文件选择器在 */* 下仍会把安装包收进二级菜单,
        // 这里显式带上压缩包与 APK 的 MIME 过滤,一点直达。
        Icon(
            painterResource(R.drawable.ic_archive),
            contentDescription = stringResource(R.string.space_pick_archive),
            tint = lin.primary,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .clickable { pickFiles.launch(DownloadMime.ARCHIVE_PICKER_MIMES) }
                .padding(6.dp),
        )
        // 相册多选:系统照片选择器,一次可挑多张图片直发对话空间。
        Icon(
            painterResource(R.drawable.ic_image),
            contentDescription = stringResource(R.string.space_pick_images),
            tint = lin.primary,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(LinNasRadius.SM.dp))
                .clickable { pickVisual.launch(androidx.activity.result.PickVisualMediaRequest(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                .padding(6.dp),
        )
        SpaceTextField(
            value = inputText,
            onValueChange = { inputText = it },
            hint = stringResource(R.string.space_input_hint),
            maxLines = 4,
            modifier = Modifier
                .focusRequester(focus)
                .weight(1f)
                .padding(horizontal = 8.dp)
                .heightIn(min = 44.dp),
        )
        val canSend = inputText.isNotBlank() && !sending
        val sendFg = if (canSend) lin.onPrimary else lin.onPrimary.copy(alpha = 0.6f)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(LinNasRadius.MD.dp))
                .background(lin.primary)
                .clickable(enabled = canSend) { sendText() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_send),
                contentDescription = null,
                tint = sendFg,
                modifier = Modifier.size(15.dp),
            )
            Text(
                stringResource(R.string.ui_send),
                style = LinNasType.body.copy(color = sendFg),
                maxLines = 1,
            )
        }
    }
}
