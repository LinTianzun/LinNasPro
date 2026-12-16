package com.linnaspro.app

import android.os.Build
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

// ---------- 设备身份 ----------

/**
 * 协议头用的设备名:只取机型名 / 本地命名,**不含**「设备管理里的别名」。
 *
 * 设备管理里的别名是给「人看」的展示名,可能含中文、emoji 或超长文本;OkHttp 对
 * 非 ASCII 头值直接抛 `IllegalArgumentException`(Unexpected char 0x… at …),表现为
 * 「在设备管理里给本机起了中文名 → App 立刻连不上服务器」。所以上报一律走 ASCII 安全值,
 * 展示才用别名(见 [com.linnaspro.app.backup.BackupConfig.deviceName])。
 */
/** B4:设备身份头涉及的机型 / 版本 / 设备名都不随运行期变化,构造一次即可(原来每个请求重建 map + 3 次字符串处理)。 */
@Volatile private var cachedDeviceHeaders: Map<String, String>? = null

fun deviceHeaders(): Map<String, String> {
    cachedDeviceHeaders?.let { return it }
    val model = com.linnaspro.app.Prefs.appContext()?.let { com.linnaspro.app.backup.BackupConfig.headerDeviceName(it) }
        ?: Build.MODEL.ifBlank { "Android" }
    val headers = mapOf(
        "User-Agent" to DeviceUserAgent.build(Prefs.versionName(), Build.MODEL, Build.VERSION.RELEASE),
        "X-Device-Id" to Prefs.deviceId(),
        "X-Device-Name" to model,
    )
    cachedDeviceHeaders = headers
    return headers
}

/** OkHttp 拦截器:让旁路客户端也携带设备身份,避免设备管理里多出「未知设备」。 */
fun deviceIdentityInterceptor(): Interceptor = Interceptor { chain ->
    val b = chain.request().newBuilder()
    deviceHeaders().forEach { (k, v) -> b.header(k, v) }
    chain.proceed(b.build())
}

/**
 * 全应用共享的 HTTP 客户端(AND-P-03)。
 *
 * OkHttp 的连接池与 Dispatcher 只在「同一构建器谱系」之间共享:每 `OkHttpClient()`
 * 都新建一套。此前 Coil 图片加载器、图片查看页、主客户端各建一个 → 三份连接池、
 * 各自重复 TLS 握手,且 `maxRequests` 配额互不统筹。
 *
 * 需要附加拦截器的场景请用 `SharedHttp.client.newBuilder()...build()` 派生,
 * 这样连接池与调度器仍然共用一套。
 */
object SharedHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // 多文件并行上传时允许多条连接同时打同一台服务器(默认每主机 5 条)。
            .dispatcher(
                okhttp3.Dispatcher().apply {
                    maxRequests = 16
                    maxRequestsPerHost = 8
                },
            )
            // 评审安全 #15:先剥跨主机凭据,再(仅对自家 host)补令牌头。
            .addInterceptor(crossHostCredentialStripInterceptor())
            // N2-A-1:应用级拦截器整个 Call 只跑一次,重定向的每一跳由网络级拦截器再剥一次。
            .addNetworkInterceptor(crossHostCredentialStripNetworkInterceptor())
            // B7:媒体 / 直链 / 缩略图请求统一用 X-Token 头带令牌(不再拼 ?token=)。
            .addInterceptor(serverTokenInterceptor())
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            // TLS(B6):自签证书走 TOFU 固定指纹,不依赖系统 CA。
            .let { TlsTrust.configure(it) }
            .build()
    }
}

/**
 * 评审安全 #15:跨主机重定向时剥掉凭据头。
 *
 * OkHttp 的 `RetryAndFollowUpInterceptor` 只在跨 host 时移除 `Authorization`,
 * **不会** 移除自定义的 `X-Token` / `X-Device-Id`。一旦服务端被伪造成 302 到第三方域名,
 * 令牌就会随重定向送到对方。这里按 `baseUrl` 的 host:port 判定:目标不一致就删头。
 */
fun crossHostCredentialStripInterceptor(): Interceptor = Interceptor { chain ->
    val request = chain.request()
    val server = serverHostPort()
    val target = request.url.host + ":" + request.url.port
    if (server != null && server != target) {
        return@Interceptor chain.proceed(
            request.newBuilder()
                .removeHeader("X-Token")
                .removeHeader("Authorization")
                .removeHeader("X-Device-Id")
                .removeHeader("X-Device-Name")
                .removeHeader("X-Vault-Token")
                .removeHeader("X-Series-User")
                .build(),
        )
    }
    chain.proceed(request)
}

/**
 * 跨主机凭据剥落的**网络级**版本。
 *
 * 应用级拦截器一次调用只跑一遍:302 重定向的每一跳由 `RetryAndFollowUpInterceptor`
 * 在内部重建请求,**不会**再次经过应用级拦截器(OkHttp 自带的只会删 `Authorization`)。
 * 所以只挂应用级拦截器时,跳去第三方主机的那一跳仍会带着 `X-Token`。
 *
 * 网络级拦截器位于重定向之下,每一跳都会经过,在这里再剥一次。
 */
fun crossHostCredentialStripNetworkInterceptor(): Interceptor = Interceptor { chain ->
    val request = chain.request()
    val server = serverHostPort()
    val target = request.url.host + ":" + request.url.port
    if (server != null && server != target) {
        return@Interceptor chain.proceed(
            request.newBuilder()
                .removeHeader("X-Token")
                .removeHeader("Authorization")
                .removeHeader("X-Device-Id")
                .removeHeader("X-Device-Name")
                .removeHeader("X-Vault-Token")
                .removeHeader("X-Series-User")
                .build(),
        )
    }
    chain.proceed(request)
}


/**
 * B7:把访问令牌放进 `X-Token` 请求头,而不是拼进 URL 的 `?token=`。
 *
 * 只在目标 URL 的 host:port 与服务端一致时附带,避免把令牌发给第三方域名
 * (Coil 可能加载外链图片、WebView 可能跳外站)。这样 ExoPlayer / Coil /
 * DownloadManager / TransferService 这些不方便逐请求加头的组件也能拿到令牌,
 * 而服务端访问日志、反向代理、复制出去的分享链接里都不再出现令牌。
 */
fun serverTokenInterceptor(): Interceptor = Interceptor { chain ->
    val request = chain.request()
    val server = serverHostPort()
    val target = request.url.host + ":" + request.url.port
    if (server != null && server == target && request.header("X-Token") == null) {
        val tk = ServerConfig.sessionToken.ifBlank { ServerConfig.token }
        if (tk.isNotBlank()) {
            return@Interceptor chain.proceed(request.newBuilder().header("X-Token", tk).build())
        }
    }
    chain.proceed(request)
}

/** 服务端 base_url 的 host:port,解析失败返回 null。 */
private fun serverHostPort(): String? {
    var base = ServerConfig.baseUrl.trim().trimEnd('/')
    if (base.isBlank()) return null
    if (!base.startsWith("http")) base = "http://$base"
    val url = base.toHttpUrlOrNull() ?: return null
    return url.host + ":" + url.port
}
