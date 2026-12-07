package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B1 安全第一批的回归护栏。
 *
 * 这里断言的都是「容易被下一个人顺手改回去」的安全配置:清单关闭备份、
 * FileProvider 不暴露整棵树、崩溃文本脱敏。比手工检查更可靠。
 */
class SecurityTest {

    // ---------- 崩溃 / 错误文本脱敏 ----------

    @Test
    fun redactsTokenInQueryString() {
        val raw = "java.io.IOException: http://192.168.1.5:52780/api/raw?vpath=/x.mp4&t=42&token=deadbeefcafe"
        val out = SecurityRedact.redact(raw)
        assertTrue(out.contains("&token=***"))
        assertTrue(!out.contains("deadbeef"))
        // 转码起点 t= 对排查有用,不能被抹掉
        assertTrue(out.contains("&t=42"))
        assertTrue(out.contains("/api/raw?vpath=/x.mp4"))
    }

    @Test
    fun redactsVaultAndTicketParameters() {
        val out = SecurityRedact.redact("GET /api/vault/thumb?vt=abc123&path=/a.jpg&ticket=zzz HTTP/1.1")
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("zzz"))
        assertTrue(out.contains("vt=***"))
        assertTrue(out.contains("ticket=***"))
    }

    @Test
    fun redactsAuthHeaders() {
        val out = SecurityRedact.redact(
            "> X-Token: 8f3a2b\n> Authorization: Bearer abc.def\n> Cookie: sid=123",
        )
        assertFalse(out.contains("8f3a2b"))
        assertFalse(out.contains("abc.def"))
        assertFalse(out.contains("sid=123"))
        assertTrue(out.contains("X-Token: ***"))
    }

    @Test
    fun keepsOrdinaryTextUntouched() {
        val text = "NullPointerException at com.linnaspro.app.MainActivity.onCreate(MainActivity.kt:42)"
        assertEquals(text, SecurityRedact.redact(text))
    }

    // ---------- 清单 / provider 配置 ----------

    @Test
    fun applicationDisablesAutoBackup() {
        val manifest = readMainFile("AndroidManifest.xml")
        val applicationTag = manifest.substringAfter("<application", "").substringBefore(">")
        assertTrue(
            "application 必须显式 allowBackup=\"false\":默认 true 会把 linnas.xml 里的口令备份上云",
            applicationTag.contains("android:allowBackup=\"false\""),
        )
    }

    @Test
    fun fileProviderDoesNotExposeWholeTrees() {
        val paths = readMainFile("res/xml/file_paths.xml")
        assertFalse(
            "FileProvider 不允许再出现 path=\".\"(会把 filesDir / cacheDir 整棵树暴露出去)",
            Regex("""path\s*=\s*"\.""").containsMatchIn(paths),
        )
        // 收窄后必须仍然覆盖实际共享场景
        for (required in listOf("Download/", "offline/", "share/", "update/")) {
            assertTrue("file_paths.xml 缺少 $required 根", paths.contains(required))
        }
    }
}

/**
 * 读取 android/app/src/main 下的文件。
 *
 * Gradle 单测的工作目录是模块根目录(android/app),但直接 run/debug 单测时
 * 可能落在工程根;这里向上找两级兜底。
 */
private fun readMainFile(relative: String): String {
    val candidates = listOf(
        File("src/main", relative),
        File("app/src/main", relative),
        File("../app/src/main", relative),
    )
    val file = candidates.firstOrNull { it.isFile }
        ?: error("找不到 $relative(工作目录 ${File(".").absolutePath})")
    return file.readText()
}
