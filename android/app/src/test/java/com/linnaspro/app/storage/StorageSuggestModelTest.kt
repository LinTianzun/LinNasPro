package com.linnaspro.app.storage

import com.linnaspro.app.ui.storage.SUGGEST_KIND_DUPLICATE
import com.linnaspro.app.ui.storage.SUGGEST_KIND_LARGE
import com.linnaspro.app.ui.storage.SUGGEST_KIND_STALE
import com.linnaspro.app.ui.storage.StorageSuggestion
import com.linnaspro.app.ui.storage.invertSelection
import com.linnaspro.app.ui.storage.parseSuggestions
import com.linnaspro.app.ui.storage.reclaimBytes
import com.linnaspro.app.ui.storage.selectedPaths
import com.linnaspro.app.ui.storage.sortSuggestions
import com.linnaspro.app.ui.storage.suggestBytesText
import com.linnaspro.app.ui.storage.suggestIds
import com.linnaspro.app.ui.storage.summarizeSelection
import com.linnaspro.app.ui.storage.toggleSelectAll
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // ---------- 多选态：全选 / 反选 / 汇总 / 取路径 ----------

    private fun itemsForSelection() = listOf(
        StorageSuggestion("d", SUGGEST_KIND_DUPLICATE, "", "", 100L, 2, listOf("/a", "/b")),
        StorageSuggestion("s", SUGGEST_KIND_STALE, "", "", 50L, 1, listOf("/c")),
        StorageSuggestion("l", SUGGEST_KIND_LARGE, "", "", 1000L, 1, listOf("/d")),
    )

    @Test
    fun selectAllThenToggleAgainClears() {
        val ids = suggestIds(itemsForSelection())
        assertEquals(listOf("d", "s", "l"), ids)

        val all = toggleSelectAll(ids, emptySet())
        assertEquals(setOf("d", "s", "l"), all)
        // 已全选 → 再点全选变清空
        assertEquals(emptySet<String>(), toggleSelectAll(ids, all))
        // 部分选中时补齐为全选
        assertEquals(setOf("d", "s", "l"), toggleSelectAll(ids, setOf("s")))
        // 空 id 集 → 原样返回
        assertEquals(setOf("d"), toggleSelectAll(emptyList(), setOf("d")))
    }

    @Test
    fun invertSelectionWithinRangeOnly() {
        val ids = listOf("d", "s", "l")
        // 全不选 → 反选成全选
        assertEquals(setOf("d", "s", "l"), invertSelection(ids, emptySet()))
        // 选中 d → 反选后剩 s,l（d 变未选）
        assertEquals(setOf("s", "l"), invertSelection(ids, setOf("d")))
        // 范围外的选择保持不变
        assertEquals(setOf("s", "l", "x"), invertSelection(ids, setOf("d", "x")))
        // 反选两次回到原状
        assertEquals(setOf("d"), invertSelection(ids, invertSelection(ids, setOf("d"))))
    }

    @Test
    fun summaryCountsFilesAndExcludesLargeFromReclaim() {
        val items = itemsForSelection()
        // 选中 dup + large：可回收只算 dup，总体积含 large
        val sel = summarizeSelection(items, setOf("d", "l"))
        assertEquals(setOf("d", "l"), sel.selectedIds)
        assertEquals(2, sel.selectedCount)
        assertEquals(3, sel.fileCount)       // 2 + 1
        assertEquals(100L, sel.reclaimBytes) // large 不计入可回收
        assertEquals(1100L, sel.totalBytes)  // 100 + 1000
        assertFalse(sel.isEmpty)

        // 只剩 stale 时可回收计入
        assertEquals(50L, summarizeSelection(items, setOf("s")).reclaimBytes)

        // 已消失的旧 id 被忽略
        val partial = summarizeSelection(items, setOf("d", "gone"))
        assertEquals(setOf("d"), partial.selectedIds)
        assertEquals(1, partial.selectedCount)
    }

    @Test
    fun emptySelectionIsEmpty() {
        val sel = summarizeSelection(itemsForSelection(), emptySet())
        assertTrue(sel.isEmpty)
        assertEquals(0, sel.selectedCount)
        assertEquals(0, sel.fileCount)
        assertEquals(0L, sel.reclaimBytes)
        assertEquals(0L, sel.totalBytes)
        assertTrue(sel.selectedIds.isEmpty())
    }

    @Test
    fun selectedPathsDedupAndPreserveOrder() {
        val items = listOf(
            StorageSuggestion("d1", SUGGEST_KIND_DUPLICATE, "", "", 10L, 2, listOf("/a", "/b")),
            StorageSuggestion("d2", SUGGEST_KIND_DUPLICATE, "", "", 10L, 2, listOf("/b", "/c")),
            StorageSuggestion("s", SUGGEST_KIND_STALE, "", "", 10L, 1, listOf("/z")),
        )
        // 去重且保持建议顺序
        assertEquals(listOf("/a", "/b", "/c"), selectedPaths(items, setOf("d1", "d2")))
        // 未选中的建议路径不出现
        assertEquals(listOf("/z"), selectedPaths(items, setOf("s")))
        assertTrue(selectedPaths(items, emptySet()).isEmpty())
    }
}
