package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 二轮深度审查 N2-A-2 / N2-A-3 的回归护栏。
 *
 * N2-A-2:OfflineCacheActivity 的点击回调曾在主线程直接调非 suspend 的
 * OfflineDownloader.pause / cancel / pauseAll / resumeAll / onNetworkPrefsChanged /
 * retry —— 这些函数内部 runBlocking 查 Room,Room 的 assertNotMainThread() 会抛异常。
 * 现在所有会触达 Room 的调用都必须在 withContext(Dispatchers.IO) 内;retry 自身
 * 也要先切 IO 再 OfflineStore.get(调用方 lifecycleScope.launch 默认 Main)。
 *
 * N2-A-3:ServerConnectActivity.connect() 先改 baseUrl 再探测新服务器,旧 token
 * 会经 serverTokenInterceptor 的 X-Token 头发给新主机。现在探测前先清空
 * token / sessionToken,失败还回去,成功保持清空。
 */
class OfflineCacheThreadAndServerTokenGuardTest {

    private fun readMain(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/linnaspro/app/$relative"),
            File("app/src/main/java/com/linnaspro/app/$relative"),
            File("../app/src/main/java/com/linnaspro/app/$relative"),
        )
        for (f in candidates) if (f.exists()) return f.readText()
        throw AssertionError("找不到源文件 $relative(工作目录 ${File(".").absolutePath})")
    }

    /** index 是否落在某个 withContext(Dispatchers.IO) { ... } 的成对花括号范围内。 */
    private fun insideWithContextIo(src: String, index: Int): Boolean {
        val marker = "withContext(Dispatchers.IO)"
        var at = src.indexOf(marker)
        while (at >= 0) {
            if (at < index) {
                val open = src.indexOf('{', at)
                if (open in at until index) {
                    var depth = 0
                    var i = open
                    while (i < src.length) {
                        when (src[i]) {
                            '{' -> depth++
                            '}' -> {
                                depth--
                                if (depth == 0) break
                            }
                        }
                        i++
                    }
                    if (index < i) return true
                }
            }
            at = src.indexOf(marker, at + marker.length)
        }
        return false
    }

    @Test
    fun 离线缓存页回调的Room调用都在IO上下文() {
        val src = readMain("OfflineCacheActivity.kt")
        val tokens = listOf(
            "OfflineDownloader.pause(",
            "OfflineDownloader.cancel(",
            "OfflineDownloader.pauseAll(",
            "OfflineDownloader.resume(",
            "OfflineDownloader.resumeAll(",
            "OfflineDownloader.retry(",
            "OfflineDownloader.onNetworkPrefsChanged(",
            "OfflineDownloader.enforceLimit(",
        )
        for (token in tokens) {
            var idx = src.indexOf(token)
            assertTrue("$token 不存在,护栏失效(改名后请同步本测试)", idx >= 0)
            while (idx >= 0) {
                val line = src.substring(0, idx).count { it == '\n' } + 1
                assertTrue(
                    "$token 在 OfflineCacheActivity.kt:$line 不在 withContext(Dispatchers.IO) 内,会在主线程查 Room",
                    insideWithContextIo(src, idx),
                )
                idx = src.indexOf(token, idx + token.length)
            }
        }
    }

    @Test
    fun retry自身先切IO再读Room() {
        val src = readMain("OfflineDownloader.kt")
        val sig = "suspend fun retry(ctx: Context, vpath: String): Boolean = withContext(Dispatchers.IO) {"
        assertTrue("retry 必须在 withContext(Dispatchers.IO) 内读 OfflineStore", src.contains(sig))
        val at = src.indexOf(sig)
        val getAt = src.indexOf("OfflineStore.get(app, vpath)", at)
        assertTrue("retry 的 OfflineStore.get 必须落在 IO 块里", getAt > at && insideWithContextIo(src, getAt))
    }

    @Test
    fun 切服务器探测前先清旧token失败恢复成功保持清空() {
        val src = readMain("ServerConnectActivity.kt")
        val start = src.indexOf("private fun connect()")
        val end = src.indexOf("private fun loadHistory()", start)
        assertTrue("找不到 connect()", start >= 0 && end > start)
        val body = src.substring(start, end)

        val probeAt = body.indexOf("TlsBootstrap.preferred(")
        val clearTokenAt = body.indexOf("ServerConfig.token = \"\"")
        val clearSessionAt = body.indexOf("ServerConfig.sessionToken = \"\"")
        assertTrue("找不到探测调用", probeAt > 0)
        assertTrue("探测前必须先清 token", clearTokenAt in 0 until probeAt)
        assertTrue("探测前必须先清 sessionToken", clearSessionAt in 0 until probeAt)
        assertTrue("必须先记下旧 token 以便失败恢复", body.indexOf("val oldToken = ServerConfig.token") in 0 until clearTokenAt)
        assertTrue(
            "必须先记下旧 sessionToken 以便失败恢复",
            body.indexOf("val oldSessionToken = ServerConfig.sessionToken") in 0 until clearTokenAt,
        )

        val failAt = body.indexOf("if (!ok.first)")
        val failEnd = body.indexOf("return@launch", failAt)
        assertTrue("找不到失败分支", failAt > 0 && failEnd > failAt)
        val failBlock = body.substring(failAt, failEnd)
        assertTrue("失败必须恢复旧 baseUrl", failBlock.contains("ServerConfig.baseUrl = oldBase"))
        assertTrue("失败必须恢复旧 token", failBlock.contains("ServerConfig.token = oldToken"))
        assertTrue("失败必须恢复旧 sessionToken", failBlock.contains("ServerConfig.sessionToken = oldSessionToken"))

        val successAt = body.lastIndexOf("ServerConfig.baseUrl = finalAddr")
        assertTrue("找不到成功分支", successAt > failEnd)
        assertTrue(
            "成功路径必须保持 token 清空",
            body.indexOf("ServerConfig.token = \"\"", successAt) > successAt,
        )
        assertTrue(
            "成功路径必须保持 sessionToken 清空",
            body.indexOf("ServerConfig.sessionToken = \"\"", successAt) > successAt,
        )
    }
}
