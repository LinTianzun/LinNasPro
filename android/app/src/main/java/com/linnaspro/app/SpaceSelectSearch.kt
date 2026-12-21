package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 多选 / 搜索 / 引用回复(Compose 迁移后):只改状态,UI 由 [SpaceScreen] 自动重组。
 * 右侧气泡判定 [isMine] 与来源标签 [sourceText] 逻辑保持不变。
 */

internal fun SpaceActivity.enterSelect(seq: Long) {
    selecting = true
    selectedSeqs = if (seq > 0) setOf(seq) else emptySet()
}

internal fun SpaceActivity.toggleSelect(seq: Long) {
    val next = selectedSeqs.toMutableSet()
    if (!next.add(seq)) next.remove(seq)
    selectedSeqs = next
    if (next.isEmpty()) exitSelect()
}

internal fun SpaceActivity.exitSelect() {
    selecting = false
    selectedSeqs = emptySet()
}

internal fun SpaceActivity.copySelected() {
    val picked = messages.filter { it.seq in selectedSeqs }
    // 仅选中一条纯图片消息时,优先把图片本身写进剪贴板(FileProvider content URI)。
    val images = picked.flatMap { it.attachments }.filter { it.mime.startsWith("image/") }
    if (picked.size == 1 && images.size == 1 && summaryOf(picked[0]).isBlank()) {
        copyImageToClipboard(images[0])
        return
    }
    val text = spaceJoinCopiedText(picked.map { summaryOf(it) })
    if (text.isBlank()) {
        toast(getString(R.string.ui_no_text_to_copy))
        return
    }
    copyToClipboard(text)
    val n = picked.size
    exitSelect()
    toast(if (n > 1) getString(R.string.space_copied_count, n) else getString(R.string.space_copied_one))
}

/**
 * 复制图片:下载到 cache/share 并生成 FileProvider content URI 放进 ClipData;
 * 任一步失败都回落到复制链接并 Snackbar 提示。
 */
internal fun SpaceActivity.copyImageToClipboard(a: SpaceAttachment) {
    val link = client.spaceAttachmentUrl(a)
    lifecycleScope.launch {
        val uri = withContext(Dispatchers.IO) {
            try {
                val dir = java.io.File(cacheDir, "share").apply { if (!exists()) mkdirs() }
                val safe = a.name.ifBlank { "image" }.replace('/', '_')
                val file = java.io.File(dir, if (safe.contains('.')) safe else "$safe.jpg")
                file.outputStream().use { out ->
                    client.spaceDownloadAttachmentTo(a.id, client.spaceAttachmentUrl(a), out)
                }
                androidx.core.content.FileProvider.getUriForFile(
                    this@copyImageToClipboard,
                    "$packageName.fileprovider",
                    file,
                )
            } catch (_: Exception) {
                null
            }
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (uri != null && cm != null) {
            cm.setPrimaryClip(ClipData.newUri(contentResolver, a.name.ifBlank { "image" }, uri))
            exitSelect()
            toast(getString(R.string.space_copied_image))
            return@launch
        }
        copyToClipboard(link)
        exitSelect()
        toast(getString(R.string.space_copy_image_failed))
    }
}

/** 打开搜索条并聚焦输入框。 */
internal fun SpaceActivity.openSearch() {
    if (selecting) exitSelect()
    searchMode = true
}

/** 退出搜索视图(不触发重绘),供点击结果后定位消息使用。 */
internal fun SpaceActivity.exitSearch() {
    searchJob?.cancel()
    searchJob = null
    searchMode = false
    searchInput = ""
    searchQuery = ""
    searchResults = emptyList()
    currentFocus?.let { af ->
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(af.windowToken, 0)
    }
}

internal fun SpaceActivity.closeSearch() {
    exitSearch()
}

/** 输入停顿 300ms 后再查,避免每次按键都打服务端。 */
internal fun SpaceActivity.scheduleSearch() {
    val keyword = searchInput.trim()
    searchJob?.cancel()
    if (keyword.isEmpty()) {
        searchMode = false
        searchQuery = ""
        searchResults = emptyList()
        return
    }
    searchJob = lifecycleScope.launch {
        delay(300)
        try {
            val r = withContext(Dispatchers.IO) { client.spaceMessages(limit = 100, q = keyword, conv = activeConv) }
            if (keyword != searchInput.trim()) return@launch
            searchQuery = keyword
            searchResults = r.messages
            searchMode = true
        } catch (e: Exception) {
            toast(getString(R.string.space_search_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

/** 用服务端返回的消息替换本地一条(交互态即时生效)。 */
internal fun SpaceActivity.replaceMessage(next: SpaceMessage) {
    messages = messages.map { if (it.seq == next.seq) next else it }
}

/** 长按消息:回复 / 复制 / 表情 / 收藏 / 置顶 / 撤回 / 多选 / 删除。 */
internal fun SpaceActivity.showMessageActions(m: SpaceMessage) {
    val items = mutableListOf<ActionItem>()
    items += ActionItem(
        label = getString(R.string.ui_reply),
        subtitle = spaceReplySnippet(summaryOf(m), 40),
        onClick = { startReply(m) },
    )
    if (summaryOf(m).isNotBlank()) {
        items += ActionItem(label = getString(R.string.ui_copy_text), onClick = { copyText(m) })
    }
    // 表情回应:常用四个,点选即切换(add=本机是否已回应)。
    items += ActionItem(
        label = getString(R.string.space_reaction),
        subtitle = listOf("👍", "❤️", "🔥", "😂").joinToString("  "),
        onClick = { showReactionPicker(m) },
    )
    items += ActionItem(
        label = if (m.starred) getString(R.string.space_unstar) else getString(R.string.space_star),
        onClick = { starMessage(m, !m.starred) },
    )
    items += ActionItem(
        label = if (m.pinned) getString(R.string.space_unpin) else getString(R.string.space_pin),
        onClick = { pinMessage(m, !m.pinned) },
    )
    if (isMine(m) && !m.recalled) {
        items += ActionItem(label = getString(R.string.space_recall), onClick = { recallMessage(m) })
    }
    items += ActionItem(label = getString(R.string.ui_multi_select_copy), onClick = { enterSelect(m.seq) })
    items += ActionItem(
        label = getString(R.string.action_delete),
        destructive = true,
        iconRes = R.drawable.ic_trash_bin,
        onClick = { confirmDelete(m) },
    )
    sheets.show {
        ActionSheet(
            state = ActionSheetState(title = getString(R.string.ui_message_actions), items = items),
            onDismiss = { sheets.dismiss() },
        )
    }
}

private fun SpaceActivity.showReactionPicker(m: SpaceMessage) {
    val items = listOf("👍", "❤️", "🔥", "😂").map { emoji ->
        val mineReacted = m.reactions.firstOrNull { it.emoji == emoji }
            ?.devices?.contains(Prefs.deviceId()) == true
        ActionItem(
            label = emoji + if (mineReacted) "  ✓" else "",
            subtitle = m.reactions.firstOrNull { it.emoji == emoji }?.devices?.size?.let { "$it" },
            onClick = { reactMessage(m, emoji, !mineReacted) },
        )
    }
    sheets.show {
        ActionSheet(
            state = ActionSheetState(title = getString(R.string.space_reaction), items = items),
            onDismiss = { sheets.dismiss() },
        )
    }
}

private fun SpaceActivity.undoDelete(seq: Long) {
    sheets.dismiss()
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.spaceRestore(activeConv, seq) }
            val next = withContext(Dispatchers.IO) { client.spaceMessageOne(activeConv, seq) }
            if (!messages.any { it.seq == seq }) messages = messages + next
            else replaceMessage(next)
            refreshStarred()
            refreshConversationsQuiet()
            toast(getString(R.string.space_undo_done))
        } catch (e: Exception) { toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e))) }
    }
}

internal fun SpaceActivity.starMessage(m: SpaceMessage, starred: Boolean) {
    lifecycleScope.launch {
        try {
            val next = withContext(Dispatchers.IO) { client.spaceStar(activeConv, m.seq, starred) }
            replaceMessage(next)
            refreshStarred()
            toast(getString(if (starred) R.string.space_star_done else R.string.space_unstar_done))
        } catch (e: Exception) { toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e))) }
    }
}

internal fun SpaceActivity.pinMessage(m: SpaceMessage, pinned: Boolean) {
    lifecycleScope.launch {
        try {
            val next = withContext(Dispatchers.IO) { client.spacePin(activeConv, m.seq, pinned) }
            replaceMessage(next)
            // 服务端保证同会话只一条置顶;其余旧置顶项由 SSE 事件或下次拉取统一刷新。
            toast(getString(if (pinned) R.string.space_pin_done else R.string.space_unpin_done))
        } catch (e: Exception) { toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e))) }
    }
}

internal fun SpaceActivity.reactMessage(m: SpaceMessage, emoji: String, add: Boolean) {
    lifecycleScope.launch {
        try {
            val next = withContext(Dispatchers.IO) { client.spaceReaction(activeConv, m.seq, emoji, add) }
            replaceMessage(next)
        } catch (e: Exception) { toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e))) }
    }
}

internal fun SpaceActivity.recallMessage(m: SpaceMessage) {
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.spaceRecall(activeConv, m.seq) }
            val next = withContext(Dispatchers.IO) { client.spaceMessageOne(activeConv, m.seq) }
            replaceMessage(next)
            toast(getString(R.string.space_recall_done))
        } catch (e: Exception) { toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e))) }
    }
}

internal fun SpaceActivity.copyText(m: SpaceMessage) {
    val text = summaryOf(m)
    if (text.isBlank()) return
    copyToClipboard(text)
    toast(getString(R.string.space_copied_one))
}

internal fun SpaceActivity.copyToClipboard(text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.ui_messages), text))
}

internal fun SpaceActivity.confirmDelete(m: SpaceMessage) {
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.ui_delete_this_message),
                subtitle = getString(R.string.ui_attachments_are_deleted_too_and),
                confirmLabel = getString(R.string.action_delete),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
                onConfirm = {
                    lifecycleScope.launch {
                        try {
                            // 软删除:5 分钟内可撤销,服务端保留消息与附件。
                            withContext(Dispatchers.IO) { client.spaceSoftDelete(activeConv, m.seq) }
                            messages = messages.filterNot { it.seq == m.seq }
                            burnSeqs.remove(m.seq)
                            if (replyTarget?.seq == m.seq) clearReply()
                            refreshStarred()
                            refreshConversationsQuiet()
                            // 立即给出撤销入口(设计稿「删除带撤销」)。
                            sheets.show {
                                ActionSheet(
                                    state = ActionSheetState(
                                        title = getString(R.string.space_delete_undo),
                                        items = listOf(ActionItem(
                                            label = getString(R.string.space_undo),
                                            onClick = { undoDelete(m.seq) },
                                        )),
                                    ),
                                    onDismiss = { sheets.dismiss() },
                                )
                            }
                        } catch (e: Exception) {
                            toast(getString(R.string.space_delete_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun SpaceActivity.startReply(m: SpaceMessage) {
    replyTarget = m
    composerFocus?.requestFocus()
}

internal fun SpaceActivity.clearReply() {
    replyTarget = null
}

/** 用当前输入区引用目标生成「回复 某某：摘要」快照。 */
internal fun SpaceActivity.currentReplyPreview(): String {
    val m = replyTarget ?: return ""
    return currentReplyPreviewFor(m)
}

/** 引用条与发送快照共用的展示文本。 */
internal fun SpaceActivity.currentReplyPreviewFor(m: SpaceMessage): String =
    getString(R.string.space_reply_quote, senderName(m), spaceReplySnippet(summaryOf(m), 40))

/**
 * 是否本机发出的消息:两端同为同一账号,只能按发送端设备 ID 区分。
 *
 * 除原始设备 ID 外还认两种形态:
 * - 服务端「设备管理」注册表的哈希 ID(sha256("did:"+设备 ID) 前 6 字节),
 *   老版本/其他入口上报的可能就是这个;
 * - 本会话内本机刚发出的 seq —— 即使请求头缺失、服务端回填的 ID 对不上,
 *   自己刚打的字也一定靠右,不会跑到左边。
 */
internal fun SpaceActivity.isMine(m: SpaceMessage): Boolean {
    if (sentSeqs.contains(m.seq)) return true
    if (m.deviceId.isBlank()) return false
    val local = Prefs.deviceId()
    if (m.deviceId == local) return true
    return m.deviceId == BackupConfig.expectedServerDeviceId(local)
}

internal fun SpaceActivity.sourceText(m: SpaceMessage): String {
    val platform = m.platform.ifBlank { getString(R.string.space_platform_other) }
    return if (m.deviceName.isBlank()) platform else "$platform · ${m.deviceName}"
}

/** 点击搜索结果/收藏:退出搜索并把目标消息滚到可见处(不在当前页时按 before 补一页)。 */
internal fun SpaceActivity.locateMessage(m: SpaceMessage) {
    locateMessageSeq(m.seq)
}

/** 按 seq 定位消息:目标不在当前已加载列表时补拉一页,再交给消息列表在真实行集合上滚动。 */
internal fun SpaceActivity.locateMessageSeq(seq: Long) {
    if (seq <= 0) return
    exitSearch()
    val conv = activeConv
    lifecycleScope.launch {
        if (messages.none { it.seq == seq }) {
            try {
                val r = withContext(Dispatchers.IO) {
                    client.spaceMessages(before = seq + 1, limit = 50, conv = conv)
                }
                if (activeConv != conv) return@launch
                merge(r.messages)
                cursor = maxOf(cursor, r.latest, r.messages.maxOfOrNull { it.seq } ?: 0L)
            } catch (_: Exception) {
                // 网络失败时继续尝试滚动已加载的消息。
            }
        }
        if (activeConv != conv) return@launch
        if (messages.any { it.seq == seq }) {
            revealMessage(seq)
        } else {
            toast(getString(R.string.ui_original_message_not_found))
        }
    }
}

/** 点击引用块:滚动到原消息,原消息不在当前页时补一页。 */
internal fun SpaceActivity.scrollToSeq(seq: Long) {
    if (seq <= 0) return
    if (messages.any { it.seq == seq }) {
        revealMessage(seq)
        return
    }
    lifecycleScope.launch {
        try {
            val r = withContext(Dispatchers.IO) {
                client.spaceMessages(before = seq + 1, limit = 50, conv = activeConv)
            }
            merge(r.messages)
            cursor = maxOf(cursor, r.latest, r.messages.maxOfOrNull { it.seq } ?: 0L)
            revealMessage(seq)
        } catch (_: Exception) {
            toast(getString(R.string.ui_original_message_not_found))
        }
    }
}

/** 请求把 seq 对应的消息行滚到可见区;真正滚动由消息列表按当前可见行集合执行。 */
internal fun SpaceActivity.revealMessage(seq: Long) {
    pendingRevealSeq = seq
}
