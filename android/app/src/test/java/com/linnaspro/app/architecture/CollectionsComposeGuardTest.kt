package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C1:合集页必须保持 Compose 版式。
 *
 * 这条护栏挡两件事：
 * 1. 有人把手搭 View / RecyclerView 的旧实现抄回来（页面会重新失去大字号与主题适配）；
 * 2. 页面重新膨胀成一个巨型文件（拆出去的部分要能独立演进）。
 */
class CollectionsComposeGuardTest {

    private val root: File = File("src/main/java/com/linnaspro/app")

    private fun read(rel: String): String = File(root, rel).readText()

    @Test
    fun activityStaysComposeOnly() {
        val src = read("CollectionsActivity.kt")
        assertFalse("CollectionsActivity 不得再用 RecyclerView", src.contains("RecyclerView"))
        assertFalse("列表/详情网格应留在 CollectionsScreen.kt", src.contains("buildListGrid"))
        assertTrue(src.contains("CollectionsListScreen("))
        assertTrue(src.contains("CollectionDetailScreen("))
    }

    @Test
    fun activityStaysUnderLineBudget() {
        val lines = File(root, "CollectionsActivity.kt").readLines().size
        assertTrue("CollectionsActivity.kt 现为 $lines 行，超过 520 行上限", lines <= 520)
    }

    @Test
    fun manageLogicLivesInSeparateFile() {
        // 行数预算逼着管理逻辑拆出去:这些实现只能在 CollectionsManage.kt(扩展函数),
        // 不得再被抄回 CollectionsActivity.kt。
        val manage = File(root, "CollectionsManage.kt").readText()
        for (fn in listOf("showManageMenu", "doUpdateCover", "addContent", "showManageEntries", "doRemoveEntry")) {
            assertTrue("CollectionsManage.kt 缺少 $fn", manage.contains("fun CollectionsActivity.$fn"))
        }
        val activity = read("CollectionsActivity.kt")
        assertFalse("管理逻辑不得再写回 CollectionsActivity.kt", activity.contains("fun CollectionsActivity.") || activity.contains("private fun doRemoveEntry"))
    }

    @Test
    fun screenKeepsThemeAndEmptyState() {
        val src = read("ui/collections/CollectionsScreen.kt")
        assertTrue("必须走主题色，不得写死颜色", src.contains("LocalLinNasColors"))
        assertTrue("空态必须复用 EmptyStateView", src.contains("EmptyStateView("))
        assertTrue("缩略图必须走 loadThumb（按控件尺寸解码）", src.contains("loadThumb("))
        assertFalse("不得写死 ARGB 颜色", Regex("Color\\(0x").containsMatchIn(src))
    }
}
