package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B3：进程被杀 / 旋转后不该丢的界面状态必须走 `rememberSaveable`。
 *
 * 本仓库 2.4.39 时全仓只有 3 处 `rememberSaveable`，搜索框、目录选择面板的路径等
 * 一旋转就清空。这条护栏是棘轮：只允许增加，不允许退回 `remember`。
 */
class RememberSaveableGuardTest {

    private val uiDir = File("src/main/java/com/linnaspro/app/ui")

    private fun ktFiles(dir: File): List<File> =
        dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun atLeastBaselineCount() {
        assertTrue("ui 目录不存在：${uiDir.absolutePath}", uiDir.isDirectory)
        val hits = ktFiles(uiDir).sumOf { f ->
            Regex("rememberSaveable\\s*[({]").findAll(f.readText()).count()
        }
        assertTrue(
            "ui/ 下 rememberSaveable 只统计到 $hits 处，低于基线 $BASELINE。" +
                "新增可保存状态请用 rememberSaveable；不要把已有调用改回 remember。",
            hits >= BASELINE,
        )
    }

    @Test
    fun searchFieldsAreSaveable() {
        // 播放器轨道/字幕搜索框：旋转后不该把用户输的字清空。
        val sheets = File(uiDir, "player/PlayerSheets.kt")
        assertTrue("找不到 PlayerSheets.kt", sheets.exists())
        val text = sheets.readText()
        val plainQueries = Regex("var query by remember \\{ mutableStateOf\\(\"\"\\) \\}").findAll(text).count()
        assertTrue(
            "PlayerSheets.kt 里仍有 $plainQueries 处 `var query by remember { mutableStateOf(\"\") }`，应改为 rememberSaveable",
            plainQueries == 0,
        )
    }

    private companion object {
        /** 2.4.39 实测 7 处调用（import 行不计）。只允许往上加。 */
        const val BASELINE = 7
    }
}
