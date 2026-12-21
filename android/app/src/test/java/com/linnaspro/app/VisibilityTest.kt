package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 可见性守卫(B2 / A-01~A-04):用源码断言钉住四个「点了像没反应 / 数字对不上」的事故点,
 * 防止后续重构把已经删掉的隐形状态或错误数据源又接回来。
 *
 * 这些都是廉价但有效的回归网:它们读的是源码文本,不依赖 Robolectric 或设备。
 */
class VisibilityTest {

    /** A-01:文件页不再有隐藏的本地过滤词。 */
    @Test
    fun filesHeaderHasNoHiddenQuery() {
        val header = readMainFile("java/com/linnaspro/app/ui/files/FilesHeader.kt")
        assertFalse(
            "FilesHeaderState must not carry a hidden query (no input, no clear entry)",
            header.contains("var query"),
        )
        val controller = (readMainFile("java/com/linnaspro/app/ui/tabs/FileTabController.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabBatchOps.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabSortView.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabDirPicker.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabVaultTransfer.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabFavorites.kt")).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        assertFalse(
            "filterFiles must not read headerState.query",
            controller.contains("headerState.query"),
        )
        assertFalse(
            "the onSearchChanged local-filter branch should be gone",
            controller.contains("fun onSearchChanged"),
        )
    }

    /** A-01:搜索历史点击后进搜索页,而不是写回隐形状态。 */
    @Test
    fun searchHistoryOpensSearchPage() {
        val controller = (readMainFile("java/com/linnaspro/app/ui/tabs/FileTabController.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabBatchOps.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabSortView.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabDirPicker.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabVaultTransfer.kt") + readMainFile("java/com/linnaspro/app/ui/tabs/FileTabFavorites.kt")).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        assertTrue(
            "search history should prefill SearchActivity via start(ctx, q)",
            controller.contains("SearchActivity.start(ctx, q)"),
        )
    }

    /** A-02:搜索命中文件夹时走 open_vpath 通道回到文件页,而不是只复制路径。 */
    @Test
    fun searchFolderHitNavigatesToFiles() {
        val search = readMainFile("java/com/linnaspro/app/SearchActivity.kt")
        assertTrue("folder hits should carry open_vpath", search.contains("\"open_vpath\""))
        assertFalse("must not copy the path to the clipboard anymore", search.contains("ClipboardManager"))
        assertFalse("must not only toast a hint anymore", search.contains("search_dir_hint"))
    }

    /** A-03:首页「照片」入口必须预置 image 类型。 */
    @Test
    fun photosQuickEntrySetsImageType() {
        val main = readMainFile("java/com/linnaspro/app/MainActivity.kt")
        assertTrue(main.contains("HomeQuick.Photos -> {"))
        assertTrue(main.contains("mediaTab.setType(\"image\")"))
        val media = readMainFile("java/com/linnaspro/app/ui/tabs/MediaTabController.kt")
        assertTrue("media tab should support a preset type", media.contains("fun setType(t: String)"))
    }

    /** A-04:传输页统计卡与下载列表同源(TransferStore),不再读系统 DownloadManager。 */
    @Test
    fun transferStatsShareDownloadSource() {
        val transfer = readMainFile("java/com/linnaspro/app/ui/tabs/TransferTabController.kt")
        assertFalse(
            "stats must not call Downloads.tasks(ctx) anymore",
            transfer.contains("Downloads.tasks(ctx)"),
        )
        assertTrue(
            "stats should use the row count recorded by renderDownloads",
            transfer.contains("val downloads = lastDownloadsCount"),
        )
    }

    private fun readMainFile(relative: String): String {
        val candidates = listOf(
            File("src/main", relative),
            File("app/src/main", relative),
            File("../app/src/main", relative),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("main source not found: " + relative)
        return file.readText()
    }
}
