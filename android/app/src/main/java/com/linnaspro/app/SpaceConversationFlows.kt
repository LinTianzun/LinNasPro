package com.linnaspro.app

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.space.BulkOutcome
import com.linnaspro.app.ui.space.NewConvError
import com.linnaspro.app.ui.space.NewConvKind
import com.linnaspro.app.ui.space.SpaceConversation
import com.linnaspro.app.ui.space.SwitchRow
import com.linnaspro.app.ui.space.bulkPlan
import com.linnaspro.app.ui.space.conversationSubtitle
import com.linnaspro.app.ui.space.conversationTitle
import com.linnaspro.app.ui.space.newConversationMembers
import com.linnaspro.app.ui.space.peerDeviceSummary
import com.linnaspro.app.ui.space.recordOutcome
import com.linnaspro.app.ui.space.sortConversations
import com.linnaspro.app.ui.space.validateNewConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/*
 * 多会话 UI 流程(View 层)与消息多选批量下载。
 *
 * 纯逻辑分别在 ui/space/SpaceConversations.kt、ui/space/SpaceBulkOps.kt;
 * 本文件只做数据装载、弹层拼装与 Activity 生命周期调用。
 */

// ---- 会话列表 ----

/** 打开会话切换弹层:自会话置顶,其余按更新时间倒序;末尾给「新建会话」与「会话设置」。 */
internal fun SpaceActivity.openConversationSheet() {
    lifecycleScope.launch {
        val loaded = try {
            withContext(Dispatchers.IO) { client.spaceConversations() }
        } catch (e: Exception) {
            toast(getString(R.string.space_conv_load_failed, e.message ?: ""))
            emptyList()
        }
        conversations.clear()
        conversations.addAll(sortConversations(loaded))
        applyConvHeader()
        val selfLabel = getString(R.string.space_self_devices)
        val items = mutableListOf<ActionItem>()
        conversations.forEach { conv ->
            val parts = mutableListOf<String>()
            if (conv.unread > 0) parts.add(getString(R.string.space_conv_unread_count, conv.unread))
            val preview = conversationSubtitle(conv)
            if (preview.isNotBlank()) parts.add(preview)
            items += ActionItem(
                label = conversationTitle(conv, selfLabel),
                subtitle = parts.joinToString("  ").takeIf { it.isNotBlank() },
                onClick = { switchConversation(conv) },
            )
        }
        items += ActionItem(
            label = getString(R.string.action_new_conversation),
            onClick = { openNewConversationSheet() },
        )
        val active = conversations.firstOrNull { if (activeConv.isEmpty()) it.isSelf else it.id == activeConv }
        if (active != null && !active.isSelf) {
            items += ActionItem(
                label = getString(R.string.space_conversation_manage),
                onClick = { showConversationManage(active) },
            )
        }
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = getString(R.string.space_conversations_title),
                    items = items,
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }
}

/** 切换到某个会话:关掉旧实时流、重置游标与列表,再重新拉取并(自会话)重建 SSE。 */
internal fun SpaceActivity.switchConversation(conv: SpaceConversation) {
    if (conv.id == activeConv) {
        applyConvHeader()
        return
    }
    closeRealtime()
    exitSearch()
    exitSelect()
    clearReply()
    activeConv = conv.id
    convKind = conv.kind
    convTitleText = conversationTitle(conv, getString(R.string.space_self_devices))
    messages.clear()
    pending.clear()
    rowViews.clear()
    cursor = 0L
    reportedSeq = 0L
    loaded = false
    selectedSeqs.clear()
    applyConvHeader()
    render()
    lifecycleScope.launch {
        loadLatest()
        startSse()
    }
}

/** 退出/删除当前会话后回到自会话。 */
internal fun SpaceActivity.goHomeConversation() {
    val self = conversations.firstOrNull { it.isSelf }
    if (self != null) {
        switchConversation(self)
        return
    }
    closeRealtime()
    activeConv = ""
    convKind = SpaceConversation.SELF
    convTitleText = ""
    messages.clear()
    pending.clear()
    rowViews.clear()
    cursor = 0L
    reportedSeq = 0L
    loaded = false
    applyConvHeader()
    render()
    lifecycleScope.launch {
        loadLatest()
        startSse()
    }
}

internal fun SpaceActivity.applyConvHeader() {
    titleView.text = convTitleText.ifBlank { getString(R.string.space_self_devices) }
}

// ---- 新建会话 ----

/** 新建会话:按账号分组多选(账号即候选,设备作为副标题),单聊恰好 1 个、群聊至少 2 个。 */
internal fun SpaceActivity.openNewConversationSheet() {
    lifecycleScope.launch {
        val peers = try {
            withContext(Dispatchers.IO) { client.spacePeers() }
        } catch (e: Exception) {
            toast(getString(R.string.space_conv_load_failed, e.message ?: ""))
            return@launch
        }
        val candidates = peers.filter { !it.self }
        if (candidates.isEmpty()) {
            toast(getString(R.string.space_conv_no_peers))
            return@launch
        }
        val selected = linkedSetOf<String>()
        val directError = getString(R.string.space_conv_need_one)
        val groupError = getString(R.string.space_conv_need_two)
        val state = FormSheetState(
            title = getString(R.string.space_conv_new_title),
            segments = listOf(
                getString(R.string.space_conv_kind_direct),
                getString(R.string.space_conv_kind_group),
            ),
            selectedSegment = 0,
            fields = listOf(FormField(hint = getString(R.string.space_conv_group_title_hint))),
            extra = {
                Column(Modifier.fillMaxWidth()) {
                    candidates.forEach { peer ->
                        SwitchRow(
                            title = peer.name.ifBlank { peer.key },
                            subtitle = peerDeviceSummary(peer).takeIf { it.isNotBlank() },
                            checked = selected.contains(peer.key),
                            onCheckedChange = { checked ->
                                if (checked) selected.add(peer.key) else selected.remove(peer.key)
                            },
                        )
                    }
                }
            },
            validate = { _, segment ->
                val kind = if (segment == 0) NewConvKind.Direct else NewConvKind.Group
                when (validateNewConversation(kind, newConversationMembers(selected).size)) {
                    NewConvError.NeedExactlyOne -> directError
                    NewConvError.NeedAtLeastTwo -> groupError
                    null -> null
                }
            },
            actions = listOf(
                FormAction(getString(R.string.action_create), FormActionStyle.Primary) { values, segment ->
                    val kind = if (segment == 0) NewConvKind.Direct else NewConvKind.Group
                    val members = newConversationMembers(selected)
                    val title = values.firstOrNull().orEmpty().trim()
                    sheets.dismiss()
                    createConversation(kind, members, title)
                },
                FormAction(getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() },
            ),
        )
        sheets.show {
            FormSheet(state = state, onDismiss = { sheets.dismiss() })
        }
    }
}

internal fun SpaceActivity.createConversation(kind: NewConvKind, members: List<String>, title: String) {
    lifecycleScope.launch {
        try {
            val conv = withContext(Dispatchers.IO) {
                client.spaceCreateConversation(kind.wire, members, title)
            }
            val merged = sortConversations(conversations.filter { it.id != conv.id } + conv)
            conversations.clear()
            conversations.addAll(merged)
            toast(getString(R.string.space_conv_created))
            switchConversation(conv)
        } catch (e: Exception) {
            toast(getString(R.string.space_conv_create_failed, e.message ?: ""))
        }
    }
}

// ---- 会话管理(重命名 / 退出 / 删除) ----

internal fun SpaceActivity.showConversationManage(conv: SpaceConversation) {
    val selfLabel = getString(R.string.space_self_devices)
    val items = mutableListOf<ActionItem>()
    items += ActionItem(getString(R.string.action_rename)) { renameConversation(conv) }
    if (!conv.isSelf) {
        items += ActionItem(getString(R.string.space_conv_leave)) { leaveConversation(conv) }
    }
    if (conv.isGroup) {
        items += ActionItem(
            label = getString(R.string.space_conv_delete_title),
            destructive = true,
            iconRes = R.drawable.ic_trash_bin,
        ) { deleteConversation(conv) }
    }
    sheets.show {
        ActionSheet(
            state = ActionSheetState(title = conversationTitle(conv, selfLabel), items = items),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun SpaceActivity.renameConversation(conv: SpaceConversation) {
    sheets.show {
        FormSheet(
            state = FormSheetState(
                title = getString(R.string.space_conv_rename_title),
                fields = listOf(
                    FormField(hint = getString(R.string.space_conv_rename_hint), initial = conv.title),
                ),
                actions = listOf(
                    FormAction(getString(R.string.action_save), FormActionStyle.Primary) { values, _ ->
                        val title = values.firstOrNull().orEmpty().trim()
                        sheets.dismiss()
                        doRename(conv, title)
                    },
                    FormAction(getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() },
                ),
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

private fun SpaceActivity.doRename(conv: SpaceConversation, title: String) {
    lifecycleScope.launch {
        try {
            val updated = withContext(Dispatchers.IO) { client.spaceUpdateConversation(conv.id, title) }
            replaceConversation(updated)
            if (conv.id == activeConv || (updated.id == activeConv)) {
                convTitleText = conversationTitle(updated, getString(R.string.space_self_devices))
                applyConvHeader()
            }
            toast(getString(R.string.space_conv_renamed))
        } catch (e: Exception) {
            toast(getString(R.string.space_conv_rename_failed, e.message ?: ""))
        }
    }
}

internal fun SpaceActivity.leaveConversation(conv: SpaceConversation) {
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.space_conv_leave_title),
                subtitle = getString(R.string.space_conv_leave_subtitle),
                confirmLabel = getString(R.string.space_conv_leave),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
                onConfirm = {
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { client.spaceLeaveConversation(conv.id) }
                            conversations.removeAll { it.id == conv.id }
                            if (conv.id == activeConv) goHomeConversation() else render()
                            toast(getString(R.string.space_conv_leave_done))
                        } catch (e: Exception) {
                            toast(getString(R.string.space_conv_op_failed, e.message ?: ""))
                        }
                    }
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun SpaceActivity.deleteConversation(conv: SpaceConversation) {
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.space_conv_delete_title),
                subtitle = getString(R.string.space_conv_delete_subtitle),
                confirmLabel = getString(R.string.action_delete),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
                onConfirm = {
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { client.spaceDeleteConversation(conv.id) }
                            conversations.removeAll { it.id == conv.id }
                            if (conv.id == activeConv) goHomeConversation() else render()
                            toast(getString(R.string.space_conv_delete_done))
                        } catch (e: Exception) {
                            toast(getString(R.string.space_conv_op_failed, e.message ?: ""))
                        }
                    }
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

private fun SpaceActivity.replaceConversation(updated: SpaceConversation) {
    val merged = sortConversations(conversations.filter { it.id != updated.id } + updated)
    conversations.clear()
    conversations.addAll(merged)
}

// ---- 消息多选批量下载(顺序执行 / 逐个进度 / 结束汇总;失败不中断) ----

internal fun SpaceActivity.bulkDownloadSelected() {
    val picked = messages.filter { it.seq in selectedSeqs }
    val plan = bulkPlan(picked)
    if (plan.isEmpty) {
        toast(getString(R.string.space_bulk_nothing))
        return
    }
    val items = plan.items
    exitSelect()
    lifecycleScope.launch {
        progressRow.visibility = View.VISIBLE
        var outcome = BulkOutcome(0, 0)
        items.forEachIndexed { index, a ->
            progressText.text = getString(R.string.space_bulk_downloading, index + 1, items.size, a.name)
            progressBar.progress = ((index.toFloat() / items.size) * 1000).toInt()
            val ok = withContext(Dispatchers.IO) {
                try {
                    saveAttachmentToDownloads(a) { fraction ->
                        runOnUiThread {
                            val overall = (index + fraction) / items.size
                            progressBar.progress = (overall * 1000).toInt().coerceIn(0, 1000)
                        }
                    }
                    true
                } catch (_: Exception) {
                    false
                }
            }
            outcome = recordOutcome(outcome, ok)
        }
        hideProgress()
        toast(getString(R.string.space_bulk_summary, outcome.success, outcome.failed))
    }
}

/**
 * 把单个附件写入公共 Downloads。API 29+ 走 MediaStore(失败删除半成品再抛出),
 * 更低版本交给系统 DownloadManager。
 */
private fun SpaceActivity.saveAttachmentToDownloads(a: SpaceAttachment, onFraction: (Float) -> Unit) {
    val name = a.name.ifBlank { "attachment" }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, a.mime.ifBlank { "application/octet-stream" })
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/LinNasPro")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("insert failed")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                client.spaceDownloadAttachmentTo(a.id, a.url, out) { read, total ->
                    if (total > 0) onFraction((read.toFloat() / total).coerceIn(0f, 1f))
                }
            } ?: throw IOException("open failed")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            onFraction(1f)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    } else {
        Downloads.enqueue(this, a.url.ifBlank { client.spaceAttachmentUrl(a.id, true) }, name, "LinNasPro")
        onFraction(1f)
    }
}
