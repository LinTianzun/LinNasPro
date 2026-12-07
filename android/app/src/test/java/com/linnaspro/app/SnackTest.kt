package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T1 第二批的护栏：应用内轻提示统一走 [Snack]，不再各自 `Toast.makeText(...)`。
 *
 * 允许的例外只有 `Snack.kt` 自身——它在拿不到 Activity（后台服务 / Activity 正在结束）时
 * 退回系统 Toast，保证提示不丢。
 */
class SnackTest {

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
        throw IllegalStateException("main source dir not found")
    }

    private fun ktFiles(): List<File> =
        mainDir().walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun code(text: String): String {
        val sb = StringBuilder()
        var inBlock = false
        for (raw in text.lineSequence()) {
            var line = raw
            if (inBlock) {
                val end = line.indexOf("*/")
                if (end < 0) continue
                line = line.substring(end + 2)
                inBlock = false
            }
            val start = line.indexOf("/*")
            if (start >= 0) {
                val end = line.indexOf("*/", start + 2)
                line = if (end < 0) {
                    inBlock = true
                    line.substring(0, start)
                } else {
                    line.substring(0, start) + line.substring(end + 2)
                }
            }
            sb.append(line.substringBefore("//")).append('\n')
        }
        return sb.toString()
    }

    @Test
    fun 不再直接用Toast() {
        val offenders = ArrayList<String>()
        for (f in ktFiles()) {
            if (f.name == "Snack.kt") continue
            if (code(f.readText()).contains("Toast.makeText")) offenders.add(f.name)
        }
        assertTrue("这些文件还在直接调 Toast.makeText，请改用 Snack.show(...): $offenders", offenders.isEmpty())
    }

    @Test
    fun Snack只在拿不到Activity时退回Toast() {
        val snack = File(mainDir(), "Snack.kt")
        assertTrue("Snack.kt 不存在", snack.isFile)
        val body = code(snack.readText())
        assertEquals("Snack.kt 里 Toast 回退只应有一处", 1, Regex("Toast\\.makeText").findAll(body).count())
        assertTrue(body.contains("object Snack"))
        assertTrue(body.contains("fun attach(app: Application)"))
        assertTrue(body.contains("fun show(message: CharSequence"))
        assertTrue(body.contains("isFinishing") && body.contains("isDestroyed"))
    }

    @Test
    fun 应用启动时注册Snack() {
        val app = File(mainDir(), "LinNasApp.kt").readText()
        assertTrue("LinNasApp 未调用 Snack.attach(this)", app.contains("Snack.attach(this)"))
    }

    @Test
    fun 提示调用点已经迁移() {
        val count = ktFiles().sumOf { f ->
            if (f.name == "Snack.kt") 0 else Regex("Snack\\.show\\(").findAll(code(f.readText())).count()
        }
        assertTrue("Snack.show 调用点过少($count)，迁移可能没做完", count >= 20)
    }
}
