package com.linnaspro.app

import android.os.Environment
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.space.SpaceArchive
import com.linnaspro.app.ui.space.SpaceArchiveItem
import com.linnaspro.app.ui.space.SpaceConversation
import com.linnaspro.app.ui.space.SpaceHomeTab
import com.linnaspro.app.ui.space.SpaceScreenRoute
import com.linnaspro.app.ui.space.conversationTitle
import com.linnaspro.app.ui.space.pickDefaultConv
import com.linnaspro.app.ui.space.sortConversations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/*
 * Android 对话空间「首页 / 收藏 / 归档 / 导出」数据链路。
 *
 * 会话、在线设备、落盘目录、收藏都走服务端真实接口;归档与本地导出沿用 Web 端
 * 的本机持久化口径(服务端没有归档表),不做演示种子数据。
 */

/** 进入/回到首页时刷新会话、账号设备与落盘目录;后台轮询时静默失败。 */
internal suspend fun SpaceActivity.refreshHomeData(silent: Boolean = false) {
    val loaded = try {
        withContext(Dispatchers.IO) { client.spaceConversations() }
    } catch (e: Exception) {
        if (!silent) toast(getString(R.string.space_conv_load_failed, e.message ?: ""))
        return
    }
    conversations = sortConversations(loaded)
    if (activeConv.isBlank()) {
        val target = pickDefaultConv(conversations)
        if (target != null && !target.isSelf) {
            activeConv = target.id
            convKind = target.kind
            convTitleText = conversationTitle(target, getString(R.string.space_self_devices))
        }
    }
    peers = try {
        withContext(Dispatchers.IO) { client.spacePeers() }
    } catch (_: Exception) {
        peers
    }
    dropDir = try {
        withContext(Dispatchers.IO) { client.spaceDropDir().dir }
    } catch (_: Exception) {
        dropDir
    }
    if (activeConv.isNotBlank()) loadStarred(silent = true) else starredMessages = emptyList()
    loadArchives()
}

/** 点击会话卡片:进聊天页,重置交互态并拉该会话消息。 */
internal fun SpaceActivity.openChatFromHome(conv: SpaceConversation) {
    route = SpaceScreenRoute.CHAT
    exitSearch()
    exitSelect()
    clearReply()
    sendingPreview = ""
    conversations = conversations.map { if (it.id == conv.id) it.copy(unread = 0) else it }
    if (conv.id == activeConv) {
        if (!loaded) {
            lifecycleScope.launch {
                loadLatest()
                startSse()
            }
        } else {
            startSse()
        }
    } else {
        switchConversation(conv)
    }
    lifecycleScope.launch {
        loadStarred(silent = true)
        loadArchives()
    }
}

/** 聊天页返回:关实时流与交互态,回到三 Tab 首页并刷新角标。 */
internal fun SpaceActivity.backToSpaceHome() {
    closeRealtime()
    exitSearch()
    exitSelect()
    clearReply()
    sendingPreview = ""
    route = SpaceScreenRoute.HOME
    homeTab = SpaceHomeTab.SESSIONS
    lifecycleScope.launch { refreshHomeData(silent = true) }
}

/** 首页主题切换:沿用 App 的十套主题设置,切换后重建 Activity。 */
internal fun SpaceActivity.toggleSpaceTheme() {
    ThemeStore.setIndex(this, (ThemeStore.index(this) + 1) % ThemeStore.all.size)
    recreate()
}

/** 从服务端拉当前会话全历史收藏(不受首屏 50 条限制)。 */
internal suspend fun SpaceActivity.loadStarred(silent: Boolean = false) {
    if (activeConv.isBlank()) {
        starredMessages = emptyList()
        return
    }
    try {
        val r = withContext(Dispatchers.IO) {
            client.spaceMessages(limit = 1000, conv = activeConv, starred = true)
        }
        starredMessages = r.messages.filter { it.starred }.sortedBy { it.created }
    } catch (e: Exception) {
        if (!silent) toast(getString(R.string.space_action_failed, e.message ?: ""))
    }
}

/** 收藏态变化后即时刷新首页角标 / 收藏 Tab。 */
internal fun SpaceActivity.refreshStarred() {
    lifecycleScope.launch { loadStarred(silent = true) }
}

internal fun SpaceActivity.refreshConversationsQuiet() {
    lifecycleScope.launch {
        try {
            conversations = sortConversations(withContext(Dispatchers.IO) { client.spaceConversations() })
        } catch (_: Exception) {
            // 后台刷新失败保留当前列表,下个轮询周期再试。
        }
    }
}

// ---- 本地归档(与 Web 端一致,按会话持久化) ----

private fun archiveKey(conv: String): String = "space_android_archives_v2_" + conv.ifBlank { "self" }

private fun JSONObject.toArchiveItem(): SpaceArchiveItem = SpaceArchiveItem(
    seq = optLong("seq"),
    sender = optString("sender"),
    device = optString("device"),
    time = optString("time"),
    text = optString("text"),
    quote = optString("quote"),
)

private fun SpaceArchiveItem.toJson(): JSONObject = JSONObject()
    .put("seq", seq)
    .put("sender", sender)
    .put("device", device)
    .put("time", time)
    .put("text", text)
    .put("quote", quote)

internal fun SpaceActivity.loadArchives() {
    val key = archiveKey(activeConv)
    val raw = Prefs.get(key, "")
    if (raw.isBlank()) {
        archives = emptyList()
        return
    }
    try {
        val arr = JSONArray(raw)
        archives = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val items = o.optJSONArray("items") ?: JSONArray()
            SpaceArchive(
                id = o.optString("id"),
                title = o.optString("title"),
                targetConv = o.optString("targetConv"),
                created = o.optLong("created"),
                items = (0 until items.length()).mapNotNull { j ->
                    items.optJSONObject(j)?.toArchiveItem()
                },
            )
        }.filter { it.id.isNotBlank() }
    } catch (_: Exception) {
        archives = emptyList()
    }
}

internal fun SpaceActivity.saveArchives() {
    val arr = JSONArray()
    archives.forEach { a ->
        val items = JSONArray()
        a.items.forEach { items.put(it.toJson()) }
        arr.put(
            JSONObject()
                .put("id", a.id)
                .put("title", a.title)
                .put("targetConv", a.targetConv)
                .put("created", a.created)
                .put("items", items),
        )
    }
    Prefs.set(archiveKey(activeConv), arr.toString())
}

internal fun SpaceActivity.archiveSelectedMessages() {
    val picked = messages.filter { it.seq in selectedSeqs }
    if (picked.isEmpty()) {
        toast(getString(R.string.space_bulk_nothing))
        return
    }
    val items = picked.map { m ->
        SpaceArchiveItem(
            seq = m.seq,
            sender = senderName(m),
            device = sourceText(m),
            time = fmtTime(m.created),
            text = summaryOf(m),
            quote = if (m.replyTo > 0) m.replyText else "",
        )
    }
    val archive = SpaceArchive(
        id = "arc-${System.currentTimeMillis()}",
        title = getString(R.string.space_archive_title, items.size),
        targetConv = activeConv,
        created = System.currentTimeMillis() / 1000,
        items = items,
    )
    archives = listOf(archive) + archives
    saveArchives()
    exitSelect()
    toast(getString(R.string.space_archive_created, items.size))
}

internal fun SpaceActivity.deleteSpaceArchive(id: String) {
    archives = archives.filterNot { it.id == id }
    saveArchives()
    toast(getString(R.string.space_archive_deleted))
}

internal fun SpaceActivity.renameSpaceArchive(id: String, title: String) {
    val next = title.trim()
    if (next.isBlank()) return
    archives = archives.map { if (it.id == id) it.copy(title = next) else it }
    saveArchives()
    toast(getString(R.string.space_archive_renamed))
}

// ---- 导出:写到 App 下载目录,返回真实路径供 Snackbar 展示 ----

private fun spaceExportDir(activity: SpaceActivity): File {
    val base = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: activity.filesDir
    return File(base, "LinNasPro").apply { if (!exists()) mkdirs() }
}

private fun safeExportName(name: String): String = name
    .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
    .replace(Regex("\\s+"), " ")
    .take(80)
    .ifBlank { "space-export" }

internal fun SpaceActivity.writeSpaceExport(name: String, content: String): String {
    val file = File(spaceExportDir(this), safeExportName(name))
    file.writeText(content, Charsets.UTF_8)
    return file.absolutePath
}

internal fun SpaceActivity.exportSpaceStars() {
    if (starredMessages.isEmpty()) {
        toast(getString(R.string.space_archive_export_none))
        return
    }
    val body = starredMessages.joinToString("\n\n") { m ->
        "### ${fmtTime(m.created)} · ${senderName(m)}\n${summaryOf(m)}"
    }
    val path = writeSpaceExport("stars_${activeConv.ifBlank { "self" }}.md", "# ${getString(R.string.space_export_stars_header)}\n\n$body")
    toast(getString(R.string.space_archive_export_done, path))
}

internal fun SpaceActivity.exportSpaceArchives() {
    if (archives.isEmpty()) {
        toast(getString(R.string.space_archive_export_none))
        return
    }
    val body = archives.joinToString("\n\n") { a ->
        "## ${a.title}\n" + a.items.joinToString("\n") { i ->
            "- [${i.time}] ${i.sender} · ${i.device}: ${i.text}"
        }
    }
    val path = writeSpaceExport("archives_${activeConv.ifBlank { "self" }}.md", "# ${getString(R.string.space_export_archives_header)}\n\n$body")
    toast(getString(R.string.space_archive_export_done, path))
}

internal fun SpaceActivity.exportSelectedMessages() {
    val picked = messages.filter { it.seq in selectedSeqs }.sortedBy { it.seq }
    if (picked.isEmpty()) {
        toast(getString(R.string.space_bulk_nothing))
        return
    }
    val body = picked.joinToString("\n\n") { m ->
        "[${fmtTime(m.created)}] ${senderName(m)} · ${sourceText(m)}: ${summaryOf(m)}"
    }
    val path = writeSpaceExport("space_selected_${picked.size}_${System.currentTimeMillis()}.md", body)
    exitSelect()
    toast(getString(R.string.space_selected_export_done, picked.size, path))
}

internal fun SpaceActivity.exportConversationHistory(conv: SpaceConversation) {
    lifecycleScope.launch {
        try {
            val list = withContext(Dispatchers.IO) {
                client.spaceMessages(limit = 1000, conv = conv.id).messages
            }
            val title = conversationTitle(conv, getString(R.string.space_self_devices))
            val body = list.joinToString("\n\n") { m ->
                "[${fmtTime(m.created)}] ${m.sender.ifBlank { m.deviceName }}: ${summaryOf(m)}"
            }
            val path = writeSpaceExport(getString(R.string.space_history_export_name, title), "# $title\n\n$body")
            toast(getString(R.string.space_history_export_done, path))
        } catch (e: Exception) {
            toast(getString(R.string.space_action_failed, e.message ?: ""))
        }
    }
}

/** 清空当前会话:真正调用服务端批量删除,不再只是本机隐藏。 */
internal fun SpaceActivity.confirmClearConversation(conv: SpaceConversation) {
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.space_clear_messages_title),
                subtitle = getString(R.string.space_clear_messages_subtitle, messages.size),
                confirmLabel = getString(R.string.action_delete),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
                onConfirm = {
                    lifecycleScope.launch {
                        try {
                            val all = withContext(Dispatchers.IO) {
                                client.spaceMessages(limit = 1000, conv = conv.id).messages
                            }
                            val seqs = all.map { it.seq }
                            if (seqs.isNotEmpty()) {
                                withContext(Dispatchers.IO) { client.spaceDeleteBatch(conv.id, seqs) }
                            }
                            if (conv.id == activeConv) {
                                messages = emptyList()
                                pending = emptyList()
                                starredMessages = emptyList()
                                selectedSeqs = emptySet()
                                selecting = false
                            }
                            toast(getString(R.string.space_clear_messages_done, seqs.size))
                            refreshConversationsQuiet()
                        } catch (e: Exception) {
                            toast(getString(R.string.space_action_failed, e.message ?: ""))
                        }
                    }
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

// ---- 输入区辅助 ----

/** 阅后即焚开关:仅本地交互态,发送后在消息行显示徽标。 */
internal fun SpaceActivity.toggleBurnMode() {
    burnMode = !burnMode
    toast(getString(if (burnMode) R.string.space_composer_burn_on else R.string.space_composer_burn_off))
}

/** 敏感凭据「转入保险箱」:原型级交互,清空明文草稿并提示,不真的发送。 */
internal fun SpaceActivity.moveDraftToVault() {
    inputText = ""
    toast(getString(R.string.space_composer_sensitive_moved))
}

/** /status /backup /share 只回本地提示,不写入消息表。 */
internal fun SpaceActivity.handleSpaceSlash(text: String): Boolean {
    val cmd = text.trim().lowercase()
    when (cmd) {
        "/status" -> toast(getString(R.string.space_slash_status))
        "/backup" -> toast(getString(R.string.space_slash_backup, dropDir.ifBlank { "Chat/my_device" }))
        "/share" -> toast(getString(R.string.space_slash_share, activeConv.ifBlank { "self" }))
        else -> return false
    }
    return true
}

/** 多选条「全选 / 取消全选」:复用现有 select 状态。 */
internal fun SpaceActivity.toggleSelectAllVisible() {
    val all = messages.isNotEmpty() && messages.all { it.seq in selectedSeqs }
    if (all) {
        exitSelect()
        return
    }
    selecting = true
    selectedSeqs = messages.map { it.seq }.toSet()
}
