package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 触控目标护栏（2026-12-18 新增）：
 *
 * `docs/ANDROID_UI_DESIGN.md:110` 要求可点元素触控区 ≥48dp（图标按钮 48dp、行高 56dp）。
 * 这里做**棘轮**：扫描 `app/src/main/java/com/linnaspro/app/` 下所有 `.kt` 源码，统计
 * 「可点元素的显式尺寸 < 48dp」的违规数，每个文件的违规数不得超过
 * `src/test/resources/touch-target-baseline.txt` 里记录的基线，且只减不增。
 *
 * 判定规则（尽量只抓「可点元素自身的显式尺寸」，不误伤装饰性子元素）：
 * 1. **调用即可点的 composable**：`IconButton` / `Button` / `TextButton` / `OutlinedButton` /
 *    `FilledButton` / `FloatingActionButton` / `IconToggleButton`，取其 `modifier = ...`
 *    参数链上的显式 `size/height/width/heightIn(min)/widthIn(min)` 且 <48dp 计为违规；
 * 2. **修饰符链即可点**：`Modifier` 链含 `.clickable` / `.combinedClickable` / `.toggleable` /
 *    `.selectable` 时，链上「出现在该可点标记之前」的显式 <48dp 尺寸计为违规。
 *
 * 豁免：装饰性 `Box` 背景 / 图标砖（如 `.size(34.dp)` 的图标容器）自身不带可点标记，
 * 也不作为可点 composable 的 modifier，不会被计数；确需保留的少量已知例外走显式白名单
 * （[WHITELIST]）注释原因。
 */
class TouchTargetGuardTest {

    private fun appSources(): List<File> =
        File("src/main/java/com/linnaspro/app").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    private fun baselineFile(): File {
        // 相对 Gradle 工作目录（android/app）：src/test/resources/touch-target-baseline.txt
        return File("src/test/resources/touch-target-baseline.txt").canonicalFile
    }

    private fun baseline(): Map<String, Int> {
        val f = baselineFile()
        if (!f.isFile) return emptyMap()
        return f.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null else line.substring(tab + 1).trim() to line.substring(0, tab).trim().toInt()
            }
            .toMap()
    }

    /** 找与 `open` 处 `{` 配对的 `}` 下标；不配对返回 -1。 */
    private fun matchingBrace(src: String, open: Int): Int {
        var depth = 0
        var j = open
        while (j < src.length) {
            when (src[j]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return j
                }
                '"' -> {
                    j++
                    while (j < src.length && src[j] != '"') {
                        if (src[j] == '\\') j++
                        j++
                    }
                }
            }
            j++
        }
        return -1
    }

    /** 找与 `open` 处 `(` 配对的 `)` 下标；不配对返回 -1。 */
    private fun matchingParen(src: String, open: Int): Int {
        var depth = 0
        var j = open
        while (j < src.length) {
            when (src[j]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return j
                }
                '"' -> {
                    j++
                    while (j < src.length && src[j] != '"') {
                        if (src[j] == '\\') j++
                        j++
                    }
                }
            }
            j++
        }
        return -1
    }

    /** 取一段源码里所有「修饰符链」的文本。链 = 自 `Modifier` 起、连续 `.method(...)` 或 `.method { ... }` 到链尾。 */
    private fun modifierChains(src: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < src.length) {
            val m = src.indexOf("Modifier", i)
            if (m < 0) break
            val before = if (m == 0) ' ' else src[m - 1]
            if (before.isLetterOrDigit() || before == '_') {
                i = m + 1
                continue
            }
            var j = m + "Modifier".length
            val sb = StringBuilder("Modifier")
            var consumed = false
            while (j < src.length) {
                if (src[j] != '.') break
                var k = j + 1
                val nameStart = k
                while (k < src.length && (src[k].isLetterOrDigit() || src[k] == '_')) k++
                if (k == nameStart) break
                while (k < src.length && src[k].isWhitespace()) k++
                if (k >= src.length) break
                if (src[k] == '(') {
                    val close = matchingParen(src, k)
                    if (close < 0) break
                    sb.append(src.substring(j, close + 1))
                    j = close + 1
                    consumed = true
                } else if (src[k] == '{') {
                    val close = matchingBrace(src, k)
                    if (close < 0) break
                    sb.append(src.substring(j, close + 1))
                    j = close + 1
                    consumed = true
                } else {
                    break
                }
            }
            if (consumed) out += sb.toString()
            i = if (consumed) j else m + 1
        }
        return out
    }

    /** 可点修饰符标记（`(` 或尾随 `{`）。 */
    private val clickableModifier = Regex("""\.(clickable|combinedClickable|toggleable|selectable)\s*[({]""")

    /** 调用即可点的 composable。 */
    private val clickableCall = Regex(
        """\b(IconButton|Button|TextButton|OutlinedButton|FilledButton|FloatingActionButton|IconToggleButton)\s*\(""",
    )

    /** 显式尺寸 < 48dp：size/height/width + heightIn/widthIn(min=...)。 */
    private val smallSize = Regex(
        """\.(size|height|width)\((4[0-7]|[1-3]?[0-9])\s*\.dp\b|\.(heightIn|widthIn)\(\s*min\s*=\s*(4[0-7]|[1-3]?[0-9])\s*\.dp\b""",
    )

    /** 统计一个文件的可点元素显式 <48dp 违规数。 */
    internal fun countViolations(text: String): Int {
        var count = 0

        // 1. 调用即可点的 composable：取 modifier 参数链，若无 clickable 修饰符则整链尺寸算违规。
        for (m in clickableCall.findAll(text)) {
            val open = m.range.first + m.value.length - 1 // '(' 下标
            val close = matchingParen(text, open)
            if (close < 0) continue
            val args = text.substring(open + 1, close)
            val mi = args.indexOf("modifier")
            if (mi < 0) continue
            val eq = args.indexOf('=', mi)
            if (eq < 0) continue
            val chainText = args.substring(eq + 1).trim()
            if (chainText.isEmpty()) continue
            // 该链若自身含 clickable 修饰符，交给规则 2 统计，避免重复
            if (clickableModifier.containsMatchIn(chainText)) continue
            count += smallSize.findAll(chainText).count()
        }

        // 2. 修饰符链即可点：可点标记之前的显式 <48dp 尺寸。
        for (chain in modifierChains(text)) {
            val cm = clickableModifier.find(chain) ?: continue
            var n = 0
            for (s in smallSize.findAll(chain)) {
                if (s.range.first < cm.range.first) n++
            }
            count += n
        }

        return count
    }

    @Test
    fun 可点元素显式尺寸只减不增() {
        val root = File("src/main/java/com/linnaspro/app")
        assertTrue("找不到 app 源码目录：${root.absolutePath}", root.isDirectory)
        val base = baseline()
        val offenders = mutableListOf<String>()
        appSources().forEach { file ->
            val rel = file.relativeTo(root).invariantSeparatorsPath
            if (rel in WHITELIST) return@forEach // 显式白名单豁免（原因见 WHITELIST 注释）
            val count = countViolations(file.readText())
            val allowed = base[rel] ?: 0
            if (count > allowed) offenders += "$rel 现有 $count 处，基线 $allowed 处"
        }
        assertTrue(
            "以下文件的可点元素显式尺寸 <48dp 数量增多了（触控目标应 ≥48dp，只减不增）：\n" +
                offenders.sorted().joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun 基线文件存在且格式可解析() {
        val f = baselineFile()
        if (!f.isFile) return // 首次生成前不误报
        val base = baseline()
        assertTrue("基线里出现了负数条目", base.values.all { it >= 0 })
    }

    /**
     * 反向确认：验证扫描逻辑本身有效。
     * - 48dp 口径下，样本应恰好命中 2 处：`Modifier.size(40.dp).clickable{}` 的 40dp，
     *   以及 `IconButton(modifier = Modifier.size(36.dp))` 的 36dp；
     * - `Text(modifier = Modifier.size(30.dp))` 无可点标记，不算违规；
     * - 若把显式尺寸改为 60dp（≥48），违规数应降为 0 —— 证明阈值方向正确。
     */
    @Test
    fun 反向确认扫描逻辑有效() {
        val small = """
            @Composable
            fun Demo() {
                Box(modifier = Modifier.size(40.dp).clickable { })
                IconButton(onClick = {}, modifier = Modifier.size(36.dp)) { }
                Text(modifier = Modifier.size(30.dp))
            }
        """.trimIndent()
        assertTrue("48dp 口径应命中 2 处，实际 ${countViolations(small)}", countViolations(small) == 2)

        val large = """
            @Composable
            fun Demo() {
                Box(modifier = Modifier.size(60.dp).clickable { })
                IconButton(onClick = {}, modifier = Modifier.size(52.dp)) { }
                Text(modifier = Modifier.size(30.dp))
            }
        """.trimIndent()
        assertTrue("≥48dp 尺寸不应违规，实际 ${countViolations(large)}", countViolations(large) == 0)
    }

    /**
     * 显式白名单：确需保留的已知 <48dp 可点尺寸，键为文件相对路径（`ui/...`）。
     * 目前为空：批次 2 收敛后，可点元素显式尺寸已全部 ≥48dp 或走 padding 撑高。
     * 新增例外必须先在此登记并写明原因，否则护栏会拦下。
     */
    private val WHITELIST: Set<String> = emptySet()
}
