package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 硬编码颜色守卫(T1 第十三批起):
 *
 * 界面颜色只有一个来源——`design/tokens.json` → `scripts/gen-tokens.mjs` → `res/values/colors.xml`
 * 与 Compose 的 `LinNasColors` / `LinNasAccents`。在源码里直接写 `Color(0xFF......)` 会让主题换色、
 * 深浅色适配和 Web 端同源全部失效,所以这里做棘轮:
 *
 * 1. 每个 Kotlin 文件的硬编码颜色数不得超过 `src/test/resources/color-baseline.txt` 里记录的值;
 * 2. 未登记的文件上限为 0(新代码一律走 token);
 * 3. 基线只在把某个文件的硬编码色迁移到 token 之后下调,绝不为了过测试上调。
 *
 * 注释里出现的 `Color(0xFF...)` 带省略号,不会被下面的八位十六进制正则命中。
 */
class ColorTokenGuardTest {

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
        val f = File(main, "../test/resources/color-baseline.txt").canonicalFile
        if (!f.isFile) return emptyMap()
        return f.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null else line.substring(tab + 1).trim() to line.substring(0, tab).trim().toInt()
            }
            .toMap()
    }

    // A-P2-8: 除 Color(0x...) 外,也把 Color.White / Color.Black / Brush.White / Brush.Black
    // 这类「看起来不算颜色、其实也是硬编码」的写法纳入守卫(.copy(alpha = ...) 的前缀照抓)。
    private val hexColor = Regex(
        """(?<![A-Za-z])Color\(0x[0-9A-Fa-f]{8}\)|(?<![A-Za-z])(?:Color|Brush)\.(?:White|Black)\b""",
    )

    @Test
    fun 硬编码颜色只减不增() {
        val main = mainSrcDir() ?: return
        val allowed = baseline(main)
        val root = File(main, "java")
        val offenders = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val rel = file.relativeTo(root).invariantSeparatorsPath
            val count = hexColor.findAll(file.readText()).count()
            val limit = allowed[rel] ?: 0
            if (count > limit) offenders += "$rel 现有 $count 处,上限 $limit 处"
        }
        assertTrue(
            "以下文件新写死了颜色,请改用 LocalLinNasColors / LinNasAccents 或 tokens.json 的 androidComponentColors:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    /** 强调色与遮罩必须真的来自 tokens.json,而不是只存在于某个 Kotlin 常量里。 */
    @Test
    fun 固定强调色来自tokens生成的颜色资源() {
        val main = mainSrcDir() ?: return
        val colors = File(main, "res/values/colors.xml")
        assertTrue("res/values/colors.xml 不存在", colors.isFile)
        val text = colors.readText()
        listOf("accent_blue", "accent_green", "accent_amber", "accent_lilac", "accent_teal", "scrim", "scrim_strong")
            .forEach { name ->
                assertTrue("colors.xml 缺少 $name —— 请先跑 node scripts/gen-tokens.mjs", text.contains("name=\"$name\""))
            }
        val accents = File(main, "java/com/linnaspro/app/compose/LinNasAccents.kt")
        assertTrue("LinNasAccents.kt 不存在", accents.isFile)
        assertTrue("LinNasAccents 必须从 R.color 取值", accents.readText().contains("colorResource(R.color.accent_blue)"))
    }
}
