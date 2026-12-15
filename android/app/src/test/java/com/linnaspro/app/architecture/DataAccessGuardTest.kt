package com.linnaspro.app.architecture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * C④ 架构守卫:UI 层的服务端数据访问必须经 [com.linnaspro.app.data.NasRepository],
 * 不允许再直接调 [com.linnaspro.app.LinNasProClient] 的接口方法。
 *
 * 这条约束的价值在于:后续换实现(缓存 / 离线 / 重试)只需要改仓库层一处,
 * 页面代码不必跟着动;同时避免「IO 线程切换散落在页面里」这种历史包袱回流。
 */
class DataAccessGuardTest {

    /** 被禁止的客户端接口名(数据访问类)。URL 拼装也只允许经仓库的纯函数。 */
    private val bannedCalls = listOf(
        "thumbUrl", "rawUrl", "streamUrl", "zipUrl", "absoluteUrl",
        "ls", "delete", "move", "copy", "mkdir", "rename", "info", "fsDirs",
        "search", "searchContent", "media", "mediaHide", "playbackRecent", "shareSpaceFile",
        "spaceStatus", "disks", "version", "serverName",
        "settingsInfo", "changeMyPassword", "logout", "updateToken",
        "backupPrefs", "backupSave", "backupReport", "backupDevices",
        "vaultUnlock", "vaultList", "vaultImportAsync", "vaultTask",
        "archiveExtract", "archiveExtractStatus", "subtitles",
        "profile", "authMe",
        "wolList", "wolAdd", "wolDelete", "wolSend",
    )

    /** `client.x(...)` 与 `repo.raw.x(...)` 同罪:两者都是绕过仓库层、直接在主线程发 HTTP。 */
    private val callPattern = Regex("\\b(?:client|repo\\.raw)\\.(" + bannedCalls.joinToString("|") + ")\\b")
    private val hostClientPattern = Regex("\\bhost\\.client\\.")

    @Test
    fun `ui layer does not call the http client directly`() {
        val root = sourceRoot()
        if (root == null) {
            assumeTrue("源码目录不可见(测试从其它工作目录运行),跳过源码扫描", false)
            return
        }

        val targets = buildList {
            add(File(root, "MainActivity.kt"))
            // P1-8:WoL 设置页也曾直接 repo.raw.wol*(主线程网络),一并纳入扫描范围。
            add(File(root, "WolActivity.kt"))
            addAll(File(root, "ui").walkTopDown().filter { it.isFile && it.extension == "kt" })
        }.filter { it.isFile }

        assertTrue("应至少找到一个界面源文件", targets.size > 3)

        val violations = mutableListOf<String>()
        targets.forEach { file ->
            val text = stripComments(file.readText())
            callPattern.findAll(text).forEach { m ->
                violations += "${file.relativeTo(root).path}: ${m.value}(...)"
            }
            hostClientPattern.findAll(text).forEach { m ->
                violations += "${file.relativeTo(root).path}: host.client.*"
            }
        }

        assertTrue(
            "界面层不得直接调 HTTP 客户端,请改走 NasRepository:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    /** 守卫自身要真的能挡住 repo.raw 逃逸(以及 profile/authMe、wol*)。 */
    @Test
    fun `guard regex covers repo raw escapes and profile authMe wol`() {
        assertTrue(callPattern.containsMatchIn("repo.raw.subtitles(vpath)"))
        assertTrue(callPattern.containsMatchIn("repo.raw.wolList()"))
        assertTrue(callPattern.containsMatchIn("client.profile()"))
        assertTrue(callPattern.containsMatchIn("client.authMe()"))
        assertTrue(callPattern.containsMatchIn("client.wolSend(mac)"))
        assertFalse(callPattern.containsMatchIn("repo.subtitles(vpath)"))
        assertFalse(callPattern.containsMatchIn("repo.wolList()"))
    }

    private fun stripComments(text: String): String = text
        .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        .lineSequence()
        .joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0) line.substring(0, idx) else line
        }

    /** 兼容三种执行目录:模块目录、工程目录、仓库根目录。 */
    private fun sourceRoot(): File? {
        val candidates = listOf(
            "src/main/java/com/linnaspro/app",
            "app/src/main/java/com/linnaspro/app",
            "android/app/src/main/java/com/linnaspro/app",
        )
        return candidates.map { File(it) }.firstOrNull { it.isDirectory }
    }
}
