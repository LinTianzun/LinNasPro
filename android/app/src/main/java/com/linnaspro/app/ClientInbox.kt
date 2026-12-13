package com.linnaspro.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * 上传收集箱(服务端 server/inbox.go,M56)的客户端模型与 API。
 *
 * 收集箱是给匿名访客的「只上传、不浏览」入口:访客上传先落到服务端的待审核区,
 * 本机用户审核后再归档到创建时选定的目标目录或直接丢弃。
 *
 * 这里只做 JSON 映射,不含界面逻辑;界面在 `ui/inbox/` 下。
 */

/** 待审核区里的一个文件。 */
data class InboxPendingFile(
    val name: String,
    val size: Long,
    val mtime: Long,
)

/** 管理端列表里的一项(GET /api/inbox 的 inboxView)。 */
data class InboxItem(
    val id: String,
    val name: String,
    val targetVpath: String,
    val targetName: String,
    val createdBy: String,
    val createdAt: Long,
    /** 过期时间(Unix 秒);0 表示永久有效。 */
    val expiresAt: Long,
    val maxFiles: Int,
    val maxFileMb: Int,
    val allowedExts: List<String>,
    val hasPassword: Boolean,
    val received: Int,
    val lastUploadAt: Long,
    val pending: List<InboxPendingFile>,
    val pendingBytes: Long,
)

/** POST /api/inbox 的返回。 */
data class InboxCreateResult(
    val id: String,
    val name: String,
    /** 相对路径,形如 `/c/<id>`;展示时拼上服务器基址。 */
    val url: String,
    val targetVpath: String,
    val expiresAt: Long,
    val maxFiles: Int,
    val maxFileMb: Int,
    val allowedExts: List<String>,
    val hasPassword: Boolean,
)

/** POST /api/inbox/archive 与 /discard 的统一返回。 */
data class InboxMoveResult(
    val ok: Boolean,
    val moved: Int,
    val removed: Int,
    val errors: List<String>,
)

private fun jsonStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
}

private fun parseInboxItem(o: JSONObject): InboxItem {
    val pendingArr = o.optJSONArray("pending") ?: JSONArray()
    val pending = (0 until pendingArr.length()).mapNotNull { i ->
        val p = pendingArr.optJSONObject(i) ?: return@mapNotNull null
        InboxPendingFile(
            name = p.optString("name"),
            size = p.optLong("size"),
            mtime = p.optLong("mtime"),
        )
    }
    return InboxItem(
        id = o.optString("id"),
        name = o.optString("name"),
        targetVpath = o.optString("targetVpath"),
        targetName = o.optString("targetName"),
        createdBy = o.optString("createdBy"),
        createdAt = o.optLong("createdAt"),
        expiresAt = o.optLong("expiresAt"),
        maxFiles = o.optInt("maxFiles"),
        maxFileMb = o.optInt("maxFileMb"),
        allowedExts = jsonStringList(o.optJSONArray("allowedExts")),
        hasPassword = o.optBoolean("hasPassword"),
        received = o.optInt("received"),
        lastUploadAt = o.optLong("lastUploadAt"),
        pending = pending,
        pendingBytes = o.optLong("pendingBytes"),
    )
}

private fun parseMoveResult(text: String): InboxMoveResult {
    val o = JSONObject(text)
    return InboxMoveResult(
        ok = o.optBoolean("ok"),
        moved = o.optInt("moved"),
        removed = o.optInt("removed"),
        errors = jsonStringList(o.optJSONArray("errors")),
    )
}

/** GET /api/inbox → 收集箱列表(含待审核文件)。 */
internal fun LinNasProClient.inboxList(): List<InboxItem> {
    val root = JSONObject(get("/api/inbox"))
    val arr = root.optJSONArray("items") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let { parseInboxItem(it) }
    }
}

/** POST /api/inbox → 新建收集箱。 */
internal fun LinNasProClient.inboxCreate(
    name: String,
    targetVpath: String,
    expiresHours: Int,
    maxFiles: Int,
    maxFileMb: Int,
    allowedExts: List<String>,
    password: String,
): InboxCreateResult {
    val body = JSONObject()
        .put("name", name)
        .put("targetVpath", targetVpath)
        .put("expiresHours", expiresHours)
        .put("maxFiles", maxFiles)
        .put("maxFileMb", maxFileMb)
        .put("allowedExts", JSONArray(allowedExts))
        .put("password", password)
    val o = JSONObject(post("/api/inbox", body.toString()))
    return InboxCreateResult(
        id = o.optString("id"),
        name = o.optString("name"),
        url = o.optString("url"),
        targetVpath = o.optString("targetVpath", targetVpath),
        expiresAt = o.optLong("expiresAt"),
        maxFiles = o.optInt("maxFiles", maxFiles),
        maxFileMb = o.optInt("maxFileMb", maxFileMb),
        allowedExts = jsonStringList(o.optJSONArray("allowedExts")),
        hasPassword = o.optBoolean("hasPassword"),
    )
}

/** DELETE /api/inbox?id= → 删除收集箱(待审核文件一并清除)。 */
internal fun LinNasProClient.inboxDelete(id: String) {
    del("/api/inbox", mapOf("id" to id))
}

/** POST /api/inbox/discard → 丢弃待审核文件。 */
internal fun LinNasProClient.inboxDiscard(id: String, names: List<String>): InboxMoveResult {
    val body = JSONObject().put("id", id).put("names", JSONArray(names)).toString()
    return parseMoveResult(post("/api/inbox/discard", body))
}

/** POST /api/inbox/archive → 把待审核文件归档到收集箱的目标目录。 */
internal fun LinNasProClient.inboxArchive(id: String, names: List<String>): InboxMoveResult {
    val body = JSONObject().put("id", id).put("names", JSONArray(names)).toString()
    return parseMoveResult(post("/api/inbox/archive", body))
}
