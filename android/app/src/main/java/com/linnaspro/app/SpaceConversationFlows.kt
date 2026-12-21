package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import com.linnaspro.app.ui.space.NewConvError
import com.linnaspro.app.ui.space.NewConvKind
import com.linnaspro.app.ui.space.SheetGroupLabel
import com.linnaspro.app.ui.space.SpaceConversation
import com.linnaspro.app.ui.space.SpaceScreenRoute
import com.linnaspro.app.ui.space.SwitchRow
import com.linnaspro.app.ui.space.bulkPlan
import com.linnaspro.app.ui.space.bulkSelectedSeqs
import com.linnaspro.app.ui.space.bulkZipFileName
import com.linnaspro.app.ui.space.deviceMemberKey
import com.linnaspro.app.ui.space.conversationSubtitle
import com.linnaspro.app.ui.space.conversationTitle
import com.linnaspro.app.ui.space.newConversationMembers
import com.linnaspro.app.ui.space.peerDeviceSummary
import com.linnaspro.app.ui.space.pickDefaultConv
import com.linnaspro.app.ui.space.sortConversations
import com.linnaspro.app.ui.space.validateNewConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/*
 * 多会话 UI 流程(Compose 迁移后:只改状态)与消息多选批量下载。
 *
 * 纯逻辑分别在 ui/space/SpaceConversations.kt、ui/space/SpaceBulkOps.kt;
 * 本文件只做数据装载、弹层拼装与 Activity 生命周期调用。
 */

// ---- 会话列表 ----

/**
 * 进入对话空间时默认打开最近活跃的会话(而非固定 self)。
 * 只在尚未选定会话(activeConv 为空)时生效,避免覆盖用户后续选择;
 * 只设置会话元信息、不触发加载,由调用方随后统一 loadLatest,避免重复拉流。
 * 拉取失败时静默回落 self。
 */
internal suspend fun SpaceActivity.bootstrapDefaultConversation() {
    if (activeConv.isNotEmpty()) return
    val loaded = try {
        withContext(Dispatchers.IO) { client.spaceConversations() }
    } catch (e: Exception) {
        emptyList<SpaceConversation>()
    }
    if (loaded.isEmpty()) return
    conversations = sortConversations(loaded)
    val target = pickDefaultConv(conversations) ?: return
    if (target.isSelf) return
    activeConv = target.id
    convKind = target.kind
    convTitleText = conversationTitle(target, getString(R.string.space_self_devices))
}

/** 打开会话切换弹层:自会话置顶,其余按更新时间倒序;末尾给「新建会话」与「会话设置」。 */
internal fun SpaceActivity.openConversationSheet() {
    lifecycleScope.launch {
        val loaded = try {
            withContext(Dispatchers.IO) { client.spaceConversations() }
        } catch (e: Exception) {
            toast(getString(R.string.space_conv_load_failed, ErrorText.reason(applicationContext, e)))
            emptyList()
        }
        conversations = sortConversations(loaded)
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
        if (active != null) {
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
    if (conv.id == activeConv) return
    closeRealtime()
    exitSearch()
    exitSelect()
    clearReply()
    activeConv = conv.id
    convKind = conv.kind
    convTitleText = conversationTitle(conv, getString(R.string.space_self_devices))
    messages = emptyList()
    pending = emptyList()
    cursor = 0L
    reportedSeq = 0L
    loaded = false
    selectedSeqs = emptySet()
    pendingRevealSeq = 0L
    lifecycleScope.launch {
        loadLatest()
        startSse()
    }
}

/** 退出/删除当前会话后回到自会话。 */
internal fun SpaceActivity.goHomeConversation() {
    route = SpaceScreenRoute.HOME
    val self = conversations.firstOrNull { it.isSelf }
    if (self != null) {
        switchConversation(self)
        return
    }
    closeRealtime()
    activeConv = ""
    convKind = SpaceConversation.SELF
    convTitleText = ""
    messages = emptyList()
    pending = emptyList()
    cursor = 0L
    reportedSeq = 0L
    loaded = false
    lifecycleScope.launch {
        loadLatest()
        startSse()
    }
}

// ---- 新建会话 ----

/** 新建会话:按账号分组多选(账号即候选,设备作为副标题),单聊恰好 1 个、群聊至少 2 个。 */
internal fun SpaceActivity.openNewConversationSheet() {
    lifecycleScope.launch {
        val peers = try {
            withContext(Dispatchers.IO) { client.spacePeers() }
        } catch (e: Exception) {
            toast(getString(R.string.space_conv_load_failed, ErrorText.reason(applicationContext, e)))
            return@launch
        }
        // 「账号」= 其他账号(成员值即账号 key);「我的设备」= 本账号下的各台设备(成员值 dev:<account>:<deviceId>)。
        val selfAccount = peers.firstOrNull { it.self }
        val otherAccounts = peers.filter { !it.self && it.key.isNotBlank() }
        val myDevices = selfAccount?.devices.orEmpty().filter { it.id.isNotBlank() }
        if (otherAccounts.isEmpty() && myDevices.isEmpty()) {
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
                    if (otherAccounts.isNotEmpty()) {
                        SheetGroupLabel(getString(R.string.space_conv_group_accounts))
                        otherAccounts.forEach { peer ->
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
                    if (selfAccount != null && myDevices.isNotEmpty()) {
                        SheetGroupLabel(getString(R.string.space_self_devices))
                        myDevices.forEach { device ->
                            val member = deviceMemberKey(selfAccount.key, device.id)
                            SwitchRow(
                                title = device.name.ifBlank { device.id },
                                subtitle = device.platform.ifBlank { device.id },
                                checked = selected.contains(member),
                                onCheckedChange = { checked ->
                                    if (checked) selected.add(member) else selected.remove(member)
                                },
                            )
                        }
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
            conversations = sortConversations(conversations.filter { it.id != conv.id } + conv)
            toast(getString(R.string.space_conv_created))
            openChatFromHome(conv)
        } catch (e: Exception) {
            toast(getString(R.string.space_conv_create_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

// ---- 会话管理(重命名 / 退出 / 删除) ----

internal fun SpaceActivity.showConversationManage(conv: SpaceConversation) {
    val selfLabel = getString(R.string.space_self_devices)
    val items = mutableListOf<ActionItem>()
    items += ActionItem(
        getString(if (conv.pinned) R.string.space_conv_unpin else R.string.space_conv_pin),
    ) { toggleConvPin(conv) }
    items += ActionItem(getString(R.string.space_conv_mark_unread)) { markConvUnread(conv) }
    if (!conv.isSelf) {
        items += ActionItem(getString(R.string.action_rename)) { renameConversation(conv) }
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

internal fun SpaceActivity.toggleConvPin(conv: SpaceConversation) {
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.spaceConvFlags(conv.id, pinned = !conv.pinned) }
            conversations = conversations.map { if (it.id == conv.id) it.copy(pinned = !conv.pinned) else it }
            toast(getString(if (conv.pinned) R.string.space_unpin_done else R.string.space_conv_pin))
        } catch (e: Exception) { toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e))) }
    }
}

internal fun SpaceActivity.markConvUnread(conv: SpaceConversation) {
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.spaceConvFlags(conv.id, unread = true) }
            conversations = conversations.map { if (it.id == conv.id) it.copy(unread = 1) else it }
            toast(getString(R.string.space_conv_mark_unread))
        } catch (e: Exception) { toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e))) }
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
            if (conv.id == activeConv || updated.id == activeConv) {
                convTitleText = conversationTitle(updated, getString(R.string.space_self_devices))
            }
            toast(getString(R.string.space_conv_renamed))
        } catch (e: Exception) {
            toast(getString(R.string.space_conv_rename_failed, ErrorText.reason(applicationContext, e)))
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
                            conversations = conversations.filterNot { it.id == conv.id }
                            if (conv.id == activeConv) goHomeConversation()
                            toast(getString(R.string.space_conv_leave_done))
                        } catch (e: Exception) {
                            toast(getString(R.string.space_conv_op_failed, ErrorText.reason(applicationContext, e)))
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
                            conversations = conversations.filterNot { it.id == conv.id }
                            if (conv.id == activeConv) goHomeConversation()
                            toast(getString(R.string.space_conv_delete_done))
                        } catch (e: Exception) {
                            toast(getString(R.string.space_conv_op_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

private fun SpaceActivity.replaceConversation(updated: SpaceConversation) {
    conversations = sortConversations(conversations.filter { it.id != updated.id } + updated)
}

// ---- 消息多选批量下载(顺序执行 / 逐个进度 / 结束汇总;失败不中断) ----

internal fun SpaceActivity.bulkDownloadSelected() {
    val picked = messages.filter { it.seq in selectedSeqs }
    if (bulkPlan(picked).isEmpty) {
        toast(getString(R.string.space_bulk_nothing))
        return
    }
    val seqs = bulkSelectedSeqs(messages, selectedSeqs)
    val label = convTitleText.ifBlank { getString(R.string.space_self_devices) }
    val name = bulkZipFileName(label, seqs.size, System.currentTimeMillis())
    exitSelect()
    lifecycleScope.launch {
        uploadName = name
        uploadLabel = getString(R.string.space_bulk_downloading, 1, 1, name)
        uploadRatio = 0f
        try {
            val path = withContext(Dispatchers.IO) {
                saveZipToDownloads(seqs, name) { fraction ->
                    runOnUiThread { uploadRatio = fraction.coerceIn(0f, 1f) }
                }
            }
            hideProgress()
            toast(getString(R.string.space_bulk_zip_done, path))
        } catch (e: Exception) {
            hideProgress()
            toast(getString(R.string.space_bulk_zip_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

/**
 * 把服务端打包好的 zip 字节流写入 Downloads 并返回落盘路径(用于 Snackbar 提示)。
 * API 29+ 走 MediaStore(写失败删除半成品再抛出),更低版本写应用外部下载目录。
 */
private fun SpaceActivity.saveZipToDownloads(
    seqs: List<Long>,
    name: String,
    onFraction: (Float) -> Unit,
): String {
    val conv = activeConv
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/LinNasPro")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("insert failed")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                client.spaceDownloadZipTo(conv, seqs, out)
            } ?: throw IOException("open failed")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            onFraction(1f)
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            return dir.absolutePath + "/LinNasPro/" + name
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    } else {
        val base = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
        val dir = java.io.File(base, "LinNasPro").apply { if (!exists()) mkdirs() }
        val file = java.io.File(dir, name)
        file.outputStream().use { out -> client.spaceDownloadZipTo(conv, seqs, out) }
        onFraction(1f)
        return file.absolutePath
    }
}

// ---- 多选:转发 / 删除 ----

/** 多选工具条「转发」:弹出目标会话选择,选中后把消息转发过去并切到目标会话。 */
internal fun SpaceActivity.forwardSelected() {
    forwardSeqs(bulkSelectedSeqs(messages, selectedSeqs))
}

/** 把指定消息转发到目标会话(多选工具条与单条「合并转发」共用)。 */
internal fun SpaceActivity.forwardSeqs(seqs: List<Long>) {
    if (seqs.isEmpty()) {
        toast(getString(R.string.space_bulk_nothing))
        return
    }
    val selfLabel = getString(R.string.space_self_devices)
    val targets = conversations.filter { it.id != activeConv }
    if (targets.isEmpty()) {
        toast(getString(R.string.space_conv_no_peers))
        return
    }
    val items = targets.map { conv ->
        ActionItem(
            label = conversationTitle(conv, selfLabel),
            subtitle = conversationSubtitle(conv).takeIf { it.isNotBlank() },
            onClick = { doForward(seqs, conv) },
        )
    }
    sheets.show {
        ActionSheet(
            state = ActionSheetState(title = getString(R.string.space_bulk_forward_title), items = items),
            onDismiss = { sheets.dismiss() },
        )
    }
}

private fun SpaceActivity.doForward(seqs: List<Long>, target: SpaceConversation) {
    val from = activeConv
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.spaceForward(from, seqs, target.id) }
            exitSelect()
            toast(getString(R.string.space_bulk_forward_done))
            switchConversation(target)
        } catch (e: Exception) {
            toast(getString(R.string.space_bulk_forward_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

/** 多选工具条「删除」:二次确认后批量删除所选消息及其附件。 */
internal fun SpaceActivity.deleteSelected() {
    val seqs = bulkSelectedSeqs(messages, selectedSeqs)
    if (seqs.isEmpty()) return
    val conv = activeConv
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.space_bulk_delete_title),
                subtitle = getString(R.string.space_bulk_delete_subtitle, seqs.size),
                confirmLabel = getString(R.string.action_delete),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
                onConfirm = {
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { client.spaceDeleteBatch(conv, seqs) }
                            messages = messages.filterNot { it.seq in seqs }
                            seqs.forEach { burnSeqs.remove(it) }
                            refreshStarred()
                            refreshConversationsQuiet()
                            exitSelect()
                        } catch (e: Exception) {
                            toast(getString(R.string.space_bulk_delete_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}
