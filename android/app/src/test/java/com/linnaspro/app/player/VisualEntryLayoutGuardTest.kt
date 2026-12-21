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
    fun qualityMenuExcludesFilterOnlyProfiles() {
        val clarity = PublicProfile(
            id = "720p", kind = "clarity", label = "720P",
            clarity = ClaritySpec(mode = "transcode", maxWidth = 1280, maxHeight = 720, videoBps = 1500000, audioBps = 160000, container = "frag-mp4"),
        )
        val preset = PublicProfile(
            id = "preset-vivid", kind = "filter", label = "鲜艳",
            clarity = ClaritySpec(mode = "transcode", videoBps = 8000000, audioBps = 160000, container = "frag-mp4"),
            filters = listOf(QualityFilter("saturate", 1.3)),
        )
        // 旧服务端没有 kind 字段:按「无分辨率上限 + 带滤镜」兜底识别为滤镜档。
        val legacyFilter = PublicProfile(
            id = "filter-abc123", label = "自定义滤镜",
            clarity = ClaritySpec(mode = "transcode", videoBps = 8000000, audioBps = 160000, container = "frag-mp4"),
            filters = listOf(QualityFilter("sharpen", 0.5)),
        )
        val enhance = PublicProfile(
            id = "enhance-1080p", kind = "clarity", label = "1080P 增强",
            clarity = ClaritySpec(mode = "transcode", maxWidth = 1920, maxHeight = 1080, videoBps = 4000000, audioBps = 192000, container = "frag-mp4"),
            filters = listOf(QualityFilter("sharpen", 0.5)),
        )
        val menu = qualityMenuProfiles(listOf(clarity, preset, legacyFilter, enhance))
        assertTrue("清晰度档与增强档应保留", menu.any { it.id == "720p" } && menu.any { it.id == "enhance-1080p" })
        assertFalse("滤镜预设不应进入清晰度菜单", menu.any { it.id == "preset-vivid" })
        assertFalse("用户滤镜档不应进入清晰度菜单", menu.any { it.id == "filter-abc123" })
        assertTrue(isFilterOnlyProfile(preset))
        assertTrue(isFilterOnlyProfile(legacyFilter))
        assertFalse(isFilterOnlyProfile(enhance))
    }

    @Test
    fun vaultVideosAllowedInQualityAndFilterPipelines() {
        val menu = src("player/QualityMenu.kt")
        val filters = src("player/QualityFilters.kt")
        assertTrue("清晰度/切档入口应使用统一的 canApplyQualityToVpath", menu.contains("canApplyQualityToVpath(vp)"))
        assertTrue("滤镜已改为本地实时效果,参数变更需立即刷新播放器", filters.contains("applyLiveVideoEffects()"))
        assertTrue("保险箱视频需继续放行", filters.contains("isVaultVpath(vpath) && !isVaultAudioKey(vpath)"))
        assertTrue("对话空间视频附件直链需放行", filters.contains("isSpaceAttachmentUrl(vpath)"))
    }
}