package com.linnaspro.app.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 清晰度与滤镜的入口/展示护栏:
 * - 底栏各有一个独立胶囊,滤镜已应用时高亮;
 * - 更多面板把两者归到「画面」分组,用带当前值的宽卡片展示,不再混在图标格里;
 * - 竖屏详情操作行也各自有独立入口;
 * - 中英文字符串齐全。
 */
class VisualEntryLayoutGuardTest {
    private fun src(rel: String): String =
        File("../app/src/main/java/com/linnaspro/app/$rel").readText()

    @Test
    fun bottomBarHasSeparateFilterChip() {
        val overlay = src("ui/player/PlayerOverlay.kt")
        assertTrue(overlay.contains("onFilter: () -> Unit"))
        assertTrue(overlay.contains("R.string.player_filter_chip_on"))
        assertTrue(overlay.contains("active = filterActive"))
    }

    @Test
    fun moreSheetUsesStateCardsInsteadOfMixingIntoGrid() {
        val sheets = src("ui/player/PlayerSheets.kt")
        val rows = src("ui/player/PlayerSheetRows.kt")
        assertTrue(sheets.contains("player_visual_section"))
        assertTrue(sheets.contains("MoreStateCard("))
        assertTrue(sheets.contains("R.string.player_filter_status_on"))
        assertFalse(sheets.contains("Triple(R.drawable.ic_player_quality"))
        assertFalse(sheets.contains("Triple(R.drawable.ic_player_filter"))
        assertTrue(rows.contains("MoreStateCard("))
    }

    @Test
    fun detailActionsHaveSeparateQualityAndFilter() {
        val pane = src("ui/player/PlayerDetailPane.kt")
        assertTrue(pane.contains("onFilter: () -> Unit"))
        assertTrue(pane.contains("R.drawable.ic_player_filter, stringResource(R.string.player_filter_title)"))
    }

    @Test
    fun stringsExistInBothLocales() {
        val keys = listOf(
            "player_visual_section",
            "player_filter_chip_on",
            "player_filter_status_on",
            "player_filter_status_off",
            "player_quality_current_summary",
        )
        val zh = File("../app/src/main/res/values/strings.xml").readText()
        val en = File("../app/src/main/res/values-en/strings.xml").readText()
        keys.forEach { k ->
            assertTrue("zh missing $k", zh.contains("name=\"$k\""))
            assertTrue("en missing $k", en.contains("name=\"$k\""))
        }
    }

    @Test
    fun vaultVideosAllowedInQualityAndFilterPipelines() {
        val menu = src("player/QualityMenu.kt")
        val filters = src("player/QualityFilters.kt")
        assertTrue(menu.contains("isVaultVpath(vp) && !isVaultAudioKey(vp)"))
        assertTrue(filters.contains("isVaultVpath(vp) && !isVaultAudioKey(vp)"))
    }
}