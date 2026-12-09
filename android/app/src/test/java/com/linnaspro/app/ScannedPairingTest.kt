package com.linnaspro.app

import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLPeerUnverifiedException
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** 最小 Chain:只让被测拦截器把改写后的 Request 交回来,不发起真实网络。 */
private class CapturingChain(private val request: Request) : Interceptor.Chain {
    var seen: Request = request
        private set

    override fun request(): Request = request
    override fun proceed(request: Request): Response {
        seen = request
        return Response.Builder()
            .request(request)
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .build()
    }

    override fun connection(): Connection? = null
    override fun call(): Call = throw UnsupportedOperationException("not needed in unit test")
    override fun connectTimeoutMillis(): Int = 0
    override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
    override fun readTimeoutMillis(): Int = 0
    override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
    override fun writeTimeoutMillis(): Int = 0
    override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
}

/**
 * S3/S4/S5/A11:扫码配对收尾逻辑。
 *
 * 覆盖:完整会话字段(含重启用的加密元数据)、claim 不携带旧服务器凭据、
 * 二维码 TLS 指纹被固定且不一致时拒绝。
 */
@RunWith(RobolectricTestRunner::class)
class ScannedPairingTest {

    private val fp = "AB".repeat(32) // 64 位大写十六进制,与服务端二维码口径一致

    @Before
    fun setUp() {
        Prefs.init(RuntimeEnvironment.getApplication())
        ServerConfig.clearSession()
        TlsTrust.forget("10.0.0.5:52790")
    }

    private fun tlsServer(fingerprint: String? = fp) = Discovery.Server(
        ip = "10.0.0.5", port = 52790, name = "NAS", version = "1",
        tls = true, fingerprint = fingerprint,
    )

    @Test
    fun `claimed session writes all fields and encrypted metadata`() {
        ServerConfig.token = "old-password"
        ServerConfig.setSession("old-session", "old-user", "viewer")
        ServerConfig.multiUser = false
        ServerConfig.mustChangePassword = false
        ServerConfig.baseUrl = "http://192.168.1.2:52780"

        val result = PairClaimResult(
            token = "new-session", username = "alice", role = "viewer",
            expiresIn = 3600, mustChangePassword = true, multiUser = true,
        )
        ScannedPairing.saveClaimedSession(result, "https://10.0.0.5:52790")

        assertEquals("new-session", ServerConfig.sessionToken)
        assertEquals("alice", ServerConfig.sessionUser)
        assertEquals("viewer", ServerConfig.sessionRole)
        assertEquals(true, ServerConfig.mustChangePassword)
        assertEquals(true, ServerConfig.multiUser)
        assertEquals("https://10.0.0.5:52790", ServerConfig.baseUrl)
        // Prefs.saveSessionMeta / saveIdentity:重启后能恢复,不只是内存里的值。
        assertEquals("new-session", Prefs.get("session_token", ""))
        assertEquals("alice", Prefs.get("sess_user", ""))
        assertEquals("viewer", Prefs.get("sess_role", ""))
        assertEquals("https://10.0.0.5:52790", Prefs.get("sess_base_url", ""))
    }

    @Test
    fun `claim client strips stale X-Token and Authorization`() {
        val client = LinNasProClient()
        assertTrue("claim must use the stripping client",
            client.claimHttp.interceptors.contains(ClaimCredentialStripInterceptor))
        assertFalse("normal client must keep its token interceptor",
            client.http.interceptors.contains(ClaimCredentialStripInterceptor))

        val req = Request.Builder()
            .url("https://10.0.0.5:52790/api/pair/claim")
            .header("X-Token", "previous-server-token")
            .header("Authorization", "Basic cHJldmlvdXM=")
            .build()
        val chain = CapturingChain(req)
        ClaimCredentialStripInterceptor.intercept(chain)
        assertNull(chain.seen.header("X-Token"))
        assertNull(chain.seen.header("Authorization"))
    }

    @Test
    fun `qr fingerprint is pinned for host port`() {
        assertNull(ScannedPairing.applyFingerprint(tlsServer()))
        assertEquals(fp, TlsTrust.pinned("10.0.0.5:52790"))
        // 再扫同一台、同样的指纹应当放行且不改写固定值。
        assertNull(ScannedPairing.applyFingerprint(tlsServer()))
        assertEquals(fp, TlsTrust.pinned("10.0.0.5:52790"))
    }

    @Test
    fun `mismatched qr fingerprint is rejected without overwriting pin`() {
        val other = "CD".repeat(32)
        var pinCalls = 0
        val err = ScannedPairing.applyFingerprint(
            tlsServer(other),
            pin = { _, _ -> pinCalls++ },
            pinned = { fp },
        )
        assertNotNull("fingerprint mismatch must be rejected", err)
        assertEquals(0, pinCalls)
        assertTrue("错误应说明指纹不一致", err!!.contains("AB", ignoreCase = true))
    }

    @Test
    fun `colon form fingerprint normalizes to server form`() {
        val colon = fp.chunked(2).joinToString(":")
        val normalized = ScannedPairing.normalizeFingerprint(colon)
        assertEquals(fp, normalized)
        assertNull(ScannedPairing.normalizeFingerprint("not-a-fingerprint"))
    }

    @Test
    fun `claim handshake trusts only the qr fingerprint`() {
        // claim 阶段 baseUrl 还是旧服务器,不能按它查全局 TOFU;二维码指纹直接定信任。
        val cert = TlsTest.FakeCert("claim-certificate-der".toByteArray())
        val expected = TlsTrust.fingerprint(cert)
        TlsTrust.trustManagerFor(expected).checkServerTrusted(arrayOf(cert), "TLS")
        try {
            TlsTrust.trustManagerFor("00".repeat(32)).checkServerTrusted(arrayOf(cert), "TLS")
            fail("fingerprint mismatch must fail the claim handshake")
        } catch (_: SSLPeerUnverifiedException) {
            // expected
        }
    }

    @Test
    fun `plain http qr does not touch tls pins`() {
        val plain = Discovery.Server(ip = "10.0.0.5", port = 52780, name = "NAS", version = "1")
        var pinCalls = 0
        assertNull(ScannedPairing.applyFingerprint(plain, pin = { _, _ -> pinCalls++ }))
        assertEquals(0, pinCalls)
    }
}
