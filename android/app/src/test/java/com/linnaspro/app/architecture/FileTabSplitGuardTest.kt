package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件页控制器拆分护栏（2.4.50）：
 * 原来 `ui/tabs/FileTabController.kt` 一个文件 1737 行，字体缩放与图标绘制让编译和定位都很累。
 * 拆成主文件 + 四个同包扩展文件后，这个测试盯三件事：
 *  1. 主文件不得再胀回去（上限 1050 行）；
 *  2. 拆出去的关键函数必须还在对应文件里（防止被复制回主文件或另起一份实现）；
 *  3. 主文件里不得再出现这些函数的定义（只允许调用）。
 */
class FileTabSplitGuardTest {

    private val dir = File("src/main/java/com/linnaspro/app/ui/tabs")

    private fun read(name: String): String {
        val f = File(dir, name)
        assertTrue("找不到 $name", f.isFile)
        return f.readText()
    }

    private fun mainLines(): Int = read("FileTabController.kt").lines().count { it.isNotBlank() }

    @Test
    fun 主文件不得超过上限() {
        val n = mainLines()
        assertTrue("FileTabController.kt 又长到 $n 行了（上限 820），请按职责继续拆分", n <= 820)
    }

    @Test
    fun 拆出去的函数必须仍在对应文件() {
        val expect = mapOf(
            "FileTabBatchOps.kt" to listOf(
                "fun FileTabController.mkdirDialog(",
                "fun FileTabController.enqueueUpload(",
                "fun FileTabController.showBatchActions(",
                "fun FileTabController.batchMediaHide(",
                "fun FileTabController.querySize(",
                "fun FileTabController.shareToSpace(",
            ),
            "FileTabSortView.kt" to listOf(
                "fun FileTabController.showSortPopup(",
                "fun FileTabController.updateDiskInfo(",
                "fun FileTabController.showUploadChooser(",
                "fun FileTabController.clearFilters(",
            ),
            "FileTabDirPicker.kt" to listOf(
                "fun FileTabController.showDirPicker(",
                "fun FileTabController.openPickerPath(",
                "fun FileTabController.applyAndSubmit(",
                "fun FileTabController.prefetchResumeLabels(",
            ),
            "FileTabVaultTransfer.kt" to listOf(
                "fun FileTabController.moveToVault(",
                "fun FileTabController.confirmBatchVault(",
                "fun FileTabController.withVaultToken(",
                "fun FileTabController.importToVault(",
            ),
            "FileTabFormat.kt" to listOf(
                "fun fmtClock(",
                "fun fmtRecentTime(",
            ),
            "FileTabFavorites.kt" to listOf(
                "fun FileTabController.showFavoritesAndRecents(",
                "fun FileTabController.showContentSearch(",
                "internal fun FileTabController.runContentSearch(",
                "fun FileTabController.showSearchHistory(",
            ),
        )
        for ((file, keys) in expect) {
            val src = read(file)
            for (k in keys) assertTrue("$file 缺少 $k", src.contains(k))
        }
    }

    @Test
    fun 主文件不得重复定义已拆出的函数() {
        val main = read("FileTabController.kt")
        val moved = listOf(
            "fun FileTabController.mkdirDialog(",
            "fun FileTabController.enqueueUpload(",
            "fun FileTabController.showSortPopup(",
            "fun FileTabController.showDirPicker(",
            "fun FileTabController.moveToVault(",
            "fun FileTabController.showFavoritesAndRecents(",
            "fun FileTabController.showContentSearch(",
            "fun FileTabController.showSearchHistory(",
        )
        // 主文件里只应有调用（xxx(），不应再出现扩展定义
        val offenders = moved.filter { main.contains(it) }
        assertTrue("主文件又定义了已拆出的函数: $offenders", offenders.isEmpty())

        // 纯格式化域拆到 FileTabFormat.kt:主文件不得再定义 fmtClock / fmtRecentTime
        val formatMoved = listOf(
            "fun fmtClock(",
            "fun fmtRecentTime(",
        )
        val formatOffenders = formatMoved.filter { main.contains(it) }
        assertTrue("主文件又定义了纯格式化函数: $formatOffenders", formatOffenders.isEmpty())
    }
}
