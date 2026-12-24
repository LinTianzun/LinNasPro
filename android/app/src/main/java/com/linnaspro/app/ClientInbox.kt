package com.linnaspro.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * 上传收集箱(服务端 server/inbox.go)的客户端模型与 API。
 *
 * 收集箱是给匿名访客的「只上传、不浏览」入口:访客上传先落到服务端的待审核区,
 * 本机用户审核后再归档到创建时选定的目标目录或直接丢弃;支持编辑、免审核自动归档、
 * 审核历史与撤销入库。
 */

/** 待审核区里的一个文件。 */
data class InboxPendingFile(
    val name: String,
    val size: Long,
    val mtime: Long,
    val ext: String = "",
    val uploader: String = "",
    val message: String = "",
)

/** 审核历史记录(已入库 / 已拒绝)。 */
data class InboxRecord(
    val id: String,
    val name: String,
    val size: Long,
    val ext: String = "",
    val uploader: String = "",
    val message: String = "",
    val status: String = "",
    val modTime: Long = 0L,
    val reviewedAt: Long = 0L,
    val reviewedBy: String = "",
    val storedVpath: String = "",
    val storedName: String = "",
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
    val description: String = "",
    val autoApprove: Boolean = false,
    val disabled: Boolean = false,
    val records: List<InboxRecord> = emptyList(),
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

private fun inboxExtOfName(name: String): String {
    val i = name.lastIndexOf('.')
    return if (i > 0) name.substring(i + 1).lowercase() else ""
}

private fun parseRecord(o: JSONObject): InboxRecord = InboxRecord(
    id = o.optString("id"),
    name = o.optString("name"),
    size = o.optLong("size"),
    ext = o.optString("ext").ifBlank { inboxExtOfName(o.optString("name")) },
    uploader = o.optString("uploader"),
    message = o.optString("message"),
    status = o.optString("status"),
    modTime = o.optLong("modTime"),
    reviewedAt = o.optLong("reviewedAt"),
    reviewedBy = o.optString("reviewedBy"),
    storedVpath = o.optString("storedVpath"),
    storedName = o.optString("storedName"),
)

private fun parseInboxItem(o: JSONObject): InboxItem {
    val pendingArr = o.optJSONArray("pending") ?: JSONArray()
    val pending = (0 until pendingArr.length()).mapNotNull { i ->
        val p = pendingArr.optJSONObject(i) ?: return@mapNotNull null
        val name = p.optString("name")
        InboxPendingFile(
            name = name,
            size = p.optLong("size"),
            // 服务端字段是 modTime;兼容旧字段 mtime。
            mtime = if (p.has("modTime")) p.optLong("modTime") else p.optLong("mtime"),
            ext = p.optString("ext").ifBlank { inboxExtOfName(name) },
            uploader = p.optString("uploader"),
            message = p.optString("message"),
        )
    }
    val recArr = o.optJSONArray("records") ?: JSONArray()
    val records = (0 until recArr.length()).mapNotNull { i ->
        recArr.optJSONObject(i)?.let { parseRecord(it) }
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
        description = o.optString("description"),
        autoApprove = o.optBoolean("autoApprove"),
        disabled = o.optBoolean("disabled"),
        records = records,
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

/** GET /api/inbox → 收集箱列表(含待审核文件与审核历史)。 */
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
    description: String = "",
    autoApprove: Boolean = false,
): InboxCreateResult {
    val body = JSONObject()
        .put("name", name)
        .put("description", description)
        .put("targetVpath", targetVpath)
        .put("expiresHours", expiresHours)
        .put("maxFiles", maxFiles)
        .put("maxFileMb", maxFileMb)
        .put("allowedExts", JSONArray(allowedExts))
        .put("password", password)
        .put("autoApprove", autoApprove)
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

/** POST /api/inbox/update → 编辑收集箱配置(有效期从保存时重新计算)。 */
internal fun LinNasProClient.inboxUpdate(
    id: String,
    name: String,
    description: String,
    targetVpath: String,
    expiresHours: Int,
    maxFiles: Int,
    maxFileMb: Int,
    allowedExts: List<String>,
    password: String,
    clearPassword: Boolean,
    autoApprove: Boolean,
    disabled: Boolean,
) {
    val body = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("description", description)
        .put("targetVpath", targetVpath)
        .put("expiresHours", expiresHours)
        .put("maxFiles", maxFiles)
        .put("maxFileMb", maxFileMb)
        .put("allowedExts", JSONArray(allowedExts))
        .put("password", password)
        .put("clearPassword", clearPassword)
        .put("autoApprove", autoApprove)
        .put("disabled", disabled)
    post("/api/inbox/update", body.toString())
}

/** DELETE /api/inbox?id= → 删除收集箱(待审核文件一并清除)。 */
internal fun LinNasProClient.inboxDelete(id: String) {
    del("/api/inbox", mapOf("id" to id))
}

/** POST /api/inbox/discard → 拒绝 / 丢弃待审核文件(进入已拒绝记录)。 */
internal fun LinNasProClient.inboxDiscard(id: String, names: List<String>): InboxMoveResult {
    val body = JSONObject().put("id", id).put("names", JSONArray(names)).toString()
    return parseMoveResult(post("/api/inbox/discard", body))
}

/** POST /api/inbox/archive → 把待审核文件归档到收集箱的目标目录。 */
internal fun LinNasProClient.inboxArchive(id: String, names: List<String>): InboxMoveResult {
    val body = JSONObject().put("id", id).put("names", JSONArray(names)).toString()
    return parseMoveResult(post("/api/inbox/archive", body))
}

/** POST /api/inbox/restore → 撤销已入库记录,把文件移回待审核区。 */
internal fun LinNasProClient.inboxRestore(id: String, recordId: String) {
    val body = JSONObject().put("id", id).put("recordId", recordId).toString()
    post("/api/inbox/restore", body)
}