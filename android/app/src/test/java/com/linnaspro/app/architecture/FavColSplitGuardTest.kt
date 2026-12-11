package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 收藏/合集页拆分守卫(2.4.49 起):
 *
 * `FavColActivity.kt` 只保留状态与页面骨架,行/卡片、整理动作、添加内容面板、打开与合集导航
 * 分别落在 `FavColCards.kt` / `FavColDialogs.kt` / `FavColAddPanel.kt` / `FavColActions.kt`。
 * 这里锁两件事:
 * 1. 主文件不得再涨回去(否则又会变成 2000 行的巨型文件);
 * 2. 拆出去的关键扩展函数必须在,防止有人把逻辑复制回主文件或另起一份实现。
 */
class FavColSplitGuardTest {

    private fun srcRoot(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            for (candidate in listOf("app/src/main/java/com/linnaspro/app", "src/main/java/com/linnaspro/app")) {
                val d = File(dir, candidate)
                if (d.isDirectory) return d
            }
            dir = dir.parentFile ?: return null
        }
        return null
    }

    private fun read(root: File, name: String): String = File(root, name).readText()

    @Test
    fun 主文件不超过950行且拆分文件仍在() {
        val root = srcRoot() ?: return
        val main = read(root, "FavColActivity.kt")
        val lines = main.lines().size
        assertTrue("FavColActivity.kt 已涨到 $lines 行,请把新代码放进 ui/favcol 或 FavCol*.kt", lines <= 950)

        val expected = mapOf(
            "FavColCards.kt" to listOf("fun FavColActivity.CollectionRow(", "fun FavColActivity.FavoriteRow(", "fun FavColActivity.GridTile("),
            "FavColDialogs.kt" to listOf("fun FavColActivity.promptRename(", "fun FavColActivity.moveToFolderDialog(", "fun FavColActivity.favoriteActions("),
            "FavColAddPanel.kt" to listOf("fun FavColActivity.AddContentPanel(", "fun FavColActivity.confirmAdd("),
            "FavColActions.kt" to listOf("fun FavColActivity.openEntry(", "fun FavColActivity.playCollection(", "fun FavColActivity.openCollection("),
        )
        expected.forEach { (file, markers) ->
            val text = read(root, file)
            markers.forEach { marker ->
                assertTrue("$file 缺少 $marker(拆分逻辑被复制回主文件或删掉了?)", text.contains(marker))
            }
        }
        // 逻辑不得复制回主文件
        listOf("fun FavColActivity.CollectionRow(", "fun FavColActivity.AddContentPanel(").forEach {
            assertTrue("FavColActivity.kt 不应再直接定义 $it", !main.contains(it))
        }
    }
}
