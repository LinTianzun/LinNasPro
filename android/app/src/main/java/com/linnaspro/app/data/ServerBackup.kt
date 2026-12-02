package com.linnaspro.app.data

import com.linnaspro.app.LinNasProClient
import org.json.JSONObject

/** 服务端异地备份的一次运行结果。 */
data class ServerBackupRun(
    val ok: Boolean,
    val startedAt: Long,
    val finishedAt: Long,
    val file: String,
    val message: String,
)

/** `GET /api/system/backup/status` 的映射结果。 */
data class ServerBackupStatus(
    val enabled: Boolean,
    val target: String,
    val intervalHours: Int,
    val keep: Int,
    val hasPassword: Boolean,
    val running: Boolean,
    val health: String,
    val lastRun: ServerBackupRun?,
    val lastSuccessAt: Long,
    val nextRunAt: Int,
    val archiveCount: Int,
    val archiveBytes: Long,
    val staleAfterHours: Int,
)

private fun JSONObject.runOf(): ServerBackupRun = ServerBackupRun(
    ok = optBoolean("ok"),
    startedAt = optLong("startedAt"),
    finishedAt = optLong("finishedAt"),
    file = optString("file"),
    message = optString("message"),
)

internal fun LinNasProClient.serverBackupStatus(): ServerBackupStatus {
    val o = JSONObject(get("/api/system/backup/status"))
    return ServerBackupStatus(
        enabled = o.optBoolean("enabled"),
        target = o.optString("target"),
        intervalHours = o.optInt("intervalHours"),
        keep = o.optInt("keep"),
        hasPassword = o.optBoolean("hasPassword"),
        running = o.optBoolean("running"),
        health = o.optString("health", "idle"),
        lastRun = o.optJSONObject("lastRun")?.runOf(),
        lastSuccessAt = o.optLong("lastSuccessAt"),
        nextRunAt = o.optInt("nextRunAt"),
        archiveCount = o.optInt("archiveCount"),
        archiveBytes = o.optLong("archiveBytes"),
        staleAfterHours = o.optInt("staleAfterHours"),
    )
}

internal fun LinNasProClient.serverBackupRun(): Boolean {
    val o = JSONObject(post("/api/system/backup/run", "{}"))
    return o.optBoolean("ok")
}

/** 校验归档;返回服务端给的结果文案。 */
internal fun LinNasProClient.serverBackupVerify(file: String = ""): String {
    val body = if (file.isBlank()) "{}" else JSONObject().put("file", file).toString()
    val o = JSONObject(post("/api/system/backup/verify", body))
    return o.optString("message").ifBlank { o.toString() }
}
