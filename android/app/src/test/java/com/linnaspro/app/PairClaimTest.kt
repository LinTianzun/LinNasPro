package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * T-04 后半:扫码配对走一次性配对码 + POST /api/pair/claim。
 *
 * 锁住三件事:
 *  1. 二维码解析只把码放进 Discovery.Server.pairCode,不直接写 ServerConfig.token;
 *  2. code 优先、token 兜底;
 *  3. claim 响应缺 token 必须解析失败。
 *
 * JSONObject 需要 Robolectric 提供真实实现(纯 JVM 里是 not-mocked stub)。
 */
@RunWith(RobolectricTestRunner::class)
class PairClaimTest {

    private fun pairUri(vararg kv: String) = "linnas://pair?" + kv.joinToString("&")

    @Test
    fun `qrcode with code yields pairCode not global token`() {
        ServerConfig.token = ""
        val s = Discovery.parsePair(pairUri("ip=192.168.1.9", "port=52780", "name=LinNasPro", "code=abc123"))
        assertEquals("192.168.1.9", s?.ip)
        assertEquals(52780, s?.port)
        assertEquals("abc123", s?.pairCode)
        assertEquals("scan must not write token", "", ServerConfig.token)
    }

    @Test
    fun `legacy token param still becomes pairCode`() {
        val s = Discovery.parsePair(pairUri("ip=10.0.0.5", "port=52781", "token=legacy-code"))
        assertEquals("legacy-code", s?.pairCode)
    }

    @Test
    fun `code wins over token when both present`() {
        val s = Discovery.parsePair(pairUri("ip=10.0.0.5", "code=new", "token=old"))
        assertEquals("new", s?.pairCode)
    }

    @Test
    fun `qr without credentials stays credential-free`() {
        val s = Discovery.parsePair(pairUri("ip=10.0.0.5", "port=52780", "name=LinNasPro"))
        assertNull(s?.pairCode)
    }

    @Test
    fun `tls qr yields https base and fingerprint`() {
        val s = Discovery.parsePair(pairUri("ip=10.0.0.5", "port=52790", "tls=1", "fp=AB%3ACD"))
        assertEquals(true, s?.tls)
        assertEquals("AB:CD", s?.fingerprint)
        assertEquals("https://10.0.0.5:52790", s?.baseUrl)
    }

    @Test
    fun `claim response parses session credentials`() {
        val json = "{\"token\":\"sess-xyz\",\"username\":\"admin\",\"role\":\"user\",\"expiresIn\":3600," +
            "\"mustChangePassword\":true,\"multiUser\":true}"
        val res = PairClaimResult.parse(json)
        assertEquals("sess-xyz", res.token)
        assertEquals("admin", res.username)
        assertEquals("user", res.role)
        assertEquals(3600, res.expiresIn)
        assertEquals(true, res.mustChangePassword)
        assertEquals(true, res.multiUser)
    }

    @Test
    fun `claim response without token fails`() {
        try {
            PairClaimResult.parse("{\"username\":\"admin\"}")
            fail("missing token must fail parse")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("token"))
        }
    }

    @Test
    fun `claim response ignores extra fields and defaults expiresIn`() {
        val res = PairClaimResult.parse("{\"token\":\"t\",\"extra\":{\"a\":1}}")
        assertEquals("t", res.token)
        assertEquals(0, res.expiresIn)
        assertEquals("", res.role)
        assertEquals(false, res.mustChangePassword)
        assertEquals(false, res.multiUser)
    }
}
