package com.linnaspro.app.errtext

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.ApiException
import com.linnaspro.app.LockoutException
import com.linnaspro.app.R
import com.linnaspro.app.ui.errtext.ErrorText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 统一错误文案层单测(Robolectric,拿到真实 res 资源):
 *  - 映射函数各分支(超时 / 连接失败 / HTTP 4xx / HTTP 5xx / 未知)都产出**非空**文案;
 *  - 输出**不含**原始异常的英文堆栈片段(e.message 不再直接上屏);
 *  - errors.xml 的每个词条在 values-en/errors.xml 都有同名项(自校验,
 *    因为 I18nGuardTest 只比对 strings.xml);
 *  - errtext 包里的 Kotlin 文件不含中文字面量(I18nGuardTest 对新文件基线为 0)。
 *
 * 注意:本文件断言消息保持 ASCII(I18nGuardTest 会统计新增中文串)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ErrorTextTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    // ---------- 映射分支 ----------

    @Test
    fun timeout_mapsToNonEmptyFriendlyText() {
        val e = SocketTimeoutException("timeout")
        val msg = ErrorText.friendlyText(ctx, e, R.string.err_generic)
        assertTrue("timeout message must be non-empty", msg.isNotBlank())
        assertFalse("must not leak raw english message", msg.contains("timeout"))
    }

    @Test
    fun connectFailed_mapsToNonEmptyFriendlyText() {
        val e = ConnectException("Connection refused")
        val msg = ErrorText.friendlyText(ctx, e, R.string.err_generic)
        assertTrue("connect-failed message must be non-empty", msg.isNotBlank())
        assertFalse("must not leak raw english message", msg.contains("Connection refused"))
    }

    @Test
    fun unknownHost_mapsToNonEmptyFriendlyText() {
        val e = UnknownHostException("unresolved host")
        val msg = ErrorText.friendlyText(ctx, e, R.string.err_generic)
        assertTrue("unknown-host message must be non-empty", msg.isNotBlank())
        assertFalse("must not leak raw english message", msg.contains("unresolved host"))
    }

    @Test
    fun http4xx_mapsToNonEmptyFriendlyText() {
        val e = ApiException("HTTP 404", 404)
        val msg = ErrorText.friendlyText(ctx, e, R.string.err_generic)
        assertTrue("4xx message must be non-empty", msg.isNotBlank())
        assertFalse("must not leak raw english message", msg.contains("HTTP 404"))
    }

    @Test
    fun http5xx_mapsToNonEmptyFriendlyText() {
        val e = ApiException("HTTP 503", 503)
        val msg = ErrorText.friendlyText(ctx, e, R.string.err_generic)
        assertTrue("5xx message must be non-empty", msg.isNotBlank())
        assertFalse("must not leak raw english message", msg.contains("HTTP 503"))
    }

    @Test
    fun rateLimited_mapsToNonEmptyFriendlyText() {
        val e = LockoutException(30)
        val msg = ErrorText.friendlyText(ctx, e, R.string.err_generic)
        assertTrue("rate-limited message must be non-empty", msg.isNotBlank())
        assertFalse("must not leak raw english message", msg.contains("30"))
    }

    @Test
    fun unknownException_usesFallback() {
        val e = IllegalStateException("weird state")
        val msg = ErrorText.friendlyText(ctx, e, R.string.err_generic)
        // 未知异常 → 走 fallback(通用文案),不泄漏原始 message。
        assertEquals(ctx.getString(R.string.err_generic), msg)
        assertFalse("must not leak raw english message", msg.contains("weird state"))
    }

    @Test
    fun friendlyText_neverEmptyForKnownBranches() {
        // 所有映射分支都返回非空。
        val branches = listOf(
            SocketTimeoutException("timeout"),
            ConnectException("Connection refused"),
            UnknownHostException("unresolved host"),
            ApiException("HTTP 404", 404),
            ApiException("HTTP 503", 503),
            LockoutException(30),
            IllegalStateException("weird"),
        )
        branches.forEach { e ->
            assertTrue("${e.javaClass.simpleName} must map to non-empty text", ErrorText.friendlyText(ctx, e, R.string.err_generic).isNotBlank())
        }
    }

    // ---------- 细节入口 ----------

    @Test
    fun detail_returnsRawMessage() {
        val e = ApiException("HTTP 500", 500)
        assertEquals("HTTP 500", ErrorText.detail(e))
    }

    @Test
    fun detail_blankWhenNoMessage() {
        val e = IllegalStateException()
        assertEquals("", ErrorText.detail(e))
    }

    // ---------- errors.xml 自校验 ----------

    @Test
    fun everyErrorStringHasEnglishTranslation() {
        val main = mainSrcDir() ?: return
        val zh = File(main, "res/values/errors.xml")
        val en = File(main, "res/values-en/errors.xml")
        assertTrue("errors.xml must exist", zh.isFile)
        assertTrue("values-en/errors.xml must exist", en.isFile)
        val zhKeys = stringNames(zh)
        val enKeys = stringNames(en)
        assertTrue("errors.xml must not be empty", zhKeys.isNotEmpty())
        val missing = zhKeys.filter { it !in enKeys }
        assertTrue(
            "these err_ entries lack an English translation: " + missing.joinToString(", "),
            missing.isEmpty(),
        )
    }

    @Test
    fun errorStringsUseErrPrefix() {
        val main = mainSrcDir() ?: return
        val zh = File(main, "res/values/errors.xml")
        if (!zh.isFile) return
        val bad = stringNames(zh).filter { !it.startsWith("err_") }
        assertTrue("err_ entries must use the err_ prefix: " + bad.joinToString(", "), bad.isEmpty())
    }

    // ---------- errtext 包不含中文字面量 ----------

    @Test
    fun errtextPackageHasNoChineseLiterals() {
        val main = mainSrcDir() ?: return
        val pkg = File(main, "java/com/linnaspro/app/ui/errtext")
        assertTrue("errtext package must exist", pkg.isDirectory)
        val files = pkg.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
        assertTrue("errtext package must contain at least one Kotlin file", files.isNotEmpty())
        files.forEach { f ->
            val text = f.readText()
            val cjk = Regex("[\\u4e00-\\u9fff]").findAll(text).count()
            assertEquals("$f must not contain Chinese literals", 0, cjk)
        }
    }

    // ---------- helpers ----------

    private fun mainSrcDir(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            for (candidate in listOf("app/src/main", "android/app/src/main")) {
                val d = File(dir, candidate)
                if (File(d, "java").isDirectory) return d
            }
            dir = dir.parentFile ?: return null
        }
        return null
    }

    private fun stringNames(file: File): Set<String> {
        val regex = Regex("<string name=\"([a-z0-9_]+)\"")
        return regex.findAll(file.readText()).map { it.groupValues[1] }.toSet()
    }
}
