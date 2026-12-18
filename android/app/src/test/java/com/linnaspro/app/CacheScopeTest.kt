package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * N-A-3:缓存作用域键(server+user)的单元测试。
 *
 * 覆盖 [scopeKeyOf] / [scopedVpathOf] / [unscopedVpathOf] / [OfflineStore.stableIdOf]:
 * 跨服务器、跨用户不得碰撞;空 baseUrl(未登录 / 单机本地)保持 "local" 旧行为。
 */
class CacheScopeTest {

    @Test
    fun `empty base url yields local scope`() {
        assertEquals("local", scopeKeyOf("", ""))
        assertEquals("local", scopeKeyOf("   ", "alice"))
    }

    @Test
    fun `scope key differs across servers for same vpath`() {
        val serverA = scopeKeyOf("http://192.168.1.2:52780", "alice")
        val serverB = scopeKeyOf("http://10.0.0.5:52790", "alice")
        assertNotEquals("不同服务器不得共享作用域", serverA, serverB)
        assertTrue("作用域键必须是 16 位十六进制", serverA.matches(Regex("[0-9a-f]{16}")))
    }

    @Test
    fun `scope key differs across users on same server`() {
        val user1 = scopeKeyOf("http://192.168.1.2:52780", "alice")
        val user2 = scopeKeyOf("http://192.168.1.2:52780", "bob")
        assertNotEquals("同一服务器不同用户不得共享作用域", user1, user2)
    }

    @Test
    fun `scope key is stable and ignores trailing slash`() {
        val a = scopeKeyOf("http://192.168.1.2:52780", "alice")
        val b = scopeKeyOf("http://192.168.1.2:52780/", "alice")
        assertEquals("同服务器(结尾斜杠差异)应得到同一作用域", a, b)
        assertEquals(a, scopeKeyOf("http://192.168.1.2:52780", "alice"))
    }

    @Test
    fun `scoped vpath round trips to user vpath`() {
        val scope = scopeKeyOf("http://192.168.1.2:52780", "alice")
        val user = "/lib1/movies/a.mp4"
        val scoped = scopedVpathOf(scope, user)
        assertTrue(scoped.startsWith("$scope|"))
        assertEquals(user, unscopedVpathOf(scoped))
    }

    @Test
    fun `same vpath scoped under different scopes differs`() {
        val scopeA = scopeKeyOf("http://192.168.1.2:52780", "alice")
        val scopeB = scopeKeyOf("http://10.0.0.5:52790", "bob")
        val vpath = "/lib1/movies/a.mp4"
        assertNotEquals(scopedVpathOf(scopeA, vpath), scopedVpathOf(scopeB, vpath))
    }

    @Test
    fun `offline stableId differs across scopes for same vpath`() {
        val scopeA = scopeKeyOf("http://192.168.1.2:52780", "alice")
        val scopeB = scopeKeyOf("http://10.0.0.5:52790", "bob")
        val vpath = "/lib1/movies/a.mp4"
        val idA = OfflineStore.stableIdOf(scopeA, vpath)
        val idB = OfflineStore.stableIdOf(scopeB, vpath)
        assertNotEquals("跨服务器缓存文件哈希不得相同", idA, idB)
        assertTrue(idA.matches(Regex("[0-9a-f]{64}")))
        assertEquals("同作用域哈希必须稳定", idA, OfflineStore.stableIdOf(scopeA, vpath))
    }
}
