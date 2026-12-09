package com.linnaspro.app

import com.linnaspro.app.ui.vault.VaultSeriesItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 保险箱「我的系列」的纯逻辑与页面契约。
 *
 * 系列的业务规则(相对路径口径、追加去重、封面首字)和 Web 端 `vaultSeriesPick.ts` 一致,
 * 这里钉住它们,避免两端各走一套。
 */
@RunWith(RobolectricTestRunner::class)
class VaultSeriesLogicTest {

    @Test
    fun seriesRel_stripsLeadingSlashAndSpaces() {
        assertEquals("a/b.mp4", seriesRel("/a/b.mp4"))
        assertEquals("a/b.mp4", seriesRel("  /a/b.mp4  "))
        assertEquals("a.mp4", seriesRel("a.mp4"))
        assertEquals("", seriesRel("/"))
    }

    @Test
    fun mergeSeriesPaths_appendsNewAndKeepsExistingOrder() {
        val merged = mergeSeriesPaths(listOf("/x", "y"), listOf("z", "x"))
        assertEquals(listOf("x", "y", "z"), merged)
    }

    @Test
    fun mergeSeriesPaths_dropsBlankEntries() {
        assertEquals(listOf("a"), mergeSeriesPaths(emptyList(), listOf("/", "", "a")))
    }

    @Test
    fun seriesItem_initialUsesFirstCharacterUpperCased() {
        assertEquals("M", VaultSeriesItem("s1", "movies", 3).initial)
        assertEquals("?", VaultSeriesItem("s1", "   ", 0).initial)
    }

    @Test
    fun parseSeries_acceptsServerPayloadWithLeadingSlashes() {
        val json = """
            {"items":[{"id":"s1","name":"Anime","paths":["/a/1.mkv","b/2.mkv"],
                      "cover":"/a/1.mkv","color":"mint","createdAt":1,"updatedAt":2}]}
        """.trimIndent()
        val arr = org.json.JSONObject(json).getJSONArray("items")
        val s = arr.getJSONObject(0).toVaultSeries()
        assertEquals("Anime", s.name)
        assertEquals(listOf("a/1.mkv", "b/2.mkv"), s.paths)
        assertEquals("/a/1.mkv", s.cover)
        assertEquals("mint", s.color)
    }

    @Test
    fun parseSeries_withoutPathsIsEmptyNotCrash() {
        val s = org.json.JSONObject("""{"id":"s2","name":"Empty"}""").toVaultSeries()
        assertTrue(s.paths.isEmpty())
    }

    @Test
    fun absPaths_addsLeadingSlashForRequests() {
        val arr = absPaths(listOf("a/1.mkv", "/b/2.mkv"))
        assertEquals(2, arr.length())
        assertEquals("/a/1.mkv", arr.getString(0))
        assertEquals("/b/2.mkv", arr.getString(1))
    }

    @Test
    fun seriesColors_matchWebPalette() {
        // Web 端 web/src/lib/vaultSeriesPick.ts 的 SERIES_COLORS,两端必须一致。
        assertEquals(listOf("primary", "mint", "amber", "rose", "violet", "sky", "slate"), SERIES_COLORS)
    }

    @Test
    fun seriesRowIsDir_usesTrailingSlashAsWebDoes() {
        assertTrue(seriesRowIsDir("影片/", null))
        assertTrue(seriesRowIsDir("影片/第一季/", false))
        assertTrue(seriesRowIsDir("影片/第一集.mp4", true))
        assertEquals(false, seriesRowIsDir("影片/第一集.mp4", null))
        assertEquals(false, seriesRowIsDir("影片/第一集.mp4", false))
    }
}
