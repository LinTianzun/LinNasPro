package com.linnaspro.app.ui.doc

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 书单 / 书签导出:JSON 与 Web 导入协议同形,Markdown 可读。 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "zh-rCN")
class DocSavedExportTest {

    private val now = 1_766_000_000_000L

    private fun labels() = DocSavedExport.labels(RuntimeEnvironment.getApplication())

    private fun sampleLists(): List<DocBookList> = listOf(
        DocBookList(
            id = "bl_a",
            name = "玄幻精选",
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_750_000_000_000L,
            items = listOf(
                DocSaved(
                    vpath = "/lib1/小说/帝尊.txt",
                    name = "帝尊.txt",
                    page = 120,
                    pct = 37,
                    size = 5_242_880L,
                    modTime = 1_760_000_000_000L,
                    at = 1_760_000_000_000L,
                ),
                DocSaved(
                    vpath = "/lib1/小说/遮天.txt",
                    name = "遮天.txt",
                    page = 0,
                    pct = 0,
                    size = 1024L,
                    modTime = 1_760_000_000_000L,
                    at = 1_750_000_000_000L,
                ),
            ),
        ),
    )

    private fun sampleBookmarks(): List<NovelBookmark> = listOf(
        NovelBookmark("bm_1", "/lib1/小说/帝尊.txt", "帝尊.txt", "第二卷 吾师吾道 · 第60章 前往中土", "他抬头望向远方", 12, 42, 1_761_000_000_000L, 58),
        NovelBookmark("bm_2", "/lib1/小说/帝尊.txt", "", "第一章", "", 0, 5, 1_760_000_000_000L, 0),
    )

    @Test
    fun `JSON 载荷与 Web 导入协议同形`() {
        val root = JSONObject(DocSavedExport.exportJson(sampleLists(), sampleBookmarks(), now))
        assertEquals("LinNasPro", root.getString("app"))
        assertEquals(1, root.getInt("version"))
        assertTrue(root.has("exportedAt"))
        assertEquals(now, root.getLong("exportedAtMs"))
        val lists = root.getJSONArray("booklists")
        assertEquals(1, lists.length())
        val l = lists.getJSONObject(0)
        assertEquals("bl_a", l.getString("id"))
        assertEquals("玄幻精选", l.getString("name"))
        assertEquals(1_760_000_000_000L, l.getLong("updatedAt"))
        val items = l.getJSONArray("items")
        assertEquals(2, items.length())
        val it = items.getJSONObject(0)
        assertEquals("/lib1/小说/帝尊.txt", it.getString("path"))
        assertEquals("帝尊.txt", it.getString("name"))
        assertEquals(37, it.getInt("pct"))
        assertEquals(120, it.getInt("page"))
        assertEquals(5_242_880L, it.getLong("size"))
        val bs = root.getJSONArray("bookmarks")
        assertEquals(2, bs.length())
        // 按时间倒序
        val b0 = bs.getJSONObject(0)
        assertEquals("bm_1", b0.getString("id"))
        assertEquals("/lib1/小说/帝尊.txt", b0.getString("vpath"))
        assertEquals("帝尊.txt", b0.getString("name"))
        assertEquals(42, b0.getInt("pct"))
        assertEquals("他抬头望向远方", b0.getString("snippet"))
        assertEquals("android", b0.getString("platform"))
        // 书名为空时回退到文件名
        assertEquals("帝尊.txt", bs.getJSONObject(1).getString("name"))
    }

    @Test
    fun `进度与数值做边界收敛`() {
        val lists = listOf(
            DocBookList(
                id = "bl_b",
                name = "边界",
                items = listOf(
                    DocSaved(vpath = "/lib1/a.txt", name = "a.txt", page = -3, pct = 160, size = -1, modTime = -5, at = -2),
                ),
            ),
        )
        val bms = listOf(
            NovelBookmark("bm_x", "/lib1/a.txt", "a.txt", "x", "", 0, -10, 500L, 0),
            NovelBookmark("bm_y", "/lib1/a.txt", "a.txt", "x", "", 0, 300, 400L, 0),
        )
        val root = JSONObject(DocSavedExport.exportJson(lists, bms, now))
        val item = root.getJSONArray("booklists").getJSONObject(0).getJSONArray("items").getJSONObject(0)
        assertEquals(0, item.getInt("page"))
        assertEquals(100, item.getInt("pct"))
        assertEquals(0L, item.getLong("size"))
        assertEquals(0L, item.getLong("modTime"))
        assertEquals(0L, item.getLong("at"))
        val b = root.getJSONArray("bookmarks")
        // at 较新的 bm_x(-10 → 0) 排第一,bm_y(300 → 100) 排第二
        assertEquals(0, b.getJSONObject(0).getInt("pct"))
        assertEquals(100, b.getJSONObject(1).getInt("pct"))
    }

    @Test
    fun `JSON 可空集合导出空数组`() {
        val root = JSONObject(DocSavedExport.exportJson(emptyList(), emptyList(), now))
        assertEquals(0, root.getJSONArray("booklists").length())
        assertEquals(0, root.getJSONArray("bookmarks").length())
    }

    @Test
    fun `Markdown 含书单书目进度与书签分组`() {
        val md = DocSavedExport.exportMarkdown(sampleLists(), sampleBookmarks(), labels(), now)
        assertTrue(md.contains("# LinNasPro 书单与书签导出"))
        assertTrue(md.contains("1 个书单 · 2 个书签"))
        assertTrue(md.contains("### 1. 玄幻精选（2 本）"))
        assertTrue(md.contains("《帝尊.txt》"))
        assertTrue(md.contains("已读 37% · 第 120 页"))
        assertTrue(md.contains("未开始"))
        assertTrue(md.contains("5.0 MB"))
        assertTrue(md.contains("### 《帝尊.txt》"))
        assertTrue(md.contains("第二卷 吾师吾道 · 第60章 前往中土 · 42%"))
        assertTrue(md.contains("> 他抬头望向远方"))
        // 书名为空的书签归入文件名分组,不出现空标题
        assertFalse(md.contains("《》"))
    }

    @Test
    fun `Markdown 空数据与换行清洗`() {
        val empty = DocSavedExport.exportMarkdown(emptyList(), emptyList(), labels(), now)
        assertTrue(empty.contains("_暂无书单_"))
        assertTrue(empty.contains("_暂无书签_"))
        val lists = listOf(
            DocBookList(
                id = "bl_c",
                name = "第一行\n第二行",
                items = emptyList(),
            ),
        )
        val bms = listOf(
            NovelBookmark("bm_n", "/lib1/x.txt", "x.txt", "章节\r\n标题", "片段\n第二行", 0, 100, 100L, 0),
        )
        val md = DocSavedExport.exportMarkdown(lists, bms, labels(), now)
        assertTrue(md.contains("第一行 第二行"))
        assertTrue(md.contains("章节 标题 · 100%"))
        assertTrue(md.contains("> 片段 第二行"))
        // 无章节名且进度为 0 的书签回退为本地化「书签」占位
        val emptyMd = DocSavedExport.exportMarkdown(emptyList(), listOf(NovelBookmark("bm_e", "/lib1/e.txt", "e.txt", "", "", 0, 0, 1L, 0)), labels(), now)
        assertTrue(emptyMd.contains("- 书签"))
        assertFalse(md.contains("\r"))
    }

    @Test
    fun `dateTag 生成本地日期`() {
        val tag = DocSavedExport.dateTag(now)
        assertEquals(8, tag.length)
        assertTrue(tag.all { it.isDigit() })
    }
}