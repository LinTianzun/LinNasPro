package com.linnaspro.app

import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream

// ---------- 文件 / 媒体库 / 回收站 / 分享 API:C② 从 LinNasClient.kt 拆出 ----------

internal fun LinNasProClient.libs(): List<Library> = try {
    val arr = JSONArray(get("/api/libs"))
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val hideArr = o.optJSONArray("mediaHide")
        val hide = if (hideArr == null) emptyList()
        else (0 until hideArr.length()).mapNotNull { j ->
            hideArr.optString(j).takeIf { it.isNotBlank() }
        }
        Library(
            o.getString("id"), o.getString("name"), o.getString("path"),
            o.optBoolean("readOnly"), o.optBoolean("enabled", true),
            hide,
        )
    }
} catch (_: Exception) {
    emptyList()
}

internal fun LinNasProClient.ls(vpath: String): LsResp {
    val text = get("/api/ls", mapOf("vpath" to vpath))
    val o = JSONObject(text)
    val lib = o.optJSONObject("lib")
    val entries = o.optJSONArray("entries")?.toListEntry() ?: emptyList()
    val libObj = Library(
        lib?.optString("id") ?: "", lib?.optString("name") ?: "",
        lib?.optString("path") ?: "",
    )
    return LsResp(libObj, o.optString("path"), entries, o.optBoolean("exists"))
}

/** 跨设备播放进度：没有记录或调用失败时返回 null。 */
/** 跨设备播放进度：没有记录或调用失败时返回 null。 */

/**
 * 原始文件直链。B7:令牌走 X-Token 头(见 serverTokenInterceptor),URL 里不再带 ?token=。
 */
internal fun LinNasProClient.rawUrl(vpath: String, download: Boolean = false): String =
    url("/api/raw", buildMap {
        put("vpath", vpath)
        if (download) put("dl", "1")
    })

/**
 * 一次性下载票据(评审安全 #16):签发要登录,兑换免 token 且只能用一次,
 * 适合「复制直链」给浏览器 / 第三方打开——普通 /api/raw 要 X-Token 头,浏览器打不开。
 * 返回绝对 URL;失败返回 null,调用方退回 [rawUrl]。
 */
internal fun LinNasProClient.downloadTicketUrl(vpath: String): String? = try {
    val o = JSONObject(post("/api/downloads/ticket", JSONObject().put("vpath", vpath).toString()))
    val path = o.optString("url")
    if (path.isBlank()) null else url(path)
} catch (e: Exception) {
    null
}

/** 转码流地址(avi/rmvb 等):服务端 ffmpeg 边转边发。 */
/** 转码流地址(avi/rmvb 等):服务端 ffmpeg 边转边发。 */

/** 转码流地址(avi/rmvb 等):服务端 ffmpeg 边转边发。 */
/** 转码流地址(avi/rmvb 等):服务端 ffmpeg 边转边发。 */
internal fun LinNasProClient.streamUrl(
    vpath: String,
    startSec: Long = 0,
    forceTranscode: Boolean = false,
    profileId: String = "",
): String =
    url("/api/stream", buildMap {
        put("vpath", vpath)
        if (startSec > 0) put("t", startSec.toString())
        // force=1 让服务端对能直接播放的格式也走转码,用于解码失败后的兜底。
        if (forceTranscode) put("force", "1")
        // 画质档位(T04):profile 选档;/api/stream 需要显式 client=android,
        // 否则服务端会按 pc 校验,android 专属档位会被判 profile_not_applicable。
        if (profileId.isNotBlank()) {
            put("profile", profileId)
            put("client", "android")
        }
    })

/** 磁盘/存储库剩余空间。 */
/** 磁盘/存储库剩余空间。 */

/** 磁盘/存储库剩余空间。 */
/** 磁盘/存储库剩余空间。 */
internal fun LinNasProClient.disks(): List<DiskInfo> = try {
    val arr = JSONArray(get("/api/disks"))
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        DiskInfo(
            id = o.optString("id"),
            name = o.optString("name"),
            path = o.optString("path"),
            freeMB = o.optLong("freeMB"),
            totalMB = o.optLong("totalMB"),
        )
    }
} catch (_: Exception) {
    emptyList()
}

// ---- 移动 / 复制 / 设置 / 设备 / 保险箱 ----

internal fun LinNasProClient.move(vpaths: List<String>, dest: String) {
    post("/api/move", JSONObject().put("vpaths", JSONArray(vpaths)).put("dest", dest).toString())
}

internal fun LinNasProClient.copy(vpaths: List<String>, dest: String) {
    post("/api/copy", JSONObject().put("vpaths", JSONArray(vpaths)).put("dest", dest).toString())
}

internal fun LinNasProClient.fsDirs(path: String): JSONObject = JSONObject(get("/api/fs/dirs", mapOf("path" to path)))

internal fun LinNasProClient.addLibrary(name: String, path: String, readOnly: Boolean = false): Library {
    val text = post("/api/libs",
        JSONObject().put("name", name).put("path", path).put("readOnly", readOnly).toString())
    val o = JSONObject(text)
    return Library(
        o.optString("id"), o.optString("name"), o.optString("path"),
        o.optBoolean("readOnly"), o.optBoolean("enabled", true),
    )
}

/** 缩略图地址。 */
/** 缩略图地址。 */

/** 缩略图地址。 */
/** 缩略图地址。 */
internal fun LinNasProClient.thumbUrl(vpath: String, width: Int = 320): String =
    url("/api/thumb", mapOf("vpath" to vpath, "w" to width.toString()))

/** 媒体库列表(media3 索引):type = video/image/audio。 */
/** 媒体库列表(media3 索引):type = video/image/audio。 */

internal fun LinNasProClient.mkdir(vpath: String) {
    post("/api/mkdir", JSONObject().put("vpath", vpath).toString())
}

/** 在电脑本机按绝对路径新建目录(添加存储库用),服务端会补建缺失的父目录。 */
/** 在电脑本机按绝对路径新建目录(添加存储库用),服务端会补建缺失的父目录。 */

/** 在电脑本机按绝对路径新建目录(添加存储库用),服务端会补建缺失的父目录。 */
/** 在电脑本机按绝对路径新建目录(添加存储库用),服务端会补建缺失的父目录。 */
internal fun LinNasProClient.fsMkdir(path: String) {
    post("/api/fs/mkdir", JSONObject().put("path", path).toString())
}

internal fun LinNasProClient.rename(vpath: String, newName: String) {
    post("/api/rename", JSONObject().put("vpath", vpath).put("newName", newName).toString())
}

internal fun LinNasProClient.delete(vpath: String) {
    post("/api/delete", JSONObject().put("vpath", vpath).put("recursive", true).toString())
}

// ---- M7 多用户认证 ----

/** GET /api/auth/status → {multiUser, userCount, idleLockMinutes}。 */
/** GET /api/auth/status → {multiUser, userCount, idleLockMinutes}。 */

/** GET /api/trash?lib= → 回收站条目(lib 为空=全部存储库)。 */
/** GET /api/trash?lib= → 回收站条目(lib 为空=全部存储库)。 */
internal fun LinNasProClient.trash(lib: String = ""): List<TrashItem> {
    val text = get("/api/trash", if (lib.isBlank()) emptyMap() else mapOf("lib" to lib))
    val arr = JSONArray(text)
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        TrashItem(
            id = o.optString("id"),
            name = o.optString("name"),
            origPath = o.optString("origPath"),
            libId = o.optString("libId"),
            size = o.optLong("size"),
            modTime = o.optLong("modTime"),
            isDir = o.optBoolean("isDir"),
            trashedAt = o.optLong("trashedAt"),
        )
    }
}

/** POST /api/trash/restore → 恢复后的目标路径。 */
/** POST /api/trash/restore → 恢复后的目标路径。 */

/** POST /api/trash/restore → 恢复后的目标路径。 */
/** POST /api/trash/restore → 恢复后的目标路径。 */
internal fun LinNasProClient.trashRestore(id: String, lib: String): String {
    val text = post("/api/trash/restore",
        JSONObject().put("id", id).put("lib", lib).toString())
    return JSONObject(text).optString("restored")
}

/** POST /api/trash/delete → 彻底删除单个条目。 */
/** POST /api/trash/delete → 彻底删除单个条目。 */

/** POST /api/trash/delete → 彻底删除单个条目。 */
/** POST /api/trash/delete → 彻底删除单个条目。 */
internal fun LinNasProClient.trashDelete(id: String, lib: String) {
    post("/api/trash/delete", JSONObject().put("id", id).put("lib", lib).toString())
}

/** POST /api/trash/empty → 清空(可按存储库过滤),返回清理条数。 */
/** POST /api/trash/empty → 清空(可按存储库过滤),返回清理条数。 */

/** POST /api/trash/empty → 清空(可按存储库过滤),返回清理条数。 */
/** POST /api/trash/empty → 清空(可按存储库过滤),返回清理条数。 */
internal fun LinNasProClient.trashEmpty(lib: String = ""): Int {
    val body = if (lib.isBlank()) "{}" else JSONObject().put("lib", lib).toString()
    val text = post("/api/trash/empty", body)
    return JSONObject(text).optInt("count")
}

// ---- M7 分享链接 ----

/** POST /api/shares → {id,url,...}。 */
internal fun LinNasProClient.createShare(
    vpath: String,
    expiresHours: Int,
    password: String,
    allowDownload: Boolean,
    brandTitle: String = "",
    brandTagline: String = "",
    coverVPath: String = "",
): Share {
    val body = JSONObject()
        .put("vpath", vpath)
        .put("expiresHours", expiresHours)
        .put("password", password)
        .put("allowDownload", allowDownload)
    if (brandTitle.isNotBlank()) body.put("brandTitle", brandTitle.trim())
    if (brandTagline.isNotBlank()) body.put("brandTagline", brandTagline.trim())
    if (coverVPath.isNotBlank()) body.put("coverVPath", coverVPath.trim())
    val o = JSONObject(post("/api/shares", body.toString()))
    return Share(
        id = o.optString("id"),
        vpath = vpath,
        name = o.optString("name"),
        isDir = o.optBoolean("isDir"),
        createdBy = ServerConfig.sessionUser,
        createdAt = System.currentTimeMillis() / 1000,
        expiresAt = o.optLong("expiresAt"),
        hasPassword = password.isNotBlank() || o.optBoolean("hasPassword"),
        allowDownload = allowDownload,
        url = o.optString("url"),
        brandTitle = o.optString("brandTitle", brandTitle.trim()),
        brandTagline = o.optString("brandTagline", brandTagline.trim()),
        coverVPath = o.optString("coverVPath", coverVPath.trim()),
    )
}

/** GET /api/shares → 分享列表。 */
internal fun LinNasProClient.shares(): List<Share> {
    val arr = JSONArray(get("/api/shares"))
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("id")
        Share(
            id = id,
            vpath = o.optString("vpath"),
            name = o.optString("name"),
            isDir = o.optBoolean("isDir"),
            createdBy = o.optString("createdBy"),
            createdAt = o.optLong("createdAt"),
            expiresAt = o.optLong("expiresAt"),
            // 服务端列表回 hasPassword 布尔值;旧服务端只有 passwordSalt。
            hasPassword = o.optBoolean("hasPassword", o.optString("passwordSalt").isNotBlank()),
            allowDownload = o.optBoolean("allowDownload"),
            url = o.optString("url").ifBlank { if (id.isNotBlank()) "/s/$id" else "" },
            oneTime = o.optBoolean("oneTime"),
            maxDownloads = o.optLong("maxDownloads"),
            downloads = o.optLong("downloads"),
            remaining = o.optLong("remaining", -1),
            visits = o.optLong("visits"),
            disabled = o.optBoolean("disabled"),
            expired = o.optBoolean("expired"),
            brandTitle = o.optString("brandTitle"),
            brandTagline = o.optString("brandTagline"),
            coverVPath = o.optString("coverVPath"),
        )
    }
}

/** DELETE /api/shares?id= → 取消分享。 */
internal fun LinNasProClient.deleteShare(id: String) {
    del("/api/shares", mapOf("id" to id))
}

/** DELETE /api/shares?ids=a,b,c → 批量撤销分享(单次请求)。 */
internal fun LinNasProClient.deleteShares(ids: List<String>) {
    if (ids.isEmpty()) return
    del("/api/shares", mapOf("ids" to ids.joinToString(",")))
}

/** POST /api/shares/update → 更新分享页品牌与封面(不传分享码,原分享码保持不变)。 */
internal fun LinNasProClient.updateShareBrand(id: String, brandTitle: String, brandTagline: String, coverVPath: String) {
    post("/api/shares/update", JSONObject()
        .put("id", id)
        .put("brandTitle", brandTitle.trim())
        .put("brandTagline", brandTagline.trim())
        .put("coverVPath", coverVPath.trim())
        .toString())
}

/**
 * POST /api/shares/update → 更新分享策略(有效期 / 密码 / 下载权限 / 次数上限 / 单次链接)。
 * 不传品牌与分享码字段，原有品牌与自定义分享码保持不变。
 */
internal fun LinNasProClient.updateSharePolicy(id: String, draft: SharePolicyDraft) {
    val body = JSONObject()
        .put("id", id)
        .put("expiresHours", draft.expiresHours)
        .put("allowDownload", draft.allowDownload)
        .put("maxDownloads", draft.maxDownloads)
        .put("oneTime", draft.oneTime)
    if (draft.clearPassword) body.put("password", "")
    else if (draft.password != null) body.put("password", draft.password)
    post("/api/shares/update", body.toString())
}

/** GET /api/shares/access?id=&days= → 分享每日统计序列(近 7/14/30 天)。 */
internal fun LinNasProClient.shareAccess(id: String, days: Int = 14): ShareAccess {
    val o = JSONObject(get("/api/shares/access", mapOf("id" to id, "days" to days.toString())))
    val arr = o.optJSONArray("daily") ?: JSONArray()
    val daily = (0 until arr.length()).mapNotNull { i ->
        val d = arr.optJSONObject(i) ?: return@mapNotNull null
        ShareDaily(
            date = d.optString("date"),
            visits = d.optLong("visits"),
            downloads = d.optLong("downloads"),
        )
    }
    val totals = o.optJSONObject("totals")
    return ShareAccess(
        daily = daily,
        itemCount = o.optJSONArray("items")?.length() ?: 0,
        totalVisits = totals?.optLong("visits") ?: 0L,
        totalDownloads = totals?.optLong("downloads") ?: 0L,
    )
}

// ---- P1:详情 / 大小 / 字幕 / 日志 ----

/** GET /api/info?vpath= → 文件或目录详情(目录含递归统计,媒体含 ffprobe 信息)。 */
/** GET /api/info?vpath= → 文件或目录详情(目录含递归统计,媒体含 ffprobe 信息)。 */

/** GET /api/info?vpath= → 文件或目录详情(目录含递归统计,媒体含 ffprobe 信息)。 */
/** GET /api/info?vpath= → 文件或目录详情(目录含递归统计,媒体含 ffprobe 信息)。 */
internal fun LinNasProClient.info(vpath: String): FileInfo {
    val o = JSONObject(get("/api/info", mapOf("vpath" to vpath)))
    return FileInfo(
        name = o.optString("name"),
        path = o.optString("path"),
        isDir = o.optBoolean("isDir"),
        size = o.optLong("size"),
        modTime = o.optLong("modTime"),
        kind = o.optString("kind"),
        ext = o.optString("ext"),
        files = o.optLong("files"),
        dirs = o.optLong("dirs"),
        totalBytes = o.optLong("totalBytes"),
        width = o.optInt("width"),
        height = o.optInt("height"),
        duration = o.optDouble("duration", 0.0),
        bitRate = o.optLong("bitRate"),
        videoCodec = o.optString("videoCodec"),
        audioCodec = o.optString("audioCodec"),
        fps = o.optString("fps").toDoubleOrNull() ?: o.optDouble("fps", 0.0),
        shotTime = o.optLong("shotTime"),
        camera = o.optString("camera"),
        lens = o.optString("lens"),
        iso = o.optInt("iso"),
        fNumber = o.optString("fNumber"),
        exposure = o.optString("exposure"),
        focalLength = o.optString("focalLength"),
    )
}

/** GET /api/size?vpath= → 目录递归字节数(文件则为其自身大小);失败返回 -1。 */
/** GET /api/size?vpath= → 目录递归字节数(文件则为其自身大小);失败返回 -1。 */

/** GET /api/size?vpath= → 目录递归字节数(文件则为其自身大小);失败返回 -1。 */
/** GET /api/size?vpath= → 目录递归字节数(文件则为其自身大小);失败返回 -1。 */
internal fun LinNasProClient.dirBytes(vpath: String): Long = try {
    JSONObject(get("/api/size", mapOf("vpath" to vpath))).optLong("bytes")
} catch (_: Exception) {
    -1L
}

/** GET /api/subtitle?vpath= → 同目录可用字幕轨(srt/ass/ssa/vtt)。 */
/** GET /api/subtitle?vpath= → 同目录可用字幕轨(srt/ass/ssa/vtt)。 */

/** /api/subtitle 返回的相对 URL → 播放器可直接使用的绝对地址(令牌由请求头携带)。 */
/** /api/subtitle 返回的相对 URL → 播放器可直接使用的绝对地址(令牌由请求头携带)。 */
internal fun LinNasProClient.absoluteUrl(relativePath: String): String {
    if (relativePath.startsWith("http")) return relativePath
    // B7:不再拼 ?token=。字幕由 ExoPlayer 的数据源拉取,令牌走 X-Token 头
    // (见 PlayerController 的 setDefaultRequestProperties)。
    return absBase() + relativePath
}

/**
 * 订阅对话空间 SSE(/api/space/events?after=):后台线程按行解析 event:/data:,
 * 把 message / delete / catchup 与 seq 交给 [onEvent]。回调在后台线程,UI 侧自行切主线程。
 * 流结束或异常时回调 [onClosed];主动 [SpaceEventStream.close] 不触发回调。
 */
/** 文件夹/文件打包成 zip 的下载地址(/api/zip?vpaths=a,b&name=x.zip)。 */
internal fun LinNasProClient.zipUrl(vpaths: List<String>, name: String = ""): String =
    url("/api/zip", buildMap {
        put("vpaths", vpaths.joinToString(","))
        if (name.isNotBlank()) put("name", name)
    })

/**
 * 归档解压(服务端后台任务):POST /api/zip/extract。
 * 支持 ZIP / TAR / TAR.GZ / TGZ / GZ,返回任务 ID。
 */
/**
 * 归档解压(服务端后台任务):POST /api/zip/extract。
 * 支持 ZIP / TAR / TAR.GZ / TGZ / GZ,返回任务 ID。
 */

/**
 * 归档解压(服务端后台任务):POST /api/zip/extract。
 * 支持 ZIP / TAR / TAR.GZ / TGZ / GZ,返回任务 ID。
 */
/**
 * 归档解压(服务端后台任务):POST /api/zip/extract。
 * 支持 ZIP / TAR / TAR.GZ / TGZ / GZ,返回任务 ID。
 */
internal fun LinNasProClient.archiveExtract(vpath: String, dest: String, subdir: String = ""): String {
    val body = JSONObject().put("vpath", vpath).put("dest", dest)
    if (subdir.isNotBlank()) body.put("subdir", subdir)
    return JSONObject(post("/api/zip/extract", body.toString())).optString("id")
}

/** 查询归档解压任务进度:GET /api/zip/extract/status?id=。 */
/** 查询归档解压任务进度:GET /api/zip/extract/status?id=。 */

/** 查询归档解压任务进度:GET /api/zip/extract/status?id=。 */
/** 查询归档解压任务进度:GET /api/zip/extract/status?id=。 */
internal fun LinNasProClient.archiveExtractStatus(id: String): ArchiveJob {
    val o = JSONObject(get("/api/zip/extract/status", mapOf("id" to id)))
    return ArchiveJob(
        id = o.optString("id"),
        state = o.optString("state"),
        done = o.optInt("done"),
        total = o.optInt("total"),
        error = o.optString("error"),
    )
}

/** 归档内容预览(只读):GET /api/zip/list?vpath=&dir=,返回当前目录的直接子项。 */
internal fun LinNasProClient.archiveList(vpath: String, dir: String = ""): ArchiveListing {
    val q = buildMap {
        put("vpath", vpath)
        if (dir.isNotBlank()) put("dir", dir)
    }
    return ArchiveListing.parse(get("/api/zip/list", q))
}

// ---- 活跃会话管理 ----

/** GET /api/auth/sessions → 活跃会话(非管理员仅本人)。 */
/** GET /api/auth/sessions → 活跃会话(非管理员仅本人)。 */

/** POST /api/vault/password {oldPassword,newPassword} → 修改保险箱密码(成功后所有保险箱会话失效)。 */
/** POST /api/libs/update {id,name,path,readOnly,enabled} → 更新存储库。 */
internal fun LinNasProClient.libUpdate(id: String, name: String, path: String, readOnly: Boolean, enabled: Boolean) {
    post("/api/libs/update", JSONObject()
        .put("id", id).put("name", name).put("path", path)
        .put("readOnly", readOnly).put("enabled", enabled).toString())
}

/** DELETE /api/libs?id= → 删除存储库。 */
/** DELETE /api/libs?id= → 删除存储库。 */

/** DELETE /api/libs?id= → 删除存储库。 */
/** DELETE /api/libs?id= → 删除存储库。 */
internal fun LinNasProClient.deleteLib(id: String) {
    del("/api/libs", mapOf("id" to id))
}

// ---- 索引状态 / 重建 ----

/** GET /api/index/status → {scanning,note,fileCount,lastScan} + stats。 */
/** GET /api/index/status → {scanning,note,fileCount,lastScan} + stats。 */
