package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B7 护栏:访问令牌一律走 `X-Token` 请求头,不再拼进 URL 的 `?token=`。
 *
 * 这些断言看的是源码文本而不是运行期行为 —— 令牌泄漏是「某个新写的直链又拼了一次
 * ?token=」这类回归,只有把规则钉在源码上才挡得住。运行期行为用 Roborazzi / 手测覆盖。
 */
class TokenUrlTest {

    private fun mainDir(): File {
        val candidates = listOf(
            "src/main/java/com/linnaspro/app",
            "app/src/main/java/com/linnaspro/app",
            "../app/src/main/java/com/linnaspro/app",
        )
        for (c in candidates) {
            val f = File(c)
            if (f.isDirectory) return f
        }
        throw IllegalStateException(
            "找不到 Android 主源码目录,当前工作目录=" + File(".").absolutePath,
        )
    }

    private fun read(name: String): String = File(mainDir(), name).readText()

    /** 直链类 URL 构造器不得再要求把令牌拼进 URL。 */
    @Test
    fun 直链与缩略图URL不再携带口令() {
        for (name in listOf("ClientFiles.kt", "ClientVault.kt", "ClientUpload.kt")) {
            val src = read(name)
            assertFalse(
                "$name 仍在用 withToken = true 把令牌拼进 URL",
                src.contains("withToken = true"),
            )
        }
    }

    /** 唯一允许的例外:把 URL 交给外部应用(无法自定义请求头)的那一次。 */
    @Test
    fun 空间附件直链只在外部打开时附带口令() {
        val src = (read("SpaceActivity.kt") + read("SpaceMessageList.kt") + read("SpaceComposeSend.kt") + read("SpaceSelectSearch.kt") + read("SpaceAttachmentOps.kt"))
        assertEquals(
            "SpaceActivity 里 spaceAttachmentUrl(..., withToken = true) 应只有 1 处(ACTION_VIEW 外部应用)",
            1,
            Regex("spaceAttachmentUrl\\(a\\.id, withToken = true\\)").findAll(src).count(),
        )
    }

    /** ExoPlayer 与系统 DownloadManager 走请求头。 */
    @Test
    fun 播放器与系统下载器用请求头带令牌() {
        assertTrue(
            "PlayerController 必须给 ExoPlayer 配置 X-Token 头",
            read("PlayerController.kt").contains("\"X-Token\" to client.effectiveToken()"),
        )
        assertTrue(
            "Downloads 必须给 DownloadManager 加 X-Token 头",
            read("Downloads.kt").contains(".addRequestHeader(\"X-Token\""),
        )
    }

    /** OkHttp 侧的两个客户端谱系都要装拦截器,否则 Coil / 传输会 401。 */
    @Test
    fun 共享客户端与传输客户端都装了令牌拦截器() {
        val core = read("HttpCore.kt")
        assertTrue("HttpCore 缺少 serverTokenInterceptor 定义", core.contains("fun serverTokenInterceptor()"))
        assertTrue(
            "SharedHttp 没有挂 serverTokenInterceptor",
            core.contains(".addInterceptor(serverTokenInterceptor())"),
        )
        assertTrue(
            "TransferHttp 没有挂 serverTokenInterceptor",
            read("transfer/TransferService.kt").contains("serverTokenInterceptor()"),
        )
    }

    /** 只对服务端自己的 host:port 附加令牌,避免泄露给第三方域名。 */
    @Test
    fun 拦截器只对服务端主机附带令牌() {
        val core = read("HttpCore.kt")
        assertTrue("拦截器缺少主机比对", core.contains("serverHostPort()"))
        assertTrue("拦截器缺少已带头的短路判断", core.contains("request.header(\"X-Token\") == null"))
    }

    /** 更新检查也要用请求头,不能再用 ?token=。 */
    @Test
    fun 更新检查不再把口令拼进URL() {
        val src = read("VersionCheckActivity.kt")
        assertFalse("VersionCheckActivity 仍在拼 ?token=", src.contains("\"?token=\""))
        assertTrue("VersionCheckActivity 应改用 X-Token 头", src.contains("header(\"X-Token\", token)"))
    }

    /**
     * 2.0.0 内测回归:检查更新能查到新版本,但下载 APK 报 HTTP 401。
     * 原因是 `/api/app/apk` 需要鉴权,B7 把令牌从 URL 挪走后下载请求既没带 `?token=`
     * 也没带 `X-Token` 头。这条断言把「更新包下载必须带请求头」钉死。
     */
    @Test
    fun 更新包下载走XToken请求头() {
        // 下载逻辑已抽到 ui/version/UpdateDownloader.kt（分段续传），断言跟到新文件继续钉死。
        val src = read("ui/version/UpdateDownloader.kt")
        val start = src.indexOf("private fun fetchToPart(")
        assertTrue("找不到 fetchToPart", start >= 0)
        val body = src.substring(start)
        assertTrue("下载请求未附加 X-Token 头", body.contains("header(\"X-Token\", token)"))
        assertTrue("下载未在 401 时给出会话失效提示", body.contains("R.string.vc_session_expired"))
        assertTrue("下载不应把令牌拼进 URL", !body.contains("\"?token=\""))
    }

}
