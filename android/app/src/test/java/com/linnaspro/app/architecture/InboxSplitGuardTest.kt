package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 上传收集箱页拆分守卫:
 *
 * `InboxActivity.kt` 只保留状态机与页面骨架;纯逻辑、卡片模型、列表页与待审核视图分别落在
 * `ui/inbox/InboxLogic.kt` / `InboxModel.kt` / `InboxScreen.kt` / `InboxPendingScreen.kt`。
 * 这里锁两件事:
 * 1. 主文件不得涨回巨型文件(上限 420 行);
 * 2. 拆出去的关键函数必须仍在 `ui/inbox/` 下,防止被复制回主文件或另起一份实现。
 */
class InboxSplitGuardTest {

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

    private fun read(root: File, path: String): String = File(root, path).readText()

    @Test
    fun 主文件不超过420行且拆分文件仍在() {
        val root = srcRoot() ?: return
        val main = read(root, "InboxActivity.kt")
        val lines = main.lines().size
        assertTrue("InboxActivity.kt 已涨到 $lines 行,请把新代码放进 ui/inbox/*.kt", lines <= 420)

        val expected = mapOf(
            "ui/inbox/InboxLogic.kt" to listOf(
                "fun inboxExpiryText(",
                "fun inboxSizeText(",
                "fun inboxParseExts(",
                "fun inboxToggleAllVisible(",
                "fun inboxValidateCreate(",
            ),
            "ui/inbox/InboxModel.kt" to listOf(
                "fun InboxItem.toInboxCard(",
                "class InboxUiState",
            ),
            "ui/inbox/InboxScreen.kt" to listOf(
                "fun InboxScreen(",
                "fun InboxCardView(",
            ),
            "ui/inbox/InboxPendingScreen.kt" to listOf(
                "fun InboxPendingScreen(",
            ),
        )
        expected.forEach { (file, markers) ->
            val text = read(root, file)
            markers.forEach { marker ->
                assertTrue("$file 缺少 $marker(拆分逻辑被复制回主文件或删掉了?)", text.contains(marker))
            }
        }
        // 版式函数不得复制回主文件
        listOf("fun InboxScreen(", "fun InboxPendingScreen(", "fun inboxSizeText(").forEach {
            assertTrue("InboxActivity.kt 不应再直接定义 $it", !main.contains(it))
        }
        // ui/inbox 是纯界面层,不得直接访问网络客户端
        listOf("InboxLogic.kt", "InboxModel.kt", "InboxScreen.kt", "InboxPendingScreen.kt").forEach { name ->
            val text = read(root, "ui/inbox/$name")
            assertTrue("ui/inbox/$name 不得直接调用 client.", !text.contains("client."))
        }
    }
}
