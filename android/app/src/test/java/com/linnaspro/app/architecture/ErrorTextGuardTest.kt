package com.linnaspro.app.architecture

import com.linnaspro.app.ui.errtext.ErrorText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P2-1 源码护栏：用户可见的错误文案不得直接拼接原始异常的 `message`
 * （如 `toast(getString(...e.message))`、`state.error = e.message ?: ...`），
 * 必须走 [ErrorText] 的友好文案层；原始异常只进日志。
 *
 * 例外（在 [ALLOWED] 里写明原因）：
 *  - ErrorText.kt 自身（实现内部）；
 *  - MainActivity 的 SSLException 分支：消息由本应用 TlsTrust 用字符串资源生成，明确要给用户看。
 */
class ErrorTextGuardTest {

    private fun appSources(): List<File> =
        File("src/main/java/com/linnaspro/app").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    /** 直接拼进 getString(...) / toast(...) / 状态字段的异常 message。 */
    private val rawUiPatterns = listOf(
        Regex("""getString\([^)\n]*\.message\b"""),
        Regex("""toast\([^\n]*\.message\b"""),
        Regex("""\.(error|message)\s*=\s*[^\n]*\.message\b"""),
        Regex("""Snack\.show\([^\n]*\.message\b"""),
        Regex("""onError\([^\n]*\.message\b"""),
    )

    @Test
    fun noRawExceptionMessageInUserVisibleText() {
        val offenders = mutableListOf<String>()
        appSources().forEach { file ->
            val rel = file.relativeTo(File("src/main/java/com/linnaspro/app")).invariantSeparatorsPath
            if (rel == "ui/errtext/ErrorText.kt") return@forEach
            val lines = file.readLines()
            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) return@forEachIndexed
                // MainActivity 的 SSLException 分支是应用自己生成的资源文案（见类注释）。
                if (rel == "MainActivity.kt" && (trimmed.contains("e.message") && idx in 150..172)) return@forEachIndexed
                if (rawUiPatterns.any { it.containsMatchIn(line) }) {
                    offenders += "$rel:${idx + 1}: ${trimmed.take(140)}"
                }
            }
        }
        assertTrue(
            "以下位置仍把原始异常 message 直接展示给用户，请改用 ErrorText.reason / friendlyText：\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun errorTextProvidesReasonAndLogs() {
        val src = File("src/main/java/com/linnaspro/app/ui/errtext/ErrorText.kt").readText()
        assertTrue("ErrorText 应提供 reason(context, e)", src.contains("fun reason(context: Context, e: Throwable)"))
        assertTrue("ErrorText 应提供 reason(e) 无 Context 重载", src.contains("fun reason(e: Throwable)"))
        assertTrue("reason 应把原始异常写入日志", src.contains("logError(e)"))
    }
}