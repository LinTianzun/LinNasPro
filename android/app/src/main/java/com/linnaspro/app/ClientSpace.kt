package com.linnaspro.app

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import com.linnaspro.app.ui.space.SpaceConversation
import com.linnaspro.app.ui.space.SpaceConversationLast
import com.linnaspro.app.ui.space.SpaceConversationMember
import com.linnaspro.app.ui.space.SpacePeer
import com.linnaspro.app.ui.space.SpacePeerDevice

// ---------- 对话空间(Space)API:C② 从 LinNasClient.kt 拆出 ----------

internal fun JSONObject.toSpaceAttachment(): SpaceAttachment = SpaceAttachment(
    id = optString("id"),
    name = optString("name"),
    size = optLong("size"),
    mime = optString("mime"),
    created = optLong("created"),
    url = optString("url"),
    thumbUrl = optString("thumbUrl"),
)

internal fun JSONObject.toSpaceMessage(): SpaceMessage {
    val arr = optJSONArray("attachments") ?: JSONArray()
    return SpaceMessage(
        seq = optLong("seq"),
        kind = optString("kind", "text"),
        text = optString("text"),
        sender = optString("sender"),
        clientId = optString("clientId"),
        deviceId = optString("deviceId"),
        deviceName = optString("deviceName"),
        platform = optString("platform"),
        created = optLong("created"),
        attachments = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.toSpaceAttachment()
        },
        replyTo = optLong("replyTo"),
        replySender = optString("replySender"),
        replyText = optString("replyText"),
        starred = optBoolean("starred"),
        pinned = optBoolean("pinned"),
        recalled = optBoolean("recalled"),
        reactions = (optJSONArray("reactions") ?: JSONArray()).let { rs ->
            (0 until rs.length()).mapNotNull { i ->
                rs.optJSONObject(i)?.let { r ->
                    val devs = r.optJSONArray("devices") ?: JSONArray()
                    SpaceReaction(
                        emoji = r.optString("emoji"),
                        devices = (0 until devs.length()).map { d -> devs.optString(d) },
                    )
                }
            }
        },
    )
}

/** 按游标拉取消息:after 增量补齐,before 向前翻历史,都为 0 取最近一页;q 非空时按正文/附件名搜索。 */

/** 按游标拉取消息:after 增量补齐,before 向前翻历史,都为 0 取最近一页;q 非空时按正文/附件名搜索。 */
internal fun LinNasProClient.spaceMessages(
    after: Long = 0,
    before: Long = 0,
    limit: Int = 50,
    q: String = "",
    conv: String = "",
    starred: Boolean = false,
): SpaceListResp {
    val query = mutableMapOf("limit" to limit.toString())
    if (after > 0) query["after"] = after.toString()
    if (before > 0) query["before"] = before.toString()
    val keyword = q.trim()
    if (keyword.isNotEmpty()) query["q"] = keyword
    // starred=1 走服务端全历史收藏查询,不再受首屏 50 条限制。
    if (starred) query["starred"] = "1"
    // 自会话 id 形如 self:<owner>,等价于「不带 conv」;直接省略,兼容旧服务端。
    val convParam = if (conv.startsWith("${SpaceConversation.SELF}:")) "" else conv.trim()
    if (convParam.isNotEmpty()) query["conv"] = convParam
    val o = JSONObject(get("/api/space/messages", query))
    val arr = o.optJSONArray("messages") ?: JSONArray()
    val msgs = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.toSpaceMessage() }
    return SpaceListResp(
        messages = msgs,
        latest = o.optLong("latest"),
        query = o.optString("query"),
        total = o.optLong("total"),
    )
}

/** 发送文字和/或附件;clientId 用于离线重试幂等,replyTo > 0 表示引用回复。 */

/** 发送文字和/或附件;clientId 用于离线重试幂等,replyTo > 0 表示引用回复。 */
internal fun LinNasProClient.spaceSend(
    text: String,
    attachments: List<String> = emptyList(),
    clientId: String = "",
    replyTo: Long = 0,
    conv: String = "",
): SpaceMessage {
    val body = JSONObject().put("text", text)
    if (clientId.isNotBlank()) body.put("clientId", clientId)
    if (attachments.isNotEmpty()) body.put("attachments", JSONArray(attachments))
    if (replyTo > 0) body.put("replyTo", replyTo)
    val convParam = if (conv.startsWith("${SpaceConversation.SELF}:")) "" else conv.trim()
    if (convParam.isNotEmpty()) body.put("conv", convParam)
    return JSONObject(post("/api/space/messages", body.toString())).toSpaceMessage()
}

internal fun LinNasProClient.spaceDelete(seq: Long) {
    post("/api/space/messages/delete", JSONObject().put("seq", seq).toString())
}

// ---------- 交互态:收藏 / 置顶 / 表情 / 撤回 / 删除撤销 / 会话标记 ----------
// 服务端 conv 省略等价 self 会话。

private fun spaceConvParam(conv: String): String =
    if (conv.startsWith("${SpaceConversation.SELF}:")) "" else conv.trim()

internal fun LinNasProClient.spaceStar(conv: String, seq: Long, starred: Boolean): SpaceMessage {
    val body = JSONObject().put("seq", seq).put("starred", starred)
    val c = spaceConvParam(conv); if (c.isNotEmpty()) body.put("conv", c)
    return JSONObject(post("/api/space/messages/star", body.toString())).toSpaceMessage()
}

internal fun LinNasProClient.spacePin(conv: String, seq: Long, pinned: Boolean): SpaceMessage {
    val body = JSONObject().put("seq", seq).put("pinned", pinned)
    val c = spaceConvParam(conv); if (c.isNotEmpty()) body.put("conv", c)
    return JSONObject(post("/api/space/messages/pin", body.toString())).toSpaceMessage()
}

internal fun LinNasProClient.spaceReaction(conv: String, seq: Long, emoji: String, add: Boolean): SpaceMessage {
    val body = JSONObject().put("seq", seq).put("emoji", emoji).put("add", add)
    val c = spaceConvParam(conv); if (c.isNotEmpty()) body.put("conv", c)
    return JSONObject(post("/api/space/messages/reaction", body.toString())).toSpaceMessage()
}

internal fun LinNasProClient.spaceRecall(conv: String, seq: Long) {
    val body = JSONObject().put("seq", seq)
    val c = spaceConvParam(conv); if (c.isNotEmpty()) body.put("conv", c)
    post("/api/space/messages/recall", body.toString())
}

internal fun LinNasProClient.spaceSoftDelete(conv: String, seq: Long) {
    val body = JSONObject().put("seq", seq)
    val c = spaceConvParam(conv); if (c.isNotEmpty()) body.put("conv", c)
    post("/api/space/messages/soft-delete", body.toString())
}

internal fun LinNasProClient.spaceRestore(conv: String, seq: Long) {
    val body = JSONObject().put("seq", seq)
    val c = spaceConvParam(conv); if (c.isNotEmpty()) body.put("conv", c)
    post("/api/space/messages/restore", body.toString())
}

internal fun LinNasProClient.spaceMessageOne(conv: String, seq: Long): SpaceMessage {
    val query = mutableMapOf("seq" to seq.toString())
    val c = spaceConvParam(conv); if (c.isNotEmpty()) query["conv"] = c
    return JSONObject(get("/api/space/message", query)).toSpaceMessage()
}

internal fun LinNasProClient.spaceConvFlags(conv: String, pinned: Boolean? = null, unread: Boolean? = null) {
    val body = JSONObject()
    val c = spaceConvParam(conv); if (c.isNotEmpty()) body.put("conv", c)
    pinned?.let { body.put("pinned", it) }
    unread?.let { body.put("unread", it) }
    post("/api/space/conversations/flags", body.toString())
}

/** POST /api/space/messages/delete {conv, seqs:[]}:批量删除所选消息及其附件。 */
internal fun LinNasProClient.spaceDeleteBatch(conv: String, seqs: List<Long>) {
    val body = JSONObject().put("conv", conv).put("seqs", JSONArray(seqs))
    post("/api/space/messages/delete", body.toString())
}

/** POST /api/space/messages/forward {fromConv, seqs:[], toConv}:把多条消息转发到目标会话。 */
internal fun LinNasProClient.spaceForward(fromConv: String, seqs: List<Long>, toConv: String) {
    val body = JSONObject().put("fromConv", fromConv).put("seqs", JSONArray(seqs)).put("toConv", toConv)
    post("/api/space/messages/forward", body.toString())
}

// ---------- 归档合集(服务端同步,按账号隔离;Web 与 Android 共用同一份) ----------

/** 服务端归档条目:字段与 Web SpaceArchive 对齐,items 原样保留 JSON 对象。 */
internal data class RemoteSpaceArchive(
    val id: String,
    val conv: String,
    val title: String,
    val targetName: String,
    val type: String,
    val created: Long,
    val items: List<JSONObject>,
)

internal fun LinNasProClient.spaceArchives(): List<RemoteSpaceArchive> {
    val o = JSONObject(get("/api/space/archives"))
    val arr = o.optJSONArray("archives") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { i ->
        val a = arr.optJSONObject(i) ?: return@mapNotNull null
        val itemsArr = a.optJSONArray("items") ?: JSONArray()
        val items = (0 until itemsArr.length()).mapNotNull { j -> itemsArr.optJSONObject(j) }
        RemoteSpaceArchive(
            id = a.optString("id"),
            conv = a.optString("conv"),
            title = a.optString("title"),
            targetName = a.optString("targetName"),
            type = a.optString("type", "archive"),
            created = a.optLong("created"),
            items = items,
        )
    }.filter { it.id.isNotBlank() }
}

internal fun LinNasProClient.spaceSaveArchives(archives: JSONArray) {
    post("/api/space/archives", JSONObject().put("archives", archives).toString())
}

internal fun LinNasProClient.spaceDeleteArchive(id: String) {
    post("/api/space/archives/delete", JSONObject().put("id", id).toString())
}

/**
 * POST /api/space/attachments/zip {conv, seqs:[]}:把所选消息的附件在服务端打包成 zip,
 * 以字节流写进 [out]。非 2xx 抛 [ApiException]。
 */
internal fun LinNasProClient.spaceDownloadZipTo(
    conv: String,
    seqs: List<Long>,
    out: java.io.OutputStream,
) {
    val payload = JSONObject().put("conv", conv).put("seqs", JSONArray(seqs)).toString()
        .toRequestBody("application/json; charset=utf-8".toMediaType())
    val req = Request.Builder()
        .url(url("/api/space/attachments/zip"))
        .post(payload)
        .withSession()
        .build()
    http.newCall(req).execute().use { resp ->
        if (resp.code == 429) throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
        if (!resp.isSuccessful) throw ApiException(parseErr(resp.body?.string().orEmpty(), resp.code))
        val body = resp.body ?: throw IOException("empty response")
        body.byteStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
        out.flush()
    }
}

/**
 * 把存储库里的文件作为链接分享到对话空间。
 * 服务端会校验路径、保险箱/回收站与单文件上限,失败时返回可读错误信息。
 */

/**
 * 订阅对话空间 SSE(/api/space/events?after=):后台线程按行解析 event:/data:,
 * 把 message / delete / catchup 与 seq 交给 [onEvent]。回调在后台线程,UI 侧自行切主线程。
 * 流结束或异常时回调 [onClosed];主动 [SpaceEventStream.close] 不触发回调。
 */
internal fun LinNasProClient.spaceSubscribe(
    after: Long,
    onEvent: (type: String, seq: Long) -> Unit,
    onClosed: (Exception?) -> Unit = {},
): SpaceEventStream {
    val req = Request.Builder()
        .url(url("/api/space/events", mapOf("after" to after.coerceAtLeast(0).toString())))
        .header("Accept", "text/event-stream")
        .withSession()
        .build()
    val call = http.newCall(req)
    val stream = SpaceEventStream { call.cancel() }
    Thread({
        var error: Exception? = null
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw ApiException(parseErr(resp.body?.string().orEmpty(), resp.code))
                }
                val source = resp.body?.source() ?: throw IOException("连接已关闭")
                var event = ""
                val data = StringBuilder()
                while (!stream.isClosed) {
                    val line = source.readUtf8Line() ?: break
                    when {
                        line.isEmpty() -> {
                            if (data.isNotEmpty()) {
                                parseSpaceSseEvent(event, data.toString())?.let { (type, seq) ->
                                    onEvent(type, seq)
                                }
                            }
                            event = ""
                            data.setLength(0)
                        }
                        line.startsWith("event:") -> event = line.substring(6).trim()
                        line.startsWith("data:") -> {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.substring(5).trim())
                        }
                        // ": ping" 心跳与 "retry:" 行忽略
                    }
                }
            }
        } catch (e: Exception) {
            error = e
        }
        if (!stream.isClosed) onClosed(error)
    }, "space-sse").apply {
        isDaemon = true
        start()
    }
    return stream
}

/** 解析单条 SSE 事件;只认 message / delete / catchup,seq 非法时返回 null。 */

/** 解析单条 SSE 事件;只认 message / delete / catchup,seq 非法时返回 null。 */
internal fun parseSpaceSseEvent(event: String, data: String): Pair<String, Long>? {
    val fallback = event.ifBlank { "message" }
    if (fallback != "message" && fallback != "delete" && fallback != "catchup") return null
    return try {
        val o = JSONObject(data)
        val seq = o.optLong("seq")
        if (seq <= 0) null else o.optString("type").ifBlank { fallback } to seq
    } catch (_: Exception) {
        null
    }
}

internal fun JSONObject.toSpaceStatus(): SpaceStatus = SpaceStatus(
    latest = optLong("latest"),
    readSeq = optLong("readSeq"),
    unread = optLong("unread"),
    messageCount = optLong("messageCount"),
    attachmentBytes = optLong("attachmentBytes"),
    quotaBytes = optLong("quotaBytes"),
    maxFileBytes = optLong("maxFileBytes"),
    retentionDays = optInt("retentionDays"),
)

internal fun LinNasProClient.spaceStatus(): SpaceStatus = JSONObject(get("/api/space/status")).toSpaceStatus()

internal fun LinNasProClient.spaceMarkRead(seq: Long, conv: String = ""): SpaceStatus {
    val body = JSONObject().put("seq", seq)
    val convParam = if (conv.startsWith("${SpaceConversation.SELF}:")) "" else conv.trim()
    if (convParam.isNotEmpty()) body.put("conv", convParam)
    return JSONObject(post("/api/space/read", body.toString())).toSpaceStatus()
}

internal fun LinNasProClient.spaceCleanup(all: Boolean = true): SpaceCleanupResp {
    val o = JSONObject(post("/api/space/cleanup", JSONObject().put("all", all).toString()))
    return SpaceCleanupResp(
        deletedMessages = o.optLong("deletedMessages"),
        deletedAttachments = o.optLong("deletedAttachments"),
        freedBytes = o.optLong("freedBytes"),
        status = o.optJSONObject("status")?.toSpaceStatus()
            ?: throw ApiException("清理完成但未返回空间状态"),
    )
}

/** 附件直链(令牌由 X-Token 头携带),可直接交给 Coil / DownloadManager。 */

/** 附件直链(令牌由 X-Token 头携带),可直接交给 Coil / DownloadManager。 */
/**
 * 附件直链。B7:令牌走 X-Token 头,URL 里不再带 ?token=。
 * [withToken] 仅供「把 URL 交给无法自定义请求头的第三方组件」(如 ACTION_VIEW 外部应用)。
 */
internal fun LinNasProClient.spaceAttachmentUrl(
    id: String,
    download: Boolean = false,
    withToken: Boolean = false,
): String =
    url("/api/space/attachment", buildMap {
        put("id", id)
        if (download) put("dl", "1")
    }, withToken = withToken)

/** 把附件显式保存到普通存储库目录,返回实际文件名。 */

/** 把附件显式保存到普通存储库目录,返回实际文件名。 */
internal fun LinNasProClient.spaceSaveAttachment(id: String, vpath: String): String {
    val o = JSONObject(
        post("/api/space/attachments/save",
            JSONObject().put("id", id).put("vpath", vpath).toString()),
    )
    return o.optString("name")
}

/**
 * 上传对话附件:init 走 /api/space/upload/init,分块与完成复用通用上传协议,
 * 完成后返回附件元数据(而不是普通上传的 vpath)。
 */

/**
 * 上传对话附件:init 走 /api/space/upload/init,分块与完成复用通用上传协议,
 * 完成后返回附件元数据(而不是普通上传的 vpath)。
 */
internal fun LinNasProClient.spaceUpload(
    streamFactory: () -> InputStream,
    size: Long,
    name: String,
    mime: String,
    onProgress: (Long) -> Unit = {},
    control: LinNasProClient.UploadControl? = null,
): SpaceAttachment {
    val init = JSONObject(
        post("/api/space/upload/init",
            JSONObject().put("name", name).put("size", size).put("mime", mime).toString()),
    )
    val uploadId = init.getString("uploadId")
    control?.uploadId = uploadId
    var sent = init.getLong("received")
    val chunkSize = init.getLong("chunkSize").takeIf { it > 0 } ?: UPLOAD_CHUNK_FALLBACK
    val buffer = ByteArray(minOf(chunkSize, size).toInt().coerceAtLeast(1))

    streamFactory().use { input ->
        var skipped = 0L
        while (skipped < sent) {
            val n = input.skip(sent - skipped)
            if (n <= 0) break
            skipped += n
        }
        while (sent < size) {
            if (control != null && (control.paused || control.cancelled)) {
                throw LinNasProClient.UploadInterrupted(control.cancelled)
            }
            val chunkLen = minOf(chunkSize, size - sent).toInt()
            var off = 0
            while (off < chunkLen) {
                val n = input.read(buffer, off, chunkLen - off)
                if (n <= 0) throw IOException("读取文件提前结束")
                off += n
            }
            val body: RequestBody = buffer.toRequestBody("application/octet-stream".toMediaType(), 0, chunkLen)
            val req = Request.Builder()
                .url(url("/api/upload/chunk", mapOf("id" to uploadId, "offset" to sent.toString())))
                .post(body).build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string() ?: ""
                if (!resp.isSuccessful) {
                    // 任务中心远程暂停:优雅停止(非失败),等 resume 续传。
                    throw uploadPauseSignal(text, resp.code) ?: ApiException(parseErr(text, resp.code))
                }
                sent = JSONObject(text).getLong("received")
                onProgress(sent)
            }
        }
    }
    if (control != null && control.cancelled) throw LinNasProClient.UploadInterrupted(true)
    val done = JSONObject(
        post("/api/upload/complete", JSONObject().put("uploadId", uploadId).toString())
    )
    return done.optJSONObject("attachment")?.toSpaceAttachment()
        ?: throw ApiException("上传完成但未返回附件信息")
}

// ---- v1.7.0:打包下载 / 会话 / 用户 / 维护 / 索引 / 网络唤醒 ----

/** 文件夹/文件打包成 zip 的下载地址(/api/zip?vpaths=a,b&name=x.zip)。 */


// ---- 会话 / 端账号(SPACE_CONVERSATIONS 多会话) ----

internal fun JSONObject.toSpacePeerDevice(): SpacePeerDevice = SpacePeerDevice(
    id = optString("id"),
    name = optString("name"),
    platform = optString("platform"),
    lastSeen = optString("lastSeen"),
    online = optBoolean("online"),
)

internal fun JSONObject.toSpacePeer(client: LinNasProClient): SpacePeer {
    val arr = optJSONArray("devices") ?: JSONArray()
    return SpacePeer(
        key = optString("key"),
        name = optString("name"),
        self = optBoolean("self"),
        devices = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toSpacePeerDevice() },
        avatarUrl = client.urlOfAvatar(optString("avatarUrl")),
    )
}

internal fun JSONObject.toSpaceConvMember(): SpaceConversationMember = SpaceConversationMember(
    key = optString("key"),
    name = optString("name"),
    isMe = optBoolean("isMe"),
)

internal fun JSONObject.toSpaceConvLast(): SpaceConversationLast? {
    val o = optJSONObject("last") ?: return null
    val seq = o.optLong("seq")
    if (seq <= 0) return null
    return SpaceConversationLast(
        seq = seq,
        text = o.optString("text"),
        kind = o.optString("kind"),
        created = o.optLong("created"),
        sender = o.optString("sender"),
    )
}

internal fun JSONObject.toSpaceConversation(): SpaceConversation {
    val arr = optJSONArray("members") ?: JSONArray()
    return SpaceConversation(
        id = optString("id"),
        kind = optString("kind", SpaceConversation.SELF),
        title = optString("title"),
        members = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toSpaceConvMember() },
        last = toSpaceConvLast(),
        unread = optInt("unread"),
        updated = optString("updated"),
        owner = optBoolean("owner"),
        pinned = optBoolean("pinned"),
    )
}

/** GET /api/space/conversations:当前账号可见的全部会话(含隐式自会话)。 */
internal fun LinNasProClient.spaceConversations(): List<SpaceConversation> {
    val o = JSONObject(get("/api/space/conversations"))
    val arr = o.optJSONArray("items") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toSpaceConversation() }
}

/** 附件落盘目录(按账号,相对数据目录 space/drop)。 */
internal data class SpaceDropDir(val dir: String, val defaultDir: String)

/** GET /api/space/drop-dir */
internal fun LinNasProClient.spaceDropDir(): SpaceDropDir {
    val o = JSONObject(get("/api/space/drop-dir"))
    return SpaceDropDir(
        dir = o.optString("dir"),
        defaultDir = o.optString("default", "Chat/my_device"),
    )
}

/** POST /api/space/drop-dir */
internal fun LinNasProClient.setSpaceDropDir(dir: String): String {
    val o = JSONObject(post("/api/space/drop-dir", JSONObject().put("dir", dir).toString()))
    return o.optString("dir", dir)
}

/** 落盘根下的一级目录。 */
internal data class SpaceDropDirEntry(val name: String, val path: String)

/** GET /api/space/drop-dir/list?path=:落盘目录选择器的一层列表。 */
internal data class SpaceDropDirListing(
    val path: String,
    val parent: String,
    val root: Boolean,
    val base: String,
    val dirs: List<SpaceDropDirEntry>,
    val current: String,
)

/** GET /api/space/drop-dir/list */
internal fun LinNasProClient.spaceDropDirList(path: String = ""): SpaceDropDirListing {
    val o = JSONObject(get("/api/space/drop-dir/list", mapOf("path" to path)))
    val arr = o.optJSONArray("dirs") ?: JSONArray()
    val dirs = (0 until arr.length()).mapNotNull { i ->
        val d = arr.optJSONObject(i) ?: return@mapNotNull null
        val name = d.optString("name")
        if (name.isEmpty()) null else SpaceDropDirEntry(name, d.optString("path"))
    }
    return SpaceDropDirListing(
        path = o.optString("path"),
        parent = o.optString("parent"),
        root = o.optBoolean("root"),
        base = o.optString("base"),
        dirs = dirs,
        current = o.optString("current"),
    )
}

/** POST /api/space/drop-dir/mkdir */
internal fun LinNasProClient.mkdirSpaceDropDir(dir: String): String {
    val o = JSONObject(post("/api/space/drop-dir/mkdir", JSONObject().put("dir", dir).toString()))
    return o.optString("dir", dir)
}

/** GET /api/space/peers:可对话的账号及其设备。 */
internal fun LinNasProClient.spacePeers(): List<SpacePeer> {
    val o = JSONObject(get("/api/space/peers"))
    val arr = o.optJSONArray("accounts") ?: o.optJSONArray("items") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toSpacePeer(this) }
}

/** POST /api/space/conversations:新建单聊(kind=direct,1 个成员)或群聊(kind=group,>=2 个成员)。 */
internal fun LinNasProClient.spaceCreateConversation(
    kind: String,
    members: List<String>,
    title: String = "",
): SpaceConversation {
    val body = JSONObject().put("kind", kind).put("members", JSONArray(members))
    if (title.isNotBlank()) body.put("title", title)
    return JSONObject(post("/api/space/conversations", body.toString())).toSpaceConversation()
}

/** POST /api/space/conversations/update:群主改标题(成员增删接口预留)。 */
internal fun LinNasProClient.spaceUpdateConversation(id: String, title: String): SpaceConversation {
    val body = JSONObject().put("id", id).put("title", title)
    return JSONObject(post("/api/space/conversations/update", body.toString())).toSpaceConversation()
}

/** POST /api/space/conversations/leave:退出会话(自会话不可退)。 */
internal fun LinNasProClient.spaceLeaveConversation(id: String) {
    post("/api/space/conversations/leave", JSONObject().put("id", id).toString())
}

/** DELETE /api/space/conversations?id=:群主删除会话。 */
internal fun LinNasProClient.spaceDeleteConversation(id: String) {
    val req = Request.Builder()
        .url(url("/api/space/conversations", mapOf("id" to id)))
        .delete()
        .withSession()
        .build()
    http.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) throw ApiException(parseErr(resp.body?.string().orEmpty(), resp.code))
    }
}

/** 附件直链:优先用服务端随消息返回的签名 url(带 exp/sig),为空时才按 id 回落拼接。 */
internal fun LinNasProClient.spaceAttachmentUrl(a: SpaceAttachment, download: Boolean = false): String =
    absoluteUrl(a.url.ifBlank { spaceAttachmentUrl(a.id, download) })

/**
 * 附件缩略图直链:优先用服务端返回的签名 [SpaceAttachment.thumbUrl](带 exp/sig),
 * 为空时按 id 回落拼接(仅供缩略图接口,固定宽度 320)。图片不调用本方法。
 */
internal fun LinNasProClient.spaceAttachmentThumbUrl(a: SpaceAttachment): String =
    absoluteUrl(a.thumbUrl.ifBlank { url("/api/space/attachment/thumb", mapOf("id" to a.id, "w" to "320")) })

/**
 * 下载附件字节写入 [out](批量下载),signedUrl 非空时直接用(签名已在 URL 里),否则按 id 生成带令牌直链。
 * onProgress 回传(已读字节, 总字节;未知时为负)。
 */
internal fun LinNasProClient.spaceDownloadAttachmentTo(
    id: String,
    signedUrl: String,
    out: java.io.OutputStream,
    onProgress: (Long, Long) -> Unit = { _, _ -> },
) {
    val target = absoluteUrl(signedUrl.ifBlank { spaceAttachmentUrl(id, download = true, withToken = true) })
    val req = Request.Builder().url(target).get().build()
    http.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) throw ApiException(parseErr(resp.body?.string().orEmpty(), resp.code))
        val body = resp.body ?: throw IOException("empty response")
        val total = body.contentLength()
        var read = 0L
        body.byteStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                read += n
                onProgress(read, if (total > 0) total else -1L)
            }
        }
        out.flush()
    }
}
