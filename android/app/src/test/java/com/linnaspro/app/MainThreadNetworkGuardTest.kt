package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-14 审查 P1-8 / A-P1-1 / A-P1-2 的回归护栏(Android 2.4.83):
 * 主线程同步网络调用迁回 NasRepository 的 suspend 入口——profile / subtitles / WoL 四处。
 *
 * 对应的行为守卫在 `architecture/DataAccessGuardTest`(源码扫描:client.* 与 repo.raw.* 同罪)。
 */
class MainThreadNetworkGuardTest {

    private fun readMain(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/linnaspro/app/$relative"),
            File("app/src/main/java/com/linnaspro/app/$relative"),
            File("../app/src/main/java/com/linnaspro/app/$relative"),
        )
        for (f in candidates) if (f.exists()) return f.readText()
        throw AssertionError("找不到源文件 $relative(工作目录 ${File(".").absolutePath})")
    }

    @Test
    fun profile走仓库层suspend() {
        val repo = readMain("data/NasRepository.kt")
        assertTrue(repo.contains("suspend fun profile(): ServerProfile = io { client.profile() }"))
        val main = readMain("MainActivity.kt")
        assertFalse("refreshMeDisks 不得再直接 client.profile()", main.contains("client.profile()"))
        assertTrue("应改走 repo.profile()", main.contains("repo.profile()"))
    }

    @Test
    fun findSubtitle是suspend且走仓库层() {
        val tabHost = readMain("ui/tabs/TabHost.kt")
        assertTrue(tabHost.contains("suspend fun findSubtitle(vpath: String): String?"))
        val main = readMain("MainActivity.kt")
        assertTrue(main.contains("override suspend fun findSubtitle(vpath: String): String?"))
        assertFalse("不得再经 repo.raw.subtitles 逃逸", main.contains("repo.raw.subtitles("))
        assertTrue("应改走 repo.subtitles(vpath)", main.contains("repo.subtitles(vpath)"))
    }

    @Test
    fun wol四处走仓库层suspend() {
        val repo = readMain("data/NasRepository.kt")
        listOf(
            "suspend fun wolList(): List<WolHost>",
            "suspend fun wolAdd(name: String, mac: String): WolHost",
            "suspend fun wolDelete(id: String)",
            "suspend fun wolSend(mac: String, addr: String = \"\")",
        ).forEach { sig -> assertTrue("NasRepository 缺 $sig", repo.contains(sig)) }
        val wol = readMain("WolActivity.kt")
        assertFalse("WolActivity 不得再 repo.raw.wol*(主线程网络)", wol.contains("repo.raw."))
        assertTrue(wol.contains("repo.wolAdd("))
        assertTrue(wol.contains("repo.wolDelete("))
        assertTrue(wol.contains("repo.wolList()"))
        assertTrue(wol.contains("repo.wolSend("))
    }
}
