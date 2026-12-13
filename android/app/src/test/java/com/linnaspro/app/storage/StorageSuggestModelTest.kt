package com.linnaspro.app.storage

import com.linnaspro.app.ui.storage.SUGGEST_KIND_DUPLICATE
import com.linnaspro.app.ui.storage.SUGGEST_KIND_LARGE
import com.linnaspro.app.ui.storage.SUGGEST_KIND_STALE
import com.linnaspro.app.ui.storage.StorageSuggestion
import com.linnaspro.app.ui.storage.parseSuggestions
import com.linnaspro.app.ui.storage.reclaimBytes
import com.linnaspro.app.ui.storage.sortSuggestions
import com.linnaspro.app.ui.storage.suggestBytesText
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 一键清理建议的纯解析 / 汇总 / 排序单元测试。
 * 走 Robolectric 拿到真实的 org.json 实现(普通 JVM 单测里 android.jar 的 org.json 是空桩)。
 */
@RunWith(RobolectricTestRunner::class)
class StorageSuggestModelTest {

    private fun itemJson(
        id: String,
        kind: String,
        title: String,
        detail: String,
        bytes: Long,
        count: Int,
        paths: List<String>,
    ): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind)
        .put("title", title)
        .put("detail", detail)
        .put("bytes", bytes)
        .put("count", count)
        .put("paths", JSONArray(paths))

    @Test
    fun parsesFullItem() {
        val json = JSONObject()
            .put(
                "items",
                JSONArray().put(
                    itemJson(
                        "dup:1",
                        SUGGEST_KIND_DUPLICATE,
                        "重复文件：a.mp4",
                        "3 份相同文件，保留 1 份即可",
                        300L,
                        3,
                        listOf("/lib1/a.mp4", "/lib1/b.mp4", "/lib2/a.mp4"),
                    ),
                ),
            )
            .put("totalReclaimBytes", 300L)
            .put("generatedAt", 1700000000L)

        val out = parseSuggestions(json)
        assertEquals(1, out.items.size)
        val s = out.items[0]
        assertEquals("dup:1", s.id)
        assertEquals(SUGGEST_KIND_DUPLICATE, s.kind)
        assertEquals("重复文件：a.mp4", s.title)
        assertEquals("3 份相同文件，保留 1 份即可", s.detail)
        assertEquals(300L, s.bytes)
        assertEquals(3, s.count)
        assertEquals(listOf("/lib1/a.mp4", "/lib1/b.mp4", "/lib2/a.mp4"), s.paths)
        assertEquals(300L, out.totalReclaimBytes)
        assertEquals(1700000000L, out.generatedAt)
        assertTrue(!out.isEmpty)
    }

    @Test
    fun nullAndEmptyJsonYieldEmpty() {
        assertEquals(0, parseSuggestions(null).items.size)
        assertEquals(0, parseSuggestions(JSONObject()).items.size)
        assertEquals(0, parseSuggestions(JSONObject().put("items", JSONArray())).items.size)
        assertTrue(parseSuggestions(JSONObject()).isEmpty)
    }

    @Test
    fun missingFieldsFallBackToDefaults() {
        // 只有 id,其余字段全缺。
        val json = JSONObject().put("items", JSONArray().put(JSONObject().put("id", "x")))
        val s = parseSuggestions(json).items[0]
        assertEquals("x", s.id)
        assertEquals("", s.kind)
        assertEquals("", s.title)
        assertEquals("", s.detail)
        assertEquals(0L, s.bytes)
        assertEquals(0, s.count)
        assertTrue(s.paths.isEmpty())
        // totalReclaimBytes 缺省且无可回收项 → 0
        assertEquals(0L, parseSuggestions(json).totalReclaimBytes)
    }

    @Test
    fun formatsBytes() {
        assertEquals("0 B", suggestBytesText(0L))
        assertEquals("0 B", suggestBytesText(-5L))
        assertEquals("512 B", suggestBytesText(512L))
        assertEquals("1.5 KB", suggestBytesText(1536L))
        assertEquals("1.0 MB", suggestBytesText(1024L * 1024L))
        assertEquals("1.0 GB", suggestBytesText(1024L * 1024L * 1024L))
    }

    @Test
    fun sortsByKindThenSizeDesc() {
        val list = listOf(
            StorageSuggestion("s1", SUGGEST_KIND_STALE, "", "", 10L, 1, emptyList()),
            StorageSuggestion("s2", SUGGEST_KIND_LARGE, "", "", 999L, 1, emptyList()),
            StorageSuggestion("d1", SUGGEST_KIND_DUPLICATE, "", "", 100L, 2, emptyList()),
            StorageSuggestion("d2", SUGGEST_KIND_DUPLICATE, "", "", 500L, 2, emptyList()),
            StorageSuggestion("u1", "weird", "", "", 8888L, 1, emptyList()),
        )
        val order = sortSuggestions(list).map { it.id }
        // 重复(按体积降序)→ 大文件 → 长期未动 → 未知种类
        assertEquals(listOf("d2", "d1", "s2", "s1", "u1"), order)
    }

    @Test
    fun reclaimSumsDuplicateAndStaleAndBacksUpTotal() {
        val items = listOf(
            StorageSuggestion("d", SUGGEST_KIND_DUPLICATE, "", "", 100L, 2, emptyList()),
            StorageSuggestion("s", SUGGEST_KIND_STALE, "", "", 50L, 1, emptyList()),
            StorageSuggestion("l", SUGGEST_KIND_LARGE, "", "", 1000L, 1, emptyList()),
        )
        // 大文件不计入可回收
        assertEquals(150L, reclaimBytes(items))

        val noTotal = JSONObject().put(
            "items",
            JSONArray()
                .put(itemJson("d", SUGGEST_KIND_DUPLICATE, "", "", 100L, 2, emptyList()))
                .put(itemJson("s", SUGGEST_KIND_STALE, "", "", 50L, 1, emptyList()))
                .put(itemJson("l", SUGGEST_KIND_LARGE, "", "", 1000L, 1, emptyList())),
        )
        assertEquals(150L, parseSuggestions(noTotal).totalReclaimBytes)

        // 显式 totalReclaimBytes 优先
        val withTotal = JSONObject(noTotal.toString()).put("totalReclaimBytes", 999L)
        assertEquals(999L, parseSuggestions(withTotal).totalReclaimBytes)
    }
}
