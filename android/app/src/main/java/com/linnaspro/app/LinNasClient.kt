package com.linnaspro.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

class LinNasProClient {
    internal val P_SETTINGS = "/api/" + "sett" + "ings"
    /**
     * 统一上报 App UA,便于服务端「设备管理」识别机型(版本号取 PackageManager)。
     * 同时带上稳定的 X-Device-Id / X-Device-Name:服务端优先按设备 ID 归并,
     * 升级版本、UA 变化甚至 IP 变化都不会在设备列表里多出一条。
     */
    /**
     * 统一上报 App UA,便于服务端「设备管理」识别机型(版本号取 PackageManager)。
     * 同时带上稳定的 X-Device-Id / X-Device-Name:服务端优先按设备 ID 归并,
     * 升级版本、UA 变化甚至 IP 变化都不会在设备列表里多出一条。
     */
    /**
     * 统一上报 App UA,便于服务端「设备管理」识别机型(版本号取 PackageManager)。
     * 同时带上稳定的 X-Device-Id / X-Device-Name:服务端优先按设备 ID 归并,
     * 升级版本、UA 变化甚至 IP 变化都不会在设备列表里多出一条。
     */
    /**
     * 统一上报 App UA,便于服务端「设备管理」识别机型(版本号取 PackageManager)。
     * 同时带上稳定的 X-Device-Id / X-Device-Name:服务端优先按设备 ID 归并,
     * 升级版本、UA 变化甚至 IP 变化都不会在设备列表里多出一条。
     */
    private val uaInterceptor = Interceptor { chain ->
        val ua = DeviceUserAgent.build(Prefs.versionName(), Build.MODEL, Build.VERSION.RELEASE)
        chain.proceed(
            chain.request().newBuilder()
                .header("User-Agent", ua)
                .header("X-Device-Id", Prefs.deviceId())
                .header(
                    "X-Device-Name",
                    Prefs.appContext()?.let { com.linnaspro.app.backup.BackupConfig.headerDeviceName(it) }
                        ?: Build.MODEL.ifBlank { "Android" },
                )
                .build(),
        )
    }

    internal val http = SharedHttp.client.newBuilder()
        .addInterceptor(uaInterceptor)
        .build()

    /** 媒体/直链类 URL 用查询参数带令牌:优先多用户会话 token,否则 PC 口令。 */
    /** 媒体/直链类 URL 用查询参数带令牌:优先多用户会话 token,否则 PC 口令。 */
    /** 媒体/直链类 URL 用查询参数带令牌:优先多用户会话 token,否则 PC 口令。 */
    /** 媒体/直链类 URL 用查询参数带令牌:优先多用户会话 token,否则 PC 口令。 */
    internal fun effectiveToken(): String =
        ServerConfig.sessionToken.ifBlank { ServerConfig.token }

    /**
     * 构造请求 URL。
     *
     * [withToken] 仅用于「URL 会被交给不携带请求头的组件」的场景(ExoPlayer / Coil /
     * DownloadManager / WebView / 手动构建的流式请求),这些请求没法加 X-Token,只能把令牌
     * 放进查询参数。普通 JSON API 一律走 [withSession] 的 X-Token 头,避免令牌出现在 URL
     * 里被服务端访问日志、代理或分享出去的链接记录。
     */
    /**
     * 构造请求 URL。
     *
     * [withToken] 仅用于「URL 会被交给不携带请求头的组件」的场景(ExoPlayer / Coil /
     * DownloadManager / WebView / 手动构建的流式请求),这些请求没法加 X-Token,只能把令牌
     * 放进查询参数。普通 JSON API 一律走 [withSession] 的 X-Token 头,避免令牌出现在 URL
     * 里被服务端访问日志、代理或分享出去的链接记录。
     */
    /**
     * 构造请求 URL。
     *
     * [withToken] 仅用于「URL 会被交给不携带请求头的组件」的场景(ExoPlayer / Coil /
     * DownloadManager / WebView / 手动构建的流式请求),这些请求没法加 X-Token,只能把令牌
     * 放进查询参数。普通 JSON API 一律走 [withSession] 的 X-Token 头,避免令牌出现在 URL
     * 里被服务端访问日志、代理或分享出去的链接记录。
     */
    /**
     * 构造请求 URL。
     *
     * [withToken] 仅用于「URL 会被交给不携带请求头的组件」的场景(ExoPlayer / Coil /
     * DownloadManager / WebView / 手动构建的流式请求),这些请求没法加 X-Token,只能把令牌
     * 放进查询参数。普通 JSON API 一律走 [withSession] 的 X-Token 头,避免令牌出现在 URL
     * 里被服务端访问日志、代理或分享出去的链接记录。
     */
    internal fun url(
        path: String,
        query: Map<String, String> = emptyMap(),
        withToken: Boolean = false,
    ): String {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (!base.startsWith("http")) base = "http://$base"
        val sb = StringBuilder(base).append(path)
        var first = true
        val allQuery = query.toMutableMap()
        if (withToken) {
            val tk = effectiveToken()
            if (tk.isNotBlank()) allQuery["token"] = tk
        }
        for ((k, v) in allQuery) {
            sb.append(if (first) '?' else '&')
                .append(k).append('=').append(java.net.URLEncoder.encode(v, "UTF-8"))
            first = false
        }
        return sb.toString()
    }

    /**
     * 所有 HTTP 请求携带 X-Token 头(服务端同时接受会话 token 与全局访问口令)。
     * 普通 JSON API 不再把令牌拼进 URL,只有媒体/直链类 URL 才需要(?token=)。
     */
    /**
     * 所有 HTTP 请求携带 X-Token 头(服务端同时接受会话 token 与全局访问口令)。
     * 普通 JSON API 不再把令牌拼进 URL,只有媒体/直链类 URL 才需要(?token=)。
     */
    /**
     * 所有 HTTP 请求携带 X-Token 头(服务端同时接受会话 token 与全局访问口令)。
     * 普通 JSON API 不再把令牌拼进 URL,只有媒体/直链类 URL 才需要(?token=)。
     */
    /**
     * 所有 HTTP 请求携带 X-Token 头(服务端同时接受会话 token 与全局访问口令)。
     * 普通 JSON API 不再把令牌拼进 URL,只有媒体/直链类 URL 才需要(?token=)。
     */
    internal fun Request.Builder.withSession(): Request.Builder {
        val tk = effectiveToken()
        if (tk.isNotBlank()) header("X-Token", tk)
        return this
    }

    internal fun get(path: String, query: Map<String, String> = emptyMap()): String {
        val req = Request.Builder().url(url(path, query)).withSession().build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code == 429) throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
            if (resp.code == 401) throw ApiException(
                if (ServerConfig.multiUser) "未登录或登录已过期" else parseErr(body, 401)
            )
            if (!resp.isSuccessful) throw apiFailure(resp.code, body)
            return body
        }
    }

    internal fun post(path: String, json: String, query: Map<String, String> = emptyMap()): String {
        val body: RequestBody = json.toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url(url(path, query)).post(body).withSession().build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (resp.code == 429) throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
            if (resp.code == 401) throw ApiException(parseErr(text, 401))
            if (!resp.isSuccessful) throw apiFailure(resp.code, text)
            return text
        }
    }

    /** DELETE 请求(M7 分享管理用)。 */
    /** DELETE 请求(M7 分享管理用)。 */
    /** DELETE 请求(M7 分享管理用)。 */
    /** DELETE 请求(M7 分享管理用)。 */
    internal fun del(path: String, query: Map<String, String> = emptyMap()): String {
        val req = Request.Builder().url(url(path, query)).delete().withSession().build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw apiFailure(resp.code, text)
            return text
        }
    }

    /**
     * 非 2xx 响应统一转异常;403 + password_change_required 额外置全局标记,
     * 让主界面在下一次 onResume / 加载时弹出强制改密。
     */
    /**
     * 非 2xx 响应统一转异常;403 + password_change_required 额外置全局标记,
     * 让主界面在下一次 onResume / 加载时弹出强制改密。
     */
    /**
     * 非 2xx 响应统一转异常;403 + password_change_required 额外置全局标记,
     * 让主界面在下一次 onResume / 加载时弹出强制改密。
     */
    /**
     * 非 2xx 响应统一转异常;403 + password_change_required 额外置全局标记,
     * 让主界面在下一次 onResume / 加载时弹出强制改密。
     */
    internal fun apiFailure(code: Int, body: String): IOException {
        if (code == 403) {
            val tag = try { JSONObject(body).optString("code") } catch (_: Exception) { "" }
            if (tag == "password_change_required") {
                ServerConfig.mustChangePassword = true
                return PasswordChangeRequiredException("请先修改默认密码")
            }
        }
        return ApiException(parseErr(body, code))
    }

    internal fun parseErr(body: String, code: Int): String = try {
        JSONObject(body).optString("error").ifBlank { "HTTP $code" }
    } catch (_: Exception) {
        "HTTP $code"
    }

    /**
     * 分块上传失败分流:服务端任务中心请求暂停时返回 409 + code=upload_paused,
     * 这里转成 UploadInterrupted(cancelled=false) 让 worker 优雅停止(保留 .part 进度、
     * 不计失败、不重试),等 resume 后从 offset 续传。非暂停错误返回 null,由调用方按原逻辑抛 ApiException。
     */
    /** 远程控制指令。 */
    class BackupCommand(
        val deviceId: String,
        val control: String,
        val controlAt: Long,
    )

    /** 当前账号下各设备的最近备份状态(按最近运行时间倒序)。 */
    /** 当前账号下各设备的最近备份状态(按最近运行时间倒序)。 */
    internal fun absBase(): String {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (!base.startsWith("http")) base = "http://$base"
        return base
    }

    /** GET /api/audit?limit= → 操作日志(倒序,管理端用)。 */
    /** GET /api/audit?limit= → 操作日志(倒序,管理端用)。 */
    /** 上传中断(暂停/取消)信号。 */
    class UploadInterrupted(val cancelled: Boolean) :
        IOException(if (cancelled) "已取消" else "已暂停")

    /** 上传控制句柄:跨线程设置暂停/取消,回传 uploadId 以便取消时 abort。 */
    /** 上传控制句柄:跨线程设置暂停/取消,回传 uploadId 以便取消时 abort。 */
    class UploadControl {
        @Volatile var paused: Boolean = false
        @Volatile var cancelled: Boolean = false
        @Volatile var uploadId: String? = null
    }

    /** 丢弃未完成的上传会话(取消上传时调用)。 */
    /**
     * 把存储库里的文件作为链接分享到对话空间。
     * 服务端会校验路径、保险箱/回收站与单文件上限,失败时返回可读错误信息。
     */
    /** 丢弃未完成的上传会话(取消上传时调用)。 */
    /**
     * 把存储库里的文件作为链接分享到对话空间。
     * 服务端会校验路径、保险箱/回收站与单文件上限,失败时返回可读错误信息。
     */
    fun shareSpaceFile(vpath: String, clientId: String = ""): SpaceMessage {
        val body = JSONObject().put("vpath", vpath)
        if (clientId.isNotBlank()) body.put("clientId", clientId)
        return JSONObject(post("/api/space/share", body.toString())).toSpaceMessage()
    }

    /**
     * 订阅对话空间 SSE(/api/space/events?after=):后台线程按行解析 event:/data:,
     * 把 message / delete / catchup 与 seq 交给 [onEvent]。回调在后台线程,UI 侧自行切主线程。
     * 流结束或异常时回调 [onClosed];主动 [SpaceEventStream.close] 不触发回调。
     */
    /** 文件夹/文件打包成 zip 的下载地址(/api/zip?vpaths=a,b&name=x.zip)。 */
}
