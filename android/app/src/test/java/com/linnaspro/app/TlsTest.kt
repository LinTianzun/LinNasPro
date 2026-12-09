package com.linnaspro.app

import java.io.File
import java.math.BigInteger
import java.security.MessageDigest
import java.security.Principal
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TLS(B6)护栏:自签证书的 TOFU 固定。
 *
 * 只测纯逻辑与源码结构——真实的 TLS 握手需要设备连到开了 HTTPS 的服务端,
 * 放在手动联调里做,这里保证「指纹口径 / 冒号形态 / 各处客户端确实装了校验」不会回退。
 */
class TlsTest {

    private fun mainFile(relative: String): String {
        val candidates = listOf("src/main/$relative", "app/src/main/$relative", "../app/src/main/$relative")
        for (c in candidates) {
            val f = File(c)
            if (f.isFile) return f.readText()
        }
        throw AssertionError("找不到源码文件:$relative")
    }

    /** 只提供 DER 字节的证书替身:指纹只用到 `encoded`。 */
    internal class FakeCert(private val der: ByteArray) : X509Certificate() {
        override fun getEncoded(): ByteArray = der
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, sigProvider: String?) = Unit
        override fun getPublicKey(): PublicKey = throw UnsupportedOperationException()
        override fun checkValidity() = Unit
        override fun checkValidity(date: Date?) = Unit
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        override fun getIssuerDN(): Principal = throw UnsupportedOperationException()
        override fun getSubjectDN(): Principal = throw UnsupportedOperationException()
        override fun getNotBefore(): Date = Date(0)
        override fun getNotAfter(): Date = Date(0)
        override fun getTBSCertificate(): ByteArray = der
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withECDSA"
        override fun getSigAlgOID(): String = "1.2.840.10045.4.3.2"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): MutableSet<String>? = null
        override fun getNonCriticalExtensionOIDs(): MutableSet<String>? = null
        override fun getExtensionValue(oid: String?): ByteArray? = null
        override fun toString(): String = "FakeCert"
    }

    @Test
    fun 指纹是证书DER的SHA256且为大写十六进制() {
        val der = "linnaspro-tls-test".toByteArray()
        val expected = MessageDigest.getInstance("SHA-256").digest(der)
            .joinToString("") { String.format("%02X", it) }
        val actual = TlsTrust.fingerprint(FakeCert(der))
        assertEquals("指纹必须是 DER 的 SHA-256 大写十六进制", expected, actual)
        assertEquals("SHA-256 指纹固定 64 个字符", 64, actual.length)
        assertTrue("只能出现 0-9A-F", Regex("^[0-9A-F]{64}$").matches(actual))
    }

    @Test
    fun 指纹换成冒号形态便于人工核对() {
        val fp = "0123456789ABCDEF".repeat(4)
        val colon = TlsTrust.colonForm(fp)
        assertEquals("32 组两位 + 31 个冒号", 95, colon.length)
        assertEquals("应切成 32 组", 32, colon.split(":").size)
        assertTrue("首组应是 01", colon.startsWith("01:"))
        assertTrue("末组应是 EF", colon.endsWith(":EF"))
    }

    @Test
    fun 所有OkHttp客户端都装了TOFU校验() {
        val files = listOf(
            "java/com/linnaspro/app/HttpCore.kt",
            "java/com/linnaspro/app/Discovery.kt",
            "java/com/linnaspro/app/VersionCheckActivity.kt",
            "java/com/linnaspro/app/transfer/TransferService.kt",
        )
        for (f in files) {
            val src = mainFile(f)
            assertTrue("$f 的 OkHttp 客户端必须走 TlsTrust.configure", src.contains("TlsTrust.configure"))
        }
    }

    @Test
    fun 进程级默认信任链被替换以覆盖ExoPlayer() {
        val app = mainFile("java/com/linnaspro/app/LinNasApp.kt")
        assertTrue("Application 启动时必须装 TOFU 默认信任链", app.contains("TlsTrust.applyProcessDefaults()"))
        val trust = mainFile("java/com/linnaspro/app/TlsTrust.kt")
        assertTrue("必须覆盖 HttpsURLConnection 默认值", trust.contains("setDefaultSSLSocketFactory"))
        assertTrue("必须覆盖默认 hostnameVerifier", trust.contains("setDefaultHostnameVerifier"))
    }

    @Test
    fun 指纹不一致时拒绝连接而不是放行() {
        val trust = mainFile("java/com/linnaspro/app/TlsTrust.kt")
        assertTrue("不一致必须抛 SSLPeerUnverifiedException", trust.contains("SSLPeerUnverifiedException("))
        assertTrue("首次使用要记录指纹", trust.contains("fun verifyOrPin"))
        assertTrue("必须有清除指纹的入口(重新信任)", trust.contains("fun forget("))
    }

    @Test
    fun 连接流程会把HTTP自动升级为HTTPS() {
        val connect = mainFile("java/com/linnaspro/app/ServerConnectActivity.kt")
        assertTrue("连接前要探测服务端 TLS", connect.contains("TlsBootstrap.preferred("))
        assertTrue("首次固定指纹要提示用户", connect.contains("connect_tls_pinned"))
        assertTrue("保存的必须是升级后的地址", connect.contains("ServerConfig.baseUrl = finalAddr"))
    }

    @Test
    fun 设置页能看到指纹并重新信任() {
        val screen = mainFile("java/com/linnaspro/app/ui/settings/SettingsConnectionScreen.kt")
        assertTrue("连接页要展示指纹", screen.contains("settings_tls_fingerprint"))
        assertTrue("连接页要提供重新信任入口", screen.contains("onRetrust"))
        val activity = mainFile("java/com/linnaspro/app/ui/settings/PreferencesActivity.kt")
        assertTrue("重新信任要清掉已记录指纹", activity.contains("TlsTrust.forget()"))
    }
}
