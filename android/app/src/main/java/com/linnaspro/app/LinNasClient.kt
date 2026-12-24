package com.linnaspro.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** 多用户模式下 401 的统一文案(单一来源,避免各调用点重复硬编码中文)。 */
internal const val ERR_SESSION_EXPIRED = "未登录或登录已过期"

/**
 * A11:配对码交换是「无凭据」请求,绝不能把上一台服务器的 token 带过去。
 * SharedHttp 的 serverTokenInterceptor 按 host:port 自动补令牌,如果扫码前
 * 先切了 baseUrl、且新旧服务器恰好同 host,就会把旧凭据发给新服务器。
 * 这里作为拦截器链最后一环无条件剥掉凭据头(放在最后才能覆盖前面补的头)。
 */
internal object ClaimCredentialStripInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val safe = chain.request().newBuilder()
            .removeHeader("X-Token")
            .removeHeader("Authorization")
            .build()
        return chain.proceed(safe)
    }
}

open class LinNasProClient {
    internal val P_SETTINGS = "/api/" + "sett" + "ings"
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

    /**
     * 共享 OkHttp 客户端(带 UA/设备身份拦截器)。声明为 `var` 仅为测试可替换为
     * 返回固定响应的 Fake 网络层;生产路径从不重赋值,行为不变。
     */
    internal var http = SharedHttp.client.newBuilder()
        .addInterceptor(uaInterceptor)
        .build()

    /** 配对码交换专用:共用连接池与 TLS 配置,但最后一步剥掉所有凭据头。 */
    internal val claimHttp: OkHttpClient = http.newBuilder()
        .addInterceptor(ClaimCredentialStripInterceptor)
        .build()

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
    internal fun Request.Builder.withSession(): Request.Builder {
        val tk = effectiveToken()
        if (tk.isNotBlank()) header("X-Token", tk)
        return this
    }

    internal fun get(path: String, query: Map<String, String> = emptyMap(), readTimeoutSec: Int = 0): String {
        val req = Request.Builder().url(url(path, query)).withSession().build()
        val client = if (readTimeoutSec > 0) {
            http.newBuilder().readTimeout(readTimeoutSec.toLong(), TimeUnit.SECONDS).build()
        } else {
            http
        }
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code == 429) throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
            if (resp.code == 401) throw ApiException(
                if (ServerConfig.multiUser) ERR_SESSION_EXPIRED else parseErr(body, 401), 401
            )
            if (!resp.isSuccessful) throw apiFailure(resp.code, body)
            return body
        }
    }

    /** 读取二进制资源（例如 EPUB 内嵌图片），同样携带 X-Token 头且不把令牌放进 URL。 */
    internal fun getBytes(path: String, query: Map<String, String> = emptyMap()): ByteArray {
        val req = Request.Builder().url(url(path, query)).withSession().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val text = resp.body?.string() ?: ""
                if (resp.code == 429) throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
                if (resp.code == 401) throw ApiException(
                    if (ServerConfig.multiUser) ERR_SESSION_EXPIRED else parseErr(text, 401), 401
                )
                throw apiFailure(resp.code, text)
            }
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    internal fun post(path: String, json: String, query: Map<String, String> = emptyMap()): String {
        val body: RequestBody = json.toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url(url(path, query)).post(body).withSession().build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (resp.code == 429) throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
            if (resp.code == 401) throw ApiException(parseErr(text, 401), 401)
            if (!resp.isSuccessful) throw apiFailure(resp.code, text)
            return text
        }
    }

    /**
     * T-04 后半:用扫码得到的短时效配对码换一个**全新**会话 token(POST /api/pair/claim)。
     *
     * 服务端的配对码是一次性的,换出来的 token 与原码无关,所以截图 / 日志里出现过的码
     * 不会被重复利用。这里刻意**不带** X-Token:claim 本身就是凭据交换,带着旧会话头反而
     * 可能被服务端当成「已在会话中」而走错分支。
     */
    internal fun claimPair(base: String, code: String, fingerprint: String? = null): PairClaimResult {
        var root = base.trim().trimEnd('/')
        if (!root.startsWith("http")) root = "http://$root"
        val body = JSONObject().put("code", code).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url("$root/api/pair/claim").post(body).build()
        // 用 claimHttp:即使调用方提前切了 baseUrl,旧 token 也不会随请求外发。
        val expected = fingerprint?.let { ScannedPairing.normalizeFingerprint(it) }
        val client = if (root.startsWith("https://", ignoreCase = true) && expected != null) {
            // HTTPS 配对:握手直接校验二维码指纹,不走按 baseUrl 查的全局 TOFU。
            val trust = TlsTrust.trustManagerFor(expected)
            claimHttp.newBuilder()
                .sslSocketFactory(TlsTrust.socketFactoryFor(trust), trust)
                .hostnameVerifier { _, _ -> true }
                .build()
        } else {
            claimHttp
        }
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            when {
                resp.code == 429 -> throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
                resp.code == 401 -> throw ApiException(parseErr(text, 401), 401)
                !resp.isSuccessful -> throw apiFailure(resp.code, text)
            }
            return PairClaimResult.parse(text)
        }
    }

    /** DELETE 请求(M7 分享管理用)。 */
    internal fun del(path: String, query: Map<String, String> = emptyMap()): String {
        val req = Request.Builder().url(url(path, query)).delete().withSession().build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (resp.code == 429) throw LockoutException(resp.header("Retry-After")?.toIntOrNull() ?: 30)
            if (resp.code == 401) throw ApiException(
                if (ServerConfig.multiUser) ERR_SESSION_EXPIRED else parseErr(text, 401), 401
            )
            if (!resp.isSuccessful) throw apiFailure(resp.code, text)
            return text
        }
    }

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
        return ApiException(parseErr(body, code), code)
    }

    internal fun parseErr(body: String, code: Int): String = try {
        JSONObject(body).optString("error").ifBlank { "HTTP $code" }
    } catch (_: Exception) {
        "HTTP $code"
    }

    /** 远程控制指令。 */
    class BackupCommand(
        val deviceId: String,
        val control: String,
        val controlAt: Long,
    )

    /** 当前账号下各设备的最近备份状态(按最近运行时间倒序)。 */
    internal fun absBase(): String {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (!base.startsWith("http")) base = "http://$base"
        return base
    }

    /** GET /api/audit?limit= → 操作日志(倒序,管理端用)。 */
    /** 上传中断(暂停/取消)信号。 */
    class UploadInterrupted(val cancelled: Boolean) :
        IOException(if (cancelled) "已取消" else "已暂停")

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
