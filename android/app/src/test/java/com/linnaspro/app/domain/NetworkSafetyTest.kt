package com.linnaspro.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 手动地址的「公网 HTTP 明文」提示判断。 */
class NetworkSafetyTest {

    @Test
    fun `私有网段与回环地址不提示`() {
        assertFalse(NetworkSafety.isPubliclyReachable("http://192.168.1.5:52780"))
        assertFalse(NetworkSafety.isPubliclyReachable("http://10.0.0.2:52780/ui/"))
        assertFalse(NetworkSafety.isPubliclyReachable("http://172.20.1.2"))
        assertFalse(NetworkSafety.isPubliclyReachable("http://127.0.0.1:52780"))
        assertFalse(NetworkSafety.isPubliclyReachable("http://169.254.10.10"))
    }

    @Test
    fun `Tailscale 与本地域名不提示`() {
        assertFalse(NetworkSafety.isPubliclyReachable("http://100.101.102.103:52780"))
        assertFalse(NetworkSafety.isPubliclyReachable("http://nas.local:52780"))
        assertFalse(NetworkSafety.isPubliclyReachable("http://nas.ts.net"))
        assertFalse(NetworkSafety.isPubliclyReachable("http://localhost:52780"))
    }

    @Test
    fun `公网地址与普通域名提示`() {
        assertTrue(NetworkSafety.isPubliclyReachable("http://8.8.8.8:52780"))
        assertTrue(NetworkSafety.isPubliclyReachable("https://203.0.113.9"))
        assertTrue(NetworkSafety.isPubliclyReachable("http://example.com"))
        assertTrue(NetworkSafety.isPubliclyReachable("nas.example.com:52780"))
    }

    @Test
    fun `IPv6 私有与公网区分`() {
        assertFalse(NetworkSafety.isPubliclyReachable("http://[fd00::1]:52780"))
        assertFalse(NetworkSafety.isPubliclyReachable("http://[::1]:52780"))
        assertTrue(NetworkSafety.isPubliclyReachable("http://[2001:db8::1]:52780"))
    }

    @Test
    fun `空地址与非法输入不提示`() {
        assertFalse(NetworkSafety.isPubliclyReachable(""))
        assertFalse(NetworkSafety.isPubliclyReachable("http://"))
        assertEquals(null, NetworkSafety.extractHost("   "))
    }
}
