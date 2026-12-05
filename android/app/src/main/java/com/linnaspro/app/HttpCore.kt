package com.linnaspro.app

import android.os.Build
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
fun deviceHeaders(): Map<String, String> {
    val model = com.linnaspro.app.Prefs.appContext()?.let { com.linnaspro.app.backup.BackupConfig.headerDeviceName(it) }
        ?: Build.MODEL.ifBlank { "Android" }
    return mapOf(
        "User-Agent" to DeviceUserAgent.build(Prefs.versionName(), Build.MODEL, Build.VERSION.RELEASE),
        "X-Device-Id" to Prefs.deviceId(),
        "X-Device-Name" to model,
    )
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
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
