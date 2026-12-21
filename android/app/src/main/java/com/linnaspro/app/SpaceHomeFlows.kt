package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.os.Environment
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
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
        if (!silent) toast(getString(R.string.space_conv_load_failed, ErrorText.reason(applicationContext, e)))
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
    loadStarred(silent = true)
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

/** 从服务端拉当前会话全历史收藏(不受首屏 50 条限制)。空会话 id 即「我的设备」，同样要拉。 */
internal suspend fun SpaceActivity.loadStarred(silent: Boolean = false) {
    val conv = activeConv
    starredLoading = true
    try {
        val r = withContext(Dispatchers.IO) {
            client.spaceMessages(limit = 1000, conv = conv, starred = true)
        }
        // 请求期间切了会话:结果已过期,丢弃,等新会话自己的刷新。
        if (activeConv != conv) return
        starredConv = conv
        starredMessages = r.messages.filter { it.starred }.sortedBy { it.created }
        starredError = ""
        starredLoaded = true
    } catch (e: Exception) {
        if (activeConv != conv) return
        starredError = ErrorText.reason(applicationContext, e)
        if (!silent) toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e)))
    } finally {
        starredLoading = false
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

// ---- 归档合集(服务端同步 + 本地缓存,与 Web 共用同一份) ----

private const val ARCHIVE_DEL_PREFS_KEY = "space_android_archives_del_v2"

private fun archiveKey(conv: String): String = "space_android_archives_v2_" + conv.ifBlank { "self" }

/** 服务端会话键:自会话(self:<owner> 或空)统一为空串,其他原样。 */
private fun canonicalConvId(conv: String): String =
    if (conv.startsWith("${SpaceConversation.SELF}:")) "" else conv.trim()

private fun JSONObject.toArchiveItem(): SpaceArchiveItem = SpaceArchiveItem(
    seq = optLong("seq"),
    sender = optString("sender"),
    device = optString("device"),
    time = optString("time"),
    text = optString("text"),
    quote = optString("quote"),
)

/** 宽松解析:同时兼容 Android 旧格式 {seq,sender,device,time,text,quote} 与 Web 的 SpaceMessage 快照。 */
private fun SpaceActivity.toArchiveItemLoose(o: JSONObject): SpaceArchiveItem {
    val device = o.optString("device").ifBlank { o.optString("deviceName") }
    val time = o.optString("time").ifBlank {
        val created = o.optLong("created", 0L)
        if (created > 0) fmtTime(created) else ""
    }
    val rawText = o.optString("text")
    val text = rawText.ifBlank {
        val atts = o.optJSONArray("attachments")
        val names = (0 until (atts?.length() ?: 0)).mapNotNull { i ->
            atts?.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }
        }
        if (names.isNotEmpty()) names.joinToString(" · ") else o.optString("kind")
    }
    val quote = o.optString("quote").ifBlank { o.optString("replyText") }
    return SpaceArchiveItem(
        seq = o.optLong("seq"),
        sender = o.optString("sender"),
        device = device,
        time = time,
        text = text,
        quote = quote,
    )
}

private fun SpaceArchiveItem.toJson(): JSONObject = JSONObject()
    .put("seq", seq)
    .put("sender", sender)
    .put("device", device)
    .put("time", time)
    .put("text", text)
    .put("quote", quote)

/** 上传结构:与 Web 的 SpaceArchive 同构(条目额外带 time/device/quote 供 Android 无损还原)。 */
private fun SpaceArchive.toSyncJson(convParam: String, targetName: String): JSONObject {
    val arr = JSONArray()
    items.forEach { i ->
        arr.put(
            JSONObject()
                .put("seq", i.seq)
                .put("kind", "text")
                .put("sender", i.sender)
                .put("deviceName", i.device)
                .put("text", i.text)
                .put("replyTo", 0)
                .put("replyText", i.quote)
                .put("time", i.time)
                .put("device", i.device)
                .put("quote", i.quote),
        )
    }
    return JSONObject()
        .put("id", id)
        .put("conv", convParam)
        .put("title", title)
        .put("targetName", targetName)
        .put("type", "archive")
        .put("created", created)
        .put("items", arr)
}

private fun SpaceActivity.archiveTargetName(conv: String): String {
    val hit = conversations.firstOrNull { it.id == conv } ?: conversations.firstOrNull { it.isSelf }
    return if (hit != null) conversationTitle(hit, getString(R.string.space_self_devices))
    else getString(R.string.space_self_devices)
}

private fun pendingArchiveDeletes(): List<String> {
    val raw = Prefs.get(ARCHIVE_DEL_PREFS_KEY, "")
    if (raw.isBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun savePendingArchiveDeletes(ids: List<String>) {
    Prefs.set(ARCHIVE_DEL_PREFS_KEY, JSONArray(ids.distinct()).toString())
}

private fun SpaceActivity.addPendingArchiveDelete(id: String) {
    savePendingArchiveDeletes(pendingArchiveDeletes() + id)
}

private fun SpaceActivity.removePendingArchiveDelete(id: String) {
    val cur = pendingArchiveDeletes()
    if (id in cur) savePendingArchiveDeletes(cur.filterNot { it == id })
}

private fun SpaceActivity.readLocalArchives(conv: String): List<SpaceArchive> {
    val raw = Prefs.get(archiveKey(conv), "")
    if (raw.isBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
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
        emptyList()
    }
}

private fun SpaceActivity.writeLocalArchives(conv: String, list: List<SpaceArchive>) {
    val arr = JSONArray()
    list.forEach { a ->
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
    Prefs.set(archiveKey(conv), arr.toString())
}

/** 立即显示本地缓存,再异步与服务端对齐。 */
internal fun SpaceActivity.loadArchives() {
    archives = readLocalArchives(activeConv)
    lifecycleScope.launch { syncArchives() }
}

internal fun SpaceActivity.saveArchives() {
    writeLocalArchives(activeConv, archives)
}

/** 上传单个归档(新建 / 重命名 / 撤销删除)。离线失败时保留本地,下次 syncArchives 补传。 */
internal fun SpaceActivity.uploadArchive(archive: SpaceArchive) {
    val conv = archive.targetConv.ifBlank { activeConv }
    val convParam = canonicalConvId(conv)
    val targetName = archiveTargetName(conv)
    val payload = JSONArray().put(archive.toSyncJson(convParam, targetName))
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.spaceSaveArchives(payload) }
            removePendingArchiveDelete(archive.id)
        } catch (_: Exception) {
            // 离线:本地已落盘,等下次同步重传。
        }
    }
}

private fun SpaceActivity.enqueueArchiveDelete(id: String) {
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.spaceDeleteArchive(id) }
            removePendingArchiveDelete(id)
        } catch (_: Exception) {
            addPendingArchiveDelete(id)
        }
    }
}

/**
 * 归档跨端同步:先重放离线删除,再拉服务端;本地有而服务端没有的补传,
 * 服务端有而本地没有的回填到本地缓存。失败时保持本地缓存可用。
 */
internal suspend fun SpaceActivity.syncArchives() {
    val convAtStart = activeConv
    // 1) 重放待删除(离线删过的归档不能复活)。
    val pending = pendingArchiveDeletes()
    if (pending.isNotEmpty()) {
        val left = mutableListOf<String>()
        for (id in pending) {
            try {
                withContext(Dispatchers.IO) { client.spaceDeleteArchive(id) }
            } catch (_: Exception) {
                left += id
            }
        }
        if (left.size != pending.size) savePendingArchiveDeletes(left)
    }
    // 2) 拉服务端全部归档,只合并当前会话对应的那一部分。
    val remote = try {
        withContext(Dispatchers.IO) { client.spaceArchives() }
    } catch (_: Exception) {
        return
    }
    val convParam = canonicalConvId(convAtStart)
    val serverList = remote.filter { canonicalConvId(it.conv) == convParam }
    val serverIds = serverList.map { it.id }.toSet()
    val deleting = pendingArchiveDeletes().toSet()
    val localList = readLocalArchives(convAtStart)
    // 3) 本地独有条目补传(旧版本地归档 / 离线新建)。
    val localOnly = localList.filter { it.id !in serverIds && it.id !in deleting }
    if (localOnly.isNotEmpty()) {
        val arr = JSONArray()
        localOnly.forEach { arr.put(it.toSyncJson(convParam, archiveTargetName(it.targetConv.ifBlank { convAtStart }))) }
        try {
            withContext(Dispatchers.IO) { client.spaceSaveArchives(arr) }
        } catch (_: Exception) {
            // 失败留到下次同步。
        }
    }
    // 4) 合并:服务端为准 + 本地尚未同步成功的。
    val fromServer = serverList.map { r ->
        SpaceArchive(
            id = r.id,
            title = r.title.ifBlank { getString(R.string.space_archive_title, r.items.size) },
            targetConv = r.conv,
            created = r.created,
            items = r.items.map { toArchiveItemLoose(it) },
        )
    }
    val merged = (fromServer + localOnly).distinctBy { it.id }.sortedByDescending { it.created }
    writeLocalArchives(convAtStart, merged)
    if (activeConv == convAtStart) archives = merged
}

/**
 * 导入归档 JSON(Web 导出的 archives_*.json / Android 导出或服务端快照均可):
 * 数组元素支持 {id,title,targetName,type,created,items} + 可选 conv/targetConv。
 * 没有会话字段的旧文件落到当前会话;id 冲突时自动换新 id。
 */
internal fun SpaceActivity.importSpaceArchivesJson(text: String) {
    val rows: JSONArray? = try {
        val trimmed = text.trim()
        when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("archives")
            else -> null
        }
    } catch (_: Exception) {
        null
    }
    if (rows == null || rows.length() == 0) {
        toast(getString(R.string.space_archive_import_invalid))
        return
    }
    val selfConvId = conversations.firstOrNull { it.isSelf }?.id.orEmpty()
    val activeParam = canonicalConvId(activeConv)
    val payload = JSONArray()
    var count = 0
    for (i in 0 until rows.length()) {
        val o = rows.optJSONObject(i) ?: continue
        val hasConv = o.has("conv") || o.has("targetConv")
        val targetRaw = if (hasConv) o.optString("conv").ifBlank { o.optString("targetConv") } else activeConv
        val targetParam = canonicalConvId(targetRaw)
        val targetConv = if (targetParam.isEmpty()) selfConvId else targetParam
        val itemsArr = o.optJSONArray("items") ?: JSONArray()
        val items = (0 until itemsArr.length()).mapNotNull { j ->
            itemsArr.optJSONObject(j)?.let { toArchiveItemLoose(it) }
        }.filter { it.text.isNotBlank() || it.sender.isNotBlank() }
        if (items.isEmpty()) continue
        val existing = readLocalArchives(targetConv).map { it.id }.toMutableSet()
        if (targetConv == activeConv) archives.forEach { existing += it.id }
        var id = o.optString("id").trim()
        if (id.isBlank() || id in existing) id = "arc-${System.currentTimeMillis()}-$i"
        val archive = SpaceArchive(
            id = id,
            title = o.optString("title").trim().ifBlank { getString(R.string.space_archive_title, items.size) },
            targetConv = targetConv,
            created = o.optLong("created").takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000),
            items = items,
        )
        val localList = readLocalArchives(targetConv).filterNot { it.id == archive.id }
        writeLocalArchives(targetConv, (listOf(archive) + localList).sortedByDescending { it.created })
        payload.put(archive.toSyncJson(targetParam, archiveTargetName(targetConv)))
        count++
    }
    if (count == 0) {
        toast(getString(R.string.space_archive_import_invalid))
        return
    }
    archives = readLocalArchives(activeConv)
    toast(getString(R.string.space_archive_imported, count))
    if (payload.length() > 0) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.spaceSaveArchives(payload) }
            } catch (_: Exception) {
                // 离线:本地已保存,下次 syncArchives 补传。
            }
        }
    }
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
    uploadArchive(archive)
    exitSelect()
    toast(getString(R.string.space_archive_created, items.size))
}

internal fun SpaceActivity.deleteSpaceArchive(id: String) {
    val idx = archives.indexOfFirst { it.id == id }
    if (idx < 0) return
    val removed = archives[idx]
    archives = archives.filterNot { it.id == id }
    saveArchives()
    enqueueArchiveDelete(id)
    // 与 Web 对齐：删除后提供撤销入口，撤销时把归档按原位置放回。
    sheets.show {
        ActionSheet(
            state = ActionSheetState(
                title = getString(R.string.space_archive_deleted),
                items = listOf(
                    ActionItem(
                        label = getString(R.string.space_undo),
                        onClick = {
                            sheets.dismiss()
                            val list = archives.toMutableList()
                            list.add(idx.coerceIn(0, list.size), removed)
                            archives = list
                            saveArchives()
                            uploadArchive(removed)
                            toast(getString(R.string.space_undo_done))
                        },
                    ),
                ),
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun SpaceActivity.renameSpaceArchive(id: String, title: String) {
    val next = title.trim()
    if (next.isBlank()) return
    archives = archives.map { if (it.id == id) it.copy(title = next) else it }
    saveArchives()
    archives.firstOrNull { it.id == id }?.let { uploadArchive(it) }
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
    // 与 Web rowsToMarkdown 一致：标题 + 发言人/设备/时间 + 引用 + 正文 + 附件清单。
    val body = starredMessages.joinToString("\n\n") { m ->
        val who = listOf(senderName(m), m.deviceName).filter { it.isNotBlank() }.joinToString(" · ")
        val reply = if (m.replyTo > 0) {
            val detail = if (m.replyText.isNotBlank()) {
                getString(R.string.space_export_reply_ref_detail, m.replyText)
            } else ""
            getString(R.string.space_export_reply_ref, m.replyTo, detail)
        } else ""
        val atts = m.attachments.joinToString("\n") { getString(R.string.space_export_attachment_line, it.name) }
        val text = m.text
        buildString {
            append("### $who · ${fmtTime(m.created)}\n\n")
            if (reply.isNotEmpty()) append("$reply\n\n")
            if (text.isNotEmpty()) append(text)
            if (atts.isNotEmpty()) append(if (text.isEmpty()) "" else "\n").append(atts)
        }
    }
    val path = writeSpaceExport("stars_${activeConv.ifBlank { "self" }}.md", "# ${getString(R.string.space_export_stars_header)}\n\n$body")
    toast(getString(R.string.space_archive_export_done, path))
}

/** 单条归档导出为 Markdown（与 Web exportArchive 一致）。 */
internal fun SpaceActivity.exportSpaceArchive(archive: SpaceArchive) {
    if (archive.items.isEmpty()) {
        toast(getString(R.string.space_archive_export_none))
        return
    }
    val body = archive.items.joinToString("\n\n") { i ->
        val reply = if (i.quote.isNotBlank()) getString(R.string.space_export_reply_quote, i.quote) + "\n\n" else ""
        val who = listOf(i.sender, i.device).filter { it.isNotBlank() }.joinToString(" · ")
        "### $who · ${i.time}\n\n$reply${i.text}"
    }
    val path = writeSpaceExport("${archive.title}.md", "# ${archive.title}\n\n$body")
    toast(getString(R.string.space_archive_export_done, path))
}

/** 导出全部归档为 JSON 快照（与 Web exportAllArchives 一致）。 */
internal fun SpaceActivity.exportSpaceArchives() {
    if (archives.isEmpty()) {
        toast(getString(R.string.space_archive_export_none))
        return
    }
    val arr = JSONArray()
    archives.forEach { a ->
        val items = JSONArray()
        a.items.forEach { items.put(it.toJson()) }
        val conv = a.targetConv.ifBlank { activeConv }
        arr.put(
            JSONObject()
                .put("id", a.id)
                .put("title", a.title)
                .put("targetConv", a.targetConv)
                // conv/targetName/type 与 Web 导出口径一致,方便跨端导入知道归属会话。
                .put("conv", canonicalConvId(conv))
                .put("targetName", archiveTargetName(conv))
                .put("type", "archive")
                .put("created", a.created)
                .put("items", items),
        )
    }
    val path = writeSpaceExport("archives_${activeConv.ifBlank { "self" }}.json", arr.toString(2))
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
            toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e)))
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
                            toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e)))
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
