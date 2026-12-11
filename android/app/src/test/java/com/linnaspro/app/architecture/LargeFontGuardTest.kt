package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.regex.Pattern

/**
 * B6：大字体（系统字号 1.3×、2.0×）下不许把文字硬裁掉。
 *
 * 依据：Android 的字体缩放会把 `sp` 放大，但 `dp` 尺寸不变。凡是「一行标题 + 固定高度」
 * 或「不带 maxLines 的标题」的地方，放大后要么被裁成半截、要么把旁边的图标挤出屏幕。
 * 因此统一规则：
 * - 任何以 `LinNasType.TITLE.sp` 渲染的标题都必须 `maxLines = 1`；
 * - 页头文字按钮（[ui/files/FilesHeader.kt] 的 `HeaderTextButton`）与多选计数必须带
 *   `TextOverflow.Ellipsis`，即先省略文案、不挤压右侧操作区。
 */
class LargeFontGuardTest {

    private val uiRoot = File("src/main/java/com/linnaspro/app/ui")

    private fun kotlinFiles(): List<File> {
        assertTrue("找不到 ui/ 源码目录：${uiRoot.absolutePath}", uiRoot.isDirectory)
        return uiRoot.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
    }

    /** 取出每个 `Text(` 调用（按括号配对）的整段文本。 */
    private fun textBlocks(src: String): List<String> {
        val out = mutableListOf<String>()
        var idx = src.indexOf("Text(")
        while (idx >= 0) {
            var depth = 0
            var j = idx
            while (j < src.length) {
                val ch = src[j]
                if (ch == '(') depth++
                if (ch == ')') {
                    depth--
                    if (depth == 0) break
                }
                j++
            }
            if (j < src.length) out += src.substring(idx, j + 1)
            idx = src.indexOf("Text(", j + 1)
        }
        return out
    }

    @Test
    fun everyTitleTextDeclaresMaxLines() {
        val offenders = mutableListOf<String>()
        for (f in kotlinFiles()) {
            val src = f.readText()
            val blocks = textBlocks(src)
            for (b in blocks) {
                if (!b.contains("LinNasType.TITLE.sp")) continue
                if (!Regex("maxLines\\s*=").containsMatchIn(b)) {
                    offenders += "${f.relativeTo(uiRoot)} :: ${b.replace('\n', ' ').take(120)}"
                }
            }
        }
        assertTrue(
            "大字体下标题会被硬裁：以下 LinNasType.TITLE 文本没有 maxLines —— $offenders",
            offenders.isEmpty(),
        )
    }

    @Test
    fun headerTextButtonEllipsizes() {
        val f = File("src/main/java/com/linnaspro/app/ui/files/FilesHeader.kt")
        assertTrue("找不到 FilesHeader.kt", f.isFile)
        val src = f.readText()
        val start = src.indexOf("private fun HeaderTextButton(")
        assertTrue("找不到 HeaderTextButton", start >= 0)
        val body = src.substring(start, minOf(src.length, start + 1200))
        assertTrue(
            "HeaderTextButton 必须用 TextOverflow.Ellipsis，否则大字体下会被硬裁",
            body.contains("maxLines = 1") && body.contains("TextOverflow.Ellipsis"),
        )
        assertTrue(
            "HeaderTextButton 必须限制最大宽度，否则大字体把右侧图标挤出屏幕",
            body.contains("widthIn(max"),
        )
    }

    @Test
    fun batchBarCountEllipsizes() {
        val f = File("src/main/java/com/linnaspro/app/ui/files/FilesHeader.kt")
        val src = f.readText()
        val start = src.indexOf("fun FilesBatchBar(")
        assertTrue("找不到 FilesBatchBar", start >= 0)
        val end = src.indexOf("@Composable", start + 10)
        val body = if (end > 0) src.substring(start, end) else src.substring(start)
        assertTrue(
            "多选浮条的已选计数必须 maxLines = 1 + Ellipsis",
            body.contains("maxLines = 1") && body.contains("TextOverflow.Ellipsis"),
        )
    }

    @Test
    fun sortMenuIsComposeNotViewPopup() {
        val parts = listOf(
            "FileTabController.kt", "FileTabBatchOps.kt", "FileTabSortView.kt",
            "FileTabDirPicker.kt", "FileTabVaultTransfer.kt",
        ).map { File("src/main/java/com/linnaspro/app/ui/tabs/$it") }
        assertTrue("找不到 FileTabController.kt", parts.all { it.isFile })
        // 只看代码行：注释里提到历史实现是允许的
        val code = parts.flatMap { it.readLines() }.map { it.replace("internal fun FileTabController.", "private fun ").replace("internal fun ", "private fun ").replace("FileTabController.", "") }
            .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") }
            .joinToString("\n")
        assertTrue(
            "排序菜单不许再用 View 层 PopupMenu（B2 已改 Compose ChoiceSheet）",
            !Pattern.compile("PopupMenu\\(").matcher(code).find(),
        )
    }
}
