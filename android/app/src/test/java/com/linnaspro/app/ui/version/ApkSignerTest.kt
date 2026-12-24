package com.linnaspro.app.ui.version

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** APK 签名指纹核对与 GitHub 权限引导的纯逻辑单测。 */
@RunWith(RobolectricTestRunner::class)
class ApkSignerTest {
    @Test
    fun sha256HexMatchesKnownVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ApkSigner.sha256Hex("abc".toByteArray()))
    }

    @Test
    fun verdictComparesSignaturesCaseInsensitively() {
        assertEquals(SignerVerdict.SAME, ApkSigner.verdict(listOf("AA", "BB"), listOf("aa")))
        assertEquals(SignerVerdict.SAME, ApkSigner.verdict(listOf("AA", "BB"), listOf("aa", "bb")))
        assertEquals(SignerVerdict.MISMATCH, ApkSigner.verdict(listOf("AA"), listOf("CC")))
        // APK 多签名里有一个不在本机集合中 → 不一致。
        assertEquals(SignerVerdict.MISMATCH, ApkSigner.verdict(listOf("AA"), listOf("AA", "CC")))
        // 任一侧读取失败 → 放行(UNKNOWN),避免旧机型无法更新。
        assertEquals(SignerVerdict.UNKNOWN, ApkSigner.verdict(emptyList(), listOf("AA")))
        assertEquals(SignerVerdict.UNKNOWN, ApkSigner.verdict(listOf("AA"), emptyList()))
    }

    @Test
    fun permissionHintOnlyMatchesGithubAccessErrors() {
        assertTrue(isGithubPermissionHint("Resource not accessible by personal access token (Contents: Read)"))
        assertTrue(isGithubPermissionHint("GitHub API 403 Forbidden"))
        assertTrue(isGithubPermissionHint("仓库为私有，需配置 LINNAS_UPDATE_TOKEN"))
        assertFalse(isGithubPermissionHint("登录状态已失效,请重新登录"))
        assertFalse(isGithubPermissionHint("超时"))
        assertFalse(isGithubPermissionHint(""))
    }

    @Test
    fun githubSettingsUrlFallsBackToDefaultRepo() {
        assertEquals("https://github.com/LinTianzun/LinNasPro/settings", githubRepoSettingsUrl(""))
        assertEquals("https://github.com/me/fork/settings", githubRepoSettingsUrl("me/fork"))
    }

    @Test
    fun parseServerVersionReadsSourceAndMessage() {
        val v = parseServerVersion(
            """{"versionName":"2.4.155","versionCode":366,"url":"http://x/apk","notes":"- a","source":"github","repo":"me/fork","message":"private repo"}""",
        )
        assertEquals(366L, v.code)
        assertEquals("2.4.155", v.name)
        assertEquals("github", v.source)
        assertEquals("me/fork", v.repo)
        assertEquals("private repo", v.message)
        // 旧服务端缺字段不崩。
        val old = parseServerVersion("""{"versionName":"2.0.0","versionCode":10}""")
        assertEquals(10L, old.code)
        assertEquals("", old.source)
    }

    @Test
    fun updateCheckNotificationComparesByVersionCode() {
        assertTrue(com.linnaspro.app.UpdateCheckWorker.shouldNotify("2.4.154", 365, 366, "2.4.155"))
        assertFalse(com.linnaspro.app.UpdateCheckWorker.shouldNotify("2.4.154", 365, 365, "2.4.154"))
        assertFalse(com.linnaspro.app.UpdateCheckWorker.shouldNotify("2.4.154", 365, 0, "0"))
    }
}