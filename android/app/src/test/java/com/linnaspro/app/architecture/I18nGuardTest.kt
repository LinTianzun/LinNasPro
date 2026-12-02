package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * i18n 守卫(1.8.83 起):
 *
 * 1. 任何 Kotlin 文件的「中文字符串字面量」不得比 `src/test/resources/i18n-baseline.txt` 里记录的多
 *    (新文件也不许凭空出现)——迁移一个文件后,把基线里那一行调小或删掉即可;
 * 2. `res/values/strings.xml` 的每个词条都必须在 `res/values-en/strings.xml` 里有英文翻译,
 *    避免出现「中文加了、英文忘了」的半成品。
 *
 * 注释里的中文是文档,不计入统计。
 */
class I18nGuardTest {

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

    private fun baseline(main: File): Map<String, Int> {
        val f = File(main, "../test/resources/i18n-baseline.txt").canonicalFile
        if (!f.isFile) return emptyMap()
        return f.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null else line.substring(tab + 1).trim() to line.substring(0, tab).trim().toInt()
            }
            .toMap()
    }

    /**
     * 统计一行 Kotlin 代码里的中文字符串字面量。
     *
     * 跳过 `//` 与 `/* */` 注释;跳过整行是 `Log.*` 调用的调试日志(不给用户看,保持中文便于排查)。
     */
    internal fun countCjkLiterals(text: String): Int {
        var count = 0
        var i = 0
        val n = text.length
        val logLine = DEBUG_LOG.containsMatchIn(text)
        while (i < n) {
            val c = text[i]
            when {
                c == '"' -> {
                    if (logLine) { i = skipString(text, i); continue }
                    var j = i + 1
                    var hasCjk = false
                    while (j < n) {
                        val ch = text[j]
                        if (ch == '\\') {
                            j += 2
                            continue
                        }
                        if (ch == '"') break
                        if (ch in '\u4e00'..'\u9fff') hasCjk = true
                        j++
                    }
                    if (hasCjk) count++
                    i = j + 1
                }
                text.startsWith("//", i) -> {
                    val end = text.indexOf('\n', i)
                    i = if (end < 0) n else end
                }
                text.startsWith("/*", i) -> {
                    val end = text.indexOf("*/", i + 2)
                    i = if (end < 0) n else end + 2
                }
                else -> i++
            }
        }
        return count
    }

    private fun skipString(text: String, start: Int): Int {
        var j = start + 1
        while (j < text.length) {
            when (text[j]) {
                '\\' -> j += 2
                '"' -> return j + 1
                else -> j++
            }
        }
        return text.length
    }

    private companion object {
        /** 调试日志行(不参与「可见文案」统计)。 */
        val DEBUG_LOG = Regex("""\bLog\.[vdwie]\s*\(|android\.util\.Log""")
    }

    @Test
    fun hardcodedChineseDoesNotGrow() {
        val main = mainSrcDir() ?: return
        val base = baseline(main)
        if (base.isEmpty()) return
        val java = File(main, "java")
        val regressions = ArrayList<String>()
        java.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .forEach { file ->
                val rel = file.relativeTo(java).invariantSeparatorsPath
                val count = countCjkLiterals(file.readText())
                val allowed = base[rel] ?: 0
                if (count > allowed) regressions += "$rel:$count 处(基线 $allowed)"
            }
        assertTrue(
            "以下文件新增了硬编码中文,请先抽到 res/values/strings.xml 再提交:\n" +
                regressions.sorted().joinToString("\n"),
            regressions.isEmpty(),
        )
    }

    @Test
    fun everyStringHasEnglishTranslation() {
        val main = mainSrcDir() ?: return
        val zh = File(main, "res/values/strings.xml")
        val en = File(main, "res/values-en/strings.xml")
        if (!zh.isFile || !en.isFile) return
        val zhKeys = stringNames(zh)
        val enKeys = stringNames(en)
        val missing = zhKeys.filter { it !in enKeys }
        assertTrue("这些词条缺英文翻译: " + missing.joinToString(", "), missing.isEmpty())
    }

    private fun stringNames(file: File): Set<String> {
        val regex = Regex("<string name=\"([a-z0-9_]+)\"")
        return regex.findAll(file.readText()).map { it.groupValues[1] }.toSet()
    }

    @Test
    fun baselineCountsAreNotStale() {
        // 迁移后忘记调小基线不会造成误报(只校验「不得变多」),但这里守住基线文件本身的格式可解析。
        val main = mainSrcDir() ?: return
        val base = baseline(main)
        if (base.isEmpty()) return
        assertTrue("基线里出现了非正数条目", base.values.all { it > 0 })
    }
}
