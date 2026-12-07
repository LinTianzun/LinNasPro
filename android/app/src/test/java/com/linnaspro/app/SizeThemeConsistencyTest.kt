package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B9 的三条护栏:
 * - 样式 05:所有 Activity 都要走统一主题入口(`BaseThemedActivity`),新页面不可能漏;
 * - A-16:扩展名分类只有 `FileKinds` 一份来源;
 * - A-17:体积文案只有 `FileFormat` 一份实现(含 MB 口径的 `sizeMB`)。
 */
class SizeThemeConsistencyTest {

    private fun mainDir(): File {
        for (c in listOf("src/main", "app/src/main", "../app/src/main")) {
            val d = File(c)
            if (File(d, "java/com/linnaspro/app").isDirectory) return d
        }
        throw IllegalStateException("main source set not found")
    }

    private fun read(rel: String): String = File(mainDir(), rel).readText()

    @Test
    fun sizeMB走同一套进位() {
        assertEquals("0 B", FileFormat.sizeMB(0))
        assertEquals("512.0 MB", FileFormat.sizeMB(512L))
        assertEquals("1.0 GB", FileFormat.sizeMB(1024L))
        // 这里正是原来的 bug:FileTabController.fmtGB 把 1.5GB 显示成 0.0 TB
        assertEquals("1.5 GB", FileFormat.sizeMB(1536L))
        assertEquals("1.0 TB", FileFormat.sizeMB(1024L * 1024L))
        assertEquals("2.0 GB", FileFormat.sizeMB(2048.0))
    }

    @Test
    fun 所有体积入口给出同一字符串() {
        val samples = listOf(0L, 512L, 1024L, 1536L, 5L * 1024 * 1024, 3L * 1024 * 1024 * 1024)
        for (b in samples) {
            val expected = FileFormat.size(b)
            assertEquals(expected, TransferFormat.size(b))
            assertEquals(expected, com.linnaspro.app.share.ShareIntake.humanSize(b))
        }
    }

    @Test
    fun 不再有本地体积格式化实现() {
        val bad = listOf("%.2f GB", "%.0f GB", "%.1f TB", "%.0f MB", "%.2f TB")
        val offenders = ArrayList<String>()
        mainDir().walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            // 注释里提到旧格式不算违规,先剥掉块注释与行注释再扫
            val text = f.readText()
                .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
                .replace(Regex("(?m)^\\s*//.*$"), "")
            bad.forEach { if (text.contains(it)) offenders.add("${f.name}: $it") }
        }
        assertEquals("体积格式化必须统一走 FileFormat: $offenders", emptyList<String>(), offenders)
    }

    @Test
    fun 扩展名分类只有一份来源() {
        val filters = read("java/com/linnaspro/app/FileFilters.kt")
        assertTrue("FileFilters 不应再自带扩展名集合", !filters.contains("val VIDEO = setOf"))
        assertTrue("FileFilters 必须引用 FileKinds", filters.contains("FileKinds.VIDEO"))
        val trash = read("java/com/linnaspro/app/ui/trash/TrashScreen.kt")
        assertTrue("回收站不应再自带 imageExts", !trash.contains("private val imageExts"))
        assertTrue("回收站必须引用 FileKinds", trash.contains("FileKinds.IMAGE"))
        val kinds = read("java/com/linnaspro/app/FileRows.kt")
        assertTrue("FileKinds.IMAGE 要认得 tif/tiff", kinds.contains("\"tif\", \"tiff\""))
    }

    @Test
    fun 每个Activity都有主题入口() {
        val scaffold = read("java/com/linnaspro/app/ScreenScaffold.kt")
        assertTrue("ScreenScaffold 必须继承 BaseThemedActivity", scaffold.contains("ScreenScaffold : BaseThemedActivity()"))
        val manifest = read("AndroidManifest.xml")
        val names = Regex("<activity[^>]*android:name=\"\\.([A-Za-z0-9_]+)\"")
            .findAll(manifest).map { it.groupValues[1] }.toList()
        assertTrue("manifest 里应能找到 activity", names.size > 10)
        val missing = ArrayList<String>()
        for (n in names) {
            val f = File(mainDir(), "java/com/linnaspro/app/$n.kt")
            if (!f.isFile) { missing.add("$n(源文件缺失)"); continue }
            val text = f.readText()
            val ok = text.contains("setTheme(ThemeStore.styleRes") ||
                text.contains("Theme_LinNasPro_Player") ||
                Regex("class\\s+$n\\s*:\\s*(ScreenScaffold|BaseThemedActivity)\\b").containsMatchIn(text)
            if (!ok) missing.add(n)
        }
        assertEquals("这些 Activity 没有主题入口: $missing", emptyList<String>(), missing)
    }
}
