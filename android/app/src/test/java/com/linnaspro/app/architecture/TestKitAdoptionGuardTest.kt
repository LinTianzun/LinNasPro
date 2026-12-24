package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A-P2-11：页面级 Compose 测试必须走 [com.linnaspro.app.ui.testkit.setContentThemed]。
 *
 * 之前很多页面测试各自 `createComposeRule()` + 裸 `setContent { ... }`，于是没套主题时
 * 颜色取到 [com.linnaspro.app.compose.LocalLinNasColors] 的兜底深蓝，断言到的颜色和真机
 * 不一致；涉及协程的页面也各写一遍 `Dispatchers.setMain`，容易漏 resetMain 污染别的用例。
 *
 * 底座（[com.linnaspro.app.ui.testkit.ComposeTestKit]）已提供 `setContentThemed`（真实主题）
 * 与 `MainDispatcherRule`。本护栏锁住：凡是渲染整页/整屏的测试文件，必须用 `setContentThemed`
 * 而非裸 `setContent`，防止回退到无主题渲染。
 *
 * 三道检查：
 * 1. 页面级测试文件必须含 `setContentThemed` 且不含裸 `setContent`；
 * 2. 手动控制主题的快照基线文件仍必须显式包 `LinNasTheme`（不许出现无主题渲染）；
 * 3. 整个 `src/test` 树里，凡是出现裸 `setContent {` 的文件必须在 [JUSTIFIED_BARE_SET_CONTENT]
 *    白名单内——该白名单只有底座定义/自检与「逐主题迭代基线」的截图文件，任何页面级测试
 *    都不在其中，所以新加的页面测试若回退到裸 `setContent` 会立刻被拦下。
 */
class TestKitAdoptionGuardTest {

    /** 渲染整页/整屏的测试文件（含本次 A-P2-11 迁移与已用 `setContentThemed` 的）。 */
    private val pageTestFiles = listOf(
        // 本次 A-P2-11 迁移到 setContentThemed
        "ui/files/FilesUiTest.kt",
        "ui/player/PlayerSheetsUiTest.kt",
        "ui/offline/OfflineCacheScreenTest.kt",
        "ui/search/SearchScreenTest.kt",
        "ui/vault/VaultScreenUiTest.kt",
        "ui/vault/VaultSeriesScreenTest.kt",
        "ui/nav/AppBottomBarTest.kt",
        // 已用 setContentThemed 的页面测试
        "ui/home/HomeScreenRenderTest.kt",
        "ui/collections/CollectionsScreenTest.kt",
        "ui/image/ImageScreenTest.kt",
        "ui/media/MediaScreenRenderTest.kt",
        "ui/inbox/InboxScreenTest.kt",
        "ui/storage/StorageScreenTest.kt",
        "ui/version/VersionScreenTest.kt",
        "ui/trash/TrashScreenTest.kt",
        "ui/transfers/TransferScreenRenderTest.kt",
        "P2FlowsTest.kt",
    )

    /**
     * 手动控制主题（快照基线逐主题迭代 / 预览）的截图文件。它们允许裸 `setContent`，
     * 但必须显式包 `LinNasTheme`，即「自己设主题」的合理例外。
     */
    private val manualThemeFiles = listOf(
        "snapshot/SnapshotTest.kt",
        "snapshot/PlayerThemeSnapshotTest.kt",
        "snapshot/NovelThemeSnapshotTest.kt",
        "snapshot/VaultLookSnapshotTest.kt",
    )

    /**
     * 允许出现裸 `setContent {` 的文件白名单：只有底座定义/自检，以及「逐主题迭代基线」
     * 的手动主题截图文件。任何页面级渲染测试都不在此列。
     */
    private val justifiedBareSetContent = manualThemeFiles + listOf(
        "ui/testkit/ComposeTestKit.kt",     // setContentThemed 的定义本身
        "ui/testkit/ComposeTestKitTest.kt",  // LinNasTestTheme 主题切换的自检
    )

    private fun testRoot(): File {
        val candidates = listOf(
            "src/test/java/com/linnaspro/app",
            "app/src/test/java/com/linnaspro/app",
            "../app/src/test/java/com/linnaspro/app",
        )
        candidates.forEach { p -> File(p).takeIf { it.isDirectory }?.let { return it } }
        error("test source root not found")
    }

    @Test
    fun pageTestsUseSetContentThemedNotBareSetContent() {
        val root = testRoot()
        val offenders = mutableListOf<String>()

        for (rel in pageTestFiles) {
            val f = root.resolve(rel)
            assertTrue("找不到页面级测试文件：${f.absolutePath}", f.isFile)
            val text = f.readText()
            // 去掉 setContentThemed，剩下的裸 setContent { 才是违规
            val bare = text.replace("setContentThemed", "")
            val hasBare = Regex("""setContent\s*\{""").containsMatchIn(bare)
            val hasThemed = text.contains("setContentThemed")
            if (!hasThemed) {
                offenders += "$rel（未用 setContentThemed）"
            }
            if (hasBare) {
                offenders += "$rel（存在裸 setContent，改用 setContentThemed）"
            }
        }
        assertTrue("页面级测试未遵守 ComposeTestKit 底座（setContentThemed）：$offenders", offenders.isEmpty())
    }

    @Test
    fun manualThemeSnapshotFilesStillWrapLinNasTheme() {
        val root = testRoot()
        val offenders = mutableListOf<String>()
        for (rel in manualThemeFiles) {
            val f = root.resolve(rel)
            assertTrue("找不到手动主题快照文件：${f.absolutePath}", f.isFile)
            val text = f.readText()
            // 手动主题文件必须真的调用 LinNasTheme { } 包住内容（不能只 import，也不能是无主题渲染）。
            if (!Regex("""LinNasTheme\s*\{""").containsMatchIn(text)) {
                offenders += "$rel（手动主题文件必须显式调用 LinNasTheme { }，不能是无主题裸 setContent）"
            }
        }
        assertTrue("手动主题快照文件未显式包主题：$offenders", offenders.isEmpty())
    }

    @Test
    fun noBareSetContentOutsideJustifiedFiles() {
        val root = testRoot()
        val offenders = mutableListOf<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            // 跳过自身：本护栏注释/正则里会提到「裸 setContent」，属于扫描器自引用。
            .filter { it.name != "TestKitAdoptionGuardTest.kt" }
            .sortedBy { it.relativeTo(root).toString() }
            .forEach { f ->
                val rel = f.relativeTo(root).toString().replace('\\', '/')
                val text = f.readText()
                val hasBare = Regex("""setContent\s*\{""").containsMatchIn(text.replace("setContentThemed", ""))
                if (hasBare && rel !in justifiedBareSetContent) {
                    offenders += "$rel（裸 setContent 不在白名单内，页面测试必须用 setContentThemed）"
                }
            }
        assertTrue("存在白名单之外的裸 setContent：$offenders", offenders.isEmpty())
    }
}
