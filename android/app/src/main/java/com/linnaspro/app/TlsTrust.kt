package com.linnaspro.app

import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

/**
 * 自签证书的 TOFU(首次使用即信任)固定。
 *
 * 服务端默认只提供 HTTP(明文),可在配置里开 `tlsEnabled` 后用自签证书监听 HTTPS 端口。
 * 局域网 NAS 没有公网域名,做不了 ACME,所以客户端走 TOFU:
 * 第一次握手时把证书指纹记进本地(按 host:port 存),之后每次握手必须与记录一致;
 * 不一致就**拒绝连接**并给出可读原因——这才是比明文强的地方。
 *
 * 指纹定义与服务端 `/api/server/tls` 一致:叶子证书 DER 的 SHA-256,大写十六进制。
 * 用户可以在「设置 → 服务器」看到当前指纹,并「重新信任」以接受重签后的证书
 * (换 IP / 重装服务端都会导致重签)。
 */
object TlsTrust {
    private const val PREF_PREFIX = "tls_fp:"
    const val PREF_CURRENT = "tls_fp:current"

    /** 证书 DER 的 SHA-256,大写十六进制(64 字符)。 */
    fun fingerprint(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format("%02X", b))
        return sb.toString()
    }

    /** 把 64 位十六进制改写成 AB:CD:… 的展示形态(与服务端一致)。 */
    fun colonForm(fp: String): String = fp.chunked(2).joinToString(":")

    private fun pinKeyOf(hostPort: String): String = PREF_PREFIX + hostPort.lowercase()

    /** 当前服务器的 host:port(与 ServerConfig.host() 同源,不含协议)。 */
    fun currentHostPort(): String = ServerConfig.host().lowercase()

    fun pinned(hostPort: String = currentHostPort()): String? =
        Prefs.get(pinKeyOf(hostPort), "").ifBlank { null }

    fun pin(fingerprint: String, hostPort: String = currentHostPort()) {
        Prefs.set(pinKeyOf(hostPort), fingerprint)
    }

    /** 忘掉某个服务器的固定指纹(下次连接重新 TOFU)。 */
    fun forget(hostPort: String = currentHostPort()) {
        Prefs.set(pinKeyOf(hostPort), "")
    }

    /** 当前连接是否走 HTTPS。 */
    val usingTls: Boolean
        get() = ServerConfig.baseUrl.trim().startsWith("https://", ignoreCase = true)

    /**
     * 校验或首次固定。返回 true 表示「首次记录指纹」(调用方可提示用户)。
     * 指纹不一致时抛 [SSLPeerUnverifiedException],消息直接给用户看。
     */
    fun verifyOrPin(cert: X509Certificate, hostPort: String): Boolean {
        val actual = fingerprint(cert)
        val known = pinned(hostPort)
        if (known == null) {
            pin(actual, hostPort)
            return true
        }
        if (known.equals(actual, ignoreCase = true)) return false
        val message = LinNasProApp.instance
            ?.getString(R.string.tls_fingerprint_mismatch, colonForm(known), colonForm(actual))
            ?: "Certificate fingerprint mismatch: pinned ${colonForm(known)}, got ${colonForm(actual)}"
        throw SSLPeerUnverifiedException(message)
    }

    fun trustManager(hostPortProvider: () -> String): X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException(LinNasProApp.instance?.getString(R.string.tls_no_certificate) ?: "server sent no certificate")
            leaf.checkValidity()
            verifyOrPin(leaf, hostPortProvider())
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    fun socketFactory(hostPortProvider: () -> String = { currentHostPort() }): SSLSocketFactory {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(trustManager(hostPortProvider)), SecureRandom())
        return ctx.socketFactory
    }

    /**
     * 扫码配对的一次性信任管理器:只认二维码声明的指纹,不读也不写全局 TOFU 记录。
     *
     * claim 阶段 ServerConfig.baseUrl 必须保持旧值(否则会把旧 token 发给新服务器),
     * 常规 trustManager 因此会用旧的 host:port 查固定指纹——对不上就拒绝、或对上了
     * 还会把新证书固定到旧 key 上。这里改用二维码里已声明的指纹直接校验握手。
     */
    fun trustManagerFor(expectedFingerprint: String): X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull()
                ?: throw CertificateException(LinNasProApp.instance?.getString(R.string.tls_no_certificate) ?: "server sent no certificate")
            leaf.checkValidity()
            val actual = fingerprint(leaf)
            if (!actual.equals(expectedFingerprint, ignoreCase = true)) {
                throw SSLPeerUnverifiedException(
                    LinNasProApp.instance?.getString(
                        R.string.tls_fingerprint_mismatch, colonForm(expectedFingerprint), colonForm(actual),
                    ) ?: "Certificate fingerprint mismatch: expected ${colonForm(expectedFingerprint)}, got ${colonForm(actual)}",
                )
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** 用指定信任管理器构造 SSL socket 工厂(配对 claim 专用)。 */
    fun socketFactoryFor(trust: X509TrustManager): SSLSocketFactory {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(trust), SecureRandom())
        return ctx.socketFactory
    }

    /**
     * 让 OkHttp 使用 TOFU 校验。
     *
     * hostnameVerifier 放宽为「只要指纹对就认」:自签证书的 SAN 是签发生成时的 IP,
     * DHCP 换地址后域名/IP 与证书不符但指纹仍可信,真正的身份来自指纹固定。
     */
    fun configure(builder: OkHttpClient.Builder, hostPortProvider: () -> String = { currentHostPort() }): OkHttpClient.Builder =
        builder
            .sslSocketFactory(socketFactory(hostPortProvider), trustManager(hostPortProvider))
            .hostnameVerifier { _, _ -> true }

    /**
     * 把 TOFU 装进进程级的 `HttpsURLConnection` 默认值。
     *
     * ExoPlayer 的 `DefaultHttpDataSource` 与少数零散调用走的是 `HttpsURLConnection`,
     * 不方便逐个注入 OkHttp,所以统一在 Application 启动时改默认 SSLSocketFactory。
     * 系统 DownloadManager 是独立进程,注入不到——保险箱 / 普通下载都走 TransferService,
     * 不受影响。
     */
    fun applyProcessDefaults() {
        HttpsURLConnection.setDefaultSSLSocketFactory(socketFactory())
        HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
    }
}
