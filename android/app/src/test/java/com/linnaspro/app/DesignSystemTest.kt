package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T1 设计系统一致性的守护测试。
 *
 * 这套断言只做源码结构校验（不跑 UI）：
 * 1. 字号只能取 [com.linnaspro.app.compose.LinNasType] 的 8 级阶梯，不许再写 `11.5.sp` 这类半档；
 * 2. LazyColumn 的 `items(...)` 必须带稳定 key（否则增删条目会整段重组、状态错位）；
 * 3. 设计令牌必须被真实使用，而不是躺在文件里当装饰；
 * 4. 首页 hero 渐变不许写死底色（否则浅色主题下会压一条黑边）。
 */
class DesignSystemTest {

    private fun mainDir(): File {
        val candidates = listOf("src/main/java/com/linnaspro/app", "app/src/main/java/com/linnaspro/app", "../app/src/main/java/com/linnaspro/app")
        for (c in candidates) {
            val f = File(c)
            if (f.isDirectory) return f
        }
        throw IllegalStateException("main source dir not found")
    }

    private fun ktFiles(): List<File> =
        mainDir().walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    /** 去掉行注释与 KDoc/块注释，避免注释里的示例代码被当成违规。 */
    private fun codeLines(text: String): List<String> {
        var inBlock = false
        val out = ArrayList<String>()
        for (raw in text.lineSequence()) {
            var line = raw
            if (inBlock) {
                val end = line.indexOf("*/")
                if (end < 0) continue
                line = line.substring(end + 2)
                inBlock = false
            }
            while (true) {
                val start = line.indexOf("/*")
                if (start < 0) break
                val end = line.indexOf("*/", start + 2)
                if (end < 0) {
                    line = line.substring(0, start)
                    inBlock = true
                    break
                }
                line = line.substring(0, start) + line.substring(end + 2)
            }
            val noLineComment = line.substringBefore("//")
            if (noLineComment.isNotBlank()) out.add(noLineComment)
        }
        return out
    }

    @Test
    fun 字号只取LinNasType阶梯() {
        val halfStep = Regex("""\b\d+\.5\.sp""")
        val bad = ArrayList<String>()
        for (f in ktFiles()) {
            for (line in codeLines(f.readText())) {
                if (halfStep.containsMatchIn(line)) bad.add("${f.name}: ${line.trim()}")
            }
        }
        assertTrue("还有半档字号，请改用 LinNasType: $bad", bad.isEmpty())
    }

    @Test
    fun 列表项都带稳定key() {
        val checks = mapOf(
            "ui/sheet/ActionSheet.kt" to "items(state.items, key = { it.label })",
            "ui/player/PlayerLandSheets.kt" to "items(shown.size, key = { pos -> shown[pos] })",
            "ui/backup/BackupActivity.kt" to "items(names.size, key = { i ->",
        )
        for ((rel, needle) in checks) {
            val f = File(mainDir(), rel)
            assertTrue("$rel 不存在", f.isFile)
            assertTrue("$rel 的 items(...) 缺 key", f.readText().contains(needle))
        }
        // PlayerSheets 里两处选集列表 + 一处排序列表都要带 key
        for (rel in listOf("ui/player/PlayerSheets.kt", "ui/player/PlayerSheetRows.kt", "ui/player/PlayerLandSheets.kt")) {
            val player = File(mainDir(), rel).readText()
            assertTrue("$rel 里仍有不带 key 的 items", Regex("""items\(\w+(\.\w+)?\)\s*\{""").findAll(player).count() == 0)
        }
    }

    @Test
    fun 设计令牌被真实使用() {
        val all = ktFiles().joinToString("\n") { it.readText() }
        val type = Regex("""LinNasType\.""").findAll(all).count()
        val space = Regex("""LinNasSpace\.""").findAll(all).count()
        val radius = Regex("""LinNasRadius\.""").findAll(all).count()
        assertTrue("LinNasType 使用次数过少($type)", type >= 10)
        assertTrue("LinNasSpace 使用次数过少($space)", space >= 5)
        assertTrue("LinNasRadius 使用次数过少($radius)", radius >= 6)
    }

    @Test
    fun 弹层面板走间距与圆角令牌() {
        val action = File(mainDir(), "ui/sheet/ActionSheet.kt").readText()
        val dialogs = File(mainDir(), "ui/sheet/SheetDialogs.kt").readText()
        assertTrue(action.contains("LinNasSpace.rowInner"))
        assertTrue(action.contains("RoundedCornerShape(LinNasRadius.ROW.dp)"))
        assertTrue(dialogs.contains("LinNasSpace.sheetHorizontal"))
        assertTrue(dialogs.contains("LinNasSpace.rowInner"))
        assertTrue(dialogs.contains("RoundedCornerShape(LinNasRadius.ROW.dp)"))
    }

    @Test
    fun 首页hero暗角走令牌而不是裸颜色() {
        val home = File(mainDir(), "ui/home/HomeScreenCards.kt").readText()
        assertTrue("HomeScreen 应改用 LinNasScrim.hero", home.contains("lerp(lin.primary, LinNasScrim.hero"))
        assertFalse("HomeScreen 里不应再出现裸的 0xFF 颜色常量", Regex("""Color\(0x[0-9A-Fa-f]{8}\)""").containsMatchIn(home))
        // 该令牌必须明确标注「非主题化」,免得后来人顺手把它改成跟随主题
        val design = File(mainDir(), "compose/LinNasDesign.kt").readText()
        assertTrue(design.contains("object LinNasScrim"))
        assertTrue(design.contains("非主题化"))
    }
}
