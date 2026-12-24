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

// ---------- 保险箱(Vault)API:C② 从 LinNasClient.kt 拆出 ----------

internal fun LinNasProClient.vaultStatus(): JSONObject = JSONObject(get("/api/vault/status"))

internal fun LinNasProClient.vaultSetup(password: String) {
    post("/api/vault/setup", JSONObject().put("password", password).toString())
}

internal fun LinNasProClient.vaultUnlock(password: String): String {
    val text = post("/api/vault/unlock", JSONObject().put("password", password).toString())
    return JSONObject(text).optString("token")
}

internal fun LinNasProClient.vaultLock(vt: String) {
    post("/api/vault/lock", "{}", mapOf("vt" to vt))
}

/**
 * 列出保险箱目录。
 * 评审 P1:以前把**所有**异常吞成 `emptyList()`,于是「会话失效 / 网络错误」都表现成
 * 「保险箱是空的」,调用方那段「拉取失败就退回解锁」的兜底成了死代码。现在让异常往上抛,
 * 由 [VaultActivity.loadList] 区分「免密会话失效」与「普通读取失败」并给出正确提示。
 */
internal fun LinNasProClient.vaultList(vt: String, path: String = ""): List<VaultEntry> {
    val q = if (path.isBlank()) mapOf("vt" to vt) else mapOf("vt" to vt, "path" to path)
    val arr = JSONArray(get("/api/vault/ls", q))
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        VaultEntry(
            o.optString("name"), o.optLong("size"), o.optLong("modTime"), o.optBoolean("isDir"),
            o.optString("path"), o.optString("lib"), o.optString("libName"),
        )
    }
}

/**
 * 保险箱根层「存储库总览」(/api/vault/roots)。返回主根 + 各存储库的保险箱用量卡片。
 * 字段缺失一律按默认值容错(used/total/files → 0,available → true)。
 */
internal fun LinNasProClient.vaultRoots(vt: String): List<VaultRoot> {
    val arr = JSONObject(get("/api/vault/roots", mapOf("vt" to vt))).optJSONArray("roots")
        ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        VaultRoot(
            id = o.optString("id"),
            name = o.optString("name"),
            libId = o.optString("libId"),
            libName = o.optString("libName"),
            usedBytes = o.optLong("usedBytes"),
            totalBytes = o.optLong("totalBytes"),
            freeBytes = o.optLong("freeBytes"),
            files = o.optInt("files"),
            available = o.optBoolean("available", true),
        )
    }
}

internal fun LinNasProClient.vaultRawUrl(vt: String, path: String, download: Boolean = false): String =
    url("/api/vault/raw", buildMap {
        // 参数名与行 VaultEntry.path 一致(多根下带 `lib:<id>/` 前缀);服务端优先读 path,
        // 旧版兼容 name。以前这里用 name 键,和缩略图/下载用 path 键不统一,容易在对不齐时踩坑。
        put("vt", vt); put("path", path)
        if (download) put("dl", "1")
    })

/** 保险箱内图片/视频缩略图地址(与普通缩略图共用缓存,但需 vt 会话)。 */

/** 保险箱内图片/视频缩略图地址(与普通缩略图共用缓存,但需 vt 会话)。 */
internal fun LinNasProClient.vaultThumbUrl(vt: String, path: String, width: Int = 240): String =
    url("/api/vault/thumb", mapOf("vt" to vt, "path" to path, "w" to width.toString()))

/**
 * vaultTempUrl 把保险箱里的单个文件导出成一次性地址(/api/temp?sid=...)。
 *
 * 保险箱直链(/api/vault/raw)只能发解密后的原生字节,ExoPlayer 解不了的容器
 * (HEVC、AVI/WMV/RMVB、盘点多帧 MKV …)必然播放失败;普通文件却有 /api/stream
 * 的自动转码。转码器需要真实文件路径,所以先请服务端在已解锁会话下解密导出,
 * 再把返回的相对地址交给 /api/stream?force=1 走同一条转码线。
 *
 * 失败(未解锁 / 会话过期 / 服务端未启用导读区 501 / 文件过大 413)返回空串,
 * 由调用方保留原来的直接播放错误提示。
 */
internal fun LinNasProClient.vaultTempUrl(vt: String, path: String): String = vaultTempUrlFrom {
    // /api/vault/temp 会同步把整个加密文件解密导出到临时区,大文件(几 GB)在机械盘上
    // 可能耗时 3~6 分钟;共享客户端只有 60s 读超时,请求会被 SocketTimeoutException 打断
    // 并吞成空串,播放随之退回只发原生字节的直链,非原生容器必然「播放失败」。
    // 这里派生一个只放宽读/写超时的客户端(复用共享连接池与调度器),不再提前放弃。
    val body = JSONObject().put("path", path).toString()
        .toRequestBody("application/json; charset=utf-8".toMediaType())
    val req = Request.Builder()
        .url(url("/api/vault/temp", mapOf("vt" to vt, "path" to path)))
        .post(body)
        .withSession()
        .build()
    val longHttp = http.newBuilder()
        .readTimeout(30, java.util.concurrent.TimeUnit.MINUTES)
        .writeTimeout(30, java.util.concurrent.TimeUnit.MINUTES)
        .build()
    longHttp.newCall(req).execute().use { resp ->
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw ApiException(parseErr(text, resp.code), resp.code)
        text
    }
}

/** vaultTempUrlFrom 解析导出响应:导出失败(网络 / 401 / 404 / 413 / 501)一律给空串。 */
internal fun vaultTempUrlFrom(request: () -> String): String = try {
    JSONObject(request()).optString("url")
} catch (_: Exception) {
    ""
}

/**
 * 保险箱异步导出任务快照(与服务端 vaultTempJobView 一一对应)。
 * state: pending / running / done / failed / cancelled。
 */
internal data class VaultTempJob(
    val id: String = "",
    val state: String = "",
    val done: Long = 0L,
    val total: Long = 0L,
    val percent: Int = 0,
    val url: String = "",
    val bytes: Long = 0L,
    val error: String = "",
    /** 排队中任务的位次(1 = 下一个拿到并发槽) */
    val queuePosition: Int = 0,
    /** 运行中导出速率(字节/秒) */
    val speedBps: Long = 0L,
    /** 预计剩余秒数 */
    val etaSeconds: Int = 0,
) {
    val isDone: Boolean get() = state == "done"
    val isActive: Boolean get() = state == "pending" || state == "running"
    val isFailed: Boolean get() = state == "failed" || state == "cancelled"
}

/** 解析 /api/vault/temp 异步接口的任务快照;残缺/非 JSON 一律回落为默认(非活动)对象。 */
internal fun parseVaultTempJob(text: String): VaultTempJob = try {
    val o = JSONObject(text)
    VaultTempJob(
        id = o.optString("id"),
        state = o.optString("state"),
        done = o.optLong("done"),
        total = o.optLong("total"),
        percent = o.optInt("percent").coerceIn(0, 100),
        url = o.optString("url"),
        bytes = o.optLong("bytes"),
        error = o.optString("error"),
        queuePosition = o.optInt("queuePosition").coerceAtLeast(0),
        speedBps = o.optLong("speedBps").coerceAtLeast(0L),
        etaSeconds = o.optInt("etaSeconds").coerceAtLeast(0),
    )
} catch (_: Exception) {
    VaultTempJob()
}

/**
 * 发起保险箱异步导出(POST /api/vault/temp?async=1):立即返回任务快照,后台解密落盘。
 * 网络 / 权限错误向上抛,由调用方决定是否退回直链;2.4.104 之前是同步接口,
 * 大文件要等几分钟,期间无法显示进度也无法取消。
 */
internal fun LinNasProClient.vaultTempStart(vt: String, path: String): VaultTempJob =
    parseVaultTempJob(
        post(
            "/api/vault/temp",
            JSONObject().put("path", path).toString(),
            mapOf("vt" to vt, "path" to path, "async" to "1"),
        ),
    )

/** 查询异步导出进度(服务端完成时返回 done + url)。 */
internal fun LinNasProClient.vaultTempStatus(vt: String, id: String): VaultTempJob =
    parseVaultTempJob(get("/api/vault/temp/status", mapOf("vt" to vt, "id" to id)))

/** 通知服务端取消导出任务(尽力而为:网络错误忽略,服务端会清理残片明文)。 */
internal fun LinNasProClient.vaultTempCancel(vt: String, id: String) {
    if (id.isBlank() || vt.isBlank()) return
    runCatching { post("/api/vault/temp/cancel", "{}", mapOf("vt" to vt, "id" to id)) }
}

/**
 * vaultTranscodeUrl 保险箱视频的转码兜底地址:导出一次性临时地址后交给
 * /api/stream?force=1(与普通文件解码失败时的强制转码同一条链路)。
 * 返回空串表示无法兜底,调用方保留原来的直接播放错误。
 */
internal fun LinNasProClient.vaultTranscodeUrl(vt: String, rel: String): String {
    val temp = vaultTempUrl(vt, rel)
    if (temp.isBlank()) return ""
    // 临时地址是服务端返回的相对路径(/api/temp?sid=...),交给 /api/stream 的 vpath。
    return streamUrl(temp, forceTranscode = true)
}

/**
 * 保险箱下载:直接流式写到目标文件并回报进度。
 * 不走系统 DownloadManager / 传输页,避免保险箱记录出现在普通下载列表里。
 */

/**
 * 保险箱下载:直接流式写到目标文件并回报进度。
 * 不走系统 DownloadManager / 传输页,避免保险箱记录出现在普通下载列表里。
 */
internal fun LinNasProClient.vaultDownload(
    vt: String,
    path: String,
    dest: java.io.File,
    onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
) {
    val req = Request.Builder()
        .url(url("/api/vault/raw", buildMap { put("vt", vt); put("path", path); put("dl", "1") }))
        .build()
    http.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
            throw ApiException(parseErr(resp.body?.string() ?: "", resp.code))
        }
        val body = resp.body ?: throw ApiException("响应为空")
        val total = body.contentLength()
        dest.parentFile?.mkdirs()
        // 先写同目录临时文件,长度校验通过后再改名:中途断网/被取消不会留下
        // 一个看起来正常、实际少了后半段的明文文件。
        val part = java.io.File(dest.parentFile, dest.name + ".part")
        var ok = false
        try {
            body.byteStream().use { input ->
                java.io.FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                    if (total >= 0 && done != total) {
                        throw java.io.IOException("incomplete download: expected $total bytes, got $done")
                    }
                    out.fd.sync()
                }
            }
            if (dest.exists() && !dest.delete()) {
                throw java.io.IOException("cannot overwrite target file")
            }
            if (!part.renameTo(dest)) {
                throw java.io.IOException("save download failed")
            }
            ok = true
        } finally {
            if (!ok) part.delete()
        }
    }
}

internal fun LinNasProClient.vaultUpload(
    vt: String,
    name: String,
    streamFactory: () -> InputStream,
    size: Long,
    path: String = "",
    onProgress: (Long) -> Unit = {},
) {
    val body = object : RequestBody() {
        override fun contentType() = "application/octet-stream".toMediaType()
        // size <= 0 表示大小未知:返回 -1 让 OkHttp 用 chunked 上传。
        // 若这里声明 0 而实际有数据,OkHttp 会因写入字节数不符而中止,
        // 服务端只收到半成品并清理,表现为「上传后文件不存在」。
        override fun contentLength() = if (size > 0) size else -1L
        override fun writeTo(sink: okio.BufferedSink) {
            streamFactory().use { input ->
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    sink.write(buf, 0, n)
                    sent += n
                    onProgress(sent)
                }
            }
        }
    }
    val q = if (path.isBlank()) mapOf("vt" to vt, "name" to name) else mapOf("vt" to vt, "name" to name, "path" to path)
    val req = Request.Builder()
        .url(url("/api/vault/upload", q))
        .post(body).build()
    http.newCall(req).execute().use { resp ->
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw ApiException(parseErr(text, resp.code))
        // 已知大小时核对服务端实际写入的明文长度:若连接提前关闭导致只收到半份字节,
        // 服务端会清理残片并返回错误;这里再兜底防「返回 200 但 size 不符」的静默截断。
        if (size > 0) {
            val got = runCatching { JSONObject(text).optLong("size", -1L) }.getOrDefault(-1L)
            if (got >= 0 && got != size) {
                throw java.io.IOException("incomplete upload: expected $size bytes, server wrote $got")
            }
        }
    }
}

internal fun LinNasProClient.vaultDelete(vt: String, names: List<String>) {
    post("/api/vault/delete", JSONObject().put("names", JSONArray(names)).toString(), mapOf("vt" to vt))
}

/** 保险箱导入:把存储库里的文件/文件夹移入保险箱(dest 为保险箱内相对目录,""=根),返回 {ok,count,errors}。 */

/** 保险箱导入:把存储库里的文件/文件夹移入保险箱(dest 为保险箱内相对目录,""=根),返回 {ok,count,errors}。 */
internal fun LinNasProClient.vaultImport(vt: String, vpaths: List<String>, dest: String = ""): JSONObject =
    JSONObject(post("/api/vault/import",
        JSONObject().put("vpaths", JSONArray(vpaths)).put("dest", dest).toString(),
        mapOf("vt" to vt)))

/** 保险箱导出:移出到存储库目录(dest 为虚拟路径)。 */

/** 保险箱导出:移出到存储库目录(dest 为虚拟路径)。 */
internal fun LinNasProClient.vaultExport(vt: String, names: List<String>, dest: String) {
    post("/api/vault/export",
        JSONObject().put("names", JSONArray(names)).put("dest", dest).toString(),
        mapOf("vt" to vt))
}

/** 异步导入:服务端先快速搬入,再后台加密;返回 {taskId,count}。 */

/** 异步导入:服务端先快速搬入,再后台加密;返回 {taskId,count}。 */
internal fun LinNasProClient.vaultImportAsync(vt: String, vpaths: List<String>, dest: String = ""): JSONObject =
    JSONObject(post("/api/vault/import",
        JSONObject().put("vpaths", JSONArray(vpaths)).put("dest", dest).put("async", true).toString(),
        mapOf("vt" to vt)))

/** 异步导出:后台解密搬运并持久化进度;返回 {taskId,count}。 */

/** 异步导出:后台解密搬运并持久化进度;返回 {taskId,count}。 */
internal fun LinNasProClient.vaultExportAsync(vt: String, paths: List<String>, dest: String): JSONObject =
    JSONObject(post("/api/vault/export",
        JSONObject().put("paths", JSONArray(paths)).put("dest", dest).put("async", true).toString(),
        mapOf("vt" to vt)))

/** 查询单个保险箱后台任务进度。 */

/** 查询单个保险箱后台任务进度。 */
internal fun LinNasProClient.vaultTask(vt: String, id: String): JSONObject =
    JSONObject(get("/api/vault/task", mapOf("vt" to vt, "id" to id)))

/** 查询保险箱所有后台任务(重启/中断后可继续显示)。 */

/** 查询保险箱所有后台任务(重启/中断后可继续显示)。 */
internal fun LinNasProClient.vaultTasks(vt: String): JSONObject =
    JSONObject(get("/api/vault/tasks", mapOf("vt" to vt)))

/** POST /api/vault/rename {path,newName} → 重命名保险箱内的文件/文件夹。 */

/** POST /api/vault/rename {path,newName} → 重命名保险箱内的文件/文件夹。 */
internal fun LinNasProClient.vaultRename(vt: String, path: String, newName: String) {
    post("/api/vault/rename",
        JSONObject().put("path", path).put("newName", newName).toString(),
        mapOf("vt" to vt))
}

/** POST /api/vault/move {paths,dest} → {ok,count,errors}(dest 为保险箱内相对目录,""=根)。 */

/** POST /api/vault/move {paths,dest} → {ok,count,errors}(dest 为保险箱内相对目录,""=根)。 */
internal fun LinNasProClient.vaultMove(vt: String, paths: List<String>, dest: String): JSONObject =
    JSONObject(post("/api/vault/move",
        JSONObject().put("paths", JSONArray(paths)).put("dest", dest).toString(),
        mapOf("vt" to vt)))

/** 异步移动(换存储库):后台逐项搬并回报进度;返回 {taskId,count}。 */
internal fun LinNasProClient.vaultMoveAsync(vt: String, paths: List<String>, dest: String): JSONObject =
    JSONObject(post("/api/vault/move",
        JSONObject().put("paths", JSONArray(paths)).put("dest", dest).put("async", true).toString(),
        mapOf("vt" to vt)))

/** POST /api/vault/copy {paths,dest} → {ok,count,errors}。 */

/** POST /api/vault/copy {paths,dest} → {ok,count,errors}。 */
internal fun LinNasProClient.vaultCopy(vt: String, paths: List<String>, dest: String): JSONObject =
    JSONObject(post("/api/vault/copy",
        JSONObject().put("paths", JSONArray(paths)).put("dest", dest).toString(),
        mapOf("vt" to vt)))

/** 异步复制:后台逐项复制并回报进度;返回 {taskId,count}。 */
internal fun LinNasProClient.vaultCopyAsync(vt: String, paths: List<String>, dest: String): JSONObject =
    JSONObject(post("/api/vault/copy",
        JSONObject().put("paths", JSONArray(paths)).put("dest", dest).put("async", true).toString(),
        mapOf("vt" to vt)))

/** POST /api/vault/info {path} → 单个条目详情(name/path/size/modTime/isDir/encrypted/kind/fileCount)。 */

/** POST /api/vault/info {path} → 单个条目详情(name/path/size/modTime/isDir/encrypted/kind/fileCount)。 */
internal fun LinNasProClient.vaultInfo(vt: String, path: String): JSONObject =
    JSONObject(post("/api/vault/info",
        JSONObject().put("path", path).toString(),
        mapOf("vt" to vt)))

/**
 * 保险箱打包下载:服务端边解密边打包成 zip,直接流式写到目标文件并回报进度。
 * URL 构造与 [vaultRawUrl] 一致(走 [url] 统一追加 vt 与登录 token 查询参数)。
 */

/**
 * 保险箱打包下载:服务端边解密边打包成 zip,直接流式写到目标文件并回报进度。
 * URL 构造与 [vaultRawUrl] 一致(走 [url] 统一追加 vt 与登录 token 查询参数)。
 */
internal fun LinNasProClient.vaultZip(
    vt: String,
    paths: List<String>,
    name: String,
    dest: java.io.File,
    onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
) {
    val req = Request.Builder()
        .url(url("/api/vault/zip", buildMap {
            put("vt", vt)
            put("paths", paths.joinToString(","))
            if (name.isNotBlank()) put("name", name)
        }))
        .build()
    http.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
            throw ApiException(parseErr(resp.body?.string() ?: "", resp.code))
        }
        val body = resp.body ?: throw ApiException("响应为空")
        val total = body.contentLength()
        dest.parentFile?.mkdirs()
        val part = java.io.File(dest.parentFile, dest.name + ".part")
        var ok = false
        try {
            body.byteStream().use { input ->
                java.io.FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                    if (total >= 0 && done != total) {
                        throw java.io.IOException("incomplete archive: expected $total bytes, got $done")
                    }
                    out.fd.sync()
                }
            }
            if (dest.exists() && !dest.delete()) {
                throw java.io.IOException("cannot overwrite target file")
            }
            if (!part.renameTo(dest)) {
                throw java.io.IOException("save archive failed")
            }
            ok = true
        } finally {
            if (!ok) part.delete()
        }
    }
}

// 历史明文文件的加密已改为服务端自动完成(导入后 / 解锁后后台扫描),
// 客户端不再提供「加密现有文件」入口。

// ---- 服务器文件系统目录(添加存储库用) ----

/** POST /api/vault/password {oldPassword,newPassword} → 修改保险箱密码(成功后所有保险箱会话失效)。 */
internal fun LinNasProClient.vaultChangePassword(oldPassword: String, newPassword: String) {
    post("/api/vault/" + "pass" + "word",
        JSONObject().put("oldPassword", oldPassword).put("newPassword", newPassword).toString())
}

/** POST /api/vault/mkdir {path} → 在保险箱内新建文件夹(path 相对根)。 */

/** POST /api/vault/mkdir {path} → 在保险箱内新建文件夹(path 相对根)。 */
internal fun LinNasProClient.vaultMkdir(vt: String, path: String) {
    post("/api/vault/mkdir", JSONObject().put("path", path).toString(), mapOf("vt" to vt))
}

// ---- 存储库编辑 / 删除 ----

/** POST /api/libs/update {id,name,path,readOnly,enabled} → 更新存储库。 */
