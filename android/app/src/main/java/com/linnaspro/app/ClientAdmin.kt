package com.linnaspro.app

import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

// ---------- 系统管理 / 运维 / 设备 / 备份 API:C② 从 LinNasClient.kt 拆出 ----------

/**
 * 分块上传失败分流:服务端任务中心请求暂停时返回 409 + code=upload_paused,
 * 这里转成 UploadInterrupted(cancelled=false) 让 worker 优雅停止(保留 .part 进度、
 * 不计失败、不重试),等 resume 后从 offset 续传。非暂停错误返回 null,由调用方按原逻辑抛 ApiException。
 */
internal fun JSONArray.toListEntry(): List<Entry> = (0 until length()).mapNotNull { i ->
    val o = optJSONObject(i) ?: return@mapNotNull null
    Entry(o.getString("name"), o.getBoolean("isDir"), o.getLong("size"), o.getLong("modTime"))
}

// ---- API ----

internal fun LinNasProClient.health(): Boolean = try {
    val text = get("/api/health")
    JSONObject(text).optBoolean("ok")
} catch (_: Exception) {
    false
}

/** 服务端版本号(读 /api/health)。 */
/** 服务端版本号(读 /api/health)。 */

/** 服务端版本号(读 /api/health)。 */
/** 服务端版本号(读 /api/health)。 */
internal fun LinNasProClient.version(): String = try {
    JSONObject(get("/api/health")).optString("version", "")
} catch (_: Exception) {
    ""
}

/** 服务端自定义显示名(读 /api/health 的 name;服务端未设置时回退 "LinNasPro")。 */
/** 服务端自定义显示名(读 /api/health 的 name;服务端未设置时回退 "LinNasPro")。 */

/** 服务端自定义显示名(读 /api/health 的 name;服务端未设置时回退 "LinNasPro")。 */
/** 服务端自定义显示名(读 /api/health 的 name;服务端未设置时回退 "LinNasPro")。 */
internal fun LinNasProClient.serverName(): String = try {
    JSONObject(get("/api/health")).optString("name", "")
} catch (_: Exception) {
    ""
}

internal fun LinNasProClient.backupPrefs(): BackupPrefs {
    val o = JSONObject(get("/api/backup/prefs"))
    val arr = o.optJSONArray("keys") ?: JSONArray()
    return BackupPrefs(
        dir = o.optString("dir"),
        keys = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } },
        lastTs = o.optLong("lastTs"),
    )
}

/** 仅上传有变化的字段,避免每次携带整份指纹集合。 */
/** 仅上传有变化的字段,避免每次携带整份指纹集合。 */

/** 仅上传有变化的字段,避免每次携带整份指纹集合。 */
/** 仅上传有变化的字段,避免每次携带整份指纹集合。 */
internal fun LinNasProClient.backupSave(
    dir: String? = null,
    addKeys: List<String> = emptyList(),
    clearKeys: Boolean = false,
    lastTs: Long? = null,
) {
    val body = JSONObject()
    if (dir != null) body.put("dir", dir)
    if (addKeys.isNotEmpty()) body.put("addKeys", JSONArray(addKeys))
    if (clearKeys) body.put("clearKeys", true)
    if (lastTs != null && lastTs > 0) body.put("lastTs", lastTs)
    if (body.length() == 0) return
    post("/api/backup/prefs", body.toString())
}

/** 一台设备最近一次相册备份的状态(服务端按 X-Device-Id 归并)。 */
data class BackupDevice(
    val id: String,
    val name: String,
    val dir: String,
    val enabled: Boolean,
    val wifiOnly: Boolean,
    val result: String,
    val uploaded: Int,
    val skipped: Int,
    val failed: Int,
    val keys: Int,
    val lastTs: Long,
    val ranAt: Long,
)

/**
 * 上报本设备的相册备份状态。服务端从请求头读取 X-Device-Id / X-Device-Name,
 * 因此同一账号在多台手机上开启备份时,Web 设备页能分别展示每台设备的最近结果。
 */
/**
 * 上报本设备的相册备份状态。服务端从请求头读取 X-Device-Id / X-Device-Name,
 * 因此同一账号在多台手机上开启备份时,Web 设备页能分别展示每台设备的最近结果。
 */

/**
 * 上报本设备的相册备份状态。服务端从请求头读取 X-Device-Id / X-Device-Name,
 * 因此同一账号在多台手机上开启备份时,Web 设备页能分别展示每台设备的最近结果。
 */
/**
 * 上报本设备的相册备份状态。服务端从请求头读取 X-Device-Id / X-Device-Name,
 * 因此同一账号在多台手机上开启备份时,Web 设备页能分别展示每台设备的最近结果。
 */
internal fun LinNasProClient.backupReport(
    enabled: Boolean,
    wifiOnly: Boolean,
    dir: String,
    result: String,
    uploaded: Int = 0,
    skipped: Int = 0,
    failed: Int = 0,
    keys: Int = 0,
    lastTs: Long = 0,
    state: String = "",
    total: Int = 0,
) {
    val body = JSONObject()
        .put("dir", dir)
        .put("enabled", enabled)
        .put("wifiOnly", wifiOnly)
        .put("result", result)
        .put("uploaded", uploaded)
        .put("skipped", skipped)
        .put("failed", failed)
        .put("keys", keys)
        .put("lastTs", lastTs)
        .put("ranAt", System.currentTimeMillis() / 1000)
        .put("state", state)
        .put("total", total)
    post("/api/backup/report", body.toString())
}

/**
 * 拉取本设备的远程控制指令(paused|resume|retry,空串表示无)。
 * 由轻量命令检查 worker 周期轮询;指令粘滞保留,据 controlAt 识别新指令。
 */
/**
 * 拉取本设备的远程控制指令(paused|resume|retry,空串表示无)。
 * 由轻量命令检查 worker 周期轮询;指令粘滞保留,据 controlAt 识别新指令。
 */

/**
 * 拉取本设备的远程控制指令(paused|resume|retry,空串表示无)。
 * 由轻量命令检查 worker 周期轮询;指令粘滞保留,据 controlAt 识别新指令。
 */
/**
 * 拉取本设备的远程控制指令(paused|resume|retry,空串表示无)。
 * 由轻量命令检查 worker 周期轮询;指令粘滞保留,据 controlAt 识别新指令。
 */
internal fun LinNasProClient.backupCommand(): LinNasProClient.BackupCommand {
    val o = JSONObject(get("/api/backup/command"))
    return LinNasProClient.BackupCommand(
        deviceId = o.optString("deviceId"),
        control = o.optString("control"),
        controlAt = o.optLong("controlAt"),
    )
}

/** 远程控制指令。 */

/** 当前账号下各设备的最近备份状态(按最近运行时间倒序)。 */
/** 当前账号下各设备的最近备份状态(按最近运行时间倒序)。 */
internal fun LinNasProClient.backupDevices(): List<BackupDevice> {
    val o = JSONObject(get("/api/backup/devices"))
    val arr = o.optJSONArray("devices") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val d = arr.optJSONObject(i) ?: return@mapNotNull null
        BackupDevice(
            id = d.optString("id"),
            name = d.optString("name"),
            dir = d.optString("dir"),
            enabled = d.optBoolean("enabled"),
            wifiOnly = d.optBoolean("wifiOnly"),
            result = d.optString("result"),
            uploaded = d.optInt("uploaded"),
            skipped = d.optInt("skipped"),
            failed = d.optInt("failed"),
            keys = d.optInt("keys"),
            lastTs = d.optLong("lastTs"),
            ranAt = d.optLong("ranAt"),
        )
    }
}

/**
 * 批量查询备份目录(含子目录)中是否已有同名同大小的文件。
 * 返回与 items 等长的布尔列表;请求失败返回空列表,调用方降级为根层判断。
 */
/**
 * 批量查询备份目录(含子目录)中是否已有同名同大小的文件。
 * 返回与 items 等长的布尔列表;请求失败返回空列表,调用方降级为根层判断。
 */

/**
 * 批量查询备份目录(含子目录)中是否已有同名同大小的文件。
 * 返回与 items 等长的布尔列表;请求失败返回空列表,调用方降级为根层判断。
 */
/**
 * 批量查询备份目录(含子目录)中是否已有同名同大小的文件。
 * 返回与 items 等长的布尔列表;请求失败返回空列表,调用方降级为根层判断。
 */
internal fun LinNasProClient.backupExists(dir: String, items: List<Pair<String, Long>>): List<Boolean> {
    if (items.isEmpty()) return emptyList()
    val arr = JSONArray()
    items.forEach { (name, size) ->
        arr.put(JSONObject().put("name", name).put("size", size))
    }
    val body = JSONObject().put("dir", dir).put("items", arr).toString()
    val o = JSONObject(post("/api/backup/exists", body))
    val flags = o.optJSONArray("existing") ?: return emptyList()
    return (0 until items.size).map { flags.optBoolean(it) }
}

internal fun LinNasProClient.settingsInfo(): JSONObject = JSONObject(get(P_SETTINGS))

internal fun LinNasProClient.updateToken(newToken: String) {
    post(P_SETTINGS, JSONObject().put("token", newToken).toString())
}

internal fun LinNasProClient.devices(): List<Device> = try {
    val arr = JSONArray(get("/api/devices"))
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        Device(
            id = o.optString("id"),
            ip = o.optString("ip"),
            ua = o.optString("ua"),
            name = o.optString("name"),
            alias = o.optString("alias"),
            blocked = o.optBoolean("blocked"),
            online = o.optBoolean("online"),
            first = o.optLong("first"),
            last = o.optLong("last"),
            count = o.optLong("count"),
        )
    }
} catch (_: Exception) {
    emptyList()
}

internal fun LinNasProClient.clearDevices() {
    post("/api/devices/clear", "{}")
}

/** 保存设备别名 / 禁止状态(仅管理员)。 */
/** 保存设备别名 / 禁止状态(仅管理员)。 */

/** 保存设备别名 / 禁止状态(仅管理员)。 */
/** 保存设备别名 / 禁止状态(仅管理员)。 */
internal fun LinNasProClient.updateDevice(id: String, alias: String, blocked: Boolean) {
    post(
        "/api/devices/update",
        JSONObject().put("id", id).put("alias", alias).put("blocked", blocked).toString(),
    )
}

/** 踢掉该设备的全部登录会话,返回被注销的会话数(仅管理员)。 */
/** 踢掉该设备的全部登录会话,返回被注销的会话数(仅管理员)。 */

/** 踢掉该设备的全部登录会话,返回被注销的会话数(仅管理员)。 */
/** 踢掉该设备的全部登录会话,返回被注销的会话数(仅管理员)。 */
internal fun LinNasProClient.kickDevice(id: String): Int =
    JSONObject(post("/api/devices/kick", JSONObject().put("id", id).toString())).optInt("revoked")

/** 告警列表 + 未读数(/api/alerts)。 */
/** 告警列表 + 未读数(/api/alerts)。 */

/** 告警列表 + 未读数(/api/alerts)。 */
/** 告警列表 + 未读数(/api/alerts)。 */
internal fun LinNasProClient.alerts(): JSONObject = JSONObject(get("/api/alerts"))

/** 标记告警已读;all=true 表示全部(任意登录角色)。 */
/** 标记告警已读;all=true 表示全部(任意登录角色)。 */

/** 标记告警已读;all=true 表示全部(任意登录角色)。 */
/** 标记告警已读;all=true 表示全部(任意登录角色)。 */
internal fun LinNasProClient.ackAlerts(ids: List<String>, all: Boolean = false): JSONObject {
    val arr = JSONArray()
    ids.forEach { arr.put(it) }
    return JSONObject(
        post("/api/alerts/ack", JSONObject().put("ids", arr).put("all", all).toString()),
    )
}

// ---- 存储分析(只读) ----

internal fun LinNasProClient.storageSummary(): JSONObject = JSONObject(get("/api/storage/summary"))

/** 存储空间趋势(GET /api/storage/trend):total.points 是按小时采样,weekDeltaBytes 为近 7 天增量。 */
internal fun LinNasProClient.storageTrend(days: Int = 30): JSONObject =
    JSONObject(get("/api/storage/trend", mapOf("days" to days.toString())))

/** 空间构成(GET /api/storage/breakdown):group=kind 时按 视频/图片/音频/其他 聚合。 */
internal fun LinNasProClient.storageBreakdown(group: String = "kind", limit: Int = 8): JSONObject =
    JSONObject(get("/api/storage/breakdown", mapOf("group" to group, "limit" to limit.toString())))

/** 大文件列表(按大小倒序)。 */
/** 大文件列表(按大小倒序)。 */

/** 大文件列表(按大小倒序)。 */
/** 大文件列表(按大小倒序)。 */
internal fun LinNasProClient.storageLarge(limit: Int = 20, minSizeMB: Int = 100): JSONObject =
    JSONObject(
        get(
            "/api/storage/large",
            mapOf(
                "limit" to limit.toString(),
                "minSizeMB" to minSizeMB.toString(),
                "sort" to "size",
            ),
        ),
    )

internal fun LinNasProClient.duplicateScan(minSizeMB: Int = 1): JSONObject =
    JSONObject(post("/api/storage/duplicates/scan", JSONObject().put("minSizeMB", minSizeMB).toString()))

internal fun LinNasProClient.duplicateStatus(): JSONObject = JSONObject(get("/api/storage/duplicates"))

internal fun LinNasProClient.patrolStatus(): JSONObject = JSONObject(get("/api/storage/patrol/status"))

internal fun LinNasProClient.patrolLast(limit: Int = 10): JSONObject =
    JSONObject(get("/api/storage/patrol/last", mapOf("limit" to limit.toString())))

internal fun LinNasProClient.organizeRules(): JSONObject = JSONObject(get("/api/organize/rules"))

internal fun LinNasProClient.organizeJobs(): JSONObject = JSONObject(get("/api/organize/jobs"))

/** 物理磁盘健康(/api/disks/health,管理员;结果服务端缓存 5 分钟)。 */
/** 物理磁盘健康(/api/disks/health,管理员;结果服务端缓存 5 分钟)。 */

/** 物理磁盘健康(/api/disks/health,管理员;结果服务端缓存 5 分钟)。 */
/** 物理磁盘健康(/api/disks/health,管理员;结果服务端缓存 5 分钟)。 */
internal fun LinNasProClient.disksHealth(lib: String = ""): JSONObject =
    JSONObject(get("/api/disks/health", if (lib.isBlank()) emptyMap() else mapOf("lib" to lib)))

/**
 * 一键清理建议(GET /api/storage/suggestions):聚合重复文件 / 大文件 / 长期未动三类建议,
 * 响应 {items:[{id,kind,title,detail,bytes,count,paths[]}],totalReclaimBytes,generatedAt}。
 * lib 为空表示全部库。
 */
internal fun LinNasProClient.storageSuggestions(lib: String? = null): JSONObject =
    JSONObject(
        get(
            "/api/storage/suggestions",
            if (lib.isNullOrBlank()) emptyMap() else mapOf("lib" to lib),
        ),
    )

/** 内容索引状态(/api/content/status)。 */
/** 内容索引状态(/api/content/status)。 */

/** 内容索引状态(/api/content/status)。 */
/** 内容索引状态(/api/content/status)。 */
internal fun LinNasProClient.contentStatus(): JSONObject = JSONObject(get("/api/content/status"))

/** 正文搜索(/api/search/content),返回按文件聚合的命中。 */
/** 正文搜索(/api/search/content),返回按文件聚合的命中。 */

/** 正文搜索(/api/search/content),返回按文件聚合的命中。 */
/** 正文搜索(/api/search/content),返回按文件聚合的命中。 */
internal fun LinNasProClient.searchContent(q: String, limit: Int = 50, lib: String = ""): List<ContentHit> {
    val params = mutableMapOf("q" to q, "limit" to limit.toString())
    if (lib.isNotEmpty()) params["lib"] = lib
    val o = JSONObject(get("/api/search/content", params))
    val arr = o.optJSONArray("hits") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val h = arr.optJSONObject(i) ?: return@mapNotNull null
        val sn = h.optJSONArray("snippets")
        val snippets = if (sn == null) emptyList() else (0 until sn.length()).mapNotNull { k ->
            sn.optJSONObject(k)?.optString("text")
        }
        ContentHit(
            vpath = h.optString("path"),
            name = h.optString("name"),
            size = h.optLong("size"),
            snippets = snippets,
        )
    }
}

/** 最近播放/继续观看(/api/playback/recent)。 */
/** 最近播放/继续观看(/api/playback/recent)。 */

/** GET /api/auth/status → {multiUser, userCount, idleLockMinutes}。 */
/** GET /api/auth/status → {multiUser, userCount, idleLockMinutes}。 */
internal fun LinNasProClient.authStatus(): JSONObject = JSONObject(get("/api/auth/status"))

/** POST /api/auth/login;成功把会话写进 ServerConfig。 */
/** POST /api/auth/login;成功把会话写进 ServerConfig。 */

/** POST /api/auth/login;成功把会话写进 ServerConfig。 */
/** POST /api/auth/login;成功把会话写进 ServerConfig。 */
internal fun LinNasProClient.login(username: String, password: String): LoginResp {
    val text = post(
        "/api/auth/login",
        JSONObject().put("username", username).put("password", password).toString()
    )
    val o = JSONObject(text)
    val resp = LoginResp(
        token = o.getString("token"),
        username = o.optString("username", username),
        role = o.optString("role", "user"),
        idleLockMinutes = o.optInt("idleLockMinutes"),
        mustChangePassword = o.optBoolean("mustChangePassword"),
    )
    // T-09:三字段原子写入,避免并发读到「新 token + 旧角色」的撕裂态。
    ServerConfig.setSession(resp.token, resp.username, resp.role)
    ServerConfig.multiUser = true
    ServerConfig.mustChangePassword = resp.mustChangePassword
    return resp
}

/** GET /api/auth/me → MeResp(未登录时 username 为空)。 */
/** GET /api/auth/me → MeResp(未登录时 username 为空)。 */

/** GET /api/auth/me → MeResp(未登录时 username 为空)。 */
/** GET /api/auth/me → MeResp(未登录时 username 为空)。 */
/** 把服务端返回的头像相对路径转成带令牌的绝对直链。 */
internal fun LinNasProClient.urlOfAvatar(raw: String): String {
    if (raw.isBlank()) return ""
    val q = raw.substringAfter('?', "")
    val params = q.split('&').mapNotNull { part ->
        val i = part.indexOf('=')
        if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
    }.toMap()
    return url("/api/auth/avatar", params, withToken = true)
}

internal fun LinNasProClient.authMe(): MeResp {
    val o = JSONObject(get("/api/auth/me"))
    val me = MeResp(
        username = o.optString("username"),
        role = o.optString("role"),
        multiUser = o.optBoolean("multiUser"),
        idleLockMinutes = o.optInt("idleLockMinutes"),
        mustChangePassword = o.optBoolean("mustChangePassword"),
        displayName = o.optString("displayName"),
        // 服务端给的是相对路径 /api/auth/avatar?id=&v=;图片直链要拼绝对地址并带 token。
        avatarUrl = urlOfAvatar(o.optString("avatarUrl")),
        avatarVersion = o.optInt("avatarVersion"),
    )
    ServerConfig.mustChangePassword = me.mustChangePassword
    return me
}

/**
 * POST /api/auth/logout;只退出「本次会话」，不抹身份与指纹凭据。
 *
 * 旧实现 finally 里 Prefs.clearSession()+clearSessionMeta() 会把 sess_user/sess_base_url
 * 与加密凭据一并清掉，导致退出登录后指纹按钮还在、点开却报「还没有保存登录信息」。
 * 现在只清 token（clearSessionToken），保留身份与 bio 凭据，供指纹重登换新 token。
 */
/**
 * POST /api/auth/logout;只退出「本次会话」，不抹身份与指纹凭据。
 *
 * 旧实现 finally 里 Prefs.clearSession()+clearSessionMeta() 会把 sess_user/sess_base_url
 * 与加密凭据一并清掉，导致退出登录后指纹按钮还在、点开却报「还没有保存登录信息」。
 * 现在只清 token（clearSessionToken），保留身份与 bio 凭据，供指纹重登换新 token。
 */

/**
 * POST /api/auth/logout;只退出「本次会话」，不抹身份与指纹凭据。
 *
 * 旧实现 finally 里 Prefs.clearSession()+clearSessionMeta() 会把 sess_user/sess_base_url
 * 与加密凭据一并清掉，导致退出登录后指纹按钮还在、点开却报「还没有保存登录信息」。
 * 现在只清 token（clearSessionToken），保留身份与 bio 凭据，供指纹重登换新 token。
 */
/**
 * POST /api/auth/logout;只退出「本次会话」，不抹身份与指纹凭据。
 *
 * 旧实现 finally 里 Prefs.clearSession()+clearSessionMeta() 会把 sess_user/sess_base_url
 * 与加密凭据一并清掉，导致退出登录后指纹按钮还在、点开却报「还没有保存登录信息」。
 * 现在只清 token（clearSessionToken），保留身份与 bio 凭据，供指纹重登换新 token。
 */
internal fun LinNasProClient.logout() {
    val st = ServerConfig.sessionToken
    try {
        if (st.isNotBlank()) post("/api/auth/logout", "{}")
    } finally {
        Prefs.clearSessionToken()
        ServerConfig.mustChangePassword = false
    }
}

// ---- M7 回收站 ----

/** GET /api/trash?lib= → 回收站条目(lib 为空=全部存储库)。 */
/** GET /api/trash?lib= → 回收站条目(lib 为空=全部存储库)。 */

/** GET /api/audit?limit= → 操作日志(倒序,管理端用)。 */
/** GET /api/audit?limit= → 操作日志(倒序,管理端用)。 */
internal fun LinNasProClient.audit(limit: Int = 100): List<AuditEntry> = try {
    val arr = JSONArray(get("/api/audit", mapOf("limit" to limit.toString())))
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        AuditEntry(
            time = o.optLong("time"),
            user = o.optString("user"),
            ip = o.optString("ip"),
            action = o.optString("action"),
            method = o.optString("method"),
            path = o.optString("path"),
            target = o.optString("target"),
            status = o.optInt("status"),
        )
    }
} catch (_: Exception) {
    emptyList()
}

// ---- 分块上传(顺序读流,断点续传) ----

/** 上传中断(暂停/取消)信号。 */

/**
 * GET /api/auth/sessions → 活跃会话(非管理员仅本人)。
 *
 * 注意:这里**不再吞异常**——失败交给调用方显示错误态。此前返回 emptyList 会把
 * 「没登录/网络失败」伪装成「没有会话」,页面看起来一片空白。
 */
internal fun LinNasProClient.sessions(): List<SessionInfo> {
    val arr = JSONObject(get("/api/auth/sessions")).optJSONArray("sessions") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { i ->
        val s = arr.optJSONObject(i) ?: return@mapNotNull null
        SessionInfo(
            id = s.optString("id"),
            userId = s.optLong("userId"),
            username = s.optString("username"),
            role = s.optString("role"),
            ip = s.optString("ip"),
            created = s.optLong("created"),
            lastSeen = s.optLong("lastSeen"),
            current = s.optBoolean("current"),
        )
    }
}

/** POST /api/auth/revoke {id} → 吊销的会话数。 */
/** POST /api/auth/revoke {id} → 吊销的会话数。 */

/** POST /api/auth/revoke {id} → 吊销的会话数。 */
/** POST /api/auth/revoke {id} → 吊销的会话数。 */
internal fun LinNasProClient.revokeSession(id: String): Int {
    val text = post("/api/auth/revoke", JSONObject().put("id", id).toString())
    return JSONObject(text).optInt("count")
}

// ---- 用户管理(管理员) ----

/** GET /api/users → 全部用户。 */
/** GET /api/users → 全部用户。 */

/** GET /api/users → 全部用户。 */
/** GET /api/users → 全部用户。 */
internal fun LinNasProClient.users(): List<ServerUser> = try {
    val arr = JSONArray(get("/api/users"))
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        ServerUser(
            id = o.optString("id"),
            username = o.optString("username"),
            role = o.optString("role"),
            createdAt = o.optLong("createdAt"),
            disabled = o.optBoolean("disabled"),
            displayName = o.optString("displayName"),
            avatarUrl = o.optString("avatarUrl"),
            avatarVersion = o.optInt("avatarVersion"),
            mustChangePassword = o.optBoolean("mustChangePassword"),
        )
    }
} catch (_: Exception) {
    emptyList()
}

/** POST /api/users {username,password,role} → 新建用户。 */
/** POST /api/users {username,password,role} → 新建用户。 */

/** POST /api/users {username,password,role} → 新建用户。 */
/** POST /api/users {username,password,role} → 新建用户。 */
internal fun LinNasProClient.createUser(username: String, password: String, role: String) {
    post("/api/users",
        JSONObject().put("username", username).put("password", password).put("role", role).toString())
}

/** POST /api/users/update {id,password?,role?} → 修改用户(密码/角色)。 */
/** POST /api/users/update {id,password?,role?} → 修改用户(密码/角色)。 */

/** POST /api/users/update {id,password?,role?} → 修改用户(密码/角色)。 */
/** POST /api/users/update {id,password?,role?} → 修改用户(密码/角色)。 */
internal fun LinNasProClient.updateUser(id: String, password: String?, role: String?, disabled: Boolean? = null) {
    val o = JSONObject().put("id", id)
    if (!password.isNullOrBlank()) o.put("password", password)
    if (!role.isNullOrBlank()) o.put("role", role)
    if (disabled != null) o.put("disabled", disabled)
    post("/api/users/update", o.toString())
}

/** DELETE /api/users?id= → 删除用户。 */
/** DELETE /api/users?id= → 删除用户。 */

/** DELETE /api/users?id= → 删除用户。 */
/** DELETE /api/users?id= → 删除用户。 */
internal fun LinNasProClient.deleteUser(id: String) {
    del("/api/users", mapOf("id" to id))
}

/** POST /api/users/password {oldPassword,newPassword} → 修改自己的密码。 */
/** POST /api/users/password {oldPassword,newPassword} → 修改自己的密码。 */

/** POST /api/users/password {oldPassword,newPassword} → 修改自己的密码。 */
/** POST /api/users/password {oldPassword,newPassword} → 修改自己的密码。 */
internal fun LinNasProClient.changeMyPassword(oldPassword: String, newPassword: String) {
    post("/api/users/password",
        JSONObject().put("oldPassword", oldPassword).put("newPassword", newPassword).toString())
    // 改密成功后服务端清除 mustChangePassword 标记;本地同步解除强制改密。
    ServerConfig.mustChangePassword = false
}

// ---- 维护清理 / 设置细项 ----

/** POST /api/maintenance/cleanup → {trashRemoved,transcodeRemoved,freedMB}。 */
/** POST /api/maintenance/cleanup → {trashRemoved,transcodeRemoved,freedMB}。 */

/** POST /api/maintenance/cleanup → {trashRemoved,transcodeRemoved,freedMB}。 */
/** POST /api/maintenance/cleanup → {trashRemoved,transcodeRemoved,freedMB}。 */
internal fun LinNasProClient.maintenanceCleanup(): JSONObject = JSONObject(post("/api/maintenance/cleanup", "{}"))

/** POST /api/settings 更新部分设置项(token/idleLockMinutes/trashRetentionDays/transcodeCacheMB)。 */
/** POST /api/settings 更新部分设置项(token/idleLockMinutes/trashRetentionDays/transcodeCacheMB)。 */

/** POST /api/settings 更新部分设置项(token/idleLockMinutes/trashRetentionDays/transcodeCacheMB)。 */
/** POST /api/settings 更新部分设置项(token/idleLockMinutes/trashRetentionDays/transcodeCacheMB)。 */
internal fun LinNasProClient.settingsUpdate(fields: Map<String, Any>): JSONObject {
    val o = JSONObject()
    for ((k, v) in fields) o.put(k, v)
    return JSONObject(post(P_SETTINGS, o.toString()))
}

// ---- 保险箱:改密码 / 新建文件夹 ----

/** POST /api/vault/password {oldPassword,newPassword} → 修改保险箱密码(成功后所有保险箱会话失效)。 */
/** POST /api/libs/update {id,name,path,readOnly,enabled} → 更新存储库。 */

/** GET /api/index/status → {scanning,note,fileCount,lastScan} + stats。 */
/** GET /api/index/status → {scanning,note,fileCount,lastScan} + stats。 */
internal fun LinNasProClient.indexStatus(): JSONObject = JSONObject(get("/api/index/status"))

/** POST /api/reindex → 触发重建索引。 */
/** POST /api/reindex → 触发重建索引。 */

/** POST /api/reindex → 触发重建索引。 */
/** POST /api/reindex → 触发重建索引。 */
internal fun LinNasProClient.reindex() {
    post("/api/reindex", "{}")
}

// ---- 网络唤醒(WoL) ----

/** GET /api/wol → 已保存的唤醒主机。 */
/** GET /api/wol → 已保存的唤醒主机。 */

/** GET /api/wol → 已保存的唤醒主机。 */
/** GET /api/wol → 已保存的唤醒主机。 */
internal fun LinNasProClient.wolList(): List<WolHost> = try {
    val arr = JSONObject(get("/api/wol")).optJSONArray("hosts") ?: JSONArray()
    (0 until arr.length()).mapNotNull { i ->
        val h = arr.optJSONObject(i) ?: return@mapNotNull null
        WolHost(h.optString("id"), h.optString("name"), h.optString("mac"))
    }
} catch (_: Exception) {
    emptyList()
}

/** POST /api/wol {name,mac} → 保存主机。 */
/** POST /api/wol {name,mac} → 保存主机。 */

/** POST /api/wol {name,mac} → 保存主机。 */
/** POST /api/wol {name,mac} → 保存主机。 */
internal fun LinNasProClient.wolAdd(name: String, mac: String): WolHost {
    val h = JSONObject(post("/api/wol", JSONObject().put("name", name).put("mac", mac).toString()))
        .optJSONObject("host")
    return WolHost(h?.optString("id") ?: "", h?.optString("name") ?: name, h?.optString("mac") ?: mac)
}

/** DELETE /api/wol?id= → 删除主机。 */
/** DELETE /api/wol?id= → 删除主机。 */

/** DELETE /api/wol?id= → 删除主机。 */
/** DELETE /api/wol?id= → 删除主机。 */
internal fun LinNasProClient.wolDelete(id: String) {
    del("/api/wol", mapOf("id" to id))
}

/** POST /api/wol/send {mac,addr?} → 发送唤醒魔术包。 */
/** POST /api/wol/send {mac,addr?} → 发送唤醒魔术包。 */

/** POST /api/wol/send {mac,addr?} → 发送唤醒魔术包。 */
/** POST /api/wol/send {mac,addr?} → 发送唤醒魔术包。 */
internal fun LinNasProClient.wolSend(mac: String, addr: String = "") {
    val o = JSONObject().put("mac", mac)
    if (addr.isNotBlank()) o.put("addr", addr)
    post("/api/wol/send", o.toString())
}
