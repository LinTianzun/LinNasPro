package com.linnaspro.app

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * 连接时把 HTTP 自动升级为 HTTPS。
 *
 * 流程:先按用户给/发现到的 `http://host:port` 拉一次公开的 `/api/server/tls`;
 * 若服务端开了 TLS,就换成 `https://host:tlsPort` 做一次真实握手(TOFU 在这里固定指纹),
 * 握手通过、`/api/health` 返回 200 才切换到 https;任何一步失败都保留原来的 http 地址,
 * 保证「服务端没开 TLS」或「证书已变」时不会把 App 卡死在连不上的地址上。
 */
object TlsBootstrap {
    data class Info(val enabled: Boolean, val port: Int, val fingerprint: String?, val scheme: String)

    private val plain: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    /** 读取服务端 TLS 状态;连不上 / 不是 LinNasPro 返回 null。 */
    suspend fun info(httpBase: String): Info? = withContext(Dispatchers.IO) {
        runCatching {
            val base = httpBase.trim().trimEnd('/')
            val url = (if (base.startsWith("http")) base else "http://$base") + "/api/server/tls"
            plain.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                val o = JSONObject(body)
                Info(
                    enabled = o.optBoolean("enabled", false),
                    port = o.optInt("port", 0),
                    fingerprint = o.optString("fingerprint", "").ifBlank { null },
                    scheme = o.optString("scheme", "http"),
                )
            }
        }.getOrNull()
    }

    /**
     * 返回最终应当写入 `ServerConfig.baseUrl` 的地址。
     * 服务端开了 TLS 且握手通过 → `https://host:tlsPort`;否则原样返回(补上 http:// 前缀)。
     */
    suspend fun preferred(base: String): String = withContext(Dispatchers.IO) {
        val trimmed = base.trim().trimEnd('/')
        if (trimmed.startsWith("https://", ignoreCase = true)) return@withContext trimmed
        val httpBase = if (trimmed.startsWith("http://", ignoreCase = true)) trimmed else "http://$trimmed"
        val info = info(httpBase) ?: return@withContext httpBase
        if (!info.enabled || info.port <= 0) return@withContext httpBase
        val url = httpBase.toHttpUrlOrNull() ?: return@withContext httpBase
        val hostPort = "${url.host}:${info.port}"
        val candidate = "https://${url.host}:${info.port}"
        val ok = runCatching {
            val client = TlsTrust.configure(OkHttpClient.Builder()) { hostPort }
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
            client.newCall(Request.Builder().url("$candidate/api/health").build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (ok) candidate else httpBase
    }
}
